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
package org.l2jmobius.gameserver.managers;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;

/**
 * What gear bots and phantoms may wear: a piece a player can really get, that renders safely. Pure rules over plain data
 * (the item facts and the source lists), so a test can feed them the data files; {@link FakePlayerGearFilter} feeds them the
 * loaded game data. No GM shop list takes part: a buylist counts only when a merchant stands in the world.
 * <p>
 * A piece is <b>obtainable</b> when it is: on a town merchant's buylist, in a multisell exchange of a merchant, dropped or
 * spoiled by a monster, the product of a recipe whose scroll is itself obtainable, a quest reward, or starting gear.
 */
public final class PlayerGearRules
{
	/**
	 * The facts of one item the rules need.
	 * @param id the item
	 * @param name its name
	 * @param weapon whether it is a weapon
	 * @param armor whether it is armor (shields and jewelry included)
	 * @param type the weapon type or armor type, by its enum name (SWORD, MAGIC, SHIELD...)
	 * @param bodyPart the body part, by its enum name (R_HAND, FULL_ARMOR, LR_EAR...)
	 * @param forNpc the for_npc flag
	 * @param questItem the quest item flag
	 * @param hasSkills whether it carries an item skill
	 * @param icon its icon, or null
	 */
	public record Facts(int id, String name, boolean weapon, boolean armor, String type, String bodyPart, boolean forNpc, boolean questItem, boolean hasSkills, String icon)
	{
	}

	/**
	 * A buylist or multisell list.
	 * @param npcs the merchants it opens for
	 * @param items what it sells or gives
	 */
	public record Shelf(Collection<Integer> npcs, Collection<Integer> items)
	{
	}

	/**
	 * One exchange of a single piece for another: a multisell entry that takes one item (and only adena or Ancient Adena beside it)
	 * and gives one. The Mammon lists use it to unseal a sealed piece and to take a special ability off a weapon.
	 * @param npcs the merchants the list opens for
	 * @param from what it takes
	 * @param to what it gives
	 */
	public record Swap(Collection<Integer> npcs, int from, int to)
	{
	}

	/** Mammon's merchants: the Merchant, the Blacksmith (both put in by the Seven Signs script) and the Black Marketeer. Their lists take pieces players hold and turn them into other pieces. */
	private static final Set<Integer> MAMMON = Set.of(31092, 31113, 31126);

	/**
	 * The weapons the Monument of Heroes gives a hero (ai/others/MonumentOfHeroes WEAPONS): Infinity Blade, Cleaver, Axe, Rod,
	 * Crusher, Scepter, Stinger, Fang, Bow, Wing and Spear. The script hands them out directly, no list shows it, so they are named
	 * here (PlayerGearRulesTest checks the list against the script). Their own item data keeps them to heroes (isHero condition,
	 * not tradeable): a phantom pool never picks one (it needs a tradeable item), and a non-hero cannot put one on.
	 */
	public static final Set<Integer> HERO_WEAPONS = Set.of(6611, 6612, 6613, 6614, 6615, 6616, 6617, 6618, 6619, 6620, 6621);

	/**
	 * Merchants the Seven Signs and Miss Queen's script put in the world when they need them: no static spawn, but real
	 * (Merchant of Mammon, Blacksmith of Mammon, Miss Queen).
	 */
	private static final Set<Integer> SCRIPTED_MERCHANTS = Set.of(31113, 31126, 31760);

	/**
	 * Weapons that are not player gear (FPC-357). The NPC weapons here carry no for_npc flag and their own icon, so neither the
	 * flag nor the monster icon catches them. The rest exist in the item data but nothing gives them to a player in Interlude.
	 * The test weapons of the Kamex NPC (1295 to 1307: Lance 1303 and Knife 1305 have 30,000 P.Atk) are also on the GM shop.
	 */
	private static final Set<Integer> NOT_PLAYER_WEAPONS = Set.of( //
		1376, // Guard Spear (castle guards)
		2507, // Lizardspear (monsters)
		85, // Phantom Sword
		147, // Tear of Darkness
		149, // Sword of Life
		165, // Yablonski's Hammer
		207, // Staff of Phantom
		209, // Divine Staff
		214, // The Staff
		237, // Dragon's Tooth
		290, // The Bow
		306, // Dragon Claw Axe
		// FPC-445: test weapons for the Kamex NPC ("a temporary item for Kamex").
		1295, 1296, 1297, 1298, 1299, 1300, 1301, 1302, 1303, 1304, 1305, 1306, 1307, //
		8530, // For Monsters Only (Squire's Sword)
		8763 // Elrokian Trap (a quest tool, no attack)
	);

	/** Armor the data allows on every race but that has no model for some: "Tunic of Mana" is invisible on an Orc mystic. */
	private static final Set<Integer> NO_MODEL = Set.of(443);

	/** The icon the client uses for monster weapons (Silenos Blowgun, Dreadbane, Giant Bar...). */
	private static final String MONSTER_WEAPON_ICON = "icon.weapon_monster_i00";

	/** Weapon types that are no fighting weapon: rods, flags, cursed-weapon stand-ins, and the ETC kind (books and tools). */
	private static final Set<String> NOT_WEAPON_TYPES = Set.of("FISHINGROD", "FLAG", "OWNTHING", "NONE", "ETC");

	private static final Set<String> WEAPON_PARTS = Set.of("R_HAND", "LR_HAND");

	/** Body parts a character dresses in: no hair or face items, no costumes, no cloaks, no pet gear. */
	private static final Set<String> ARMOR_PARTS = Set.of("L_HAND", "CHEST", "FULL_ARMOR", "LEGS", "HEAD", "GLOVES", "FEET", "NECK", "R_EAR", "L_EAR", "LR_EAR", "R_FINGER", "L_FINGER", "LR_FINGER");

	private static final Set<String> JEWEL_PARTS = Set.of("NECK", "R_EAR", "L_EAR", "LR_EAR", "R_FINGER", "L_FINGER", "LR_FINGER");

	/**
	 * Gear the quest scripts (data/scripts/quests) hand out, found by reading their giveItems and rewardItems calls.
	 * shortcut: read off the scripts by hand (PlayerGearRulesTest checks the list against them); a reward a script builds
	 * some other way is missing, and a new quest needs its gear added. Upgrade by reading the rewards from the quest data.
	 */
	public static final Set<Integer> QUEST_GEAR = Set.of(4, 20, 22, 23, 29, 31, 35, 36, 43, 48, 102, 103, 113, 133, 135, 188, 191, 316, 390, 401, 426, 441, 462, 472, 500, 625, 630, 738, 743, 744, 747, 748, 754, 852, 854, 874, 875, 880, 881, 883, 885, 905, 906, 916, 917, 931, 936, 975, 981, 989, 1119, 1142, 1181, 1182, 1506, 1507, 1508, 1509, 1510, 1511, 2435, 2437, 2450, 2451, 2455, 2459, 2463, 3026, 3027, 3028, 3029, 3471, 3912, 4665, 6408, 6529, 6843, 7680, 7683, 7694, 7850, 7851, 7852, 7853, 7854, 7855, 7856, 7857, 7858, 7859, 8763);

	private PlayerGearRules()
	{
	}

	/**
	 * @param npcId a merchant
	 * @param spawned whether it has a spawn
	 * @return whether it stands in the world as a town shop anyone can use (castle, fortress and clan hall NPCs are not one)
	 */
	public static boolean merchantInWorld(int npcId, boolean spawned)
	{
		if (SCRIPTED_MERCHANTS.contains(npcId))
		{
			return true;
		}
		return spawned && ((npcId < 35000) || (npcId >= 37000));
	}

	/**
	 * Weapons that are not player gear: the NPC weapons without the for_npc flag (the monster icon, a guard's spear) and
	 * weapons no player can get in Interlude (FPC-357).
	 * @param id the item
	 * @param weapon whether it is a weapon
	 * @param icon its icon, or null
	 * @return whether it is one
	 */
	public static boolean notPlayerWeapon(int id, boolean weapon, String icon)
	{
		return weapon && (NOT_PLAYER_WEAPONS.contains(id) || MONSTER_WEAPON_ICON.equalsIgnoreCase(icon));
	}

	/**
	 * Whether an item renders safely and is gear: a weapon or armor with a normal body part and a real name, not an NPC's, not
	 * a quest tool, no raid jewel (it carries an item skill the best-in-grade pick would hand to everybody), no costume.
	 * Conditions (race, pledge class, hero) are not read here: the data has no partial race lock and no class lock on any gear,
	 * and a gate nobody meets is caught per phantom at equip time by {@code ItemTemplate.checkCondition}.
	 * @param f the item
	 * @return whether it may be worn
	 */
	public static boolean renderSafe(Facts f)
	{
		if ((f == null) || f.forNpc() || f.questItem() || !hasRealName(f.name()) || NO_MODEL.contains(f.id()))
		{
			return false;
		}
		if (f.weapon())
		{
			return !NOT_WEAPON_TYPES.contains(f.type()) && WEAPON_PARTS.contains(f.bodyPart()) && !notPlayerWeapon(f.id(), true, f.icon());
		}
		if (!f.armor() || "SIGIL".equals(f.type()) || !ARMOR_PARTS.contains(f.bodyPart()))
		{
			return false;
		}
		return !(JEWEL_PARTS.contains(f.bodyPart()) && f.hasSkills());
	}

	/**
	 * Unused template slots in the item data carry a placeholder name with no letter in it ("0" for item 749, "_" for 163 and
	 * 170). The client shows them as a nameless item, so nobody may wear one (FPC-202).
	 */
	private static boolean hasRealName(String name)
	{
		if (name == null)
		{
			return false;
		}
		for (int i = 0; i < name.length(); i++)
		{
			if (Character.isLetter(name.charAt(i)))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Every item a player can get.
	 * @param buyLists the buylists (a list counts when a merchant of it stands in the world)
	 * @param multisells the multisell lists (as the buylists; a list open to no named merchant, such as the Community Board's, does not count)
	 * @param spawned whether an npc has a spawn
	 * @param dropped what monsters drop on death or when spoiled (bosses included)
	 * @param recipes each recipe as {scroll item id, product item id}
	 * @param quest what the quests hand out
	 * @param starter what a new character starts with
	 * @return their item ids
	 */
	// shortcut: a monster that spawns nowhere in the data still counts as a source (only epic bosses are in that case), and a recipe scroll counts as obtainable when it is on any source above, whatever its chance; upgrade by weighing the chance if bots craft from scrolls that almost never drop.
	public static Set<Integer> obtainable(Collection<Shelf> buyLists, Collection<Shelf> multisells, IntPredicate spawned, Collection<Integer> dropped, List<int[]> recipes, Collection<Integer> quest, Collection<Integer> starter)
	{
		final Set<Integer> items = new HashSet<>(dropped);
		for (Collection<Shelf> shelves : List.of(buyLists, multisells))
		{
			for (Shelf shelf : shelves)
			{
				for (int npc : shelf.npcs())
				{
					if (merchantInWorld(npc, spawned.test(npc)))
					{
						items.addAll(shelf.items());
						break;
					}
				}
			}
		}
		items.addAll(quest);
		items.addAll(HERO_WEAPONS);
		items.addAll(starter);
		final Set<Integer> crafted = new HashSet<>();
		for (int[] recipe : recipes)
		{
			if (items.contains(recipe[0]))
			{
				crafted.add(recipe[1]);
			}
		}
		items.addAll(crafted);
		return items;
	}

	/**
	 * The whole decision from loaded data: what bots may wear. The one entry the filter and the test both use.
	 * @param items every weapon and armor item
	 * @param buyLists the buylists, GM lists included (a list no world merchant opens gives nothing)
	 * @param multisells the multisell lists
	 * @param spawned whether an npc has a spawn
	 * @param dropped what monsters drop or spoil
	 * @param recipes each recipe as {scroll item id, product item id}
	 * @param starter what a new character starts with
	 * @return the ids of the gear bots may wear
	 */
	public static Set<Integer> allowedFrom(Collection<Facts> items, Collection<Shelf> buyLists, Collection<Shelf> multisells, Collection<Swap> swaps, IntPredicate spawned, Collection<Integer> dropped, List<int[]> recipes, Collection<Integer> starter)
	{
		return allowed(items, obtainableFrom(items, buyLists, multisells, swaps, spawned, dropped, recipes, starter));
	}

	/**
	 * {@link #obtainable} plus what Mammon's lists take back: a piece one of his merchants takes for a piece that is itself allowed
	 * (a sealed piece for the unsealed one, a weapon with a special ability for its base weapon) is one a player holds, so it is allowed too.
	 * shortcut: only Mammon's lists count, not every swap in the data (the town blacksmith lists also take event items, which no source gives);
	 * the special ability weapons no list makes or takes (old ids such as Tallum Blade - Health) stay out. Upgrade by naming them if the owner wants them.
	 * @param items every weapon and armor item
	 * @param swaps the single-piece exchanges of the multisell lists
	 * @return the ids a player can get
	 */
	public static Set<Integer> obtainableFrom(Collection<Facts> items, Collection<Shelf> buyLists, Collection<Shelf> multisells, Collection<Swap> swaps, IntPredicate spawned, Collection<Integer> dropped, List<int[]> recipes, Collection<Integer> starter)
	{
		final Set<Integer> found = obtainable(buyLists, multisells, spawned, dropped, recipes, QUEST_GEAR, starter);
		final Set<Integer> now = allowed(items, found);
		final Set<Integer> gear = new HashSet<>();
		items.forEach(item -> gear.add(item.id()));
		for (Swap swap : swaps)
		{
			if (gear.contains(swap.from()) && now.contains(swap.to()) && swap.npcs().stream().anyMatch(MAMMON::contains))
			{
				found.add(swap.from());
			}
		}
		return found;
	}

	/**
	 * @param items every item
	 * @param obtainable what a player can get ({@link #obtainable})
	 * @return the ids of the gear bots may wear: obtainable and render-safe
	 */
	public static Set<Integer> allowed(Collection<Facts> items, Set<Integer> obtainable)
	{
		final Set<Integer> allowed = new HashSet<>();
		for (Facts item : items)
		{
			if (obtainable.contains(item.id()) && renderSafe(item))
			{
				allowed.add(item.id());
			}
		}
		return allowed;
	}
}
