package org.l2jmobius.loginserver.network.protocol.classic110;

import org.l2jmobius.commons.network.Connection;
import org.l2jmobius.loginserver.LoginController;
import org.l2jmobius.loginserver.network.LoginClient;

/** A login connection accepted on the Classic P110 listener. */
public final class P110LoginClient extends LoginClient
{
	private volatile int _selectedGameServer = -1;

	public P110LoginClient(Connection<LoginClient> connection)
	{
		super(connection);
	}

	public void allowGameServer(int serverId)
	{
		setJoinedGS(true);
		_selectedGameServer = serverId;
	}

	public boolean permitsGameServer(int serverId)
	{
		return (serverId >= 0) && (_selectedGameServer == serverId);
	}

	@Override
	public void onDisconnection()
	{
		if (_selectedGameServer < 0)
		{
			LoginController.getInstance().removeAuthedLoginClient(getAccount(), this);
		}
	}
}
