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

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The living bots' prewritten chat lines and player profiles (FPC-416), read from data/living: lines/&lt;situation&gt;.txt
 * and profile/&lt;part&gt;.txt, one "tag | text" entry per line. Every entry is checked when it is read and a bad one is
 * dropped with a reason, so a line that breaks the rules can never reach a player. Lines are picked by the bot's
 * personality, the blanks in curly brackets filled in, and a line just used waits before it is said again. A bot's
 * profile (the person who "plays" it) is one piece of each part, picked from its id, so it never changes and needs no
 * saving. Pure: no game classes.
 */
public final class LivingLines
{
	/** Personality tags, from the bot's traits ({@link #styles}). */
	public static final List<String> STYLES = List.of("warm", "quiet", "blunt", "polite", "any");
	/** The kinds of character a goal fits ({@link #goalKind}). */
	public static final List<String> GOAL_KINDS = List.of("fighter", "archer", "dagger", "mage", "summoner", "healer", "buffer", "crafter");
	/** Profile parts in the order they are joined, and the tags each may carry. */
	static final Map<String, List<String>> PROFILE_PARTS = orderedParts();

	/** The blanks each situation may use; a file not listed here is not read. */
	static final Map<String, Set<String>> BLANKS = blanks();

	/** A line that was said waits this long before it is picked again, while other lines are left. */
	static final long REUSE_MS = 12L * 60L * 60_000L;
	static final int MAX_LINE = 80;
	static final int MAX_MOOD_LINE = 40;
	static final int MAX_IRL_LINE = 60;
	static final int MAX_PROFILE_WORDS = 25;

	private static final Pattern BLANK = Pattern.compile("\\{(\\w+)\\}");
	private static final Pattern DASH = Pattern.compile("[\\u2013\\u2014]|--");
	private static final Pattern BOT_WORD = Pattern.compile("\\b(?:bot|bots|ai|npc|program)\\b", Pattern.CASE_INSENSITIVE);

	private static final LivingLines EMPTY = new LivingLines(Map.of(), Map.of());
	private static volatile LivingLines _current = EMPTY;

	public record Entry(String tag, String text)
	{
	}

	private final Map<String, List<Entry>> _lines;
	private final Map<String, List<Entry>> _profile;
	private final Map<String, Long> _usedAt = new ConcurrentHashMap<>();

	private LivingLines(Map<String, List<Entry>> lines, Map<String, List<Entry>> profile)
	{
		_lines = lines;
		_profile = profile;
	}

	private static Map<String, Set<String>> blanks()
	{
		final Map<String, Set<String>> map = new HashMap<>();
		final String[][] table =
		{
			{ "moment.killed", "player ago" },
			{ "moment.attacked", "player ago" },
			{ "moment.resurrected", "player ago" },
			{ "moment.partied", "player ago" },
			{ "help.call", "player zone" },
			{ "mood.new", "" },
			{ "mood.neutral", "player" },
			{ "mood.friendly", "player" },
			{ "mood.cold", "player" },
			{ "mood.hostile", "player" },
			{ "chat.hunting", "zone level class" },
			{ "chat.resting", "zone" },
			{ "chat.travelling", "zone town" },
			{ "chat.town", "town" },
			{ "chat.skills", "class level town" },
			{ "chat.crafting", "town" },
			{ "chat.fishing", "town" },
			{ "chat.raiding", "boss" },
			{ "chat.sieging", "clan" },
			{ "chat.clan", "clan" },
			{ "chat.general", "level class race" },
			{ "gossip.killer", "other zone" },
			{ "gossip.helper", "other" },
			{ "gossip.partner", "other zone" },
			{ "gossip.rude", "other" },
			{ "irl.leave", "" },
			{ "irl.arrive", "" },
			{ "irl.afk", "" },
			{ "irl.back", "" },
			{ "irl.misc", "" },
			// Town conversations between two idle hot bots (hot hunting 2.0 phase 4, FPC-718): an opener and a reply per topic, and a goodbye.
			{ "talk.open.zone", "other zone" },
			{ "talk.reply.zone", "other zone" },
			{ "talk.open.levelup", "other level" },
			{ "talk.reply.levelup", "other level" },
			{ "talk.open.death", "other zone" },
			{ "talk.reply.death", "other zone" },
			{ "talk.open.drop", "other item" },
			{ "talk.reply.drop", "other item" },
			{ "talk.open.clan", "other clan" },
			{ "talk.reply.clan", "other clan" },
			{ "talk.open.small", "other town" },
			{ "talk.reply.small", "other town" },
			{ "talk.close", "other" },
			// Clan mates answering a real player in clan chat (FPC-761).
			{ "clan.reply.hello", "player" },
			{ "clan.reply.bye", "player" },
			{ "clan.reply.thanks", "player" },
			{ "clan.reply.party.yes", "player level zone" },
			{ "clan.reply.party.no", "player zone" },
			{ "clan.reply.help.yes", "player zone" },
			{ "clan.reply.help.no", "player zone" },
			{ "clan.reply.news", "player" },
			{ "clan.reply.question", "player" },
			{ "clan.reply.talk", "player" },
		};
		for (String[] row : table)
		{
			map.put(row[0], row[1].isEmpty() ? Set.of() : Set.of(row[1].split(" ")));
		}
		return Collections.unmodifiableMap(map);
	}

	private static Map<String, List<String>> orderedParts()
	{
		final Map<String, List<String>> map = new java.util.LinkedHashMap<>();
		map.put("experience", List.of("any"));
		map.put("playstyle", STYLES);
		map.put("life", List.of("any"));
		map.put("quirk", STYLES);
		map.put("goal", GOAL_KINDS);
		return Collections.unmodifiableMap(map);
	}

	/** @return the lines in use (empty until {@link #load} ran) */
	public static LivingLines get()
	{
		return _current;
	}

	/** @param lines the lines to use from now on, or null for none */
	public static void set(LivingLines lines)
	{
		_current = (lines == null) ? EMPTY : lines;
	}

	/**
	 * Reads every file under the folder.
	 * @param root data/living
	 * @param problems told every entry or file that was dropped, and why
	 * @return the lines (empty when the folder is missing)
	 */
	public static LivingLines load(File root, List<String> problems)
	{
		return new LivingLines(readFolder(new File(root, "lines"), true, problems), readFolder(new File(root, "profile"), false, problems));
	}

	private static Map<String, List<Entry>> readFolder(File folder, boolean lines, List<String> problems)
	{
		final Map<String, List<String>> files = new HashMap<>();
		final File[] list = folder.listFiles((dir, name) -> name.endsWith(".txt"));
		if (list == null)
		{
			problems.add(folder.getPath() + ": folder missing");
			return Map.of();
		}
		Arrays.sort(list);
		for (File file : list)
		{
			try
			{
				files.put(file.getName().substring(0, file.getName().length() - 4), Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
			}
			catch (IOException e)
			{
				problems.add(file.getPath() + ": " + e.getMessage());
			}
		}
		return parse(files, lines, problems);
	}

	/**
	 * @param files each file's name (without .txt) and lines
	 * @param lines whether these are chat lines (else profile parts)
	 * @param problems told every entry or file that was dropped, and why
	 * @return the good entries of every known file
	 */
	static Map<String, List<Entry>> parse(Map<String, List<String>> files, boolean lines, List<String> problems)
	{
		final Map<String, List<Entry>> result = new HashMap<>();
		for (Map.Entry<String, List<String>> file : files.entrySet())
		{
			final String name = file.getKey();
			final List<String> tags = lines ? (BLANKS.containsKey(name) ? STYLES : null) : PROFILE_PARTS.get(name);
			if (tags == null)
			{
				problems.add(name + ": unknown file, not read");
				continue;
			}
			final List<Entry> entries = new ArrayList<>();
			final Set<String> seen = new java.util.HashSet<>();
			int number = 0;
			for (String raw : file.getValue())
			{
				number++;
				final String line = raw.strip();
				if (line.isEmpty() || line.startsWith("#"))
				{
					continue;
				}
				final int bar = line.indexOf('|');
				if (bar < 0)
				{
					problems.add(name + ":" + number + ": no '|'");
					continue;
				}
				final String tag = line.substring(0, bar).strip().toLowerCase(Locale.ROOT);
				final String text = line.substring(bar + 1).strip();
				String problem = !tags.contains(tag) ? ("tag '" + tag + "' not allowed") : lines ? lineProblem(name, text) : profileProblem(text);
				if ((problem == null) && !seen.add(text.toLowerCase(Locale.ROOT)))
				{
					problem = "said twice";
				}
				if (problem != null)
				{
					problems.add(name + ":" + number + ": " + problem);
					continue;
				}
				entries.add(new Entry(tag, text));
			}
			result.put(name, List.copyOf(entries));
		}
		return Collections.unmodifiableMap(result);
	}

	/**
	 * @param situation the file
	 * @param text a chat line
	 * @return why it must be dropped, or null when it is fine
	 */
	static String lineProblem(String situation, String text)
	{
		if (text.isEmpty())
		{
			return "empty";
		}
		final int max = situation.startsWith("mood.") ? MAX_MOOD_LINE : situation.startsWith("irl.") ? MAX_IRL_LINE : MAX_LINE;
		if (text.length() > max)
		{
			return "longer than " + max;
		}
		final Set<String> allowed = BLANKS.get(situation);
		final Matcher matcher = BLANK.matcher(text);
		while (matcher.find())
		{
			if (!allowed.contains(matcher.group(1)))
			{
				return "blank {" + matcher.group(1) + "} not allowed here";
			}
		}
		final String bare = BLANK.matcher(text).replaceAll("");
		if ((bare.indexOf('{') >= 0) || (bare.indexOf('}') >= 0))
		{
			return "stray bracket";
		}
		if (bare.chars().anyMatch(Character::isDigit))
		{
			return "a number";
		}
		if (DASH.matcher(text).find())
		{
			return "a dash";
		}
		if (BOT_WORD.matcher(bare).find())
		{
			return "says bot or AI";
		}
		// Shout lines are public: an ad there would look like the town fakes' spam. Whispers may say "cheap".
		if ((situation.startsWith("chat.") || situation.equals("irl.misc")) && LivingChatter.isAd(bare))
		{
			return "an ad";
		}
		return null;
	}

	/**
	 * A line the brain wrote for a town conversation (FPC-718): the same length, dash and bot word rules as the files, numbers
	 * allowed (it may say its real level).
	 * @return why it must be dropped, or null when it is fine
	 */
	public static String spokenProblem(String text)
	{
		if ((text == null) || text.isBlank())
		{
			return "empty";
		}
		if (text.length() > MAX_LINE)
		{
			return "longer than " + MAX_LINE;
		}
		if ((text.indexOf('{') >= 0) || (text.indexOf('}') >= 0))
		{
			return "stray bracket";
		}
		if (DASH.matcher(text).find())
		{
			return "a dash";
		}
		if (BOT_WORD.matcher(text).find())
		{
			return "says bot or AI";
		}
		if (LivingChatter.isAd(text))
		{
			return "an ad";
		}
		return null;
	}

	/**
	 * @param text a profile piece
	 * @return why it must be dropped, or null when it is fine
	 */
	static String profileProblem(String text)
	{
		if (!text.startsWith("you "))
		{
			return "does not start with 'you'";
		}
		if (text.split("\\s+").length > MAX_PROFILE_WORDS)
		{
			return "longer than " + MAX_PROFILE_WORDS + " words";
		}
		if ((text.indexOf('{') >= 0) || DASH.matcher(text).find())
		{
			return "a bracket or a dash";
		}
		return null;
	}

	/**
	 * @param traits the bot's personality, or null
	 * @return the tags of the lines that fit it ("any" always)
	 */
	public static Set<String> styles(BotTraits traits)
	{
		final Set<String> styles = new LinkedHashSet<>();
		if (traits != null)
		{
			if (traits.sociability() >= LivingVoice.HIGH_TRAIT)
			{
				styles.add("warm");
			}
			else if (traits.sociability() <= LivingVoice.LOW_TRAIT)
			{
				styles.add("quiet");
			}
			if (traits.aggression() >= LivingVoice.HIGH_TRAIT)
			{
				styles.add("blunt");
			}
			else if (traits.aggression() <= LivingVoice.LOW_TRAIT)
			{
				styles.add("polite");
			}
		}
		styles.add("any");
		return styles;
	}

	/**
	 * @param situation the file
	 * @return how many good lines it has
	 */
	public int count(String situation)
	{
		final List<Entry> entries = _lines.get(situation);
		return (entries == null) ? 0 : entries.size();
	}

	/**
	 * A line for the bot, filled in. Lines of its own style come first, then any; a line said in the last
	 * {@link #REUSE_MS} is skipped while another is left. The picked line is marked as said.
	 * @param situation the file
	 * @param traits the bot's personality, or null
	 * @param blanks what each blank is filled with; a line with a blank that has no value here is not picked
	 * @param random the dice
	 * @param now the time (real clock)
	 * @return the line, or null when the situation has none that fits
	 */
	public String pick(String situation, BotTraits traits, Map<String, String> blanks, Random random, long now)
	{
		final List<Entry> fitting = fitting(situation, traits, blanks);
		if (fitting.isEmpty())
		{
			return null;
		}
		final List<Entry> fresh = new ArrayList<>();
		Entry oldest = null;
		long oldestAt = Long.MAX_VALUE;
		for (Entry entry : fitting)
		{
			final long at = _usedAt.getOrDefault(entry.text(), 0L);
			if ((now - at) >= REUSE_MS)
			{
				fresh.add(entry);
			}
			if (at < oldestAt)
			{
				oldestAt = at;
				oldest = entry;
			}
		}
		final Entry chosen = fresh.isEmpty() ? oldest : fresh.get(random.nextInt(fresh.size()));
		_usedAt.put(chosen.text(), now);
		return fill(chosen.text(), blanks);
	}

	/**
	 * A few lines of the bot's style, filled in, for the brain to copy the tone from (not marked as said).
	 * @return up to count lines
	 */
	public List<String> examples(String situation, BotTraits traits, Map<String, String> blanks, int count, Random random)
	{
		final List<Entry> fitting = new ArrayList<>(fitting(situation, traits, blanks));
		Collections.shuffle(fitting, random);
		final List<String> examples = new ArrayList<>();
		for (int i = 0; (i < fitting.size()) && (examples.size() < count); i++)
		{
			examples.add(fill(fitting.get(i).text(), blanks));
		}
		return examples;
	}

	private List<Entry> fitting(String situation, BotTraits traits, Map<String, String> blanks)
	{
		final List<Entry> entries = _lines.get(situation);
		if ((entries == null) || entries.isEmpty())
		{
			return List.of();
		}
		final Set<String> styles = styles(traits);
		final List<Entry> own = new ArrayList<>();
		final List<Entry> any = new ArrayList<>();
		for (Entry entry : entries)
		{
			if (!styles.contains(entry.tag()) || !filled(entry.text(), blanks))
			{
				continue;
			}
			(entry.tag().equals("any") ? any : own).add(entry);
		}
		// Its own style when it has one (a warm bot sounds warm), else the lines that fit everyone.
		return own.isEmpty() ? any : (any.isEmpty() ? own : concat(own, any));
	}

	private static List<Entry> concat(List<Entry> a, List<Entry> b)
	{
		final List<Entry> all = new ArrayList<>(a);
		all.addAll(b);
		return all;
	}

	private static boolean filled(String text, Map<String, String> blanks)
	{
		final Matcher matcher = BLANK.matcher(text);
		while (matcher.find())
		{
			final String value = (blanks == null) ? null : blanks.get(matcher.group(1));
			if ((value == null) || value.isBlank())
			{
				return false;
			}
		}
		return true;
	}

	/**
	 * @param text a line with blanks
	 * @param blanks the values
	 * @return the line with every blank filled in
	 */
	static String fill(String text, Map<String, String> blanks)
	{
		final Matcher matcher = BLANK.matcher(text);
		final StringBuilder sb = new StringBuilder();
		while (matcher.find())
		{
			final String value = blanks.get(matcher.group(1));
			matcher.appendReplacement(sb, Matcher.quoteReplacement(value == null ? "" : value.strip()));
		}
		matcher.appendTail(sb);
		return sb.toString();
	}

	/**
	 * Who "plays" the bot: one piece of each profile part, picked from its id (the same every time, so nothing is saved).
	 * @param botId the bot
	 * @param traits its personality, or null
	 * @param classId its class
	 * @return the pieces joined, or empty when there are none
	 */
	public String profile(long botId, BotTraits traits, int classId)
	{
		final Set<String> styles = styles(traits);
		final String kind = goalKind(classId);
		final List<String> pieces = new ArrayList<>();
		int part = 0;
		for (Map.Entry<String, List<String>> entry : PROFILE_PARTS.entrySet())
		{
			part++;
			final List<Entry> entries = _profile.get(entry.getKey());
			if ((entries == null) || entries.isEmpty())
			{
				continue;
			}
			final List<Entry> fitting = new ArrayList<>();
			for (Entry piece : entries)
			{
				if (entry.getKey().equals("goal") ? piece.tag().equals(kind) : (piece.tag().equals("any") || styles.contains(piece.tag())))
				{
					fitting.add(piece);
				}
			}
			if (!fitting.isEmpty())
			{
				final Random dice = new Random((botId * 0x9E3779B97F4A7C15L) ^ (part * 0x632BE59BD9B4E019L));
				pieces.add(fitting.get(dice.nextInt(fitting.size())).text());
			}
		}
		return String.join(", ", pieces);
	}

	/**
	 * @param activity the bot's activity (the ColdLife names)
	 * @return the chat file for a free chat line about it
	 */
	public static String chatSituation(String activity)
	{
		switch ((activity == null) ? "" : activity)
		{
			case "hunting":
				return "chat.hunting";
			case "resting":
				return "chat.resting";
			case "escaping":
			case "walking_to_town":
			case "to_zone":
			case "to_town":
			case "craft_return":
				return "chat.travelling";
			case "in_town":
			case "afk":
			case "dead":
			case "gear_shop":
			case "gear_meet":
			case "delivering":
			case "race_track":
				return "chat.town";
			case "class_master":
			case "trainer":
			case "newbie_guide":
				return "chat.skills";
			case "crafting":
			case "gear_craft":
				return "chat.crafting";
			case "fishing":
				return "chat.fishing";
			case "raiding":
				return "chat.raiding";
			case "sieging":
				return "chat.sieging";
			case "clan quest":
				return "chat.clan";
			default:
				return "chat.general";
		}
	}

	private static final Set<Integer> CRAFTERS = Set.of(53, 54, 55, 56, 57, 117, 118);
	private static final Set<Integer> SUMMONERS = Set.of(14, 28, 41, 96, 104, 111);
	private static final Set<Integer> HEALERS = Set.of(15, 16, 97, 29, 30, 105, 42, 43, 112);
	private static final Set<Integer> BUFFERS = Set.of(17, 98, 21, 100, 34, 107, 51, 115, 52, 116);
	private static final Set<Integer> ARCHERS = Set.of(9, 24, 37, 92, 102, 109);
	private static final Set<Integer> DAGGERS = Set.of(7, 8, 93, 22, 23, 101, 35, 36, 108);
	private static final Set<Integer> MYSTICS = Set.of(10, 11, 12, 13, 25, 26, 27, 38, 39, 40, 49, 50, 94, 95, 103, 110);

	/**
	 * @param classId a class id
	 * @return the kind of character for the goal pieces: fighter, archer, dagger, mage, summoner, healer, buffer or crafter
	 */
	public static String goalKind(int classId)
	{
		if (CRAFTERS.contains(classId))
		{
			return "crafter";
		}
		if (SUMMONERS.contains(classId))
		{
			return "summoner";
		}
		if (HEALERS.contains(classId))
		{
			return "healer";
		}
		if (BUFFERS.contains(classId))
		{
			return "buffer";
		}
		if (ARCHERS.contains(classId))
		{
			return "archer";
		}
		if (DAGGERS.contains(classId))
		{
			return "dagger";
		}
		return MYSTICS.contains(classId) ? "mage" : "fighter";
	}
}
