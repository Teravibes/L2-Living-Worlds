import org.l2jmobius.gameserver.handler.CommunityBoardOverrides;
import org.l2jmobius.gameserver.handler.StockBoard;

/**
 * Module board hooks: a replaced stock page refuses its stock commands, and the module home composes first-wins and
 * yields to an owner who changed BBSDefault. With nothing registered every answer is the stock one.
 */
public class CommunityBoardOverridesTest
{
	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		// Nothing registered: stock behaviour.
		CommunityBoardOverrides.clear();
		check(!CommunityBoardOverrides.refuses("_bbsbuff;main"), "nothing replaced: nothing refused");
		check(!CommunityBoardOverrides.isReplaced("buffer"), "nothing replaced: no hidden button");
		check("_bbshome".equals(CommunityBoardOverrides.homeCommand("_bbshome")), "no home: BBSDefault unchanged");
		check("_bbstop;home.html".equals(CommunityBoardOverrides.reroute("_bbstop;home.html", "_bbshome")), "no home: stock home command unchanged");

		// FPC-770: the Classic client's tabs with no page of their own.
		check("_bbsraid".equals(CommunityBoardOverrides.classicTab("_bbsboss")), "Classic boss tab opens the raid boss page");
		check("_bbstop;dropsearch/main.html".equals(CommunityBoardOverrides.classicTab("_bbssearchtool")), "Classic search tab opens the drop search");
		check("_bbshome".equals(CommunityBoardOverrides.classicTab("_bbsrank")) && "_bbshome".equals(CommunityBoardOverrides.classicTab("_bbsevent")) && "_bbshome".equals(CommunityBoardOverrides.classicTab("_bbsvoucher")), "other Classic tabs open the home");
		check("_bbsraid;page;2".equals(CommunityBoardOverrides.classicTab("_bbsraid;page;2")) && "_bbsranked".equals(CommunityBoardOverrides.classicTab("_bbsranked")), "other commands unchanged");

		// Replaced pages refuse their commands and nothing else.
		CommunityBoardOverrides.replace(StockBoard.BUFFER);
		CommunityBoardOverrides.replace(StockBoard.MERCHANT);
		check(CommunityBoardOverrides.refuses("_bbsbuff;main") && CommunityBoardOverrides.refuses("_bbsheal;x"), "buffer commands refused");
		check(CommunityBoardOverrides.refuses("_bbsmultisell;1,main") && CommunityBoardOverrides.refuses("_bbsexcmultisell;1,main") && CommunityBoardOverrides.refuses("_bbssell;main"), "merchant commands refused");
		check(CommunityBoardOverrides.refuses("_bbstop;buffer/main.html") && CommunityBoardOverrides.refuses("_bbstop;Merchant/main.html"), "page folders refused, any case");
		check(!CommunityBoardOverrides.refuses("_bbsteleport;x") && !CommunityBoardOverrides.refuses("_bbstop;gatekeeper/main.html"), "other pages stay open");
		check(!CommunityBoardOverrides.refuses("_bbshome") && !CommunityBoardOverrides.refuses("_bbstop;dropsearch/main.html"), "home and other pages stay open");
		check(CommunityBoardOverrides.isReplaced("buffer") && CommunityBoardOverrides.isReplaced("MERCHANT") && !CommunityBoardOverrides.isReplaced("premium"), "button hidden only for replaced pages");

		// Home: first registration (module priority order) wins; the owner's BBSDefault wins over any module.
		CommunityBoardOverrides.setHome("_bbsfirst");
		CommunityBoardOverrides.setHome("_bbssecond");
		check("_bbsfirst".equals(CommunityBoardOverrides.homeCommand("_bbshome")), "first module home wins");
		check("_bbsfirst".equals(CommunityBoardOverrides.reroute("_bbshome", "_bbshome")), "_bbshome opens the module home");
		check("_bbsfirst".equals(CommunityBoardOverrides.reroute("_bbstop", "_bbshome")), "_bbstop opens the module home");
		check("_bbsfirst".equals(CommunityBoardOverrides.reroute("_bbstop;home.html", "_bbshome")), "the navigation Home button opens the module home");
		check("_bbstopics;read".equals(CommunityBoardOverrides.reroute("_bbstopics;read", "_bbshome")), "other commands are not rerouted");
		check("_bbsclan".equals(CommunityBoardOverrides.homeCommand("_bbsclan")), "owner changed BBSDefault: owner wins");
		check("_bbshome".equals(CommunityBoardOverrides.reroute("_bbshome", "_bbsclan")), "owner changed BBSDefault: stock home stays stock");
		boolean refused = false;
		try
		{
			CommunityBoardOverrides.setHome("_bbshome");
		}
		catch (IllegalArgumentException e)
		{
			refused = true;
		}
		check(refused, "a module cannot set the stock home as its home");
		CommunityBoardOverrides.clear();

		System.out.println("CommunityBoardOverridesTest: " + (checks - failures) + "/" + checks + " checks passed");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static void check(boolean ok, String what)
	{
		checks++;
		if (!ok)
		{
			failures++;
			System.out.println("FAIL: " + what);
		}
	}
}
