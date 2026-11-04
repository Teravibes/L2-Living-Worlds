package org.l2jmobius.gameserver.fermata.spectate;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.commons.network.ConnectionConfig;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.custom.AutoPlayConfig;
import org.l2jmobius.gameserver.data.xml.AdminData;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.WorldRegion;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Boat;
import org.l2jmobius.gameserver.model.actor.instance.Decoy;
import org.l2jmobius.gameserver.model.actor.instance.StaticObject;
import org.l2jmobius.gameserver.model.actor.instance.Trap;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.fermata.cctv.CctvLease;
import org.l2jmobius.gameserver.fermata.cctv.CctvWire;
import org.l2jmobius.gameserver.fermata.cctv.FermataCctv;
import org.l2jmobius.gameserver.fermata.polymorph.FermataPcMorphInfo;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.Logout;
import org.l2jmobius.gameserver.network.clientpackets.RequestAllyCrest;
import org.l2jmobius.gameserver.network.clientpackets.RequestExPledgeCrestLarge;
import org.l2jmobius.gameserver.network.clientpackets.RequestNetPing;
import org.l2jmobius.gameserver.network.clientpackets.RequestPledgeCrest;
import org.l2jmobius.gameserver.network.clientpackets.RequestPledgeInfo;
import org.l2jmobius.gameserver.network.clientpackets.RequestRestart;
import org.l2jmobius.gameserver.network.serverpackets.AbstractNpcInfo;
import org.l2jmobius.gameserver.network.serverpackets.ChairSit;
import org.l2jmobius.gameserver.network.serverpackets.CharInfo;
import org.l2jmobius.gameserver.network.serverpackets.DoorInfo;
import org.l2jmobius.gameserver.network.serverpackets.DoorStatusUpdate;
import org.l2jmobius.gameserver.network.serverpackets.FakePlayerInfo;
import org.l2jmobius.gameserver.network.serverpackets.GetOnVehicle;
import org.l2jmobius.gameserver.network.serverpackets.MoveToLocation;
import org.l2jmobius.gameserver.network.serverpackets.PrivateStoreMsgBuy;
import org.l2jmobius.gameserver.network.serverpackets.PrivateStoreMsgSell;
import org.l2jmobius.gameserver.network.serverpackets.RecipeShopMsg;
import org.l2jmobius.gameserver.network.serverpackets.RelationChanged;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;
import org.l2jmobius.gameserver.network.serverpackets.SpawnItem;
import org.l2jmobius.gameserver.network.serverpackets.TargetUnselected;
import org.l2jmobius.gameserver.network.serverpackets.UserInfo;
import org.l2jmobius.gameserver.network.serverpackets.VehicleDeparture;
import org.l2jmobius.gameserver.network.serverpackets.VehicleInfo;
import org.l2jmobius.gameserver.taskmanagers.AutoPlayTaskManager;
import org.l2jmobius.gameserver.taskmanagers.AutoUseTaskManager;

/**
 * GM spectate and CCTV. One public stream per watched player with at most two subscribers, eight observations on the server, no idle tasks and no world scans.<br>
 * The stream is captured in {@code ServerPacket.writeData}, right after a packet was serialized for the watched player and before it is encrypted. Packets for everybody else pay one null check on {@code Player.getFermataFeed}.
 */
public final class SpectateManager
{
	private static final Logger LOGGER = Logger.getLogger(SpectateManager.class.getName());

	public static final Subscription[] NO_WINDOWS = new Subscription[0];

	public static final int END_EXIT = 0;
	public static final int END_TARGET_LEFT = 1;
	public static final int END_ACCESS_REVOKED = 2;
	public static final int END_CONGESTION = 3;
	public static final int END_TIMEOUT = 4;
	public static final int END_FAILURE = 6;

	private static final int MAX_WINDOWS = 4;
	private static final int MAX_SUBSCRIBERS = 2;
	private static final int MAX_ACTIVE = 8;
	private static final int FLUSH_PER_TICK = 128;
	private static final long TICK_MS = 10;
	private static final long ACQUIRE_NANOS = 10_000_000_000L;
	private static final long HUD_NANOS = 100_000_000L;
	/** Envelope and header bytes around one nested world body. */
	private static final int WORLD_OVERHEAD = 19;

	private static final int OP_USER_INFO = 0x04;
	private static final int OP_DIE = 0x06;
	private static final int OP_REVIVE = 0x07;
	private static final int OP_STATUS_UPDATE = 0x0E;
	private static final int OP_TELEPORT = 0x28;
	private static final int OP_ABNORMAL_STATUS = 0x7F;
	private static final int OP_SHORT_BUFF = 0xF4;

	private static final AtomicLong GENERATION = new AtomicLong();

	private static int _active;

	private SpectateManager()
	{
	}

	// FERMATA-ADAPT: add admin_spectate and admin_cctv to the pack's config/AdminCommands.xml. Without an entry only the highest access level gets them (AdminData auto-grants it).
	public static boolean authorized(Player admin)
	{
		return (admin != null) && admin.isGM() && AdminData.getInstance().hasAccess("admin_spectate", admin.getAccessLevel());
	}

	public static boolean authorizedCctv(Player admin)
	{
		return (admin != null) && admin.isGM() && AdminData.getInstance().hasAccess("admin_cctv", admin.getAccessLevel());
	}

	/**
	 * Called when the player's access level changes.
	 * @param admin the player
	 */
	public static void checkAccess(Player admin)
	{
		if (!authorized(admin))
		{
			stop(admin, 0, END_ACCESS_REVOKED, false);
		}

		if (!authorizedCctv(admin))
		{
			stopCctv(admin, 0, END_ACCESS_REVOKED, false);
		}
	}

	/**
	 * Command lock of an admin in a full spectate; checked in {@code ClientPacket.run} before the packet runs.
	 * @param admin the observing admin
	 * @param packet the packet about to run
	 * @return {@code true} if the packet may run
	 */
	public static boolean allowPacket(Player admin, ClientPacket packet)
	{
		if (!authorized(admin))
		{
			stop(admin, 0, END_ACCESS_REVOKED, false);
			return false;
		}

		return maintenancePacket(packet);
	}

	private static boolean maintenancePacket(ClientPacket packet)
	{
		// FERMATA-ADAPT: RequestNetPing counts as a transport packet. Add any other pure transport packet of the pack here, never a gameplay one.
		return (packet instanceof RequestStopSpectating) || (packet instanceof Logout) || (packet instanceof RequestRestart) || (packet instanceof RequestNetPing) || (packet instanceof RequestPledgeInfo) || (packet instanceof RequestPledgeCrest) || (packet instanceof RequestAllyCrest) || (packet instanceof RequestExPledgeCrestLarge);
	}

	private static boolean validTarget(Player target)
	{
		if (target == null)
		{
			return false;
		}

		final GameClient client = target.getClient();
		return (client != null) && !client.isDetached() && target.isOnline() && (target.getFermataSpectate() == null) && !target.inObserverMode() && (target.getPolymorphTemplate() == null);
	}

	private static boolean canSuspend(Player admin)
	{
		return admin.isSpawned() && !admin.isTeleporting() && !admin.isAlikeDead() && !admin.isInCombat() && !admin.isCastingNow() && !admin.isCastingSimultaneouslyNow() && !admin.isInDuel() && !admin.isInParty() && !admin.hasSummon() && ((admin.getTrainedBeasts() == null) || admin.getTrainedBeasts().isEmpty()) && admin.getCubics().isEmpty() && !admin.isMounted() && !admin.isInBoat() && !admin.isSitting() && !admin.isInStoreMode() && !admin.isCrafting() && !admin.isProcessingTransaction() && !admin.isProcessingRequest() && !admin.inObserverMode() && !admin.isInOlympiadMode() && !admin.isFlying() && !admin.isJailed() && (admin.getFermataFeed() == null);
	}

	private static boolean canOpen(boolean cctv, boolean spectating, int windows)
	{
		return !spectating && (cctv ? windows < MAX_WINDOWS : windows == 0);
	}

	private static Subscription window(Player admin, long generation)
	{
		for (Subscription sub : admin.getFermataCctv())
		{
			if (sub._generation == generation)
			{
				return sub;
			}
		}

		return null;
	}

	public static void start(Player admin, String name)
	{
		start(admin, name, false);
	}

	public static void startCctv(Player admin, String name)
	{
		start(admin, name, true);
	}

	private static void start(Player admin, String name, boolean cctv)
	{
		if (!(cctv ? authorizedCctv(admin) : authorized(admin)))
		{
			return;
		}

		final Player target = World.getInstance().getPlayer(name);
		final Subscription sub;
		synchronized (SpectateManager.class)
		{
			if (!canOpen(cctv, admin.getFermataSpectate() != null, admin.getFermataCctv().length))
			{
				admin.sendMessage("Exit your current observation first.");
				return;
			}

			if (cctv)
			{
				for (Subscription existing : admin.getFermataCctv())
				{
					if (existing._feed._target == target)
					{
						admin.sendMessage("That player already has a CCTV window.");
						return;
					}
				}
			}

			if (!FermataProtocol.supports(admin, cctv ? FermataProtocol.CCTV : FermataProtocol.SPECTATE))
			{
				admin.sendMessage("Observation requires a compatible Fermata client.");
				return;
			}

			if ((target == admin) || !validTarget(target) || !target.isSpawned() || target.isTeleporting())
			{
				admin.sendMessage("That player is unavailable for observation.");
				return;
			}

			if (!cctv && !canSuspend(admin))
			{
				admin.sendMessage("Stand safely outside combat, parties, shops, transactions and other observer modes; dismiss companions first.");
				return;
			}

			final Feed existingFeed = target.getFermataFeed();
			if ((_active == MAX_ACTIVE) || ((existingFeed != null) && (existingFeed._subscribers.length == MAX_SUBSCRIBERS)))
			{
				admin.sendMessage("The observation limit has been reached.");
				return;
			}

			final Feed feed = existingFeed == null ? new Feed(target) : existingFeed;
			sub = new Subscription(admin, feed, cctv);
			if (cctv)
			{
				final Subscription[] windows = Arrays.copyOf(admin.getFermataCctv(), admin.getFermataCctv().length + 1);
				windows[windows.length - 1] = sub;
				admin.setFermataCctv(windows);
			}
			else
			{
				admin.setFermataSpectate(sub);
			}

			feed.add(sub);
			target.setFermataFeed(feed);
			_active++;
		}

		try
		{
			// The authenticated Player never moves into the target's world region.
			synchronized (sub)
			{
				if (sub._closed)
				{
					return;
				}

				if (!cctv)
				{
					suspend(admin);
				}
			}

			sub.snapshot();
			LOGGER.info("GM observation started: admin=" + admin.getObjectId() + ", target=" + target.getObjectId());
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "Could not start observation for " + admin.getObjectId() + ".", e);
			sub._fail = END_FAILURE;
			end(sub, END_FAILURE, false);
		}
	}

	/**
	 * Takes the admin's body out of the world the way a teleport does, but keeps it in the World maps. {@code Player.isVisibleFor}, {@code isInvul} and {@code isControlBlocked} answer for it while it is suspended. No visibility, paralysis or invulnerability flag is overwritten.
	 * @param admin the admin
	 */
	private static void suspend(Player admin)
	{
		admin.stopMove(null);
		admin.abortAttack();
		admin.abortCast();
		admin.setTarget(null);
		if (admin.hasAI())
		{
			admin.getAI().setIntention(Intention.IDLE);
		}

		if (AutoPlayConfig.ENABLE_AUTO_PLAY)
		{
			AutoPlayTaskManager.getInstance().stopAutoPlay(admin);
			AutoUseTaskManager.getInstance().stopAutoUseTask(admin);
		}

		admin.setSpawned(false);
		World.getInstance().removeVisibleObject(admin, admin.getWorldRegion());
	}

	/**
	 * Called before a player is stored and removed. Ends the player's own observations and every observation of the player as a target.
	 * @param player the leaving player
	 */
	public static void disconnected(Player player)
	{
		stop(player, 0, END_TARGET_LEFT, true);
		stopCctv(player, 0, END_TARGET_LEFT, true);
		final Feed feed = player.getFermataFeed();
		if (feed != null)
		{
			for (Subscription sub : feed._subscribers)
			{
				end(sub, END_TARGET_LEFT, false);
			}
		}
	}

	public static void stop(Player admin, long generation, int reason, boolean disconnect)
	{
		stop(admin, generation, reason, disconnect, false);
	}

	public static void stopCctv(Player admin, long generation, int reason, boolean disconnect)
	{
		if (admin == null)
		{
			return;
		}

		if (generation == 0)
		{
			for (Subscription sub : admin.getFermataCctv())
			{
				stop(admin, sub._generation, reason, disconnect, true);
			}
		}
		else
		{
			stop(admin, generation, reason, disconnect, true);
		}
	}

	private static void end(Subscription sub, int reason, boolean disconnect)
	{
		stop(sub._admin, sub._generation, reason, disconnect, sub._cctv);
	}

	private static void stop(Player admin, long generation, int reason, boolean disconnect, boolean cctv)
	{
		if (admin == null)
		{
			return;
		}

		final Subscription sub;
		synchronized (SpectateManager.class)
		{
			sub = cctv ? window(admin, generation) : admin.getFermataSpectate();
			if ((sub == null) || ((generation != 0) && (generation != sub._generation)))
			{
				return;
			}

			synchronized (sub)
			{
				if (sub._closed)
				{
					return;
				}

				sub._terminalBody = SpectateWire.end(sub._generation, sub._epoch, reason);
				sub._closed = true;
				sub._delivery.close();
			}

			if (cctv)
			{
				admin.setFermataCctv(Arrays.stream(admin.getFermataCctv()).filter(other -> other != sub).toArray(Subscription[]::new));
			}

			sub._feed.remove(sub);
			_active--;
		}

		if (cctv)
		{
			if (!disconnect)
			{
				admin.sendPacket(new FermataCctv(sub._terminalBody, null, null));
			}

			return;
		}

		// Restore coordinates before storage, even when the client has already been detached.
		try
		{
			admin.setXYZ(sub._x, sub._y, sub._z);
			admin.setHeading(sub._heading);

			// Player.isVisibleFor depends on this, and the fresh scene below needs it.
			admin.setFermataSpectate(null);
			if (!disconnect && (admin.getClient() != null))
			{
				// End is ordered before the normal owner's fresh scene and HUD.
				admin.sendPacket(new FermataSpectate(sub._terminalBody, null, null));
				resume(admin);
				admin.sendPacket(new UserInfo(admin));
				admin.broadcastUserInfo();
				final WorldObject selected = sub._selected;
				if ((selected != null) && selected.isSpawned() && ((selected == admin) || admin.isInSurroundingRegion(selected)))
				{
					admin.setTarget(selected);
				}

				if (admin.getTarget() == null)
				{
					admin.sendPacket(new TargetUnselected(admin));
				}
			}
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "Could not restore observation for " + admin.getObjectId() + ".", e);
			if (admin.getClient() != null)
			{
				admin.getClient().closeNow();
			}
		}
		finally
		{
			admin.setFermataSpectate(null);
		}

		LOGGER.info("GM observation ended: admin=" + admin.getObjectId() + ", target=" + sub._feed._target.getObjectId() + ", reason=" + reason);
	}

	/**
	 * The second half of {@code WorldObject.spawnMe}, without its {@code World.addObject}: the admin was never taken out of the World maps. It also sends the admin the fresh scene.
	 * @param admin the admin
	 */
	private static void resume(Player admin)
	{
		final WorldRegion region;
		synchronized (admin)
		{
			admin.setSpawned(true);
			region = World.getInstance().getRegion(admin);
			admin.setWorldRegion(region);
			region.addVisibleObject(admin);
		}

		World.getInstance().addVisibleObject(admin, region);
		admin.revalidateZone(true);
	}

	/**
	 * Authenticated source only: a request never carries a target player's identity.
	 * @param client the sender
	 * @param request the parsed request
	 */
	public static void cctvRequest(GameClient client, CctvWire.Request request)
	{
		if (!FermataProtocol.supports(client, FermataProtocol.CCTV))
		{
			return;
		}

		final Player player = client.getPlayer();
		if (player == null)
		{
			return;
		}

		if (request.kind == CctvWire.REQUEST_CAMERA)
		{
			final Feed feed = player.getFermataFeed();
			if (feed != null)
			{
				feed._camera.accept(request, System.nanoTime(), player.getX(), player.getY(), player.getZ());
			}

			return;
		}

		if (!authorizedCctv(player))
		{
			stopCctv(player, 0, END_ACCESS_REVOKED, false);
			return;
		}

		final Subscription sub = window(player, request.lifetime);
		if ((sub == null) || sub._closed)
		{
			return;
		}

		if (request.kind == CctvWire.REQUEST_STOP)
		{
			stopCctv(player, sub._generation, END_EXIT, false);
			return;
		}

		synchronized (sub)
		{
			if (sub._closed)
			{
				return;
			}

			sub._mode = (request.mode == CctvWire.MODE_USER_VIEW) && sub.userAvailable() ? CctvWire.MODE_USER_VIEW : CctvWire.MODE_FREE_VIEW;
			sub._latestCamera = null;
			sub._cameraSequence = 0;
			sub.enqueue(sub.modeBody());
		}
	}

	public static final class Feed
	{
		private final Player _target;
		private final CctvLease _camera = new CctvLease();
		private volatile Subscription[] _subscribers = NO_WINDOWS;
		private volatile boolean _dirty = true;
		private ScheduledFuture<?> _task;
		private long _lastHud;

		private Feed(Player target)
		{
			_target = target;
		}

		private void add(Subscription sub)
		{
			final Subscription[] copy = Arrays.copyOf(_subscribers, _subscribers.length + 1);
			copy[copy.length - 1] = sub;
			_subscribers = copy;
			if (_task == null)
			{
				_task = ThreadPool.scheduleAtFixedRate(this::tick, TICK_MS, TICK_MS);
			}
		}

		private void remove(Subscription sub)
		{
			_subscribers = Arrays.stream(_subscribers).filter(other -> other != sub).toArray(Subscription[]::new);
			if (_subscribers.length == 0)
			{
				final byte[] off = _camera.control(false, () -> 0, System.nanoTime());
				if (off != null)
				{
					_target.sendPacket(new FermataCctv(off, null, null));
				}

				_target.setFermataFeed(null);
				if (_task != null)
				{
					_task.cancel(false);
				}

				_task = null;
			}
		}

		public void markDirty()
		{
			_dirty = true;
		}

		/**
		 * Called once per packet right after it was serialized for the watched player, before encryption. An error here ends the observers, never the watched player's connection.
		 * @param buffer the serialized packet: the length header's bytes followed by the body up to {@link WritableBuffer#limit()}
		 */
		public void capture(WritableBuffer buffer)
		{
			try
			{
				final int start = ConnectionConfig.HEADER_SIZE;
				final int length = buffer.limit() - start;
				if (length <= 0)
				{
					return;
				}

				final int opcode = buffer.readByte(start) & 0xFF;
				final boolean own = (length >= 5) && (buffer.readInt(start + 1) == _target.getObjectId());
				if ((opcode == OP_USER_INFO) || (own && (opcode == OP_STATUS_UPDATE)) || (opcode == OP_ABNORMAL_STATUS) || (opcode == OP_SHORT_BUFF) || (opcode == OP_DIE) || (opcode == OP_REVIVE))
				{
					_dirty = true;
				}

				if (own && (opcode == OP_TELEPORT))
				{
					final byte[] reset = _camera.teleport(System.nanoTime());
					if (reset != null)
					{
						_target.sendPacket(new FermataCctv(reset, null, null));
					}

					for (Subscription sub : _subscribers)
					{
						sub.reacquire();
					}

					return;
				}

				final byte[] body;
				if (opcode == OP_USER_INFO)
				{
					// The owner's UserInfo is private. Observers get the public view of the same moment.
					body = new CharInfo(_target, false).fermataSnapshot(_target.getClient());
				}
				else if (SpectateWire.publicWorld(opcode))
				{
					if (length > SpectateWire.MAX_INNER)
					{
						fail(END_CONGESTION);
						return;
					}

					body = ServerPacket.copyBytes(buffer, start, start + length);
				}
				else
				{
					return;
				}

				for (Subscription sub : _subscribers)
				{
					sub.world(body);
				}
			}
			catch (RuntimeException e)
			{
				fail(END_FAILURE);
			}
		}

		private void fail(int reason)
		{
			for (Subscription sub : _subscribers)
			{
				sub._fail = reason;
			}
		}

		private void tick()
		{
			final long now = System.nanoTime();
			boolean requested = false;
			for (Subscription sub : _subscribers)
			{
				requested |= sub._cctv && !sub._closed && (sub._mode == CctvWire.MODE_USER_VIEW) && authorizedCctv(sub._admin);
			}

			requested &= FermataProtocol.supports(_target, FermataProtocol.CCTV);
			final byte[] lease = _camera.control(requested, GENERATION::incrementAndGet, now);
			if (lease != null)
			{
				_target.sendPacket(new FermataCctv(lease, null, null));
			}

			final boolean changed = _dirty && ((now - _lastHud) >= HUD_NANOS);
			if (changed)
			{
				_dirty = false;
				_lastHud = now;
			}

			for (Subscription sub : _subscribers)
			{
				try
				{
					if (sub._closed)
					{
						continue;
					}

					if (sub._fail >= 0)
					{
						end(sub, sub._fail, false);
						continue;
					}

					if (!(sub._cctv ? authorizedCctv(sub._admin) : authorized(sub._admin)))
					{
						end(sub, END_ACCESS_REVOKED, false);
						continue;
					}

					if (!validTarget(_target))
					{
						end(sub, END_TARGET_LEFT, false);
						continue;
					}

					if (sub._acquiring && ((System.nanoTime() - sub._acquiringSince) > ACQUIRE_NANOS))
					{
						end(sub, END_TIMEOUT, false);
						continue;
					}

					if (sub._waitingTeleport)
					{
						if ((System.nanoTime() - sub._acquiringSince) > ACQUIRE_NANOS)
						{
							end(sub, END_TIMEOUT, false);
						}
						else if (!_target.isTeleporting() && _target.isSpawned())
						{
							sub.snapshot();
						}
					}
					else if (changed && !sub._acquiring)
					{
						sub.hud();
					}

					if (sub._cctv && !sub._acquiring && !sub._waitingTeleport)
					{
						sub.camera(_camera.latest(now));
					}

					sub.flush();
				}
				catch (RuntimeException e)
				{
					end(sub, END_FAILURE, false);
				}
			}
		}
	}

	public static final class Subscription
	{
		private final Player _admin;
		private final Feed _feed;
		private final boolean _cctv;
		private final long _generation = GENERATION.incrementAndGet();
		private final int _x;
		private final int _y;
		private final int _z;
		private final int _heading;
		private final WorldObject _selected;
		private final SpectateDelivery _delivery = new SpectateDelivery();
		private volatile int _mode;
		private long _cameraSequence;
		private int _cameraPendingEpoch;
		private volatile byte[] _latestCamera;
		private volatile int _epoch = 1;
		private volatile boolean _acquiring = true;
		private volatile boolean _waitingTeleport;
		private volatile boolean _closed;
		private volatile long _acquiringSince = System.nanoTime();
		private volatile int _fail = -1;
		private volatile byte[] _terminalBody;

		private Subscription(Player admin, Feed feed, boolean cctv)
		{
			_admin = admin;
			_feed = feed;
			_cctv = cctv;
			_mode = userAvailable() ? CctvWire.MODE_USER_VIEW : CctvWire.MODE_FREE_VIEW;
			_x = admin.getX();
			_y = admin.getY();
			_z = admin.getZ();
			_heading = admin.getHeading();
			_selected = admin.getTarget();
		}

		/**
		 * Already queued observations lose their contents when access or the lifetime ends.
		 * @param body the queued body
		 * @return the bytes to put on the wire
		 */
		public byte[] filterPending(byte[] body)
		{
			if (_closed)
			{
				return _terminalBody;
			}

			if (_cctv && (body[SpectateWire.KIND_OFFSET] == CctvWire.KIND_CAMERA))
			{
				final byte[] latest = _latestCamera;
				return (_mode == CctvWire.MODE_USER_VIEW) && (latest != null) ? latest : modeBody();
			}

			return body;
		}

		public synchronized void cameraDelivered(int deliveredEpoch)
		{
			if (_cameraPendingEpoch == deliveredEpoch)
			{
				_cameraPendingEpoch = 0;
			}
		}

		private boolean userAvailable()
		{
			return FermataProtocol.supports(_feed._target, FermataProtocol.CCTV);
		}

		private byte[] modeBody()
		{
			return CctvWire.mode(_generation, _epoch, _mode, userAvailable());
		}

		private synchronized void camera(CctvLease.Sample sample)
		{
			if (_closed || (_mode != CctvWire.MODE_USER_VIEW) || (sample == null) || (sample.sequence == _cameraSequence))
			{
				return;
			}

			_cameraSequence = sample.sequence;
			_latestCamera = CctvWire.camera(_generation, _epoch, sample.sequence, sample.pose);
			if (_cameraPendingEpoch == 0)
			{
				_cameraPendingEpoch = _epoch;
				enqueue(_latestCamera);
			}
		}

		private synchronized void reacquire()
		{
			if (_closed || _waitingTeleport)
			{
				return;
			}

			_epoch++;
			_cameraSequence = 0;
			_cameraPendingEpoch = 0;
			_latestCamera = null;
			_acquiring = true;
			_waitingTeleport = true;
			_acquiringSince = System.nanoTime();
			_delivery.reset(_epoch);
		}

		private synchronized void world(byte[] inner)
		{
			if (_closed || (_fail >= 0) || _waitingTeleport)
			{
				return;
			}

			if (!_delivery.offer(SpectateWire.world(_generation, _epoch, inner)))
			{
				_fail = END_CONGESTION;
			}
		}

		private void enqueue(byte[] body)
		{
			if (!_delivery.offer(body))
			{
				_fail = END_CONGESTION;
			}
		}

		private void flush()
		{
			for (int count = 0; count < FLUSH_PER_TICK; count++)
			{
				final byte[] body = _delivery.poll();
				if (body == null)
				{
					break;
				}

				if (_cctv)
				{
					_admin.sendPacket(new FermataCctv(body, _delivery.budget, this));
				}
				else
				{
					_admin.sendPacket(new FermataSpectate(body, _delivery.budget, this));
				}
			}
		}

		private void snapshot()
		{
			final Player target = _feed._target;
			final int snapshotEpoch;
			synchronized (this)
			{
				if (_closed)
				{
					return;
				}

				snapshotEpoch = _epoch;
				_waitingTeleport = false;
			}

			// Construction never holds a lock used by the target's packet serialization.
			final List<byte[]> scene = new ArrayList<>();
			addObject(scene, target, target);
			final int[] total =
			{
				0
			};
			for (byte[] inner : scene)
			{
				total[0] += inner.length + WORLD_OVERHEAD;
			}

			World.getInstance().forEachVisibleObject(target, WorldObject.class, object ->
			{
				final int previous = scene.size();
				if ((_cctv || (object != _admin)) && (object != target) && object.isSpawned() && object.isVisibleFor(target))
				{
					addObject(scene, object, target);
				}

				for (int i = previous; i < scene.size(); i++)
				{
					total[0] += scene.get(i).length + WORLD_OVERHEAD;
				}

				if ((total[0] > SpectateBudget.MAX_BYTES) || (scene.size() > (SpectateBudget.MAX_MESSAGES - 4)))
				{
					throw new IllegalStateException("Observation snapshot exceeds pending budget");
				}
			});

			final ByteBuffer begin = SpectateWire.header(SpectateWire.KIND_BEGIN, _generation, snapshotEpoch).putInt(target.getObjectId()).putInt(target.getX()).putInt(target.getY()).putInt(target.getZ());
			SpectateWire.string(begin, target.getName(), 32);
			final List<byte[]> snapshot = new ArrayList<>(scene.size() + 4);
			snapshot.add(SpectateWire.finish(begin));
			for (byte[] inner : scene)
			{
				snapshot.add(SpectateWire.world(_generation, snapshotEpoch, inner));
			}

			snapshot.add(hudBody(snapshotEpoch));
			snapshot.add(SpectateWire.finish(SpectateWire.header(SpectateWire.KIND_READY, _generation, snapshotEpoch)));
			if (_cctv)
			{
				snapshot.add(modeBody());
			}

			if (!_delivery.publish(snapshotEpoch, snapshot))
			{
				_fail = END_CONGESTION;
				return;
			}

			synchronized (this)
			{
				if (_closed || (snapshotEpoch != _epoch))
				{
					return;
				}

				_acquiring = false;
			}
		}

		private void hud()
		{
			final int currentEpoch = _epoch;
			final byte[] body = hudBody(currentEpoch);
			synchronized (this)
			{
				if (_closed || (_fail >= 0) || _acquiring || (currentEpoch != _epoch))
				{
					return;
				}

				enqueue(body);
			}
		}

		private byte[] hudBody(int currentEpoch)
		{
			final Player target = _feed._target;
			final ByteBuffer out = SpectateWire.header(SpectateWire.KIND_HUD, _generation, currentEpoch);
			out.putDouble(target.getCurrentHp()).putDouble(target.getMaxHp());
			out.putDouble(target.getCurrentMp()).putDouble(target.getMaxMp());
			out.putDouble(target.getCurrentCp()).putDouble(target.getMaxCp());
			final WorldObject selected = target.getTarget();
			out.putInt(selected == null ? 0 : selected.getObjectId());
			final String selectedName = (selected == null) || (selected.getName() == null) ? "" : selected.getName();
			SpectateWire.string(out, selectedName.length() > 128 ? selectedName.substring(0, 128) : selectedName, 128);
			final int countOffset = out.position();
			out.putShort((short) 0);
			int count = 0;
			for (BuffInfo info : target.getEffectList().getEffects())
			{
				if ((info == null) || !info.isInUse())
				{
					continue;
				}

				// A healing potion is the short buff below, exactly as EffectList.updateEffectIcons splits them.
				final Skill skill = info.getSkill();
				if (skill.isHealingPotionSkill() || (skill.getDisplayId() <= 0) || (skill.getDisplayLevel() <= 0))
				{
					continue;
				}

				if (++count > SpectateWire.MAX_EFFECTS)
				{
					throw new IllegalStateException("Too many observation effects");
				}

				final int remaining = (skill.isToggle() || (info.getAbnormalTime() < 0)) ? -1 : Math.max(0, info.getTime()) * 1000;
				out.putInt(skill.getDisplayId()).putShort((short) skill.getDisplayLevel()).putInt(remaining).put((byte) (skill.isDebuff() ? 1 : 0));
			}

			final BuffInfo shortBuff = target.getEffectList().getShortBuff();
			if ((shortBuff != null) && shortBuff.isInUse() && (shortBuff.getSkill().getId() > 0) && (shortBuff.getSkill().getLevel() > 0))
			{
				if (++count > SpectateWire.MAX_EFFECTS)
				{
					throw new IllegalStateException("Too many observation effects");
				}

				out.putInt(shortBuff.getSkill().getId()).putShort((short) shortBuff.getSkill().getLevel()).putInt(Math.max(0, shortBuff.getTime()) * 1000).put((byte) 0);
			}

			out.putShort(countOffset, (short) count);
			return SpectateWire.finish(out);
		}
	}

	private static void addObject(List<byte[]> out, WorldObject object, Player viewer)
	{
		final GameClient client = viewer.getClient();
		if (object.isPlayer())
		{
			final Player player = object.asPlayer();
			final ServerPacket info = player.getPolymorphTemplate() == null ? new CharInfo(player, player.isInvisible() && viewer.isGM()) : new FermataPcMorphInfo(player, player.getPolymorphTemplate());
			out.add(info.fermataSnapshot(client));
			if (player.isInBoat())
			{
				out.add(new GetOnVehicle(player.getObjectId(), player.getBoat().getObjectId(), player.getInVehiclePosition()).fermataSnapshot(client));
			}

			// FERMATA-ADAPT: Mobius keeps no throne id on the Player. A player seated on a chair still has that chair targeted from ChangeWaitType2; check this if the pack clears the target.
			if (player.isSitting() && (player.getTarget() instanceof StaticObject) && (((StaticObject) player.getTarget()).getType() == 1))
			{
				out.add(new ChairSit(player, player.getTarget().getId()).fermataSnapshot(client));
			}

			out.add(new RelationChanged(player, player.getRelation(viewer), player.isAutoAttackable(viewer)).fermataSnapshot(client));
			switch (player.getPrivateStoreType())
			{
				case SELL:
				case PACKAGE_SELL:
				{
					out.add(new PrivateStoreMsgSell(player).fermataSnapshot(client));
					break;
				}
				case BUY:
				{
					out.add(new PrivateStoreMsgBuy(player).fermataSnapshot(client));
					break;
				}
				case MANUFACTURE:
				{
					out.add(new RecipeShopMsg(player).fermataSnapshot(client));
					break;
				}
				default:
				{
					break;
				}
			}
		}
		else if (object.isSummon())
		{
			// The public view, also for the viewer's own summon: PetInfo is private.
			out.add(new AbstractNpcInfo.SummonInfo(object.asSummon(), viewer, 0).fermataSnapshot(client));
		}
		else if (object.isTrap())
		{
			final Trap trap = (Trap) object;
			if (trap.canBeSeen(viewer))
			{
				out.add(new AbstractNpcInfo.TrapInfo(trap, viewer).fermataSnapshot(client));
			}
		}
		else if (object.isNpc())
		{
			if (object.asNpc().isFakePlayer())
			{
				out.add(new FakePlayerInfo(object.asNpc()).fermataSnapshot(client));
			}
			else
			{
				// Npc.sendInfo sends ServerObjectInfo for a motionless NPC, which is outside the public-world list.
				out.add(new AbstractNpcInfo.NpcInfo(object.asNpc(), viewer).fermataSnapshot(client));
			}
		}
		else if (object instanceof Decoy)
		{
			out.add(new CharInfo((Decoy) object, false).fermataSnapshot(client));
		}
		else if (object.isDoor())
		{
			// Door.sendInfo sends StaticObjectInfo, which the client does not decode here; DoorInfo carries the state.
			out.add(new DoorInfo(object.asDoor()).fermataSnapshot(client));
			out.add(new DoorStatusUpdate(object.asDoor()).fermataSnapshot(client));
		}
		else if (object.isItem())
		{
			out.add(new SpawnItem((Item) object).fermataSnapshot(client));
		}
		else if (object instanceof Boat)
		{
			final Boat boat = (Boat) object;
			out.add(new VehicleInfo(boat).fermataSnapshot(client));
			if (boat.isMoving())
			{
				out.add(new VehicleDeparture(boat).fermataSnapshot(client));
			}
		}

		// Static objects and fences stay out: authored static geometry remains in the map and their packets are not on the public-world list.
		if (object.isCreature())
		{
			final Creature creature = object.asCreature();
			if (creature.isMoving() && !(creature.isPlayer() && creature.asPlayer().isInBoat()))
			{
				out.add(new MoveToLocation(creature).fermataSnapshot(client));
			}
		}
	}
}
