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

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

import org.l2jmobius.gameserver.data.sql.CrestTable;
import org.l2jmobius.gameserver.model.actor.Player;

/**
 * Answers each fixed (bot clan) crest request once per player. The client asks for the same crest dozens of times in
 * a burst while phantoms spawn, and every answer makes it rebuild that crest's texture - with other crests arriving
 * in between, that race damaged different crests on every run. Real player-clan crests are never filtered.
 */
public final class CrestSendTracker
{
	/** Repeat requests inside this window are ignored; after it a resend is allowed so a lost crest can recover. */
	private static final long WINDOW_MS = 60_000;
	private static final Map<Player, Map<Long, Long>> SENT = Collections.synchronizedMap(new WeakHashMap<>());
	
	private CrestSendTracker()
	{
	}
	
	/**
	 * @param player the requesting player
	 * @param kind 1 = pledge, 3 = ally
	 * @param crestId the requested crest id
	 * @return {@code true} if the crest should be sent now.
	 */
	public static boolean shouldSend(Player player, int kind, int crestId)
	{
		if (!CrestTable.getInstance().isFixedCrest(crestId))
		{
			return true;
		}
		final long key = (((long) kind) << 32) | (crestId & 0xFFFFFFFFL);
		final long now = System.currentTimeMillis();
		final boolean send;
		synchronized (SENT)
		{
			final Map<Long, Long> perPlayer = SENT.computeIfAbsent(player, p -> new HashMap<>());
			final Long last = perPlayer.get(key);
			send = (last == null) || ((now - last) > WINDOW_MS);
			if (send)
			{
				perPlayer.put(key, now);
			}
		}
		return send;
	}
}
