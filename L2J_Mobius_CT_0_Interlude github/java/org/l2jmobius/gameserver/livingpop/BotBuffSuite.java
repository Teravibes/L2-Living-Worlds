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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.managers.PhantomBuffs;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.skill.AbnormalType;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.EffectScope;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.enums.SkillFinishType;

/**
 * FreeBuffSuite with templates (config/bot_buffs.txt, {@link BuffTemplates}): the buffs a bot gets for its class, hot on the live character and cold on
 * its fight body. The suite's buffs have no end time while the option is on (a death takes them, and the next check puts them back); with the option off
 * the next check of a hot bot takes off the no-end buffs that are in its class's template. A class with no row (or no file) keeps the phantoms' pre-buff
 * kit as before ({@link PhantomBuffs#applyFullBuffs}).
 */
public final class BotBuffSuite
{
	private static final Logger LOGGER = Logger.getLogger(BotBuffSuite.class.getName());

	private static volatile boolean _on;
	private static volatile boolean _extended;
	private static volatile boolean _everOn; // set when configure sees the option on; stays for the run: only then can a bot wear no-end suite buffs
	private static volatile BuffTemplates _templates; // null: no file
	private static volatile Path _file;
	private static volatile long _fileStamp; // the modified time the templates were read at
	private static volatile long _brokenStamp = -1L; // the modified time of a broken file already logged
	private static volatile long _nextCheckAt; // wall clock: the file's modified time is looked at once a minute
	private static volatile int _generation; // counts the reloads; the cold body key carries it, so bodies are built again with the new rows
	private static final long CHECK_MS = 60_000L;
	private static final Map<String, List<Skill>> RESOLVED = new ConcurrentHashMap<>(); // "classId|x" -> the row's skills that exist; an empty list is a row with none
	private static final Set<Integer> UNKNOWN = ConcurrentHashMap.newKeySet(); // skills the file names that the server has not, logged once

	private BotBuffSuite()
	{
	}

	/**
	 * Reads the template file (also with the option off: the clean-up of a bot that still wears suite buffs needs it).
	 * @param on the FreeBuffSuite option
	 * @param set FreeBuffSuiteSet: Extended, anything else is Normal
	 * @param file the template file
	 */
	public static void configure(boolean on, String set, String file)
	{
		_on = on;
		_everOn |= on;
		_extended = "extended".equalsIgnoreCase((set == null) ? "" : set.trim());
		RESOLVED.clear();
		UNKNOWN.clear();
		_templates = null;
		_file = Path.of(file);
		_fileStamp = 0L;
		_brokenStamp = -1L;
		_generation = 0;
		_nextCheckAt = System.currentTimeMillis() + CHECK_MS;
		if (!Files.isRegularFile(_file))
		{
			LOGGER.info("LivingPopulation: no " + file + ": the free buff suite uses the phantoms' pre-buff kit for every class");
			return;
		}
		load(false);
	}

	/** Reads the file; {@code reload}: the earlier templates stay when the file is broken. */
	private static void load(boolean reload)
	{
		final Path path = _file;
		try
		{
			final long stamp = Files.getLastModifiedTime(path).toMillis();
			final List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
			final java.util.function.IntPredicate dance = id ->
			{
				final Skill skill = SkillData.getInstance().getSkill(id, 1);
				return (skill != null) && skill.isDance();
			};
			final int buffs = (PlayerConfig.BUFFS_MAX_AMOUNT > 0) ? PlayerConfig.BUFFS_MAX_AMOUNT : 20;
			final int dances = (PlayerConfig.DANCES_MAX_AMOUNT > 0) ? PlayerConfig.DANCES_MAX_AMOUNT : 12;
			final BuffTemplates next = BuffTemplates.reload(_templates, lines, dance, buffs, dances, message -> LOGGER.warning("LivingPopulation: " + message));
			_fileStamp = stamp;
			if (next != _templates)
			{
				_templates = next;
				RESOLVED.clear();
				UNKNOWN.clear();
				if (reload)
				{
					_generation++;
					LOGGER.info("LivingPopulation: " + path + " changed: its buff templates are read again (" + next.size() + " rows)");
				}
			}
			else if (reload)
			{
				_brokenStamp = stamp; // kept the old rows: do not read this version again
			}
		}
		catch (Exception e)
		{
			if (!reload || (_brokenStamp != _fileStamp))
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: " + path + " could not be read" + (reload ? ", the earlier templates stay: " : ", the free buff suite uses the pre-buff kit: ") + e.getMessage(), e);
			}
			_brokenStamp = _fileStamp;
		}
	}

	/** Once a minute at most, from the hot wear check: reads the template file again when its modified time changed. A broken file keeps the last good rows. */
	private static void checkReload()
	{
		final long now = System.currentTimeMillis();
		if ((now < _nextCheckAt) || (_file == null))
		{
			return;
		}
		synchronized (BotBuffSuite.class)
		{
			if (now < _nextCheckAt)
			{
				return;
			}
			_nextCheckAt = now + CHECK_MS;
			try
			{
				if (Files.isRegularFile(_file))
				{
					final long stamp = Files.getLastModifiedTime(_file).toMillis();
					if ((stamp != _fileStamp) && (stamp != _brokenStamp))
					{
						load(true);
					}
				}
			}
			catch (Exception e)
			{
				// the next minute looks again
			}
		}
	}

	/** @return whether the free buff suite is on */
	public static boolean isOn()
	{
		return _on;
	}

	/** @return what the cold fight body's key must carry for the suite (nothing with the option off, so the keys are main's) */
	static String keySuffix(int classId)
	{
		return !_on ? "" : ((row(classId) == null) ? "/suiteKit" : (_extended ? "/suiteX" : "/suiteN")) + ((_generation == 0) ? "" : ("g" + _generation));
	}

	/**
	 * Hot: keeps the class's template on the live bot and its servitor.
	 * @return whether the class has a template row; {@code false}: the caller does what it did before (the pre-buff kit)
	 */
	public static boolean keepHot(Player player)
	{
		checkReload();
		final List<Skill> row = row(player.getPlayerClass().getId());
		if (row == null)
		{
			return false;
		}
		putMissing(player, row);
		stripOthers(player, player.getPlayerClass().getId(), row);
		final Summon pet = player.getSummon();
		if ((pet != null) && pet.isServitor() && !pet.isDead())
		{
			putMissing(pet, servitorKit());
		}
		return true;
	}

	/** Hot, option off: takes off the no-end buffs of the class's template (and of the servitor kit) that an earlier run with the option on left. */
	public static void clearHot(Player player)
	{
		final BuffTemplates templates = _templates;
		if (!_everOn || (templates == null))
		{
			return; // the option was never on this run: nothing here put a no-end buff on a bot
		}
		checkReload();
		if (!player.getEffectList().getEffects().isEmpty())
		{
			stripOthers(player, player.getPlayerClass().getId(), List.of());
		}
		final Summon pet = player.getSummon();
		if (pet != null)
		{
			for (BuffInfo info : pet.getEffectList().getEffects())
			{
				if (noEnd(info) && isIn(servitorKit(), info.getSkill().getId()))
				{
					pet.stopSkillEffects(SkillFinishType.REMOVED, info.getSkill().getId());
				}
			}
		}
	}

	/**
	 * Cold: the class's buffs on a fight body, kept (no end time, so no upkeep). A class with no row gets the pre-buff kit, as a hot bot does.
	 * Call only with the option on.
	 */
	static void onBody(Player body, int classId)
	{
		final List<Skill> row = row(classId);
		if (row != null)
		{
			putMissing(body, row);
		}
		else if (PhantomBuffs.lacksFullBuffs(body))
		{
			final PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
			PhantomBuffs.applyFullBuffs(body, (playerClass != null) && (PhantomManager.roleForClass(playerClass) == PhantomManager.PartyRole.TANK));
		}
		// Its servitor (the one its summon skill calls, kept once per template and shared by the bodies that call it) wears the servitor kit as the live one does.
		final ColdRotation.Summoned summon = ColdRotation.summoned(body);
		final Summon shape = (summon == null) ? null : ColdBody.servitor(summon.npcId(), body);
		if (shape != null)
		{
			if (row != null)
			{
				putMissing(shape, servitorKit());
			}
			else if (PhantomBuffs.lacksFullBuffs(shape))
			{
				PhantomBuffs.applyFullBuffsToServitor(shape);
			}
		}
	}

	/** @return the class's skills in the chosen set, or {@code null} for no row */
	private static List<Skill> row(int classId)
	{
		final BuffTemplates templates = _templates;
		return (templates == null) ? null : resolve(templates, classId, _extended);
	}

	private static List<Skill> resolve(BuffTemplates templates, int classId, boolean extended)
	{
		final String key = classId + (extended ? "|x" : "|n");
		final List<Skill> known = RESOLVED.get(key);
		if (known != null)
		{
			return known.isEmpty() ? null : known;
		}
		final List<BuffTemplates.Buff> buffs = templates.forClass(classId, extended);
		final List<Skill> out = new ArrayList<>();
		if (buffs != null)
		{
			for (BuffTemplates.Buff buff : buffs)
			{
				final Skill skill = SkillData.getInstance().getSkill(buff.skillId(), buff.level());
				if (skill == null)
				{
					if (UNKNOWN.add(buff.skillId()))
					{
						LOGGER.warning("LivingPopulation: bot_buffs.txt names skill " + buff.skillId() + ":" + buff.level() + " that the server does not have; it is skipped");
					}
					continue;
				}
				out.add(skill);
			}
		}
		RESOLVED.put(key, out); // a row with no skill left reads as no row (the kit)
		return out.isEmpty() ? null : out;
	}

	private static List<Skill> servitorKit()
	{
		return RESOLVED.computeIfAbsent("servitor", k ->
		{
			final List<Skill> out = new ArrayList<>();
			for (int id : PhantomBuffs.servitorKit())
			{
				final int max = SkillData.getInstance().getMaxLevel(id);
				final Skill skill = (max > 0) ? SkillData.getInstance().getSkill(id, max) : null;
				if (skill != null)
				{
					out.add(skill);
				}
			}
			return out;
		});
	}

	private static void putMissing(Creature target, List<Skill> skills)
	{
		for (Skill skill : skills)
		{
			final AbnormalType type = skill.getAbnormalType();
			if (type == AbnormalType.NONE)
			{
				if (target.isAffectedBySkill(skill.getId()))
				{
					continue;
				}
			}
			else
			{
				final BuffInfo held = target.getEffectList().getBuffInfoByAbnormalType(type);
				if ((held != null) && (held.getSkill().getAbnormalLevel() >= skill.getAbnormalLevel()))
				{
					continue; // it holds the slot as strong or stronger: ours would be turned away every check
				}
			}
			putNoEnd(target, skill);
		}
	}

	/** Puts a buff on the target as {@link Skill#applyEffects(Creature, Creature)} does, but with no end time (-1, as a toggle has). */
	private static void putNoEnd(Creature target, Skill skill)
	{
		if (!skill.isContinuous())
		{
			skill.applyEffects(target, target);
			return;
		}
		final BuffInfo info = new BuffInfo(target, target, skill);
		info.setAbnormalTime(-1);
		skill.applyEffectScope(EffectScope.GENERAL, info, true, true);
		if (target.isPlayable())
		{
			skill.applyEffectScope(EffectScope.PVP, info, true, true);
		}
		target.getEffectList().add(info);
	}

	/** Takes off the no-end buffs the class's template (both sets) names that are not in {@code keep}: the other set's, after the set was changed. */
	private static void stripOthers(Player player, int classId, List<Skill> keep)
	{
		final BuffTemplates templates = _templates;
		if (templates == null)
		{
			return;
		}
		final Set<Integer> mine = new HashSet<>();
		for (Skill skill : keep)
		{
			mine.add(skill.getId());
		}
		final Set<Integer> named = new HashSet<>();
		for (boolean extended : new boolean[] {false, true})
		{
			final List<BuffTemplates.Buff> buffs = templates.forClass(classId, extended);
			if (buffs != null)
			{
				buffs.forEach(b -> named.add(b.skillId()));
			}
		}
		for (BuffInfo info : player.getEffectList().getEffects())
		{
			final int id = info.getSkill().getId();
			if (noEnd(info) && named.contains(id) && !mine.contains(id))
			{
				player.stopSkillEffects(SkillFinishType.REMOVED, id);
			}
		}
	}

	private static boolean noEnd(BuffInfo info)
	{
		return info.isKeptNoEnd();
	}

	private static boolean isIn(List<Skill> skills, int id)
	{
		for (Skill skill : skills)
		{
			if (skill.getId() == id)
			{
				return true;
			}
		}
		return false;
	}
}
