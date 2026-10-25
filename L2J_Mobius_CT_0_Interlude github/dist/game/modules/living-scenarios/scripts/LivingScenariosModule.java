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
package modules.livingscenarios;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.Shutdown;
import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.LivingClock;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDamageDealt;
import org.l2jmobius.gameserver.modules.GameModule;
import org.l2jmobius.gameserver.modules.ModuleContext;

/**
 * Test only: runs short in-game scenarios against the Living Population once the server is up, writes the results to
 * log/living-scenarios.json and logs one "SCENARIO PASS/FAIL" line each, then shuts the server down (ShutdownWhenDone).
 * Each scenario polls the real game until its condition holds or its time runs out. See MODULE.md.
 */
public class LivingScenariosModule implements GameModule
{
	private static final Logger LOGGER = Logger.getLogger(LivingScenariosModule.class.getName());

	private final List<String> _results = new ArrayList<>();
	private int _passed;
	private volatile int _watchedObjectId; // the live bot under test, for the damage listener
	private final AtomicBoolean _hit = new AtomicBoolean();

	@Override
	public void onEnable(ModuleContext context)
	{
		if (!context.config().getBoolean("Enabled", false))
		{
			return;
		}
		final boolean shutdown = context.config().getBoolean("ShutdownWhenDone", true);
		context.events().onGlobal(EventType.ON_CREATURE_DAMAGE_DEALT, (OnCreatureDamageDealt event) ->
		{
			if ((_watchedObjectId != 0) && (event.getAttacker() != null) && (event.getAttacker().getObjectId() == _watchedObjectId) && (event.getTarget() != null) && event.getTarget().isAttackable())
			{
				_hit.set(true);
			}
		});
		final Thread runner = new Thread(() ->
		{
			try
			{
				runAll();
			}
			catch (Throwable t)
			{
				LOGGER.severe("SCENARIO run stopped: " + t);
				record("run", false, 0, "stopped: " + t);
			}
			write();
			LOGGER.info("SCENARIOS DONE " + _passed + "/" + _results.size() + " passed");
			if (shutdown)
			{
				try
				{
					Shutdown.getInstance().startShutdown(null, 0, false);
				}
				catch (RuntimeException e)
				{
					LOGGER.severe("SCENARIO shutdown failed: " + e);
				}
			}
		}, "LivingScenarios");
		runner.setDaemon(true);
		runner.start();
		LOGGER.info("LivingScenarios: enabled; scenarios start once the population is up.");
	}

	private void runAll() throws InterruptedException
	{
		final LivingPopulationManager manager = LivingPopulationManager.getInstance();

		// 1. population starts
		// (a new bot picks its zone on its first resolve, so wait for one that hunts somewhere)
		// The clock starts once bots exist, so a slow server start does not count against the scenario.
		waitFor(600, () -> manager.botCount() > 0);
		final boolean population = check("population starts", 120, () -> pick(manager) != null, () -> manager.botCount() + " bot(s)");

		// 2. a cold hunting bot goes live on request
		final ColdBot chosen = population ? pick(manager) : null;
		boolean live = false;
		if (chosen == null)
		{
			record("bot goes live on request", false, 0, population ? "no cold hunting bot to pick" : "needs: population starts");
		}
		else
		{
			LOGGER.info("SCENARIO picked " + chosen.getName() + " (level " + chosen.getLevel() + ", " + chosen.getZone() + ")");
			manager.setBotHot(chosen.getName(), true, reply -> LOGGER.info("SCENARIO reply: " + reply));
			live = check("bot goes live on request", 60, () -> livePlayer(chosen) != null, () -> chosen.getName() + " phase " + chosen.getPhase());
		}

		// 3. it fights
		final Player body = (chosen == null) ? null : livePlayer(chosen);
		if (live && (body != null))
		{
			_watchedObjectId = body.getObjectId();
			check("live bot fights", 180, _hit::get, () -> "target " + ((body.getTarget() == null) ? "none" : body.getTarget().getName()) + ", activity " + chosen.getActivity());
			final long exp = body.getExp();
			check("live bot gains experience", 300, () -> body.getExp() > exp, () -> "exp " + body.getExp() + ", level " + body.getLevel() + ", activity " + chosen.getActivity());
		}
		else
		{
			record("live bot fights", false, 0, "needs: bot goes live on request");
			record("live bot gains experience", false, 0, "needs: bot goes live on request");
		}

		// 5. it cools on request
		if (live && (body != null))
		{
			manager.setBotHot(chosen.getName(), false, reply -> LOGGER.info("SCENARIO reply: " + reply));
			check("bot cools on request", 60, () -> (World.getInstance().findObject(body.getObjectId()) == null) && !chosen.isHotLock(), () -> "in world " + (World.getInstance().findObject(body.getObjectId()) != null) + ", hot lock " + chosen.isHotLock());
		}
		else
		{
			record("bot cools on request", false, 0, "needs: bot goes live on request");
		}
		_watchedObjectId = 0;

		// 6. the sim clock runs faster
		if (population)
		{
			final long simStart = LivingClock.now();
			final long resolvedStart = newestResolve(manager);
			final String refused = manager.setSimSpeed(10);
			final long realStart = System.currentTimeMillis();
			final double simMinutes;
			final double realMinutes;
			final boolean resolved;
			try
			{
				Thread.sleep(90_000L); // the first fast tick can be up to one resolve interval (30 s) away
				simMinutes = (LivingClock.now() - simStart) / 60_000.0;
				realMinutes = (System.currentTimeMillis() - realStart) / 60_000.0;
				resolved = newestResolve(manager) > resolvedStart;
			}
			finally
			{
				manager.setSimSpeed(1);
			}
			record("sim clock runs faster", (simMinutes >= 5.0) && resolved, (int) Math.round(realMinutes * 60), String.format(Locale.US, "%.1f sim minutes in %.1f real, bots resolved %s (%s)", simMinutes, realMinutes, resolved, refused));
		}
		else
		{
			record("sim clock runs faster", false, 0, "needs: population starts");
		}

		// 7. the analysis export writes
		final Path samples = Paths.get("log", "LivingPopulation-samples.csv");
		check("analysis export writes", 90, () -> lines(samples) > 1, () -> samples.toAbsolutePath() + " lines " + lines(samples) + " (AnalysisExport on?)");
	}

	/** @return a cold bot hunting alone in a zone (not in a party, which follows its leader; not the Merchant, who never goes live), or null */
	private static ColdBot pick(LivingPopulationManager manager)
	{
		for (ColdBot candidate : manager.bots())
		{
			if (!candidate.isHotLock() && ColdLife.HUNTING.equals(candidate.getActivity()) && (candidate.getZone() != null) && (candidate.getParty() == 0L) && !"Sateya".equalsIgnoreCase(candidate.getName()))
			{
				return candidate;
			}
		}
		return null;
	}

	private static Player livePlayer(ColdBot bot)
	{
		final Player player = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		return ((player != null) && (World.getInstance().findObject(player.getObjectId()) != null)) ? player : null;
	}

	private static long newestResolve(LivingPopulationManager manager)
	{
		long newest = 0;
		for (ColdBot bot : manager.bots())
		{
			newest = Math.max(newest, bot.getLastResolvedAt());
		}
		return newest;
	}

	private static long lines(Path file)
	{
		try
		{
			return Files.exists(file) ? Files.readAllLines(file, StandardCharsets.UTF_8).size() : 0;
		}
		catch (Exception e)
		{
			return 0;
		}
	}

	/** Polls once a second until the condition holds or the time runs out, without recording anything. */
	private static void waitFor(int seconds, BooleanSupplier condition) throws InterruptedException
	{
		final long start = System.currentTimeMillis();
		while (!condition.getAsBoolean() && ((System.currentTimeMillis() - start) < (seconds * 1000L)))
		{
			Thread.sleep(1000L);
		}
	}

	/** Polls once a second until the condition holds or the time runs out, and records the outcome. */
	private boolean check(String name, int seconds, BooleanSupplier condition, java.util.function.Supplier<String> detail) throws InterruptedException
	{
		final long start = System.currentTimeMillis();
		boolean pass = false;
		while (!pass && ((System.currentTimeMillis() - start) < (seconds * 1000L)))
		{
			try
			{
				pass = condition.getAsBoolean();
			}
			catch (RuntimeException e)
			{
				pass = false;
			}
			if (!pass)
			{
				Thread.sleep(1000L);
			}
		}
		String text;
		try
		{
			text = detail.get();
		}
		catch (RuntimeException e)
		{
			text = String.valueOf(e);
		}
		record(name, pass, (int) ((System.currentTimeMillis() - start) / 1000L), text);
		return pass;
	}

	private synchronized void record(String name, boolean pass, int seconds, String detail)
	{
		if (pass)
		{
			_passed++;
		}
		LOGGER.info("SCENARIO " + (pass ? "PASS" : "FAIL") + " " + name + " (" + seconds + "s): " + detail);
		_results.add("{\"name\":" + quote(name) + ",\"pass\":" + pass + ",\"seconds\":" + seconds + ",\"detail\":" + quote(detail) + "}");
	}

	private synchronized void write()
	{
		try
		{
			final Path file = Paths.get("log", "living-scenarios.json");
			Files.createDirectories(file.getParent());
			Files.write(file, ("[\n" + String.join(",\n", _results) + "\n]\n").getBytes(StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			LOGGER.warning("SCENARIO results could not be written: " + e);
		}
	}

	private static String quote(String text)
	{
		return "\"" + String.valueOf(text).replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\"";
	}
}
