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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.FeatureConfig;
import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.managers.CastleManager;
import org.l2jmobius.gameserver.managers.CastleManorManager;
import org.l2jmobius.gameserver.managers.MercTicketManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Door;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.clan.ClanAccess;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.sevensigns.SevenSigns;
import org.l2jmobius.gameserver.model.siege.Castle;
import org.l2jmobius.gameserver.model.siege.Siege;
import org.l2jmobius.gameserver.model.siege.manor.CropProcure;
import org.l2jmobius.gameserver.model.siege.manor.Seed;
import org.l2jmobius.gameserver.model.siege.manor.SeedProduction;

/**
 * What a living clan does with the castle it holds, in the clan pass: it sets the tax rate, plans the next manor period, reinforces the
 * gates and walls before a siege and takes the Lord's Crown ({@link ClanCastleRules} decides, this class reads the server's numbers and
 * writes the real castle). The server's own checks are the chamberlain's (CastleChamberlain: no change while a siege runs, the rate under
 * the seal's limit, the manor's seed and crop limits and price range) and its calls are the ones the chamberlain and the manor packets make
 * (Castle.setTaxPercent, Castle.setDoorUpgrade, CastleManorManager.setNextSeedProduction and setNextCropProcure).
 * <p>A cold lord writes them at once. A hot lord (a live character) does it through the same calls on the game thread, after the checks the
 * server makes of a player (a clan leader, the castle rights). shortcut: the hot lord does not walk to the chamberlain first (no existing
 * hot clan action walks); add a walk leg when a live test wants to see it.
 * <p>shortcut: the last tax change, the manor window already planned, last period's sales and the crown given are kept in memory only; after a
 * restart the tax is the same pick (no change), the window is planned again from the hunters alone, and a lord that lost its crown with the
 * bag gets one more.
 */
final class ClanCastleDirector
{
	private static final Logger LOGGER = Logger.getLogger(ClanCastleDirector.class.getName());

	/** module.ini ClanCastleOps: off, the pass leaves every castle as it is (cold and hot lords alike). */
	private static volatile boolean _enabled = true;

	/** @param on module.ini ClanCastleOps */
	static void setEnabled(boolean on)
	{
		_enabled = on;
	}

	/** module.ini CastleMercenaries: off, a lord posts no mercenary tickets (the rest of the castle work goes on). */
	private static volatile boolean _mercenaries = true;

	/** @param on module.ini CastleMercenaries */
	static void setMercenaries(boolean on)
	{
		_mercenaries = on;
	}

	/** The Lord's Crown (CastleChamberlain.CROWN). */
	static final int CROWN = 6841;
	private static final String[] KIND_NAMES =
	{
		"",
		"outer gate",
		"inner gate",
		"walls"
	};

	/** Last period's sales: seed id to seeds sold, crop id to crops bought. */
	private record Sales(Map<Integer, Integer> seeds, Map<Integer, Integer> crops)
	{
	}

	private final LivingClans _clans;
	private final ColdBotDao _dao;
	// The siege date and the manor window are the server's calendar time: the siege date is compared with Siege.stockNow() (real time at speed 1, the sim
	// calendar above it, where the cold layer owns the castle sieges' dates), never the cold clock the pass gets as now, which is ahead of real time after a
	// faster run. The tax rest is the cold layer's own time (its pass clock).
	private final Map<Integer, Long> _taxAt = new ConcurrentHashMap<>();
	private final Map<Integer, String> _planned = new ConcurrentHashMap<>();
	private final Map<Integer, Integer> _owner = new ConcurrentHashMap<>();
	private final Map<Integer, String> _written = new ConcurrentHashMap<>();
	private final Map<Integer, Sales> _sales = new ConcurrentHashMap<>();
	private final Set<Long> _crowned = ConcurrentHashMap.newKeySet();

	ClanCastleDirector(LivingClans clans, ColdBotDao dao)
	{
		_clans = clans;
		_dao = dao;
	}

	/**
	 * One pass over every living clan that holds a castle.
	 * @param now the time
	 * @param bots the bots (the hunters the manor plan reads)
	 * @param byChar the bots by character id
	 */
	void pass(long now, List<ColdBot> bots, Map<Long, ColdBot> byChar)
	{
		if (!_enabled)
		{
			return;
		}
		int[] levels = null;
		Map<Long, Player> hot = null;
		for (ClanRules.Entry entry : new ArrayList<>(_clans.book().entries()))
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			final Castle castle = ((clan == null) || (clan.getCastleId() <= 0)) ? null : CastleManager.getInstance().getCastleByOwner(clan);
			final ColdBot leader = (clan == null) ? null : byChar.get((long) clan.getLeaderId());
			if ((castle == null) || (leader == null) || (System.currentTimeMillis() < clan.getDissolvingExpiryTime()))
			{
				continue;
			}
			Player live = null;
			if (leader.isHotLock())
			{
				if (hot == null)
				{
					hot = PhantomManager.getInstance().livingPopulationPhantoms();
				}
				live = hot.get(leader.getId());
				if ((live == null) || !live.isClanLeader())
				{
					continue;
				}
			}
			if (levels == null)
			{
				levels = new int[bots.size()];
				for (int i = 0; i < levels.length; i++)
				{
					levels[i] = bots.get(i).getLevel();
				}
			}
			final int[] hunterLevels = levels;
			if (live == null)
			{
				operate(clan, castle, leader, null, hunterLevels, now);
				continue;
			}
			final Player player = live;
			ThreadPool.execute(() -> operate(clan, castle, leader, player, hunterLevels, now));
		}
	}

	/** One clan's castle work; {@code live} is the hot lord's character, or null for a cold lord. */
	private void operate(Clan clan, Castle castle, ColdBot leader, Player live, int[] hunterLevels, long now)
	{
		try
		{
			synchronized (castle)
			{
				if ((live != null) && !LivingClans.stillLive(leader, live))
				{
					return; // the character changed hands: a later pass decides again
				}
				final Integer before = _owner.put(castle.getResidenceId(), clan.getId());
				if ((before != null) && (before != clan.getId()))
				{
					_taxAt.remove(castle.getResidenceId()); // a new owner starts without the old one's memory
					_planned.remove(castle.getResidenceId());
					_sales.remove(castle.getResidenceId());
					_written.remove(castle.getResidenceId());
				}
				final boolean siege = castle.getSiege().isInProgress();
				if (!siege)
				{
					tax(clan, castle, leader, live, now);
					defend(clan, castle, leader, live, now);
					if (_mercenaries)
					{
						mercenaries(clan, castle, leader, live, now);
					}
					crown(clan, castle, leader, live, now);
				}
				manor(clan, castle, leader, live, hunterLevels, now);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: the castle work of clan " + clan.getName() + " failed: " + e.getMessage(), e);
		}
	}

	private void tax(Clan clan, Castle castle, ColdBot leader, Player live, long now)
	{
		if ((live != null) && !live.hasAccess(ClanAccess.CASTLE_VAULT))
		{
			return;
		}
		final int owner = SevenSigns.getInstance().getStrifeEffectOwner();
		final int limit = ClanCastleRules.taxLimit(owner == SevenSigns.CABAL_DAWN, owner == SevenSigns.CABAL_DUSK);
		final int target = ClanCastleRules.taxPick(leader.getTraits(), limit);
		final long real = now; // the rest between two changes is in cold time: it is the cold layer's own, not a stock timestamp
		final Long last = _taxAt.get(castle.getResidenceId());
		if ((last == null) && (castle.getTaxPercent() > 0) && (castle.getTaxPercent() <= limit))
		{
			_taxAt.put(castle.getResidenceId(), real); // first sight (a restart): the rate may be a real officer's, leave it for a rest
			return;
		}
		final int set = ClanCastleRules.taxChange(castle.getTaxPercent(), target, limit, (last == null) ? Long.MAX_VALUE : (real - last));
		if (set < 0)
		{
			return;
		}
		castle.setTaxPercent(set);
		_taxAt.put(castle.getResidenceId(), real);
		note(clan, leader, now, "Set " + castle.getName() + "'s tax to " + set + "%");
	}

	/** Reinforces the gates and walls when a siege is near, paying from the castle's treasury as the chamberlain's player would pay from the withdrawn treasury. */
	private void defend(Clan clan, Castle castle, ColdBot leader, Player live, long now)
	{
		final long start = castle.getSiege().getSiegeDate().getTimeInMillis();
		if (((live != null) && !live.hasAccess(ClanAccess.CASTLE_MANAGE_FUNCTIONS)) || (start < Siege.stockNow()) || (start > (Siege.stockNow() + ClanCastleRules.DEFENSE_LEAD_MS)))
		{
			return;
		}
		final Map<Integer, List<Door>> doors = new HashMap<>();
		final int[] current =
		{
			0,
			Integer.MAX_VALUE,
			Integer.MAX_VALUE,
			Integer.MAX_VALUE
		};
		for (Door door : castle.getDoors())
		{
			final int kind = kind(door.getDoorName());
			if (kind > 0)
			{
				doors.computeIfAbsent(kind, k -> new ArrayList<>()).add(door);
				current[kind] = Math.min(current[kind], door.getStat().getUpgradeHpRatio());
			}
		}
		for (int kind = 1; kind <= 3; kind++)
		{
			if (!doors.containsKey(kind))
			{
				current[kind] = Integer.MAX_VALUE; // this castle has no such door: nothing to buy
			}
		}
		for (ClanCastleRules.Upgrade upgrade : ClanCastleRules.defensePlan(castle.getTreasury(), current, ClanCastleDirector::doorPrice))
		{
			// shortcut: the treasury is read for the plan and paid in two steps with no lock against shop and tax income landing between them
			// (addToTreasuryNoTax refuses if it fell short, which is the only check); upgrade by a core lock if this ever shows.
			if (!castle.addToTreasuryNoTax(-(long) upgrade.price()))
			{
				return; // the treasury was less than it read
			}
			for (Door door : doors.get(upgrade.kind()))
			{
				castle.setDoorUpgrade(door.getId(), upgrade.level(), true);
			}
			note(clan, leader, now, "Reinforced " + castle.getName() + "'s " + KIND_NAMES[upgrade.kind()] + " to level " + upgrade.level() + " for " + DecisionLog.num(upgrade.price()) + " adena before the siege");
		}
	}

	/**
	 * Places a few mercenary tickets in the keep when a siege is near, after the upgrades, paying the cheapest allowed ticket's price from the
	 * treasury above the reserve. The checks are the ticket handler's (handlers.items.MercTicket: the lord, no siege running, the Seven Signs
	 * period and seal, the castle and type limits, the distance between tickets) and the placing is MercTicketManager.addTicket.
	 * shortcut: the spots are the owner restart points of the castle's zone and four steps of {@link #MERC_STEP} around each (kept if in sight of the
	 * restart point at the geodata's height and the server's distance rule passes), not a chosen defensive line; pick spots from the siege layout later.
	 */
	private void mercenaries(Clan clan, Castle castle, ColdBot leader, Player live, long now)
	{
		final long start = castle.getSiege().getSiegeDate().getTimeInMillis();
		if (((live != null) && (!live.hasAccess(ClanAccess.CASTLE_MERCENARIES) || !live.isCastleLord(castle.getResidenceId()))) || (start < Siege.stockNow()) || (start > (Siege.stockNow() + ClanCastleRules.DEFENSE_LEAD_MS)) || (SevenSigns.getInstance().getCurrentPeriod() != SevenSigns.PERIOD_SEAL_VALIDATION))
		{
			return;
		}
		final MercTicketManager tickets = MercTicketManager.getInstance();
		final int[] all = tickets.getItemIds();
		final int perCastle = MercTicketManager.GUARDIAN_TYPES_COUNT;
		final int[] ids = java.util.Arrays.copyOfRange(all, (castle.getResidenceId() - 1) * perCastle, castle.getResidenceId() * perCastle);
		final int seal = SevenSigns.getInstance().getStrifeEffectOwner(); // the same rule the mercenary manager sells and MercTicket places by (R9)
		final int ticket = ClanCastleRules.cheapestTicket(ids, id -> (seal == SevenSigns.CABAL_DAWN) || ((seal == SevenSigns.CABAL_DUSK) ? SevenSigns.getInstance().checkIsRookiePostingTicket(id) : !SevenSigns.getInstance().checkIsDawnPostingTicket(id)), ClanCastleDirector::ticketPrice);
		if (ticket == 0)
		{
			return;
		}
		int placed = 0;
		for (org.l2jmobius.gameserver.model.item.instance.Item item : tickets.getDroppedTickets())
		{
			if (tickets.getTicketCastleId(item.getId()) == castle.getResidenceId())
			{
				placed++;
			}
		}
		final int price = ticketPrice(ticket);
		int bought = 0;
		for (Location spot : mercSpots(castle))
		{
			if ((ClanCastleRules.mercCount(castle.getTreasury(), price, placed + bought, ClanCastleRules.MERC_CAP) <= 0) || tickets.isAtCasleLimit(ticket) || tickets.isAtTypeLimit(ticket))
			{
				break;
			}
			if (tickets.isTooCloseToAnotherTicket(spot.getX(), spot.getY(), spot.getZ()))
			{
				continue;
			}
			// shortcut: the treasury is paid in two steps as in defend() (no lock against income landing between them).
			if (!castle.addToTreasuryNoTax(-(long) price))
			{
				break;
			}
			boolean placedOk = false;
			try
			{
				placedOk = tickets.addTicket(ticket, castle, spot.getX(), spot.getY(), spot.getZ(), 0) >= 0;
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: placing a mercenary at " + castle.getName() + " failed: " + e.getMessage(), e);
			}
			if (!placedOk)
			{
				castle.addToTreasuryNoTax(price); // not placed: the money goes back
				break;
			}
			bought++;
		}
		if (bought > 0)
		{
			note(clan, leader, now, "Posted " + bought + " mercenaries (ticket " + ticket + ") at " + castle.getName() + " for " + DecisionLog.num((long) bought * price) + " adena before the siege");
		}
	}

	/** How far a spot is from its restart point, in game units (the server keeps tickets 25 apart). */
	private static final int MERC_STEP = 40;

	/** @return the spots in the keep to try, the restart points first and then their neighbours the geodata lets one walk to */
	private static List<Location> mercSpots(Castle castle)
	{
		final List<Location> spots = new ArrayList<>();
		final int[][] steps =
		{
			{0, 0},
			{MERC_STEP, 0},
			{0, MERC_STEP},
			{-MERC_STEP, 0},
			{0, -MERC_STEP}
		};
		for (int[] step : steps)
		{
			for (Location base : castle.getResidenceZone().getSpawns())
			{
				final int x = base.getX() + step[0];
				final int y = base.getY() + step[1];
				final boolean moved = (step[0] != 0) || (step[1] != 0);
				final int z = moved ? GeoEngine.getInstance().getHeight(x, y, base.getZ()) : base.getZ();
				if ((CastleManager.getInstance().getCastle(x, y, z) != castle) || (moved && !GeoEngine.getInstance().canSeeTarget(base.getX(), base.getY(), base.getZ(), x, y, z)))
				{
					continue;
				}
				spots.add(new Location(x, y, z));
			}
		}
		return spots;
	}

	/** @return the ticket's price (the item's own, as the merchant sells it), 0 when it has none */
	private static int ticketPrice(int itemId)
	{
		final ItemTemplate template = ItemData.getInstance().getTemplate(itemId);
		return (template == null) ? 0 : template.getReferencePrice();
	}

	/** @return 1 outer gate, 2 inner gate, 3 wall, 0 for any other door (the chamberlain's door lists name these, see Doors.xml) */
	static int kind(String name)
	{
		if (name == null)
		{
			return 0;
		}
		if (name.contains("outter"))
		{
			return 1;
		}
		if (name.contains("inner"))
		{
			return 2;
		}
		return name.contains("_wall") ? 3 : 0;
	}

	/** Mirrors CastleChamberlain.getDoorUpgradePrice (that method is private to the script), seal of strife discount included. */
	static int doorPrice(int kind, int level)
	{
		int price = 0;
		switch (kind)
		{
			case 1:
			{
				price = (level == 2) ? FeatureConfig.OUTER_DOOR_UPGRADE_PRICE2 : (level == 3) ? FeatureConfig.OUTER_DOOR_UPGRADE_PRICE3 : (level == 5) ? FeatureConfig.OUTER_DOOR_UPGRADE_PRICE5 : 0;
				break;
			}
			case 2:
			{
				price = (level == 2) ? FeatureConfig.INNER_DOOR_UPGRADE_PRICE2 : (level == 3) ? FeatureConfig.INNER_DOOR_UPGRADE_PRICE3 : (level == 5) ? FeatureConfig.INNER_DOOR_UPGRADE_PRICE5 : 0;
				break;
			}
			case 3:
			{
				price = (level == 2) ? FeatureConfig.WALL_UPGRADE_PRICE2 : (level == 3) ? FeatureConfig.WALL_UPGRADE_PRICE3 : (level == 5) ? FeatureConfig.WALL_UPGRADE_PRICE5 : 0;
				break;
			}
		}
		final int owner = SevenSigns.getInstance().getStrifeEffectOwner();
		return ClanCastleRules.sealPrice(price, owner == SevenSigns.CABAL_DAWN, owner == SevenSigns.CABAL_DUSK);
	}

	private void crown(Clan clan, Castle castle, ColdBot leader, Player live, long now)
	{
		if (live != null)
		{
			if (live.getInventory().getItemByItemId(CROWN) != null)
			{
				return;
			}
			live.addItem(ItemProcessType.REWARD, CROWN, 1, null, true);
		}
		else
		{
			// shortcut: a cold lord gets it once per run (a bag that sells it is not asked again), the bag's gear logic may still sell it.
			if (!_crowned.add(leader.getId()) || (leader.getItems().held().getOrDefault(CROWN, 0L) > 0L))
			{
				return;
			}
			leader.getItems().takeIn(CROWN, 1L);
		}
		note(clan, leader, now, "Took the Lord's Crown of " + castle.getName());
	}

	private void manor(Clan clan, Castle castle, ColdBot leader, Player live, int[] hunterLevels, long now)
	{
		if (!GeneralConfig.ALLOW_MANOR)
		{
			return;
		}
		final CastleManorManager manor = CastleManorManager.getInstance();
		final int id = castle.getResidenceId();
		if (!manor.isModifiablePeriod())
		{
			if (manor.isManorApproved())
			{
				remember(manor, id); // the period runs: its sales are what the next plan reads, until the window opens
			}
			return;
		}
		if ((live != null) && !live.hasAccess(ClanAccess.CASTLE_MANOR))
		{
			return;
		}
		// shortcut: the mode can flip to APPROVED between the check above and the writes below (the server's own packets race the same way);
		// the write then lands in the next-period lists after the change and is read at the following one. Upgrade by taking the manor's lock.
		// The window's key is the time the manor next changes mode (constant while the window is open, whatever the configured hours).
		final String window = manor.getNextModeChange();
		if (window.equals(_planned.get(id)))
		{
			return;
		}
		final List<SeedProduction> nextSeeds = orEmpty(manor.getSeedProduction(id, true));
		final List<CropProcure> nextCrops = orEmpty(manor.getCropProcure(id, true));
		final boolean empty = nextSeeds.isEmpty() && nextCrops.isEmpty();
		if (!empty && !signature(nextSeeds, nextCrops).equals(_written.get(id)))
		{
			_planned.put(id, window);
			return; // a real officer set this period's plan: leave it
		}
		_planned.put(id, window);
		final Sales sales = _sales.getOrDefault(id, new Sales(Map.of(), Map.of()));
		final List<ClanCastleRules.Crop> crops = new ArrayList<>();
		for (Seed seed : manor.getSeedsForCastle(id))
		{
			int hunters = 0;
			for (int level : hunterLevels)
			{
				if (Math.abs(level - seed.getLevel()) <= ClanCastleRules.HUNTER_LEVELS)
				{
					hunters++;
				}
			}
			crops.add(new ClanCastleRules.Crop(seed.getSeedId(), seed.getCropId(), seed.getLevel(), seed.getSeedLimit(), seed.getCropLimit(), seed.getSeedMinPrice(), seed.getSeedMaxPrice(), seed.getSeedReferencePrice(), seed.getCropMinPrice(), seed.getCropMaxPrice(), seed.getCropReferencePrice(), hunters, sales.seeds().getOrDefault(seed.getSeedId(), 0), sales.crops().getOrDefault(seed.getCropId(), 0)));
		}
		final ClanCastleRules.ManorPlan plan = ClanCastleRules.manorPlan(crops, castle.getTreasury());
		final List<SeedProduction> seeds = new ArrayList<>();
		final List<CropProcure> procure = new ArrayList<>();
		String how = "";
		if (!plan.isEmpty())
		{
			for (ClanCastleRules.Line line : plan.seeds())
			{
				seeds.add(new SeedProduction(line.id(), line.amount(), line.price(), line.amount()));
			}
			for (ClanCastleRules.Line line : plan.crops())
			{
				procure.add(new CropProcure(line.id(), line.amount(), 1, line.amount(), line.price()));
			}
		}
		else
		{
			// Nothing to size from: the current period again, unless the next one is already set.
			if (manor.getSeedProduction(id, false) == null || manor.getCropProcure(id, false) == null || manor.getManorCost(id, false) > (long) (castle.getTreasury() * ClanCastleRules.MANOR_SHARE))
			{
				return; // the server blanked it as unaffordable at the change: do not arm it again
			}
			for (SeedProduction sp : orEmpty(manor.getSeedProduction(id, false)))
			{
				seeds.add(new SeedProduction(sp.getId(), sp.getStartAmount(), sp.getPrice(), sp.getStartAmount()));
			}
			for (CropProcure cp : orEmpty(manor.getCropProcure(id, false)))
			{
				procure.add(new CropProcure(cp.getId(), cp.getStartAmount(), cp.getReward(), cp.getStartAmount(), cp.getPrice()));
			}
			how = " (the current period again)";
		}
		if (seeds.isEmpty() && procure.isEmpty())
		{
			return;
		}
		manor.setNextSeedProduction(seeds, id);
		manor.setNextCropProcure(procure, id);
		_written.put(id, signature(seeds, procure));
		long seedCount = 0L;
		for (SeedProduction sp : seeds)
		{
			seedCount += sp.getStartAmount();
		}
		long cropCount = 0L;
		for (CropProcure cp : procure)
		{
			cropCount += cp.getStartAmount();
		}
		note(clan, leader, now, "Set the next manor period of " + castle.getName() + ": " + DecisionLog.num(seedCount) + " seeds, " + DecisionLog.num(cropCount) + " crops" + how);
	}

	/**
	 * What a plan holds, to tell the bot's own plan from an officer's. The content, not the list objects: at the period change the server copies
	 * the next-period lists into new ones with the amounts reset, so the bot's plan is the same plan in a new list.
	 */
	private static String signature(List<SeedProduction> seeds, List<CropProcure> crops)
	{
		final StringBuilder sb = new StringBuilder();
		for (SeedProduction sp : seeds)
		{
			sb.append('s').append(sp.getId()).append(':').append(sp.getStartAmount()).append(':').append(sp.getPrice()).append(';');
		}
		for (CropProcure cp : crops)
		{
			sb.append('c').append(cp.getId()).append(':').append(cp.getStartAmount()).append(':').append(cp.getPrice()).append(';');
		}
		return sb.toString();
	}

	private static <T> List<T> orEmpty(List<T> list)
	{
		return (list == null) ? List.of() : list;
	}

	/** Keeps what the running period sold so far, for the plan the window after it makes. */
	private void remember(CastleManorManager manor, int castleId)
	{
		final Map<Integer, Integer> seeds = new HashMap<>();
		for (SeedProduction sp : orEmpty(manor.getSeedProduction(castleId, false)))
		{
			seeds.put(sp.getId(), sp.getStartAmount() - sp.getAmount());
		}
		final Map<Integer, Integer> crops = new HashMap<>();
		for (CropProcure cp : orEmpty(manor.getCropProcure(castleId, false)))
		{
			crops.put(cp.getId(), cp.getStartAmount() - cp.getAmount());
		}
		_sales.put(castleId, new Sales(seeds, crops));
	}

	/** Writes a decision to the lord's log, the clan's log and the server log. */
	private void note(Clan clan, ColdBot leader, long now, String text)
	{
		_clans.book().ledger().log(clan.getId(), now, text);
		leader.getDecisions().add(now, null, text);
		_dao.update(leader);
		LOGGER.info("LivingPopulation: clan " + clan.getName() + ": " + text + ".");
	}
}
