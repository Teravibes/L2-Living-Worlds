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
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Olympiad heroes among the bots. The stock {@code Hero} decides who is a hero (the month's top of each class from the nobles records the
 * cold Olympiad writes, so bots are chosen exactly as players are); this class is the bot's side of it: at the Monument of Heroes a hero
 * claims the status and takes the Infinity weapon that fits its class, and when its period ends the weapon goes. The weapon is gear in the
 * row (the cold model reads its stats like any weapon's); a hot bot's character is made hero by the stock code and wears it through the
 * usual gear sync. Only the weapon pick and the row edits live here, free of game types.
 */
public final class ColdHeroes
{
	/** The Monument of Heroes' weapons: Infinity Blade, Cleaver, Axe, Rod, Crusher, Scepter, Stinger, Fang, Bow, Wing, Spear. */
	public static final int[] WEAPONS =
	{
		6611,
		6612,
		6613,
		6614,
		6615,
		6616,
		6617,
		6618,
		6619,
		6620,
		6621
	};

	/** False: no bot claims the hero status, takes the hero weapon or shouts in the hero channel (cold and hot); who already is a hero keeps what it has. */
	private static volatile boolean _enabled = true;

	public static void setEnabled(boolean on)
	{
		_enabled = on;
	}

	public static boolean enabled()
	{
		return _enabled;
	}

	/** Not a hero (the same values as {@code LivingOlympiadBridge.HERO_*}). */
	public static final int NONE = 0;
	/** A hero of the month that has not claimed the status yet. */
	public static final int UNCLAIMED = 1;
	/** A hero that has claimed it. */
	public static final int HERO = 2;

	private static final String[] SHOUTS =
	{
		"Hero here, thank you all for the Olympiad month!",
		"Hero here. Anyone want to hunt with me?",
		"The Olympiad was brutal this month, thank you for the support!",
		"Looking for a party, hero on board.",
		"Heroes never rest, the next season starts soon."
	};

	private ColdHeroes()
	{
	}

	/**
	 * @param itemId an item
	 * @return whether it is one of the Monument's weapons
	 */
	public static boolean isWeapon(Integer itemId)
	{
		if (itemId == null)
		{
			return false;
		}
		for (int weapon : WEAPONS)
		{
			if (weapon == itemId)
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * The weapon a class takes at the Monument: of those its class can use (type, hands and magic as the gear rules read them), the one with the
	 * best score, the first listed on a tie.
	 * @param fit what the class wears
	 * @param items item facts
	 * @return the weapon's item id, or 0 when none of them fits the class
	 */
	public static int pick(LivingGear.Fit fit, LivingGear.Items items)
	{
		int best = 0;
		int bestScore = Integer.MIN_VALUE;
		for (int weapon : WEAPONS)
		{
			final LivingGear.Piece piece = items.piece(weapon);
			if ((piece == null) || !LivingGear.fits(piece, fit))
			{
				continue;
			}
			final int score = LivingGear.score(piece, fit);
			if (score > bestScore)
			{
				best = weapon;
				bestScore = score;
			}
		}
		return best;
	}

	/**
	 * Puts the hero weapon of a class on, in the weapon slot.
	 * @param gear what the bot wears; updated in place
	 * @param fit what its class wears
	 * @param items item facts
	 * @param removed receives what the weapon replaced (the old weapon, a shield a two-handed one pushes off)
	 * @return the piece worn, or null when it already wears one or none fits (the gear is then left alone)
	 */
	public static LivingGear.Piece wear(Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, LivingGear.Items items, List<Integer> removed)
	{
		if (isWeapon(gear.get(LivingGear.Slot.WEAPON)))
		{
			return null;
		}
		final int weapon = pick(fit, items);
		if (weapon == 0)
		{
			return null;
		}
		final LivingGear.Piece piece = items.piece(weapon);
		removed.addAll(LivingGear.put(gear, LivingGear.Slot.WEAPON, piece, items));
		return piece;
	}

	/**
	 * Takes the hero weapon off (the period ended).
	 * @param gear what the bot wears; updated in place
	 * @return whether it wore one
	 */
	public static boolean strip(Map<LivingGear.Slot, Integer> gear)
	{
		if (!isWeapon(gear.get(LivingGear.Slot.WEAPON)))
		{
			return false;
		}
		gear.remove(LivingGear.Slot.WEAPON);
		return true;
	}

	/**
	 * The row side of a bot's hero status: a hero (claimed) takes its class's weapon, anyone else loses a hero weapon it wears. What the weapon
	 * replaced goes into the bag, to be sold at the next town visit as other replaced gear is. A bot without a weapon after the period waits
	 * for its next town visit to buy one, as when a shadow weapon wears out.
	 * @param bot the bot (hot or cold; the caller makes a hot character follow the row)
	 * @param state {@link #NONE}, {@link #UNCLAIMED} or {@link #HERO}
	 * @param shop the gear shop
	 * @return what happened in plain words for its decision log, or null when nothing changed
	 */
	public static String sync(ColdBot bot, int state, ColdLife.GearShop shop)
	{
		if ((shop == null) || (bot.getGear() == null) || (state == UNCLAIMED))
		{
			return null;
		}
		final Map<LivingGear.Slot, Integer> gear = ColdLife.gearOf(bot);
		if (state == NONE)
		{
			if (!strip(gear))
			{
				return null;
			}
			ColdLife.setGear(bot, gear, shop);
			return "Its time as a hero ended: the hero weapon is gone";
		}
		final List<Integer> removed = new ArrayList<>();
		final LivingGear.Piece piece = wear(gear, ColdLife.fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel()), shop.items(), removed);
		if (piece == null)
		{
			return null;
		}
		for (int itemId : removed)
		{
			final LivingGear.Piece old = shop.items().piece(itemId);
			// shortcut: a replaced weapon that no shop buys (sell price 0, e.g. a shadow weapon) is not kept and vanishes; keep it when bots wear such weapons for long
			if ((old != null) && (old.sellPrice() > 0L))
			{
				bot.getItems().takeIn(itemId, 1L);
			}
		}
		ColdLife.setGear(bot, gear, shop);
		return "Took the " + piece.name() + " at the Monument of Heroes";
	}

	/**
	 * @param now the time
	 * @param baseMs the shout channel's usual gap
	 * @param random the dice
	 * @return when the next hero shout is due: uniform in 0.6 to 1.4 times the gap, as the ambient shouts are paced
	 */
	public static long nextShout(long now, long baseMs, Random random)
	{
		return now + Math.round(baseMs * (0.6 + (0.8 * random.nextDouble())));
	}

	/** When the next hero shout is due; one beat for every hero, cold or hot. 0 = not set yet. */
	private static final AtomicLong NEXT_SHOUT = new AtomicLong();

	/**
	 * The shared hero-chat beat: true for one caller when a shout is due (that caller speaks), false for everyone else. The first call only sets the
	 * beat, so the first shout comes a gap after the first hero is seen, not at once.
	 * @param real the real time
	 * @param baseMs the shout channel's usual gap
	 * @param random the dice
	 * @return whether the caller speaks now
	 */
	public static boolean shoutDue(long real, long baseMs, Random random)
	{
		final long due = NEXT_SHOUT.get();
		if (due == 0L)
		{
			NEXT_SHOUT.compareAndSet(0L, nextShout(real, baseMs, random));
			return false;
		}
		return (real >= due) && NEXT_SHOUT.compareAndSet(due, nextShout(real, baseMs, random));
	}

	/**
	 * @param random the dice
	 * @return something a hero says in the hero channel
	 */
	public static String shoutLine(Random random)
	{
		return SHOUTS[random.nextInt(SHOUTS.length)];
	}
}
