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

import org.l2jmobius.gameserver.livingpop.PartyRoomRules;
import org.l2jmobius.gameserver.livingpop.PartyRoomRules.Show;

/**
 * What a live bot shows in the party matching window ({@link PartyRoomRules}): the waiting list while alone and
 * wanting a group, a room while it leads a party with seats open, nothing otherwise. Pure class.
 */
public class PartyRoomRulesTest
{
	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		check("alone and wanting a group: waiting list", PartyRoomRules.show(true, 1, true, false, true, false) == Show.WAITING_LIST);
		check("alone and not wanting one: nothing", PartyRoomRules.show(false, 1, true, false, true, false) == Show.NOTHING);
		check("leading a party of 3: a room, wanting or not", (PartyRoomRules.show(false, 3, true, false, true, false) == Show.ROOM) && (PartyRoomRules.show(true, 3, true, false, true, false) == Show.ROOM));
		check("a full party closes the room", (PartyRoomRules.show(true, 9, true, false, true, false) == Show.NOTHING) && (PartyRoomRules.show(true, 8, true, false, true, false) == Show.ROOM));
		check("a member that does not lead shows nothing", PartyRoomRules.show(true, 3, false, false, true, false) == Show.NOTHING);
		check("serving in a player's party shows nothing", PartyRoomRules.show(true, 1, true, true, true, false) == Show.NOTHING);
		check("on the road or in town shows nothing", PartyRoomRules.show(true, 3, true, false, false, false) == Show.NOTHING);
		check("blocked (cursed weapon, answering an invite) shows nothing", PartyRoomRules.show(true, 1, true, false, true, true) == Show.NOTHING);
		check("level range is the gap either way, held to 1 and the server's maximum level", (PartyRoomRules.minLevel(40, 10) == 30) && (PartyRoomRules.maxLevel(40, 10, 80) == 50) && (PartyRoomRules.minLevel(5, 10) == 1) && (PartyRoomRules.maxLevel(76, 10, 80) == 80));
		check("a leader at the maximum level takes its own level", (PartyRoomRules.maxLevel(80, 10, 80) == 80) && (PartyRoomRules.maxLevel(79, 10, 80) == 80));
		check("a leader above a lowered cap still takes its own level", PartyRoomRules.maxLevel(80, 10, 78) == 80);
		check("the config stores MaximumPlayerLevel 80 as 81: the room cap is 80", (PartyRoomRules.playableCap(81) == 80) && (PartyRoomRules.maxLevel(76, 10, PartyRoomRules.playableCap(81)) == 80));
		check("titles", PartyRoomRules.title(null).equals("Hunting party") && PartyRoomRules.title("Cruma Tower").equals("Hunting Cruma Tower") && (PartyRoomRules.title("A very long hunting zone name indeed").length() == 30));
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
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
