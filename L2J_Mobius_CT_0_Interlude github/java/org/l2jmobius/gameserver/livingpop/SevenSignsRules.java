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

import java.util.Random;

/**
 * Who may join the Seven Signs and who may be in a Catacomb or Necropolis, as the server decides it. Pure (the manager reads
 * the live {@code SevenSigns} into a {@link State}), so the standalone test lane covers it. Every rule is a port, with its source:
 * <ul>
 * <li>joining ({@code SignsPriest.java} case 4): the first class change is done, the competition period is on, the character
 * is not a member yet, and (Dusk only) its clan owns no castle while {@code AltCastleForDusk} is on; Dusk costs nothing;</li>
 * <li>entering ({@code DungeonGatekeeper.java}): a member, and in the seal validation period only the winning side and only when
 * it owns the dungeon's seal (Gnosis for a Catacomb, Avarice for a Necropolis); the {@code AltOpenCatacumbs} and
 * {@code AltOpenNecropolis} settings let everyone in;</li>
 * <li>staying ({@code SevenSigns.teleLosingCabalFromDungeons}, {@code Player.onPlayerEnter}): from the start of the results period
 * on, whoever is not on the winning side is teleported out.</li>
 * </ul>
 * <p>Seal stones (the SignsPriest menus a Dusk member is shown, {@code DuskPriest.java:57-105}): in the competition period the priestess takes
 * them for score ({@code SignsPriest.java:461} case 6, "all of them" is its choice 4 at :513), which also puts the Ancient Adena they are worth on the member's
 * account; in the validation period a member of the winning side collects that account ({@code SignsPriest.java:664-668} case 9, nothing under 3 at :671) and
 * exchanges stones for Ancient Adena at once ({@code SignsPriest.java:847} case 18); the menus with those entries are {@code dusk_priest_1b/2a/2c.htm}. A tie
 * or a loss shows neither ({@code dusk_priest_2b/2d.htm}). Every stone is worth the same in score and in Ancient Adena
 * (3 blue, 5 green, 10 red, {@code SevenSigns.java:110-116}).
 * shortcut: on a tie a member who stands in a dungeon when the period begins stays (the server ejects it once, {@code SevenSigns.java:1491}, and the
 * gatekeeper lets it straight back in); the seal a member chose does not matter to the rules (it only counts toward who owns the seals).
 */
public final class SevenSignsRules
{
	public static final int CABAL_NULL = 0; // SevenSigns.java:61
	public static final int CABAL_DUSK = 1; // SevenSigns.java:62
	public static final int CABAL_DAWN = 2; // SevenSigns.java:63

	public static final int SEAL_AVARICE = 1; // SevenSigns.java:66
	public static final int SEAL_GNOSIS = 2; // SevenSigns.java:67
	public static final int SEAL_STRIFE = 3; // SevenSigns.java:68

	public static final int PERIOD_COMP_RECRUITING = 0; // SevenSigns.java:70
	public static final int PERIOD_COMPETITION = 1; // SevenSigns.java:71
	public static final int PERIOD_COMP_RESULTS = 2; // SevenSigns.java:72
	public static final int PERIOD_SEAL_VALIDATION = 3; // SevenSigns.java:73

	public static final int STONE_BLUE = 6360; // SevenSigns.java:99
	public static final int STONE_GREEN = 6361; // SevenSigns.java:100
	public static final int STONE_RED = 6362; // SevenSigns.java:101
	public static final int ANCIENT_ADENA = 5575; // Inventory.java:76
	public static final int BLUE_VALUE = 3; // SevenSigns.java:110 (and BLUE_CONTRIB_POINTS, :114)
	public static final int GREEN_VALUE = 5; // SevenSigns.java:111 (:115)
	public static final int RED_VALUE = 10; // SevenSigns.java:112 (:116)
	/** What the priestess pays out at the least (SignsPriest.java:671). */
	public static final int MIN_CLAIM = 3;

	/** The zone kinds ({@code signs} in zones.xml). */
	public static final String CATACOMB = "catacomb";
	public static final String NECROPOLIS = "necropolis";

	/** The first class change a character needs to join (SignsPriest.java:219, {@code getPlayerClass().level() == 0} is refused). */
	public static final int JOIN_CLASS_TIER = 1;

	private SevenSignsRules()
	{
	}

	/**
	 * The Seven Signs as the rules read it.
	 * @param period the active period
	 * @param cycle the current cycle (a registration ends when the cycle does)
	 * @param winner the side ahead on points ({@code getCabalHighestScore}), {@link #CABAL_NULL} on a tie
	 * @param avariceOwner who owns the Seal of Avarice (it opens the Necropolises)
	 * @param gnosisOwner who owns the Seal of Gnosis (it opens the Catacombs)
	 * @param openCatacombs the {@code AltOpenCatacumbs} setting
	 * @param openNecropolises the {@code AltOpenNecropolis} setting
	 * @param castleDusk the {@code AltCastleForDusk} setting
	 * @param maxContribution the {@code AltMaxPlayerContrib} setting (the most score one member can contribute)
	 */
	public record State(int period, int cycle, int winner, int avariceOwner, int gnosisOwner, boolean openCatacombs, boolean openNecropolises, boolean castleDusk, int maxContribution)
	{
		/** The setting's default (Feature.ini:233) for the cap. */
		public State(int period, int cycle, int winner, int avariceOwner, int gnosisOwner, boolean openCatacombs, boolean openNecropolises, boolean castleDusk)
		{
			this(period, cycle, winner, avariceOwner, gnosisOwner, openCatacombs, openNecropolises, castleDusk, 1000000);
		}
	}

	/**
	 * @param state the Seven Signs
	 * @param tier the character's class change tier (0 for a base class)
	 * @param member whether it is a member already
	 * @param clanHasCastle whether its clan owns a castle
	 * @return whether the Dusk priestess takes it on now
	 */
	public static boolean mayJoinDusk(State state, int tier, boolean member, boolean clanHasCastle)
	{
		return (state != null) && (state.period() == PERIOD_COMPETITION) && (tier >= JOIN_CLASS_TIER) && !member && !(state.castleDusk() && clanHasCastle);
	}

	/**
	 * @param state the Seven Signs
	 * @param kind {@link #CATACOMB}, {@link #NECROPOLIS}, or null for a zone that is neither (always open)
	 * @param cabal the character's side ({@link #CABAL_NULL} for none)
	 * @return whether it may be in that dungeon now: the gatekeeper lets it in and the server does not throw it out
	 */
	public static boolean mayBeIn(State state, String kind, int cabal)
	{
		if ((kind == null) || (state == null))
		{
			return kind == null;
		}
		if (CATACOMB.equals(kind) ? state.openCatacombs() : state.openNecropolises())
		{
			return true;
		}
		if (cabal == CABAL_NULL)
		{
			return false;
		}
		if (state.period() < PERIOD_COMP_RESULTS)
		{
			return true;
		}
		if ((state.winner() == CABAL_NULL) && (state.period() >= PERIOD_COMP_RESULTS))
		{
			return true; // a tie: the gatekeeper lets any member in (DungeonGatekeeper.java:80 and :128)
		}
		final int seal = CATACOMB.equals(kind) ? state.gnosisOwner() : state.avariceOwner();
		if (state.period() == PERIOD_COMP_RESULTS)
		{
			return cabal == state.winner(); // the gatekeeper has no rule for this period, the ejection at its start does
		}
		return (cabal == state.winner()) && (seal == cabal);
	}

	/**
	 * @param blue blue stones
	 * @param green green stones
	 * @param red red stones
	 * @return the score they add, and the Ancient Adena they are worth (the same number: {@code SevenSigns.calcContributionScore} and {@code calcAncientAdenaReward}, :414 and :422)
	 */
	public static int stoneValue(long blue, long green, long red)
	{
		return (int) ((blue * BLUE_VALUE) + (green * GREEN_VALUE) + (red * RED_VALUE));
	}

	/**
	 * What "contribute all my seal stones" takes (SignsPriest.java:513-531, choice 4 of case 6): red first, then green, then blue, each only as many as fit under the cap.
	 * @param score the member's contribution score so far
	 * @param cap the most a member can contribute
	 * @param blue blue stones carried
	 * @param green green stones carried
	 * @param red red stones carried
	 * @return the blue, green and red stones taken (all zero when the cap is reached)
	 */
	public static long[] contribute(int score, int cap, long blue, long green, long red)
	{
		if (score >= cap) // SignsPriest.java:473
		{
			return new long[3];
		}
		int total = score;
		final long takeRed = Math.min(red, (cap - total) / RED_VALUE);
		total += (int) (takeRed * RED_VALUE);
		final long takeGreen = Math.min(green, (cap - total) / GREEN_VALUE);
		total += (int) (takeGreen * GREEN_VALUE);
		final long takeBlue = Math.min(blue, (cap - total) / BLUE_VALUE);
		return new long[] { takeBlue, takeGreen, takeRed };
	}

	/**
	 * @param random randomness
	 * @return one of the three seals, at random
	 */
	public static int pickSeal(Random random)
	{
		return SEAL_AVARICE + random.nextInt(SEAL_STRIFE - SEAL_AVARICE + 1);
	}
}
