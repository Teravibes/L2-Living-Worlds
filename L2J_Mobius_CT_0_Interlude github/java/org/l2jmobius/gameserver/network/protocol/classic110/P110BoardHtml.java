package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;

/** Fit the legacy custom-board skeleton to Classic without changing its bypass commands. */
public final class P110BoardHtml
{
	private P110BoardHtml() { }

	public static String render(GameClient client, String html)
	{
		if (client == null || client.getProtocolProfile() != ProtocolProfile.CLASSIC_110 || html == null) return html;
		// Modern/module pages already choose their own layout. Adapt only the legacy two-column shell.
		if (!html.matches("(?is).*<table\\s+width\\s*=\\s*[\"']?20[\"']?\\s*>.*") || !html.matches("(?is).*\\bwidth\\s*=\\s*[\"']?500[\"']?[^0-9].*")) return html;
		return html.replaceAll("(?i)<table\\s+width\\s*=\\s*[\"']?20[\"']?\\s*>", "<table width=750 align=center cellpadding=0 cellspacing=0>")
			.replaceAll("(?i)\\bwidth\\s*=\\s*[\"']?700[\"']?(?=[\\s>])", "width=750")
			.replaceAll("(?i)\\bwidth\\s*=\\s*[\"']?500[\"']?(?=[\\s>])", "width=610")
			.replaceAll("(?i)l2ui\\.bbs_lineage2", "L2UI.ActionWnd.bbs_lineage2")
			.replaceAll("(?i)bgcolor\\s*=\\s*[\"']?000000[\"']?(?=[\\s>])", "bgcolor=1b1b1b");
	}
}
