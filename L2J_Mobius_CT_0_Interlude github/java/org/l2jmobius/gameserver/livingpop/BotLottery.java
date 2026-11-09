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
		/**
		 * Gives the bot a real Lottery Ticket item (on its live character when hot, as a stored row of its own character when cold),
		 * the way the seller makes it, so the server's draw counts it.
		 * @return the ticket item's object id, or 0 when it could not be made (the bot then pays nothing)
		 */
		int issue(ColdBot bot, int draw, int enchant, int type2);

		/** @return whether the bot still holds that ticket item */
		boolean holds(ColdBot bot, int objectId);

		/** @return whether the bot is being spawned or cooled (hot-locked with no live character yet or any more): its items are not touched then */
		boolean busy(ColdBot bot);

		/** Deletes the bot's ticket item (claimed, stale or lost track of), live or stored. @return false when it could not be deleted (the caller keeps the ticket and tries again) */
		boolean remove(ColdBot bot, int objectId);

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

	/** module.ini BotLottery: off, no gambler buys a lottery ticket (a ticket it holds is still checked and paid). */
	private static volatile boolean _enabled = true;

	/** @param on module.ini BotLottery */
	public static void setEnabled(boolean on)
	{
		_enabled = on;
	}

	/**
	 * One town visit of a gambler: a held ticket is dropped (item deleted, nothing paid) when it is stale, from a reset lottery or
	 * gone from the bot; one whose draw is over is claimed (the server's prize joins the purse, the item is deleted); then a gambler
	 * with no ticket may buy one. The ticket is always a real item the server's draw counts (see {@link Desk#issue}), so the
	 * prizes it reserves cover what is paid out. Only gamblers ever get a stored character for it.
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
		if ((desk == null) || !isGambler(bot.getId()) || desk.busy(bot))
		{
			return;
		}
		final long[] held = parse(bot.getLottoTicket());
		if (held != null)
		{
			final int objectId = (int) held[4];
			if ((held[0] > desk.draw()) || ((now - held[3]) > KEEP_MS) || !desk.holds(bot, objectId))
			{
				if (!desk.remove(bot, objectId))
				{
					return; // the delete failed: keep the ticket, try again next visit
				}
				bot.setLottoTicket(null);
				events.add(new DecisionLog.Event(null, "Lost its lottery ticket for draw " + held[0] + " (reset, too old or gone from its bag)"));
				return;
			}
		}
		if ((town == null) || !TOWNS.contains(town))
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
				if (desk.remove(bot, (int) held[4]))
				{
					bot.setLottoTicket(null);
				}
				events.add(new DecisionLog.Event(null, "Its lottery ticket for draw " + held[0] + " has no draw on record and was dropped"));
				return;
			}
			final long prize = Math.max(0L, desk.prize((int) held[0], (int) held[1], (int) held[2]));
			if (!desk.remove(bot, (int) held[4]))
			{
				return; // not deleted, so not paid: the ticket is claimed again next visit
			}
			bot.setLottoTicket(null);
			if (prize > 0L)
			{
				bot.setAdena(bot.getAdena() + prize);
				EconomyLedger.get().money(EconomyLedger.Flow.LOTTERY_PRIZES, bot, town, prize);
			}
			events.add(new DecisionLog.Event(null, "Checked its lottery ticket for draw " + held[0] + " in " + town + ": " + ((prize > 0L) ? ("won " + DecisionLog.num(prize) + " adena") : "nothing")));
		}
		if (!_enabled)
		{
			return;
		}
		final long price = desk.price();
		if ((random.nextInt(100) >= VISIT_PERCENT) || !affordable(price, spare) || (bot.getAdena() < price))
		{
			return;
		}
		final int[] ticket = pick(random);
		final int draw = desk.draw();
		final int objectId = desk.issue(bot, draw, ticket[0], ticket[1]); // the item first: a bot that cannot hold one pays nothing
		if (objectId <= 0)
		{
			return;
		}
		bot.setAdena(bot.getAdena() - price);
		desk.sold(price);
		EconomyLedger.get().money(EconomyLedger.Flow.LOTTERY_TICKETS, bot, town, price);
		bot.setLottoTicket(draw + ":" + ticket[0] + ":" + ticket[1] + ":" + now + ":" + objectId);
		events.add(new DecisionLog.Event(null, "Bought a lottery ticket for draw " + draw + " in " + town + " for " + DecisionLog.num(price) + " adena, numbers " + numbers(ticket[0], ticket[1])));
	}

	/**
	 * @param text a saved ticket ("draw:enchant:type2")
	 * @return [draw, enchant, type2, boughtAt, itemObjectId], or null when there is none or it cannot be read
	 */
	public static long[] parse(String text)
	{
		if ((text == null) || text.isBlank())
		{
			return null;
		}
		// shortcut: a 4-field ticket of the first version (no item id) reads as none and is dropped, it never had a real item the draw counts; no upgrade needed
		final String[] f = text.split(":");
		try
		{
			return (f.length == 5) ? new long[]
			{
				Integer.parseInt(f[0]),
				Integer.parseInt(f[1]),
				Integer.parseInt(f[2]),
				Long.parseLong(f[3]),
				Integer.parseInt(f[4])
			} : null;
		}
		catch (NumberFormatException e)
		{
			return null; // a damaged ticket is dropped
		}
	}
}
