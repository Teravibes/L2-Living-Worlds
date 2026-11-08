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

import java.util.List;

import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.managers.games.MonsterRaceManager;
import org.l2jmobius.gameserver.managers.games.MonsterRaceManager.HistoryInfo;
import org.l2jmobius.gameserver.managers.games.MonsterRaceManager.RaceState;
import org.l2jmobius.gameserver.model.actor.instance.RaceManager;

/**
 * The server's Monster Race for the bots ({@link BotRace.Desk}): the same ticket, stake table, lane bet and payout the Race
 * Manager uses ({@link RaceManager#newTicket}, {@link RaceManager#payout}), called on the managers directly. The ticket item is
 * {@link TicketDesk}'s. The adena is the bot's own row's (it syncs to a live purse as every bot purchase does).
 */
public final class RaceDesk extends TicketDesk implements BotRace.Desk
{
	public RaceDesk(HotColdHandoff handoff, ColdBotDao dao)
	{
		super(handoff, dao, RaceManager.TICKET_ID);
	}

	@Override
	public int issue(ColdBot bot, int race, int lane, int priceIndex)
	{
		final MonsterRaceManager races = MonsterRaceManager.getInstance();
		if (!betting() || (races.getRaceNumber() != race))
		{
			return 0; // the window closed or the race moved on since the bot looked
		}
		final int objectId = issueItem(bot, () -> RaceManager.newTicket(race, lane, priceIndex));
		if (objectId > 0)
		{
			races.setBetOnLane(lane, RaceManager.TICKET_PRICES[priceIndex - 1], true); // the lane's pool, which sets the odds, as the Race Manager does after a sale
		}
		return objectId;
	}

	@Override
	public boolean betting()
	{
		return GeneralConfig.ALLOW_RACE && (MonsterRaceManager.getInstance().getCurrentRaceState() == RaceState.ACCEPTING_BETS);
	}

	@Override
	public int race()
	{
		return MonsterRaceManager.getInstance().getRaceNumber();
	}

	@Override
	public long[] prices()
	{
		final long[] prices = new long[RaceManager.TICKET_PRICES.length];
		for (int i = 0; i < prices.length; i++)
		{
			prices[i] = RaceManager.TICKET_PRICES[i];
		}
		return prices;
	}

	@Override
	public long payout(int race, int lane, int priceIndex)
	{
		final MonsterRaceManager races = MonsterRaceManager.getInstance();
		final List<HistoryInfo> history = races.getHistory();
		if ((race < 1) || (race >= races.getRaceNumber()) || (race > history.size()))
		{
			return -1L; // not over, or no such race
		}
		final HistoryInfo info = history.get(race - 1);
		return (info.getRaceId() == race) ? RaceManager.payout(info, lane, RaceManager.TICKET_PRICES[priceIndex - 1]) : -1L; // the Race Manager's own lookup, but only for a result recorded for that very race
	}
}
