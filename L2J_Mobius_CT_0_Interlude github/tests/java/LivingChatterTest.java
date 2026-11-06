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

import org.l2jmobius.gameserver.livingpop.LivingChatter;
import org.l2jmobius.gameserver.livingpop.LivingChatter.Settings;
import org.l2jmobius.gameserver.livingpop.ShoutLog;

/**
 * Free living chat in shout ({@link LivingChatter}, FPC-415): only lines true to the speaker's level and no ads get out,
 * sociable bots talk more, and the cooldowns hold and survive a save. Pure classes.
 */
public class LivingChatterTest
{
	private static final long MINUTE = 60_000L;
	private static final long T0 = 1_000_000L * MINUTE;

	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		check("plain talk passes", "anyone know if cruma is busy rn?".equals(LivingChatter.accept("  anyone know if cruma is busy rn? ", 34)));
		check("its own level passes", LivingChatter.accept("finally lvl 36, cruma here i come", 34) != null);
		check("a level far off is dropped", (LivingChatter.accept("lvl 60 and still no drops", 34) == null) && (LivingChatter.accept("im 52 now lol", 34) == null) && (LivingChatter.accept("my 70 lvl tank says hi", 20) == null));
		check("numbers that are not levels pass", LivingChatter.accept("spent 80k on ssd today", 20) != null);
		check("ads are dropped", (LivingChatter.accept("lfm cruma need healer", 34) == null) && (LivingChatter.accept("wts ssd cheap", 34) == null) && (LivingChatter.accept("anyone? pm me", 34) == null));
		check("a level about a mob or a place passes", (LivingChatter.accept("i killed a level 20 mob lol", 60) != null) && (LivingChatter.accept("anyone know a good lvl 30 spot", 60) != null));
		check("a level ask", LivingChatter.groupAsk("any level 21 around?") == 21);
		check("a spot question", (LivingChatter.spotAsk("where to level at 30?") == 30) && (LivingChatter.spotAsk("good spot for 35") == 35) && (LivingChatter.spotAsk("where should i go to exp") == 0));
		check("not a spot question", LivingChatter.spotAsk("cruma is packed") == -1);
		final java.util.List<String> places = java.util.List.of("Giran", "Cruma Tower", "Ruins of Agony");
		check("a place ask", "Giran".equals(LivingChatter.placeAsk("anyone in giran?", places)) && "Cruma Tower".equals(LivingChatter.placeAsk("anyone near cruma?", places)) && "Ruins of Agony".equals(LivingChatter.placeAsk("anyone at ruins of agony", places)));
		check("an unknown place is no place ask", LivingChatter.placeAsk("anyone in dion?", places) == null);
		final java.util.Map<Integer, String> bosses = java.util.Map.of(29001, "Queen Ant", 29006, "Core");
		check("a raid ask naming a boss", (LivingChatter.raidAsk("anyone going to Queen Ant?", bosses) == 29001) && (LivingChatter.raidAsk("is qa up?", bosses) == 29001) && (LivingChatter.raidAsk("core up?", bosses) == 29006));
		final java.util.Map<Integer, String> castles = java.util.Map.of(3, "Giran", 5, "Aden", 6, "Innadril");
		check("a siege ask", new LivingChatter.CastleAsk(3, true).equals(LivingChatter.castleAsk("who's sieging Giran?", castles)) && new LivingChatter.CastleAsk(0, true).equals(LivingChatter.castleAsk("any siege this week?", castles)));
		check("an owner ask", new LivingChatter.CastleAsk(5, false).equals(LivingChatter.castleAsk("who owns aden?", castles)) && new LivingChatter.CastleAsk(6, false).equals(LivingChatter.castleAsk("who holds heine castle?", castles)));
		check("not a castle ask", (LivingChatter.castleAsk("anyone in giran?", castles) == null) && (LivingChatter.castleAsk("anyone registered for oly?", castles) == null) && new LivingChatter.CastleAsk(3, true).equals(LivingChatter.castleAsk("who is attacking giran?", castles)) && (LivingChatter.castleAsk("aden is nice", castles) == null));
		check("a raid ask naming none", LivingChatter.raidAsk("any raid tonight?", bosses) == 0);
		check("not a raid ask", LivingChatter.raidAsk("cruma is packed", bosses) == -1);
		check("looking for party is a group ask", (LivingChatter.groupAsk("looking for party") == 0) && (LivingChatter.groupAsk("lfp") == 0) && (LivingChatter.groupAsk("lf pt anyone") == 0) && (LivingChatter.groupAsk("need a party") == 0));
		check("a clan ask", LivingChatter.clanAsk("any clan recruiting?") && LivingChatter.clanAsk("looking for clan") && LivingChatter.clanAsk("lf clan") && LivingChatter.clanAsk("anyone recruiting?") && LivingChatter.clanAsk("which clans are taking members?") && LivingChatter.clanAsk("looking for an active clan"));
		check("clan talk is not a clan ask", !LivingChatter.clanAsk("my clan is level 5 now") && !LivingChatter.clanAsk("gg bloodraven"));
		check("an LFM with classes is left to the party recruiting", !LivingChatter.livingAsk("lfm cruma need healer and tank"));
		check("a level ask with a plus", LivingChatter.groupAsk("anyone 20+ wanna duo") == 20);
		check("who is", LivingChatter.groupAsk("who is 21 here") == 21);
		check("a party ask with no level", LivingChatter.groupAsk("anyone wanna party?") == 0);
		check("a level spot question is not a group ask", LivingChatter.groupAsk("anyone know a good lvl 30 spot") == -1);
		check("plain talk is not a group ask", (LivingChatter.groupAsk("cruma is packed today") == -1) && (LivingChatter.groupAsk("lol gg") == -1));
		check("an item count is not a level", (LivingChatter.groupAsk("anyone got 20 adena?") == -1) && (LivingChatter.groupAsk("anyone selling 20 soulshots?") == -1) && (LivingChatter.groupAsk("who has 10 scrolls?") == -1) && (LivingChatter.groupAsk("anyone selling 20 ssd on giran?") == -1));
		check("a level with no group word", (LivingChatter.groupAsk("any lvl 21?") == 21) && (LivingChatter.groupAsk("anyone 20+?") == 20));
		check("a bot cannot claim the level the shout asked for", (LivingChatter.accept("im lvl 80", 20, "any lvl 80 around?") == null) && (LivingChatter.accept("i'm 80 lol", 20, "any lvl 80 around?") == null));
		check("a decline", LivingChatter.declines("nah, busy right now") && LivingChatter.declines("sorry cant, about to log") && LivingChatter.declines("no room atm"));
		check("an offer is no decline", !LivingChatter.declines("sure, inv me") && !LivingChatter.declines("lvl 22 dagger here, wanna duo?") && !LivingChatter.declines("we have room, pm me"));
		check("a question about gear, a build or drops is not a group ask", (LivingChatter.groupAsk("anyone know lvl 30 gear?") == -1) && (LivingChatter.groupAsk("anyone know a good lvl 30 build?") == -1) && (LivingChatter.groupAsk("anyone farming lvl 35 drops?") == -1) && (LivingChatter.groupAsk("anyone know lvl 30 gear on giran?") == -1));
		check("a group word still wins over a topic", LivingChatter.groupAsk("anyone lvl 30 wanna party for drops?") == 30);
		check("any self claim of the asked level is dropped", (LivingChatter.accept("i'm at lvl 80", 20, "any lvl 80 around?") == null) && (LivingChatter.accept("i'm actually lvl 80", 20, "any lvl 80 around?") == null) && (LivingChatter.accept("my char is lvl 80", 20, "any lvl 80 around?") == null));
		check("any no word counts as a decline (the plain offer is said instead)", LivingChatter.declines("no, i can't join") && LivingChatter.declines("nah, not joining sorry") && LivingChatter.declines("no room, whisper me later") && LivingChatter.declines("no I'm busy, join someone else") && LivingChatter.declines("I can join but not today"));
		check("a partner ask with a farming or quest word", (LivingChatter.groupAsk("anyone lvl 30 to farm with me?") == 30) && (LivingChatter.groupAsk("anyone lvl 30 for a quest?") == 30));
		check("talk about the asked level with an i in it is no claim", (LivingChatter.accept("I think lvl 80 is endgame", 20, "any lvl 80 around?") != null) && (LivingChatter.accept("I know lvl 80 is max", 20, "any lvl 80 around?") != null) && (LivingChatter.accept("I'm lvl 80", 20, "any lvl 80 around?") == null));
		check("the plain clan answer passes the shout checks", LivingChatter.accept("IronHammer has room, whisper me if u want in", 30, "any clan recruiting?") != null);
		check("a long plain answer is dropped by the shout checks", LivingChatter.accept("sieges this week: Gludio Saturday 18:00, Dion Saturday 18:00, Giran Saturday 18:00, Oren Saturday 18:00, Aden Saturday 18:00, Innadril Saturday 18:00", 30, "any siege?") == null);
		check("a self level claim the old pattern missed", (LivingChatter.accept("i just hit 80", 20, "any lvl 80 around?") == null) && (LivingChatter.accept("my character level is 80", 20, "any lvl 80 around?") == null) && (LivingChatter.accept("my lvl is 80", 20, "any lvl 80 around?") == null) && (LivingChatter.accept("i reached lvl 80", 20, "any lvl 80 around?") == null));
		check("a true self level claim passes", (LivingChatter.accept("i just hit 21", 20, "any lvl 21 around?") != null) && (LivingChatter.accept("my lvl is 20, inv me", 20, "any lvl 21 around?") != null));
		check("a knowledge question is never a group ask", (LivingChatter.groupAsk("anyone know lvl 30 gear for a quest?") == -1) && (LivingChatter.groupAsk("anyone know lvl 30 gear to farm with me?") == -1) && (LivingChatter.groupAsk("anyone know which party has lvl 30 drops?") == -1) && (LivingChatter.groupAsk("anyone lvl 30 for a quest?") == 30));
		check("a level of someone else is no self claim", (LivingChatter.accept("my friend is lvl 80", 20, "any lvl 80 around?") != null) && (LivingChatter.accept("my pet is level 80", 20, "any lvl 80 around?") != null) && (LivingChatter.accept("I'm looking for lvl 80 players", 20, "any lvl 80 around?") != null) && (LivingChatter.accept("I'm sure lvl 80 is tough", 20, "any lvl 80 around?") != null));
		check("real self claims are still caught", (LivingChatter.accept("i'm at lvl 80", 20, "any lvl 80 around?") == null) && (LivingChatter.accept("i'm actually lvl 80", 20, "any lvl 80 around?") == null) && (LivingChatter.accept("my char is lvl 80", 20, "any lvl 80 around?") == null));
		check("a call to group with a question after it", (LivingChatter.groupAsk("any lvl 30 wanna party? what class are you?") == 30) && (LivingChatter.groupAsk("any level 30 want to party? where at?") == 30) && (LivingChatter.groupAsk("looking for party, know a tank?") == 0) && (LivingChatter.groupAsk("anyone know lvl 30 gear?") == -1));
		check("a self claim with an article or a modifier", (LivingChatter.accept("I'm a lvl 80 mage", 20, "any lvl 80 around?") == null) && (LivingChatter.accept("I'm a level 80 healer", 20, "any lvl 80 around?") == null) && (LivingChatter.accept("I'm currently lvl 80", 20, "any lvl 80 around?") == null) && (LivingChatter.accept("I am level 80", 20, "any lvl 80 around?") == null) && (LivingChatter.accept("my friend is level 80", 20, "any lvl 80 around?") != null) && (LivingChatter.accept("I'm a lvl 21 mage", 20, "any lvl 21 around?") != null));
		check("a number past 80 is not a level", LivingChatter.groupAsk("anyone got 100k adena?") == -1);
		check("an answer may repeat the level the shout asked about", LivingChatter.accept("Level 21 is a decent mark for a fighter", 30, "any level 21 around?") != null);
		check("an answer still cannot claim another level", LivingChatter.accept("im lvl 60 lol", 30, "any level 21 around?") == null);
		check("a three digit level is caught", (LivingChatter.accept("i'm level 100", 60) == null) && (LivingChatter.accept("lvl 100 soon", 60) == null));
		check("ads in plain words are dropped", (LivingChatter.accept("Need two healers for Cruma", 40) == null) && (LivingChatter.accept("Sell soulshots cheap", 40) == null) && (LivingChatter.accept("looking for party in cruma", 40) == null) && (LivingChatter.accept("need a tank", 40) == null) && (LivingChatter.accept("recruiting for my clan", 40) == null));
		check("plain talk with need passes", LivingChatter.accept("i need sleep lol, been grinding all day", 40) != null);
		check("pass, empty and long lines are dropped", (LivingChatter.accept("pass", 34) == null) && (LivingChatter.accept(" ", 34) == null) && (LivingChatter.accept(null, 34) == null) && (LivingChatter.accept("x".repeat(121), 34) == null));
		check("quiet bots still answer a player, rarely", (LivingChatter.replyWeight(10) == 1.0) && (LivingChatter.replyWeight(80) > LivingChatter.replyWeight(50)));
		check("quiet bots never talk, sociable ones more", (LivingChatter.weight(20) == 0.0) && (LivingChatter.weight(80) > LivingChatter.weight(50)));
		final Random dice = new Random(5);
		int chatty = 0;
		for (int i = 0; i < 3000; i++)
		{
			if (LivingChatter.pick(new double[] { LivingChatter.weight(40), LivingChatter.weight(85), LivingChatter.weight(10) }, dice) == 1)
			{
				chatty++;
			}
		}
		check("the chatty bot talks about 4 times as often", (chatty > 2250) && (chatty < 2550));
		final Settings settings = new Settings(true, 120_000L, 60 * MINUTE);
		final ShoutLog log = new ShoutLog();
		check("a bot that never shouted may chat", LivingChatter.mayChat(log, settings, 20 * MINUTE, T0));
		log.chatted(T0);
		check("not again within its cooldown", !LivingChatter.mayChat(log, settings, 20 * MINUTE, T0 + 30 * MINUTE) && LivingChatter.mayChat(log, settings, 20 * MINUTE, T0 + 61 * MINUTE));
		final ShoutLog saved = new ShoutLog();
		saved.loadJson(parse(log.toJson()));
		check("the chat time survives a save", saved.chatAt() == T0);
		saved.shouted(org.l2jmobius.gameserver.livingpop.LivingShouts.Kind.LFP, T0 + 70 * MINUTE);
		check("no chat right after an event shout", !LivingChatter.mayChat(saved, settings, 20 * MINUTE, T0 + 80 * MINUTE));
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static Object parse(String json)
	{
		try
		{
			return org.l2jmobius.gameserver.modules.Json.parse(json);
		}
		catch (Exception e)
		{
			return null;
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
