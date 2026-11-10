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
import java.util.Random;

/**
 * Living bots shout about real things that happen to them, the way players do: a raid boss their party killed, a class change,
 * a level milestone, their living clan recruiting, or looking for a party. Every name, level, class, zone and clan in a line
 * comes from the bot's real state, so a fresh world never hears about levels nobody has. Lines are fixed templates, so it all
 * works with the brain off. Pure rules: the manager gathers the {@link Facts}, sends the line and keeps the world chat budget.
 * <p>Each bot keeps what it last told the world in its {@link ShoutLog}, saved with it, so a restart neither repeats a shout
 * nor resets a cooldown.
 */
public final class LivingShouts
{
	/** What a shout is about, most important first: when the chat budget allows one shout, the lowest order wins. */
	public enum Kind
	{
		RAID,
		CLASS,
		LEVEL,
		RECRUIT,
		LFP
	}

	/** The levels a bot tells the world about: where the grade changes (D, C, B, A, S). */
	public static final int[] MILESTONES =
	{
		20,
		40,
		52,
		61,
		76
	};

	/** The level each class tier (1st, 2nd, 3rd class) opens at. */
	private static final int[] CLASS_LEVELS =
	{
		0,
		20,
		40,
		76
	};

	/** A level or class change more than this many levels old is no longer news: it is taken as told, without a shout. MANUAL value. */
	public static final int STALE_LEVELS = 2;

	/**
	 * Tuning, from module.ini.
	 * @param enabled LivingShouts
	 * @param intervalMs how often the director may send one shout (LivingShoutIntervalSeconds)
	 * @param botCooldownMs the least time between two shouts of one bot (LivingShoutBotCooldownMinutes)
	 * @param lfpCooldownMs the least time between two looking-for-party shouts of one bot (LivingShoutLfpCooldownMinutes)
	 * @param lfpWorldGapMs the least time between two looking-for-party shouts in the whole world (LivingShoutLfpWorldGapMinutes)
	 * @param recruitCooldownMs the least time between two recruiting shouts of one clan leader (LivingShoutRecruitHours)
	 * @param recruitWorldGapMs the least time between two recruiting shouts in the whole world (LivingShoutRecruitWorldGapMinutes)
	 * @param raidMaxAgeMs a raid kill not shouted within this long is dropped (LivingShoutRaidMaxMinutes)
	 * @param classChanges whether bots change class (module.ini ClassChanges): the class change shout then stands for the
	 *            20, 40 and 76 milestones, so those give one shout, not two
	 */
	public record Settings(boolean enabled, long intervalMs, long botCooldownMs, long lfpCooldownMs, long lfpWorldGapMs, long recruitCooldownMs, long recruitWorldGapMs, long raidMaxAgeMs, boolean classChanges)
	{
		/** @return the shipped defaults */
		public static Settings defaults()
		{
			return new Settings(true, 30_000L, 20L * 60_000L, 45L * 60_000L, 3L * 60_000L, 3L * 3_600_000L, 10L * 60_000L, 30L * 60_000L, true);
		}
	}

	/**
	 * What the manager knows about a bot right now.
	 * @param level its level (the live character's when hot)
	 * @param classId its class id
	 * @param classTier its class tier: 0 base, 1, 2 or 3
	 * @param toldClassTier the tier of the class it last told the world ({@link ShoutLog#classId()})
	 * @param className its class, for people ("Bishop")
	 * @param zone the zone it hunts in, or null
	 * @param lookingForParty whether it wants a party, has none and can be invited (a cold hunter)
	 * @param recruitClan the name of the living clan it leads when that clan has room, or null
	 * @param clanLevel that clan's level
	 * @param raidBossName the name of the raid boss in its {@link ShoutLog}, or null when there is none or it is unknown
	 */
	public record Facts(int level, int classId, int classTier, int toldClassTier, String className, String zone, boolean lookingForParty, String recruitClan, int clanLevel, String raidBossName)
	{
	}

	/**
	 * A shout a bot could give now.
	 * @param kind what about
	 * @param line the text
	 */
	public record Shout(Kind kind, String line)
	{
	}

	private LivingShouts()
	{
	}

	/**
	 * @param from the level the bot last told the world
	 * @param to its level now
	 * @return the highest milestone passed on the way (above from, at most to), or 0 for none
	 */
	public static int milestone(int from, int to)
	{
		int passed = 0;
		for (int level : MILESTONES)
		{
			if ((level > from) && (level <= to))
			{
				passed = level;
			}
		}
		return passed;
	}

	/**
	 * Looks at one bot: settles what is no longer news without a shout, and returns the most important shout it could give
	 * now, or null. Called for each bot on every director pass; a shout that is not sent (the chat budget is spent, or another
	 * bot had a more important one) is offered again on the next pass.
	 * @param log what it last told the world (updated here for news it passes over)
	 * @param facts the bot now
	 * @param settings the tuning
	 * @param now the time (real clock)
	 * @param worldLfpAt the last looking-for-party shout of any bot
	 * @param worldRecruitAt the last recruiting shout of any bot
	 * @param random the dice for the line's wording
	 * @return its shout, or null
	 */
	public static Shout consider(ShoutLog log, Facts facts, Settings settings, long now, long worldLfpAt, long worldRecruitAt, Random random)
	{
		synchronized (log)
		{
			if (!log.isSeen())
			{
				log.see(facts.level(), facts.classId());
				return null;
			}
			if (facts.level() < log.level())
			{
				log.setLevel(facts.level()); // a GM lowered it: start again from here
			}
			Kind kind = null;
			if (log.raidBoss() > 0)
			{
				if ((facts.raidBossName() == null) || ((now - log.raidAt()) > settings.raidMaxAgeMs()))
				{
					log.clearRaid();
				}
				else
				{
					kind = Kind.RAID;
				}
			}
			if (facts.classId() != log.classId())
			{
				final int tier = Math.max(0, Math.min(3, facts.classTier()));
				if ((tier > facts.toldClassTier()) && (tier > 0) && (facts.level() <= (CLASS_LEVELS[tier] + STALE_LEVELS)))
				{
					kind = (kind == null) ? Kind.CLASS : kind;
				}
				else
				{
					log.setClassId(facts.classId());
				}
			}
			final int milestone = milestone(log.level(), facts.level());
			final boolean classLevel = settings.classChanges() && ((milestone == 20) || (milestone == 40) || (milestone == 76));
			if ((milestone > 0) && !classLevel && (facts.level() <= (milestone + STALE_LEVELS)))
			{
				kind = (kind == null) ? Kind.LEVEL : kind;
			}
			else if (facts.level() > log.level())
			{
				log.setLevel(facts.level());
			}
			if ((kind == null) && (facts.recruitClan() != null) && ((now - log.recruitAt()) >= settings.recruitCooldownMs()) && ((now - worldRecruitAt) >= settings.recruitWorldGapMs()))
			{
				kind = Kind.RECRUIT;
			}
			if ((kind == null) && facts.lookingForParty() && ((now - log.lfpAt()) >= settings.lfpCooldownMs()) && ((now - worldLfpAt) >= settings.lfpWorldGapMs()))
			{
				kind = Kind.LFP;
			}
			if ((kind == null) || ((log.lastAt() > 0L) && ((now - log.lastAt()) < settings.botCooldownMs())))
			{
				return null;
			}
			return new Shout(kind, line(kind, facts, random));
		}
	}

	/**
	 * Records a shout that was sent: the news it told is no longer news.
	 * @param log the bot's log
	 * @param shout what it shouted
	 * @param facts the bot when it shouted
	 * @param now the time (real clock)
	 */
	public static void sent(ShoutLog log, Shout shout, Facts facts, long now)
	{
		synchronized (log)
		{
			log.shouted(shout.kind(), now);
			if ((shout.kind() == Kind.CLASS) || (shout.kind() == Kind.LEVEL))
			{
				log.setClassId(facts.classId());
				log.setLevel(Math.max(log.level(), facts.level()));
			}
		}
	}

	/**
	 * @param shouts the shouts bots could give now
	 * @param random the dice for a tie
	 * @return the most important one (a random one among equals), or null when there is none
	 */
	public static <T> T pick(List<T> shouts, java.util.function.Function<T, Shout> shoutOf, Random random)
	{
		T best = null;
		int ties = 0;
		for (T candidate : shouts)
		{
			final Kind kind = shoutOf.apply(candidate).kind();
			if ((best == null) || (kind.ordinal() < shoutOf.apply(best).kind().ordinal()))
			{
				best = candidate;
				ties = 1;
			}
			else if (kind == shoutOf.apply(best).kind())
			{
				ties++;
				if (random.nextInt(ties) == 0)
				{
					best = candidate;
				}
			}
		}
		return best;
	}

	/**
	 * @param kind what about
	 * @param facts the bot
	 * @param random the dice for the wording
	 * @return the line, in a player's casual chat style
	 */
	static String line(Kind kind, Facts facts, Random random)
	{
		final String className = facts.className();
		final int level = facts.level();
		switch (kind)
		{
			case RAID:
			{
				final String boss = facts.raidBossName();
				return pickOne(random, "gg " + boss + " down", "just killed " + boss + " with my party", boss + " down, nice run guys", "finally took down " + boss);
			}
			case CLASS:
			{
				final String nth = (facts.classTier() == 1) ? "1st" : ((facts.classTier() == 2) ? "2nd" : "3rd");
				return pickOne(random, "finally " + className + "! lvl " + level, "got my " + nth + " class, " + className + " at last", className + " now, class quest done", "class change done, " + className + " lvl " + level);
			}
			case LEVEL:
			{
				final String grade = grade(level);
				return pickOne(random, level + " finally", "dinged " + level, level + " at last, time for " + grade + " grade", "lvl " + level + " " + className + " here, slow grind but got there");
			}
			case RECRUIT:
			{
				final String clan = facts.recruitClan();
				return pickOne(random, clan + " recruiting, pm me", clan + " (clan lvl " + facts.clanLevel() + ") looking for members, pm me", "anyone want a clan? " + clan + " recruiting, pm me");
			}
			default:
			{
				final String zone = facts.zone();
				final boolean hasZone = (zone != null) && !zone.isBlank();
				return pickOne(random, "lvl " + level + " " + className + " LFP" + (hasZone ? (", " + zone) : ""), className + " " + level + " looking for party, pm me", "LF party, lvl " + level + " " + className + (hasZone ? (", around " + zone) : ""));
			}
		}
	}

	/**
	 * @param level a level
	 * @return the grade a player of that level wears: no grade below 20, then D, C, B, A, S
	 */
	public static String grade(int level)
	{
		return (level >= 76) ? "S" : ((level >= 61) ? "A" : ((level >= 52) ? "B" : ((level >= 40) ? "C" : ((level >= 20) ? "D" : "no"))));
	}

	private static String pickOne(Random random, String... lines)
	{
		return lines[random.nextInt(lines.length)];
	}
}
