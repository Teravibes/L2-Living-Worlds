package org.l2jmobius.gameserver.fermata.combatmeter;

import java.util.Arrays;
import org.l2jmobius.gameserver.model.actor.Npc;

/** Identity-bound NPC observers. Only metadata/lifecycle edges allocate; death fan-out borrows
 * an immutable bounded array and only offers primitive records. Last scope close removes it. */
public final class CombatNpcObservers
{
	private CombatNpcObservers()
	{
	}
	
	public static final class Watch
	{
		private final CombatScope _scope;
		private final int _actor;
		private volatile boolean _engaged;
		private boolean _retired;
		
		Watch(CombatScope scope, int actor)
		{
			_scope = scope;
			_actor = actor;
		}
		
		public CombatScope scope()
		{
			return _scope;
		}
		
		public int actor()
		{
			return _actor;
		}
		
		void active(boolean value)
		{
			if (_engaged == value)
			{
				return;
			}
			synchronized (this)
			{
				if (_retired || _engaged == value)
				{
					return;
				}
				_engaged = value;
				_scope.engagement(_actor, value);
			}
		}
		
		void retire()
		{
			synchronized (this)
			{
				active(false);
				_retired = true;
			}
		}
	}
	
	static Watch add(Npc npc, CombatScope scope, int actor)
	{
		for (int attempt = 0; attempt < 16; attempt++)
		{
			Watch[] previous = npc.combatObservers();
			int count = previous == null ? 0 : previous.length;
			if (count >= CombatScope.MAX_SCOPES)
			{
				return null;
			}
			if (previous != null)
			{
				for (Watch watch : previous)
				{
					if (watch._scope == scope)
					{
						return watch._actor == actor ? watch : null;
					}
				}
			}
			Watch[] next = previous == null ? new Watch[1] : Arrays.copyOf(previous, count + 1);
			next[count] = new Watch(scope, actor);
			if (npc.compareCombatObservers(previous, next))
			{
				return next[count];
			}
		}
		return null;
	}
	
	static void remove(Npc npc, CombatScope scope, int actor)
	{
		// Scope retirement is off the gameplay commit path; contention does not justify leaving
		// a strong reference to a closed scope in a live world actor.
		while (true)
		{
			Watch[] previous = npc.combatObservers();
			if (previous == null)
			{
				return;
			}
			int index = -1;
			for (int i = 0; i < previous.length; i++)
			{
				if (previous[i]._scope == scope && previous[i]._actor == actor)
				{
					index = i;
					break;
				}
			}
			if (index < 0)
			{
				return;
			}
			Watch[] next = previous.length == 1 ? null : new Watch[previous.length - 1];
			if (next != null)
			{
				System.arraycopy(previous, 0, next, 0, index);
				System.arraycopy(previous, index + 1, next, index, previous.length - index - 1);
			}
			if (npc.compareCombatObservers(previous, next))
			{
				return;
			}
		}
	}
	
	/** A reused NPC object is a new lifetime, never a revival of its old measurement actor. */
	public static void spawned(Npc npc)
	{
		npc.resetCombatMeterLifetime();
		Watch[] previous;
		do
		{
			previous = npc.combatObservers();
			if (previous == null)
			{
				return;
			}
		}
		while (!npc.compareCombatObservers(previous, null));
		for (Watch watch : previous)
		{
			watch.retire();
			watch._scope.retireNpc(npc, watch._actor);
		}
	}
	
	static void lifecycle(Watch[] observers, CombatScope primary, boolean revival)
	{
		if (observers == null)
		{
			return;
		}
		for (Watch watch : observers)
		{
			if (watch._scope != primary)
			{
				watch._scope.lifecycle(watch._actor, 0, 0, revival);
			}
			if (!revival)
			{
				watch.active(false);
			}
		}
	}
	
	/** Confirmed peace/evade/despawn clears only engagements, never fabricates a death. */
	public static void ended(Npc npc)
	{
		Watch[] observers = npc.combatObservers();
		if (observers != null)
		{
			for (Watch watch : observers)
			{
				watch.active(false);
			}
		}
	}
	
	/** Called after the ordinary AI pass has refreshed desires and both hate stores. Only
	 * already-authorized observers are inspected. A boss's established engagement survives
	 * a scripted pause until explicit peace, death, despawn or loss of its living participants. */
	public static void refresh(Npc npc)
	{
		Watch[] observers = npc.combatObservers();
		if (observers == null)
		{
			return;
		}
		for (Watch watch : observers)
		{
			watch.active(npc.isSpawned() && !npc.isDead() && (watch._scope.hasHostileTarget(npc) || (watch._engaged && npc.isRaid() && watch._scope.hasLiveParticipant(npc))));
		}
	}
}
