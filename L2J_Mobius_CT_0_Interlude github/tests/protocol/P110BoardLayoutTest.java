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
		if (result.contains("width=20>") || result.contains("width=500") || result.contains("\"l2ui.bbs_lineage2\"") || !result.contains("L2UI.ActionWnd.bbs_lineage2") || !result.contains("align=center") || !result.contains("bypass _bbsprobe;next")) throw new AssertionError("Classic board layout/assets were not adapted");
		final String module = "<html><table width=750><a action=\"bypass _bbsworkorders\">Orders</a></table></html>";
		if (!render.invoke(null, classic, module).equals(module)) throw new AssertionError("Unrelated module HTML changed");
		System.out.println("PASS Classic board width, centering, logo, bypass preservation and unchanged Interlude/module HTML");
	}
}
