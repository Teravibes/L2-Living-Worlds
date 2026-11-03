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

import org.l2jmobius.gameserver.managers.PhantomPlaystyleEngine.PlayState;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.skill.Skill;

/**
 * Confirms that a phantom cast actually went off, for the playstyle Auto Attack window ({@code attackAfterMs}). The
 * controller only sees the casting flag clear, which happens both when a cast finishes and when it is interrupted. A cast
 * that reaches {@code Creature.callSkill} has applied its effects, so that is the success signal: a refused or interrupted
 * cast never gets there, and an instant cast gets there inside {@code doCast}, which is why the watch is armed before the
 * cast is launched.
 */
public final class PhantomCastOutcome
{
	private record Watch(int skillId, PlayState state, int focusId, int windowMs, long deadline)
	{
	}

	private static final Map<Integer, Watch> WATCHES = new ConcurrentHashMap<>();

	private PhantomCastOutcome()
	{
	}

	/**
	 * Arms a watch for the next landing of {@code skill} by {@code caster}.
	 * @param caster the phantom about to cast
	 * @param skillId the skill it is about to cast
	 * @param state its play state, which receives the window
	 * @param focusId the focus the window belongs to
	 * @param windowMs the Auto Attack window
	 * @param deadline the latest wall-clock time a landing still counts
	 */
	public static void expect(Creature caster, int skillId, PlayState state, int focusId, int windowMs, long deadline)
	{
		WATCHES.put(caster.getObjectId(), new Watch(skillId, state, focusId, windowMs, deadline));
	}

	/** Disarms the watch when the cast was not launched. */
	public static void cancel(Creature caster)
	{
		WATCHES.remove(caster.getObjectId());
	}

	/**
	 * Core hook, {@code Creature.callSkill}: the skill's effects are being applied. Cheap when nothing is watched.
	 * @param caster who cast it
	 * @param skill what landed
	 */
	public static void landed(Creature caster, Skill skill)
	{
		if (WATCHES.isEmpty() || (skill == null))
		{
			return;
		}
		final Watch watch = WATCHES.get(caster.getObjectId());
		if ((watch == null) || (watch.skillId() != skill.getId()))
		{
			return;
		}
		WATCHES.remove(caster.getObjectId(), watch);
		final long now = System.currentTimeMillis();
		if (now <= watch.deadline())
		{
			PhantomPlaystyleEngine.startAttackWindow(watch.state(), watch.focusId(), watch.windowMs(), now);
		}
	}
}
