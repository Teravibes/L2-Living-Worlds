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
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import java.util.function.IntToLongFunction;
import java.util.logging.Logger;

/**
 * Analysis export (the {@code AnalysisExport} setting): every decision any bot logs, one JSON line each, and a state sample
 * of every bot every few sim minutes, one CSV row each. Both use the simulation's clock, so a faster run ({@code SimSpeed})
 * gives sim-time curves. Files sit next to the snapshot file; each is moved to a {@code .1} copy when it passes the size cap (a faster run keeps every full file as a numbered copy, see {@link #rotationTarget}).
 * A new run ({@link #newRun}: a fresh or reset population, or the GM command) moves the files of the last run into
 * {@code LivingPopulation-runs/<sim time>/}, so every file pair holds one run.
 * Decisions are queued by whatever thread logs them and written by the resolver thread.
 */
public final class SimExport implements DecisionLog.Sink
{
	/** The CSV header of the state samples. */
	public static final String SAMPLE_HEADER = "t,sim,id,name,class,class_name,level,exp_into_level,exp_total,adena,activity,zone,town,gear_tier,soulshots,escapes,deaths,kills,adena_earned,items_worth,phase,clan_id";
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
		_pending.add(decisionLine(bot, className(bot), at, key, text));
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
				sb.append(sampleRow(bot, className(bot), expTotal(bot), now)).append('\n');
			}
			append(_samples, sb.toString(), SAMPLE_HEADER + "\n");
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
			final List<Path> files = new java.util.ArrayList<>(List.of(_samples, _decisions, _fights));
			for (Path live : List.of(_samples, _decisions, _fights))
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

	/**
	 * Where a file that passed the size cap goes. At speed 1 the one {@code .1} copy is replaced, as always. A faster run
	 * writes hundreds of megabytes an hour, so there (and once it has left numbered copies behind) every full file becomes
	 * the next {@code .n} and nothing is replaced: the report reads {@code .1, .2 ... } and then the live file, oldest first.
	 * @param file the full file
	 * @param fast whether the sim runs above speed 1
	 * @return the copy to move it to
	 */
	public static Path rotationTarget(Path file, boolean fast)
	{
		int highest = 0;
		while (Files.exists(chunk(file, highest + 1)))
		{
			highest++;
		}
		return (fast || (highest > 1)) ? chunk(file, highest + 1) : chunk(file, 1);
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
			Files.move(file, rotationTarget(file, LivingClock.speed() > 1), StandardCopyOption.REPLACE_EXISTING);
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
		return "{\"t\":" + at + ",\"sim\":" + ColdBotStatus.quote(SIM_TIME.format(Instant.ofEpochMilli(at))) + ",\"id\":" + bot.getId() + ",\"name\":" + ColdBotStatus.quote(bot.getName()) + ",\"class\":" + bot.getClassId() + ",\"class_name\":" + ColdBotStatus.quote(className) + ",\"level\":" + bot.getLevel() + ",\"activity\":" + ColdBotStatus.quote(bot.getActivity()) + ",\"zone\":" + ColdBotStatus.quote(bot.getZone()) + ",\"town\":" + ColdBotStatus.quote(bot.getTown()) + ",\"adena\":" + bot.getAdena() + ",\"key\":" + ColdBotStatus.quote(key) + ",\"text\":" + ColdBotStatus.quote(text) + "}";
	}

	/**
	 * @param bot the bot
	 * @param className its class's display name
	 * @param expTotal its total experience
	 * @param at the sim time
	 * @return one CSV row matching {@link #SAMPLE_HEADER}
	 */
	public static String sampleRow(ColdBot bot, String className, long expTotal, long at)
	{
		return at + "," + SIM_TIME.format(Instant.ofEpochMilli(at)) + "," + bot.getId() + "," + csv(bot.getName()) + "," + bot.getClassId() + "," + csv(className) + "," + bot.getLevel() + "," + bot.getExpIntoLevel() + "," + expTotal + "," + bot.getAdena() + "," + csv(bot.getActivity()) + "," + csv(bot.getZone()) + "," + csv(bot.getTown()) + "," + bot.getGearTier() + "," + bot.getSoulshots() + "," + bot.getEscapes() + "," + bot.getDeaths() + "," + String.format(Locale.US, "%.1f", bot.getKills()) + "," + bot.getAdenaEarned() + "," + bot.getItemsWorth() + "," + csv(bot.getPhase()) + "," + bot.getClanId();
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
