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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Living bots in trade chat (FPC-634): the rules of their WTS and WTB ads and of the deals they promise players. A bot
 * only ever offers what it really has (a loot listing in a town) or really wants (an open buy order), at a fixed price.
 * A deal ends at the bot's stall in that town, held for the player, or, when the bot stays in the player's town, with
 * the bot coming over. What a bot promised is saved with its shouts, so a restart keeps it. Pure: no game classes.
 */
public final class LivingTrade
{
	private LivingTrade()
	{
	}

	/**
	 * @param ads whether living bots post their own WTS/WTB ads in trade chat (only while the brain answers)
	 * @param answers whether living bots answer players' WTS/WTB ads in trade chat
	 * @param adIntervalMs the least time between two ads in the whole world
	 * @param adBotCooldownMs the least time between two ads of one bot
	 * @param minAdValue the least an ad's goods are worth in all (price times count), in adena
	 * @param holdMs how long a stall line is held for a player (and an ad's line for anyone)
	 * @param meetStoreMs how long a bot that came over keeps its store open next to the player
	 */
	public record Settings(boolean ads, boolean answers, long adIntervalMs, long adBotCooldownMs, long minAdValue, long holdMs, long meetStoreMs)
	{
		/** @return the defaults of module.ini */
		public static Settings defaults()
		{
			return new Settings(true, true, 5L * 60_000L, 2L * 3_600_000L, 10_000L, 30L * 60_000L, 5L * 60_000L);
		}
	}

	/** The most deals one bot keeps open at once (an open ad counts). */
	public static final int MAX_PROMISES = 3;

	/** The name an open ad is kept under: anyone may answer it. */
	public static final String ANYONE = "";

	/**
	 * A deal a bot offered.
	 * @param player who it is for ({@link #ANYONE} for an ad nobody answered yet)
	 * @param town where the goods are (and where the bot's stall stands)
	 * @param botBuys the bot buys (its buy order), else it sells (its listing)
	 * @param itemId the item
	 * @param count how many
	 * @param price the fixed price of one
	 * @param until when it lapses (wall clock)
	 * @param comes whether the bot comes to the player instead of the player going to its stall
	 * @param orderId the buy order behind a purchase (0 for a sale)
	 */
	public record Promise(String player, String town, boolean botBuys, int itemId, long count, long price, long until, boolean comes, long orderId)
	{
		/** @return whether it is an open ad, not a deal with one player */
		public boolean isAd()
		{
			return ANYONE.equals(player);
		}

		/**
		 * @param name a player's name
		 * @return whether it is this player's deal
		 */
		public boolean isFor(String name)
		{
			return (name != null) && !isAd() && player.equalsIgnoreCase(name);
		}

		/** @return the same deal, for another player */
		public Promise forPlayer(String name, long newUntil, boolean newComes)
		{
			return new Promise(name, town, botBuys, itemId, count, price, newUntil, newComes, orderId);
		}
	}

	/**
	 * The deals still open, an old one for the same player and item replaced by the new one, at most {@link #MAX_PROMISES}.
	 * @param open the deals now
	 * @param added the new deal
	 * @param now the wall clock
	 * @return the deals after it
	 */
	public static List<Promise> add(List<Promise> open, Promise added, long now)
	{
		final List<Promise> out = new ArrayList<>();
		for (Promise promise : open)
		{
			if ((promise.until() > now) && !(promise.player().equalsIgnoreCase(added.player()) && (promise.itemId() == added.itemId()) && (promise.botBuys() == added.botBuys())))
			{
				out.add(promise);
			}
		}
		out.add(added);
		while (out.size() > MAX_PROMISES)
		{
			out.remove(0); // the oldest goes first
		}
		return out;
	}

	/**
	 * @param open the deals
	 * @param now the wall clock
	 * @return the deals that have not lapsed
	 */
	public static List<Promise> live(List<Promise> open, long now)
	{
		final List<Promise> out = new ArrayList<>();
		for (Promise promise : open)
		{
			if (promise.until() > now)
			{
				out.add(promise);
			}
		}
		return out;
	}

	/**
	 * A price as players write it, three digits at most: 300, 15k, 15.4k, 1.25kk. The quoted price is {@link #quote}, so what
	 * is written is the price exactly.
	 * @param price adena
	 * @return the short form
	 */
	public static String say(long price)
	{
		if (price >= 1_000_000L)
		{
			return trim(price / 1_000_000.0) + "kk";
		}
		if (price >= 1000L)
		{
			return trim(price / 1000.0) + "k";
		}
		return Long.toString(Math.max(0L, price));
	}

	private static String trim(double value)
	{
		String text = String.format(Locale.US, "%.2f", value);
		while (text.contains(".") && (text.endsWith("0") || text.endsWith(".")))
		{
			text = text.substring(0, text.length() - 1);
		}
		return text;
	}

	/**
	 * A price rounded down to three significant digits, so the short form {@link #say} names it exactly: 15,432 is 15,400
	 * ("15.4k"). Rounding down means a seller asks a little less than its stall, never more.
	 * @param price adena
	 * @return the quoted price
	 */
	public static long quote(long price)
	{
		if (price < 1000L)
		{
			return Math.max(1L, price);
		}
		long step = 1L;
		while ((price / step) >= 1000L)
		{
			step *= 10L;
		}
		return Math.max(1L, (price / step) * step);
	}

	// A price written in a line: 15k, 15.4k, 1.2kk, 2m, 300 adena, 300a, 300 each.
	private static final Pattern PRICE = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(kk|k|m|mil|adena|a|each|ea)\\b", Pattern.CASE_INSENSITIVE);

	/**
	 * @param text a line
	 * @return every price it names, in adena
	 */
	public static List<Long> prices(String text)
	{
		final List<Long> out = new ArrayList<>();
		if (text == null)
		{
			return out;
		}
		final Matcher matcher = PRICE.matcher(text);
		while (matcher.find())
		{
			final double number;
			try
			{
				number = Double.parseDouble(matcher.group(1).replace(',', '.'));
			}
			catch (NumberFormatException e)
			{
				continue;
			}
			final String unit = matcher.group(2).toLowerCase(Locale.ROOT);
			final double factor = unit.equals("k") ? 1000.0 : (unit.equals("kk") || unit.equals("m") || unit.equals("mil")) ? 1_000_000.0 : 1.0;
			out.add(Math.round(number * factor));
		}
		return out;
	}

	private static final Pattern GRADE_WORD = Pattern.compile("^(?:grade|of|the|and|for|d|c|b|a|s|no|x)$");

	/**
	 * @param itemName the item's name
	 * @return its words a player would write: the whole name lower case, and each word of four letters or more
	 */
	static List<String> itemWords(String itemName)
	{
		final List<String> out = new ArrayList<>();
		if (itemName == null)
		{
			return out;
		}
		final String clean = itemName.toLowerCase(Locale.ROOT).replace("*", "").replaceAll("[^a-z0-9' -]", " ").trim();
		out.add(clean);
		for (String word : clean.split("[\\s-]+"))
		{
			final String bare = word.replace("'s", "").replace("'", "");
			if ((bare.length() >= 4) && !GRADE_WORD.matcher(bare).matches())
			{
				out.add(bare);
			}
		}
		return out;
	}

	/**
	 * @param text a line
	 * @param itemName an item's name
	 * @return whether the line names the item (its whole name, or one of its longer words)
	 */
	public static boolean namesItem(String text, String itemName)
	{
		if ((text == null) || (itemName == null))
		{
			return false;
		}
		final String lower = text.toLowerCase(Locale.ROOT).replace("'s", "").replace("'", "");
		for (String word : itemWords(itemName))
		{
			if (!word.isEmpty() && lower.contains(word.replace("'s", "").replace("'", "")))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether a brain line keeps to the deal: it names the item and the price exactly, and no other price.
	 * @param line the brain's line
	 * @param itemName the item
	 * @param price the quoted price
	 * @return whether it may be said
	 */
	public static boolean fits(String line, String itemName, long price)
	{
		if ((line == null) || line.isBlank() || (line.length() > 160) || !namesItem(line, itemName))
		{
			return false;
		}
		final List<Long> named = prices(line);
		final String plain = Long.toString(price);
		if (!named.contains(price) && !line.replace(",", "").replace(".", "").contains(plain))
		{
			return false;
		}
		for (long other : named)
		{
			if (other != price)
			{
				return false; // a second price, or a lower one it was never allowed to give
			}
		}
		return true;
	}

	private static final Pattern WTS = Pattern.compile("\\b(?:wts|selling|s>)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern WTB = Pattern.compile("\\b(?:wtb|buying|b>)\\b", Pattern.CASE_INSENSITIVE);

	/**
	 * @param line the brain's ad
	 * @param botBuys whether it is a WTB ad
	 * @param itemName the item
	 * @param price the quoted price
	 * @return whether it is a fitting ad: the right side (WTS or WTB, never both), the item and the price
	 */
	public static boolean fitsAd(String line, boolean botBuys, String itemName, long price)
	{
		if (!fits(line, itemName, price))
		{
			return false;
		}
		final boolean sells = WTS.matcher(line).find();
		final boolean buys = WTB.matcher(line).find();
		return botBuys ? (buys && !sells) : (sells && !buys);
	}

	/**
	 * The plain ad (the brain's line did not fit).
	 * @param botBuys a WTB ad
	 * @param itemName the item
	 * @param count how many
	 * @param price the quoted price of one
	 * @param stackable whether the item stacks (a count and "each" make sense)
	 * @param town where
	 * @return the ad
	 */
	public static String plainAd(boolean botBuys, String itemName, long count, long price, boolean stackable, String town)
	{
		final String amount = (stackable && (count > 1L)) ? (" x" + count) : "";
		final String each = stackable ? " each" : "";
		return (botBuys ? "WTB " : "WTS ") + itemName + amount + " " + say(price) + each + ", " + (botBuys ? "buy stall in " : "stall in ") + town + ", pm";
	}

	/**
	 * What a bot whispers a player about a deal, when the brain is off or its line did not fit.
	 * @param promise the deal
	 * @param itemName the item
	 * @param stackable whether the item stacks
	 * @param botName the bot's name (its stall carries it)
	 * @return the line
	 */
	public static String plainOffer(Promise promise, String itemName, boolean stackable, String botName)
	{
		final String each = stackable ? " each" : "";
		final String count = (stackable && (promise.count() > 1L)) ? (promise.count() + "x ") : "";
		if (promise.botBuys())
		{
			if (promise.comes())
			{
				return "im buying " + itemName + " at " + say(promise.price()) + each + ". im in " + promise.town() + " too, put it in a sell shop at " + say(promise.price()) + " or less and ill come buy it";
			}
			return "im buying " + itemName + " at " + say(promise.price()) + each + ", sell it into my buy stall in " + promise.town() + " (" + botName + ")";
		}
		if (promise.comes())
		{
			return "got " + count + itemName + ", " + say(promise.price()) + each + ". im in " + promise.town() + " too, coming to you, ill open a shop next to you";
		}
		return "got " + count + itemName + ", " + say(promise.price()) + each + ". its on my stall in " + promise.town() + " (" + botName + "), held for you";
	}

	/** What the brain is told about a deal: plain facts, one per line. */
	public static String facts(Promise promise, String itemName, boolean stackable, String botName, long holdMinutes)
	{
		final StringBuilder sb = new StringBuilder();
		sb.append("side: ").append(promise.botBuys() ? "you BUY it (WTB)" : "you SELL it (WTS)").append('\n');
		sb.append("item: ").append(itemName).append('\n');
		if (stackable)
		{
			sb.append("count: ").append(promise.count()).append('\n');
		}
		sb.append("price: ").append(say(promise.price())).append(stackable ? " each" : "").append(" (fixed, never lower or higher)").append('\n');
		sb.append("town: ").append(promise.town()).append('\n');
		if (promise.comes())
		{
			sb.append("deal: ").append(promise.botBuys() ? ("you are in " + promise.town() + " too; they put it in a private sell shop at your price or less and you come buy it") : ("you are in " + promise.town() + " too; you come to them and open a shop right next to them")).append('\n');
		}
		else
		{
			sb.append("deal: ").append(promise.botBuys() ? ("they sell it into your buy stall in " + promise.town() + " (it shows your name, " + botName + ")") : ("it is on your stall in " + promise.town() + " (it shows your name, " + botName + "), held for them " + holdMinutes + " minutes")).append('\n');
		}
		return sb.toString();
	}

	private static final Pattern CANCEL = Pattern.compile("\\b(?:nvm|nevermind|never mind|no thanks|no thx|no ty|nah|cancel|not anymore|changed my mind|dont need|don't need|no longer)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern HAGGLE = Pattern.compile("\\b(?:cheaper|lower|discount|less|too much|too high|expensive|overpriced|best price|go down|drop it|\\d+(?:[.,]\\d+)?\\s*(?:k|kk|m)\\??)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern TALK = Pattern.compile("\\b(?:wts|wtb|buy|sell|selling|buying|price|pc|how much|hm|still|available|have|got|interested|want|take|deal|trade|yes|yeah|yep|ye|y|ok|okay|k|sure|deal|where|stall|shop|store|come|meet|pm|it)\\b|\\?", Pattern.CASE_INSENSITIVE);

	/** @return whether a whisper calls the deal off */
	public static boolean cancels(String text)
	{
		return (text != null) && CANCEL.matcher(text).find();
	}

	/** @return whether a whisper tries to talk the price down (or up) */
	public static boolean haggles(String text)
	{
		return (text != null) && HAGGLE.matcher(text).find();
	}

	/**
	 * @param text a whisper to a bot
	 * @param itemName the item of the bot's open ad or deal
	 * @return whether it is about that deal
	 */
	public static boolean tradeTalk(String text, String itemName)
	{
		return (text != null) && (TALK.matcher(text).find() || namesItem(text, itemName));
	}

	/**
	 * Picks one of several weighted entries.
	 * @param weights the weights (none above 0: no pick)
	 * @param roll a number in [0, 1)
	 * @return the index, or -1
	 */
	public static int pick(double[] weights, double roll)
	{
		double total = 0.0;
		for (double weight : weights)
		{
			total += Math.max(0.0, weight);
		}
		if (total <= 0.0)
		{
			return -1;
		}
		double left = roll * total;
		for (int i = 0; i < weights.length; i++)
		{
			left -= Math.max(0.0, weights[i]);
			if (left < 0.0)
			{
				return i;
			}
		}
		return weights.length - 1;
	}

	/**
	 * @param promises the deals
	 * @return them as JSON (an array)
	 */
	public static String toJson(List<Promise> promises)
	{
		final StringBuilder sb = new StringBuilder("[");
		for (int i = 0; i < promises.size(); i++)
		{
			final Promise p = promises.get(i);
			sb.append((i == 0) ? "" : ",").append("{\"p\":").append(Relationships.quote(p.player())).append(",\"t\":").append(Relationships.quote(p.town())).append(",\"b\":").append(p.botBuys()).append(",\"i\":").append(p.itemId()).append(",\"n\":").append(p.count()).append(",\"a\":").append(p.price()).append(",\"u\":").append(p.until()).append(",\"c\":").append(p.comes()).append(",\"o\":").append(p.orderId()).append('}');
		}
		return sb.append(']').toString();
	}

	/**
	 * @param value the parsed JSON array (a list of maps), or anything else for none
	 * @return the deals it holds; broken entries are skipped
	 */
	public static List<Promise> fromJson(Object value)
	{
		final List<Promise> out = new ArrayList<>();
		if (!(value instanceof List<?> list))
		{
			return out;
		}
		for (Object entry : list)
		{
			if ((entry instanceof Map<?, ?> map) && (map.get("t") instanceof String town) && (map.get("i") instanceof Number item) && (map.get("n") instanceof Number count) && (map.get("a") instanceof Number price) && (map.get("u") instanceof Number until))
			{
				final String player = (map.get("p") instanceof String name) ? name : ANYONE;
				final boolean buys = Boolean.TRUE.equals(map.get("b"));
				final boolean comes = Boolean.TRUE.equals(map.get("c"));
				final long order = (map.get("o") instanceof Number o) ? o.longValue() : 0L;
				if ((item.intValue() > 0) && (count.longValue() > 0L) && (price.longValue() > 0L) && !town.isEmpty())
				{
					out.add(new Promise(player, town, buys, item.intValue(), count.longValue(), price.longValue(), until.longValue(), comes, order));
				}
			}
		}
		while (out.size() > MAX_PROMISES)
		{
			out.remove(0);
		}
		return out;
	}
}
