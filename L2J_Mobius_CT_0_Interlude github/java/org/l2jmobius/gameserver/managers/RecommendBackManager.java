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
package org.l2jmobius.gameserver.managers;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerAppearance;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;

/**
 * Recommendations (/evaluate) between players and bots. A phantom (field hunter, recruit, buddy or a hot Living
 * Population bot) is a real {@link Player}, so the stock packet records the recommendation and this class only makes
 * the phantom return it. A town bot is an NPC, which the stock packet refuses, so this class also takes the
 * recommendation itself: it spends one of the player's credits and counts it on the bot's look, which turns its name
 * blue like a player's. Either kind recommends the player back a few seconds later, at most once per player (once per
 * day for a phantom, through the stock daily reset; once per bot for a town bot, which lives only until it respawns).
 */
public final class RecommendBackManager
{
	private static final long BACK_DELAY_MIN_MS = 3000;
	private static final long BACK_DELAY_MAX_MS = 8000;

	private RecommendBackManager()
	{
	}

	/**
	 * Called by {@code RequestEvaluate} after a player recommended another player. When the target is a phantom, it
	 * recommends the player back after a short delay.
	 * @param player who recommended
	 * @param target who was recommended
	 */
	public static void onPlayerRecommended(Player player, Player target)
	{
		if (!FakePlayersConfig.FAKE_PLAYER_RECOMMEND_BACK || (player == null) || (target == null) || !PhantomManager.getInstance().isPhantom(target) || PhantomManager.getInstance().isAutopilot(target) || !rollBack())
		{
			return;
		}
		final int playerId = player.getObjectId();
		final int phantomId = target.getObjectId();
		ThreadPool.schedule(() ->
		{
			final Player owner = World.getInstance().getPlayer(playerId);
			final Player phantom = World.getInstance().getPlayer(phantomId);
			if ((owner == null) || (phantom == null) || !owner.isOnline() || !PhantomManager.getInstance().isPhantom(phantom) || (owner.getRecomHave() >= 255) || !phantom.canRecom(owner))
			{
				return;
			}
			// giveRecom records the pair for the stock daily reset. A bot has no credits to run out of: decRecomLeft
			// stops at zero, so the return never fails for lack of them.
			phantom.giveRecom(owner);
			notifyRecommended(owner, phantom.getName());
		}, backDelay());
	}

	/**
	 * Called by {@code RequestEvaluate} when the target is an NPC. Handles a recommendation for a generated town bot.
	 * @param player who recommended
	 * @param npc the target
	 * @return {@code true} if the target was a town bot and the packet is handled (accepted or refused with a message),
	 *         {@code false} to let the stock packet handle the target
	 */
	public static boolean onEvaluateTownBot(Player player, Npc npc)
	{
		if ((player == null) || (npc == null) || !npc.isFakePlayer())
		{
			return false;
		}
		final FakePlayerAppearance look = npc.getFakePlayerAppearance();
		if (look == null)
		{
			return false; // a static template fake player keeps its fixed blue value from its data
		}
		if (player.getLevel() < 10)
		{
			player.sendPacket(SystemMessageId.ONLY_CHARACTERS_OF_LEVEL_10_OR_ABOVE_ARE_AUTHORIZED_TO_MAKE_RECOMMENDATIONS);
			return true;
		}
		if (player.getRecomLeft() <= 0)
		{
			player.sendPacket(SystemMessageId.YOU_ARE_NOT_AUTHORIZED_TO_MAKE_FURTHER_RECOMMENDATIONS_AT_THIS_TIME_YOU_WILL_RECEIVE_MORE_RECOMMENDATION_CREDITS_EACH_DAY_AT_1_P_M);
			return true;
		}
		if (look.getRecommends() >= 255)
		{
			player.sendPacket(SystemMessageId.YOUR_SELECTED_TARGET_CAN_NO_LONGER_RECEIVE_A_RECOMMENDATION);
			return true;
		}
		if (!look.addRecommendFrom(player.getObjectId()))
		{
			player.sendPacket(SystemMessageId.THAT_CHARACTER_HAS_ALREADY_BEEN_RECOMMENDED);
			return true;
		}

		player.decRecomLeft();
		final SystemMessage sm = new SystemMessage(SystemMessageId.YOU_HAVE_RECOMMENDED_S1_YOU_ARE_AUTHORIZED_TO_MAKE_S2_MORE_RECOMMENDATIONS);
		sm.addString(npc.getName());
		sm.addInt(player.getRecomLeft());
		player.sendPacket(sm);
		player.updateUserInfo();
		npc.broadcastInfo(); // redraws its name with the new blue value

		if (FakePlayersConfig.FAKE_PLAYER_RECOMMEND_BACK && rollBack())
		{
			final int playerId = player.getObjectId();
			final String botName = npc.getName();
			ThreadPool.schedule(() ->
			{
				final Player owner = World.getInstance().getPlayer(playerId);
				if ((owner == null) || !owner.isOnline() || !npc.isSpawned() || (npc.getFakePlayerAppearance() != look) || (owner.getRecomHave() >= 255))
				{
					return;
				}
				owner.setRecomHave(owner.getRecomHave() + 1);
				notifyRecommended(owner, botName);
			}, backDelay());
		}
		return true;
	}

	private static void notifyRecommended(Player owner, String botName)
	{
		final SystemMessage sm = new SystemMessage(SystemMessageId.YOU_HAVE_BEEN_RECOMMENDED_BY_S1);
		sm.addString(botName);
		owner.sendPacket(sm);
		owner.broadcastUserInfo();
	}

	private static boolean rollBack()
	{
		return Rnd.get(100) < FakePlayersConfig.FAKE_PLAYER_RECOMMEND_BACK_CHANCE;
	}

	private static long backDelay()
	{
		return Rnd.get(BACK_DELAY_MIN_MS, BACK_DELAY_MAX_MS);
	}
}
