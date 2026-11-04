package org.l2jmobius.gameserver.fermata.combatmeter;

import java.util.concurrent.atomic.AtomicLongFieldUpdater;
import org.l2jmobius.gameserver.model.actor.Player;

/**
 * One summon's measured owner. Scopes key an owned actor by this object, so a summon that changes hands would become a new measurement actor instead of inheriting the old owner's totals.
 */
public final class CombatOwnership
{
	private static final AtomicLongFieldUpdater<CombatOwnership> COMBAT_LIFETIME = AtomicLongFieldUpdater.newUpdater(CombatOwnership.class, "_combatMeterLifetime");
	private final Player _owner;
	private volatile long _combatMeterLifetime;
	
	public CombatOwnership(Player owner)
	{
		_owner = owner;
	}
	
	public Player owner()
	{
		return _owner;
	}
	
	public long getCombatMeterLifetime()
	{
		return CombatIdentity.get(this, COMBAT_LIFETIME);
	}
}
