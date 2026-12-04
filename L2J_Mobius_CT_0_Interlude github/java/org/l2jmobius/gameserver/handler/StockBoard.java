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

/**
 * The stock Community Board navigation pages a module can replace (see {@code ModuleHandlers.replaceStockBoard}). Each
 * one is a {@code _bbstop;<folder>/} page of the navigation column plus the stock commands that page runs.
 */
public enum StockBoard
{
	BUFFER("buffer", "_bbsbuff", "_bbsheal"),
	GATEKEEPER("gatekeeper", "_bbsteleport"),
	MERCHANT("merchant", "_bbsmultisell", "_bbsexcmultisell", "_bbssell"),
	DELEVEL("delevel", "_bbsdelevel"),
	PREMIUM("premium", "_bbspremium");
	
	private final String _folder;
	private final String[] _commands;
	
	StockBoard(String folder, String... commands)
	{
		_folder = folder;
		_commands = commands;
	}
	
	/**
	 * @return the page folder under {@code _bbstop;}, lower case
	 */
	public String getFolder()
	{
		return _folder;
	}
	
	/**
	 * @return the stock commands this page runs, lower case
	 */
	String[] getCommands()
	{
		return _commands;
	}
}
