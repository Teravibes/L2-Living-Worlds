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

import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.managers.games.LotteryManager;

/**
 * The server's lottery for the bots ({@link BotLottery.Desk}): the same price, sale window, jackpot and prize check the Lottery
 * Ticket Seller uses (handlers.bypass.npc.Loto), called on the manager directly.
 */
public final class LotteryDesk implements BotLottery.Desk
{
	private final HotColdHandoff _handoff;

	public LotteryDesk(HotColdHandoff handoff)
	{
		_handoff = handoff;
	}

	@Override
	public boolean live(ColdBot bot)
	{
		return _handoff.lottoHolder(bot) != null;
	}

	@Override
	public boolean holds(ColdBot bot, int draw, int enchant, int type2)
	{
		final org.l2jmobius.gameserver.model.actor.Player player = _handoff.lottoHolder(bot);
		if (player == null)
		{
			return false;
		}
		for (org.l2jmobius.gameserver.model.item.instance.Item item : player.getInventory().getAllItemsByItemId(4442))
		{
			if ((item.getCustomType1() == draw) && (item.getEnchantLevel() == enchant) && (item.getCustomType2() == type2))
			{
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean drawn(int draw)
	{
		return LotteryManager.getInstance().isDrawn(draw);
	}

	@Override
	public long price()
	{
		final LotteryManager lottery = LotteryManager.getInstance();
		return (GeneralConfig.ALLOW_LOTTERY && lottery.isStarted() && lottery.isSellableTickets()) ? GeneralConfig.ALT_LOTTERY_TICKET_PRICE : 0L;
	}

	@Override
	public int draw()
	{
		return LotteryManager.getInstance().getId();
	}

	@Override
	public void sold(long price)
	{
		LotteryManager.getInstance().increasePrize(price);
	}

	@Override
	public long prize(int draw, int enchant, int type2)
	{
		return LotteryManager.getInstance().checkTicket(draw, enchant, type2)[1];
	}
}
