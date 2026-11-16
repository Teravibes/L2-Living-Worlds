package org.l2jmobius.gameserver.model.olympiad;
import java.util.Map;
import java.util.HashMap;
import java.util.List;
import java.util.ArrayList;
public final class LivingOlympiadBridge
{
	public static boolean competition;
	public static final Map<Integer, int[]> passes = new HashMap<>();
	public static final Map<Integer, Integer> heroes = new HashMap<>();
	public static final List<String> calls = new ArrayList<>();
	public static boolean inCompPeriod() { return competition; }
	public static int points(int id, int classId, String name) { calls.add("points:" + id); return 20; }
	public static boolean record(int winner, int loser, int diff, boolean draw) { calls.add("record:" + winner + ":" + loser + ":" + diff + ":" + draw); return true; }
	public static int heroState(int id) { calls.add("hero:" + id); return heroes.getOrDefault(id, 0); }
	public static void claimHero(int id, int clan) { calls.add("claimHero:" + id + ":" + clan); heroes.put(id, 2); }
	public static double battleSeconds() { return 300; }
	public static int maxPoints() { return 10; }
	public static int[] reward(boolean classed) { return new int[] {6651, 5}; }
	public static int[] claimPasses(int id) { calls.add("passes:" + id); return passes.remove(id); }
}
