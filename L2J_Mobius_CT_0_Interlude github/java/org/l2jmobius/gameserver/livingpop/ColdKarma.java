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
import java.util.List;
import java.util.Random;

/**
 * Player killing among the bots: who is prone to it, when a strike happens, and the server's karma rules a cold bot lives by (the live character of a hot
 * bot gets them from the server itself). Pure, so the cold resolver and the tests use the same code. The karma gain of a kill is the server's own
 * {@code Formulas.calculateKarmaGain}, called where the kill is applied (LivingPk).
 * <ul>
 * <li>Karma is worked off by experience: {@code PlayerStat.addExp} takes {@link #lostByExp} for every experience point gained (not in a PvP zone).</li>
 * <li>A death takes a quarter of the karma ({@link #afterDeath}, {@code Player.doDie}) and, with karma and at least {@code MinimumPKRequiredToDrop} PKs, may
 * drop items ({@link #dropped}, {@code Player.onDieDropItem}).</li>
 * <li>Q422 Repent Your Sins takes 1 to 10 off the PK count per Sin Eater level ({@link #relieved}).</li>
 * </ul>
 */
public final class ColdKarma
{
	/** A PK-prone bot's aggression is at least this and its sociability at most {@link #PRONE_SOCIABILITY}: about 3 bots in 100 (each trait is the average of two even rolls, so each side holds 18 in 100). */
	public static final int PRONE_AGGRESSION = 70;
	public static final int PRONE_SOCIABILITY = 30;
	/** A strike's victim is 1 to this many levels below the killer: at 10 or more a victim under the Protection Blessing could not be attacked by a red name (PlayableAI.onIntentionAttack), so the cold model stays inside the gap a live bot can use. */
	public static final int MAX_LEVEL_GAP = 9;

	/**
	 * Rates.ini Karma* and Pvp.ini MinimumPKRequiredToDrop.
	 * @param chance KarmaRateDrop: the chance in 100 that a death drops anything
	 * @param equip KarmaRateDropEquip: the chance in 100 for each worn piece
	 * @param weapon KarmaRateDropEquipWeapon: the chance in 100 for the worn weapon
	 * @param item KarmaRateDropItem: the chance in 100 for each other item
	 * @param limit KarmaDropLimit: the most pieces a death drops
	 * @param pkLimit MinimumPKRequiredToDrop
	 */
	public record DropRates(int chance, int equip, int weapon, int item, int limit, int pkLimit)
	{
	}

	/**
	 * @param itemId the item
	 * @param worn whether the bot wears it
	 * @param weapon whether it is the worn weapon
	 */
	public record Piece(int itemId, boolean worn, boolean weapon)
	{
	}

	private static volatile double _chancePercent = 5.0;
	private static volatile boolean _againstPlayers = false;
	private static volatile int _repentPkKills = 10;
	private static volatile double _karmaExpLostRate = 1.0;

	private ColdKarma()
	{
	}

	/**
	 * @param chancePercent module.ini BotPkChancePercent: the chance in 100 per pass that a PK-prone bot with a target in reach strikes (0 turns it off)
	 * @param againstPlayers module.ini BotPkPlayers: whether a live PK-prone bot may strike real players too
	 * @param repentPkKills module.ini BotRepentPkKills: the PK count from which a bot goes to Q422 first
	 * @param karmaExpLostRate Rates.ini RateKarmaExpLost: the death experience loss factor of a red name
	 */
	public static void configure(double chancePercent, boolean againstPlayers, int repentPkKills, double karmaExpLostRate)
	{
		_chancePercent = Math.max(0.0, Math.min(100.0, chancePercent));
		_againstPlayers = againstPlayers;
		_repentPkKills = Math.max(1, repentPkKills);
		_karmaExpLostRate = Math.max(0.0, karmaExpLostRate);
	}

	/** @return the strike chance a pass (percent) */
	public static double chancePercent()
	{
		return _chancePercent;
	}

	/** @return whether a live bot may strike real players */
	public static boolean againstPlayers()
	{
		return _againstPlayers;
	}

	/** @return the PK count from which a bot takes Q422 first */
	public static int repentPkKills()
	{
		return _repentPkKills;
	}

	/** @return the death experience factor of a red name */
	public static double karmaExpLostRate()
	{
		return _karmaExpLostRate;
	}

	/**
	 * @param traits the bot's personality
	 * @return whether it is prone to killing players
	 */
	public static boolean prone(BotTraits traits)
	{
		return (traits.aggression() >= PRONE_AGGRESSION) && (traits.sociability() <= PRONE_SOCIABILITY);
	}

	/**
	 * @param livingBot whether the target is a living-population bot (not a real player, and not a real player's character on autopilot)
	 * @param againstPlayers module.ini BotPkPlayers
	 * @return whether a player killer may pick it: a bot always, anything else (a real player, an autopilot) only when BotPkPlayers is on
	 */
	public static boolean mayTarget(boolean livingBot, boolean againstPlayers)
	{
		return livingBot || againstPlayers;
	}

	/**
	 * @param killerLevel the aggressor's level
	 * @param victimLevel the target's level
	 * @param victimKarma the target's karma (a red name is fair game and gives no PK)
	 * @param victimPartied whether the target is in a party (it must be alone)
	 * @param sameClan whether the two are in one clan
	 * @return whether the aggressor may pick this target: weaker by 1 to {@link #MAX_LEVEL_GAP} levels, white, alone and not a clanmate
	 */
	public static boolean mayStrike(int killerLevel, int victimLevel, int victimKarma, boolean victimPartied, boolean sameClan)
	{
		final int gap = killerLevel - victimLevel;
		return (gap >= 1) && (gap <= MAX_LEVEL_GAP) && (victimKarma <= 0) && !victimPartied && !sameClan;
	}

	/**
	 * Whether the experience and deaths counted since the last pass belong to cold life only.
	 * @param lastRuns the bot's hot runs at the last pass
	 * @param runs its hot runs now
	 * @param hot whether it is hot now
	 * @return false when it was hot at some point since (the character lived those under the server's own rules, so they must not be counted again)
	 */
	public static boolean coldSince(int lastRuns, int runs, boolean hot)
	{
		return (lastRuns == runs) && !hot;
	}

	/**
	 * Player.onDieDropItem's filter on one item.
	 * @param dropable the template's isDropable
	 * @param quest a quest item
	 * @param shadow a shadow item (it has mana)
	 * @param timeLimited a time-limited item
	 * @param cursedOrHero a cursed or hero weapon (never dropped here)
	 * @param listed in KARMA_LIST_NONDROPPABLE_ITEMS or KARMA_LIST_NONDROPPABLE_PET_ITEMS
	 * @param petItem a pet's collar, food or revive item the bot keeps (ColdLife.PET_ITEMS and kin)
	 * @return whether the item may drop
	 */
	public static boolean mayDrop(boolean dropable, boolean quest, boolean shadow, boolean timeLimited, boolean cursedOrHero, boolean listed, boolean petItem)
	{
		return dropable && !quest && !shadow && !timeLimited && !cursedOrHero && !listed && !petItem;
	}

	/**
	 * @param prone whether the bot is prone to killing players
	 * @param victimFound whether a target it may pick is in its zone
	 * @param chancePercent the chance in 100 a prone bot with a target strikes in one pass
	 * @param roll an even roll from 0 to 1
	 * @return whether it strikes this pass
	 */
	public static boolean strikes(boolean prone, boolean victimFound, double chancePercent, double roll)
	{
		return prone && victimFound && ((roll * 100.0) < chancePercent);
	}

	/**
	 * Whether the victim of a won strike died without hitting back. A victim that hits back is flagged, and the server counts the kill of a flagged player as
	 * a PvP kill, not a PK ({@code Player.onKillUpdatePvPKarma}); a live bot gets this from the server, a cold one rolls it.
	 * shortcut: the chance is 2w-1 from the skirmish odds w (an even match is always hit back, nine levels up almost never); upgrade by measuring the time
	 * from the first hit to the death against a bot's reaction time.
	 * @param winChance the aggressor's chance to win (ClanGrudges.skirmishWinChance)
	 * @param roll an even roll from 0 to 1
	 * @return whether the victim died unflagged (the kill is a PK)
	 */
	public static boolean diedUnflagged(double winChance, double roll)
	{
		return roll < Math.max(0.0, (2.0 * winChance) - 1.0);
	}

	/**
	 * Formulas.calculateKarmaLost for experience gained: |exp / RateKarmaLost / modifier| / 30, whole points.
	 * @param exp the experience gained
	 * @param rateKarmaLost Rates.ini RateKarmaLost (the XP rate when -1)
	 * @param modifier the level's value in karmaLoss.xml
	 * @return the karma it works off
	 */
	public static int lostByExp(long exp, double rateKarmaLost, double modifier)
	{
		if ((exp <= 0L) || (rateKarmaLost <= 0.0) || (modifier <= 0.0))
		{
			return 0;
		}
		return (int) (((Math.abs(exp / rateKarmaLost)) / modifier) / 30);
	}

	/**
	 * Player.doDie: karma under 200 is cleared, else a quarter of it goes.
	 * @param karma the karma before the death
	 * @return the karma after it
	 */
	public static int afterDeath(int karma)
	{
		return (karma <= 0) ? 0 : ((karma < 200) ? 0 : (karma - (karma / 4)));
	}

	/**
	 * Player.onDieDropItem for a red name: with karma and enough PKs, the death drops with the chance {@code KarmaRateDrop}, and then each piece with its own
	 * chance, up to the limit.
	 * @param random the dice
	 * @param karma the karma at death
	 * @param pkKills the PK count
	 * @param rates the rates
	 * @param pieces what it carries and wears, droppable pieces only
	 * @return the pieces dropped
	 */
	public static List<Piece> dropped(Random random, int karma, int pkKills, DropRates rates, List<Piece> pieces)
	{
		final List<Piece> out = new ArrayList<>();
		if ((karma <= 0) || (pkKills < rates.pkLimit()) || (rates.chance() <= 0) || (random.nextInt(100) >= rates.chance()))
		{
			return out;
		}
		for (Piece piece : pieces)
		{
			final int percent = piece.worn() ? (piece.weapon() ? rates.weapon() : rates.equip()) : rates.item();
			if (random.nextInt(100) < percent)
			{
				out.add(piece);
				if (out.size() >= rates.limit())
				{
					break;
				}
			}
		}
		return out;
	}

	/**
	 * Q422 Repent Your Sins: a Sin Eater level takes 1 to 10 off the PK count.
	 * @param random the dice
	 * @return how many PKs one level removes
	 */
	public static int reliefRoll(Random random)
	{
		return random.nextInt(10) + 1;
	}

	/**
	 * @param pkKills the PK count
	 * @param removed what the Sin Eater removes
	 * @return the PK count after it (the quest zeroes it when it is not above what is removed)
	 */
	public static int relieved(int pkKills, int removed)
	{
		return (pkKills <= removed) ? 0 : (pkKills - removed);
	}
}
