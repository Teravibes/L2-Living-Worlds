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

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.FeatureConfig;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.managers.BotClanManager;
import org.l2jmobius.gameserver.managers.IdManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.clan.ClanMember;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.PledgeCrest;
import org.l2jmobius.gameserver.network.serverpackets.PledgeShowInfoUpdate;
import org.l2jmobius.gameserver.network.serverpackets.PledgeShowMemberListAdd;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;

/**
 * Real clans for the living bots (specs/clans.md, Phase C1). Leaders are appointed from the bots whose class path ends
 * in a third class, the clans are the server's own {@link Clan} objects (stored in {@code clan_data}, members in
 * {@code characters.clanid}), and cold bots take part through their character rows: a bot that has no character yet
 * gets one made, unspawned, the first time it needs one. A hot bot is the same character, so it only has to be linked to
 * its clan when it enters the world ({@link #attach}). The rules are in {@link ClanRules}; the rolls and crest set of
 * each clan are kept in the book (a side file, {@code LivingPopulation-clans.txt}).
 *
 * <p>Treasury (Phase C2): a member pays its clan's tithe out of the income it is credited ({@link #tithe}); the adena waits in memory
 * and {@link #flush} puts it into the real clan warehouse through the server's own container code, which works with nobody online
 * (ItemContainer.addItem, ItemContainer.java:262, then Item.updateDatabase(true), Item.java:1255; the warehouse's bulk save skips an
 * offline owner, ItemContainer.java:578). A leader levels the clan with the server's costs ({@link ClanRules#levelCost}).
 *
 * <p>shortcut: levels 3 to 5 need Blood Mark, Alliance Manifesto and Seal of Aspiration; only the Blood Mark drops from a monster
 * (Blood Queen), the other two are quest rewards (Phase C3), so a clan passes level 3 only when a bot found those items; levels 6 and up
 * need clan reputation, whose sources are Phase C3. Members hand the items to the clan warehouse ({@link #handIn}, {@link #collect}).
 * <p>The tithe is a share of the hunting income credited to a cold bot (adena drops, loot value, found gear) and of the net adena a hot bot
 * gained since its last capture (the spec's rule); a real player's clan gets {@link ClanRules#PLAYER_CLAN_TITHE} (MANUAL).
 * <p>shortcut: tithes wait in memory until the next snapshot (the flush); a crash loses at most those (user: accepted).
 * <p>A hot bot founds and joins through the server's own path on its live character; a cold one through the same rows without a Player.
 * <p>Clans start at level 0, which the server caps at 10 members ({@code Clan.getMaxNrOfMembers}), as for a player's new clan; the leader
 * levels it up.
 * <p>A cold founding fires no {@code ON_PLAYER_CLAN_CREATE} (it needs a Player); no script listens to it (checked: only ClanTable fires it).
 */
public final class LivingClans
{
	private static final Logger LOGGER = Logger.getLogger(LivingClans.class.getName());
	/** Time between director passes (module.ini ClanPassMinutes, 5 by default). */
	static volatile long PASS_INTERVAL_MS = 300_000L;
	/** At most this many joins per pass, so a first pass does not make thousands of characters at once (module.ini ClanJoinsPerPass, 50 by default). */
	static volatile int JOINS_PER_PASS = 50;

	/**
	 * @param passMinutes minutes between director passes
	 * @param joinsPerPass the most joins in one pass
	 */
	public static void setPace(int passMinutes, int joinsPerPass)
	{
		PASS_INTERVAL_MS = Math.max(1, passMinutes) * 60_000L;
		JOINS_PER_PASS = Math.max(1, joinsPerPass);
	}
	/** The pledge crest file every crest set holds (BotClanManager.DEFAULT_PLEDGE_CREST_FILE). */
	private static final String CREST_FILE = "pledge_16x12.dds";
	/** The power grade of a leader and of a new member (Player.java:6989-6999, RequestAnswerJoinPledge.java:98). */
	private static final int LEADER_GRADE = 1;
	private static final int MEMBER_GRADE = 5;

	private final Random _random;
	private final ColdBotDao _dao;
	private final ClanRules.Book _book = new ClanRules.Book();
	private long _nextPassAt;
	private List<String> _crestSets;
	private final ClanRules.Pending _pending = new ClanRules.Pending(); // the tithe not yet in a warehouse
	private final Map<Long, Flight> _inFlight = new ConcurrentHashMap<>(); // hot bots whose founding or join waits on the game thread

	/** A hot founding (its clan name, crest and the leader's gear class) or a join ({@link #JOINING}) still waiting on the game thread. */
	private record Flight(String name, String crest, int gearClass)
	{
		boolean founding()
		{
			return name != null;
		}
	}

	private static final Flight JOINING = new Flight(null, null, 0);

	public LivingClans(Random random, ColdBotDao dao)
	{
		_random = random;
		_dao = dao;
	}

	public ClanRules.Book book()
	{
		return _book;
	}

	/**
	 * Called once the bots are loaded: gives them their clan from the character rows, and puts back the crest of every clan in the book.
	 * @param bots the bots
	 */
	public void start(List<ColdBot> bots)
	{
		final Map<Long, Integer> clanByChar = new HashMap<>();
		for (Map.Entry<Long, long[]> row : characterRows().entrySet())
		{
			if (row.getValue()[0] > 0)
			{
				clanByChar.put(row.getKey(), (int) row.getValue()[0]);
			}
		}
		ClanRules.restoreMembership(bots, clanByChar);
		for (ClanRules.Entry entry : new ArrayList<>(_book.entries()))
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			if (clan == null)
			{
				_book.remove(entry.clanId()); // dissolved while the module was off
			}
			else
			{
				setCrest(clan, entry.crest());
			}
		}
		LOGGER.info("LivingPopulation: " + _book.entries().size() + " living clan(s) restored.");
	}

	/**
	 * One tick. Every tick it keeps the bots' clan ids true to the server's membership and links hot characters to their clan; every
	 * {@link #PASS_INTERVAL_MS} it appoints leaders, founds the missing clans and recruits.
	 * @param now the time
	 * @param bots the bots
	 */
	public void tick(long now, List<ColdBot> bots)
	{
		try
		{
			reconcile(bots);
			if (now < _nextPassAt)
			{
				return;
			}
			_nextPassAt = now + PASS_INTERVAL_MS;
			final Map<Long, long[]> rows = characterRows();
			final Map<Long, ColdBot> byChar = new HashMap<>();
			for (ColdBot bot : bots)
			{
				if (bot.getCharId() > 0)
				{
					byChar.put(bot.getCharId(), bot);
				}
			}
			flush();
			handIn(bots);
			levelUp(bots, byChar);
			found(now, bots, rows, byChar);
			recruit(now, bots, rows, byChar);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: the clan pass failed: " + e.getMessage(), e);
		}
	}

	/**
	 * A member's tithe on income it was just credited: the rolled tithe of its living clan, or {@link ClanRules#PLAYER_CLAN_TITHE} for a
	 * real player's clan.
	 * @param bot the member
	 * @param income what it earned
	 * @param held the adena it holds
	 * @return the adena to take from it (0 for a bot in no clan); the caller takes it
	 */
	public long tithe(ColdBot bot, long income, long held)
	{
		if (bot.getClanId() == 0L)
		{
			return 0L;
		}
		final int clanId = (int) bot.getClanId();
		final ClanRules.Entry entry = _book.get(clanId);
		final long paid = Math.min(ClanRules.tithe(income, (entry != null) ? entry.roll().tithe() : ClanRules.PLAYER_CLAN_TITHE, held), treasuryRoom(clanId));
		_pending.add(clanId, paid);
		return Math.max(0L, paid);
	}

	/** @return the adena the clan warehouse can still take, counting the tithes waiting for it (the server caps a stack at MaxAdena) */
	private long treasuryRoom(int clanId)
	{
		final Clan clan = ClanTable.getInstance().getClan(clanId);
		if (clan == null)
		{
			return 0L;
		}
		final Item held = clan.getWarehouse().getItemByItemId(Inventory.ADENA_ID);
		return Math.max(0L, PlayerConfig.MAX_ADENA - ((held == null) ? 0L : held.getCount()) - _pending.waiting(clanId));
	}

	/** Puts the waiting tithes into the clans' warehouses (every snapshot, so a crash loses nothing beyond the last one). */
	public synchronized void flush()
	{
		for (Map.Entry<Integer, Long> waiting : _pending.drain().entrySet())
		{
			final Clan clan = ClanTable.getInstance().getClan(waiting.getKey());
			if (clan == null) // a dissolved clan's adena goes with it
			{
				continue;
			}
			final Item held = clan.getWarehouse().getItemByItemId(Inventory.ADENA_ID);
			final long room = Math.max(0L, PlayerConfig.MAX_ADENA - ((held == null) ? 0L : held.getCount()));
			final int amount = (int) Math.min(Math.min(Integer.MAX_VALUE, room), waiting.getValue());
			final long kept = waiting.getValue() - deposit(clan, Inventory.ADENA_ID, amount);
			if (kept > 0L)
			{
				_pending.add(waiting.getKey(), kept); // not taken this time (full treasury or a failed add): it waits for the next flush
			}
		}
	}

	/**
	 * Puts items into the clan warehouse through the server's container code, saved at once (it works with nobody online). The row is
	 * written with the item's whole count, so a write the database refused is made good by the next save of the same stack.
	 * @return the count added (0 when the server took none)
	 */
	private static int deposit(Clan clan, int itemId, int count)
	{
		if (count <= 0)
		{
			return 0;
		}
		final Item item = clan.getWarehouse().addItem(ItemProcessType.TRANSFER, itemId, count, null, null);
		if (item == null)
		{
			LOGGER.warning("LivingPopulation: the warehouse of clan " + clan.getName() + " refused " + count + " of item " + itemId + ".");
			return 0;
		}
		item.updateDatabase(true);
		return count;
	}

	/** @return whether the clan warehouse held the items and gave them up (saved at once) */
	private static boolean withdraw(Clan clan, int itemId, int count)
	{
		final Item held = clan.getWarehouse().getItemByItemId(itemId);
		if ((held == null) || (held.getCount() < count))
		{
			return false;
		}
		clan.getWarehouse().destroyItemByItemId(ItemProcessType.TRANSFER, itemId, count, null, null);
		final Item left = clan.getWarehouse().getItemByItemId(itemId);
		if (left != null)
		{
			left.updateDatabase(true);
		}
		return true;
	}

	/**
	 * A cold member hands the clan items it carries (Blood Mark and the two after it) to its clan warehouse, where the level-up finds
	 * them whoever the leader is. The simplest correct way: no row-to-row transfer, no waiting for the leader to be cold.
	 */
	private synchronized void handIn(List<ColdBot> bots)
	{
		for (ColdBot bot : bots)
		{
			final Clan clan = ((bot.getClanId() == 0L) || bot.isHotLock()) ? null : ClanTable.getInstance().getClan((int) bot.getClanId());
			if (clan == null)
			{
				continue;
			}
			for (int itemId : ClanRules.CLAN_ITEMS)
			{
				final int count = (int) Math.min(Integer.MAX_VALUE, bot.getItems().held().getOrDefault(itemId, 0L)); // a warehouse stack holds an int
				if ((count > 0) && bot.getItems().remove(itemId, count))
				{
					final int added = deposit(clan, itemId, count);
					if (added < count)
					{
						bot.getItems().takeIn(itemId, count - added); // what the warehouse did not take stays with the bot
					}
					_dao.update(bot);
				}
			}
		}
	}

	/**
	 * A hot member's real pickups of the clan items are moved off the character at capture: into its clan warehouse, or into its row's
	 * bag when it has no living clan.
	 */
	public synchronized void collect(ColdBot bot, Player player)
	{
		final Clan clan = (bot.getClanId() == 0L) ? null : ClanTable.getInstance().getClan((int) bot.getClanId());
		for (int itemId : ClanRules.CLAN_ITEMS)
		{
			final Item held = player.getInventory().getItemByItemId(itemId);
			if (held == null)
			{
				continue;
			}
			final int count = held.getCount();
			if (player.destroyItemByItemId(ItemProcessType.TRANSFER, itemId, count, null, false))
			{
				if (clan != null)
				{
					deposit(clan, itemId, count);
				}
				else
				{
					bot.getItems().takeIn(itemId, count);
				}
			}
		}
	}

	/**
	 * The leader levels its clan with the server's costs ({@code Clan.levelUpClan}, Clan.java:2545-2700). A cold leader: the treasury hands
	 * the adena and the item over, the leader's row pays SP, and {@code changeLevel} raises the clan. A hot leader: the same goods go
	 * to the live character, which levels the clan through {@code levelUpClan} itself, paying real SP, adena and item.
	 */
	private synchronized void levelUp(List<ColdBot> bots, Map<Long, ColdBot> byChar)
	{
		Map<Long, Player> hot = null;
		for (ClanRules.Entry entry : new ArrayList<>(_book.entries()))
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			final ColdBot leader = (clan == null) ? null : byChar.get((long) clan.getLeaderId());
			if ((leader == null) || (System.currentTimeMillis() < clan.getDissolvingExpiryTime()))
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
			final ClanRules.Cost cost = ClanRules.levelUpCost(clan.getLevel(), entry.roll().ambition(), (live != null) ? live.getSp() : leader.getSp(), clan.getWarehouse().getAdena(), item -> clan.getWarehouse().getItemByItemId(item) != null);
			if (cost == null)
			{
				continue;
			}
			if (live != null)
			{
				final Player leaderPlayer = live;
				ThreadPool.execute(() -> levelUpHot(clan, leaderPlayer, cost));
				continue;
			}
			if ((cost.adena() > 0L) && !withdraw(clan, Inventory.ADENA_ID, (int) cost.adena()))
			{
				continue;
			}
			if ((cost.item() != 0) && !withdraw(clan, cost.item(), 1))
			{
				if (cost.adena() > 0L)
				{
					deposit(clan, Inventory.ADENA_ID, (int) cost.adena()); // the item was gone after all: the adena goes back
				}
				continue;
			}
			leader.setSp(leader.getSp() - cost.sp());
			clan.changeLevel(clan.getLevel() + 1);
			leader.getDecisions().add(System.currentTimeMillis(), null, "Raised the clan " + clan.getName() + " to level " + clan.getLevel());
			_dao.update(leader);
			LOGGER.info("LivingPopulation: clan " + clan.getName() + " is now level " + clan.getLevel() + ".");
		}
	}

	/** The hot leader's level-up: the goods go to the character, the server's own rule charges them, and what it did not take goes back. */
	private synchronized void levelUpHot(Clan clan, Player leader, ClanRules.Cost cost)
	{
		if ((cost.adena() > 0L) && !withdraw(clan, Inventory.ADENA_ID, (int) cost.adena()))
		{
			return;
		}
		if ((cost.item() != 0) && !withdraw(clan, cost.item(), 1))
		{
			if (cost.adena() > 0L)
			{
				deposit(clan, Inventory.ADENA_ID, (int) cost.adena());
			}
			return;
		}
		if (cost.adena() > 0L)
		{
			leader.addAdena(ItemProcessType.TRANSFER, (int) cost.adena(), null, false);
		}
		if (cost.item() != 0)
		{
			leader.addItem(ItemProcessType.TRANSFER, cost.item(), 1, null, false);
		}
		final int before = clan.getLevel();
		if (clan.levelUpClan(leader))
		{
			LOGGER.info("LivingPopulation: clan " + clan.getName() + " is now level " + clan.getLevel() + " (its hot leader paid).");
			return;
		}
		// Refused (for example the SP changed): take the goods back and return them to the treasury.
		if ((cost.adena() > 0L) && leader.reduceAdena(ItemProcessType.TRANSFER, (int) cost.adena(), null, false))
		{
			deposit(clan, Inventory.ADENA_ID, (int) cost.adena());
		}
		if ((cost.item() != 0) && leader.destroyItemByItemId(ItemProcessType.TRANSFER, cost.item(), 1, null, false))
		{
			deposit(clan, cost.item(), 1);
		}
		LOGGER.fine("LivingPopulation: clan " + clan.getName() + " stayed at level " + before + ".");
	}

	/** Clears the clan of a bot the server no longer counts as a member, and links the hot ones to their clan. */
	private void reconcile(List<ColdBot> bots)
	{
		Map<Long, Player> hot = null;
		for (ColdBot bot : bots)
		{
			if (bot.getClanId() == 0L)
			{
				continue;
			}
			final Clan clan = ClanTable.getInstance().getClan((int) bot.getClanId());
			if ((clan == null) || !clan.isMember((int) bot.getCharId()))
			{
				bot.setClanId(0L); // dismissed by a real clan's leader, or the clan is gone
				continue;
			}
			if (hot == null)
			{
				hot = PhantomManager.getInstance().livingPopulationPhantoms();
			}
			final Player player = hot.get(bot.getId());
			if (player != null)
			{
				final ClanMember member = clan.getClanMember(player.getObjectId());
				if (ClanRules.needsAttach(clan.getId(), (member != null) && (member.getPlayer() == player), player.getClanId()))
				{
					ThreadPool.execute(() -> attach(player, clan));
				}
			}
		}
	}

	private void found(long now, List<ColdBot> bots, Map<Long, long[]> rows, Map<Long, ColdBot> byChar)
	{
		final Set<Integer> covered = new HashSet<>();
		for (ClanRules.Entry entry : _book.entries())
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			final ColdBot leader = (clan == null) ? null : byChar.get((long) clan.getLeaderId());
			if (leader != null)
			{
				covered.add(ClassPath.gearClass(leader.getClassId(), leader.getId()));
			}
		}
		int foundingNow = 0; // hot foundings still on the game thread: their clans are not in the book yet
		for (Flight flight : _inFlight.values())
		{
			if (flight.founding())
			{
				covered.add(flight.gearClass());
				foundingNow++;
			}
		}
		final Map<Long, ColdBot> eligible = new HashMap<>();
		final List<ClanRules.Candidate> candidates = new ArrayList<>();
		for (ColdBot bot : bots)
		{
			final long[] row = rows.get(bot.getCharId());
			if (!usable(bot) || _inFlight.containsKey(bot.getId()) || !ClanRules.mayFound(bot.getLevel(), (int) bot.getClanId(), (row == null) ? 0L : row[2], now))
			{
				continue;
			}
			final int third = ClassPath.gearClass(bot.getClassId(), bot.getId());
			if (ClanRules.isThird(third))
			{
				eligible.put(bot.getId(), bot);
				candidates.add(new ClanRules.Candidate(bot.getId(), bot.getLevel(), third, bot.getZone()));
			}
		}
		final int wanted = ClanRules.clanCount(bots.size()) - _book.entries().size() - foundingNow;
		for (ClanRules.Candidate chosen : ClanRules.chooseLeaders(candidates, covered, wanted))
		{
			found(eligible.get(chosen.id()), now);
		}
	}

	private void recruit(long now, List<ColdBot> bots, Map<Long, long[]> rows, Map<Long, ColdBot> byChar)
	{
		final List<ClanRules.Candidate> pool = new ArrayList<>();
		final Map<Long, ColdBot> pooled = new HashMap<>();
		for (ColdBot bot : bots)
		{
			final long[] row = rows.get(bot.getCharId());
			if (usable(bot) && !_inFlight.containsKey(bot.getId()) && (bot.getClanId() == 0L) && ((row == null) || (row[1] <= now))) // no join penalty (Clan.java:2266)
			{
				pool.add(new ClanRules.Candidate(bot.getId(), bot.getLevel(), 0, bot.getZone()));
				pooled.put(bot.getId(), bot);
			}
		}
		int joins = JOINS_PER_PASS;
		for (ClanRules.Entry entry : new ArrayList<>(_book.entries()))
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			final ColdBot leader = (clan == null) ? null : byChar.get((long) clan.getLeaderId());
			if ((leader == null) || (clan.getCharPenaltyExpiryTime() > now) || (joins <= 0))
			{
				continue;
			}
			final int room = ClanRules.room(entry.roll().size(), clan.getMaxNrOfMembers(0), clan.getSubPledgeMembersCount(0));
			for (ClanRules.Candidate pick : ClanRules.nearest(new ClanRules.Candidate(leader.getId(), leader.getLevel(), 0, leader.getZone()), pool, Math.min(room, joins)))
			{
				pool.remove(pick);
				if (joinRecruited(pooled.get(pick.id()), clan))
				{
					joins--;
				}
			}
		}
	}

	/**
	 * @return whether the director may use the bot: any living bot but the named ones (the Merchant and the owner's, Zion's and the friend's); a hot one
	 *         founds and joins through the server's own path on its live character ({@link #found}, {@link #join})
	 */
	private static boolean usable(ColdBot bot)
	{
		return ColdSeedPlan.titleOf(bot.getName()) == null;
	}

	/** @return the bot's live character while it is hot, or null */
	private static Player live(ColdBot bot)
	{
		return bot.isHotLock() ? PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId()) : null;
	}

	/**
	 * Founds a clan with the bot as leader: the server's own {@code Clan} (what {@code ClanTable.createClan} does after its checks,
	 * ClanTable.java:196-233, without a Player and its packets), stored by {@code Clan.store}.
	 */
	private boolean found(ColdBot leader, long now)
	{
		final int charId = characterOf(leader);
		final int[] look = (charId == 0) ? null : appearance(charId);
		if (look == null)
		{
			return false;
		}
		final String name = ColdSeedPlan.newName(_random, n -> (ClanTable.getInstance().getClanByName(n) != null) || inFlightName(n));
		if (!ClanRules.validName(name))
		{
			return false;
		}
		final Set<String> used = _book.crests();
		used.addAll(BotClanManager.getInstance().crestSets());
		for (Flight flight : _inFlight.values()) // the crests of foundings still waiting on the game thread
		{
			if (flight.founding())
			{
				used.add(flight.crest());
			}
		}
		final String crest = ClanRules.pickCrest(crestSets(), used, _random);
		if (crest == null)
		{
			LOGGER.warning("LivingPopulation: every crest set is used; the clan " + name + " has none.");
		}
		final String crestSet = (crest == null) ? "" : crest;
		final Player player = live(leader);
		if (player != null)
		{
			// A hot leader founds it as a player does: the server's own ClanTable.createClan on its live character, on the game thread.
			if (_inFlight.putIfAbsent(leader.getId(), new Flight(name, crestSet, ClassPath.gearClass(leader.getClassId(), leader.getId()))) == null)
			{
				ThreadPool.execute(() -> foundHot(leader, player, charId, name, crestSet, now));
			}
			return true;
		}
		final Clan clan = new Clan(IdManager.getInstance().getNextId(), name);
		clan.setLeader(new ClanMember(clan, leader.getName(), leader.getLevel(), leader.getClassId(), charId, look[0] != 0, look[1]));
		clan.store(); // Clan.java:1036
		ClanTable.getInstance().registerClan(clan);
		if (!store(charId, clan.getId(), LEADER_GRADE))
		{
			// shortcut: destroyClan gives the leader's row the server's clan-create penalty (Clan.removeMemberInDatabase); only on a failed
			// character write, so the bot just waits that penalty out. Clear it here if such failures turn out to happen.
			ClanTable.getInstance().destroyClan(clan.getId()); // no clan left behind with a leader whose row does not point to it
			return false;
		}
		recordFounding(leader, clan, crestSet, now);
		return true;
	}

	/**
	 * The hot founding on the game thread (ClanTable.createClan sends the character's packets and fires the clan-create event). It runs only
	 * while the character is still this bot's live one; else nothing happens and a later pass decides again. The book gets the clan only
	 * once the server made it and the character row points to it; a clan whose row write failed is dissolved again.
	 */
	private void foundHot(ColdBot leader, Player player, int charId, String name, String crest, long now)
	{
		try
		{
			synchronized (leader) // the cooling captures under this lock, so the bot does not change hands mid-founding
			{
				synchronized (this) // against answerInvite joining it to a real clan at the same moment
				{
					if (!stillLive(leader, player) || (leader.getClanId() != 0L))
					{
						return;
					}
					final long createPenalty = player.getClanCreateExpiryTime();
					final Clan clan = ClanTable.getInstance().createClan(player, name);
					if (clan == null)
					{
						return; // the server refused (for example the name was just taken): a later pass picks again
					}
					if (!store(charId, clan.getId(), LEADER_GRADE))
					{
						ClanTable.getInstance().destroyClan(clan.getId());
						player.setClanCreateExpiryTime(createPenalty); // the dissolution's create penalty is not the bot's doing
						return;
					}
					recordFounding(leader, clan, crest, now);
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: the hot founding of " + name + " failed: " + e.getMessage(), e);
		}
		finally
		{
			_inFlight.remove(leader.getId());
		}
	}

	/** @return whether a hot founding still on the game thread holds this clan name (ClanTable.getClanByName ignores case too) */
	private boolean inFlightName(String name)
	{
		for (Flight flight : _inFlight.values())
		{
			if (flight.founding() && flight.name().equalsIgnoreCase(name))
			{
				return true;
			}
		}
		return false;
	}

	/** Records a founded clan: the bot's clan, the book entry with its rolls and crest, and the decision. */
	private void recordFounding(ColdBot leader, Clan clan, String crest, long now)
	{
		leader.setClanId(clan.getId());
		_book.put(new ClanRules.Entry(clan.getId(), ClanRules.roll(_random, FeatureConfig.CLAN_LEVEL_6_REQUIREMENT, FeatureConfig.CLAN_LEVEL_7_REQUIREMENT, FeatureConfig.CLAN_LEVEL_8_REQUIREMENT), crest));
		setCrest(clan, crest);
		leader.getDecisions().add(now, null, "Founded the clan " + clan.getName());
	}

	/** @return whether the character is still the bot's live one and in the world (a cooled bot's character is deleted) */
	private static boolean stillLive(ColdBot bot, Player player)
	{
		return bot.isHotLock() && (PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId()) == player) && (World.getInstance().getPlayer(player.getObjectId()) == player);
	}

	/**
	 * Adds the bot to the clan as the server does for a joining character (RequestAnswerJoinPledge.java:88-98): the member list of
	 * the clan and the character row. The cap is the server's (Clan.java:2283).
	 * @param bot the bot, cold or hot
	 * @param clan the clan
	 * @return whether it joined
	 */
	public boolean join(ColdBot bot, Clan clan)
	{
		if (clan.getSubPledgeMembersCount(0) >= clan.getMaxNrOfMembers(0))
		{
			return false;
		}
		final int charId = characterOf(bot);
		final int[] look = (charId == 0) ? null : appearance(charId);
		if ((look == null) || !store(charId, clan.getId(), MEMBER_GRADE))
		{
			return false;
		}
		clan.addBotMember(new ClanMember(clan, bot.getName(), bot.getLevel(), bot.getClassId(), charId, look[0] != 0, look[1])); // the public way to put an offline member in the roster
		bot.setClanId(clan.getId());
		bot.getDecisions().add(System.currentTimeMillis(), null, "Joined the clan " + clan.getName());
		return true;
	}

	/**
	 * A bot the director recruited. A cold one joins at once; a hot one joins on the game thread ({@link #joinHot}): as a cold one does, then its live
	 * character is linked to the clan and the clan's online members are told, as the server does when a player accepts an invite (RequestAnswerJoinPledge).
	 */
	private boolean joinRecruited(ColdBot bot, Clan clan)
	{
		final Player player = live(bot);
		if (player == null)
		{
			return join(bot, clan);
		}
		if (_inFlight.putIfAbsent(bot.getId(), JOINING) != null)
		{
			return false;
		}
		ThreadPool.execute(() -> joinHot(bot, player, clan));
		return true; // counted against this pass's joins; the game thread may still skip it
	}

	/** The hot join on the game thread, only while the character is still the bot's live one and the clan still stands. */
	private void joinHot(ColdBot bot, Player player, Clan clan)
	{
		try
		{
			synchronized (bot)
			{
				synchronized (this) // against answerInvite joining it to another clan at the same moment
				{
					if (!stillLive(bot, player) || (bot.getClanId() != 0L) || (ClanTable.getInstance().getClan(clan.getId()) != clan) || !join(bot, clan))
					{
						return; // cooled, already in a clan, the clan is gone, or no room: a later pass decides again
					}
					attach(player, clan);
					final SystemMessage joined = new SystemMessage(SystemMessageId.S1_HAS_JOINED_THE_CLAN);
					joined.addString(player.getName());
					clan.broadcastToOnlineMembers(joined);
					clan.broadcastToOtherOnlineMembers(new PledgeShowMemberListAdd(player), player);
					clan.broadcastToOnlineMembers(new PledgeShowInfoUpdate(clan));
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: the hot join of bot " + bot.getId() + " failed: " + e.getMessage(), e);
		}
		finally
		{
			_inFlight.remove(bot.getId());
		}
	}

	/**
	 * A real player's clan invited a hot bot: it joins when the roll says yes (the same MANUAL chance as a party invite) and the clan has room.
	 * Runs on the thread that answers, after the delay.
	 */
	public synchronized void answerInvite(ColdBot bot, Player inviter, Player player, int clanId, boolean accept)
	{
		// Checked again at the answer, as the server does when a player accepts (RequestAnswerJoinPledge): the clan that invited still
		// stands and the inviter is still in it, the character is still the bot's live one, and the server's join rules still allow it.
		final Clan clan = ClanTable.getInstance().getClan(clanId);
		final boolean valid = (clan != null) && inviter.isOnline() && (inviter.getClan() == clan) && stillLive(bot, player) && clan.checkClanJoinCondition(inviter, player, 0);
		if (accept && valid && (bot.getClanId() == 0L) && join(bot, clan)) // a second clan's invite answered in the same moment finds it taken
		{
			attach(player, clan);
			final SystemMessage joined = new SystemMessage(SystemMessageId.S1_HAS_JOINED_THE_CLAN);
			joined.addString(player.getName());
			clan.broadcastToOnlineMembers(joined);
			clan.broadcastToOtherOnlineMembers(new PledgeShowMemberListAdd(player), player);
			clan.broadcastToOnlineMembers(new PledgeShowInfoUpdate(clan));
			return;
		}
		final SystemMessage declined = new SystemMessage(SystemMessageId.S1_DID_NOT_RESPOND_INVITATION_TO_THE_CLAN_HAS_BEEN_CANCELLED);
		declined.addString(player.getName());
		inviter.sendPacket(declined);
	}

	/**
	 * Links a hot character to its clan, as the server does when a character enters the world (Player.java:6981-7003, EnterWorld.java:738).
	 * Runs on the game thread.
	 */
	private static void attach(Player player, Clan clan)
	{
		final ClanMember member = clan.getClanMember(player.getObjectId());
		if (member == null)
		{
			return;
		}
		member.setPlayer(player);
		player.setClan(clan);
		if (clan.getLeaderId() == player.getObjectId())
		{
			player.setPowerGrade(LEADER_GRADE);
			player.getClanPrivileges().enableAll();
		}
		else
		{
			if (player.getPowerGrade() == 0)
			{
				player.setPowerGrade(MEMBER_GRADE);
			}
			player.setClanPrivileges(clan.getRankPrivs(player.getPowerGrade()));
		}
		player.setPledgeClass(ClanMember.calculatePledgeClass(player));
		player.broadcastUserInfo();
	}

	/** @return the bot's character id, making the character (not spawned) when it has none yet; 0 when it cannot be made */
	private int characterOf(ColdBot bot)
	{
		if (bot.getCharId() > 0)
		{
			return (int) bot.getCharId();
		}
		final int charId = PhantomManager.getInstance().livingCharacterId(bot.getName(), bot.getClassId());
		if (charId > 0)
		{
			bot.setCharId(charId);
			_dao.update(bot);
		}
		return charId;
	}

	private void setCrest(Clan clan, String crestSet)
	{
		if (!crestSet.isEmpty())
		{
			clan.setCrestId(BotClanManager.getInstance().pledgeCrest(crestSet)); // in memory only: the id is fixed per boot, and CrestTable.load resets a stored one it cannot find
		}
	}

	/** @return every {@code data/crests/clan-*} folder that holds a pledge crest */
	private List<String> crestSets()
	{
		if (_crestSets == null)
		{
			File root = new File(".", "data/crests");
			if (!root.isDirectory())
			{
				root = new File(ServerConfig.DATAPACK_ROOT, "data/crests");
			}
			final List<String> sets = new ArrayList<>();
			final File[] folders = root.listFiles();
			if (folders != null)
			{
				for (File folder : folders)
				{
					if (folder.getName().startsWith("clan-") && new File(folder, CREST_FILE).isFile())
					{
						sets.add(folder.getName());
					}
				}
			}
			sets.sort(null);
			_crestSets = sets;
		}
		return _crestSets;
	}

	/** Sends the crest of every living clan to a player entering the world, once, before the bots are shown (the crest delivery of l2-bot-clan-crest-fix). */
	public void sendCrests(Player player)
	{
		final Set<Integer> sent = new HashSet<>();
		for (ClanRules.Entry entry : _book.entries())
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			if ((clan != null) && (clan.getCrestId() != 0) && sent.add(clan.getCrestId()))
			{
				player.sendPacket(new PledgeCrest(clan.getCrestId()));
			}
		}
	}

	/** @return by character id, the living characters' {clan id, join penalty end, create penalty end} */
	private Map<Long, long[]> characterRows()
	{
		final Map<Long, long[]> rows = new HashMap<>();
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT charId, clanid, clan_join_expiry_time, clan_create_expiry_time FROM characters WHERE account_name=?"))
		{
			ps.setString(1, ColdBotDao.LIVINGPOP_ACCOUNT);
			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					rows.put(rs.getLong(1), new long[]
					{
						rs.getLong(2),
						rs.getLong(3),
						rs.getLong(4)
					});
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the character rows for clans: " + e.getMessage(), e);
		}
		return rows;
	}

	/** @return {sex, race} of the character, or null when it cannot be read */
	private static int[] appearance(int charId)
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT sex, race FROM characters WHERE charId=?"))
		{
			ps.setInt(1, charId);
			try (ResultSet rs = ps.executeQuery())
			{
				return rs.next() ? new int[]
				{
					rs.getInt(1),
					rs.getInt(2)
				} : null;
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read character " + charId + ": " + e.getMessage(), e);
			return null;
		}
	}

	/** Writes the membership the way {@code Player.storeMe} would for a character that is not loaded (Player.java:370: clanid, power_grade). */
	private static boolean store(int charId, int clanId, int powerGrade)
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("UPDATE characters SET clanid=?, power_grade=? WHERE charId=? AND account_name=?"))
		{
			ps.setInt(1, clanId);
			ps.setInt(2, powerGrade);
			ps.setInt(3, charId);
			ps.setString(4, ColdBotDao.LIVINGPOP_ACCOUNT);
			return ps.executeUpdate() == 1;
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not store the clan of character " + charId + ": " + e.getMessage(), e);
			return false;
		}
	}
}
