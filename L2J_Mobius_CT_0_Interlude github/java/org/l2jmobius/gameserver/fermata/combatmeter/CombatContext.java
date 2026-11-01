package org.l2jmobius.gameserver.fermata.combatmeter;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0104}: the once-per-world archive owner, independent of subscription. It contains no combat data and creates no recorder, service state, scheduled work or archive I/O.
 */
public final class CombatContext extends FermataServerPacket
{
	public static final int OPCODE = 0x0104;
	private final byte[] _server;
	private final int _character;
	
	private CombatContext(byte[] server, int character)
	{
		super(OPCODE);
		_server = server;
		_character = character;
	}
	
	public static void ready(GameClient client)
	{
		if (!admitted(client))
		{
			return;
		}
		final byte[] server = CombatService.serverIdentity();
		final int character = client.getPlayer().getObjectId();
		if ((server != null) && (character > 0))
		{
			client.sendPacket(new CombatContext(server, character));
		}
	}
	
	private static boolean admitted(GameClient client)
	{
		if ((client == null) || (client.getConnectionState() != ConnectionState.IN_GAME) || client.isDetached() || !client.isConnected() || !client.hasFermataCapability(CombatService.CAPABILITY))
		{
			return false;
		}
		final Player player = client.getPlayer();
		return (player != null) && (player.getClient() == client);
	}
	
	@Override
	protected boolean write(GameClient client, WritableBuffer buffer)
	{
		// A queued world-entry notification cannot select another character after logout. An empty packet is dropped without advancing the cipher.
		if (!admitted(client) || (client.getPlayer().getObjectId() != _character))
		{
			return true;
		}
		return super.write(client, buffer);
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeByte(1);
		buffer.writeBytes(_server);
		buffer.writeInt(_character);
	}
}
