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

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;

/**
 * The live half of {@link AdenaBoost} (FPC-688): adena a live living bot picks up from its kills (PhantomHunterDriver,
 * PhantomPartyLoot, and Player.doAutoLoot on servers with auto loot).
 */
public final class AdenaBoostPickup
{
	private AdenaBoostPickup()
	{
	}

	/**
	 * A live bot picked up adena from its kills: it gets the extra in its bag at once. Booked as the boost and kept out of
	 * its live play net (EconomyLedger.hotAdjust). Game thread.
	 * @param player the character that picked it up
	 * @param before its adena before the pickup
	 */
	public static void after(Player player, long before)
	{
		if (!AdenaBoost.on() || (player == null))
		{
			return;
		}
		final long gained = player.getAdena() - before;
		if (gained <= 0L)
		{
			return;
		}
		final LivingPopulationManager manager = LivingPopulationManager.getInstance();
		final ColdBot bot = manager.botOfCharacter(player.getObjectId());
		if (bot == null)
		{
			return; // not a living bot (a field phantom, a party recruit or a real player)
		}
		final long extra = Math.min(Integer.MAX_VALUE - Math.max(0L, player.getAdena()), AdenaBoost.extra(gained));
		if (extra <= 0L)
		{
			return;
		}
		final long had = player.getAdena();
		player.addAdena(ItemProcessType.REWARD, (int) extra, null, false);
		final long added = Math.max(0L, player.getAdena() - had); // what the bag's cap let in
		if (added > 0L)
		{
			EconomyLedger.get().hotAdjust(bot.getId(), added);
			EconomyLedger.get().money(EconomyLedger.Flow.ADENA_BOOST, bot, null, added);
		}
	}
}
