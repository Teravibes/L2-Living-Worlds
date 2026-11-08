/*
 * Copyright (c) 2013 L2jMobius
 *
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

/**
 * The rules for a hot (live) noble bot in the REAL Grand Olympiad queue, beside the cold paper Olympiad ({@link ColdOlympiad}). A bot is either in the
 * server's queue (hot) or in the paper one (cold), never both: a bot signed up for real stays hot until its game ends or the queue drops it, and may
 * cool after. The points are the server's own nobles records on both paths (the cold Olympiad writes into them), so nothing is reconciled. Pure.
 */
public final class HotOlympiad
{
	/** MANUAL: how long a signed-up bot waits in the real queue before it gives up and may cool (a lone bot is never matched; the stock matcher needs a full pool). */
	public static final long MAX_QUEUE_MS = ColdOlympiad.ROUND_MS;

	/** Where the server has a bot: in no queue, waiting in one, or picked for a game (teleporting in, fighting, or coming back). */
	public enum Stage
	{
		IDLE, QUEUED, IN_GAME
	}

	/** What a cool request does for a bot: go on, take the bot off the queue first, or wait until its game ends. */
	public enum CoolAction
	{
		COOL, UNREGISTER_FIRST, REFUSE
	}

	private HotOlympiad()
	{
	}

	/**
	 * @return whether a hot bot signs up for the real queue this round: the cold plan's own conditions (a noble hunting on its main class), the
	 *         character alive and free to go, not already signed up, and not a player's own character on autopilot
	 */
	public static boolean maySignUp(boolean noble, boolean onSub, boolean hunting, boolean alive, boolean held, boolean pilot)
	{
		return noble && !onSub && hunting && alive && !held && !pilot;
	}

	/** @return whether the bot stays hot: while it is in a game, or waits in the queue within {@link #MAX_QUEUE_MS} */
	public static boolean holdsHot(Stage stage, long queuedMs)
	{
		return (stage == Stage.IN_GAME) || ((stage == Stage.QUEUED) && (queuedMs < MAX_QUEUE_MS));
	}

	/** @return what a cool request does at this stage: never cools a bot in a game, takes a queued one off the queue first */
	public static CoolAction coolAction(Stage stage)
	{
		return switch (stage)
		{
			case IN_GAME -> CoolAction.REFUSE;
			case QUEUED -> CoolAction.UNREGISTER_FIRST;
			default -> CoolAction.COOL;
		};
	}
}
