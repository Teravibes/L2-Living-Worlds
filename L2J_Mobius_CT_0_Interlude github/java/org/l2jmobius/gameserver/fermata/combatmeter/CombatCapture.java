package org.l2jmobius.gameserver.fermata.combatmeter;

import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.actor.instance.Cubic;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.stats.Formulas;
import org.l2jmobius.gameserver.model.skill.Skill;

/** Gameplay entry adapters. Captures actual setter leaves without changing virtual dispatch,
 * applying damage again, wrapping a nominal outer HP delta, or altering formula randomness.
 *
 * Skill damage and healing are effect handlers
 * under dist/game/data/scripts, and they call reduceCurrentHp and setCurrentHp directly. So this
 * code opens a lexical skill frame around each effect call in Skill and BuffInfo. Inside it the
 * reducers find their outcome by exact source/target/skill, the Formulas hooks report critical,
 * shield and resist on the frame's still-pending outcome, and a direct HP write by the handler
 * joins the frame through hpWrite.
 * FERMATA-ADAPT: review custom effect handlers. One that calls neither reduceCurrentHp nor
 * setCurrentHp stays unrecorded, and a handler that computes critical without Formulas reports no
 * critical. Heal handlers clamp before writing, so healing requests and overheal are reported as
 * unknown rather than as a false zero. */
public final class CombatCapture
{
	/** Named non-skill causes are explicit call-site evidence, never inferred from a null skill
	 * or self-attacker. They affect attribution only; the existing gameplay call stays intact. */
	public enum Environment
	{
		DROWNING("Drowning"), FALLING("Falling"), ZONE("Environmental damage");
		
		final String label;
		
		Environment(String label)
		{
			this.label = label;
		}
	}
	
	private static final int MAX_DEPTH = 16;
	private static final ThreadLocal<Origins> CURRENT = new ThreadLocal<>();
	private static final ThreadLocal<Results> RESULTS = new ThreadLocal<>();
	private static final ThreadLocal<Lifecycles> LIFECYCLES = new ThreadLocal<>();
	private static final ThreadLocal<Triggers> TRIGGERS = new ThreadLocal<>();
	private static final ThreadLocal<Application> APPLICATIONS = new ThreadLocal<>();
	private static final ThreadLocal<CubicHandler> CUBICS = new ThreadLocal<>();
	
	private CombatCapture()
	{
	}
	
	/** The delayed hit has actually reached its execution path. A perfect shield return never
	 * executes the physical critical formula. A zero result can also be the access-denied early
	 * return, so critical is unavailable there rather than copied from the planned roll. */
	public static Result basicAttack(Creature source, Creature target, boolean miss, boolean crit, byte shield, int damage)
	{
		if (!CombatScope.recording() || target == null || target.isDead())
		{
			return null;
		}
		if (miss)
		{
			return resolved(target, source, null, true, 63, 4);
		}
		final Result result = formula(target, source, null);
		if (result == null)
		{
			return null;
		}
		result._basicAttack = true;
		if (shield != Formulas.SHIELD_DEFENSE_FAILED)
		{
			result.shield();
		}
		if (crit && shield != Formulas.SHIELD_DEFENSE_PERFECT_BLOCK)
		{
			if (damage > 0)
			{
				result.critical();
			}
			else
			{
				result._known &= ~2;
			}
		}
		return result;
	}
	
	private static Result top()
	{
		final Results results = RESULTS.get();
		return results == null || results._depth == 0 ? null : results._frames[results._depth - 1];
	}
	
	/** Pass-throughs for Formulas: they report on the innermost pending outcome and change no roll. */
	public static boolean critical(boolean value)
	{
		if (value && CombatScope.recording())
		{
			final Result top = top();
			if (top != null)
			{
				top.critical();
			}
		}
		return value;
	}
	
	public static byte shield(byte value)
	{
		if (value != Formulas.SHIELD_DEFENSE_FAILED && CombatScope.recording())
		{
			final Result top = top();
			if (top != null)
			{
				top.shield();
			}
		}
		return value;
	}
	
	public static void resisted()
	{
		if (CombatScope.recording())
		{
			final Result top = top();
			if (top != null)
			{
				top.resisted();
			}
		}
	}
	
	public static void evaded()
	{
		if (CombatScope.recording())
		{
			final Result top = top();
			if (top != null)
			{
				top.miss();
			}
		}
	}
	
	/** One effect call of a skill. Opening it allocates nothing; an outcome is published only if
	 * the handler actually reaches a reducer. */
	public static Result effect(Creature effector, Creature effected, Skill skill)
	{
		if (!CombatScope.recording())
		{
			return null;
		}
		final Result result = formula(effected, effector, skill);
		if (result != null)
		{
			result._effect = true;
		}
		return result;
	}
	
	/** An attack effect whose calcSuccess refused it: the skill reached the target and missed.
	 * FERMATA-ADAPT: check that your blow handlers (FatalBlow, Backstab) report PHYSICAL_ATTACK from getEffectType. */
	public static void effectFailed(Creature effector, Creature effected, Skill skill, EffectType type)
	{
		if (!CombatScope.recording() || (type != EffectType.PHYSICAL_ATTACK && type != EffectType.MAGICAL_ATTACK))
		{
			return;
		}
		try (Result result = formula(effected, effector, skill))
		{
			if (result != null)
			{
				result.miss();
			}
		}
	}
	
	/** Called before the HP monitor for every write while something records. An explicit attempt
	 * keeps its write. Otherwise only an effect handler's own direct write inside a skill frame
	 * is claimed; every other setter, an unattributed setHp, stays unscored. */
	public static HealthCapture.Attempt hpWrite(Creature actor, Object status, double before, double after)
	{
		if (!CombatScope.recording() || after == before || HealthCapture.open(status))
		{
			return null;
		}
		final Result frame = top();
		if (frame == null || !frame._effect || frame._skill == null)
		{
			return null;
		}
		final CombatScope scope = CombatScope.scope(actor);
		if (scope == null && frame._scope == null)
		{
			return null;
		}
		if (frame._skill.hasEffectType(EffectType.REBALANCE_HP))
		{
			return scope == null ? null : scope.health(actor, frame._source, frame._skill, HealthCapture.REDISTRIBUTION, before, Double.NaN, false, null, frame._cubic, frame._ownership);
		}
		if (after > before)
		{
			final int origin = frame._origin == HealthCapture.PERIODIC || frame._origin == HealthCapture.TRIGGERED ? frame._origin : HealthCapture.DIRECT;
			return scope == null ? null : scope.health(actor, frame._source, frame._skill, HealthCapture.HEALING, before, Double.NaN, false, null, frame._cubic, frame._ownership, origin, scope == frame._scope ? frame._parent : 0);
		}
		if (actor == frame._source)
		{
			return scope == null ? null : scope.health(actor, actor, frame._skill, HealthCapture.SELF_COST, before, Double.NaN, false);
		}
		// FERMATA-ADAPT: a strike that sets HP itself, such as a Lethal handler's setCurrentHp(1): one landed outcome with the Lethal origin and its one leaf, without a parent because it is its own effect call.
		if (actor != frame._target || frame._scope == null)
		{
			return null;
		}
		if (frame._pending && frame._origin == HealthCapture.DIRECT)
		{
			frame._origin = HealthCapture.LETHAL;
		}
		frame.dispatch(actor, frame._source, 1, before - after);
		return frame._sequence == 0 ? null : frame._scope.health(actor, frame._source, frame._skill, HealthCapture.DAMAGE, before, before - after, false, frame);
	}
	
	/** Open around the reducers. Resolution finds this hit's result lexically: a declared transfer
	 * first, then the innermost result of exactly this source, target and skill, which avoids
	 * changing any Mobius signature. */
	public static Origin damageOrigin(Creature target, Creature source, Skill skill)
	{
		if (!CombatScope.recording())
		{
			return null;
		}
		final Origins origins = CURRENT.get();
		if (origins != null && origins._transfer != null && origins._transfer._source == source)
		{
			final Result transfer = origins._transfer;
			origins._transfer = null;
			return damageOrigin(target, source, skill, transfer);
		}
		final Result top = top();
		final boolean match = top != null && top._target == target && top._source == source && (top._skill == skill || skill == null);
		return damageOrigin(target, source, skill, match ? top : null);
	}
	
	private static Origin damageOrigin(Creature target, Creature source, Skill skill, Result result)
	{
		if (!CombatScope.recording())
		{
			return null;
		}
		CombatScope scope = CombatScope.scope(target);
		if (scope == null)
		{
			scope = CombatScope.scope(source);
		}
		if (result != null)
		{
			// An already-resolved operation belongs to its original epoch, even if membership
			// changed while its producer was paused. Never fall back to a replacement scope.
			if (result._source != source || (skill != null && result._skill != skill))
			{
				if (scope != null)
				{
					scope.invalidate(CaptureQueue.Stop.INVALID_RESERVATION);
				}
				return null;
			}
			scope = result._scope;
		}
		// A result with no authorized scope is an explicit exclusion. Keep its lexical
		// boundary so a retired/transferred summon cannot fall back to its new live owner.
		if (scope == null && result == null)
		{
			return null;
		}
		Origins origins = CURRENT.get();
		if (origins == null)
		{
			origins = new Origins();
			CURRENT.set(origins);
		}
		if (origins._depth == MAX_DEPTH)
		{
			if (scope != null)
			{
				scope.invalidate(CaptureQueue.Stop.FULL);
			}
			for (int i = 0; i < origins._depth; i++)
			{
				if (origins._frames[i]._scope != null)
				{
					origins._frames[i]._scope.invalidate(CaptureQueue.Stop.FULL);
				}
			}
			return null;
		}
		final Origin frame = origins._frames[origins._depth++];
		frame._scope = scope;
		frame._target = target;
		frame._source = source;
		frame._skill = skill;
		frame._result = result != null && result._scope == scope && result._source == source ? result : null;
		frame._directRequest = Double.NaN;
		frame._directBefore = Double.NaN;
		if (frame._result != null)
		{
			frame._skill = frame._result._skill;
		}
		return frame;
	}
	
	/** Already-resolved formula output, passed explicitly through virtual reducers. Opening a
	 * nested gameplay callback without this value cannot inherit another result accidentally. */
	public static Result resolved(Creature target, Creature source, Skill skill, boolean basicAttack, int known, int flags)
	{
		if (!CombatScope.recording() || target == null || target.isDead())
		{
			return null;
		}
		CombatScope scope = CombatScope.scope(target);
		if (scope == null)
		{
			scope = CombatScope.scope(source);
		}
		if (scope == null)
		{
			return null;
		}
		if ((known & ~63) != 0 || (flags & ~known) != 0 || ((flags & 1) != 0 && (flags & (4 | 32)) != 0) || ((flags & 2) != 0 && (flags & 4) != 0))
		{
			scope.invalidate(CaptureQueue.Stop.INVALID_RESERVATION);
			return null;
		}
		Results results = RESULTS.get();
		if (results == null)
		{
			results = new Results();
			RESULTS.set(results);
		}
		if (results._depth == MAX_DEPTH)
		{
			scope.invalidate(CaptureQueue.Stop.FULL);
			return null;
		}
		final long sequence = scope.outcome(source, target, skill, basicAttack, false, known, flags, null, CombatScope.ownership(source), HealthCapture.DIRECT, 0, -1);
		if (sequence == 0)
		{
			return null;
		}
		final Result result = results._frames[results._depth++];
		result._scope = scope;
		result._source = source;
		result._sequence = sequence;
		result._skill = skill;
		result._target = target;
		result._pending = false;
		result._cubic = null;
		result._ownership = CombatScope.ownership(source);
		result._basicAttack = basicAttack;
		result._known = known;
		result._flags = flags;
		result._origin = HealthCapture.DIRECT;
		result._parent = 0;
		result._reflection = false;
		return result;
	}
	
	/** Freeze the recording generation before formula/effect callbacks. Formula helpers set
	 * flags only at the branch that actually ran. The accepted/rejected reducer path publishes
	 * the single outcome later, before transfer children and HP commits. Cancelled dispatches
	 * publish nothing. The reusable frame is never passed to a delayed task. */
	public static Result formula(Creature target, Creature source, Skill skill)
	{
		return formula(target, source, skill, null);
	}
	
	/** A periodic tick uses the origin installed before effect scheduling, including cubics
	 * whose gameplay effector remains their owner. No retired recording scope is retained.
	 * A tick is Periodic. Its parent is the effect's completed application when that was
	 * published into this same epoch; an earlier or foreign cast leaves the parent absent. */
	public static Result periodic(BuffInfo info)
	{
		final Result result = formula(info.getEffected(), info.getEffector(), info.getSkill(), info.getCombatCubic(), info.getCombatOwnership());
		if (result != null)
		{
			result._effect = true;
			result._origin = HealthCapture.PERIODIC;
			result._parent = applicationOf(info, result._scope);
		}
		return result;
	}
	
	private static long applicationOf(BuffInfo info, CombatScope scope)
	{
		if (scope == null)
		{
			return 0;
		}
		// Epoch is published after the sequence; a matching epoch implies the sequence.
		final long epoch = info.getCombatApplicationEpoch();
		return epoch != 0 && epoch == scope.epoch() ? info.getCombatApplicationSequence() : 0;
	}
	
	public static Result formula(Creature target, Creature source, Skill skill, Cubic cubic)
	{
		if (cubic == null)
		{
			cubic = cubicFor(source, skill);
		}
		return formula(target, source, skill, cubic, CombatScope.recording() ? CombatScope.ownership(source) : null);
	}
	
	/** A cubic skill without a dedicated cubic path runs an ordinary handler as its owner.
	 * Inside this lexical frame that owner's results, heals and new effects for exactly this
	 * skill keep the cubic as their measured source. Gameplay still sees the owner. */
	public static CubicHandler cubicHandler(Cubic cubic, Skill skill)
	{
		if (!CombatScope.recording() || cubic == null || skill == null)
		{
			return null;
		}
		CubicHandler frame = CUBICS.get();
		if (frame == null)
		{
			frame = new CubicHandler();
			CUBICS.set(frame);
		}
		if (frame._cubic != null)
		{
			return null;
		}
		frame._cubic = cubic;
		frame._skill = skill;
		return frame;
	}
	
	private static Cubic cubicFor(Creature source, Skill skill)
	{
		if (!CombatScope.recording() || source == null || skill == null)
		{
			return null;
		}
		final CubicHandler frame = CUBICS.get();
		return frame != null && frame._cubic != null && frame._skill == skill && frame._cubic.getOwner() == source ? frame._cubic : null;
	}
	
	public static final class CubicHandler implements AutoCloseable
	{
		private Cubic _cubic;
		private Skill _skill;
		
		@Override
		public void close()
		{
			_cubic = null;
			_skill = null;
		}
	}
	
	private static Result formula(Creature target, Creature source, Skill skill, Cubic cubic, CombatOwnership ownership)
	{
		if (!CombatScope.recording() || target == null || target.isDead())
		{
			return null;
		}
		CombatScope scope = CombatScope.scope(target);
		if (scope == null)
		{
			scope = CombatScope.sourceScope(source, ownership);
		}
		if (cubic != null && cubic.getOwner() != source)
		{
			if (scope != null)
			{
				scope.invalidate(CaptureQueue.Stop.INVALID_RESERVATION);
			}
			return null;
		}
		Results results = RESULTS.get();
		if (results == null)
		{
			results = new Results();
			RESULTS.set(results);
		}
		if (results._depth == MAX_DEPTH)
		{
			if (scope != null)
			{
				scope.invalidate(CaptureQueue.Stop.FULL);
			}
			return null;
		}
		final Result result = results._frames[results._depth++];
		result._scope = scope;
		result._source = source;
		result._target = target;
		result._skill = skill;
		result._cubic = cubic;
		result._ownership = ownership;
		result._sequence = 0;
		result._basicAttack = false;
		result._known = 63;
		result._flags = 0;
		result._pending = scope != null;
		result._reflection = false;
		result._effect = false;
		result._environment = null;
		result._origin = HealthCapture.DIRECT;
		result._parent = 0;
		final Triggers triggers = TRIGGERS.get();
		if (triggers != null && triggers._depth > 0)
		{
			result._origin = HealthCapture.TRIGGERED;
			final int top = triggers._depth - 1;
			result._parent = scope != null && triggers._scopes[top] == scope ? triggers._parents[top] : 0;
		}
		return result;
	}
	
	/** Damage returned to a basic attacker by reflection. It is a separate resolved outcome of
	 * the reflector, parented to the published root hit and frozen in the root's recording
	 * generation. Skill counters instead use {@link Result#counter()}. */
	public static Result reflected(Result root, Creature reflector, Creature attacker)
	{
		if (!CombatScope.recording() || attacker == null || attacker.isDead())
		{
			return null;
		}
		final Result result = formula(attacker, reflector, null);
		if (result == null)
		{
			return null;
		}
		if (root != null && root._scope != null && root._sequence != 0 && root._target == reflector && root._source == attacker)
		{
			result._scope = root._scope;
			result._pending = true;
			result._parent = root._sequence;
		}
		result._origin = HealthCapture.REFLECTED;
		result._reflection = true;
		return result;
	}
	
	/** A skill counter-attack: the struck target answers with its own outcome of the same skill,
	 * parented to the hit it answers. Formulas.calcDamageReflected opens it around the reducers. */
	public static Result counter(Creature reflector, Creature attacker, Skill skill)
	{
		if (!CombatScope.recording() || attacker == null || attacker.isDead())
		{
			return null;
		}
		final Result root = top();
		final Result result = formula(attacker, reflector, skill);
		if (result == null)
		{
			return null;
		}
		if (root != null && root._scope != null && root._sequence != 0 && root._target == reflector && root._source == attacker)
		{
			result._scope = root._scope;
			result._pending = true;
			result._parent = root._sequence;
		}
		result._origin = HealthCapture.REFLECTED;
		return result;
	}
	
	/** Health the attacker regains from its own landed basic attack. The committed restoration
	 * is Healing with a LifeSteal origin and the root hit as its cause; full overheal is kept. */
	public static HealthCapture.Attempt lifeSteal(Result root, Creature attacker, double requested)
	{
		if (!CombatScope.recording() || attacker == null || attacker.isDead())
		{
			return null;
		}
		final boolean linked = root != null && root._scope != null && root._sequence != 0 && root._source == attacker;
		final CombatScope scope = linked ? root._scope : CombatScope.scope(attacker);
		return scope == null ? null : scope.health(attacker, attacker, linked ? root._skill : null, HealthCapture.HEALING, attacker.getCurrentHp(), requested, true, linked ? root : null, null, CombatScope.ownership(attacker), HealthCapture.LIFE_STEAL, 0);
	}
	
	/** Open around a chance or weapon skill fired by another result. Results formed inside it
	 * are Triggered, parented to the innermost published result of the same epoch. */
	public static Trigger trigger()
	{
		if (!CombatScope.recording())
		{
			return null;
		}
		Triggers triggers = TRIGGERS.get();
		if (triggers == null)
		{
			triggers = new Triggers();
			TRIGGERS.set(triggers);
		}
		if (triggers._depth == MAX_DEPTH)
		{
			return null;
		}
		final Results results = RESULTS.get();
		CombatScope scope = null;
		long parent = 0;
		if (results != null)
		{
			for (int i = results._depth - 1; i >= 0 && scope == null; i--)
			{
				if (results._frames[i]._sequence != 0)
				{
					scope = results._frames[i]._scope;
					parent = results._frames[i]._sequence;
				}
			}
		}
		final int depth = triggers._depth++;
		triggers._scopes[depth] = scope;
		triggers._parents[depth] = parent;
		return triggers._frames[depth];
	}
	
	private static final class Triggers
	{
		final Trigger[] _frames = new Trigger[MAX_DEPTH];
		final CombatScope[] _scopes = new CombatScope[MAX_DEPTH];
		final long[] _parents = new long[MAX_DEPTH];
		int _depth;
		
		Triggers()
		{
			for (int i = 0; i < _frames.length; i++)
			{
				_frames[i] = new Trigger(this, i);
			}
		}
	}
	
	public static final class Trigger implements AutoCloseable
	{
		private final Triggers _triggers;
		private final int _index;
		
		private Trigger(Triggers triggers, int index)
		{
			_triggers = triggers;
			_index = index;
		}
		
		@Override
		public void close()
		{
			// Lexical: closing an outer frame also releases any abandoned inner frame.
			if (_triggers._depth <= _index)
			{
				return;
			}
			for (int i = _index; i < _triggers._depth; i++)
			{
				_triggers._scopes[i] = null;
				_triggers._parents[i] = 0;
			}
			_triggers._depth = _index;
		}
	}
	
	/** Freeze an environmental operation before the original reducer, retaining its gameplay
	 * attacker solely for dispatch matching. There is no attack roll or player damage credit. */
	public static Result environment(Creature target, Creature gameplaySource, Environment environment)
	{
		if (!CombatScope.recording() || target == null || target.isDead())
		{
			return null;
		}
		final Result result = formula(target, gameplaySource, null);
		if (result != null)
		{
			result._environment = environment;
			result._pending = false;
			result._known = 0;
		}
		return result;
	}
	
	/** Resolve only the explicitly supplied operation at the actual reducer eligibility branch.
	 * An unrelated callback may not search below the current lexical origin. */
	public static void accepted(Creature target, Creature source)
	{
		dispatch(target, source, false, Double.NaN);
	}
	
	/** value is the amount the reducer accepted before transfer, CP or mortality clamps. */
	public static void accepted(Creature target, Creature source, double value)
	{
		dispatch(target, source, false, value);
	}
	
	public static void immune(Creature target, Creature source)
	{
		dispatch(target, source, true, Double.NaN);
	}
	
	private static void dispatch(Creature target, Creature source, boolean immune, double value)
	{
		if (!CombatScope.recording())
		{
			return;
		}
		final Origins origins = CURRENT.get();
		final Origin origin = origins == null || origins._depth == 0 ? null : origins._frames[origins._depth - 1];
		if (origin == null || origin._target != target || origin._source != source || origin._result == null)
		{
			return;
		}
		origin._result.dispatch(target, source, immune ? 32 : 1, value);
	}
	
	private static final class Results
	{
		final Result[] _frames = new Result[MAX_DEPTH];
		int _depth;
		
		Results()
		{
			for (int i = 0; i < _frames.length; i++)
			{
				_frames[i] = new Result(this);
			}
		}
	}
	
	public static final class Result implements AutoCloseable
	{
		private final Results _results;
		private CombatScope _scope;
		private Creature _source, _target;
		private Cubic _cubic;
		private CombatOwnership _ownership;
		private boolean _pending;
		private Environment _environment;
		private boolean _effect;
		private Skill _skill;
		private long _sequence, _parent;
		private boolean _basicAttack, _reflection;
		private int _known, _flags, _origin;
		
		private Result(Results results)
		{
			_results = results;
		}
		
		CombatScope scope()
		{
			return _scope;
		}
		
		Creature source()
		{
			return _source;
		}
		
		Creature target()
		{
			return _target;
		}
		
		int origin()
		{
			return _origin;
		}
		
		boolean reflection()
		{
			return _reflection;
		}
		
		Cubic cubic()
		{
			return _cubic;
		}
		
		CombatOwnership ownership()
		{
			return _ownership;
		}
		
		long sequence()
		{
			return _sequence;
		}
		
		boolean basicAttack()
		{
			return _basicAttack;
		}
		
		Environment environment()
		{
			return _environment;
		}
		
		int known()
		{
			return _known;
		}
		
		int flags()
		{
			return _flags;
		}
		
		public void critical()
		{
			if (_pending)
			{
				_flags |= 2;
			}
		}
		
		public void shield()
		{
			if (_pending)
			{
				_flags |= 8;
			}
		}
		
		public void resisted()
		{
			if (_pending)
			{
				_flags |= 16;
			}
		}
		
		public void hit()
		{
			dispatch(_target, _source, 1, Double.NaN);
		}
		
		/** A direct operation that bypasses the reducers, with its applied request. */
		public void hit(double value)
		{
			dispatch(_target, _source, 1, value);
		}
		
		public void miss()
		{
			dispatch(_target, _source, 4, Double.NaN);
		}
		
		public void immune()
		{
			dispatch(_target, _source, 32, Double.NaN);
		}
		
		private void dispatch(Creature recipient, Creature attacker, int disposition, double value)
		{
			if (!_pending || _scope == null || recipient != _target || attacker != _source)
			{
				return;
			}
			_pending = false;
			_flags = (_flags & ~(1 | 4 | 32)) | disposition;
			if (disposition == 4)
			{
				_flags &= ~2;
			}
			final long resolved = disposition == 1 && Double.isFinite(value) && value >= 0 ? HealthUnits.point(value) : -1;
			_sequence = _scope.outcome(_source, _target, _skill, _basicAttack, _reflection, _known, _flags, _cubic, _ownership, _origin, _parent, resolved == HealthUnits.INVALID ? -1 : resolved);
		}
		
		@Override
		public void close()
		{
			if (_target == null)
			{
				return;
			}
			if ((_results._depth == 0 || _results._frames[_results._depth - 1] != this) && _scope != null)
			{
				_scope.invalidate(CaptureQueue.Stop.INVALID_RESERVATION);
			}
			while (_results._depth > 0)
			{
				final Result removed = _results._frames[--_results._depth];
				if (removed != this && removed._scope != null)
				{
					removed._scope.invalidate(CaptureQueue.Stop.INVALID_RESERVATION);
				}
				removed._scope = null;
				removed._source = null;
				removed._target = null;
				removed._skill = null;
				removed._pending = false;
				removed._cubic = null;
				removed._ownership = null;
				removed._environment = null;
				removed._effect = false;
				removed._parent = 0;
				removed._reflection = false;
				removed._origin = HealthCapture.DIRECT;
				if (removed == this)
				{
					break;
				}
			}
		}
	}
	
	/** Freeze before chance/weapon callbacks; completion is emitted once after the main
	 * handler returned. Holding this identity does not keep a retired capture scope alive.
	 * The thread's single registration frame also collects effects the handler creates for
	 * this caster, so their later ticks can reference the completed application. Opening a
	 * new application resets the frame: a nested cast or one abandoned by an exception only
	 * loses tick links, never the completed-application count or any gameplay behaviour. */
	public static CombatScope applicationScope(Creature source)
	{
		if (!CombatScope.recording())
		{
			return null;
		}
		final CombatScope scope = CombatScope.scope(source);
		if (scope == null)
		{
			return null;
		}
		Application frame = APPLICATIONS.get();
		if (frame == null)
		{
			frame = new Application();
			APPLICATIONS.set(frame);
		}
		frame.open(scope, source);
		return scope;
	}
	
	public static void completed(CombatScope scope, Creature source, Skill skill)
	{
		if (scope != null)
		{
			finish(scope, source, skill, scope.application(source, skill));
		}
	}
	
	public static void completed(CombatScope scope, Cubic cubic, Skill skill)
	{
		if (scope != null)
		{
			finish(scope, cubic.getOwner(), skill, scope.application(cubic.getOwner(), skill, cubic));
		}
	}
	
	private static void finish(CombatScope scope, Creature source, Skill skill, long sequence)
	{
		final Application frame = APPLICATIONS.get();
		if (frame != null && frame._scope == scope && frame._source == source)
		{
			if (sequence != 0)
			{
				frame.link(skill, scope.epoch(), sequence);
			}
			frame.clear();
		}
	}
	
	/** Called before an effect is scheduled. Only the open application of the same caster
	 * can own it, bounded to 32 effects; nothing is touched when recording is off. */
	public static void effectCreated(BuffInfo info)
	{
		if (!CombatScope.recording() || info == null)
		{
			return;
		}
		final Cubic cubic = info.getCombatCubic() == null ? cubicFor(info.getEffector(), info.getSkill()) : null;
		if (cubic != null)
		{
			info.setCombatCubic(cubic);
		}
		final Application frame = APPLICATIONS.get();
		if (frame == null || frame._scope == null || frame._count == Application.EFFECTS || frame._source != info.getEffector())
		{
			return;
		}
		frame._effects[frame._count++] = info;
	}
	
	private static final class Application
	{
		static final int EFFECTS = 32;
		private final BuffInfo[] _effects = new BuffInfo[EFFECTS];
		private CombatScope _scope;
		private Creature _source;
		private int _count;
		
		private void open(CombatScope scope, Creature source)
		{
			clear();
			_scope = scope;
			_source = source;
		}
		
		private void link(Skill skill, long epoch, long sequence)
		{
			for (int i = 0; i < _count; i++)
			{
				if (_effects[i].getSkill() == skill)
				{
					_effects[i].setCombatApplication(epoch, sequence);
				}
			}
		}
		
		private void clear()
		{
			for (int i = 0; i < _count; i++)
			{
				_effects[i] = null;
			}
			_count = 0;
			_scope = null;
			_source = null;
		}
	}
	
	/** Open around the existing addHp call, preserving its exact gameplay return value. */
	public static HealthCapture.Attempt cubicHealing(Cubic cubic, Creature target, Skill skill, double before, double requested)
	{
		return cubicHealing(cubic, target, skill, before, requested, null);
	}
	
	/** Drain healing belongs to the same frozen generation as its formula, even if a callback
	 * changes party membership before the restoration. A pending result is not a healing cause. */
	public static HealthCapture.Attempt cubicHealing(Cubic cubic, Creature target, Skill skill, double before, double requested, Result formula)
	{
		if (!CombatScope.recording())
		{
			return null;
		}
		final CombatScope scope = formula == null ? CombatScope.scope(target) : formula._scope;
		if (formula != null && (formula._cubic != cubic || formula._source != cubic.getOwner()))
		{
			if (scope != null)
			{
				scope.invalidate(CaptureQueue.Stop.INVALID_RESERVATION);
			}
			return null;
		}
		return scope == null ? null : scope.health(target, cubic.getOwner(), skill, HealthCapture.HEALING, before, requested, true, null, cubic);
	}
	
	private static final class Origins
	{
		final Origin[] _frames = new Origin[MAX_DEPTH];
		int _depth;
		Result _transfer;
		
		Origins()
		{
			for (int i = 0; i < _frames.length; i++)
			{
				_frames[i] = new Origin(this);
			}
		}
	}
	
	/** Reused lexical state; never retained by delayed tasks or periodic effects. Such producers
	 * must explicitly retain immutable causal metadata and open a fresh operation when firing. */
	public static final class Origin implements AutoCloseable
	{
		private final Origins _origins;
		private CombatScope _scope;
		private Creature _target, _source;
		private Skill _skill;
		private Result _result;
		private double _directRequest, _directBefore;
		
		private Origin(Origins origins)
		{
			_origins = origins;
		}
		
		/** Only the reviewed direct-damage handler may classify doDie's zeroing as its own
		 * hostile damage. Ordinary fractional cleanup and script deaths remain adjustments. */
		public void directLethal(double before, double request)
		{
			_directBefore = before;
			_directRequest = request;
		}
		
		@Override
		public void close()
		{
			if (_target == null)
			{
				return;
			}
			if ((_origins._depth == 0 || _origins._frames[_origins._depth - 1] != this) && _scope != null)
			{
				_scope.invalidate(CaptureQueue.Stop.INVALID_RESERVATION);
			}
			while (_origins._depth > 0)
			{
				final Origin removed = _origins._frames[--_origins._depth];
				if (removed != this && removed._scope != null)
				{
					removed._scope.invalidate(CaptureQueue.Stop.INVALID_RESERVATION);
				}
				removed._scope = null;
				removed._source = null;
				removed._target = null;
				removed._skill = null;
				removed._result = null;
				if (removed == this)
				{
					break;
				}
			}
		}
	}
	
	/** Invoke only immediately around the actual leaf setter, after eligibility and transfer. */
	public static HealthCapture.Attempt damage(Creature target, Creature source, double before, double requested, boolean consumption, boolean wasteEligible)
	{
		if (!CombatScope.recording())
		{
			return null;
		}
		final Origins origins = CURRENT.get();
		final Origin origin = origins == null || origins._depth == 0 ? null : origins._frames[origins._depth - 1];
		CombatScope scope = null;
		Skill skill = null;
		if (origin != null && origin._target == target && origin._source == source)
		{
			scope = origin._scope;
			skill = origin._skill;
		}
		else
		{
			scope = CombatScope.scope(target);
			if (scope == null)
			{
				scope = CombatScope.scope(source);
			}
		}
		final boolean environmental = origin != null && origin._target == target && origin._source == source && origin._result != null && origin._result._environment != null;
		final int category = !environmental && source == target ? (consumption ? HealthCapture.SELF_COST : HealthCapture.OTHER_ADJUSTMENT) : HealthCapture.DAMAGE;
		return scope == null ? null : scope.health(target, source, skill, category, before, requested, wasteEligible, origin != null && origin._target == target && origin._source == source ? origin._result : null);
	}
	
	/** Transfer is an explicitly declared child of the current root, not a second outcome. Open
	 * around the nested reduceCurrentHp of the redirected share; its damageOrigin consumes it. */
	public static Transfer transfer()
	{
		if (!CombatScope.recording())
		{
			return null;
		}
		final Origins origins = CURRENT.get();
		if (origins == null || origins._depth == 0)
		{
			return null;
		}
		origins._transfer = origins._frames[origins._depth - 1]._result;
		return origins._transfer == null ? null : TRANSFER;
	}
	
	private static final Transfer TRANSFER = new Transfer();
	
	public static final class Transfer implements AutoCloseable
	{
		@Override
		public void close()
		{
			final Origins origins = CURRENT.get();
			if (origins != null)
			{
				origins._transfer = null;
			}
		}
	}
	
	/** Explicitly unscored context, such as regeneration or respawn. */
	public static HealthCapture.Attempt adjustment(Creature target, int category, double before)
	{
		if (!CombatScope.recording())
		{
			return null;
		}
		final CombatScope scope = CombatScope.scope(target);
		return scope == null ? null : scope.health(target, target, null, category, before, Double.NaN, false);
	}
	
	/** Freeze identity before the death/revival edge, while ownership is still available. */
	public static Life lifecycle(Creature target, Creature killer, boolean revival)
	{
		if (!CombatScope.recording())
		{
			return null;
		}
		final Origins origins = CURRENT.get();
		final Origin origin = origins == null || origins._depth == 0 ? null : origins._frames[origins._depth - 1];
		CombatScope scope;
		long cause = 0;
		if (!revival && origin != null && origin._target == target && origin._source == killer)
		{
			scope = origin._scope;
			if (origin._result != null)
			{
				cause = origin._result._sequence;
			}
		}
		else
		{
			scope = CombatScope.scope(target);
			if (scope == null)
			{
				scope = CombatScope.scope(killer);
			}
		}
		final CombatNpcObservers.Watch[] observers = target instanceof Npc npc ? npc.combatObservers() : null;
		if (scope == null && observers == null && !(target instanceof Npc))
		{
			return null;
		}
		final CombatOwnership killerOwnership = origin != null && origin._target == target && origin._source == killer && origin._result != null ? origin._result._ownership : CombatScope.ownership(killer);
		if (!revival && killer != null && killer != target && CombatScope.actingPlayer(killer, killerOwnership) != null && target.asPlayer() != null)
		{
			if (scope != null)
			{
				scope.unsupported();
			}
			return null;
		}
		final int actor = scope == null ? 0 : scope.lifecycleActor(target);
		if (actor == 0 && observers == null && !(target instanceof Npc))
		{
			return null;
		}
		final boolean environmental = !revival && origin != null && origin._target == target && origin._source == killer && origin._result != null && origin._result._environment != null;
		final int killerId = scope == null || environmental ? 0 : !revival && origin != null && origin._target == target && origin._source == killer && origin._result != null && origin._result._cubic != null ? scope.lifecycleCubic(origin._result._cubic) : scope.lifecycleActor(killer, killerOwnership);
		Lifecycles lifecycles = LIFECYCLES.get();
		if (lifecycles == null)
		{
			lifecycles = new Lifecycles();
			LIFECYCLES.set(lifecycles);
		}
		if (lifecycles._depth == MAX_DEPTH)
		{
			if (scope != null)
			{
				scope.invalidate(CaptureQueue.Stop.FULL);
			}
			if (observers != null)
			{
				for (var watch : observers)
				{
					watch.scope().invalidate(CaptureQueue.Stop.FULL);
				}
			}
			return null;
		}
		final Life life = lifecycles._frames[lifecycles._depth++];
		life._observers = observers;
		life._scope = scope;
		life._target = target;
		life._actor = actor;
		life._killer = killerId;
		life._cause = cause;
		life._revival = revival;
		life._consumed = false;
		life._directResult = !revival && origin != null && origin._target == target && origin._source == killer && !Double.isNaN(origin._directRequest) ? origin._result : null;
		life._directBefore = origin == null ? Double.NaN : origin._directBefore;
		life._directRequest = origin == null ? Double.NaN : origin._directRequest;
		return life;
	}
	
	private static final class Lifecycles
	{
		final Life[] _frames = new Life[MAX_DEPTH];
		int _depth;
		
		Lifecycles()
		{
			for (int i = 0; i < _frames.length; i++)
			{
				_frames[i] = new Life(this);
			}
		}
	}
	
	public static final class Life implements AutoCloseable
	{
		private final Lifecycles _lifecycles;
		private CombatScope _scope;
		private Creature _target;
		private CombatNpcObservers.Watch[] _observers;
		private long _actor, _killer, _cause;
		private boolean _revival, _consumed;
		private Result _directResult;
		private double _directBefore, _directRequest;
		
		private Life(Lifecycles lifecycles)
		{
			_lifecycles = lifecycles;
		}
		
		/** Called inside the actor's short state-edge monitor, with the real previous flag. */
		public void changed(boolean before, boolean after)
		{
			if (_consumed || _target == null)
			{
				return;
			}
			_consumed = true;
			if (before == after)
			{
				return;
			}
			if (after == _revival)
			{
				if (_scope != null)
				{
					_scope.invalidate(CaptureQueue.Stop.INVALID_RESERVATION);
				}
				if (_observers != null)
				{
					for (var watch : _observers)
					{
						watch.scope().invalidate(CaptureQueue.Stop.INVALID_RESERVATION);
					}
				}
				return;
			}
			if (_scope != null)
			{
				_scope.lifecycle(_actor, _killer, _cause, _revival);
			}
			// A scope can introduce this NPC after opening the lexical edge but before the
			// committed state flag. Borrow the current identities at the flag commit itself.
			CombatNpcObservers.lifecycle(_target instanceof Npc npc ? npc.combatObservers() : _observers, _scope, _revival);
		}
		
		public HealthCapture.Attempt healthAdjustment(double before)
		{
			if (_scope != null && _directResult != null)
			{
				return _scope.health(_target, _directResult._source, _directResult._skill, HealthCapture.DAMAGE, _directBefore, _directRequest, true, _directResult);
			}
			return _scope == null ? null : _scope.health(_target, _target, null, _revival ? HealthCapture.OTHER_ADJUSTMENT : HealthCapture.DEATH_ADJUSTMENT, before, Double.NaN, false);
		}
		
		@Override
		public void close()
		{
			if (_target == null)
			{
				return;
			}
			if ((_lifecycles._depth == 0 || _lifecycles._frames[_lifecycles._depth - 1] != this) && _scope != null)
			{
				_scope.invalidate(CaptureQueue.Stop.INVALID_RESERVATION);
			}
			while (_lifecycles._depth > 0)
			{
				final Life removed = _lifecycles._frames[--_lifecycles._depth];
				if (removed != this && removed._scope != null)
				{
					removed._scope.invalidate(CaptureQueue.Stop.INVALID_RESERVATION);
				}
				removed._scope = null;
				removed._target = null;
				removed._directResult = null;
				removed._observers = null;
				if (removed == this)
				{
					break;
				}
			}
		}
	}
}
