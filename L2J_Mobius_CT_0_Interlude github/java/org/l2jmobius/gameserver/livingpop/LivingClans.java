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
import java.util.LinkedHashMap;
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
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.data.xml.SkillTreeData;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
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
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.holders.SkillLearn;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.commons.util.StringUtil;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.ClanWarehouse;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.itemcontainer.ItemContainer;
import org.l2jmobius.gameserver.model.sevensigns.SevenSigns;
import org.l2jmobius.gameserver.model.siege.Castle;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.network.serverpackets.JoinPledge;
import org.l2jmobius.gameserver.network.serverpackets.PledgeCrest;
import org.l2jmobius.gameserver.network.serverpackets.PledgeSkillList;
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
 * <p>Levels 3 to 5 need Blood Mark, Alliance Manifesto and Seal of Aspiration. The Blood Mark drops from Blood Queen and members hand it to the
 * clan warehouse ({@link #handIn}, {@link #collect}); the other two are the clan quests Q501 and Q503, which the leader runs with its members
 * ({@link #questTick}, {@link ClanQuests}) and whose reward goes to the warehouse. Levels 6 to 8 take clan reputation and members, as the server's
 * {@code Clan.levelUpClan} does ({@link ClanRules#reputationCost}). The reputation comes from the server's own calls on the living clans: a siege's end
 * (Castle.updateClansReputation, Siege.java:319, through LivingSieges' real sieges) and the weekly raid ranking (RaidBossPointsManager.java:173, the raid points
 * a won raid gives its members). The server does not save a reputation change by itself (Clan.setReputationScore), so every pass saves the living clans whose
 * reputation moved ({@link #saveReputation}).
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
	/**
	 * The side quest gates a bot's clan answers (ColdLife.setQuestGates): {@code clan_level>=N} and {@code clan_leader}. A live
	 * bot's clan is read the same way (the clan is the server's). Any other gate is not met here.
	 * @param bot the bot
	 * @param gate the gate
	 * @return whether it meets it
	 */
	public static boolean questGate(ColdBot bot, String gate)
	{
		final Clan clan = (bot.getClanId() == 0L) ? null : ClanTable.getInstance().getClan((int) bot.getClanId());
		if (clan == null)
		{
			return false;
		}
		if (gate.equals("clan_leader"))
		{
			return clan.getLeaderId() == (int) bot.getCharId();
		}
		if (gate.startsWith("clan_level>="))
		{
			try
			{
				return clan.getLevel() >= Integer.parseInt(gate.substring(12));
			}
			catch (NumberFormatException e)
			{
				return false;
			}
		}
		return false;
	}

	/**
	 * A clan quest's reputation (Q508 to Q510, as the script's addReputationScore gives it) for the bot's clan.
	 * @param bot the bot that finished it
	 * @param points the reputation
	 */
	public static void addQuestReputation(ColdBot bot, int points)
	{
		final Clan clan = (bot.getClanId() == 0L) ? null : ClanTable.getInstance().getClan((int) bot.getClanId());
		if ((clan != null) && (points > 0))
		{
			clan.addReputationScore(points);
		}
	}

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
			ClanGrudges.setSettings(null);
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
		ClanGrudges.setSettings(grudgeSettings(c));
	}

	/** The temperaments, grudges, wars, alliances and credibility rules (clans.ini, Phase 6). */
	private static ClanGrudges.Settings grudgeSettings(org.l2jmobius.commons.util.ConfigReader c)
	{
		final ClanGrudges.Settings d = ClanGrudges.DEFAULTS;
		return new ClanGrudges.Settings( //
			temper(c, "Peaceful", d.peaceful()), //
			temper(c, "Aggressive", d.aggressive()), //
			temper(c, "Bloodthirsty", d.bloodthirsty()), //
			c.getBoolean("ClanWars", d.wars()), //
			c.getBoolean("ClanWarOnPlayerClans", d.warOnPlayerClans()), //
			Math.max(0.0, c.getDouble("ClanWarMinDays", d.warMinDays())), //
			Math.max(0.0, c.getDouble("ClanPeaceDays", d.peaceDays())), //
			percent(c.getDouble("ClanSkirmishPercent", d.skirmishPercent())), //
			c.getBoolean("ClanAlliances", d.alliances()), //
			Math.max(-100, Math.min(0, c.getInt("ClanAllyAt", d.allyAt()))), //
			Math.max(0, c.getInt("ClanHurterRefuseAt", d.hurterRefuseAt())), //
			Math.max(0.0, c.getDouble("ClanDeedDays", d.deedDays())), //
			Math.max(0.0, c.getDouble("ClanLieDays", d.lieDays())), //
			Math.max(1, c.getInt("ClanLiarAt", d.liarAt())));
	}

	private static ClanGrudges.Temper temper(org.l2jmobius.commons.util.ConfigReader c, String name, ClanGrudges.Temper d)
	{
		return new ClanGrudges.Temper( //
			Math.max(0, c.getInt(name + "HitPercent", d.hitPercent())), //
			Math.max(0.0, c.getDouble(name + "FadePerDay", d.fadePerDay())), //
			Math.max(0, Math.min(100, c.getInt(name + "WarAt", d.warAt()))), //
			Math.max(0, Math.min(101, c.getInt(name + "PeaceBelow", d.peaceBelow()))), //
			Math.max(0, c.getInt(name + "MaxWars", d.maxWars())), //
			percent(c.getDouble(name + "RivalPercentPerDay", d.rivalPercentPerDay())), //
			c.getBoolean(name + "TakesStrongHurter", d.takesStrongHurter()));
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
	/** The character ids of the living bots logged off for their off-hours (FPC-389): the clan window shows them offline (refreshed every tick). */
	private static volatile Set<Integer> OFF_CHARS = Set.of();
	/** Phase 3, refreshed every pass: the bots of each living clan, the living clan of each bot, and the materials each clan's craft still needs. */
	private static volatile Map<Integer, List<ColdBot>> MATES = Map.of();
	private static volatile Map<Long, Integer> CLAN_OF = Map.of();
	private static volatile Map<Integer, Map<Integer, Long>> WANTS = Map.of();
	/** The SP each living clan leader keeps from its trainer for its clan's next level (FPC-439), by bot id (refreshed every pass). */
	private static volatile Map<Long, Long> LEADER_SP = Map.of();

	private final Random _random;
	private final ColdBotDao _dao;
	private final ClanRules.Book _book = new ClanRules.Book();
	private long _nextPassAt;
	private final Map<Integer, QuestRun> _runs = new HashMap<>(); // clan -> its clan quest under way (resolver thread only)
	private final Map<Integer, Long> _questRetryAt = new HashMap<>(); // clan -> no new clan quest before (after a failed run)
	private final Map<Long, Integer> _academyOf = new HashMap<>(); // bot id -> the clan whose academy it was in at the last pass (so a graduate, cold or hot, is found)

	/** module.ini ClanSkills: off, no clan learns a pledge skill. */
	private static volatile boolean _clanSkills = true;
	/** module.ini AcademyGraduates: off, a graduate is not taken into its academy's main pledge (the recruiting pass sees it like any free bot). */
	private static volatile boolean _graduatesJoin = true;

	/**
	 * @param skills module.ini ClanSkills: whether a clan learns pledge skills with its reputation
	 * @param graduates module.ini AcademyGraduates: whether an academy graduate joins the main pledge of its clan
	 */
	public static void setClanSkills(boolean skills, boolean graduates)
	{
		_clanSkills = skills;
		_graduatesJoin = graduates;
	}
	private final Map<Integer, Integer> _savedReputation = new HashMap<>(); // clan -> its reputation as last saved (the first pass after a start saves none: it was just read)
	private boolean _questsDirty; // the runs changed since they were last saved
	private volatile Map<String, ColdQuest.Ground> _questGrounds = Map.of(); // "quest:hunt" -> ground (clan_quest_hunts.tsv)
	private long _nextQuestAt; // new clan quests are looked for once a pass

	/** How long one span of a clan quest's hunt is played on the live monsters (its resolution, not a game rule). */
	static final long QUEST_SPAN_MS = 600_000L;
	/** After a failed clan quest the clan waits this long before the next try (MANUAL, as a siege's retry). */
	static final long QUEST_RETRY_MS = 24L * 3_600_000L;
	/** The most members in a party (RequestJoinParty: party.getMemberCount() >= 9): the leader and its Q503 hunters. */
	static final int PARTY_SIZE = 9;
	private List<String> _crestSets;
	private final ClanRules.Pending _pending = new ClanRules.Pending(); // the tithe not yet in a warehouse
	private final ClanWars _wars; // wars, peaces, skirmishes and alliances (Phase 6)
	private final Map<Long, Flight> _inFlight = new ConcurrentHashMap<>(); // hot bots whose founding or join waits on the game thread
	private final ClanGoalDirector _goals;
	private final ClanCastleDirector _castles;

	/** @param on module.ini ClanCastleOps: whether the clan pass runs the castle lords' tax, manor, door and crown work */
	public static void setCastleOps(boolean on)
	{
		ClanCastleDirector.setEnabled(on);
	}

	/** @param on module.ini CastleMercenaries: whether a lord posts mercenary tickets in its keep before a siege */
	public static void setCastleMercenaries(boolean on)
	{
		ClanCastleDirector.setMercenaries(on);
	}

	private final ClanHallPass _halls;

	/** @param on module.ini ClanHalls: whether living clans bid for halls, keep their functions and use them */
	public static void setClanHalls(boolean on)
	{
		ClanHallPass.setEnabled(on);
	}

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
		_castles = new ClanCastleDirector(this, dao);
		_halls = new ClanHallPass(_goals);
		_wars = new ClanWars(this, random, dao);
	}

	private volatile java.util.function.UnaryOperator<String> _ground = zone -> zone;

	/** @param ground gives the hunting ground of a zone name: clans, parties and wars meet by ground, not by area */
	public void setGround(java.util.function.UnaryOperator<String> ground)
	{
		_ground = ground;
	}

	/** @return the ground a zone belongs to (the zone itself when none is known) */
	public String groundOf(String zone)
	{
		return (zone == null) ? null : _ground.apply(zone);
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

		@Override
		public long leaderSpToKeep(ColdBot bot)
		{
			return LivingClans.leaderSpToKeep(bot);
		}

		@Override
		public String castleTown(ColdBot bot)
		{
			final Castle castle = castleLedBy(bot);
			return (castle == null) ? null : castle.getName();
		}

		@Override
		public boolean wyvernOpen(ColdBot bot)
		{
			final Castle castle = castleLedBy(bot);
			// The Wyvern Manager's refusals: the Seven Signs rule (unless the server always allows it). The script lets the castle lord ride in a siege (AllowRideWyvernDuringSiege); we are stricter on purpose: no flight while the castle is in a siege.
			return (castle != null) && !castle.getSiege().isInProgress() && !castle.getZone().isActive() && (FeatureConfig.ALLOW_WYVERN_ALWAYS || !(SevenSigns.getInstance().isSealValidationPeriod() && (SevenSigns.getInstance().getSealOwner(SevenSigns.SEAL_STRIFE) == SevenSigns.CABAL_DUSK)));
		}

		@Override
		public void recovered(ColdBot bot, String town, long now)
		{
			ClanHallPass.recovered(bot, town, now);
		}

		@Override
		public long recoverMs(ColdBot bot, String town, long baseMs)
		{
			return ClanHallPass.recoverMs(bot, town, baseMs);
		}
	};

	/** @return the castle the bot's clan owns when the bot is that clan's leader (WyvernManager.isOwnerClan), else null */
	private static Castle castleLedBy(ColdBot bot)
	{
		final Clan clan = ClanTable.getInstance().getClan((int) bot.getClanId());
		return ((clan == null) || (bot.getCharId() <= 0L) || (clan.getLeaderId() != bot.getCharId())) ? null : CastleManager.getInstance().getCastleByOwner(clan);
	}

	/** The module stopped: the server's hooks go back to the stock rules. */
	public void stop()
	{
		if (ACTIVE == this)
		{
			ACTIVE = null;
			ClanHooks.set(null);
			BOT_CHARS = Set.of();
			OFF_CHARS = Set.of();
			MATES = Map.of();
			CLAN_OF = Map.of();
			WANTS = Map.of();
			LEADER_SP = Map.of();
		}
	}

	/** @return the character ids of the bots logged off for their off-hours ({@link ColdLife#loggedOff}) */
	private static Set<Integer> offChars(List<ColdBot> bots, long now)
	{
		final Set<Integer> ids = new HashSet<>();
		for (ColdBot bot : bots)
		{
			if ((bot.getCharId() > 0) && ColdLife.loggedOff(bot, now))
			{
				ids.add((int) bot.getCharId());
			}
		}
		return ids.isEmpty() ? Set.of() : Set.copyOf(ids);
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
	 * either way, except while it is logged off for its off-hours (FPC-389). Display only: who receives clan packets still follows {@link ClanMember#isOnline}.
	 * @param objectId the member's character id
	 * @param online what the server says
	 * @return whether the clan window shows it online
	 */
	public static boolean shownOnline(int objectId, boolean online)
	{
		return online || (BOT_CHARS.contains(objectId) && !OFF_CHARS.contains(objectId));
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
			OFF_CHARS = offChars(bots, now);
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
			graduate(bots, rows);
			if (_graduatesJoin)
			{
				graduatesJoin(bots);
			}
			saveReputation();
			levelUp(bots, byChar);
			_raids = (host == null) ? null : host.raids();
			_goals.pass(now, bots, byChar, host);
			_castles.pass(now, bots, byChar);
			_halls.pass(this, byChar, now);
			crests();
			officers(byChar);
			subUnits(byChar);
			if (_clanSkills)
			{
				learnSkills(byChar);
			}
			_wars.pass(now, bots, (host == null) ? null : host.life());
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
		final Clan lord = ClanTable.getInstance().getClan(clanId);
		if ((lord != null) && (lord.getCastleId() > 0) && (lord.getLeaderId() == bot.getCharId()) && (held.getOrDefault(ClanCastleDirector.CROWN, 0L) > 0L))
		{
			keep.merge(ClanCastleDirector.CROWN, held.get(ClanCastleDirector.CROWN), Math::max); // the lord's crown is never sold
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

	/**
	 * Something another clan did to a living clan (Phase 6): its grudge grows by the clan's temperament.
	 * @param clanId the living clan
	 * @param otherId the other clan
	 * @param hit what happened
	 */
	public static void clanHit(int clanId, int otherId, ClanGrudges.Hit hit)
	{
		final LivingClans clans = ACTIVE;
		if ((clans != null) && clans.isLivingClan(clanId))
		{
			clans._book.grudges().hitByClan(clanId, otherId, hit, ClanGrudges.settings().temper(clans.stance(clanId)), System.currentTimeMillis());
		}
	}

	/**
	 * Something a real player did to a member of a living clan (Phase 6): the clan's grudge toward the player (and the player's clan) moves by its
	 * temperament, and the clan remembers what happened, so it can tell a true accusation from a lie.
	 * @param clanId the member's clan (nothing happens unless it is a living clan)
	 * @param playerId the player
	 * @param playerClanId the player's clan, or 0
	 * @param hit how it counts, or null for a deed only
	 * @param deed what happened, or null
	 */
	public static void playerDeed(int clanId, int playerId, int playerClanId, ClanGrudges.Hit hit, ClanGrudges.Deed deed)
	{
		final LivingClans clans = ACTIVE;
		if ((clans == null) || (clanId <= 0) || !clans.isLivingClan(clanId))
		{
			return;
		}
		final long now = System.currentTimeMillis();
		final ClanGrudges grudges = clans._book.grudges();
		final ClanGrudges.Temper temper = ClanGrudges.settings().temper(clans.stance(clanId));
		if (hit != null)
		{
			grudges.hitByPlayer(clanId, playerId, hit, temper, now);
			if ((playerClanId > 0) && (playerClanId != clanId))
			{
				grudges.hitByClan(clanId, playerClanId, hit, temper, now);
			}
		}
		if (deed != null)
		{
			grudges.deed(clanId, playerId, deed, now);
		}
	}

	/** @return the running clans, or null while the module is off */
	static LivingClans active()
	{
		return ACTIVE;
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

	/**
	 * Saves the reputation of every living clan whose score moved since it was last saved (the server changes it in memory only: Clan.setReputationScore;
	 * Clan.updateClanInDB writes it).
	 */
	private synchronized void saveReputation()
	{
		for (ClanRules.Entry entry : _book.entries())
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			if (clan == null)
			{
				continue;
			}
			if (_savedReputation.getOrDefault(clan.getId(), clan.getReputationScore()) != clan.getReputationScore())
			{
				clan.updateClanInDB();
			}
			_savedReputation.put(clan.getId(), clan.getReputationScore());
		}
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
	 * @return whether the item may go into a clan warehouse: not a shadow item (a player cannot put one there, Item.isDepositable). A cold
	 *         bot's bag holds item ids only, so the warehouse made a fresh shadow piece with its full time from a bot's shadow weapon (FPC-460).
	 *         Quest items the clan levels need (Alliance Manifesto, Seal of Aspiration) are not depositable for players either, but the clan's
	 *         level up reads them from the warehouse, so only shadow items are refused here.
	 */
	static boolean clanDepositable(int itemId)
	{
		final ItemTemplate template = ItemData.getInstance().getTemplate(itemId);
		return (template != null) && (template.getDuration() < 0);
	}

	/**
	 * As {@link #deposit}.
	 * @return the warehouse item the items went to (a new one for a piece of gear), or null when the server took none
	 */
	static Item depositItem(Clan clan, int itemId, int count)
	{
		if ((count <= 0) || !clanDepositable(itemId))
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
			for (int itemId : ClanRules.HANDED_IN)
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
		for (int itemId : ClanRules.HANDED_IN)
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
		try
		{
			levelUpClans(byChar);
		}
		finally
		{
			LEADER_SP = leaderSp(_book.entries(), byChar);
		}
	}

	/**
	 * Skill keep hook (ClanHooks.leaderSpToKeep, FPC-439): a leader whose clan is below the level it aims for keeps the SP the next level-up
	 * takes (Clan.levelUpClan charges it to the leader), so its trainer does not spend it on skills before the clan can level.
	 * @param bot the bot
	 * @return the SP it keeps, 0 when it leads no living clan that still levels with SP
	 */
	public static long leaderSpToKeep(ColdBot bot)
	{
		return (ACTIVE == null) ? 0L : LEADER_SP.getOrDefault(bot.getId(), 0L);
	}

	/** @return the SP each living clan leader keeps for its clan's next level, by bot id */
	private static Map<Long, Long> leaderSp(java.util.Collection<ClanRules.Entry> entries, Map<Long, ColdBot> byChar)
	{
		final Map<Long, Long> keep = new HashMap<>();
		for (ClanRules.Entry entry : new ArrayList<>(entries))
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			final ColdBot leader = (clan == null) ? null : byChar.get((long) clan.getLeaderId());
			final ClanRules.Cost cost = ((leader == null) || (clan.getLevel() >= entry.roll().ambition())) ? null : ClanRules.levelCost(clan.getLevel());
			if ((cost != null) && (cost.sp() > 0L))
			{
				keep.put(leader.getId(), cost.sp());
			}
		}
		return Map.copyOf(keep);
	}

	private void levelUpClans(Map<Long, ColdBot> byChar)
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
			final ClanRules.Cost cost = ClanRules.levelUpCost(clan.getLevel(), entry.roll().ambition(), (live != null) ? live.getSp() : leader.getSp(), Math.max(0L, clan.getWarehouse().getAdena() - ClanHallPass.rent(clan)), item -> clan.getWarehouse().getItemByItemId(item) != null);
			if (cost == null)
			{
				// Levels 6 to 8: the clan's reputation and members (Clan.java:2637-2675), the same server rule for a cold or a hot leader.
				final int reputation = ClanRules.reputationCost(clan.getLevel(), entry.roll().ambition(), clan.getReputationScore(), clan.getMembersCount(), new int[]
				{
					FeatureConfig.CLAN_LEVEL_6_COST,
					FeatureConfig.CLAN_LEVEL_7_COST,
					FeatureConfig.CLAN_LEVEL_8_COST
				}, new int[]
				{
					FeatureConfig.CLAN_LEVEL_6_REQUIREMENT,
					FeatureConfig.CLAN_LEVEL_7_REQUIREMENT,
					FeatureConfig.CLAN_LEVEL_8_REQUIREMENT
				});
				if (reputation < 0)
				{
					continue;
				}
				if (live != null)
				{
					final Player leaderPlayer = live;
					final int from = clan.getLevel();
					ThreadPool.execute(() -> levelUpHot(clan, leaderPlayer, new ClanRules.Cost(0L, 0L, 0), from));
					continue;
				}
				clan.takeReputationScore(reputation);
				clan.changeLevel(clan.getLevel() + 1);
				clan.updateClanInDB(); // changeLevel stores the level only: the reputation it took is saved here
				_savedReputation.put(clan.getId(), clan.getReputationScore());
				leader.getDecisions().add(System.currentTimeMillis(), null, "Raised the clan " + clan.getName() + " to level " + clan.getLevel() + " for " + reputation + " reputation");
				_dao.update(leader);
				LOGGER.info("LivingPopulation: clan " + clan.getName() + " is now level " + clan.getLevel() + " (" + reputation + " reputation).");
				continue;
			}
			if (live != null)
			{
				final Player leaderPlayer = live;
				final int from = clan.getLevel();
				ThreadPool.execute(() -> levelUpHot(clan, leaderPlayer, cost, from));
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

	/**
	 * A cold academy member that made its 2nd class change graduates as the server graduates a character (Player.setPlayerClass, Player.java:2390-2416):
	 * the clan gets the reputation for the level it joined at, it leaves the clan with no join penalty (removeClanMember with 0), and it gets the academy
	 * circlet. A hot one graduates through the server itself when its class changes (its live character carries the academy level: joinHot, Player.load).
	 * shortcut: a bot whose 2nd class change came while cold and that went hot before this pass graduates only once it is cold again; upgrade by running
	 * the server's graduation on its live character from reconcile.
	 */
	private void graduate(List<ColdBot> bots, Map<Long, long[]> rows)
	{
		for (ColdBot bot : bots)
		{
			// Unlocked first, so a pass takes no bot's lock for the many that cannot graduate: in a clan, cold, its row read and past its graduation class
			// change. All of it is checked again under the locks.
			final long[] seen = rows.get(bot.getCharId());
			if ((bot.getClanId() == 0L) || bot.isHotLock() || (seen == null) || !ClanRules.graduates((int) seen[3], ClassPath.tier(bot.getClassId())))
			{
				continue;
			}
			try
			{
				// The bot's lock, then the clans' (joinHot's order): the resolver writes the bot under its lock, and answerInvite joins under the clans'.
				synchronized (bot)
				{
					synchronized (this)
					{
						final Clan clan = ((bot.getClanId() == 0L) || bot.isHotLock()) ? null : ClanTable.getInstance().getClan((int) bot.getClanId());
						final ClanMember member = (clan == null) ? null : clan.getClanMember((int) bot.getCharId());
						final long[] row = rows.get(bot.getCharId());
						if ((member == null) || (member.getPledgeType() != ClanRules.ACADEMY) || (row == null) || !ClanRules.graduates((int) row[3], ClassPath.tier(bot.getClassId())))
						{
							continue;
						}
						final int reputation = ClanRules.graduationReputation((int) row[3], FeatureConfig.JOIN_ACADEMY_MIN_REP_SCORE, FeatureConfig.JOIN_ACADEMY_MAX_REP_SCORE);
						clan.addReputationScore(reputation);
						final SystemMessage expelled = new SystemMessage(SystemMessageId.CLAN_MEMBER_S1_HAS_BEEN_EXPELLED);
						expelled.addString(bot.getName());
						clan.broadcastToOnlineMembers(expelled);
						clan.broadcastToOnlineMembers(new PledgeShowMemberListDelete(bot.getName()));
						clan.removeClanMember((int) bot.getCharId(), 0); // the row too (offline: removeMemberInDatabase), no join penalty
						bot.setClanId(0L);
						bot.getClanLife().joined(0L); // in no clan now; no rejoin wait, as the server gives a graduate no join penalty (it may join the main pledge)
						bot.getItems().takeIn(ClanRules.ACADEMY_CIRCLET, 1);
						bot.getDecisions().add(System.currentTimeMillis(), null, "Graduated from the academy of " + clan.getName() + " (" + reputation + " clan reputation) and got the academy circlet");
						LOGGER.info("LivingPopulation: " + bot.getName() + " graduated from the academy of clan " + clan.getName() + " (+" + reputation + " reputation).");
					}
					_dao.update(bot);
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: the graduation of " + bot.getName() + " failed: " + e.getMessage(), e);
			}
		}
	}

	/**
	 * A graduate (cold: just graduated above; hot: graduated by the server itself at its class change) joins the main pledge of the clan it graduated
	 * from when that has room, as a recruit would: a free member the clan keeps. Then the pass remembers who is in an academy now. A graduate the main
	 * pledge cannot take is left to the recruiting pass.
	 * shortcut: the memory of who is in an academy is not saved, so a graduate during a restart, or a bot that joins and graduates within one pass gap,
	 * is recruited like any free bot; upgrade by reading the academy members from the character rows at start.
	 */
	private synchronized void graduatesJoin(List<ColdBot> bots)
	{
		for (ColdBot bot : bots)
		{
			final Integer from = _academyOf.get(bot.getId());
			if ((from != null) && (bot.getClanId() == 0L) && !_inFlight.containsKey(bot.getId()) && ClanRules.graduates(1, ClassPath.tier(bot.getClassId())))
			{
				_academyOf.remove(bot.getId());
				final Clan clan = ClanTable.getInstance().getClan(from);
				if ((clan != null) && joinRecruited(bot, clan, ClanRules.MAIN))
				{
					LOGGER.info("LivingPopulation: " + bot.getName() + " joined the main pledge of clan " + clan.getName() + " after its academy.");
				}
			}
			else if (bot.getClanId() == 0L)
			{
				_academyOf.remove(bot.getId()); // left or was dismissed: not a graduate
			}
			else
			{
				final Clan clan = ClanTable.getInstance().getClan((int) bot.getClanId());
				final ClanMember member = (clan == null) ? null : clan.getClanMember((int) bot.getCharId());
				if ((member != null) && (member.getPledgeType() == ClanRules.ACADEMY))
				{
					_academyOf.put(bot.getId(), clan.getId());
				}
				else
				{
					_academyOf.remove(bot.getId());
				}
			}
		}
	}

	/**
	 * A leader makes the sub-units its clan needs to hold the members it aims for (ClanRules.nextSubUnit: the academy at clan level 5, a royal guard at 6 for
	 * CreateRoyalGuardCost reputation, an order of knights at 7 for CreateKnightUnitCost), one a pass, through the server's own Clan.createSubPledge with the
	 * checks VillageMaster.createSubPledge makes first (VillageMaster.java:1002-1075): a valid name no unit of any clan uses, and for a guard or an order a
	 * captain from the main pledge who leads no unit (a living bot, never a real player). A hot leader makes it on the game thread with its live character.
	 */
	private synchronized void subUnits(Map<Long, ColdBot> byChar)
	{
		for (ClanRules.Entry entry : new ArrayList<>(_book.entries()))
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			final ColdBot leader = (clan == null) ? null : byChar.get((long) clan.getLeaderId());
			if ((leader == null) || (System.currentTimeMillis() < clan.getDissolvingExpiryTime()))
			{
				continue;
			}
			final Set<Integer> existing = new HashSet<>();
			int capacity = clan.getMaxNrOfMembers(ClanRules.MAIN);
			for (Clan.SubPledge unit : clan.getAllSubPledges())
			{
				existing.add(unit.getId());
				capacity += clan.getMaxNrOfMembers(unit.getId());
			}
			final int type = ClanRules.nextSubUnit(clan.getLevel(), entry.roll().ambition(), clan.getReputationScore(), entry.roll().size(), capacity, existing, FeatureConfig.ROYAL_GUARD_COST, FeatureConfig.KNIGHT_UNIT_COST, new int[]
			{
				FeatureConfig.CLAN_LEVEL_6_REQUIREMENT,
				FeatureConfig.CLAN_LEVEL_7_REQUIREMENT,
				FeatureConfig.CLAN_LEVEL_8_REQUIREMENT
			});
			if (type == ClanRules.MAIN)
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
			if (live != null)
			{
				final Player leaderPlayer = live;
				ThreadPool.execute(() -> createUnit(clan, leader, leaderPlayer, type));
				continue;
			}
			createUnit(clan, leader, null, type);
		}
	}

	/**
	 * A leader's clan learns one pledge skill a pass with its reputation (RequestAcquireSkill.java, case PLEDGE): the skill the server lists as learnable
	 * for the clan's level, its reputation cost (levelUpSp) and, while LifeCrystalNeeded is on, its items from the clan warehouse; which one is picked,
	 * and the reserve kept for the next clan level and the next paid unit, is {@link ClanRules#pickSkill}. Learning is the server's own Clan.addNewSkill,
	 * which gives the skill to the online members as the server does. A hot leader learns it on the game thread through its live character.
	 * shortcut: the cold combat model does not count clan skills in a fight (it reads no clan buff), only the live characters get their effect; upgrade
	 * by adding the skills' stats where the model reads party buffs.
	 */
	private synchronized void learnSkills(Map<Long, ColdBot> byChar)
	{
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
				live = PhantomManager.getInstance().livingPopulationPhantoms().get(leader.getId());
				if ((live == null) || !live.isClanLeader())
				{
					continue;
				}
			}
			final ClanRules.SkillOption pick = skillToLearn(clan, entry, byChar);
			if (pick == null)
			{
				continue;
			}
			if (live != null)
			{
				final Player leaderPlayer = live;
				ThreadPool.execute(() -> learnHot(clan, entry, leader, leaderPlayer, pick, byChar));
				continue;
			}
			learnWithItems(clan, leader, pick);
		}
	}

	/** @return the skill the clan learns now, or null (ClanRules.pickSkill over what the server lists as learnable) */
	private ClanRules.SkillOption skillToLearn(Clan clan, ClanRules.Entry entry, Map<Long, ColdBot> byChar)
	{
		final List<ClanRules.SkillOption> options = new ArrayList<>();
		for (SkillLearn learn : SkillTreeData.getInstance().getAvailablePledgeSkills(clan))
		{
			boolean held = true;
			if (PlayerConfig.LIFE_CRYSTAL_NEEDED)
			{
				for (ItemHolder item : learn.getRequiredItems())
				{
					final Item stored = clan.getWarehouse().getItemByItemId(item.getId());
					held &= (stored != null) && (stored.getCount() >= item.getCount());
				}
			}
			options.add(new ClanRules.SkillOption(learn.getSkillId(), learn.getSkillLevel(), learn.getLevelUpSp(), held));
		}
		if (options.isEmpty())
		{
			return null;
		}
		final Set<ClanRules.ClanRole> roles = new HashSet<>();
		for (ClanMember member : clan.getMembers())
		{
			final ColdBot bot = byChar.get((long) member.getObjectId());
			roles.add(ClanRules.roleOf((bot == null) ? member.getClassId() : ClassPath.gearClass(bot.getClassId(), bot.getId())));
		}
		final Set<Integer> existing = new HashSet<>();
		int capacity = clan.getMaxNrOfMembers(ClanRules.MAIN);
		for (Clan.SubPledge unit : clan.getAllSubPledges())
		{
			existing.add(unit.getId());
			capacity += clan.getMaxNrOfMembers(unit.getId());
		}
		final int[] requirements =
		{
			FeatureConfig.CLAN_LEVEL_6_REQUIREMENT,
			FeatureConfig.CLAN_LEVEL_7_REQUIREMENT,
			FeatureConfig.CLAN_LEVEL_8_REQUIREMENT
		};
		final int unit = ClanRules.nextSubUnit(clan.getLevel(), entry.roll().ambition(), Integer.MAX_VALUE, entry.roll().size(), capacity, existing, FeatureConfig.ROYAL_GUARD_COST, FeatureConfig.KNIGHT_UNIT_COST, requirements);
		final int unitCost = (unit == ClanRules.MAIN) || (unit == ClanRules.ACADEMY) ? 0 : (unit > 1000) ? FeatureConfig.KNIGHT_UNIT_COST : FeatureConfig.ROYAL_GUARD_COST;
		final int reserve = ClanRules.skillReserve(clan.getLevel(), entry.roll().ambition(), new int[]
		{
			FeatureConfig.CLAN_LEVEL_6_COST,
			FeatureConfig.CLAN_LEVEL_7_COST,
			FeatureConfig.CLAN_LEVEL_8_COST
		}, unitCost);
		return ClanRules.pickSkill(options, roles, clan.getReputationScore(), reserve);
	}

	/** @return whether the skill's items left the clan warehouse (none are taken when the server does not ask for them) */
	private static boolean takeSkillItems(Clan clan, ClanRules.SkillOption pick)
	{
		if (!PlayerConfig.LIFE_CRYSTAL_NEEDED)
		{
			return true;
		}
		final SkillLearn learn = SkillTreeData.getInstance().getPledgeSkill(pick.skillId(), pick.level());
		final List<ItemHolder> taken = new ArrayList<>();
		for (ItemHolder item : learn.getRequiredItems())
		{
			if (!withdraw(clan, item.getId(), (int) item.getCount()))
			{
				taken.forEach(back -> putBack(clan, back)); // one was gone after all: what was taken goes back
				return false;
			}
			taken.add(item);
		}
		return true;
	}

	/** Returns skill items to the warehouse and logs what it did not take back. */
	private static void putBack(Clan clan, ItemHolder item)
	{
		final int added = deposit(clan, item.getId(), (int) item.getCount());
		if (added < item.getCount())
		{
			LOGGER.warning("LivingPopulation: clan " + clan.getName() + " lost " + (item.getCount() - added) + " of item " + item.getId() + " returning a failed skill's items.");
		}
	}

	/** The cold leader's learning: the reputation is taken and the skill added, as RequestAcquireSkill does. */
	private boolean learn(Clan clan, ColdBot leader, ClanRules.SkillOption pick)
	{
		final Skill skill = SkillData.getInstance().getSkill(pick.skillId(), pick.level());
		if ((skill == null) || (clan.getReputationScore() < pick.cost()))
		{
			return false;
		}
		clan.takeReputationScore(pick.cost());
		clan.addNewSkill(skill);
		clan.broadcastToOnlineMembers(new PledgeSkillList(clan));
		clan.updateClanInDB(); // the server saves no reputation change by itself
		_savedReputation.put(clan.getId(), clan.getReputationScore());
		leader.getDecisions().add(System.currentTimeMillis(), null, "The clan " + clan.getName() + " learned " + skill.getName() + " " + skill.getLevel() + " for " + pick.cost() + " reputation");
		LOGGER.info("LivingPopulation: clan " + clan.getName() + " learned the clan skill " + skill.getName() + " " + skill.getLevel() + " (" + pick.cost() + " reputation).");
		return true;
	}

	/**
	 * The hot leader's learning, on a ThreadPool thread under the LivingClans lock like {@link #levelUpHot}: the pick is made again and learned only if
	 * it is still the same (two queued picks could overspend the reserve), and a skill that is no longer the next level is left alone.
	 */
	private synchronized void learnHot(Clan clan, ClanRules.Entry entry, ColdBot leader, Player player, ClanRules.SkillOption pick, Map<Long, ColdBot> byChar)
	{
		final Skill known = clan.getSkills().get(pick.skillId());
		if ((ClanTable.getInstance().getClan(clan.getId()) != clan) || !player.isClanLeader() || (((known == null) ? 1 : (known.getLevel() + 1)) != pick.level()) || !pick.equals(skillToLearn(clan, entry, byChar)))
		{
			return;
		}
		learnWithItems(clan, leader, pick);
	}

	/** Takes the skill's items from the warehouse and learns it; the items go back when it fails. */
	private void learnWithItems(Clan clan, ColdBot leader, ClanRules.SkillOption pick)
	{
		if (takeSkillItems(clan, pick) && !learn(clan, leader, pick) && PlayerConfig.LIFE_CRYSTAL_NEEDED)
		{
			SkillTreeData.getInstance().getPledgeSkill(pick.skillId(), pick.level()).getRequiredItems().forEach(item -> putBack(clan, item));
		}
	}

	/**
	 * Makes the unit if the server's checks still pass (a hot leader's call waited on the game thread). With no live leader the server's messages for a
	 * refusal have nobody to go to, so every refusal Clan.createSubPledge would send one for is checked here first.
	 */
	private synchronized void createUnit(Clan clan, ColdBot leader, Player player, int type)
	{
		try
		{
			if ((ClanTable.getInstance().getClan(clan.getId()) != clan) || (clan.getAvailablePledgeTypes(type) != type))
			{
				return; // gone, or made by a call queued before
			}
			final boolean knights = type > 200;
			if ((type != ClanRules.ACADEMY) && (clan.getReputationScore() < (knights ? FeatureConfig.KNIGHT_UNIT_COST : FeatureConfig.ROYAL_GUARD_COST)))
			{
				return;
			}
			ClanMember captain = null;
			if (type != ClanRules.ACADEMY)
			{
				for (ClanMember member : clan.getMembers())
				{
					if ((member.getPledgeType() == ClanRules.MAIN) && (member.getObjectId() != clan.getLeaderId()) && BOT_CHARS.contains(member.getObjectId()) && (clan.getLeaderSubPledge(member.getObjectId()) == 0) && ((captain == null) || (member.getLevel() > captain.getLevel())))
					{
						captain = member; // the strongest living bot of the main pledge who leads no unit (a real player is never made captain unasked)
					}
				}
				if (captain == null)
				{
					return; // nobody to be its captain yet
				}
			}
			final String name = ColdSeedPlan.newName(_random, n -> unitNameTaken(n));
			if (!ClanRules.validName(name) || !StringUtil.isAlphaNumeric(name) || !name.matches(ServerConfig.CLAN_NAME_TEMPLATE))
			{
				return;
			}
			final int captainId = (captain == null) ? 0 : captain.getObjectId();
			if (clan.createSubPledge(player, type, captainId, name) == null)
			{
				return;
			}
			if (type != ClanRules.ACADEMY)
			{
				clan.updateClanInDB(); // its reputation cost: the server does not save it (Clan.setReputationScore)
				_savedReputation.put(clan.getId(), clan.getReputationScore());
				final Player captainPlayer = captain.getPlayer();
				if (captainPlayer != null)
				{
					captainPlayer.setPledgeClass(ClanMember.calculatePledgeClass(captainPlayer)); // VillageMaster.java:1103-1111
					captainPlayer.updateUserInfo();
				}
			}
			final String kind = (type == ClanRules.ACADEMY) ? "academy" : knights ? "order of knights" : "royal guard";
			leader.getDecisions().add(System.currentTimeMillis(), null, "Made the " + kind + " " + name + " of the clan " + clan.getName() + ((captain == null) ? "" : (", captained by " + captain.getName())));
			_dao.update(leader);
			LOGGER.info("LivingPopulation: clan " + clan.getName() + " made its " + kind + " " + name + ".");
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: making a sub-unit of clan " + clan.getName() + " failed: " + e.getMessage(), e);
		}
	}

	/** @return whether a unit of any clan uses the name (VillageMaster.java:1037-1052) */
	private static boolean unitNameTaken(String name)
	{
		for (Clan clan : ClanTable.getInstance().getClans())
		{
			if (clan.getSubPledge(name) != null)
			{
				return true;
			}
		}
		return false;
	}

	/** The hot leader's level-up: the goods go to the character, the server's own rule charges them, and what it did not take goes back. */
	private synchronized void levelUpHot(Clan clan, Player leader, ClanRules.Cost cost, int from)
	{
		if (clan.getLevel() != from)
		{
			return; // a level-up queued twice: the first one already raised it (never past the ambition)
		}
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
			clan.updateClanInDB(); // a reputation level's cost (Clan.levelUpClan) is not saved by the server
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

	/** @param lines clan_quest_hunts.tsv (quest_id, hunt, ground; a header line first); lines that cannot be read are skipped */
	public void setQuestGrounds(List<String> lines)
	{
		final Map<String, ColdQuest.Ground> grounds = new HashMap<>();
		for (String line : lines)
		{
			final String[] f = line.split("\t");
			try
			{
				grounds.put(f[0] + ":" + f[1], ColdQuest.ground(f[2], null));
			}
			catch (RuntimeException e)
			{
				// the header, or a broken line
			}
		}
		_questGrounds = grounds;
	}

	/** What the clan quests fight with, from the manager. Called on the resolver thread only. */
	public interface QuestHost
	{
		/**
		 * One cold sim 4.0 span of a bot hunting alone on the live monsters of a hunt's ground, its monsters first.
		 * @param bot the hunter
		 * @param ground the hunt's ground
		 * @return the span, or null when it cannot fight there
		 */
		ClanQuests.Span span(ColdBot bot, ColdQuest.Ground ground);

		/**
		 * One cold sim 4.0 span of a party hunting together on the live monsters of a hunt's ground, its monsters first.
		 * @param team the party, the leader first
		 * @param ground the hunt's ground
		 * @return the span, or null when it cannot fight there
		 */
		ClanQuests.Span partySpan(List<ColdBot> team, ColdQuest.Ground ground);

		/**
		 * One raid planner fight of a team against foes the script spawns, the win rolled on its chance.
		 * @param team the fighters
		 * @param foes the foes' npc ids
		 * @param settle true once the fight has waited {@link #measureWaitMs} for its measurements: it is played with the numbers there are
		 * @return the fight, null when it cannot be played, or {@link ClanQuests#NOT_READY} (never when settling) while a member's numbers are measured
		 */
		ClanQuests.Span fight(List<ColdBot> team, List<Integer> foes, boolean settle);

		/**
		 * Queues the measurements the run's spawned fights will need: each given member against every foe (cold sim 4.0; nothing to do on 2.0).
		 * @param team the members who will fight them ({@link ClanQuests#spawnedFighters}, or the fight's own team)
		 * @param foes the foes' npc ids ({@link ClanQuests#spawnedFoes})
		 */
		default void prepare(List<ColdBot> team, List<Integer> foes)
		{
		}

		/** @return how long a spawned fight waits for its members' measurements at most before it is played with the numbers there are */
		default long measureWaitMs()
		{
			return 0L;
		}

		/**
		 * A member pays one death it died on the run, as a hunting death does: the experience it costs and the death penalty's chance (its recovery time is on
		 * the run's clock).
		 * @param bot the member
		 * @param label the quest
		 * @param events where it is logged
		 */
		void death(ColdBot bot, String label, List<DecisionLog.Event> events);
	}

	/** Thrown by a run's replay when its next fight is not due yet: the run waits for a later tick. */
	private static final class Waiting extends RuntimeException
	{
		private static final long serialVersionUID = 1L;

		Waiting()
		{
			super("the clan quest waits for its next fight", null, false, false);
		}
	}

	private static final Waiting WAITING = new Waiting();

	/**
	 * A clan quest under way. Its script ({@link ClanQuests}) is played again from the start on every tick with the same dice, and every fight it
	 * asked for before is answered from {@link #played}; the first fight not played yet is fought on the live world when it is due, and the replay
	 * stops there until the next tick. So the script stays pure, and the spans run on the resolver thread one at a time.
	 */
	private static final class QuestRun
	{
		final int clanId;
		final int item;
		final String quest;
		final String label;
		final List<ColdBot> members; // the leader first
		final Map<Long, Point> at; // the members besides the leader, where they stood when they set off
		final Map<Long, Long> adena;
		final Point leaderAt;
		final long seed;
		final long recoverMs;
		final long startAt;
		final List<ClanQuests.Span> played; // every fight played so far, in the order the script asked for them (null: it could not be fought)
		final Map<Long, ClanQuests.Purse> purses; // what each member set off with for the trips (empty for a run saved before purses were)
		ClanQuests.Result result; // set once the script has run to its end
		long notReadySince; // when the next spawned fight was first not ready (0: it is not waiting); not saved, a restart waits afresh
		long endAt; // when the members come home (the run's own length, at least)

		QuestRun(int clanId, int item, List<ColdBot> members, Point leaderAt, Map<Long, Point> at, Map<Long, Long> adena, long seed, long recoverMs, long startAt, List<ClanQuests.Span> played, Map<Long, ClanQuests.Purse> purses)
		{
			this.purses = purses;
			this.clanId = clanId;
			this.item = item;
			quest = (item == ClanQuests.ALLIANCE_MANIFESTO) ? "501" : "503";
			label = (item == ClanQuests.ALLIANCE_MANIFESTO) ? "Proof of Clan Alliance" : "Pursuit of Clan Ambition";
			this.members = members;
			this.at = at;
			this.adena = adena;
			this.leaderAt = leaderAt;
			this.seed = seed;
			this.recoverMs = recoverMs;
			this.startAt = startAt;
			this.played = played;
		}

		ClanQuests.Saved saved()
		{
			return new ClanQuests.Saved(clanId, item, seed, recoverMs, startAt, members.get(0).getId(), leaderAt, at, adena, played, purses);
		}

		long sp()
		{
			return (item == ClanQuests.ALLIANCE_MANIFESTO) ? ClanQuests.ALLIANCE_SP : ClanQuests.ASPIRATION_SP;
		}
	}

	/** @return whether the bot is on a clan quest */
	public boolean onQuest(long botId)
	{
		for (QuestRun run : _runs.values())
		{
			for (ColdBot member : run.members)
			{
				if (member.getId() == botId)
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * The clan quests (ClanQuests), on the resolver thread: plays the runs under way one fight further when it is due, ends the runs that are over,
	 * and sends a clan whose next level needs a quest item on its quest: Q501 at clan level 3 for the Alliance Manifesto, Q503 at level 4 for the Seal
	 * of Aspiration, when its ambition goes past that level and the item is not in its warehouse yet. Its members are held ({@link ColdLife#CLAN_QUEST})
	 * from the moment they set off until the run's end, and at least as long as the run took on its own clock.
	 * Not synchronized: the runs are touched by the resolver thread only (and no bot lock is taken under the clan lock).
	 * A run is saved ({@link #encodeQuests}): after a restart it goes on where it was. Each fight is played when the run's clock reaches it in real time (the
	 * walks before it waited out), every death is paid, and the trips' gatekeeper fees are charged at the end.
	 * @param now now
	 * @param bots all bots
	 * @param life the shared context
	 * @param host the fights
	 */
	public void questTick(long now, List<ColdBot> bots, ColdLife.Context life, QuestHost host)
	{
		for (QuestRun run : new ArrayList<>(_runs.values()))
		{
			if (run.result == null)
			{
				try
				{
					run.result = replay(run, now, life, host);
					run.endAt = Math.max(now, run.startAt + run.result.ms());
					final Clan clan = ClanTable.getInstance().getClan(run.clanId);
					LOGGER.info("LivingPopulation: clan " + ((clan == null) ? run.clanId : clan.getName()) + " played " + run.label + " to its end (" + (run.result.done() ? "done" : ("fails: " + run.result.reason())) + " in " + (run.result.ms() / 60_000L) + " minutes).");
				}
				catch (Waiting e)
				{
					continue;
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: the clan quest of clan " + run.clanId + " failed: " + e.getMessage(), e);
					run.result = new ClanQuests.Result(false, now - run.startAt, Map.of(), 0L, 0L, "it broke off", List.of());
					run.endAt = now;
				}
			}
			if (now >= run.endAt)
			{
				_runs.remove(run.clanId);
				_questsDirty = true;
				try
				{
					finishQuest(run, now, life, host);
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: finishing the clan quest of clan " + run.clanId + " failed: " + e.getMessage(), e);
				}
			}
		}
		if (_questGrounds.isEmpty() || (now < _nextQuestAt))
		{
			return;
		}
		_nextQuestAt = now + PASS_INTERVAL_MS;
		final Map<Long, ColdBot> byChar = new HashMap<>();
		for (ColdBot bot : bots)
		{
			if (bot.getCharId() > 0)
			{
				byChar.put(bot.getCharId(), bot);
			}
		}
		for (ClanRules.Entry entry : new ArrayList<>(_book.entries()))
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			if ((clan == null) || _runs.containsKey(clan.getId()) || (_questRetryAt.getOrDefault(clan.getId(), 0L) > now))
			{
				continue;
			}
			final int level = clan.getLevel();
			final int item = (level == 3) ? ClanQuests.ALLIANCE_MANIFESTO : (level == 4) ? ClanQuests.SEAL_OF_ASPIRATION : 0;
			if ((item == 0) || (entry.roll().ambition() <= level) || (clan.getWarehouse().getItemByItemId(item) != null))
			{
				continue;
			}
			final ColdBot leader = byChar.get((long) clan.getLeaderId());
			if ((leader == null) || !free(leader, life))
			{
				continue;
			}
			final List<ColdBot> others = new ArrayList<>();
			for (ColdBot bot : bots)
			{
				if ((bot != leader) && (bot.getClanId() == clan.getId()) && free(bot, life) && ((item == ClanQuests.SEAL_OF_ASPIRATION) || (bot.getLevel() >= ClanQuests.STATUE_MIN_LEVEL)))
				{
					others.add(bot);
				}
			}
			others.sort((a, b) -> Integer.compare(b.getLevel(), a.getLevel()));
			final int wanted = (item == ClanQuests.ALLIANCE_MANIFESTO) ? ClanQuests.SYMBOLS : (PARTY_SIZE - 1);
			if ((item == ClanQuests.ALLIANCE_MANIFESTO) && (others.size() < wanted))
			{
				continue; // three members above level 39 take the symbols
			}
			final List<ColdBot> members = new ArrayList<>();
			members.add(leader);
			members.addAll(others.subList(0, Math.min(wanted, others.size())));
			final Map<Long, Point> at = new LinkedHashMap<>();
			final Map<Long, Long> adena = new HashMap<>();
			for (ColdBot bot : members.subList(1, members.size()))
			{
				at.put(bot.getId(), ColdLife.point(bot));
				adena.put(bot.getId(), bot.getAdena());
			}
			final Map<Long, ClanQuests.Purse> purses = new HashMap<>();
			for (ColdBot bot : members)
			{
				// The replays choose the same ways. shortcut: the adena its quest spans earn on the way is not counted for the fees (nor a level reached on the
				// way for the free teleport); upgrade by recording each trip's choice with the played fights.
				purses.put(bot.getId(), new ClanQuests.Purse(bot.getAdena(), bot.getEscapes(), ColdLife.freeTeleport(bot, life)));
			}
			final QuestRun run = new QuestRun(clan.getId(), item, members, ColdLife.point(leader), at, adena, _random.nextLong(), (life.risk() == null) ? 0L : life.risk().recoverMs(), now, new ArrayList<>(), purses);
			for (ColdBot bot : members)
			{
				synchronized (bot)
				{
					bot.setZone(null);
					bot.setTown(null);
					bot.setActivity(ColdLife.CLAN_QUEST);
					bot.setLeg(TravelLeg.stay(ColdLife.point(bot), now, QUEST_RETRY_MS)); // held; the run sends it home when it ends
					bot.getDecisions().add(now, null, "Set off on the clan quest " + run.label + " for " + clan.getName() + " with " + (members.size() - 1) + " members");
					bot.setUpdatedAt(now);
					_dao.update(bot);
				}
			}
			_runs.put(clan.getId(), run);
			_questsDirty = true;
			host.prepare(ClanQuests.spawnedFighters(item, members), ClanQuests.spawnedFoes(item)); // measured while they walk and hunt, before the first spawned fight comes up
			LOGGER.info("LivingPopulation: clan " + clan.getName() + " set off on " + run.label + " with " + members.size() + " members.");
		}
	}

	/**
	 * Plays the run's script from the start with its own dice: fights played before are answered from the record, and the first new one is fought now
	 * if it is due, else the replay stops ({@link Waiting}).
	 * @return how the run went, once the script reaches its end
	 */
	private ClanQuests.Result replay(QuestRun run, long now, ColdLife.Context life, QuestHost host)
	{
		final Map<Long, ColdBot> byId = new HashMap<>();
		for (ColdBot bot : run.members)
		{
			byId.put(bot.getId(), bot);
		}
		final int[] next = { 0 };
		final long[] due = { 0L }; // the next fight's start on the run's clock
		final ClanQuests.Fights fights = new ClanQuests.Fights()
		{
			@Override
			public void due(long ms)
			{
				due[0] = ms;
			}

			/** @return the fight the script asks for next: from the record, or fought now when it is due */
			private ClanQuests.Span play(java.util.function.Supplier<ClanQuests.Span> fight)
			{
				if (next[0] < run.played.size())
				{
					return run.played.get(next[0]++);
				}
				if (now < (run.startAt + due[0]))
				{
					throw WAITING; // the walks and fights before it have not taken their time yet
				}
				final ClanQuests.Span span = fight.get();
				run.played.add(span);
				_questsDirty = true;
				next[0]++;
				return span;
			}

			@Override
			public ClanQuests.Span span(long id, String hunt)
			{
				final ColdQuest.Ground ground = _questGrounds.get(run.quest + ":" + hunt);
				final ColdBot bot = byId.get(id);
				return play(() -> ((ground == null) || (bot == null)) ? null : onlyHunted(host.span(bot, ground), ground));
			}

			@Override
			public ClanQuests.Span partySpan(List<Long> team, String hunt)
			{
				final ColdQuest.Ground ground = _questGrounds.get(run.quest + ":" + hunt);
				final List<ColdBot> party = new ArrayList<>();
				for (long id : team)
				{
					party.add(byId.get(id));
				}
				return play(() -> (ground == null) ? null : onlyHunted(host.partySpan(party, ground), ground));
			}

			@Override
			public Point at(String hunt)
			{
				final ColdQuest.Ground ground = _questGrounds.get(run.quest + ":" + hunt);
				return (ground == null) ? null : ground.at();
			}

			@Override
			public long travelMs(Point from, Point to)
			{
				return way(from, to).walkMs();
			}

			@Override
			public ClanQuests.Way way(Point from, Point to)
			{
				return ClanQuests.ways(from, to, life.catalog(), life.travel().moveSpeed(), life.travel().escapeCastMs());
			}

			@Override
			public ClanQuests.Purse purse(long id)
			{
				final ClanQuests.Purse purse = run.purses.get(id);
				if (purse != null)
				{
					return purse;
				}
				// A run saved before purses were: its trips were taken by time alone and their fees are owed (free as the bot's level says now).
				final ColdBot bot = byId.get(id);
				return new ClanQuests.Purse(Long.MAX_VALUE, Long.MAX_VALUE, (bot != null) && ColdLife.freeTeleport(bot, life));
			}

			@Override
			public ClanQuests.Span fight(List<Long> team, List<Integer> foes)
			{
				final List<ColdBot> party = new ArrayList<>();
				for (long id : team)
				{
					party.add(byId.get(id));
				}
				return play(() ->
				{
					final boolean settle = (run.notReadySince > 0L) && !ClanQuests.waitForMeasures(run.notReadySince, now, host.measureWaitMs());
					final ClanQuests.Span span = host.fight(party, foes, settle);
					if (span == ClanQuests.NOT_READY)
					{
						if (run.notReadySince == 0L)
						{
							run.notReadySince = now;
							host.prepare(party, ClanQuests.spawnedFoes(run.item)); // the fight just came up: its team against the run's other foes too (Q501: the payer alone)
						}
						throw WAITING; // not recorded: played again on a later tick
					}
					run.notReadySince = 0L;
					return span;
				});
			}
		};
		final Random dice = new Random(run.seed);
		final long leaderId = run.members.get(0).getId();
		return (run.item == ClanQuests.ALLIANCE_MANIFESTO) ? ClanQuests.alliance(leaderId, run.leaderAt, run.at, fights, run.adena, run.recoverMs, dice) : ClanQuests.aspiration(leaderId, run.leaderAt, run.at, fights, run.recoverMs, dice);
	}

	/**
	 * @return the span with only the kills of the hunt's own monsters (the hunter picks them first, but takes another monster when none of them is in
	 *         reach, and the script counts any kill it is told of)
	 */
	private static ClanQuests.Span onlyHunted(ClanQuests.Span span, ColdQuest.Ground ground)
	{
		if ((span == null) || (ground.counts() == null) || ground.counts().isEmpty())
		{
			return span;
		}
		final List<Integer> kept = new ArrayList<>();
		for (int id : span.killed())
		{
			if (ground.counts().containsKey(id))
			{
				kept.add(id);
			}
		}
		return new ClanQuests.Span(span.ms(), kept, span.dead());
	}

	/**
	 * @return whether the bot can leave for a clan quest: cold, hunting, in no party, no class change due, a Scroll of Escape to come home with, no cursed
	 *         weapon (its bearer cannot group: it leaves any party it is in)
	 */
	private boolean free(ColdBot bot, ColdLife.Context life)
	{
		return !bot.isHotLock() && (bot.getParty() == 0L) && ColdLife.isHunting(bot.getActivity()) && !ColdLife.classChangePending(bot, life) && (bot.getEscapes() >= 1L) && !onQuest(bot.getId()) && !LivingPopulationManager.holdsCursed(bot);
	}

	/**
	 * The run is over: Athrea's fee, the gatekeeper fees and every death are paid, a done run puts the item in the clan warehouse and the quest's SP on the
	 * leader, and everyone goes home (the deaths' recovery was on the run's clock).
	 */
	private void finishQuest(QuestRun run, long now, ColdLife.Context life, QuestHost host)
	{
		final Clan clan = ClanTable.getInstance().getClan(run.clanId);
		final ClanQuests.Result result = run.result;
		boolean done = result.done() && (clan != null);
		if (done)
		{
			try
			{
				deposit(clan, run.item, 1);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: the clan quest item could not be put in the warehouse of clan " + clan.getName() + ": " + e.getMessage(), e);
				done = false; // no item, no reward: the clan tries again later
				_questRetryAt.put(run.clanId, now + QUEST_RETRY_MS);
			}
			if (done)
			{
				LOGGER.info("LivingPopulation: clan " + clan.getName() + " finished " + run.label + ".");
			}
		}
		else
		{
			_questRetryAt.put(run.clanId, now + QUEST_RETRY_MS);
		}
		final ColdBot leader = run.members.get(0);
		for (ColdBot bot : run.members)
		{
			try
			{
				synchronized (bot)
				{
					if (!ColdLife.CLAN_QUEST.equals(bot.getActivity()))
					{
						continue; // taken off the quest meanwhile (removed from the population, say)
					}
					final List<DecisionLog.Event> events = new ArrayList<>();
					if ((bot.getId() == result.payer()) && (result.fee() > 0L))
					{
						bot.setAdena(Math.max(0L, bot.getAdena() - result.fee()));
						events.add(new DecisionLog.Event(null, "Paid Athrea " + DecisionLog.num(result.fee()) + " adena for the chests"));
					}
					if (done && (bot == leader))
					{
						final long sp = ColdQuest.rewardSp(run.sp());
						bot.setSp(Math.min(ColdEconomy.MAX_ADENA, bot.getSp() + sp));
						events.add(new DecisionLog.Event(null, "Finished " + run.label + ": the item is in the clan warehouse, " + DecisionLog.num(sp) + " SP"));
					}
					else if (!done)
					{
						events.add(new DecisionLog.Event(null, "The clan quest " + run.label + " failed: " + result.reason()));
					}
					for (int death = result.deaths().getOrDefault(bot.getId(), 0); death > 0; death--)
					{
						host.death(bot, run.label, events);
					}
					final int tripEscapes = result.escapes().getOrDefault(bot.getId(), 0);
					bot.setEscapes(Math.max(0L, bot.getEscapes() - 1L - tripEscapes)); // one per teleported trip, and the one home
					if (tripEscapes > 0)
					{
						events.add(new DecisionLog.Event(null, "Used " + tripEscapes + " Scroll" + ((tripEscapes == 1) ? "" : "s") + " of Escape on the clan quest's trips"));
					}
					final Point from = ColdLife.point(bot);
					final ZoneCatalog.Town town = life.catalog().nearestShoppingTown(from);
					final long fees = Math.min(Math.max(0L, bot.getAdena()), result.fees().getOrDefault(bot.getId(), 0L)); // what it holds at most
					if (fees > 0L)
					{
						bot.setAdena(bot.getAdena() - fees);
						EconomyLedger.get().money(EconomyLedger.Flow.TELEPORTS, bot, (town == null) ? null : town.name(), fees);
						events.add(new DecisionLog.Event(null, "Paid the gatekeepers " + DecisionLog.num(fees) + " adena on the clan quest's trips"));
					}
					if (town != null)
					{
						ColdLife.moveTo(bot, town.arrival());
						bot.setTown(town.name());
					}
					bot.setActivity(ColdLife.TO_TOWN);
					bot.setLeg(TravelLeg.stay(ColdLife.point(bot), now, life.travel().escapeCastMs()));
					bot.getDecisions().addTick(now, events);
					bot.setUpdatedAt(now);
					_dao.update(bot);
				}
			}
			catch (Exception e)
			{
				// One member's failure must not leave the others held on the quest.
				LOGGER.log(Level.WARNING, "LivingPopulation: sending " + bot.getName() + " home from its clan quest failed: " + e.getMessage(), e);
				bot.setActivity(ColdLife.TO_TOWN);
				bot.setLeg(null);
			}
		}
	}

	/**
	 * Drops every run under way (clan quests cannot be played now). Resolver thread.
	 * @return whether there were any
	 */
	public boolean dropQuests()
	{
		if (_runs.isEmpty())
		{
			return false;
		}
		_runs.clear();
		_questsDirty = true;
		return true;
	}

	/** The runs were written to disk: nothing waits to be saved. Resolver thread. */
	public void questsSaved()
	{
		_questsDirty = false;
	}

	/** @return whether the runs changed since they were last saved ({@link #questsSaved}) */
	public boolean questsDirty()
	{
		return _questsDirty;
	}

	/** @return the runs under way and the clans waiting to try again, as text (LivingPopulation-clanquests.txt). Resolver thread. */
	public String encodeQuests()
	{
		final List<ClanQuests.Saved> runs = new ArrayList<>();
		for (QuestRun run : _runs.values())
		{
			runs.add(run.saved());
		}
		return ClanQuests.encode(new ClanQuests.Book(runs, new HashMap<>(_questRetryAt)));
	}

	/**
	 * Puts back the runs saved before a restart: a run goes on where it was when its clan stands and all its members are still held on it (the caller sends
	 * the members of a run not put back to hunting). Called once the bots are loaded, before the first tick.
	 * @param text what {@link #encodeQuests} wrote
	 * @param bots the bots
	 */
	public void restoreQuests(String text, List<ColdBot> bots)
	{
		final ClanQuests.Book book = ClanQuests.decode(text);
		_questRetryAt.putAll(book.retryAt());
		final Map<Long, ColdBot> byId = new HashMap<>();
		for (ColdBot bot : bots)
		{
			byId.put(bot.getId(), bot);
		}
		for (ClanQuests.Saved saved : book.runs())
		{
			final List<Long> ids = new ArrayList<>();
			ids.add(saved.leader());
			ids.addAll(saved.at().keySet());
			final List<ColdBot> members = new ArrayList<>();
			boolean whole = ClanTable.getInstance().getClan(saved.clanId()) != null;
			for (long id : ids)
			{
				final ColdBot bot = byId.get(id);
				whole &= (bot != null) && ColdLife.CLAN_QUEST.equals(bot.getActivity());
				members.add(bot);
			}
			if (!whole)
			{
				LOGGER.warning("LivingPopulation: the saved clan quest of clan " + saved.clanId() + " lost a member or its clan; its members go back to hunting.");
				continue;
			}
			final QuestRun run = new QuestRun(saved.clanId(), saved.item(), members, saved.leaderAt(), saved.at(), saved.adena(), saved.seed(), saved.recoverMs(), saved.startAt(), saved.played(), saved.purses());
			_runs.put(run.clanId, run);
			LOGGER.info("LivingPopulation: clan " + saved.clanId() + " goes on with " + run.label + " (" + saved.played().size() + " fights played).");
		}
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
				if (!(_academyOf.containsKey(bot.getId()) && ClanRules.graduates(1, ClassPath.tier(bot.getClassId()))))
				{
					bot.getClanLife().left((int) bot.getClanId(), System.currentTimeMillis()); // it stays away from that clan for the rejoin wait (not a graduate: the server gives it none)
				}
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
				candidates.add(new ClanRules.Candidate(bot.getId(), bot.getLevel(), third, groundOf(bot.getZone())));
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
		/** @return how many more members the clan takes in all its pledges (main, academy, royal guards, orders of knights), up to the members it aims for */
		int room()
		{
			int room = 0;
			for (int type : pledgeOrder(clan))
			{
				room += pledgeRoom(clan, entry.roll().size(), type);
			}
			return Math.min(room, Math.max(0, entry.roll().size() - clan.getMembersCount()));
		}
	}

	/**
	 * @param clan a clan
	 * @return its pledges in the order a recruit fills them: the academy first (it pays the clan reputation when its members graduate), then the main
	 *         pledge, then the royal guards and orders of knights it has made
	 */
	private static List<Integer> pledgeOrder(Clan clan)
	{
		final List<Integer> types = new ArrayList<>();
		if (clan.getSubPledge(ClanRules.ACADEMY) != null)
		{
			types.add(ClanRules.ACADEMY);
		}
		types.add(ClanRules.MAIN);
		final List<Integer> units = new ArrayList<>();
		for (Clan.SubPledge unit : clan.getAllSubPledges())
		{
			if (unit.getId() != ClanRules.ACADEMY)
			{
				units.add(unit.getId());
			}
		}
		units.sort(null);
		types.addAll(units);
		return types;
	}

	/** @return how many more one pledge of the clan takes: up to its cap at the clan's level, and the clan all together up to the members it aims for */
	private static int pledgeRoom(Clan clan, int target, int type)
	{
		return ClanRules.unitRoom(target, clan.getMembersCount(), clan.getMaxNrOfMembers(type), clan.getSubPledgeMembersCount(type));
	}

	/** @return the pledge of the clan the bot joins (pledgeOrder: the academy only for a bot it may take), or null when none has room for it */
	private static Integer pledgeFor(ColdBot bot, ClanView view)
	{
		for (int type : pledgeOrder(view.clan()))
		{
			if ((pledgeRoom(view.clan(), view.entry().roll().size(), type) > 0) && ((type != ClanRules.ACADEMY) || ClanRules.mayJoinAcademy(bot.getLevel(), ClassPath.tier(bot.getClassId()))))
			{
				return type;
			}
		}
		return null;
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
	private double fit(ColdBot bot, ClanView view, ClanRules.Settings settings)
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
		final boolean sameZone = (bot.getZone() != null) && groundOf(bot.getZone()).equals(groundOf(view.leader().getZone())); // the same ground: its areas lie within a walk
		return ClanRules.fit(ClanRules.roleNeed(ClanRules.roleOf(ClassPath.gearClass(bot.getClassId(), bot.getId())), others), runs, sameZone, bot.getLevel() - view.leader().getLevel(), settings);
	}

	/**
	 * Phase 2 joining: a clanless bot that wants a clan this pass (by its sociability) looks at every living clan with room and joins
	 * the one that fits it best (the role it would fill, the clanmates it partied with, the leader's zone and level), when the fit is
	 * good enough. The best matches go first; a clan it left stays out of reach for the rejoin wait. It joins the clan's academy when the
	 * academy may take it and has room, else the main pledge, else a royal guard or an order of knights (pledgeFor), so a clan grows past
	 * its main pledge into the members its levels 6 to 8 need.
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
				final Integer pledge = (room.get(clanId) > 0) ? pledgeFor(match.bot(), view) : null;
				if ((pledge != null) && joinRecruited(match.bot(), view.clan(), pledge))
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

	/**
	 * @param clanId a clan
	 * @return the war stance it rolled when it was founded, or null when it is not a living clan
	 */
	public ClanRules.Stance stance(int clanId)
	{
		final ClanRules.Entry entry = _book.get(clanId);
		return (entry == null) ? null : entry.roll().stance();
	}

	/** @return the ids of the living clans */
	public List<Integer> livingClanIds()
	{
		final List<Integer> ids = new ArrayList<>();
		for (ClanRules.Entry entry : _book.entries())
		{
			ids.add(entry.clanId());
		}
		return ids;
	}

	/** @return whether the clan is one the director made (in the book), not a real player's */
	public boolean isLivingClan(int clanId)
	{
		return _book.get(clanId) != null;
	}

	/**
	 * A population reset: the living clans end with the bots that made them (see {@link #dissolveAll(ClanRules.Book)}). The clan quests,
	 * retry times, saved reputations and tithes still waiting for those clans go too. Called once every bot is gone.
	 * @return how many clans were dissolved
	 */
	public synchronized int dissolveAll()
	{
		_runs.clear();
		_questRetryAt.clear();
		_savedReputation.clear();
		_pending.drain();
		_questsDirty = true;
		return dissolveAll(_book);
	}

	/**
	 * Dissolves every clan in the book the server's way ({@link ClanTable#destroyClan}: its rows, warehouse, skills, sub-units, wars and
	 * siege registrations). A castle the clan holds goes back to no owner first, since destroyClan only zeroes its tax. Each entry, with
	 * its goals and log, leaves the book. A real player's clan that bots joined is not in the book and is left alone; a real player who
	 * joined a living clan loses that clan with it.
	 * @param book the running director's book, or the one read from its file while clans are off
	 * @return how many clans were dissolved
	 */
	public static int dissolveAll(ClanRules.Book book)
	{
		int dissolved = 0;
		for (ClanRules.Entry entry : book.entries())
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			if (clan != null)
			{
				final Castle castle = (clan.getCastleId() > 0) ? CastleManager.getInstance().getCastleById(clan.getCastleId()) : null;
				if (castle != null)
				{
					try
					{
						castle.removeOwner(clan);
					}
					catch (Exception e)
					{
						LOGGER.log(Level.WARNING, "LivingPopulation: could not free " + castle.getName() + " from clan " + clan.getName() + ": " + e.getMessage(), e);
					}
				}
				ClanTable.getInstance().destroyClan(clan.getId());
				LOGGER.info("LivingPopulation: dissolved living clan " + clan.getName() + ((castle != null) ? (" and freed " + castle.getName()) : "") + " (population reset).");
				dissolved++;
			}
			book.remove(entry.clanId());
		}
		return dissolved;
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
	static Player live(ColdBot bot)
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
	 * The living clans that would take this player now (a clan ask in shout, FPC-426): room, the server's rules ({@link ClanRules#playerRefusal}), no
	 * wait after a no, and nothing the clan holds against the player (a grudge or lies, Phase 6). The leader still decides by its roll when asked.
	 * @param player the player
	 * @return the clan ids
	 */
	public List<Integer> wouldTake(Player player)
	{
		final List<Integer> ids = new ArrayList<>();
		final long now = System.currentTimeMillis();
		final ClanGrudges.Settings grudgeRules = ClanGrudges.settings();
		for (ClanRules.Entry entry : _book.entries())
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			if ((clan == null) || (_book.refusedUntil(player.getObjectId(), clan.getId(), now) > 0L))
			{
				continue;
			}
			if (ClanRules.playerRefusal(player.getLevel(), player.getClanId(), player.getClanJoinExpiryTime(), clan.getSubPledgeMembersCount(0), memberCap(clan), clan.getCharPenaltyExpiryTime(), now, SETTINGS) != null)
			{
				continue;
			}
			final ClanGrudges.Temper temper = grudgeRules.temper(entry.roll().stance());
			if (ClanGrudges.refusesHurter(temper, _book.grudges().towardPlayer(clan.getId(), player.getObjectId(), temper, now), grudgeRules.hurterRefuseAt(), player.getLevel() >= averageLevel(clan)) || (_book.grudges().lies(clan.getId(), player.getObjectId(), now, (long) (grudgeRules.lieDays() * ClanGrudges.DAY_MS)) >= grudgeRules.liarAt()))
			{
				continue;
			}
			ids.add(clan.getId());
		}
		return ids;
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
		// What the leader remembers of this player (FPC-414): a player it resents is turned down, trust adds to the yes.
		final Relationships.Memory memory = leader.getRelationships().memory(player.getObjectId(), now);
		final RelationRules.Settings relationRules = RelationRules.settings();
		String rule = (waitUntil > 0L) ? ("I already gave you my answer. Ask again in " + Math.max(1L, (waitUntil - now + 59_999L) / 60_000L) + " minute(s).") : ClanRules.playerRefusal(player.getLevel(), player.getClanId(), player.getClanJoinExpiryTime(), clan.getSubPledgeMembersCount(0), memberCap(clan), clan.getCharPenaltyExpiryTime(), now, settings);
		if ((rule == null) && RelationRules.refuses(memory, relationRules))
		{
			rule = RelationRules.clanRefusal(leader.getTraits(), _random);
		}
		if (rule == null)
		{
			// What the clan as a whole holds against the player (Phase 6): a player who hurt its members, or lied about it in shout, is turned down.
			final ClanGrudges.Settings grudgeRules = ClanGrudges.settings();
			final ClanGrudges.Temper temper = grudgeRules.temper(stance(clan.getId()));
			final double grudge = _book.grudges().towardPlayer(clan.getId(), player.getObjectId(), temper, now);
			if (ClanGrudges.refusesHurter(temper, grudge, grudgeRules.hurterRefuseAt(), player.getLevel() >= averageLevel(clan)))
			{
				rule = RelationRules.clanRefusal(leader.getTraits(), _random);
			}
			else if (_book.grudges().lies(clan.getId(), player.getObjectId(), now, (long) (grudgeRules.lieDays() * ClanGrudges.DAY_MS)) >= grudgeRules.liarAt())
			{
				rule = "We don't take people who lie about us.";
			}
		}
		final String answer = rule;
		boolean yes = false;
		if (rule == null)
		{
			final List<ClanRules.ClanRole> roles = new ArrayList<>();
			for (ClanMember member : clan.getMembers())
			{
				roles.add(ClanRules.roleOf(member.getClassId()));
			}
			final boolean fills = ClanRules.roleNeed(ClanRules.roleOf(player.getPlayerClass().getId()), roles) >= 1.0;
			yes = _random.nextDouble() < RelationRules.withTrust(ClanRules.playerJoinChance(fills, leader.getTraits().sociability(), settings), memory, relationRules);
		}
		final boolean accepted = yes;
		ThreadPool.schedule(() ->
		{
			try
			{
				answerPlayer(player, clan, leader, answer, accepted);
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

	/** @return the average level of the clan's members (0 for none) */
	private static int averageLevel(Clan clan)
	{
		int sum = 0;
		int count = 0;
		for (ClanMember member : clan.getMembers())
		{
			sum += member.getLevel();
			count++;
		}
		return (count == 0) ? 0 : sum / count;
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
					sb.append(",\"progress\":").append(goal.progress()).append(",\"need\":").append(goal.need()).append(",\"budget\":").append(goal.allowance()).append(",\"spent\":").append(goal.spent());
					// What the goal waits on and whether it buys with its budget at all (FPC-439): a level paid in SP and adena, and a raid, buy nothing.
					final ClanRules.Cost cost = (goal.kind() == ClanGoals.Kind.LEVEL) ? ClanRules.levelCost(clan.getLevel()) : null;
					sb.append(",\"spends\":").append((goal.kind() == ClanGoals.Kind.GEAR) || (goal.kind() == ClanGoals.Kind.CRAFT) || ((cost != null) && (cost.item() != 0)));
					if (cost != null)
					{
						final StringBuilder waits = new StringBuilder("the level-up takes");
						if (cost.sp() > 0L)
						{
							waits.append(' ').append(DecisionLog.num(cost.sp())).append(" SP from the leader");
							if (leaderBot != null)
							{
								waits.append(" (has ").append(DecisionLog.num(leaderBot.getSp())).append(')');
							}
						}
						if (cost.adena() > 0L)
						{
							waits.append((cost.sp() > 0L) ? " and " : " ").append(DecisionLog.num(cost.adena())).append(" adena from the treasury");
						}
						if (cost.item() != 0)
						{
							waits.append((cost.sp() > 0L) ? " and " : " ").append("a ").append(ClanGoalDirector.name(cost.item()));
						}
						sb.append(",\"waits\":").append(ColdBotStatus.quote(waits.toString()));
					}
					else if (goal.kind() == ClanGoals.Kind.RAID)
					{
						sb.append(",\"waits\":").append(ColdBotStatus.quote("waits for a party of members in range of the boss"));
					}
					sb.append('}');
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
	static boolean stillLive(ColdBot bot, Player player)
	{
		return bot.isHotLock() && (PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId()) == player) && (World.getInstance().getPlayer(player.getObjectId()) == player);
	}

	/** Adds the bot to the clan's main pledge ({@link #join(ColdBot, Clan, int, int, int)} with the bot's row). */
	public boolean join(ColdBot bot, Clan clan)
	{
		return join(bot, clan, ClanRules.MAIN, bot.getLevel(), ClassPath.tier(bot.getClassId()));
	}

	/**
	 * Adds the bot to a pledge of the clan as the server does for a joining character (RequestAnswerJoinPledge.java:84-98): the member list of
	 * the clan and the character row (its pledge type, power grade, and for the academy the level it joined at). The caps and the academy's rule are
	 * the server's (Clan.java:2274, 2283).
	 * @param bot the bot, cold or hot
	 * @param clan the clan
	 * @param pledgeType the pledge it joins ({@link ClanRules#MAIN}, the academy, a royal guard or an order of knights the clan has)
	 * @param level its level (a hot bot's live one)
	 * @param classTier its class changes made (a hot bot's live class)
	 * @return whether it joined
	 */
	private boolean join(ColdBot bot, Clan clan, int pledgeType, int level, int classTier)
	{
		if (((pledgeType != ClanRules.MAIN) && (clan.getSubPledge(pledgeType) == null)) || ((pledgeType == ClanRules.ACADEMY) && !ClanRules.mayJoinAcademy(level, classTier)))
		{
			return false;
		}
		final int charId = characterOf(bot);
		final int[] look = (charId == 0) ? null : appearance(charId);
		if (look == null)
		{
			return false;
		}
		final boolean academy = pledgeType == ClanRules.ACADEMY;
		synchronized (clan) // the cap check and the roster add together, against a player's admission (answerPlayer) taking the last place
		{
			final int cap = (pledgeType == ClanRules.MAIN) ? memberCap(clan) : clan.getMaxNrOfMembers(pledgeType);
			final ClanRules.Entry entry = _book.get(clan.getId());
			if ((clan.getSubPledgeMembersCount(pledgeType) >= cap) || ((entry != null) && (clan.getMembersCount() >= entry.roll().size())) || !store(charId, clan.getId(), academy ? ClanRules.ACADEMY_GRADE : MEMBER_GRADE, pledgeType, academy ? level : 0))
			{
				return false;
			}
			final ClanMember member = new ClanMember(clan, bot.getName(), bot.getLevel(), bot.getClassId(), charId, look[0] != 0, look[1]); // the public way to put an offline member in the roster
			if (pledgeType != ClanRules.MAIN)
			{
				member.setPledgeType(pledgeType); // its roster entry (the row holds it already)
			}
			clan.addBotMember(member);
		}
		bot.setClanId(clan.getId());
		bot.getClanLife().joined(System.currentTimeMillis());
		bot.getDecisions().add(System.currentTimeMillis(), null, "Joined the clan " + clan.getName() + (academy ? " as an academy member" : (pledgeType != ClanRules.MAIN) ? (" in its " + clan.getSubPledge(pledgeType).getName()) : ""));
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
	private boolean joinRecruited(ColdBot bot, Clan clan, int pledgeType)
	{
		final Player player = live(bot);
		if (player == null)
		{
			return join(bot, clan, pledgeType, bot.getLevel(), ClassPath.tier(bot.getClassId()));
		}
		if (_inFlight.putIfAbsent(bot.getId(), JOINING) != null)
		{
			return false;
		}
		ThreadPool.execute(() -> joinHot(bot, player, clan, pledgeType));
		return true; // counted against this pass's joins; the game thread may still skip it
	}

	/**
	 * The hot join on the game thread, only while the character is still the bot's live one and the clan still stands: its live character takes the
	 * pledge type, power grade and academy level as RequestAnswerJoinPledge sets them (lines 84-91), so the server's own graduation runs at its class change.
	 */
	private void joinHot(ColdBot bot, Player player, Clan clan, int pledgeType)
	{
		try
		{
			synchronized (bot)
			{
				synchronized (this) // against answerInvite joining it to another clan at the same moment
				{
					if (!stillLive(bot, player) || (bot.getClanId() != 0L) || (ClanTable.getInstance().getClan(clan.getId()) != clan) || !join(bot, clan, pledgeType, player.getLevel(), player.getPlayerClass().level()))
					{
						return; // cooled, already in a clan, the clan is gone, or no room: a later pass decides again
					}
					player.setPledgeType(pledgeType);
					if (pledgeType == ClanRules.ACADEMY)
					{
						player.setPowerGrade(ClanRules.ACADEMY_GRADE);
						player.setLvlJoinedAcademy(player.getLevel());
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
	 * A real player's clan invited a hot bot: it joins the unit it was invited to when the roll says yes (the same MANUAL chance as a party invite)
	 * and that unit has room. Runs on the thread that answers, after the delay.
	 */
	public synchronized void answerInvite(ColdBot bot, Player inviter, Player player, int clanId, int pledgeType, boolean accept)
	{
		// Checked again at the answer, as the server does when a player accepts (RequestAnswerJoinPledge): the clan that invited still
		// stands and the inviter is still in it, the character is still the bot's live one, and the server's join rules still allow it.
		final Clan clan = ClanTable.getInstance().getClan(clanId);
		final boolean valid = (clan != null) && inviter.isOnline() && (inviter.getClan() == clan) && stillLive(bot, player) && clan.checkClanJoinCondition(inviter, player, pledgeType);
		if (accept && valid && (bot.getClanId() == 0L) && join(bot, clan, pledgeType, player.getLevel(), player.getPlayerClass().level())) // a second clan's invite answered in the same moment finds it taken
		{
			// The live character takes the unit as RequestAnswerJoinPledge sets it (lines 84-91), as joinHot does.
			player.setPledgeType(pledgeType);
			if (pledgeType == ClanRules.ACADEMY)
			{
				player.setPowerGrade(ClanRules.ACADEMY_GRADE);
				player.setLvlJoinedAcademy(player.getLevel());
			}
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

	/** @return by character id, the living characters' {clan id, join penalty end, create penalty end, level it joined an academy at} */
	private Map<Long, long[]> characterRows()
	{
		final Map<Long, long[]> rows = new HashMap<>();
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT charId, clanid, clan_join_expiry_time, clan_create_expiry_time, lvl_joined_academy FROM characters WHERE account_name=?"))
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
						rs.getLong(4),
						rs.getLong(5)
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

	/** Writes the membership of a new member or leader (no pledge type, no academy level). */
	private static boolean store(int charId, int clanId, int powerGrade)
	{
		return store(charId, clanId, powerGrade, ClanRules.MAIN, 0);
	}

	/** Writes the membership the way {@code Player.storeMe} would for a character that is not loaded (Player.java:371: clanid, power_grade, subpledge, lvl_joined_academy). */
	private static boolean store(int charId, int clanId, int powerGrade, int pledgeType, int lvlJoinedAcademy)
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("UPDATE characters SET clanid=?, power_grade=?, subpledge=?, lvl_joined_academy=? WHERE charId=? AND account_name=?"))
		{
			ps.setInt(1, clanId);
			ps.setInt(2, powerGrade);
			ps.setInt(3, pledgeType);
			ps.setInt(4, lvlJoinedAcademy);
			ps.setInt(5, charId);
			ps.setString(6, ColdBotDao.LIVINGPOP_ACCOUNT);
			return ps.executeUpdate() == 1;
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not store the clan of character " + charId + ": " + e.getMessage(), e);
			return false;
		}
	}
}
