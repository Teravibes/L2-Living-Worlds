package org.l2jmobius.gameserver.fermata.combatmeter;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;

/** Explicit report sharing has a separate bounded worker and connection generation from live
 * recording. No file/JSON operation runs on packet, gameplay or rendering threads. */
public final class SharedReportService
{
	private static final Logger LOGGER = Logger.getLogger(SharedReportService.class.getName());
	private static volatile SharedReportService instance;
	
	private static final class Holder
	{
		static final SharedReportService INSTANCE = new SharedReportService();
	}
	
	private final SharedTransferBudget _budget = new SharedTransferBudget();
	private final Set<State> _states = Collections.newSetFromMap(new IdentityHashMap<>());
	private final ArrayBlockingQueue<Ticket> _queue = new ArrayBlockingQueue<>(64);
	private volatile SharedReports _archive;
	private SharedReportTransfers _transfers;
	private final OpenRetry _retry = new OpenRetry();
	private int _pending;
	
	private SharedReportService()
	{
		instance = this;
		Thread thread = new Thread(this::work, "Combat report sharing");
		thread.setDaemon(true);
		thread.start();
	}
	
	private static boolean admitted(GameClient client)
	{
		return configured() && client != null && client.getConnectionState() == ConnectionState.IN_GAME && !client.isDetached() && client.isConnected() && client.hasFermataCapability(SharedReportWire.CAPABILITY) && client.getPlayer() != null && client.getPlayer().getClient() == client;
	}
	
	public static boolean configured()
	{
		return FermataConfig.ENABLE_COMBAT_REPORT_SHARING && CombatService.configured();
	}
	
	/** Start the sharing worker at server startup when sharing is configured. The worker opens the archive on its own
	 * thread first, so typed fight links resolve from the first chat line instead of only after a report transfer.
	 * @return whether the worker runs. */
	public static boolean start()
	{
		return configured() && Holder.INSTANCE != null;
	}
	
	/** When the worker may try to open the archive again after a failed open: 30 s, doubling to 10 minutes. Worker thread only. */
	static final class OpenRetry
	{
		static final long FIRST_MS = 30_000, MAX_MS = 600_000;
		private long _nextMs = Long.MIN_VALUE, _delayMs;
		
		boolean due(long nowMs)
		{
			return nowMs >= _nextMs;
		}
		
		void failed(long nowMs)
		{
			_delayMs = _delayMs == 0 ? FIRST_MS : Math.min(MAX_MS, _delayMs * 2);
			_nextMs = nowMs + _delayMs;
		}
		
		boolean failedBefore()
		{
			return _delayMs != 0;
		}
		
		long delayMs()
		{
			return _delayMs;
		}
	}
	
	private static final class Gate
	{
		final long _nonce;
		final boolean _upload;
		volatile boolean _canceled;
		
		Gate(long nonce, boolean upload)
		{
			_nonce = nonce;
			_upload = upload;
		}
	}
	
	/** Lazy per-world generation. Recording Off deliberately does not revoke this object. */
	public static final class State implements SharedReportTransfers.Peer
	{
		final SharedReportService _owner;
		final GameClient _client;
		final Player _player;
		final SharedReports.Publisher _publisher;
		final SharedTransferBudget.Account _account = new SharedTransferBudget.Account();
		final CombatOutbox _outbox = new CombatOutbox(SharedReportWire.OPCODE);
		final Map<Long, Gate> _gates = new HashMap<>();
		final Set<Ticket> _tickets = Collections.newSetFromMap(new IdentityHashMap<>());
		volatile boolean _closed;
		long _nonce;
		
		State(SharedReportService owner, GameClient client)
		{
			_owner = owner;
			_client = client;
			_player = client.getPlayer();
			_publisher = new SharedReports.Publisher(client.getAccountName(), _player.getObjectId(), _player.getName());
		}
		
		boolean active()
		{
			return !_closed && _client.getSharedReportState() == this && _client.getPlayer() == _player && admitted(_client);
		}
		
		@Override
		public SharedReports.Publisher publisher()
		{
			return _publisher;
		}
		
		@Override
		public SharedTransferBudget.Account account()
		{
			return _account;
		}
		
		@Override
		public synchronized void send(long nonce, byte[] body)
		{
			Gate gate = _gates.get(nonce);
			if (gate == null || gate._canceled || !active())
			{
				return;
			}
			var lease = _outbox.reserve(body, false, nonce, () -> active() && !gate._canceled);
			if (lease == null)
			{
				gate._canceled = true;
				_outbox.cancel(nonce);
				return;
			}
			lease.enqueue(_client::sendPacket);
		}
		
		@Override
		public synchronized void ended(long nonce)
		{
			_gates.remove(nonce);
		}
	}
	
	/** Owns bounded bytes even while the ordinary packet queue has not executed the request.
	 * Timeout and disconnect release those bytes even if gameplay policy skips runImpl. */
	public static final class Ticket
	{
		final State _state;
		final Gate _gate;
		final long _created = System.nanoTime();
		byte[] _bytes;
		boolean _submitted, _executing;
		
		Ticket(State state, Gate gate, byte[] bytes)
		{
			_state = state;
			_gate = gate;
			_bytes = bytes;
		}
		
		public void submit()
		{
			_state._owner.submit(this);
		}
	}
	
	public static Ticket prepare(GameClient client, ByteBuffer input)
	{
		if (!admitted(client))
		{
			return null;
		}
		final SharedReportWire.Request request;
		try
		{
			request = SharedReportWire.request(input);
		}
		catch (RuntimeException invalid)
		{
			return null;
		}
		return Holder.INSTANCE.prepareInternal(client, request, input);
	}
	
	private synchronized Ticket prepareInternal(GameClient client, SharedReportWire.Request request, ByteBuffer input)
	{
		if (!admitted(client) || _pending >= 64)
		{
			return null;
		}
		State state = client.getSharedReportState();
		if (state == null)
		{
			if (_states.size() >= 128)
			{
				return null;
			}
			try
			{
				state = new State(this, client);
			}
			catch (RuntimeException invalid)
			{
				return null;
			}
			client.setSharedReportState(state);
		}
		if (!_states.contains(state))
		{
			if (_states.size() >= 128)
			{
				return null;
			}
			_states.add(state);
		}
		synchronized (state)
		{
			if (!state.active() || state._tickets.size() >= 4)
			{
				return null;
			}
			boolean start = request.kind() == SharedReportWire.BEGIN || request.kind() == SharedReportWire.FETCH;
			Gate gate = state._gates.get(request.nonce());
			if (start)
			{
				if (request.nonce() <= state._nonce || gate != null)
				{
					return null;
				}
				state._nonce = request.nonce();
				// Reserve the gate before retaining request bytes. At most one upload and two
				// downloads are admitted; the worker applies disk and byte quotas as well.
				boolean upload = request.kind() == SharedReportWire.BEGIN;
				long count = state._gates.values().stream().filter(g -> g._upload == upload).count();
				if (count >= (upload ? 1 : 2))
				{
					return null;
				}
				gate = new Gate(request.nonce(), upload);
				state._gates.put(request.nonce(), gate);
			}
			if (request.kind() == SharedReportWire.CANCEL)
			{
				if (gate != null)
				{
					gate._canceled = true;
				}
				state._gates.remove(request.nonce());
				for (Ticket ticket : List.copyOf(state._tickets))
				{
					if (ticket._gate._nonce == request.nonce() && !ticket._executing)
					{
						_queue.remove(ticket);
						release(ticket);
					}
				}
				state._outbox.cancel(request.nonce());
				return null; // The worker observes the revoked gate even during publication I/O.
			}
			if (gate == null || gate._canceled)
			{
				return null;
			}
			int length = input.remaining();
			if (state._tickets.stream().mapToInt(t -> t._bytes == null ? 0 : t._bytes.length).sum() + length > 64 * 1024)
			{
				if (start)
				{
					state._gates.remove(request.nonce());
				}
				return null;
			}
			if (!_budget.claim(state._account, length))
			{
				if (start)
				{
					state._gates.remove(request.nonce());
				}
				return null;
			}
			byte[] bytes = new byte[length];
			input.duplicate().get(bytes);
			Ticket ticket = new Ticket(state, gate, bytes);
			state._tickets.add(ticket);
			_pending++;
			return ticket;
		}
	}
	
	private synchronized void submit(Ticket ticket)
	{
		if (ticket._bytes == null || ticket._submitted)
		{
			return;
		}
		ticket._submitted = true;
		if (!ticket._state.active() || ticket._gate._canceled || !_queue.offer(ticket))
		{
			ticket._gate._canceled = true;
			release(ticket);
		}
	}
	
	private synchronized void release(Ticket ticket)
	{
		if (ticket._bytes == null)
		{
			return;
		}
		_budget.release(ticket._state._account, ticket._bytes.length);
		ticket._bytes = null;
		_pending--;
		synchronized (ticket._state)
		{
			ticket._state._tickets.remove(ticket);
		}
	}
	
	public static void disconnect(GameClient client)
	{
		State state = client.getSharedReportState();
		if (state == null)
		{
			return;
		}
		state._closed = true;
		client.setSharedReportState(null);
		state._outbox.cancel();
		state._owner.revoke(state);
	}
	
	private synchronized void revoke(State state)
	{
		synchronized (state)
		{
			for (Gate gate : state._gates.values())
			{
				gate._canceled = true;
			}
			for (Ticket ticket : List.copyOf(state._tickets))
			{
				if (!ticket._executing)
				{
					release(ticket);
				}
			}
		}
	}
	
	private void initialize() throws java.io.IOException
	{
		if (_archive != null)
		{
			return;
		}
		final long now = System.nanoTime() / 1_000_000;
		if (!_retry.due(now))
		{
			throw new java.io.IOException("Shared report archive unavailable");
		}
		try
		{
			byte[] server = CombatService.serverIdentity();
			if (server == null)
			{
				throw new java.io.IOException("Missing server identity");
			}
			SharedReports opened = new SharedReports(Path.of(FermataConfig.COMBAT_REPORT_DIRECTORY), server, SharedReports.DEFAULT_CAPACITY, () -> System.currentTimeMillis() / 1000);
			_transfers = new SharedReportTransfers(opened, _budget, server, () -> System.nanoTime() / 1_000_000);
			_archive = opened;
		}
		catch (java.io.IOException | RuntimeException failure)
		{
			_retry.failed(now);
			throw failure;
		}
	}
	
	/** Open the archive when it is closed and a retry is due; a failed open is logged and retried later, never permanent. */
	private void openWhenDue()
	{
		if (!configured() || _archive != null || !_retry.due(System.nanoTime() / 1_000_000))
		{
			return;
		}
		final boolean failedBefore = _retry.failedBefore();
		try
		{
			initialize();
			if (failedBefore)
			{
				LOGGER.info("Shared combat reports are available again.");
			}
		}
		catch (java.io.IOException | RuntimeException unavailable)
		{
			LOGGER.warning("Shared combat reports are unavailable: " + unavailable.getMessage() + "; retrying in " + _retry.delayMs() / 1000 + " s.");
		}
	}
	
	private void work()
	{
		openWhenDue();
		while (true)
		{
			try
			{
				Ticket ticket = _queue.poll(1, TimeUnit.SECONDS);
				openWhenDue();
				if (ticket != null)
				{
					execute(ticket);
				}
				if (_transfers != null)
				{
					_transfers.expire();
				}
				sweep();
			}
			catch (InterruptedException interrupted)
			{
				Thread.currentThread().interrupt();
				return;
			}
			catch (RuntimeException unexpected)
			{
				/* Optional service failure cannot stop gameplay. */
			}
		}
	}
	
	private void execute(Ticket ticket)
	{
		byte[] bytes;
		synchronized (this)
		{
			bytes = ticket._bytes;
			if (bytes == null)
			{
				return;
			}
			ticket._executing = true;
		}
		try
		{
			if (!ticket._state.active() || ticket._gate._canceled)
			{
				return;
			}
			initialize();
			_transfers.receive(ticket._state, SharedReportWire.request(ByteBuffer.wrap(bytes)), () -> ticket._state.active() && !ticket._gate._canceled);
		}
		catch (java.io.IOException | RuntimeException failure)
		{
			ticket._state.send(ticket._gate._nonce, SharedReportWire.failure(ticket._gate._nonce, SharedReportWire.STORAGE));
			ticket._state.ended(ticket._gate._nonce);
		}
		finally
		{
			release(ticket);
		}
	}
	
	private synchronized void sweep()
	{
		long now = System.nanoTime();
		for (var iterator = _states.iterator(); iterator.hasNext();)
		{
			State state = iterator.next();
			synchronized (state)
			{
				for (Ticket ticket : List.copyOf(state._tickets))
				{
					if (!ticket._executing && (!state.active() || ticket._gate._canceled || now - ticket._created >= SharedReportTransfers.IDLE_MS * 1_000_000))
					{
						ticket._gate._canceled = true;
						_queue.remove(ticket);
						release(ticket);
						state.ended(ticket._gate._nonce);
					}
					// Gates revoked before their start was executed own no engine operation.
				}
				state._gates.values().removeIf(gate -> gate._canceled && state._tickets.stream().noneMatch(ticket -> ticket._gate == gate));
				if (state._gates.isEmpty() && state._tickets.isEmpty() && _budget.used(state._account) == 0)
				{
					iterator.remove();
				}
			}
		}
	}
	
	/** Same-server chat validation is metadata-only; it neither starts the worker nor reads disk. */
	static SharedReports.Metadata metadata(byte[] server, String handle) throws SharedReports.Refused
	{
		SharedReportService service = instance;
		if (service == null || !Arrays.equals(server, CombatService.serverIdentity()) || service._archive == null)
		{
			throw new SharedReports.Refused(SharedReports.Failure.UNAVAILABLE);
		}
		return service._archive.metadata(handle);
	}
	
	/** Resolve an inert typed reference without disk reads or starting collection/sharing. */
	public static FightLink resolve(byte[] server, byte[] handle)
	{
		if (server == null || server.length != 16 || handle == null || handle.length != 16)
		{
			return null;
		}
		try
		{
			var m = metadata(server, HexFormat.of().formatHex(handle));
			return new FightLink(m.server(), handle, m.digest(), m.created(), m.expires(), m.publisher().name(), m.label());
		}
		catch (SharedReports.Refused unavailable)
		{
			return null;
		}
	}
}
