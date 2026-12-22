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

import java.util.List;

import org.l2jmobius.gameserver.livingpop.PlayerClanRules;
import org.l2jmobius.gameserver.livingpop.PlayerClanRules.Approach;
import org.l2jmobius.gameserver.livingpop.PlayerClanRules.Book;
import org.l2jmobius.gameserver.livingpop.PlayerClanRules.Goal;
import org.l2jmobius.gameserver.livingpop.PlayerClanRules.LootMode;

/**
 * The clan desk's rules (FPC-753 to FPC-758): the raid loot majority, the clan party role mix, goal stock and spending, and the file
 * the leaders' choices are kept in across a restart.
 */
public class PlayerClanRulesTest
{
	private static int checks;
	private static int failures;

	public static void main(String[] args)
	{
		// Raid loot: more than half of the raiders near the boss.
		check("no raiders, no claim", !PlayerClanRules.clanMajority(0, 0));
		check("half is not a majority", !PlayerClanRules.clanMajority(4, 8));
		check("five of nine is", PlayerClanRules.clanMajority(5, 9));
		check("a solo clan raider leads alone", PlayerClanRules.clanMajority(1, 1));
		check("loot mode by name, Retail when unknown", (LootMode.of("shared") == LootMode.SHARED) && (LootMode.of("warehouse") == LootMode.WAREHOUSE) && (LootMode.of("nonsense") == LootMode.RETAIL));

		// Clan party: a tank, a healer and a buffer first, then damage.
		final List<Integer> picked = PlayerClanRules.partyPick(List.of("damage", "damage", "healer", "tank", "buffer", "damage"), 4);
		check("the party takes the tank, healer and buffer first", picked.size() == 4 && picked.get(0) == 3 && picked.get(1) == 2 && picked.get(2) == 4 && picked.get(3) == 0);
		check("a party never takes more than asked", PlayerClanRules.partyPick(List.of("damage", "damage", "damage"), 2).size() == 2);
		check("roles of singers and dancers are buffers", "Buffer".equals(PlayerClanRules.roleLabel("SINGER")) && "Buffer".equals(PlayerClanRules.roleLabel("DANCER")) && "Damage".equals(PlayerClanRules.roleLabel(null)));
		check("approach by label", (Approach.of("Farm") == Approach.FARM) && (Approach.of("x") == Approach.AUTO) && Approach.AUTO.buys() && Approach.AUTO.farms() && !Approach.BUY.farms() && !Approach.FARM.buys());

		// Goals: stock, budget and spending.
		final Goal goal = new Goal(1, 1872, 500, Approach.AUTO, 0L, 10_000L, 0L, 0L, false, List.of());
		check("missing is what the stock lacks", (PlayerClanRules.missing(120, goal) == 380) && (PlayerClanRules.missing(600, goal) == 0));
		check("a budget limits what is left", (goal.left() == 10_000L) && (goal.spending(4_000L).left() == 6_000L) && (goal.spending(20_000L).left() == 0L));
		check("no budget, no cap", new Goal(1, 1872, 5, Approach.BUY, 0L, 0L, 0L, 0L, false, List.of()).left() == Long.MAX_VALUE);

		// The book: limits, unique numbers, pause and spending kept apart, and the file round trip.
		final Book book = new Book();
		for (int i = 0; i < PlayerClanRules.MAX_GOALS; i++)
		{
			check("goal " + (i + 1) + " fits", book.addGoal(7, 1864 + i, 10, Approach.FARM, 0L, 0L, 1000L, List.of(11L, 12L)) != null);
		}
		check("a sixth goal does not fit", book.addGoal(7, 1880, 10, Approach.FARM, 0L, 0L, 1000L, List.of()) == null);
		final Goal other = book.addGoal(8, 1880, 3, Approach.BUY, 500L, 0L, 1000L, List.of());
		check("goal numbers run across clans", (other != null) && (other.id() == (PlayerClanRules.MAX_GOALS + 1)));
		final Goal first = book.goals(7).get(0);
		book.putGoal(7, first.pausedAs(true));
		book.spent(7, first.id(), 2_500L);
		check("a pass's spending keeps the leader's pause", book.goals(7).get(0).paused() && (book.goals(7).get(0).spent() == 2_500L));
		book.setSettings(7, new PlayerClanRules.Settings(LootMode.SHARED, true));
		book.setLineup(42, new PlayerClanRules.Lineup(List.of(1L, 2L), List.of(List.of(3L, 4L), List.of(), List.of(5L))));
		check("an empty allied party is not kept", book.lineup(42).allied().size() == 2 && book.lineup(42).size() == 5);
		check("changes mark the book for saving", book.dirty());
		final Book read = new Book();
		read.decode(book.encode());
		check("the file keeps the settings", read.settings(7, null).equals(new PlayerClanRules.Settings(LootMode.SHARED, true)));
		check("the file keeps the goals", read.goals(7).equals(book.goals(7)) && read.goals(8).equals(book.goals(8)));
		check("the file keeps the lineup", read.lineup(42).equals(book.lineup(42)));
		check("a book just read is not dirty", !read.dirty());
		final Book damaged = new Book();
		damaged.decode(List.of("goal|7|x", "clan|9|WAREHOUSE|0", "lineup|1||"));
		check("a damaged line is skipped, the rest read", (damaged.settings(9, null) != null) && damaged.goals(7).isEmpty() && (damaged.lineup(1) != null) && (damaged.lineup(1).size() == 0));
		// The leader's tithe (FPC-777): kept in the file, a line from before it reads as the server's.
		final Book tithes = new Book();
		tithes.setSettings(3, new PlayerClanRules.Settings(LootMode.RETAIL, false, 15));
		tithes.setSettings(4, new PlayerClanRules.Settings(LootMode.RETAIL, false));
		final Book tithesRead = new Book();
		tithesRead.decode(tithes.encode());
		check("the file keeps the leader's tithe", tithesRead.settings(3, null).ownTithe() && (tithesRead.settings(3, null).tithe() == 15.0));
		check("no tithe set reads as the server's", !tithesRead.settings(4, null).ownTithe());
		final Book old = new Book();
		old.decode(List.of("clan|9|WAREHOUSE|1"));
		check("an old line has the server's tithe", !old.settings(9, null).ownTithe() && old.settings(9, null).share());
		check("percent labels", PlayerClanRules.percentLabel(4).equals("4%") && PlayerClanRules.percentLabel(2.5).equals("2.5%"));
		// FPC-812: the book is taken as saved when it is encoded, so a change made while the file is written stays dirty.
		final Book race = new Book();
		race.setSettings(5, new PlayerClanRules.Settings(LootMode.RETAIL, false));
		final List<String> written = race.encodeForSave();
		check("encoding for a save marks the book saved", !race.dirty() && !written.isEmpty());
		race.setSettings(5, new PlayerClanRules.Settings(LootMode.SHARED, true));
		check("a change made while the file is written is still to be saved", race.dirty());
		race.encodeForSave();
		race.unsaved();
		check("a failed write leaves the book to be saved again", race.dirty());
		check("a removed goal is gone", (book.removeGoal(8, other.id()) != null) && book.goals(8).isEmpty() && (book.removeGoal(8, other.id()) == null));

		System.out.println("PlayerClanRulesTest: " + (checks - failures) + "/" + checks + " checks passed");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static void check(String what, boolean ok)
	{
		checks++;
		if (!ok)
		{
			failures++;
			System.out.println("FAIL: " + what);
		}
	}
}
