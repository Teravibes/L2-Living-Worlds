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
package modules.combatmeasure;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.modules.GameModule;
import org.l2jmobius.gameserver.modules.ModuleDamage;
import org.l2jmobius.gameserver.modules.ModuleContext;

/**
 * Test only: counts phantom weapon hits against skill hits by class (phase 1 of the playstyle work: measure before
 * tuning), and writes the totals to log/combat-measure.csv every few minutes.
 */
public class CombatMeasureModule implements GameModule
{
	private static final Logger LOGGER = Logger.getLogger(CombatMeasureModule.class.getName());
	private static final int WEAPON_HITS = 0;
	private static final int WEAPON_DAMAGE = 1;
	private static final int SKILL_HITS = 2;
	private static final int SKILL_DAMAGE = 3;
	/** Class name to {weapon hits, weapon damage, skill hits, skill damage}. */
	private static final Map<String, AtomicLongArray> TOTALS = new ConcurrentHashMap<>();

	@Override
	public void onEnable(ModuleContext context)
	{
		if (!context.config().getBoolean("Enabled", false))
		{
			return;
		}
		final long minutes = Math.max(1, context.config().getInt("IntervalMinutes", 5));
		context.damage().addListener((attacker, target, damage, skill, damageOverTime) -> count(context, attacker, damage, skill, damageOverTime));
		ThreadPool.scheduleAtFixedRate(CombatMeasureModule::write, minutes * 60000L, minutes * 60000L);
		LOGGER.info("Combat measuring on: writing log/combat-measure.csv every " + minutes + " minute(s).");
	}

	private static void count(ModuleContext context, Creature attacker, double damage, Skill skill, boolean damageOverTime)
	{
		// Reflected damage also comes with a null skill; it is neither a weapon hit nor a skill hit.
		if (damageOverTime || (attacker == null) || !attacker.isPlayer() || ModuleDamage.isReflected())
		{
			return;
		}
		final Player player = attacker.asPlayer();
		if (!context.duels().isPhantom(player))
		{
			return;
		}
		final AtomicLongArray totals = TOTALS.computeIfAbsent(player.getPlayerClass().name(), k -> new AtomicLongArray(4));
		final long dealt = Math.round(damage);
		if (skill == null)
		{
			totals.incrementAndGet(WEAPON_HITS);
			totals.addAndGet(WEAPON_DAMAGE, dealt);
		}
		else
		{
			totals.incrementAndGet(SKILL_HITS);
			totals.addAndGet(SKILL_DAMAGE, dealt);
		}
	}

	private static void write()
	{
		final List<String> classes = new ArrayList<>(TOTALS.keySet());
		Collections.sort(classes);
		final StringBuilder csv = new StringBuilder("class,weapon_hits,weapon_damage,skill_hits,skill_damage,skill_hit_share,skill_damage_share\n");
		for (String name : classes)
		{
			final AtomicLongArray t = TOTALS.get(name);
			final long hits = t.get(WEAPON_HITS) + t.get(SKILL_HITS);
			final long dealt = t.get(WEAPON_DAMAGE) + t.get(SKILL_DAMAGE);
			csv.append(name).append(',').append(t.get(WEAPON_HITS)).append(',').append(t.get(WEAPON_DAMAGE)).append(',').append(t.get(SKILL_HITS)).append(',').append(t.get(SKILL_DAMAGE)).append(',');
			csv.append(String.format(Locale.ROOT, "%.3f", (hits == 0) ? 0.0 : (double) t.get(SKILL_HITS) / hits)).append(',');
			csv.append(String.format(Locale.ROOT, "%.3f", (dealt == 0) ? 0.0 : (double) t.get(SKILL_DAMAGE) / dealt)).append('\n');
		}
		try
		{
			final Path out = Paths.get("log", "combat-measure.csv");
			Files.createDirectories(out.getParent());
			Files.write(out, csv.toString().getBytes(StandardCharsets.UTF_8));
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "Could not write log/combat-measure.csv.", e);
		}
	}
}
