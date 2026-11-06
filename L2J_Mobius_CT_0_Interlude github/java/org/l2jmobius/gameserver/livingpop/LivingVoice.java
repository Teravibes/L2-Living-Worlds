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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.l2jmobius.gameserver.livingpop.Relationships.Line;
import org.l2jmobius.gameserver.livingpop.Relationships.Memory;

/**
 * How a living bot talks to one player (FPC-413, Living Relationships phase 3). Java does the thinking so a small local
 * model has little to get wrong: the bot's feelings become one mood word, its traits a few style words, its memory one
 * plain fact, and only the last few whisper lines are sent. The big moments (the player killed it, raised it, partied
 * with it) get a fixed opening line here, which works with the brain off. Pure: no game classes.
 */
public final class LivingVoice
{
	private LivingVoice()
	{
	}

	/** How the bot feels about the player, as one word for the prompt. */
	public enum Mood
	{
		NEW,
		NEUTRAL,
		FRIENDLY,
		COLD,
		HOSTILE;

		public String word()
		{
			return name().toLowerCase();
		}
	}

	/** Whisper lines sent with a short prompt (the default, for local models). */
	static final int SHORT_LINES = 4;
	/** Resentment at or above this makes the bot hostile; at or above {@link #COLD_RESENT} cold. */
	static final int HOSTILE_RESENT = 30; // one kill
	static final int COLD_RESENT = 15; // one attack
	/** Trust or familiarity at or above these make it friendly. */
	static final int FRIENDLY_TRUST = 65;
	static final int FRIENDLY_FAMILIARITY = 25;
	/** A trait at or above this counts as high, at or below {@link #LOW_TRAIT} as low (traits sit near 50 for most bots). */
	static final int HIGH_TRAIT = 62;
	static final int LOW_TRAIT = 38;

	private static final long MINUTE = 60_000L;
	private static final long HOUR = 60L * MINUTE;
	private static final long DAY = 24L * HOUR;

	/**
	 * @param memory what the bot remembers about the player, or null
	 * @return how it feels about them
	 */
	public static Mood mood(Memory memory)
	{
		if ((memory == null) || ((memory.met() == 0) && (memory.parties() == 0) && (memory.attacks() == 0) && (memory.kills() == 0) && (memory.resurrections() == 0) && (memory.heard() == 0)))
		{
			return Mood.NEW;
		}
		if (memory.resentment() >= HOSTILE_RESENT)
		{
			return Mood.HOSTILE;
		}
		if (memory.resentment() >= COLD_RESENT)
		{
			return Mood.COLD;
		}
		if ((memory.trust() >= FRIENDLY_TRUST) || (memory.familiarity() >= FRIENDLY_FAMILIARITY))
		{
			return Mood.FRIENDLY;
		}
		return Mood.NEUTRAL;
	}

	/**
	 * @param traits the bot's personality, or null
	 * @return two or three plain style words for the prompt (for example "chatty, warm, blunt")
	 */
	public static String style(BotTraits traits)
	{
		if (traits == null)
		{
			return "casual";
		}
		final List<String> words = new ArrayList<>();
		if (traits.sociability() >= HIGH_TRAIT)
		{
			words.add("chatty");
			words.add("warm");
		}
		else if (traits.sociability() <= LOW_TRAIT)
		{
			words.add("quiet");
			words.add("short answers");
		}
		else
		{
			words.add("casual");
		}
		if (traits.aggression() >= HIGH_TRAIT)
		{
			words.add("blunt");
		}
		else if (traits.aggression() <= LOW_TRAIT)
		{
			words.add("polite");
		}
		if (traits.ambition() >= HIGH_TRAIT)
		{
			words.add("always talks about leveling and gear");
		}
		else if (traits.loyalty() >= HIGH_TRAIT)
		{
			words.add("loyal to friends");
		}
		return String.join(", ", words.subList(0, Math.min(3, words.size())));
	}

	/**
	 * @param ms a time span
	 * @return it the way a player says it ("just now", "20 minutes ago", "3 hours ago", "2 days ago")
	 */
	static String ago(long ms)
	{
		if (ms < (2 * MINUTE))
		{
			return "just now";
		}
		if (ms < HOUR)
		{
			return (ms / MINUTE) + " minutes ago";
		}
		if (ms < (2 * HOUR))
		{
			return "an hour ago";
		}
		if (ms < DAY)
		{
			return (ms / HOUR) + " hours ago";
		}
		if (ms < (2 * DAY))
		{
			return "yesterday";
		}
		return (ms / DAY) + " days ago";
	}

	/**
	 * @param now the time (real clock)
	 * @param at when it happened, or 0 when unknown (a record saved before the time was kept)
	 * @return ", last 2 days ago", or nothing when the time is unknown
	 */
	private static String last(long now, long at)
	{
		return (at > 0L) ? (", last " + ago(now - at)) : "";
	}

	private static String times(int count)
	{
		return (count == 1) ? "once" : (count == 2) ? "twice" : (count + " times");
	}

	/**
	 * The one thing the bot remembers that matters most, as a plain line: a kill first, then a resurrection, a fight, the
	 * parties, and the chats.
	 * @param memory what the bot remembers about the player, or null
	 * @param now the time (real clock)
	 * @return the fact, never empty
	 */
	public static String fact(Memory memory, long now)
	{
		if (memory == null)
		{
			return "you have never talked to this player before";
		}
		if (memory.kills() > 0)
		{
			return "this player killed you " + times(memory.kills()) + last(now, memory.killAt());
		}
		if (memory.resurrections() > 0)
		{
			return "this player resurrected you " + times(memory.resurrections()) + last(now, memory.resAt());
		}
		if ((memory.attacks() > 0) && (memory.resentment() > 0))
		{
			return "this player attacked you " + times(memory.attacks()) + last(now, memory.attackAt());
		}
		if (memory.parties() > 0)
		{
			return "you partied with this player " + times(memory.parties()) + last(now, memory.lastPartyAt());
		}
		final String heard = heardFact(memory);
		if (memory.met() > 0)
		{
			return "you chatted with this player " + times(memory.met()) + " before" + ((heard != null) ? (", and " + heard) : ", nothing more");
		}
		return (heard != null) ? (heard + ", but you never talked to them yourself") : "you have never talked to this player before";
	}

	/**
	 * @param memory what the bot remembers about a player
	 * @return what a clanmate told it about them (FPC-416), or null
	 */
	static String heardFact(Memory memory)
	{
		if ((memory == null) || (memory.heard() == 0) || (memory.heardKind() == null))
		{
			return null;
		}
		final String from = (memory.heardFrom() == null) ? "a clanmate" : ("your clanmate " + memory.heardFrom());
		switch (memory.heardKind())
		{
			case "killer":
				return from + " told you this player kills people";
			case "helper":
				return from + " told you this player raises and buffs people";
			case "partner":
				return from + " told you this player is good to party with";
			default:
				return null;
		}
	}

	/**
	 * Every fact, for a long prompt (cloud models): the counts the short prompt leaves out.
	 * @param memory what the bot remembers about the player, or null
	 * @param now the time (real clock)
	 * @return the facts, one per entry
	 */
	public static List<String> facts(Memory memory, long now)
	{
		final List<String> facts = new ArrayList<>();
		if (memory == null)
		{
			facts.add(fact(null, now));
			return facts;
		}
		if (memory.met() > 0)
		{
			facts.add("you met this player " + times(memory.met()));
		}
		if (memory.parties() > 0)
		{
			facts.add("you partied " + times(memory.parties()) + ", about " + Math.max(1L, memory.partyMs() / MINUTE) + " minutes together in all" + last(now, memory.lastPartyAt()));
		}
		if (memory.attacks() > 0)
		{
			facts.add("this player attacked you " + times(memory.attacks()) + last(now, memory.attackAt()));
		}
		if (memory.kills() > 0)
		{
			facts.add("this player killed you " + times(memory.kills()) + last(now, memory.killAt()));
		}
		if (memory.resurrections() > 0)
		{
			facts.add("this player resurrected you " + times(memory.resurrections()) + last(now, memory.resAt()));
		}
		final String heard = heardFact(memory);
		if (heard != null)
		{
			facts.add(heard);
		}
		if (facts.isEmpty())
		{
			facts.add(fact(memory, now));
		}
		return facts;
	}

	private static String pick(Random random, String... lines)
	{
		return lines[random.nextInt(lines.length)];
	}

	/**
	 * The fixed line for a big moment the bot has not talked about yet with this player, said before it answers.
	 * @param memory what the bot remembers about the player
	 * @param traits the bot's personality, or null
	 * @param random the dice
	 * @return the line, or null when there is no such moment
	 */
	public static String momentLine(Memory memory, BotTraits traits, Random random)
	{
		if ((memory == null) || (memory.moment() == null))
		{
			return null;
		}
		final boolean blunt = (traits != null) && (traits.aggression() >= HIGH_TRAIT);
		final boolean warm = (traits != null) && (traits.sociability() >= HIGH_TRAIT);
		switch (memory.moment())
		{
			case KILLED:
				return blunt ? pick(random, "you again. you killed me", "oh look, its the guy who killed me", "u got some nerve pming me after killing me") : pick(random, "you killed me...", "hm, you're the one who killed me", "not happy about that kill btw");
			case ATTACKED:
				return blunt ? pick(random, "why did u attack me", "you hit me earlier, what was that") : pick(random, "you attacked me earlier...", "hey, why'd you hit me?");
			case RESURRECTED:
				return warm ? pick(random, "ty so much for the res!", "hey thx for the res earlier <3", "you saved me with that res, ty") : pick(random, "ty for the res", "thx for the res", "ty for the rez btw");
			case PARTIED:
				return warm ? pick(random, "that was a fun party, ty!", "gg on that party earlier", "nice pt earlier, we should go again") : pick(random, "gg", "gg, nice pt", "ty for the pt");
			default:
				return null;
		}
	}

	/**
	 * The opening line for a big moment, from the line bank (FPC-416) when it has one that fits the bot, else the few built
	 * in lines.
	 * @param lines the line bank
	 * @param player the player's name
	 * @param now the time (real clock)
	 * @return the line, or null when there is no such moment
	 */
	public static String momentLine(Memory memory, BotTraits traits, Random random, LivingLines lines, String player, long now)
	{
		if ((memory == null) || (memory.moment() == null))
		{
			return null;
		}
		if (lines != null)
		{
			final String line = lines.pick("moment." + memory.moment().name().toLowerCase(), traits, Map.of("player", (player == null) ? "" : player, "ago", ago(now - memory.momentAt())), random, now);
			if (line != null)
			{
				return line;
			}
		}
		return momentLine(memory, traits, random);
	}

	/**
	 * What the bot says when the brain is off or its line was dropped, from the line bank (FPC-416) when it has one, else
	 * the few built in lines.
	 */
	public static String fallback(Mood mood, BotTraits traits, Random random, LivingLines lines, String player, long now)
	{
		if (lines != null)
		{
			final String line = lines.pick("mood." + mood.word(), traits, Map.of("player", (player == null) ? "" : player), random, now);
			if (line != null)
			{
				return line;
			}
		}
		return fallback(mood, random);
	}

	/**
	 * What the bot says when the brain is off or its line was dropped, in its mood.
	 * @param mood how it feels about the player
	 * @param random the dice
	 * @return a short line
	 */
	public static String fallback(Mood mood, Random random)
	{
		switch (mood)
		{
			case HOSTILE:
				return pick(random, "what", "leave me alone", "no");
			case COLD:
				return pick(random, "what do u want", "hm?", "yeah?");
			case FRIENDLY:
				return pick(random, "hey! sec, busy rn", "yo, gimme a sec", "hey :)");
			default:
				return pick(random, "sec, busy", "?", "hm?");
		}
	}

	/**
	 * The memory sent to the brain with a whisper, as one JSON object (the caller URL-encodes it into a header).
	 * @param memory what the bot remembers about the player, or null
	 * @param traits the bot's personality, or null
	 * @param now the time (real clock)
	 * @param full whether to send every fact and all saved lines (cloud models) instead of one fact and the last few
	 * @param said a moment line the bot already sent before this answer, or null
	 * @return the JSON
	 */
	public static String toJson(Memory memory, BotTraits traits, long now, boolean full, String said)
	{
		return toJson(memory, traits, now, full, said, null);
	}

	/**
	 * As above, with the bot's player profile (FPC-416): who the person playing it is, so it talks like them.
	 * @param profile the profile, or null
	 */
	public static String toJson(Memory memory, BotTraits traits, long now, boolean full, String said, String profile)
	{
		final StringBuilder sb = new StringBuilder("{");
		sb.append("\"mood\":").append(Relationships.quote(mood(memory).word()));
		sb.append(",\"style\":").append(Relationships.quote(style(traits)));
		sb.append(",\"fact\":").append(Relationships.quote(fact(memory, now)));
		sb.append(",\"full\":").append(full);
		sb.append(",\"met\":").append((memory == null) ? 0 : memory.met());
		sb.append(",\"parties\":").append((memory == null) ? 0 : memory.parties());
		sb.append(",\"kills\":").append((memory == null) ? 0 : memory.kills());
		if (full)
		{
			sb.append(",\"facts\":[");
			final List<String> facts = facts(memory, now);
			for (int i = 0; i < facts.size(); i++)
			{
				sb.append((i == 0) ? "" : ",").append(Relationships.quote(facts.get(i)));
			}
			sb.append(']');
		}
		if ((said != null) && !said.isBlank())
		{
			sb.append(",\"said\":").append(Relationships.quote(said));
		}
		if ((profile != null) && !profile.isBlank())
		{
			sb.append(",\"profile\":").append(Relationships.quote(profile));
		}
		sb.append(",\"lines\":[");
		final List<Line> lines = (memory == null) ? List.of() : memory.lines();
		final int from = full ? 0 : Math.max(0, lines.size() - SHORT_LINES);
		for (int i = from; i < lines.size(); i++)
		{
			final Line line = lines.get(i);
			sb.append((i == from) ? "" : ",").append("{\"me\":").append(line.fromBot()).append(",\"text\":").append(Relationships.quote(line.text())).append('}');
		}
		return sb.append("]}").toString();
	}
}
