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
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Analysis export (the {@code AnalysisExport} setting): every decision any bot logs, one JSON line each, and a state sample
 * of every bot every few sim minutes, one CSV row each. Both use the simulation's clock, so a faster run ({@code SimSpeed})
 * gives sim-time curves. Files sit next to the snapshot file; each is moved to a {@code .1} copy when it passes the size cap.
 * Decisions are queued by whatever thread logs them and written by the resolver thread.
 */
public final class SimExport implements DecisionLog.Sink
{
	/** The CSV header of the state samples. */
	public static final String SAMPLE_HEADER = "t,sim,id,name,class,level,exp_into_level,adena,activity,zone,town,gear_tier,soulshots,escapes,deaths,kills,adena_earned,items_worth";

	private static final DateTimeFormatter SIM_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US).withZone(ZoneId.systemDefault());

	private final Path _decisions;
	private final Path _samples;
	private final long _sampleMs;
	private final long _maxBytes;
	private final ConcurrentLinkedQueue<String> _pending = new ConcurrentLinkedQueue<>();
	private long _nextSampleAt;

	/**
	 * @param folder where the files go
	 * @param sampleMs sim time between two state samples
	 * @param maxBytes the size at which a file is moved to its .1 copy
	 */
	public SimExport(Path folder, long sampleMs, long maxBytes)
	{
		_decisions = folder.resolve("LivingPopulation-decisions.jsonl");
		_samples = folder.resolve("LivingPopulation-samples.csv");
		_sampleMs = Math.max(60_000L, sampleMs);
		_maxBytes = Math.max(1_000_000L, maxBytes);
	}

	@Override
	public void decision(ColdBot bot, long at, String key, String text)
	{
		_pending.add(decisionLine(bot, at, key, text));
	}

	/**
	 * Samples every bot when a sample is due, then writes the queued decisions. Resolver thread.
	 * @param bots the population
	 * @param now the sim time
	 * @throws IOException when a file cannot be written
	 */
	public void tick(List<ColdBot> bots, long now) throws IOException
	{
		if (now >= _nextSampleAt)
		{
			_nextSampleAt = now + _sampleMs;
			final StringBuilder sb = new StringBuilder(bots.size() * 120);
			for (ColdBot bot : bots)
			{
				sb.append(sampleRow(bot, now)).append('\n');
			}
			append(_samples, sb.toString(), SAMPLE_HEADER + "\n");
		}
		if (!_pending.isEmpty())
		{
			final StringBuilder sb = new StringBuilder();
			String line;
			while ((line = _pending.poll()) != null)
			{
				sb.append(line).append('\n');
			}
			append(_decisions, sb.toString(), null);
		}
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
			Files.move(file, file.resolveSibling(file.getFileName() + ".1"), StandardCopyOption.REPLACE_EXISTING);
		}
		final String body = ((header != null) && !Files.exists(file)) ? (header + text) : text;
		Files.write(file, body.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
	}

	/**
	 * @param bot the bot
	 * @param at the sim time
	 * @param key the situation key or null
	 * @param text the decision
	 * @return one JSON line
	 */
	public static String decisionLine(ColdBot bot, long at, String key, String text)
	{
		return "{\"t\":" + at + ",\"sim\":" + ColdBotStatus.quote(SIM_TIME.format(Instant.ofEpochMilli(at))) + ",\"id\":" + bot.getId() + ",\"name\":" + ColdBotStatus.quote(bot.getName()) + ",\"class\":" + bot.getClassId() + ",\"level\":" + bot.getLevel() + ",\"activity\":" + ColdBotStatus.quote(bot.getActivity()) + ",\"zone\":" + ColdBotStatus.quote(bot.getZone()) + ",\"town\":" + ColdBotStatus.quote(bot.getTown()) + ",\"adena\":" + bot.getAdena() + ",\"key\":" + ColdBotStatus.quote(key) + ",\"text\":" + ColdBotStatus.quote(text) + "}";
	}

	/**
	 * @param bot the bot
	 * @param at the sim time
	 * @return one CSV row matching {@link #SAMPLE_HEADER}
	 */
	public static String sampleRow(ColdBot bot, long at)
	{
		return at + "," + SIM_TIME.format(Instant.ofEpochMilli(at)) + "," + bot.getId() + "," + csv(bot.getName()) + "," + bot.getClassId() + "," + bot.getLevel() + "," + bot.getExpIntoLevel() + "," + bot.getAdena() + "," + csv(bot.getActivity()) + "," + csv(bot.getZone()) + "," + csv(bot.getTown()) + "," + bot.getGearTier() + "," + bot.getSoulshots() + "," + bot.getEscapes() + "," + bot.getDeaths() + "," + String.format(Locale.US, "%.1f", bot.getKills()) + "," + bot.getAdenaEarned() + "," + bot.getItemsWorth();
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
