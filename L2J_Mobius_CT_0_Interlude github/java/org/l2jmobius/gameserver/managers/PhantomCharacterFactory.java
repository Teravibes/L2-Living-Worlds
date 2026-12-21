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

import static org.l2jmobius.gameserver.managers.PhantomManager.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;
import java.util.logging.Level;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.config.custom.AutoPlayConfig;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.data.xml.SkillTreeData;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.managers.PhantomManager.*;
import org.l2jmobius.gameserver.managers.PhantomWeaponSets.GearContext;
import org.l2jmobius.gameserver.managers.PhantomWeaponSets.WeaponKind;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.actor.appearance.PlayerAppearance;
import org.l2jmobius.gameserver.model.actor.enums.creature.Race;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerAppearance;
import org.l2jmobius.gameserver.model.actor.holders.player.AutoUseSettingsHolder;
import org.l2jmobius.gameserver.model.actor.holders.player.ClassType;
import org.l2jmobius.gameserver.model.actor.instance.Pet;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.item.Armor;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.type.ActionType;
import org.l2jmobius.gameserver.model.item.type.ArmorType;
import org.l2jmobius.gameserver.model.item.type.CrystalType;
import org.l2jmobius.gameserver.model.item.type.EtcItemType;
import org.l2jmobius.gameserver.model.item.type.WeaponType;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.holders.SkillLearn;
import org.l2jmobius.gameserver.model.skill.targets.TargetType;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.taskmanagers.AutoUseTaskManager;

/** Making a phantom character: class choice, creation, spawn, gear, shots, reagents and auto skills. Bodies moved unchanged from {@link PhantomManager}; state stays in the manager. */
final class PhantomCharacterFactory
{
	private final PhantomManager _mgr;

	PhantomCharacterFactory(PhantomManager owner)
	{
		_mgr = owner;
	}

	/**
	 * @return a random damage-dealer archetype that actually exists for {@code race} (so "elf dd" never rolls a
	 *         warrior/monk the race can't be), or {@code null} if the race has no damage archetype at all.
	 */
	public static PartyRole randomDpsForRace(Race race)
	{
		final List<PartyRole> valid = new ArrayList<>();
		for (PartyRole dps : PartyRole.DPS_ROLES)
		{
			if (comboExists(race, dps))
			{
				valid.add(dps);
			}
		}
		return valid.isEmpty() ? null : valid.get(Rnd.get(valid.size()));
	}

	/**
	 * Rolls ONE generic damage-dealer recruit with fresh race + archetype variety, so a bulk "N dd" request fills
	 * with a varied mix instead of N identical clones (Trello #11). With an explicit {@code race} the race is kept
	 * and only the archetype varies (a valid DPS for that race); otherwise both are rolled. The class is left at 0
	 * so it is resolved level-aware at spawn, and the role still drives the weapon so archetypes differ even below
	 * level 20 (where every class is still the base fighter/mage).
	 * @param race a requested race to pin, or {@code null} to also vary the race
	 * @return a generic-DD recruit, or {@code null} if a pinned race has no damage archetype at all
	 */
	public static Recruit rollDpsRecruit(Race race)
	{
		if (race != null)
		{
			final PartyRole role = randomDpsForRace(race);
			return (role == null) ? null : new Recruit(role, 0, race);
		}
		final Race rolledRace = DPS_RACES[Rnd.get(DPS_RACES.length)];
		final PartyRole role = randomDpsForRace(rolledRace);
		// Every playable race has at least one damage archetype, but fall back defensively to a Human fighter.
		return (role == null) ? new Recruit(PartyRole.WARRIOR, 0, Race.HUMAN) : new Recruit(role, 0, rolledRace);
	}

	/**
	 * @return {@code true} if a class is a specific 2nd-or-higher occupation worth requesting by name (e.g.
	 *         Shillien Elder, Gladiator) - base and 1st classes are excluded so generic words ("fighter",
	 *         "knight", "mage") fall through to the level-appropriate role tokens instead.
	 */
	public static boolean isSelectableClass(PlayerClass playerClass)
	{
		int depth = 0;
		PlayerClass parent = playerClass.getParent();
		while (parent != null)
		{
			depth++;
			parent = parent.getParent();
		}
		return depth >= 2;
	}

	static Map<Race, Map<PartyRole, List<PlayerClass>>> buildRaceRoleAnchors()
	{
		final Map<Race, Map<PartyRole, List<PlayerClass>>> map = new EnumMap<>(Race.class);
		for (PlayerClass pc : PlayerClass.values())
		{
			// A 2nd class is the shallowest point where every archetype is distinct. Player-only classes are never bot anchors.
			if ((classDepth(pc) != 2) || pc.isPlayerOnly())
			{
				continue;
			}
			map.computeIfAbsent(pc.getRace(), r -> new EnumMap<>(PartyRole.class)).computeIfAbsent(roleForClass(pc), r -> new ArrayList<>()).add(pc);
		}
		return map;
	}

	/** @return the occupation tier a level implies: 0 base (&lt;20), 1 first (20-39), 2 second (40-75), 3 third (76+). */
	private static int tierForLevel(int level)
	{
		return (level < 20) ? 0 : (level < 40) ? 1 : (level < 76) ? 2 : 3;
	}

	/** @return how many class transfers deep a class is (base = 0, 1st = 1, 2nd = 2, 3rd = 3). */
	private static int classDepth(PlayerClass pc)
	{
		int depth = 0;
		for (PlayerClass parent = pc.getParent(); parent != null; parent = parent.getParent())
		{
			depth++;
		}
		return depth;
	}

	/**
	 * Walks a class along its own lineage to the occupation appropriate for a level: demotes toward the base class
	 * when the anchor is over-ranked for the level, promotes toward the next occupation when it is under-ranked. When
	 * a promotion step forks (e.g. Cleric -&gt; Bishop/Prophet), the child matching {@code roleBias} is preferred so
	 * the archetype is kept; ties and unbiased forks pick at random for party variety.
	 * @return the class at the level's tier along {@code anchor}'s lineage, or {@code anchor} itself if it can't move
	 */
	public static PlayerClass resolveClassForLevel(PlayerClass anchor, int level, PartyRole roleBias)
	{
		if (anchor == null)
		{
			return null;
		}
		final int target = tierForLevel(level);
		PlayerClass current = anchor;
		while (classDepth(current) > target)
		{
			final PlayerClass parent = current.getParent();
			if (parent == null)
			{
				break;
			}
			current = parent;
		}
		while (classDepth(current) < target)
		{
			final PlayerClass next = pickNextClass(current, roleBias);
			if (next == null)
			{
				break; // lineage ends before the target tier (shouldn't happen for our anchors)
			}
			current = next;
		}
		return current;
	}

	/** Picks the next occupation when promoting: a child whose archetype matches {@code roleBias} if any, else random. */
	private static PlayerClass pickNextClass(PlayerClass pc, PartyRole roleBias)
	{
		final Set<PlayerClass> nextClasses = pc.getNextClasses();
		if ((nextClasses == null) || nextClasses.isEmpty())
		{
			return null;
		}
		final List<PlayerClass> options = new ArrayList<>(nextClasses);
		options.removeIf(PlayerClass::isPlayerOnly); // bots never take a player-only (custom) class
		if (options.isEmpty())
		{
			return null;
		}
		if (roleBias != null)
		{
			final List<PlayerClass> matching = new ArrayList<>();
			for (PlayerClass option : options)
			{
				if (roleForClass(option) == roleBias)
				{
					matching.add(option);
				}
			}
			if (!matching.isEmpty())
			{
				return matching.get(Rnd.get(matching.size()));
			}
		}
		return options.get(Rnd.get(options.size()));
	}

	/** @return a random 2nd-class representative of {@code role} for {@code race}, or {@code null} if the race has no such archetype. */
	private static PlayerClass anchorFor(Race race, PartyRole role)
	{
		final Map<PartyRole, List<PlayerClass>> byRole = RACE_ROLE_ANCHORS.get(race);
		if (byRole == null)
		{
			return null;
		}
		final List<PlayerClass> pool = byRole.get(role);
		return ((pool == null) || pool.isEmpty()) ? null : pool.get(Rnd.get(pool.size()));
	}

	/**
	 * @return {@code true} if {@code race} actually has a class of archetype {@code role} in the Interlude class tree
	 *         (e.g. false for an Orc archer, an Elf buffer, a Dwarf mage) - used to reject impossible recruit combos.
	 */
	public static boolean comboExists(Race race, PartyRole role)
	{
		final Map<PartyRole, List<PlayerClass>> byRole = RACE_ROLE_ANCHORS.get(race);
		return (byRole != null) && (byRole.get(role) != null) && !byRole.get(role).isEmpty();
	}

	/** The race a generic role defaults to when none is requested: the archetype's home race (Human where it has one). */
	private static Race defaultRaceFor(PartyRole role)
	{
		switch (role)
		{
			case SINGER:
			{
				return Race.ELF;
			}
			case DANCER:
			{
				return Race.DARK_ELF;
			}
			case MONK:
			{
				return Race.ORC;
			}
			default:
			{
				return Race.HUMAN;
			}
		}
	}

	/**
	 * @return {@code true} if a class is worth requesting by its exact name: any 2nd-or-higher occupation (as before),
	 *         plus the distinctive multi-word 1st classes (Palus Knight, Elven Knight, Orc Raider, ...) so a request
	 *         like "palus knight lvl 22" lands the right race+archetype. Generic single-word 1st/base names (fighter,
	 *         knight, warrior, cleric, ...) are deliberately excluded so they stay race-flexible role tokens.
	 */
	public static boolean isRequestableByName(PlayerClass pc)
	{
		if (pc.isPlayerOnly())
		{
			return false; // a player-only custom class is never recruited as a bot
		}
		final int depth = classDepth(pc);
		if ((depth >= 2) || ((depth == 1) && (pc.name().indexOf('_') >= 0)))
		{
			return true;
		}
		// Distinctive single-word 1st classes. Most single-word 1st class names ("warrior", "knight", "rogue",
		// "assassin", "wizard") are role tokens that PartyRole.fromToken already owns, so they stay race-flexible
		// roles - but nothing calls itself a scavenger or an artisan, and without these the dwarf 1st classes were
		// reachable only by naming their 2nd class and letting the level demote it ("bounty hunter lvl 25").
		return (pc == PlayerClass.SCAVENGER) || (pc == PlayerClass.ARTISAN);
	}

	/**
	 * Resolves the concrete class id a recruited phantom spawns as, honouring an explicitly named class, the requested
	 * race, the role, and always the level (see the block comment above).
	 * @return a spawnable class id, or -1 when nothing fits (the caller degrades to a plain fighter/mage)
	 */
	public static int resolveRecruitClassId(PartyRole role, Race requestedRace, int level, int overrideClassId)
	{
		if (overrideClassId > 0)
		{
			final PlayerClass named = PlayerClass.getPlayerClass(overrideClassId);
			if (named != null)
			{
				final PlayerClass resolved = resolveClassForLevel(named, level, roleForClass(named));
				return (resolved == null) ? -1 : resolved.getId();
			}
		}
		final Race race = (requestedRace != null) ? requestedRace : defaultRaceFor(role);
		PlayerClass anchor = anchorFor(race, role);
		if (anchor == null) // requested race lacks this archetype: fall back to the archetype's home race
		{
			anchor = anchorFor(defaultRaceFor(role), role);
		}
		if (anchor == null)
		{
			return -1;
		}
		final PlayerClass resolved = resolveClassForLevel(anchor, level, role);
		return (resolved == null) ? -1 : resolved.getId();
	}

	/** @return {@code true} if the class id belongs to the DD-mage pool (so the caster gear/combat tick applies). */
	private static boolean isMageClass(int classId)
	{
		for (int mageClass : MAGE_CLASS_POOL)
		{
			if (mageClass == classId)
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Creates a brand-new clientless fighter phantom, levels/skills/gears it, spawns it, and hands it to
	 * the native auto-hunt so it seeks and fights monsters on its own.
	 * @param location where to spawn (also its home)
	 * @param level the level to bring the phantom to
	 * @param population the owning group (null for ad-hoc admin spawns)
	 * @return the spawned phantom, or {@code null} on failure
	 */
	Player createAndSpawn(Location location, int level, Population population)
	{
		return createAndSpawn(location, level, population, 0);
	}

	/**
	 * @param forcedClassId when greater than 0 (and this is not a buddy/regular spawn), pins the phantom to this
	 *            exact class instead of rolling one - used by the admin spawn command for targeted class testing.
	 */
	Player createAndSpawn(Location location, int level, Population population, int forcedClassId)
	{
		if (_mgr._phantoms.size() >= FakePlayersConfig.PHANTOM_MAX_COUNT)
		{
			return null; // safety ceiling reached
		}
		// Snap the spawn point to the geodata ground. The population deploy path already snaps via
		// rollLocation, but the ad-hoc/admin path keeps the caller's raw Z (e.g. the admin's feet Z) at an
		// offset (x,y) whose real ground sits higher/lower, so the phantom ends up embedded in or floating
		// over the terrain and its pathfinding raycasts from a bad Z. Snapping here makes every path safe;
		// it is idempotent for the already-snapped deploy locations.
		final int groundZ = GeoEngine.getInstance().getHeight(location.getX(), location.getY(), location.getZ());
		final Location spawnLocation = new Location(location.getX(), location.getY(), groundZ);
		final BuddyRole role = (population != null) ? population.role : BuddyRole.NONE;
		Player fresh = null; // a character row this call created, so a failure below can take it back out
		try
		{
			// Maybe use one of this population's fixed "regular" identities so the zone has recurring, recognizable
			// faces (stable name -> stable brain voice) instead of an all-random crowd. Null = spawn randomly.
			final Regular regular = _mgr.pickRegular(population);

			// Buddies are a fixed support class (Elder/Prophet/Warcryer) and always cast, so they take the mage
			// gear loadout. Ordinary phantoms roll a random race/body type: mostly melee fighters, a share DD
			// mages. A regular may pin its own class; otherwise roll. Either way fall back to Human Fighter if a
			// template is missing.
			final boolean mage;
			final int classId;
			if (role.isBuddy())
			{
				mage = true;
				classId = role.classId;
			}
			else if ((regular != null) && (regular.classId > 0))
			{
				classId = regular.classId;
				mage = isMageClass(classId);
			}
			else if (forcedClassId > 0)
			{
				// Admin-pinned class for targeted testing (e.g. spawn a Sword Singer). transferClass is idempotent
				// per tier, so a phantom created already at its target class stays that class at a matching level.
				classId = forcedClassId;
				mage = isMageClass(classId);
			}
			else
			{
				mage = Rnd.get(100) < MAGE_CHANCE;
				final int[] pool = mage ? MAGE_CLASS_POOL : FIGHTER_CLASS_POOL;
				classId = pool[Rnd.get(pool.length)];
			}
			PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
			PlayerTemplate template = (playerClass == null) ? null : PlayerTemplateData.getInstance().getTemplate(playerClass);
			if (template == null)
			{
				playerClass = PlayerClass.FIGHTER;
				template = PlayerTemplateData.getInstance().getTemplate(playerClass);
			}
			if (template == null)
			{
				LOGGER.warning(_mgr.getClass().getSimpleName() + ": No FIGHTER template available.");
				return null;
			}

			// A regular pins its own name/appearance; otherwise roll. Orc (Warcryer) and dwarf bodies skew male,
			// like the NPC appearance factory.
			final boolean female = (regular != null) ? regular.female //
				: (((classId == 44) || (classId == 53) || (role == BuddyRole.WARCRYER)) ? (Rnd.get(100) < 30) : Rnd.nextBoolean());
			final PlayerAppearance appearance = (regular != null) //
				? new PlayerAppearance(regular.face, regular.hairColor, regular.hairStyle, female) //
				: new PlayerAppearance((byte) Rnd.get(0, 2), (byte) Rnd.get(0, 3), (byte) Rnd.get(0, 2), female);

			// A regular gets a PERSISTENT row under ACCOUNT_NAME_REGULAR so its charId is stable across reboots
			// (the future friend tier references it by id). First spawn creates that row; every spawn after
			// loads the same row back instead of creating a new character - keeping its charId and its persisted
			// level/class/skills (only the consumable loadout is refreshed below, see the gearing block). Random
			// phantoms (regular == null) are unchanged: ephemeral, ACCOUNT_NAME.
			final int existingId = (regular != null) ? _mgr.findRegularCharId(regular.name) : 0;
			final boolean loadedRegular = (regular != null) && (existingId > 0);
			final Player phantom;
			if (loadedRegular)
			{
				phantom = Player.load(existingId);
				if (phantom == null)
				{
					LOGGER.warning(_mgr.getClass().getSimpleName() + ": Player.load(" + existingId + ") returned null for persisted regular '" + regular.name + "'.");
					return null;
				}
			}
			else
			{
				phantom = Player.create(template, (regular != null) ? ACCOUNT_NAME_REGULAR : ACCOUNT_NAME, (regular != null) ? regular.name : _mgr.nextName(), appearance, true);
				if (phantom == null)
				{
					LOGGER.warning(_mgr.getClass().getSimpleName() + ": Player.create returned null (duplicate name / db error?).");
					return null;
				}
				if (regular == null)
				{
					fresh = phantom;
				}
			}

			// A loaded regular's class/appearance came back from its DB row, so the pre-load roll above is moot -
			// derive the caster flag from the ACTUAL restored class (the auto-hunt combat tick and gear pick both
			// key off it, and a mismatched flag would gear/fight it as the wrong archetype). isMage() rather than
			// the DD-pool check, so a support-class char (possible via promotion or an authored classId) re-gears
			// as a robe caster, not a melee fighter.
			final boolean effectiveMage = loadedRegular ? phantom.getPlayerClass().isMage() : mage;
			return finishSpawn(phantom, spawnLocation, level, effectiveMage, role, population, loadedRegular, 0);
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to spawn phantom: " + e.getMessage());
			_mgr.discardHalfMade(fresh);
			return null;
		}
	}

	/**
	 * Joins a field/town hunter to its population's bot clan, if one is configured. {@code botClan} names a bot clan
	 * key (or "random" for any), and {@code botClanChance} is the per-phantom probability it wears that clan, so a
	 * population can be entirely clanned, partly clanned, or clan-free. No-op when the population sets no bot clan.
	 */
	private void attachBotClan(Player phantom, Population population)
	{
		if ((population == null) || population.botClan.isEmpty() || (Rnd.get(100) >= population.botClanChance))
		{
			return;
		}
		final Clan clan = population.botClan.equalsIgnoreCase("random") //
			? BotClanManager.getInstance().getRandomClan() //
			: BotClanManager.getInstance().getClanByKey(population.botClan);
		if (clan == null)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Population '" + population.name + "' references unknown bot clan '" + population.botClan + "'.");
			return;
		}
		BotClanManager.getInstance().attach(phantom, clan);
	}

	/**
	 * Finishes materializing an already created-or-loaded phantom {@link Player}: gears it, drops it into the
	 * world at {@code spawnLocation}, registers it, and hands it to the buddy manager or the auto-hunt. Shared
	 * by the population/admin path ({@link #createAndSpawn}) and the friend login-spawn path
	 * ({@link PhantomManager#spawnFriendRegular}).
	 * @param loadedRegular {@code true} if {@code phantom} came from {@link Player#load} (skip re-leveling, just
	 *            refresh the consumable loadout on a clean inventory)
	 * @param friendOwnerId objectId of the real player this phantom was spawned to accompany (0 = none), used to
	 *            despawn it again when that owner logs out
	 * @return the phantom, now live
	 */
	Player finishSpawn(Player phantom, Location spawnLocation, int level, boolean mage, BuddyRole role, Population population, boolean loadedRegular, int friendOwnerId)
	{
		return finishSpawn(phantom, spawnLocation, level, mage, role, population, loadedRegular, friendOwnerId, null);
	}

	/**
	 * Full form of {@link #finishSpawn(Player, Location, int, boolean, BuddyRole, Population, boolean, int)} with an
	 * optional Living Population loadout. When {@code living} is non-null the phantom is outfitted from the cold row
	 * (gated gear, owned consumables) instead of the fabricated field-phantom kit; every other caller passes null and is
	 * unchanged.
	 * @param living the row-driven loadout, or null for the normal fabricated kit
	 * @return the phantom, now live
	 */
	Player finishSpawn(Player phantom, Location spawnLocation, int level, boolean mage, BuddyRole role, Population population, boolean loadedRegular, int friendOwnerId, LivingLoadout living)
	{
		// Ignore the weight penalty. Phantoms carry a large stack of healing potions (+ soulshots), which
		// easily exceeds a non-Dwarf's max load - at >=100% load the engine applies Weight Penalty (skill
		// 4270) level 4, whose runSpd multiplier is 0, so the phantom is fully immobilized. Dwarves have a
		// far higher carry capacity, which is why only they moved before this. Diet mode zeroes the penalty
		// regardless of load (set before items are added so the inventory weight never pins them).
		phantom.setDietMode(true);
		// A character loaded from its saved row (a Living Population bot or a regular) comes back without the bot flag,
		// which only Player.create sets, and would then carry a real player's weight limit (FPC-359).
		phantom.setBuddyBot(true);

		// Level, skill and gear the phantom BEFORE it enters the world, so the very first CharInfo nearby
		// players receive already shows its full set. (A post-spawn equip update can be throttled or coalesced
		// by broadcastCharInfo, leaving gear invisible even though it was equipped.) A loaded regular already
		// has its level/class/skills persisted, so the exp/class/skill steps below are guarded no-ops for it -
		// but its consumables were spent hunting and its auto-use/soulshot registrations are runtime-only, so
		// it still needs re-gearing. Wipe its stale inventory first so the restock doesn't stack duplicates.
		phantom.setOnlineStatus(true, false);
		if (loadedRegular)
		{
			// A cursed weapon it holds stays (the server's cursed_weapons row points at that item, CursedWeaponsManager.equipHeld), and so does its pet's
			// collar or flute (the server's pets row is keyed by that item's object id, Pet.restore).
			for (Item item : new ArrayList<>(phantom.getInventory().getItems()))
			{
				if (!CursedWeaponsManager.getInstance().isCursed(item.getId()) && !ColdLife.PET_KEPT.contains(item.getId()))
				{
					phantom.getInventory().destroyItem(ItemProcessType.DESTROY, item, phantom, null);
				}
			}
		}
		if (living != null)
		{
			// Persistent Living Population bot: render only what the row owns (gated gear, owned consumables, newbie
			// starter at tier 0), not the fabricated level-appropriate field-phantom kit.
			_mgr.outfitLivingBot(phantom, level, mage, living);
		}
		else if (role.isBuddy())
		{
			outfitBuddy(phantom, level, role);
		}
		else if (friendOwnerId != 0)
		{
			// A friend parties with its owner and pulls real weight in content: full best-in-grade kit
			// (the recruited-member loadout), not the deliberately cheap ambient look.
			outfitFriend(phantom, level, mage, GearContext.PARTY);
		}
		else
		{
			outfit(phantom, level, mage);
		}
		phantom.refreshOverloaded();
		// Bot clan (field/town hunters only): join before entering the world so the very first CharInfo already carries
		// the clan crest and name. Buddies, friend-summons, and Living Population bots keep their own identity.
		if (!role.isBuddy() && (friendOwnerId == 0) && (living == null))
		{
			attachBotClan(phantom, population);
		}
		enterWorld(phantom, spawnLocation);

		final PhantomData data = new PhantomData(phantom, spawnLocation, population, mage, role);
		data.friendOwnerId = friendOwnerId;
		_mgr._phantoms.put(phantom.getObjectId(), data);
		_mgr.attachPvpDamageListener(phantom, data);
		if (role.isBuddy())
		{
			// Buddies don't hunt - they stand where placed (and do nothing, not even self-buff) until a real
			// player whispers/parties them. PhantomBuddyManager owns everything from there.
			PhantomBuddyManager.getInstance().onBuddySpawned(data.player, role.name());
		}
		else if ((living != null) && living.idle())
		{
			// A Living Population bot materialized mid-trip or in town: the module drives it from its first tick, so it
			// must not fan out in a random direction or start hunting first.
			data.livingIdle = true;
		}
		else
		{
			// Fan out first; the auto-hunt starts when dispersal ends (see supervise), so a freshly spawned
			// group spreads over its area instead of all converging on the nearest mobs at once.
			_mgr.beginDisperse(phantom, data);
		}
		_mgr.startSupervising();
		final String kind = (living != null) ? "living-population bot" //
			: role.isBuddy() ? (role + " buddy") //
				: (friendOwnerId != 0) ? "friend-regular" //
					: ACCOUNT_NAME_REGULAR.equals(phantom.getAccountName()) ? "regular" : "phantom";
		LOGGER.info(_mgr.getClass().getSimpleName() + ": Spawned " + kind + " '" + phantom.getName() + "' (objId=" + phantom.getObjectId() + ", level " + level + ").");
		return phantom;
	}

	/**
	 * Spawns a single ad-hoc phantom (admin testing path). Population-driven deployment uses
	 * {@link PhantomManager#deployOne(Population)} instead.
	 * @param location where to spawn
	 * @param level the level to bring it to
	 * @return the spawned phantom, or {@code null} on failure
	 */
	public Player spawnPhantom(Location location, int level)
	{
		return spawnPhantom(location, level, 0);
	}

	/**
	 * Spawns a single ad-hoc phantom, optionally pinned to a specific class instead of the random roll - for
	 * targeted testing (for example a Sword Singer hunter). {@code classId} 0 keeps the normal random pick.
	 * @param location where to spawn
	 * @param level the level to bring it to
	 * @param classId the exact {@link PlayerClass} id to spawn, or 0 to roll a random class
	 * @return the spawned phantom, or {@code null} on failure
	 */
	public Player spawnPhantom(Location location, int level, int classId)
	{
		if (!AutoPlayConfig.ENABLE_AUTO_PLAY)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": EnableAutoPlay is false in config/Custom/AutoPlay.ini - phantoms will spawn but not hunt.");
		}
		return createAndSpawn(location, level, null, classId);
	}

	/**
	 * Drops an already-leveled, already-geared clientless player into the world exactly the way
	 * offline-play characters are restored - no GameClient is ever attached. {@code setOfflinePlay(true)}
	 * is required so the AutoPlay loop does not treat the missing client as a plain offline-shop and stop
	 * the task.
	 */
	void enterWorld(Player phantom, Location location)
	{
		// Ensure the phantom holds a Dimensional Fragment so it meets the rift entry requirement. Guarded so a
		// re-equip/respawn never stacks duplicates.
		if (phantom.getInventory().getItemByItemId(DIMENSION_FRAGMENT_ID) == null)
		{
			phantom.getInventory().addItem(ItemProcessType.REWARD, DIMENSION_FRAGMENT_ID, 1, phantom, null);
		}

		phantom.setCurrentHp(phantom.getMaxHp());
		phantom.setCurrentMp(phantom.getMaxMp());
		phantom.setCurrentCp(phantom.getMaxCp());
		phantom.spawnMe(location.getX(), location.getY(), location.getZ());
		phantom.setOfflinePlay(true);
		phantom.setOnlineStatus(true, true);
		phantom.setRunning();
		phantom.broadcastUserInfo();
	}

	/**
	 * Brings a phantom to the requested level (granting the exact experience for it), advances it to the
	 * class its level warrants, learns that class's full skill tree up to its level, gears it, tops up its
	 * bars, and registers its skills with the auto-use system.
	 * @param phantom the phantom to outfit
	 * @param level the target level
	 */
	void outfit(Player phantom, int level, boolean mage)
	{
		if (level > 1)
		{
			final long currentExp = phantom.getExp();
			final long targetExp = ExperienceData.getInstance().getExpForLevel(level);
			if (targetExp > currentExp)
			{
				phantom.addExpAndSp(targetExp - currentExp, 0);
			}
		}
		// Advance through the class transfers a real character of this level would have done (fighters down
		// a melee branch, mages down a DD/nuker branch), then learn everything that class can learn by now -
		// so a level-40 phantom is a proper 2nd-class character with a real kit. Learning is looped so
		// chained skills resolve.
		transferClass(phantom, level, mage);
		learnAllSkills(phantom);
		// Class-aware loadout via the same role-driven path recruited members and friends use, so a field hunter
		// carries its real class weapon (dagger for a dagger class, dual swords for a Dancer, bow for an archer,
		// fist for a monk, ...) instead of the old sword-for-every-fighter ambient pick. This matters now that field
		// hunters run their class playstyles: several class skills hard-require a specific weapon (dances need
		// equipped dual swords, dagger skills need a dagger), so the wrong weapon silently blocked those casts.
		buildGear();
		gearParty(phantom, level, mage, roleForClass(phantom.getPlayerClass()), GearContext.SOLO);
		phantom.setCurrentHpMp(phantom.getMaxHp(), phantom.getMaxMp());
		phantom.setCurrentCp(phantom.getMaxCp());
		registerAutoSkills(phantom);
	}

	/**
	 * Outfits a befriended/crafted friend-regular: same leveling/class/skill pipeline as {@link #outfit}, but
	 * geared through {@link #gearParty} - best-in-grade role weapon, full armor set (no random gaps), all five
	 * jewelry slots, a shield for a tank class, an enchant chance - and it arrives fully buffed. A friend is
	 * meant to party with its owner and do real content, not blend in as a cheaply-dressed ambient extra.
	 */
	void outfitFriend(Player phantom, int level, boolean mage, GearContext context)
	{
		if (level > 1)
		{
			final long currentExp = phantom.getExp();
			final long targetExp = ExperienceData.getInstance().getExpForLevel(level);
			if (targetExp > currentExp)
			{
				phantom.addExpAndSp(targetExp - currentExp, 0);
			}
		}
		transferClass(phantom, level, mage);
		learnAllSkills(phantom);
		buildGear();
		gearParty(phantom, level, mage, roleForClass(phantom.getPlayerClass()), context);
		PhantomBuffs.applyFullBuffs(phantom, roleForClass(phantom.getPlayerClass()) == PartyRole.TANK);
		phantom.setCurrentHpMp(phantom.getMaxHp(), phantom.getMaxMp());
		phantom.setCurrentCp(phantom.getMaxCp());
		registerAutoSkills(phantom);
	}

	/**
	 * Outfits a support buddy: brings it to {@code level}, sets it directly to its fixed support class (no
	 * random transfer), learns that class's full skill tree, gives it the mage gear loadout (magic weapon +
	 * robe + spiritshots, so its casts hit faster), tops up its bars and drops any heal its class does not learn. Unlike
	 * {@link #outfit}, it does NOT register auto-hunt skills - a buddy never hunts; the PhantomBuddyManager
	 * casts its buffs/heals by hand on the player it is partied with.
	 * @param phantom the buddy
	 * @param level the target level (should be 40+ so a 2nd-class buff kit is available)
	 * @param role which support class to become
	 */
	void outfitBuddy(Player phantom, int level, BuddyRole role)
	{
		if (level > 1)
		{
			final long currentExp = phantom.getExp();
			final long targetExp = ExperienceData.getInstance().getExpForLevel(level);
			if (targetExp > currentExp)
			{
				phantom.addExpAndSp(targetExp - currentExp, 0);
			}
		}
		// Become the exact support class straight away (the base Mystic/Cleric template was used to create it).
		if (phantom.getPlayerClass().getId() != role.classId)
		{
			phantom.setPlayerClass(role.classId);
			phantom.setBaseClass(role.classId);
		}
		learnAllSkills(phantom);
		removeUnlearnedHeal(phantom);
		giveBuffReagents(phantom); // Spirit Ore etc. so consumable buffs (Greater Might/Shield, Clarity) actually land
		gear(phantom, level, true); // cast loadout
		phantom.setCurrentHpMp(phantom.getMaxHp(), phantom.getMaxMp());
		phantom.setCurrentCp(phantom.getMaxCp());
		logBuddyGear(phantom, role);
	}

	/**
	 * TEMP DEBUG: logs every piece a buddy has equipped (slot item name / id / bodypart), to diagnose the Orc
	 * Warcryer bare-torso render. Remove once the gearing is sorted.
	 */
	private void logBuddyGear(Player phantom, BuddyRole role)
	{
		final StringBuilder sb = new StringBuilder();
		sb.append("BUDDY GEAR [").append(role).append(' ').append(phantom.getName()).append(", race=").append(phantom.getRace()).append(", class=").append(phantom.getPlayerClass()).append(", lvl ").append(phantom.getLevel()).append("] equipped:");
		boolean any = false;
		for (Item item : phantom.getInventory().getPaperdollItems())
		{
			any = true;
			sb.append(" {").append(item.getTemplate().getName()).append(" id=").append(item.getId()).append(" bodypart=").append(item.getTemplate().getBodyPart()).append("}");
		}
		if (!any)
		{
			sb.append(" (nothing)");
		}
		LOGGER.info(_mgr.getClass().getSimpleName() + ": " + sb);
	}

	/**
	 * Removes a Heal (1011) the support does not learn in its own class tree. Supports heal with their class's own heals
	 * only: the Elder and the Prophet (through Cleric) learn Heal, while the Warcryer line has no heal in Interlude and
	 * keeps its party alive with Chant of Life and Chant of Vampire. Earlier builds granted every support Heal, so this
	 * also takes it back from a support that was given it then (FPC-408).
	 * @param phantom the support
	 */
	private static void removeUnlearnedHeal(Player phantom)
	{
		final Skill heal = phantom.getKnownSkill(HEAL_SKILL_ID);
		if (heal == null)
		{
			return;
		}
		for (SkillLearn learn : SkillTreeData.getInstance().getCompleteClassSkillTree(phantom.getPlayerClass()).values())
		{
			if (learn.getSkillId() == HEAL_SKILL_ID)
			{
				return; // its class learns Heal
			}
		}
		phantom.removeSkill(heal, true, true);
	}

	/**
	 * Stocks a support phantom with the item reagents its buffs consume (Spirit Ore for the prophet's Greater
	 * Might / Greater Shield and the caster's Clarity, etc.), scanned data-driven from the buffs it actually knows
	 * so it adapts to whatever class/level kit it ended up with. Without the reagent the engine rejects the cast and
	 * the buffer loops on the missing buff forever - so this both fixes that loop and keeps the greater buffs usable.
	 * Must run AFTER the skill tree is learned. A big stack so a long session never runs dry; diet mode keeps the
	 * weight off.
	 * @param phantom the support phantom (buddy or recruited buffer/healer)
	 */
	private void giveBuffReagents(Player phantom)
	{
		final Set<Integer> reagents = new HashSet<>();
		for (Skill skill : phantom.getAllSkills())
		{
			if ((skill == null) || skill.isPassive() || (skill.getItemConsumeId() <= 0) || (skill.getItemConsumeCount() <= 0))
			{
				continue;
			}
			// Beneficial buffs AND reagent-consuming heals (a healer's Major Heal / Major Group Heal eat Spirit Ore),
			// never offensive/summon/debuff skills. A pure Bishop/Cardinal healer knows no reagent-consuming BUFF, so
			// without the heal case it carried zero Spirit Ore and could never cast its top heals - they'd be skipped
			// every tick by the reagent guard. effectPoint >= 0 && !isDebuff() keeps offensive skills out.
			if ((skill.getEffectPoint() >= 0) && !skill.isDebuff() && (skill.isContinuous() || skill.hasEffectType(EffectType.HEAL)))
			{
				reagents.add(skill.getItemConsumeId());
			}
		}
		for (int reagentId : reagents)
		{
			phantom.getInventory().addItem(ItemProcessType.REWARD, reagentId, BUFF_REAGENT_COUNT, phantom, null);
		}
		if (!reagents.isEmpty())
		{
			LOGGER.info(_mgr.getClass().getSimpleName() + ": Stocked " + phantom.getName() + " with buff reagents " + reagents + " (x" + BUFF_REAGENT_COUNT + " each).");
		}
	}

	/**
	 * Stocks a combat phantom with the reagents its <b>offensive</b> skills consume - most importantly the
	 * Necromancer line's Death Spike, which eats a Cursed Bone (item 2508) per cast. Without the reagent the
	 * engine's {@code canAffordReagent} guard rejects that cast every tick, so a field Necromancer silently
	 * drops its main nuke and only ever casts the reagent-free fallback (Vampiric Claw). Scanned data-driven
	 * from the skills the phantom actually knows, so it adapts to whatever class/level kit it ended up with.
	 * This is the offensive counterpart to {@link #giveBuffReagents}: it stocks only attack/debuff skills, so
	 * the two never double-count. Must run AFTER the skill tree is learned.
	 * @param phantom the combat phantom (field hunter or recruited party fighter/caster)
	 */
	void giveCombatReagents(Player phantom)
	{
		final Set<Integer> reagents = new HashSet<>();
		for (Skill skill : phantom.getAllSkills())
		{
			if ((skill == null) || skill.isPassive() || (skill.getItemConsumeId() <= 0) || (skill.getItemConsumeCount() <= 0))
			{
				continue;
			}
			// Offensive only (a damaging nuke has a negative effectPoint; a debuff is flagged as such). The
			// beneficial buffs and heals are stocked by giveBuffReagents, so this inverse split covers every
			// reagent-consuming skill exactly once.
			if ((skill.getEffectPoint() < 0) || skill.isDebuff())
			{
				reagents.add(skill.getItemConsumeId());
			}
		}
		for (int reagentId : reagents)
		{
			phantom.getInventory().addItem(ItemProcessType.REWARD, reagentId, BUFF_REAGENT_COUNT, phantom, null);
		}
		if (!reagents.isEmpty())
		{
			LOGGER.info(_mgr.getClass().getSimpleName() + ": Stocked " + phantom.getName() + " with combat reagents " + reagents + " (x" + BUFF_REAGENT_COUNT + " each).");
		}
	}

	/**
	 * Advances a phantom from its base class to the occupation its level warrants by walking the class
	 * tree, choosing a random in-archetype branch at each transfer: 1st at 20+, 2nd at 40+, 3rd at 76+.
	 * @param phantom the phantom (created as a base fighter or mage)
	 * @param level its level
	 * @param mage {@code true} to follow the DD/nuker line, {@code false} for the melee line
	 */
	void transferClass(Player phantom, int level, boolean mage)
	{
		final int targetTier = (level < 20) ? 0 : (level < 40) ? 1 : (level < 76) ? 2 : 3;
		if (targetTier == 0)
		{
			return; // base class is correct below level 20
		}
		// Idempotent: a reloaded regular is already transferred to its warranted tier. transferClass walks
		// forward from the CURRENT class, so re-running it on such a char would over-advance it (e.g. bump a
		// tier-2 fighter to a tier-3 class). Only transfer a char still short of its target tier (a fresh one).
		if (phantom.getPlayerClass().level() >= targetTier)
		{
			return;
		}
		PlayerClass current = phantom.getPlayerClass();
		for (int step = 0; step < targetTier; step++)
		{
			final PlayerClass next = randomChild(current, mage);
			if (next == null)
			{
				break; // no further transfer available
			}
			current = next;
		}
		if (current.getId() != phantom.getPlayerClass().getId())
		{
			phantom.setPlayerClass(current.getId());
			phantom.setBaseClass(current.getId());
		}
	}

	/**
	 * A random class transfer from the given class within the wanted archetype: melee fighters, or DD
	 * mages (mystic, summoners included, but not priests). Returns {@code null} if there are none.
	 */
	private static PlayerClass randomChild(PlayerClass parent, boolean mage)
	{
		final List<PlayerClass> options = new ArrayList<>();
		for (PlayerClass child : parent.getNextClasses())
		{
			if (child.isPlayerOnly())
			{
				continue;
			}
			final boolean wanted = mage ? child.isOfType(ClassType.MYSTIC) : !child.isMage();
			if (wanted)
			{
				options.add(child);
			}
		}
		return options.isEmpty() ? null : options.get(Rnd.get(options.size()));
	}

	/** Learns every skill the phantom's class can learn at its level, looped so chained skills resolve. */
	void learnAllSkills(Player phantom)
	{
		int guard = 0;
		while ((phantom.giveAvailableSkills(false, true, true) > 0) && (guard++ < 10))
		{
			// keep learning until nothing new becomes available
		}
	}

	/**
	 * Equips a grade-appropriate set and hands over matching shots (auto-enabled): fighters get a sword +
	 * light/heavy armor + soulshots; mages get a magic weapon + robe + spiritshots. The weapon is what
	 * makes their attack skills / nukes usable; the armor keeps them alive long enough to hunt.
	 * @param phantom the phantom to gear
	 * @param level its level (decides the grade tier)
	 * @param mage {@code true} for a caster loadout
	 */
	void gear(Player phantom, int level, boolean mage)
	{
		buildGear();
		final Map<BodyPart, EnumMap<CrystalType, List<ItemTemplate>>> set = mage ? MAGE_GEAR : FIGHTER_GEAR;
		final CrystalType desired = gradeForLevel(level);

		// Weapon first, so we know the grade actually equipped (shots must match it exactly).
		final ItemTemplate weapon = pickForSlot(set, BodyPart.R_HAND, desired);
		if (weapon == null)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": No " + (mage ? "magic weapon" : "sword") + " found in the datapack - phantom stays unarmed.");
		}
		else
		{
			equip(phantom, weapon);
			final int shotId = mage ? spiritshotIdFor(weapon.getCrystalType()) : soulshotIdFor(weapon.getCrystalType());
			phantom.getInventory().addItem(ItemProcessType.REWARD, shotId, SHOT_COUNT, phantom, null);
			phantom.addAutoSoulShot(shotId); // registers both soulshots and spiritshots for auto-use
		}

		// Healing potions: in-combat HP sustain (sitting can't help mid-fight). Native auto-potion drinks
		// one when HP drops below the threshold; the big stack lasts a long farm session.
		phantom.getInventory().addItem(ItemProcessType.REWARD, HP_POTION_ID, HP_POTION_COUNT, phantom, null);
		phantom.getAutoUseSettings().setAutoPotionItem(HP_POTION_ID);
		phantom.getAutoPlaySettings().setAutoPotionPercent(HP_POTION_PERCENT);

		// Offensive reagents: the Necromancer line's Death Spike eats a Cursed Bone per cast; stock it (and any
		// other reagent-consuming nuke this kit knows) so the main nuke actually fires instead of being skipped.
		giveCombatReagents(phantom);

		// Armor: a full matching set (Karmian / Mithril / Full Plate, ...) for the loadout's family, so a field
		// hunter wears a coherent outfit instead of a random per-slot mix. Fighters roll light or heavy for variety.
		final ArmorType family = mage ? ArmorType.MAGIC : (Rnd.get(100) < 55 ? ArmorType.LIGHT : ArmorType.HEAVY);
		equipArmorSet(phantom, family, desired, 0, false);

		// Jewelry: necklace + two earrings + two rings, for the extra P./M.Def that keeps a field hunter alive.
		equipJewelry(phantom, BodyPart.NECK, desired, 1);
		equipJewelry(phantom, BodyPart.LR_EAR, desired, 2);
		equipJewelry(phantom, BodyPart.LR_FINGER, desired, 2);

		// No broadcast here: gear() runs before the phantom enters the world, so the whole set is in place
		// for the spawn CharInfo (enterWorld broadcasts afterwards).
	}

	/**
	 * Equips a coherent matching armor set (from {@link FakePlayerArmorSets}) for {@code family}/{@code grade},
	 * filling any slot the set does not define from the best in-family (body) or generic (extremity) piece, so no
	 * slot is left bare. A one-piece full-body chest correctly leaves the legs slot empty. With {@code wantShield}
	 * the set's shield (or the best shield in grade) is added.
	 */
	void equipArmorSet(Player phantom, ArmorType family, CrystalType grade, int enchant, boolean wantShield)
	{
		final FakePlayerArmorSets.Outfit outfit = FakePlayerArmorSets.random(family, grade);
		final ItemTemplate chest = (outfit == null) ? null : ItemData.getInstance().getTemplate(outfit.chest);
		// No set for this family/grade, OR the rolled set's chest can't actually be worn by this phantom (an
		// academy-gated set like Clan Oath - pledgeClass condition no phantom meets - would otherwise be added to the
		// bag and left unequipped). Sets are uniform, so the chest is a reliable proxy for the whole set. Fall back to
		// the best per-slot pieces (body family-correct, extremities agnostic), each guarded the same way.
		if (!canEquip(phantom, chest))
		{
			for (BodyPart slot : GEAR_SLOTS)
			{
				if (slot == BodyPart.R_HAND)
				{
					continue;
				}
				final ItemTemplate piece = bestArmor(slot, grade, family, null);
				if (canEquip(phantom, piece))
				{
					equip(phantom, piece, enchant);
				}
			}
			if (wantShield)
			{
				final ItemTemplate shield = bestEquip(grade, item -> (item instanceof Armor) && (((Armor) item).getItemType() == ArmorType.SHIELD));
				if (canEquip(phantom, shield))
				{
					equip(phantom, shield, enchant);
				}
			}
			return;
		}
		equipById(phantom, outfit.chest, enchant);
		if (!outfit.onepiece)
		{
			equipPiece(phantom, (outfit.legs > 0) ? ItemData.getInstance().getTemplate(outfit.legs) : bestArmor(BodyPart.LEGS, grade, family, null), enchant);
		}
		equipPiece(phantom, (outfit.gloves > 0) ? ItemData.getInstance().getTemplate(outfit.gloves) : bestArmor(BodyPart.GLOVES, grade, family, null), enchant);
		equipPiece(phantom, (outfit.feet > 0) ? ItemData.getInstance().getTemplate(outfit.feet) : bestArmor(BodyPart.FEET, grade, family, null), enchant);
		equipPiece(phantom, (outfit.head > 0) ? ItemData.getInstance().getTemplate(outfit.head) : bestArmor(BodyPart.HEAD, grade, family, null), enchant);
		if (wantShield)
		{
			if (outfit.shield > 0)
			{
				equipById(phantom, outfit.shield, enchant);
			}
			else
			{
				equipPiece(phantom, bestEquip(grade, item -> (item instanceof Armor) && (((Armor) item).getItemType() == ArmorType.SHIELD)), enchant);
			}
		}
	}

	/** Resolves an item id to its template and equips it (with enchant); no-op if the id is 0 / unknown. */
	private void equipById(Player phantom, int itemId, int enchant)
	{
		if (itemId > 0)
		{
			equipPiece(phantom, ItemData.getInstance().getTemplate(itemId), enchant);
		}
	}

	/** Equips a resolved template (with enchant); no-op if {@code template} is {@code null}. */
	private void equipPiece(Player phantom, ItemTemplate template, int enchant)
	{
		if (template != null)
		{
			equip(phantom, template, enchant);
		}
	}

	/**
	 * Gears a <b>recruited party member</b> properly for real content, unlike the deliberately cheap and patchy
	 * ambient {@link #gear} loadout. The difference matters for raids: the ambient path picks the cheapest items,
	 * randomly skips helmet/gloves/boots, and equips no jewelry or shield - leaving a "tank" badly under-armored.
	 * Here a party member gets:
	 * <ul>
	 * <li>a <b>strong, varied</b> weapon for its role (sword / bow / dagger / fist / dual / magic weapon) +
	 * matching shots (+ arrows for an archer);</li>
	 * <li>a <b>full</b> armor set - every slot, no random gaps - best in grade (a TANK prefers HEAVY);</li>
	 * <li>all five <b>jewelry</b> slots (necklace + two earrings + two rings) for the P./M.Def the ambient bots lack;</li>
	 * <li>a <b>shield</b> for a TANK/SINGER, or for a caster that rolls a one-handed weapon;</li>
	 * <li>a chance the whole weapon+armor kit is <b>enchanted</b> (a modest uniform level), so some read as geared
	 * players rather than fresh dingbats.</li>
	 * </ul>
	 */
	void gearParty(Player phantom, int level, boolean mage, PartyRole role, GearContext context)
	{
		final Integer encounterEnchant = ENCOUNTER_ENCHANT.get();
		final CrystalType grade = gradeForLevel(level);
		// A chance this member is an enchanted player; if so, a modest uniform enchant on weapon + armor (jewelry is
		// not enchantable in Interlude, so it stays +0). Chance and +min..+max range are configurable
		// (FakePlayerRecruitEnchant* in FakePlayers.ini); values are clamped so bad config can't throw.
		final int enchantMin = Math.max(0, FakePlayersConfig.FAKE_PLAYER_RECRUIT_ENCHANT_MIN);
		final int enchantMax = Math.max(enchantMin, FakePlayersConfig.FAKE_PLAYER_RECRUIT_ENCHANT_MAX);
		// An encounter actor carries exactly the enchant the module asked for.
		final int enchant = (encounterEnchant != null) ? encounterEnchant : ((Rnd.get(100) < FakePlayersConfig.FAKE_PLAYER_RECRUIT_ENCHANT_CHANCE) ? Rnd.get(enchantMin, enchantMax + 1) : 0);

		// Weapon (randomly chosen among the strongest role-compatible options) + matching shots (+ arrows for a bow).
		final ItemTemplate weapon = partyWeapon(phantom.getPlayerClass(), role, mage, grade, context);
		if (weapon != null)
		{
			equip(phantom, weapon, enchant);
			// A party member of a multi-weapon line also carries its spare (PhantomWeaponSets), switched on the
			// leader's order. Same grade, so the same shots fit; diet mode keeps the extra weight harmless.
			final WeaponKind spareKind = mage ? null : PhantomWeaponSets.spareKind(phantom.getPlayerClass(), context);
			final ItemTemplate spare = (spareKind == null) ? null : randomInGrade(grade, spareKind::matches); // none in grade: no spare (FPC-202)
			if ((spare != null) && (spare.getId() != weapon.getId()))
			{
				final Item spareItem = phantom.getInventory().addItem(ItemProcessType.REWARD, spare.getId(), 1, phantom, null);
				if ((spareItem != null) && (enchant > 0))
				{
					spareItem.setEnchantLevel(enchant);
				}
			}
			armShots(phantom, weapon.getCrystalType(), mage, null);
			if ((weapon instanceof Weapon) && (((Weapon) weapon).getItemType() == WeaponType.BOW))
			{
				final ItemTemplate arrow = findArrow(weapon.getCrystalType());
				if (arrow != null)
				{
					phantom.getInventory().addItem(ItemProcessType.REWARD, arrow.getId(), ARROW_COUNT, phantom, null);
				}
			}
		}

		// In-combat HP sustain (same as ambient): auto-potion drinks one below the threshold.
		phantom.getInventory().addItem(ItemProcessType.REWARD, HP_POTION_ID, HP_POTION_COUNT, phantom, null);
		phantom.getAutoUseSettings().setAutoPotionItem(HP_POTION_ID);
		phantom.getAutoPlaySettings().setAutoPotionPercent(HP_POTION_PERCENT);

		// Fallback rez: a few Scrolls of Resurrection the party brain uses only when the group has no living skill-rezzer.
		phantom.getInventory().addItem(ItemProcessType.REWARD, REZ_SCROLL_ID, REZ_SCROLL_COUNT, phantom, null);

		// Offensive reagents: a recruited Necromancer's Death Spike eats a Cursed Bone per cast - stock it so a
		// party caster uses its main nuke rather than dropping to the reagent-free fallback.
		giveCombatReagents(phantom);

		// Full matching armor set in the class's practical armor family (Heavy for tanks/warriors/singer/dancer,
		// Light for archer/dagger/monk, robe for casters) - a coherent set (Karmian / Full Plate, ...) rather than a
		// random per-slot mix. A shield is paired only with a one-handed weapon and a class-appropriate loadout:
		// tanks/singers, casters, and Dwarven blunt users. Any slot the set omits is filled with the best
		// in-family/generic piece.
		equipArmorSet(phantom, role.armor, grade, enchant, shouldEquipShield(role, mage, weapon));

		// Jewelry: necklace + two earrings + two rings (matched by body part; the engine fills both ears/fingers).
		equipJewelry(phantom, BodyPart.NECK, grade, 1);
		equipJewelry(phantom, BodyPart.LR_EAR, grade, 2);
		equipJewelry(phantom, BodyPart.LR_FINGER, grade, 2);
	}

	/**
	 * Equips a class-appropriate weapon, matching armor set, and jewelry for the given level, without stocking any
	 * consumables. This is the gear half of {@link #gearParty} (which also stocks shots, potions and reagents); the
	 * Living Population path uses it directly so it can gate the gear level to what a bot has actually bought.
	 * @param phantom the phantom to gear
	 * @param level the level whose best-in-grade gear to equip
	 * @param mage whether it uses a caster weapon
	 * @param role its resolved party role (drives weapon family and armor family)
	 * @param enchant the uniform enchant to apply to weapon and armor (0 for none)
	 * @return the equipped weapon template, or {@code null} if none was chosen
	 */
	ItemTemplate equipGear(Player phantom, int level, boolean mage, PartyRole role, int enchant)
	{
		final CrystalType grade = gradeForLevel(level);
		final ItemTemplate weapon = partyWeapon(phantom.getPlayerClass(), role, mage, grade, GearContext.SOLO); // a living bot hunts solo
		if (weapon != null)
		{
			equip(phantom, weapon, enchant);
		}
		equipArmorSet(phantom, role.armor, grade, enchant, shouldEquipShield(role, mage, weapon));
		equipJewelry(phantom, BodyPart.NECK, grade, 1);
		equipJewelry(phantom, BodyPart.LR_EAR, grade, 2);
		equipJewelry(phantom, BodyPart.LR_FINGER, grade, 2);
		return weapon;
	}

	/**
	 * One-time debug dump of a recruited member's actual equipped loadout (with enchant levels) and, for a tank,
	 * whether it actually knows its taunt skills at this level - so a raid trace can rule the gear/skills in or out.
	 */
	private void logLoadout(Player phantom, PartyRole role, int level)
	{
		final StringBuilder sb = new StringBuilder();
		for (Item item : phantom.getInventory().getItems())
		{
			if (item.isEquipped())
			{
				sb.append(item.getTemplate().getName());
				if (item.getEnchantLevel() > 0)
				{
					sb.append(" +").append(item.getEnchantLevel());
				}
				sb.append(", ");
			}
		}
		String extra = "";
		if (role == PartyRole.TANK)
		{
			extra = " | taunts known: Aggression=" + (phantom.getKnownSkill(28) != null) + " AuraOfHate=" + (phantom.getKnownSkill(18) != null);
		}
		LOGGER.info("PARTY-RAID GEAR " + role + " '" + phantom.getName() + "' lvl" + level + " grade=" + gradeForLevel(level) + extra + " | equipped: " + sb);
	}

	/**
	 * Main weapon of an occupation grouped under WARRIOR, from its weapon set (PhantomWeaponSets): Gladiators and
	 * Duelists dual swords, Warlords and Dreadnoughts a polearm, the Orc Raider line a two-handed sword or blunt (a
	 * two-handed blunt in the Olympiad), Dwarves a one-handed blunt. Base classes have no set and use the sword
	 * fallback.
	 */
	static ItemTemplate warriorWeapon(PlayerClass playerClass, CrystalType grade, GearContext context)
	{
		final WeaponKind kind = PhantomWeaponSets.mainKind(playerClass, context, option -> randomInGrade(grade, option::matches) != null);
		return (kind == null) ? null : randomInGrade(grade, kind::matches);
	}

	/** Exact physical weapon family, excluding caster-oriented magic variants of the same item type. */
	/**
	 * Stocks and switches on the shots a party member fires with a weapon of {@code grade}: spiritshots for a caster,
	 * soulshots for anything that hits with its weapon ({@link PhantomManager#usesPhysicalAttacks}), so a Warcryer or a mystic with no
	 * attack spell yet gets both. The one place party shots are chosen: the party kit, a town fake's own weapon and an
	 * adopted friend all go through it.
	 * @param replacedGrade the grade of the weapon just taken off, whose shots are switched off first ({@code null} when
	 *            none)
	 */
	static void armShots(Player phantom, CrystalType grade, boolean mage, CrystalType replacedGrade)
	{
		final boolean physical = usesPhysicalAttacks(phantom, mage);
		if (replacedGrade != null)
		{
			phantom.removeAutoSoulShot(spiritshotIdFor(replacedGrade));
			phantom.removeAutoSoulShot(soulshotIdFor(replacedGrade));
		}
		if (mage)
		{
			stockShot(phantom, spiritshotIdFor(grade));
		}
		if (physical)
		{
			stockShot(phantom, soulshotIdFor(grade));
		}
	}

	/**
	 * Tops a shot stack up to {@link PhantomManager#SHOT_COUNT} and switches it to auto-use. A Living Population bot brings its own
	 * shots (it buys them): nothing is added, and only shots it holds are switched on.
	 */
	private static void stockShot(Player phantom, int shotId)
	{
		final Item held = phantom.getInventory().getItemByItemId(shotId);
		final long have = (held == null) ? 0 : held.getCount();
		if (getInstance().isLivingPopulation(phantom))
		{
			if (have > 0)
			{
				phantom.addAutoSoulShot(shotId);
			}
			return;
		}
		if (have < SHOT_COUNT)
		{
			phantom.getInventory().addItem(ItemProcessType.REWARD, shotId, (int) (SHOT_COUNT - have), phantom, null);
		}
		phantom.addAutoSoulShot(shotId);
	}

	static ItemTemplate bestArmorOfTypes(BodyPart slot, CrystalType grade, Set<Integer> skip, Set<ArmorType> allowed)
	{
		return bestEquip(grade, item ->
		{
			if (!(item instanceof Armor) || (item.getBodyPart() != slot))
			{
				return false;
			}
			if ((skip != null) && skip.contains(item.getId()))
			{
				return false;
			}
			return allowed.contains(((Armor) item).getItemType());
		});
	}

	/** Equips {@code count} copies of the best-in-grade jewelry for a body part (necklace/earrings/rings). */
	void equipJewelry(Player phantom, BodyPart part, CrystalType grade, int count)
	{
		final ItemTemplate jewel = bestEquip(grade, item -> (item instanceof Armor) && (item.getBodyPart() == part));
		if (jewel == null)
		{
			return;
		}
		for (int i = 0; i < count; i++)
		{
			equip(phantom, jewel); // jewelry is not enchantable in Interlude - +0
		}
	}

	/**
	 * A caster weapon of {@code grade} the way a player of the role would pick it: among the strongest weapons of the
	 * grade (reference price within {@link PhantomManager#CASTER_TOP_TIER} of the best), the special abilities that suit the role
	 * win ({@link #casterSaScore}), and the roll is among the best and next-best scores so casters still vary.
	 * @return {@code null} when the grade has no match
	 */
	static ItemTemplate casterWeapon(PartyRole role, CrystalType grade, Predicate<ItemTemplate> filter)
	{
		final List<ItemTemplate> candidates = gradeCandidates(grade, filter);
		long topPrice = 0;
		for (ItemTemplate item : candidates)
		{
			topPrice = Math.max(topPrice, item.getReferencePrice());
		}
		int bestScore = Integer.MIN_VALUE;
		final List<ItemTemplate> topTier = new ArrayList<>();
		for (ItemTemplate item : candidates)
		{
			if (item.getReferencePrice() >= (topPrice * CASTER_TOP_TIER))
			{
				topTier.add(item);
				bestScore = Math.max(bestScore, casterSaScore(role, item));
			}
		}
		final List<ItemTemplate> picks = new ArrayList<>();
		for (ItemTemplate item : topTier)
		{
			if (casterSaScore(role, item) >= (bestScore - 1))
			{
				picks.add(item);
			}
		}
		return picks.isEmpty() ? null : picks.get(Rnd.get(picks.size()));
	}

	/**
	 * How much a caster of {@code role} wants the weapon's special ability (the part of the name after " - "). Casting
	 * speed (Acumen) first for everyone; then damage for a nuker and mana for a healer or buffer. A weapon without a
	 * special ability scores 1, so a defensive or niche one (Magic Hold, Magic Poison, Rsk. Evasion...) ranks below it.
	 */
	static int casterSaScore(PartyRole role, ItemTemplate item)
	{
		final String name = item.getName();
		final int dash = name.indexOf(" - ");
		if (dash < 0)
		{
			return 1;
		}
		final String sa = name.substring(dash + 3).toLowerCase();
		if (sa.equals("acumen"))
		{
			return 5;
		}
		final boolean mana = sa.equals("mana up") || sa.equals("mp regeneration") || sa.equals("magic regeneration");
		final boolean damage = sa.equals("empower") || sa.equals("m. atk.") || sa.equals("magic damage");
		if (role == PartyRole.NUKER)
		{
			return damage ? 4 : (sa.equals("mana up") ? 3 : (mana ? 2 : 0));
		}
		if (mana)
		{
			return 4;
		}
		if (damage)
		{
			return 2;
		}
		return ((role == PartyRole.BUFFER) && (sa.equals("mental shield") || sa.equals("blessed body"))) ? 2 : 0;
	}

	/** {@link #randomTopEquip} limited to {@code grade}: {@code null} when that grade has no match. */
	static ItemTemplate randomInGrade(CrystalType grade, Predicate<ItemTemplate> filter)
	{
		return topEquip(grade, filter, false);
	}

	/** {@link PhantomManager#bestEquip} limited to {@code grade}: {@code null} when that grade has no match. */
	static ItemTemplate bestInGrade(CrystalType grade, Predicate<ItemTemplate> filter)
	{
		final List<ItemTemplate> candidates = gradeCandidates(grade, filter);
		ItemTemplate best = null;
		for (ItemTemplate item : candidates)
		{
			if ((best == null) || (item.getReferencePrice() > best.getReferencePrice()))
			{
				best = item;
			}
		}
		return best;
	}

	/** Player gear of exactly {@code grade} that matches {@code filter}. */
	private static List<ItemTemplate> gradeCandidates(CrystalType grade, Predicate<ItemTemplate> filter)
	{
		final List<ItemTemplate> candidates = new ArrayList<>();
		for (ItemTemplate item : ItemData.getInstance().getAllItems())
		{
			if ((item == null) || !item.isEquipable() || !item.isTradeable() || (item.getReferencePrice() <= 0) || (item.getCrystalType() != grade) || !FakePlayerGearFilter.isPlayerGear(item))
			{
				continue;
			}
			if (filter.test(item))
			{
				candidates.add(item);
			}
		}
		return candidates;
	}

	/**
	 * A random item among the strongest role-compatible weapon templates in the requested grade. This keeps recruited
	 * members combat-capable without making every archer, caster, tank, or melee member use one deterministic item.
	 * Falls through to lower grades only when the requested grade has no compatible player gear at all.
	 */
	private static ItemTemplate randomTopEquip(CrystalType desired, Predicate<ItemTemplate> filter)
	{
		return topEquip(desired, filter, true);
	}

	private static ItemTemplate topEquip(CrystalType desired, Predicate<ItemTemplate> filter, boolean stepDown)
	{
		CrystalType grade = desired;
		while (grade != null)
		{
			final List<ItemTemplate> candidates = gradeCandidates(grade, filter);
			if (!candidates.isEmpty())
			{
				candidates.sort(Comparator.comparingLong(ItemTemplate::getReferencePrice).reversed().thenComparingInt(ItemTemplate::getId));
				return candidates.get(Rnd.get(Math.min(PARTY_WEAPON_CANDIDATES, candidates.size())));
			}
			grade = (stepDown && (grade.ordinal() > 0)) ? CrystalType.values()[grade.ordinal() - 1] : null;
		}
		return null;
	}

	/**
	 * @return {@code true} if {@code phantom} can actually equip {@code t} right now - it is equipable AND all of the
	 *         item's own equip conditions pass. Normal armor carries only a benign all-races {@code <player>} condition
	 *         (always passes); this rejects the unmeetable social gates a phantom never satisfies (Clan Oath's academy
	 *         {@code pledgeClass}, hero/noble/olympiad items), which would otherwise be added to the bag unequipped.
	 */
	static boolean canEquip(Player phantom, ItemTemplate t)
	{
		return (t != null) && t.isEquipable() && t.checkCondition(phantom, phantom, false);
	}

	/** Adds a single template to the phantom's inventory and equips it. */
	void equip(Player phantom, ItemTemplate template)
	{
		equip(phantom, template, 0);
	}

	/** Adds a single template, enchants it (when {@code enchant > 0}), and equips it. */
	Item equip(Player phantom, ItemTemplate template, int enchant)
	{
		final Item item = phantom.getInventory().addItem(ItemProcessType.REWARD, template.getId(), 1, phantom, null);
		if (item != null)
		{
			if (enchant > 0)
			{
				item.setEnchantLevel(enchant); // set before equipping so the enchant stat bonuses are applied on equip
			}
			phantom.getInventory().equipItem(item);
		}
		return item;
	}

	/** A random candidate item for a slot at the desired grade, stepping down if a grade has none. */
	private static ItemTemplate pickForSlot(Map<BodyPart, EnumMap<CrystalType, List<ItemTemplate>>> set, BodyPart slot, CrystalType desired)
	{
		return pickForSlot(set, slot, desired, null);
	}

	/**
	 * A random candidate item for a slot at the desired grade, stepping down if a grade has none. Item ids in
	 * {@code exclude} are skipped (used to keep non-orc-rendering armor off Orc casters); if a whole grade is
	 * excluded it falls through to a lower grade.
	 */
	private static ItemTemplate pickForSlot(Map<BodyPart, EnumMap<CrystalType, List<ItemTemplate>>> set, BodyPart slot, CrystalType desired, Set<Integer> exclude)
	{
		final EnumMap<CrystalType, List<ItemTemplate>> byGrade = set.get(slot);
		if (byGrade == null)
		{
			return null;
		}
		for (int ordinal = desired.ordinal(); ordinal >= 0; ordinal--)
		{
			final List<ItemTemplate> list = byGrade.get(CrystalType.values()[ordinal]);
			if ((list == null) || list.isEmpty())
			{
				continue;
			}
			if ((exclude == null) || exclude.isEmpty())
			{
				return list.get(Rnd.get(list.size()));
			}
			final List<ItemTemplate> allowed = new ArrayList<>(list.size());
			for (ItemTemplate candidate : list)
			{
				if (!exclude.contains(candidate.getId()))
				{
					allowed.add(candidate);
				}
			}
			if (!allowed.isEmpty())
			{
				return allowed.get(Rnd.get(allowed.size()));
			}
		}
		return null;
	}

	/** Soulshot item id matching a weapon grade. */
	static int soulshotIdFor(CrystalType grade)
	{
		switch (grade)
		{
			case D:
			{
				return 1463;
			}
			case C:
			{
				return 1464;
			}
			case B:
			{
				return 1465;
			}
			case A:
			{
				return 1466;
			}
			case S:
			{
				return 1467;
			}
			default:
			{
				return 1835; // No Grade
			}
		}
	}

	/** Spiritshot item id matching a weapon grade. */
	static int spiritshotIdFor(CrystalType grade)
	{
		switch (grade)
		{
			case D:
			{
				return 2510;
			}
			case C:
			{
				return 2511;
			}
			case B:
			{
				return 2512;
			}
			case A:
			{
				return 2513;
			}
			case S:
			{
				return 2514;
			}
			default:
			{
				return 2509; // No Grade
			}
		}
	}

	/** @return the Blessed Spiritshot of a grade (3947 no grade to 3952 S, in the same order as the plain ones) */
	static int blessedSpiritshotIdFor(CrystalType grade)
	{
		return (spiritshotIdFor(grade) - 2509) + 3947;
	}

	/**
	 * Resolves the cheapest few tradeable items per grade for each gear slot from the datapack, once, into
	 * two loadouts: fighters (sword + LIGHT/HEAVY armor) and mages (magic weapon + MAGIC robe). FULL_ARMOR
	 * is skipped so it never conflicts with the separate legs piece.
	 */
	static void buildGear()
	{
		final int version = FakePlayerGearFilter.getVersion();
		if (_gearBuilt && (_gearVersion == version))
		{
			return;
		}
		synchronized (FIGHTER_GEAR)
		{
			final int currentVersion = FakePlayerGearFilter.getVersion();
			if (_gearBuilt && (_gearVersion == currentVersion))
			{
				return;
			}
			FIGHTER_GEAR.clear();
			MAGE_GEAR.clear();
			initGearMap(FIGHTER_GEAR);
			initGearMap(MAGE_GEAR);
			for (ItemTemplate item : ItemData.getInstance().getAllItems())
			{
				if ((item == null) || !item.isEquipable() || !item.isTradeable() || (item.getReferencePrice() <= 0) || !FakePlayerGearFilter.isPlayerGear(item))
				{
					continue; // skip pet/summon/monster gear that renders as a sack / invisible slot
				}

				if (item instanceof Weapon)
				{
					// Every allowed weapon flagged as magic is valid for the caster loadout, including
					// one-handed and melee-shaped magic weapons.
					if (item.isMagicWeapon())
					{
						MAGE_GEAR.get(BodyPart.R_HAND).get(item.getCrystalType()).add(item);
					}
					else if (((Weapon) item).getItemType() == WeaponType.SWORD)
					{
						FIGHTER_GEAR.get(BodyPart.R_HAND).get(item.getCrystalType()).add(item);
					}
				}
				else if (item instanceof Armor)
				{
					final BodyPart part = item.getBodyPart();
					if ((part == BodyPart.GLOVES) || (part == BodyPart.FEET) || (part == BodyPart.HEAD))
					{
						// Gloves / boots / helmet are family-agnostic (ArmorType.NONE) - any class wears them, so
						// they go into both the fighter and the mage loadout. (Without this they'd be dropped by
						// the family check below and phantoms would show bare hands/feet/head.)
						FIGHTER_GEAR.get(part).get(item.getCrystalType()).add(item);
						MAGE_GEAR.get(part).get(item.getCrystalType()).add(item);
					}
					else if ((part == BodyPart.CHEST) || (part == BodyPart.LEGS))
					{
						final ArmorType type = ((Armor) item).getItemType();
						if ((type == ArmorType.LIGHT) || (type == ArmorType.HEAVY))
						{
							FIGHTER_GEAR.get(part).get(item.getCrystalType()).add(item);
						}
						else if (type == ArmorType.MAGIC)
						{
							MAGE_GEAR.get(part).get(item.getCrystalType()).add(item);
						}
					}
					// else FULL_ARMOR (conflicts with separate legs), shields and jewelry - not used by the ambient loadout
				}
			}
			trimGear(FIGHTER_GEAR);
			trimGear(MAGE_GEAR);
			_gearVersion = currentVersion;
			_gearBuilt = true;
		}
	}

	private static void initGearMap(Map<BodyPart, EnumMap<CrystalType, List<ItemTemplate>>> set)
	{
		for (BodyPart slot : GEAR_SLOTS)
		{
			final EnumMap<CrystalType, List<ItemTemplate>> byGrade = new EnumMap<>(CrystalType.class);
			for (CrystalType grade : CrystalType.values())
			{
				byGrade.put(grade, new ArrayList<>());
			}
			set.put(slot, byGrade);
		}
	}

	/** Keeps only the cheapest few per slot/grade, so phantoms roll basic gear, not rare drops. */
	private static void trimGear(Map<BodyPart, EnumMap<CrystalType, List<ItemTemplate>>> set)
	{
		for (EnumMap<CrystalType, List<ItemTemplate>> byGrade : set.values())
		{
			for (List<ItemTemplate> list : byGrade.values())
			{
				list.sort(Comparator.comparingInt(ItemTemplate::getReferencePrice));
				if (list.size() > CANDIDATES_PER_SLOT)
				{
					list.subList(CANDIDATES_PER_SLOT, list.size()).clear();
				}
			}
		}
	}

	static void pruneSpoilAutoUse(Player phantom)
	{
		if (phantom.getAutoUseSettings().getAutoSkills().contains(254) && !canUseSpoil(phantom))
		{
			phantom.getAutoUseSettings().getAutoSkills().remove(Integer.valueOf(254));
			phantom.getAutoUseSettings().resetSkillOrder();
		}
	}

	/**
	 * Registers the phantom's own learned skills with the native auto-use system: self-buffs go to the
	 * auto-buff list (recast when they drop), offensive actives go to the auto-skill list (cast on the
	 * current target in combat). Classification follows skill metadata, with Spoil eligibility checked
	 * separately because crafters keep only its first level.
	 */
	void registerAutoSkills(Player phantom)
	{
		pruneSpoilAutoUse(phantom);
		final AutoUseSettingsHolder autoUse = phantom.getAutoUseSettings();
		for (Skill skill : phantom.getAllSkills())
		{
			if (skill.isPassive() || skill.isToggle() || ((skill.getId() == 254) && !canUseSpoil(phantom)))
			{
				continue;
			}
			// Self-buffs: lasting, beneficial, cast on self.
			if (skill.isContinuous() && !skill.isDebuff() && (skill.getEffectPoint() >= 0) && (skill.getTargetType() == TargetType.SELF))
			{
				// ...except emergency/panic self-buttons (Ultimate Defense and friends), which must not be kept up as
				// plain buff upkeep - see PANIC_SELF_BUFFS. The manager survival layer / playstyle PANIC entries fire
				// those when they are actually needed.
				if (PANIC_SELF_BUFFS.contains(skill.getAbnormalType()))
				{
					continue;
				}
				autoUse.getAutoBuffs().add(skill.getId());
			}
			// Offensive actives: instant (non-continuous) harmful skills used on the target.
			else if (skill.isActive() && !skill.isContinuous() && (skill.getEffectPoint() < 0))
			{
				autoUse.getAutoSkills().add(skill.getId());
			}
		}
	}

	/**
	 * Spawns a single recruited combat party member of a given role at a location, brought to {@code level}.
	 * Combat roles get a fixed class (per level tier), gear, learned skills and the native AutoUse task (so they
	 * cast/shot/pot on whatever target the party manager assigns); support roles reuse the buddy outfit and are
	 * cast by hand. The member does NOT auto-hunt and is exempt from the proximity despawn - PhantomPartyManager
	 * owns it from here (walk-in, party-join, follow, assist, disband).
	 * @return the spawned member, or {@code null} on failure (caller should fall back gracefully)
	 */
	public Player spawnPartyMember(Location location, int level, PartyRole role, int overrideClassId)
	{
		return spawnPartyMember(location, level, role, overrideClassId, null);
	}

	/**
	 * As {@link #spawnPartyMember(Location, int, PartyRole, int)}, but honouring a requested race for a generic-role
	 * recruit (a named class carries its own race). The concrete occupation is resolved level-aware via
	 * {@link #resolveRecruitClassId} - so the class always matches the requested level's tier.
	 * @return the spawned member, or {@code null} on failure (caller should fall back gracefully)
	 */
	public Player spawnPartyMember(Location location, int level, PartyRole role, int overrideClassId, Race requestedRace)
	{
		if (_mgr._phantoms.size() >= FakePlayersConfig.PHANTOM_MAX_COUNT)
		{
			return null;
		}
		final int groundZ = GeoEngine.getInstance().getHeight(location.getX(), location.getY(), location.getZ());
		final Location spawnLocation = new Location(location.getX(), location.getY(), groundZ);
		try
		{
			final boolean mage = role.mage;
			// Resolve the exact occupation from role + requested race/class + level (base/1st/2nd/3rd by level).
			final int classId = resolveRecruitClassId(role, requestedRace, level, overrideClassId);
			PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
			PlayerTemplate template = (playerClass == null) ? null : PlayerTemplateData.getInstance().getTemplate(playerClass);
			if (template == null) // bad/missing class id: degrade to a plain fighter/mage base
			{
				playerClass = mage ? PlayerClass.getPlayerClass(10) : PlayerClass.FIGHTER;
				template = (playerClass == null) ? null : PlayerTemplateData.getInstance().getTemplate(playerClass);
			}
			if (template == null)
			{
				playerClass = PlayerClass.FIGHTER;
				template = PlayerTemplateData.getInstance().getTemplate(playerClass);
			}
			if (template == null)
			{
				LOGGER.warning(_mgr.getClass().getSimpleName() + ": No template available for party member role " + role + ".");
				return null;
			}

			final boolean female = Rnd.nextBoolean();
			final PlayerAppearance appearance = new PlayerAppearance((byte) Rnd.get(0, 2), (byte) Rnd.get(0, 3), (byte) Rnd.get(0, 2), female);
			final String fixedName = ENCOUNTER_NAME.get();
			return createPartyMember(template, ((fixedName == null) || fixedName.isEmpty()) ? _mgr.nextName() : fixedName, appearance, spawnLocation, level, role, null);
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to spawn party member role " + role + ": " + e.getMessage());
			return null;
		}
	}

	/**
	 * Creates, outfits and spawns a recruited party member from a resolved class template. Shared by LFM recruits
	 * (random name and look) and town fakes joining a party (their own name, look, gear and clan).
	 * @param look the town fake's appearance to keep, or {@code null} for a fresh recruit
	 * @return the spawned member, or {@code null} on failure
	 */
	Player createPartyMember(PlayerTemplate template, String name, PlayerAppearance appearance, Location spawnLocation, int level, PartyRole role, FakePlayerAppearance look)
	{
		final boolean mage = role.mage;
		final Player phantom = Player.create(template, ACCOUNT_NAME, name, appearance, true);
		if (phantom == null)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Player.create returned null for party member (duplicate name / db error?).");
			return null;
		}
		try
		{
			phantom.setDietMode(true); // ignore the weight of the potion/shot stack (see createAndSpawn)
			phantom.setOnlineStatus(true, false);

			if (role.isSupport())
			{
				// The phantom was already created from the right support class template (default or override), so
				// outfitSupport just levels/learns/gears it (no class transfer needed). Resurrection is NOT
				// force-granted: outfitSupport's learnAllSkills teaches the class's complete tree (parents included),
				// so any rez-capable class - the Cleric/Oracle line (HEALER) and the Prophet line (BUFFER, which
				// inherits Cleric's Resurrection) - naturally knows Resurrection once its level qualifies (skill 1016,
				// learned at 20). A class/level that never learned it simply cannot rez, by design.
				outfitSupport(phantom, level, role);
			}
			else
			{
				outfitCombat(phantom, level, role);
			}
			if (look != null)
			{
				dressAs(phantom, look, mage); // a town fake keeps the gear it was seen wearing
			}
			phantom.refreshOverloaded();
			if (look != null)
			{
				// A town fake keeps its own bot clan and title, so the crest over its head does not change.
				if (look.getClanId() != 0)
				{
					BotClanManager.getInstance().attach(phantom, ClanTable.getInstance().getClan(look.getClanId()));
					phantom.setTitle(look.getTitle());
				}
			}
			else
			{
				// Recruited (LFM) phantoms occasionally belong to a bot clan (BotClans.xml recruitClanChance), so a pickup
				// group sometimes shows clan crests. Rolled before enterWorld so the first CharInfo already carries it.
				final int recruitClanChance = BotClanManager.getInstance().getRecruitClanChance();
				if ((recruitClanChance > 0) && (Rnd.get(100) < recruitClanChance))
				{
					BotClanManager.getInstance().attach(phantom, BotClanManager.getInstance().getRandomClan());
				}
			}
			if (ENCOUNTER_ENCHANT.get() != null)
			{
				// Protect encounter gear before publishing the actor to the world. AutoUse targets characters.
				PhantomEncounterRules.registerActor(phantom.getObjectId());
				phantom.getAutoPlaySettings().setNextTargetMode(2);
			}
			enterWorld(phantom, spawnLocation);

			// role=NONE + recruited: skips every hunter path; population=null so the proximity deactivate never
			// touches it. PhantomPartyManager drives it from onMemberSpawned onward.
			final PhantomData data = new PhantomData(phantom, spawnLocation, null, mage, BuddyRole.NONE);
			data.recruited = true;
			_mgr._phantoms.put(phantom.getObjectId(), data);
			_mgr.attachPvpDamageListener(phantom, data);

			// Combat roles fire skills/shots/potions through the native AutoUse task on the party manager's
			// assigned target. No AutoPlay here: the manager picks the target (assist), not the engine's scanner.
			if (!role.isSupport())
			{
				if (!mage && !phantom.getAutoUseSettings().getAutoActions().contains(AUTO_ATTACK_ACTION))
				{
					phantom.getAutoUseSettings().getAutoActions().add(AUTO_ATTACK_ACTION);
				}
				// AutoUse only fires offensive skills while the player "is auto-playing" (see AutoUseTaskManager).
				// We set the flag without starting the AutoPlay target-scanner: in assist mode PhantomPartyManager
				// picks the target (the leader's) and AutoUse casts the role's skills + shots on it. Free mode
				// starts the real scanner via setRecruitHunting.
				phantom.setAutoPlaying(true);
				AutoUseTaskManager.getInstance().startAutoUseTask(phantom);
			}
			_mgr.startSupervising();
			LOGGER.info(_mgr.getClass().getSimpleName() + ": Spawned " + role + " party member '" + phantom.getName() + "' (objId=" + phantom.getObjectId() + ", level " + level + ").");
			if (PhantomPartyManager.DEBUG)
			{
				logLoadout(phantom, role, level);
			}
			return phantom;
		}
		catch (RuntimeException e)
		{
			_mgr.discardHalfMade(phantom); // don't leave a half-made row behind
			throw e;
		}
	}

	/**
	 * Spawns a party member that IS a town fake: same name, race, sex, face and hair, class, level, visible gear and bot
	 * clan, standing where the fake stood. Its party role comes from its class. Used when a player invites a town fake
	 * that agreed to party; the caller removes the fake NPC first.
	 * @param look the town fake's appearance
	 * @param location where the fake stood
	 * @param heading the fake's facing
	 * @return the spawned member, or {@code null} if it could not be created (the caller brings the fake back)
	 */
	public Player spawnPartyMemberAs(FakePlayerAppearance look, Location location, int heading)
	{
		if ((look == null) || (look.getName() == null) || (look.getPlayerClass() == null) || (_mgr._phantoms.size() >= FakePlayersConfig.PHANTOM_MAX_COUNT))
		{
			return null;
		}
		if (CharInfoTable.getInstance().doesCharNameExist(look.getName()))
		{
			return null; // a character already uses this name; never create a second one
		}
		final PlayerTemplate template = PlayerTemplateData.getInstance().getTemplate(look.getPlayerClass());
		if (template == null)
		{
			return null;
		}
		try
		{
			final PartyRole role = roleForClass(look.getPlayerClass());
			final PlayerAppearance appearance = new PlayerAppearance((byte) look.getFace(), (byte) look.getHairColor(), (byte) look.getHairStyle(), look.isFemale());
			final int groundZ = GeoEngine.getInstance().getHeight(location.getX(), location.getY(), location.getZ());
			final Player phantom = createPartyMember(template, look.getName(), appearance, new Location(location.getX(), location.getY(), groundZ), Math.max(1, look.getLevel()), role, look);
			if (phantom != null)
			{
				phantom.setHeading(heading);
			}
			return phantom;
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to spawn town fake '" + look.getName() + "' as a party member: " + e.getMessage());
			return null;
		}
	}

	/**
	 * Puts a town fake's visible armor and weapon on a freshly outfitted party member, over the party kit, so the
	 * phantom looks exactly like the fake the player saw. Jewelry is not visible and stays from the party kit. When
	 * the weapon changes, shots (and arrows for a bow) matching the new weapon's grade replace the old ones.
	 */
	private void dressAs(Player phantom, FakePlayerAppearance look, boolean mage)
	{
		equipLookPiece(phantom, look.getEquipHead(), 0);
		equipLookPiece(phantom, look.getEquipChest(), 0);
		equipLookPiece(phantom, look.getEquipLegs(), 0);
		equipLookPiece(phantom, look.getEquipGloves(), 0);
		equipLookPiece(phantom, look.getEquipFeet(), 0);
		equipLookPiece(phantom, look.getEquipCloak(), 0);
		final ItemTemplate weapon = (look.getEquipRHand() > 0) ? ItemData.getInstance().getTemplate(look.getEquipRHand()) : null;
		if (weapon instanceof Weapon)
		{
			final Item before = phantom.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
			final CrystalType oldGrade = (before == null) ? null : before.getTemplate().getCrystalType();
			equip(phantom, weapon, Math.max(0, look.getWeaponEnchantLevel()));
			if (oldGrade != weapon.getCrystalType())
			{
				armShots(phantom, weapon.getCrystalType(), mage, oldGrade);
			}
			if (((Weapon) weapon).getItemType() == WeaponType.BOW)
			{
				final ItemTemplate arrow = findArrow(weapon.getCrystalType());
				if ((arrow != null) && (phantom.getInventory().getItemByItemId(arrow.getId()) == null))
				{
					phantom.getInventory().addItem(ItemProcessType.REWARD, arrow.getId(), ARROW_COUNT, phantom, null);
				}
			}
		}
		// A shield the fake was seen holding (only kept when the weapon leaves the left hand free).
		if ((look.getEquipLHand() > 0) && (look.getEquipLHand() != look.getEquipRHand()))
		{
			equipLookPiece(phantom, look.getEquipLHand(), 0);
		}
	}

	/** Equips one item of a town fake's look when it is real, equipable gear; a no-op for 0 or an unknown id. */
	private void equipLookPiece(Player phantom, int itemId, int enchant)
	{
		final ItemTemplate template = (itemId > 0) ? ItemData.getInstance().getTemplate(itemId) : null;
		if ((template != null) && template.isEquipable())
		{
			equip(phantom, template, enchant);
		}
	}

	static java.util.Map<Integer, Integer> reagentNeeds()
	{
		java.util.Map<Integer, Integer> reagents = _reagents;
		if (reagents == null)
		{
			reagents = new java.util.TreeMap<>();
			for (org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass playerClass : org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass.definedValues())
			{
				for (org.l2jmobius.gameserver.model.skill.holders.SkillLearn learn : org.l2jmobius.gameserver.data.xml.SkillTreeData.getInstance().getCompleteClassSkillTree(playerClass).values())
				{
					final org.l2jmobius.gameserver.model.skill.Skill skill = org.l2jmobius.gameserver.data.xml.SkillData.getInstance().getSkill(learn.getSkillId(), learn.getSkillLevel());
					if ((skill != null) && !skill.isPassive() && (skill.getItemConsumeId() > 0) && (skill.getItemConsumeCount() > 0) && !PhantomServitorRules.isCrystal(skill.getItemConsumeId()))
					{
						reagents.merge(skill.getItemConsumeId(), skill.getItemConsumeCount(), Math::max);
					}
				}
			}
			reagents = java.util.Collections.unmodifiableMap(reagents);
			_reagents = reagents;
		}
		return reagents;
	}

	/**
	 * Switches a companion's own soulshots and/or spiritshots (matching its weapon grade; both for a caster that also
	 * melees), the beast shots it carries for its servitor or pet, and its best healing potion to
	 * auto-use. Runtime settings only: nothing is added to its inventory.
	 */
	static void armCompanionSupplies(Player companion, boolean mage)
	{
		final Item weapon = companion.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
		if (weapon != null)
		{
			final CrystalType grade = weapon.getTemplate().getCrystalType();
			final boolean physical = usesPhysicalAttacks(companion, mage);
			for (Item item : companion.getInventory().getItems())
			{
				final ActionType action = item.getTemplate().getDefaultAction();
				if ((((action == ActionType.SPIRITSHOT) && mage) || ((action == ActionType.SOULSHOT) && physical)) && (item.getTemplate().getCrystalType() == grade))
				{
					companion.addAutoSoulShot(item.getId());
				}
			}
		}
		// FPC-410: a servitor only fires beast shots that are on its owner's auto shot list. A real player's client turns
		// them on; a companion has no client, so its own beast shots are switched on here. They fire only while it has a
		// servitor out (Summon.rechargeShots), and only from its own stock.
		for (Item item : companion.getInventory().getItems())
		{
			final ActionType action = item.getTemplate().getDefaultAction();
			if ((action == ActionType.SUMMON_SOULSHOT) || (action == ActionType.SUMMON_SPIRITSHOT))
			{
				companion.addAutoSoulShot(item.getId());
			}
		}
		for (int potionId : COMPANION_HP_POTIONS)
		{
			if (companion.getInventory().getItemByItemId(potionId) != null)
			{
				companion.getAutoUseSettings().setAutoPotionItem(potionId);
				companion.getAutoPlaySettings().setAutoPotionPercent(HP_POTION_PERCENT);
				break;
			}
		}
	}

	/**
	 * Outfits a combat party member: brings it to {@code level}, learns its (already-correct, template-set)
	 * class's full skill tree, gears it, swaps in a bow/dagger for the ranged/rogue roles, and registers its
	 * offensive skills with AutoUse. Unlike {@link #outfit} there is no random class transfer - the member was
	 * created directly from its role's class template.
	 */
	/**
	 * Outfits a recruited support member (healer/buffer) already created from its support class template: brings
	 * it to level, learns the full tree, drops any heal its class does not learn, and gives it the caster loadout. Like
	 * {@link #outfitBuddy} but with no class transfer (the class is already correct) - works for both the default
	 * support class and an explicitly requested one (e.g. Shillien Elder).
	 */
	void outfitSupport(Player phantom, int level, PartyRole role)
	{
		if (level > 1)
		{
			final long currentExp = phantom.getExp();
			final long targetExp = ExperienceData.getInstance().getExpForLevel(level);
			if (targetExp > currentExp)
			{
				phantom.addExpAndSp(targetExp - currentExp, 0);
			}
		}
		learnAllSkills(phantom);
		removeUnlearnedHeal(phantom);
		giveBuffReagents(phantom); // Spirit Ore etc. so consumable buffs (Greater Might/Shield, Clarity) actually land
		gearParty(phantom, level, true, role, GearContext.PARTY); // full caster loadout + jewelry + enchant chance, so supports survive content
		PhantomBuffs.applyFullBuffs(phantom, role == PartyRole.TANK); // a support arrives self-buffed (Acumen/Empower etc.) too
		phantom.setCurrentHpMp(phantom.getMaxHp(), phantom.getMaxMp());
		phantom.setCurrentCp(phantom.getMaxCp());
	}

	void outfitCombat(Player phantom, int level, PartyRole role)
	{
		if (level > 1)
		{
			final long currentExp = phantom.getExp();
			final long targetExp = ExperienceData.getInstance().getExpForLevel(level);
			if (targetExp > currentExp)
			{
				phantom.addExpAndSp(targetExp - currentExp, 0);
			}
		}
		learnAllSkills(phantom);
		// Recruited members gear up for real content: strong varied class-appropriate weapon + full armor + jewelry
		// + shield (tank/one-handed caster) + a chance of enchant. gearParty resolves specialist WARRIOR weapons from
		// the actual occupation, so Gladiators/Duelists, Warlords, Destroyers/Titans, and Dwarves keep their main type.
		gearParty(phantom, level, role.mage, role, GearContext.PARTY);
		PhantomBuffs.applyFullBuffs(phantom, role == PartyRole.TANK); // arrive already buffed for its archetype, so a fresh party isn't unbuffed
		phantom.setCurrentHpMp(phantom.getMaxHp(), phantom.getMaxMp());
		phantom.setCurrentCp(phantom.getMaxCp());
		registerAutoSkills(phantom);
	}

	/** Standard arrow matching a bow's grade (steps down a grade if none exists at the desired one), or null. */
	static ItemTemplate findArrow(CrystalType desired)
	{
		CrystalType grade = desired;
		while (grade != null)
		{
			for (ItemTemplate item : ItemData.getInstance().getAllItems())
			{
				if ((item instanceof EtcItem) && (((EtcItem) item).getItemType() == EtcItemType.ARROW) && (item.getCrystalType() == grade))
				{
					return item;
				}
			}
			grade = (grade.ordinal() > 0) ? CrystalType.values()[grade.ordinal() - 1] : null;
		}
		return null;
	}
}
