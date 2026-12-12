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

/**
 * Bot adena boost (FPC-688, module.ini BotAdenaBoost and BotAdenaBoostPercent): living bots earn this much extra on the adena
 * they make by hunting, for servers where players find their bots always poor. Boosted: adena from kills and chests (cold),
 * adena a live bot picks up from its kills, and its hunting loot sold to vendors and traders (also its own town stock
 * listings when they mature to the trader). Not boosted: money that only changes hands (player trades and stores, other
 * bots, crafter pay, buy orders, refunds), raid shares and quest rewards. The extra is booked as its own ledger flow,
 * {@link EconomyLedger.Flow#ADENA_BOOST}. Off by default. Live pickups: {@link AdenaBoostPickup}.
 */
public final class AdenaBoost
{
	private static volatile boolean _enabled = false;
	private static volatile int _percent = 50;

	private AdenaBoost()
	{
	}

	/**
	 * @param enabled module.ini BotAdenaBoost
	 * @param percent module.ini BotAdenaBoostPercent: the extra on top, in percent (50 = x1.5, 100 = double), 0 to 1000
	 */
	public static void configure(boolean enabled, int percent)
	{
		_enabled = enabled;
		_percent = Math.max(0, Math.min(1000, percent));
	}

	/** @return whether the boost is on and above 0 */
	public static boolean on()
	{
		return _enabled && (_percent > 0);
	}

	/**
	 * @param earned adena a bot earned by hunting
	 * @return the extra it gets on top (0 when the boost is off)
	 */
	public static long extra(long earned)
	{
		if (!on() || (earned <= 0L))
		{
			return 0L;
		}
		return Math.min(ColdEconomy.MAX_ADENA, (earned / 100L) * _percent + ((earned % 100L) * _percent) / 100L);
	}

	/**
	 * Pays a cold bot's row the extra on what it earned by hunting, and books it.
	 * @param bot the bot
	 * @param earned what it earned
	 * @param town where, or null for its own town
	 * @return the extra paid
	 */
	public static long payRow(ColdBot bot, long earned, String town)
	{
		final long before = bot.getAdena();
		bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, before + extra(earned)));
		final long added = Math.max(0L, bot.getAdena() - before); // what the cap let in, not the reckoned bonus
		if (added > 0L)
		{
			EconomyLedger.get().money(EconomyLedger.Flow.ADENA_BOOST, bot, town, added);
		}
		return added;
	}
}
