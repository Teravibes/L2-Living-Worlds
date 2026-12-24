package org.l2jmobius.gameserver.fermata.companion.wire;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/**
 * The Interlude client's {@code 0xC5} FlyToLocation, which this Mobius branch does not carry: plays a rush, pull or dart from the mover's old position. Classic clients get their own {@code 0xD4} form (see P110GameplayPackets).
 */
public final class FlyToLocation extends ServerPacket
{
	public enum FlyType
	{
		THROW_UP(0),
		THROW_HORIZONTAL(1),
		DUMMY(2),
		CHARGE(3),
		// The two push looks exist on Classic only: Interlude clients are sent THROW_HORIZONTAL.
		PUSH_HORIZONTAL(4),
		PUSH_DOWN_HORIZONTAL(7);
		
		private final int _classicId;
		
		FlyType(int classicId)
		{
			_classicId = classicId;
		}
		
		public int classicId()
		{
			return _classicId;
		}
	}
	
	private final int _objectId;
	private final int _x;
	private final int _y;
	private final int _z;
	private final int _destX;
	private final int _destY;
	private final int _destZ;
	private final FlyType _type;
	private final int _speed;
	private final int _delay;
	private final int _animationSpeed;
	
	public FlyToLocation(Creature creature, int destX, int destY, int destZ, FlyType type)
	{
		this(creature, destX, destY, destZ, type, 0, 0, 0);
	}
	
	/** The speed, delay and animation speed reach Classic clients only: the Interlude packet has no room for them. */
	public FlyToLocation(Creature creature, int destX, int destY, int destZ, FlyType type, int speed, int delay, int animationSpeed)
	{
		_speed = speed;
		_delay = delay;
		_animationSpeed = animationSpeed;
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
		buffer.writeInt(_type.ordinal() > FlyType.CHARGE.ordinal() ? FlyType.THROW_HORIZONTAL.ordinal() : _type.ordinal());
	}
	
	/** The Classic 110 body: the same fields, then speed, delay and animation speed. */
	public void writeClassic(WritableBuffer buffer)
	{
		buffer.writeByte(0xD4);
		buffer.writeInt(_objectId);
		buffer.writeInt(_destX);
		buffer.writeInt(_destY);
		buffer.writeInt(_destZ);
		buffer.writeInt(_x);
		buffer.writeInt(_y);
		buffer.writeInt(_z);
		buffer.writeInt(_type.classicId());
		buffer.writeInt(_speed);
		buffer.writeInt(_delay);
		buffer.writeInt(_animationSpeed);
	}
}
