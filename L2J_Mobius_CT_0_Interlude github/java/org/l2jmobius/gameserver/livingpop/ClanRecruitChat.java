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

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure reading of a real player recruiting for their own clan in chat (FPC-760): a shout or trade line ("Dawn is recruiting",
 * "we recruit healers 40+", "lfp to join my clan", "recruiting lvl 20-35 tank") and a whisper to one bot ("join my clan",
 * "wanna join us?"), and the short lines the bots answer with. No game state: the runtime is {@link LivingClanDesk}.
 */
public final class ClanRecruitChat
{
	/** A role a recruiting line may ask for. */
	public enum Role
	{
		TANK,
		HEALER,
		BUFFER,
		DAMAGE,
		MAGE,
		ARCHER,
		DAGGER,
		CRAFTER,
		SPOILER
	}

	/**
	 * What a recruiting line asks for.
	 * @param roles the roles named (empty: any)
	 * @param minLevel the lowest level wanted (0: any)
	 * @param maxLevel the highest level wanted (0: any)
	 */
	public record Ad(Set<Role> roles, int minLevel, int maxLevel)
	{
		/** @return whether a bot of this role set and level fits */
		public boolean fits(Set<Role> botRoles, int level)
		{
			if ((minLevel > 0) && (level < minLevel))
			{
				return false;
			}
			if ((maxLevel > 0) && (level > maxLevel))
			{
				return false;
			}
			if (roles.isEmpty())
			{
				return true;
			}
			for (Role role : roles)
			{
				if (botRoles.contains(role))
				{
					return true;
				}
			}
			return false;
		}
	}

	// A line from someone looking for a clan to join, not recruiting for one.
	private static final Pattern SEEKER = Pattern.compile("\\b(?:any|anyone|any1|which)\\b[^.!?]{0,20}\\b(?:clans?|guilds?)\\b[^.!?]{0,20}\\b(?:recruit\\w*|taking|accept\\w*|looking)\\b|\\b(?:lf|lfc|looking for|need|seeking)\\s+(?:an?\\s+)?(?:clan|guild)\\b|\\bcan i join\\b", Pattern.CASE_INSENSITIVE);

	// A line recruiting for the speaker's clan.
	private static final Pattern RECRUIT = Pattern.compile( //
		"\\brecruit(?:s|ing|ment)?\\b" // "Dawn is recruiting", "we recruit", "recruiting healers"
			+ "|\\bjoin\\s+(?:my|our|the)\\s+(?:clan|guild|cp)\\b" // "lfp to join my clan"
			+ "|\\b(?:my|our)\\s+(?:clan|guild)\\b[^.!?]{0,25}\\b(?:looking|needs?|wants?|seeks?|lf|lfm|open|room)\\b" // "our clan needs a tank"
			+ "|\\b(?:clan|guild)\\b[^.!?]{0,15}\\b(?:lfm|lf members|looking for members|needs? members|wants? members)\\b" //
			+ "|\\b(?:lfm|lf|looking for|need|seeking)\\s+(?:more\\s+)?(?:clan\\s+)?(?:members|ppl|people|players)\\s+(?:for|to join)\\s+(?:my|our|the)\\s+(?:clan|guild)\\b" //
			+ "|\\b(?:lf|lfm)\\s+(?:clan\\s+)?members\\b", //
		Pattern.CASE_INSENSITIVE);

	// A whisper asking this bot to join the sender's clan.
	private static final Pattern INVITE = Pattern.compile( //
		"\\bjoin\\s+(?:my|our)\\s+(?:clan|guild|cp)\\b" //
			+ "|\\bjoin\\s+us\\b" //
			+ "|\\b(?:wanna|want to|would you like to|like to|u want to|you want to)\\s+(?:join|be in|come to|come into)\\b[^.!?]{0,20}\\b(?:clan|guild|us)\\b" //
			+ "|\\b(?:in|into)\\s+(?:my|our)\\s+(?:clan|guild)\\b" //
			+ "|\\b(?:clan\\s+inv(?:ite)?|inv(?:ite)?\\s+(?:u|you)\\s+(?:to|into|in)\\s+(?:my|our|the)\\s+clan)\\b" //
			+ "|\\brecruit\\s+(?:u|you)\\b", //
		Pattern.CASE_INSENSITIVE);

	private static final Pattern YES = Pattern.compile("^\\W*(?:y|ya|yah|yes|yep|yup|yeah|sure|ok|okay|k|kk|ofc|of course|np|welcome|join|come|inv|invite|invited|accepted|accept|deal|lets go|let's go|sounds good|go ahead|plenty|we do|there is|yes we do)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern NO = Pattern.compile("\\b(?:no|nope|nah|full|sorry|sry|not now|no room)\\b", Pattern.CASE_INSENSITIVE);

	private static final Pattern RANGE = Pattern.compile("\\b(\\d{1,2})\\s*(?:-|to|~)\\s*(\\d{1,2})\\b");
	private static final Pattern PLUS = Pattern.compile("\\b(\\d{1,2})\\s*(?:\\+|plus\\b|and up\\b|and above\\b|or higher\\b|or more\\b)");
	private static final Pattern MIN = Pattern.compile("\\b(?:min(?:imum)?|at least|over|above)\\s*(?:lvl|level|lv)?\\s*(\\d{1,2})\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern LEVEL = Pattern.compile("\\b(?:lvl|level|lv|lvls|levels)\\s*(\\d{1,2})\\b", Pattern.CASE_INSENSITIVE);

	private static final Object[][] ROLE_WORDS =
	{
		{
			Role.TANK,
			"tank|tanks|tanker|knight|knights|paladin|pala|dark avenger|da|shillien knight|sk|temple knight|tk"
		},
		{
			Role.HEALER,
			"healer|healers|heal|heals|bishop|bish|bp|elder|ee|shillien elder|se|cleric|oracle"
		},
		{
			Role.BUFFER,
			"buffer|buffers|buff|buffs|support|supports|prophet|pp|warcryer|wc|overlord|ol|swordsinger|sws|bladedancer|bd|songs|dances"
		},
		{
			Role.DAMAGE,
			"dd|dds|dps|damage|damage dealer|damage dealers|fighter|fighters|warrior|warriors|melee"
		},
		{
			Role.MAGE,
			"mage|mages|nuker|nukers|caster|casters|wizard|sorcerer|sorc|necromancer|necro|spellsinger|sps|spellhowler|sh|summoner|summoners"
		},
		{
			Role.ARCHER,
			"archer|archers|bow|bows|hawkeye|he|silver ranger|sr|phantom ranger|pr"
		},
		{
			Role.DAGGER,
			"dagger|daggers|treasure hunter|th|plainswalker|pw|abyss walker|aw|rogue|rogues"
		},
		{
			Role.CRAFTER,
			"crafter|crafters|warsmith|ws|artisan"
		},
		{
			Role.SPOILER,
			"spoiler|spoilers|spoil|bounty hunter|bh|scavenger"
		},
	};

	private ClanRecruitChat()
	{
	}

	/**
	 * @param text a real player's shout or trade line
	 * @return whether it recruits for the speaker's clan (the caller checks the speaker is in one)
	 */
	public static boolean isRecruiting(String text)
	{
		return (text != null) && !SEEKER.matcher(text).find() && RECRUIT.matcher(text).find();
	}

	/** @return whether a whisper asks the bot to join the sender's clan */
	public static boolean isInvite(String text)
	{
		return (text != null) && INVITE.matcher(text).find();
	}

	/** @return whether a whisper is a yes to a bot's offer to join (short, starts with a yes word, no "no") */
	public static boolean isYes(String text)
	{
		if (text == null)
		{
			return false;
		}
		final String trimmed = text.trim();
		return !trimmed.isEmpty() && (trimmed.split("\\s+").length <= 8) && YES.matcher(trimmed).find() && !NO.matcher(trimmed).find();
	}

	/** @return what a recruiting line asks for: the roles and level range it names */
	public static Ad read(String text)
	{
		final String lower = (text == null) ? "" : text.toLowerCase(Locale.ROOT);
		final Set<Role> roles = EnumSet.noneOf(Role.class);
		for (Object[] row : ROLE_WORDS)
		{
			if (Pattern.compile("(?<![a-z])(?:" + row[1] + ")(?![a-z])").matcher(lower).find())
			{
				roles.add((Role) row[0]);
			}
		}
		int min = 0;
		int max = 0;
		final Matcher range = RANGE.matcher(lower);
		final Matcher plus = PLUS.matcher(lower);
		final Matcher atLeast = MIN.matcher(lower);
		final Matcher level = LEVEL.matcher(lower);
		if (range.find())
		{
			final int a = Integer.parseInt(range.group(1));
			final int b = Integer.parseInt(range.group(2));
			min = Math.min(a, b);
			max = Math.max(a, b);
		}
		else if (plus.find())
		{
			min = Integer.parseInt(plus.group(1));
		}
		else if (atLeast.find())
		{
			min = Integer.parseInt(atLeast.group(1));
		}
		else if (level.find())
		{
			min = Integer.parseInt(level.group(1)); // "lvl 40 tank": 40 and up
		}
		if ((min < 1) || (min > 85))
		{
			min = 0;
		}
		if ((max < 1) || (max > 85) || (max < min))
		{
			max = 0;
		}
		return new Ad(Collections.unmodifiableSet(roles), min, max);
	}

	/**
	 * @param partyRole the class's party role (PhantomManager.PartyRole name)
	 * @param classOrRole the class name (ARTISAN, WARSMITH, SCAVENGER, ...) or CRAFTER / SPOILER: marks crafters and spoilers
	 * @return the roles a recruiting line may ask for that the character fills
	 */
	public static Set<Role> rolesOf(String partyRole, String classOrRole)
	{
		final Set<Role> roles = EnumSet.noneOf(Role.class);
		switch ((partyRole == null) ? "" : partyRole.toUpperCase(Locale.ROOT))
		{
			case "TANK":
				roles.add(Role.TANK);
				break;
			case "HEALER":
				roles.add(Role.HEALER);
				break;
			case "BUFFER":
			case "SINGER":
			case "DANCER":
				roles.add(Role.BUFFER);
				break;
			case "NUKER":
				roles.add(Role.MAGE);
				roles.add(Role.DAMAGE);
				break;
			case "ARCHER":
				roles.add(Role.ARCHER);
				roles.add(Role.DAMAGE);
				break;
			case "DAGGER":
				roles.add(Role.DAGGER);
				roles.add(Role.DAMAGE);
				break;
			case "BOUNTY_HUNTER":
				roles.add(Role.SPOILER);
				roles.add(Role.DAMAGE);
				break;
			default:
				roles.add(Role.DAMAGE);
				break;
		}
		final String kind = (classOrRole == null) ? "" : classOrRole.toUpperCase(Locale.ROOT);
		if (kind.equals("CRAFTER") || kind.equals("ARTISAN") || kind.equals("WARSMITH") || kind.equals("MAESTRO"))
		{
			roles.add(Role.CRAFTER);
		}
		if (kind.equals("SPOILER") || kind.equals("SCAVENGER") || kind.equals("BOUNTY_HUNTER") || kind.equals("FORTUNE_SEEKER"))
		{
			roles.add(Role.SPOILER);
		}
		return roles;
	}

	/** Offers a bot whispers to a recruiter ({clan}, {level}, {class}). */
	public static final List<String> OFFERS = List.of( //
		"hey, saw {clan} is recruiting. im a {level} {class}, got room?", //
		"yo, {clan} still looking? {class} {level} here", //
		"hi, interested in {clan}. {level} {class}, active most days", //
		"{clan} recruiting? im {level} {class} and looking for a clan", //
		"hey, {class} {level} here, can I join {clan}?");

	/** What a bot says when it joins. */
	public static final List<String> JOINED = List.of("ty! glad to be in", "cool, see u in clan chat", "awesome, joined", "thx for having me", "nice, im in");

	/** What a bot says when it turns an invite down by the roll. */
	public static final List<String> DECLINED = List.of("thanks but no", "not looking for a clan rn", "nah, maybe later", "im good solo for now, ty", "not right now, gl");

	/** @return the line with its blanks filled */
	public static String fill(String line, String clan, int level, String className)
	{
		return line.replace("{clan}", clan).replace("{level}", Integer.toString(level)).replace("{class}", className);
	}
}
