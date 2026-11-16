package org.l2jmobius.gameserver.managers;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
public final class FishingChampionshipManager
{
	private static final FishingChampionshipManager INSTANCE = new FishingChampionshipManager();
	public static final Map<String, Integer> rewards = new HashMap<>();
	public static final List<String> entered = new ArrayList<>();
	public static FishingChampionshipManager getInstance() { return INSTANCE; }
	public long getTimeRemaining() { return 100L; }
	public boolean isWinner(String name) { return rewards.containsKey(name); }
	public int claimReward(String name) { Integer value = rewards.remove(name); return value == null ? 0 : value; }
	public void newFishByName(String name, int lureId) { entered.add(name + ":" + lureId); }
}
