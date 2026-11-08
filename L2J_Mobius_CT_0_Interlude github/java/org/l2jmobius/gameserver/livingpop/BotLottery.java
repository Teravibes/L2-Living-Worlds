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
		/** @return whether the bot is a live character now (the server's draw counts only real ticket items, so only a live bot plays) */
		boolean live(ColdBot bot);

		/** @return whether the live character holds that ticket as a real item the draw counts */
		boolean holds(ColdBot bot, int draw, int enchant, int type2);

		/** @return whether that draw has been held, so its ticket can be checked */
		boolean drawn(int draw);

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

	/** A ticket not claimed in this long is dropped (MANUAL: about two weeks of sim time). */
	public static final long KEEP_MS = 14L * 24L * 3_600_000L;
	private static final java.util.logging.Logger LOGGER = java.util.logging.Logger.getLogger(BotLottery.class.getName());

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
	 * One town visit of a live (hot) gambler: a held ticket is dropped when it is stale, from a reset lottery or not a real item;
	 * one whose draw is over is claimed (the server's prize joins the purse, the ticket goes); then a gambler with no ticket may
	 * buy one. A cold bot holds and buys nothing: the server's draw counts tickets only as real items of a character, and it
	 * reserves prize shares from those counts, so a ticket kept only in the bot's row would be paid from nowhere.
	 * @param bot the bot
	 * @param town the town it is in
	 * @param spare its adena above its reserve
	 * @param now the time
	 * @param random the dice
	 * @param events where the decision is told
	 */
	public static void visit(ColdBot bot, String town, long spare, long now, Random random, List<DecisionLog.Event> events)
	{
		final Desk desk = _desk;
		if (desk == null)
		{
			return;
		}
		// shortcut: only a live bot gambles (cold bots have no character to hold the real ticket item the server's draw counts), when cold bots should play, give each a character row and write the items row as the seller does
		final boolean live = desk.live(bot);
		final long[] held = parse(bot.getLottoTicket());
		if ((held != null) && (!live || (held[0] > desk.draw()) || ((now - held[3]) > KEEP_MS) || !desk.holds(bot, (int) held[0], (int) held[1], (int) held[2])))
		{
			bot.setLottoTicket(null);
			events.add(new DecisionLog.Event(null, "Lost its lottery ticket for draw " + held[0] + " (" + (live ? "reset, too old or gone from its bag" : "no longer live") + ")"));
			return;
		}
		if ((town == null) || !TOWNS.contains(town) || !isGambler(bot.getId()) || !live)
		{
			return;
		}
		if (held != null)
		{
			if (held[0] >= desk.draw())
			{
				return; // its draw is not over: one ticket at a time
			}
			if (!desk.drawn((int) held[0]))
			{
				LOGGER.warning("BotLottery: no finished draw " + held[0] + " in the lottery table for bot " + bot.getId() + ", ticket dropped");
				bot.setLottoTicket(null);
				events.add(new DecisionLog.Event(null, "Its lottery ticket for draw " + held[0] + " has no draw on record and was dropped"));
				return;
			}
			final long prize = Math.max(0L, desk.prize((int) held[0], (int) held[1], (int) held[2]));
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
		bot.setLottoTicket(desk.draw() + ":" + ticket[0] + ":" + ticket[1] + ":" + now);
		events.add(new DecisionLog.Event(null, "Bought a lottery ticket for draw " + desk.draw() + " in " + town + " for " + DecisionLog.num(price) + " adena, numbers " + numbers(ticket[0], ticket[1])));
	}

	/**
	 * @param text a saved ticket ("draw:enchant:type2")
	 * @return [draw, enchant, type2, boughtAt] (the last as a long in index 3 of a long array), or null when there is none or it cannot be read
	 */
	public static long[] parse(String text)
	{
		if ((text == null) || text.isBlank())
		{
			return null;
		}
		final String[] f = text.split(":");
		try
		{
			return (f.length == 4) ? new long[]
			{
				Integer.parseInt(f[0]),
				Integer.parseInt(f[1]),
				Integer.parseInt(f[2]),
				Long.parseLong(f[3])
			} : null;
		}
		catch (NumberFormatException e)
		{
			return null; // a damaged ticket is dropped
		}
	}
}
