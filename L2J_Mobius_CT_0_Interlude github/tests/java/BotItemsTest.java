/*
 * Copyright (c) 2013 L2jMobius
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import org.l2jmobius.gameserver.livingpop.BotItems;

/**
 * The items a living bot keeps by id ({@link BotItems}): saving and loading, picking up within the bag's slots, the full
 * bag rule, protected items, the town visit, and that no item is ever made or lost. Pure classes only.
 */
public class BotItemsTest
{
	private static final int ORE = 1864; // stacks, 10 adena each
	private static final int THREAD = 1868; // stacks, 3 adena each
	private static final int GEM = 2000; // stacks, 500 adena each
	private static final int SWORD = 10; // one slot a piece, 1,000 adena
	private static final int DAGGER = 11; // one slot a piece, 200 adena
	private static final int BOOK = 12; // one slot a piece, nothing at the vendor

	private static final BotItems.Catalog CATALOG = new BotItems.Catalog()
	{
		@Override
		public long vendorPrice(int itemId)
		{
			switch (itemId)
			{
				case ORE:
					return 10L;
				case THREAD:
					return 3L;
				case GEM:
					return 500L;
				case SWORD:
					return 1000L;
				case DAGGER:
					return 200L;
				default:
					return 0L;
			}
		}

		@Override
		public boolean stackable(int itemId)
		{
			return itemId >= 1000;
		}

		@Override
		public long weight(int itemId)
		{
			switch (itemId)
			{
				case ORE:
					return 10L;
				case GEM:
					return 1L;
				case SWORD:
					return 1500L;
				case DAGGER:
					return 500L;
				default:
					return 0L;
			}
		}
	};

	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		testSaving();
		testPickUp();
		testFullBag();
		testProtected();
		testWeight();
		testVisit();
		testTrader();
		testNothingMadeOrLost();
		testSetHeld();

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}

	/** A live character handed bag and warehouse together reports one total back: nothing is counted twice, the bag is used up first. */
	private static void testSetHeld()
	{
		final BotItems same = BotItems.decode("3500:1", "3500:1"); // a flute in the bag and one stored
		same.setHeld(3500, 2L);
		check("the same live count leaves bag and warehouse as they were", same.carried().equals(Map.of(3500, 1L)) && same.warehouse().equals(Map.of(3500, 1L)));
		same.setHeld(3500, 1L);
		check("one used up comes from the bag first", same.carried().isEmpty() && same.warehouse().equals(Map.of(3500, 1L)));
		same.setHeld(3500, 0L);
		check("then from the warehouse", same.isEmpty());
		final BotItems more = BotItems.decode("2515:5", "2515:5");
		more.setHeld(2515, 13L);
		check("more is taken into the bag only", more.carried().equals(Map.of(2515, 8L)) && more.warehouse().equals(Map.of(2515, 5L)) && (more.held().get(2515) == 13L));
	}

	private static void testSaving()
	{
		final BotItems items = BotItems.decode("1864:30,10:2", "2000:1");
		check("loads the bag and the warehouse", items.carried().equals(Map.of(ORE, 30L, SWORD, 2L)) && items.warehouse().equals(Map.of(GEM, 1L)));
		final String[] saved = items.encode();
		check("saves them in item order", "10:2,1864:30".equals(saved[0]) && "2000:1".equals(saved[1]));
		final BotItems again = BotItems.decode(saved[0], saved[1]);
		check("a restart gives the same items", again.held().equals(items.held()) && again.carried().equals(items.carried()));
		check("nothing saves as null", (new BotItems().encode()[0] == null) && (new BotItems().encode()[1] == null) && new BotItems().isEmpty());
		check("a damaged entry is skipped", BotItems.decode("1864:5,x:3,:4,10:-1,11:0,12", null).carried().equals(Map.of(ORE, 5L)));
		check("a repeated entry adds up", BotItems.decode("1864:5,1864:7", null).carried().equals(Map.of(ORE, 12L)));
	}

	private static void testPickUp()
	{
		final BotItems items = new BotItems();
		check("a stack takes one slot", (items.pickUp(ORE, 50, 3, Map.of(), CATALOG).taken() == 50) && (items.carriedSlots(CATALOG) == 1));
		check("pieces take a slot each", (items.pickUp(SWORD, 2, 3, Map.of(), CATALOG).taken() == 2) && (items.carriedSlots(CATALOG) == 3));
		check("a stack it has takes more in a full bag", (items.pickUp(ORE, 20, 3, Map.of(), CATALOG).taken() == 20) && (items.carried().get(ORE) == 70L));
		check("takes what it uses", items.remove(SWORD, 1) && (items.carried().get(SWORD) == 1L) && !items.remove(SWORD, 2) && (items.carried().get(SWORD) == 1L));
		check("worth is what it would sell", items.worth(Map.of(), CATALOG) == (700L + 1000L));
		check("a protected item is not counted in its worth", items.worth(Map.of(SWORD, 1L), CATALOG) == 700L);

		final Map<Integer, Long> found = BotItems.roll(Map.of(ORE, 0.5, THREAD, 0.0), 10, new Random(1));
		check("five ore a stretch of ten kills at half an ore each", found.equals(Map.of(ORE, 5L)));
		check("nothing drops without kills", BotItems.roll(Map.of(ORE, 1.0), 0, new Random(1)).isEmpty());
	}

	private static void testFullBag()
	{
		// Two slots: ore (300) and a dagger (200). A gem (500) is worth more than the dagger, so the dagger is left behind.
		final BotItems items = BotItems.decode("1864:30,11:1", null);
		final BotItems.Pickup gem = items.pickUp(GEM, 1, 2, Map.of(), CATALOG);
		check("a full bag leaves the cheapest slot for a better item", (gem.taken() == 1) && gem.dropped().equals(Map.of(DAGGER, 1L)) && items.carried().equals(Map.of(ORE, 30L, GEM, 1L)));
		final BotItems.Pickup thread = items.pickUp(THREAD, 5, 2, Map.of(), CATALOG);
		check("but not for a worse one", (thread.taken() == 0) && thread.dropped().isEmpty() && items.carried().equals(Map.of(ORE, 30L, GEM, 1L)));
		final BotItems.Pickup swords = items.pickUp(SWORD, 3, 2, Map.of(), CATALOG);
		check("pieces worth more push out one slot each", (swords.taken() == 2) && swords.dropped().equals(Map.of(ORE, 30L, GEM, 1L)) && items.carried().equals(Map.of(SWORD, 2L)));
		check("an item worth nothing never pushes anything out", (items.pickUp(BOOK, 1, 2, Map.of(), CATALOG).taken() == 0) && items.carried().equals(Map.of(SWORD, 2L)));
		final BotItems none = new BotItems();
		check("no slots at all takes nothing", (none.pickUp(ORE, 5, 0, Map.of(), CATALOG).taken() == 0) && none.isEmpty());
	}

	private static void testProtected()
	{
		// A full bag of protected items: it stops picking up loot.
		final BotItems items = BotItems.decode("10:1,1864:30", null);
		final Map<Integer, Long> keep = Map.of(SWORD, 1L, ORE, 30L);
		final BotItems.Pickup gem = items.pickUp(GEM, 1, 2, keep, CATALOG);
		check("with only protected items in the bag it picks up nothing", (gem.taken() == 0) && gem.dropped().isEmpty() && items.carried().equals(Map.of(SWORD, 1L, ORE, 30L)));
		check("part of a stack protected keeps the stack", (items.pickUp(GEM, 1, 2, Map.of(SWORD, 1L, ORE, 10L), CATALOG).taken() == 0) && items.carried().containsKey(ORE));

		// A protected item it finds makes room by leaving an unprotected one, even a more valuable one.
		final BotItems bag = BotItems.decode("2000:3", null);
		final BotItems.Pickup wanted = bag.pickUp(THREAD, 4, 1, Map.of(THREAD, 4L), CATALOG);
		check("a protected find makes room", (wanted.taken() == 4) && wanted.dropped().equals(Map.of(GEM, 3L)) && bag.carried().equals(Map.of(THREAD, 4L)));

		// Protection is met from the warehouse first: the bag's copy is the one it can lose.
		final BotItems split = BotItems.decode("10:1", "10:1");
		final BotItems.Pickup gems = split.pickUp(GEM, 1, 1, Map.of(SWORD, 1L), CATALOG);
		check("the warehouse copy covers the protection", (gems.taken() == 0) && gems.dropped().isEmpty());
		final BotItems.Pickup more = split.pickUp(GEM, 3, 1, Map.of(SWORD, 1L), CATALOG);
		check("so the bag copy can go for something better", (more.taken() == 3) && more.dropped().equals(Map.of(SWORD, 1L)) && split.warehouse().equals(Map.of(SWORD, 1L)));
	}

	private static void testWeight()
	{
		final BotItems items = new BotItems();
		check("weight caps a stack", (items.pickUp(ORE, 20, 10, 100L, Map.of(), CATALOG).taken() == 10) && (items.carriedWeight(CATALOG) == 100L));
		check("a weightless gem still fits a heavy bag", items.pickUp(GEM, 5, 10, 100L, Map.of(), CATALOG).taken() == 5);

		// A dagger (200 adena, weight 500) in a bag that carries 1,600: a sword (1,000 adena, weight 1,500) needs the room.
		final BotItems heavy = BotItems.decode("11:1", null);
		final BotItems.Pickup sword = heavy.pickUp(SWORD, 1, 10, 1600L, Map.of(), CATALOG);
		check("a heavy better item pushes out a cheaper one for weight", (sword.taken() == 1) && sword.dropped().equals(Map.of(DAGGER, 1L)) && heavy.carried().equals(Map.of(SWORD, 1L)));
		final BotItems small = BotItems.decode("11:1", null);
		final BotItems.Pickup tooHeavy = small.pickUp(SWORD, 1, 10, 1000L, Map.of(), CATALOG);
		check("an item too heavy for the whole bag is left without dropping anything", (tooHeavy.taken() == 0) && tooHeavy.dropped().isEmpty() && small.carried().equals(Map.of(DAGGER, 1L)));
		final BotItems kept = BotItems.decode("11:1", null);
		check("a protected item is never pushed out for weight", (kept.pickUp(SWORD, 1, 10, 1600L, Map.of(DAGGER, 1L), CATALOG).taken() == 0) && kept.carried().equals(Map.of(DAGGER, 1L)));
	}

	private static void testVisit()
	{
		final BotItems items = BotItems.decode("10:2,1864:30,2000:2", "11:1");
		final BotItems.Visit visit = items.visit(Map.of(SWORD, 1L, GEM, 2L), 100, CATALOG);
		check("everything it does not keep is for sale, from the bag and the warehouse", visit.sold().equals(Map.of(SWORD, 1L, ORE, 30L, DAGGER, 1L)));
		check("what it keeps goes into the warehouse", visit.stored().equals(Map.of(SWORD, 1L, GEM, 2L)) && items.warehouse().equals(Map.of(SWORD, 1L, GEM, 2L)) && items.carried().isEmpty() && !visit.full());
		final BotItems.Visit released = items.visit(Map.of(GEM, 2L), 100, CATALOG);
		check("an item whose reason is gone is sold on the next visit", released.sold().equals(Map.of(SWORD, 1L)) && items.warehouse().equals(Map.of(GEM, 2L)));

		// A warehouse with one slot: the gem stack (1,500) goes in before the sword (1,000); the sword stays in the bag and
		// the visit says so.
		final BotItems tight = BotItems.decode("10:1,2000:3", null);
		final BotItems.Visit full = tight.visit(Map.of(SWORD, 1L, GEM, 3L), 1, CATALOG);
		check("the most valuable kept item goes in first", full.stored().equals(Map.of(GEM, 3L)) && tight.carried().equals(Map.of(SWORD, 1L)) && full.full() && full.sold().isEmpty());
		final BotItems.Visit again = tight.visit(Map.of(SWORD, 1L, GEM, 4L), 1, CATALOG);
		check("a full warehouse leaves the rest in the bag on every visit", again.stored().isEmpty() && again.full() && tight.carried().equals(Map.of(SWORD, 1L)));
		check("a visit that frees nothing is known before the trip", !BotItems.decode("10:1", "2000:1").visitFrees(Map.of(SWORD, 1L, GEM, 1L), 1, CATALOG) && BotItems.decode("10:1,1864:3", null).visitFrees(Map.of(SWORD, 1L), 0, CATALOG));
		final BotItems stack = BotItems.decode("2000:2", "2000:1");
		check("more of a stored stack joins it", stack.visit(Map.of(GEM, 3L), 1, CATALOG).stored().equals(Map.of(GEM, 2L)) && stack.warehouse().equals(Map.of(GEM, 3L)) && stack.carried().isEmpty());
	}

	/** A town trader that buys up to a cap per item, with no room for the book and the dagger going to the vendor only. */
	private static BotItems.Market trader(Map<Integer, Long> stock, long cap)
	{
		return new BotItems.Market()
		{
			@Override
			public long room(int itemId)
			{
				return Math.max(0L, cap - stock.getOrDefault(itemId, 0L));
			}

			@Override
			public boolean vendorOnly(int itemId)
			{
				return (itemId == DAGGER) || (itemId == BOOK);
			}
		};
	}

	private static void testTrader()
	{
		final Map<Integer, Long> stock = new HashMap<>(Map.of(ORE, 15L));
		final BotItems items = BotItems.decode("10:2,11:1,1864:30,2000:2", null);
		final BotItems.Visit visit = items.visit(Map.of(GEM, 2L), 100, CATALOG, trader(stock, 20L));
		check("the trader buys up to its cap, vendor-only items go to the vendor", visit.traded().equals(Map.of(SWORD, 2L, ORE, 5L)) && visit.sold().equals(Map.of(DAGGER, 1L)));
		check("what is over the cap is kept for the trader, in the warehouse", visit.unsold().equals(Map.of(ORE, 25L)) && items.warehouse().equals(Map.of(GEM, 2L, ORE, 25L)) && items.carried().isEmpty() && !visit.full());
		stock.merge(ORE, 5L, Long::sum);
		stock.merge(SWORD, 2L, Long::sum);
		final BotItems.Visit capped = items.visit(Map.of(GEM, 2L), 100, CATALOG, trader(stock, 20L));
		check("at the cap the trader buys nothing more, and the kept ore stays put", capped.traded().isEmpty() && capped.sold().isEmpty() && capped.stored().isEmpty() && items.warehouse().equals(Map.of(GEM, 2L, ORE, 25L)));
		stock.put(ORE, 0L);
		final BotItems.Visit offered = items.visit(Map.of(GEM, 2L), 100, CATALOG, trader(stock, 20L));
		check("once the stock sells, the kept ore is offered again from the warehouse", offered.traded().equals(Map.of(ORE, 20L)) && offered.unsold().equals(Map.of(ORE, 5L)) && items.warehouse().equals(Map.of(GEM, 2L, ORE, 5L)));

		// A one-slot warehouse: the protected gem takes it, so the ore the trader cannot take goes to the vendor.
		final BotItems tight = BotItems.decode("1864:10,2000:1", "1864:4");
		final BotItems.Visit overflow = tight.visit(Map.of(GEM, 1L), 1, CATALOG, trader(new HashMap<>(Map.of(ORE, 20L)), 20L));
		check("protected items get the warehouse first, kept trader items that do not fit go to the vendor", overflow.sold().equals(Map.of(ORE, 14L)) && overflow.unsold().isEmpty() && tight.warehouse().equals(Map.of(GEM, 1L)) && tight.carried().isEmpty() && !overflow.full());
		check("with no trader, the visit is the vendor visit", BotItems.decode("10:1", null).visit(Map.of(), 100, CATALOG, null).sold().equals(Map.of(SWORD, 1L)));
	}

	private static void testNothingMadeOrLost()
	{
		// Random pickups, uses, visits and restarts: what it holds is always what came in less what went out.
		final Random random = new Random(42);
		final int[] ids =
		{
			ORE,
			THREAD,
			GEM,
			SWORD,
			DAGGER,
			BOOK
		};
		BotItems items = new BotItems();
		final Map<Integer, Long> balance = new HashMap<>();
		boolean ok = true;
		for (int step = 0; step < 5000; step++)
		{
			final int itemId = ids[random.nextInt(ids.length)];
			final Map<Integer, Long> keep = new TreeMap<>();
			if (random.nextBoolean())
			{
				keep.put(ids[random.nextInt(ids.length)], (long) (1 + random.nextInt(3)));
			}
			switch (random.nextInt(5))
			{
				case 0:
				case 1:
				{
					final long count = 1 + random.nextInt(4);
					final BotItems.Pickup pickup = items.pickUp(itemId, count, 1 + random.nextInt(6), random.nextBoolean() ? Long.MAX_VALUE : random.nextInt(4000), keep, CATALOG);
					ok &= (pickup.taken() >= 0) && (pickup.taken() <= count);
					balance.merge(itemId, pickup.taken(), Long::sum);
					pickup.dropped().forEach((id, n) -> balance.merge(id, -n, Long::sum));
					break;
				}
				case 2:
				{
					final long count = 1 + random.nextInt(3);
					if (items.remove(itemId, count))
					{
						balance.merge(itemId, -count, Long::sum);
					}
					break;
				}
				case 3:
				{
					final Map<Integer, Long> before = items.held();
					final Map<Integer, Long> stock = new HashMap<>();
					stock.put(ORE, (long) random.nextInt(6));
					stock.put(SWORD, (long) random.nextInt(3));
					final long cap = random.nextInt(5);
					final BotItems.Market market = random.nextBoolean() ? trader(stock, cap) : null;
					final BotItems.Visit visit = items.visit(keep, 1 + random.nextInt(4), CATALOG, market);
					visit.sold().forEach((id, n) -> balance.merge(id, -n, Long::sum));
					visit.traded().forEach((id, n) -> balance.merge(id, -n, Long::sum));
					// The trader never buys past its cap or a vendor-only item, and the bag keeps only protected copies.
					for (Map.Entry<Integer, Long> entry : visit.traded().entrySet())
					{
						ok &= (market != null) && !market.vendorOnly(entry.getKey()) && (entry.getValue() <= Math.max(0L, cap - stock.getOrDefault(entry.getKey(), 0L)));
					}
					for (Map.Entry<Integer, Long> entry : items.carried().entrySet())
					{
						ok &= entry.getValue() <= keep.getOrDefault(entry.getKey(), 0L);
					}
					// Protected items never leave on a visit.
					for (Map.Entry<Integer, Long> entry : keep.entrySet())
					{
						final long kept = items.held().getOrDefault(entry.getKey(), 0L);
						ok &= (market == null) ? (kept == Math.min(entry.getValue(), before.getOrDefault(entry.getKey(), 0L))) : (kept >= Math.min(entry.getValue(), before.getOrDefault(entry.getKey(), 0L)));
					}
					break;
				}
				default:
				{
					final String[] saved = items.encode();
					items = BotItems.decode(saved[0], saved[1]);
					break;
				}
			}
			final Map<Integer, Long> expected = new TreeMap<>();
			balance.forEach((id, n) ->
			{
				if (n != 0)
				{
					expected.put(id, n);
				}
			});
			ok &= items.held().equals(expected);
		}
		check("no item is made or lost over 5,000 random steps with and without a trader, protected items never leave, caps hold", ok);
	}

	private static void check(String label, boolean condition)
	{
		checks++;
		System.out.println((condition ? "  PASS  " : "  FAIL  ") + label);
		if (!condition)
		{
			failures++;
		}
	}
}
