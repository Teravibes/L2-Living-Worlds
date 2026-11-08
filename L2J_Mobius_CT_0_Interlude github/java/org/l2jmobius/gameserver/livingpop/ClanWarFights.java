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
package org.l2jmobius.gameserver.livingpop;

/**
 * Who may start a fight in a clan war between live (hot) players: the pure rule. The server's own rules then decide flags, karma and war kills.
 */
public final class ClanWarFights
{
	/** The most levels apart two fighters may be for a war fight to start. */
	public static final int MAX_LEVEL_GAP = 10;

	private ClanWarFights()
	{
	}

	/**
	 * @param aggression the bot's aggression trait (0 to 100)
	 * @param roll a roll from 0 to 99
	 * @return whether its traits let it look for a war fight this pass (aggression 70: 70 passes in 100)
	 */
	public static boolean wants(int aggression, int roll)
	{
		return roll < aggression;
	}

	/**
	 * @param mutualWar whether each clan has declared war on the other (the server's state)
	 * @param ownLevel the fighter's level
	 * @param otherLevel the enemy's level
	 * @param otherIsLivingBot whether the enemy is a Living Population bot (anything else, a real player, an autopilot or a fake player, is fought only when {@code playersAllowed})
	 * @param playersAllowed {@code BotWarFightPlayers}
	 * @return whether the fighter may start a war fight with that enemy
	 */
	public static boolean mayStart(boolean mutualWar, int ownLevel, int otherLevel, boolean otherIsLivingBot, boolean playersAllowed)
	{
		return mutualWar && (otherIsLivingBot || playersAllowed) && (Math.abs(ownLevel - otherLevel) <= MAX_LEVEL_GAP);
	}
}
