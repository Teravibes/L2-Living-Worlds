package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.ArrayList;
import java.util.regex.Pattern;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;

/** Fit the legacy custom-board skeleton to Classic without changing its bypass commands. */
public final class P110BoardHtml
{
	private P110BoardHtml() { }
	private static final Pattern SHELL = Pattern.compile("(?is)<table\\s+width\\s*=\\s*[\"']?20[\"']?\\s*>");
	private static final Pattern TAGS = Pattern.compile("(?is)<\\s*(/?)\\s*(table|td)\\b[^>]*>");
	private static final Pattern RAID_PAGER = Pattern.compile("(?is)<button\\b(?=[^>]*\\baction\\s*=\\s*\"(bypass _bbsraid list (?:all|alive|dead) [0-9]+)\")(?=[^>]*\\bfore\\s*=\\s*\"l2ui_ch3\\.(?:Button\\.)?(prev1|next1)\")[^>]*>");
	private record Replacement(int start, int end, String text) { }

	private static String columns(String html)
	{
		final var shell = SHELL.matcher(html);
		if (!shell.find()) return html;
		final var tags = TAGS.matcher(html).region(shell.start(), html.length());
		final var changes = new ArrayList<Replacement>();
		int depth = 0, cells = 0;
		while (tags.find())
		{
			final boolean closing = !tags.group(1).isEmpty();
			if (tags.group(2).equalsIgnoreCase("table"))
			{
				if (closing) { if (--depth == 0) break; }
				else if (++depth == 1) changes.add(new Replacement(tags.start(), tags.end(), "<table width=750 align=center cellpadding=0 cellspacing=0>"));
			}
			else if (!closing && depth == 1)
			{
				cells++;
				changes.add(new Replacement(tags.start(), tags.end(), "<td width=" + (cells == 1 ? 130 : 620) + " valign=top>"));
			}
		}
		if (cells != 2) return html;
		final var result = new StringBuilder(html);
		for (int i = changes.size() - 1; i >= 0; i--)
		{
			final var change = changes.get(i); result.replace(change.start(), change.end(), change.text());
		}
		return result.toString();
	}

	public static String render(GameClient client, String html)
	{
		if (client == null || client.getProtocolProfile() != ProtocolProfile.CLASSIC_110 || html == null) return html;
		// Match Market's labelled pager buttons; image-only raid controls remain blank in Classic.
		html = RAID_PAGER.matcher(html).replaceAll(match -> "<button value=\"" + (match.group(2).equalsIgnoreCase("prev1") ? "Previous" : "Next") + "\" action=\"" + match.group(1) + "\" width=90 height=21 back=\"sek.cbui94\" fore=\"sek.cbui92\">");
		// Classic stores the legacy pagination textures in its Button group.
		html = html.replaceAll("(?i)(\\b(?:back|fore)\\s*=\\s*[\"']?)l2ui_ch3\\.(prev1|next1)(?=(?:_down|_over)?[\"'\\s>])", "$1L2UI_CH3.Button.$2");
		// Modern/module pages already choose their own layout. Adapt only the legacy two-column shell.
		if (!html.matches("(?is).*<table\\s+width\\s*=\\s*[\"']?20[\"']?\\s*>.*") || !html.matches("(?is).*\\bwidth\\s*=\\s*[\"']?500[\"']?[^0-9].*")) return html;
		final String layout = columns(html);
		if (layout.equals(html)) return html;
		return layout
			.replaceAll("(?i)\\bwidth\\s*=\\s*[\"']?700[\"']?(?=[\\s>])", "width=750")
			.replaceAll("(?i)\\bwidth\\s*=\\s*[\"']?500[\"']?(?=[\\s>])", "width=620")
			.replaceAll("(?is)<img\\b(?=[^>]*\\bsrc\\s*=\\s*[\"']?l2ui\\.(?:ActionWnd\\.)?bbs_lineage2(?:[\"'\\s>]))[^>]*>", "<font color=CDB67F>Living Worlds</font>")
			.replaceAll("(?i)bgcolor\\s*=\\s*[\"']?000000[\"']?(?=[\\s>])", "bgcolor=1b1b1b");
	}
}
