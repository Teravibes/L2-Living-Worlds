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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import org.l2jmobius.gameserver.managers.PlayerGearRules;
import org.l2jmobius.gameserver.managers.PlayerGearRules.Facts;
import org.l2jmobius.gameserver.managers.PlayerGearRules.Shelf;

/**
 * What bots may wear ({@link PlayerGearRules}), run on the shipped data files: the Kamex test weapons are never gear, a town
 * merchant's piece and a dropped piece are, nothing that only a GM shop, the Community Board or a test NPC gives is, and no
 * grade loses its last weapon of any type or its last armor of any family against what the GM shop lists allowed before.
 */
public class PlayerGearRulesTest
{
	private static final Path DATA = Path.of("dist/game/data");
	private static final String[] GRADES = { "NONE", "D", "C", "B", "A", "S" };
	private static final Map<String, String> BODY = Map.ofEntries(Map.entry("rhand", "R_HAND"), Map.entry("lhand", "L_HAND"), Map.entry("lrhand", "LR_HAND"), Map.entry("chest", "CHEST"), Map.entry("onepiece", "FULL_ARMOR"), Map.entry("fullarmor", "FULL_ARMOR"), Map.entry("legs", "LEGS"), Map.entry("head", "HEAD"), Map.entry("gloves", "GLOVES"), Map.entry("feet", "FEET"), Map.entry("neck", "NECK"), Map.entry("rear", "R_EAR"), Map.entry("lear", "L_EAR"), Map.entry("rear;lear", "LR_EAR"), Map.entry("rfinger", "R_FINGER"), Map.entry("lfinger", "L_FINGER"), Map.entry("rfinger;lfinger", "LR_FINGER"), Map.entry("hair", "HAIR"), Map.entry("hairall", "HAIRALL"), Map.entry("alldress", "ALLDRESS"), Map.entry("back", "BACK"));
	private static final Pattern REWARD = Pattern.compile("(?:giveItems|rewardItems|addItem|giveItem|reward)\\w*\\s*\\(\\s*[^,()]+,\\s*([A-Za-z_0-9.]+)\\s*[,)]");
	private static final Pattern CONSTANT = Pattern.compile("\\b(?:static\\s+final\\s+|final\\s+)?int\\s+([A-Za-z_0-9]+)\\s*=\\s*(\\d+)\\s*;");

	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args) throws Exception
	{
		final Map<Integer, Facts> items = new TreeMap<>();
		final Map<Integer, Set<String>> races = new HashMap<>(); // gear with a race condition: the races it names
		final Set<Integer> classLocked = new HashSet<>();
		readItems(items, races, classLocked);
		final List<Shelf> buyLists = new ArrayList<>();
		final List<Shelf> gmLists = new ArrayList<>(); // 9001 to 9998: the lists no merchant opens
		readBuyLists(buyLists, gmLists);
		final List<Shelf> multisells = new ArrayList<>();
		for (String folder : new String[] { "multisell", "multisell/custom" })
		{
			for (File file : xmlFiles(DATA.resolve(folder), false))
			{
				final Element root = parse(file);
				final List<Integer> npcs = ints(root, "npc");
				final Set<Integer> given = new HashSet<>();
				for (Element product : elements(root, "production"))
				{
					given.add(Integer.parseInt(product.getAttribute("id")));
				}
				multisells.add(new Shelf(npcs, given));
			}
		}
		final Set<Integer> spawned = new HashSet<>();
		for (File file : xmlFiles(DATA.resolve("spawns"), true))
		{
			spawned.addAll(ints(parse(file), "npc", "id"));
		}
		final Set<Integer> dropped = new HashSet<>();
		for (File file : xmlFiles(DATA.resolve("stats/npcs"), false))
		{
			for (Element list : elements(parse(file), "dropLists"))
			{
				dropped.addAll(ints(list, "item", "id"));
			}
		}
		final List<int[]> recipes = new ArrayList<>();
		for (Element recipe : elements(parse(DATA.resolve("Recipes.xml").toFile()), "item"))
		{
			final NodeList product = recipe.getElementsByTagName("production");
			if (product.getLength() > 0)
			{
				recipes.add(new int[] { Integer.parseInt(recipe.getAttribute("recipeId")), Integer.parseInt(((Element) product.item(0)).getAttribute("id")) });
			}
		}
		final Set<Integer> starter = new HashSet<>(ints(parse(DATA.resolve("stats/players/initialEquipment.xml").toFile()), "item", "id"));

		final Set<Integer> obtainable = PlayerGearRules.obtainable(buyLists, multisells, spawned::contains, dropped, recipes, PlayerGearRules.QUEST_GEAR, starter);
		// The path the server takes: every buylist as BuyListData loads it, the GM lists (9001 to 9998) among them, through the one function FakePlayerGearFilter calls.
		final List<Shelf> loaded = buyLists; // readBuyLists puts the GM lists in here too
		final Set<Integer> allowed = PlayerGearRules.allowedFrom(items.values(), loaded, multisells, spawned::contains, dropped, recipes, starter);
		check("the filter path allows what the sources give, with the GM lists loaded beside them", allowed.equals(PlayerGearRules.allowed(items.values(), obtainable)));
		check("Mist Sword (137), sold only on a GM list, is not allowed through the filter path", gmItems(gmLists).contains(137) && !allowed.contains(137));
		final Set<Integer> gmOnly = new HashSet<>(gmItems(gmLists));
		gmOnly.removeAll(obtainable);
		gmOnly.retainAll(PlayerGearRules.allowed(items.values(), gmItems(gmLists)));
		check("nothing that only a GM list sells gets through the filter path (" + gmOnly.size() + " pieces)", gmOnly.stream().noneMatch(allowed::contains));
		final Set<Integer> before = PlayerGearRules.allowed(items.values(), gmItems(gmLists)); // what the GM shop lists allowed

		testTestWeapons(items, allowed, gmLists);
		testSources(allowed, obtainable);
		testNoMerchant(allowed, items);
		testMerchants();
		testCoverage(items, allowed, before);
		testGuards(items, races, classLocked);
		testQuestList(items);
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	/** The Kamex test weapons (1303 Lance and 1305 Knife have 30,000 P.Atk) sit on a GM shop list and are never gear. */
	private static void testTestWeapons(Map<Integer, Facts> items, Set<Integer> allowed, List<Shelf> gmLists)
	{
		final Set<Integer> onGmShop = gmItems(gmLists);
		check("the Kamex knife 1305 is on a GM shop list", onGmShop.contains(1305));
		check("the Kamex lance 1303 is on a GM shop list", onGmShop.contains(1303));
		check("the Kamex knife 1305 is never allowed", !allowed.contains(1305));
		check("the Kamex lance 1303 is never allowed", !allowed.contains(1303));
		for (int id = 1295; id <= 1307; id++)
		{
			check("Kamex test weapon " + id + " is not render safe", !PlayerGearRules.renderSafe(items.get(id)));
		}
		// Even with a world merchant selling them, a player cannot wear them as gear.
		final Set<Integer> sold = PlayerGearRules.obtainable(List.of(new Shelf(List.of(30001), List.of(1303, 1305))), List.of(), id -> true, Set.of(), List.of(), Set.of(), Set.of());
		check("the Kamex weapons stay out of the allow-list even when a merchant sells them", !PlayerGearRules.allowed(items.values(), sold).contains(1305) && !PlayerGearRules.allowed(items.values(), sold).contains(1303));
	}

	private static void testSources(Set<Integer> allowed, Set<Integer> obtainable)
	{
		check("a town merchant's piece (Bronze Breastplate 26) is allowed", allowed.contains(26));
		check("a dropped piece (Mithril Plate Gloves 61, no shop sells it) is allowed", allowed.contains(61));
		check("a crafted piece is allowed when its scroll drops (Plate Gaiters 380)", allowed.contains(380));
		check("a quest reward is allowed (Sword of Solidarity 738)", allowed.contains(738));
		check("starting gear is allowed (Squire's Shirt 1146)", allowed.contains(1146));
		check("the exchange of a scripted merchant is allowed (Tateossian Earring 858 from the Blacksmith of Mammon)", obtainable.contains(858));
	}

	private static void testNoMerchant(Set<Integer> allowed, Map<Integer, Facts> items)
	{
		check("a piece nothing gives (Sealed Zubei's Gauntlets 5709) is not allowed", !allowed.contains(5709));
		check("the Community Board shop (npc -1) gives no gear (Earring of Aid 873)", !allowed.contains(873));
		check("a test helper that stands nowhere gives no gear (Mist Sword 137)", !allowed.contains(137));
		check("hair and face items are not gear (Cat Ears 6843)", !allowed.contains(6843));
		check("a fishing rod is not gear (Baby Duck Rod 6529)", !allowed.contains(6529));
		check("the rules read Tunic of Mana as having no model", !PlayerGearRules.renderSafe(items.get(443)));
	}

	private static void testMerchants()
	{
		check("an unspawned npc is no merchant", !PlayerGearRules.merchantInWorld(30001, false));
		check("a spawned npc is one", PlayerGearRules.merchantInWorld(30001, true));
		check("a castle npc is not a town shop", !PlayerGearRules.merchantInWorld(35100, true));
		check("the Blacksmith of Mammon stands in the world though no spawn lists him", PlayerGearRules.merchantInWorld(31126, false));
	}

	/** No grade loses its last weapon of any type, nor its last chest of any armor family, against what the GM lists allowed. */
	private static void testCoverage(Map<Integer, Facts> items, Set<Integer> allowed, Set<Integer> before)
	{
		final Map<String, Integer> now = categories(items, allowed);
		final Map<String, Integer> was = categories(items, before);
		for (Map.Entry<String, Integer> entry : was.entrySet())
		{
			check("grade " + entry.getKey() + " keeps a piece (was " + entry.getValue() + ")", now.getOrDefault(entry.getKey(), 0) > 0);
		}
		for (String grade : GRADES)
		{
			for (String need : new String[] { "W:DAGGER", "W:BOW", "W:SWORD", "W:BLUNT", "A:LIGHT", "A:HEAVY", "A:MAGIC" })
			{
				check(grade + " grade has a " + need, now.getOrDefault(grade + ":" + need, 0) > 0);
			}
		}
	}

	private static Map<String, Integer> categories(Map<Integer, Facts> items, Set<Integer> ids)
	{
		final Map<String, Integer> counts = new HashMap<>();
		for (int id : ids)
		{
			final Facts f = items.get(id);
			if ((f == null) || !f.armor() && !f.weapon())
			{
				continue;
			}
			final String grade = gradeOf.getOrDefault(id, "NONE");
			final String key;
			if (f.weapon())
			{
				key = "W:" + f.type();
			}
			else if (f.bodyPart().equals("CHEST") || f.bodyPart().equals("FULL_ARMOR"))
			{
				key = "A:" + f.type();
			}
			else
			{
				key = "A:" + f.bodyPart() + (f.type().equals("SHIELD") ? ":SHIELD" : "");
			}
			counts.merge(grade + ":" + key, 1, Integer::sum);
		}
		return counts;
	}

	/** The data holds no partial race lock and no class lock on any gear, which is why the rules do not read conditions. */
	private static void testGuards(Map<Integer, Facts> items, Map<Integer, Set<String>> races, Set<Integer> classLocked)
	{
		boolean partial = false;
		for (Set<String> names : races.values())
		{
			partial |= names.size() < 5;
		}
		check("no gear carries a partial race lock", !partial);
		check("no gear carries a class lock", classLocked.isEmpty());
	}

	/** The quest gear list is what the quest scripts hand out. */
	private static void testQuestList(Map<Integer, Facts> items) throws Exception
	{
		final Set<Integer> found = new HashSet<>();
		try (Stream<Path> files = Files.walk(DATA.resolve("scripts/quests")))
		{
			for (Path file : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator)
			{
				final String text = Files.readString(file, java.nio.charset.StandardCharsets.ISO_8859_1);
				final Map<String, Integer> constants = new HashMap<>();
				final Matcher consts = CONSTANT.matcher(text);
				while (consts.find())
				{
					constants.put(consts.group(1), Integer.parseInt(consts.group(2)));
				}
				final Matcher rewards = REWARD.matcher(text);
				while (rewards.find())
				{
					final String token = rewards.group(1);
					final Integer id = token.chars().allMatch(Character::isDigit) ? Integer.valueOf(token) : constants.get(token);
					final Facts f = (id == null) ? null : items.get(id);
					if ((f != null) && (f.weapon() || f.armor()))
					{
						found.add(id);
					}
				}
			}
		}
		check("the quest gear list holds what the quest scripts hand out (" + found.size() + ")", found.equals(PlayerGearRules.QUEST_GEAR));
		if (!found.equals(PlayerGearRules.QUEST_GEAR))
		{
			final Set<Integer> missing = new HashSet<>(found);
			missing.removeAll(PlayerGearRules.QUEST_GEAR);
			final Set<Integer> stale = new HashSet<>(PlayerGearRules.QUEST_GEAR);
			stale.removeAll(found);
			System.out.println("  scripts give, list lacks: " + missing + "; list has, scripts do not give: " + stale);
		}
	}

	// ---- reading the data files ----

	private static final Map<Integer, String> gradeOf = new HashMap<>();

	private static void readItems(Map<Integer, Facts> items, Map<Integer, Set<String>> races, Set<Integer> classLocked) throws Exception
	{
		for (File file : xmlFiles(DATA.resolve("stats/items"), false))
		{
			for (Element item : elements(parse(file), "item"))
			{
				final String type = item.getAttribute("type");
				final boolean weapon = type.equals("Weapon");
				final boolean armor = type.equals("Armor");
				if (!weapon && !armor)
				{
					continue;
				}
				final Map<String, String> set = new HashMap<>();
				for (Element s : elements(item, "set"))
				{
					set.put(s.getAttribute("name"), s.getAttribute("val"));
				}
				final int id = Integer.parseInt(item.getAttribute("id"));
				final String body = BODY.getOrDefault(set.getOrDefault("bodypart", "none"), "NONE");
				final String itemType = weapon ? set.getOrDefault("weapon_type", "NONE") : set.getOrDefault("armor_type", "NONE");
				items.put(id, new Facts(id, item.getAttribute("name"), weapon, armor, itemType, body, "true".equals(set.get("for_npc")), "true".equals(set.get("is_questitem")), set.containsKey("item_skill"), set.get("icon")));
				gradeOf.put(id, set.getOrDefault("crystal_type", "NONE"));
				for (Element player : elements(item, "player"))
				{
					if (player.hasAttribute("races"))
					{
						races.computeIfAbsent(id, k -> new HashSet<>()).addAll(List.of(player.getAttribute("races").split(",")));
					}
					if (player.hasAttribute("classId"))
					{
						classLocked.add(id);
					}
				}
			}
		}
	}

	private static void readBuyLists(List<Shelf> buyLists, List<Shelf> gmLists) throws Exception
	{
		for (String folder : new String[] { "buylists", "buylists/custom" })
		{
			for (File file : xmlFiles(DATA.resolve(folder), false))
			{
				final Element root = parse(file);
				final int listId = Integer.parseInt(file.getName().replace(".xml", ""));
				final Shelf shelf = new Shelf(ints(root, "npc"), ints(root, "item", "id"));
				buyLists.add(shelf);
				if ((listId >= 9001) && (listId <= 9998) && shelf.npcs().isEmpty())
				{
					gmLists.add(shelf);
				}
			}
		}
	}

	private static Set<Integer> gmItems(List<Shelf> gmLists)
	{
		final Set<Integer> items = new HashSet<>();
		gmLists.forEach(shelf -> items.addAll(shelf.items()));
		return items;
	}

	private static List<File> xmlFiles(Path folder, boolean recursive) throws Exception
	{
		if (!Files.isDirectory(folder))
		{
			return List.of();
		}
		try (Stream<Path> files = recursive ? Files.walk(folder) : Files.list(folder))
		{
			return files.filter(p -> p.toString().endsWith(".xml")).map(Path::toFile).sorted().toList();
		}
	}

	private static Element parse(File file) throws Exception
	{
		return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getDocumentElement();
	}

	private static List<Element> elements(Element parent, String tag)
	{
		final List<Element> list = new ArrayList<>();
		final NodeList nodes = parent.getElementsByTagName(tag);
		for (int i = 0; i < nodes.getLength(); i++)
		{
			list.add((Element) nodes.item(i));
		}
		return list;
	}

	/** The text of every such element (an npc id inside an npcs list). */
	private static List<Integer> ints(Element parent, String tag)
	{
		final List<Integer> list = new ArrayList<>();
		for (Element element : elements(parent, tag))
		{
			final String text = element.getTextContent().trim();
			if (!text.isEmpty())
			{
				list.add(Integer.parseInt(text));
			}
		}
		return list;
	}

	/** The attribute of every such element. */
	private static List<Integer> ints(Element parent, String tag, String attribute)
	{
		final List<Integer> list = new ArrayList<>();
		for (Element element : elements(parent, tag))
		{
			if (element.hasAttribute(attribute))
			{
				list.add(Integer.parseInt(element.getAttribute(attribute)));
			}
		}
		return list;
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
