package org.l2jmobius.gameserver.data.xml;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Logger;

import org.w3c.dom.Document;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import org.l2jmobius.commons.util.IXmlReader;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.gameserver.modules.ModuleResourceRegistry;
import org.l2jmobius.gameserver.modules.ModuleResourceType;

/**
 * Item combination recipes of the Classic combine window: two input items, a chance, and what the player gets on success
 * and on failure. Only modules supply them (resource type {@code combinations}); no stock item combines.
 */
public class CombinationData implements IXmlReader
{
	private static final Logger LOGGER = Logger.getLogger(CombinationData.class.getName());
	
	/** The inputs are ordered, as on the Classic server: {@code one} goes in the first slot. */
	public record Recipe(int one, int two, int chance, ItemHolder success, ItemHolder failure)
	{
	}
	
	private final Map<Long, Recipe> _recipes = new HashMap<>();
	private final Map<Long, File> _sources = new HashMap<>();
	
	protected CombinationData()
	{
		load();
	}
	
	@Override
	public void load()
	{
		_recipes.clear();
		_sources.clear();
		for (File file : ModuleResourceRegistry.getInstance().moduleFiles(ModuleResourceType.COMBINATIONS, true))
		{
			parseFile(file);
		}
		
		if (!_recipes.isEmpty())
		{
			LOGGER.info(getClass().getSimpleName() + ": Loaded " + _recipes.size() + " item combinations.");
		}
	}
	
	@Override
	public boolean isValidating()
	{
		return false; // Each entry is checked here; module files carry no schema.
	}
	
	@Override
	public void parseDocument(Document document, File file)
	{
		forEach(document, "list", list -> forEach(list, "item", node -> parseRecipe(node, file)));
	}
	
	private void parseRecipe(Node node, File file)
	{
		final NamedNodeMap attributes = node.getAttributes();
		try
		{
			final int one = parseInteger(attributes, "one");
			final int two = parseInteger(attributes, "two");
			final int chance = parseInteger(attributes, "chance");
			final ItemHolder[] rewards = new ItemHolder[2];
			forEach(node, "reward", reward ->
			{
				final NamedNodeMap values = reward.getAttributes();
				final String type = parseString(values, "type");
				final int index = "ON_SUCCESS".equals(type) ? 0 : "ON_FAILURE".equals(type) ? 1 : -1;
				if (index < 0)
				{
					throw new IllegalArgumentException("unknown reward type " + type);
				}
				rewards[index] = new ItemHolder(parseInteger(values, "id"), parseInteger(values, "count", 1));
			});
			
			// Both outcomes must give an item: a try never takes the inputs and returns nothing.
			if ((rewards[0] == null) || (rewards[1] == null))
			{
				throw new IllegalArgumentException("both an ON_SUCCESS and an ON_FAILURE reward are required");
			}
			if ((chance < 0) || (chance > 100))
			{
				throw new IllegalArgumentException("chance " + chance + " is outside 0-100");
			}
			for (int id : new int[]
			{
				one,
				two,
				rewards[0].getId(),
				rewards[1].getId()
			})
			{
				if (ItemData.getInstance().getTemplate(id) == null)
				{
					throw new IllegalArgumentException("unknown item " + id);
				}
			}
			if ((rewards[0].getCount() < 1) || (rewards[1].getCount() < 1))
			{
				throw new IllegalArgumentException("reward count is below 1");
			}
			
			final long key = key(one, two);
			if (!ModuleResourceRegistry.getInstance().skipAgainstStock(LOGGER, "item combination " + one + " + " + two, _sources.get(key), file))
			{
				_recipes.put(key, new Recipe(one, two, chance, rewards[0], rewards[1]));
				_sources.put(key, file);
			}
		}
		catch (RuntimeException e)
		{
			LOGGER.warning(getClass().getSimpleName() + ": Skipped a combination in " + file + " (one=" + parseString(attributes, "one") + " two=" + parseString(attributes, "two") + "): " + e.getMessage());
		}
	}
	
	private static long key(int one, int two)
	{
		return ((long) one << 32) | (two & 0xFFFFFFFFL);
	}
	
	/** @return the recipe for these inputs in this order, or {@code null} */
	public Recipe get(int one, int two)
	{
		return _recipes.get(key(one, two));
	}
	
	/** @return whether any recipe takes this item in the first slot */
	public boolean isFirstInput(int itemId)
	{
		return _recipes.values().stream().anyMatch(recipe -> recipe.one() == itemId);
	}
	
	public static CombinationData getInstance()
	{
		return SingletonHolder.INSTANCE;
	}
	
	private static class SingletonHolder
	{
		protected static final CombinationData INSTANCE = new CombinationData();
	}
}
