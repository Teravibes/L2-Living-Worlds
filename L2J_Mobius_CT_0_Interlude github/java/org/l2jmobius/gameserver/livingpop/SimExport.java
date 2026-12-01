/*
 * Copyright (c) 2013 L2jMobius
 *
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.IntToLongFunction;
import java.util.function.LongFunction;
import java.util.logging.Logger;

/**
 * Analysis export (the {@code AnalysisExport} setting): every decision any bot logs, one JSON line each, and a state sample
 * of every bot every few sim minutes, one CSV row each. Both use the simulation's clock, so a faster run ({@code SimSpeed})
 * gives sim-time curves. Files sit next to the snapshot file; each full file (past the size cap) becomes the next numbered copy {@code .1}, {@code .2} ...; at speed 1
 * only the newest {@link #setKeepChunks keep} copies stay (see {@link #rotationTarget(Path, int)}).
 * A new run ({@link #newRun}: a fresh or reset population, or the GM command) moves the files of the last run into
 * {@code LivingPopulation-runs/<sim time>/}, so every file pair holds one run.
 * Decisions are queued by whatever thread logs them and written by the resolver thread.
 * With an economy source ({@code LivingPopulation-economy.jsonl}) every sample also writes one economy snapshot line. A
 * sample's last columns x, y, z, pos_kind say where the bot is and how exact that is ({@link Position}); a decision line
 * that came from the goal planner also carries "considered" and "chosen" ({@link GoalPlanner#exportJson}).
 */
public final class SimExport implements DecisionLog.Sink
{
	/** The CSV header of the state samples. */
	public static final String SAMPLE_HEADER = "t,sim,id,name,class,class_name,level,exp_into_level,exp_total,adena,activity,zone,town,gear_tier,soulshots,escapes,deaths,kills,adena_earned,items_worth,phase,clan_id,x,y,z,pos_kind,interval_ms";
	/** Decisions waiting beyond this many are dropped (nothing is writing them). */
	public static final int MAX_PENDING = 200_000;

	private static final Logger LOGGER = Logger.getLogger(SimExport.class.getName());
	private static final DateTimeFormatter SIM_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US).withZone(ZoneOffset.UTC);
	private static final DateTimeFormatter RUN_NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm", Locale.US).withZone(ZoneOffset.UTC);
	private static final long RETRY_MS = 60_000L;

	private final Path _decisions;
	private final Path _fights;
	private final IntToLongFunction _expForLevel;
	private final Path _samples;
	private final Path _economy;
	private final Function<ColdBot, Position> _position;
	private final LongFunction<String> _economyLine;
	private boolean _economyLogged;
	private final Path _runs;
	private final IntFunction<String> _className;
	private final long _sampleMs;
	private final long _maxBytes;
	private final ConcurrentLinkedQueue<String> _pending = new ConcurrentLinkedQueue<>();
	private final ConcurrentLinkedQueue<String> _fightPending = new ConcurrentLinkedQueue<>();
	private final AtomicInteger _pendingCount = new AtomicInteger();
	private long _nextSampleAt;
	private long _retryAt; // real time: after a failed write, nothing is tried before this
	private String _lastError;
	private boolean _dropLogged;

	/**
	 * @param folder where the files go
	 * @param sampleMs sim time between two state samples
	 * @param maxBytes the size at which a file is moved to its .1 copy
	 * @param className a class id's display name (null: the id)
	 * @param expForLevel the total experience at the start of a level (null: 0), for the exp_total column
	 */
	public SimExport(Path folder, long sampleMs, long maxBytes, IntFunction<String> className, IntToLongFunction expForLevel)
	{
		this(folder, sampleMs, maxBytes, className, expForLevel, null, null);
	}

	/**
	 * @param position where a bot is for the x, y, z columns (null: every bot is "none")
	 * @param economyLine the economy snapshot line for a sim time, written to LivingPopulation-economy.jsonl at every sample (null: no file)
	 */
	public SimExport(Path folder, long sampleMs, long maxBytes, IntFunction<String> className, IntToLongFunction expForLevel, Function<ColdBot, Position> position, LongFunction<String> economyLine)
	{
		_position = position;
		_economyLine = economyLine;
		_economy = folder.resolve("LivingPopulation-economy.jsonl");
		_decisions = folder.resolve("LivingPopulation-decisions.jsonl");
		_fights = folder.resolve("LivingPopulation-fights.jsonl");
		_expForLevel = (expForLevel != null) ? expForLevel : level -> 0L;
		_samples = folder.resolve("LivingPopulation-samples.csv");
		_runs = folder.resolve("LivingPopulation-runs");
		_className = (className != null) ? className : String::valueOf;
		_sampleMs = Math.max(60_000L, sampleMs);
		_maxBytes = Math.max(1_000_000L, maxBytes);
	}

	@Override
	public void decision(ColdBot bot, long at, String key, String text)
	{
		decision(bot, at, key, text, null);
	}

	@Override
	public void decision(ColdBot bot, long at, String key, String text, String detail)
	{
		if (_pendingCount.incrementAndGet() > MAX_PENDING)
		{
			_pendingCount.decrementAndGet();
			if (!_dropLogged)
			{
				_dropLogged = true;
				LOGGER.warning("LivingPopulation: analysis export is not being written; new decisions are dropped.");
			}
			return;
		}
		_pending.add(decisionLine(bot, className(bot), at, key, text, detail));
	}

	/**
	 * Queues one finished fight of a live bot (a JSON line from {@link #fightLine}). Any thread.
	 * @param line the line
	 */
	public void fight(String line)
	{
		if (_pendingCount.incrementAndGet() > MAX_PENDING)
		{
			_pendingCount.decrementAndGet();
			return;
		}
		_fightPending.add(line);
	}

	/**
	 * Samples every bot when a sample is due, then writes the queued decisions. Resolver thread. A failed write is logged
	 * once (again only when the error changes) and nothing is tried for a minute; decisions queued meanwhile are dropped.
	 * @param bots the population
	 * @param now the sim time
	 */
	public void tick(List<ColdBot> bots, long now)
	{
		if (System.currentTimeMillis() < _retryAt)
		{
			_pending.clear();
			_fightPending.clear();
			_pendingCount.set(0);
			return;
		}
		try
		{
			write(bots, now);
			_lastError = null;
			_dropLogged = false;
		}
		catch (IOException | RuntimeException e)
		{
			_retryAt = System.currentTimeMillis() + RETRY_MS;
			final String error = String.valueOf(e.getMessage());
			if (!error.equals(_lastError))
			{
				_lastError = error;
				LOGGER.warning("LivingPopulation: analysis export could not write (" + e.getClass().getSimpleName() + ": " + error + "); trying again in a minute.");
			}
		}
	}

	private void write(List<ColdBot> bots, long now) throws IOException
	{
		if (now >= _nextSampleAt)
		{
			_nextSampleAt = now + _sampleMs;
			final StringBuilder sb = new StringBuilder(bots.size() * 120);
			for (ColdBot bot : bots)
			{
				sb.append(sampleRow(bot, className(bot), expTotal(bot), now, position(bot), _sampleMs)).append('\n');
			}
			append(_samples, sb.toString(), SAMPLE_HEADER + "\n");
			final String economy = economy(now);
			if (economy != null)
			{
				append(_economy, economy + "\n", null);
			}
		}
		drainDecisions();
	}

	private void drainDecisions() throws IOException
	{
		drain(_pending, _decisions);
		drain(_fightPending, _fights);
	}

	private void drain(ConcurrentLinkedQueue<String> queue, Path file) throws IOException
	{
		if (!queue.isEmpty())
		{
			final StringBuilder sb = new StringBuilder();
			String line;
			while ((line = queue.poll()) != null)
			{
				_pendingCount.decrementAndGet();
				sb.append(line).append('\n');
			}
			append(file, sb.toString(), null);
		}
	}

	/** The economy line, or null when there is none or it could not be built: that must not fail the sample write. */
	private String economy(long now)
	{
		try
		{
			return (_economyLine == null) ? null : _economyLine.apply(now);
		}
		catch (RuntimeException e)
		{
			if (!_economyLogged)
			{
				_economyLogged = true;
				LOGGER.warning("LivingPopulation: analysis export could not build the economy line (" + e.getClass().getSimpleName() + ": " + e.getMessage() + "); skipping it.");
			}
			return null;
		}
	}

	private Position position(ColdBot bot)
	{
		try
		{
			final Position position = (_position == null) ? null : _position.apply(bot);
			return (position != null) ? position : Position.NONE;
		}
		catch (RuntimeException e)
		{
			return Position.NONE;
		}
	}

	private long expTotal(ColdBot bot)
	{
		try
		{
			return _expForLevel.applyAsLong(bot.getLevel()) + bot.getExpIntoLevel();
		}
		catch (RuntimeException e)
		{
			return bot.getExpIntoLevel();
		}
	}

	private String className(ColdBot bot)
	{
		try
		{
			final String name = _className.apply(bot.getClassId());
			return (name != null) ? name : String.valueOf(bot.getClassId());
		}
		catch (RuntimeException e)
		{
			return String.valueOf(bot.getClassId());
		}
	}

	/**
	 * Starts a new run: the last run's files (and their .1 copies) move to {@code LivingPopulation-runs/<sim time>/}, and
	 * the next tick samples at once. Nothing moves when there are no files. Resolver thread, or before it starts.
	 * @param now the sim time, which names the folder
	 * @return the folder the files went to, or null when there was nothing to move
	 */
	public Path newRun(long now)
	{
		_nextSampleAt = 0L;
		final List<Path[]> moved = new java.util.ArrayList<>();
		try
		{
			drainDecisions(); // decisions made before the new run belong to the last one
			Path target = null;
			final List<Path> files = new java.util.ArrayList<>(List.of(_samples, _decisions, _fights, _economy));
			for (Path live : List.of(_samples, _decisions, _fights, _economy))
			{
				for (int i = 1; Files.exists(chunk(live, i)); i++)
				{
					files.add(chunk(live, i));
				}
			}
			for (Path file : files)
			{
				if (!Files.exists(file))
				{
					continue;
				}
				if (target == null)
				{
					target = _runs.resolve(RUN_NAME.format(Instant.ofEpochMilli(now)));
					for (int i = 2; Files.exists(target); i++)
					{
						target = _runs.resolve(RUN_NAME.format(Instant.ofEpochMilli(now)) + "-" + i);
					}
					Files.createDirectories(target);
				}
				final Path to = target.resolve(file.getFileName());
				Files.move(file, to);
				moved.add(new Path[]
				{
					file,
					to
				});
			}
			return target;
		}
		catch (IOException | RuntimeException e)
		{
			// All or nothing: a run split between its folder and the live files would mix two runs.
			for (Path[] pair : moved)
			{
				try
				{
					Files.move(pair[1], pair[0]);
				}
				catch (IOException | RuntimeException again)
				{
					LOGGER.warning("LivingPopulation: analysis export could not move " + pair[1] + " back to " + pair[0] + ".");
				}
			}
			LOGGER.warning("LivingPopulation: analysis export could not archive the last run (" + e.getMessage() + "); the new run is appended to the same files.");
			return null;
		}
	}

	/** @return whether a samples file from an older version (another header) is in the way, so a new run should start */
	public boolean olderSamplesFile()
	{
		try
		{
			if (!Files.exists(_samples))
			{
				return false;
			}
			try (java.io.BufferedReader reader = Files.newBufferedReader(_samples, StandardCharsets.UTF_8))
			{
				final String first = reader.readLine();
				return (first != null) && !SAMPLE_HEADER.equals(first);
			}
		}
		catch (IOException | RuntimeException e)
		{
			return false;
		}
	}

	/** @return the file's n-th older copy: {@code name.n} */
	public static Path chunk(Path file, int n)
	{
		return file.resolveSibling(file.getFileName() + "." + n);
	}

	/** module.ini AnalysisKeepChunks: the numbered copies of each file kept at speed 1; 0 keeps every copy. */
	private static volatile int _keepChunks = 2;

	/** @param keep the numbered copies of each export file kept at speed 1 (module.ini AnalysisKeepChunks); 0 or less keeps every copy */
	public static void setKeepChunks(int keep)
	{
		_keepChunks = Math.max(0, keep);
	}

	/**
	 * Where a file that passed the size cap goes: the next free {@code .n}, every copy kept. See {@link #rotationTarget(Path, int)}.
	 * @param file the full file
	 * @return the copy to move it to
	 */
	public static Path rotationTarget(Path file)
	{
		int highest = 0;
		while (Files.exists(chunk(file, highest + 1)))
		{
			highest++;
		}
		return chunk(file, highest + 1);
	}

	/**
	 * Where a file that passed the size cap goes: the next free {@code .n}. An existing copy is never replaced, so a
	 * {@code .1} left by a faster run is not lost to the next rotation at speed 1. With {@code keep} above 0 and that many
	 * copies already there, the oldest ones are deleted and the rest move down (.2 to .1 ...) first, so the export of a
	 * long run at speed 1 stays at most {@code (keep + 1)} times the size cap per file. The report and the History page
	 * read {@code .1, .2 ... } and then the live file, oldest first.
	 * @param file the full file
	 * @param keep the copies to keep, 0 for every copy
	 * @return the copy to move it to
	 * @throws IOException when an old copy cannot be deleted or moved down
	 */
	public static Path rotationTarget(Path file, int keep) throws IOException
	{
		int highest = 0;
		while (Files.exists(chunk(file, highest + 1)))
		{
			highest++;
		}
		if ((keep > 0) && (highest >= keep))
		{
			final int drop = (highest - keep) + 1; // the oldest copies that make room for the new one
			for (int i = 1; i <= drop; i++)
			{
				Files.deleteIfExists(chunk(file, i));
			}
			for (int i = drop + 1; i <= highest; i++)
			{
				Files.move(chunk(file, i), chunk(file, i - drop));
			}
			highest = keep - 1;
		}
		return chunk(file, highest + 1);
	}

	private void append(Path file, String text, String header) throws IOException
	{
		if (text.isEmpty())
		{
			return;
		}
		if (file.getParent() != null)
		{
			Files.createDirectories(file.getParent());
		}
		if (Files.exists(file) && (Files.size(file) > _maxBytes))
		{
			Files.move(file, rotationTarget(file, (LivingClock.speed() > 1) ? 0 : _keepChunks)); // never REPLACE_EXISTING: a copy that is there is kept (at speed 1 the oldest past AnalysisKeepChunks are dropped first)
		}
		final String body = ((header != null) && !Files.exists(file)) ? (header + text) : text;
		Files.write(file, body.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
	}

	/**
	 * @param bot the bot
	 * @param className its class's display name
	 * @param at the sim time
	 * @param key the situation key or null
	 * @param text the decision
	 * @return one JSON line
	 */
	public static String decisionLine(ColdBot bot, String className, long at, String key, String text)
	{
		return decisionLine(bot, className, at, key, text, null);
	}

	/**
	 * @param bot the bot
	 * @param className its class's display name
	 * @param at the sim time
	 * @param key the situation key or null
	 * @param text the decision
	 * @param detail extra JSON members to add to the line (such as {@link GoalPlanner#exportJson}), or null
	 * @return one JSON line
	 */
	public static String decisionLine(ColdBot bot, String className, long at, String key, String text, String detail)
	{
		return "{\"t\":" + at + ",\"sim\":" + ColdBotStatus.quote(SIM_TIME.format(Instant.ofEpochMilli(at))) + ",\"id\":" + bot.getId() + ",\"name\":" + ColdBotStatus.quote(bot.getName()) + ",\"class\":" + bot.getClassId() + ",\"class_name\":" + ColdBotStatus.quote(className) + ",\"level\":" + bot.getLevel() + ",\"activity\":" + ColdBotStatus.quote(bot.getActivity()) + ",\"zone\":" + ColdBotStatus.quote(bot.getZone()) + ",\"town\":" + ColdBotStatus.quote(bot.getTown()) + ",\"adena\":" + bot.getAdena() + ",\"key\":" + ColdBotStatus.quote(key) + ",\"text\":" + ColdBotStatus.quote(text) + (((detail == null) || detail.isEmpty()) ? "" : ("," + detail)) + "}";
	}

	/**
	 * @param bot the bot
	 * @param className its class's display name
	 * @param expTotal its total experience
	 * @param at the sim time
	 * @param intervalMs the sample interval in sim ms the next sample of this bot is scheduled by
	 * @return one CSV row matching {@link #SAMPLE_HEADER}
	 */
	public static String sampleRow(ColdBot bot, String className, long expTotal, long at, long intervalMs)
	{
		return sampleRow(bot, className, expTotal, at, Position.NONE, intervalMs);
	}

	/**
	 * @param position where the bot is
	 * @param intervalMs the sample interval in sim ms the next sample of this bot is scheduled by (the viewer reads the gap to the next row from it)
	 * @return one CSV row matching {@link #SAMPLE_HEADER}
	 * @see #sampleRow(ColdBot, String, long, long, long)
	 */
	public static String sampleRow(ColdBot bot, String className, long expTotal, long at, Position position, long intervalMs)
	{
		return at + "," + SIM_TIME.format(Instant.ofEpochMilli(at)) + "," + bot.getId() + "," + csv(bot.getName()) + "," + bot.getClassId() + "," + csv(className) + "," + bot.getLevel() + "," + bot.getExpIntoLevel() + "," + expTotal + "," + bot.getAdena() + "," + csv(bot.getActivity()) + "," + csv(bot.getZone()) + "," + csv(bot.getTown()) + "," + bot.getGearTier() + "," + bot.getSoulshots() + "," + bot.getEscapes() + "," + bot.getDeaths() + "," + String.format(Locale.US, "%.1f", bot.getKills()) + "," + bot.getAdenaEarned() + "," + bot.getItemsWorth() + "," + csv(bot.getPhase()) + "," + bot.getClanId() + "," + (position.known() ? (position.x() + "," + position.y() + "," + position.z()) : ",,") + "," + position.kind() + "," + intervalMs;
	}

	/**
	 * One finished fight of a live bot, as a JSON line.
	 * @param at the sim time it ended
	 * @param bot the bot's name
	 * @param className its class
	 * @param level its level
	 * @param zone the zone its row hunts (null when unknown)
	 * @param npcId the monster's npc id
	 * @param npcName the monster's name
	 * @param npcLevel the monster's level
	 * @param seconds from the first hit either way to the kill
	 * @param dealt damage the bot dealt the monster
	 * @param taken damage the monster dealt the bot
	 * @param hits the bot's hits
	 * @param crits how many were critical
	 * @param skills skill name to uses (hits by skill; plain attacks are not counted)
	 * @param hpLeft the bot's HP share at the kill, 0 to 1
	 * @return one JSON line
	 */
	public static String fightLine(long at, String bot, String className, int level, String zone, int npcId, String npcName, int npcLevel, double seconds, long dealt, long taken, int hits, int crits, java.util.Map<String, Integer> skills, double hpLeft)
	{
		final StringBuilder sb = new StringBuilder(256);
		sb.append("{\"t\":").append(at).append(",\"sim\":").append(ColdBotStatus.quote(SIM_TIME.format(Instant.ofEpochMilli(at)))).append(",\"name\":").append(ColdBotStatus.quote(bot)).append(",\"class_name\":").append(ColdBotStatus.quote(className)).append(",\"level\":").append(level).append(",\"zone\":").append(ColdBotStatus.quote(zone));
		sb.append(",\"npc\":").append(npcId).append(",\"npc_name\":").append(ColdBotStatus.quote(npcName)).append(",\"npc_level\":").append(npcLevel).append(",\"seconds\":").append(String.format(Locale.US, "%.1f", seconds));
		sb.append(",\"dealt\":").append(dealt).append(",\"taken\":").append(taken).append(",\"hits\":").append(hits).append(",\"crits\":").append(crits).append(",\"hp_left\":").append(String.format(Locale.US, "%.2f", hpLeft)).append(",\"skills\":{");
		boolean first = true;
		for (java.util.Map.Entry<String, Integer> skill : skills.entrySet())
		{
			sb.append(first ? "" : ",").append(ColdBotStatus.quote(skill.getKey())).append(':').append(skill.getValue());
			first = false;
		}
		return sb.append("}}").toString();
	}

	/** Position kinds: how exact a sample's x, y, z is. */
	public static final String POS_LIVE = "live";
	public static final String POS_FIGHT = "fight";
	public static final String POS_TRAVEL = "travel";
	public static final String POS_ZONE = "zone";
	public static final String POS_TOWN = "town";
	public static final String POS_NONE = "none";

	/**
	 * Where a bot is in a sample.
	 * @param x x
	 * @param y y
	 * @param z z
	 * @param kind {@link #POS_LIVE} (the live character), {@link #POS_FIGHT} (where it last fought), {@link #POS_TRAVEL} (the point its travel leg or activity last left it at), {@link #POS_ZONE} (a point of its zone), {@link #POS_TOWN} (its town's arrival point) or {@link #POS_NONE}
	 */
	public record Position(int x, int y, int z, String kind)
	{
		/** No position known. */
		public static final Position NONE = new Position(0, 0, 0, POS_NONE);

		/** @return whether there is a position */
		public boolean known()
		{
			return !POS_NONE.equals(kind);
		}
	}

	/**
	 * Picks the most exact position there is, in the order live, fight, zone, town.
	 * @param live the live character's position, or null
	 * @param fight where it last fought, or null
	 * @param zone a point of its zone, or null
	 * @param town its town's position, or null
	 * @return the position, or {@link Position#NONE}
	 */
	public static Position choosePosition(ZoneCatalog.Point live, ZoneCatalog.Point fight, ZoneCatalog.Point zone, ZoneCatalog.Point town)
	{
		if (live != null)
		{
			return new Position(live.x(), live.y(), live.z(), POS_LIVE);
		}
		if (fight != null)
		{
			return new Position(fight.x(), fight.y(), fight.z(), POS_FIGHT);
		}
		if (zone != null)
		{
			return new Position(zone.x(), zone.y(), zone.z(), POS_ZONE);
		}
		if (town != null)
		{
			return new Position(town.x(), town.y(), town.z(), POS_TOWN);
		}
		return Position.NONE;
	}

	/** Shots per hour that hunters of a town fired and wanted, and what its stock holds, for one grade. */
	private record ShotGrade(double fired, double wanted, long stock)
	{
	}

	/**
	 * One line of LivingPopulation-economy.jsonl with the ledger's adena flows over the last sample interval (at least one
	 * bucket, at most the hour the ledger keeps in five minute buckets). The ledger sums whole buckets from the one after
	 * the bucket the span reaches back into, up to the current one, which is only partly elapsed: so the span written is
	 * the one those buckets cover up to now, not the span asked for, or the rate drawn from it reads low by up to half.
	 * @param at the sim time
	 * @param coldBots how many cold bots the adena total covers
	 * @param coldAdena the adena they hold
	 * @param ledger the economy ledger
	 * @param sampleMs the sample interval
	 * @param stock each town's items and how many it holds ({@link TownStock#totals})
	 * @param price an item's reference price (0: unknown)
	 * @param shots the shot demand of the towns' hunters (null: not tracked)
	 * @param demandHours how many hours the shot demand is averaged over
	 * @return one JSON line
	 */
	public static String economyLineFor(long at, int coldBots, long coldAdena, EconomyLedger ledger, long sampleMs, Map<String, Map<Integer, Long>> stock, IntToLongFunction price, ShotDemand shots, int demandHours)
	{
		final long bucket = EconomyLedger.bucketMs();
		long span = Math.max(bucket, Math.min(3_600_000L, sampleMs));
		long from = (Math.floorDiv(at - span, bucket) + 1) * bucket;
		if ((at - from) < bucket) // a short sample near a bucket edge would cover almost nothing (none at all exactly on it): take in the bucket before too
		{
			span += bucket;
			from -= bucket;
		}
		return economyLine(at, coldBots, coldAdena, ledger.money(null, span, at), at - from, stock, price, shots, demandHours);
	}

	/**
	 * One line of LivingPopulation-economy.jsonl. Anything the code does not track is null.
	 * @param at the sim time
	 * @param coldBots how many cold bots the adena total covers
	 * @param coldAdena the adena they hold
	 * @param flows the ledger's adena per flow over the last {@code windowMs}, or null when there is no ledger
	 * @param windowMs the span {@code flows} covers
	 * @param stock each town's items and how many it holds ({@link TownStock#totals})
	 * @param price an item's reference price (0: unknown)
	 * @param shots the shot demand of the towns' hunters (null: not tracked)
	 * @param demandHours how many hours the shot demand is averaged over
	 * @return one JSON line
	 */
	public static String economyLine(long at, int coldBots, long coldAdena, Map<EconomyLedger.Flow, Long> flows, long windowMs, Map<String, Map<Integer, Long>> stock, IntToLongFunction price, ShotDemand shots, int demandHours)
	{
		final StringBuilder sb = new StringBuilder(2048);
		sb.append("{\"t\":").append(at).append(",\"sim\":").append(ColdBotStatus.quote(SIM_TIME.format(Instant.ofEpochMilli(at))));
		sb.append(",\"cold_bots\":").append(coldBots).append(",\"cold_adena\":").append(coldAdena);
		long created = 0L;
		long removed = 0L;
		if (flows != null)
		{
			for (Map.Entry<EconomyLedger.Flow, Long> flow : flows.entrySet())
			{
				if (flow.getKey().external())
				{
					if (flow.getKey().income())
					{
						created += flow.getValue();
					}
					else
					{
						removed += flow.getValue();
					}
				}
			}
		}
		sb.append(",\"window_ms\":").append((flows == null) ? "null" : String.valueOf(windowMs));
		sb.append(",\"adena_created\":").append((flows == null) ? "null" : String.valueOf(created));
		sb.append(",\"adena_removed\":").append((flows == null) ? "null" : String.valueOf(removed));
		sb.append(",\"shot_demand_hours\":").append((shots == null) ? "null" : String.valueOf(demandHours));
		sb.append(",\"towns\":[");
		boolean firstTown = true;
		for (Map.Entry<String, Map<Integer, Long>> town : new TreeMap<>(stock).entrySet())
		{
			long count = 0L;
			long value = 0L;
			final List<long[]> items = new ArrayList<>(); // {value, id, count, price}
			for (Map.Entry<Integer, Long> item : town.getValue().entrySet())
			{
				final long unit = Math.max(0L, price.applyAsLong(item.getKey()));
				final long worth = unit * item.getValue();
				count += item.getValue();
				value += worth;
				items.add(new long[]
				{
					worth,
					item.getKey(),
					item.getValue(),
					unit
				});
			}
			items.sort(Comparator.<long[]> comparingLong(i -> -i[0]).thenComparingLong(i -> i[1]));
			sb.append(firstTown ? "" : ",").append("{\"town\":").append(ColdBotStatus.quote(town.getKey())).append(",\"stock_count\":").append(count).append(",\"stock_value\":").append(value).append(",\"top\":[");
			for (int i = 0; i < Math.min(TOP_ITEMS, items.size()); i++)
			{
				final long[] item = items.get(i);
				sb.append((i == 0) ? "" : ",").append("{\"item\":").append(item[1]).append(",\"count\":").append(item[2]).append(",\"price\":").append(item[3]).append('}');
			}
			sb.append("],\"shots\":");
			if (shots == null)
			{
				sb.append("null");
			}
			else
			{
				final ShotGrade[] grades = new ShotGrade[LivingSupplies.GRADES];
				final Map<Integer, ShotDemand.Rate> rates = shots.town(town.getKey(), demandHours, at);
				for (int grade = 0; grade < grades.length; grade++)
				{
					double fired = 0.0;
					double wanted = 0.0;
					long held = 0L;
					for (int item : LivingSupplies.shotItems(grade))
					{
						final ShotDemand.Rate rate = rates.get(item);
						fired += (rate == null) ? 0.0 : rate.fired();
						wanted += (rate == null) ? 0.0 : rate.wanted();
						held += town.getValue().getOrDefault(item, 0L);
					}
					grades[grade] = new ShotGrade(fired, wanted, held);
				}
				sb.append('[');
				boolean firstGrade = true;
				for (int grade = 0; grade < grades.length; grade++)
				{
					final ShotGrade g = grades[grade];
					if ((g.wanted() <= 0.0) && (g.stock() <= 0L))
					{
						continue;
					}
					sb.append(firstGrade ? "" : ",").append("{\"grade\":").append(ColdBotStatus.quote(LivingSupplies.GRADE_NAMES[grade])).append(",\"fired_per_hour\":").append(String.format(Locale.US, "%.1f", g.fired())).append(",\"wanted_per_hour\":").append(String.format(Locale.US, "%.1f", g.wanted())).append(",\"stock\":").append(g.stock()).append('}');
					firstGrade = false;
				}
				sb.append(']');
			}
			sb.append('}');
			firstTown = false;
		}
		return sb.append("]}").toString();
	}

	/** How many of a town's most valuable stock items the economy snapshot lists. */
	public static final int TOP_ITEMS = 20;

	/**
	 * @param value a text field
	 * @return the field for a CSV row: empty for null, quoted when it holds a comma, quote or line break
	 */
	public static String csv(String value)
	{
		if (value == null)
		{
			return "";
		}
		if ((value.indexOf(',') < 0) && (value.indexOf('"') < 0) && (value.indexOf('\n') < 0) && (value.indexOf('\r') < 0))
		{
			return value;
		}
		return "\"" + value.replace("\"", "\"\"") + "\"";
	}
}
