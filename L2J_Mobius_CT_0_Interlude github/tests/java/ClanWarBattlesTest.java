import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.l2jmobius.gameserver.livingpop.ClanWarBattles;

/** The pure rules of a cold clan war battle between two parties: who fights, who wins, who falls. */
public class ClanWarBattlesTest
{
	private static int checks;

	private static void check(boolean condition, String message)
	{
		checks++;
		if (!condition)
		{
			throw new AssertionError(message);
		}
	}

	private static ClanWarBattles.Fighter f(long id, int clan, long party, String ground, boolean hot, boolean ready)
	{
		return new ClanWarBattles.Fighter(id, clan, party, ground, hot, ready);
	}

	public static void main(String[] args)
	{
		final List<ClanWarBattles.Fighter> all = List.of( //
			f(1, 10, 100, "gludio", false, true), f(2, 10, 100, "gludio", false, true), f(3, 99, 100, "gludio", false, true), // party 100: a third clan's member stays out
			f(4, 10, 101, "gludio", false, true), f(5, 10, 101, "gludio", true, true), // party 101 has a hot member: skipped whole
			f(6, 10, 102, "gludio", false, false), f(7, 10, 102, "gludio", false, true), // 6 is not ready (not hunting): only 7
			f(8, 10, 103, "dion", false, true), // another ground
			f(9, 10, 0, "gludio", false, true)); // solo: the solo skirmish's, not a party's
		final Set<Long> hot = ClanWarBattles.hotParties(all);
		check(hot.equals(Set.of(101L)), "only party 101 is hot");
		final Map<String, Map<Long, List<Long>>> sides = ClanWarBattles.sides(all, hot, 10);
		check(sides.get("gludio").get(100L).equals(List.of(1L, 2L)), "clan 10's members of party 100, not clan 99's");
		check(!sides.get("gludio").containsKey(101L), "a hot party is skipped whole, even its ready members");
		check(sides.get("gludio").get(102L).equals(List.of(7L)), "a member not ready stays out");
		check(sides.get("dion").get(103L).equals(List.of(8L)), "grounds are kept apart");
		check(!sides.get("gludio").containsKey(0L), "solo members are not a party");
		check(ClanWarBattles.sides(all, hot, 0).isEmpty(), "no clan, no side");

		// Winner roll: the stronger wins more often; a time out goes to the heavier hitter.
		check(ClanWarBattles.firstWins(3.0, 1.0, 0, 0, 0.74) && !ClanWarBattles.firstWins(3.0, 1.0, 0, 0, 0.76), "wins by its share of the strengths");
		check(!ClanWarBattles.firstWins(0.0, 2.0, 0, 0, 0.0), "no strength never beats a side with some");
		check(ClanWarBattles.firstWins(0.0, 0.0, 9.0, 5.0, 0.99) && !ClanWarBattles.firstWins(0.0, 0.0, 5.0, 9.0, 0.0), "time out: the heavier hitter");

		// Deaths come from the result: not the whole losing party, not nobody.
		check(ClanWarBattles.winnerFall(1.0, false) == 0.0 && ClanWarBattles.winnerFall(0.25, false) == 0.75, "winner falls by what the fight cost it");
		check(ClanWarBattles.winnerFall(5.0, false) == 0.0 && ClanWarBattles.winnerFall(-1.0, false) == 1.0, "ratio clamped");
		check(ClanWarBattles.winnerFall(1.0, true) == ClanWarBattles.TIMEOUT_FALL, "time out: half fall");
		check(ClanWarBattles.loserFall(3.0, 1.0) == 0.75 && ClanWarBattles.loserFall(1.0, 1.0) == 0.5, "a rout costs the loser more than a narrow win");
		check(ClanWarBattles.loserFall(0.0, 0.0) == ClanWarBattles.TIMEOUT_FALL, "time out: half fall");
		final List<Long> ids = List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L);
		check(ClanWarBattles.fallen(ids, 0.0, new Random(1)).isEmpty(), "chance 0: none fall");
		check(ClanWarBattles.fallen(ids, 1.0, new Random(1)).size() == 10, "chance 1: all fall");
		final int middle = ClanWarBattles.fallen(ids, 0.5, new Random(7)).size();
		check((middle > 0) && (middle < 10), "chance 0.5 with this seed: some, not all");

		// A battle waiting for its parties' numbers: kept while both parties qualify, dropped after a few passes or when they no longer do.
		final ClanWarBattles.Pending pending = new ClanWarBattles.Pending();
		final ClanWarBattles.Pair pair = new ClanWarBattles.Pair(10, 20, "gludio", 100, 200);
		check(pending.next(10, 20, p -> true) == null, "nothing waits at first");
		check(pending.waited(pair) && (pending.size() == 1), "the pair waits");
		check(pair.equals(pending.next(10, 20, p -> true)), "it is still there on the next pass while both qualify");
		check(pending.next(10, 20, p -> false) == null && (pending.size() == 0), "no longer qualifying: dropped");
		for (int i = 1; i <= ClanWarBattles.MAX_WAIT_PASSES; i++)
		{
			check(pending.waited(pair), "waits pass " + i);
		}
		check(!pending.waited(pair) && (pending.size() == 0), "dropped after the most passes");
		check(pending.waited(pair), "it may wait afresh after a drop");
		pending.done(10, 20);
		check(pending.size() == 0, "fought: forgotten");
		pending.waited(pair);
		pending.keepOnly(Set.of(ClanWarBattles.Pending.keyOf(11, 21)));
		check(pending.size() == 0, "a clan pair not looked at this pass loses its waiting battle");
		pending.waited(pair);
		pending.waited(new ClanWarBattles.Pair(10, 20, "gludio", 101, 200));
		check(pending.size() == 1 && new ClanWarBattles.Pair(10, 20, "gludio", 101, 200).equals(pending.next(10, 20, p -> true)), "a different pair of the same clans replaces the waiting one");

		System.out.println("ClanWarBattlesTest: " + checks + " checks passed");
	}
}
