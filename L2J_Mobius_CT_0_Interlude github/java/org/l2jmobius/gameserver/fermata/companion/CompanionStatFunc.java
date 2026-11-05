package org.l2jmobius.gameserver.fermata.companion;

import java.util.function.BooleanSupplier;

import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.model.stats.functions.AbstractFunction;

/**
 * A companion's rolled stat or capture trait: a multiplication by one factor while its condition holds and by another otherwise, or an addition for the elemental
 * resistances, which are additive in Mobius. The condition is a field read (game night, owner in a party); no allocation per calculation.
 */
public final class CompanionStatFunc extends AbstractFunction
{
	/** The multiplication order of Mobius's {@code FuncMul}. */
	private static final int ORDER_MUL = 0x30;
	private static final int ORDER_ADD = 0x40;
	
	private final double _whenTrue;
	private final double _whenFalse;
	private final BooleanSupplier _condition;
	private final boolean _additive;
	
	public CompanionStatFunc(Object owner, Stat stat, double factor)
	{
		this(owner, stat, factor, factor, null);
	}
	
	public CompanionStatFunc(Object owner, Stat stat, double whenTrue, double whenFalse, BooleanSupplier condition)
	{
		this(owner, stat, whenTrue, whenFalse, condition, false);
	}
	
	private CompanionStatFunc(Object owner, Stat stat, double whenTrue, double whenFalse, BooleanSupplier condition, boolean additive)
	{
		super(stat, additive ? ORDER_ADD : ORDER_MUL, owner, whenTrue, null);
		_whenTrue = whenTrue;
		_whenFalse = whenFalse;
		_condition = condition;
		_additive = additive;
	}
	
	/**
	 * @return A function adding a fixed amount to the stat.
	 */
	public static CompanionStatFunc add(Object owner, Stat stat, double amount)
	{
		return new CompanionStatFunc(owner, stat, amount, amount, null, true);
	}
	
	@Override
	public double calc(Creature effector, Creature effected, Skill skill, double initVal)
	{
		return _additive ? initVal + factor() : initVal * factor();
	}
	
	public double factor()
	{
		return ((_condition == null) || _condition.getAsBoolean()) ? _whenTrue : _whenFalse;
	}
}
