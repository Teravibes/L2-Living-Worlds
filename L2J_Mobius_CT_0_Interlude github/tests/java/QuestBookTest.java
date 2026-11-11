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

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.l2jmobius.gameserver.livingpop.QuestBook;

/**
 * The quests living bots take ({@link QuestBook}): the shipped quest files load and every quest has a town, the saved
 * text survives a restart, kills move steps along in order, a hand-in pays as the script does (class rewards, newbie
 * shots under the script's limit, rated rewards), and the quests offered fit the bot. Pure classes only.
 */
public class QuestBookTest
{
	private static final Path DATA = Path.of("dist/game/modules/living-population/data");
	private static final int ADENA = 57;

	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args) throws Exception
	{
		final QuestBook book = QuestBook.load(DATA.resolve("quests.xml"), DATA.resolve("quest_places.xml"));
		testFiles(book);
		testSaving(book);
		testProgress(book);
		testHandIn(book);
		testOffered(book);
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static void testFiles(QuestBook book) throws Exception
	{
		check("the shipped quests load", (book != null) && (book.quests().size() >= 39));
		boolean towns = true;
		for (QuestBook.Quest quest : book.quests().values())
		{
			towns &= book.town(quest.id()) != null;
		}
		check("every quest is given in a town", towns);
		check("Sword of Solidarity is given in Talking Island Village", "Talking Island Village".equals(book.town(101)));
		check("Sword of Solidarity is for humans only", book.quest(101).allows("Human") && !book.quest(101).allows("Elf"));
		check("Orc Hunting pays per item", book.quest(260).paidPerItem() && book.quest(260).repeat());
		final java.util.regex.Matcher huntZone = java.util.regex.Pattern.compile("<hunt zone=\"([^\"]+)\"").matcher(java.nio.file.Files.readString(DATA.resolve("quest_places.xml"))); // the zone names are the generator's: take the first one
		check("quest monsters are added to zones", huntZone.find() && !book.hunts(huntZone.group(1).replace("&apos;", "'")).isEmpty());
		check("Miss Queen's two coupons load", (book.coupons().size() == 2) && (book.coupons().get(0).weapons().size() == 6) && (book.coupons().get(1).weapons().size() == 10));
		check("the trainee coupon is for the first class, the traveler one after the change", book.coupons().get(0).gives(0, 6) && !book.coupons().get(0).gives(1, 20) && book.coupons().get(1).gives(1, 20) && !book.coupons().get(1).gives(1, 26));
		check("a coupon weapon is known by its list", (book.couponOf(7826) == book.coupons().get(1)) && (book.couponOf(738) == null));
	}

	private static void testSaving(QuestBook book)
	{
		final QuestBook.State state = new QuestBook.State();
		check("a new state saves as null", state.encode() == null);
		state.take(book.quest(101));
		state.progress(101)[0] = 1;
		state.take(book.quest(313));
		state.finish(book.quest(313), true, false);
		state.take(book.quest(260));
		state.progress(260)[1] = 4;
		state.finish(book.quest(101), false, true);
		final String saved = state.encode();
		check("saves the quests under way, the ones done and the newbie payouts", "a=260:0.4|d=|n=1".equals(saved));
		final QuestBook.State again = QuestBook.State.decode(saved, book);
		check("a restart gives the same state", saved.equals(again.encode()));
		check("a quest done once is remembered", QuestBook.State.decode("a=|d=102|n=0", book).done(102));
		check("a quest gone from the book is dropped", QuestBook.State.decode("a=99999:3,313:2|d=|n=0", book).encode().equals("a=313:2|d=|n=0"));
		check("counts are sized to the quest", QuestBook.State.decode("a=313:2.7.9|d=|n=0", book).progress(313).length == 1);
		check("damaged text loads what it can", QuestBook.State.decode("a=x:1,313:4|n=y", book).progress(313)[0] == 4);
		check("no text is an empty state", QuestBook.State.decode(null, book).isEmpty());
		final QuestBook.State coupons = new QuestBook.State();
		coupons.takeCoupon(2);
		check("a coupon saves on its own", "a=|d=|n=0|c=2".equals(coupons.encode()) && QuestBook.State.decode(coupons.encode(), book).hadCoupon(2) && !QuestBook.State.decode(coupons.encode(), book).hadCoupon(1));
	}

	private static void testProgress(QuestBook book)
	{
		final QuestBook.Quest spores = book.quest(313); // 10 spores from 20509 at 40%
		final int[] progress = new int[1];
		final Map<Integer, Double> none = Map.of(20000, 100.0);
		check("other monsters give nothing", (QuestBook.progress(spores, progress, none, new Random(1)) == 0) && (progress[0] == 0));
		QuestBook.progress(spores, progress, Map.of(20509, 1000.0), new Random(1));
		check("a step never goes past its count", progress[0] == 10);
		check("a full quest is ready", QuestBook.ready(spores, progress));
		int total = 0;
		final Random random = new Random(7);
		for (int i = 0; i < 2000; i++)
		{
			final int[] each = new int[1];
			QuestBook.progress(spores, each, Map.of(20509, 10.0), random);
			total += each[0];
		}
		check("ten kills at 40% give about four spores", Math.abs((total / 2000.0) - 4.0) < 0.25);
		final QuestBook.Quest orcs = book.quest(260);
		final int[] both = new int[2];
		QuestBook.progress(orcs, both, Map.of(20468, 20.0, 20471, 20.0), new Random(3));
		check("a quest paid per item fills every step at once", (both[0] > 0) && (both[1] > 0));
		check("it is ready at its hand-in size", QuestBook.ready(orcs, new int[] { 6, 4 }) && !QuestBook.ready(orcs, new int[] { 6, 3 }));
	}

	private static void testHandIn(QuestBook book)
	{
		final QuestBook.Quest sword = book.quest(101);
		final QuestBook.HandIn fighter = book.handIn(sword, new int[] { 2 }, false, 0, new Random(1));
		check("a fighter gets the sword and the fighter shots", (fighter.items().get(738) == 1L) && (fighter.items().get(5789) == 7000L) && !fighter.items().containsKey(5790) && fighter.newbiePaid());
		final QuestBook.HandIn mystic = book.handIn(sword, new int[] { 2 }, true, 0, new Random(1));
		check("a mystic gets the mystic shots", (mystic.items().get(5790) == 3000L) && !mystic.items().containsKey(5789));
		final QuestBook.HandIn second = book.handIn(sword, new int[] { 2 }, false, 1, new Random(1));
		check("a weapon quest pays the shots while under two payouts", second.items().containsKey(5789));
		final QuestBook.HandIn third = book.handIn(sword, new int[] { 2 }, false, 2, new Random(1));
		check("and not after", !third.items().containsKey(5789) && !third.newbiePaid() && third.items().containsKey(738));
		final QuestBook.HandIn village = book.handIn(book.quest(260), new int[] { 6, 4 }, false, 1, new Random(1));
		check("a village quest pays the shots only before the first payout", !village.items().containsKey(5789));
		check("orc hunting pays per item and the bonus", village.items().get(ADENA) == ((6L * 12L) + (4L * 30L) + 1000L));
		final QuestBook doubled = book.withRates(new QuestBook.Rates()
		{
			@Override
			public long rate(int itemId, long count)
			{
				return count * 2L;
			}

			@Override
			public long exp(long exp)
			{
				return exp * 2L;
			}

			@Override
			public long sp(long sp)
			{
				return sp * 2L;
			}
		});
		check("rated rewards follow the rates", doubled.handIn(book.quest(313), new int[] { 10 }, false, 5, new Random(1)).items().get(ADENA) == 7000L);
		check("unrated rewards do not", doubled.handIn(sword, new int[] { 2 }, false, 5, new Random(1)).items().get(738) == 1L);
	}

	private static void testOffered(QuestBook book)
	{
		final QuestBook.State state = new QuestBook.State();
		final List<QuestBook.Quest> human = book.offered("Talking Island Village", 10, "Human", state, q -> true, item -> item == 738);
		check("a human of level 10 is offered quests on Talking Island", !human.isEmpty());
		check("the weapon quest comes first", human.get(0).id() == 101);
		check("an elf is not offered human quests", book.offered("Talking Island Village", 10, "Elf", state, q -> true, item -> false).stream().noneMatch(q -> q.id() == 101));
		check("a quest it cannot hunt for is not offered", book.offered("Talking Island Village", 10, "Human", state, q -> q.id() != 101, item -> false).stream().noneMatch(q -> q.id() == 101));
		check("a level 30 bot is offered no starter quests", book.offered("Talking Island Village", 30, "Human", state, q -> true, item -> false).isEmpty());
		state.take(book.quest(101));
		state.finish(book.quest(101), true, false);
		check("a quest done once is not offered again", book.offered("Talking Island Village", 10, "Human", state, q -> true, item -> false).stream().noneMatch(q -> q.id() == 101));
		final Map<Integer, Boolean> seen = new HashMap<>();
		for (QuestBook.Quest quest : book.offered("Talking Island Village", 10, "Human", state, q -> true, item -> false))
		{
			seen.put(quest.id(), true);
		}
		check("a quest is offered once", seen.size() == book.offered("Talking Island Village", 10, "Human", state, q -> true, item -> false).size());
	}

	private static void check(String name, boolean ok)
	{
		checks++;
		if (!ok)
		{
			failures++;
			System.out.println("FAIL " + name);
		}
	}
}
