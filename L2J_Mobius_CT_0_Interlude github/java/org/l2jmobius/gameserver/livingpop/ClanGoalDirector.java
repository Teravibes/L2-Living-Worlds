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
import java.util.List;
import java.util.Map;
import java.util.Set;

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
 * <p>shortcut: a piece a bot wears is kept by its item id only, so an enchanted piece from a player's store is worn as a plain one.
 */
final class ClanGoalDirector
{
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

		/** Takes items out of a town's stock for a clan. @return whether that many were there */
		boolean takeStock(String town, int itemId, long count);

		/** @return what an NPC shop asks for one, or 0 when no shop sells it */
		long shopPrice(int itemId);
	}

	private final LivingClans _clans;
	private final ClanGoals.Ledger _ledger;
	private final ColdBotDao _dao;

	ClanGoalDirector(LivingClans clans, ClanGoals.Ledger ledger, ColdBotDao dao)
	{
		_clans = clans;
		_ledger = ledger;
		_dao = dao;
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
		for (ColdBot bot : bots)
		{
			if ((bot.getClanId() != 0L) && _clans.isLivingClan((int) bot.getClanId()))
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
			final List<ClanGoals.Goal> next = new ArrayList<>();
			for (ClanGoals.Goal goal : _ledger.goals(clan.getId()))
			{
				final ClanGoals.Goal kept = work(goal, clan, entry, members, now, life, host, results, settings);
				if (kept != null)
				{
					next.add(kept);
				}
			}
			choose(next, clan, entry, members, now, life, host, settings);
			_ledger.setGoals(clan.getId(), next);
			final Map<Integer, Long> needs = needs(clan, next, life);
			if (!needs.isEmpty())
			{
				wants.put(clan.getId(), needs);
			}
			if (settings.shareGear())
			{
				store(clan, members, life, needs);
				handOut(clan, members, life, settings, now);
			}
		}
		LivingClans.setWants(wants);
	}

	/** @return the goal still being worked, or null when it is reached or dropped (logged either way) */
	private ClanGoals.Goal work(ClanGoals.Goal goal, Clan clan, ClanRules.Entry entry, List<ColdBot> members, long now, ColdLife.Context life, Host host, List<RaidDirector.ClanResult> results, ClanGoals.Settings settings)
	{
		final int clanId = clan.getId();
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
					return null;
				}
				final ClanRules.Cost cost = ClanRules.levelCost(clan.getLevel());
				if ((cost != null) && (cost.item() != 0) && (clan.getWarehouse().getItemByItemId(cost.item()) == null))
				{
					// The level needs an item no member has found: the treasury buys it, never from an NPC shop (none sells it).
					final long budget = ClanGoals.budget(clan.getWarehouse().getAdena(), cost.adena(), settings);
					buy(clan, cost.item(), 1, budget, 0L, host, settings, now, "for the next clan level");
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
					return null;
				}
				if (member.isHotLock())
				{
					return goal; // it is played live: handed nothing until it is cold again
				}
				// A shop's price, or what the member itself would pay another player for it (the gear trade), as when it shops.
				final LivingGear.Change wish = ColdLife.clanWish(member, life);
				final long shopPrice = ((wish != null) && (wish.piece().itemId() == goal.target())) ? wish.price() : host.shopPrice(goal.target());
				if ((clan.getWarehouse().getItemByItemId(goal.target()) == null) && !buy(clan, goal.target(), 1, ClanGoals.budget(clan.getWarehouse().getAdena(), reserve(clan, entry), settings), shopPrice, host, settings, now, "for " + member.getName()))
				{
					return goal; // nobody sells it at a price the treasury can pay: it waits
				}
				return give(clan, member, goal.target(), life, now) ? null : goal;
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
							final long budget = ClanGoals.budget(clan.getWarehouse().getAdena(), reserve(clan, entry), settings);
							buy(clan, need.getKey(), (int) Math.min(Integer.MAX_VALUE, missing), budget, host.shopPrice(need.getKey()), host, settings, now, "for the craft of " + name(goal.target()));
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
						_ledger.log(clanId, now, (result.won() ? ("Killed " + result.boss()) : result.gone() ? ("Found " + result.boss() + " gone") : ("Wiped on " + result.boss())) + " with " + result.members() + " members" + ((result.outsiders() > 0) ? (" and " + result.outsiders() + " others") : "") + ((result.gotWanted() && (wanting != null)) ? (". " + name(goal.item()) + " went to " + wanting.getName()) : ""));
						return null;
					}
				}
				if ((raids == null) || ClanGoals.stale(goal, now, settings))
				{
					if (raids != null)
					{
						raids.cancelClanRaid(clanId);
					}
					_ledger.log(clanId, now, "Could not raise a party for " + bossName(raids, goal.target()));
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

	/** Sets new goals until the clan has as many as its ambition gives, one of each kind at most. */
	private void choose(List<ClanGoals.Goal> goals, Clan clan, ClanRules.Entry entry, List<ColdBot> members, long now, ColdLife.Context life, Host host, ClanGoals.Settings settings)
	{
		final int count = ClanGoals.goalCount(entry.roll().ambition(), settings);
		final Set<ClanGoals.Kind> have = EnumSet.noneOf(ClanGoals.Kind.class);
		goals.forEach(goal -> have.add(goal.kind()));
		for (ClanGoals.Kind kind : ClanGoals.Kind.values())
		{
			if ((goals.size() >= count) || have.contains(kind))
			{
				continue;
			}
			final ClanGoals.Goal goal = pick(kind, clan, entry, members, now, life, host, settings);
			if (goal != null)
			{
				goals.add(goal);
				_ledger.log(clan.getId(), now, "New goal: " + describe(goal, members, host.raids()));
			}
		}
	}

	private ClanGoals.Goal pick(ClanGoals.Kind kind, Clan clan, ClanRules.Entry entry, List<ColdBot> members, long now, ColdLife.Context life, Host host, ClanGoals.Settings settings)
	{
		switch (kind)
		{
			case LEVEL:
			{
				return ((clan.getLevel() < entry.roll().ambition()) && (ClanRules.levelCost(clan.getLevel()) != null)) ? new ClanGoals.Goal(kind, clan.getLevel() + 1, 0, 0L, now, 0, 1) : null;
			}
			case GEAR:
			{
				for (ColdBot member : weakestFirst(members, life))
				{
					final LivingGear.Change wish = ColdLife.clanWish(member, life);
					if (wish != null)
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
					if (recipe != null)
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
				final ClanGoals.Goal goal = raidGoal(raids, members, now, life);
				if (goal != null)
				{
					raids.requestClanRaid(clanRaid(clan.getId(), members, goal, settings));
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
	 * A boss for the clan: one that drops a piece a member would put on (that member is the one it is for), else the strongest one
	 * enough members are in range of, for the loot.
	 */
	private static ClanGoals.Goal raidGoal(RaidDirector raids, List<ColdBot> members, long now, ColdLife.Context life)
	{
		RaidDirector.BossInfo best = null;
		for (RaidDirector.BossInfo boss : raids.bosses())
		{
			final List<ColdBot> able = new ArrayList<>();
			for (ColdBot member : members)
			{
				if (!member.isHotLock() && raids.inRange(boss, member.getLevel()))
				{
					able.add(member);
				}
			}
			if (able.size() < 3)
			{
				continue; // a clan raid is the clan's own: a few members at least
			}
			for (RaidLoot.Group group : boss.loot())
			{
				for (RaidLoot.Entry drop : group.entries())
				{
					for (ColdBot member : able)
					{
						if (ColdLife.wearGain(member, drop.itemId(), life) > 0)
						{
							return new ClanGoals.Goal(ClanGoals.Kind.RAID, boss.id(), drop.itemId(), member.getId(), now, 0, 1);
						}
					}
				}
			}
			if ((best == null) || (boss.level() > best.level()))
			{
				best = boss;
			}
		}
		return (best == null) ? null : new ClanGoals.Goal(ClanGoals.Kind.RAID, best.id(), 0, 0L, now, 0, 1);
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
	 * @return whether all of them were bought
	 */
	private boolean buy(Clan clan, int itemId, int count, long budget, long shopPrice, Host host, ClanGoals.Settings settings, long now, String why)
	{
		if ((count < 1) || (budget <= 0L) || !clan.getWarehouse().validateCapacity(1))
		{
			return false;
		}
		final List<ClanGoals.Seller> sellers = new ArrayList<>(ClanStores.sellers(itemId, clan.getId()));
		sellers.addAll(host.stockSellers(itemId));
		if (shopPrice > 0L)
		{
			sellers.add(new ClanGoals.Seller(ClanGoals.Source.SHOP, shopPrice, count, null));
		}
		final List<ClanGoals.Seller> picked = ClanGoals.cheapest(sellers, count, budget, ClanGoals.fairCap(host.traderPrice(itemId), settings));
		if (picked.isEmpty())
		{
			return false;
		}
		int bought = 0;
		for (ClanGoals.Seller seller : picked)
		{
			final long cost = seller.unitPrice() * seller.count();
			if ((cost > Integer.MAX_VALUE) || !LivingClans.withdraw(clan, Inventory.ADENA_ID, (int) cost))
			{
				break;
			}
			final boolean done;
			switch (seller.source())
			{
				case PLAYER_STORE:
				{
					final ClanStores.Line line = (ClanStores.Line) seller.where();
					done = ClanStores.buy(line, (int) seller.count(), clan.getWarehouse(), leaderName(clan)) != null;
					if (done)
					{
						_ledger.log(clan.getId(), now, "Bought " + seller.count() + " " + name(itemId) + " from " + line.owner().getName() + "'s store for " + DecisionLog.num(cost) + " adena " + why);
					}
					break;
				}
				case TOWN_STOCK:
				{
					done = host.takeStock((String) seller.where(), itemId, seller.count()) && (LivingClans.deposit(clan, itemId, (int) seller.count()) > 0);
					if (done)
					{
						_ledger.log(clan.getId(), now, "Bought " + seller.count() + " " + name(itemId) + " from the stores of " + seller.where() + " for " + DecisionLog.num(cost) + " adena " + why);
					}
					break;
				}
				default:
				{
					done = LivingClans.deposit(clan, itemId, (int) seller.count()) > 0;
					if (done)
					{
						_ledger.log(clan.getId(), now, "Bought " + seller.count() + " " + name(itemId) + " in a shop for " + DecisionLog.num(cost) + " adena " + why);
					}
					break;
				}
			}
			if (!done)
			{
				LivingClans.deposit(clan, Inventory.ADENA_ID, (int) cost); // the seller changed meanwhile: the adena goes back
				break;
			}
			bought += (int) seller.count();
		}
		return bought >= count;
	}

	/** @return the adena the treasury keeps back for the next level-up, while the clan is below its ambition */
	private static long reserve(Clan clan, ClanRules.Entry entry)
	{
		final ClanRules.Cost cost = (clan.getLevel() < entry.roll().ambition()) ? ClanRules.levelCost(clan.getLevel()) : null;
		return (cost == null) ? 0L : cost.adena();
	}

	/**
	 * Hands one piece of the clan warehouse to a cold member, which puts it on; what it takes off goes into its bag.
	 * @return whether it put the piece on
	 */
	private boolean give(Clan clan, ColdBot member, int itemId, ColdLife.Context life, long now)
	{
		if (!LivingClans.withdraw(clan, itemId, 1))
		{
			return false;
		}
		final List<DecisionLog.Event> events = new ArrayList<>();
		final boolean worn;
		synchronized (member)
		{
			worn = !member.isHotLock() && ColdLife.wearRaidPiece(member, itemId, life, events);
		}
		if (!worn)
		{
			LivingClans.deposit(clan, itemId, 1);
			return false;
		}
		events.clear();
		events.add(new DecisionLog.Event(null, "Was handed " + name(itemId) + " from the clan warehouse and put it on"));
		member.getDecisions().addTick(now, events);
		_dao.update(member);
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
		final Set<Integer> pieces = new HashSet<>();
		for (Item item : clan.getWarehouse().getItems())
		{
			if (shop.wearable(item.getId()) && (shop.items().piece(item.getId()) != null))
			{
				pieces.add(item.getId());
			}
		}
		int handed = 0;
		for (ColdBot member : weakestFirst(members, life))
		{
			if (pieces.isEmpty() || (handed >= settings.handOutsPerPass()))
			{
				return;
			}
			int best = 0;
			int bestGain = 0;
			for (int itemId : pieces)
			{
				final int gain = ColdLife.wearGain(member, itemId, life);
				if (gain > bestGain)
				{
					best = itemId;
					bestGain = gain;
				}
			}
			if ((best != 0) && give(clan, member, best, life, now))
			{
				handed++;
				if (clan.getWarehouse().getItemByItemId(best) == null)
				{
					pieces.remove(best);
				}
			}
		}
	}

	/** Cold members put in the clan warehouse what they kept for the clan: pieces a clanmate would wear and the craft's materials. */
	private void store(Clan clan, List<ColdBot> members, ColdLife.Context life, Map<Integer, Long> needs)
	{
		final Map<Integer, Long> stillNeeded = new HashMap<>(needs);
		for (ColdBot member : members)
		{
			if (member.isHotLock() || (life.storage() == null))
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
					final int added = LivingClans.deposit(clan, itemId, (int) Math.min(Integer.MAX_VALUE, count));
					if (added < count)
					{
						member.getItems().takeIn(itemId, count - added);
					}
					if (added > 0)
					{
						stillNeeded.computeIfPresent(itemId, (k, v) -> Math.max(0L, v - added));
						member.getDecisions().add(System.currentTimeMillis(), null, "Put " + added + " " + name(itemId) + " in the clan warehouse for the clan");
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
