/*
 * Copyright (c) 2013 L2jMobius
 *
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
package org.l2jmobius.gameserver.livingpop;

/**
 * Hot hunting 2.0 (V2): the rules a hot living bot hunts by when module.ini sets {@code HotHunting = V2}, kept apart from the game
 * objects so they can be tested. Every decision is read from the fight the cold model plays for the bot against the monster (its
 * {@link HotFightBook}): whether a fight is worth starting, when it sits down and until when, and what it does when a fight goes badly.
 * Classic, the default, is the hunt as it was. Pure; the settings are the module.ini values, set once at start.
 */
public final class HotFightRules
{
	/** Which hunt hot living bots use. */
	public enum Mode
	{
		CLASSIC,
		V2
	}

	/** What a bot does this second when a fight goes badly, in the order it is looked at. */
	public enum Danger
	{
		/** the fight is going well enough */
		FIGHT_ON,
		/** the monster is about to die: finish it, whatever the odds */
		FINISH,
		/** cast its own heal now */
		HEAL,
		/** drink its strongest potion now */
		DRINK,
		/** break off and run (and read a Scroll of Escape once nothing hits it) */
		RUN
	}

	/**
	 * @param mode the hunt hot living bots use
	 * @param pickRisk the highest death chance a fight it starts may have (0.02 = 2%)
	 * @param runRisk the death chance over which it breaks off a fight and runs (0.25 = 25%)
	 * @param searchSeconds how long it holds its spot with nothing to fight before it searches its zone once
	 * @param skillValue whether its allowed damage skills are ordered by damage for the time taken (MP counted as rest time)
	 */
	public record Settings(Mode mode, double pickRisk, double runRisk, int searchSeconds, boolean skillValue)
	{
		public Settings
		{
			pickRisk = Math.max(0, Math.min(1, pickRisk));
			runRisk = Math.max(pickRisk, Math.min(1, runRisk));
			searchSeconds = Math.max(5, Math.min(600, searchSeconds));
		}

		/** The settings with phase 2 at its defaults (HotSearchSeconds 20, HotSkillValue on). */
		public Settings(Mode mode, double pickRisk, double runRisk)
		{
			this(mode, pickRisk, runRisk, 20, true);
		}

		/** @return whether V2 is on */
		public boolean v2()
		{
			return mode == Mode.V2;
		}
	}

	/** A fight that ends within this many milliseconds is finished whatever its odds: about two hits or one cast. */
	public static final long FINISH_MS = 2500;
	/** Fighting from low MP takes this much longer than from full MP before MP is worth sitting for. */
	public static final double MP_MATTERS = 1.3;
	/** The healing potions' item reuse in seconds (Lesser, Healing and Greater Healing Potion: reuse_delay 10000). */
	public static final double POTION_REUSE_S = 10;
	/** The lowest HP share a resting bot stands at (the boldest bot); the most careful stands at REST_LINE_MAX. */
	public static final double REST_LINE_MIN = 0.92;
	public static final double REST_LINE_MAX = 0.98;

	/** Further than this from its spot's centre, a holding bot walks back to it. */
	public static final double HOLD_RADIUS = 400;
	/** A spot it broke off this many fights on in a row is left for an hour. */
	public static final int SPOT_RUNS = 3;
	/** A spot where this many scans in a row found only fights it would lose (not ones a rest fixes) is left for an hour. */
	public static final int SPOT_REFUSED_SCANS = 5;
	/** Refused scans closer together than this count once. */
	public static final long REFUSED_SCAN_MS = 10_000L;
	/** How long a bot stays away from a spot it left. */
	public static final long SPOT_AVOID_MS = 3_600_000L;
	/** The shortest step back worth taking. */
	public static final int MIN_STEP = 100;

	private static volatile Settings _settings = new Settings(Mode.CLASSIC, 0.02, 0.25);

	private HotFightRules()
	{
	}

	/** @return the module.ini settings */
	public static Settings settings()
	{
		return _settings;
	}

	/** @param settings the module.ini settings */
	public static void setSettings(Settings settings)
	{
		_settings = settings;
	}

	/**
	 * @param text the module.ini value
	 * @return V2 for "V2" (any case, also "2" or "2.0"), else Classic
	 */
	public static Mode parseMode(String text)
	{
		final String value = (text == null) ? "" : text.trim().toUpperCase();
		return (value.equals("V2") || value.equals("2") || value.equals("2.0")) ? Mode.V2 : Mode.CLASSIC;
	}

	/**
	 * The chance a fight kills the bot: the damage it takes is a sum of hits with a mean and a spread, against the HP it starts with
	 * plus its own heals and potions (as the cold model's ColdMatchup.deathChance).
	 * @param startHp the HP it has now
	 * @param hpTaken the damage it takes over the fight (mean)
	 * @param hpVariance the variance of that damage
	 * @param hpHealed what its own heals give back
	 * @param potionHeal what its potions give back
	 * @return the death chance, 0 to 1
	 */
	public static double deathChance(double startHp, double hpTaken, double hpVariance, double hpHealed, double potionHeal)
	{
		final double room = (startHp + hpHealed + potionHeal) - hpTaken;
		final double sd = Math.sqrt(Math.max(0, hpVariance));
		if (sd <= 0)
		{
			return (room <= 0) ? 1.0 : 0.0;
		}
		return 1.0 - normalCdf(room / sd);
	}

	/** @return the standard normal CDF (Abramowitz-Stegun 26.2.17, error under 1e-7) */
	static double normalCdf(double z)
	{
		if (z < -8)
		{
			return 0;
		}
		if (z > 8)
		{
			return 1;
		}
		final double t = 1 / (1 + (0.2316419 * Math.abs(z)));
		final double d = 0.3989422804014327 * Math.exp((-z * z) / 2);
		final double p = d * t * (0.319381530 + (t * (-0.356563782 + (t * (1.781477937 + (t * (-1.821255978 + (t * 1.330274429))))))));
		return (z >= 0) ? (1 - p) : p;
	}

	/**
	 * What the potions it carries give back over a fight, drinking one every {@link #POTION_REUSE_S} from the start (a bot in a fight it
	 * judges risky drinks at once).
	 * @param hpPerSecond the potion's heal a second
	 * @param seconds how long one potion heals
	 * @param carried how many it has
	 * @param fightSeconds how long the fight lasts
	 * @return the HP they give back
	 */
	public static double potionHeal(double hpPerSecond, double seconds, long carried, double fightSeconds)
	{
		if ((hpPerSecond <= 0) || (seconds <= 0) || (carried <= 0) || (fightSeconds <= 0))
		{
			return 0;
		}
		final double drunk = Math.min(carried, Math.ceil(fightSeconds / POTION_REUSE_S));
		return Math.min(drunk * hpPerSecond * seconds, hpPerSecond * fightSeconds);
	}

	/**
	 * @param deathChance the fight's death chance from the HP it has now
	 * @param settings the settings
	 * @return whether it may start the fight
	 */
	public static boolean mayPick(double deathChance, Settings settings)
	{
		return deathChance <= settings.pickRisk();
	}

	/**
	 * Rest instead of roam: nothing near is a fight it may start now, but something is once it has rested.
	 * @param anyNow a fight it may start with the HP and MP it has
	 * @param anyRested a fight it may start once rested
	 * @return whether it sits down
	 */
	public static boolean restFirst(boolean anyNow, boolean anyRested)
	{
		return !anyNow && anyRested;
	}

	/**
	 * @param aggression the bot's aggression trait, 0 to 100
	 * @return the HP share it stands up at: a bold bot gets up sooner
	 */
	public static double restLine(int aggression)
	{
		final double bold = Math.max(0, Math.min(100, aggression)) / 100.0;
		return REST_LINE_MAX - ((REST_LINE_MAX - REST_LINE_MIN) * bold);
	}

	/**
	 * Whether MP is worth sitting for: the fight from its MP reserve is a stalemate, or takes more than {@link #MP_MATTERS} times as long
	 * as from full MP. A fighter whose skills cost little never sits for MP.
	 * @param fullMs the fight from full MP
	 * @param lowMs the fight from its reserve
	 * @param lowStalemate the fight from its reserve never ends
	 * @return whether it sits for MP
	 */
	public static boolean mpMatters(long fullMs, long lowMs, boolean lowStalemate)
	{
		return lowStalemate || ((fullMs > 0) && (lowMs > (fullMs * MP_MATTERS)));
	}

	/**
	 * @param targetShare the share of its HP the target has left, 0 to 1
	 * @param fightMs the whole fight's length
	 * @return whether the fight ends within {@link #FINISH_MS}
	 */
	public static boolean finishing(double targetShare, long fightMs)
	{
		return (fightMs > 0) && ((Math.max(0, targetShare) * fightMs) <= FINISH_MS);
	}

	/**
	 * The danger order, looked at every second of a fight: finish a monster about to die; fight on while the odds are fine; else its own
	 * heal, then run when even its potions leave the odds past the run line (and it can run), else drink, else fight on.
	 * @param deathChance the death chance of the rest of the fight, its potions counted
	 * @param finishing the monster is about to die
	 * @param healReady it has a heal it can cast now
	 * @param potionReady it carries a potion that is off its reuse
	 * @param mayRun a way out is clear (no real player in the way)
	 * @param settings the settings
	 * @return what it does this second
	 */
	public static Danger danger(double deathChance, boolean finishing, boolean healReady, boolean potionReady, boolean mayRun, Settings settings)
	{
		if (finishing)
		{
			return Danger.FINISH;
		}
		if (deathChance <= settings.pickRisk())
		{
			return Danger.FIGHT_ON;
		}
		if (healReady)
		{
			return Danger.HEAL;
		}
		if ((deathChance > settings.runRisk()) && mayRun)
		{
			return Danger.RUN;
		}
		return potionReady ? Danger.DRINK : Danger.FIGHT_ON;
	}

	/**
	 * @param exp the experience the kill gives
	 * @param walkMs the walk to it
	 * @param fightMs the fight
	 * @return experience a second for the whole kill
	 */
	public static double expPerSecond(long exp, double walkMs, double fightMs)
	{
		return Math.max(0, exp) / Math.max(1, (walkMs + fightMs) / 1000.0);
	}

	/** What a hunter with nothing to fight does on its spot. */
	public enum Hold
	{
		/** wait near the centre, turning and stepping a little */
		WAIT,
		/** walk back to the centre */
		RETURN,
		/** search the zone once */
		SEARCH
	}

	/**
	 * @param idleMs how long it has had nothing to fight
	 * @param searchSeconds HotSearchSeconds
	 * @param away how far it stands from its spot's centre
	 * @return what it does
	 */
	public static Hold hold(long idleMs, int searchSeconds, double away)
	{
		if (idleMs >= (searchSeconds * 1000L))
		{
			return Hold.SEARCH;
		}
		return (away > HOLD_RADIUS) ? Hold.RETURN : Hold.WAIT;
	}

	/**
	 * @param runs fights it broke off on this spot in a row
	 * @param refusedScans scans in a row that found only fights it would lose
	 * @return why it leaves the spot, or {@code null} to stay
	 */
	public static String leaveSpot(int runs, int refusedScans)
	{
		if (runs >= SPOT_RUNS)
		{
			return "ran from " + runs + " fights there";
		}
		if (refusedScans >= SPOT_REFUSED_SCANS)
		{
			return "found only fights it would lose there";
		}
		return null;
	}

	/**
	 * The step a bow user takes back from a melee monster that closed in: to its bow reach less the margin, at most one kite step.
	 * @param distance how far the monster stands
	 * @param reach its bow's reach
	 * @param margin how far inside its reach it stands, so it still shoots
	 * @param maxStep the longest step
	 * @return the step, 0 for none (already far enough, or too short to be worth it)
	 */
	public static int archerStep(double distance, int reach, int margin, int maxStep)
	{
		final int step = (int) Math.min(maxStep, (reach - margin) - distance);
		return (step >= MIN_STEP) ? step : 0;
	}

	/**
	 * A damage skill's value: the damage it does for the time it takes, its MP counted as the time spent sitting to get it back.
	 * @param damage the damage it does (no more than the target has left)
	 * @param castMs its cast time
	 * @param mpCost its MP cost
	 * @param restMpPerSecond the MP it gets back a second sitting
	 * @return damage a second, 0 for none
	 */
	public static double skillValue(double damage, double castMs, double mpCost, double restMpPerSecond)
	{
		if (damage <= 0)
		{
			return 0;
		}
		final double restMs = (mpCost <= 0) ? 0 : ((restMpPerSecond > 0) ? (mpCost / restMpPerSecond) * 1000 : Double.POSITIVE_INFINITY);
		return (damage * 1000) / (Math.max(1, castMs) + restMs);
	}
}
