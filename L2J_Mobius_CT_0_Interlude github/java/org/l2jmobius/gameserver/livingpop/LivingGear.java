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
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * A living bot's gear, one item per slot, the way a player gears up: piece by piece, from what its town's shops sell,
 * from other players, and from what drops while it hunts. A piece is worn when its class uses it (weapon type, armor
 * type, shield), its grade is allowed at the bot's level (D from 20, C from 40, B from 52, A from 61, S from 76) and it is
 * better than what it wears: P.Atk for a fighter's weapon, M.Atk for a caster's, P.Def for armor, shield defense for a
 * shield, M.Def for jewelry. A piece its class does not use counts as nothing, so after a class change any fitting piece replaces it. Pure,
 * so it is tested without a server.
 */
public final class LivingGear
{
	/** How much better a piece must be to be worth a trip to town, in percent of what it replaces. */
	public static final int GOOD_UPGRADE_PERCENT = 15;

	/** The lowest level of each grade (no grade, D, C, B, A, S). */
	private static final int[] GRADE_LEVEL =
	{
		0,
		20,
		40,
		52,
		61,
		76
	};

	private static final String[] GRADE_NAME =
	{
		"no grade",
		"D",
		"C",
		"B",
		"A",
		"S"
	};

	private LivingGear()
	{
	}

	/** What kind of piece an item is. */
	public enum Kind
	{
		WEAPON,
		SHIELD,
		CHEST,
		LEGS,
		HEAD,
		GLOVES,
		FEET,
		NECK,
		EAR,
		RING
	}

	/** The slots a bot wears gear in. */
	public enum Slot
	{
		WEAPON(Kind.WEAPON, "weapon"),
		SHIELD(Kind.SHIELD, "shield"),
		CHEST(Kind.CHEST, "chest"),
		LEGS(Kind.LEGS, "legs"),
		HEAD(Kind.HEAD, "head"),
		GLOVES(Kind.GLOVES, "gloves"),
		FEET(Kind.FEET, "feet"),
		NECK(Kind.NECK, "necklace"),
		EAR1(Kind.EAR, "earring"),
		EAR2(Kind.EAR, "earring"),
		RING1(Kind.RING, "ring"),
		RING2(Kind.RING, "ring");

		private final Kind _kind;
		private final String _label;

		Slot(Kind kind, String label)
		{
			_kind = kind;
			_label = label;
		}

		/** @return the kind of piece this slot takes */
		public Kind kind()
		{
			return _kind;
		}

		/** @return the slot in plain words */
		public String label()
		{
			return _label;
		}

		/** @return the slot's key in the row text */
		public String key()
		{
			return name().toLowerCase();
		}
	}

	/**
	 * The order a bot shops in: weapon, then body armor from the chest down, then the shield, then jewelry.
	 */
	public static final List<Slot> SHOP_ORDER = List.of(Slot.WEAPON, Slot.CHEST, Slot.LEGS, Slot.HEAD, Slot.GLOVES, Slot.FEET, Slot.SHIELD, Slot.NECK, Slot.EAR1, Slot.EAR2, Slot.RING1, Slot.RING2);

	/**
	 * One piece of gear, as the item data describes it.
	 * @param itemId the item
	 * @param name its name
	 * @param kind what kind of piece it is
	 * @param grade 0 no grade, 1 D, 2 C, 3 B, 4 A, 5 S
	 * @param type its weapon type (SWORD, BOW, ...) or armor type (HEAVY, LIGHT, MAGIC for a robe, NONE, SHIELD); for a
	 *            helmet, gloves or boots the armor types of the sets it belongs to, joined by '|', or NONE
	 * @param magic whether it is a caster's weapon
	 * @param twoHanded whether a weapon takes both hands (no shield with it)
	 * @param fullBody whether a chest piece covers the legs too
	 * @param pAtk its P.Atk
	 * @param mAtk its M.Atk
	 * @param pDef its P.Def (a shield's shield defense)
	 * @param mDef its M.Def
	 * @param sellPrice what a shop pays for it
	 */
	public record Piece(int itemId, String name, Kind kind, int grade, String type, boolean magic, boolean twoHanded, boolean fullBody, int pAtk, int mAtk, int pDef, int mDef, long sellPrice)
	{
		/** @return whether it is a shadow item: a copy of a normal weapon that cannot be sold and wears out with use */
		public boolean shadow()
		{
			return name.startsWith("Shadow Item:");
		}
	}

	/** From this level a bot buys shadow C and B grade weapons instead of the normal ones, and sells the C and B weapons that drop. */
	public static final int SHADOW_FROM_LEVEL = 40;

	/**
	 * Whether a shadow weapon that has been worn for a while has run out. The chance is the share of its life used since
	 * the last visit, rolled the same way for the same bot and minute.
	 * @param botId the bot
	 * @param now the time
	 * @param wornMs how long it has been worn since the bot last shopped
	 * @param minutes how long the weapon lasts, in minutes
	 * @return whether it has run out
	 */
	public static boolean wornOut(long botId, long now, long wornMs, int minutes)
	{
		if ((minutes <= 0) || (wornMs <= 0))
		{
			return false;
		}
		final long wornMinutes = wornMs / 60_000L;
		final long roll = Math.floorMod(((botId * 31) + (now / 60_000L)) * 0x9E3779B97F4A7C15L >>> 20, (long) minutes);
		return roll < wornMinutes;
	}

	/**
	 * What a class wears.
	 * @param armor the armor type of its chest and legs (HEAVY, LIGHT or MAGIC)
	 * @param weapons the weapon types it fights with; empty means any
	 * @param mage whether it fights with a caster's weapon (scored by M.Atk) rather than a physical one (P.Atk)
	 * @param shield whether it carries a shield next to a one-handed weapon
	 * @param hands 1 for one-handed weapons only, 2 for two-handed only, 0 for either
	 */
	public record Fit(String armor, Set<String> weapons, boolean mage, boolean shield, int hands)
	{
	}

	/** What a bot whose gear is held for a test wears: nothing fits, so it buys, puts on and wishes for no other gear (see {@code ColdLife.holdGear}). */
	public static final Fit HELD = new Fit("HELD", Set.of(), false, false, 0);

	/** Item facts the gear rules need. */
	public interface Items
	{
		/**
		 * @param itemId an item
		 * @return the piece, or null when the item is not gear a player wears
		 */
		Piece piece(int itemId);

		/**
		 * @param chestId a chest piece
		 * @param pieceId a helmet, gloves or boots
		 * @return whether the piece belongs to the armor set of that chest
		 */
		default boolean inSet(int chestId, int pieceId)
		{
			return false;
		}

		/** @return whether the item is a weapon with a special ability put in (a soul crystal at the blacksmith) */
		default boolean ability(int itemId)
		{
			return false;
		}

		/**
		 * @return the piece worn in a slot, or null when it is empty. An enchanted view (ColdLife.withEnchants) counts the enchant of an item id worn
		 *         twice on one copy only (secondCopy), as the bot's record keeps one enchant per item id.
		 */
		default Piece worn(Map<Slot, Integer> gear, Slot slot)
		{
			final Integer id = gear.get(slot);
			return ((id == null) || (id <= 0)) ? null : piece(id);
		}

		/** @return the enchant this view counts on the worn copy of an item id (0 for a plain view) */
		default int enchant(int itemId)
		{
			return 0;
		}

		/**
		 * @param chestId a chest piece
		 * @return whether it is the chest of an armor set
		 */
		default boolean setChest(int chestId)
		{
			return false;
		}
	}

	/**
	 * @return whether the slot is the second earring or ring slot and holds the same item as the first: the copy that does not carry the item id's
	 *         enchant (ColdBot keeps one enchant per item id, on one copy)
	 */
	public static boolean secondCopy(Map<Slot, Integer> gear, Slot slot)
	{
		final Slot first = (slot == Slot.EAR2) ? Slot.EAR1 : (slot == Slot.RING2) ? Slot.RING1 : null;
		final Integer id = gear.get(slot);
		return (first != null) && (id != null) && id.equals(gear.get(first));
	}

	/**
	 * Of two copies of one ring or earring id worn side by side, the lower enchant is the one to take off: the record keeps one +N copy
	 * (secondCopy), and stock equip may have put that copy in either slot.
	 * @param liveEnchants false for a real player's character on autopilot: the copy in the slot the pick put the new piece in goes, as on main
	 * @return whether the twin slot's copy, not this slot's, goes
	 */
	public static boolean takeTwinOff(boolean liveEnchants, int itemId, int enchant, int twinId, int twinEnchant)
	{
		return liveEnchants && (itemId == twinId) && (twinEnchant < enchant);
	}

	/**
	 * The level a live character's bagged copy is weighed at on a pick-up (PhantomManager.livingReviewBag). A living bot weighs it at its own
	 * level, unless a copy of the same id is already worn at that level or higher: the record keeps one level per id (ColdBot.keepEnchants), so
	 * a second copy would be set to +0 on the next sync and is weighed at +0. A real player's character on autopilot weighs everything at +0, as
	 * on main.
	 * @param liveEnchants false for a real player's character on autopilot
	 * @param enchant the bagged copy's level
	 * @param wornEnchant the highest level a worn copy of the same id has (0 when none is worn)
	 * @return the level to weigh it at
	 */
	public static int bagLevel(boolean liveEnchants, int enchant, int wornEnchant)
	{
		return (!liveEnchants || (wornEnchant >= enchant)) ? 0 : enchant;
	}

	/**
	 * A piece for sale.
	 * @param piece the piece
	 * @param price what it costs
	 * @param shop true when a shop in the bot's town sells it, false when it is bought from another player (see
	 *            {@code GearCatalog.tradePrice})
	 */
	public record Offer(Piece piece, long price, boolean shop)
	{
	}

	/**
	 * A blacksmith's exchange of two swords for a dual sword (the town blacksmiths' and the Blacksmith of Mammon's multisells).
	 * @param productId the dual sword
	 * @param parts the two swords it takes (the same id twice for a pair)
	 * @param items the other items it takes (crystals, Stones of Purity), item to count
	 * @param adena the adena it takes
	 * @param ancientAdena the Ancient Adena it takes (Mammon)
	 * @param stamps the Dualsword Craft Stamps it takes
	 */
	public record Smithing(int productId, List<Integer> parts, Map<Integer, Long> items, long adena, long ancientAdena, int stamps)
	{
	}

	/**
	 * A piece put on.
	 * @param slot the slot
	 * @param piece the piece
	 * @param price what it cost (0 for a drop)
	 * @param shop whether a shop sold it (false: traded, or a drop)
	 * @param gain how much better it is
	 * @param good whether the gain is big enough to be worth a trip to town (see {@link #good})
	 * @param removed the items it replaced (sold or taken off), may be empty
	 */
	public record Change(Slot slot, Piece piece, long price, boolean shop, int gain, boolean good, List<Integer> removed)
	{
	}

	/**
	 * @param grade a grade (0 no grade to 5 S)
	 * @return the first level that may wear it
	 */
	public static int gradeLevel(int grade)
	{
		return GRADE_LEVEL[Math.max(0, Math.min(GRADE_LEVEL.length - 1, grade))];
	}

	/**
	 * @param level a bot level
	 * @return the highest grade it may wear (0 no grade to 5 S)
	 */
	public static int allowedGrade(int level)
	{
		return LivingSupplies.gradeFor(level);
	}

	/**
	 * @param level a bot level
	 * @return the level at which the next grade opens up for it, or 0 when it is already at the top grade
	 */
	public static int nextGradeLevel(int level)
	{
		for (int unlock : GRADE_LEVEL)
		{
			if (unlock > level)
			{
				return unlock;
			}
		}
		return 0;
	}

	/**
	 * @param grade a grade (0 to 5)
	 * @return its name
	 */
	public static String gradeName(int grade)
	{
		return GRADE_NAME[Math.max(0, Math.min(GRADE_NAME.length - 1, grade))];
	}

	/**
	 * The gear tier that matches a weapon grade, so the tier-based parts of the simulation (the soulshot grade, the
	 * monitor's gear level) follow the weapon a bot really holds.
	 * @param grade the weapon's grade
	 * @param step levels per gear tier
	 * @return the tier
	 */
	public static int tierFor(int grade, int step)
	{
		if ((step <= 0) || (grade <= 0))
		{
			return 0;
		}
		final int level = GRADE_LEVEL[Math.min(GRADE_LEVEL.length - 1, grade)];
		return (level + step - 1) / step;
	}

	/**
	 * @param piece a piece
	 * @param fit what the class wears
	 * @return whether the class uses it
	 */
	public static boolean fits(Piece piece, Fit fit)
	{
		if (fit == HELD)
		{
			return false;
		}
		switch (piece.kind())
		{
			case WEAPON:
			{
				if (fit.mage() != piece.magic())
				{
					return false;
				}
				if (!fit.weapons().isEmpty() && !fit.weapons().contains(piece.type()))
				{
					return false;
				}
				return (fit.hands() == 0) || ((fit.hands() == 2) == piece.twoHanded());
			}
			case SHIELD:
			{
				return fit.shield();
			}
			case CHEST:
			case LEGS:
			{
				return fit.armor().equals(piece.type());
			}
			case HEAD:
			case GLOVES:
			case FEET:
			{
				return setFits(piece.type(), fit.armor());
			}
			default:
			{
				return true;
			}
		}
	}

	/**
	 * A helmet, gloves or boots carry no armor type of their own, so they take the type of the armor sets they belong to
	 * (see {@code GearCatalog}): a robe class wears only the pieces of robe sets, a heavy class those of heavy sets. A
	 * piece of no set (type NONE) fits anyone.
	 * @param type the piece's type: NONE, or the set chest types joined by '|'
	 * @param armor the armor type the class wears
	 * @return whether the class wears it
	 */
	private static boolean setFits(String type, String armor)
	{
		if ((type == null) || type.isEmpty() || "NONE".equals(type))
		{
			return true;
		}
		for (String setType : type.split("\\|"))
		{
			if (setType.equals(armor))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * @param piece a piece
	 * @param fit what the class wears
	 * @return how good it is in its slot: P.Atk or M.Atk for a weapon, P.Def for armor, shield defense for a shield (kept
	 *         in {@link Piece#pDef}), M.Def for jewelry
	 */
	public static int score(Piece piece, Fit fit)
	{
		switch (piece.kind())
		{
			case WEAPON:
			{
				return fit.mage() ? piece.mAtk() : piece.pAtk();
			}
			case NECK:
			case EAR:
			case RING:
			{
				return piece.mDef();
			}
			default:
			{
				return piece.pDef();
			}
		}
	}

	/**
	 * The slot a piece would go into if the bot put it on now, or null when it would not: its class does not use it, its
	 * grade is too high for the bot's level, it does not fit next to what the bot wears (a shield with a two-handed
	 * weapon, legs under a full-body armor) or it is not better. An earring or a ring replaces the weaker of the two.
	 * @param gear what it wears
	 * @param piece the piece
	 * @param fit what the class wears
	 * @param level the bot's level
	 * @param items item facts
	 * @return the slot, or null
	 */
	public static Slot target(Map<Slot, Integer> gear, Piece piece, Fit fit, int level, Items items)
	{
		if ((piece.grade() > allowedGrade(level)) || !fits(piece, fit))
		{
			return null;
		}
		if ((piece.kind() == Kind.WEAPON) && !piece.shadow() && (level >= SHADOW_FROM_LEVEL) && ((piece.grade() == 2) || (piece.grade() == 3)))
		{
			return null; // a bot of this level buys shadow weapons at C and B grade and sells the drops
		}
		if ((piece.kind() == Kind.WEAPON) && ColdHeroes.isWeapon(gear.get(Slot.WEAPON)))
		{
			return null; // a hero keeps the Monument's weapon until its period ends (ColdHeroes)
		}
		final Slot slot = slotFor(gear, piece, fit, items);
		if (slot == null)
		{
			return null;
		}
		return (gain(gear, slot, piece, fit, items) > 0) ? slot : null;
	}

	/** A gift (LivingGifts) goes on unless it is below this share of what the slot's worn piece counts for (in percent). */
	public static final int GIFT_WORSE_PERCENT = 80;

	/**
	 * What a bot does with gear a real player gave it.
	 * @param slot the slot it goes into, or null when it stays in the bag
	 * @param why why it stays in the bag, in the bot's own words (null when it goes on)
	 */
	public record GiftFit(Slot slot, String why)
	{
	}

	/**
	 * Gear a real player gave a bot (FPC-520): it goes on when the class uses it and it is not clearly worse than the worn
	 * piece. Looser than {@link #target}: the set rules are left out (a helmet, gloves or boots of any set, or none), the
	 * shadow weapon rule too, and a piece a little weaker than the worn one still goes on. The grade the bot's level allows,
	 * the class's weapon types, caster or fighter weapon, hands, shield and chest and legs armor type still hold.
	 * @param gear what it wears
	 * @param piece the gift
	 * @param fit what the class wears
	 * @param level the bot's level
	 * @param items item facts (the worn pieces at their enchant)
	 * @return the slot, or why not
	 */
	public static GiftFit giftTarget(Map<Slot, Integer> gear, Piece piece, Fit fit, int level, Items items)
	{
		if (fit == HELD)
		{
			return new GiftFit(null, "my gear is held as it is for now");
		}
		if (piece.grade() > allowedGrade(level))
		{
			return new GiftFit(null, gradeName(piece.grade()) + " grade is above what I can wear at my level");
		}
		switch (piece.kind())
		{
			case WEAPON:
			{
				if (fit.mage() != piece.magic())
				{
					return new GiftFit(null, fit.mage() ? "I'm a caster and it's a fighter's weapon" : "it's a caster's weapon and I fight with physical attacks");
				}
				if (!fit.weapons().isEmpty() && !fit.weapons().contains(piece.type()))
				{
					final List<String> mine = new ArrayList<>();
					for (String type : new java.util.TreeSet<>(fit.weapons()))
					{
						mine.add(weaponWords(type));
					}
					return new GiftFit(null, "I fight with " + String.join(" or ", mine) + ", not " + weaponWords(piece.type()));
				}
				if ((fit.hands() != 0) && ((fit.hands() == 2) != piece.twoHanded()))
				{
					return new GiftFit(null, (fit.hands() == 2) ? "I fight with two-handed weapons" : "I fight with a one-handed weapon");
				}
				if (ColdHeroes.isWeapon(gear.get(Slot.WEAPON)))
				{
					return new GiftFit(null, "I keep my hero weapon until my hero time ends");
				}
				break;
			}
			case SHIELD:
			{
				if (!fit.shield())
				{
					return new GiftFit(null, "I don't fight with a shield");
				}
				break;
			}
			case CHEST:
			case LEGS:
			{
				if (!fit.armor().equals(piece.type()))
				{
					return new GiftFit(null, "I wear " + armorWords(fit.armor()) + ", not " + armorWords(piece.type()));
				}
				break;
			}
			default:
			{
				break; // a helmet, gloves, boots or jewelry: any set (or none) goes on
			}
		}
		final Slot slot = slotFor(gear, piece, fit, items);
		if (slot == null)
		{
			return new GiftFit(null, (piece.kind() == Kind.SHIELD) ? "my weapon takes both hands" : "my armor already covers the legs");
		}
		final Integer wornId = gear.get(slot);
		if ((wornId != null) && (wornId == piece.itemId()))
		{
			return new GiftFit(null, "I already wear one");
		}
		final int before = (slot == Slot.CHEST) ? (worth(gear.get(Slot.CHEST), fit, items) + worth(gear.get(Slot.LEGS), fit, items)) : worth(gear, slot, fit, items);
		final int after = (slot == Slot.CHEST) ? (score(piece, fit) + (piece.fullBody() ? 0 : worth(gear.get(Slot.LEGS), fit, items))) : score(piece, fit);
		if ((before > 0) && ((after * 100L) < (before * (long) GIFT_WORSE_PERCENT)))
		{
			final Piece worn = (wornId == null) ? null : items.piece(wornId);
			return new GiftFit(null, "it's a lot weaker than my " + ((worn == null) ? slot.label() : worn.name()));
		}
		return new GiftFit(slot, null);
	}

	/**
	 * The worn gifts (FPC-520): the slots that hold gear a real player gave the bot, with the gift's grade.
	 * @param gifts the item ids real players gave it
	 * @param gear what it wears
	 * @param items item facts
	 * @return slot to the grade of the gift in it (empty when it wears no gift)
	 */
	public static Map<Slot, Integer> wornGifts(Collection<Integer> gifts, Map<Slot, Integer> gear, Items items)
	{
		final Map<Slot, Integer> worn = new EnumMap<>(Slot.class);
		if (gifts.isEmpty())
		{
			return worn;
		}
		for (Map.Entry<Slot, Integer> entry : gear.entrySet())
		{
			final Piece piece = ((entry.getValue() == null) || !gifts.contains(entry.getValue())) ? null : items.piece(entry.getValue());
			if (piece != null)
			{
				worn.put(entry.getKey(), piece.grade());
			}
		}
		return worn;
	}

	/**
	 * The slots a shopping trip leaves alone because they hold a gift (FPC-520): while the bot's level allows no higher grade
	 * than the gift's, nothing it could buy would be of a higher grade. From the next grade on it shops for the slot again.
	 * @param gifts the item ids real players gave it
	 * @param gear what it wears
	 * @param level its level
	 * @param items item facts
	 * @return the locked slots
	 */
	public static Set<Slot> giftLocked(Collection<Integer> gifts, Map<Slot, Integer> gear, int level, Items items)
	{
		final Set<Slot> locked = EnumSet.noneOf(Slot.class);
		final int allowed = allowedGrade(level);
		for (Map.Entry<Slot, Integer> entry : wornGifts(gifts, gear, items).entrySet())
		{
			if (allowed <= entry.getValue())
			{
				locked.add(entry.getKey());
			}
		}
		return locked;
	}

	/**
	 * Whether a find or a saved piece may not replace a worn gift (FPC-520): only a piece of a higher grade than the gift takes
	 * its place. An earring or a ring is blocked only when both of its slots hold a gift it may not replace.
	 * @param piece a piece
	 * @param gifts the worn gifts ({@link #wornGifts})
	 * @return whether every slot the piece could go into keeps its gift
	 */
	public static boolean giftBlocks(Piece piece, Map<Slot, Integer> gifts)
	{
		if (gifts.isEmpty())
		{
			return false;
		}
		return switch (piece.kind())
		{
			case EAR -> keepsGift(piece, gifts, Slot.EAR1) && keepsGift(piece, gifts, Slot.EAR2);
			case RING -> keepsGift(piece, gifts, Slot.RING1) && keepsGift(piece, gifts, Slot.RING2);
			default -> keepsGift(piece, gifts, Slot.valueOf(piece.kind().name()));
		};
	}

	private static boolean keepsGift(Piece piece, Map<Slot, Integer> gifts, Slot slot)
	{
		final Integer grade = gifts.get(slot);
		return (grade != null) && (piece.grade() <= grade);
	}

	/** @return a weapon type in plain words, such as "polearms" */
	static String weaponWords(String type)
	{
		if (type == null)
		{
			return "other weapons";
		}
		return switch (type)
		{
			case "SWORD" -> "swords";
			case "BLUNT" -> "blunt weapons";
			case "DAGGER" -> "daggers";
			case "BOW" -> "bows";
			case "POLE" -> "polearms";
			case "DUAL" -> "dual swords";
			case "FIST", "DUALFIST" -> "fist weapons";
			case "ETC" -> "other weapons";
			default -> type.toLowerCase(Locale.ROOT);
		};
	}

	/** @return an armor type in plain words, such as "robes" */
	static String armorWords(String type)
	{
		if (type == null)
		{
			return "other armor";
		}
		return switch (type)
		{
			case "HEAVY" -> "heavy armor";
			case "LIGHT" -> "light armor";
			case "MAGIC" -> "robes";
			default -> type.toLowerCase(Locale.ROOT) + " armor";
		};
	}

	/**
	 * How much better a piece is than what it would replace. A chest piece is weighed with the legs: a full-body armor
	 * against the chest and legs it replaces, a plain chest with the legs kept.
	 * @return the gain (not positive when it is no better)
	 */
	public static int gain(Map<Slot, Integer> gear, Slot slot, Piece piece, Fit fit, Items items)
	{
		if (slot == Slot.CHEST)
		{
			final int legs = worth(gear.get(Slot.LEGS), fit, items);
			final int before = worth(gear.get(Slot.CHEST), fit, items) + legs;
			final int after = score(piece, fit) + (piece.fullBody() ? 0 : legs);
			return after - before;
		}
		final int gain = score(piece, fit) - worth(gear, slot, fit, items);
		final Piece worn = (gear.get(Slot.WEAPON) == null) ? null : items.piece(gear.get(Slot.WEAPON));
		if ((slot == Slot.WEAPON) && (worn != null) && items.ability(worn.itemId()) && fits(worn, fit) && (piece.grade() <= worn.grade()))
		{
			return Math.min(0, gain); // a weapon with a special ability is kept until a higher grade one replaces it (its fee would be lost)
		}
		if (completesSet(gear, slot, piece, fit, items))
		{
			return Math.max(1, gain);
		}
		return breaksSet(gear, slot, piece, fit, items) ? Math.min(0, gain) : gain;
	}

	/**
	 * Whether a piece of another set (or of none), of no higher grade, would replace a piece of the worn chest's set: the
	 * bot keeps its set piece, and only a higher grade piece takes its place.
	 */
	private static boolean breaksSet(Map<Slot, Integer> gear, Slot slot, Piece piece, Fit fit, Items items)
	{
		final Integer wornId = gear.get(slot);
		if (!setSlot(slot) || (wornId == null) || (gear.get(Slot.CHEST) == null) || (worth(wornId, fit, items) <= 0) || !items.inSet(gear.get(Slot.CHEST), wornId) || ofWornSet(gear, slot, piece, items))
		{
			return false;
		}
		final Piece worn = items.piece(wornId);
		return (worn != null) && (piece.grade() <= worn.grade());
	}

	/**
	 * @param slot a slot
	 * @return whether the slot takes a piece of the chest's armor set (helmet, gloves, boots)
	 */
	private static boolean setSlot(Slot slot)
	{
		return (slot == Slot.HEAD) || (slot == Slot.GLOVES) || (slot == Slot.FEET);
	}

	/**
	 * @return whether a helmet, gloves or boots belong to the armor set of the chest the bot wears
	 */
	public static boolean ofWornSet(Map<Slot, Integer> gear, Slot slot, Piece piece, Items items)
	{
		final Integer chest = gear.get(Slot.CHEST);
		return setSlot(slot) && (chest != null) && items.inSet(chest, piece.itemId());
	}

	/**
	 * Whether a piece of the worn chest's set would replace one that is not of it, of no higher grade (or one the class
	 * cannot use): that brings the bot closer to the set bonus, so it counts as an upgrade even with less defense.
	 */
	private static boolean completesSet(Map<Slot, Integer> gear, Slot slot, Piece piece, Fit fit, Items items)
	{
		if (!ofWornSet(gear, slot, piece, items))
		{
			return false;
		}
		final Integer wornId = gear.get(slot);
		if ((wornId == null) || (worth(wornId, fit, items) <= 0))
		{
			return true;
		}
		final Piece worn = items.piece(wornId);
		return (worn == null) || (!items.inSet(gear.get(Slot.CHEST), wornId) && (worn.grade() <= piece.grade()));
	}

	/**
	 * The offers for a helmet, gloves or boots slot narrowed to the pieces of the worn chest's set when any are among them,
	 * so a bot completes its set before it takes a piece of another one. Other slots, or no set piece: unchanged.
	 * @return the offers to choose from
	 */
	public static List<Offer> preferSet(Map<Slot, Integer> gear, Slot slot, List<Offer> offers, Items items)
	{
		if (!setSlot(slot) || (gear.get(Slot.CHEST) == null))
		{
			return offers;
		}
		final List<Offer> ofSet = new ArrayList<>();
		for (Offer offer : offers)
		{
			if (ofWornSet(gear, slot, offer.piece(), items))
			{
				ofSet.add(offer);
			}
		}
		return ofSet.isEmpty() ? offers : ofSet;
	}

	/**
	 * @return whether an upgrade is big enough to be worth a trip to town: it fills an empty (or unusable) slot or is at
	 *         least {@link #GOOD_UPGRADE_PERCENT} percent better than what it replaces
	 */
	public static boolean good(Map<Slot, Integer> gear, Slot slot, Piece piece, Fit fit, Items items)
	{
		final int before = (slot == Slot.CHEST) ? (worth(gear.get(Slot.CHEST), fit, items) + worth(gear.get(Slot.LEGS), fit, items)) : worth(gear, slot, fit, items);
		final int gain = gain(gear, slot, piece, fit, items);
		return (gain > 0) && ((before <= 0) || ((gain * 100L) >= (before * (long) GOOD_UPGRADE_PERCENT)) || completesSet(gear, slot, piece, fit, items));
	}

	/**
	 * Shops for gear, slot by slot in {@link #SHOP_ORDER}: for each slot the best upgrade its class uses, its level allows
	 * and it can afford, a shop's offer before another player's when they are equally good. Only an upgrade that is
	 * {@link #good} is bought, so a bot never pays for a piece that is barely better and sells the old one at half price.
	 * What it replaces is taken off (the caller sells it).
	 * @param gear what it wears; updated in place
	 * @param fit what the class wears
	 * @param level the bot's level
	 * @param budget the adena it may spend
	 * @param offers what is for sale
	 * @param items item facts
	 * @return what it bought, in order
	 */
	public static List<Change> shop(Map<Slot, Integer> gear, Fit fit, int level, long budget, List<Offer> offers, Items items)
	{
		return shop(gear, fit, level, budget, offers, items, Set.of());
	}

	/**
	 * As {@link #shop(Map, Fit, int, long, List, Items)}, leaving some slots alone.
	 * @param locked slots it does not shop for (the pieces it bought earlier in the same visit, so it never buys a piece
	 *            and sells it again a moment later)
	 * @return what it bought, in order
	 */
	public static List<Change> shop(Map<Slot, Integer> gear, Fit fit, int level, long budget, List<Offer> offers, Items items, Set<Slot> locked)
	{
		final List<Change> bought = new ArrayList<>();
		long left = Math.max(0L, budget);
		for (Slot slot : SHOP_ORDER)
		{
			if (locked.contains(slot))
			{
				continue;
			}
			final List<Offer> eligible = new ArrayList<>();
			for (Offer offer : offers)
			{
				if ((offer.piece().kind() == slot.kind()) && (offer.price() > 0) && (offer.price() <= left) && (target(gear, offer.piece(), fit, level, items) == slot) && good(gear, slot, offer.piece(), fit, items))
				{
					eligible.add(offer);
				}
			}
			Offer best = null;
			int bestGain = 0;
			for (Offer offer : preferSet(gear, slot, eligible, items))
			{
				final int gain = gain(gear, slot, offer.piece(), fit, items);
				if ((best == null) || (gain > bestGain) || ((gain == bestGain) && better(offer, best)))
				{
					best = offer;
					bestGain = gain;
				}
			}
			if (best != null)
			{
				left -= best.price();
				bought.add(new Change(slot, best.piece(), best.price(), best.shop(), bestGain, true, put(gear, slot, best.piece(), items)));
			}
		}
		return bought;
	}

	/** The slots a gear milestone covers, in the order they are filled: weapon, then body armor, then the shield. */
	public static final List<Slot> MILESTONE_ORDER = List.of(Slot.WEAPON, Slot.CHEST, Slot.LEGS, Slot.HEAD, Slot.GLOVES, Slot.FEET, Slot.SHIELD);

	/**
	 * The gear milestone (FPC-354), as players gear up: from level 20 a bot owes itself a D grade weapon and armor, from 40
	 * C grade, and so on. A weapon or armor slot that is empty or below the grade its level allows is a gap. For a gap the
	 * bot looks at the pieces of that grade, and, while the slot is still below D, the D and better pieces up to that grade
	 * too (a D piece is the bridge to the next grade). Jewelry is never a gap.
	 * @return the offers that close this slot's gap, or an empty list when the slot has none (or nothing for sale closes it)
	 */
	private static List<Offer> gapOffers(Map<Slot, Integer> gear, Slot slot, Fit fit, int level, List<Offer> offers, Items items)
	{
		final int allowed = allowedGrade(level);
		final List<Offer> closing = new ArrayList<>();
		if (allowed <= 0)
		{
			return closing; // no grade yet: nothing to owe
		}
		final Integer wornId = gear.get(slot);
		if ((slot == Slot.LEGS) && (gear.get(Slot.CHEST) != null))
		{
			final Piece chest = items.piece(gear.get(Slot.CHEST));
			if ((chest != null) && chest.fullBody())
			{
				return closing; // a full-body armor covers the legs: the chest slot owes for both
			}
		}
		final int worn = (worth(wornId, fit, items) > 0) ? grade(wornId, items) : -1; // empty or unusable: owes everything
		if (worn >= allowed)
		{
			return closing;
		}
		for (Offer offer : offers)
		{
			final int grade = offer.piece().grade();
			final boolean closes = (grade == allowed) || ((worn < 1) && (grade >= 1) && (grade <= allowed));
			if (closes && (offer.piece().kind() == slot.kind()) && (offer.price() > 0) && (target(gear, offer.piece(), fit, level, items) == slot))
			{
				closing.add(offer);
			}
		}
		return closing;
	}

	/**
	 * Closes the gaps of the gear milestone it can afford, slot by slot in {@link #MILESTONE_ORDER}: for each gap the piece of
	 * the full grade if it can afford one (the cheapest, then the better), else the cheapest D bridge it can afford. A gap it
	 * cannot afford does not stop the next one (an unfunded weapon never holds back armor it can buy).
	 * @param gear what it wears; updated in place
	 * @param locked slots it does not shop for
	 * @return what it bought, in order
	 */
	public static List<Change> fillGaps(Map<Slot, Integer> gear, Fit fit, int level, long budget, List<Offer> offers, Items items, Set<Slot> locked)
	{
		final List<Change> bought = new ArrayList<>();
		long left = Math.max(0L, budget);
		final int allowed = allowedGrade(level);
		for (Slot slot : MILESTONE_ORDER)
		{
			if (locked.contains(slot))
			{
				continue;
			}
			final List<Offer> affordable = new ArrayList<>();
			for (Offer offer : gapOffers(gear, slot, fit, level, offers, items))
			{
				if (offer.price() <= left)
				{
					affordable.add(offer);
				}
			}
			Offer best = null;
			for (Offer offer : preferSet(gear, slot, affordable, items))
			{
				if ((best == null) || ((offer.piece().grade() == allowed) && (best.piece().grade() != allowed)) || ((offer.piece().grade() == best.piece().grade()) && cheaperGap(offer, best, gear, slot, fit, items)))
				{
					best = offer;
				}
			}
			if (best != null)
			{
				left -= best.price();
				final int gain = gain(gear, slot, best.piece(), fit, items);
				bought.add(new Change(slot, best.piece(), best.price(), best.shop(), gain, true, put(gear, slot, best.piece(), items)));
			}
		}
		return bought;
	}

	/**
	 * What a bot with a gap it cannot close yet saves for: the cheapest piece that closes its first gap in
	 * {@link #MILESTONE_ORDER}, whatever it costs. Null when its gear meets the milestone.
	 * @param locked slots it does not shop for
	 * @return the piece and its slot, or null
	 */
	public static Change gapWish(Map<Slot, Integer> gear, Fit fit, int level, List<Offer> offers, Items items, Set<Slot> locked)
	{
		for (Slot slot : MILESTONE_ORDER)
		{
			if (locked.contains(slot))
			{
				continue;
			}
			Offer cheapest = null;
			for (Offer offer : preferSet(gear, slot, gapOffers(gear, slot, fit, level, offers, items), items))
			{
				if ((cheapest == null) || cheaperGap(offer, cheapest, gear, slot, fit, items))
				{
					cheapest = offer;
				}
			}
			if (cheapest != null)
			{
				return new Change(slot, cheapest.piece(), cheapest.price(), cheapest.shop(), gain(gear, slot, cheapest.piece(), fit, items), true, List.of());
			}
		}
		return null;
	}

	/** Between two pieces closing the same gap: the cheaper, then the better, then as {@link #better}. */
	private static boolean cheaperGap(Offer offer, Offer than, Map<Slot, Integer> gear, Slot slot, Fit fit, Items items)
	{
		if (offer.price() != than.price())
		{
			return offer.price() < than.price();
		}
		final int one = gain(gear, slot, offer.piece(), fit, items);
		final int two = gain(gear, slot, than.piece(), fit, items);
		return (one != two) ? (one > two) : better(offer, than);
	}

	/**
	 * The upgrade a bot wants most but cannot afford yet: the first slot in {@link #SHOP_ORDER} with a good upgrade on
	 * sale, at its cheapest good offer. Used to say what it is saving up for.
	 * @return the offer and its slot, or null when nothing good is for sale
	 */
	public static Change wish(Map<Slot, Integer> gear, Fit fit, int level, List<Offer> offers, Items items)
	{
		return wish(gear, fit, level, offers, items, Long.MAX_VALUE);
	}

	/**
	 * As {@link #wish(Map, Fit, int, List, Items)}, leaving out every offer dearer than {@code maxPrice}: a slot whose good upgrades are all out of reach
	 * is passed over for the next one, as a player with the newbie staff sets its sights on armor and jewelry, not on a staff it cannot pay for before D grade.
	 * @param maxPrice the dearest piece worth wishing for
	 * @return the offer and its slot, or null when nothing good is for sale within that price
	 */
	public static Change wish(Map<Slot, Integer> gear, Fit fit, int level, List<Offer> offers, Items items, long maxPrice)
	{
		for (Slot slot : SHOP_ORDER)
		{
			Offer cheapest = null;
			for (Offer offer : offers)
			{
				if ((offer.piece().kind() != slot.kind()) || (offer.price() <= 0) || (offer.price() > maxPrice) || (target(gear, offer.piece(), fit, level, items) != slot) || !good(gear, slot, offer.piece(), fit, items))
				{
					continue;
				}
				if ((cheapest == null) || (offer.price() < cheapest.price()) || ((offer.price() == cheapest.price()) && better(offer, cheapest)))
				{
					cheapest = offer;
				}
			}
			if (cheapest != null)
			{
				return new Change(slot, cheapest.piece(), cheapest.price(), cheapest.shop(), gain(gear, slot, cheapest.piece(), fit, items), true, List.of());
			}
		}
		return null;
	}

	/**
	 * A stop-gap weapon for a bot that wears none (its shadow weapon wore out and its wish is out of reach): of the weapons its class
	 * uses and its level allows, of any grade, the best it can afford within {@code budget} (as {@link #shop}); when that is none, the
	 * cheapest it can afford with all its {@code cash}, out of its operating reserve (a player never hunts without a weapon). The wish
	 * stays on its list and replaces the bridge through the normal upgrade path.
	 * @param gear what it wears; updated in place when it buys
	 * @param budget what it may spend above its reserve
	 * @param cash everything it can spend
	 * @return the weapon bought, or null when it wears one already or can afford none
	 */
	public static Change bridgeWeapon(Map<Slot, Integer> gear, Fit fit, int level, long budget, long cash, List<Offer> offers, Items items)
	{
		if (gear.get(Slot.WEAPON) != null)
		{
			return null;
		}
		final List<Offer> weapons = new ArrayList<>();
		for (Offer offer : offers)
		{
			if (offer.piece().kind() == Kind.WEAPON)
			{
				weapons.add(offer);
			}
		}
		final Set<Slot> others = java.util.EnumSet.complementOf(java.util.EnumSet.of(Slot.WEAPON));
		final List<Change> inReserve = shop(gear, fit, level, budget, weapons, items, others);
		if (!inReserve.isEmpty())
		{
			return inReserve.get(0);
		}
		final Offer cheapest = cheapestWeapon(gear, fit, level, cash, weapons, items);
		return (cheapest == null) ? null : new Change(Slot.WEAPON, cheapest.piece(), cheapest.price(), cheapest.shop(), gain(gear, Slot.WEAPON, cheapest.piece(), fit, items), true, put(gear, Slot.WEAPON, cheapest.piece(), items));
	}

	/** @return the cheapest weapon its class uses and its level allows that {@code cash} pays for (the stop-gap of {@link #bridgeWeapon}), or null */
	public static Offer cheapestWeapon(Map<Slot, Integer> gear, Fit fit, int level, long cash, List<Offer> offers, Items items)
	{
		Offer cheapest = null;
		for (Offer offer : offers)
		{
			if ((offer.piece().kind() == Kind.WEAPON) && (offer.price() > 0) && (offer.price() <= cash) && (target(gear, offer.piece(), fit, level, items) == Slot.WEAPON) && ((cheapest == null) || (offer.price() < cheapest.price()) || ((offer.price() == cheapest.price()) && better(offer, cheapest))))
			{
				cheapest = offer;
			}
		}
		return cheapest;
	}

	/**
	 * Puts on the drops that are better than what it wears, best first. The rest are left for the caller to sell.
	 * @param gear what it wears; updated in place
	 * @param drops the pieces that dropped
	 * @param fit what the class wears
	 * @param level the bot's level
	 * @param items item facts
	 * @return what it put on, each with what it took off
	 */
	public static List<Change> wearDrops(Map<Slot, Integer> gear, List<Piece> drops, Fit fit, int level, Items items)
	{
		final List<Change> worn = new ArrayList<>();
		final List<Piece> left = new ArrayList<>(drops);
		boolean progress = true;
		while (progress && !left.isEmpty())
		{
			progress = false;
			Piece best = null;
			Slot bestSlot = null;
			int bestGain = 0;
			for (Piece piece : left)
			{
				final Slot slot = target(gear, piece, fit, level, items);
				if (slot == null)
				{
					continue;
				}
				final int gain = gain(gear, slot, piece, fit, items);
				if ((best == null) || (gain > bestGain))
				{
					best = piece;
					bestSlot = slot;
					bestGain = gain;
				}
			}
			if (best != null)
			{
				left.remove(best);
				final boolean good = good(gear, bestSlot, best, fit, items);
				worn.add(new Change(bestSlot, best, 0L, false, bestGain, good, put(gear, bestSlot, best, items)));
				progress = true;
			}
		}
		return worn;
	}

	/**
	 * Rolls what drops over a stretch of hunting: each item drops at least once with the chance that it drops in that
	 * many kills. One of each is plenty for gear.
	 * @param chances each item's chance per kill (0 to 1)
	 * @param kills how many kills
	 * @param random the dice
	 * @return the items that dropped
	 */
	public static List<Integer> roll(Map<Integer, Double> chances, double kills, Random random)
	{
		final List<Integer> dropped = new ArrayList<>();
		if (kills <= 0)
		{
			return dropped;
		}
		for (Map.Entry<Integer, Double> entry : chances.entrySet())
		{
			final double perKill = Math.max(0.0, Math.min(1.0, entry.getValue()));
			if ((perKill > 0) && (random.nextDouble() < (1.0 - Math.pow(1.0 - perKill, kills))))
			{
				dropped.add(entry.getKey());
			}
		}
		return dropped;
	}

	/**
	 * How far its gear lags its level: the grades its weapon and its chest armor are below the grade its level allows,
	 * whichever is further behind.
	 * @param gear what it wears
	 * @param level its level
	 * @param items item facts
	 * @return 0 when it wears gear of its grade
	 */
	public static int behind(Map<Slot, Integer> gear, int level, Items items)
	{
		final int allowed = allowedGrade(level);
		return Math.max(0, allowed - Math.min(grade(gear.get(Slot.WEAPON), items), grade(gear.get(Slot.CHEST), items)));
	}

	/**
	 * @param gear what it wears
	 * @param items item facts
	 * @return its weapon's grade (0 without a weapon)
	 */
	public static int weaponGrade(Map<Slot, Integer> gear, Items items)
	{
		return grade(gear.get(Slot.WEAPON), items);
	}

	/**
	 * @param gear what it wears
	 * @return the items in slot order (for putting them on)
	 */
	public static List<Integer> items(Map<Slot, Integer> gear)
	{
		final List<Integer> ids = new ArrayList<>();
		for (Slot slot : Slot.values())
		{
			final Integer id = gear.get(slot);
			if ((id != null) && (id > 0))
			{
				ids.add(id);
			}
		}
		return ids;
	}

	/**
	 * @param gear what it wears
	 * @return the row text, "slot:item" pairs separated by commas
	 */
	public static String encode(Map<Slot, Integer> gear)
	{
		final StringBuilder sb = new StringBuilder();
		for (Slot slot : Slot.values())
		{
			final Integer id = gear.get(slot);
			if ((id == null) || (id <= 0))
			{
				continue;
			}
			if (sb.length() > 0)
			{
				sb.append(',');
			}
			sb.append(slot.key()).append(':').append(id);
		}
		return sb.toString();
	}

	/**
	 * @param text the row text
	 * @return the gear, or null when the row has none recorded yet (a row from before gear was kept per slot)
	 */
	public static Map<Slot, Integer> decode(String text)
	{
		if (text == null)
		{
			return null;
		}
		final Map<Slot, Integer> gear = new EnumMap<>(Slot.class);
		for (String pair : text.split(","))
		{
			final int colon = pair.indexOf(':');
			if (colon <= 0)
			{
				continue;
			}
			try
			{
				final Slot slot = Slot.valueOf(pair.substring(0, colon).trim().toUpperCase());
				final int id = Integer.parseInt(pair.substring(colon + 1).trim());
				if (id > 0)
				{
					gear.put(slot, id);
				}
			}
			catch (IllegalArgumentException e)
			{
				// skip a damaged pair (NumberFormatException is an IllegalArgumentException)
			}
		}
		return gear;
	}

	/**
	 * Sorts a set of items into slots, the way the game fills them: the first earring and ring in the first slot, the
	 * second in the other. Items that are not gear, or for which the slot is taken, are left out.
	 * @param ids items, weapon first
	 * @param items item facts
	 * @return the gear
	 */
	public static Map<Slot, Integer> assign(List<Integer> ids, Items items)
	{
		final Map<Slot, Integer> gear = new EnumMap<>(Slot.class);
		for (int id : ids)
		{
			final Piece piece = items.piece(id);
			if (piece == null)
			{
				continue;
			}
			for (Slot slot : Slot.values())
			{
				if ((slot.kind() == piece.kind()) && !gear.containsKey(slot))
				{
					gear.put(slot, id);
					if (piece.fullBody())
					{
						gear.remove(Slot.LEGS);
					}
					break;
				}
			}
		}
		return gear;
	}

	/**
	 * Describes a change for the decision log, for example "a Sword of Revolution (weapon, D, P.Atk 107 over 64)".
	 * @param change the change
	 * @param fit what the class wears
	 * @return the text
	 */
	public static String describe(Change change, Fit fit)
	{
		final Piece piece = change.piece();
		final String stat = switch (piece.kind())
		{
			case WEAPON -> fit.mage() ? "M.Atk" : "P.Atk";
			case NECK, EAR, RING -> "M.Def";
			case SHIELD -> "Shield Def";
			default -> "P.Def";
		};
		return piece.name() + " (" + change.slot().label() + ", " + gradeName(piece.grade()) + ", " + stat + " " + score(piece, fit) + ", +" + change.gain() + ")";
	}

	/** Puts a piece in its slot and returns what came off. */
	static List<Integer> put(Map<Slot, Integer> gear, Slot slot, Piece piece, Items items)
	{
		final List<Integer> removed = new ArrayList<>();
		final Integer old = gear.put(slot, piece.itemId());
		if ((old != null) && (old > 0))
		{
			removed.add(old);
		}
		if (piece.fullBody())
		{
			final Integer legs = gear.remove(Slot.LEGS);
			if ((legs != null) && (legs > 0))
			{
				removed.add(legs);
			}
		}
		if ((slot == Slot.WEAPON) && piece.twoHanded())
		{
			final Integer shield = gear.remove(Slot.SHIELD);
			if ((shield != null) && (shield > 0))
			{
				removed.add(shield);
			}
		}
		return removed;
	}

	/** The slot a piece goes into: its own, or the weaker of the two earring or ring slots. */
	private static Slot slotFor(Map<Slot, Integer> gear, Piece piece, Fit fit, Items items)
	{
		switch (piece.kind())
		{
			case EAR:
			{
				return weaker(gear, Slot.EAR1, Slot.EAR2, fit, items);
			}
			case RING:
			{
				return weaker(gear, Slot.RING1, Slot.RING2, fit, items);
			}
			case SHIELD:
			{
				final Piece weapon = (gear.get(Slot.WEAPON) == null) ? null : items.piece(gear.get(Slot.WEAPON));
				return ((weapon != null) && weapon.twoHanded()) ? null : Slot.SHIELD;
			}
			case LEGS:
			{
				final Piece chest = (gear.get(Slot.CHEST) == null) ? null : items.piece(gear.get(Slot.CHEST));
				return ((chest != null) && chest.fullBody()) ? null : Slot.LEGS;
			}
			default:
			{
				return Slot.valueOf(piece.kind().name());
			}
		}
	}

	/** The weaker of two slots; when they are equal, an empty one first. */
	private static Slot weaker(Map<Slot, Integer> gear, Slot first, Slot second, Fit fit, Items items)
	{
		final int one = worth(gear, first, fit, items);
		final int two = worth(gear, second, fit, items);
		if (one != two)
		{
			return (one < two) ? first : second;
		}
		return ((gear.get(first) == null) || (gear.get(second) != null)) ? first : second;
	}

	/** What the piece in a slot counts for (Items.worn: an enchant counts on one copy of a pair): its score, or nothing when empty or unused by its class. */
	private static int worth(Map<Slot, Integer> gear, Slot slot, Fit fit, Items items)
	{
		final Piece piece = items.worn(gear, slot);
		return ((piece == null) || !fits(piece, fit)) ? 0 : score(piece, fit);
	}

	/** What a worn item counts for: its score, or nothing when there is none or its class does not use it. */
	private static int worth(Integer itemId, Fit fit, Items items)
	{
		if ((itemId == null) || (itemId <= 0))
		{
			return 0;
		}
		final Piece piece = items.piece(itemId);
		return ((piece == null) || !fits(piece, fit)) ? 0 : score(piece, fit);
	}

	private static int grade(Integer itemId, Items items)
	{
		final Piece piece = ((itemId == null) || (itemId <= 0)) ? null : items.piece(itemId);
		return (piece == null) ? 0 : piece.grade();
	}

	/** Between two equally good offers: the cheaper, then a shop's over a trade, then the lower item id. */
	private static boolean better(Offer offer, Offer than)
	{
		if (offer.price() != than.price())
		{
			return offer.price() < than.price();
		}
		if (offer.shop() != than.shop())
		{
			return offer.shop();
		}
		return offer.piece().itemId() < than.piece().itemId();
	}
}
