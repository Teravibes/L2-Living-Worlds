package org.l2jmobius.gameserver.fermata.macro;

import java.util.List;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.player.BlockList;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Session adapter for the macro relay. Explicit sharing uses bounded worker operations; the server keeps no source, no table and no disk cache.
 */
public final class MacroSharing
{
	private static final MacroSharing INSTANCE = new MacroSharing();
	
	private final MacroShareRelay _relay = new MacroShareRelay();
	private boolean _expiryScheduled;
	
	private MacroSharing()
	{
	}
	
	private static long now()
	{
		return System.nanoTime() / 1_000_000;
	}
	
	/**
	 * Installs a fresh ownership token for this world lifetime and sends Ready. The client sends no sharing request before Ready.
	 * @param client the entering client
	 */
	public static void ready(GameClient client)
	{
		if (enabled(client))
		{
			client.setMacroSharingSession(new Object());
			client.sendPacket(new FermataMacroShare(MacroShareWire.ready()));
		}
	}
	
	public static void receive(GameClient client, MacroShareWire.Request request)
	{
		if (!enabled(client))
		{
			return;
		}
		
		final Session peer = new Session(client, client.getPlayer(), client.getMacroSharingSession());
		Session target = null;
		if (request instanceof MacroShareWire.Offer)
		{
			final Player player = findOnline(((MacroShareWire.Offer) request).recipient());
			if ((player != null) && (player.getClient() != null))
			{
				target = new Session(player.getClient(), player, player.getClient().getMacroSharingSession());
			}
		}
		
		INSTANCE.handle(peer, target, request);
	}
	
	/**
	 * Online players only: World.getInstance().getPlayer(String) falls back to a database query for an unknown name, and this runs before the offer rate limit.
	 * @param name the recipient name
	 * @return the online player, or {@code null}
	 */
	private static Player findOnline(String name)
	{
		for (Player player : World.getInstance().getPlayers())
		{
			if (player.getName().equalsIgnoreCase(name))
			{
				return player;
			}
		}
		
		return null;
	}
	
	/**
	 * Clears the volatile ownership token before taking the relay lock, so a queued old-world request cannot revive a transfer while the other teardown is still running.
	 * @param client the client leaving the world
	 */
	public static void disconnect(GameClient client)
	{
		final Object session = client.getMacroSharingSession();
		if (session != null)
		{
			client.setMacroSharingSession(null);
			INSTANCE.disconnectSession(session);
		}
	}
	
	private synchronized void disconnectSession(Object session)
	{
		deliver(_relay.disconnect(session));
	}
	
	private synchronized void handle(Session peer, Session target, MacroShareWire.Request request)
	{
		deliver(_relay.handle(peer, target, request, now()));
		armExpiry();
	}
	
	private void armExpiry()
	{
		if (_expiryScheduled)
		{
			return;
		}
		
		final long next = _relay.nextDeadline();
		if (next == Long.MAX_VALUE)
		{
			return;
		}
		
		_expiryScheduled = true;
		if (ThreadPool.schedule(this::expire, Math.max(1, next - now())) == null)
		{
			// Fail closed when the scheduler is unavailable; no immortal offers.
			_expiryScheduled = false;
			deliver(_relay.expireDue(Long.MAX_VALUE));
		}
	}
	
	private synchronized void expire()
	{
		_expiryScheduled = false;
		deliver(_relay.expireDue(now()));
		armExpiry();
	}
	
	private static void deliver(List<MacroShareRelay.Delivery> deliveries)
	{
		for (MacroShareRelay.Delivery delivery : deliveries)
		{
			final Session session = (Session) delivery.recipient();
			if (session.active())
			{
				session._client.sendPacket(new FermataMacroShare(delivery.body()));
			}
		}
	}
	
	private static boolean enabled(GameClient client)
	{
		return (client != null) && !client.isDetached() && (client.getConnectionState() == ConnectionState.IN_GAME) && (client.getPlayer() != null) && client.hasFermataCapability(FermataProtocol.ADVANCED_MACROS);
	}
	
	private static final class Session implements MacroShareRelay.Peer
	{
		final GameClient _client;
		final Player _player;
		final Object _token;
		
		Session(GameClient client, Player player, Object token)
		{
			_client = client;
			_player = player;
			_token = token;
		}
		
		@Override
		public Object session()
		{
			return _token;
		}
		
		@Override
		public int id()
		{
			return _player.getObjectId();
		}
		
		@Override
		public String name()
		{
			return _player.getName();
		}
		
		@Override
		public boolean active()
		{
			return (_token != null) && (_token == _client.getMacroSharingSession()) && enabled(_client) && (_client.getPlayer() == _player) && (_player.getClient() == _client);
		}
		
		@Override
		public boolean canReceiveFrom(MacroShareRelay.Peer other)
		{
			if (!(other instanceof Session) || !other.active() || !active())
			{
				return false;
			}
			
			final Player sender = ((Session) other)._player;
			return !_player.isChatBanned() && !_player.isJailed() && !sender.isChatBanned() && !sender.isJailed() && !BlockList.isBlocked(_player, sender);
		}
	}
}
