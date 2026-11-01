package org.l2jmobius.gameserver.fermata.raidstatus;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.CommandChannel;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.fermata.partypresence.PartyRetention;
import org.l2jmobius.gameserver.fermata.partypresence.PartyRoster;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Lazy, bounded raid observations for a command channel. One scheduled task per active subscriber and nothing without subscribers; no world scan and no persistence.
 */
public final class RaidService
{
	private static final AtomicLong SERIAL = new AtomicLong(1);
	private static final ConcurrentHashMap<GameClient, Subscription> ACTIVE = new ConcurrentHashMap<>();
	private static final RaidBudget GLOBAL = new RaidBudget(3 * 1024 * 1024, 3 * 1024 * 1024);
	private static final RaidBudget GLOBAL_BASELINE = new RaidBudget(512 * 1024, 512 * 1024);
	
	private RaidService()
	{
	}
	
	/**
	 * Channel-owned lifetime and budgets. No world snapshot and no worker.
	 */
	public static final class Channel
	{
		final long _epoch = SERIAL.getAndIncrement();
		final AtomicLong _revision = new AtomicLong(1);
		final AtomicInteger _changing = new AtomicInteger();
		final RaidBudget _output = new RaidBudget(384 * 1024, 384 * 1024);
		final RaidBudget _baseline = new RaidBudget(64 * 1024, 128 * 1024);
	}
	
	private static CommandChannel channel(GameClient client)
	{
		final Player player = client.getPlayer();
		final Party party = player == null ? null : player.getParty();
		if ((party == null) || (player.getClient() != client) || !party.containsPlayer(player))
		{
			return null;
		}
		
		return party.getCommandChannel();
	}
	
	private static boolean eligible(GameClient client)
	{
		return FermataConfig.ENABLE_RAID_STATUS && !client.isDetached() && (client.getConnectionState() == ConnectionState.IN_GAME) && client.hasFermataCapability(FermataProtocol.RAID_STATUS);
	}
	
	public static void request(GameClient client, RaidWire.Request request)
	{
		// Closing is never delayed by admission or request budgets.
		if (request.operation() == 1)
		{
			final Subscription subscription = ACTIVE.get(client);
			if ((subscription != null) && (subscription._token == request.token()))
			{
				subscription.close(RaidWire.CLOSED, false);
			}
			return;
		}
		
		if (!eligible(client))
		{
			return;
		}
		
		final CommandChannel channel = channel(client);
		if (channel == null)
		{
			disconnect(client);
			if (client.raidStatusBudget().take(1, System.nanoTime()))
			{
				reply(client, request, 0, 0, 0, RaidWire.DENIED);
			}
			return;
		}
		
		final Channel mark = channel.raidStatus();
		if (mark._changing.get() != 0)
		{
			return;
		}
		
		if (request.operation() == 2)
		{
			final Subscription subscription = ACTIVE.get(client);
			if (subscription != null)
			{
				subscription.renew(request);
			}
			return;
		}
		
		if (!client.raidStatusBudget().take(1, System.nanoTime()))
		{
			return;
		}
		
		if (request.operation() == 4)
		{
			roster(client, request, channel, mark);
			return;
		}
		
		if (request.operation() == 3)
		{
			final Subscription subscription = ACTIVE.get(client);
			if (subscription != null)
			{
				subscription.target(request);
			}
			return;
		}
		
		if (request.operation() != 0)
		{
			return;
		}
		
		if ((request.epoch() != 0) && ((request.epoch() != mark._epoch) || (request.revision() != mark._revision.get())))
		{
			reply(client, request, 0, mark._epoch, mark._revision.get(), RaidWire.CHANGED);
			return;
		}
		
		synchronized (ACTIVE)
		{
			disconnect(client);
			long viewers = 0;
			for (Subscription value : ACTIVE.values())
			{
				if (value._channel == channel)
				{
					viewers++;
				}
			}
			
			if ((ACTIVE.size() >= 256) || (viewers >= 32))
			{
				reply(client, request, 0, mark._epoch, mark._revision.get(), RaidWire.BUSY);
				return;
			}
			
			final Subscription subscription = new Subscription(client, request, channel, mark);
			if (!subscription.capture())
			{
				reply(client, request, 0, mark._epoch, mark._revision.get(), RaidWire.CHANGED);
				return;
			}
			
			ACTIVE.put(client, subscription);
			subscription.start();
		}
	}
	
	private static void reply(GameClient client, RaidWire.Request request, long generation, long epoch, long revision, int reason)
	{
		client.sendPacket(new RaidStatusReply(RaidWire.result(request.token(), generation, epoch, revision, 0, reason), () -> true));
	}
	
	private static void roster(GameClient client, RaidWire.Request request, CommandChannel channel, Channel mark)
	{
		final long revision = mark._revision.get();
		final List<Party> parties = new ArrayList<>(channel.getParties());
		final int total = parties.size();
		if ((request.offset() > total) || ((request.epoch() != 0) && ((request.epoch() != mark._epoch) || (request.revision() != revision))))
		{
			reply(client, request, 0, mark._epoch, revision, RaidWire.CHANGED);
			return;
		}
		
		final List<RaidWire.Party> page = new ArrayList<>(Math.min(256, total - request.offset()));
		for (int index = request.offset(); (index < total) && (page.size() < 256); index++)
		{
			final Party party = parties.get(index);
			page.add(new RaidWire.Party(party.getLeaderObjectId(), party.getRetainedMemberCount(), party.getLeaderName()));
		}
		
		final byte[] body = RaidWire.roster(request.token(), mark._epoch, revision, request.offset(), total, channel.getRetainedMemberCount(), channel.getLeaderName(), channel.getLootRouting(), page);
		final long now = System.nanoTime();
		if (!mark._baseline.take(body.length, now) || !GLOBAL_BASELINE.take(body.length, now) || !mark._output.take(body.length, now) || !GLOBAL.take(body.length, now))
		{
			reply(client, request, 0, mark._epoch, revision, RaidWire.BUSY);
			return;
		}
		
		final Player viewer = client.getPlayer();
		if ((channel(client) == channel) && (mark._revision.get() == revision) && (mark._changing.get() == 0))
		{
			client.sendPacket(new RaidStatusReply(body, () -> eligible(client) && (mark._changing.get() == 0) && (mark._revision.get() == revision) && (client.getPlayer() == viewer)));
		}
	}
	
	/**
	 * Party and channel mutations invalidate captured output before they change membership.
	 * @param channel the affected channel, or {@code null}
	 */
	public static void beginChange(CommandChannel channel)
	{
		if (channel != null)
		{
			channel.raidStatus()._changing.incrementAndGet();
			changed(channel);
		}
	}
	
	public static void endChange(CommandChannel channel)
	{
		if (channel != null)
		{
			changed(channel);
			channel.raidStatus()._changing.decrementAndGet();
		}
	}
	
	public static void changed(CommandChannel channel)
	{
		if (channel == null)
		{
			return;
		}
		
		channel.raidStatus()._revision.incrementAndGet();
		if (ACTIVE.isEmpty())
		{
			return;
		}
		
		for (Subscription subscription : ACTIVE.values())
		{
			if (subscription._channel == channel)
			{
				subscription.close(RaidWire.CHANGED, true);
			}
		}
	}
	
	public static void disconnect(GameClient client)
	{
		final Subscription subscription = ACTIVE.get(client);
		if (subscription != null)
		{
			subscription.close(RaidWire.CLOSED, false);
		}
	}
	
	private record Member(Player player, PartyRoster.Identity identity, Party party, int partyIndex, int lifetime)
	{
	}
	
	public static final class Subscription
	{
		private final GameClient _client;
		private final CommandChannel _channel;
		private final Channel _mark;
		private final long _token;
		private final long _generation = SERIAL.getAndIncrement();
		private final long _revision;
		private final int[] _interests;
		private final AtomicBoolean _valid = new AtomicBoolean(true);
		private final RaidBudget _output = new RaidBudget(10 * 1024, 32 * 1024);
		private final RaidBudget _renews = new RaidBudget(4, 4);
		private final List<Member> _members = new ArrayList<>(RaidWire.MAX_MEMBERS);
		private List<RaidWire.Status> _previous = List.of();
		private long _sequence;
		private long _acknowledged;
		private long _deadline;
		private long _nextRange;
		private int[] _ranges;
		private ScheduledFuture<?> _task;
		
		private Subscription(GameClient client, RaidWire.Request request, CommandChannel channel, Channel mark)
		{
			_client = client;
			_token = request.token();
			_channel = channel;
			_mark = mark;
			_revision = mark._revision.get();
			_interests = request.parties();
			_deadline = System.nanoTime() + 15_000_000_000L;
		}
		
		private boolean authorized()
		{
			return _valid.get() && (ACTIVE.get(_client) == this) && eligible(_client) && (channel(_client) == _channel) && (_mark._revision.get() == _revision) && (_mark._changing.get() == 0);
		}
		
		private boolean capture()
		{
			int found = 0;
			int index = 0;
			
			// One copy-on-write snapshot, avoiding a size and get race with membership edits.
			for (Party party : _channel.getParties())
			{
				boolean wanted = false;
				for (int interest : _interests)
				{
					if (interest == index)
					{
						wanted = true;
						break;
					}
				}
				
				if (wanted)
				{
					found++;
					for (PartyRoster.Member<Player> retained : party.rosterMembers())
					{
						if (_members.size() == RaidWire.MAX_MEMBERS)
						{
							return false;
						}
						
						final Player player = retained.connected() && Party.isConnected(retained.binding()) ? retained.binding() : null;
						_members.add(new Member(player, player == null ? retained.identity() : PartyRetention.identity(player), party, index, _members.size() + 1));
					}
				}
				
				index++;
			}
			
			if (found != _interests.length)
			{
				return false;
			}
			
			_ranges = new int[_members.size()];
			return _mark._revision.get() == _revision;
		}
		
		private synchronized void start()
		{
			if (!authorized())
			{
				close(RaidWire.DENIED, false);
				return;
			}
			
			final long now = System.nanoTime();
			final List<RaidWire.Status> statuses = sample(now);
			if (statuses == null)
			{
				close(RaidWire.CHANGED, true);
				return;
			}
			
			final List<RaidWire.Member> rows = new ArrayList<>(_members.size());
			for (int index = 0; index < _members.size(); index++)
			{
				final Member member = _members.get(index);
				rows.add(new RaidWire.Member(statuses.get(index), member.identity().id(), member.partyIndex(), member.identity().classId(), member.identity().level(), member.identity().name()));
			}
			
			_sequence = 1;
			_previous = statuses;
			final List<byte[]> pages = new ArrayList<>();
			for (int offset = 0; offset < Math.max(1, rows.size()); offset += RaidWire.MAX_BATCH)
			{
				pages.add(RaidWire.baseline(_token, _generation, _mark._epoch, _revision, _sequence, offset, rows));
			}
			
			long bytes = 0;
			for (byte[] page : pages)
			{
				bytes += page.length;
			}
			
			if (!budget(bytes, true, now))
			{
				close(RaidWire.BUSY, true);
				return;
			}
			
			send(RaidWire.result(_token, _generation, _mark._epoch, _revision, 0, RaidWire.ACCEPTED));
			for (byte[] page : pages)
			{
				send(page);
			}
			
			schedule();
		}
		
		private List<RaidWire.Status> sample(long now)
		{
			final List<RaidWire.Status> statuses = new ArrayList<>(_members.size());
			final Player owner = _client.getPlayer();
			final boolean measureRange = now >= _nextRange;
			for (int index = 0; index < _members.size(); index++)
			{
				final Member member = _members.get(index);
				final Player player = member.player();
				if (player == null)
				{
					if (member.party().getCommandChannel() != _channel)
					{
						return null;
					}
					
					statuses.add(new RaidWire.Status(index, member.lifetime(), 0, 0, 0, RaidWire.PRESENT, 0));
					continue;
				}
				
				if ((player.getParty() != member.party()) || (member.party().getCommandChannel() != _channel) || !member.party().containsPlayer(player) || (World.getInstance().getPlayer(player.getObjectId()) != player))
				{
					return null;
				}
				
				int flags = RaidWire.PRESENT;
				if (Party.isConnected(player))
				{
					flags |= RaidWire.ONLINE;
				}
				
				if (player.isDead())
				{
					flags |= RaidWire.DEAD;
				}
				
				final double hp = player.getCurrentHp();
				final double mp = player.getCurrentMp();
				final double cp = player.getCurrentCp();
				final double maxHp = player.getMaxHp();
				final double maxMp = player.getMaxMp();
				final double maxCp = player.getMaxCp();
				if (known(hp, maxHp))
				{
					flags |= RaidWire.KNOWN_HP;
				}
				
				if (known(mp, maxMp))
				{
					flags |= RaidWire.KNOWN_MP;
				}
				
				if (known(cp, maxCp))
				{
					flags |= RaidWire.KNOWN_CP;
				}
				
				// A 900-unit distance from the viewer, height included, measured at most once per second. Not a spell range or line-of-sight test.
				if (measureRange)
				{
					final double dx = (double) player.getX() - owner.getX();
					final double dy = (double) player.getY() - owner.getY();
					final double dz = (double) player.getZ() - owner.getZ();
					_ranges[index] = ((dx * dx) + (dy * dy) + (dz * dz)) <= (900.0 * 900) ? RaidWire.NEAR : RaidWire.FAR;
				}
				
				flags |= _ranges[index];
				statuses.add(new RaidWire.Status(index, member.lifetime(), percent(hp, maxHp), percent(mp, maxMp), percent(cp, maxCp), flags, 0));
			}
			
			if (measureRange)
			{
				_nextRange = now + 1_000_000_000L;
			}
			
			return statuses;
		}
		
		private static boolean known(double value, double maximum)
		{
			return Double.isFinite(value) && Double.isFinite(maximum) && (maximum > 0);
		}
		
		private static int percent(double value, double maximum)
		{
			return known(value, maximum) ? (int) Math.max(0, Math.min(10000, Math.round((value * 10000) / maximum))) : 0;
		}
		
		private boolean budget(long bytes, boolean baseline, long now)
		{
			return _output.take(bytes, now) && (!baseline || (_mark._baseline.take(bytes, now) && GLOBAL_BASELINE.take(bytes, now))) && _mark._output.take(bytes, now) && GLOBAL.take(bytes, now);
		}
		
		private void schedule()
		{
			if (_valid.get())
			{
				_task = ThreadPool.schedule(this::pump, 500);
			}
		}
		
		private synchronized void pump()
		{
			_task = null;
			final long now = System.nanoTime();
			if (!authorized())
			{
				close(RaidWire.CHANGED, true);
				return;
			}
			
			if (now >= _deadline)
			{
				close(RaidWire.EXPIRED, true);
				return;
			}
			
			// One unacknowledged frame bounds the output retained for a slow receiver.
			if (_acknowledged == _sequence)
			{
				final List<RaidWire.Status> statuses = sample(now);
				if (statuses == null)
				{
					close(RaidWire.CHANGED, true);
					return;
				}
				
				final long next = _sequence + 1;
				final byte[] body = statuses.equals(_previous) ? RaidWire.heartbeat(_token, _generation, _mark._epoch, _revision, next) : RaidWire.delta(_token, _generation, _mark._epoch, _revision, next, statuses);
				if (budget(body.length, false, now))
				{
					_sequence = next;
					_previous = statuses;
					send(body);
				}
			}
			
			schedule();
		}
		
		private void send(byte[] body)
		{
			if (authorized())
			{
				_client.sendPacket(new RaidStatusReply(body, () -> _valid.get() && FermataConfig.ENABLE_RAID_STATUS));
			}
		}
		
		private synchronized void renew(RaidWire.Request request)
		{
			if (!matches(request) || !authorized() || !_renews.take(1, System.nanoTime()) || (request.sequence() > _sequence))
			{
				return;
			}
			
			_acknowledged = Math.max(_acknowledged, request.sequence());
			_deadline = System.nanoTime() + 15_000_000_000L;
		}
		
		private boolean matches(RaidWire.Request request)
		{
			return (request.token() == _token) && (request.generation() == _generation) && (request.epoch() == _mark._epoch) && (request.revision() == _revision);
		}
		
		private synchronized void target(RaidWire.Request request)
		{
			if (!matches(request) || !authorized() || (request.slot() >= _members.size()))
			{
				return;
			}
			
			final Member member = _members.get(request.slot());
			final Player target = member.player();
			final Player owner = _client.getPlayer();
			if (!Party.isConnected(target) || (member.lifetime() != request.lifetime()) || (target.getParty() != member.party()) || (member.party().getCommandChannel() != _channel) || (World.getInstance().getPlayer(target.getObjectId()) != target))
			{
				return;
			}
			
			// The guards of Mobius's Action packet that apply to a plain click on a player. FERMATA-ADAPT: keep in step with clientpackets/Action if the pack changes it.
			if (owner.inObserverMode() || (owner.getActiveRequester() != null) || !target.isVisibleFor(owner) || ((target.getInstanceId() != owner.getInstanceId()) && (owner.getInstanceId() != -1)))
			{
				return;
			}
			
			// An ordinary click, never forced, no Shift and with no interact step, so it never turns into an attack.
			if (owner.getTarget() != target)
			{
				target.onAction(owner, false);
			}
		}
		
		public synchronized void close(int reason, boolean notice)
		{
			if (!_valid.getAndSet(false))
			{
				return;
			}
			
			if (_task != null)
			{
				_task.cancel(false);
			}
			
			_task = null;
			ACTIVE.remove(_client, this);
			if (notice && eligible(_client))
			{
				_client.sendPacket(new RaidStatusReply(RaidWire.result(_token, _generation, _mark._epoch, _mark._revision.get(), reason == RaidWire.CHANGED ? 5 : 6, reason), () -> true));
			}
			
			_members.clear();
			_previous = List.of();
		}
	}
}
