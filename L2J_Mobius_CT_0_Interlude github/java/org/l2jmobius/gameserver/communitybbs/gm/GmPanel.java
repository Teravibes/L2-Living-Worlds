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
package org.l2jmobius.gameserver.communitybbs.gm;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.GameServer;
import org.l2jmobius.gameserver.LoginServerThread;
import org.l2jmobius.gameserver.communitybbs.BoardKit;
import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.custom.CommunityBoardConfig;
import org.l2jmobius.gameserver.config.custom.PremiumSystemConfig;
import org.l2jmobius.gameserver.data.xml.AdminData;
import org.l2jmobius.gameserver.data.xml.ClassListData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.handler.ActionShiftHandler;
import org.l2jmobius.gameserver.handler.AdminCommandHandler;
import org.l2jmobius.gameserver.handler.IActionShiftHandler;
import org.l2jmobius.gameserver.handler.CommunityBoardButtons;
import org.l2jmobius.gameserver.handler.CommunityBoardHandler;
import org.l2jmobius.gameserver.livingpop.CustomBots;
import org.l2jmobius.gameserver.livingpop.LivingClock;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.managers.CastleManager;
import org.l2jmobius.gameserver.managers.GrandBossManager;
import org.l2jmobius.gameserver.managers.RaidBossSpawnManager;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.creature.InstanceType;
import org.l2jmobius.gameserver.model.actor.enums.npc.RaidBossStatus;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.instance.RaidBoss;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.type.CrystalType;
import org.l2jmobius.gameserver.model.olympiad.Olympiad;
import org.l2jmobius.gameserver.model.sevensigns.SevenSigns;
import org.l2jmobius.gameserver.model.siege.Castle;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.spawns.Spawn;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.loginserverpackets.game.ServerStatus;
import org.l2jmobius.gameserver.util.GMAudit;

/**
 * GM Panel: the admin menu as a board page. //admin opens it, as does the GM's button in the board's navigation column. Every
 * request is checked here for a GM; the stock commands keep their own access level, audit log and confirm prompt.
 */
public final class GmPanel
{
	private static final Logger LOGGER = Logger.getLogger(GmPanel.class.getName());
	/** The board command of the panel (the Living Services module looks for exactly this one). */
	public static final String COMMAND = GmPages.CMD;
	private static final String LABEL = "GM Panel";
	/** Stock commands run on a pool thread; the page is drawn again after this. */
	private static final long REDRAW_MS = 400;
	private static final int SUPER_HASTE = 7029;
	private static final int[] GRAND_BOSSES = {29019, 29028, 29020, 29001, 29014, 29006, 29022, 29045};
	/** The two bosses //grandboss_respawn handles: Antharas and Baium. */
	private static final int ANTHARAS = 29019;
	private static final int BAIUM = 29020;

	/** The page each GM has open, to draw it again after an action. */
	private static final Map<Integer, String> VIEWS = new ConcurrentHashMap<>();

	private GmPanel()
	{
	}

	/** @return whether this player is a GM whose access level may use //admin */
	public static boolean allowed(Player player)
	{
		return (player != null) && new Live(player).allowed();
	}

	/**
	 * @return the board's navigation column button for a player who may open the panel, else nothing (so other players' pages
	 *         are unchanged); CommunityHiddenButtons hides it by name like any other button
	 */
	public static String navigationButton(Player player)
	{
		if (!allowed(player) || CommunityBoardButtons.isHiddenByName(LABEL))
		{
			return "";
		}
		return "<button value=\"" + LABEL + "\" action=\"bypass " + COMMAND + "\" width=114 height=30 back=\"L2UI_CH3.Button.bigbutton2_down\" fore=\"L2UI_CH3.Button.bigbutton2\"><br>\n";
	}

	/** A board bypass that starts with {@link #COMMAND}: a page view, or "do &lt;key&gt; &lt;values&gt;". */
	public static boolean onCommand(String command, Player player)
	{
		if ((command == null) || (command.length() > 512) || !allowed(player))
		{
			return false; // no page, no message
		}
		final String[] p = command.trim().split("\\s+", 4);
		if ((p.length > 1) && p[1].equals("do"))
		{
			try
			{
				if (GmActions.perform(new Live(player), (p.length > 2) ? p[2] : "", (p.length > 3) ? p[3] : ""))
				{
					ThreadPool.schedule(() -> open(player, VIEWS.getOrDefault(player.getObjectId(), "me")), REDRAW_MS);
				}
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.WARNING, "GM Panel: " + command, e);
				player.sendMessage("That did not work (see the server log).");
			}
			return true;
		}
		return open(player, command.trim().substring(COMMAND.length()).trim());
	}

	/** Opens the panel on its first screen; false for a player who may not use it. */
	public static boolean open(Player player)
	{
		return open(player, "me");
	}

	private static boolean open(Player player, String view)
	{
		if ((player == null) || !player.isOnline())
		{
			return false;
		}
		final GmPages pages = new GmPages(BoardKit.classic(player), CommunityBoardHandler.getInstance().getHomeCommand());
		final String html = GmActions.gated(new Live(player), () ->
		{
			try
			{
				final String page = render(pages, player, view);
				VIEWS.put(player.getObjectId(), view);
				return page;
			}
			catch (RuntimeException e) // a hand-typed or stale bypass
			{
				LOGGER.log(Level.WARNING, "GM Panel: page '" + view + "'", e);
				return pages.me(me(player));
			}
		});
		if (html == null)
		{
			return false;
		}
		CommunityBoardHandler.separateAndSend(html, player);
		return true;
	}

	private static String render(GmPages pages, Player player, String view)
	{
		final String[] p = view.isEmpty() ? new String[] {"me"} : view.split("\\s+");
		final String tab = (p.length > 1) ? p[1] : "";
		switch (p[0])
		{
			case "target":
				return pages.target(target(player), index(GmPages.TARGET_TABS, tab), (p.length > 2) && p[2].equals("sure"));
			case "go":
				return go(pages, player, p, tab);
			case "create":
				return create(pages, tab.equals("monsters"), number(p, 2, 1), rest(p, 3));
			case "bots":
				return bots(pages, index(GmPages.BOT_TABS, tab), number(p, 2, 1), rest(p, 3));
			case "world":
				switch (tab)
				{
					case "castles":
						return pages.castles(castles());
					case "olympiad":
						return pages.olympiad(olympiad());
					case "signs":
						return pages.signs(signs());
					case "tools":
						return pages.tools();
					default:
						return pages.grandBosses(grandBosses());
				}
			case "server":
				return pages.server(server());
			default:
				return pages.me(me(player));
		}
	}

	private static String go(GmPages pages, Player player, String[] p, String tab)
	{
		switch (tab)
		{
			case "raids":
				return raids(pages, player, number(p, 2, -1), number(p, 3, 1), rest(p, 4));
			case "players":
				return players(pages, player, number(p, 2, 1), rest(p, 3));
			case "bots":
				return bots(pages, 0, 1, "");
			case "position":
				return pages.position(player.getX(), player.getY(), player.getZ());
			default:
				final List<GmPages.Row> rows = new ArrayList<>();
				final List<String> towns = towns();
				for (int i = 0; i < towns.size(); i++)
				{
					rows.add(new GmPages.Row(i, towns.get(i), "", ""));
				}
				final int count = pages(rows.size(), GmPages.TOWN_ROWS);
				final int at = clamp(number(p, 2, 1), count);
				return pages.towns(slice(rows, at, GmPages.TOWN_ROWS), at, count);
		}
	}

	// ---------------------------------------------------------------- page data

	/** The names in the board's teleport list (CommunityTeleportList), sorted: the map they come from has no order. */
	private static List<String> towns()
	{
		final List<String> names = new ArrayList<>(CommunityBoardConfig.COMMUNITY_AVAILABLE_TELEPORTS.keySet());
		names.sort(String.CASE_INSENSITIVE_ORDER);
		return names;
	}

	private static GmPages.Me me(Player player)
	{
		final GmPages.Me me = new GmPages.Me();
		me.name = player.getName();
		me.level = player.getLevel();
		me.invisible = player.isInvisible();
		me.invul = player.isInvul();
		me.silence = player.isSilenceMode();
		me.diet = player.getDietMode();
		me.refuseTrades = player.getTradeRefusal();
		me.gmListed = AdminData.getInstance().getAllGms(false).contains(player);
		final BuffInfo haste = player.getEffectList().getBuffInfoBySkillId(SUPER_HASTE);
		me.haste = (haste == null) ? 0 : haste.getSkill().getLevel();
		me.gmBuffs = GeneralConfig.GM_GIVE_SPECIAL_SKILLS != GeneralConfig.GM_GIVE_SPECIAL_AURA_SKILLS;
		return me;
	}

	/** @return the current target when it is a player, monster or NPC, else null */
	private static GmPages.Target target(Player player)
	{
		final WorldObject object = player.getTarget();
		if ((object == null) || (!object.isPlayer() && !object.isNpc()))
		{
			return null;
		}
		final GmPages.Target t = new GmPages.Target();
		t.id = object.getObjectId();
		t.name = object.getName();
		t.player = object.isPlayer();
		if (!t.player)
		{
			final Npc npc = object.asNpc();
			t.npcId = npc.getId();
			t.level = npc.getLevel();
			t.hp = pool(npc.getCurrentHp(), npc.getMaxHp());
			return t;
		}
		final Player other = object.asPlayer();
		t.level = other.getLevel();
		t.className = ClassListData.getInstance().getClass(other.getPlayerClass()).getClassName();
		t.clan = (other.getClan() == null) ? "None" : other.getClan().getName();
		t.hp = pool(other.getCurrentHp(), other.getMaxHp());
		t.mp = pool(other.getCurrentMp(), other.getMaxMp());
		t.cp = pool(other.getCurrentCp(), other.getMaxCp());
		t.karma = other.getKarma();
		t.pvp = other.getPvpKills();
		t.pk = other.getPkKills();
		t.patk = (long) other.getPAtk(null);
		t.pdef = (long) other.getPDef(null);
		t.speed = (long) other.getRunSpeed();
		t.premium = PremiumSystemConfig.PREMIUM_SYSTEM_ENABLED;
		t.pcCafe = PremiumSystemConfig.PC_CAFE_ENABLED;
		final LivingPopulationManager population = LivingPopulationManager.getInstance();
		if (population.isRunning() && population.isLivingBot(other.getObjectId()))
		{
			t.living = true;
			final LivingPopulationManager.Watched bot = population.watched(t.name);
			t.doing = (bot == null) ? "" : bot.doing();
			for (String[] row : population.hotBots())
			{
				if (row[0].equals(t.name))
				{
					t.kept = !row[3].isEmpty();
				}
			}
		}
		return t;
	}

	private static String pool(double now, int max)
	{
		return String.format(Locale.ROOT, "%,d / %,d", (long) now, max);
	}

	private static String raids(GmPages pages, Player player, int bracket, int page, String find)
	{
		final int shown = ((bracket >= 0) && (bracket < GmPages.BRACKETS.length)) ? bracket : bracket(player.getLevel());
		final String wanted = find.toLowerCase(Locale.ROOT);
		final List<NpcTemplate> bosses = new ArrayList<>();
		for (int id : RaidBossSpawnManager.getInstance().getSpawns().keySet())
		{
			final NpcTemplate boss = NpcData.getInstance().getTemplate(id);
			if ((boss != null) && (wanted.isEmpty() ? (bracket(boss.getLevel()) == shown) : boss.getName().toLowerCase(Locale.ROOT).contains(wanted)))
			{
				bosses.add(boss);
			}
		}
		bosses.sort(Comparator.<NpcTemplate> comparingInt(NpcTemplate::getLevel).thenComparing(NpcTemplate::getName));
		final int count = pages(bosses.size(), GmPages.RAID_ROWS);
		final int at = clamp(page, count);
		final List<GmPages.Row> rows = new ArrayList<>();
		for (NpcTemplate boss : slice(bosses, at, GmPages.RAID_ROWS))
		{
			final RaidBossStatus status = RaidBossSpawnManager.getInstance().getRaidBossStatusId(boss.getId());
			final StatSet info = RaidBossSpawnManager.getInstance().getStoredInfo().get(boss.getId());
			final long back = (info == null) ? 0 : (info.getLong("respawnTime", 0) - System.currentTimeMillis());
			final GmPages.Row row = new GmPages.Row(boss.getId(), boss.getName(), Integer.toString(boss.getLevel()), (status == RaidBossStatus.ALIVE) ? "Alive" : (back > 0) ? "Back In " + span(back) : "Not Spawned");
			row.on = status == RaidBossStatus.ALIVE;
			rows.add(row);
		}
		return pages.raids(rows, shown, find, at, count);
	}

	private static int bracket(int level)
	{
		return Math.max(0, Math.min(GmPages.BRACKETS.length - 1, (level / 10) - 2));
	}

	/** Online players with a client of their own; bots have none. */
	private static List<Player> humans()
	{
		final List<Player> players = new ArrayList<>();
		for (Player other : World.getInstance().getPlayers())
		{
			if ((other.getClient() != null) && !other.getClient().isDetached())
			{
				players.add(other);
			}
		}
		return players;
	}

	private static String players(GmPages pages, Player player, int page, String find)
	{
		final String wanted = find.toLowerCase(Locale.ROOT);
		final List<Player> players = humans();
		players.removeIf(other -> (other == player) || !other.getName().toLowerCase(Locale.ROOT).contains(wanted));
		players.sort(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER));
		final int count = pages(players.size(), GmPages.PLAYER_ROWS);
		final int at = clamp(page, count);
		final List<GmPages.Row> rows = new ArrayList<>();
		for (Player other : slice(players, at, GmPages.PLAYER_ROWS))
		{
			rows.add(new GmPages.Row(other.getObjectId(), other.getName(), Integer.toString(other.getLevel()), ClassListData.getInstance().getClass(other.getPlayerClass()).getClassName()));
		}
		return pages.players(rows, find, at, count);
	}

	private static String create(GmPages pages, boolean monsters, int page, String typed)
	{
		final String query = typed.length() > 40 ? typed.substring(0, 40) : typed;
		final String wanted = query.toLowerCase(Locale.ROOT);
		final boolean byId = wanted.matches("\\d{1,7}");
		final List<GmPages.Row> found = new ArrayList<>();
		if (byId || (wanted.length() >= 2))
		{
			if (monsters)
			{
				for (NpcTemplate npc : NpcData.getInstance().getTemplates(n -> monster(n.getType()) && (byId ? (n.getId() == Integer.parseInt(wanted)) : n.getName().toLowerCase(Locale.ROOT).contains(wanted))))
				{
					found.add(new GmPages.Row(npc.getId(), npc.getName(), Integer.toString(npc.getLevel()), ""));
				}
			}
			else
			{
				for (ItemTemplate item : ItemData.getInstance().getAllItems())
				{
					if ((item != null) && (byId ? (item.getId() == Integer.parseInt(wanted)) : item.getName().toLowerCase(Locale.ROOT).contains(wanted)))
					{
						found.add(new GmPages.Row(item.getId(), item.getName(), (item.getCrystalType() == CrystalType.NONE) ? "-" : item.getCrystalType().name(), ""));
					}
				}
			}
		}
		found.sort(Comparator.comparingInt(row -> row.id));
		final int count = pages(found.size(), GmPages.FOUND_ROWS);
		final int at = clamp(page, count);
		final List<GmPages.Row> rows = slice(found, at, GmPages.FOUND_ROWS);
		return monsters ? pages.monsters(rows, query, at, count) : pages.items(rows, query, at, count);
	}

	private static boolean monster(String type)
	{
		return type.endsWith("Monster") || type.equals("RaidBoss") || type.equals("GrandBoss") || type.equals("Chest");
	}

	private static String bots(GmPages pages, int tab, int page, String find)
	{
		final GmPages.Bots bots = new GmPages.Bots();
		final LivingPopulationManager population = LivingPopulationManager.getInstance();
		final List<GmPages.Row> all = new ArrayList<>();
		bots.running = population.isRunning();
		if (!bots.running)
		{
			return pages.bots(bots, tab, all, "", 1, 1);
		}
		final List<String[]> hot = population.hotBots();
		final List<String[]> stuck = population.stuckBots();
		bots.total = population.botCount();
		bots.live = hot.size();
		bots.stuck = stuck.size();
		bots.speed = LivingClock.speed();
		bots.export = population.analysisExportOn();
		final String wanted = find.toLowerCase(Locale.ROOT);
		if (tab == 3)
		{
			for (CustomBots.Design design : population.customDesigns())
			{
				if (design.name().toLowerCase(Locale.ROOT).contains(wanted))
				{
					final PlayerClass playerClass = PlayerClass.getPlayerClass(design.classId());
					final GmPages.Row row = new GmPages.Row(design.id(), design.name(), Integer.toString(design.startLevel()), (playerClass == null) ? "" : ClassListData.getInstance().getClass(playerClass).getClassName());
					row.on = design.enabled();
					all.add(row);
				}
			}
		}
		else
		{
			for (String[] bot : (tab == 2) ? stuck : hot)
			{
				if (!bot[0].toLowerCase(Locale.ROOT).contains(wanted))
				{
					continue;
				}
				final GmPages.Row row;
				if (tab == 2)
				{
					final LivingPopulationManager.Watched watched = population.watched(bot[0]);
					row = new GmPages.Row(0, bot[0], (watched == null) ? "" : Integer.toString(watched.level()), bot[1] + "s " + bot[2]);
				}
				else
				{
					row = new GmPages.Row(0, bot[0], bot[1], bot[2]);
					row.on = !bot[3].isEmpty();
				}
				all.add(row);
			}
			if (tab == 1)
			{
				for (String[] bot : population.coldBots())
				{
					if (bot[0].toLowerCase(Locale.ROOT).contains(wanted))
					{
						final GmPages.Row row = new GmPages.Row(0, bot[0], bot[2], "");
						row.cold = true;
						all.add(row);
					}
				}
				all.sort(Comparator.comparing((GmPages.Row row) -> row.name, String.CASE_INSENSITIVE_ORDER));
			}
		}
		final int count = pages(all.size(), GmPages.BOT_ROWS);
		final int at = clamp(page, count);
		final List<GmPages.Row> shown = slice(all, at, GmPages.BOT_ROWS);
		for (GmPages.Row row : shown)
		{
			if (row.cold)
			{
				// for the shown rows only: watched() walks the whole bot list
				final LivingPopulationManager.Watched watched = population.watched(row.name);
				row.info = (watched == null) ? "" : watched.doing();
			}
		}
		return pages.bots(bots, tab, shown, find, at, count);
	}

	private static List<GmPages.Row> grandBosses()
	{
		final List<GmPages.Row> rows = new ArrayList<>();
		for (int id : GRAND_BOSSES)
		{
			final NpcTemplate boss = NpcData.getInstance().getTemplate(id);
			if (boss == null)
			{
				continue;
			}
			final StatSet info = GrandBossManager.getInstance().getStatSet(id);
			final long back = (info == null) ? 0 : (info.getLong("respawn_time", 0) - System.currentTimeMillis());
			final GmPages.Row row = new GmPages.Row(id, boss.getName(), "", (info == null) ? "No Data" : (back > 0) ? "Dead, Back In " + span(back) : "Alive");
			row.on = (info != null) && (back <= 0);
			row.respawn = (back > 0) && ((id == ANTHARAS) || (id == BAIUM));
			rows.add(row);
		}
		return rows;
	}

	private static List<GmPages.Row> castles()
	{
		final SimpleDateFormat date = new SimpleDateFormat("yyyy-MM-dd HH:mm");
		final List<GmPages.Row> rows = new ArrayList<>();
		for (Castle castle : CastleManager.getInstance().getCastles())
		{
			final Clan owner = castle.getOwner();
			final Date siege = (castle.getSiegeDate() == null) ? null : castle.getSiegeDate().getTime();
			rows.add(new GmPages.Row(castle.getResidenceId(), castle.getName(), (siege == null) ? "Not Set" : date.format(siege), (owner == null) ? "NPC" : owner.getName()));
		}
		return rows;
	}

	private static GmPages.Olympiad olympiad()
	{
		final Olympiad source = Olympiad.getInstance();
		final GmPages.Olympiad o = new GmPages.Olympiad();
		o.cycle = source.getCurrentCycle();
		o.period = source.isOlympiadEnd() ? "Validation" : source.inCompPeriod() ? "Competition, Matches Open" : "Competition";
		o.ends = span(Math.max(0, source.getMillisToOlympiadEnd()));
		return o;
	}

	private static GmPages.Signs signs()
	{
		final GmPages.Signs s = new GmPages.Signs();
		s.cycle = SevenSigns.getInstance().getCurrentCycle();
		s.period = SevenSigns.getInstance().getCurrentPeriodName();
		s.mammon = SevenSigns.getInstance().isSealValidationPeriod();
		return s;
	}

	private static GmPages.ServerInfo server()
	{
		final GmPages.ServerInfo s = new GmPages.ServerInfo();
		s.players = humans().size();
		s.uptime = span(System.currentTimeMillis() - GameServer.getStartTime());
		final Runtime runtime = Runtime.getRuntime();
		final double gb = 1024 * 1024 * 1024;
		s.memory = String.format(Locale.ROOT, "%.1f / %.1f GB", (runtime.totalMemory() - runtime.freeMemory()) / gb, runtime.maxMemory() / gb);
		s.gmOnly = GeneralConfig.SERVER_GMONLY;
		return s;
	}

	/** "6d 4h", "9h 40m" or "5m". */
	static String span(long ms)
	{
		final long minutes = ms / 60000;
		if (minutes >= 1440)
		{
			return (minutes / 1440) + "d " + ((minutes % 1440) / 60) + "h";
		}
		return (minutes >= 60) ? (minutes / 60) + "h " + (minutes % 60) + "m" : minutes + "m";
	}

	private static int index(String[] tabs, String word)
	{
		for (int i = 0; i < tabs.length; i++)
		{
			if (tabs[i].equalsIgnoreCase(word))
			{
				return i;
			}
		}
		return 0;
	}

	private static int number(String[] p, int i, int otherwise)
	{
		try
		{
			return (p.length > i) ? Integer.parseInt(p[i]) : otherwise;
		}
		catch (NumberFormatException e)
		{
			return otherwise;
		}
	}

	/** The typed search text: everything from word {@code from}, without markup or bypass variables. */
	private static String rest(String[] p, int from)
	{
		final StringBuilder b = new StringBuilder();
		for (int i = from; i < p.length; i++)
		{
			b.append((i > from) ? " " : "").append(p[i]);
		}
		return b.toString().replaceAll("[<>\"\\$\\\\]", "").trim();
	}

	private static int pages(int rows, int perPage)
	{
		return Math.max(1, (rows + perPage - 1) / perPage);
	}

	private static int clamp(int page, int pages)
	{
		return Math.max(1, Math.min(page, pages));
	}

	private static <T> List<T> slice(List<T> list, int page, int perPage)
	{
		return list.subList(Math.min(list.size(), (page - 1) * perPage), Math.min(list.size(), page * perPage));
	}

	// ---------------------------------------------------------------- the live server side of the actions

	private static final class Live implements GmActions.Gm
	{
		private final Player _player;

		Live(Player player)
		{
			_player = player;
		}

		private Player targetPlayer()
		{
			final WorldObject target = _player.getTarget();
			return ((target != null) && target.isPlayer()) ? target.asPlayer() : null;
		}

		@Override
		public boolean allowed()
		{
			return _player.isGM() && may("admin_admin");
		}

		@Override
		public String name()
		{
			return _player.getName();
		}

		@Override
		public int ownId()
		{
			return _player.getObjectId();
		}

		@Override
		public int targetId()
		{
			return (_player.getTarget() == null) ? 0 : _player.getTarget().getObjectId();
		}

		@Override
		public String playerTarget()
		{
			final Player target = targetPlayer();
			return (target == null) ? null : target.getName();
		}

		@Override
		public String targetAccount()
		{
			final Player target = targetPlayer();
			return ((target == null) || (target.getClient() == null)) ? null : target.getAccountName();
		}

		@Override
		public boolean npcTarget()
		{
			return (_player.getTarget() != null) && _player.getTarget().isNpc();
		}

		@Override
		public void stock(String command)
		{
			AdminCommandHandler.getInstance().onCommand(_player, command, true);
		}

		@Override
		public boolean confirms(String command)
		{
			return AdminData.getInstance().requireConfirm(command);
		}

		@Override
		public boolean may(String command)
		{
			return AdminData.getInstance().hasAccess(command, _player.getAccessLevel());
		}

		@Override
		public void audit(String action)
		{
			if (GeneralConfig.GMAUDIT)
			{
				final WorldObject target = _player.getTarget();
				GMAudit.logAction(_player.getName() + " [" + _player.getObjectId() + "]", action, (target != null) ? target.getName() : "no-target");
			}
		}

		@Override
		public void say(String text)
		{
			_player.sendMessage(text);
		}

		@Override
		public void toggleSilence()
		{
			_player.setSilenceMode(!_player.isSilenceMode());
			_player.sendPacket(_player.isSilenceMode() ? SystemMessageId.MESSAGE_REFUSAL_MODE : SystemMessageId.MESSAGE_ACCEPTANCE_MODE);
		}

		@Override
		public void toggleDiet()
		{
			_player.setDietMode(!_player.getDietMode());
			_player.refreshOverloaded();
			say("Diet mode " + (_player.getDietMode() ? "on" : "off"));
		}

		@Override
		public void toggleTradeRefusal()
		{
			_player.setTradeRefusal(!_player.getTradeRefusal());
			say("Trade refusal " + (_player.getTradeRefusal() ? "enabled" : "disabled"));
		}

		@Override
		public void gmList(boolean listed)
		{
			AdminData.getInstance().addGm(_player, !listed);
			say(listed ? "Registered into GM list." : "Removed from GM list.");
		}

		@Override
		public boolean hidden()
		{
			return _player.isInvisible();
		}

		@Override
		public boolean gmListed()
		{
			return AdminData.getInstance().getAllGms(false).contains(_player);
		}

		@Override
		public void addExpSp(long exp, long sp)
		{
			final Player target = targetPlayer();
			if (target != null)
			{
				final long points = Math.min(sp, PlayerConfig.MAX_SP);
				target.sendMessage("Admin is adding you " + exp + " xp and " + points + " sp.");
				target.addExpAndSp(exp, points);
				say("Added " + exp + " xp and " + points + " sp to " + target.getName() + ".");
			}
		}

		@Override
		public void gmOnly(boolean on)
		{
			// what //server_gm_only and //server_all do, without their login window
			LoginServerThread.getInstance().setServerStatus(on ? ServerStatus.STATUS_GM_ONLY : ServerStatus.STATUS_AUTO);
			GeneralConfig.SERVER_GMONLY = on;
			say(on ? "Server is now GM only" : "Server is not GM only anymore");
		}

		@Override
		public void giveSelf(int itemId, int count)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			if (item == null)
			{
				say("This item doesn't exist.");
			}
			else if ((count > 10) && !item.isStackable())
			{
				say("This item does not stack - Creation aborted.");
			}
			else
			{
				_player.getInventory().addItem(ItemProcessType.REWARD, itemId, count, _player, _player);
				_player.sendItemList(false);
				say("You have spawned " + count + " " + item.getName() + "(" + itemId + ") in " + _player.getName() + " inventory.");
			}
		}

		@Override
		public void npcInfo()
		{
			final IActionShiftHandler shiftClick = ActionShiftHandler.getInstance().getHandler(InstanceType.Npc);
			if (shiftClick != null)
			{
				shiftClick.onAction(_player, _player.getTarget(), false); // the stock shift-click window
			}
		}

		@Override
		public int[] town(int index)
		{
			final List<String> towns = towns();
			if ((index < 0) || (index >= towns.size()))
			{
				return null;
			}
			final Location town = CommunityBoardConfig.COMMUNITY_AVAILABLE_TELEPORTS.get(towns.get(index));
			return new int[] {town.getX(), town.getY(), town.getZ()};
		}

		@Override
		public int[] raid(int bossId)
		{
			final RaidBoss boss = RaidBossSpawnManager.getInstance().getBosses().get(bossId);
			if ((boss != null) && !boss.isDead())
			{
				return new int[] {boss.getX(), boss.getY(), boss.getZ()};
			}
			final Spawn spawn = RaidBossSpawnManager.getInstance().getSpawns().get(bossId);
			return (spawn == null) ? null : new int[] {spawn.getX(), spawn.getY(), spawn.getZ()};
		}

		@Override
		public boolean population()
		{
			return LivingPopulationManager.getInstance().isRunning();
		}

		@Override
		public void botWatch(String name)
		{
			for (String line : LivingPopulationManager.getInstance().watchBot(_player, name))
			{
				say(line);
			}
		}

		@Override
		public void botGoto(String name)
		{
			say(LivingPopulationManager.getInstance().gotoBot(_player, name));
		}

		@Override
		public void botKeep(String name, boolean keep)
		{
			say(LivingPopulationManager.getInstance().setBotHot(_player, name, keep));
		}

		@Override
		public void botDetails(String name)
		{
			for (String line : LivingPopulationManager.getInstance().botDetailLines(name, 8))
			{
				say(line);
			}
		}

		@Override
		public void simSpeed(int speed)
		{
			say(LivingPopulationManager.getInstance().setSimSpeed(speed));
		}

		@Override
		public void newRun()
		{
			say(LivingPopulationManager.getInstance().startAnalysisRun());
		}

		@Override
		public void custom(String name, boolean on)
		{
			say(LivingPopulationManager.getInstance().customAction(CustomBots.ADMIN, on ? "on" : "off", name, Map.of(), -1));
		}
	}
}
