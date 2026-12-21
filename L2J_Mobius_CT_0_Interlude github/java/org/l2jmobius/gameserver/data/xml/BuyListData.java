/*
 * This file is part of the L2J Mobius project.
 * 
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.data.xml;

import java.io.File;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.w3c.dom.Document;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.util.IXmlReader;
import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.managers.FakePlayerGearFilter;
import org.l2jmobius.gameserver.model.buylist.BuyListBots;
import org.l2jmobius.gameserver.model.buylist.BuyListHolder;
import org.l2jmobius.gameserver.model.buylist.Product;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.modules.ModuleResourceRegistry;
import org.l2jmobius.gameserver.modules.ModuleResourceType;
import org.l2jmobius.gameserver.taskmanagers.BuyListTaskManager;
import java.util.Collection;

/**
 * Loads buy lists for NPCs.
 * @author NosBit
 */
public class BuyListData implements IXmlReader
{
	private static final Logger LOGGER = Logger.getLogger(BuyListData.class.getName());
	
	private volatile Map<Integer, BuyListHolder> _buyLists = new ConcurrentHashMap<>();
	private Map<Integer, BuyListHolder> _loading; // what a load fills; swapped in whole at its end, so a reload never shows a half list
	private final Map<Integer, File> _sources = new ConcurrentHashMap<>(); // list id -> the file it was loaded from
	
	protected BuyListData()
	{
		load();
	}
	
	@Override
	public synchronized void load()
	{
		_loading = new ConcurrentHashMap<>();
		_sources.clear();
		parseDatapackDirectory("data/buylists", false);
		if (GeneralConfig.CUSTOM_BUYLIST_LOAD)
		{
			parseDatapackDirectory("data/buylists/custom", false);
		}
		
		// Buy lists of enabled modules, after the stock ones (a module list with a stock list's id is skipped: stock wins) and
		// before the restock rows below, so module lists keep their limited stock across restarts too.
		for (File moduleRoot : ModuleResourceRegistry.getInstance().getRootsLowestPriorityFirst(ModuleResourceType.BUYLISTS))
		{
			for (File file : ModuleResourceRegistry.sortedFiles(moduleRoot, false)) // one by one in name order: a duplicate inside a module resolves the same way every start
			{
				if (isValidXmlFile(file))
				{
					parseFile(file);
				}
			}
		}
		
		LOGGER.info(getClass().getSimpleName() + ": Loaded " + _loading.size() + " buyLists.");
		
		try (Connection con = DatabaseFactory.getConnection();
			Statement statement = con.createStatement();
			ResultSet rs = statement.executeQuery("SELECT * FROM `buylists`"))
		{
			while (rs.next())
			{
				final int buyListId = rs.getInt("buylist_id");
				final int itemId = rs.getInt("item_id");
				final int count = rs.getInt("count");
				final long nextRestockTime = rs.getLong("next_restock_time");
				final BuyListHolder buyList = _loading.get(buyListId);
				if (buyList == null)
				{
					LOGGER.warning("BuyList found in database but not loaded from xml! BuyListId: " + buyListId);
					continue;
				}
				
				final Product product = buyList.getProductByItemId(itemId);
				if (product == null)
				{
					if (ModuleResourceRegistry.getInstance().ownerOf(_sources.get(buyListId)) != null)
					{
						continue; // a module list dropped this item: its old row stays for when the module returns it
					}
					LOGGER.warning("ItemId found in database but not loaded from xml! BuyListId: " + buyListId + " ItemId: " + itemId);
					continue;
				}
				
				if (count < product.getMaxCount())
				{
					product.setCount(count);
					product.restartRestockTask(nextRestockTime);
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "Failed to load buyList data from database.", e);
		}
		
		final Map<Integer, BuyListHolder> old = _buyLists;
		_buyLists = _loading;
		
		// The replaced lists' products must not restock later and overwrite the saved rows of the new products.
		for (BuyListHolder holder : old.values())
		{
			for (Product product : holder.getProducts())
			{
				BuyListTaskManager.getInstance().remove(product);
			}
		}
		
		// Project hook: the bot and phantom gear allow-list reads these buy lists.
		FakePlayerGearFilter.invalidate();
	}
	
	@Override
	public void parseDocument(Document document, File file)
	{
		try
		{
			final int buyListId = Integer.parseInt(file.getName().replaceAll(".xml", ""));
			for (Node node = document.getFirstChild(); node != null; node = node.getNextSibling())
			{
				if ("list".equalsIgnoreCase(node.getNodeName()))
				{
					final BuyListHolder buyList = new BuyListHolder(buyListId);
					final Node botsAttr = (node.getAttributes() == null) ? null : node.getAttributes().getNamedItem("bots");
					buyList.setBotsAllowed(BuyListBots.fromAttribute((botsAttr == null) ? null : botsAttr.getNodeValue()));
					for (Node list_node = node.getFirstChild(); list_node != null; list_node = list_node.getNextSibling())
					{
						if ("item".equalsIgnoreCase(list_node.getNodeName()))
						{
							int itemId = -1;
							int price = -1;
							long restockDelay = -1;
							int count = -1;
							final NamedNodeMap attrs = list_node.getAttributes();
							Node attr = attrs.getNamedItem("id");
							itemId = Integer.parseInt(attr.getNodeValue());
							attr = attrs.getNamedItem("price");
							if (attr != null)
							{
								price = Integer.parseInt(attr.getNodeValue());
							}
							
							attr = attrs.getNamedItem("restock_delay");
							if (attr != null)
							{
								restockDelay = Long.parseLong(attr.getNodeValue());
							}
							
							attr = attrs.getNamedItem("count");
							if (attr != null)
							{
								count = Integer.parseInt(attr.getNodeValue());
							}
							
							final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
							if (item != null)
							{
								final int sellPrice = item.getReferencePrice() / 2;
								if (GeneralConfig.CORRECT_PRICES && (price > -1) && (sellPrice > price) && (buyList.getNpcsAllowed() != null))
								{
									LOGGER.warning("Buy price " + price + " is less than sell price " + sellPrice + " for ItemID:" + itemId + " of buylist " + buyList.getListId() + ".");
									buyList.addProduct(new Product(buyList.getListId(), item, sellPrice, restockDelay, count));
								}
								else
								{
									buyList.addProduct(new Product(buyList.getListId(), item, price, restockDelay, count));
								}
							}
							else
							{
								LOGGER.warning("Item not found. BuyList:" + buyList.getListId() + " ItemID:" + itemId + " File:" + file.getName());
							}
						}
						else if ("npcs".equalsIgnoreCase(list_node.getNodeName()))
						{
							for (Node npcs_node = list_node.getFirstChild(); npcs_node != null; npcs_node = npcs_node.getNextSibling())
							{
								if ("npc".equalsIgnoreCase(npcs_node.getNodeName()))
								{
									buyList.addAllowedNpc(Integer.parseInt(npcs_node.getTextContent()));
								}
							}
						}
					}
					
					if (ModuleResourceRegistry.getInstance().skipAgainstStock(LOGGER, "buylist " + buyList.getListId(), _sources.get(buyList.getListId()), file))
					{
						continue;
					}
					_loading.put(buyList.getListId(), buyList);
					_sources.put(buyList.getListId(), file);
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "Failed to load buyList data from xml File:" + file.getName(), e);
		}
	}
	
	@Override
	public boolean isValidXmlFile(File file)
	{
		return (file != null) && file.isFile() && file.getName().toLowerCase().matches("\\d+\\.xml");
	}
	
	public BuyListHolder getBuyList(int listId)
	{
		return _buyLists.get(listId);
	}
	
	public Collection<BuyListHolder> getBuyLists()
	{
		return _buyLists.values();
	}
	
	public static BuyListData getInstance()
	{
		return SingletonHolder.INSTANCE;
	}
	
	private static class SingletonHolder
	{
		protected static final BuyListData INSTANCE = new BuyListData();
	}
}
