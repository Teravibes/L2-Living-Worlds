/*
 * Copyright (c) 2013 L2jMobius
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package org.l2jmobius.gameserver.modules;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.handler.AdminCommandHandler;
import org.l2jmobius.gameserver.handler.BypassHandler;
import org.l2jmobius.gameserver.handler.CommunityBoardOverrides;
import org.l2jmobius.gameserver.handler.CommunityBoardHandler;
import org.l2jmobius.gameserver.handler.EffectHandler;
import org.l2jmobius.gameserver.handler.IAdminCommandHandler;
import org.l2jmobius.gameserver.handler.IBypassHandler;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.IParseBoardHandler;
import org.l2jmobius.gameserver.handler.ITargetTypeHandler;
import org.l2jmobius.gameserver.handler.IVoicedCommandHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.handler.StockBoard;
import org.l2jmobius.gameserver.handler.TargetHandler;
import org.l2jmobius.gameserver.handler.VoicedCommandHandler;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;

/**
 * The handler registration surface handed to a module through {@link ModuleContext#handlers()}.
 * <p>
 * A module registers through this rather than editing {@code MasterHandler}. Every registration goes into the stock
 * handler singleton and is also recorded against the module (see {@link ModuleHandles}) so the platform can report what
 * each module contributed. The registrations available in Milestone 1 are the command and item handlers that need no
 * new platform capability; more are added as later milestones need them.
 */
public class ModuleHandlers
{
	private static final Logger LOGGER = Logger.getLogger(ModuleHandlers.class.getName());
	
	private final ModuleHandles _handles;

	ModuleHandlers(ModuleHandles handles)
	{
		_handles = handles;
	}

	/**
	 * Registers a voiced command handler (a dot command in chat).
	 * @param handler the handler to register
	 */
	public void registerVoicedCommand(IVoicedCommandHandler handler)
	{
		VoicedCommandHandler.getInstance().registerHandler(handler);
		_handles.record("voiced command " + Arrays.toString(handler.getCommandList()));
	}

	/**
	 * Registers an admin command handler.
	 * @param handler the handler to register
	 */
	public void registerAdminCommand(IAdminCommandHandler handler)
	{
		AdminCommandHandler.getInstance().registerHandler(handler);
		_handles.record("admin command " + Arrays.toString(handler.getCommandList()));
	}

	/**
	 * Registers a bypass handler (a link target from an html window).
	 * @param handler the handler to register
	 */
	public void registerBypass(IBypassHandler handler)
	{
		BypassHandler.getInstance().registerHandler(handler);
		_handles.record("bypass " + Arrays.toString(handler.getCommandList()));
	}

	/**
	 * Registers an item handler (a custom item being used).
	 * @param handler the handler to register
	 */
	public void registerItem(IItemHandler handler)
	{
		ItemHandler.getInstance().registerHandler(handler);
		_handles.record("item handler " + handler.getClass().getSimpleName());
	}

	/**
	 * Registers a custom effect by its class, so a skill can name it in {@code <effect name="...">}. The class simple
	 * name is the name skills reference, the same contract the stock effect master handler uses.
	 * @param effect the effect class to register
	 */
	public void registerEffect(Class<? extends AbstractEffect> effect)
	{
		EffectHandler.getInstance().registerHandler(effect);
		_handles.record("effect handler " + effect.getSimpleName());
	}

	/**
	 * Registers a custom target-type handler, so a skill can use a target type this module defines.
	 * @param handler the target-type handler to register
	 */
	public void registerTarget(ITargetTypeHandler handler)
	{
		TargetHandler.getInstance().registerHandler(handler);
		_handles.record("target handler " + handler.getClass().getSimpleName());
	}

	/**
	 * Registers a Community Board handler (a page the board can show). The board matches commands by prefix, so a
	 * command that starts with, or is the start of, a command already registered (stock or another module's) is
	 * refused, and the module with it.
	 * @param handler the handler to register
	 * @throws IllegalStateException if one of the handler's commands clashes with a registered command
	 */
	public void registerBoard(IParseBoardHandler handler)
	{
		for (String command : handler.getCommandList())
		{
			final String clash = CommunityBoardHandler.getInstance().findPrefixClash(command);
			if (clash != null)
			{
				throw new IllegalStateException("Community Board command '" + command + "' clashes with the registered command '" + clash + "'. Board commands are matched by prefix, so pick one that neither starts with nor is the start of another.");
			}
		}
		CommunityBoardHandler.getInstance().registerHandler(handler);
		_handles.record("community board " + Arrays.toString(handler.getCommandList()));
	}

	/**
	 * Adds a button to the Community Board's navigation column that runs a board command.
	 * @param label the button text
	 * @param bypass the board command the button runs; register its handler with {@link #registerBoard}
	 */
	public void registerBoardTab(String label, String bypass)
	{
		CommunityBoardHandler.getInstance().addNavigationTab(label, bypass);
		_handles.record("community board tab " + label);
	}

	/**
	 * Adds a navigation button that shows only while the module's feature is on (FPC-869).
	 * @param label the button text
	 * @param bypass the board command the button runs; register its handler with {@link #registerBoard}
	 * @param shown asked each time the column is drawn: false hides the button
	 */
	public void registerBoardTab(String label, String bypass, BooleanSupplier shown)
	{
		CommunityBoardHandler.getInstance().addNavigationTab(label, bypass, shown);
		_handles.record("community board tab " + label);
	}

	/**
	 * Replaces one of the stock Community Board navigation pages with the module's own. While any module replaced a
	 * page its navigation button is hidden (whatever {@code CommunityHideDisabledButtons} says) and the stock commands
	 * and {@code _bbstop;<page>/...} pages of it are refused. Register the module's own page with
	 * {@link #registerBoard} and {@link #registerBoardTab}; its commands must not start with a refused stock command.
	 * The stock board configuration is never changed. Inert until a module calls this.
	 * @param page the stock page to replace
	 */
	public void replaceStockBoard(StockBoard page)
	{
		CommunityBoardOverrides.replace(Objects.requireNonNull(page));
		_handles.record("replaces stock board " + page);
	}

	/**
	 * Sets the module's Community Board home: the page Alt+B, the board window's Home tab and the navigation Home
	 * button open instead of the stock home. First result: the first module by priority (higher first, then ascending
	 * id) that sets one wins. It applies only while {@code BBSDefault} in General.ini is the stock {@code _bbshome};
	 * an owner who changed it keeps their choice.
	 * @param command the command of a board handler registered with {@link #registerBoard}
	 * @throws IllegalArgumentException if the command is empty or is a stock home command
	 */
	public void setBoardHome(String command)
	{
		final String home = CommunityBoardOverrides.setHome(command);
		if (home.equals(command.trim()))
		{
			_handles.record("community board home " + home);
		}
		else
		{
			LOGGER.info("ModuleHandlers: board home " + command + " not used, a higher-priority module set " + home + ".");
		}
	}
}
