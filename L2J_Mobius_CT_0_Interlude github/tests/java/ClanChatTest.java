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

import java.util.List;
import java.util.Set;

import org.l2jmobius.gameserver.livingpop.ClanChatTalk;
import org.l2jmobius.gameserver.livingpop.ClanChatTalk.Kind;
import org.l2jmobius.gameserver.livingpop.ClanRecruitChat;
import org.l2jmobius.gameserver.livingpop.ClanRecruitChat.Ad;
import org.l2jmobius.gameserver.livingpop.ClanRecruitChat.Role;

/**
 * Clan recruiting in chat (FPC-760) and clan chat answers (FPC-761): what a player's recruiting line asks for, what whispers ask a bot into a
 * clan or say yes to its offer, and what kind of line a player says in clan chat. Pure classes.
 */
public class ClanChatTest
{
	private static int checks;
	private static int failures;

	public static void main(String[] args)
	{
		// Recruiting lines.
		check("clan is recruiting", ClanRecruitChat.isRecruiting("Dawn is recruiting"));
		check("recruiting for my clan", ClanRecruitChat.isRecruiting("recruiting for my clan"));
		check("we recruit healers", ClanRecruitChat.isRecruiting("we recruit healers 40+"));
		check("lfp to join my clan", ClanRecruitChat.isRecruiting("lfp to join my clan"));
		check("our clan needs a tank", ClanRecruitChat.isRecruiting("our clan needs a tank"));
		check("lf members", ClanRecruitChat.isRecruiting("LF members, active clan, pm me"));
		check("a player looking for a clan is not recruiting", !ClanRecruitChat.isRecruiting("any clan recruiting?") && !ClanRecruitChat.isRecruiting("lf clan, lvl 30 bishop") && !ClanRecruitChat.isRecruiting("can i join your clan"));
		check("a party call is not recruiting", !ClanRecruitChat.isRecruiting("lfp tank for cruma") && !ClanRecruitChat.isRecruiting("wts ssd"));

		final Ad healers = ClanRecruitChat.read("we recruit healers 40+");
		check("healers 40 and up", healers.roles().equals(Set.of(Role.HEALER)) && (healers.minLevel() == 40) && (healers.maxLevel() == 0));
		final Ad range = ClanRecruitChat.read("Dawn recruiting tank and bishop lvl 20-35");
		check("tank and healer 20 to 35", range.roles().equals(Set.of(Role.TANK, Role.HEALER)) && (range.minLevel() == 20) && (range.maxLevel() == 35));
		final Ad any = ClanRecruitChat.read("Dawn is recruiting, all welcome");
		check("no roles, no levels", any.roles().isEmpty() && (any.minLevel() == 0) && (any.maxLevel() == 0));
		final Ad level = ClanRecruitChat.read("recruiting dd level 52");
		check("a single level means and up", (level.minLevel() == 52) && level.roles().contains(Role.DAMAGE));
		check("a word that holds a role word is not one", !ClanRecruitChat.read("recruiting, healthy active clan").roles().contains(Role.HEALER));
		check("the fit: role and level", healers.fits(Set.of(Role.HEALER), 45) && !healers.fits(Set.of(Role.HEALER), 39) && !healers.fits(Set.of(Role.TANK), 45));
		check("the fit: any role", any.fits(Set.of(Role.ARCHER, Role.DAMAGE), 5));
		check("the fit: range", range.fits(Set.of(Role.TANK), 35) && !range.fits(Set.of(Role.TANK), 36));
		check("a nuker is a mage and damage", ClanRecruitChat.rolesOf("NUKER", "SORCERER").containsAll(List.of(Role.MAGE, Role.DAMAGE)));
		check("a warsmith crafts", ClanRecruitChat.rolesOf("WARRIOR", "WARSMITH").contains(Role.CRAFTER));
		check("a bounty hunter spoils", ClanRecruitChat.rolesOf("BOUNTY_HUNTER", "BOUNTY_HUNTER").contains(Role.SPOILER));

		// Whispers.
		check("join my clan", ClanRecruitChat.isInvite("join my clan"));
		check("wanna join us", ClanRecruitChat.isInvite("hey wanna join us?"));
		check("want to join my clan", ClanRecruitChat.isInvite("do you want to join my clan?"));
		check("come into our clan", ClanRecruitChat.isInvite("come in our clan"));
		check("a party ask is not a clan invite", !ClanRecruitChat.isInvite("wanna party?") && !ClanRecruitChat.isInvite("join my party"));
		check("yes words", ClanRecruitChat.isYes("sure") && ClanRecruitChat.isYes("yes welcome!") && ClanRecruitChat.isYes("inv") && ClanRecruitChat.isYes("ok sending invite"));
		check("a no is not a yes", !ClanRecruitChat.isYes("sorry we are full") && !ClanRecruitChat.isYes("no") && !ClanRecruitChat.isYes("ok no thanks"));
		check("a long line is not a yes", !ClanRecruitChat.isYes("sure but first tell me what you have been doing all day long ok"));
		check("an offer fills its blanks", ClanRecruitChat.fill("{clan} recruiting? im {level} {class}", "Dawn", 41, "Bishop").equals("Dawn recruiting? im 41 Bishop"));

		// Clan chat.
		check("hello", (ClanChatTalk.kind("hi all") == Kind.HELLO) && (ClanChatTalk.kind("Hey guys") == Kind.HELLO) && (ClanChatTalk.kind("o/") == Kind.HELLO));
		check("bye", (ClanChatTalk.kind("gn all") == Kind.BYE) && (ClanChatTalk.kind("gtg, cya") == Kind.BYE) && (ClanChatTalk.kind("logging off now") == Kind.BYE));
		check("thanks", ClanChatTalk.kind("ty!") == Kind.THANKS);
		check("party", (ClanChatTalk.kind("anyone want to party?") == Kind.PARTY) && (ClanChatTalk.kind("pt?") == Kind.PARTY) && (ClanChatTalk.kind("lfp cruma") == Kind.PARTY) && (ClanChatTalk.kind("who wants to hunt") == Kind.PARTY));
		check("help", (ClanChatTalk.kind("help! pk at dion") == Kind.HELP) && (ClanChatTalk.kind("anyone near giran? need a res") == Kind.HELP));
		check("where", (ClanChatTalk.kind("where are you guys?") == Kind.WHERE) && (ClanChatTalk.kind("wyd") == Kind.WHERE) && (ClanChatTalk.kind("how's everyone") == Kind.WHERE));
		check("news", (ClanChatTalk.kind("ding 40!") == Kind.NEWS) && (ClanChatTalk.kind("finally got my 2nd class") == Kind.NEWS));
		check("a question", ClanChatTalk.kind("is cruma good at 35?") == Kind.QUESTION);
		check("talk", ClanChatTalk.kind("this server is fun") == Kind.TALK);
		final List<String> mates = List.of("Aria", "Ariandor", "Kel");
		check("a named mate", "Ariandor".equals(ClanChatTalk.named("ariandor where are u", mates)) && "Aria".equals(ClanChatTalk.named("hey Aria!", mates)));
		check("a name inside a word is not named", (ClanChatTalk.named("im at the arena", mates) == null) && (ClanChatTalk.named("kelp", mates) == null));
		check("two letter names are not read", ClanChatTalk.named("al is here", List.of("Al")) == null);
		check("party level gap", ClanChatTalk.partyLevel(30, 40, 10) && !ClanChatTalk.partyLevel(29, 40, 10));

		System.out.println("ClanChatTest: " + (checks - failures) + "/" + checks + " checks passed");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static void check(String what, boolean ok)
	{
		checks++;
		if (!ok)
		{
			failures++;
			System.out.println("FAIL: " + what);
		}
	}
}
