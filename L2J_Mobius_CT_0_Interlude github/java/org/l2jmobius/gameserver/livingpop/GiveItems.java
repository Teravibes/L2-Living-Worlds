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
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;


/**
 * The "give an item to a bot" GM tool (l2admin Living Population tab): request parsing and the rules for what a cold bot's
 * model can take. The monitor adds a {@code "give"} list to {@code LivingPopulation-requests.json}; {@link LivingGiveItems}
 * applies each entry and answers in {@code LivingPopulation-give-results.json}. Pure (no game types), so the standalone
 * test lane covers it.
 */
public final class GiveItems
{
	/** The most adena one request gives (a character's purse is an int). */
	public static final long MAX_ADENA = 2_000_000_000L;
	/** The most of one stackable item one request gives. */
	public static final long MAX_STACK = 1_000_000L;
	/** The most of one item that does not stack one request gives. */
	public static final long MAX_UNSTACKED = 20L;
	/** The most requests one file may carry; the rest are refused. */
	public static final int MAX_PER_FILE = 200;

	private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
	private static final int PROBE_MYSTIC = 10; // class ids that tell the shot kinds apart (see shotGrade)
	private static final int PROBE_FIGHTER = 0;

	/** What a request gives. */
	public enum Kind
	{
		/** Gear into one of the bot's slots. */
		EQUIP,
		/** Potions, shots, Scrolls of Escape or arrows. */
		SUPPLY,
		/** Adena. */
		ADENA,
		/** Anything else, into a live bot's bag. */
		BAG,
		/** Teaches a recipe. */
		RECIPE
	}

	/**
	 * One request.
	 * @param id the request's id (its file name without .json)
	 * @param botId the bot's id
	 * @param botName the bot's name, which must match its id (so a stale request never lands on a reused id)
	 * @param kind what is given
	 * @param slot for gear, the slot
	 * @param itemId the item (recipe item for a recipe, 0 for adena)
	 * @param count how many
	 * @param force whether the launcher's "show everything" was on: the class and level filters are lifted
	 */
	public record Request(String id, long botId, String botName, Kind kind, LivingGear.Slot slot, int itemId, long count, boolean force)
	{
	}

	/**
	 * A parsed file.
	 * @param request the request, or null when it was refused
	 * @param id the request's id when it had a usable one (the answer goes under it), else null
	 * @param error why it was refused, or null
	 */
	public record Parsed(Request request, String id, String error)
	{
	}

	/** What a rule says. */
	public record Verdict(boolean ok, String message)
	{
		public static Verdict yes(String message)
		{
			return new Verdict(true, message);
		}

		public static Verdict no(String message)
		{
			return new Verdict(false, message);
		}
	}

	private GiveItems()
	{
	}

	/**
	 * Reads one entry of the request file's give list:
	 * {"id":"g1","bot":123,"name":"Ann","kind":"EQUIP","slot":"WEAPON","item":6370,"count":1,"force":false}.
	 * @param entry the entry as the JSON parser gives it
	 * @return the request, or why it is not one (with the id when it had a usable one)
	 */
	public static Parsed parse(Object entry)
	{
		if (!(entry instanceof Map<?, ?> map))
		{
			return new Parsed(null, null, "not a JSON object");
		}
		final String id = (map.get("id") instanceof String text) ? text : null;
		if ((id == null) || !ID.matcher(id).matches())
		{
			return new Parsed(null, null, "missing or bad request id");
		}
		final Long bot = whole(map.get("bot"));
		if ((bot == null) || (bot <= 0L))
		{
			return new Parsed(null, id, "missing bot id");
		}
		if (!(map.get("name") instanceof String name) || name.isBlank() || (name.length() > 64))
		{
			return new Parsed(null, id, "missing bot name");
		}
		final Kind kind;
		try
		{
			kind = Kind.valueOf(String.valueOf(map.get("kind")).toUpperCase());
		}
		catch (IllegalArgumentException e)
		{
			return new Parsed(null, id, "unknown kind " + map.get("kind"));
		}
		LivingGear.Slot slot = null;
		if (kind == Kind.EQUIP)
		{
			try
			{
				slot = LivingGear.Slot.valueOf(String.valueOf(map.get("slot")).toUpperCase());
			}
			catch (IllegalArgumentException e)
			{
				return new Parsed(null, id, "unknown slot " + map.get("slot"));
			}
		}
		final Long item = (map.get("item") == null) ? Long.valueOf(0L) : whole(map.get("item"));
		if ((item == null) || (item < 0L) || (item > Integer.MAX_VALUE) || ((kind != Kind.ADENA) && (item == 0L)))
		{
			return new Parsed(null, id, "missing or bad item id");
		}
		final Long count = (map.get("count") == null) ? Long.valueOf(1L) : whole(map.get("count"));
		final long max = (kind == Kind.ADENA) ? MAX_ADENA : ((kind == Kind.EQUIP) || (kind == Kind.RECIPE)) ? 1L : MAX_STACK;
		if ((count == null) || (count < 1L) || (count > max))
		{
			return new Parsed(null, id, "count must be 1 to " + max);
		}
		return new Parsed(new Request(id, bot, name, kind, slot, (kind == Kind.ADENA) ? 0 : item.intValue(), count, Boolean.TRUE.equals(map.get("force"))), id, null);
	}

	private static Long whole(Object value)
	{
		return (value instanceof Long number) ? number : null;
	}

	/**
	 * @param count how many a request gives
	 * @param stackable whether the item stacks
	 * @return null when the count is fine for the item, else why not
	 */
	public static String bagCount(long count, boolean stackable)
	{
		return (!stackable && (count > MAX_UNSTACKED)) ? ("at most " + MAX_UNSTACKED + " of an item that does not stack") : null;
	}

	/** @return the text in JSON quotes, escaped */
	public static String quote(String text)
	{
		final StringBuilder sb = new StringBuilder("\"");
		for (int i = 0; i < text.length(); i++)
		{
			final char c = text.charAt(i);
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

	/**
	 * @param id the request id
	 * @param verdict how it went
	 * @param realNow the wall clock, which the launcher compares with its own
	 * @return the result file the launcher shows
	 */
	public static String resultJson(String id, Verdict verdict, long realNow)
	{
		return "{\"id\":" + quote(id) + ",\"status\":\"" + (verdict.ok() ? "ok" : "refused") + "\",\"message\":" + quote(verdict.message()) + ",\"at\":" + realNow + "}";
	}

	// ----- gear -----

	/**
	 * What putting a piece on a cold bot comes to.
	 * @param refusal why not, or null
	 * @param after the gear it wears then
	 * @param replaced the items it no longer wears
	 */
	public record Equip(String refusal, Map<LivingGear.Slot, Integer> after, List<Integer> replaced)
	{
	}

	/**
	 * Puts a piece on a cold bot's model through the same slot rules the bot's own shopping uses, keeping the set consistent:
	 * a two-handed weapon takes the shield off, a full-body chest the legs, and neither a shield under a two-handed weapon
	 * nor legs under a full-body chest go on.
	 * @param piece the piece (null: not gear)
	 * @param slot the slot the GM chose
	 * @param fit what the bot's class wears
	 * @param level the bot's level
	 * @param force whether the class and grade limits are lifted
	 * @param worn what it wears
	 * @param items item facts (for the worn weapon and chest)
	 * @return the result
	 */
	public static Equip equipCold(LivingGear.Piece piece, LivingGear.Slot slot, LivingGear.Fit fit, int level, boolean force, Map<LivingGear.Slot, Integer> worn, LivingGear.Items items)
	{
		if (piece == null)
		{
			return new Equip("that item is not gear a bot wears", worn, List.of());
		}
		if (piece.kind() != slot.kind())
		{
			return new Equip(piece.name() + " is a " + piece.kind().name().toLowerCase() + ", not a " + slot.label() + " slot item", worn, List.of());
		}
		if (!force)
		{
			if (!LivingGear.fits(piece, fit))
			{
				return new Equip("its class cannot use " + piece.name() + " (show everything lifts this)", worn, List.of());
			}
			if (piece.grade() > LivingGear.allowedGrade(level))
			{
				return new Equip(piece.name() + " is " + LivingGear.gradeName(piece.grade()) + " grade; a level " + level + " bot may wear up to " + LivingGear.gradeName(LivingGear.allowedGrade(level)) + " (show everything lifts this)", worn, List.of());
			}
		}
		final Map<LivingGear.Slot, Integer> after = new EnumMap<>(LivingGear.Slot.class);
		after.putAll(worn);
		final List<Integer> replaced = new ArrayList<>();
		final Integer weaponId = worn.get(LivingGear.Slot.WEAPON);
		final Integer chestId = worn.get(LivingGear.Slot.CHEST);
		final LivingGear.Piece weapon = (weaponId == null) ? null : items.piece(weaponId);
		final LivingGear.Piece chest = (chestId == null) ? null : items.piece(chestId);
		if ((slot == LivingGear.Slot.SHIELD) && (weapon != null) && weapon.twoHanded())
		{
			return new Equip("it wields the two-handed " + weapon.name() + ", so no shield (give it a one-handed weapon first)", worn, List.of());
		}
		if ((slot == LivingGear.Slot.LEGS) && (chest != null) && chest.fullBody())
		{
			return new Equip("its " + chest.name() + " covers the legs (give it a different chest piece first)", worn, List.of());
		}
		final Integer old = after.put(slot, piece.itemId());
		if (old != null)
		{
			replaced.add(old);
		}
		if ((slot == LivingGear.Slot.WEAPON) && piece.twoHanded() && (after.remove(LivingGear.Slot.SHIELD) != null))
		{
			replaced.add(worn.get(LivingGear.Slot.SHIELD));
		}
		if ((slot == LivingGear.Slot.CHEST) && piece.fullBody() && (after.remove(LivingGear.Slot.LEGS) != null))
		{
			replaced.add(worn.get(LivingGear.Slot.LEGS));
		}
		return new Equip(null, after, replaced);
	}

	// ----- supplies -----

	/** What a supply item is. */
	public enum Supply
	{
		POTION,
		ESCAPE,
		SHOT,
		ARROW,
		NONE
	}

	/**
	 * @param itemId an item
	 * @return what kind of supply it is for the bots
	 */
	public static Supply supplyOf(int itemId)
	{
		for (int potion : LivingSupplies.POTION_IDS)
		{
			if (potion == itemId)
			{
				return Supply.POTION;
			}
		}
		if (itemId == LivingSupplies.SCROLL_OF_ESCAPE)
		{
			return Supply.ESCAPE;
		}
		if (shotGrade(itemId) >= 0)
		{
			return Supply.SHOT;
		}
		return (LivingSupplies.arrowGrade(itemId) >= 0) ? Supply.ARROW : Supply.NONE;
	}

	/**
	 * @param itemId an item
	 * @return the grade of the soulshot, spiritshot or blessed spiritshot it is (0 no grade to 5 S), or -1 when it is not a shot
	 */
	public static int shotGrade(int itemId)
	{
		for (int grade = 0; grade <= 5; grade++)
		{
			if ((itemId == LivingSupplies.shotIdForGrade(PROBE_FIGHTER, grade, false)) || (itemId == LivingSupplies.shotIdForGrade(PROBE_MYSTIC, grade, false)) || (itemId == LivingSupplies.shotIdForGrade(PROBE_MYSTIC, grade, true)))
			{
				return grade;
			}
		}
		return -1;
	}

	/**
	 * @param itemId a shot
	 * @param classId a class
	 * @param level its level
	 * @return whether the class fires that kind (spiritshots for a mystic, soulshots for the rest) at a grade the level may use
	 */
	public static boolean shotFits(int itemId, int classId, int level)
	{
		final int grade = shotGrade(itemId);
		if ((grade < 0) || (grade > LivingGear.allowedGrade(level)))
		{
			return false;
		}
		final boolean spirit = (itemId == LivingSupplies.shotIdForGrade(PROBE_MYSTIC, grade, false)) || (itemId == LivingSupplies.shotIdForGrade(PROBE_MYSTIC, grade, true));
		return spirit == LivingSupplies.isMystic(classId);
	}

	/**
	 * @param classId a bot's class
	 * @param level its level
	 * @param weaponGrade the grade of its weapon
	 * @param bow whether it fires a bow
	 * @return the supply items it may legally be given: its potions, Scrolls of Escape, the shots it fires and, for a bow, arrows of the bow's grade
	 */
	public static List<Integer> legalSupplies(int classId, int level, int weaponGrade, boolean bow)
	{
		final List<Integer> ids = new ArrayList<>();
		for (int potion : LivingSupplies.POTION_IDS)
		{
			ids.add(potion);
		}
		ids.add(LivingSupplies.SCROLL_OF_ESCAPE);
		final int top = LivingGear.allowedGrade(level);
		for (int grade = 0; grade <= top; grade++)
		{
			final boolean mystic = LivingSupplies.isMystic(classId);
			ids.add(LivingSupplies.shotIdForGrade(classId, grade, false));
			if (mystic)
			{
				ids.add(LivingSupplies.shotIdForGrade(classId, grade, true));
			}
		}
		if (bow)
		{
			ids.add(LivingSupplies.arrowIdForGrade(weaponGrade));
		}
		return ids;
	}

	/**
	 * What giving a supply to a cold bot comes to.
	 * @param refusal why not, or null
	 * @param kind the supply
	 * @param replace true when the stock it held of another shot or arrow item is replaced
	 */
	public record SupplyPlan(String refusal, Supply kind, boolean replace)
	{
	}

	/**
	 * @param itemId the item
	 * @param classId the bot's class
	 * @param level its level
	 * @param force whether the class and grade limits are lifted
	 * @param shotItem the shot it holds (0 none)
	 * @param shots how many
	 * @param arrowItem the arrows it holds (0 none)
	 * @param arrows how many
	 * @param weaponGrade the grade of its weapon
	 * @param bow whether it fires a bow
	 * @return what the cold model does with it, or why not
	 */
	public static SupplyPlan coldSupply(int itemId, int classId, int level, boolean force, int shotItem, long shots, int arrowItem, long arrows, int weaponGrade, boolean bow)
	{
		final Supply kind = supplyOf(itemId);
		switch (kind)
		{
			case POTION:
			case ESCAPE:
			{
				return new SupplyPlan(null, kind, false);
			}
			case SHOT:
			{
				if (!force && !shotFits(itemId, classId, level))
				{
					return new SupplyPlan("this bot does not fire that shot (class or grade; show everything lifts this)", kind, false);
				}
				if ((shotItem != itemId) && (shotItem != 0) && (shots > 0L) && !force)
				{
					return new SupplyPlan("it holds " + shots + " of another shot item; show everything replaces them", kind, false);
				}
				return new SupplyPlan(null, kind, (shotItem != itemId) && (shotItem != 0) && (shots > 0L));
			}
			case ARROW:
			{
				if (!force && !(bow && (LivingSupplies.arrowGrade(itemId) == weaponGrade)))
				{
					return new SupplyPlan("it does not fire a bow of that arrow's grade (show everything lifts this)", kind, false);
				}
				if ((arrowItem != itemId) && (arrowItem != 0) && (arrows > 0L) && !force)
				{
					return new SupplyPlan("it holds " + arrows + " of other arrows; show everything replaces them", kind, false);
				}
				return new SupplyPlan(null, kind, (arrowItem != itemId) && (arrowItem != 0) && (arrows > 0L));
			}
			default:
			{
				return new SupplyPlan("a simulated bot holds only potions, shots, Scrolls of Escape, arrows and adena (a live bot takes anything in its bag)", kind, false);
			}
		}
	}

	// ----- recipes -----

	/**
	 * What teaching a recipe to a cold bot comes to.
	 * @param refusal why not, or null
	 * @param shot the shot recipe (its bit goes into the bot's recipes), or null
	 * @param gear the gear recipe (its item goes into the bot's gear recipes), or null
	 * @param note a remark for the result (force kept a recipe the bot cannot use yet)
	 */
	public record RecipePlan(String refusal, ShotCrafting.Recipe shot, GearCrafting.Recipe gear, String note)
	{
	}

	/**
	 * The cold crafters keep what they have learned in two places: shot recipes as bits (ColdBot.getRecipes) and gear
	 * recipes as item ids (ColdBot.getGearRecipes). Anything else a recipe book can hold (potions, common items) is not
	 * something the cold crafting model makes, so it is refused.
	 * @param recipeItemId the recipe item
	 * @param gearList the gear recipes the crafters can make
	 * @param level the bot's level
	 * @param trade what the bot crafts (null: it does not craft, or crafting is off)
	 * @param shotBits the shot recipes it knows
	 * @param gearKnown the gear recipes it knows
	 * @param force whether the level and trade limits are lifted
	 * @return the plan
	 */
	public static RecipePlan coldRecipe(int recipeItemId, List<GearCrafting.Recipe> gearList, int level, Crafters.Trade trade, int shotBits, Set<Integer> gearKnown, boolean force)
	{
		ShotCrafting.Recipe shot = null;
		for (ShotCrafting.Recipe candidate : ShotCrafting.RECIPES)
		{
			if (candidate.recipeItemId() == recipeItemId)
			{
				shot = candidate;
			}
		}
		GearCrafting.Recipe gear = null;
		for (GearCrafting.Recipe candidate : gearList)
		{
			if (candidate.recipeItemId() == recipeItemId)
			{
				gear = candidate;
			}
		}
		if ((shot == null) && (gear == null))
		{
			return new RecipePlan("the simulated crafters only use shot recipes and wearable gear recipes of D grade or better; this one has no place in their model (a live bot can learn it)", null, null, null);
		}
		if (((shot != null) && ((shotBits & ShotCrafting.bit(shot)) != 0)) || ((gear != null) && gearKnown.contains(recipeItemId)))
		{
			return new RecipePlan("it already knows that recipe", null, null, null);
		}
		String note = null;
		if (!force)
		{
			if (trade == null)
			{
				return new RecipePlan("this bot is not a crafter (Artisan, Warsmith or Maestro), or crafting is off (MerchantCrafting); show everything stores it anyway", null, null, null);
			}
			if ((shot != null) && !trade.shots())
			{
				return new RecipePlan("this crafter makes gear only, so it would never use a shot recipe (show everything lifts this)", null, null, null);
			}
			if ((gear != null) && !trade.gear())
			{
				return new RecipePlan("this crafter makes shots only, so it would never use a gear recipe (show everything lifts this)", null, null, null);
			}
			if ((shot != null) && (level < shot.minLevel()))
			{
				return new RecipePlan("it must be level " + shot.minLevel() + " to learn this shot recipe (show everything lifts this)", null, null, null);
			}
			if (gear != null)
			{
				if (GearCrafting.craftLevelFor(level) < gear.craftLevel())
				{
					return new RecipePlan("its Create Item level is " + GearCrafting.craftLevelFor(level) + "; this recipe needs " + gear.craftLevel() + " (show everything lifts this)", null, null, null);
				}
				if (gear.grade() > LivingSupplies.gradeFor(level))
				{
					return new RecipePlan("this recipe makes " + LivingGear.gradeName(gear.grade()) + " grade gear, above what a level " + level + " crafter makes (show everything lifts this)", null, null, null);
				}
			}
		}
		else if ((trade == null) || ((shot != null) && !trade.shots()) || ((gear != null) && !trade.gear()) || ((shot != null) && (level < shot.minLevel())) || ((gear != null) && ((GearCrafting.craftLevelFor(level) < gear.craftLevel()) || (gear.grade() > LivingSupplies.gradeFor(level)))))
		{
			note = "stored, but it will not use it until its level and trade allow";
		}
		return new RecipePlan(null, shot, gear, note);
	}

	/**
	 * The checks the stock recipe item makes when a character uses it (handlers.items.Recipes), as text, so the GM sees the
	 * reason before the item is made. The real handler still runs on the character and decides.
	 * @param known whether the character already has the recipe
	 * @param dwarven whether it is a dwarven recipe
	 * @param skillLevel its Create Item (dwarven) or Create Common Item skill level, 0 without the skill
	 * @param recipeLevel the recipe's level
	 * @param bookSize the recipes in that book
	 * @param bookLimit the book's limit
	 * @param crafting whether crafting is enabled on the server
	 * @return null when it can learn it, else why not
	 */
	public static String hotRecipeRefusal(boolean known, boolean dwarven, int skillLevel, int recipeLevel, int bookSize, int bookLimit, boolean crafting)
	{
		if (!crafting)
		{
			return "crafting is disabled on this server";
		}
		if (known)
		{
			return "that recipe is already registered";
		}
		if (skillLevel < 1)
		{
			return "it has no " + (dwarven ? "Create Item (dwarven)" : "Create Common Item") + " skill";
		}
		if (recipeLevel > skillLevel)
		{
			return "its " + (dwarven ? "Create Item" : "Create Common Item") + " level is " + skillLevel + "; the recipe needs " + recipeLevel;
		}
		if (bookSize >= bookLimit)
		{
			return "its " + (dwarven ? "dwarven" : "common") + " recipe book is full (" + bookLimit + ")";
		}
		return null;
	}
}
