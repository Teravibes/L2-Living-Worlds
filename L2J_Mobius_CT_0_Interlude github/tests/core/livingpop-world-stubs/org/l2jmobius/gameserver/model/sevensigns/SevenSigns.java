package org.l2jmobius.gameserver.model.sevensigns;
/** World adapter fixture only: no singleton database or timers. */
public final class SevenSigns
{
	private static final SevenSigns INSTANCE = new SevenSigns();
	public static boolean validation;
	public static long periodMs = 1_000_000L;
	public static int holder = 2, cabal = 1, cabalReads;
	public static SevenSigns getInstance() { return INSTANCE; }
	public boolean isSealValidationPeriod() { return validation; }
	public long msToNextPeriodChange() { return periodMs; }
	public int getSealOwner(int seal) { return holder; }
	public int getPlayerCabal(int id) { cabalReads++; return cabal; }
}
