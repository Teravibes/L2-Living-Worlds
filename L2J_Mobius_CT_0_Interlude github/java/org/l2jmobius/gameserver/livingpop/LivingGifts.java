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

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;

/**
 * Gear a real player gives a living bot (FPC-520). A player gives a piece by dropping it for the bot, which picks it up. The
 * drop is noted here (the dropped item keeps its object id when it is picked up), and when a hot living bot finds the item in
 * its bag it claims the gift: it puts it on when its class uses it (LivingGear.giftTarget), keeps it in its bag otherwise, never
 * sells it (ColdBot gifts) and whispers the giver why it does not wear it. Gear the l2admin Give item tool puts in a live
 * bot's bag is noted the same way ({@link #given}).
 * shortcut: only a drop counts as a gift, a trade window with a bot does not exist; upgrade when bots accept trades.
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
	 * The l2admin Give item tool put gear in a live bot's bag (LivingGiveItems, Bag slot): it is weighed and kept as a player's
	 * gift at the bot's next look at its bag (wearGifts). No giver to whisper (object id 0).
	 * @param item what went into the bag (null when it did not)
	 * @param giver who gave it, for the decision log
	 */
	public static void given(Item item, String giver)
	{
		if ((item == null) || !item.isEquipable())
		{
			return;
		}
		DROPS.put(item.getObjectId(), new Drop(0, giver, System.currentTimeMillis() + GIFT_MS));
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
