package org.l2jmobius.gameserver.fermata.drops;

import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.fermata.drops.FermataDropTable.Category;
import org.l2jmobius.gameserver.fermata.drops.FermataDropTable.Item;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0007}: one attackable monster template's bounded drop table. It carries template data only: chances, quantity ranges and rolls. It never reveals a live spoil or seed state, and the level-gap penalty stays server-side.
 */
public class NpcDrops extends FermataServerPacket
{
	public static final int MAX_CATEGORIES = 64;
	public static final int MAX_ITEMS_TOTAL = 256;
	
	private final int _npcId;
	private final List<Category> _categories;
	
	public NpcDrops(NpcTemplate template)
	{
		super(0x0007);
		_npcId = template.getId();
		_categories = bound(FermataDropTable.of(template));
	}
	
	/** Applies the documented bounds in table order; the reply stops at {@link #MAX_CATEGORIES} categories or {@link #MAX_ITEMS_TOTAL} items and is never split. */
	private static List<Category> bound(List<Category> categories)
	{
		final List<Category> result = new ArrayList<>(Math.min(MAX_CATEGORIES, categories.size()));
		int total = 0;
		for (Category category : categories)
		{
			if ((result.size() == MAX_CATEGORIES) || (total == MAX_ITEMS_TOTAL))
			{
				break;
			}
			
			final int room = Math.min(category.items().size(), MAX_ITEMS_TOTAL - total);
			result.add(room == category.items().size() ? category : new Category(category.group(), category.chance(), category.rolls(), category.items().subList(0, room)));
			total += room;
		}
		
		return result;
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeInt(_npcId);
		buffer.writeShort(_categories.size());
		for (Category category : _categories)
		{
			buffer.writeByte(category.group());
			buffer.writeInt(FermataDropTable.millionths(category.chance()));
			buffer.writeByte(category.rolls());
			buffer.writeShort(category.items().size());
			for (Item item : category.items())
			{
				buffer.writeInt(item.itemId());
				buffer.writeInt(item.min());
				buffer.writeInt(item.max());
				buffer.writeInt(FermataDropTable.millionths(item.chance()));
			}
		}
	}
}
