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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.communitybbs.BoardKit;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.item.ItemTemplate;

/**
 * The "My Clan" page on the Community Board (the clan desk, FPC-753 to FPC-758): a real player's clan with living bots in it,
 * managed in one place. Six tabs: Members (the bot roster, with party, raid party and gear buttons), Parties (the player's own
 * party and allied parties with their orders, and a saved lineup), Recruit (clanless living bots by role and level), Warehouse
 * (gear in the clan warehouse and who would wear it), Goals (what the clan should stock, and how) and Raid loot (where a raid
 * boss's drops go when the clan led the raid).
 * <p>Drawn in the look of the Living Services pages (the Item Codex and the rest): a gold title with a status line and an underline,
 * flat brown page tabs, sub-tab buttons for a choice (role, level, adena share, raid loot), coloured buttons for an action (green to
 * add, red to remove, blue to look), list columns with gold names, and dim help lines at the foot. The page is built for the Classic
 * client, 750 wide; {@link #forClient} turns it into the Interlude form (the client's L2UI_CH3 buttons, 610 wide). One text line per cell (the client
 * does not wrap a cell for us), and every page stays under the board's three packets (12,270 characters): eight rows a page.
 * Pure: the population answers through {@link Host}.
 */
final class ClanDeskBoard
{
	/** The board command and its tab. */
	static final String COMMAND = "_bbsmyclan";

	static final int MEMBERS = 0;
	static final int PARTIES = 1;
	static final int RECRUIT = 2;
	static final int WAREHOUSE = 3;
	static final int GOALS = 4;
	static final int LOOT = 5;

	static final int ROWS = 8;
	/** Parties on one page of the Parties tab: five full ones would pass the board's size limit. */
	static final int PARTIES_A_PAGE = 3;
	/** The Classic page width (the board is 776 wide; 750 leaves the scrollbar), and the Interlude one. */
	private static final int WIDTH = 750;
	static final int INTERLUDE_WIDTH = 610;
	private static final String[] TABS =
	{
		"Members",
		"Parties",
		"Recruit",
		"Warehouse",
		"Goals",
		"Raid loot"
	};
	/** The role filter: index 0 is every role. */
	static final String[] ROLES =
	{
		"All",
		"Tank",
		"Healer",
		"Buffer",
		"Damage"
	};
	/** The Classic client's art (systextures/l2ui_newtex.utx), as the Living Services pages use it. */
	private static final String SQUARE = "L2UI.SquareGray";
	private static final String UNDERLINE = "L2UI_NewTex.Divider.SideTab_Divider";
	private static final String TAB_ON = "L2UI_NewTex.WindowTab.FlatBrown_Tab_One_Selected";
	private static final String TAB_OFF = "L2UI_NewTex.WindowTab.FlatBrown_Tab_One_Unselected";
	private static final String SUB_ON = "L2UI_NewTex.Button.SubTabButton_Selected";
	private static final String SUB_OFF = "L2UI_NewTex.Button.SubTabButton";
	private static final int TAB_W = 120;
	private static final int TAB_H = 26;
	private static final int SUB_H = 22;
	private static final int BTN_H = 25;
	/** A list row with buttons (they draw at the top of the cell, the text in its middle), and one with a 32 px icon. */
	private static final int ROW_H = 28;
	private static final int ICON_ROW_H = 36;
	private static final int GAP_S = 8;
	private static final int GAP_M = 12;
	/** The longest help line (the client wraps near 560 px and draws the wrap over the next row). */
	private static final int HINT_LINE = 88;
	private static final String GOLD = "E8C468";
	private static final String STATUS = "B09C68";
	private static final String HEAD = "B09A6E";
	private static final String DIM = "8F887A";
	private static final String GREEN = "77CC77";
	private static final String RED = "CC6666";
	/** A picked tab or choice, and any Classic button, by their height and textures (for {@link #forClient}). */
	private static final Pattern PICKED = Pattern.compile(" height=\\d+ back=\"(?:" + Pattern.quote(TAB_ON) + "|" + Pattern.quote(SUB_ON) + ")\" fore=\"[^\"]*\"");
	private static final Pattern NEWTEX = Pattern.compile(" height=\\d+ back=\"L2UI_NewTex\\.[^\"]*\" fore=\"L2UI_NewTex\\.[^\"]*\"");
	private static final Pattern WIDTH_ATTR = Pattern.compile("width=(\\d+)");

	/** The action button colours: the Classic client's L2UI_NewTex.Button textures (fore _DF, back _Down). Green adds, red removes, blue looks. */
	enum Style
	{
		BROWN("Button29"),
		BLUE("Button29Blue"),
		GREEN("Button29Green"),
		RED("Button29red2");

		final String fore;
		final String back;

		Style(String name)
		{
			fore = "L2UI_NewTex.Button." + name + "_DF";
			back = "L2UI_NewTex.Button." + name + "_Down";
		}
	}

	/** What the page needs from the population, for one player. */
	interface Host
	{
		/** @return the player's clan, or null when the player is in none */
		ClanInfo info(int playerId);

		/** @return the clan's living bots, best level first */
		List<Member> members(int playerId);

		/** @return one bot of the clan in detail, or null when it is not in the clan */
		MemberCard card(int playerId, long botId);

		/** @return the player's own party and allied parties */
		PartyView parties(int playerId);

		/**
		 * @param role the role filter (an index into {@link #ROLES})
		 * @param near only bots within a few levels of the player
		 * @return clanless living bots that may be asked to join, best fit first
		 */
		List<Member> recruits(int playerId, int role, boolean near);

		/** @return the gear in the clan warehouse, with who would wear each piece */
		List<Piece> pieces(int playerId);

		/** @return the clan's goals */
		List<GoalRow> goals(int playerId);

		/** @return the clan's settings */
		PlayerClanRules.Settings settings(int playerId);
	}

	/**
	 * The player's clan.
	 * @param leader whether the player leads it (raid loot, goals and the warehouse setting are the leader's)
	 * @param mayInvite whether the player may invite members (the leader, or the clan's invite right)
	 * @param mayKick whether the player may dismiss members
	 * @param mayWarehouse whether the player may hand out warehouse pieces
	 * @param room how many more members the clan takes
	 */
	record ClanInfo(String name, int level, int bots, int players, long treasury, boolean leader, boolean mayInvite, boolean mayKick, boolean mayWarehouse, int room)
	{
	}

	/**
	 * A living bot on a roster.
	 * @param doing what it is doing now, in plain words
	 * @param online whether it is in the world as a character now (hot)
	 * @param partied whether it is in one of the player's parties
	 */
	record Member(long id, String name, String className, int level, String role, String doing, boolean online, boolean partied)
	{
	}

	/** One piece a bot wears. */
	record Worn(String slot, int itemId, int enchant)
	{
	}

	/**
	 * A bot in detail.
	 * @param worn what it wears
	 * @param upgrades the clan warehouse pieces it would put on
	 * @param adena what it carries
	 */
	record MemberCard(Member member, List<Worn> worn, List<Integer> upgrades, long adena)
	{
	}

	/** A party member as the Parties tab shows it. */
	record Line(String name, String className, int level, int hp, boolean dead)
	{
	}

	/**
	 * One party of the player.
	 * @param number 0 for the player's own party, else the allied party's number
	 * @param title its heading
	 */
	record PartyRow(int number, String title, List<Line> members)
	{
	}

	/**
	 * @param parties the player's own party first, then the allied parties
	 * @param lineup the saved lineup in words, or null when none is saved
	 * @param leads whether the player leads its party (allied parties need that)
	 */
	record PartyView(List<PartyRow> parties, String lineup, boolean leads)
	{
	}

	/**
	 * A piece of gear in the clan warehouse.
	 * @param fit the member that would gain the most from it, or null
	 * @param fitId that member's bot id, or 0
	 */
	record Piece(int objectId, int itemId, int enchant, String fit, long fitId)
	{
	}

	/**
	 * A goal as the page shows it.
	 * @param held what the clan warehouse holds of it now
	 * @param bots the bots it names, in words ("any clan bot" when none)
	 * @param state what it is doing now, in words
	 */
	record GoalRow(PlayerClanRules.Goal goal, long held, String bots, String state)
	{
	}

	/**
	 * What the page shows.
	 * @param tab the tab
	 * @param filter the role filter (Members, Recruit), or the member shown (a card, as {@link #card})
	 * @param near Recruit: only bots near the player's level
	 * @param page the page, from 0
	 * @param card the bot whose card is shown (Members), or 0
	 */
	record View(int tab, int filter, boolean near, int page, long card)
	{
		String command()
		{
			return COMMAND + " " + args();
		}

		String args()
		{
			return tab + " " + filter + " " + (near ? 1 : 0) + " " + page + " " + card;
		}

		View tab(int value)
		{
			return new View(value, 0, true, 0, 0L);
		}

		View page(int value)
		{
			return new View(tab, filter, near, value, card);
		}
	}

	private ClanDeskBoard()
	{
	}

	/** @return the view the command's arguments name; anything missing or bad falls back to the Members tab */
	static View parse(String args)
	{
		final String[] part = (args == null) ? new String[0] : args.trim().split("\\s+");
		final int tab = Math.max(0, Math.min(TABS.length - 1, (int) number(part, 0, 0)));
		final int filter = Math.max(0, Math.min(ROLES.length - 1, (int) number(part, 1, 0)));
		return new View(tab, filter, number(part, 2, 1) != 0, Math.max(0, (int) number(part, 3, 0)), Math.max(0L, number(part, 4, 0)));
	}

	private static long number(String[] part, int index, long otherwise)
	{
		try
		{
			return (part.length > index) && !part[index].isEmpty() ? Long.parseLong(part[index]) : otherwise;
		}
		catch (NumberFormatException e)
		{
			return otherwise;
		}
	}

	/** @return text safe in the page and in a bypass: no markup, no quotes */
	static String clean(String text)
	{
		return MarketBoard.clean(text);
	}

	/**
	 * @param host the population
	 * @param playerId the player looking
	 * @param view what to show
	 * @param notice a line shown on top (an action's answer), or null
	 * @return the page, in the Classic layout (send it through {@link #forClient})
	 */
	static String page(Host host, int playerId, View view, String notice)
	{
		return page(host, playerId, view, notice, null);
	}

	/**
	 * @param prompt a question drawn under the header, already markup ({@link #kickAsk}), or null
	 * @return see {@link #page(Host, int, View, String)}
	 */
	static String page(Host host, int playerId, View view, String notice, String prompt)
	{
		final StringBuilder html = new StringBuilder(10240);
		html.append("<html><body><br><center>");
		final ClanInfo info = host.info(playerId);
		if (info == null)
		{
			title(html, "My Clan", "No clan yet");
			text(html, "center", DIM, "You are not in a clan. Create one at a Grand Master or a Clan Manager in town, or join one, and its living bots show here.");
			return html.append("</center></body></html>").toString();
		}
		header(html, info, view);
		if (notice != null)
		{
			text(html, "center", GOLD, notice);
			gap(html, GAP_S);
		}
		if (prompt != null)
		{
			html.append(prompt);
			rule(html);
		}
		switch (view.tab())
		{
			case PARTIES:
			{
				partiesPage(html, host.parties(playerId), view, info);
				break;
			}
			case RECRUIT:
			{
				recruitPage(html, host.recruits(playerId, view.filter(), view.near()), view, info);
				break;
			}
			case WAREHOUSE:
			{
				warehousePage(html, host.pieces(playerId), host.settings(playerId), view, info);
				break;
			}
			case GOALS:
			{
				goalsPage(html, host.goals(playerId), info);
				break;
			}
			case LOOT:
			{
				lootPage(html, host.settings(playerId), info);
				break;
			}
			default:
			{
				final MemberCard card = (view.card() == 0L) ? null : host.card(playerId, view.card());
				if (card != null)
				{
					cardPage(html, card, view, info);
				}
				else
				{
					membersPage(html, host.members(playerId), view, info);
				}
				break;
			}
		}
		return html.append("</center></body></html>").toString();
	}

	/** The page title, the status line under it and the gold underline. */
	private static void title(StringBuilder html, String name, String status)
	{
		html.append("<table border=0 cellpadding=0 cellspacing=0 width=").append(WIDTH).append("><tr><td align=center height=24><font name=\"hs12\" color=\"").append(GOLD).append("\">").append(clean(name)).append("</font></td></tr>");
		html.append("<tr><td align=center height=18><font color=\"").append(STATUS).append("\">").append(clean(status)).append("</font></td></tr>");
		html.append("<tr><td align=center height=").append(GAP_M).append("><img src=\"").append(UNDERLINE).append("\" width=360 height=2></td></tr></table>");
		gap(html, GAP_S);
	}

	/** The clan's name, a status line (level, members, treasury), then the tabs. */
	private static void header(StringBuilder html, ClanInfo info, View view)
	{
		title(html, info.name(), "Clan level " + info.level() + ", " + info.bots() + ((info.bots() == 1) ? " bot, " : " bots, ") + info.players() + ((info.players() == 1) ? " player, " : " players, ") + adena(info.treasury()) + " adena");
		html.append("<table border=0 cellspacing=4 cellpadding=0><tr>");
		for (int i = 0; i < TABS.length; i++)
		{
			html.append("<td>").append(tab(TABS[i], view.tab(i).command(), i == view.tab())).append("</td>");
		}
		html.append("</tr></table>");
		gap(html, GAP_M);
	}

	// ===== Members =====

	private static void membersPage(StringBuilder html, List<Member> all, View view, ClanInfo info)
	{
		roleBar(html, view, false);
		final List<Member> rows = byRole(all, view.filter());
		final int pages = pages(rows.size());
		final int page = Math.min(view.page(), pages - 1);
		section(html, "Clan bots", count(rows.size(), "bot", "bots") + ", best level first");
		if (rows.isEmpty())
		{
			text(html, "center", DIM, all.isEmpty() ? "No living bots are in your clan yet. Find some on the Recruit tab." : "No bot of that role is in your clan.");
		}
		else
		{
			final int[] w = { 135, 125, 35, 15, 65, 165, 70, 70, 70 };
			head(html, w, "Name", "Class", "Lv", "", "Role", "Now", "", "", "");
			for (Member member : rows.subList(page * ROWS, Math.min(rows.size(), (page + 1) * ROWS)))
			{
				html.append("<tr><td>").append(nameCell(member)).append("</td><td>").append(clean(member.className())).append("</td><td align=right>").append(member.level()).append("</td><td></td><td>").append(member.role()).append("</td><td>").append(dim(cut(member.doing(), 24))).append("</td>");
				html.append("<td height=").append(ROW_H).append('>').append(button("Party", COMMAND + " act party " + member.id() + " " + view.args(), 64, Style.BROWN)).append("</td>");
				html.append("<td>").append(button("Raid", COMMAND + " act raid " + member.id() + " " + view.args(), 64, Style.BROWN)).append("</td>");
				html.append("<td>").append(button("Info", new View(MEMBERS, view.filter(), view.near(), view.page(), member.id()).command(), 64, Style.BLUE)).append("</td></tr>");
			}
			html.append("</table>");
		}
		pager(html, view, page, pages);
		hint(html, "Party: into your own party. Raid: into an allied party of your command channel (you lead a party first). Info: gear, upgrades waiting in the warehouse, and dismissal. Green names are in the world now, and a bot far away travels to you.");
	}

	private static void cardPage(StringBuilder html, MemberCard card, View view, ClanInfo info)
	{
		final Member member = card.member();
		final View back = new View(MEMBERS, view.filter(), view.near(), view.page(), 0L);
		html.append("<table border=0 cellpadding=2 cellspacing=0 width=").append(WIDTH).append("><tr><td width=560 height=").append(ROW_H).append('>').append(nameCell(member)).append("&nbsp;&nbsp;").append(dim(member.className() + ", level " + member.level() + ", " + member.role())).append("</td><td width=190 align=right>").append(button("Back to roster", back.command(), 130, Style.BROWN)).append("</td></tr>");
		html.append("<tr><td height=18>").append(dim(member.doing())).append("</td><td align=right>").append(dim(adena(card.adena()) + " adena")).append("</td></tr></table>");
		gap(html, GAP_S);
		section(html, "What it wears", count(card.worn().size(), "piece", "pieces"));
		if (card.worn().isEmpty())
		{
			text(html, "center", DIM, "It wears nothing that shows.");
		}
		else
		{
			final int[] w = { 40, 110, 600 };
			head(html, w, "&nbsp;", "Slot", "Item");
			for (Worn worn : card.worn())
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(worn.itemId());
				html.append("<tr><td height=").append(ICON_ROW_H).append('>').append(MarketBoard.icon(item)).append("</td><td>").append(dim(worn.slot())).append("</td><td>").append(itemName(item, worn.enchant())).append("</td></tr>");
			}
			html.append("</table>");
		}
		gap(html, GAP_S);
		String upgrades = "none";
		if (!card.upgrades().isEmpty())
		{
			final List<String> names = new ArrayList<>();
			for (int itemId : card.upgrades())
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				names.add((item == null) ? ("item " + itemId) : item.getName());
			}
			upgrades = cut(String.join(", ", names), 70);
		}
		html.append("<table border=0 cellpadding=2 cellspacing=0 width=").append(WIDTH).append("><tr><td width=240 height=20><font color=\"").append(HEAD).append("\">Upgrades in the clan warehouse</font></td><td width=510><font color=\"").append(card.upgrades().isEmpty() ? DIM : GOLD).append("\">").append(clean(upgrades)).append("</font></td></tr></table>");
		rule(html);
		html.append("<table border=0 cellspacing=4 cellpadding=0><tr><td>").append(button("Invite to party", COMMAND + " act party " + member.id() + " " + view.args(), 140, Style.GREEN)).append("</td><td>").append(button("Add to raid party", COMMAND + " act raid " + member.id() + " " + view.args(), 140, Style.BROWN)).append("</td>");
		if (info.mayKick())
		{
			html.append("<td width=60></td><td>").append(button("Dismiss", COMMAND + " act kickask " + member.id() + " " + view.args(), 110, Style.RED)).append("</td>");
		}
		html.append("</tr></table>");
		hint(html, "Give it gear by putting the piece in the clan warehouse (Warehouse tab), or trade it the piece and whisper it \"wear it\". Give in the Warehouse tab works on a bot in the world too.");
	}

	/** The confirmation of a dismissal: the bot's name and two buttons. */
	static String kickAsk(String name, long botId, View view)
	{
		return "<table border=0 cellpadding=0 cellspacing=0 width=" + WIDTH + "><tr><td align=center height=20>Dismiss <font color=\"" + GOLD + "\">" + clean(name) + "</font> from the clan? It cannot rejoin a clan for a while, as with any dismissal.</td></tr></table><table border=0 cellspacing=4 cellpadding=0><tr><td>" + button("Yes, dismiss", COMMAND + " act kick " + botId + " " + view.args(), 120, Style.RED) + "</td><td>" + button("Keep it", view.command(), 120, Style.BROWN) + "</td></tr></table>";
	}

	// ===== Parties =====

	private static void partiesPage(StringBuilder html, PartyView parties, View view, ClanInfo info)
	{
		html.append("<table border=0 cellspacing=4 cellpadding=0><tr><td>").append(button("Clan raid party", COMMAND + " act clanparty", 130, Style.GREEN)).append("</td><td>").append(button("Any bots party", COMMAND + " act anyparty", 130, Style.GREEN)).append("</td><td width=30></td><td>");
		html.append(button("Hold all", COMMAND + " act order -1 hold", 100, Style.BROWN)).append("</td><td>").append(button("Follow all", COMMAND + " act order -1 follow", 100, Style.BROWN)).append("</td><td>").append(button("Dismiss all", COMMAND + " act dismiss 0", 110, Style.RED)).append("</td></tr></table>");
		gap(html, GAP_S);
		final List<PartyRow> all = parties.parties();
		final int pages = Math.max(1, (all.size() + PARTIES_A_PAGE - 1) / PARTIES_A_PAGE);
		final int page = Math.min(view.page(), pages - 1);
		int shown = 0;
		for (PartyRow party : all.subList(Math.min(all.size(), page * PARTIES_A_PAGE), Math.min(all.size(), (page + 1) * PARTIES_A_PAGE)))
		{
			html.append("<table border=0 cellpadding=2 cellspacing=0 width=").append(WIDTH).append("><tr><td width=290 height=").append(ROW_H).append("><font color=\"").append(GOLD).append("\">").append(clean(party.title())).append("</font></td>");
			html.append("<td width=115>").append(button("Hold", COMMAND + " act order " + party.number() + " hold", 105, Style.BROWN)).append("</td><td width=115>").append(button("Follow", COMMAND + " act order " + party.number() + " follow", 105, Style.BROWN)).append("</td><td width=115>").append(button("Assist", COMMAND + " act order " + party.number() + " assist", 105, Style.BROWN)).append("</td><td width=115>");
			if (party.number() > 0)
			{
				html.append(button("Dismiss", COMMAND + " act dismiss " + party.number(), 105, Style.RED));
			}
			html.append("</td></tr></table>");
			html.append("<table border=0 cellpadding=2 cellspacing=0 width=").append(WIDTH).append('>');
			// Three members a row, one cell each, keeps five full parties within one page (the board's size limit).
			for (int i = 0; i < party.members().size(); i += 3)
			{
				html.append("<tr>");
				for (int j = i; j < (i + 3); j++)
				{
					html.append((j < party.members().size()) ? lineCell(party.members().get(j), i == 0) : ((i == 0) ? "<td width=250>&nbsp;</td>" : "<td>&nbsp;</td>"));
				}
				html.append("</tr>");
			}
			if (party.members().isEmpty())
			{
				html.append("<tr><td>").append(dim("No bots in it yet: they are on their way.")).append("</td></tr>");
			}
			html.append("</table>");
			gap(html, GAP_M);
			shown++;
		}
		if (shown == 0)
		{
			text(html, "center", DIM, "You have no bots in a party. Invite clan bots on the Members tab, or form a clan raid party here.");
			gap(html, GAP_S);
		}
		pager(html, view, page, pages);
		gap(html, GAP_S);
		rule(html);
		html.append("<table border=0 cellpadding=2 cellspacing=0 width=").append(WIDTH).append("><tr><td width=110 height=").append(ROW_H).append("><font color=\"").append(HEAD).append("\">Saved lineup</font></td><td width=360>").append(dim((parties.lineup() == null) ? "none" : cut(parties.lineup(), 55))).append("</td><td width=140>").append(button("Save lineup", COMMAND + " act save", 130, Style.BROWN)).append("</td><td width=140>").append(button("Restore lineup", COMMAND + " act restore", 130, Style.BLUE)).append("</td></tr></table>");
		hint(html, (parties.leads() ? "" : "Lead a party with at least one member to bring allied parties. ") + "Clan raid party: up to nine of your clan's bots near your level, a tank, a healer and a buffer first. Any bots party: the same from all living bots. Save lineup keeps who is in which party, also over a restart, and Restore calls them back.");
	}

	/** One party member: name, level and health (the class is on the Members tab). */
	private static String lineCell(Line line, boolean first)
	{
		final String hp = line.dead() ? "<font color=" + RED + ">dead</font>" : ("<font color=" + ((line.hp() < 50) ? RED : GREEN) + ">" + line.hp() + "%</font>");
		return (first ? "<td width=250>" : "<td>") + clean(cut(line.name(), 16)) + " <font color=" + DIM + ">" + line.level() + "</font> " + hp + "</td>";
	}

	// ===== Recruit =====

	private static void recruitPage(StringBuilder html, List<Member> rows, View view, ClanInfo info)
	{
		roleBar(html, view, true);
		final int pages = pages(rows.size());
		final int page = Math.min(view.page(), pages - 1);
		section(html, "Bots without a clan", count(rows.size(), "bot", "bots") + (view.near() ? ", within 5 levels of you" : ", nearest level first"));
		if (rows.isEmpty())
		{
			text(html, "center", DIM, "No clanless living bot of that kind is free right now.");
		}
		else
		{
			final int[] w = { 135, 130, 35, 15, 65, 270, 100 };
			head(html, w, "Name", "Class", "Lv", "", "Role", "Now", "");
			final boolean invite = info.mayInvite() && (info.room() > 0);
			for (Member member : rows.subList(page * ROWS, Math.min(rows.size(), (page + 1) * ROWS)))
			{
				html.append("<tr><td>").append(nameCell(member)).append("</td><td>").append(clean(member.className())).append("</td><td align=right>").append(member.level()).append("</td><td></td><td>").append(member.role()).append("</td><td>").append(dim(cut(member.doing(), 38))).append("</td><td height=").append(ROW_H).append('>');
				html.append(invite ? button("Invite", COMMAND + " act recruit " + member.id() + " " + view.args(), 90, Style.GREEN) : "&nbsp;").append("</td></tr>");
			}
			html.append("</table>");
		}
		pager(html, view, page, pages);
		hint(html, (!info.mayInvite() ? "Only members with the invite right can invite. " : (info.room() <= 0) ? "Your clan is full: level it up for more room. " : "") + "The bot gets your offer as a whisper and answers at once: most say yes, one that holds a grudge against you never does, and one that just left a clan waits. A bot you asked is asked again only after a day.");
	}

	// ===== Warehouse =====

	private static void warehousePage(StringBuilder html, List<Piece> all, PlayerClanRules.Settings settings, View view, ClanInfo info)
	{
		html.append("<table border=0 cellpadding=2 cellspacing=0 width=").append(WIDTH).append("><tr><td width=200 height=").append(ROW_H).append("><font color=\"").append(HEAD).append("\">Bots take upgrades</font></td><td width=410><font color=\"").append(settings.share() ? GREEN : RED).append("\">").append(settings.share() ? "On" : "Off").append("</font>&nbsp;").append(dim("bots pick up warehouse gear on their own")).append("</td><td width=140>");
		html.append(info.leader() ? button(settings.share() ? "Turn it off" : "Turn it on", COMMAND + " act share " + (settings.share() ? 0 : 1), 130, settings.share() ? Style.RED : Style.GREEN) : "&nbsp;").append("</td></tr></table>");
		// The share of hunting adena the clan's bots pay into the warehouse (FPC-777): the leader's pick, else the server's.
		final double serverTithe = LivingClans.settings().playerClanTithe();
		final double tithe = settings.ownTithe() ? settings.tithe() : serverTithe;
		html.append("<table border=0 cellpadding=2 cellspacing=0 width=").append(WIDTH).append("><tr><td width=200 height=").append(ROW_H).append("><font color=\"").append(HEAD).append("\">Adena they pay in</font></td><td width=550><font color=\"").append(GREEN).append("\">").append(PlayerClanRules.percentLabel(tithe)).append("</font>&nbsp;").append(dim(settings.ownTithe() ? "of their hunting adena, your pick" : "of their hunting adena, the server's setting")).append("</td></tr></table>");
		if (info.leader())
		{
			html.append("<table border=0 cellspacing=3 cellpadding=0><tr>");
			for (double step : PlayerClanRules.Settings.TITHES)
			{
				html.append("<td>").append(pick(PlayerClanRules.percentLabel(step), COMMAND + " act tithe " + Math.round(step), 60, settings.ownTithe() && (step == settings.tithe()))).append("</td>");
			}
			html.append("<td>").append(pick("Server", COMMAND + " act tithe default", 70, !settings.ownTithe())).append("</td></tr></table>");
		}
		gap(html, GAP_S);
		final int pages = pages(all.size());
		final int page = Math.min(view.page(), pages - 1);
		section(html, "Gear in the clan warehouse", count(all.size(), "piece", "pieces"));
		if (all.isEmpty())
		{
			text(html, "center", DIM, "No gear in the clan warehouse. Deposit pieces at a warehouse keeper and they show here.");
		}
		else
		{
			final int[] w = { 40, 300, 290, 120 };
			head(html, w, "&nbsp;", "Item", "Best for", "");
			for (Piece piece : all.subList(page * ROWS, Math.min(all.size(), (page + 1) * ROWS)))
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(piece.itemId());
				html.append("<tr><td height=").append(ICON_ROW_H).append('>').append(MarketBoard.icon(item)).append("</td><td>").append(itemName(item, piece.enchant())).append("</td><td>").append((piece.fit() == null) ? dim("no bot gains from it") : clean(piece.fit())).append("</td><td>");
				html.append((info.mayWarehouse() && (piece.fitId() != 0L)) ? button("Give", COMMAND + " act give " + piece.objectId() + " " + piece.fitId() + " " + view.args(), 90, Style.GREEN) : "&nbsp;").append("</td></tr>");
			}
			html.append("</table>");
		}
		pager(html, view, page, pages);
		hint(html, "The leader picks the share of their hunting adena your clan's bots pay into the clan warehouse (Server: the server's setting). A high share fills the warehouse faster, but the bots gear up more slowly. Give hands the piece to the bot shown, who puts it on, also when it is in the world right now.");
	}

	// ===== Goals =====

	private static void goalsPage(StringBuilder html, List<GoalRow> goals, ClanInfo info)
	{
		section(html, "Clan goals", goals.size() + " of " + PlayerClanRules.MAX_GOALS);
		if (goals.isEmpty())
		{
			text(html, "center", DIM, "No goals. Set one below: the clan works on it while the server runs.");
		}
		else
		{
			final int[] w = { 40, 190, 115, 15, 60, 150, 90, 90 };
			head(html, w, "&nbsp;", "Goal", "Have", "", "How", "State", "", "");
			for (GoalRow row : goals)
			{
				final PlayerClanRules.Goal goal = row.goal();
				final ItemTemplate item = ItemData.getInstance().getTemplate(goal.itemId());
				html.append("<tr><td height=").append(ICON_ROW_H).append('>').append(MarketBoard.icon(item)).append("</td><td>").append(itemName(item, 0)).append("</td><td align=right>").append(adena(Math.min(row.held(), goal.count()))).append(" / ").append(adena(goal.count())).append("</td><td></td><td>").append(goal.approach().label()).append("</td><td><font color=\"").append(goal.paused() ? DIM : GREEN).append("\">").append(clean(cut(row.state(), 22))).append("</font></td>");
				if (info.leader())
				{
					html.append("<td>").append(button(goal.paused() ? "Resume" : "Pause", COMMAND + " act goalpause " + goal.id(), 84, Style.BROWN)).append("</td><td>").append(button("Cancel", COMMAND + " act goalcancel " + goal.id(), 84, Style.RED)).append("</td>");
				}
				else
				{
					html.append("<td></td><td></td>");
				}
				html.append("</tr><tr><td height=18>&nbsp;</td><td colspan=7>").append(dim(cut(row.bots() + ((goal.spent() > 0L) ? (", spent " + adena(goal.spent()) + " adena") : "") + ((goal.maxPrice() > 0L) ? (", up to " + adena(goal.maxPrice()) + " each") : ""), 90))).append("</td></tr>");
			}
			html.append("</table>");
		}
		gap(html, GAP_M);
		if (!info.leader())
		{
			hint(html, "Your clan leader sets the goals. What the bots collect goes to the clan warehouse.");
			return;
		}
		if (goals.size() >= PlayerClanRules.MAX_GOALS)
		{
			hint(html, "Your clan has " + PlayerClanRules.MAX_GOALS + " goals, the most it keeps. Cancel one to set another.");
			return;
		}
		section(html, "New goal", "");
		// The client fills a $name in only when it stands alone between spaces, so each field is between bars.
		html.append("<table border=0 cellpadding=2 cellspacing=0 width=").append(WIDTH).append("><tr><td width=80 height=").append(ROW_H).append(">").append(dim("Item")).append("</td><td width=250><edit var=\"item\" width=230 height=15></td><td width=70>").append(dim("Count")).append("</td><td width=110><edit var=\"cnt\" width=90 height=15></td><td width=60>").append(dim("How")).append("</td><td width=180><combobox width=110 height=17 var=\"how\" list=\"Auto;Buy;Farm;Craft\"></td></tr>");
		html.append("<tr><td height=").append(ROW_H).append(">").append(dim("Max each")).append("</td><td><edit var=\"price\" width=120 height=15></td><td>").append(dim("Bots")).append("</td><td colspan=2><edit var=\"bots\" width=150 height=15></td><td>").append(button("Set goal", COMMAND + " act goal $cnt | $price | $how | $bots | $item", 110, Style.GREEN)).append("</td></tr></table>");
		hint(html, "Item: its name as the game shows it, or its id. Max each: the most the treasury pays for one (blank: a fair price). Bots: names, separated by commas, for Farm and Craft (blank: any clan bot). Auto buys what is on sale and has the bots farm the rest. Craft needs a crafter in the clan who can make it. Everything lands in the clan warehouse.");
	}

	// ===== Raid loot =====

	private static void lootPage(StringBuilder html, PlayerClanRules.Settings settings, ClanInfo info)
	{
		section(html, "Raid boss drops", "when your clan leads the raid");
		html.append("<table border=0 cellpadding=2 cellspacing=0 width=").append(WIDTH).append('>');
		for (PlayerClanRules.LootMode mode : PlayerClanRules.LootMode.values())
		{
			final boolean picked = mode == settings.loot();
			html.append("<tr><td width=240 height=").append(ROW_H).append('>').append(info.leader() ? pick(mode.label(), COMMAND + " act loot " + mode.name(), 160, picked) : ("<font color=\"" + (picked ? GOLD : DIM) + "\">" + mode.label() + "</font>")).append("</td><td width=510><font color=\"").append(picked ? GOLD : DIM).append("\">").append(mode.hint()).append("</font></td></tr>");
		}
		html.append("</table>");
		hint(html, (info.leader() ? "" : "Your clan leader picks this. ") + "The rule applies when the raid's leader is in your clan and most of the raiders in range (your party and its command channel) are your clan's members, players and bots. Adena is not routed: it drops as usual. When the warehouse is full, drops fall as usual.");
	}

	// ===== Pieces =====

	/** The role filter row, and on Recruit the level choice. */
	private static void roleBar(StringBuilder html, View view, boolean levels)
	{
		html.append("<table border=0 cellspacing=3 cellpadding=0><tr><td width=50 align=right><font color=\"").append(HEAD).append("\">Role</font></td><td width=4></td>");
		for (int i = 0; i < ROLES.length; i++)
		{
			html.append("<td>").append(pick(ROLES[i], new View(view.tab(), i, view.near(), 0, 0L).command(), 74, i == view.filter())).append("</td>");
		}
		if (levels)
		{
			html.append("<td width=24></td><td width=40 align=right><font color=\"").append(HEAD).append("\">Level</font></td><td width=4></td>");
			html.append("<td>").append(pick("Near mine", new View(view.tab(), view.filter(), true, 0, 0L).command(), 86, view.near())).append("</td>");
			html.append("<td>").append(pick("All levels", new View(view.tab(), view.filter(), false, 0, 0L).command(), 86, !view.near())).append("</td>");
		}
		html.append("</tr></table>");
		gap(html, GAP_M);
	}

	private static List<Member> byRole(List<Member> all, int filter)
	{
		if (filter <= 0)
		{
			return all;
		}
		final List<Member> rows = new ArrayList<>();
		for (Member member : all)
		{
			if (ROLES[filter].equals(member.role()))
			{
				rows.add(member);
			}
		}
		return rows;
	}

	/** Previous, the page number and Next, centred; nothing with one page. */
	private static void pager(StringBuilder html, View view, int page, int pages)
	{
		if (pages <= 1)
		{
			return;
		}
		gap(html, GAP_S);
		html.append("<table border=0 cellspacing=4 cellpadding=0><tr><td width=100>").append((page > 0) ? button("Previous", view.page(page - 1).command(), 90, Style.BROWN) : "&nbsp;").append("</td>");
		html.append("<td width=110 align=center>").append(dim("Page " + (page + 1) + " of " + pages)).append("</td><td width=100>").append((page < (pages - 1)) ? button("Next", view.page(page + 1).command(), 90, Style.BROWN) : "&nbsp;").append("</td></tr></table>");
	}

	private static int pages(int rows)
	{
		return Math.max(1, (rows + ROWS - 1) / ROWS);
	}

	/** A section bar: gold title on the left, a dim note on the right, a thin line under them. */
	private static void section(StringBuilder html, String title, String right)
	{
		html.append("<table border=0 cellpadding=2 cellspacing=0 width=").append(WIDTH).append("><tr><td width=375 height=20><font color=\"").append(GOLD).append("\">").append(clean(title)).append("</font></td><td width=375 align=right>").append(dim(right)).append("</td></tr></table>");
		rule(html);
		gap(html, GAP_S);
	}

	/** Opens a list table with its column names (closed by the caller); the column widths add up to the page width. */
	private static void head(StringBuilder html, int[] widths, String... names)
	{
		html.append("<table border=0 cellpadding=2 cellspacing=0 width=").append(WIDTH).append("><tr>");
		for (int i = 0; i < names.length; i++)
		{
			html.append("<td width=").append(widths[i]).append((i == 2) && "Lv".equals(names[i]) ? " align=right" : "").append(" height=18><font color=\"").append(HEAD).append("\">").append(names[i].isEmpty() ? "" : names[i]).append("</font></td>");
		}
		html.append("</tr>");
	}

	/** The dim help lines at the foot, each line its own row (the client draws a wrapped cell over the next row). */
	private static void hint(StringBuilder html, String text)
	{
		gap(html, GAP_M);
		rule(html);
		gap(html, GAP_S);
		html.append("<table border=0 cellpadding=0 cellspacing=0 width=").append(WIDTH - 40).append('>');
		for (String line : lines(text, HINT_LINE))
		{
			html.append("<tr><td height=16>").append(dim(line)).append("</td></tr>");
		}
		html.append("</table>");
	}

	/** Text that may be long, one row per line, in a colour. */
	private static void text(StringBuilder html, String align, String colour, String text)
	{
		html.append("<table border=0 cellpadding=0 cellspacing=0 width=").append(WIDTH).append('>');
		for (String line : lines(text, HINT_LINE))
		{
			html.append("<tr><td align=").append(align).append(" height=18><font color=\"").append(colour).append("\">").append(clean(line)).append("</font></td></tr>");
		}
		html.append("</table>");
	}

	/** A spacer (the client ignores one under 8 px). */
	private static void gap(StringBuilder html, int height)
	{
		html.append("<table><tr><td height=").append(height).append("></td></tr></table>");
	}

	/** The thin grey line between blocks. */
	private static void rule(StringBuilder html)
	{
		html.append("<img src=\"").append(SQUARE).append("\" width=").append(WIDTH).append(" height=1>");
	}

	private static String dim(String text)
	{
		return "<font color=" + DIM + ">" + clean(text) + "</font>"; // no quotes: the colour is six hex digits, and the pages are near the size limit
	}

	private static String count(int n, String one, String many)
	{
		return n + " " + ((n == 1) ? one : many);
	}

	/** @return the text cut at word boundaries into lines of at most {@code max} characters */
	static List<String> lines(String text, int max)
	{
		final List<String> out = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : text.split(" "))
		{
			if ((line.length() > 0) && ((line.length() + 1 + word.length()) > max))
			{
				out.add(line.toString());
				line = new StringBuilder();
			}
			if (line.length() > 0)
			{
				line.append(' ');
			}
			line.append(word);
		}
		if (line.length() > 0)
		{
			out.add(line.toString());
		}
		return out;
	}

	private static String nameCell(Member member)
	{
		final String name = clean(member.name()) + (member.partied() ? " *" : "");
		return member.online() ? ("<font color=\"" + GREEN + "\">" + name + "</font>") : name;
	}

	/** @return an action button in a colour (Classic art; {@link #forClient} swaps it for the Interlude one) */
	static String button(String label, String bypass, int width, Style style)
	{
		return "<button value=\"" + label + "\" action=\"bypass " + bypass + "\" width=" + width + " height=" + BTN_H + " back=\"" + style.back + "\" fore=\"" + style.fore + "\">";
	}

	/** @return one choice of a group (roles, levels, adena share, raid loot): the picked one drawn selected */
	static String pick(String label, String bypass, int width, boolean picked)
	{
		final String texture = picked ? SUB_ON : SUB_OFF;
		return "<button value=\"" + label + "\" action=\"bypass " + bypass + "\" width=" + width + " height=" + SUB_H + " back=\"" + texture + "\" fore=\"" + texture + "\">";
	}

	/** @return a page tab: the open one drawn selected */
	static String tab(String label, String bypass, boolean open)
	{
		final String texture = open ? TAB_ON : TAB_OFF;
		return "<button value=\"" + label + "\" action=\"bypass " + bypass + "\" width=" + TAB_W + " height=" + TAB_H + " back=\"" + texture + "\" fore=\"" + texture + "\">";
	}

	/**
	 * The page for the player's client. The page is drawn for the Classic client (its L2UI_NewTex buttons, tabs and underline, as the
	 * Living Services pages draw them, 750 wide). The Interlude client has none of that art, so there every button becomes the board's
	 * sek.cbui one and then the client's own L2UI_CH3 button ({@link BoardKit#interludeButtons}; the picked tab or choice drawn pressed), the underline a grey line, and the widths shrink to its 610.
	 * @param html a page of {@link #page}
	 * @param classic whether the player plays the Classic client
	 * @return the page to send
	 */
	static String forClient(String html, boolean classic)
	{
		if (classic || (html == null))
		{
			return html;
		}
		String page = scaleWidths(html, INTERLUDE_WIDTH);
		page = PICKED.matcher(page).replaceAll(" height=21 back=\"sek.cbui92\" fore=\"sek.cbui94\"");
		page = NEWTEX.matcher(page).replaceAll(" height=21 back=\"sek.cbui94\" fore=\"sek.cbui92\"");
		return BoardKit.interludeButtons(page.replace("<img src=\"" + UNDERLINE + "\"", "<img src=\"" + SQUARE + "\"").replace(" height=2>", " height=1>"));
	}

	/** Every width=N but a 32 px icon's, scaled from the Classic page width to {@code width}. */
	static String scaleWidths(String html, int width)
	{
		final Matcher m = WIDTH_ATTR.matcher(html);
		final StringBuilder out = new StringBuilder(html.length());
		while (m.find())
		{
			final int value = Integer.parseInt(m.group(1));
			final int tag = html.lastIndexOf('<', m.start());
			final boolean icon = (value <= 32) && (tag >= 0) && html.startsWith("<img", tag);
			m.appendReplacement(out, "width=" + (icon ? value : Math.max(1, Math.round((value * (float) width) / WIDTH))));
		}
		return m.appendTail(out).toString();
	}

	private static String itemName(ItemTemplate item, int enchant)
	{
		if (item == null)
		{
			return "?";
		}
		final int grade = Math.min(5, item.getCrystalType().ordinal());
		return ((enchant > 0) ? ("+" + enchant + " ") : "") + clean(item.getName()) + ((grade > 0) ? (" <font color=\"" + DIM + "\">" + "-DCBAS".charAt(grade) + "</font>") : "");
	}

	static String cut(String text, int max)
	{
		if (text == null)
		{
			return "";
		}
		return (text.length() <= max) ? text : (text.substring(0, Math.max(0, max - 2)) + "..");
	}

	static String adena(long value)
	{
		return String.format(Locale.ROOT, "%,d", value);
	}
}
