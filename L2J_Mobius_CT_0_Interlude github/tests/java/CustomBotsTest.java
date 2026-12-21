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
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.livingpop.ClassPath;
import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.ColdQuest;
import org.l2jmobius.gameserver.livingpop.CustomBots;
import org.l2jmobius.gameserver.livingpop.CustomBots.Design;
import org.l2jmobius.gameserver.livingpop.EconomyLedger;
import org.l2jmobius.gameserver.livingpop.LivingGear;
import org.l2jmobius.gameserver.livingpop.PhaseSnapshot;
import org.l2jmobius.gameserver.livingpop.SkillPlanner;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog;

/**
 * Custom bots: design validation, locked fields after birth, the slot plan (custom bots replace random bots, extras wait in line, a
 * custom bot is never removed to make room), the population reset switching designs off, the starting level's class and grade, the
 * designed class path, the file, the key=value words, and the ledger's admin grant flow (old ledgers still load).
 */
public class CustomBotsTest
{
	private static int checks;
	private static int failures;
	private static final long HOUR = 3_600_000L;
	private static final long NOW = 1_000L * HOUR;

	public static void main(String[] args)
	{
		validation();
		locked();
		slots();
		reset();
		life();
		start();
		startQuests();
		startSp();
		path();
		homeTown();
		file();
		words();
		ledger();
		System.out.println(checks + " checks, " + failures + " failures");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	/** A male human on the Duelist path, start level 1, switched off, not born. */
	private static Design duelist(int id, String name)
	{
		return new Design(id, name, "Human", false, 0, 0, 0, 88, 50, "", 1, false, CustomBots.ADMIN, 0L, 0L, false);
	}

	private static String check(Design design, Design old)
	{
		return CustomBots.validate(design, old, name -> name.equalsIgnoreCase("Taken"), name -> name.equalsIgnoreCase("Refused"), town -> town.equals("Giran"), 80);
	}

	private static void validation()
	{
		truth(check(duelist(1, "Halvard"), null) == null, "a good design passes");
		truth(check(duelist(1, "Hal vard"), null) != null, "a name with a space is refused (the Friends form's rule: 1-16 letters or digits)");
		truth(check(duelist(1, "A2345678901234567"), null) != null, "17 characters are refused");
		truth(check(duelist(1, "Taken"), null) != null, "a taken name is refused");
		truth(check(duelist(1, "Refused"), null) != null, "a name the server's character name rules refuse is refused");
		// The path must end at a third class: a design ending at a first or second class left its bot due for a class change forever.
		truth(check(new Design(1, "Halvard", "Human", false, 0, 0, 0, 1, 50, "", 1, false, "", 0L, 0L, false), null) != null, "a path ending at Warrior (second class) is refused");
		truth(check(new Design(1, "Halvard", "Human", false, 0, 0, 0, 0, 50, "", 1, false, "", 0L, 0L, false), null) != null, "a path ending at the Fighter (base class) is refused");
		truth(check(new Design(1, "Halvard", "Human", false, 0, 0, 0, 2, 50, "", 1, false, "", 0L, 0L, false), null) != null, "a path ending at Gladiator is refused");
		truth(check(new Design(1, "Halvard", "Dwarf", false, 0, 0, 0, 118, 50, "", 1, false, "", 0L, 0L, false), null) == null, "Maestro (a third class) is fine");
		// the server's character name rules, as CharacterCreate checks them
		final java.util.regex.Pattern template = java.util.regex.Pattern.compile("[A-Z][a-z0-9]*");
		truth(CustomBots.refusedName("Annoucer", new String[] { "annou", "amou" }, null, n -> false), "a forbidden word inside the name, any case");
		truth(!CustomBots.refusedName("Halvard", new String[] { "annou", "" }, null, n -> false), "an empty forbidden entry refuses nothing");
		truth(CustomBots.refusedName("halvard", new String[0], template, n -> false), "the name template");
		truth(!CustomBots.refusedName("Halvard", new String[0], template, n -> false), "a name the template takes");
		truth(CustomBots.refusedName("Halvard", new String[0], null, n -> n.equals("Halvard")), "a fake player's name");
		truth(check(duelist(1, "Sateya"), null) != null, "the Merchant's name is kept");
		truth(check(duelist(1, "aiTeras"), null) != null, "a named bot's name is kept");
		truth(check(duelist(1, "Human000"), null) != null, "a placeholder-looking name is refused (it would be renamed at start)");
		final Design elf = new Design(1, "Halvard", "Elf", false, 0, 0, 0, 88, 50, "", 1, false, "", 0L, 0L, false);
		truth(check(elf, null) != null, "an elf cannot walk the Duelist path");
		truth(check(new Design(1, "Halvard", "Human", false, 0, 0, 0, 999, 50, "", 1, false, "", 0L, 0L, false), null) != null, "an unknown class is refused");
		truth(check(new Design(1, "Halvard", "Human", false, 3, 0, 0, 88, 50, "", 1, false, "", 0L, 0L, false), null) != null, "face 3 is refused");
		truth(check(new Design(1, "Halvard", "Human", false, 0, 0, 4, 88, 50, "", 1, false, "", 0L, 0L, false), null) != null, "hair color 4 is refused");
		truth(check(new Design(1, "Halvard", "Human", false, 0, 4, 0, 88, 50, "", 1, false, "", 0L, 0L, false), null) == null, "a male takes hair style 4 (E)");
		truth(check(new Design(1, "Halvard", "Human", false, 0, 5, 0, 88, 50, "", 1, false, "", 0L, 0L, false), null) != null, "a male cannot take hair style 5 (female only)");
		truth(check(new Design(1, "Halvard", "Human", true, 0, 6, 0, 88, 50, "", 1, false, "", 0L, 0L, false), null) == null, "a female takes hair style 6 (G)");
		truth(check(new Design(1, "Halvard", "Human", true, 0, 7, 0, 88, 50, "", 1, false, "", 0L, 0L, false), null) != null, "hair style 7 is refused");
		truth(check(new Design(1, "Halvard", "Human", false, 0, 0, 0, 88, 101, "", 1, false, "", 0L, 0L, false), null) != null, "greed 101 is refused");
		truth(check(new Design(1, "Halvard", "Human", false, 0, 0, 0, 88, 50, "Atlantis", 1, false, "", 0L, 0L, false), null) != null, "an unknown town is refused");
		truth(check(new Design(1, "Halvard", "Human", false, 0, 0, 0, 88, 50, "Giran", 80, false, "", 0L, 0L, false), null) == null, "Giran and level 80 are fine");
		truth(check(new Design(1, "Halvard", "Human", false, 0, 0, 0, 88, 50, "", 81, false, "", 0L, 0L, false), null) != null, "level 81 is refused");
		truth(check(new Design(1, "Halvard", "Human", false, 0, 0, 0, 88, 50, "", 0, false, "", 0L, 0L, false), null) != null, "level 0 is refused");
		truth(CustomBots.validate(new Design(1, "Halvard", "Human", false, 0, 0, 0, 88, 50, "", 79, false, "", 0L, 0L, false), null, n -> false, n -> false, t -> false, 78) != null, "the server's level cap wins over 80");
		final Design born = duelist(1, "Halvard").withBot(42L);
		truth(check(born.withName("halvard"), born) == null, "a case change of its own name is not 'taken'");
	}

	private static void locked()
	{
		final Design unborn = duelist(1, "Halvard");
		final Design born = unborn.withBot(42L);
		final Design female = new Design(1, "Halvard", "Human", true, 0, 0, 0, 88, 50, "", 1, false, "", 42L, 0L, false);
		final Design knight = new Design(1, "Halvard", "Human", false, 0, 0, 0, 90, 50, "", 1, false, "", 42L, 0L, false);
		truth(CustomBots.lockedChange(unborn, female.withBot(0L)) == null, "before birth the sex may change");
		eq("sex", CustomBots.lockedChange(born, female), "after birth the sex is locked");
		eq("class path", CustomBots.lockedChange(born, knight), "after birth the class path is locked");
		truth(check(knight, born) != null, "validation refuses a locked change");
		final Design renamed = new Design(1, "Brannoc", "Human", false, 2, 1, 3, 88, 90, "Giran", 40, false, "", 42L, 0L, false);
		truth(CustomBots.lockedChange(born, renamed) == null, "name, look, playstyle, town and starting level stay editable");
		truth(CustomBots.changesBot(born, renamed), "a name, look or playstyle edit reaches the bot (when it is cold)");
		truth(!CustomBots.changesBot(born, new Design(1, "Halvard", "Human", false, 0, 0, 0, 88, 50, "Giran", 40, false, "", 42L, 0L, false)), "a town or starting level edit changes nothing on the living bot");
	}

	private static void slots()
	{
		// a full population of 10: Sateya and a named bot, 8 random; one design switched on
		final Design on = duelist(1, "Halvard").withEnabled(true, 5L);
		CustomBots.Plan plan = CustomBots.plan(List.of(on), Set.of(), 10, 2, 8);
		eq(1, plan.evict(), "a switched-on design takes the place of one random bot");
		eq(0, plan.births().size(), "it is born only once that bot is gone (never on top)");
		plan = CustomBots.plan(List.of(on), Set.of(), 10, 2, 7);
		eq(1, plan.births().size(), "the freed slot goes to the design");
		eq(0, plan.evict(), "no more random bots go");
		eq(7, plan.randomRoom(), "random bots fill the rest");
		// more designs than the population leaves room for: extras wait in line, first switched on first born
		final Design a = duelist(1, "Aaa").withEnabled(true, 30L);
		final Design b = duelist(2, "Bbb").withEnabled(true, 10L);
		final Design c = duelist(3, "Ccc").withEnabled(true, 20L);
		plan = CustomBots.plan(List.of(a, b, c), Set.of(), 3, 1, 0);
		eq(2, plan.births().size(), "two slots for three designs");
		eq("Bbb", plan.births().get(0).name(), "the first switched on is born first");
		eq("Ccc", plan.births().get(1).name(), "then the next");
		eq("Aaa", plan.waiting().get(0).name(), "the last waits for a slot");
		eq(0, plan.randomRoom(), "no room is left for random bots");
		// a living custom bot is never removed to make room, even when the population size drops under the custom bots
		final Design living = a.withBot(7L);
		plan = CustomBots.plan(List.of(living, b.withBot(8L)), Set.of(7L, 8L), 1, 0, 3);
		eq(0, plan.removals().size(), "custom bots never retire");
		eq(0, plan.evict(), "a lowered size alone removes nobody (as before custom bots)");
		eq(0, plan.births().size(), "nothing is born on top");
		eq(0, plan.randomRoom(), "and no random bot is born");
		// a population over its size with only switched-off designs: nobody is removed for them
		eq(0, CustomBots.plan(List.of(duelist(5, "Eee")), Set.of(), 5, 0, 9).evict(), "no design waiting, no random bot removed");
		// a switched-off design's bot still holds its slot until it is gone
		eq(0, CustomBots.plan(List.of(duelist(6, "Fff").withBot(11L), on), Set.of(11L), 2, 0, 1).births().size(), "the leaving bot's slot is not given away early");
		eq(0, CustomBots.plan(List.of(duelist(6, "Fff").withBot(11L), on), Set.of(11L), 2, 0, 1).evict(), "and no random bot goes for a slot the leaving bot frees");
		// a switched-off design whose bot lives: that bot is removed
		plan = CustomBots.plan(List.of(duelist(4, "Ddd").withBot(9L)), Set.of(9L), 10, 0, 0);
		eq(List.of(9L), plan.removals(), "a switched-off design's bot is removed");
		// no designs: the random room is the whole population less the fixed bots, as before
		eq(8, CustomBots.plan(List.of(), Set.of(), 10, 2, 5).randomRoom(), "no designs, no change for random bots");
	}

	private static void reset()
	{
		final CustomBots store = new CustomBots();
		store.put(duelist(1, "Halvard").withEnabled(true, 5L).withBot(42L));
		store.put(duelist(2, "Brannoc"));
		eq(1, store.resetAll(), "one design was on");
		final Design after = store.named("halvard");
		truth((after != null) && !after.enabled(), "the reset switches it off");
		eq(0L, after.botId(), "and forgets the deleted bot, so switching it on gives a new birth");
		eq(2, store.designs().size(), "the designs are kept");
		eq(0, CustomBots.plan(store.designs(), Set.of(), 10, 0, 0).births().size(), "a switched-off design is not reborn");
	}

	/** What a tick does with a design (the manager's customTick), switching on again, deleting, and a design that cannot be born. */
	private static void life()
	{
		final Design on = duelist(1, "Halvard").withEnabled(true, 5L).withBot(42L);
		eq(CustomBots.Step.NONE, CustomBots.step(on, true, true), "a living design with nothing waiting");
		eq(CustomBots.Step.EDIT, CustomBots.step(on.withPending(true), true, true), "an edit reaches its cold bot");
		eq(CustomBots.Step.NONE, CustomBots.step(on.withPending(true), true, false), "never while it is live");
		eq(CustomBots.Step.FORGET, CustomBots.step(on.withEnabled(false, 6L), false, false), "a switched-off design whose bot is gone is unborn again");
		eq(CustomBots.Step.NONE, CustomBots.step(on.asDeleted(), true, true), "a deleted design waits for its bot to go");
		eq(CustomBots.Step.DROP, CustomBots.step(on.asDeleted(), false, false), "then its marker goes");
		truth(CustomBots.movesHome(on.withRehome(true), true, true), "a home town edit moves the cold bot");
		truth(!CustomBots.movesHome(on.withRehome(true), true, false), "a live bot keeps the move waiting");
		truth(!CustomBots.movesHome(on.withRehome(true).withEnabled(false, 6L), true, true), "a switched-off design's bot does not move");
		// switched back on before its bot was gone: it keeps it and its waiting edits; after: born anew
		final Design off = on.withPending(true).withRehome(true).withEnabled(false, 6L);
		final Design kept = CustomBots.switchedOn(off, true, 9L);
		truth(kept.enabled() && (kept.botId() == 42L) && kept.pending() && kept.rehome() && (kept.since() == 9L), "a kept bot keeps its waiting edits");
		final Design anew = CustomBots.switchedOn(off, false, 9L);
		truth(anew.enabled() && (anew.botId() == 0L) && !anew.pending() && !anew.rehome(), "a design whose bot is gone is born anew");
		truth(CustomBots.deletedOf(duelist(2, "Brannoc"), false) == null, "an unborn design is deleted at once");
		final Design marker = CustomBots.deletedOf(on, true);
		truth((marker != null) && marker.deleted() && !marker.enabled() && (marker.botId() == 42L), "a design whose bot lives is kept as a marker until the bot is gone");
		eq(List.of(42L), CustomBots.plan(List.of(marker), Set.of(42L), 10, 0, 0).removals(), "and that bot is removed");
		final CustomBots store = new CustomBots();
		store.put(marker);
		store.put(duelist(2, "Brannoc").withEnabled(true, 3L));
		eq(1, store.resetAll(), "a reset counts the switched-on designs");
		truth((store.byId(1) == null) && (store.byId(2) != null), "a reset drops deleted markers (the reset removes their bots) and keeps the rest");
		truth(store.removeSame(store.byId(2)) && (store.byId(2) == null), "a design is removed only as it is");
		// a design that cannot be born (a character has its name) waits without holding a slot: the next in line is born
		final Design first = duelist(3, "Aaa").withEnabled(true, 10L);
		final Design second = duelist(4, "Bbb").withEnabled(true, 20L);
		CustomBots.Plan plan = CustomBots.plan(List.of(first, second), Set.of(), 1, 0, 0, Set.of(3));
		eq(1, plan.births().size(), "one slot");
		eq("Bbb", plan.births().get(0).name(), "goes to the next design in line");
		eq("Aaa", plan.waiting().get(0).name(), "the blocked design waits");
		eq(0, CustomBots.plan(List.of(first), Set.of(), 2, 0, 2, Set.of(3)).evict(), "no random bot is removed for a blocked design");
	}

	private static void start()
	{
		truth(CustomBots.startOf(duelist(1, "Halvard"), 80, 10_000_000L) == null, "level 1 is born as any new bot");
		final PhaseSnapshot.Result forty = CustomBots.startOf(new Design(1, "Halvard", "Human", false, 0, 0, 0, 88, 50, "", 40, false, "", 0L, 0L, false), 80, 10_000_000L);
		eq(2, forty.classId(), "level 40 on the Duelist path is a Gladiator (Warrior at 20, Gladiator at 40)");
		eq(LivingGear.allowedGrade(40), forty.band().grade(), "its gear is the grade level 40 may wear");
		eq(10_000_000L, forty.adena(), "the CustomBotStartAdena setting, not adena by level");
		final PhaseSnapshot.Result eighty = CustomBots.startOf(new Design(1, "Halvard", "Human", false, 0, 0, 0, 88, 50, "", 80, false, "", 0L, 0L, false), 80, 10_000_000L);
		eq(88, eighty.classId(), "level 80 reaches the Duelist");
		eq(5, eighty.band().grade(), "in S grade");
		eq(10_000_000L, eighty.adena(), "the same adena at every starting level");
		eq(0L, CustomBots.startOf(new Design(1, "Halvard", "Human", false, 0, 0, 0, 88, 50, "", 40, false, "", 0L, 0L, false), 80, 0L).adena(), "a setting of 0 starts it with none");
		final PhaseSnapshot.Result mystic = CustomBots.startOf(new Design(1, "Halvard", "Human", false, 0, 0, 0, 97, 50, "", 25, false, "", 0L, 0L, false), 80, 10_000_000L);
		eq(15, mystic.classId(), "a level 25 on the Cardinal path is a Cleric, not a Wizard");
		eq(LivingGear.allowedGrade(19), CustomBots.startOf(new Design(1, "Halvard", "Human", false, 0, 0, 0, 88, 50, "", 19, false, "", 0L, 0L, false), 80, 10_000_000L).band().grade(), "level 19 wears no grade");
		eq(60, CustomBots.startOf(new Design(1, "Halvard", "Human", false, 0, 0, 0, 88, 50, "", 80, false, "", 0L, 0L, false), 60, 10_000_000L).level(), "a server cap lowered since the design was saved wins");
	}

	/** A starting level records the class change quests of its path as done (quest_classes.tsv), Noblesse and subclasses not. */
	private static void startQuests()
	{
		final ColdQuest.Data quests;
		try
		{
			quests = ColdQuest.load(java.nio.file.Path.of("dist/game/modules/living-population/data/fight"), id -> true);
		}
		catch (java.io.IOException e)
		{
			truth(false, "the quest tables load: " + e.getMessage());
			return;
		}
		eq(List.of(401, 211, 217, 222, 73), PhaseSnapshot.classQuests(quests, 0, 88), "a Duelist born from a Fighter did the Warrior, Gladiator and Saga quests, first change first");
		eq(List.of(401), PhaseSnapshot.classQuests(quests, 0, 1), "a Warrior only its first change");
		eq(List.of(), PhaseSnapshot.classQuests(quests, 0, 0), "a bot still in its first class did none");
		eq(List.of(), PhaseSnapshot.classQuests(quests, 10, 88), "a class off its line gives none");
		eq(List.of(), PhaseSnapshot.classQuests(null, 0, 88), "none without the tables");
		truth(!PhaseSnapshot.classQuests(quests, 0, 88).contains(234) && !PhaseSnapshot.classQuests(quests, 0, 88).contains(235), "Fate's Whisper and Mimir's Elixir (Noblesse, subclasses) stay not done");
	}

	/** A starting level's SP buys the skills its trainer teaches next (it already knows every skill of its level). */
	private static void startSp()
	{
		final List<SkillPlanner.Entry> tree = List.of(new SkillPlanner.Entry(1, 1, 20, 1000, 0, 0, false), new SkillPlanner.Entry(1, 2, 24, 3000, 0, 0, false), new SkillPlanner.Entry(2, 1, 24, 2000, 0, 0, false), new SkillPlanner.Entry(3, 1, 24, 0, 0, 0, true), new SkillPlanner.Entry(4, 1, 24, 500, 99, 0, false), new SkillPlanner.Entry(2, 2, 28, 9000, 0, 0, false));
		final Map<Integer, Integer> known = new java.util.TreeMap<>();
		SkillPlanner.grantAll(tree, known, 22);
		eq(5000L, SkillPlanner.spForNext(tree, known, 22), "level 22: the level 24 skills (3000 + 2000; the free one costs nothing, the unsold book waits)");
		final Map<Integer, Integer> taught = new java.util.TreeMap<>(known);
		final SkillPlanner.Lesson lesson = SkillPlanner.learn(tree, taught, 24, 5000L, 0L);
		truth((lesson.learned().size() == 3) && (lesson.sp() == 5000L) && (lesson.shortSp() == 0), "and its trainer teaches all three at level 24 for exactly that SP");
		eq(Map.of(1, 1), known, "the skills it knows are not changed");
		final Map<Integer, Integer> top = new java.util.TreeMap<>();
		SkillPlanner.grantAll(tree, top, 28);
		eq(0L, SkillPlanner.spForNext(tree, top, 30), "nothing left above its level: no SP");
	}

	/** A custom bot's town visit goes home when it can pay the gatekeepers from the nearest town (Giran -> Gludio 1000); else the nearest town. */
	private static void homeTown()
	{
		final ZoneCatalog catalog;
		try
		{
			catalog = ZoneCatalog.parse(LivingTestFixtures.MERCHANT_XML);
		}
		catch (Exception e)
		{
			throw new IllegalStateException(e);
		}
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0);
		final ColdLife.Context context = new ColdLife.Context(catalog, LivingTestFixtures.supply(), travel, (level, tier) -> LivingTestFixtures.prices(), new java.util.HashMap<>(), new java.util.Random(7));
		final ZoneCatalog.Town giran = catalog.town("Giran");
		ColdLife.setHomeTowns(botId -> (botId == 1L) ? "Gludio" : null);
		try
		{
			final ColdBot bot = LivingTestFixtures.bot(30, "Hunt", 1_600L, 10L, 2L, 5200); // 1,100 above its 500 reserve
			final ZoneCatalog.Route home = ColdLife.homeVisit(bot, giran, context);
			eq("Gludio", (home == null) ? null : home.last().name(), "a scroll to Giran, then the gatekeeper home");
			eq(1000L, (home == null) ? -1L : home.fee(), "for the gatekeeper's fee");
			bot.setAdena(1_400L);
			eq(null, ColdLife.homeVisit(bot, giran, context), "the fee beyond what it may spend: the nearest town");
			bot.setAdena(1_600L);
			bot.setEscapes(0L);
			eq(null, ColdLife.homeVisit(bot, giran, context), "no scroll and too far to walk: the nearest town");
			bot.setEscapes(2L);
			bot.setId(2L);
			eq(null, ColdLife.homeVisit(bot, giran, context), "a bot that is not a custom one: unchanged");
		}
		finally
		{
			ColdLife.setHomeTowns(null);
		}
	}

	private static void path()
	{
		eq(1, CustomBots.stepToward(0, 88), "Fighter to Warrior on the way to Duelist");
		eq(88, CustomBots.stepToward(2, 88), "Gladiator to Duelist");
		eq(-1, CustomBots.stepToward(88, 88), "the end of the path");
		eq(-1, CustomBots.stepToward(0, 97), "a Fighter is not on the Cardinal line");
		eq(0, CustomBots.rootOf(88), "the Duelist's base class is the Human Fighter");
		ClassPath.setCustomPath(botId -> (botId == 7L) ? 92 : -1);
		try
		{
			eq(7, ClassPath.next(0, 7L, "Halvard"), "a custom bot changes class along its design (Rogue)");
			eq(9, ClassPath.next(7, 7L, "Halvard"), "then Hawkeye");
			eq(92, ClassPath.gearClass(0, 7L), "and buys gear for its final class (Sagittarius)");
			eq(-1, ClassPath.next(92, 7L, "Halvard"), "and stops there");
		}
		finally
		{
			ClassPath.setCustomPath(null);
		}
		eq(88, ClassPath.idOf("duelist"), "class names read in any case");
		eq(90, ClassPath.idOf("Phoenix Knight"), "with spaces");
	}

	private static void file()
	{
		final CustomBots store = new CustomBots();
		store.put(new Design(3, "Halvard", "DarkElf", true, 2, 1, 3, 108, 75, "Town of Giran", 40, true, "account1", 42L, 99L, true));
		store.put(duelist(5, "Brannoc"));
		final CustomBots read = new CustomBots();
		eq(1, read.decode(store.encode() + "garbage line\n"), "a bad line is skipped");
		eq(store.designs(), read.designs(), "the file reads back the same designs");
		eq(6, read.nextId(), "new ids continue after the highest");
		final String json = read.statusJson(id -> id == 42L, id -> false, Map.of(), List.of("Town of Giran"));
		truth(json.contains("\"state\":\"alive\"") && json.contains("\"state\":\"off\"") && json.contains("\"towns\":[\"Town of Giran\"]"), "the snapshot shows each design's state and the towns");
		// a home town move waiting and a deleted design survive a restart, and a deleted design's id is never given again
		final CustomBots marks = new CustomBots();
		marks.put(duelist(7, "Moving").withEnabled(true, 1L).withBot(70L).withRehome(true));
		marks.put(duelist(8, "Gone").withBot(80L).asDeleted());
		marks.put(duelist(9, "Last"));
		marks.remove(9);
		final CustomBots back = new CustomBots();
		back.decode(marks.encode());
		truth(back.named("Moving").rehome(), "the waiting home town move is kept");
		truth(back.named("Gone").deleted() && !back.named("Gone").enabled() && (back.named("Gone").botId() == 80L), "the deleted design's marker is kept with its bot");
		eq(10, back.nextId(), "the id of a design deleted before the save is not given again");
		// a file from before the move and delete columns still reads
		eq(0, back.decode("# custom bots 1\n3\tHalvard\tHuman\tm\t0\t0\t0\t88\t50\t1\t1\t42\t5\t0\t\t\n"), "an older line (no move or delete column) reads");
		truth(!back.named("Halvard").rehome() && !back.named("Halvard").deleted(), "with nothing waiting");
		final String waits = back.statusJson(id -> false, id -> false, Map.of(3, "a character has the name Halvard; rename the design"), List.of());
		truth(waits.contains("waiting: a character has the name Halvard"), "a design that cannot be born says why");
	}

	private static void words()
	{
		final Map<String, String> values = CustomBots.args("name=Halvard class=Phoenix_Knight sex=f face=2 hair=1 color=3 greed=80 town=Town_of_Giran level=52 empty=");
		eq("Town of Giran", values.get("town"), "an underscore stands for a space");
		truth(!values.containsKey("empty"), "a key with no value is left out");
		final Design made = CustomBots.fromArgs(values, null, 9, "acc");
		eq(90, made.classId(), "the class by name");
		eq("Human", made.race(), "the race from the class");
		truth(made.female() && (made.face() == 2) && (made.hairStyle() == 1) && (made.hairColor() == 3) && (made.greed() == 80) && (made.startLevel() == 52), "every field read");
		final Design edited = CustomBots.fromArgs(CustomBots.args("name=Brannoc town=Starting_village"), made.withBot(4L), 0, "other");
		eq("Brannoc", edited.name(), "an edit takes the new name");
		eq("", edited.town(), "Starting_village is the race's starting village");
		truth((edited.id() == 9) && (edited.botId() == 4L) && "acc".equals(edited.account()) && (edited.classId() == 90), "and keeps everything it did not name");
		boolean refused = false;
		try
		{
			CustomBots.fromArgs(CustomBots.args("name=X class=Nothing"), null, 1, "");
		}
		catch (IllegalArgumentException e)
		{
			refused = true;
		}
		truth(refused, "an unknown class name is refused");
	}

	private static void ledger()
	{
		final EconomyLedger ledger = new EconomyLedger();
		ledger.money(EconomyLedger.Flow.ADMIN_GRANTS, 40, null, 80_000L, NOW);
		ledger.move(EconomyLedger.Move.ADMIN_ITEMS, null, 1463, 500L, 3500L, NOW);
		truth(EconomyLedger.Flow.ADMIN_GRANTS.income() && EconomyLedger.Flow.ADMIN_GRANTS.external(), "admin grants are new adena coming into the server");
		final EconomyLedger read = new EconomyLedger();
		read.decode(ledger.encode(), NOW);
		eq(80_000L, read.money(null, HOUR, NOW).getOrDefault(EconomyLedger.Flow.ADMIN_GRANTS, 0L), "the grant survives a restart");
		eq(3500L, read.moves(null, HOUR, NOW).get(EconomyLedger.Move.ADMIN_ITEMS)[1], "the items' value too");
		// a ledger file written before the flow existed still loads, and a line of an unknown flow is skipped
		final String old = "S " + (NOW - HOUR) + "\nM m " + (NOW / (5L * 60_000L)) + " ADENA_DROPS 1 900 3 Gludio\nM m " + (NOW / (5L * 60_000L)) + " NO_SUCH_FLOW 1 5 1 Gludio\n";
		final EconomyLedger older = new EconomyLedger();
		eq(2, older.decode(old, NOW), "the old lines read, the unknown one is skipped");
		eq(900L, older.money(null, HOUR, NOW).getOrDefault(EconomyLedger.Flow.ADENA_DROPS, 0L), "and keep their counts");
	}

	private static void truth(boolean value, String what)
	{
		checks++;
		if (!value)
		{
			failures++;
			System.out.println("FAIL: " + what);
		}
	}

	private static void eq(Object expected, Object actual, String what)
	{
		checks++;
		if (!java.util.Objects.equals(expected, actual))
		{
			failures++;
			System.out.println("FAIL: " + what + " (expected " + expected + ", got " + actual + ")");
		}
	}
}
