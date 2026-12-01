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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Phase snapshots (game part): reads the phase file and moves a newborn bot to its phase. The rules that pick the band, level and
 * class are in {@link PhaseSnapshot}; a custom bot's starting level uses the same step ({@link CustomBots#startOf}). Runs only when the
 * manager births a fresh population or a custom bot (never on a bot that already exists), on
 * the bot's row, so a cold bot and a bot that later goes hot (the handoff reads level, class, skills, gear and supplies from the row)
 * are the same character.
 */
final class PhaseSnapshots
{
	private static final Logger LOGGER = Logger.getLogger(PhaseSnapshots.class.getName());
	private static final String FOLDER = "modules/living-population/config/";

	/** The shortcuts are logged on the first bot only. */
	private static volatile boolean _shortcutsLogged;

	private PhaseSnapshots()
	{
	}

	/**
	 * What the manager gives {@link #apply}.
	 * @param catalog the zones, or null when travel is off (the bot then stays where it was born)
	 * @param gear the gear catalog, or null while item data is not ready (the bot then keeps no gear)
	 * @param skillTree a class's skill tree, or null when skills are not tracked
	 * @param supply the supply tuning
	 * @param spiritshotsPerKill a mystic's spiritshots per kill
	 * @param tierStep levels per gear tier
	 * @param shotOf the shot item a bot fires
	 * @param occupancy bots per zone (updated as bots are placed)
	 * @param capacity a zone's capacity
	 * @param quests the class quest tables (quest_classes.tsv), or null when they are not loaded (no class quest is then recorded)
	 */
	record Env(ZoneCatalog catalog, GearCatalog gear, Function<Integer, List<SkillPlanner.Entry>> skillTree, SupplyPlanner.Params supply, double spiritshotsPerKill, int tierStep, ToIntFunction<ColdBot> shotOf, Map<String, Integer> occupancy, int capacity, ColdQuest.Data quests)
	{
	}

	/**
	 * @param fileName module.ini PhaseFile: a plain file name in the module's config folder (empty is off)
	 * @param maxLevel the highest level a bot may have
	 * @return the plan, or null when the setting is off, the file cannot be read or it has wrong lines (each is logged in plain words)
	 */
	static PhaseSnapshot.Plan load(String fileName, int maxLevel)
	{
		if ((fileName == null) || fileName.isBlank())
		{
			return null;
		}
		final String name = fileName.trim();
		if (name.contains("/") || name.contains("\\") || name.contains(".."))
		{
			LOGGER.warning("LivingPopulation: PhaseFile must be a plain file name in " + FOLDER + ", not \"" + name + "\". No phase is applied.");
			return null;
		}
		final List<String> lines;
		try
		{
			lines = Files.readAllLines(Path.of(FOLDER + name));
		}
		catch (IOException e)
		{
			LOGGER.warning("LivingPopulation: cannot read the phase file " + FOLDER + name + ": " + e.getMessage() + ". No phase is applied.");
			return null;
		}
		final PhaseSnapshot.Parsed parsed = PhaseSnapshot.parse(lines, maxLevel);
		if (parsed.plan() == null)
		{
			parsed.errors().forEach(error -> LOGGER.warning("LivingPopulation: phase file " + name + ": " + error));
			LOGGER.warning("LivingPopulation: the phase file has errors, so no phase is applied and the bots are born at level 1.");
		}
		return parsed.plan();
	}

	/**
	 * Moves a newborn bot (already in the table, so it has its id) to its phase: level, class on its path, skills it would have
	 * learned and the SP for the ones it learns next, gear of the band's grade for its role, supplies, adena, a zone that fits and
	 * its class change quests recorded as done.
	 * @param bot the bot
	 * @param result what it becomes
	 * @param env the manager's data
	 * @param now sim time
	 */
	static void apply(ColdBot bot, PhaseSnapshot.Result result, Env env, long now)
	{
		synchronized (bot)
		{
			// All or nothing: the helpers read the bot as they go (class, level, gear), so they run on the bot itself, and a failure puts back what the newborn row had.
			final Start start = new Start(bot);
			try
			{
				final int level = result.level();
				bot.setLevel(level);
				bot.setExpIntoLevel(0L); // the exp of the level itself; nothing into the next
				bot.setClassId(result.classId());
				if (result.classId() != start.classId())
				{
					bot.setClassSince(now);
				}
				bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, result.adena()));
				// Skills: every skill level its level allows, as a bot that had always learned on time.
				if (env.skillTree() != null)
				{
					final Map<Integer, Integer> known = new TreeMap<>();
					SkillPlanner.grantAll(env.skillTree().apply(bot.getClassId()), known, level);
					bot.setSkills(SkillPlanner.encode(known));
				}
				final String gearNote = dress(bot, result, env);
				supply(bot, level, env);
				final String zoneNote = place(bot, level, env);
				// Last, so nothing after them can fail: the row's SP and quest records are not in Start (a newborn has none).
				final String spNote = nextSkillsSp(bot, level, env);
				final List<Integer> quests = PhaseSnapshot.classQuests(env.quests(), start.classId(), bot.getClassId());
				quests.forEach(bot::addQuestDone);
				bot.getDecisions().add(now, null, "Phase snapshot: born as a level " + level + " " + ClassPath.name(bot.getClassId()) + " in " + LivingGear.gradeName(result.band().grade()) + " grade gear (band " + result.band().percent() + "% of levels " + result.band().minLevel() + "-" + result.band().maxLevel() + "). " + gearNote + zoneNote + spNote + (quests.isEmpty() ? "" : (" Its " + quests.size() + " class change quests count as done.")));
			}
			catch (RuntimeException e)
			{
				start.restore(bot);
				throw e;
			}
			logShortcuts();
		}
	}

	/** What a newborn row holds that {@link #apply} changes, to put back when a step fails. */
	private record Start(int level, long exp, int classId, long classSince, long adena, String skills, String gear, int gearTier, boolean rewardClaimed, long potions, long escapes, int shotItem, long soulshots, int arrowItem, long arrows, int x, int y, int z, String zone, String town, TravelLeg leg, String activity)
	{
		Start(ColdBot bot)
		{
			this(bot.getLevel(), bot.getExpIntoLevel(), bot.getClassId(), bot.getClassSince(), bot.getAdena(), bot.getSkills(), bot.getGear(), bot.getGearTier(), bot.isRewardClaimed(), bot.getPotions(), bot.getEscapes(), bot.getShotItem(), bot.getSoulshots(), bot.getArrowItem(), bot.getArrows(), bot.getX(), bot.getY(), bot.getZ(), bot.getZone(), bot.getTown(), bot.getLeg(), bot.getActivity());
		}

		void restore(ColdBot bot)
		{
			bot.setLevel(level);
			bot.setExpIntoLevel(exp);
			bot.setClassId(classId);
			bot.setClassSince(classSince);
			bot.setAdena(adena);
			bot.setSkills(skills);
			bot.setGear(gear);
			bot.setGearTier(gearTier);
			bot.setRewardClaimed(rewardClaimed);
			bot.setPotions(potions);
			bot.setEscapes(escapes);
			bot.setShotItem(shotItem);
			bot.setSoulshots(soulshots);
			bot.setArrows(arrowItem, arrows);
			bot.setX(x);
			bot.setY(y);
			bot.setZ(z);
			bot.setZone(zone);
			bot.setTown(town);
			bot.setLeg(leg);
			bot.setActivity(activity);
		}
	}

	/** The gear the bot would want at its grade, by the same rules a bot's shopping list uses with an open purse (not a GM shop set). */
	private static String dress(ColdBot bot, PhaseSnapshot.Result result, Env env)
	{
		if (env.gear() == null)
		{
			return "No gear (item data not ready). ";
		}
		final LivingGear.Fit fit = ColdLife.classFit(env.gear(), bot.getClassId(), bot.getId(), bot.getLevel());
		final Map<LivingGear.Slot, Integer> set = env.gear().kit(fit, result.band().grade(), ColdLife.wearerOf(bot, fit));
		if (set.isEmpty())
		{
			return "No " + LivingGear.gradeName(result.band().grade()) + " set exists for its class. ";
		}
		ColdLife.setGear(bot, set, env.gear());
		return "Wears a set of " + set.size() + " pieces. ";
	}

	/**
	 * Its SP: what the skills it learns next cost (it knows every skill of its level, so the trainer's next lesson is the next level's
	 * skills, SkillPlanner.learn); when its class's tree opens nothing more, the tree of the class it changes into next.
	 */
	private static String nextSkillsSp(ColdBot bot, int level, Env env)
	{
		final Map<Integer, Integer> known = SkillPlanner.decode(bot.getSkills());
		if ((env.skillTree() == null) || (known == null))
		{
			return "";
		}
		long sp = SkillPlanner.spForNext(env.skillTree().apply(bot.getClassId()), known, level);
		final int next = ClassPath.next(bot.getClassId(), bot.getId(), bot.getName());
		if ((sp == 0L) && (next >= 0))
		{
			sp = SkillPlanner.spForNext(env.skillTree().apply(next), known, level);
		}
		bot.setSp(sp);
		return " Has " + DecisionLog.num(sp) + " SP for its next skills.";
	}

	/** Shots, potions and escapes by the supply rules' own stock targets (the flat ones every bot starts with before its first hunting span). */
	private static void supply(ColdBot bot, int level, Env env)
	{
		SupplyPlanner.Params params = env.supply().withPotionStock(LivingSupplies.potionStockFor(bot.getClassId(), env.supply().potionStock()));
		if (LivingGear.allowedGrade(level) == 0)
		{
			params = params.noGrade(ColdLife._noGradeSoulshots, ColdLife._noGradePotions);
		}
		if (LivingSupplies.isMystic(bot.getClassId()))
		{
			params = params.withSoulshotsPerKill(env.spiritshotsPerKill());
		}
		bot.setRewardClaimed(true);
		bot.setPotions(params.potionStock());
		bot.setEscapes(params.escapeStock());
		final long shots = SupplyPlanner.soulshotTarget(true, params);
		final int shot = env.shotOf().applyAsInt(bot);
		bot.setShotItem(shot);
		bot.setSoulshots(shots);
		final int arrow = ColdLife.arrowFor(bot, env.gear(), env.tierStep());
		if (arrow != 0)
		{
			bot.setArrows(arrow, shots);
		}
	}

	/** Puts the bot in a zone that fits its level, by the zone chooser (level fit, route and crowding), from the town nearest its birthplace. */
	private static String place(ColdBot bot, int level, Env env)
	{
		if (env.catalog() == null)
		{
			return "Travel is off, so it stays where it was born.";
		}
		final ZoneCatalog.Town town = env.catalog().nearestShoppingTown(ColdLifeTravel.point(bot));
		final ZoneChooser.Situation situation = new ZoneChooser.Situation(level, bot.getRace(), null, town, Long.MAX_VALUE / 4L, env.occupancy(), env.capacity(), null, true, true);
		final ZoneChooser.Choice choice = ZoneChooser.choose(situation, env.catalog(), null);
		if (choice == null)
		{
			return "No zone fits it, so it stays where it was born.";
		}
		final ZoneCatalog.Zone zone = choice.zone();
		ColdLifeTravel.moveTo(bot, zone.center());
		bot.setZone(zone.name());
		bot.setTown(null);
		bot.setLeg(null);
		bot.setActivity(ColdLife.HUNTING);
		env.occupancy().merge(zone.name(), 1, Integer::sum);
		return "Hunts in " + zone.name() + ".";
	}

	private static void logShortcuts()
	{
		if (_shortcutsLogged)
		{
			return;
		}
		_shortcutsLogged = true;
		// shortcut: the zone comes from the chooser's level-fit rule, not the zone-worth scorer (no hunting span has run for the bot yet); upgrade by building a ColdLife context at birth.
		// shortcut: no quest progress beyond its class change quests (no Noblesse, subclasses, pets, hennas) and no clan; upgrade when those have a "state at level" rule.
		// shortcut: a dungeon zone is entered at its hunting spot without the gate walk; upgrade by placing the bot at the entrance.
		LOGGER.info("LivingPopulation: phase snapshot shortcuts: the zone is picked by level fit without the zone-worth scorer, no quest progress beyond the class change quests (no Noblesse, subclass, pet or henna) and no clan is given and a dungeon zone is entered at its hunting spot without the gate walk.");
	}

	/** Logs a failure of the whole step for one bot (the bot is then an ordinary level 1 newborn row). */
	static void failed(ColdBot bot, Exception e)
	{
		LOGGER.log(Level.WARNING, "LivingPopulation: the phase snapshot of " + bot.getName() + " failed: " + e.getMessage(), e);
	}
}
