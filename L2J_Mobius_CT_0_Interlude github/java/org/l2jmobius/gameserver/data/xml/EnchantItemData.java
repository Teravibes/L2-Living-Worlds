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
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

import org.w3c.dom.Document;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import org.l2jmobius.commons.util.IXmlReader;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.item.enchant.EnchantScroll;
import org.l2jmobius.gameserver.model.item.enchant.EnchantSupportItem;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.modules.ModuleResourceRegistry;
import org.l2jmobius.gameserver.modules.ModuleResourceType;

/**
 * Loads item enchant data: scrolls and support items.
 * @author UnAfraid
 */
public class EnchantItemData implements IXmlReader
{
	private volatile Map<Integer, EnchantScroll> _scrolls = new ConcurrentHashMap<>();
	private Map<Integer, EnchantScroll> _loading; // what a load fills; swapped in whole at its end, so a reload never loses a scroll
	private final Map<Integer, File> _sources = new ConcurrentHashMap<>(); // scroll id -> the file it was loaded from
	
	private volatile Map<Integer, EnchantSupportItem> _supports = new ConcurrentHashMap<>();
	private Map<Integer, EnchantSupportItem> _loadingSupports;
	private final Map<Integer, File> _supportSources = new ConcurrentHashMap<>();
	
	/**
	 * Instantiates a new enchant item data.
	 */
	public EnchantItemData()
	{
		load();
	}
	
	@Override
	public synchronized void load()
	{
		_loading = new ConcurrentHashMap<>();
		_sources.clear();
		_loadingSupports = new ConcurrentHashMap<>();
		_supportSources.clear();
		parseDatapackFile("data/EnchantItemData.xml");
		
		// Enchant scrolls of enabled modules (any .xml file name), after the stock file: a module scroll with a stock
		// scroll's id is skipped: stock wins.
		for (File moduleRoot : ModuleResourceRegistry.getInstance().getRootsLowestPriorityFirst(ModuleResourceType.ENCHANT_SCROLLS))
		{
			for (File file : ModuleResourceRegistry.sortedFiles(moduleRoot, true)) // one by one in name order: a duplicate inside a module resolves the same way every start
			{
				if (isValidXmlFile(file))
				{
					parseFile(file);
				}
			}
		}
		_scrolls = _loading;
		_supports = _loadingSupports;
		LOGGER.info(getClass().getSimpleName() + ": Loaded " + _scrolls.size() + " enchant scrolls.");
		LOGGER.info(getClass().getSimpleName() + ": Loaded " + _supports.size() + " enchant support items.");
	}
	
	@Override
	public void parseDocument(Document document, File file)
	{
		StatSet set;
		Node att;
		NamedNodeMap attrs;
		for (Node n = document.getFirstChild(); n != null; n = n.getNextSibling())
		{
			if ("list".equalsIgnoreCase(n.getNodeName()))
			{
				for (Node d = n.getFirstChild(); d != null; d = d.getNextSibling())
				{
					if ("enchant".equalsIgnoreCase(d.getNodeName()))
					{
						attrs = d.getAttributes();
						set = new StatSet();
						for (int i = 0; i < attrs.getLength(); i++)
						{
							att = attrs.item(i);
							set.set(att.getNodeName(), att.getNodeValue());
						}
						
						try
						{
							final EnchantScroll item = new EnchantScroll(set);
							for (Node cd = d.getFirstChild(); cd != null; cd = cd.getNextSibling())
							{
								if ("item".equalsIgnoreCase(cd.getNodeName()))
								{
									item.addItem(parseInteger(cd.getAttributes(), "id"), parseInteger(cd.getAttributes(), "altScrollGroupId", -1));
								}
							}
							
							if (!ModuleResourceRegistry.getInstance().skipAgainstStock(LOGGER, "enchant scroll " + item.getId(), _sources.get(item.getId()), file))
							{
								_loading.put(item.getId(), item);
								_sources.put(item.getId(), file);
							}
						}
						catch (NullPointerException e)
						{
							LOGGER.log(Level.WARNING, getClass().getSimpleName() + ": Unexistent enchant scroll: " + set.getString("id") + " defined in enchant data!");
						}
						catch (IllegalAccessError e)
						{
							LOGGER.log(Level.WARNING, getClass().getSimpleName() + ": Wrong enchant scroll item type: " + set.getString("id") + " defined in enchant data!");
						}
					}
					else if ("support".equalsIgnoreCase(d.getNodeName()))
					{
						attrs = d.getAttributes();
						set = new StatSet();
						for (int i = 0; i < attrs.getLength(); i++)
						{
							att = attrs.item(i);
							set.set(att.getNodeName(), att.getNodeValue());
						}
						
						try
						{
							final EnchantSupportItem item = new EnchantSupportItem(set);
							if (!ModuleResourceRegistry.getInstance().skipAgainstStock(LOGGER, "enchant support item " + item.getId(), _supportSources.get(item.getId()), file))
							{
								_loadingSupports.put(item.getId(), item);
								_supportSources.put(item.getId(), file);
							}
						}
						catch (NullPointerException e)
						{
							LOGGER.log(Level.WARNING, getClass().getSimpleName() + ": Unexistent enchant support item: " + set.getString("id") + " defined in enchant data!");
						}
						catch (IllegalAccessError e)
						{
							LOGGER.log(Level.WARNING, getClass().getSimpleName() + ": Wrong enchant support item type: " + set.getString("id") + " defined in enchant data!");
						}
					}
				}
			}
		}
	}
	
	public Collection<EnchantScroll> getScrolls()
	{
		return _scrolls.values();
	}
	
	/**
	 * Gets the enchant scroll.
	 * @param item the scroll item
	 * @return enchant template for scroll
	 */
	public EnchantScroll getEnchantScroll(Item item)
	{
		if (item == null)
		{
			return null;
		}
		
		return _scrolls.get(item.getId());
	}
	
	/**
	 * @param item the support item
	 * @return the support data for it, or null
	 */
	public EnchantSupportItem getSupportItem(Item item)
	{
		return item == null ? null : _supports.get(item.getId());
	}
	
	/**
	 * Gets the single instance of EnchantItemData.
	 * @return single instance of EnchantItemData
	 */
	public static EnchantItemData getInstance()
	{
		return SingletonHolder.INSTANCE;
	}
	
	private static class SingletonHolder
	{
		protected static final EnchantItemData INSTANCE = new EnchantItemData();
	}
}
