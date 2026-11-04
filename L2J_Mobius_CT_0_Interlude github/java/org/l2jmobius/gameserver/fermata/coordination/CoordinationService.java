package org.l2jmobius.gameserver.fermata.coordination;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.fermata.coordination.CoordinationState.Point;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Event-driven authority. No world or player scan, no timer, no cursor stream and no global scope lock.
 */
public final class CoordinationService
{
	private static final ConcurrentHashMap<Integer, Set<CoordinationScope>> TARGET_SCOPES = new ConcurrentHashMap<>();
	
	private CoordinationService()
	{
	}
	
	private static boolean capable(Player player)
	{
		final GameClient client = player.getClient();
		return FermataConfig.ENABLE_COORDINATION && (client != null) && (client.getPlayer() == player) && (client.getConnectionState() == ConnectionState.IN_GAME) && client.hasFermataCapability(FermataProtocol.COORDINATION);
	}
	
	private static CoordinationScope scope(Player player)
	{
		final Party party = player.getParty();
		return party == null ? player.coordinationSolo() : party.coordination();
	}
	
	public static void request(GameClient client, CoordinationWire.Request request)
	{
		final Player player = client.getPlayer();
		if ((player == null) || (player.getClient() != client) || !capable(player))
		{
			return;
		}
		
		for (int attempt = 0; attempt < 2; attempt++)
		{
			final CoordinationScope scope = scope(player);
			synchronized (scope)
			{
				if (!scope.owns(player))
				{
					continue;
				}
				
				final CoordinationView view = client.coordinationView();
				final long epoch = view.bind(scope);
				int outcome;
				if (!view.allow(request.operation() == 0, System.nanoTime()))
				{
					outcome = CoordinationWire.RATE_LIMITED;
				}
				else if (request.operation() == 0)
				{
					send(scope, player);
					outcome = CoordinationWire.ACCEPTED;
				}
				else if ((request.operation() == 7) && (scope._party == null))
				{
					outcome = CoordinationWire.INVALID_MARKER;
				}
				else if (!view.matches(scope, request.epoch()))
				{
					send(scope, player);
					outcome = CoordinationWire.STALE_SCOPE;
				}
				else
				{
					final int[] before = scope._state.targetIds();
					final CoordinationAuthority.Change change = CoordinationAuthority.apply(scope._state, request, epoch, scope.leaderId(), player.getObjectId(), player.inObserverMode(), new CoordinationAuthority.Resolver()
					{
						@Override
						public Object target(int objectId)
						{
							return validTarget(player, objectId);
						}
						
						@Override
						public Point ground(Point point)
						{
							return validGround(player, point);
						}
					});
					
					outcome = change.outcome();
					final WorldObject marked = (WorldObject) change.markedIdentity();
					if (change.changed())
					{
						index(scope, before);
						
						// A true despawn may have raced the first lookup before the reverse index had this entry. Check again after indexing.
						if ((marked != null) && (World.getInstance().findObject(marked.getObjectId()) != marked))
						{
							final int[] indexed = scope._state.targetIds();
							scope._state.despawn(marked.getObjectId(), marked);
							index(scope, indexed);
							outcome = CoordinationWire.INVALID_TARGET;
						}
						
						broadcast(scope);
					}
				}
				
				client.sendPacket(new FermataCoordination(CoordinationWire.RESULT_OPCODE, CoordinationWire.result(request.requestId(), epoch, outcome)));
				return;
			}
		}
	}
	
	/**
	 * The editor's current server-side target, still the same world object, visible, a creature (static objects are creatures in Mobius) and within the editor's surrounding regions, or the editor itself.
	 */
	private static WorldObject validTarget(Player player, int objectId)
	{
		final WorldObject target = player.getTarget();
		if ((target == null) || (target.getObjectId() != objectId) || (World.getInstance().findObject(objectId) != target) || !target.isSpawned() || !target.isCreature())
		{
			return null;
		}
		
		return (target == player) || (target.isVisibleFor(player) && player.isInSurroundingRegion(target)) ? target : null;
	}
	
	/**
	 * A beacon marks clicked ground, not a movement destination. Only the endpoint is validated, so there is no distance limit and no path check.
	 */
	private static Point validGround(Player player, Point point)
	{
		if (player.isInBoat() || player.isTeleporting())
		{
			return null;
		}
		
		// Arbitrary signed wire coordinates must fail before geodata is indexed.
		if ((point.x() < World.WORLD_X_MIN) || (point.x() > World.WORLD_X_MAX) || (point.y() < World.WORLD_Y_MIN) || (point.y() > World.WORLD_Y_MAX))
		{
			return null;
		}
		
		final GeoEngine geo = GeoEngine.getInstance();
		if (!geo.hasGeo(point.x(), point.y()))
		{
			return null;
		}
		
		final int height = geo.getHeight(point.x(), point.y(), point.z());
		return Math.abs((long) height - point.z()) <= 64 ? new Point(point.x(), point.y(), height) : null;
	}
	
	private static void index(CoordinationScope scope, int[] before)
	{
		for (int id : before)
		{
			if ((id != 0) && !scope._state.containsTarget(id))
			{
				TARGET_SCOPES.computeIfPresent(id, (key, set) ->
				{
					set.remove(scope);
					return set.isEmpty() ? null : set;
				});
			}
		}
		
		for (int id : scope._state.targetIds())
		{
			if (id != 0)
			{
				TARGET_SCOPES.compute(id, (key, value) ->
				{
					final Set<CoordinationScope> set = value == null ? ConcurrentHashMap.newKeySet() : value;
					set.add(scope);
					return set;
				});
			}
		}
	}
	
	private static void send(CoordinationScope scope, Player recipient)
	{
		if (!capable(recipient) || !scope.owns(recipient))
		{
			return;
		}
		
		final GameClient client = recipient.getClient();
		if ((client == null) || (client.getPlayer() != recipient))
		{
			return;
		}
		
		final int leader = scope.leaderId();
		if (leader <= 0)
		{
			return;
		}
		
		final CoordinationView view = client.coordinationView();
		final long epoch = view.bind(scope);
		client.sendPacket(new FermataCoordination(CoordinationWire.SNAPSHOT_OPCODE, CoordinationWire.snapshot(epoch, scope._state.revision(), leader, scope._state.membersCanEdit(), scope._state.targetIds(), scope._state.locations(view.hiddenLocationsThrough()))));
	}
	
	private static void broadcast(CoordinationScope scope)
	{
		if (scope._party == null)
		{
			send(scope, scope._solo);
		}
		else
		{
			for (Player member : scope._party.getMembers())
			{
				send(scope, member);
			}
		}
	}
	
	/**
	 * Sends the sender's current snapshot, typically after a party change moved them to a new scope.
	 * @param player the player
	 */
	public static void synchronize(Player player)
	{
		if (!capable(player))
		{
			return;
		}
		
		final CoordinationScope scope = scope(player);
		synchronized (scope)
		{
			if (scope.owns(player))
			{
				send(scope, player);
			}
		}
	}
	
	public static void partyChanged(Party party)
	{
		if (!FermataConfig.ENABLE_COORDINATION)
		{
			return;
		}
		
		boolean needed = false;
		for (Player member : party.getMembers())
		{
			if (capable(member))
			{
				needed = true;
				break;
			}
		}
		
		if (needed)
		{
			final CoordinationScope scope = party.coordination();
			synchronized (scope)
			{
				broadcast(scope);
			}
		}
	}
	
	/**
	 * A leadership change keeps every mark. The revision moves so clients take the next snapshot.
	 * @param party the party
	 */
	public static void leadershipChanged(Party party)
	{
		final CoordinationScope scope = party.existingCoordination();
		if (scope != null)
		{
			synchronized (scope)
			{
				scope._state.leadershipChanged();
			}
		}
	}
	
	/**
	 * Called before a player's party link changes. A new leader brings their markers; other joiners drop their solo state and bind to the shared party snapshot.
	 * @param player the player
	 * @param incoming the new party, or {@code null}
	 */
	public static void membershipChanging(Player player, Party incoming)
	{
		final CoordinationScope solo = player.existingCoordinationSolo();
		if ((solo != null) && (incoming != null) && (player.getParty() == null) && (incoming.getLeader() == player))
		{
			final CoordinationScope shared = incoming.coordination();
			synchronized (solo)
			{
				synchronized (shared)
				{
					shared._state.adoptMarkers(solo._state);
					index(shared, new int[16]);
				}
			}
		}
		
		clearSolo(player);
		final GameClient client = player.getClient();
		if ((client != null) && (client.getPlayer() == player))
		{
			client.coordinationView().reset();
		}
	}
	
	public static void clearSolo(Player player)
	{
		final CoordinationScope solo = player.existingCoordinationSolo();
		if (solo == null)
		{
			return;
		}
		
		synchronized (solo)
		{
			final int[] before = solo._state.targetIds();
			solo._state.clearAll();
			index(solo, before);
		}
	}
	
	public static void disband(Party party)
	{
		final CoordinationScope scope = party.existingCoordination();
		if (scope == null)
		{
			return;
		}
		
		synchronized (scope)
		{
			final int[] before = scope._state.targetIds();
			scope._state.clearAll();
			index(scope, before);
		}
	}
	
	/**
	 * After a teleport the editor's beacons are cleared for everyone, while any other member only stops seeing the beacons placed before the jump.
	 * @param player the teleported player
	 */
	public static void sceneChanged(Player player)
	{
		if (!capable(player))
		{
			return;
		}
		
		final CoordinationScope scope = scope(player);
		synchronized (scope)
		{
			if (!scope.owns(player))
			{
				return;
			}
			
			final boolean changed = (scope.leaderId() == player.getObjectId()) && scope._state.clearLocations();
			final GameClient client = player.getClient();
			if ((client == null) || (client.getPlayer() != player))
			{
				return;
			}
			
			client.coordinationView().sceneChanged(scope);
			if (changed)
			{
				broadcast(scope);
			}
			else
			{
				send(scope, player);
			}
		}
	}
	
	/**
	 * True world removal only. A player or summon in Mobius also passes through {@code World.removeObject} while teleporting; that is not a despawn.
	 * @param object the removed object
	 */
	public static void despawn(WorldObject object)
	{
		if (TARGET_SCOPES.isEmpty() || (object.isCreature() && object.asCreature().isTeleporting()))
		{
			return;
		}
		
		final Set<CoordinationScope> scopes = TARGET_SCOPES.get(object.getObjectId());
		if (scopes == null)
		{
			return;
		}
		
		// Never remove the whole id entry: a replacement actor can already have been marked.
		for (CoordinationScope scope : scopes)
		{
			synchronized (scope)
			{
				final int[] before = scope._state.targetIds();
				if (scope._state.despawn(object.getObjectId(), object))
				{
					index(scope, before);
					broadcast(scope);
				}
			}
		}
	}
}
