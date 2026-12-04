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
package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.HennaData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.data.xml.SkillTreeData;
import org.l2jmobius.gameserver.managers.IdManager;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.actor.instance.Servitor;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.item.Henna;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.holders.SkillLearn;

/**
 * Cold bot sim 4.0, step 2: the bodies the server's own formulas run on. A bot's body is an unspawned character built
 * from its row (class, level, the skills it learned, the gear it wears), never stored or put in the world (gate 0 spike
 * A: 1.35 ms to build, no rows written). A monster's body is an unspawned monster of its template, which carries the
 * host's NpcStatMultipliers. Resolver thread only.
 */
public final class ColdBody
{
	private static final Map<Integer, Monster> MONSTERS = new HashMap<>();
	private static final Map<Integer, Servitor> SERVITORS = new HashMap<>();

	private ColdBody()
	{
	}

	/**
	 * Builds a bot's body. Release it with {@link Player#disposeDetached()} when done.
	 * @param classId its class
	 * @param level its level
	 * @param skills the skills its row learned (id to level), or null when the row does not track skills: then every skill of its class up to its level, as the hot spawn gives
	 * @param gear the items it wears (ids), may be empty
	 * @return the body, or null when the class has no template
	 */
	public static Player bot(int classId, int level, Map<Integer, Integer> skills, Iterable<Integer> gear)
	{
		return bot(classId, level, skills, gear, List.of(), 0, 0);
	}

	/** As above, its gear at these enchants (item id to level: the stock FuncEnchant bonuses then count in its stats). */
	public static Player bot(int classId, int level, Map<Integer, Integer> skills, Iterable<Integer> gear, Map<Integer, Integer> enchants)
	{
		return bot(classId, level, skills, gear, List.of(), 0, 0, enchants);
	}

	/**
	 * @param hennas the symbols it wears (the henna list's dye ids), whose stats the server's formulas then count
	 * @see #bot(int, int, Map, Iterable)
	 */
	public static Player bot(int classId, int level, Map<Integer, Integer> skills, Iterable<Integer> gear, List<Integer> hennas)
	{
		return bot(classId, level, skills, gear, hennas, 0, 0, Map.of());
	}

	/**
	 * As above, with the augmentation its weapon carries: the server's own Augmentation, put on the body's weapon before it is equipped, so the
	 * equip applies every stat and skill of it exactly as for the live character (Inventory.equipItem).
	 * @param augWeapon the weapon (item id) that is augmented, or 0
	 * @param augId the augmentation id
	 */
	public static Player bot(int classId, int level, Map<Integer, Integer> skills, Iterable<Integer> gear, List<Integer> hennas, int augWeapon, int augId)
	{
		return bot(classId, level, skills, gear, hennas, augWeapon, augId, Map.of());
	}

	/** As above, its gear at these enchants (item id to level: the stock FuncEnchant bonuses then count in its stats). */
	public static Player bot(int classId, int level, Map<Integer, Integer> skills, Iterable<Integer> gear, List<Integer> hennas, int augWeapon, int augId, Map<Integer, Integer> enchants)
	{
		final PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
		final PlayerTemplate template = (playerClass == null) ? null : PlayerTemplateData.getInstance().getTemplate(playerClass);
		if (template == null)
		{
			return null;
		}
		final Player body = Player.createDetached(template);
		try
		{
			final List<Henna> worn = new ArrayList<>();
			for (int id : hennas)
			{
				final Henna henna = HennaData.getInstance().getHenna(id);
				if (henna != null)
				{
					worn.add(henna);
				}
			}
			body.setDetachedHennas(worn);
			return dress(body, playerClass, level, skills, gear, augWeapon, augId, enchants);
		}
		catch (RuntimeException e)
		{
			body.disposeDetached(); // a body that failed half built gives its object ids back
			throw e;
		}
	}

	/**
	 * @param body a cached body
	 * @param level the level its bot has now
	 * @return false when the body died in an earlier fight or is no longer at that level, so it must be built again
	 */
	public static boolean isIntact(Player body, int level)
	{
		return !body.isDead() && isAtLevel(body, level);
	}

	/**
	 * @param body a cached body
	 * @param level the level its bot has now
	 * @return whether the body is at that level (a dead one too: it can stand up again, FPC-666)
	 */
	public static boolean isAtLevel(Player body, int level)
	{
		return body.getLevel() == Math.min(Math.max(1, level), ExperienceData.getInstance().getMaxLevel() - 1);
	}

	private static Player dress(Player body, PlayerClass playerClass, int level, Map<Integer, Integer> skills, Iterable<Integer> gear, int augWeapon, int augId, Map<Integer, Integer> enchants)
	{
		body.setBaseClass(playerClass);
		body.getStat().setLevel((byte) Math.max(1, level));
		// Its experience at the start of its level: with none, any experience change the server makes on the body (a death penalty) works its level out
		// from 0 and drops it to 1, taking its skills with it (FPC-403).
		body.getStat().setExp(body.getStat().getExpForLevel(body.getLevel()));
		final Map<Integer, Integer> learned = (skills != null) ? skills : classSkills(playerClass, level);
		for (Map.Entry<Integer, Integer> entry : learned.entrySet())
		{
			final Skill skill = SkillData.getInstance().getSkill(entry.getKey(), entry.getValue());
			if (skill != null)
			{
				body.addSkill(skill, false);
			}
		}
		final java.util.Set<Integer> enchanted = new java.util.HashSet<>(); // of two of one ring one copy carries the enchant (ColdBot.keepEnchants)
		for (int itemId : gear)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			if (item != null)
			{
				final Item worn = new Item(IdManager.getInstance().getNextId(), item);
				worn.setEnchantLevel(enchanted.add(itemId) ? enchants.getOrDefault(itemId, 0) : 0);
				if ((augId != 0) && (itemId == augWeapon) && (item instanceof org.l2jmobius.gameserver.model.item.Weapon) && !worn.isAugmented())
				{
					worn.setAugmentationUnsaved(new org.l2jmobius.gameserver.model.options.Augmentation(augId));
				}
				worn.setEnchantLevel(enchanted.add(itemId) ? enchants.getOrDefault(itemId, 0) : 0);
				body.getInventory().equipItem(worn);
			}
		}
		body.setCurrentHpMp(body.getMaxHp(), body.getMaxMp());
		return body;
	}

	/**
	 * Puts items in a bot's body's bag (its skill reagents), so the hot engine's reagent check (PhantomBuffs.canAffordReagent)
	 * lets their skills be cast. Not stored: the items never touch the database.
	 * @param body the body
	 * @param items item id to count
	 */
	public static void carry(Player body, Map<Integer, Long> items)
	{
		for (Map.Entry<Integer, Long> entry : items.entrySet())
		{
			final ItemTemplate template = ItemData.getInstance().getTemplate(entry.getKey());
			if ((template != null) && (entry.getValue() > 0))
			{
				final Item item = new Item(IdManager.getInstance().getNextId(), template);
				item.setCount((int) Math.min(Integer.MAX_VALUE, entry.getValue()));
				if (body.getInventory().addItem(ItemProcessType.NONE, item, null, null) != item)
				{
					IdManager.getInstance().releaseId(item.getObjectId()); // stacked onto one it carries already: this object is dropped
				}
			}
		}
	}

	/** @return every skill of the class's tree (its parents' included) learned at or below the level, at the highest such level */
	static Map<Integer, Integer> classSkills(PlayerClass playerClass, int level)
	{
		final Map<Integer, Integer> learned = new HashMap<>();
		for (SkillLearn learn : SkillTreeData.getInstance().getCompleteClassSkillTree(playerClass).values())
		{
			if ((learn.getGetLevel() <= level) && !SkillTreeData.isTrainerOnly(learn.getSkillId())) // trainer-only skills are for real players
			{
				learned.merge(learn.getSkillId(), learn.getSkillLevel(), Math::max);
			}
		}
		return learned;
	}

	/**
	 * The unspawned servitor of a template, made once and kept (its stats are the template's; the timeline sets its HP).
	 * @param npcId the servitor's template
	 * @param owner a body to own it (only its position is read when it is made)
	 * @return the servitor, or null for an unknown template
	 */
	public static Servitor servitor(int npcId, Player owner)
	{
		return SERVITORS.computeIfAbsent(npcId, id ->
		{
			final NpcTemplate template = NpcData.getInstance().getTemplate(id);
			if (template == null)
			{
				return null;
			}
			final Servitor servitor = new Servitor(template, owner);
			servitor.getStatus().disableRegeneration(); // the timeline sets its HP
			servitor.setCurrentHpMp(servitor.getMaxHp(), servitor.getMaxMp());
			return servitor;
		});
	}

	/** The stock Trained Kookaburra whose buffs suit a fighter (Haste, Vampiric Rage, Guidance, Regeneration, Blessed Body) and the one whose suit a mystic. */
	public static final int FIGHTER_BEAST = 16017;
	public static final int MYSTIC_BEAST = 16018;

	/**
	 * The buffs a tamed beast keeps on its owner, read from the beast's own template (the ids and levels of the stock data), chosen as the server's
	 * TamedBeast.CheckOwnerBuffs keeps them: it casts one random buff of its continuous, non-debuff skills until the owner has two thirds of them (the heal never stays on the owner, so a fighter's beast keeps 4 of its 5 lasting buffs, a mystic's 3 of 5).
	 * @param mystic whether the owner is a mystic (the beast with Empower, Acumen, Blessed Soul, Wind Walk, Concentration) or not (Haste, Vampiric Rage, Guidance, Regeneration, Blessed Body)
	 * @param random the owner's random: each call is a fresh roll of which buffs the beast has up
	 * @return the skills, empty when the beast's template is missing
	 */
	public static java.util.List<Skill> beastBuffs(boolean mystic, java.util.Random random)
	{
		final NpcTemplate template = NpcData.getInstance().getTemplate(mystic ? MYSTIC_BEAST : FIGHTER_BEAST);
		if (template == null)
		{
			return java.util.List.of();
		}
		final java.util.List<Skill> buffs = new java.util.ArrayList<>();
		int counted = 0; // the server's count of the beast's buffs, its Greater Heal included (it is continuous, but leaves nothing on the owner to count)
		for (Skill skill : template.getSkills().values())
		{
			if (skill.isContinuous() && !skill.isDebuff())
			{
				counted++;
				if (!skill.hasEffectType(org.l2jmobius.gameserver.model.effects.EffectType.HEAL))
				{
					buffs.add(skill);
				}
			}
		}
		buffs.sort(java.util.Comparator.comparingInt(Skill::getId));
		java.util.Collections.shuffle(buffs, random);
		return java.util.List.copyOf(buffs.subList(0, Math.min(buffs.size(), (counted * 2) / 3)));
	}

	/** The pets bodies take into their fights (a bot's wolf or hatchling), by body; weak so a released body lets its pet go. */
	private static final Map<Player, org.l2jmobius.gameserver.model.actor.instance.Pet> PETS = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

	/**
	 * Gives a body the pet its collar calls, at the pet's level (its stats are the pet XML's for that level: PetStat). Never stored.
	 * @param body the bot's body
	 * @param collar the collar or flute (PetDataTable.getPetDataByItemId)
	 * @param level the pet's level
	 * @return whether the body has the pet now (false for an item that calls no pet, or a level the pet data lacks)
	 */
	public static boolean attachPet(Player body, int collar, int level)
	{
		final org.l2jmobius.gameserver.data.holders.PetData data = org.l2jmobius.gameserver.data.xml.PetDataTable.getInstance().getPetDataByItemId(collar);
		final NpcTemplate template = (data == null) ? null : NpcData.getInstance().getTemplate(data.getNpcId());
		final ItemTemplate item = ItemData.getInstance().getTemplate(collar);
		if ((template == null) || (item == null) || (data.getPetLevelData(level) == null))
		{
			return false;
		}
		final org.l2jmobius.gameserver.model.actor.instance.Pet pet = new org.l2jmobius.gameserver.model.actor.instance.Pet(template, body, new Item(IdManager.getInstance().getNextId(), item), (byte) level);
		pet.getStatus().disableRegeneration(); // the timeline sets its HP
		pet.setCurrentHpMp(pet.getMaxHp(), pet.getMaxMp());
		PETS.put(body, pet);
		return true;
	}

	/**
	 * Lets a released body's pet go (the pet holds its owner, so the weak map alone never clears it) and gives back the object ids it took: the pet's own
	 * and its collar's. Safe to call again: a body with no pet left does nothing.
	 */
	public static void releasePet(Player body)
	{
		final org.l2jmobius.gameserver.model.actor.instance.Pet pet = PETS.remove(body);
		if (pet == null)
		{
			return;
		}
		pet.getStatus().stopHpMpRegeneration();
		IdManager.getInstance().releaseId(pet.getControlObjectId());
		IdManager.getInstance().releaseId(pet.getObjectId());
	}

	/** @return the pet a body takes into its fights, or null */
	public static org.l2jmobius.gameserver.model.actor.instance.Pet petOf(Player body)
	{
		return PETS.get(body);
	}

	/** @return the share of a kill's experience the owner keeps while this pet is out (PlayerStat.addExpAndSp: owner_exp_taken), 1 for none */
	public static double ownerExpShare(org.l2jmobius.gameserver.model.actor.Summon pet)
	{
		return (pet instanceof org.l2jmobius.gameserver.model.actor.instance.Pet own) ? Math.max(0, Math.min(1, own.getPetLevelData().getOwnerExpTaken() / 100.0)) : 1;
	}

	/**
	 * The unspawned monster of a template, made once and kept (its stats are the template's; the resolver sets its HP for a fight's conditions).
	 * @param npcId the template
	 * @return the monster, or null for an unknown or non-monster template
	 */
	public static Monster monster(int npcId)
	{
		return template(npcId, "Monster");
	}

	/**
	 * A castle guard's stats as an unspawned body, made once and kept: a Monster on its Defender template (a Defender needs its castle; the stats are the
	 * template's either way, Formulas.getStdNPCCalculators). Hold ColdBody.class.
	 * @return the body, or null for an unknown or non-Defender template
	 */
	public static Monster guard(int npcId)
	{
		return template(npcId, "Defender");
	}

	/**
	 * A monster body for the fight math only. A real skill hit (ColdRotation puts debuffs on it for real) can take its HP to 0, and the stock death
	 * then pays out as for a world kill: its drops land on the ground at the body's place (0, 0, 0, ColdHits.face), a cursed weapon can drop there,
	 * and death listeners and scripts run. The bot's loot is rolled apart (DropYield), so this body only marks itself dead (FPC-457).
	 */
	private static final class SimMonster extends Monster
	{
		SimMonster(NpcTemplate template)
		{
			super(template);
		}

		@Override
		public boolean doDie(Creature killer)
		{
			synchronized (this)
			{
				if (isDead())
				{
					return false;
				}
				setCurrentHp(0);
				setDead(true);
			}
			getEffectList().stopAllEffectsWithoutExclusions(true, true); // as the stock death does for a monster with no spawn
			return true;
		}

		@Override
		protected void calculateRewards(Creature lastAttacker)
		{
			// never: no drops, no cursed weapon, no experience (doDie above already skips it; kept in case another path calls it)
		}
	}

	private static Monster template(int npcId, String type)
	{
		return MONSTERS.computeIfAbsent(npcId, id ->
		{
			final NpcTemplate template = NpcData.getInstance().getTemplate(id);
			if ((template == null) || !template.isType(type))
			{
				return null;
			}
			final Monster monster = new SimMonster(template);
			monster.getStatus().disableRegeneration(); // shared by every fight: the timeline sets its HP
			monster.setCurrentHpMp(monster.getMaxHp(), monster.getMaxMp());
			return monster;
		});
	}
}
