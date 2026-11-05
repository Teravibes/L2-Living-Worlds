package org.l2jmobius.gameserver.fermata.companion.wire;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/**
 * The Interlude client's {@code 0xC5} FlyToLocation, which this Mobius branch does not carry: plays a rush, pull or dart from the mover's old position.
 */
public final class FlyToLocation extends ServerPacket
{
	public enum FlyType
	{
		THROW_UP,
		THROW_HORIZONTAL,
		DUMMY,
		CHARGE
	}
	
	private final int _objectId;
	private final int _x;
	private final int _y;
	private final int _z;
	private final int _destX;
	private final int _destY;
	private final int _destZ;
	private final FlyType _type;
	
	public FlyToLocation(Creature creature, int destX, int destY, int destZ, FlyType type)
	{
		_objectId = creature.getObjectId();
		_x = creature.getX();
		_y = creature.getY();
		_z = creature.getZ();
		_destX = destX;
		_destY = destY;
		_destZ = destZ;
		_type = type;
	}
	
	@Override
	protected void writeImpl(GameClient client, WritableBuffer buffer) throws Exception
	{
		buffer.writeByte(0xC5);
		buffer.writeInt(_objectId);
		buffer.writeInt(_destX);
		buffer.writeInt(_destY);
		buffer.writeInt(_destZ);
		buffer.writeInt(_x);
		buffer.writeInt(_y);
		buffer.writeInt(_z);
		buffer.writeInt(_type.ordinal());
	}
}
