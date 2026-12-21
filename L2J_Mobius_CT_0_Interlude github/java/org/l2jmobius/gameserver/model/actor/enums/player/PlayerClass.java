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
package org.l2jmobius.gameserver.model.actor.enums.player;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.model.actor.enums.creature.Race;
import org.l2jmobius.gameserver.model.actor.holders.player.ClassType;

/**
 * <p>
 * This enum defines all the classes that a player can choose in the game. Each class has a unique ID, a flag indicating if it is a mage class, a flag indicating if it is a summoner class, a race associated with it and a parent class from which it is derived.
 * </p>
 * <p>
 * The class hierarchy is structured such that each class can have a parent class, forming a tree-like structure.<br>
 * This allows for class progression and specialization as players advance in the game.
 * </p>
 * It also utility methods to retrieve information, check relationships and determine possible class transfers.
 */
public enum PlayerClass
{
	FIGHTER(0, false, Race.HUMAN, null),
	
	WARRIOR(1, false, Race.HUMAN, FIGHTER),
	GLADIATOR(2, false, Race.HUMAN, WARRIOR),
	WARLORD(3, false, Race.HUMAN, WARRIOR),
	KNIGHT(4, false, Race.HUMAN, FIGHTER),
	PALADIN(5, false, Race.HUMAN, KNIGHT),
	DARK_AVENGER(6, false, Race.HUMAN, KNIGHT),
	ROGUE(7, false, Race.HUMAN, FIGHTER),
	TREASURE_HUNTER(8, false, Race.HUMAN, ROGUE),
	HAWKEYE(9, false, Race.HUMAN, ROGUE),
	
	MAGE(10, true, Race.HUMAN, null),
	WIZARD(11, true, Race.HUMAN, MAGE),
	SORCERER(12, true, Race.HUMAN, WIZARD),
	NECROMANCER(13, true, Race.HUMAN, WIZARD),
	WARLOCK(14, true, true, Race.HUMAN, WIZARD),
	CLERIC(15, true, Race.HUMAN, MAGE),
	BISHOP(16, true, Race.HUMAN, CLERIC),
	PROPHET(17, true, Race.HUMAN, CLERIC),
	
	ELVEN_FIGHTER(18, false, Race.ELF, null),
	ELVEN_KNIGHT(19, false, Race.ELF, ELVEN_FIGHTER),
	TEMPLE_KNIGHT(20, false, Race.ELF, ELVEN_KNIGHT),
	SWORDSINGER(21, false, Race.ELF, ELVEN_KNIGHT),
	ELVEN_SCOUT(22, false, Race.ELF, ELVEN_FIGHTER),
	PLAINS_WALKER(23, false, Race.ELF, ELVEN_SCOUT),
	SILVER_RANGER(24, false, Race.ELF, ELVEN_SCOUT),
	
	ELVEN_MAGE(25, true, Race.ELF, null),
	ELVEN_WIZARD(26, true, Race.ELF, ELVEN_MAGE),
	SPELLSINGER(27, true, Race.ELF, ELVEN_WIZARD),
	ELEMENTAL_SUMMONER(28, true, true, Race.ELF, ELVEN_WIZARD),
	ORACLE(29, true, Race.ELF, ELVEN_MAGE),
	ELDER(30, true, Race.ELF, ORACLE),
	
	DARK_FIGHTER(31, false, Race.DARK_ELF, null),
	PALUS_KNIGHT(32, false, Race.DARK_ELF, DARK_FIGHTER),
	SHILLIEN_KNIGHT(33, false, Race.DARK_ELF, PALUS_KNIGHT),
	BLADEDANCER(34, false, Race.DARK_ELF, PALUS_KNIGHT),
	ASSASSIN(35, false, Race.DARK_ELF, DARK_FIGHTER),
	ABYSS_WALKER(36, false, Race.DARK_ELF, ASSASSIN),
	PHANTOM_RANGER(37, false, Race.DARK_ELF, ASSASSIN),
	
	DARK_MAGE(38, true, Race.DARK_ELF, null),
	DARK_WIZARD(39, true, Race.DARK_ELF, DARK_MAGE),
	SPELLHOWLER(40, true, Race.DARK_ELF, DARK_WIZARD),
	PHANTOM_SUMMONER(41, true, true, Race.DARK_ELF, DARK_WIZARD),
	SHILLIEN_ORACLE(42, true, Race.DARK_ELF, DARK_MAGE),
	SHILLIEN_ELDER(43, true, Race.DARK_ELF, SHILLIEN_ORACLE),
	
	ORC_FIGHTER(44, false, Race.ORC, null),
	ORC_RAIDER(45, false, Race.ORC, ORC_FIGHTER),
	DESTROYER(46, false, Race.ORC, ORC_RAIDER),
	ORC_MONK(47, false, Race.ORC, ORC_FIGHTER),
	TYRANT(48, false, Race.ORC, ORC_MONK),
	
	ORC_MAGE(49, true, Race.ORC, null),
	ORC_SHAMAN(50, true, Race.ORC, ORC_MAGE),
	OVERLORD(51, true, Race.ORC, ORC_SHAMAN),
	WARCRYER(52, true, Race.ORC, ORC_SHAMAN),
	
	DWARVEN_FIGHTER(53, false, Race.DWARF, null),
	SCAVENGER(54, false, Race.DWARF, DWARVEN_FIGHTER),
	BOUNTY_HUNTER(55, false, Race.DWARF, SCAVENGER),
	ARTISAN(56, false, Race.DWARF, DWARVEN_FIGHTER),
	WARSMITH(57, false, Race.DWARF, ARTISAN),
	
	DUELIST(88, false, Race.HUMAN, GLADIATOR),
	DREADNOUGHT(89, false, Race.HUMAN, WARLORD),
	PHOENIX_KNIGHT(90, false, Race.HUMAN, PALADIN),
	HELL_KNIGHT(91, false, Race.HUMAN, DARK_AVENGER),
	SAGITTARIUS(92, false, Race.HUMAN, HAWKEYE),
	ADVENTURER(93, false, Race.HUMAN, TREASURE_HUNTER),
	ARCHMAGE(94, true, Race.HUMAN, SORCERER),
	SOULTAKER(95, true, Race.HUMAN, NECROMANCER),
	ARCANA_LORD(96, true, true, Race.HUMAN, WARLOCK),
	CARDINAL(97, true, Race.HUMAN, BISHOP),
	HIEROPHANT(98, true, Race.HUMAN, PROPHET),
	
	EVA_TEMPLAR(99, false, Race.ELF, TEMPLE_KNIGHT),
	SWORD_MUSE(100, false, Race.ELF, SWORDSINGER),
	WIND_RIDER(101, false, Race.ELF, PLAINS_WALKER),
	MOONLIGHT_SENTINEL(102, false, Race.ELF, SILVER_RANGER),
	MYSTIC_MUSE(103, true, Race.ELF, SPELLSINGER),
	ELEMENTAL_MASTER(104, true, true, Race.ELF, ELEMENTAL_SUMMONER),
	EVA_SAINT(105, true, Race.ELF, ELDER),
	
	SHILLIEN_TEMPLAR(106, false, Race.DARK_ELF, SHILLIEN_KNIGHT),
	SPECTRAL_DANCER(107, false, Race.DARK_ELF, BLADEDANCER),
	GHOST_HUNTER(108, false, Race.DARK_ELF, ABYSS_WALKER),
	GHOST_SENTINEL(109, false, Race.DARK_ELF, PHANTOM_RANGER),
	STORM_SCREAMER(110, true, Race.DARK_ELF, SPELLHOWLER),
	SPECTRAL_MASTER(111, true, true, Race.DARK_ELF, PHANTOM_SUMMONER),
	SHILLIEN_SAINT(112, true, Race.DARK_ELF, SHILLIEN_ELDER),
	
	TITAN(113, false, Race.ORC, DESTROYER),
	GRAND_KHAVATARI(114, false, Race.ORC, TYRANT),
	DOMINATOR(115, true, Race.ORC, OVERLORD),
	DOOMCRYER(116, true, Race.ORC, WARCRYER),
	
	FORTUNE_SEEKER(117, false, Race.DWARF, BOUNTY_HUNTER),
	MAESTRO(118, false, Race.DWARF, WARSMITH),
	
	// Custom class slots a server module can define (see CustomClassData). Appended last so no enum ordinal moves. A slot has no meaning until a module defines it.
	CUSTOM_197(197),
	CUSTOM_198(198),
	CUSTOM_199(199),
	CUSTOM_200(200),
	CUSTOM_201(201),
	CUSTOM_202(202),
	CUSTOM_203(203),
	CUSTOM_204(204),
	CUSTOM_205(205),
	CUSTOM_206(206),
	CUSTOM_207(207),
	CUSTOM_208(208),
	CUSTOM_209(209),
	CUSTOM_210(210),
	CUSTOM_211(211),
	CUSTOM_212(212),
	CUSTOM_213(213),
	CUSTOM_214(214),
	CUSTOM_215(215),
	CUSTOM_216(216),
	CUSTOM_217(217),
	CUSTOM_218(218),
	CUSTOM_219(219),
	CUSTOM_220(220),
	CUSTOM_221(221),
	CUSTOM_222(222),
	CUSTOM_223(223),
	CUSTOM_224(224),
	CUSTOM_225(225),
	CUSTOM_226(226),
	CUSTOM_227(227),
	CUSTOM_228(228),
	CUSTOM_229(229),
	CUSTOM_230(230),
	CUSTOM_231(231),
	CUSTOM_232(232),
	CUSTOM_233(233),
	CUSTOM_234(234),
	CUSTOM_235(235),
	CUSTOM_236(236),
	CUSTOM_237(237),
	CUSTOM_238(238),
	CUSTOM_239(239),
	CUSTOM_240(240),
	CUSTOM_241(241),
	CUSTOM_242(242),
	CUSTOM_243(243),
	CUSTOM_244(244),
	CUSTOM_245(245),
	CUSTOM_246(246),
	CUSTOM_247(247),
	CUSTOM_248(248),
	CUSTOM_249(249),
	CUSTOM_250(250),
	CUSTOM_251(251),
	CUSTOM_252(252),
	CUSTOM_253(253),
	CUSTOM_254(254),
	CUSTOM_255(255);
	
	private static final Logger LOGGER = Logger.getLogger(PlayerClass.class.getName());
	
	/** The first and last class id a module can define (ids are stored in TINYINT UNSIGNED columns). */
	public static final int FIRST_CUSTOM_ID = 197;
	public static final int LAST_CUSTOM_ID = 255;
	
	/**
	 * What a module says about a custom class slot.
	 * @param name the display name
	 * @param race the race
	 * @param mage {@code true} for a mage class
	 * @param summoner {@code true} for a summoner class
	 * @param parent the class it is a child of (a stock class, or a custom class defined earlier)
	 * @param mirror the stock class it behaves like for categories, trainers, hennas, quest rewards and subclass rules
	 * @param playerOnly {@code true} if bots never take the class
	 * @param olympiad {@code true} if the class takes part in the Olympiad as its own hero class
	 * @param neverSubclassed {@code true} if the class is never offered as somebody else's subclass
	 * @param removedSkills ids of skills the class never keeps
	 */
	public record Definition(String name, Race race, boolean mage, boolean summoner, PlayerClass parent, PlayerClass mirror, boolean playerOnly, boolean olympiad, boolean neverSubclassed, Set<Integer> removedSkills)
	{
	}
	
	/** The Identifier of the Class */
	private final int _id;
	
	/** {@code true} for the 59 custom slots, which read their {@link #_definition}. */
	private final boolean _custom;
	
	/** What a module defined for this custom slot, {@code null} while undefined. */
	private volatile Definition _definition;
	
	/** True if the class is a mage class */
	private final boolean _isMage;
	
	/** True if the class is a summoner class */
	private final boolean _isSummoner;
	
	/** The Race object of the class */
	private final Race _race;
	
	/** The parent PlayerClass or null if this class is a root */
	private final PlayerClass _parentClass;
	
	/** List of available Class for next transfer **/
	private final Set<PlayerClass> _nextClasses = new HashSet<>(1);
	
	/** A set of player classes that are considered priests **/
	private static final Set<PlayerClass> _priestSet = EnumSet.of(CLERIC, BISHOP, PROPHET, ORACLE, ELDER, SHILLIEN_ORACLE, SHILLIEN_ELDER, CARDINAL, HIEROPHANT, EVA_SAINT, SHILLIEN_SAINT);
	
	/** Map to store all PlayerClass instances by their ID */
	private static Map<Integer, PlayerClass> _classMap = new HashMap<>(PlayerClass.values().length);
	static
	{
		for (PlayerClass playerClass : PlayerClass.values())
		{
			_classMap.put(playerClass.getId(), playerClass);
		}
	}
	
	/**
	 * Constructs a new PlayerClass instance.
	 * @param id the class ID.
	 * @param isMage {@code true} if the class is a mage class.
	 * @param race the race associated with the class.
	 * @param parent the parent PlayerClass, or {@code null} if this is a root class.
	 */
	private PlayerClass(int id, boolean isMage, Race race, PlayerClass parent)
	{
		_id = id;
		_custom = false;
		_isMage = isMage;
		_isSummoner = false;
		_race = race;
		_parentClass = parent;
		
		if (_parentClass != null)
		{
			_parentClass.addNextClass(this);
		}
	}
	
	/**
	 * Constructs a new PlayerClass instance with summoner flag.
	 * @param id the class ID.
	 * @param isMage {@code true} if the class is a mage class.
	 * @param isSummoner {@code true} if the class is a summoner class.
	 * @param race the race associated with the class.
	 * @param parent the parent PlayerClass, or {@code null} if this is a root class.
	 */
	private PlayerClass(int id, boolean isMage, boolean isSummoner, Race race, PlayerClass parent)
	{
		_id = id;
		_custom = false;
		_isMage = isMage;
		_isSummoner = isSummoner;
		_race = race;
		_parentClass = parent;
		
		if (_parentClass != null)
		{
			_parentClass.addNextClass(this);
		}
	}
	
	/**
	 * Constructs a custom slot, which means nothing until {@link #define} is called.
	 * @param id the class ID (197-255).
	 */
	private PlayerClass(int id)
	{
		_id = id;
		_custom = true;
		_isMage = false;
		_isSummoner = false;
		_race = Race.HUMAN;
		_parentClass = null;
	}
	
	/**
	 * Retrieves the PlayerClass instance by its ID.
	 * @param id the ID of the class to retrieve.
	 * @return the PlayerClass instance corresponding to the given ID, or {@code null} if not found (a custom slot no module defined is not found).
	 */
	public static PlayerClass getPlayerClass(int id)
	{
		final PlayerClass playerClass = _classMap.get(id);
		return ((playerClass == null) || playerClass.isDefined()) ? playerClass : null;
	}
	
	/**
	 * For a class id read from a saved character: also returns a custom slot no module defines now (its module is off), which behaves as a parentless Human fighter.
	 * @param id the saved class id
	 * @return the slot, or {@code null} if no class or slot has the id
	 */
	public static PlayerClass forSaved(int id)
	{
		return _classMap.get(id);
	}
	
	/**
	 * @return every stock class and every defined custom class, in id order
	 */
	public static List<PlayerClass> definedValues()
	{
		final List<PlayerClass> list = new ArrayList<>(PlayerClass.values().length);
		for (PlayerClass playerClass : PlayerClass.values())
		{
			if (playerClass.isDefined())
			{
				list.add(playerClass);
			}
		}
		
		return list;
	}
	
	/**
	 * Defines this custom slot (called by CustomClassData at startup, before any data that uses classes loads).
	 * @param definition what the module says about the slot
	 * @throws IllegalStateException if this is a stock class or the slot is already defined
	 */
	public synchronized void define(Definition definition)
	{
		if (!_custom || (_definition != null))
		{
			throw new IllegalStateException(name() + " cannot be defined");
		}
		
		_definition = definition;
		definition.parent().addNextClass(this);
	}
	
	/**
	 * Makes this custom slot undefined again (a higher-priority module replaces it, reload, tests). Children defined under it keep pointing at it.
	 */
	public synchronized void undefine()
	{
		final Definition definition = _definition;
		if (definition != null)
		{
			definition.parent()._nextClasses.remove(this);
			_definition = null;
		}
	}
	
	/**
	 * Makes every custom slot undefined again (reload and tests).
	 */
	public static synchronized void clearCustomClasses()
	{
		for (PlayerClass playerClass : PlayerClass.values())
		{
			playerClass.undefine();
		}
	}
	
	/**
	 * @return {@code true} for the 59 custom slots (ids 197-255), defined or not
	 */
	public boolean isCustomSlot()
	{
		return _custom;
	}
	
	/**
	 * @return {@code true} for a stock class and for a custom slot a module defined; {@code false} for a custom slot no module defines
	 */
	public boolean isDefined()
	{
		return !_custom || (_definition != null);
	}
	
	/**
	 * @return the module's definition of a defined custom slot, {@code null} for a stock class or an undefined slot
	 */
	public Definition getDefinition()
	{
		return _definition;
	}
	
	/**
	 * @return {@code true} if bots never take this class: the definition's flag for a custom class (default true), always for an undefined slot, {@code false} for a stock class
	 */
	public boolean isPlayerOnly()
	{
		if (!_custom)
		{
			return false;
		}
		
		final Definition definition = _definition;
		return (definition == null) || definition.playerOnly();
	}
	
	/**
	 * @return the stock class this class behaves like for categories, trainers, hennas, quest rewards and subclass rules: itself for a stock class, the definition's mirror for a custom class, Human Fighter for an undefined slot
	 */
	public PlayerClass getMirror()
	{
		if (!_custom)
		{
			return this;
		}
		
		final Definition definition = _definition;
		return (definition == null) ? FIGHTER : definition.mirror();
	}
	
	/**
	 * @return {@code true} if this custom class takes part in the Olympiad as its own hero class (stock classes use the fixed hero list)
	 */
	public boolean isOlympiadClass()
	{
		final Definition definition = _definition;
		return (definition != null) && definition.olympiad();
	}
	
	/**
	 * @return {@code true} if this custom class is never offered as somebody else's subclass (stock: false, the village master has its own list)
	 */
	public boolean isNeverSubclassed()
	{
		final Definition definition = _definition;
		return (definition != null) && definition.neverSubclassed();
	}
	
	/**
	 * @param skillId a skill id
	 * @return {@code true} if a module said this custom class, or a custom class it descends from, never keeps the skill
	 */
	public boolean isRemovedSkill(int skillId)
	{
		for (PlayerClass playerClass = this; (playerClass != null) && playerClass._custom; playerClass = playerClass.getParent())
		{
			final Definition definition = playerClass._definition;
			if ((definition != null) && definition.removedSkills().contains(skillId))
			{
				return true;
			}
		}
		
		return false;
	}
	
	/**
	 * @return the skill ids a module said this class, or a custom class it descends from, never keeps; empty for a stock class
	 */
	public Set<Integer> getRemovedSkills()
	{
		final Set<Integer> removed = new HashSet<>();
		for (PlayerClass playerClass = this; (playerClass != null) && playerClass._custom; playerClass = playerClass.getParent())
		{
			final Definition definition = playerClass._definition;
			if (definition != null)
			{
				removed.addAll(definition.removedSkills());
			}
		}
		
		return removed;
	}
	
	/**
	 * Logs one warning for a character whose saved class is a custom slot no module defines now.
	 * @param characterName the character, for the log
	 * @param classIds its saved active and base class ids
	 */
	public static void warnUndefined(String characterName, int... classIds)
	{
		final StringBuilder undefined = new StringBuilder();
		for (int classId : classIds)
		{
			final PlayerClass playerClass = _classMap.get(classId);
			if ((playerClass != null) && !playerClass.isDefined() && (undefined.indexOf(" " + classId + " ") < 0))
			{
				undefined.append(' ').append(classId).append(' ');
			}
		}
		
		if (undefined.length() > 0)
		{
			// shortcut: an undefined class acts as a parentless Human fighter (mirror Human Fighter, its template and skill tree); a character whose module is off is not migrated and its saved class id is never rewritten; upgrade if servers need a fallback class to move such characters to.
			LOGGER.warning("Character " + characterName + " has class" + undefined.toString().replace("  ", ", ") + "which no enabled module defines; it acts as a Human fighter until the module is enabled again, and its saved class is kept.");
		}
	}
	
	/**
	 * Gets the ID of the class.
	 * @return the ID of the class.
	 */
	public int getId()
	{
		return _id;
	}
	
	/**
	 * Checks if the class is a mage class.
	 * @return {@code true} if the class is a mage class.
	 */
	public boolean isMage()
	{
		final Definition definition = _definition;
		return _custom ? ((definition != null) && definition.mage()) : _isMage;
	}
	
	/**
	 * Checks if the class is a summoner class.
	 * @return {@code true} if the class is a summoner class.
	 */
	public boolean isSummoner()
	{
		final Definition definition = _definition;
		return _custom ? ((definition != null) && definition.summoner()) : _isSummoner;
	}
	
	/**
	 * Gets the race associated with the class.
	 * @return the Race object of the class.
	 */
	public Race getRace()
	{
		final Definition definition = _definition;
		return ((definition != null) ? definition.race() : _race);
	}
	
	/**
	 * Checks if this class is a child of the specified class.
	 * @param id the parent PlayerClass to check.
	 * @return {@code true} if this class is a child of the specified class.
	 */
	public boolean childOf(PlayerClass id)
	{
		final PlayerClass parent = getParent();
		if (parent == null)
		{
			return false;
		}
		
		if (parent == id)
		{
			return true;
		}
		
		return parent.childOf(id);
	}
	
	/**
	 * Checks if this player class belongs to the specified race.
	 * @param race the race to check against.
	 * @return {@code true} if this player class is of the specified race, {@code false} otherwise.
	 */
	public boolean isOfRace(Race race)
	{
		return getRace() == race;
	}
	
	/**
	 * Checks if this player class matches the specified class type.<br>
	 * <p>
	 * The class type can be one of the following:<br>
	 * - {@code FIGHTER}: Represents non-mage classes.<br>
	 * - {@code PRIEST}: Represents priest classes (a subset of mage classes).<br>
	 * - {@code MAGE}: Represents mage classes that are not priests.
	 * </p>
	 * @param pType the class type to check against.
	 * @return {@code true} if this player class matches the specified type, {@code false} otherwise.
	 */
	public boolean isOfType(ClassType pType)
	{
		switch (pType)
		{
			case FIGTHER:
			{
				return !isMage();
			}
			case PRIEST:
			{
				if (!isMage())
				{
					return false;
				}
				
				if (_priestSet.contains(getMirror()))
				{
					return true;
				}
				
				return false;
			}
			default:
			{
				if (isMage() && !_priestSet.contains(getMirror()))
				{
					return true;
				}
				
				return false;
			}
		}
	}
	
	/**
	 * Checks if this class is equal to or a child of the specified class.
	 * @param playerClass the PlayerClass to check.
	 * @return {@code true} if this class is equal to or a child of the specified class.
	 */
	public boolean equalsOrChildOf(PlayerClass playerClass)
	{
		return (this == playerClass) || childOf(playerClass);
	}
	
	/**
	 * Gets the level of this class in the class hierarchy.
	 * @return the child level of this PlayerClass (0=root, 1=first class, etc.).
	 */
	public int level()
	{
		final PlayerClass parent = getParent();
		if (parent == null)
		{
			return 0;
		}
		
		return 1 + parent.level();
	}
	
	/**
	 * Gets the parent class of this class.
	 * @return the parent PlayerClass, or {@code null} if this is a root class.
	 */
	public PlayerClass getParent()
	{
		final Definition definition = _definition;
		return (definition != null) ? definition.parent() : _parentClass;
	}
	
	/**
	 * Gets the root class of this class.
	 * @return the root PlayerClass of this class.
	 */
	public PlayerClass getRootClass()
	{
		final PlayerClass parent = getParent();
		if (parent != null)
		{
			return parent.getRootClass();
		}
		
		return this;
	}
	
	/**
	 * Gets the set of possible class transfers for this class.
	 * @return a set of PlayerClass instances representing possible class transfers.
	 */
	public Set<PlayerClass> getNextClasses()
	{
		return _nextClasses;
	}
	
	/**
	 * Adds a class to the list of possible class transfers for this class.
	 * @param playerClass the PlayerClass to add.
	 */
	private void addNextClass(PlayerClass playerClass)
	{
		_nextClasses.add(playerClass);
	}
}
