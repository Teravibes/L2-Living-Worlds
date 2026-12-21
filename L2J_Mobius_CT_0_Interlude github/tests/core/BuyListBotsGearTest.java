package org.l2jmobius.gameserver.livingpop;

import java.util.List;

import org.l2jmobius.gameserver.model.buylist.BuyListHolder;

/** The buylists GearCatalog hands to shopLists and vendorPrice: a list with bots=false is left out, one without the attribute is kept. Needs no world or database. */
public class BuyListBotsGearTest
{
	public static void main(String[] args)
	{
		final BuyListHolder plain = new BuyListHolder(1);
		final BuyListHolder off = new BuyListHolder(2);
		off.setBotsAllowed(false);
		final BuyListHolder on = new BuyListHolder(3);
		on.setBotsAllowed(true);
		final List<BuyListHolder> kept = GearCatalog.botLists(List.of(plain, off, on));
		if (!kept.equals(List.of(plain, on)) || !plain.isBotsAllowed() || off.isBotsAllowed())
		{
			System.out.println("FAIL: kept " + kept.size() + " lists, expected the two that allow bots");
			System.exit(1);
		}
		System.out.println("BuyListBotsGearTest: all checks passed");
	}
}
