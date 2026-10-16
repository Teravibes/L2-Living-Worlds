/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.managers;

import java.util.Map;

/**
 * The pure rules behind the fixed (bot clan) crests, free of any game type so the standalone test lane can lock them
 * down: how a key becomes a stable id, and when a repeat crest request may be answered again.
 */
public final class CrestRules
{
	/** Fixed crest ids live in [FIXED_CREST_BASE, FIXED_CREST_BASE + FIXED_CREST_SPAN), far above any real crest id and below 65536. */
	public static final int FIXED_CREST_BASE = 40000;
	public static final int FIXED_CREST_SPAN = 20000;
	/** Repeat requests inside this window are ignored; after it a resend is allowed so a lost crest can recover. */
	public static final long RESEND_WINDOW_MS = 60_000;
	
	private CrestRules()
	{
	}
	
	/**
	 * @param key a stable name such as {@code PLEDGE:Azure_Dragon}
	 * @param owners the keys already holding an id (id to key); probing skips ids held by another key
	 * @return the id for this key, the same on every call and every boot while the same keys are registered in the same order
	 */
	public static int fixedId(String key, Map<Integer, String> owners)
	{
		int offset = Math.floorMod(key.hashCode(), FIXED_CREST_SPAN);
		while (true)
		{
			final String owner = owners.get(FIXED_CREST_BASE + offset);
			if ((owner == null) || owner.equals(key))
			{
				return FIXED_CREST_BASE + offset;
			}
			offset = (offset + 1) % FIXED_CREST_SPAN;
		}
	}
	
	/**
	 * @param sentAt one player's last-sent times, keyed by kind and crest id; updated when the answer is due
	 * @param kind 1 = pledge, 3 = ally
	 * @param crestId the requested fixed crest id
	 * @param now the current epoch-ms time
	 * @return {@code true} if the crest should be sent now
	 */
	public static boolean resendDue(Map<Long, Long> sentAt, int kind, int crestId, long now)
	{
		final long key = (((long) kind) << 32) | (crestId & 0xFFFFFFFFL);
		final Long last = sentAt.get(key);
		if ((last != null) && ((now - last) <= RESEND_WINDOW_MS))
		{
			return false;
		}
		sentAt.put(key, now);
		return true;
	}
}
