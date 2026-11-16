package org.l2jmobius.gameserver.model.sevensigns;
import java.util.ArrayList;
import java.util.List;
/** Controlled service boundary for the native festival adapter. */
public final class SevenSignsFestival
{
	private static final SevenSignsFestival INSTANCE = new SevenSignsFestival();
	public static boolean initialized, running, accepted;
	public static final List<String> calls = new ArrayList<>();
	public static SevenSignsFestival getInstance() { return INSTANCE; }
	public boolean isFestivalInitialized() { return initialized; }
	public boolean isFestivalInProgress() { return running; }
	public static int[] monsterSpawns(int oracle, int bracket) { calls.add("spawns:" + oracle + ":" + bracket); return new int[] {oracle, bracket}; }
	public void addAccumulatedBonus(int bracket, int stone, int count) { calls.add("fee:" + bracket + ":" + stone + ":" + count); }
	public void saveFestivalData(boolean update) { calls.add("save:" + update); }
	public long payOnCompletion(int oracle, int bracket, long score, int members, int present) { calls.add("pay:" + oracle + ":" + bracket + ":" + score + ":" + members + ":" + present); return 73L; }
	public boolean setFinalScore(int oracle, int bracket, long score, List<String> names) { calls.add("score:" + oracle + ":" + bracket + ":" + score + ":" + names); return accepted; }
}
