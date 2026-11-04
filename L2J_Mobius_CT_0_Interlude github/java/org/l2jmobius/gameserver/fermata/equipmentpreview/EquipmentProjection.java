package org.l2jmobius.gameserver.fermata.equipmentpreview;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.holders.ArmorSet;
import org.l2jmobius.gameserver.data.xml.ArmorSetData;
import org.l2jmobius.gameserver.data.xml.OptionData;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.type.EtcItemType;
import org.l2jmobius.gameserver.model.item.type.WeaponType;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.options.Options;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.CommonSkill;
import org.l2jmobius.gameserver.model.skill.EffectScope;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.holders.SkillHolder;
import org.l2jmobius.gameserver.model.stats.Calculator;
import org.l2jmobius.gameserver.model.stats.Formulas;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.model.stats.functions.AbstractFunction;

/**
 * Computes the stat result of an equip without changing a player or inventory. The paperdoll cascade mirrors {@link Inventory#equipItem(Item)} and its bow listener; the equip gates mirror {@code UseItem}. Values always come from Mobius's own getters and calculators, read under an {@link EquipmentProjectionContext}, so formulas, conditions, armor sets and item masks all see the hypothetical paperdoll.
 */
public final class EquipmentProjection
{
	public static final int AUTOMATIC_SLOT = 0xFF;
	
	public static final int RESULT_OK = 0;
	public static final int RESULT_UNKNOWN_OBJECT = 1;
	public static final int RESULT_NOT_EQUIPPABLE = 2;
	public static final int RESULT_INVALID_SLOT = 3;
	public static final int RESULT_THROTTLED = 4;
	
	public static final int FLAG_PROJECTED_ARMOR_PENALTY = 1;
	public static final int FLAG_PROJECTED_WEAPON_PENALTY = 1 << 1;
	public static final int FLAG_CURRENT_ARMOR_PENALTY = 1 << 2;
	public static final int FLAG_CURRENT_WEAPON_PENALTY = 1 << 3;
	public static final int FLAG_SET_COMPLETED = 1 << 4;
	public static final int FLAG_SET_LOST = 1 << 5;
	public static final int FLAG_LEFT_HAND_CHANGED = 1 << 6;
	
	private static final int MAX_REPLACED = 8;
	private static final int MAX_SKILLS = 16;
	private static final int STAT_COUNT = 28;
	private static final int COMBAT_FLAG_ITEM_ID = 9819;
	private static final int FORMAL_WEAR_ITEM_ID = 6408;
	
	public record StatPair(int id, int current, int projected)
	{
	}
	
	public record SkillChange(int skillId, int level, boolean gained)
	{
	}
	
	public record Outcome(int result, int slot, int flags, List<StatPair> stats, List<Integer> replacedObjectIds, List<SkillChange> skills)
	{
	}
	
	private EquipmentProjection()
	{
	}
	
	public static Outcome refused(int result)
	{
		return new Outcome(result, AUTOMATIC_SLOT, 0, List.of(), List.of(), List.of());
	}
	
	public static Outcome project(Player player, Item candidate, int requestedSlot)
	{
		if ((candidate == null) || !candidate.isEquipable())
		{
			return refused(RESULT_NOT_EQUIPPABLE);
		}
		
		if ((requestedSlot != AUTOMATIC_SLOT) && ((requestedSlot < 0) || (requestedSlot >= Inventory.PAPERDOLL_TOTALSLOTS)))
		{
			return refused(RESULT_INVALID_SLOT);
		}
		
		// Previewing the item already worn in that slot changes nothing.
		if (candidate.isEquipped())
		{
			final int slot = candidate.getLocationSlot();
			return (requestedSlot == AUTOMATIC_SLOT) || sameSlot(requestedSlot, slot) ? identity(player, slot) : refused(RESULT_INVALID_SLOT);
		}
		
		if (!passesEquipRules(player, candidate))
		{
			return refused(RESULT_NOT_EQUIPPABLE);
		}
		
		final Cascade cascade = new Cascade(player.getInventory());
		final int result = cascade.equip(player, candidate, requestedSlot);
		if (result != RESULT_OK)
		{
			return refused(result);
		}
		
		final Item[] live = cascade.live();
		final Item[] projected = cascade.projected();
		final int currentArmorPenalty = player.getExpertiseArmorPenalty();
		final int currentWeaponPenalty = player.getExpertiseWeaponPenalty();
		final Map<Integer, Skill> currentSkills = grantedSkills(player, null, (currentArmorPenalty > 0) || (currentWeaponPenalty > 0));
		final boolean currentSet = isSetComplete(player);
		final int[] currentStats = readStats(player);
		
		final Calculator[] shadow = copyCalculators(player.getCalculators());
		final EquipmentProjectionContext context = new EquipmentProjectionContext(player, projected, wearedMask(projected), shadow);
		return EquipmentProjectionContext.with(context, () ->
		{
			final int[] penalties = expertisePenalties(player);
			final boolean projectedPenalty = (penalties[0] > 0) || (penalties[1] > 0);
			final boolean projectedSet = isSetComplete(player);
			final Map<Integer, Skill> projectedSkills = grantedSkills(player, candidate, projectedPenalty);
			
			final Set<Object> removeOwners = Collections.newSetFromMap(new IdentityHashMap<>());
			final List<AbstractFunction> addFunctions = new ArrayList<>();
			final Map<Integer, SkillChange> skillChanges = new LinkedHashMap<>();
			
			for (Item item : live)
			{
				if ((item != null) && !contains(projected, item))
				{
					removeOwners.add(item);
					removeOwners.addAll(augmentationOptions(item));
				}
			}
			
			for (Item item : projected)
			{
				if ((item != null) && !contains(live, item))
				{
					addFunctions.addAll(item.getStatFuncs(player));
					for (Options option : augmentationOptions(item))
					{
						addFunctions.addAll(option.getStatFuncs(null, player));
					}
				}
			}
			
			for (Skill skill : currentSkills.values())
			{
				if (!projectedSkills.containsKey(skill.getId()))
				{
					final Skill known = player.getKnownSkill(skill.getId());
					if (known != null)
					{
						removeSkill(player, known, removeOwners, skillChanges);
					}
				}
			}
			
			for (Skill skill : projectedSkills.values())
			{
				final Skill known = player.getKnownSkill(skill.getId());
				if (known == skill)
				{
					continue;
				}
				
				// Creature.addSkill replaces a known skill of the same id.
				if (known != null)
				{
					removeSkill(player, known, removeOwners, skillChanges);
				}
				
				addSkill(player, skill, addFunctions, skillChanges);
			}
			
			applyToShadow(shadow, removeOwners, addFunctions);
			
			final int[] projectedStats = readStats(player);
			final List<StatPair> stats = new ArrayList<>(STAT_COUNT);
			for (int index = 0; index < STAT_COUNT; index++)
			{
				stats.add(new StatPair(index + 1, currentStats[index], projectedStats[index]));
			}
			
			int flags = 0;
			if (penalties[0] > 0)
			{
				flags |= FLAG_PROJECTED_ARMOR_PENALTY;
			}
			
			if (penalties[1] > 0)
			{
				flags |= FLAG_PROJECTED_WEAPON_PENALTY;
			}
			
			if (currentArmorPenalty > 0)
			{
				flags |= FLAG_CURRENT_ARMOR_PENALTY;
			}
			
			if (currentWeaponPenalty > 0)
			{
				flags |= FLAG_CURRENT_WEAPON_PENALTY;
			}
			
			if (!currentSet && projectedSet)
			{
				flags |= FLAG_SET_COMPLETED;
			}
			
			if (currentSet && !projectedSet)
			{
				flags |= FLAG_SET_LOST;
			}
			
			if (cascade.leftHandChanged())
			{
				flags |= FLAG_LEFT_HAND_CHANGED;
			}
			
			return new Outcome(RESULT_OK, cascade.placed(), flags, stats, cascade.replacedObjectIds(candidate, MAX_REPLACED), skillChanges.values().stream().limit(MAX_SKILLS).toList());
		});
	}
	
	private static Outcome identity(Player player, int slot)
	{
		final int[] values = readStats(player);
		final List<StatPair> stats = new ArrayList<>(STAT_COUNT);
		for (int index = 0; index < STAT_COUNT; index++)
		{
			stats.add(new StatPair(index + 1, values[index], values[index]));
		}
		
		int flags = 0;
		if (player.getExpertiseArmorPenalty() > 0)
		{
			flags |= FLAG_PROJECTED_ARMOR_PENALTY | FLAG_CURRENT_ARMOR_PENALTY;
		}
		
		if (player.getExpertiseWeaponPenalty() > 0)
		{
			flags |= FLAG_PROJECTED_WEAPON_PENALTY | FLAG_CURRENT_WEAPON_PENALTY;
		}
		
		return new Outcome(RESULT_OK, slot, flags, stats, List.of(), List.of());
	}
	
	/**
	 * FERMATA-ADAPT: clients may number the second accessory slot 14 (FACE); Mobius keeps it in 16 (HAIR2). A request naming either reaches the same item.
	 */
	private static boolean sameSlot(int requested, int slot)
	{
		return (requested == slot) || ((requested == Inventory.PAPERDOLL_FACE) && (slot == Inventory.PAPERDOLL_HAIR2));
	}
	
	/**
	 * The lasting equip rules of {@code UseItem} and {@code Inventory.equipItem}. Transient states such as casting, stuns or a pending reuse do not refuse a preview, and nothing here may send the player a message.
	 */
	private static boolean passesEquipRules(Player player, Item item)
	{
		final ItemTemplate template = item.getTemplate();
		if (player.isInStoreMode() || !player.getInventory().canManipulateWithItemId(item.getId()))
		{
			return false;
		}
		
		if (!player.isGM() && !player.isHero() && item.isHeroItem())
		{
			return false;
		}
		
		if (player.isCursedWeaponEquipped() && (item.getId() == FORMAL_WEAR_ITEM_ID))
		{
			return false;
		}
		
		switch (template.getBodyPart())
		{
			case LR_HAND:
			case L_HAND:
			case R_HAND:
			{
				if (((player.getActiveWeaponItem() != null) && (player.getActiveWeaponItem().getId() == COMBAT_FLAG_ITEM_ID)) || player.isMounted() || player.isDisarmed() || player.isCursedWeaponEquipped())
				{
					return false;
				}
				break;
			}
			default:
			{
				break;
			}
		}
		
		// ItemTemplate.checkCondition always messages the player for this Olympiad refusal, so it is tested first.
		if (player.isInOlympiadMode() && (template.isOlyRestrictedItem() || item.isHeroItem()) && !player.isGM())
		{
			return false;
		}
		
		return template.checkCondition(player, player, false);
	}
	
	private static int wearedMask(Item[] paperdoll)
	{
		int mask = 0;
		for (Item item : paperdoll)
		{
			if (item != null)
			{
				mask |= item.getTemplate().getItemMask();
			}
		}
		
		return mask;
	}
	
	private static boolean contains(Item[] paperdoll, Item item)
	{
		for (Item worn : paperdoll)
		{
			if (worn == item)
			{
				return true;
			}
		}
		
		return false;
	}
	
	private static Calculator[] copyCalculators(Calculator[] live)
	{
		final Calculator[] copy = new Calculator[Stat.NUM_STATS];
		for (int index = 0; index < copy.length; index++)
		{
			// A Calculator copies its function table on write, so sharing it here is safe.
			copy[index] = live[index] == null ? null : new Calculator(live[index]);
		}
		
		return copy;
	}
	
	private static void applyToShadow(Calculator[] shadow, Set<Object> removeOwners, List<AbstractFunction> addFunctions)
	{
		for (Calculator calculator : shadow)
		{
			if (calculator == null)
			{
				continue;
			}
			
			for (AbstractFunction function : calculator.getFunctions())
			{
				if (removeOwners.contains(function.getFuncOwner()))
				{
					calculator.removeFunc(function);
				}
			}
		}
		
		for (AbstractFunction function : addFunctions)
		{
			final int index = function.getStat().ordinal();
			if (shadow[index] == null)
			{
				shadow[index] = new Calculator();
			}
			
			shadow[index].addFunc(function);
		}
	}
	
	/**
	 * Mirrors {@code Creature.removeSkill} and {@code BuffInfo.removeStats} for a passive: the skill's functions and those of each applied effect go.
	 */
	private static void removeSkill(Player player, Skill skill, Set<Object> owners, Map<Integer, SkillChange> changes)
	{
		owners.add(skill);
		for (BuffInfo info : player.getEffectList().getPassives())
		{
			if (info.getSkill().getId() == skill.getId())
			{
				owners.addAll(info.getEffects());
			}
		}
		
		recordChange(skill, false, changes);
	}
	
	/**
	 * Mirrors {@code Creature.addSkill} and {@code Skill.applyEffects(passive)}.
	 */
	private static void addSkill(Player player, Skill skill, List<AbstractFunction> functions, Map<Integer, SkillChange> changes)
	{
		functions.addAll(skill.getStatFuncs(null, player));
		if (skill.isPassive())
		{
			// FERMATA-ADAPT: EffectList.add also tests Skill.checkCondition for a passive, but that call messages the player on failure, so a passive's preconditions are not evaluated here. Function attach and apply conditions still are.
			if (skill.hasEffects(EffectScope.PASSIVE))
			{
				for (AbstractEffect effect : skill.getEffects(EffectScope.PASSIVE))
				{
					if ((effect != null) && !effect.isInstant() && effect.canStart(player, player, skill))
					{
						functions.addAll(effect.getStatFuncs(player, player, skill));
					}
				}
			}
			
			recordChange(skill, true, changes);
		}
	}
	
	private static void recordChange(Skill skill, boolean gained, Map<Integer, SkillChange> changes)
	{
		if (!skill.isPassive() || (skill.getLevel() < 1) || (skill.getLevel() > 255))
		{
			return;
		}
		
		// One id replaced by another level reports the gained row, so the client never sees it twice.
		changes.put(skill.getId(), new SkillChange(skill.getId(), skill.getLevel(), gained));
	}
	
	/**
	 * Skills the paperdoll grants: item, +4 enchant, augmentation, armor set and grade penalty. Reads through the inventory, so it answers for whichever paperdoll is current on this thread.
	 * @param newShield the item being equipped, for the listener's "set shield without a complete set" branch; {@code null} for the live state
	 */
	private static Map<Integer, Skill> grantedSkills(Player player, Item newShield, boolean penalty)
	{
		final Map<Integer, Skill> skills = new LinkedHashMap<>();
		final Inventory inventory = player.getInventory();
		for (int slot = 0; slot < Inventory.PAPERDOLL_TOTALSLOTS; slot++)
		{
			final Item item = inventory.getPaperdollItem(slot);
			if (item == null)
			{
				continue;
			}
			
			final ItemTemplate template = item.getTemplate();
			if (item.getEnchantLevel() >= 4)
			{
				put(skills, template.getEnchant4Skill());
			}
			
			final SkillHolder[] held = template.getSkills();
			if (held != null)
			{
				for (SkillHolder holder : held)
				{
					if (holder != null)
					{
						put(skills, holder.getSkill());
					}
				}
			}
			
			for (Options option : augmentationOptions(item))
			{
				if (option.hasActiveSkill())
				{
					put(skills, option.getActiveSkill());
				}
				
				if (option.hasPassiveSkill())
				{
					put(skills, option.getPassiveSkill());
				}
			}
		}
		
		final Item chest = player.getChestArmorInstance();
		final ArmorSet set = chest == null ? null : ArmorSetData.getInstance().getSet(chest.getId());
		if (set != null)
		{
			final boolean complete = set.containAll(player);
			if (complete)
			{
				putAll(skills, set.getSkills());
				if (set.isEnchanted6(player))
				{
					putAll(skills, set.getEnchant6skillId());
				}
			}
			
			if ((complete && set.containShield(player)) || ((newShield != null) && set.containShield(newShield.getId())))
			{
				putAll(skills, set.getShieldSkillId());
			}
		}
		
		if (penalty)
		{
			put(skills, SkillData.getInstance().getSkill(CommonSkill.GRADE_PENALTY.getId(), 1));
		}
		
		return skills;
	}
	
	private static void put(Map<Integer, Skill> skills, Skill skill)
	{
		if (skill != null)
		{
			skills.put(skill.getId(), skill);
		}
	}
	
	private static void putAll(Map<Integer, Skill> skills, List<SkillHolder> holders)
	{
		if (holders != null)
		{
			for (SkillHolder holder : holders)
			{
				put(skills, holder.getSkill());
			}
		}
	}
	
	private static List<Options> augmentationOptions(Item item)
	{
		if (!item.isAugmented())
		{
			return List.of();
		}
		
		// The same split AugmentationStatBonus does; OptionData returns the instances that own the live functions.
		final int id = item.getAugmentation().getAugmentationId();
		final List<Options> options = new ArrayList<>(2);
		for (int optionId : new int[]
		{
			0x0000FFFF & id,
			id >> 16
		})
		{
			final Options option = OptionData.getInstance().getOptions(optionId);
			if (option != null)
			{
				options.add(option);
			}
		}
		
		return options;
	}
	
	private static boolean isSetComplete(Player player)
	{
		final Item chest = player.getChestArmorInstance();
		final ArmorSet set = chest == null ? null : ArmorSetData.getInstance().getSet(chest.getId());
		return (set != null) && set.containAll(player);
	}
	
	/**
	 * The arithmetic of {@code Player.refreshExpertisePenalty}, without its mutation.
	 * @return armor penalty, then weapon penalty
	 */
	private static int[] expertisePenalties(Player player)
	{
		if (!PlayerConfig.EXPERTISE_PENALTY)
		{
			return new int[2];
		}
		
		final int expertiseLevel = player.getExpertiseLevel();
		final Inventory inventory = player.getInventory();
		int armorPenalty = 0;
		int weaponPenalty = 0;
		for (int slot = 0; slot < Inventory.PAPERDOLL_TOTALSLOTS; slot++)
		{
			final Item item = inventory.getPaperdollItem(slot);
			if ((item == null) || (item.getItemType() == EtcItemType.ARROW))
			{
				continue;
			}
			
			final int crystalType = item.getTemplate().getCrystalType().getLevel();
			if (crystalType > expertiseLevel)
			{
				if (item.isWeapon() && (crystalType > weaponPenalty))
				{
					weaponPenalty = crystalType;
				}
				else if (crystalType > armorPenalty)
				{
					armorPenalty = crystalType;
				}
			}
		}
		
		return new int[]
		{
			Math.clamp(armorPenalty - expertiseLevel - player.getExpertisePenaltyBonus(), 0, 4),
			Math.clamp(weaponPenalty - expertiseLevel - player.getExpertisePenaltyBonus(), 0, 4)
		};
	}
	
	/**
	 * The 28 preview rows, in wire id order, from the same getters {@code UserInfo} uses.
	 */
	private static int[] readStats(Player player)
	{
		return new int[]
		{
			player.getSTR(),
			player.getDEX(),
			player.getCON(),
			player.getINT(),
			player.getWIT(),
			player.getMEN(),
			player.getMaxHp(),
			player.getMaxMp(),
			player.getMaxCp(),
			(int) Math.round(Formulas.calcHpRegen(player) * 100),
			(int) Math.round(Formulas.calcMpRegen(player) * 100),
			(int) Math.round(Formulas.calcCpRegen(player) * 100),
			(int) player.getPAtk(null),
			(int) player.getMAtk(null, null),
			(int) player.getPDef(null),
			(int) player.getMDef(null, null),
			player.getAccuracy(),
			player.getEvasionRate(null),
			player.getCriticalHit(null, null),
			player.getMCriticalHit(null, null),
			(int) player.getPAtkSpd(),
			player.getMAtkSpd(),
			(int) Math.round(player.getMoveSpeed()),
			player.getPhysicalAttackRange(),
			player.getShldDef(),
			(int) Math.round(player.getStat().calcStat(Stat.SHIELD_RATE, 0, null, null)),
			player.getMaxLoad(),
			(int) Math.round(player.getStat().calcStat(Stat.CRITICAL_DAMAGE, 1.0, null, null) * 100)
		};
	}
	
	/**
	 * Replays the paperdoll changes of an equip on a private array.
	 */
	private static final class Cascade
	{
		private final Inventory _inventory;
		private final Item[] _live = new Item[Inventory.PAPERDOLL_TOTALSLOTS];
		private final Item[] _paperdoll = new Item[Inventory.PAPERDOLL_TOTALSLOTS];
		private final List<Item> _removed = new ArrayList<>();
		private boolean _leftHandChanged;
		private int _placed;
		
		Cascade(Inventory inventory)
		{
			_inventory = inventory;
			for (int slot = 0; slot < Inventory.PAPERDOLL_TOTALSLOTS; slot++)
			{
				_live[slot] = inventory.getPaperdollItem(slot);
				_paperdoll[slot] = _live[slot];
			}
		}
		
		Item[] live()
		{
			return _live;
		}
		
		Item[] projected()
		{
			return _paperdoll;
		}
		
		boolean leftHandChanged()
		{
			return _leftHandChanged;
		}
		
		int placed()
		{
			return _placed;
		}
		
		List<Integer> replacedObjectIds(Item candidate, int limit)
		{
			final List<Integer> ids = new ArrayList<>(Math.min(limit, _removed.size()));
			for (Item item : _removed)
			{
				if ((item != candidate) && !contains(_paperdoll, item) && (ids.size() < limit))
				{
					ids.add(item.getObjectId());
				}
			}
			
			return ids;
		}
		
		int equip(Player player, Item item, int requested)
		{
			final BodyPart bodyPart = item.getTemplate().getBodyPart();
			if (player.isWearingFormalWear())
			{
				switch (bodyPart)
				{
					case LR_HAND:
					case L_HAND:
					case R_HAND:
					{
						set(Inventory.PAPERDOLL_CHEST, null);
						break;
					}
					case LEGS:
					case FEET:
					case GLOVES:
					case HEAD:
					{
						return RESULT_NOT_EQUIPPABLE;
					}
					default:
					{
						break;
					}
				}
			}
			
			final int automatic = automaticSlot(bodyPart);
			if (automatic < 0)
			{
				return RESULT_INVALID_SLOT;
			}
			
			_placed = automatic;
			if (requested != AUTOMATIC_SLOT)
			{
				if (isEar(bodyPart) && ((requested == Inventory.PAPERDOLL_LEAR) || (requested == Inventory.PAPERDOLL_REAR)))
				{
					_placed = requested;
				}
				else if (isFinger(bodyPart) && ((requested == Inventory.PAPERDOLL_LFINGER) || (requested == Inventory.PAPERDOLL_RFINGER)))
				{
					_placed = requested;
				}
				else if (!sameSlot(requested, automatic))
				{
					return RESULT_INVALID_SLOT;
				}
			}
			
			final Item oldLeft = _paperdoll[Inventory.PAPERDOLL_LHAND];
			switch (bodyPart)
			{
				case LR_HAND:
				{
					set(Inventory.PAPERDOLL_LHAND, null);
					set(Inventory.PAPERDOLL_RHAND, item);
					break;
				}
				case L_HAND:
				{
					final Item rightHand = _paperdoll[Inventory.PAPERDOLL_RHAND];
					if ((rightHand != null) && (rightHand.getTemplate().getBodyPart() == BodyPart.LR_HAND) && !(((rightHand.getItemType() == WeaponType.BOW) && (item.getItemType() == EtcItemType.ARROW)) || ((rightHand.getItemType() == WeaponType.FISHINGROD) && (item.getItemType() == EtcItemType.LURE))))
					{
						set(Inventory.PAPERDOLL_RHAND, null);
					}
					
					set(Inventory.PAPERDOLL_LHAND, item);
					break;
				}
				case FULL_ARMOR:
				{
					set(Inventory.PAPERDOLL_LEGS, null);
					set(Inventory.PAPERDOLL_CHEST, item);
					break;
				}
				case LEGS:
				{
					final Item chest = _paperdoll[Inventory.PAPERDOLL_CHEST];
					if ((chest != null) && (chest.getTemplate().getBodyPart() == BodyPart.FULL_ARMOR))
					{
						set(Inventory.PAPERDOLL_CHEST, null);
					}
					
					set(Inventory.PAPERDOLL_LEGS, item);
					break;
				}
				case HAIR:
				{
					final Item hair = _paperdoll[Inventory.PAPERDOLL_HAIR];
					set((hair != null) && (hair.getTemplate().getBodyPart() == BodyPart.HAIRALL) ? Inventory.PAPERDOLL_HAIR2 : Inventory.PAPERDOLL_HAIR, null);
					set(Inventory.PAPERDOLL_HAIR, item);
					break;
				}
				case HAIR2:
				{
					final Item hair = _paperdoll[Inventory.PAPERDOLL_HAIR];
					set((hair != null) && (hair.getTemplate().getBodyPart() == BodyPart.HAIRALL) ? Inventory.PAPERDOLL_HAIR : Inventory.PAPERDOLL_HAIR2, null);
					set(Inventory.PAPERDOLL_HAIR2, item);
					break;
				}
				case HAIRALL:
				{
					set(Inventory.PAPERDOLL_HAIR2, null);
					set(Inventory.PAPERDOLL_HAIR, item);
					break;
				}
				case ALLDRESS:
				{
					set(Inventory.PAPERDOLL_LEGS, null);
					set(Inventory.PAPERDOLL_LHAND, null);
					set(Inventory.PAPERDOLL_RHAND, null);
					set(Inventory.PAPERDOLL_HEAD, null);
					set(Inventory.PAPERDOLL_FEET, null);
					set(Inventory.PAPERDOLL_GLOVES, null);
					set(Inventory.PAPERDOLL_CHEST, item);
					break;
				}
				default:
				{
					// One piece, one slot, including the paired slots resolved above.
					set(_placed, item);
					break;
				}
			}
			
			if ((_placed == Inventory.PAPERDOLL_RHAND) && (oldLeft != _paperdoll[Inventory.PAPERDOLL_LHAND]))
			{
				_leftHandChanged = true;
			}
			
			return RESULT_OK;
		}
		
		/**
		 * {@code Inventory.setPaperdollItem} with {@code BowCrossRodListener}, on the private array.
		 */
		private void set(int slot, Item item)
		{
			final Item old = _paperdoll[slot];
			if (old == item)
			{
				return;
			}
			
			if (old != null)
			{
				_paperdoll[slot] = null;
				if (!_removed.contains(old))
				{
					_removed.add(old);
				}
				
				if ((slot == Inventory.PAPERDOLL_RHAND) && ((old.getItemType() == WeaponType.BOW) || (old.getItemType() == WeaponType.FISHINGROD)) && (_paperdoll[Inventory.PAPERDOLL_LHAND] != null))
				{
					set(Inventory.PAPERDOLL_LHAND, null);
					_leftHandChanged = true;
				}
			}
			
			if (item != null)
			{
				_paperdoll[slot] = item;
				if ((slot == Inventory.PAPERDOLL_RHAND) && (item.getItemType() == WeaponType.BOW))
				{
					final Item arrow = _inventory.findArrowForBow(item.getTemplate());
					if (arrow != null)
					{
						set(Inventory.PAPERDOLL_LHAND, arrow);
					}
				}
			}
		}
		
		private int automaticSlot(BodyPart bodyPart)
		{
			switch (bodyPart)
			{
				case LR_HAND:
				case R_HAND:
				{
					return Inventory.PAPERDOLL_RHAND;
				}
				case L_HAND:
				{
					return Inventory.PAPERDOLL_LHAND;
				}
				case L_EAR:
				case R_EAR:
				case LR_EAR:
				{
					return (_paperdoll[Inventory.PAPERDOLL_LEAR] != null) && (_paperdoll[Inventory.PAPERDOLL_REAR] == null) ? Inventory.PAPERDOLL_REAR : Inventory.PAPERDOLL_LEAR;
				}
				case L_FINGER:
				case R_FINGER:
				case LR_FINGER:
				{
					return (_paperdoll[Inventory.PAPERDOLL_LFINGER] != null) && (_paperdoll[Inventory.PAPERDOLL_RFINGER] == null) ? Inventory.PAPERDOLL_RFINGER : Inventory.PAPERDOLL_LFINGER;
				}
				case NECK:
				{
					return Inventory.PAPERDOLL_NECK;
				}
				case FULL_ARMOR:
				case CHEST:
				case ALLDRESS:
				{
					return Inventory.PAPERDOLL_CHEST;
				}
				case LEGS:
				{
					return Inventory.PAPERDOLL_LEGS;
				}
				case FEET:
				{
					return Inventory.PAPERDOLL_FEET;
				}
				case GLOVES:
				{
					return Inventory.PAPERDOLL_GLOVES;
				}
				case HEAD:
				{
					return Inventory.PAPERDOLL_HEAD;
				}
				case HAIR:
				case HAIRALL:
				{
					return Inventory.PAPERDOLL_HAIR;
				}
				case HAIR2:
				{
					return Inventory.PAPERDOLL_HAIR2;
				}
				case UNDERWEAR:
				{
					return Inventory.PAPERDOLL_UNDER;
				}
				case BACK:
				{
					return Inventory.PAPERDOLL_CLOAK;
				}
				default:
				{
					return -1;
				}
			}
		}
		
		private static boolean isEar(BodyPart bodyPart)
		{
			return (bodyPart == BodyPart.L_EAR) || (bodyPart == BodyPart.R_EAR) || (bodyPart == BodyPart.LR_EAR);
		}
		
		private static boolean isFinger(BodyPart bodyPart)
		{
			return (bodyPart == BodyPart.L_FINGER) || (bodyPart == BodyPart.R_FINGER) || (bodyPart == BodyPart.LR_FINGER);
		}
	}
}
