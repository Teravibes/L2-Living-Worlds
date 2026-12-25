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
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.logging.Logger;

import org.w3c.dom.Document;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import org.l2jmobius.commons.util.IXmlReader;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.gameserver.model.item.type.CrystalType;
import org.l2jmobius.gameserver.model.options.Options;
import org.l2jmobius.gameserver.modules.ModuleResourceRegistry;
import org.l2jmobius.gameserver.modules.ModuleResourceType;

/**
 * Runes (the Classic soul crystals of one weapon): fees, abilities, rune stones and weapon slots, only from the
 * {@code ensoul} folders of modules. Stock has none. Abilities are {@link Options} in their own id space, apart from
 * the augment options.
 */
public class EnsoulData implements IXmlReader
{
	private static final Logger LOGGER = Logger.getLogger(EnsoulData.class.getName());
	
	/** Raw slot of an item: 0 and 1 are the normal slots, this one the special slot. */
	public static final int SPECIAL_SLOT = 2;
	
	/** An ability: what it does, its name and its {@code group} (the client's option type), -1 for none. */
	public record Ability(Options options, String name, int group)
	{
		/** @return whether the two cannot sit on one weapon: the groups decide when both have one, else the names */
		public boolean clashes(Ability other)
		{
			return (group >= 0) && (other.group >= 0) ? group == other.group : name.equals(other.name);
		}
	}
	
	/** A rune item: 1 goes in a normal slot, 2 in the special slot. */
	public record Stone(int slotType, Set<Integer> abilities)
	{
	}
	
	/** A weapon's slots; {@code free} weapons pay no fee. */
	public record Slots(int normal, int special, boolean free)
	{
	}
	
	public enum FeeType
	{
		INSERT,
		REPLACE,
		REMOVE
	}
	
	private record Row(Node node, File file)
	{
	}
	
	private final Map<CrystalType, Map<String, List<ItemHolder>>> _fees = new HashMap<>();
	private final Map<Integer, Ability> _abilities = new HashMap<>();
	private final Map<Integer, Stone> _stones = new TreeMap<>();
	private final Map<Integer, Slots> _weapons = new HashMap<>();
	private final Map<String, File> _sources = new HashMap<>();
	private final Map<String, List<Row>> _rows = new HashMap<>();
	
	protected EnsoulData()
	{
		load();
	}
	
	@Override
	public void load()
	{
		load(ModuleResourceRegistry.getInstance().moduleFiles(ModuleResourceType.ENSOUL, true));
	}
	
	/** Replaces the data with these files. A stone may name an ability of any of them. */
	public synchronized void load(Collection<File> files)
	{
		_fees.clear();
		_abilities.clear();
		_stones.clear();
		_weapons.clear();
		_sources.clear();
		_rows.clear();
		for (File file : files)
		{
			parseFile(file);
		}
		
		for (String type : new String[]
		{
			"fee",
			"option",
			"stone",
			"weapons"
		})
		{
			for (Row row : _rows.getOrDefault(type, List.of()))
			{
				parseRow(type, row);
			}
		}
		_rows.clear();
		_sources.clear();
		
		if (!files.isEmpty())
		{
			LOGGER.info(getClass().getSimpleName() + ": Loaded " + _abilities.size() + " rune abilities, " + _stones.size() + " runes and " + _weapons.size() + " weapons with slots.");
		}
	}
	
	@Override
	public boolean isValidating()
	{
		return false; // Each row is checked here; module files carry no schema.
	}
	
	@Override
	public void parseDocument(Document document, File file)
	{
		forEach(document, "list", list -> forEach(list, IXmlReader::isNode, node -> _rows.computeIfAbsent(node.getNodeName(), k -> new ArrayList<>()).add(new Row(node, file))));
	}
	
	private void parseRow(String type, Row row)
	{
		final NamedNodeMap attributes = row.node().getAttributes();
		try
		{
			switch (type)
			{
				case "fee" -> parseFee(row);
				case "option" ->
				{
					final int id = positive(parseInteger(attributes, "id"), "option id");
					final Ability ability = new Ability(OptionData.parseOption(this, row.node()), parseString(attributes, "name", "option " + id), parseInteger(attributes, "group", -1));
					if (keep("rune option " + id, row.file()))
					{
						_abilities.put(id, ability);
					}
				}
				case "stone" -> parseStone(row);
				case "weapons" -> parseWeapons(row);
			}
		}
		catch (RuntimeException e)
		{
			final Node id = attributes.getNamedItem("id");
			LOGGER.warning(getClass().getSimpleName() + ": Skipped a " + type + " row in " + row.file() + (id == null ? "" : " (id=" + id.getNodeValue() + ")") + ": " + e.getMessage());
		}
	}
	
	private boolean keep(String what, File file)
	{
		if (ModuleResourceRegistry.getInstance().skipAgainstStock(LOGGER, what, _sources.get(what), file))
		{
			return false;
		}
		_sources.put(what, file);
		return true;
	}
	
	/** A bad line inside a fee skips that line only. */
	private void parseFee(Row row)
	{
		final CrystalType grade = CrystalType.valueOf(parseString(row.node().getAttributes(), "crystalType"));
		final Map<String, List<ItemHolder>> fee = new HashMap<>();
		forEach(row.node(), IXmlReader::isNode, line ->
		{
			try
			{
				final FeeType type = FeeType.valueOf(line.getNodeName().toUpperCase());
				final int slot = parseInteger(line.getAttributes(), "slot");
				if ((slot < 1) || (slot > 3))
				{
					throw new IllegalArgumentException("slot " + slot + " is outside 1-3");
				}
				final ItemHolder item = new ItemHolder(item(parseInteger(line.getAttributes(), "itemId")), positive(parseInteger(line.getAttributes(), "count"), "count"));
				fee.computeIfAbsent(type.name() + slot, k -> new ArrayList<>()).add(item);
			}
			catch (RuntimeException e)
			{
				LOGGER.warning(getClass().getSimpleName() + ": Skipped a " + grade + " fee line in " + row.file() + ": " + e.getMessage());
			}
		});
		if (keep("rune fee " + grade, row.file()))
		{
			_fees.put(grade, fee);
		}
	}
	
	private void parseStone(Row row)
	{
		final int id = item(parseInteger(row.node().getAttributes(), "id"));
		final int slotType = parseInteger(row.node().getAttributes(), "slotType");
		if ((slotType != 1) && (slotType != 2))
		{
			throw new IllegalArgumentException("slotType " + slotType + " is not 1 or 2");
		}
		
		final Set<Integer> abilities = new LinkedHashSet<>();
		forEach(row.node(), "option", option -> abilities.add(parseInteger(option.getAttributes(), "id")));
		for (int ability : abilities)
		{
			if (!_abilities.containsKey(ability))
			{
				throw new IllegalArgumentException("unknown option " + ability);
			}
		}
		if (abilities.isEmpty())
		{
			throw new IllegalArgumentException("no option");
		}
		
		if (keep("rune " + id, row.file()))
		{
			_stones.put(id, new Stone(slotType, abilities));
		}
	}
	
	private void parseWeapons(Row row)
	{
		final NamedNodeMap attributes = row.node().getAttributes();
		final int normal = parseInteger(attributes, "normal", 0);
		final int special = parseInteger(attributes, "special", 0);
		if ((normal < 0) || (normal > 2) || (special < 0) || (special > 1) || ((normal + special) == 0))
		{
			throw new IllegalArgumentException("slot count " + normal + " normal, " + special + " special");
		}
		
		final Slots slots = new Slots(normal, special, parseBoolean(attributes, "free", false));
		final List<Integer> ids = new ArrayList<>();
		final List<Integer> unknown = new ArrayList<>();
		for (String part : row.node().getTextContent().trim().split("\\s+"))
		{
			final String[] range = part.split("-", 2);
			final int first = Integer.parseInt(range[0]);
			final int last = range.length == 1 ? first : Integer.parseInt(range[1]);
			if ((last < first) || ((last - first) > 10000))
			{
				throw new IllegalArgumentException("bad range " + part);
			}
			for (int id = first; id <= last; id++)
			{
				(ItemData.getInstance().getTemplate(id) == null ? unknown : ids).add(id);
			}
		}
		
		if (!unknown.isEmpty())
		{
			LOGGER.warning(getClass().getSimpleName() + ": Skipped " + unknown.size() + " unknown item ids of a weapons row in " + row.file() + ", first: " + unknown.subList(0, Math.min(5, unknown.size())));
		}
		
		for (int id : ids)
		{
			if (keep("rune slots of item " + id, row.file()))
			{
				_weapons.put(id, slots);
			}
		}
	}
	
	private static int item(int id)
	{
		if (ItemData.getInstance().getTemplate(id) == null)
		{
			throw new IllegalArgumentException("unknown item " + id);
		}
		return id;
	}
	
	private static int positive(int value, String what)
	{
		if (value < 1)
		{
			throw new IllegalArgumentException(what + " " + value + " is below 1");
		}
		return value;
	}
	
	/** @return the ability, or {@code null} */
	public Ability getAbility(int id)
	{
		return _abilities.get(id);
	}
	
	/** @return the rune this item is, or {@code null} */
	public Stone getStone(int itemId)
	{
		return _stones.get(itemId);
	}
	
	/** @return the item id of the rune that holds this ability for this slot type, or 0 */
	public int getStoneId(int slotType, int abilityId)
	{
		for (Map.Entry<Integer, Stone> stone : _stones.entrySet())
		{
			if ((stone.getValue().slotType() == slotType) && stone.getValue().abilities().contains(abilityId))
			{
				return stone.getKey();
			}
		}
		return 0;
	}
	
	/** @return the weapon's slots, or {@code null} for none */
	public Slots getSlots(int itemId)
	{
		return _weapons.get(itemId);
	}
	
	/**
	 * @param grade the weapon's grade
	 * @param type what is being done
	 * @param slot 1 and 2 the normal slots, 3 the special slot
	 * @return the items to pay, empty if the data names none
	 */
	public List<ItemHolder> getFee(CrystalType grade, FeeType type, int slot)
	{
		return _fees.getOrDefault(grade, Map.of()).getOrDefault(type.name() + slot, List.of());
	}
	
	public static EnsoulData getInstance()
	{
		return SingletonHolder.INSTANCE;
	}
	
	private static class SingletonHolder
	{
		protected static final EnsoulData INSTANCE = new EnsoulData();
	}
}
