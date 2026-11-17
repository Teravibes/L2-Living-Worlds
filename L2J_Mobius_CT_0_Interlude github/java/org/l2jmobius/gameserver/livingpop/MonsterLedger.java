/*
 * Copyright (c) 2013 L2jMobius
 *
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Random;

/**
 * The cold bot sim 4.0's world above speed 1 (SimSpeed): a monster a cold bot kills is not killed in the real world (the real respawn runs on
 * the real clock, which the fast sim outruns); it is recorded here as dead until the sim time the stock server would have brought it back at 1x,
 * and every cold read of "is this monster alive" asks the ledger first.
 * <p>
 * When the stock server brings it back (a real kill at 1x, Npc.doDie -> DecayTaskManager -> Npc.onDecay -> Spawn.decreaseCount ->
 * RespawnTaskManager -> Spawn.respawnNpc):
 * <ul>
 * <li>the corpse decays when the decay task's next poll finds {@code kill + corpse time} passed: DecayTaskManager runs every 1,000 ms and decays on
 * {@code currentTime > time}, so 1 to 1,000 ms after it;</li>
 * <li>the respawn is then scheduled for {@code decay + delay}, the delay a random one between the spawn's minimum and maximum (inclusive, Rnd.get) when they differ,
 * else the minimum; a spawn with respawn off, or no spawn, never brings it back;</li>
 * <li>RespawnTaskManager polls every 1,000 ms the same way, so the monster is back 1 to 1,000 ms after that.</li>
 * </ul>
 * Between the decay and the respawn the monster is not in the world at all ({@link #listed}); before the decay its corpse is, dead.
 * shortcut: the two polls' phase is fixed at 1x (the second jitter follows from the first plus a constant); two fresh draws are used, a difference of
 * under a second of sim time in when it returns, upgrade when a respawn delay under a minute matters.
 * No game classes: the game side is {@link ColdWorld}.
 * @param <M> what the caller keeps with the entry (the monster), handed back when it is due
 */
public final class MonsterLedger<M>
{
	/** The decay and respawn task managers' poll period. */
	public static final long POLL_MS = 1000L;
	/** The time of a monster that never returns. */
	public static final long NEVER = Long.MAX_VALUE;

	private record Entry<M>(M who, int id, long decayAt, long aliveAt)
	{
	}

	private final Map<Integer, Entry<M>> _byId = new HashMap<>();
	private final PriorityQueue<Entry<M>> _due = new PriorityQueue<>(Comparator.<Entry<M>> comparingLong(Entry::aliveAt).thenComparingInt(Entry::id));

	/**
	 * When the corpse decays, as DecayTaskManager does it.
	 * @param now the sim time of the kill
	 * @param corpseMs the corpse time (template corpse time, plus the spoiled or seeded extension)
	 * @param rng the host's random
	 * @return the sim time the corpse leaves the world
	 */
	public static long decayAt(long now, long corpseMs, Random rng)
	{
		return now + corpseMs + 1 + rng.nextInt((int) POLL_MS);
	}

	/**
	 * When the monster is back, as Spawn.decreaseCount and RespawnTaskManager do it.
	 * @param decayAt the sim time its corpse left
	 * @param respawns whether its spawn brings it back (Spawn.isRespawnEnabled, and it has a spawn)
	 * @param minMs the spawn's shortest respawn delay (Spawn.getRespawnMinDelay)
	 * @param maxMs the spawn's longest (Spawn.getRespawnMaxDelay); the delay is random between the two when they differ
	 * @param rng the host's random
	 * @return the sim time it is alive again, {@link #NEVER} when its spawn does not bring it back
	 */
	public static long aliveAt(long decayAt, boolean respawns, long minMs, long maxMs, Random rng)
	{
		if (!respawns)
		{
			return NEVER;
		}
		final long delay = (maxMs > minMs) ? (minMs + rng.nextInt((int) Math.min(Integer.MAX_VALUE, (maxMs - minMs) + 1))) : minMs;
		return decayAt + delay + 1 + rng.nextInt((int) POLL_MS);
	}

	/**
	 * Records a cold kill. Rolls the host random in the stock order: the decay poll, the delay, the respawn poll.
	 * @param who what the caller keeps with it
	 * @param id the monster's object id
	 * @param now the sim time of the kill (the tick's, for every kill in a span, as the real kill happens at the tick at 1x)
	 * @param corpseMs the corpse time
	 * @param respawns whether its spawn brings it back
	 * @param minMs the spawn's shortest respawn delay
	 * @param maxMs the spawn's longest respawn delay
	 * @param capAt a monster of a day-only or night-only spawn is removed by the stock server when its period ends and a fresh one stands when the next starts: when
	 *            it would be back at or after this time, it is back at {@code capTo} instead ({@link #NEVER} for a spawn with no period)
	 * @param capTo the start of the spawn's next period
	 * @param rng the host's random
	 * @return the sim time it is alive again
	 */
	public long kill(M who, int id, long now, long corpseMs, boolean respawns, long minMs, long maxMs, long capAt, long capTo, Random rng)
	{
		final long decay = decayAt(now, corpseMs, rng);
		long alive = aliveAt(decay, respawns, minMs, maxMs, rng);
		if (alive >= capAt)
		{
			alive = capTo;
		}
		final Entry<M> entry = new Entry<>(who, id, decay, alive);
		final Entry<M> old = _byId.put(id, entry);
		if (old != null)
		{
			_due.remove(old);
		}
		_due.add(entry);
		return alive;
	}

	/** @return whether the ledger holds the monster dead (a corpse, or gone and not back yet) at that sim time */
	public boolean dead(int id, long now)
	{
		final Entry<M> entry = _byId.get(id);
		return (entry != null) && (now < entry.aliveAt());
	}

	/** @return whether the monster is in the world's lists at that sim time: not between its corpse's decay and its respawn */
	public boolean listed(int id, long now)
	{
		final Entry<M> entry = _byId.get(id);
		return (entry == null) || (now < entry.decayAt()) || (now >= entry.aliveAt());
	}

	/**
	 * Takes out the monsters that are back at that sim time, the earliest first.
	 * @param now the sim time
	 * @return what the caller kept with them
	 */
	public List<M> revive(long now)
	{
		final List<M> back = new ArrayList<>();
		while (!_due.isEmpty() && (_due.peek().aliveAt() <= now))
		{
			final Entry<M> entry = _due.poll();
			_byId.remove(entry.id());
			back.add(entry.who());
		}
		return back;
	}

	/**
	 * Forgets everything (the speed went back to 1: the real monsters were never killed and are all alive).
	 * @return how many monsters it held dead or unborn
	 */
	public int clear()
	{
		final int held = _byId.size();
		_byId.clear();
		_due.clear();
		return held;
	}

	/** @return how many monsters it holds */
	public int size()
	{
		return _byId.size();
	}
}
