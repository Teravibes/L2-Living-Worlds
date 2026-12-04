package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.GetOffVehicle;
import org.l2jmobius.gameserver.network.serverpackets.GetOnVehicle;
import org.l2jmobius.gameserver.network.serverpackets.MoveToLocationInVehicle;
import org.l2jmobius.gameserver.network.serverpackets.ServerObjectInfo;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;
import org.l2jmobius.gameserver.network.serverpackets.StopMoveInVehicle;
import org.l2jmobius.gameserver.network.serverpackets.VehicleDeparture;
import org.l2jmobius.gameserver.network.serverpackets.VehicleInfo;
import org.l2jmobius.gameserver.network.serverpackets.VehicleStarted;

/** Boat and static-object packets: the Classic 2.5 bodies equal the native ones, only the opcodes differ. */
final class P110VehiclePackets
{
	private P110VehiclePackets()
	{
	}

	/** Copies the native body under the Classic opcode (D/DDDD/DDD fields compared against the Zaken writers). */
	static void write(ServerPacket packet, GameClient client, WritableBuffer buffer) throws Exception
	{
		final int opcode = switch (packet)
		{
			case VehicleInfo ignored -> 0x60; // D boat, DDD location, D heading
			case VehicleDeparture ignored -> 0x6C; // D boat, D move speed, D rotation speed, DDD destination
			case VehicleStarted ignored -> 0xC0; // D boat, D state
			case GetOnVehicle ignored -> 0x6E; // D player, D boat, DDD in-boat position
			case GetOffVehicle ignored -> 0x6F; // D player, D boat, DDD world position
			case MoveToLocationInVehicle ignored -> 0x7E; // D player, D boat, DDD destination, DDD origin
			case StopMoveInVehicle ignored -> 0x7F; // D player, D boat, DDD in-boat position, D heading
			case ServerObjectInfo ignored -> 0x92; // D, D, S, D, DDD, D, FFFF, DD, DD
			default -> throw new IllegalArgumentException("Not a vehicle packet: " + packet.getClass().getName());
		};
		P110GameplayPackets.copy(packet, client, buffer, opcode);
	}
}
