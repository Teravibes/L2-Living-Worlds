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
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.gameserver.managers.IdManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.enums.ItemLocation;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;

/**
 * What the lottery desk and the race desk share: a bot's ticket is a real item of one item id, on its live character when it
 * is hot and a stored row of its own character when it is cold, so the server's own draw or result sees it and the ticket
 * goes with the bot through the hot and cold handoff. The item row is the one thing a claim deletes before it pays.
 */
abstract class TicketDesk
{
	private static final Logger LOGGER = Logger.getLogger(TicketDesk.class.getName());

	private final HotColdHandoff _handoff;
	private final ColdBotDao _dao;
	private final int _itemId;

	TicketDesk(HotColdHandoff handoff, ColdBotDao dao, int itemId)
	{
		_handoff = handoff;
		_dao = dao;
		_itemId = itemId;
	}

	public boolean busy(ColdBot bot)
	{
		return bot.isHotLock() && (_handoff.lottoHolder(bot) == null); // being spawned or cooled: the character may still be in memory and would write the row back
	}

	// shortcut: blocking JDBC on the cold tick (about 3 queries per gambler visit, 8% of bots), when visits get frequent cache the item ids or move it off the tick
	/**
	 * Gives the bot a new ticket item, made by the caller's {@code make} (called once the bot can hold it).
	 * @return the item's object id, or 0 when it could not be made
	 */
	protected int issueItem(ColdBot bot, Supplier<Item> make)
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
		final Item item = make.get();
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

	public boolean holds(ColdBot bot, int objectId)
	{
		final Player player = _handoff.lottoHolder(bot);
		if (player != null)
		{
			final Item item = player.getInventory().getItemByObjectId(objectId);
			return (item != null) && (item.getId() == _itemId);
		}
		return (bot.getCharId() > 0) && stored((int) bot.getCharId(), objectId);
	}

	// shortcut: blocking JDBC on the cold tick, see issueItem
	/** Deletes the bot's ticket item, live or stored. @return false when it could not be deleted (the caller keeps the ticket and tries again) */
	public boolean remove(ColdBot bot, int objectId)
	{
		final Player player = _handoff.lottoHolder(bot);
		if (player != null)
		{
			final Item item = player.getInventory().getItemByObjectId(objectId);
			if ((item != null) && (item.getId() == _itemId))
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
			ps.setInt(2, _itemId);
			ps.setInt(3, (int) bot.getCharId());
			if (ps.executeUpdate() > 0)
			{
				IdManager.getInstance().releaseId(objectId); // only for a row this delete removed: an id whose row was already gone may belong to another object by now
			}
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "BotTickets: could not delete ticket " + objectId + " of bot " + bot.getId() + ": " + e.getMessage(), e);
			return false;
		}
		return true;
	}

	// shortcut: blocking JDBC on the cold tick, see issueItem
	private boolean stored(int charId, int objectId)
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT 1 FROM items WHERE object_id=? AND item_id=? AND owner_id=?"))
		{
			ps.setInt(1, objectId);
			ps.setInt(2, _itemId);
			ps.setInt(3, charId);
			try (ResultSet rs = ps.executeQuery())
			{
				return rs.next();
			}
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "BotTickets: could not look up ticket " + objectId + ": " + e.getMessage(), e);
			return false;
		}
	}
}
