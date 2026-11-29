package org.l2jmobius.gameserver.network;

import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;

public final class P110BoardLayoutTest
{
	public static void main(String[] args) throws Exception
	{
		final String html = "<html><body><table width=700></table><table width=20><tr><td><button action=\"bypass _bbsprobe;next\"></td><td><table bgcolor=\"000000\" width=500><img src=\"l2ui.bbs_lineage2\" width=78 height=16></table></td></tr></table></body></html>";
		final var render = Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110BoardHtml").getMethod("render", GameClient.class, String.class);
		final var legacy = InterludeWireFixtures.client();
		if (!render.invoke(null, legacy, html).equals(html)) throw new AssertionError("Interlude HTML changed");
		final var classic = InterludeWireFixtures.client(); classic.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
		final String result = (String) render.invoke(null, classic, html);
		if (result.contains("width=20>") || result.contains("width=500") || result.toLowerCase().contains("bbs_lineage2") || !result.contains("Living Worlds") || !result.contains("align=center") || !result.contains("bypass _bbsprobe;next") || !result.contains("<td width=130 valign=top>") || !result.contains("<td width=620 valign=top>")) throw new AssertionError("Classic board logo or explicit column widths were not adapted");
		final String home = java.nio.file.Files.readString(java.nio.file.Path.of("data/html/CommunityBoard/Custom/home.html"))
			.replace("%navigation%", java.nio.file.Files.readString(java.nio.file.Path.of("data/html/CommunityBoard/Custom/navigation.html")));
		final String renderedHome = (String) render.invoke(null, classic, home);
		if (!renderedHome.contains("<td width=130 valign=top>") || !renderedHome.contains("<td width=620 valign=top>") || !renderedHome.contains("Living Worlds") || !renderedHome.contains("bypass _bbstop;buffer/main.html")) throw new AssertionError("Nested navigation changed or explicit widths missing");
		if (!render.invoke(null, classic, renderedHome).equals(renderedHome)) throw new AssertionError("Board rendering is not idempotent");
		if (!render.invoke(null, legacy, home).equals(home)) throw new AssertionError("Native Interlude home page changed");
		final String module = "<html><table width=750><a action=\"bypass _bbsworkorders\">Orders</a></table></html>";
		if (!render.invoke(null, classic, module).equals(module)) throw new AssertionError("Unrelated module HTML changed");
		final String raid = java.nio.file.Files.readString(java.nio.file.Path.of("data/html/CommunityBoard/Custom/raidboss/main.html"));
		for (String filter : java.util.List.of("all", "alive", "dead")) for (int page : new int[]{1, 2, 16})
		{
			String pages = "<td width=80 align=center>Page " + page + " / 16</td>";
			if (page > 1) pages = "<td><button action=\"bypass _bbsraid list " + filter + " " + (page - 1) + "\" back=\"l2ui_ch3.prev1_down\" fore=\"l2ui_ch3.prev1\" width=16 height=16></td>" + pages;
			if (page < 16) pages += "<td><button action=\"bypass _bbsraid list " + filter + " " + (page + 1) + "\" back=\"l2ui_ch3.next1_down\" fore=\"l2ui_ch3.next1\" width=16 height=16></td>";
			final String original = raid.replace("%navigation%", "").replace("%filters%", "").replace("%list%", "").replace("%message%", "").replace("%pages%", pages);
			final String output = (String) render.invoke(null, classic, original);
			if (output.contains("l2ui_ch3.next1") || output.contains("l2ui_ch3.prev1")) throw new AssertionError("Pagination still uses absent root textures");
			if (page > 1 && (!output.contains("L2UI_CH3.Button.prev1_down") || !output.contains("bypass _bbsraid list " + filter + " " + (page - 1)))) throw new AssertionError("Previous-page texture or filtered link lost");
			if (page < 16 && (!output.contains("L2UI_CH3.Button.next1_down") || !output.contains("bypass _bbsraid list " + filter + " " + (page + 1)))) throw new AssertionError("Next-page texture or filtered link lost");
			if (!render.invoke(null, classic, output).equals(output)) throw new AssertionError("Pagination is not idempotent");
			if (!render.invoke(null, legacy, original).equals(original)) throw new AssertionError("Interlude pagination changed");
		}
		System.out.println("PASS Classic board layout and first/middle/last filtered pagination; unchanged Interlude/module HTML");
	}
}
