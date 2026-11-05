package org.l2jmobius.gameserver.fermata.companion.effects;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.conditions.Condition;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.enums.SkillFinishType;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.model.StatSet;

/**
 * A ticking companion effect worth an amount per tick chosen by the kit when it lands: a bleed, poison or burn that stops at 1 HP, a heal, or a scripted pulse. Its period is
 * whole seconds of its own (params {@code period}, {@code count}, {@code kind}), not the Mobius effect tick ratio, so kit totals match. Mobius effects are stateless per skill,
 * so the per-target state lives here by effected object id and carrier skill id.
 */
public class CompanionTick extends AbstractEffect
{
	/** One running tick on one creature. */
	public static final class State
	{
		private final Creature _effected;
		private final Skill _carrier;
		private volatile double _amount;
		private volatile int _count;
		private volatile Tick _tick;
		private volatile BuffInfo _info;
		private ScheduledFuture<?> _task;
		
		State(Creature effected, Skill carrier, double amount, int count)
		{
			_effected = effected;
			_carrier = carrier;
			_amount = amount;
			_count = count;
		}
		
		public double getAmount()
		{
			return _amount;
		}
		
		/**
		 * @return The ticks still to come.
		 */
		public int getCount()
		{
			return _count;
		}
		
		public void setCount(int count)
		{
			_count = count;
		}
		
		public void setTick(Tick tick)
		{
			_tick = tick;
		}
		
		public Skill getCarrier()
		{
			return _carrier;
		}
		
		public void end()
		{
			final BuffInfo info = _info;
			if ((info != null) && (_effected.getEffectList().getBuffInfoBySkillId(_carrier.getId()) == info))
			{
				_effected.getEffectList().remove(SkillFinishType.NORMAL, info);
			}
		}
	}
	
	/** A scripted tick; false ends the effect. */
	@FunctionalInterface
	public interface Tick
	{
		boolean onTick(State effect);
	}
	
	private static final Map<Long, State> STATES = new ConcurrentHashMap<>();
	
	private final String _kind;
	private final int _period;
	private final int _count;
	
	public CompanionTick(Condition attachCond, Condition applyCond, StatSet set, StatSet params)
	{
		super(attachCond, applyCond, set, params);
		_kind = params.getString("kind", "BUFF");
		_period = Math.max(1, params.getInt("period", 1));
		_count = Math.max(1, params.getInt("count", 1));
	}
	
	private static long key(Creature effected, Skill carrier)
	{
		return (((long) effected.getObjectId()) << 32) | carrier.getId();
	}
	
	/**
	 * Give the effect about to land its amount (kits decide it per landing).
	 */
	public static void prepare(Creature effected, Skill carrier, double amount, int count)
	{
		STATES.put(key(effected, carrier), new State(effected, carrier, Math.max(0, amount), count));
	}
	
	/**
	 * @param info : A landed effect.
	 * @return Its running tick, or null when it is no ticking effect.
	 */
	public static State of(BuffInfo info)
	{
		return (info == null) ? null : STATES.get(key(info.getEffected(), info.getSkill()));
	}
	
	/**
	 * @param info : The landed effect the state belongs to, so {@link State#end()} can stop it.
	 */
	public static void bind(BuffInfo info)
	{
		final State state = of(info);
		if (state != null)
		{
			state._info = info;
		}
	}
	
	private boolean isDamage()
	{
		return "DAMAGE".equals(_kind);
	}
	
	@Override
	public EffectType getEffectType()
	{
		return isDamage() ? EffectType.DMG_OVER_TIME : EffectType.BUFF;
	}
	
	@Override
	public void onStart(Creature effector, Creature effected, Skill skill)
	{
		final State state = STATES.computeIfAbsent(key(effected, skill), k -> new State(effected, skill, 0, _count));
		state._task = ThreadPool.scheduleAtFixedRate(() -> tick(state, effector), _period * 1000L, _period * 1000L);
	}
	
	@Override
	public void onExit(Creature effector, Creature effected, Skill skill)
	{
		final State state = STATES.remove(key(effected, skill));
		if ((state != null) && (state._task != null))
		{
			state._task.cancel(false);
		}
	}
	
	private void tick(State state, Creature effector)
	{
		final Creature effected = state._effected;
		boolean keep = !effected.isDead();
		if (keep)
		{
			final Tick tick = state._tick;
			keep = (tick != null) ? tick.onTick(state) : applyAmount(state, effector);
		}
		
		state._count--;
		if (!keep || (state._count <= 0))
		{
			state.end();
		}
	}
	
	private boolean applyAmount(State state, Creature effector)
	{
		final Creature effected = state._effected;
		final double amount = state._amount;
		if (amount <= 0)
		{
			return true;
		}
		
		if (isDamage())
		{
			// Like a retail bleed or poison that cannot kill: it stops at 1 HP.
			double damage = amount;
			if (damage >= effected.getCurrentHp())
			{
				if (effected.getCurrentHp() <= 1)
				{
					return true;
				}
				
				damage = effected.getCurrentHp() - 1;
			}
			
			effected.reduceCurrentHpByDOT(damage, effector, state._carrier);
			return true;
		}
		
		final double heal = (amount * effected.calcStat(Stat.HEAL_EFFECT, 100, null, null)) / 100.;
		effected.setCurrentHp(Math.min(effected.getMaxHp(), effected.getCurrentHp() + heal));
		effected.broadcastStatusUpdate();
		return true;
	}
}
