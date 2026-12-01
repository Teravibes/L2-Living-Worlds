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


import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.DecisionLog;
import org.l2jmobius.gameserver.livingpop.EconomyLedger;
import org.l2jmobius.gameserver.livingpop.SimExport;
import org.l2jmobius.gameserver.modules.Json;

/**
 * The analysis export: decision lines are valid JSON with the bot's state, sample rows match the header, a bot's decision
 * log feeds the sink once per new decision (a repeating situation once), and tick() writes both files.
 */
public class SimExportTest
{
	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args) throws Exception
	{
		final ColdBot bot = new ColdBot();
		bot.setId(7);
		bot.setName("Tester");
		bot.setLevel(23);
		bot.setAdena(12345L);
		bot.setActivity(ColdLife.HUNTING);
		bot.setZone("Ruins of Agony, \"east\"");

		eq("plain", SimExport.csv("plain"), "a plain field is left as is");
		eq("\"a,b\"", SimExport.csv("a,b"), "a field with a comma is quoted");
		eq("\"say \"\"hi\"\"\"", SimExport.csv("say \"hi\""), "quotes inside a field are doubled");
		eq("", SimExport.csv(null), "null is an empty field");

		final String row = SimExport.sampleRow(bot, "Warlord", 999L, 1_000_000L, 900_000L);
		eq(SimExport.SAMPLE_HEADER.split(",").length, splitCsv(row).size(), "a sample row has one field per header column, even with a comma in the zone");

		@SuppressWarnings("unchecked")
		final Map<String, Object> line = (Map<String, Object>) Json.parse(SimExport.decisionLine(bot, "Warlord", 1_000_000L, null, "Chose \"X\" because\nreasons"));
		eq("Tester", line.get("name"), "a decision line carries the bot's name");
		eq("Chose \"X\" because\nreasons", line.get("text"), "the text survives quotes and line breaks");
		eq("hunting", line.get("activity"), "and its activity");
		eq("Warlord", line.get("class_name"), "and its class name");
		truth(line.containsKey("key") && (line.get("key") == null), "a one-off decision has a null key");

		final List<String> seen = new ArrayList<>();
		DecisionLog.setSink((who, at, key, text) -> seen.add(who.getName() + ":" + text));
		bot.getDecisions().add(1L, null, "first");
		bot.getDecisions().add(2L, "wary", "Wary of the zone");
		bot.getDecisions().add(3L, "wary", "Wary of the zone");
		new DecisionLog().add(4L, null, "a log of no bot");
		DecisionLog.setSink(null);
		bot.getDecisions().add(5L, null, "after the sink is cleared");
		eq(2, seen.size(), "the sink gets each new decision once, and nothing from a log of no bot or after it is cleared");
		eq("Tester:first", seen.get(0), "with the bot that made it");

		final Path folder = Files.createTempDirectory("simexport");
		final SimExport export = new SimExport(folder, 600_000L, 50_000_000L, id -> (id == 0) ? "Human Fighter" : null, level -> level * 1000L);
		DecisionLog.setSink(export);
		bot.getDecisions().add(10L, null, "went hunting");
		export.tick(List.of(bot), 10L);
		bot.getDecisions().add(20L, null, "went to town");
		export.tick(List.of(bot), 20L); // the next sample is not due yet
		export.tick(List.of(bot), 600_010L); // it is now
		DecisionLog.setSink(null);
		final List<String> samples = Files.readAllLines(folder.resolve("LivingPopulation-samples.csv"));
		eq(SimExport.SAMPLE_HEADER, samples.get(0), "the samples file starts with its header");
		eq(3, samples.size(), "one header, then one row per due sample");
		final List<String> decisions = Files.readAllLines(folder.resolve("LivingPopulation-decisions.jsonl"));
		eq(2, decisions.size(), "every queued decision is written once");
		truth(decisions.get(1).contains("went to town"), "in the order they were made");
		truth(samples.get(1).contains(",Human Fighter,23,0,23000,"), "a sample names the bot's class and its total experience");

		@SuppressWarnings("unchecked")
		final Map<String, Object> fight = (Map<String, Object>) Json.parse(SimExport.fightLine(5L, "Tester", "Warlord", 23, null, 20001, "Gremlin \"big\"", 22, 12.34, 900L, 150L, 7, 2, new java.util.TreeMap<>(Map.of("Power Strike", 3, "Mortal Blow", 1)), 0.5));
		eq("Gremlin \"big\"", fight.get("npc_name"), "a fight line is valid JSON with the monster's name");
		truth(String.valueOf(fight.get("skills")).contains("Power Strike"), "and the skills used");
		export.fight(SimExport.fightLine(6L, "Tester", "Warlord", 23, "Ruins", 1, "Rat", 1, 1.0, 10L, 0L, 1, 0, new java.util.TreeMap<>(), 1.0));
		export.tick(List.of(bot), 600_011L);
		eq(1, Files.readAllLines(folder.resolve("LivingPopulation-fights.jsonl")).size(), "a queued fight is written to the fights file");

		DecisionLog.setSink(export);
		bot.getDecisions().add(600_020L, null, "last words of the old run");
		DecisionLog.setSink(null);
		final Path archived = export.newRun(1_200_000L);
		truth((archived != null) && Files.exists(archived.resolve("LivingPopulation-samples.csv")), "a new run moves the last run's files into LivingPopulation-runs");
		truth(Files.readString(archived.resolve("LivingPopulation-decisions.jsonl")).contains("last words of the old run"), "decisions queued before the new run go to the old run's file");
		truth(Files.exists(archived.resolve("LivingPopulation-fights.jsonl")), "the fights file moves with the run");
		truth(!Files.exists(folder.resolve("LivingPopulation-samples.csv")), "and the new run starts with no files");
		export.tick(List.of(bot), 1_200_001L);
		eq(2, Files.readAllLines(folder.resolve("LivingPopulation-samples.csv")).size(), "the new run samples at once, with its own header");
		final Path second = export.newRun(1_200_002L);
		truth((second != null) && !second.equals(archived) && Files.exists(archived.resolve("LivingPopulation-samples.csv")), "a second run in the same minute gets its own folder; the first is kept");
		eq(null, export.newRun(1_200_003L), "with no files there is nothing to move");

		final Path blocked = Files.createTempDirectory("simexport-blocked");
		final SimExport stuck = new SimExport(blocked, 600_000L, 50_000_000L, null, null);
		stuck.tick(List.of(bot), 1L);
		Files.writeString(blocked.resolve("LivingPopulation-runs"), "a file where the runs folder should be");
		eq(null, stuck.newRun(2L), "a run that cannot be archived reports nothing moved");
		truth(Files.exists(blocked.resolve("LivingPopulation-samples.csv")), "and leaves the live files where they were");

		final Path notAFolder = Files.createTempFile("simexport", ".txt");
		final SimExport broken = new SimExport(notAFolder, 600_000L, 50_000_000L, null, null);
		boolean threw = false;
		try
		{
			broken.decision(bot, 1L, null, "queued");
			broken.tick(List.of(bot), 1L);
			broken.tick(List.of(bot), 2L);
		}
		catch (RuntimeException e)
		{
			threw = true;
		}
		truth(!threw, "an unwritable folder never throws out of tick (it logs once and waits a minute)");

		// Positions: the most exact one wins; none leaves the columns empty.
		final org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point zp = new org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point(1, 2, 3);
		final org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point tp = new org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point(7, 8, 9);
		eq(SimExport.POS_LIVE, SimExport.choosePosition(tp, zp, zp, tp).kind(), "a live position beats the rest");
		eq(SimExport.POS_FIGHT, SimExport.choosePosition(null, zp, tp, tp).kind(), "then where it fought");
		eq(SimExport.POS_ZONE, SimExport.choosePosition(null, null, zp, tp).kind(), "then a point of its zone");
		eq(SimExport.POS_TOWN, SimExport.choosePosition(null, null, null, tp).kind(), "then its town");
		eq(SimExport.POS_NONE, SimExport.choosePosition(null, null, null, null).kind(), "else none");
		final List<String> withPos = splitCsv(SimExport.sampleRow(bot, "Warlord", 999L, 1_000_000L, SimExport.choosePosition(null, null, zp, tp), 900_000L));
		eq(SimExport.SAMPLE_HEADER.split(",").length, withPos.size(), "a row with a position has one field per header column");
		eq("1,2,3,zone", String.join(",", withPos.subList(withPos.size() - 5, withPos.size() - 1)), "the columns before the last are x, y, z, pos_kind");
		eq("900000", withPos.get(withPos.size() - 1), "the last column is the sample interval in ms (the viewer reads the gap to the next row from it)");
		final List<String> noPos = splitCsv(row);
		eq(",,,none", String.join(",", noPos.subList(noPos.size() - 5, noPos.size() - 1)), "no position leaves x, y, z empty and says none");

		// A planner decision line carries the structured considered options next to the text.
		final org.l2jmobius.gameserver.livingpop.GoalPlanner.Plan plan = new org.l2jmobius.gameserver.livingpop.GoalPlanner.Plan(
			new org.l2jmobius.gameserver.livingpop.GoalPlanner.Candidate(org.l2jmobius.gameserver.livingpop.GoalPlanner.Goal.HUNT, 35, "Hunting", null, "hunt"),
			List.of(new org.l2jmobius.gameserver.livingpop.GoalPlanner.Candidate(org.l2jmobius.gameserver.livingpop.GoalPlanner.Goal.TOWN, 70, "Potions \"low\"", "it cannot afford them", "potions"), new org.l2jmobius.gameserver.livingpop.GoalPlanner.Candidate(org.l2jmobius.gameserver.livingpop.GoalPlanner.Goal.HUNT, 35, "Hunting", null, "hunt")));
		@SuppressWarnings("unchecked")
		final Map<String, Object> planned = (Map<String, Object>) Json.parse(SimExport.decisionLine(bot, "Warlord", 5L, "plan:hunt", "Keeps hunting", org.l2jmobius.gameserver.livingpop.GoalPlanner.exportJson(plan)));
		eq("Keeps hunting", planned.get("text"), "the text field is kept");
		@SuppressWarnings("unchecked")
		final List<Map<String, Object>> considered = (List<Map<String, Object>>) planned.get("considered");
		eq(2, considered.size(), "considered lists every option");
		eq("town", considered.get(0).get("goal"), "highest priority first");
		eq("Potions \"low\"", considered.get(0).get("reason"), "with its reason");
		eq("it cannot afford them", considered.get(0).get("blocker"), "and its blocker");
		truth(considered.get(1).containsKey("blocker") && (considered.get(1).get("blocker") == null), "an option that can be done has a null blocker");
		eq("hunt", ((Map<?, ?>) planned.get("chosen")).get("goal"), "chosen names the winner");
		final List<String> detailSeen = new ArrayList<>();
		DecisionLog.setSink(new DecisionLog.Sink()
		{
			@Override
			public void decision(ColdBot who, long at, String key, String text)
			{
				detailSeen.add("plain");
			}

			@Override
			public void decision(ColdBot who, long at, String key, String text, String detail)
			{
				detailSeen.add(detail);
			}
		});
		bot.getDecisions().addTick(9L, List.of(new DecisionLog.Event(null, "with detail", "\"chosen\":null")));
		DecisionLog.setSink(null);
		eq("\"chosen\":null", detailSeen.get(0), "an event's detail reaches the sink, and only the sink");
		eq("with detail", bot.getDecisions().newestFirst().get(0).text(), "the bot's own log keeps just the text");

		// Economy line: one JSON object; what the code does not track is null.
		final org.l2jmobius.gameserver.livingpop.TownStock stock = new org.l2jmobius.gameserver.livingpop.TownStock();
		for (int id = 1; id <= 25; id++)
		{
			stock.add("Gludio", 1L, id, id);
		}
		stock.add("Gludio", 1L, 1463, 40); // a D soulshot
		stock.add("Giran", 1L, 5, 3);
		final org.l2jmobius.gameserver.livingpop.ShotDemand demand = new org.l2jmobius.gameserver.livingpop.ShotDemand();
		demand.record("Gludio", 1463, 100L, 150L, 3_600_000L * 5);
		final java.util.EnumMap<org.l2jmobius.gameserver.livingpop.EconomyLedger.Flow, Long> flows = new java.util.EnumMap<>(org.l2jmobius.gameserver.livingpop.EconomyLedger.Flow.class);
		flows.put(org.l2jmobius.gameserver.livingpop.EconomyLedger.Flow.ADENA_DROPS, 500L); // created
		flows.put(org.l2jmobius.gameserver.livingpop.EconomyLedger.Flow.TELEPORTS, 200L); // removed
		flows.put(org.l2jmobius.gameserver.livingpop.EconomyLedger.Flow.BOT_TRADE_IN, 900L); // moves between bots: neither
		@SuppressWarnings("unchecked")
		final Map<String, Object> eco = (Map<String, Object>) Json.parse(SimExport.economyLine(3_600_000L * 5, 2, 12345L, flows, 600_000L, stock.totals(), id -> id, demand, 6));
		eq(12345L, ((Number) eco.get("cold_adena")).longValue(), "the economy line holds the cold bots' adena");
		eq(500L, ((Number) eco.get("adena_created")).longValue(), "adena created is the external income");
		eq(200L, ((Number) eco.get("adena_removed")).longValue(), "adena removed is the external spending; trades between bots count for neither");
		@SuppressWarnings("unchecked")
		final List<Map<String, Object>> towns = (List<Map<String, Object>>) eco.get("towns");
		eq("Giran", towns.get(0).get("town"), "towns in name order");
		final Map<String, Object> gludio = towns.get(1);
		eq(20, ((List<?>) gludio.get("top")).size(), "the top list holds the 20 most valuable items");
		eq(1463L, ((Number) ((Map<?, ?>) ((List<?>) gludio.get("top")).get(0)).get("item")).longValue(), "highest value first (40 shots at 1463 each)");
		eq(325L + 40L, ((Number) gludio.get("stock_count")).longValue(), "stock count adds every item's count");
		eq(5525L + (40L * 1463L), ((Number) gludio.get("stock_value")).longValue(), "stock value adds count times price");
		@SuppressWarnings("unchecked")
		final List<Map<String, Object>> gradesD = (List<Map<String, Object>>) gludio.get("shots");
		eq("D", gradesD.get(0).get("grade"), "shots are listed by grade");
		eq(40L, ((Number) gradesD.get(0).get("stock")).longValue(), "with the stock of that grade's shots");
		truth(((Number) gradesD.get(0).get("wanted_per_hour")).doubleValue() > 0.0, "and what the hunters wanted per hour");
		truth(Json.parse(SimExport.economyLine(1L, 0, 0L, null, 0L, stock.totals(), id -> 0L, null, 6)) instanceof Map, "with no ledger and no shot demand the line is still valid JSON");
		@SuppressWarnings("unchecked")
		final Map<String, Object> blind = (Map<String, Object>) Json.parse(SimExport.economyLine(1L, 0, 0L, null, 0L, stock.totals(), id -> 0L, null, 6));
		truth(blind.containsKey("adena_created") && (blind.get("adena_created") == null) && (((Map<?, ?>) ((List<?>) blind.get("towns")).get(0)).get("shots") == null), "what is not tracked is null");

		// The created rate drawn from the line (adena_created per window_ms) is the true rate wherever the sample falls in a ledger bucket:
		// the ledger sums whole five minute buckets up to the current, partly elapsed one, so window_ms must be the span those cover.
		final EconomyLedger rateLedger = new EconomyLedger();
		final long bucketStart = 100L * 24L * 3_600_000L; // a bucket boundary
		final long[] sampleAt = { bucketStart, bucketStart + 60_000L, bucketStart + 150_000L, bucketStart + 240_000L, bucketStart + 299_000L };
		long drop = bucketStart - 1_200_000L + 30L; // 1 adena every 60 ms (1000 a sim minute), half a step off the bucket edges
		for (long sample : sampleAt)
		{
			for (; drop <= sample; drop += 60L)
			{
				rateLedger.money(EconomyLedger.Flow.ADENA_DROPS, 20, null, 1L, drop);
			}
			@SuppressWarnings("unchecked")
			final Map<String, Object> rateLine = (Map<String, Object>) Json.parse(SimExport.economyLineFor(sample, 0, 0L, rateLedger, 600_000L, stock.totals(), id -> 0L, null, 6));
			final double perHour = (((Number) rateLine.get("adena_created")).doubleValue() * 3_600_000.0) / ((Number) rateLine.get("window_ms")).doubleValue();
			truth(Math.abs(perHour - 60_000.0) <= 60.0, "10 minute samples " + ((sample - bucketStart) / 1000L) + " s into a ledger bucket give the true 60,000 adena per sim hour (got " + Math.round(perHour) + "; within 0.1%, one 60 ms drop)");
			@SuppressWarnings("unchecked")
			final Map<String, Object> shortLine = (Map<String, Object>) Json.parse(SimExport.economyLineFor(sample, 0, 0L, rateLedger, 300_000L, stock.totals(), id -> 0L, null, 6));
			final long shortWindow = ((Number) shortLine.get("window_ms")).longValue();
			final double shortPerHour = (shortWindow <= 0L) ? 0.0 : ((((Number) shortLine.get("adena_created")).doubleValue() * 3_600_000.0) / shortWindow);
			truth((shortWindow >= EconomyLedger.bucketMs()) && (Math.abs(shortPerHour - 60_000.0) <= 60.0), "5 minute samples " + ((sample - bucketStart) / 1000L) + " s into a ledger bucket cover a whole bucket and give the true rate (window " + shortWindow + " ms, got " + Math.round(shortPerHour) + ")");
		}

		final Path ecoFolder = Files.createTempDirectory("simexport-eco");
		final SimExport withEco = new SimExport(ecoFolder, 600_000L, 50_000_000L, null, null, who -> SimExport.Position.NONE, at -> "{\"t\":" + at + "}");
		withEco.tick(List.of(bot), 5L);
		eq(1, Files.readAllLines(ecoFolder.resolve("LivingPopulation-economy.jsonl")).size(), "a sample also writes one economy line");
		withEco.tick(List.of(bot), 6L);
		eq(1, Files.readAllLines(ecoFolder.resolve("LivingPopulation-economy.jsonl")).size(), "and none in between");
		final Path ecoRun = withEco.newRun(10L);
		truth((ecoRun != null) && Files.exists(ecoRun.resolve("LivingPopulation-economy.jsonl")), "a new run archives the economy file with the rest");
		final Path ecoFile = ecoFolder.resolve("LivingPopulation-economy.jsonl");
		Files.writeString(ecoFile, "live");
		Files.writeString(SimExport.chunk(ecoFile, 1), "one");
		Files.writeString(SimExport.chunk(ecoFile, 2), "two");
		final Path ecoRun2 = withEco.newRun(20L);
		truth((ecoRun2 != null) && Files.exists(ecoRun2.resolve("LivingPopulation-economy.jsonl")) && Files.exists(ecoRun2.resolve("LivingPopulation-economy.jsonl.1")) && Files.exists(ecoRun2.resolve("LivingPopulation-economy.jsonl.2")), "a new run moves the economy file with every numbered chunk");

		final Path rot = Files.createTempDirectory("simexport-rot").resolve("LivingPopulation-decisions.jsonl");
		eq(SimExport.chunk(rot, 1), SimExport.rotationTarget(rot), "a full file goes to .1");
		Files.writeString(SimExport.chunk(rot, 1), "fast chunk");
		eq(SimExport.chunk(rot, 2), SimExport.rotationTarget(rot), "a .1 that is there (a fast run that rotated once) is never replaced: the next full file is .2");
		Files.writeString(SimExport.chunk(rot, 2), "newer");
		eq(SimExport.chunk(rot, 3), SimExport.rotationTarget(rot), "and numbering carries on");
		// through the writer: a fast run left one .1 behind; at speed 1 the next rotation keeps it
		final Path rotFolder = Files.createTempDirectory("simexport-rot1x");
		final Path rotFile = rotFolder.resolve("LivingPopulation-decisions.jsonl");
		Files.writeString(SimExport.chunk(rotFile, 1), "fast chunk\n");
		Files.writeString(rotFile, "x".repeat(1_000_001) + "\n"); // past the smallest cap (1 MB)
		final SimExport small = new SimExport(rotFolder, 600_000L, 1L, null, null, who -> SimExport.Position.NONE, null);
		small.decision(bot, 6L, null, "after the fast run", null);
		small.tick(List.of(bot), 7L);
		eq("fast chunk\n", Files.readString(SimExport.chunk(rotFile, 1)), "at speed 1 a rotation after a fast run keeps the fast .1");
		truth(Files.exists(SimExport.chunk(rotFile, 2)) && Files.readString(SimExport.chunk(rotFile, 2)).startsWith("xxx"), "and the full file becomes .2");

		// AnalysisKeepChunks: at speed 1 the export stops growing; the oldest copies go, the rest move down a number
		final Path cap = Files.createTempDirectory("simexport-cap").resolve("LivingPopulation-decisions.jsonl");
		eq(SimExport.chunk(cap, 1), SimExport.rotationTarget(cap, 2), "with a cap and no copy yet a full file goes to .1");
		Files.writeString(SimExport.chunk(cap, 1), "one");
		eq(SimExport.chunk(cap, 2), SimExport.rotationTarget(cap, 2), "under the cap the next copy is .2 and .1 stays");
		eq("one", Files.readString(SimExport.chunk(cap, 1)), "and .1 is untouched");
		Files.writeString(SimExport.chunk(cap, 2), "two");
		eq(SimExport.chunk(cap, 2), SimExport.rotationTarget(cap, 2), "at the cap the new copy takes the last place");
		eq("two", Files.readString(SimExport.chunk(cap, 1)), "the oldest copy is dropped and .2 moved down to .1");
		truth(!Files.exists(SimExport.chunk(cap, 2)), "so .2 is free for the new copy");
		Files.writeString(SimExport.chunk(cap, 2), "three");
		Files.writeString(SimExport.chunk(cap, 3), "four");
		Files.writeString(SimExport.chunk(cap, 4), "five"); // more copies than the cap (left by a fast run or a larger cap before)
		eq(SimExport.chunk(cap, 2), SimExport.rotationTarget(cap, 2), "copies past the cap are trimmed to the cap at once");
		eq("five", Files.readString(SimExport.chunk(cap, 1)), "keeping the newest");
		truth(!Files.exists(SimExport.chunk(cap, 2)) && !Files.exists(SimExport.chunk(cap, 3)) && !Files.exists(SimExport.chunk(cap, 4)), "and nothing above it");
		eq(SimExport.chunk(cap, 2), SimExport.rotationTarget(cap, 0), "0 keeps every copy");
		eq("five", Files.readString(SimExport.chunk(cap, 1)), "and moves none");
		// through the writer at speed 1: a long run stays at the cap
		final Path capFolder = Files.createTempDirectory("simexport-cap1x");
		final Path capFile = capFolder.resolve("LivingPopulation-decisions.jsonl");
		SimExport.setKeepChunks(1);
		try
		{
			final SimExport capped = new SimExport(capFolder, 600_000L, 1L, null, null, who -> SimExport.Position.NONE, null);
			for (int round = 0; round < 3; round++)
			{
				Files.writeString(capFile, ("r" + round) + "x".repeat(1_000_001) + "\n"); // past the smallest cap (1 MB)
				capped.decision(bot, 10L + round, null, "round " + round, null);
				capped.tick(List.of(bot), 11L + round);
			}
			truth(Files.readString(SimExport.chunk(capFile, 1)).startsWith("r2"), "with AnalysisKeepChunks 1 the one copy is the newest full file");
			truth(!Files.exists(SimExport.chunk(capFile, 2)), "and no second copy is made");
		}
		finally
		{
			SimExport.setKeepChunks(2);
		}

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}

	/** Splits one CSV row, honouring quotes. */
	private static List<String> splitCsv(String row)
	{
		final List<String> fields = new ArrayList<>();
		final StringBuilder field = new StringBuilder();
		boolean quoted = false;
		for (int i = 0; i < row.length(); i++)
		{
			final char c = row.charAt(i);
			if (quoted)
			{
				if ((c == '"') && ((i + 1) < row.length()) && (row.charAt(i + 1) == '"'))
				{
					field.append('"');
					i++;
				}
				else if (c == '"')
				{
					quoted = false;
				}
				else
				{
					field.append(c);
				}
			}
			else if (c == '"')
			{
				quoted = true;
			}
			else if (c == ',')
			{
				fields.add(field.toString());
				field.setLength(0);
			}
			else
			{
				field.append(c);
			}
		}
		fields.add(field.toString());
		return fields;
	}

	private static void eq(Object expected, Object actual, String what)
	{
		checks++;
		if ((expected == null) ? (actual == null) : expected.equals(actual))
		{
			System.out.println("  ok   " + what);
		}
		else
		{
			failures++;
			System.out.println("  FAIL " + what + " (expected " + expected + ", got " + actual + ")");
		}
	}

	private static void truth(boolean condition, String what)
	{
		checks++;
		if (condition)
		{
			System.out.println("  ok   " + what);
		}
		else
		{
			failures++;
			System.out.println("  FAIL " + what);
		}
	}
}
