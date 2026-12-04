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
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.item.ItemTemplate;

/**
 * The market page on the Community Board (FPC-594): what the bot stalls sell and buy right now, and what the gear crafters
 * can craft, with item icons, a name search, town, grade and sort filters and pages. A row can mark its stall on the radar, and a
 * craft row can be ordered from the crafter that offers it (FPC-636; before only the Merchant). It only reads: buying and selling happen at the stall, as with a player store.
 */
final class MarketBoard
{
	/** The board command and its Community Board tab. */
	static final String COMMAND = "_bbsmarket";

	/** What the page needs from the population. */
	interface Host
	{
		boolean stallsOn();

		List<LivingPopulationStalls.Line> lines(boolean buying);

		List<String> towns();

		/** @return what the gear crafters can craft now for this player, each piece from the crafter that quotes it lowest (FPC-636) */
		List<Quote> craftQuotes(long playerId);

		/** @return whether players can post buy orders (FPC-598) */
		boolean playerOrdersOn();

		/** @return how many open orders a player may have */
		int playerOrderMax();

		/** @return the player's open buy orders */
		List<BuyOrders.Order> playerOrders(long playerId);

		/** @return what hunters brought the player, by town and item */
		Map<String, Map<Integer, Long>> waiting(long playerId);

		/** @return the town the player stands in, or null */
		String townOf(long playerId);

		/** @return the player's craft job with a crafter, or null when it has none */
		CraftJob craftJob(long playerId);
	}

	/**
	 * A player's craft job, for the My orders tab.
	 * @param productId the piece
	 * @param crafter the crafter's name
	 * @param town where it waits when ready, else where the crafter is (empty when unknown)
	 * @param state what it is doing: queued, waiting for the player's yes, being made, ready
	 * @param due what the player pays at the trade (0 while not known yet)
	 * @param pieces how many of it the job hands over (a stack of materials or shots, FPC-659)
	 */
	record CraftJob(int productId, String crafter, String town, String state, long due, int pieces)
	{
		CraftJob(int productId, String crafter, String town, String state, long due)
		{
			this(productId, crafter, town, state, due, 1);
		}
	}

	/**
	 * A piece a crafter can craft now.
	 * @param productId the piece
	 * @param price about what it asks
	 * @param crafterId the crafter
	 * @param crafter its name
	 * @param town where it is (empty when unknown)
	 * @param pieces how many one craft makes, all of them in the price (materials and shots, FPC-659); 1 for gear
	 */
	record Quote(int productId, long price, long crafterId, String crafter, String town, int pieces)
	{
		Quote(int productId, long price, long crafterId, String crafter, String town)
		{
			this(productId, price, crafterId, crafter, town, 1);
		}
	}

	/**
	 * What the page shows: tab, filters and page, read from the command and written back into every link.
	 * @param tab 0 buy, 1 sell, 2 craft, 3 the player's own orders
	 * @param town index into the towns, -1 all
	 * @param grade crystal grade (0 none to 5 S), -1 all
	 * @param sort 0 cheapest first, 1 dearest first, 2 by name
	 * @param page from 0
	 * @param query name search, "" for none
	 */
	record View(int tab, int town, int grade, int sort, int page, String query)
	{
		/** @return the command that shows this view */
		String command()
		{
			return COMMAND + " " + args();
		}

		/** @return this view as the command's arguments, so a Find or Order button comes back to the same page */
		String args()
		{
			return tab + " " + town + " " + grade + " " + sort + " " + page + (query.isEmpty() ? "" : (" " + query));
		}

		View with(int newTab, int newTown, int newGrade, int newSort, int newPage)
		{
			return new View(newTab, newTown, newGrade, newSort, newPage, query);
		}
	}

	static final int ROWS = 10; // with the one-line filter bar the pager stays in view
	private static final String[] TABS =
	{
		"Buy",
		"Sell",
		"Craft",
		"My orders"
	};
	private static final String[] GRADES =
	{
		"No grade",
		"D grade",
		"C grade",
		"B grade",
		"A grade",
		"S grade"
	};
	private static final String ALL_TOWNS = "All towns";
	private static final String ALL_GRADES = "All grades";
	private static final String[] SORTS =
	{
		"Lowest price",
		"Highest price",
		"Name"
	};

	private MarketBoard()
	{
	}

	/**
	 * @param args what follows the command
	 * @return the view it names; anything missing or bad falls back to the first tab, all towns and grades, cheapest first
	 */
	static View parse(String args)
	{
		final String[] part = (args == null) ? new String[0] : args.trim().split("\\s+", 6);
		return new View(Math.max(0, Math.min(TABS.length - 1, number(part, 0, 0))), Math.max(-1, number(part, 1, -1)), Math.max(-1, Math.min(5, number(part, 2, -1))), Math.max(0, Math.min(2, number(part, 3, 0))), Math.max(0, number(part, 4, 0)), (part.length > 5) ? clean(part[5]).trim() : "");
	}

	private static int number(String[] part, int index, int otherwise)
	{
		try
		{
			return (part.length > index) && !part[index].isEmpty() ? Integer.parseInt(part[index]) : otherwise;
		}
		catch (NumberFormatException e)
		{
			return otherwise;
		}
	}

	/** @return text safe in the page and in a bypass: no markup, no quotes */
	static String clean(String text)
	{
		return (text == null) ? "" : text.replace("<", "").replace(">", "").replace("\"", "").replace("&", "and").replace("$", "");
	}

	/**
	 * @param host the population
	 * @param playerId the player looking (the Craft tab quotes for them)
	 * @param view what to show
	 * @param notice a line shown on top (an order's answer), or null
	 * @return the page
	 */
	static String page(Host host, long playerId, View view, String notice)
	{
		final List<String> towns = host.towns();
		final StringBuilder html = new StringBuilder(8192);
		html.append("<html><body><br><center>");
		// Tabs.
		html.append("<table width=610><tr>");
		for (int i = 0; i < TABS.length; i++)
		{
			html.append("<td width=90><button value=\"").append(TABS[i]).append("\" action=\"bypass ").append(view.with(i, view.town(), view.grade(), view.sort(), 0).command()).append("\" width=85 height=21 back=\"").append((i == view.tab()) ? "sek.cbui92" : "sek.cbui94").append("\" fore=\"").append((i == view.tab()) ? "sek.cbui94" : "sek.cbui92").append("\"></td>");
		}
		html.append("<td width=250></td></tr></table>");
		if (notice != null)
		{
			html.append("<table width=610><tr><td><font color=\"LEVEL\">").append(clean(notice)).append("</font></td></tr></table>");
		}
		if (view.tab() == 2)
		{
			craftPage(html, host.craftQuotes(playerId), view);
		}
		else if (view.tab() == 3)
		{
			ordersPage(html, host, playerId);
		}
		else
		{
			if (!host.stallsOn())
			{
				html.append("<table width=610><tr><td><font color=\"808080\">The bots' stalls are not open on this server: only the players' own stores are listed.</font></td></tr></table>");
			}
			stallPage(html, host, view, towns);
		}
		return html.append("</center></body></html>").toString();
	}

	private static void filters(StringBuilder html, View view, List<String> towns, List<String> shownTowns)
	{
		final List<String> townLabels = new ArrayList<>();
		for (String town : shownTowns)
		{
			townLabels.add(shortTown(town));
		}
		final String current = ((view.town() >= 0) && (view.town() < towns.size())) ? shortTown(towns.get(view.town())) : ALL_TOWNS;
		bar(html, view, view.tab(), townLabels, current, 0);
	}

	/**
	 * The filter bar (FPC-606): town, grade and sort drop-downs, the name search and one Search button that applies them
	 * all. The client sends a drop-down's choice only with a button, and selects a list's first entry, so the one in use
	 * leads its list. The command is "filter tab | town | grade | sort | search": the client fills in a $name only when it
	 * stands alone between spaces ("|$q" reached the server as a literal "q").
	 * @param townLabels the towns to offer, or null for no town drop-down (the Craft tab)
	 */
	private static void bar(StringBuilder html, View view, int tab, List<String> townLabels, String currentTown, int firstGrade)
	{
		html.append("<table width=610><tr>");
		final StringBuilder command = new StringBuilder(COMMAND).append(" filter ").append(tab).append(" | ");
		if (townLabels != null)
		{
			final List<String> list = new ArrayList<>();
			list.add(ALL_TOWNS);
			list.addAll(townLabels);
			html.append("<td width=34>Town</td><td width=125>").append(combo("town", 120, list, currentTown)).append("</td>");
			command.append("$town");
		}
		command.append(" | ");
		final List<String> grades = new ArrayList<>();
		grades.add(ALL_GRADES);
		for (int grade = firstGrade; grade < GRADES.length; grade++)
		{
			grades.add(GRADES[grade]);
		}
		html.append("<td width=38>Grade</td><td width=90>").append(combo("grade", 85, grades, (view.grade() < 0) ? ALL_GRADES : GRADES[view.grade()])).append("</td>");
		html.append("<td width=30>Sort</td><td width=80>").append(combo("sort", 75, List.of(SORTS), SORTS[view.sort()])).append("</td>");
		command.append("$grade | $sort | $q");
		html.append("<td width=125><edit var=\"q\" width=120 height=13></td><td width=70><button value=\"Search\" action=\"bypass ").append(command).append("\" width=65 height=21 back=\"sek.cbui94\" fore=\"sek.cbui92\"></td>");
		html.append("</tr></table>");
		if (!view.query().isEmpty())
		{
			html.append("<table width=610><tr><td width=300>Showing names with <font color=\"LEVEL\">").append(view.query()).append("</font></td><td width=310>").append(link(new View(tab, view.town(), view.grade(), view.sort(), 0, ""), "Clear search", false)).append("</td></tr></table>");
		}
		html.append("<img src=\"L2UI.SquareGray\" width=610 height=1>");
	}

	/** @return a drop-down with the current choice first (the client shows the first entry as chosen) */
	private static String combo(String var, int width, List<String> labels, String current)
	{
		final StringBuilder list = new StringBuilder(current);
		for (String label : labels)
		{
			if (!label.equals(current))
			{
				list.append(';').append(label);
			}
		}
		return "<combobox width=" + width + " height=17 var=\"" + var + "\" list=\"" + list + "\">";
	}

	/**
	 * @param text what follows "filter ": "tab|town|grade|sort|search", the labels as the drop-downs show them
	 * @param towns every town, as the board indexes them
	 * @return the view it names; an unknown label falls back to all
	 */
	static View parseFilter(String text, List<String> towns)
	{
		final String[] part = ((text == null) ? "" : text).split("\\|", -1);
		for (int i = 0; i < part.length; i++)
		{
			part[i] = part[i].trim();
		}
		final int tab = Math.max(0, Math.min(TABS.length - 1, number(part, 0, 0)));
		final String townLabel = (part.length > 1) ? part[1].trim() : "";
		int town = -1;
		for (int i = 0; i < towns.size(); i++)
		{
			if (shortTown(towns.get(i)).equalsIgnoreCase(townLabel) || towns.get(i).equalsIgnoreCase(townLabel))
			{
				town = i;
				break;
			}
		}
		final int grade = (part.length > 2) ? List.of(GRADES).indexOf(part[2].trim()) : -1;
		final int sort = (part.length > 3) ? Math.max(0, List.of(SORTS).indexOf(part[3].trim())) : 0;
		final String query = (part.length > 4) ? clean(String.join(" ", java.util.Arrays.copyOfRange(part, 4, part.length))).trim() : "";
		return new View(tab, town, grade, sort, 0, query);
	}

	/** @return a filter button; the one in use is drawn pressed, like the current tab */
	private static String link(View view, String label, boolean current)
	{
		return "<button value=\"" + label + "\" action=\"bypass " + view.command() + "\" width=90 height=21 back=\"" + (current ? "sek.cbui92" : "sek.cbui94") + "\" fore=\"" + (current ? "sek.cbui94" : "sek.cbui92") + "\">";
	}

	/** @return a town's name short enough for a filter button ("Talking Island Village" reads "Talking Island") */
	static String shortTown(String town)
	{
		return town.endsWith(" Village") ? town.substring(0, town.length() - " Village".length()) : town;
	}

	/** @return whether an item passes the grade filter and the name search */
	static boolean matches(ItemTemplate item, View view)
	{
		if (item == null)
		{
			return false;
		}
		if ((view.grade() >= 0) && (Math.min(5, item.getCrystalType().ordinal()) != view.grade()))
		{
			return false;
		}
		return view.query().isEmpty() || item.getName().toLowerCase(Locale.ROOT).contains(view.query().toLowerCase(Locale.ROOT));
	}

	private static void stallPage(StringBuilder html, Host host, View view, List<String> towns)
	{
		final boolean buying = view.tab() == 1;
		final List<LivingPopulationStalls.Line> all = host.lines(buying);
		final List<String> shownTowns = new ArrayList<>();
		all.forEach(line -> { if (!shownTowns.contains(line.town())) shownTowns.add(line.town()); });
		shownTowns.sort(Comparator.naturalOrder());
		filters(html, view, towns, shownTowns);
		final String town = ((view.town() >= 0) && (view.town() < towns.size())) ? towns.get(view.town()) : null;
		final List<LivingPopulationStalls.Line> rows = new ArrayList<>();
		for (LivingPopulationStalls.Line line : all)
		{
			if (((town == null) || town.equals(line.town())) && matches(ItemData.getInstance().getTemplate(line.itemId()), view))
			{
				rows.add(line);
			}
		}
		rows.sort(order(view.sort()));
		final int pages = Math.max(1, (rows.size() + ROWS - 1) / ROWS);
		final int page = Math.min(view.page(), pages - 1);
		html.append("<table width=610><tr><td width=36></td><td width=185>").append(buying ? "Wanted" : "For sale").append("</td><td width=60 align=right>Count</td><td width=85 align=right>").append(buying ? "Pays each" : "Price each").append("</td><td width=10></td><td width=100>").append(buying ? "Buyer" : "Seller").append("</td><td width=100>Town</td><td width=34></td></tr>");
		for (LivingPopulationStalls.Line line : rows.subList(page * ROWS, Math.min(rows.size(), (page + 1) * ROWS)))
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(line.itemId());
			html.append("<tr><td>").append(icon(item)).append("</td><td>").append(name(item, line.enchant())).append("</td><td align=right>").append(String.format(Locale.ROOT, "%,d", line.count())).append("</td><td align=right><font color=\"LEVEL\">").append(String.format(Locale.ROOT, "%,d", line.price())).append("</font></td><td></td><td>").append(clean(line.seller())).append("</td><td>").append(clean(shortTown(line.town()))).append("</td>");
			html.append("<td><button value=\"Find\" action=\"bypass ").append(COMMAND).append(" show ").append(line.objectId()).append(' ').append(view.with(view.tab(), view.town(), view.grade(), view.sort(), page).args()).append("\" width=34 height=21 back=\"sek.cbui94\" fore=\"sek.cbui92\"></td></tr>");
		}
		html.append("</table>");
		if (rows.isEmpty())
		{
			html.append("<br><table width=610><tr><td align=center>Nothing ").append(buying ? "is wanted" : "is for sale").append(" that matches. Stalls change as the bots hunt, sell and order.</td></tr></table>");
		}
		pager(html, view, page, pages, rows.size());
		html.append("<br><table width=610><tr><td><font color=\"808080\">").append(buying ? "Walk to the store and sell into it. A bot pays from the adena it set aside for its order." : "Walk to the store and buy. A bot with an [Offline] stall is out hunting; the stall keeps selling for it.").append(" Find marks the stall on your radar.</font></td></tr></table>");
	}

	private static void craftPage(StringBuilder html, List<Quote> quotes, View view)
	{
		bar(html, view, 2, null, null, 0); // materials and shots have no grade or one of their own (FPC-659)
		craftRows(html, quotes, view);
	}

	/**
	 * The Craft tab's rows: what the crafters can make for this player now, who, and at about what price.
	 * @param html the page so far
	 * @param quotes her quotes
	 * @param view what to show
	 */
	static void craftRows(StringBuilder html, List<Quote> quotes, View view)
	{
		final List<Quote> rows = new ArrayList<>();
		for (Quote quote : quotes)
		{
			if (matches(ItemData.getInstance().getTemplate(quote.productId()), view))
			{
				rows.add(quote);
			}
		}
		final Comparator<Quote> byName = Comparator.comparing(quote -> itemName(quote.productId()));
		rows.sort((view.sort() == 2) ? byName : (view.sort() == 1) ? Comparator.comparingLong(Quote::price).reversed().thenComparing(byName) : Comparator.comparingLong(Quote::price).thenComparing(byName));
		final int pages = Math.max(1, (rows.size() + ROWS - 1) / ROWS);
		final int page = Math.min(view.page(), pages - 1);
		// How many to order (FPC-659): blank is one craft. The client fills $amount in only standing alone between spaces, so a "|" follows it.
		html.append("<table width=610><tr><td width=300><font color=\"808080\">Materials and shots: how many you want (blank for one craft)</font></td><td width=70><edit var=\"amount\" width=60 height=13></td><td width=240></td></tr></table>");
		html.append("<table width=610><tr><td width=36></td><td width=230>Crafters can make now</td><td width=90 align=right>About</td><td width=10></td><td width=170>Crafter</td><td width=74></td></tr>");
		for (Quote quote : rows.subList(page * ROWS, Math.min(rows.size(), (page + 1) * ROWS)))
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(quote.productId());
			html.append("<tr><td>").append(icon(item)).append("</td><td>").append(name(item, 0)).append((quote.pieces() > 1) ? (" x" + quote.pieces()) : "").append("</td><td align=right><font color=\"LEVEL\">").append(String.format(Locale.ROOT, "%,d", quote.price())).append("</font></td><td></td><td>").append(clean(quote.crafter())).append(quote.town().isEmpty() ? "" : (" (" + clean(shortTown(quote.town())) + ")")).append("</td><td><button value=\"Order\" action=\"bypass ").append(COMMAND).append(" order ").append(quote.productId()).append('_').append(quote.crafterId()).append(" $amount | ").append(view.with(2, view.town(), view.grade(), view.sort(), page).args()).append("\" width=60 height=21 back=\"sek.cbui94\" fore=\"sek.cbui92\"></td></tr>");
		}
		html.append("</table>");
		if (rows.isEmpty())
		{
			html.append("<br><table width=610><tr><td align=center>No crafter can make anything that matches right now: they need the materials in town stock and the recipe.</td></tr></table>");
		}
		pager(html, view, page, pages, rows.size());
		html.append("<br><table width=610><tr><td><font color=\"808080\">Order goes to the crafter shown: it sets the materials aside and puts you first in its queue, the same as whispering it 'craft' and the item name (or 'craft 50 Steel' for a number of materials or shots). Any gear crafter takes jobs that way. Gear is made one piece at a time; materials and shots in whole crafts, the price shown is for one craft. It whispers you when it is ready; pay when you trade with it. One job at a time, one request an hour. Whisper a crafter 'open shop' to have it open a craft shop in your town for 30 minutes.</font></td></tr></table>");
	}

	/** The player's own buy orders (FPC-598): a form to post one, the open ones with Cancel, and what waits to be collected. */
	private static void ordersPage(StringBuilder html, Host host, long playerId)
	{
		craftJobRows(html, host.craftJob(playerId));
		if (!host.playerOrdersOn())
		{
			html.append("<br><table width=610><tr><td>Players' buy orders are not open on this server.</td></tr></table>");
			return;
		}
		final String here = host.townOf(playerId);
		html.append("<br><table width=610><tr><td>Post a buy order").append((here == null) ? " (stand in a town: the goods are brought there)" : (" in <font color=\"LEVEL\">" + here + "</font>")).append(". The adena for all of it is held at once; hunters sell into it on their town visits when it pays at least what the trader pays them.</td></tr></table>");
		html.append("<table width=610><tr><td width=50>Item:</td><td width=200><edit var=\"item\" width=190 height=13></td><td width=45>Count:</td><td width=70><edit var=\"cnt\" width=60 height=13></td><td width=40>Price:</td><td width=90><edit var=\"price\" width=80 height=13></td><td width=115><button value=\"Post order\" action=\"bypass ").append(COMMAND).append(" post $cnt $price $item\" width=100 height=21 back=\"sek.cbui94\" fore=\"sek.cbui92\"></td></tr></table>");
		html.append("<table width=610><tr><td><font color=\"808080\">Item: the exact name as the game shows it, or its item id. Not for what an NPC shop sells. At most ").append(host.playerOrderMax()).append(" open orders.</font></td></tr></table><img src=\"L2UI.SquareGray\" width=610 height=1>");
		final List<BuyOrders.Order> orders = host.playerOrders(playerId);
		html.append("<table width=610><tr><td width=36></td><td width=200>Your orders</td><td width=80 align=right>Still wanted</td><td width=80 align=right>Price each</td><td width=10></td><td width=80>Town</td><td width=60>Hours left</td><td width=64></td></tr>");
		final long now = LivingClock.now();
		for (BuyOrders.Order order : orders)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(order.itemId());
			html.append("<tr><td>").append(icon(item)).append("</td><td>").append(name(item, 0)).append("</td><td align=right>").append(String.format(Locale.ROOT, "%,d", order.count())).append("</td><td align=right><font color=\"LEVEL\">").append(String.format(Locale.ROOT, "%,d", order.price())).append("</font></td><td></td><td>").append(clean(order.town())).append("</td><td>").append(Math.max(0L, (order.expires() - now + 3_599_999L) / 3_600_000L)).append("</td>");
			html.append("<td><button value=\"Cancel\" action=\"bypass ").append(COMMAND).append(" cancel ").append(order.id()).append("\" width=60 height=21 back=\"sek.cbui94\" fore=\"sek.cbui92\"></td></tr>");
		}
		html.append("</table>");
		if (orders.isEmpty())
		{
			html.append("<table width=610><tr><td align=center>You have no open orders.</td></tr></table>");
		}
		final Map<String, Map<Integer, Long>> waiting = host.waiting(playerId);
		html.append("<img src=\"L2UI.SquareGray\" width=610 height=1><table width=610><tr><td width=36></td><td width=290>Brought for you</td><td width=90 align=right>Count</td><td width=10></td><td width=110>Town</td><td width=74></td></tr>");
		for (Map.Entry<String, Map<Integer, Long>> town : waiting.entrySet())
		{
			for (Map.Entry<Integer, Long> entry : town.getValue().entrySet())
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(entry.getKey());
				html.append("<tr><td>").append(icon(item)).append("</td><td>").append(name(item, 0)).append("</td><td align=right>").append(String.format(Locale.ROOT, "%,d", entry.getValue())).append("</td><td></td><td>").append(clean(town.getKey())).append("</td><td>");
				if (town.getKey().equals(here))
				{
					html.append("<button value=\"Collect\" action=\"bypass ").append(COMMAND).append(" collect\" width=70 height=21 back=\"sek.cbui94\" fore=\"sek.cbui92\">");
				}
				html.append("</td></tr>");
			}
		}
		html.append("</table>");
		if (waiting.isEmpty())
		{
			html.append("<table width=610><tr><td align=center>Nothing waits for you yet.</td></tr></table>");
		}
		else
		{
			html.append("<table width=610><tr><td><font color=\"808080\">Collect in the town the goods were brought to.</font></td></tr></table>");
		}
	}

	/** The player's craft job, at the top of My orders: what, with whom, where, how far along and what it costs. */
	static void craftJobRows(StringBuilder html, CraftJob job)
	{
		html.append("<br><table width=610><tr><td width=36></td><td width=180>Your craft job</td><td width=150>Crafter</td><td width=150>State</td><td width=94 align=right>To pay</td></tr>");
		if (job != null)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(job.productId());
			html.append("<tr><td>").append(icon(item)).append("</td><td>").append(name(item, 0)).append((job.pieces() > 1) ? (" x" + job.pieces()) : "").append("</td><td>").append(clean(job.crafter())).append(job.town().isEmpty() ? "" : (" (" + clean(shortTown(job.town())) + ")")).append("</td><td>").append(clean(job.state())).append("</td><td align=right><font color=\"LEVEL\">").append((job.due() > 0L) ? String.format(Locale.ROOT, "%,d", job.due()) : "-").append("</font></td></tr>");
		}
		html.append("</table>");
		html.append("<table width=610><tr><td").append((job == null) ? " align=center>You have no craft job. Order one on the Craft tab, or whisper a gear crafter 'craft' and the item name." : "><font color=\"808080\">Whisper the crafter 'status' for news, 'cancel' to drop it before it starts, 'trade' in its town when it is ready.</font>").append("</td></tr></table><img src=\"L2UI.SquareGray\" width=610 height=1>");
	}

	private static void pager(StringBuilder html, View view, int page, int pages, int rows)
	{
		html.append("<table width=610><tr><td width=170>").append(rows).append(" line(s)</td><td width=100 align=right>");
		if (page > 0)
		{
			html.append(link(view.with(view.tab(), view.town(), view.grade(), view.sort(), page - 1), "Previous", false));
		}
		html.append("</td><td width=100 align=center>Page ").append(page + 1).append(" of ").append(pages).append("</td><td width=100>");
		if (page < (pages - 1))
		{
			html.append(link(view.with(view.tab(), view.town(), view.grade(), view.sort(), page + 1), "Next", false));
		}
		html.append("</td><td width=140></td></tr></table>");
	}

	private static Comparator<LivingPopulationStalls.Line> order(int sort)
	{
		final Comparator<LivingPopulationStalls.Line> byName = Comparator.comparing(line -> itemName(line.itemId()));
		return switch (sort)
		{
			case 1 -> Comparator.comparingLong(LivingPopulationStalls.Line::price).reversed().thenComparing(byName);
			case 2 -> byName.thenComparingLong(LivingPopulationStalls.Line::price);
			default -> Comparator.comparingLong(LivingPopulationStalls.Line::price).thenComparing(byName);
		};
	}

	private static String itemName(int itemId)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return (item == null) ? "" : item.getName();
	}

	/** @return the item's icon, as the client draws it (the drop search does the same) */
	static String icon(ItemTemplate item)
	{
		final String icon = ((item == null) || (item.getIcon() == null)) ? "icon.etc_question_mark_i00" : item.getIcon();
		return "<img src=\"" + icon + "\" width=32 height=32>";
	}

	private static String name(ItemTemplate item, int enchant)
	{
		if (item == null)
		{
			return "?";
		}
		final int grade = Math.min(5, item.getCrystalType().ordinal());
		return ((enchant > 0) ? ("+" + enchant + " ") : "") + clean(item.getName()) + ((grade > 0) ? (" <font color=\"808080\">" + GRADES[grade] + "</font>") : "");
	}
}
