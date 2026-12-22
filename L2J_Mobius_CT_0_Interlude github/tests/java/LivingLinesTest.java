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

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.l2jmobius.gameserver.livingpop.BotTraits;
import org.l2jmobius.gameserver.livingpop.LivingChatter;
import org.l2jmobius.gameserver.livingpop.LivingLines;
import org.l2jmobius.gameserver.livingpop.LivingVoice;
import org.l2jmobius.gameserver.livingpop.Relationships;

/**
 * The living bots' prewritten lines and profiles ({@link LivingLines}, FPC-416): every file in the repository reads
 * clean, a bad line is dropped with a reason, lines fit the bot's personality, are filled in and not repeated soon, and a
 * bot's profile never changes. Pure classes.
 */
public class LivingLinesTest
{
	private static final long HOUR = 3_600_000L;
	private static final BotTraits WARM = new BotTraits(80, 50, 50, 50);
	private static final BotTraits BLUNT = new BotTraits(50, 50, 50, 80);

	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args) throws Exception
	{
		// Every shipped file reads without a single dropped entry.
		final List<String> problems = new ArrayList<>();
		final LivingLines shipped = LivingLines.load(new File("dist/game/data/living"), problems);
		for (String problem : problems)
		{
			System.out.println("  shipped: " + problem);
		}
		check("every shipped line is good", problems.isEmpty());
		check("every situation has lines", (shipped.count("moment.killed") >= 30) && (shipped.count("chat.hunting") >= 30) && (shipped.count("irl.leave") > 0) && (shipped.count("gossip.helper") > 0));
		// Town conversations (FPC-718): every talk file is read, 40 lines each.
		for (String talk : new String[]
		{
			"talk.open.zone",
			"talk.reply.zone",
			"talk.open.levelup",
			"talk.reply.levelup",
			"talk.open.death",
			"talk.reply.death",
			"talk.open.drop",
			"talk.reply.drop",
			"talk.open.clan",
			"talk.reply.clan",
			"talk.open.small",
			"talk.reply.small",
			"talk.close"
		})
		{
			check("talk lines " + talk, shipped.count(talk) == 40);
		}
		// Clan chat answers (FPC-761): every file is read, 20 lines each.
		for (String reply : new String[]
		{
			"clan.reply.hello",
			"clan.reply.bye",
			"clan.reply.thanks",
			"clan.reply.party.yes",
			"clan.reply.party.no",
			"clan.reply.help.yes",
			"clan.reply.help.no",
			"clan.reply.news",
			"clan.reply.question",
			"clan.reply.talk"
		})
		{
			check("clan reply lines " + reply, shipped.count(reply) == 20);
		}
		check("a brain talk line with a level is fine", LivingLines.spokenProblem("grats on level 40 man") == null);
		check("a brain talk line with a dash is not", LivingLines.spokenProblem("nice \u2014 grats") != null);
		check("a brain talk line that says bot is not", LivingLines.spokenProblem("are you a bot") != null);
		check("a long brain talk line is not", LivingLines.spokenProblem("a".repeat(81)) != null);

		// Bad entries are dropped with a reason.
		final File root = Files.createTempDirectory("livinglines").toFile();
		final File lines = new File(root, "lines");
		final File profile = new File(root, "profile");
		lines.mkdirs();
		profile.mkdirs();
		write(new File(lines, "chat.hunting.txt"), "# a comment", "any | good line in {zone}", "any | wrong blank {player}", "any | im level 40", "any | wts ssd", "any | a dash \u2014 here", "any | i am a bot lol", "loud | bad tag", "any | good line in {zone}", "warm | so much fun in {zone}", "blunt | {zone} mobs hit like trucks", "any | " + "a".repeat(81));
		write(new File(lines, "moment.killed.txt"), "any | u picked a cheap time to kill me {player}");
		write(new File(lines, "nonsense.txt"), "any | hi");
		write(new File(lines, "moment.resurrected.txt"), "any | ty for the res {player}, that was {ago}");
		write(new File(lines, "mood.new.txt"), "any | hi there");
		write(new File(profile, "goal.txt"), "healer | you want to keep the party alive", "mage | you want to burn everything", "healer | i want to heal");
		write(new File(profile, "life.txt"), "any | you work days and play evenings");
		final List<String> found = new ArrayList<>();
		final LivingLines test = LivingLines.load(root, found);
		check("bad lines are dropped", test.count("chat.hunting") == 3);
		check("each drop says why", found.stream().filter(p -> p.startsWith("chat.hunting")).count() == 8);
		check("an unknown file is not read", found.stream().anyMatch(p -> p.startsWith("nonsense")));
		check("a whisper may say cheap", test.count("moment.killed") == 1);

		// Picking: its own style first, blanks filled, no line with a missing blank, no quick repeat.
		final Random dice = new Random(7);
		final Map<String, String> zone = Map.of("zone", "Cruma Tower");
		final Set<String> warm = new HashSet<>();
		for (int i = 0; i < 40; i++)
		{
			warm.add(test.pick("chat.hunting", WARM, zone, dice, i * 13L * HOUR));
		}
		check("a warm bot says warm lines and lines for anyone, filled in", warm.equals(Set.of("so much fun in Cruma Tower", "good line in Cruma Tower")));
		check("a line with no value for its blank is never picked", test.pick("chat.hunting", BLUNT, Map.of(), dice, 0L) == null);
		final String first = test.pick("chat.hunting", BLUNT, zone, dice, 1000L * HOUR);
		final String second = test.pick("chat.hunting", BLUNT, zone, dice, 1000L * HOUR + 1L);
		check("a line just said waits while another is left", !first.equals(second));
		check("an empty situation gives nothing", test.pick("chat.fishing", WARM, Map.of(), dice, 0L) == null);
		check("examples are filled in", test.examples("chat.hunting", BLUNT, zone, 5, dice).contains("Cruma Tower mobs hit like trucks"));

		// The bank feeds the whisper opener and the mood reply; the built in lines stay when it has none.
		final Relationships memory = new Relationships();
		memory.resurrected(5L, "Nick", 100L * HOUR);
		final Relationships.Memory raised = memory.memory(5L, 100L * HOUR + 60_000L);
		check("the opener comes from the bank, filled in", "ty for the res Nick, that was just now".equals(LivingVoice.momentLine(raised, WARM, dice, test, "Nick", 100L * HOUR + 60_000L)));
		check("without bank lines the built in opener stays", LivingVoice.momentLine(raised, WARM, dice, LivingLines.get(), "Nick", 100L * HOUR) != null);
		check("the mood reply comes from the bank", "hi there".equals(LivingVoice.fallback(LivingVoice.Mood.NEW, WARM, dice, test, "Nick", 0L)) && (LivingVoice.fallback(LivingVoice.Mood.COLD, WARM, dice, test, "Nick", 0L) != null));
		check("the profile goes to the brain", LivingVoice.toJson(raised, WARM, 0L, false, null, "you play at night").contains("\"profile\":\"you play at night\""));
		check("free chat follows the activity", LivingLines.chatSituation("hunting").equals("chat.hunting") && LivingLines.chatSituation("to_zone").equals("chat.travelling") && LivingLines.chatSituation(null).equals("chat.general"));

		// Gossip: what is passed on, never past the caps, saved, and in the facts.
		final Relationships teller = new Relationships();
		teller.killed(9L, "Pk", 0L);
		check("a kill is worth telling", "killer".equals(Relationships.gossipKind(teller.all().get(0))));
		teller.resurrected(8L, "Healer", 0L);
		check("a res is worth telling", "helper".equals(Relationships.gossipKind(teller.get(8L, 0L))));
		teller.whisper(7L, "Chatter", "hi", "hey", 0L);
		check("a chat is not worth telling", Relationships.gossipKind(teller.get(7L, 0L)) == null);
		final Relationships listener = new Relationships();
		check("a clanmate takes it in", listener.heard(9L, "Pk", "killer", "Dravyn", 100, 0, 0L));
		final Relationships.Memory heard = listener.memory(9L, 0L);
		check("gossip makes it wary, never hostile", (heard.resentment() == 20) && (LivingVoice.mood(heard) == LivingVoice.Mood.COLD));
		listener.heard(9L, "Pk", "killer", "Mirella", 100, 0, 0L);
		check("more gossip stays under the cap", listener.memory(9L, 0L).resentment() == 20);
		check("it says who told it", LivingVoice.fact(heard, 0L).equals("your clanmate Dravyn told you this player kills people, but you never talked to them yourself"));
		final Relationships saved = new Relationships();
		saved.loadJson(org.l2jmobius.gameserver.modules.Json.parse(listener.toJson()));
		check("gossip survives a save", (saved.memory(9L, 0L).heard() == 2) && "Mirella".equals(saved.memory(9L, 0L).heardFrom()) && "killer".equals(saved.memory(9L, 0L).heardKind()));
		listener.heard(8L, "Healer", "helper", "Dravyn", 0, 90, 0L);
		check("good gossip makes it friendly", LivingVoice.mood(listener.memory(8L, 0L)) == LivingVoice.Mood.FRIENDLY);
		final Relationships full = new Relationships();
		for (long id = 100; id < (100 + Relationships.MAX_PLAYERS); id++)
		{
			full.whisper(id, "P" + id, "hi", "hey", 0L);
		}
		check("gossip never pushes out a real memory", !full.heard(9L, "Pk", "killer", "Dravyn", 100, 0, 0L) && (full.size() == Relationships.MAX_PLAYERS));

		// Real life in clan chat follows what the bot really does.
		check("logging off says goodbye", "irl.leave".equals(LivingChatter.presenceLine(LivingChatter.Presence.ON, LivingChatter.Presence.OFF, 0, false)) && "irl.leave".equals(LivingChatter.presenceLine(LivingChatter.Presence.AFK, LivingChatter.Presence.OFF, 0, true)));
		check("logging in says hello", "irl.arrive".equals(LivingChatter.presenceLine(LivingChatter.Presence.OFF, LivingChatter.Presence.ON, 0, false)));
		check("away a while says afk, once", (LivingChatter.presenceLine(LivingChatter.Presence.ON, LivingChatter.Presence.AFK, 1, false) == null) && "irl.afk".equals(LivingChatter.presenceLine(LivingChatter.Presence.AFK, LivingChatter.Presence.AFK, 2, false)) && (LivingChatter.presenceLine(LivingChatter.Presence.AFK, LivingChatter.Presence.AFK, 3, true) == null));
		check("back only after saying afk", "irl.back".equals(LivingChatter.presenceLine(LivingChatter.Presence.AFK, LivingChatter.Presence.ON, 0, true)) && (LivingChatter.presenceLine(LivingChatter.Presence.AFK, LivingChatter.Presence.ON, 0, false) == null));
		check("nothing on the first pass after a start", LivingChatter.presenceLine(null, LivingChatter.Presence.OFF, 0, false) == null);

		// A player's shout that names a living clan is answered by that clan.
		final Map<Integer, String> clans = Map.of(1, "BloodRaven", 2, "Raven", 3, "Pk", 4, "IronHammer");
		check("a clan named with spaces and caps", LivingChatter.namedClan("Blood Raven ganked me at cruma!!", clans) == 1);
		check("the longest name wins", LivingChatter.namedClan("bloodraven sucks", clans) == 1);
		check("a short name is not looked for", LivingChatter.namedClan("pk in cruma", clans) == -1);
		check("no clan named", LivingChatter.namedClan("anyone at cruma?", clans) == -1);

		// Styles from traits.
		check("styles follow traits", LivingLines.styles(new BotTraits(20, 50, 50, 20)).equals(Set.of("quiet", "polite", "any")) && LivingLines.styles(null).equals(Set.of("any")));

		// Profiles: one piece per part, by the class kind, the same every time.
		check("a healer gets a healer goal", test.profile(42L, WARM, 16).equals("you work days and play evenings, you want to keep the party alive"));
		check("a mage gets a mage goal", test.profile(42L, WARM, 12).endsWith("you want to burn everything"));
		check("the shipped profile never changes for a bot", shipped.profile(1234L, WARM, 92).equals(shipped.profile(1234L, WARM, 92)) && !shipped.profile(1234L, WARM, 92).isEmpty());
		int distinct = 0;
		final Set<String> seen = new HashSet<>();
		for (long id = 1; id <= 200; id++)
		{
			if (seen.add(shipped.profile(id, BLUNT, 0)))
			{
				distinct++;
			}
		}
		check("bots get different profiles", distinct > 190);
		check("class kinds", LivingLines.goalKind(92).equals("archer") && LivingLines.goalKind(93).equals("dagger") && LivingLines.goalKind(116).equals("buffer") && LivingLines.goalKind(118).equals("crafter") && LivingLines.goalKind(96).equals("summoner") && LivingLines.goalKind(97).equals("healer") && LivingLines.goalKind(94).equals("mage") && LivingLines.goalKind(88).equals("fighter"));

		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static void write(File file, String... lines) throws Exception
	{
		Files.write(file.toPath(), List.of(lines), StandardCharsets.UTF_8);
	}

	private static void check(String name, boolean ok)
	{
		checks++;
		if (!ok)
		{
			failures++;
			System.out.println("FAIL " + name);
		}
	}
}
