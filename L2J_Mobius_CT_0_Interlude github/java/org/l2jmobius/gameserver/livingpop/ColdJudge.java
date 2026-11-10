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

import org.l2jmobius.gameserver.managers.PhantomFightRules;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.stats.Formulas;
import org.l2jmobius.gameserver.model.stats.Stat;

/**
 * Cold bot sim 4.0, section 8: judging a zone without fighting. The averaged model is the bot's matchup table times the
 * zone's live spawn mix ({@link ColdGround}): for each monster type in its level window, weighted by how many spawn, the
 * time a kill takes (the fight, the hot after-kill pause, a mage's walk to the corpse, the walk to the next free monster
 * from the zone's density divided by the bots there (3.0's crowding), the rest its losses call for), the experience it
 * pays, the expected aggressive joiners (aggressive density over the joiner's aggro circle) and the death chance from the
 * HP a hunter fights at after resting (85%). The worth is 3.0's: experience an hour minus the experience its deaths cost;
 * a zone is safe at 0.5 deaths an hour or fewer, and an unsafe one's worth is divided by (1 + deaths an hour). No fight is
 * played and no real monster is touched.
 */
public final class ColdJudge
{
	/** 3.0: a spot is safe at this many deaths an hour or fewer. */
	public static final double SAFE_DEATHS_PER_HOUR = 0.5;
	/** The mean of the hot after-kill pause (PhantomManager.POST_KILL_DELAY_MIN/MAX, 1.2 to 3.2 s). */
	private static final double PAUSE_S = 2.2;
	/** The HP a hunter fights at after it stood up (PhantomManager.REST_STAND_PERCENT). */
	private static final double FIGHT_HP_SHARE = 0.85;
	/** PhantomPartyManager.PULL_GRAB_RANGE: a pull gathers the free monsters this close to its prey. */
	private static final double GRAB = 250;
	/** PhantomManager.AGGRO_CANDIDATES: the hot pick weighs this many of the nearest monsters by the joiners they pull. */
	private static final int CANDIDATES = 8;
	/** The server's sitting regen over standing (Formulas.calcHpRegen: x1.5 sitting, x1.1 standing). */
	private static final double SIT_OVER_STAND = 1.5 / 1.1;

	/**
	 * What a zone gives a bot an hour, by the averaged model.
	 * @param exp experience an hour, net of the experience its deaths cost
	 * @param kills kills an hour
	 * @param deaths deaths an hour
	 * @param adena adena an hour: its drops (and spoils) at what selling them brings, 0 when not asked for
	 */
	public record Worth(double exp, double kills, double deaths, double adena)
	{
		public Worth(double exp, double kills, double deaths)
		{
			this(exp, kills, deaths, 0);
		}

		/** @return 3.0's score: the net experience, divided by (1 + deaths an hour) when the zone is not safe */
		public double score()
		{
			return (deaths <= SAFE_DEATHS_PER_HOUR) ? exp : (exp / (1 + deaths));
		}

		/** @return the adena an hour under the same safety rule as {@link #score()} */
		public double moneyScore()
		{
			return (deaths <= SAFE_DEATHS_PER_HOUR) ? adena : (adena / (1 + deaths));
		}
	}

	private ColdJudge()
	{
	}

	/**
	 * @param table the bot's matchup table
	 * @param zone the zone
	 * @param level the bot's level
	 * @param others how many other bots hunt there
	 * @param lossPerDeath the experience a death costs it
	 * @return the zone's worth, or null when the zone has no monster in the bot's level window
	 */
	public static Worth worth(ColdMatchup table, ZoneCatalog.Zone zone, int level, int others, double lossPerDeath)
	{
		return worth(table, zone, level, others, lossPerDeath, 1);
	}

	/**
	 * @param pack the monsters its pull gathers for a fight (its pack verdict), 1 for single target
	 * @see #worth(ColdMatchup, ZoneCatalog.Zone, int, int, double)
	 */
	public static Worth worth(ColdMatchup table, ZoneCatalog.Zone zone, int level, int others, double lossPerDeath, int pack)
	{
		return worth(table, zone, level, others, lossPerDeath, pack, null);
	}

	/**
	 * @param moneyPerKill the adena one kill of a monster (by npc id) brings, or null for no adena figure
	 * @see #worth(ColdMatchup, ZoneCatalog.Zone, int, int, double, int)
	 */
	public static Worth worth(ColdMatchup table, ZoneCatalog.Zone zone, int level, int others, double lossPerDeath, int pack, java.util.function.IntToDoubleFunction moneyPerKill)
	{
		final ColdGround.Shape shape = ColdGround.of(zone);
		if (shape.total() == 0)
		{
			return null;
		}
		final Player body = table.body();
		final double maxHp = body.getMaxHp();
		final double hpRegen = (Formulas.calcHpRegen(body) / 3.0) + ColdCubics.lifeRegen(body); // a second, standing, with its Life Cubic's heals
		final double mpRegen = Formulas.calcMpRegen(body) / 3.0;
		final double runSpeed = Math.max(1, body.getRunSpeed());
		final boolean mage = body.isMageClass();
		// Free monsters are shared by the bots there (3.0's crowding); the nearest of a Poisson field is 0.5 / sqrt(density) away.
		final double density = shape.density() / (1 + Math.max(0, others));
		final double walkS = (density > 0) ? ((0.5 / Math.sqrt(density)) / runSpeed) : 0;
		final double lootS = mage ? (650 / runSpeed) : 0;
		// The walk to a spot's rest point and back, averaged over the zone's spots (0 where it rests in place).
		double restAway = 0;
		for (ZoneCatalog.Point spot : zone.spots())
		{
			final ZoneCatalog.Point rest = shape.restOf(zone, spot);
			restAway += (rest == null) ? 0 : rest.distance(spot);
		}
		final double restTripS = zone.spots().isEmpty() ? 0 : ((2 * restAway) / zone.spots().size()) / runSpeed;
		boolean anyFits = false;
		for (ColdGround.Type type : shape.types())
		{
			anyFits |= PhantomFightRules.livingFit(level, monsterLevel(type.npcId()), 0) == PhantomFightRules.LivingFit.FITS;
		}
		// A pack verdict pulls the free monsters within grab range of the prey (Poisson on the free density), up to the verdict.
		final double grabbable = density * Math.PI * GRAB * GRAB;
		final double[] odds = new double[Math.max(1, pack)]; // P(it pulls j more), j = 0 .. pack - 1
		double below = 0;
		double term = Math.exp(-grabbable);
		for (int j = 0; j < odds.length; j++)
		{
			odds[j] = (j == (odds.length - 1)) ? Math.max(0, 1 - below) : term;
			below += term;
			term *= grabbable / (j + 1);
		}
		double weight = 0;
		double seconds = 0;
		double exp = 0;
		double kills = 0;
		double death = 0;
		double money = 0;
		for (ColdGround.Type type : shape.types())
		{
			final PhantomFightRules.LivingFit fit = PhantomFightRules.livingFit(level, monsterLevel(type.npcId()), 0);
			if ((fit == PhantomFightRules.LivingFit.NEVER) || (anyFits && (fit == PhantomFightRules.LivingFit.LOW)))
			{
				continue;
			}
			final ColdMatchup.Row row = table.row(type.npcId());
			final Monster mob = ColdBody.monster(type.npcId());
			if ((row == null) || (mob == null) || row.full().stalemate())
			{
				continue;
			}
			// Expected aggressive joiners: the aggressive monsters whose aggro circle covers the fight (step 1b row 1), each hitting for the fight.
			double joiners = 0;
			for (ColdGround.Type other : shape.types())
			{
				if (other.aggressive() && (shape.area() > 0))
				{
					joiners += (other.count() / shape.area()) * Math.PI * other.aggroRange() * other.aggroRange();
				}
			}
			joiners = fewestOf(joiners, CANDIDATES); // the hot pick takes, of the 8 nearest, the one that pulls the fewest
			final double perKill = (moneyPerKill == null) ? 0 : moneyPerKill.applyAsDouble(type.npcId()); // shortcut: joiners count at the prey's loot though they may be another kind; weigh them by kind if mixed zones skew it
			final ColdRotation.Fight single = row.full();
			final double joinerS = single.ms() / 1000.0; // each joiner is one more kill of its own
			for (int j = 0; j < odds.length; j++)
			{
				// A pack it cannot finish is not pulled (ColdLoop fights the prey alone then).
				final ColdRotation.Fight pulledFight = (j == 0) ? null : table.pack(type.npcId(), j + 1, true);
				final boolean pulls = (pulledFight != null) && !pulledFight.stalemate();
				final ColdRotation.Fight fight = pulls ? pulledFight : single;
				final int more = pulls ? j : 0;
				if (odds[j] <= 0)
				{
					continue;
				}
				final double fightS = fight.ms() / 1000.0;
				final double taken = fight.hpTaken() + (single.hpTaken() * joiners);
				final double variance = fight.hpVariance() + (single.hpVariance() * joiners);
				// Rest: what the kills cost, less what it regains walking and pausing, made up sitting.
				final double cycleS = fightS + (joiners * joinerS) + PAUSE_S + lootS + walkS;
				final double hpDeficit = Math.max(0, (taken - fight.hpHealed()) - (hpRegen * cycleS));
				final double mpDeficit = Math.max(0, (fight.mpUsed() + (single.mpUsed() * joiners) + (fight.upkeepMpPerMs() * 1000 * cycleS)) - (mpRegen * cycleS)); // with its kept self buffs' recasts
				final double sitS = Math.max((hpRegen > 0) ? (hpDeficit / (hpRegen * SIT_OVER_STAND)) : 0, (mpRegen > 0) ? (mpDeficit / (mpRegen * SIT_OVER_STAND)) : 0);
				// The walks to the rest point and back: one trip each time it sits, and it sits once its losses take it from the
				// stand thresholds down to the sit thresholds (ColdLoop's, the hot bot's).
				final double trips = Math.max(hpDeficit / (((ColdLoop.STAND_HP - ColdLoop.SIT_HP) / 100.0) * maxHp), mpDeficit / (((ColdLoop.STAND_MP - ColdLoop.SIT_MP) / 100.0) * Math.max(1, body.getMaxMp())));
				final double restS = sitS + (trips * restTripS);
				final double killed = 1 + more + joiners;
				final double cycleExp = body.calcStat(Stat.EXPSP_RATE, mob.soloExpSp(level)[0], null, null) * killed * ((fight.pet() == null) ? 1 : fight.pet().expShare()); // a servitor out takes its share
				final ColdRotation.Fight whole = new ColdRotation.Fight(Math.round((fightS + (joiners * joinerS)) * 1000), false, fight.mpUsed(), taken, variance, fight.hpHealed(), 0, 0, java.util.Map.of(), 0, 0, fight.pet());
				final double w = type.count() * odds[j];
				weight += w;
				seconds += (w * (cycleS + restS)) / (1 - fight.upkeepCastShare()); // the time its self buffs' recasts take
				exp += w * cycleExp;
				kills += w * killed;
				money += w * killed * perKill;
				death += w * ColdMatchup.deathChance(FIGHT_HP_SHARE * maxHp, whole, 0);
			}
		}
		if (weight <= 0)
		{
			return null;
		}
		final double perCycleS = seconds / weight;
		final double cyclesPerHour = (perCycleS > 0) ? (3600 / perCycleS) : 0;
		final double deathsPerHour = cyclesPerHour * (death / weight);
		return new Worth((cyclesPerHour * (exp / weight)) - (deathsPerHour * lossPerDeath), cyclesPerHour * (kills / weight), deathsPerHour, cyclesPerHour * (money / weight));
	}

	/**
	 * Pack or single (3.0's verdict, FightSim.bestSpot with ColdHunt.paysMore): with area skills that can finish a pack
	 * (ColdRotation.packCap), the zone is judged pulling packs too, and the pack is kept when it is safe and the single
	 * target is not or it earns more, or when both are unsafe and it is the less deadly.
	 * @return its verdict and that play's worth, or null when the zone has nothing to hunt
	 */
	public static Verdict verdict(ColdMatchup table, ZoneCatalog.Zone zone, int level, int others, double lossPerDeath)
	{
		return verdict(table, zone, level, others, lossPerDeath, null);
	}

	/**
	 * @param moneyPerKill the adena one kill of a monster (by npc id) brings, or null for no adena figure
	 * @see #verdict(ColdMatchup, ZoneCatalog.Zone, int, int, double)
	 */
	public static Verdict verdict(ColdMatchup table, ZoneCatalog.Zone zone, int level, int others, double lossPerDeath, java.util.function.IntToDoubleFunction moneyPerKill)
	{
		final Worth single = worth(table, zone, level, others, lossPerDeath, 1, moneyPerKill);
		if (single == null)
		{
			return null;
		}
		final int cap = ColdRotation.packCap(table.body());
		if (cap <= 1)
		{
			return new Verdict(1, single);
		}
		final Worth pulled = worth(table, zone, level, others, lossPerDeath, cap, moneyPerKill);
		if ((pulled != null) && paysMore(pulled, single))
		{
			return new Verdict(cap, pulled);
		}
		return new Verdict(1, single);
	}

	/**
	 * @param pack the monsters its pull gathers (1: single target)
	 * @param worth what the zone gives it played that way
	 */
	public record Verdict(int pack, Worth worth)
	{
	}

	/** @return 3.0's ColdHunt.paysMore: safe beats unsafe, then the better earner; of two unsafe, the less deadly */
	static boolean paysMore(Worth candidate, Worth best)
	{
		final boolean safe = candidate.deaths() <= SAFE_DEATHS_PER_HOUR;
		final boolean bestSafe = best.deaths() <= SAFE_DEATHS_PER_HOUR;
		return (safe && (!bestSafe || (candidate.exp() > best.exp()))) || (!safe && !bestSafe && (candidate.deaths() < best.deaths()));
	}

	/**
	 * @param mean the expected joiners of one monster (Poisson)
	 * @param n how many monsters the pick weighs
	 * @return the expected joiners of the one that pulls the fewest: E[min] = sum over k of P(X >= k)^n
	 */
	static double fewestOf(double mean, int n)
	{
		if (mean <= 0)
		{
			return 0;
		}
		double expected = 0;
		double below = Math.exp(-mean); // P(X <= k-1), starting at k = 1
		double term = below; // P(X = k-1)
		for (int k = 1; k < 200; k++)
		{
			final double atLeast = Math.max(0, 1 - below);
			final double add = Math.pow(atLeast, n);
			expected += add;
			if (add < 1e-9)
			{
				break;
			}
			term *= mean / k;
			below += term;
		}
		return expected;
	}

	private static int monsterLevel(int npcId)
	{
		final Monster mob = ColdBody.monster(npcId);
		return (mob == null) ? 0 : mob.getLevel();
	}
}
