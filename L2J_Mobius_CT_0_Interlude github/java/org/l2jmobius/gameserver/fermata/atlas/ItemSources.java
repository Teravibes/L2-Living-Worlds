package org.l2jmobius.gameserver.fermata.atlas;

import java.util.List;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.fermata.atlas.FermataAtlasCatalog.DropSource;
import org.l2jmobius.gameserver.fermata.atlas.FermataAtlasCatalog.ShopSource;
import org.l2jmobius.gameserver.fermata.drops.FermataDropTable;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0010}: bounded drop, shop and recipe sources of one static item. Chances are before the level-gap penalty.
 */
public class ItemSources extends FermataServerPacket
{
	private final int _revision;
	private final int _itemId;
	private final List<DropSource> _drops;
	private final List<ShopSource> _shops;
	private final List<Integer> _recipes;
	
	public ItemSources(FermataAtlasCatalog catalog, int itemId)
	{
		super(0x0010);
		_revision = catalog.revision();
		_itemId = itemId;
		_drops = catalog.dropSources(itemId);
		_shops = catalog.shopSources(itemId);
		_recipes = catalog.recipeSources(itemId);
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeInt(_revision);
		buffer.writeInt(_itemId);
		buffer.writeShort(_drops.size());
		for (DropSource row : _drops)
		{
			buffer.writeInt(row.npcId());
			buffer.writeByte(row.group());
			buffer.writeInt(FermataDropTable.millionths(row.categoryChance()));
			buffer.writeInt(FermataDropTable.millionths(row.itemChance()));
			buffer.writeByte(row.rolls());
			buffer.writeInt(row.min());
			buffer.writeInt(row.max());
		}
		
		buffer.writeShort(_shops.size());
		for (ShopSource row : _shops)
		{
			buffer.writeInt(row.npcId());
			buffer.writeInt(row.price());
		}
		
		buffer.writeShort(_recipes.size());
		for (int recipe : _recipes)
		{
			buffer.writeInt(recipe);
		}
	}
}
