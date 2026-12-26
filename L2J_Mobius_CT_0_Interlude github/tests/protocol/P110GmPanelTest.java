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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.l2jmobius.gameserver.communitybbs.BoardKit;
import org.l2jmobius.gameserver.config.custom.CommunityBoardConfig;
import org.l2jmobius.gameserver.data.xml.AdminData;
import org.l2jmobius.gameserver.handler.CommunityBoardHandler;
import org.l2jmobius.gameserver.model.actor.Player;

/**
 * GM Panel: every screen and tab (full and empty) for both clients, the GM gate, the action list, its stock commands against
 * AdminCommands.xml and the handlers, and the board's navigation button. Run from dist/game (tests/run_protocol.sh).
 */
public final class P110GmPanelTest
{
	/** The most characters of a page. */
	private static final int MAX_SIZE = 11100;
	private static final Pattern TOKEN = Pattern.compile("<(?:\"[^\"]*\"|[^>\"])*>|[^<]+");
	private static final Pattern ATTR = Pattern.compile("([a-zA-Z]+)=(\"[^\"]*\"|[^\\s>]+)");
	private static int failed;

	private static void check(String what, boolean ok)
	{
		if (!ok)
		{
			System.out.println("FAIL: " + what);
			failed++;
		}
	}

	private static final class Table
	{
		int width;
		final List<List<Cell>> rows = new ArrayList<>();
	}

	private static final class Cell
	{
		int width;
		int height;
		int buttons;
		boolean colspan;
		boolean filled; // text, image, button, box or table
		boolean content; // anything but &nbsp; and white space
	}

	private static Map<String, String> attributes(String tag)
	{
		final Map<String, String> map = new LinkedHashMap<>();
		final Matcher m = ATTR.matcher(tag);
		while (m.find())
		{
			map.put(m.group(1).toLowerCase(), m.group(2).replace("\"", ""));
		}
		return map;
	}

	private static int number(Map<String, String> attributes, String name)
	{
		return Integer.parseInt(attributes.getOrDefault(name, "0"));
	}

	/** The client's truths a page can break by its shape, and every button label inside its button. */
	private static void truths(String name, String html)
	{
		check(name + " size " + html.length(), html.length() <= MAX_SIZE);
		check(name + " no bgcolor or link", !html.contains("bgcolor") && !html.contains("<a "));
		final ArrayDeque<Table> open = new ArrayDeque<>();
		final ArrayDeque<Cell> cells = new ArrayDeque<>();
		final Matcher t = TOKEN.matcher(html);
		while (t.find())
		{
			final String s = t.group();
			final Cell cell = cells.peek();
			if (s.charAt(0) != '<')
			{
				if ((cell != null) && !s.replace("&nbsp;", " ").trim().isEmpty())
				{
					cell.filled = cell.content = true;
					check(name + " line too long: " + s, s.length() <= BoardKit.LINE);
					// every text fits its column; a cell without a width is as wide as its table
					final int width = (cell.width > 0) ? cell.width : open.peek().width;
					final int length = s.replaceAll("&[a-z]+;", " ").trim().length();
					check(name + " text does not fit " + width + ": " + s, (width == 0) || (length <= (((width - 6) * 10) / 66)));
				}
				continue;
			}
			if (s.startsWith("</table"))
			{
				close(name, open.pop());
			}
			else if (s.startsWith("</td"))
			{
				cells.pop();
			}
			else if (s.startsWith("<table"))
			{
				if (cell != null)
				{
					cell.filled = cell.content = true;
				}
				final Table table = new Table();
				table.width = number(attributes(s), "width");
				open.push(table);
				check(name + " tables " + open.size() + " deep", open.size() <= 3);
			}
			else if (s.startsWith("<tr"))
			{
				open.peek().rows.add(new ArrayList<>());
			}
			else if (s.startsWith("<td"))
			{
				final Map<String, String> a = attributes(s);
				final Cell next = new Cell();
				next.width = number(a, "width");
				next.height = number(a, "height");
				next.colspan = a.containsKey("colspan");
				final List<List<Cell>> rows = open.peek().rows;
				rows.get(rows.size() - 1).add(next);
				cells.push(next);
			}
			else if (s.startsWith("<button") || s.startsWith("<img") || s.startsWith("<edit"))
			{
				if (s.startsWith("<button"))
				{
					final Map<String, String> a = attributes(s);
					// an Interlude L2UI_CH3 button is picked by BoardKit's own letter estimate; a Classic one is checked at 6.6 a letter
					final boolean ch3 = String.valueOf(a.get("back")).toLowerCase().startsWith("l2ui_ch3");
					check(name + " label does not fit " + a.get("width") + ": " + a.get("value"), ch3 ? BoardKit.labelFits(a.get("value"), number(a, "width")) : (((a.get("value").length() * 6.6) + 10) <= number(a, "width")));
					if (cell != null)
					{
						check(name + " two buttons in a cell", ++cell.buttons == 1);
					}
				}
				if (cell != null)
				{
					cell.filled = cell.content = true;
				}
			}
		}
		check(name + " tables closed", open.isEmpty() && cells.isEmpty());
	}

	private static void close(String name, Table table)
	{
		for (List<Cell> row : table.rows)
		{
			int sum = 0;
			for (Cell c : row)
			{
				sum += c.width;
				check(name + " colspan cell with content", !c.colspan || !c.content);
				check(name + " spacer under 8", c.content || (c.height == 0) || (c.height >= 8));
			}
			check(name + " row of " + sum + " in a table of " + table.width, (table.width == 0) || (sum <= table.width));
		}
		if (table.rows.isEmpty())
		{
			return;
		}
		check(name + " table starts with an empty cell", (table.rows.get(0).size() < 2) || table.rows.get(0).get(0).filled);
		if (table.rows.size() > 1)
		{
			check(name + " table without its end row", table.rows.get(table.rows.size() - 1).stream().allMatch(c -> !c.content && (c.height >= 8)));
		}
	}

	/** One screen as each client gets it. */
	private static void page(String name, Function<GmPages, String> screen)
	{
		final String classic = screen.apply(new GmPages(true, "_bbshome"));
		final String interlude = BoardKit.forClient(screen.apply(new GmPages(false, "_bbshome")), false);
		truths(name, classic);
		truths(name + " (Interlude)", interlude);
		check(name + " Interlude keeps a Classic texture", !interlude.contains("L2UI_NewTex"));
		check(name + " Home button", classic.contains("value=\"Home\" action=\"bypass _bbshome\""));
		final String space = "<table><tr><td height=20></td></tr></table>";
		check(name + " Classic starts under the tab strip", classic.startsWith("<html><body><!--kit--><br><center>" + space));
		check(name + " Interlude has no extra space", !interlude.contains(space));
		System.out.println(name + " " + classic.length() + " / " + interlude.length());
	}

	private static GmPages classic()
	{
		return new GmPages(true, "_bbshome");
	}

	private static List<GmPages.Row> rows(int n, String name, String level, String info, boolean on)
	{
		final List<GmPages.Row> rows = new ArrayList<>();
		for (int i = 0; i < n; i++)
		{
			final GmPages.Row row = new GmPages.Row(268000000 + i, name, level, info);
			row.on = on;
			row.respawn = on;
			rows.add(row);
		}
		return rows;
	}

	private static void pages()
	{
		final String name = "Wwwwwwwwwwwwwwww"; // 16 characters, the longest a character name gets
		final GmPages.Me me = new GmPages.Me();
		me.name = name;
		me.level = 80;
		me.invisible = me.invul = me.silence = me.diet = me.refuseTrades = me.gmListed = true;
		me.haste = 4;
		page("me on", p -> p.me(me));
		me.invisible = me.invul = me.silence = me.diet = me.refuseTrades = me.gmListed = false;
		me.haste = 0;
		page("me off", p -> p.me(me));
		check("no GM Buffs button when the two settings are alike", !classic().me(me).contains("do gmbuffs"));
		me.gmBuffs = true;
		check("GM Buffs button when they differ", classic().me(me).contains("do gmbuffs"));
		page("me gm buffs", p -> p.me(me));

		page("no target", p -> p.target(null, 0, false));
		final GmPages.Target t = new GmPages.Target();
		t.id = 268999999;
		t.name = name;
		t.player = true;
		t.level = 80;
		t.className = "Shillien Templar";
		t.clan = name;
		t.hp = t.mp = t.cp = "99,999 / 99,999";
		t.karma = 999999;
		t.pvp = t.pk = 9999;
		t.patk = t.pdef = t.speed = 999999;
		t.living = true;
		t.kept = true;
		t.doing = "hunting in the Wall of Argos, a long way from town";
		for (int i = 0; i < GmPages.TARGET_TABS.length; i++)
		{
			final int tab = i;
			page("target " + GmPages.TARGET_TABS[tab], p -> p.target(t, tab, false));
		}
		final String once = classic().target(t, 1, false);
		final String twice = classic().target(t, 1, true);
		check("Remove All Skills: the first click only shows the tab again", once.contains("_bbs_gm target skills sure") && !once.contains("do removeskills"));
		check("Remove All Skills: the second click runs it", twice.contains("do removeskills " + t.id) && twice.contains("Really Remove?"));
		page("target skills sure", p -> p.target(t, 1, true));
		t.living = false;
		t.clan = t.className = t.hp = "";
		page("target plain player", p -> p.target(t, 0, false));
		final String items = classic().target(t, 2, false);
		check("Items tab: nothing of premium or PC points while both are off", !items.contains("Premium") && !items.contains("do premium") && !items.contains("do pcpoints"));
		t.premium = t.pcCafe = true;
		page("target items premium and pc", p -> p.target(t, 2, false));
		final String both = classic().target(t, 2, false);
		for (String key : new String[] {"premium1", "premium2", "premium3", "premiuminfo", "premiumremove", "pcpoints"})
		{
			check("Items tab button " + key, both.contains("_bbs_gm do " + key + " " + t.id + "\""));
		}
		t.pcCafe = false;
		page("target items premium", p -> p.target(t, 2, false));
		check("premium without PC points", classic().target(t, 2, false).contains("do premium1") && !classic().target(t, 2, false).contains("do pcpoints"));
		t.premium = false;
		t.pcCafe = true;
		page("target items pc", p -> p.target(t, 2, false));
		check("PC points without premium", classic().target(t, 2, false).contains("do pcpoints") && !classic().target(t, 2, false).contains("Premium"));
		t.pcCafe = false;
		check("the Items tab is as before with both off", classic().target(t, 2, false).equals(items));
		t.player = false;
		t.npcId = 29019;
		page("target monster", p -> p.target(t, 0, false));

		// 60 towns: 27 a page, on the first, a middle and the last page
		for (int i = 1; i <= 3; i++)
		{
			final int at = i;
			final int shown = Math.min(GmPages.TOWN_ROWS, 60 - ((i - 1) * GmPages.TOWN_ROWS));
			page("towns " + i, p -> p.towns(rows(shown, "Dark Elven Village Number", "", "", false), at, 3));
		}
		final String second = classic().towns(rows(GmPages.TOWN_ROWS, "Giran", "", "", false), 2, 3);
		check("towns pager", second.contains("_bbs_gm go towns 1\"") && second.contains("_bbs_gm go towns 3\"") && second.contains("Page 2 of 3"));
		page("towns empty", p -> p.towns(rows(0, "", "", "", false), 1, 1));
		page("raids", p -> p.raids(rows(GmPages.RAID_ROWS, "Longhorn Golkonda the Terrible One", "79", "Back In 11d 23h", false), 5, "", 2, 9));
		page("raids alive find", p -> p.raids(rows(GmPages.RAID_ROWS, "Longhorn Golkonda", "79", "Alive", true), 5, "golkonda the", 9, 9));
		page("raids empty", p -> p.raids(rows(0, "", "", "", false), 0, "", 1, 1));
		page("players", p -> p.players(rows(GmPages.PLAYER_ROWS, name, "80", "Shillien Templar", false), "wwww", 2, 9));
		page("players empty", p -> p.players(rows(0, "", "", "", false), "", 1, 1));
		page("position", p -> p.position(-400000, -400000, -30000));

		final String item = "Draconic Bow - Critical Slow Sealed Edition";
		page("items", p -> p.items(rows(GmPages.FOUND_ROWS, item, "S", "", false), "draconic bow", 1, 9999));
		page("items empty", p -> p.items(rows(0, "", "", "", false), "", 1, 1));
		page("monsters", p -> p.monsters(rows(GmPages.FOUND_ROWS, item, "80", "", false), "draconic bow", 2, 99));
		page("monsters none", p -> p.monsters(rows(0, "", "", "", false), "zz", 1, 1));

		final GmPages.Bots bots = new GmPages.Bots();
		page("bots not running", p -> p.bots(bots, 0, rows(0, "", "", "", false), "", 1, 1));
		bots.running = bots.export = true;
		bots.total = bots.live = bots.stuck = 99999;
		bots.speed = 100;
		for (int i = 0; i < GmPages.BOT_TABS.length; i++)
		{
			final int tab = i;
			final String doing = "hunting in the Wall of Argos, a long way from town";
			page("bots " + tab + " kept", p -> p.bots(bots, tab, rows(GmPages.BOT_ROWS, name, "80", doing, true), name, 2, 99));
			page("bots " + tab, p -> p.bots(bots, tab, rows(GmPages.BOT_ROWS, name, "80", doing, false), "", 2, 99));
			page("bots " + tab + " empty", p -> p.bots(bots, tab, rows(0, "", "", "", false), "", 1, 1));
		}

		// All: live and cold rows mixed, the longest names
		final List<GmPages.Row> mixed = rows(GmPages.BOT_ROWS, name, "80", "hunting in the Wall of Argos, a long way from town", false);
		mixed.get(0).on = true;
		mixed.get(1).cold = mixed.get(3).cold = true;
		page("bots all mixed", p -> p.bots(bots, 1, mixed, name, 2, 99));
		final String every = classic().bots(bots, 1, mixed, "", 1, 1);
		check("All tab label and colours", every.contains("value=\"All (99999)\"") && every.contains("<font color=" + BoardKit.DIM + ">Hunting") && every.contains("<font color=" + BoardKit.GREEN + ">Hunting"));
		check("All tab buttons", every.contains("do bgoto " + name) && every.contains("do bwatch " + name) && every.contains("do bcold " + name) && every.contains("do bkeep " + name));
		check("Live tab: a search without a hit points to All", classic().bots(bots, 0, rows(0, "", "", "", false), "x", 1, 1).contains("No live bot. Try the All tab."));
		check("Live tab: no search, no hint", !classic().bots(bots, 0, rows(0, "", "", "", false), "", 1, 1).contains("Try the All tab"));

		page("tools", p -> p.tools());
		final String tools = classic().tools();
		for (String key : new String[] {"instances", "fences", "manor", "cursed", "geoedit", "zonebuild", "zonecheck"})
		{
			check("Tools button " + key, tools.contains("_bbs_gm do " + key + "\""));
		}

		page("grand bosses", p -> p.grandBosses(rows(8, name, "", "Dead, Back In 11d 23h", true)));
		page("grand bosses empty", p -> p.grandBosses(rows(0, "", "", "", false)));
		page("castles", p -> p.castles(rows(9, name, "2026-12-31 20:00", name, false)));
		page("castles empty", p -> p.castles(rows(0, "", "", "", false)));
		final GmPages.Olympiad o = new GmPages.Olympiad();
		page("olympiad empty", p -> p.olympiad(o));
		o.period = "Competition, Matches Open";
		o.ends = "29d 23h";
		page("olympiad", p -> p.olympiad(o));
		final GmPages.Signs s = new GmPages.Signs();
		page("signs empty", p -> p.signs(s));
		s.period = "Competition (Quest Event)";
		s.mammon = true;
		page("signs", p -> p.signs(s));
		final GmPages.ServerInfo info = new GmPages.ServerInfo();
		page("server empty", p -> p.server(info));
		info.players = 9999;
		info.uptime = "999d 23h";
		info.memory = "128.0 / 128.0 GB";
		info.gmOnly = true;
		page("server", p -> p.server(info));
		check("names carry no markup", !classic().players(rows(1, "<a>\"", "1", "x", false), "", 1, 1).contains("<a>"));

		// the Interlude client draws every button alike: a state that was only a colour is written out there, and only there
		me.invul = true;
		me.invisible = false;
		final String old = new GmPages(false, "_bbshome").me(me);
		check("Interlude toggles say On and Off", old.contains("Invulnerable: On") && old.contains("Invisible: Off") && !old.contains("Green = on"));
		final String now = classic().me(me);
		check("Classic toggles keep colour only", now.contains("value=\"Invulnerable\"") && !now.contains(": On") && now.contains("Green = on"));
		info.gmOnly = false;
		check("Interlude marks who can log in", new GmPages(false, "_bbshome").server(info).contains("Everyone: On"));
	}

	/** A server that only records what an action did. */
	private static final class Fake implements GmActions.Gm
	{
		final List<String> done = new ArrayList<>();
		boolean allowed = true;
		boolean rights = true;
		int target = 100;
		String player = "Kaelith";
		boolean npc;
		String account = "kaelacc";
		String said = "";

		public boolean allowed() { return allowed; }
		public String name() { return "Boss"; }
		public int ownId() { return 1; }
		public int targetId() { return target; }
		public String playerTarget() { return player; }
		public String targetAccount() { return account; }
		public boolean npcTarget() { return npc; }
		public void stock(String command) { done.add(command); }
		public boolean confirms(String command) { return command.equals("admin_server_restart") || command.equals("admin_deleteNpcByObjectId"); }
		public boolean may(String command) { return rights; }
		public void audit(String action) { done.add("audit " + action); }
		public void say(String text) { done.add("say"); said = text; }
		public void toggleSilence() { done.add("silence"); }
		public void toggleDiet() { done.add("diet"); }
		public void toggleTradeRefusal() { done.add("trades"); }
		public void gmList(boolean listed) { done.add("gmlist " + listed); }
		public boolean hidden() { return false; }
		public boolean gmListed() { return false; }
		public void addExpSp(long exp, long sp) { done.add("expsp " + exp + " " + sp); }
		public void gmOnly(boolean on) { done.add("gmonly " + on); }
		public void giveSelf(int itemId, int count) { done.add("give " + itemId + " " + count); }
		public void npcInfo() { done.add("npcinfo"); }
		public int[] town(int index) { return (index == 0) ? new int[] {1, 2, 3} : null; }
		public int[] raid(int bossId) { return null; }
		public boolean population() { return true; }
		public void botWatch(String n) { done.add("watch " + n); }
		public void botGoto(String n) { done.add("goto " + n); }
		public void botKeep(String n, boolean keep) { done.add("keep " + n + " " + keep); }
		public void botDetails(String n) { done.add("details " + n); }
		public void simSpeed(int speed) { done.add("speed " + speed); }
		public void newRun() { done.add("newrun"); }
		public void custom(String n, boolean on) { done.add("custom " + n + " " + on); }
	}

	private static String run(Fake gm, String key, String rest)
	{
		gm.done.clear();
		GmActions.perform(gm, key, rest);
		return String.join("; ", gm.done);
	}

	private static void actions()
	{
		final Fake gm = new Fake();
		gm.allowed = false;
		for (String key : new String[] {"invul", "kill", "shutdown", "giveme", "speed", "stockmenu", "instances", "fences", "manor", "cursed", "geoedit", "zonebuild", "zonecheck", "premium1", "premium2", "premium3", "premiuminfo", "premiumremove", "pcpoints"})
		{
			check("non-GM: " + key + " does nothing, not even a message", run(gm, key, "100").isEmpty());
		}
		final int[] built = {0};
		check("non-GM gets no page and none is built", (GmActions.gated(gm, () -> ++built[0]) == null) && (built[0] == 0));
		gm.allowed = true;
		check("GM gets the page", GmActions.gated(gm, () -> ++built[0]) != null);
		check("unknown key does nothing", run(gm, "admin_kill", "").isEmpty() && run(gm, "nope", "1 2").isEmpty() && run(gm, "", "").isEmpty());
		check("unknown reload word, login word, announce kind", run(gm, "reload", "handler").isEmpty() && run(gm, "login", "x").isEmpty() && run(gm, "announce", "x hi").isEmpty());

		final Map<String, String> bad = new LinkedHashMap<>();
		bad.put("haste", "5");
		bad.put("level", "100 abc");
		bad.put("class", "100");
		bad.put("karma", "100 -1");
		bad.put("title", "100");
		bad.put("name", "100 two words");
		bad.put("exp", "100 -5");
		bad.put("sp", "100 9999999999999999999999");
		bad.put("buff", "100");
		bad.put("kill", "99"); // another target than the page showed
		bad.put("chatban", "100 soon");
		bad.put("delete", "100"); // a player, not an NPC
		bad.put("town", "7");
		bad.put("raid", "25001");
		bad.put("move", "1 2");
		bad.put("giveme", "57 0");
		bad.put("givet", "x");
		bad.put("spawn", "20001 51");
		bad.put("target", "a;b");
		bad.put("bgoto", "");
		bad.put("speed", "1000");
		bad.put("restart", "");
		bad.put("shutdown", "0");
		bad.put("chat", "<>$");
		bad.put("offunbanacc", "two words");
		bad.forEach((key, rest) -> check("refused: " + key + " " + rest + " -> " + run(gm, key, rest), run(gm, key, rest).equals("say")));

		check("hide", run(gm, "invis", "").equals("admin_hide on"));
		check("kill the shown target", run(gm, "kill", "100").equals("admin_kill"));
		check("jail with minutes", run(gm, "jail", "100 30").equals("admin_punishment_add Kaelith CHARACTER JAIL 30 GM Panel"));
		check("chat ban, empty box = no end", run(gm, "chatban", "100").equals("admin_punishment_add Kaelith CHARACTER CHAT_BAN 0 GM Panel"));
		check("account ban takes the account, not the character", run(gm, "banacc", "100").equals("admin_ban_acc kaelacc"));
		check("title keeps spaces, loses markup", run(gm, "title", "100 The <b> $x Great").equals("admin_settitle The b x Great"));
		check("announce", run(gm, "announce", "screen Server restarts soon").equals("admin_announce_screen Server restarts soon"));
		final String[][] tools = {{"instances", "admin_html instancezone.htm"}, {"fences", "admin_listfence"}, {"manor", "admin_manor"}, {"cursed", "admin_cw_info_menu"}, {"geoedit", "admin_geoedit"}, {"zonebuild", "admin_zone_build"}, {"zonecheck", "admin_zone_check"}};
		for (String[] tool : tools)
		{
			check(tool[0], run(gm, tool[0], "").equals(tool[1]));
		}
		final String[][] account = {{"premium1", "admin_premium_add1 kaelacc"}, {"premium2", "admin_premium_add2 kaelacc"}, {"premium3", "admin_premium_add3 kaelacc"}, {"premiuminfo", "admin_premium_info kaelacc"}, {"premiumremove", "admin_premium_remove kaelacc"}, {"pcpoints", "admin_pccafepoints"}};
		for (String[] key : account)
		{
			check(key[0], run(gm, key[0], "100").equals(key[1]));
			check(key[0] + " refused when the target changed", run(gm, key[0], "99").equals("say"));
		}
		gm.account = null;
		for (String key : new String[] {"premium1", "premium2", "premium3", "premiuminfo", "premiumremove"})
		{
			gm.done.clear();
			GmActions.perform(gm, key, "100");
			check(key + " without an account", gm.done.equals(java.util.Collections.singletonList("say")) && gm.said.equals("No account name for that."));
		}
		gm.account = "kaelacc";
		check("add exp is done here, with audit", run(gm, "exp", "100 500").equals("audit admin_add_exp_sp; expsp 500 0"));
		check("give me: one when the box is empty", run(gm, "giveme", "57").equals("audit admin_create_item; give 57 1"));
		check("go to a town", run(gm, "town", "0").equals("admin_move_to 1 2 3"));
		check("bot keep", run(gm, "bkeep", "Torvane").equals("audit gmpanel bot keep live Torvane; keep Torvane true"));
		check("self heal names the GM", run(gm, "selfheal", "").equals("admin_heal Boss"));
		check("mount is refused while another player is targeted", run(gm, "wyvern", "").equals("say"));
		gm.npc = true;
		gm.done.clear();
		check("delete asks first, so no redraw", !GmActions.perform(gm, "delete", "100"));
		check("delete takes the shown NPC by object id", gm.done.equals(java.util.Collections.singletonList("admin_deleteNpcByObjectId objectId=100")));
		check("delete refused when the target changed", run(gm, "delete", "99").equals("say"));
		gm.npc = false;
		gm.player = null;
		check("mount", run(gm, "wyvern", "").equals("admin_ride_wyvern"));
		check("punish needs a player target", run(gm, "jail", "100").equals("say"));
		for (String[] key : account)
		{
			check(key[0] + " needs a player target", run(gm, key[0], "100").equals("say"));
		}
		gm.rights = false;
		check("no access right, nothing done", run(gm, "silence", "").equals("say"));
		check("redraw after a change, not while a confirm prompt is up or for a stock window", GmActions.perform(gm, "invul", "") && !GmActions.perform(gm, "restart", "60") && !GmActions.perform(gm, "grandboss", "29019"));
	}

	/** Every admin_ command named in GmActions is registered by a stock handler and has an access row. */
	private static void commands() throws IOException
	{
		final Set<String> registered = new TreeSet<>();
		final List<Path> handlers;
		try (Stream<Path> files = Files.list(Paths.get("data/scripts/handlers/chat/commands/admin")))
		{
			handlers = files.collect(java.util.stream.Collectors.toList());
		}
		for (Path file : handlers)
		{
			final Matcher list = Pattern.compile("ADMIN_COMMANDS\\s*=\\s*\\{(.*?)\\};", Pattern.DOTALL).matcher(read(file));
			while (list.find())
			{
				final Matcher name = Pattern.compile("\"(admin_[A-Za-z0-9_]+)\"").matcher(list.group(1));
				while (name.find())
				{
					registered.add(name.group(1));
				}
			}
		}
		final String rights = read(Paths.get("config/AdminCommands.xml"));
		final Matcher m = Pattern.compile("\"(admin_[A-Za-z0-9_]+)[ \"]").matcher(read(Paths.get("../../java/org/l2jmobius/gameserver/communitybbs/gm/GmActions.java")));
		int n = 0;
		while (m.find())
		{
			n++;
			check("registered: " + m.group(1), registered.contains(m.group(1)));
			check("access row: " + m.group(1), rights.contains("command=\"" + m.group(1).substring(6) + "\""));
		}
		check("commands were read", n > 40);
		check("admin_admin and admin_admin1 are stock", registered.contains("admin_admin") && registered.contains("admin_admin1"));
	}

	private static String read(Path file) throws IOException
	{
		return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
	}

	/** What the board sends this player for a page. */
	private static String sent(Object client, Player player, String html) throws Exception
	{
		final List<?> packets = packets(client);
		packets.clear();
		CommunityBoardHandler.separateAndSend(html, player);
		final StringBuilder all = new StringBuilder();
		for (Object packet : packets)
		{
			final java.lang.reflect.Field content = packet.getClass().getDeclaredField("_content");
			content.setAccessible(true);
			final String part = ((String) content.get(packet)).substring(4);
			all.append(part.equals("null") ? "" : part);
		}
		return all.toString();
	}

	/** The test client's sent packets. */
	private static List<?> packets(Object client) throws Exception
	{
		final java.lang.reflect.Field sent = client.getClass().getDeclaredField("sent");
		sent.setAccessible(true);
		return (List<?>) sent.get(client);
	}

	/** A player's navigation column is as it was; a GM's has the button once, unless the owner hides it. */
	private static void navigation() throws Exception
	{
		final java.lang.reflect.Method factory = Class.forName("org.l2jmobius.gameserver.network.P110CommunityBoardTest").getDeclaredMethod("client");
		factory.setAccessible(true);
		final Object client = factory.invoke(null);
		final Player player = ((org.l2jmobius.gameserver.network.GameClient) client).getPlayer();
		final java.lang.reflect.Field origins = Player.class.getDeclaredField("_htmlActionOriginObjectIds");
		origins.setAccessible(true);
		origins.set(player, new int[org.l2jmobius.gameserver.network.enums.HtmlActionScope.values().length]);
		final String page = "<html><body>a%moduleTabs%b</body></html>";
		check("a player's navigation is unchanged", sent(client, player, page).equals("<html><body>ab</body></html>"));
		final int before = packets(client).size();
		check("a player's bypass does nothing", !GmPanel.onCommand("_bbs_gm", player) && !GmPanel.onCommand("_bbs_gm do shutdown 60", player) && !GmPanel.open(player) && (packets(client).size() == before));

		final java.lang.reflect.Field access = Player.class.getDeclaredField("_accessLevel");
		access.setAccessible(true);
		access.set(player, AdminData.getInstance().getMasterAccessLevel());
		final String gm = sent(client, player, page);
		check("a GM's navigation has the button once", (gm.split("value=\"GM Panel\" action=\"bypass _bbs_gm\"", -1).length == 2) && gm.startsWith("<html><body>a<button") && gm.endsWith("b</body></html>"));
		check("no button on a page without the column", !sent(client, player, "<html><body>x</body></html>").contains("GM Panel"));
		CommunityBoardConfig.COMMUNITY_HIDDEN_BUTTONS.add("gm panel");
		check("CommunityHiddenButtons hides it", !sent(client, player, page).contains("GM Panel"));
		CommunityBoardConfig.COMMUNITY_HIDDEN_BUTTONS.remove("gm panel");
	}

	public static void main(String[] args) throws Exception
	{
		pages();
		actions();
		commands();
		navigation();
		System.out.println((failed == 0) ? "PASS gm panel" : failed + " gm panel tests FAILED");
		System.exit((failed == 0) ? 0 : 1);
	}
}
