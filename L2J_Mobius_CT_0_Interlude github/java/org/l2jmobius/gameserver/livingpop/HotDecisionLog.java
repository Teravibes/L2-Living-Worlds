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
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;

/**
 * Hot hunting's decision log: what hot living bots decided while hunting (a fight refused, a rest, a run, a potion, a kill, a death),
 * with the hunt that decided it (Classic or V2), so the two can be compared on the same world. Written in both modes to
 * {@code LivingPopulation-hot-hunting.log} beside the other Living Population files, one tab separated line each, plus a summary line of
 * the counts every ten minutes. {@code tools/hot_hunting_summary.py} reads it. Lines are queued by the game thread and written by a pool
 * thread every few seconds; when too many wait, new ones are dropped (counted in the summary).
 */
public final class HotDecisionLog
{
	private static final Logger LOGGER = Logger.getLogger(HotDecisionLog.class.getName());

	/** What a line is about. */
	public enum Event
	{
		/** a monster it killed */
		KILL,
		/** it died */
		DEATH,
		/** it passed a monster as a fight it would lose */
		REFUSE,
		/** it sat down */
		REST,
		/** it stood up rested */
		STAND,
		/** it broke off a fight and ran */
		RUN,
		/** it drank at once in a fight going badly */
		DRINK,
		/** it cast its own heal */
		HEAL,
		/** it finished a monster about to die whatever the odds */
		FINISH,
		/** it was hit while looting and fought back */
		LOOT_HIT,
		/** an out of mana caster stopped backing off and fought back */
		OOM_FIGHT,
		/** it held its spot with nothing to fight for HotSearchSeconds and searched its zone once */
		SEARCH,
		/** it left a spot that kept going badly, for an hour */
		LEAVE_SPOT,
		/** a bow user stepped back from a melee monster that closed in */
		STEP_BACK,
		/** about to sit with an aggressive monster near: it moved off first, or waited standing (FPC-791) */
		REST_AWAY,
		/** a healing potion it actually drank (both hunts) */
		POTION,
		/** a monster it picked to fight, with its death chance in V2 */
		PICK,
		/** what killed it and where (itself means the world did: drowning, a fall, a damage zone) */
		KILLED_BY
	}

	private static final String FILE = "LivingPopulation-hot-hunting.log";
	private static final long FLUSH_MS = 5_000L;
	private static final long SUMMARY_MS = 10 * 60_000L;
	private static final long MAX_BYTES = 20_000_000L;
	private static final int MAX_PENDING = 20_000;
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

	private static volatile Path _folder;
	private static final ConcurrentLinkedQueue<String> PENDING = new ConcurrentLinkedQueue<>();
	private static final AtomicInteger PENDING_COUNT = new AtomicInteger();
	private static final AtomicBoolean STARTED = new AtomicBoolean();
	/** Counts since the last summary, by mode then event. */
	private static final Map<HotFightRules.Mode, AtomicLongArray> COUNTS = new EnumMap<>(HotFightRules.Mode.class);
	private static final AtomicLongArray DROPPED = new AtomicLongArray(1);
	private static volatile long _summaryAt;
	/** Bot seconds since the last TIME line, by mode: hunting, resting (sitting), fighting, with nothing to fight, and that split into looting, walking and standing. */
	private static final Map<HotFightRules.Mode, AtomicLongArray> SECONDS = new EnumMap<>(HotFightRules.Mode.class);
	private static final long TIME_MS = 60_000L;
	private static volatile long _timeAt;
	static
	{
		for (HotFightRules.Mode mode : HotFightRules.Mode.values())
		{
			COUNTS.put(mode, new AtomicLongArray(Event.values().length));
			SECONDS.put(mode, new AtomicLongArray(7));
		}
	}

	private HotDecisionLog()
	{
	}

	/**
	 * Sets the folder the log goes to and starts its writer (once).
	 * @param folder the Living Population log folder
	 */
	public static void setFolder(Path folder)
	{
		_folder = folder;
		if ((folder != null) && STARTED.compareAndSet(false, true))
		{
			HotFightLearning.load(folder); // what V2 bots learned of their fights' real cost before the restart (FPC-720)
			_summaryAt = System.currentTimeMillis() + SUMMARY_MS;
			ThreadPool.scheduleAtFixedRate(HotDecisionLog::flush, FLUSH_MS, FLUSH_MS);
		}
	}

	/**
	 * Notes a decision (any thread).
	 * @param bot the bot's name
	 * @param level its level
	 * @param event what it decided
	 * @param detail a few words on why (may be empty)
	 */
	public static void note(String bot, int level, Event event, String detail)
	{
		final HotFightRules.Mode mode = HotFightRules.settings().mode();
		COUNTS.get(mode).incrementAndGet(event.ordinal());
		if (_folder == null)
		{
			return;
		}
		if (PENDING_COUNT.incrementAndGet() > MAX_PENDING)
		{
			PENDING_COUNT.decrementAndGet();
			DROPPED.incrementAndGet(0);
			return;
		}
		PENDING.add(LocalDateTime.now().format(TIME) + '\t' + mode + '\t' + clean(bot) + '\t' + level + '\t' + event + '\t' + clean(detail));
	}

	/**
	 * Counts one second of the hot hunters (game thread, every second), so both hunts are measured per active bot hour.
	 * @param hunting the hot hunters this second
	 * @param resting of them, sitting
	 * @param fighting of them, with a live monster target
	 * @param looting of them, with nothing to fight: in its loot window after a kill
	 * @param walking of them, with nothing to fight: moving (to a monster, back to its spot, or around its zone)
	 * @param standing of them, with nothing to fight: standing still, not sitting
	 */
	public static void second(int hunting, int resting, int fighting, int looting, int walking, int standing)
	{
		final AtomicLongArray seconds = SECONDS.get(HotFightRules.settings().mode());
		seconds.addAndGet(0, hunting);
		seconds.addAndGet(1, resting);
		seconds.addAndGet(2, fighting);
		seconds.addAndGet(3, looting + walking + standing);
		seconds.addAndGet(4, looting);
		seconds.addAndGet(5, walking);
		seconds.addAndGet(6, standing);
	}

	/** @return the TIME lines of the bot seconds since the last ones (and resets them); empty when none */
	static List<String> timeLines()
	{
		final List<String> lines = new ArrayList<>();
		for (Map.Entry<HotFightRules.Mode, AtomicLongArray> entry : SECONDS.entrySet())
		{
			final AtomicLongArray seconds = entry.getValue();
			final long hunting = seconds.getAndSet(0, 0);
			final long resting = seconds.getAndSet(1, 0);
			final long fighting = seconds.getAndSet(2, 0);
			final long idle = seconds.getAndSet(3, 0);
			final long looting = seconds.getAndSet(4, 0);
			final long walking = seconds.getAndSet(5, 0);
			final long standing = seconds.getAndSet(6, 0);
			if (hunting > 0)
			{
				lines.add(LocalDateTime.now().format(TIME) + '\t' + entry.getKey() + "\t-\t0\tTIME\thunting=" + hunting + " resting=" + resting + " fighting=" + fighting + " idle=" + idle + " looting=" + looting + " walking=" + walking + " standing=" + standing);
			}
		}
		return lines;
	}

	private static String clean(String text)
	{
		return (text == null) ? "" : text.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
	}

	/** Writes the waiting lines, and the summary when it is due. Pool thread. */
	static void flush()
	{
		final Path folder = _folder;
		if (folder == null)
		{
			return;
		}
		final List<String> lines = new ArrayList<>();
		String line;
		while ((line = PENDING.poll()) != null)
		{
			PENDING_COUNT.decrementAndGet();
			lines.add(line);
		}
		final long now = System.currentTimeMillis();
		if (now >= _timeAt)
		{
			_timeAt = now + TIME_MS;
			lines.addAll(timeLines());
			HotFightLearning.save(folder);
		}
		if (now >= _summaryAt)
		{
			_summaryAt = now + SUMMARY_MS;
			lines.add(summary());
		}
		if (lines.isEmpty())
		{
			return;
		}
		try
		{
			Files.createDirectories(folder);
			final Path file = folder.resolve(FILE);
			if (Files.exists(file) && (Files.size(file) > MAX_BYTES))
			{
				Files.move(file, folder.resolve(FILE + ".1"), StandardCopyOption.REPLACE_EXISTING);
			}
			Files.write(file, lines, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
		catch (IOException e)
		{
			LOGGER.warning("LivingPopulation: could not write the hot hunting log: " + e.getMessage());
		}
	}

	/** @return the summary line of the counts since the last one (and resets them) */
	static String summary()
	{
		final StringBuilder text = new StringBuilder();
		text.append(LocalDateTime.now().format(TIME)).append('\t').append(HotFightRules.settings().mode()).append("\t-\t0\tSUMMARY\t");
		for (Map.Entry<HotFightRules.Mode, AtomicLongArray> entry : COUNTS.entrySet())
		{
			text.append(entry.getKey()).append(':');
			for (Event event : Event.values())
			{
				text.append(' ').append(event.name().toLowerCase()).append('=').append(entry.getValue().getAndSet(event.ordinal(), 0));
			}
			text.append("; ");
		}
		text.append("dropped=").append(DROPPED.getAndSet(0, 0));
		return text.toString();
	}
}
