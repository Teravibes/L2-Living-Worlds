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
package org.l2jmobius.gameserver.livingpop;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;

/**
 * Gear a real player gives a living bot (FPC-520). A player gives a piece by dropping it for the bot, which picks it up, or
 * by trading it to the bot (FPC-686, LivingTrades). The drop or trade is noted here (the dropped item keeps its object id when it is picked up), and when a hot living bot finds the item in
 * its bag it claims the gift: it puts it on when its class uses it (LivingGear.giftTarget), keeps it in its bag otherwise, never
 * sells it (ColdBot gifts) and whispers the giver why it does not wear it.
 */
public final class LivingGifts
{
	/** How long a dropped piece counts as a gift: a bot that picks it up later found it, nobody gave it. */
	static final long GIFT_MS = 15L * 60_000L;
	/** Past this many open drops the expired ones are cleared. */
	private static final int PRUNE_AT = 256;

	/**
	 * A drop that may be a gift.
	 * @param giverId the object id of the player who dropped it
	 * @param giver the player's name
	 * @param until when it stops counting as a gift
	 */
	public record Drop(int giverId, String giver, long until)
	{
	}

	private static final Map<Integer, Drop> DROPS = new ConcurrentHashMap<>();

	private LivingGifts()
	{
	}

	/** How long a "wear it" whisper waits for the live bot's next step. */
	static final long ASK_MS = 2L * 60_000L;
	private static volatile boolean _wearOnRequest = true;
	/** Open "wear" asks, by the bot character's object id. */
	private static final Map<Integer, WearAsk> ASKS = new ConcurrentHashMap<>();

	/**
	 * A real player whispered a living bot to wear a piece it was given (FPC-687).
	 * @param giverId the player's object id
	 * @param giver the player's name
	 * @param what the item name or id asked for, empty for the last gift
	 * @param until when the ask lapses
	 */
	public record WearAsk(int giverId, String giver, String what, long until)
	{
	}

	/**
	 * What came of a "wear" ask.
	 * @param itemId the piece (0 when none was found)
	 * @param name its name (null when none was found)
	 * @param why why it was not put on, in the bot's own words (null when it was)
	 */
	public record WearResult(int itemId, String name, String why)
	{
	}

	/** @param on module.ini GiftWearOnRequest: a player can whisper a living bot to wear armor or jewelry they gave it (True, the default) */
	public static void setWearOnRequest(boolean on)
	{
		_wearOnRequest = on;
	}

	/** @return whether players can ask a living bot to wear a gift */
	public static boolean wearOnRequest()
	{
		return _wearOnRequest;
	}

	/**
	 * Reads a whisper as a "wear" ask: "wear it", "equip this", "put on Mithril Gloves", "wear 2414" and the like.
	 * @param text the whisper
	 * @return the item asked for, empty for "it" (the last gift), or null when the whisper is not a wear ask
	 */
	public static String wearRequest(String text)
	{
		if (text == null)
		{
			return null;
		}
		String line = text.trim().toLowerCase(Locale.ROOT).replaceAll("[!?.]+$", "").trim();
		if (line.startsWith("please "))
		{
			line = line.substring(7).trim();
		}
		if (line.endsWith(" please"))
		{
			line = line.substring(0, line.length() - 7).trim();
		}
		String rest = null;
		for (String verb : new String[]
		{
			"put on ",
			"wear ",
			"equip "
		})
		{
			if (line.startsWith(verb))
			{
				rest = line.substring(verb.length()).trim();
				break;
			}
		}
		if (rest == null)
		{
			return (line.equals("wear it") || line.equals("equip it")) ? "" : null;
		}
		if (rest.startsWith("the "))
		{
			rest = rest.substring(4).trim();
		}
		if (rest.equals("it") || rest.equals("this") || rest.equals("that") || rest.equals("it on") || rest.equals("my gift") || rest.equals("what i gave you"))
		{
			return "";
		}
		return rest.isEmpty() ? null : rest;
	}

	/**
	 * Queues a "wear" ask for the live bot's next step (LivingStateCapture.wearGifts runs it on the game thread).
	 * @param botObjectId the bot character's object id
	 * @param player who asked
	 * @param what the item asked for, empty for the last gift
	 */
	public static void ask(int botObjectId, Player player, String what)
	{
		ASKS.put(botObjectId, new WearAsk(player.getObjectId(), player.getName(), what, System.currentTimeMillis() + ASK_MS));
	}

	/**
	 * @param botObjectId the bot character's object id
	 * @return the open ask, taken (null when none or it lapsed)
	 */
	public static WearAsk takeAsk(int botObjectId)
	{
		if (ASKS.isEmpty())
		{
			return null;
		}
		final WearAsk ask = ASKS.remove(botObjectId);
		return ((ask == null) || (ask.until() < System.currentTimeMillis())) ? null : ask;
	}

	/**
	 * A real player dropped an item (RequestDropItem). Gear is noted as a possible gift.
	 * @param player the player
	 * @param item what lies on the ground now (null when the drop failed)
	 */
	public static void dropped(Player player, Item item)
	{
		if ((player == null) || (item == null) || !item.isEquipable())
		{
			return;
		}
		final long now = System.currentTimeMillis();
		if (DROPS.size() >= PRUNE_AT)
		{
			DROPS.values().removeIf(drop -> drop.until() < now);
		}
		DROPS.put(item.getObjectId(), new Drop(player.getObjectId(), player.getName(), now + GIFT_MS));
	}

	/**
	 * A real player put an item in a trade with a living bot (FPC-686, LivingTrades): gear is noted as a gift, as a drop is.
	 * Called before the exchange; a piece of gear keeps its object id when it changes hands.
	 * @param player the player
	 * @param item the item in the player's bag
	 */
	public static void traded(Player player, Item item)
	{
		dropped(player, item);
	}

	/**
	 * Claims a gift: once claimed it is no longer open (the bot records it as its own gift).
	 * @param objectId an item a bot holds
	 * @return the drop, or null when no real player dropped it lately
	 */
	public static Drop claim(int objectId)
	{
		if (DROPS.isEmpty())
		{
			return null;
		}
		final Drop drop = DROPS.remove(objectId);
		return ((drop == null) || (drop.until() < System.currentTimeMillis())) ? null : drop;
	}

	/** @return how many drops are open (for tests) */
	static int open()
	{
		return DROPS.size();
	}
}
