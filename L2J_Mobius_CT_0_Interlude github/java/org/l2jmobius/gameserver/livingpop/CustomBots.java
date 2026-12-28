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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Custom bots (pure part): Living Population bots designed by a GM, the control panel or (when the host allows it) a player on the
 * Community Board. A design is a name, race, sex, look, class path (its final class), playstyle (the bot's greed: how much it weighs
 * adena against experience when it picks a zone), home town and starting level. The designs are kept in one file the module owns
 * (LivingPopulation-custombots.txt, next to the snapshot file).
 *
 * <p>This class holds the designs and their rules: validation (the same for every place a design is made), which fields lock once the
 * bot is born, the slot plan (custom bots take the place of random bots, never on top; extras wait in line), the population reset
 * (every design switched off, kept), the start a bot of a starting level gets, and the file format. Making the bot is the manager's.
 */
public final class CustomBots
{
	/** The game's character creation ranges (CharacterCreate): face A-C, hair color A-D. */
	public static final int MAX_FACE = 2;
	/** Hair style A-E for a male character (CharacterCreate, FPC-748). */
	public static final int MAX_HAIR_STYLE_MALE = 4;
	/** Hair style A-G for a female character (CharacterCreate, FPC-748). */
	public static final int MAX_HAIR_STYLE_FEMALE = 6;
	public static final int MAX_HAIR_COLOR = 3;

	/**
	 * @param female a female character
	 * @return the highest hair style the game lets that sex take
	 */
	public static int maxHairStyle(boolean female)
	{
		return female ? MAX_HAIR_STYLE_FEMALE : MAX_HAIR_STYLE_MALE;
	}
	public static final int MAX_START_LEVEL = 80;
	public static final int DEFAULT_GREED = 50;
	/** A design's class path ends at a third class (ClassPath tier 3): every Interlude line has one. */
	public static final int FINAL_TIER = 3;
	/** Who made a design from the GM command or the control panel (no per-account limit); a board design carries the player's account. */
	public static final String ADMIN = "";
	/** module.ini CustomBotStartAdena's default: the adena a custom bot born above level 1 starts with, whatever its level. */
	public static final long DEFAULT_START_ADENA = 10_000_000L;
	/** Room for one answer for each bot of a control panel import (FPC-749: at most 200 a file). */
	private static final int LOG_SIZE = 200;

	/**
	 * One design.
	 * @param id its number in the file (never reused)
	 * @param name the bot's name
	 * @param race the race label (Human, Elf, DarkElf, Orc, Dwarf)
	 * @param female its sex
	 * @param face 0 to {@link #MAX_FACE}
	 * @param hairStyle 0 to {@link #MAX_HAIR_STYLE_MALE} (male) or {@link #MAX_HAIR_STYLE_FEMALE} (female)
	 * @param hairColor 0 to {@link #MAX_HAIR_COLOR}
	 * @param classId the last class of its path (its base class is the root of this class)
	 * @param greed its playstyle: 0 hunts for experience only, 100 weighs adena most (BotTraits greed)
	 * @param town its home town (where it is born), or "" for its race's starting village
	 * @param startLevel the level it is born at (1 to 80)
	 * @param enabled whether it lives (off: not born, and a living bot of it is removed)
	 * @param account the account that made it on the board, or {@link #ADMIN}
	 * @param botId its living bot's id, 0 before birth
	 * @param since when it was last switched on (its place in the line for a slot)
	 * @param pending an edit made after birth waits to be applied to the bot (while the bot is live it waits until it cools)
	 * @param rehome a home town edit made after birth waits for the bot to move there (set when it is cold; it goes on its next town trip)
	 * @param deleted deleted, kept as a marker until its bot is really gone (a restart in between still removes the bot)
	 */
	public record Design(int id, String name, String race, boolean female, int face, int hairStyle, int hairColor, int classId, int greed, String town, int startLevel, boolean enabled, String account, long botId, long since, boolean pending, boolean rehome, boolean deleted)
	{
		public Design
		{
			town = (town == null) ? "" : town.trim();
			account = (account == null) ? ADMIN : account;
		}

		/** A design with no home move waiting and not deleted. */
		public Design(int id, String name, String race, boolean female, int face, int hairStyle, int hairColor, int classId, int greed, String town, int startLevel, boolean enabled, String account, long botId, long since, boolean pending)
		{
			this(id, name, race, female, face, hairStyle, hairColor, classId, greed, town, startLevel, enabled, account, botId, since, pending, false, false);
		}

		public Design withBot(long value)
		{
			return new Design(id, name, race, female, face, hairStyle, hairColor, classId, greed, town, startLevel, enabled, account, value, since, pending, rehome, deleted);
		}

		public Design withEnabled(boolean value, long now)
		{
			return new Design(id, name, race, female, face, hairStyle, hairColor, classId, greed, town, startLevel, value, account, botId, value ? now : since, pending, rehome, deleted);
		}

		public Design withName(String value)
		{
			return new Design(id, value, race, female, face, hairStyle, hairColor, classId, greed, town, startLevel, enabled, account, botId, since, pending, rehome, deleted);
		}

		public Design withPending(boolean value)
		{
			return new Design(id, name, race, female, face, hairStyle, hairColor, classId, greed, town, startLevel, enabled, account, botId, since, value, rehome, deleted);
		}

		public Design withRehome(boolean value)
		{
			return new Design(id, name, race, female, face, hairStyle, hairColor, classId, greed, town, startLevel, enabled, account, botId, since, pending, value, deleted);
		}

		/** @return the design deleted: switched off and kept as a marker until its bot is gone */
		public Design asDeleted()
		{
			return new Design(id, name, race, female, face, hairStyle, hairColor, classId, greed, town, startLevel, false, account, botId, since, false, false, true);
		}

		/** @return the base class its path starts from */
		public int baseClass()
		{
			return rootOf(classId);
		}
	}

	/**
	 * The slot plan of one seeding.
	 * @param births the designs to give birth to now, in their line's order
	 * @param waiting the switched-on designs still waiting for a slot
	 * @param evict how many random bots to remove so the switched-on designs fit in the population size
	 * @param randomRoom how many random bots the population may hold
	 * @param removals the bots of switched-off designs that still live
	 */
	public record Plan(List<Design> births, List<Design> waiting, int evict, int randomRoom, List<Long> removals)
	{
	}

	private final List<Design> _designs = new ArrayList<>();
	private final List<String> _log = new ArrayList<>();
	private int _nextId = 1;

	/** @return a copy of the designs, in the order they were made */
	public synchronized List<Design> designs()
	{
		return List.copyOf(_designs);
	}

	/** @return the design of that name (any case), or null */
	public synchronized Design named(String name)
	{
		return (name == null) ? null : _designs.stream().filter(design -> design.name().equalsIgnoreCase(name.trim())).findFirst().orElse(null);
	}

	/** @return the design with this id, or null */
	public synchronized Design byId(int id)
	{
		return _designs.stream().filter(design -> design.id() == id).findFirst().orElse(null);
	}

	/**
	 * Removes a design only when it is still exactly this one (an edit from another thread in between keeps it).
	 * @return whether it was removed
	 */
	public synchronized boolean removeSame(Design design)
	{
		return _designs.remove(design);
	}

	/** @return the design whose bot has this id, or null */
	public synchronized Design ofBot(long botId)
	{
		return (botId == 0L) ? null : _designs.stream().filter(design -> design.botId() == botId).findFirst().orElse(null);
	}

	/** @return the design's final class for the class path of the bot with this id, or -1 for a bot that is not a custom one */
	public int finalClassOf(long botId)
	{
		final Design design = ofBot(botId);
		return (design == null) ? -1 : design.classId();
	}

	/** @return the home town of the bot with this id when its design names one (not its race's starting village), or null */
	public String homeOf(long botId)
	{
		final Design design = ofBot(botId);
		return ((design == null) || design.town().isEmpty()) ? null : design.town();
	}

	/** Replaces the design with the same id (or adds it). */
	public synchronized void put(Design design)
	{
		for (int i = 0; i < _designs.size(); i++)
		{
			if (_designs.get(i).id() == design.id())
			{
				_designs.set(i, design);
				return;
			}
		}
		_designs.add(design);
		_nextId = Math.max(_nextId, design.id() + 1);
	}

	/**
	 * Changes the design with this id as it is now (an edit from another thread in between is kept).
	 * @param id the design
	 * @param change what to make of it
	 */
	public synchronized void update(int id, java.util.function.UnaryOperator<Design> change)
	{
		for (int i = 0; i < _designs.size(); i++)
		{
			if (_designs.get(i).id() == id)
			{
				_designs.set(i, change.apply(_designs.get(i)));
				return;
			}
		}
	}

	/** @return a new design id */
	public synchronized int nextId()
	{
		return _nextId++;
	}

	/** Removes a design. */
	public synchronized void remove(int id)
	{
		_designs.removeIf(design -> design.id() == id);
	}

	/** @return how many designs this account made */
	public synchronized int countOf(String account)
	{
		return (int) _designs.stream().filter(design -> !design.deleted() && design.account().equalsIgnoreCase(account)).count();
	}

	/**
	 * A population reset: every design is switched off and forgets its bot (the reset deletes the bots); the designs are kept and
	 * come back, born anew, when someone switches each one on.
	 * @return how many were on
	 */
	public synchronized int resetAll()
	{
		int was = 0;
		for (int i = 0; i < _designs.size(); i++)
		{
			final Design design = _designs.get(i);
			was += design.enabled() ? 1 : 0;
			_designs.set(i, design.withEnabled(false, design.since()).withBot(0L).withPending(false).withRehome(false));
		}
		_designs.removeIf(Design::deleted); // the reset deletes their bots too
		return was;
	}

	/** Notes a result for the control panel (the last {@value #LOG_SIZE}). */
	public synchronized void log(String line)
	{
		if (!_log.isEmpty() && _log.get(_log.size() - 1).equals(line))
		{
			return; // the same note again (a design that waits for its name, every tick) is shown once
		}
		_log.add(line);
		while (_log.size() > LOG_SIZE)
		{
			_log.remove(0);
		}
	}

	/** @return the notes, oldest first */
	public synchronized List<String> logLines()
	{
		return List.copyOf(_log);
	}

	/**
	 * Checks a new or edited design. The same rules hold wherever a design is made (GM command, control panel, board).
	 * @param design the design
	 * @param old the design before the edit, or null for a new one
	 * @param nameTaken whether a character, a bot or another design already has the name (any case)
	 * @param nameRefused whether the server's character name rules refuse the name (CharacterCreate: forbidden names, fake player names, the name template)
	 * @param townKnown whether a home town name is a town
	 * @param maxLevel the highest level a bot may have
	 * @return null when it is good, else what is wrong in plain words
	 */
	public static String validate(Design design, Design old, Predicate<String> nameTaken, Predicate<String> nameRefused, Predicate<String> townKnown, int maxLevel)
	{
		final String name = design.name();
		if ((name == null) || !name.matches("[A-Za-z0-9]{1,16}"))
		{
			return "The name must be 1-16 letters or digits.";
		}
		if (reserved(name))
		{
			return "The name " + name + " is kept for the server's own bots.";
		}
		if (nameRefused.test(name))
		{
			return "The name " + name + " is not allowed by the server's character name rules.";
		}
		if (((old == null) || !old.name().equalsIgnoreCase(name)) && nameTaken.test(name))
		{
			return "The name " + name + " is already taken.";
		}
		if ((design.race() == null) || !ColdSeedPlan.RACES.contains(design.race()))
		{
			return "Unknown race " + design.race() + ". Use Human, Elf, DarkElf, Orc or Dwarf.";
		}
		if (ClassPath.tier(design.classId()) < 0)
		{
			return "Unknown class " + design.classId() + ".";
		}
		if (ClassPath.tier(design.classId()) != FINAL_TIER)
		{
			// A path that ends before the third class leaves the bot due for a class change it never takes (ClassPath.due), so it would wait on it forever.
			return "The class path must end at a third class (for example Duelist, not " + ClassPath.name(design.classId()) + ").";
		}
		if (!design.race().equals(ColdSeedPlan.raceOf(design.baseClass())))
		{
			return ClassPath.name(design.classId()) + " is not a " + design.race() + " class.";
		}
		if ((design.face() < 0) || (design.face() > MAX_FACE) || (design.hairColor() < 0) || (design.hairColor() > MAX_HAIR_COLOR))
		{
			return "The look must be face 0-" + MAX_FACE + " and hair color 0-" + MAX_HAIR_COLOR + ".";
		}
		final int maxHair = maxHairStyle(design.female());
		if ((design.hairStyle() < 0) || (design.hairStyle() > maxHair))
		{
			return "Hair style must be 0-" + maxHair + " for a " + (design.female() ? "female" : "male") + " character (0-" + MAX_HAIR_STYLE_MALE + " male, 0-" + MAX_HAIR_STYLE_FEMALE + " female).";
		}
		if ((design.greed() < 0) || (design.greed() > 100))
		{
			return "The playstyle (adena lean) must be 0 to 100.";
		}
		if (!design.town().isEmpty() && !townKnown.test(design.town()))
		{
			return "Unknown home town " + design.town() + ".";
		}
		final int top = Math.min(MAX_START_LEVEL, maxLevel);
		if ((design.startLevel() < 1) || (design.startLevel() > top))
		{
			return "The starting level must be 1 to " + top + ".";
		}
		final String locked = lockedChange(old, design);
		return (locked == null) ? null : "The " + locked + " cannot change after the bot is born.";
	}

	/**
	 * @param old the design before the edit, or null
	 * @param edited the edited design
	 * @return the field an edit may not change (race, sex or class path once the bot is born), or null
	 */
	public static String lockedChange(Design old, Design edited)
	{
		if ((old == null) || (old.botId() == 0L))
		{
			return null;
		}
		if (!old.race().equals(edited.race()))
		{
			return "race";
		}
		if (old.female() != edited.female())
		{
			return "sex";
		}
		return (old.classId() != edited.classId()) ? "class path" : null;
	}

	/**
	 * @param old the design of a born bot
	 * @param edited its edit
	 * @return whether the edit changes something the living bot shows (name, look, playstyle), so it is applied to the bot when it is cold
	 */
	public static boolean changesBot(Design old, Design edited)
	{
		return (old.botId() != 0L) && (!old.name().equals(edited.name()) || (old.face() != edited.face()) || (old.hairStyle() != edited.hairStyle()) || (old.hairColor() != edited.hairColor()) || (old.greed() != edited.greed()));
	}

	/** @return whether the name belongs to the server's own named bots or looks like an old placeholder name */
	public static boolean reserved(String name)
	{
		return ShotCrafting.MERCHANT.equalsIgnoreCase(name) || ColdSeedPlan.OWNER.equalsIgnoreCase(name) || ColdSeedPlan.ZION.equalsIgnoreCase(name) || ColdSeedPlan.FRIEND.equalsIgnoreCase(name) || ColdSeedPlan.placeholder(name);
	}

	/**
	 * The server's character name rules, as CharacterCreate checks them for a player: no forbidden word in it (ForbiddenNames, any
	 * case), not a fake player's name, and the name template (CnameTemplate). Its 1-16 letters or digits are {@link #validate}'s first check.
	 * @param name the name
	 * @param forbidden the forbidden words (an empty entry is skipped: it would refuse every name)
	 * @param template the name template
	 * @param fakePlayer whether a fake player has the name
	 * @return whether the rules refuse it
	 */
	public static boolean refusedName(String name, String[] forbidden, java.util.regex.Pattern template, Predicate<String> fakePlayer)
	{
		final String lower = name.toLowerCase(Locale.ROOT);
		for (String word : (forbidden == null) ? new String[0] : forbidden)
		{
			if ((word != null) && !word.trim().isEmpty() && lower.contains(word.trim().toLowerCase(Locale.ROOT)))
			{
				return true;
			}
		}
		return fakePlayer.test(name) || ((template != null) && !template.matcher(name).matches());
	}

	/**
	 * Plans the custom bots of one seeding. Custom bots count toward the population size: each switched-on design takes the place of a
	 * random bot (random bots are removed to make room), never on top of the size; when there are more switched-on designs than the size
	 * leaves room for, the extras wait in line (first switched on, first born) and are born as slots open. A custom bot is never removed
	 * to make room: one lowered size keeps them all.
	 * @param designs the designs
	 * @param alive the ids of the bots that live now
	 * @param target the population size
	 * @param fixed the server's own bots alive now (the Merchant and the named bots: they keep their places)
	 * @param random the random bots alive now (those already marked for removal too: they hold their slots until they are gone)
	 * @return the plan
	 */
	public static Plan plan(List<Design> designs, Set<Long> alive, int target, int fixed, int random)
	{
		return plan(designs, alive, target, fixed, random, Set.of());
	}

	/**
	 * As {@link #plan(List, Set, int, int, int)}, with designs that cannot be born now (their name is taken): they wait without holding a
	 * slot, so the next design in line is born in their place.
	 * @param blocked the ids of the designs that cannot be born now
	 * @return the plan
	 */
	public static Plan plan(List<Design> designs, Set<Long> alive, int target, int fixed, int random, Set<Integer> blocked)
	{
		final List<Design> queue = new ArrayList<>();
		final List<Design> held = new ArrayList<>();
		final List<Long> removals = new ArrayList<>();
		int living = 0;
		int leaving = 0; // bots of switched-off designs: they hold their slots until they are gone
		for (Design design : designs)
		{
			final boolean lives = (design.botId() != 0L) && alive.contains(design.botId());
			if (!design.enabled())
			{
				if (lives)
				{
					removals.add(design.botId());
					leaving++;
				}
			}
			else if (lives)
			{
				living++;
			}
			else if (blocked.contains(design.id()))
			{
				held.add(design);
			}
			else
			{
				queue.add(design);
			}
		}
		queue.sort(Comparator.comparingLong(Design::since).thenComparingInt(Design::id));
		final int room = Math.max(0, target - fixed);
		final int wanted = Math.min(room, living + queue.size());
		final int toBirth = Math.max(0, wanted - living);
		final int randomRoom = Math.max(0, room - Math.max(wanted, living));
		final int free = Math.max(0, target - fixed - random - living - leaving);
		final int now = Math.min(toBirth, free);
		final int evict = Math.min(random, Math.max(0, toBirth - now - leaving)); // only for a design that waits for a slot no leaving bot frees: a lowered size alone removes nobody, as before
		final List<Design> waiting = new ArrayList<>(queue.subList(now, queue.size()));
		waiting.addAll(held);
		return new Plan(List.copyOf(queue.subList(0, now)), List.copyOf(waiting), evict, randomRoom, removals);
	}

	/** What a resolver tick does with one design (the manager's customTick). */
	public enum Step
	{
		NONE,
		/** a deleted design whose bot is gone: the marker goes */
		DROP,
		/** a switched-off design whose bot is gone: unborn again (race, sex and class free to edit) */
		FORGET,
		/** an edit waits and its bot is cold: apply it */
		EDIT
	}

	/**
	 * @param design the design
	 * @param botAlive whether its bot lives
	 * @param botCold whether that bot is cold (not live, not taken by the handoff)
	 * @return what the tick does with it
	 */
	public static Step step(Design design, boolean botAlive, boolean botCold)
	{
		if (design.deleted())
		{
			return botAlive ? Step.NONE : Step.DROP;
		}
		if (!design.enabled())
		{
			return ((design.botId() != 0L) && !botAlive) ? Step.FORGET : Step.NONE;
		}
		return (design.pending() && botAlive && botCold) ? Step.EDIT : Step.NONE;
	}

	/** @return whether a home town edit is handed to the bot now (switched on, its bot lives and is cold; while it is live the move waits) */
	public static boolean movesHome(Design design, boolean botAlive, boolean botCold)
	{
		return design.rehome() && design.enabled() && !design.deleted() && botAlive && botCold;
	}

	/**
	 * @param old the switched-off design
	 * @param botAlive whether its old bot still lives (switched back on before it was gone)
	 * @param now the time
	 * @return the design switched on: a kept bot keeps its waiting edits; otherwise it is born anew
	 */
	public static Design switchedOn(Design old, boolean botAlive, long now)
	{
		final Design on = old.withEnabled(true, now);
		return botAlive ? on : on.withBot(0L).withPending(false).withRehome(false);
	}

	/**
	 * @param old the design
	 * @param botAlive whether its bot lives
	 * @return the marker kept until the bot is really removed, or null when the design can go now
	 */
	public static Design deletedOf(Design old, boolean botAlive)
	{
		return botAlive ? old.asDeleted() : null;
	}

	/**
	 * What a bot of a starting level becomes at birth: the level, the class its design's path reaches by then, the gear grade that level
	 * may wear ({@link LivingGear#allowedGrade}) and its adena. Applied with {@link PhaseSnapshots#apply}.
	 * @param design the design
	 * @param maxLevel the highest level a bot may have now (the server's cap may have dropped since the design was saved)
	 * @param adena module.ini CustomBotStartAdena: what it starts with, the same at every starting level
	 * @return the start, or null for level 1 (born as any new bot)
	 */
	public static PhaseSnapshot.Result startOf(Design design, int maxLevel, long adena)
	{
		final int level = Math.min(design.startLevel(), Math.max(1, maxLevel));
		if (level <= 1)
		{
			return null;
		}
		int classId = design.baseClass();
		while (ClassPath.due(classId, level))
		{
			final int next = stepToward(classId, design.classId());
			if (next < 0)
			{
				break;
			}
			classId = next;
		}
		return new PhaseSnapshot.Result(new PhaseSnapshot.Band(100, level, level, LivingGear.allowedGrade(level)), level, classId, Math.max(0L, adena));
	}

	/**
	 * @param classId the class a bot has
	 * @param finalClass the last class of its path
	 * @return the next class on the way to the final class, or -1 when it is there or the final class is not on its line
	 */
	public static int stepToward(int classId, int finalClass)
	{
		for (int at = finalClass; at >= 0; at = ClassPath.parent(at))
		{
			if (ClassPath.parent(at) == classId)
			{
				return at;
			}
		}
		return -1;
	}

	/** @return the base class a class descends from (itself for a base class, -1 for an unknown one) */
	public static int rootOf(int classId)
	{
		if (ClassPath.tier(classId) < 0)
		{
			return -1;
		}
		int at = classId;
		while (ClassPath.parent(at) >= 0)
		{
			at = ClassPath.parent(at);
		}
		return at;
	}

	/**
	 * Reads "key=value" words (the GM command and the board send designs this way; an underscore in a value stands for a space, so
	 * "class=Phoenix_Knight town=Town_of_Giran"). A key with no value is left out.
	 * @param text the words
	 * @return the values by lower-case key
	 */
	public static Map<String, String> args(String text)
	{
		final Map<String, String> values = new HashMap<>();
		for (String word : (text == null) ? new String[0] : text.trim().split("\\s+"))
		{
			final int equals = word.indexOf('=');
			if ((equals > 0) && (equals < (word.length() - 1))) // "key=" with nothing is left out: the field keeps its value
			{
				values.put(word.substring(0, equals).toLowerCase(Locale.ROOT), word.substring(equals + 1).replace('_', ' ').trim());
			}
		}
		return values;
	}

	/**
	 * Builds a design from "key=value" words: name, race, sex (m or f), face, hair, color, class (id or name), greed (0-100), town,
	 * level (town=Starting_village for the race's starting village). A key left out keeps the old design's value (an edit), or the default (male, look 0, greed 50, race of the class, the race's
	 * starting village, level 1).
	 * @param values the words, from {@link #args}
	 * @param old the design to edit, or null for a new one
	 * @param id the id for a new design
	 * @param account who makes it
	 * @return the design
	 * @throws IllegalArgumentException with a plain message when a value cannot be read
	 */
	public static Design fromArgs(Map<String, String> values, Design old, int id, String account)
	{
		final String name = values.getOrDefault("name", (old == null) ? "" : old.name());
		int classId = (old == null) ? -1 : old.classId();
		if (values.containsKey("class"))
		{
			final String text = values.get("class");
			classId = text.matches("\\d{1,3}") ? Integer.parseInt(text) : ClassPath.idOf(text);
			if (classId < 0)
			{
				throw new IllegalArgumentException("Unknown class " + text + ".");
			}
		}
		if (classId < 0)
		{
			throw new IllegalArgumentException("Give the class path's final class, for example class=88 or class=Duelist.");
		}
		// No race sent: before birth it follows the class (a class of another race on an edit moves the design with it); a born bot keeps its race.
		final String race = values.containsKey("race") ? raceLabel(values.get("race")) : (((old == null) || (old.botId() == 0L)) ? ColdSeedPlan.raceOf(rootOf(classId)) : old.race());
		final String sex = values.getOrDefault("sex", "");
		final boolean female = sex.isEmpty() ? ((old != null) && old.female()) : sex.toLowerCase(Locale.ROOT).startsWith("f");
		if (!sex.isEmpty() && !sex.toLowerCase(Locale.ROOT).matches("m|f|male|female"))
		{
			throw new IllegalArgumentException("Sex must be m or f.");
		}
		return new Design((old == null) ? id : old.id(), name, (race == null) ? "" : race, female, number(values, "face", (old == null) ? 0 : old.face()), number(values, "hair", (old == null) ? 0 : old.hairStyle()), number(values, "color", (old == null) ? 0 : old.hairColor()), classId, number(values, "greed", (old == null) ? DEFAULT_GREED : old.greed()), townOf(values.getOrDefault("town", (old == null) ? "" : old.town())), number(values, "level", (old == null) ? 1 : old.startLevel()), (old != null) && old.enabled(), (old == null) ? account : old.account(), (old == null) ? 0L : old.botId(), (old == null) ? 0L : old.since(), (old != null) && old.pending(), (old != null) && old.rehome(), false);
	}

	/** "Starting village" (the board's and the GM command's word for it) is the empty home town: the race's starting village. */
	private static String townOf(String text)
	{
		return "starting village".equalsIgnoreCase(text.trim()) ? "" : text;
	}

	private static int number(Map<String, String> values, String key, int fallback)
	{
		final String text = values.get(key);
		if ((text == null) || text.isEmpty())
		{
			return fallback;
		}
		try
		{
			return Integer.parseInt(text);
		}
		catch (NumberFormatException e)
		{
			throw new IllegalArgumentException(key + " must be a number, not " + text + ".");
		}
	}

	/** @return the race label of "Dark Elf", "darkelf", "human" ...; the text itself when it is none of them (validation then names it) */
	public static String raceLabel(String text)
	{
		final String plain = text.replace(" ", "").toLowerCase(Locale.ROOT);
		for (String race : ColdSeedPlan.RACES)
		{
			if (race.toLowerCase(Locale.ROOT).equals(plain))
			{
				return race;
			}
		}
		return text;
	}

	/**
	 * The file: a first line "# custom bots 1", a line "# next N" (the next design id, so a deleted design's id is never reused), then
	 * one design a line, tab separated: id, name, race, sex (m/f), face, hair style, hair color, class, greed, starting level, on (1/0),
	 * bot id, since, pending (1/0), account, home town, home move waiting (1/0), deleted (1/0). The last two may be missing (older files).
	 * @return the text
	 */
	public synchronized String encode()
	{
		final StringBuilder sb = new StringBuilder("# custom bots 1\n# next ").append(_nextId).append('\n');
		for (Design d : _designs)
		{
			sb.append(d.id()).append('\t').append(d.name()).append('\t').append(d.race()).append('\t').append(d.female() ? 'f' : 'm').append('\t').append(d.face()).append('\t').append(d.hairStyle()).append('\t').append(d.hairColor()).append('\t').append(d.classId()).append('\t').append(d.greed()).append('\t').append(d.startLevel()).append('\t').append(d.enabled() ? 1 : 0).append('\t').append(d.botId()).append('\t').append(d.since()).append('\t').append(d.pending() ? 1 : 0).append('\t').append(d.account()).append('\t').append(d.town()).append('\t').append(d.rehome() ? 1 : 0).append('\t').append(d.deleted() ? 1 : 0).append('\n');
		}
		return sb.toString();
	}

	/**
	 * Reads the file. A line that cannot be read is skipped (and counted).
	 * @param text the file
	 * @return how many lines were skipped
	 */
	public synchronized int decode(String text)
	{
		_designs.clear();
		_nextId = 1;
		int next = 1;
		int skipped = 0;
		for (String line : text.split("\n"))
		{
			if (line.startsWith("# next "))
			{
				try
				{
					next = Integer.parseInt(line.substring(7).trim());
				}
				catch (NumberFormatException e)
				{
					skipped++;
				}
				continue;
			}
			if (line.isBlank() || line.startsWith("#"))
			{
				continue;
			}
			final String[] part = line.split("\t", -1);
			try
			{
				put(new Design(Integer.parseInt(part[0]), part[1], part[2], "f".equals(part[3]), Integer.parseInt(part[4]), Integer.parseInt(part[5]), Integer.parseInt(part[6]), Integer.parseInt(part[7]), Integer.parseInt(part[8]), part[15], Integer.parseInt(part[9]), "1".equals(part[10]), part[14], Long.parseLong(part[11]), Long.parseLong(part[12]), "1".equals(part[13]), (part.length > 16) && "1".equals(part[16]), (part.length > 17) && "1".equals(part[17])));
			}
			catch (RuntimeException e)
			{
				skipped++;
			}
		}
		_nextId = Math.max(_nextId, next);
		return skipped;
	}

	/**
	 * @param alive whether a bot id lives
	 * @param removing whether a bot id is being removed
	 * @param waiting the designs waiting to be born by id: "" for a slot, else why they cannot be born now (see {@link #stateOf})
	 * @param towns the home towns a design may pick
	 * @return the designs as JSON for the snapshot file (the control panel's Custom bots page)
	 */
	public synchronized String statusJson(Predicate<Long> alive, Predicate<Long> removing, Map<Integer, String> waiting, List<String> towns)
	{
		final StringBuilder sb = new StringBuilder("{\"designs\":[");
		boolean first = true;
		for (Design d : _designs)
		{
			final boolean lives = (d.botId() != 0L) && alive.test(d.botId());
			final String state = stateOf(d, lives, lives && removing.test(d.botId()), waiting.get(d.id()));
			sb.append(first ? "" : ",").append("{\"id\":").append(d.id()).append(",\"name\":").append(quote(d.name())).append(",\"race\":").append(quote(d.race())).append(",\"sex\":\"").append(d.female() ? 'f' : 'm').append("\",\"face\":").append(d.face()).append(",\"hairStyle\":").append(d.hairStyle()).append(",\"hairColor\":").append(d.hairColor()).append(",\"classId\":").append(d.classId()).append(",\"className\":").append(quote(ClassPath.name(d.classId()))).append(",\"greed\":").append(d.greed()).append(",\"town\":").append(quote(d.town())).append(",\"startLevel\":").append(d.startLevel()).append(",\"enabled\":").append(d.enabled()).append(",\"account\":").append(quote(d.account())).append(",\"botId\":").append(lives ? d.botId() : 0L).append(",\"born\":").append(d.botId() != 0L).append(",\"pending\":").append(d.pending()).append(",\"rehome\":").append(d.rehome()).append(",\"deleted\":").append(d.deleted()).append(",\"state\":").append(quote(state)).append('}');
			first = false;
		}
		sb.append("],\"towns\":[");
		for (int i = 0; i < towns.size(); i++)
		{
			sb.append((i == 0) ? "" : ",").append(quote(towns.get(i)));
		}
		sb.append("],\"log\":[");
		for (int i = 0; i < _log.size(); i++)
		{
			sb.append((i == 0) ? "" : ",").append(quote(_log.get(i)));
		}
		return sb.append("]}").toString();
	}

	/**
	 * @param d the design
	 * @param lives whether its bot lives
	 * @param removing whether that bot is being removed
	 * @param waiting null when it does not wait to be born, "" when it waits for a slot, else why it cannot be born now
	 * @return its state in plain words (the control panel and the board)
	 */
	public static String stateOf(Design d, boolean lives, boolean removing, String waiting)
	{
		if (d.deleted())
		{
			return "being deleted";
		}
		if (!d.enabled())
		{
			return lives ? "being removed" : "off";
		}
		if (lives)
		{
			return removing ? "being removed" : (d.rehome() ? "alive, moving home" : "alive");
		}
		return (waiting == null) ? "to be born" : (waiting.isEmpty() ? "waiting for a slot" : ("waiting: " + waiting));
	}

	private static String quote(String text)
	{
		final StringBuilder sb = new StringBuilder("\"");
		for (char c : ((text == null) ? "" : text).toCharArray())
		{
			if ((c == '"') || (c == '\\'))
			{
				sb.append('\\').append(c);
			}
			else if (c < 0x20)
			{
				sb.append(String.format("\\u%04x", (int) c));
			}
			else
			{
				sb.append(c);
			}
		}
		return sb.append('"').toString();
	}
}
