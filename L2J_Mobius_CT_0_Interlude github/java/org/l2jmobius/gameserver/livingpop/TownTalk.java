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

/**
 * Town conversations (hot hunting 2.0 phase 4, FPC-718): two idle hot living bots near each other in town now and then talk a few
 * lines in normal chat. This holds the rules: the settings, each bot's mood, what the two talk about, and how likely a bot is to
 * start. Pure: no game classes.
 */
public final class TownTalk
{
	private TownTalk()
	{
	}

	/**
	 * @param enabled module.ini TownTalk
	 * @param chancePercent the chance a minute that an idle, middling bot starts a talk with a bot near it (module.ini TownTalkChancePercent)
	 * @param pairCooldownMs the least time before the same two talk again
	 * @param botCooldownMs the least time before a bot talks again
	 * @param townGapMs the least time between two talks starting in one town (one talk at a time in a town)
	 */
	public record Settings(boolean enabled, double chancePercent, long pairCooldownMs, long botCooldownMs, long townGapMs)
	{
	}

	public static final Settings OFF = new Settings(false, 10, 90_000L, 180_000L, 30_000L);

	/** How close two bots stand to talk. */
	public static final double TALK_RANGE = 300;
	/** A talk is said only when a real player is this near one of the two. */
	public static final double SEEN_RANGE = 1500;
	/** How long a level up, death or drop stays something to talk about (real time). */
	public static final long NEWS_MS = 2L * 60L * 60_000L;
	/** A bot that died this recently keeps to itself. */
	public static final long SULK_MS = 15L * 60_000L;

	public enum Mood
	{
		CALM(1.0),
		FOCUSED(0.6),
		SOCIABLE(1.8),
		RESTLESS(0.8),
		TIRED(0.4),
		GUARDED(0.15);

		private final double _weight;

		Mood(double weight)
		{
			_weight = weight;
		}

		/** @return how much likelier than a calm bot it is to start a talk */
		public double weight()
		{
			return _weight;
		}
	}

	public enum Topic
	{
		LEVELUP("levelup"),
		DROP("drop"),
		DEATH("death"),
		CLAN("clan"),
		ZONE("zone"),
		SMALL("small");

		private final String _file;

		Topic(String file)
		{
			_file = file;
		}

		/** @return the opener's lines */
		public String open()
		{
			return "talk.open." + _file;
		}

		/** @return the answer's lines */
		public String reply()
		{
			return "talk.reply." + _file;
		}

		/** @return the topic's name for the brain */
		public String word()
		{
			return _file;
		}
	}

	/** The goodbye's lines. */
	public static final String CLOSE = "talk.close";

	/**
	 * What happened to a bot lately, for its talk: watched from its row every pass (a level up, a death) and from its own pickups
	 * (a good drop while hunting hot).
	 * @param level its level when last seen, 0 before it is first seen
	 * @param deaths its death count when last seen, -1 before it is first seen
	 */
	public record News(int level, int deaths, long levelUpAt, long diedAt, String diedZone, long dropAt, String dropItem)
	{
		public static final News NONE = new News(0, -1, 0L, 0L, null, 0L, null);

		/** @return the news after seeing the bot's row now */
		public News seen(int levelNow, int deathsNow, String zoneNow, long now)
		{
			final long up = ((level > 0) && (levelNow > level)) ? now : levelUpAt;
			final boolean died = (deaths >= 0) && (deathsNow > deaths);
			return new News(levelNow, deathsNow, up, died ? now : diedAt, died ? zoneNow : diedZone, dropAt, dropItem);
		}

		/** @return the news with a good drop picked up now */
		public News dropped(String item, long now)
		{
			return new News(level, deaths, levelUpAt, diedAt, diedZone, now, item);
		}
	}

	/**
	 * @param sociability, aggression, ambition its traits (0 to 100)
	 * @param afk whether it is away from its keyboard in town
	 * @param sinceDeathMs how long ago it died, or a negative number when it has not died lately
	 * @return its mood: a bot just killed keeps to itself, an AFK one is tired, else its strongest trait
	 */
	public static Mood mood(int sociability, int aggression, int ambition, boolean afk, long sinceDeathMs)
	{
		if ((sinceDeathMs >= 0) && (sinceDeathMs < SULK_MS))
		{
			return Mood.GUARDED;
		}
		if (afk)
		{
			return Mood.TIRED;
		}
		if (sociability <= LivingChatter.QUIET_SOCIABILITY)
		{
			return Mood.GUARDED;
		}
		if (sociability >= 70)
		{
			return Mood.SOCIABLE;
		}
		if (aggression >= 70)
		{
			return Mood.RESTLESS;
		}
		if (ambition >= 70)
		{
			return Mood.FOCUSED;
		}
		return Mood.CALM;
	}

	/**
	 * @param chancePercent the chance a minute for a calm bot
	 * @param mood its mood
	 * @param passMs how long one pass covers
	 * @return the chance that it starts a talk on this pass
	 */
	public static double startChance(double chancePercent, Mood mood, long passMs)
	{
		final double perMinute = Math.max(0, Math.min(100, chancePercent * mood.weight())) / 100.0;
		// The same chance a minute whatever the pass length: 1 - (1 - p) ^ (pass / minute).
		return 1.0 - Math.pow(1.0 - Math.min(0.999, perMinute), Math.max(0, passMs) / 60_000.0);
	}

	/**
	 * What two bots talk about: the starter's own news first (a level up, a drop, a death within {@link #NEWS_MS}), then a clan they
	 * share, then a ground they both hunt, else small talk.
	 * @param starter the news of the one who starts
	 * @param sameClan whether both are in the same clan
	 * @param sameZone whether both hunt the same ground
	 * @param now the time now
	 * @return the topic
	 */
	public static Topic topic(News starter, boolean sameClan, boolean sameZone, long now)
	{
		if ((starter.levelUpAt() > 0) && ((now - starter.levelUpAt()) < NEWS_MS))
		{
			return Topic.LEVELUP;
		}
		if ((starter.dropAt() > 0) && (starter.dropItem() != null) && ((now - starter.dropAt()) < NEWS_MS))
		{
			return Topic.DROP;
		}
		if ((starter.diedAt() > 0) && ((now - starter.diedAt()) < NEWS_MS))
		{
			return Topic.DEATH;
		}
		if (sameClan)
		{
			return Topic.CLAN;
		}
		return sameZone ? Topic.ZONE : Topic.SMALL;
	}

	/**
	 * @param a one bot's id
	 * @param b the other's
	 * @return the same key whichever starts
	 */
	public static String pairKey(long a, long b)
	{
		return (a < b) ? (a + ":" + b) : (b + ":" + a);
	}

	/**
	 * @param referencePrice the item's reference price
	 * @param stackable whether it stacks (materials, shots, potions)
	 * @param adena whether it is adena
	 * @return whether picking it up is worth telling someone about: a piece of gear worth at least 5k, or anything worth at least 30k
	 */
	public static boolean goodDrop(long referencePrice, boolean stackable, boolean adena)
	{
		return !adena && ((!stackable && (referencePrice >= 5_000L)) || (referencePrice >= 30_000L));
	}
}
