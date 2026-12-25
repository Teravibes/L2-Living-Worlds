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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.communitybbs.gm.GmPanel;
import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.util.HtmlUtil;

/**
 * Community Board handler.
 * @author Zoey76
 */
public class CommunityBoardHandler implements IHandler<IParseBoardHandler, String>
{
	private static final Logger LOG = Logger.getLogger(CommunityBoardHandler.class.getName());
	/** The registered handlers. */
	private final Map<String, IParseBoardHandler> _datatable = new HashMap<>();
	/** The bypasses used by the players. */
	private final Map<Integer, String> _bypasses = new ConcurrentHashMap<>();
	/** Extra navigation buttons contributed by modules, as {label, bypass} pairs. Empty unless a module adds one. */
	private final List<String[]> _extraTabs = new CopyOnWriteArrayList<>();
	/** A module tab shown only while its feature is on, by its bypass (FPC-869). */
	private final Map<String, BooleanSupplier> _tabShown = new ConcurrentHashMap<>();
	
	protected CommunityBoardHandler()
	{
		// Prevent external initialization.
	}
	
	@Override
	public void registerHandler(IParseBoardHandler handler)
	{
		for (String cmd : handler.getCommandList())
		{
			_datatable.put(cmd.toLowerCase(), handler);
		}
	}
	
	@Override
	public synchronized void removeHandler(IParseBoardHandler handler)
	{
		for (String cmd : handler.getCommandList())
		{
			_datatable.remove(cmd.toLowerCase());
		}
	}
	
	@Override
	public IParseBoardHandler getHandler(String cmd)
	{
		for (IParseBoardHandler cb : _datatable.values())
		{
			for (String command : cb.getCommandList())
			{
				if (cmd.toLowerCase().startsWith(command.toLowerCase()))
				{
					return cb;
				}
			}
		}
		
		return null;
	}
	
	@Override
	public int size()
	{
		return _datatable.size();
	}
	
	/**
	 * Finds a registered command that clashes with the given one. Commands are matched by prefix, so two commands clash
	 * when either one starts with the other, and the board would then pick between them in no fixed order.
	 * @param cmd the command to check
	 * @return the clashing registered command, or {@code null} if there is none
	 */
	public String findPrefixClash(String cmd)
	{
		final String lower = cmd.toLowerCase();
		for (String registered : _datatable.keySet())
		{
			if (lower.startsWith(registered) || registered.startsWith(lower))
			{
				return registered;
			}
		}
		return null;
	}
	
	/**
	 * Verifies if the string is a registered community board command.
	 * @param cmd the command to verify
	 * @return {@code true} if the command has been registered, {@code false} otherwise
	 */
	public boolean isCommunityBoardCommand(String cmd)
	{
		return getHandler(CommunityBoardOverrides.classicTab(cmd)) != null;
	}
	
	/**
	 * @return the command that opens the board home (Alt+B): the owner's {@code BBSDefault}, or a module's home while
	 *         that setting is the stock home
	 */
	public String getHomeCommand()
	{
		return CommunityBoardOverrides.homeCommand(GeneralConfig.BBS_DEFAULT);
	}
	
	/**
	 * Parses a community board command.
	 * @param command the command
	 * @param player the player
	 */
	public void handleParseCommand(String command, Player player)
	{
		if (player == null)
		{
			return;
		}
		
		if (!GeneralConfig.ENABLE_COMMUNITY_BOARD)
		{
			player.sendPacket(SystemMessageId.THE_COMMUNITY_SERVER_IS_CURRENTLY_OFFLINE);
			return;
		}
		
		final String tab = CommunityBoardOverrides.classicTab(command); // a Classic client tab with no page of its own (FPC-770)
		if (CommunityBoardOverrides.refuses(tab))
		{
			return; // a module replaced this stock page
		}
		
		final String routed = CommunityBoardOverrides.reroute(tab, GeneralConfig.BBS_DEFAULT);
		final IParseBoardHandler cb = getHandler(routed);
		if (cb == null)
		{
			LOG.warning(CommunityBoardHandler.class.getSimpleName() + ": Couldn't find parse handler for command " + routed + "!");
			return;
		}
		
		cb.onCommand(routed, player);
	}
	
	/**
	 * Writes a command into the client.
	 * @param player the player
	 * @param url the command URL
	 * @param arg1 the first argument
	 * @param arg2 the second argument
	 * @param arg3 the third argument
	 * @param arg4 the fourth argument
	 * @param arg5 the fifth argument
	 */
	public void handleWriteCommand(Player player, String url, String arg1, String arg2, String arg3, String arg4, String arg5)
	{
		if (player == null)
		{
			return;
		}
		
		if (!GeneralConfig.ENABLE_COMMUNITY_BOARD)
		{
			player.sendPacket(SystemMessageId.THE_COMMUNITY_SERVER_IS_CURRENTLY_OFFLINE);
			return;
		}
		
		String cmd = "";
		switch (url)
		{
			case "Topic":
			{
				cmd = "_bbstop";
				break;
			}
			case "Post":
			{
				cmd = "_bbspos"; // TODO: Implement.
				break;
			}
			case "Region":
			{
				cmd = "_bbsloc";
				break;
			}
			case "Notice":
			{
				cmd = "_bbsclan";
				break;
			}
			case "Mail":
			{
				cmd = "_bbsmail";
				break;
			}
			case "Search":
			{
				cmd = "_bbsclan";
				break;
			}
			case "CMail":
			{
				cmd = "_bbsclan";
				break;
			}
			default:
			{
				separateAndSend("<html><body><br><br><center>The command: " + url + " is not implemented yet.</center><br><br></body></html>", player);
				return;
			}
		}
		
		final IParseBoardHandler cb = getHandler(cmd);
		if (cb == null)
		{
			LOG.warning(CommunityBoardHandler.class.getSimpleName() + ": Couldn't find write handler for command " + cmd + "!");
			return;
		}
		
		if (!(cb instanceof IWriteBoardHandler))
		{
			LOG.warning(CommunityBoardHandler.class.getSimpleName() + ": " + cb.getClass().getSimpleName() + " doesn't implement write!");
			return;
		}
		
		((IWriteBoardHandler) cb).writeCommunityBoardCommand(player, arg1, arg2, arg3, arg4, arg5);
	}
	
	/**
	 * Sets the last bypass used by the player.
	 * @param player the player
	 * @param title the title
	 * @param bypass the bypass
	 */
	public void addBypass(Player player, String title, String bypass)
	{
		_bypasses.put(player.getObjectId(), title + "&" + bypass);
	}
	
	/**
	 * Removes the last bypass used by the player.
	 * @param player the player
	 * @return the last bypass used
	 */
	public String removeBypass(Player player)
	{
		return _bypasses.remove(player.getObjectId());
	}
	
	/**
	 * Adds a button to the board's navigation column (the {@code %moduleTabs%} marker in {@code navigation.html}).
	 * Generic and inert: with nothing registered the marker simply renders as nothing.
	 * @param label the button text
	 * @param bypass the bypass the button runs, which must belong to a registered board handler
	 */
	public void addNavigationTab(String label, String bypass)
	{
		addNavigationTab(label, bypass, null);
	}
	
	/**
	 * Adds a module button to the navigation column that shows only while {@code shown} says so (FPC-869).
	 * @param label the button text
	 * @param bypass the board command the button runs
	 * @param shown asked each time the column is drawn; null for always
	 */
	public void addNavigationTab(String label, String bypass, BooleanSupplier shown)
	{
		if ((label == null) || (bypass == null))
		{
			return;
		}
		if (shown != null)
		{
			_tabShown.put(bypass.replace("\"", ""), shown);
		}
		for (String[] tab : _extraTabs)
		{
			if (tab[1].equals(bypass))
			{
				return; // already there (a handler registered twice)
			}
		}
		_extraTabs.add(new String[]
		{
			label.replaceAll("[\"<>]", ""),
			bypass.replace("\"", "")
		});
	}
	
	private boolean isTabShown(String bypass)
	{
		final BooleanSupplier shown = _tabShown.get(bypass);
		if (shown == null)
		{
			return true;
		}
		try
		{
			return shown.getAsBoolean();
		}
		catch (RuntimeException e)
		{
			LOG.warning("Community board tab " + bypass + ": " + e.getMessage());
			return true;
		}
	}
	
	private String buildExtraTabs()
	{
		if (_extraTabs.isEmpty())
		{
			return "";
		}
		final StringBuilder sb = new StringBuilder();
		for (String[] tab : _extraTabs)
		{
			if (CommunityBoardButtons.isHiddenByName(tab[0]))
			{
				continue; // CommunityHiddenButtons in CommunityBoard.ini
			}
			if (!isTabShown(tab[1]))
			{
				continue; // the module's feature is off
			}
			sb.append("<button value=\"").append(tab[0]).append("\" action=\"bypass ").append(tab[1]).append("\" width=114 height=30 back=\"L2UI_CH3.Button.bigbutton2_down\" fore=\"L2UI_CH3.Button.bigbutton2\"><br>\n");
		}
		return sb.toString();
	}
	
	/**
	 * Separates and send an HTML into multiple packets, to display into the community board.<br>
	 * The limit is 16383 characters.
	 * @param html the HTML to send
	 * @param player the player
	 */
	public static void separateAndSend(String html, Player player)
	{
		// Project hook (FPC-798): a page built with the board kit gets the Interlude client's buttons and width when that client looks.
		HtmlUtil.sendCBHtml(player, (html == null) ? null : CommunityBoardButtons.filter(fillNavigation(org.l2jmobius.gameserver.communitybbs.BoardKit.forPlayer(html, player), player)));
	}
	
	/** The navigation column's marker: the module buttons, then the GM Panel's for a player who may open it. */
	private static String fillNavigation(String html, Player player)
	{
		return html.contains("%moduleTabs%") ? html.replace("%moduleTabs%", getInstance().buildExtraTabs() + GmPanel.navigationButton(player)) : html;
	}
	
	public static CommunityBoardHandler getInstance()
	{
		return SingletonHolder.INSTANCE;
	}
	
	private static class SingletonHolder
	{
		protected static final CommunityBoardHandler INSTANCE = new CommunityBoardHandler();
	}
}
