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
import java.util.Comparator;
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
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.managers.BotClanManager;
import org.l2jmobius.gameserver.managers.CastleManager;
import org.l2jmobius.gameserver.managers.IdManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.clan.ClanAccess;
import org.l2jmobius.gameserver.model.clan.ClanMember;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.ClanWarehouse;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.itemcontainer.ItemContainer;
import org.l2jmobius.gameserver.model.siege.Castle;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.network.serverpackets.JoinPledge;
import org.l2jmobius.gameserver.network.serverpackets.PledgeCrest;
import org.l2jmobius.gameserver.network.serverpackets.PledgeShowInfoUpdate;
import org.l2jmobius.gameserver.network.serverpackets.PledgeShowMemberListAdd;
import org.l2jmobius.gameserver.network.serverpackets.PledgeShowMemberListAll;
import org.l2jmobius.gameserver.network.serverpackets.PledgeShowMemberListDelete;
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
	/** The clan settings (module config clans.ini, {@link #loadSettings}); the agreed MANUAL values until it is read. */
	static volatile ClanRules.Settings SETTINGS = ClanRules.DEFAULTS;

	/** @return the clan settings in use */
	public static ClanRules.Settings settings()
	{
		return SETTINGS;
	}

	/**
	 * Reads the clan settings from their own file; a missing file or key keeps the agreed default.
	 * @param path the file, relative to the game folder (modules/living-population/config/clans.ini)
	 */
	public static void loadSettings(String path)
	{
		final ClanRules.Settings d = ClanRules.DEFAULTS;
		if (!new File(path).isFile())
		{
			LOGGER.info("LivingPopulation: no " + path + ", the clan settings keep their defaults.");
			SETTINGS = d;
			GOALS = ClanGoals.DEFAULTS;
			return;
		}
		final org.l2jmobius.commons.util.ConfigReader c = new org.l2jmobius.commons.util.ConfigReader(path);
		SETTINGS = new ClanRules.Settings( //
			Math.max(0.0, c.getDouble("LeaderWeightAmbition", d.leaderAmbition())), //
			Math.max(0.0, c.getDouble("LeaderWeightSociability", d.leaderSociability())), //
			Math.max(0.0, c.getDouble("LeaderWeightPartners", d.leaderPartners())), //
			percent(c.getDouble("LookForClanBasePercent", d.lookBase())), //
			percent(c.getDouble("LookForClanSociabilityPercent", d.lookSociability())), //
			Math.max(0.0, c.getDouble("FitWeightRole", d.fitRole())), //
			Math.max(0.0, c.getDouble("FitWeightPartners", d.fitPartners())), //
			Math.max(0.0, c.getDouble("FitWeightZone", d.fitZone())), //
			Math.max(0.0, c.getDouble("FitWeightLevel", d.fitLevel())), //
			percent(c.getDouble("JoinMinFit", d.joinMinFit())), //
			percent(c.getDouble("LeavePercentPerDay", d.leavePercentPerDay())), //
			Math.max(0.0, Math.min(1.0, c.getDouble("PlayerClanLeaveFactor", d.playerClanLeaveFactor()))), //
			c.getBoolean("PlayerClanKeepWhileLeaderOnline", d.playerClanKeepWhileLeaderOnline()), //
			Math.max(0L, c.getLong("RejoinWaitHours", d.rejoinWaitMs() / 3_600_000L)) * 3_600_000L, //
			Math.max(0, c.getInt("LeavesPerPass", d.leavesPerPass())), //
			Math.max(0.0, c.getDouble("StagnantDays", d.stagnantDays())), //
			Math.max(0.0, c.getDouble("MoodWeightPartners", d.moodPartners())), //
			Math.max(0.0, c.getDouble("MoodWeightStagnant", d.moodStagnant())), //
			Math.max(0.0, c.getDouble("MoodWeightBetterClan", d.moodBetterClan())), //
			Math.max(1, c.getInt("PlayerJoinMinLevel", d.playerMinLevel())), //
			percent(c.getDouble("PlayerJoinBasePercent", d.playerBaseChance())), //
			percent(c.getDouble("PlayerJoinRoleBonusPercent", d.playerRoleBonus())), //
			percent(c.getDouble("PlayerJoinSociabilitySwingPercent", d.playerSociabilitySwing())), //
			Math.max(0L, c.getLong("PlayerJoinRetryMinutes", d.playerRetryMs() / 60_000L)) * 60_000L, //
			percent(c.getDouble("ClanInviteAcceptPercent", d.inviteAcceptPercent())), //
			Math.max(0.0, Math.min(10.0, c.getDouble("PlayerClanTithePercent", d.playerClanTithe()))), //
			percent(c.getDouble("OfficerPercent", d.officerPercent())), //
			Math.max(0.0, c.getDouble("OfficerMinDays", d.officerMinDays())), //
			Math.max(0, Math.min(100, c.getInt("OfficerMinLoyalty", d.officerMinLoyalty()))), //
			Math.max(0, c.getInt("ClanCount", d.clanCount())), //
			Math.max(1, c.getInt("BotsPerClan", d.botsPerClan())));
		final ClanGoals.Settings g = ClanGoals.DEFAULTS;
		GOALS = new ClanGoals.Settings( //
			Math.max(0, c.getInt("GoalsMin", g.goalsMin())), //
			Math.max(0, c.getInt("GoalsMax", g.goalsMax())), //
			Math.max(0L, Math.round(c.getDouble("GoalStaleDays", g.staleMs() / 86_400_000.0) * 86_400_000.0)), //
			percent(c.getDouble("GoalTreasuryPercent", g.treasuryPercent())), //
			percent(c.getDouble("RaidOutsiderPercent", g.raidOutsiderPercent())), //
			Math.max(0.0, c.getDouble("PlayerStoreMaxPercent", g.playerStorePercent())), //
			c.getBoolean("ShareGear", g.shareGear()), //
			Math.max(0L, c.getLong("CraftBuyAfterHours", g.craftBuyAfterMs() / 3_600_000L)) * 3_600_000L, //
			Math.max(0, c.getInt("HandOutsPerPass", g.handOutsPerPass())), //
			Math.max(0L, c.getLong("GoalRetryHours", g.retryMs() / 3_600_000L)) * 3_600_000L, //
			Math.max(0.0, c.getDouble("GoalBudgetRaisePercent", g.raisePercent())));
	}

	/** The goal settings (clans.ini, Phase 3); the agreed values until it is read. */
	static volatile ClanGoals.Settings GOALS = ClanGoals.DEFAULTS;

	/** @return the goal settings in use */
	public static ClanGoals.Settings goalSettings()
	{
		return GOALS;
	}

	private static double percent(double value)
	{
		return Math.max(0.0, Math.min(100.0, value));
	}

	/** The pledge crest file every crest set holds (BotClanManager.DEFAULT_PLEDGE_CREST_FILE). */
	private static final String CREST_FILE = "pledge_16x12.dds";
	/** The clan level from which the server allows a crest (RequestSetPledgeCrest). */
	private static final int CREST_LEVEL = 3;
	/** The power grade of a leader and of a new member (Player.java:6989-6999, RequestAnswerJoinPledge.java:98). */
	private static final int LEADER_GRADE = 1;
	private static final int MEMBER_GRADE = 5;
	/** The rank a living clan's leader gives its officers: the clan warehouse right (taking items; every member may look). */
	private static final int OFFICER_GRADE = 2;

	/** The running clans, for the server's hooks (clan window, clan warehouse); null while the module is off. */
	private static volatile LivingClans ACTIVE;
	/** The character ids of the living bots: the clan window shows them online, live or not (refreshed every pass). */
	private static volatile Set<Integer> BOT_CHARS = Set.of();
	/** Phase 3, refreshed every pass: the bots of each living clan, the living clan of each bot, and the materials each clan's craft still needs. */
	private static volatile Map<Integer, List<ColdBot>> MATES = Map.of();
	private static volatile Map<Long, Integer> CLAN_OF = Map.of();
	private static volatile Map<Integer, Map<Integer, Long>> WANTS = Map.of();

	private final Random _random;
	private final ColdBotDao _dao;
	private final ClanRules.Book _book = new ClanRules.Book();
	private long _nextPassAt;
	private List<String> _crestSets;
	private final ClanRules.Pending _pending = new ClanRules.Pending(); // the tithe not yet in a warehouse
	private final Map<Long, Flight> _inFlight = new ConcurrentHashMap<>(); // hot bots whose founding or join waits on the game thread
	private final ClanGoalDirector _goals;
	private volatile RaidDirector _raids; // the raid director the last pass saw, for the bosses' names in the tools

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
		_goals = new ClanGoalDirector(this, _book.ledger(), dao, random);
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
		BOT_CHARS = botChars(bots);
		ACTIVE = this;
		ClanHooks.set(HOOKS);
	}

	/** The bot life's questions to the running clans (Phase 3). */
	private static final ClanHooks.Hooks HOOKS = new ClanHooks.Hooks()
	{
		@Override
		public void clanKeeps(ColdBot bot, ColdLife.Context context, Map<Integer, Long> held, Map<Integer, Long> keep)
		{
			LivingClans.clanKeeps(bot, context, held, keep);
		}

		@Override
		public boolean giveOutgrown(ColdBot bot, int itemId, ColdLife.Context context)
		{
			return LivingClans.giveOutgrown(bot, itemId, context);
		}

		@Override
		public List<GearOrders.Order> clanmatesFirst(ColdBot crafter, List<GearOrders.Order> wishes)
		{
			return LivingClans.clanmatesFirst(crafter, wishes);
		}
	};

	/** The module stopped: the server's hooks go back to the stock rules. */
	public void stop()
	{
		if (ACTIVE == this)
		{
			ACTIVE = null;
			ClanHooks.set(null);
			BOT_CHARS = Set.of();
			MATES = Map.of();
			CLAN_OF = Map.of();
			WANTS = Map.of();
		}
	}

	private static Set<Integer> botChars(List<ColdBot> bots)
	{
		final Set<Integer> ids = new HashSet<>();
		for (ColdBot bot : bots)
		{
			if (bot.getCharId() > 0)
			{
				ids.add((int) bot.getCharId());
			}
		}
		return Set.copyOf(ids);
	}

	/**
	 * Clan window hook (PledgeShowMemberListAll, PledgeShowMemberListAdd, PledgeShowMemberListUpdate): a living bot has no game client,
	 * so the server counts it offline even while it plays live. It shows online whether it is live or simulated, since it is playing
	 * either way. Display only: who receives clan packets still follows {@link ClanMember#isOnline}.
	 * @param objectId the member's character id
	 * @param online what the server says
	 * @return whether the clan window shows it online
	 */
	public static boolean shownOnline(int objectId, boolean online)
	{
		return online || BOT_CHARS.contains(objectId);
	}

	/**
	 * Clan warehouse hook (handlers/bypass/npc/ClanWarehouse.java): every member of a living clan may look into its warehouse; taking
	 * items still needs the warehouse right, which the leader gives its officers.
	 * @param player the member
	 * @return whether the player may open the list without the right
	 */
	public static boolean membersMayView(Player player)
	{
		final LivingClans clans = ACTIVE;
		return (clans != null) && (player.getClanId() > 0) && clans.isLivingClan(player.getClanId());
	}

	/**
	 * Withdraw hook (SendWareHouseWithDrawList): in a living clan the officers the leader trusts take items with the warehouse right,
	 * even where the server lets only clan leaders withdraw (AltMembersCanWithdrawFromClanWH = False). Real players' clans keep the rule.
	 * @param player the member
	 * @return whether the player may take from its living clan's warehouse
	 */
	public static boolean officerMayWithdraw(Player player)
	{
		return membersMayView(player) && player.hasAccess(ClanAccess.ACCESS_WAREHOUSE);
	}

	/**
	 * One tick. Every tick it keeps the bots' clan ids true to the server's membership and links hot characters to their clan; every
	 * {@link #PASS_INTERVAL_MS} it appoints leaders, founds the missing clans and recruits.
	 * @param now the time
	 * @param bots the bots
	 */
	public void tick(long now, List<ColdBot> bots)
	{
		tick(now, bots, null);
	}

	/**
	 * One tick, with the world the clan goals need (Phase 3).
	 * @param now the time
	 * @param bots the bots
	 * @param host the world for the goals, or null to run no goals
	 */
	void tick(long now, List<ColdBot> bots, ClanGoalDirector.Host host)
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
			BOT_CHARS = botChars(bots);
			flush();
			handIn(bots);
			levelUp(bots, byChar);
			_raids = (host == null) ? null : host.raids();
			_goals.pass(now, bots, byChar, host);
			crests();
			officers(byChar);
			found(now, bots, rows, byChar);
			leave(bots, byChar);
			recruit(now, bots, rows, byChar);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: the clan pass failed: " + e.getMessage(), e);
		}
	}

	/** The goal pass's views of the living clans' bots (Phase 3). */
	static void setViews(Map<Integer, List<ColdBot>> mates, Map<Long, Integer> clanOf)
	{
		final Map<Integer, List<ColdBot>> copy = new HashMap<>();
		mates.forEach((clanId, members) -> copy.put(clanId, List.copyOf(members)));
		MATES = Map.copyOf(copy);
		CLAN_OF = Map.copyOf(clanOf);
	}

	/** The materials each living clan's craft still needs (Phase 3). */
	static void setWants(Map<Integer, Map<Integer, Long>> wants)
	{
		final Map<Integer, Map<Integer, Long>> copy = new HashMap<>();
		wants.forEach((clanId, needs) -> copy.put(clanId, Map.copyOf(needs)));
		WANTS = Map.copyOf(copy);
	}

	/**
	 * Keep hook (ColdLife.keep): a member of a living clan keeps, besides what it keeps for itself, the materials its clan's craft still
	 * needs and a piece of gear a clanmate would put on, so the clan pass puts them in the warehouse instead of them being sold.
	 * @param bot the bot
	 * @param context the world
	 * @param held what it holds
	 * @param keep what it keeps (added to)
	 */
	public static void clanKeeps(ColdBot bot, ColdLife.Context context, Map<Integer, Long> held, Map<Integer, Long> keep)
	{
		final Integer clanId = (ACTIVE == null) ? null : CLAN_OF.get(bot.getId());
		if (clanId == null)
		{
			return;
		}
		final Map<Integer, Long> wants = WANTS.getOrDefault(clanId, Map.of());
		final boolean share = GOALS.shareGear() && (context.gear() != null);
		for (Map.Entry<Integer, Long> entry : held.entrySet())
		{
			final long own = keep.getOrDefault(entry.getKey(), 0L);
			final long free = entry.getValue() - own;
			if (free <= 0L)
			{
				continue;
			}
			final long wanted = Math.min(free, wants.getOrDefault(entry.getKey(), 0L));
			if (wanted > 0L)
			{
				keep.put(entry.getKey(), own + wanted);
			}
			else if (share && mateWears(bot, clanId, entry.getKey(), context))
			{
				keep.put(entry.getKey(), own + 1L);
			}
		}
	}

	/** @return whether a cold clanmate of the bot would put this piece on now */
	static boolean mateWears(ColdBot bot, int clanId, int itemId, ColdLife.Context context)
	{
		final ColdLife.GearShop shop = context.gear();
		if ((shop == null) || !shop.wearable(itemId))
		{
			return false;
		}
		for (ColdBot mate : MATES.getOrDefault(clanId, List.of()))
		{
			if ((mate != bot) && !mate.isHotLock() && (ColdLife.wearGain(mate, itemId, context) > 0))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Shopping hook (ColdLife.shopGear): a member of a living clan puts a piece it just took off in the clan warehouse, instead of
	 * selling it, when a clanmate would wear it and the warehouse has room (user decision 2).
	 * @return whether the piece went to the warehouse
	 */
	public static boolean giveOutgrown(ColdBot bot, int itemId, ColdLife.Context context)
	{
		final LivingClans clans = ACTIVE;
		final Integer clanId = (clans == null) ? null : CLAN_OF.get(bot.getId());
		if ((clanId == null) || !GOALS.shareGear() || !mateWears(bot, clanId, itemId, context))
		{
			return false;
		}
		final Clan clan = ClanTable.getInstance().getClan(clanId);
		if ((clan == null) || !clan.getWarehouse().validateCapacity(1))
		{
			return false;
		}
		synchronized (clans)
		{
			final Item item = depositItem(clan, itemId, 1);
			if (item != null)
			{
				clans._book.ledger().share(clanId, item.getObjectId()); // a member's own piece: the clan may hand it out
			}
			return item != null;
		}
	}

	/**
	 * Crafting hook (ColdLife.gearTrip): a crafter in a living clan takes its clanmates' wishes before anyone else's.
	 * @param crafter the crafter
	 * @param wishes the wishes in the book's order
	 * @return the wishes, its clanmates' first, each part in the book's order
	 */
	public static List<GearOrders.Order> clanmatesFirst(ColdBot crafter, List<GearOrders.Order> wishes)
	{
		final Integer clanId = (ACTIVE == null) ? null : CLAN_OF.get(crafter.getId());
		if (clanId == null)
		{
			return wishes;
		}
		final List<GearOrders.Order> first = new ArrayList<>();
		final List<GearOrders.Order> rest = new ArrayList<>();
		for (GearOrders.Order wish : wishes)
		{
			(clanId.equals(CLAN_OF.get(wish.botId())) ? first : rest).add(wish);
		}
		first.addAll(rest);
		return first;
	}

	/** @return the living clan both bots are in, or 0 when they are not clanmates */
	public static int sharedClan(long botA, long botB)
	{
		final Integer a = (ACTIVE == null) ? null : CLAN_OF.get(botA);
		return ((a != null) && a.equals(CLAN_OF.get(botB))) ? a : 0;
	}

	/**
	 * Crafting hook (the manager's gearAccept): a clan crafter takes the materials of a clanmate's order from the clan warehouse.
	 * @param clanId the clan
	 * @param itemId the material
	 * @param count how many the craft needs
	 * @return how many it took (0 to count)
	 */
	public static long takeMaterials(int clanId, int itemId, long count)
	{
		final LivingClans clans = ACTIVE;
		final Clan clan = (clans == null) ? null : ClanTable.getInstance().getClan(clanId);
		if ((clan == null) || (count <= 0L))
		{
			return 0L;
		}
		synchronized (clans)
		{
			final Item held = clan.getWarehouse().getItemByItemId(itemId);
			final int take = (held == null) ? 0 : (int) Math.min(count, held.isStackable() ? held.getCount() : 1);
			return ((take > 0) && withdraw(clan, itemId, take)) ? take : 0L;
		}
	}

	/** Puts materials back in the clan warehouse (the order fell through). */
	public static void returnMaterials(int clanId, int itemId, long count)
	{
		final LivingClans clans = ACTIVE;
		final Clan clan = (clans == null) ? null : ClanTable.getInstance().getClan(clanId);
		if ((clan != null) && (count > 0L))
		{
			synchronized (clans)
			{
				deposit(clan, itemId, (int) Math.min(Integer.MAX_VALUE, count));
			}
		}
	}

	/** Adds a line to a living clan's log. */
	public static void logClan(int clanId, String text)
	{
		final LivingClans clans = ACTIVE;
		if ((clans != null) && clans.isLivingClan(clanId))
		{
			clans._book.ledger().log(clanId, System.currentTimeMillis(), text);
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
		final long paid = Math.min(ClanRules.tithe(income, (entry != null) ? entry.roll().tithe() : SETTINGS.playerClanTithe(), held), treasuryRoom(clanId));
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
	static int deposit(Clan clan, int itemId, int count)
	{
		final ItemTemplate template = ItemData.getInstance().getTemplate(itemId);
		if ((template != null) && !template.isStackable() && (count > 1))
		{
			// One at a time: the container makes a single piece of a non-stackable item when MultipleItemDrop is off.
			int added = 0;
			while ((added < count) && (depositItem(clan, itemId, 1) != null))
			{
				added++;
			}
			return added;
		}
		return (depositItem(clan, itemId, count) == null) ? 0 : count;
	}

	/**
	 * As {@link #deposit}.
	 * @return the warehouse item the items went to (a new one for a piece of gear), or null when the server took none
	 */
	static Item depositItem(Clan clan, int itemId, int count)
	{
		if (count <= 0)
		{
			return null;
		}
		final Item item = clan.getWarehouse().addItem(ItemProcessType.TRANSFER, itemId, count, null, null);
		if (item == null)
		{
			LOGGER.warning("LivingPopulation: the warehouse of clan " + clan.getName() + " refused " + count + " of item " + itemId + ".");
			return null;
		}
		item.updateDatabase(true);
		return item;
	}

	/**
	 * Warehouse hook (SendWareHouseWithDrawList, SendWareHouseDepositList): an item a player moves out of or into a clan warehouse is
	 * no longer the clan's to hand out automatically. A piece keeps its object id through a withdrawal and a deposit, so without this a
	 * piece an officer took out and put back before the next pass would still carry the clan's mark (FPC-376).
	 */
	public static void playerMoved(ItemContainer warehouse, int objectId)
	{
		final LivingClans clans = ACTIVE;
		if ((clans != null) && (warehouse instanceof ClanWarehouse))
		{
			clans._book.ledger().unshare(warehouse.getOwnerId(), objectId);
		}
	}

	/** @return whether the clan warehouse held this one item (a piece of gear) and gave it up (saved at once) */
	static boolean withdrawObject(Clan clan, int objectId)
	{
		final Item held = clan.getWarehouse().getItemByObjectId(objectId);
		return (held != null) && !held.isStackable() && (clan.getWarehouse().destroyItem(ItemProcessType.TRANSFER, held, 1, null, null) != null);
	}

	/** @return whether the clan warehouse held the items and gave them up (saved at once) */
	static boolean withdraw(Clan clan, int itemId, int count)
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
				bot.getClanLife().left((int) bot.getClanId(), System.currentTimeMillis()); // it stays away from that clan for the rejoin wait
				bot.setClanId(0L); // dismissed by a real clan's leader, or the clan is gone
				continue;
			}
			if (bot.getClanLife().joinedAt() == 0L)
			{
				bot.getClanLife().joined(System.currentTimeMillis()); // in a clan from before its join time was kept: it counts from now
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
		final ClanRules.Settings settings = SETTINGS;
		final int wanted = ClanRules.clanCount(bots.size(), settings.clanCount(), settings.botsPerClan()) - _book.entries().size() - foundingNow;
		if (wanted <= 0)
		{
			return; // as many clans as set, or more (a lowered count founds no new ones; the clans there stay)
		}
		for (ClanRules.Candidate chosen : ClanRules.chooseLeaders(candidates, covered, wanted, c -> ClanRules.leaderScore(eligible.get(c.id()).getTraits(), eligible.get(c.id()).getPartners().partners().size(), settings)))
		{
			found(eligible.get(chosen.id()), now);
		}
	}

	/** A living clan as the pass sees it: the clan, its leader, its rolled size and the roles and character ids of its members. */
	private record ClanView(Clan clan, ColdBot leader, ClanRules.Entry entry, List<ClanRules.ClanRole> roles, Set<Long> memberBots)
	{
		int room()
		{
			return ClanRules.room(entry.roll().size(), clan.getMaxNrOfMembers(0), clan.getSubPledgeMembersCount(0));
		}
	}

	/** @return the living clans that can take members now (a leader among the bots, no clan penalty), with their members' roles */
	private List<ClanView> views(long now, List<ColdBot> bots, Map<Long, ColdBot> byChar)
	{
		final Map<Integer, Set<Long>> membersByClan = new HashMap<>();
		for (ColdBot bot : bots)
		{
			if (bot.getClanId() != 0L)
			{
				membersByClan.computeIfAbsent((int) bot.getClanId(), k -> new HashSet<>()).add(bot.getId());
			}
		}
		final List<ClanView> views = new ArrayList<>();
		for (ClanRules.Entry entry : new ArrayList<>(_book.entries()))
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			final ColdBot leader = (clan == null) ? null : byChar.get((long) clan.getLeaderId());
			if (leader == null)
			{
				continue;
			}
			final List<ClanRules.ClanRole> roles = new ArrayList<>();
			for (ClanMember member : clan.getMembers())
			{
				final ColdBot bot = byChar.get((long) member.getObjectId());
				roles.add(ClanRules.roleOf((bot != null) ? ClassPath.gearClass(bot.getClassId(), bot.getId()) : member.getClassId()));
			}
			views.add(new ClanView(clan, leader, entry, roles, membersByClan.getOrDefault(entry.clanId(), Set.of())));
		}
		return views;
	}

	/** @return how well the bot fits the clan, 0 to 1 */
	private static double fit(ColdBot bot, ClanView view, ClanRules.Settings settings)
	{
		int runs = 0;
		for (PartyHistory.Partner partner : bot.getPartners().partners())
		{
			if (view.memberBots().contains(partner.botId()))
			{
				runs += partner.runs();
			}
		}
		final List<ClanRules.ClanRole> others = new ArrayList<>(view.roles());
		if (bot.getClanId() == view.clan().getId())
		{
			others.remove(ClanRules.roleOf(ClassPath.gearClass(bot.getClassId(), bot.getId()))); // judged as if it were not counted yet
		}
		final boolean sameZone = (bot.getZone() != null) && bot.getZone().equals(view.leader().getZone());
		return ClanRules.fit(ClanRules.roleNeed(ClanRules.roleOf(ClassPath.gearClass(bot.getClassId(), bot.getId())), others), runs, sameZone, bot.getLevel() - view.leader().getLevel(), settings);
	}

	/**
	 * Phase 2 joining: a clanless bot that wants a clan this pass (by its sociability) looks at every living clan with room and joins
	 * the one that fits it best (the role it would fill, the clanmates it partied with, the leader's zone and level), when the fit is
	 * good enough. The best matches go first; a clan it left stays out of reach for the rejoin wait.
	 */
	private void recruit(long now, List<ColdBot> bots, Map<Long, long[]> rows, Map<Long, ColdBot> byChar)
	{
		final ClanRules.Settings settings = SETTINGS;
		final List<ClanView> views = new ArrayList<>();
		for (ClanView view : views(now, bots, byChar))
		{
			if ((view.clan().getCharPenaltyExpiryTime() <= now) && (view.room() > 0))
			{
				views.add(view);
			}
		}
		if (views.isEmpty())
		{
			return;
		}
		record Match(ColdBot bot, List<ClanView> options, double fit)
		{
		}
		final List<Match> matches = new ArrayList<>();
		final long real = System.currentTimeMillis();
		for (ColdBot bot : bots)
		{
			final long[] row = rows.get(bot.getCharId());
			if (!usable(bot) || _inFlight.containsKey(bot.getId()) || (bot.getClanId() != 0L) || ((row != null) && (row[1] > now))) // no join penalty (Clan.java:2266)
			{
				continue;
			}
			if (_random.nextDouble() >= ClanRules.lookChance(bot.getTraits().sociability(), settings))
			{
				continue; // not looking this pass
			}
			// Every clan that fits it well enough, best first, so a full first choice falls through to the next one.
			final Map<ClanView, Double> fits = new HashMap<>();
			for (ClanView view : views)
			{
				if (!bot.getClanLife().staysAway(view.clan().getId(), real, settings.rejoinWaitMs()))
				{
					final double fit = fit(bot, view, settings);
					if ((fit * 100.0) >= settings.joinMinFit())
					{
						fits.put(view, fit);
					}
				}
			}
			if (!fits.isEmpty())
			{
				final List<ClanView> options = new ArrayList<>(fits.keySet());
				options.sort(Comparator.comparingDouble((ClanView v) -> -fits.get(v)).thenComparingInt(v -> v.clan().getId()));
				matches.add(new Match(bot, options, fits.get(options.get(0))));
			}
		}
		matches.sort(Comparator.comparingDouble((Match m) -> -m.fit()).thenComparingLong(m -> m.bot().getId()));
		final Map<Integer, Integer> room = new HashMap<>();
		for (ClanView view : views)
		{
			room.put(view.clan().getId(), view.room());
		}
		int joins = JOINS_PER_PASS;
		for (Match match : matches)
		{
			if (joins <= 0)
			{
				break;
			}
			for (ClanView view : match.options())
			{
				final int clanId = view.clan().getId();
				if ((room.get(clanId) > 0) && joinRecruited(match.bot(), view.clan()))
				{
					room.merge(clanId, -1, Integer::sum);
					joins--;
					break;
				}
			}
		}
	}

	/**
	 * Phase 2 leaving: every member but a leader judges its clan (few partners among its clanmates, a clan that does not grow toward its
	 * ambition, a clan elsewhere that suits it much better) and may leave by the daily chance its unhappiness and loyalty give, through the
	 * server's own withdraw with its join penalty. A bot in a real player's clan leaves at a share of that chance, and not while the
	 * clan's leader is online. At most {@code LeavesPerPass} leave in a pass.
	 */
	private void leave(List<ColdBot> bots, Map<Long, ColdBot> byChar)
	{
		final ClanRules.Settings settings = SETTINGS;
		final long now = System.currentTimeMillis();
		final List<ClanView> views = views(now, bots, byChar);
		final Map<Integer, ClanView> byClan = new HashMap<>();
		for (ClanView view : views)
		{
			byClan.put(view.clan().getId(), view);
		}
		int leaves = settings.leavesPerPass();
		final List<ColdBot> shuffled = new ArrayList<>(bots);
		java.util.Collections.shuffle(shuffled, _random);
		for (ColdBot bot : shuffled)
		{
			final Clan clan = (bot.getClanId() == 0L) ? null : ClanTable.getInstance().getClan((int) bot.getClanId());
			if ((clan == null) || (clan.getLeaderId() == bot.getCharId()) || !usable(bot) || _inFlight.containsKey(bot.getId()))
			{
				continue;
			}
			final ClanView own = byClan.get(clan.getId());
			final boolean playerClan = !isLivingClan(clan.getId());
			// The share of its clanmates (bots) it partied with.
			int mates = 0;
			int partied = 0;
			for (ClanMember member : clan.getMembers())
			{
				final ColdBot mate = byChar.get((long) member.getObjectId());
				if ((mate != null) && (mate != bot))
				{
					mates++;
					if (bot.getPartners().runsWith(mate.getId()) > 0)
					{
						partied++;
					}
				}
			}
			final double share = (mates == 0) ? 1.0 : (partied / (double) mates);
			final ClanRules.Entry entry = _book.get(clan.getId());
			final boolean belowAmbition = (entry != null) && (clan.getLevel() < entry.roll().ambition());
			final double days = (bot.getClanLife().joinedAt() == 0L) ? 0.0 : ((now - bot.getClanLife().joinedAt()) / 86_400_000.0);
			double betterBy = 0.0;
			if (!playerClan && !views.isEmpty()) // a bot in a real player's clan is not lured away to a living clan
			{
				final double current = (own == null) ? 0.0 : fit(bot, own, settings);
				for (ClanView view : views)
				{
					if ((view.clan() != clan) && (view.room() > 0) && !bot.getClanLife().staysAway(view.clan().getId(), now, settings.rejoinWaitMs()))
					{
						betterBy = Math.max(betterBy, fit(bot, view, settings) - current);
					}
				}
			}
			final ClanRules.Mood mood = ClanRules.mood(share, belowAmbition, days, bot.getTraits().ambition(), betterBy, settings);
			bot.getClanLife().mood(mood.unhappiness(), mood.why());
			if (leaves <= 0)
			{
				continue; // still judged, so the tools show every member's mood
			}
			if (playerClan && settings.playerClanKeepWhileLeaderOnline() && (clan.getLeader() != null) && clan.getLeader().isOnline())
			{
				continue;
			}
			if (_random.nextDouble() < ClanRules.leaveChance(mood.unhappiness(), bot.getTraits().loyalty(), playerClan, PASS_INTERVAL_MS, settings))
			{
				if (withdraw(bot, clan, mood.why()))
				{
					leaves--;
				}
			}
		}
	}

	/** @return whether the clan is one the director made (in the book), not a real player's */
	public boolean isLivingClan(int clanId)
	{
		return _book.get(clanId) != null;
	}

	/**
	 * The bot leaves its clan the way a player withdraws (RequestWithdrawalPledge): the server's removal with the join penalty
	 * ({@code DaysBeforeJoinAClan}), the clan told. A hot one does it on the game thread, and not in combat (the server's rule).
	 * @return whether it left, or will on the game thread
	 */
	private boolean withdraw(ColdBot bot, Clan clan, String why)
	{
		final Player player = live(bot);
		if (player == null)
		{
			leaveNow(bot, clan, null, why);
			return true;
		}
		if (player.isInCombat() || (_inFlight.putIfAbsent(bot.getId(), JOINING) != null))
		{
			return false;
		}
		ThreadPool.execute(() ->
		{
			try
			{
				synchronized (bot)
				{
					synchronized (this)
					{
						if (stillLive(bot, player) && (bot.getClanId() == clan.getId()) && clan.isMember((int) bot.getCharId()) && !player.isInCombat())
						{
							leaveNow(bot, clan, player, why);
						}
					}
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: the hot leave of bot " + bot.getId() + " failed: " + e.getMessage(), e);
			}
			finally
			{
				_inFlight.remove(bot.getId());
			}
		});
		return true;
	}

	private void leaveNow(ColdBot bot, Clan clan, Player player, String why)
	{
		final long now = System.currentTimeMillis();
		clan.removeClanMember((int) bot.getCharId(), now + java.util.concurrent.TimeUnit.DAYS.toMillis(PlayerConfig.ALT_CLAN_JOIN_DAYS)); // also writes the character row
		final SystemMessage left = new SystemMessage(SystemMessageId.S1_HAS_WITHDRAWN_FROM_THE_CLAN);
		left.addString(bot.getName());
		clan.broadcastToOnlineMembers(left);
		clan.broadcastToOnlineMembers(new PledgeShowMemberListDelete(bot.getName()));
		if (player != null)
		{
			player.sendPacket(SystemMessageId.YOU_HAVE_WITHDRAWN_FROM_THE_CLAN);
			player.broadcastUserInfo();
		}
		bot.setClanId(0L);
		bot.getClanLife().left(clan.getId(), now);
		bot.getDecisions().add(now, null, "Left the clan " + clan.getName() + ((why == null) ? "" : (" (" + why + ")")));
		if (!bot.isHotLock())
		{
			_dao.update(bot);
		}
		LOGGER.fine("LivingPopulation: " + bot.getName() + " left the clan " + clan.getName() + ".");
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

	/** Players whose request to join a living clan waits for the leader's answer. */
	private final Set<Integer> _asking = ConcurrentHashMap.newKeySet();

	/**
	 * @param clan a clan
	 * @return the members its main pledge takes, for bots and players alike: the server's cap at its level, and for a living clan no more
	 *         than its rolled size
	 */
	private int memberCap(Clan clan)
	{
		final ClanRules.Entry entry = _book.get(clan.getId());
		return (entry == null) ? clan.getMaxNrOfMembers(0) : Math.min(entry.roll().size(), clan.getMaxNrOfMembers(0));
	}

	/** @return the names of the living clans that have room now, at most {@code max} of them */
	public List<String> openClans(int max)
	{
		final List<String> names = new ArrayList<>();
		for (ClanRules.Entry entry : _book.entries())
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			if ((clan != null) && (clan.getSubPledgeMembersCount(0) < memberCap(clan)) && (names.size() < max))
			{
				names.add(clan.getName() + " (level " + clan.getLevel() + ", " + clan.getSubPledgeMembersCount(0) + "/" + memberCap(clan) + ")");
			}
		}
		return names;
	}

	/**
	 * A real player asks to join a living clan (Phase 2): {@code .clanjoin <clan>} or a whisper to one of its members. The leader, hot
	 * or cold, answers in a whisper after a moment: no when a rule stands in the way (a clan already, a join penalty, the clan full or
	 * under a penalty, too low a level), else yes by a chance that grows when the player fills a role the clan lacks and moves with the
	 * leader's sociability. A yes joins the player through the server's own join steps (RequestAnswerJoinPledge); a no by the roll makes
	 * the player wait before asking that clan again (saved in the book). A real player is never tithed (user decision, 2026-10-28).
	 * @param player the player
	 * @param clan a living clan
	 * @param leader its leader bot
	 */
	public void requestJoin(Player player, Clan clan, ColdBot leader)
	{
		final ClanRules.Settings settings = SETTINGS;
		final long now = System.currentTimeMillis();
		if (!_asking.add(player.getObjectId()))
		{
			return; // an answer is already on its way
		}
		final long waitUntil = _book.refusedUntil(player.getObjectId(), clan.getId(), now);
		final String rule = (waitUntil > 0L) ? ("I already gave you my answer. Ask again in " + Math.max(1L, (waitUntil - now + 59_999L) / 60_000L) + " minute(s).") : ClanRules.playerRefusal(player.getLevel(), player.getClanId(), player.getClanJoinExpiryTime(), clan.getSubPledgeMembersCount(0), memberCap(clan), clan.getCharPenaltyExpiryTime(), now, settings);
		boolean yes = false;
		if (rule == null)
		{
			final List<ClanRules.ClanRole> roles = new ArrayList<>();
			for (ClanMember member : clan.getMembers())
			{
				roles.add(ClanRules.roleOf(member.getClassId()));
			}
			final boolean fills = ClanRules.roleNeed(ClanRules.roleOf(player.getPlayerClass().getId()), roles) >= 1.0;
			yes = _random.nextDouble() < ClanRules.playerJoinChance(fills, leader.getTraits().sociability(), settings);
		}
		final boolean accepted = yes;
		ThreadPool.schedule(() ->
		{
			try
			{
				answerPlayer(player, clan, leader, rule, accepted);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: the answer to " + player.getName() + " for clan " + clan.getName() + " failed: " + e.getMessage(), e);
			}
			finally
			{
				_asking.remove(player.getObjectId());
			}
		}, 2_000L + _random.nextInt(4_000));
	}

	private synchronized void answerPlayer(Player player, Clan clan, ColdBot leader, String rule, boolean yes)
	{
		if (!player.isOnline() || (ClanTable.getInstance().getClan(clan.getId()) != clan))
		{
			return;
		}
		final ClanRules.Settings settings = SETTINGS;
		final long now = System.currentTimeMillis();
		if (rule != null)
		{
			whisper(player, leader, rule);
			LOGGER.info("LivingPopulation: " + leader.getName() + " (" + clan.getName() + ") turned down " + player.getName() + ": " + rule);
			return;
		}
		if (!yes)
		{
			_book.refuse(player.getObjectId(), clan.getId(), now + settings.playerRetryMs());
			whisper(player, leader, "Sorry, we're not taking anyone right now. Maybe later.");
			leader.getDecisions().add(now, null, "Turned down " + player.getName() + " for the clan " + clan.getName());
			LOGGER.info("LivingPopulation: " + leader.getName() + " (" + clan.getName() + ") turned down " + player.getName() + " by the roll.");
			return;
		}
		// The rules again at the moment of joining, as RequestAnswerJoinPledge checks them again. Clan.checkClanJoinCondition cannot be called:
		// it needs the inviter's live character with the invite right, and a cold leader has none. playerRefusal holds every check it makes
		// for the main pledge (the clan's penalty, a clan already, the join penalty, the member cap; its academy rule does not apply), so keep
		// the two in step on a Mobius update that changes that method or RequestAnswerJoinPledge.
		// The check and the roster add hold the clan's lock, as the bot joins do (join), so two admissions never share the last place.
		// shortcut: the stock invite answer (RequestAnswerJoinPledge) takes no lock, so it can still race one of these by one member, as
		// two stock answers can race each other; closing that needs the same lock in the stock packet (a Mobius core change).
		synchronized (clan)
		{
			final String again = ClanRules.playerRefusal(player.getLevel(), player.getClanId(), player.getClanJoinExpiryTime(), clan.getSubPledgeMembersCount(0), memberCap(clan), clan.getCharPenaltyExpiryTime(), now, settings);
			if (again != null)
			{
				whisper(player, leader, again);
				return;
			}
			// The server's join steps for an accepted invite (RequestAnswerJoinPledge.java), with the bot leader as the inviter.
			player.sendPacket(new JoinPledge(clan.getId()));
			player.setPledgeType(0);
			player.setPowerGrade(MEMBER_GRADE);
			clan.addClanMember(player);
		}
		player.setClanPrivileges(clan.getRankPrivs(player.getPowerGrade()));
		player.sendPacket(SystemMessageId.ENTERED_THE_CLAN);
		final SystemMessage joined = new SystemMessage(SystemMessageId.S1_HAS_JOINED_THE_CLAN);
		joined.addString(player.getName());
		clan.broadcastToOnlineMembers(joined);
		if (clan.getCastleId() > 0)
		{
			final Castle castle = CastleManager.getInstance().getCastleByOwner(clan);
			if (castle != null)
			{
				castle.giveResidentialSkills(player);
			}
		}
		player.sendSkillList();
		clan.broadcastToOtherOnlineMembers(new PledgeShowMemberListAdd(player), player);
		clan.broadcastToOnlineMembers(new PledgeShowInfoUpdate(clan));
		player.sendPacket(new PledgeShowMemberListAll(clan, player));
		player.setClanJoinExpiryTime(0);
		player.broadcastUserInfo();
		player.storeMe(); // the membership is in the character row at once, so a restart keeps it
		_book.memberSince(player.getObjectId(), clan.getId(), now); // its time in the clan counts toward officer from now
		whisper(player, leader, "Welcome to " + clan.getName() + "!");
		leader.getDecisions().add(now, null, "Took " + player.getName() + " into the clan " + clan.getName());
		LOGGER.info("LivingPopulation: " + player.getName() + " joined the living clan " + clan.getName() + ".");
	}

	/**
	 * The leader of every living clan makes its trusted members officers: the warehouse right to take items. A member is trusted after
	 * {@code OfficerMinDays} in the clan, a bot also needs {@code OfficerMinLoyalty}; the longest serving go first, up to
	 * {@code OfficerPercent} of the members. Officers stay officers while they stay. The rank is the server's own (power grade in the
	 * character row, the rank's rights in clan_privs), so it survives a restart.
	 * @param byChar the bots by character id
	 */
	private synchronized void officers(Map<Long, ColdBot> byChar)
	{
		final ClanRules.Settings settings = SETTINGS;
		final long now = System.currentTimeMillis();
		final Set<Long> players = new HashSet<>();
		for (ClanRules.Entry entry : _book.entries())
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			if (clan == null)
			{
				continue;
			}
			officerRank(clan);
			int members = 0;
			int officers = 0;
			final List<ClanMember> ready = new ArrayList<>();
			final Map<Integer, Long> since = new HashMap<>();
			for (ClanMember member : clan.getMembers())
			{
				if ((member.getObjectId() == clan.getLeaderId()) || (member.getPledgeType() != 0)) // the leader, and the academy and sub-units
				{
					continue;
				}
				members++;
				final ColdBot bot = byChar.get((long) member.getObjectId());
				final long joined;
				if (bot == null)
				{
					players.add(ClanRules.Book.memberKey(member.getObjectId(), clan.getId()));
					joined = _book.memberSince(member.getObjectId(), clan.getId(), now);
				}
				else
				{
					joined = bot.getClanLife().joinedAt();
				}
				if (member.getPowerGrade() == OFFICER_GRADE)
				{
					officers++;
				}
				else if ((joined > 0L) && ClanRules.officerReady((now - joined) / 86_400_000.0, (bot == null) ? -1 : bot.getTraits().loyalty(), settings))
				{
					ready.add(member);
					since.put(member.getObjectId(), joined);
				}
			}
			ready.sort(Comparator.comparingLong(m -> since.get(m.getObjectId())));
			final int slots = ClanRules.officerSlots(members, settings.officerPercent()) - officers;
			for (int i = 0; (i < slots) && (i < ready.size()); i++)
			{
				final ClanMember member = ready.get(i);
				final ColdBot bot = byChar.get((long) member.getObjectId());
				setGrade(clan, member, OFFICER_GRADE);
				if (bot != null)
				{
					bot.getDecisions().add(now, null, "Made an officer of the clan " + clan.getName());
				}
				else
				{
					tellOfficer(clan, member, byChar);
				}
				LOGGER.info("LivingPopulation: " + member.getName() + " is now an officer of the living clan " + clan.getName() + ".");
			}
		}
		_book.keepMembers(players);
	}

	/** The officer rank's rights in a living clan: the warehouse right. Written once (clan_privs), never on a real player's clan. */
	private static void officerRank(Clan clan)
	{
		final int mask = ClanAccess.ACCESS_WAREHOUSE.getMask();
		if (clan.getRankPrivs(OFFICER_GRADE).getMask() != mask)
		{
			clan.setRankPrivs(OFFICER_GRADE, mask);
		}
	}

	/** Changes a member's rank the way the leader does in the clan window (RequestPledgeSetMemberPowerGrade). */
	private static void setGrade(Clan clan, ClanMember member, int grade)
	{
		member.setPowerGrade(grade);
		final Player player = member.getPlayer();
		if (player != null)
		{
			player.setClanPrivileges(clan.getRankPrivs(grade));
			player.storeMe(); // an online member's grade is saved with its character row
			player.updateUserInfo();
		}
		clan.broadcastClanStatus();
	}

	private void tellOfficer(Clan clan, ClanMember member, Map<Long, ColdBot> byChar)
	{
		final Player player = member.getPlayer();
		final ColdBot leader = byChar.get((long) clan.getLeaderId());
		if ((player != null) && player.isOnline() && (leader != null))
		{
			whisper(player, leader, "You've stood by " + clan.getName() + ". You're an officer now: you can take from the clan warehouse.");
		}
	}

	/**
	 * GM test tool ({@code .livingpop officer|member <name>}): makes a member of a living clan an officer, or a plain member again, now.
	 * @param name the character's name
	 * @param officer true for officer, false for member
	 * @return what happened
	 */
	public synchronized String setOfficer(String name, boolean officer)
	{
		for (ClanRules.Entry entry : _book.entries())
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			final ClanMember member = (clan == null) ? null : clan.getClanMember(name);
			if (member == null)
			{
				continue;
			}
			if (member.getObjectId() == clan.getLeaderId())
			{
				return name + " leads " + clan.getName() + ".";
			}
			officerRank(clan);
			setGrade(clan, member, officer ? OFFICER_GRADE : MEMBER_GRADE);
			return member.getName() + " is now " + (officer ? "an officer" : "a member") + " of " + clan.getName() + ".";
		}
		return "No member of a living clan is called " + name + ".";
	}

	/**
	 * GM test tool ({@code .livingpop clan <name>}): a living clan at a glance, with the treasury a member cannot see.
	 * @param name the clan's name
	 * @return the lines to show
	 */
	public List<String> clanLines(String name)
	{
		final Clan clan = ClanTable.getInstance().getClanByName(name);
		final List<String> lines = new ArrayList<>();
		if ((clan == null) || !isLivingClan(clan.getId()))
		{
			lines.add("No living clan is called " + name + ".");
			return lines;
		}
		final List<String> officers = new ArrayList<>();
		for (ClanMember member : clan.getMembers())
		{
			if ((member.getObjectId() != clan.getLeaderId()) && (member.getPowerGrade() == OFFICER_GRADE))
			{
				officers.add(member.getName());
			}
		}
		lines.add(clan.getName() + ": level " + clan.getLevel() + ", led by " + clan.getLeaderName() + ", " + clan.getMembersCount() + " / " + memberCap(clan) + " members.");
		lines.add("Treasury: " + String.format("%,d", clan.getWarehouse().getAdena()) + " adena in the warehouse, " + String.format("%,d", _pending.waiting(clan.getId())) + " waiting to be paid in.");
		lines.add("Officers: " + (officers.isEmpty() ? "none yet" : String.join(", ", officers)) + ".");
		final List<ColdBot> members = MATES.getOrDefault(clan.getId(), List.of());
		final List<ClanGoals.Goal> goals = _book.ledger().goals(clan.getId());
		lines.add("Goals: " + (goals.isEmpty() ? "none yet" : ""));
		for (ClanGoals.Goal goal : goals)
		{
			lines.add("- " + ClanGoalDirector.describe(goal, members, _raids) + ((goal.kind() == ClanGoals.Kind.CRAFT) ? (" (materials " + goal.progress() + " / " + goal.need() + ")") : ""));
		}
		final List<ClanGoals.LogLine> log = _book.ledger().log(clan.getId());
		for (int i = Math.max(0, log.size() - 5); i < log.size(); i++)
		{
			lines.add("Log: " + log.get(i).text());
		}
		return lines;
	}

	/**
	 * The clans for the l2admin monitor (the snapshot's {@code clans} array): every living clan, and every real player's clan that holds a
	 * living bot, with its rolls, treasury and members. Snapshot thread; it only reads.
	 * @param bots the bots
	 * @return a JSON array
	 */
	public String statusJson(List<ColdBot> bots)
	{
		final Map<Long, ColdBot> byChar = new HashMap<>();
		final Set<Integer> clanIds = new java.util.LinkedHashSet<>();
		for (ClanRules.Entry entry : _book.entries())
		{
			clanIds.add(entry.clanId());
		}
		for (ColdBot bot : bots)
		{
			if (bot.getCharId() > 0)
			{
				byChar.put(bot.getCharId(), bot);
			}
			if (bot.getClanId() > 0)
			{
				clanIds.add((int) bot.getClanId());
			}
		}
		final StringBuilder sb = new StringBuilder(4096);
		sb.append('[');
		boolean firstClan = true;
		for (int clanId : clanIds)
		{
			final Clan clan = ClanTable.getInstance().getClan(clanId);
			if (clan == null)
			{
				continue;
			}
			final ClanRules.Entry entry = _book.get(clanId);
			if (!firstClan)
			{
				sb.append(',');
			}
			firstClan = false;
			sb.append("{\"id\":").append(clanId);
			sb.append(",\"name\":").append(ColdBotStatus.quote(clan.getName()));
			sb.append(",\"living\":").append(entry != null);
			sb.append(",\"level\":").append(clan.getLevel());
			sb.append(",\"reputation\":").append(clan.getReputationScore());
			sb.append(",\"leader\":").append(ColdBotStatus.quote(clan.getLeaderName()));
			final ColdBot leaderBot = byChar.get((long) clan.getLeaderId());
			sb.append(",\"leaderBot\":").append((leaderBot == null) ? 0L : leaderBot.getId());
			sb.append(",\"cap\":").append((entry == null) ? clan.getMaxNrOfMembers(0) : memberCap(clan));
			sb.append(",\"treasury\":").append(clan.getWarehouse().getAdena());
			sb.append(",\"waiting\":").append(_pending.waiting(clanId));
			if (entry != null)
			{
				sb.append(",\"size\":").append(entry.roll().size());
				sb.append(",\"ambition\":").append(entry.roll().ambition());
				sb.append(",\"tithe\":").append(entry.roll().tithe());
				sb.append(",\"stance\":").append(ColdBotStatus.quote(entry.roll().stance().name().toLowerCase()));
				sb.append(",\"crest\":").append(ColdBotStatus.quote(entry.crest()));
			}
			if (clan.getAllyId() > 0)
			{
				sb.append(",\"ally\":").append(ColdBotStatus.quote(clan.getAllyName()));
			}
			if (entry != null)
			{
				final List<ColdBot> mates = MATES.getOrDefault(clanId, List.of());
				sb.append(",\"goals\":[");
				boolean firstGoal = true;
				for (ClanGoals.Goal goal : _book.ledger().goals(clanId))
				{
					sb.append(firstGoal ? "" : ",").append("{\"kind\":").append(ColdBotStatus.quote(goal.kind().name().toLowerCase()));
					sb.append(",\"text\":").append(ColdBotStatus.quote(ClanGoalDirector.describe(goal, mates, _raids)));
					sb.append(",\"forBot\":").append(goal.forBot()).append(",\"setAt\":").append(goal.setAt());
					sb.append(",\"progress\":").append(goal.progress()).append(",\"need\":").append(goal.need()).append(",\"budget\":").append(goal.allowance()).append(",\"spent\":").append(goal.spent()).append('}');
					firstGoal = false;
				}
				sb.append("],\"log\":[");
				boolean firstLine = true;
				for (ClanGoals.LogLine line : _book.ledger().log(clanId))
				{
					sb.append(firstLine ? "" : ",").append("{\"at\":").append(line.at()).append(",\"text\":").append(ColdBotStatus.quote(line.text())).append('}');
					firstLine = false;
				}
				sb.append(']');
			}
			sb.append(",\"members\":[");
			boolean firstMember = true;
			for (ClanMember member : clan.getMembers())
			{
				if (!firstMember)
				{
					sb.append(',');
				}
				firstMember = false;
				final ColdBot bot = byChar.get((long) member.getObjectId());
				final String role = (member.getObjectId() == clan.getLeaderId()) ? "leader" : (member.getPledgeType() != 0) ? "academy" : ((entry != null) && (member.getPowerGrade() == OFFICER_GRADE)) ? "officer" : "member";
				sb.append("{\"name\":").append(ColdBotStatus.quote(member.getName()));
				sb.append(",\"bot\":").append((bot == null) ? 0L : bot.getId());
				sb.append(",\"level\":").append(member.getLevel());
				sb.append(",\"classId\":").append(member.getClassId());
				sb.append(",\"role\":").append(ColdBotStatus.quote(role));
				sb.append(",\"grade\":").append(member.getPowerGrade());
				sb.append(",\"online\":").append(shownOnline(member.getObjectId(), member.isOnline()));
				sb.append(",\"live\":").append(member.isOnline() || ((bot != null) && bot.isHotLock()));
				if (bot != null)
				{
					final ClanLife life = bot.getClanLife();
					if (life.joinedAt() > 0L)
					{
						sb.append(",\"joined\":").append(life.joinedAt());
					}
					if (life.mood() >= 0)
					{
						sb.append(",\"mood\":").append(life.mood());
					}
					if (life.why() != null)
					{
						sb.append(",\"moodWhy\":").append(ColdBotStatus.quote(life.why()));
					}
				}
				sb.append('}');
			}
			sb.append("]}");
		}
		sb.append(']');
		return sb.toString();
	}

	/** The bot whispers to a player, as its chat does (it works whether the bot is hot or cold). */
	private static void whisper(Player player, ColdBot bot, String text)
	{
		player.sendPacket(new CreatureSay(null, ChatType.WHISPER, bot.getName(), text));
	}

	/** Records a founded clan: the bot's clan, the book entry with its rolls and crest, and the decision. */
	private void recordFounding(ColdBot leader, Clan clan, String crest, long now)
	{
		leader.setClanId(clan.getId());
		leader.getClanLife().joined(System.currentTimeMillis());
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
		final int charId = characterOf(bot);
		final int[] look = (charId == 0) ? null : appearance(charId);
		if (look == null)
		{
			return false;
		}
		synchronized (clan) // the cap check and the roster add together, against a player's admission (answerPlayer) taking the last place
		{
			if ((clan.getSubPledgeMembersCount(0) >= memberCap(clan)) || !store(charId, clan.getId(), MEMBER_GRADE))
			{
				return false;
			}
			clan.addBotMember(new ClanMember(clan, bot.getName(), bot.getLevel(), bot.getClassId(), charId, look[0] != 0, look[1])); // the public way to put an offline member in the roster
		}
		bot.setClanId(clan.getId());
		bot.getClanLife().joined(System.currentTimeMillis());
		bot.getDecisions().add(System.currentTimeMillis(), null, "Joined the clan " + clan.getName());
		if (!bot.isHotLock())
		{
			_dao.update(bot);
		}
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
		if (clan.getLevel() < CREST_LEVEL)
		{
			clan.setCrestId(0); // the server's rule (RequestSetPledgeCrest): no crest below level 3; the set stays reserved in the book
		}
		else if (!crestSet.isEmpty())
		{
			clan.setCrestId(BotClanManager.getInstance().pledgeCrest(crestSet)); // in memory only: the id is fixed per boot, and CrestTable.load resets a stored one it cannot find
		}
	}

	/**
	 * Puts up the crest of every living clan that reached level 3, however it got there (its leader, a GM), and takes it down from one
	 * below level 3. Players see the change at once: the crest is sent to everyone online and the members online show it.
	 */
	private void crests()
	{
		for (ClanRules.Entry entry : _book.entries())
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			if ((clan == null) || ((clan.getCrestId() != 0) == (clan.getLevel() >= CREST_LEVEL)))
			{
				continue;
			}
			setCrest(clan, entry.crest());
			final int crestId = clan.getCrestId();
			ThreadPool.execute(() ->
			{
				if (crestId != 0)
				{
					final PledgeCrest crest = new PledgeCrest(crestId);
					for (Player player : World.getInstance().getPlayers())
					{
						player.sendPacket(crest);
					}
				}
				for (ClanMember member : clan.getMembers())
				{
					final Player player = member.getPlayer(); // live bots too, which the server's online list leaves out (no client)
					if ((player != null) && (World.getInstance().getPlayer(player.getObjectId()) == player))
					{
						player.broadcastUserInfo();
					}
				}
			});
			if (crestId != 0)
			{
				LOGGER.info("LivingPopulation: clan " + clan.getName() + " reached level " + CREST_LEVEL + " and raised its crest.");
			}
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
