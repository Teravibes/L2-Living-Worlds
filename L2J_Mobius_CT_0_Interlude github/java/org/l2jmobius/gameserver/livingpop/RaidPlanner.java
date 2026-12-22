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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Whether a team of cold bots can kill a raid boss, and the smallest team that can. A rough fight model, in the spirit of the
 * zone combat model: the team's damage against the boss's HP gives the length of the fight; the tank takes the boss's hits
 * and the healer heals, and the team wins when the tank outlasts the fight. Pure (no game types): the manager works out each
 * member's damage, HP and healing from the combat model and passes them in, so the standalone test lane covers it.
 */
public final class RaidPlanner
{
	/** The seat a member takes in the team. */
	public enum Seat
	{
		TANK, HEALER, BUFFER, DAMAGE
	}

	/**
	 * One kind of attack the boss's side makes besides the boss's own plain hits: a minion's hits, or a boss skill. Its damage is
	 * given as attack power in P.Atk terms (the number the plain hit formula divides by P.Def), so every attack is worked out the same way.
	 * @param power the attack power of one use (a minion's P.Atk; for a boss skill, P.Atk plus the skill's power, or the magic formula's equivalent)
	 * @param perSecond how many uses a second (a minion group counts all its minions)
	 * @param area true when every member is hit, false when it falls on the tank
	 * @param hp 0 for a skill, which the boss keeps using the whole fight; above 0 for minions, the HP of the group: the party kills them first
	 *            (it is added to the damage the party has to do) and the group only hits the tank until it is dead
	 * @param respawnSeconds for minions: how soon a killed one is back (its template's respawnTime, or the boss script's); 0 = never during the fight
	 * @param healPerSecond for minions that come back ({@code respawnSeconds} above 0): the HP a second the group heals the boss while it is up (its heal
	 *            skill's power over its cast time); for minions that do not: the HP a second it heals its side while it stands (until the party has cleared
	 *            it), on the boss's mana terms; for a strike
	 *            with no HP: the HP a second the boss's side is healed the whole fight (a defending clan's healers), at full strength for the
	 *            boss's {@code healSeconds} and a quarter of it after, as the team's healers
	 * @param magicPower magic attack power of one use besides {@code power}, in the same scale (the magic damage formula's 91 x sqrt(M.Atk) x power over
	 *            the plain hit's 70, Formulas.calcMagicDam), counted against each member's M.Def where {@code power} is counted against its P.Def
	 * @param areaPower for minions: the physical attack power a second of the group's area skills, which fall on every member (not only the tank) while
	 *            the group stands
	 * @param areaMagic for minions: the magic attack power a second of the group's area skills, against every member's M.Def, while it stands
	 */
	public record Strike(double power, double perSecond, boolean area, double hp, double respawnSeconds, double healPerSecond, double magicPower, double areaPower, double areaMagic)
	{
		/** No area skills on a minion group. */
		public Strike(double power, double perSecond, boolean area, double hp, double respawnSeconds, double healPerSecond, double magicPower)
		{
			this(power, perSecond, area, hp, respawnSeconds, healPerSecond, magicPower, 0.0, 0.0);
		}

		/** A skill: used the whole fight. */
		public Strike(double power, double perSecond, boolean area)
		{
			this(power, perSecond, area, 0.0, 0.0, 0.0, 0.0);
		}

		/** Minions that do not come back during the fight and do not heal. */
		public Strike(double power, double perSecond, boolean area, double hp)
		{
			this(power, perSecond, area, hp, 0.0, 0.0, 0.0);
		}

		/** Physical only. */
		public Strike(double power, double perSecond, boolean area, double hp, double respawnSeconds, double healPerSecond)
		{
			this(power, perSecond, area, hp, respawnSeconds, healPerSecond, 0.0);
		}
	}

	/**
	 * A raid boss as the fight sees it.
	 * @param id the npc id
	 * @param hp its HP
	 * @param pAtk its physical attack
	 * @param hitsPerSecond its attacks a second
	 * @param strikes its minions' hits and its damage skills (see {@link Strike})
	 * @param healSeconds how long its side's healers (the strikes' heals with no HP) heal at full strength before their mana is spent, {@code healTail} as much after
	 * @param magicFactor what a member's magic damage is worth against this side's HP, as a multiple of its physical damage (its HP is given in P.Def
	 *            terms; 1 when its M.Def stands to its P.Def as the target the members' damage was measured on)
	 * @param healTail the share of its side's heal left once their mana is spent (the team's healers' rule: a quarter)
	 */
	public record Boss(int id, double hp, double pAtk, double hitsPerSecond, List<Strike> strikes, double healSeconds, double magicFactor, double healTail)
	{
		/** Magic as physical, the team's healers' tail. */
		public Boss(int id, double hp, double pAtk, double hitsPerSecond, List<Strike> strikes, double healSeconds)
		{
			this(id, hp, pAtk, hitsPerSecond, strikes, healSeconds, 1.0, 0.25);
		}

		/** A boss with no healers on its side. */
		public Boss(int id, double hp, double pAtk, double hitsPerSecond, List<Strike> strikes)
		{
			this(id, hp, pAtk, hitsPerSecond, strikes, 0.0);
		}

		/** A boss with plain hits only. */
		public Boss(int id, double hp, double pAtk, double hitsPerSecond)
		{
			this(id, hp, pAtk, hitsPerSecond, List.of());
		}
	}

	/**
	 * A rate that runs in two phases over a fight (cold sim 4.0's damage window): an opening burst while the bot's MP lasts, then the steady pace its
	 * regen pays for. A flat rate is a burst that never ends.
	 * @param burstSeconds how long the burst lasts (infinite: the whole fight)
	 * @param burstRate the rate a second during the burst
	 * @param steadyRate the rate a second after it
	 */
	public record Phase(double burstSeconds, double burstRate, double steadyRate)
	{
		/** @return a rate that does not change over the fight */
		public static Phase flat(double rate)
		{
			return new Phase(Double.POSITIVE_INFINITY, rate, rate);
		}

		/** @return the amount over the first {@code seconds} of the fight: the burst for min(seconds, burstSeconds), the steady rate for the rest */
		public double upTo(double seconds)
		{
			final double burst = Math.min(Math.max(0.0, seconds), burstSeconds);
			return (burstRate * burst) + (steadyRate * Math.max(0.0, seconds - burst));
		}

		/** @return both rates scaled by this multiple */
		public Phase times(double multiple)
		{
			return new Phase(burstSeconds, burstRate * multiple, steadyRate * multiple);
		}

		/** @return how many seconds it takes to reach this amount (infinite when the rates never get there) */
		public double timeTo(double amount)
		{
			if (amount <= 0.0)
			{
				return 0.0;
			}
			final double inBurst = burstRate * burstSeconds;
			if (amount <= inBurst)
			{
				return (burstRate <= 0.0) ? Double.POSITIVE_INFINITY : (amount / burstRate);
			}
			return (steadyRate <= 0.0) ? Double.POSITIVE_INFINITY : (burstSeconds + ((amount - inBurst) / steadyRate));
		}
	}

	/**
	 * Where a damage window's burst ends: the first sample whose MP is within {@code band} of the lowest MP of the window, once that lowest MP is
	 * down at the reserve floor (the bot could not pay its next cast and spend above the reserve: its MP ran out). A bot whose MP never got that low
	 * did not run out in the window.
	 * @param mps the bot's MP at each sample, in time order
	 * @param floor the MP it keeps in reserve
	 * @param band how far MP swings once it is out (one cast, one regen tick)
	 * @return the index of the sample the burst ends at, -1 when its MP never ran out
	 */
	public static int burstEnd(double[] mps, double floor, double band)
	{
		if (mps.length == 0)
		{
			return -1;
		}
		double min = Double.POSITIVE_INFINITY;
		for (double mp : mps)
		{
			min = Math.min(min, mp);
		}
		if (min > (floor + band))
		{
			return -1;
		}
		for (int i = 0; i < mps.length; i++)
		{
			if (mps[i] <= (min + band))
			{
				return i;
			}
		}
		return -1;
	}

	/**
	 * The share of the time a self buff is up when the bot recasts it as soon as it can: the server starts its reuse when the cast begins
	 * (Creature.beginCast), so one cast comes every max(reuse, cast time), and the buff holds for its abnormal time of that.
	 * @return the share, 0..1 (1: it is kept up the whole time)
	 */
	public static double uptimeShare(double abnormalMs, double reuseMs, double castMs)
	{
		final double cycle = cycleMs(reuseMs, castMs);
		return (cycle <= 0.0) ? 1.0 : Math.max(0.0, Math.min(1.0, abnormalMs / cycle));
	}

	/** @return the time between two casts of one skill cast as soon as it is ready: its reuse runs from the cast's start (Creature.beginCast), so max(reuse, cast time) */
	public static double cycleMs(double reuseMs, double castMs)
	{
		return Math.max(Math.max(0.0, reuseMs), Math.max(0.0, castMs));
	}

	/**
	 * A raid tank's potions, drunk one kind after another in the order given (the hot bot drinks the first kind it carries, in id order): one potion a
	 * reuse, each healing its HealOverTime power a second for its abnormal time, and no faster than that power a second (a new one replaces the one running).
	 * shortcut: the tank drinks one a reuse from the pull to the end (the solo hunter waits for 60% HP, ColdMatchup.potions), as the planner always
	 * counted raid potions (help a second while they last), and the kinds are one average rate over their time; upgrade by drinking only while the
	 * tank's net load would take it under the threshold.
	 * @param counts how many of each kind
	 * @param power each kind's heal a second
	 * @param seconds each kind's abnormal time
	 * @param reuse each kind's item reuse, seconds
	 * @return {HP a second while they last, how many seconds they last}
	 */
	public static double[] potions(long[] counts, double[] power, double[] seconds, double[] reuse)
	{
		double lasts = 0.0;
		double healed = 0.0;
		for (int i = 0; i < counts.length; i++)
		{
			if ((counts[i] <= 0) || (power[i] <= 0.0) || (reuse[i] <= 0.0))
			{
				continue;
			}
			final double time = counts[i] * reuse[i];
			lasts += time;
			healed += time * power[i] * (Math.min(seconds[i], reuse[i]) / reuse[i]);
		}
		return new double[]
		{
			(lasts <= 0.0) ? 0.0 : (healed / lasts),
			lasts
		};
	}

	/**
	 * @return how many of each kind a tank drinks over a fight this long ({@link #potions}): one a reuse from the first kind on, until the fight ends
	 *         or the potions do
	 */
	public static long[] drunk(long[] counts, double[] reuse, double fightSeconds)
	{
		final long[] out = new long[counts.length];
		double left = fightSeconds;
		for (int i = 0; (i < counts.length) && (left > 0.0); i++)
		{
			if ((counts[i] <= 0) || (reuse[i] <= 0.0))
			{
				continue;
			}
			out[i] = Math.min(counts[i], (long) Math.ceil((left / reuse[i]) - 1e-9));
			left -= out[i] * reuse[i];
		}
		return out;
	}

	/**
	 * A candidate for the team.
	 * @param id the bot
	 * @param seat the seat its class takes
	 * @param dps its damage a second against the boss with its shots, before buffs
	 * @param hp its HP
	 * @param pDef its P.Def
	 * @param healPerSecond the HP a second it heals (healers)
	 * @param buff the damage multiple its buffs give the team (buffers; 1 = none)
	 * @param plainDps its damage a second once its shots are used up
	 * @param shotSeconds how long its stock of shots lasts in a fight (infinite when it needs none)
	 * @param potionHps the HP a second it gives itself drinking potions
	 * @param potionSeconds how long its stock of potions lasts in a fight
	 * @param mDef its M.Def (magic strikes are counted against it)
	 * @param magicShare the share of its damage that is magic (against the target's M.Def; the rest against its P.Def)
	 * @param shotPhase on cold sim 4.0, its shot damage as burst and steady phases ({@code dps} is then the window's average); null: {@code dps} flat
	 * @param plainPhase the same for its plain damage; null: {@code plainDps} flat
	 */
	public record Member(long id, Seat seat, double dps, double hp, double pDef, double healPerSecond, double buff, double plainDps, double shotSeconds, double potionHps, double potionSeconds, double mDef, double magicShare, Phase shotPhase, Phase plainPhase)
	{
		/** Flat damage (2.0). */
		public Member(long id, Seat seat, double dps, double hp, double pDef, double healPerSecond, double buff, double plainDps, double shotSeconds, double potionHps, double potionSeconds, double mDef, double magicShare)
		{
			this(id, seat, dps, hp, pDef, healPerSecond, buff, plainDps, shotSeconds, potionHps, potionSeconds, mDef, magicShare, null, null);
		}

		/** All its damage physical, flat. */
		public Member(long id, Seat seat, double dps, double hp, double pDef, double healPerSecond, double buff, double plainDps, double shotSeconds, double potionHps, double potionSeconds, double mDef)
		{
			this(id, seat, dps, hp, pDef, healPerSecond, buff, plainDps, shotSeconds, potionHps, potionSeconds, mDef, 0.0);
		}

		/** Its damage in phases (4.0), its M.Def not known (magic counted against its P.Def), all physical. */
		public Member(long id, Seat seat, double dps, double hp, double pDef, double healPerSecond, double buff, double plainDps, double shotSeconds, double potionHps, double potionSeconds, Phase shotPhase, Phase plainPhase)
		{
			this(id, seat, dps, hp, pDef, healPerSecond, buff, plainDps, shotSeconds, potionHps, potionSeconds, pDef, 0.0, shotPhase, plainPhase);
		}

		/** A member with shots and no potions to count (always shot). */
		public Member(long id, Seat seat, double dps, double hp, double pDef, double healPerSecond, double buff)
		{
			this(id, seat, dps, hp, pDef, healPerSecond, buff, dps, Double.POSITIVE_INFINITY, 0.0, 0.0, pDef);
		}

		/** A member whose M.Def is not known: magic is counted against its P.Def. */
		public Member(long id, Seat seat, double dps, double hp, double pDef, double healPerSecond, double buff, double plainDps, double shotSeconds, double potionHps, double potionSeconds)
		{
			this(id, seat, dps, hp, pDef, healPerSecond, buff, plainDps, shotSeconds, potionHps, potionSeconds, pDef);
		}

		/** @return this member in another seat (FPC-849: a tank class without a shield or heavy armor deals damage in a live raid) */
		public Member withSeat(Seat value)
		{
			return new Member(id, value, dps, hp, pDef, healPerSecond, buff, plainDps, shotSeconds, potionHps, potionSeconds, mDef, magicShare, shotPhase, plainPhase);
		}

		/** @return this member with another M.Def */
		public Member withMDef(double value)
		{
			return new Member(id, seat, dps, hp, pDef, healPerSecond, buff, plainDps, shotSeconds, potionHps, potionSeconds, value, magicShare, shotPhase, plainPhase);
		}

		/** @return this member with another magic share of its damage */
		public Member withMagicShare(double share)
		{
			return new Member(id, seat, dps, hp, pDef, healPerSecond, buff, plainDps, shotSeconds, potionHps, potionSeconds, mDef, Math.max(0.0, Math.min(1.0, share)), shotPhase, plainPhase);
		}

		/** @return this member with its damage scaled (its magic share worth more or less against a side) */
		Member withDamage(double multiple)
		{
			return new Member(id, seat, dps * multiple, hp, pDef, healPerSecond, buff, plainDps * multiple, shotSeconds, potionHps, potionSeconds, mDef, magicShare, (shotPhase == null) ? null : shotPhase.times(multiple), (plainPhase == null) ? null : plainPhase.times(multiple));
		}

		/**
		 * @return this member starting a fight short of full MP: each damage phase's burst (measured from full MP) cut by the time its burst would have taken to
		 *         spend the MP it lacks ({@link Mana#lostSeconds}); a phase whose MP never ran out in the window gets {@code unmeasured} (its burst from the
		 *         share it has, {@link Mana#burstFrom}); flat members (2.0) as they are
		 */
		Member withBurstCut(double lost, double unmeasured)
		{
			if ((shotPhase == null) || (plainPhase == null) || (lost <= 0.0))
			{
				return this;
			}
			return new Member(id, seat, dps, hp, pDef, healPerSecond, buff, plainDps, shotSeconds, potionHps, potionSeconds, mDef, magicShare, cut(shotPhase, lost, unmeasured), cut(plainPhase, lost, unmeasured));
		}

		private static Phase cut(Phase phase, double lost, double unmeasured)
		{
			return new Phase(Double.isFinite(phase.burstSeconds()) ? Math.max(0.0, phase.burstSeconds() - lost) : unmeasured, phase.burstRate(), phase.steadyRate());
		}

		/** @return this member with its HP scaled (it starts a fight hurt) */
		Member withHpShare(double share)
		{
			return new Member(id, seat, dps, hp * share, pDef, healPerSecond, buff, plainDps, shotSeconds, potionHps, potionSeconds, mDef, magicShare, shotPhase, plainPhase);
		}

		/**
		 * @return the damage it does in this many seconds: with shots while they last, then without. With phases, the fight is one timeline: the
		 *         shot phase's damage up to when the shots run out, then the plain phase's from there on (the burst is spent by the clock, shots or not).
		 */
		public double damageIn(double seconds)
		{
			final double shot = Math.min(seconds, shotSeconds);
			if ((shotPhase == null) || (plainPhase == null))
			{
				return (dps * shot) + (plainDps * Math.max(0.0, seconds - shot));
			}
			return shotPhase.upTo(shot) + (plainPhase.upTo(seconds) - plainPhase.upTo(shot));
		}

		/** @return its damage a second over a fight this long (the average of its phases; flat members their {@code dps}) */
		public double dpsOver(double seconds)
		{
			return ((shotPhase == null) || (plainPhase == null) || !(seconds > 0.0) || Double.isInfinite(seconds)) ? dps : (damageIn(seconds) / seconds);
		}

		/** @return the share of a fight of this length that its potions cover */
		double potionShare(double fightSeconds)
		{
			return (potionHps <= 0.0) ? 0.0 : Math.max(0.0, Math.min(1.0, potionSeconds / fightSeconds));
		}
	}

	/**
	 * The outcome the model expects.
	 * @param members the team
	 * @param killSeconds how long the fight takes
	 * @param ratio how long the tank lasts over the fight
	 * @param winChance the chance the team wins
	 * @param tankSpent the share of the tank's HP the fight takes (1 when it falls)
	 * @param othersSpent the share of the other members' HP the fight takes (1 when they fall)
	 * @param damageGains each member's measured damage multiple (4.0), or null
	 * @param tankId the member who holds the boss (the only one who drinks potions on 4.0), 0 when it has none
	 * @param checks with {@link Params#checks}: the raid checks' numbers and which failed, for the log; null otherwise
	 */
	public record Team(List<Member> members, double killSeconds, double ratio, double winChance, double tankSpent, double othersSpent, List<Double> damageGains, long tankId, String checks)
	{
		/** No raid checks run (see {@link Params#checks}). */
		public Team(List<Member> members, double killSeconds, double ratio, double winChance, double tankSpent, double othersSpent, List<Double> damageGains, long tankId)
		{
			this(members, killSeconds, ratio, winChance, tankSpent, othersSpent, damageGains, tankId, null);
		}

		/** A fight whose HP spent is not known: the share the fight lasts over the time the team lasts; no per-member gains. */
		public Team(List<Member> members, double killSeconds, double ratio, double winChance)
		{
			this(members, killSeconds, ratio, winChance, spentOf(ratio), spentOf(ratio), null, 0L);
		}

		/** No per-member gains: one damage multiple for the whole team (2.0). */
		public Team(List<Member> members, double killSeconds, double ratio, double winChance, double tankSpent, double othersSpent)
		{
			this(members, killSeconds, ratio, winChance, tankSpent, othersSpent, null, 0L);
		}

		private static double spentOf(double ratio)
		{
			return (ratio <= 0.0) ? 1.0 : Math.min(1.0, 1.0 / ratio);
		}

		/** @return the member's damage a second with its own party's buffs (on 4.0, its measured gain and its phases over the planned kill time; else as planned unbuffed, the whole team's multiple being one number) */
		public double buffedDps(int index)
		{
			return members.get(index).dpsOver(killSeconds) * (((damageGains == null) || (index >= damageGains.size())) ? 1.0 : damageGains.get(index));
		}
	}

	/**
	 * Tuning.
	 * @param minSize the smallest raid party
	 * @param maxSize the largest
	 * @param minWinChance the win chance a team needs before it goes
	 * @param hitScale the damage formula's constant (70 x P.Atk over P.Def)
	 * @param burst a multiple on all the damage the party takes (1 = as modeled; the boss's skills and minions are in the model already)
	 * @param buffCap the most the team's buffers can multiply the damage (2.0 only: a host's measured gains, 4.0, are not capped)
	 * @param healSeconds how long a healer can heal at full strength before its mana is spent, after which it heals a quarter as much
	 * @param maxFightSeconds the longest fight the team keeps up (the boss's skills and the party's mana give out)
	 * @param skillSeconds the seconds between two uses of one boss skill (at least; a skill with a longer reuse waits that long)
	 * @param checks the raid checks (FPC-573): pass or fail instead of the win chance from how long the tank lasts, and the healers' heal from their
	 *            MP over the whole fight; null: the win chance and the healSeconds rule, as before (sieges, sepulchers, rifts)
	 */
	public record Params(int minSize, int maxSize, double minWinChance, double hitScale, double burst, double buffCap, double healSeconds, double maxFightSeconds, double skillSeconds, double clanWeight, Checks checks)
	{
		/** No raid checks. */
		public Params(int minSize, int maxSize, double minWinChance, double hitScale, double burst, double buffCap, double healSeconds, double maxFightSeconds, double skillSeconds, double clanWeight)
		{
			this(minSize, maxSize, minWinChance, hitScale, burst, buffCap, healSeconds, maxFightSeconds, skillSeconds, clanWeight, null);
		}

		/** No clan weighting. */
		public Params(int minSize, int maxSize, double minWinChance, double hitScale, double burst, double buffCap, double healSeconds, double maxFightSeconds, double skillSeconds)
		{
			this(minSize, maxSize, minWinChance, hitScale, burst, buffCap, healSeconds, maxFightSeconds, skillSeconds, 1.0);
		}

		public static Params defaults()
		{
			return new Params(6, 9, 0.8, 70.0, 1.0, 1.8, 240.0, 1800.0, 15.0);
		}

		/** @return these limits with another longest fight (the checks kept) */
		public Params withMaxFight(double seconds)
		{
			return new Params(minSize, maxSize, minWinChance, hitScale, burst, buffCap, healSeconds, seconds, skillSeconds, clanWeight, checks);
		}

		/** @return these limits with other team sizes and win chance (the checks kept) */
		public Params withSizes(int min, int max, double winChance)
		{
			return new Params(min, max, winChance, hitScale, burst, buffCap, healSeconds, maxFightSeconds, skillSeconds, clanWeight, checks);
		}

		/**
		 * FPC-849: the rules of a raid fought live (HotRaids). At least {@code minMembers} members, and two support seats: two healers, or a healer
		 * and a buffer (below level 40 that is an Orc Shaman). Six-member parties with one healer were wiped by every boss they pulled live.
		 * Without raid checks (RaidChecks False) only the size rule applies.
		 */
		public Params forLive(int minMembers)
		{
			return new Params(Math.min(maxSize, Math.max(minSize, minMembers)), maxSize, minWinChance, hitScale, burst, buffCap, healSeconds, maxFightSeconds, skillSeconds, clanWeight, (checks == null) ? null : checks.withSupports(Math.max(2, checks.supports())));
		}

		/** @return how many support seats (healers, or a healer and buffers) a team must fill */
		public int supports()
		{
			return (checks == null) ? 1 : Math.max(1, checks.supports());
		}
	}

	/**
	 * The raid checks (FPC-573, as L2Solo's raid assessment): a team goes only when all four hold, and then wins at {@code passChance}.
	 * @param maxFightSeconds the kill (minions included) must take no longer than this
	 * @param damageOverRegen the team's damage a second must be at least this many times what the boss's side adds back a second (its minions
	 *            coming back and its heals; the boss's own HP regen is not in the model)
	 * @param tankSeconds the tank's HP must hold this many seconds of the hits that fall on it, before any heal
	 * @param healMargin the healers' heal (from their MP over the whole fight) and the tank's potions must cover the damage the team takes a second
	 *            this many times over
	 * @param passChance the chance a team that passes wins (one that fails does not go)
	 */
	public record Checks(double maxFightSeconds, double damageOverRegen, double tankSeconds, double healMargin, double passChance, int supports)
	{
		/** One healer seat. */
		public Checks(double maxFightSeconds, double damageOverRegen, double tankSeconds, double healMargin, double passChance)
		{
			this(maxFightSeconds, damageOverRegen, tankSeconds, healMargin, passChance, 1);
		}

		public static Checks defaults()
		{
			return new Checks(720.0, 1.5, 12.0, 1.25, 0.95);
		}

		/** @return these checks with another number of support seats a team must fill (FPC-849: 2 for a raid fought live) */
		public Checks withSupports(int count)
		{
			return new Checks(maxFightSeconds, damageOverRegen, tankSeconds, healMargin, passChance, count);
		}
	}

	/**
	 * A healer's heal as its MP allows it over a fight (FPC-573): it casts its heal every {@code everySeconds} while its MP (full at the start, plus
	 * its regen) pays for it, so a long fight heals less a second than a short one.
	 * @param perCast what one cast gives the patient
	 * @param everySeconds the time one cast takes (cast, reuse or the bot's decision tick, the longest)
	 * @param mpCost the MP one cast costs
	 * @param maxMp the healer's MP at the start of the fight
	 * @param mpRegen its MP regen a second, standing
	 */
	public record HealMana(double perCast, double everySeconds, double mpCost, double maxMp, double mpRegen)
	{
		/** @return the HP a second it heals over a fight this long */
		public double perSecondOver(double seconds)
		{
			if ((everySeconds <= 0.0) || (perCast <= 0.0) || !(seconds > 0.0))
			{
				return 0.0;
			}
			if (Double.isInfinite(seconds))
			{
				return perCast * ((mpCost > 0.0) ? Math.min(1.0 / everySeconds, mpRegen / mpCost) : (1.0 / everySeconds));
			}
			final double byTime = seconds / everySeconds;
			final double casts = (mpCost > 0.0) ? Math.min(byTime, (maxMp + (mpRegen * seconds)) / mpCost) : byTime;
			return (casts * perCast) / seconds;
		}
	}

	/**
	 * What its party's buffs give one member, as multiples on its own numbers.
	 * @param damage on its damage (shot and plain)
	 * @param hp on its HP
	 * @param pDef on its P.Def
	 */
	public record BuffGain(double damage, double hp, double pDef)
	{
		public static final BuffGain NONE = new BuffGain(1.0, 1.0, 1.0);
	}

	/**
	 * A host's own measure of what a party's buffs give each member (cold sim 4.0 measures them on the members' bodies). Without one, the
	 * buffers' {@link Member#buff} multiply the whole team's damage, as always.
	 */
	@FunctionalInterface
	public interface Buffs
	{
		/**
		 * @param party the members of its party of {@link #PARTY_SIZE} (in the team's order; the member itself among them): a buff reaches only its own party
		 * @param member the member
		 * @return what the party's buffs give it (null = nothing); the damage multiple is NOT capped (measured buffs are real; the cap is 2.0's)
		 */
		BuffGain gain(List<Member> party, Member member);

		/**
		 * @param healer a healer seat
		 * @return its heal on its MP terms (FPC-573, used with {@link Params#checks}), or null when not known (its measured heal a second under the
		 *         healSeconds rule)
		 */
		default HealMana healMana(Member healer)
		{
			return null;
		}
	}

	/** A party's size; a raid of more is several parties acting as a command channel. */
	public static final int PARTY_SIZE = 9;

	private RaidPlanner()
	{
	}

	/**
	 * @param dps each member's damage a second, in the team's order
	 * @return each party's share of the team's damage (the parties of {@link #PARTY_SIZE} in order, the last one the rest); by members when nobody does damage
	 */
	public static double[] partyShares(double[] dps)
	{
		final int size = dps.length;
		final double[] party = new double[parties(size)];
		double total = 0.0;
		for (int i = 0; i < size; i++)
		{
			party[i / PARTY_SIZE] += Math.max(0.0, dps[i]);
			total += Math.max(0.0, dps[i]);
		}
		for (int p = 0; p < party.length; p++)
		{
			party[p] = (total > 0.0) ? (party[p] / total) : (Math.min(PARTY_SIZE, size - (p * PARTY_SIZE)) / (double) Math.max(1, size));
		}
		return party;
	}

	/**
	 * The party that lands the last hit, drawn by its share of the damage (the expected last hitter: a party doing a third of the damage has a third of
	 * the hits, the last one among them).
	 * @param shares each party's share ({@link #partyShares})
	 * @param roll a draw in [0, 1)
	 * @return the party's index
	 */
	public static int lastHitParty(double[] shares, double roll)
	{
		double sum = 0.0;
		for (double share : shares)
		{
			sum += share;
		}
		double at = roll * sum;
		for (int p = 0; p < shares.length; p++)
		{
			at -= shares[p];
			if (at < 0.0)
			{
				return p;
			}
		}
		return shares.length - 1;
	}

	/** @return how many parties a raid of this many bots is split into: ceil(size / {@link #PARTY_SIZE}), filled in blocks of 9 in team order (the last one may be short) */
	public static int parties(int size)
	{
		return Math.max(1, (size + PARTY_SIZE - 1) / PARTY_SIZE);
	}

	/**
	 * Works out a fixed team's fight.
	 * @param boss the boss
	 * @param team the members (a tank, a healer, optional buffers and damage dealers)
	 * @param params the tuning
	 * @return the outcome; a team without a tank or without damage cannot win
	 */
	public static Team fight(Boss boss, List<Member> team, Params params)
	{
		return fight(boss, team, params, null);
	}

	/**
	 * As {@link #fight(Boss, List, Params)}, with the buffs measured per member by the host.
	 * @param buffs the host's measure (null: the buffers' {@link Member#buff} on the whole team)
	 */
	public static Team fight(Boss boss, List<Member> given, Params params, Buffs buffs)
	{
		// Each member's damage as worth against this side: its magic share at the side's magic factor (1 for a raid boss: the members' damage was measured on it).
		final List<Member> team = forSide(boss, given);
		// Each member's HP and P.Def with its party's buffs, and its own damage multiple (null: one multiple for the whole team, below).
		final int size = team.size();
		final double[] hps = new double[size];
		final double[] pDefs = new double[size];
		final double[] multiples = (buffs == null) ? null : new double[size];
		for (int i = 0; i < size; i++)
		{
			final Member member = team.get(i);
			hps[i] = member.hp();
			pDefs[i] = member.pDef();
			if (buffs != null)
			{
				// A buffer buffs its own party: the parties are the team's members by 9 in its order (as assemble builds them and RaidDirector splits them).
				// Known drift (left as is): when damage dealers run out, assemble's later parties are shorter than 9 (a healer and a buffer each), so these
				// blocks of 9 (and RaidDirector's split) no longer match the parties it planned: a buffer can be counted for members it was not planned with.
				final int start = (i / PARTY_SIZE) * PARTY_SIZE;
				final BuffGain gain = buffs.gain(team.subList(start, Math.min(size, start + PARTY_SIZE)), member);
				final BuffGain got = (gain == null) ? BuffGain.NONE : gain;
				multiples[i] = Math.max(0.0, got.damage()); // owner decision: no cap on 4.0's measured buffs (2.0's buffCap stays below)
				hps[i] *= Math.max(0.0, got.hp());
				pDefs[i] *= Math.max(0.0, got.pDef());
			}
		}
		int tankAt = -1;
		double healing = 0.0;
		double dps = 0.0;
		for (int i = 0; i < size; i++)
		{
			final Member member = team.get(i);
			dps += member.dps();
			if (member.seat() == Seat.TANK)
			{
				if ((tankAt < 0) || (hps[i] * pDefs[i] > hps[tankAt] * pDefs[tankAt]))
				{
					tankAt = i;
				}
			}
			else if (member.seat() == Seat.HEALER)
			{
				healing += member.healPerSecond();
			}
		}
		if ((tankAt < 0) || (dps <= 0.0))
		{
			return new Team(List.copyOf(given), Double.POSITIVE_INFINITY, 0.0, 0.0);
		}
		final Member tank = team.get(tankAt);
		final double tankHp = hps[tankAt];
		final double tankPDef = pDefs[tankAt];
		final double damageMultiple = damageMultiple(team, params);
		// What hits the party, in attack power a second: the tank takes the boss's plain hits and its single-target skills, and every member
		// takes the area skills. Minions are held by the tank and killed first: their HP adds to the work, and they hit only until they are dead
		// (on average half of that time, as they fall one by one). Skill effects (holds, stuns) and the minions' skills are not modeled.
		// Each in physical attack power (against P.Def) and magic attack power (against M.Def).
		double tankPower = boss.hitsPerSecond() * boss.pAtk();
		double areaPower = 0.0;
		double minionPower = 0.0;
		double tankMagic = 0.0;
		double areaMagic = 0.0;
		double minionMagic = 0.0;
		double minionHp = 0.0;
		double minionAreaPower = 0.0; // the minion groups' area skills, on every member while the groups first stand
		double minionAreaMagic = 0.0;
		double holdHeal = 0.0; // minions that do not come back heal their side while they stand
		double sideHeal = 0.0; // the boss's side healed the whole fight (a defending clan's healers, the lead guard's heals)
		for (Strike strike : boss.strikes())
		{
			if (strike.hp() > 0.0)
			{
				minionPower += strike.power() * strike.perSecond();
				minionMagic += strike.magicPower() * strike.perSecond();
				minionAreaPower += strike.areaPower();
				minionAreaMagic += strike.areaMagic();
				minionHp += strike.hp();
				if (strike.respawnSeconds() <= 0.0)
				{
					holdHeal += strike.healPerSecond();
				}
			}
			else
			{
				sideHeal += strike.healPerSecond();
				if (strike.area())
				{
					areaPower += strike.power() * strike.perSecond();
					areaMagic += strike.magicPower() * strike.perSecond();
				}
				else
				{
					tankPower += strike.power() * strike.perSecond();
					tankMagic += strike.magicPower() * strike.perSecond();
				}
			}
		}
		// Minions that come back during the fight (their respawn time) and minions that heal the boss: the party clears each group (at its damage
		// at the start), and a group is back after its respawn; so each group costs its HP again every (respawn + clear) seconds, is up for
		// clear / (respawn + clear) of the time (hitting the tank and healing the boss meanwhile). A heal only counts once the boss is hurt (the server
		// heals no more than the HP it lacks), so the first clear, before the party turns on the boss, adds no healing.
		final double startDps = done(team, 1.0, damageMultiple, multiples);
		double regen = 0.0; // work a second the boss side adds back
		double upPower = 0.0; // the minions' hits a second once they come and go
		double upMagic = 0.0;
		double upAreaPower = 0.0; // area skills of minions that come and go, on every member
		double upAreaMagic = 0.0;
		for (Strike strike : boss.strikes())
		{
			if ((strike.hp() <= 0.0) || (startDps <= 0.0))
			{
				continue;
			}
			final double groupClear = strike.hp() / startDps;
			if (strike.respawnSeconds() > 0.0)
			{
				final double cycle = strike.respawnSeconds() + groupClear;
				final double up = groupClear / cycle;
				regen += (strike.hp() / cycle) + (strike.healPerSecond() * up);
				upPower += strike.power() * strike.perSecond() * up;
				upMagic += strike.magicPower() * strike.perSecond() * up;
				upAreaPower += strike.areaPower() * up;
				upAreaMagic += strike.areaMagic() * up;
			}
		}
		// The minions that stand until cleared heal each other while the party clears them (so the clear takes longer), and their side until then.
		// A heal is capped by what its side has lost (Heal: no more than the HP it lacks): a heal that outpaces the damage only means the side never falls.
		final double clear = (minionHp > 0.0) ? timeFor(minionHp, 0.0, holdHeal, 0.0, Double.POSITIVE_INFINITY, boss.healSeconds(), boss.healTail(), team, damageMultiple, multiples) : 0.0;
		if (Double.isInfinite(clear))
		{
			return new Team(List.copyOf(given), Double.POSITIVE_INFINITY, 0.0, 0.0);
		}
		// Shots run out: a member does its shot damage while its stock lasts and its plain damage after, so the fight length is found from the damage done by then.
		final double kill = timeFor(boss.hp() + minionHp, regen, sideHeal, holdHeal, clear, boss.healSeconds(), boss.healTail(), team, damageMultiple, multiples);
		if (Double.isInfinite(kill))
		{
			return new Team(List.copyOf(given), Double.POSITIVE_INFINITY, 0.0, 0.0);
		}
		final double scale = params.hitScale() * params.burst();
		final double tankLoad = scale * (((tankPower + areaPower + upPower + upAreaPower) / Math.max(1.0, tankPDef)) + ((tankMagic + areaMagic + upMagic + upAreaMagic) / Math.max(1.0, tank.mDef())));
		final double minionLoad = 0.5 * scale * (((minionPower + minionAreaPower) / Math.max(1.0, tankPDef)) + ((minionMagic + minionAreaMagic) / Math.max(1.0, tank.mDef())));
		double othersLoad = 0.0;
		double othersUp = 0.0; // of othersLoad, the coming and going minions' area skills (counted once those minions are first cleared, as the tank's)
		double othersEarly = 0.0; // the standing minion groups' area skills on the others, while they stand (half on average, as they fall one by one)
		double othersHp = 0.0;
		double othersPotions = 0.0;
		for (int i = 0; i < size; i++)
		{
			final Member member = team.get(i);
			if (i != tankAt)
			{
				final double up = scale * ((upAreaPower / Math.max(1.0, pDefs[i])) + (upAreaMagic / Math.max(1.0, member.mDef())));
				othersLoad += (scale * ((areaPower / Math.max(1.0, pDefs[i])) + (areaMagic / Math.max(1.0, member.mDef())))) + up;
				othersUp += up;
				othersEarly += 0.5 * scale * ((minionAreaPower / Math.max(1.0, pDefs[i])) + (minionAreaMagic / Math.max(1.0, member.mDef())));
				othersHp += hps[i];
				if (multiples == null)
				{
					// 2.0 as it was; on 4.0 (measured gains) only the planned tank drinks (3.0: "in raids only the tank drinks potions").
					// shortcut: fightWaves (Four Sepulchers) passes no buff hook, so there a second tank seat's potions still count on 4.0 (RaidHost.supplies
					// takes potions only from the planned tank); upgrade by passing the hook through fightWaves.
					othersPotions += member.potionHps() * member.potionShare(kill);
				}
			}
		}
		final double tankPotions = tank.potionHps() * tank.potionShare(kill); // a member drinks only while its potions last
		final double full = Math.min(1.0, params.healSeconds() / kill);
		final double heal = (params.checks() == null) ? (healing * (full + (0.25 * (1.0 - full)))) : healOver(team, kill, full, buffs);
		// The healers heal the tank first, then whoever else the area skills hurt (a perfect healer: optimistic).
		final double tankNet = Math.max(0.0, tankLoad - heal - tankPotions);
		final double othersNet = Math.max(0.0, othersLoad - Math.max(0.0, heal - Math.max(0.0, tankLoad - tankPotions)) - othersPotions);
		// While the minions first stand: the others take their area skills, and the healers have the tank's heavier load first.
		final double tankLoadEarly = (tankLoad - (scale * (((upPower + upAreaPower) / Math.max(1.0, tankPDef)) + ((upMagic + upAreaMagic) / Math.max(1.0, tank.mDef()))))) + minionLoad;
		final double tankNetEarly = Math.max(0.0, tankLoadEarly - heal - tankPotions); // while the minions are first up (their coming and going counted from then on)
		final double othersNetEarly = Math.max(0.0, ((othersLoad - othersUp) + othersEarly) - Math.max(0.0, heal - Math.max(0.0, tankLoadEarly - tankPotions)) - othersPotions);
		final double tankLasts;
		if (tankHp <= 0.0)
		{
			tankLasts = 0.0; // a tank with no HP left lasts nothing (0 / 0 when nothing hits it)
		}
		else if (tankNetEarly * clear >= tankHp)
		{
			tankLasts = tankHp / tankNetEarly;
		}
		else
		{
			final double left = tankHp - (tankNetEarly * clear);
			tankLasts = (tankNet <= 0.0) ? Double.POSITIVE_INFINITY : (clear + (left / tankNet));
		}
		final boolean othersPhased = (othersEarly > 0.0) || (othersUp > 0.0); // minion area skills: the others' HP goes in two phases as the tank's (none in a raid: as before)
		final double othersLast;
		if (!othersPhased)
		{
			othersLast = (othersNet <= 0.0) ? Double.POSITIVE_INFINITY : (othersHp / othersNet);
		}
		else if (othersNetEarly * clear >= othersHp)
		{
			othersLast = othersHp / othersNetEarly;
		}
		else
		{
			othersLast = (othersNet <= 0.0) ? Double.POSITIVE_INFINITY : (clear + ((othersHp - (othersNetEarly * clear)) / othersNet));
		}
		final double lasts = Math.min(tankLasts, othersLast);
		final double ratio = lasts / kill;
		double win = (kill > params.maxFightSeconds()) ? 0.0 : Double.isInfinite(ratio) ? 1.0 : Math.max(0.0, Math.min(1.0, (ratio - 0.6) / 0.8));
		String checked = null;
		final Checks checks = params.checks();
		if (checks != null)
		{
			// The raid checks (FPC-573): pass or fail. The damage the party takes is counted before heals and potions, at its heaviest phase
			// (while the minions first stand, or once they come and go).
			final double tankIn = Math.max(tankLoad, tankLoadEarly);
			final double othersIn = Math.max(othersLoad, (othersLoad - othersUp) + othersEarly);
			final double teamDps = done(team, kill, damageMultiple, multiples) / kill;
			final double addBack = regen + sideHeal;
			final boolean fast = (kill <= checks.maxFightSeconds()) && (kill <= params.maxFightSeconds());
			final boolean outdamages = teamDps >= (checks.damageOverRegen() * addBack);
			final boolean holds = tankHp >= (checks.tankSeconds() * tankIn);
			final boolean heals = (heal + tankPotions) >= (checks.healMargin() * (tankIn + othersIn));
			win = (fast && outdamages && holds && heals) ? checks.passChance() : 0.0;
			final StringBuilder why = new StringBuilder();
			why.append("checks: kill ").append(Math.round(kill)).append(" s of ").append(Math.round(Math.min(checks.maxFightSeconds(), params.maxFightSeconds()))).append(fast ? " ok" : " FAIL");
			why.append(", damage ").append(Math.round(teamDps)).append("/s vs ").append(Math.round(checks.damageOverRegen() * addBack)).append(" needed over regen").append(outdamages ? " ok" : " FAIL");
			why.append(", tank ").append(Math.round(tankHp)).append(" HP vs ").append(Math.round(checks.tankSeconds() * tankIn)).append(" (").append(Math.round(checks.tankSeconds())).append(" s of hits)").append(holds ? " ok" : " FAIL");
			why.append(", heal ").append(Math.round(heal)).append(" + potions ").append(Math.round(tankPotions)).append(" HP/s vs ").append(Math.round(checks.healMargin() * (tankIn + othersIn))).append(" needed").append(heals ? " ok" : " FAIL");
			checked = why.toString();
		}
		// The HP the fight takes: the tank's until the boss falls (all of it when it falls first), the others' from the area hits.
		final double tankTaken = (tankLasts <= kill) ? tankHp : ((tankNetEarly * Math.min(clear, kill)) + (tankNet * Math.max(0.0, kill - clear)));
		final double tankSpent = (tankHp <= 0.0) ? 1.0 : Math.min(1.0, tankTaken / tankHp);
		final double othersTaken = othersPhased ? ((othersNetEarly * Math.min(clear, kill)) + (othersNet * Math.max(0.0, kill - clear))) : (othersNet * kill);
		final double othersSpent = (othersHp <= 0.0) ? 0.0 : (othersLast <= kill) ? 1.0 : Math.min(1.0, othersTaken / othersHp);
		return new Team(List.copyOf(given), kill, ratio, win, tankSpent, othersSpent, (multiples == null) ? null : java.util.Arrays.stream(multiples).boxed().toList(), tank.id(), checked);
	}

	/**
	 * @return the healers' heal a second over a fight this long (FPC-573): each one's on its MP terms when the host knows them, else its measured heal
	 *         a second at full strength for the healSeconds share of the fight and a quarter after (the rule without checks)
	 */
	private static double healOver(List<Member> team, double kill, double full, Buffs buffs)
	{
		double heal = 0.0;
		for (Member member : team)
		{
			if (member.seat() != Seat.HEALER)
			{
				continue;
			}
			final HealMana mana = (buffs == null) ? null : buffs.healMana(member);
			heal += (mana == null) ? (member.healPerSecond() * (full + (0.25 * (1.0 - full)))) : mana.perSecondOver(kill);
		}
		return heal;
	}

	/**
	 * A one line account of a planned fight, for the log (FPC-566): the tank's HP and P.Def with its party's buffs, the healing a second, the
	 * others' average HP and defences, the team's damage, the measured buff gains, the boss's load a second on the tank and on each other member
	 * (its plain hits and skills, minions left out), the kill time and how much of the tank's and the others' HP the fight takes (1 = they fall
	 * before the boss). It changes nothing.
	 * @param buffs the host's measure (null: the buffers' multiple on the whole team)
	 */
	public static String explain(Boss boss, Team team, Params params, Buffs buffs)
	{
		final List<Member> members = forSide(boss, team.members());
		final int size = members.size();
		double tankHp = 0.0;
		double tankPDef = 0.0;
		double tankMDef = 0.0;
		double healing = 0.0;
		double dps = 0.0;
		double othersHp = 0.0;
		double othersPDef = 0.0;
		double othersMDef = 0.0;
		int others = 0;
		int healers = 0;
		int buffers = 0;
		int tanks = 0;
		double gainDamage = 0.0;
		double gainHp = 0.0;
		double gainPDef = 0.0;
		int weakGains = 0;
		final double[] hps = new double[size];
		final double[] pDefs = new double[size];
		int tankAt = -1;
		for (int i = 0; i < size; i++)
		{
			final Member member = members.get(i);
			BuffGain got = BuffGain.NONE;
			if (buffs != null)
			{
				final int start = (i / PARTY_SIZE) * PARTY_SIZE;
				final BuffGain gain = buffs.gain(members.subList(start, Math.min(size, start + PARTY_SIZE)), member);
				got = (gain == null) ? BuffGain.NONE : gain;
			}
			gainDamage += got.damage();
			gainHp += got.hp();
			gainPDef += got.pDef();
			if ((got.hp() < 0.5) || (got.pDef() < 0.5) || (got.damage() < 0.5))
			{
				weakGains++;
			}
			hps[i] = member.hp() * Math.max(0.0, got.hp());
			pDefs[i] = member.pDef() * Math.max(0.0, got.pDef());
			dps += member.dps() * ((buffs == null) ? 1.0 : Math.max(0.0, got.damage()));
			switch (member.seat())
			{
				case TANK ->
				{
					tanks++;
					// The tank is the sturdiest tank seat, as fight picks it.
					if ((tankAt < 0) || ((hps[i] * pDefs[i]) > (hps[tankAt] * pDefs[tankAt])))
					{
						tankAt = i;
					}
				}
				case HEALER ->
				{
					healers++;
					healing += member.healPerSecond();
				}
				case BUFFER -> buffers++;
				default ->
				{
				}
			}
		}
		final boolean tankFound = tankAt >= 0;
		if (tankFound)
		{
			tankHp = hps[tankAt];
			tankPDef = pDefs[tankAt];
			tankMDef = members.get(tankAt).mDef();
		}
		for (int i = 0; i < size; i++)
		{
			if (i != tankAt)
			{
				othersHp += hps[i];
				othersPDef += pDefs[i];
				othersMDef += members.get(i).mDef();
				others++;
			}
		}
		double tankPower = boss.hitsPerSecond() * boss.pAtk();
		double tankMagic = 0.0;
		double areaPower = 0.0;
		double areaMagic = 0.0;
		double minionPower = 0.0;
		double minionMagic = 0.0;
		double minionHp = 0.0;
		double minionRespawn = 0.0;
		for (Strike strike : boss.strikes())
		{
			if (strike.hp() > 0.0)
			{
				// Its minions (FPC-571): their hits while they stand, their HP, their respawn.
				minionPower += (strike.power() * strike.perSecond()) + strike.areaPower();
				minionMagic += (strike.magicPower() * strike.perSecond()) + strike.areaMagic();
				minionHp += strike.hp();
				minionRespawn = Math.max(minionRespawn, strike.respawnSeconds());
				continue;
			}
			if (strike.area())
			{
				areaPower += strike.power() * strike.perSecond();
				areaMagic += strike.magicPower() * strike.perSecond();
			}
			else
			{
				tankPower += strike.power() * strike.perSecond();
				tankMagic += strike.magicPower() * strike.perSecond();
			}
		}
		final double scale = params.hitScale() * params.burst();
		final double avgPDef = (others > 0) ? (othersPDef / others) : 0.0;
		final double avgMDef = (others > 0) ? (othersMDef / others) : 0.0;
		final double tankLoad = scale * (((tankPower + areaPower) / Math.max(1.0, tankPDef)) + ((tankMagic + areaMagic) / Math.max(1.0, tankMDef)));
		final double areaLoad = (others > 0) ? (scale * ((areaPower / Math.max(1.0, avgPDef)) + (areaMagic / Math.max(1.0, avgMDef)))) : 0.0;
		final StringBuilder sb = new StringBuilder();
		sb.append(size).append(" bots (").append(tanks).append(" tank, ").append(healers).append(" healer, ").append(buffers).append(" buffer, ").append(size - tanks - healers - buffers).append(" damage); ");
		sb.append(tankFound ? ("tank " + Math.round(tankHp) + " HP, P.Def " + Math.round(tankPDef) + ", M.Def " + Math.round(tankMDef)) : "no tank").append("; ");
		sb.append("healing ").append(Math.round(healing)).append(" HP/s; ");
		sb.append("others avg ").append((others > 0) ? Math.round(othersHp / others) : 0).append(" HP, P.Def ").append(Math.round(avgPDef)).append(", M.Def ").append(Math.round(avgMDef)).append("; ");
		sb.append("team damage ").append(Math.round(dps)).append("/s; ");
		sb.append("buff gains avg damage x").append(String.format(java.util.Locale.US, "%.2f", gainDamage / Math.max(1, size))).append(", HP x").append(String.format(java.util.Locale.US, "%.2f", gainHp / Math.max(1, size))).append(", P.Def x").append(String.format(java.util.Locale.US, "%.2f", gainPDef / Math.max(1, size))).append(" (").append(weakGains).append(" under x0.5); ");
		sb.append("boss load on the tank ").append(Math.round(tankLoad)).append(" HP/s, area on each other ").append(Math.round(areaLoad)).append(" HP/s; ");
		if (minionHp > 0.0)
		{
			final double minionLoad = scale * ((minionPower / Math.max(1.0, tankPDef)) + (minionMagic / Math.max(1.0, tankMDef)));
			sb.append("minions ").append(Math.round(minionHp)).append(" HP in all, on the tank ").append(Math.round(minionLoad)).append(" HP/s while they stand").append((minionRespawn > 0.0) ? (", back after " + Math.round(minionRespawn) + " s") : "").append("; ");
		}
		sb.append("kill ").append(Double.isFinite(team.killSeconds()) ? (Math.round(team.killSeconds()) + " s") : "never").append(", HP taken: tank ").append(Math.round(team.tankSpent() * 100.0)).append("%, others ").append(Math.round(team.othersSpent() * 100.0)).append('%');
		if (team.checks() != null)
		{
			sb.append("; ").append(team.checks());
		}
		return sb.toString();
	}

	/** @return the team with each member's magic share of damage at the side's magic factor (the team itself when the factor is 1 or nobody casts) */
	static List<Member> forSide(Boss boss, List<Member> team)
	{
		final double factor = boss.magicFactor();
		if ((factor == 1.0) || team.stream().noneMatch(m -> m.magicShare() > 0.0))
		{
			return team;
		}
		final List<Member> out = new ArrayList<>(team.size());
		for (Member m : team)
		{
			out.add((m.magicShare() > 0.0) ? m.withDamage((1.0 - m.magicShare()) + (m.magicShare() * factor)) : m);
		}
		return out;
	}

	/**
	 * @return the multiple the team's buffers give its damage: a buffer buffs its own party, so in a command channel each buffer's gain reaches the members of
	 *         one party (one party: all of it, every buffer), capped by the tuning's buff cap
	 */
	public static double damageMultiple(List<Member> team, Params params)
	{
		double buff = 1.0;
		int buffers = 0;
		for (Member member : team)
		{
			if (member.seat() == Seat.BUFFER)
			{
				buff += Math.max(0.0, member.buff() - 1.0);
				buffers++;
			}
		}
		final double gain = (team.size() <= PARTY_SIZE) ? (buff - 1.0) : (((buff - 1.0) / Math.max(1, buffers)) * (Math.min(team.size(), PARTY_SIZE * buffers) / (double) team.size()));
		return Math.min(params.buffCap(), 1.0 + gain);
	}

	/**
	 * A siege's fight, wave after wave.
	 * @param members the team
	 * @param winChance the chance it takes the last wave in time
	 * @param killSeconds how long it fights (the waves and the tries it fell in, and the clashes before them)
	 * @param ratio how long its tank lasts over a wave, the worst wave
	 * @param wipes how many times it fell and came back from its flag
	 * @param lostSeconds how long it fought before it was beaten (0 when it wins)
	 * @param deathChance each member's chance to die on a win
	 * @param buffSeconds the buff rounds: one before the first wave and one after each wipe (the host's raid preparation, buffs and the rest after them)
	 * @param restSeconds the time it is not fighting or buffing: rests between waves, the waits at its flag after a wipe and the walks back to the wave
	 * @param wavesCleared how many waves it took (all of them on a win)
	 * @param tankId the tank the first wave's fight picked (Team#tankId, the one its potions were counted for), 0 when it has none
	 */
	public record Siege(List<Member> members, double winChance, double killSeconds, double ratio, int wipes, double lostSeconds, double deathChance, double buffSeconds, double restSeconds, int wavesCleared, long tankId)
	{
		/** @return the siege's whole time: buffing, fighting and resting (to the loss on a loss) */
		public double seconds()
		{
			return buffSeconds + ((winChance > 0.0) ? killSeconds : lostSeconds) + restSeconds;
		}
	}

	/**
	 * How fast a member gets its HP and MP back sitting (Formulas.calcHpRegen / calcMpRegen of its body, a second, x the sit factor).
	 * @param hpPerSecond HP a second sitting
	 * @param mpPerSecond MP a second sitting
	 * @param maxHp its max HP
	 * @param maxMp its max MP
	 */
	public record Recovery(double hpPerSecond, double mpPerSecond, double maxHp, double maxMp)
	{
	}

	/**
	 * Where a team stands between two fights, as shares of the whole: its tanks' HP, the others' HP, its healers' MP, and each other member's MP that is
	 * followed ({@link Mana}; a member not in the map is at full MP).
	 */
	public record State(double tankHp, double othersHp, double healerMp, Map<Long, Double> mp)
	{
		public static final State WHOLE = new State(1.0, 1.0, 1.0);

		/** No member MP followed besides the healers'. */
		public State(double tankHp, double othersHp, double healerMp)
		{
			this(tankHp, othersHp, healerMp, Map.of());
		}

		/** @return the member's MP share (1 when it is not followed) */
		public double mpOf(long id)
		{
			final Double share = mp.get(id);
			return (share == null) ? 1.0 : share;
		}
	}

	/**
	 * A member's MP in a fight on cold sim 4.0 (a siege's members other than its healers, whose MP is {@link State#healerMp}), off its damage window's phases
	 * ({@link ColdRotation.Window#mp}, {@link Member#shotPhase}): from full MP the window spends at its burst rate until its MP runs out ({@link Phase#burstSeconds}),
	 * then it only spends what it regains (the steady phase). From a lower MP share the burst lasts only until its MP is down where the window's ran out
	 * ({@link #burstFrom}), and the member fights at its steady pace after that ({@link Member#withBurstCut}).
	 * shortcut: a member whose MP never ran out in its window has no steady pace measured (ColdRotation.WINDOW_MS); once it runs out from a lower share it keeps
	 *            its window rate (the window's own shortcut); upgrade by a longer window for those bots.
	 * shortcut: the window's MP leaves out its kept buffs' recast MP (Fight#upkeepMpPerMs is charged outside the timeline, as for its burst end), so a member with
	 *            costly kept buffs runs out a little later here than it would; upgrade by charging the upkeep inside the window's MP.
	 * @param use its MP spent a second, net of its regen meanwhile, as the window measured it: the burst while its MP lasted, the steady pace once out
	 * @param maxMp its max MP
	 * @param reserve the MP share a window whose MP never ran out would run out at: the hot hunter's reserve (PhantomManager.HUNTER_MP_RESERVE, the floor the
	 *            window's burst end is read at, ColdRotation.damageWindow)
	 */
	public record Mana(Phase use, double maxMp, double reserve)
	{
		/** @return the MP share its burst ends at: where the window's ran out (full less the burst's spend), the reserve when it never ran out in the window */
		public double outAt()
		{
			if (!Double.isFinite(use.burstSeconds()) || (maxMp <= 0.0))
			{
				return Math.max(0.0, Math.min(1.0, reserve));
			}
			return Math.max(0.0, Math.min(1.0, 1.0 - ((use.burstRate() * use.burstSeconds()) / maxMp)));
		}

		/** @return how long its burst lasts from this MP share: until its MP is down to {@link #outAt}; infinite when its burst spends no MP */
		public double burstFrom(double share)
		{
			if ((use.burstRate() <= 0.0) || (maxMp <= 0.0))
			{
				return Double.POSITIVE_INFINITY;
			}
			return (Math.max(0.0, share - outAt()) * maxMp) / use.burstRate();
		}

		/** @return the burst time the MP it lacks below full is worth: how long the window's burst took to spend that much (0 at full MP) */
		public double lostSeconds(double share)
		{
			return ((use.burstRate() <= 0.0) || (maxMp <= 0.0)) ? 0.0 : ((Math.max(0.0, 1.0 - share) * maxMp) / use.burstRate());
		}

		/**
		 * @return its MP share after this many seconds of fighting from this share: the burst's spend while its burst lasts; once out it spends what it regains,
		 *         so its MP stays where it ran out (a member that starts below that stays where it is)
		 */
		public double spent(double share, double seconds)
		{
			if (maxMp <= 0.0)
			{
				return share;
			}
			final double burst = Math.min(Math.max(0.0, seconds), burstFrom(share));
			return Math.max(Math.min(share, outAt()), share - ((use.burstRate() * burst) / maxMp));
		}
	}

	/**
	 * A fixed team fights waves one after another (the Four Sepulchers' rooms): each wave with {@link #fight}, the run won only when every wave is
	 * (the chances multiply) and the whole run fits in {@code params.maxFightSeconds()}.
	 * shortcut: every wave starts with full shots, potions and healer mana (no carry-over), upgrade by carrying the stocks from wave to wave.
	 * @return the run: the summed kill time, the worst wave's ratio, the product of the chances (0 past the time cap)
	 */
	public static Team fightWaves(List<Boss> waves, List<Member> team, Params params)
	{
		double seconds = 0.0;
		double ratio = Double.POSITIVE_INFINITY;
		double win = 1.0;
		long tankId = 0L;
		for (Boss wave : waves)
		{
			final Team result = fight(wave, team, params);
			seconds += result.killSeconds();
			ratio = Math.min(ratio, result.ratio());
			win *= result.winChance();
			tankId = (tankId == 0L) ? result.tankId() : tankId;
		}
		return new Team(List.copyOf(team), seconds, ratio, (seconds > params.maxFightSeconds()) ? 0.0 : win, Team.spentOf(ratio), Team.spentOf(ratio), null, tankId);
	}

	/**
	 * What a siege's waves are fought under besides the tuning.
	 * @param respawnSeconds the wait at the flag after a wipe (the server's AttackerRespawn); below 0: no coming back, each wave's win chance counts
	 * @param maxTries the most tries a wave gets
	 * @param prepSeconds one buff round (buffs, then the rest to full MP after them)
	 * @param walkSeconds for each wave, the walk from the flag back to where it is met (none: no walk)
	 * @param respawnHp the HP share a member gets back when it rises at its flag (Player.ini RespawnRestoreHP)
	 * @param respawnMp the MP share it has at least when it rises (RespawnRestoreMP)
	 * @param recovery each member's sitting regen by its id (empty: none known, the team starts every wave whole)
	 * @param startSeconds time already gone before the first wave (a clash with another clan at the gates)
	 * @param start where the team stands before the first wave
	 * @param buffs the host's measure of what each member's party buffs give it (cold sim 4.0, as a raid's), or null for the buffers' {@link Member#buff} on the whole team
	 * @param mana each member's MP in a fight by its id (cold sim 4.0; empty: only the healers' MP is followed); a healer's entry is not used
	 */
	public record Terms(double respawnSeconds, int maxTries, double prepSeconds, List<Double> walkSeconds, double respawnHp, double respawnMp, Map<Long, Recovery> recovery, double startSeconds, State start, Buffs buffs, Map<Long, Mana> mana)
	{
		/** Only the healers' MP followed. */
		public Terms(double respawnSeconds, int maxTries, double prepSeconds, List<Double> walkSeconds, double respawnHp, double respawnMp, Map<Long, Recovery> recovery, double startSeconds, State start, Buffs buffs)
		{
			this(respawnSeconds, maxTries, prepSeconds, walkSeconds, respawnHp, respawnMp, recovery, startSeconds, start, buffs, Map.of());
		}

		/** No host buff measure. */
		public Terms(double respawnSeconds, int maxTries, double prepSeconds, List<Double> walkSeconds, double respawnHp, double respawnMp, Map<Long, Recovery> recovery, double startSeconds, State start)
		{
			this(respawnSeconds, maxTries, prepSeconds, walkSeconds, respawnHp, respawnMp, recovery, startSeconds, start, null);
		}

		/** Coming back (or not), nothing else. */
		public Terms(double respawnSeconds, int maxTries)
		{
			this(respawnSeconds, maxTries, 0.0, List.of(), 1.0, 1.0, Map.of(), 0.0, State.WHOLE);
		}
	}

	/** A rest: how long it took and where the team stands after. */
	public record Rested(double seconds, State state)
	{
	}

	/**
	 * Fights a siege's waves one after the other with the same team ({@link #fight} for each), as {@link #fightWaves(List, List, Params, Terms)} with only
	 * the coming back.
	 */
	public static Siege fightWaves(List<Boss> waves, List<Member> team, Params params, double respawnSeconds, int maxTries)
	{
		return fightWaves(waves, team, params, new Terms(respawnSeconds, maxTries));
	}

	/**
	 * Fights a siege's waves one after the other with the same team ({@link #fight} for each). Before each wave the team rests (sitting) until its HP and its
	 * healers' MP are back ({@link #rest}), and starts the wave from there: a rest is cut where the time left would not cover the waves still ahead fought
	 * whole, and the team then starts the next wave hurt. When attackers come back from their flag ({@code respawnSeconds} at least 0, the server's
	 * AttackerRespawn), what each try killed stays dead (the share of the wave the tank lasts), so a wave falls after as many tries as that takes; each fall
	 * is a wipe: the wait at the flag, the members rise with the server's respawn HP, rest, buff again and walk back to the wave; more than {@code maxTries}
	 * tries and the wave is lost. Without coming back its win chance counts. A wave that cannot be hurt at all, or a siege past the time it has
	 * ({@code params.maxFightSeconds()}, buffing and resting included), is lost.
	 * shortcut: the guards do not heal between tries and the ones a try killed still hit as hard in the next, and the tries are capped by the raid retries
	 * (RaidRetries + 1) where real attackers keep coming back.
	 * Every member's MP is followed (Terms#mana, cold sim 4.0): a healer's as the heal time it has left (healSeconds), every other member's as its measured
	 * damage window spends it ({@link Mana}): spent while it fights a wave, back while the team rests (its sitting regen, the slowest member deciding the rest's
	 * length as for HP), at least the respawn MP when it rises at the flag; in a wave a member fights at its window's burst pace while its MP lasts (from the
	 * share it starts the wave with, {@link Mana#burstFrom}) and at its window's steady pace after ({@link #atMp}).
	 * shortcut: on cold sim 2.0 (no bodies, Terms#mana empty) only the healers' MP is followed; upgrade by running the cold model 4.0.
	 * shortcut: a buffer or healer plays no damage window (RaidHost.fourRaid), so a buffer's MP is not spent in the waves (its buff rounds have their own
	 *            rest, Terms#prepSeconds); upgrade by measuring its buff upkeep.
	 * @return the siege's outcome
	 */
	public static Siege fightWaves(List<Boss> waves, List<Member> team, Params params, Terms terms)
	{
		final Params open = withTimes(params, params.healSeconds(), Double.MAX_VALUE);
		final double limit = params.maxFightSeconds();
		// Each wave's time fought whole, and the time of the waves still ahead of each: what a rest must leave room for (MP-paced, {@link #wholeTimes}).
		final double[] whole = wholeTimes(waves, team, open, terms.buffs(), terms.mana());
		final double[] ahead = new double[waves.size() + 1];
		for (int i = waves.size() - 1; i >= 0; i--)
		{
			ahead[i] = ahead[i + 1] + whole[i];
		}
		final double prep = Math.max(0.0, terms.prepSeconds());
		double chance = 1.0;
		double fighting = Math.max(0.0, terms.startSeconds());
		double resting = 0.0;
		double buffing = prep;
		double worst = Double.POSITIVE_INFINITY;
		int wipes = 0;
		long tankId = 0L; // the first wave's fight picks it (by the buffed HP x P.Def on 4.0)
		State state = (terms.start() == null) ? State.WHOLE : terms.start();
		final Map<Long, Mana> mana = new HashMap<>(); // the members whose MP is followed besides the healers'
		for (Member member : team)
		{
			final Mana m = (member.seat() == Seat.HEALER) ? null : terms.mana().get(member.id());
			if ((m != null) && (m.use().burstRate() > 0.0))
			{
				mana.put(member.id(), m);
			}
		}
		for (int i = 0; i < waves.size(); i++)
		{
			final Boss wave = waves.get(i);
			final double walk = (i < terms.walkSeconds().size()) ? Math.max(0.0, terms.walkSeconds().get(i)) : 0.0;
			final Rested before = rest(team, state, terms.recovery(), limit - (buffing + fighting + resting) - ahead[i]);
			resting += before.seconds();
			state = before.state();
			double left = 1.0; // the share of the wave still standing
			int tries = 0;
			while (true)
			{
				tries++;
				final Params now = withTimes(open, params.healSeconds() * state.healerMp(), Double.MAX_VALUE);
				final Team fought = fight(scaled(wave, left), atMp(withState(team, state), state, mana), now, terms.buffs());
				tankId = (tankId == 0L) ? fought.tankId() : tankId;
				if (Double.isInfinite(fought.killSeconds()) || Double.isNaN(fought.ratio()) || (fought.ratio() <= 0.0))
				{
					return new Siege(List.copyOf(team), 0.0, fighting, (tries == 1) ? 0.0 : worst, wipes, fighting, 1.0, buffing, resting, i, tankId);
				}
				if (tries == 1)
				{
					worst = Math.min(worst, fought.ratio());
				}
				if (terms.respawnSeconds() < 0.0)
				{
					chance *= fought.winChance();
					fighting += fought.killSeconds();
					state = after(state, fought, fought.killSeconds(), params.healSeconds(), mana);
					break;
				}
				if (fought.ratio() >= (1.0 - 1e-9))
				{
					fighting += fought.killSeconds();
					state = after(state, fought, fought.killSeconds(), params.healSeconds(), mana);
					break;
				}
				// It falls: what it killed stays dead.
				fighting += fought.killSeconds() * fought.ratio();
				final State fell = after(state, fought, fought.killSeconds() * fought.ratio(), params.healSeconds(), mana);
				if (tries >= Math.max(1, terms.maxTries()))
				{
					return new Siege(List.copyOf(team), 0.0, fighting, worst, wipes, fighting, 1.0, buffing, resting, i, tankId); // it falls more often than it comes back
				}
				left *= 1.0 - fought.ratio();
				wipes++;
				// Up at the flag with the server's respawn HP (MP as it was, at least the respawn MP), rest, buff again, walk back.
				resting += terms.respawnSeconds() + walk;
				buffing += prep;
				final Rested atFlag = rest(team, risen(fell, terms.respawnHp(), terms.respawnMp()), terms.recovery(), limit - (buffing + fighting + resting) - (left * whole[i]) - ahead[i + 1]);
				resting += atFlag.seconds();
				state = atFlag.state();
				if ((buffing + fighting + resting) > limit)
				{
					return new Siege(List.copyOf(team), 0.0, fighting, worst, wipes, fighting, 1.0, buffing, resting, i, tankId);
				}
			}
			if ((buffing + fighting + resting) > limit)
			{
				return new Siege(List.copyOf(team), 0.0, fighting, worst, wipes, fighting, 1.0, buffing, resting, i, tankId);
			}
		}
		final double ratio = Double.isInfinite(worst) ? 2.0 : worst;
		// A member's death on a win, as a won raid (RaidDirector), at the worst wave.
		final double death = Math.max(0.03, Math.min(0.4, 0.35 * (1.6 - Math.min(1.6, ratio))));
		return new Siege(List.copyOf(team), chance, fighting, ratio, wipes, (chance > 0.0) ? 0.0 : fighting, death, buffing, resting, waves.size(), tankId);
	}

	/**
	 * The team sits until its tanks' and others' HP and its healers' MP are back, the slowest member of each deciding, for at most {@code budget}
	 * seconds (none when the budget is gone): what it gets back meanwhile counts. A member whose regen is 0 never gets back what it lacks, so the
	 * budget cuts the rest and its share stays as it was. A member with no regen read (no body) is not known: it does not hold the others' rest up.
	 * @param team the team
	 * @param state where it stands
	 * @param recovery each member's sitting regen (empty: none known, it stands up whole at once)
	 * @param budget the most it may sit
	 * @return how long it sat and where it stands after
	 */
	public static Rested rest(List<Member> team, State state, Map<Long, Recovery> recovery, double budget)
	{
		if (recovery.isEmpty())
		{
			return new Rested(0.0, State.WHOLE); // shortcut: no bodies to read the regen from (cold model 2.0): it starts each fight whole, as before
		}
		double tankRate = Double.POSITIVE_INFINITY; // share of the whole a second, the slowest member
		double othersRate = Double.POSITIVE_INFINITY;
		double mpRate = Double.POSITIVE_INFINITY;
		for (Member member : team)
		{
			final Recovery r = recovery.get(member.id());
			if (r == null)
			{
				continue; // unknown: as a team with no bodies at all, it is taken to stand up whole; the others rest as they need
			}
			final double hpRate = ((r.hpPerSecond() > 0.0) && (r.maxHp() > 0.0)) ? (r.hpPerSecond() / r.maxHp()) : 0.0;
			if (member.seat() == Seat.TANK)
			{
				tankRate = Math.min(tankRate, hpRate);
			}
			else
			{
				othersRate = Math.min(othersRate, hpRate);
			}
			if (member.seat() == Seat.HEALER)
			{
				mpRate = Math.min(mpRate, ((r.mpPerSecond() > 0.0) && (r.maxMp() > 0.0)) ? (r.mpPerSecond() / r.maxMp()) : 0.0);
			}
		}
		double full = Math.max(need(state.tankHp(), tankRate), Math.max(need(state.othersHp(), othersRate), need(state.healerMp(), mpRate)));
		for (Map.Entry<Long, Double> e : state.mp().entrySet())
		{
			full = Math.max(full, need(e.getValue(), memberMpRate(recovery.get(e.getKey()))));
		}
		final double seconds = Math.max(0.0, Math.min(full, budget));
		final Map<Long, Double> mp = new HashMap<>();
		for (Map.Entry<Long, Double> e : state.mp().entrySet())
		{
			mp.put(e.getKey(), regain(e.getValue(), memberMpRate(recovery.get(e.getKey())), seconds));
		}
		return new Rested(seconds, new State(regain(state.tankHp(), tankRate, seconds), regain(state.othersHp(), othersRate, seconds), regain(state.healerMp(), mpRate, seconds), Map.copyOf(mp)));
	}

	/** @return a member's MP back a second sitting, as a share of its max (unknown: infinite, it stands up whole as the others; no regen: 0) */
	private static double memberMpRate(Recovery r)
	{
		return (r == null) ? Double.POSITIVE_INFINITY : ((r.mpPerSecond() > 0.0) && (r.maxMp() > 0.0)) ? (r.mpPerSecond() / r.maxMp()) : 0.0;
	}

	/** @return the seconds to get from this share back to whole at this rate (infinite rate: no such member; 0 rate: never) */
	private static double need(double share, double rate)
	{
		return ((share >= 1.0) || Double.isInfinite(rate)) ? 0.0 : (rate <= 0.0) ? Double.POSITIVE_INFINITY : ((1.0 - Math.max(0.0, share)) / rate);
	}

	private static double regain(double share, double rate, double seconds)
	{
		return Double.isInfinite(rate) ? 1.0 : (rate <= 0.0) ? Math.min(1.0, Math.max(0.0, share)) : Math.min(1.0, Math.max(0.0, share) + (rate * seconds));
	}

	/** @return where the team stands after a fight that went on this many seconds: the HP it took, the healers' MP the healing of that long used */
	public static State after(State state, Team fought, double seconds, double healSeconds)
	{
		return after(state, fought, seconds, healSeconds, Map.of());
	}

	/** As {@link #after(State, Team, double, double)}, with each followed member's MP spent as its {@link Mana} spends it over those seconds. */
	public static State after(State state, Team fought, double seconds, double healSeconds, Map<Long, Mana> mana)
	{
		final double mpUsed = (healSeconds <= 0.0) ? state.healerMp() : Math.min(state.healerMp(), seconds / healSeconds);
		final Map<Long, Double> mp = new HashMap<>(state.mp());
		for (Map.Entry<Long, Mana> e : mana.entrySet())
		{
			mp.put(e.getKey(), e.getValue().spent(state.mpOf(e.getKey()), seconds));
		}
		return new State(state.tankHp() * (1.0 - fought.tankSpent()), state.othersHp() * (1.0 - fought.othersSpent()), state.healerMp() - mpUsed, Map.copyOf(mp));
	}

	/** @return the team risen at its flag: the server's respawn HP, each MP as it was but at least the respawn MP */
	static State risen(State fell, double respawnHp, double respawnMp)
	{
		final Map<Long, Double> mp = new HashMap<>();
		for (Map.Entry<Long, Double> e : fell.mp().entrySet())
		{
			mp.put(e.getKey(), Math.max(e.getValue(), respawnMp));
		}
		return new State(respawnHp, respawnHp, Math.max(fell.healerMp(), respawnMp), Map.copyOf(mp));
	}

	/**
	 * @return the team at its MP: each followed member's damage burst lasting as long as its MP share lets it ({@link Mana#burstFrom}), its steady pace after;
	 *         the others as they are
	 */
	public static List<Member> atMp(List<Member> team, State state, Map<Long, Mana> mana)
	{
		if (mana.isEmpty())
		{
			return team;
		}
		final List<Member> out = new ArrayList<>(team.size());
		for (Member member : team)
		{
			final Mana m = mana.get(member.id());
			out.add((m == null) ? member : member.withBurstCut(m.lostSeconds(state.mpOf(member.id())), m.burstFrom(state.mpOf(member.id()))));
		}
		return out;
	}

	/** @return the team as it stands: its tanks' and the others' HP at the state's shares */
	public static List<Member> withState(List<Member> team, State state)
	{
		if (state.equals(State.WHOLE))
		{
			return team;
		}
		final List<Member> out = new ArrayList<>(team.size());
		for (Member member : team)
		{
			out.add(member.withHpShare((member.seat() == Seat.TANK) ? state.tankHp() : state.othersHp()));
		}
		return out;
	}

	/** @return the wave with only this share of it standing (its HP and its minions' HP) */
	private static Boss scaled(Boss wave, double share)
	{
		if (share >= 1.0)
		{
			return wave;
		}
		final List<Strike> strikes = new ArrayList<>(wave.strikes().size());
		for (Strike s : wave.strikes())
		{
			strikes.add(new Strike(s.power(), s.perSecond(), s.area(), s.hp() * share, s.respawnSeconds(), s.healPerSecond(), s.magicPower(), s.areaPower(), s.areaMagic()));
		}
		return new Boss(wave.id(), wave.hp() * share, wave.pAtk(), wave.hitsPerSecond(), strikes, wave.healSeconds(), wave.magicFactor(), wave.healTail());
	}

	/** @return the time the waves take the team fought whole one after the other (no rests, no falls): what a rest before them must leave room for */
	public static double wholeSeconds(List<Boss> waves, List<Member> team, Params params)
	{
		return wholeSeconds(waves, team, params, null);
	}

	/** As {@link #wholeSeconds(List, List, Params)}, with the host's buff measure. */
	public static double wholeSeconds(List<Boss> waves, List<Member> team, Params params, Buffs buffs)
	{
		return wholeSeconds(waves, team, params, buffs, Map.of());
	}

	/** As {@link #wholeSeconds(List, List, Params, Buffs)}, each member's MP followed ({@link #wholeTimes}). */
	public static double wholeSeconds(List<Boss> waves, List<Member> team, Params params, Buffs buffs, Map<Long, Mana> mana)
	{
		double seconds = 0.0;
		for (double wave : wholeTimes(waves, team, withTimes(params, params.healSeconds(), Double.MAX_VALUE), buffs, mana))
		{
			seconds += wave;
		}
		return seconds;
	}

	/**
	 * @return each wave's time fought whole, the waves one after the other from full MP with no rests between (as {@link #wholeSeconds} counts them): each
	 *         followed member's MP carried from wave to wave ({@link Mana#spent}), so it fights each at its MP pace ({@link #atMp}); a healer's entry is not used
	 */
	static double[] wholeTimes(List<Boss> waves, List<Member> team, Params open, Buffs buffs, Map<Long, Mana> mana)
	{
		final Map<Long, Mana> followed = new HashMap<>();
		for (Member member : team)
		{
			final Mana m = (member.seat() == Seat.HEALER) ? null : mana.get(member.id());
			if ((m != null) && (m.use().burstRate() > 0.0))
			{
				followed.put(member.id(), m);
			}
		}
		final double[] out = new double[waves.size()];
		State state = State.WHOLE;
		for (int i = 0; i < waves.size(); i++)
		{
			out[i] = fight(waves.get(i), atMp(team, state, followed), open, buffs).killSeconds();
			final Map<Long, Double> mp = new HashMap<>();
			for (Map.Entry<Long, Mana> e : followed.entrySet())
			{
				mp.put(e.getKey(), Double.isFinite(out[i]) ? e.getValue().spent(state.mpOf(e.getKey()), out[i]) : 0.0);
			}
			state = new State(1.0, 1.0, 1.0, Map.copyOf(mp));
		}
		return out;
	}

	/** @return the tuning with another heal time and fight limit */
	public static Params withTimes(Params p, double healSeconds, double maxFightSeconds)
	{
		return new Params(p.minSize(), p.maxSize(), p.minWinChance(), p.hitScale(), p.burst(), p.buffCap(), healSeconds, maxFightSeconds, p.skillSeconds(), p.clanWeight());
	}

	/**
	 * @return the seconds the team needs to do this much damage while the other side adds {@code regen} a second and is healed {@code heal} a second
	 *         the whole fight and {@code holdHeal} a second until {@code holdSeconds} (both at full strength for {@code healSeconds}, {@code tail} of it after:
	 *         the healers' mana), infinite when it never gets there
	 */
	private static double timeFor(double work, double regen, double heal, double holdHeal, double holdSeconds, double healSeconds, double tail, List<Member> team, double multiple, double[] multiples)
	{
		final java.util.function.DoubleUnaryOperator healed = t -> Math.min(t, healSeconds) + (tail * Math.max(0.0, t - healSeconds));
		final java.util.function.DoubleUnaryOperator needed = t -> work + (regen * t) + (heal * healed.applyAsDouble(t)) + (holdHeal * healed.applyAsDouble(Math.min(t, holdSeconds)));
		double hi = 1.0;
		while (done(team, hi, multiple, multiples) < needed.applyAsDouble(hi))
		{
			hi *= 2.0;
			if (hi > 1.0e7)
			{
				return Double.POSITIVE_INFINITY;
			}
		}
		double lo = 0.0;
		for (int i = 0; i < 60; i++)
		{
			final double mid = (lo + hi) / 2.0;
			if (done(team, mid, multiple, multiples) >= needed.applyAsDouble(mid))
			{
				hi = mid;
			}
			else
			{
				lo = mid;
			}
		}
		return hi;
	}

	/** @param multiples each member's own damage multiple, or null for {@code multiple} on the whole team */
	private static double done(List<Member> team, double seconds, double multiple, double[] multiples)
	{
		double total = 0.0;
		for (int i = 0; i < team.size(); i++)
		{
			total += (multiples == null) ? team.get(i).damageIn(seconds) : (team.get(i).damageIn(seconds) * multiples[i]);
		}
		return (multiples == null) ? (total * multiple) : total;
	}

	/**
	 * Builds the smallest team from the candidates that clears the win chance: the sturdiest tank, the best healer, the best
	 * buffer, then damage dealers from the strongest down, growing one member at a time up to the largest team. Past one party,
	 * each new party of {@link #PARTY_SIZE} takes the next healer and buffer before its damage dealers (a party keeps itself up),
	 * and the other tanks fight as damage dealers.
	 * @param boss the boss
	 * @param candidates the bots free to go
	 * @param params the tuning
	 * @return the team, or null when no team up to the largest size can win (the boss waits)
	 */
	public static Team assemble(Boss boss, List<Member> candidates, Params params)
	{
		return assemble(boss, candidates, params, id -> 0L);
	}

	/**
	 * As {@link #assemble(Boss, List, Params)}, with clanmates preferred: the members of the clan with the most candidates rank as if each were
	 * {@code params.clanWeight()} times as strong in its seat (RaidClanWeight), so a clan's raid fills with its own first.
	 * @param clanOf a candidate's clan by its id (0 for none)
	 */
	public static Team assemble(Boss boss, List<Member> candidates, Params params, java.util.function.LongUnaryOperator clanOf)
	{
		return assemble(boss, candidates, params, clanOf, null);
	}

	/**
	 * As {@link #assemble(Boss, List, Params, java.util.function.LongUnaryOperator)}, each team's fight worked out with the host's buff measure.
	 * @param buffs the host's measure (null: the buffers' {@link Member#buff} on the whole team); buffers are still ranked by {@link Member#buff}
	 */
	public static Team assemble(Boss boss, List<Member> candidates, Params params, java.util.function.LongUnaryOperator clanOf, Buffs buffs)
	{
		final Team weighted = assembleOnce(boss, candidates, params, clanOf, buffs);
		if ((weighted != null) || (params.clanWeight() <= 1.0) || candidates.stream().noneMatch(member -> clanOf.applyAsLong(member.id()) != 0L))
		{
			return weighted;
		}
		// The clan weight only orders the seats: when the clan's own (a weaker clan tank leading, say) cannot clear the win chance, the boss does not
		// wait for that; the team is planned again on strength alone. Only when some candidate has a clan: without one the weight changed nothing, and the
		// same plan would only run twice.
		return assembleOnce(boss, candidates, params, id -> 0L, buffs);
	}

	private static Team assembleOnce(Boss boss, List<Member> candidates, Params params, java.util.function.LongUnaryOperator clanOf, Buffs buffs)
	{
		final Map<Long, Integer> clanCounts = new HashMap<>();
		for (Member member : candidates)
		{
			final long clan = clanOf.applyAsLong(member.id());
			if (clan != 0L)
			{
				clanCounts.merge(clan, 1, Integer::sum);
			}
		}
		final long biggest = clanCounts.entrySet().stream().max(Map.Entry.<Long, Integer> comparingByValue().thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder()))).map(Map.Entry::getKey).orElse(0L);
		final java.util.function.ToDoubleFunction<Member> weight = m -> ((biggest != 0L) && (clanOf.applyAsLong(m.id()) == biggest)) ? Math.max(1.0, params.clanWeight()) : 1.0;
		final List<Member> tanks = sorted(candidates, Seat.TANK, Comparator.comparingDouble((Member m) -> m.hp() * m.pDef() * weight.applyAsDouble(m)).reversed());
		final List<Member> healers = sorted(candidates, Seat.HEALER, Comparator.comparingDouble((Member m) -> m.healPerSecond() * weight.applyAsDouble(m)).reversed());
		final List<Member> buffers = sorted(candidates, Seat.BUFFER, Comparator.comparingDouble((Member m) -> m.buff() * weight.applyAsDouble(m)).reversed());
		final List<Member> damage = sorted(candidates, Seat.DAMAGE, Comparator.comparingDouble((Member m) -> m.dps() * weight.applyAsDouble(m)).reversed());
		if (tanks.isEmpty() || healers.isEmpty())
		{
			return null;
		}
		final List<Member> core = new ArrayList<>(List.of(tanks.get(0), healers.get(0)));
		final List<Member> extras = new ArrayList<>();
		int healer = 1;
		// FPC-849: a live raid fills two support seats before anyone else: a second healer, else the best buffer.
		final boolean bufferInCore = (params.supports() >= 2) && (healers.size() < 2) && !buffers.isEmpty();
		if (params.supports() >= 2)
		{
			if (healers.size() >= 2)
			{
				core.add(healers.get(healer++));
			}
			else if (bufferInCore)
			{
				core.add(buffers.get(0));
			}
			else
			{
				return null;
			}
		}
		if (!buffers.isEmpty() && !bufferInCore)
		{
			extras.add(buffers.get(0));
		}
		// The other tanks deal damage too, after the damage dealers.
		final List<Member> dealers = new ArrayList<>(damage);
		dealers.addAll(tanks.subList(1, tanks.size()));
		// The first party: damage dealers, then a second buffer and a second healer if it has room. Each later party: a healer, a buffer, then damage dealers.
		// The order of the extras is the order they are added in.
		int buffer = 1;
		int dealer = 0;
		final int firstDealers = PARTY_SIZE - core.size() - extras.size();
		for (; (dealer < firstDealers) && (dealer < dealers.size()); dealer++)
		{
			extras.add(dealers.get(dealer));
		}
		if (dealer >= dealers.size())
		{
			// Few damage dealers: the old order (all of them, then a second buffer and healer).
			if (buffers.size() > buffer)
			{
				extras.add(buffers.get(buffer++));
			}
			if (healers.size() > healer)
			{
				extras.add(healers.get(healer++));
			}
		}
		while ((dealer < dealers.size()) || (healer < healers.size()) || (buffer < buffers.size()))
		{
			final int partyStart = extras.size();
			if (healer < healers.size())
			{
				extras.add(healers.get(healer++));
			}
			if (buffer < buffers.size())
			{
				extras.add(buffers.get(buffer++));
			}
			while (((extras.size() - partyStart) < PARTY_SIZE) && (dealer < dealers.size()))
			{
				extras.add(dealers.get(dealer++));
			}
			if ((dealer >= dealers.size()) && ((extras.size() - partyStart) < PARTY_SIZE) && (healer >= healers.size()) && (buffer >= buffers.size()))
			{
				break;
			}
		}
		for (int size = core.size(); size <= Math.min(params.maxSize(), core.size() + extras.size()); size++)
		{
			final List<Member> team = new ArrayList<>(core);
			team.addAll(extras.subList(0, size - core.size()));
			if (size < params.minSize())
			{
				continue;
			}
			final Team result = fight(boss, team, params, buffs);
			if (result.winChance() >= params.minWinChance())
			{
				return result;
			}
		}
		return null;
	}

	private static List<Member> sorted(List<Member> all, Seat seat, Comparator<Member> order)
	{
		final List<Member> list = new ArrayList<>();
		for (Member member : all)
		{
			if (member.seat() == seat)
			{
				list.add(member);
			}
		}
		list.sort(order);
		return list;
	}
}
