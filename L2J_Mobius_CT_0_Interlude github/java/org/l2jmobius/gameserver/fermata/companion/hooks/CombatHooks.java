package org.l2jmobius.gameserver.fermata.companion.hooks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.item.type.WeaponType;
import org.l2jmobius.gameserver.fermata.companion.CompanionLog;
import org.l2jmobius.gameserver.model.skill.Skill;

/**
 * The combat hooks the companions use: scoped listeners, consulted only for an event that involves a creature holding hook interest, so with no companion of a
 * listening family out every hook is a couple of empty checks. Listeners are copy-on-write arrays.
 */
public final class CombatHooks
{
	private static final CompanionLog LOGGER = new CompanionLog(CombatHooks.class.getName());
	
	public enum DamageKind
	{
		MELEE,
		BOW,
		PHYSICAL_SKILL,
		MAGIC,
		DOT,
		OTHER;
		
		public boolean isHit()
		{
			return ordinal() <= MAGIC.ordinal();
		}
	}
	
	@FunctionalInterface
	public interface DamageListener
	{
		void onDamage(DamageEvent event);
	}
	
	@FunctionalInterface
	public interface EffectListener
	{
		void onEffectApply(EffectEvent event);
	}
	
	@FunctionalInterface
	public interface TargetRule
	{
		boolean canTarget(Creature who, Creature target);
	}
	
	@FunctionalInterface
	public interface HitListener
	{
		void onHitLanded(DamageEvent hit);
	}
	
	@FunctionalInterface
	public interface EvadeListener
	{
		void onEvaded(Creature attacker, Creature target);
	}
	
	private static final Registry<DamageListener> DAMAGE = new Registry<>();
	private static final Registry<HitListener> HITS = new Registry<>();
	private static final Registry<HitListener> MELEE_RECEIVED = new Registry<>();
	private static final Registry<EffectListener> EFFECTS = new Registry<>();
	private static final Registry<TargetRule> TARGETS = new Registry<>();
	private static final Registry<EvadeListener> EVADES = new Registry<>();
	
	/** Hook interest by object id. */
	private static final Map<Integer, Integer> INTEREST = new ConcurrentHashMap<>();
	
	private static final ThreadLocal<Frame> FRAME = ThreadLocal.withInitial(Frame::new);
	
	private CombatHooks()
	{
	}
	
	public static Handle addScopedDamageListener(DamageListener listener)
	{
		return DAMAGE.add(listener);
	}
	
	public static Handle addScopedHitListener(HitListener listener)
	{
		return HITS.add(listener);
	}
	
	public static Handle addScopedMeleeHitReceivedListener(HitListener listener)
	{
		return MELEE_RECEIVED.add(listener);
	}
	
	public static Handle addScopedEffectListener(EffectListener listener)
	{
		return EFFECTS.add(listener);
	}
	
	public static Handle addScopedTargetRule(TargetRule rule)
	{
		return TARGETS.add(rule);
	}
	
	public static Handle addScopedEvadeListener(EvadeListener listener)
	{
		return EVADES.add(listener);
	}
	
	/**
	 * Mark a creature as one the scoped listeners care about; remove the handle when it stops being one.
	 */
	public static Handle addInterest(Creature creature)
	{
		INTEREST.merge(creature.getObjectId(), 1, Integer::sum);
		return new Handle(null, creature);
	}
	
	private static boolean hasInterest(Creature creature)
	{
		return (creature != null) && INTEREST.containsKey(creature.getObjectId());
	}
	
	private static boolean involves(Creature a, Creature b)
	{
		return hasInterest(a) || hasInterest(b);
	}
	
	private static boolean damageLive()
	{
		return !DAMAGE.isEmpty() || !HITS.isEmpty() || !MELEE_RECEIVED.isEmpty();
	}
	
	/**
	 * Called by {@code Creature.reduceCurrentHp} before the damage lands.
	 * @return The event whose amount is the damage to deal, or null when no listener cares (the common case).
	 */
	public static DamageEvent beforeDamage(Creature target, Creature attacker, double amount, Skill skill, boolean isDOT)
	{
		if (!damageLive() || !involves(target, attacker))
		{
			return null;
		}
		
		final Frame frame = FRAME.get();
		final boolean redirected = frame.redirecting;
		final DamageListener redirector = frame.redirector;
		frame.redirecting = false;
		frame.redirector = null;
		
		final boolean landable = !target.isDead() && !(target.isInvul() && (attacker != target));
		final DamageEvent event = new DamageEvent(target, attacker, skill, classify(attacker, skill, isDOT), amount, isDOT, (frame.depth > 0) || redirected, redirected, landable);
		frame.depth++;
		if (amount <= 0)
		{
			return event;
		}
		
		for (Object entry : DAMAGE.snapshot())
		{
			final DamageListener listener = (DamageListener) entry;
			if (redirected && (listener == redirector))
			{
				continue;
			}
			
			event._current = listener;
			try
			{
				listener.onDamage(event);
			}
			catch (RuntimeException e)
			{
				LOGGER.error("A companion damage listener failed.", e);
			}
		}
		
		event._current = null;
		return event;
	}
	
	/**
	 * Called by {@code Creature.reduceCurrentHp} after the damage landed.
	 */
	public static void afterDamage(DamageEvent event)
	{
		if (event == null)
		{
			return;
		}
		
		final Frame frame = FRAME.get();
		try
		{
			event._landed = true;
			if (event._redirects != null)
			{
				for (Redirect redirect : event._redirects)
				{
					frame.redirecting = true;
					frame.redirector = redirect.by();
					try
					{
						redirect.to().reduceCurrentHp(redirect.amount(), event._attacker, true, event._dot, event._skill);
					}
					catch (RuntimeException e)
					{
						LOGGER.error("A redirected companion damage share failed.", e);
					}
					finally
					{
						frame.redirecting = false;
						frame.redirector = null;
					}
				}
			}
			
			if (event.isPrimaryHit() && (event._amount > 0) && event._landable)
			{
				dispatchHit(HITS.snapshot(), event);
				if (event.isMelee() && hasInterest(event._target))
				{
					dispatchHit(MELEE_RECEIVED.snapshot(), event);
				}
			}
		}
		finally
		{
			frame.depth--;
		}
	}
	
	private static void dispatchHit(Object[] listeners, DamageEvent event)
	{
		for (Object entry : listeners)
		{
			try
			{
				((HitListener) entry).onHitLanded(event);
			}
			catch (RuntimeException e)
			{
				LOGGER.error("A companion hit listener failed.", e);
			}
		}
	}
	
	private static DamageKind classify(Creature attacker, Skill skill, boolean isDOT)
	{
		if (isDOT)
		{
			return DamageKind.DOT;
		}
		
		if (skill == null)
		{
			return (attacker != null) && (attacker.getAttackType() == WeaponType.BOW) ? DamageKind.BOW : DamageKind.MELEE;
		}
		
		return skill.isMagic() ? DamageKind.MAGIC : DamageKind.PHYSICAL_SKILL;
	}
	
	/**
	 * @return True when a listener turned or blocked this effect (a ward, a slick hide).
	 */
	public static boolean blocksEffect(Creature effector, Creature effected, Skill skill)
	{
		if (EFFECTS.isEmpty() || !involves(effector, effected))
		{
			return false;
		}
		
		final EffectEvent event = new EffectEvent(effector, effected, skill);
		for (Object entry : EFFECTS.snapshot())
		{
			try
			{
				((EffectListener) entry).onEffectApply(event);
			}
			catch (RuntimeException e)
			{
				LOGGER.error("A companion effect listener failed.", e);
			}
		}
		
		return event._blocked;
	}
	
	/**
	 * Called by {@code Creature.setTarget} and {@code Creature.doAttack}.
	 * @return False when a scoped rule keeps {@code who} from aiming at {@code target} (a taunted monster, a stone gargoyle).
	 */
	public static boolean canTarget(Creature who, Creature target)
	{
		if (TARGETS.isEmpty() || !hasInterest(who))
		{
			return true;
		}
		
		for (Object entry : TARGETS.snapshot())
		{
			if (!((TargetRule) entry).canTarget(who, target))
			{
				return false;
			}
		}
		
		return true;
	}
	
	/**
	 * The companions add no skill-resistance rules of their own, so nothing makes an effect unresistable.
	 */
	public static boolean cannotResist(Creature effector, Creature effected, Skill skill)
	{
		return false;
	}
	
	/**
	 * Called by {@code Creature.onHitTimer} when a melee or bow attack misses.
	 */
	public static void onEvaded(Creature attacker, Creature target)
	{
		if (EVADES.isEmpty() || !involves(attacker, target))
		{
			return;
		}
		
		for (Object entry : EVADES.snapshot())
		{
			try
			{
				((EvadeListener) entry).onEvaded(attacker, target);
			}
			catch (RuntimeException e)
			{
				LOGGER.error("A companion evade listener failed.", e);
			}
		}
	}
	
	public static final class DamageEvent
	{
		private final Creature _target;
		private final Creature _attacker;
		private final Skill _skill;
		private final DamageKind _kind;
		private final double _original;
		private final boolean _dot;
		private final boolean _secondary;
		private final boolean _redirected;
		private final boolean _landable;
		private double _amount;
		private boolean _landed;
		private DamageListener _current;
		private List<Redirect> _redirects;
		
		DamageEvent(Creature target, Creature attacker, Skill skill, DamageKind kind, double amount, boolean dot, boolean secondary, boolean redirected, boolean landable)
		{
			_target = target;
			_attacker = attacker;
			_skill = skill;
			_kind = kind;
			_original = amount;
			_amount = amount;
			_dot = dot;
			_secondary = secondary;
			_redirected = redirected;
			_landable = landable;
		}
		
		public Creature target()
		{
			return _target;
		}
		
		public Creature attacker()
		{
			return _attacker;
		}
		
		public Skill skill()
		{
			return _skill;
		}
		
		public DamageKind kind()
		{
			return _kind;
		}
		
		public double amount()
		{
			return _amount;
		}
		
		public double originalAmount()
		{
			return _original;
		}
		
		public boolean isRedirected()
		{
			return _redirected;
		}
		
		public boolean isSecondary()
		{
			return _secondary;
		}
		
		public boolean isLanded()
		{
			return _landed;
		}
		
		public boolean isPrimaryHit()
		{
			return _kind.isHit() && !_secondary && !_redirected;
		}
		
		public boolean isMelee()
		{
			return _kind == DamageKind.MELEE;
		}
		
		public boolean isBow()
		{
			return (_kind == DamageKind.BOW) || ((_kind == DamageKind.PHYSICAL_SKILL) && (_attacker != null) && (_attacker.getAttackType() == WeaponType.BOW));
		}
		
		public boolean isPhysicalSkill()
		{
			return _kind == DamageKind.PHYSICAL_SKILL;
		}
		
		public boolean isMagic()
		{
			return _kind == DamageKind.MAGIC;
		}
		
		public boolean isDot()
		{
			return _dot;
		}
		
		public boolean isSameParty()
		{
			if (_attacker == null)
			{
				return false;
			}
			
			final Player attacker = _attacker.asPlayer();
			final Player target = _target.asPlayer();
			if ((attacker == null) || (target == null))
			{
				return false;
			}
			
			if (attacker == target)
			{
				return true;
			}
			
			final Party party = attacker.getParty();
			return (party != null) && party.getMembers().contains(target);
		}
		
		public void setAmount(double amount)
		{
			if (!_landed)
			{
				_amount = Math.max(0.0, amount);
			}
		}
		
		public void scale(double factor)
		{
			setAmount(_amount * factor);
		}
		
		public void zero()
		{
			setAmount(0.0);
		}
		
		public boolean redirect(Creature to, double amount)
		{
			if (_landed || _redirected || (_current == null) || (to == null) || (to == _target) || (amount <= 0))
			{
				return false;
			}
			
			final double moved = Math.min(amount, _amount);
			if (moved <= 0)
			{
				return false;
			}
			
			_amount -= moved;
			if (_redirects == null)
			{
				_redirects = new ArrayList<>(4);
			}
			
			_redirects.add(new Redirect(to, moved, _current));
			return true;
		}
	}
	
	public static final class EffectEvent
	{
		private final Creature _effector;
		private final Creature _effected;
		private final Skill _skill;
		boolean _blocked;
		
		EffectEvent(Creature effector, Creature effected, Skill skill)
		{
			_effector = effector;
			_effected = effected;
			_skill = skill;
		}
		
		public Creature effector()
		{
			return _effector;
		}
		
		public Creature effected()
		{
			return _effected;
		}
		
		public Skill skill()
		{
			return _skill;
		}
		
		/**
		 * @return The hidden effect carrier of a companion ability, or any skill of a retail effect.
		 */
		public Skill template()
		{
			return _skill;
		}
		
		public boolean isHarmful()
		{
			return _skill.hasNegativeEffect() || _skill.isDebuff();
		}
		
		public void block()
		{
			_blocked = true;
		}
	}
	
	public static final class Handle
	{
		private final Registry<?> _registry;
		private final Object _listener;
		private final AtomicBoolean _removed = new AtomicBoolean();
		
		Handle(Registry<?> registry, Object listener)
		{
			_registry = registry;
			_listener = listener;
		}
		
		public void remove()
		{
			if (!_removed.compareAndSet(false, true))
			{
				return;
			}
			
			if (_registry != null)
			{
				_registry.remove(_listener);
			}
			else
			{
				INTEREST.computeIfPresent(((Creature) _listener).getObjectId(), (id, count) -> count > 1 ? count - 1 : null);
			}
		}
		
		public boolean isRemoved()
		{
			return _removed.get();
		}
		
		public static void removeAll(Handle... handles)
		{
			for (Handle handle : handles)
			{
				if (handle != null)
				{
					handle.remove();
				}
			}
		}
	}
	
	private record Redirect(Creature to, double amount, DamageListener by)
	{
	}
	
	private static final class Frame
	{
		int depth;
		boolean redirecting;
		DamageListener redirector;
	}
	
	static final class Registry<T>
	{
		private static final Object[] EMPTY = new Object[0];
		
		private volatile Object[] _listeners = EMPTY;
		
		boolean isEmpty()
		{
			return _listeners.length == 0;
		}
		
		Object[] snapshot()
		{
			return _listeners;
		}
		
		synchronized Handle add(T listener)
		{
			Objects.requireNonNull(listener);
			final Object[] current = _listeners;
			final Object[] next = Arrays.copyOf(current, current.length + 1);
			next[current.length] = listener;
			_listeners = next;
			return new Handle(this, listener);
		}
		
		synchronized void remove(Object listener)
		{
			final Object[] current = _listeners;
			for (int i = 0; i < current.length; i++)
			{
				if (current[i] != listener)
				{
					continue;
				}
				
				if (current.length == 1)
				{
					_listeners = EMPTY;
					return;
				}
				
				final Object[] next = new Object[current.length - 1];
				System.arraycopy(current, 0, next, 0, i);
				System.arraycopy(current, i + 1, next, i, current.length - i - 1);
				_listeners = next;
				return;
			}
		}
	}
}
