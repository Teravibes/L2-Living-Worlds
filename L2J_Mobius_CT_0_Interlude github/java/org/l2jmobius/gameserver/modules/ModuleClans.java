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
package org.l2jmobius.gameserver.modules;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.livingpop.ClanRules;

/**
 * Clan bots' adena on its way to their clan's warehouse, for modules (for example a page that shows how much each bot gave a player's clan).
 * <p>
 * A clan bot pays its clan a share of what it earns (the tithe). The server adds the tithes up per clan and pays them into the clan warehouse at the
 * next save. Two hooks follow that money:
 * <ul>
 * <li>{@link TitheListener}: one member's tithe, the moment it is taken from the bot (the final amount, after rounding, the bot's adena and the
 * treasury's room).</li>
 * <li>{@link DepositListener}: a payment into the warehouse, after it is saved, with each member's part of it. A deposit the warehouse could only
 * partly take (a full treasury) pays the oldest tithes first; the rest comes in a later deposit with its own id. Each deposit is told once and its id
 * is never used again, also across restarts, so a module counts each one once.</li>
 * </ul>
 * Listeners run on the thread that moved the money: keep them short and hand slow work off.
 * <p>
 * A module can also set the tithe percent for one clan ({@link #setTithePercent}). It takes effect at once, for cold and hot bots alike, and clans
 * without an override keep the server's own tithe. 0 means that clan pays no tithe. An override lasts until it is cleared or the server
 * restarts (modules are only enabled and disabled at a restart, so it never outlives the module that set it).
 */
public class ModuleClans
{
	private static final Logger LOGGER = Logger.getLogger(ModuleClans.class.getName());

	private record Registration<T>(ModuleHandles owner, T listener)
	{
	}

	private static final List<Registration<TitheListener>> TITHES = new CopyOnWriteArrayList<>();
	private static final List<Registration<DepositListener>> DEPOSITS = new CopyOnWriteArrayList<>();
	/** Makes the deposit ids: the server's start time, so ids of different runs never meet, then a count. */
	private static final long RUN = System.currentTimeMillis();
	private static final AtomicLong NEXT_DEPOSIT = new AtomicLong();
	/** Tithe percent a module set for a clan (clan id to percent); a clan not in here keeps the server's tithe. */
	private static final ConcurrentHashMap<Integer, Double> TITHE_OVERRIDES = new ConcurrentHashMap<>();

	/**
	 * One clan member's tithe.
	 * @param botId the member's id (its character's object id)
	 * @param botName its name
	 * @param clanId the clan
	 * @param adena the adena taken from it for the clan
	 */
	public record Tithe(long botId, String botName, int clanId, long adena)
	{
	}

	/**
	 * One member's part of a deposit.
	 * @param botId the member's id (0 for adena nobody is named for)
	 * @param botName its name ("" when nobody is named)
	 * @param adena the adena of its tithes this deposit paid in
	 */
	public record Share(long botId, String botName, long adena)
	{
	}

	/**
	 * A payment into a clan's warehouse.
	 * @param id this deposit's id, never used for another deposit
	 * @param clanId the clan
	 * @param adena the adena the warehouse took
	 * @param shares each member's part, adding up to {@code adena}
	 */
	public record Deposit(String id, int clanId, long adena, List<Share> shares)
	{
	}

	/** Told of each clan member's tithe. */
	public interface TitheListener
	{
		void onTithe(Tithe tithe);
	}

	/** Told of each payment into a clan warehouse. */
	public interface DepositListener
	{
		void onDeposit(Deposit deposit);
	}

	private final ModuleHandles _handles;

	ModuleClans(ModuleHandles handles)
	{
		_handles = Objects.requireNonNull(handles);
	}

	/** Listens to each clan member's tithe. */
	public void onTithe(TitheListener listener)
	{
		TITHES.add(new Registration<>(_handles, Objects.requireNonNull(listener)));
		_handles.record("clan tithe listener");
	}

	/** Listens to each payment into a clan warehouse. */
	public void onDeposit(DepositListener listener)
	{
		DEPOSITS.add(new Registration<>(_handles, Objects.requireNonNull(listener)));
		_handles.record("clan deposit listener");
	}

	/**
	 * Sets the tithe percent for one clan, a player's clan or a living clan, from now on. A value below 0 becomes 0 (no tithe) and one above
	 * {@link ClanRules#PLAYER_CLAN_TITHE_MAX} becomes that maximum.
	 * @param clanId the clan
	 * @param percent the share of a member's income it pays its clan
	 * @throws IllegalArgumentException if {@code percent} is not a number
	 */
	public void setTithePercent(int clanId, double percent)
	{
		if (Double.isNaN(percent))
		{
			throw new IllegalArgumentException("Tithe percent is not a number.");
		}
		TITHE_OVERRIDES.put(clanId, Math.max(0.0, Math.min(ClanRules.PLAYER_CLAN_TITHE_MAX, percent)));
		_handles.record("clan tithe override");
	}

	/** Takes back the tithe percent set for this clan; it pays the server's tithe again. */
	public void clearTithePercent(int clanId)
	{
		TITHE_OVERRIDES.remove(clanId);
	}

	/** @return the tithe percent a module set for this clan, or null when it has none (called by the living clans) */
	public static Double tithePercent(int clanId)
	{
		return TITHE_OVERRIDES.get(clanId);
	}

	/** Called by the living clans when a member pays its tithe. */
	public static void tithed(long botId, String botName, int clanId, long adena)
	{
		if (TITHES.isEmpty())
		{
			return;
		}
		final Tithe tithe = new Tithe(botId, botName, clanId, adena);
		for (Registration<TitheListener> registration : TITHES)
		{
			try
			{
				registration.listener().onTithe(tithe);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "Clan tithe listener from module '" + registration.owner().getModuleId() + "' failed.", e);
			}
		}
	}

	/** Called by the living clans after a payment into a clan warehouse is saved. */
	public static void deposited(int clanId, long adena, List<ClanRules.Pending.Share> paid)
	{
		if (DEPOSITS.isEmpty())
		{
			return;
		}
		final List<Share> shares = paid.stream().map(share -> new Share(share.botId(), share.botName(), share.adena())).toList();
		final Deposit deposit = new Deposit(RUN + "-" + NEXT_DEPOSIT.incrementAndGet(), clanId, adena, shares);
		for (Registration<DepositListener> registration : DEPOSITS)
		{
			try
			{
				registration.listener().onDeposit(deposit);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "Clan deposit listener from module '" + registration.owner().getModuleId() + "' failed.", e);
			}
		}
	}
}
