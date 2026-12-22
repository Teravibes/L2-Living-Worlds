/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.util.Collection;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Pure reading of what a real player says in clan chat (FPC-761), so living clan mates answer it like people: a hello, a goodbye, thanks, a call
 * for a party or for help, "where is everyone", news to cheer, a question, or plain talk. Also who the line is for, when it names a clan mate,
 * how many mates answer each kind, and the line files the answers come from when the brain is off. No game state: the runtime is
 * {@link LivingClanChat}.
 */
public final class ClanChatTalk
{
	/** What a clan chat line is. */
	public enum Kind
	{
		HELLO("clan.reply.hello", 1, 3, 100),
		BYE("clan.reply.bye", 1, 2, 100),
		THANKS("clan.reply.thanks", 1, 2, 85),
		PARTY("clan.reply.party.yes", 1, 2, 100),
		HELP("clan.reply.help.yes", 1, 2, 100),
		WHERE("", 1, 3, 100),
		NEWS("clan.reply.news", 1, 3, 100),
		QUESTION("clan.reply.question", 1, 2, 100),
		TALK("clan.reply.talk", 1, 2, 75);

		private final String _file;
		private final int _min;
		private final int _max;
		private final int _chance;

		Kind(String file, int min, int max, int chance)
		{
			_file = file;
			_min = min;
			_max = max;
			_chance = chance;
		}

		/** @return the line file the answers come from without the brain (WHERE: the bot's own activity lines) */
		public String file()
		{
			return _file;
		}

		/** @return the fewest clan mates that answer (when it is answered at all) */
		public int min()
		{
			return _min;
		}

		/** @return the most clan mates that answer */
		public int max()
		{
			return _max;
		}

		/** @return the chance in percent that anyone answers a line nobody was named in */
		public int chance()
		{
			return _chance;
		}
	}

	/** The line a mate says when it cannot come to a party call. */
	public static final String PARTY_NO = "clan.reply.party.no";
	/** The line a mate says when it cannot come to help. */
	public static final String HELP_NO = "clan.reply.help.no";

	private static final Pattern HELLO = Pattern.compile("^\\W*(?:hi+|hey+|hello+|helo|yo+|sup|wassup|whats up|what's up|hiya|heya|hai|howdy|greetings|hallo|ello|gm|good (?:morning|evening|afternoon|day)|morning|evening|o/|re|back)(?![a-z])", Pattern.CASE_INSENSITIVE);
	private static final Pattern BYE = Pattern.compile("\\b(?:bye+|byebye|gn|good ?night|nite|night all|cya|see ya|see you|later all|laters|gtg|g2g|got to go|gotta go|logging off|log off|off for (?:today|tonight|now)|going to sleep|going to bed|afk for)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern THANKS = Pattern.compile("^\\W*(?:ty|tyvm|thx|thanks|thank you|tnx|thank u|cheers)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern PARTY = Pattern.compile("\\b(?:lfp|lfg|lfm|pt|party|grp|group)\\b[^.!]{0,25}\\?|\\b(?:anyone|any1|who|some1|someone)\\b[^.!?]{0,25}\\b(?:pt|party|grp|group|hunt|farm|exp|xp|duo|level)\\b|\\b(?:lfp|lfg|lfm|lf pt|lf party|lf group|lf duo)\\b|\\b(?:wanna|want to|lets|let's|come)\\s+(?:pt|party|group|duo|hunt|farm|exp|xp)\\b|\\b(?:join|inv)\\s+(?:my|me)\\s+(?:pt|party)\\b|\\bpt up\\b|\\bparty up\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern HELP = Pattern.compile("\\b(?:help|halp|hlp|need a hand|need backup|need a res|res me|rez me|ress me|need res|need rez|someone come|anyone (?:near|around|close)|im dying|i'm dying|getting killed|being killed|pk(?:ed|ing)? me|save me)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern WHERE = Pattern.compile("\\b(?:where (?:are|r|is) (?:you|u|ya|everyone|every1|everybody|all of you|you all|y'all|yall|people)|wya|wyd|what (?:are|r) (?:you|u|ya|y'all|you all|you guys|u guys|everyone) (?:doing|up to|hunting)|what(?:'s| is) everyone (?:doing|up to)|how(?:'s| is) everyone|how (?:are|r) (?:you|u) (?:guys|all|doing)|how is it going|hows it going|how's it going)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern NEWS = Pattern.compile("\\b(?:ding+|dinged|lvl ?up|leveled|levelled|level up|leveled up|hit (?:lvl|level)|reached (?:lvl|level)|got my|finally got|just got|it dropped|dropped me|class change|changed class|2nd class|second class|third class|3rd class|made it|enchanted|got (?:a|an) (?:drop|epic))\\b", Pattern.CASE_INSENSITIVE);

	private ClanChatTalk()
	{
	}

	/**
	 * @param text what the player said in clan chat
	 * @return what kind of line it is (party and help calls first, then a goodbye, news, "where is everyone", thanks, a hello, a question, talk)
	 */
	public static Kind kind(String text)
	{
		if ((text == null) || text.isBlank())
		{
			return Kind.TALK;
		}
		if (HELP.matcher(text).find())
		{
			return Kind.HELP;
		}
		if (PARTY.matcher(text).find())
		{
			return Kind.PARTY;
		}
		if (BYE.matcher(text).find())
		{
			return Kind.BYE;
		}
		if (NEWS.matcher(text).find())
		{
			return Kind.NEWS;
		}
		if (WHERE.matcher(text).find())
		{
			return Kind.WHERE;
		}
		if (THANKS.matcher(text).find())
		{
			return Kind.THANKS;
		}
		if (HELLO.matcher(text).find())
		{
			return Kind.HELLO;
		}
		return text.trim().endsWith("?") ? Kind.QUESTION : Kind.TALK;
	}

	/**
	 * @param text what the player said
	 * @param names the clan mates' names
	 * @return the mate the line names (as a whole word, any case), or null
	 */
	public static String named(String text, Collection<String> names)
	{
		if (text == null)
		{
			return null;
		}
		final String lower = text.toLowerCase(Locale.ROOT);
		String best = null;
		for (String name : names)
		{
			if ((name == null) || (name.length() < 3))
			{
				continue;
			}
			final String n = name.toLowerCase(Locale.ROOT);
			int at = lower.indexOf(n);
			while (at >= 0)
			{
				final boolean startOk = (at == 0) || !Character.isLetterOrDigit(lower.charAt(at - 1));
				final int end = at + n.length();
				final boolean endOk = (end >= lower.length()) || !Character.isLetterOrDigit(lower.charAt(end));
				if (startOk && endOk && ((best == null) || (name.length() > best.length())))
				{
					best = name;
					break;
				}
				at = lower.indexOf(n, at + 1);
			}
		}
		return best;
	}

	/**
	 * @param botLevel the mate's level
	 * @param playerLevel the player's level
	 * @param gap the most levels apart a party works
	 * @return whether a mate this level can join the player's party
	 */
	public static boolean partyLevel(int botLevel, int playerLevel, int gap)
	{
		return Math.abs(botLevel - playerLevel) <= gap;
	}
}
