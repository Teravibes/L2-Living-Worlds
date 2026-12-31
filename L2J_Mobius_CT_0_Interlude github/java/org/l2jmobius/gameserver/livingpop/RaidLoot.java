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
import java.util.List;
import java.util.Random;
import java.util.function.IntPredicate;
import java.util.function.IntToDoubleFunction;
import java.util.function.ToLongFunction;

/**
 * What a raid boss drops, rolled for real the way the server rolls it: each group fires at its chance and gives one of its
 * items (the items' chances add up to 100 inside a group), each ungrouped entry fires on its own. A raid boss is killed
 * once, so the drops are real items, not expected values. Pure (no game types), so the standalone test lane covers it.
 */
public final class RaidLoot
{
	private RaidLoot()
	{
	}

	/**
	 * One item of a drop list.
	 * @param itemId the item
	 * @param chance the item's chance in percent (inside its group, or alone)
	 * @param min the smallest amount
	 * @param max the largest amount
	 */
	public record Entry(int itemId, double chance, long min, long max)
	{
	}

	/**
	 * A drop group: one roll at the group's chance, and the item is picked by the items' chances.
	 * @param chance the group's chance in percent
	 * @param entries the items
	 */
	public record Group(double chance, List<Entry> entries)
	{
	}

	/**
	 * @param item an item
	 * @param count how many
	 */
	public record Drop(int itemId, long count)
	{
	}

	/**
	 * Rolls a raid boss's death drops.
	 * @param groups the groups; an ungrouped entry is a group of its own with chance 100 and the entry's chance as its item chance of 100
	 * @param chanceMultiplier the server's raid drop chance rate
	 * @param amountMultiplier the server's raid drop amount rate
	 * @param maxChanceDrops the server's cap on chance-based drops per raid kill (DropMaxOccurrencesRaidboss); 0 or less drops nothing, as on the server
	 * @param random the dice
	 * @return the items dropped, adena included
	 */
	public static List<Drop> roll(List<Group> groups, double chanceMultiplier, double amountMultiplier, int maxChanceDrops, Random random)
	{
		return roll(groups, chanceMultiplier, amountMultiplier, maxChanceDrops, 100.0, 100.0, random);
	}

	/**
	 * The server's level gap chance (NpcTemplate's drop calculation): 100% while the killer is at most {@code minDifference}
	 * levels above the victim, falling in a straight line to {@code minChance} at {@code maxDifference} levels and above.
	 * @param victimLevel the victim's level
	 * @param killerLevel the killer's level
	 * @param minDifference DropItemMinLevelDifference, DropAdenaMinLevelDifference or DropRaidMinLevelDifference
	 * @param maxDifference DropItemMaxLevelDifference, DropAdenaMaxLevelDifference or DropRaidMaxLevelDifference
	 * @param minChance DropItemMinLevelGapChance, DropAdenaMinLevelGapChance or DropRaidMinLevelGapChance
	 * @return the chance in percent that a picked drop survives the gap check
	 */
	public static double levelGapChance(int victimLevel, int killerLevel, int minDifference, int maxDifference, double minChance)
	{
		final double low = -maxDifference;
		final double high = -minDifference;
		if (high <= low)
		{
			return ((victimLevel - killerLevel) >= high) ? 100.0 : minChance;
		}
		final double clamped = Math.max(low, Math.min(high, victimLevel - killerLevel));
		return (((clamped - low) * (100.0 - minChance)) / (high - low)) + minChance;
	}

	/**
	 * Rolls a raid boss's death drops with the server's level gap check: each picked drop survives at {@code itemGapChance}
	 * (adena at {@code adenaGapChance}), as the server tests each item before it drops.
	 * @param groups the groups
	 * @param chanceMultiplier the server's raid drop chance rate
	 * @param amountMultiplier the server's raid drop amount rate
	 * @param maxChanceDrops the server's cap on chance-based drops per raid kill
	 * @param itemGapChance the level gap chance for items, in percent (levelGapChance)
	 * @param adenaGapChance the level gap chance for adena, in percent
	 * @param random the dice
	 * @return the items dropped, adena included
	 */
	public static List<Drop> roll(List<Group> groups, double chanceMultiplier, double amountMultiplier, int maxChanceDrops, double itemGapChance, double adenaGapChance, Random random)
	{
		return roll(groups, chanceMultiplier, amountMultiplier, maxChanceDrops, itemGapChance, adenaGapChance, null, null, random);
	}

	/**
	 * As {@link #roll(List, double, double, int, double, double, Random)}, with the server's drop rules: an item that never
	 * drops is skipped (its share of the group drops nothing), and a single item drops without the amount rate.
	 * @param groups the groups
	 * @param chanceMultiplier the server's raid drop chance rate
	 * @param amountMultiplier the server's raid drop amount rate
	 * @param maxChanceDrops the server's cap on chance-based drops per raid kill
	 * @param itemGapChance the level gap chance for items, in percent
	 * @param adenaGapChance the level gap chance for adena, in percent
	 * @param neverDrops items that never drop (Rates.ini DropExcludedItems, DropExcludeSkillBooks), or null for none
	 * @param single items that drop one copy whatever the amount rate (DropAmountStackableOnly), or null for none
	 * @param random the dice
	 * @return the items dropped, adena included
	 */
	public static List<Drop> roll(List<Group> groups, double chanceMultiplier, double amountMultiplier, int maxChanceDrops, double itemGapChance, double adenaGapChance, IntPredicate neverDrops, IntPredicate single, Random random)
	{
		return roll(groups, id -> chanceMultiplier, id -> amountMultiplier, maxChanceDrops, itemGapChance, adenaGapChance, neverDrops, single, random);
	}

	/**
	 * As {@link #roll(List, double, double, int, double, double, IntPredicate, IntPredicate, Random)}, with a chance and an amount rate per
	 * item, as the server takes them: Rates.ini DropChanceMultiplierByItemId / DropAmountMultiplierByItemId replace the raid rates for the
	 * items they list, and herbs take the herb rates. A group is let through at its chance times the highest rate among its items, and a
	 * picked item with a lower rate then drops at its own rate's share of that, so each item drops about as often as the server drops it.
	 * @param groups the groups
	 * @param chanceRate the chance rate of an item
	 * @param amountRate the amount rate of an item
	 * @param maxChanceDrops the server's cap on chance-based drops per raid kill
	 * @param itemGapChance the level gap chance for items, in percent
	 * @param adenaGapChance the level gap chance for adena, in percent
	 * @param neverDrops items that never drop, or null for none
	 * @param single items that drop one copy whatever the amount rate, or null for none
	 * @param random the dice
	 * @return the items dropped, adena included
	 */
	public static List<Drop> roll(List<Group> groups, IntToDoubleFunction chanceRate, IntToDoubleFunction amountRate, int maxChanceDrops, double itemGapChance, double adenaGapChance, IntPredicate neverDrops, IntPredicate single, Random random)
	{
		final List<Drop> drops = new ArrayList<>();
		if (maxChanceDrops <= 0)
		{
			return drops;
		}
		// shortcut: a drop counts toward the cap when its group chance times its item chance is under 100%, close to the server's per-item test (which uses the running total within the group); exact once raid loot is rolled by the server itself.
		int chanceDrops = 0;
		for (Group group : groups)
		{
			double topRate = 0.0;
			for (Entry entry : group.entries())
			{
				topRate = Math.max(topRate, chanceRate.applyAsDouble(entry.itemId()));
			}
			final double groupChance = Math.min(100.0, group.chance() * topRate);
			if (random.nextDouble() * 100.0 >= groupChance)
			{
				continue;
			}
			double total = 0.0;
			for (Entry entry : group.entries())
			{
				total += entry.chance();
			}
			double pick = random.nextDouble() * Math.max(100.0, total); // chances that add up to less than 100 leave a share that drops nothing
			for (Entry entry : group.entries())
			{
				pick -= entry.chance();
				if (pick < 0.0)
				{
					if ((neverDrops != null) && neverDrops.test(entry.itemId()))
					{
						break; // the server never drops it: its share of the group drops nothing
					}
					final double rate = chanceRate.applyAsDouble(entry.itemId());
					if ((rate < topRate) && ((random.nextDouble() * topRate) >= rate))
					{
						break; // an item with a lower rate of its own than the group's highest: it drops at its own rate
					}
					// The cap is checked per item, as the server does: a sure group can still hold an item that only drops by chance.
					final boolean chance = (Math.min(100.0, group.chance() * rate) * entry.chance() / 100.0) < 100.0;
					if (chance && (chanceDrops >= maxChanceDrops))
					{
						break; // the cap is reached: only the sure drops still come
					}
					final double gap = (entry.itemId() == DropYield.ADENA) ? adenaGapChance : itemGapChance;
					if ((gap < 100.0) && ((random.nextDouble() * 100.0) > gap))
					{
						break; // too far above the boss: the server's level gap check takes this drop
					}
					final long span = Math.max(0L, entry.max() - entry.min());
					final long count = Math.round((entry.min() + (long) (random.nextDouble() * (span + 1))) * (((single != null) && single.test(entry.itemId())) ? 1.0 : amountRate.applyAsDouble(entry.itemId())));
					if (count > 0L)
					{
						drops.add(new Drop(entry.itemId(), count));
						if (chance)
						{
							chanceDrops++;
						}
					}
					break;
				}
			}
		}
		return drops;
	}

	/**
	 * As the server rolls a raid boss's death drops with Rates.ini DropGroupIndependentRolls on: every item of every group
	 * rolls once on its own (group chance times item chance times the rate), with the level gap check, and no cap (a cap
	 * of 0 or less still turns the drops off, as on the server).
	 * @param groups the groups
	 * @param chanceMultiplier the server's raid drop chance rate
	 * @param amountMultiplier the server's raid drop amount rate
	 * @param maxChanceDrops the server's cap per kill: no effect on these rolls, but 0 or less means no drops
	 * @param itemGapChance the level gap chance for items, in percent
	 * @param adenaGapChance the level gap chance for adena, in percent
	 * @param neverDrops items that never drop, or null for none
	 * @param single items that drop one copy whatever the amount rate, or null for none
	 * @param random the dice
	 * @return the items dropped, adena included
	 */
	public static List<Drop> rollIndependent(List<Group> groups, double chanceMultiplier, double amountMultiplier, int maxChanceDrops, double itemGapChance, double adenaGapChance, IntPredicate neverDrops, IntPredicate single, Random random)
	{
		return rollIndependent(groups, id -> chanceMultiplier, id -> amountMultiplier, maxChanceDrops, itemGapChance, adenaGapChance, neverDrops, single, random);
	}

	/**
	 * As {@link #rollIndependent(List, double, double, int, double, double, IntPredicate, IntPredicate, Random)}, with a chance and an amount
	 * rate per item, as the server takes them (the per-item lists of Rates.ini and the herb rates replace the raid rates).
	 * @param groups the groups
	 * @param chanceRate the chance rate of an item
	 * @param amountRate the amount rate of an item
	 * @param maxChanceDrops the server's cap per kill: no effect on these rolls, but 0 or less means no drops
	 * @param itemGapChance the level gap chance for items, in percent
	 * @param adenaGapChance the level gap chance for adena, in percent
	 * @param neverDrops items that never drop, or null for none
	 * @param single items that drop one copy whatever the amount rate, or null for none
	 * @param random the dice
	 * @return the items dropped, adena included
	 */
	public static List<Drop> rollIndependent(List<Group> groups, IntToDoubleFunction chanceRate, IntToDoubleFunction amountRate, int maxChanceDrops, double itemGapChance, double adenaGapChance, IntPredicate neverDrops, IntPredicate single, Random random)
	{
		final List<Drop> drops = new ArrayList<>();
		if (maxChanceDrops <= 0)
		{
			return drops;
		}
		for (Group group : groups)
		{
			for (Entry entry : group.entries())
			{
				if ((neverDrops != null) && neverDrops.test(entry.itemId()))
				{
					continue;
				}
				final double gap = (entry.itemId() == DropYield.ADENA) ? adenaGapChance : itemGapChance;
				if ((gap < 100.0) && ((random.nextDouble() * 100.0) > gap))
				{
					continue; // the server's level gap check comes before the chance roll
				}
				if ((random.nextDouble() * 100.0) >= ((group.chance() * entry.chance() / 100.0) * chanceRate.applyAsDouble(entry.itemId())))
				{
					continue;
				}
				final long span = Math.max(0L, entry.max() - entry.min());
				final long count = (long) ((entry.min() + (long) (random.nextDouble() * (span + 1))) * (((single != null) && single.test(entry.itemId())) ? 1.0 : amountRate.applyAsDouble(entry.itemId()))); // truncated like DropRules.amount
				if (count > 0L)
				{
					drops.add(new Drop(entry.itemId(), count));
				}
			}
		}
		return drops;
	}

	/**
	 * Splits the drops as evenly as whole items allow, as cooperative players would: adena equally, then the items from the
	 * most valuable down, each to the member who holds the least value so far. Not perfect (a lone weapon goes to one
	 * member), but close, and the same bot is not first in line every time (ties go to the member after {@code start}).
	 * @param drops the rolled drops
	 * @param members how many members
	 * @param adenaId the adena item id
	 * @param value what a drop is worth (its price times its count)
	 * @param start the member who wins ties
	 * @return per member, the drops they get (the list at index i is member i's)
	 */
	public static List<List<Drop>> share(List<Drop> drops, int members, int adenaId, ToLongFunction<Drop> value, int start)
	{
		final List<List<Drop>> result = new ArrayList<>();
		final long[] held = new long[Math.max(0, members)];
		for (int i = 0; i < members; i++)
		{
			result.add(new ArrayList<>());
		}
		if (members <= 0)
		{
			return result;
		}
		final List<Drop> items = new ArrayList<>();
		for (Drop drop : drops)
		{
			if (drop.itemId() == adenaId)
			{
				final long each = drop.count() / members;
				final long rest = drop.count() % members;
				for (int i = 0; i < members; i++)
				{
					final long mine = each + (Math.floorMod(i - start, members) < rest ? 1L : 0L);
					if (mine > 0L)
					{
						result.get(i).add(new Drop(adenaId, mine));
						held[i] += mine;
					}
				}
			}
			else
			{
				items.add(drop);
			}
		}
		items.sort((x, y) -> Long.compare(value.applyAsLong(y), value.applyAsLong(x)));
		for (Drop drop : items)
		{
			int best = Math.floorMod(start, members);
			for (int step = 1; step < members; step++)
			{
				final int i = Math.floorMod(start + step, members);
				if (held[i] < held[best])
				{
					best = i;
				}
			}
			result.get(best).add(drop);
			held[best] += Math.max(0L, value.applyAsLong(drop));
		}
		return result;
	}
}
