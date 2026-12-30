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

import org.l2jmobius.gameserver.livingpop.LivingPopulationRaidRuntime.Altar;
import org.l2jmobius.gameserver.livingpop.LivingPopulationRaidRuntime.SiegeBodies;
import org.l2jmobius.gameserver.livingpop.LivingPopulationRaidRuntime.RaidHost;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.IntToLongFunction;
import java.util.stream.Collectors;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.managers.PhantomPartyManager;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2jmobius.gameserver.config.FeatureConfig;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.data.xml.SkillTreeData;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDamageReceived;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDeath;
import org.l2jmobius.gameserver.model.events.holders.actor.npc.attackable.OnAttackableKill;
import org.l2jmobius.gameserver.model.events.listeners.AbstractEventListener;
import org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.managers.FakePlayerBehaviorManager;
import org.l2jmobius.gameserver.managers.FakePlayerChatManager;
import org.l2jmobius.gameserver.managers.FakePlayerChatParsing;
import org.l2jmobius.gameserver.managers.FakePlayerStoreFactory;
import org.l2jmobius.gameserver.managers.CursedWeaponsManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.modules.Json;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.groups.PartyDistributionType;
import org.l2jmobius.gameserver.network.serverpackets.AskJoinParty;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerStoreItem;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.player.CursedWeapon;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.holders.npc.DropGroupHolder;
import org.l2jmobius.gameserver.model.actor.holders.npc.DropHolder;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.drops.DropRules;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.gameserver.model.sevensigns.SevenSigns;
import org.l2jmobius.gameserver.model.sevensigns.SevenSignsFestival;
import org.l2jmobius.gameserver.model.item.type.CrystalType;
import org.l2jmobius.gameserver.model.item.type.EtcItemType;
import org.l2jmobius.gameserver.model.item.type.MaterialType;
import org.l2jmobius.gameserver.model.skill.holders.SkillLearn;

/** Startup assembly and loading; scheduling is attached only after assembly succeeds. */
final class LivingPopulationLifecycle
{
	interface Host
	{
		LivingClans clans();
		void setClans(LivingClans value);
		boolean closing();
		void setClosing(boolean value);
		LivingPopulationColdResolver coldResolver();
		ScheduledExecutorService executor();
		void setExecutor(ScheduledExecutorService value);
		long nextBirthAt();
		void setNextBirthAt(long value);
		Set<Long> removals();
		Thread resolverThread();
		void setResolverThread(Thread value);
		LivingPopulationSocial social();
		LivingTradeDesk tradeDesk();
		long speedWindowAt();
		void setSpeedWindowAt(long value);
		long speedWindowSim();
		void setSpeedWindowSim(long value);
		int speedWindowSpeed();
		void setSpeedWindowSpeed(int value);
		int targetLevel();
		void setTargetLevel(int value);
		LivingPopulationTestGear testGear();
		void safeTestGearTick();
		void simTickWork();
		void calendarsTick();
		void releaseCalendars();
		void closeForShutdown();
		void stop();
		void scheduleResolve(ScheduledExecutorService executor, long delayMs);
		void resolveLoop(ScheduledExecutorService executor);
		void safeResolveTick();
		void resolveTick();
		void safeMoveTick();
		void safeFloorGuardTick(DungeonFloorGuard floors);
		void safeHandoffTick();
		void rememberWhisper(Player player, String botName, String playerLine, String botLine);
		FakePlayerChatManager.LivingTalk livingTalk(Player player, String botName, boolean allowOpener);
		void safeRelationTick();
		void endPartyMemories(long now);
		void safeShoutTick();
		boolean shoutReply(String speakerName, String text, boolean human, int depth);
		void safeSnapshotTick();
		void writeSnapshot();
		void saveBusyHours();
		void saveRaidStats();
		void saveRaidTimers();
		void saveClock();
		void saveRequests();
		void saveGearOrders();
		void saveClanQuests();
		void saveSieges();
		void saveClans();
		void saveStrife();
		void saveShotDemand();
		void saveLedger();
		void onPartyAgreed(Player player, String botName, boolean comeToBot);
		String partyRefusal(ColdBot bot, Player player);
		boolean takeShoutYes(String speakerName, String text);
		PartySeekers partySeekers();
		ColdBot botNamed(String name);
		long SHUTDOWN_WAIT_MS();
		long SHUTDOWN_TERMINATE_MS();
		long SHUTDOWN_HANDOFF_MS();
		long TEST_GEAR_EVERY_MS();
		long RELATION_TICK_MS();
		long MOVE_TICK_MS();
		long FLOOR_GUARD_MS();
		long SPEED_LOG_MS();
		Object owner();

		double aggroRisk();
		double blessedDamage();
		CopyOnWriteArrayList<ColdBot> bots();
		double[] buffShares();
		ZoneCatalog catalog();
		void setCatalog(ZoneCatalog value);
		ZoneCombat combat();
		void setCombat(ZoneCombat value);
		String combatFile();
		ZoneCombat.Params combatParams();
		boolean combatRates();
		LivingPopulationConfig config();
		void setConfig(LivingPopulationConfig value);
		ColdBotDao dao();
		boolean expGap();
		SimExport export();
		void setExport(SimExport value);
		long exportMaxBytes();
		boolean exportOn();
		long exportSampleMs();
		double[] extraMonsters();
		FestivalDirector festival();
		GearCatalog gear();
		void setGear(GearCatalog value);
		boolean gearTradeCraftable();
		/** @return the pieces of gear other bots sell in a town, with gear from bots first on (FPC-540) */
		Set<Integer> stockFirstGear(String town);
		/** @return GearTradePricePercent (FPC-540) */
		int gearTradePercent();
		HotColdHandoff handoff();
		double[] hpDeaths();
		long lastStockSweep();
		void setLastStockSweep(long value);
		boolean mammonVisits();
		boolean partyOn();
		ZoneCombat.PartyParams partyParams();
		int populationTarget();
		void setPopulationTarget(int value);
		QuestBook questBook();
		void setQuestBook(QuestBook value);
		Set<Integer> questExclude();
		ColdQuest.Data quests();
		void setQuests(ColdQuest.Data value);
		boolean questsOn();
		RaidDirector.Config raidConfig();
		LivingPopulationRaidRuntime raidRuntime();
		RaidDirector raids();
		void setRaids(RaidDirector value);
		boolean raidsIdle();
		void setRaidsIdle(boolean value);
		Random random();
		double rangedWalk();
		boolean resetPending();
		boolean rotationTtk();
		int rotationWindow();
		boolean selfHeal();
		double[] shotModel();
		double soulshotDamage();
		double spiritshotDamage();
		AtomicBoolean started();
		boolean startingBuffs();
		boolean stockSaving();
		void setStockSaving(boolean value);
		StrifeContest strife();
		TownStock townStock();
		TownStockDao townStockDao();
		boolean townStockShops();
		boolean travel();
		void setTravel(boolean value);
		TravelConfig travelConfig();
		void setTravelConfig(TravelConfig value);
		boolean zoneEvasion();
		boolean zoneExp();
		boolean zoneRest();
		java.util.Set<Integer> questsOff(Path file);
		void onDecision(ColdBot bot, long at, String key, String text, String detail);
		SimExport.Position exportPosition(ColdBot bot);
		String exportEconomy(long now);
		void loadTestGear();
		String className(int classId);
		void newAnalysisRun();
		long storePrice(int itemId);
		boolean orderableBy(int itemId, long buyer);
		boolean craftedByOther(int itemId, long buyer);
		long shotFloor(int itemId);
		/** @return the market factor of an item (FPC-538), 1.0 while the market is off */
		double marketFactor(int itemId);

		/** @return the bot stalls' buy orders, for the BUY stall lines (FPC-593) */
		TownShops.OrderDesk stallDesk();
		void listenForQuestKills(ColdQuest.Data quests);
		void dropQuestKillListeners();
		void listenForCrystalKills();
		void seed(long now);
		void renamePlaceholders(List<ColdBot> bots);
		int dwarfLine(long botId);
		boolean holdsCursed(ColdBot bot);
		void migrateZones(List<ColdBot> bots);
		void walkBackFromFishing(ColdBot bot, long now);
		boolean isFish(int itemId);
		void endFishing(ColdBot bot, long now, ColdLife.Context life, long lurePrice);
		long price(int itemId);
		void payOwner(long id, long adena, EconomyLedger.Flow flow, String town);
		void stopRaidMeasurer();
		void payOwner(long id, long adena);
		void loadBusyHours();
		void loadRaidStats();
		void loadRaidTimers();
		void removeSummons();
		void loadShotDemand();
		void loadClock();
		void loadGearOrders();
		void loadRequests();
		void startClans();
		void loadStrife();
		ZoneCatalog.Point mammonAt(int npcId);
		int castleOf(ColdBot bot);
		void loadLedger();
		void resumeReset();
		void readRequests();
		void removeRequested();
		String QUEST_DIR();
		String QUESTS_INI();
		QuestBook.Rates SERVER_QUEST_RATES();
	}

	private final Host _host;
	private static final Logger LOGGER = Logger.getLogger(LivingPopulationManager.class.getName());

	LivingPopulationLifecycle(Host host) { _host = java.util.Objects.requireNonNull(host); }

	boolean assemble(LivingPopulationConfig config, TravelConfig travel)
	{
		if (config == null)
		{
			return false;
		}

		_host.setConfig(config);
		_host.setTravelConfig((travel == null) ? TravelConfig.defaults() : travel);
		ColdLife.setCursedBearer(_host::holdsCursed); // a bearer of Zariche or Akamanah lives in the field
		ClassPath.setDwarfLine(_host::dwarfLine); // FPC-469: dwarves split half and half between Scavenger and Artisan
		if (!config.enabled())
		{
			return false;
		}
		// The Catacombs and Necropolises read the server's Seven Signs each time a bot looks (the period changes by the clock or by an admin).
		ColdLife.setSevenSigns(() ->
		{
			final SevenSigns signs = SevenSigns.getInstance();
			return new SevenSignsRules.State(signs.getCurrentPeriod(), signs.getCurrentCycle(), signs.getCabalHighestScore(), signs.getSealOwner(SevenSigns.SEAL_AVARICE), signs.getSealOwner(SevenSigns.SEAL_GNOSIS), FeatureConfig.ALT_SEVENSIGNS_OPEN_CATACUMBS, FeatureConfig.ALT_SEVENSIGNS_OPEN_NECROPOLIS, FeatureConfig.ALT_GAME_CASTLE_DUSK, FeatureConfig.ALT_MAXIMUM_PLAYER_CONTRIB, FeatureConfig.ALT_GAME_CASTLE_DAWN, FeatureConfig.SSQ_JOIN_DAWN_ADENA_FEE, FeatureConfig.ALT_SEVENSIGNS_NO_SCHEDULE, org.l2jmobius.gameserver.model.sevensigns.SevenSignsAutoClose.manualCycle());
		});
		// The side a bot takes follows its clan's castle, read from the server's clans: its own clan's, else its alliance's.
		ColdLife.setCastleOf(_host::castleOf);
		ColdLife.setStrifeContest(_host.strife());
		// A bot's visit to its priest goes into the server's Seven Signs: its own record when the server has one (it has been hot), else the cabal's total.
		ColdLife.setSignsDesk(new ColdLife.SignsDesk()
		{
			@Override
			public void contributed(ColdBot bot, long blue, long green, long red)
			{
				final SevenSigns signs = SevenSigns.getInstance();
				final int id = (int) bot.getCharId();
				if ((id > 0) && (signs.getPlayerCabal(id) == bot.getSignsCabal()))
				{
					signs.addPlayerStoneContrib(id, (int) blue, (int) green, (int) red);
				}
				else
				{
					signs.addLivingStoneScore(bot.getSignsCabal(), SevenSigns.calcContributionScore((int) blue, (int) green, (int) red));
				}
			}

			@Override
			public void claimed(ColdBot bot)
			{
				final int id = (int) bot.getCharId();
				if ((id > 0) && (SevenSigns.getInstance().getPlayerCabal(id) == bot.getSignsCabal()))
				{
					SevenSigns.getInstance().getAncientAdenaReward(id, true);
				}
			}
		});

		// The Festival of Darkness bonus the server pays a winning party's member is collected at the priest (the server's own share of its pool).
		ColdLife.setFestivalDesk(new ColdLife.FestivalDesk()
		{
			@Override
			public long pending(ColdBot bot)
			{
				return SevenSignsFestival.getInstance().pendingBonus(bot.getName(), bot.getSignsCabal());
			}

			@Override
			public long collect(ColdBot bot)
			{
				return SevenSignsFestival.getInstance().distribAccumulatedBonus(bot.getName(), bot.getSignsCabal());
			}

			@Override
			public void saved(ColdBot bot)
			{
				if (!bot.isHotLock() && !_host.handoff().isHot(bot.getId()))
				{
					_host.dao().update(bot);
				}
			}
		});

		// Where Mammon's two NPCs stand now, read from the server's random spawns (they only exist in the seal validation and results periods).
		ColdLife.setMammonDesk(_host.mammonVisits() ? new ColdLife.MammonDesk()
		{
			@Override
			public ZoneCatalog.Point blacksmith()
			{
				return _host.mammonAt(MammonRules.BLACKSMITH);
			}

			@Override
			public ZoneCatalog.Point merchant()
			{
				return _host.mammonAt(MammonRules.MERCHANT);
			}

			@Override
			public boolean strict()
			{
				return FeatureConfig.ALT_STRICT_SEVENSIGNS;
			}
		} : null);

		if (!_host.started().compareAndSet(false, true))
		{
			return false;
		}

		// Establish the new handoff generation before reading or repairing rows. Old async cooldown/activation callbacks
		// may still be finishing after a same-JVM stop; from this point on they must not write their stale ColdBot copies
		// over rows this start is about to load.
		_host.handoff().beginRun();
		_host.stopRaidMeasurer(); // a measuring thread left by an earlier run (a reload without stop) must not play bodies this run builds

		// Phase 5: the travel catalog. Travel needs the economy (it is the shopping half of it) and a usable catalog; without
		// either the bots keep the Phase 4 behavior (restock in place, no movement).
		_host.setTravel(false);
		if (_host.travelConfig().enabled() && config.economyEnabled())
		{
			try
			{
				_host.setCatalog(ZoneCatalog.load(Path.of(_host.travelConfig().zonesFile())).withFreeTeleportLevel(_host.travelConfig().freeTeleportLevel())); // gatekeepers charge bots what they charge players (FPC-300); the module's FreeTeleportLevel, by default the server's MaxFreeTeleportLevel
				_host.setTravel(_host.catalog().isUsable());
				// A zone whose only monsters are quest monsters (Plague Zombie Grounds) is no hunting ground: bots may not attack them there (FPC-543).
				ColdLifeQuests.setMonsterLevels(id ->
				{
					final org.l2jmobius.gameserver.model.actor.templates.NpcTemplate npc = org.l2jmobius.gameserver.data.xml.NpcData.getInstance().getTemplate(id);
					return (npc == null) ? 0 : npc.getLevel();
				}); // a quest hunt whose monsters all stand above its reach is drawn (FPC-586)
				ColdLifeQuests.setSpawnedMonsters(id -> org.l2jmobius.gameserver.data.SpawnTable.getInstance().getAnySpawn(id) != null); // a hunt of script-spawned monsters is drawn (FPC-601)
				ZoneChooser.setQuestMonsters(id ->
				{
					final org.l2jmobius.gameserver.model.actor.templates.NpcTemplate npc = org.l2jmobius.gameserver.data.xml.NpcData.getInstance().getTemplate(id);
					return (npc != null) && npc.isQuestMonster();
				});
				if (!_host.travel())
				{
					LOGGER.warning("LivingPopulation: travel is on but " + _host.travelConfig().zonesFile() + " is missing or has no towns with a grocer; bots keep restocking in place.");
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not read " + _host.travelConfig().zonesFile() + ": " + e.getMessage() + "; bots keep restocking in place.", e);
			}
			// The street walks through the towns, next to the catalog (FPC-333). Without them live bots walk straight to the shops.
			final Path walksFile = Path.of(_host.travelConfig().zonesFile()).resolveSibling("town_walks.xml");
			if (!Files.isRegularFile(walksFile))
			{
				_host.handoff().setTownWalks(null); // an optional file: no street walks shipped yet
				LOGGER.info("LivingPopulation: no street walks (" + walksFile.getFileName() + "); live bots walk straight to the shops.");
			}
			else
			{
				try
				{
					final TownWalks walks = TownWalks.load(walksFile);
					_host.handoff().setTownWalks(walks);
					LOGGER.info("LivingPopulation: loaded street walks for " + walks.towns() + " towns.");
				}
				catch (Exception e)
				{
					_host.handoff().setTownWalks(null);
					LOGGER.log(Level.WARNING, "LivingPopulation: could not read " + walksFile + ": " + e.getMessage() + "; live bots walk straight to the shops.", e);
				}
			}
			// Hot hunting 2.0 walking ways between towns, landings and zones (FPC-734), next to the catalog. Without them bots plan every walk.
			final Path waysFile = Path.of(_host.travelConfig().zonesFile()).resolveSibling("town_ways.xml");
			try
			{
				final TownWays ways = TownWays.load(waysFile);
				_host.handoff().setTownWays(ways);
				LOGGER.info("LivingPopulation: loaded " + ways.size() + " walking ways (" + waysFile.getFileName() + ", used by HotHunting = V2).");
			}
			catch (Exception e)
			{
				_host.handoff().setTownWays(null);
				LOGGER.log(Level.WARNING, "LivingPopulation: could not read " + waysFile + ": " + e.getMessage() + "; live bots plan their walks as before.", e);
			}
		}

		_host.setGear((_host.travel() && _host.travelConfig().gearSlots()) ? new GearCatalog(_host.travelConfig().gearTrade(), config.gearTierLevelStep()) : null);
		if (_host.gear() != null)
		{
			final Path weaponsFile = Path.of(_host.travelConfig().zonesFile()).resolveSibling("class_weapons.tsv");
			if (!WeaponRules.load(weaponsFile))
			{
				LOGGER.severe("LivingPopulation: could not read " + weaponsFile + "; bots use a magic weapon only if they are a mage class, whatever their class trains.");
			}
			GearCatalog.loadTargets(weaponsFile.resolveSibling("gear_targets.tsv").toString());
			_host.gear().setTradeBlocked((id, buyer) -> !_host.gearTradeCraftable() && _host.craftedByOther(id, buyer));
			_host.gear().setOrderable(_host::orderableBy);
			_host.gear().setStockFirst(_host::stockFirstGear); // FPC-540: gear other bots sell is not offered "from another player" too
			_host.gear().setTradePricePercent(_host.gearTradePercent());
		}

		// Quests: the starter quests bots take (quests.xml) and where they are (quest_places.xml), next to the zones file.
		_host.setQuestBook(null);
		if (_host.travel() && _host.questsOn())
		{
			final Path questsFile = Path.of(_host.travelConfig().zonesFile()).resolveSibling("quests.xml");
			try
			{
				final QuestBook book = QuestBook.load(questsFile, questsFile.resolveSibling("quest_places.xml"));
				if (book == null)
				{
					LOGGER.info("LivingPopulation: no quests (" + questsFile.getFileName() + "); bots take no quests.");
				}
				else
				{
					_host.setQuestBook(book.without(_host.questExclude()).withRates(_host.SERVER_QUEST_RATES()));
					if (_host.gear() != null)
					{
						final Set<Integer> couponWeapons = new java.util.HashSet<>();
						_host.questBook().coupons().forEach(coupon -> couponWeapons.addAll(coupon.weapons()));
						_host.gear().allowCouponWeapons(couponWeapons);
					}
					LOGGER.info("LivingPopulation: loaded " + _host.questBook().quests().size() + " quests for living bots.");
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not read " + questsFile + ": " + e.getMessage() + "; bots take no quests.", e);
			}
		}

		// The class quest runner (item 17B): the quests it walks step by step, and the live kills that roll their drops (item 17C).
		_host.dropQuestKillListeners();
		_host.listenForCrystalKills(); // a live bot's last hits level its soul crystal
		_host.setQuests(null);
		try
		{
			_host.setQuests(ColdQuest.load(Path.of(_host.QUEST_DIR()), id -> NpcData.getInstance().getTemplate(id) != null));
			ColdQuest.setRewardRates(RatesConfig.RATE_QUEST_REWARD_XP, RatesConfig.RATE_QUEST_REWARD_SP);
			ColdQuest.setRewardItemRate((itemId, count) -> _host.SERVER_QUEST_RATES().rate((int) itemId, count));
			final int classQuests = _host.quests().planned().size();
			try
			{
				ColdQuest.loadPlans(_host.quests(), Path.of(_host.QUEST_DIR()).resolve("pet_quests.tsv"), id -> NpcData.getInstance().getTemplate(id) != null); // Q419 (one plan per race) and Q420
			}
			catch (IOException | RuntimeException e)
			{
				LOGGER.warning("LivingPopulation: the pet quest steps could not be read, bots take no pet quests: " + e.getMessage());
			}
			try
			{
				ColdQuest.loadPlans(_host.quests(), Path.of(_host.QUEST_DIR()).resolve("class_quests.tsv"), id -> NpcData.getInstance().getTemplate(id) != null); // the class quests folded by hand
			}
			catch (IOException | RuntimeException e)
			{
				LOGGER.warning("LivingPopulation: the hand-folded class quest steps could not be read, those quests run on the flat timer: " + e.getMessage());
			}
			try
			{
				ColdQuest.loadPlans(_host.quests(), Path.of(_host.QUEST_DIR()).resolve("saga_quests.tsv"), id -> NpcData.getInstance().getTemplate(id) != null); // the third-class Sagas
			}
			catch (IOException | RuntimeException e)
			{
				LOGGER.warning("LivingPopulation: the Saga steps could not be read, the Sagas run on the flat timer: " + e.getMessage());
			}
			try
			{
				// FPC-882: the side quests (SideQuestChance) and the noblesse path (Fate's Whisper, Mimir's Elixir, Q373's reagents, the Possessor quests)
				// live in side_quests.tsv. It was never read, so no bot ever took a side quest or a subclass.
				ColdQuest.loadPlans(_host.quests(), Path.of(_host.QUEST_DIR()).resolve("side_quests.tsv"), id -> NpcData.getInstance().getTemplate(id) != null);
				LOGGER.info("LivingPopulation: " + _host.quests().sides().size() + " side quests (the noblesse path among them) are walked step by step.");
			}
			catch (IOException | RuntimeException e)
			{
				LOGGER.warning("LivingPopulation: the side quest steps could not be read, bots take no side quests and no subclass: " + e.getMessage());
			}
			try
			{
				ColdLifeQuests.setScriptSpawns(QuestScriptSpawns.load(Path.of(_host.QUEST_DIR()).resolve("quest_script_spawns.tsv"))); // what the quest scripts spawn, which a live bot's hunt spawns too
			}
			catch (IOException | RuntimeException e)
			{
				ColdLifeQuests.setScriptSpawns(null);
				LOGGER.warning("LivingPopulation: the quest script spawns could not be read, those quest hunts stay cold: " + e.getMessage());
			}
			final java.util.Set<Integer> off = _host.questsOff(Path.of(_host.QUESTS_INI()));
			_host.quests().disable(off);
			if (!off.isEmpty())
			{
				LOGGER.info("LivingPopulation: quests set False in " + _host.QUESTS_INI() + " are not run by bots: " + new java.util.TreeSet<>(off));
			}
			LOGGER.info("LivingPopulation: " + classQuests + " generated class quest plans and " + (_host.quests().planned().size() - classQuests) + " written ones (pet quests, hand-folded class quests, the Sagas and the side quests) are walked step by step; the other class quests run on the flat quest timer.");
			ColdLife.setFishing((level, group) ->
			{
				final List<ColdFishing.Fish> fish = new ArrayList<>();
				for (org.l2jmobius.gameserver.model.fishing.Fish f : org.l2jmobius.gameserver.data.xml.FishData.getInstance().getFish(level, group, 1))
				{
					fish.add(new ColdFishing.Fish(f.getItemId(), f.getStartCombatTime(), f.getCombatDuration()));
				}
				return fish;
			}, _host.price(ColdFishing.LURE_ID)); // a quest's fishing stop (the Saga fish)
		}
		catch (IOException | RuntimeException e)
		{
			LOGGER.warning("LivingPopulation: the class quest steps could not be read, class quests run on the flat timer: " + e.getMessage());
		}
		// The quest runner's side quests own every quest it walks: the starter quest book keeps only the ones it does not (and Miss Queen's coupons).
		if ((_host.questBook() != null) && (_host.quests() != null) && !_host.quests().sides().isEmpty())
		{
			final int before = _host.questBook().quests().size();
			ColdLife.setNewbieRewards(_host.questBook(), _host.quests().sides().keySet()); // the runner's plans carry no beginner shots
			_host.setQuestBook(_host.questBook().without(_host.quests().sides().keySet()));
			LOGGER.info("LivingPopulation: " + (before - _host.questBook().quests().size()) + " starter quests are walked by the quest runner instead; " + _host.questBook().quests().size() + " stay in the starter quest book.");
		}
		_host.listenForQuestKills(_host.quests()); // after the book is trimmed to the quests the runner does not walk: only their monsters are listened on
		loadCombat(config, List.of());

		_host.loadClock(); // before anything reads the clock: a clock run faster earlier must not go backwards
		final Path exportFolder = Path.of(_host.config().snapshotFile()).toAbsolutePath().getParent();
		HotDecisionLog.setFolder(exportFolder); // hot hunting's decision log (Classic and V2), beside the other files
		_host.setExport((_host.exportOn() && (exportFolder != null)) ? new SimExport(exportFolder, _host.exportSampleMs(), _host.exportMaxBytes(), _host::className, level -> ExperienceData.getInstance().getExpForLevel(level), _host::exportPosition, _host::exportEconomy) : null);
		DecisionLog.setExporting(_host.export() != null);
		DecisionLog.setSink(new DecisionLog.Sink() // the analysis export and GMs watching a bot
		{
			@Override
			public void decision(ColdBot bot, long at, String key, String text)
			{
				_host.onDecision(bot, at, key, text, null);
			}

			@Override
			public void decision(ColdBot bot, long at, String key, String text, String detail)
			{
				_host.onDecision(bot, at, key, text, detail);
			}
		});
		if ((_host.export() != null) && _host.export().olderSamplesFile())
		{
			_host.newAnalysisRun(); // rows in a new column order must not go under an old header
		}
		if (_host.export() != null)
		{
			LOGGER.info("LivingPopulation: analysis export on: decisions and a state sample every " + (_host.exportSampleMs() / 60_000L) + " sim minute(s) go to " + exportFolder + ".");
		}
		BotLottery.install(new LotteryDesk(_host.handoff(), _host.dao())); // the gamblers among the bots buy and claim tickets at the server's lottery
		BotRace.install(new RaceDesk(_host.handoff(), _host.dao())); // and bet on the Monster Race at the track
		_host.handoff().setFishDone((bot, at) -> _host.endFishing(bot, at, null, Math.max(1L, _host.price(ColdFishing.LURE_ID)))); // a trip that ends while the bot is hot
		_host.dao().ensureColumns(); // add columns a newer module version needs to an older table (no manual migration), before the stock is read
		_host.townStock().clear(); // a restart of the module reloads the saved stock instead of adding it twice
		_host.townStock().setClock(LivingClock::now); // hunter listings age on the living clock (FPC-537)
		_host.setLastStockSweep(LivingClock.now()); // downtime does not clear stock
		if (_host.townStockShops())
		{
			_host.setStockSaving(_host.townStockDao().load(_host.townStock()));
			_host.dao().setTownStock(_host.stockSaving() ? _host.townStock() : null); // a bot's trader sale is saved with its row
			_host.handoff().setTownStock(_host.townStock());
			final TownShops shops = new TownShops(_host.townStock(), () -> (_host.catalog() == null) ? List.of() : _host.catalog().towns(), (id, adena) -> _host.payOwner(id, adena, EconomyLedger.Flow.STORE_SALES, null), _host::shotFloor, _host::storePrice, _host::isFish);
			shops.setMarket(_host::marketFactor); // FPC-538: the market moves the store's own pricing too
			shops.setOrders(_host.stallDesk()); // FPC-593: players sell into the bots' buy orders at their stalls
			FakePlayerStoreFactory.setSupply(shops);
		}
		else
		{
			_host.setStockSaving(false); // off: the saved stock is left untouched in its table for when it is turned back on
			_host.dao().setTownStock(null);
			_host.handoff().setTownStock(null);
			FakePlayerStoreFactory.setSupply(null);
		}
		_host.loadShotDemand();
		_host.loadBusyHours();
		_host.loadStrife();
		_host.loadLedger();
		_host.loadGearOrders();
		_host.loadRequests();
		_host.removeSummons(); // a reload must not leave a boss the old director summoned in the world
		_host.loadTestGear();
		_host.setRaids((_host.raidConfig() == null) ? null : new RaidDirector(_host.random(), _host.raidConfig()));
		_host.raidRuntime().raidBossesLoaded(false);
		_host.setRaidsIdle(false);
		if (_host.raids() == null)
		{
			ColdLife.raidsOff(); // no raid stop is taken, and one under way is dropped
		}
		else
		{
			ColdLife.raidBossesLoading(); // raid stops wait until ensureRaidBosses has read the bosses
		}
		_host.loadRaidTimers();
		_host.loadRaidStats();
		_host.dao().renameZones("modules/living-population/data/zone_renames.tsv"); // once per line: saved bots in zones a zones.xml rebuild renamed move to the new names
		_host.dao().restoreLivingAccounts(); // a living bot a friend invite moved to the regular account goes back to being a living bot (FPC-629)
		final long now = LivingClock.now();
		final List<ColdBot> loaded = _host.dao().loadAll();
		if (loaded == null)
		{
			// The table could not be read. Starting now would look like an empty population and seed a new one next to
			// the real one; stay stopped instead, until a restart can read it.
			LOGGER.severe("LivingPopulation: could not read the bot table; the simulation is NOT started. Check the database and restart.");
			_host.started().set(false);
			return false;
		}
		_host.migrateZones(loaded);
		final QuestBook questBook = _host.questBook();
		if (questBook != null)
		{
			// Size each saved quest's counts to the book, and drop the quests it no longer has.
			for (ColdBot bot : loaded)
			{
				bot.setQuests(QuestBook.State.decode(bot.getQuests().encode(), questBook));
			}
		}
		if (loaded.isEmpty())
		{
			_host.newAnalysisRun(); // a fresh population is a new run
		}
		for (ColdBot bot : loaded)
		{
			// Do not accrue progress for time the server was offline. Anchor the resolve clock to now so the first
			// tick advances by at most one interval, not by the whole downtime.
			bot.setLastResolvedAt(now);
			bot.setNextResolveAt(now + config.resolveIntervalMs());
			// No bot is materialized at boot. A row left hot_lock=true by an unclean shutdown (or a crash while hot)
			// would otherwise be skipped by the resolver forever, freezing that bot. Clear the lock and the hot phase on
			// load and persist the correction so cold resolution resumes.
			if (bot.isHotLock() || "hot".equals(bot.getPhase()))
			{
				bot.setHotLock(false);
				bot.setPhase("cold");
				_host.dao().update(bot);
			}
			if (_host.travel() && ColdLife.adoptStartingZone(bot, _host.catalog()))
			{
				_host.dao().update(bot);
			}
			if (bot.getDecisions().size() == 0)
			{
				// A bot created before decision logging existed: start its log so the monitor does not look empty.
				bot.getDecisions().add(now, null, "Decision log started at level " + bot.getLevel() + ", goal " + bot.getGoal());
			}
			_host.bots().add(bot);
		}

		// The first bots were numbered (Human000 ...): give them real names, characters included.
		_host.renamePlaceholders(loaded);
		// Members of a siege under way stay SIEGING: startClans resumes their siege (LivingSieges, LivingPopulation-sieges.txt) or sends them back to hunting.
		for (ColdBot bot : _host.bots())
		{
			if (ColdLife.FISHING.equals(bot.getActivity()))
			{
				_host.walkBackFromFishing(bot, now); // a fishing trip does not survive a restart: back to its town
			}
		}
		_host.festival().recover(_host.bots()); // nor does a festival party
		if (_host.raids() != null)
		{
			_host.raids().recover(_host.bots()); // a raid does not survive a restart: its party goes back to hunting
		}
		else
		{
			// Raids are off now but some bots were saved mid-raid: they go back to hunting too, or they would never move again.
			for (ColdBot bot : _host.bots())
			{
				if (ColdLife.RAIDING.equals(bot.getActivity()))
				{
					bot.setLeg(null);
					bot.setActivity(ColdLife.HUNTING);
				}
			}
		}

		// Removals asked for while the server was down, before any new bot is born. A reset the server stopped in the
		// middle of carries on first.
		_host.setPopulationTarget(Math.max(0, config.populationSize()));
		_host.resumeReset();
		_host.readRequests();
		_host.removeRequested();

		// Reconcile the population toward the configured target: seed any bots missing to reach it. This covers the first
		// run (nothing loaded) and a later increase of PopulationSize. Reducing the target does not delete existing bots
		// (they hold persistent progression); shrinking is an explicit admin action, not a silent side effect of config.
		// A population reset waits for its last bot to go and the market wipe before any new bot is born.
		if (!_host.resetPending())
		{
			_host.seed(now);
		}
		_host.startClans();

		LOGGER.info("LivingPopulation: started with " + _host.bots().size() + " cold bot(s).");

		return true;
	}

	/**
	 * Zone combat: kill and death rates from each bot's stats against its zone's monsters. Needs the zone data file.
	 * @param config the module configuration
	 * @param extraRows ZONE rows to read after the file's, as build_zone_combat.py --update-zones would add them (the hunting areas a content tool added)
	 */
	void loadCombat(LivingPopulationConfig config, List<String> extraRows)
	{
		_host.setCombat(ZoneCombat.off());
		if (_host.combatRates() || _host.expGap() || _host.zoneExp())
		{
			try (Reader reader = extraRows.isEmpty() ? Files.newBufferedReader(Path.of(_host.combatFile()), StandardCharsets.UTF_8) : new java.io.StringReader(Files.readString(Path.of(_host.combatFile()), StandardCharsets.UTF_8) + "\n" + String.join("\n", extraRows) + "\n"))
			{
				_host.setCombat(ZoneCombat.parse(reader, new ZoneCombat.Params(true, Math.max(0.01, config.killsPerMinute()), _host.combatParams().fightShare(), _host.combatParams().skillFloor(), _host.combatParams().maxKillsPerMinute(), _host.combatParams().minDeathFactor(), _host.combatParams().maxDeathFactor(), config.gearTierLevelStep())));
				_host.combat().setBuffShares(_host.buffShares());
				_host.combat().setShotDamage(_host.soulshotDamage(), _host.spiritshotDamage());
				_host.combat().setBlessedDamage(_host.blessedDamage());
				_host.combat().setRotationTtk(_host.rotationTtk());
				_host.combat().setRest(_host.zoneRest());
				_host.combat().setStartingBuffs(_host.startingBuffs());
				_host.combat().setSuiteBuffs(BotBuffSuite.isOn());
				_host.combat().setRangedWalk(_host.rangedWalk());
				_host.combat().setRotationWindow(_host.rotationWindow());
				_host.combat().setHpDeaths(_host.hpDeaths()[0] > 0.0, _host.hpDeaths()[1], _host.travelConfig().deathsPerHour());
				_host.combat().setShotModel(_host.shotModel()[0] > 0.0, _host.shotModel()[1], _host.shotModel()[2], _host.shotModel()[3]);
				_host.combat().setSelfHeal(_host.selfHeal());
				_host.combat().setParty(new ZoneCombat.PartyParams(_host.partyOn() && _host.partyParams().enabled(), _host.partyParams().healCoverage(), _host.partyParams().chainChance(), _host.partyParams().resetSeconds(), _host.partyParams().healMpPerHp(), _host.partyParams().baseDeathsPerHour()));
				_host.combat().setExtraMonsters(_host.extraMonsters());
				_host.combat().setEvasion(_host.zoneEvasion());
				_host.combat().setAggroRisk(_host.aggroRisk());
				if (!_host.combat().enabled())
				{
					LOGGER.warning("LivingPopulation: " + _host.combatFile() + " has no usable zone data; cold bots keep the flat kill and death rates.");
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not read " + _host.combatFile() + ": " + e.getMessage() + "; cold bots keep the flat kill and death rates and the experience level gap is not applied.", e);
			}
		}
	}

	void schedule(LivingPopulationConfig config)
	{
		_host.setExecutor(Executors.newSingleThreadScheduledExecutor(runnable ->
		{
			final Thread thread = new Thread(runnable, "LivingPopulation-Resolver");
			thread.setDaemon(true);
			_host.setResolverThread(thread);
			return thread;
		}));
		_host.dao().setWriteBehind(true); // above speed 1 a bot's row is written by the dao's flush (ColdBotDao.update)
		_host.setSpeedWindowAt(System.currentTimeMillis());
		_host.setSpeedWindowSim(LivingClock.now());
		_host.setSpeedWindowSpeed(LivingClock.speed());
		scheduleResolve(_host.executor(), config.resolveIntervalMs());
		if (LivingClock.speed() > 1)
		{
			LOGGER.info("LivingPopulation: the cold simulation runs at " + LivingClock.speed() + "x (SimSpeed). Bots do not go hot at this speed.");
		}
		_host.executor().scheduleWithFixedDelay(_host::safeSnapshotTick, config.snapshotIntervalMs(), config.snapshotIntervalMs(), TimeUnit.MILLISECONDS);
		_host.executor().scheduleWithFixedDelay(_host::safeTestGearTick, _host.TEST_GEAR_EVERY_MS(), _host.TEST_GEAR_EVERY_MS(), TimeUnit.MILLISECONDS);
		if (_host.social().shouts().enabled())
		{
			// Living bot shouts: at most one per pass, inside the world public chat budget the town fakes share.
			final long shoutMs = Math.max(5_000L, _host.social().shouts().intervalMs());
			_host.executor().scheduleWithFixedDelay(_host::safeShoutTick, shoutMs, shoutMs, TimeUnit.MILLISECONDS);
		}
		// Living bots in trade chat (FPC-634): they answer players' WTS/WTB ads before the town fakes, and post their own ads
		// while the brain answers (at most one a pass, inside the world public chat budget).
		FakePlayerChatManager.setLivingTradeAnswers(_host.tradeDesk());
		_host.executor().scheduleWithFixedDelay(_host.tradeDesk()::safeAdTick, 30_000L, 30_000L, TimeUnit.MILLISECONDS);
		// What each bot remembers about real players (FPC-407): whispers come from the chat manager, parties and fights
		// from a pass over the live bots.
		FakePlayerChatManager.setLivingWhisperLog(_host::rememberWhisper);
		FakePlayerChatManager.setLivingPartyYes(new FakePlayerChatManager.LivingPartyYes()
		{
			@Override
			public void agreed(Player player, String botName, boolean comeToBot)
			{
				_host.onPartyAgreed(player, botName, comeToBot);
			}

			@Override
			public String refusal(Player player, String botName)
			{
				final ColdBot bot = _host.botNamed(botName);
				return (bot == null) ? null : _host.partyRefusal(bot, player);
			}

			@Override
			public boolean clanMate(Player player, String botName)
			{
				final ColdBot bot = _host.botNamed(botName);
				return (bot != null) && LivingPopulationPlayerParties.clanMate(player, bot);
			}
		});
		FakePlayerChatManager.setLivingTalkSource(_host::livingTalk);
		FakePlayerChatManager.setLivingShoutReplies(new FakePlayerChatManager.LivingShoutReplies()
		{
			@Override
			public boolean answer(String speakerName, String text, boolean human, int depth)
			{
				return _host.shoutReply(speakerName, text, human, depth);
			}

			@Override
			public boolean takes(String text)
			{
				return _host.social().chatter().enabled() && LivingChatter.livingAsk(text);
			}

			@Override
			public boolean takesClanRecruit(Player speaker, String text)
			{
				return LivingClanDesk.chatAd(speaker, text);
			}

			@Override
			public boolean takesOfferYes(String speakerName, String text)
			{
				return (speakerName != null) && (text != null) && !text.isBlank() && _host.takeShoutYes(speakerName, text);
			}

			@Override
			public boolean seeksParty(Player speaker, String text)
			{
				return _host.partySeekers().seekFromShout(speaker, text);
			}

			@Override
			public void groupAskWhispers(Player speaker, String text)
			{
				final int asked = LivingChatter.groupAsk(text);
				if (asked >= 0)
				{
					_host.partySeekers().groupAskWhispers(speaker, asked);
				}
			}

			@Override
			public boolean recruits(Player speaker, List<PhantomManager.Recruit> recruits, int level)
			{
				return _host.partySeekers().recruitFromShout(speaker, recruits, level);
			}
		});
		final List<String> lineProblems = new ArrayList<>();
		LivingLines.set(LivingLines.load(new File(ServerConfig.DATAPACK_ROOT, "data/living"), lineProblems));
		for (String problem : lineProblems.subList(0, Math.min(20, lineProblems.size())))
		{
			LOGGER.warning("LivingPopulation: data/living " + problem);
		}
		LOGGER.info("LivingPopulation: living chat lines loaded (" + lineProblems.size() + " dropped).");
		_host.executor().scheduleWithFixedDelay(_host::safeRelationTick, _host.RELATION_TICK_MS(), _host.RELATION_TICK_MS(), TimeUnit.MILLISECONDS);

		// Phase 3: the hot/cold handoff runs on the same single thread as the resolver, so cold-row decisions never race
		// each other; only the actual character spawn/despawn is dispatched to the game thread from inside the handoff.
		if (config.handoffEnabled())
		{
			_host.handoff().configure(config.handoffParams(), config.gearTierLevelStep());
			_host.handoff().setLiveStepMs(config.handoffIntervalMs());
			_host.executor().scheduleWithFixedDelay(_host::safeHandoffTick, config.handoffIntervalMs(), config.handoffIntervalMs(), TimeUnit.MILLISECONDS);
			// Live bots walking keep going from one waypoint to the next between the scans (FPC-348).
			_host.executor().scheduleWithFixedDelay(_host::safeMoveTick, _host.MOVE_TICK_MS(), _host.MOVE_TICK_MS(), TimeUnit.MILLISECONDS);
			if (!_host.catalog().undergrounds().isEmpty())
			{
				// Monsters of a dungeon under the surface that ended up above it go back to their spawn (FPC-488).
				final DungeonFloorGuard floors = new DungeonFloorGuard(_host.catalog().undergrounds());
				_host.executor().scheduleWithFixedDelay(() -> _host.safeFloorGuardTick(floors), _host.FLOOR_GUARD_MS(), _host.FLOOR_GUARD_MS(), TimeUnit.MILLISECONDS);
			}
			LOGGER.info("LivingPopulation: hot/cold handoff enabled (activation " + (int) config.handoffActivationRadius() + "u, cool grace " + (config.handoffCooldownGraceMs() / 1000L) + "s, max hot " + config.effectiveMaxHotBots() + ").");
		}
	
	}

	void safeTestGearTick()
	{
		if (LivingClock.speed() > 1)
		{
			return; // above speed 1 the resolver tick runs it by sim time (simTickWork)
		}
		_host.testGear().safeTestGearTick();
	
	}

	void closeForShutdown()
	{
		_host.setClosing(true);
		_host.dao().setWriteBehind(false); // from here every update writes at once
		final ScheduledExecutorService executor = _host.executor();
		if (executor != null)
		{
			final ResolverShutdown.Outcome outcome = ResolverShutdown.close(executor, () ->
			{
				_host.releaseCalendars(); // on the resolver, after its tick: the calendars go back, the held rows are written, then the last snapshot
				_host.dao().flush();
				_host.writeSnapshot();
			}, _host.SHUTDOWN_WAIT_MS(), _host.SHUTDOWN_TERMINATE_MS());
			switch (outcome)
			{
				case CLEAN -> LOGGER.info("LivingPopulation: resolver stopped for shutdown, last snapshot saved.");
				case NO_SNAPSHOT -> LOGGER.warning("LivingPopulation: the resolver stopped for shutdown without its last snapshot (it was still busy after " + (_host.SHUTDOWN_WAIT_MS() / 1000L) + "s, or the snapshot failed).");
				case STILL_RUNNING -> LOGGER.severe("LivingPopulation: the resolver did not stop within " + ((_host.SHUTDOWN_WAIT_MS() + _host.SHUTDOWN_TERMINATE_MS()) / 1000L) + "s of the shutdown; anything it writes after the database closes is lost.");
			}
		}
		_host.dao().flush(); // rows held back above speed 1, before the database closes
		_host.stopRaidMeasurer();
		_host.endPartyMemories(System.currentTimeMillis()); // before the hot bots' rows are saved below
		_host.handoff().quiesceForShutdown(_host.SHUTDOWN_HANDOFF_MS());
	
	}

	void stop()
	{
		// Stop the resolver thread FIRST so it cannot race the handoff's shutdown row writes (a concurrent tick could
		// otherwise observe a freshly unlocked bot and re-simulate its hot span). Then cool every hot bot back to cold,
		// which stores each character row and clears the world so nothing is left orphaned.
		_host.dao().setWriteBehind(false); // from here every update writes at once
		if (_host.executor() != null)
		{
			_host.executor().shutdownNow();
			try
			{
				// Wait for a tick in progress to end, so the shutdown below is the only thread writing bots.
				if (!_host.executor().awaitTermination(10, TimeUnit.SECONDS))
				{
					LOGGER.warning("LivingPopulation: the resolver did not stop within 10s; stopping anyway.");
				}
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
			}
			_host.setExecutor(null);
		}
		// Order: the resolver is stopped (above), then every sim calendar is handed back, then the held rows are written.
		_host.releaseCalendars();
		_host.dao().flush(); // rows held back above speed 1, before anything below reads or deletes them
		_host.stopRaidMeasurer();
		_host.raidRuntime().clearResources();
		DecisionLog.setSink(null); // nothing writes the export once the resolver is stopped
		_host.setExport(null);
		DecisionLog.setExporting(false);
		PhantomManager.setLivingPrefer(null); // hot bots hunt as before once the population stops
		_host.dropQuestKillListeners();
		_host.handoff().shutdown();
		_host.handoff().setLife(null);
		_host.handoff().setTownStock(null);
		FakePlayerStoreFactory.setSupply(null);
		if (_host.stockSaving() && _host.townStock().dirty())
		{
			_host.townStockDao().save(_host.townStock());
		}
		_host.saveShotDemand();
		_host.saveBusyHours();
		_host.saveStrife();
		_host.saveLedger();
		_host.saveGearOrders();
		_host.saveRequests();
		_host.saveRaidTimers();
		_host.saveRaidStats();
		_host.removeSummons();
		if (_host.started().get())
		{
			_host.saveClock(); // a population that never started has no clock of its own to save
		}
		if (_host.clans() != null)
		{
			_host.clans().flush();
			_host.clans().stop();
		}
		_host.saveClans();
		_host.saveClanQuests();
		_host.saveSieges();
		_host.setClans(null);
		_host.handoff().setClans(null);
		org.l2jmobius.gameserver.model.events.Containers.Global().removeListenerIf(EventType.ON_PLAYER_PVP_KILL, listener -> listener.getOwner() == _host.owner());
		// Clear in-memory state so a later start() reloads cleanly instead of double-loading the population.
		_host.bots().clear();
		_host.removals().clear();
		_host.coldResolver().resetCursor();
		_host.setTargetLevel(0);
		_host.setNextBirthAt(0);
		_host.started().set(false);
	
	}

	void scheduleResolve(ScheduledExecutorService executor, long delayMs)
	{
		if ((executor == null) || executor.isShutdown())
		{
			return;
		}
		try
		{
			executor.schedule(() -> resolveLoop(executor), Math.max(1L, delayMs), TimeUnit.MILLISECONDS);
		}
		catch (RejectedExecutionException e)
		{
			// stopping
		}
	
	}

	/** Resolver thread only: the tick times of the current speed-log window (real ms), and when the clock file was last written. */
	private long _tickMsTotal;
	private long _tickMsWorst;
	private int _ticksInWindow;
	private long _clockSavedAt;
	private static final long CLOCK_SAVE_MS = 1000L;

	void resolveLoop(ScheduledExecutorService executor)
	{
		if (_host.closing())
		{
			return; // the server is shutting down: no tick, and no next one
		}
		final long started = System.currentTimeMillis();
		final long interval = _host.config().resolveIntervalMs();
		final int speed = LivingClock.speed();
		LivingClock.step(interval);
		_host.calendarsTick(); // the calendars follow the speed, whatever else is switched on, and before the tick reads them (a week or period the speed change moved)
		safeResolveTick();
		if (speed > 1)
		{
			_host.simTickWork(); // what the snapshot and test-gear ticks do by sim time runs here, once per sim interval
		}
		final SimExport export = _host.export();
		if (export != null)
		{
			export.tick(_host.bots(), LivingClock.now()); // logs its own failures, once
		}
		if (speed > 1)
		{
			_host.dao().tickEnded(); // rows held back are handed to the flusher every few real seconds
		}
		final long real = System.currentTimeMillis();
		if ((speed > 1) && ((real - _clockSavedAt) >= CLOCK_SAVE_MS))
		{
			_host.saveClock(); // the module has no shutdown hook, so a restart reads what a recent tick left (the snapshot tick saves it too)
			_clockSavedAt = real;
		}
		final long tickMs = real - started;
		_tickMsTotal += tickMs;
		_tickMsWorst = Math.max(_tickMsWorst, tickMs);
		_ticksInWindow++;
		if (speed != _host.speedWindowSpeed())
		{
			_host.setSpeedWindowAt(real); // a new speed starts a new window
			_host.setSpeedWindowSim(LivingClock.now());
			_host.setSpeedWindowSpeed(speed);
			_tickMsTotal = 0L;
			_tickMsWorst = 0L;
			_ticksInWindow = 0;
		}
		else if ((real - _host.speedWindowAt()) >= _host.SPEED_LOG_MS())
		{
			final long sim = LivingClock.now();
			if (speed > 1)
			{
				final long budget = Math.round(interval / (double) speed);
				final long average = _tickMsTotal / Math.max(1, _ticksInWindow);
				LOGGER.info(String.format(java.util.Locale.US, "LivingPopulation: sim clock ran at %.1fx over the last minute (SimSpeed %d); a tick took %d ms on average and %d ms at worst (real time; the speed is kept while the average stays under %d ms).", (sim - _host.speedWindowSim()) / (double) Math.max(1L, real - _host.speedWindowAt()), speed, average, _tickMsWorst, budget));
			}
			_host.setSpeedWindowAt(real);
			_host.setSpeedWindowSim(sim);
			_tickMsTotal = 0L;
			_tickMsWorst = 0L;
			_ticksInWindow = 0;
		}
		// The next tick is due interval / speed after THIS tick started, so a long tick eats into the gap and a tick longer than
		// the gap is followed at once; the speed stays exact until the tick itself is the limit.
		scheduleResolve(executor, (speed > 1) ? (Math.round(interval / (double) speed) - (real - started)) : interval);
	}

	void safeResolveTick()
	{
		try
		{
			_host.resolveTick();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: resolver tick failed: " + e.getMessage(), e);
		}
	
	}

	void safeMoveTick()
	{
		if (_host.closing())
		{
			return;
		}
		try
		{
			_host.handoff().moveTick();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: move tick failed: " + e.getMessage(), e);
		}
	
	}

	void safeHandoffTick()
	{
		if (_host.closing())
		{
			return;
		}
		if (LivingClock.speed() > 1)
		{
			return; // a faster clock is for the cold simulation only: no bot goes hot (or is moved by the hot tick) meanwhile
		}
		try
		{
			final List<ColdBot> bots = new ArrayList<>(_host.bots());
			bots.removeIf(bot -> _host.removals().contains(bot.getId()) && !_host.handoff().isHot(bot.getId())); // never bring one back
			_host.handoff().tick(bots, LivingClock.now());
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: handoff tick failed: " + e.getMessage(), e);
		}
		try
		{
			_host.handoff().refreshFightBooks(); // hot hunting 2.0: the hot bots' fights from the cold model, made here on the resolver thread
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: hot fight books failed: " + e.getMessage(), e);
		}
	
	}

	void safeRelationTick()
	{
		_host.social().safeRelationTick();
	
	}

	void safeShoutTick()
	{
		_host.social().safeShoutTick();
	
	}

	void safeSnapshotTick()
	{
		if (_host.closing())
		{
			return;
		}
		_host.writeSnapshot();
	
	}
}
