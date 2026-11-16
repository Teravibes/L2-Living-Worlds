/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General
 * Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.IntToLongFunction;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * What a bot's catch is worth on this server (read from the data, not guessed): a fish or a treasure chest opens by double click into oil, scales, gems or bones (the item skills
 * 2190-2207, RestorationRandom), the Fishing Guild member (multisell 009) exchanges those for Proofs of Catching a Fish, and the proofs buy the guild skills Expand Inventory (1372, +6
 * bag slots a level) and Expand Storage (1371, +6 warehouse and freight slots a level) in fishingSkillTree.xml. There is no weight limit skill from fishing on this server.
 * A bot opens a catch and exchanges what it gets only when that is worth more than selling it, a proof being worth what the next expansion it can learn is worth spread over its
 * price in proofs ({@link #SLOT_ADENA}). Pure (no game types), so the standalone test lane covers it.
 * shortcut: the skill conditions (10 free slots, 80% weight) are not checked, the bot opens in town where it sells next; the slot value is one constant, not a per bot figure.
 */
public final class FishRewards
{
	/** Proof of Catching a Fish: no shop buys it, only the guild's skills take it. */
	public static final int PROOF = 7609;
	/** Expand Inventory (the bag). */
	public static final int INVENTORY_SKILL = 1372;
	/** Expand Storage (warehouse and freight). */
	public static final int STORAGE_SKILL = 1371;
	/** skills 1371 and 1372 add 6 slots a level (#power 6 12 18 ... 48). */
	public static final int SLOTS_PER_LEVEL = 6;
	/** MANUAL: what one extra slot is worth to a bot, in adena (decides whether proofs beat selling the oil). */
	public static final long SLOT_ADENA = 100_000L;

	/** One result of an opening: its chance in 100 and what it gives. */
	public record Group(double chance, Map<Integer, Long> items)
	{
	}

	/** A level of a guild skill: the character level it needs and its price in proofs. */
	public record Step(int skillId, int level, int minLevel, long proofs)
	{
	}

	/**
	 * The data.
	 * @param opens fish or chest item id to what opening one can give
	 * @param proofs item id to the proofs one of it exchanges for (1 to 1 exchanges only)
	 * @param steps skill id to its levels in order
	 */
	public record Data(Map<Integer, List<Group>> opens, Map<Integer, Long> proofs, Map<Integer, List<Step>> steps)
	{
	}

	/** The bag the rules work on. */
	public interface Bag
	{
		long held(int itemId);

		void take(int itemId, long count);

		void give(int itemId, long count);
	}

	/**
	 * What a visit did.
	 * @param opened fish or chests opened, by item id
	 * @param got what opening them gave
	 * @param exchanged what went to the guild for proofs
	 * @param proofs the proofs it got for them
	 * @param learned the guild skill levels it learned
	 */
	public record Result(Map<Integer, Long> opened, Map<Integer, Long> got, Map<Integer, Long> exchanged, long proofs, List<Step> learned)
	{
		public boolean any()
		{
			return !opened.isEmpty() || !exchanged.isEmpty() || !learned.isEmpty();
		}
	}

	private FishRewards()
	{
	}

	/** @return the skill level a bot knows (0 for none) from its skill map */
	public static int level(Map<Integer, Integer> known, int skillId)
	{
		return (known == null) ? 0 : known.getOrDefault(skillId, 0);
	}

	/** @return the next level of a guild skill, or null when it knows the last or none is listed */
	public static Step next(Data data, int skillId, Map<Integer, Integer> known)
	{
		final List<Step> steps = data.steps().get(skillId);
		final int have = level(known, skillId);
		return ((steps == null) || (have >= steps.size())) ? null : steps.get(have);
	}

	/**
	 * @param data the data
	 * @param known the skills it knows (null: skills not tracked)
	 * @param level the bot's level
	 * @return the expansion it saves proofs for (the bag first, then the warehouse), or null when it can learn none yet
	 */
	public static Step target(Data data, Map<Integer, Integer> known, int level)
	{
		if (known == null)
		{
			return null;
		}
		for (int skill : new int[]
		{
			INVENTORY_SKILL,
			STORAGE_SKILL
		})
		{
			final Step step = next(data, skill, known);
			if ((step != null) && (level >= step.minLevel()))
			{
				return step;
			}
		}
		return null;
	}

	/** @return what one proof is worth to a bot saving for this step, in adena (0 when it saves for none) */
	public static long proofValue(Step step)
	{
		return (step == null) ? 0L : ((SLOT_ADENA * SLOTS_PER_LEVEL) / Math.max(1L, step.proofs()));
	}

	/** The exchange rule: the guild's proofs for an item, when they are worth more than the item sold. */
	public static boolean exchanges(long proofsPerItem, long sellUnit, long proofValue)
	{
		return (proofsPerItem > 0L) && ((proofsPerItem * proofValue) > sellUnit);
	}

	/** @return what one item is worth to a bot: the sale, or its proofs when the exchange beats it */
	public static long worth(Data data, int itemId, long sellUnit, long proofValue)
	{
		if (itemId == PROOF)
		{
			return proofValue; // the treasure chests give proofs themselves
		}
		final long proofs = data.proofs().getOrDefault(itemId, 0L);
		return exchanges(proofs, sellUnit, proofValue) ? (proofs * proofValue) : sellUnit;
	}

	/** The opening rule: open a fish or chest when what it gives is worth more, on average, than selling it. */
	public static boolean opens(Data data, int itemId, IntToLongFunction sell, long proofValue)
	{
		final List<Group> groups = data.opens().get(itemId);
		if ((groups == null) || groups.isEmpty())
		{
			return false;
		}
		double expected = 0.0;
		for (Group group : groups)
		{
			for (Map.Entry<Integer, Long> item : group.items().entrySet())
			{
				expected += (group.chance() / 100.0) * item.getValue() * worth(data, item.getKey(), sell.applyAsLong(item.getKey()), proofValue);
			}
		}
		return expected > sell.applyAsLong(itemId);
	}

	/**
	 * One town visit at the Fishing Guild member: opens what is worth opening, exchanges what is worth exchanging, then learns every expansion level the proofs pay for.
	 * @param data the data
	 * @param bag the bot's bag and warehouse
	 * @param sell what the vendor pays for one of an item
	 * @param known the skills it knows (null: not tracked, nothing is exchanged or learned); learned levels are written into it
	 * @param level the bot's level
	 * @param pressed whether its bag is crowded or it already saves proofs (else it only sells)
	 * @param items the item ids it holds
	 * @param random the dice for the openings
	 * @return what it did
	 */
	public static Result visit(Data data, Bag bag, IntToLongFunction sell, Map<Integer, Integer> known, int level, boolean pressed, Iterable<Integer> items, Random random)
	{
		final Map<Integer, Long> opened = new TreeMap<>();
		final Map<Integer, Long> got = new TreeMap<>();
		final Map<Integer, Long> exchanged = new TreeMap<>();
		final List<Step> learned = new ArrayList<>();
		long proofs = 0L;
		final List<Integer> held = new ArrayList<>();
		items.forEach(held::add);
		final long value = pressed ? proofValue(target(data, known, level)) : 0L;
		for (int itemId : held)
		{
			if (!opens(data, itemId, sell, value))
			{
				continue;
			}
			final long count = bag.held(itemId);
			final List<Group> groups = data.opens().get(itemId);
			for (long i = 0; i < count; i++)
			{
				double roll = 100.0 * random.nextDouble();
				for (Group group : groups)
				{
					if (roll <= group.chance())
					{
						group.items().forEach((id, n) -> got.merge(id, n, Long::sum));
						break;
					}
					roll -= group.chance();
				}
			}
			bag.take(itemId, count);
			opened.put(itemId, count);
		}
		got.forEach(bag::give);
		held.addAll(got.keySet());
		for (int itemId : new java.util.TreeSet<>(held))
		{
			final long per = data.proofs().getOrDefault(itemId, 0L);
			final long count = bag.held(itemId);
			if ((count > 0L) && exchanges(per, sell.applyAsLong(itemId), value))
			{
				bag.take(itemId, count);
				bag.give(PROOF, per * count);
				exchanged.put(itemId, count);
				proofs += per * count;
			}
		}
		for (Step step = target(data, known, level); (step != null) && (bag.held(PROOF) >= step.proofs()); step = target(data, known, level))
		{
			bag.take(PROOF, step.proofs());
			known.put(step.skillId(), step.level());
			learned.add(step);
		}
		return new Result(opened, got, exchanged, proofs, learned);
	}

	/** @return the bag slots (or warehouse slots) a guild skill level adds */
	public static int slots(Map<Integer, Integer> known, int skillId)
	{
		return level(known, skillId) * SLOTS_PER_LEVEL;
	}

	/**
	 * Reads the fish and chest item skills (skills 2190 to 2207 of the skill files).
	 * @param skills a skill file
	 * @return fish or chest item id to what opening one gives
	 */
	public static Map<Integer, List<Group>> parseOpens(InputStream skills) throws Exception
	{
		final Map<Integer, List<Group>> out = new HashMap<>();
		final NodeList list = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(skills).getElementsByTagName("skill");
		for (int i = 0; i < list.getLength(); i++)
		{
			final Element skill = (Element) list.item(i);
			final int id = Integer.parseInt(skill.getAttribute("id"));
			if ((id < 2190) || (id > 2207))
			{
				continue;
			}
			final String[] fish = firstText(skill, "table", "#itemConsumeId").trim().split("\\s+");
			final NodeList values = skill.getElementsByTagName("value");
			for (int v = 0; v < values.getLength(); v++)
			{
				final Element value = (Element) values.item(v);
				final int index = Integer.parseInt(value.getAttribute("level")) - 1;
				if ((index < 0) || (index >= fish.length))
				{
					continue;
				}
				final List<Group> groups = new ArrayList<>();
				for (org.w3c.dom.Node n = value.getFirstChild(); n != null; n = n.getNextSibling())
				{
					if ((n instanceof Element group) && "item".equals(group.getTagName()))
					{
						final Map<Integer, Long> items = new TreeMap<>();
						final NodeList inner = group.getElementsByTagName("item");
						for (int k = 0; k < inner.getLength(); k++)
						{
							final Element item = (Element) inner.item(k);
							items.merge(Integer.parseInt(item.getAttribute("id")), Long.parseLong(item.getAttribute("count")), Long::sum);
						}
						groups.add(new Group(Double.parseDouble(group.getAttribute("chance")), items));
					}
				}
				out.put(Integer.parseInt(fish[index]), groups);
			}
		}
		return out;
	}

	private static String firstText(Element parent, String tag, String name)
	{
		final NodeList tags = parent.getElementsByTagName(tag);
		for (int i = 0; i < tags.getLength(); i++)
		{
			if (name.equals(((Element) tags.item(i)).getAttribute("name")))
			{
				return tags.item(i).getTextContent();
			}
		}
		return "";
	}

	/**
	 * Reads the Fishing Guild's exchange (multisell 009): the entries that give proofs for one item and nothing else.
	 * @param multisell the multisell file
	 * @return item id to the proofs one gives
	 */
	public static Map<Integer, Long> parseExchange(InputStream multisell) throws Exception
	{
		final Map<Integer, Long> out = new HashMap<>();
		final NodeList entries = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(multisell).getElementsByTagName("item");
		for (int i = 0; i < entries.getLength(); i++)
		{
			final Element entry = (Element) entries.item(i);
			final NodeList in = entry.getElementsByTagName("ingredient");
			final NodeList prod = entry.getElementsByTagName("production");
			if ((in.getLength() == 1) && (prod.getLength() == 1) && (Integer.parseInt(((Element) prod.item(0)).getAttribute("id")) == PROOF) && (Long.parseLong(((Element) in.item(0)).getAttribute("count")) == 1L))
			{
				out.put(Integer.parseInt(((Element) in.item(0)).getAttribute("id")), Long.parseLong(((Element) prod.item(0)).getAttribute("count")));
			}
		}
		return out;
	}
}
