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
package modules.livingpopulation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.handler.CommunityBoardHandler;
import org.l2jmobius.gameserver.handler.IParseBoardHandler;
import org.l2jmobius.gameserver.handler.IVoicedCommandHandler;
import org.l2jmobius.gameserver.livingpop.BotDuels;
import org.l2jmobius.gameserver.livingpop.FlagTrainRules;
import org.l2jmobius.gameserver.livingpop.ColdSeedPlan;
import org.l2jmobius.gameserver.livingpop.LivingClock;
import org.l2jmobius.gameserver.livingpop.LivingPopulationConfig;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.livingpop.LivingPopulationPanel;
import org.l2jmobius.gameserver.livingpop.LivingChatter;
import org.l2jmobius.gameserver.livingpop.Revenge;
import org.l2jmobius.gameserver.livingpop.LivingShouts;
import org.l2jmobius.gameserver.livingpop.RelationRules;
import org.l2jmobius.gameserver.livingpop.LivingSupplies;
import org.l2jmobius.gameserver.livingpop.RaidDirector;
import org.l2jmobius.gameserver.livingpop.RaidPlanner;
import org.l2jmobius.gameserver.livingpop.BotParties;
import org.l2jmobius.gameserver.livingpop.ColdKarma;
import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdKillOverride;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.Subclasses;
import org.l2jmobius.gameserver.livingpop.LivingClans;
import org.l2jmobius.gameserver.livingpop.Crafters;
import org.l2jmobius.gameserver.livingpop.CrowdRules;
import org.l2jmobius.gameserver.livingpop.GoalRoute;
import org.l2jmobius.gameserver.livingpop.GearCrafting;
import org.l2jmobius.gameserver.livingpop.GearSources;
import org.l2jmobius.gameserver.livingpop.GearRules;
import org.l2jmobius.gameserver.livingpop.GearCatalog;
import org.l2jmobius.gameserver.livingpop.ShotCrafting;
import org.l2jmobius.gameserver.livingpop.TravelConfig;
import org.l2jmobius.gameserver.livingpop.RecipeGoals;
import org.l2jmobius.gameserver.livingpop.WantedList;
import org.l2jmobius.gameserver.livingpop.ZoneCombat;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.OnServerStart;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDamageDealt;
import org.l2jmobius.gameserver.model.events.holders.actor.npc.attackable.OnAttackableKill;
import org.l2jmobius.gameserver.model.events.holders.actor.player.OnPlayerLevelChanged;
import org.l2jmobius.gameserver.modules.GameModule;
import org.l2jmobius.gameserver.modules.ModuleContext;

/**
 * The thin entry point for the Living Population module (architecture B: the heavy simulation lives in the core
 * {@code org.l2jmobius.gameserver.livingpop} package, gated by this switch). On enable it reads {@code config/module.ini},
 * builds an immutable {@link LivingPopulationConfig}, and hands it to {@link LivingPopulationManager}. When the switch is
 * off, or the directory is removed, the manager is never started and the server is stock. It also registers a
 * GM-only {@code .livingpop} voiced command that prints a one-line population status.
 */
public class LivingPopulationModule implements GameModule
{
	@Override
	public void onEnable(ModuleContext context)
	{
		if (!context.config().getBoolean("Enabled", true))
		{
			return; // Switch off: start nothing, behave as stock.
		}

		final LivingPopulationConfig config = new LivingPopulationConfig( //
			true, //
			Math.max(0, context.config().getInt("PopulationSize", 500)), //
			Math.max(1000L, context.config().getLong("ColdResolveIntervalSeconds", 30L) * 1000L), //
			Math.max(1, context.config().getInt("ColdResolveBatch", 128)), //
			Math.max(0.0, context.config().getDouble("ColdExpPerMobLevel", 13.0)), //
			Math.max(0.0, context.config().getDouble("ColdKillsPerMinute", 12.0)), //
			Math.max(1, context.config().getInt("MaxLevel", 80)), //
			context.config().getBoolean("DirectorEnabled", true), //
			Math.max(0, context.config().getInt("DirectorBandRadius", 2)), //
			Math.max(1.0, context.config().getDouble("DirectorMaxCatchUp", 1.35)), //
			Math.max(0.1, Math.min(1.0, context.config().getDouble("DirectorSlowdown", 0.85))), // 0 would stop leveling
			Math.max(0.0, context.config().getDouble("DirectorCatchUpSlope", 0.06)), //
			context.config().getBoolean("HandoffEnabled", true), //
			Math.max(1000L, context.config().getLong("HandoffCheckSeconds", 5L) * 1000L), //
			Math.max(0.0, context.config().getDouble("HandoffActivationRadius", 3000.0)), //
			Math.max(0.0, context.config().getDouble("HandoffDeactivationRadius", 4000.0)), //
			Math.max(0L, context.config().getLong("HandoffCooldownGraceSeconds", 30L) * 1000L), //
			Math.max(0, context.config().getInt("HandoffMaxHotBots", 0)), // 0 = same as PopulationSize
			context.config().getBoolean("HandoffAllHot", false), //
			context.config().getBoolean("EconomyEnabled", true), //
			Math.max(0.0, context.config().getDouble("AdenaPerMobLevel", 5.0)), //
			Math.max(1, context.config().getInt("SoulshotMilestoneLevel", 6)), //
			Math.max(0L, context.config().getLong("SoulshotMilestoneGrant", 1000L)), //
			Math.max(0.0, context.config().getDouble("SoulshotsPerKill", 6.0)), //
			Math.max(0L, context.config().getLong("SoulshotRestockThreshold", 500L)), //
			Math.max(0L, context.config().getLong("SoulshotRestockBatch", 1000L)), //
			Math.max(0, context.config().getInt("SoulshotCost", 12)), //
			Math.max(0L, context.config().getLong("PotionRestockThreshold", 100L)), //
			Math.max(0L, context.config().getLong("PotionRestockBatch", 500L)), //
			Math.max(0, context.config().getInt("PotionCost", 60)), //
			Math.max(0, context.config().getInt("GearTierLevelStep", 10)), //
			Math.max(0L, context.config().getLong("GearUpgradeCost", 50000L)), //
			Math.max(1000L, context.config().getLong("SnapshotIntervalSeconds", 5L) * 1000L), //
			context.config().getString("SnapshotFile", "log/LivingPopulation.json"), //
			Math.max(0, context.config().getInt("BirthBatch", 10)), //
			Math.max(60_000L, context.config().getLong("BirthIntervalMinutes", 20L) * 60_000L), //
			Math.max(0L, context.config().getLong("BirthSpreadHours", 0L) * 3_600_000L), //
			Math.max(0, context.config().getInt("DirectorLevelGoal", 0)));

		// Phase 5: travel between zones and towns, shopping only in town, player-like supplies.
		final TravelConfig travel = new TravelConfig( //
			context.config().getBoolean("TravelEnabled", true), //
			context.config().getString("ZonesFile", "modules/living-population/data/zones.xml"), //
			Math.max(0, context.config().getInt("PotionStock", 30)), //
			Math.max(0.0, Math.min(1.0, context.config().getDouble("PotionRestockFraction", 0.25))), //
			Math.max(0, context.config().getInt("SoulshotStockMinutes", 30)), //
			Math.max(0.0, Math.min(1.0, context.config().getDouble("SoulshotRestockFraction", 0.2))), //
			Math.max(0L, context.config().getLong("SoulshotMinPurchase", 200L)), //
			Math.max(0.0, context.config().getDouble("SpiritshotsPerKill", 2.0)), //
			Math.max(0, context.config().getInt("EscapeStock", 2)), //
			Math.max(0L, context.config().getLong("ReserveFloor", 500L)), //
			Math.max(0L, context.config().getLong("ReservePerLevel", 100L)), //
			Math.max(0.0, Math.min(0.5, context.config().getDouble("ReserveFraction", 0.10))), // above half it would hardly spend
			Math.max(1.0, context.config().getDouble("MoveSpeed", 120.0)), //
			Math.max(0L, context.config().getLong("EscapeCastSeconds", 20L) * 1000L), //
			Math.max(0L, context.config().getLong("ErrandStopSeconds", 15L) * 1000L), //
			Math.max(0, Math.min(100, context.config().getInt("AfkChancePercent", 15))), //
			Math.max(0L, context.config().getLong("AfkMinMinutes", 2L) * 60_000L), //
			Math.max(0L, context.config().getLong("AfkMaxMinutes", 10L) * 60_000L), //
			Math.max(0.0, context.config().getDouble("ColdPotionsPerHour", 4.0)), //
			Math.max(0, context.config().getInt("ZoneCapacity", 16)), //
			Math.max(30_000L, context.config().getLong("RetrySeconds", 300L) * 1000L), // a shorter wait reruns errands nonstop
			Math.max(0.0, context.config().getDouble("WalkToTownWithin", 5000.0)), //
			context.config().getBoolean("DropIncome", true), //
			Math.max(0.0, context.config().getDouble("ColdDeathsPerHour", 0.3)), //
			Math.max(0L, context.config().getLong("DeathRecoverSeconds", 90L) * 1000L), //
			Math.max(0L, context.config().getLong("RestEveryMinutes", 10L) * 60_000L), //
			Math.max(0L, context.config().getLong("RestSeconds", 60L) * 1000L), //
			Math.max(0L, context.config().getLong("AvoidZoneMinutes", 60L) * 60_000L), //
			context.config().getBoolean("ClassChanges", true), //
			new long[]
			{
				Math.max(0L, context.config().getLong("ClassQuestMinutes1", 60L) * 60_000L),
				Math.max(0L, context.config().getLong("ClassQuestMinutes2", 180L) * 60_000L),
				Math.max(0L, context.config().getLong("ClassQuestMinutes3", 240L) * 60_000L)
			}, //
			context.config().getBoolean("SkillTraining", true), //
			context.config().getBoolean("GearSlots", true), //
			context.config().getBoolean("GearTrade", true), //
			freeTeleportLevel(context.config().getInt("FreeTeleportLevel", -1)));

		// Bot pets: the share of bots that run a pet quest (a wolf or a hatchling) and keep the pet.
		ColdLife.setPetQuestChance(context.config().getDouble("PetQuestChance", 7.0));
		ColdLife.setStriders(context.config().getBoolean("BotStriders", true));
		ColdLife.setBabyPetShare(context.config().getDouble("BabyPetShare", 25.0));
		ColdLife.setSideQuestChance(context.config().getDouble("SideQuestChance", 10.0));
		ColdLife.setMounts(context.config().getBoolean("BotMounts", true));
		ColdLife.setQuestStallMinutes(context.config().getLong("QuestStallMinutes", 180L));
		// Player killers: a small share of bots are prone to killing weaker lone bots; a bot with many PKs repents at Q422.
		ColdKarma.configure(context.config().getDouble("BotPkChancePercent", 5.0), context.config().getBoolean("BotPkPlayers", false), context.config().getInt("BotRepentPkKills", 10), org.l2jmobius.gameserver.config.RatesConfig.RATE_KARMA_EXP_LOST);
		ColdLife.setWyverns(context.config().getBoolean("BotWyvern", true));
		// Experimental: rotating bot downtime, a share of the population off hunting at a time.
		ColdLife.setDowntime(context.config().getDouble("DowntimePercent", 20.0), context.config().getDouble("DowntimeHours", 2.0));
		ColdLife.setDowntimeLogout(context.config().getInt("DowntimeLogoutPercent", 50));
		ColdLife.setPrivateStores(context.config().getBoolean("PrivateStores", true));
		ColdLife.setManufactureStores(context.config().getBoolean("ManufactureStores", true));
		ColdLife.setCraftersHot(context.config().getBoolean("CraftersStayHot", true));
		ColdLife.setQuestGates(LivingClans::questGate); // clan level and clan leader gates read the server's clans
		ColdLife.setNoblessePath(context.config().getBoolean("NoblessePath", true), org.l2jmobius.gameserver.config.PlayerConfig.ALT_GAME_SUBCLASS_WITHOUT_QUESTS, org.l2jmobius.gameserver.config.PlayerConfig.MAX_SUBCLASS > 0);
		Subclasses.setStartLevel(org.l2jmobius.gameserver.config.PlayerConfig.BASE_SUBCLASS_LEVEL);
		ColdLife.setClanReputation(LivingClans::addQuestReputation); // Q508 to Q510 pay their clan reputation
		ColdLife.setFateWeaponSink(context.config().getBoolean("Q234WeaponSink", false));
		ColdLife.setEnchanting(context.config().getBoolean("BotEnchanting", true));
		ColdLife.setSpecialAbilities(context.config().getBoolean("BotSpecialAbilities", true));
		LivingPopulationManager.getInstance().setColdOlympiad(context.config().getBoolean("ColdOlympiad", true));
		LivingPopulationManager.getInstance().setHotOlympiad(context.config().getBoolean("HotOlympiad", true));
		org.l2jmobius.gameserver.livingpop.ColdHeroes.setEnabled(context.config().getBoolean("BotHeroes", true));

		// Zone combat: each cold bot's kill and death rates come from its gear and skills against its zone's monsters.
		LivingPopulationManager.getInstance().setZoneCombat(new ZoneCombat.Params( //
			context.config().getBoolean("ZoneCombat", true), //
			config.killsPerMinute(), //
			Math.max(0.05, Math.min(0.95, context.config().getDouble("ColdFightShare", 0.5))), //
			Math.max(0.0, Math.min(1.0, context.config().getDouble("SkillDamageFloor", 0.5))), //
			Math.max(0.1, context.config().getDouble("MaxKillsPerMinute", 24.0)), //
			Math.max(0.01, context.config().getDouble("MinDeathFactor", 0.25)), //
			Math.max(0.01, context.config().getDouble("MaxDeathFactor", 4.0)), //
			config.gearTierLevelStep()), //
			context.config().getString("ZoneCombatFile", "modules/living-population/data/zone_combat.tsv"), //
			context.config().getBoolean("ExpLevelGap", true), //
			// Buffed leveling: emulate buffers keeping the bots buffed. Off gives every role a share of 0.
			context.config().getBoolean("BuffedLeveling", false)
				? new double[]
				{
					Math.max(0.0, Math.min(1.0, context.config().getDouble("BuffShareTank", 1.0))),
					Math.max(0.0, Math.min(1.0, context.config().getDouble("BuffShareMelee", 1.0))),
					Math.max(0.0, Math.min(1.0, context.config().getDouble("BuffShareBow", 1.0))),
					Math.max(0.0, Math.min(1.0, context.config().getDouble("BuffShareMage", 1.0)))
				}
				: new double[4]);
		// Shots: a bot without its soulshots (spiritshots for a mystic) does less damage. 1.0 turns a shot's bonus off.
		final boolean shotsMatter = context.config().getBoolean("ShotsMatter", true);
		LivingPopulationManager.getInstance().setShotDamage( //
			shotsMatter ? Math.max(1.0, context.config().getDouble("SoulshotDamage", 2.0)) : 1.0, //
			shotsMatter ? Math.max(1.0, context.config().getDouble("SpiritshotDamage", 1.41)) : 1.0);
		LivingPopulationManager.getInstance().setParty( //
			context.config().getBoolean("ColdParty", true), //
			context.config().getBoolean("PartyHealers", true), //
			new ZoneCombat.PartyParams(true, Math.max(0.0, Math.min(1.0, context.config().getDouble("PartyHealCoverage", 0.75))), Math.max(0.0, Math.min(1.0, context.config().getDouble("PartyChainChance", 0.3))), Math.max(0.0, context.config().getDouble("PartyResetSeconds", 45.0)), Math.max(0.0, context.config().getDouble("PartyHealMpPerHp", 0.12)), Math.max(0.0, context.config().getDouble("ColdDeathsPerHour", 0.3))));
		LivingPopulationManager.getInstance().setQuests(context.config().getBoolean("Quests", true), context.config().getInt("MaxActiveQuests", 3), context.config().getInt("QuestZoneBonusPercent", 25), idsOf(context.config().getString("QuestExclude", "")));
		LivingPopulationManager.getInstance().setRealParties(new BotParties.Params(context.config().getBoolean("RealParties", true), Math.max(0, context.config().getInt("RealPartyLevelRange", 5)), Math.max(2, Math.min(9, context.config().getInt("RealPartyMaxSize", 9))), Math.max(1L, context.config().getLong("RealPartyStayMinMinutes", 60L)) * 60_000L, Math.max(1L, context.config().getLong("RealPartyStayMaxMinutes", 180L)) * 60_000L, Math.max(1, context.config().getInt("RealPartyMaxDeaths", 2)), Math.max(0.0, Math.min(1.0, context.config().getDouble("PartyHealCoverage", 0.75))), Math.max(1.0, context.config().getDouble("PartyClanWeight", 3.0))));
		LivingPopulationManager.getInstance().setHotPartyPulls(context.config().getBoolean("HotPartyPulls", true));
		final Map<String, Integer> raceShares = new HashMap<>();
		raceShares.put("Human", Math.max(0, context.config().getInt("RaceShareHuman", 22)));
		raceShares.put("Elf", Math.max(0, context.config().getInt("RaceShareElf", 22)));
		raceShares.put("DarkElf", Math.max(0, context.config().getInt("RaceShareDarkElf", 22)));
		raceShares.put("Orc", Math.max(0, context.config().getInt("RaceShareOrc", 22)));
		raceShares.put("Dwarf", Math.max(0, context.config().getInt("RaceShareDwarf", 12)));
		LivingPopulationManager.getInstance().setRaceShares(raceShares);
		ColdSeedPlan.setNamedBots(context.config().getBoolean("NamedBots", true));
		LivingPopulationManager.getInstance().setCrowd(new CrowdRules.Params(context.config().getBoolean("CrowdLearning", true), context.config().getBoolean("CrowdShareFirst", true), context.config().getBoolean("CrowdStickiness", true), context.config().getBoolean("CrowdBusyHours", true), Math.max(0L, context.config().getLong("CrowdMinStayMinutes", 30L)) * 60_000L));
		// Zones the bots lately found too little to fight in are not chosen until the record fades (FPC-546).
		org.l2jmobius.gameserver.livingpop.ColdLife.zoneYield().setParams(new org.l2jmobius.gameserver.livingpop.ZoneYield.Params(context.config().getBoolean("ZoneYieldLearning", true), Math.max(0.0, context.config().getDouble("ZoneYieldMinKillsPerMinute", 0.35)), Math.max(1.0, context.config().getDouble("ZoneYieldEvidenceMinutes", 60.0)), (long) (Math.max(0.1, context.config().getDouble("ZoneYieldHalfLifeHours", 3.0)) * 3_600_000L)));
		LivingPopulationManager.getInstance().setRangedWalk(context.config().getDouble("ZoneRangedWalk", 0.5));
		LivingPopulationManager.getInstance().setHpDeaths(context.config().getBoolean("ZoneHpDeaths", true), context.config().getDouble("ZoneFightRisk", 0.002));
		org.l2jmobius.gameserver.livingpop.ChestRules.setEnabled(context.config().getBoolean("BotTreasureChests", true));
		LivingPopulationManager.getInstance().setExtraMonsters(chancesOf(context.config().getString("ZoneExtraMonsterChances", "0.15,0.075,0.04,0.02,0.01")));
		LivingPopulationManager.getInstance().setRotationWindow(context.config().getInt("ZoneRotationWindowSeconds", 60));
		LivingPopulationManager.getInstance().setShotModel(context.config().getBoolean("ShotsFromHits", true), context.config().getDouble("MeleeAttackSeconds", 1.4), context.config().getDouble("BowAttackSeconds", 2.4), context.config().getDouble("CastSeconds", 2.2));
		org.l2jmobius.gameserver.livingpop.BotPartyRooms.setEnabled(context.config().getBoolean("PartyRooms", true));
		org.l2jmobius.gameserver.livingpop.BeastFeeding.setEnabled(context.config().getBoolean("BotBeastFarm", true));
		LivingSupplies.setArrowBatch(context.config().getLong("ArrowBatch", 2000L));
		LivingPopulationManager.getInstance().setTownStockShops(context.config().getBoolean("TownStockShops", true));
		FlagTrainRules.setSettings(new FlagTrainRules.Settings( //
			context.config().getBoolean("FlagWaitOut", true), Math.max(0L, context.config().getLong("FlagWaitMaxSeconds", 180L)) * 1000L, //
			context.config().getBoolean("FlagAvoidGuards", true), Math.max(0, context.config().getInt("FlagGuardRange", 900)), //
			context.config().getBoolean("TrainReact", true), Math.max(1, context.config().getInt("TrainMinMobs", 4)), Math.max(1L, context.config().getLong("TrainFleeSeconds", 8L)) * 1000L, context.config().getBoolean("TrainFleeSteer", true), //
			context.config().getBoolean("ColdTrains", false), Math.max(0, Math.min(100, context.config().getInt("ColdTrainPercent", 10))), Math.max(1L, context.config().getLong("ColdTrainMinutes", 10L)) * 60_000L));
		LivingPopulationManager.getInstance().setBotDyes(context.config().getBoolean("BotDyes", true));
		LivingPopulationManager.getInstance().setFishing(context.config().getInt("BotFishingPercent", 5), context.config().getInt("BotFishingMinutes", 60), context.config().getInt("BotFishingChampionshipCatches", 20));
		LivingPopulationManager.getInstance().setManor(context.config().getBoolean("BotManor", true), context.config().getBoolean("ManorSteward", false), context.config().getInt("ManorStewardHours", 24));
		ColdLife.setFishRewards(context.config().getBoolean("BotFishingRewards", true));
		LivingPopulationManager.getInstance().setBotItems(context.config().getBoolean("BotItems", true), context.config().getInt("BotItemsFutureGearLevels", 5), context.config().getInt("BotItemsLoadPercent", 50), context.config().getInt("BotItemsTownAtPercent", 80));
		LivingPopulationManager.getInstance().setTownStockHalfLife(context.config().getDouble("TownStockHalfLifeHours", 1.0));
		LivingPopulationManager.getInstance().setHunterListings(context.config().getBoolean("HuntersOwnLoot", true), context.config().getDouble("HunterListingHours", 24.0));
		LivingPopulationManager.getInstance().setUnsoldListingPrice(context.config().getInt("UnsoldListingPricePercent", 0));
		LivingPopulationManager.getInstance().setMarketPrices(context.config().getBoolean("MarketPrices", true), context.config().getDouble("MarketReviewHours", 6.0), context.config().getInt("MarketStepPercent", 5), context.config().getInt("MarketMaxPercent", 200));
		LivingPopulationManager.getInstance().setBuyOrders(context.config().getBoolean("BuyOrders", true), context.config().getDouble("BuyOrderHours", 24.0), context.config().getInt("BuyOrderPricePercent", 100), context.config().getInt("BuyOrderBudgetPercent", 50));
		LivingPopulationManager.getInstance().setShotShops(context.config().getBoolean("ShotShops", true), context.config().getInt("ShotShopPricePercent", 150));
		LivingPopulationManager.getInstance().setPlayerBuyOrders(context.config().getBoolean("PlayerBuyOrders", true), context.config().getInt("PlayerBuyOrderMax", 5), context.config().getDouble("PlayerBuyOrderHours", 48.0));
		LivingPopulationManager.getInstance().setBotsAtPlayerStores(context.config().getBoolean("BotsAtPlayerStores", true));
		LivingPopulationManager.getInstance().setBotStalls(context.config().getBoolean("BotStalls", true), context.config().getString("BotStallTowns", "Giran:80:40:30, Gludio:15:8:6, Dion:15:8:6, *:10:5:3"), context.config().getDouble("BotStallRotateHours", 3.0));
		LivingPopulationManager.getInstance().setGearFromBots(context.config().getBoolean("GearFromBotsFirst", true), context.config().getInt("GearTradePricePercent", 100), context.config().getDouble("GearOrderHours", 6.0));
		LivingPopulationManager.getInstance().setTraders(new LivingPopulationManager.TraderConfig(Math.max(100, context.config().getInt("TraderPricePercent", 120)), Math.max(0L, context.config().getLong("TraderCap", 5L)), Math.max(0L, context.config().getLong("TraderStackCap", 250L)), LivingPopulationManager.TraderConfig.parseCaps(context.config().getString("TraderCaps", ""))));
		final String overflowTown = context.config().getString("OverflowTown", "Giran").trim();
		LivingPopulationManager.getInstance().setOverflow(new LivingPopulationManager.OverflowConfig(overflowTown.isEmpty() ? null : overflowTown, Math.max(1, context.config().getInt("OverflowMinutes", 60)), Math.max(0, Math.min(100, context.config().getInt("OverflowReservePercent", 50))), Math.max(0L, context.config().getLong("OverflowCap", 20L)), Math.max(0L, context.config().getLong("OverflowStackCap", 400L)), LivingPopulationManager.TraderConfig.parseCaps(context.config().getString("OverflowCaps", ""))));
		org.l2jmobius.gameserver.livingpop.LivingClans.loadSettings("modules/living-population/config/clans.ini");
		org.l2jmobius.gameserver.livingpop.LivingClans.setPace(context.config().getInt("ClanPassMinutes", 5), context.config().getInt("ClanJoinsPerPass", 50));
		org.l2jmobius.gameserver.livingpop.LivingClans.setCastleOps(context.config().getBoolean("ClanCastleOps", true));
		org.l2jmobius.gameserver.livingpop.LivingClans.setCastleMercenaries(context.config().getBoolean("CastleMercenaries", true));
		org.l2jmobius.gameserver.livingpop.LivingClans.setClanSkills(context.config().getBoolean("ClanSkills", true), context.config().getBoolean("AcademyGraduates", true));
		LivingPopulationManager.getInstance().setClans(context.config().getBoolean("LivingClans", true));
		org.l2jmobius.gameserver.livingpop.BotLottery.setEnabled(context.config().getBoolean("BotLottery", true));
		org.l2jmobius.gameserver.livingpop.BotRace.setEnabled(context.config().getBoolean("BotRace", true));
		org.l2jmobius.gameserver.livingpop.LivingClans.setClanHalls(context.config().getBoolean("ClanHalls", true));
		org.l2jmobius.gameserver.livingpop.LivingSieges.setHallSieges(context.config().getBoolean("HallSieges", true));
		// Living bot shouts (FPC-406): real events, fixed lines, inside the world public chat budget.
		// Living Relationships phase 3 (FPC-413): Short sends the brain one remembered fact and the last 4 whisper lines (best
		// for local models), Full every fact and all saved lines (cloud models).
		// Living Relationships phase 4 (FPC-414): what a bot does about what it remembers.
		RelationRules.setSettings(new RelationRules.Settings( //
			Math.max(0, context.config().getInt("ResentRefuseAbove", 30)), //
			Math.max(0, context.config().getInt("ResentAvoidOfferAbove", 15)), //
			Math.max(0.0, context.config().getDouble("TrustOfferWeight", 2.0)), //
			Math.max(0.0, context.config().getDouble("TrustClanBonusPercent", 20.0))));
		org.l2jmobius.gameserver.livingpop.BotRecommends.setEnabled(context.config().getBoolean("BotRecommends", true));
		// Living Relationships phase 5 (FPC-415): free living chat in shout, off by default.
		LivingPopulationManager.getInstance().setChatter(new LivingChatter.Settings( //
			!context.config().getBoolean("LivingShoutEventsOnly", false), //
			Math.max(10L, context.config().getLong("LivingChatIntervalSeconds", 120L)) * 1000L, //
			Math.max(1L, context.config().getLong("LivingChatBotCooldownMinutes", 60L)) * 60_000L));
		LivingPopulationManager.getInstance().setMemoryPrompt("Full".equalsIgnoreCase(context.config().getString("LivingMemoryPrompt", "Short").trim()));
		LivingPopulationManager.getInstance().setShouts(new LivingShouts.Settings( //
			context.config().getBoolean("LivingShouts", true), //
			Math.max(5L, context.config().getLong("LivingShoutIntervalSeconds", 30L)) * 1000L, //
			Math.max(0L, context.config().getLong("LivingShoutBotCooldownMinutes", 20L)) * 60_000L, //
			Math.max(0L, context.config().getLong("LivingShoutLfpCooldownMinutes", 45L)) * 60_000L, //
			Math.max(0L, context.config().getLong("LivingShoutLfpWorldGapMinutes", 3L)) * 60_000L, //
			Math.max(0L, context.config().getLong("LivingShoutRecruitHours", 3L)) * 3_600_000L, //
			Math.max(0L, context.config().getLong("LivingShoutRecruitWorldGapMinutes", 10L)) * 60_000L, //
			Math.max(1L, context.config().getLong("LivingShoutRaidMaxMinutes", 30L)) * 60_000L, //
			context.config().getBoolean("ClassChanges", true)));
		Revenge.setSettings(new Revenge.Settings( //
			context.config().getBoolean("PvpRevenge", true), //
			context.config().getBoolean("PvpCallForHelp", true), //
			context.config().getBoolean("PvpCorpseCamping", false), //
			Math.max(1L, context.config().getLong("PvpRevengeHours", 24L)) * 3_600_000L, //
			Math.max(1L, context.config().getLong("PvpCampMinutes", 10L)) * 60_000L, //
			Math.max(1, context.config().getInt("PvpCampAfterKills", 2)), //
			Math.max(1, context.config().getInt("PvpCampGiveUpDeaths", 3)), //
			Revenge.DEFAULTS.helpRadius(), //
			Revenge.DEFAULTS.helpers()));
		LivingPopulationManager.getInstance().setRaidLootPrice(context.config().getInt("RaidLootPricePercent", 80));
		LivingPopulationManager.getInstance().setRaidLootToTrader(context.config().getBoolean("RaidLootToTrader", false));
		LivingPopulationManager.getInstance().setTraderMinItemPrice(context.config().getLong("TraderMinItemPrice", 1000L));
		LivingPopulationManager.getInstance().setShopPrices(context.config().getInt("TraderShopPriceMin", 70), context.config().getInt("TraderShopPriceMax", 90));
		LivingPopulationManager.getInstance().setCrafterTrades(Crafters.Weights.parse(context.config().getString("CrafterTrades", "shots:1,gear:1,both:1")));
		ColdLife.setZoneMoneyWeight(context.config().getDouble("ZoneMoneyWeight", 0.6));
		ColdLife.setTestShotsAtCost(context.config().getBoolean("TestShotsAtCost", false));
		ColdLife.setBridgeWeapon(context.config().getBoolean("BridgeWeapon", true));
		ColdBot.setSmoothRates(context.config().getBoolean("SmoothSupplyRates", true));
		ColdLife.setNoGradeSupplies(context.config().getBoolean("NoGradeSoulshots", false), context.config().getInt("NoGradePotionStock", 5));
		ColdLife.setGearRules(context.config().getBoolean("GearRules", false) ? new GearRules.Params(Math.max(0, context.config().getInt("GearJewelrySharePercent", 10)) / 100.0, Math.max(0, context.config().getInt("GearHorizonLevels", 3)), Math.max(0, context.config().getInt("GearSmallSharePercent", 10)) / 100.0, Math.max(0, context.config().getInt("GearArmorTie", 3))) : null);
		final String testGear = context.config().getString("TestGearAll", "Off").trim().toLowerCase();
		final int testGearGrade;
		switch (testGear) // a switch statement: module scripts compile at Java 8
		{
			case "auto":
			{
				testGearGrade = -1;
				break;
			}
			case "ng":
			{
				testGearGrade = 0;
				break;
			}
			case "d":
			{
				testGearGrade = 1;
				break;
			}
			case "c":
			{
				testGearGrade = 2;
				break;
			}
			case "b":
			{
				testGearGrade = 3;
				break;
			}
			case "a":
			{
				testGearGrade = 4;
				break;
			}
			case "s":
			{
				testGearGrade = 5;
				break;
			}
			default:
			{
				testGearGrade = LivingPopulationManager.TEST_GEAR_OFF;
				break;
			}
		}
		LivingPopulationManager.getInstance().setTestGearAll(testGearGrade);
		if (testGearGrade == -1)
		{
			context.events().onGlobal(EventType.ON_PLAYER_LEVEL_CHANGED, (OnPlayerLevelChanged event) -> LivingPopulationManager.getInstance().onPlayerLevel(event.getPlayer(), event.getOldLevel(), event.getNewLevel()));
		}
		ColdLife.setAugments(context.config().getBoolean("BotAugmentation", true));
		GearCatalog.loadArmorTable(context.config().getString("ArmorRanksFile", "modules/living-population/data/armor_ranks.tsv"));
		ColdLife.setGoals(new GoalRoute.Params(context.config().getBoolean("FarmForGoals", true), Math.max(1.0, context.config().getDouble("FarmFasterBy", 1.5)), Math.max(0.0, context.config().getDouble("FarmMinHours", 1.0))), context.config().getInt("GradeSaveLevels", 3));
		LivingPopulationManager.getInstance().setWanted(new WantedList.Params(context.config().getBoolean("WantedList", true), Math.max(0.1, context.config().getDouble("WantedTargetHours", 4.0)), Math.max(1, context.config().getInt("WantedMaxChasers", 5)), Math.max(1.0, context.config().getDouble("WantedMaxHours", 24.0)), Math.max(1, context.config().getInt("RecipeGoalMinChasers", 3))));
		LivingPopulationManager.getInstance().setGearTradeCraftable(context.config().getBoolean("GearTradeCraftable", true));
		LivingPopulationManager.getInstance().setRecipeGoals(context.config().getString("RecipeGoalsFile", "modules/living-population/data/recipe_goals.tsv"), new RecipeGoals.Params(context.config().getBoolean("RecipeGoals", true), Math.max(0, context.config().getInt("RecipeGoalLeadLevels", 5)), Math.max(1, context.config().getInt("RecipeGoalMinBots", 3))));
		LivingPopulationManager.getInstance().setCrystallize(idsOf(context.config().getString("CrystallizeProtectedSets", "352,395,437,356,401,442,439,398,358,2391,2398,2381,2392,2399,2383,2395,2409,374,2394,2408,6373,6379,6383")), Math.max(0L, context.config().getLong("CrafterCrystalKeep", 500L)), context.config().getBoolean("CrystalFallback", true));
		LivingPopulationManager.getInstance().setMerchant(context.config().getBoolean("MerchantCrafting", true)
			? new LivingPopulationManager.MerchantConfig(new ShotCrafting.Prices(context.config().getLong("MerchantSoulOrePrice", 275L), context.config().getLong("MerchantSpiritOrePrice", 440L), context.config().getLong("MerchantDCrystalCost", 596L), context.config().getLong("MerchantCCrystalCost", 2799L), context.config().getLong("MerchantBCrystalCost", 6382L), context.config().getLong("MerchantACrystalCost", 12793L), context.config().getLong("MerchantSCrystalCost", 22000L)), Math.max(1, context.config().getInt("MerchantCraftMinutes", 30)) * 60_000L, Math.max(0.1, context.config().getDouble("MerchantHoursOfStock", 2.0)), Math.max(1L, context.config().getLong("MerchantMaxCrafts", 100L)), Math.max(1, context.config().getInt("MerchantDemandHours", 6)), Math.max(0.0, context.config().getDouble("MerchantMaxMarkup", 0.5)), context.config().getBoolean("MerchantGearCrafting", true) //
				? new GearCrafting.Params(Math.max(0L, context.config().getLong("MerchantWorkingCapital", 3_000_000L)), Math.max(0.0, Math.min(1.0, context.config().getDouble("MerchantUpgradeShare", 0.5))), Math.max(1.0, context.config().getDouble("MerchantGearCraftMinutes", 45.0)), Math.max(1L, context.config().getLong("MerchantShopLegSeconds", 120L)) * 1000L, Math.max(0L, context.config().getLong("MerchantMeetMinutes", 20L)) * 60_000L, Math.max(0.1, Math.min(1.0, context.config().getDouble("MerchantStockShareMin", 0.6))), Math.max(0.1, Math.min(1.0, context.config().getDouble("MerchantStockShareMax", 0.8))), Math.max(1L, context.config().getLong("MerchantReadyHours", 6L)) * 3_600_000L, Math.max(1L, context.config().getLong("MerchantWishHours", 24L)) * 3_600_000L, (int) Math.max(1L, context.config().getLong("MerchantGearStreakMin", GearCrafting.STREAK_MIN)), (int) Math.max(1L, context.config().getLong("MerchantGearStreakMax", GearCrafting.STREAK_MAX)), Math.max(1L, context.config().getLong("MerchantGearHuntMinutes", GearCrafting.HUNT_MS / 60_000L)) * 60_000L)
				: null, Math.max(0L, context.config().getLong("MerchantIsleMinCrafts", 20L)))
			: null);
		LivingPopulationManager.getInstance().setRaids(context.config().getBoolean("RaidParties", true)
			? new RaidDirector.Config(Math.max(1, context.config().getInt("RaidMinLevel", 20)), Math.max(1, context.config().getInt("RaidMaxLevel", 87)), Math.max(0, context.config().getInt("RaidLevelsBelow", 5)), Math.max(0, context.config().getInt("RaidLevelsAbove", 10)), Math.max(1, context.config().getInt("RaidCheckMinutes", 5)) * 60_000L, Math.max(0, context.config().getInt("RaidGatherMinutes", 5)) * 60_000L, Math.max(0, context.config().getInt("RaidCooldownMinutes", 30)) * 60_000L, Math.max(0, context.config().getInt("RaidRetries", 1)),
				new RaidPlanner.Params(Math.max(2, context.config().getInt("RaidMinParty", 6)), Math.min(200, Math.max(2, context.config().getInt("RaidMaxParty", 45))), Math.max(0.0, Math.min(1.0, context.config().getDouble("RaidMinWinChance", 0.8))), 70.0, Math.max(0.1, context.config().getDouble("RaidBossBurst", 1.0)), 1.8, 240.0, Math.max(60.0, context.config().getDouble("RaidMaxFightMinutes", 30.0) * 60.0), Math.max(1.0, context.config().getDouble("RaidBossSkillSeconds", 15.0)), Math.max(1.0, context.config().getDouble("RaidClanWeight", 3.0)), raidChecks(context)), context.config().getBoolean("RaidWorldSync", true), idsOf(context.config().getString("RaidExcludeBosses", "")), context.config().getBoolean("RaidQuestBosses", true), context.config().getBoolean("BotGrandBosses", true), context.config().getBoolean("RaidFormulaFallback", true))
			: null);
		LivingPopulationManager.getInstance().setSelfHeal(context.config().getBoolean("SelfHeal", true));
		RaidDirector.setRiftRuns(context.config().getBoolean("BotDimensionalRift", true));
		LivingPopulationManager.getInstance().setStartingBuffs(context.config().getBoolean("StartingBuffs", true));
		LivingPopulationManager.getInstance().setRestAndEvasion(context.config().getBoolean("ZoneRest", true), context.config().getBoolean("ZoneEvasion", true));
		LivingPopulationManager.getInstance().setRotationTtk(context.config().getBoolean("ZoneRotationTtk", true));
		LivingPopulationManager.getInstance().setBlessedSpiritshots( //
			shotsMatter ? Math.max(1.0, context.config().getDouble("BlessedSpiritshotDamage", 2.0)) : 1.0, //
			Math.max(0.0, Math.min(1.0, context.config().getDouble("BlessedSpiritshotShare", 0.0))));
		// Zone limits: the zone's respawns cap what its bots can kill; aggressive zones are riskier (packs, pulls).
		LivingPopulationManager.getInstance().setZoneLimits( //
			context.config().getBoolean("RespawnLimit", true), //
			Math.max(0.0, Math.min(1.0, context.config().getDouble("RespawnUsableShare", 0.5))), //
			context.config().getBoolean("AggroPulls", true) ? Math.max(0.0, context.config().getDouble("AggroPullRisk", 1.0)) : 0.0, //
			context.config().getBoolean("ZoneExp", true));
		LivingPopulationManager.getInstance().setAnalysisExport(context.config().getBoolean("AnalysisExport", true), context.config().getInt("AnalysisSampleMinutes", 10), context.config().getInt("AnalysisMaxMb", 50));
		LivingPopulationManager.getInstance().setHotStuckSeconds(context.config().getInt("HotStuckSeconds", 180));
		LivingPopulationManager.getInstance().setGiveItems(context.config().getBoolean("GiveItems", true));
		LivingPopulationManager.getInstance().setSpotDisputes(context.config().getBoolean("SpotDisputes", true));
		LivingPopulationManager.getInstance().setForgeAreas(context.config().getBoolean("ForgeHuntingAreas", true));
		BotDuels.setEnabled(context.config().getBoolean("BotDuels", true));
		LivingPopulationManager.getInstance().setFreeBuffSuite(context.config().getBoolean("FreeBuffSuite", false));
		LivingPopulationManager.getInstance().setColdModel(context.config().getInt("ColdModel", 4));
		LivingPopulationManager.getInstance().setMammonVisits(context.config().getBoolean("MammonVisits", true));
		LivingPopulationManager.getInstance().setStrifeContest(context.config().getInt("StrifeContestDays", 7), context.config().getString("StrifeContestScoring", "Average"));
		LivingPopulationManager.getInstance().setBotFestival(context.config().getBoolean("BotFestival", true));
		LivingPopulationManager.getInstance().setBotFestivalCountsForScore(context.config().getBoolean("BotFestivalCountsForScore", false));
		LivingPopulationManager.getInstance().setSimSeed(context.config().getLong("SimSeed", 0L));
		LivingClock.setSpeed(context.config().getInt("SimSpeed", 1)); // before start: the clock file is restored at this speed
		ColdKillOverride.set(context.config().getDouble("ColdKillsPerMinuteOverride", 0.0)); // test tool, 0 = off
		context.events().onGlobal(EventType.ON_SERVER_START, (OnServerStart event) -> LivingPopulationManager.getInstance().serverStarted()); // every spawn is in place: the hunting areas are set up
		LivingPopulationManager.getInstance().start(config, travel);
		context.handlers().registerVoicedCommand(new LivingPopulationStatusCommand());
		context.handlers().registerVoicedCommand(new ClanJoinCommand());
		context.handlers().registerBypass(LivingPopulationPanel.getInstance());
		if (context.config().getBoolean("AnalysisExport", true) && context.config().getBoolean("FightLog", false))
		{
			final FightLog fights = new FightLog();
			context.events().onGlobal(EventType.ON_CREATURE_DAMAGE_DEALT, (OnCreatureDamageDealt event) -> fights.onDamage(event));
			context.events().onGlobal(EventType.ON_ATTACKABLE_KILL, (OnAttackableKill event) -> fights.onKill(event));
		}
		if (context.config().getBoolean("WorkOrders", true))
		{
			try
			{
				context.handlers().registerBoard(new WorkOrdersBoard());
				context.handlers().registerBoardTab("Work Orders", WorkOrdersBoard.COMMAND);
			}
			catch (IllegalStateException e)
			{
				// The population already runs: losing the tab must not fail the whole module.
				context.logging().warning("Work Orders board not added: " + e.getMessage());
			}
		}
		if (context.config().getBoolean("MarketBoard", true))
		{
			try
			{
				context.handlers().registerBoard(new MarketBoardTab());
				context.handlers().registerBoardTab("Market", MarketBoardTab.COMMAND);
			}
			catch (IllegalStateException e)
			{
				context.logging().warning("Market board not added: " + e.getMessage());
			}
		}
		context.logging().info("Living Population module enabled: " + LivingPopulationManager.getInstance().statusText());
	}

	/** @return the chances in a comma list ("0.15,0.075,..."), each between 0 and 1; a bad entry counts as 0 */
	/**
	 * @param configured the FreeTeleportLevel setting: a level, 0 for none, or below 0 to follow the server's MaxFreeTeleportLevel
	 * @return the highest level the gatekeepers teleport for free
	 */
	private static int freeTeleportLevel(int configured)
	{
		return (configured < 0) ? PlayerConfig.MAX_FREE_TELEPORT_LEVEL : configured;
	}

	/** @return the raid checks from module.ini (FPC-573), or null when RaidChecks is off (the win chance from how long the tank lasts, as before) */
	private static RaidPlanner.Checks raidChecks(ModuleContext context)
	{
		if (!context.config().getBoolean("RaidChecks", true))
		{
			return null;
		}
		return new RaidPlanner.Checks(Math.max(60.0, context.config().getDouble("RaidCheckMaxFightMinutes", 12.0) * 60.0), Math.max(0.0, context.config().getDouble("RaidCheckDamageOverRegen", 1.5)), Math.max(0.0, context.config().getDouble("RaidCheckTankSeconds", 12.0)), Math.max(0.0, context.config().getDouble("RaidCheckHealMargin", 1.25)), Math.max(0.0, Math.min(1.0, context.config().getDouble("RaidCheckWinChance", 0.95))));
	}

	private static java.util.Set<Integer> idsOf(String list)
	{
		final java.util.Set<Integer> ids = new java.util.HashSet<>();
		for (String part : list.split(","))
		{
			try
			{
				ids.add(Integer.parseInt(part.trim()));
			}
			catch (NumberFormatException e)
			{
				// skip a part that is not a number (an empty list gives one empty part)
			}
		}
		return ids;
	}

	private static double[] chancesOf(String list)
	{
		final String[] parts = list.split(",");
		final double[] chances = new double[parts.length];
		for (int i = 0; i < parts.length; i++)
		{
			try
			{
				chances[i] = Math.max(0.0, Math.min(1.0, Double.parseDouble(parts[i].trim())));
			}
			catch (NumberFormatException e)
			{
				chances[i] = 0.0;
			}
		}
		return chances;
	}

	/**
	 * Work Orders, read-only: the server gear plan on the Community Board. A grade page lists every B, A or S piece with
	 * its best source; an item page lists all its sources, and a craft links to its recipe's own sources.
	 */
	private static class WorkOrdersBoard implements IParseBoardHandler
	{
		static final String COMMAND = "_bbsworkorders";
		private static final int ROWS = 15;
		private static final int PER_KIND = 6;
		private static final String[] GRADES =
		{
			"",
			"",
			"",
			"B",
			"A",
			"S"
		};

		@Override
		public boolean onCommand(String command, Player player)
		{
			final String[] args = command.substring(COMMAND.length()).trim().split("\\s+");
			final Map<Integer, GearSources.Entry> table = LivingPopulationManager.getInstance().gearSourcesOrBuild();
			if (table == null)
			{
				CommunityBoardHandler.separateAndSend("<html><body><br><center>Work Orders is being put together from the server data. Open it again in a few seconds.</center></body></html>", player);
				return true;
			}
			final StringBuilder html = new StringBuilder("<html><body><br><center><table width=610><tr><td><font color=\"LEVEL\">Work Orders</font> - how each B grade or better piece can be had on this server</td></tr><tr><td>");
			for (int grade = 3; grade <= 5; grade++)
			{
				html.append("<a action=\"bypass ").append(COMMAND).append(' ').append(grade).append(" 0\">").append(GRADES[grade]).append(" grade</a> &nbsp; ");
			}
			html.append("</td></tr></table><br>");
			if ((args.length == 2) && args[0].equals("item"))
			{
				itemPage(html, table, number(args[1], 0));
			}
			else
			{
				gradePage(html, table, Math.max(3, Math.min(5, number(args[0], 3))), (args.length > 1) ? number(args[1], 0) : 0);
			}
			CommunityBoardHandler.separateAndSend(html.append("</center></body></html>").toString(), player);
			return true;
		}

		private static void gradePage(StringBuilder html, Map<Integer, GearSources.Entry> table, int grade, int page)
		{
			final List<GearSources.Entry> entries = new ArrayList<>();
			for (GearSources.Entry entry : table.values())
			{
				if (entry.grade() == grade)
				{
					entries.add(entry);
				}
			}
			entries.sort(Comparator.comparing(GearSources.Entry::name));
			final int pages = Math.max(1, (entries.size() + ROWS - 1) / ROWS);
			final int shown = Math.max(0, Math.min(pages - 1, page));
			html.append("<table width=610><tr><td width=250>").append(GRADES[grade]).append(" grade: ").append(entries.size()).append(" pieces</td><td width=360>Best of each kind</td></tr>");
			for (GearSources.Entry entry : entries.subList(shown * ROWS, Math.min(entries.size(), (shown + 1) * ROWS)))
			{
				html.append("<tr><td><a action=\"bypass ").append(COMMAND).append(" item ").append(entry.itemId()).append("\">").append(clean(entry.name())).append("</a></td><td>").append(summary(entry)).append("</td></tr>");
			}
			html.append("</table><br>");
			if (shown > 0)
			{
				html.append("<a action=\"bypass ").append(COMMAND).append(' ').append(grade).append(' ').append(shown - 1).append("\">Previous</a> &nbsp; ");
			}
			html.append("Page ").append(shown + 1).append(" of ").append(pages);
			if (shown < (pages - 1))
			{
				html.append(" &nbsp; <a action=\"bypass ").append(COMMAND).append(' ').append(grade).append(' ').append(shown + 1).append("\">Next</a>");
			}
		}

		private static void itemPage(StringBuilder html, Map<Integer, GearSources.Entry> table, int itemId)
		{
			final GearSources.Entry entry = table.get(itemId);
			if (entry == null)
			{
				html.append("No known source for this item.");
				return;
			}
			html.append("<table width=610><tr><td><font color=\"LEVEL\">").append(clean(entry.name())).append("</font> (").append(entry.grade() > 0 ? GRADES[entry.grade()] + " grade" : "recipe").append(")</td></tr>");
			// A few of each kind, so a piece many monsters drop still shows its raid bosses.
			final Map<GearSources.Kind, Integer> shown = new EnumMap<>(GearSources.Kind.class);
			for (GearSources.Source source : entry.sources())
			{
				final int count = shown.merge(source.kind(), 1, Integer::sum);
				if (count > PER_KIND)
				{
					continue;
				}
				html.append("<tr><td>").append(describe(source));
				if (source.kind() == GearSources.Kind.CRAFT)
				{
					html.append(table.containsKey(source.recipeItemId()) ? " - <a action=\"bypass " + COMMAND + " item " + source.recipeItemId() + "\">where to find the recipe</a>" : " - no drop, spoil, raid, shop or exchange source for the recipe (it may be a quest reward)");
				}
				html.append("</td></tr>");
			}
			for (Map.Entry<GearSources.Kind, Integer> kind : shown.entrySet())
			{
				if (kind.getValue() > PER_KIND)
				{
					html.append("<tr><td>... and ").append(kind.getValue() - PER_KIND).append(" more ").append(kind.getKey().name().toLowerCase()).append(" sources</td></tr>");
				}
			}
			html.append("</table><br><a action=\"bypass ").append(COMMAND).append(' ').append(Math.max(3, entry.grade())).append(" 0\">Back</a>");
		}

		/** @return the best source of each kind, short: "Craft 60% | Drop 0.01% | Raid 3.7%" */
		private static String summary(GearSources.Entry entry)
		{
			final StringBuilder text = new StringBuilder();
			GearSources.Kind last = null;
			for (GearSources.Source source : entry.sources())
			{
				if (source.kind() == last)
				{
					continue; // ranked by kind, best first, so the first of each kind is its best
				}
				last = source.kind();
				text.append((text.length() > 0) ? " | " : "");
				text.append(brief(source));
			}
			return text.toString();
		}

		private static String describe(GearSources.Source source)
		{
			// Module scripts compile at Java 8 source level (ScriptExecutor), so no switch expressions here.
			switch (source.kind())
			{
				case SHOP:
					return "Shop: " + String.format("%,d", source.cost()) + " adena";
				case CRAFT:
					return "Craft: " + clean(source.where()) + ", " + percent(source.chance()) + " success, craft level " + source.level() + ", materials " + ((source.cost() < 0) ? "partly unpriced" : String.format("~%,d", source.cost()));
				case EXCHANGE:
					return "Exchange at " + clean(source.where());
				case DROP:
					return "Drop " + percent(source.chance()) + ": Lv" + source.level() + " " + clean(source.where());
				case SPOIL:
					return "Spoil " + percent(source.chance()) + ": Lv" + source.level() + " " + clean(source.where());
				default:
					return "Raid " + percent(source.chance()) + ": Lv" + source.level() + " " + clean(source.where());
			}
		}

		/** @return one source in a few words, for the grade page summary */
		private static String brief(GearSources.Source source)
		{
			switch (source.kind())
			{
				case SHOP:
					return "Shop " + String.format("%,d", source.cost());
				case CRAFT:
					return "Craft " + percent(source.chance());
				case EXCHANGE:
					return "Exchange";
				case DROP:
					return "Drop " + percent(source.chance());
				case SPOIL:
					return "Spoil " + percent(source.chance());
				default:
					return "Raid " + percent(source.chance());
			}
		}

		private static String percent(double chance)
		{
			final double p = chance * 100.0;
			return String.format((p >= 1) ? "%.1f%%" : ((p >= 0.01) ? "%.2f%%" : "%.4f%%"), p);
		}

		private static String clean(String text)
		{
			return (text == null) ? "" : text.replaceAll("[<>\"]", "");
		}

		private static int number(String text, int fallback)
		{
			try
			{
				return Integer.parseInt(text);
			}
			catch (NumberFormatException e)
			{
				return fallback;
			}
		}

		@Override
		public String[] getCommandList()
		{
			return new String[]
			{
				COMMAND
			};
		}
	}

	/** The Market tab (FPC-594): what the bot stalls sell and buy, and what Sateya crafts, with item icons. The page is built in the core. */
	private static class MarketBoardTab implements IParseBoardHandler
	{
		static final String COMMAND = "_bbsmarket";

		@Override
		public boolean onCommand(String command, Player player)
		{
			CommunityBoardHandler.separateAndSend(LivingPopulationManager.getInstance().marketBoard(player, command.substring(COMMAND.length())), player);
			return true;
		}

		@Override
		public String[] getCommandList()
		{
			return new String[]
			{
				COMMAND
			};
		}
	}

	/**
	 * FightLog: each fight of a live (hot) living bot against a monster, from the first hit either way to the kill: damage
	 * dealt and taken, hits, crits and skills used, written by the analysis export to LivingPopulation-fights.jsonl.
	 * Listens to every hit in the world while on, so it is a test setting (FightLog, off by default).
	 */
	private static class FightLog
	{
		private static final long STALE_MS = 300_000L; // a fight with no hit for this long was left (fled, died, lost)

		private static class Fight
		{
			private final long _start = System.currentTimeMillis();
			private long _last = _start;
			private long _dealt;
			private long _taken;
			private int _hits;
			private int _crits;
			private final Map<String, Integer> _skills = new java.util.TreeMap<>();
		}

		private final ConcurrentHashMap<Long, Fight> _fights = new ConcurrentHashMap<>();
		private volatile long _nextPrune;

		private static long key(Player bot, Creature monster)
		{
			return (((long) bot.getObjectId()) << 32) | (monster.getObjectId() & 0xFFFFFFFFL);
		}

		/** @return the live bot behind this creature (itself, or the owner of its summon), or null */
		private static Player livingBot(Creature creature)
		{
			if (creature == null)
			{
				return null;
			}
			final Player player = creature.isPlayer() ? creature.asPlayer() : (creature.isSummon() ? creature.asSummon().getOwner() : null);
			return ((player != null) && PhantomManager.getInstance().isLivingPopulation(player)) ? player : null;
		}

		void onDamage(OnCreatureDamageDealt event)
		{
			final Creature attacker = event.getAttacker();
			final Creature target = event.getTarget();
			if ((attacker == null) || (target == null))
			{
				return;
			}
			final Player hitter = target.isAttackable() ? livingBot(attacker) : null;
			final Player hit = (hitter == null) && attacker.isAttackable() ? livingBot(target) : null;
			if ((hitter == null) && (hit == null))
			{
				return;
			}
			final boolean botHits = hitter != null;
			final Player bot = botHits ? hitter : hit;
			final Creature monster = botHits ? target : attacker;
			final long now = System.currentTimeMillis();
			if ((_fights.size() > 500) && (now >= _nextPrune))
			{
				_nextPrune = now + 30_000L; // a scan at most every 30 s
				final long cut = now - STALE_MS;
				_fights.values().removeIf(fight -> fight._last < cut);
			}
			// A spawn reuses its monster's object id, so a fight left without a kill must not run into the next one.
			final Fight fight = _fights.compute(key(bot, monster), (k, old) -> ((old == null) || ((now - old._last) > STALE_MS)) ? new Fight() : old);
			synchronized (fight)
			{
				fight._last = System.currentTimeMillis();
				final long damage = Math.round(event.getDamage());
				if (!botHits)
				{
					fight._taken += damage;
					return;
				}
				fight._dealt += damage;
				fight._hits++;
				if (event.isCritical())
				{
					fight._crits++;
				}
				if (event.getSkill() != null)
				{
					final String name = event.getSkill().getName();
					final Integer count = fight._skills.get(name);
					fight._skills.put(name, (count == null) ? 1 : (count + 1));
				}
			}
		}

		void onKill(OnAttackableKill event)
		{
			final Npc monster = event.getTarget();
			if ((monster == null) || _fights.isEmpty())
			{
				return;
			}
			final int id = monster.getObjectId();
			for (Map.Entry<Long, Fight> entry : _fights.entrySet())
			{
				if ((int) (entry.getKey() & 0xFFFFFFFFL) != id)
				{
					continue;
				}
				final Fight fight = _fights.remove(entry.getKey());
				if (fight == null)
				{
					continue;
				}
				final org.l2jmobius.gameserver.model.WorldObject object = org.l2jmobius.gameserver.model.World.getInstance().findObject((int) (entry.getKey() >>> 32));
				if ((object == null) || !object.isPlayer())
				{
					continue;
				}
				try
				{
					synchronized (fight)
					{
						if (fight._dealt <= 0)
						{
							continue; // it only took hits from this monster: not its fight
						}
						LivingPopulationManager.getInstance().recordFight(object.asPlayer(), monster, (fight._last - fight._start) / 1000.0, fight._dealt, fight._taken, fight._hits, fight._crits, fight._skills);
					}
				}
				catch (RuntimeException e)
				{
					// one bot's line must not keep the others' fights from being written
				}
			}
		}
	}

	/** {@code .clanjoin <clan>}: a player asks a living clan to take them in; alone it lists the living clans with room. */
	private static class ClanJoinCommand implements IVoicedCommandHandler
	{
		private static final String[] COMMANDS =
		{
			"clanjoin"
		};

		@Override
		public boolean onCommand(String command, Player player, String params)
		{
			if (player == null)
			{
				return false;
			}
			LivingPopulationManager.getInstance().requestClanJoin(player, params);
			return true;
		}

		@Override
		public String[] getCommandList()
		{
			return COMMANDS;
		}
	}

	private static class LivingPopulationStatusCommand implements IVoicedCommandHandler
	{
		private static final String[] COMMANDS =
		{
			"livingpop"
		};

		@Override
		public boolean onCommand(String command, Player player, String params)
		{
			if (player == null)
			{
				return false;
			}

			if (!player.isGM())
			{
				player.sendMessage("This command is for game masters only.");
				return false;
			}

			// ".livingpop" alone opens the GM panel; ".livingpop status" gives the population overview in chat;
			// ".livingpop <name>" shows one bot and its recent decisions.
			final String name = (params == null) ? "" : params.trim();
			// ".livingpop speed" shows the sim speed; ".livingpop speed N" sets it until the next restart (SimSpeed in module.ini).
			if (name.toLowerCase().startsWith("speed ") || name.equalsIgnoreCase("speed"))
			{
				final String value = name.substring(5).trim();
				if (value.isEmpty())
				{
					player.sendMessage("Cold simulation speed: " + LivingClock.speed() + "x.");
					return true;
				}
				try
				{
					player.sendMessage(LivingPopulationManager.getInstance().setSimSpeed(Integer.parseInt(value)));
				}
				catch (NumberFormatException e)
				{
					player.sendMessage("Usage: .livingpop speed <1-" + LivingClock.MAX_SPEED + ">");
				}
				return true;
			}
			// Test tools: ".livingpop watch <name>" / "watch off", "goto <name>", "hot <name>", "cold <name>".
			final String lower = name.toLowerCase();
			final int space = name.indexOf(' ');
			final String arg = (space < 0) ? "" : name.substring(space + 1).trim();
			if (lower.equals("watch") || lower.equals("goto") || lower.equals("hot") || lower.equals("cold"))
			{
				player.sendMessage("Usage: .livingpop watch <name> | watch off | goto <name> | hot <name> | cold <name>");
				return true;
			}
			if (lower.startsWith("watch ") || lower.startsWith("goto ") || lower.startsWith("hot ") || lower.startsWith("cold "))
			{
				if (arg.isEmpty())
				{
					player.sendMessage("Usage: .livingpop watch <name> | watch off | goto <name> | hot <name> | cold <name>");
					return true;
				}
				final LivingPopulationManager manager = LivingPopulationManager.getInstance();
				if (lower.startsWith("watch "))
				{
					if (arg.equalsIgnoreCase("off"))
					{
						player.sendMessage(manager.unwatch(player));
					}
					else
					{
						for (String line : manager.watchBot(player, arg))
						{
							player.sendMessage(line);
						}
					}
				}
				else if (lower.startsWith("goto "))
				{
					player.sendMessage(manager.gotoBot(player, arg));
				}
				else
				{
					player.sendMessage(manager.setBotHot(player, arg, lower.startsWith("hot ")));
				}
				return true;
			}
			// Clan test tools: ".livingpop clan <clan>" shows a living clan with its treasury; ".livingpop officer <name>" and
			// ".livingpop member <name>" make a member of a living clan an officer (the warehouse right) or a plain member at once.
			if (lower.equals("clan") || lower.equals("officer") || lower.equals("member") || ((lower.startsWith("clan ") || lower.startsWith("officer ") || lower.startsWith("member ")) && arg.isEmpty()))
			{
				player.sendMessage("Usage: .livingpop clan <clan name> | officer <name> | member <name>");
				return true;
			}
			if (lower.startsWith("clan "))
			{
				for (String line : LivingPopulationManager.getInstance().clanLines(arg))
				{
					player.sendMessage(line);
				}
				return true;
			}
			if (lower.startsWith("officer ") || lower.startsWith("member "))
			{
				player.sendMessage(LivingPopulationManager.getInstance().setClanOfficer(arg, lower.startsWith("officer ")));
				return true;
			}
			// ".livingpop newrun" moves the analysis export's files aside so the next test starts clean.
			if (name.equalsIgnoreCase("newrun"))
			{
				player.sendMessage(LivingPopulationManager.getInstance().startAnalysisRun());
				return true;
			}
			if (name.isEmpty())
			{
				LivingPopulationPanel.getInstance().show(player, "sim");
				return true;
			}
			if (name.equalsIgnoreCase("status"))
			{
				player.sendMessage(LivingPopulationManager.getInstance().statusText());
				return true;
			}
			for (String line : LivingPopulationManager.getInstance().botDetailLines(name, 8))
			{
				player.sendMessage(line);
			}
			return true;
		}

		@Override
		public String[] getCommandList()
		{
			return COMMANDS;
		}
	}
}
