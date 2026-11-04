package org.l2jmobius.gameserver.fermata.partyloot;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Active-party receipt ledger. Call only after a successful inventory credit, using the pre-merge item variant and the credited amount. This class never touches inventory, I/O or actors. Mutations are short synchronized operations; immutable snapshots and events leave the lock.
 */
public final class Ledger implements AutoCloseable
{
	public static final int MAX_MEMBERS = 256;
	public static final int MAX_TOTALS = 4096;
	public static final int MAX_EVENTS = 8192;
	public static final int MAX_BATCH = 128;
	public static final int MAX_NAME_UNITS = 32;
	private static final int BASE_CHARGE = 1024;
	private static final int MEMBER_CHARGE = 256;
	private static final int TOTAL_CHARGE = 192;
	private static final int EVENT_CHARGE = 192;
	public static final Budget RESIDENT_BUDGET = new Budget(128L * 1024 * 1024);
	public static final Budget SNAPSHOT_BUDGET = new Budget(32L * 1024 * 1024);
	
	/**
	 * Logical allocation charge, deliberately above the fixed record and reference payloads.
	 */
	public static final class Budget
	{
		private final long _limit;
		private final AtomicLong _used = new AtomicLong();
		
		public Budget(long limit)
		{
			if (limit < 0)
			{
				throw new IllegalArgumentException();
			}
			
			_limit = limit;
		}
		
		public long used()
		{
			return _used.get();
		}
		
		private boolean acquire(long bytes)
		{
			long before;
			do
			{
				before = _used.get();
				if (bytes > (_limit - before))
				{
					return false;
				}
			}
			while (!_used.compareAndSet(before, before + bytes));
			return true;
		}
		
		private void release(long bytes)
		{
			_used.addAndGet(-bytes);
		}
	}
	
	public enum Coverage
	{
		COMPLETE,
		STORAGE_LIMIT,
		AMOUNT_OVERFLOW,
		MEMORY_LIMIT
	}
	
	public enum Source
	{
		DROP,
		PICKUP,
		SPOIL
	}
	
	public enum Destination
	{
		PLAYER,
		PET
	}
	
	/**
	 * Character object id, scoped by the non-reused party generation. Names are labels.
	 */
	public record Member(int id, String name, boolean present)
	{
		public Member
		{
			if ((id <= 0) || (name == null) || name.isBlank() || (name.length() > MAX_NAME_UNITS) || (name.indexOf('\0') >= 0))
			{
				throw new IllegalArgumentException("Invalid loot recipient");
			}
		}
	}
	
	/**
	 * The inventory's meaningful Interlude variants, including augmentation.
	 */
	public record Variant(int item, int enchant, int augmentation, int custom1, int custom2)
	{
		public Variant
		{
			if ((item <= 0) || (enchant < 0) || (enchant > 65535))
			{
				throw new IllegalArgumentException("Invalid item variant");
			}
		}
	}
	
	public record Key(int recipient, Variant variant)
	{
		public Key
		{
			if ((recipient <= 0) || (variant == null))
			{
				throw new IllegalArgumentException("Invalid loot key");
			}
		}
	}
	
	public record Total(Key key, long amount, long receipts, long first, long last)
	{
	}
	
	public interface Event
	{
		long sequence();
	}
	
	public record Membership(long sequence, Member member) implements Event
	{
	}
	
	public record Receipt(long sequence, long timeMillis, Key key, long amount, long total, long receipts, Source source, int npcTemplate, Destination destination) implements Event
	{
	}
	
	public record Stopped(long sequence, Coverage reason) implements Event
	{
	}
	
	public record Snapshot(long generation, long sequence, long startedMillis, long detailsAfter, Coverage coverage, List<Member> members, List<Total> totals)
	{
	}
	
	public record EventPage(long detailsAfter, List<Event> events)
	{
	}
	
	public record DetailPage(long detailsAfter, List<Receipt> rows)
	{
	}
	
	/**
	 * A request owns this frozen view until completion or timeout. Closing releases its budget once.
	 */
	public static final class Frozen implements AutoCloseable
	{
		private final Snapshot _snapshot;
		private final Budget _budget;
		private final long _bytes;
		private final AtomicBoolean _closed = new AtomicBoolean();
		
		private Frozen(Snapshot snapshot, Budget budget, long bytes)
		{
			_snapshot = snapshot;
			_budget = budget;
			_bytes = bytes;
		}
		
		public Snapshot snapshot()
		{
			return _snapshot;
		}
		
		@Override
		public void close()
		{
			if (_closed.compareAndSet(false, true))
			{
				_budget.release(_bytes);
			}
		}
	}
	
	private final long _generation;
	private final long _startedMillis;
	private final Budget _budget;
	private final LinkedHashMap<Integer, Member> _members = new LinkedHashMap<>();
	private final LinkedHashMap<Key, Total> _totals = new LinkedHashMap<>();
	private final ArrayDeque<Event> _events = new ArrayDeque<>();
	private long _sequence;
	private long _detailsAfter;
	private long _charged;
	private Coverage _coverage = Coverage.COMPLETE;
	private boolean _closed;
	
	public Ledger(long generation, long startedMillis)
	{
		this(generation, startedMillis, RESIDENT_BUDGET);
	}
	
	Ledger(long generation, long startedMillis, Budget budget)
	{
		if ((generation == 0) || (startedMillis < 0))
		{
			throw new IllegalArgumentException("Invalid party generation");
		}
		
		_generation = generation;
		_startedMillis = startedMillis;
		_budget = budget;
		if (budget.acquire(BASE_CHARGE))
		{
			_charged = BASE_CHARGE;
		}
		else
		{
			_coverage = Coverage.MEMORY_LIMIT;
		}
	}
	
	public synchronized long sequence()
	{
		return _sequence;
	}
	
	public long generation()
	{
		return _generation;
	}
	
	public synchronized Coverage coverage()
	{
		return _coverage;
	}
	
	public synchronized long chargedBytes()
	{
		return _charged;
	}
	
	/**
	 * Leader changes do not call this unless a member label or presence actually changed.
	 * @param member the member descriptor
	 * @return {@code true} if the ledger changed
	 */
	public synchronized boolean member(Member member)
	{
		if (_closed || (_coverage != Coverage.COMPLETE) || member.equals(_members.get(member.id())))
		{
			return false;
		}
		
		if (_sequence == Long.MAX_VALUE)
		{
			return stop(Coverage.AMOUNT_OVERFLOW);
		}
		
		final boolean added = !_members.containsKey(member.id());
		if (added && (_members.size() == MAX_MEMBERS))
		{
			return stop(Coverage.STORAGE_LIMIT);
		}
		
		if (!reserve((added ? MEMBER_CHARGE : 0) + eventCharge()))
		{
			return stop(Coverage.MEMORY_LIMIT);
		}
		
		_members.put(member.id(), member);
		append(new Membership(++_sequence, member));
		return true;
	}
	
	/**
	 * @return {@code true} when the ledger changed, including an explicit coverage failure
	 */
	public synchronized boolean received(int recipient, Variant variant, long amount, long timeMillis, Source source, int npcTemplate, Destination destination)
	{
		if ((amount <= 0) || (timeMillis < 0) || (source == null) || (destination == null) || (npcTemplate < 0))
		{
			throw new IllegalArgumentException("Invalid confirmed receipt");
		}
		
		if (_closed || (_coverage != Coverage.COMPLETE))
		{
			return false;
		}
		
		// A completed credit can finish while a member is leaving: its original party owns it.
		if (!_members.containsKey(recipient))
		{
			return stop(Coverage.STORAGE_LIMIT);
		}
		
		final Key key = new Key(recipient, variant);
		final Total old = _totals.get(key);
		if ((old == null) && (_totals.size() == MAX_TOTALS))
		{
			return stop(Coverage.STORAGE_LIMIT);
		}
		
		if ((old != null) && (amount > (Long.MAX_VALUE - old.amount())))
		{
			return stop(Coverage.AMOUNT_OVERFLOW);
		}
		
		if (_sequence == Long.MAX_VALUE)
		{
			return stop(Coverage.AMOUNT_OVERFLOW);
		}
		
		if (!reserve((old == null ? TOTAL_CHARGE : 0) + eventCharge()))
		{
			return stop(Coverage.MEMORY_LIMIT);
		}
		
		final long next = ++_sequence;
		final long total = amount + (old == null ? 0 : old.amount());
		final long receipts = old == null ? 1 : old.receipts() + 1;
		final Key canonical = old == null ? key : old.key();
		_totals.put(canonical, new Total(canonical, total, receipts, old == null ? next : old.first(), next));
		append(new Receipt(next, timeMillis, canonical, amount, total, receipts, source, npcTemplate, destination));
		return true;
	}
	
	public synchronized Optional<Frozen> freeze(Budget snapshotBudget)
	{
		if (_closed)
		{
			return Optional.empty();
		}
		
		final long bytes = BASE_CHARGE + ((long) _members.size() * MEMBER_CHARGE) + ((long) _totals.size() * TOTAL_CHARGE);
		if (!snapshotBudget.acquire(bytes))
		{
			return Optional.empty();
		}
		
		return Optional.of(new Frozen(new Snapshot(_generation, _sequence, _startedMillis, _detailsAfter, _coverage, List.copyOf(_members.values()), List.copyOf(_totals.values())), snapshotBudget, bytes));
	}
	
	/**
	 * @param cursor the last delivered sequence
	 * @param limit the page size
	 * @return the following events, or an empty {@link Optional} when the caller must replace its view with a fresh snapshot
	 */
	public synchronized Optional<List<Event>> after(long cursor, int limit)
	{
		if ((limit < 1) || (limit > MAX_BATCH))
		{
			throw new IllegalArgumentException("Invalid batch size");
		}
		
		if (_closed || (cursor < 0) || (cursor > _sequence) || (!_events.isEmpty() && (cursor < (_events.getFirst().sequence() - 1))))
		{
			return Optional.empty();
		}
		
		final List<Event> result = new ArrayList<>(Math.min(limit, _events.size()));
		for (Event event : _events)
		{
			if (event.sequence() > cursor)
			{
				result.add(event);
				if (result.size() == limit)
				{
					break;
				}
			}
		}
		
		return Optional.of(List.copyOf(result));
	}
	
	/**
	 * Bounded request-edge scan, never called while holding inventory locks.
	 */
	public synchronized List<Receipt> details(Key key, long through, long before, int limit)
	{
		if ((limit < 1) || (limit > MAX_BATCH) || (through < 0) || (before < 0))
		{
			throw new IllegalArgumentException("Invalid detail cursor");
		}
		
		final List<Receipt> result = new ArrayList<>(limit);
		for (Iterator<Event> iterator = _events.descendingIterator(); iterator.hasNext();)
		{
			final Event event = iterator.next();
			if (event instanceof Receipt)
			{
				final Receipt receipt = (Receipt) event;
				if (receipt.key().equals(key) && (receipt.sequence() <= through) && ((before == 0) || (receipt.sequence() < before)))
				{
					result.add(receipt);
					if (result.size() == limit)
					{
						break;
					}
				}
			}
		}
		
		return List.copyOf(result);
	}
	
	public synchronized EventPage eventPage(long cursor, int limit)
	{
		final Optional<List<Event>> result = after(cursor, limit);
		return result.isEmpty() ? null : new EventPage(_detailsAfter, result.get());
	}
	
	public synchronized DetailPage detailPage(Key key, long through, long before, int limit)
	{
		return new DetailPage(_detailsAfter, details(key, through, before, limit));
	}
	
	private long eventCharge()
	{
		return _events.size() < MAX_EVENTS ? EVENT_CHARGE : 0;
	}
	
	private boolean reserve(long bytes)
	{
		if (!_budget.acquire(bytes))
		{
			return false;
		}
		
		_charged += bytes;
		return true;
	}
	
	private void append(Event event)
	{
		if (_events.size() == MAX_EVENTS)
		{
			final Event removed = _events.removeFirst();
			if (removed instanceof Receipt)
			{
				_detailsAfter = removed.sequence();
			}
		}
		
		_events.addLast(event);
	}
	
	private boolean stop(Coverage reason)
	{
		_coverage = reason;
		
		// One emergency fault record is covered by BASE_CHARGE even when the global budget is full.
		if (_sequence < Long.MAX_VALUE)
		{
			append(new Stopped(++_sequence, reason));
		}
		
		return true;
	}
	
	@Override
	public synchronized void close()
	{
		if (_closed)
		{
			return;
		}
		
		_closed = true;
		_members.clear();
		_totals.clear();
		_events.clear();
		_budget.release(_charged);
		_charged = 0;
	}
}
