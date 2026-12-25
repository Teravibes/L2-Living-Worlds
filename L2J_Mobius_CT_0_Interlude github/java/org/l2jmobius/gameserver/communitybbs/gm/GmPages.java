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

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.l2jmobius.gameserver.communitybbs.BoardKit;
import org.l2jmobius.gameserver.communitybbs.BoardKit.Style;

/**
 * The GM Panel's pages: pure html from plain data, built with {@link BoardKit}, so the board's send hook gives the Interlude
 * client its own buttons and widths. Every bypass is a page view or "do &lt;key&gt; &lt;values&gt;" (see {@link GmActions}).
 */
public final class GmPages
{
	static final String CMD = "_bbs_gm";
	/** Sidebar entries, in order; also the first word of each view. */
	static final String[] SECTIONS = {"Me", "Target", "Go", "Create", "Bots", "World", "Server"};
	static final String[] TARGET_TABS = {"Overview", "Skills", "Items", "Quests", "Punish"};
	static final String[] GO_TABS = {"Towns", "Raids", "Players", "Bots", "Position"};
	static final String[] GO_LABELS = {"Towns", "Raid Bosses", "Players", "Bots", "Position"};
	static final String[] CREATE_TABS = {"Items", "Monsters"};
	static final String[] BOT_TABS = {"Live", "All", "Stuck", "Custom"};
	static final String[] WORLD_TABS = {"Bosses", "Castles", "Olympiad", "Signs", "Tools"};
	/** Raid boss level brackets; the first one also holds every boss below it. */
	static final String[] BRACKETS = {"20-29", "30-39", "40-49", "50-59", "60-69", "70+"};
	static final int RAID_ROWS = 8;
	static final int PLAYER_ROWS = 8;
	static final int FOUND_ROWS = 7;
	static final int TOWN_ROWS = 27;
	/** Five: a sixth row of three buttons takes the page over the size cap. */
	static final int BOT_ROWS = 5;
	private static final int CW = BoardKit.CONTENT_W;
	private static final String TEXT = "D8D2C4";
	/** The column of a heading's note. */
	private static final int NOTE_W = 200;
	/** Five tabs must fit beside the sidebar. */
	private static final int TAB_W = 106;
	/** The board window's tab strip covers the top of a Classic page, further down than the panel's title starts. */
	private static final int TOP_SPACE = 20;

	/** The Interlude client draws every button alike, so there a state that is only a colour is also written out. */
	private final boolean _classic;
	/** The Home button's bypass: what opens the board's current home. */
	private final String _home;

	public GmPages(boolean classic, String home)
	{
		_classic = classic;
		_home = home;
	}

	// ---------------------------------------------------------------- data

	static final class Me
	{
		String name;
		int level;
		boolean invisible;
		boolean invul;
		boolean silence;
		boolean diet;
		boolean refuseTrades;
		boolean gmListed;
		int haste;
		/** The two GM special skill settings differ: else //switch_gm_buffs does nothing. */
		boolean gmBuffs;
	}

	static final class Target
	{
		int id;
		String name;
		boolean player;
		int level;
		int npcId;
		String className = "";
		String clan = "";
		String hp = "";
		String mp = "";
		String cp = "";
		int karma;
		int pvp;
		int pk;
		long patk;
		long pdef;
		long speed;
		boolean living;
		boolean kept;
		String doing = "";
		/** The server's premium system is on. */
		boolean premium;
		/** PC Cafe points are on. */
		boolean pcCafe;
	}

	/** A list row: a town, a raid boss, a player, an item, a monster, a bot, a design, a castle. Unused fields stay empty. */
	static final class Row
	{
		int id;
		String name = "";
		String level = "";
		String info = "";
		/** Alive raid or grand boss, kept bot, design that is on. */
		boolean on;
		/** Grand boss that can be respawned from here. */
		boolean respawn;
		/** Bot without a character in the world, on the All tab. */
		boolean cold;

		Row(int id, String name, String level, String info)
		{
			this.id = id;
			this.name = name;
			this.level = level;
			this.info = info;
		}
	}

	static final class Bots
	{
		boolean running;
		int total;
		int live;
		int stuck;
		int speed = 1;
		boolean export;
	}

	static final class Olympiad
	{
		int cycle;
		String period = "";
		String ends = "";
	}

	static final class Signs
	{
		int cycle;
		String period = "";
		/** Mammon can only be found in the seal validation period. */
		boolean mammon;
	}

	static final class ServerInfo
	{
		int players;
		String uptime = "";
		String memory = "";
		boolean gmOnly;
	}

	// ---------------------------------------------------------------- screens

	String me(Me me)
	{
		final StringBuilder b = new StringBuilder();
		heading(b, "Status", _classic ? "Green = on" : "");
		grid(b, 3, toggle("Invisible", "invis", me.invisible), toggle("Invulnerable", "invul", me.invul), toggle("Block Whispers", "silence", me.silence), toggle("No Weight Limit", "diet", me.diet), toggle("Refuse Trades", "trades", me.refuseTrades), toggle("On GM List", "gmlist", me.gmListed));
		heading(b, "Super Haste", "");
		final String[][] haste = new String[5][];
		for (int i = 0; i < 5; i++)
		{
			haste[i] = new String[] {(i == 0) ? "Off" : Integer.toString(i), CMD + " do haste " + i};
		}
		picks(b, haste, me.haste);
		heading(b, "Yourself", "");
		final String heal = action("Full Heal", "selfheal", 170, Style.GREEN);
		final String unbuff = action("Remove Buffs", "unbuff", 170, Style.RED);
		if (me.gmBuffs)
		{
			grid(b, 3, heal, action("GM Buffs", "gmbuffs", 170, Style.BLUE), unbuff);
		}
		else
		{
			grid(b, 3, heal, unbuff);
		}
		heading(b, "Mount", "");
		grid(b, 3, action("Strider", "strider", 170, Style.BROWN), action("Wyvern", "wyvern", 170, Style.BROWN), action("Dismount", "dismount", 170, Style.BROWN));
		heading(b, "GM Chat", "");
		row(b, new int[] {CW - 110, 110}, edit("t", 440), action("Send", "chat $t", 96, Style.GREEN));
		return page(me.name + ", Level " + me.level, 0, b);
	}

	/**
	 * @param t the current target, or null
	 * @param sure Remove All Skills was pressed once: its button now runs it
	 */
	String target(Target t, int tab, boolean sure)
	{
		final StringBuilder b = new StringBuilder();
		if (t == null)
		{
			line(b, "No target. Type a player's name.");
			boxRow(b, "p", 300, action("Target", "target $p", 120, Style.GREEN));
			heading(b, "Undo A Punishment", "Name, or account name");
			row(b, new int[] {CW}, edit("u", 300));
			grid(b, 4, action("Unban Chat", "offunchat $u", 140, Style.BROWN), action("Unjail", "offunjail $u", 140, Style.BROWN), action("Unban Character", "offunbanchar $u", 140, Style.BROWN), action("Unban Account", "offunbanacc $u", 140, Style.BROWN));
			grid(b, 3, view("Refresh", "target", 96));
			return page("No Target", 1, b);
		}
		final String status = "Target: " + t.name;
		if (!t.player)
		{
			row(b, new int[] {260, CW - 260}, gold(cut(t.name, 260)), text(cut("Id " + t.npcId + ", Level " + t.level, CW - 260)));
			row(b, new int[] {60, CW - 60}, dim("HP"), text(cut(t.hp, CW - 60)));
			grid(b, 4, onTarget("Heal", "npcheal", t, "", 120, Style.GREEN), onTarget("Kill", "kill", t, "", 120, Style.RED), onTarget("Delete", "delete", t, "", 120, Style.RED), onTarget("Info", "info", t, "", 120, Style.BROWN));
			grid(b, 3, view("Refresh", "target", 96));
			return page(status, 1, b);
		}
		tabs(b, "target", TARGET_TABS, TARGET_TABS, tab, TAB_W);
		switch (tab)
		{
			case 1:
				heading(b, "Skills", "Opens stock windows");
				grid(b, 3, onTarget("Skill Menu", "skills", t, "", 170, Style.BROWN), onTarget("Give All Skills", "giveskills", t, "", 170, Style.GREEN), onTarget("Give Clan Skills", "clanskills", t, "", 170, Style.GREEN), onTarget("Reset Skills", "resetskills", t, "", 170, Style.BROWN), sure ? onTarget("Really Remove?", "removeskills", t, "", 170, Style.RED) : BoardKit.button("Remove All Skills", CMD + " target skills sure", 170, Style.RED));
				break;
			case 2:
				heading(b, "Items", "Opens stock windows");
				grid(b, 3, onTarget("Item Window", "itemwindow", t, "", 170, Style.BROWN), onTarget("Enchant", "enchant", t, "", 170, Style.BLUE), view("Give Items", "create items", 170));
				premium(b, t);
				break;
			case 3:
				heading(b, "Quests", "Opens a stock window");
				grid(b, 3, onTarget("Quest Window", "quests", t, "", 170, Style.BROWN));
				break;
			case 4:
				heading(b, "Punish", "Empty = no end");
				row(b, new int[] {70, CW - 70}, dim("Minutes"), edit("m", 120));
				grid(b, 3, onTarget("Chat Ban", "chatban", t, " $m", 170, Style.RED), onTarget("Unban Chat", "unchat", t, "", 170, Style.GREEN), "&nbsp;", onTarget("Jail", "jail", t, " $m", 170, Style.RED), onTarget("Unjail", "unjail", t, "", 170, Style.GREEN), "&nbsp;", onTarget("Ban Character", "banchar", t, "", 170, Style.RED), onTarget("Unban Character", "unbanchar", t, "", 170, Style.GREEN), "&nbsp;", onTarget("Ban Account", "banacc", t, "", 170, Style.RED), onTarget("Unban Account", "unbanacc", t, "", 170, Style.GREEN), "&nbsp;", onTarget("Kick", "kick", t, "", 170, Style.RED));
				break;
			default:
				overview(b, t);
				break;
		}
		return page(status, 1, b);
	}

	/** The Items tab's account buttons; nothing while the premium system and PC Cafe points are both off. */
	private static void premium(StringBuilder b, Target t)
	{
		final List<String> buttons = new ArrayList<>();
		if (t.premium)
		{
			heading(b, "Premium", "");
			buttons.add(onTarget("Add 1 Month", "premium1", t, "", 170, Style.GREEN));
			buttons.add(onTarget("Add 2 Months", "premium2", t, "", 170, Style.GREEN));
			buttons.add(onTarget("Add 3 Months", "premium3", t, "", 170, Style.GREEN));
			buttons.add(onTarget("Info", "premiuminfo", t, "", 170, Style.BROWN));
			buttons.add(onTarget("Remove", "premiumremove", t, "", 170, Style.RED));
		}
		if (t.pcCafe)
		{
			buttons.add(onTarget("PC Points", "pcpoints", t, "", 170, Style.BROWN));
		}
		grid(b, 3, buttons.toArray(new String[0]));
	}

	private void overview(StringBuilder b, Target t)
	{
		row(b, new int[] {170, 258, 143}, gold(cut(t.name, 170)), text(cut("Level " + t.level + " " + t.className, 258)), t.living ? BoardKit.font(BoardKit.GREEN, "Living Bot, Live") : "&nbsp;");
		final List<String[]> stats = new ArrayList<>();
		stats.add(new String[] {dim("HP"), text(cut(t.hp, 140)), dim("Clan"), text(cut(t.clan, 164)), dim("P. Atk"), text(cut(num(t.patk), 74))});
		stats.add(new String[] {dim("MP"), text(cut(t.mp, 140)), dim("Karma"), text(cut(num(t.karma), 164)), dim("P. Def"), text(cut(num(t.pdef), 74))});
		stats.add(new String[] {dim("CP"), text(cut(t.cp, 140)), dim("PvP / PK"), text(cut(t.pvp + " / " + t.pk, 164)), dim("Speed"), text(cut(num(t.speed), 74))});
		BoardKit.table(b, CW, new int[] {50, 140, 80, 164, 65, 74}, stats);
		heading(b, "Quick Actions", "");
		grid(b, 6, onTarget("Heal", "heal", t, "", 90, Style.GREEN), onTarget("Resurrect", "res", t, "", 90, Style.GREEN), onTarget("Buff", "buff", t, " $v", 90, Style.BLUE), onTarget("Go To", "goto", t, "", 90, Style.BROWN), onTarget("Recall", "recall", t, "", 90, Style.BROWN), onTarget("Kill", "kill", t, "", 90, Style.RED));
		heading(b, "Change", "Type, then press");
		final List<String[]> change = new ArrayList<>();
		change.add(new String[] {edit("v", 150), onTarget("Level", "level", t, " $v", 96, Style.BROWN), onTarget("Class", "class", t, " $v", 96, Style.BROWN), onTarget("Karma", "karma", t, " $v", 96, Style.BROWN), onTarget("Title", "title", t, " $v", 96, Style.BROWN)});
		change.add(new String[] {"&nbsp;", onTarget("Name", "name", t, " $v", 96, Style.BROWN), onTarget("Add Exp", "exp", t, " $v", 96, Style.BROWN), onTarget("Add SP", "sp", t, " $v", 96, Style.BROWN), onTarget("Noblesse", "noble", t, "", 96, Style.BROWN)});
		BoardKit.table(b, CW, new int[] {163, 102, 102, 102, 102}, change);
		if (t.living)
		{
			heading(b, "Bot", cut(capital(t.doing), NOTE_W));
			grid(b, 4, action("Watch", "bwatch " + BoardKit.clean(t.name), 120, Style.BROWN), t.kept ? action("Send Cold", "bcold " + BoardKit.clean(t.name), 120, Style.BLUE) : action("Keep Live", "bkeep " + BoardKit.clean(t.name), 120, Style.GREEN), action("Decisions", "bdetails " + t.name, 120, Style.BROWN), view("Refresh", "target", 96));
		}
		else
		{
			grid(b, 4, view("Refresh", "target", 96));
		}
	}

	/** Go, Towns: {@code towns} holds this page's towns only, with the catalog index as id. */
	String towns(List<Row> towns, int page, int pages)
	{
		final StringBuilder b = new StringBuilder();
		tabs(b, "go", GO_TABS, GO_LABELS, 0, TAB_W);
		if (towns.isEmpty())
		{
			line(b, "No town in CommunityTeleportList.");
		}
		final String[] buttons = new String[towns.size()];
		for (int i = 0; i < towns.size(); i++)
		{
			buttons[i] = action(shorten(BoardKit.clean(towns.get(i).name), 19), "town " + towns.get(i).id, 170, Style.BROWN);
		}
		grid(b, 3, buttons);
		pager(b, "go towns ", "", page, pages);
		return page("Go", 2, b);
	}

	/** @param rows the rows of this page only */
	String raids(List<Row> rows, int bracket, String find, int page, int pages)
	{
		final StringBuilder b = new StringBuilder();
		tabs(b, "go", GO_TABS, GO_LABELS, 1, TAB_W);
		final String[][] brackets = new String[BRACKETS.length][];
		for (int i = 0; i < BRACKETS.length; i++)
		{
			brackets[i] = new String[] {BRACKETS[i], CMD + " go raids " + i + " 1"};
		}
		picks(b, brackets, find.isEmpty() ? bracket : -1);
		boxRow(b, "q", 200, view("Find", "go raids " + bracket + " 1 $q", 96));
		final int[] w = {225, 50, 185, 113};
		final List<String[]> list = new ArrayList<>();
		list.add(new String[] {dim("Boss"), dim("Level"), dim("State"), "&nbsp;"});
		for (Row r : rows)
		{
			list.add(new String[] {gold(cut(r.name, w[0])), text(cut(r.level, w[1])), r.on ? green(cut(r.info, w[2])) : dim(cut(r.info, w[2])), action("Go To", "raid " + r.id, 90, Style.BROWN)});
		}
		table(b, w, list, "No raid boss here.");
		pager(b, "go raids " + bracket + " ", find.isEmpty() ? "" : " " + find, page, pages);
		return page("Go", 2, b);
	}

	String players(List<Row> rows, String find, int page, int pages)
	{
		final StringBuilder b = new StringBuilder();
		tabs(b, "go", GO_TABS, GO_LABELS, 2, TAB_W);
		boxRow(b, "q", 200, view("Find", "go players 1 $q", 96));
		final int[] w = {150, 48, 175, 100, 100};
		final List<String[]> list = new ArrayList<>();
		list.add(new String[] {dim("Player"), dim("Level"), dim("Class"), "&nbsp;", "&nbsp;"});
		for (Row r : rows)
		{
			list.add(new String[] {gold(cut(r.name, w[0])), text(cut(r.level, w[1])), text(cut(r.info, w[2])), action("Go To", "pgoto " + BoardKit.clean(r.name), 90, Style.BROWN), action("Recall", "precall " + BoardKit.clean(r.name), 90, Style.BLUE)});
		}
		table(b, w, list, "No player online.");
		pager(b, "go players ", find.isEmpty() ? "" : " " + find, page, pages);
		return page("Go", 2, b);
	}

	String position(int x, int y, int z)
	{
		final StringBuilder b = new StringBuilder();
		tabs(b, "go", GO_TABS, GO_LABELS, 4, TAB_W);
		heading(b, "You Are At", "");
		line(b, x + " " + y + " " + z);
		heading(b, "Go To", "Type x y z");
		row(b, new int[] {CW - 110, 110}, edit("xyz", 300), action("Go", "move $xyz", 96, Style.GREEN));
		return page("Go", 2, b);
	}

	String items(List<Row> rows, String query, int page, int pages)
	{
		final StringBuilder b = new StringBuilder();
		tabs(b, "create", CREATE_TABS, CREATE_TABS, 0, TAB_W);
		row(b, new int[] {90, 200, 110, 75, 98}, dim("Name Or ID"), edit("q", 190), view("Search", "create items 1 $q", 96), dim("Quantity"), edit("n", 80));
		final int[] w = {204, 48, 57, 130, 130};
		final List<String[]> list = new ArrayList<>();
		list.add(new String[] {dim("Item"), dim("Grade"), dim("ID"), "&nbsp;", "&nbsp;"});
		for (Row r : rows)
		{
			list.add(new String[] {gold(cut(r.name, w[0])), text(cut(r.level, w[1])), dim(cut(Integer.toString(r.id), w[2])), action("Give Me", "giveme " + r.id + " $n", 120, Style.GREEN), action("Give Target", "givet " + r.id + " $n", 120, Style.BLUE)});
		}
		table(b, w, list, query.isEmpty() ? "Type at least 2 letters, or an id." : "Nothing found.");
		pager(b, "create items ", " " + query, page, pages);
		return page("Create", 3, b);
	}

	String monsters(List<Row> rows, String query, int page, int pages)
	{
		final StringBuilder b = new StringBuilder();
		tabs(b, "create", CREATE_TABS, CREATE_TABS, 1, TAB_W);
		row(b, new int[] {90, 200, 110, 75, 98}, dim("Name Or ID"), edit("q", 190), view("Search", "create monsters 1 $q", 96), dim("Count"), edit("n", 80));
		final int[] w = {283, 60, 90, 140};
		final List<String[]> list = new ArrayList<>();
		list.add(new String[] {dim("Monster"), dim("Level"), dim("ID"), "&nbsp;"});
		for (Row r : rows)
		{
			list.add(new String[] {gold(cut(r.name, w[0])), text(cut(r.level, w[1])), dim(cut(Integer.toString(r.id), w[2])), action("Spawn", "spawn " + r.id + " $n", 120, Style.GREEN)});
		}
		table(b, w, list, query.isEmpty() ? "Type at least 2 letters, or an id." : "Nothing found.");
		pager(b, "create monsters ", " " + query, page, pages);
		line(b, "A spawn is temporary: no respawn, gone at restart.");
		return page("Create", 3, b);
	}

	/** @param rows the rows of this page only; {@code on} is kept (bots) or switched on (designs) */
	String bots(Bots bots, int tab, List<Row> rows, String find, int page, int pages)
	{
		final StringBuilder b = new StringBuilder();
		if (!bots.running)
		{
			line(b, "The Living Population is not running.");
			return page("Bots", 4, b);
		}
		tabs(b, "bots", BOT_TABS, new String[] {"Live (" + bots.live + ")", "All (" + bots.total + ")", "Stuck (" + bots.stuck + ")", "Custom"}, tab, BoardKit.TAB_W);
		boxRow(b, "q", 160, view("Find", "bots " + BOT_TABS[tab].toLowerCase(Locale.ROOT) + " 1 $q", 96));
		final List<String[]> list = new ArrayList<>();
		if (tab == 3)
		{
			final int[] w = {148, 145, 100, 57, 120};
			list.add(new String[] {dim("Design"), dim("Class"), dim("Start Level"), dim("State"), "&nbsp;"});
			for (Row r : rows)
			{
				list.add(new String[] {gold(cut(r.name, w[0])), text(cut(r.info, w[1])), text(cut(r.level, w[2])), r.on ? green("On") : dim("Off"), r.on ? action("Off", "custom " + BoardKit.clean(r.name) + " off", 90, Style.RED) : action("On", "custom " + BoardKit.clean(r.name) + " on", 90, Style.GREEN)});
			}
			table(b, w, list, "No custom bot.");
		}
		else
		{
			final int[] w = {142, 48, 164, 72, 72, 72};
			list.add(new String[] {dim("Bot"), dim("Level"), dim("Doing"), "&nbsp;", "&nbsp;", "&nbsp;"});
			for (Row r : rows)
			{
				final String doing = cut(capital(r.info), w[2]);
				list.add(new String[] {gold(cut(r.name, w[0])), text(cut(r.level, w[1])), r.cold ? dim(doing) : r.on ? green(doing) : text(doing), action("Go To", "bgoto " + BoardKit.clean(r.name), 66, Style.BROWN), action("Watch", "bwatch " + BoardKit.clean(r.name), 66, Style.BROWN), r.on ? action("Cold", "bcold " + BoardKit.clean(r.name), 66, Style.BLUE) : action("Keep", "bkeep " + BoardKit.clean(r.name), 66, Style.GREEN)});
			}
			final String live = find.isEmpty() ? "No live bot." : "No live bot. Try the All tab.";
			table(b, w, list, (tab == 0) ? live : (tab == 1) ? "No bot." : "No bot is stuck.");
		}
		pager(b, "bots " + BOT_TABS[tab].toLowerCase(Locale.ROOT) + " ", find.isEmpty() ? "" : " " + find, page, pages);
		heading(b, "Sim Speed", "Bots stay cold above 1x");
		final int[] speeds = {1, 10, 50, 100};
		final String[][] items = new String[speeds.length][];
		int lit = -1;
		for (int i = 0; i < speeds.length; i++)
		{
			items[i] = new String[] {speeds[i] + "x", CMD + " do speed " + speeds[i]};
			lit = (speeds[i] == bots.speed) ? i : lit;
		}
		picks(b, items, lit);
		if (bots.export)
		{
			row(b, new int[] {110, CW - 110}, action("New Run", "newrun", 96, Style.BROWN), dim("Starts a clean analysis export"));
		}
		return page(bots.total + " Bots - " + bots.live + " Live - " + bots.stuck + " Stuck - Sim Speed " + bots.speed + "x", 4, b);
	}

	String grandBosses(List<Row> rows)
	{
		final StringBuilder b = new StringBuilder();
		worldTabs(b, 0);
		final List<String[]> list = new ArrayList<>();
		final int[] w = {140, 223, 105, 105};
		list.add(new String[] {dim("Boss"), dim("State"), "&nbsp;", "&nbsp;"});
		for (Row r : rows)
		{
			list.add(new String[] {gold(cut(r.name, w[0])), r.on ? green(cut(r.info, w[1])) : dim(cut(r.info, w[1])), action("Details", "grandboss " + r.id, 90, Style.BROWN), r.respawn ? action("Respawn", "bossrespawn " + r.id, 90, Style.GREEN) : "&nbsp;"});
		}
		table(b, w, list, "No grand boss.");
		return page("World", 5, b);
	}

	/** {@code info} is the owner, {@code level} the next siege. */
	String castles(List<Row> rows)
	{
		final StringBuilder b = new StringBuilder();
		worldTabs(b, 1);
		final List<String[]> list = new ArrayList<>();
		final int[] w = {110, 178, 180, 105};
		list.add(new String[] {dim("Castle"), dim("Owner"), dim("Next Siege"), "&nbsp;"});
		for (Row r : rows)
		{
			list.add(new String[] {gold(cut(r.name, w[0])), text(cut(r.info, w[1])), text(cut(r.level, w[2])), action("Manage", "castle " + BoardKit.clean(r.name), 90, Style.BROWN)});
		}
		table(b, w, list, "No castle.");
		return page("World", 5, b);
	}

	String olympiad(Olympiad o)
	{
		final StringBuilder b = new StringBuilder();
		worldTabs(b, 2);
		row(b, new int[] {100, CW - 100}, dim("Cycle"), text(cut(Integer.toString(o.cycle), CW - 100)));
		row(b, new int[] {100, CW - 100}, dim("Period"), text(cut(o.period, CW - 100)));
		row(b, new int[] {100, CW - 100}, dim("Ends In"), text(cut(o.ends, CW - 100)));
		grid(b, 3, action("Save Points", "olysave", 170, Style.GREEN), action("End Period", "olyend", 170, Style.RED));
		return page("World", 5, b);
	}

	String signs(Signs s)
	{
		final StringBuilder b = new StringBuilder();
		worldTabs(b, 3);
		row(b, new int[] {100, CW - 100}, dim("Cycle"), text(cut(Integer.toString(s.cycle), CW - 100)));
		row(b, new int[] {100, CW - 100}, dim("Period"), text(cut(s.period, CW - 100)));
		heading(b, "Mammon", s.mammon ? "" : "Seal validation only");
		grid(b, 3, action("Find Blacksmith", "mammon 1", 170, Style.BROWN), action("Find Merchant", "mammon 2", 170, Style.BROWN), action("Respawn Times", "mammonwhen", 170, Style.BROWN));
		return page("World", 5, b);
	}

	String tools()
	{
		final StringBuilder b = new StringBuilder();
		worldTabs(b, 4);
		heading(b, "Tools", "Opens stock windows");
		grid(b, 3, action("Instances", "instances", 170, Style.BROWN), action("Fences", "fences", 170, Style.BROWN), action("Manor", "manor", 170, Style.BROWN), action("Cursed Weapons", "cursed", 170, Style.BROWN), action("Geodata Editor", "geoedit", 170, Style.BROWN), action("Zone Builder", "zonebuild", 170, Style.BROWN), action("Zone Check", "zonecheck", 170, Style.BROWN));
		return page("World", 5, b);
	}

	String server(ServerInfo s)
	{
		final StringBuilder b = new StringBuilder();
		row(b, new int[] {68, 80, 60, 120, 66, 140}, dim("Players"), text(cut(Integer.toString(s.players), 80)), dim("Uptime"), text(cut(s.uptime, 120)), dim("Memory"), text(cut(s.memory, 140)));
		heading(b, "Announce", "");
		row(b, new int[] {CW}, edit("a", 540));
		grid(b, 3, action("Chat", "announce chat $a", 170, Style.BROWN), action("Critical", "announce crit $a", 170, Style.BROWN), action("On Screen", "announce screen $a", 170, Style.BROWN));
		heading(b, "Reload", "No restart needed");
		final String[] labels = {"Npc", "Quest", "Html", "Item", "Skill", "Buylist", "Multisell", "Teleport", "Zone", "Door", "Config", "Access"};
		final String[] reload = new String[labels.length];
		for (int i = 0; i < labels.length; i++)
		{
			reload[i] = action(labels[i], "reload " + GmActions.RELOADS[i], 90, Style.BROWN);
		}
		grid(b, 6, reload);
		heading(b, "Who Can Log In", "");
		grid(b, 3, toggle("Everyone", "login all", !s.gmOnly), toggle("GMs Only", "login gm", s.gmOnly));
		heading(b, "Restart", "Asks before it runs");
		row(b, new int[] {70, 112, 128, 128, 133}, dim("Seconds"), edit("s", 80), action("Restart", "restart $s", 96, Style.RED), action("Shut Down", "shutdown $s", 96, Style.RED), action("Cancel", "abort", 96, Style.BROWN));
		return page("Server", 6, b);
	}

	// ---------------------------------------------------------------- parts

	private String page(String status, int section, CharSequence content)
	{
		final StringBuilder html = BoardKit.start();
		if (_classic)
		{
			BoardKit.gap(html, TOP_SPACE);
		}
		BoardKit.title(html, "GM Panel", status, _home);
		final String[][] side = new String[SECTIONS.length][];
		for (int i = 0; i < SECTIONS.length; i++)
		{
			side[i] = new String[] {SECTIONS[i], CMD + " " + SECTIONS[i].toLowerCase(Locale.ROOT)};
		}
		BoardKit.side(html, side, section, new String[] {BoardKit.button("Stock Menu", CMD + " do stockmenu", BoardKit.SIDE_W, Style.BROWN)}, content);
		return BoardKit.end(html);
	}

	private static void worldTabs(StringBuilder b, int lit)
	{
		tabs(b, "world", WORLD_TABS, new String[] {"Bosses", "Castles", "Olympiad", "Seven Signs", "Tools"}, lit, TAB_W);
	}

	/** A strip of page tabs; tab i opens the view "{@code section} {@code keys[i]}". */
	private static void tabs(StringBuilder b, String section, String[] keys, String[] labels, int lit, int width)
	{
		final String[][] items = new String[keys.length][];
		for (int i = 0; i < keys.length; i++)
		{
			items[i] = new String[] {labels[i], CMD + " " + section + " " + keys[i].toLowerCase(Locale.ROOT)};
		}
		BoardKit.tabs(b, items, lit, width);
	}

	private static void picks(StringBuilder b, String[][] items, int lit)
	{
		BoardKit.picks(b, null, items, lit, 66);
		BoardKit.picksEnd(b);
	}

	/** A section title with a dim note and the gold underline (its width is the one the Interlude form replaces). */
	private static void heading(StringBuilder b, String title, String note)
	{
		final List<String[]> rows = new ArrayList<>();
		rows.add(new String[] {BoardKit.font(BoardKit.GOLD, title), dim(note)});
		rows.add(new String[] {"<img src=\"" + BoardKit.UNDERLINE + "\" width=360 height=2>", "&nbsp;"});
		BoardKit.table(b, CW, new int[] {CW - NOTE_W, NOTE_W}, rows);
	}

	/** One row. */
	private static void row(StringBuilder b, int[] w, String... cells)
	{
		final List<String[]> rows = new ArrayList<>();
		rows.add(cells);
		BoardKit.table(b, CW, w, rows);
	}

	/** An edit box with its button right beside it. */
	private static void boxRow(StringBuilder b, String var, int width, String button)
	{
		row(b, new int[] {width + 15, CW - width - 15}, edit(var, width), button);
	}

	/** Cells (buttons) {@code cols} to a row. */
	private static void grid(StringBuilder b, int cols, String... cells)
	{
		if (cells.length == 0)
		{
			return;
		}
		final int[] w = new int[cols];
		for (int i = 0; i < cols; i++)
		{
			w[i] = CW / cols;
		}
		final List<String[]> rows = new ArrayList<>();
		for (int i = 0; i < cells.length; i += cols)
		{
			final String[] row = new String[cols];
			for (int c = 0; c < cols; c++)
			{
				row[c] = ((i + c) < cells.length) ? cells[i + c] : "&nbsp;";
			}
			rows.add(row);
		}
		BoardKit.table(b, CW, w, rows);
	}

	/** A list with its column names, or one line when it has no rows. */
	private static void table(StringBuilder b, int[] w, List<String[]> rows, String empty)
	{
		if (rows.size() <= 1)
		{
			line(b, empty);
			return;
		}
		BoardKit.table(b, CW, w, rows);
	}

	/**
	 * Previous and Next around the page number (1 based); the bypass is prefix + page + suffix. Not the kit's pager: its page
	 * number column is too narrow for three-digit pages on the Interlude client, and it leaves the first cell empty on page 1.
	 */
	private static void pager(StringBuilder b, String prefix, String suffix, int page, int pages)
	{
		if (pages <= 1)
		{
			return;
		}
		final List<String[]> rows = new ArrayList<>();
		rows.add(new String[] {view("Previous", prefix + Math.max(1, page - 1) + suffix, 90), dim("Page " + page + " of " + pages), view("Next", prefix + Math.min(pages, page + 1) + suffix, 90)});
		BoardKit.table(b, 340, new int[] {100, 140, 100}, rows);
	}

	private static void line(StringBuilder b, String text)
	{
		row(b, new int[] {CW}, dim(text));
	}

	/** A button that shows a state: green when on, and written out for the Interlude client. */
	private String toggle(String label, String key, boolean on)
	{
		return action(_classic ? label : label + (on ? ": On" : ": Off"), key, 180, on ? Style.GREEN : Style.BROWN);
	}

	private static String action(String label, String key, int width, Style style)
	{
		return BoardKit.button(label, CMD + " do " + key, width, style);
	}

	private static String onTarget(String label, String key, Target t, String extra, int width, Style style)
	{
		return action(label, key + " " + t.id + extra, width, style);
	}

	private static String view(String label, String view, int width)
	{
		return BoardKit.button(label, CMD + " " + view, width, Style.BROWN);
	}

	private static String edit(String var, int width)
	{
		return "<edit var=\"" + var + "\" width=" + width + " height=15>";
	}

	private static String gold(String s)
	{
		return BoardKit.font(BoardKit.GOLD, BoardKit.clean(s));
	}

	private static String green(String s)
	{
		return BoardKit.font(BoardKit.GREEN, BoardKit.clean(s));
	}

	private static String text(String s)
	{
		return s.isEmpty() ? "&nbsp;" : BoardKit.font(TEXT, BoardKit.clean(s));
	}

	private static String dim(String s)
	{
		return s.isEmpty() ? "&nbsp;" : BoardKit.dim(s);
	}

	private static String num(long n)
	{
		return NumberFormat.getIntegerInstance(Locale.ROOT).format(n);
	}

	/** @return the characters a column {@code px} wide (on the Classic page) holds on one line for this client */
	private int chars(int px)
	{
		return (((_classic ? px : (px * BoardKit.INTERLUDE_WIDTH) / BoardKit.WIDTH) - 6) * 10) / 66;
	}

	/** @return variable text cut to its column: the client wraps a longer one over the next row */
	private String cut(String s, int px)
	{
		return shorten(BoardKit.clean(s), chars(px));
	}

	private static String shorten(String s, int max)
	{
		return (s.length() <= max) ? s : s.substring(0, max - 2) + "..";
	}

	private static String capital(String s)
	{
		return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
	}
}
