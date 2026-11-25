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

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLTransactionRollbackException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.PlayerConfig;

/**
 * Recommendations (/evaluate) by cold bots, and to cold bots, written to the characters table with the server's own rules
 * ({@link RecommendRules#dailyReset}, {@link RecommendRules#mayGive}): rec_left credits of 3, 6 or 9 by level that reset
 * once a day at 13:00, once per target per day (character_recommends), 255 received at most. The row in the database is
 * the only record of a cold bot's credits, so they can never pass the server's allowance. The write runs only while
 * neither bot is hot, going hot or orphaned, under both bots' locks ({@link HotColdHandoff#whileCold}), so a cold to hot
 * load never reads old counts or writes over this one.
 * shortcut: the credit tier uses the bot row's level, not characters.level (cold progress is saved only to the row; the character's level is set when it spawns); upgrade if the two ever drift visibly.
 * shortcut: a cold bot whose character was never created (charId 0) neither gives nor receives; upgrade when rows get their character at creation.
 */
final class OfflineRecommends
{
	private static final Logger LOGGER = Logger.getLogger(OfflineRecommends.class.getName());
	/** Bot row id to when it next looks for a partner to recommend (real time); the first look comes one interval after it is first seen. */
	// shortcut: never pruned (one small entry per bot ever seen, a few thousand at most); prune when bots can be deleted at run time.
	private static final Map<Long, Long> NEXT = new ConcurrentHashMap<>();
	/**
	 * Every recommendation write of this class runs under this lock, one at a time. The pass hands each bot to the pool, so many
	 * ran at once, and two of them (a giver clearing its list at the daily reset and adding to it, or A and B recommending each other)
	 * locked the same rows in opposite order: MySQL killed one as a deadlock (FPC-526).
	 */
	private static final Object WRITE_LOCK = new Object();
	/** How many times a write is tried when the database still picks it as a deadlock victim (a stock save of the same rows). */
	private static final int WRITE_TRIES = 2;

	private OfflineRecommends()
	{
	}

	/**
	 * Gives each cold bot that is due its look: it recommends one cold partner of the last day, if the server's counts allow.
	 * @param bots the population
	 * @param handoff the hot and cold bookkeeping
	 */
	static void pass(Collection<ColdBot> bots, HotColdHandoff handoff)
	{
		if (!BotRecommends.enabled())
		{
			return;
		}
		final long now = LivingClock.now(); // the daily reset at 13:00 and the day of partying are the simulation's, at any speed
		for (ColdBot bot : bots)
		{
			if (bot.isHotLock() || (bot.getCharId() <= 0) || (bot.getLevel() < RecommendRules.MIN_LEVEL) || bot.getPartners().isEmpty())
			{
				continue;
			}
			final Long due = NEXT.get(bot.getId());
			if ((due != null) && (now < due))
			{
				continue;
			}
			NEXT.put(bot.getId(), now + RecommendRules.nextCheckMs(ThreadLocalRandom.current()));
			if (due != null)
			{
				if (LivingClock.speed() > 1)
				{
					// FPC-552: above speed 1 the resolver holds the bot it resolves while it reads its party members, so a pool thread holding two bots
					// (whileCold, lowest id first) could wait on it while it waits on them. On the resolver thread, which runs this pass, no other
					// resolve is in flight.
					recommend(bot, handoff, now);
				}
				else
				{
					ThreadPool.execute(() -> recommend(bot, handoff, now)); // the locked database writes stay off the party pass (at 1x the resolver holds no bot)
				}
			}
		}
	}

	private static void recommend(ColdBot bot, HotColdHandoff handoff, long now)
	{
		final List<ColdBot> partners = new ArrayList<>();
		final List<RecommendRules.Candidate> candidates = new ArrayList<>();
		for (PartyHistory.Partner partner : bot.getPartners().partners())
		{
			final ColdBot other = handoff.botById(partner.botId());
			if ((other != null) && (other != bot) && (other.getCharId() > 0))
			{
				partners.add(other);
				candidates.add(new RecommendRules.Candidate(false, partner.lastAt(), true, 0)); // the history stamps and now are both LivingClock time; the counts are checked in the database
			}
		}
		final int pick = RecommendRules.pick(candidates, now, bot.getLevel(), 1, ThreadLocalRandom.current());
		if (pick < 0)
		{
			return;
		}
		final ColdBot target = partners.get(pick);
		if (handoff.whileCold(bot, target, () -> give(bot, target, now)))
		{
			final long at = LivingClock.now();
			bot.getDecisions().add(at, null, "Recommended " + target.getName() + ", its party partner");
			target.getDecisions().add(at, null, "Was recommended by " + bot.getName());
		}
	}

	/**
	 * @return whether the recommendation was written: giver's credit spent and the pair recorded, target's count raised (one transaction)
	 */
	private static boolean give(ColdBot giver, ColdBot target, long now)
	{
		synchronized (WRITE_LOCK)
		{
			for (int attempt = 1;; attempt++)
			{
				try (Connection con = DatabaseFactory.getConnection())
				{
					con.setAutoCommit(false);
					try
					{
						final boolean written = write(con, giver, target, now);
						con.commit();
						return written;
					}
					catch (Exception e)
					{
						con.rollback();
						throw e;
					}
				}
				catch (SQLTransactionRollbackException e)
				{
					if (attempt < WRITE_TRIES)
					{
						continue; // rolled back whole: the next try starts from the rows as they are now
					}
					LOGGER.warning("OfflineRecommends: " + giver.getName() + " could not recommend " + target.getName() + " (the database was busy with the same rows): " + e.getMessage());
					return false;
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "OfflineRecommends: " + giver.getName() + " could not recommend " + target.getName() + ": " + e.getMessage(), e);
					return false;
				}
			}
		}
	}

	/**
	 * @return how far the sim clock is ahead of real time for the stock-read database columns: the saved offset at speed 1 (constant, so a stamp converts both ways),
	 *         none above it (nothing reads them then, and the offset moves with every step)
	 * shortcut: a stamp written above 1x stays on the sim clock, so at 1x the stock code and this read see it the offset later; upgrade by converting at the switch back to 1x
	 */
	static long stockOffset()
	{
		return (LivingClock.speed() == 1) ? LivingClock.offset() : 0L;
	}

	private static boolean write(Connection con, ColdBot giver, ColdBot target, long now) throws Exception
	{
		final int giverId = (int) giver.getCharId();
		final int targetId = (int) target.getCharId();
		int have;
		int left;
		long last;
		try (PreparedStatement ps = con.prepareStatement("SELECT rec_have,rec_left,last_recom_date FROM characters WHERE charId=?"))
		{
			ps.setInt(1, giverId);
			try (ResultSet rs = ps.executeQuery())
			{
				if (!rs.next())
				{
					return false;
				}
				have = rs.getInt(1);
				left = rs.getInt(2);
				last = (rs.getLong(3) > 0L) ? (rs.getLong(3) + stockOffset()) : 0L; // the stock column is real time: the sim reads it on its clock
			}
		}
		int targetHave;
		try (PreparedStatement ps = con.prepareStatement("SELECT rec_have FROM characters WHERE charId=?"))
		{
			ps.setInt(1, targetId);
			try (ResultSet rs = ps.executeQuery())
			{
				if (!rs.next())
				{
					return false;
				}
				targetHave = rs.getInt(1);
			}
		}
		final RecommendRules.Credits credits = RecommendRules.dailyReset(giver.getLevel(), have, left, last, now, ZoneId.systemDefault());
		boolean already = false;
		if (!PlayerConfig.ALT_RECOMMEND)
		{
			if (credits.reset())
			{
				try (PreparedStatement ps = con.prepareStatement("DELETE FROM character_recommends WHERE charId=?"))
				{
					ps.setInt(1, giverId);
					ps.execute();
				}
			}
			else
			{
				try (PreparedStatement ps = con.prepareStatement("SELECT 1 FROM character_recommends WHERE charId=? AND target_id=?"))
				{
					ps.setInt(1, giverId);
					ps.setInt(2, targetId);
					try (ResultSet rs = ps.executeQuery())
					{
						already = rs.next();
					}
				}
			}
		}
		final boolean give = RecommendRules.mayGive(giver.getLevel(), credits, already, PlayerConfig.ALT_RECOMMEND, targetHave);
		try (PreparedStatement ps = con.prepareStatement("UPDATE characters SET rec_have=?,rec_left=?,last_recom_date=? WHERE charId=?"))
		{
			ps.setInt(1, credits.have());
			ps.setInt(2, credits.left() - (give ? 1 : 0));
			ps.setLong(3, credits.lastUpdate() - stockOffset()); // and writes it back in real time, for the stock code that checks a bot gone hot
			ps.setInt(4, giverId);
			ps.execute(); // a reset is saved even when nothing is given, as the server saves it on load
		}
		if (!give)
		{
			return false;
		}
		if (!raise(con, targetId))
		{
			throw new IllegalStateException("target at the cap"); // rolls the credit back
		}
		if (!PlayerConfig.ALT_RECOMMEND)
		{
			try (PreparedStatement ps = con.prepareStatement("INSERT INTO character_recommends (charId,target_id) VALUES (?,?)"))
			{
				ps.setInt(1, giverId);
				ps.setInt(2, targetId);
				ps.execute();
			}
		}
		return true;
	}

	/** @return whether the target's received count was raised by one (not past 255) */
	private static boolean raise(Connection con, int targetId) throws Exception
	{
		try (PreparedStatement ps = con.prepareStatement("UPDATE characters SET rec_have=rec_have+1 WHERE charId=? AND rec_have<?"))
		{
			ps.setInt(1, targetId);
			ps.setInt(2, RecommendRules.MAX_HAVE);
			return ps.executeUpdate() == 1;
		}
	}

	/**
	 * A hot bot recommends a cold partner: raises the target's count and records the pair (giver, target) in one transaction
	 * while the target is cold. The caller updates the giver's live character (credit spent, target remembered) only when this
	 * returns true, so a failed write leaves both sides as they were.
	 * @param handoff the hot and cold bookkeeping
	 * @param giverId the giving character's id
	 * @param target the cold partner
	 * @return whether both writes were committed
	 */
	static boolean receive(HotColdHandoff handoff, int giverId, ColdBot target)
	{
		return handoff.whileCold(target, null, () ->
		{
			synchronized (WRITE_LOCK)
			{
				for (int attempt = 1;; attempt++)
				{
					try (Connection con = DatabaseFactory.getConnection())
					{
						con.setAutoCommit(false);
						try
						{
							if (!raise(con, (int) target.getCharId()))
							{
								con.rollback();
								return false; // at the cap: nothing written
							}
							if (!PlayerConfig.ALT_RECOMMEND)
							{
								try (PreparedStatement ps = con.prepareStatement("INSERT INTO character_recommends (charId,target_id) VALUES (?,?)"))
								{
									ps.setInt(1, giverId);
									ps.setInt(2, (int) target.getCharId());
									ps.execute();
								}
							}
							con.commit();
							return true;
						}
						catch (Exception e)
						{
							con.rollback();
							throw e;
						}
					}
					catch (SQLTransactionRollbackException e)
					{
						if (attempt < WRITE_TRIES)
						{
							continue;
						}
						LOGGER.warning("OfflineRecommends: could not count a recommendation for " + target.getName() + " (the database was busy with the same rows): " + e.getMessage());
						return false;
					}
					catch (Exception e)
					{
						LOGGER.log(Level.WARNING, "OfflineRecommends: could not count a recommendation for " + target.getName() + ": " + e.getMessage(), e);
						return false;
					}
				}
			}
		});
	}
}
