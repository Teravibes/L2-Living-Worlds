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

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;

/**
 * Live (hot) bots recommending (/evaluate) now and then, with the recommendations the server gives their character
 * ({@link RecommendRules} picks whom). It goes through the character's own {@code giveRecom}, so the credits, the daily
 * 13:00 reset, the once-per-target rule and the 255 cap are the server's. Hot bots only: a cold bot has no character in
 * the world to give or receive a recommendation. Called from the hot sync. A hot bot also recommends a cold partner: the
 * target's count is raised in the database ({@link OfflineRecommends}) while it is cold. Cold bots recommending each
 * other is {@link OfflineRecommends#pass}.
 */
public final class BotRecommends
{
	private static final Logger LOGGER = Logger.getLogger(BotRecommends.class.getName());
	/** Bot row id to when it next looks for someone to recommend (real time). A bot seen for the first time waits one interval, so none spends credits the moment it spawns. */
	private static final Map<Long, Long> NEXT = new ConcurrentHashMap<>();
	
	/** A live bot and its character. */
	public record Hot(ColdBot bot, Player player)
	{
	}
	
	/** module.ini BotRecommends: off, no bot gives a recommendation, hot or cold. */
	private static volatile boolean _enabled = true;
	
	private BotRecommends()
	{
	}
	
	/** @param on module.ini BotRecommends */
	public static void setEnabled(boolean on)
	{
		_enabled = on;
	}
	
	/** @return whether bots recommend (module.ini BotRecommends) */
	static boolean enabled()
	{
		return _enabled;
	}
	
	/**
	 * Gives each live bot that is due its look: it recommends one character it partied with in the last day, if the
	 * server lets it.
	 * @param hot the live bots
	 */
	public static void sync(Collection<Hot> hot, HotColdHandoff handoff)
	{
		if (!_enabled)
		{
			return;
		}
		final long now = System.currentTimeMillis();
		final List<Long> ids = new ArrayList<>();
		for (Hot entry : hot)
		{
			final long id = entry.bot().getId();
			ids.add(id);
			final Long due = NEXT.get(id);
			if ((due != null) && (now < due))
			{
				continue;
			}
			NEXT.put(id, now + RecommendRules.nextCheckMs(ThreadLocalRandom.current()));
			if (due == null)
			{
				continue;
			}
			try
			{
				recommend(entry.bot(), entry.player(), handoff, now);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "BotRecommends: " + entry.bot().getName() + " could not recommend: " + e.getMessage(), e);
			}
		}
		NEXT.keySet().retainAll(ids); // a bot that cooled starts its wait again when it comes back
	}
	
	private static void recommend(ColdBot bot, Player live, HotColdHandoff handoff, long now)
	{
		final List<Player> targets = new ArrayList<>();
		final List<ColdBot> coldTargets = new ArrayList<>(); // parallel to targets: the cold partner's row, or null for a character in the world
		final List<RecommendRules.Candidate> candidates = new ArrayList<>();
		final RelationRules.Settings rules = RelationRules.settings();
		if (live.getParty() != null)
		{
			for (Player member : live.getParty().getMembers())
			{
				add(bot, live, member, now, now, rules, targets, coldTargets, candidates);
			}
		}
		for (Relationships.Relation relation : bot.getRelationships().all())
		{
			final Relationships.Memory memory = bot.getRelationships().memory(relation.charId(), now);
			if ((memory != null) && (memory.lastPartyAt() > 0L))
			{
				add(bot, live, World.getInstance().getPlayer((int) relation.charId()), memory.lastPartyAt(), now, rules, targets, coldTargets, candidates);
			}
		}
		for (PartyHistory.Partner partner : bot.getPartners().partners())
		{
			// shortcut: the day counts from when the pair last joined a party (the history keeps no end); upgrade if a long party's partner is missed
			// The history stamps are LivingClock time; every time here is real time, so take the clock's offset off.
			final Player partnerLive = PhantomManager.getInstance().livingPopulationPhantoms().get(partner.botId());
			final long togetherAt = partner.lastAt() - LivingClock.offset();
			if (partnerLive != null)
			{
				add(bot, live, partnerLive, togetherAt, now, rules, targets, coldTargets, candidates);
				continue;
			}
			final ColdBot cold = handoff.botById(partner.botId());
			if ((cold != null) && (cold != bot) && (cold.getCharId() > 0) && !coldTargets.contains(cold) && !handoff.isHot(cold.getId()))
			{
				targets.add(null);
				coldTargets.add(cold);
				candidates.add(new RecommendRules.Candidate(false, togetherAt, PlayerConfig.ALT_RECOMMEND || live.canRecom((int) cold.getCharId()), 0)); // its count is checked in the database
			}
		}
		final int pick = RecommendRules.pick(candidates, now, live.getLevel(), live.getRecomLeft(), ThreadLocalRandom.current());
		if (pick < 0)
		{
			return;
		}
		final Player target = targets.get(pick);
		if (target == null)
		{
			final ColdBot cold = coldTargets.get(pick);
			if (OfflineRecommends.receive(handoff, live.getObjectId(), cold)) // only while the partner is cold; the count and the pair are written together, and only then is the credit spent
			{
				live.recordRecomToOffline((int) cold.getCharId());
				final long at = LivingClock.now();
				bot.getDecisions().add(at, null, "Recommended " + cold.getName() + ", its party partner (" + live.getRecomLeft() + " left today)");
				cold.getDecisions().add(at, null, "Was recommended by " + bot.getName());
			}
			return;
		}
		// shortcut: giveRecom inserts into character_recommends synchronously on this pool thread (a few rows an hour across all bots); move it to ThreadPool.execute if the database slows the sync
		live.giveRecom(target);
		final SystemMessage sm = new SystemMessage(SystemMessageId.YOU_HAVE_BEEN_RECOMMENDED_BY_S1);
		sm.addPcName(live);
		target.sendPacket(sm);
		target.broadcastUserInfo();
		bot.getDecisions().add(LivingClock.now(), null, "Recommended " + target.getName() + ", who it partied with (" + live.getRecomLeft() + " left today)");
	}
	
	/** Adds a character it partied with, once, when it is in the world and not the bot itself. */
	private static void add(ColdBot bot, Player live, Player other, long togetherAt, long now, RelationRules.Settings rules, List<Player> targets, List<ColdBot> coldTargets, List<RecommendRules.Candidate> candidates)
	{
		if ((other == null) || (other == live) || other.isBotIgnored() || !other.isOnline() || targets.contains(other))
		{
			return;
		}
		final boolean human = !PhantomManager.getInstance().isPhantom(other);
		final boolean allowed = (PlayerConfig.ALT_RECOMMEND || live.canRecom(other)) && !(human && RelationRules.avoids(bot.getRelationships().memory(other.getObjectId(), now), rules));
		targets.add(other);
		coldTargets.add(null);
		candidates.add(new RecommendRules.Candidate(human, togetherAt, allowed, other.getRecomHave()));
	}
}
