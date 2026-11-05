package org.l2jmobius.gameserver.fermata.equipmentpreview;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.stats.Calculator;

/**
 * Thread-confined read overrides used while Mobius's own stat getters run against a hypothetical paperdoll. Only {@link Player#getCalculators()} and the {@code PlayerInventory} paperdoll readers consult it; every other thread keeps reading live state.
 */
public final class EquipmentProjectionContext
{
	private static final ThreadLocal<EquipmentProjectionContext> CURRENT = new ThreadLocal<>();
	private static final AtomicInteger ACTIVE = new AtomicInteger();
	
	private final Player _owner;
	private final Item[] _paperdoll;
	private final int _wearedMask;
	private final Calculator[] _calculators;
	
	EquipmentProjectionContext(Player owner, Item[] paperdoll, int wearedMask, Calculator[] calculators)
	{
		_owner = owner;
		_paperdoll = paperdoll;
		_wearedMask = wearedMask;
		_calculators = calculators;
	}
	
	public Player getOwner()
	{
		return _owner;
	}
	
	public Item getPaperdollItem(int slot)
	{
		return _paperdoll[slot];
	}
	
	public int getWearedMask()
	{
		return _wearedMask;
	}
	
	public Calculator[] getCalculators()
	{
		return _calculators;
	}
	
	/**
	 * @return the projection installed on this thread, or {@code null}. Costs one volatile read while no preview runs anywhere.
	 */
	public static EquipmentProjectionContext current()
	{
		return ACTIVE.get() == 0 ? null : CURRENT.get();
	}
	
	/**
	 * @param owner the player being read
	 * @return the projection installed on this thread for exactly this player, or {@code null}
	 */
	public static EquipmentProjectionContext currentFor(Player owner)
	{
		final EquipmentProjectionContext context = current();
		return (context != null) && (context._owner == owner) ? context : null;
	}
	
	/**
	 * @return {@code true} while this thread evaluates a projection; live side effects such as regeneration restarts stay off.
	 */
	public static boolean isProjecting()
	{
		return current() != null;
	}
	
	static <T> T with(EquipmentProjectionContext context, Supplier<T> body)
	{
		if (CURRENT.get() != null)
		{
			throw new IllegalStateException("Nested equipment projections are not supported.");
		}
		
		CURRENT.set(context);
		ACTIVE.incrementAndGet();
		try
		{
			return body.get();
		}
		finally
		{
			CURRENT.remove();
			ACTIVE.decrementAndGet();
		}
	}
}
