package org.l2jmobius.gameserver.fermata.crafting;

import java.util.List;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.fermata.crafting.FermataCraftingCatalog.Material;
import org.l2jmobius.gameserver.fermata.crafting.FermataCraftingCatalog.Row;
import org.l2jmobius.gameserver.fermata.crafting.FermataCraftingCatalog.Snapshot;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x001C}: one bounded page of the crafting planner's recipe catalogue.
 */
public class CraftingCatalog extends FermataServerPacket
{
	public static final int STATUS_PAGE = 0;
	public static final int STATUS_UNAVAILABLE = 1;
	public static final int STATUS_UNCHANGED = 2;
	
	private final int _request;
	private final int _status;
	private final int _revision;
	private final int _recipeTotal;
	private final int _page;
	private final int _pageCount;
	private final List<Row> _rows;
	
	private CraftingCatalog(int request, int status, int revision, int recipeTotal, int page, int pageCount, List<Row> rows)
	{
		super(0x001C);
		_request = request;
		_status = status;
		_revision = revision;
		_recipeTotal = recipeTotal;
		_page = page;
		_pageCount = pageCount;
		_rows = rows;
	}
	
	public static CraftingCatalog page(int request, Snapshot catalog, int page)
	{
		return new CraftingCatalog(request, STATUS_PAGE, catalog.revision(), catalog.recipeTotal(), page, catalog.pageCount(), catalog.page(page));
	}
	
	/**
	 * Answers a first-page request whose known revision is still current; it carries no rows.
	 * @param request the request token
	 * @param catalog the current catalogue
	 * @return the packet
	 */
	public static CraftingCatalog unchanged(int request, Snapshot catalog)
	{
		return new CraftingCatalog(request, STATUS_UNCHANGED, catalog.revision(), catalog.recipeTotal(), 0, catalog.pageCount(), List.of());
	}
	
	public static CraftingCatalog unavailable(int request)
	{
		return new CraftingCatalog(request, STATUS_UNAVAILABLE, 0, 0, 0, 0, List.of());
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeShort(_request);
		buffer.writeByte(_status);
		buffer.writeInt(_revision);
		buffer.writeShort(_recipeTotal);
		buffer.writeShort(_page);
		buffer.writeShort(_pageCount);
		buffer.writeShort(_rows.size());
		for (Row row : _rows)
		{
			buffer.writeInt(row.recipeId());
			buffer.writeInt(row.scrollItemId());
			buffer.writeInt(row.productItemId());
			buffer.writeLong(row.productCount());
			buffer.writeByte(row.successRate());
			buffer.writeByte(row.level());
			buffer.writeByte(row.flags());
			buffer.writeInt(row.mpCost());
			buffer.writeByte(row.materials().size());
			for (Material material : row.materials())
			{
				buffer.writeInt(material.itemId());
				buffer.writeLong(material.count());
			}
		}
	}
}
