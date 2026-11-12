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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The Grand Olympiad for cold noble bots: while the stock Olympiad is in its competition period, every
 * {@link #ROUND_MS} a noble bot signs up with its own stable chance ({@link #interest}), for a class match or a
 * non-class match as players did, and the sign-ups are paired: class matches within one class, the rest (and a class
 * match left without an opponent) in the non-class pool. A match is the duel of the two bots' raid numbers against each
 * other: each kills the other in its HP over its damage less the other's healing; the faster killer wins more often
 * ({@link #winChance}), and a match neither finishes in the battle time goes to the one that dealt more damage (a draw when
 * equal), as the stock game ends one. Points move as in the stock game (OlympiadGame): the smaller of the two points over 3
 * (class) or 5 (non-class), at most OlympiadMaxPoints, from the loser to the winner; a draw costs each side its own points
 * over 5. Pure (no game types).
 */
public final class ColdOlympiad
{
	/** MANUAL: how often the sign-ups are paired during a competition period (real time: the Olympiad runs in real time). */
	public static final long ROUND_MS = 30L * 60_000L;
	/** The stock minimum points to sign up (Olympiad.registerNoble). */
	public static final int CLASSED_MIN_POINTS = 3;
	public static final int NON_CLASSED_MIN_POINTS = 5;
	/** MANUAL: the range of a bot's chance to sign up each round (12 rounds in a 6 hour period: about 1 to 5 matches a day). */
	private static final double MIN_INTEREST = 0.1;
	private static final double MAX_INTEREST = 0.4;
	/** MANUAL: how much the faster killer is favoured (2: twice as fast wins four times in five). */
	private static final double SPEED_POWER = 2.0;

	private ColdOlympiad()
	{
	}

	/** A noble bot signing up this round: its id, its class and its points. */
	public record Entrant(long botId, int classId, int points)
	{
	}

	/** Two bots matched, in a class match or not. */
	public record Pairing(Entrant a, Entrant b, boolean classed)
	{
	}

	/** One side's numbers in a duel: its damage a second on the other, its HP and its own healing a second. */
	public record Duelist(double dps, double hp, double healPerSecond)
	{
	}

	/** @return a bot's stable chance to sign up each round */
	public static double interest(long botId)
	{
		long h = (botId ^ 0x2545F4914F6CDD1DL) * 0x9E3779B97F4A7C15L;
		h ^= (h >>> 31);
		final double roll = (h >>> 11) / (double) (1L << 53);
		return MIN_INTEREST + (roll * (MAX_INTEREST - MIN_INTEREST));
	}

	/** The match a sign-up takes: a class match, a non-class match, or none (too few points for either). */
	public enum MatchKind
	{
		CLASSED, NON_CLASSED, NONE
	}

	/**
	 * @param points the bot's points
	 * @param wantsClassed the bot's pick, a class match or not
	 * @return the match it signs up for: its pick when it has the points; a bot with the points for a class match only takes that one
	 */
	public static MatchKind matchKind(int points, boolean wantsClassed)
	{
		if ((wantsClassed && (points >= CLASSED_MIN_POINTS)) || ((points >= CLASSED_MIN_POINTS) && (points < NON_CLASSED_MIN_POINTS)))
		{
			return MatchKind.CLASSED;
		}
		return (points >= NON_CLASSED_MIN_POINTS) ? MatchKind.NON_CLASSED : MatchKind.NONE;
	}

	/**
	 * @param entrants the bots signing up this round
	 * @param dice the dice (which match type each picks, and the order of the pairing)
	 * @return the matches: class matches first (two of one class), then the non-class matches; a bot short of points for the
	 *         type it picked takes the other one, and one with no opponent sits the round out
	 */
	public static List<Pairing> pair(List<Entrant> entrants, Random dice)
	{
		final List<Entrant> order = new ArrayList<>(entrants);
		Collections.shuffle(order, dice);
		final Map<Integer, List<Entrant>> byClass = new LinkedHashMap<>();
		final List<Entrant> open = new ArrayList<>();
		for (Entrant entrant : order)
		{
			final MatchKind kind = matchKind(entrant.points(), dice.nextBoolean());
			if (kind == MatchKind.CLASSED)
			{
				byClass.computeIfAbsent(entrant.classId(), k -> new ArrayList<>()).add(entrant);
			}
			else if (kind == MatchKind.NON_CLASSED)
			{
				open.add(entrant);
			}
		}
		final List<Pairing> out = new ArrayList<>();
		for (List<Entrant> group : byClass.values())
		{
			for (int i = 0; (i + 1) < group.size(); i += 2)
			{
				out.add(new Pairing(group.get(i), group.get(i + 1), true));
			}
			if (((group.size() % 2) == 1) && (group.get(group.size() - 1).points() >= NON_CLASSED_MIN_POINTS))
			{
				open.add(group.get(group.size() - 1)); // no one of its class this round: it waits in the non-class pool instead
			}
		}
		for (int i = 0; (i + 1) < open.size(); i += 2)
		{
			out.add(new Pairing(open.get(i), open.get(i + 1), false));
		}
		return out;
	}

	/** @return the points a match moves (OlympiadGame: the smaller of the two over the divider, at most the cap) */
	public static int pointDiff(int a, int b, boolean classed, int maxPoints)
	{
		return Math.max(0, Math.min(Math.min(a, b) / (classed ? 3 : 5), maxPoints));
	}

	/** @return the seconds {@code a} takes to kill {@code b} (infinite when b heals faster than a hurts it) */
	public static double killSeconds(Duelist a, Duelist b)
	{
		final double net = a.dps() - b.healPerSecond();
		return (net <= 0.0) ? Double.POSITIVE_INFINITY : (b.hp() / net);
	}

	/** @return the chance {@code a} wins a match that is not drawn */
	public static double winChance(Duelist a, Duelist b)
	{
		final double ta = killSeconds(a, b);
		final double tb = killSeconds(b, a);
		if (Double.isInfinite(ta) && Double.isInfinite(tb))
		{
			return 0.5;
		}
		if (Double.isInfinite(ta))
		{
			return 0.0;
		}
		if (Double.isInfinite(tb))
		{
			return 1.0;
		}
		final double sa = Math.pow(tb, SPEED_POWER);
		final double sb = Math.pow(ta, SPEED_POWER);
		return sa / (sa + sb);
	}

	/**
	 * As the stock match ends (OlympiadGame.validateWinner): when both can kill the other within the time, the faster killer wins more often
	 * ({@link #winChance}); when only one can, it wins; when neither can, the one that dealt more damage in the time wins, and equal damage is a draw.
	 * @param battleSeconds the match's time limit (OlympiadBattle)
	 * @return 1 when {@code a} wins, -1 when {@code b} does, 0 for a draw
	 */
	public static int outcome(Duelist a, Duelist b, double battleSeconds, Random dice)
	{
		final boolean aKills = killSeconds(a, b) <= battleSeconds;
		final boolean bKills = killSeconds(b, a) <= battleSeconds;
		if (aKills && bKills)
		{
			return (dice.nextDouble() < winChance(a, b)) ? 1 : -1;
		}
		if (aKills || bKills)
		{
			return aKills ? 1 : -1;
		}
		return Double.compare(a.dps(), b.dps()); // the damage dealt in the same time
	}

	/** @return the points a draw costs one side (OlympiadGame: its own points over 5, at most the cap, whatever the match type) */
	public static int drawLoss(int points, int maxPoints)
	{
		return Math.max(0, Math.min(points / 5, maxPoints));
	}

	/**
	 * A duel on cold sim 4.0, settled as a siege's clash of clans is (LivingSieges): each bot as the raid host measures it on its own 4.0 body against a
	 * reference boss (its damage window, HP, defences and heals), fought both ways, each side's numbers against the other as a foe
	 * ({@link ClanRules#asFoes}). A side's strength is how much of it still stands when it has killed the other, over the time that took; the stronger
	 * wins more often (its share of the two). When neither kills the other within the battle's time, the one dealing more damage wins, as the stock
	 * match does at time out.<br>
	 * shortcut: the duel is two measured damage windows on the reference boss, not a played fight between the two bodies (no stuns, kiting or
	 * buff stealing); upgrade with a body-against-body measure when the 4.0 measurer plays one.
	 * @param a the first bot's numbers against the reference boss
	 * @param b the second's
	 * @param refPDef the reference boss's P.Def (the numbers' damage was measured on it)
	 * @param refMDef its M.Def
	 * @param params the fight's terms (one member a side, the battle's time as its longest fight)
	 * @return 1 when the first wins, -1 when the second does, 0 for a draw
	 */
	public static int duel(RaidPlanner.Member a0, RaidPlanner.Member b0, double refPDef, double refMDef, RaidPlanner.Params params, Random dice)
	{
		final RaidPlanner.Member a = alone(a0, params);
		final RaidPlanner.Member b = alone(b0, params);
		final RaidPlanner.Team aWins = RaidPlanner.fight(ClanRules.asFoes(0, List.of(asFoe(b)), refPDef, refMDef, params, 1.0, null), List.of(a), params, null);
		final RaidPlanner.Team bWins = RaidPlanner.fight(ClanRules.asFoes(0, List.of(asFoe(a)), refPDef, refMDef, params, 1.0, null), List.of(b), params, null);
		final double sa = ClanRules.clashStrength(aWins);
		final double sb = ClanRules.clashStrength(bWins);
		if ((sa + sb) <= 0.0)
		{
			return Double.compare(a.dps(), b.dps()); // time out: the damage dealt
		}
		return (dice.nextDouble() < (sa / (sa + sb))) ? 1 : -1;
	}

	/** @return the member as the other side's foe: its own heal and potions heal it (asFoes counts a healer seat's heal), so they slow the other's kill too */
	private static RaidPlanner.Member asFoe(RaidPlanner.Member alone)
	{
		return new RaidPlanner.Member(alone.id(), RaidPlanner.Seat.HEALER, alone.dps(), alone.hp(), alone.pDef(), alone.potionHps(), alone.buff(), alone.plainDps(), alone.shotSeconds(), 0.0, 0.0, alone.mDef(), alone.magicShare(), alone.shotPhase(), alone.plainPhase());
	}

	/** @return the member fighting alone: it takes the hits (the fight's tank) and its own heal, with its potions, keeps it up the whole battle */
	private static RaidPlanner.Member alone(RaidPlanner.Member m, RaidPlanner.Params params)
	{
		final double self = m.potionHps() + ((m.seat() == RaidPlanner.Seat.HEALER) ? m.healPerSecond() : 0.0);
		final double selfSeconds = (m.seat() == RaidPlanner.Seat.HEALER) ? params.maxFightSeconds() : m.potionSeconds();
		return new RaidPlanner.Member(m.id(), RaidPlanner.Seat.TANK, m.dps(), m.hp(), m.pDef(), 0.0, m.buff(), m.plainDps(), m.shotSeconds(), self, selfSeconds, m.mDef(), m.magicShare(), m.shotPhase(), m.plainPhase());
	}
}
