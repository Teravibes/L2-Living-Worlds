package org.l2jmobius.gameserver.data.xml;

import org.l2jmobius.gameserver.model.item.ItemTemplate;

/** Supplies only the arrow catalog needed by the live inventory regression. */
public final class ItemData
{
	private static final ItemData INSTANCE = new ItemData();
	public static ItemTemplate[] items = new ItemTemplate[0];
	public static ItemData getInstance() { return INSTANCE; }
	public ItemTemplate[] getAllItems() { return items; }
}
