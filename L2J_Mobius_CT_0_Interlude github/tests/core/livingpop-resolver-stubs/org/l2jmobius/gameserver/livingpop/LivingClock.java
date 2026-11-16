package org.l2jmobius.gameserver.livingpop;
/** Resolver fixture only: a fixed clock makes speed-1 cold-model decisions comparable. */
public final class LivingClock
{
	private static int _speed=2;
	private static long _sim=1_800_000_000_000L;
	public static final int MAX_SPEED=20;
	public static long now() { return _sim; }
	public static int speed() { return _speed; }
	public static int setSpeed(int value) { _speed=Math.max(1,Math.min(MAX_SPEED,value)); return _speed; }
	public static void step(long value) { if(_speed>1) { _sim+=Math.max(0,value); } }
	public static long offset() { return 0L; }
	public static void restore(long value) { }
}
