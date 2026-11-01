package org.l2jmobius.gameserver.fermata.atlas;

import java.util.List;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.fermata.atlas.FermataAtlasCatalog.CatalogRow;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x000F}: one bounded page of the Atlas monster catalogue.
 */
public class AtlasCatalog extends FermataServerPacket
{
	private final int _revision;
	private final int _monsterTotal;
	private final int _page;
	private final int _pageCount;
	private final List<CatalogRow> _rows;
	
	public AtlasCatalog(FermataAtlasCatalog catalog, int page)
	{
		super(0x000F);
		_revision = catalog.revision();
		_monsterTotal = catalog.monsterTotal();
		_page = page;
		_pageCount = catalog.pageCount();
		_rows = catalog.page(page);
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeInt(_revision);
		buffer.writeInt(_monsterTotal);
		buffer.writeShort(_page);
		buffer.writeShort(_pageCount);
		buffer.writeShort(_rows.size());
		for (CatalogRow row : _rows)
		{
			buffer.writeInt(row.npcId());
			buffer.writeByte(row.level());
			buffer.writeByte(row.flags());
			buffer.writeShort(row.spawnCount());
			buffer.writeInt(row.x());
			buffer.writeInt(row.y());
			buffer.writeInt(row.z());
			buffer.writeInt(row.respawnSeconds());
		}
	}
}
