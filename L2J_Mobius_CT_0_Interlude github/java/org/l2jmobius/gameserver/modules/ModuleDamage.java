/*
 * Copyright (c) 2013 L2jMobius
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package org.l2jmobius.gameserver.modules;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.skill.Skill;

/**
 * The damage extension point, handed to a module through {@link ModuleContext#damage()}. Every hit that lowers a
 * creature's HP (an auto attack, a skill, damage over time, a reflect) is reported once with the damage it did, who
 * did it, and the skill if there was one. The stock {@code OnCreatureDamageDealt} event only fires for auto attacks,
 * which is why a damage meter needs this.
 * <p>
 * Damage is the HP and CP actually lost during native damage handling. Redirected damage is reported on its recipient,
 * rejected hits and MP absorption contribute nothing, and overkill does not count. Healing covers the HP every skill heal
 * restores, instant (including SELF) or over time, cast or from an item or herb; regeneration, HP drain, CP and MP are not healing.
 * Listeners run after committed changes on the native thread and must be quick. Lethal damage is published before
 * the native death event, so a module's death recap includes the finishing hit.
 */
public class ModuleDamage
{
	private static final Logger LOGGER = Logger.getLogger(ModuleDamage.class.getName());
	private record DamageRegistration(ModuleHandles owner, Listener listener) { }
	private record HealRegistration(ModuleHandles owner, HealListener listener) { }
	private static final List<DamageRegistration> LISTENERS = new CopyOnWriteArrayList<>();
	private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();
	/** True on this thread while listeners are told about a reflected hit. */
	private static final ThreadLocal<Boolean> REPORTING_REFLECTED = ThreadLocal.withInitial(() -> Boolean.FALSE);
	private final ModuleHandles _handles;

	/** Told about every hit that lowers HP. */
	public interface Listener
	{
		/**
		 * @param attacker who dealt it (a servitor or pet is reported as itself; ask it for its owner)
		 * @param target who took it
		 * @param damage the damage that counted, never more than the target had left
		 * @param skill the skill that did it, or {@code null} for an auto attack or a reflect
		 * @param damageOverTime {@code true} for a damage-over-time tick
		 */
		void onDamage(Creature attacker, Creature target, double damage, Skill skill, boolean damageOverTime);
	}

	private record InterceptorRegistration(ModuleHandles owner, Interceptor interceptor) { }
	private static final List<InterceptorRegistration> INTERCEPTORS = new CopyOnWriteArrayList<>();

	/**
	 * Sees a hit BEFORE it lands: before CP and HP are lowered and before death is decided, so a module can shrink,
	 * absorb or grow it. Runs on the native thread outside the target's status monitor; keep it quick, and do not
	 * start another hit on the same target from it.
	 */
	public interface Interceptor
	{
		/**
		 * @param attacker who deals it (may be {@code null})
		 * @param target who would take it
		 * @param damage the damage about to land, after earlier interceptors
		 * @param survivable the most damage the target can take and still have 1 HP left (CP counted when this hit goes through CP); a result up to this value cannot kill
		 * @param damageOverTime {@code true} for a damage-over-time tick (the skill is not known this deep in the core)
		 * @return the damage to apply: {@code 0} absorbs the hit; a negative or non-finite result is read as no change
		 */
		double beforeDamage(Creature attacker, Creature target, double damage, double survivable, boolean damageOverTime);
	}

	private static final List<HealRegistration> HEAL_LISTENERS = new CopyOnWriteArrayList<>();

	private record LaunchRegistration(ModuleHandles owner, LaunchListener listener) { }
	private static final List<LaunchRegistration> LAUNCH_LISTENERS = new CopyOnWriteArrayList<>();

	/** Told when a cast really launched. */
	public interface LaunchListener
	{
		/**
		 * @param caster who cast it
		 * @param skill the skill that launched
		 * @param targets the targets the cast was launched on (may be empty for aura skills)
		 */
		void onLaunch(Creature caster, Skill skill, List<WorldObject> targets);
	}

	/** Be told when a cast launches: its cost is paid and its effects are about to be applied, so a cast that was stunned, interrupted or aborted never reports. */
	public void addLaunchListener(LaunchListener listener)
	{
		LAUNCH_LISTENERS.add(new LaunchRegistration(_handles, Objects.requireNonNull(listener)));
		_handles.record("skill launch listener");
	}

	/** Called by the core just before a launched cast applies its effects. */
	public static void launched(Creature caster, Skill skill, List<WorldObject> targets)
	{
		for (LaunchRegistration registration : LAUNCH_LISTENERS)
		{
			try
			{
				registration.listener().onLaunch(caster, skill, targets);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "Launch listener from module '" + registration.owner().getModuleId() + "' failed.", e);
			}
		}
	}

	/** Told about every skill heal that restored HP. */
	public interface HealListener
	{
		/**
		 * @param healer who cast it (may be the target itself)
		 * @param target who was healed
		 * @param amount the HP actually restored, never more than the target was missing
		 * @param skill the skill that did it
		 */
		void onHeal(Creature healer, Creature target, double amount, Skill skill);
	}

	/** How one hit resolved. shield: Formulas.SHIELD_DEFENSE_FAILED / _SUCCEED / _PERFECT_BLOCK. */
	public record HitOutcome(boolean miss, boolean critical, boolean magicCritical, byte shield, boolean resisted) { }

	private record OutcomeRegistration(ModuleHandles owner, OutcomeListener listener) { }
	private static final List<OutcomeRegistration> OUTCOME_LISTENERS = new CopyOnWriteArrayList<>();

	/** Told how each hit attempt resolved (miss, critical, shield, resisted). */
	public interface OutcomeListener
	{
		/** skill is null for an auto attack. Called once per hit attempt on the target, after the damage message. */
		void onOutcome(Creature attacker, Creature target, Skill skill, HitOutcome outcome);
	}

	ModuleDamage(ModuleHandles handles)
	{
		_handles = Objects.requireNonNull(handles);
	}

	/** @return {@code true} if anything is listening for heals */
	public static boolean healActive()
	{
		return !HEAL_LISTENERS.isEmpty();
	}

	/** Called by the core when a skill's heal effect restored HP. */
	public static void healed(Creature healer, Creature target, double amount, Skill skill)
	{
		for (HealRegistration registration : HEAL_LISTENERS)
		{
			try
			{
				registration.listener().onHeal(healer, target, amount, skill);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "Heal listener from module '" + registration.owner().getModuleId() + "' failed.", e);
			}
		}
	}

	/** Be told about every skill heal, instant or over time, cast or from an item; not regeneration or drain. */
	public void addHealListener(HealListener listener)
	{
		HEAL_LISTENERS.add(new HealRegistration(_handles, Objects.requireNonNull(listener)));
		_handles.record("instant heal listener");
	}

	/** Be told how each hit attempt resolved (see {@link OutcomeListener}); damage over time reports none. */
	public void addOutcomeListener(OutcomeListener listener)
	{
		OUTCOME_LISTENERS.add(new OutcomeRegistration(_handles, Objects.requireNonNull(listener)));
		_handles.record("hit outcome listener");
	}

	/** @return {@code true} if anything listens for hit outcomes, so every core call site can skip the work when no module does */
	public static boolean outcomeActive()
	{
		return !OUTCOME_LISTENERS.isEmpty();
	}

	/** Core-only: a magic formula resisted this cast; the next {@link #outcome} for the same attacker, target and skill on this thread reports it. */
	public static void markResisted(Creature attacker, Creature target, Skill skill)
	{
		OutcomeResist.mark(attacker, target, skill);
	}

	/** Called by the core once per hit attempt, after its damage message; callers check {@link #outcomeActive()} first. */
	public static void outcome(Creature attacker, Creature target, Skill skill, boolean miss, boolean critical, boolean magicCritical, byte shield)
	{
		final HitOutcome outcome = new HitOutcome(miss, critical, magicCritical, shield, OutcomeResist.take(attacker, target, skill));
		for (OutcomeRegistration registration : OUTCOME_LISTENERS)
		{
			try
			{
				registration.listener().onOutcome(attacker, target, skill, outcome);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "Outcome listener from module '" + registration.owner().getModuleId() + "' failed.", e);
			}
		}
	}

	/** @return {@code true} if anything is listening, so the core can skip the work when no module is */
	public static boolean active()
	{
		return !LISTENERS.isEmpty();
	}

	/** Be asked about every hit before it lands (see {@link Interceptor}); a core without this method has no pre-damage hook. */
	public void addInterceptor(Interceptor interceptor)
	{
		INTERCEPTORS.add(new InterceptorRegistration(_handles, Objects.requireNonNull(interceptor)));
		_handles.record("pre-damage interceptor");
	}

	/** @return {@code true} if anything intercepts hits, so the core can skip the work when no module does */
	public static boolean intercepting()
	{
		return !INTERCEPTORS.isEmpty();
	}

	/**
	 * Called by the core for each hit before it lands, with no change when nothing intercepts.
	 * @return the damage to apply
	 */
	// Notes: the caller applies the returned damage to CP/HP; reflect, life steal and damage-received listeners on the auto-attack
	// path still use the original hit (an absorbed hit still reflects). Lethal Strike / Half-Kill set HP directly and bypass this.
	public static double intercept(Creature attacker, Creature target, double damage, double survivable, boolean damageOverTime)
	{
		double result = damage;
		for (InterceptorRegistration registration : INTERCEPTORS)
		{
			try
			{
				final double changed = registration.interceptor().beforeDamage(attacker, target, result, survivable, damageOverTime);
				if (Double.isFinite(changed) && (changed >= 0))
				{
					result = changed;
				}
			}
			catch (VirtualMachineError e)
			{
				throw e;
			}
			catch (Throwable e) // a module's LinkageError or AssertionError must not abort the hit
			{
				LOGGER.log(Level.WARNING, "Pre-damage interceptor from module '" + registration.owner().getModuleId() + "' failed.", e);
			}
		}
		return result;
	}

	/** Called by the core for each hit that lowers HP. */
	public static void dealt(Creature attacker, Creature target, double damage, Skill skill, boolean damageOverTime)
	{
		for (DamageRegistration registration : LISTENERS)
		{
			try
			{
				registration.listener().onDamage(attacker, target, damage, skill, damageOverTime);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "Damage listener from module '" + registration.owner().getModuleId() + "' failed.", e);
			}
		}
	}

	/**
	 * Inside a damage listener: whether the hit being reported is reflected damage. A reflected hit, like an auto attack,
	 * has a {@code null} skill, so a listener that tells weapon hits from skill hits asks this first. Always
	 * {@code false} outside a listener call.
	 * @return {@code true} if the current {@link Listener#onDamage} call reports reflected damage
	 */
	public static boolean isReflected()
	{
		return REPORTING_REFLECTED.get();
	}

	/**
	 * Inside an {@link Interceptor}: the skill of the hit being asked about. {@code null} for an auto attack, reflected damage, or a share
	 * of a hit passed on to a servitor or by a transfer (the whole hit was already asked about). The core tracks every hit while a module
	 * has a damage listener or an interceptor.
	 * @return the hit's skill, or {@code null}
	 */
	public static Skill interceptedSkill()
	{
		final Scope scope = CURRENT.get();
		return ((scope == null) || scope._heal || scope._reflection || scope._reflected || scope._transfer) ? null : scope._skill;
	}

	/**
	 * Inside an {@link Interceptor}: whether the hit being asked about is reflected damage (a melee reflect or a skill counter-hit).
	 * Like an auto attack, a reflected hit has a {@code null} {@link #interceptedSkill()}, so an interceptor that tells them apart asks this.
	 * @return {@code true} if the hit is reflected damage, {@code false} otherwise (including outside an interceptor call)
	 */
	public static boolean interceptedReflection()
	{
		final Scope scope = CURRENT.get();
		return (scope != null) && scope._reflected;
	}

	/** Be told about every hit that lowers HP. */
	public void addListener(Listener listener)
	{
		LISTENERS.add(new DamageRegistration(_handles, Objects.requireNonNull(listener)));
		_handles.record("damage listener");
	}

	/** Core-only: measure a damage operation without replacing any native status rule. */
	public static Scope captureDamage(Creature attacker, Creature target, Skill skill, boolean damageOverTime)
	{
		if (!active() && !intercepting()) // an interceptor alone also needs the scope: interceptedSkill() reads the hit's skill from it
		{
			return null;
		}
		final Scope parent = CURRENT.get();
		final boolean reflection = (parent != null) && parent._reflection
			&& (parent._source == attacker) && (parent._target == target);
		// Native status transfers call reduceCurrentHp with a null skill; retain their originating hit's metadata.
		final boolean transfer = (skill == null) && (parent != null) && parent._recording && !parent._heal && !parent._reflection
			&& (parent._source == attacker) && (parent._target != target);
		final Scope scope = new Scope(attacker, target, reflection ? null : transfer ? parent._skill : skill,
			damageOverTime || (transfer && parent._damageOverTime), false, false, reflection || (transfer && parent._reflected));
		scope._transfer = transfer;
		return scope;
	}

	/** Core-only: identify reflected damage for observers while retaining the original skill's native damage flags. */
	public static Scope captureReflection(Creature reflector, Creature target)
	{
		return (active() || intercepting()) ? new Scope(reflector, target, null, false, false, true, true) : null; // with interceptors only, it keeps a reflected hit from reading the outer hit's skill
	}

	/** Core-only: isolate each effect call; only HP heal effects ({@code AbstractEffect.isHpHeal()}) receive healing credit. */
	public static Scope captureHeal(Creature healer, Creature target, Skill skill, boolean healEffect)
	{
		if (!healActive())
		{
			return null;
		}
		return new Scope(healEffect ? healer : null, target, skill, false, true, false);
	}

	/** Core-only: a synchronous death observer must see the finishing damage before it closes its score window. */
	public static void beforeDeath(Creature target)
	{
		if (active())
		{
			final Scope scope = CURRENT.get();
			if ((scope != null) && !scope._heal && (scope._target == target))
			{
				scope._recording = false;
				scope.publish();
			}
		}
	}

	/** Core-only: record the exact HP mutation under the native status monitor; never invoke listeners here. */
	public static void hpChanged(Creature target, double before, double after)
	{
		if (!active() && !healActive())
		{
			return;
		}
		final Scope scope = CURRENT.get();
		if (scope != null)
		{
			scope.record(target, scope._heal ? after - before : before - after);
		}
	}

	/** Core-only: CP lost to damage belongs to its actual recipient, including direct transfer reductions. */
	public static void cpChanged(Creature target, double before, double after)
	{
		if (!active())
		{
			return;
		}
		final Scope scope = CURRENT.get();
		if ((scope != null) && !scope._heal)
		{
			scope.record(target, before - after);
		}
	}

	/** A per-thread native operation. Nested transfers have their own attribution; callbacks run outside capture. */
	public static final class Scope implements AutoCloseable
	{
		private final Scope _parent;
		private final Creature _source;
		private final Creature _target;
		private final Skill _skill;
		private final boolean _damageOverTime;
		private final boolean _heal;
		private final boolean _reflection;
		/** The damage this scope reports is reflected (see {@link ModuleDamage#isReflected()}); reporting only. */
		private final boolean _reflected;
		/** A share of another hit passed on (a servitor's or a Transfer Pain share): interceptors were already asked about the whole hit. */
		private boolean _transfer;
		private boolean _recording = true;
		private final Map<Creature, Double> _amounts = new LinkedHashMap<>();

		private Scope(Creature source, Creature target, Skill skill, boolean damageOverTime, boolean heal, boolean reflection)
		{
			this(source, target, skill, damageOverTime, heal, reflection, false);
		}

		private Scope(Creature source, Creature target, Skill skill, boolean damageOverTime, boolean heal, boolean reflection, boolean reflected)
		{
			_reflected = reflected;
			_parent = CURRENT.get();
			_source = source;
			_target = target;
			_skill = skill;
			_damageOverTime = damageOverTime;
			_heal = heal;
			_reflection = reflection;
			CURRENT.set(this);
		}

		private void record(Creature target, double amount)
		{
			if (_recording && (_source != null) && (amount > 0) && Double.isFinite(amount) && (!_heal || (target == _target)))
			{
				_amounts.merge(target, amount, Double::sum);
			}
		}

		private void publish()
		{
			if (_amounts.isEmpty())
			{
				return;
			}
			final Map<Creature, Double> amounts = new LinkedHashMap<>(_amounts);
			_amounts.clear();
			// A listener can start another native operation. Its mutations must not leak into the parent hit.
			CURRENT.remove();
			final boolean outer = REPORTING_REFLECTED.get();
			REPORTING_REFLECTED.set(_reflected && !_heal);
			try
			{
				for (Map.Entry<Creature, Double> entry : amounts.entrySet())
				{
					if (_heal)
					{
						healed(_source, entry.getKey(), entry.getValue(), _skill);
					}
					else
					{
						dealt(_source, entry.getKey(), entry.getValue(), _skill, _damageOverTime);
					}
				}
			}
			finally
			{
				REPORTING_REFLECTED.set(outer);
				CURRENT.set(this);
			}
		}

		@Override
		public void close()
		{
			try
			{
				publish();
			}
			finally
			{
				if (_parent != null)
				{
					CURRENT.set(_parent);
				}
				else
				{
					CURRENT.remove();
				}
			}
		}
	}
}
