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

import java.util.List;
import java.util.Map;

/**
 * Where a bot's life asks its living clan (Phase 3): what it keeps for the clan, whether an outgrown piece goes to the clan
 * warehouse, and the order a clan crafter takes wishes in. The running clans ({@code LivingClans}) put themselves here; with no
 * clans running nothing changes. It holds no game types, so the bot life and its tests stand without the game server.
 */
public final class ClanHooks
{
	/** What the running clans answer. */
	public interface Hooks
	{
		/** Adds to what a member keeps: the materials its clan's craft needs and a piece a clanmate would wear. */
		void clanKeeps(ColdBot bot, ColdLife.Context context, Map<Integer, Long> held, Map<Integer, Long> keep);

		/** @return whether the piece a member took off went to its clan warehouse for a clanmate */
		boolean giveOutgrown(ColdBot bot, int itemId, ColdLife.Context context);

		/** @return the wishes, the crafter's clanmates first */
		List<GearOrders.Order> clanmatesFirst(ColdBot crafter, List<GearOrders.Order> wishes);

		/** @return the SP a leader keeps from its trainer for its clan's next level (FPC-439) */
		default long leaderSpToKeep(ColdBot bot)
		{
			return 0L;
		}

		/** @return the name of the town of the castle this bot's clan owns when the bot leads it, else null */
		default String castleTown(ColdBot bot)
		{
			return null;
		}

		/** @return whether that castle lets a wyvern out now: no siege, and not the Dusk seal of strife (the Wyvern Manager's own refusals) */
		default boolean wyvernOpen(ColdBot bot)
		{
			return false;
		}

		/** A member got back on its feet in the town: in its clan's hall it leaves with the hall's support buffs (sets them on its row). */
		default void recovered(ColdBot bot, String town, long now)
		{
		}

		/** @return how long a member recovers in a town: shorter where its clan's hall is (the hall's regeneration) */
		default long recoverMs(ColdBot bot, String town, long baseMs)
		{
			return baseMs;
		}
	}

	private static volatile Hooks HOOKS;

	private ClanHooks()
	{
	}

	/** @param hooks the running clans, or null when they stop */
	public static void set(Hooks hooks)
	{
		HOOKS = hooks;
	}

	public static void clanKeeps(ColdBot bot, ColdLife.Context context, Map<Integer, Long> held, Map<Integer, Long> keep)
	{
		final Hooks hooks = HOOKS;
		if ((hooks != null) && (bot.getClanId() != 0L))
		{
			hooks.clanKeeps(bot, context, held, keep);
		}
	}

	public static long leaderSpToKeep(ColdBot bot)
	{
		final Hooks hooks = HOOKS;
		return ((hooks == null) || (bot.getClanId() == 0L)) ? 0L : hooks.leaderSpToKeep(bot);
	}

	/** @return the town of the castle the bot leads (its clan owns it), or null for none */
	public static String castleTown(ColdBot bot)
	{
		final Hooks hooks = HOOKS;
		return ((hooks == null) || (bot.getClanId() == 0L)) ? null : hooks.castleTown(bot);
	}

	/** @return whether the castle the bot leads lets a wyvern out now */
	public static boolean wyvernOpen(ColdBot bot)
	{
		final Hooks hooks = HOOKS;
		return (hooks != null) && (bot.getClanId() != 0L) && hooks.wyvernOpen(bot);
	}

	public static long recoverMs(ColdBot bot, String town, long baseMs)
	{
		final Hooks hooks = HOOKS;
		return ((hooks == null) || (bot.getClanId() == 0L)) ? baseMs : hooks.recoverMs(bot, town, baseMs);
	}

	public static void recovered(ColdBot bot, String town, long now)
	{
		final Hooks hooks = HOOKS;
		if ((hooks != null) && (bot.getClanId() != 0L))
		{
			hooks.recovered(bot, town, now);
		}
	}

	public static boolean giveOutgrown(ColdBot bot, int itemId, ColdLife.Context context)
	{
		final Hooks hooks = HOOKS;
		return (hooks != null) && (bot.getClanId() != 0L) && hooks.giveOutgrown(bot, itemId, context);
	}

	public static List<GearOrders.Order> clanmatesFirst(ColdBot crafter, List<GearOrders.Order> wishes)
	{
		final Hooks hooks = HOOKS;
		return ((hooks == null) || (crafter.getClanId() == 0L)) ? wishes : hooks.clanmatesFirst(crafter, wishes);
	}
}
