package org.l2jmobius.gameserver.model.buylist;

/** Reads the optional bots attribute of a buylist xml: absent means bots may use the list. */
public final class BuyListBots
{
	private BuyListBots()
	{
	}
	
	/**
	 * @param value the bots attribute text, or null when the list has none
	 * @return false only for an explicit xs:boolean false ("false" or "0"); true otherwise
	 */
	public static boolean fromAttribute(String value)
	{
		if (value == null)
		{
			return true;
		}
		final String text = value.trim();
		return !"false".equals(text) && !"0".equals(text);
	}
}
