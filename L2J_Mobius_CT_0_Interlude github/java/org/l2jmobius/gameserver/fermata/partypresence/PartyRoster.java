package org.l2jmobius.gameserver.fermata.partypresence;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * Bounded logical party membership. Only transition writers allocate; readers share immutable views. A null binding is a fully retired character, not a simulated offline player.
 * @param <T> the bound actor type
 */
public final class PartyRoster<T>
{
	private static final AtomicLong GENERATIONS = new AtomicLong();
	
	public record Identity(int id, String name, int classId, int level, int race)
	{
		public Identity
		{
			if ((id <= 0) || (name == null) || name.isEmpty())
			{
				throw new IllegalArgumentException("party identity");
			}
		}
	}
	
	public record Member<T> (Identity identity, long generation, T binding, boolean connected)
	{
	}
	
	private volatile List<Member<T>> _members = List.of();
	private volatile long _revision = 1;
	
	public List<Member<T>> members()
	{
		return _members;
	}
	
	public long revision()
	{
		return _revision;
	}
	
	public int size()
	{
		return _members.size();
	}
	
	public T firstConnected(Predicate<T> connected)
	{
		for (Member<T> member : _members)
		{
			if (member.connected() && (member.binding() != null) && connected.test(member.binding()))
			{
				return member.binding();
			}
		}
		
		return null;
	}
	
	public Member<T> member(int id)
	{
		for (Member<T> member : _members)
		{
			if (member.identity().id() == id)
			{
				return member;
			}
		}
		
		return null;
	}
	
	public synchronized boolean join(Identity identity, T binding)
	{
		if ((binding == null) || (_members.size() == 9) || (member(identity.id()) != null))
		{
			return false;
		}
		
		final List<Member<T>> next = new ArrayList<>(_members);
		next.add(new Member<>(identity, GENERATIONS.incrementAndGet(), binding, true));
		publish(next);
		return true;
	}
	
	public synchronized boolean reconnect(Identity identity, T binding)
	{
		final Member<T> old = member(identity.id());
		if ((old == null) || (old.binding() != null) || (binding == null))
		{
			return false;
		}
		
		replace(old, new Member<>(identity, GENERATIONS.incrementAndGet(), binding, true));
		return true;
	}
	
	public synchronized boolean disconnect(int id, T exactBinding, Identity identity, boolean retire)
	{
		final Member<T> old = member(id);
		if ((identity.id() != id) || (old == null) || (exactBinding == null) || (old.binding() != exactBinding))
		{
			return false;
		}
		
		if (!retire && !old.connected())
		{
			return false;
		}
		
		replace(old, new Member<>(identity, GENERATIONS.incrementAndGet(), retire ? null : exactBinding, false));
		return true;
	}
	
	public synchronized boolean remove(int id)
	{
		final Member<T> old = member(id);
		if (old == null)
		{
			return false;
		}
		
		final List<Member<T>> next = new ArrayList<>(_members);
		next.remove(old);
		publish(next);
		return true;
	}
	
	public synchronized void clear()
	{
		publish(List.of());
	}
	
	private void replace(Member<T> old, Member<T> replacement)
	{
		final List<Member<T>> next = new ArrayList<>(_members);
		next.set(next.indexOf(old), replacement);
		publish(next);
	}
	
	private void publish(List<Member<T>> next)
	{
		_members = List.copyOf(next);
		_revision++;
	}
}
