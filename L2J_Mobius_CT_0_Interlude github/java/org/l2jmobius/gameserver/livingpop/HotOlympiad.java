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

	/** MANUAL: the longest a game holds a bot hot; past it a stuck game (a lost stage read, a game the server never cleared) cannot keep it live forever. */
	public static final long MAX_GAME_MS = 20L * 60_000L;
	/** MANUAL: how long a character may be out of the world for the game's own teleport before it counts as gone. */
	public static final long TELEPORT_GRACE_MS = 2L * 60_000L;

	/** What a queued bot does this tick: wait idle in the queue, or leave it. */
	public enum QueueAction
	{
		HOLD, LEAVE
	}

	/**
	 * @return whether a hot bot signs up for the real queue this round: the cold plan's own conditions (a noble hunting on its main class), the
	 *         character alive and free to go, not already signed up, not a player's autopilot, not in a player's or a living party, and not one the
	 *         cold model keeps cold (a raid, siege or clan quest, a logged-off stretch)
	 */
	public static boolean maySignUp(boolean noble, boolean onSub, boolean hunting, boolean alive, boolean held, boolean pilot, boolean partied, boolean staysCold)
	{
		return noble && !onSub && hunting && alive && !held && !pilot && !partied && !staysCold;
	}

	/**
	 * @return whether a queued bot stays in the queue. The stock game cancels the real opponent's match when a queued noble is dead or has its bag at 80%
	 *         (checkDefaulted), so such a bot leaves the queue at once, as it does when its wait is over
	 */
	public static QueueAction queueAction(boolean dead, int bagSize, long bagLimit, long queuedMs)
	{
		return (dead || ((bagLimit * 0.8) <= bagSize) || (queuedMs >= MAX_QUEUE_MS)) ? QueueAction.LEAVE : QueueAction.HOLD;
	}

	/** @return whether the bot stays hot: while it is in a game (up to {@link #MAX_GAME_MS}), or waits in the queue within {@link #MAX_QUEUE_MS} */
	public static boolean holdsHot(Stage stage, long queuedMs, long inGameMs)
	{
		return ((stage == Stage.IN_GAME) && (inGameMs < MAX_GAME_MS)) || ((stage == Stage.QUEUED) && (queuedMs < MAX_QUEUE_MS));
	}

	/** @return what a cool request does at this stage: never cools a bot in a game (until the cap), takes a queued one off the queue first */
	public static CoolAction coolAction(Stage stage, long inGameMs)
	{
		return switch (stage)
		{
			case IN_GAME -> (inGameMs >= MAX_GAME_MS) ? CoolAction.COOL : CoolAction.REFUSE;
			case QUEUED -> CoolAction.UNREGISTER_FIRST;
			default -> CoolAction.COOL;
		};
	}

	/** @return whether a character out of the world for this long is still in the game's own teleport (else it is gone) */
	public static boolean teleportGrace(long missingMs)
	{
		return missingMs < TELEPORT_GRACE_MS;
	}

	/**
	 * The winner's tokens the live character holds go into the row's bag (the character's copy is destroyed by the caller, so a later read does not count them twice).
	 * @return the count taken
	 */
	public static long takeTokens(ColdBot bot, int itemId, long liveCount)
	{
		if ((itemId <= 0) || (liveCount <= 0))
		{
			return 0L;
		}
		bot.getItems().takeIn(itemId, liveCount);
		return liveCount;
	}

	/** The part of a row that a stadium makes false: where the bot stands and its health and trip (the rest of a capture is true in a stadium too). */
	public record Place(int x, int y, int z, double simHp, double simMp, CarriedState carried, TravelLeg leg)
	{
		/** @return the row's place now, to put back after a capture that read the stadium's */
		public static Place of(ColdBot bot)
		{
			return new Place(bot.getX(), bot.getY(), bot.getZ(), bot.getSimHp(), bot.getSimMp(), bot.getCarriedState(), bot.getLeg());
		}

		/** Puts the row's place, health and trip back as they were (the last known, from before the game). */
		public void restore(ColdBot bot)
		{
			bot.setX(x);
			bot.setY(y);
			bot.setZ(z);
			bot.setSimHp(simHp);
			bot.setSimMp(simMp);
			bot.setCarriedState(carried);
			bot.setLeg(leg);
		}
	}
}
