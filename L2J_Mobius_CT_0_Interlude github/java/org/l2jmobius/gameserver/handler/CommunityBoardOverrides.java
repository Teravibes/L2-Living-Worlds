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
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What modules changed on the Community Board, and the pure rules that apply it. Inert until a module registers
 * something: with nothing registered every method returns its neutral answer (nothing replaced, nothing refused, the
 * command unchanged).
 * <ul>
 * <li>A replaced stock page ({@link StockBoard}) loses its navigation button and its stock commands are refused.</li>
 * <li>A module home replaces the stock home, but only while the owner left {@code BBSDefault} at the stock home.</li>
 * </ul>
 * Composition for the home: first result. Modules register in priority order (higher first, then ascending id), so the
 * first {@link #setHome} wins. The stock {@code CommunityBoardConfig} flags are never written.
 */
public final class CommunityBoardOverrides
{
	/** The stock home command, also the stock value of {@code BBSDefault}. */
	public static final String STOCK_HOME = "_bbshome";
	
	private static final Set<StockBoard> REPLACED = ConcurrentHashMap.newKeySet();
	private static volatile String _home;
	
	private CommunityBoardOverrides()
	{
	}
	
	/**
	 * @param page the stock page a module replaces
	 */
	public static void replace(StockBoard page)
	{
		REPLACED.add(page);
	}
	
	/**
	 * @param command a module's home command; ignored when an earlier module already set one
	 * @throws IllegalArgumentException if the command is empty or is a stock home command (that would loop)
	 */
	public static synchronized String setHome(String command)
	{
		if ((command == null) || command.isBlank() || isStockHome(command))
		{
			throw new IllegalArgumentException("A board home must be a command of its own, not the stock home: " + command);
		}
		if (_home == null)
		{
			_home = command.trim();
		}
		return _home;
	}
	
	/**
	 * @param folder the folder of a {@code _bbstop;<folder>/...} page
	 * @return true when a module replaced that stock page
	 */
	public static boolean isReplaced(String folder)
	{
		if ((folder == null) || REPLACED.isEmpty())
		{
			return false;
		}
		for (StockBoard page : REPLACED)
		{
			if (page.getFolder().equalsIgnoreCase(folder))
			{
				return true;
			}
		}
		return false;
	}
	
	/**
	 * @param command a board command
	 * @return true when it belongs to a replaced stock page and must not reach the stock handler
	 */
	public static boolean refuses(String command)
	{
		if ((command == null) || REPLACED.isEmpty())
		{
			return false;
		}
		final String lower = command.toLowerCase(Locale.ROOT);
		for (StockBoard page : REPLACED)
		{
			if (lower.startsWith("_bbstop;" + page.getFolder() + "/"))
			{
				return true;
			}
			for (String stock : page.getCommands())
			{
				if (lower.startsWith(stock))
				{
					return true;
				}
			}
		}
		return false;
	}
	
	/**
	 * @param bbsDefault the owner's {@code BBSDefault}
	 * @return the command that opens the board home: the module home while the owner's setting is the stock home,
	 *         otherwise the owner's setting unchanged
	 */
	public static String homeCommand(String bbsDefault)
	{
		final String home = _home;
		return ((home != null) && STOCK_HOME.equals(bbsDefault)) ? home : bbsDefault;
	}
	
	/**
	 * @param command a board command about to be handled
	 * @param bbsDefault the owner's {@code BBSDefault}
	 * @return the module home when the command is a stock home command and a module home applies, else the command
	 */
	public static String reroute(String command, String bbsDefault)
	{
		final String home = homeCommand(bbsDefault);
		return (isStockHome(command) && !home.equals(bbsDefault)) ? home : command;
	}
	
	/**
	 * The Classic client's board tabs this server has no page of its own for (FPC-770): its top row sends {@code _bbsboss},
	 * {@code _bbssearchtool}, {@code _bbsrank}, {@code _bbsevent} and {@code _bbsvoucher}, which no handler knew, so the click did
	 * nothing. The boss tab opens the raid boss page, the search tab the drop search, the others the board home.
	 * @param command the bypass as the client sent it
	 * @return the command to run instead, or the command itself when it is not such a tab
	 */
	public static String classicTab(String command)
	{
		if (command == null)
		{
			return null;
		}
		final String tab = command.toLowerCase();
		if (tab.equals("_bbsboss") || tab.startsWith("_bbsboss;"))
		{
			return "_bbsraid";
		}
		if (tab.equals("_bbssearchtool") || tab.startsWith("_bbssearchtool;"))
		{
			return "_bbstop;dropsearch/main.html";
		}
		for (String other : CLASSIC_HOME_TABS)
		{
			if (tab.equals(other) || tab.startsWith(other + ";"))
			{
				return STOCK_HOME;
			}
		}
		return command;
	}
	
	/** Classic board tabs that open the board home (see {@link #classicTab}). */
	private static final String[] CLASSIC_HOME_TABS =
	{
		"_bbsrank",
		"_bbsevent",
		"_bbsvoucher"
	};
	
	private static boolean isStockHome(String command)
	{
		return STOCK_HOME.equals(command) || "_bbstop".equals(command) || "_bbstop;home.html".equals(command);
	}
	
	/** Forgets everything registered. For tests only. */
	public static synchronized void clear()
	{
		REPLACED.clear();
		_home = null;
	}
}
