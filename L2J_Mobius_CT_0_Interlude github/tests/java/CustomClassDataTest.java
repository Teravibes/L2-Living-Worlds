import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.SchemaFactory;

import org.l2jmobius.gameserver.data.xml.CustomClassData;
import org.l2jmobius.gameserver.model.actor.enums.creature.Race;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.script.ClassRewards;
import org.l2jmobius.gameserver.modules.ModuleResourceRegistry;
import org.l2jmobius.gameserver.modules.ModuleResourceType;

/**
 * The module custom classes: parse and validation of customClasses.xml, the parent chain, and the data that follows a custom class through its mirror,
 * checked against what the Plague test branch hard-coded (inline copies below, from test/plague-knight-r21 b1b977942 against the stock files).
 * Run from the game folder.
 */
public class CustomClassDataTest
{
	private static int checks = 0;
	private static int failures = 0;
	
	private static final String PLAGUE_XML = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
		+ "<list xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:noNamespaceSchemaLocation=\"%XSD%\">\n"
		+ "\t<class id=\"197\" name=\"Plague Warden\" race=\"HUMAN\" type=\"fighter\" parent=\"0\" mirror=\"4\" playerOnly=\"true\" olympiad=\"false\"><removedSkill id=\"3\"/><removedSkill id=\"16\"/><removedSkill id=\"56\"/><removedSkill id=\"226\"/></class>\n"
		+ "\t<class id=\"198\" name=\"Plague Knight\" race=\"HUMAN\" type=\"fighter\" parent=\"197\" mirror=\"6\" neverSubclassed=\"true\"/>\n"
		+ "\t<class id=\"199\" name=\"Plague Templar\" race=\"HUMAN\" type=\"fighter\" parent=\"198\" mirror=\"91\" olympiad=\"true\"/>\n"
		+ "</list>\n";
	
	// What r21 hard-coded for Plague Warden 197 / Knight 198 / Templar 199, each next to its mirror (Human Knight 4 / Dark Avenger 6 / Hell Knight 91).
	private static final String[] R21_CATEGORIES = {
		"APM_1ST_KNIGHT_GROUP,BEGINNER_FIGHTER,FIGHTER_GROUP,HEAVY_ARMOR_CLASS,HUMAN_2ND_GROUP,HUMAN_FALL_CLASS,KNIGHT_GROUP,MELEE_ATTACKER,RECOM_KNIGHT_GROUP,SECOND_CLASS_GROUP,TANKER_GROUP,WHITE_MAGIC_GROUP",
		"APM_2ND_KNIGHT_GROUP,BEGINNER_FIGHTER,DARK_TANKER_GROUP,DIVISION_TANKER,FIGHTER_GROUP,HEAVY_ARMOR_CLASS,HUMAN_FALL_CLASS,MELEE_ATTACKER,RECOM_KNIGHT_GROUP,SHIELD_MASTER2_3,SUBCLASS_TANKER,SUBJOB_GROUP_KNIGHT,SUB_GROUP_HEF,SUB_GROUP_KNIGHT,TANKER_GROUP,THIRD_CLASS_GROUP",
		"APM_3RD_KNIGHT_GROUP,DARK_TANKER_GROUP,DIVISION_TANKER,FIGHTER_GROUP,FOURTH_CLASS_GROUP,HEAVY_ARMOR_CLASS,HUMAN_FALL_CLASS,HUMAN_FOURTH_CLASS_GROUP,MELEE_ATTACKER,RECOM_KNIGHT_GROUP,SHIELD_MASTER,SHIELD_MASTER2_3,SUBCLASS_TANKER,SUBJOB_GROUP_KNIGHT,SUB_GROUP_HEF,SUB_GROUP_KNIGHT,TANKER_CATEGORY,TANKER_GROUP,WARRIOR_CLOACK"
	};
	private static final String[] R21_TRAINERS = {
		"30010,30014,30027,30028,30029,30064,30065,30105,30106,30108,30184,30185,30325,30326,30690,30691,30849,30850,30851,30900,30901,30902,31277,31322,31966",
		"30010,30014,30027,30028,30029,30064,30065,30105,30106,30108,30184,30185,30325,30326,30690,30691,30849,30850,30851,30900,30901,30902,31277,31322,31966",
		"31277,31322,31966"
	};
	private static final String[] R21_DYES = {
		"1,2,3,4,5,6,8,11,13,14,15,16,17,18,20,23,25,26,27,28,29,30,32,35",
		"37,38,39,40,41,42,44,47,49,50,51,52,53,54,56,59,61,62,63,64,65,66,68,71,73,74,75,76,77,78,80,83,85,86,87,88,89,90,92,95,97,98,99,100,101,102,104,107,109,110,111,112,113,114,116,119,121,122,123,124,125,126,128,131,133,134,135,136,137,138,140,143,145,146,147,148,149,150,152,155,157,158,159,160,161,162,164,167,169,170,171,172,173,174,176,179",
		"37,38,39,40,41,42,44,47,49,50,51,52,53,54,56,59,61,62,63,64,65,66,68,71,73,74,75,76,77,78,80,83,85,86,87,88,89,90,92,95,97,98,99,100,101,102,104,107,109,110,111,112,113,114,116,119,121,122,123,124,125,126,128,131,133,134,135,136,137,138,140,143,145,146,147,148,149,150,152,155,157,158,159,160,161,162,164,167,169,170,171,172,173,174,176,179"
	};
	private static final int[] PLAGUE = {197, 198, 199};
	
	private static void truth(boolean ok, String what)
	{
		checks++;
		if (!ok)
		{
			failures++;
		}
		System.out.println((ok ? "  ok   " : "  FAIL ") + what);
	}
	
	private static String read(String path) throws Exception
	{
		return Files.readString(Path.of(path));
	}
	
	private static Set<String> set(String csv)
	{
		return new TreeSet<>(Arrays.asList(csv.split(",")));
	}
	
	private static final String DATA = "dist/game/data/";
	
	private static Path writeXml(Path dir, String name, String body) throws Exception
	{
		final Path file = dir.resolve(name);
		Files.writeString(file, body.replace("%XSD%", Path.of(DATA + "xsd/customClasses.xsd").toAbsolutePath().toUri().toString()));
		return file;
	}
	
	public static void main(String[] args) throws Exception
	{
		final Logger logger = Logger.getLogger(CustomClassData.class.getName());
		final List<String> logged = new ArrayList<>();
		final Handler capture = new Handler()
		{
			@Override
			public void publish(LogRecord record)
			{
				logged.add(record.getMessage());
			}
			
			@Override
			public void flush()
			{
			}
			
			@Override
			public void close()
			{
			}
		};
		logger.addHandler(capture);
		logger.setUseParentHandlers(false);
		
		final Path dir = Files.createTempDirectory("customclasses");
		final CustomClassData data = CustomClassData.getInstance();
		truth(data.getDefined().isEmpty(), "with no module data no custom class is defined");
		
		// The xsd accepts the Plague file and refuses an id below 197.
		final SchemaFactory factory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
		final javax.xml.validation.Validator validator = factory.newSchema(new StreamSource(new File(DATA + "xsd/customClasses.xsd"))).newValidator();
		boolean valid = true;
		try
		{
			validator.validate(new StreamSource(writeXml(dir, "plague.xml", PLAGUE_XML).toFile()));
		}
		catch (Exception e)
		{
			valid = false;
		}
		truth(valid, "customClasses.xsd accepts the Plague class file");
		boolean refused = false;
		try
		{
			validator.validate(new StreamSource(writeXml(dir, "low.xml", PLAGUE_XML.replace("id=\"197\"", "id=\"196\"")).toFile()));
		}
		catch (Exception e)
		{
			refused = true;
		}
		truth(refused, "customClasses.xsd refuses id 196");
		
		// Parse the Plague file.
		data.parseFile(writeXml(dir, "plague.xml", PLAGUE_XML).toFile());
		final PlayerClass c197 = PlayerClass.getPlayerClass(197);
		final PlayerClass c198 = PlayerClass.getPlayerClass(198);
		final PlayerClass c199 = PlayerClass.getPlayerClass(199);
		truth((c197 != null) && (c198 != null) && (c199 != null) && (data.getDefined().size() == 3), "the file defines 197, 198 and 199");
		truth((c197.getParent() == PlayerClass.FIGHTER) && (c198.getParent() == c197) && (c199.getParent() == c198), "parent chain: Human Fighter > 197 > 198 > 199");
		truth((c197.level() == 1) && (c198.level() == 2) && (c199.level() == 3), "levels follow the parent (1, 2, 3)");
		truth((c199.getRootClass() == PlayerClass.FIGHTER) && c199.childOf(c197) && c199.childOf(PlayerClass.FIGHTER) && !c199.childOf(PlayerClass.KNIGHT) && c199.equalsOrChildOf(c199), "root class and childOf follow the chain");
		truth(PlayerClass.FIGHTER.getNextClasses().contains(c197) && c197.getNextClasses().contains(c198) && c198.getNextClasses().contains(c199), "each parent's next-class set gets the slot");
		truth((c197.getRace() == Race.HUMAN) && !c197.isMage() && !c197.isSummoner() && c197.isOfRace(Race.HUMAN), "race and type come from the definition");
		truth(c197.isPlayerOnly() && c198.isPlayerOnly() && c199.isPlayerOnly(), "custom classes are player-only by default");
		truth((c197.getMirror() == PlayerClass.KNIGHT) && (c198.getMirror() == PlayerClass.DARK_AVENGER) && (c199.getMirror() == PlayerClass.HELL_KNIGHT), "mirrors are Human Knight, Dark Avenger and Hell Knight");
		truth(!c197.isOlympiadClass() && !c198.isOlympiadClass() && c199.isOlympiadClass(), "only 199 takes part in the Olympiad (r21 hard-coded 199 in Olympiad and OlympiadManager)");
		truth(!c197.isNeverSubclassed() && c198.isNeverSubclassed() && !c199.isNeverSubclassed(), "only 198 is never offered as a subclass (r21 neverSubclassed)");
		truth(c197.isRemovedSkill(3) && c197.isRemovedSkill(226) && !c197.isRemovedSkill(4) && c199.isRemovedSkill(16) && c199.getRemovedSkills().equals(Set.of(3, 16, 56, 226)), "removedSkill 3, 16, 56 and 226 (r21 PLAGUE_DROPPED_SKILLS) follow down the custom chain");
		truth(!PlayerClass.KNIGHT.isRemovedSkill(3), "a stock class never has removed skills");
		truth(!c197.isOfType(org.l2jmobius.gameserver.model.actor.holders.player.ClassType.PRIEST) && c197.isOfType(org.l2jmobius.gameserver.model.actor.holders.player.ClassType.FIGTHER), "fighter type");
		truth(PlayerClass.definedValues().contains(c199) && (PlayerClass.definedValues().size() == 89 + 3), "definedValues lists the stock classes and the defined custom ones");
		
		// What r21 hard-coded, from the mirrors alone.
		final String categoryXml = read(DATA + "CategoryData.xml");
		final Map<String, Set<Integer>> categories = new LinkedHashMap<>();
		final Matcher cm = Pattern.compile("<category name=\"(\\w+)\">(.*?)</category>", Pattern.DOTALL).matcher(categoryXml);
		while (cm.find())
		{
			final Set<Integer> ids = new HashSet<>();
			final Matcher im = Pattern.compile("<id>(\\d+)</id>").matcher(cm.group(2));
			while (im.find())
			{
				ids.add(Integer.parseInt(im.group(1)));
			}
			data.addMirrored(ids);
			categories.put(cm.group(1), ids);
		}
		for (int i = 0; i < 3; i++)
		{
			final Set<String> mine = new TreeSet<>();
			for (Map.Entry<String, Set<Integer>> e : categories.entrySet())
			{
				if (e.getValue().contains(PLAGUE[i]))
				{
					mine.add(e.getKey());
				}
			}
			truth(mine.equals(set(R21_CATEGORIES[i])), "categories of " + PLAGUE[i] + " equal r21's " + R21_CATEGORIES[i].split(",").length + " (got " + mine.size() + ")");
		}
		truth(categories.get("HUMAN_2ND_GROUP").contains(4) && !categories.get("TANKER_GROUP").contains(196), "stock members are kept and no other id is added");
		
		final String learnXml = read(DATA + "SkillLearn.xml");
		final Matcher nm = Pattern.compile("<npc id=\"(\\d+)\">(.*?)</npc>", Pattern.DOTALL).matcher(learnXml);
		final Map<Integer, List<PlayerClass>> trainers = new LinkedHashMap<>();
		while (nm.find())
		{
			final List<PlayerClass> classes = new ArrayList<>();
			final Matcher km = Pattern.compile("<classId>(\\d+)</classId>").matcher(nm.group(2));
			while (km.find())
			{
				classes.add(PlayerClass.getPlayerClass(Integer.parseInt(km.group(1))));
			}
			data.addMirroredClasses(classes);
			trainers.put(Integer.parseInt(nm.group(1)), classes);
		}
		for (int i = 0; i < 3; i++)
		{
			final Set<String> mine = new TreeSet<>();
			for (Map.Entry<Integer, List<PlayerClass>> e : trainers.entrySet())
			{
				if (e.getValue().contains(PlayerClass.getPlayerClass(PLAGUE[i])))
				{
					mine.add(String.valueOf(e.getKey()));
				}
			}
			truth(mine.equals(set(R21_TRAINERS[i])), "skill trainers of " + PLAGUE[i] + " equal r21's " + R21_TRAINERS[i].split(",").length + " NPCs (got " + mine.size() + ")");
		}
		
		final String hennaXml = read(DATA + "stats/hennaList.xml");
		final Matcher hm = Pattern.compile("<henna[ >].*?</henna>", Pattern.DOTALL).matcher(hennaXml);
		final Map<Integer, List<PlayerClass>> dyes = new LinkedHashMap<>();
		while (hm.find())
		{
			final List<PlayerClass> classes = new ArrayList<>();
			final Matcher km = Pattern.compile("<classId>(\\d+)</classId>").matcher(hm.group());
			while (km.find())
			{
				classes.add(PlayerClass.getPlayerClass(Integer.parseInt(km.group(1))));
			}
			data.addMirroredClasses(classes);
			dyes.put(Integer.parseInt(Pattern.compile("dyeId=\"(\\d+)\"").matcher(hm.group()).results().findFirst().get().group(1)), classes);
		}
		for (int i = 0; i < 3; i++)
		{
			final Set<String> mine = new TreeSet<>();
			for (Map.Entry<Integer, List<PlayerClass>> e : dyes.entrySet())
			{
				if (e.getValue().contains(PlayerClass.getPlayerClass(PLAGUE[i])))
				{
					mine.add(String.valueOf(e.getKey()));
				}
			}
			truth(mine.equals(set(R21_DYES[i])), "hennas of " + PLAGUE[i] + " equal r21's " + R21_DYES[i].split(",").length + " dyes (got " + mine.size() + ")");
		}
		
		// Quest DF_REWARD_35 / _39: r21 added 197 with the Human Knight's value.
		final ClassRewards rewards = new ClassRewards();
		rewards.put(1, 61);
		rewards.put(4, 45);
		rewards.put(6, 50);
		truth(Integer.valueOf(45).equals(rewards.get(197)) && Integer.valueOf(45).equals(rewards.get(4)) && Integer.valueOf(61).equals(rewards.get(1)), "a reward map gives 197 the Human Knight's reward (r21 DF_REWARD_35.put(197, 45))");
		truth(Integer.valueOf(50).equals(rewards.get(198)) && (rewards.get(2) == null) && (rewards.get(500) == null) && (rewards.get(199) == null), "a custom class follows its mirror's entry (198 the Dark Avenger's), other ids and a mirror without an entry stay unmapped");
		final ClassRewards own = new ClassRewards();
		own.put(4, 45);
		own.put(197, 99);
		truth(Integer.valueOf(99).equals(own.get(197)), "an entry of the custom class's own wins over its mirror");
		
		// Subclass rules: r21 put PLAGUE_KNIGHT in subclassSetMap with the Dark Avenger set and in neverSubclassed; 199 and 197 have no entry of their own.
		final Set<PlayerClass> subclassSet1 = Set.of(PlayerClass.DARK_AVENGER, PlayerClass.PALADIN, PlayerClass.TEMPLE_KNIGHT, PlayerClass.SHILLIEN_KNIGHT);
		truth(subclassSet1.contains(c198.getMirror()) && !subclassSet1.contains(c197.getMirror()) && !subclassSet1.contains(c199.getMirror()), "VillageMaster looks a custom class up by its mirror: 198 gets the knight set (like r21), 197 and 199 get none (like r21)");
		
		// Validation: each failure is one clear log line and the class is skipped.
		final String[][] bad = {
			{"id below 197", "196", "HUMAN", "fighter", "0", "4"},
			{"id above 255", "256", "HUMAN", "fighter", "0", "4"},
			{"race", "210", "GIANT", "fighter", "0", "4"},
			{"type", "210", "HUMAN", "tank", "0", "4"},
			{"parent not defined", "210", "HUMAN", "fighter", "211", "4"},
			{"parent no class", "210", "HUMAN", "fighter", "150", "4"},
			{"mirror custom", "210", "HUMAN", "fighter", "0", "197"},
			{"mirror no class", "210", "HUMAN", "fighter", "0", "150"},
			{"parent itself", "210", "HUMAN", "fighter", "210", "4"},
		};
		for (String[] b : bad)
		{
			logged.clear();
			final boolean ok = data.define(new File("bad.xml"), Integer.parseInt(b[1]), "X", b[2], b[3], Integer.parseInt(b[4]), Integer.parseInt(b[5]), true, false, false, Set.of());
			truth(!ok && (logged.size() == 1) && logged.get(0).contains("skipped") && (PlayerClass.getPlayerClass(210) == null), "rejected with one log line: " + b[0]);
		}
		logged.clear();
		truth(!data.define(new File("cycle.xml"), 197, "Cycle", "HUMAN", "fighter", 199, 4, true, false, false, Set.of()) && (c197.getParent() == PlayerClass.FIGHTER), "a parent that descends from the class itself is refused (no cycle), the old definition stays");
		truth(data.define(new File("a.xml"), 210, "Mage", "HUMAN", "mage", 10, 11, false, false, false, Set.of()) && PlayerClass.getPlayerClass(210).isMage() && !PlayerClass.getPlayerClass(210).isPlayerOnly() && PlayerClass.MAGE.getNextClasses().contains(PlayerClass.getPlayerClass(210)), "a mage class can opt out of player-only; mage type is read");
		truth(data.define(new File("a.xml"), 211, "Summoner", "ELF", "summoner", 10, 11, true, false, false, Set.of()) && PlayerClass.getPlayerClass(211).isSummoner() && PlayerClass.getPlayerClass(211).isMage() && (PlayerClass.getPlayerClass(211).getRace() == Race.ELF), "a summoner class is mage and summoner");
		
		// Two modules defining the same slot: the higher-priority one wins and the log says so.
		final ModuleResourceRegistry registry = ModuleResourceRegistry.getInstance();
		final Path high = dir.resolve("modules/high/classes");
		final Path low = dir.resolve("modules/low/classes");
		Files.createDirectories(high);
		Files.createDirectories(low);
		writeXml(low, "c.xml", "<list xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:noNamespaceSchemaLocation=\"%XSD%\"><class id=\"230\" name=\"Low\" race=\"HUMAN\" type=\"fighter\" parent=\"0\" mirror=\"4\"/></list>");
		writeXml(high, "c.xml", "<list xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:noNamespaceSchemaLocation=\"%XSD%\"><class id=\"230\" name=\"High\" race=\"HUMAN\" type=\"fighter\" parent=\"1\" mirror=\"5\"/></list>");
		registry.register(ModuleResourceType.CLASSES, high.toFile(), "High"); // discovery registers the highest priority first
		registry.register(ModuleResourceType.CLASSES, low.toFile(), "Low");
		logged.clear();
		data.load();
		truth((PlayerClass.getPlayerClass(230) != null) && (PlayerClass.getPlayerClass(230).getDefinition().name().equals("High")) && (PlayerClass.getPlayerClass(230).getParent() == PlayerClass.WARRIOR) && (PlayerClass.getPlayerClass(230).getMirror() == PlayerClass.PALADIN), "the higher-priority module's class 230 wins");
		truth(!PlayerClass.FIGHTER.getNextClasses().contains(PlayerClass.getPlayerClass(230)) && PlayerClass.WARRIOR.getNextClasses().contains(PlayerClass.getPlayerClass(230)), "the replaced definition left its old parent's next-class set");
		truth(logged.stream().anyMatch(m -> m.contains("custom class 230") && m.contains("higher-priority module 'High' wins")), "the clash is logged like skipAgainstStock");
		truth((PlayerClass.getPlayerClass(197) == null) && (PlayerClass.getPlayerClass(210) == null), "a reload starts from undefined slots (the earlier test definitions are gone)");
		
		System.out.println();
		System.out.println(checks + " checks, " + failures + " failures");
		if (failures > 0)
		{
			System.exit(1);
		}
	}
}
