package org.l2jmobius.loginserver.network.protocol.classic110;

import org.l2jmobius.commons.network.base.BaseReadablePacket;
import org.l2jmobius.commons.network.protocol.classic110.P110SessionCodec;
import org.l2jmobius.loginserver.GameServerThread;
import org.l2jmobius.loginserver.LoginController;
import org.l2jmobius.loginserver.SessionKey;

/** Login-side session ownership checks for the authenticated GS/LS channel. */
public final class P110SessionExchange
{
	public static final int REQUEST = P110SessionCodec.REQUEST;

	private P110SessionExchange()
	{
	}

	public static BaseReadablePacket handleRequest(byte[] data, GameServerThread server)
	{
		final P110SessionCodec.Request request = P110SessionCodec.readRequest(data);
		if (request != null)
		{
			final SessionKey keys = new SessionKey(request.login1(), request.login2(), request.play1(), request.play2());
			final boolean accepted = LoginController.getInstance().claimP110Session(request.account(), keys, server.getServerId());
			server.sendPacket(P110SessionCodec.response(request.id(), request.account(), accepted));
		}
		return null;
	}

	public static boolean matches(SessionKey stored, SessionKey request)
	{
		return (stored != null) && (request != null) && (stored.getLoginOkID1() == request.getLoginOkID1()) && (stored.getLoginOkID2() == request.getLoginOkID2()) && (stored.getPlayOkID1() == request.getPlayOkID1()) && (stored.getPlayOkID2() == request.getPlayOkID2());
	}
}
