package org.l2jmobius.gameserver.fermata.nearbyhealth;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.WorldRegion;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.fermata.targetframe.TargetFramePolicy;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.AbstractNpcInfo;
import org.l2jmobius.gameserver.network.serverpackets.DeleteObject;
import org.l2jmobius.gameserver.network.serverpackets.ServerObjectInfo;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/**
 * Recipient-only health observations of nearby monsters, as a bar or a percentage, never exact HP. Off keeps no subscription, index, timer or HP sampling; for a session without the capability {@link GameClient} never calls in.
 */
public final class NearbyHealthService
{
	private static final Logger LOGGER = Logger.getLogger(NearbyHealthService.class.getName());
	
	private static final int MAX_SUBSCRIPTIONS = 256;
	private static final int RANGE = 1600;
	private static final long SAMPLE_INTERVAL_MS = 200;
	private static final long LEASE_NANOS = 5_000_000_000L;
	private static final long UNCHANGED_INTERVAL_NANOS = 1_000_000_000L;
	private static final long SNAPSHOT_TTL_NANOS = NearbyHealthWire.TTL_MS * 1_000_000L;
	private static final int SNAPSHOT_HEADER_BYTES = 20;
	private static final int SNAPSHOT_ROW_BYTES = 25;
	
	private static final Map<GameClient, Subscription> ACTIVE = new ConcurrentHashMap<>();
	private static final Map<GameClient, NearbyHealthBudget> INTEREST_BUDGETS = new ConcurrentHashMap<>();
	private static final AtomicLong LIFETIME = new AtomicLong(1);
	private static final NearbyHealthBudget GLOBAL_BYTES = new NearbyHealthBudget(2 * 1024 * 1024, 2 * 1024 * 1024);
	
	private NearbyHealthService()
	{
	}
	
	private static boolean eligible(GameClient client)
	{
		final Player viewer = client.getPlayer();
		return FermataConfig.ENABLE_NEARBY_NPC_HEALTH && !client.isDetached() && (client.getConnectionState() == ConnectionState.IN_GAME) && client.hasFermataCapability(FermataProtocol.NEARBY_NPC_HEALTH) && (viewer != null) && (viewer.getClient() == client) && (World.getInstance().getPlayer(viewer.getObjectId()) == viewer) && !viewer.isDead() && viewer.isSpawned() && !viewer.isInvisible() && !viewer.inObserverMode();
	}
	
	/**
	 * The surrounding-region relation {@code World.addVisibleObject} and {@code World.forEachVisibleObject} use, narrowed to live visible monsters this viewer can attack without Ctrl and has in range.
	 */
	private static boolean visible(Player viewer, Monster monster)
	{
		final WorldRegion viewerRegion = viewer.getWorldRegion();
		final WorldRegion region = monster.getWorldRegion();
		if ((viewerRegion == null) || (region == null) || !viewerRegion.isSurroundingRegion(region))
		{
			return false;
		}
		
		final double dx = (double) monster.getX() - viewer.getX();
		final double dy = (double) monster.getY() - viewer.getY();
		final double dz = (double) monster.getZ() - viewer.getZ();
		return (World.getInstance().findObject(monster.getObjectId()) == monster) && monster.isSpawned() && monster.isVisibleFor(viewer) && (monster.getInstanceId() == viewer.getInstanceId()) && !monster.isDead() && monster.isAutoAttackable(viewer) && (((dx * dx) + (dy * dy) + (dz * dz)) <= (RANGE * RANGE));
	}
	
	public static void request(GameClient client, NearbyHealthWire.Request request)
	{
		final Subscription existing = ACTIVE.get(client);
		if (request.operation() == NearbyHealthWire.OPERATION_DISABLE)
		{
			if ((existing != null) && (existing._token == request.token()))
			{
				existing.close(false);
			}
			return;
		}
		
		if (!eligible(client))
		{
			return;
		}
		
		if (request.operation() == NearbyHealthWire.OPERATION_ACKNOWLEDGE)
		{
			if (existing != null)
			{
				existing.acknowledge(request);
			}
			return;
		}
		
		// New interests: one per second per session, with a burst of two.
		if (!INTEREST_BUDGETS.computeIfAbsent(client, key -> new NearbyHealthBudget(1, 2)).take(1, System.nanoTime()))
		{
			return;
		}
		
		if (request.interests().length == 0)
		{
			close(client);
			return;
		}
		
		synchronized (ACTIVE)
		{
			close(client);
			if (ACTIVE.size() >= MAX_SUBSCRIPTIONS)
			{
				client.sendPacket(FermataNearbyHealth.notice(request.token(), 1, NearbyHealthWire.STATUS_BUSY));
				return;
			}
			
			final Subscription subscription = new Subscription(client, request);
			ACTIVE.put(client, subscription);
			try
			{
				subscription.start();
			}
			catch (RuntimeException e)
			{
				subscription.close(false);
				throw e;
			}
		}
	}
	
	/**
	 * Ends the subscription of a session leaving the world.
	 * @param client the session
	 */
	public static void close(GameClient client)
	{
		final Subscription subscription = ACTIVE.get(client);
		if (subscription != null)
		{
			subscription.close(false);
		}
	}
	
	/**
	 * Ends everything held for a disconnected session.
	 * @param client the session
	 */
	public static void disconnected(GameClient client)
	{
		close(client);
		INTEREST_BUDGETS.remove(client);
	}
	
	/**
	 * Invalidates queued output before a publication or retirement of a wanted object. Never reads HP.
	 * @param client the recipient
	 * @param packet the outgoing packet
	 */
	public static void beforePublication(GameClient client, ServerPacket packet)
	{
		final int objectId = publicationSubject(packet);
		if (objectId == 0)
		{
			return;
		}
		
		final Subscription subscription = ACTIVE.get(client);
		if ((subscription != null) && subscription.wanted(objectId))
		{
			subscription.invalidate();
		}
	}
	
	/**
	 * The proof of visibility is an actual info packet enqueued to this client, not region proximity alone. A {@link DeleteObject} withdraws it.
	 * @param client the recipient
	 * @param packet the outgoing packet
	 */
	public static void afterPublication(GameClient client, ServerPacket packet)
	{
		final int objectId = publicationSubject(packet);
		if (objectId == 0)
		{
			return;
		}
		
		final Subscription subscription = ACTIVE.get(client);
		if (subscription == null)
		{
			return;
		}
		
		if (packet instanceof DeleteObject)
		{
			subscription.retired(objectId);
		}
		else if (packet instanceof AbstractNpcInfo.NpcInfo info)
		{
			subscription.published(info.getNpc());
		}
		else if (packet instanceof ServerObjectInfo info)
		{
			subscription.published(info.getNpc());
		}
	}
	
	/**
	 * FERMATA-ADAPT: Mobius's Npc.sendInfo uses ServerObjectInfo for a monster with no run speed, so that packet counts too. FakePlayerInfo does not: a fake player monster gets no row.
	 */
	private static int publicationSubject(ServerPacket packet)
	{
		if (packet instanceof AbstractNpcInfo.NpcInfo info)
		{
			return info.getNpc().getObjectId();
		}
		
		if (packet instanceof ServerObjectInfo info)
		{
			return info.getNpc().getObjectId();
		}
		
		return packet instanceof DeleteObject deletion ? deletion.getObjectId() : 0;
	}
	
	private record Published(Monster subject, long lifetime)
	{
	}
	
	private static final class Subscription
	{
		private final GameClient _client;
		private final Player _viewer;
		private final long _token;
		private final int[] _interests;
		private final Map<Integer, Published> _published = new HashMap<>();
		private final NearbyHealthBudget _acknowledgements = new NearbyHealthBudget(8, 8);
		private AtomicBoolean _lease = new AtomicBoolean(true);
		private boolean _open = true;
		private long _sequence;
		private long _acknowledged;
		private long _lastSend;
		private long _deadline;
		private ScheduledFuture<?> _task;
		private List<NearbyHealthWire.Row> _previous = List.of();
		
		Subscription(GameClient client, NearbyHealthWire.Request request)
		{
			_client = client;
			_viewer = client.getPlayer();
			_token = request.token();
			_interests = request.interests();
			_deadline = System.nanoTime() + LEASE_NANOS;
		}
		
		private boolean current()
		{
			return _open && (ACTIVE.get(_client) == this) && eligible(_client) && (_client.getPlayer() == _viewer);
		}
		
		synchronized void start()
		{
			// At most 48 requested monsters go through the normal publication path.
			for (int objectId : _interests)
			{
				final WorldObject object = World.getInstance().findObject(objectId);
				if ((object instanceof Monster monster) && visible(_viewer, monster))
				{
					monster.sendInfo(_viewer);
				}
			}
			
			pump();
		}
		
		synchronized void invalidate()
		{
			_lease.set(false);
		}
		
		synchronized void published(Npc npc)
		{
			if (!current() || !(npc instanceof Monster monster) || !wanted(monster.getObjectId()) || !visible(_viewer, monster))
			{
				return;
			}
			
			final Published previous = _published.get(monster.getObjectId());
			if ((previous == null) || (previous.subject() != monster))
			{
				_published.put(monster.getObjectId(), new Published(monster, LIFETIME.getAndIncrement()));
			}
		}
		
		synchronized void retired(int objectId)
		{
			_published.remove(objectId);
		}
		
		boolean wanted(int objectId)
		{
			for (int interest : _interests)
			{
				if (interest == objectId)
				{
					return true;
				}
			}
			
			return false;
		}
		
		synchronized void acknowledge(NearbyHealthWire.Request request)
		{
			final long now = System.nanoTime();
			if (current() && (request.token() == _token) && (request.sequence() == _sequence) && _acknowledgements.take(1, now))
			{
				_acknowledged = _sequence;
				_deadline = now + LEASE_NANOS;
			}
		}
		
		synchronized void pump()
		{
			_task = null;
			final long now = System.nanoTime();
			if (!current() || (now >= _deadline))
			{
				close(true);
				return;
			}
			
			// Only proven requested publications are sampled: no region traversal, no retained totals.
			final List<NearbyHealthWire.Row> rows = new ArrayList<>(_published.size());
			for (int objectId : _interests)
			{
				final Published publication = _published.get(objectId);
				if ((publication == null) || !visible(_viewer, publication.subject()))
				{
					continue;
				}
				
				final Monster monster = publication.subject();
				final TargetFramePolicy.Rule policy = TargetFramePolicy.forTarget(_viewer, monster);
				if (policy.hp() == TargetFramePolicy.HIDDEN)
				{
					continue;
				}
				
				final double hp = monster.getCurrentHp();
				final double maximumHp = monster.getMaxHp();
				if (!Double.isFinite(hp) || (maximumHp <= 0) || (hp <= 0))
				{
					continue;
				}
				
				final int fraction = (int) Math.max(0, Math.min(10000, Math.round((hp * 10000) / maximumHp)));
				final int format = policy.hp() == TargetFramePolicy.BAR ? NearbyHealthWire.FORMAT_BAR : NearbyHealthWire.FORMAT_PERCENT;
				final int level = policy.level() ? Math.clamp(monster.getLevel(), 1, 255) : 0;
				rows.add(new NearbyHealthWire.Row(objectId, publication.lifetime(), format, fraction, level));
			}
			
			final boolean changed = !rows.equals(_previous) || !_lease.get();
			if ((_acknowledged == _sequence) && (changed || ((now - _lastSend) >= UNCHANGED_INTERVAL_NANOS)))
			{
				// Bodies are limited server-wide; the extra NpcInfo refreshes are ordinary traffic outside this budget.
				if (GLOBAL_BYTES.take(SNAPSHOT_HEADER_BYTES + (rows.size() * SNAPSHOT_ROW_BYTES), now))
				{
					_lease.set(false);
					_lease = new AtomicBoolean(true);
					_sequence++;
					_previous = rows;
					_lastSend = now;
					_client.sendPacket(new FermataNearbyHealth(_token, _sequence, NearbyHealthWire.STATUS_SNAPSHOT, rows, _lease, now + SNAPSHOT_TTL_NANOS));
				}
			}
			
			if (_open)
			{
				_task = ThreadPool.schedule(this::run, SAMPLE_INTERVAL_MS);
			}
		}
		
		private void run()
		{
			try
			{
				pump();
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.WARNING, "Nearby health sample failed.", e);
				close(true);
			}
		}
		
		synchronized void close(boolean notice)
		{
			if (!_open)
			{
				return;
			}
			
			_open = false;
			_lease.set(false);
			if (_task != null)
			{
				_task.cancel(false);
				_task = null;
			}
			
			ACTIVE.remove(_client, this);
			_published.clear();
			_previous = List.of();
			if (notice && !_client.isDetached() && (_client.getConnectionState() == ConnectionState.IN_GAME))
			{
				_client.sendPacket(FermataNearbyHealth.notice(_token, Math.max(1, _sequence + 1), NearbyHealthWire.STATUS_CLOSED));
			}
		}
	}
}
