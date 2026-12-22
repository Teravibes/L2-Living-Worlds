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

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.item.ItemTemplate;

/**
 * The "My Clan" page on the Community Board (the clan desk, FPC-753 to FPC-758): a real player's clan with living bots in it,
 * managed in one place. Six tabs: Members (the bot roster, with party, raid party and gear buttons), Parties (the player's own
 * party and allied parties with their orders, and a saved lineup), Recruit (clanless living bots by role and level), Warehouse
 * (gear in the clan warehouse and who would wear it), Goals (what the clan should stock, and how) and Raid loot (where a raid
 * boss's drops go when the clan led the raid).
 * <p>Drawn like the Market tab so the two look alike on both clients: 610 wide, the board's own sek.cbui buttons (the Interlude
 * client has no L2UI_CT1 or L2UI_NewTex art; the Classic client draws sek.cbui too), a grey rule between blocks, one text line per
 * cell (the client does not wrap a cell for us) and grey help lines at the foot. Every page stays well under the board's three
 * packets (12,270 characters): ten rows a page. Pure: the population answers through {@link Host}.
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

	static final int ROWS = 10;
	private static final int WIDTH = 610;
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
	private static final String ON = "sek.cbui92";
	private static final String OFF = "sek.cbui94";
	private static final String GREY = "808080";
	private static final String GREEN = "77CC77";
	private static final String RED = "CC6666";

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
	 * @return the page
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
		final StringBuilder html = new StringBuilder(8192);
		html.append("<html><body><br><center>");
		final ClanInfo info = host.info(playerId);
		if (info == null)
		{
			html.append("<table width=").append(WIDTH).append("><tr><td align=center><font name=\"hs12\" color=\"LEVEL\">My Clan</font></td></tr></table><br>");
			html.append("<table width=").append(WIDTH).append("><tr><td align=center>You are not in a clan. Create one at a Grand Master or a Clan Manager in town,</td></tr><tr><td align=center>or join one, and its living bots show here.</td></tr></table>");
			return html.append("</center></body></html>").toString();
		}
		header(html, info, view);
		if (notice != null)
		{
			html.append("<table width=").append(WIDTH).append("><tr><td align=center><font color=\"LEVEL\">").append(clean(notice)).append("</font></td></tr></table>");
		}
		if (prompt != null)
		{
			html.append(prompt).append("<img src=\"L2UI.SquareGray\" width=").append(WIDTH).append(" height=1>");
		}
		switch (view.tab())
		{
			case PARTIES:
			{
				partiesPage(html, host.parties(playerId), info);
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

	/** The clan's name and level, its members and treasury, then the tabs. */
	private static void header(StringBuilder html, ClanInfo info, View view)
	{
		html.append("<table width=").append(WIDTH).append("><tr><td width=360><font name=\"hs12\" color=\"LEVEL\">").append(clean(info.name())).append("</font>&nbsp;<font color=\"").append(GREY).append("\">clan level ").append(info.level()).append("</font></td>");
		html.append("<td width=250 align=right><font color=\"").append(GREY).append("\">").append(info.bots()).append(" bots, ").append(info.players()).append((info.players() == 1) ? " player" : " players").append(", ").append(adena(info.treasury())).append(" adena</font></td></tr></table>");
		html.append("<img src=\"L2UI.SquareGray\" width=").append(WIDTH).append(" height=1><table width=").append(WIDTH).append("><tr>");
		for (int i = 0; i < TABS.length; i++)
		{
			html.append("<td width=100>").append(button(TABS[i], view.tab(i).command(), 96, i == view.tab())).append("</td>");
		}
		html.append("<td width=10></td></tr></table><img src=\"L2UI.SquareGray\" width=").append(WIDTH).append(" height=1>");
	}

	// ===== Members =====

	private static void membersPage(StringBuilder html, List<Member> all, View view, ClanInfo info)
	{
		roleBar(html, view, null);
		final List<Member> rows = byRole(all, view.filter());
		final int pages = pages(rows.size());
		final int page = Math.min(view.page(), pages - 1);
		html.append("<table width=").append(WIDTH).append("><tr><td width=110>Name</td><td width=120>Class</td><td width=30 align=right>Lv</td><td width=10></td><td width=55>Role</td><td width=125>Now</td><td width=160></td></tr>");
		for (Member member : rows.subList(page * ROWS, Math.min(rows.size(), (page + 1) * ROWS)))
		{
			html.append("<tr><td>").append(nameCell(member)).append("</td><td>").append(clean(member.className())).append("</td><td align=right>").append(member.level()).append("</td><td></td><td>").append(member.role()).append("</td><td><font color=\"").append(GREY).append("\">").append(clean(cut(member.doing(), 22))).append("</font></td><td>");
			html.append("<table><tr><td>").append(button("Party", COMMAND + " act party " + member.id() + " " + view.args(), 50, false)).append("</td><td>").append(button("Raid", COMMAND + " act raid " + member.id() + " " + view.args(), 50, false)).append("</td><td>").append(button("Info", new View(MEMBERS, view.filter(), view.near(), view.page(), member.id()).command(), 50, false)).append("</td></tr></table></td></tr>");
		}
		html.append("</table>");
		if (rows.isEmpty())
		{
			html.append("<br><table width=").append(WIDTH).append("><tr><td align=center>").append(all.isEmpty() ? "No living bots are in your clan yet. Find some on the Recruit tab." : "No bot of that role is in your clan.").append("</td></tr></table>");
		}
		pager(html, view, page, pages, rows.size(), "bot(s)");
		hint(html, "Party: into your own party. Raid: into an allied party of your command channel (you lead a party first). Info: gear, upgrades waiting in the warehouse, and dismissal. Green names are in the world now; a bot far away travels to you.");
	}

	private static void cardPage(StringBuilder html, MemberCard card, View view, ClanInfo info)
	{
		final Member member = card.member();
		final View back = new View(MEMBERS, view.filter(), view.near(), view.page(), 0L);
		html.append("<table width=").append(WIDTH).append("><tr><td width=410>").append(nameCell(member)).append("&nbsp;<font color=\"").append(GREY).append("\">").append(clean(member.className())).append(", level ").append(member.level()).append(", ").append(member.role()).append("</font></td><td width=200 align=right>").append(button("Back to roster", back.command(), 120, false)).append("</td></tr>");
		html.append("<tr><td><font color=\"").append(GREY).append("\">").append(clean(member.doing())).append("</font></td><td align=right><font color=\"").append(GREY).append("\">").append(adena(card.adena())).append(" adena</font></td></tr></table>");
		html.append("<img src=\"L2UI.SquareGray\" width=").append(WIDTH).append(" height=1>");
		html.append("<table width=").append(WIDTH).append("><tr><td width=36></td><td width=80>Slot</td><td width=494>Wears</td></tr>");
		for (Worn worn : card.worn())
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(worn.itemId());
			html.append("<tr><td>").append(MarketBoard.icon(item)).append("</td><td><font color=\"").append(GREY).append("\">").append(clean(worn.slot())).append("</font></td><td>").append(itemName(item, worn.enchant())).append("</td></tr>");
		}
		html.append("</table>");
		if (card.worn().isEmpty())
		{
			html.append("<table width=").append(WIDTH).append("><tr><td align=center>It wears nothing that shows.</td></tr></table>");
		}
		html.append("<img src=\"L2UI.SquareGray\" width=").append(WIDTH).append(" height=1><table width=").append(WIDTH).append("><tr><td>Upgrades waiting for it in the clan warehouse: ");
		if (card.upgrades().isEmpty())
		{
			html.append("<font color=\"").append(GREY).append("\">none</font>");
		}
		else
		{
			final List<String> names = new ArrayList<>();
			for (int itemId : card.upgrades())
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				names.add((item == null) ? ("item " + itemId) : clean(item.getName()));
			}
			html.append("<font color=\"LEVEL\">").append(clean(cut(String.join(", ", names), 60))).append("</font>");
		}
		html.append("</td></tr></table><br>");
		html.append("<table width=").append(WIDTH).append("><tr><td width=130>").append(button("Invite to party", COMMAND + " act party " + member.id() + " " + view.args(), 120, false)).append("</td><td width=130>").append(button("Add to raid party", COMMAND + " act raid " + member.id() + " " + view.args(), 120, false)).append("</td><td width=220></td><td width=130>");
		if (info.mayKick())
		{
			html.append(button("Dismiss", COMMAND + " act kickask " + member.id() + " " + view.args(), 120, false));
		}
		html.append("</td></tr></table>");
		hint(html, "Give it gear by putting the piece in the clan warehouse (Warehouse tab), or trade it the piece and whisper it \"wear it\". Give in the Warehouse tab works on a bot in the world too.");
	}

	/** The confirmation of a dismissal: the bot's name and two buttons. */
	static String kickAsk(String name, long botId, View view)
	{
		return "<table width=" + WIDTH + "><tr><td align=center>Dismiss <font color=\"LEVEL\">" + clean(name) + "</font> from the clan? It cannot rejoin a clan for a while, as with any dismissal.</td></tr></table><table width=" + WIDTH + "><tr><td width=180></td><td width=125>" + button("Yes, dismiss", COMMAND + " act kick " + botId + " " + view.args(), 120, false) + "</td><td width=125>" + button("Keep it", view.command(), 120, false) + "</td><td width=180></td></tr></table>";
	}

	// ===== Parties =====

	private static void partiesPage(StringBuilder html, PartyView view, ClanInfo info)
	{
		html.append("<table width=").append(WIDTH).append("><tr><td width=125>").append(button("Clan raid party", COMMAND + " act clanparty", 120, false)).append("</td><td width=125>").append(button("Any bots party", COMMAND + " act anyparty", 120, false)).append("</td><td width=60></td><td width=100>").append(button("Hold all", COMMAND + " act order -1 hold", 95, false)).append("</td><td width=100>").append(button("Follow all", COMMAND + " act order -1 follow", 95, false)).append("</td><td width=100>").append(button("Dismiss all", COMMAND + " act dismiss 0", 95, false)).append("</td></tr></table>");
		html.append("<img src=\"L2UI.SquareGray\" width=").append(WIDTH).append(" height=1>");
		int shown = 0;
		for (PartyRow party : view.parties())
		{
			html.append("<table width=").append(WIDTH).append("><tr><td width=250><font color=\"LEVEL\">").append(clean(party.title())).append("</font></td><td width=90>").append(button("Hold", COMMAND + " act order " + party.number() + " hold", 85, false)).append("</td><td width=90>").append(button("Follow", COMMAND + " act order " + party.number() + " follow", 85, false)).append("</td><td width=90>").append(button("Assist", COMMAND + " act order " + party.number() + " assist", 85, false)).append("</td><td width=90>");
			if (party.number() > 0)
			{
				html.append(button("Dismiss", COMMAND + " act dismiss " + party.number(), 85, false));
			}
			html.append("</td></tr></table><table width=").append(WIDTH).append(">");
			// Three members a row in one cell each keeps five full parties within one page (the board's size limit).
			for (int i = 0; i < party.members().size(); i += 3)
			{
				html.append("<tr>");
				for (int j = i; j < (i + 3); j++)
				{
					html.append((j < party.members().size()) ? lineCell(party.members().get(j)) : "<td width=203></td>");
				}
				html.append("</tr>");
			}
			html.append("</table>");
			if (party.members().isEmpty())
			{
				html.append("<table width=").append(WIDTH).append("><tr><td><font color=\"").append(GREY).append("\">No bots in it yet: they are on their way.</font></td></tr></table>");
			}
			shown++;
		}
		if (shown == 0)
		{
			html.append("<br><table width=").append(WIDTH).append("><tr><td align=center>You have no bots in a party. Invite clan bots on the Members tab, or form a clan raid party here.</td></tr></table>");
		}
		html.append("<img src=\"L2UI.SquareGray\" width=").append(WIDTH).append(" height=1>");
		html.append("<table width=").append(WIDTH).append("><tr><td width=110>Saved lineup:</td><td width=260><font color=\"").append(GREY).append("\">").append((view.lineup() == null) ? "none" : clean(view.lineup())).append("</font></td><td width=120>").append(button("Save lineup", COMMAND + " act save", 115, false)).append("</td><td width=120>").append(button("Restore lineup", COMMAND + " act restore", 115, false)).append("</td></tr></table>");
		hint(html, (view.leads() ? "" : "Lead a party with at least one member to bring allied parties. ") + "Clan raid party: up to nine of your clan's bots near your level, a tank, a healer and a buffer first. Any bots party: the same from all living bots. Save lineup keeps who is in which party, also over a restart; Restore calls them back.");
	}

	/** One party member: name, level and health (the class is on the Members tab). */
	private static String lineCell(Line line)
	{
		final String hp = line.dead() ? "<font color=" + RED + ">dead</font>" : ("<font color=" + ((line.hp() < 50) ? RED : GREEN) + ">" + line.hp() + "%</font>");
		return "<td width=203>" + clean(cut(line.name(), 16)) + " <font color=" + GREY + ">" + line.level() + "</font> " + hp + "</td>";
	}

	// ===== Recruit =====

	private static void recruitPage(StringBuilder html, List<Member> rows, View view, ClanInfo info)
	{
		roleBar(html, view, view.near() ? "Show all levels" : "Near my level"); // the button says what a click does
		final int pages = pages(rows.size());
		final int page = Math.min(view.page(), pages - 1);
		html.append("<table width=").append(WIDTH).append("><tr><td width=110>Name</td><td width=130>Class</td><td width=30 align=right>Lv</td><td width=10></td><td width=60>Role</td><td width=200>Now</td><td width=70></td></tr>");
		for (Member member : rows.subList(page * ROWS, Math.min(rows.size(), (page + 1) * ROWS)))
		{
			html.append("<tr><td>").append(nameCell(member)).append("</td><td>").append(clean(member.className())).append("</td><td align=right>").append(member.level()).append("</td><td></td><td>").append(member.role()).append("</td><td><font color=\"").append(GREY).append("\">").append(clean(cut(member.doing(), 32))).append("</font></td><td>");
			if (info.mayInvite() && (info.room() > 0))
			{
				html.append(button("Invite", COMMAND + " act recruit " + member.id() + " " + view.args(), 65, false));
			}
			html.append("</td></tr>");
		}
		html.append("</table>");
		if (rows.isEmpty())
		{
			html.append("<br><table width=").append(WIDTH).append("><tr><td align=center>No clanless living bot of that kind is free right now.</td></tr></table>");
		}
		pager(html, view, page, pages, rows.size(), "bot(s)");
		hint(html, (view.near() ? "Showing bots within 5 levels of you. " : "Showing every level, nearest to yours first. ") + (!info.mayInvite() ? "Only members with the invite right can invite. " : (info.room() <= 0) ? "Your clan is full: level it up for more room. " : "") + "The bot gets your offer as a whisper and answers at once: most say yes, one that holds a grudge against you never does, and one that just left a clan waits. A bot you asked is asked again only after a day.");
	}

	// ===== Warehouse =====

	private static void warehousePage(StringBuilder html, List<Piece> all, PlayerClanRules.Settings settings, View view, ClanInfo info)
	{
		html.append("<table width=").append(WIDTH).append("><tr><td width=430>Bots take upgrades from the warehouse on their own: <font color=\"").append(settings.share() ? GREEN : RED).append("\">").append(settings.share() ? "On" : "Off").append("</font></td><td width=180 align=right>");
		if (info.leader())
		{
			html.append(button(settings.share() ? "Turn it off" : "Turn it on", COMMAND + " act share " + (settings.share() ? 0 : 1), 120, false));
		}
		html.append("</td></tr></table>");
		// The share of hunting adena the clan's bots pay into the warehouse (FPC-763): the leader's pick, else the server's.
		final double serverTithe = LivingClans.settings().playerClanTithe();
		final double tithe = settings.ownTithe() ? settings.tithe() : serverTithe;
		html.append("<table width=").append(WIDTH).append("><tr><td width=250>Bots pay of their hunting adena: <font color=\"").append(GREEN).append("\">").append(PlayerClanRules.percentLabel(tithe)).append("</font>").append(settings.ownTithe() ? "" : " <font color=\"" + GREY + "\">(server)</font>").append("</td>");
		if (info.leader())
		{
			for (double step : PlayerClanRules.Settings.TITHES)
			{
				html.append("<td width=40>").append(button(PlayerClanRules.percentLabel(step), COMMAND + " act tithe " + Math.round(step), 38, settings.ownTithe() && (step == settings.tithe()))).append("</td>");
			}
			html.append("<td width=40>").append(button("Server", COMMAND + " act tithe default", 38, !settings.ownTithe())).append("</td>");
		}
		html.append("</tr></table><img src=\"L2UI.SquareGray\" width=").append(WIDTH).append(" height=1>");
		final int pages = pages(all.size());
		final int page = Math.min(view.page(), pages - 1);
		html.append("<table width=").append(WIDTH).append("><tr><td width=36></td><td width=250>Gear in the clan warehouse</td><td width=200>Best for</td><td width=124></td></tr>");
		for (Piece piece : all.subList(page * ROWS, Math.min(all.size(), (page + 1) * ROWS)))
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(piece.itemId());
			html.append("<tr><td>").append(MarketBoard.icon(item)).append("</td><td>").append(itemName(item, piece.enchant())).append("</td><td>").append((piece.fit() == null) ? "<font color=\"" + GREY + "\">no bot gains from it</font>" : clean(piece.fit())).append("</td><td>");
			if (info.mayWarehouse() && (piece.fitId() != 0L))
			{
				html.append(button("Give", COMMAND + " act give " + piece.objectId() + " " + piece.fitId() + " " + view.args(), 65, false));
			}
			html.append("</td></tr>");
		}
		html.append("</table>");
		if (all.isEmpty())
		{
			html.append("<br><table width=").append(WIDTH).append("><tr><td align=center>No gear in the clan warehouse. Deposit pieces at a warehouse keeper and they show here.</td></tr></table>");
		}
		pager(html, view, page, pages, all.size(), "piece(s)");
		hint(html, "The share of their hunting adena your clan's bots pay into the clan warehouse is up to your leader (Server: the server's setting); a high share fills the warehouse faster but the bots gear up more slowly. Give hands the piece to the bot shown, who puts it on, also when it is in the world right now. With the setting on, bots also take what they gain from on their own, and a bot puts the gear it outgrows back in for a clanmate.");
	}

	// ===== Goals =====

	private static void goalsPage(StringBuilder html, List<GoalRow> goals, ClanInfo info)
	{
		html.append("<table width=").append(WIDTH).append("><tr><td width=36></td><td width=170>Goal</td><td width=80 align=right>Have</td><td width=10></td><td width=60>How</td><td width=134>State</td><td width=120></td></tr>");
		for (GoalRow row : goals)
		{
			final PlayerClanRules.Goal goal = row.goal();
			final ItemTemplate item = ItemData.getInstance().getTemplate(goal.itemId());
			html.append("<tr><td>").append(MarketBoard.icon(item)).append("</td><td>").append(itemName(item, 0)).append("</td><td align=right>").append(adena(Math.min(row.held(), goal.count()))).append(" / ").append(adena(goal.count())).append("</td><td></td><td>").append(goal.approach().label()).append("</td><td><font color=\"").append(goal.paused() ? GREY : GREEN).append("\">").append(clean(cut(row.state(), 22))).append("</font></td><td>");
			if (info.leader())
			{
				html.append("<table><tr><td>").append(button(goal.paused() ? "Resume" : "Pause", COMMAND + " act goalpause " + goal.id(), 58, false)).append("</td><td>").append(button("Cancel", COMMAND + " act goalcancel " + goal.id(), 58, false)).append("</td></tr></table>");
			}
			html.append("</td></tr><tr><td></td><td colspan=6><font color=\"").append(GREY).append("\">").append(clean(cut(row.bots() + ((goal.spent() > 0L) ? (", spent " + adena(goal.spent()) + " adena") : "") + ((goal.maxPrice() > 0L) ? (", up to " + adena(goal.maxPrice()) + " each") : ""), 90))).append("</font></td></tr>");
		}
		html.append("</table>");
		if (goals.isEmpty())
		{
			html.append("<table width=").append(WIDTH).append("><tr><td align=center>No goals. Set one below: the clan works on it while the server runs.</td></tr></table>");
		}
		html.append("<img src=\"L2UI.SquareGray\" width=").append(WIDTH).append(" height=1>");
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
		// The client fills a $name in only when it stands alone between spaces, so each field is between bars.
		html.append("<table width=").append(WIDTH).append("><tr><td width=60>Item</td><td width=220><edit var=\"item\" width=210 height=13></td><td width=50>Count</td><td width=70><edit var=\"cnt\" width=60 height=13></td><td width=40>How</td><td width=170><combobox width=100 height=17 var=\"how\" list=\"Auto;Buy;Farm;Craft\"></td></tr>");
		html.append("<tr><td>Max each</td><td><edit var=\"price\" width=100 height=13></td><td>Bots</td><td colspan=2><edit var=\"bots\" width=105 height=13></td><td>").append(button("Set goal", COMMAND + " act goal $cnt | $price | $how | $bots | $item", 100, false)).append("</td></tr></table>");
		hint(html, "Item: its name as the game shows it, or its id. Max each: the most the treasury pays for one (blank: a fair price). Bots: names, separated by commas, for Farm and Craft (blank: any clan bot). Auto buys what is on sale and has the bots farm the rest; Craft needs a crafter in the clan who can make it. Everything lands in the clan warehouse.");
	}

	// ===== Raid loot =====

	private static void lootPage(StringBuilder html, PlayerClanRules.Settings settings, ClanInfo info)
	{
		html.append("<br><table width=").append(WIDTH).append("><tr><td align=center>When your clan leads a raid, the raid boss's drops go:</td></tr></table><br>");
		html.append("<table width=").append(WIDTH).append(">");
		for (PlayerClanRules.LootMode mode : PlayerClanRules.LootMode.values())
		{
			final boolean picked = mode == settings.loot();
			html.append("<tr><td width=210>").append(info.leader() ? button(mode.label(), COMMAND + " act loot " + mode.name(), 205, picked) : ("<font color=\"" + (picked ? "LEVEL" : GREY) + "\">" + mode.label() + "</font>")).append("</td><td width=10></td><td width=390><font color=\"").append(picked ? "LEVEL" : GREY).append("\">").append(mode.hint()).append("</font></td></tr><tr><td height=6></td></tr>");
		}
		html.append("</table>");
		hint(html, (info.leader() ? "" : "Your clan leader picks this. ") + "The rule applies when the raid's leader is in your clan and most of the raiders in range (your party and its command channel) are your clan's members, players and bots. Adena is not routed: it drops as usual. When the warehouse is full, drops fall as usual.");
	}

	// ===== Pieces =====

	/** The role filter row, and on Recruit the level switch. */
	private static void roleBar(StringBuilder html, View view, String levelLabel)
	{
		html.append("<table width=").append(WIDTH).append("><tr><td width=50><font color=\"").append(GREY).append("\">Role</font></td>");
		for (int i = 0; i < ROLES.length; i++)
		{
			html.append("<td width=70>").append(button(ROLES[i], new View(view.tab(), i, view.near(), 0, 0L).command(), 65, i == view.filter())).append("</td>");
		}
		html.append("<td width=55></td><td width=155>");
		if (levelLabel != null)
		{
			html.append(button(levelLabel, new View(view.tab(), view.filter(), !view.near(), 0, 0L).command(), 120, false));
		}
		html.append("</td></tr></table>");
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

	private static void pager(StringBuilder html, View view, int page, int pages, int rows, String what)
	{
		html.append("<table width=").append(WIDTH).append("><tr><td width=170><font color=\"").append(GREY).append("\">").append(rows).append(' ').append(what).append("</font></td><td width=100 align=right>");
		if (page > 0)
		{
			html.append(button("Previous", view.page(page - 1).command(), 90, false));
		}
		html.append("</td><td width=100 align=center>Page ").append(page + 1).append(" of ").append(pages).append("</td><td width=100>");
		if (page < (pages - 1))
		{
			html.append(button("Next", view.page(page + 1).command(), 90, false));
		}
		html.append("</td><td width=140></td></tr></table>");
	}

	private static int pages(int rows)
	{
		return Math.max(1, (rows + ROWS - 1) / ROWS);
	}

	/** The grey help lines at the foot, each line its own row (the client draws a wrapped cell over the next row). */
	private static void hint(StringBuilder html, String text)
	{
		html.append("<br><table width=").append(WIDTH).append(">");
		for (String line : lines(text, 95))
		{
			html.append("<tr><td><font color=\"").append(GREY).append("\">").append(clean(line)).append("</font></td></tr>");
		}
		html.append("</table>");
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

	/** @return a board button; the one in use is drawn pressed */
	static String button(String label, String bypass, int width, boolean current)
	{
		return "<button value=\"" + label + "\" action=\"bypass " + bypass + "\" width=" + width + " height=21 back=\"" + (current ? ON : OFF) + "\" fore=\"" + (current ? OFF : ON) + "\">";
	}

	private static String itemName(ItemTemplate item, int enchant)
	{
		if (item == null)
		{
			return "?";
		}
		final int grade = Math.min(5, item.getCrystalType().ordinal());
		return ((enchant > 0) ? ("+" + enchant + " ") : "") + clean(item.getName()) + ((grade > 0) ? (" <font color=\"" + GREY + "\">" + "-DCBAS".charAt(grade) + "</font>") : "");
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
