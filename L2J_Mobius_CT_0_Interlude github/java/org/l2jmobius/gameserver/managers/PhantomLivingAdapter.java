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

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.IntPredicate;
import java.util.logging.Level;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.data.holders.PetData;
import org.l2jmobius.gameserver.data.holders.PetLevelData;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.HennaData;
import org.l2jmobius.gameserver.data.xml.InitialEquipmentData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.PetDataTable;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.data.xml.RecipeData;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.data.xml.SkillTreeData;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.pathfinding.GeoLocation;
import org.l2jmobius.gameserver.geoengine.pathfinding.PathFinding;
import org.l2jmobius.gameserver.handler.BypassHandler;
import org.l2jmobius.gameserver.handler.IBypassHandler;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.livingpop.BeastFeeding;
import org.l2jmobius.gameserver.livingpop.BotMounts;
import org.l2jmobius.gameserver.livingpop.BotSpares;
import org.l2jmobius.gameserver.livingpop.BotStores;
import org.l2jmobius.gameserver.livingpop.ChestRules;
import org.l2jmobius.gameserver.livingpop.ColdHeroes;
import org.l2jmobius.gameserver.livingpop.Enchanting;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.Enchanting;
import org.l2jmobius.gameserver.livingpop.HotDecisionLog;
import org.l2jmobius.gameserver.livingpop.LivingGear;
import org.l2jmobius.gameserver.livingpop.LivingGifts;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.livingpop.ManorPlanner;
import org.l2jmobius.gameserver.livingpop.SupplyPlanner;
import org.l2jmobius.gameserver.managers.PhantomManager.*;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.actor.appearance.PlayerAppearance;
import org.l2jmobius.gameserver.model.actor.enums.creature.Race;
import org.l2jmobius.gameserver.model.actor.enums.player.MountType;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.actor.instance.Pet;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.groups.PartyDistributionType;
import org.l2jmobius.gameserver.model.groups.PartyMessageType;
import org.l2jmobius.gameserver.model.item.Armor;
import org.l2jmobius.gameserver.model.item.Henna;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.holders.InitialEquipment;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.recipe.ManufactureItem;
import org.l2jmobius.gameserver.model.item.recipe.RecipeList;
import org.l2jmobius.gameserver.model.item.type.ArmorType;
import org.l2jmobius.gameserver.model.item.type.CrystalType;
import org.l2jmobius.gameserver.model.item.type.EtcItemType;
import org.l2jmobius.gameserver.model.item.type.WeaponType;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.olympiad.PhantomOlympiadBridge;
import org.l2jmobius.gameserver.model.options.Augmentation;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.CommonSkill;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.holders.SkillHolder;
import org.l2jmobius.gameserver.model.skill.holders.SkillLearn;
import org.l2jmobius.gameserver.model.skill.targets.TargetType;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.holders.TradeItem;
import org.l2jmobius.gameserver.network.holders.TradeList;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.network.serverpackets.ExFishingEnd;
import org.l2jmobius.gameserver.network.serverpackets.ExFishingStart;
import org.l2jmobius.gameserver.network.serverpackets.MagicSkillUse;
import org.l2jmobius.gameserver.network.serverpackets.PrivateStoreMsgBuy;
import org.l2jmobius.gameserver.network.serverpackets.PrivateStoreMsgSell;
import org.l2jmobius.gameserver.network.serverpackets.RecipeShopMsg;
import org.l2jmobius.gameserver.taskmanagers.AttackStanceTaskManager;
import org.l2jmobius.gameserver.taskmanagers.AutoPlayTaskManager;
import org.l2jmobius.gameserver.taskmanagers.AutoUseTaskManager;
import org.l2jmobius.gameserver.util.LocationUtil;

/** What the Living Population asks of a live phantom: spawn and cool, class, skills, gear, supplies, stores, mounts, fishing, parties. Bodies moved unchanged from {@link PhantomManager}; state stays in the manager. */
final class PhantomLivingAdapter
{
	private final PhantomManager _mgr;

	PhantomLivingAdapter(PhantomManager owner)
	{
		_mgr = owner;
	}

	/**
	 * Living Population (module) hot spawn: brings a cold bot into the world as a real, persistent character that hunts
	 * like an ordinary field phantom. This is the Phase 3 materialization primitive; {@link HotColdHandoff} calls it from
	 * the game thread and cools it back with {@link #coolLivingPopulationPhantom(Player)}.
	 *
	 * <p>When {@code existingCharId} is greater than 0 the bot already has a persistent character, so it is reloaded
	 * ({@link Player#load(int)}) and comes back at its stored level/class/skills. Otherwise a brand-new persistent
	 * character is created on the dedicated {@link PhantomManager#ACCOUNT_NAME_LIVINGPOP} account and the caller stores the returned
	 * player's object id as the bot's char id so the same character is reused on every later handoff.
	 * <p>The cold row is the single source of truth for progression, so the character is always driven to the row's level
	 * and sub-level experience (that is why {@code level}/{@code expIntoLevel} are honoured even for a reloaded character):
	 * while the bot was cold the resolver may have advanced it past the level its character row last stored, and a
	 * reloaded character would otherwise come back behind. Class, learned skills, gear and bars are rebuilt for that level.
	 * @param livingBotId the cold row id (tags the phantom so it can be found and cooled)
	 * @param existingCharId the bound character object id, or 0 to create a new persistent character
	 * @param name the character name (must be unique when creating)
	 * @param classId the base class id for a new character (ignored when reloading; the character then keeps its own class)
	 * @param level the cold row's level, which the character is brought up to
	 * @param expIntoLevel the cold row's experience into that level, restored on top of the level floor
	 * @param adena the cold row's adena, which the character's purse is set to (Phase 4 shared economy)
	 * @param gearLevel the gear level to equip, gated to the bot's owned gear tier; 0 or less renders the newbie starter
	 * @param gear the exact items it wears (its gear kept per slot), or null to equip by {@code gearLevel}
	 * @param enchants each worn item's enchant (item id to level; ColdBot.getEnchants)
	 * @param soulshots the soulshots (or spiritshots) the bot owns, seeded into its inventory
	 * @param potionId the healing potion a player of its level buys
	 * @param potions the healing potions the bot owns, seeded into its inventory
	 * @param escapes the Scrolls of Escape the bot owns, seeded into its inventory
	 * @param idle whether it arrives traveling or in town (the module drives it; no dispersal, no auto-hunt)
	 * @param location where to drop the character
	 * @return the spawned player, or {@code null} on failure
	 */
	public Player spawnLivingPopulationPhantom(long livingBotId, int existingCharId, String name, int classId, int level, long expIntoLevel, long adena, int gearLevel, List<Integer> gear, Map<Integer, Integer> enchants, long soulshots, long[] potions, int arrowId, long arrows, long escapes, boolean idle, long sp, Map<Integer, Integer> skills, Location location)
	{
		return spawnLivingPopulationPhantom(livingBotId, existingCharId, name, classId, level, expIntoLevel, adena, gearLevel, gear, enchants, soulshots, potions, arrowId, arrows, escapes, idle, sp, skills, location, classId, 0, false);
	}

	/**
	 * As above, for a row with a subclass: the character gets it (index 1) and plays the class the row plays.
	 * @param mainClassId the row's main class
	 * @param subClassId the row's subclass (0 = none)
	 * @param onSub whether the row plays its subclass ({@code classId} is then the subclass)
	 */
	public Player spawnLivingPopulationPhantom(long livingBotId, int existingCharId, String name, int classId, int level, long expIntoLevel, long adena, int gearLevel, List<Integer> gear, Map<Integer, Integer> enchants, long soulshots, long[] potions, int arrowId, long arrows, long escapes, boolean idle, long sp, Map<Integer, Integer> skills, Location location, int mainClassId, int subClassId, boolean onSub)
	{
		if (location == null)
		{
			return null;
		}
		if (_mgr._phantoms.size() >= FakePlayersConfig.PHANTOM_MAX_COUNT)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Living Population phantom cap reached (" + FakePlayersConfig.PHANTOM_MAX_COUNT + "); bot " + livingBotId + " stays cold.");
			return null;
		}
		if ((existingCharId > 0) && _mgr._phantoms.containsKey(existingCharId))
		{
			return null; // already live: never a second instance of the same character
		}

		Player phantom = null;
		boolean loadedRegular = false;
		if (existingCharId > 0)
		{
			try
			{
				phantom = Player.load(existingCharId);
			}
			catch (Exception e)
			{
				LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to load living-population character " + existingCharId + ": " + e.getMessage());
			}
			loadedRegular = phantom != null;
		}

		if (phantom == null)
		{
			final PlayerClass playerClass = PlayerClass.getPlayerClass(mainClassId); // made on its main class (its race, its starter items); the subclass is added below
			final PlayerTemplate template = (playerClass == null) ? null : PlayerTemplateData.getInstance().getTemplate(playerClass);
			if (template == null)
			{
				LOGGER.warning(_mgr.getClass().getSimpleName() + ": No player template for class id " + mainClassId + " (living-population bot " + livingBotId + ").");
				return null;
			}
			if (name == null)
			{
				LOGGER.warning(_mgr.getClass().getSimpleName() + ": Living-population bot " + livingBotId + " has no name; stays cold.");
				return null;
			}
			if (CharInfoTable.getInstance().doesCharNameExist(name))
			{
				// The name is already taken. If it is one of our own living-population characters that the cold row lost
				// its binding to (an orphan left by dropping the module table, or an earlier unbound spawn), adopt it
				// instead of failing forever: load it and let the caller bind char_id back. If the name belongs to any
				// other account (for example a real player), we genuinely cannot use it, so the bot stays cold.
				final int adoptId = findLivingPopulationCharIdByName(name);
				if (adoptId <= 0)
				{
					LOGGER.warning(_mgr.getClass().getSimpleName() + ": Living-population name '" + name + "' is taken by a non-living-population character; bot " + livingBotId + " stays cold.");
					return null;
				}
				try
				{
					phantom = Player.load(adoptId);
				}
				catch (Exception e)
				{
					LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to adopt orphaned living-population character '" + name + "' (" + adoptId + "): " + e.getMessage());
				}
				if (phantom == null)
				{
					return null;
				}
				loadedRegular = true;
				LOGGER.info(_mgr.getClass().getSimpleName() + ": Adopted orphaned living-population character '" + name + "' (objId=" + adoptId + ") for bot " + livingBotId + ".");
			}
			else
			{
				// isBuddyBot = true: a living-population character is never counted as a human observer, mirroring phantoms.
				phantom = createLivingCharacter(template, name);
				if (phantom == null)
				{
					LOGGER.warning(_mgr.getClass().getSimpleName() + ": Creation failed for living-population bot " + livingBotId + " (duplicate name / db error?).");
					return null;
				}
			}
		}

		if (((subClassId > 0) || phantom.isSubClassActive()) && !livingSubclass(phantom, mainClassId, subClassId, onSub))
		{
			LOGGER.warning(getClass().getSimpleName() + ": Could not put living-population bot " + livingBotId + " on its " + (onSub ? "subclass" : "main class") + "; stays cold.");
			if (!loadedRegular)
			{
				GameClient.deleteCharByObjId(phantom.getObjectId());
			}
			return null;
		}
		if (loadedRegular && phantom.isDead())
		{
			// Saved while lying dead (it died hot and cooled, or the server stopped, before it stood up in a town). Player.load
			// marks a character with no HP as dead, and a dead character ignores the full bars set below, so it would appear
			// as a corpse wherever the row placed it to recover. The row already handled the death; stand it up.
			phantom.setDead(false);
		}

		final String customTitle = org.l2jmobius.gameserver.livingpop.ColdSeedPlan.titleOf(phantom.getName());
		if (customTitle != null)
		{
			phantom.setTitle(customTitle); // the named bots' titles (Sateya, aiSateriok, aiSonOfZion, aiTeras), kept on every spawn
		}

		// The cold row is the source of truth: bring the character up to the row's level even when reloaded (it may be
		// behind after cold progression). finishSpawn re-levels, re-classes, re-learns and re-gears to this level.
		final int targetLevel = Math.max(1, level);
		final PlayerClass rowClass = PlayerClass.getPlayerClass(classId);
		final boolean mage = (rowClass != null) ? rowClass.isMage() : phantom.getPlayerClass().isMage();
		final int groundZ = GeoEngine.getInstance().getHeight(location.getX(), location.getY(), location.getZ());
		final Location spawnLocation = new Location(location.getX(), location.getY(), groundZ);
		try
		{
			// finishSpawn re-levels a loaded character too when we pass the (higher) cold level: outfit() only ever adds
			// the experience gap, so this brings a behind character up and never demotes one that is somehow ahead.
			final LivingLoadout loadout = new LivingLoadout(classId, gearLevel, gear, enchants, soulshots, potions, arrowId, arrows, escapes, idle, sp, skills);
			final Player result = _mgr.finishSpawn(phantom, spawnLocation, targetLevel, mage, BuddyRole.NONE, null, loadedRegular, 0, loadout);
			if (result == null)
			{
				if (!loadedRegular)
				{
					GameClient.deleteCharByObjId(phantom.getObjectId()); // don't leave a half-made row behind
				}
				return null;
			}
			// Sync the character's total experience to the cold row (the source of truth): set it to the level floor plus
			// the row's sub-level residual, rather than ADDING the residual. A reloaded character already carries its own
			// exp (outfit() only ever adds exp to reach a higher level, it never resets down), so adding here would
			// double-count the residual on every hot/cold cycle and slowly inflate it into spurious level-ups. Only when
			// the character sits at exactly the cold level (finishSpawn never demotes, so a character somehow ahead of the
			// row is left untouched). The residual is always below the level's requirement, so this never rolls a level.
			if (result.getLevel() == targetLevel)
			{
				result.setExp(ExperienceData.getInstance().getExpForLevel(targetLevel) + Math.max(0L, expIntoLevel));
			}
			// Seed the purse to the cold row's adena (SET, not add: a reloaded character already carries its last-captured
			// adena, and any cold accrual since then lives on the row). The hot bot earns/spends real adena while hunting;
			// the handoff captures it back on cooldown, so hot and cold share one purse.
			final int targetAdena = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, adena));
			final int currentAdena = result.getAdena();
			if (targetAdena > currentAdena)
			{
				result.addAdena(ItemProcessType.REWARD, targetAdena - currentAdena, null, false);
			}
			else if (targetAdena < currentAdena)
			{
				result.reduceAdena(ItemProcessType.REWARD, currentAdena - targetAdena, null, false);
			}
			// A real character does not carry a Dimensional Fragment; enterWorld() adds one to every phantom for rift
			// eligibility, which a field-hunting living bot never uses. Strip it so the inventory reflects only what the
			// bot actually owns. (Field phantoms keep theirs; this only touches the living-population path.)
			if (result.getInventory().getItemByItemId(DIMENSION_FRAGMENT_ID) != null)
			{
				result.getInventory().destroyItemByItemId(ItemProcessType.DESTROY, DIMENSION_FRAGMENT_ID, Integer.MAX_VALUE, result, null);
			}
			final PhantomData data = _mgr._phantoms.get(result.getObjectId());
			if (data != null)
			{
				data.livingBotId = livingBotId;
			}
			return result;
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, _mgr.getClass().getSimpleName() + ": Failed to spawn living-population bot " + livingBotId, e);
			if (!loadedRegular)
			{
				GameClient.deleteCharByObjId(phantom.getObjectId());
			}
			return null;
		}
	}

	/**
	 * Cools a Living Population hot character back to cold: stores its character row (so its level, class, skills and
	 * identity persist) and removes the live {@link Player}, but never deletes the row. The caller
	 * ({@link HotColdHandoff}) has already captured the compact progress into the cold table. Safe to call for a player
	 * that is no longer tracked.
	 * @param phantom the hot character to cool
	 * @return {@code true} only when the character is verified gone from the world and tracking was released; {@code false}
	 *         when removal failed and the phantom is still live (kept tracked so the caller keeps it hot and retries)
	 */
	public boolean coolLivingPopulationPhantom(Player phantom)
	{
		if (phantom == null)
		{
			return true;
		}
		livingStopFishing(phantom); // the rod is never saved on the character
		livingDismount(phantom, System.currentTimeMillis()); // nor is it saved riding: weapon and shield back in its hands
		if (_mgr._livingMounts.containsKey(phantom.getObjectId()))
		{
			livingDismount(phantom, System.currentTimeMillis(), true); // refused once: tried again, then the hands are given back whatever the server says
		}

		final int objectId = phantom.getObjectId();
		final String name = phantom.getName(); // capture before deleteMe, so the cool log line can still name it
		final int level = phantom.getLevel();
		final PhantomData data = _mgr._phantoms.get(objectId);
		// Teardown (best-effort): unpark AutoUse, stop the tasks, drop the runtime bot-clan membership.
		try
		{
			PhantomPartyManager.getInstance().leaveLivingBotParty(phantom); // gives back the skills the party AI parked
			if (data != null)
			{
				_mgr.unparkHunterPlaystyle(phantom, data);
			}
			AutoPlayTaskManager.getInstance().stopAutoPlay(phantom);
			AutoUseTaskManager.getInstance().stopAutoUseTask(phantom);
			BotClanManager.getInstance().detach(phantom);
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Living-population teardown failed for " + objectId + ": " + e.getMessage());
		}
		// Persist the character row (best-effort). A failure here must NOT prevent removal below, or a persistence error
		// would leave a live, untracked phantom in the world while the cold resolver resumes the same bot.
		try
		{
			phantom.storeMe();
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to store living-population phantom " + objectId + ": " + e.getMessage());
		}
		// Removal MUST happen. Done in its own try so it runs even when storeMe threw. A character something else already
		// took out of the world (the departed-bot path) is offline and gone: removing it again only logs a stock error.
		try
		{
			if (phantom.isOnline() || (World.getInstance().findObject(objectId) != null))
			{
				phantom.deleteMe();
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to remove living-population phantom " + objectId + ": " + e.getMessage());
		}
		// Only release tracking once the world confirms the object is gone. If deleteMe failed and the Player is still
		// live, keep the _phantoms entry so it is never an untracked live actor, and report failure so the caller keeps
		// the bot hot-locked and retries the cooldown rather than resuming cold progression on a still-live character.
		final boolean removed = World.getInstance().findObject(objectId) == null;
		if (removed)
		{
			_mgr._phantoms.remove(objectId);
			// The row is the persistent identity: never deleteCharByObjId here.
			LOGGER.info(_mgr.getClass().getSimpleName() + ": Cooled living-population phantom '" + name + "' (objId=" + objectId + ", level " + level + ").");
		}
		else
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Living-population phantom " + objectId + " is still live after cooldown; kept tracked for retry.");
		}
		return removed;
	}

	/**
	 * Every Living Population character this manager still tracks, live or left over, so the module can find one it no
	 * longer owns (a cooldown that failed across a restart, a stop that could not remove it) and take it back.
	 * @return by cold row id, the tracked character
	 */
	public Map<Long, Player> livingPopulationPhantoms()
	{
		final Map<Long, Player> result = new HashMap<>();
		for (PhantomData data : _mgr._phantoms.values())
		{
			final long botId = data.livingBotId;
			if ((botId > 0) && (data.player != null))
			{
				result.put(botId, data.player);
			}
		}
		return result;
	}

	/**
	 * Hard-discards a just-created Living Population character that was never bound to a cold row (its char id was not
	 * stored back), deleting the persistent character row as well so it does not leak as an orphan on the
	 * {@link PhantomManager#ACCOUNT_NAME_LIVINGPOP} account. Used when an activation completes into a stopped or superseded run.
	 * @param phantom the unbound character to remove entirely
	 */
	public void discardLivingPopulationPhantom(Player phantom)
	{
		if (phantom == null)
		{
			return;
		}
		livingStopFishing(phantom);
		livingDismount(phantom, System.currentTimeMillis(), true);

		final int objectId = phantom.getObjectId();
		try
		{
			AutoPlayTaskManager.getInstance().stopAutoPlay(phantom);
			AutoUseTaskManager.getInstance().stopAutoUseTask(phantom);
			BotClanManager.getInstance().detach(phantom);
			phantom.deleteMe();
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to remove unbound living-population phantom " + objectId + ": " + e.getMessage());
		}
		_mgr._phantoms.remove(objectId);
		try
		{
			GameClient.deleteCharByObjId(objectId); // no cold row points here, so delete the character row too
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to delete unbound living-population row " + objectId + ": " + e.getMessage());
		}
		LOGGER.info(_mgr.getClass().getSimpleName() + ": Discarded unbound living-population character (objId=" + objectId + ").");
	}

	/**
	 * Looks up the object id of a character on the {@link PhantomManager#ACCOUNT_NAME_LIVINGPOP} account by name, so a cold row that
	 * lost its binding can re-adopt its own orphaned character instead of failing to recreate a taken name.
	 * @param name the character name
	 * @return the character object id, or 0 when no living-population character has that name
	 */
	private int findLivingPopulationCharIdByName(String name)
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT charId FROM characters WHERE char_name=? AND account_name=?"))
		{
			ps.setString(1, name);
			ps.setString(2, ACCOUNT_NAME_LIVINGPOP);
			try (ResultSet rs = ps.executeQuery())
			{
				if (rs.next())
				{
					return rs.getInt("charId");
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to look up living-population character '" + name + "': " + e.getMessage());
		}
		return 0;
	}

	/** Creates the stored character of a Living Population bot (not spawned) with its fixed look (BotLook): a woman for the Merchant, a man for the owner's and Zion's bots, a coin toss for the rest. */
	private static Player createLivingCharacter(PlayerTemplate template, String name)
	{
		final int[] designed = org.l2jmobius.gameserver.livingpop.LivingPopulationManager.getInstance().customLook(name); // a custom bot wears its design's sex and look
		if (designed != null)
		{
			return Player.create(template, ACCOUNT_NAME_LIVINGPOP, name, new PlayerAppearance((byte) designed[1], (byte) designed[3], (byte) designed[2], designed[0] == 1), true);
		}
		final int[] look = org.l2jmobius.gameserver.livingpop.BotLook.of(name); // fixed by the name, so its stall figures wore the same look before it had a character (FPC-668)
		final PlayerAppearance appearance = new PlayerAppearance((byte) look[1], (byte) look[3], (byte) look[2], look[0] == 1);
		return Player.create(template, ACCOUNT_NAME_LIVINGPOP, name, appearance, true);
	}

	/**
	 * The stored character of a Living Population bot that has none yet, made without spawning it (a clan needs a character row to hold its member).
	 * @param name the bot's name
	 * @param classId the bot's class
	 * @return the character object id (an existing living-population character of that name is reused), 0 when it cannot be made
	 */
	public int livingCharacterId(String name, int classId)
	{
		if (CharInfoTable.getInstance().doesCharNameExist(name))
		{
			return findLivingPopulationCharIdByName(name);
		}
		final PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
		final PlayerTemplate template = (playerClass == null) ? null : PlayerTemplateData.getInstance().getTemplate(playerClass);
		final Player created = (template == null) ? null : createLivingCharacter(template, name);
		return (created == null) ? 0 : created.getObjectId();
	}

	/**
	 * Outfits a Living Population bot from its row instead of fabricating a level-appropriate kit: its class is the row's
	 * (earned at a class master) and its skills come from its real level, gear is gated to its owned tier and consumables
	 * are exactly what it owns. A tier-0 bot renders the true newbie starter items, so a bot that has bought nothing looks like a new player.
	 * @param phantom the character being materialized
	 * @param level its real level (for class/skills)
	 * @param mage whether it is a caster
	 * @param loadout the owned gear level and consumable counts from the cold row
	 */
	void outfitLivingBot(Player phantom, int level, boolean mage, LivingLoadout loadout)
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
		applyLivingClass(phantom, loadout.classId());
		if (loadout.skills() != null)
		{
			applyLivingSkills(phantom, loadout.skills());
			phantom.setSp(Math.max(0L, loadout.sp()));
		}
		else
		{
			_mgr.learnAllSkills(phantom);
		}

		final ItemTemplate weapon;
		if (loadout.gear() != null)
		{
			// Gear kept per slot: exactly the pieces the row says it wears, bought or found, nothing made up. Enchants come from the record only:
			// a reloaded character's leftover +N is set to the record's level, never adopted. Deliberate: main never tracked bot enchants, so a
			// leftover level has no record behind it, and bots start enchant tracking fresh from this PR.
			livingWearGear(phantom, loadout.gear(), loadout.enchants());
			weapon = phantom.getActiveWeaponItem();
		}
		else if (loadout.gearLevel() <= 0)
		{
			// Tier 0: the real newbie starter loadout (the same items a freshly created character of this class gets).
			equipNewbieStarter(phantom);
			weapon = phantom.getActiveWeaponItem();
		}
		else
		{
			// Owned gear tier: equip best-in-grade for the gated gear level, no enchant (enchanting is not modeled yet).
			buildGear();
			weapon = _mgr.equipGear(phantom, loadout.gearLevel(), mage, roleForClass(phantom.getPlayerClass()), 0);
		}
		stockLivingConsumables(phantom, weapon, mage, loadout.soulshots(), loadout.potions(), loadout.arrowId(), loadout.arrows(), loadout.escapes());

		phantom.setCurrentHpMp(phantom.getMaxHp(), phantom.getMaxMp());
		phantom.setCurrentCp(phantom.getMaxCp());
		_mgr.registerAutoSkills(phantom);
	}

	/**
	 * Puts a Living Population character in its row's class. A character saved in another branch (one given a random
	 * transfer before classes were tracked on the row) forgets the skills only that branch teaches, so it never keeps
	 * skills its row class has not earned; common, item and shared skills stay. The caller then learns the row class's
	 * skills.
	 * @param phantom the character
	 * @param classId the row's class
	 */
	private static void applyLivingClass(Player phantom, int classId)
	{
		if ((PlayerClass.getPlayerClass(classId) == null) || (phantom.getPlayerClass().getId() == classId))
		{
			return;
		}
		if (!isLivingClassAncestor(phantom.getPlayerClass().getId(), classId))
		{
			final Set<Integer> kept = new HashSet<>();
			for (SkillLearn learn : SkillTreeData.getInstance().getCompleteClassSkillTree(PlayerClass.getPlayerClass(classId)).values())
			{
				kept.add(learn.getSkillId());
			}
			final Set<Integer> branch = new HashSet<>();
			for (SkillLearn learn : SkillTreeData.getInstance().getCompleteClassSkillTree(phantom.getPlayerClass()).values())
			{
				if (!kept.contains(learn.getSkillId()))
				{
					branch.add(learn.getSkillId());
				}
			}
			for (Skill skill : new ArrayList<>(phantom.getAllSkills()))
			{
				if (branch.contains(skill.getId()))
				{
					phantom.removeSkill(skill, true, true);
				}
			}
		}
		phantom.setPlayerClass(classId); // (on its subclass the stock call changes the subclass's class)
		if (!phantom.isSubClassActive())
		{
			phantom.setBaseClass(classId); // the base class is the main class only: never overwritten from a subclass
		}
	}

	/**
	 * Gives a Living Population character its row's subclass and puts it on the class the row plays (stock addSubClass and setActiveClass, class index 1;
	 * both store to the database): the base class is the row's main class, index 1 the row's subclass. Before it enters the world, or while it is live.
	 * @param phantom the character
	 * @param mainClassId the row's main class
	 * @param subClassId the row's subclass (0 = none)
	 * @param onSub whether the row plays its subclass
	 * @return whether the character is now on the class index the row plays
	 */
	public boolean livingSubclass(Player phantom, int mainClassId, int subClassId, boolean onSub)
	{
		final org.l2jmobius.gameserver.model.actor.holders.player.SubClassHolder held = phantom.getSubClasses().get(1);
		final boolean subMatches = (subClassId > 0) && (held != null) && ((held.getId() == subClassId) || isLivingClassAncestor(held.getId(), subClassId));
		if (phantom.isSubClassActive() && (!onSub || !subMatches || (phantom.getBaseClass() != mainClassId)))
		{
			phantom.setActiveClass(0);
		}
		if (!phantom.isSubClassActive())
		{
			applyLivingClass(phantom, mainClassId); // a character made while its row played the subclass gets the main class as its base
		}
		if ((subClassId > 0) && !subMatches)
		{
			if (held != null)
			{
				phantom.modifySubClass(1, subClassId); // a stale subclass (another bot's pick before the row tracked it): replaced
			}
			else
			{
				phantom.addSubClass(subClassId, 1);
			}
		}
		if (onSub && (phantom.getSubClasses().get(1) != null) && !phantom.isSubClassActive())
		{
			phantom.setActiveClass(1);
		}
		return phantom.getClassIndex() == (onSub ? 1 : 0);
	}

	/**
	 * A live Living Population bot changed between its main class and its subclass (in town, at the village master): the character switches (livingSubclass)
	 * and is brought to the row's level, skills and gear for that class.
	 * @return whether the character is on the row's class now
	 */
	public boolean livingSwitchClass(Player phantom, int mainClassId, int subClassId, boolean onSub, int level, long expIntoLevel, long sp, Map<Integer, Integer> skills, List<Integer> gear, Map<Integer, Integer> enchants)
	{
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		if (data != null)
		{
			_mgr.unparkHunterPlaystyle(phantom, data);
		}
		final boolean switched = livingSubclass(phantom, mainClassId, subClassId, onSub);
		if (switched)
		{
			final long target = ExperienceData.getInstance().getExpForLevel(Math.max(1, level)) + Math.max(0L, expIntoLevel);
			if (target > phantom.getExp())
			{
				phantom.addExpAndSp(target - phantom.getExp(), 0); // the row played this class cold since the character last did
				// shortcut: the character's class is only ever brought UP to the row's level when played (stock never lowers a level); upgrade if a row can lose levels
			}
			applyLivingClass(phantom, onSub ? subClassId : mainClassId);
			if (skills != null)
			{
				applyLivingSkills(phantom, skills);
				phantom.setSp(Math.max(0L, sp));
			}
			else
			{
				_mgr.learnAllSkills(phantom);
			}
			if (gear != null)
			{
				livingWearGear(phantom, gear, enchants);
			}
			phantom.setCurrentHpMp(phantom.getMaxHp(), phantom.getMaxMp());
			phantom.setCurrentCp(phantom.getMaxCp());
		}
		_mgr.registerAutoSkills(phantom);
		if (data != null)
		{
			if (switched && !data.role.isBuddy())
			{
				// A subclass may be of another line (a fighter's Prophet): fight as the class it plays now, with that class's own rotation.
				final PlayerClass now = PlayerClass.getPlayerClass(onSub ? subClassId : mainClassId);
				data.mage = (now != null) && now.isMage();
				if (data.mage)
				{
					phantom.getAutoUseSettings().getAutoActions().remove(AUTO_ATTACK_ACTION);
				}
				else if (!phantom.getAutoUseSettings().getAutoActions().contains(AUTO_ATTACK_ACTION))
				{
					phantom.getAutoUseSettings().getAutoActions().add(AUTO_ATTACK_ACTION);
				}
				data.play = null; // re-resolved for the new class when parked again
			}
			_mgr.parkHunterPlaystyle(phantom, data);
		}
		showLivingLook(phantom);
		return switched;
	}

	/** @return whether {@code ancestor} is {@code classId} or a class it came from */
	private static boolean isLivingClassAncestor(int ancestor, int classId)
	{
		PlayerClass current = PlayerClass.getPlayerClass(classId);
		while (current != null)
		{
			if (current.getId() == ancestor)
			{
				return true;
			}
			current = current.getParent();
		}
		return false;
	}

	/**
	 * Changes a live Living Population bot's class after its cold row changed class at a class master: the new class,
	 * its skills, and its combat rotation (the playstyle is re-parked for the new class).
	 * @param phantom the bot
	 * @param classId its new class
	 * @param skills the skills it has learned (skill id to level), or null to give it every skill of its level
	 */
	public void livingSetClass(Player phantom, int classId, Map<Integer, Integer> skills)
	{
		if ((phantom == null) || (PlayerClass.getPlayerClass(classId) == null) || (phantom.getPlayerClass().getId() == classId))
		{
			return;
		}
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		if (data != null)
		{
			_mgr.unparkHunterPlaystyle(phantom, data);
		}
		applyLivingClass(phantom, classId);
		if (skills != null)
		{
			applyLivingSkills(phantom, skills);
		}
		else
		{
			_mgr.learnAllSkills(phantom);
		}
		_mgr.registerAutoSkills(phantom);
		if (data != null)
		{
			_mgr.parkHunterPlaystyle(phantom, data);
		}
		showLivingLook(phantom);
	}

	/**
	 * Brings a live Living Population bot's skills and SP in line with its row after it learned at its trainer: the new
	 * skills, and its combat rotation (the playstyle is re-parked so it picks up new skills).
	 * @param phantom the bot
	 * @param skills the skills it has learned (skill id to level)
	 * @param sp its SP
	 */
	public void livingSyncSkills(Player phantom, Map<Integer, Integer> skills, long sp)
	{
		if ((phantom == null) || (skills == null))
		{
			return;
		}
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		if (data != null)
		{
			_mgr.unparkHunterPlaystyle(phantom, data);
		}
		applyLivingSkills(phantom, skills);
		phantom.setSp(Math.max(0L, sp));
		_mgr.registerAutoSkills(phantom);
		if (data != null)
		{
			_mgr.parkHunterPlaystyle(phantom, data);
		}
		showLivingLook(phantom);
	}

	/**
	 * Brings a live Living Population bot's hennas in line with its row: symbols that are not in the row come off (Player.removeHenna, as the server
	 * does), and the row's missing ones go on (Player.addHenna). The row has paid the dyes and the fee in adena, so no dye items or fee are taken here.
	 * @param phantom the bot
	 * @param dyeIds the symbol ids its row says it wears
	 */
	public void livingSyncHennas(Player phantom, List<Integer> dyeIds)
	{
		if ((phantom == null) || (dyeIds == null))
		{
			return;
		}
		final List<Integer> wanted = new ArrayList<>(dyeIds);
		for (int slot = 1; slot <= 3; slot++)
		{
			final Henna worn = phantom.getHenna(slot);
			// The cancel fee Player.removeHenna takes from the live purse is the one charge: the row paid it too, and the single net charge
			// relies on livingSyncSupplies forcing the live purse to the row's right after this sync.
			if ((worn != null) && !wanted.remove(Integer.valueOf(worn.getDyeId())))
			{
				phantom.removeHenna(slot);
			}
		}
		for (int dyeId : wanted)
		{
			final Henna henna = HennaData.getInstance().getHenna(dyeId);
			// shortcut: a dye its class may not wear, or with no free slot, is skipped with a log line and the next capture overwrites the row; upgrade by refunding the row's adena.
			if ((henna == null) || !henna.isAllowedClass(phantom.getPlayerClass()) || !phantom.canWearHenna(henna))
			{
				LOGGER.warning("LivingPopulation: " + phantom.getName() + " (class " + phantom.getPlayerClass().getId() + ") can not wear the dye " + dyeId + " its row names; skipped.");
				continue;
			}
			if (!phantom.addHenna(henna))
			{
				LOGGER.warning("LivingPopulation: " + phantom.getName() + " has no free henna slot for the dye " + dyeId + " its row names; skipped.");
				break;
			}
		}
		// Player.removeHenna (also at a class change) hands the dye items back, but the row already dropped them and was paid nothing for them:
		// destroy them all, or the live bot sells them for adena from nothing. Dye items are vendor-priced, so the sweep matters.
		final Set<Integer> dyeItems = new HashSet<>();
		for (PlayerClass playerClass : PlayerClass.values())
		{
			for (Henna henna : HennaData.getInstance().getHennaList(playerClass))
			{
				dyeItems.add(henna.getDyeItemId());
			}
		}
		for (int itemId : dyeItems)
		{
			if (phantom.getInventory().getItemByItemId(itemId) != null)
			{
				phantom.getInventory().destroyItemByItemId(ItemProcessType.DESTROY, itemId, Integer.MAX_VALUE, phantom, null);
			}
		}
	}

	/** @return the symbol ids a live Living Population bot wears, in slot order */
	public List<Integer> livingHennasOf(Player phantom)
	{
		final List<Integer> ids = new ArrayList<>();
		for (int slot = 1; slot <= 3; slot++)
		{
			final Henna henna = phantom.getHenna(slot);
			if (henna != null)
			{
				ids.add(henna.getDyeId());
			}
		}
		return ids;
	}

	/**
	 * Gives a Living Population character exactly the class skills its row has learned: skills of its class tree it has
	 * not learned are removed, and each learned skill is set to its learned level. Skills outside its class tree (item
	 * skills and the like) are left alone.
	 * @param phantom the character
	 * @param skills the skills it has learned (skill id to level)
	 */
	private static void applyLivingSkills(Player phantom, Map<Integer, Integer> skills)
	{
		final Set<Integer> tree = new HashSet<>();
		for (SkillLearn learn : SkillTreeData.getInstance().getCompleteClassSkillTree(phantom.getPlayerClass()).values())
		{
			tree.add(learn.getSkillId());
		}
		for (Skill skill : new ArrayList<>(phantom.getAllSkills()))
		{
			if (tree.contains(skill.getId()) && (skills.getOrDefault(skill.getId(), 0) <= 0))
			{
				phantom.removeSkill(skill, true, true);
			}
		}
		for (Map.Entry<Integer, Integer> learned : skills.entrySet())
		{
			if (phantom.getSkillLevel(learned.getKey()) != learned.getValue())
			{
				final Skill skill = SkillData.getInstance().getSkill(learned.getKey(), learned.getValue());
				if (skill != null)
				{
					phantom.addSkill(skill, true);
				}
			}
		}
	}

	/** Grants (and equips) the class's newbie starter items, exactly as character creation does. */
	void equipNewbieStarter(Player phantom)
	{
		final Collection<InitialEquipment> starter = InitialEquipmentData.getInstance().getClassEquipment(phantom.getPlayerClass());
		if (starter == null)
		{
			return;
		}
		for (InitialEquipment equipment : starter)
		{
			final Item item = phantom.getInventory().addItem(ItemProcessType.REWARD, equipment.getId(), equipment.getCount(), phantom, null);
			if ((item != null) && item.isEquipable() && equipment.isEquipped())
			{
				phantom.getInventory().equipItem(item);
			}
		}
	}

	/**
	 * Stocks a Living Population bot with exactly the consumables it owns (from its row), not the fabricated field-phantom
	 * amounts. Zero soulshots means it fires none until it restocks. Arrows are given a functional stock when it wields a
	 * bow, since a bow cannot fire without ammunition (arrows are not row-tracked yet).
	 * @param phantom the bot
	 * @param weapon its equipped weapon (fixes the shot grade), may be null
	 * @param mage whether it uses spiritshots
	 * @param soulshots how many shots to seed
	 * @param potions how many of each healing potion to seed, in {@link PhantomManager#LIVING_POTION_IDS} order
	 * @param arrowId the arrows it carries (0 for none)
	 * @param arrows how many arrows to seed: its own stock, never a free one
	 * @param escapes how many Scrolls of Escape to seed
	 */
	private void stockLivingConsumables(Player phantom, ItemTemplate weapon, boolean mage, long soulshots, long[] potions, int arrowId, long arrows, long escapes)
	{
		if ((weapon != null) && (soulshots > 0))
		{
			// The shot follows the weapon, as in capture and sync: a mystic with a non-magic weapon was stocked spiritshots,
			// read back as 0 soulshots, and went to town for shots as soon as it went hot (FPC-312).
			final boolean magic = (weapon instanceof Weapon) ? ((Weapon) weapon).isMagicWeapon() : mage;
			final int shotId = livingShotIdFor(phantom, weapon.getCrystalType(), magic);
			// A hoard from before the stock cap is trimmed to it, so the live character is never overweight (FPC-310).
			phantom.getInventory().addItem(ItemProcessType.REWARD, shotId, (int) Math.min(SupplyPlanner.SOULSHOT_MAX_STOCK, soulshots), phantom, null);
			phantom.addAutoSoulShot(shotId);
		}
		if ((arrowId > 0) && (arrows > 0))
		{
			// The arrows it bought, as many as its row holds: an archer that ran out goes to town for more (FPC-310 capped
			// the old free stack; there is none now).
			phantom.getInventory().addItem(ItemProcessType.REWARD, arrowId, (int) Math.min(Integer.MAX_VALUE, arrows), phantom, null);
		}
		for (int i = 0; (potions != null) && (i < Math.min(potions.length, LIVING_POTION_IDS.length)); i++)
		{
			if (potions[i] > 0)
			{
				phantom.getInventory().addItem(ItemProcessType.REWARD, LIVING_POTION_IDS[i], (int) Math.min(Integer.MAX_VALUE, potions[i]), phantom, null);
			}
		}
		livingPickPotion(phantom);
		if (escapes > 0)
		{
			phantom.getInventory().addItem(ItemProcessType.REWARD, LIVING_ESCAPE_ID, (int) Math.min(Integer.MAX_VALUE, escapes), phantom, null);
		}
	}

	/**
	 * Reads a hot Living Population bot's remaining consumables so the handoff can capture them back to the cold row.
	 * @param phantom the hot character
	 * @return [remaining soulshots/spiritshots, remaining healing potions of every kind summed, remaining Scrolls of
	 *         Escape, then each healing potion in {@link PhantomManager#LIVING_POTION_IDS} order, then the matching arrow id
	 *         and how many (0 and 0 for none), then the equipped weapon's shot item id]
	 */
	public long[] captureLivingConsumables(Player phantom)
	{
		long shots = 0;
		final Weapon weapon = phantom.getActiveWeaponItem();
		if (weapon != null)
		{
			final int shotId = livingShotIdFor(phantom, weapon.getCrystalType(), weapon.isMagicWeapon());
			shots = Math.max(0L, phantom.getInventory().getInventoryItemCount(shotId, -1) - listedInLivingStore(phantom, shotId)); // units listed in its store are the row's loot, not its supply
		}
		long potions = 0;
		final long[] kinds = new long[LIVING_POTION_IDS.length];
		for (int i = 0; i < LIVING_POTION_IDS.length; i++)
		{
			kinds[i] = Math.max(0L, phantom.getInventory().getInventoryItemCount(LIVING_POTION_IDS[i], -1) - listedInLivingStore(phantom, LIVING_POTION_IDS[i]));
			potions += kinds[i];
		}
		final long escapes = Math.max(0L, phantom.getInventory().getInventoryItemCount(LIVING_ESCAPE_ID, -1) - listedInLivingStore(phantom, LIVING_ESCAPE_ID));
		int arrowId = 0;
		long arrows = 0;
		for (Item item : phantom.getInventory().getItems())
		{
			if ((item != null) && (item.getItemType() == EtcItemType.ARROW) && isLivingSupply(phantom, item) && (item.getCount() > arrows))
			{
				arrowId = item.getId();
				arrows = Math.max(0L, item.getCount() - listedInLivingStore(phantom, item.getId()));
			}
		}
		final long[] result = new long[6 + kinds.length];
		result[0] = shots;
		result[1] = potions;
		result[2] = escapes;
		System.arraycopy(kinds, 0, result, 3, kinds.length);
		result[3 + kinds.length] = arrowId;
		result[4 + kinds.length] = arrows;
		result[5 + kinds.length] = (weapon == null) ? 0 : livingShotIdFor(phantom, weapon.getCrystalType(), weapon.isMagicWeapon());
		return result;
	}

	/**
	 * Hands a Living Population bot to (or back from) its module-driven travel and town life. Idle stops the auto-hunt and
	 * every hunter tick leaves the character alone, so the module can walk it, cast its Scroll of Escape or sit it down.
	 * Leaving idle stands it up and resumes the normal auto-hunt. Game thread only.
	 * @param phantom the hot character
	 * @param idle whether the module drives it
	 * @return {@code false} when the character is not a tracked phantom
	 */
	public boolean setLivingIdle(Player phantom, boolean idle)
	{
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		if (data == null)
		{
			return false;
		}
		if (data.livingIdle == idle)
		{
			return true;
		}
		data.livingIdle = idle;
		if (idle)
		{
			data.restWalkUntil = 0; // a walk to its rest point ends with the hunt
			data.resting = false;
			data.dispersing = false;
			data.huntPauseUntil = 0;
			data.idleTargetTicks = 0;
			data.claimedOid = 0;
			if (phantom.isAutoPlaying())
			{
				AutoPlayTaskManager.getInstance().stopAutoPlay(phantom);
			}
			AutoUseTaskManager.getInstance().stopAutoUseTask(phantom);
			phantom.abortAttack();
			phantom.setTarget(null);
			phantom.getAI().setIntention(Intention.IDLE);
		}
		else
		{
			if (phantom.isSitting())
			{
				phantom.standUp();
			}
			data.dormant = false; // it hunts again from here; the next tick parks it if no player is near
			data.home = new Location(phantom.getX(), phantom.getY(), phantom.getZ()); // hunt, roam and revive around here now
			phantom.setRunning();
			_mgr.enableAutoHunt(phantom, data.mage, data);
		}
		return true;
	}

	/**
	 * @param phantom a hot Living Population character
	 * @return whether it is fighting right now (in combat, casting, attacking, or engaged in PvP), so the module should
	 *         not pull it away mid-fight
	 */
	public boolean isLivingEngaged(Player phantom)
	{
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		return phantom.isInCombat() || phantom.isCastingNow() || phantom.isAttackingNow() || ((data != null) && (data.pvpTargetOid != 0));
	}

	/**
	 * @param phantom a character
	 * @return whether it holds a bow but carries no arrows that bow can fire, so it cannot auto attack and only casts
	 *         (FPC-385)
	 */
	public static boolean isLivingOutOfArrows(Player phantom)
	{
		final Weapon weapon = phantom.getActiveWeaponItem();
		return (weapon != null) && (weapon.getItemType() == WeaponType.BOW) && (phantom.getInventory().findArrowForBow(weapon) == null);
	}

	/**
	 * @param phantom a character
	 * @return whether a live monster is going for it right now (its target, while in combat), so walking off or resting
	 *         would only drag the fight along. Unlike being in combat, this ends the moment the last attacker dies.
	 */
	public static boolean isLivingUnderAttack(Player phantom)
	{
		for (Monster monster : World.getInstance().getVisibleObjectsInRange(phantom, Monster.class, LIVING_ATTACKER_RANGE))
		{
			if (!monster.isDead() && monster.isInCombat() && (monster.getTarget() == phantom))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Marks a dead Living Population character as the module's to revive (in a town, like a player), so the ad-hoc revive
	 * in place leaves it alone. Cleared by {@link #livingRevive}.
	 * @param phantom the dead character
	 */
	public void claimLivingDeath(Player phantom)
	{
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		if (data != null)
		{
			if (!data.livingDeathClaimed && !data.autopilot)
			{
				final org.l2jmobius.gameserver.model.WorldObject target = phantom.getTarget();
				org.l2jmobius.gameserver.livingpop.HotDecisionLog.note(phantom.getName(), phantom.getLevel(), org.l2jmobius.gameserver.livingpop.HotDecisionLog.Event.DEATH, ((target instanceof Monster) ? "fighting " + target.getName() : "") + PhantomHunterV2.finishLearning(phantom, data, 0));
			}
			data.livingDeathClaimed = true;
		}
	}

	/**
	 * Brings a dead Living Population character back to its feet at a town point, as a player does with "to village".
	 * The experience loss already happened at death (the game's own penalty). Game thread.
	 * @param phantom the dead character
	 * @param x where it stands up
	 * @param y where it stands up
	 * @param z where it stands up
	 */
	public void livingRevive(Player phantom, int x, int y, int z)
	{
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		phantom.doRevive();
		livingTeleport(phantom, x, y, z);
		org.l2jmobius.gameserver.livingpop.LivingWater.clearStale(phantom); // it may have drowned with the flag stuck on (FPC-729)
		phantom.setRunning();
		if (data != null)
		{
			data.deadSince = 0;
			data.resting = false;
			data.livingDeathClaimed = false;
		}
	}

	/**
	 * @param phantom a Living Population character
	 * @return the HP percent its potions kick in at: low once it has a heal of its own (the heal comes first), the usual
	 *         level otherwise
	 */
	static int livingPotionPercent(Player phantom)
	{
		return (bestLivingSelfHeal(phantom, false) != null) ? LIVING_HEALER_POTION_PERCENT : HP_POTION_PERCENT;
	}

	/**
	 * The strongest heal this character knows that it can put on itself (Self Heal, Heal, Battle Heal and the like).
	 * @param phantom the character
	 * @param usableNow also require it off cooldown, affordable in MP and in reagents
	 * @return the heal, or {@code null}
	 */
	static Skill bestLivingSelfHeal(Player phantom, boolean usableNow)
	{
		Skill best = null;
		for (Skill skill : phantom.getAllSkills())
		{
			if ((skill == null) || skill.isPassive() || skill.isToggle() || skill.isDebuff() || !skill.hasEffectType(EffectType.HEAL))
			{
				continue;
			}
			final TargetType target = skill.getTargetType();
			if ((target != TargetType.SELF) && (target != TargetType.ONE) && (target != TargetType.PARTY))
			{
				continue; // a heal it cannot aim at itself
			}
			if (usableNow)
			{
				if (phantom.isSkillDisabled(skill) || (phantom.getCurrentMp() < skill.getMpConsume()))
				{
					continue;
				}
				if ((skill.getItemConsumeId() > 0) && (phantom.getInventory().getInventoryItemCount(skill.getItemConsumeId(), -1) < skill.getItemConsumeCount()))
				{
					continue;
				}
			}
			if ((best == null) || (skill.getMagicLevel() > best.getMagicLevel()))
			{
				best = skill;
			}
		}
		return best;
	}

	/**
	 * Living Population bots heal themselves like players: below {@link PhantomManager#LIVING_SELF_HEAL_PERCENT} HP a bot that knows a
	 * heal it can put on itself casts it, in a fight or out of one. Potions stay the backup (they kick in lower).
	 */
	void livingSelfHeal()
	{
		for (PhantomData data : _mgr._phantoms.values())
		{
			if ((data.livingBotId == 0) || data.recruited || data.olympian || data.role.isBuddy())
			{
				continue;
			}
			final Player phantom = data.player;
			try
			{
				if (!phantom.isDead())
				{
					org.l2jmobius.gameserver.livingpop.LivingWater.clearStale(phantom); // a water flag left on dry land drowns it in town (FPC-729)
				}
				if (!phantom.isDead() && !data.autopilot) // an autopilot drinks the potion its player set
				{
					livingPickPotion(phantom); // every second: the strongest potion once monsters hit it, the smallest again after (FPC-711)
					notePotionsDrunk(phantom, data);
				}
				if (phantom.isDead() || phantom.isCastingNow() || phantom.isSitting() || phantom.isAllSkillsDisabled() || phantom.isStunned() || phantom.isSleeping() || phantom.isParalyzed())
				{
					continue;
				}
				if (PhantomHunterV2.on(data) && ((System.currentTimeMillis() - data.v2PricedAt) < 1_500L))
				{
					continue; // V2 priced its heal this second (FPC-714); when it could not (no book yet, not hunting) the Classic heal stays (FPC-716)
				}
				if (phantom.getCurrentHpPercent() >= LIVING_SELF_HEAL_PERCENT)
				{
					continue;
				}
				final Skill heal = bestLivingSelfHeal(phantom, true);
				if (heal == null)
				{
					continue;
				}
				if (heal.getTargetType() == TargetType.ONE)
				{
					phantom.setTarget(phantom); // the hunt picks its monster back up after the cast
				}
				phantom.doCast(heal);
				HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.HEAL, heal.getName() + " at " + Math.round(phantom.getCurrentHpPercent()) + "% HP" + (phantom.isInCombat() ? " in a fight" : ""));
			}
			catch (Exception e)
			{
				LOGGER.warning(_mgr.getClass().getSimpleName() + ": Living self heal error for " + phantom.getName() + ": " + e.getMessage());
			}
		}
		countHuntingSecond();
	}

	/** One second of the hot hunters for the hot hunting log, in both hunts, so they compare per active bot hour (FPC-714). */
	private void countHuntingSecond()
	{
		int hunting = 0;
		int resting = 0;
		int fighting = 0;
		int looting = 0;
		int walking = 0;
		int standing = 0;
		for (PhantomData data : _mgr._phantoms.values())
		{
			final Player phantom = data.player;
			if ((data.livingBotId == 0) || data.autopilot || data.recruited || data.olympian || data.role.isBuddy() || (phantom == null) || phantom.isDead() || data.dormant || data.dispersing || data.livingIdle || phantom.isInsideZone(ZoneId.PEACE))
			{
				continue;
			}
			hunting++;
			PhantomHunterV2.trackLearning(phantom, data); // FPC-720: the HP the fight it measures costs
			PhantomHunterV2.trackDrain(phantom, data); // FPC-721: the HP it is really losing
			if (phantom.isSitting())
			{
				resting++;
			}
			else if ((phantom.getTarget() instanceof Monster) && !((Monster) phantom.getTarget()).isDead())
			{
				fighting++;
			}
			else if (data.huntPauseUntil > 0)
			{
				looting++; // its loot window after a kill (FPC-720: the first live log counted it as nothing to fight)
			}
			else if (phantom.isMoving())
			{
				walking++;
			}
			else
			{
				standing++;
			}
		}
		HotDecisionLog.second(hunting, resting, fighting, looting, walking, standing);
	}

	/**
	 * Runs a Living Population bot toward a point on the ground, going around buildings and walls the way a player's
	 * click-to-move does (the engine's pathfinding). The point is not cut short at the first obstacle, since that would
	 * hide the obstacle from the pathfinder and walk the bot into the wall. Game thread only.
	 * @param phantom the hot character
	 * @param x target x
	 * @param y target y
	 * @param z target z (snapped to the ground)
	 * @return {@code false} when the point cannot be reached (no straight line and no path), so the caller can try another
	 */
	public boolean livingMoveTo(Player phantom, int x, int y, int z)
	{
		if (phantom.isSitting())
		{
			phantom.standUp();
			return true; // the stand-up animation must finish before it can move; the next module tick moves it
		}
		final int tz = GeoEngine.getInstance().getHeight(x, y, z);
		final boolean direct = GeoEngine.getInstance().canMoveToTarget(phantom.getX(), phantom.getY(), phantom.getZ(), x, y, tz, phantom.getInstanceId());
		if (!direct)
		{
			final List<GeoLocation> path = PathFinding.getInstance().findPath(phantom.getX(), phantom.getY(), phantom.getZ(), x, y, tz, phantom.getInstanceId(), true);
			if ((path == null) || (path.size() < 2))
			{
				return false;
			}
		}
		phantom.setRunning();
		phantom.getAI().setIntention(Intention.MOVE_TO, new Location(x, y, tz));
		return true;
	}

	/**
	 * Sits a Living Population bot down (AFK in town) or stands it up. Game thread only.
	 * @param phantom the hot character
	 * @param sit whether to sit
	 */
	public void livingSit(Player phantom, boolean sit)
	{
		if (sit && !phantom.isSitting())
		{
			phantom.getAI().setIntention(Intention.IDLE);
			phantom.abortCast();
			phantom.sitDown(false);
		}
		else if (!sit && phantom.isSitting())
		{
			phantom.standUp();
		}
	}

	/**
	 * Uses one Scroll of Escape the way a player does: the bot stops, the scroll is consumed and the familiar escape cast
	 * plays for everyone around. The module teleports it to town when the cast time is up. Game thread only.
	 * @param phantom the hot character
	 * @param castMs how long the cast lasts
	 */
	public void livingCastEscape(Player phantom, int castMs)
	{
		if (phantom.isSitting())
		{
			phantom.standUp();
		}
		phantom.abortAttack();
		phantom.setTarget(null);
		phantom.getAI().setIntention(Intention.IDLE);
		phantom.stopMove(null);
		if (phantom.getInventory().getInventoryItemCount(LIVING_ESCAPE_ID, -1) > 0)
		{
			phantom.getInventory().destroyItemByItemId(ItemProcessType.DESTROY, LIVING_ESCAPE_ID, 1, phantom, null);
		}
		phantom.broadcastPacket(new MagicSkillUse(phantom, phantom, LIVING_ESCAPE_SKILL_ID, 1, Math.max(0, castMs), 0));
	}

	/**
	 * Asks the Newbie Guide standing at a point for its support magic, through the server's own {@code supportmagic} bypass, so the
	 * server casts the real buffs on the character (its level window, class rules and durations apply). Game thread only.
	 * @param phantom the hot character, standing near the guide
	 * @param guideX the guide's spawn x
	 * @param guideY the guide's spawn y
	 * @return whether a guide was found and the bypass ran
	 */
	public boolean livingNewbieBuffs(Player phantom, int guideX, int guideY)
	{
		final IBypassHandler handler = BypassHandler.getInstance().getHandler("supportmagic");
		Npc guide = null;
		double best = 100.0; // the guide stands on its spawn point
		for (Npc npc : World.getInstance().getVisibleObjectsInRange(phantom, Npc.class, 600))
		{
			final double distance = Math.hypot(npc.getX() - guideX, npc.getY() - guideY);
			if (distance < best)
			{
				best = distance;
				guide = npc;
			}
		}
		if ((handler == null) || (guide == null))
		{
			return false;
		}
		return handler.onCommand("supportmagic", phantom, guide); // false when the bypass refuses it (a cursed weapon, not a newbie)
	}

	/**
	 * Puts the Newbie Helper's buffs a cold bot still has on its live body, for the time they have left, so they carry over from cold to hot
	 * (capture reads them back with {@link #livingNewbieBuffLeft}). Game thread only.
	 * Life Cubic for Beginners (4338) is summoned through its own skill and given the time left (Cubic.setTimeLeft).
	 * @param phantom its live body
	 * @param skillIds the buffs it has (level 1, as the guide casts them)
	 * @param leftMs how long they still last
	 */
	public void livingApplyNewbieBuffs(Player phantom, int[] skillIds, long leftMs)
	{
		final int seconds = (int) Math.min(Integer.MAX_VALUE, leftMs / 1000L);
		if (seconds <= 0)
		{
			return;
		}
		for (int id : skillIds)
		{
			final Skill skill = SkillData.getInstance().getSkill(id, 1);
			if (skill == null)
			{
				continue;
			}
			if (id == 4338)
			{
				if (phantom.getCubicById(org.l2jmobius.gameserver.model.actor.instance.Cubic.LIFE_CUBIC) == null)
				{
					skill.applyEffects(phantom, phantom); // SummonCubic: the Life Cubic for Beginners, then the time it has left
					final org.l2jmobius.gameserver.model.actor.instance.Cubic cubic = phantom.getCubicById(org.l2jmobius.gameserver.model.actor.instance.Cubic.LIFE_CUBIC);
					if (cubic != null)
					{
						cubic.setTimeLeft(leftMs);
					}
				}
				continue;
			}
			skill.applyEffects(phantom, phantom, false, seconds);
		}
	}

	/**
	 * @param phantom the hot character
	 * @return how long the Newbie Helper's longest buff on it (Wind Walk 4322 or Shield 4323) has left, in ms, or 0 when it has neither
	 */
	public long livingNewbieBuffLeft(Player phantom)
	{
		long left = 0L;
		for (int id : new int[] {4322, 4323})
		{
			final BuffInfo info = phantom.getEffectList().getBuffInfoBySkillId(id);
			if (info != null)
			{
				left = Math.max(left, Math.max(0, info.getTime()) * 1000L);
			}
		}
		return left;
	}

	/**
	 * Teleports a Living Population bot (Scroll of Escape arrival, or a gatekeeper). Game thread only.
	 * @param phantom the hot character
	 * @param x target x
	 * @param y target y
	 * @param z target z
	 */
	public void livingTeleport(Player phantom, int x, int y, int z)
	{
		if (phantom.isSitting())
		{
			phantom.standUp();
		}
		phantom.setIn7sDungeon(false); // a dungeon arrival sets it again
		phantom.getAI().setIntention(Intention.IDLE);
		phantom.teleToLocation(x, y, GeoEngine.getInstance().getHeight(x, y, z));
		// A clientless character stays removed from the world until this runs: stock teleToLocation only finishes the
		// teleport for a detached client. Without it the handoff found no body and sent the bot back to cold (FPC-308).
		// An autopilot has a real client, which finishes the teleport itself once it has loaded.
		if (!_mgr.isAutopilot(phantom))
		{
			phantom.onTeleported();
		}
		showLivingLook(phantom);
	}

	/**
	 * Brings a hot Living Population bot's purse, gear and consumables in line with its row after the module decided a
	 * purchase or paid a fee (the row is the source of truth). Counts are SET, not added. A gear upgrade swaps the whole
	 * visible set for the new tier. Game thread only.
	 * @param phantom the hot character
	 * @param adena the row's adena
	 * @param gearLevel the gear level its owned tier corresponds to (0 keeps the newbie starter)
	 * @param regear whether its gear tier changed and the visible set must be replaced
	 * @param soulshots the row's soulshots (or spiritshots)
	 * @param potions the row's healing potions of each kind, in {@link PhantomManager#LIVING_POTION_IDS} order
	 * @param arrowId the row's arrows (0 for none)
	 * @param arrows how many arrows the row holds
	 * @param escapes the row's Scrolls of Escape
	 */
	public void livingSyncSupplies(Player phantom, long adena, int gearLevel, boolean regear, long soulshots, long[] potions, int arrowId, long arrows, long escapes)
	{
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		final boolean mage = phantom.getPlayerClass().isMage();
		if (regear && (gearLevel > 0))
		{
			for (Item item : new ArrayList<>(phantom.getInventory().getItems()))
			{
				if (item.isEquipped() && !CursedWeaponsManager.getInstance().isCursed(item.getId()))
				{
					phantom.getInventory().unEquipItemInSlot(item.getLocationSlot());
					phantom.getInventory().destroyItem(ItemProcessType.DESTROY, item, phantom, null);
				}
			}
			buildGear();
			_mgr.equipGear(phantom, gearLevel, mage, roleForClass(phantom.getPlayerClass()), 0);
			holdCursed(phantom);
		}

		final int currentAdena = phantom.getAdena();
		final int targetAdena = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, adena));
		if (targetAdena > currentAdena)
		{
			phantom.addAdena(ItemProcessType.REWARD, targetAdena - currentAdena, null, false);
		}
		else if (targetAdena < currentAdena)
		{
			phantom.reduceAdena(ItemProcessType.REWARD, currentAdena - targetAdena, null, false);
		}

		// Bag capture already saved unused grades; remove their live copies after town shopping.
		final Weapon weapon = phantom.getActiveWeaponItem();
		final int shotId = (weapon == null) ? 0 : livingShotIdFor(phantom, weapon.getCrystalType(), weapon.isMagicWeapon());
		for (CrystalType grade : CrystalType.values())
		{
			for (int id : new int[]
			{
				soulshotIdFor(grade),
				spiritshotIdFor(grade),
				blessedSpiritshotIdFor(grade)
			})
			{
				if ((id > 0) && (id != shotId))
				{
					phantom.removeAutoSoulShot(id);
					if ((data == null) || !data.autopilot) // an autopilot's other grades are the player's own: left alone
					{
						setLivingItemCount(phantom, id, 0);
					}
				}
			}
		}
		if (shotId > 0)
		{
			setLivingItemCount(phantom, shotId, soulshots);
			if (soulshots > 0)
			{
				phantom.addAutoSoulShot(shotId);
			}
		}

		// Potions: each kind the row holds (it keeps drinking the smaller ones it bought earlier).
		for (int i = 0; i < LIVING_POTION_IDS.length; i++)
		{
			setLivingItemCount(phantom, LIVING_POTION_IDS[i], ((potions != null) && (i < potions.length)) ? potions[i] : 0L);
		}
		livingPickPotion(phantom);
		// Bag capture already saved other grades, or the row sold its previous stack.
		final List<Integer> otherArrows = new ArrayList<>();
		for (Item item : phantom.getInventory().getItems())
		{
			if ((item != null) && (item.getItemType() == EtcItemType.ARROW) && (item.getId() != arrowId))
			{
				otherArrows.add(item.getId());
			}
		}
		for (int id : otherArrows)
		{
			if ((data == null) || !data.autopilot) // an autopilot's spare arrows are the player's own: left alone
			{
				setLivingItemCount(phantom, id, 0);
			}
		}
		if (arrowId > 0)
		{
			setLivingItemCount(phantom, arrowId, arrows);
		}
		setLivingItemCount(phantom, LIVING_ESCAPE_ID, escapes);

		if (regear)
		{
			showLivingLook(phantom);
			if (data != null)
			{
				_mgr.registerAutoSkills(phantom);
			}
		}
	}

	/**
	 * What a class wears, for a Living Population bot choosing gear piece by piece: the same weapon and armor families
	 * {@link PhantomManager#partyWeapon} and {@link PartyRole#armor} give a recruited phantom of that class.
	 * @param playerClass the class
	 * @return what it wears
	 */
	public static LivingGear.Fit livingFit(PlayerClass playerClass)
	{
		if (playerClass == null)
		{
			return new LivingGear.Fit(ArmorType.HEAVY.name(), Set.of(WeaponType.SWORD.name()), false, true, 0);
		}
		final PartyRole role = roleForClass(playerClass);
		final String armor = role.armor.name();
		if (playerClass.isMage())
		{
			// A nuker fights with a two-handed weapon; a healer or buffer with a one-handed one and a shield.
			final boolean nuker = role == PartyRole.NUKER;
			return new LivingGear.Fit(armor, Set.of(), true, !nuker, nuker ? 2 : 1);
		}
		switch (role)
		{
			case ARCHER:
			{
				return new LivingGear.Fit(armor, Set.of(WeaponType.BOW.name()), false, false, 0);
			}
			case DAGGER:
			{
				return new LivingGear.Fit(armor, Set.of(WeaponType.DAGGER.name()), false, false, 0);
			}
			case DANCER:
			{
				return new LivingGear.Fit(armor, Set.of(WeaponType.DUAL.name()), false, false, 0);
			}
			case MONK:
			{
				return new LivingGear.Fit(armor, Set.of(WeaponType.DUALFIST.name(), WeaponType.FIST.name()), false, false, 0);
			}
			case BOUNTY_HUNTER:
			{
				return new LivingGear.Fit(armor, Set.of(WeaponType.BLUNT.name()), false, false, 0);
			}
			case TANK:
			case SINGER:
			{
				return new LivingGear.Fit(armor, Set.of(WeaponType.SWORD.name()), false, true, 1);
			}
			case WARRIOR:
			{
				final String name = playerClass.name().toLowerCase();
				if (nameHas(name, "gladiator", "duelist"))
				{
					return new LivingGear.Fit(armor, Set.of(WeaponType.DUAL.name()), false, false, 0);
				}
				if (nameHas(name, "warlord", "dreadnought"))
				{
					return new LivingGear.Fit(armor, Set.of(WeaponType.POLE.name()), false, false, 0);
				}
				if (nameHas(name, "raider", "destroyer", "titan"))
				{
					return new LivingGear.Fit(armor, Set.of(WeaponType.SWORD.name()), false, false, 2);
				}
				if (playerClass.getRace() == Race.DWARF)
				{
					return new LivingGear.Fit(armor, Set.of(WeaponType.BLUNT.name()), false, true, 1);
				}
				return new LivingGear.Fit(armor, Set.of(WeaponType.SWORD.name()), false, true, 0);
			}
			default:
			{
				return new LivingGear.Fit(armor, Set.of(WeaponType.SWORD.name()), false, true, 0);
			}
		}
	}

	/**
	 * Makes a Living Population bot wear exactly these items: equipped gear that is not among them is taken off and
	 * destroyed (the module sold it or it was replaced), and pieces it does not wear yet are added and put on. A bow gets
	 * arrows of its grade and the shots follow the weapon's grade. Game thread only.
	 * @param phantom the bot
	 * @param gear the items it wears, weapon first
	 */
	public void livingWearGear(Player phantom, List<Integer> gear)
	{
		livingWearGear(phantom, gear, null);
	}

	/**
	 * As above, each piece at its enchant (item id to level; a piece not in the map is +0), or the enchants left as they are when null. Of an item
	 * id worn twice (a pair of rings) one copy is at the level and the other at +0, as the bot's row keeps it (ColdBot.keepEnchants): a copy
	 * already at the level keeps it.
	 * @param enchants the bot's enchants (ColdBot.getEnchants), or null
	 */
	public void livingWearGear(Player phantom, List<Integer> gear, Map<Integer, Integer> enchants)
	{
		final Weapon before = phantom.getActiveWeaponItem();
		final List<Integer> wanted = new ArrayList<>(gear);
		// A hero weapon is only worn by a hero (the inventory refuses it on anyone else): one asked for before the character is a hero would be made and left in the bag.
		wanted.removeIf(id -> ColdHeroes.isWeapon(id) && !phantom.isHero());
		for (Item stray : new ArrayList<>(phantom.getInventory().getItems()))
		{
			if (!stray.isEquipped() && ColdHeroes.isWeapon(stray.getId()))
			{
				phantom.getInventory().destroyItem(ItemProcessType.DESTROY, stray, phantom, null); // an unworn copy from an earlier refusal; a new one is made below when it is wanted
			}
		}
		wanted.removeIf(CursedWeaponsManager.getInstance()::isCursed); // the real one is equipped on load (equipHeld); one lost while cold must not come back as a copy
		final Set<Integer> atLevel = new HashSet<>(); // item ids a kept copy already wears at its level: that copy carries it (one copy per item id)
		if (enchants != null)
		{
			final List<Integer> kept = new ArrayList<>(wanted);
			final Set<Integer> looked = new HashSet<>();
			for (int slot : LIVING_GEAR_SLOTS)
			{
				final Item item = phantom.getInventory().getPaperdollItem(slot);
				if ((item != null) && looked.add(item.getObjectId()) && kept.remove(Integer.valueOf(item.getId())) && (item.getEnchantLevel() > 0) && (item.getEnchantLevel() == enchants.getOrDefault(item.getId(), 0)))
				{
					atLevel.add(item.getId());
				}
			}
		}
		final Set<Integer> carried = new HashSet<>(); // item ids whose enchanted copy is placed
		final Set<Integer> seen = new HashSet<>();
		for (int slot : LIVING_GEAR_SLOTS)
		{
			final Item item = phantom.getInventory().getPaperdollItem(slot);
			if ((item == null) || !((item.getTemplate() instanceof Weapon) || (item.getTemplate() instanceof Armor)) || !seen.add(item.getObjectId()))
			{
				continue; // empty, arrows, or the other half of a two-handed weapon or full-body armor
			}
			if (!wanted.remove(Integer.valueOf(item.getId())) && !CursedWeaponsManager.getInstance().isCursed(item.getId()))
			{
				phantom.getInventory().unEquipItemInSlot(slot);
				phantom.getInventory().destroyItem(ItemProcessType.DESTROY, item, phantom, null);
			}
			else if ((enchants != null) && !CursedWeaponsManager.getInstance().isCursed(item.getId()))
			{
				final int level = enchants.getOrDefault(item.getId(), 0);
				final int target = ((level > 0) && (!atLevel.contains(item.getId()) || (item.getEnchantLevel() == level)) && carried.add(item.getId())) ? level : 0;
				if (item.getEnchantLevel() != target)
				{
					// Its enchant changed while it was cold: off, enchanted, on again, so the stat bonuses follow (stock equip applies them).
					phantom.getInventory().unEquipItemInSlot(slot);
					item.setEnchantLevel(target);
					phantom.getInventory().equipItem(item);
				}
			}
		}
		for (int itemId : wanted)
		{
			final ItemTemplate template = ItemData.getInstance().getTemplate(itemId);
			if (canEquip(phantom, template) && !(phantom.isCursedWeaponEquipped() && (template instanceof Weapon)))
			{
				final int level = (enchants == null) ? 0 : enchants.getOrDefault(itemId, 0);
				_mgr.equip(phantom, template, ((level > 0) && carried.add(itemId)) ? level : 0); // a second copy comes at +0
			}
		}
		_mgr.livingWeaponChanged(phantom, before);
		showLivingLook(phantom);
	}

	/**
	 * Puts one new piece on a live Living Population bot for the l2admin Give item tool, by the game's own equip. When both earring (or
	 * ring) slots are worn, the piece in the chosen one is taken off first (the game would replace the left one otherwise); with one side
	 * free the game puts the new piece there and both stay worn. The game itself takes off what the new piece displaces (the old piece, a
	 * shield under a two-handed weapon, the legs under a full-body chest); those pieces stay in its bag, the same items with their enchant
	 * and augmentation, and reach the row's bag at its next look at its bag (livingReviewBag, BotSpares), as its own swaps do. Nothing is
	 * destroyed but the new piece when the game does not put it on: then the old pieces go back on. Game thread only, under the bot's lock.
	 * @param phantom the bot
	 * @param itemId the piece
	 * @param slot the slot the GM chose
	 * @param enchant the enchant level of the new piece, set before it is equipped (0 for none)
	 * @return null when it is worn, else why not (then nothing changed)
	 */
	public String livingGiveGear(Player phantom, int itemId, LivingGear.Slot slot, int enchant)
	{
		// Fishing or riding, its real weapon (and shield) are in the bag and come back on when it stops (livingStopFishing, livingDismount),
		// pushing the gift off again, and the rod in its hands would be taken for the worn weapon and destroyed.
		if (isLivingFishing(phantom))
		{
			return "it is fishing right now; give again in a moment";
		}
		if (isLivingMounted(phantom))
		{
			return "it is riding right now; give again in a moment";
		}
		final ItemTemplate template = ItemData.getInstance().getTemplate(itemId);
		if (!canEquip(phantom, template))
		{
			return "the game's own equip rules refuse it (race, class, level or a condition of the item)";
		}
		if (ColdHeroes.isWeapon(itemId) && !phantom.isHero())
		{
			return "only a hero wears a hero weapon";
		}
		if (CursedWeaponsManager.getInstance().isCursed(itemId) || (phantom.isCursedWeaponEquipped() && (template instanceof Weapon)))
		{
			return "a cursed weapon is in play (the item, or the one it bears)";
		}
		if (phantom.isInStoreMode())
		{
			return "it has a private store open, and the game equips nothing then; give again once it has closed it";
		}
		final Inventory inventory = phantom.getInventory();
		final Weapon before = phantom.getActiveWeaponItem();
		final List<Item> old = new ArrayList<>();
		final Set<Integer> seen = new HashSet<>();
		for (int paperdoll : LIVING_GEAR_SLOTS)
		{
			final Item item = inventory.getPaperdollItem(paperdoll);
			if ((item != null) && ((item.getTemplate() instanceof Weapon) || (item.getTemplate() instanceof Armor)) && seen.add(item.getObjectId()))
			{
				old.add(item);
			}
		}
		final int chosen = switch (slot)
		{
			case EAR1 -> Inventory.PAPERDOLL_REAR;
			case EAR2 -> Inventory.PAPERDOLL_LEAR;
			case RING1 -> Inventory.PAPERDOLL_RFINGER;
			case RING2 -> Inventory.PAPERDOLL_LFINGER;
			default -> -1;
		};
		final int partner = switch (slot)
		{
			case EAR1 -> Inventory.PAPERDOLL_LEAR;
			case EAR2 -> Inventory.PAPERDOLL_REAR;
			case RING1 -> Inventory.PAPERDOLL_LFINGER;
			case RING2 -> Inventory.PAPERDOLL_RFINGER;
			default -> -1;
		};
		if ((chosen >= 0) && (inventory.getPaperdollItem(chosen) != null) && (inventory.getPaperdollItem(partner) != null)) // both sides worn: free the chosen one; with one side free the game puts the new piece there and nothing is taken off
		{
			inventory.unEquipItemInSlot(chosen);
		}
		final Item given = inventory.addItem(ItemProcessType.REWARD, itemId, 1, phantom, null);
		if (given != null)
		{
			if (enchant > 0)
			{
				given.setEnchantLevel(enchant); // before equipping, so the enchant bonuses apply on equip
			}
			inventory.equipItem(given);
		}
		if ((given == null) || !given.isEquipped())
		{
			if (given != null)
			{
				inventory.destroyItem(ItemProcessType.DESTROY, given, phantom, null);
			}
			for (Item item : old)
			{
				if (!item.isEquipped() && (inventory.getItemByObjectId(item.getObjectId()) != null))
				{
					inventory.equipItem(item);
				}
			}
			return "the game did not put it on";
		}
		_mgr.livingWeaponChanged(phantom, before);
		showLivingLook(phantom);
		return null;
	}

	/**
	 * Puts the augmentation its row records on the weapon a live Living Population bot wears, as the server's refine does
	 * (the bonuses apply at once, as on an equip). Does nothing when the live weapon is not that weapon or is augmented
	 * already, so it can run every step. Game thread only.
	 * @param phantom the bot
	 * @param weaponId the weapon the augmentation was made on
	 * @param augmentId the augmentation id (0 for none)
	 * @return whether it was applied now
	 */
	public boolean livingAugment(Player phantom, int weaponId, int augmentId)
	{
		final Item weapon = phantom.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
		if ((augmentId == 0) || (weapon == null) || (weapon.getId() != weaponId) || weapon.isAugmented() || !(weapon.getTemplate() instanceof Weapon))
		{
			return false;
		}
		final Augmentation augmentation = new Augmentation(augmentId);
		// shortcut: setAugmentation writes item_attributes synchronously on the game thread, once per spawn; queue the DB write if it ever hitches
		if (!weapon.setAugmentation(augmentation))
		{
			return false;
		}
		augmentation.applyBonus(phantom);
		showLivingLook(phantom);
		return true;
	}

	/**
	 * @param phantom the bot
	 * @return the augmentation id on the weapon a live Living Population bot wears (0 when it has none)
	 */
	public int livingAugmentOf(Player phantom)
	{
		final Item weapon = phantom.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
		return ((weapon != null) && (weapon.getTemplate() instanceof Weapon) && weapon.isAugmented()) ? weapon.getAugmentation().getAugmentationId() : 0;
	}

	/**
	 * Shows a Living Population bot fishing: rod in hand, facing the water, the line out; it reels in and casts again
	 * now and then. The catch itself is the module's paper trip, there is no minigame. Game thread only.
	 * @param phantom the bot
	 * @param baitX where the bobber lands
	 * @param baitY where the bobber lands
	 * @param baitZ the water level there
	 * @param now the time
	 */
	public void livingFish(Player phantom, int baitX, int baitY, int baitZ, long now)
	{
		long[] state = _mgr._livingFishing.get(phantom.getObjectId());
		if (state == null)
		{
			final Item weapon = phantom.getActiveWeaponInstance();
			final Item shield = phantom.getSecondaryWeaponInstance();
			state = new long[]
			{
				(weapon == null) ? 0 : weapon.getObjectId(),
				0,
				(shield == null) ? 0 : shield.getObjectId()
			};
			_mgr._livingFishing.put(phantom.getObjectId(), state);
			phantom.setHeading(LocationUtil.calculateHeadingFrom(phantom.getX(), phantom.getY(), baitX, baitY));
			if (!phantom.isCursedWeaponEquipped())
			{
				final Item rod = phantom.getInventory().addItem(ItemProcessType.NONE, LIVING_FISHING_ROD_ID, 1, phantom, null);
				if (rod != null)
				{
					phantom.getInventory().equipItem(rod);
				}
			}
			showLivingLook(phantom);
		}
		if ((now - state[1]) >= LIVING_FISH_CAST_MS)
		{
			if (state[1] > 0)
			{
				phantom.broadcastPacket(new ExFishingEnd(Rnd.nextBoolean(), phantom));
			}
			phantom.broadcastPacket(new ExFishingStart(phantom, 1, baitX, baitY, baitZ, false));
			state[1] = now;
		}
	}

	/**
	 * Gets a Living Population bot onto its strider the way a player does, one step a tick: the Dragon Bugle calls the strider (SummonItems),
	 * then the server's own mount action rides it (Player.mountPlayer: not hungry, not in combat, standing, in reach). Riding takes the weapon
	 * and shield off (Player.mount), so they are remembered for {@link #livingDismount}. Game thread only.
	 * @param phantom the hot character
	 * @param now the time
	 * @return {@link PhantomManager#LIVING_MOUNTED}, {@link PhantomManager#LIVING_MOUNT_BUSY} (call again next tick) or {@link PhantomManager#LIVING_MOUNT_NO} (walk; no new try for a while)
	 */
	public int livingMount(Player phantom, long now)
	{
		if (phantom.isMounted())
		{
			return LIVING_MOUNTED;
		}
		final int id = phantom.getObjectId();
		final Long blocked = _mgr._livingMountBlocked.get(id);
		if ((blocked != null) && (now < blocked))
		{
			return LIVING_MOUNT_NO;
		}
		long[] state = _mgr._livingMounts.get(id);
		if (state == null)
		{
			final Item weapon = phantom.getActiveWeaponInstance();
			final Item shield = phantom.getSecondaryWeaponInstance();
			state = new long[]
			{
				(weapon == null) ? 0 : weapon.getObjectId(),
				0,
				(shield == null) ? 0 : shield.getObjectId(),
				now
			};
			_mgr._livingMounts.put(id, state);
		}
		final Summon summon = phantom.getSummon();
		final boolean ownStrider = (summon != null) && summon.isPet() && (MountType.findByNpcId(summon.getId()) == MountType.STRIDER);
		if (((now - state[3]) > LIVING_MOUNT_TRY_MS) || phantom.isDead() || phantom.isSitting() || phantom.isCursedWeaponEquipped() || isLivingUnderAttack(phantom))
		{
			livingDismount(phantom, now, false); // gives up: a strider called is put away, the hands are untouched
			return LIVING_MOUNT_NO;
		}
		if (((summon != null) && !ownStrider) || phantom.isInCombat() || phantom.isCastingNow())
		{
			return LIVING_MOUNT_BUSY; // its hunting pet is still out (livingTendPet puts it away while it walks), or it is still in combat: wait, up to the try limit
		}
		if (ownStrider)
		{
			phantom.mountPlayer(summon); // refuses a hungry, fighting or far strider and says nothing here
			if (phantom.isMounted())
			{
				LOGGER.info("LivingPopulation: " + phantom.getName() + " mounts its strider");
				return LIVING_MOUNTED;
			}
			if (summon.isInCombat() || summon.isRooted())
			{
				return LIVING_MOUNT_BUSY; // a passing refusal: try again until the limit
			}
			LOGGER.info("LivingPopulation: " + phantom.getName() + " could not mount its strider (hungry, too far or not standing); it walks");
			livingDismount(phantom, now, false);
			return LIVING_MOUNT_NO;
		}
		if (state[1] == 0)
		{
			for (int itemId : ColdLife.STRIDER_ITEMS)
			{
				final Item bugle = phantom.getInventory().getItemByItemId(itemId);
				final IItemHandler handler = (bugle == null) ? null : ItemHandler.getInstance().getHandler(bugle.getEtcItem());
				if (handler != null)
				{
					try
					{
						state[1] = handler.onItemUse(phantom, bugle, false) ? now : 0; // refused (casting, in combat): the bugle is tried again next tick
					}
					catch (Exception e)
					{
						LOGGER.warning(_mgr.getClass().getSimpleName() + ": strider summon failed for " + phantom.getName() + ": " + e.getMessage());
						livingDismount(phantom, now, false);
						return LIVING_MOUNT_NO;
					}
					return LIVING_MOUNT_BUSY;
				}
			}
			if (state[1] == 0)
			{
				livingDismount(phantom, now, false); // no bugle in the bag
				return LIVING_MOUNT_NO;
			}
		}
		return LIVING_MOUNT_BUSY;
	}

	/** @return whether this Living Population bot is on its strider (or calling it) */
	public boolean isLivingMounted(Player phantom)
	{
		return phantom.isMounted() || _mgr._livingMounts.containsKey(phantom.getObjectId());
	}

	/**
	 * Takes a Living Population bot off its strider (or puts a strider it called away) and gives the weapon and shield back to its hands. It stays
	 * mounted, and keeps what it remembers, when the server refuses the dismount (a bad elevation): the next call tries again. Game thread only.
	 * @param phantom the hot character
	 * @param now the time (a failed or ended ride walks on for a while)
	 */
	public void livingDismount(Player phantom, long now)
	{
		livingDismount(phantom, now, false);
	}

	/**
	 * As {@link #livingDismount(Player, long)}; {@code force} (a character about to be removed) gives the hands back even when the server refuses the dismount,
	 * so the weapon is never left in the bag of a character that is saved.
	 */
	public void livingDismount(Player phantom, long now, boolean force)
	{
		final int id = phantom.getObjectId();
		final long[] state = _mgr._livingMounts.get(id);
		if (state == null)
		{
			if (phantom.isMounted())
			{
				phantom.dismount(); // mounted without our record (never by this class): just off
			}
			return;
		}
		if (phantom.isMounted() && !phantom.dismount())
		{
			if (!force)
			{
				return; // the server refused (a bad elevation): the caller tries again next tick
			}
			LOGGER.warning("LivingPopulation: " + phantom.getName() + " cannot be taken off its strider here; its weapon and shield are put back on anyway");
		}
		_mgr._livingMounts.remove(id);
		_mgr._livingMountBlocked.put(id, now + LIVING_MOUNT_BLOCK_MS);
		final Summon summon = phantom.getSummon();
		if ((summon != null) && summon.isPet() && (MountType.findByNpcId(summon.getId()) == MountType.STRIDER))
		{
			summon.unSummon(phantom);
		}
		final Item weapon = phantom.getInventory().getItemByObjectId((int) state[0]);
		if ((weapon != null) && !weapon.isEquipped())
		{
			phantom.getInventory().equipItem(weapon);
		}
		final Item shield = phantom.getInventory().getItemByObjectId((int) state[2]);
		if ((shield != null) && !shield.isEquipped())
		{
			phantom.getInventory().equipItem(shield);
		}
		showLivingLook(phantom);
		LOGGER.info("LivingPopulation: " + phantom.getName() + " is off its strider");
	}

	/** @return whether the character leads a clan that owns a castle: the bag review leaves it the crystals of one wyvern ride */
	private static boolean isLivingLord(Player phantom)
	{
		return phantom.isClanLeader() && (phantom.getClan() != null) && (phantom.getClan().getCastleId() > 0);
	}

	/** @return the Wyvern Manager of the castle this lord's clan owns, among the NPCs around it, or null */
	public Npc livingWyvernManager(Player phantom)
	{
		if (!isLivingLord(phantom))
		{
			return null;
		}
		Npc best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Npc npc : World.getInstance().getVisibleObjectsInRange(phantom, Npc.class, WYVERN_MANAGER_RANGE))
		{
			final double distance = phantom.calculateDistance2D(npc);
			if (WYVERN_MANAGERS.contains(npc.getId()) && (npc.getCastle() != null) && (npc.getCastle().getResidenceId() == phantom.getClan().getCastleId()) && (distance < bestDistance))
			{
				best = npc;
				bestDistance = distance;
			}
		}
		return best;
	}

	/**
	 * A castle lord on its strider rents a wyvern at its castle's Wyvern Manager through the script's own "RideWyvern" event, the call its dialogue makes:
	 * the script checks the owner, the siege, the Seven Signs, the strider and the crystals, takes the fee and swaps the strider for the wyvern. Game thread only.
	 * @param phantom the hot lord, standing near the manager and riding its strider
	 * @param manager the Wyvern Manager
	 * @return whether it now rides a wyvern (false when the script refused: nothing was taken then)
	 */
	public boolean livingRentWyvern(Player phantom, Npc manager)
	{
		final org.l2jmobius.gameserver.model.script.Quest script = ScriptManager.getInstance().getScript("WyvernManager");
		if ((script == null) || (manager == null) || !phantom.isMounted() || (phantom.getMountType() != MountType.STRIDER))
		{
			return false;
		}
		script.notifyEvent("RideWyvern", manager, phantom);
		final boolean flies = phantom.getMountType() == MountType.WYVERN;
		LOGGER.info("LivingPopulation: " + phantom.getName() + (flies ? " rents a wyvern at the Wyvern Manager" : " was refused a wyvern at the Wyvern Manager"));
		return flies;
	}

	/** Sends a character riding a wyvern flying straight to a point (a flyer ignores the geodata, Creature.moveToLocation). Game thread only. */
	public void livingFlyTo(Player phantom, int x, int y, int z)
	{
		phantom.setRunning();
		phantom.getAI().setIntention(Intention.MOVE_TO, new Location(x, y, z));
	}

	/** @return whether this Living Population bot is fishing (holding the rod) */
	public boolean isLivingFishing(Player phantom)
	{
		return _mgr._livingFishing.containsKey(phantom.getObjectId());
	}

	/** Reels in and puts the rod away for the weapon it held. Does nothing for a bot that is not fishing. Game thread only. */
	public void livingStopFishing(Player phantom)
	{
		final long[] state = _mgr._livingFishing.remove(phantom.getObjectId());
		if (state == null)
		{
			return;
		}
		phantom.broadcastPacket(new ExFishingEnd(false, phantom));
		final Item rod = phantom.getInventory().getItemByItemId(LIVING_FISHING_ROD_ID);
		if (rod != null)
		{
			if (rod.isEquipped())
			{
				phantom.getInventory().unEquipItemInSlot(rod.getLocationSlot());
			}
			phantom.getInventory().destroyItem(ItemProcessType.DESTROY, rod, phantom, null);
		}
		final Item weapon = phantom.getInventory().getItemByObjectId((int) state[0]);
		if ((weapon != null) && !weapon.isEquipped())
		{
			phantom.getInventory().equipItem(weapon);
		}
		final Item shield = phantom.getInventory().getItemByObjectId((int) state[2]);
		if ((shield != null) && !shield.isEquipped())
		{
			phantom.getInventory().equipItem(shield);
		}
		showLivingLook(phantom);
	}

	/** @return whether the item goes in the hands (a weapon or a shield): a bot holding Zariche/Akamanah neither swaps nor sells these (its own weapon waits in the bag) */
	private static boolean isWeaponOrShield(ItemTemplate template)
	{
		return (template instanceof Weapon) || ((template instanceof Armor) && (((Armor) template).getItemType() == ArmorType.SHIELD));
	}

	/** A bot holding Zariche/Akamanah keeps it in its hands whatever gear it was just given. */
	private static void holdCursed(Player phantom)
	{
		final Item cursed = phantom.isCursedWeaponEquipped() ? phantom.getInventory().getItemByItemId(phantom.getCursedWeaponEquippedId()) : null;
		if ((cursed != null) && !cursed.isEquipped())
		{
			phantom.getInventory().equipItem(cursed);
		}
	}

	/**
	 * Makes a live Living Population bot a hero or not, as the stock code does for a player (hero skills in or out) and shows it to those who see it (the aura).
	 * @param phantom the bot
	 * @param hero whether it is a hero
	 */
	public void livingSetHero(Player phantom, boolean hero)
	{
		phantom.setHero(hero);
		showLivingLook(phantom);
	}

	/**
	 * A live hero speaks in the hero channel, as ChatHeroVoice sends a player's line: to every player who has not blocked it.
	 * @param phantom the hero
	 * @param text what it says
	 */
	public void livingHeroShout(Player phantom, String text)
	{
		final CreatureSay cs = new CreatureSay(phantom, ChatType.HERO_VOICE, phantom.getName(), text);
		for (Player player : World.getInstance().getPlayers())
		{
			if ((player != null) && !org.l2jmobius.gameserver.model.actor.holders.player.BlockList.isBlocked(player, phantom))
			{
				player.sendPacket(cs);
			}
		}
	}

	/**
	 * A cold hero (no character in the world) speaks in the hero channel, as a whisper from a cold bot is sent: a line from its name, no sender object.
	 * @param name the hero's name
	 * @param text what it says
	 */
	public void livingHeroShout(String name, String text)
	{
		final CreatureSay cs = new CreatureSay(null, ChatType.HERO_VOICE, name, text);
		for (Player player : World.getInstance().getPlayers())
		{
			if (player != null)
			{
				player.sendPacket(cs); // shortcut: a block list is not looked up for a name with no character
			}
		}
	}

	private static void showLivingLook(Player phantom)
	{
		phantom.broadcastUserInfo();
		if (!phantom.isSpawned())
		{
			return;
		}
		World.getInstance().forEachVisibleObject(phantom, Player.class, player ->
		{
			if (phantom.isVisibleFor(player))
			{
				phantom.sendInfo(player);
			}
		});
	}

	/**
	 * @param phantom a Living Population bot
	 * @return the enchant of each item it wears (item id to level, only those above +0)
	 */
	public Map<Integer, Integer> livingEnchantsOf(Player phantom)
	{
		final Map<Integer, Integer> enchants = new HashMap<>();
		for (int slot : LIVING_GEAR_SLOTS)
		{
			final Item item = phantom.getInventory().getPaperdollItem(slot);
			if ((item == null) || !((item.getTemplate() instanceof Weapon) || (item.getTemplate() instanceof Armor)) || (item.getEnchantLevel() <= 0))
			{
				continue;
			}
			enchants.merge(item.getId(), item.getEnchantLevel(), Math::max); // two of one item (a pair of rings): the row keeps one enchant per item id, on one copy, so the higher one
		}
		return enchants;
	}

	/**
	 * The items a Living Population bot wears, slot by slot.
	 * @param phantom the bot
	 * @return its gear
	 */
	public Map<LivingGear.Slot, Integer> livingGearOf(Player phantom)
	{
		final Map<LivingGear.Slot, Integer> gear = new EnumMap<>(LivingGear.Slot.class);
		final Inventory inventory = phantom.getInventory();
		final Item weapon = inventory.getPaperdollItem(Inventory.PAPERDOLL_RHAND);
		if ((weapon != null) && (weapon.getTemplate() instanceof Weapon))
		{
			gear.put(LivingGear.Slot.WEAPON, weapon.getId());
		}
		final Item shield = inventory.getPaperdollItem(Inventory.PAPERDOLL_LHAND);
		if ((shield != null) && (shield.getTemplate() instanceof Armor) && (shield != weapon))
		{
			gear.put(LivingGear.Slot.SHIELD, shield.getId()); // not arrows, which a bow also holds in the left hand
		}
		putWorn(gear, LivingGear.Slot.CHEST, inventory.getPaperdollItem(Inventory.PAPERDOLL_CHEST));
		putWorn(gear, LivingGear.Slot.LEGS, inventory.getPaperdollItem(Inventory.PAPERDOLL_LEGS));
		putWorn(gear, LivingGear.Slot.HEAD, inventory.getPaperdollItem(Inventory.PAPERDOLL_HEAD));
		putWorn(gear, LivingGear.Slot.GLOVES, inventory.getPaperdollItem(Inventory.PAPERDOLL_GLOVES));
		putWorn(gear, LivingGear.Slot.FEET, inventory.getPaperdollItem(Inventory.PAPERDOLL_FEET));
		putWorn(gear, LivingGear.Slot.NECK, inventory.getPaperdollItem(Inventory.PAPERDOLL_NECK));
		putWorn(gear, LivingGear.Slot.EAR1, inventory.getPaperdollItem(Inventory.PAPERDOLL_REAR));
		putWorn(gear, LivingGear.Slot.EAR2, inventory.getPaperdollItem(Inventory.PAPERDOLL_LEAR));
		putWorn(gear, LivingGear.Slot.RING1, inventory.getPaperdollItem(Inventory.PAPERDOLL_RFINGER));
		putWorn(gear, LivingGear.Slot.RING2, inventory.getPaperdollItem(Inventory.PAPERDOLL_LFINGER));
		if (gear.containsKey(LivingGear.Slot.LEGS) && gear.get(LivingGear.Slot.LEGS).equals(gear.get(LivingGear.Slot.CHEST)))
		{
			gear.remove(LivingGear.Slot.LEGS); // a full-body armor fills both paperdoll slots
		}
		return gear;
	}

	private static void putWorn(Map<LivingGear.Slot, Integer> gear, LivingGear.Slot slot, Item item)
	{
		if ((item != null) && (item.getTemplate() instanceof Armor))
		{
			gear.put(slot, item.getId());
		}
	}

	/** @return how many units of an item sit in the bot's open private SELL store (they are in its inventory but already counted in the row's bag) */
	private static long listedInLivingStore(Player phantom, int itemId)
	{
		long listed = 0;
		if (phantom.getPrivateStoreType() == PrivateStoreType.SELL)
		{
			for (TradeItem line : phantom.getSellList().getItems())
			{
				if (line.getItem().getId() == itemId)
				{
					listed += line.getCount();
				}
			}
		}
		return listed;
	}

	/** @return whether an item sits in the bot's open private SELL store (its goods are not loot and not for wearing) */
	private static boolean inLivingStore(Player phantom, int objectId)
	{
		if (phantom.getPrivateStoreType() != PrivateStoreType.SELL)
		{
			return false;
		}
		for (TradeItem line : phantom.getSellList().getItems())
		{
			if (line.getObjectId() == objectId)
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Sits a hot Living Population bot in a private store with goods the row has already taken out of its bag: a SELL store
	 * lists them as real items in its inventory, a BUY store asks for shots. A purchase runs through the server's own trade code,
	 * so the items and the adena move on the character, and the next capture reads the purse and the shots back into the row.
	 * @param phantom the hot character, already sitting
	 * @param sell the lines to sell
	 * @param buy the lines to buy (used only when there is nothing to sell)
	 * @return the lines that could not be listed; the sell lines among them are still to go back to the row's bag
	 */
	public List<BotStores.Line> livingOpenStore(Player phantom, List<BotStores.Line> sell, List<BotStores.Line> buy)
	{
		final List<BotStores.Line> rejected = new ArrayList<>();
		if (!phantom.canOpenPrivateStore() || AttackStanceTaskManager.getInstance().hasAttackStanceTask(phantom) || !phantom.getAccessLevel().allowTransaction())
		{
			rejected.addAll(sell);
			rejected.addAll(buy);
			return rejected;
		}
		if (!sell.isEmpty())
		{
			final TradeList list = phantom.getSellList();
			list.clear();
			list.setPackaged(false);
			// FPC-876: the player's own slot limit (Player.ini sell slots plus Expand Trade), counted in slots as a player's store is:
			// a non-stackable item takes a slot of its own, so three lines of jewels could fill ten slots when lines were counted.
			final int slots = phantom.getPrivateSellStoreLimit();
			for (BotStores.Line line : sell)
			{
				final long unlisted = listLivingLine(phantom, list, line, slots);
				if (unlisted > 0)
				{
					rejected.add(new BotStores.Line(line.itemId(), unlisted, line.price()));
				}
			}
			if (list.getItemCount() == 0)
			{
				return rejected;
			}
			list.setTitle("Selling");
			phantom.setPrivateStoreType(PrivateStoreType.SELL);
			phantom.broadcastUserInfo();
			phantom.broadcastPacket(new PrivateStoreMsgSell(phantom));
			return rejected;
		}
		final TradeList list = phantom.getBuyList();
		list.clear();
		long cost = 0;
		for (BotStores.Line line : buy)
		{
			cost += line.total();
			if ((cost > phantom.getAdena()) || (line.count() > Integer.MAX_VALUE) || (line.price() > Integer.MAX_VALUE) || (list.addItemByItemId(line.itemId(), (int) line.count(), (int) line.price()) == null))
			{
				rejected.add(line);
			}
		}
		if (list.getItemCount() == 0)
		{
			return rejected;
		}
		list.setTitle("Buying");
		phantom.setPrivateStoreType(PrivateStoreType.BUY);
		phantom.broadcastUserInfo();
		phantom.broadcastPacket(new PrivateStoreMsgBuy(phantom));
		return rejected;
	}

	/** Takes out of the character's dwarven book the recipes its manufacture store added (never one it already knew). */
	private void dropLivingRecipes(Player phantom)
	{
		final Set<Integer> added = _mgr._livingAddedRecipes.remove(phantom.getObjectId());
		if (added != null)
		{
			phantom.getDwarvenRecipeBook().removeIf(recipe -> added.contains(recipe.getId()));
		}
	}

	/**
	 * Sits a hot crafter in a dwarven manufacture store. The server's own manufacture code does the rest: a customer within reach
	 * orders a recipe, brings the materials, pays the fee, and the crafter spends its MP. Only dwarven recipes whose level its Create Item
	 * skill reaches are listed. Each is put in the character's book in memory only, and taken out again when the store closes.
	 * @param phantom the hot character, already sitting
	 * @param craft lines of (recipe item id, 1, fee)
	 * @return the lines that could not be listed
	 */
	public List<BotStores.Line> livingOpenWorkshop(Player phantom, List<BotStores.Line> craft)
	{
		final Set<Integer> added = new HashSet<>();
		final List<BotStores.Line> rejected = new ArrayList<>();
		if (!phantom.canOpenPrivateStore() || AttackStanceTaskManager.getInstance().hasAttackStanceTask(phantom) || phantom.isInsideZone(ZoneId.NO_STORE) || !phantom.getAccessLevel().allowTransaction())
		{
			rejected.addAll(craft);
			return rejected;
		}
		final int skill = phantom.getSkillLevel(CommonSkill.CREATE_DWARVEN.getId());
		phantom.getManufactureItems().clear();
		for (BotStores.Line line : craft)
		{
			final RecipeList recipe = RecipeData.getInstance().getRecipeByItemId(line.itemId());
			if ((recipe == null) || RecipeData.getInstance().isBotExcluded(recipe.getId()) || !recipe.isDwarvenRecipe() || (recipe.getLevel() > skill) || (line.price() > Integer.MAX_VALUE))
			{
				rejected.add(line); // shortcut: common recipes (Create Common) are not listed, upgrade when a bot knows any
				continue;
			}
			if (!phantom.hasRecipeList(recipe.getId()))
			{
				added.add(recipe.getId());
			}
			phantom.registerDwarvenRecipeList(recipe, false);
			phantom.getManufactureItems().put(recipe.getId(), new ManufactureItem(recipe.getId(), (int) line.price()));
		}
		if (!added.isEmpty())
		{
			_mgr._livingAddedRecipes.put(phantom.getObjectId(), added);
		}
		if (phantom.getManufactureItems().isEmpty())
		{
			dropLivingRecipes(phantom);
			return rejected;
		}
		phantom.setStoreName("Dwarven crafting");
		phantom.setPrivateStoreType(PrivateStoreType.MANUFACTURE);
		phantom.broadcastUserInfo();
		phantom.broadcastPacket(new RecipeShopMsg(phantom));
		return rejected;
	}

	/**
	 * Gives the character the goods of one line as real items and lists them, no more than the store's free slots hold (a stack takes
	 * one slot, each non-stackable item one of its own).
	 * @param phantom the hot character
	 * @param list its sell list
	 * @param line the line
	 * @param slots the store's slot limit
	 * @return how many it could not list (those are taken off the character again, or were never given)
	 */
	private long listLivingLine(Player phantom, TradeList list, BotStores.Line line, int slots)
	{
		final ItemTemplate template = ItemData.getInstance().getTemplate(line.itemId());
		final int room = slots - list.getItemCount();
		if ((template == null) || !template.isTradeable() || template.isQuestItem() || (line.price() > Integer.MAX_VALUE) || (line.count() > Integer.MAX_VALUE) || (room <= 0))
		{
			return line.count();
		}
		final Set<Integer> before = new HashSet<>();
		for (Item item : phantom.getInventory().getAllItemsByItemId(line.itemId(), true))
		{
			before.add(item.getObjectId());
		}
		final int count = template.isStackable() ? (int) line.count() : (int) Math.min(line.count(), room); // what fits; the rest stays in the row's bag
		phantom.addItem(ItemProcessType.REWARD, line.itemId(), count, null, false);
		long listed = 0;
		for (Item item : phantom.getInventory().getAllItemsByItemId(line.itemId(), false))
		{
			final boolean fresh = !before.contains(item.getObjectId());
			if (!template.isStackable() && !fresh)
			{
				continue; // a twin it already carried is not for sale
			}
			final int want = template.isStackable() ? (int) (count - listed) : 1;
			if ((listed < count) && (list.addItem(item.getObjectId(), want, (int) line.price()) != null))
			{
				listed += want;
			}
			else if (fresh && !template.isStackable())
			{
				phantom.getInventory().destroyItem(ItemProcessType.DESTROY, item, phantom, null); // given for the line but not listed
			}
		}
		if (template.isStackable() && (listed < count))
		{
			phantom.destroyItemByItemId(ItemProcessType.DESTROY, line.itemId(), (int) (count - listed), phantom, false); // shortcut: a stack that would not list takes its unlisted part off again by id
		}
		return line.count() - listed;
	}

	/**
	 * Closes a hot bot's private store. What is left in a SELL store is taken off the character and returned for the row's bag;
	 * anything the character still carries that was not taken off is swept into the row's bag by the next bag review as loot, so
	 * nothing is lost and nothing is counted twice.
	 * @param phantom the hot character
	 * @return the unsold goods that left the character (item id to count)
	 */
	public Map<Integer, Long> livingCloseStore(Player phantom)
	{
		final Map<Integer, Long> back = new HashMap<>();
		if (phantom.getPrivateStoreType() == PrivateStoreType.SELL)
		{
			for (TradeItem line : new ArrayList<>(phantom.getSellList().getItems()))
			{
				if ((line.getCount() > 0) && (phantom.getInventory().destroyItem(ItemProcessType.DESTROY, line.getObjectId(), line.getCount(), phantom, null) != null))
				{
					back.merge(line.getItem().getId(), (long) line.getCount(), Long::sum);
				}
			}
			phantom.getSellList().clear();
		}
		else if (phantom.getPrivateStoreType() == PrivateStoreType.BUY)
		{
			phantom.getBuyList().clear();
		}
		else if (phantom.getPrivateStoreType() == PrivateStoreType.MANUFACTURE)
		{
			phantom.getManufactureItems().clear(); // the fees are already in its purse; the customers' materials and products never touched it. Cleared, so StoreRecipeShopList never saves a bot's list
			dropLivingRecipes(phantom);
		}
		if (phantom.getPrivateStoreType() != PrivateStoreType.NONE)
		{
			phantom.setPrivateStoreType(PrivateStoreType.NONE);
			phantom.broadcastUserInfo();
		}
		return back;
	}

	/** The other earring or ring paperdoll slot, or -1 for any other slot. */
	private static int livingTwinSlot(int slot)
	{
		return switch (slot)
		{
			case Inventory.PAPERDOLL_REAR -> Inventory.PAPERDOLL_LEAR;
			case Inventory.PAPERDOLL_LEAR -> Inventory.PAPERDOLL_REAR;
			case Inventory.PAPERDOLL_RFINGER -> Inventory.PAPERDOLL_LFINGER;
			case Inventory.PAPERDOLL_LFINGER -> Inventory.PAPERDOLL_RFINGER;
			default -> -1;
		};
	}

	/**
	 * Gear real players dropped for a hot Living Population bot that it has picked up (FPC-520, LivingGifts): each gift is
	 * claimed once and weighed by {@code judge}. A piece that goes on replaces what the slot held (that piece stays in the bag
	 * and is handled by the bag review as any other); the rest stays in the bag. Runs before {@link #livingReviewBag}, which
	 * then moves the bag into the row's bag, where a gift is kept and never sold. Game thread only.
	 * @param phantom the bot
	 * @param raw item facts at +0
	 * @param wearable which items it may wear
	 * @param judge what it does with a gift
	 * @return the gifts it claimed (empty when none)
	 */
	public List<PhantomManager.LivingGift> livingWearGifts(Player phantom, LivingGear.Items raw, IntPredicate wearable, PhantomManager.LivingGiftJudge judge)
	{
		if (_mgr._livingFishing.containsKey(phantom.getObjectId()) || phantom.isMounted() || _mgr._livingMounts.containsKey(phantom.getObjectId()))
		{
			return List.of(); // the rod is in its hands, or riding took the weapon off: the gift waits for the next review
		}
		List<PhantomManager.LivingGift> gifts = null;
		final Weapon before = phantom.getActiveWeaponItem();
		boolean changed = false;
		for (Item item : new ArrayList<>(phantom.getInventory().getItems()))
		{
			if (item.isEquipped() || inLivingStore(phantom, item.getObjectId()))
			{
				continue;
			}
			final LivingGifts.Drop drop = LivingGifts.claim(item.getObjectId());
			if (drop == null)
			{
				continue;
			}
			final LivingGear.Piece base = wearable.test(item.getId()) ? raw.piece(item.getId()) : null;
			LivingGear.GiftFit fit;
			if (base == null)
			{
				fit = new LivingGear.GiftFit(null, "it isn't gear I know how to use");
			}
			else if (phantom.isCursedWeaponEquipped() && isWeaponOrShield(item.getTemplate()))
			{
				fit = new LivingGear.GiftFit(null, "I can't let go of the cursed weapon I hold");
			}
			else if (!canEquip(phantom, item.getTemplate()))
			{
				fit = new LivingGear.GiftFit(null, "I can't equip it");
			}
			else
			{
				final Map<LivingGear.Slot, Integer> gear = livingGearOf(phantom);
				final Map<Integer, Integer> wornEnchants = livingEnchantsOf(phantom);
				final LivingGear.Items items = ColdLife.withEnchants(wornEnchants, raw);
				fit = judge.judge(gear, Enchanting.boost(base, item.getEnchantLevel()), items);
			}
			boolean worn = false;
			if (fit.slot() != null)
			{
				final int slot = livingPaperdollSlot(fit.slot());
				if (slot >= 0)
				{
					phantom.getInventory().unEquipItemInSlot(slot);
				}
				phantom.getInventory().equipItem(item);
				worn = item.isEquipped();
				changed |= worn;
				if (!worn)
				{
					fit = new LivingGear.GiftFit(null, "it wouldn't go on");
				}
			}
			if (gifts == null)
			{
				gifts = new ArrayList<>();
			}
			gifts.add(new PhantomManager.LivingGift(item.getId(), item.getName(), drop, fit, worn));
		}
		if (changed)
		{
			_mgr.livingWeaponChanged(phantom, before);
			showLivingLook(phantom);
		}
		return (gifts == null) ? List.of() : gifts;
	}

	/** The kinds a player may ask a bot to put on (FPC-687): armor and jewelry; it picks its own weapon and shield. */
	private static final Set<LivingGear.Kind> ASKED_KINDS = java.util.EnumSet.of(LivingGear.Kind.CHEST, LivingGear.Kind.LEGS, LivingGear.Kind.HEAD, LivingGear.Kind.GLOVES, LivingGear.Kind.FEET, LivingGear.Kind.NECK, LivingGear.Kind.EAR, LivingGear.Kind.RING);

	/**
	 * A real player asked a hot Living Population bot to put on armor or jewelry it was given (FPC-687, LivingGifts.ask). Unlike
	 * {@link #livingWearGifts} the bot's own taste is left out: the set and armor type rules and the "a lot weaker" check do
	 * not hold. Only a gift (an item id in {@code gifts}) goes on, only armor and jewelry, only up to the grade its level
	 * allows and only what the character can equip. The worn gift then keeps its slot as any worn gift does (LivingGear.giftLocked).
	 * Game thread.
	 * @param phantom the bot
	 * @param gifts the item ids real players gave it, oldest first
	 * @param raw item facts at +0
	 * @param what the item name or id asked for, empty for its newest gift
	 * @return what it did
	 */
	public LivingGifts.WearResult livingWearAsked(Player phantom, List<Integer> gifts, LivingGear.Items raw, String what)
	{
		if (_mgr._livingFishing.containsKey(phantom.getObjectId()) || phantom.isMounted() || _mgr._livingMounts.containsKey(phantom.getObjectId()))
		{
			return new LivingGifts.WearResult(0, null, "I can't change right now, ask me again in a moment");
		}
		final String query = (what == null) ? "" : what.trim().toLowerCase(java.util.Locale.ROOT);
		int queryId = -1;
		if (query.matches("\\d{1,6}"))
		{
			queryId = Integer.parseInt(query);
		}
		Item chosen = null;
		Item worn = null;
		boolean heldNotGift = false;
		int best = -1;
		for (Item item : new ArrayList<>(phantom.getInventory().getItems()))
		{
			if (!item.isEquipable() || inLivingStore(phantom, item.getObjectId()))
			{
				continue;
			}
			final String name = item.getName().toLowerCase(java.util.Locale.ROOT);
			final boolean exact = (item.getId() == queryId) || name.equals(query);
			if (!query.isEmpty() && !exact && !name.contains(query))
			{
				continue;
			}
			final int rank = gifts.lastIndexOf(item.getId());
			if (rank < 0)
			{
				heldNotGift |= !query.isEmpty();
				continue;
			}
			if (item.isEquipped())
			{
				worn = (worn == null) ? item : worn;
				continue;
			}
			final int score = rank + (exact ? 1_000_000 : 0);
			if (score > best)
			{
				best = score;
				chosen = item;
			}
		}
		if (chosen == null)
		{
			if (worn != null)
			{
				return new LivingGifts.WearResult(worn.getId(), worn.getName(), "I'm already wearing it");
			}
			return new LivingGifts.WearResult(0, null, heldNotGift ? "I only change into gear someone gave me" : (query.isEmpty() ? "I don't have anything you gave me to put on" : "I don't have that"));
		}
		final LivingGear.Piece piece = raw.piece(chosen.getId());
		if ((piece == null) || !ASKED_KINDS.contains(piece.kind()))
		{
			return new LivingGifts.WearResult(chosen.getId(), chosen.getName(), ((piece != null) && ((piece.kind() == LivingGear.Kind.WEAPON) || (piece.kind() == LivingGear.Kind.SHIELD))) ? "I pick my own weapon and shield, but I'll keep it safe" : "it isn't something I can wear");
		}
		if (piece.grade() > LivingGear.allowedGrade(phantom.getLevel()))
		{
			return new LivingGifts.WearResult(chosen.getId(), chosen.getName(), LivingGear.gradeName(piece.grade()) + " grade is above what I can wear at my level");
		}
		if (!canEquip(phantom, chosen.getTemplate()))
		{
			return new LivingGifts.WearResult(chosen.getId(), chosen.getName(), "I can't equip it");
		}
		phantom.getInventory().equipItem(chosen);
		if (!chosen.isEquipped())
		{
			return new LivingGifts.WearResult(chosen.getId(), chosen.getName(), "it wouldn't go on");
		}
		showLivingLook(phantom);
		return new LivingGifts.WearResult(chosen.getId(), chosen.getName(), null);
	}

	/**
	 * Goes through what a hot Living Population bot picked up: it puts on the pieces that are better than what it wears
	 * and that its class uses (the same rules as a cold bot's drops), and, when {@code sell} is set, turns the rest of its
	 * loot into sale value and takes it out of the bag, as a cold bot carries its loot's worth to town. Adena, its shots,
	 * potions, Scrolls of Escape, arrows and quest items stay. Game thread only.
	 * @param phantom the bot
	 * @param raw item facts at +0: worn and bagged copies are weighed at their own live enchant
	 * @param wearable which items it may wear
	 * @param picker what it puts on of the bagged pieces (ColdLife.wearDrops: the cold rules, the gear rules' chest rank, a cross-type chest and the
	 *            enchanted chest included)
	 * @param sell whether to turn the leftovers into loot value (an enchanted piece taken off goes at +0, as cold forgets a replaced piece's +N:
	 *            ColdBot.keepEnchants)
	 * @param liveEnchants false for a real player's character on autopilot: worn and bagged pieces are all weighed at +0, as on main
	 * @return what it put on and what the rest is worth
	 */
	public LivingBag livingReviewBag(Player phantom, LivingGear.Items raw, IntPredicate wearable, LivingPicker picker, boolean sell, boolean liveEnchants)
	{
		if (_mgr._livingFishing.containsKey(phantom.getObjectId()) || phantom.isMounted() || _mgr._livingMounts.containsKey(phantom.getObjectId()))
		{
			return new LivingBag(List.of(), 0L, 0, new HashMap<>(), List.of()); // the rod is in its hands, or riding took the weapon off: no gear review (it would put the weapon back on and sell the rod, or sell what the dismount puts back)
		}
		final Weapon before = phantom.getActiveWeaponItem();
		final List<LivingGear.Change> worn = new ArrayList<>();
		boolean progress = true;
		while (progress)
		{
			progress = false;
			final Map<LivingGear.Slot, Integer> gear = livingGearOf(phantom);
			final Map<Integer, Integer> wornEnchants = liveEnchants ? livingEnchantsOf(phantom) : Map.of();
			final LivingGear.Items items = ColdLife.withEnchants(wornEnchants, raw); // what it wears, at the live levels (a pair's +N counts once); a pilot's at +0
			final List<LivingGear.Piece> found = new ArrayList<>();
			final List<Item> foundItems = new ArrayList<>();
			for (Item item : phantom.getInventory().getItems())
			{
				if (!item.isEquipped() && !inLivingStore(phantom, item.getObjectId()) && wearable.test(item.getId()) && canEquip(phantom, item.getTemplate()) && !(phantom.isCursedWeaponEquipped() && isWeaponOrShield(item.getTemplate())))
				{
					final LivingGear.Piece piece = Enchanting.boost(raw.piece(item.getId()), LivingGear.bagLevel(liveEnchants, item.getEnchantLevel(), wornEnchants.getOrDefault(item.getId(), 0))); // a bagged copy at the level it would keep (bagLevel), as cold findDrops weighs a find
					if (piece != null)
					{
						found.add(piece);
						foundItems.add(item);
					}
				}
			}
			final List<LivingGear.Change> best = picker.pick(gear, found, items); // the first change is put on; the next pass weighs the live gear again
			if (best.isEmpty())
			{
				break;
			}
			final LivingGear.Change change = best.get(0);
			// The bagged copy it weighed (never a worn twin of the same id, or one item ends up in two slots).
			Item item = null;
			for (int i = 0; i < found.size(); i++)
			{
				if (found.get(i) == change.piece())
				{
					item = foundItems.get(i);
					break;
				}
			}
			if (item == null)
			{
				break;
			}
			int slot = livingPaperdollSlot(change.slot());
			final int twin = livingTwinSlot(slot);
			if (twin >= 0)
			{
				// Two of one ring: stock equip may have put the +N copy in either slot, and the +0 copy is the one that goes.
				final Item here = phantom.getInventory().getPaperdollItem(slot);
				final Item there = phantom.getInventory().getPaperdollItem(twin);
				if ((here != null) && (there != null) && LivingGear.takeTwinOff(liveEnchants, here.getId(), here.getEnchantLevel(), there.getId(), there.getEnchantLevel()))
				{
					slot = twin;
				}
			}
			if (slot >= 0)
			{
				phantom.getInventory().unEquipItemInSlot(slot);
			}
			phantom.getInventory().equipItem(item);
			worn.add(change);
			progress = item.isEquipped();
		}
		_mgr.livingWeaponChanged(phantom, before);

		long loot = 0;
		int sold = 0;
		final Map<Integer, Long> soldItems = new HashMap<>();
		final List<BotSpares.Spare> spares = new ArrayList<>(); // the enchanted or augmented pieces among them keep that in the row's bag (FPC-484); a pilot's row weighs everything at +0
		if (sell)
		{
			for (Item item : new ArrayList<>(phantom.getInventory().getItems()))
			{
				if (item.isEquipped() || inLivingStore(phantom, item.getObjectId()) || CursedWeaponsManager.getInstance().isCursed(item.getId()) || (item.getId() == Inventory.ADENA_ID) || item.isQuestItem() || !item.getTemplate().isSellable() || (item.getTemplate().getReferencePrice() <= 0) || isLivingSupply(phantom, item) || (phantom.isCursedWeaponEquipped() && isWeaponOrShield(item.getTemplate())))
				{
					continue;
				}
				// A castle lord keeps the fee of one wyvern ride in B-grade crystals (the cold keep's amount) and sells the spare.
				final int count = (int) ((item.getId() == BotMounts.WYVERN_CRYSTAL) ? BotMounts.wyvernCrystalsToSell(isLivingLord(phantom), item.getCount()) : item.getCount());
				if (count <= 0)
				{
					continue;
				}
				loot += (item.getTemplate().getReferencePrice() / 2L) * count;
				sold++;
				soldItems.merge(item.getId(), (long) count, Long::sum);
				if (liveEnchants && !item.isStackable() && ((item.getEnchantLevel() > 0) || item.isAugmented()))
				{
					spares.add(new BotSpares.Spare(item.getId(), item.getEnchantLevel(), item.isAugmented() ? item.getAugmentation().getAugmentationId() : 0));
				}
				phantom.getInventory().destroyItem(ItemProcessType.DESTROY, item, count, phantom, null);
			}
		}
		if (!worn.isEmpty())
		{
			showLivingLook(phantom);
		}
		return new LivingBag(List.copyOf(worn), loot, sold, soldItems, List.copyOf(spares));
	}

	/**
	 * Carries a Living Population summoner's cold verdict to its live body: when its servitor does not pay at its spot it hunts without one.
	 * @param phantom its live body
	 * @param noPet the verdict said no servitor
	 */
	public void setLivingNoPet(Player phantom, boolean noPet)
	{
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		if (data != null)
		{
			data.livingNoPet = noPet;
		}
	}

	/**
	 * Carries a Living Population bot's cold verdict on its debuff and control skills to its live body: the playstyle engine leaves those out for it, as the cold plan does.
	 * @param phantom its live body
	 * @param skipped ids of the debuff and control skills that do not pay at its spot (empty keeps them all)
	 */
	public void setLivingSkippedSetups(Player phantom, Set<Integer> skipped)
	{
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		if (data != null)
		{
			data.livingSkippedSetups = Set.copyOf(skipped);
			if (data.play != null)
			{
				data.play.skippedSetups = data.livingSkippedSetups;
			}
		}
	}

	/**
	 * A Living Population bot's cold verdict on AoE farming: at its spot its area skills pay on a pack, so it pulls one.
	 * @param phantom the phantom
	 * @param size the monsters its pull gathers for a fight (1: it fights what comes)
	 */
	public void setLivingPack(Player phantom, int size)
	{
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		if (data != null)
		{
			data.livingPack = Math.max(1, Math.min(PhantomPartyManager.MAX_PULL_SIZE, size));
		}
	}

	/**
	 * The pull of AoE farming for a solo hunter: once per target, free monsters standing within {@link PhantomPartyManager#PULL_GRAB_RANGE}
	 * of it are tagged (hate, as MinionList.onAssist does) until {@code livingPack} hate the hunter, and they run to it.
	 * shortcut: tagged where it stands (no walk out to each and back); upgrade with a walk when the hot party camp's puller is generalised.
	 */
	void gatherPack(Player phantom, Monster focus, PhantomData data)
	{
		if (data.packFocus == focus.getObjectId())
		{
			return;
		}
		data.packFocus = focus.getObjectId();
		int have = 1;
		final List<Monster> free = new ArrayList<>();
		final List<Monster> pulled = new ArrayList<>(); // on it already, besides the focus
		for (Monster other : World.getInstance().getVisibleObjectsInRange(focus, Monster.class, PhantomPartyManager.PULL_GRAB_RANGE))
		{
			if ((other == focus) || other.isDead() || other.isRaid() || other.isRaidMinion() || other.hasMinions() || isPhantomForbiddenTarget(other))
			{
				continue;
			}
			if (other.getMostHated() == phantom)
			{
				have++;
				pulled.add(other);
			}
			else if (!other.isInCombat() && (other.getTarget() == null))
			{
				free.add(other);
			}
		}
		free.sort((a, b) -> Double.compare(a.calculateDistance2D(focus), b.calculateDistance2D(focus)));
		// Hot hunting 2.0: every monster it means to add is judged with the ones already on it, at its HP and MP now; the pull stops at the
		// first that would make the fight one it may not start (FPC-714: the gather pulled past the V2 judgment).
		final boolean solo = PhantomHunterV2.on(data);
		final boolean party = !solo && PhantomHunterV2.partyOn(data);
		for (int i = 0; (i < free.size()) && (have < data.livingPack); i++, have++)
		{
			if (solo || party)
			{
				pulled.add(free.get(i));
				final PhantomHunterV2.Verdict verdict = party ? PhantomHunterV2.judgeParty(phantom, data, focus, pulled) : PhantomHunterV2.judge(phantom, data, focus, pulled);
				if ((verdict == null) || !verdict.allowed())
				{
					break;
				}
			}
			free.get(i).addDamageHate(phantom, 0, 1);
		}
	}

	/** The paperdoll slot of a gear slot, or -1 for the weapon (which simply replaces). */
	private static int livingPaperdollSlot(LivingGear.Slot slot)
	{
		return switch (slot)
		{
			case SHIELD -> Inventory.PAPERDOLL_LHAND;
			case EAR1 -> Inventory.PAPERDOLL_REAR;
			case EAR2 -> Inventory.PAPERDOLL_LEAR;
			case RING1 -> Inventory.PAPERDOLL_RFINGER;
			case RING2 -> Inventory.PAPERDOLL_LFINGER;
			default -> -1;
		};
	}

	/**
	 * Points a living bot's auto potion at the healing potion it should drink next. Out of a fight that is the smallest one it
	 * still carries, as the cold model drinks them (the Lesser ones it bought at a low level first). While monsters are hitting
	 * it, it is the strongest one it carries: a Lesser potion in a losing fight heals too little to matter (FPC-711). Mobius
	 * clears the auto potion once that item runs out, so the hunter ticks call this to move on to the next kind.
	 */
	/**
	 * Logs the healing potions a hunter actually drank since the last second, in both hunts (FPC-714: V2's DRINK is a decision, not a
	 * potion). Counts only drops away from town, so a sale or a warehouse trip is not a potion.
	 */
	private static void notePotionsDrunk(Player phantom, PhantomData data)
	{
		long carried = 0;
		for (int i = 0; i < LIVING_POTION_IDS.length; i++)
		{
			final long count = phantom.getInventory().getInventoryItemCount(LIVING_POTION_IDS[i], -1);
			carried += count;
			if ((data.v2PotionCounts[i] > count) && ((data.v2PotionCounts[i] - count) <= 3))
			{
				data.v2PotionDrunkId = LIVING_POTION_IDS[i]; // the one still healing (FPC-716: V2 counts what is left of it)
				data.v2PotionDrunkAt = System.currentTimeMillis();
			}
			data.v2PotionCounts[i] = count;
		}
		final long before = data.v2PotionsCarried;
		data.v2PotionsCarried = carried;
		if ((before > carried) && ((before - carried) <= 3) && !phantom.isInsideZone(ZoneId.PEACE))
		{
			HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.POTION, (before - carried) + " at " + Math.round(phantom.getCurrentHpPercent()) + "% HP");
		}
	}

	static void livingPickPotion(Player phantom)
	{
		final int id = livingPotionChoice(phantom, isLivingUnderAttack(phantom)); // hit is enough, also while looting (FPC-714)
		if ((id != 0) && (phantom.getAutoUseSettings().getAutoPotionItem() != id))
		{
			phantom.getAutoUseSettings().setAutoPotionItem(id);
			// A bot V2 has drinking at once keeps drinking on the new potion (FPC-717: the switch put it back to its usual percent).
			final PhantomData data = PhantomManager.getInstance()._phantoms.get(phantom.getObjectId());
			phantom.getAutoPlaySettings().setAutoPotionPercent(((data != null) && data.v2Drinking) ? PhantomHunterV2.DRINK_NOW_PERCENT : livingPotionPercent(phantom));
		}
	}

	/**
	 * The potion it drinks: the weakest it carries out of a fight; in one, the strongest off its reuse, else its weakest. Hot hunting 2.0 counts
	 * the same one in its death chance (FPC-717).
	 * @return the potion's item id, 0 when it carries none
	 */
	static int livingPotionChoice(Player phantom, boolean fighting)
	{
		int fallback = 0;
		for (int i = 0; i < LIVING_POTION_IDS.length; i++)
		{
			final int id = LIVING_POTION_IDS[fighting ? (LIVING_POTION_IDS.length - 1 - i) : i];
			if (phantom.getInventory().getInventoryItemCount(id, -1) <= 0)
			{
				continue;
			}
			fallback = id;
			final Item item = phantom.getInventory().getItemByItemId(id);
			if (!fighting || (item == null) || (phantom.getItemRemainingReuseTime(item.getObjectId()) <= 0))
			{
				return id;
			}
		}
		return fallback;
	}

	/** Sets the count of one stackable item in a living bot's inventory, adding or destroying the difference. */
	private static void setLivingItemCount(Player phantom, int itemId, long count)
	{
		final long target = Math.max(0L, Math.min(Integer.MAX_VALUE, count));
		final long current = phantom.getInventory().getInventoryItemCount(itemId, -1);
		if (target > current)
		{
			phantom.getInventory().addItem(ItemProcessType.REWARD, itemId, (int) (target - current), phantom, null);
		}
		else if (target < current)
		{
			phantom.getInventory().destroyItemByItemId(ItemProcessType.DESTROY, itemId, (int) (current - target), phantom, null);
		}
	}

	/**
	 * @return the shot a Living Population bot fires with a weapon of this grade: soulshots, or for a magic weapon the
	 *         spiritshots its row buys (blessed or plain, set by {@link #livingUseShot})
	 */
	static int livingShotIdFor(Player phantom, CrystalType grade, boolean magic)
	{
		if (!magic)
		{
			return soulshotIdFor(grade);
		}
		final PhantomData data = getInstance()._phantoms.get(phantom.getObjectId());
		return ((data != null) && data.livingBlessed) ? blessedSpiritshotIdFor(grade) : spiritshotIdFor(grade);
	}

	/**
	 * Tells a hot Living Population bot which spiritshots its row buys, and moves the stack it carries to that kind (the
	 * hot stock only knows a count). Without this a bot that bought blessed spiritshots fired plain ones while hot and its
	 * row read back plain ones. An autopilot's stacks are the player's own: only the choice is set. Game thread only.
	 * @param phantom the hot character
	 * @param rowShotItem the shot item its row fires (0 when it never bought any)
	 */
	public void livingUseShot(Player phantom, int rowShotItem)
	{
		final PhantomData data = (phantom == null) ? null : _mgr._phantoms.get(phantom.getObjectId());
		if ((data == null) || (data.livingBotId == 0))
		{
			return;
		}
		data.livingBlessed = (rowShotItem >= 3947) && (rowShotItem <= 3952);
		final Weapon weapon = phantom.getActiveWeaponItem();
		if ((weapon == null) || !weapon.isMagicWeapon())
		{
			return;
		}
		final int wanted = livingShotIdFor(phantom, weapon.getCrystalType(), true);
		final int other = data.livingBlessed ? spiritshotIdFor(weapon.getCrystalType()) : blessedSpiritshotIdFor(weapon.getCrystalType());
		phantom.removeAutoSoulShot(other);
		final long moved = phantom.getInventory().getInventoryItemCount(other, -1);
		if ((moved > 0) && !data.autopilot)
		{
			setLivingItemCount(phantom, other, 0);
			setLivingItemCount(phantom, wanted, phantom.getInventory().getInventoryItemCount(wanted, -1) + moved);
		}
		if (phantom.getInventory().getInventoryItemCount(wanted, -1) > 0)
		{
			phantom.addAutoSoulShot(wanted);
		}
	}

	/**
	 * Hands a live Living Population bot to {@link PhantomPartyManager} after it accepted a party invite, the way a
	 * befriended regular is adopted: the party drives it, and every hunter tick and the module's life step stand aside.
	 * @return the party role from its class, or {@code null} if it is not a live Living Population bot
	 */
	public PartyRole adoptLivingForParty(Player bot)
	{
		final PhantomData data = (bot == null) ? null : _mgr._phantoms.get(bot.getObjectId());
		if ((data == null) || (data.livingBotId == 0))
		{
			return null;
		}
		setLivingIdle(bot, false);
		return _mgr.adoptFriendForParty(bot);
	}

	/** @return whether this live character is a Living Population bot serving in a player's party */
	public boolean isLivingRecruit(Player player)
	{
		final PhantomData data = (player == null) ? null : _mgr._phantoms.get(player.getObjectId());
		return (data != null) && data.recruited && (data.livingBotId != 0);
	}

	/**
	 * A Living Population bot's summoning crystals and skill reagents, as its row carries them, given to its live body when it goes hot (3.0's port).
	 * @param phantom its live body
	 * @param crystals the crystals and reagents, by item id
	 */
	public void giveLivingCrystals(Player phantom, Map<Integer, Long> crystals)
	{
		crystals.forEach((id, count) ->
		{
			if (count > 0)
			{
				phantom.getInventory().addItem(ItemProcessType.REWARD, id, (int) Math.min(Integer.MAX_VALUE, count), phantom, null);
			}
		});
	}

	/**
	 * @param phantom a Living Population bot's live body
	 * @return the summoning crystals and skill reagents it holds, by item id (every kind, 0 for none)
	 */
	public Map<Integer, Long> captureLivingCrystals(Player phantom)
	{
		final Map<Integer, Long> out = new HashMap<>();
		for (int id : PhantomServitorRules.CRYSTAL_ITEMS)
		{
			out.put(id, Math.max(0L, phantom.getInventory().getInventoryItemCount(id, -1) - listedInLivingStore(phantom, id)));
		}
		for (int id : reagentItems())
		{
			out.put(id, Math.max(0L, phantom.getInventory().getInventoryItemCount(id, -1) - listedInLivingStore(phantom, id))); // the reagents it bought go back with it too
		}
		return out;
	}

	/** @return the cold row id of a live Living Population bot, or 0 for any other character (an autopilot's is negative) */
	public long livingBotIdOf(Player player)
	{
		final PhantomData data = (player == null) ? null : _mgr._phantoms.get(player.getObjectId());
		return (data == null) ? 0L : data.livingBotId;
	}

	/** @return {@code true} if the player is the live body of a simulation (livingpop) bot. */
	public boolean isLivingPopulation(Player player)
	{
		final PhantomData data = (player == null) ? null : _mgr._phantoms.get(player.getObjectId());
		return (data != null) && (data.livingBotId > 0);
	}

	/**
	 * A living bot's pet, as a player keeps one: called between fights from its collar or flute (never in a town, sitting, casting or in danger),
	 * all of its own food in the bag moved into the pet's inventory (the pet eats from there below its hungry limit, Pet.FeedTask), sent at the
	 * monster its owner fights (SummonAI does not assist on its own), and revived with a resurrection scroll when it dies (the server deletes it
	 * with its collar 20 minutes after death). Game thread only.
	 * shortcut: a summoner keeps to its servitors and never calls a pet, upgrade with the servitor-or-pet verdict (bot pets design, cold side).
	 * @return whether it acted this tick (a summon or a revive)
	 */
	boolean livingTendPet(Player phantom, PhantomData data, boolean danger)
	{
		if (phantom.isDead() || phantom.getPlayerClass().isSummoner())
		{
			return false;
		}
		final Summon summon = phantom.getSummon();
		if ((summon != null) && summon.isPet())
		{
			final Pet pet = summon.asPet();
			if (data.livingIdle && !pet.isDead() && !(_mgr._livingMounts.containsKey(phantom.getObjectId()) && (MountType.findByNpcId(pet.getId()) == MountType.STRIDER)))
			{
				pet.getInventory().transferItemsToOwner(); // its food back to the bag first: a stored pet's inventory is out of the bot's reach
				pet.unSummon(phantom); // out only while it hunts: in town and on the road it would only eat
				return false;
			}
			if (pet.isDead())
			{
				if (phantom.isReviveRequested())
				{
					// The scroll's Resurrection asks the owner to confirm (Player.reviveRequest): a bot has no client to click it, so it answers here.
					if (phantom.isRevivingPet())
					{
						phantom.reviveAnswer(1);
					}
					return false;
				}
				if (danger || phantom.isCastingNow() || phantom.isSitting() || data.resting)
				{
					return false;
				}
				for (int itemId : LIVING_PET_REVIVE_ITEMS)
				{
					final Item scroll = phantom.getInventory().getItemByItemId(itemId);
					final IItemHandler handler = (scroll == null) ? null : ItemHandler.getInstance().getHandler(scroll.getEtcItem());
					if (handler != null)
					{
						final WorldObject before = phantom.getTarget();
						phantom.setTarget(pet);
						try
						{
							if (handler.onItemUse(phantom, scroll, false))
							{
								return true;
							}
						}
						catch (Exception e)
						{
							LOGGER.warning(_mgr.getClass().getSimpleName() + ": pet revive failed for " + phantom.getName() + ": " + e.getMessage());
						}
						phantom.setTarget(before);
						break;
					}
				}
				// shortcut: with no scroll (or one that failed) the pet is revived for free, so a bot never loses it to the 20-minute deletion; upgrade
				// by sending it to town for a scroll in time.
				pet.doRevive();
				return true;
			}
			for (int foodId : pet.getPetData().getFood())
			{
				final Item food = phantom.getInventory().getItemByItemId(foodId);
				if (food != null)
				{
					phantom.getInventory().transferItem(ItemProcessType.TRANSFER, food.getObjectId(), food.getCount(), pet.getInventory(), phantom, pet);
				}
			}
			final WorldObject target = phantom.getTarget();
			if ((target instanceof Monster) && !((Monster) target).isDead() && (phantom.isAttackingNow() || phantom.isCastingNow() || (((Monster) target).getTarget() == phantom)) && !pet.isCastingNow() && ((pet.getAI().getIntention() != Intention.ATTACK) || (pet.getAI().getAttackTarget() != target)))
			{
				pet.doSummonAttack((Monster) target);
			}
			return false;
		}
		if ((summon != null) || data.livingIdle || danger || phantom.isSitting() || phantom.isCastingNow() || phantom.isInsideZone(ZoneId.PEACE))
		{
			return false;
		}
		for (int itemId : LIVING_PET_ITEMS)
		{
			final Item collar = phantom.getInventory().getItemByItemId(itemId);
			final IItemHandler handler = (collar == null) ? null : ItemHandler.getInstance().getHandler(collar.getEtcItem());
			if (handler != null)
			{
				try
				{
					return handler.onItemUse(phantom, collar, false);
				}
				catch (Exception e)
				{
					LOGGER.warning(_mgr.getClass().getSimpleName() + ": pet summon failed for " + phantom.getName() + ": " + e.getMessage());
					return false;
				}
			}
		}
		return false;
	}

	/** @param plan a Living Population bot's cold verdict on the castle manor: the seed it sows on its target, or null for no manor work */
	public void setLivingSow(Player phantom, ManorPlanner.Plan plan)
	{
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		if (data != null)
		{
			data.livingSow = plan;
		}
	}

	/**
	 * Uses a carried Scroll: Recovery that fits the bot's level when it has a death penalty. The scroll's own skill
	 * checks the level band, chaotic state and reuse, so a refused use just leaves the scroll for later. A sitting
	 * bot waits until it stands, so this never fights the town and rest logic that sat it down.
	 * @param phantom the living bot
	 * @return {@code true} when a scroll was used this tick
	 */
	boolean livingRecoverDeathPenalty(Player phantom)
	{
		if ((phantom.getDeathPenaltyBuffLevel() <= 0) || phantom.isDead() || phantom.isSitting() || (phantom.getKarma() > 0) || phantom.isCastingNow())
		{
			return false;
		}
		final int scrollId = recoveryScrollFor(phantom.getLevel());
		final Item scroll = phantom.getInventory().getItemByItemId(scrollId);
		if ((scroll == null) || (scroll.getCount() <= 0) || (scroll.getEtcItem() == null) || (phantom.getItemRemainingReuseTime(scroll.getObjectId()) > 0))
		{
			return false;
		}
		final IItemHandler handler = ItemHandler.getInstance().getHandler(scroll.getEtcItem());
		if (handler == null)
		{
			return false;
		}
		try
		{
			return handler.onItemUse(phantom, scroll, false);
		}
		catch (Exception e)
		{
			LOGGER.warning(PhantomManager.class.getSimpleName() + ": Recovery scroll failed: " + e.getMessage());
			return false;
		}
	}

	/**
	 * At the grocer: a living bot with a death penalty and no Scroll: Recovery for its level buys one at the grocer's
	 * price, when it can afford it. The supervise loop reads it once the bot stands out of danger.
	 * @param phantom the living bot
	 * @return {@code true} when it bought a scroll
	 */
	public boolean livingBuyRecoveryScroll(Player phantom)
	{
		if ((phantom == null) || (phantom.getDeathPenaltyBuffLevel() <= 0) || phantom.isDead() || (phantom.getKarma() > 0))
		{
			return false;
		}
		final int scrollId = recoveryScrollFor(phantom.getLevel());
		final Item carried = phantom.getInventory().getItemByItemId(scrollId);
		if ((carried != null) && (carried.getCount() > 0))
		{
			return false;
		}
		final ItemTemplate template = ItemData.getInstance().getTemplate(scrollId);
		final long price = (template == null) ? 0 : template.getReferencePrice();
		if ((price <= 0) || (phantom.getAdena() < price))
		{
			return false;
		}
		if (!phantom.reduceAdena(ItemProcessType.BUY, (int) price, null, false))
		{
			return false;
		}
		phantom.getInventory().addItem(ItemProcessType.BUY, scrollId, 1, phantom, null);
		return true;
	}

	/**
	 * A living bot buys the Thief Keys its Unlock will spend on its zone's boxes (the cold rule, LivingPopulationManager.chestKeysWanted), at the shop price,
	 * less what it carries. Game thread only.
	 * @param wanted the Thief Keys it wants to carry
	 * @return the adena it spent
	 */
	public long livingBuyChestKeys(Player phantom, long wanted)
	{
		final long unit = LivingPopulationManager.chestKeyPrice(ChestRules.THIEF_KEY);
		if ((phantom == null) || phantom.isDead() || (phantom.getKarma() > 0) || (wanted <= 0) || (unit <= 0) || !phantom.isInsideZone(ZoneId.PEACE))
		{
			return 0; // only in town, where the shop is
		}
		// shortcut: the purchase is not written to the EconomyLedger (as pet food), upgrade by adding a SUPPLIES entry here and in the cold buy.
		final long buy = Math.min(Math.min(Math.max(0, wanted - phantom.getInventory().getInventoryItemCount(ChestRules.THIEF_KEY, -1)), phantom.getAdena() / unit), Integer.MAX_VALUE);
		final long cost = buy * unit; // long math: at most the purse, which is an int's worth of adena
		if ((buy > 0) && (cost <= Integer.MAX_VALUE) && phantom.reduceAdena(ItemProcessType.BUY, (int) cost, null, false))
		{
			phantom.getInventory().addItem(ItemProcessType.BUY, ChestRules.THIEF_KEY, (int) buy, phantom, null);
			return cost;
		}
		return 0;
	}

	/**
	 * A living bot with a pet collar or dragonflute buys, at the shop price, what its pet eats in an hour of fighting (the pet's own battle
	 * feed per 10-second feed tick, Pet.FeedTask, against what one of its foods restores, PetFood) less what it and the pet already carry,
	 * and one revive scroll when it has none. The pet's level is its collar's enchant. Game thread only.
	 * @return the adena it spent
	 */
	public long livingBuyPetFood(Player phantom)
	{
		if ((phantom == null) || phantom.isDead() || (phantom.getKarma() > 0))
		{
			return 0;
		}
		Item collar = null;
		for (int itemId : LIVING_PET_ITEMS)
		{
			collar = (collar != null) ? collar : phantom.getInventory().getItemByItemId(itemId);
		}
		final long[] plan = (collar == null) ? null : petFood(collar.getId(), Math.max(1, collar.getEnchantLevel()));
		final long before = phantom.getAdena();
		if (plan != null)
		{
			final int foodId = (int) plan[0];
			final long wanted = (long) Math.ceil((360.0 * plan[2]) / plan[1]); // 360 feed ticks an hour
			long have = phantom.getInventory().getInventoryItemCount(foodId, -1);
			final Summon summon = phantom.getSummon();
			if ((summon != null) && summon.isPet())
			{
				have += summon.asPet().getInventory().getInventoryItemCount(foodId, -1);
			}
			final long buy = Math.min(Math.max(0, wanted - have), phantom.getAdena() / plan[4]);
			if ((buy > 0) && phantom.reduceAdena(ItemProcessType.BUY, (int) (buy * plan[4]), null, false))
			{
				phantom.getInventory().addItem(ItemProcessType.BUY, foodId, (int) buy, phantom, null);
			}
		}
		Item bugle = null;
		for (int itemId : ColdLife.STRIDER_ITEMS)
		{
			bugle = (bugle != null) ? bugle : phantom.getInventory().getItemByItemId(itemId);
		}
		final long feedPrice = striderFoodPrice();
		final long feed = (bugle == null) ? 0 : BotMounts.foodToBuy(phantom.getInventory().getInventoryItemCount(BotMounts.FOOD, -1), phantom.getAdena(), feedPrice);
		if ((feed > 0) && phantom.reduceAdena(ItemProcessType.BUY, (int) (feed * feedPrice), null, false))
		{
			phantom.getInventory().addItem(ItemProcessType.BUY, BotMounts.FOOD, (int) feed, phantom, null); // the mount eats it by itself when hungry (PetFeedTask)
		}
		boolean hasRevive = false;
		for (int itemId : LIVING_PET_REVIVE_ITEMS)
		{
			hasRevive |= phantom.getInventory().getItemByItemId(itemId) != null;
		}
		final ItemTemplate revive = ItemData.getInstance().getTemplate(LIVING_PET_REVIVE_ITEMS.get(0));
		if (!hasRevive && (revive != null) && (revive.getReferencePrice() > 0) && (phantom.getAdena() >= revive.getReferencePrice()) && phantom.reduceAdena(ItemProcessType.BUY, (int) revive.getReferencePrice(), null, false))
		{
			phantom.getInventory().addItem(ItemProcessType.BUY, revive.getId(), 1, phantom, null);
		}
		return before - phantom.getAdena();
	}

	/** @return adena a Golden Spice costs (the Feed Seller's price, the item's own), 0 when the item is unknown */
	public long spicePrice()
	{
		final ItemTemplate spice = ItemData.getInstance().getTemplate(BeastFeeding.GOLDEN_SPICE);
		return (spice == null) ? 0L : Math.max(0L, spice.getReferencePrice());
	}

	/**
	 * A living bot buys Golden Spices at the shop price, as many as the planner asked for ({@link ColdLife#spicesToBuy}) and its purse allows. Game thread only.
	 * @return the adena it spent
	 */
	public long livingBuySpices(Player phantom, long wanted)
	{
		final long price = spicePrice();
		if ((phantom == null) || phantom.isDead() || (phantom.getKarma() > 0) || (wanted <= 0) || (price <= 0))
		{
			return 0;
		}
		final long buy = Math.min(wanted, phantom.getAdena() / price);
		if ((buy > 0) && phantom.reduceAdena(ItemProcessType.BUY, (int) (buy * price), null, false))
		{
			phantom.getInventory().addItem(ItemProcessType.BUY, BeastFeeding.GOLDEN_SPICE, (int) buy, phantom, null);
			LOGGER.info("LivingPopulation: " + phantom.getName() + " bought " + buy + " Golden Spice for " + (buy * price) + " adena to feed a Beast Farm beast");
			return buy * price;
		}
		return 0;
	}

	/**
	 * What a pet eats, from the server's data: its first food (the pet XML), the fed one of them restores (its PetFood skill's feed x PetFoodRate), the
	 * pet's feed a 10-second feed tick in battle and out of it at this level (Pet.FeedTask), and the food's shop price.
	 * @param collarId the collar or flute
	 * @param level the pet's level
	 * @return {foodId, feedPerFood, feedBattle, feedNormal, price}, or null when the item calls no pet or its food has no feed or price
	 */
	public static long[] petFood(int collarId, int level)
	{
		final PetData pet = PetDataTable.getInstance().getPetDataByItemId(collarId);
		final PetLevelData data = (pet == null) ? null : pet.getPetLevelData(level);
		if ((data == null) || pet.getFood().isEmpty())
		{
			return null;
		}
		final int foodId = pet.getFood().iterator().next();
		final ItemTemplate food = ItemData.getInstance().getTemplate(foodId);
		final SkillHolder[] feeds = (food == null) ? null : food.getSkills();
		final Skill feedSkill = ((feeds == null) || (feeds.length == 0)) ? null : SkillData.getInstance().getSkill(feeds[0].getSkillId(), feeds[0].getSkillLevel());
		final long perFood = (feedSkill == null) ? 0 : (long) feedSkill.getFeed() * RatesConfig.PET_FOOD_RATE;
		return ((perFood > 0) && (food.getReferencePrice() > 0)) ? new long[] {foodId, perFood, data.getPetFeedBattle(), data.getPetFeedNormal(), food.getReferencePrice()} : null;
	}

	/** @return the shop price of one Food for Strider, 0 when the server has no such item */
	public static long striderFoodPrice()
	{
		final ItemTemplate food = ItemData.getInstance().getTemplate(BotMounts.FOOD);
		return (food == null) ? 0L : food.getReferencePrice();
	}

	/** The Scroll: Recovery grade a character of this level can read (LivingSupplies.recoveryScrollFor). */
	public static int recoveryScrollFor(int level)
	{
		return org.l2jmobius.gameserver.livingpop.LivingSupplies.recoveryScrollFor(level);
	}

	/**
	 * @return the leader of the party of living bots this living bot is a member of, or null when it leads, is alone, or
	 *         its party is a player's (a player's party follows its own rules in the party manager)
	 */
	Player livingPartyLeader(Player phantom)
	{
		final Party party = phantom.getParty();
		if (party == null)
		{
			return null;
		}
		final Player leader = party.getLeader();
		return ((leader == null) || (leader == phantom) || leader.isDead() || !livingOnly(party)) ? null : leader;
	}

	/** @return whether this living bot leads a party of living bots, so it waits for its members as an autopilot leader does */
	boolean leadsLivingParty(PhantomData data)
	{
		final Party party = (data.livingBotId == 0) ? null : data.player.getParty();
		return (party != null) && party.isLeader(data.player) && livingOnly(party);
	}

	/**
	 * Hands a hot living bot in a party of living bots to {@link PhantomPartyManager}, with the party's living leader as its
	 * owner, so the party plays like a player's party of recruits (heals, buffs, recharge, res, taunts, MP floors, resting
	 * together, loot) instead of each member following the leader in its own hunter logic. Only while both the bot and its
	 * leader hunt (neither one's life step is driving it). Game thread.
	 * @param member the hot character
	 * @param onRelease run when the party AI lets go of it (left the party, its or its leader's life took over, cooled)
	 * @return whether the party AI drives it now
	 */
	public boolean livingPartyAi(Player member, Runnable onRelease)
	{
		final PhantomData data = _mgr._phantoms.get(member.getObjectId());
		final Party party = member.getParty();
		final Player leader = (party == null) ? null : party.getLeader();
		final PhantomData leaderData = (leader == null) ? null : _mgr._phantoms.get(leader.getObjectId());
		if ((data == null) || (data.livingBotId == 0) || data.autopilot || data.livingIdle || member.isDead() || (leader == null) || (leader == member) || (leaderData == null) || leaderData.autopilot || leaderData.livingIdle || !livingOnly(party))
		{
			return false;
		}
		return PhantomPartyManager.getInstance().joinLivingBotParty(leader, member, onRelease);
	}

	/**
	 * @return whether the party AI may keep driving this living bot for this leader: same party, the leader still leads it,
	 *         is in the world, and neither one's own life step has taken over (town, travel)
	 */
	public boolean livingPartyHolds(Player member, Player leader)
	{
		final PhantomData data = _mgr._phantoms.get(member.getObjectId());
		final PhantomData leaderData = (leader == null) ? null : _mgr._phantoms.get(leader.getObjectId());
		final Party party = member.getParty();
		return (data != null) && (leaderData != null) && !leaderData.autopilot && !data.livingIdle && !leaderData.livingIdle && (party != null) && (party == leader.getParty()) && party.isLeader(leader) && (World.getInstance().findObject(leader.getObjectId()) != null);
	}

	/** @return whether every member of the party is a living bot (no real player or other phantom in it) */
	private boolean livingOnly(Party party)
	{
		for (Player member : party.getMembers())
		{
			final PhantomData other = _mgr._phantoms.get(member.getObjectId());
			if ((other == null) || (other.livingBotId == 0))
			{
				return false;
			}
		}
		return true;
	}

	/**
	 * Puts hot living bots of one bot party into one game party: the first is its leader, the rest join it, with loot
	 * shared at random as players often set it. A member already in another party (a player's) is left there. Game thread.
	 * @param members the hot characters of one bot party, leader first
	 * @return how many of them are in the leader's party afterwards, the leader included
	 */
	public int livingFormParty(List<Player> members)
	{
		if (members.size() < 2)
		{
			return members.size();
		}
		final Player leader = members.get(0);
		try
		{
			if ((leader.isInParty() && !livingOnly(leader.getParty())) || (CursedWeaponsManager.getInstance().checkOwnsWeaponId(leader.getObjectId()) >= 0))
			{
				return 0; // the leader is in a player's party, or bears a cursed weapon (no party, stock rule): no bot party now
			}
			if (!leader.isInParty())
			{
				leader.setParty(new Party(leader, PartyDistributionType.RANDOM));
			}
			for (int i = 1; i < members.size(); i++)
			{
				final Player member = members.get(i);
				if (member.isInParty() && (member.getParty() != leader.getParty()) && livingOnly(member.getParty()))
				{
					member.getParty().removePartyMember(member, PartyMessageType.LEFT); // an old bot party it has left
				}
				if (member.isInParty() || (CursedWeaponsManager.getInstance().checkOwnsWeaponId(member.getObjectId()) >= 0))
				{
					continue; // already with the leader, or in a player's party; a cursed weapon's bearer cannot be in a party (stock rule)
				}
				if (leader.getParty().getMemberCount() < 9)
				{
					member.joinParty(leader.getParty());
				}
			}
			return leader.isInParty() ? leader.getParty().getMemberCount() : 1;
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to form a living bot party under " + leader.getName() + ": " + e.getMessage());
			return 0;
		}
	}

	/**
	 * Takes a hot living bot out of a party of living bots (its row left the bot party). A player's party is left alone.
	 * @param phantom the hot character
	 */
	public void livingLeaveParty(Player phantom)
	{
		final Party party = phantom.getParty();
		if ((party != null) && livingOnly(party)) // a player's party is the party manager's to change
		{
			party.removePartyMember(phantom, PartyMessageType.LEFT);
		}
	}

	/**
	 * @return the live (Living Population) bots that a real Olympiad game holds or just held: in a stadium, with a teleport of the game's to finish, or signed
	 *         up and picked for a game. The bot signs itself up in the handoff; this is the fight side.
	 */
	public List<Player> livingInOlympiad()
	{
		final List<Player> out = new ArrayList<>();
		for (PhantomData data : _mgr._phantoms.values())
		{
			final Player player = data.player;
			if ((data.livingBotId != 0) && !data.autopilot && (player != null) && (data.olyInMatch || (data.olyTeleportSeenAt != 0) || player.isInOlympiadMode() || (LivingPopulationManager.getInstance().isOlympiadHeld(data.livingBotId) && (PhantomOlympiadBridge.stage(player) == 2))))
			{
				out.add(player);
			}
		}
		return out;
	}

	/** One tick of a live bot's real Olympiad game (see {@link PhantomManager#olympiadMatchTick}), from PhantomOlympiadManager's tick. */
	public void serviceLivingOlympian(Player bot, long now)
	{
		final PhantomData data = _mgr._phantoms.get(bot.getObjectId());
		if ((data == null) || (data.livingBotId == 0) || data.autopilot)
		{
			return;
		}
		try
		{
			_mgr.olympiadMatchTick(bot, data, now);
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Olympiad game error for live bot " + bot.getName() + ": " + e.getMessage());
		}
	}
}
