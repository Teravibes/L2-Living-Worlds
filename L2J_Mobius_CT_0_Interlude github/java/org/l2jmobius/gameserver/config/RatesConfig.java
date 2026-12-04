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
package org.l2jmobius.gameserver.config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import org.l2jmobius.commons.util.ConfigReader;
import org.l2jmobius.commons.util.StringUtil;
import org.l2jmobius.gameserver.model.actor.enums.npc.DropType;
import org.l2jmobius.gameserver.model.actor.holders.npc.DropHolder;
import org.l2jmobius.gameserver.model.drops.DropRules;

/**
 * This class loads all the rates related configurations.
 * @author Mobius
 */
public class RatesConfig
{
	private static final Logger LOGGER = Logger.getLogger(RatesConfig.class.getName());
	
	// Constants
	public static float RATE_XP;
	public static float RATE_SP;
	/** Rates.ini BossRateXp: the experience rate of raid and grand bosses, below 0 = RateXp. */
	public static float RATE_BOSS_XP;
	/** Rates.ini BossRateSp: the skill point rate of raid and grand bosses, below 0 = RateSp. */
	public static float RATE_BOSS_SP;
	/** Rates.ini SpoilAmountMultiplierByItemId: per item spoil amount multipliers, on top of SpoilDropAmountMultiplier. */
	public static Map<Integer, Float> RATE_SPOIL_AMOUNT_BY_ID;
	public static float RATE_PARTY_XP;
	public static float RATE_PARTY_SP;
	public static float RATE_EXTRACTABLE;
	// Custom: multiplier applied to fake-player private-store / crafter prices (see FakePlayerStoreFactory).
	// 1 = retail-like reference prices; raise it to track an inflated adena rate (e.g. 4 on a 4x adena server).
	public static float RATE_FAKE_PLAYER_STORE_PRICE;
	// Custom: extra store-price multipliers for goods the item reference price undervalues (FPC-397): recipes,
	// crafting materials and parts, and blessed enchant scrolls. Applied on top of RATE_FAKE_PLAYER_STORE_PRICE.
	public static float RATE_FAKE_PLAYER_STORE_RECIPE_PRICE;
	public static float RATE_FAKE_PLAYER_STORE_MATERIAL_PRICE;
	public static float RATE_FAKE_PLAYER_STORE_BLESSED_SCROLL_PRICE;
	// Items of those kinds that keep their reference-based price (sorted, for binary search).
	public static int[] FAKE_PLAYER_STORE_CATEGORY_PRICE_EXCLUDED;
	// What town bot BUY stores and deals bid for gear, as a share of its store reference (FPC-398). Kept under 1.0, the
	// lowest a bot store asks for gear, so a piece bought from one bot never sells to another at a profit.
	public static float FAKE_PLAYER_STORE_GEAR_BUY_MIN;
	public static float FAKE_PLAYER_STORE_GEAR_BUY_MAX;
	public static int RATE_DROP_MANOR;
	public static float QUEST_ITEM_DROP_AMOUNT_MULTIPLIER;
	public static float RATE_QUEST_REWARD;
	public static float RATE_QUEST_REWARD_XP;
	public static float RATE_QUEST_REWARD_SP;
	public static float RATE_QUEST_REWARD_ADENA;
	public static boolean RATE_QUEST_REWARD_USE_MULTIPLIERS;
	public static float RATE_QUEST_REWARD_POTION;
	public static float RATE_QUEST_REWARD_SCROLL;
	public static float RATE_QUEST_REWARD_RECIPE;
	public static float RATE_QUEST_REWARD_MATERIAL;
	public static float RATE_VITALITY_LEVEL_1;
	public static float RATE_VITALITY_LEVEL_2;
	public static float RATE_VITALITY_LEVEL_3;
	public static float RATE_VITALITY_LEVEL_4;
	public static float RATE_RECOVERY_VITALITY_PEACE_ZONE;
	public static float RATE_VITALITY_LOST;
	public static float RATE_VITALITY_GAIN;
	public static float RATE_RECOVERY_ON_RECONNECT;
	public static float RATE_KARMA_LOST;
	public static float RATE_KARMA_EXP_LOST;
	public static float RATE_SIEGE_GUARDS_PRICE;
	public static int PLAYER_DROP_LIMIT;
	public static int PLAYER_RATE_DROP;
	public static int PLAYER_RATE_DROP_ITEM;
	public static int PLAYER_RATE_DROP_EQUIP;
	public static int PLAYER_RATE_DROP_EQUIP_WEAPON;
	public static float PET_XP_RATE;
	public static int PET_FOOD_RATE;
	public static float SINEATER_XP_RATE;
	public static int KARMA_DROP_LIMIT;
	public static int KARMA_RATE_DROP;
	public static int KARMA_RATE_DROP_ITEM;
	public static int KARMA_RATE_DROP_EQUIP;
	public static int KARMA_RATE_DROP_EQUIP_WEAPON;
	public static float RATE_DEATH_DROP_AMOUNT_MULTIPLIER;
	public static float RATE_SPOIL_DROP_AMOUNT_MULTIPLIER;
	public static float RATE_HERB_DROP_AMOUNT_MULTIPLIER;
	public static float RATE_RAID_DROP_AMOUNT_MULTIPLIER;
	public static float RATE_DEATH_DROP_CHANCE_MULTIPLIER;
	public static float RATE_SPOIL_DROP_CHANCE_MULTIPLIER;
	public static float RATE_HERB_DROP_CHANCE_MULTIPLIER;
	public static float RATE_RAID_DROP_CHANCE_MULTIPLIER;
	public static Map<Integer, Float> RATE_DROP_AMOUNT_BY_ID;
	public static Map<Integer, Float> RATE_DROP_CHANCE_BY_ID;
	public static int DROP_MAX_OCCURRENCES_NORMAL;
	public static boolean DROP_GROUP_INDEPENDENT_ROLLS;
	// Project drop rules (DropRules): items that never drop, and the amount rates on stackable items only.
	public static Set<Integer> DROP_EXCLUDED_ITEMS = Set.of();
	public static boolean DROP_EXCLUDE_SKILL_BOOKS;
	public static boolean DROP_AMOUNT_STACKABLE_ONLY;
	public static int DROP_MAX_OCCURRENCES_RAIDBOSS;
	public static int DROP_ADENA_MIN_LEVEL_DIFFERENCE;
	public static int DROP_ADENA_MAX_LEVEL_DIFFERENCE;
	public static double DROP_ADENA_MIN_LEVEL_GAP_CHANCE;
	public static int DROP_ITEM_MIN_LEVEL_DIFFERENCE;
	public static int DROP_ITEM_MAX_LEVEL_DIFFERENCE;
	public static double DROP_ITEM_MIN_LEVEL_GAP_CHANCE;
	public static int DROP_RAID_MIN_LEVEL_DIFFERENCE;
	public static int DROP_RAID_MAX_LEVEL_DIFFERENCE;
	public static double DROP_RAID_MIN_LEVEL_GAP_CHANCE;
	public static int EVENT_ITEM_MAX_LEVEL_DIFFERENCE;
	public static boolean BOSS_DROP_ENABLED;
	public static int BOSS_DROP_MIN_LEVEL;
	public static int BOSS_DROP_MAX_LEVEL;
	public static List<DropHolder> BOSS_DROP_LIST = new ArrayList<>();
	
	public static void load(String baseConfigPath)
	{
		String ratesConfigFile = String.format("./%s/Rates.ini", baseConfigPath);
		final ConfigReader config = new ConfigReader(ratesConfigFile);
		RATE_XP = config.getFloat("RateXp", 1);
		RATE_SP = config.getFloat("RateSp", 1);
		RATE_BOSS_XP = config.getFloat("BossRateXp", -1);
		RATE_BOSS_SP = config.getFloat("BossRateSp", -1);
		RATE_PARTY_XP = config.getFloat("RatePartyXp", 1);
		RATE_PARTY_SP = config.getFloat("RatePartySp", 1);
		RATE_EXTRACTABLE = config.getFloat("RateExtractable", 1);
		RATE_FAKE_PLAYER_STORE_PRICE = config.getFloat("FakePlayerStorePriceMultiplier", 1);
		RATE_FAKE_PLAYER_STORE_RECIPE_PRICE = config.getFloat("FakePlayerStoreRecipePriceMultiplier", 2.5f);
		RATE_FAKE_PLAYER_STORE_MATERIAL_PRICE = config.getFloat("FakePlayerStoreMaterialPriceMultiplier", 2.5f);
		RATE_FAKE_PLAYER_STORE_BLESSED_SCROLL_PRICE = config.getFloat("FakePlayerStoreBlessedScrollPriceMultiplier", 2.5f);
		FAKE_PLAYER_STORE_GEAR_BUY_MIN = config.getFloat("FakePlayerStoreGearBuyMin", 0.6f);
		FAKE_PLAYER_STORE_GEAR_BUY_MAX = config.getFloat("FakePlayerStoreGearBuyMax", 0.95f);
		FAKE_PLAYER_STORE_CATEGORY_PRICE_EXCLUDED = parseIdList(config.getString("FakePlayerStoreCategoryPriceExcludedItems", "1867,1870,1871,1872,1874,1875,1879,1881,1882,1887,1888,1892,1893,1894,2133,2134,4042,4043,4044,4953,4958,4959,4960,4992,4993,4998,4999,5220,5478,5479,5480,5481,5520,5521,5522,5523,5524,6908,6909,6910,6911,6912,6913,6914,6915,6916"));
		RATE_DROP_MANOR = config.getInt("RateDropManor", 1);
		QUEST_ITEM_DROP_AMOUNT_MULTIPLIER = config.getFloat("QuestItemDropAmountMultiplier", 1);
		RATE_QUEST_REWARD = config.getFloat("RateQuestReward", 1);
		RATE_QUEST_REWARD_XP = config.getFloat("RateQuestRewardXP", 1);
		RATE_QUEST_REWARD_SP = config.getFloat("RateQuestRewardSP", 1);
		RATE_QUEST_REWARD_ADENA = config.getFloat("RateQuestRewardAdena", 1);
		RATE_QUEST_REWARD_USE_MULTIPLIERS = config.getBoolean("UseQuestRewardMultipliers", false);
		RATE_QUEST_REWARD_POTION = config.getFloat("RateQuestRewardPotion", 1);
		RATE_QUEST_REWARD_SCROLL = config.getFloat("RateQuestRewardScroll", 1);
		RATE_QUEST_REWARD_RECIPE = config.getFloat("RateQuestRewardRecipe", 1);
		RATE_QUEST_REWARD_MATERIAL = config.getFloat("RateQuestRewardMaterial", 1);
		RATE_VITALITY_LEVEL_1 = config.getFloat("RateVitalityLevel1", 1.5f);
		RATE_VITALITY_LEVEL_2 = config.getFloat("RateVitalityLevel2", 2);
		RATE_VITALITY_LEVEL_3 = config.getFloat("RateVitalityLevel3", 2.5f);
		RATE_VITALITY_LEVEL_4 = config.getFloat("RateVitalityLevel4", 3);
		RATE_RECOVERY_VITALITY_PEACE_ZONE = config.getFloat("RateRecoveryPeaceZone", 1);
		RATE_VITALITY_LOST = config.getFloat("RateVitalityLost", 1);
		RATE_VITALITY_GAIN = config.getFloat("RateVitalityGain", 1);
		RATE_RECOVERY_ON_RECONNECT = config.getFloat("RateRecoveryOnReconnect", 4);
		RATE_KARMA_LOST = config.getFloat("RateKarmaLost", -1);
		if (RATE_KARMA_LOST == -1)
		{
			RATE_KARMA_LOST = RATE_XP;
		}
		RATE_KARMA_EXP_LOST = config.getFloat("RateKarmaExpLost", 1);
		RATE_SIEGE_GUARDS_PRICE = config.getFloat("RateSiegeGuardsPrice", 1);
		PLAYER_DROP_LIMIT = config.getInt("PlayerDropLimit", 3);
		PLAYER_RATE_DROP = config.getInt("PlayerRateDrop", 5);
		PLAYER_RATE_DROP_ITEM = config.getInt("PlayerRateDropItem", 70);
		PLAYER_RATE_DROP_EQUIP = config.getInt("PlayerRateDropEquip", 25);
		PLAYER_RATE_DROP_EQUIP_WEAPON = config.getInt("PlayerRateDropEquipWeapon", 5);
		PET_XP_RATE = config.getFloat("PetXpRate", 1);
		PET_FOOD_RATE = config.getInt("PetFoodRate", 1);
		SINEATER_XP_RATE = config.getFloat("SinEaterXpRate", 1);
		KARMA_DROP_LIMIT = config.getInt("KarmaDropLimit", 10);
		KARMA_RATE_DROP = config.getInt("KarmaRateDrop", 70);
		KARMA_RATE_DROP_ITEM = config.getInt("KarmaRateDropItem", 50);
		KARMA_RATE_DROP_EQUIP = config.getInt("KarmaRateDropEquip", 40);
		KARMA_RATE_DROP_EQUIP_WEAPON = config.getInt("KarmaRateDropEquipWeapon", 10);
		RATE_DEATH_DROP_AMOUNT_MULTIPLIER = config.getFloat("DeathDropAmountMultiplier", 1);
		RATE_SPOIL_DROP_AMOUNT_MULTIPLIER = config.getFloat("SpoilDropAmountMultiplier", 1);
		RATE_HERB_DROP_AMOUNT_MULTIPLIER = config.getFloat("HerbDropAmountMultiplier", 1);
		RATE_RAID_DROP_AMOUNT_MULTIPLIER = config.getFloat("RaidDropAmountMultiplier", 1);
		RATE_DEATH_DROP_CHANCE_MULTIPLIER = config.getFloat("DeathDropChanceMultiplier", 1);
		RATE_SPOIL_DROP_CHANCE_MULTIPLIER = config.getFloat("SpoilDropChanceMultiplier", 1);
		RATE_HERB_DROP_CHANCE_MULTIPLIER = config.getFloat("HerbDropChanceMultiplier", 1);
		RATE_RAID_DROP_CHANCE_MULTIPLIER = config.getFloat("RaidDropChanceMultiplier", 1);
		final String[] dropAmountMultiplier = config.getString("DropAmountMultiplierByItemId", "").split(";");
		RATE_DROP_AMOUNT_BY_ID = new HashMap<>(dropAmountMultiplier.length);
		if (!dropAmountMultiplier[0].isEmpty())
		{
			for (String item : dropAmountMultiplier)
			{
				final String[] itemSplit = item.split(",");
				if (itemSplit.length != 2)
				{
					LOGGER.warning(StringUtil.concat("Config.load(): invalid config property -> DropAmountMultiplierByItemId \"", item, "\""));
				}
				else
				{
					try
					{
						RATE_DROP_AMOUNT_BY_ID.put(Integer.parseInt(itemSplit[0]), Float.parseFloat(itemSplit[1]));
					}
					catch (NumberFormatException nfe)
					{
						if (!item.isEmpty())
						{
							LOGGER.warning(StringUtil.concat("Config.load(): invalid config property -> DropAmountMultiplierByItemId \"", item, "\""));
						}
					}
				}
			}
		}
		RATE_SPOIL_AMOUNT_BY_ID = parseItemRates(config.getString("SpoilAmountMultiplierByItemId", ""), "SpoilAmountMultiplierByItemId");
		final String[] dropChanceMultiplier = config.getString("DropChanceMultiplierByItemId", "").split(";");
		RATE_DROP_CHANCE_BY_ID = new HashMap<>(dropChanceMultiplier.length);
		if (!dropChanceMultiplier[0].isEmpty())
		{
			for (String item : dropChanceMultiplier)
			{
				final String[] itemSplit = item.split(",");
				if (itemSplit.length != 2)
				{
					LOGGER.warning(StringUtil.concat("Config.load(): invalid config property -> DropChanceMultiplierByItemId \"", item, "\""));
				}
				else
				{
					try
					{
						RATE_DROP_CHANCE_BY_ID.put(Integer.parseInt(itemSplit[0]), Float.parseFloat(itemSplit[1]));
					}
					catch (NumberFormatException nfe)
					{
						if (!item.isEmpty())
						{
							LOGGER.warning(StringUtil.concat("Config.load(): invalid config property -> DropChanceMultiplierByItemId \"", item, "\""));
						}
					}
				}
			}
		}
		DROP_MAX_OCCURRENCES_NORMAL = config.getInt("DropMaxOccurrencesNormal", 2);
		DROP_GROUP_INDEPENDENT_ROLLS = config.getBoolean("DropGroupIndependentRolls", true);
		final Set<Integer> excluded = new HashSet<>();
		for (String id : config.getString("DropExcludedItems", "").split("[,;\\s]+"))
		{
			if (!id.isEmpty())
			{
				try
				{
					excluded.add(Integer.parseInt(id));
				}
				catch (NumberFormatException e)
				{
					LOGGER.warning(StringUtil.concat("Config.load(): invalid item id in DropExcludedItems \"", id, "\""));
				}
			}
		}
		DROP_EXCLUDED_ITEMS = Set.copyOf(excluded);
		DROP_EXCLUDE_SKILL_BOOKS = config.getBoolean("DropExcludeSkillBooks", false);
		DROP_AMOUNT_STACKABLE_ONLY = config.getBoolean("DropAmountStackableOnly", true);
		DropRules.reset();
		DROP_MAX_OCCURRENCES_RAIDBOSS = config.getInt("DropMaxOccurrencesRaidboss", 7);
		DROP_ADENA_MIN_LEVEL_DIFFERENCE = config.getInt("DropAdenaMinLevelDifference", 8);
		DROP_ADENA_MAX_LEVEL_DIFFERENCE = config.getInt("DropAdenaMaxLevelDifference", 15);
		DROP_ADENA_MIN_LEVEL_GAP_CHANCE = config.getDouble("DropAdenaMinLevelGapChance", 10);
		DROP_ITEM_MIN_LEVEL_DIFFERENCE = config.getInt("DropItemMinLevelDifference", 5);
		DROP_ITEM_MAX_LEVEL_DIFFERENCE = config.getInt("DropItemMaxLevelDifference", 10);
		DROP_ITEM_MIN_LEVEL_GAP_CHANCE = config.getDouble("DropItemMinLevelGapChance", 10);
		DROP_RAID_MIN_LEVEL_DIFFERENCE = config.getInt("DropRaidMinLevelDifference", 2);
		DROP_RAID_MAX_LEVEL_DIFFERENCE = config.getInt("DropRaidMaxLevelDifference", 8);
		DROP_RAID_MIN_LEVEL_GAP_CHANCE = config.getDouble("DropRaidMinLevelGapChance", 10);
		EVENT_ITEM_MAX_LEVEL_DIFFERENCE = config.getInt("EventItemMaxLevelDifference", 9);
		BOSS_DROP_ENABLED = config.getBoolean("BossDropEnable", false);
		BOSS_DROP_MIN_LEVEL = config.getInt("BossDropMinLevel", 40);
		BOSS_DROP_MAX_LEVEL = config.getInt("BossDropMaxLevel", 999);
		BOSS_DROP_LIST.clear();
		for (String s : config.getString("BossDropList", "").trim().split(";"))
		{
			if (s.isEmpty())
			{
				continue;
			}
			BOSS_DROP_LIST.add(new DropHolder(DropType.DROP, Integer.parseInt(s.split(",")[0]), Integer.parseInt(s.split(",")[1]), Integer.parseInt(s.split(",")[2]), (Double.parseDouble(s.split(",")[3]))));
		}
	}
	
	/**
	 * @param value comma separated item ids; blanks and anything that is not a positive number are skipped
	 * @return the ids, sorted
	 */
	private static int[] parseIdList(String value)
	{
		final List<Integer> ids = new ArrayList<>();
		for (String part : value.split(","))
		{
			try
			{
				final int id = Integer.parseInt(part.trim());
				if (id > 0)
				{
					ids.add(id);
				}
			}
			catch (NumberFormatException e)
			{
				// skip blanks and typos
			}
		}
		final int[] result = ids.stream().mapToInt(Integer::intValue).toArray();
		Arrays.sort(result);
		return result;
	}
	
	/** @return the experience rate of a raid or grand boss: BossRateXp, or RateXp when BossRateXp is below 0 */
	public static float bossXpRate()
	{
		return (RATE_BOSS_XP >= 0) ? RATE_BOSS_XP : RATE_XP;
	}
	
	/** @return the skill point rate of a raid or grand boss: BossRateSp, or RateSp when BossRateSp is below 0 */
	public static float bossSpRate()
	{
		return (RATE_BOSS_SP >= 0) ? RATE_BOSS_SP : RATE_SP;
	}
	
	/**
	 * @param itemId an item
	 * @return the spoil amount rate of that item: its SpoilAmountMultiplierByItemId entry, else SpoilDropAmountMultiplier
	 */
	public static float spoilAmountRate(int itemId)
	{
		final Float byId = (RATE_SPOIL_AMOUNT_BY_ID == null) ? null : RATE_SPOIL_AMOUNT_BY_ID.get(itemId);
		return (byId != null) ? byId : RATE_SPOIL_DROP_AMOUNT_MULTIPLIER;
	}
	
	/**
	 * @param value "id,rate;id,rate", empty for none
	 * @param key the config key, for the warning
	 * @return the rate of each item id
	 */
	private static Map<Integer, Float> parseItemRates(String value, String key)
	{
		final Map<Integer, Float> rates = new HashMap<>();
		for (String item : value.split(";"))
		{
			if (item.isBlank())
			{
				continue;
			}
			final String[] itemSplit = item.trim().split(",");
			try
			{
				if (itemSplit.length != 2)
				{
					throw new NumberFormatException();
				}
				rates.put(Integer.parseInt(itemSplit[0].trim()), Float.parseFloat(itemSplit[1].trim()));
			}
			catch (NumberFormatException nfe)
			{
				LOGGER.warning(StringUtil.concat("Config.load(): invalid config property -> ", key, " \"", item, "\""));
			}
		}
		return rates;
	}
}
