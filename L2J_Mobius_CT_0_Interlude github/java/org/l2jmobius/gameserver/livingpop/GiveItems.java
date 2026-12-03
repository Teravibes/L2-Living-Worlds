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
	/** The answers the results file keeps: two files' worth, so a full file's answers never push each other out before the monitor reads them. */
	public static final int RESULTS_KEPT = 2 * MAX_PER_FILE;
	/** The most bots the snapshot describes for the picker at once (the ones the monitor asked about most recently). */
	public static final int MAX_DESCRIBED = 20;
	/** How long the snapshot keeps describing a bot after the monitor last asked about it or gave it something (real time). */
	public static final long DESCRIBE_MS = 15L * 60_000L;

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
		/** Anything else, into the bot's bag (a simulated bot's BotItems). */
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
	 * @param enchant the enchant level of the gift (0 for none; only gear given to a slot or a live bot's bag)
	 */
	public record Request(String id, long botId, String botName, Kind kind, LivingGear.Slot slot, int itemId, long count, boolean force, int enchant)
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
	 * {"id":"g1","bot":123,"name":"Ann","kind":"EQUIP","slot":"WEAPON","item":6370,"count":1,"force":false,"enchant":0}.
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
		final Long enchant = (map.get("enchant") == null) ? Long.valueOf(0L) : whole(map.get("enchant"));
		if ((enchant == null) || (enchant < 0L) || (enchant > Integer.MAX_VALUE))
		{
			return new Parsed(null, id, "enchant must be a whole number, 0 or more");
		}
		if ((enchant > 0L) && (kind != Kind.EQUIP) && (kind != Kind.BAG))
		{
			return new Parsed(null, id, "only gear can be enchanted (a weapon, armor piece, shield or jewelry given to a slot or a live bot's bag)");
		}
		if ((enchant > 0L) && (count != 1L))
		{
			return new Parsed(null, id, "an enchanted gift is one item at a time");
		}
		return new Parsed(new Request(id, bot, name, kind, slot, (kind == Kind.ADENA) ? 0 : item.intValue(), count, Boolean.TRUE.equals(map.get("force")), enchant.intValue()), id, null);
	}

	/**
	 * @param enchant the enchant the GM asked for
	 * @param max the server's highest enchant for a gift (LivingGiveItems.maxEnchant)
	 * @param enchantable whether the game says the item can be enchanted (a weapon, armor or jewelry piece off the enchant blacklist)
	 * @param name the item's name
	 * @return null when the enchant is fine (0 always is), else why not
	 */
	public static String enchantRefusal(int enchant, int max, boolean enchantable, String name)
	{
		if (enchant <= 0)
		{
			return null;
		}
		if (!enchantable)
		{
			return name + " cannot be enchanted";
		}
		return (enchant > max) ? ("the highest enchant this server allows is +" + max) : null;
	}

	/**
	 * A simulated bot keeps one enchant per item id (ColdBot), so an enchanted gift of an item it also wears in a slot the gift does not
	 * replace (the other earring or ring) would change that copy's enchant too.
	 * @param equip the accepted {@link #equipCold} for the gift
	 * @param itemId the gift
	 * @param enchant the gift's enchant
	 * @param current the enchant the bot's record holds for that item id now
	 * @param bot the bot's name
	 * @param name the item's name
	 * @return null when fine, else why not (nothing has changed yet)
	 */
	public static String otherCopyRefusal(Equip equip, int itemId, int enchant, int current, String bot, String name)
	{
		final long worn = equip.after().values().stream().filter(id -> id == itemId).count();
		if ((enchant <= 0) || (worn < 2L) || (current == enchant))
		{
			return null;
		}
		return bot + " already wears another " + name + " (+" + current + "); a simulated bot keeps one enchant per item, so give it at +" + current + " or replace that one";
	}

	/** @return the item's name with its enchant in front when it has one: "+6 Sword of Valhalla" */
	public static String enchanted(int enchant, String name)
	{
		return (enchant > 0) ? ("+" + enchant + " " + name) : name;
	}

	private static Long whole(Object value)
	{
		return (value instanceof Long number) ? number : null;
	}

	/**
	 * @param count how many a request gives
	 * @param stackable whether the item stacks
	 * @param multiple whether the server makes one item per unit of an unstackable item (GeneralConfig.MULTIPLE_ITEM_DROP; off: one item, whatever the count)
	 * @param held how many of a stackable item the character holds already
	 * @return null when the count is fine for the item, else why not
	 */
	public static String bagCount(long count, boolean stackable, boolean multiple, long held)
	{
		if (!stackable && (count > MAX_UNSTACKED))
		{
			return "at most " + MAX_UNSTACKED + " of an item that does not stack";
		}
		if (!stackable && !multiple && (count > 1L))
		{
			return "this server makes one item per give for items that do not stack (MultipleItemDrop is off); give 1 at a time";
		}
		if (stackable && ((held + count) > Integer.MAX_VALUE))
		{
			return "it holds " + held + " already; a stack holds at most " + Integer.MAX_VALUE;
		}
		return null;
	}

	/**
	 * How many of a supply a simulated bot's row takes: a live character holds it as one stack of at most {@link Integer#MAX_VALUE}
	 * (the handoff clamps there), so the row never holds more.
	 * @param held how many it holds
	 * @param count how many the GM gives
	 * @return how many go in (0 when the stack is full)
	 */
	public static long stackRoom(long held, long count)
	{
		return Math.max(0L, Math.min(Math.max(0L, count), Integer.MAX_VALUE - Math.max(0L, held)));
	}

	/**
	 * What the Bag slot never takes, by the same rules as the equip path: a cursed weapon never (only the game's own cursed weapon events
	 * hand one out, show everything or not); a hero weapon only for a hero, and then only with show everything.
	 * @param name the item's name
	 * @param cursed whether it is a cursed weapon
	 * @param heroWeapon whether it is a hero weapon
	 * @param hero whether the bot is a hero
	 * @param force show everything
	 * @return null when the bag may take it, else why not
	 */
	public static String bagRefusal(String name, boolean cursed, boolean heroWeapon, boolean hero, boolean force)
	{
		if (cursed)
		{
			return name + " is a cursed weapon; it only comes through the game's own cursed weapon events (show everything does not lift this)";
		}
		if (heroWeapon && !hero)
		{
			return name + " is a hero weapon and only a hero holds one (show everything does not lift this)";
		}
		if (heroWeapon && !force)
		{
			return name + " is a hero weapon; a bot takes one at the Monument of Heroes when it is a hero (show everything lifts this)";
		}
		return null;
	}

	/**
	 * Books an adena gift a live character took: the row's purse is raised by the same amount (caller holds the bot's monitor, as the
	 * captures do), so neither the purse refresh, the clan tithe nor the live play booking at the next capture sees it as a surplus;
	 * it is booked once, as ADMIN_GRANTS. The row is raised first, so a failing ledger never leaves the gift unseen.
	 * @param bot the bot
	 * @param added the adena the character took
	 * @param ledger the ledger
	 * @param now the time
	 */
	public static void hotAdena(ColdBot bot, long added, EconomyLedger ledger, long now)
	{
		bot.setAdena(bot.getAdena() + added);
		ledger.money(EconomyLedger.Flow.ADMIN_GRANTS, bot.getLevel(), bot.getTown(), added, now);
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

	/**
	 * The bots the snapshot describes for the picker: those the monitor asked about (its "describe" list) or gave something, for
	 * {@link #DESCRIBE_MS} after the last time, at most {@link #MAX_DESCRIBED} (the oldest ask goes first). Real time: it follows the GM at the
	 * monitor, not the bots. Thread safe.
	 */
	public static final class Described
	{
		private final Map<Long, Long> _until = new java.util.HashMap<>();

		/**
		 * @param botId a bot the monitor asked about
		 * @param now the wall clock
		 */
		public synchronized void ask(long botId, long now)
		{
			_until.values().removeIf(until -> until <= now);
			_until.put(botId, now + DESCRIBE_MS);
			while (_until.size() > MAX_DESCRIBED)
			{
				Long oldest = null;
				for (Map.Entry<Long, Long> entry : _until.entrySet())
				{
					if ((oldest == null) || (entry.getValue() < _until.get(oldest)))
					{
						oldest = entry.getKey();
					}
				}
				_until.remove(oldest);
			}
		}

		/**
		 * @param botId a bot
		 * @param now the wall clock
		 * @return whether the snapshot describes it now
		 */
		public synchronized boolean wanted(long botId, long now)
		{
			final Long until = _until.get(botId);
			return (until != null) && (now < until);
		}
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
	 * @param facts what the server's data says about the piece and the bot (render safety, cursed weapons)
	 * @return the result
	 */
	public static Equip equipCold(LivingGear.Piece piece, LivingGear.Slot slot, LivingGear.Fit fit, int level, boolean force, Map<LivingGear.Slot, Integer> worn, LivingGear.Items items, Facts facts)
	{
		if (piece == null)
		{
			return new Equip("that item is not gear a bot wears", worn, List.of());
		}
		if (piece.kind() != slot.kind())
		{
			return new Equip(piece.name() + " is a " + piece.kind().name().toLowerCase() + ", not a " + slot.label() + " slot item", worn, List.of());
		}
		if (facts.cursed())
		{
			return new Equip(piece.name() + " is a cursed weapon; it only comes through the game's own cursed weapon events", worn, List.of());
		}
		if (!facts.wearable())
		{
			return new Equip(piece.name() + " is not gear the bots wear (it does not show right on every race, or players never get it); show everything does not lift this", worn, List.of());
		}
		if ((piece.kind() == LivingGear.Kind.WEAPON) && facts.bearsCursed())
		{
			return new Equip("it bears a cursed weapon, which stays in its hands until the weapon's time ends", worn, List.of());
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
			if (ColdHeroes.isWeapon(piece.itemId()))
			{
				return new Equip(piece.name() + " is a hero weapon; a bot takes one at the Monument of Heroes when it is a hero (show everything lifts this)", worn, List.of());
			}
			if ((slot == LivingGear.Slot.WEAPON) && ColdHeroes.isWeapon(worn.get(LivingGear.Slot.WEAPON)))
			{
				return new Equip("it is a hero and keeps its hero weapon until its period ends (show everything lifts this)", worn, List.of());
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
		final LivingGear.Slot partner = partnerOf(slot);
		final LivingGear.Slot target = ((partner != null) && worn.containsKey(slot) && !worn.containsKey(partner)) ? partner : slot; // as the game does: a second earring or ring goes on the free side, the worn one stays
		final Integer old = after.put(target, piece.itemId());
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

	/**
	 * Puts a given piece on a simulated bot's row: what it replaces goes to the bot's bag and keeps its enchant and augmentation there
	 * (BotSpares, by ColdBot.setGear), as the bots' own swaps do. Nothing is destroyed. The bag first, or the spare is dropped. It is
	 * plain gear: the bot's own gear rules may swap it later, as any piece it wears.
	 * @param bot the bot (the caller holds its lock)
	 * @param equip an accepted {@link #equipCold}
	 * @param shop the gear data (the gear tier follows the weapon)
	 * @param itemId the given piece
	 * @param enchant its enchant level (0 for none)
	 */
	public static void wearCold(ColdBot bot, Equip equip, ColdLife.GearShop shop, int itemId, int enchant)
	{
		for (int replaced : equip.replaced())
		{
			bot.getItems().takeIn(replaced, 1L);
		}
		if (enchant > 0)
		{
			if (equip.replaced().contains(itemId))
			{
				bot.getSpares().add(new BotSpares.Spare(itemId, bot.getEnchant(itemId), 0)); // the same item worn before: that copy keeps its own enchant in the bag
			}
			bot.setEnchant(itemId, enchant); // the bots' own Enchanting record; set before the swap, so the new piece takes no spare's enchant (ColdBot.moveSpares)
		}
		ColdLife.setGear(bot, equip.after(), shop);
	}

	/**
	 * What a simulated bot's gift is, by its slot and item: a potion, shot, arrow or Scroll of Escape given through the Bag slot goes to
	 * its supply counts exactly as the supply slots do (owner's call, Nov 17), not into its bag.
	 * @param kind the slot's kind
	 * @param itemId the item
	 * @return the kind to apply it as
	 */
	public static Kind coldKind(Kind kind, int itemId)
	{
		return ((kind == Kind.BAG) && (supplyOf(itemId) != Supply.NONE)) ? Kind.SUPPLY : kind;
	}

	/**
	 * Adds a supply to a simulated bot's counts, up to one stack ({@link #stackRoom}). A shot or arrow item other than the one it holds
	 * replaces it (the caller's {@link #coldSupply} allowed that).
	 * @param bot the bot (the caller holds its lock)
	 * @param id the item
	 * @param kind its supply kind
	 * @param count how many the GM gives
	 * @return how many went in (0 when its stack is full)
	 */
	public static long supplyCold(ColdBot bot, int id, Supply kind, long count)
	{
		final long held = switch (kind)
		{
			case POTION -> bot.getPotionCount(id);
			case ESCAPE -> bot.getEscapes();
			case SHOT -> (bot.getShotItem() == id) ? bot.getSoulshots() : 0L; // another shot item is only here when it held none, or the GM chose to replace it
			default -> (bot.getArrowItem() == id) ? bot.getArrows() : 0L;
		};
		final long room = stackRoom(held, count); // a live character holds one stack of it, so the row never holds more
		if (room <= 0L)
		{
			return 0L;
		}
		switch (kind)
		{
			case POTION -> bot.addPotions(id, room);
			case ESCAPE -> bot.setEscapes(held + room);
			case SHOT ->
			{
				bot.setShotItem(id);
				bot.setSoulshots(held + room);
			}
			default -> bot.setArrows(id, held + room);
		}
		return room;
	}

	/**
	 * The Bag slot for a simulated bot: the item goes into its bag (BotItems) the way its live character's pick-ups go in (takeIn: never
	 * refused for room, its next town visit sorts the bag): a plain bag item it sells or uses as usual. Gear is weighed at once by the
	 * bot's own look at its bag, the one its town visits run (ColdLife wearSaved: it goes on when it beats what it wears). A stackable
	 * item stops at one stack ({@link #stackRoom}), as its live character holds it.
	 * @param bot the bot (the caller holds its lock)
	 * @param itemId the item
	 * @param count how many the GM gives
	 * @param stackable whether the item stacks
	 * @param gear whether it is gear the bots wear (GearCatalog.piece)
	 * @param context the bots' model for the gear check (null when travel is off: no gear check, as no town visit makes one)
	 * @param events gets the gear check's "Put on ..." lines
	 * @param enchant the enchant of a gear gift (one item): it is kept as the copy's spare (BotSpares), so the bot's own wear takes it at that level
	 * @return how many went in (0 when its stack is full)
	 */
	public static long bagCold(ColdBot bot, int itemId, long count, boolean stackable, boolean gear, ColdLife.Context context, List<DecisionLog.Event> events, int enchant)
	{
		final long room = stackable ? stackRoom(bot.getItems().held(itemId), count) : count;
		if (room > 0L)
		{
			bot.getItems().takeIn(itemId, room);
			if (enchant > 0)
			{
				bot.getSpares().add(new BotSpares.Spare(itemId, enchant, 0)); // after the copy is held (a spare stands for one held copy)
			}
			if (gear && (context != null))
			{
				ColdLife.wearSaved(bot, context, events);
			}
		}
		return room;
	}

	/**
	 * What the server's data says about a piece and the bot, beyond its class and level. Neither show everything nor the bot's class lifts these.
	 * @param wearable whether the piece is gear the bots wear (GearCatalog.wearable: player gear that shows right on every race)
	 * @param cursed whether the piece is a cursed weapon
	 * @param bearsCursed whether the bot bears a cursed weapon (its hands are taken)
	 */
	public record Facts(boolean wearable, boolean cursed, boolean bearsCursed)
	{
		/** Plain player gear on a bot without a cursed weapon. */
		public static final Facts PLAIN = new Facts(true, false, false);
	}

	/** @return the other slot of an earring or ring pair, else null */
	static LivingGear.Slot partnerOf(LivingGear.Slot slot)
	{
		return switch (slot)
		{
			case EAR1 -> LivingGear.Slot.EAR2;
			case EAR2 -> LivingGear.Slot.EAR1;
			case RING1 -> LivingGear.Slot.RING2;
			case RING2 -> LivingGear.Slot.RING1;
			default -> null;
		};
	}

	/** The slot the legal lists test a kind in: the first slot of that kind (the two earring and ring slots follow the same rules). */
	static LivingGear.Slot slotOf(LivingGear.Kind kind)
	{
		for (LivingGear.Slot slot : LivingGear.Slot.values())
		{
			if (slot.kind() == kind)
			{
				return slot;
			}
		}
		return null;
	}

	/**
	 * The gear the picker lists by default for a bot: every piece {@link #equipCold} takes without show everything, per kind. The server's
	 * verdict, so the picker keeps no rules of its own.
	 * @param pieces every gear piece the server knows
	 * @param fit what the bot wears (ColdLife.fitOf)
	 * @param level its level
	 * @param worn what it wears
	 * @param items item facts
	 * @param facts the server's facts for a piece
	 * @return item ids per kind, ascending
	 */
	public static Map<LivingGear.Kind, List<Integer>> legalGear(Iterable<LivingGear.Piece> pieces, LivingGear.Fit fit, int level, Map<LivingGear.Slot, Integer> worn, LivingGear.Items items, java.util.function.Function<LivingGear.Piece, Facts> facts)
	{
		final Map<LivingGear.Kind, List<Integer>> legal = new EnumMap<>(LivingGear.Kind.class);
		for (LivingGear.Kind kind : LivingGear.Kind.values())
		{
			legal.put(kind, new ArrayList<>());
		}
		for (LivingGear.Piece piece : pieces)
		{
			if (equipCold(piece, slotOf(piece.kind()), fit, level, false, worn, items, facts.apply(piece)).refusal() == null)
			{
				legal.get(piece.kind()).add(piece.itemId());
			}
		}
		legal.values().forEach(ids -> ids.sort(null));
		return legal;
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
				return new SupplyPlan("it is not a supply; use the Bag slot", kind, false);
			}
		}
	}

	/**
	 * The supplies the picker lists by default for a simulated bot: those {@link #coldSupply} takes without show everything.
	 * @return item ids
	 */
	public static List<Integer> legalColdSupplies(int classId, int level, int shotItem, long shots, int arrowItem, long arrows, int weaponGrade, boolean bow)
	{
		final List<Integer> ids = new ArrayList<>();
		for (int id : legalSupplies(classId, level, weaponGrade, bow))
		{
			if (coldSupply(id, classId, level, false, shotItem, shots, arrowItem, arrows, weaponGrade, bow).refusal() == null)
			{
				ids.add(id);
			}
		}
		return ids;
	}

	// ----- recipes -----

	/**
	 * The recipe items the picker lists by default for a simulated bot: the cold crafters' recipes {@link #coldRecipe} takes without show
	 * everything.
	 * @return recipe item ids, ascending
	 */
	public static List<Integer> legalColdRecipes(List<GearCrafting.Recipe> gearList, int level, Crafters.Trade trade, int shotBits, Set<Integer> gearKnown)
	{
		final java.util.TreeSet<Integer> ids = new java.util.TreeSet<>();
		for (ShotCrafting.Recipe recipe : ShotCrafting.RECIPES)
		{
			ids.add(recipe.recipeItemId());
		}
		for (GearCrafting.Recipe recipe : gearList)
		{
			ids.add(recipe.recipeItemId());
		}
		ids.removeIf(id -> coldRecipe(id, gearList, level, trade, shotBits, gearKnown, false).refusal() != null);
		return new ArrayList<>(ids);
	}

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
