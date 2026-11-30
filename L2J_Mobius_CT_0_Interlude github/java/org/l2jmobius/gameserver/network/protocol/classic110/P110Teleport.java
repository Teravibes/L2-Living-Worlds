package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.logging.Logger;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;

/** P110 activation follows native relocation and precedes the client's Appearing acknowledgement. */
public final class P110Teleport
{
	private static final Logger LOGGER = Logger.getLogger(P110Teleport.class.getName());

	private P110Teleport()
	{
	}

	public static void afterRelocation(GameClient client, int objectId, Location destination)
	{
		if ((client == null) || (client.getProtocolProfile() != ProtocolProfile.CLASSIC_110))
		{
			return;
		}
		client.sendPacket(new Activation(objectId, destination));
		LOGGER.info("P110 teleport activation: object=" + objectId + " destination=" + destination.getX() + "," + destination.getY() + "," + destination.getZ());
	}

	private static final class Activation extends P110ServerPacket
	{
		private final int _objectId;
		private final int _x;
		private final int _y;
		private final int _z;
		private final int _heading;

		private Activation(int objectId, Location destination)
		{
			_objectId = objectId;
			_x = destination.getX();
			_y = destination.getY();
			_z = destination.getZ();
			_heading = destination.getHeading();
		}

		@Override
		public void writeImpl(GameClient client, WritableBuffer buffer)
		{
			buffer.writeByte(0xFE);
			buffer.writeShort(0x14A);
			buffer.writeInt(_objectId);
			buffer.writeInt(_x);
			buffer.writeInt(_y);
			buffer.writeInt(_z);
			buffer.writeInt(0);
			buffer.writeInt(_heading);
			buffer.writeInt(0);
		}
	}
}
