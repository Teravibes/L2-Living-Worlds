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
import org.l2jmobius.gameserver.managers.IdManager;
import org.l2jmobius.gameserver.managers.games.LotteryManager;
import org.l2jmobius.gameserver.model.item.instance.Item;

/**
 * The server's lottery for the bots ({@link BotLottery.Desk}): the same price, sale window, jackpot and prize check the Lottery
 * Ticket Seller uses (handlers.bypass.npc.Loto), called on the manager directly. The ticket item is {@link TicketDesk}'s.
 */
public final class LotteryDesk extends TicketDesk implements BotLottery.Desk
{
	public LotteryDesk(HotColdHandoff handoff, ColdBotDao dao)
	{
		super(handoff, dao, 4442);
	}

	@Override
	public int issue(ColdBot bot, int draw, int enchant, int type2)
	{
		return issueItem(bot, () ->
		{
			final Item item = new Item(IdManager.getInstance().getNextId(), 4442);
			item.setCount(1);
			item.setCustomType1(draw); // as the seller writes it: the draw, then the packed numbers
			item.setEnchantLevel(enchant);
			item.setCustomType2(type2);
			return item;
		});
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
