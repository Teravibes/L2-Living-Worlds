package org.l2jmobius.gameserver.fermata;

import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0000}: the client's capability advertisement, sent once right before EnterWorld.
 */
public class RequestFermataClientCapabilities extends ClientPacket
{
	public static final int PAYLOAD_LENGTH = 8;
	
	private int _protocolRevision;
	private int _capabilities;
	
	@Override
	protected void readImpl()
	{
		_protocolRevision = readInt();
		_capabilities = readInt();
	}
	
	@Override
	protected void runImpl()
	{
		final GameClient client = getClient();
		final int granted = FermataProtocol.negotiate(_protocolRevision, _capabilities);
		if (!client.negotiateFermataCapabilities(granted))
		{
			// A second advertisement in one entering cycle.
			client.closeNow();
			return;
		}
		
		client.sendPacket(new FermataServerCapabilities(granted));
	}
}
