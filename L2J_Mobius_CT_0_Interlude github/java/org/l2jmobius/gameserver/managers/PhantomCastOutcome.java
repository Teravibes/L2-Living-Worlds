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
 * that reaches {@code Creature.callSkill} was released: its hit time passed and its effects are being applied. That is the
 * success signal, by design not "it hit": a missed or resisted skill still took its cast time, so the weapon phase follows
 * it too. A refused or interrupted cast never gets there, and an instant cast gets there inside {@code doCast}, which is
 * why the watch is armed before the cast is launched.
 * <p>
 * A watch never outlives its cast: it is dropped when the skill goes off, when the caster is seen no longer casting
 * (interrupted, or never launched), and any watch past its deadline is purged whenever a new one is armed, so a phantom
 * that despawns mid-cast leaves nothing behind.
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
	 * @return whether a watch was armed; {@code false} while the caster is still casting, since the controller then reports
	 *         BUSY without launching, and the cast in flight keeps its own watch
	 */
	public static boolean expect(Creature caster, int skillId, PlayState state, int focusId, int windowMs, long deadline)
	{
		return expect(caster.getObjectId(), caster.isCastingNow() || caster.isCastingSimultaneouslyNow(), skillId, state, focusId, windowMs, deadline, System.currentTimeMillis());
	}

	/**
	 * The decision behind {@link #expect(Creature, int, PlayState, int, int, long)}, with the caster reduced to its id and
	 * whether it is casting, so it can be tested without a live character.
	 * @return whether a watch was armed
	 */
	static boolean expect(int casterId, boolean casting, int skillId, PlayState state, int focusId, int windowMs, long deadline, long now)
	{
		if (casting)
		{
			return false; // never replace the watch of a cast in flight: this attempt can only end BUSY
		}
		if (!WATCHES.isEmpty())
		{
			WATCHES.values().removeIf(watch -> watch.deadline() < now);
		}
		WATCHES.put(casterId, new Watch(skillId, state, focusId, windowMs, deadline));
		return true;
	}

	/** Disarms the watch this attempt armed when its cast was not launched. */
	public static void cancel(Creature caster)
	{
		cancel(caster.getObjectId());
	}

	static void cancel(int casterId)
	{
		WATCHES.remove(casterId);
	}

	/**
	 * Drops the caster's watch once it is no longer casting: a timed cast goes off at its hit time while the casting flag is
	 * still set, so a watch still armed after the flag cleared belongs to an interrupted cast.
	 * @param caster the phantom, checked on each combat tick before a new cast is armed
	 */
	public static void settle(Creature caster)
	{
		if (!WATCHES.isEmpty() && !caster.isCastingNow() && !caster.isCastingSimultaneouslyNow())
		{
			WATCHES.remove(caster.getObjectId());
		}
	}

	/** @return how many watches are armed (diagnostics and tests) */
	public static int armed()
	{
		return WATCHES.size();
	}

	/**
	 * Core hook, {@code Creature.callSkill}: the skill was released and its effects are being applied. Cheap when nothing is watched.
	 * @param caster who cast it
	 * @param skill what went off
	 */
	public static void wentOff(Creature caster, Skill skill)
	{
		if (WATCHES.isEmpty() || (skill == null))
		{
			return;
		}
		wentOff(caster.getObjectId(), skill.getId(), System.currentTimeMillis());
	}

	static void wentOff(int casterId, int skillId, long now)
	{
		final Watch watch = WATCHES.get(casterId);
		if ((watch == null) || (watch.skillId() != skillId))
		{
			return;
		}
		WATCHES.remove(casterId, watch);
		if (now <= watch.deadline())
		{
			PhantomPlaystyleEngine.startAttackWindow(watch.state(), watch.focusId(), watch.windowMs(), now);
		}
	}
}
