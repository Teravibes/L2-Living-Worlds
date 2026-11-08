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

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.managers.IdManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.managers.games.LotteryManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.enums.ItemLocation;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;

/**
 * The server's lottery for the bots ({@link BotLottery.Desk}): the same price, sale window, jackpot and prize check the Lottery
 * Ticket Seller uses (handlers.bypass.npc.Loto), called on the manager directly.
 */
public final class LotteryDesk implements BotLottery.Desk
{
	private static final Logger LOGGER = Logger.getLogger(LotteryDesk.class.getName());
	private static final int TICKET = 4442;

	private final HotColdHandoff _handoff;
	private final ColdBotDao _dao;

	public LotteryDesk(HotColdHandoff handoff, ColdBotDao dao)
	{
		_handoff = handoff;
		_dao = dao;
	}

	@Override
	public boolean busy(ColdBot bot)
	{
		return bot.isHotLock() && (_handoff.lottoHolder(bot) == null); // being spawned or cooled: the character may still be in memory and would write the row back
	}

	// shortcut: blocking JDBC on the cold tick (about 3 queries per gambler visit, 8% of bots), when visits get frequent cache the item ids or move it off the tick
	@Override
	public int issue(ColdBot bot, int draw, int enchant, int type2)
	{
		final Player player = _handoff.lottoHolder(bot);
		int charId = 0;
		if (player == null)
		{
			// Cold: its stored character (made now if it has none, as LivingClans.characterOf does); only gamblers ever get here.
			charId = (int) bot.getCharId();
			if (charId <= 0)
			{
				charId = PhantomManager.getInstance().livingCharacterId(bot.getName(), bot.getClassId());
				if (charId <= 0)
				{
					return 0;
				}
				bot.setCharId(charId);
				_dao.update(bot); // saved at once, as LivingClans.characterOf does
			}
		}
		final Item item = new Item(IdManager.getInstance().getNextId(), TICKET);
		item.setCount(1);
		item.setCustomType1(draw); // as the seller writes it: the draw, then the packed numbers
		item.setEnchantLevel(enchant);
		item.setCustomType2(type2);
		if (player != null)
		{
			player.getInventory().addItem(ItemProcessType.QUEST, item, player, null);
			return item.getObjectId();
		}
		item.setOwnerId(charId);
		item.setItemLocation(ItemLocation.INVENTORY);
		item.updateDatabase(true); // the server's own insert into items
		return stored(charId, item.getObjectId()) ? item.getObjectId() : 0;
	}

	@Override
	public boolean holds(ColdBot bot, int objectId)
	{
		final Player player = _handoff.lottoHolder(bot);
		if (player != null)
		{
			final Item item = player.getInventory().getItemByObjectId(objectId);
			return (item != null) && (item.getId() == TICKET);
		}
		return (bot.getCharId() > 0) && stored((int) bot.getCharId(), objectId);
	}

	// shortcut: blocking JDBC on the cold tick, see issue
	@Override
	public boolean remove(ColdBot bot, int objectId)
	{
		final Player player = _handoff.lottoHolder(bot);
		if (player != null)
		{
			final Item item = player.getInventory().getItemByObjectId(objectId);
			if ((item != null) && (item.getId() == TICKET))
			{
				return player.destroyItem(ItemProcessType.FEE, item, null, false);
			}
			return true; // already gone
		}
		if (bot.getCharId() <= 0)
		{
			return true;
		}
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("DELETE FROM items WHERE object_id=? AND item_id=? AND owner_id=?"))
		{
			ps.setInt(1, objectId);
			ps.setInt(2, TICKET);
			ps.setInt(3, (int) bot.getCharId());
			if (ps.executeUpdate() > 0)
			{
				IdManager.getInstance().releaseId(objectId); // only for a row this delete removed: an id whose row was already gone may belong to another object by now
			}
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "BotLottery: could not delete ticket " + objectId + " of bot " + bot.getId() + ": " + e.getMessage(), e);
			return false;
		}
		return true;
	}

	// shortcut: blocking JDBC on the cold tick, see issue
	private static boolean stored(int charId, int objectId)
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT 1 FROM items WHERE object_id=? AND item_id=? AND owner_id=?"))
		{
			ps.setInt(1, objectId);
			ps.setInt(2, TICKET);
			ps.setInt(3, charId);
			try (ResultSet rs = ps.executeQuery())
			{
				return rs.next();
			}
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "BotLottery: could not look up ticket " + objectId + ": " + e.getMessage(), e);
			return false;
		}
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
