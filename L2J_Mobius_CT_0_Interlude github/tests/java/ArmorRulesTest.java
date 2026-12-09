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

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.livingpop.ArmorRules;
import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.DecisionLog;
import org.l2jmobius.gameserver.livingpop.LivingGear;

/**
 * The armor and jewelry rules ({@link ArmorRules}): the no grade exchange chains and the second-hand price cap, the D grade targets (straight to the
 * target, jewelry one piece a visit, luxury only when wealthy), C grade supply only, and a living bot's visit (weapon after the D armor targets).
 */
public class ArmorRulesTest extends LivingTestFixtures
{
	// No grade chest chain: 1001 -> 1002 (500) -> 1003 (800), and 1001 -> 1003 straight (1500); the shops sell 1001 at 200 and 1002 at 1000.
	private static final int RAG = 1001;
	private static final int HIDE = 1002;
	private static final int BRONZE = 1003;
	// D grade: the target chest, a mid piece, the luxury chest, jewelry targets.
	private static final int MITHRIL = 2001;
	private static final int MID = 2002;
	private static final int LUXURY = 2005;
	private static final int NECKLACE = 3001;
	private static final int EARRING = 3002;
	private static final int RING = 3003;
	private static final int CRAFTED_C = 4001;

	private static LivingGear.Piece piece(int id, String name, LivingGear.Kind kind, int grade, int pDef, int mDef)
	{
		return new LivingGear.Piece(id, name, kind, grade, "HEAVY", false, false, false, 0, 0, pDef, mDef, 100L);
	}

	private static final LivingGear.Fit FIT = new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, false, 0);

	static
	{
		PIECES.put(RAG, piece(RAG, "Rag Shirt", LivingGear.Kind.CHEST, 0, 10, 0));
		PIECES.put(HIDE, piece(HIDE, "Hide Shirt", LivingGear.Kind.CHEST, 0, 20, 0));
		PIECES.put(BRONZE, piece(BRONZE, "Bronze Shirt", LivingGear.Kind.CHEST, 0, 35, 0));
		PIECES.put(MITHRIL, piece(MITHRIL, "Mithril Breastplate", LivingGear.Kind.CHEST, 1, 80, 0));
		PIECES.put(MID, piece(MID, "Reinforced Leather", LivingGear.Kind.CHEST, 1, 60, 0));
		PIECES.put(LUXURY, piece(LUXURY, "Brigandine Tunic", LivingGear.Kind.CHEST, 1, 95, 0));
		PIECES.put(NECKLACE, piece(NECKLACE, "Elven Necklace", LivingGear.Kind.NECK, 1, 0, 45));
		PIECES.put(EARRING, piece(EARRING, "Elven Earring", LivingGear.Kind.EAR, 1, 0, 30));
		PIECES.put(RING, piece(RING, "Elven Ring", LivingGear.Kind.RING, 1, 0, 20));
		PIECES.put(CRAFTED_C, piece(CRAFTED_C, "Full Plate Armor", LivingGear.Kind.CHEST, 2, 120, 0));
	}

	private static ArmorRules.Graph graph()
	{
		return new ArmorRules.Graph(List.of(new ArmorRules.Exchange(RAG, HIDE, 500L), new ArmorRules.Exchange(HIDE, BRONZE, 800L), new ArmorRules.Exchange(RAG, BRONZE, 1500L)), id -> (id == RAG) ? 200L : (id == HIDE) ? 1000L : 0L);
	}

	private static ArmorRules.Targets targets()
	{
		return ArmorRules.Targets.parse(List.of( //
			"# kind type slot itemId", //
			"VALUE\tHEAVY\tchest\t" + MITHRIL, //
			"LUXURY\tHEAVY\tchest\t" + LUXURY, //
			"JEWEL\tNONE\tneck\t" + NECKLACE, //
			"JEWEL\tNONE\tear\t" + EARRING, //
			"JEWEL\tNONE\tring\t" + RING));
	}

	private static Map<LivingGear.Slot, Integer> gear(int chest)
	{
		final Map<LivingGear.Slot, Integer> gear = new EnumMap<>(LivingGear.Slot.class);
		if (chest > 0)
		{
			gear.put(LivingGear.Slot.CHEST, chest);
		}
		return gear;
	}

	private static LivingGear.Offer offer(int id, long price, boolean shop)
	{
		return new LivingGear.Offer(PIECES.get(id), price, shop);
	}

	private static int indexOf(List<DecisionLog.Event> log, String prefix)
	{
		for (int i = 0; i < log.size(); i++)
		{
			if (log.get(i).text().startsWith(prefix))
			{
				return i;
			}
		}
		return -1;
	}

	private static long spent(ArmorRules.Plan plan)
	{
		return plan.steps().stream().mapToLong(step -> step.change().price()).sum();
	}

	public static void main(String[] args) throws Exception
	{
		testGraph();
		testNoGrade();
		testD();
		testSupply();
		testVisit();
		System.out.println("ArmorRulesTest: " + (_checks - _failures) + "/" + _checks + " checks passed.");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}

	private static void testGraph()
	{
		final ArmorRules.Graph graph = graph();
		check("a piece costs its shop price, or the cheaper route through the exchange", (graph.cost(RAG) == 200L) && (graph.cost(HIDE) == 700L) && (graph.cost(BRONZE) == 1500L));
		check("the cheapest path goes through the middle piece", graph.path(RAG, BRONZE).equals(List.of(RAG, HIDE, BRONZE)) && (graph.pathCost(RAG, BRONZE) == 1300L));
		check("a second-hand no grade price is held to the exchange route's cost", (graph.cap(BRONZE, 5000L) == 1500L) && (graph.cap(HIDE, 90L) == 90L));
		check("a piece in no chain keeps its second-hand price", graph.cap(MITHRIL, 90_000L) == 90_000L);
	}

	private static void testNoGrade()
	{
		final ArmorRules.Graph graph = graph();
		final Map<LivingGear.Slot, Integer> one = gear(RAG);
		final ArmorRules.Plan step = ArmorRules.ng(graph, one, FIT, 600L, List.of(), o -> true, GEAR_ITEMS, Set.of());
		check("with 600 it exchanges its worn piece one step up for the exchange's adena", (step.steps().size() == 1) && step.steps().get(0).exchange() && (step.steps().get(0).change().price() == 500L) && (one.get(LivingGear.Slot.CHEST) == HIDE));
		check("the exchange gives the old piece up: it is the change's removed piece", step.steps().get(0).change().removed().equals(List.of(RAG)));
		final Map<LivingGear.Slot, Integer> two = gear(RAG);
		final ArmorRules.Plan far = ArmorRules.ng(graph, two, FIT, 1400L, List.of(), o -> true, GEAR_ITEMS, Set.of());
		check("with 1,400 it climbs the chain in one visit, two exchanges", (far.steps().size() == 2) && (two.get(LivingGear.Slot.CHEST) == BRONZE) && (spent(far) == 1300L));
		final Map<LivingGear.Slot, Integer> cheap = gear(RAG);
		final List<LivingGear.Offer> secondHand = List.of(offer(HIDE, 300L, false), offer(HIDE, 600L, true));
		final ArmorRules.Plan used = ArmorRules.ng(graph, cheap, FIT, 1400L, secondHand, o -> o.price() == 600L, GEAR_ITEMS, Set.of());
		check("a second-hand middle piece under the exchange's cost is bought, then exchanged up", (used.steps().size() == 2) && !used.steps().get(0).exchange() && (used.steps().get(0).change().price() == 300L) && used.steps().get(1).exchange() && (cheap.get(LivingGear.Slot.CHEST) == BRONZE) && (spent(used) == 1100L));
		final Map<LivingGear.Slot, Integer> shopOnly = gear(RAG);
		final ArmorRules.Plan retail = ArmorRules.ng(graph, shopOnly, FIT, 500L, List.of(offer(HIDE, 600L, true)), o -> true, GEAR_ITEMS, Set.of());
		check("an NPC shop's middle piece is not bought when its worn piece can be exchanged up", (retail.steps().size() == 1) && retail.steps().get(0).exchange() && (spent(retail) == 500L));
		final Map<LivingGear.Slot, Integer> bare = gear(0);
		final ArmorRules.Plan start = ArmorRules.ng(graph, bare, FIT, 1600L, List.of(offer(RAG, 200L, true)), o -> true, GEAR_ITEMS, Set.of());
		check("with no lower piece to trade in it buys the first piece at the NPC shop and exchanges up", (start.steps().size() == 3) && !start.steps().get(0).exchange() && (bare.get(LivingGear.Slot.CHEST) == BRONZE) && (spent(start) == 1500L));
	}

	private static void testD()
	{
		final ArmorRules.Targets targets = targets();
		final List<LivingGear.Offer> shop = List.of(offer(MITHRIL, 8000L, true), offer(MID, 3000L, true), offer(LUXURY, 40_000L, true), offer(NECKLACE, 5000L, true), offer(EARRING, 2000L, true), offer(RING, 1000L, true));
		final Map<LivingGear.Slot, Integer> poor = gear(BRONZE);
		final ArmorRules.Plan none = ArmorRules.d(targets, poor, FIT, 7000L, 0L, shop, GEAR_ITEMS, Set.of());
		check("with too little for the target it buys no piece on the way", none.steps().isEmpty() && (poor.get(LivingGear.Slot.CHEST) == BRONZE) && !none.armorDone());
		final Map<LivingGear.Slot, Integer> rich = gear(BRONZE);
		final ArmorRules.Plan straight = ArmorRules.d(targets, rich, FIT, 8000L, 0L, shop, GEAR_ITEMS, Set.of());
		check("it buys the target straight, not the cheaper middle piece", (straight.steps().size() == 1) && (rich.get(LivingGear.Slot.CHEST) == MITHRIL) && straight.armorDone());
		final Map<LivingGear.Slot, Integer> jewels = gear(BRONZE);
		final ArmorRules.Plan visit = ArmorRules.d(targets, jewels, FIT, 100_000L, 100_000L, shop, GEAR_ITEMS, Set.of());
		final long pieces = jewels.keySet().stream().filter(slot -> (slot != LivingGear.Slot.CHEST)).count();
		check("jewelry comes after the armor target, one piece a visit, the most M.Def for each adena first", (visit.steps().size() == 2) && (jewels.get(LivingGear.Slot.CHEST) == MITHRIL) && (pieces == 1) && (jewels.get(LivingGear.Slot.RING1) != null) && (jewels.get(LivingGear.Slot.RING1) == RING));
		final Map<LivingGear.Slot, Integer> first = gear(BRONZE);
		final ArmorRules.Plan armorFirst = ArmorRules.d(targets, first, FIT, 8000L, 0L, shop, GEAR_ITEMS, Set.of());
		check("no jewelry while the armor target is still to buy", first.keySet().stream().noneMatch(slot -> slot.kind() == LivingGear.Kind.RING) && armorFirst.steps().size() == 1);
		final Map<LivingGear.Slot, Integer> modest = gear(MITHRIL);
		final ArmorRules.Plan notWealthy = ArmorRules.d(targets, modest, FIT, 45_000L, 10_000L, List.of(offer(LUXURY, 40_000L, true)), GEAR_ITEMS, Set.of());
		check("a luxury piece is not bought when the money left would not cover the floor after it", notWealthy.steps().isEmpty() && (modest.get(LivingGear.Slot.CHEST) == MITHRIL));
		final Map<LivingGear.Slot, Integer> wealthy = gear(MITHRIL);
		final ArmorRules.Plan luxury = ArmorRules.d(targets, wealthy, FIT, 50_000L, 10_000L, List.of(offer(LUXURY, 40_000L, true)), GEAR_ITEMS, Set.of());
		check("a wealthy bot buys the luxury piece, one at a time", (luxury.steps().size() == 1) && (wealthy.get(LivingGear.Slot.CHEST) == LUXURY));
		final Map<LivingGear.Slot, Integer> worn = gear(CRAFTED_C);
		check("a C grade piece it wears counts as the target", ArmorRules.armorDone(targets, worn, FIT, GEAR_ITEMS));
	}

	private static void testSupply()
	{
		final List<LivingGear.Offer> offers = List.of(offer(CRAFTED_C, 30_000L, true), offer(CRAFTED_C, 25_000L, false));
		final Map<LivingGear.Slot, Integer> gear = gear(MITHRIL);
		final ArmorRules.Plan plan = ArmorRules.supply(gear, FIT, 45, 100_000L, offers, o -> o.shop(), GEAR_ITEMS, Set.of());
		check("from C grade on an NPC shop's armor is never bought, a second-hand or crafted one is", (plan.steps().size() == 1) && (plan.steps().get(0).change().price() == 25_000L) && (gear.get(LivingGear.Slot.CHEST) == CRAFTED_C));
		final Map<LivingGear.Slot, Integer> shopOnly = gear(MITHRIL);
		check("with only the shop's armor on sale it buys none", ArmorRules.supply(shopOnly, FIT, 45, 100_000L, List.of(offer(CRAFTED_C, 30_000L, true)), o -> o.shop(), GEAR_ITEMS, Set.of()).steps().isEmpty());
		final Map<LivingGear.Slot, Integer> shortOf = gear(MITHRIL);
		check("it only buys what its budget (above the weapon reserve) covers", ArmorRules.supply(shortOf, FIT, 45, 20_000L, offers, o -> o.shop(), GEAR_ITEMS, Set.of()).steps().isEmpty());
	}

	/** The fixture shop with the D targets and the exchange chain, selling these pieces besides its usual ones. */
	private static ColdLife.Context visitContext(List<LivingGear.Offer> extra) throws Exception
	{
		final ArmorRules.Targets table = targets();
		final ColdLife.Context plain = gearContext(Set.of(), extra);
		final ColdLife.GearShop base = plain.gear();
		final ColdLife.GearShop shop = (ColdLife.GearShop) java.lang.reflect.Proxy.newProxyInstance(ColdLife.GearShop.class.getClassLoader(), new Class<?>[] { ColdLife.GearShop.class }, (proxy, method, args) -> method.getName().equals("armorTargets") ? table : method.getName().equals("exchangeGraph") ? graph() : method.invoke(base, args));
		return new ColdLife.Context(plain.catalog(), plain.supply(), plain.travel(), plain.priceBook(), plain.occupancy(), plain.random(), null, level -> 0L, null, null, shop);
	}

	/** A living bot's town visit: the D weapon comes after the armor targets, and a D grade bot saves for none in the last levels before C. */
	private static void testVisit() throws Exception
	{
		final ArmorRules.Targets table = targets();
		final ColdLife.Context context = visitContext(List.of(offer(MITHRIL, 5000L, true), offer(13, 25_000L, true)));
		final ColdBot walker = bot(12, "Near Woods", 5_000L, 10L, 2L, 5000);
		walker.setGear("weapon:11,chest:" + RAG);
		final List<DecisionLog.Event> walkerLog = new ArrayList<>();
		ColdLife.advance(walker, 0L, 0L, context, walkerLog);
		LivingTravelTest.runUntil(walker, 0L, context, walkerLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a no grade bot exchanges its worn piece up at the merchant: the old piece is given up, not sold", walker.getGear().contains("chest:" + BRONZE) && walkerLog.stream().anyMatch(e -> e.text().startsWith("Exchanged its Rag Shirt for Hide Shirt")) && walkerLog.stream().noneMatch(e -> e.text().startsWith("Sold its old Rag Shirt")));

		final ColdBot armored = bot(35, "Near Woods", 35_000L, 10L, 2L, 5000);
		armored.setGear("weapon:11,chest:" + BRONZE);
		final List<DecisionLog.Event> armoredLog = new ArrayList<>();
		ColdLife.advance(armored, 0L, 0L, context, armoredLog);
		LivingTravelTest.runUntil(armored, 0L, context, armoredLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a D grade bot with money for the weapon alone but not for both buys its armor target and keeps its weapon", armored.getGear().contains("chest:" + MITHRIL) && armored.getGear().contains("weapon:11"));

		final ColdBot bothWanted = bot(35, "Near Woods", 40_000L, 10L, 2L, 5000);
		bothWanted.setGear("weapon:11,chest:" + BRONZE);
		final List<DecisionLog.Event> bothLog = new ArrayList<>();
		ColdLife.advance(bothWanted, 0L, 0L, context, bothLog);
		LivingTravelTest.runUntil(bothWanted, 0L, context, bothLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("with enough for both it buys the armor target first and then the stronger D weapon", bothWanted.getGear().contains("chest:" + MITHRIL) && bothWanted.getGear().contains("weapon:13") && (indexOf(bothLog, "Bought Mithril") < indexOf(bothLog, "Bought Sword of D")));

		final ColdBot done = bot(35, "Near Woods", 40_000L, 10L, 2L, 5000);
		done.setGear("weapon:11,chest:" + MITHRIL);
		final List<DecisionLog.Event> doneLog = new ArrayList<>();
		ColdLife.advance(done, 0L, 0L, context, doneLog);
		LivingTravelTest.runUntil(done, 0L, context, doneLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("once its armor is at the targets the weapon is bought", done.getGear().contains("weapon:13"));

		final ColdBot saver = bot(35, "Near Woods", 8_000L, 10L, 2L, 5000);
		saver.setGear("weapon:11,chest:" + MITHRIL);
		final List<DecisionLog.Event> saverLog = new ArrayList<>();
		ColdLife.advance(saver, 0L, 0L, context, saverLog);
		check("a D grade bot with its armor done saves for the stronger weapon", saverLog.stream().anyMatch(e -> e.text().contains("Wants a better weapon: Sword of D")));
		final ColdBot late = bot(38, "Near Woods", 8_000L, 10L, 2L, 5000);
		late.setGear("weapon:11,chest:" + MITHRIL);
		final List<DecisionLog.Event> lateLog = new ArrayList<>();
		ColdLife.advance(late, 0L, 0L, context, lateLog);
		check("it saves for no D weapon within 3 levels of C grade", lateLog.stream().noneMatch(e -> e.text().contains("Wants a better weapon")));
		final ColdBot unarmed = bot(35, "Near Woods", 40_000L, 10L, 2L, 5000);
		unarmed.setGear("chest:" + BRONZE);
		final List<DecisionLog.Event> unarmedLog = new ArrayList<>();
		ColdLife.advance(unarmed, 0L, 0L, context, unarmedLog);
		LivingTravelTest.runUntil(unarmed, 0L, context, unarmedLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a bot with no weapon at all buys one before its armor", (indexOf(unarmedLog, "Bought Sword of D") >= 0) && ((indexOf(unarmedLog, "Bought Mithril") < 0) || (indexOf(unarmedLog, "Bought Mithril") > indexOf(unarmedLog, "Bought Sword of D"))));

		final ColdLife.Context jewelers = visitContext(List.of(offer(MITHRIL, 5000L, true), offer(NECKLACE, 5000L, true), offer(EARRING, 2000L, true), offer(RING, 1000L, true)));
		final ColdBot adorned = bot(35, "Near Woods", 200_000L, 10L, 2L, 5000);
		adorned.setGear("weapon:13,chest:" + BRONZE); // the chest target takes it to town; once it is bought the jewelry follows
		final List<DecisionLog.Event> adornedLog = new ArrayList<>();
		ColdLife.advance(adorned, 0L, 0L, jewelers, adornedLog);
		LivingTravelTest.runUntil(adorned, 0L, jewelers, adornedLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		final long worn = java.util.Arrays.stream(adorned.getGear().split(",")).filter(pair -> pair.startsWith("neck:") || pair.startsWith("ear") || pair.startsWith("ring")).count();
		check("a D grade bot buys its armor target and then one piece of jewelry a town visit", adorned.getGear().contains("chest:" + MITHRIL) && (worn == 1L) && adornedLog.stream().filter(e -> e.text().startsWith("Bought Elven")).count() == 1L);
	}
}
