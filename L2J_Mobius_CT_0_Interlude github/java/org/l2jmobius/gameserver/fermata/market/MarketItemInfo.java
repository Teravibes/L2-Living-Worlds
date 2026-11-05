package org.l2jmobius.gameserver.fermata.market;

import java.util.Locale;

/**
 * Immutable catalogue facts for one item template, resolved once when an offer is captured so a query never reads a live template. The key is the search form of the server's template name.
 */
public record MarketItemInfo(int itemId, String name, String key, int category, int grade)
{
	/** Category wire values. Zero is the "any" filter and never a template's category. */
	public static final int WEAPON = 1;
	public static final int ARMOR = 2;
	public static final int ACCESSORY = 3;
	public static final int CONSUMABLE = 4;
	public static final int MATERIAL = 5;
	public static final int RECIPE = 6;
	public static final int OTHER = 7;
	/** Grade wire values. Zero is the "any" filter; ungraded templates are NO_GRADE. */
	public static final int NO_GRADE = 1;
	public static final int S = 6;
	
	public MarketItemInfo
	{
		if ((itemId <= 0) || (name == null) || (key == null) || (category < WEAPON) || (category > OTHER) || (grade < NO_GRADE) || (grade > S))
		{
			throw new IllegalArgumentException("Invalid market item");
		}
	}
	
	public static MarketItemInfo of(int itemId, String name, int category, int grade)
	{
		return new MarketItemInfo(itemId, name, normalize(name), category, grade);
	}
	
	/**
	 * The one search form used for template names, seller names and query text: lower case in the root locale, trimmed, with every run of whitespace collapsed to one space.
	 * @param text the text
	 * @return its search form
	 */
	public static String normalize(String text)
	{
		final StringBuilder out = new StringBuilder(text.length());
		boolean space = false;
		for (int i = 0; i < text.length(); i++)
		{
			final char c = text.charAt(i);
			if (Character.isWhitespace(c))
			{
				space = out.length() > 0;
				continue;
			}
			
			if (space)
			{
				out.append(' ');
			}
			
			space = false;
			out.append(c);
		}
		
		return out.toString().toLowerCase(Locale.ROOT);
	}
}
