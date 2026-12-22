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
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;

/**
 * The goals of the living clans beyond levelling (Phase 3), run in the clan pass on the population thread. Each pass the leader of
 * every living clan works its goals ({@link ClanGoals}): it hands the warehouse's gear to the members it suits best, buys what a goal
 * lacks with the treasury from the cheapest seller (a real player's store at a fair price, the town stock, an NPC shop), asks the raid
 * director for a clan raid, and gathers materials for a clan crafter. Goals and the clan log are in the clan book; the items and adena
 * are real rows of the clan warehouse, moved with the server's own container code, so a restart keeps everything.
 * <p>Only cold members are handed gear or bought for: a hot member shops with its live character, and real players in a bot clan get
 * nothing automatically (user decision 4: they take from the warehouse as officers).
 * <p>Each goal spends from a lifetime allowance it keeps in the clan book ({@link ClanGoals#assess}), and only warehouse pieces the
 * clan itself put in (a member's outgrown piece, a purchase) are handed out: the ledger marks them by object id, so a player's
 * deposit stays where the player left it (user decisions, 2026-10-29). Materials count toward a craft whoever put them in.
 * <p>shortcut: a piece a bot wears is kept by its item id only, so an enchanted piece from a player's store is worn as a plain one.
 */
final class ClanGoalDirector
{
	private static final Logger LOGGER = Logger.getLogger(ClanGoalDirector.class.getName());

	/** What the director needs from the manager. */
	interface Host
	{
		/** @return the world the bots live in, or null when travel is off (then no goal works) */
		ColdLife.Context life();

		/** @return the raid director, or null when raids are off */
		RaidDirector raids();

		/** @return what the town trader pays for one */
		long traderPrice(int itemId);

		/** @return the town stock that sells the item, one seller per town, at what a bot pays for stock */
		List<ClanGoals.Seller> stockSellers(int itemId);

		/** Takes items out of a town's stock for a clan. @return what was taken, for {@link #restoreStock}, or null when that many were not there */
		Object takeStock(String town, int itemId, long count);

		/** Puts back what {@link #takeStock} took (the clan could not take delivery). */
		void restoreStock(Object receipt);

		/** Records a delivered stock sale in the economy ledger. */
		void stockSold(String town, int itemId, long count);

		/** @return what an NPC shop asks for one, or 0 when no shop sells it */
		long shopPrice(int itemId);

		/** @return how a party battle between clans at war measures bots for a fight at this top level, or null when there is no measure (cold 4.0 and raids on are needed) */
		default ClanWars.PartyMeasure partyMeasure(int level)
		{
			return null;
		}
	}

	/** What one purchase brought: how many arrived and what they cost the treasury. */
	private record Bought(int count, long spent)
	{
	}

	private static final Bought NONE = new Bought(0, 0L);

	private final LivingClans _clans;
	private final ClanGoals.Ledger _ledger;
	private final ColdBotDao _dao;
	private final Random _random;

	ClanGoalDirector(LivingClans clans, ClanGoals.Ledger ledger, ColdBotDao dao, Random random)
	{
		_clans = clans;
		_ledger = ledger;
		_dao = dao;
		_random = random;
	}

	/**
	 * One pass over every living clan.
	 * @param now the time
	 * @param bots the bots
	 * @param byChar the bots by character id
	 * @param host the manager
	 */
	void pass(long now, List<ColdBot> bots, Map<Long, ColdBot> byChar, Host host)
	{
		final ColdLife.Context life = (host == null) ? null : host.life();
		final ClanGoals.Settings settings = LivingClans.goalSettings();
		final Map<Integer, List<ColdBot>> mates = new HashMap<>();
		final Map<Long, Integer> clanOf = new HashMap<>();
		final PlayerClanGoals desk = PLAYER;
		final boolean playerClans = (desk != null) && desk.on();
		for (ColdBot bot : bots)
		{
			// A real player's clan with bots in it joins the views while the clan desk runs (FPC-754): its bots keep what its goals need and
			// share gear when its leader lets them.
			if ((bot.getClanId() != 0L) && (_clans.isLivingClan((int) bot.getClanId()) || playerClans))
			{
				mates.computeIfAbsent((int) bot.getClanId(), id -> new ArrayList<>()).add(bot);
				clanOf.put(bot.getId(), (int) bot.getClanId());
			}
		}
		LivingClans.setViews(mates, clanOf);
		if (life == null)
		{
			LivingClans.setWants(Map.of());
			return;
		}
		final RaidDirector raids = host.raids();
		final List<RaidDirector.ClanResult> results = (raids == null) ? List.of() : raids.takeClanResults();
		final Map<Integer, Map<Integer, Long>> wants = new HashMap<>();
		for (ClanRules.Entry entry : _clans.book().entries())
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			final ColdBot leader = (clan == null) ? null : byChar.get((long) clan.getLeaderId());
			if (leader == null)
			{
				continue;
			}
			final List<ColdBot> members = mates.getOrDefault(clan.getId(), List.of());
			final Set<Integer> present = new HashSet<>();
			for (Item item : clan.getWarehouse().getItems())
			{
				present.add(item.getObjectId());
			}
			_ledger.keepShared(clan.getId(), present); // a marked piece a player took out (or that is gone) loses its mark
			final List<ClanGoals.Goal> next = new ArrayList<>();
			for (ClanGoals.Goal goal : _ledger.goals(clan.getId()))
			{
				final ClanGoals.Goal kept = work(goal, clan, entry, members, now, life, host, results, settings);
				if (kept != null)
				{
					next.add(kept);
				}
			}
			choose(next, clan, entry, members, leader, now, life, host, settings);
			_ledger.setGoals(clan.getId(), next);
			final Map<Integer, Long> needs = needs(clan, next, life);
			if (!needs.isEmpty())
			{
				wants.put(clan.getId(), needs);
			}
			if (settings.shareGear())
			{
				store(clan, members, life, needs, now);
				handOut(clan, members, life, settings, now);
			}
		}
		if (playerClans)
		{
			playerPass(mates, life, host, settings, now, wants, desk);
			desk.passDone();
		}
		LivingClans.setWants(wants);
	}

	// ===== Real players' clans: the clan desk (FPC-754, FPC-758) =====

	/** What the director needs from the clan desk for the real players' clans with bots in them. */
	interface PlayerClanGoals
	{
		/** @return whether the clan desk runs */
		boolean on();

		/** @return whether the clan's bots take gear from its warehouse (the leader's setting) */
		boolean shares(int clanId);

		/** @return whether the clan's bots are handed marked warehouse pieces: gear sharing on, or raid loot "bots take upgrades" */
		boolean handsOut(int clanId);

		/** @return the clan's goals */
		List<PlayerClanRules.Goal> clanGoals(int clanId);

		/** Books what a goal spent in the pass. */
		void put(int clanId, PlayerClanRules.Goal goal);

		/** The pass is over: the desk saves what changed. */
		void passDone();

		/** What a goal is doing, for the page. */
		void state(int clanId, int goalId, String text);

		/**
		 * Keeps a farm want open for the clan's hunters (or takes it down with 0).
		 * @param itemId the item wanted (the goal's own, or a craft's material)
		 * @param missing how many are still lacking
		 */
		void farm(int clanId, PlayerClanRules.Goal goal, int itemId, long missing, long now);

		/** Takes down every farm want of a goal. */
		void unfarm(int clanId, PlayerClanRules.Goal goal);

		/** @return the most of the treasury one goal spends in one pass, in percent */
		double treasuryPercent();
	}

	/** The clan desk, set while it runs. */
	static volatile PlayerClanGoals PLAYER;

	/** One pass over the real players' clans with bots in them: shared gear, stored materials, and their goals. */
	private void playerPass(Map<Integer, List<ColdBot>> mates, ColdLife.Context life, Host host, ClanGoals.Settings settings, long now, Map<Integer, Map<Integer, Long>> wants, PlayerClanGoals desk)
	{
		for (Map.Entry<Integer, List<ColdBot>> entry : mates.entrySet())
		{
			final int clanId = entry.getKey();
			final Clan clan = _clans.isLivingClan(clanId) ? null : ClanTable.getInstance().getClan(clanId);
			if (clan == null)
			{
				continue;
			}
			try
			{
				final List<ColdBot> members = entry.getValue();
				final Set<Integer> present = new HashSet<>();
				for (Item item : clan.getWarehouse().getItems())
				{
					present.add(item.getObjectId());
				}
				_ledger.keepShared(clanId, present);
				final ColdLife.GearShop shop = life.gear();
				if (!desk.shares(clanId))
				{
					_ledger.unlendAll(clanId); // sharing off: the players' deposits lent while it was on are theirs again (FPC-805)
				}
				else if (shop != null)
				{
					// With the leader's setting on, every piece of gear in the warehouse is the clan's to hand out, a player's deposit too,
					// lent only for as long as the setting stays on.
					for (Item item : clan.getWarehouse().getItems())
					{
						if (!item.isStackable() && shop.wearable(item.getId()) && (shop.items().piece(item.getId()) != null))
						{
							_ledger.lend(clanId, item.getObjectId());
						}
					}
				}
				final Map<Integer, Long> needs = new HashMap<>();
				for (PlayerClanRules.Goal goal : desk.clanGoals(clanId))
				{
					workPlayerGoal(clan, members, goal, life, host, settings, now, needs, desk);
				}
				if (!needs.isEmpty())
				{
					wants.put(clanId, needs);
				}
				store(clan, members, life, needs, now);
				if (desk.handsOut(clanId))
				{
					handOut(clan, members, life, settings, now); // only the pieces marked as the clan's
				}
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: the clan desk pass of clan " + clan.getName() + " failed: " + e.getMessage(), e);
			}
		}
	}

	/** One goal of a player's clan (FPC-758): buy, farm or craft toward the count the leader set. */
	private void workPlayerGoal(Clan clan, List<ColdBot> members, PlayerClanRules.Goal goal, ColdLife.Context life, Host host, ClanGoals.Settings settings, long now, Map<Integer, Long> needs, PlayerClanGoals desk)
	{
		final int clanId = clan.getId();
		if (goal.paused())
		{
			desk.unfarm(clanId, goal);
			desk.state(clanId, goal.id(), "Paused");
			return;
		}
		final long missing = PlayerClanRules.missing(held(clan, goal.itemId()), goal);
		if (missing <= 0L)
		{
			desk.unfarm(clanId, goal);
			desk.state(clanId, goal.id(), "Stocked");
			return;
		}
		if (goal.approach() == PlayerClanRules.Approach.CRAFT)
		{
			craftPlayerGoal(clan, members, goal, missing, life, host, settings, now, needs, desk);
			return;
		}
		PlayerClanRules.Goal current = goal;
		final List<String> state = new ArrayList<>();
		if (goal.approach().buys())
		{
			final long[] bought = buyCapped(clan, goal.itemId(), missing, current, host, settings, now, "for the clan goal", passShare(clan, desk.treasuryPercent()));
			current = current.spending(bought[1]);
			if (bought[0] > 0L)
			{
				state.add("bought " + bought[0]);
			}
		}
		final long still = PlayerClanRules.missing(held(clan, goal.itemId()), current);
		if (goal.approach().farms() && (still > 0L))
		{
			needs.merge(goal.itemId(), still, Long::sum);
			desk.farm(clanId, current, goal.itemId(), still, now);
			state.add("bots farming it");
		}
		else
		{
			desk.unfarm(clanId, current);
			if (still > 0L)
			{
				state.add(state.isEmpty() ? "nobody sells it at that price" : "waiting for sellers");
			}
		}
		desk.put(clanId, current);
		desk.state(clanId, goal.id(), state.isEmpty() ? "Working" : capital(String.join(", ", state)));
	}

	/**
	 * A craft goal: the materials of one craft are gathered (the members keep and store them, the hunters farm them, and after
	 * CraftBuyAfterHours the treasury buys the rest), then a clan crafter that can make it does.
	 * shortcut: the crafter crafts in the clan pass from the clan warehouse, without walking to a workshop, as a living clan's craft
	 * goal reads its materials from the warehouse.
	 */
	private void craftPlayerGoal(Clan clan, List<ColdBot> members, PlayerClanRules.Goal goal, long missing, ColdLife.Context life, Host host, ClanGoals.Settings settings, long now, Map<Integer, Long> needs, PlayerClanGoals desk)
	{
		final int clanId = clan.getId();
		final ColdLife.Workshop workshop = life.workshop();
		final GearCrafting.Recipe recipe = (workshop == null) ? null : recipe(workshop, goal.itemId());
		if (recipe == null)
		{
			desk.unfarm(clanId, goal);
			desk.state(clanId, goal.id(), "No recipe makes it");
			return;
		}
		final ColdBot crafter = playerCrafter(members, goal, recipe, life);
		if (crafter == null)
		{
			desk.unfarm(clanId, goal);
			desk.state(clanId, goal.id(), "No clan crafter can make it");
			return;
		}
		PlayerClanRules.Goal current = goal;
		if ((now - goal.setAt()) >= settings.craftBuyAfterMs())
		{
			// One share of the treasury for the whole goal in this pass, worked out before the first buy: every material's cost comes
			// out of it, so a craft of several missing materials spends no more than a goal that buys one item (FPC-804).
			long share = passShare(clan, desk.treasuryPercent());
			for (Map.Entry<Integer, Integer> need : recipe.ingredients().entrySet())
			{
				final long lack = need.getValue() - held(clan, need.getKey());
				if ((lack > 0L) && (share > 0L))
				{
					final long spent = buyCapped(clan, need.getKey(), lack, current.pausedAs(false), host, settings, now, "for the craft of " + name(goal.itemId()), share)[1];
					current = current.spending(spent);
					share = Math.max(0L, share - spent);
				}
			}
		}
		boolean ready = true;
		int lacking = 0;
		for (Map.Entry<Integer, Integer> need : recipe.ingredients().entrySet())
		{
			final long lack = need.getValue() - held(clan, need.getKey());
			if (lack > 0L)
			{
				ready = false;
				lacking++;
				needs.merge(need.getKey(), lack, Long::sum);
				desk.farm(clanId, current, need.getKey(), lack, now);
			}
			else
			{
				desk.farm(clanId, current, need.getKey(), 0L, now);
			}
		}
		if (ready && clan.getWarehouse().validateCapacity(1))
		{
			// All or nothing (FPC-806): a material a player took out of the warehouse in the meantime, or a product that does not go in,
			// puts every material already taken back, so a failed craft never costs the clan its materials.
			final Map<Integer, Integer> taken = new LinkedHashMap<>();
			for (Map.Entry<Integer, Integer> need : recipe.ingredients().entrySet())
			{
				if (!LivingClans.withdraw(clan, need.getKey(), need.getValue()))
				{
					break;
				}
				taken.put(need.getKey(), need.getValue());
			}
			final boolean crafted = (taken.size() == recipe.ingredients().size()) && putIn(clan, recipe.productId(), recipe.perCraft());
			if (!crafted)
			{
				for (Map.Entry<Integer, Integer> back : taken.entrySet())
				{
					if (!putIn(clan, back.getKey(), back.getValue()))
					{
						LOGGER.warning("LivingPopulation: clan " + clan.getName() + " could not get back " + back.getValue() + " " + name(back.getKey()) + " after a failed craft of " + name(recipe.productId()) + ".");
						_ledger.log(clanId, now, "Could not put back " + back.getValue() + " " + name(back.getKey()) + " after a failed craft of " + name(recipe.productId()) + " (warehouse full?)"); // FPC-821: the leader sees the loss in the clan log
					}
				}
			}
			if (crafted)
			{
				_ledger.log(clanId, now, crafter.getName() + " crafted " + recipe.perCraft() + " " + name(recipe.productId()) + " for the clan goal");
				crafter.getDecisions().add(now, null, "Crafted " + recipe.perCraft() + " " + name(recipe.productId()) + " for its clan's goal");
				desk.put(clanId, current);
				desk.state(clanId, goal.id(), crafter.getName() + " crafted " + recipe.perCraft());
				return;
			}
			LOGGER.warning("LivingPopulation: clan " + clan.getName() + " could not take the materials of " + name(recipe.productId()) + " from its warehouse.");
		}
		desk.put(clanId, current);
		desk.state(clanId, goal.id(), ready ? "Warehouse full" : ("Gathering " + lacking + " material(s), " + crafter.getName() + " crafts"));
	}

	/**
	 * @return the goal's named crafter, else a cold clan crafter whose level allows the recipe's grade and craft level, or null.
	 * shortcut: like a living clan's craft goal, the crafter need not hold the recipe itself.
	 */
	private static ColdBot playerCrafter(List<ColdBot> members, PlayerClanRules.Goal goal, GearCrafting.Recipe recipe, ColdLife.Context life)
	{
		final ColdLife.Workshop workshop = life.workshop();
		if ((workshop == null) || (workshop.gearParams() == null))
		{
			return null;
		}
		final List<ColdBot> order = new ArrayList<>();
		for (long id : goal.bots())
		{
			final ColdBot named = find(members, id);
			if (named != null)
			{
				order.add(named);
			}
		}
		order.addAll(members);
		for (ColdBot member : order)
		{
			final Crafters.Trade trade = member.isHotLock() ? null : workshop.trade(member);
			if ((trade != null) && (trade != Crafters.Trade.SHOTS) && (recipe.grade() <= LivingSupplies.gradeFor(member.getLevel())) && (recipe.craftLevel() <= GearCrafting.craftLevelFor(member.getLevel())))
			{
				return member;
			}
		}
		return null;
	}

	/** @return the adena one player clan goal may spend in this clan pass: {@code treasuryPercent} of the treasury as it is now */
	private static long passShare(Clan clan, double treasuryPercent)
	{
		return (long) Math.floor((clan.getWarehouse().getAdena() * Math.max(0.0, Math.min(100.0, treasuryPercent))) / 100.0);
	}

	/**
	 * Buys for a player clan's goal: within the goal's price per piece and what is left of its budget, and at most {@code share}, what is
	 * left of the goal's share of the treasury in this pass ({@link #passShare}).
	 * @return how many arrived, and what they cost
	 */
	private long[] buyCapped(Clan clan, int itemId, long missing, PlayerClanRules.Goal goal, Host host, ClanGoals.Settings settings, long now, String why, long share)
	{
		if ((missing < 1L) || (share < 1L) || !clan.getWarehouse().validateCapacity(1))
		{
			return new long[2];
		}
		final long budget = Math.min(share, goal.left());
		final int count = (int) Math.min(Integer.MAX_VALUE, missing);
		final List<ClanGoals.Seller> offers = new ArrayList<>();
		for (ClanGoals.Seller seller : sellers(clan, itemId, count, host.shopPrice(itemId), host))
		{
			if ((goal.maxPrice() <= 0L) || (seller.unitPrice() <= goal.maxPrice()))
			{
				offers.add(seller);
			}
		}
		final long cap = (goal.maxPrice() > 0L) ? goal.maxPrice() : ClanGoals.fairCap(host.traderPrice(itemId), settings);
		long bought = 0L;
		long spent = 0L;
		for (ClanGoals.Seller seller : ClanGoals.cheapest(offers, count, budget, cap))
		{
			final long cost = buyFrom(clan, itemId, seller, host, now, why);
			if (cost <= 0L)
			{
				break;
			}
			bought += seller.count();
			spent += cost;
		}
		return new long[]
		{
			bought,
			spent
		};
	}

	private static String capital(String text)
	{
		return text.isEmpty() ? text : (Character.toUpperCase(text.charAt(0)) + text.substring(1));
	}

	/** @return the goal still being worked, or null when it is reached or dropped (logged either way) */
	private ClanGoals.Goal work(ClanGoals.Goal saved, Clan clan, ClanRules.Entry entry, List<ColdBot> members, long now, ColdLife.Context life, Host host, List<RaidDirector.ClanResult> results, ClanGoals.Settings settings)
	{
		final int clanId = clan.getId();
		final long reserve = reserve(clan, entry);
		ClanGoals.Goal goal = ClanGoals.assess(saved, clan.getWarehouse().getAdena(), reserve, settings);
		if ((saved.allowance() >= 0L) && (saved.spent() > 0L) && (goal.allowance() > saved.allowance())) // an unspent goal follows the treasury quietly (FPC-439)
		{
			_ledger.log(clanId, now, "Raised the budget for " + describe(goal, members, host.raids()) + " to " + DecisionLog.num(goal.allowance()) + " adena after new income");
		}
		final ColdBot member = (goal.forBot() == 0L) ? null : find(members, goal.forBot());
		switch (goal.kind())
		{
			case LEVEL:
			{
				if (clan.getLevel() >= goal.target())
				{
					_ledger.log(clanId, now, "Reached clan level " + clan.getLevel());
					return null;
				}
				if (ClanGoals.stale(goal, now, settings))
				{
					_ledger.log(clanId, now, "Gave up on clan level " + goal.target() + " for now");
					_ledger.rest(clanId, goal, now + settings.retryMs());
					return null;
				}
				final ClanRules.Cost cost = ClanRules.levelCost(clan.getLevel());
				if ((cost != null) && (cost.item() != 0) && (clan.getWarehouse().getItemByItemId(cost.item()) == null) && !memberHolds(members, cost.item()))
				{
					// The level needs an item no member has found: the treasury buys it, never from an NPC shop (none sells it).
					final Bought bought = buy(clan, cost.item(), 1, ClanGoals.spendable(goal, clan.getWarehouse().getAdena(), reserve, settings), 0L, host, settings, now, "for the next clan level");
					goal = goal.spending(bought.spent());
					if (bought.count() < 1)
					{
						// Parked (user decision, 2026-10-29): nobody sells it within what the goal may spend. Set again once someone does.
						_ledger.log(clanId, now, "Put clan level " + goal.target() + " aside: nobody sells " + name(cost.item()) + " at a price the treasury can pay");
						return null;
					}
				}
				return goal;
			}
			case GEAR:
			{
				if ((member == null) || ColdLife.wears(member, goal.target()))
				{
					return null; // it left the clan, or it already wears it (handed out or found)
				}
				if (ColdLife.wearGain(member, goal.target(), life) <= 0)
				{
					_ledger.log(clanId, now, member.getName() + " no longer needs " + name(goal.target()));
					return null;
				}
				if (ClanGoals.stale(goal, now, settings))
				{
					_ledger.log(clanId, now, "Could not get " + name(goal.target()) + " for " + member.getName() + " in time");
					_ledger.rest(clanId, goal, now + settings.retryMs());
					return null;
				}
				if (member.isHotLock())
				{
					return goal; // it is played live: handed nothing until it is cold again
				}
				// A shop's price, or what the member itself would pay another player for it (the gear trade), as when it shops.
				final LivingGear.Change wish = ColdLife.clanWish(member, life);
				final long shopPrice = ((wish != null) && (wish.piece().itemId() == goal.target())) ? wish.price() : host.shopPrice(goal.target());
				int piece = sharedPiece(clan, goal.target()); // a piece a player put in is never handed out
				if (piece == 0)
				{
					final Bought bought = buy(clan, goal.target(), 1, ClanGoals.spendable(goal, clan.getWarehouse().getAdena(), reserve, settings), shopPrice, host, settings, now, "for " + member.getName());
					goal = goal.spending(bought.spent());
					piece = (bought.count() < 1) ? 0 : sharedPiece(clan, goal.target());
					if (piece == 0)
					{
						return goal; // nobody sells it at a price the goal can pay: it waits
					}
				}
				return give(clan, member, piece, life, now) ? null : goal;
			}
			case CRAFT:
			{
				final ColdLife.Workshop workshop = life.workshop();
				final GearOrders.Order order = ((workshop == null) || (member == null)) ? null : workshop.gearOrder(member.getId());
				if (order == null)
				{
					return null; // its wish is gone (it bought the piece, or left the clan)
				}
				if (order.state() != GearOrders.State.WISH)
				{
					final ColdBot crafter = find(members, order.crafter());
					_ledger.log(clanId, now, ((crafter != null) ? (crafter.getName() + " is crafting ") : "A crafter took up ") + name(goal.target()) + " for " + member.getName());
					return null;
				}
				if (ClanGoals.stale(goal, now, settings) || (crafterOf(members, life) == null))
				{
					_ledger.log(clanId, now, "Dropped the craft of " + name(goal.target()) + " for " + member.getName());
					_ledger.rest(clanId, goal, now + settings.retryMs());
					return null;
				}
				final GearCrafting.Recipe recipe = recipe(workshop, goal.target());
				if (recipe == null)
				{
					return null;
				}
				if ((now - goal.setAt()) >= settings.craftBuyAfterMs())
				{
					// What the members have not found by now the treasury buys, a material at a time within the goal's share.
					for (Map.Entry<Integer, Integer> need : recipe.ingredients().entrySet())
					{
						final long missing = need.getValue() - held(clan, need.getKey());
						if (missing > 0L)
						{
							final long budget = ClanGoals.spendable(goal, clan.getWarehouse().getAdena(), reserve, settings);
							goal = goal.spending(buy(clan, need.getKey(), (int) Math.min(Integer.MAX_VALUE, missing), budget, host.shopPrice(need.getKey()), host, settings, now, "for the craft of " + name(goal.target())).spent());
						}
					}
				}
				int have = 0;
				for (Map.Entry<Integer, Integer> need : recipe.ingredients().entrySet())
				{
					have += (int) Math.min(need.getValue(), held(clan, need.getKey()));
				}
				return goal.progressed(have);
			}
			case RAID:
			{
				final RaidDirector raids = host.raids();
				for (RaidDirector.ClanResult result : results)
				{
					if ((result.clanId() == clanId) && (result.bossId() == goal.target()))
					{
						final ColdBot wanting = (goal.item() == 0) ? null : find(members, goal.forBot());
						if (!result.won())
						{
							_ledger.rest(clanId, goal, now + settings.retryMs()); // the boss beat them or was gone: another boss first
						}
						_ledger.log(clanId, now, (result.won() ? ("Killed " + result.boss()) : result.gone() ? ("Found " + result.boss() + " gone") : ("Wiped on " + result.boss())) + " with " + result.members() + " members" + ((result.outsiders() > 0) ? (" and " + result.outsiders() + " others") : "") + ((result.gotWanted() && (wanting != null)) ? (". " + name(goal.item()) + " went to " + wanting.getName()) : ""));
						return null;
					}
				}
				if ((raids == null) || ClanGoals.stale(goal, now, settings))
				{
					final String why = (raids == null) ? "raids are off" : raids.clanRaidWhy(clanId); // read before the cancel drops it (FPC-514)
					if (raids != null)
					{
						raids.cancelClanRaid(clanId);
					}
					_ledger.log(clanId, now, "Could not raise a party for " + bossName(raids, goal.target()) + ((why == null) ? "" : (": " + why)));
					_ledger.rest(clanId, goal, now + settings.retryMs());
					return null;
				}
				if (!raids.clanMayTake(goal.target(), clanId))
				{
					// The boss went down (an open party or another clan killed it) or another clan is on it: waiting out its respawn
					// would hold the goal for days, so the leader looks for another boss (FPC-556).
					raids.cancelClanRaid(clanId);
					_ledger.log(clanId, now, "Gave up on " + bossName(raids, goal.target()) + ": it is down or another clan is after it");
					_ledger.rest(clanId, goal, now + settings.retryMs());
					return null;
				}
				final int inRange = membersInRange(raids, goal.target(), members);
				if ((inRange >= 0) && (inRange < RAID_MEMBERS))
				{
					// The members outgrew the boss (or it left the list): a goal on a boss they can no longer go against would only wait out
					// its stale time, so the leader looks for another boss at once (FPC-567).
					raids.cancelClanRaid(clanId);
					_ledger.log(clanId, now, "Gave up on " + bossName(raids, goal.target()) + ": only " + inRange + " members are still in its level range");
					_ledger.rest(clanId, goal, now + settings.retryMs());
					return null;
				}
				if (!raids.clanRaidPending(clanId))
				{
					raids.requestClanRaid(clanRaid(clanId, members, goal, settings)); // asked again after a restart (the director keeps no requests)
				}
				return goal;
			}
			default:
			{
				return null;
			}
		}
	}

	/**
	 * Sets new goals until the clan has as many as its ambition gives, one of each kind at most. Among the kinds that are viable now
	 * the leader picks by its traits, with some chance (user decision, 2026-10-29: {@link ClanGoals#weightedPick}).
	 */
	private void choose(List<ClanGoals.Goal> goals, Clan clan, ClanRules.Entry entry, List<ColdBot> members, ColdBot leader, long now, ColdLife.Context life, Host host, ClanGoals.Settings settings)
	{
		final int count = ClanGoals.goalCount(entry.roll().ambition(), settings);
		if (goals.size() >= count)
		{
			return;
		}
		final Set<ClanGoals.Kind> have = EnumSet.noneOf(ClanGoals.Kind.class);
		goals.forEach(goal -> have.add(goal.kind()));
		final List<ClanGoals.Kind> kinds = new ArrayList<>();
		final List<ClanGoals.Goal> options = new ArrayList<>();
		for (ClanGoals.Kind kind : ClanGoals.Kind.values())
		{
			final ClanGoals.Goal goal = have.contains(kind) ? null : pick(kind, clan, entry, members, now, life, host, settings);
			if (goal != null)
			{
				kinds.add(kind);
				options.add(goal);
			}
		}
		while ((goals.size() < count) && !kinds.isEmpty())
		{
			final int index = ClanGoals.weightedPick(kinds, leader.getTraits(), _random.nextDouble());
			kinds.remove(index);
			final ClanGoals.Goal goal = ClanGoals.assess(options.remove(index), clan.getWarehouse().getAdena(), reserve(clan, entry), settings);
			if ((goal.kind() == ClanGoals.Kind.RAID) && (host.raids() != null))
			{
				host.raids().requestClanRaid(clanRaid(clan.getId(), members, goal, settings));
			}
			goals.add(goal);
			_ledger.log(clan.getId(), now, "New goal: " + describe(goal, members, host.raids()) + " (budget " + DecisionLog.num(goal.allowance()) + " adena)");
		}
	}

	/**
	 * @return whether the item the next clan level needs can be had: none is needed, the warehouse or a member holds one, or someone
	 *         sells it within what a new goal may spend (Blood Mark and the later level items are sold by no NPC shop)
	 */
	private boolean levelItemObtainable(Clan clan, ClanRules.Entry entry, List<ColdBot> members, int itemId, Host host, ClanGoals.Settings settings)
	{
		if ((itemId == 0) || (clan.getWarehouse().getItemByItemId(itemId) != null) || memberHolds(members, itemId))
		{
			return true;
		}
		final long budget = ClanGoals.budget(clan.getWarehouse().getAdena(), reserve(clan, entry), settings);
		return (budget > 0L) && !ClanGoals.cheapest(sellers(clan, itemId, 1, 0L, host), 1, budget, ClanGoals.fairCap(host.traderPrice(itemId), settings)).isEmpty();
	}

	/** @return whether someone sells one of the item within what a new goal may spend from the treasury now */
	private boolean affordable(Clan clan, ClanRules.Entry entry, int itemId, long shopPrice, Host host, ClanGoals.Settings settings)
	{
		final long budget = ClanGoals.budget(clan.getWarehouse().getAdena(), reserve(clan, entry), settings);
		return (budget > 0L) && !ClanGoals.cheapest(sellers(clan, itemId, 1, shopPrice, host), 1, budget, ClanGoals.fairCap(host.traderPrice(itemId), settings)).isEmpty();
	}

	/** @return whether a member carries the item (it hands it in to the warehouse on the next pass) */
	private static boolean memberHolds(List<ColdBot> members, int itemId)
	{
		for (ColdBot member : members)
		{
			if (member.getItems().held().getOrDefault(itemId, 0L) > 0L)
			{
				return true;
			}
		}
		return false;
	}

	private ClanGoals.Goal pick(ClanGoals.Kind kind, Clan clan, ClanRules.Entry entry, List<ColdBot> members, long now, ColdLife.Context life, Host host, ClanGoals.Settings settings)
	{
		switch (kind)
		{
			case LEVEL:
			{
				final ClanRules.Cost cost = (clan.getLevel() < entry.roll().ambition()) ? ClanRules.levelCost(clan.getLevel()) : null;
				return ((cost != null) && !_ledger.resting(clan.getId(), kind, clan.getLevel() + 1, 0L, now) && levelItemObtainable(clan, entry, members, cost.item(), host, settings)) ? new ClanGoals.Goal(kind, clan.getLevel() + 1, 0, 0L, now, 0, 1) : null;
			}
			case GEAR:
			{
				for (ColdBot member : weakestFirst(members, life))
				{
					final LivingGear.Change wish = ColdLife.clanWish(member, life);
					// Only a piece the treasury can pay for now (FPC-439): a wish above what a goal may spend would wait unbought until it is dropped.
					if ((wish != null) && !_ledger.resting(clan.getId(), kind, wish.piece().itemId(), member.getId(), now) && ((sharedPiece(clan, wish.piece().itemId()) != 0) || affordable(clan, entry, wish.piece().itemId(), wish.price(), host, settings)))
					{
						return new ClanGoals.Goal(kind, wish.piece().itemId(), 0, member.getId(), now, 0, 1);
					}
				}
				return null;
			}
			case CRAFT:
			{
				final ColdLife.Workshop workshop = life.workshop();
				final ColdBot crafter = crafterOf(members, life);
				if (crafter == null)
				{
					return null; // a clan without a crafter skips crafts
				}
				for (ColdBot member : weakestFirst(members, life))
				{
					final GearOrders.Order order = (member == crafter) ? null : workshop.gearOrder(member.getId());
					final GearCrafting.Recipe recipe = ((order == null) || (order.state() != GearOrders.State.WISH)) ? null : recipe(workshop, order.productId());
					if ((recipe != null) && !_ledger.resting(clan.getId(), kind, order.productId(), member.getId(), now))
					{
						final int need = recipe.ingredients().values().stream().mapToInt(Integer::intValue).sum();
						return new ClanGoals.Goal(kind, order.productId(), 0, member.getId(), now, 0, Math.max(1, need));
					}
				}
				return null;
			}
			case RAID:
			{
				final RaidDirector raids = host.raids();
				if ((raids == null) || raids.clanRaidPending(clan.getId()))
				{
					return null;
				}
				return raidGoal(raids, clan.getId(), members, now, life, (boss, item, forBot) -> _ledger.resting(clan.getId(), kind, boss, forBot, now)); // requested once chosen
			}
			default:
			{
				return null;
			}
		}
	}

	/**
	 * A boss for the clan: one that drops a piece a member would put on (that member is the one it is for), else the strongest one
	 * enough members are in range of, for the loot. Only a world boss that is up and that no other clan is after (FPC-556): before,
	 * every clan took the first boss on the list, quest bosses a clan raid never takes included, and waited on it while it was dead.
	 */
	static ClanGoals.Goal raidGoal(RaidDirector raids, int clanId, List<ColdBot> members, long now, ColdLife.Context life, Resting resting)
	{
		RaidDirector.BossInfo best = null;
		for (RaidDirector.BossInfo boss : raids.bosses())
		{
			if (!raids.clanMayTake(boss.id(), clanId))
			{
				continue;
			}
			final List<ColdBot> able = new ArrayList<>();
			for (ColdBot member : members)
			{
				if (raids.clanMayUse(boss, member) && raids.inRange(boss, member.getLevel())) // FPC-819: the raid planner's rule, live hunters too
				{
					able.add(member);
				}
			}
			if (able.size() < RAID_MEMBERS)
			{
				continue; // a clan raid is the clan's own: a few members at least
			}
			for (RaidLoot.Group group : boss.loot())
			{
				for (RaidLoot.Entry drop : group.entries())
				{
					for (ColdBot member : able)
					{
						if ((ColdLife.wearGain(member, drop.itemId(), life) > 0) && !resting.test(boss.id(), drop.itemId(), member.getId()))
						{
							return new ClanGoals.Goal(ClanGoals.Kind.RAID, boss.id(), drop.itemId(), member.getId(), now, 0, 1);
						}
					}
				}
			}
			if (((best == null) || (boss.level() > best.level())) && !resting.test(boss.id(), 0, 0L))
			{
				best = boss;
			}
		}
		return (best == null) ? null : new ClanGoals.Goal(ClanGoals.Kind.RAID, best.id(), 0, 0L, now, 0, 1);
	}

	/** Whether a raid goal on this boss, for this drop and member, was dropped lately. */
	@FunctionalInterface
	interface Resting
	{
		boolean test(int bossId, int item, long forBot);
	}

	private static RaidDirector.ClanRaid clanRaid(int clanId, List<ColdBot> members, ClanGoals.Goal goal, ClanGoals.Settings settings)
	{
		final Set<Long> ids = new HashSet<>();
		members.forEach(member -> ids.add(member.getId()));
		return new RaidDirector.ClanRaid(clanId, Set.copyOf(ids), goal.target(), goal.item(), goal.forBot(), settings.raidOutsiderPercent());
	}

	/**
	 * Buys items into the clan warehouse from the cheapest sellers the budget covers.
	 * @param shopPrice what an NPC shop (or a bot buying from another player) asks for one, or 0 when no shop sells it
	 * @param budget what the goal may still spend ({@link ClanGoals#spendable})
	 * @return how many arrived and what they cost (the goal adds the cost to what it spent)
	 */
	private Bought buy(Clan clan, int itemId, int count, long budget, long shopPrice, Host host, ClanGoals.Settings settings, long now, String why)
	{
		if ((count < 1) || (budget <= 0L) || !clan.getWarehouse().validateCapacity(1))
		{
			return NONE;
		}
		final List<ClanGoals.Seller> picked = ClanGoals.cheapest(sellers(clan, itemId, count, shopPrice, host), count, budget, ClanGoals.fairCap(host.traderPrice(itemId), settings));
		int bought = 0;
		long spent = 0L;
		for (ClanGoals.Seller seller : picked)
		{
			final long cost = buyFrom(clan, itemId, seller, host, now, why);
			if (cost <= 0L)
			{
				break;
			}
			bought += (int) seller.count();
			spent += cost;
		}
		return (bought == 0) ? NONE : new Bought(bought, spent);
	}

	/** @return who sells the item to the clan: real players' stores, the town stock, and an NPC shop when one sells it */
	private static List<ClanGoals.Seller> sellers(Clan clan, int itemId, int count, long shopPrice, Host host)
	{
		final List<ClanGoals.Seller> sellers = new ArrayList<>(ClanStores.sellers(itemId, clan.getId()));
		sellers.addAll(host.stockSellers(itemId));
		if (shopPrice > 0L)
		{
			sellers.add(new ClanGoals.Seller(ClanGoals.Source.SHOP, shopPrice, count, null));
		}
		return sellers;
	}

	/**
	 * One purchase, all or nothing (FPC-367, FPC-368): the treasury pays first; when the goods do not reach the warehouse, every step
	 * already taken is undone (the stock goes back to its town, the adena to the treasury). A store sale that fails part way is judged by
	 * the warehouse itself: the clan keeps the payment made only when the item is there.
	 * A piece that arrives is marked as the clan's to hand out; one whose arrival is only seen after a failure is not (its origin is
	 * not certain).
	 * @return what the goods cost, or 0 when they are not in the warehouse (nothing was spent)
	 */
	private long buyFrom(Clan clan, int itemId, ClanGoals.Seller seller, Host host, long now, String why)
	{
		final long cost = ClanGoals.total(seller.unitPrice(), seller.count());
		// The warehouse must have room for the whole purchase before the treasury pays (FPC-375): one slot for a stack, one per piece.
		if ((cost <= 0L) || (cost > Integer.MAX_VALUE) || (seller.count() > Integer.MAX_VALUE) || !clan.getWarehouse().validateCapacity(stackable(itemId) ? 1 : seller.count()) || !LivingClans.withdraw(clan, Inventory.ADENA_ID, (int) cost))
		{
			return 0L;
		}
		final int count = (int) seller.count();
		final long before = held(clan, itemId);
		String from = null;
		try
		{
			switch (seller.source())
			{
				case PLAYER_STORE:
				{
					final ClanStores.Line line = (ClanStores.Line) seller.where();
					final Item item = ClanStores.buy(line, count, clan.getWarehouse(), leaderName(clan));
					if (item != null)
					{
						from = line.owner().getName() + "'s store";
						mark(clan, item);
					}
					break;
				}
				case TOWN_STOCK:
				{
					final Object receipt = host.takeStock((String) seller.where(), itemId, count);
					if (receipt != null)
					{
						if (putIn(clan, itemId, count))
						{
							from = "the stores of " + seller.where();
							host.stockSold((String) seller.where(), itemId, count);
						}
						else
						{
							host.restoreStock(receipt); // the warehouse refused the goods: they go back to the town's stock
						}
					}
					break;
				}
				default:
				{
					if (putIn(clan, itemId, count))
					{
						from = "a shop";
					}
					break;
				}
			}
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: clan " + clan.getName() + " buying " + count + " of item " + itemId + " from " + seller.source() + " failed part way: " + e.getMessage(), e);
			if (held(clan, itemId) >= (before + count))
			{
				from = "a seller"; // the goods arrived before the failure: the purchase stands
			}
		}
		if (from == null)
		{
			LivingClans.deposit(clan, Inventory.ADENA_ID, (int) cost); // nothing arrived: the adena goes back
			return 0L;
		}
		_ledger.log(clan.getId(), now, "Bought " + count + " " + name(itemId) + " from " + from + " for " + DecisionLog.num(cost) + " adena " + why);
		return cost;
	}

	/** Puts items the clan got into its warehouse; a piece of gear is marked as the clan's to hand out. @return whether all arrived */
	private boolean putIn(Clan clan, int itemId, int count)
	{
		if (stackable(itemId))
		{
			return LivingClans.deposit(clan, itemId, count) == count; // one stack: all or none
		}
		// One piece at a time. A part delivery (or an error part way) is taken back out before the caller refunds the treasury or
		// restores the stock, so the clan never keeps pieces it did not pay for (FPC-375).
		final List<Item> delivered = new ArrayList<>();
		boolean whole = false;
		try
		{
			while (delivered.size() < count)
			{
				final Item item = LivingClans.depositItem(clan, itemId, 1);
				if (item == null)
				{
					break;
				}
				delivered.add(item);
			}
			whole = delivered.size() == count;
		}
		finally
		{
			for (Item item : delivered)
			{
				if (whole)
				{
					mark(clan, item);
				}
				else if (!LivingClans.withdrawObject(clan, item.getObjectId()))
				{
					LOGGER.warning("LivingPopulation: clan " + clan.getName() + " could not take back a part delivery of item " + itemId + " (object " + item.getObjectId() + ").");
				}
			}
		}
		return whole;
	}

	/** @return whether the item stacks (an unknown item counts as one: it is never split into pieces) */
	private static boolean stackable(int itemId)
	{
		final ItemTemplate template = ItemData.getInstance().getTemplate(itemId);
		return (template == null) || template.isStackable();
	}

	/** Marks a piece of gear that reached the warehouse as the clan's to hand out (a stack is a material: it needs no mark). */
	private void mark(Clan clan, Item item)
	{
		if ((item != null) && !item.isStackable())
		{
			_ledger.share(clan.getId(), item.getObjectId());
		}
	}

	/** @return the object id of a warehouse piece of this item the clan may hand out, or 0 */
	private int sharedPiece(Clan clan, int itemId)
	{
		for (Item item : clan.getWarehouse().getItems())
		{
			if ((item.getId() == itemId) && _ledger.shared(clan.getId(), item.getObjectId()))
			{
				return item.getObjectId();
			}
		}
		return 0;
	}

	/** @return the adena the clan's goals may still spend (their allowances less what they spent), which a clan hall must leave alone */
	long owed(int clanId)
	{
		long owed = 0L;
		for (ClanGoals.Goal goal : _ledger.goals(clanId))
		{
			owed += Math.max(0L, goal.allowance() - goal.spent());
		}
		return owed;
	}

	/** @return the adena the treasury keeps back for the next level-up, while the clan is below its ambition, and for its clan hall's rent */
	static long reserve(Clan clan, ClanRules.Entry entry)
	{
		final ClanRules.Cost cost = (clan.getLevel() < entry.roll().ambition()) ? ClanRules.levelCost(clan.getLevel()) : null;
		return ((cost == null) ? 0L : cost.adena()) + ClanHallPass.rent(clan);
	}

	/**
	 * The clan desk's Give (FPC-754): one warehouse piece to one cold member, who puts it on, as the clan's own hand-out does.
	 * @return null when it wears it, else why not
	 */
	String giveNow(Clan clan, ColdBot member, int objectId, ColdLife.Context life, long now)
	{
		final Item piece = clan.getWarehouse().getItemByObjectId(objectId);
		if (piece == null)
		{
			return "That piece is no longer in the clan warehouse.";
		}
		if (ColdLife.wearGain(member, piece.getId(), life) <= 0)
		{
			return member.getName() + " would not wear it: it is no better than what it has, or not for its class or level.";
		}
		final boolean marked = _ledger.shared(clan.getId(), objectId);
		_ledger.share(clan.getId(), objectId);
		if (give(clan, member, objectId, life, now))
		{
			_ledger.log(clan.getId(), now, member.getName() + " was given " + name(piece.getId()) + " from the clan warehouse");
			return null;
		}
		if (!marked)
		{
			_ledger.unshare(clan.getId(), objectId);
		}
		return member.getName() + " could not take it now. Try again in a moment.";
	}

	/**
	 * Hands one piece of the clan warehouse, one the clan marked as its own, to a cold member, which puts it on; what it takes off goes
	 * into its bag.
	 * @param objectId the warehouse piece
	 * @return whether it put the piece on
	 */
	private boolean give(Clan clan, ColdBot member, int objectId, ColdLife.Context life, long now)
	{
		final Item piece = clan.getWarehouse().getItemByObjectId(objectId);
		if ((piece == null) || !_ledger.shared(clan.getId(), objectId))
		{
			return false; // gone, or not the clan's to hand out
		}
		final int itemId = piece.getId();
		final BotSpares.Spare state = LivingClanWarehouse.stateOf(piece); // its enchant and augmentation go with it (FPC-484)
		// Checked before the warehouse gives anything up, so a piece the member would not wear never leaves it.
		if (member.isHotLock() || (ColdLife.wearGain(member, itemId, life) <= 0) || !LivingClans.withdrawObject(clan, objectId))
		{
			return false;
		}
		_ledger.unshare(clan.getId(), objectId);
		final List<DecisionLog.Event> events = new ArrayList<>();
		boolean worn = false;
		boolean saved = false;
		try
		{
			synchronized (member)
			{
				// What it wore and carried, to put back when its row cannot be saved (FPC-370).
				final String gear = member.getGear();
				final int tier = member.getGearTier();
				final int augWeapon = member.getAugWeapon();
				final int augId = member.getAugId();
				final long loot = member.getLoot();
				final Map<Integer, Long> held = member.getItems().held();
				member.getSpares().add(state); // the piece it puts on takes it (ColdBot.setGear)
				worn = !member.isHotLock() && ColdLife.wearRaidPiece(member, itemId, life, events);
				if (!worn)
				{
					member.getSpares().remove(state); // it goes back to the warehouse with it, below
				}
				saved = worn && _dao.update(member);
				if (worn && !saved)
				{
					// The row still holds the old gear: the bot goes back to it in memory too, and the piece goes back to the
					// warehouse, so neither a restart nor the next save can lose or copy it.
					member.setGear(gear);
					member.setAugment(augWeapon, augId); // setGear dropped it with the raid piece's weapon change
					member.setGearTier(tier);
					member.setLoot(loot);
					for (Map.Entry<Integer, Long> entry : member.getItems().held().entrySet())
					{
						final long extra = entry.getValue() - held.getOrDefault(entry.getKey(), 0L);
						if (extra > 0L)
						{
							member.getItems().remove(entry.getKey(), extra); // the piece it took off went into its bag
						}
					}
					LOGGER.warning("LivingPopulation: could not save " + member.getName() + " after it was handed item " + itemId + " by clan " + clan.getName() + "; the hand-out was undone.");
				}
			}
		}
		finally
		{
			if (!saved)
			{
				final Item back = LivingClans.depositItem(clan, itemId, 1);
				LivingClanWarehouse.applyState(back, state.enchant(), state.augmentId()); // as it was (FPC-484)
				mark(clan, back); // not put on, or not saved: back to the warehouse, still the clan's
			}
		}
		if (!saved)
		{
			return false;
		}
		events.clear();
		events.add(new DecisionLog.Event(null, "Was handed " + name(itemId) + " from the clan warehouse and put it on"));
		member.getDecisions().addTick(now, events);
		_ledger.log(clan.getId(), now, "Handed " + name(itemId) + " to " + member.getName());
		return true;
	}

	/** Each pass the weakest members first take the warehouse piece that helps each of them most. */
	private void handOut(Clan clan, List<ColdBot> members, ColdLife.Context life, ClanGoals.Settings settings, long now)
	{
		final ColdLife.GearShop shop = life.gear();
		if (shop == null)
		{
			return;
		}
		final Map<Integer, Integer> pieces = new LinkedHashMap<>(); // object id -> item id, only the pieces the clan marked as its own
		for (Item item : clan.getWarehouse().getItems())
		{
			if (!item.isStackable() && _ledger.shared(clan.getId(), item.getObjectId()) && shop.wearable(item.getId()) && (shop.items().piece(item.getId()) != null))
			{
				pieces.put(item.getObjectId(), item.getId());
			}
		}
		int handed = 0;
		for (ColdBot member : weakestFirst(members, life))
		{
			if (pieces.isEmpty() || (handed >= settings.handOutsPerPass()))
			{
				return;
			}
			if (ColdLife.loggedOff(member, now))
			{
				continue; // logged off for its off-hours: out of the world, nothing is handed to it until it is back (FPC-470)
			}
			int best = 0;
			int bestGain = 0;
			final Map<Integer, Integer> gains = new HashMap<>();
			for (Map.Entry<Integer, Integer> piece : pieces.entrySet())
			{
				final int gain = gains.computeIfAbsent(piece.getValue(), itemId -> ColdLife.wearGain(member, itemId, life));
				if (gain > bestGain)
				{
					best = piece.getKey();
					bestGain = gain;
				}
			}
			if ((best != 0) && give(clan, member, best, life, now))
			{
				handed++;
				pieces.remove(best);
			}
		}
	}

	/** Cold members put in the clan warehouse what they kept for the clan: pieces a clanmate would wear and the craft's materials. */
	private void store(Clan clan, List<ColdBot> members, ColdLife.Context life, Map<Integer, Long> needs, long now)
	{
		final Map<Integer, Long> stillNeeded = new HashMap<>(needs);
		for (ColdBot member : members)
		{
			if (member.isHotLock() || (life.storage() == null) || ColdLife.loggedOff(member, now)) // logged off: out of the world, it reaches no warehouse (FPC-470)
			{
				continue;
			}
			synchronized (member)
			{
				final Map<Integer, Long> own = ColdLife.ownKeep(member, life);
				boolean changed = false;
				for (Map.Entry<Integer, Long> held : member.getItems().held().entrySet())
				{
					final int itemId = held.getKey();
					final long free = held.getValue() - own.getOrDefault(itemId, 0L);
					long count = Math.min(free, stillNeeded.getOrDefault(itemId, 0L));
					if ((count <= 0L) && (free > 0L) && LivingClans.mateWears(member, clan.getId(), itemId, life))
					{
						count = 1L;
					}
					if ((count <= 0L) || !clan.getWarehouse().validateCapacity(1) || !member.getItems().remove(itemId, count))
					{
						continue;
					}
					final int added;
					if (count == 1L)
					{
						final Item item = LivingClans.depositItem(clan, itemId, 1);
						mark(clan, item); // a member's own piece: the clan may hand it out
						added = (item == null) ? 0 : 1;
						if (item != null)
						{
							// A copy it held at an enchant or with an augmentation goes in with it when it holds no plainer copy (FPC-484).
							for (BotSpares.Spare spare : member.getSpares().release(itemId, member.getItems().held().getOrDefault(itemId, 0L)))
							{
								LivingClanWarehouse.applyState(item, spare.enchant(), spare.augmentId());
								break;
							}
						}
					}
					else
					{
						added = LivingClans.deposit(clan, itemId, (int) Math.min(Integer.MAX_VALUE, count));
					}
					if (added < count)
					{
						member.getItems().takeIn(itemId, count - added);
					}
					if (added > 0)
					{
						stillNeeded.computeIfPresent(itemId, (k, v) -> Math.max(0L, v - added));
						member.getDecisions().add(LivingClock.now(), null, "Put " + added + " " + name(itemId) + " in the clan warehouse for the clan");
						changed = true;
					}
				}
				if (changed)
				{
					_dao.update(member);
				}
			}
		}
	}

	/** @return the materials the clan's craft still lacks in the warehouse */
	private static Map<Integer, Long> needs(Clan clan, List<ClanGoals.Goal> goals, ColdLife.Context life)
	{
		final Map<Integer, Long> needs = new HashMap<>();
		final ColdLife.Workshop workshop = life.workshop();
		for (ClanGoals.Goal goal : goals)
		{
			final GearCrafting.Recipe recipe = ((goal.kind() != ClanGoals.Kind.CRAFT) || (workshop == null)) ? null : recipe(workshop, goal.target());
			if (recipe != null)
			{
				recipe.ingredients().forEach((itemId, count) ->
				{
					final long missing = count - held(clan, itemId);
					if (missing > 0L)
					{
						needs.merge(itemId, missing, Long::sum);
					}
				});
			}
		}
		return needs;
	}

	private static long held(Clan clan, int itemId)
	{
		long count = 0L;
		for (Item item : clan.getWarehouse().getItems())
		{
			if (item.getId() == itemId)
			{
				count += item.getCount();
			}
		}
		return count;
	}

	/** @return a cold member that crafts gear, or null */
	private static ColdBot crafterOf(List<ColdBot> members, ColdLife.Context life)
	{
		final ColdLife.Workshop workshop = life.workshop();
		if ((workshop == null) || (workshop.gearParams() == null))
		{
			return null;
		}
		for (ColdBot member : members)
		{
			final Crafters.Trade trade = member.isHotLock() ? null : workshop.trade(member);
			if ((trade != null) && (trade != Crafters.Trade.SHOTS))
			{
				return member;
			}
		}
		return null;
	}

	private static GearCrafting.Recipe recipe(ColdLife.Workshop workshop, int productId)
	{
		for (GearCrafting.Recipe recipe : workshop.gearRecipes())
		{
			if (recipe.productId() == productId)
			{
				return recipe;
			}
		}
		return null;
	}

	/** @return the cold members, the one whose gear is furthest behind its level first, then the lowest level */
	private static List<ColdBot> weakestFirst(List<ColdBot> members, ColdLife.Context life)
	{
		final List<ColdBot> cold = new ArrayList<>();
		for (ColdBot member : members)
		{
			if (!member.isHotLock() && !ColdLife.RAIDING.equals(member.getActivity()))
			{
				cold.add(member);
			}
		}
		final Map<Long, Integer> behind = new HashMap<>();
		cold.forEach(member -> behind.put(member.getId(), ColdLife.gearBehind(member, life)));
		cold.sort(Comparator.comparingInt((ColdBot member) -> -behind.get(member.getId())).thenComparingInt(ColdBot::getLevel));
		return cold;
	}

	private static ColdBot find(List<ColdBot> members, long botId)
	{
		for (ColdBot member : members)
		{
			if (member.getId() == botId)
			{
				return member;
			}
		}
		return null;
	}

	private static String leaderName(Clan clan)
	{
		return (clan.getLeaderName() == null) ? clan.getName() : clan.getLeaderName();
	}

	/** @return how the goal reads in the log and the tools */
	static String describe(ClanGoals.Goal goal, List<ColdBot> members, RaidDirector raids)
	{
		final ColdBot member = (goal.forBot() == 0L) ? null : find(members, goal.forBot());
		final String who = (member == null) ? "" : (" for " + member.getName());
		switch (goal.kind())
		{
			case LEVEL:
			{
				return "reach clan level " + goal.target();
			}
			case GEAR:
			{
				return name(goal.target()) + who;
			}
			case CRAFT:
			{
				return "craft " + name(goal.target()) + who;
			}
			default:
			{
				return "raid " + bossName(raids, goal.target()) + ((goal.item() == 0) ? " for the loot" : (" for " + name(goal.item()) + who));
			}
		}
	}

	/** How many members a clan raid goal needs in the boss's level range: to take the goal and to keep it (FPC-567). */
	static final int RAID_MEMBERS = 3;

	/** @return how many members' levels are in the boss's range, or -1 when the boss is not on the list (not loaded yet: the goal is kept) */
	static int membersInRange(RaidDirector raids, int bossId, List<ColdBot> members)
	{
		for (RaidDirector.BossInfo boss : raids.bosses())
		{
			if (boss.id() == bossId)
			{
				int count = 0;
				for (ColdBot member : members)
				{
					if (raids.inRange(boss, member.getLevel()))
					{
						count++;
					}
				}
				return count;
			}
		}
		return -1;
	}

	static String bossName(RaidDirector raids, int bossId)
	{
		if (raids != null)
		{
			for (RaidDirector.BossInfo boss : raids.bosses())
			{
				if (boss.id() == bossId)
				{
					return boss.name();
				}
			}
		}
		return "boss " + bossId;
	}

	static String name(int itemId)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return (item == null) ? ("item " + itemId) : item.getName();
	}
}
