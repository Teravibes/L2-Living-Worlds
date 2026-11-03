package org.l2jmobius.gameserver.fermata.combatmeter;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;

/** Authenticated observer ownership. Only this bounded worker drains capture queues or encodes
 * telemetry. Gameplay hooks never take the service lock, send packets or do persistence work.
 * The capability is offered only while EnableCombatMeter is on with a valid server UUID.
 */
public final class CombatService
{
	public static final int CAPABILITY = FermataProtocol.COMBAT_METER;
	
	private static final class Holder
	{
		static final CombatService INSTANCE = new CombatService();
	}
	
	private final IdentityHashMap<CombatScope, Feed> _feeds = new IdentityHashMap<>();
	private ScheduledFuture<?> _timer;
	
	/** One lazy per-connection object; the outbox survives Off/On generations. */
	public static final class State
	{
		final GameClient _client;
		final CombatOutbox _outbox = new CombatOutbox();
		long _nonce, _lastSubscribe;
		boolean _membershipRetry;
		Observer _observer;
		
		State(GameClient client)
		{
			_client = client;
		}
	}
	
	private static final class Feed
	{
		final CombatScope _scope;
		final ScopePrefix _prefix = new ScopePrefix();
		final ArrayList<Observer> _observers = new ArrayList<>(9);
		final long[] _rows = new long[64 * CaptureQueue.FIELDS];
		final byte[] _server;
		final long _anchor, _started;
		long _lastProgress = System.nanoTime();
		
		Feed(CombatScope scope, byte[] server, long anchor, long started)
		{
			_scope = scope;
			_server = server;
			_anchor = anchor;
			_started = started;
		}
		
		long elapsed()
		{
			return Math.max(0, (System.nanoTime() - _started) / 1_000_000);
		}
		
		int drain()
		{
			int count = _scope.queue().drain(_rows, 64);
			if (count != 0)
			{
				_prefix.accept(_rows, count, _scope);
				_lastProgress = System.nanoTime();
			}
			return count;
		}
	}
	
	private static final class Observer
	{
		final State _owner;
		final Player _player;
		final Feed _feed;
		final long _nonce, _started = System.nanoTime();
		final ArrayDeque<CombatOutbox.Lease> _deferred = new ArrayDeque<>();
		byte[] _snapshot;
		int _offset;
		
		Observer(State owner, Player player, Feed feed, byte[] snapshot)
		{
			_owner = owner;
			_player = player;
			_feed = feed;
			_nonce = owner._nonce;
			_snapshot = snapshot;
		}
		
		void releaseSnapshot()
		{
			if (_snapshot != null)
			{
				_snapshot = null;
				ScopeBudget.release(SubscriptionWire.MAX_SNAPSHOT_BYTES);
			}
		}
	}
	
	private static boolean admitted(GameClient client)
	{
		return client != null && client.getConnectionState() == ConnectionState.IN_GAME && !client.isDetached() && client.isConnected() && client.hasFermataCapability(CAPABILITY) && client.getPlayer() != null && client.getPlayer().getClient() == client;
	}
	
	private static boolean eligible(Player player)
	{
		return player != null && !player.isInDuel() && !player.isInOlympiadMode();
	}
	
	public static void receive(GameClient client, SubscriptionWire.Request request)
	{
		if (!admitted(client))
		{
			return;
		}
		State state = client.getCombatMeterState();
		if (!request.subscribe())
		{
			if (state != null && state._nonce == request.nonce())
			{
				Holder.INSTANCE.unsubscribe(state);
			}
			return;
		}
		if (state == null)
		{
			state = new State(client);
			client.setCombatMeterState(state);
		}
		Holder.INSTANCE.subscribe(state, request.nonce());
	}
	
	/** Revoke before any world/player/capability teardown. Off has no singleton/worker cost. */
	public static void disconnect(GameClient client)
	{
		final State state = client.getCombatMeterState();
		if (state != null)
		{
			Holder.INSTANCE.unsubscribe(state);
		}
	}
	
	public static void malformed(GameClient client)
	{
		final State state = client.getCombatMeterState();
		if (state != null)
		{
			Holder.INSTANCE.fail(state, 2);
		}
	}
	
	private void subscribe(State state, long nonce)
	{
		final Player player = state._client.getPlayer();
		if (player == null)
		{
			return;
		}
		final var party = player.getParty();
		// Membership locks precede the service lock. Cleanup/capture never take these locks
		// while holding the service lock, so a party transition cannot deadlock admission.
		synchronized (party == null ? player : party)
		{
			subscribeLocked(state, nonce, player, party);
		}
	}
	
	private synchronized void subscribeLocked(State state, long nonce, Player expected, org.l2jmobius.gameserver.model.groups.Party party)
	{
		if (nonce <= state._nonce || !admitted(state._client))
		{
			return;
		}
		final boolean membershipRetry = state._membershipRetry;
		state._membershipRetry = false;
		detach(state, false, 0);
		state._nonce = nonce;
		final long now = System.nanoTime();
		if (!membershipRetry && state._lastSubscribe != 0 && now - state._lastSubscribe < 100_000_000L)
		{
			refuse(state, 3);
			return;
		}
		state._lastSubscribe = now;
		final Player player = state._client.getPlayer();
		if (player != expected || player.getParty() != party)
		{
			refuse(state, 4);
			return;
		}
		if (!eligible(player))
		{
			refuse(state, 1);
			return;
		}
		final byte[] server = serverIdentity();
		if (server == null)
		{
			refuse(state, 4);
			return;
		}
		CombatScope scope = CombatScope.scope(player);
		Feed feed = scope == null ? null : _feeds.get(scope);
		if (scope != null && (feed == null || scope.queue().isClosed()))
		{
			refuse(state, 4);
			return;
		}
		if (feed == null)
		{
			final long start = System.nanoTime(), _anchor = System.currentTimeMillis();
			scope = CombatScope.openAuthorizedLocked(player, party, () -> Math.max(0, (System.nanoTime() - start) / 1_000_000));
			if (scope == null)
			{
				refuse(state, 2);
				return;
			}
			feed = new Feed(scope, server, _anchor, start);
			_feeds.put(scope, feed);
			try
			{
				feed.drain();
			}
			catch (RuntimeException error)
			{
				stop(feed, 2);
				refuse(state, 4);
				return;
			}
		}
		if (feed._observers.size() >= CombatScope.MAX_MEMBERS || !ScopeBudget.claim(SubscriptionWire.MAX_SNAPSHOT_BYTES))
		{
			cleanup(feed);
			refuse(state, 2);
			return;
		}
		final Observer observer;
		try
		{
			observer = new Observer(state, player, feed, feed._prefix.snapshot(feed._server, feed._anchor));
		}
		catch (RuntimeException error)
		{
			ScopeBudget.release(SubscriptionWire.MAX_SNAPSHOT_BYTES);
			cleanup(feed);
			refuse(state, 4);
			return;
		}
		state._observer = observer;
		feed._observers.add(observer);
		feed._scope.repeatCoverage();
		if (!flush(observer))
		{
			detach(state, true, 1);
			return;
		}
		if (_timer == null)
		{
			_timer = ThreadPool.scheduleAtFixedRate(this::tick, 50, 50);
			if (_timer == null)
			{
				stop(feed, 2);
			}
		}
	}
	
	/** The one call for every connection end: disconnect, character change or detach. */
	public static void connectionEnded(GameClient client)
	{
		disconnect(client);
		SharedReportService.disconnect(client);
	}
	
	public static boolean configured()
	{
		return serverIdentity() != null;
	}
	
	static byte[] serverIdentity()
	{
		if (!FermataConfig.ENABLE_COMBAT_METER)
		{
			return null;
		}
		try
		{
			final String text = FermataConfig.COMBAT_METER_SERVER_UUID;
			final UUID id = UUID.fromString(text);
			if (text.length() != 36 || !id.toString().equalsIgnoreCase(text) || (id.getMostSignificantBits() == 0 && id.getLeastSignificantBits() == 0))
			{
				return null;
			}
			return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
		}
		catch (RuntimeException invalid)
		{
			return null;
		}
	}
	
	private void refuse(State state, int reason)
	{
		final var lease = state._outbox.reserve(SubscriptionWire.refused(state._nonce, reason), true);
		if (lease != null)
		{
			lease.enqueue(state._client::sendPacket);
		}
	}
	
	private synchronized void unsubscribe(State state)
	{
		detach(state, false, 0);
	}
	
	private synchronized void fail(State state, int reason)
	{
		detach(state, true, reason);
	}
	
	private void detach(State state, boolean terminal, int reason)
	{
		final Observer observer = state._observer;
		state._observer = null;
		state._outbox.cancel();
		if (observer == null)
		{
			return;
		}
		observer.releaseSnapshot();
		observer._deferred.clear();
		observer._feed._observers.remove(observer);
		if (terminal && reason == 0)
		{
			state._membershipRetry = true;
		}
		if (terminal && admitted(state._client))
		{
			final var lease = state._outbox.reserve(SubscriptionWire.stopped(observer._nonce, observer._feed._scope.epoch(), reason), true);
			if (lease != null)
			{
				lease.enqueue(state._client::sendPacket);
			}
		}
		cleanup(observer._feed);
	}
	
	private void cleanup(Feed feed)
	{
		if (!feed._observers.isEmpty())
		{
			return;
		}
		_feeds.remove(feed._scope);
		feed._scope.close();
		if (_feeds.isEmpty() && _timer != null)
		{
			_timer.cancel(false);
			_timer = null;
		}
	}
	
	private void stop(Feed feed, int reason)
	{
		for (var observer : new ArrayList<>(feed._observers))
		{
			detach(observer._owner, true, reason);
		}
		cleanup(feed);
	}
	
	private static boolean flush(Observer observer)
	{
		if (observer._snapshot != null)
		{
			if (System.nanoTime() - observer._started > 2_000_000_000L)
			{
				return false;
			}
			while (observer._offset < observer._snapshot.length)
			{
				final byte[] fragment = SubscriptionWire.fragment(observer._nonce, observer._feed._scope.epoch(), observer._snapshot, observer._offset);
				final var lease = observer._owner._outbox.reserve(fragment, false);
				if (lease == null)
				{
					return true; // Wait for bounded writer credits; no extra tail copy.
				}
				observer._offset += Math.min(SubscriptionWire.CHUNK_BYTES, observer._snapshot.length - observer._offset);
				lease.enqueue(observer._owner._client::sendPacket);
			}
			observer.releaseSnapshot();
		}
		while (!observer._deferred.isEmpty())
		{
			observer._deferred.removeFirst().enqueue(observer._owner._client::sendPacket);
		}
		return true;
	}
	
	private synchronized void tick()
	{
		for (Feed feed : new ArrayList<>(_feeds.values()))
		{
			try
			{
				for (Observer observer : new ArrayList<>(feed._observers))
				{
					if (!admitted(observer._owner._client) || observer._owner._client.getPlayer() != observer._player)
					{
						detach(observer._owner, false, 0);
					}
					else if (!eligible(observer._player))
					{
						detach(observer._owner, true, 2);
					}
					else if (!flush(observer))
					{
						detach(observer._owner, true, 1);
					}
				}
				if (feed._observers.isEmpty())
				{
					cleanup(feed);
					continue;
				}
				final CaptureQueue queue = feed._scope.queue();
				// A watermark reserves in the same MPSC order as HP results, never a guessed
				// empty-queue time. A stalled producer cannot be skipped by this drain.
				queue.offer(feed.elapsed(), 8, 0, 0, 0, 0, 0, 0, 0, 0);
				for (int batch = 0; batch < 8; batch++)
				{
					final int count = feed.drain();
					if (count == 0)
					{
						break;
					}
					for (Observer observer : new ArrayList<>(feed._observers))
					{
						final byte[] body = SubscriptionWire.telemetry(observer._nonce, feed._scope.epoch(), feed._rows, count, feed._scope);
						final var lease = observer._owner._outbox.reserve(body, false);
						if (lease == null)
						{
							detach(observer._owner, true, 1);
							continue;
						}
						if (observer._snapshot == null)
						{
							lease.enqueue(observer._owner._client::sendPacket);
						}
						else
						{
							observer._deferred.addLast(lease);
						}
					}
				}
				if (queue.reservedCount() != queue.drainedCount() && System.nanoTime() - feed._lastProgress > 250_000_000L)
				{
					queue.close(CaptureQueue.Stop.PRODUCER_STALLED);
				}
				if (queue.isClosed())
				{
					stop(feed, queue.stopReason() == CaptureQueue.Stop.SCOPE_CHANGE ? 0 : 1);
				}
			}
			catch (RuntimeException failure)
			{
				stop(feed, 2);
			}
		}
	}
}
