package org.l2jmobius.gameserver.fermata.partyloot;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Event-driven, at most nine subscribers per party. No polling and no inventory work.
 */
public final class LootService
{
	private final PartyLootLedger _owner;
	private final ConcurrentHashMap<GameClient, Subscription> _subscribers = new ConcurrentHashMap<>();
	
	LootService(PartyLootLedger owner)
	{
		_owner = owner;
	}
	
	public static void request(GameClient client, LootWire.Request request)
	{
		if (!client.partyLootBudget().admit(System.nanoTime()))
		{
			return;
		}
		
		if (client.isDetached() || (client.getConnectionState() != ConnectionState.IN_GAME) || !client.hasFermataCapability(FermataProtocol.PARTY_LOOT))
		{
			return;
		}
		
		final Player player = client.getPlayer();
		final Party party = player == null ? null : player.getParty();
		if ((party == null) || (player.getClient() != client) || !party.getMembers().contains(player))
		{
			disconnect(client);
			client.sendPacket(new PartyLootReply(LootWire.end(request.token(), 0, LootWire.Status.DENIED)));
			return;
		}
		
		final PartyLootLedger owner = party.lootLedger();
		final Ledger ledger = owner == null ? null : owner.ledger();
		if (ledger == null)
		{
			client.sendPacket(new PartyLootReply(LootWire.end(request.token(), 0, LootWire.Status.UNAVAILABLE)));
			return;
		}
		
		final LootWire.Operation operation = request.operation();
		if (operation instanceof LootWire.Open)
		{
			disconnect(client);
			owner.service().open(client, request.token());
			return;
		}
		
		final Subscription subscription = client.getPartyLoot();
		if ((subscription == null) || (subscription._owner != owner) || (subscription._token != request.token()))
		{
			return;
		}
		
		if ((ledger.generation() != request.generation()) && !((operation instanceof LootWire.Close) && (request.generation() == 0)))
		{
			return;
		}
		
		synchronized (subscription)
		{
			if (!subscription.authorized())
			{
				subscription.close();
				return;
			}
			
			if (operation instanceof LootWire.Close)
			{
				subscription.close();
			}
			else if (operation instanceof LootWire.Acknowledge)
			{
				subscription.acknowledge((LootWire.Acknowledge) operation);
			}
			else if (operation instanceof LootWire.Details)
			{
				subscription.details((LootWire.Details) operation);
			}
		}
	}
	
	private synchronized void open(GameClient client, long token)
	{
		if (_subscribers.size() >= 9)
		{
			return;
		}
		
		final Subscription subscription = new Subscription(this, client, token);
		_subscribers.put(client, subscription);
		client.setPartyLoot(subscription);
		subscription.wake();
	}
	
	public static void disconnect(GameClient client)
	{
		final Subscription subscription = client.getPartyLoot();
		if (subscription != null)
		{
			subscription.close();
		}
	}
	
	void leave(GameClient client)
	{
		if (client != null)
		{
			final Subscription subscription = _subscribers.get(client);
			if (subscription != null)
			{
				subscription.close();
			}
		}
	}
	
	void wake()
	{
		if (!_subscribers.isEmpty())
		{
			_subscribers.forEach((client, subscription) -> subscription.wake());
		}
	}
	
	void close()
	{
		_subscribers.forEach((client, subscription) -> subscription.close());
	}
	
	public static final class Subscription
	{
		private final LootService _service;
		private final PartyLootLedger _owner;
		private final GameClient _client;
		private final long _token;
		private Ledger.Frozen _snapshot;
		private boolean _initialized;
		private boolean _closed;
		private boolean _awaitingAck;
		private long _sequence;
		private long _deadline;
		private long _lastOutput;
		private int _offset;
		private LootWire.Details _detail;
		private ScheduledFuture<?> _task;
		
		private Subscription(LootService service, GameClient client, long token)
		{
			_service = service;
			_owner = service._owner;
			_client = client;
			_token = token;
		}
		
		private boolean authorized()
		{
			final Player player = _client.getPlayer();
			final Party party = player == null ? null : player.getParty();
			return !_closed && (_client.getPartyLoot() == this) && !_client.isDetached() && (_client.getConnectionState() == ConnectionState.IN_GAME) && _client.hasFermataCapability(FermataProtocol.PARTY_LOOT) && (player != null) && (player.getClient() == _client) && (party != null) && (party.lootLedger() == _owner) && party.getMembers().contains(player);
		}
		
		private void acknowledge(LootWire.Acknowledge ack)
		{
			if ((_snapshot != null) && (_offset == (_snapshot.snapshot().members().size() + _snapshot.snapshot().totals().size())) && (ack.sequence() == _snapshot.snapshot().sequence()))
			{
				_sequence = ack.sequence();
				_snapshot.close();
				_snapshot = null;
				_awaitingAck = false;
				if (_task != null)
				{
					_task.cancel(false);
				}
				
				_task = null;
				wake();
			}
		}
		
		private void details(LootWire.Details detail)
		{
			if ((_snapshot == null) && !_awaitingAck && (detail.through() <= _sequence))
			{
				_detail = detail;
				wake();
			}
		}
		
		private synchronized void wake()
		{
			if (_closed)
			{
				return;
			}
			
			// A new event may replace an acknowledgement-expiry wakeup, but never schedules more than one task.
			if (_task != null)
			{
				return;
			}
			
			final long delay = Math.max(0, ((_lastOutput + 250_000_000L) - System.nanoTime() + 999_999) / 1_000_000);
			_task = ThreadPool.schedule(this::pump, delay);
		}
		
		private synchronized void pump()
		{
			_task = null;
			if (!authorized())
			{
				close();
				return;
			}
			
			final Ledger ledger = _owner.ledger();
			final long now = System.nanoTime();
			if (!_initialized)
			{
				_initialized = true;
				_snapshot = ledger.freeze(Ledger.SNAPSHOT_BUDGET).orElse(null);
				_deadline = now + 30_000_000_000L;
				if (_snapshot == null)
				{
					end(LootWire.Status.UNAVAILABLE);
					return;
				}
			}
			
			if (_snapshot != null)
			{
				if (now >= _deadline)
				{
					end(LootWire.Status.EXPIRED);
					return;
				}
				
				if (_awaitingAck)
				{
					_task = ThreadPool.schedule(this::pump, Math.max(1, (_deadline - now) / 1_000_000));
					return;
				}
				
				final Ledger.Snapshot frozen = _snapshot.snapshot();
				final int total = frozen.members().size() + frozen.totals().size();
				send(LootWire.snapshot(_token, frozen, _offset));
				_offset = Math.min(_offset + Ledger.MAX_BATCH, total);
				_awaitingAck = _offset == total;
				if (_awaitingAck)
				{
					_task = ThreadPool.schedule(this::pump, Math.max(1, (_deadline - System.nanoTime()) / 1_000_000));
				}
				else
				{
					wake();
				}
				
				return;
			}
			
			if (_detail != null)
			{
				final LootWire.Details request = _detail;
				_detail = null;
				final Ledger.DetailPage page = ledger.detailPage(request.key(), request.through(), request.before(), Ledger.MAX_BATCH);
				send(LootWire.details(_token, ledger.generation(), request, page.detailsAfter(), page.rows()));
				wake();
				return;
			}
			
			final Ledger.EventPage batch = ledger.eventPage(_sequence, Ledger.MAX_BATCH);
			if (batch == null)
			{
				end(LootWire.Status.RESNAPSHOT);
				return;
			}
			
			if (batch.events().isEmpty())
			{
				return;
			}
			
			send(LootWire.delta(_token, ledger.generation(), batch.detailsAfter(), batch.events()));
			_sequence = batch.events().get(batch.events().size() - 1).sequence();
			if (_sequence < ledger.sequence())
			{
				wake();
			}
		}
		
		private void send(byte[] bytes)
		{
			if (authorized())
			{
				_client.sendPacket(new PartyLootReply(bytes));
				_lastOutput = System.nanoTime();
			}
		}
		
		private void end(LootWire.Status reason)
		{
			send(LootWire.end(_token, _owner.ledger().generation(), reason));
			close();
		}
		
		public synchronized void close()
		{
			if (_closed)
			{
				return;
			}
			
			_closed = true;
			if (_task != null)
			{
				_task.cancel(false);
			}
			
			_task = null;
			if (_snapshot != null)
			{
				_snapshot.close();
			}
			
			_snapshot = null;
			_detail = null;
			_service._subscribers.remove(_client, this);
			if (_client.getPartyLoot() == this)
			{
				_client.setPartyLoot(null);
			}
		}
	}
}
