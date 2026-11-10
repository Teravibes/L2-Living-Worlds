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

import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.Relationships;
import org.l2jmobius.gameserver.livingpop.Relationships.Relation;

/**
 * What a living bot remembers about players ({@link Relationships}): meetings, parties, attacks and kills move the scores
 * within bounds, resentment fades but keeps a floor after a kill, whisper lines are capped and expire, the least
 * important player is forgotten past the cap, and everything survives a save and load, odd text included. Pure classes.
 */
public class RelationshipsTest
{
	private static final long MINUTE = 60_000L;
	private static final long DAY = 24L * 60L * MINUTE;
	private static final long T0 = 1_000L * DAY;

	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		testWhispers();
		testParties();
		testFights();
		testForgetting();
		testSaving();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static void testWhispers()
	{
		final Relationships memory = new Relationships();
		memory.whisper(7L, "Nick", "hi", "yo", T0);
		memory.whisper(7L, "Nick", "how are you", "fine", T0 + MINUTE);
		Relation nick = memory.get(7L, T0 + MINUTE);
		check("a chat is one meeting", (nick.met() == 1) && (nick.familiarity() == 1));
		check("both sides of the chat are kept in order", (nick.lines().size() == 4) && !nick.lines().get(0).fromBot() && nick.lines().get(1).fromBot() && nick.lines().get(3).text().equals("fine"));
		memory.whisper(7L, "Nick", "back", null, T0 + 10 * MINUTE);
		nick = memory.get(7L, T0 + 10 * MINUTE);
		check("a later chat is another meeting", nick.met() == 2);
		for (int i = 0; i < 20; i++)
		{
			memory.whisper(7L, "Nick", "line " + i, null, T0 + 11 * MINUTE);
		}
		nick = memory.get(7L, T0 + 11 * MINUTE);
		check("at most " + Relationships.MAX_LINES + " lines are kept, the newest", (nick.lines().size() == Relationships.MAX_LINES) && nick.lines().get(Relationships.MAX_LINES - 1).text().equals("line 19"));
		memory.whisper(7L, "Nick", "x".repeat(300), null, T0 + 12 * MINUTE);
		check("a long line is cut", memory.get(7L, T0 + 12 * MINUTE).lines().get(Relationships.MAX_LINES - 1).text().length() == Relationships.MAX_LINE_LENGTH);
		check("lines older than two weeks are gone, the facts stay", memory.get(7L, T0 + 20 * DAY).lines().isEmpty() && (memory.get(7L, T0 + 20 * DAY).met() == 2));
		memory.whisper(8L, null, null, "Hey, want to party?", T0);
		check("the bot's own offer is kept without a player line", memory.get(8L, T0).lines().size() == 1);
		memory.whisper(7L, "NickRenamed", "hi", null, T0 + 21 * DAY);
		check("a renamed player is the same one", memory.get(7L, T0 + 21 * DAY).name().equals("NickRenamed") && (memory.size() == 2));
	}

	private static void testParties()
	{
		final Relationships memory = new Relationships();
		memory.partyStarted(7L, "Nick", T0);
		memory.partyEnded(7L, null, 30 * MINUTE, T0 + 30 * MINUTE);
		Relation nick = memory.get(7L, T0 + 30 * MINUTE);
		check("a party is remembered", (nick.parties() == 1) && (nick.familiarity() == 5) && (nick.partyMs() == 30 * MINUTE) && "Nick".equals(nick.name()));
		check("half an hour together adds trust", nick.trust() == 55);
		memory.partyStarted(7L, "Nick", T0 + DAY);
		memory.partyEnded(7L, null, 10 * 60 * MINUTE, T0 + DAY);
		check("one long party adds at most 10 trust", memory.get(7L, T0 + DAY).trust() == 65);
		for (int i = 0; i < 20; i++)
		{
			memory.partyStarted(7L, "Nick", T0 + 2 * DAY);
			memory.partyEnded(7L, null, 10 * 60 * MINUTE, T0 + 2 * DAY);
		}
		nick = memory.get(7L, T0 + 2 * DAY);
		check("scores stay within 0 to 100", (nick.trust() == 100) && (nick.familiarity() == 100));
	}

	private static void testFights()
	{
		final Relationships memory = new Relationships();
		memory.attacked(9L, "Pk", T0);
		Relation pk = memory.get(9L, T0);
		check("an attack costs trust and breeds resentment", (pk.attacks() == 1) && (pk.trust() == 40) && (pk.resentment() == 15));
		memory.killed(9L, "Pk", T0);
		pk = memory.get(9L, T0);
		check("a kill costs more", (pk.kills() == 1) && (pk.trust() == 20) && (pk.resentment() == 45));
		check("resentment fades by the day", memory.get(9L, T0 + 5 * DAY).resentment() == 35);
		check("but not below the floor of a kill", memory.get(9L, T0 + 100 * DAY).resentment() == 10);
		memory.killed(11L, "Healer", T0);
		memory.resurrected(11L, "Healer", T0);
		final Relation healer = memory.get(11L, T0);
		check("a resurrection adds trust and familiarity, resentment stays", (healer.resurrections() == 1) && (healer.trust() == 40) && (healer.familiarity() == 3) && (healer.resentment() == 30));
		memory.attacked(10L, "Rude", T0);
		check("without a kill it fades away", memory.get(10L, T0 + 100 * DAY).resentment() == 0);
	}

	private static void testForgetting()
	{
		final Relationships memory = new Relationships();
		memory.killed(1L, "Enemy", T0);
		for (long id = 2; id <= Relationships.MAX_PLAYERS + 5; id++)
		{
			memory.whisper(id, "p" + id, "hi", null, T0 + id * MINUTE);
		}
		check("at most " + Relationships.MAX_PLAYERS + " players are remembered", memory.size() == Relationships.MAX_PLAYERS);
		check("the one it cares most about is kept", memory.get(1L, T0) != null);
		check("the earliest small talk is forgotten first", (memory.get(2L, T0) == null) && (memory.get(Relationships.MAX_PLAYERS + 5, T0) != null));
	}

	private static void testSaving()
	{
		final Relationships memory = new Relationships();
		memory.whisper(7L, "Ni\"ck", "a \"quoted\" line\\ with\nnewline and é and 😀", "ok", T0);
		memory.partyStarted(7L, "Ni\"ck", T0);
		memory.partyEnded(7L, null, 12 * MINUTE, T0 + 12 * MINUTE);
		memory.killed(9L, "Pk", T0);
		memory.resurrected(9L, "Pk", T0);
		final ColdBot bot = new ColdBot();
		bot.loadRelationships(memory.toJson());
		final Relation nick = bot.getRelationships().get(7L, T0 + 12 * MINUTE);
		check("the memory survives a save", (nick != null) && nick.name().equals("Ni\"ck") && (nick.parties() == 1) && (nick.trust() == 52) && (nick.partyMs() == 12 * MINUTE));
		check("odd text survives a save", (nick != null) && nick.lines().get(0).text().equals("a \"quoted\" line\\ with newline and é and 😀"));
		check("a kill survives a save", bot.getRelationships().get(9L, T0).kills() == 1);
		check("a resurrection survives a save", bot.getRelationships().get(9L, T0).resurrections() == 1);
		check("nobody remembered saves nothing", new Relationships().toJson() == null);
		final ColdBot broken = new ColdBot();
		broken.loadRelationships("{not json");
		check("an unreadable column starts empty", broken.getRelationships().isEmpty());
		broken.loadRelationships(null);
		check("an empty column starts empty", broken.getRelationships().isEmpty());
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
