/*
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
import java.util.List;
import java.util.Random;
import java.util.Set;

import org.l2jmobius.gameserver.livingpop.ColdLoop;
import org.l2jmobius.gameserver.livingpop.ColdParty;
import org.l2jmobius.gameserver.livingpop.RaidDirector;
import org.l2jmobius.gameserver.livingpop.RaidPlanner;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog;

/**
 * Clan raid targets (FPC-556) and party quest targets (FPC-560). These classes need the game classes on the class path, so this
 * runs against the compiled core (see the usage line), not in the standalone harness of run_all.sh.
 * Usage: javac --enable-preview --release 21 -cp core-classes:dist/libs/* -d out tests/core/LivingClanRaidPicksTest.java; java --enable-preview -cp out:core-classes:dist/libs/* LivingClanRaidPicksTest
 */
public class LivingClanRaidPicksTest
{
	private static int _checks;
	private static int _failures;

	private static void check(String what, boolean ok)
	{
		_checks++;
		if (!ok)
		{
			_failures++;
			System.out.println("FAIL: " + what);
		}
	}

	public static void main(String[] args)
	{
		testClanRaidPicks();
		testPartyQuestPrefer();
		System.out.println("LivingClanRaidPicksTest: " + (_checks - _failures) + "/" + _checks + " checks passed.");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}

	/** FPC-556: a clan's raid goal only takes a world boss that is up and that no other clan is after. */
	static void testClanRaidPicks()
	{
		final RaidPlanner.Params planner = new RaidPlanner.Params(6, 45, 0.8, 1.0, 1.0, 1.0, 10.0, 1800.0, 15.0);
		final RaidDirector raids = new RaidDirector(new Random(3), new RaidDirector.Config(20, 87, 5, 8, 300_000L, 300_000L, 1_800_000L, 1, planner, true, Set.of(), true, true));
		final ZoneCatalog.Point at = new ZoneCatalog.Point(0, 0, 0);
		final RaidDirector.BossInfo guardian = new RaidDirector.BossInfo(25372, "Discarded Guardian", 20, 1e5, 100, 100, 100, 100, 300, at, 3_600_000L, 0L, List.of(), 0, 0, List.of());
		final RaidDirector.BossInfo lord = new RaidDirector.BossInfo(25375, "Zombie Lord Farakelsus", 20, 1e5, 100, 100, 100, 100, 300, at, 3_600_000L, 0L, List.of(), 0, 0, List.of());
		final RaidDirector.BossInfo bifrons = new RaidDirector.BossInfo(25146, "Serpent Demon Bifrons", 21, 1e5, 100, 100, 100, 100, 300, at, 3_600_000L, 0L, List.of(), 0, 0, List.of(), RaidDirector.Kind.QUEST, 0L, List.of(), 0.0, 0);
		raids.setBosses(List.of(guardian, lord, bifrons));
		check("clan raid: a world boss nobody is after may be taken", raids.clanMayTake(25372, 1) && raids.clanMayTake(25375, 1));
		check("clan raid: never a quest boss (the director refuses it), nor a boss it does not know", !raids.clanMayTake(25146, 1) && !raids.clanMayTake(99999, 1));
		raids.requestClanRaid(new RaidDirector.ClanRaid(1, Set.of(), 25372, 0, 0L, 50.0));
		check("clan raid: a boss another clan is after is not taken, the clan's own still is", !raids.clanMayTake(25372, 2) && raids.clanMayTake(25372, 1) && raids.clanMayTake(25375, 2));
		check("clan raid: its boss goes first in the measuring line (FPC-568)", raids.clanBossIds().equals(Set.of(25372)));
		raids.cancelClanRaid(1);
		check("clan raid: free again once that clan drops it", raids.clanMayTake(25372, 2) && raids.clanBossIds().isEmpty());
	}

	/** FPC-560: a party picks the quest monsters of every member first, not only its leader's. */
	static void testPartyQuestPrefer()
	{
		final ColdLoop.Start leader = new ColdLoop.Start(22, 0, 0, 0, 0, 0, 0, 100, 100, 0, 0L, 0L, false, 0L, false, null, 1, Set.of());
		final ColdLoop.Start quester = new ColdLoop.Start(20, 0, 0, 0, 0, 0, 0, 100, 100, 0, 0L, 0L, false, 0L, false, null, 1, Set.of(20049));
		final List<ColdParty.Member> members = List.of(new ColdParty.Member(null, leader, 0, false, 0, 0L, 0L, null), new ColdParty.Member(null, quester, 31, false, 0, 0L, 0L, null));
		final ColdLoop.Start start = ColdParty.questPrefer(leader, members);
		check("party: a member's quest monsters are hunted first even when the leader is on no quest", start.prefer().equals(Set.of(20049)) && (start.level() == 22));
		check("party: with nobody on a quest the leader's start is used as it is", ColdParty.questPrefer(leader, List.of(members.get(0))) == leader);
	}
}
