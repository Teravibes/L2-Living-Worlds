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

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.FeatureConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.sql.ClanHallTable;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.managers.ClanHallAuctionManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.ClanHallManager;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.residences.AuctionableHall;
import org.l2jmobius.gameserver.model.residences.ClanHall;
import org.l2jmobius.gameserver.model.residences.ClanHallAuction;

/**
 * The living clans and their clan halls, run in the clan pass (see {@link ClanHalls} for the rules). A clan that can spare the money bids in the
 * server's own auction in the last day of it, pays the hall's rent the way the server takes it (from the clan warehouse; unpaid for a week, the server
 * takes the hall back), buys and drops hall functions, and its members recover faster in the hall's town. A cold leader changes the server's own
 * rows ({@link ClanHallAuction#setBid(Clan, int)}, {@link ClanHall#updateFunctions(Clan, int, int, int, long, boolean)}); a hot leader does it through its
 * live character, with the goods handed over first (as the hot level-up does).
 * <p>shortcut: the hot leader acts where it stands, it does not walk to the Auctioneer or the chamberlain first; upgrade by walking it there (HotColdHandoff errands).
 * <p>shortcut: the clan log's "won" and "lost" lines come from a pass seeing the change, so a win or loss while the module was off is not logged.
 */
final class ClanHallPass
{
	private static final Logger LOGGER = Logger.getLogger(ClanHallPass.class.getName());
	private static final Pattern SUPPORT = Pattern.compile("_support (\\d+) (\\d+)");
	/** Which of a hall's functions the support NPC lists, by the pages of its levels. */
	private static final String SUPPORT_PAGE = "data/html/clanHallManager/support%d.htm";

	private final ClanGoalDirector _goals;
	private final Map<Integer, Integer> _bidding = new HashMap<>(); // clan -> the auction it was seen bidding in
	private final Map<Integer, Integer> _owned = new HashMap<>(); // clan -> the hall it was seen owning
	private final Set<String> _bid = new HashSet<>(); // clan:auction:end already bid in (one bid per auction)
	private final Set<Integer> _busy = ConcurrentHashMap.newKeySet(); // clans whose hot leader is acting on the game thread

	ClanHallPass(ClanGoalDirector goals)
	{
		_goals = goals;
	}

	/**
	 * One pass over every living clan.
	 * @param clans the clans
	 * @param byChar the bots by character id
	 * @param now the time
	 */
	void pass(LivingClans clans, Map<Long, ColdBot> byChar, long now)
	{
		for (ClanRules.Entry entry : new ArrayList<>(clans.book().entries()))
		{
			try
			{
				final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
				final ColdBot leader = (clan == null) ? null : byChar.get((long) clan.getLeaderId());
				if (leader == null)
				{
					continue;
				}
				watch(clan);
				if ((now < clan.getDissolvingExpiryTime()) || _busy.contains(clan.getId()))
				{
					continue;
				}
				Player live = null;
				if (leader.isHotLock())
				{
					live = PhantomManager.getInstance().livingPopulationPhantoms().get(leader.getId());
					if ((live == null) || !live.isClanLeader())
					{
						continue;
					}
				}
				final long spare = clan.getWarehouse().getAdena() - ClanGoalDirector.reserve(clan, entry) - _goals.owed(clan.getId());
				final AuctionableHall hall = ClanHallTable.getInstance().getClanHallByOwner(clan);
				if (hall != null)
				{
					final Player leaderPlayer = live;
					final long budget = spare - ((long) ClanHalls.RENT_WEEKS * hall.getLease());
					if (leaderPlayer == null)
					{
						functions(clan, hall, null, budget);
					}
					else
					{
						_busy.add(clan.getId());
						ThreadPool.execute(() -> hot(clan, () -> functions(clan, hall, leaderPlayer, budget)));
					}
				}
				else if (clan.getAuctionBiddedAt() == 0)
				{
					bid(clan, leader, live, spare, now);
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: the clan hall pass failed: " + e.getMessage(), e);
			}
		}
	}

	private void hot(Clan clan, Runnable action)
	{
		try
		{
			action.run();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: the hot clan hall step of " + clan.getName() + " failed: " + e.getMessage(), e);
		}
		finally
		{
			_busy.remove(clan.getId());
		}
	}

	/** Logs what changed since the last pass: a bid won or lost, a hall lost to the unpaid rent. */
	private void watch(Clan clan)
	{
		final int id = clan.getId();
		final int hall = clan.getHideoutId();
		final int biddedAt = clan.getAuctionBiddedAt();
		final Integer was = _bidding.get(id);
		final Integer owned = _owned.get(id);
		if ((hall > 0) && (owned == null) && (was != null) && (was == hall))
		{
			LivingClans.logClan(id, "Won the clan hall " + describe(hall));
		}
		else if ((hall == 0) && (owned != null))
		{
			LivingClans.logClan(id, "Lost the clan hall " + describe(owned) + ": rent unpaid");
		}
		else if ((hall == 0) && (biddedAt == 0) && (was != null))
		{
			LivingClans.logClan(id, "Lost the auction for the clan hall " + describe(was) + ": the bid came back less the server's 10% fee");
		}
		if (hall > 0)
		{
			_owned.put(id, hall);
		}
		else
		{
			_owned.remove(id);
		}
		if (biddedAt > 0)
		{
			_bidding.put(id, biddedAt);
		}
		else
		{
			_bidding.remove(id);
		}
	}

	private static String describe(int hallId)
	{
		final ClanHall hall = ClanHallTable.getInstance().getClanHallById(hallId);
		return (hall == null) ? ("#" + hallId) : (hall.getName() + " in " + hall.getLocation());
	}

	/** A clan with no hall and no bid looks for an auction to bid in. */
	private void bid(Clan clan, ColdBot leader, Player live, long spare, long now)
	{
		if (!ClanHalls.canBid(clan.getLevel(), clan.getHideoutId(), clan.getAuctionBiddedAt(), 0))
		{
			return;
		}
		final List<ClanHalls.Offer> offers = new ArrayList<>();
		final Map<Integer, ClanHallAuction> auctions = new HashMap<>();
		for (ClanHallAuction auction : new ArrayList<>(ClanHallAuctionManager.getInstance().getAuctions()))
		{
			final AuctionableHall hall = ClanHallTable.getInstance().getAuctionableHallById(auction.getItemId());
			if ((hall == null) || (auction.getHighestBidderId() == clan.getId()) || _bid.contains(key(clan, auction)))
			{
				continue;
			}
			final ClanHalls.Offer offer = new ClanHalls.Offer(hall.getId(), hall.getLocation(), ClanHalls.needed(auction.getStartingBid(), auction.getHighestBidderMaxBid()), hall.getLease(), auction.getEndDate());
			if (ClanHalls.bids(offer, auction.getStartingBid(), spare, now))
			{
				offers.add(offer);
				auctions.put(offer.hallId(), auction);
			}
		}
		final ClanHalls.Offer pick = ClanHalls.pick(offers, leader.getTown());
		if (pick == null)
		{
			return;
		}
		final ClanHallAuction auction = auctions.get(pick.hallId());
		_bid.add(key(clan, auction));
		final int amount = (int) pick.needed();
		if (live == null)
		{
			if (auction.setBid(clan, amount))
			{
				logBid(clan, pick, amount);
			}
			return;
		}
		_busy.add(clan.getId());
		ThreadPool.execute(() -> hot(clan, () ->
		{
			auction.setBid(live, amount); // the Auctioneer's own bid: the adena leaves the clan warehouse
			if (clan.getAuctionBiddedAt() == auction.getId())
			{
				logBid(clan, pick, amount);
			}
		}));
	}

	private static String key(Clan clan, ClanHallAuction auction)
	{
		return clan.getId() + ":" + auction.getId() + ":" + auction.getEndDate();
	}

	private static void logBid(Clan clan, ClanHalls.Offer pick, int amount)
	{
		LivingClans.logClan(clan.getId(), "Bid " + amount + " adena for the clan hall " + describe(pick.hallId()));
	}

	/** The levels the server sells for each function type, from the server's own fees. */
	private static Map<Integer, List<ClanHalls.Tier>> tiers()
	{
		final Map<Integer, List<ClanHalls.Tier>> tiers = new HashMap<>();
		tiers.put(ClanHall.FUNC_RESTORE_HP, tiers(new int[]
		{
			20,
			40,
			80,
			100,
			120,
			140,
			160,
			180,
			200,
			220,
			240,
			260,
			300
		}, FeatureConfig.CH_HPREG1_FEE, FeatureConfig.CH_HPREG2_FEE, FeatureConfig.CH_HPREG3_FEE, FeatureConfig.CH_HPREG4_FEE, FeatureConfig.CH_HPREG5_FEE, FeatureConfig.CH_HPREG6_FEE, FeatureConfig.CH_HPREG7_FEE, FeatureConfig.CH_HPREG8_FEE, FeatureConfig.CH_HPREG9_FEE, FeatureConfig.CH_HPREG10_FEE, FeatureConfig.CH_HPREG11_FEE, FeatureConfig.CH_HPREG12_FEE, FeatureConfig.CH_HPREG13_FEE));
		tiers.put(ClanHall.FUNC_RESTORE_MP, tiers(new int[]
		{
			5,
			10,
			15,
			30,
			40
		}, FeatureConfig.CH_MPREG1_FEE, FeatureConfig.CH_MPREG2_FEE, FeatureConfig.CH_MPREG3_FEE, FeatureConfig.CH_MPREG4_FEE, FeatureConfig.CH_MPREG5_FEE));
		tiers.put(ClanHall.FUNC_SUPPORT, tiers(new int[]
		{
			1,
			2,
			3,
			4,
			5,
			6,
			7,
			8
		}, FeatureConfig.CH_SUPPORT1_FEE, FeatureConfig.CH_SUPPORT2_FEE, FeatureConfig.CH_SUPPORT3_FEE, FeatureConfig.CH_SUPPORT4_FEE, FeatureConfig.CH_SUPPORT5_FEE, FeatureConfig.CH_SUPPORT6_FEE, FeatureConfig.CH_SUPPORT7_FEE, FeatureConfig.CH_SUPPORT8_FEE));
		tiers.put(ClanHall.FUNC_TELEPORT, tiers(new int[]
		{
			1,
			2
		}, FeatureConfig.CH_TELE1_FEE, FeatureConfig.CH_TELE2_FEE));
		return tiers;
	}

	private static List<ClanHalls.Tier> tiers(int[] levels, int... fees)
	{
		final List<ClanHalls.Tier> tiers = new ArrayList<>();
		for (int i = 0; i < levels.length; i++)
		{
			tiers.add(new ClanHalls.Tier(levels[i], fees[i]));
		}
		return tiers;
	}

	/** @return how long a fee of each function type covers (the server's ratios) */
	private static Map<Integer, Long> periods()
	{
		return Map.of(ClanHall.FUNC_RESTORE_HP, FeatureConfig.CH_HPREG_FEE_RATIO, ClanHall.FUNC_RESTORE_MP, FeatureConfig.CH_MPREG_FEE_RATIO, ClanHall.FUNC_SUPPORT, FeatureConfig.CH_SUPPORT_FEE_RATIO, ClanHall.FUNC_TELEPORT, FeatureConfig.CH_TELE_FEE_RATIO);
	}

	private static String functionName(int type)
	{
		return switch (type)
		{
			case ClanHall.FUNC_RESTORE_HP -> "HP regeneration";
			case ClanHall.FUNC_RESTORE_MP -> "MP regeneration";
			case ClanHall.FUNC_SUPPORT -> "support buffs";
			default -> "teleport";
		};
	}

	/**
	 * Drops the functions the money no longer carries, then buys or raises the ones it can keep paying. A cold clan pays from its warehouse; a hot
	 * leader is handed the fee first and buys through the chamberlain's own rule ({@link ClanHall#updateFunctions(Player, int, int, int, long, boolean)}).
	 */
	private void functions(Clan clan, AuctionableHall hall, Player live, long budget)
	{
		final Map<Integer, Long> periods = periods();
		final List<ClanHalls.Pick> held = new ArrayList<>();
		for (int type : ClanHalls.BUYS)
		{
			final ClanHall.ClanHallFunction function = hall.getFunction(type);
			if (function != null)
			{
				held.add(new ClanHalls.Pick(type, function.getLevel(), function.getLease()));
			}
		}
		final List<Integer> dropped = ClanHalls.drops(held, periods, budget);
		for (int type : dropped)
		{
			if (change(clan, hall, live, type, 0, 0, periods.get(type), false))
			{
				LivingClans.logClan(clan.getId(), "Dropped " + functionName(type) + " in the clan hall " + describe(hall.getId()) + ": money is low");
			}
		}
		if (!dropped.isEmpty())
		{
			return;
		}
		for (ClanHalls.Pick pick : ClanHalls.pickFunctions(budget, tiers(), periods))
		{
			final ClanHall.ClanHallFunction function = hall.getFunction(pick.type());
			if ((function != null) && (function.getLevel() >= pick.level()))
			{
				continue;
			}
			if (change(clan, hall, live, pick.type(), pick.level(), (int) pick.fee(), periods.get(pick.type()), function == null))
			{
				LivingClans.logClan(clan.getId(), "Bought " + functionName(pick.type()) + " " + (((pick.type() == ClanHall.FUNC_RESTORE_HP) || (pick.type() == ClanHall.FUNC_RESTORE_MP)) ? (pick.level() + "%") : ("level " + pick.level())) + " in the clan hall " + describe(hall.getId()) + " for " + pick.fee() + " adena a " + ((pick.type() == ClanHall.FUNC_TELEPORT) ? "week" : "day"));
			}
		}
	}

	private static boolean change(Clan clan, ClanHall hall, Player live, int type, int level, int fee, long rate, boolean addNew)
	{
		if (live == null)
		{
			return hall.updateFunctions(clan, type, level, fee, rate, addNew);
		}
		if ((fee > 0) && !LivingClans.withdraw(clan, Inventory.ADENA_ID, fee))
		{
			return false;
		}
		if (fee > 0)
		{
			live.addAdena(ItemProcessType.TRANSFER, fee, null, false);
		}
		if (hall.updateFunctions(live, type, level, fee, rate, addNew))
		{
			return true;
		}
		if ((fee > 0) && live.reduceAdena(ItemProcessType.TRANSFER, fee, null, false))
		{
			LivingClans.deposit(clan, Inventory.ADENA_ID, fee); // refused: the fee goes back to the treasury
		}
		return false;
	}

	/** @return the hall of the bot's living clan when it stands in the bot's town, else null */
	private static AuctionableHall hallIn(ColdBot bot, String town)
	{
		final LivingClans clans = LivingClans.active();
		if ((clans == null) || (town == null) || (bot.getClanId() == 0L) || !clans.isLivingClan((int) bot.getClanId()))
		{
			return null;
		}
		final Clan clan = ClanTable.getInstance().getClan((int) bot.getClanId());
		final AuctionableHall hall = (clan == null) ? null : ClanHallTable.getInstance().getClanHallByOwner(clan);
		return ((hall != null) && town.equals(hall.getLocation())) ? hall : null;
	}

	/** Cold side of the hall's use: the recovery stay of a member in the hall's town (ClanHooks.recoverMs). */
	static long recoverMs(ColdBot bot, String town, long baseMs)
	{
		final AuctionableHall hall = hallIn(bot, town);
		if (hall == null)
		{
			return baseMs;
		}
		final ClanHall.ClanHallFunction hp = hall.getFunction(ClanHall.FUNC_RESTORE_HP);
		final ClanHall.ClanHallFunction mp = hall.getFunction(ClanHall.FUNC_RESTORE_MP);
		return ClanHalls.recoverMs(baseMs, (hp == null) ? 0 : hp.getLevel(), (mp == null) ? 0 : mp.getLevel());
	}

	/** @return where the hot member sits to recover: the spot inside its clan's hall in its town, or null when its clan has none there */
	static Location spot(ColdBot bot)
	{
		final AuctionableHall hall = hallIn(bot, bot.getTown());
		return ((hall == null) || (hall.getZone() == null)) ? null : hall.getZone().getSpawnLoc();
	}

	/**
	 * The hot member takes the hall's support buffs through the chamberlain's own handler, a few seconds apart (an NPC casts one at a time). Only
	 * the skills of the page of the function's level are asked for, and only while the clan still owns the hall and the member is still in it.
	 * @param player the hot character, already in the hall
	 * @param bot the row
	 */
	static void support(Player player, ColdBot bot)
	{
		final AuctionableHall hall = hallIn(bot, bot.getTown());
		final ClanHall.ClanHallFunction function = (hall == null) ? null : hall.getFunction(ClanHall.FUNC_SUPPORT);
		if ((function == null) || (function.getLevel() <= 0))
		{
			return;
		}
		final List<String> asks = new ArrayList<>();
		try
		{
			final Matcher m = SUPPORT.matcher(Files.readString(new java.io.File(ServerConfig.DATAPACK_ROOT, String.format(SUPPORT_PAGE, function.getLevel())).toPath()));
			while (m.find())
			{
				asks.add("support " + m.group(1) + " " + m.group(2));
			}
		}
		catch (Exception e)
		{
			LOGGER.fine("LivingPopulation: no support page for level " + function.getLevel() + ": " + e.getMessage());
			return;
		}
		for (int i = 0; i < asks.size(); i++)
		{
			final String ask = asks.get(i);
			ThreadPool.schedule(() ->
			{
				if (!player.isOnline() || (hall.getOwnerId() != player.getClanId()) || (hall.getZone() == null) || !hall.getZone().isInsideZone(player.getX(), player.getY(), player.getZ()))
				{
					return;
				}
				for (ClanHallManager npc : World.getInstance().getVisibleObjectsInRange(player, ClanHallManager.class, 1500))
				{
					if (npc.getClanHall() == hall)
					{
						npc.onBypassFeedback(player, ask);
						return;
					}
				}
			}, 2500L + (i * 3000L));
		}
	}
}
