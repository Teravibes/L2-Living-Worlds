/*
 * Copyright (c) 2013 L2jMobius
 *
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import static org.l2jmobius.gameserver.livingpop.HotColdHandoff.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.livingpop.HotColdHandoff.*;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.managers.PhantomBuffs;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.olympiad.PhantomOlympiadBridge;
import org.l2jmobius.gameserver.model.sevensigns.SevenSigns;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;

/** Copying state between a hot character and its cold row: carried items, pets, manor items, gear, augments, Seven Signs, supplies. Bodies moved unchanged from {@link HotColdHandoff}; state stays in the handoff. */
final class LivingStateCapture
{
	private final HotColdHandoff _mgr;

	LivingStateCapture(HotColdHandoff owner)
	{
		_mgr = owner;
	}

	static String slotName(BodyPart part)
	{
		switch (part)
		{
			case R_HAND:
			case LR_HAND:
			{
				return "weapon";
			}
			case L_HAND:
			{
				return "shield";
			}
			case HEAD:
			{
				return "head";
			}
			case CHEST:
			{
				return "chest";
			}
			case FULL_ARMOR:
			{
				return "full armor";
			}
			case LEGS:
			{
				return "legs";
			}
			case GLOVES:
			{
				return "gloves";
			}
			case FEET:
			{
				return "feet";
			}
			case NECK:
			{
				return "necklace";
			}
			case R_EAR:
			case L_EAR:
			case LR_EAR:
			{
				return "earring";
			}
			case R_FINGER:
			case L_FINGER:
			case LR_FINGER:
			{
				return "ring";
			}
			case BACK:
			{
				return "cloak";
			}
			case UNDERWEAR:
			{
				return "underwear";
			}
			default:
			{
				return "other";
			}
		}
	}

	/**
	 * Gives a bot going hot what it carried cold (section 7): its death penalty, its charges, its self buffs with their time
	 * left, and its servitor (summoned through its own skill's Summon effect, its crystals paid while cold) at its HP, MP and
	 * life left.
	 */
	static void applyCarried(Player phantom, CarriedState state)
	{
		// Its death penalty as cold left it (deaths there, scrolls read in town).
		while (phantom.getDeathPenaltyBuffLevel() < Math.min(15, state.penalty()))
		{
			phantom.increaseDeathPenaltyBuffLevel();
		}
		while (phantom.getDeathPenaltyBuffLevel() > state.penalty())
		{
			phantom.reduceDeathPenaltyBuffLevel();
		}
		if (state.charges() > 0)
		{
			phantom.increaseCharges(state.charges(), state.charges());
		}
		for (CarriedState.Buff buff : state.buffs())
		{
			final org.l2jmobius.gameserver.model.skill.Skill skill = org.l2jmobius.gameserver.data.xml.SkillData.getInstance().getSkill(buff.skillId(), buff.level());
			if ((skill != null) && (buff.remainingMs() >= 1000) && !phantom.isAffectedBySkill(buff.skillId()))
			{
				skill.applyEffects(phantom, phantom, false, false, false, (int) (buff.remainingMs() / 1000));
			}
		}
		final CarriedState.Servitor carried = state.servitor();
		if ((carried != null) && !phantom.hasSummon())
		{
			final org.l2jmobius.gameserver.model.skill.Skill summon = phantom.getKnownSkill(carried.summonSkill());
			if (summon != null)
			{
				summon.applyEffects(phantom, phantom); // the Summon effect calls it at full and spawns it beside its owner
				final org.l2jmobius.gameserver.model.actor.Summon out = phantom.getSummon();
				if (out instanceof org.l2jmobius.gameserver.model.actor.instance.Servitor servitor)
				{
					servitor.setCurrentHp(Math.max(1, Math.min(servitor.getMaxHp(), carried.hp())));
					servitor.setCurrentMp(Math.max(0, Math.min(servitor.getMaxMp(), carried.mp())));
					servitor.setLifeTimeRemaining((int) Math.max(1000, Math.min(servitor.getLifeTime(), carried.lifeMs())));
				}
			}
		}
	}

	/** @return what a live bot carries back cold: its charges, its own self buffs with their time left, and its servitor if one is out */
	private static CarriedState captureCarried(Player player)
	{
		final List<CarriedState.Buff> buffs = new ArrayList<>();
		for (org.l2jmobius.gameserver.model.skill.BuffInfo info : player.getEffectList().getEffects())
		{
			final org.l2jmobius.gameserver.model.skill.Skill skill = info.getSkill();
			if ((info.getEffector() == player) && !skill.isToggle() && !skill.isPassive() && !skill.isDebuff() && (skill.getTargetType() == org.l2jmobius.gameserver.model.skill.targets.TargetType.SELF) && (info.getTime() > 0))
			{
				buffs.add(new CarriedState.Buff(skill.getId(), skill.getLevel(), info.getTime() * 1000L));
			}
		}
		CarriedState.Servitor servitor = null;
		if ((player.getSummon() instanceof org.l2jmobius.gameserver.model.actor.instance.Servitor out) && !out.isDead() && (out.getReferenceSkill() > 0))
		{
			servitor = new CarriedState.Servitor(out.getReferenceSkill(), out.getCurrentHp(), out.getCurrentMp(), out.getLifeTimeRemaining());
		}
		return new CarriedState(player.getCharges(), List.copyOf(buffs), servitor, player.getDeathPenaltyBuffLevel());
	}

	/** @return the summoning crystals and skill reagents a bot carries in its row, by item id */
	static Map<Integer, Long> crystalsOf(ColdBot bot)
	{
		final Map<Integer, Long> out = new HashMap<>();
		for (int crystal : org.l2jmobius.gameserver.managers.PhantomServitorRules.CRYSTAL_ITEMS)
		{
			final long count = bot.getItems().carried().getOrDefault(crystal, 0L);
			if (count > 0)
			{
				out.put(crystal, count);
			}
		}
		for (int reagent : org.l2jmobius.gameserver.managers.PhantomManager.reagentItems())
		{
			final long count = bot.getItems().carried().getOrDefault(reagent, 0L);
			if (count > 0)
			{
				out.put(reagent, count); // its skill reagents (Spirit Ore, Cursed Bone ...) go with it as well
			}
		}
		return out;
	}

	/**
	 * The live character holds the Proofs of Catching a Fish its row carries (fishing's reward, spent on the Fishing Guild's skills in town). The row stays the truth: the town visit
	 * changes it, and the live count follows it here. Game thread.
	 */
	static void mirrorProofs(ColdBot bot, Player player)
	{
		final long row = bot.getItems().held().getOrDefault(FishRewards.PROOF, 0L); // bag and warehouse: the live character carries both
		final long live = player.getInventory().getInventoryItemCount(FishRewards.PROOF, -1);
		if (row > live)
		{
			player.getInventory().addItem(ItemProcessType.REWARD, FishRewards.PROOF, (int) Math.min(Integer.MAX_VALUE, row - live), player, null);
		}
		else if (live > row)
		{
			player.getInventory().destroyItemByItemId(ItemProcessType.DESTROY, FishRewards.PROOF, (int) Math.min(Integer.MAX_VALUE, live - row), player, null);
		}
	}

	/** @return the pet items a bot holds in its row, bag and warehouse (a town visit stores kept items; the cold pet reads both), by item id (ColdLife.PET_KEPT, PET_FOODS, PET_REVIVE_ITEMS), its Beast Farm spices, its chest keys (ChestRules.CARRIED) and its Dimensional Fragments (Q634, the rift entry) */
	static Map<Integer, Long> petItemsOf(ColdBot bot)
	{
		final Map<Integer, Long> out = new HashMap<>();
		for (List<Integer> ids : List.of(ColdLife.PET_KEPT, ColdLife.PET_FOODS, ColdLife.PET_REVIVE_ITEMS, BeastFeeding.SPICES, ChestRules.CARRIED, List.of(DimensionalRifts.FRAGMENT)))
		{
			for (int id : ids)
			{
				final long count = bot.getItems().held().getOrDefault(id, 0L);
				if (count > 0)
				{
					out.put(id, count);
				}
			}
		}
		final long crystals = bot.getItems().carried().getOrDefault(BotMounts.WYVERN_CRYSTAL, 0L);
		if ((crystals > 0) && (ClanHooks.castleTown(bot) != null))
		{
			out.put(BotMounts.WYVERN_CRYSTAL, crystals); // a castle lord's wyvern fee goes with it (the script takes it from the live bag, read back at capture)
		}
		return out;
	}

	/** @return the collar, flute or bugle the character holds, or null */
	private static org.l2jmobius.gameserver.model.item.instance.Item collarOf(Player player)
	{
		// shortcut: the first match wins, so a bot holding a collar and a bugle syncs the collar (the model has one pet slot), upgrade with a slot per pet.
		for (int id : ColdLife.PET_KEPT)
		{
			final org.l2jmobius.gameserver.model.item.instance.Item collar = player.getInventory().getItemByItemId(id);
			if (collar != null)
			{
				return collar;
			}
		}
		return null;
	}

	/**
	 * Puts the row's pet level and experience in the server's pets row of the collar the character holds (made for a collar earned cold), and on the
	 * collar's enchant, so the pet it calls is the one it hunted with cold (Pet.restore reads that row).
	 */
	static void syncPet(ColdBot bot, Player player)
	{
		// shortcut: it returns early while any summon is out, so a bugle given while a non-pet servitor is out gets no level or pets row (harmless for a mount), upgrade by unsummoning first.
		final org.l2jmobius.gameserver.model.item.instance.Item collar = collarOf(player);
		final long[] state = LivingPopulationManager.petState(bot);
		final org.l2jmobius.gameserver.data.holders.PetData data = (collar == null) ? null : org.l2jmobius.gameserver.data.xml.PetDataTable.getInstance().getPetDataByItemId(collar.getId());
		final org.l2jmobius.gameserver.data.holders.PetLevelData level = ((data == null) || (state == null)) ? null : data.getPetLevelData((int) state[0]);
		if ((level == null) || (player.getSummon() != null))
		{
			return;
		}
		collar.setEnchantLevel((int) state[0]);
		collar.updateDatabase();
		try (java.sql.Connection con = org.l2jmobius.commons.database.DatabaseFactory.getConnection();
			java.sql.PreparedStatement ps = con.prepareStatement("INSERT INTO pets (item_obj_id,name,level,curHp,curMp,exp,sp,fed,ownerId,restore) VALUES (?,NULL,?,?,?,?,0,?,?,'false') ON DUPLICATE KEY UPDATE level=VALUES(level),exp=VALUES(exp)"))
		{
			ps.setInt(1, collar.getObjectId());
			ps.setInt(2, (int) state[0]);
			ps.setDouble(3, level.getPetMaxHP());
			ps.setDouble(4, level.getPetMaxMP());
			ps.setLong(5, state[1]);
			ps.setInt(6, level.getPetMaxFeed());
			ps.setInt(7, player.getObjectId());
			ps.executeUpdate();
		}
		catch (java.sql.SQLException e)
		{
			LOGGER.warning("LivingPopulation: could not set the pet of " + bot.getName() + ": " + e.getMessage());
		}
	}

	/** Reads the pet's level and experience back to the row: from the pet out, else from the server's pets row of the collar. */
	private static void capturePet(ColdBot bot, Player player)
	{
		if ((player.getSummon() != null) && player.getSummon().isPet())
		{
			final org.l2jmobius.gameserver.model.actor.instance.Pet pet = player.getSummon().asPet();
			bot.setPet(pet.getLevel() + ":" + pet.getStat().getExp());
			return;
		}
		final org.l2jmobius.gameserver.model.item.instance.Item collar = collarOf(player);
		if (collar == null)
		{
			return;
		}
		try (java.sql.Connection con = org.l2jmobius.commons.database.DatabaseFactory.getConnection();
			java.sql.PreparedStatement ps = con.prepareStatement("SELECT level, exp FROM pets WHERE item_obj_id=?"))
		{
			ps.setInt(1, collar.getObjectId());
			try (java.sql.ResultSet rs = ps.executeQuery())
			{
				if (rs.next())
				{
					bot.setPet(rs.getInt("level") + ":" + rs.getLong("exp"));
				}
			}
		}
		catch (java.sql.SQLException e)
		{
			LOGGER.warning("LivingPopulation: could not read the pet of " + bot.getName() + ": " + e.getMessage());
		}
	}

	/** @return whether the item is one the live character keeps for manor work: the Harvester and the manor's seeds */
	private static boolean isManorItem(int itemId)
	{
		return org.l2jmobius.gameserver.config.GeneralConfig.ALLOW_MANOR && ((itemId == ManorPlanner.HARVESTER) || (org.l2jmobius.gameserver.managers.CastleManorManager.getInstance().getSeed(itemId) != null));
	}

	/** @return the Harvester and seeds the row's bag holds, by item id */
	static Map<Integer, Long> manorItemsOf(ColdBot bot)
	{
		final Map<Integer, Long> out = new HashMap<>();
		bot.getItems().carried().forEach((id, count) ->
		{
			if ((count > 0) && isManorItem(id))
			{
				out.put(id, count);
			}
		});
		return out;
	}

	/** The seeds and Harvester the live character holds replace the row's (it sowed seeds and bought none): the character is the truth while it is live. */
	private static void captureManorItems(ColdBot bot, Player player)
	{
		final Map<Integer, Long> live = new HashMap<>();
		for (org.l2jmobius.gameserver.model.item.instance.Item item : player.getInventory().getItems())
		{
			if (isManorItem(item.getId()))
			{
				live.merge(item.getId(), (long) item.getCount(), Long::sum);
			}
		}
		final Map<Integer, Long> row = manorItemsOf(bot);
		for (Map.Entry<Integer, Long> entry : live.entrySet())
		{
			final long had = row.getOrDefault(entry.getKey(), 0L);
			if (entry.getValue() > had)
			{
				bot.getItems().takeIn(entry.getKey(), entry.getValue() - had);
			}
			else if (entry.getValue() < had)
			{
				bot.getItems().remove(entry.getKey(), had - entry.getValue());
			}
		}
		row.forEach((id, count) ->
		{
			if (!live.containsKey(id))
			{
				bot.getItems().remove(id, count); // none left on the character
			}
		});
	}

	/** The pet items and chest keys the live character holds replace the row's (the keys it spent opening chests are gone): its pet ate food and used scrolls, and it bought more (PhantomManager.livingBuyPetFood). */
	private void capturePetItems(ColdBot bot, Player player)
	{
		if ((player.getSummon() != null) && player.getSummon().isPet())
		{
			// The food it gave its pet comes back to its bag first, so the row counts it (the pet's own inventory stays with the pet).
			final org.l2jmobius.gameserver.model.actor.instance.Pet pet = player.getSummon().asPet();
			for (int foodId : ColdLife.PET_FOODS)
			{
				final org.l2jmobius.gameserver.model.item.instance.Item food = pet.getInventory().getItemByItemId(foodId);
				if (food != null)
				{
					pet.getInventory().transferItem(ItemProcessType.TRANSFER, food.getObjectId(), food.getCount(), player.getInventory(), player, pet);
				}
			}
		}
		for (List<Integer> ids : List.of(ColdLife.PET_KEPT, ColdLife.PET_FOODS, ColdLife.PET_REVIVE_ITEMS, BeastFeeding.SPICES, ChestRules.CARRIED, List.of(DimensionalRifts.FRAGMENT)))
		{
			for (int id : ids)
			{
				// The live count replaces what the row holds in bag and warehouse together (both were handed over), so an item stored cold is not counted twice.
				bot.getItems().setHeld(id, player.getInventory().getInventoryItemCount(id, -1));
			}
		}
		// The B-grade crystals of a wyvern ride: the script took the fee from the live bag, and the bag review sold the spare (all of them once the castle is lost), so the live count replaces the row's for whoever the row handed them to.
		final long liveCrystals = player.getInventory().getInventoryItemCount(BotMounts.WYVERN_CRYSTAL, -1);
		final long rowCrystals = bot.getItems().carried().getOrDefault(BotMounts.WYVERN_CRYSTAL, 0L);
		final long crystals = BotMounts.wyvernCrystalsReadBack(_mgr._crystalsGiven.contains(bot.getId()), ClanHooks.castleTown(bot) != null, liveCrystals, rowCrystals);
		if (crystals > rowCrystals)
		{
			bot.getItems().takeIn(BotMounts.WYVERN_CRYSTAL, crystals - rowCrystals);
		}
		else if (crystals < rowCrystals)
		{
			bot.getItems().remove(BotMounts.WYVERN_CRYSTAL, rowCrystals - crystals);
		}
	}

	/**
	 * The optional free buff suite: what an NPC buffer would cast, on the live bot and its servitor, put back whenever part of it is gone (it ran out, or a
	 * death took it), as a player would visit the buffer again. Off by default: bots then have only the buffs they cast or are given.
	 */
	static void keepBuffSuite(Player player)
	{
		if (player.isDead())
		{
			return;
		}
		if (PhantomBuffs.lacksFullBuffs(player))
		{
			final PlayerClass playerClass = PlayerClass.getPlayerClass(player.getPlayerClass().getId());
			PhantomBuffs.applyFullBuffs(player, (playerClass != null) && (PhantomManager.roleForClass(playerClass) == PhantomManager.PartyRole.TANK));
		}
		final Summon pet = player.getSummon();
		if ((pet != null) && pet.isServitor() && !pet.isDead() && PhantomBuffs.lacksFullBuffs(pet))
		{
			PhantomBuffs.applyFullBuffsToServitor(pet);
		}
	}

	/** Copies the shots (for its weapon), potions of each kind, Scrolls of Escape and arrows the character carries into its row. */
	static void captureSupplies(ColdBot bot, Player player)
	{
		final long[] consumables = PhantomManager.getInstance().captureLivingConsumables(player);
		bot.setShotItem((int) consumables[5 + LivingSupplies.POTION_IDS.length]);
		bot.setSoulshots(consumables[0]); // capture what the bot actually used while hot
		for (int i = 0; i < LivingSupplies.POTION_IDS.length; i++)
		{
			bot.setPotionCount(LivingSupplies.POTION_IDS[i], consumables[3 + i]); // each kind it still carries
		}
		bot.setEscapes(consumables[2]);
		bot.setArrows((int) consumables[3 + LivingSupplies.POTION_IDS.length], consumables[4 + LivingSupplies.POTION_IDS.length]);
	}

	/** The winner's tokens the live character holds go into the row (and leave the character, so no later read counts them twice), as the pet items are read back. Caller holds the bot's monitor. */
	static void captureOlympiadTokens(ColdBot bot, Player player)
	{
		final int item = org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.reward(false)[0];
		final int count = (item <= 0) ? 0 : (int) Math.min(Integer.MAX_VALUE, player.getInventory().getInventoryItemCount(item, -1));
		if ((count > 0) && player.destroyItemByItemId(ItemProcessType.TRANSFER, item, count, null, false))
		{
			HotOlympiad.takeTokens(bot, item, count);
		}
	}

	/**
	 * Makes the row's registration a real one in the server's Seven Signs, so the dungeon gatekeepers and the server's own ejection treat the body as a member of
	 * its side: a new member is registered (Dusk is refused when its own clan holds a castle, checked here on the live clan), and a member that changed sides
	 * while cold (the no-schedule mode, ColdLife.joinSide) is moved over with its seal vote.
	 */
	void mirrorSigns(ColdBot bot, Player phantom)
	{
		final SevenSignsRules.State state = ColdLife.signsState();
		if ((bot.getId() > 0) && ColdLife.isMember(bot, state)) // never a real player's character on autopilot (negative id): its registration is its own
		{
			final SevenSigns signs = SevenSigns.getInstance();
			final int side = bot.getSignsCabal();
			final int server = signs.getPlayerCabal(phantom.getObjectId());
			final boolean voted = (server != SevenSignsRules.CABAL_NULL) && (signs.getPlayerSeal(phantom.getObjectId()) != SevenSigns.SEAL_NULL); // an older registration with a vote
			if (server == SevenSignsRules.CABAL_NULL)
			{
				if ((side == SevenSignsRules.CABAL_DUSK) && state.castleDusk() && (phantom.getClan() != null) && (phantom.getClan().getCastleId() > 0))
				{
					bot.setSigns(0, 0); // the server would have refused it
					ColdLife.duskRefused(bot, state.cycle());
				}
				else
				{
					signs.setLivingMember(phantom.getObjectId(), side); // its side only: no vote in the server's seal count
				}
			}
			else if ((server != side) || voted)
			{
				signs.setLivingMember(phantom.getObjectId(), side);
			}
		}
	}

	/** Reads the registration back: the server's Seven Signs are the truth for a body (its side and seal, else none). */
	private void captureSigns(ColdBot bot, Player player)
	{
		final SevenSignsRules.State state = ColdLife.signsState();
		final SevenSigns signs = SevenSigns.getInstance();
		final int server = signs.getPlayerCabal(player.getObjectId());
		if ((state != null) && (server != SevenSignsRules.CABAL_NULL))
		{
			final int seal = signs.getPlayerSeal(player.getObjectId());
			bot.setSigns((seal == SevenSigns.SEAL_NULL) ? SevenSignsRules.SEAL_STRIFE : seal, state.cycle()); // a bot casts no real vote; its own (the bots' Strife contest) is Strife
			bot.setSignsSide(server, bot.getSignsRound());
		}
		else if (state != null)
		{
			bot.setSigns(0, 0);
		}
	}

	void captureForShutdown(ColdBot bot, Player player, long now)
	{
		final HotColdHandoff.Held drafted = _mgr._drafted.get(bot.getId());
		if (drafted != null)
		{
			// In a PvP event: everything is captured except what the event makes false, the place and health the row had before it.
			capture(bot, player, now);
			drafted.place().restore(bot);
			return;
		}
		final Signed signed = _mgr._olympiad.get(bot.getId());
		if (signed != null)
		{
			final HotOlympiad.Stage stage = olympiadStage(signed, player);
			if (stage == HotOlympiad.Stage.QUEUED)
			{
				PhantomOlympiadBridge.unregister(player); // out of the server's queue before the character goes
			}
			else if (stage == HotOlympiad.Stage.IN_GAME)
			{
				// Everything is captured (level, experience, SP, purse, items, tokens) except what the stadium makes false: the row keeps the place,
				// health and trip it had before the game (the last refresh skipped the game, so these are the last known).
				final HotOlympiad.Place before = HotOlympiad.Place.of(bot);
				capture(bot, player, now);
				before.restore(bot);
				return;
			}
		}
		capture(bot, player, now);
	}

	void capture(ColdBot bot, Player player, long now)
	{
		_mgr.closeLiveStore(bot, player); // cooling, shutdown or logout: the unsold goods go back to the row's bag before the character is read
		captureLive(bot, player, now);
	}

	/** The capture of a bot that stays hot: a store it sits in stays open (its goods are not loot, see {@code livingReviewBag}). */
	void captureLive(ColdBot bot, Player player, long now)
	{
		bot.setEmergencyTrip(false); // asked and answered in one live() pass; never stale
		bot.takeTrained(); // a hot bot is not rolled for a cold train
		final boolean sameClass = _mgr.onRowClass(bot, player);
		if (sameClass)
		{
			final int level = player.getLevel();
			bot.setLevel(level);
			bot.setExpIntoLevel(Math.max(0L, player.getExp() - ExperienceData.getInstance().getExpForLevel(level)));
		}
		final LivingClans clans = _mgr._clans;
		if (clans != null)
		{
			clans.collect(bot, player); // a Blood Mark it picked up for real leaves the character for the clan warehouse
		}
		if ((clans != null) && (player.getAdena() > bot.getAdena()))
		{
			// A real deposit: the tithe leaves the character's inventory and waits to enter the clan warehouse.
			final long paid = clans.tithe(bot, player.getAdena() - bot.getAdena(), player.getAdena());
			if (paid > 0L)
			{
				player.reduceAdena(ItemProcessType.TRANSFER, (int) paid, null, false);
			}
		}
		EconomyLedger.get().livePlay(bot, bot.getAdena(), player.getAdena(), now); // shortcut: adena from its private store sales is booked as live play income, not as a store sale, until the ledger gets a store flow
		bot.setAdena(player.getAdena()); // capture the shared purse (hot earnings/spends) back to the row
		if (player.getPkKills() > bot.getPkKills())
		{
			bot.getDecisions().add(now, null, "Killed a player unflagged: a PK, karma " + player.getKarma() + ", PK count " + player.getPkKills());
			LOGGER.info("LivingPopulation: " + bot.getName() + " (live) made a PK: karma " + player.getKarma() + ", PK count " + player.getPkKills() + ".");
		}
		final org.l2jmobius.gameserver.model.actor.holders.player.CursedWeapon cursed = player.isCursedWeaponEquipped() ? org.l2jmobius.gameserver.managers.CursedWeaponsManager.getInstance().getCursedWeapon(player.getCursedWeaponEquippedId()) : null;
		if ((cursed != null) && cursed.isActivated() && (cursed.getPlayerId() == player.getObjectId()))
		{
			// A cursed weapon's bearer shows the weapon's karma (9999999) and no PKs while it holds it. The row keeps its own, which the weapon gives
			// back when it leaves; the weapon's karma kept in the row stayed after the weapon was gone (FPC-612).
			bot.setKarma(cursed.getPlayerKarma());
			bot.setPkKills(cursed.getPlayerPkKills());
		}
		else
		{
			bot.setKarma(player.getKarma()); // the server's own karma rules ran on the character: the row follows
			bot.setPkKills(player.getPkKills());
		}
		if ((bot.getSkills() != null) && sameClass)
		{
			bot.setSp(player.getSp()); // SP earned for real, spent only at the trainer (the row's skills are the source of truth)
		}
		if ((_mgr._life != null) && (_mgr._life.hennas() != null) && sameClass) // (another class's symbols are never written into this class's row)
		{
			bot.setHennas(String.join(",", PhantomManager.getInstance().livingHennasOf(player).stream().map(String::valueOf).toList())); // the live symbols are the truth between ticks
		}
		if (sameClass)
		{
			captureGear(bot, player, now); // upgrades first, then capture supplies matching the resulting weapon
			captureSupplies(bot, player); // (another class's shots and arrows are never written into this class's row)
		}
		if (PhantomManager.livingBuysCrystals())
		{
			// The summoning crystals it still holds replace the row's (the live summons and upkeep spent the rest).
			PhantomManager.getInstance().captureLivingCrystals(player).forEach((crystal, count) ->
			{
				final long had = bot.getItems().carried().getOrDefault(crystal, 0L);
				if (count > had)
				{
					bot.getItems().takeIn(crystal, count - had);
				}
				else if (count < had)
				{
					bot.getItems().remove(crystal, had - count);
				}
			});
		}
		capturePetItems(bot, player);
		captureManorItems(bot, player);
		PhantomManager.getInstance().setLivingSow(player, ColdLife.manorPlan(bot, false)); // its cold verdict on sowing, for the live hunt
		capturePet(bot, player);
		if (!_mgr._pilots.contains(bot.getId())) // never a player's own character on autopilot: its Noblesse Gate Passes are its player's, not a bot's winnings
		{
			captureOlympiadTokens(bot, player); // the winner's tokens of a real Olympiad game
		}
		if (_mgr._carryHpMp)
		{
			// The cold fight loop carries on from the HP and MP the character has (a dead one comes back whole after its recovery).
			bot.setSimHp(player.isDead() ? -1 : player.getCurrentHp());
			bot.setSimMp(player.isDead() ? -1 : player.getCurrentMp());
			bot.setCarriedState(player.isDead() ? CarriedState.NONE.withPenalty(player.getDeathPenaltyBuffLevel()) : captureCarried(player)); // a dead bot keeps only its death penalty
		}
		captureSigns(bot, player);
		if (!player.isInsideZone(ZoneId.CLAN_HALL)) // in its clan's hall the row keeps the town's arrival point (a spawn or the exit from the hall would land inside)
		{
			bot.setX(player.getX());
			bot.setY(player.getY());
			bot.setZ(player.getZ());
		}
		// The Newbie Helper's buffs it still has on the character set the row's (the level they were cast at is kept).
		final long buffLeft = PhantomManager.getInstance().livingNewbieBuffLeft(player);
		if (buffLeft > 0L)
		{
			bot.setNewbieBuff(now + buffLeft, (bot.getNewbieBuffLevel() > 0) ? bot.getNewbieBuffLevel() : bot.getLevel());
		}
		else
		{
			bot.setNewbieBuff(0L, 0); // gone on the character (ran out, a death): the row matches, since activation put the row's buffs on it
		}

		final TravelLeg leg = bot.getLeg();
		if ((leg != null) && !ColdLife.isHunting(bot.getActivity()))
		{
			final Point here = new Point(player.getX(), player.getY(), player.getZ());
			final ColdLife.Context life = _mgr._life;
			if (HandoffPolicy.keepsLegWhileLive(bot.getActivity()))
			{
				// FPC-859: a fishing trip is a stay at its spot by the water, which the bot may still be walking to. Moved to where it stands (as a
				// stay is below), the trip lost its water at the next scan: the bot took itself for arrived and stood there with no rod.
			}
			else if (leg.from().equals(leg.to()) || (life == null))
			{
				bot.setLeg(new TravelLeg(here, here, leg.startAt(), leg.endAt()));
			}
			else if ((ColdLife.TO_ZONE.equals(bot.getActivity()) || ColdLife.TO_ENTRANCE.equals(bot.getActivity())) && (HandoffPolicy.planarDistance(here.x(), here.y(), leg.from().x(), leg.from().y()) > TELEPORT_START_RANGE))
			{
				// Still walking up to the gatekeeper: the trip begins with the teleport, so it keeps its start and its time.
			}
			else if (ColdLife.CLASS_MASTER.equals(bot.getActivity()) || ColdLife.VILLAGE_MASTER.equals(bot.getActivity()) || ColdLife.TRAINER.equals(bot.getActivity()) || ColdLife.NEWBIE_GUIDE.equals(bot.getActivity()) || ColdLife.SIGNS_PRIEST.equals(bot.getActivity()))
			{
				// The visit keeps its end time: the bot stands before the NPC, never on it, so a walk re-timed from here to the
				// NPC would always end a moment from now and the visit (and its overtime) would never be over.
				bot.setLeg(new TravelLeg(here, leg.to(), leg.startAt(), leg.endAt()));
			}
			else
			{
				bot.setLeg(TravelLeg.walk(here, leg.to(), now, ColdLife.travelSpeed(bot, life.travel().moveSpeed()))); // a ride goes on at the strider's speed
			}
		}
	}

	/**
	 * While live, every scan: puts on the better pieces it picked up (a ring, a helmet) without waiting until it cools, and
	 * records what it wears on the row. With item storage the rest of its loot moves into the row's bag under the cold
	 * bag rules (3.0's: slots, the weight cap, leaving its least valuable slot behind for better loot, or the new loot
	 * where it lay), so a live bot's bag fills, goes to town and drops loot exactly as a cold one's does.
	 */
	void wearPickedUp(ColdBot bot, Player player, long now)
	{
		final ColdLife.Context life = _mgr._life;
		final ColdLife.GearShop shop = (life == null) ? null : life.gear();
		if ((shop == null) || (bot.getGear() == null) || (World.getInstance().findObject(player.getObjectId()) == null) || !_mgr.onRowClass(bot, player))
		{
			return;
		}
		final boolean intake = life.storage() != null;
		wearGifts(bot, player, shop, now);
		final LivingGear.Fit fit = ColdLife.fitOf(bot, shop);
		final PhantomManager.LivingBag bag = PhantomManager.getInstance().livingReviewBag(player, shop.items(), shop::wearable, (g, f, i) -> ColdLife.hotDrops(bot, shop, _mgr._pilots.contains(bot.getId()), player.getLevel(), g, f, i), intake, !_mgr._pilots.contains(bot.getId())); // a pilot weighs everything at +0, as on main
		for (LivingGear.Change change : bag.worn())
		{
			bot.getDecisions().add(now, null, "Picked up " + LivingGear.describe(change, fit) + " and put it on");
		}
		if (intake && !bag.items().isEmpty())
		{
			takeLoot(bot, bag.items(), life, now);
			bot.takeSpares(bag.spares()); // its enchanted and augmented pieces keep that in the row's bag (FPC-484)
		}
		if (!bag.worn().isEmpty())
		{
			ColdLife.setLiveGear(bot, PhantomManager.getInstance().livingGearOf(player), shop);
			_mgr.recordEnchants(bot, player);
		}
	}

	/**
	 * Gear a real player dropped for this bot that it picked up (FPC-520, LivingGifts): it puts on what its class uses unless the
	 * piece is clearly worse than what it wears, remembers every gift so it never sells it, and whispers the giver what it did.
	 * A real player's character on autopilot takes no gifts: its owner decides what it wears.
	 */
	private void wearGifts(ColdBot bot, Player player, ColdLife.GearShop shop, long now)
	{
		if (_mgr._pilots.contains(bot.getId()))
		{
			return;
		}
		final List<PhantomManager.LivingGift> gifts = PhantomManager.getInstance().livingWearGifts(player, shop.items(), shop::wearable, (gear, piece, items) -> LivingGear.giftTarget(gear, piece, ColdLife.fitOf(bot, shop), player.getLevel(), items));
		final boolean askedWorn = wearAsked(bot, player, shop, now); // after the new gifts are claimed, so "wear it" right after a trade finds the piece
		if (gifts.isEmpty())
		{
			if (askedWorn)
			{
				ColdLife.setGear(bot, PhantomManager.getInstance().livingGearOf(player), shop);
				_mgr.recordEnchants(bot, player);
			}
			return;
		}
		for (PhantomManager.LivingGift gift : gifts)
		{
			bot.addGift(gift.itemId());
			bot.getDecisions().add(now, null, gift.worn() ? ("Was given " + gift.name() + " by " + gift.giver().giver() + " and put it on") : ("Was given " + gift.name() + " by " + gift.giver().giver() + ", kept it in its bag: " + gift.fit().why()));
			final Player giver = World.getInstance().getPlayer(gift.giver().giverId());
			if ((giver != null) && giver.isOnline())
			{
				final String text = gift.worn() ? ("Thanks for the " + gift.name() + ", I'm wearing it now.") : ("Thanks for the " + gift.name() + "! I'll keep it, but I won't wear it: " + gift.fit().why() + ".");
				giver.sendPacket(new CreatureSay(null, ChatType.WHISPER, player.getName(), text));
			}
		}
		if (askedWorn || gifts.stream().anyMatch(PhantomManager.LivingGift::worn))
		{
			ColdLife.setGear(bot, PhantomManager.getInstance().livingGearOf(player), shop);
			_mgr.recordEnchants(bot, player);
		}
	}

	/**
	 * A real player whispered this bot to wear armor or jewelry they gave it (FPC-687, module.ini GiftWearOnRequest): it puts the
	 * piece on whatever its own taste says, within its level's grade and what it can equip, and whispers back what it did.
	 * @return whether it put a piece on
	 */
	private static boolean wearAsked(ColdBot bot, Player player, ColdLife.GearShop shop, long now)
	{
		final LivingGifts.WearAsk ask = LivingGifts.takeAsk(player.getObjectId());
		if ((ask == null) || !LivingGifts.wearOnRequest())
		{
			return false;
		}
		final LivingGifts.WearResult result = PhantomManager.getInstance().livingWearAsked(player, bot.getGifts(), shop.items(), ask.what());
		if (result.why() == null)
		{
			bot.getDecisions().add(now, null, "Put on " + result.name() + " because " + ask.giver() + " asked it to");
		}
		final Player giver = World.getInstance().getPlayer(ask.giverId());
		if ((giver != null) && giver.isOnline())
		{
			final String text = (result.why() == null) ? ("Okay, I'm wearing the " + result.name() + " now.") : ((result.name() != null) ? ("I can't wear the " + result.name() + ": " + result.why() + ".") : ("Sorry, " + result.why() + "."));
			giver.sendPacket(new CreatureSay(null, ChatType.WHISPER, player.getName(), text));
		}
		return result.why() == null;
	}

	/** Loot a live bot picked up goes into the row's bag under the cold bag rules (what does not fit is left behind), with the same decision lines. */
	private static void takeLoot(ColdBot bot, Map<Integer, Long> loot, ColdLife.Context life, long now)
	{
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.pickUp(bot, loot, life, events);
		for (DecisionLog.Event event : events)
		{
			bot.getDecisions().add(now, event.key(), event.text());
		}
	}

	/**
	 * With gear kept per slot: the live character puts on the better pieces it picked up, the rest of its loot leaves the
	 * bag for the row's own bag of items (or, without item storage, the row's loot value), sold or kept on its next town
	 * visit as a cold bot's is, and the row records what it wears. Game thread, under the bot's monitor.
	 */
	private void captureGear(ColdBot bot, Player player, long now)
	{
		if (PhantomManager.getInstance().isLivingFishing(player) || PhantomManager.getInstance().isLivingMounted(player))
		{
			return; // the rod is in its hands, or riding took its weapon off: the row keeps the gear it set off with
		}
		final ColdLife.Context life = _mgr._life;
		final ColdLife.GearShop shop = (life == null) ? null : life.gear();
		if (shop == null)
		{
			return;
		}
		if (bot.getGear() == null)
		{
			// FPC-738: a bot made live before its row kept gear per slot (born while every bot is live, HandoffAllHot) wears its starter
			// gear only on the live character. Its row stayed empty, the first piece it then got (a coupon weapon, a ring) made a row of
			// that piece alone, and the next refresh dressed it from that row: the starter armor was gone. What it wears is its row's now.
			final Map<LivingGear.Slot, Integer> worn = PhantomManager.getInstance().livingGearOf(player);
			if (worn.isEmpty() || (World.getInstance().findObject(player.getObjectId()) == null))
			{
				return;
			}
			ColdLife.setLiveGear(bot, worn, shop);
			bot.getDecisions().add(now, null, "Now keeps its gear piece by piece. Wears what it wore live: " + worn.size() + " pieces");
		}
		if (World.getInstance().findObject(player.getObjectId()) == null)
		{
			// Left the world outside the simulation: only read what it wears, do not touch its bag.
			ColdLife.setLiveGear(bot, PhantomManager.getInstance().livingGearOf(player), shop);
			captureAugment(bot, player);
			_mgr.recordEnchants(bot, player);
			return;
		}
		wearGifts(bot, player, shop, now);
		final LivingGear.Fit fit = ColdLife.fitOf(bot, shop);
		final PhantomManager.LivingBag bag = PhantomManager.getInstance().livingReviewBag(player, shop.items(), shop::wearable, (g, f, i) -> ColdLife.hotDrops(bot, shop, _mgr._pilots.contains(bot.getId()), player.getLevel(), g, f, i), true, !_mgr._pilots.contains(bot.getId())); // a pilot weighs everything at +0, as on main
		for (LivingGear.Change change : bag.worn())
		{
			bot.getDecisions().add(now, null, "Picked up " + LivingGear.describe(change, fit) + " and put it on");
		}
		final TownStock townStock = _mgr._townStock;
		if (life.storage() != null)
		{
			// What it picked up leaves the live bag for the row's bag under the cold bag rules, saved with the row right after, so it is counted once.
			if (!bag.items().isEmpty())
			{
				takeLoot(bot, bag.items(), life, now);
				bot.takeSpares(bag.spares()); // its enchanted and augmented pieces keep that in the row's bag (FPC-484)
			}
		}
		else if ((townStock != null) && (bot.getTown() != null))
		{
			// The items go to the town's stock; their owner is paid when they sell in a shop or the stock clears.
			bag.items().forEach((itemId, count) ->
			{
				townStock.add(bot.getTown(), bot.getId(), itemId, count);
				EconomyLedger.get().move(EconomyLedger.Move.HUNTED, bot.getTown(), itemId, count, 0L, now);
			});
		}
		else if (bag.loot() > 0)
		{
			bot.setLoot(Math.min(ColdEconomy.MAX_ADENA, bot.getLoot() + bag.loot()));
		}
		ColdLife.setLiveGear(bot, PhantomManager.getInstance().livingGearOf(player), shop);
		_mgr.recordEnchants(bot, player);
		captureAugment(bot, player);
	}

	/**
	 * The augmentation on the live weapon is the row's (an augmented weapon it wears is read back). A live weapon with none
	 * leaves the row's alone: the row's was made this step and the next one puts it on the weapon.
	 */
	private static void captureAugment(ColdBot bot, Player player)
	{
		final int augment = PhantomManager.getInstance().livingAugmentOf(player);
		if (augment != 0)
		{
			bot.setAugment(PhantomManager.getInstance().livingGearOf(player).getOrDefault(LivingGear.Slot.WEAPON, 0), augment);
		}
	}
}
