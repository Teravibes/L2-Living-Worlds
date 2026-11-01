package org.l2jmobius.gameserver.fermata.combatmeter;

import java.util.IdentityHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Attackable;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.actor.instance.Cubic;
import org.l2jmobius.gameserver.model.skill.Skill;

/** One immutable solo/party capture roster. Network admission owns creation/last-observer close;
 * no player request can supply this roster or metadata. This class does not enable a capability.
 * Metadata registration happens before entering an HP commit lock. Only primitive queue offers
 * run within that lock. The registry is bounded and is empty when recording is off.
 */
public final class CombatScope implements AutoCloseable, TelemetryBatch.Metadata
{
	public static final int MAX_SCOPES = 128, MAX_MEMBERS = 9, MAX_ACTORS = 511, MAX_ABILITIES = 1023;
	private static final MemberRegistry MEMBERS = new MemberRegistry();
	private static final Object REGISTRY_LOCK = new Object();
	private static final AtomicLong NEXT_EPOCH = new AtomicLong();
	private static volatile int activeScopes;
	private static final VarHandle COVERAGE;
	
	static
	{
		try
		{
			COVERAGE = MethodHandles.lookup().findVarHandle(CombatScope.class, "_coverageBits", int.class);
		}
		catch (ReflectiveOperationException error)
		{
			throw new ExceptionInInitializerError(error);
		}
	}
	
	private final long _epoch;
	private final Creature[] _members;
	private final CaptureQueue _queue = new CaptureQueue();
	private final HealthCapture.Recorder _recorder;
	private final LongSupplier _elapsedMs;
	private final IdentityHashMap<Object, Integer> _actorIds = new IdentityHashMap<>();
	private final IdentityHashMap<Skill, Integer> _abilityIds = new IdentityHashMap<>();
	private final TelemetryBatch.Actor[] _actors = new TelemetryBatch.Actor[MAX_ACTORS + 1];
	private final TelemetryBatch.Ability[] _abilities = new TelemetryBatch.Ability[MAX_ABILITIES + 1];
	private int _actorCount, _abilityCount;
	private final Npc[] _observedNpcs = new Npc[MAX_ACTORS + 1];
	private final CombatNpcObservers.Watch[] _npcWatches = new CombatNpcObservers.Watch[MAX_ACTORS + 1];
	private volatile boolean _closed;
	private long _budget = ScopeBudget.BASE_BYTES;
	
	private CombatScope(Creature[] members, LongSupplier elapsedMs)
	{
		_epoch = NEXT_EPOCH.incrementAndGet();
		if (_epoch <= 0)
		{
			throw new IllegalStateException("Combat epoch space exhausted");
		}
		_members = members.clone();
		_elapsedMs = elapsedMs;
		_recorder = new HealthCapture.Recorder(_queue, elapsedMs);
	}
	
	/** Called only after server-side admission has frozen the authenticated solo/party roster.
	 * A conflicting active scope must be retired by the owner, never merged by a combat hook.
	 * Creation is bounded; refusal keeps gameplay and any existing scope unchanged.
	 */
	static CombatScope open(Creature[] roster, LongSupplier elapsedMs)
	{
		if (roster == null || roster.length == 0 || roster.length > MAX_MEMBERS)
		{
			return null;
		}
		synchronized (REGISTRY_LOCK)
		{
			if (activeScopes == MAX_SCOPES)
			{
				return null;
			}
			for (int i = 0; i < roster.length; i++)
			{
				if (roster[i] == null || MEMBERS.containsKey(roster[i]))
				{
					return null;
				}
				for (int j = 0; j < i; j++)
				{
					if (roster[i] == roster[j])
					{
						return null;
					}
				}
			}
			if (!ScopeBudget.claim(ScopeBudget.BASE_BYTES))
			{
				return null;
			}
			final CombatScope scope;
			try
			{
				scope = new CombatScope(roster, elapsedMs);
			}
			catch (RuntimeException failure)
			{
				ScopeBudget.release(ScopeBudget.BASE_BYTES);
				return null;
			}
			try
			{
				for (Creature member : roster)
				{
					scope.introduce(member, 0, 0);
				}
			}
			catch (RuntimeException failure)
			{
				scope._recorder.close();
				ScopeBudget.release(scope._budget);
				return null;
			}
			if (scope._queue.isClosed())
			{
				scope._recorder.close();
				ScopeBudget.release(scope._budget);
				return null;
			}
			for (Creature member : roster)
			{
				MEMBERS.put(member, scope);
			}
			activeScopes++;
			return scope;
		}
	}
	
	/** Authority derives the roster from the live authenticated character, never packet IDs.
	 * The caller must install membership barriers and retain observer ownership before publishing
	 * a subscription acknowledgement. This factory alone is not a subscription service.
	 */
	static CombatScope openAuthorized(Player player, LongSupplier elapsedMs)
	{
		if (player == null)
		{
			return null;
		}
		final var party = player.getParty();
		synchronized (party == null ? player : party)
		{
			return openAuthorizedLocked(player, party, elapsedMs);
		}
	}
	
	static CombatScope openAuthorizedLocked(Player player, org.l2jmobius.gameserver.model.groups.Party party, LongSupplier elapsedMs)
	{
		if (!Thread.holdsLock(party == null ? player : party))
		{
			throw new IllegalStateException("Combat admission needs the membership lock");
		}
		if (player.getParty() != party || (party != null && !party.getMembers().contains(player)))
		{
			return null;
		}
		final Creature[] roster = party == null ? new Creature[] {player} : party.getMembers().toArray(Creature[]::new);
		final CombatScope scope = open(roster, elapsedMs);
		if (scope == null)
		{
			return null;
		}
		// Direct setParty writes before registry publication are caught here. A later write
		// sees the published scope in membershipChanging and closes its capture cursor.
		for (Creature member : roster)
		{
			if (((Player) member).getParty() != party)
			{
				scope.close();
				return null;
			}
			// FERMATA-ADAPT: without party retention Mobius writes the member list without a party monitor, so a concurrent add is caught here: the roster must still be the whole party once it is published.
		}
		if (party != null && party.getMembers().size() != roster.length)
		{
			scope.close();
			return null;
		}
		scope.seedEngagements();
		return scope;
	}
	
	/** Call inside the authoritative party/player membership lock, before its roster/link write.
	 * Closing the atomic capture cursor precedes the mutation; no network/service lock is taken. */
	public static void membershipChanging(Creature member)
	{
		if (activeScopes == 0 || member == null)
		{
			return;
		}
		final CombatScope scope = MEMBERS.get(member);
		if (scope != null)
		{
			scope.invalidate(CaptureQueue.Stop.SCOPE_CHANGE);
		}
	}
	
	public static void partyChanging(org.l2jmobius.gameserver.model.groups.Party party)
	{
		if (activeScopes == 0)
		{
			return;
		}
		for (Creature member : party.getMembers())
		{
			membershipChanging(member);
		}
	}
	
	private boolean reserveMetadata()
	{
		if (!ScopeBudget.claim(ScopeBudget.METADATA_BYTES))
		{
			_queue.close(CaptureQueue.Stop.FULL);
			return false;
		}
		_budget += ScopeBudget.METADATA_BYTES;
		return true;
	}
	
	public long epoch()
	{
		return _epoch;
	}
	
	CaptureQueue queue()
	{
		return _queue;
	}
	
	static CombatScope scope(Creature actor)
	{
		if (activeScopes == 0 || actor == null)
		{
			return null;
		}
		final CombatScope direct = MEMBERS.get(actor);
		if (direct != null)
		{
			return direct._closed ? null : direct;
		}
		final Player owner = actingPlayer(actor, ownership(actor));
		final CombatScope owned = owner == null ? null : MEMBERS.get(owner);
		return owned == null || owned._closed ? null : owned;
	}
	
	static boolean recording()
	{
		return activeScopes != 0;
	}
	
	static CombatOwnership ownership(Creature actor)
	{
		return actor instanceof Summon summon ? summon.getCombatOwnership() : null;
	}
	
	static Player actingPlayer(Creature actor, CombatOwnership ownership)
	{
		return actor == null ? null : ownership == null ? actor.asPlayer() : ownership.owner();
	}
	
	static CombatScope sourceScope(Creature actor, CombatOwnership ownership)
	{
		return ownership == null ? scope(actor) : scope(ownership.owner());
	}
	
	private int identity(Creature actor)
	{
		return identity(actor, ownership(actor));
	}
	
	private synchronized int identity(Creature actor, CombatOwnership ownership)
	{
		if (_closed || actor == null)
		{
			return 0;
		}
		final Object key = ownership == null ? actor : ownership;
		final Integer existing = _actorIds.get(key);
		final Player actingPlayer = actingPlayer(actor, ownership);
		final Integer owner = actingPlayer == null || actor == actingPlayer ? null : _actorIds.get(actingPlayer);
		if (existing != null)
		{
			return existing;
		}
		// Players outside this roster and their summons never become hostile NPC metadata.
		if ((actingPlayer != null && owner == null) || (actor instanceof Summon && owner == null))
		{
			return 0;
		}
		return introduce(actor, key, owner == null ? 0 : owner, owner == null ? 2 : 1);
	}
	
	/** Cubics have no world object. Their Java lifetime and immutable owner define a distinct
	 * owned source; replacing the same cubic type creates a new identity in this scope. */
	private synchronized int identity(Cubic cubic)
	{
		if (_closed || cubic == null)
		{
			return 0;
		}
		final Integer owner = _actorIds.get(cubic.getOwner());
		if (owner == null || actor(owner).role() != 0)
		{
			return 0;
		}
		final Integer existing = _actorIds.get(cubic);
		if (existing != null)
		{
			return existing;
		}
		if (_actorCount == MAX_ACTORS)
		{
			_queue.close(CaptureQueue.Stop.FULL);
			return 0;
		}
		final long lifetime = cubic.getCombatMeterLifetime();
		if (lifetime == 0)
		{
			_queue.close(CaptureQueue.Stop.FULL);
			return 0;
		}
		if (!reserveMetadata())
		{
			return 0;
		}
		final int id =++_actorCount;
		final String name = switch (cubic.getId())
		{
			case Cubic.STORM_CUBIC -> "Storm Cubic";
			case Cubic.VAMPIRIC_CUBIC -> "Vampiric Cubic";
			case Cubic.LIFE_CUBIC -> "Life Cubic";
			case Cubic.VIPER_CUBIC -> "Viper Cubic";
			case Cubic.POLTERGEIST_CUBIC -> "Poltergeist Cubic";
			case Cubic.BINDING_CUBIC -> "Binding Cubic";
			case Cubic.AQUA_CUBIC -> "Aqua Cubic";
			case Cubic.SPARK_CUBIC -> "Spark Cubic";
			case Cubic.ATTRACT_CUBIC -> "Attract Cubic";
			default -> "Cubic";
		}
		;
		_actors[id] = new TelemetryBatch.Actor(id, 0, lifetime, owner, 1, -1, false, name);
		_actorIds.put(cubic, id);
		_queue.offer(_elapsedMs.getAsLong(), 0, id, 0, 0, 0, 0, 0, 0, 0);
		return id;
	}
	
	private int introduce(Creature actor, long owner, int role)
	{
		return introduce(actor, actor, owner, role);
	}
	
	private int introduce(Creature actor, Object key, long owner, int role)
	{
		if (_actorCount == MAX_ACTORS)
		{
			_queue.close(CaptureQueue.Stop.FULL);
			return 0;
		}
		final long lifetime = key instanceof CombatOwnership ownership ? ownership.getCombatMeterLifetime() : actor.getCombatMeterLifetime();
		if (lifetime == 0)
		{
			_queue.close(CaptureQueue.Stop.FULL);
			return 0;
		}
		if (!reserveMetadata())
		{
			return 0;
		}
		final int id =++_actorCount;
		final int classId = actor instanceof Player player ? player.getPlayerClass().getId() : -1;
		_actors[id] = new TelemetryBatch.Actor(id, actor.getObjectId(), lifetime, owner, role, classId, actor.isDead(), displayName(actor.getName()));
		_actorIds.put(key, id);
		_queue.offer(_elapsedMs.getAsLong(), 0, id, 0, 0, 0, 0, 0, 0, 0);
		if (actor instanceof Npc npc)
		{
			_observedNpcs[id] = npc;
			_npcWatches[id] = CombatNpcObservers.add(npc, this, id);
			if (_npcWatches[id] == null)
			{
				_queue.close(CaptureQueue.Stop.CONTENTION);
			}
		}
		return id;
	}
	
	private synchronized int ability(Skill skill)
	{
		if (_closed || skill == null)
		{
			return 0;
		}
		final Integer existing = _abilityIds.get(skill);
		if (existing != null)
		{
			return existing;
		}
		if (_abilityCount == MAX_ABILITIES)
		{
			_queue.close(CaptureQueue.Stop.FULL);
			return 0;
		}
		if (!reserveMetadata())
		{
			return 0;
		}
		final int id =++_abilityCount;
		_abilities[id] = new TelemetryBatch.Ability(id, skill.getId(), skill.getLevel(), displayName(skill.getName()));
		_abilityIds.put(skill, id);
		_queue.offer(_elapsedMs.getAsLong(), 1, id, 0, 0, 0, 0, 0, 0, 0);
		return id;
	}
	
	private final int[] _environmentalAbilities = new int[3];
	
	private synchronized int environmentAbility(CombatCapture.Environment environment)
	{
		if (_closed)
		{
			return 0;
		}
		final int index = environment.ordinal();
		if (_environmentalAbilities[index] != 0)
		{
			return _environmentalAbilities[index];
		}
		if (_abilityCount == MAX_ABILITIES)
		{
			_queue.close(CaptureQueue.Stop.FULL);
			return 0;
		}
		if (!reserveMetadata())
		{
			return 0;
		}
		final int id =++_abilityCount;
		_abilities[id] = new TelemetryBatch.Ability(id, 0, 0, environment.label);
		_queue.offer(_elapsedMs.getAsLong(), 1, id, 0, 0, 0, 0, 0, 0, 0);
		_environmentalAbilities[index] = id;
		return id;
	}
	
	private int _reflectAbility;
	
	/** Basic-attack damage reflection has no skill; name it instead of reporting Unknown. */
	private synchronized int reflectAbility()
	{
		if (_closed)
		{
			return 0;
		}
		if (_reflectAbility != 0)
		{
			return _reflectAbility;
		}
		if (_abilityCount == MAX_ABILITIES)
		{
			_queue.close(CaptureQueue.Stop.FULL);
			return 0;
		}
		if (!reserveMetadata())
		{
			return 0;
		}
		final int id =++_abilityCount;
		_abilities[id] = new TelemetryBatch.Ability(id, 0, 0, "Reflected damage");
		_queue.offer(_elapsedMs.getAsLong(), 1, id, 0, 0, 0, 0, 0, 0, 0);
		_reflectAbility = id;
		return id;
	}
	
	private int _attackAbility;
	
	private synchronized int attackAbility()
	{
		if (_closed)
		{
			return 0;
		}
		if (_attackAbility != 0)
		{
			return _attackAbility;
		}
		if (_abilityCount == MAX_ABILITIES)
		{
			_queue.close(CaptureQueue.Stop.FULL);
			return 0;
		}
		if (!reserveMetadata())
		{
			return 0;
		}
		final int id =++_abilityCount;
		_abilities[id] = new TelemetryBatch.Ability(id, 0, 0, "Attack");
		_queue.offer(_elapsedMs.getAsLong(), 1, id, 0, 0, 0, 0, 0, 0, 0);
		_attackAbility = id;
		return id;
	}
	
	long outcome(Creature source, Creature target, Skill skill, boolean basicAttack, int known, int flags)
	{
		return outcome(source, target, skill, basicAttack, known, flags, null);
	}
	
	long outcome(Creature source, Creature target, Skill skill, boolean basicAttack, int known, int flags, Cubic cubic)
	{
		return outcome(source, target, skill, basicAttack, known, flags, cubic, ownership(source));
	}
	
	long outcome(Creature source, Creature target, Skill skill, boolean basicAttack, int known, int flags, Cubic cubic, CombatOwnership ownership)
	{
		return outcome(source, target, skill, basicAttack, false, known, flags, cubic, ownership, HealthCapture.DIRECT, 0, -1);
	}
	
	/** A resolved result with its measurement-v2 causal fields. parent is an earlier record of
	 * this epoch or zero; resolved is the landed post-mitigation amount in units, or negative. */
	long outcome(Creature source, Creature target, Skill skill, boolean basicAttack, boolean reflection, int known, int flags, Cubic cubic, CombatOwnership ownership, int origin, long parent, long resolved)
	{
		if (_closed || _queue.isClosed())
		{
			return 0;
		}
		if (actingPlayer(source, ownership) != null && target.asPlayer() != null)
		{
			unsupported();
			return 0;
		}
		final int sourceId = cubic == null ? identity(source, ownership) : identity(cubic), targetId = identity(target);
		if (targetId == 0)
		{
			return 0;
		}
		final int sourceRole = sourceId == 0 ? -1 : actor(sourceId).role(), targetRole = actor(targetId).role();
		if (!((targetRole == 2 && (sourceRole == 0 || sourceRole == 1)) || (targetRole != 2 && (sourceRole == 2 || sourceRole == -1))))
		{
			return 0;
		}
		hostile(sourceRole == 2 ? sourceId : targetRole == 2 ? targetId : 0);
		final int ability = basicAttack ? attackAbility() : reflection ? reflectAbility() : ability(skill);
		if (ability == 0)
		{
			coverage(8);
		}
		if (known != 63)
		{
			coverage(9);
		}
		final boolean landed = (flags & 1) != 0 && resolved >= 0;
		final int fields = (parent > 0 ? 1 : 0) | (landed ? 2 : 0);
		return CaptureQueue.sequence(_queue.offer(_elapsedMs.getAsLong(), 2L | ((long) known << 8) | ((long) flags << 16) | ((long) origin << 24) | ((long) fields << 32), sourceId, targetId, ability, parent > 0 ? parent : 0, landed ? resolved : 0, 0, 0, 0));
	}
	
	long application(Creature source, Skill skill)
	{
		return application(source, skill, null);
	}
	
	/** Returns the completed application's record sequence, or zero when not recorded. */
	long application(Creature source, Skill skill, Cubic cubic)
	{
		if (_closed || _queue.isClosed())
		{
			return 0;
		}
		final int actor = cubic == null ? identity(source) : identity(cubic);
		if (actor == 0 || this.actor(actor).role() == 2)
		{
			return 0;
		}
		final int ability = ability(skill);
		if (ability == 0)
		{
			coverage(8);
		}
		return CaptureQueue.sequence(_queue.offer(_elapsedMs.getAsLong(), 4, actor, 0, ability, 0, 0, 0, 0, 0));
	}
	
	/** Open one committed damage/healing leaf; damage outcomes are separate formula hooks.
	 * Until those hooks are present the missing-outcome coverage bit remains explicit.
	 */
	HealthCapture.Attempt health(Creature target, Creature source, Skill skill, int category, double expectedBefore, double request, boolean wasteEligible)
	{
		return health(target, source, skill, category, expectedBefore, request, wasteEligible, null);
	}
	
	HealthCapture.Attempt health(Creature target, Creature source, Skill skill, int category, double expectedBefore, double request, boolean wasteEligible, CombatCapture.Result result)
	{
		return health(target, source, skill, category, expectedBefore, request, wasteEligible, result, result == null ? null : result.cubic());
	}
	
	HealthCapture.Attempt health(Creature target, Creature source, Skill skill, int category, double expectedBefore, double request, boolean wasteEligible, CombatCapture.Result result, Cubic cubic)
	{
		return health(target, source, skill, category, expectedBefore, request, wasteEligible, result, cubic, result == null ? ownership(source) : result.ownership());
	}
	
	HealthCapture.Attempt health(Creature target, Creature source, Skill skill, int category, double expectedBefore, double request, boolean wasteEligible, CombatCapture.Result result, Cubic cubic, CombatOwnership ownership)
	{
		return health(target, source, skill, category, expectedBefore, request, wasteEligible, result, cubic, ownership, -1, 0);
	}
	
	/** origin -1 derives the leaf's origin from its result: environment, a transfer leaf (a
	 * recipient other than the outcome's target) or the outcome's own origin. cause is used
	 * only without a resolved result, e.g. a periodic heal's completed application. */
	HealthCapture.Attempt health(Creature target, Creature source, Skill skill, int category, double expectedBefore, double request, boolean wasteEligible, CombatCapture.Result result, Cubic cubic, CombatOwnership ownership, int origin, long cause)
	{
		if (_closed || _queue.isClosed())
		{
			return null;
		}
		if (cubic != null && cubic.getOwner() != source)
		{
			_queue.close(CaptureQueue.Stop.INVALID_RESERVATION);
			return null;
		}
		final var environment = result == null ? null : result.environment();
		final boolean environmental = environment != null && result.scope() == this && result.source() == source;
		if (!environmental && category == HealthCapture.DAMAGE && actingPlayer(source, ownership) != null && target.asPlayer() != null)
		{
			unsupported();
			return null;
		}
		final int targetId = identity(target);
		final int sourceId = environmental ? 0 : (category == HealthCapture.HEALING || category == HealthCapture.REDISTRIBUTION) && sourceScope(source, ownership) != this ? 0 : cubic == null ? identity(source, ownership) : identity(cubic);
		final boolean resolved = result != null && result.scope() == this && result.source() == source && result.sequence() != 0;
		final int abilityId = environmental ? environmentAbility(environment) : resolved && result.basicAttack() ? attackAbility() : resolved && result.reflection() ? reflectAbility() : ability(skill);
		if (targetId == 0)
		{
			return null;
		}
		final int targetRole = actor(targetId).role();
		final int sourceRole = sourceId == 0 ? -1 : actor(sourceId).role();
		if (category == HealthCapture.DAMAGE)
		{
			if (!((targetRole == 2 && (sourceRole == 0 || sourceRole == 1)) || (targetRole != 2 && (sourceRole == 2 || sourceRole == -1))))
			{
				coverage(7);
				return null;
			}
			hostile(sourceRole == 2 ? sourceId : targetRole == 2 ? targetId : 0);
			if (!resolved && !environmental)
			{
				coverage(9);
			}
		}
		else if ((category == HealthCapture.HEALING || category == HealthCapture.REDISTRIBUTION) && (targetRole == 2 || sourceRole == 2))
		{
			return null;
		}
		if ((category <= HealthCapture.HEALING || category == HealthCapture.REDISTRIBUTION) && ((!environmental && source != null && sourceId == 0) || abilityId == 0))
		{
			coverage(8);
		}
		final int leaf = origin >= 0 ? origin : environmental ? HealthCapture.ENVIRONMENTAL : resolved && category == HealthCapture.DAMAGE && result.target() != target ? HealthCapture.TRANSFERRED : resolved ? result.origin() : HealthCapture.DIRECT;
		return _recorder.attempt(target.getStatus(), sourceId, targetId, abilityId, resolved ? result.sequence() : cause, category, expectedBefore, request, wasteEligible, resolved ? result.known() : 0, resolved ? result.flags() : 0, leaf);
	}
	
	private void coverage(int reason)
	{
		// Sticky per-epoch flags avoid a coverage record for every hot-path observation.
		final int bit = 1 << reason;
		if (((int) COVERAGE.getAndBitwiseOr(this, bit) & bit) == 0)
		{
			_queue.offer(_elapsedMs.getAsLong(), 9, reason, 0, 0, 0, 0, 0, 0, 0);
		}
	}
	
	@SuppressWarnings("unused")
	private volatile int _coverageBits;
	
	/** A newly admitted observer must receive sticky source-quality flags after its snapshot.
	 * Repeating flags changes no totals and keeps each observation in the common ordered feed. */
	void repeatCoverage()
	{
		final int flags = _coverageBits;
		for (int reason = 0; reason <= 14; reason++)
		{
			if ((flags & (1 << reason)) != 0)
			{
				_queue.offer(_elapsedMs.getAsLong(), 9, reason, 0, 0, 0, 0, 0, 0, 0);
			}
		}
	}
	
	void invalidate(CaptureQueue.Stop reason)
	{
		_queue.close(reason);
	}
	
	void unsupported()
	{
		coverage(7);
		_queue.close(CaptureQueue.Stop.UNSUPPORTED_CONTEXT);
	}
	
	int lifecycleCubic(Cubic cubic)
	{
		return _closed || _queue.isClosed() ? 0 : identity(cubic);
	}
	
	int lifecycleActor(Creature actor)
	{
		return lifecycleActor(actor, ownership(actor));
	}
	
	int lifecycleActor(Creature actor, CombatOwnership ownership)
	{
		return _closed || _queue.isClosed() ? 0 : identity(actor, ownership);
	}
	
	void lifecycle(long actor, long killer, long cause, boolean revived)
	{
		if (!_closed)
		{
			_queue.offer(_elapsedMs.getAsLong(), revived ? 6 : 5, actor, killer, cause, 0, 0, 0, 0, 0);
		}
	}
	
	private void seedEngagements()
	{
		// A one-time authority read makes enabling mid-pull explicitly partial, even if the
		// next hit has not happened. No scan is retained or scheduled for an Off observer.
		for (Creature member : _members)
		{
			World.getInstance().forEachVisibleObject(member, Npc.class, npc ->
			{
				if (!_queue.isClosed() && npc.isSpawned() && hasHostileTarget(npc))
				{
					hostile(identity(npc));
				}
			});
		}
	}
	
	private void hostile(int actor)
	{
		if (actor <= 0)
		{
			return;
		}
		final var npc = _observedNpcs[actor];
		final var watch = _npcWatches[actor];
		if (npc != null && watch != null && !npc.isDead())
		{
			watch.active(true);
		}
	}
	
	void engagement(int actor, boolean active)
	{
		if (!_closed)
		{
			_queue.offer(_elapsedMs.getAsLong(), 11, actor, active ? 1 : 0, 0, 0, 0, 0, 0, 0);
		}
	}
	
	private boolean includes(Creature actor)
	{
		if (actor == null)
		{
			return false;
		}
		Creature owner = actor.asPlayer();
		for (Creature member : _members)
		{
			if (member == actor || member == owner)
			{
				return true;
			}
		}
		return false;
	}
	
	private boolean validTarget(Npc npc, Creature actor)
	{
		return includes(actor) && !actor.isAlikeDead() && actor.isSpawned() && npc.isInSurroundingRegion(actor);
	}
	
	boolean hasLiveParticipant(Npc npc)
	{
		for (Creature member : _members)
		{
			if (validTarget(npc, member))
			{
				return true;
			}
			if (member instanceof Player player && validTarget(npc, player.getSummon()))
			{
				return true;
			}
		}
		return false;
	}
	
	boolean hasHostileTarget(Npc npc)
	{
		if (!npc.isAttackable() || npc.isAlikeDead() || !npc.hasAI())
		{
			return false;
		}
		final Attackable attackable = npc.asAttackable();
		for (Creature member : _members)
		{
			if (hated(attackable, member))
			{
				return true;
			}
			if (member instanceof Player player && hated(attackable, player.getSummon()))
			{
				return true;
			}
		}
		// FERMATA-ADAPT: Mobius has no desire queue to read here, so the current target and intention stand in for it. A pack with custom AI should check this reads true while its boss scripts attack.
		final WorldObject target = npc.getTarget();
		if (target == null || !target.isCreature() || !validTarget(npc, target.asCreature()))
		{
			return false;
		}
		final Intention intention = npc.getAI().getIntention();
		if (intention == Intention.ATTACK)
		{
			return npc.isAttackingNow();
		}
		return intention == Intention.CAST && npc.isCastingNow() && npc.getLastSkillCast() != null && npc.getLastSkillCast().hasNegativeEffect();
	}
	
	private boolean hated(Attackable attackable, Creature actor)
	{
		return validTarget(attackable, actor) && attackable.getHating(actor) > 0;
	}
	
	synchronized void retireNpc(Npc npc, int actor)
	{
		if (_closed || actor <= 0 || actor > _actorCount || _observedNpcs[actor] != npc)
		{
			return;
		}
		if (Integer.valueOf(actor).equals(_actorIds.get(npc)))
		{
			_actorIds.remove(npc);
		}
		_observedNpcs[actor] = null;
		_npcWatches[actor] = null;
	}
	
	@Override
	public synchronized TelemetryBatch.Actor actor(long id)
	{
		return id > 0 && id <= _actorCount ? _actors[(int) id] : null;
	}
	
	@Override
	public synchronized TelemetryBatch.Ability ability(int id)
	{
		return id > 0 && id <= _abilityCount ? _abilities[id] : null;
	}
	
	@Override
	public void close()
	{
		synchronized (REGISTRY_LOCK)
		{
			if (_closed)
			{
				return;
			}
			_closed = true;
			_recorder.close();
			synchronized (this)
			{
				for (int id = 1; id <= _actorCount; id++)
				{
					if (_observedNpcs[id] != null)
					{
						CombatNpcObservers.remove(_observedNpcs[id], this, id);
						_observedNpcs[id] = null;
						_npcWatches[id] = null;
					}
				}
				ScopeBudget.release(_budget);
				_budget = 0;
			}
			for (Creature member : _members)
			{
				MEMBERS.remove(member, this);
			}
			activeScopes--;
		}
	}
	
	private static String displayName(String name)
	{
		if (name == null || name.isBlank())
		{
			return "Unknown";
		}
		final StringBuilder clean = new StringBuilder();
		name.codePoints().filter(value -> !Character.isISOControl(value)).limit(80).forEach(clean::appendCodePoint);
		return clean.isEmpty() ? "Unknown" : clean.toString();
	}
}
