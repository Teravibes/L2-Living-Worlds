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

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Hot hunting 2.0: a hot living bot's fight book. For each monster type it meets on its spot, the fight the cold model (cold sim 4.0,
 * {@link ColdMatchup}) plays for it: alone from full MP and from its MP reserve, and against packs of two and three. The hunter asks for
 * the types it sees ({@link #want}) on the game thread; the resolver thread makes the rows ({@link #refresh}) with the same bodies and
 * shared rows the cold bots use, and publishes an immutable book the hunter reads ({@link #book}). A type not in the book yet is judged
 * the Classic way until it is. Only made while {@code HotHunting = V2}.
 */
public final class HotFightBook
{
	/** A book older than this is made again (its gear, shots or buffs may have changed since). */
	private static final long REBUILD_MS = 10 * 60_000L;
	/** At most this many new monster types per bot per resolver tick, so one bot on a crowded spot cannot hold the tick. */
	private static final int NEW_TYPES_PER_TICK = 6;
	/** At most this many types in one book: the oldest asked for falls out first. */
	private static final int MAX_TYPES = 24;

	/**
	 * One monster type's fights.
	 * @param full alone, from full MP, servitor out
	 * @param low alone, from its MP reserve, servitor out
	 * @param fullBare alone, from full MP, no servitor
	 * @param lowBare alone, from its MP reserve, no servitor
	 * @param pack2 two of them together, from full MP, servitor out (null when unknown)
	 * @param pack3 three of them together, from full MP, servitor out (null when unknown)
	 * @param pack2Bare two of them together, from full MP, no servitor (null when unknown)
	 * @param pack3Bare three of them together, from full MP, no servitor (null when unknown)
	 */
	public record Entry(ColdRotation.Fight full, ColdRotation.Fight low, ColdRotation.Fight fullBare, ColdRotation.Fight lowBare, ColdRotation.Fight pack2, ColdRotation.Fight pack3, ColdRotation.Fight pack2Bare, ColdRotation.Fight pack3Bare)
	{
		/**
		 * @param mp the MP it has
		 * @param pet whether its servitor is out
		 * @return the fight it can afford alone
		 */
		public ColdRotation.Fight at(double mp, boolean pet)
		{
			final ColdRotation.Fight top = pet ? full : fullBare;
			return (mp >= top.mpUsed()) ? top : (pet ? low : lowBare);
		}

		/**
		 * The pack fight together (its area skills hitting them all). Only made from full MP: with less MP than it uses, or unknown, there is
		 * none, and the caller fights the pack one by one (FPC-714: a single monster's fight stood in for the whole pack).
		 * @param size how many of this type it fights together (2 or 3; 1 is {@link #at})
		 * @param mp the MP it has
		 * @param pet whether its servitor is out
		 * @return the pack's fight, or {@code null}
		 */
		public ColdRotation.Fight pack(int size, double mp, boolean pet)
		{
			if (size <= 1)
			{
				return at(mp, pet);
			}
			final ColdRotation.Fight pack = (size >= 3) ? (pet ? pack3 : pack3Bare) : (pet ? pack2 : pack2Bare);
			return ((pack == null) || (mp < pack.mpUsed())) ? null : pack;
		}

		/**
		 * @param pet whether its servitor is out
		 * @return this type's fights for {@link HotFightRules#compose}
		 */
		public HotFightRules.Fights fights(boolean pet)
		{
			return new HotFightRules.Fights()
			{
				@Override
				public HotFightRules.Leg alone(double mp)
				{
					return leg(at(mp, pet));
				}

				@Override
				public HotFightRules.Leg together(int size, double mp)
				{
					final ColdRotation.Fight fight = pack(size, mp, pet);
					return (fight == null) ? null : leg(fight);
				}
			};
		}

		private static HotFightRules.Leg leg(ColdRotation.Fight fight)
		{
			return new HotFightRules.Leg(fight.ms(), fight.stalemate(), fight.mpUsed(), fight.hpTaken(), fight.hpVariance(), fight.hpHealed());
		}
	}

	/**
	 * @param level the bot's level when it was made
	 * @param builtAt when it was made (wall clock ms)
	 * @param entries the monster types, by NPC id
	 * @param potions [HP a second, seconds] of each healing potion, by item id
	 * @param aggression the bot's aggression trait (0 to 100), for its rest line
	 * @param key the cold model key it was made for (class, level, skills, gear, shots, enchants...): a new key makes it again
	 */
	public record Book(int level, long builtAt, Map<Integer, Entry> entries, Map<Integer, double[]> potions, int aggression, String key)
	{
		/** @return the type's fights, or null when not made yet */
		public Entry entry(int npcId)
		{
			return entries.get(npcId);
		}
	}

	private static final ConcurrentHashMap<Long, Book> BOOKS = new ConcurrentHashMap<>();
	private static final ConcurrentHashMap<Long, Set<Integer>> WANTED = new ConcurrentHashMap<>();
	/** When each bot's key was last looked at. */
	private static final ConcurrentHashMap<Long, Long> KEY_CHECKED = new ConcurrentHashMap<>();
	/** A bot's key (its gear, shots, class...) is looked at this often. */
	private static final long KEY_CHECK_MS = 30_000L;

	private HotFightBook()
	{
	}

	/**
	 * @param botId the bot's row id
	 * @return its book, or null while none is made
	 */
	public static Book book(long botId)
	{
		return BOOKS.get(botId);
	}

	/**
	 * Asks for a monster type's fights (game thread). Cheap when it is in the book already.
	 * @param botId the bot's row id
	 * @param npcId the monster type
	 */
	public static void want(long botId, int npcId)
	{
		final Book book = BOOKS.get(botId);
		if ((book != null) && book.entries().containsKey(npcId))
		{
			return;
		}
		WANTED.computeIfAbsent(botId, id -> ConcurrentHashMap.newKeySet()).add(npcId);
	}

	/**
	 * Drops the books of bots that are no longer hot, or all of them when V2 is off (resolver thread).
	 * @param hot the ids of the bots hot now
	 */
	static void retain(Set<Long> hot)
	{
		if (!HotFightRules.settings().v2())
		{
			BOOKS.clear();
			WANTED.clear();
			KEY_CHECKED.clear();
			return;
		}
		BOOKS.keySet().retainAll(hot);
		WANTED.keySet().retainAll(hot);
		KEY_CHECKED.keySet().retainAll(hot);
	}

	/**
	 * Makes or updates one hot bot's book when it asked for new types, its cold model key changed (gear, shots, class, skills, level), or
	 * the book is old (resolver thread). A new type adds its rows without making the book younger (FPC-714).
	 * @param bot the bot
	 * @param tables its cold model table (the host's coldTable)
	 * @param keys its cold model key (null: none, the book is kept by level and age only)
	 * @param now wall clock ms
	 * @return whether a book was made
	 */
	static boolean refresh(ColdBot bot, Function<ColdBot, ColdMatchup> tables, Function<ColdBot, String> keys, long now)
	{
		final long id = bot.getId();
		final Book old = BOOKS.get(id);
		final Set<Integer> wanted = WANTED.get(id);
		String key = (old != null) ? old.key() : null;
		if ((keys != null) && ((old == null) || ((now - KEY_CHECKED.getOrDefault(id, 0L)) >= KEY_CHECK_MS)))
		{
			KEY_CHECKED.put(id, now);
			key = keys.apply(bot);
		}
		final boolean stale = (old != null) && ((old.level() != bot.getLevel()) || ((now - old.builtAt()) >= REBUILD_MS) || !java.util.Objects.equals(key, old.key()));
		final boolean asked = (wanted != null) && !wanted.isEmpty();
		if (!stale && !asked)
		{
			return false;
		}
		final java.util.LinkedHashSet<Integer> types = new java.util.LinkedHashSet<>();
		if (old != null)
		{
			types.addAll(old.entries().keySet()); // kept as made, or made again for a new level or gear when stale
		}
		int fresh = 0;
		if (wanted != null)
		{
			for (Integer npcId : wanted.toArray(new Integer[0]))
			{
				if (fresh >= NEW_TYPES_PER_TICK)
				{
					break;
				}
				wanted.remove(npcId);
				if (types.add(npcId))
				{
					fresh++;
				}
			}
		}
		while (types.size() > MAX_TYPES)
		{
			types.remove(types.iterator().next());
		}
		final Map<Integer, Entry> entries = new HashMap<>();
		synchronized (ColdBody.class)
		{
			final ColdMatchup table = tables.apply(bot);
			if (table == null)
			{
				return false;
			}
			for (int npcId : types)
			{
				final Entry kept = ((old != null) && !stale) ? old.entries().get(npcId) : null;
				if (kept != null)
				{
					entries.put(npcId, kept);
					continue;
				}
				final ColdMatchup.Row row = table.row(npcId);
				if (row == null)
				{
					continue; // an unknown template: judged the Classic way
				}
				entries.put(npcId, new Entry(row.full(), row.low(), row.fullBare(), row.lowBare(), table.pack(npcId, 2, true), table.pack(npcId, 3, true), table.pack(npcId, 2, false), table.pack(npcId, 3, false)));
			}
		}
		final Map<Integer, double[]> potions = new HashMap<>();
		for (int potion : LivingSupplies.POTION_IDS)
		{
			final double[] heal = ColdMatchup.potionHeal(potion);
			if (heal != null)
			{
				potions.put(potion, heal.clone());
			}
		}
		BOOKS.put(id, new Book(bot.getLevel(), ((old != null) && !stale) ? old.builtAt() : now, Map.copyOf(entries), Map.copyOf(potions), bot.getTraits().aggression(), key));
		return true;
	}

	/**
	 * A party healer's heal on the holder over a fight (FPC-716): one cast's power from the heal skill, read without casting it (FPC-715 cast it
	 * for real on the live holder to measure it), its pace, and casts its MP now plus regen pays for.
	 * @param healer the healer
	 * @param mp the MP it starts with (its MP now, or its max when judged rested)
	 * @param windowMs the fight's length
	 * @return HP a second, 0 when it has no heal for others
	 */
	public static double partyHealPerSecond(org.l2jmobius.gameserver.model.actor.Player healer, double mp, long windowMs)
	{
		final org.l2jmobius.gameserver.model.skill.Skill heal = ColdParty.healFor(healer);
		if (heal == null)
		{
			return 0;
		}
		final double every = Math.max(ColdRotation.castMs(healer, heal), ColdRotation.reuseMs(healer, heal));
		final double regen = org.l2jmobius.gameserver.model.stats.Formulas.calcMpRegen(healer) / ColdLoop.REGEN_TICK_S;
		return HotFightRules.healerPerSecond(LivingPopulationRaidRuntime.healPower(heal), every, org.l2jmobius.gameserver.managers.PhantomCombatActions.mpCost(healer, heal), mp, regen, Math.max(1000L, windowMs));
	}

	/** @return how many books are held (for the status line) */
	static int size()
	{
		return BOOKS.size();
	}
}
