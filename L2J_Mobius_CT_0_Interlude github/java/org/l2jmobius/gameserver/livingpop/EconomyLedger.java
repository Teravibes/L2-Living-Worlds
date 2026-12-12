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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.IntFunction;
import java.util.function.IntToLongFunction;
import java.util.function.ToLongBiFunction;

/**
 * Where the living bots' adena comes from and goes, and what moves through the town markets, for the monitor's Market view.
 * Every change to a bot's purse is recorded with its kind ({@link Flow}), the bot's level band and its town; every item
 * that enters or leaves a town's stock, or goes to an NPC vendor, is recorded with its kind ({@link Move}). Records land in
 * five minute buckets kept for a day, so the view reads the last hour and the last 24 hours. It only counts: nothing in
 * the simulation reads it back. Pure (no game types), so the standalone test lane covers it. Saved as text
 * ({@link #encode}) with the market file and read back at start.
 * <p>
 * Two more counters set the baseline of the shop economy work (FPC-536): adena that left the bot economy with nobody
 * on the other side ({@link Vanish}), and an hourly trend of what the bots hold and how many wear gear below their
 * level's grade ({@link #trend}), kept for a week.
 */
public final class EconomyLedger
{
	/** How a bot's adena changed. External flows cross the edge of the bot economy; the others move adena between bots. */
	public enum Flow
	{
		ADENA_DROPS(true, true, "Adena drops"),
		ADENA_BOOST(true, true, "Bot adena boost (module.ini BotAdenaBoost)"),
		LOOT_SALES(true, true, "Loot sold to NPC vendors"),
		TRADER_SALES(true, true, "Loot sold to town traders"),
		STORE_SALES(true, true, "Town stock sold to players"),
		STOCK_CLEARED(true, true, "Unsold stock cleared"),
		VENDOR_SALES(true, true, "Gear, shots and spares sold to NPC vendors"),
		RAID_ADENA(true, true, "Raid adena"),
		QUEST_REWARDS(true, true, "Quest rewards"),
		REFUNDS(true, false, "Refunds and returned advances"),
		BOT_TRADE_IN(true, false, "Paid by other bots"),
		ORDER_REFUNDS(true, false, "Buy order adena given back"),
		LIVE_PLAY_IN(true, true, "Net gain while live"),
		LOTTERY_PRIZES(true, true, "Lottery prizes"),
		RACE_PAYOUTS(true, true, "Monster Race payouts"),
		ADMIN_GRANTS(true, true, "Given by admin tools (gifts, starting levels)"),
		SUPPLIES(false, true, "Grocer supplies"),
		LOTTERY_TICKETS(false, true, "Lottery tickets"),
		RACE_BETS(false, true, "Monster Race bets"),
		SHOP_SHOTS(false, false, "Shots from the Merchant's shops"),
		SHOT_STALLS(false, true, "Shots from the shot stalls when the crafters ran short"),
		GEAR(false, true, "Gear"),
		TELEPORTS(false, true, "Teleports"),
		SIGNS_FEES(false, true, "Seven Signs: the Dawn joining fee"),
		SKILLS(false, true, "Skills and spellbooks"),
		ENTRY_ITEMS(false, true, "Grand boss entry items"),
		HENNAS(false, true, "Symbols (hennas) at the Symbol Maker"),
		RECIPES(false, false, "Recipes from town stock"),
		CRAFT_MATERIALS(false, true, "Crafting materials from NPC shops"),
		BOT_TRADE_OUT(false, false, "Paid to other bots"),
		BUY_ORDERS(false, false, "Adena held for buy orders"),
		ADVANCES_RETURNED(false, false, "Advances paid back"),
		LIVE_PLAY_OUT(false, true, "Net spend while live");

		private final boolean _income;
		private final boolean _external;
		private final String _label;

		Flow(boolean income, boolean external, String label)
		{
			_income = income;
			_external = external;
			_label = label;
		}

		public boolean income()
		{
			return _income;
		}

		public boolean external()
		{
			return _external;
		}

		public String label()
		{
			return _label;
		}
	}

	/** How items moved through a town's stock, or out of the bots to an NPC vendor. */
	public enum Move
	{
		HUNTED(true, "Hunters' loot into stock"),
		SOLD_TO_TRADER(true, "Bought by town traders"),
		RAID_LOOT(true, "Raid loot into stock"),
		FISHED(true, "Fishers' catch into stock"),
		CRAFTED(true, "Crafted and put on sale"),
		SOLD_TO_ORDERS(true, "Sold into bots' buy orders"),
		REFINED(true, "Refined by crafters (Coke, Steel, Leather and the like)"),
		BOUGHT_BACK(true, "Old shots bought back"),
		RETURNED(true, "Materials returned to stock"),
		FROM_TOWNS(true, "Surplus received from other towns"),
		SOLD_TO_PLAYER(false, "Sold to players"),
		SOLD_TO_BOT(false, "Bought by bots"),
		CLEARED(false, "Cleared from stock"),
		SENT_TO_HUB(false, "Surplus sent to Giran"),
		VENDORED(false, "Sold to NPC vendors"),
		CRYSTALLIZED(false, "Gear crystallized by crafters"),
		CRYSTALS_MADE(true, "Crystals made by crafters"),
		CRYSTALS_USED(false, "Crystals used in crafts"),
		REFINE_USED(false, "Raw materials refined by crafters"),
		QUEST_ITEMS(true, "Quest items given to bots"),
		ADMIN_ITEMS(true, "Items given by admin tools (gifts, starting levels)"),
		BLACKSMITH_USED(false, "Taken by blacksmiths"),
		WYVERN_RIDES(false, "Crystals paid for wyvern rides"),
		WYVERN_REFUNDS(true, "Wyvern ride crystals given back when the bot went hot mid-flight"),
		ANCIENT_ADENA_IN(true, "Ancient Adena from seal stones traded at the priests (value at its price)"),
		// Both are booked at the place "Mammon", one per exchange, at the value of the Ancient Adena paid. UNSEALED is keyed by the sealed piece
		// given in; MAMMON_DUAL by the dual made (its two swords may differ). The dual's adena fee is in the GEAR flow of its town.
		UNSEALED(false, "Sealed gear unsealed at Mammon's Blacksmith (value of the Ancient Adena paid)"),
		MAMMON_DUAL(false, "Dual swords made by Mammon's Blacksmith (value of the Ancient Adena paid)"),
		// FPC-638: a recipe a crafter found while hunting and learned instead of selling (no adena).
		RECIPES_LEARNED(false, "Recipes crafters found and learned");

		private final boolean _in;
		private final String _label;

		Move(boolean in, String label)
		{
			_in = in;
			_label = label;
		}

		public boolean in()
		{
			return _in;
		}

		public String label()
		{
			return _label;
		}
	}

	/**
	 * Adena a bot paid that nobody received: the price left the bot economy although the item came from a seller, not
	 * an NPC shop. These are the payments the shop economy work replaces with trades between bots. The same adena is
	 * also in the buyer's own flow (GEAR), so this is a breakdown of it, never added to the totals a second time.
	 */
	public enum Vanish
	{
		TRADER_STOCK(true, "Town trader stock bought by bots (the trader keeps the money)"),
		GEAR_TRADE(true, "Gear bought as if from another player (no seller)"),
		// Not vanished: what hunters' own loot brought them, by who bought it (FPC-539). Kept here so it shares the counting.
		HUNTER_TO_BOT(false, "Hunters' listings bought by bots"),
		HUNTER_TO_PLAYER(false, "Hunters' listings bought by players"),
		HUNTER_TO_TRADER(false, "Hunters' listings the trader took after waiting"),
		HUNTER_TO_ORDER(false, "Hunters' loot sold into buy orders"),
		PLAYER_TO_ORDER(false, "Players' goods sold into buy orders at the bot stalls (paid from the held adena)"),
		// FPC-540: gear bots bought from other bots (their listings and the trader's stock, crafted pieces, gear wish orders), to set beside GEAR_TRADE.
		GEAR_FROM_BOTS(false, "Gear bought from other bots and town stock (listings, crafts, gear orders)");

		private final boolean _vanish;
		private final String _label;

		Vanish(boolean vanish, String label)
		{
			_vanish = vanish;
			_label = label;
		}

		/** @return true for adena nobody received, false for a breakdown of what hunters were paid */
		public boolean vanish()
		{
			return _vanish;
		}

		public String label()
		{
			return _label;
		}
	}

	/** Item id used for loot sold to a vendor as one lump of value, with no item identity. */
	public static final int MIXED_LOOT = 0;

	/** The level bands the view splits by: the grade a bot of that level wears. */
	public static final int[] BAND_STARTS = { 1, 20, 40, 52, 61, 76 };
	private static final String[] BAND_NAMES = { "1-19 (no grade)", "20-39 (D)", "40-51 (C)", "52-60 (B)", "61-75 (A)", "76+ (S)" };

	private static final long BUCKET_MS = 5L * 60_000L;
	private static final long HOUR_MS = 3_600_000L;
	private static final int MINUTE_BUCKETS = 12; // the last hour, in five minute buckets
	private static final int HOUR_BUCKETS = 24; // older counts are rolled into hourly buckets, a day of them
	private static final long DAY_MS = 24L * HOUR_MS;
	private static final int TOP_ITEMS = 40;
	private static final String NO_TOWN = "";
	private static final int TREND_HOURS = 7 * 24; // the trend keeps a week of hourly points

	/**
	 * One hour of the trend: the bots, their adena together, and how many wear a weapon or chest piece below their level's grade;
	 * since FPC-542 also the bots and their adena in each level band ({@link #BAND_STARTS}), so the health readout can tell whether
	 * bots of the same levels grow richer hour by hour. Points saved before carry no bands (empty arrays).
	 */
	public record Point(long at, int bots, long adena, int weaponBehind, int armorBehind, int[] bandBots, long[] bandAdena)
	{
		public Point(long at, int bots, long adena, int weaponBehind, int armorBehind)
		{
			this(at, bots, adena, weaponBehind, armorBehind, new int[0], new long[0]);
		}
	}

	private static final EconomyLedger GLOBAL = new EconomyLedger();

	private record MoneyKey(Flow flow, String town, int band)
	{
	}

	private record MoveKey(Move move, String town, int itemId)
	{
	}

	private record VanishKey(Vanish kind, String town)
	{
	}

	private static final class Bucket
	{
		final Map<MoneyKey, long[]> money = new HashMap<>(); // {adena, records}
		final Map<MoveKey, long[]> moves = new HashMap<>(); // {count, adena}
		final Map<VanishKey, long[]> vanished = new HashMap<>(); // {adena, records}
	}

	private final TreeMap<Long, Bucket> _buckets = new TreeMap<>(); // five minute index -> counts of the last hour
	private final TreeMap<Long, Bucket> _hours = new TreeMap<>(); // hour index -> counts older than the last hour; replaced, never changed, so the render reads them unlocked
	private long _latest = Long.MIN_VALUE; // the newest five minute index recorded
	private final Map<String, Map<Integer, Long>> _waitingSince = new HashMap<>(); // town -> item -> when the stock of it was last seen empty
	private final Map<Long, Long> _hotAdjust = new HashMap<>(); // bot id -> adena recorded on its live character since it went live
	private final TreeMap<Long, Point> _trend = new TreeMap<>(); // hour index -> the last point taken in that hour
	private long _since = Long.MAX_VALUE;

	/** @return the ledger the server records into */
	public static EconomyLedger get()
	{
		return GLOBAL;
	}

	/** @return how long one five minute bucket is: a span's sums ({@link #money(String, long, long)}) run from the start of the bucket after the one the span reaches back into, to now */
	public static long bucketMs()
	{
		return BUCKET_MS;
	}

	/** @return the band index of a level */
	public static int band(int level)
	{
		int index = 0;
		for (int i = 0; i < BAND_STARTS.length; i++)
		{
			if (level >= BAND_STARTS[i])
			{
				index = i;
			}
		}
		return index;
	}

	/** @return the band's name, as the view shows it */
	public static String bandName(int band)
	{
		return BAND_NAMES[Math.max(0, Math.min(BAND_NAMES.length - 1, band))];
	}

	/**
	 * Records a change to a bot's purse.
	 * @param flow what kind of change
	 * @param level the bot's level
	 * @param town the town it happened in, or null when it happened in the field or the bot has none
	 * @param adena how much, always positive (the flow says which way); zero and less are ignored
	 * @param now the time
	 */
	public synchronized void money(Flow flow, int level, String town, long adena, long now)
	{
		if ((flow == null) || (adena <= 0L))
		{
			return;
		}
		final long[] cell = bucket(now).money.computeIfAbsent(new MoneyKey(flow, (town == null) ? NO_TOWN : town, band(level)), k -> new long[2]);
		cell[0] = Math.min(Long.MAX_VALUE / 4, cell[0] + adena);
		cell[1]++;
	}

	/** {@link #money(Flow, int, String, long, long)} for a bot, at its own town and the current time; a null bot is ignored. */
	public void money(Flow flow, ColdBot bot, String town, long adena)
	{
		if (bot != null)
		{
			money(flow, bot.getLevel(), (town != null) ? town : bot.getTown(), adena, LivingClock.now());
		}
	}

	/**
	 * Records items moving in or out of a town's stock, or to an NPC vendor.
	 * @param move what kind of move
	 * @param town the town, or null when it is not known
	 * @param itemId the item, or {@link #MIXED_LOOT}
	 * @param count how many (0 for a lump of mixed loot)
	 * @param adena what changed hands for them, or 0
	 * @param now the time
	 */
	public synchronized void move(Move move, String town, int itemId, long count, long adena, long now)
	{
		if ((move == null) || ((count <= 0L) && (adena <= 0L)))
		{
			return;
		}
		final long[] cell = bucket(now).moves.computeIfAbsent(new MoveKey(move, (town == null) ? NO_TOWN : town, itemId), k -> new long[2]);
		cell[0] = Math.min(Long.MAX_VALUE / 4, cell[0] + Math.max(0L, count));
		cell[1] = Math.min(Long.MAX_VALUE / 4, cell[1] + Math.max(0L, adena));
	}

	/** {@link #move(Move, String, int, long, long, long)} at the current time. */
	public void move(Move move, String town, int itemId, long count, long adena)
	{
		move(move, town, itemId, count, adena, LivingClock.now());
	}

	/**
	 * Records adena a bot paid that nobody received (see {@link Vanish}).
	 * @param kind which payment
	 * @param town the town, or null when it is not known
	 * @param adena how much; zero and less are ignored
	 * @param now the time
	 */
	public synchronized void vanished(Vanish kind, String town, long adena, long now)
	{
		if ((kind == null) || (adena <= 0L))
		{
			return;
		}
		final long[] cell = bucket(now).vanished.computeIfAbsent(new VanishKey(kind, (town == null) ? NO_TOWN : town), k -> new long[2]);
		cell[0] = Math.min(Long.MAX_VALUE / 4, cell[0] + adena);
		cell[1]++;
	}

	/** {@link #vanished(Vanish, String, long, long)} at the current time. */
	public void vanished(Vanish kind, String town, long adena)
	{
		vanished(kind, town, adena, LivingClock.now());
	}

	/**
	 * Adena per {@link Vanish} kind over the last span.
	 * @param town a town, or null for the whole server
	 * @param spanMs how far back
	 * @param now the time
	 * @return kind to adena
	 */
	public synchronized Map<Vanish, Long> vanished(String town, long spanMs, long now)
	{
		final Map<Vanish, Long> totals = new EnumMap<>(Vanish.class);
		for (Bucket bucket : window(spanMs, now))
		{
			bucket.vanished.forEach((key, cell) ->
			{
				if ((town == null) || town.equals(key.town()))
				{
					totals.merge(key.kind(), cell[0], Long::sum);
				}
			});
		}
		return totals;
	}

	/**
	 * Takes the trend's point for the current hour: a later call in the same hour replaces it, so each hour keeps its last
	 * look. Points older than a week are dropped.
	 * @param bots how many bots there are
	 * @param adena their adena together
	 * @param weaponBehind how many wear a weapon below their level's grade (or none where their grade wants one)
	 * @param armorBehind how many wear a chest piece below their level's grade (or none)
	 * @param now the time
	 */
	public synchronized void trend(int bots, long adena, int weaponBehind, int armorBehind, long now)
	{
		trend(bots, adena, weaponBehind, armorBehind, Map.of(), now);
	}

	/**
	 * {@link #trend(int, long, int, int, long)} with the bots and adena of each level band (FPC-542).
	 * @param bands band index to the bots of that band and their adena
	 */
	public synchronized void trend(int bots, long adena, int weaponBehind, int armorBehind, Map<Integer, Holding> bands, long now)
	{
		final long hour = Math.floorDiv(now, HOUR_MS);
		final int[] bandBots = new int[bands.isEmpty() ? 0 : BAND_STARTS.length];
		final long[] bandAdena = new long[bandBots.length];
		bands.forEach((band, holding) ->
		{
			if ((band != null) && (band >= 0) && (band < bandBots.length) && (holding != null))
			{
				bandBots[band] = Math.max(0, holding.bots());
				bandAdena[band] = Math.max(0L, holding.adena());
			}
		});
		_trend.put(hour, new Point(hour * HOUR_MS, Math.max(0, bots), Math.max(0L, adena), Math.max(0, weaponBehind), Math.max(0, armorBehind), bandBots, bandAdena));
		while (!_trend.isEmpty() && (_trend.firstKey() <= (hour - TREND_HOURS)))
		{
			_trend.pollFirstEntry();
		}
	}

	/** @return the trend's points, oldest first */
	public synchronized List<Point> trend()
	{
		return new ArrayList<>(_trend.values());
	}

	/**
	 * Notes adena paid to or taken from a bot's live character, which the purse capture when it cools would otherwise count
	 * a second time as live play.
	 * @param botId the bot
	 * @param adena paid (positive) or taken (negative)
	 */
	public synchronized void hotAdjust(long botId, long adena)
	{
		_hotAdjust.merge(botId, adena, Long::sum);
	}

	/**
	 * Records what a bot gained or spent while live, once its character cools: the purse change minus what was already
	 * recorded on the character while it was live.
	 * @param bot the bot
	 * @param before its purse when it went live
	 * @param after its purse now
	 * @param now the time
	 */
	public synchronized void livePlay(ColdBot bot, long before, long after, long now)
	{
		final Long noted = _hotAdjust.remove(bot.getId());
		final long net = (after - before) - ((noted == null) ? 0L : noted);
		if (net > 0L)
		{
			money(Flow.LIVE_PLAY_IN, bot.getLevel(), bot.getTown(), net, now);
		}
		else if (net < 0L)
		{
			money(Flow.LIVE_PLAY_OUT, bot.getLevel(), bot.getTown(), -net, now);
		}
	}

	/**
	 * The counters as text, so the hour and day views survive a restart. One line per counter cell: "S since", then
	 * "M kind index flow band adena records town" for money and "V kind index move item count adena town" for stock
	 * moves (kind m = a five minute bucket, h = an hour), "X kind index vanish 0 adena records town" for adena that left
	 * with nobody receiving it, "T at bots adena weaponBehind armorBehind" for the trend, then "W item since town" for how
	 * long stock has waited. The town is last, so a name with spaces reads back whole.
	 * @return the text
	 */
	public synchronized String encode()
	{
		final StringBuilder sb = new StringBuilder(4096);
		if (_since != Long.MAX_VALUE)
		{
			sb.append("S ").append(_since).append('\n');
		}
		encode(sb, "m", _buckets);
		encode(sb, "h", _hours);
		_trend.values().forEach(point ->
		{
			sb.append("T ").append(point.at()).append(' ').append(point.bots()).append(' ').append(point.adena()).append(' ').append(point.weaponBehind()).append(' ').append(point.armorBehind());
			for (int band = 0; band < point.bandBots().length; band++) // FPC-542: "bots:adena" per level band, older files have none
			{
				sb.append(band == 0 ? ' ' : ',').append(point.bandBots()[band]).append(':').append(point.bandAdena()[band]);
			}
			sb.append('\n');
		});
		_waitingSince.forEach((town, items) -> items.forEach((itemId, since) -> sb.append("W ").append(itemId).append(' ').append(since).append(' ').append(town).append('\n')));
		return sb.toString();
	}

	private static void encode(StringBuilder sb, String kind, Map<Long, Bucket> buckets)
	{
		buckets.forEach((index, bucket) ->
		{
			bucket.money.forEach((key, cell) -> sb.append("M ").append(kind).append(' ').append(index).append(' ').append(key.flow().name()).append(' ').append(key.band()).append(' ').append(cell[0]).append(' ').append(cell[1]).append(' ').append(key.town()).append('\n'));
			bucket.moves.forEach((key, cell) -> sb.append("V ").append(kind).append(' ').append(index).append(' ').append(key.move().name()).append(' ').append(key.itemId()).append(' ').append(cell[0]).append(' ').append(cell[1]).append(' ').append(key.town()).append('\n'));
			bucket.vanished.forEach((key, cell) -> sb.append("X ").append(kind).append(' ').append(index).append(' ').append(key.kind().name()).append(" 0 ").append(cell[0]).append(' ').append(cell[1]).append(' ').append(key.town()).append('\n'));
		});
	}

	/**
	 * Replaces the counters with text from {@link #encode}. Real time keeps running while the server is down, so counts
	 * older than an hour or a day simply fall out of those views. Lines that cannot be read (an old flow name) are skipped.
	 * @param text the text
	 * @param now the time
	 * @return how many lines were read
	 */
	public synchronized int decode(String text, long now)
	{
		_buckets.clear();
		_hours.clear();
		_waitingSince.clear();
		_trend.clear();
		_latest = Long.MIN_VALUE;
		_since = Long.MAX_VALUE;
		int read = 0;
		for (String line : text.split("\n"))
		{
			try
			{
				final String[] part = line.split(" ", 8);
				switch (part[0])
				{
					case "S" ->
					{
						_since = Long.parseLong(part[1].trim());
					}
					case "T" ->
					{
						final long at = Long.parseLong(part[1]);
						final String[] cells = (part.length > 6) ? part[6].trim().split(",") : new String[0];
						final int[] bandBots = new int[cells.length];
						final long[] bandAdena = new long[cells.length];
						for (int band = 0; band < cells.length; band++)
						{
							final int colon = cells[band].indexOf(':');
							bandBots[band] = Integer.parseInt(cells[band].substring(0, colon));
							bandAdena[band] = Long.parseLong(cells[band].substring(colon + 1));
						}
						_trend.put(Math.floorDiv(at, HOUR_MS), new Point(at, Integer.parseInt(part[2]), Long.parseLong(part[3]), Integer.parseInt(part[4]), Integer.parseInt(part[5].trim()), bandBots, bandAdena));
					}
					case "M", "V", "X" ->
					{
						if (part.length < 7)
						{
							continue;
						}
						final long index = Long.parseLong(part[2]);
						final Bucket bucket = ("m".equals(part[1]) ? _buckets : _hours).computeIfAbsent(index, k -> new Bucket());
						final String town = (part.length > 7) ? part[7] : NO_TOWN;
						if ("M".equals(part[0]))
						{
							bucket.money.put(new MoneyKey(Flow.valueOf(part[3]), town, Integer.parseInt(part[4])), new long[]
							{
								Long.parseLong(part[5]),
								Long.parseLong(part[6])
							});
						}
						else if ("X".equals(part[0]))
						{
							bucket.vanished.put(new VanishKey(Vanish.valueOf(part[3]), town), new long[]
							{
								Long.parseLong(part[5]),
								Long.parseLong(part[6])
							});
						}
						else
						{
							bucket.moves.put(new MoveKey(Move.valueOf(part[3]), town, Integer.parseInt(part[4])), new long[]
							{
								Long.parseLong(part[5]),
								Long.parseLong(part[6])
							});
						}
						if ("m".equals(part[1]))
						{
							_latest = Math.max(_latest, index);
						}
					}
					case "W" ->
					{
						final String[] waited = line.split(" ", 4);
						_waitingSince.computeIfAbsent(waited[3], k -> new HashMap<>()).put(Integer.parseInt(waited[1]), Long.parseLong(waited[2]));
					}
					default ->
					{
						continue;
					}
				}
				read++;
			}
			catch (RuntimeException e)
			{
				// an unreadable line is skipped
			}
		}
		bucket(now); // rolls buckets older than the last hour into hours, and drops what is older than a day
		return read;
	}

	/** The bucket a record at this time goes into: five minute ones for the last hour, hourly ones for the rest of the day. */
	private Bucket bucket(long now)
	{
		_since = Math.min(_since, now);
		final long index = Math.floorDiv(now, BUCKET_MS);
		if (index > _latest)
		{
			_latest = index;
			while (!_buckets.isEmpty() && (_buckets.firstKey() <= (_latest - MINUTE_BUCKETS)))
			{
				final Map.Entry<Long, Bucket> old = _buckets.pollFirstEntry();
				final long hour = Math.floorDiv(old.getKey() * BUCKET_MS, HOUR_MS);
				final Bucket rolled = copyOf(_hours.get(hour));
				merge(rolled, old.getValue());
				_hours.put(hour, rolled);
			}
			final long latestHour = Math.floorDiv(_latest * BUCKET_MS, HOUR_MS);
			while (!_hours.isEmpty() && (_hours.firstKey() <= (latestHour - HOUR_BUCKETS)))
			{
				_hours.pollFirstEntry();
			}
		}
		if (index > (_latest - MINUTE_BUCKETS))
		{
			return _buckets.computeIfAbsent(index, k -> new Bucket());
		}
		final long hour = Math.floorDiv(now, HOUR_MS);
		if (hour <= (Math.floorDiv(_latest * BUCKET_MS, HOUR_MS) - HOUR_BUCKETS))
		{
			return new Bucket(); // older than a day: counted nowhere
		}
		final Bucket late = copyOf(_hours.get(hour)); // a late record: a new copy, so a render already reading the old one is not changed under it
		_hours.put(hour, late);
		return late;
	}

	private static Bucket copyOf(Bucket bucket)
	{
		final Bucket copy = new Bucket();
		if (bucket != null)
		{
			merge(copy, bucket);
		}
		return copy;
	}

	private static void merge(Bucket into, Bucket from)
	{
		from.money.forEach((key, cell) ->
		{
			final long[] sum = into.money.computeIfAbsent(key, k -> new long[2]);
			sum[0] = Math.min(Long.MAX_VALUE / 4, sum[0] + cell[0]);
			sum[1] += cell[1];
		});
		from.moves.forEach((key, cell) ->
		{
			final long[] sum = into.moves.computeIfAbsent(key, k -> new long[2]);
			sum[0] = Math.min(Long.MAX_VALUE / 4, sum[0] + cell[0]);
			sum[1] = Math.min(Long.MAX_VALUE / 4, sum[1] + cell[1]);
		});
		from.vanished.forEach((key, cell) ->
		{
			final long[] sum = into.vanished.computeIfAbsent(key, k -> new long[2]);
			sum[0] = Math.min(Long.MAX_VALUE / 4, sum[0] + cell[0]);
			sum[1] += cell[1];
		});
	}

	/**
	 * Adena per flow over the last span.
	 * @param town a town, or null for the whole server
	 * @param spanMs how far back
	 * @param now the time
	 * @return flow to adena
	 */
	public synchronized Map<Flow, Long> money(String town, long spanMs, long now)
	{
		final Map<Flow, Long> totals = new EnumMap<>(Flow.class);
		for (Bucket bucket : window(spanMs, now))
		{
			bucket.money.forEach((key, cell) ->
			{
				if ((town == null) || town.equals(key.town()))
				{
					totals.merge(key.flow(), cell[0], Long::sum);
				}
			});
		}
		return totals;
	}

	/**
	 * Items per move over the last span.
	 * @param town a town, or null for the whole server
	 * @param spanMs how far back
	 * @param now the time
	 * @return move to {count, adena}
	 */
	public synchronized Map<Move, long[]> moves(String town, long spanMs, long now)
	{
		final Map<Move, long[]> totals = new EnumMap<>(Move.class);
		for (Bucket bucket : window(spanMs, now))
		{
			bucket.moves.forEach((key, cell) ->
			{
				if ((town == null) || town.equals(key.town()))
				{
					final long[] sum = totals.computeIfAbsent(key.move(), k -> new long[2]);
					sum[0] += cell[0];
					sum[1] += cell[1];
				}
			});
		}
		return totals;
	}

	/** The buckets of the last span: five minute ones, then for more than an hour the hourly ones too. */
	private List<Bucket> window(long spanMs, long now)
	{
		final List<Bucket> buckets = new ArrayList<>(_buckets.subMap(Math.floorDiv(now - spanMs, BUCKET_MS) + 1, true, Math.floorDiv(now, BUCKET_MS), true).values());
		if (spanMs > HOUR_MS)
		{
			buckets.addAll(_hours.subMap(Math.floorDiv(now - spanMs, HOUR_MS) + 1, true, Math.floorDiv(now, HOUR_MS), true).values());
		}
		return buckets;
	}

	/** Money and moves summed over the last hour and the last day, for one scope (the server, a town or a level band). */
	private static final class Totals
	{
		final Map<Flow, Long> hour = new EnumMap<>(Flow.class);
		final Map<Flow, Long> day = new EnumMap<>(Flow.class);
		final Map<Move, long[]> movesHour = new EnumMap<>(Move.class);
		final Map<Move, long[]> movesDay = new EnumMap<>(Move.class);
		final Map<MoveKey, long[]> items = new HashMap<>(); // {dayCount, dayAdena, hourCount, hourAdena}

		void money(Flow flow, long adena, boolean inHour)
		{
			day.merge(flow, adena, Long::sum);
			if (inHour)
			{
				hour.merge(flow, adena, Long::sum);
			}
		}

		void move(MoveKey key, long[] cell, boolean inHour)
		{
			add(movesDay.computeIfAbsent(key.move(), k -> new long[2]), 0, cell);
			final long[] item = items.computeIfAbsent(key, k -> new long[4]);
			add(item, 0, cell);
			if (inHour)
			{
				add(movesHour.computeIfAbsent(key.move(), k -> new long[2]), 0, cell);
				add(item, 2, cell);
			}
		}

		private static void add(long[] sum, int at, long[] cell)
		{
			sum[at] += cell[0];
			sum[at + 1] += cell[1];
		}
	}

	/** What the bots of one level band hold now: how many there are and their adena together. */
	public record Holding(int bots, long adena, int weaponBehind, int armorBehind)
	{
		/** A holding with no gear counts. */
		public Holding(int bots, long adena)
		{
			this(bots, adena, 0, 0);
		}

		/** @return this and another summed */
		public Holding plus(Holding other)
		{
			return new Holding(bots + other.bots, adena + other.adena, weaponBehind + other.weaponBehind, armorBehind + other.armorBehind);
		}
	}

	/**
	 * Writes the Market view's data. Under the lock it only copies the last hour's buckets; the day is summed and the
	 * text built after it, so recording is hardly held up.
	 * @param stock town to item to the count in its stock now
	 * @param holdings band index to what the bots of that band hold now
	 * @param vendorPrice what an NPC vendor pays for one of an item (its value in the view)
	 * @param name an item's name
	 * @param now the time
	 * @return the JSON document
	 */
	public String render(Map<String, Map<Integer, Long>> stock, Map<Integer, Holding> holdings, IntToLongFunction vendorPrice, IntFunction<String> name, long now)
	{
		return render(stock, holdings, vendorPrice, name, null, now);
	}

	/**
	 * {@link #render(Map, Map, IntToLongFunction, IntFunction, long)} with each offer's trader cap, so the view shows how
	 * full the caps are.
	 * @param stock town to item to the count in its stock now
	 * @param holdings band index to what the bots of that band hold now
	 * @param vendorPrice what an NPC vendor pays for one of an item (its value in the view)
	 * @param name an item's name
	 * @param cap a town's trader cap of an item, or null for none in the view
	 * @param now the time
	 * @return the JSON document
	 */
	public String render(Map<String, Map<Integer, Long>> stock, Map<Integer, Holding> holdings, IntToLongFunction vendorPrice, IntFunction<String> name, ToLongBiFunction<String, Integer> cap, long now)
	{
		final Totals server = new Totals();
		final Totals[] bands = new Totals[BAND_STARTS.length];
		for (int band = 0; band < bands.length; band++)
		{
			bands[band] = new Totals();
		}
		final Map<String, Totals> towns = new TreeMap<>();
		stock.keySet().forEach(town -> towns.put(town, new Totals()));
		final Map<Vanish, Long> vanishedHour = new EnumMap<>(Vanish.class);
		final Map<Vanish, Long> vanishedDay = new EnumMap<>(Vanish.class);
		final Map<String, Map<Integer, Long>> waiting;
		final List<Bucket> hour = new ArrayList<>();
		final List<Bucket> older = new ArrayList<>();
		final long since;
		final List<Point> trend;
		synchronized (this)
		{
			trend = new ArrayList<>(_trend.values());
			noteWaiting(stock, now);
			since = (_since == Long.MAX_VALUE) ? now : _since;
			// The five minute buckets still change, so they are copied; the hourly ones never change once stored.
			final long hourFrom = Math.floorDiv(now - HOUR_MS, BUCKET_MS) + 1;
			_buckets.subMap(Math.floorDiv(now - DAY_MS, BUCKET_MS) + 1, true, Math.floorDiv(now, BUCKET_MS), true).forEach((index, bucket) -> (index >= hourFrom ? hour : older).add(copyOf(bucket)));
			older.addAll(_hours.subMap(Math.floorDiv(now - DAY_MS, HOUR_MS) + 1, true, Math.floorDiv(now, HOUR_MS), true).values());
			waiting = new HashMap<>();
			_waitingSince.forEach((town, items) -> waiting.put(town, new HashMap<>(items)));
		}
		for (List<Bucket> part : List.of(hour, older))
		{
			final boolean inHour = part == hour;
			for (Bucket bucket : part)
			{
				bucket.money.forEach((key, cell) ->
				{
					server.money(key.flow(), cell[0], inHour);
					bands[key.band()].money(key.flow(), cell[0], inHour);
					if (!NO_TOWN.equals(key.town()))
					{
						towns.computeIfAbsent(key.town(), k -> new Totals()).money(key.flow(), cell[0], inHour);
					}
				});
				bucket.vanished.forEach((key, cell) ->
				{
					vanishedDay.merge(key.kind(), cell[0], Long::sum);
					if (inHour)
					{
						vanishedHour.merge(key.kind(), cell[0], Long::sum);
					}
				});
				bucket.moves.forEach((key, cell) ->
				{
					server.move(NO_TOWN.equals(key.town()) ? key : new MoveKey(key.move(), NO_TOWN, key.itemId()), cell, inHour);
					if (!NO_TOWN.equals(key.town()))
					{
						towns.computeIfAbsent(key.town(), k -> new Totals()).move(key, cell, inHour);
					}
				});
			}
		}

		final StringBuilder sb = new StringBuilder(8192);
		sb.append("{\"generatedAt\":").append(now).append(",\"countingSince\":").append(since);
		sb.append(",\"flows\":[");
		boolean first = true;
		for (Flow flow : Flow.values())
		{
			sb.append(first ? "" : ",").append("{\"key\":\"").append(flow.name()).append("\",\"label\":\"").append(flow.label()).append("\",\"income\":").append(flow.income()).append(",\"external\":").append(flow.external()).append('}');
			first = false;
		}
		sb.append("],\"moves\":[");
		first = true;
		for (Move move : Move.values())
		{
			sb.append(first ? "" : ",").append("{\"key\":\"").append(move.name()).append("\",\"label\":\"").append(move.label()).append("\",\"in\":").append(move.in()).append('}');
			first = false;
		}
		sb.append("],\"vanishKinds\":[");
		first = true;
		for (Vanish kind : Vanish.values())
		{
			sb.append(first ? "" : ",").append("{\"key\":\"").append(kind.name()).append("\",\"label\":\"").append(kind.label()).append("\",\"vanish\":").append(kind.vanish()).append('}');
			first = false;
		}
		sb.append("],\"server\":{");
		appendMoney(sb, server);
		sb.append(",\"bands\":[");
		for (int band = 0; band < BAND_STARTS.length; band++)
		{
			final Holding held = holdings.getOrDefault(band, new Holding(0, 0L));
			sb.append((band == 0) ? "" : ",").append("{\"band\":\"").append(bandName(band)).append("\",\"bots\":").append(held.bots()).append(",\"adena\":").append(held.adena()).append(",\"weaponBehind\":").append(held.weaponBehind()).append(",\"armorBehind\":").append(held.armorBehind()).append(',');
			appendMoney(sb, bands[band]);
			sb.append('}');
		}
		sb.append("],");
		appendStockTotals(sb, allStock(stock), vendorPrice);
		sb.append(',');
		appendMoves(sb, server);
		sb.append(",\"top\":");
		appendTop(sb, server, name);
		sb.append(",\"vanished\":{\"hour\":");
		appendVanished(sb, vanishedHour);
		sb.append(",\"day\":");
		appendVanished(sb, vanishedDay);
		sb.append("},\"trend\":[");
		for (int i = 0; i < trend.size(); i++)
		{
			final Point point = trend.get(i);
			sb.append((i == 0) ? "" : ",").append("{\"at\":").append(point.at()).append(",\"bots\":").append(point.bots()).append(",\"adena\":").append(point.adena()).append(",\"weaponBehind\":").append(point.weaponBehind()).append(",\"armorBehind\":").append(point.armorBehind());
			sb.append(",\"bands\":[");
			for (int band = 0; band < point.bandBots().length; band++)
			{
				sb.append(band == 0 ? "" : ",").append("{\"bots\":").append(point.bandBots()[band]).append(",\"adena\":").append(point.bandAdena()[band]).append('}');
			}
			sb.append("]}");
		}
		sb.append(']');
		sb.append("},\"towns\":[");
		first = true;
		for (Map.Entry<String, Totals> entry : towns.entrySet())
		{
			final String town = entry.getKey();
			final Map<Integer, Long> items = stock.getOrDefault(town, Map.of());
			sb.append(first ? "" : ",").append("{\"name\":\"").append(escape(town)).append("\",");
			first = false;
			appendMoney(sb, entry.getValue());
			sb.append(',');
			appendStockTotals(sb, items, vendorPrice);
			sb.append(",\"offers\":[");
			boolean firstOffer = true;
			final Map<Integer, Long> waited = waiting.getOrDefault(town, Map.of());
			for (Map.Entry<Integer, Long> item : new TreeMap<>(items).entrySet())
			{
				if (item.getValue() <= 0L)
				{
					continue;
				}
				sb.append(firstOffer ? "" : ",").append("{\"id\":").append(item.getKey()).append(",\"name\":\"").append(escape(name.apply(item.getKey()))).append("\",\"count\":").append(item.getValue()).append(",\"value\":").append(Math.max(0L, vendorPrice.applyAsLong(item.getKey()))).append(",\"since\":").append(waited.getOrDefault(item.getKey(), now));
				if (cap != null)
				{
					sb.append(",\"cap\":").append(cap.applyAsLong(town, item.getKey()));
				}
				sb.append('}');
				firstOffer = false;
			}
			sb.append("],");
			appendMoves(sb, entry.getValue());
			sb.append(",\"top\":");
			appendTop(sb, entry.getValue(), name);
			sb.append('}');
		}
		sb.append("]}");
		return sb.toString();
	}

	/** Keeps, per town and item, when its stock was last seen empty: how long the oldest of it has waited (from the start at most). */
	private void noteWaiting(Map<String, Map<Integer, Long>> stock, long now)
	{
		_waitingSince.keySet().retainAll(stock.keySet());
		stock.forEach((town, items) ->
		{
			final Map<Integer, Long> since = _waitingSince.computeIfAbsent(town, k -> new HashMap<>());
			since.keySet().removeIf(itemId -> items.getOrDefault(itemId, 0L) <= 0L);
			items.forEach((itemId, count) ->
			{
				if (count > 0L)
				{
					since.putIfAbsent(itemId, now);
				}
			});
		});
	}

	private static Map<Integer, Long> allStock(Map<String, Map<Integer, Long>> stock)
	{
		final Map<Integer, Long> all = new HashMap<>();
		stock.values().forEach(items -> items.forEach((itemId, count) -> all.merge(itemId, count, Long::sum)));
		return all;
	}

	private static void appendMoney(StringBuilder sb, Totals totals)
	{
		sb.append("\"hour\":");
		appendFlows(sb, totals.hour);
		sb.append(",\"day\":");
		appendFlows(sb, totals.day);
	}

	private static void appendFlows(StringBuilder sb, Map<Flow, Long> totals)
	{
		long in = 0;
		long out = 0;
		long externalIn = 0;
		long externalOut = 0;
		sb.append("{\"flows\":{");
		boolean first = true;
		for (Map.Entry<Flow, Long> entry : totals.entrySet())
		{
			sb.append(first ? "" : ",").append('"').append(entry.getKey().name()).append("\":").append(entry.getValue());
			first = false;
			if (entry.getKey().income())
			{
				in += entry.getValue();
				externalIn += entry.getKey().external() ? entry.getValue() : 0L;
			}
			else
			{
				out += entry.getValue();
				externalOut += entry.getKey().external() ? entry.getValue() : 0L;
			}
		}
		sb.append("},\"in\":").append(in).append(",\"out\":").append(out).append(",\"externalIn\":").append(externalIn).append(",\"externalOut\":").append(externalOut).append('}');
	}

	private static void appendStockTotals(StringBuilder sb, Map<Integer, Long> items, IntToLongFunction vendorPrice)
	{
		long count = 0;
		long value = 0;
		int distinct = 0;
		for (Map.Entry<Integer, Long> item : items.entrySet())
		{
			if (item.getValue() > 0L)
			{
				distinct++;
				count += item.getValue();
				value = Math.min(Long.MAX_VALUE / 4, value + (item.getValue() * Math.max(0L, vendorPrice.applyAsLong(item.getKey()))));
			}
		}
		sb.append("\"stock\":{\"items\":").append(distinct).append(",\"count\":").append(count).append(",\"value\":").append(value).append('}');
	}

	private static void appendMoves(StringBuilder sb, Totals totals)
	{
		sb.append("\"market\":{\"hour\":");
		appendMoveTotals(sb, totals.movesHour);
		sb.append(",\"day\":");
		appendMoveTotals(sb, totals.movesDay);
		sb.append('}');
	}

	private static void appendMoveTotals(StringBuilder sb, Map<Move, long[]> totals)
	{
		sb.append('{');
		boolean first = true;
		for (Map.Entry<Move, long[]> entry : totals.entrySet())
		{
			sb.append(first ? "" : ",").append('"').append(entry.getKey().name()).append("\":{\"count\":").append(entry.getValue()[0]).append(",\"adena\":").append(entry.getValue()[1]).append('}');
			first = false;
		}
		sb.append('}');
	}

	/** The items that moved most in the last day, per move, with their last hour beside them. */
	private static void appendTop(StringBuilder sb, Totals totals, IntFunction<String> name)
	{
		final List<Map.Entry<MoveKey, long[]>> rows = new ArrayList<>(totals.items.entrySet());
		rows.sort((a, b) -> Long.compare(b.getValue()[0] + b.getValue()[1], a.getValue()[0] + a.getValue()[1]));
		sb.append('[');
		final Map<Move, Integer> perMove = new EnumMap<>(Move.class);
		boolean first = true;
		for (Map.Entry<MoveKey, long[]> row : rows)
		{
			final MoveKey key = row.getKey();
			if (perMove.merge(key.move(), 1, Integer::sum) > TOP_ITEMS)
			{
				continue;
			}
			final long[] cell = row.getValue();
			final String itemName = (key.itemId() == MIXED_LOOT) ? "Mixed loot" : name.apply(key.itemId());
			sb.append(first ? "" : ",").append("{\"move\":\"").append(key.move().name()).append("\",\"id\":").append(key.itemId()).append(",\"name\":\"").append(escape(itemName)).append("\",\"dayCount\":").append(cell[0]).append(",\"dayAdena\":").append(cell[1]).append(",\"hourCount\":").append(cell[2]).append(",\"hourAdena\":").append(cell[3]).append('}');
			first = false;
		}
		sb.append(']');
	}

	private static String escape(String text)
	{
		if (text == null)
		{
			return "";
		}
		final StringBuilder sb = new StringBuilder(text.length());
		for (char c : text.toCharArray())
		{
			if ((c == '"') || (c == '\\'))
			{
				sb.append('\\').append(c);
			}
			else if (c < 0x20)
			{
				sb.append(String.format(Locale.US, "\\u%04x", (int) c));
			}
			else
			{
				sb.append(c);
			}
		}
		return sb.toString();
	}

	private static void appendVanished(StringBuilder sb, Map<Vanish, Long> totals)
	{
		sb.append('{');
		boolean first = true;
		for (Map.Entry<Vanish, Long> entry : totals.entrySet())
		{
			sb.append(first ? "" : ",").append('"').append(entry.getKey().name()).append("\":").append(entry.getValue());
			first = false;
		}
		sb.append('}');
	}

	/** Empties the ledger (tests). */
	public synchronized void clear()
	{
		_buckets.clear();
		_hours.clear();
		_trend.clear();
		_latest = Long.MIN_VALUE;
		_waitingSince.clear();
		_hotAdjust.clear();
		_since = Long.MAX_VALUE;
	}
}
