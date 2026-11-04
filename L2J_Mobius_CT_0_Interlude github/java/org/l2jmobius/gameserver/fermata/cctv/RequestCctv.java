package org.l2jmobius.gameserver.fermata.cctv;

import org.l2jmobius.gameserver.fermata.spectate.SpectateManager;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x001B}: a revision-one, capability-gated CCTV control or leased camera sample. Any malformed request closes the connection. A request carries no player identity: it applies to the sender's own lease or windows.
 */
public class RequestCctv extends ClientPacket
{
	private CctvWire.Request _request;

	@Override
	protected void readImpl()
	{
		final int length = remaining();
		if ((length < CctvWire.MIN_PAYLOAD) || (length > CctvWire.MAX_PAYLOAD) || (readByte() != 1))
		{
			getClient().closeNow();
			return;
		}

		final byte[] body = new byte[length - 1];
		readBytes(body);
		try
		{
			_request = CctvWire.request(body);
		}
		catch (IllegalArgumentException e)
		{
			getClient().closeNow();
		}
	}

	@Override
	protected void runImpl()
	{
		if (_request != null)
		{
			SpectateManager.cctvRequest(getClient(), _request);
		}
	}
}
