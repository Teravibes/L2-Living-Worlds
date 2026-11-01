package org.l2jmobius.gameserver.fermata.combatmeter;

import java.util.concurrent.ConcurrentHashMap;
import org.l2jmobius.gameserver.model.actor.Creature;

/** Registry keys are Java actor lifetimes, never WorldObject's recycled object-ID equality.
 * Stored keys allocate only on admission. The per-thread probe is reused and never stored, so
 * recording lookups do not allocate and a probe releases its actor immediately after the call.
 * All callers skip this registry when no recording scope exists. */
final class MemberRegistry
{
	private static final class Key
	{
		Creature _actor;
		
		Key(Creature actor)
		{
			_actor = actor;
		}
		
		@Override
		public int hashCode()
		{
			return System.identityHashCode(_actor);
		}
		
		@Override
		public boolean equals(Object other)
		{
			return other instanceof Key key && _actor == key._actor;
		}
	}
	
	private final ConcurrentHashMap<Key, CombatScope> _entries = new ConcurrentHashMap<>();
	private final ThreadLocal<Key> _probes = ThreadLocal.withInitial(() -> new Key(null));
	
	CombatScope get(Creature actor)
	{
		if (actor == null)
		{
			return null;
		}
		final Key probe = _probes.get();
		probe._actor = actor;
		try
		{
			return _entries.get(probe);
		}
		finally
		{
			probe._actor = null;
		}
	}
	
	boolean containsKey(Creature actor)
	{
		return get(actor) != null;
	}
	
	void put(Creature actor, CombatScope scope)
	{
		_entries.put(new Key(actor), scope);
	}
	
	void remove(Creature actor, CombatScope scope)
	{
		final Key probe = _probes.get();
		probe._actor = actor;
		try
		{
			_entries.remove(probe, scope);
		}
		finally
		{
			probe._actor = null;
		}
	}
}
