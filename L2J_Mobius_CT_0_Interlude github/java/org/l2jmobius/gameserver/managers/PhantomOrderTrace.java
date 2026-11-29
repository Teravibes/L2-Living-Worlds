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

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.skill.Skill;

/**
 * Debug trace for leader orders a party member or buddy has acknowledged (rebuff, sing, dance, a named buff). Shown only
 * while //debug_on is set. A line that repeats is printed at most every few seconds per bot, so a fight does not flood the log.
 */
final class PhantomOrderTrace
{
	private static final Logger LOGGER = Logger.getLogger(PhantomOrderTrace.class.getName());
	private static final long REPEAT_MS = 3000;
	private static final Map<Integer, String> LAST = new ConcurrentHashMap<>();
	private static final Map<Integer, Long> AT = new ConcurrentHashMap<>();

	private PhantomOrderTrace()
	{
	}

	static boolean on()
	{
		return PhantomPartyManager.DEBUG;
	}

	static void log(Player npc, String message)
	{
		if (!PhantomPartyManager.DEBUG || (npc == null))
		{
			return;
		}
		final long now = System.currentTimeMillis();
		final int id = npc.getObjectId();
		if (message.equals(LAST.get(id)) && ((now - AT.getOrDefault(id, 0L)) < REPEAT_MS))
		{
			return;
		}
		LAST.put(id, message);
		AT.put(id, now);
		LOGGER.info("ORDER-TRACE " + npc.getName() + ": " + message);
	}

	/** What the bot is doing right now: its cast or attack and target, MP and combat flag. */
	static String doing(Player npc)
	{
		final StringBuilder sb = new StringBuilder();
		final WorldObject target = npc.getTarget();
		if (npc.isCastingNow() || npc.isCastingSimultaneouslyNow())
		{
			final Skill skill = npc.isCastingNow() ? npc.getLastSkillCast() : npc.getLastSimultaneousSkillCast();
			sb.append("casting ").append((skill == null) ? "?" : skill.getName() + " (" + skill.getId() + ")");
		}
		else if (npc.isAttackingNow())
		{
			sb.append("attacking");
		}
		else if (npc.isSitting())
		{
			sb.append("sitting");
		}
		else if (npc.isMoving())
		{
			sb.append("moving");
		}
		else
		{
			sb.append("idle");
		}
		sb.append(" target=").append((target == null) ? "none" : target.getName());
		sb.append(" mp=").append((int) npc.getCurrentMp()).append('/').append(npc.getMaxMp());
		sb.append(" inCombat=").append(npc.isInCombat());
		sb.append(" intention=").append(npc.getAI().getIntention());
		return sb.toString();
	}
}
