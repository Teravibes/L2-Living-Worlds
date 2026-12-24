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
package org.l2jmobius.gameserver.communitybbs;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;

/**
 * The shared look of the project's Community Board pages (FPC-798: My Clan, Market, Work Orders, Custom Bots, Raid Bosses), the
 * Living Services kit the Item Codex uses: a gold title with a status line and an underline, flat brown page tabs, sub-tab buttons for
 * a choice, coloured buttons for an action (green adds, red removes, blue looks, brown for the rest), section bars with a count, list
 * columns with gold names, a centred pager and dim help lines at the foot.
 * <p>A page is built for the Classic client, {@link #WIDTH} wide, with its L2UI_NewTex art. The Interlude client has none of that art:
 * {@link CommunityBoardHandler#separateAndSend} hands every page through {@link #forPlayer}, which gives that client the board's
 * sek.cbui buttons (21 high; the picked tab or choice drawn pressed), a grey line for the underline and the widths scaled to
 * {@link #INTERLUDE_WIDTH}. One text line per cell: the client does not wrap a cell for us and draws a wrap over the next row.
 * Plain static methods on purpose: datapack and module scripts compile at Java 8.
 */
public final class BoardKit
{
	/** The Classic page width (the board is 776 wide; 750 leaves the scrollbar), and the Interlude one. */
	public static final int WIDTH = 750;
	public static final int INTERLUDE_WIDTH = 610;

	public static final String GOLD = "E8C468";
	public static final String STATUS = "B09C68";
	public static final String HEAD = "B09A6E";
	public static final String DIM = "8F887A";
	public static final String GREEN = "77CC77";
	public static final String RED = "CC6666";

	/** A list row with buttons (they draw at the top of their cell, text in the middle of its own), and one with a 32 px icon. */
	public static final int ROW_H = 28;
	public static final int ICON_ROW_H = 36;
	public static final int GAP_S = 8;
	public static final int GAP_M = 12;
	/** The longest help line (the client wraps near 560 px). */
	public static final int LINE = 88;

	public static final String SQUARE = "L2UI.SquareGray";
	public static final String UNDERLINE = "L2UI_NewTex.Divider.SideTab_Divider";
	private static final String TAB_ON = "L2UI_NewTex.WindowTab.FlatBrown_Tab_One_Selected";
	private static final String TAB_OFF = "L2UI_NewTex.WindowTab.FlatBrown_Tab_One_Unselected";
	private static final String SUB_ON = "L2UI_NewTex.Button.SubTabButton_Selected";
	private static final String SUB_OFF = "L2UI_NewTex.Button.SubTabButton";
	public static final int TAB_W = 120;
	/** A page with a side column ({@link #side}): the column, and what is left for the content beside its line. */
	public static final int SIDE_W = 150;
	public static final int CONTENT_W = WIDTH - SIDE_W - 25;
	/** 30 px pieces of the upright line beside the side column (80 characters of page each). */
	private static final int SIDE_LINES = 8;
	private static final int TAB_H = 26;
	private static final int SUB_H = 22;
	private static final int BTN_H = 25;

	private static final Pattern PICKED = Pattern.compile(" height=\\d+ back=\"(?:" + Pattern.quote(TAB_ON) + "|" + Pattern.quote(SUB_ON) + ")\" fore=\"[^\"]*\"");
	private static final Pattern NEWTEX = Pattern.compile(" height=\\d+ back=\"L2UI_NewTex\\.[^\"]*\" fore=\"L2UI_NewTex\\.[^\"]*\"");
	private static final Pattern WIDTH_ATTR = Pattern.compile("width=(\\d+)");
	/** Marks a page built with this kit, so {@link #forPlayer} touches no other page. */
	private static final String MARK = "<!--kit-->";

	/** The action button colours: the Classic client's L2UI_NewTex.Button textures (fore _DF, back _Down). */
	public enum Style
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

	private BoardKit()
	{
	}

	/** @return a new page: the html head and its kit mark; close it with {@link #end} */
	public static StringBuilder start()
	{
		return new StringBuilder(10240).append("<html><body>").append(MARK).append("<br><center>");
	}

	public static String end(StringBuilder html)
	{
		return html.append("</center></body></html>").toString();
	}

	/** The page title, the status line under it (empty for none) and the gold underline. */
	public static void title(StringBuilder html, String name, String status)
	{
		html.append("<table border=0 cellpadding=0 cellspacing=0 width=").append(WIDTH).append("><tr><td align=center height=24><font name=\"hs12\" color=\"").append(GOLD).append("\">").append(clean(name)).append("</font></td></tr>");
		if ((status != null) && !status.isEmpty())
		{
			html.append("<tr><td align=center height=18><font color=\"").append(STATUS).append("\">").append(clean(status)).append("</font></td></tr>");
		}
		html.append("<tr><td align=center height=").append(GAP_M).append("><img src=\"").append(UNDERLINE).append("\" width=360 height=2></td></tr></table>");
		gap(html, GAP_S);
	}

	/** {@link #title} with a Home button at the top left, which runs {@code home} (a bypass without "bypass "). */
	public static void title(StringBuilder html, String name, String status, String home)
	{
		html.append("<table border=0 cellpadding=0 cellspacing=0 width=").append(WIDTH).append("><tr><td width=90 height=27>").append(button("Home", home, 76, Style.BROWN)).append("</td><td width=").append(WIDTH - 180).append(" align=center><font name=\"hs12\" color=\"").append(GOLD).append("\">").append(clean(name)).append("</font></td><td width=90>&nbsp;</td></tr></table>");
		html.append("<table border=0 cellpadding=0 cellspacing=0 width=").append(WIDTH).append('>');
		if ((status != null) && !status.isEmpty())
		{
			html.append("<tr><td align=center height=18><font color=\"").append(STATUS).append("\">").append(clean(status)).append("</font></td></tr>");
		}
		html.append("<tr><td align=center height=").append(GAP_M).append("><img src=\"").append(UNDERLINE).append("\" width=360 height=2></td></tr></table>");
		gap(html, GAP_S);
	}

	/**
	 * A page with a side column: one button per item ({ label, bypass }, the picked one drawn selected) down a {@link #SIDE_W}
	 * column, under a thin line the {@code foot} cells, then an upright thin line and the content in a {@link #CONTENT_W} cell.
	 * The column and the content are each one table deep, so a table in the content is the second level.
	 */
	public static void side(StringBuilder html, String[][] items, int picked, String[] foot, CharSequence content)
	{
		html.append("<table border=0 cellpadding=0 cellspacing=0 width=").append(WIDTH).append("><tr><td width=").append(SIDE_W).append(" valign=top><table border=0 cellpadding=0 cellspacing=0 width=").append(SIDE_W).append('>');
		for (int i = 0; i < items.length; i++)
		{
			sideCell(html, (i == picked) ? textured(items[i][0], items[i][1], SIDE_W, TAB_H, TAB_ON) : button(items[i][0], items[i][1], SIDE_W, Style.BROWN));
		}
		sideCell(html, "<img src=\"" + SQUARE + "\" width=" + SIDE_W + " height=1>");
		for (String cell : foot)
		{
			sideCell(html, cell);
		}
		html.append("<tr><td height=").append(GAP_S).append("></td></tr></table></td><td width=12>&nbsp;</td><td width=1 valign=top><table border=0 cellpadding=0 cellspacing=0 width=1>");
		for (int i = 0; i < SIDE_LINES; i++)
		{
			html.append("<tr><td width=1 height=30><img src=\"").append(SQUARE).append("\" width=1 height=30></td></tr>");
		}
		html.append("<tr><td height=").append(GAP_S).append("></td></tr></table></td><td width=12>&nbsp;</td><td width=").append(CONTENT_W).append(" valign=top>").append(content).append("</td></tr><tr><td colspan=5 height=20></td></tr></table>");
	}

	private static void sideCell(StringBuilder html, String cell)
	{
		html.append("<tr><td width=").append(SIDE_W).append(" height=32>").append(cell).append("</td></tr>");
	}

	/**
	 * A table {@code width} wide of ready-made cells. Every row after the first is {@code rowHeight} high (0: as high as its
	 * content), and an empty row ends it because the client measures a table one row short.
	 */
	public static void table(StringBuilder html, int width, int[] widths, List<String[]> rows, int rowHeight)
	{
		html.append("<table border=0 cellpadding=3 cellspacing=0 width=").append(width).append('>');
		for (int r = 0; r < rows.size(); r++)
		{
			final String[] cells = rows.get(r);
			html.append("<tr>");
			for (int i = 0; i < cells.length; i++)
			{
				html.append("<td width=").append(widths[i]);
				if ((i == 0) && (r > 0) && (rowHeight > 0))
				{
					html.append(" height=").append(rowHeight);
				}
				html.append('>').append(cells[i]).append("</td>");
			}
			html.append("</tr>");
		}
		html.append("<tr><td colspan=").append(widths.length).append(" height=").append(GAP_M).append("></td></tr></table>");
	}

	/** A centred row of page tabs: each item = { label, bypass }. */
	public static void tabs(StringBuilder html, String[][] items, int picked)
	{
		tabs(html, items, picked, TAB_W);
	}

	/** {@link #tabs} with narrower tabs, for a row inside a {@link #side} page. */
	public static void tabs(StringBuilder html, String[][] items, int picked, int width)
	{
		html.append("<table border=0 cellspacing=4 cellpadding=0><tr>");
		for (int i = 0; i < items.length; i++)
		{
			html.append("<td>").append(textured(items[i][0], items[i][1], width, TAB_H, (i == picked) ? TAB_ON : TAB_OFF)).append("</td>");
		}
		html.append("</tr></table>");
		gap(html, GAP_M);
	}

	/** A labelled row of choices (sub-tab buttons, the picked one selected): each item = { label, bypass }; no row end, close with {@link #picksEnd}. */
	public static void picks(StringBuilder html, String label, String[][] items, int picked, int width)
	{
		html.append("<table border=0 cellspacing=3 cellpadding=0><tr>");
		picksMore(html, label, items, picked, width);
	}

	/** More choices on the same row, after a small gap. */
	public static void picksMore(StringBuilder html, String label, String[][] items, int picked, int width)
	{
		if ((label != null) && !label.isEmpty())
		{
			html.append("<td width=14></td><td align=right><font color=\"").append(HEAD).append("\">").append(label).append("</font></td><td width=4></td>");
		}
		for (int i = 0; i < items.length; i++)
		{
			html.append("<td>").append(pick(items[i][0], items[i][1], width, i == picked)).append("</td>");
		}
	}

	public static void picksEnd(StringBuilder html)
	{
		html.append("</tr></table>");
		gap(html, GAP_M);
	}

	/** A section bar: gold title on the left, a dim note on the right, a thin line under them. */
	public static void section(StringBuilder html, String title, String right)
	{
		html.append("<table border=0 cellpadding=2 cellspacing=0 width=").append(WIDTH).append("><tr><td width=").append(WIDTH / 2).append(" height=20><font color=\"").append(GOLD).append("\">").append(clean(title)).append("</font></td><td width=").append(WIDTH / 2).append(" align=right>").append(dim(right)).append("</td></tr></table>");
		rule(html);
		gap(html, GAP_S);
	}

	/**
	 * Opens a list table with its column names (close it with {@link #tableEnd}); the widths add up to {@link #WIDTH}. A name that
	 * starts with "&gt;" is right aligned.
	 */
	public static void head(StringBuilder html, int[] widths, String... names)
	{
		html.append("<table border=0 cellpadding=2 cellspacing=0 width=").append(WIDTH).append("><tr>");
		for (int i = 0; i < names.length; i++)
		{
			final boolean right = names[i].startsWith(">");
			final String name = right ? names[i].substring(1) : names[i];
			html.append("<td width=").append(widths[i]).append(right ? " align=right" : "").append(" height=18><font color=\"").append(HEAD).append("\">").append(name.isEmpty() ? "&nbsp;" : name).append("</font></td>");
		}
		html.append("</tr>");
	}

	public static void tableEnd(StringBuilder html)
	{
		html.append("</table>");
	}

	/** Previous, the page number and Next, centred; nothing with one page. Bypasses without "bypass ". */
	public static void pager(StringBuilder html, String previous, int page, int pages, String next)
	{
		if (pages <= 1)
		{
			return;
		}
		gap(html, GAP_S);
		html.append("<table border=0 cellspacing=4 cellpadding=0><tr><td width=100>").append(((page > 0) && (previous != null)) ? button("Previous", previous, 90, Style.BROWN) : "&nbsp;").append("</td>");
		html.append("<td width=110 align=center>").append(dim("Page " + (page + 1) + " of " + pages)).append("</td><td width=100>").append(((page < (pages - 1)) && (next != null)) ? button("Next", next, 90, Style.BROWN) : "&nbsp;").append("</td></tr></table>");
	}

	/** The dim help lines at the foot, under a thin line, each line its own row. */
	public static void hint(StringBuilder html, String text)
	{
		gap(html, GAP_M);
		rule(html);
		gap(html, GAP_S);
		html.append("<table border=0 cellpadding=0 cellspacing=0 width=").append(WIDTH - 40).append('>');
		for (String line : lines(text, LINE))
		{
			html.append("<tr><td height=16>").append(dim(line)).append("</td></tr>");
		}
		html.append("</table>");
	}

	/** Text that may be long, one row per line, in a colour ("left" or "center"). */
	public static void text(StringBuilder html, String align, String colour, String text)
	{
		html.append("<table border=0 cellpadding=0 cellspacing=0 width=").append(WIDTH).append('>');
		for (String line : lines(text, LINE))
		{
			html.append("<tr><td align=").append(align).append(" height=18><font color=\"").append(colour).append("\">").append(clean(line)).append("</font></td></tr>");
		}
		html.append("</table>");
	}

	/** A spacer (the client ignores one under 8 px). */
	public static void gap(StringBuilder html, int height)
	{
		html.append("<table><tr><td height=").append(height).append("></td></tr></table>");
	}

	/** The thin grey line between blocks. */
	public static void rule(StringBuilder html)
	{
		html.append("<img src=\"").append(SQUARE).append("\" width=").append(WIDTH).append(" height=1>");
	}

	/** @return dim text (no quotes on the colour: six hex digits, and pages run near the size limit) */
	public static String dim(String text)
	{
		return "<font color=" + DIM + ">" + clean(text) + "</font>";
	}

	/** @return text in a colour */
	public static String font(String colour, String text)
	{
		return "<font color=" + colour + ">" + text + "</font>";
	}

	/** @return an action button in a colour; the bypass without "bypass " */
	public static String button(String label, String bypass, int width, Style style)
	{
		return "<button value=\"" + label + "\" action=\"bypass " + bypass + "\" width=" + width + " height=" + BTN_H + " back=\"" + style.back + "\" fore=\"" + style.fore + "\">";
	}

	/** @return one choice of a group, the picked one drawn selected */
	public static String pick(String label, String bypass, int width, boolean picked)
	{
		final String texture = picked ? SUB_ON : SUB_OFF;
		return "<button value=\"" + label + "\" action=\"bypass " + bypass + "\" width=" + width + " height=" + SUB_H + " back=\"" + texture + "\" fore=\"" + texture + "\">";
	}

	/** @return a page tab, the open one drawn selected */
	public static String tab(String label, String bypass, boolean open)
	{
		return textured(label, bypass, TAB_W, TAB_H, open ? TAB_ON : TAB_OFF);
	}

	/** A button whose fore and back are one texture (tabs). */
	private static String textured(String label, String bypass, int width, int height, String texture)
	{
		return "<button value=\"" + label + "\" action=\"bypass " + bypass + "\" width=" + width + " height=" + height + " back=\"" + texture + "\" fore=\"" + texture + "\">";
	}

	/** @return text safe in a page: no markup, no quotes */
	public static String clean(String text)
	{
		return (text == null) ? "" : text.replace("<", "").replace(">", "").replace("\"", "").replace("&", "and").replace("$", "");
	}

	/** @return the text cut at word boundaries into lines of at most {@code max} characters */
	public static List<String> lines(String text, int max)
	{
		final List<String> out = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : ((text == null) ? "" : text).split(" "))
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

	/** @return whether the player plays the Classic client (a bot without a client counts as one) */
	public static boolean classic(Player player)
	{
		return (player == null) || (player.getClient() == null) || (player.getClient().getProtocolProfile() == ProtocolProfile.CLASSIC_110);
	}

	/**
	 * The board send hook: a kit page as the player's client draws it; any other page as it is.
	 * @param html a page
	 * @param player who gets it
	 * @return the page to send
	 */
	public static String forPlayer(String html, Player player)
	{
		return ((html == null) || !html.contains(MARK)) ? html : forClient(html, classic(player));
	}

	/**
	 * @param html a kit page
	 * @param classic whether the player plays the Classic client
	 * @return the page as is for Classic; for Interlude with sek.cbui buttons, a grey line for the underline, widths scaled to 610
	 */
	public static String forClient(String html, boolean classic)
	{
		if (classic || (html == null))
		{
			return html;
		}
		String page = html.replace("<img src=\"" + UNDERLINE + "\" width=360 height=2>", "<img src=\"" + SQUARE + "\" width=360 height=1>").replace(MARK, "");
		page = scaleWidths(page, INTERLUDE_WIDTH);
		page = PICKED.matcher(page).replaceAll(" height=21 back=\"sek.cbui92\" fore=\"sek.cbui94\"");
		return NEWTEX.matcher(page).replaceAll(" height=21 back=\"sek.cbui94\" fore=\"sek.cbui92\"");
	}

	/** Every width=N but a 32 px icon's, scaled from the Classic page width to {@code width}. */
	public static String scaleWidths(String html, int width)
	{
		final Matcher m = WIDTH_ATTR.matcher(html);
		final StringBuffer out = new StringBuffer(html.length());
		while (m.find())
		{
			final int value = Integer.parseInt(m.group(1));
			final int tag = html.lastIndexOf('<', m.start());
			final boolean icon = (value <= 32) && (tag >= 0) && html.startsWith("<img", tag);
			m.appendReplacement(out, "width=" + (icon ? value : Math.max(1, Math.round((value * (float) width) / WIDTH))));
		}
		return m.appendTail(out).toString();
	}
}
