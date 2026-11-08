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

import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

/**
 * A few bots buy a lottery ticket now and then on a town visit and claim it after the draw, by the server's own rules: the
 * ticket costs the server's price, goes into the server's jackpot, carries five numbers from 1 to 20 packed as the Lottery
 * Ticket Seller packs them, and wins what {@code LotteryManager.checkTicket} says. The server side is behind {@link Desk}
 * (installed by the manager, so the standalone test lane needs no game types). The money is the bot's own adena; only a prize
 * comes from the server, as it does for a player. One ticket at a time, held in the bot's row until its draw is over. Pure rules.
 */
public final class BotLottery
{
	/** The server's lottery, as the ticket seller sees it. */
	public interface Desk
	{
		/** @return the ticket price, or 0 when tickets are not on sale now (lottery off, or between sales) */
		long price();

		/** @return the number of the draw now on sale */
		int draw();

		/** @param price what a bot paid for a ticket: it joins the jackpot */
		void sold(long price);

		/**
		 * @param draw the ticket's draw
		 * @param enchant the packed numbers 1 to 16
		 * @param type2 the packed numbers 17 to 20
		 * @return the prize in adena (0 when it won nothing)
		 */
		long prize(int draw, int enchant, int type2);
	}

	/** Of every 100 bots this many have the gambling streak (MANUAL: a small share). */
	public static final int GAMBLER_PERCENT = 8;
	/** A ticket may cost at most this many percent of the bot's spare adena (MANUAL: a tiny slice). */
	public static final int SPEND_PERCENT = 2;
	/** Of every 100 town visits of a gambler this many, with no ticket held, buy one (MANUAL). */
	public static final int VISIT_PERCENT = 20;
	/** The towns with a Lottery Ticket Seller (the spawn files); Dark Elf, Dwarven and Orc villages, Schuttgart and Giran Harbor have none. */
	public static final Set<String> TOWNS = Set.of("Aden", "Dion", "Elven Village", "Giran", "Gludin Village", "Gludio", "Goddard", "Heine", "Hunters Village", "Oren", "Rune", "Talking Island Village");
	private static final long SALT = 0x6C6F74746FL; // "lotto"

	private static volatile Desk _desk;

	private BotLottery()
	{
	}

	/** @param desk the server's lottery (null turns the bots' play off, as in the standalone tests) */
	public static void install(Desk desk)
	{
		_desk = desk;
	}

	/**
	 * @param botId the bot's row id
	 * @return whether it has the gambling streak, always the same for the same id (rolled apart from its traits, so saved traits stay as they are)
	 */
	public static boolean isGambler(long botId)
	{
		return new Random(botId ^ SALT).nextInt(100) < GAMBLER_PERCENT;
	}

	/**
	 * @param price a ticket's price
	 * @param spare the bot's adena above its operating reserve
	 * @return whether the ticket stays within {@link #SPEND_PERCENT} of it
	 */
	public static boolean affordable(long price, long spare)
	{
		return (price > 0L) && (spare > 0L) && ((price * 100L) <= (spare * SPEND_PERCENT));
	}

	/**
	 * @param random the dice
	 * @return five different numbers from 1 to 20, packed as the seller packs them: [numbers 1 to 16, numbers 17 to 20]
	 */
	public static int[] pick(Random random)
	{
		final Set<Integer> numbers = new TreeSet<>();
		while (numbers.size() < 5)
		{
			numbers.add(1 + random.nextInt(20));
		}
		int enchant = 0;
		int type2 = 0;
		for (int n : numbers)
		{
			if (n < 17)
			{
				enchant += 1 << (n - 1);
			}
			else
			{
				type2 += 1 << (n - 17);
			}
		}
		return new int[]
		{
			enchant,
			type2
		};
	}

	/** @return the numbers a packed ticket stands for, for the log */
	public static List<Integer> numbers(int enchant, int type2)
	{
		final List<Integer> list = new java.util.ArrayList<>();
		for (int n = 1; n <= 20; n++)
		{
			if ((n < 17) ? ((enchant & (1 << (n - 1))) != 0) : ((type2 & (1 << (n - 17))) != 0))
			{
				list.add(n);
			}
		}
		return list;
	}

	/**
	 * One town visit: a held ticket whose draw is over is claimed (its prize joins the purse, the ticket goes), then a gambler with
	 * no ticket may buy one. Only in a town with a seller and for a bot with the streak.
	 * @param bot the bot
	 * @param town the town it is in
	 * @param spare its adena above its reserve
	 * @param random the dice
	 * @param events where the decision is told
	 */
	public static void visit(ColdBot bot, String town, long spare, Random random, List<DecisionLog.Event> events)
	{
		// shortcut: settled at the end of the town visit with no walk to the seller, and skipped on visits that end early (shot or craft trips), when a bot should walk to the seller
		final Desk desk = _desk;
		if ((desk == null) || (town == null) || !TOWNS.contains(town) || !isGambler(bot.getId()))
		{
			return;
		}
		final int[] held = parse(bot.getLottoTicket());
		if (held != null)
		{
			if (held[0] >= desk.draw())
			{
				return; // its draw is not over: one ticket at a time
			}
			final long prize = Math.max(0L, desk.prize(held[0], held[1], held[2]));
			bot.setLottoTicket(null);
			if (prize > 0L)
			{
				bot.setAdena(bot.getAdena() + prize);
				EconomyLedger.get().money(EconomyLedger.Flow.LOTTERY_PRIZES, bot, town, prize);
			}
			events.add(new DecisionLog.Event(null, "Checked its lottery ticket for draw " + held[0] + " in " + town + ": " + ((prize > 0L) ? ("won " + DecisionLog.num(prize) + " adena") : "nothing")));
		}
		final long price = desk.price();
		if ((random.nextInt(100) >= VISIT_PERCENT) || !affordable(price, spare) || (bot.getAdena() < price))
		{
			return;
		}
		final int[] ticket = pick(random);
		bot.setAdena(bot.getAdena() - price);
		desk.sold(price);
		EconomyLedger.get().money(EconomyLedger.Flow.LOTTERY_TICKETS, bot, town, price);
		bot.setLottoTicket(desk.draw() + ":" + ticket[0] + ":" + ticket[1]);
		events.add(new DecisionLog.Event(null, "Bought a lottery ticket for draw " + desk.draw() + " in " + town + " for " + DecisionLog.num(price) + " adena, numbers " + numbers(ticket[0], ticket[1])));
	}

	/**
	 * @param text a saved ticket ("draw:enchant:type2")
	 * @return [draw, enchant, type2], or null when there is none or it cannot be read
	 */
	public static int[] parse(String text)
	{
		if ((text == null) || text.isBlank())
		{
			return null;
		}
		final String[] f = text.split(":");
		try
		{
			return (f.length == 3) ? new int[]
			{
				Integer.parseInt(f[0]),
				Integer.parseInt(f[1]),
				Integer.parseInt(f[2])
			} : null;
		}
		catch (NumberFormatException e)
		{
			return null; // a damaged ticket is dropped
		}
	}
}
