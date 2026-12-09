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
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.IntToLongFunction;
import java.util.function.Predicate;

/**
 * The armor and jewelry rules of a living bot, by grade (Sateriok's decisions, Dec 7 2026). No grade (levels 1 to 19): the cheapest route to the
 * top piece of each slot through the NPC exchange (multisell 003: the worn piece and adena for the next one), several steps a visit, a second-hand
 * chain piece only when it costs less than the exchange would. D grade: the value set and the top pieces, bought straight to the target slot by
 * slot, then one piece of jewelry a visit, then a luxury chest or legs only when the bot is wealthy. C grade and up are the armor table's
 * ({@link GearRules}), from supply only (see ColdLifeShopping). Pure (no game types).
 */
public final class ArmorRules
{
	private ArmorRules()
	{
	}

	/**
	 * One line of an exchange multisell.
	 * @param from the piece given
	 * @param to the piece received
	 * @param adena the adena paid
	 */
	public record Exchange(int from, int to, long adena)
	{
	}

	/**
	 * @param change the piece put on
	 * @param exchange whether it is an exchange: the piece it replaces is given up, not sold, and the change's price is the adena of the exchange
	 */
	public record Step(LivingGear.Change change, boolean exchange)
	{
	}

	/**
	 * @param steps what it buys or exchanges, in order
	 * @param armorDone whether every armor slot is at its target once the steps are done (D grade; always true at other grades)
	 */
	public record Plan(List<Step> steps, boolean armorDone)
	{
	}

	/** The exchange chains: what a piece costs to get through the NPC shops and the exchange, and the cheapest way up a chain. */
	public static final class Graph
	{
		private final Map<Integer, List<Exchange>> _out = new HashMap<>();
		private final Map<Integer, List<Exchange>> _in = new HashMap<>();
		private final IntToLongFunction _shop;
		private final Map<Integer, Long> _cost = new HashMap<>();

		/**
		 * @param exchanges the exchange lines
		 * @param shop the lowest price an NPC shop sells an item at, 0 for none
		 */
		public Graph(List<Exchange> exchanges, IntToLongFunction shop)
		{
			_shop = shop;
			for (Exchange exchange : exchanges)
			{
				_out.computeIfAbsent(exchange.from(), k -> new ArrayList<>()).add(exchange);
				_in.computeIfAbsent(exchange.to(), k -> new ArrayList<>()).add(exchange);
			}
		}

		/** @return whether the piece is in a chain */
		public boolean has(int itemId)
		{
			return _out.containsKey(itemId) || _in.containsKey(itemId);
		}

		/** @return every piece in a chain */
		public Set<Integer> nodes()
		{
			final Set<Integer> nodes = new HashSet<>(_out.keySet());
			nodes.addAll(_in.keySet());
			return nodes;
		}

		/** @return the pieces a piece can be exchanged for */
		public List<Integer> next(int itemId)
		{
			final List<Integer> next = new ArrayList<>();
			_out.getOrDefault(itemId, List.of()).forEach(exchange -> next.add(exchange.to()));
			return next;
		}

		/** @return the adena of the cheapest exchange from one piece to another, -1 when there is none */
		public long edge(int from, int to)
		{
			long best = -1L;
			for (Exchange exchange : _out.getOrDefault(from, List.of()))
			{
				if ((exchange.to() == to) && ((best < 0L) || (exchange.adena() < best)))
				{
					best = exchange.adena();
				}
			}
			return best;
		}

		/** @return the cheapest path up the chains from one piece to another, the pieces from the first to the last, empty when there is none */
		public List<Integer> path(int from, int to)
		{
			final Map<Integer, Long> dist = new HashMap<>();
			final Map<Integer, Integer> prev = new HashMap<>();
			final PriorityQueue<long[]> queue = new PriorityQueue<>((a, b) -> Long.compare(a[0], b[0]));
			dist.put(from, 0L);
			queue.add(new long[] {0L, from});
			while (!queue.isEmpty())
			{
				final long[] top = queue.poll();
				final int node = (int) top[1];
				if (top[0] > dist.getOrDefault(node, Long.MAX_VALUE))
				{
					continue;
				}
				if (node == to)
				{
					break;
				}
				for (Exchange exchange : _out.getOrDefault(node, List.of()))
				{
					final long next = top[0] + exchange.adena();
					if (next < dist.getOrDefault(exchange.to(), Long.MAX_VALUE))
					{
						dist.put(exchange.to(), next);
						prev.put(exchange.to(), node);
						queue.add(new long[] {next, exchange.to()});
					}
				}
			}
			if (!dist.containsKey(to))
			{
				return List.of();
			}
			final List<Integer> path = new ArrayList<>();
			for (Integer node = to; node != null; node = (node == from) ? null : prev.get(node))
			{
				path.add(0, node);
			}
			return path;
		}

		/** @return the adena of the cheapest path between two pieces (0 for the same piece), -1 when there is none */
		public long pathCost(int from, int to)
		{
			if (from == to)
			{
				return 0L;
			}
			final List<Integer> path = path(from, to);
			long cost = 0L;
			for (int i = 1; i < path.size(); i++)
			{
				cost += edge(path.get(i - 1), path.get(i));
			}
			return path.isEmpty() ? -1L : cost;
		}

		/**
		 * @return what a piece costs to acquire through the NPCs: its shop price, or the cost of the piece it is exchanged from and the adena of the
		 *         exchange, whichever is less (recursively down the chain); 0 when no NPC route gives it. A second-hand price is never above this.
		 */
		public long cost(int itemId)
		{
			return cost(itemId, new HashSet<>());
		}

		private long cost(int itemId, Set<Integer> visiting)
		{
			final Long known = _cost.get(itemId);
			if (known != null)
			{
				return known;
			}
			if (!visiting.add(itemId))
			{
				return 0L;
			}
			long best = _shop.applyAsLong(itemId);
			for (Exchange exchange : _in.getOrDefault(itemId, List.of()))
			{
				final long input = cost(exchange.from(), visiting);
				if (input > 0L)
				{
					best = (best > 0L) ? Math.min(best, input + exchange.adena()) : (input + exchange.adena());
				}
			}
			visiting.remove(itemId);
			if (visiting.isEmpty())
			{
				_cost.put(itemId, Math.max(0L, best));
			}
			return Math.max(0L, best);
		}

		/** @return a second-hand price held to what the NPC route costs (a piece in no chain, or with no NPC route, keeps its price) */
		public long cap(int itemId, long price)
		{
			if (!has(itemId))
			{
				return price;
			}
			final long cost = cost(itemId);
			return (cost > 0L) ? Math.min(price, cost) : price;
		}
	}

	/** The D grade targets by armor type (gear_targets.tsv, written by tools/gear_data/gear_targets.py). */
	public static final class Targets
	{
		private final Map<String, Map<LivingGear.Slot, Integer>> _value = new HashMap<>();
		private final Map<String, Map<LivingGear.Slot, Integer>> _luxury = new HashMap<>();
		private final Map<String, Map<LivingGear.Slot, Integer>> _top = new HashMap<>();
		private final Map<String, Map<LivingGear.Slot, Integer>> _alt = new HashMap<>();
		private final Map<LivingGear.Slot, Integer> _jewel = new EnumMap<>(LivingGear.Slot.class);

		/** @return the table; a line that does not read is skipped */
		public static Targets parse(List<String> lines)
		{
			final Targets targets = new Targets();
			for (String raw : lines)
			{
				final int hash = raw.indexOf('#');
				final String[] part = ((hash >= 0) ? raw.substring(0, hash) : raw).trim().split("\\s+");
				if (part.length < 4)
				{
					continue;
				}
				try
				{
					final int id = Integer.parseInt(part[3]);
					final List<LivingGear.Slot> slots = switch (part[2])
					{
						case "chest" -> List.of(LivingGear.Slot.CHEST);
						case "legs" -> List.of(LivingGear.Slot.LEGS);
						case "head" -> List.of(LivingGear.Slot.HEAD);
						case "gloves" -> List.of(LivingGear.Slot.GLOVES);
						case "feet" -> List.of(LivingGear.Slot.FEET);
						case "shield" -> List.of(LivingGear.Slot.SHIELD);
						case "neck" -> List.of(LivingGear.Slot.NECK);
						case "ear" -> List.of(LivingGear.Slot.EAR1, LivingGear.Slot.EAR2);
						case "ring" -> List.of(LivingGear.Slot.RING1, LivingGear.Slot.RING2);
						default -> List.<LivingGear.Slot> of();
					};
					final Map<String, Map<LivingGear.Slot, Integer>> into = switch (part[0])
					{
						case "VALUE" -> targets._value;
						case "LUXURY" -> targets._luxury;
						case "TOP" -> targets._top;
						case "ALT" -> targets._alt;
						default -> null;
					};
					for (LivingGear.Slot slot : slots)
					{
						if ("JEWEL".equals(part[0]))
						{
							targets._jewel.put(slot, id);
						}
						else if (into != null)
						{
							into.computeIfAbsent(part[1], k -> new EnumMap<>(LivingGear.Slot.class)).put(slot, id);
						}
					}
				}
				catch (NumberFormatException e)
				{
					// skipped
				}
			}
			return targets;
		}

		/** @return whether the table has the value set of this armor type */
		public boolean knows(String type)
		{
			return _value.containsKey(type);
		}

		/** @return the target piece of a slot for an armor type: the value set's chest and legs, the top head, gloves and boots; 0 for none */
		public int target(String type, LivingGear.Slot slot)
		{
			final Integer value = _value.getOrDefault(type, Map.of()).get(slot);
			return (value != null) ? value : _top.getOrDefault(type, Map.of()).getOrDefault(slot, 0);
		}

		/** @return the luxury piece of a slot for an armor type, 0 for none */
		public int luxury(String type, LivingGear.Slot slot)
		{
			return _luxury.getOrDefault(type, Map.of()).getOrDefault(slot, 0);
		}

		/** @return a piece that counts as an upgrade next to the target (a mage's Gloves of Knowledge), 0 for none */
		public int alt(String type, LivingGear.Slot slot)
		{
			return _alt.getOrDefault(type, Map.of()).getOrDefault(slot, 0);
		}

		/** @return the top D jewelry piece of a slot, 0 for none */
		public int jewel(LivingGear.Slot slot)
		{
			return _jewel.getOrDefault(slot, 0);
		}
	}

	private static final List<LivingGear.Slot> ARMOR = List.of(LivingGear.Slot.CHEST, LivingGear.Slot.LEGS, LivingGear.Slot.HEAD, LivingGear.Slot.GLOVES, LivingGear.Slot.FEET);
	private static final List<LivingGear.Slot> JEWELRY = List.of(LivingGear.Slot.NECK, LivingGear.Slot.EAR1, LivingGear.Slot.EAR2, LivingGear.Slot.RING1, LivingGear.Slot.RING2);

	/** @return the armor slots of this bot: the five body slots, and the shield when its class carries one and its weapon leaves a hand free */
	private static List<LivingGear.Slot> armorSlots(Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, LivingGear.Items items)
	{
		final LivingGear.Piece weapon = items.worn(gear, LivingGear.Slot.WEAPON);
		if (!fit.shield() || ((weapon != null) && weapon.twoHanded()))
		{
			return ARMOR;
		}
		final List<LivingGear.Slot> slots = new ArrayList<>(ARMOR);
		slots.add(LivingGear.Slot.SHIELD);
		return slots;
	}

	private static int gain(LivingGear.Piece piece, LivingGear.Piece worn, LivingGear.Fit fit)
	{
		return Math.max(1, LivingGear.score(piece, fit) - ((worn == null) ? 0 : LivingGear.score(worn, fit)));
	}

	private static Step put(Map<LivingGear.Slot, Integer> gear, LivingGear.Slot slot, LivingGear.Piece piece, long price, boolean shop, boolean exchange, LivingGear.Fit fit, LivingGear.Items items)
	{
		final LivingGear.Piece worn = items.worn(gear, slot);
		final int gain = gain(piece, worn, fit);
		return new Step(new LivingGear.Change(slot, piece, price, shop, gain, true, LivingGear.put(gear, slot, piece, items)), exchange);
	}

	/**
	 * The top no-grade piece of a slot's kind that the class wears: a piece of the chains nothing better follows, the best score of them.
	 * @return the piece, or null
	 */
	static LivingGear.Piece top(Graph graph, LivingGear.Slot slot, LivingGear.Fit fit, LivingGear.Items items)
	{
		LivingGear.Piece best = null;
		for (int id : graph.nodes())
		{
			final LivingGear.Piece piece = items.piece(id);
			if ((piece == null) || (piece.kind() != slot.kind()) || (piece.grade() != 0) || !LivingGear.fits(piece, fit))
			{
				continue;
			}
			boolean beaten = false;
			for (int next : graph.next(id))
			{
				final LivingGear.Piece up = items.piece(next);
				if ((up != null) && (up.kind() == slot.kind()) && LivingGear.fits(up, fit))
				{
					beaten = true;
					break;
				}
			}
			if (!beaten && ((best == null) || (LivingGear.score(piece, fit) > LivingGear.score(best, fit)) || ((LivingGear.score(piece, fit) == LivingGear.score(best, fit)) && (piece.itemId() < best.itemId()))))
			{
				best = piece;
			}
		}
		return best;
	}

	/**
	 * No grade (levels 1 to 19): per slot, armor first and then jewelry, the cheapest route to the top piece. From its worn piece it exchanges up
	 * the chain; a piece offered below what the exchange would cost it (second-hand, another bot's, a crafter's) starts the chain from there; an
	 * NPC shop sells it a piece to start from only when it has no worn piece that reaches the top. Several steps a visit, as far as the adena goes.
	 * @param retail whether an offer is an NPC shop's sale
	 * @param locked slots it leaves alone
	 * @return the steps; the worn gear is updated in place
	 */
	public static Plan ng(Graph graph, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long budget, List<LivingGear.Offer> offers, Predicate<LivingGear.Offer> retail, LivingGear.Items items, java.util.Set<LivingGear.Slot> locked)
	{
		final List<Step> steps = new ArrayList<>();
		long left = Math.max(0L, budget);
		final List<LivingGear.Slot> slots = new ArrayList<>(armorSlots(gear, fit, items));
		slots.addAll(JEWELRY);
		for (LivingGear.Slot slot : slots)
		{
			if (locked.contains(slot))
			{
				continue;
			}
			final LivingGear.Piece target = top(graph, slot, fit, items);
			final LivingGear.Piece worn = items.worn(gear, slot);
			if ((target == null) || ((worn != null) && ((worn.grade() > 0) || (LivingGear.score(worn, fit) >= LivingGear.score(target, fit)))))
			{
				continue;
			}
			final long fromWorn = (worn == null) ? -1L : graph.pathCost(worn.itemId(), target.itemId());
			LivingGear.Offer start = null;
			long best = fromWorn;
			for (LivingGear.Offer offer : offers)
			{
				final LivingGear.Piece piece = offer.piece();
				if ((piece.kind() != slot.kind()) || (piece.grade() != 0) || (offer.price() <= 0L) || !LivingGear.fits(piece, fit) || !graph.has(piece.itemId()) || ((fromWorn >= 0L) && retail.test(offer)))
				{
					continue;
				}
				final long onward = graph.pathCost(piece.itemId(), target.itemId());
				if ((onward >= 0L) && ((best < 0L) || ((offer.price() + onward) < best)))
				{
					best = offer.price() + onward;
					start = offer;
				}
			}
			if (best < 0L)
			{
				continue;
			}
			int at;
			if (start != null)
			{
				if (start.price() > left)
				{
					continue;
				}
				left -= start.price();
				steps.add(put(gear, slot, start.piece(), start.price(), start.shop(), false, fit, items));
				at = start.piece().itemId();
			}
			else
			{
				at = worn.itemId();
			}
			final List<Integer> path = graph.path(at, target.itemId());
			for (int i = 1; i < path.size(); i++)
			{
				final long adena = graph.edge(path.get(i - 1), path.get(i));
				final LivingGear.Piece up = items.piece(path.get(i));
				if ((adena > left) || (up == null))
				{
					break;
				}
				left -= adena;
				steps.add(put(gear, slot, up, adena, true, true, fit, items));
			}
		}
		return new Plan(steps, true);
	}

	private static boolean satisfied(Targets targets, String type, LivingGear.Slot slot, LivingGear.Piece worn, LivingGear.Fit fit, LivingGear.Items items)
	{
		if ((worn != null) && (worn.grade() >= 2))
		{
			return true;
		}
		final int want = targets.target(type, slot);
		if (want == 0)
		{
			return true;
		}
		if (worn == null)
		{
			return false;
		}
		final LivingGear.Piece target = items.piece(want);
		final int id = worn.itemId();
		return (id == want) || (id == targets.luxury(type, slot)) || (id == targets.alt(type, slot)) || ((target != null) && (worn.grade() >= 1) && (LivingGear.score(worn, fit) >= LivingGear.score(target, fit)));
	}

	/** @return whether the armor of a D grade bot is at its targets: chest, legs, helmet, gloves and boots (a full-body chest needs no legs) */
	public static boolean armorDone(Targets targets, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, LivingGear.Items items)
	{
		if ((targets == null) || !targets.knows(fit.armor()))
		{
			return true;
		}
		final LivingGear.Piece chest = items.worn(gear, LivingGear.Slot.CHEST);
		for (LivingGear.Slot slot : armorSlots(gear, fit, items))
		{
			if ((slot == LivingGear.Slot.LEGS) && (chest != null) && chest.fullBody())
			{
				continue;
			}
			if (!satisfied(targets, fit.armor(), slot, items.worn(gear, slot), fit, items))
			{
				return false;
			}
		}
		return true;
	}

	/**
	 * D grade: the armor targets first, each bought straight to the target (no piece on the way), slot by slot; then, once the armor is at its
	 * targets, one piece of jewelry (the most M.Def for the adena); then one luxury chest or legs piece when it is wealthy.
	 * @param budget what it may spend on gear after its supplies
	 * @param floor what it keeps above a luxury piece: the next grade's cheapest shadow weapon and any weapon reserve
	 * @param locked slots it leaves alone
	 * @return the steps (never an exchange); the worn gear is updated in place
	 */
	public static Plan d(Targets targets, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long budget, long floor, List<LivingGear.Offer> offers, LivingGear.Items items, java.util.Set<LivingGear.Slot> locked)
	{
		final String type = fit.armor();
		final List<Step> steps = new ArrayList<>();
		long left = Math.max(0L, budget);
		for (LivingGear.Slot slot : armorSlots(gear, fit, items))
		{
			final LivingGear.Piece worn = items.worn(gear, slot);
			if (locked.contains(slot) || satisfied(targets, type, slot, worn, fit, items) || ((slot == LivingGear.Slot.LEGS) && (items.worn(gear, LivingGear.Slot.CHEST) != null) && items.worn(gear, LivingGear.Slot.CHEST).fullBody()))
			{
				continue;
			}
			final LivingGear.Offer offer = cheapest(offers, left, targets.target(type, slot), targets.alt(type, slot));
			if (offer != null)
			{
				left -= offer.price();
				steps.add(put(gear, slot, offer.piece(), offer.price(), offer.shop(), false, fit, items));
			}
		}
		final boolean done = armorDone(targets, gear, fit, items);
		if (done)
		{
			final Step jewel = jewelry(targets, gear, fit, left, offers, items, locked);
			if (jewel != null)
			{
				left -= jewel.change().price();
				steps.add(jewel);
			}
			for (LivingGear.Slot slot : List.of(LivingGear.Slot.CHEST, LivingGear.Slot.LEGS))
			{
				final int luxury = targets.luxury(type, slot);
				final LivingGear.Piece worn = items.worn(gear, slot);
				if (locked.contains(slot) || (luxury == 0) || ((worn != null) && ((worn.itemId() == luxury) || (worn.grade() >= 2))))
				{
					continue;
				}
				final LivingGear.Offer offer = cheapest(offers, Math.max(0L, left - Math.max(0L, floor)), luxury, 0);
				if (offer != null) // wealthy: what is left after it still covers the floor; one luxury piece at a time
				{
					steps.add(put(gear, slot, offer.piece(), offer.price(), offer.shop(), false, fit, items));
					break;
				}
			}
		}
		return new Plan(steps, done);
	}

	private static LivingGear.Offer cheapest(List<LivingGear.Offer> offers, long left, int first, int second)
	{
		LivingGear.Offer best = null;
		for (LivingGear.Offer offer : offers)
		{
			final int id = offer.piece().itemId();
			if (((id == first) || ((second != 0) && (id == second))) && (offer.price() > 0L) && (offer.price() <= left) && ((best == null) || (offer.price() < best.price())))
			{
				best = offer;
			}
		}
		return best;
	}

	/**
	 * One piece of jewelry at D grade: of the top D shop pieces (Elven Necklace, Earring, Ring) the slots below them still miss, the offer with the
	 * biggest M.Def gain for each adena over the piece it replaces. The slot is the weaker of its kind's slots that is not at the target.
	 */
	private static Step jewelry(Targets targets, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long left, List<LivingGear.Offer> offers, LivingGear.Items items, java.util.Set<LivingGear.Slot> locked)
	{
		LivingGear.Offer best = null;
		LivingGear.Slot bestSlot = null;
		double bestRatio = 0.0;
		for (LivingGear.Slot slot : JEWELRY)
		{
			final int want = targets.jewel(slot);
			final LivingGear.Piece target = (want == 0) ? null : items.piece(want);
			final LivingGear.Piece worn = items.worn(gear, slot);
			if (locked.contains(slot) || (target == null) || ((worn != null) && ((worn.grade() >= 2) || (worn.mDef() >= target.mDef()))))
			{
				continue;
			}
			final int gain = target.mDef() - ((worn == null) ? 0 : worn.mDef());
			final LivingGear.Offer offer = cheapest(offers, left, want, 0);
			if (offer == null)
			{
				continue;
			}
			final double ratio = (double) gain / offer.price();
			if ((best == null) || (ratio > bestRatio))
			{
				best = offer;
				bestSlot = slot;
				bestRatio = ratio;
			}
		}
		return (best == null) ? null : put(gear, bestSlot, best.piece(), best.price(), best.shop(), false, fit, items);
	}

	/**
	 * C grade and up: armor and jewelry come from supply only (crafters, second-hand, drops, other bots), never from an NPC shop, and only as upgrades
	 * ({@link LivingGear#shop}'s good-upgrade rule). The budget the caller gives is what is above the weapon reserve.
	 * @param retail whether an offer is an NPC shop's sale (left out)
	 * @return the steps (never an exchange); the worn gear is updated in place
	 */
	public static Plan supply(Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, int level, long budget, List<LivingGear.Offer> offers, Predicate<LivingGear.Offer> retail, LivingGear.Items items, java.util.Set<LivingGear.Slot> locked)
	{
		final List<LivingGear.Offer> supply = new ArrayList<>();
		for (LivingGear.Offer offer : offers)
		{
			if (!retail.test(offer))
			{
				supply.add(offer);
			}
		}
		final List<Step> steps = new ArrayList<>();
		for (LivingGear.Change change : LivingGear.shop(gear, fit, level, budget, supply, items, locked))
		{
			steps.add(new Step(change, false));
		}
		return new Plan(steps, true);
	}
}
