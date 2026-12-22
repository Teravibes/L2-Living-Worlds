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

import org.l2jmobius.gameserver.livingpop.PartySeekRules;

/**
 * How bots answer players who look for a group or for members ({@link PartySeekRules}, FPC-774 to 776): who answers a
 * shout for members, how likely a bot is picked, and that every line names its level and class. Pure class.
 */
public class PartySeekRulesTest
{
	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		check("a named class takes only that class", PartySeekRules.fitsRecruit("HEALER", 16, null, "HEALER", 16, "HUMAN") && !PartySeekRules.fitsRecruit("HEALER", 16, null, "HEALER", 30, "ELF"));
		check("a role takes any class of the role", PartySeekRules.fitsRecruit("HEALER", 0, null, "HEALER", 30, "ELF") && !PartySeekRules.fitsRecruit("HEALER", 0, null, "TANK", 5, "HUMAN"));
		check("a race word narrows the role", PartySeekRules.fitsRecruit("ARCHER", 0, "ELF", "ARCHER", 22, "ELF") && !PartySeekRules.fitsRecruit("ARCHER", 0, "ELF", "ARCHER", 8, "HUMAN"));
		check("no role asked fits nobody", !PartySeekRules.fitsRecruit(null, 0, null, "TANK", 5, "HUMAN"));
		check("a bot that wants a group is likelier, one out hunting more than one in town", (PartySeekRules.weight(true, true) > PartySeekRules.weight(false, true)) && (PartySeekRules.weight(false, true) > PartySeekRules.weight(false, false)) && (PartySeekRules.weight(false, false) > 0.0));
		check("role words", PartySeekRules.roleWord("HEALER").equals("healer") && PartySeekRules.roleWord("DANCER").equals("bd") && PartySeekRules.roleWord("WARRIOR").equals("dd") && PartySeekRules.roleWord(null).equals("dd"));
		check("a level ask fits 5 levels either way", PartySeekRules.SEEK_LEVEL_FIT == 5);
		final Random random = new Random(7);
		for (int i = 0; i < 20; i++)
		{
			check("room chat names level and class", contains(PartySeekRules.roomChatLine(41, "Shillien Knight", random), "41", "Shillien Knight"));
			check("room whisper names level and class", contains(PartySeekRules.roomWhisperLine(41, "Shillien Knight", random), "41", "Shillien Knight"));
			check("join line names level and class", contains(PartySeekRules.joinLine(41, "Shillien Knight", random), "41", "Shillien Knight"));
			check("recruit line names the role, level and class", contains(PartySeekRules.recruitLine("healer", 40, "Bishop", random), "40", "Bishop"));
			final String seat = PartySeekRules.seatLine(1, "Cruma Tower", 31, 51, true, true, random);
			check("an unasked seat offer says where and the levels", contains(seat, "Cruma Tower", "31-51"));
			check("a member that does not lead says it tells the leader", PartySeekRules.seatLine(2, "Cruma Tower", 31, 51, false, false, random).endsWith("ill tell our lead"));
		}
		check("no place: no dangling 'at'", !PartySeekRules.seatLine(1, "", 31, 51, true, true, new Random(1)).contains(" at "));
		check("no line uses a double dash", !PartySeekRules.seatLine(3, "Cruma Tower", 31, 51, false, true, new Random(2)).contains("--"));
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static boolean contains(String line, String... parts)
	{
		for (String part : parts)
		{
			if (!line.contains(part))
			{
				return false;
			}
		}
		return true;
	}

	private static void check(String name, boolean ok)
	{
		checks++;
		if (!ok)
		{
			failures++;
			System.out.println("FAIL: " + name);
		}
	}
}
