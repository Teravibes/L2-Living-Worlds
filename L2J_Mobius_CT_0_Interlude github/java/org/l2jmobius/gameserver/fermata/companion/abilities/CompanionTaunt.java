package org.l2jmobius.gameserver.fermata.companion.abilities;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.actor.Attackable;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.fermata.companion.hooks.CombatHooks;
import org.l2jmobius.gameserver.fermata.companion.hooks.CombatHooks.Handle;

/**
 * Monster-only taunts of the companions (Challenging Roar, Decoy Chase): a bound monster attacks only its binder until the binding lapses. A
 * player is never bound (taunts never force a player's target). The rule is a <i>scoped</i> {@link CombatHooks} target rule that exists only
 * while a monster is bound, and each bound monster holds a hook interest while its binding lasts, so the rule is asked only for bound monsters. One
 * binding per monster: the latest wins, and only its own binder's release ends it early. A binding also ends (and its interest is released) when
 * its binder leaves the world ({@link #releaseAllBy}) and, as a backstop to the scheduled release, at the first presence sweep after it lapsed or
 * its monster died ({@link #prune}).
 */
final class CompanionTaunt
{
	/**
	 * @param by : The creature the monster must attack.
	 * @param untilMs : When the binding lapses by itself.
	 * @param interest : The hook interest held on the monster while it is bound.
	 */
	record Binding(Creature by, long untilMs, Handle interest)
	{
	}

	private static final Map<Creature, Binding> BOUND = new ConcurrentHashMap<>();

	private static volatile LongSupplier _clock = System::currentTimeMillis;

	/** The target rule, registered while anything is bound. Guarded by the class lock. */
	private static Handle _rule;

	private CompanionTaunt()
	{
	}

	/**
	 * Bind a monster to attack {@code by} for {@code ms}, and give it the attack desire and hate to turn now.
	 * @param monster : The monster (players are never bound).
	 * @param by : The companion.
	 * @param ms : How long.
	 * @param hate : The hate and desire weight added toward {@code by}.
	 * @return True if bound.
	 */
	static boolean bind(Creature monster, Creature by, long ms, double hate)
	{
		if (!(monster instanceof Attackable attackable) || by == null || monster == by || monster.isDead())
		{
			return false;
		}

		hold(monster, by, ms);
		attackable.addDamageHate(by, 0, (long) hate);
		attackable.getAI().setIntention(Intention.ATTACK, by);

		ThreadPool.schedule(() -> release(monster, by), ms);
		return true;
	}

	/**
	 * Record a binding without touching the monster's AI (tests, and {@link #bind}).
	 */
	static synchronized void hold(Creature monster, Creature by, long ms)
	{
		final Binding previous = BOUND.get(monster);
		final Handle interest = (previous != null) ? previous.interest() : CombatHooks.addInterest(monster);
		BOUND.put(monster, new Binding(by, _clock.getAsLong() + ms, interest));
		if (_rule == null)
		{
			_rule = CombatHooks.addScopedTargetRule(CompanionTaunt::canTarget);
		}
	}

	/**
	 * End a monster's binding if {@code by} made it.
	 * @param monster : The monster.
	 * @param by : Its binder.
	 */
	static synchronized void release(Creature monster, Creature by)
	{
		final Binding binding = BOUND.get(monster);
		if (binding != null && binding.by() == by)
		{
			end(monster, binding);
		}

		closeIfIdle();
	}

	/**
	 * End every binding a companion made (it left the world).
	 * @param by : The companion.
	 */
	static synchronized void releaseAllBy(Creature by)
	{
		if (BOUND.isEmpty())
		{
			return;
		}

		BOUND.forEach((monster, binding) ->
		{
			if (binding.by() == by)
			{
				end(monster, binding);
			}
		});
		closeIfIdle();
	}

	/**
	 * End the bindings that lapsed or whose monster died (a lapsed binding already restricts nothing; this releases its interest even if its
	 * scheduled release never runs).
	 */
	static synchronized void prune()
	{
		if (BOUND.isEmpty())
		{
			return;
		}

		final long now = _clock.getAsLong();
		BOUND.forEach((monster, binding) ->
		{
			if (now >= binding.untilMs() || monster.isDead())
			{
				end(monster, binding);
			}
		});
		closeIfIdle();
	}

	private static void end(Creature monster, Binding binding)
	{
		if (BOUND.remove(monster, binding))
		{
			binding.interest().remove();
		}
	}

	private static void closeIfIdle()
	{
		if (BOUND.isEmpty() && _rule != null)
		{
			_rule.remove();
			_rule = null;
		}
	}

	/**
	 * @param who : A creature.
	 * @return The creature it is bound to attack now, or null.
	 */
	static Creature binder(Creature who)
	{
		final Binding binding = BOUND.get(who);
		return (binding != null && _clock.getAsLong() < binding.untilMs()) ? binding.by() : null;
	}

	/**
	 * The target rule: a bound monster may aim only at its binder.
	 */
	static boolean canTarget(Creature who, Creature target)
	{
		final Binding binding = BOUND.get(who);
		return binding == null || target == binding.by() || _clock.getAsLong() >= binding.untilMs();
	}

	static int size()
	{
		return BOUND.size();
	}

	/**
	 * @return True while the target rule is registered.
	 */
	static synchronized boolean isRuleLive()
	{
		return _rule != null;
	}

	static synchronized void resetForTests(LongSupplier clock)
	{
		BOUND.forEach(CompanionTaunt::end);
		BOUND.clear();
		if (_rule != null)
		{
			_rule.remove();
		}
		_rule = null;
		_clock = (clock == null) ? System::currentTimeMillis : clock;
	}
}
