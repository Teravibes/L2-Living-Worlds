/*
 * Copyright (c) 2013 L2jMobius
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;

/**
 * Pure rules for war battles (two clans at mutual war, hot parties in the open field). JDK only: the battle runtime
 * takes one {@link Fighter} snapshot per fighter per 1 s tick and feeds these functions; they return plain values.
 * <ul>
 * <li>Side commander: {@link #strength}, {@link #estimatedDps}, {@link #nextStance}.</li>
 * <li>Party tactician: {@link #chooseFocus}, {@link #desiredDistance}, {@link #slotPosition}, {@link #spacing},
 * {@link #shouldMove}, {@link #pickCcTarget} with {@link CcClaims}, {@link #threats}, {@link #pickPeeler},
 * {@link #shouldReleasePeel}.</li>
 * <li>Support: {@link #pickHealTarget}, {@link #groupHeal}, {@link #rechargeTarget}, {@link #mayResurrect}.</li>
 * <li>{@link #isOver}.</li>
 * </ul>
 * Tuning numbers are the {@code static final} constants below, not config keys.
 */
public final class WarBattleRules
{
	private WarBattleRules()
	{
	}

	// ---------------------------------------------------------------- constants

	/** Ratio (own/enemy strength) at or above which a side engages. */
	public static final double ENGAGE_LINE = 1.2;
	/** Ratio below which a side falls back. */
	public static final double FALL_BACK_LINE = 0.8;
	/** The temperament shift is clamped to +-this (positive = bolder: both lines move down by the shift). */
	public static final double MAX_TEMPERAMENT_SHIFT = 0.15;
	/** Healers count as dry (party falls back) when their MP share is under this. */
	public static final double HEALER_LOW_MP_SHARE = 0.15;
	/** REGROUP -> ENGAGE needs the party's average HP share above this (besides the ratio clearing the engage line). */
	public static final double REGROUP_HEALED_SHARE = 0.8;
	/** After this long in REGROUP the party re-engages if the ratio clears the engage line, else routs. */
	public static final long REGROUP_LIMIT_MILLIS = 60_000;
	/** A party with fewer standing than this share of its starting count routs. */
	public static final double ROUT_STANDING_SHARE = 0.25;
	/** Rough L2 hit formula factor: damage per hit = attack * this / defense (used by {@link #estimatedDps}). */
	public static final double DAMAGE_FACTOR = 70.0;

	/** At most one clan call per side per this long. */
	public static final long CALL_INTERVAL_MILLIS = 60_000;
	/** A party joins a battle when it is within this of the battle centre. */
	public static final double JOIN_RANGE = 2000;
	/** Two parties start a battle when they are within this of each other. */
	public static final double START_RANGE = 1500;
	/** The rally point is this far behind the hold point, away from the enemy. */
	public static final double RALLY_DISTANCE = 1200;
	/** A party is "at the rally point" when its centre is within this of it. */
	public static final double RALLY_SLACK = 300;
	/** Melee reach assumed for an enemy with no better reading. */
	public static final double DEFAULT_MELEE_REACH = 100;
	/** A front-band melee fighter within this of the focus takes the focus; further away it takes the nearest enemy in front of it. */
	public static final double OFF_FOCUS_RANGE = 300;
	/** Boldness the clan temperaments give (positive = bolder, see {@link StanceInput#temperamentShift}). */
	public static final double PEACEFUL_SHIFT = -0.10;
	public static final double AGGRESSIVE_SHIFT = 0.05;
	public static final double BLOODTHIRSTY_SHIFT = 0.15;

	/** Window the runtime uses for dealt/healed output, seconds (DPS = damage / this). */
	public static final double OUTPUT_WINDOW_SECONDS = 10.0;
	/** A focus further than this from our dealers' centre is dropped. */
	public static final double FOCUS_LOSE_RANGE = 1200;
	/** A challenger must score this much better (30% lower) than the current focus to replace it. */
	public static final double FOCUS_SWITCH_MARGIN = 0.30;
	/** Enemy healers within this of a target count as healing it. */
	public static final double HEAL_RANGE = 900;
	/** Time to kill used when healing >= damage; added to HP+CP so such targets still order sanely. */
	public static final double HUGE_TTK = 1.0e9;
	/** The out-healed check only applies once the target has been our focus this long (the HP 3 s ago is then ours). */
	public static final long OUT_HEALED_MIN_FOCUS_MILLIS = 3000;

	/** Mid band stands this much inside its own range. */
	public static final double MID_MARGIN = 100;
	/** Back band stands this far beyond the nearest enemy melee reach. */
	public static final double BACK_MARGIN = 300;
	/** A healer walking to a patient stays this far beyond every enemy's melee reach (a stride's room, less than the back band's margin). */
	public static final double HEALER_APPROACH_MARGIN = 100;
	/** One step of the healer's approach search, and how far inside the cast range it stops. */
	public static final double APPROACH_STEP = 50;
	/** A routing bot has no enemy this close: it may read a Scroll of Escape. */
	public static final double ROUT_ESCAPE_CLEARANCE = 900;
	/** SONG stands this much inside the edge of its song radius, measured from the front line. */
	public static final double SONG_EDGE_MARGIN = 50;
	/** Sideways spacing between bots in a band. */
	public static final double SPACING_BASE = 120;
	/** Spacing when the enemy has area-damage casters. */
	public static final double SPACING_AOE = 240;
	/** A bot within this of its slot does not move. */
	public static final double SLOT_SLACK = 60;

	/** A member with CP above this share of max CP is not healed (the CP soaks first). */
	public static final double CP_WAIT_SHARE = 0.25;
	/** Urgency under this is not worth a heal. */
	public static final double HEAL_MIN_URGENCY = 0.10;
	/** Group heal when at least this many party members are under the support-band percent. */
	public static final int GROUP_HEAL_MIN_MEMBERS = 3;
	/** Recharge goes to a healer under this MP share. */
	public static final double RECHARGE_MP_SHARE = 0.40;
	/** Rez only while no party ally is under this HP share. */
	public static final double REZ_ALLY_HP_SHARE = 0.50;
	/** Rez only when no enemy is within this of the body. */
	public static final double REZ_ENEMY_CLEAR_RANGE = 600;

	/** A peel is released when the threat is further than this from our back band. */
	public static final double PEEL_RELEASE_RANGE = 900;

	/** A side with nobody standing within this of the battle centre is "empty". */
	public static final double BATTLE_RADIUS = 2000;
	/** Empty this long ends the battle. */
	public static final long EMPTY_END_MILLIS = 60_000;
	/** Default battle time cap (the runtime reads the real one from config). */
	public static final long DEFAULT_CAP_MILLIS = 20 * 60_000L;
	/** {@link #emptySince} value meaning "not empty". */
	public static final long NOT_EMPTY = -1;

	// ---------------------------------------------------------------- types

	public enum Role
	{
		TANK(Band.FRONT, false),
		MELEE(Band.FRONT, true),
		/** Treated as MELEE for now. */
		DAGGER(Band.FRONT, true),
		SONG(Band.FRONT, false),
		ARCHER(Band.MID, true),
		NUKER(Band.MID, true),
		HEALER(Band.BACK, false),
		BUFFER(Band.BACK, false);

		private final Band _band;
		private final boolean _dealer;

		Role(Band band, boolean dealer)
		{
			_band = band;
			_dealer = dealer;
		}

		public Band band()
		{
			return _band;
		}

		/** Counted as one of the party's damage dealers (focus reach, effective DPS). */
		public boolean isDealer()
		{
			return _dealer;
		}

		/** Melee roles peel and block (TANK, MELEE, DAGGER). */
		public boolean isMelee()
		{
			return (this == TANK) || (this == MELEE) || (this == DAGGER);
		}
	}

	public enum Band
	{
		FRONT,
		MID,
		BACK
	}

	public enum Stance
	{
		ENGAGE,
		HOLD,
		FALL_BACK,
		REGROUP,
		ROUT
	}

	public enum CcKind
	{
		SLEEP(true),
		ROOT(false),
		STUN(false),
		SILENCE(false);

		private final boolean _breaksOnDamage;

		CcKind(boolean breaksOnDamage)
		{
			_breaksOnDamage = breaksOnDamage;
		}

		public boolean breaksOnDamage()
		{
			return _breaksOnDamage;
		}
	}

	/** One fighter's snapshot for a tick. {@code magic} is whether its damage is magic; {@code targetId} 0 = none. */
	public record Fighter(int id, int side, int party, Role role, double x, double y, double hp, double maxHp, double cp, double maxCp, double mp, double maxMp, double pDef, double mDef, boolean magic, int targetId, boolean casting, boolean dead, boolean invulnerable, double damageDealt10s, double healingDone10s, double damageTaken3s, double hpCp3sAgo)
	{
		public boolean standing()
		{
			return !dead;
		}

		public double hpCp()
		{
			return hp + cp;
		}

		public double hpShare()
		{
			return maxHp > 0 ? hp / maxHp : 0;
		}

		public double mpShare()
		{
			return maxMp > 0 ? mp / maxMp : 1;
		}

		public double dps()
		{
			return damageDealt10s / OUTPUT_WINDOW_SECONDS;
		}

		public double distanceTo(double ox, double oy)
		{
			return Math.hypot(x - ox, y - oy);
		}
	}

	/** Everything {@link #nextStance} needs. {@code current} null = HOLD. */
	public record StanceInput(Stance current, double ownStrength, double enemyStrength, double temperamentShift, boolean healersDownOrDry, boolean atRallyPoint, double avgHpShare, long regroupMillis, int standing, int startingCount)
	{
	}

	// ---------------------------------------------------------------- 2. strength and stance

	/** @param temperament the living clan's war temperament name (PEACEFUL, AGGRESSIVE, BLOODTHIRSTY) @return the stance shift for it; 0 for any other */
	public static double temperamentShift(String temperament)
	{
		if (temperament == null)
		{
			return 0;
		}
		switch (temperament)
		{
			case "PEACEFUL":
			{
				return PEACEFUL_SHIFT;
			}
			case "AGGRESSIVE":
			{
				return AGGRESSIVE_SHIFT;
			}
			case "BLOODTHIRSTY":
			{
				return BLOODTHIRSTY_SHIFT;
			}
			default:
			{
				return 0;
			}
		}
	}

	/** A player's party-chat order for his party's stance: a whole-line "push" (ENGAGE), "hold" (HOLD) or "fall back" (FALL_BACK); null for any other line. */
	public static Stance parseOrder(String line)
	{
		if (line == null)
		{
			return null;
		}
		switch (line.toLowerCase().trim().replaceAll("\\s+", " "))
		{
			case "push":
			{
				return Stance.ENGAGE;
			}
			case "hold":
			{
				return Stance.HOLD;
			}
			case "fall back":
			{
				return Stance.FALL_BACK;
			}
			default:
			{
				return null;
			}
		}
	}

	/** Lanchester square: (sum of DPS) x (sum of HP + CP) over the standing fighters. */
	public static double strength(List<Fighter> side)
	{
		double dps = 0;
		double pool = 0;
		for (Fighter f : side)
		{
			if (f.standing())
			{
				dps += f.dps();
				pool += f.hpCp();
			}
		}
		return dps * pool;
	}

	/** The commander never routs a party a real player leads (the player decides when to leave): a ROUT becomes FALL_BACK for it. */
	public static Stance commanderStance(Stance next, boolean playerLed)
	{
		return (playerLed && (next == Stance.ROUT)) ? Stance.FALL_BACK : next;
	}

	/** DPS from stats, for the start of a battle: hits (or casts) per second x damage per hit against the target defense. */
	public static double estimatedDps(double attack, double attacksPerSecond, double targetDefense)
	{
		return (attack * DAMAGE_FACTOR / Math.max(1, targetDefense)) * attacksPerSecond;
	}

	/** Damage of one magic cast, from the server's own formula (Formulas.calcMagicDam): 91 x sqrt(M.Atk) x skill power / M.Def. */
	public static double estimatedCastDamage(double mAtk, double skillPower, double targetMDef)
	{
		return (91 * Math.sqrt(Math.max(0, mAtk)) * skillPower) / Math.max(1, targetMDef);
	}

	/** Seconds one cast cycle takes: the skill is used again when both its cast time and its reuse are over (the reuse runs from the start of the cast). */
	public static double castCycleSeconds(double castMillis, double reuseMillis)
	{
		return Math.max(1, Math.max(castMillis, reuseMillis)) / 1000.0;
	}

	/**
	 * The target of a front-band melee fighter that is not peeling: the focus when it is within {@link #OFF_FOCUS_RANGE}, else the nearest standing
	 * enemy in front of it (in the half of the field toward the enemy, {@code faceX/faceY} pointing at the enemy), else the focus.
	 * @param focus the party's focus, may be null
	 * @return the enemy's object id, 0 = none
	 */
	public static int pickMeleeTarget(Fighter self, Fighter focus, List<Fighter> enemies, double faceX, double faceY)
	{
		if ((focus != null) && focus.standing() && !focus.invulnerable() && (self.distanceTo(focus.x(), focus.y()) <= OFF_FOCUS_RANGE))
		{
			return focus.id();
		}
		int best = 0;
		double bestDistance = Double.MAX_VALUE;
		for (Fighter e : enemies)
		{
			if (!e.standing() || e.invulnerable() || ((((e.x() - self.x()) * faceX) + ((e.y() - self.y()) * faceY)) <= 0))
			{
				continue;
			}
			final double d = self.distanceTo(e.x(), e.y());
			if (d < bestDistance)
			{
				bestDistance = d;
				best = e.id();
			}
		}
		return (best != 0) ? best : ((focus != null) ? focus.id() : 0);
	}

	/** Own/enemy strength; a side with nothing left against an enemy with nothing is 1. */
	public static double ratio(double own, double enemy)
	{
		if (enemy <= 0)
		{
			return own > 0 ? Double.MAX_VALUE : 1;
		}
		return own / enemy;
	}

	/** True when the party has healers and every one is dead or under {@link #HEALER_LOW_MP_SHARE} MP. */
	public static boolean healersDownOrDry(List<Fighter> party)
	{
		boolean any = false;
		for (Fighter f : party)
		{
			if (f.role() != Role.HEALER)
			{
				continue;
			}
			any = true;
			if (f.standing() && (f.mpShare() >= HEALER_LOW_MP_SHARE))
			{
				return false;
			}
		}
		return any;
	}

	public static Stance nextStance(StanceInput in)
	{
		final Stance cur = in.current() == null ? Stance.HOLD : in.current();
		if (cur == Stance.ROUT)
		{
			return Stance.ROUT; // final
		}
		if ((in.startingCount() > 0) && (in.standing() < (in.startingCount() * ROUT_STANDING_SHARE)))
		{
			return Stance.ROUT;
		}
		final double shift = Math.max(-MAX_TEMPERAMENT_SHIFT, Math.min(MAX_TEMPERAMENT_SHIFT, in.temperamentShift()));
		final double engage = ENGAGE_LINE - shift;
		final double fallBack = FALL_BACK_LINE - shift;
		final double ratio = ratio(in.ownStrength(), in.enemyStrength());
		switch (cur)
		{
			case FALL_BACK:
			{
				return in.atRallyPoint() ? Stance.REGROUP : Stance.FALL_BACK;
			}
			case REGROUP:
			{
				if (in.regroupMillis() >= REGROUP_LIMIT_MILLIS)
				{
					// At the limit: strong enough engages, an even fight rejoins the line, weaker routs.
					return ratio >= engage ? Stance.ENGAGE : (ratio >= fallBack ? Stance.HOLD : Stance.ROUT);
				}
				return ((ratio >= engage) && (in.avgHpShare() > REGROUP_HEALED_SHARE)) ? Stance.ENGAGE : Stance.REGROUP;
			}
			default:
			{
				if ((ratio < fallBack) || (in.healersDownOrDry() && (ratio < engage)))
				{
					return Stance.FALL_BACK;
				}
				return ratio >= engage ? Stance.ENGAGE : Stance.HOLD;
			}
		}
	}

	// ---------------------------------------------------------------- 3. focus target

	/** Effective DPS of one dealer on a target: its DPS x (enemy average defense of its damage type / target's defense). */
	public static double effectiveDps(Fighter dealer, Fighter target, double avgPDef, double avgMDef)
	{
		final double avg = dealer.magic() ? avgMDef : avgPDef;
		final double def = dealer.magic() ? target.mDef() : target.pDef();
		return dealer.dps() * (avg / Math.max(1, def));
	}

	/** Seconds to kill, or {@link #HUGE_TTK} plus the pool when healing reaching it is at least our damage. */
	public static double timeToKill(Fighter target, double damagePerSecond, double healingPerSecond)
	{
		final double net = damagePerSecond - healingPerSecond;
		return net <= 0 ? HUGE_TTK + target.hpCp() : target.hpCp() / net;
	}

	/**
	 * Focus score (lower is better) of {@code target}.
	 * @param dealers our standing dealers
	 * @param enemies all enemies (standing ones are used for averages, healers and shares)
	 */
	public static double focusScore(Fighter target, List<Fighter> dealers, List<Fighter> enemies)
	{
		double pSum = 0;
		double mSum = 0;
		int n = 0;
		double output = 0;
		for (Fighter e : enemies)
		{
			if (e.standing())
			{
				pSum += e.pDef();
				mSum += e.mDef();
				n++;
				output += e.damageDealt10s() + e.healingDone10s();
			}
		}
		if (n == 0)
		{
			return HUGE_TTK;
		}
		double dps = 0;
		for (Fighter d : dealers)
		{
			dps += effectiveDps(d, target, pSum / n, mSum / n);
		}
		double healing = 0;
		for (Fighter e : enemies)
		{
			if (e.standing() && (e.role() == Role.HEALER) && (e.distanceTo(target.x(), target.y()) <= HEAL_RANGE))
			{
				healing += e.healingDone10s() / OUTPUT_WINDOW_SECONDS;
			}
		}
		final double share = output > 0 ? (target.damageDealt10s() + target.healingDone10s()) / output : 0;
		return timeToKill(target, dps, healing) / (1 + share);
	}

	/**
	 * Picks the party's focus.
	 * @param dealers our standing dealers (role isDealer)
	 * @param reachById per dealer object id, the range it can hit from (attack/cast range); a missing id counts as 0
	 * @param enemies every enemy snapshot
	 * @param currentFocusId the current focus's object id, 0 = none
	 * @param currentFocusMillis how long the current focus has been the focus
	 * @return the focus object id, or 0 when no enemy is reachable by at least half of the dealers
	 */
	public static int chooseFocus(List<Fighter> dealers, Map<Integer, Double> reachById, List<Fighter> enemies, int currentFocusId, long currentFocusMillis)
	{
		if (dealers.isEmpty())
		{
			return 0;
		}
		double cx = 0;
		double cy = 0;
		for (Fighter d : dealers)
		{
			cx += d.x();
			cy += d.y();
		}
		cx /= dealers.size();
		cy /= dealers.size();

		Fighter current = null;
		Fighter best = null;
		double bestScore = Double.MAX_VALUE;
		for (Fighter e : enemies)
		{
			if (!e.standing() || e.invulnerable())
			{
				continue;
			}
			final boolean isCurrent = e.id() == currentFocusId;
			if (isCurrent)
			{
				current = e;
				if (e.distanceTo(cx, cy) > FOCUS_LOSE_RANGE)
				{
					current = null; // lost: out of the running this tick
					continue;
				}
			}
			// Out-healed focus: drop it from the running (the next best takes over).
			if (isCurrent && (currentFocusMillis >= OUT_HEALED_MIN_FOCUS_MILLIS) && (e.damageTaken3s() > 0) && (e.hpCp() >= e.hpCp3sAgo()))
			{
				current = null;
				continue;
			}
			int reached = 0;
			for (Fighter d : dealers)
			{
				if (d.distanceTo(e.x(), e.y()) <= reachById.getOrDefault(d.id(), 0.0))
				{
					reached++;
				}
			}
			if ((reached * 2) < dealers.size())
			{
				continue;
			}
			final double score = focusScore(e, dealers, enemies);
			if (score < bestScore)
			{
				bestScore = score;
				best = e;
			}
		}
		if (current != null)
		{
			final double currentScore = focusScore(current, dealers, enemies);
			if ((best == null) || (bestScore >= (currentScore * (1 - FOCUS_SWITCH_MARGIN))))
			{
				return current.id();
			}
		}
		return best == null ? 0 : best.id();
	}

	// ---------------------------------------------------------------- 4. bands and slots

	/**
	 * Desired distance from the enemy. FRONT = own attack range; MID = own range minus {@link #MID_MARGIN}; BACK =
	 * nearest enemy melee reach + {@link #BACK_MARGIN}; SONG = own range (the front line) + song radius - {@link #SONG_EDGE_MARGIN}.
	 */
	public static double desiredDistance(Role role, double ownRange, double nearestEnemyMeleeReach, double songRadius)
	{
		if (role == Role.SONG)
		{
			return ownRange + Math.max(0, songRadius - SONG_EDGE_MARGIN);
		}
		switch (role.band())
		{
			case FRONT:
			{
				return ownRange;
			}
			case MID:
			{
				return Math.max(0, ownRange - MID_MARGIN);
			}
			default:
			{
				return nearestEnemyMeleeReach + BACK_MARGIN;
			}
		}
	}

	/** Sideways spacing: {@link #SPACING_BASE}, or {@link #SPACING_AOE} when the enemy has area-damage casters. */
	public static double spacing(int enemyAoeCasters)
	{
		return enemyAoeCasters > 0 ? SPACING_AOE : SPACING_BASE;
	}

	/**
	 * Slot for bot {@code index} of {@code count} in a band: {@code distance} back from the enemy front centre
	 * (anchor) along the line from the enemy to us, spread sideways and centred.
	 * @param anchorX the enemy front's centre
	 * @param facingX the facing, from our side toward the enemy front's centre (any length; zero = +x)
	 * @param distance the band's {@link #desiredDistance}
	 */
	public static double[] slotPosition(double anchorX, double anchorY, double facingX, double facingY, double distance, int index, int count, double spacing)
	{
		double len = Math.hypot(facingX, facingY);
		double fx = 1;
		double fy = 0;
		if (len > 1e-9)
		{
			fx = facingX / len;
			fy = facingY / len;
		}
		final double offset = (index - ((count - 1) / 2.0)) * spacing;
		return new double[]
		{
			anchorX - (fx * distance) + (-fy * offset),
			anchorY - (fy * distance) + (fx * offset)
		};
	}

	/** Move only when outside the slack and not mid-cast. */
	public static boolean shouldMove(double distanceToSlot, boolean casting)
	{
		return !casting && (distanceToSlot > SLOT_SLACK);
	}

	/** What a war fighter does with its movement and weapon this tick. */
	public enum FightAction
	{
		/** Attack the target (a healer only swings at what is on top of it). */
		FIGHT,
		/** Walk to the slot (the band slot, or the rally point while falling back). */
		TO_SLOT,
		/** Stay where it is: no target to fight and already on the slot. */
		STAND
	}

	/**
	 * The war fighter's decision for a tick, once healing, rez and crowd control are done. A band that does not chase (MID, BACK, a healer) fights only a
	 * target already in reach, else it holds its slot; the front band and a peeler chase, except in HOLD, which never chases past the slot. FALL_BACK
	 * and REGROUP fight back only when hit. ROUT is walked by the loop itself, so it stands here.
	 * @param healerEnemyClose a healer with nothing to heal fights an enemy this close
	 */
	public static FightAction fightAction(Stance stance, Band band, boolean peel, boolean healer, boolean hasTarget, boolean targetInReach, boolean hasSlot, double slotDistance, boolean casting, boolean hitRecently, boolean healerEnemyClose)
	{
		if (stance == Stance.ROUT)
		{
			return FightAction.STAND;
		}
		final boolean toSlot = hasSlot && shouldMove(slotDistance, casting);
		final FightAction slot = toSlot ? FightAction.TO_SLOT : FightAction.STAND;
		if ((stance == Stance.FALL_BACK) || (stance == Stance.REGROUP))
		{
			return (!healer && hasTarget && hitRecently) ? FightAction.FIGHT : slot;
		}
		if (healer)
		{
			return (hasTarget && healerEnemyClose) ? FightAction.FIGHT : slot;
		}
		if (!hasTarget)
		{
			return slot;
		}
		final boolean chases = peel || (band == Band.FRONT);
		if (chases && (stance != Stance.HOLD))
		{
			return FightAction.FIGHT;
		}
		return targetInReach ? FightAction.FIGHT : slot;
	}

	// ---------------------------------------------------------------- 5. healer triage

	/** Missing HP share + damage taken over 3 s / max HP. */
	public static double urgency(Fighter f)
	{
		return (1 - f.hpShare()) + (f.maxHp() > 0 ? f.damageTaken3s() / f.maxHp() : 0);
	}

	/** A member with CP above {@link #CP_WAIT_SHARE} waits: CP is not healed. */
	public static boolean waitsForCp(Fighter f)
	{
		return (f.maxCp() > 0) && ((f.cp() / f.maxCp()) > CP_WAIT_SHARE);
	}

	/** Most urgent healable member of the party first, else of the side; 0 = nobody needs a heal. */
	public static int pickHealTarget(List<Fighter> party, List<Fighter> side)
	{
		final int inParty = mostUrgent(party);
		return inParty != 0 ? inParty : mostUrgent(side);
	}

	private static int mostUrgent(List<Fighter> list)
	{
		int id = 0;
		double best = HEAL_MIN_URGENCY;
		for (Fighter f : list)
		{
			if (!f.standing() || f.invulnerable() || waitsForCp(f))
			{
				continue;
			}
			final double u = urgency(f);
			if (u > best)
			{
				best = u;
				id = f.id();
			}
		}
		return id;
	}

	/**
	 * Where a healer stands to reach a patient that is out of cast range: the farthest point along the line from the healer toward the patient
	 * that is still at least {@code meleeReach + HEALER_APPROACH_MARGIN} from every standing enemy, stopping at the first point inside {@code castRange}
	 * of the patient. Null when the healer cannot get any closer safely (or is already in range).
	 * @param castRange the heal's cast range (plus the caster's radius)
	 * @param meleeReach the longest melee reach among the enemies
	 */
	public static double[] approachPoint(double healerX, double healerY, double patientX, double patientY, double castRange, double meleeReach, List<Fighter> enemies)
	{
		final double total = Math.hypot(patientX - healerX, patientY - healerY);
		if (total <= castRange)
		{
			return null;
		}
		final double ux = (patientX - healerX) / total;
		final double uy = (patientY - healerY) / total;
		final double safe = meleeReach + HEALER_APPROACH_MARGIN;
		double[] last = null;
		for (double d = APPROACH_STEP; d <= total; d += APPROACH_STEP)
		{
			final double x = healerX + (ux * d);
			final double y = healerY + (uy * d);
			for (Fighter e : enemies)
			{
				if (e.standing() && (e.distanceTo(x, y) < safe))
				{
					return last;
				}
			}
			last = new double[]
			{
				x,
				y
			};
			if (Math.hypot(patientX - x, patientY - y) <= castRange)
			{
				return last;
			}
		}
		return last;
	}

	/**
	 * Where a routing bot walks: {@code step} away from the enemy's centre, along the line from the centre through the bot (+x when they coincide).
	 */
	public static double[] routPoint(double botX, double botY, double enemyCx, double enemyCy, double step)
	{
		double dx = botX - enemyCx;
		double dy = botY - enemyCy;
		final double length = Math.hypot(dx, dy);
		if (length < 1e-9)
		{
			dx = 1;
			dy = 0;
		}
		else
		{
			dx /= length;
			dy /= length;
		}
		return new double[]
		{
			botX + (dx * step),
			botY + (dy * step)
		};
	}

	/** Whether any standing enemy is within {@code range} of the point. */
	public static boolean enemyWithin(List<Fighter> enemies, double x, double y, double range)
	{
		for (Fighter e : enemies)
		{
			if (e.standing() && (e.distanceTo(x, y) <= range))
			{
				return true;
			}
		}
		return false;
	}

	/** The standing enemies' centre as {x, y}; null when none stand. */
	public static double[] centre(List<Fighter> enemies)
	{
		double x = 0;
		double y = 0;
		int n = 0;
		for (Fighter e : enemies)
		{
			if (e.standing())
			{
				x += e.x();
				y += e.y();
				n++;
			}
		}
		return (n == 0) ? null : new double[]
		{
			x / n,
			y / n
		};
	}

	/** Group heal when at least {@link #GROUP_HEAL_MIN_MEMBERS} standing party members are under the percent. */
	public static boolean groupHeal(List<Fighter> party, int supportBandPercent)
	{
		int n = 0;
		for (Fighter f : party)
		{
			if (f.standing() && ((f.hpShare() * 100) < supportBandPercent))
			{
				n++;
			}
		}
		return n >= GROUP_HEAL_MIN_MEMBERS;
	}

	/** The healer with the lowest MP share under {@link #RECHARGE_MP_SHARE}; 0 = none. */
	public static int rechargeTarget(List<Fighter> party)
	{
		int id = 0;
		double best = RECHARGE_MP_SHARE;
		for (Fighter f : party)
		{
			if (f.standing() && (f.role() == Role.HEALER) && (f.maxMp() > 0) && (f.mpShare() < best))
			{
				best = f.mpShare();
				id = f.id();
			}
		}
		return id;
	}

	// ---------------------------------------------------------------- 6. resurrection

	/** May rez when no standing ally is under {@link #REZ_ALLY_HP_SHARE} HP and no enemy is within {@link #REZ_ENEMY_CLEAR_RANGE} of the body. */
	public static boolean mayResurrect(List<Fighter> partyAllies, List<Fighter> enemies, double bodyX, double bodyY)
	{
		for (Fighter a : partyAllies)
		{
			if (a.standing() && (a.hpShare() < REZ_ALLY_HP_SHARE))
			{
				return false;
			}
		}
		for (Fighter e : enemies)
		{
			if (e.standing() && (e.distanceTo(bodyX, bodyY) <= REZ_ENEMY_CLEAR_RANGE))
			{
				return false;
			}
		}
		return true;
	}

	// ---------------------------------------------------------------- 7. CC

	/** Atomic CC claims, modelled on PhantomBuffReservations: a claim held by another caster blocks until it expires. */
	public static final class CcClaims
	{
		private static final int PRUNE_THRESHOLD = 1024;
		private final ConcurrentHashMap<Long, long[]> _claims = new ConcurrentHashMap<>();

		public static long key(int side, int targetId, CcKind kind)
		{
			return ((long) targetId << 32) | ((long) (side & 0xFFFFFF) << 8) | kind.ordinal();
		}

		/** @return true if the caster holds the claim now (free, expired or its own); false if another caster holds it */
		public boolean claim(int side, int targetId, CcKind kind, long nowMillis, int casterId, long holdMillis)
		{
			final boolean[] granted =
			{
				false
			};
			_claims.compute(key(side, targetId, kind), (k, cur) ->
			{
				if ((cur != null) && (cur[0] > nowMillis) && (cur[1] != casterId))
				{
					return cur;
				}
				granted[0] = true;
				return new long[]
				{
					nowMillis + holdMillis,
					casterId
				};
			});
			if (_claims.size() > PRUNE_THRESHOLD)
			{
				_claims.values().removeIf(v -> v[0] <= nowMillis);
			}
			return granted[0];
		}

		/** Read-only: does a different caster hold a live claim of any kind on the target? */
		public boolean isHeldByOther(int side, int targetId, CcKind kind, long nowMillis, int askerId)
		{
			final long[] cur = _claims.get(key(side, targetId, kind));
			return (cur != null) && (cur[0] > nowMillis) && (cur[1] != askerId);
		}

		public void release(int side, int targetId, CcKind kind, int casterId)
		{
			_claims.computeIfPresent(key(side, targetId, kind), (k, cur) -> cur[1] == casterId ? null : cur);
		}

		public int size()
		{
			return _claims.size();
		}
	}

	/**
	 * CC target: never a break-on-damage kind on the focus; enemy healers first, then enemies targeting one of our
	 * back band; skips targets {@code claimedByOther} says are taken. Within a tier the highest output wins. 0 = none.
	 * @param ourBackIds object ids of our BACK band members
	 */
	public static int pickCcTarget(List<Fighter> enemies, int focusId, Set<Integer> ourBackIds, CcKind kind, IntPredicate claimedByOther)
	{
		int healer = 0;
		double healerOut = -1;
		int threat = 0;
		double threatOut = -1;
		for (Fighter e : enemies)
		{
			if (!e.standing() || e.invulnerable() || claimedByOther.test(e.id()) || (kind.breaksOnDamage() && (e.id() == focusId)))
			{
				continue;
			}
			final double out = e.damageDealt10s() + e.healingDone10s();
			if ((e.role() == Role.HEALER) && (out > healerOut))
			{
				healerOut = out;
				healer = e.id();
			}
			else if (ourBackIds.contains(e.targetId()) && (out > threatOut))
			{
				threatOut = out;
				threat = e.id();
			}
		}
		return healer != 0 ? healer : threat;
	}

	// ---------------------------------------------------------------- 8. peeling

	/** Standing enemies whose current target is in our BACK band. */
	public static List<Fighter> threats(List<Fighter> enemies, List<Fighter> ourBack)
	{
		final List<Fighter> out = new ArrayList<>();
		for (Fighter e : enemies)
		{
			if (e.standing() && (e.targetId() != 0) && isIn(ourBack, e.targetId()))
			{
				out.add(e);
			}
		}
		return out;
	}

	/**
	 * Peeler for one threat: a tank with a taunt first, else the nearest melee; ranged never peel.
	 * @param ourFighters our standing fighters
	 * @param busyPeelerIds fighters already peeling another threat (one peeler per threat, one threat per peeler)
	 * @param tauntIds fighters (tanks) that have a taunt skill
	 * @return the peeler's object id, 0 = none
	 */
	public static int pickPeeler(Fighter threat, List<Fighter> ourFighters, Set<Integer> busyPeelerIds, Set<Integer> tauntIds)
	{
		int taunter = 0;
		double taunterDist = Double.MAX_VALUE;
		int melee = 0;
		double meleeDist = Double.MAX_VALUE;
		for (Fighter f : ourFighters)
		{
			if (!f.standing() || !f.role().isMelee() || busyPeelerIds.contains(f.id()))
			{
				continue;
			}
			final double d = f.distanceTo(threat.x(), threat.y());
			if ((f.role() == Role.TANK) && tauntIds.contains(f.id()) && (d < taunterDist))
			{
				taunterDist = d;
				taunter = f.id();
			}
			if (d < meleeDist)
			{
				meleeDist = d;
				melee = f.id();
			}
		}
		return taunter != 0 ? taunter : melee;
	}

	/**
	 * Release a peel when the threat is gone (null or dead), switched to a target outside our back band, or is
	 * further than {@link #PEEL_RELEASE_RANGE} from every back member.
	 */
	public static boolean shouldReleasePeel(Fighter threatNow, List<Fighter> ourBack)
	{
		if ((threatNow == null) || !threatNow.standing() || !isIn(ourBack, threatNow.targetId()))
		{
			return true;
		}
		double nearest = Double.MAX_VALUE;
		for (Fighter b : ourBack)
		{
			nearest = Math.min(nearest, b.distanceTo(threatNow.x(), threatNow.y()));
		}
		return nearest > PEEL_RELEASE_RANGE;
	}

	private static boolean isIn(List<Fighter> list, int id)
	{
		for (Fighter f : list)
		{
			if (f.id() == id)
			{
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- 9b. releasing fighters early

	/** A body further than this from its retreating party's standing centre cannot be reached by a rez. */
	public static final double REZ_REACH = 900;
	/** A routed party's members are released this long after the rout began at the latest. */
	public static final long ROUT_RELEASE_MILLIS = 30_000;

	/**
	 * A dead fighter lies for a rez only while its side holds or regroups near it: it is released when its party routs, when its party retreats
	 * (FALL_BACK or REGROUP) and the body is further than {@link #REZ_REACH} from the party's standing centre, or when its side has nobody standing who knows Resurrection.
	 */
	public static boolean shouldReleaseDead(Stance partyStance, double bodyDistanceToPartyCentre, boolean sideHasResurrector)
	{
		if (!sideHasResurrector || (partyStance == Stance.ROUT))
		{
			return true;
		}
		return ((partyStance == Stance.FALL_BACK) || (partyStance == Stance.REGROUP)) && (bodyDistanceToPartyCentre > REZ_REACH);
	}

	/** A routed party's member is released once it is beyond {@link #BATTLE_RADIUS} of the battle centre, or {@link #ROUT_RELEASE_MILLIS} after the rout began. */
	public static boolean shouldReleaseRouted(long nowMillis, long routSinceMillis, double distanceToBattleCentre)
	{
		return (distanceToBattleCentre > BATTLE_RADIUS) || ((nowMillis - routSinceMillis) >= ROUT_RELEASE_MILLIS);
	}

	// ---------------------------------------------------------------- 10. output history

	/** Amounts recorded with their time, summed over a trailing window; thread-safe (damage events come from game threads, the tick reads). */
	public static final class Window
	{
		private final java.util.ArrayDeque<long[]> _entries = new java.util.ArrayDeque<>();
		private final long _keepMillis;

		public Window(long keepMillis)
		{
			_keepMillis = keepMillis;
		}

		public synchronized void add(long nowMillis, double amount)
		{
			_entries.addLast(new long[]
			{
				nowMillis,
				Math.round(amount)
			});
			prune(nowMillis);
		}

		/** @return the sum of the amounts recorded in the last {@code windowMillis} */
		public synchronized double sum(long nowMillis, long windowMillis)
		{
			prune(nowMillis);
			double total = 0;
			for (long[] e : _entries)
			{
				if (e[0] > (nowMillis - windowMillis))
				{
					total += e[1];
				}
			}
			return total;
		}

		private void prune(long nowMillis)
		{
			while (!_entries.isEmpty() && (_entries.peekFirst()[0] <= (nowMillis - _keepMillis)))
			{
				_entries.removeFirst();
			}
		}
	}

	/** @return the median of the values (the mean of the middle two for an even count); 0 for none */
	public static long median(List<Long> values)
	{
		if (values.isEmpty())
		{
			return 0;
		}
		final List<Long> sorted = new ArrayList<>(values);
		java.util.Collections.sort(sorted);
		final int n = sorted.size();
		return (n % 2) == 1 ? sorted.get(n / 2) : (sorted.get((n / 2) - 1) + sorted.get(n / 2)) / 2;
	}

	// ---------------------------------------------------------------- 9. battle end

	/** Standing fighters within {@link #BATTLE_RADIUS} of the battle centre. */
	public static int standingWithinRadius(List<Fighter> side, double cx, double cy)
	{
		int n = 0;
		for (Fighter f : side)
		{
			if (f.standing() && (f.distanceTo(cx, cy) <= BATTLE_RADIUS))
			{
				n++;
			}
		}
		return n;
	}

	/** Tracks how long a side has been empty: {@link #NOT_EMPTY} while someone stands, else the time it first went empty. */
	public static long emptySince(long previousEmptySince, int standingWithinRadius, long nowMillis)
	{
		if (standingWithinRadius > 0)
		{
			return NOT_EMPTY;
		}
		return previousEmptySince == NOT_EMPTY ? nowMillis : previousEmptySince;
	}

	/** Over when either side has been empty for {@link #EMPTY_END_MILLIS}, or the battle is past the cap. */
	public static boolean isOver(long nowMillis, long startMillis, long capMillis, long sideAEmptySince, long sideBEmptySince)
	{
		if ((nowMillis - startMillis) >= capMillis)
		{
			return true;
		}
		return ((sideAEmptySince != NOT_EMPTY) && ((nowMillis - sideAEmptySince) >= EMPTY_END_MILLIS)) || ((sideBEmptySince != NOT_EMPTY) && ((nowMillis - sideBEmptySince) >= EMPTY_END_MILLIS));
	}
}
