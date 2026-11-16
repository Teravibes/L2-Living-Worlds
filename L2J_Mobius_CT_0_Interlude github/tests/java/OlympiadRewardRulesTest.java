import java.util.HashMap;
import java.util.Map;

import org.l2jmobius.gameserver.model.olympiad.OlympiadRewardRules;

/**
 * Olympiad Gate Pass reward rules (FPC-399, FPC-404): reward size, and failure injection on the reward write with a
 * simulated restart. The fake store behaves like the real transaction: it either adds the reward and clears the saved
 * points together, or changes nothing.
 */
public class OlympiadRewardRulesTest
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

	/** The database side: saved period points and unclaimed rewards. */
	private static final class FakeDb implements OlympiadRewardRules.RewardStore
	{
		final Map<Integer, Integer> savedPoints = new HashMap<>();
		final Map<Integer, Integer> unclaimed = new HashMap<>();
		boolean fail;
		boolean throwInstead;

		@Override
		public boolean transfer(int charId, int points)
		{
			if (fail)
			{
				if (throwInstead)
				{
					throw new IllegalStateException("insert failed");
				}
				return false; // rolled back: nothing changed
			}
			unclaimed.put(charId, OlympiadRewardRules.addToUnclaimed(unclaimed.getOrDefault(charId, 0), points));
			savedPoints.put(charId, 0);
			return true;
		}
	}

	/** One validation start or restart pass over the nobles, as Olympiad.storeNoblessePasses does it. */
	private static void runPass(FakeDb db, Map<Integer, Integer> memoryPoints, int heroId, int heroBonus)
	{
		for (Map.Entry<Integer, Integer> entry : memoryPoints.entrySet())
		{
			final int id = entry.getKey();
			final int reward = OlympiadRewardRules.rewardPoints(true, entry.getValue(), id == heroId, heroBonus);
			OlympiadRewardRules.settle(id, reward, db, charId -> memoryPoints.put(charId, 0));
		}
	}

	/** A restart reloads the in-memory points from the saved ones. */
	private static Map<Integer, Integer> restart(FakeDb db)
	{
		return new HashMap<>(db.savedPoints);
	}

	public static void main(String[] args)
	{
		// Reward size.
		check(OlympiadRewardRules.rewardPoints(true, 60, false, 100) == 60, "a ranked noble gets their own points");
		check(OlympiadRewardRules.rewardPoints(true, 50, true, 100) == 0, "50 points or fewer settle nothing, not even the hero bonus");
		check(OlympiadRewardRules.rewardPoints(true, 60, true, 100) == 160, "a new hero gets the hero bonus on top");
		check(OlympiadRewardRules.rewardPoints(false, 60, true, 100) == 0, "an unranked noble gets nothing");
		check(OlympiadRewardRules.rewardPoints(true, 0, true, 100) == 0, "no points left means already paid: no second hero bonus");
		check(OlympiadRewardRules.rewardPoints(true, -5, false, 100) == 0, "negative points pay nothing");
		check(OlympiadRewardRules.rewardPoints(true, Integer.MAX_VALUE, true, 100) == Integer.MAX_VALUE, "reward is capped at the int limit");
		check(OlympiadRewardRules.addToUnclaimed(Integer.MAX_VALUE, 10) == Integer.MAX_VALUE, "unclaimed total is capped");
		check(OlympiadRewardRules.parseStored(" 42 ") == 42, "stored value parses");
		check(OlympiadRewardRules.parseStored("x") == 0, "a broken stored value reads as 0");
		check(OlympiadRewardRules.parseStored(null) == 0, "a missing stored value reads as 0");
		check(OlympiadRewardRules.parseStored("-3") == 0, "a negative stored value reads as 0");

		// Failure injection: the reward write fails at validation start.
		final int noble = 1;
		final int hero = 2;
		FakeDb db = new FakeDb();
		db.savedPoints.put(noble, 60);
		db.savedPoints.put(hero, 60);
		db.unclaimed.put(noble, 30); // left over from an earlier period
		Map<Integer, Integer> memory = restart(db);
		db.fail = true;
		runPass(db, memory, hero, 100);
		check(memory.get(noble) == 60, "a failed write keeps the noble's points in memory");
		check(memory.get(hero) == 60, "a failed write keeps the hero's points in memory");
		check(db.savedPoints.get(noble) == 60, "a failed write keeps the saved points");
		check(db.unclaimed.get(noble) == 30, "a failed write keeps the earlier unclaimed reward");
		check(!db.unclaimed.containsKey(hero), "a failed write stores nothing");

		// A store that throws is treated the same as a rollback.
		db.throwInstead = true;
		runPass(db, memory, hero, 100);
		check(memory.get(noble) == 60, "a throwing store keeps the points");
		check(db.unclaimed.get(noble) == 30, "a throwing store keeps the earlier reward");

		// The server restarts during validation with the database working again: the reward is retried.
		db.fail = false;
		db.throwInstead = false;
		memory = restart(db);
		runPass(db, memory, hero, 100);
		check(db.unclaimed.get(noble) == 90, "retry adds the reward to the earlier unclaimed one: " + db.unclaimed.get(noble));
		check(db.unclaimed.get(hero) == 160, "retry pays the hero their points plus the bonus: " + db.unclaimed.get(hero));
		check((memory.get(noble) == 0) && (memory.get(hero) == 0), "points are cleared in memory after the commit");
		check((db.savedPoints.get(noble) == 0) && (db.savedPoints.get(hero) == 0), "points are cleared in the database with the reward");

		// Another restart during validation pays nothing twice.
		memory = restart(db);
		runPass(db, memory, hero, 100);
		check(db.unclaimed.get(noble) == 90, "a second restart does not pay the noble again");
		check(db.unclaimed.get(hero) == 160, "a second restart does not pay the hero bonus again");

		// Only the failed noble is retried; the one already paid is untouched.
		db = new FakeDb();
		db.savedPoints.put(noble, 60);
		db.savedPoints.put(hero, 70);
		memory = restart(db);
		final FakeDb partial = db;
		final OlympiadRewardRules.RewardStore failForHero = (charId, points) -> (charId != hero) && partial.transfer(charId, points);
		for (Map.Entry<Integer, Integer> entry : memory.entrySet())
		{
			final int id = entry.getKey();
			final Map<Integer, Integer> mem = memory;
			OlympiadRewardRules.settle(id, OlympiadRewardRules.rewardPoints(true, entry.getValue(), id == hero, 100), failForHero, charId -> mem.put(charId, 0));
		}
		check((db.unclaimed.get(noble) == 60) && (memory.get(noble) == 0), "the noble whose write worked is paid and cleared");
		check(!db.unclaimed.containsKey(hero) && (memory.get(hero) == 70), "the hero whose write failed keeps their points");
		memory = restart(db);
		runPass(db, memory, hero, 100);
		check(db.unclaimed.get(noble) == 60, "the paid noble is not paid again on restart");
		check(db.unclaimed.get(hero) == 170, "the failed hero is paid on restart");

		check(!OlympiadRewardRules.settle(noble, 0, db, charId -> check(false, "nothing to clear for a zero reward")), "a zero reward is not stored");

		System.out.println("OlympiadRewardRulesTest: " + checks + " checks passed");
	}
}
