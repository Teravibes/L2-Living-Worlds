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

import org.l2jmobius.gameserver.communitybbs.BoardKit;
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

		/** @return what bots make of the player's own store (FPC-885), or null when it keeps none they trade at */
		default StoreVisits.StoreInfo storeInfo(long playerId)
		{
			return null;
		}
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

	static final int ROWS = 8; // icon rows in the Classic look (FPC-798): the page stays under the board's size limit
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
		final StringBuilder html = BoardKit.start();
		BoardKit.title(html, "Market", "What the stalls and stores sell and buy, and what the crafters make");
		final String[][] tabs = new String[TABS.length][];
		for (int i = 0; i < TABS.length; i++)
		{
			tabs[i] = new String[] { TABS[i], view.with(i, view.town(), view.grade(), view.sort(), 0).command() };
		}
		BoardKit.tabs(html, tabs, view.tab());
		if (notice != null)
		{
			BoardKit.text(html, "center", BoardKit.GOLD, notice);
			BoardKit.gap(html, BoardKit.GAP_S);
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
				BoardKit.text(html, "center", BoardKit.DIM, "The bots' stalls are not open on this server: only the players' own stores are listed.");
			}
			stallPage(html, host, view, towns);
		}
		return BoardKit.end(html);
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
		html.append("<table border=0 cellpadding=2 cellspacing=0><tr>");
		final StringBuilder command = new StringBuilder(COMMAND).append(" filter ").append(tab).append(" | ");
		if (townLabels != null)
		{
			final List<String> list = new ArrayList<>();
			list.add(ALL_TOWNS);
			list.addAll(townLabels);
			html.append("<td width=40 align=right>").append(BoardKit.font(BoardKit.HEAD, "Town")).append("</td><td width=135>").append(combo("town", 130, list, currentTown)).append("</td>");
			command.append("$town");
		}
		command.append(" | ");
		final List<String> grades = new ArrayList<>();
		grades.add(ALL_GRADES);
		for (int grade = firstGrade; grade < GRADES.length; grade++)
		{
			grades.add(GRADES[grade]);
		}
		html.append("<td width=46 align=right>").append(BoardKit.font(BoardKit.HEAD, "Grade")).append("</td><td width=100>").append(combo("grade", 95, grades, (view.grade() < 0) ? ALL_GRADES : GRADES[view.grade()])).append("</td>");
		html.append("<td width=36 align=right>").append(BoardKit.font(BoardKit.HEAD, "Sort")).append("</td><td width=100>").append(combo("sort", 95, List.of(SORTS), SORTS[view.sort()])).append("</td>");
		command.append("$grade | $sort | $q");
		html.append("<td width=150><edit var=\"q\" width=140 height=15></td><td width=100>").append(BoardKit.button("Search", command.toString(), 90, BoardKit.Style.BROWN)).append("</td>");
		html.append("</tr></table>");
		if (!view.query().isEmpty())
		{
			html.append("<table border=0 cellpadding=2 cellspacing=0><tr><td width=300 height=").append(BoardKit.ROW_H).append(">Showing names with ").append(BoardKit.font(BoardKit.GOLD, view.query())).append("</td><td width=110>").append(BoardKit.button("Clear search", new View(tab, view.town(), view.grade(), view.sort(), 0, "").command(), 100, BoardKit.Style.BROWN)).append("</td></tr></table>");
		}
		BoardKit.gap(html, BoardKit.GAP_S);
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

	/** @return the board's Interlude pager button (the Classic raid pager copies it, P110BoardHtml); the Market itself draws with {@link BoardKit} */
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
		BoardKit.section(html, buying ? "Wanted by stalls and stores" : "For sale in stalls and stores", rows.size() + ((rows.size() == 1) ? " line, " : " lines, ") + SORTS[view.sort()].toLowerCase(Locale.ROOT) + ((view.sort() == 2) ? "" : " first"));
		if (rows.isEmpty())
		{
			BoardKit.text(html, "center", BoardKit.DIM, "Nothing " + (buying ? "is wanted" : "is for sale") + " that matches. Stalls change as the bots hunt, sell and order.");
		}
		else
		{
			BoardKit.head(html, new int[] { 40, 230, 70, 100, 10, 120, 110, 70 }, "", "Item", ">Count", buying ? ">Pays each" : ">Price each", "", buying ? "Buyer" : "Seller", "Town", "");
			for (LivingPopulationStalls.Line line : rows.subList(page * ROWS, Math.min(rows.size(), (page + 1) * ROWS)))
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(line.itemId());
				html.append("<tr><td height=").append(BoardKit.ICON_ROW_H).append('>').append(icon(item)).append("</td><td>").append(name(item, line.enchant())).append("</td><td align=right>").append(String.format(Locale.ROOT, "%,d", line.count())).append("</td><td align=right>").append(BoardKit.font(BoardKit.GOLD, String.format(Locale.ROOT, "%,d", line.price()))).append("</td><td></td><td>").append(clean(line.seller())).append("</td><td>").append(clean(shortTown(line.town()))).append("</td>");
				html.append("<td>").append(BoardKit.button("Find", COMMAND + " show " + line.objectId() + " " + view.with(view.tab(), view.town(), view.grade(), view.sort(), page).args(), 64, BoardKit.Style.BLUE)).append("</td></tr>");
			}
			BoardKit.tableEnd(html);
		}
		pager(html, view, page, pages);
		BoardKit.hint(html, (buying ? "Walk to the store and sell into it. A bot pays from the adena it set aside for its order." : "Walk to the store and buy. A bot with an [Offline] stall is out hunting, and the stall keeps selling for it.") + " Find marks the stall on your radar.");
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
		html.append("<table border=0 cellpadding=2 cellspacing=0><tr><td width=360 height=").append(BoardKit.ROW_H).append(" align=right>").append(BoardKit.dim("Materials and shots: how many you want (blank for one craft)")).append("</td><td width=90><edit var=\"amount\" width=80 height=15></td></tr></table>");
		BoardKit.section(html, "Crafters can make now", rows.size() + ((rows.size() == 1) ? " piece" : " pieces"));
		if (rows.isEmpty())
		{
			BoardKit.text(html, "center", BoardKit.DIM, "No crafter can make anything that matches right now: they need the materials in town stock and the recipe.");
		}
		else
		{
			BoardKit.head(html, new int[] { 40, 290, 110, 15, 200, 95 }, "", "Item", ">About", "", "Crafter", "");
			for (Quote quote : rows.subList(page * ROWS, Math.min(rows.size(), (page + 1) * ROWS)))
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(quote.productId());
				html.append("<tr><td height=").append(BoardKit.ICON_ROW_H).append('>').append(icon(item)).append("</td><td>").append(name(item, 0)).append((quote.pieces() > 1) ? (" x" + quote.pieces()) : "").append("</td><td align=right>").append(BoardKit.font(BoardKit.GOLD, String.format(Locale.ROOT, "%,d", quote.price()))).append("</td><td></td><td>").append(clean(quote.crafter())).append(quote.town().isEmpty() ? "" : (" " + BoardKit.dim(shortTown(quote.town())))).append("</td>");
				html.append("<td>").append(BoardKit.button("Order", COMMAND + " order " + quote.productId() + "_" + quote.crafterId() + " $amount | " + view.with(2, view.town(), view.grade(), view.sort(), page).args(), 86, BoardKit.Style.GREEN)).append("</td></tr>");
			}
			BoardKit.tableEnd(html);
		}
		pager(html, view, page, pages);
		BoardKit.hint(html, "Order goes to the crafter shown: it sets the materials aside and puts you first in its queue, the same as whispering it 'craft' and the item name (or 'craft 50 Steel' for a number of materials or shots). Gear is made one piece at a time; materials and shots in whole crafts, and the price shown is for one craft. It whispers you when it is ready; pay when you trade with it. One job at a time, one request an hour. Whisper a crafter 'open shop' to have it open a craft shop in your town for 30 minutes.");
	}

	/** The player's own buy orders (FPC-598): a form to post one, the open ones with Cancel, and what waits to be collected. */
	private static void ordersPage(StringBuilder html, Host host, long playerId)
	{
		storeRows(html, host.storeInfo(playerId));
		craftJobRows(html, host.craftJob(playerId));
		if (!host.playerOrdersOn())
		{
			BoardKit.text(html, "center", BoardKit.DIM, "Players' buy orders are not open on this server.");
			return;
		}
		final String here = host.townOf(playerId);
		BoardKit.section(html, "Post a buy order", (here == null) ? "stand in a town: the goods are brought there" : ("goods are brought to " + here));
		html.append("<table border=0 cellpadding=2 cellspacing=0><tr><td width=50 height=").append(BoardKit.ROW_H).append(">").append(BoardKit.font(BoardKit.HEAD, "Item")).append("</td><td width=230><edit var=\"item\" width=220 height=15></td><td width=50>").append(BoardKit.font(BoardKit.HEAD, "Count")).append("</td><td width=90><edit var=\"cnt\" width=80 height=15></td><td width=50>").append(BoardKit.font(BoardKit.HEAD, "Price")).append("</td><td width=110><edit var=\"price\" width=100 height=15></td><td width=130>");
		html.append(BoardKit.button("Post order", COMMAND + " post $cnt $price $item", 120, BoardKit.Style.GREEN)).append("</td></tr></table>");
		BoardKit.text(html, "left", BoardKit.DIM, "Item: the exact name as the game shows it, or its item id. Not for what an NPC shop sells. At most " + host.playerOrderMax() + " open orders. The adena for all of it is held at once; hunters sell into it on their town visits when it pays at least what the trader pays them.");
		BoardKit.gap(html, BoardKit.GAP_M);
		final List<BuyOrders.Order> orders = host.playerOrders(playerId);
		BoardKit.section(html, "Your orders", orders.size() + " of " + host.playerOrderMax());
		final long now = LivingClock.now();
		if (orders.isEmpty())
		{
			BoardKit.text(html, "center", BoardKit.DIM, "You have no open orders.");
		}
		else
		{
			BoardKit.head(html, new int[] { 40, 230, 100, 100, 10, 110, 70, 90 }, "", "Item", ">Still wanted", ">Price each", "", "Town", "Hours", "");
			for (BuyOrders.Order order : orders)
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(order.itemId());
				html.append("<tr><td height=").append(BoardKit.ICON_ROW_H).append('>').append(icon(item)).append("</td><td>").append(name(item, 0)).append("</td><td align=right>").append(String.format(Locale.ROOT, "%,d", order.count())).append("</td><td align=right>").append(BoardKit.font(BoardKit.GOLD, String.format(Locale.ROOT, "%,d", order.price()))).append("</td><td></td><td>").append(clean(order.town())).append("</td><td>").append(Math.max(0L, (order.expires() - now + 3_599_999L) / 3_600_000L)).append("</td>");
				html.append("<td>").append(BoardKit.button("Cancel", COMMAND + " cancel " + order.id(), 84, BoardKit.Style.RED)).append("</td></tr>");
			}
			BoardKit.tableEnd(html);
		}
		BoardKit.gap(html, BoardKit.GAP_M);
		final Map<String, Map<Integer, Long>> waiting = host.waiting(playerId);
		BoardKit.section(html, "Brought for you", waiting.isEmpty() ? "" : "collect in the town they were brought to");
		if (waiting.isEmpty())
		{
			BoardKit.text(html, "center", BoardKit.DIM, "Nothing waits for you yet.");
			return;
		}
		BoardKit.head(html, new int[] { 40, 330, 100, 15, 165, 100 }, "", "Item", ">Count", "", "Town", "");
		for (Map.Entry<String, Map<Integer, Long>> town : waiting.entrySet())
		{
			for (Map.Entry<Integer, Long> entry : town.getValue().entrySet())
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(entry.getKey());
				html.append("<tr><td height=").append(BoardKit.ICON_ROW_H).append('>').append(icon(item)).append("</td><td>").append(name(item, 0)).append("</td><td align=right>").append(String.format(Locale.ROOT, "%,d", entry.getValue())).append("</td><td></td><td>").append(clean(town.getKey())).append("</td><td>");
				html.append(town.getKey().equals(here) ? BoardKit.button("Collect", COMMAND + " collect", 90, BoardKit.Style.GREEN) : "&nbsp;").append("</td></tr>");
			}
		}
		BoardKit.tableEnd(html);
	}

	/** Rows of the player's store shown at most (FPC-885): the page stays under the board's size limit. */
	private static final int STORE_ROWS = 5;

	/**
	 * FPC-885: the player's own store as the bots see it, at the top of My orders: for each item what bots want (or have) and
	 * pay (or ask), whether the player's price works for them, and about how long the rest may take.
	 */
	static void storeRows(StringBuilder html, StoreVisits.StoreInfo info)
	{
		if ((info == null) || info.lines().isEmpty())
		{
			return;
		}
		final String progress = ((info.traded() > 0L) ? ("bots took " + String.format(Locale.ROOT, "%,d", info.traded()) + " so far, ") : "") + ((info.etaMs() > 0L) ? ("about " + StoreVisits.hours(info.etaMs()) + " to go at these prices") : "no bot wants anything here right now");
		BoardKit.section(html, info.botBuys() ? "Your store: bots buying" : "Your store: bots selling", progress);
		// Each figure in its own shaded box, so the price, the count and the bots' price never run together (owner 2026-12-30).
		html.append("<table border=0 cellpadding=2 cellspacing=3 width=").append(BoardKit.WIDTH).append("><tr>");
		storeHead(html, 40, "");
		storeHead(html, 200, "Item");
		storeHead(html, 110, "Your price");
		storeHead(html, 120, info.botBuys() ? "Bots want" : "Bots have");
		storeHead(html, 120, info.botBuys() ? "They pay up to" : "They take from");
		storeHead(html, 120, "Bots trade?");
		html.append("</tr>");
		int shown = 0;
		for (StoreVisits.LineInfo line : info.lines())
		{
			if (shown++ >= STORE_ROWS)
			{
				break;
			}
			final ItemTemplate item = ItemData.getInstance().getTemplate(line.itemId());
			final String units;
			final String best;
			if (line.enchant() > 0)
			{
				units = BoardKit.dim("plain only");
				best = BoardKit.dim("-");
			}
			else if ((line.units() <= 0L) || (line.best() <= 0L))
			{
				units = BoardKit.dim("none now");
				best = BoardKit.dim("-");
			}
			else
			{
				units = String.format(Locale.ROOT, "%,d", line.units());
				best = BoardKit.font(BoardKit.GOLD, String.format(Locale.ROOT, "%,d", line.best()));
			}
			final String verdict = (line.enchant() > 0) || (line.units() <= 0L) ? BoardKit.dim("-") : (line.ok() ? BoardKit.font(BoardKit.GOLD, line.botBuys() ? "Yes, bots buy" : "Yes, bots sell") : BoardKit.dim(line.botBuys() ? "No, too high" : "No, too low"));
			html.append("<tr><td height=").append(BoardKit.ICON_ROW_H).append('>').append(icon(item)).append("</td><td>").append(name(item, line.enchant())).append("</td>");
			storeBox(html, String.format(Locale.ROOT, "%,d", line.price()));
			storeBox(html, units);
			storeBox(html, best);
			storeBox(html, verdict);
			html.append("</tr>");
		}
		BoardKit.tableEnd(html);
		BoardKit.text(html, "left", BoardKit.DIM, ((info.lines().size() > STORE_ROWS) ? ("First " + STORE_ROWS + " of " + info.lines().size() + " items. ") : "") + (info.botBuys() ? "Bots buy what they need, a little over their own price when they waited long. A lower price brings them sooner." : "Bots sell loot they have, a little under the trader's price when it waited long. A higher price brings them sooner."));
		BoardKit.gap(html, BoardKit.GAP_M);
	}

	private static final String STORE_BOX = "2B2721";

	private static void storeHead(StringBuilder html, int width, String name)
	{
		html.append("<td width=").append(width).append(" align=center height=18><font color=\"").append(BoardKit.HEAD).append("\">").append(name.isEmpty() ? "&nbsp;" : name).append("</font></td>");
	}

	/** One figure of a store row, centred in a shaded box. */
	private static void storeBox(StringBuilder html, String text)
	{
		html.append("<td align=center bgcolor=").append(STORE_BOX).append('>').append(text).append("</td>");
	}

	/** The player's craft job, at the top of My orders: what, with whom, where, how far along and what it costs. */
	static void craftJobRows(StringBuilder html, CraftJob job)
	{
		BoardKit.section(html, "Your craft job", (job == null) ? "none" : "");
		if (job == null)
		{
			BoardKit.text(html, "center", BoardKit.DIM, "You have no craft job. Order one on the Craft tab, or whisper a gear crafter 'craft' and the item name.");
		}
		else
		{
			BoardKit.head(html, new int[] { 40, 250, 170, 170, 120 }, "", "Item", "Crafter", "State", ">To pay");
			final ItemTemplate item = ItemData.getInstance().getTemplate(job.productId());
			html.append("<tr><td height=").append(BoardKit.ICON_ROW_H).append('>').append(icon(item)).append("</td><td>").append(name(item, 0)).append((job.pieces() > 1) ? (" x" + job.pieces()) : "").append("</td><td>").append(clean(job.crafter())).append(job.town().isEmpty() ? "" : (" " + BoardKit.dim(shortTown(job.town())))).append("</td><td>").append(clean(job.state())).append("</td><td align=right>").append(BoardKit.font(BoardKit.GOLD, (job.due() > 0L) ? String.format(Locale.ROOT, "%,d", job.due()) : "-")).append("</td></tr>");
			BoardKit.tableEnd(html);
			BoardKit.text(html, "left", BoardKit.DIM, "Whisper the crafter 'status' for news, 'cancel' to drop it before it starts, 'trade' in its town when it is ready.");
		}
		BoardKit.gap(html, BoardKit.GAP_M);
	}

	private static void pager(StringBuilder html, View view, int page, int pages)
	{
		BoardKit.pager(html, view.with(view.tab(), view.town(), view.grade(), view.sort(), page - 1).command(), page, pages, view.with(view.tab(), view.town(), view.grade(), view.sort(), page + 1).command());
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
		return ((enchant > 0) ? ("+" + enchant + " ") : "") + clean(item.getName()) + ((grade > 0) ? (" " + BoardKit.dim(GRADES[grade])) : "");
	}
}
