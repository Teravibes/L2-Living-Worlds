package org.l2jmobius.gameserver.data.xml;

import java.util.HashMap;
import java.util.Map;
import org.l2jmobius.gameserver.model.item.ItemTemplate;

/** Catalog boundary only; all storage calculations and mutations use the built core. */
public final class ItemData
{
	private static final ItemData INSTANCE = new ItemData();
	public static final Map<Integer, ItemTemplate> items = new HashMap<>();
	public static java.util.function.IntConsumer lookup = id -> { };
	public static ItemData getInstance() { return INSTANCE; }
	public ItemTemplate getTemplate(int id) { lookup.accept(id); return items.get(id); }
	public ItemTemplate[] getAllItems() { return items.values().toArray(ItemTemplate[]::new); }
}
