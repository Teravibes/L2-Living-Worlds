package org.l2jmobius.gameserver.fermata.companion.abilities;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledFuture;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import org.l2jmobius.gameserver.fermata.companion.CompanionLog;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.fermata.companion.hooks.CombatHooks;
import org.l2jmobius.gameserver.fermata.companion.hooks.CombatHooks.Handle;

/**
 * Which companions are in the world, so passives that need a combat hook have one only while a companion of their family is out, and hear only the
 * fights a companion is part of.
 * <p>
 * A companion is tracked when the core summons it ({@link CompanionAbilityBook#onCompanionSummoned}), when it is built (its family passive's stat
 * funcs are created in the {@code Summon} constructor; {@link CompanionPassives} attaches a func template whose attach condition reports the
 * companion and creates no func) and when it uses an ability. A sweep every second while anything is tracked iterates the tracked companions only
 * (never the world; it starts with the first tracked companion and stops with the last) and:
 * <ul>
 * <li>drops companions that left the world (gone, or never shown within {@link #SPAWN_GRACE_MS}); a summon its owner still holds while it is
 * between two regions (it follows its owner's teleport) keeps everything;</li>
 * <li>registers a family's gated listeners as <i>scoped</i> hook listeners while at least one of its companions is out and removes them with the
 * last;</li>
 * <li>holds a hook interest ({@link CombatHooks#addInterest}) on every living, out companion of a gated family, so the scoped listeners run only
 * for an event that involves such a companion;</li>
 * <li>runs the passives that tick (Restless Spirits) and prunes lapsed taunts.</li>
 * </ul>
 * When a companion leaves ({@link #forget}, or a sweep finds it gone) its interest is released, its taunts end, and every timed behaviour of its
 * abilities ({@link CompanionTimed}) ends with its listeners and interests. With no companion out, nothing is registered and nothing runs.
 */
public final class CompanionPresence
{
	private static final CompanionLog LOGGER = new CompanionLog(CompanionPresence.class.getName());

	static final long SWEEP_MS = 1000;
	static final long SPAWN_GRACE_MS = 30_000;

	/** One tracked companion. */
	static final class Entry
	{
		final Creature creature;
		/** Re-read every sweep: a companion reported from its constructor may not know its family yet. */
		volatile int family;
		final long trackedAt;
		volatile boolean seen;
		/** The last sweep that found it out. */
		volatile long seenAt;

		/** The hook interest held on the companion while its family's gated listeners concern it. Guarded by the class lock. */
		Handle interest;

		/** What ends when the companion leaves: its abilities' timed behaviours (idempotent finishers). */
		final List<Runnable> ends = new CopyOnWriteArrayList<>();

		/** Restless Spirits: the current spirit (-1 none), when it came, and its effect. */
		int spirit = -1;
		long spiritAt;
		Object spiritEffect;

		Entry(Creature creature, int family, long trackedAt)
		{
			this.creature = creature;
			this.family = family;
			this.trackedAt = trackedAt;
		}
	}

	/** Called every sweep for each visible tracked companion of a family. */
	@FunctionalInterface
	interface Ticker
	{
		void tick(Entry entry, long nowMs);
	}

	private static final Map<Integer, Entry> TRACKED = new ConcurrentHashMap<>();
	@SuppressWarnings("unchecked")
	private static final Supplier<Handle[]>[] GATES = new Supplier[CompanionKit.FAMILY_COUNT];
	private static final Handle[][] LIVE_GATES = new Handle[CompanionKit.FAMILY_COUNT][];
	private static final Ticker[] TICKERS = new Ticker[CompanionKit.FAMILY_COUNT];
	private static final List<IntConsumer> FORGETTERS = new CopyOnWriteArrayList<>();

	private static ScheduledFuture<?> _sweep;

	private CompanionPresence()
	{
	}

	/**
	 * Give a family a listener set that exists only while one of its companions is out. The gate registers <i>scoped</i> listeners
	 * ({@code CombatHooks.addScoped...}): each out companion of the family carries a hook interest, so they hear only that companion's fights.
	 * @param family : The family.
	 * @param gate : Registers the listeners and returns their handles.
	 */
	static synchronized void gate(int family, Supplier<Handle[]> gate)
	{
		GATES[family] = gate;
	}

	/**
	 * Give a family a passive that ticks with the sweep.
	 * @param family : The family.
	 * @param ticker : The ticker.
	 */
	static synchronized void ticker(int family, Ticker ticker)
	{
		TICKERS[family] = ticker;
	}

	/**
	 * @param forgetter : Told the object id of each companion that left, to drop what it remembers about it.
	 */
	static void onForget(IntConsumer forgetter)
	{
		FORGETTERS.add(forgetter);
	}

	/**
	 * Track a companion (idempotent; anything that is not a family companion is ignored).
	 * @param creature : The creature.
	 */
	public static void track(Creature creature)
	{
		if (creature == null)
		{
			return;
		}

		// A summon reported by its family passive is a companion even before it knows its family; anything else needs one now.
		final int family = CompanionKit.familyOf(creature);
		if (family < 0 && !(creature instanceof Summon))
		{
			return;
		}

		if (TRACKED.putIfAbsent(creature.getObjectId(), new Entry(creature, family, System.currentTimeMillis())) == null)
		{
			startSweep();
		}
	}

	/**
	 * A companion entered the world: track it, and open its family's gate and hold its interest now rather than at the next sweep.
	 * @param creature : The companion.
	 */
	static void summoned(Creature creature)
	{
		track(creature);
		sweep();
	}

	/**
	 * Stop tracking a companion now (it was stored, dismissed, withdrawn or released): its interest is released, its taunts and timed behaviours end
	 * and its family's gate closes if it was the last one out.
	 * @param creature : The companion.
	 */
	public static void forget(Creature creature)
	{
		if (creature == null)
		{
			return;
		}

		final Entry entry;
		synchronized (CompanionPresence.class)
		{
			entry = TRACKED.remove(creature.getObjectId());
			if (entry == null)
			{
				return;
			}

			release(entry);
		}

		departed(entry);
		sweep();
	}

	/**
	 * Tie a timed behaviour to its companion: it also ends when the companion leaves.
	 * @param companion : The companion.
	 * @param end : The behaviour's idempotent finisher.
	 * @return True if tied (the finisher may already have run, when the companion left meanwhile); false for a creature that is no companion.
	 */
	static boolean untilGone(Creature companion, Runnable end)
	{
		track(companion);
		final Entry entry = entry(companion);
		if (entry == null)
		{
			return false;
		}

		entry.ends.add(end);

		// The companion left between the two lines: its departure may have missed this finisher.
		if (TRACKED.get(companion.getObjectId()) != entry)
		{
			end.run();
		}

		return true;
	}

	/**
	 * Untie a finished behaviour.
	 * @param companion : The companion.
	 * @param end : The finisher {@link #untilGone} tied.
	 */
	static void untie(Creature companion, Runnable end)
	{
		final Entry entry = entry(companion);
		if (entry != null)
		{
			entry.ends.remove(end);
		}
	}

	/**
	 * @param creature : A creature.
	 * @return Its entry, or null if it is not tracked.
	 */
	static Entry entry(Creature creature)
	{
		return (creature == null) ? null : TRACKED.get(creature.getObjectId());
	}

	/**
	 * @param family : A family.
	 * @return True while that family's gated listeners are registered.
	 */
	static synchronized boolean isGateOpen(int family)
	{
		return LIVE_GATES[family] != null;
	}

	/**
	 * @return True while the sweep task is scheduled (tests).
	 */
	static synchronized boolean isSweeping()
	{
		return _sweep != null;
	}

	private static synchronized void startSweep()
	{
		if (_sweep == null)
		{
			_sweep = ThreadPool.scheduleAtFixedRate(CompanionPresence::sweep, SWEEP_MS, SWEEP_MS);
		}
	}

	/**
	 * One sweep: drop departed companions, hold and release interests, open and close family gates, tick the ticking passives, prune lapsed taunts.
	 */
	static void sweep()
	{
		List<Entry> gone = null;
		synchronized (CompanionPresence.class)
		{
			final long now = System.currentTimeMillis();
			final int[] visible = new int[CompanionKit.FAMILY_COUNT];
			for (Entry entry : TRACKED.values())
			{
				final Creature creature = entry.creature;
				if (!isOut(creature))
				{
					// Not shown yet, or still its owner's summon between two regions (a teleport): it keeps its interest and its family's gate a while.
					final long since = entry.seen ? entry.seenAt : entry.trackedAt;
					if ((!entry.seen || isOwnersSummon(creature)) && now - since <= SPAWN_GRACE_MS)
					{
						if (entry.seen && entry.family >= 0)
						{
							visible[entry.family]++;
						}
						continue;
					}

					if (TRACKED.remove(creature.getObjectId(), entry))
					{
						release(entry);
						if (gone == null)
						{
							gone = new ArrayList<>(2);
						}
						gone.add(entry);
					}
					continue;
				}

				entry.seen = true;
				entry.seenAt = now;
				if (creature instanceof Summon)
				{
					entry.family = CompanionKit.familyOf(creature);
				}

				final int family = entry.family;
				if (family < 0)
				{
					release(entry);
					continue;
				}

				visible[family]++;

				// Interest only on a living companion whose family's passives listen.
				if (GATES[family] != null && !creature.isDead())
				{
					if (entry.interest == null)
					{
						entry.interest = CombatHooks.addInterest(creature);
					}
				}
				else
				{
					release(entry);
				}

				final Ticker ticker = TICKERS[family];
				if (ticker != null)
				{
					try
					{
						ticker.tick(entry, now);
					}
					catch (RuntimeException e)
					{
						// A ticking passive never stops the sweep.
					}
				}
			}

			for (int family = 0; family < CompanionKit.FAMILY_COUNT; family++)
			{
				final Supplier<Handle[]> gate = GATES[family];
				if (gate == null)
				{
					continue;
				}

				if (visible[family] > 0 && LIVE_GATES[family] == null)
				{
					LIVE_GATES[family] = gate.get();
				}
				else if (visible[family] == 0 && LIVE_GATES[family] != null)
				{
					Handle.removeAll(LIVE_GATES[family]);
					LIVE_GATES[family] = null;
				}
			}

			if (TRACKED.isEmpty() && _sweep != null)
			{
				_sweep.cancel(false);
				_sweep = null;
			}
		}

		// What a departed companion leaves behind ends outside the lock (finishers may exit effects and send packets).
		if (gone != null)
		{
			for (Entry entry : gone)
			{
				departed(entry);
			}
		}

		CompanionTaunt.prune();
	}

	/**
	 * Release a companion's interest (caller holds the class lock).
	 * @param entry : Its entry.
	 */
	private static void release(Entry entry)
	{
		if (entry.interest != null)
		{
			entry.interest.remove();
			entry.interest = null;
		}
	}

	/**
	 * A companion left: forget what is remembered about it, end its taunts and its timed behaviours. Called once per entry, outside the class lock.
	 * @param entry : Its entry, no longer tracked.
	 */
	private static void departed(Entry entry)
	{
		final Creature creature = entry.creature;
		for (IntConsumer forgetter : FORGETTERS)
		{
			forgetter.accept(creature.getObjectId());
		}

		CompanionTaunt.releaseAllBy(creature);

		for (Runnable end : entry.ends)
		{
			try
			{
				end.run();
			}
			catch (RuntimeException e)
			{
				LOGGER.error("Ending a companion ability behaviour failed.", e);
			}
		}
	}

	/**
	 * @param creature : A tracked creature.
	 * @return True while it is in the world as its owner's summon.
	 */
	private static boolean isOut(Creature creature)
	{
		if (!creature.isSpawned())
		{
			return false;
		}

		return !(creature instanceof Summon) || isOwnersSummon(creature);
	}

	/**
	 * @param creature : A tracked creature.
	 * @return True while it is a summon its owner still holds (whether or not it is in a region right now).
	 */
	private static boolean isOwnersSummon(Creature creature)
	{
		return creature instanceof Summon summon && summon.getOwner() != null && summon.getOwner().getSummon() == summon;
	}

	/**
	 * Forget everything, release every interest and close every gate (tests).
	 */
	static synchronized void resetForTests()
	{
		for (Entry entry : TRACKED.values())
		{
			release(entry);
		}

		TRACKED.clear();
		for (int family = 0; family < CompanionKit.FAMILY_COUNT; family++)
		{
			if (LIVE_GATES[family] != null)
			{
				Handle.removeAll(LIVE_GATES[family]);
			}

			LIVE_GATES[family] = null;
		}
		if (_sweep != null)
		{
			_sweep.cancel(false);
		}

		_sweep = null;
	}

	/**
	 * Track a creature as a companion of a family without the family lookup (tests).
	 */
	static void trackForTests(Creature creature, int family)
	{
		TRACKED.put(creature.getObjectId(), new Entry(creature, family, System.currentTimeMillis()));
	}
}
