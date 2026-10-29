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

import org.l2jmobius.gameserver.config.custom.OfflineTradeConfig;
import org.l2jmobius.gameserver.data.sql.OfflineTraderTable;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.ItemContainer;
import org.l2jmobius.gameserver.network.holders.TradeItem;
import org.l2jmobius.gameserver.network.holders.TradeList;

/**
 * The real private stores a living clan's treasury buys from (Phase 3): every sell store open in the world, a player's online
 * or offline trade. The sale goes through the store's own list ({@link TradeList#sellToAbsentBuyer}), so the seller gets the
 * adena and the usual sale message, and an emptied store closes and updates its offline trade record as a player's purchase
 * does (RequestPrivateStoreBuy). Package sell stores are left alone: they sell only all at once.
 */
final class ClanStores
{
	/** A line of a sell store. */
	record Line(Player owner, int objectId, int price)
	{
	}

	private ClanStores()
	{
	}

	/**
	 * @param itemId the item
	 * @param clanId the buying clan (its own members' stores are not bought from)
	 * @return the store lines that sell it, as sellers
	 */
	static List<ClanGoals.Seller> sellers(int itemId, int clanId)
	{
		final List<ClanGoals.Seller> sellers = new ArrayList<>();
		for (Player player : World.getInstance().getPlayers())
		{
			if ((player.getPrivateStoreType() != PrivateStoreType.SELL) || (player.getClanId() == clanId))
			{
				continue;
			}
			final TradeList list = player.getSellList();
			if ((list == null) || list.isPackaged())
			{
				continue;
			}
			for (TradeItem item : list.getItems())
			{
				if ((item.getItem().getId() == itemId) && (item.getPrice() > 0) && (item.getCount() > 0))
				{
					sellers.add(new ClanGoals.Seller(ClanGoals.Source.PLAYER_STORE, item.getPrice(), item.getCount(), new Line(player, item.getObjectId(), item.getPrice())));
				}
			}
		}
		return sellers;
	}

	/**
	 * Buys from a store line into a container.
	 * @param line the line
	 * @param count how many
	 * @param receiver the clan warehouse
	 * @param buyerName who the seller sees as the buyer
	 * @return the item now in the receiver (saved), or null when the store changed and nothing was bought
	 */
	static Item buy(Line line, int count, ItemContainer receiver, String buyerName)
	{
		final Player owner = line.owner();
		final TradeList list = owner.getSellList();
		if ((owner.getPrivateStoreType() != PrivateStoreType.SELL) || (list == null))
		{
			return null;
		}
		final Item item = list.sellToAbsentBuyer(line.objectId(), count, line.price(), receiver, buyerName);
		if (item == null)
		{
			return null;
		}
		item.updateDatabase(true); // the warehouse's own save skips an owner nobody plays
		if (OfflineTradeConfig.OFFLINE_TRADE_ENABLE && OfflineTradeConfig.STORE_OFFLINE_TRADE_IN_REALTIME && ((owner.getClient() == null) || owner.getClient().isDetached()))
		{
			OfflineTraderTable.getInstance().onTransaction(owner, list.getItemCount() == 0, false);
		}
		if (list.getItemCount() == 0)
		{
			owner.setPrivateStoreType(PrivateStoreType.NONE);
			owner.broadcastUserInfo();
		}
		return item;
	}
}
