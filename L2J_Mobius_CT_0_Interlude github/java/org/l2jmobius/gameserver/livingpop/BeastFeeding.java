package org.l2jmobius.gameserver.livingpop;

import java.util.List;
import java.util.function.DoubleUnaryOperator;

/**
 * The Beast Farm rules a bot follows, read from the server's own script (FeedableBeasts.java, TamedBeast.java, BeastSpice.java). Pure: a function of
 * its inputs, so the rules are tested without a server.
 * <p>
 * A wild Alpen Kookaburra, Buffalo or Cougar (21451 / 21470 / 21489) eats a spice and grows: stage 0 always, stage 1 40% a spice, stage 2 25% a spice. A
 * stage-2 beast that grows becomes a tamed beast that follows its owner and buffs it half the time, else a grown beast that attacks its feeder (one in
 * five of those is a stronger "mad cow"). A grown (stage 3) beast eats nothing. A beast of stage 1 or 2 only grows for the player who raised it.
 * A tamed beast eats one spice a minute from its owner's bag; it lasts at most 20 minutes of life and is gone after 6 minutes without spice.
 */
public final class BeastFeeding
{
	public static final int GOLDEN_SPICE = 6643;
	public static final int CRYSTAL_SPICE = 6644;
	/** The spices (BeastSpice): a bot that holds them keeps them, cold and hot. */
	public static final List<Integer> SPICES = List.of(GOLDEN_SPICE, CRYSTAL_SPICE);
	/** The most spices a hot bot feeds one beast: its few tries at the 40% and 25% steps; a stage-0 beast takes one. */
	public static final int MAX_FEEDS_PER_BEAST = 4;
	/** Spices a tamed beast eats an hour (TamedBeast.CheckDuration: one a minute). */
	public static final double UPKEEP_PER_HOUR = 60.0;
	/** The chance a stage-2 beast that grows becomes a tamed one (FeedableBeasts.spawnNext: getRandom(2) == 0). */
	public static final double TAME_SHARE = 0.5;

	/** The Beast Farm's middle (the spawns of data/spawns/Rune/BeastFarm.xml run x 44745 to 58847, y -93694 to -78043) and how far from it a hunting ground counts as near. */
	private static final int FARM_X = 51500;
	private static final int FARM_Y = -86000;
	private static final int NEAR_RANGE = 10000;
	/** How long a tamed beast lasts with its spice, in minutes: 20 of life, fed each minute (20 seconds more per spice). */
	public static final double TAMED_MINUTES = 30.0;
	/**
	 * The share of kills a tamed beast's buffs add (Haste or Wind Walk, Vampiric Rage or Acumen, Guidance and the rest, half of them kept on the owner).
	 * shortcut: a flat guess, not worked from the buff skills through the combat model; upgrade by rating the bot's kills a minute with the beast's buffs on.
	 */
	public static final double BUFF_KILL_GAIN = 0.10;

	private static final int FIRST_ID = 21451; // Alpen Kookaburra, stage 0
	private static final int PER_KIND = 19; // ids of one kind: 1 + 8 + 8 + 2
	private static final int LAST_ID = 21507;
	private static final double[] GROW = {1.0, 0.4, 0.25};

	private static volatile boolean _enabled = true; // module.ini BotBeastFarm

	private BeastFeeding()
	{
	}

	/** @param on module.ini BotBeastFarm: whether bots buy Golden Spice, feed Beast Farm beasts and wear a tamed beast's buffs */
	public static void setEnabled(boolean on)
	{
		_enabled = on;
	}

	/** @return whether bots feed beasts (module.ini BotBeastFarm) */
	public static boolean enabled()
	{
		return _enabled;
	}

	/**
	 * @param npcId a monster id
	 * @return its growth stage: 0, 1 or 2 for a beast that eats and may grow, 3 for a grown one (it eats nothing), -1 for anything else
	 */
	public static int stage(int npcId)
	{
		if ((npcId >= 21824) && (npcId <= 21829))
		{
			return 3; // the mad cows
		}
		if ((npcId < FIRST_ID) || (npcId > LAST_ID))
		{
			return -1;
		}
		final int k = (npcId - FIRST_ID) % PER_KIND;
		return (k == 0) ? 0 : (k <= 8) ? 1 : (k <= 16) ? 2 : 3;
	}

	/**
	 * @param npcId a feedable beast
	 * @return the spice it eats: a stage-0 beast takes the Golden Spice (the adena drops), a stage-1 or 2 beast only the kind it grew on (the first four ids of a
	 *         stage are Golden, the next four Crystal); 0 when it eats none
	 */
	public static int spiceFor(int npcId)
	{
		final int stage = stage(npcId);
		if ((stage < 0) || (stage > 2))
		{
			return 0;
		}
		if (stage == 0)
		{
			return GOLDEN_SPICE;
		}
		final int k = ((npcId - FIRST_ID) % PER_KIND) - ((stage == 1) ? 1 : 9);
		return (k < 4) ? GOLDEN_SPICE : CRYSTAL_SPICE;
	}

	/** @return the chance a spice grows a beast of this stage (0 for a stage that cannot grow) */
	public static double growChance(int stage)
	{
		return ((stage >= 0) && (stage < GROW.length)) ? GROW[stage] : 0.0;
	}

	/** @return the spices it takes, on average, to raise a stage-0 beast to its last step: 1 + 1 / 0.4 + 1 / 0.25 */
	public static double spicesToRaise()
	{
		double spices = 0.0;
		for (double chance : GROW)
		{
			spices += 1.0 / chance;
		}
		return spices;
	}

	/**
	 * @param tamedMinutes how long a tamed beast lives with its spice (about 30: 20 minutes of life, 60 seconds off and 20 on each minute it is fed)
	 * @return the spices an hour of a tamed beast costs: its upkeep plus the raising of the next one, which only half of the raised beasts end as
	 */
	public static double spicesPerBeastHour(double tamedMinutes)
	{
		return UPKEEP_PER_HOUR + ((60.0 / Math.max(1.0, tamedMinutes)) * (spicesToRaise() / TAME_SHARE));
	}

	/**
	 * Whether keeping a tamed beast pays: the same weighing as potions ({@link PotionPlanner}). The beast's buffs raise the kills a minute; the spices cost adena.
	 * @param killsPerMinuteWith the bot's kills a minute with a beast
	 * @param killsPerMinuteWithout its kills a minute without one
	 * @param valuePerKill what one kill is worth to it, in adena (as the potion weighing counts it)
	 * @param spicePrice adena a spice costs
	 * @param tamedMinutes how long a tamed beast lives with its spice
	 * @return the spices an hour to feed: all of {@link #spicesPerBeastHour} when it pays, else 0
	 */
	public static double spicesPerHour(double killsPerMinuteWith, double killsPerMinuteWithout, double valuePerKill, double spicePrice, double tamedMinutes)
	{
		final double need = spicesPerBeastHour(tamedMinutes);
		final DoubleUnaryOperator kills = p -> killsPerMinuteWithout + ((killsPerMinuteWith - killsPerMinuteWithout) * Math.min(1.0, p / need));
		return PotionPlanner.choose(kills, need, valuePerKill, spicePrice);
	}

	/** @return whether a point is within reach of the Beast Farm's beasts */
	public static boolean nearFarm(int x, int y)
	{
		return Math.hypot(x - FARM_X, y - FARM_Y) <= NEAR_RANGE;
	}

	/**
	 * How many Golden Spices a bot buys on a town visit: an hour of a tamed beast ({@link #spicesPerHour}), when it hunts near the farm and the beast's buffs
	 * pay for them, cut to what it can spend an hour (as potions are) and to what it can pay, less what it holds.
	 * @param nearFarm whether it hunts within reach of the beasts
	 * @param killsPerMinute its kills a minute
	 * @param valuePerKill what a kill is worth to it, in adena (as the potion weighing counts it)
	 * @param price adena a spice costs
	 * @param ceiling the most spices an hour it can afford
	 * @param held spices it carries
	 * @param adena its purse
	 * @return the spices to buy, 0 for none
	 */
	public static long toBuy(boolean nearFarm, double killsPerMinute, double valuePerKill, long price, double ceiling, long held, long adena)
	{
		if (!_enabled || !nearFarm || (killsPerMinute <= 0.0) || (price <= 0L) || (ceiling <= 0.0))
		{
			return 0L;
		}
		final double perHour = Math.min(ceiling, spicesPerHour(killsPerMinute * (1.0 + BUFF_KILL_GAIN), killsPerMinute, valuePerKill, price, TAMED_MINUTES));
		return Math.max(0L, Math.min((long) Math.ceil(perHour) - held, adena / price));
	}

	/**
	 * Whether a hot bot feeds this beast now.
	 * @param npcId the beast
	 * @param feedsSoFar spices it already gave this beast
	 * @param raisedByUs whether this bot raised it (a stage-1 or 2 beast grows only for its raiser, so a stranger's would eat the spice for nothing)
	 * @param realPlayerNear whether a real player is by it (it may be feeding it: the bot never takes a beast from a person)
	 * @param spices the spices of this kind it holds
	 * @return true to feed it
	 */
	public static boolean feedNow(int npcId, int feedsSoFar, boolean raisedByUs, boolean realPlayerNear, long spices)
	{
		final int stage = stage(npcId);
		if (!_enabled || (stage < 0) || (stage > 2) || realPlayerNear || (spices <= 0L) || (feedsSoFar >= MAX_FEEDS_PER_BEAST))
		{
			return false;
		}
		return (stage == 0) || raisedByUs;
	}
}
