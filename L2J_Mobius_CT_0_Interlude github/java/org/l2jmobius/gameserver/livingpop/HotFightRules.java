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
	/** Searches in a row with nothing to fight at all after which a solo V2 hunter leaves its spot (FPC-730: crowded or empty spots). */
	public static final int SPOT_EMPTY_SEARCHES = 6;
	/** Refused scans closer together than this count once. */
	public static final long REFUSED_SCAN_MS = 10_000L;
	/** How long a bot stays away from a spot it left. */
	public static final long SPOT_AVOID_MS = 3_600_000L;
	/** FPC-764: the least spread of a fight's damage, as a share of that damage. */
	public static final double SPREAD_FLOOR = 0.35;
	/** FPC-764: the most a fight may risk with no potion drunk. */
	public static final double BARE_PICK_RISK = 0.10;
	/** FPC-765: a run needs this much more speed than the fastest monster on it. */
	public static final double RUN_SPEED_MARGIN = 1.05;
	/** FPC-765: no second run from the same monster within this. */
	public static final long RUN_AGAIN_MS = 30_000L;
	/** FPC-771: steps back per monster when the bot is clearly faster (half again its speed), and the usual count. */
	public static final int KITE_STEPS_SLOW = 6;
	public static final int KITE_STEPS = 3;
	/** FPC-771: how much faster than the monster counts as clearly faster. */
	public static final double KITE_SLOW_RATIO = 1.5;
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
		// FPC-764: no fight's damage is surer than SPREAD_FLOOR of itself. The book's spread is that of its own hits only; a live fight adds
		// a monster that joins, a crit run, a miss streak. Overnight V2 picks summed to 4.5 expected deaths against 1,157 real ones.
		final double sd = Math.max(Math.sqrt(Math.max(0, hpVariance)), SPREAD_FLOOR * Math.max(0, hpTaken));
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
	 * A party healer's heal on its MP terms (FPC-716): as many casts as the window allows at its pace, and no more than its MP now plus its
	 * regen over the window pays for.
	 * @param perCast HP one cast gives
	 * @param everyMs the time between casts (its cast time or reuse, at least a second)
	 * @param cost MP a cast costs
	 * @param mp the MP it starts with
	 * @param regenPerSecond its MP regen a second
	 * @param windowMs the fight's length
	 * @return HP a second over the window
	 */
	public static double healerPerSecond(double perCast, double everyMs, double cost, double mp, double regenPerSecond, double windowMs)
	{
		if ((perCast <= 0) || (windowMs <= 0))
		{
			return 0;
		}
		final double seconds = windowMs / 1000.0;
		final double byTime = windowMs / Math.max(1000, everyMs);
		final double casts = (cost > 0) ? Math.min(byTime, Math.max(0, mp + (regenPerSecond * seconds)) / cost) : byTime;
		return (Math.floor(casts) * perCast) / seconds;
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
	 * FPC-764: potions are a reserve for bad luck, not part of the plan. A fight is started only when, without a single potion, it is still
	 * unlikely to kill ({@link #BARE_PICK_RISK}). Overnight V2 started 709 fights its own book said cost 100% or more of its HP, counting on
	 * potions it could not drink fast enough.
	 * @param deathChance the death chance with its potions (the pick line)
	 * @param bareDeathChance the death chance with no potion drunk
	 * @param settings the settings
	 * @return whether it may start the fight
	 */
	public static boolean mayPick(double deathChance, double bareDeathChance, Settings settings)
	{
		return mayPick(deathChance, settings) && (bareDeathChance <= BARE_PICK_RISK);
	}

	/**
	 * FPC-765: a run only gets away from monsters slower than the runner. From one as fast or faster it is hit in the back all the way and
	 * hits nothing (overnight a third of the runs ended dead within a minute).
	 * @param runSpeed the bot's run speed
	 * @param fastest the run speed of the fastest monster on it
	 * @return whether running gets it away
	 */
	public static boolean outruns(double runSpeed, double fastest)
	{
		return runSpeed >= (fastest * RUN_SPEED_MARGIN);
	}

	/**
	 * FPC-765: a run from a monster that is still on it when the run ends is not run again for {@link #RUN_AGAIN_MS}: it drinks, heals or
	 * fights it out (overnight 2,205 runs were followed by five or more more in the same minute).
	 * @param sinceLastRunMs time since its last run began
	 * @param sameTarget whether the last run was from this same monster
	 * @return whether it may run now
	 */
	/**
	 * FPC-771: how many steps back a solo V2 bow user or caster takes from one melee monster. A monster as fast as the bot catches it while
	 * it steps, so stepping back only throws away shots and casts; a clearly slower one gives room for more.
	 * @param botSpeed the bot's run speed
	 * @param monsterSpeed the monster's run speed
	 * @return steps back, 0 for none
	 */
	public static int kiteSteps(double botSpeed, double monsterSpeed)
	{
		if (!outruns(botSpeed, monsterSpeed))
		{
			return 0;
		}
		return (botSpeed >= (monsterSpeed * KITE_SLOW_RATIO)) ? KITE_STEPS_SLOW : KITE_STEPS;
	}

	public static boolean mayRunAgain(long sinceLastRunMs, boolean sameTarget)
	{
		return !sameTarget || (sinceLastRunMs < 0) || (sinceLastRunMs >= RUN_AGAIN_MS);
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
	 * FPC-739: a monster is finished whatever the odds for {@link #FINISH_MS} of real time at most from the first second it looked about to die.
	 * @param sinceFirstMs real time since then
	 * @return whether it still finishes
	 */
	public static boolean finishWindow(long sinceFirstMs)
	{
		return (sinceFirstMs >= 0) && (sinceFirstMs <= FINISH_MS);
	}

	/**
	 * The danger order, looked at every second of a fight, each way out priced on its own (FPC-714): finish a monster about to die; fight on
	 * while the odds without any potion are fine; else its own heal when it brings the odds under the run line; else a potion drunk now when
	 * that does; else run when it can and nothing helps; else drink, heal or fight on.
	 * @param deathChance the death chance of the rest of the fight, no potions counted
	 * @param deathHealed the death chance after its heal (1 when none is worth casting)
	 * @param deathDrink the death chance with potions drunk from now (1 when none is off its reuse)
	 * @param finishing the monster is about to die
	 * @param healReady it has a heal worth casting now ({@link #healWorth})
	 * @param potionReady it carries a potion that is off its reuse
	 * @param mayRun a way out is clear
	 * @param settings the settings
	 * @return what it does this second
	 */
	public static Danger danger(double deathChance, double deathHealed, double deathDrink, boolean finishing, boolean healReady, boolean potionReady, boolean mayRun, Settings settings)
	{
		if (finishing)
		{
			// FPC-739: it finishes the monster, and drinks while it does when the rest of the fight could kill it.
			return (potionReady && (deathChance > settings.runRisk())) ? Danger.DRINK : Danger.FINISH;
		}
		if (deathChance <= settings.pickRisk())
		{
			return Danger.FIGHT_ON;
		}
		if (healReady && (deathHealed <= settings.runRisk()))
		{
			return Danger.HEAL;
		}
		if (deathDrink <= settings.runRisk())
		{
			// Its potions bring it under the run line: it drinks now, or fights on until one comes off its reuse. The pick counted the same
			// potions, so running here would run from the fight it just chose (FPC-723).
			return potionReady ? Danger.DRINK : Danger.FIGHT_ON;
		}
		if (mayRun && (deathChance > settings.runRisk()))
		{
			return Danger.RUN;
		}
		if (potionReady)
		{
			return Danger.DRINK;
		}
		return healReady ? Danger.HEAL : Danger.FIGHT_ON;
	}

	/**
	 * Whether a heal is worth casting in a fight: it heals more than the fight takes away while it is cast, the bot lives through the cast
	 * with room to spare, and at least half of it lands on missing HP.
	 * @param heal what the heal gives back
	 * @param duringCast the damage it takes while casting
	 * @param hp its HP now
	 * @param maxHp its most HP
	 * @return whether to cast it
	 */
	public static boolean healWorth(double heal, double duringCast, double hp, double maxHp)
	{
		return (heal > duringCast) && (hp > (duringCast * 1.2)) && ((maxHp - hp) >= (heal * 0.5));
	}

	/**
	 * @return the distance from point p to the segment a-b
	 */
	public static double segmentDistance(double ax, double ay, double bx, double by, double px, double py)
	{
		final double dx = bx - ax;
		final double dy = by - ay;
		final double length = (dx * dx) + (dy * dy);
		final double t = (length <= 0) ? 0 : Math.max(0, Math.min(1, (((px - ax) * dx) + ((py - ay) * dy)) / length));
		return Math.hypot(px - (ax + (t * dx)), py - (ay + (t * dy)));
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
	 * @param emptySearches searches in a row that found nothing to fight at all (FPC-730)
	 * @return why it leaves the spot, or {@code null} to stay
	 */
	public static String leaveSpot(int runs, int refusedScans, int emptySearches)
	{
		if (runs >= SPOT_RUNS)
		{
			return "ran from " + runs + " fights there";
		}
		if (refusedScans >= SPOT_REFUSED_SCANS)
		{
			return "found only fights it would lose there";
		}
		if (emptySearches >= SPOT_EMPTY_SEARCHES)
		{
			return "found nothing to fight there " + emptySearches + " times in a row";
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
	 * How close a melee monster comes before a bow user steps back: well before it is on top of it (FPC-714: the mage's 160 left an
	 * archer with a 500 bow fighting in melee range), never under the mage's.
	 * @param reach its bow's reach
	 * @param margin how far inside its reach it stands
	 * @return the trigger range
	 */
	public static int archerTrigger(int reach, int margin)
	{
		return Math.max(160, (int) ((reach - margin) * 0.6));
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

	/** One fight's totals as the cold model plays it (ColdRotation.Fight, the parts the hot hunt reads). */
	public record Leg(double ms, boolean stalemate, double mpUsed, double taken, double variance, double healed)
	{
	}

	/** A monster type's fights, as its fight book holds them. */
	public interface Fights
	{
		/**
		 * @param mp the MP it has
		 * @return the fight against one, at the rotation that MP affords
		 */
		Leg alone(double mp);

		/**
		 * @param size how many fought together (2 or 3)
		 * @param mp the MP it has
		 * @return the pack fight, or {@code null} when that MP does not afford it or it is unknown
		 */
		Leg together(int size, double mp);
	}

	/**
	 * One part of a fight: a monster, or a pack of one type fought together.
	 * @param fights the type's fights
	 * @param size how many of the type are fought together (1 to 3)
	 * @param share the share of its HP still to take (1 for a fresh one)
	 */
	public record Part(Fights fights, int size, double share)
	{
	}

	/** A whole fight's totals: its length, what it costs in HP, and the MP left at its end. */
	public record Total(double ms, double taken, double variance, double healed, boolean stalemate, double mpLeft)
	{
	}

	/**
	 * Adds up a fight against several parts fought in turn (FPC-714): each one fought with the MP left when it begins (a pack it can no
	 * longer afford is fought one by one, never as a single monster), while the parts still standing hit it all along.
	 * @param parts the parts, the first one fought first
	 * @param mp the MP it starts with
	 * @return the totals
	 */
	public static Total compose(java.util.List<Part> parts, double mp)
	{
		final java.util.ArrayList<Part> queue = new java.util.ArrayList<>(parts);
		double ms = 0;
		double taken = 0;
		double variance = 0;
		double healed = 0;
		boolean stalemate = false;
		double mpLeft = mp;
		while (!queue.isEmpty())
		{
			final Part part = queue.remove(0);
			final Leg own = (part.size() <= 1) ? part.fights().alone(mpLeft) : part.fights().together(part.size(), mpLeft);
			if (own == null)
			{
				// Not affordable together: the first of them now, the others after, all still hitting.
				queue.add(0, new Part(part.fights(), 1, part.share()));
				for (int i = 1; i < part.size(); i++)
				{
					queue.add(1, new Part(part.fights(), 1, 1));
				}
				continue;
			}
			final double share = Math.max(0.05, Math.min(1, part.share()));
			final double length = own.ms() * share;
			stalemate |= own.stalemate();
			ms += length;
			taken += own.taken() * share;
			variance += own.variance() * share;
			healed += own.healed() * share;
			mpLeft = Math.max(0, mpLeft - (own.mpUsed() * share));
			for (Part waiting : queue)
			{
				final Leg alone = waiting.fights().alone(mp);
				if (alone.ms() > 0)
				{
					taken += alone.taken() * waiting.size() * (length / alone.ms());
					variance += alone.variance() * waiting.size() * (length / alone.ms());
				}
			}
		}
		return new Total(ms, taken, variance, healed, stalemate, mpLeft);
	}

	/**
	 * A party member as a party fight sees it.
	 * @param swings whether it attacks (healers and buffers do not, as the party AI and ColdParty play them)
	 * @param mp the MP it starts with
	 */
	public record Mate(boolean swings, double mp)
	{
	}

	/**
	 * One part of a party fight: a monster, or a pack of one type fought together.
	 * @param fights each member's fights against the type, in the order of the members
	 * @param size how many of the type are fought together (1 to 3)
	 * @param share the share of its HP still to take
	 */
	public record PartyPart(java.util.List<Fights> fights, int size, double share)
	{
	}

	/**
	 * Adds up a party fight as ColdParty does: each part dies at the party's summed kill rate (the members that swing, each at the
	 * rotation the MP it has left affords); the member holding the monsters takes their hits at its own rate against them, the parts
	 * still standing too. A pack any swinging member cannot afford together is fought one by one. Pure (FPC-715).
	 * @param mates the members, in the order of each part's fights
	 * @param holder the index of the member the monsters hit (the tank, else the leader that pulls)
	 * @param parts the parts, the first one fought first
	 * @return the totals for the holder (its HP taken, its own heals, the MP it has left), or a stalemate when nobody kills a part
	 */
	public static Total composeParty(java.util.List<Mate> mates, int holder, java.util.List<PartyPart> parts)
	{
		final int n = mates.size();
		final double[] mpLeft = new double[n];
		for (int i = 0; i < n; i++)
		{
			mpLeft[i] = mates.get(i).mp();
		}
		final java.util.ArrayList<PartyPart> queue = new java.util.ArrayList<>(parts);
		double ms = 0;
		double taken = 0;
		double variance = 0;
		double healed = 0;
		while (!queue.isEmpty())
		{
			final PartyPart part = queue.remove(0);
			final Leg[] legs = new Leg[n];
			boolean split = false;
			for (int i = 0; i < n; i++)
			{
				legs[i] = (part.size() <= 1) ? part.fights().get(i).alone(mpLeft[i]) : part.fights().get(i).together(part.size(), mpLeft[i]);
				if ((legs[i] == null) && ((part.size() <= 1) || mates.get(i).swings() || (i == holder)))
				{
					split = true;
				}
			}
			if (split)
			{
				if (part.size() <= 1)
				{
					return new Total(ms, taken, variance, healed, true, mpLeft[holder]);
				}
				queue.add(0, new PartyPart(part.fights(), 1, part.share()));
				for (int i = 1; i < part.size(); i++)
				{
					queue.add(1, new PartyPart(part.fights(), 1, 1));
				}
				continue;
			}
			double rate = 0;
			for (int i = 0; i < n; i++)
			{
				if ((legs[i] != null) && mates.get(i).swings() && !legs[i].stalemate() && (legs[i].ms() > 0))
				{
					rate += 1.0 / legs[i].ms();
				}
			}
			if (rate <= 0)
			{
				return new Total(ms, taken, variance, healed, true, mpLeft[holder]);
			}
			final double length = Math.max(0.05, Math.min(1, part.share())) / rate;
			ms += length;
			for (int i = 0; i < n; i++)
			{
				if ((legs[i] == null) || (legs[i].ms() <= 0))
				{
					continue;
				}
				final double share = length / legs[i].ms();
				if (mates.get(i).swings())
				{
					mpLeft[i] = Math.max(0, mpLeft[i] - (legs[i].mpUsed() * share));
				}
				if (i == holder)
				{
					taken += legs[i].taken() * share;
					variance += legs[i].variance() * share;
					healed += legs[i].healed() * share;
				}
			}
			for (PartyPart waiting : queue)
			{
				final Leg alone = waiting.fights().get(holder).alone(mates.get(holder).mp());
				if (alone.ms() > 0)
				{
					taken += alone.taken() * waiting.size() * (length / alone.ms());
					variance += alone.variance() * waiting.size() * (length / alone.ms());
				}
			}
		}
		return new Total(ms, taken, variance, healed, false, mpLeft[holder]);
	}
}
