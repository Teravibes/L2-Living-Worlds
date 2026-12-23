/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.ConfigReader;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.data.xml.ClassListData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.managers.PhantomPartyManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Attackable;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.player.ClassInfoHolder;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.clan.ClanAccess;
import org.l2jmobius.gameserver.model.clan.ClanMember;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;

/**
 * The clan desk (FPC-753 to FPC-758): the "My Clan" Community Board tab for a real player's clan with living bots in it, and what runs
 * behind it. The page is drawn by {@link ClanDeskBoard}; the rules it keeps are in {@link PlayerClanRules}. Here: the roster, the party and
 * raid buttons, recruiting, the warehouse setting and Give, the clan goals the clan pass works ({@link ClanGoalDirector}), the raid loot
 * rule (a hook in the server's drop code), and the file the leaders' choices are kept in, so they survive a restart.
 */
public final class LivingClanDesk implements ClanDeskBoard.Host, ClanGoalDirector.PlayerClanGoals
{
	private static final Logger LOGGER = Logger.getLogger(LivingClanDesk.class.getName());

	/** What the desk needs from the population. */
	interface Host
	{
		List<ColdBot> bots();

		ColdBot botById(long id);

		/** @return the cold world, or null before the population runs */
		ColdLife.Context life();

		/** @return the population's thread, or null when it is off */
		ScheduledExecutorService executor();

		/** @return the living clans, or null when they are off */
		LivingClans clans();

		LivingPopulationPlayerParties parties();

		boolean onPartyInvite(Player owner, String name);

		boolean resents(ColdBot bot, Player player);

		void whisper(Player player, String botName, String text);

		WantedList wanted();

		/** @return the desk's file, next to the population snapshot */
		Path file();
	}

	/**
	 * clans.ini settings of the clan desk.
	 * @param on PlayerClanDesk: the tab and everything behind it
	 * @param share PlayerClanShareGear: a clan's gear sharing until its leader sets it
	 * @param loot PlayerClanRaidLoot: a clan's raid loot rule until its leader sets it
	 * @param treasuryPercent PlayerClanGoalTreasuryPercent: the most of the treasury one goal spends in one clan pass
	 * @param recruitWaitMs PlayerClanRecruitWaitHours: how long a bot that was asked to join is not asked again
	 * @param raidRange PlayerClanRaidLootRange: how near the boss a raider counts for the loot rule's majority
	 * @param chatRecruit PlayerClanChatRecruit: bots answer a player's clan recruiting in shout and trade chat and a whispered invite (FPC-760)
	 * @param recruitOffers PlayerClanRecruitOffers: the most bots that whisper an offer to one recruiting line
	 * @param adGapMs PlayerClanRecruitAdMinutes: a clan's recruiting lines in this long after one bots answered get no new answers
	 */
	public record Settings(boolean on, boolean share, PlayerClanRules.LootMode loot, double treasuryPercent, long recruitWaitMs, int raidRange, boolean chatRecruit, int recruitOffers, long adGapMs)
	{
		public static final Settings DEFAULTS = new Settings(true, false, PlayerClanRules.LootMode.RETAIL, 20.0, TimeUnit.HOURS.toMillis(24), 3000, true, 3, TimeUnit.MINUTES.toMillis(10));

		/** @return the settings in clans.ini, each key missing at its default */
		static Settings read(ConfigReader c)
		{
			final Settings d = DEFAULTS;
			return new Settings(c.getBoolean("PlayerClanDesk", d.on()), c.getBoolean("PlayerClanShareGear", d.share()), PlayerClanRules.LootMode.of(c.getString("PlayerClanRaidLoot", d.loot().name())), Math.max(0.0, Math.min(100.0, c.getDouble("PlayerClanGoalTreasuryPercent", d.treasuryPercent()))), TimeUnit.MINUTES.toMillis(Math.max(0L, Math.round(c.getDouble("PlayerClanRecruitWaitHours", 24.0) * 60.0))), Math.max(500, c.getInt("PlayerClanRaidLootRange", d.raidRange())), c.getBoolean("PlayerClanChatRecruit", d.chatRecruit()), Math.max(0, Math.min(10, c.getInt("PlayerClanRecruitOffers", d.recruitOffers()))), TimeUnit.MINUTES.toMillis(Math.max(0L, c.getLong("PlayerClanRecruitAdMinutes", 10L))));
		}
	}

	/** The settings, read with the clan settings (clans.ini). */
	static volatile Settings SETTINGS = Settings.DEFAULTS;

	/** The desk while the living clans run. */
	static volatile LivingClanDesk ACTIVE;

	/** A clan goal's farm want is posted by its clan: wantedBy below this, so it never matches a bot, a player or the server's own. */
	private static final long CLAN_WANT = -(1L << 32);

	/** The levels around the player's own that the Recruit page's "near my level" keeps. */
	private static final int NEAR_LEVELS = 5;

	/** The town a goal's farm want is posted in (the want only steers the clan's hunters; what they bring goes to the clan warehouse). */
	private static final String WANT_TOWN = GearCrafting.C_TOWN;

	private static final long LINEUP_RETRY_MS = 5_000L;
	private static final int LINEUP_TRIES = 24;

	private final Host _host;
	private final PlayerClanRules.Book _book = new PlayerClanRules.Book();
	private final Map<String, String> _states = new ConcurrentHashMap<>();
	private final Map<Long, Long> _asked = new ConcurrentHashMap<>(); // bot id to when a clan last asked it to join (real time): it is not asked again for a while

	LivingClanDesk(Host host)
	{
		_host = host;
	}

	// ===== Life =====

	/** Reads the leaders' choices and puts the desk in place. */
	void start()
	{
		final Path file = _host.file();
		try
		{
			if (Files.exists(file))
			{
				_book.decode(Files.readAllLines(file, StandardCharsets.UTF_8));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the clan desk file " + file + "; clans start with their default settings: " + e.getMessage(), e);
		}
		ACTIVE = this;
		ClanGoalDirector.PLAYER = this;
		LivingClanWarehouse.PLAYER_SHARE = clanId -> (ACTIVE == this) && on() && _book.settings(clanId, defaults()).share();
	}

	/** Saves and takes the desk down. */
	void stop()
	{
		save();
		if (ACTIVE == this)
		{
			ACTIVE = null;
			ClanGoalDirector.PLAYER = null;
			LivingClanWarehouse.PLAYER_SHARE = clanId -> false;
		}
	}

	/** Writes the file when something changed (atomic: a crash never leaves half a file). */
	synchronized void save()
	{
		if (!_book.dirty())
		{
			return;
		}
		final Path file = _host.file();
		final List<String> lines = _book.encodeForSave(); // taken as saved now: a change from here on stays dirty for the next save (FPC-812)
		try
		{
			final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.write(temp, lines, StandardCharsets.UTF_8);
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		}
		catch (Exception e)
		{
			_book.unsaved();
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the clan desk file " + file + ": " + e.getMessage(), e);
		}
	}

	private static PlayerClanRules.Settings defaults()
	{
		final Settings s = SETTINGS;
		return new PlayerClanRules.Settings(s.loot(), s.share());
	}

	// ===== The board =====

	/**
	 * The Community Board page.
	 * @param player the player looking
	 * @param args what follows the board command: a view, or "act ..." for a button
	 * @return the page
	 */
	String board(Player player, String args)
	{
		final boolean classic = (player.getClient() != null) && (player.getClient().getProtocolProfile() == ProtocolProfile.CLASSIC_110);
		return ClanDeskBoard.forClient(boardPage(player, args), classic);
	}

	private String boardPage(Player player, String args)
	{
		final String text = (args == null) ? "" : args.trim();
		if (!text.startsWith("act "))
		{
			return ClanDeskBoard.page(this, player.getObjectId(), ClanDeskBoard.parse(text), null);
		}
		final String[] part = text.substring(4).trim().split("\\s+");
		final String verb = part[0];
		try
		{
			switch (verb)
			{
				case "party":
				case "raid":
				case "kickask":
				case "kick":
				case "recruit":
				{
					final long botId = Long.parseLong(part[1]);
					final ClanDeskBoard.View view = ClanDeskBoard.parse(rest(part, 2));
					if (verb.equals("kickask"))
					{
						final ColdBot bot = clanBot(player, botId);
						return (bot == null) ? ClanDeskBoard.page(this, player.getObjectId(), view, "That bot is not in your clan.") : ClanDeskBoard.page(this, player.getObjectId(), view, null, ClanDeskBoard.kickAsk(bot.getName(), botId, view));
					}
					final String notice = verb.equals("party") ? party(player, botId) : verb.equals("raid") ? raid(player, botId) : verb.equals("kick") ? kick(player, botId) : recruit(player, botId);
					return ClanDeskBoard.page(this, player.getObjectId(), view, notice);
				}
				case "give":
				{
					final ClanDeskBoard.View view = ClanDeskBoard.parse(rest(part, 3));
					return ClanDeskBoard.page(this, player.getObjectId(), view, give(player, Integer.parseInt(part[1]), Long.parseLong(part[2])));
				}
				case "clanparty":
				case "anyparty":
				case "order":
				case "dismiss":
				case "save":
				case "restore":
				{
					return ClanDeskBoard.page(this, player.getObjectId(), new ClanDeskBoard.View(ClanDeskBoard.PARTIES, 0, true, 0, 0L), parties(player, verb, part));
				}
				case "share":
				{
					return ClanDeskBoard.page(this, player.getObjectId(), new ClanDeskBoard.View(ClanDeskBoard.WAREHOUSE, 0, true, 0, 0L), share(player, "1".equals(part[1])));
				}
				case "goal":
				case "goalpause":
				case "goalcancel":
				{
					return ClanDeskBoard.page(this, player.getObjectId(), new ClanDeskBoard.View(ClanDeskBoard.GOALS, 0, true, 0, 0L), goal(player, verb, text.substring(4).trim().substring(verb.length()).trim()));
				}
				case "tithe":
				{
					return ClanDeskBoard.page(this, player.getObjectId(), new ClanDeskBoard.View(ClanDeskBoard.WAREHOUSE, 0, true, 0, 0L), tithe(player, part[1]));
				}
				case "loot":
				{
					return ClanDeskBoard.page(this, player.getObjectId(), new ClanDeskBoard.View(ClanDeskBoard.LOOT, 0, true, 0, 0L), loot(player, part[1]));
				}
				default:
				{
					return ClanDeskBoard.page(this, player.getObjectId(), ClanDeskBoard.parse(""), null);
				}
			}
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.FINE, "LivingPopulation: clan desk button \"" + text + "\" of " + player.getName() + " failed: " + e.getMessage(), e);
			return ClanDeskBoard.page(this, player.getObjectId(), ClanDeskBoard.parse(""), "That did not work. Try again.");
		}
	}

	private static String rest(String[] part, int from)
	{
		final StringBuilder sb = new StringBuilder();
		for (int i = from; i < part.length; i++)
		{
			sb.append((i > from) ? " " : "").append(part[i]);
		}
		return sb.toString();
	}

	/** @return the player's clan when the desk may manage it (a real player's clan, not a living one), or null */
	private Clan clanOf(Player player)
	{
		final Clan clan = (player == null) ? null : player.getClan();
		final LivingClans clans = _host.clans();
		return ((clan == null) || (clans == null) || clans.isLivingClan(clan.getId())) ? null : clan;
	}

	/** @return the bot when it is a member of the player's clan, or null */
	private ColdBot clanBot(Player player, long botId)
	{
		final Clan clan = clanOf(player);
		final ColdBot bot = (clan == null) ? null : _host.botById(botId);
		return ((bot != null) && (bot.getClanId() == clan.getId())) ? bot : null;
	}

	private static Player live(ColdBot bot)
	{
		return PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
	}

	private static boolean leads(Player player, Clan clan)
	{
		return clan.getLeaderId() == player.getObjectId();
	}

	// ===== ClanDeskBoard.Host =====

	@Override
	public ClanDeskBoard.ClanInfo info(int playerId)
	{
		final Player player = World.getInstance().getPlayer(playerId);
		final Clan clan = (player == null) ? null : player.getClan();
		if (clan == null)
		{
			return null;
		}
		final boolean ours = clanOf(player) != null; // a living clan's own bots are run by the clan itself, not from the desk
		int bots = 0;
		for (ColdBot bot : _host.bots())
		{
			if (bot.getClanId() == clan.getId())
			{
				bots++;
			}
		}
		final int room = Math.max(0, clan.getMaxNrOfMembers(0) - clan.getSubPledgeMembersCount(0));
		return new ClanDeskBoard.ClanInfo(clan.getName(), clan.getLevel(), bots, Math.max(0, clan.getMembersCount() - bots), clan.getWarehouse().getAdena(), ours && leads(player, clan), ours && player.hasAccess(ClanAccess.INVITE_MEMBER), ours && player.hasAccess(ClanAccess.REMOVE_MEMBER), ours && player.hasAccess(ClanAccess.ACCESS_WAREHOUSE), room);
	}

	@Override
	public List<ClanDeskBoard.Member> members(int playerId)
	{
		final Player player = World.getInstance().getPlayer(playerId);
		final Clan clan = (player == null) ? null : player.getClan();
		final List<ClanDeskBoard.Member> members = new ArrayList<>();
		if (clan == null)
		{
			return members;
		}
		final Set<Integer> partied = partied(player);
		for (ColdBot bot : _host.bots())
		{
			if (bot.getClanId() == clan.getId())
			{
				members.add(member(bot, partied));
			}
		}
		members.sort(Comparator.comparingInt(ClanDeskBoard.Member::level).reversed().thenComparing(ClanDeskBoard.Member::name));
		return members;
	}

	/** @return the object ids of the characters in the player's own party and allied parties */
	private static Set<Integer> partied(Player player)
	{
		final Set<Integer> ids = new HashSet<>();
		if (player.isInParty())
		{
			for (Player member : player.getParty().getMembers())
			{
				ids.add(member.getObjectId());
			}
		}
		final PhantomPartyManager parties = PhantomPartyManager.getInstance();
		for (PhantomPartyManager.AlliedGroup group : parties.alliedGroups(player))
		{
			for (Player member : parties.alliedMembers(player, group))
			{
				ids.add(member.getObjectId());
			}
		}
		return ids;
	}

	private ClanDeskBoard.Member member(ColdBot bot, Set<Integer> partied)
	{
		final Player live = live(bot);
		final int classId = (live != null) ? live.getPlayerClass().getId() : bot.getClassId();
		final int level = (live != null) ? live.getLevel() : bot.getLevel();
		return new ClanDeskBoard.Member(bot.getId(), bot.getName(), className(classId), level, role(bot), doing(bot, live), live != null, (live != null) && partied.contains(live.getObjectId()));
	}

	/** @return the bot's role as the page names it, by the class at the end of its path */
	private static String role(ColdBot bot)
	{
		return PlayerClanRules.roleLabel(ClanRules.roleOf(ClassPath.gearClass(bot.getClassId(), bot.getId())).name());
	}

	private static String className(int classId)
	{
		final ClassInfoHolder info = ClassListData.getInstance().getClass(classId);
		return (info == null) ? ("Class " + classId) : info.getClassName();
	}

	/** @return what the bot is doing, in plain words */
	static String doing(ColdBot bot, Player live)
	{
		if (live != null)
		{
			if (live.isDead())
			{
				return "Dead";
			}
			return live.isInParty() ? "In a party" : "In the world";
		}
		final String activity = bot.getActivity();
		final String zone = bot.getZone();
		final String town = bot.getTown();
		if (activity == null)
		{
			return "Out of the world";
		}
		switch (activity)
		{
			case ColdLife.HUNTING:
				return (zone == null) ? "Hunting" : ("Hunting in " + zone);
			case ColdLife.TO_ZONE:
				return (zone == null) ? "On the road" : ("Heading to " + zone);
			case ColdLife.IN_TOWN:
				return (town == null) ? "In town" : ("In " + town);
			case ColdLife.TO_TOWN:
			case ColdLife.WALKING_TO_TOWN:
				return "Going to town";
			case ColdLife.RESTING:
				return "Resting";
			case ColdLife.DEAD:
				return "Dead";
			case ColdLife.AFK:
				return "Away";
			case ColdLife.RAIDING:
				return "Raiding";
			case ColdLife.SIEGING:
				return "At a siege";
			case ColdLife.FISHING:
				return "Fishing";
			case ColdLife.CRAFTING:
			case ColdLife.GEAR_CRAFT:
				return "Crafting";
			case ColdLife.CLASS_MASTER:
			case ColdLife.VILLAGE_MASTER:
				return "Changing class";
			case ColdLife.CLAN_QUEST:
				return "On a clan quest";
			default:
				final String words = activity.replace('_', ' ');
				return words.isEmpty() ? words : (Character.toUpperCase(words.charAt(0)) + words.substring(1));
		}
	}

	@Override
	public ClanDeskBoard.MemberCard card(int playerId, long botId)
	{
		final Player player = World.getInstance().getPlayer(playerId);
		final Clan clan = (player == null) ? null : player.getClan();
		final ColdBot bot = (clan == null) ? null : _host.botById(botId);
		if ((bot == null) || (bot.getClanId() != clan.getId()))
		{
			return null;
		}
		final Player live = live(bot);
		final Map<LivingGear.Slot, Integer> worn = (live != null) ? PhantomManager.getInstance().livingGearOf(live) : LivingGear.decode(bot.getGear());
		final List<ClanDeskBoard.Worn> pieces = new ArrayList<>();
		if (worn != null)
		{
			for (Map.Entry<LivingGear.Slot, Integer> entry : worn.entrySet())
			{
				if ((entry.getValue() != null) && (entry.getValue() > 0))
				{
					pieces.add(new ClanDeskBoard.Worn(entry.getKey().label(), entry.getValue(), bot.getEnchant(entry.getValue())));
				}
			}
		}
		final List<Integer> upgrades = new ArrayList<>();
		final ColdLife.Context life = _host.life();
		if ((life != null) && (live == null))
		{
			final Set<Integer> seen = new HashSet<>();
			for (Item item : clan.getWarehouse().getItems())
			{
				if (!item.isStackable() && item.isEquipable() && seen.add(item.getId()) && (ColdLife.wearGain(bot, item.getId(), life) > 0))
				{
					upgrades.add(item.getId());
				}
			}
		}
		return new ClanDeskBoard.MemberCard(member(bot, partied(player)), pieces, upgrades, (live != null) ? live.getAdena() : bot.getAdena());
	}

	@Override
	public ClanDeskBoard.PartyView parties(int playerId)
	{
		final Player player = World.getInstance().getPlayer(playerId);
		final List<ClanDeskBoard.PartyRow> rows = new ArrayList<>();
		if (player == null)
		{
			return new ClanDeskBoard.PartyView(rows, null, false);
		}
		if (player.isInParty())
		{
			final List<ClanDeskBoard.Line> lines = new ArrayList<>();
			for (Player member : player.getParty().getMembers())
			{
				lines.add(line(member));
			}
			rows.add(new ClanDeskBoard.PartyRow(0, "Your party", lines));
		}
		final PhantomPartyManager manager = PhantomPartyManager.getInstance();
		for (PhantomPartyManager.AlliedGroup group : manager.alliedGroups(player))
		{
			final List<ClanDeskBoard.Line> lines = new ArrayList<>();
			for (Player member : manager.alliedMembers(player, group))
			{
				lines.add(line(member));
			}
			rows.add(new ClanDeskBoard.PartyRow(group.number(), "Allied party " + group.number() + (group.living() ? "" : " (phantoms)"), lines));
		}
		final PlayerClanRules.Lineup lineup = _book.lineup(playerId);
		return new ClanDeskBoard.PartyView(rows, (lineup == null) ? null : lineupText(lineup), player.isInParty() && player.getParty().isLeader(player));
	}

	private static ClanDeskBoard.Line line(Player member)
	{
		final int hp = (member.getMaxHp() <= 0) ? 0 : (int) Math.round((100.0 * member.getCurrentHp()) / member.getMaxHp());
		return new ClanDeskBoard.Line(member.getName(), className(member.getPlayerClass().getId()), member.getLevel(), hp, member.isDead());
	}

	private String lineupText(PlayerClanRules.Lineup lineup)
	{
		final List<String> parts = new ArrayList<>();
		if (!lineup.main().isEmpty())
		{
			parts.add("your party " + names(lineup.main()));
		}
		for (int i = 0; i < lineup.allied().size(); i++)
		{
			parts.add("allied " + (i + 1) + " " + names(lineup.allied().get(i)));
		}
		return lineup.size() + " bots: " + String.join("; ", parts);
	}

	private String names(List<Long> ids)
	{
		final List<String> names = new ArrayList<>();
		for (long id : ids)
		{
			final ColdBot bot = _host.botById(id);
			if (bot != null)
			{
				names.add(bot.getName());
			}
		}
		return String.join(", ", names);
	}

	@Override
	public List<ClanDeskBoard.Member> recruits(int playerId, int role, boolean near)
	{
		final Player player = World.getInstance().getPlayer(playerId);
		final Clan clan = clanOf(player);
		final List<ClanDeskBoard.Member> found = new ArrayList<>();
		if (clan == null)
		{
			return found;
		}
		final String wanted = (role <= 0) ? null : ClanDeskBoard.ROLES[Math.min(role, ClanDeskBoard.ROLES.length - 1)];
		final Set<Integer> partied = Set.of();
		for (ColdBot bot : _host.bots())
		{
			if ((recruitRefusal(bot, player, clan, true) != null) || (near && (Math.abs(bot.getLevel() - player.getLevel()) > NEAR_LEVELS)))
			{
				continue;
			}
			final ClanDeskBoard.Member member = member(bot, partied);
			if ((wanted == null) || wanted.equals(member.role()))
			{
				found.add(member);
			}
		}
		found.sort(Comparator.comparingInt((ClanDeskBoard.Member m) -> Math.abs(m.level() - player.getLevel())).thenComparing(ClanDeskBoard.Member::name));
		return found;
	}

	/**
	 * @param asking whether the player asks it (then a bot the clan asked lately is refused; not for the yes to a bot's own offer)
	 * @return why the bot cannot be asked to join the player's clan, or null when it may
	 */
	private String recruitRefusal(ColdBot bot, Player player, Clan clan, boolean asking)
	{
		if ((bot.getClanId() != 0L) || !LivingClans.usable(bot) || ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()))
		{
			return "it does not take clan invites";
		}
		final long now = LivingClock.now();
		final ClanLife life = bot.getClanLife();
		if (life.staysAway(clan.getId(), now, LivingClans.settings().rejoinWaitMs()))
		{
			return "it left your clan lately";
		}
		if ((life.leftAt() > 0L) && (now < (life.leftAt() + TimeUnit.DAYS.toMillis(PlayerConfig.ALT_CLAN_JOIN_DAYS))))
		{
			return "it left a clan lately and must wait to join another";
		}
		if (_host.resents(bot, player))
		{
			return "it wants nothing to do with you";
		}
		final Long asked = asking ? _asked.get(bot.getId()) : null;
		if ((asked != null) && ((System.currentTimeMillis() - asked) < SETTINGS.recruitWaitMs()))
		{
			return "your clan asked it lately";
		}
		return null;
	}

	@Override
	public List<ClanDeskBoard.Piece> pieces(int playerId)
	{
		final Player player = World.getInstance().getPlayer(playerId);
		final Clan clan = clanOf(player);
		final List<ClanDeskBoard.Piece> pieces = new ArrayList<>();
		if (clan == null)
		{
			return pieces;
		}
		final ColdLife.Context life = _host.life();
		final List<ColdBot> members = new ArrayList<>();
		for (ColdBot bot : _host.bots())
		{
			if (bot.getClanId() == clan.getId())
			{
				members.add(bot); // a bot in the world too: Give puts the piece on its live character
			}
		}
		final Map<Integer, ColdBot> fitOf = new HashMap<>();
		for (Item item : clan.getWarehouse().getItems())
		{
			if (item.isStackable() || !item.isEquipable())
			{
				continue;
			}
			final ColdBot fit = (life == null) ? null : fitOf.computeIfAbsent(item.getId(), itemId -> bestFit(members, itemId, life));
			pieces.add(new ClanDeskBoard.Piece(item.getObjectId(), item.getId(), item.getEnchantLevel(), (fit == null) ? null : (fit.getName() + (fit.isHotLock() ? " (in the world)" : "")), (fit == null) ? 0L : fit.getId()));
		}
		pieces.sort(Comparator.comparing((ClanDeskBoard.Piece p) -> p.fit() == null).thenComparingInt(ClanDeskBoard.Piece::itemId));
		return pieces;
	}

	/** @return the cold member that gains the most from the piece, or null when none does */
	private static ColdBot bestFit(List<ColdBot> members, int itemId, ColdLife.Context life)
	{
		ColdBot best = null;
		int bestGain = 0;
		for (ColdBot member : members)
		{
			final int gain = ColdLife.wearGain(member, itemId, life);
			if (gain > bestGain)
			{
				best = member;
				bestGain = gain;
			}
		}
		return best;
	}

	@Override
	public List<ClanDeskBoard.GoalRow> goals(int playerId)
	{
		final Player player = World.getInstance().getPlayer(playerId);
		final Clan clan = clanOf(player);
		final List<ClanDeskBoard.GoalRow> rows = new ArrayList<>();
		if (clan == null)
		{
			return rows;
		}
		for (PlayerClanRules.Goal goal : _book.goals(clan.getId()))
		{
			final String state = _states.get(stateKey(clan.getId(), goal.id()));
			rows.add(new ClanDeskBoard.GoalRow(goal, held(clan, goal.itemId()), goal.bots().isEmpty() ? "Any clan bot" : names(goal.bots()), goal.paused() ? "Paused" : (state == null) ? "Starts at the next clan pass" : state));
		}
		return rows;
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

	@Override
	public PlayerClanRules.Settings settings(int playerId)
	{
		final Player player = World.getInstance().getPlayer(playerId);
		final Clan clan = (player == null) ? null : player.getClan();
		return (clan == null) ? defaults() : _book.settings(clan.getId(), defaults());
	}

	// ===== Buttons =====

	private String party(Player player, long botId)
	{
		final ColdBot bot = clanBot(player, botId);
		if (bot == null)
		{
			return "That bot is not in your clan.";
		}
		if (player.isInParty() && !player.getParty().isLeader(player))
		{
			return "Only your party's leader can invite.";
		}
		if (player.isInParty() && (player.getParty().getMemberCount() >= PlayerClanRules.PARTY_SIZE))
		{
			return "Your party is full. Use Raid to bring it in an allied party.";
		}
		return _host.onPartyInvite(player, bot.getName()) ? ("You invited " + bot.getName() + ". It answers in a moment.") : (bot.getName() + " cannot be invited now.");
	}

	private String raid(Player player, long botId)
	{
		final ColdBot bot = clanBot(player, botId);
		if (bot == null)
		{
			return "That bot is not in your clan.";
		}
		final LivingPopulationPlayerParties parties = _host.parties();
		return (parties == null) ? "Living bots are off on this server." : parties.joinAlliedOne(player, bot);
	}

	private String kick(Player player, long botId)
	{
		final Clan clan = clanOf(player);
		final ColdBot bot = clanBot(player, botId);
		final LivingClans clans = _host.clans();
		if ((bot == null) || (clans == null))
		{
			return "That bot is not in your clan.";
		}
		if (!player.hasAccess(ClanAccess.REMOVE_MEMBER))
		{
			return "You may not dismiss clan members.";
		}
		final Player live = live(bot);
		if ((live != null) && live.isInCombat())
		{
			return bot.getName() + " is fighting. Dismiss it when the fight is over.";
		}
		final boolean gone;
		synchronized (clans)
		{
			gone = clans.withdraw(bot, clan, "dismissed by " + player.getName());
		}
		if (!gone)
		{
			return bot.getName() + " cannot be dismissed right now. Try again in a moment.";
		}
		// As the server's own dismissal (RequestOustPledgeMember): the clan waits before it takes a new member.
		if (PlayerConfig.ALT_CLAN_ACCEPT_DAYS_WHEN_DISMISSED > 0)
		{
			clan.setCharPenaltyExpiryTime(System.currentTimeMillis() + TimeUnit.DAYS.toMillis(PlayerConfig.ALT_CLAN_ACCEPT_DAYS_WHEN_DISMISSED));
			clan.updateClanInDB();
		}
		return bot.getName() + " was dismissed from the clan.";
	}

	private String recruit(Player player, long botId)
	{
		final Clan clan = clanOf(player);
		final LivingClans clans = _host.clans();
		final ColdBot bot = _host.botById(botId);
		if ((clan == null) || (clans == null) || (bot == null))
		{
			return "That bot is gone.";
		}
		final String cannot = inviteProblem(player, clan);
		if (cannot != null)
		{
			return cannot;
		}
		final String why = recruitRefusal(bot, player, clan, true);
		if (why != null)
		{
			return bot.getName() + " cannot be asked now (" + why + ").";
		}
		final boolean joined = rollAndJoin(player, clan, bot, "clan desk");
		final String name = bot.getName();
		final String answer = joined ? pick("sure, see you in the clan", "ok, I'm in", "sounds good, joining") : pick("thanks but no", "not looking for a clan rn", "nah, maybe later");
		ThreadPool.schedule(() -> _host.whisper(player, name, answer), Rnd.get(800, 2000));
		return joined ? (name + " joined your clan.") : (name + " turned you down. You can ask again in " + Math.max(1L, TimeUnit.MILLISECONDS.toHours(SETTINGS.recruitWaitMs())) + " hour(s).");
	}

	/** @return why the player cannot take a member into the clan now, or null when they can */
	private static String inviteProblem(Player player, Clan clan)
	{
		if (!player.hasAccess(ClanAccess.INVITE_MEMBER))
		{
			return "You may not invite clan members.";
		}
		if (clan.getCharPenaltyExpiryTime() > System.currentTimeMillis())
		{
			return "Your clan dismissed a member lately and cannot take a new one yet.";
		}
		if (clan.getSubPledgeMembersCount(0) >= clan.getMaxNrOfMembers(0))
		{
			return "Your clan is full.";
		}
		return null;
	}

	/**
	 * The same answer as an invite in the world (onClanInvite): the clans.ini chance, with what the bot remembers of the player. The bot is
	 * not asked again for PlayerClanRecruitWaitHours.
	 * @return whether it joined
	 */
	private boolean rollAndJoin(Player player, Clan clan, ColdBot bot, String how)
	{
		_asked.put(bot.getId(), System.currentTimeMillis());
		final boolean joined = willing(player, bot) && join(clan, bot);
		bot.getDecisions().add(LivingClock.now(), null, (joined ? "Accepted" : "Turned down") + " an invite to the clan " + clan.getName() + " from " + player.getName() + " (" + how + ")");
		return joined;
	}

	/** @return whether the bot says yes to the player's clan (the clans.ini chance with what it remembers of the player) */
	private static boolean willing(Player player, ColdBot bot)
	{
		final Relationships.Memory memory = bot.getRelationships().memory(player.getObjectId(), System.currentTimeMillis());
		return Rnd.nextDouble() < RelationRules.withTrust(LivingClans.settings().inviteAcceptPercent() / 100.0, memory, RelationRules.settings());
	}

	private boolean join(Clan clan, ColdBot bot)
	{
		final LivingClans clans = _host.clans();
		if (clans == null)
		{
			return false;
		}
		synchronized (clans)
		{
			return (bot.getClanId() == 0L) && clans.joinRecruited(bot, clan, ClanRules.MAIN);
		}
	}

	// ===== Recruiting in chat (FPC-760): a player's recruiting line in shout or trade chat, and a whispered invite =====

	/** An offer a bot whispered to a recruiting player: a yes from them in this long takes it into their clan. */
	private record Offer(int clanId, int playerId, long until)
	{
	}

	private static final long OFFER_MS = TimeUnit.MINUTES.toMillis(15);
	private final Map<Long, Offer> _offers = new ConcurrentHashMap<>(); // bot id to its offer to join a clan
	private final Map<Integer, Long> _adAt = new ConcurrentHashMap<>(); // clan id to when bots last answered its recruiting (real time)

	/**
	 * A real player's line in shout or trade chat. When it recruits for their clan ("Dawn is recruiting", "we recruit healers 40+", "lfp to join
	 * my clan"), clanless bots that fit what it asks for and would say yes whisper the player an offer, and the line is not read as a party call.
	 * @param speaker who said it
	 * @param text what they said
	 * @return whether the line was a clan recruiting line (it is taken, even when no bot answers it)
	 */
	public static boolean chatAd(Player speaker, String text)
	{
		final LivingClanDesk desk = ACTIVE;
		return (desk != null) && SETTINGS.on() && SETTINGS.chatRecruit() && desk.answerAd(speaker, text);
	}

	private boolean answerAd(Player speaker, String text)
	{
		final Clan clan = (speaker == null) ? null : speaker.getClan();
		final LivingClans clans = _host.clans();
		if ((clan == null) || (clans == null) || clans.isLivingClan(clan.getId()) || !LivingPopulationSocial.isHuman(speaker) || !ClanRecruitChat.isRecruiting(text))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		final Long last = _adAt.get(clan.getId());
		if ((last != null) && ((now - last) < SETTINGS.adGapMs()))
		{
			return true; // the clan's last ad was answered moments ago
		}
		final String cannot = inviteProblem(speaker, clan);
		if (cannot != null)
		{
			speaker.sendMessage("Bots will not answer your clan's recruiting now: " + cannot);
			return true;
		}
		_adAt.put(clan.getId(), now);
		_offers.values().removeIf(o -> now >= o.until());
		final ClanRecruitChat.Ad ad = ClanRecruitChat.read(text);
		final int aim = ((ad.minLevel() > 0) && (ad.maxLevel() > 0)) ? ((ad.minLevel() + ad.maxLevel()) / 2) : (ad.minLevel() > 0) ? (ad.minLevel() + 5) : speaker.getLevel();
		final long sim = LivingClock.now();
		final List<ColdBot> fit = new ArrayList<>();
		for (ColdBot bot : _host.bots())
		{
			final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
			final int level = (live != null) ? live.getLevel() : bot.getLevel();
			if ((recruitRefusal(bot, speaker, clan, true) == null) && LivingPopulationSocial.canSpeak(bot, live, sim) && ad.fits(rolesOf(bot, live), level))
			{
				fit.add(bot);
			}
		}
		// Nearest the level asked for first, with some chance among the nearest, so the same bots do not always answer.
		fit.sort(Comparator.comparingInt((ColdBot b) -> Math.abs(b.getLevel() - aim) + Rnd.get(6)));
		int offers = 0;
		int rolls = 0;
		for (ColdBot bot : fit)
		{
			if ((offers >= SETTINGS.recruitOffers()) || (rolls >= (SETTINGS.recruitOffers() * 3)))
			{
				break;
			}
			rolls++;
			_asked.put(bot.getId(), now);
			if (!willing(speaker, bot))
			{
				bot.getDecisions().add(sim, null, "Passed on " + clan.getName() + "'s recruiting call from " + speaker.getName());
				continue;
			}
			offers++;
			_offers.put(bot.getId(), new Offer(clan.getId(), speaker.getObjectId(), now + OFFER_MS));
			bot.getDecisions().add(sim, null, "Answered " + clan.getName() + "'s recruiting call from " + speaker.getName());
			final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
			final int level = (live != null) ? live.getLevel() : bot.getLevel();
			final String className = LivingPopulationSocial.displayName(org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass.getPlayerClass((live != null) ? live.getPlayerClass().getId() : bot.getClassId()));
			final String line = ClanRecruitChat.fill(ClanRecruitChat.OFFERS.get(Rnd.get(ClanRecruitChat.OFFERS.size())), clan.getName(), level, className);
			final String name = bot.getName();
			ThreadPool.schedule(() -> _host.whisper(speaker, name, line), Rnd.get(4_000, 25_000) * offers);
		}
		return true;
	}

	private static Set<ClanRecruitChat.Role> rolesOf(ColdBot bot, Player live)
	{
		final org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass playerClass = org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass.getPlayerClass((live != null) ? live.getPlayerClass().getId() : bot.getClassId());
		return (playerClass == null) ? Set.of(ClanRecruitChat.Role.DAMAGE) : ClanRecruitChat.rolesOf(PhantomManager.roleForClass(playerClass).name(), playerClass.getMirror().name());
	}

	/**
	 * A real player's whisper to a clanless living bot: a yes to the bot's offer to join their clan, or an invite to it ("join my clan", "wanna join
	 * us?"). The bot answers in a whisper and joins when it says yes.
	 * @return whether the whisper was taken here
	 */
	public static boolean chatWhisper(Player sender, ColdBot bot, String text)
	{
		final LivingClanDesk desk = ACTIVE;
		return (desk != null) && SETTINGS.on() && SETTINGS.chatRecruit() && desk.answerWhisper(sender, bot, text);
	}

	private boolean answerWhisper(Player sender, ColdBot bot, String text)
	{
		final Clan clan = sender.getClan();
		final LivingClans clans = _host.clans();
		if ((clan == null) || (clans == null) || clans.isLivingClan(clan.getId()) || (bot.getClanId() != 0L))
		{
			return false;
		}
		final Offer offer = _offers.get(bot.getId());
		final long now = System.currentTimeMillis();
		final boolean offered = (offer != null) && (offer.clanId() == clan.getId()) && (offer.playerId() == sender.getObjectId()) && (now < offer.until());
		final boolean yes = offered && ClanRecruitChat.isYes(text);
		if (!yes && !ClanRecruitChat.isInvite(text))
		{
			return false; // anything else goes to its normal whisper answer
		}
		final String name = bot.getName();
		final String cannot = inviteProblem(sender, clan);
		if (cannot != null)
		{
			sender.sendMessage(cannot);
			ThreadPool.schedule(() -> _host.whisper(sender, name, pick("ok, let me know when you can take me", "np, tell me when there's room")), Rnd.get(1_500, 3_500));
			return true;
		}
		final String why = recruitRefusal(bot, sender, clan, !offered);
		if (why != null)
		{
			ThreadPool.schedule(() -> _host.whisper(sender, name, refusalLine(why)), Rnd.get(1_500, 3_500));
			return true;
		}
		final boolean joined;
		if (offered)
		{
			_offers.remove(bot.getId());
			joined = join(clan, bot);
			bot.getDecisions().add(LivingClock.now(), null, (joined ? "Joined" : "Could not join") + " the clan " + clan.getName() + " it asked " + sender.getName() + " about");
		}
		else
		{
			joined = rollAndJoin(sender, clan, bot, "whisper");
		}
		final String answer = joined ? ClanRecruitChat.JOINED.get(Rnd.get(ClanRecruitChat.JOINED.size())) : ClanRecruitChat.DECLINED.get(Rnd.get(ClanRecruitChat.DECLINED.size()));
		ThreadPool.schedule(() -> _host.whisper(sender, name, answer), Rnd.get(1_500, 3_500));
		return true;
	}

	private static String refusalLine(String why)
	{
		if (why.startsWith("it left your clan"))
		{
			return "i just left you guys, not going back yet";
		}
		if (why.startsWith("it left a clan"))
		{
			return "i just left a clan, cant join one yet";
		}
		if (why.startsWith("it wants nothing"))
		{
			return "no thanks";
		}
		if (why.startsWith("your clan asked"))
		{
			return "already told you, not right now";
		}
		return "not into clans, sorry";
	}

	private static String pick(String... lines)
	{
		return lines[Rnd.get(lines.length)];
	}

	private String give(Player player, int objectId, long botId)
	{
		final Clan clan = clanOf(player);
		final ColdBot bot = clanBot(player, botId);
		final LivingClans clans = _host.clans();
		final ColdLife.Context life = _host.life();
		if ((clan == null) || (bot == null) || (clans == null) || (life == null))
		{
			return "That bot is not in your clan.";
		}
		if (!player.hasAccess(ClanAccess.ACCESS_WAREHOUSE))
		{
			return "You may not use the clan warehouse.";
		}
		if (bot.isHotLock())
		{
			return giveLive(player, clan, bot, objectId, life);
		}
		final String result = onPopulation(() -> clans.deskGive(clan, bot, objectId, life, LivingClock.now()));
		return (result == null) ? (bot.getName() + " took the piece and put it on.") : result;
	}

	/**
	 * Give to a bot that is in the world: the piece moves from the clan warehouse into its live bag and it puts it on at once. The piece is noted
	 * as the player's gift, so the bot keeps it as it keeps a traded gift (it does not sell or swap it out for a piece of the same grade).
	 */
	private static String giveLive(Player player, Clan clan, ColdBot bot, int objectId, ColdLife.Context life)
	{
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		if ((live == null) || !live.isOnline() || live.isDead())
		{
			return bot.getName() + " is between the world and its own life right now. Try again in a moment.";
		}
		final Item piece = clan.getWarehouse().getItemByObjectId(objectId);
		if (piece == null)
		{
			return "That piece is no longer in the clan warehouse.";
		}
		if (ColdLife.wearGain(bot, piece.getId(), life) <= 0)
		{
			return bot.getName() + " would not wear that piece now.";
		}
		LivingGifts.traded(player, piece);
		final Item moved = clan.getWarehouse().transferItem(ItemProcessType.TRANSFER, objectId, 1, live.getInventory(), live, null);
		if (moved == null)
		{
			return "The piece could not be moved. Try again.";
		}
		live.useEquippableItem(moved, true);
		live.broadcastUserInfo();
		bot.getDecisions().add(LivingClock.now(), null, "Took " + moved.getName() + " from the clan warehouse, given by " + player.getName() + " (clan desk)");
		return bot.getName() + " took the piece and put it on.";
	}

	/** @return what the work returned, run on the population's thread (as the clan pass), or a refusal when it did not finish in time */
	private String onPopulation(java.util.function.Supplier<String> work)
	{
		final ScheduledExecutorService executor = _host.executor();
		if (executor == null)
		{
			return "Living bots are off on this server.";
		}
		// FPC-823: the work claims itself when it starts and the caller claims it when it calls it off; only one of the two wins. A Future
		// cancelled while it already runs still reported "nothing was done" and then did it.
		final java.util.concurrent.atomic.AtomicBoolean claimed = new java.util.concurrent.atomic.AtomicBoolean();
		final Future<String> done;
		try
		{
			done = executor.submit(() -> claimed.compareAndSet(false, true) ? work.get() : null);
		}
		catch (Exception e)
		{
			return "The bots are busy. Try again in a moment.";
		}
		try
		{
			return done.get(5, TimeUnit.SECONDS);
		}
		catch (TimeoutException e)
		{
			// Not started yet: called off, so nothing happens behind the player's back after "try again" (FPC-811, FPC-823). Already started: its
			// own checks ran on the population thread, so it is waited for and its real answer is told.
			if (claimed.compareAndSet(false, true))
			{
				done.cancel(false);
				return "The bots are busy. Nothing was done, try again in a moment.";
			}
			try
			{
				return done.get(30, TimeUnit.SECONDS);
			}
			catch (Exception late)
			{
				return "The bots are still busy with it. Look again in a moment to see whether it was done.";
			}
		}
		catch (Exception e)
		{
			return "The bots are busy. Try again in a moment.";
		}
	}

	private String parties(Player player, String verb, String[] part)
	{
		final LivingPopulationPlayerParties parties = _host.parties();
		if (parties == null)
		{
			return "Living bots are off on this server.";
		}
		switch (verb)
		{
			case "clanparty":
			{
				if (clanOf(player) == null)
				{
					return "Your clan has no living bots to bring.";
				}
				final String refusal = parties.alliedFormRefusal(player);
				if (refusal != null)
				{
					return refusal.isEmpty() ? "You cannot bring an allied party now." : refusal;
				}
				final List<ColdBot> chosen = parties.clanPick(player);
				return chosen.isEmpty() ? "No clan bot near your level is free to come." : parties.formAlliedParty(player, chosen);
			}
			case "anyparty":
			{
				final String said = parties.formAlliedParty(player);
				return ((said == null) || said.isEmpty()) ? "You cannot bring an allied party now." : said;
			}
			case "order":
			{
				final int number = Integer.parseInt(part[1]);
				final String phrase = part[2].toLowerCase(Locale.ROOT);
				if (!phrase.equals("hold") && !phrase.equals("follow") && !phrase.equals("assist"))
				{
					return null;
				}
				final int took = PhantomPartyManager.getInstance().orderGroup(player, number, phrase);
				return (took == 0) ? "No bot in that party to give it to." : (took + " bot(s) took the order: " + phrase + ".");
			}
			case "dismiss":
			{
				final String said = PhantomPartyManager.getInstance().dismissAllied(player, Integer.parseInt(part[1]));
				return (said == null) ? "Dismissed." : said;
			}
			case "save":
			{
				final PlayerClanRules.Lineup lineup = lineupOf(player);
				if (lineup.size() == 0)
				{
					return "No living bots in your parties to save.";
				}
				_book.setLineup(player.getObjectId(), lineup);
				save();
				return "Saved: " + lineupText(lineup) + ".";
			}
			case "restore":
			{
				return restore(player);
			}
			default:
			{
				return null;
			}
		}
	}

	/** @return the living bots in the player's own party and allied parties now */
	private PlayerClanRules.Lineup lineupOf(Player player)
	{
		final Map<Player, Long> botOf = new HashMap<>();
		for (Map.Entry<Long, Player> hot : PhantomManager.getInstance().livingPopulationPhantoms().entrySet())
		{
			botOf.put(hot.getValue(), hot.getKey());
		}
		final List<Long> main = new ArrayList<>();
		if (player.isInParty())
		{
			for (Player member : player.getParty().getMembers())
			{
				final Long id = botOf.get(member);
				if (id != null)
				{
					main.add(id);
				}
			}
		}
		final List<List<Long>> allied = new ArrayList<>();
		final PhantomPartyManager manager = PhantomPartyManager.getInstance();
		for (PhantomPartyManager.AlliedGroup group : manager.alliedGroups(player))
		{
			final List<Long> ids = new ArrayList<>();
			for (Player member : manager.alliedMembers(player, group))
			{
				final Long id = botOf.get(member);
				if (id != null)
				{
					ids.add(id);
				}
			}
			allied.add(ids);
		}
		return new PlayerClanRules.Lineup(main, allied);
	}

	/**
	 * Calls the saved lineup back: the bots of the player's own party are invited at once (as the Party button), and once the player leads
	 * a party of two or more, each allied party is formed again from those of its bots that may come. Survives a restart: the lineup is in
	 * the desk's file.
	 */
	private String restore(Player player)
	{
		final PlayerClanRules.Lineup lineup = _book.lineup(player.getObjectId());
		if ((lineup == null) || (lineup.size() == 0))
		{
			return "No lineup saved. Gather your parties and press Save lineup.";
		}
		int invited = 0;
		final Set<Integer> inParty = partied(player);
		for (long id : lineup.main())
		{
			final ColdBot bot = _host.botById(id);
			final Player live = (bot == null) ? null : live(bot);
			if ((bot != null) && ((live == null) || !inParty.contains(live.getObjectId())) && _host.onPartyInvite(player, bot.getName()))
			{
				invited++;
			}
		}
		if (!lineup.allied().isEmpty())
		{
			ThreadPool.schedule(() -> restoreAllied(player, lineup, 0), LINEUP_RETRY_MS);
		}
		return "Calling your lineup: " + invited + " invited to your party" + (lineup.allied().isEmpty() ? "." : (", " + lineup.allied().size() + " allied part" + ((lineup.allied().size() == 1) ? "y follows" : "ies follow") + " once you lead a party of two."));
	}

	private void restoreAllied(Player player, PlayerClanRules.Lineup lineup, int tries)
	{
		final LivingPopulationPlayerParties parties = _host.parties();
		if ((parties == null) || !player.isOnline() || (ACTIVE != this))
		{
			return;
		}
		if (parties.alliedFormRefusal(player) != null)
		{
			if (tries < LINEUP_TRIES)
			{
				ThreadPool.schedule(() -> restoreAllied(player, lineup, tries + 1), LINEUP_RETRY_MS);
			}
			else
			{
				player.sendMessage("Your saved allied parties did not come: lead a party of two or more, then press Restore lineup again.");
			}
			return;
		}
		final Set<Integer> already = partied(player);
		int formed = 0;
		for (List<Long> ids : lineup.allied())
		{
			final List<ColdBot> chosen = new ArrayList<>();
			for (long id : ids)
			{
				final ColdBot bot = _host.botById(id);
				final Player live = (bot == null) ? null : live(bot);
				if ((bot != null) && ((live == null) || !already.contains(live.getObjectId())) && (parties.alliedRefusal(bot, player) == null))
				{
					chosen.add(bot);
				}
			}
			if (!chosen.isEmpty() && (parties.alliedFormRefusal(player) == null))
			{
				parties.formAlliedParty(player, chosen);
				formed++;
			}
		}
		player.sendMessage((formed == 0) ? "None of your saved allied parties could come now." : (formed + " saved allied part" + ((formed == 1) ? "y is" : "ies are") + " on the way."));
	}

	private String share(Player player, boolean on)
	{
		final Clan clan = clanOf(player);
		if ((clan == null) || !leads(player, clan))
		{
			return "Only your clan leader changes this.";
		}
		final PlayerClanRules.Settings before = _book.settings(clan.getId(), defaults());
		_book.setSettings(clan.getId(), new PlayerClanRules.Settings(before.loot(), on, before.tithe()));
		save();
		return on ? "Clan bots now take gear upgrades from the warehouse." : "Clan bots no longer take gear from the warehouse.";
	}

	/** The leader picks the share of hunting adena the clan's bots pay into the clan warehouse (FPC-777); "default" for the server's. */
	private String tithe(Player player, String value)
	{
		final Clan clan = clanOf(player);
		if ((clan == null) || !leads(player, clan))
		{
			return "Only your clan leader changes this.";
		}
		final double percent = "default".equalsIgnoreCase(value) ? -1 : Math.max(0.0, Math.min(ClanRules.PLAYER_CLAN_TITHE_MAX, Double.parseDouble(value)));
		final PlayerClanRules.Settings before = _book.settings(clan.getId(), defaults());
		_book.setSettings(clan.getId(), new PlayerClanRules.Settings(before.loot(), before.share(), percent));
		save();
		return (percent < 0) ? ("Clan bots now pay the server's share of their hunting adena (" + PlayerClanRules.percentLabel(LivingClans.settings().playerClanTithe()) + ").") : ("Clan bots now pay " + PlayerClanRules.percentLabel(percent) + " of their hunting adena into the clan warehouse.");
	}

	/**
	 * @param clanId a real player's clan
	 * @return the share in percent its leader set for its bots' tithe, or null for the server's (or with the desk off)
	 */
	static Double tithePercent(int clanId)
	{
		final LivingClanDesk desk = ACTIVE;
		if ((desk == null) || !SETTINGS.on())
		{
			return null;
		}
		final PlayerClanRules.Settings settings = desk._book.settings(clanId, null);
		return ((settings == null) || !settings.ownTithe()) ? null : settings.tithe();
	}

	private String loot(Player player, String mode)
	{
		final Clan clan = clanOf(player);
		if ((clan == null) || !leads(player, clan))
		{
			return "Only your clan leader changes this.";
		}
		final PlayerClanRules.LootMode loot = PlayerClanRules.LootMode.of(mode);
		final PlayerClanRules.Settings before = _book.settings(clan.getId(), defaults());
		_book.setSettings(clan.getId(), new PlayerClanRules.Settings(loot, before.share(), before.tithe()));
		save();
		return "Raid loot: " + loot.label() + ".";
	}

	private String goal(Player player, String verb, String args)
	{
		final Clan clan = clanOf(player);
		if ((clan == null) || !leads(player, clan))
		{
			return "Only your clan leader sets the goals.";
		}
		if (verb.equals("goalpause") || verb.equals("goalcancel"))
		{
			final int id = Integer.parseInt(args.trim().split("\\s+")[0]);
			for (PlayerClanRules.Goal goal : _book.goals(clan.getId()))
			{
				if (goal.id() == id)
				{
					if (verb.equals("goalcancel"))
					{
						_book.removeGoal(clan.getId(), id);
						unfarm(clan.getId(), goal);
						_states.remove(stateKey(clan.getId(), id));
						save();
						return "Goal cancelled. What the clan gathered stays in the warehouse.";
					}
					_book.putGoal(clan.getId(), goal.pausedAs(!goal.paused()));
					if (!goal.paused())
					{
						unfarm(clan.getId(), goal);
					}
					save();
					return goal.paused() ? "Goal resumed." : "Goal paused.";
				}
			}
			return "That goal is gone.";
		}
		// "count | price | how | bots | item": the item last, as its name may hold spaces.
		final String[] field = args.split("\\|", 5);
		if (field.length < 5)
		{
			return "Fill in the item and the count.";
		}
		final ItemTemplate item = findItem(field[4].trim());
		if (item == null)
		{
			return "No item is called \"" + field[4].trim() + "\". Use its name as the game shows it, or its id.";
		}
		final long count = number(field[0]);
		if (count < 1L)
		{
			return "Set how many the clan should keep in stock.";
		}
		final long price = Math.max(0L, number(field[1]));
		final PlayerClanRules.Approach approach = PlayerClanRules.Approach.of(field[2].trim());
		final List<Long> bots = new ArrayList<>();
		for (String name : field[3].split(","))
		{
			final String wanted = name.trim();
			if (wanted.isEmpty())
			{
				continue;
			}
			ColdBot found = null;
			for (ColdBot bot : _host.bots())
			{
				if ((bot.getClanId() == clan.getId()) && bot.getName().equalsIgnoreCase(wanted))
				{
					found = bot;
					break;
				}
			}
			if (found == null)
			{
				return "No bot of your clan is called " + wanted + ".";
			}
			bots.add(found.getId());
		}
		if (approach == PlayerClanRules.Approach.CRAFT)
		{
			final ColdLife.Context life = _host.life();
			final ColdLife.Workshop workshop = (life == null) ? null : life.workshop();
			boolean made = false;
			if (workshop != null)
			{
				for (GearCrafting.Recipe recipe : workshop.gearRecipes())
				{
					made |= recipe.productId() == item.getId();
				}
			}
			if (!made)
			{
				return "No recipe the bots know makes " + item.getName() + ". Pick Buy or Farm.";
			}
		}
		final PlayerClanRules.Goal goal = _book.addGoal(clan.getId(), item.getId(), count, approach, price, 0L, LivingClock.now(), bots);
		if (goal == null)
		{
			return "Your clan has " + PlayerClanRules.MAX_GOALS + " goals already.";
		}
		save();
		return "New goal: keep " + count + " " + item.getName() + " in the clan warehouse (" + approach.label() + ").";
	}

	private static long number(String text)
	{
		final String digits = text.replaceAll("[^0-9]", "");
		if (digits.isEmpty() || (digits.length() > 15))
		{
			return digits.isEmpty() ? 0L : 999_999_999_999_999L;
		}
		return Long.parseLong(digits);
	}

	/** @return the item with this id or this name (whole name first, then one whose name holds it, when only one does), or null */
	static ItemTemplate findItem(String text)
	{
		if (text.isEmpty())
		{
			return null;
		}
		if (text.matches("\\d{1,9}"))
		{
			return ItemData.getInstance().getTemplate(Integer.parseInt(text));
		}
		final String wanted = text.toLowerCase(Locale.ROOT);
		ItemTemplate part = null;
		int parts = 0;
		for (ItemTemplate item : ItemData.getInstance().getAllItems())
		{
			if ((item == null) || (item.getName() == null))
			{
				continue;
			}
			final String name = item.getName().toLowerCase(Locale.ROOT);
			if (name.equals(wanted))
			{
				return item;
			}
			if (name.contains(wanted))
			{
				part = item;
				parts++;
			}
		}
		return (parts == 1) ? part : null;
	}

	// ===== ClanGoalDirector.PlayerClanGoals (the clan pass, population thread) =====

	@Override
	public boolean on()
	{
		return SETTINGS.on();
	}

	@Override
	public boolean shares(int clanId)
	{
		return _book.settings(clanId, defaults()).share();
	}

	@Override
	public boolean handsOut(int clanId)
	{
		final PlayerClanRules.Settings settings = _book.settings(clanId, defaults());
		return settings.share() || (settings.loot() == PlayerClanRules.LootMode.SHARED);
	}

	@Override
	public List<PlayerClanRules.Goal> clanGoals(int clanId)
	{
		return _book.goals(clanId);
	}

	@Override
	public void put(int clanId, PlayerClanRules.Goal goal)
	{
		_book.spent(clanId, goal.id(), goal.spent());
	}

	@Override
	public void state(int clanId, int goalId, String text)
	{
		_states.put(stateKey(clanId, goalId), text);
	}

	private static String stateKey(int clanId, int goalId)
	{
		return clanId + ":" + goalId;
	}

	@Override
	public void farm(int clanId, PlayerClanRules.Goal goal, int itemId, long missing, long now)
	{
		final WantedList wanted = _host.wanted();
		if (wanted != null)
		{
			wanted.hold(WANT_TOWN, itemId, -goal.id(), CLAN_WANT - clanId, missing, now);
		}
	}

	@Override
	public void unfarm(int clanId, PlayerClanRules.Goal goal)
	{
		final WantedList wanted = _host.wanted();
		if (wanted != null)
		{
			wanted.withdraw(-goal.id(), CLAN_WANT - clanId);
		}
	}

	@Override
	public double treasuryPercent()
	{
		return SETTINGS.treasuryPercent();
	}

	@Override
	public void passDone()
	{
		final LivingClans clans = _host.clans();
		if (clans != null)
		{
			// A clan that is gone (disbanded) takes its goals and settings with it.
			for (int clanId : _book.goalClans())
			{
				if (ClanTable.getInstance().getClan(clanId) == null)
				{
					for (PlayerClanRules.Goal goal : _book.goals(clanId))
					{
						unfarm(clanId, goal);
					}
					_book.removeClan(clanId);
				}
			}
		}
		save();
	}

	/**
	 * The hunters' want filter (the manager's assignWanted): a clan goal's farm want is only for that clan's bots, and only the ones the
	 * goal names when it names any.
	 * @return null when the want is no clan goal's, else whether this bot may chase it
	 */
	static Boolean clanWant(ColdBot bot, WantedList.Entry want)
	{
		if (want.wantedBy() > CLAN_WANT)
		{
			return null;
		}
		final LivingClanDesk desk = ACTIVE;
		final long clanId = CLAN_WANT - want.wantedBy();
		if ((desk == null) || (bot.getClanId() != clanId))
		{
			return Boolean.FALSE;
		}
		for (PlayerClanRules.Goal goal : desk._book.goals((int) clanId))
		{
			if (goal.id() == -want.productId())
			{
				return !goal.paused() && (goal.bots().isEmpty() || goal.bots().contains(bot.getId()));
			}
		}
		return Boolean.FALSE;
	}

	/** @return whether the want is a clan goal's (for the log's words) */
	static boolean isClanWant(long wantedBy)
	{
		return wantedBy <= CLAN_WANT;
	}

	// ===== Raid loot (FPC-757) =====

	/**
	 * Drop hook (Attackable.doItemDrop, a raid boss's own drop, not a minion's): when the raid was led by a real player whose clan picked
	 * a warehouse rule, and most of the raiders near the boss are of that clan, the piece goes to the clan warehouse instead of the ground,
	 * and the clan is told.
	 * @param boss the raid boss
	 * @param killer who gets the drop by the server's rule
	 * @param drop the item and count
	 * @return true when the clan warehouse took it (the caller drops nothing)
	 */
	public static boolean claimRaidDrop(Attackable boss, Player killer, ItemHolder drop)
	{
		final LivingClanDesk desk = ACTIVE;
		final LivingClans clans = LivingClans.ACTIVE;
		if ((desk == null) || (clans == null) || !SETTINGS.on() || (killer == null) || (drop == null) || (drop.getCount() <= 0) || (drop.getId() == 57))
		{
			return false;
		}
		final ItemTemplate template = ItemData.getInstance().getTemplate(drop.getId());
		final Party party = killer.getParty();
		if ((template == null) || template.hasExImmediateEffect() || (party == null))
		{
			return false;
		}
		final Player leader = party.isInCommandChannel() ? party.getCommandChannel().getLeader() : party.getLeader();
		final Clan clan = (leader == null) ? null : leader.getClan();
		if ((clan == null) || !PhantomManager.getInstance().isRealPlayer(leader) || clans.isLivingClan(clan.getId()))
		{
			return false;
		}
		final PlayerClanRules.LootMode mode = desk._book.settings(clan.getId(), defaults()).loot();
		if (mode == PlayerClanRules.LootMode.RETAIL)
		{
			return false;
		}
		final List<Player> raiders = party.isInCommandChannel() ? party.getCommandChannel().getMembers() : party.getMembers();
		int near = 0;
		int ours = 0;
		for (Player raider : raiders)
		{
			if (raider.calculateDistance3D(boss) <= SETTINGS.raidRange())
			{
				near++;
				if (raider.getClanId() == clan.getId())
				{
					ours++;
				}
			}
		}
		if (!PlayerClanRules.clanMajority(ours, near))
		{
			return false;
		}
		final Item item;
		synchronized (clans)
		{
			if (!clan.getWarehouse().validateCapacity(1))
			{
				return false;
			}
			item = LivingClans.depositItem(clan, drop.getId(), drop.getCount());
			if ((item != null) && (mode == PlayerClanRules.LootMode.SHARED) && !item.isStackable())
			{
				clans.book().ledger().share(clan.getId(), item.getObjectId());
			}
		}
		if (item == null)
		{
			return false; // the warehouse would not take it: it drops as usual
		}
		final String line = boss.getName() + " dropped " + ((drop.getCount() > 1) ? (drop.getCount() + " ") : "") + template.getName() + ": it went to the clan warehouse.";
		clans.book().ledger().log(clan.getId(), LivingClock.now(), line);
		for (ClanMember member : clan.getMembers())
		{
			final Player online = member.getPlayer();
			if ((online != null) && online.isOnline() && PhantomManager.getInstance().isRealPlayer(online))
			{
				online.sendMessage(line);
			}
		}
		return true;
	}
}
