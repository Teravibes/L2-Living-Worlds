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

import java.util.Locale;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Free living chat in shout (FPC-415, Living Relationships phase 5, off by default): now and then a living bot says
 * something of its own on the world channel, written by the brain with its real level, class and what it is doing.
 * Sociable bots talk more, quiet ones rarely. A line that claims a level more than {@link #LEVEL_SLACK} away from the
 * speaker's, or that is a party or trade ad (the event shouts and the trade bots own those), is dropped. Pure: no game
 * classes.
 */
public final class LivingChatter
{
	private LivingChatter()
	{
	}

	/**
	 * @param enabled whether living bots chat freely in shout (module.ini LivingShoutEventsOnly = False)
	 * @param intervalMs the least time between two free chat shouts in the whole world
	 * @param botCooldownMs the least time between two free chat shouts of one bot
	 */
	public record Settings(boolean enabled, long intervalMs, long botCooldownMs)
	{
	}

	public static final Settings OFF = new Settings(false, 120_000L, 60L * 60_000L);

	/** A stated level this far from the speaker's is a lie (a level 20 saying "im lvl 40"). */
	public static final int LEVEL_SLACK = 5;
	/** Sociability at or below this never chats freely; above it the chance grows with it. */
	static final int QUIET_SOCIABILITY = 25;

	// "lvl 40", "level 40", "lv40", "40 lvl", "lvl40", "im 40", "i'm 40", "at 40 now" (up to three digits, so "level 100" counts)
	private static final Pattern LEVEL_CLAIM = Pattern.compile("\\b(?:lvl|level|lv)\\s*\\.?\\s*(\\d{1,3})\\b|\\b(\\d{1,3})\\s*(?:lvl|level|lv)\\b|\\bi'?m\\s+(?:now\\s+)?(\\d{1,3})\\b|\\bat\\s+(\\d{1,3})\\s+now\\b", Pattern.CASE_INSENSITIVE);
	// A level right before one of these words is about a mob or a place ("a level 20 mob"), not the speaker.
	/**
	 * Only the ways a player gives a level as their own: "i'm lvl 80", "i'm at lvl 80", "i'm actually lvl 80", "my lvl is 80", "my character level is
	 * 80", "my char is lvl 80", "i just hit 80", "i reached lvl 80". "my friend is lvl 80", "i'm looking for lvl 80 players" or "I think lvl 80 is
	 * endgame" are about someone else or the level itself.
	 */
	private static final Pattern SELF_LEVEL = Pattern.compile("\\b(?:i'?m|i\\s+am|i\\s+was)\\s+(?:(?:a|an|now|currently|just|already|finally|actually|only|still|almost|nearly|at|also|about|around|like|basically|probably|prob|technically|literally)\\s+){0,3}(?:lvl|level|lv)\\s*\\.?\\s*(\\d{1,3})\\b" //
		+ "|\\bmy\\s+(?:(?:char|character|toon|main)\\s+(?:is\\s+)?)?(?:lvl|level|lv)\\s*(?:is\\s+|=\\s*)?(\\d{1,3})\\b" //
		+ "|\\bi(?:'?ve)?\\s+(?:just\\s+|finally\\s+)?(?:hit|reached|dinged|made\\s+it\\s+to|got\\s+to)\\s+(?:lvl\\s*|level\\s*|lv\\s*)?(\\d{1,3})\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern NOT_SELF = Pattern.compile("^\\s*(?:\\+\\s*)?(?:mobs?|monsters?|boss(?:es)?|raids?|rbs?|zones?|areas?|spots?|quests?|dungeons?|places?|camps?)\\b", Pattern.CASE_INSENSITIVE);
	// Party and trade ads belong to the event shouts: short forms and plain words ("need two healers", "sell ssd cheap").
	private static final Pattern AD = Pattern.compile("\\b(?:lfm|lfp|lfg|lf\\d?|wts|wtb|wtt|selling|buying|sell|buy|recruiting|cheap|pm me)\\b" //
		+ "|\\bneed(?:s|ing)?\\s+(?:(?:a|an|one|two|three|some|more|\\d+)\\s+)?(?:healers?|tanks?|buffers?|bishops?|ee|se|pp|bd|sws|dds?|party|pt|members?|people|ppl)\\b" //
		+ "|\\blooking\\s+for\\s+(?:a\\s+)?(?:party|pt|group|clan|members?|healers?|tanks?|buffers?)\\b", Pattern.CASE_INSENSITIVE);

	/**
	 * @param sociability the bot's sociability, 0 to 100
	 * @return its weight when the world picks who chats (0: it never does)
	 */
	public static double weight(int sociability)
	{
		return Math.max(0, sociability - QUIET_SOCIABILITY);
	}

	/**
	 * @param sociability the bot's sociability, 0 to 100
	 * @return its weight when a real player's shout is answered (quiet bots too, rarely: a player is always answered)
	 */
	public static double replyWeight(int sociability)
	{
		return Math.max(1, sociability - QUIET_SOCIABILITY);
	}

	/**
	 * @param line what the brain wrote
	 * @param level the speaker's real level
	 * @return whether every level the line claims for the speaker is within {@link #LEVEL_SLACK} of the real one
	 */
	public static boolean levelsFit(String line, int level)
	{
		return levelsFit(line, level, null);
	}

	/**
	 * @param line the bot's line
	 * @param level the bot's real level
	 * @param heard the shout it answers, or null: a level that shout named is talk about it ("any level 21 around?" answered with "level 21 is a
	 *            nice spot"), not the bot claiming it
	 * @return whether every level the line claims is near the bot's own
	 */
	public static boolean levelsFit(String line, int level, String heard)
	{
		final java.util.Set<Integer> named = new java.util.HashSet<>();
		if (heard != null)
		{
			final Matcher numbers = Pattern.compile("\\b(\\d{1,3})\\b").matcher(heard);
			while (numbers.find())
			{
				named.add(Integer.parseInt(numbers.group(1)));
			}
		}
		// A level the bot gives as its own, however it says it ("i just hit 80", "my lvl is 80", "my character level is 80"): never excused by the shout.
		final Matcher self = SELF_LEVEL.matcher(line);
		while (self.find())
		{
			final String value = (self.group(1) != null) ? self.group(1) : (self.group(2) != null) ? self.group(2) : self.group(3);
			if (Math.abs(Integer.parseInt(value) - level) > LEVEL_SLACK)
			{
				return false;
			}
		}
		final Matcher matcher = LEVEL_CLAIM.matcher(line);
		while (matcher.find())
		{
			for (int group = 1; group <= matcher.groupCount(); group++)
			{
				final String value = matcher.group(group);
				final boolean claimed = group >= 3; // "i'm 80", "at 80 now"; the other self claims are SELF_LEVEL's
				if ((value != null) && (claimed || !named.contains(Integer.parseInt(value))) && !NOT_SELF.matcher(line.substring(matcher.end())).find() && (Math.abs(Integer.parseInt(value) - level) > LEVEL_SLACK))
				{
					return false;
				}
			}
		}
		return true;
	}

	/** Whether a bot is playing, away from the keyboard, or logged off, as its clanmates see it (FPC-416). */
	public enum Presence
	{
		ON,
		AFK,
		OFF
	}

	/** A bot away this many passes in a row says it stepped away (so a bot that goes afk only to log off says goodbye). */
	static final int AFK_PASSES = 2;

	/**
	 * The real life line a change in presence calls for, said in clan chat (FPC-416).
	 * @param before the presence on the last pass, or null when not seen yet (just started)
	 * @param now the presence now
	 * @param afkPasses how many passes in a row it has been away, this one included
	 * @param saidAfk whether it said it stepped away this time
	 * @return the line file (irl.leave, irl.arrive, irl.afk, irl.back), or null
	 */
	public static String presenceLine(Presence before, Presence now, int afkPasses, boolean saidAfk)
	{
		if ((before == null) || (now == null))
		{
			return null;
		}
		if ((now == Presence.OFF) && (before != Presence.OFF))
		{
			return "irl.leave";
		}
		if ((before == Presence.OFF) && (now != Presence.OFF))
		{
			return "irl.arrive";
		}
		if ((now == Presence.AFK) && (afkPasses == AFK_PASSES))
		{
			return "irl.afk";
		}
		return ((now == Presence.ON) && (before == Presence.AFK) && saidAfk) ? "irl.back" : null;
	}

	/** A clan name shorter than this (letters and digits) is not looked for in chat: too easy to match by chance. */
	static final int MIN_CLAN_NAME = 4;

	/**
	 * The clan a player's shout talks about (FPC-420): its name in the line, spaces, case and signs ignored, so "blood
	 * raven ganked me" names BloodRaven. The longest name wins when several match.
	 * @param text the shout
	 * @param clans clan id to name
	 * @return the clan id, or -1 when it names none
	 */
	public static int namedClan(String text, java.util.Map<Integer, String> clans)
	{
		final String line = squash(text);
		int best = -1;
		int bestLength = 0;
		for (java.util.Map.Entry<Integer, String> clan : clans.entrySet())
		{
			final String name = squash(clan.getValue());
			if ((name.length() >= MIN_CLAN_NAME) && (name.length() > bestLength) && line.contains(name))
			{
				best = clan.getKey();
				bestLength = name.length();
			}
		}
		return best;
	}

	private static final Pattern SPOT_ASK = Pattern.compile("\\bwhere\\b[^.!]{0,30}?\\b(?:level|lvl|lv|leveling|lvling|exp|xp|grind|farm|hunt|go)\\b|\\b(?:good|best|nice|decent)\\s+(?:spot|zone|place|area)s?\\b|\\b(?:spot|zone|place|area)s?\\s+(?:for|at)\\s+(?:lvl|level|lv)?\\s*\\d", Pattern.CASE_INSENSITIVE);
	private static final Pattern NUMBER = Pattern.compile("\\b(\\d{1,2})\\s*\\+?(?=\\W|$)");

	/**
	 * A player asking where to level (FPC-427): "where to level at 30?", "good spot for 30?", "where should i go at 35".
	 * @param text the shout
	 * @return the level asked about (1 to 80), 0 when it names none, or -1 when it is not a spot question
	 */
	public static int spotAsk(String text)
	{
		if ((text == null) || !SPOT_ASK.matcher(text).find())
		{
			return -1;
		}
		final Matcher number = NUMBER.matcher(text);
		while (number.find())
		{
			final int level = Integer.parseInt(number.group(1));
			if ((level >= 1) && (level <= 80))
			{
				return level;
			}
		}
		return 0;
	}

	private static final Pattern PLACE_ASK = Pattern.compile("\\b(?:any|anyone|any1|anybody|who|whos|who's|someone|somebody|ppl|people)\\b[^.!]{0,20}?\\b(?:in|at|near|around|by)\\s+(.{3,40})", Pattern.CASE_INSENSITIVE);

	/**
	 * A player asking who is at a place (FPC-427): "anyone in Giran?", "anyone near Cruma?".
	 * @param text the shout
	 * @param places the place names bots are at now (towns and hunting zones)
	 * @return the place it names, or null
	 */
	public static String placeAsk(String text, java.util.Collection<String> places)
	{
		if (text == null)
		{
			return null;
		}
		final Matcher matcher = PLACE_ASK.matcher(text);
		if (!matcher.find())
		{
			return null;
		}
		final String asked = squash(matcher.group(1));
		String best = null;
		int bestLength = 0;
		for (String place : places)
		{
			final String name = squash(place);
			// "cruma" finds "Cruma Tower", "giran" finds "Giran"; a name word of 4 letters or more is enough
			for (String word : place.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
			{
				if ((word.length() >= MIN_CLAN_NAME) && asked.startsWith(word) && (name.length() > bestLength))
				{
					best = place;
					bestLength = name.length();
				}
			}
			if (asked.startsWith(name) && (name.length() >= MIN_CLAN_NAME) && (name.length() >= bestLength))
			{
				best = place;
				bestLength = name.length() + 100; // the whole name beats a word of it
			}
		}
		return best;
	}

	private static final Pattern RAID_ASK = Pattern.compile("\\b(?:any|anyone|any1|who|whos|who's|someone|going|goin|tonight|today)\\b[^.!]{0,30}?\\b(?:raids?|rbs?|boss(?:es)?)\\b|\\b(?:raids?|rbs?)\\s+(?:tonight|today|now|anyone|going)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern RAID_INTENT = Pattern.compile("\\?|\\b(?:any|anyone|any1|who|whos|who's|going|goin|tonight|today|up|alive|dead|spawned)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern QUEEN_ANT = Pattern.compile("\\b(?:qa|aq)\\b", Pattern.CASE_INSENSITIVE);

	/**
	 * A player asking about a raid (FPC-427): "anyone going to Queen Ant?", "is core up?", "any raid tonight?".
	 * @param text the shout
	 * @param bosses boss id to name
	 * @return the boss it names, 0 for a raid question naming none, or -1 when it is not one
	 */
	public static int raidAsk(String text, java.util.Map<Integer, String> bosses)
	{
		if ((text == null) || !RAID_INTENT.matcher(text).find())
		{
			return -1;
		}
		int boss = namedClan(text, bosses); // the same longest-name match
		if ((boss <= 0) && QUEEN_ANT.matcher(text).find())
		{
			for (java.util.Map.Entry<Integer, String> entry : bosses.entrySet())
			{
				if ("queen ant".equalsIgnoreCase(entry.getValue()))
				{
					boss = entry.getKey();
				}
			}
		}
		if (boss > 0)
		{
			return boss;
		}
		return RAID_ASK.matcher(text).find() ? 0 : -1;
	}

	private static final Pattern SIEGE_ASK = Pattern.compile("\\b(?:sieges?|sieging|siegeing)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern SIEGE_NAMED = Pattern.compile("\\b(?:attacking|attack|registered|reg)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern OWNER_ASK = Pattern.compile("\\b(?:owns?|owner|holds?|holding|lord|whose|controls?)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern CASTLE_INTENT = Pattern.compile("\\?|\\b(?:who|whos|who's|which|any|anyone|any1|when)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern HEINE = Pattern.compile("\\bheine\\b", Pattern.CASE_INSENSITIVE);

	/**
	 * A siege or castle question in shout (FPC-428).
	 * @param castleId the castle it names, 0 for none ("any siege this week?")
	 * @param siege true for who sieges it, false for who owns it
	 */
	public record CastleAsk(int castleId, boolean siege)
	{
	}

	/**
	 * A player asking about a siege or a castle (FPC-428): "who's sieging Giran?", "who owns Aden?", "any siege this week?".
	 * @param text the shout
	 * @param castles castle id to name
	 * @return the ask, or null when it is not one
	 */
	public static CastleAsk castleAsk(String text, java.util.Map<Integer, String> castles)
	{
		if ((text == null) || !CASTLE_INTENT.matcher(text).find())
		{
			return null;
		}
		int castle = namedClan(text, castles); // the same longest-name match
		if ((castle <= 0) && HEINE.matcher(text).find())
		{
			for (java.util.Map.Entry<Integer, String> entry : castles.entrySet())
			{
				if ("innadril".equalsIgnoreCase(entry.getValue()))
				{
					castle = entry.getKey();
				}
			}
		}
		if (SIEGE_ASK.matcher(text).find() || ((castle > 0) && SIEGE_NAMED.matcher(text).find()))
		{
			return new CastleAsk(Math.max(0, castle), true);
		}
		return ((castle > 0) && OWNER_ASK.matcher(text).find()) ? new CastleAsk(castle, false) : null;
	}

	private static String squash(String text)
	{
		return (text == null) ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
	}

	/**
	 * @param text a chat line
	 * @return whether it reads like a party or trade ad
	 */
	public static boolean isAd(String text)
	{
		return AD.matcher(text).find();
	}

	/**
	 * @param line what the brain wrote, or null
	 * @param level the speaker's real level
	 * @return the line to shout, or null when it must be dropped (empty, a pass, an ad, a lie about its level)
	 */
	public static String accept(String line, int level)
	{
		return accept(line, level, null);
	}

	/**
	 * @param line the brain's line
	 * @param level the bot's real level
	 * @param heard the shout it answers, or null for its own line (a level that shout named may be repeated)
	 * @return the line to say, or null to drop it
	 */
	public static String accept(String line, int level, String heard)
	{
		if (line == null)
		{
			return null;
		}
		final String text = line.trim();
		if (text.isEmpty() || text.toLowerCase(Locale.ROOT).equals("pass") || (text.length() > 120) || AD.matcher(text).find() || !levelsFit(text, level, heard))
		{
			return null;
		}
		return text;
	}

	private static final Pattern DECLINE = Pattern.compile("\\b(?:nah|nope|no|not now|not rn|not today|busy|sorry|sry|cant|can't|cannot|won't|wont|pass|full|later|maybe later|gotta go|about to log|logging|afk)\\b", Pattern.CASE_INSENSITIVE);

	/**
	 * @param line a bot's answer to a group or clan ask
	 * @return whether it turns the player down ("nah, busy right now"), so the bot must not take an invite or count as recruiting
	 */
	public static boolean declines(String line)
	{
		return (line != null) && DECLINE.matcher(line).find();
	}

	/** A bot this many levels from the level a player asks for counts as fitting. */
	public static final int GROUP_LEVEL_FIT = 5; // 3 before FPC-775, the same as PartySeekRules.SEEK_LEVEL_FIT

	private static final Pattern LEVEL_ASK = Pattern.compile("\\b(?:any|anyone|any1|anybody|who|who'?s|whos|someone|somebody)\\b[^.!]{0,25}?\\b(?:lvl|level|lv)?\\s*(\\d{1,2})\\s*\\+?(?=\\W|$)", Pattern.CASE_INSENSITIVE);
	private static final Pattern GROUP_WORDS = Pattern.compile("\\b(?:pt|party|group|grp|duo|trio|hunt|hunting|grind|grinding|exp|xp|lvl up|level up|join|around|here|online|on|up|free|playing)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern LEVEL_WORD_BEFORE = Pattern.compile("\\b(?:lvl|level|lv)\\s*\\.?\\s*$", Pattern.CASE_INSENSITIVE);
	private static final Pattern AFTER_LEVEL = Pattern.compile("^\\s*(?:\\+|\\?|!|$|(?:lvl|level|lv|pt|party|group|grp|duo|trio|around|here|online|on|up|free|playing|wanna|want|to|for|or|and|lf\\w*|looking)\\b)", Pattern.CASE_INSENSITIVE);

	/**
	 * "any lvl 21?" or "anyone 20+?" ask for a level with no group word: the level ends the shout ("lvl" before it, or "+" after it). "anyone know
	 * lvl 30 gear?" goes on past the level, so it asks about something else.
	 */
	private static boolean namesLevel(String text, Matcher level)
	{
		final String after = text.substring(level.end(1)).trim();
		return (LEVEL_WORD_BEFORE.matcher(text.substring(0, level.start(1))).find() || after.startsWith("+")) && LEVEL_ENDS.matcher(after).matches();
	}

	/**
	 * "any level 21 around?" or "anyone 20+ wanna duo" name a level; "anyone got 20 adena?" names a count of items.
	 * @return whether the number the ask matched reads as a level: "lvl" before it, or "+", the end, or a group word after it
	 */
	private static boolean readsAsLevel(String text, Matcher level)
	{
		return LEVEL_WORD_BEFORE.matcher(text.substring(0, level.start(1))).find() || AFTER_LEVEL.matcher(text.substring(level.end(1))).find();
	}
	/** Asking for a partner without a party word: "to farm with me", "for a quest", "help me with". */
	private static final String PARTNER = "\\b(?:with\\s+(?:me|us)|for\\s+(?:a|the|my)\\s+quest|help\\s+me|to\\s+(?:farm|quest|hunt|grind|level|lvl|exp)\\b)";
	private static final Pattern LEVEL_ENDS = Pattern.compile("\\+?\\s*[?!.]*\\s*");
	/** A question about something else (gear, a build, drops, a skill, where to go): a level in it is not a call to group. */
	/** A shout asking to learn something: whatever group words follow, it is about them, not a call to group. */
	private static final Pattern KNOWLEDGE_ASK = Pattern.compile("\\b(?:know|knows|which|what|where|how)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern OTHER_TOPIC = Pattern.compile("\\b(?:know|knows|where|what|which|how|gear|build|builds|drops?|weapons?|armou?r|skills?|spots?|zones?|sell\\w*|buy\\w*|price)\\b", Pattern.CASE_INSENSITIVE);
	/** Words that only a call to group uses. */
	private static final Pattern STRONG_GROUP = Pattern.compile("\\b(?:pt|party|group|grp|duo|trio|join|inv|invite)\\b|" + PARTNER, Pattern.CASE_INSENSITIVE);
	private static final Pattern PARTY_ASK = Pattern.compile("\\b(?:wanna|want to|anyone|any1|anybody|who|someone)\\b[^.!]{0,25}?\\b(?:pt|party|group|grp|duo|trio)\\b", Pattern.CASE_INSENSITIVE);

	/**
	 * A real player asking in shout for someone to group with: "any level 21 around?", "anyone 20+ wanna duo", "anyone wanna party?".
	 * @param text the shout
	 * @return the level asked for (1 to 80), 0 for a group ask with no level, or -1 when the shout is not one
	 */
	public static int groupAsk(String text)
	{
		if (text == null)
		{
			return -1;
		}
		if (KNOWLEDGE_ASK.matcher(text).find())
		{
			// "any lvl 30 wanna party? what class are you?": a call to group may come with a question. Each part is read on its own, and a part that
			// asks to learn something ("anyone know lvl 30 gear for a quest?", "which party has lvl 30 drops?") is never one.
			for (String clause : text.split("[?.!,;]+"))
			{
				if (!clause.isBlank() && !KNOWLEDGE_ASK.matcher(clause).find())
				{
					final int asked = groupClause(clause);
					if (asked >= 0)
					{
						return asked;
					}
				}
			}
			return -1;
		}
		return groupClause(text);
	}

	private static int groupClause(String text)
	{
		if (OTHER_TOPIC.matcher(text).find() && !STRONG_GROUP.matcher(text).find())
		{
			return -1; // "anyone know lvl 30 gear?", "anyone farming lvl 35 drops?": a question, not a call to group
		}
		final Matcher level = LEVEL_ASK.matcher(text);
		if (level.find())
		{
			final int asked = Integer.parseInt(level.group(1));
			if ((asked >= 1) && (asked <= 80) && !NOT_SELF.matcher(text.substring(level.end())).find() && readsAsLevel(text, level) && (GROUP_WORDS.matcher(text).find() || namesLevel(text, level) || Pattern.compile(PARTNER, Pattern.CASE_INSENSITIVE).matcher(text).find()))
			{
				return asked;
			}
		}
		return (PARTY_ASK.matcher(text).find() || SELF_LFP.matcher(text).find()) ? 0 : -1;
	}

	/** A player looking for a party for themselves: "looking for party", "lfp", "lfg", "lf pt", "need a party". */
	private static final Pattern SELF_LFP = Pattern.compile("\\b(?:lfp|lfg|lf\\s*(?:a\\s+)?(?:party|pt|grp|group)|looking\\s+for\\s+(?:a\\s+)?(?:party|pt|grp|group|people to (?:hunt|level|lvl|exp|xp) with)|need\\s+(?:a\\s+)?(?:party|pt|group|grp))\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern CLAN_ASK = Pattern.compile("\\b(?:any|anyone|any1|which|what|who|some)\\b[^.!]{0,25}?\\b(?:clans?|guilds?)\\b[^.!]{0,25}?\\b(?:recruit\\w*|looking|taking|accept\\w*|open|need\\w*|want\\w*|room|lvl|level|members?)\\b" //
		+ "|\\b(?:looking\\s+for|lf|lfc|need|want|searching\\s+for)\\s+(?:a\\s+|an\\s+)?(?:active\\s+|good\\s+|new\\s+)?(?:clan|guild)\\b" //
		+ "|\\b(?:any|anyone|any1)\\b[^.!]{0,15}?\\brecruit\\w*", Pattern.CASE_INSENSITIVE);

	/**
	 * @param text a real player's shout
	 * @return whether it asks for a clan to join: "any clan recruiting?", "looking for clan", "lf clan", "anyone recruiting?"
	 */
	public static boolean clanAsk(String text)
	{
		return (text != null) && CLAN_ASK.matcher(text).find();
	}

	/**
	 * @param text a real player's shout
	 * @return whether a living bot answers it itself (a group or clan ask), so the town fakes' party recruiting from shout leaves it alone
	 */
	public static boolean livingAsk(String text)
	{
		return (groupAsk(text) >= 0) || clanAsk(text);
	}

	/**
	 * @param log the bot's shout log
	 * @param settings the rules
	 * @param botCooldownMs the least time after any event shout of this bot (LivingShoutBotCooldownMinutes)
	 * @param now the time (real clock)
	 * @return whether this bot may chat now
	 */
	public static boolean mayChat(ShoutLog log, Settings settings, long botCooldownMs, long now)
	{
		return ((now - log.chatAt()) >= settings.botCooldownMs()) && ((now - log.lastAt()) >= botCooldownMs);
	}

	/**
	 * @param weights the weight of each bot
	 * @param random the dice
	 * @return the index of the bot that speaks, or -1 when none would
	 */
	public static int pick(double[] weights, Random random)
	{
		return RelationRules.pick(weights, random);
	}
}
