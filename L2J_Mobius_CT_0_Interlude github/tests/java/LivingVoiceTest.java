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

import java.util.Random;

import org.l2jmobius.gameserver.modules.Json;
import org.l2jmobius.gameserver.livingpop.BotTraits;
import org.l2jmobius.gameserver.livingpop.LivingVoice;
import org.l2jmobius.gameserver.livingpop.LivingVoice.Mood;
import org.l2jmobius.gameserver.livingpop.Relationships;
import org.l2jmobius.gameserver.livingpop.Relationships.Memory;
import org.l2jmobius.gameserver.livingpop.Relationships.Moment;

/**
 * How a living bot talks to a player it knows ({@link LivingVoice}, FPC-413): the mood follows what happened, a big
 * moment is brought up once, the brain gets one fact and the last few lines (all of them in full mode), and the JSON
 * survives odd text. Pure classes.
 */
public class LivingVoiceTest
{
	private static final long MINUTE = 60_000L;
	private static final long DAY = 24L * 60L * MINUTE;
	private static final long T0 = 1_000L * DAY;
	private static final BotTraits BLUNT_CHATTY = new BotTraits(80, 50, 50, 80);
	private static final BotTraits QUIET_POLITE = new BotTraits(20, 50, 50, 20);

	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args) throws Exception
	{
		testMood();
		testMoments();
		testFacts();
		testJson();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static void testMood()
	{
		final Relationships memory = new Relationships();
		check("a stranger is new", LivingVoice.mood(memory.memory(1L, T0)) == Mood.NEW);
		memory.whisper(1L, "Nick", "hi", "yo", T0);
		check("one chat is neutral", LivingVoice.mood(memory.memory(1L, T0)) == Mood.NEUTRAL);
		memory.partyStarted(2L, "Friend", T0);
		memory.partyEnded(2L, null, 60 * MINUTE, T0 + 60 * MINUTE);
		memory.partyStarted(2L, "Friend", T0 + DAY);
		memory.partyEnded(2L, null, 60 * MINUTE, T0 + DAY);
		check("two long parties make a friend", LivingVoice.mood(memory.memory(2L, T0 + DAY)) == Mood.FRIENDLY);
		memory.attacked(3L, "Rude", T0);
		check("an attack makes it cold", LivingVoice.mood(memory.memory(3L, T0)) == Mood.COLD);
		memory.killed(4L, "Pk", T0);
		memory.attacked(4L, "Pk", T0);
		check("a kill makes it hostile", LivingVoice.mood(memory.memory(4L, T0)) == Mood.HOSTILE);
		check("it cools down to cold in time, never back to friendly", LivingVoice.mood(memory.memory(4L, T0 + 100 * DAY)) == Mood.NEUTRAL || LivingVoice.mood(memory.memory(4L, T0 + 100 * DAY)) == Mood.COLD);
		check("traits give style words", LivingVoice.style(BLUNT_CHATTY).contains("chatty") && LivingVoice.style(BLUNT_CHATTY).contains("blunt") && LivingVoice.style(QUIET_POLITE).contains("quiet") && LivingVoice.style(null).equals("casual"));
	}

	private static void testMoments()
	{
		final Relationships memory = new Relationships();
		final Random dice = new Random(7);
		memory.attacked(1L, "Pk", T0);
		memory.killed(1L, "Pk", T0);
		Memory pk = memory.memory(1L, T0 + MINUTE);
		check("a kill after the last chat is a moment", (pk.moment() == Moment.KILLED) && (LivingVoice.momentLine(pk, BLUNT_CHATTY, dice) != null));
		memory.whisper(1L, "Pk", null, LivingVoice.momentLine(pk, BLUNT_CHATTY, dice), T0 + MINUTE);
		check("once said it is not said again", memory.memory(1L, T0 + 2 * MINUTE).moment() == null);
		memory.resurrected(1L, "Pk", T0 + 3 * MINUTE);
		check("a later resurrection is the next moment", memory.memory(1L, T0 + 4 * MINUTE).moment() == Moment.RESURRECTED);
		memory.partyStarted(2L, "Friend", T0);
		memory.partyEnded(2L, null, 30 * MINUTE, T0 + 30 * MINUTE);
		check("a party is a moment", memory.memory(2L, T0 + 31 * MINUTE).moment() == Moment.PARTIED);
		check("an old moment is not brought up", memory.memory(2L, T0 + 5 * DAY).moment() == null);
		memory.whisper(3L, "Chat", "hi", "yo", T0);
		check("plain chat has no moment", (memory.memory(3L, T0).moment() == null) && (LivingVoice.momentLine(memory.memory(3L, T0), null, dice) == null));
		for (Mood mood : Mood.values())
		{
			check("a fallback line for " + mood, !LivingVoice.fallback(mood, dice).isBlank());
		}
	}

	private static void testFacts() throws Exception
	{
		final Relationships memory = new Relationships();
		memory.whisper(1L, "Nick", "hi", "yo", T0);
		check("chat only", LivingVoice.fact(memory.memory(1L, T0), T0).equals("you chatted with this player once before, nothing more"));
		memory.partyStarted(1L, "Nick", T0 + DAY);
		memory.partyEnded(1L, null, 20 * MINUTE, T0 + DAY);
		check("a party beats a chat", LivingVoice.fact(memory.memory(1L, T0 + 3 * DAY), T0 + 3 * DAY).equals("you partied with this player once, last 2 days ago"));
		memory.killed(1L, "Nick", T0 + 3 * DAY);
		check("a kill beats everything", LivingVoice.fact(memory.memory(1L, T0 + 3 * DAY + 3 * 60 * MINUTE), T0 + 3 * DAY + 3 * 60 * MINUTE).equals("this player killed you once, last 3 hours ago"));
		check("full mode lists every fact", LivingVoice.facts(memory.memory(1L, T0 + 3 * DAY), T0 + 3 * DAY).size() == 3);
		check("a stranger", LivingVoice.fact(null, T0).contains("never talked"));
		// A record saved before the event times were kept has the counts but no times: no made-up age.
		final Relationships old = new Relationships();
		old.loadJson(Json.parse("[{\"id\":9,\"name\":\"Pk\",\"met\":1,\"parties\":1,\"attacks\":1,\"kills\":1,\"res\":1,\"resent\":40,\"resentAt\":" + T0 + "}]"));
		final Memory pk = old.memory(9L, T0);
		check("an old record's fact has no age", LivingVoice.fact(pk, T0).equals("this player killed you once"));
		check("an old record's facts have no age", LivingVoice.facts(pk, T0).stream().noneMatch(f -> f.contains("ago") || f.contains("last")));
		check("an old record has no moment", pk.moment() == null);
	}

	private static void testJson() throws Exception
	{
		final Relationships memory = new Relationships();
		for (int i = 0; i < 10; i++)
		{
			memory.whisper(1L, "Nick", "line \"" + i + "\" é", null, T0 + i);
		}
		final Memory nick = memory.memory(1L, T0 + 10);
		final Object shortJson = Json.parse(LivingVoice.toJson(nick, BLUNT_CHATTY, T0 + 10, false, "ty for the res"));
		check("the short JSON reads back", shortJson instanceof java.util.Map<?, ?>);
		final java.util.Map<?, ?> map = (java.util.Map<?, ?>) shortJson;
		check("short mode sends the last 4 lines", (map.get("lines") instanceof java.util.List<?> lines) && (lines.size() == 4) && String.valueOf(((java.util.Map<?, ?>) lines.get(3)).get("text")).equals("line \"9\" é"));
		check("short mode has the mood, one fact and what was said", "neutral".equals(map.get("mood")) && (map.get("fact") instanceof String) && "ty for the res".equals(map.get("said")) && !map.containsKey("facts"));
		final java.util.Map<?, ?> full = (java.util.Map<?, ?>) Json.parse(LivingVoice.toJson(nick, null, T0 + 10, true, null));
		check("full mode sends all lines and every fact", (full.get("lines") instanceof java.util.List<?> all) && (all.size() == 10) && (full.get("facts") instanceof java.util.List<?>) && !full.containsKey("said"));
		final java.util.Map<?, ?> stranger = (java.util.Map<?, ?>) Json.parse(LivingVoice.toJson(null, null, T0, false, null));
		check("a stranger is new with no lines", "new".equals(stranger.get("mood")) && ((java.util.List<?>) stranger.get("lines")).isEmpty());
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
