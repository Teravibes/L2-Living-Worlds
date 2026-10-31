/*
 * Copyright (c) 2013 L2jMobius
 * 
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 * 
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 * 
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package modules.livingmeasure;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.Shutdown;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.model.events.Containers;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.actor.npc.attackable.OnAttackableKill;
import org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener;
import org.l2jmobius.gameserver.modules.GameModule;
import org.l2jmobius.gameserver.modules.ModuleContext;

/**
 * Test only: the hot-vs-cold measuring run of Cold Bot Sim 4.0 (design section 12). It picks the solo hunting bots to
 * measure (the lowest ids hunting solo; the cold half measures the ids the hot half picked), keeps them live or leaves them cold
 * for the run, and writes each bot's experience, adena and deaths an hour to log/living-measure-MODE.csv.
 */
public class LivingMeasureModule implements GameModule
{
	private static final Logger LOGGER = Logger.getLogger(LivingMeasureModule.class.getName());
	/** Hot kills by killer name, counted while the run is on. */
	private static final Map<String, AtomicLong> HOT_KILLS = new ConcurrentHashMap<>();
	/** Hot kills by killer name and monster type. */
	private static final Map<String, Map<Integer, AtomicLong>> HOT_TYPES = new ConcurrentHashMap<>();
	private static volatile boolean _counting;

	@Override
	public void onEnable(ModuleContext context)
	{
		if (!context.config().getBoolean("Enabled", false))
		{
			return;
		}
		final boolean hot = "hot".equalsIgnoreCase(context.config().getString("Mode", "hot"));
		final int count = Math.max(1, context.config().getInt("Bots", 20));
		final long minutes = Math.max(1, context.config().getInt("Minutes", 30));
		final boolean shutdown = context.config().getBoolean("ShutdownWhenDone", true);
		final Thread runner = new Thread(() ->
		{
			try
			{
				run(hot, count, minutes);
			}
			catch (Exception e)
			{
				LOGGER.severe("MEASURE run stopped: " + e);
			}
			finally
			{
				LOGGER.info("MEASURE DONE");
				if (shutdown)
				{
					Shutdown.getInstance().startShutdown(null, 0, false);
				}
			}
		}, "LivingMeasure");
		runner.setDaemon(true);
		runner.start();
	}

	private static void run(boolean hot, int count, long minutes) throws InterruptedException, IOException
	{
		final LivingPopulationManager manager = LivingPopulationManager.getInstance();
		final long waitUntil = System.currentTimeMillis() + 600_000L;
		while ((manager.botCount() == 0) && (System.currentTimeMillis() < waitUntil))
		{
			Thread.sleep(2000);
		}
		Thread.sleep(60_000L); // the first resolves place the bots in their zones
		final List<ColdBot> all = new ArrayList<>();
		for (ColdBot bot : manager.bots())
		{
			if (!bot.isHotLock() && ColdLife.HUNTING.equals(bot.getActivity()) && (bot.getZone() != null) && (bot.getParty() == 0L) && !"Sateya".equalsIgnoreCase(bot.getName()))
			{
				all.add(bot);
			}
		}
		all.sort(Comparator.comparingLong(ColdBot::getId));
		// The hot half writes the bots it picked; the cold half measures the same ones (whatever they are doing), so the two compare one set.
		final Path picksFile = Paths.get("log", "living-measure-picks.txt");
		List<ColdBot> picked = all.subList(0, Math.min(count, all.size()));
		if (hot)
		{
			final StringBuilder ids = new StringBuilder();
			picked.forEach(b -> ids.append(b.getId()).append('\n'));
			Files.createDirectories(picksFile.getParent());
			Files.write(picksFile, ids.toString().getBytes(StandardCharsets.UTF_8));
		}
		else if (Files.exists(picksFile))
		{
			final List<ColdBot> same = new ArrayList<>();
			for (String line : Files.readAllLines(picksFile, StandardCharsets.UTF_8))
			{
				for (ColdBot bot : manager.bots())
				{
					if (!line.isBlank() && (bot.getId() == Long.parseLong(line.trim())))
					{
						same.add(bot);
					}
				}
			}
			picked = same;
			LOGGER.info("MEASURE measures the " + same.size() + " bots the hot half picked");
		}
		final int n = picked.size();
		final long[] exp0 = new long[n];
		final long[] adena0 = new long[n];
		final int[] deaths0 = new int[n];
		final int[] level0 = new int[n];
		final String[] zone0 = new String[n];
		final List<java.util.Set<Integer>> zoneMobs = new ArrayList<>();
		for (int i = 0; i < n; i++)
		{
			final ColdBot bot = picked.get(i);
			exp0[i] = totalExp(bot);
			adena0[i] = bot.getAdena() + bot.getItemsWorth() + Math.max(0L, bot.getLoot());
			deaths0[i] = bot.getDeaths();
			level0[i] = bot.getLevel();
			zone0[i] = bot.getZone();
			LOGGER.info("MEASURE baseline " + bot.getName() + " level " + bot.getLevel() + " zone " + bot.getZone() + " activity " + bot.getActivity() + ", " + bot.getColdTally()[0] + " kills so far, last resolved " + ((org.l2jmobius.gameserver.livingpop.LivingClock.now() - bot.getLastResolvedAt()) / 1000) + " s ago");
			final org.l2jmobius.gameserver.livingpop.ZoneCatalog.Zone zone = manager.catalog().zone(bot.getZone());
			final java.util.Set<Integer> mobs = new java.util.HashSet<>();
			if (zone != null)
			{
				zone.monsters().forEach(m -> mobs.add(m.npcId()));
			}
			zoneMobs.add(mobs);
			if (hot)
			{
				manager.setBotHot(bot.getName(), true, reply -> LOGGER.info("MEASURE " + reply));
			}
		}
		final long[][] tally0 = new long[n][];
		final List<Map<Integer, Long>> types0 = new ArrayList<>();
		for (int i = 0; i < n; i++)
		{
			tally0[i] = picked.get(i).getColdTally();
			types0.add(picked.get(i).getColdKillTypes());
		}
		Containers.Global().addListener(new ConsumerEventListener(Containers.Global(), EventType.ON_ATTACKABLE_KILL, (OnAttackableKill event) ->
		{
			if (_counting && (event.getAttacker() != null))
			{
				HOT_KILLS.computeIfAbsent(event.getAttacker().getName(), k -> new AtomicLong()).incrementAndGet();
				HOT_TYPES.computeIfAbsent(event.getAttacker().getName(), k -> new ConcurrentHashMap<>()).computeIfAbsent(event.getTarget().getId(), k -> new AtomicLong()).incrementAndGet();
			}
		}, LivingMeasureModule.class));
		_counting = true;
		LOGGER.info("MEASURE " + (hot ? "hot" : "cold") + " run of " + n + " bots for " + minutes + " minutes started");
		final long start = System.currentTimeMillis();
		// Every second, for each bot (hot and cold alike, from its row): whether it hunts in the zone it started in, the kills of that zone's
		// monsters so far, and the longest stretch of such hunting without one (a bot stuck on terrain or on an empty spot shows a long one).
		// Hot: what the live body does (fight, rest, walk, other), to set against the cold time split.
		final long[][] hotTime = new long[n][4];
		final long[] huntSec = new long[n];
		final long[] dryNow = new long[n];
		final long[] dryMax = new long[n];
		final long[] liveSec = new long[n];
		final List<Map<Integer, Long>> seen = new ArrayList<>(); // the zone kills by type at the last second
		final List<Map<Integer, Long>> counted = new ArrayList<>(); // the zone kills by type made while it hunted its zone
		for (int i = 0; i < n; i++)
		{
			seen.add(new java.util.HashMap<>());
			counted.add(new java.util.HashMap<>());
		}
		while ((System.currentTimeMillis() - start) < (minutes * 60_000L))
		{
			Thread.sleep(1000L);
			for (int i = 0; i < n; i++)
			{
				final ColdBot bot = picked.get(i);
				final boolean inZone = ColdLife.isHunting(bot.getActivity()) && zone0[i].equals(bot.getZone());
				// Only the kills made while it hunts its zone count (a hot bot fighting on the road, or in town, is not measured).
				final Map<Integer, Long> now = zoneKillTypes(hot, bot, zoneMobs.get(i), types0.get(i));
				long fresh = 0;
				for (Map.Entry<Integer, Long> e : now.entrySet())
				{
					final long d = e.getValue() - seen.get(i).getOrDefault(e.getKey(), 0L);
					if ((d > 0) && inZone)
					{
						counted.get(i).merge(e.getKey(), d, Long::sum);
						fresh += d;
					}
				}
				seen.set(i, now);
				if (inZone)
				{
					huntSec[i]++;
					dryNow[i] = (fresh > 0) ? 0 : (dryNow[i] + 1);
					dryMax[i] = Math.max(dryMax[i], dryNow[i]);
				}
				if (!hot)
				{
					continue;
				}
				final org.l2jmobius.gameserver.model.actor.Player p = org.l2jmobius.gameserver.model.World.getInstance().getPlayer(bot.getName());
				if ((p == null) || p.isDead())
				{
					continue;
				}
				liveSec[i]++;
				final boolean liveTarget = (p.getTarget() instanceof org.l2jmobius.gameserver.model.actor.instance.Monster) && !((org.l2jmobius.gameserver.model.actor.instance.Monster) p.getTarget()).isDead();
				hotTime[i][p.isSitting() ? 1 : (p.isAttackingNow() || p.isCastingNow()) ? 0 : p.isMoving() ? 2 : liveTarget ? 0 : 3]++;
			}
		}
		final double hours = (System.currentTimeMillis() - start) / 3_600_000.0;
		_counting = false;
		if (hot)
		{
			for (ColdBot bot : picked)
			{
				manager.setBotHot(bot.getName(), false, reply -> LOGGER.info("MEASURE " + reply));
			}
			Thread.sleep(30_000L); // they cool and are captured back to their rows
		}
		final StringBuilder csv = new StringBuilder("name,class,level_start,level_end,zone,exp_per_hour,adena_per_hour,deaths_per_hour,kills_per_hour,fight_share,rest_share,walk_share,search_share,zone_hunt_hours,zone_kills,zone_formula_exp,max_dry_minutes,deaths,live_share\n");
		for (int i = 0; i < n; i++)
		{
			final ColdBot bot = picked.get(i);
			final long[] tally = bot.getColdTally();
			final double coldMs = Math.max(1, (tally[1] - tally0[i][1]) + (tally[2] - tally0[i][2]) + (tally[3] - tally0[i][3]) + (tally[4] - tally0[i][4]));
			final double[] share = new double[4];
			final double samples = Math.max(1, hotTime[i][0] + hotTime[i][1] + hotTime[i][2] + hotTime[i][3]);
			for (int k = 0; k < 4; k++)
			{
				share[k] = hot ? (hotTime[i][k] / samples) : ((tally[k + 1] - tally0[i][k + 1]) / coldMs); // hot: the samples (fight, rest, walk, other)
			}
			final AtomicLong hotKills = HOT_KILLS.get(bot.getName());
			final double kills = hot ? ((hotKills == null) ? 0 : hotKills.get()) : (tally[0] - tally0[i][0]);
			// The zone's kills, priced by the server's own per-kill formula (Attackable.soloExpSp at the bot's starting level, no rate stats), the same way for both runs.
			double formulaExp = 0;
			for (Map.Entry<Integer, Long> e : counted.get(i).entrySet())
			{
				final org.l2jmobius.gameserver.model.actor.instance.Monster mob = org.l2jmobius.gameserver.livingpop.ColdBody.monster(e.getKey());
				formulaExp += (mob == null) ? 0 : (mob.soloExpSp(level0[i])[0] * e.getValue());
			}
			csv.append(String.format(Locale.US, "%s,%d,%d,%d,%s,%.0f,%.0f,%.2f,%.0f,%.2f,%.2f,%.2f,%.2f,%.4f,%d,%.0f,%.1f,%d,%.2f%n", bot.getName(), bot.getClassId(), level0[i], bot.getLevel(), zone0[i], (totalExp(bot) - exp0[i]) / hours, ((bot.getAdena() + bot.getItemsWorth() + Math.max(0L, bot.getLoot())) - adena0[i]) / hours, (bot.getDeaths() - deaths0[i]) / hours, kills / hours, share[0], share[1], share[2], share[3], huntSec[i] / 3600.0, counted.get(i).values().stream().mapToLong(Long::longValue).sum(), formulaExp, dryMax[i] / 60.0, bot.getDeaths() - deaths0[i], hot ? (liveSec[i] / Math.max(1.0, hours * 3600.0)) : 1.0));
		}
		// Kills by monster type (with its level), to compare what hot and cold bots hunt.
		final StringBuilder kinds = new StringBuilder("name,npc,level,kills\n");
		for (int i = 0; i < n; i++)
		{
			final ColdBot bot = picked.get(i);
			final Map<Integer, Long> counts = new java.util.TreeMap<>();
			if (hot)
			{
				final Map<Integer, AtomicLong> got = HOT_TYPES.get(bot.getName());
				if (got != null)
				{
					got.forEach((id, k) -> counts.put(id, k.get()));
				}
			}
			else
			{
				final Map<Integer, Long> was = types0.get(i);
				bot.getColdKillTypes().forEach((id, k) -> counts.put(id, k - was.getOrDefault(id, 0L)));
			}
			for (Map.Entry<Integer, Long> entry : counts.entrySet())
			{
				if (entry.getValue() > 0)
				{
					final org.l2jmobius.gameserver.model.actor.templates.NpcTemplate t = org.l2jmobius.gameserver.data.xml.NpcData.getInstance().getTemplate(entry.getKey());
					kinds.append(String.format(Locale.US, "%s,%d,%d,%d%n", bot.getName(), entry.getKey(), (t == null) ? 0 : t.getLevel(), entry.getValue()));
				}
			}
		}
		Files.write(Paths.get("log", "living-measure-" + (hot ? "hot" : "cold") + "-kinds.csv"), kinds.toString().getBytes(StandardCharsets.UTF_8));
		final Path out = Paths.get("log", "living-measure-" + (hot ? "hot" : "cold") + ".csv");
		Files.createDirectories(out.getParent());
		Files.write(out, csv.toString().getBytes(StandardCharsets.UTF_8));
		LOGGER.info("MEASURE wrote " + out.toAbsolutePath());
	}

	/** @return the bot's kills of its starting zone's monsters since the run began, by type (hot: the kill events; cold: its row's kill tally) */
	private static Map<Integer, Long> zoneKillTypes(boolean hot, ColdBot bot, java.util.Set<Integer> mobs, Map<Integer, Long> before)
	{
		final Map<Integer, Long> out = new java.util.HashMap<>();
		if (hot)
		{
			final Map<Integer, AtomicLong> got = HOT_TYPES.get(bot.getName());
			if (got != null)
			{
				got.forEach((id, k) -> {
					if (mobs.contains(id))
					{
						out.put(id, k.get());
					}
				});
			}
		}
		else
		{
			bot.getColdKillTypes().forEach((id, k) -> {
				if (mobs.contains(id) && (k > before.getOrDefault(id, 0L)))
				{
					out.put(id, k - before.getOrDefault(id, 0L));
				}
			});
		}
		return out;
	}

	private static long totalExp(ColdBot bot)
	{
		return ExperienceData.getInstance().getExpForLevel(bot.getLevel()) + bot.getExpIntoLevel();
	}
}
