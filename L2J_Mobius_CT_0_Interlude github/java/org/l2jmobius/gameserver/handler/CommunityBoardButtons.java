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
package org.l2jmobius.gameserver.handler;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.config.custom.CommunityBoardConfig;
import org.l2jmobius.gameserver.config.custom.PremiumSystemConfig;

/**
 * Decides which buttons of the Community Board navigation column are shown.
 * <ul>
 * <li>A button whose feature is switched off in CommunityBoard.ini is hidden when CommunityHideDisabledButtons is on
 * (Buffer when buffs and heal are off, Merchant when multisells are off, and so on).</li>
 * <li>A button named in CommunityHiddenButtons is always hidden. This covers module tabs too.</li>
 * <li>A button for a stock page a module replaced is always hidden.</li>
 * </ul>
 * Hiding only removes the button. The feature itself is controlled by its own Enable setting.
 */
public final class CommunityBoardButtons
{
	/**
	 * A navigation button from navigation.html: the column's own size and a {@code _bbstop;} page action. Page
	 * buttons inside the boards never use this pair, so only the navigation column matches.
	 */
	private static final Pattern NAV_BUTTON = Pattern.compile("<button value=\"([^\"]*)\" action=\"bypass _bbstop;([^\"]*)\" width=114 height=30[^>]*>(?:<br>)?[ \\t]*(?:\\r?\\n)?");
	
	private CommunityBoardButtons()
	{
	}
	
	/**
	 * @param label the button text
	 * @return true when CommunityHiddenButtons names this button
	 */
	public static boolean isHiddenByName(String label)
	{
		return (label != null) && CommunityBoardConfig.COMMUNITY_HIDDEN_BUTTONS.contains(label.trim().toLowerCase(Locale.ROOT));
	}
	
	/**
	 * @param page the {@code _bbstop;} page the button opens, for example {@code buffer/main.html}
	 * @return true when a module replaced that page, or its feature is switched off and such buttons should be hidden
	 */
	public static boolean isFeatureOff(String page)
	{
		if (page == null)
		{
			return false;
		}
		final int slash = page.indexOf('/');
		if (slash < 0)
		{
			return false;
		}
		if (CommunityBoardOverrides.isReplaced(page.substring(0, slash)))
		{
			return true; // a module replaced this page: always hidden, whatever CommunityHideDisabledButtons says
		}
		if (!CommunityBoardConfig.COMMUNITY_HIDE_DISABLED_BUTTONS)
		{
			return false;
		}
		switch (page.substring(0, slash).toLowerCase(Locale.ROOT))
		{
			case "buffer":
			{
				return !CommunityBoardConfig.COMMUNITYBOARD_ENABLE_BUFFS && !CommunityBoardConfig.COMMUNITYBOARD_ENABLE_HEAL;
			}
			case "merchant":
			{
				return !CommunityBoardConfig.COMMUNITYBOARD_ENABLE_MULTISELLS;
			}
			case "gatekeeper":
			{
				return !CommunityBoardConfig.COMMUNITYBOARD_ENABLE_TELEPORTS;
			}
			case "delevel":
			{
				return !CommunityBoardConfig.COMMUNITYBOARD_ENABLE_DELEVEL;
			}
			case "premium":
			{
				return !PremiumSystemConfig.PREMIUM_SYSTEM_ENABLED || !CommunityBoardConfig.COMMUNITY_PREMIUM_SYSTEM_ENABLED;
			}
			default:
			{
				return false;
			}
		}
	}
	
	/**
	 * Removes the hidden navigation buttons from a Community Board page.
	 * @param html the page about to be sent
	 * @return the page without the hidden buttons
	 */
	public static String filter(String html)
	{
		if ((html == null) || !html.contains("width=114 height=30"))
		{
			return html;
		}
		final Matcher m = NAV_BUTTON.matcher(html);
		StringBuilder sb = null;
		int last = 0;
		while (m.find())
		{
			if (isHiddenByName(m.group(1)) || isFeatureOff(m.group(2)))
			{
				if (sb == null)
				{
					sb = new StringBuilder(html.length());
				}
				sb.append(html, last, m.start());
				last = m.end();
			}
		}
		if (sb == null)
		{
			return html;
		}
		sb.append(html, last, html.length());
		return sb.toString();
	}
}
