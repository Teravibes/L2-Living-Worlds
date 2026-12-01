package org.l2jmobius.gameserver.network.protocol.classic110;

import java.security.SecureRandom;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.l2jmobius.commons.network.protocol.classic110.P110SessionCodec;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.LoginServerThread;
import org.l2jmobius.gameserver.LoginServerThread.SessionKey;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.serverpackets.CharSelectionInfo;
import org.l2jmobius.gameserver.network.serverpackets.LoginFail;

public final class P110Authentication
{
	private static final long REQUEST_TIMEOUT_MS = 10000;
	private static final ConcurrentHashMap<Long, Pending> PENDING = new ConcurrentHashMap<>();
	private static final AtomicLong NEXT_ID = new AtomicLong(new SecureRandom().nextLong());

	private record Pending(String account, GameClient client, SessionKey keys)
	{
	}

	private P110Authentication()
	{
	}

	static void request(GameClient client, P110LobbyInput.Auth auth)
	{
		if (!canAuthenticate(client) || (client.getAccountName() != null))
		{
			client.rejectClassicProtocol("Invalid P110 authentication state");
			return;
		}
		final LoginServerThread login = LoginServerThread.getInstance();
		if (!login.addGameServerLogin(auth.account(), client))
		{
			client.close(new LoginFail(LoginFail.ACOUNT_ALREADY_IN_USE));
			return;
		}
		client.setAccountName(auth.account());
		final Pending pending = new Pending(auth.account(), client, auth.keys());
		final long id = NEXT_ID.updateAndGet(previous -> previous == -1 ? 1 : previous + 1);
		PENDING.put(id, pending);
		ThreadPool.schedule(() -> expire(id, pending), REQUEST_TIMEOUT_MS);
		login.sendP110AuthRequest(P110SessionCodec.request(id, pending.account(), pending.keys().loginOkID1, pending.keys().loginOkID2, pending.keys().playOkID1, pending.keys().playOkID2));
	}

	public static void disconnected(GameClient client)
	{
		synchronized (client)
		{
			client.setProtocolOk(false);
			PENDING.entrySet().removeIf(entry -> entry.getValue().client() == client);
			if (client.getAccountName() != null)
			{
				LoginServerThread.getInstance().releaseP110Account(client.getAccountName(), client);
			}
		}
	}

	public static void handleResponse(LoginServerThread login, byte[] data)
	{
		final P110SessionCodec.Result result = P110SessionCodec.readResponse(data);
		if (result == null)
		{
			return;
		}
		final Pending pending = PENDING.get(result.id());
		if ((pending == null) || !pending.account().equals(result.account()))
		{
			return;
		}
		final GameClient client = pending.client();
		synchronized (client)
		{
			if (!PENDING.remove(result.id(), pending) || !canAuthenticate(client) || !result.account().equals(client.getAccountName()))
			{
				return;
			}
			if (!result.accepted())
			{
				deny(client);
				return;
			}
			try
			{
				final CharSelectionInfo selection = new CharSelectionInfo(pending.account(), pending.keys().playOkID1);
				client.setSessionId(pending.keys());
				client.setCharSelection(selection.getCharInfo());
				client.setConnectionState(ConnectionState.AUTHENTICATED);
				login.sendClassicPlayerInGame(pending.account());
				client.sendPacket(P110LoginSuccess.STATIC_PACKET);
				client.sendPacket(selection);
			}
			catch (RuntimeException e)
			{
				client.rejectClassicProtocol("P110 character lobby initialization failed");
			}
		}
	}

	private static boolean canAuthenticate(GameClient client)
	{
		return (client.getProtocolProfile() == ProtocolProfile.CLASSIC_110) && (client.getConnectionState() == ConnectionState.CONNECTED) && client.isProtocolOk() && client.isClassicCryptReady() && !client.isClassicProtocolRejected() && !client.isDetached() && client.isConnected();
	}

	private static void expire(long id, Pending pending)
	{
		final GameClient client = pending.client();
		synchronized (client)
		{
			if (PENDING.remove(id, pending) && canAuthenticate(client))
			{
				deny(client);
			}
		}
	}

	private static void deny(GameClient client)
	{
		client.setProtocolOk(false);
		client.close(new LoginFail(LoginFail.SYSTEM_ERROR_LOGIN_LATER));
	}
}
