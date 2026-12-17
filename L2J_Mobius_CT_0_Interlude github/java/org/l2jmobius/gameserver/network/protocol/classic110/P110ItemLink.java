package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.item.holders.ItemInfo;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Classic RequestExRqItemLink (D0:1E, int object id): the player clicked an item link in chat. Only items published by
 * a chat line (Say2) are answered, with ExRpItemLink (FE:6D) carrying the Classic item layout.
 */
final class P110ItemLink extends ClientPacket
{
	private int _objectId;
	
	@Override
	protected void readImpl()
	{
		_objectId = readInt();
	}
	
	@Override
	protected void runImpl()
	{
		if ((getPlayer() == null) || (_objectId <= 0))
		{
			return;
		}
		
		final WorldObject object = World.getInstance().findObject(_objectId);
		if ((object instanceof Item item) && item.isPublished())
		{
			getClient().sendPacket(new Reply(new ItemInfo(item)));
		}
	}
	
	/** Classic ExRpItemLink (FE:6D). */
	static final class Reply extends P110ServerPacket
	{
		private final ItemInfo _item;
		
		private Reply(ItemInfo item)
		{
			_item = item;
		}
		
		@Override
		public void writeImpl(GameClient client, WritableBuffer buffer)
		{
			buffer.writeByte(0xFE);
			buffer.writeShort(0x6D);
			P110ItemPackets.writeItem(_item, buffer);
		}
	}
}
