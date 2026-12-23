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

import org.l2jmobius.gameserver.livingpop.LivingPopulationManager.ColdSide;
import java.util.Comparator;
import java.util.HashSet;
import java.util.stream.Collectors;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.holders.player.CursedWeapon;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.holders.npc.DropGroupHolder;
import org.l2jmobius.gameserver.model.actor.holders.npc.DropHolder;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.drops.DropRules;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager.ColdSide;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager.PartyStart;
import java.util.Collections;
import java.util.HashMap;
import java.util.Objects;
import java.util.TreeMap;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.managers.CursedWeaponsManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import java.util.logging.Logger;
import java.util.logging.Level;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Set;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.IntToLongFunction;
import org.l2jmobius.gameserver.data.xml.ExperienceData;

/** Existing per-bot cold resolution; batch order and scheduling remain at the caller. */
final class LivingPopulationColdResolver
{
	interface Host
	{
		Map<String, Map<Long, Integer>> clansByZone();
		CrowdRules.Memory crowd();
		CrowdRules.Params crowdParams();
		HotColdHandoff handoff();
		boolean hotPartyPulls();
		Map<Long, Long> inviteRollAt();
		Map<String, Double> killMoney();
		/** @return the town stock and its prices (swept items are valued at what the economy pays for them), null before it loads */
		ColdLife.Storage storage();
		boolean partyHealers();
		Map<Long, List<ColdBot>> partyMembers();
		boolean partyOn();
		ZoneCombat.PartyParams partyParams();
		boolean respawnLimit();
		double respawnShare();
		Map<Long, String> shareNoted();
		Map<String, Double> spRatios();
		int targetLevel();
		int topLevel();
		Map<String, Map<Integer, Double>> zoneGear();
		Map<String, Map<Integer, Double>> zoneItems();
		Map<String, DropYield.Yield> zoneYields();
		double ammoRate(ColdBot bot, double rate, long huntedMs, double attacksPerKill);
		boolean avoidsOwnZone(ColdBot bot, long now);
		ColdBot botById(long id);
		int characterOf(ColdBot bot);
		String gearNames(Map<LivingGear.Slot, Integer> gear);
		String ground(String zone);
		void offerPartyToNearbyPlayer(ColdBot bot);
		void answerPartySeekers();
		double potionCeilingOf(ColdBot bot);
		double potionFractionOf(ZoneCombat combat, ColdBot bot, int level, long huntedMs);
		List<SkillPlanner.Entry> skillTree(int classId);
		boolean usesBlessed(ColdBot bot);
		void setClansByZone(Map<String, Map<Long, Integer>> value);
		void setPartyMembers(Map<Long, List<ColdBot>> value);

		int coldModel();
		ZoneCombat combat();
		ColdQuest.Data quests();
		ShotDemand shotDemand();
		Map<String, Integer> tickOccupancy();
		ColdMatchup coldHerbTable(ColdBot bot, ColdMatchup base, List<org.l2jmobius.gameserver.model.skill.Skill> herbs);
		List<ColdParty.Member> coldPartyGoing(List<ColdBot> members, PartyStart starts, ColdSide[] sides, Player[] bodies);
		ColdMatchup coldTable(ColdBot bot);
		ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents);
		ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> given);
		ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> partyGiven, Map<String, Player> bodies);
		void cursedDrop(ColdBot taker, double kills, int x, int y, int z, String by, List<DecisionLog.Event> events);
		void towTrain(ColdBot fallen, ZoneCatalog.Zone zone, long now, List<DecisionLog.Event> events);
		java.util.Set<Integer> questPrefer(ColdBot bot);
		Map<Integer, Double> reagentProbe(ColdBot bot, ZoneCatalog.Zone zone, double kills, long huntedMs, java.util.Set<Integer> have);
		int shotOf(ColdBot bot, int tierStep);
		void tendColdPet(ColdBot bot, int[] pet, double ownerShare, double expScale, ColdLoop.Result result, List<DecisionLog.Event> events);
		void clearBeastRoll(long id);

		List<ColdBot> bots();
		boolean closing();
		void topLevel(int value);
		java.util.logging.Logger logger();

		ZoneCatalog catalog();
		LivingClans clans();
		LivingPopulationConfig config();
		ColdBotDao dao();
		boolean expGap();
		GearCatalog gear();
		Random random();
		BotParties.Params realParties();
		TownStock townStock();
		boolean townStockShops();
		TravelConfig travelConfig();
		boolean zoneExp();
		void assignWanted(ColdBot bot, int level, long now, List<DecisionLog.Event> events);
		double capToZone(ZoneCombat combat, ColdBot bot, double rate, Map<String, Integer> occupancy);
		List<ColdBot> coldParty(ColdBot bot);
		void convertGear(ColdBot bot, List<DecisionLog.Event> events);
		void cursedSpan(ColdBot bot, double kills, long huntedMs, boolean died, ColdLife.Context life, long now, List<DecisionLog.Event> events);
		void soulCrystalSpan(ColdBot bot, double kills, List<DecisionLog.Event> events);
		void soulCrystalKills(ColdBot bot, Map<Integer, Integer> kills, double share, List<DecisionLog.Event> events);
		boolean fourHunts();
		ZoneCombat.PartyOutcome partyChoice(ZoneCombat combat, ColdBot bot, int level, double perKill, double soloKills, long now, IntToLongFunction expToNextLevel);
		double ratePerMinute(ZoneCombat combat, ColdBot bot, int level, double flat, long huntedMs, ColdEconomy.Params economyParams, Map<String, Integer> occupancy);
		void recordShotDemand(ColdBot bot, ZoneCombat combat, ColdEconomy.State before, ColdEconomy.State after, ColdEconomy.Params params, long huntedMs, long now);
		void resolveFour(ColdBot bot, long now, long elapsed, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel);
		void resolveFourParty(ColdBot bot, List<ColdBot> members, long now, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel);
		double shotsPerKillOf(ZoneCombat combat, ColdBot bot, int level, ColdEconomy.Params economyParams);
		double spRatio(String zoneName);
		Map<Integer, Double> zoneGear(String zoneName, int level, boolean spoiler);
		Map<Integer, Double> zoneItems(String zoneName, int level, boolean spoiler);
		DropYield.Yield zoneYield(String zoneName, int level, boolean spoiler);
	}
	private final Host _host;
	private final Map<String, DropYield.Yield> _chestYields = new ConcurrentHashMap<>(); // chest npc|level -> adena and loot value of opening it
	private final Map<String, Map<Integer, Double>> _chestItems = new ConcurrentHashMap<>(); // chest npc|level -> sellable items per opening
	LivingPopulationColdResolver(Host host) { _host = host; }

	void resolveBot(ColdBot bot, long now, ExperienceData experience, double rate, int maxLevel, IntToLongFunction expToNextLevel, int targetLevel, PopulationDirector.Params directorParams, ZoneCombat combat, ZoneCombat gapData, double flatKillsPerMinute, double expPerKillUnitPerRate, boolean economy, ColdEconomy.Params economyParams, boolean travel, Map<String, Integer> occupancy, ColdLife.Context life, int topLevel)
	{
		final long elapsed = Math.max(0L, now - bot.getLastResolvedAt());
		// With travel on, experience, adena and soulshot use accrue only while hunting (not while traveling or in town).
		final long huntedMs = (!travel || ColdLife.isHunting(bot.getActivity())) ? elapsed : 0L;
		// What it can afford to spend on potions an hour: a share of what it last earned, over the price of one.
		if (travel && (huntedMs > 0))
		{
			final long unit = ColdLife.pricesFor(bot, life).potion();
			bot.setPotionPrice(unit);
			bot.setPotionCap(ColdLife.potionCapFor(bot, unit));
		}
		// Cold sim 4.0 (ColdModel = 4): a solo hunting bot spends its span fight by fight on real monsters, and a party of cold
		// bots hunting the same zone spends it together (section 10); a party with a member hot, away or elsewhere stays on 2.0.
		bot.setColdModel(2);
		final boolean fourHunts = _host.fourHunts();
		final List<ColdBot> fourParty = fourHunts && travel && (huntedMs > 0) ? _host.coldParty(bot) : null;
		if (fourParty != null)
		{
			_host.resolveFourParty(bot, fourParty, now, huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel);
			return;
		}
		if (fourHunts && travel && (huntedMs > 0) && ColdLife.isHunting(bot.getActivity()) && (bot.getParty() == 0L) && (_host.catalog().zone(bot.getZone()) != null))
		{
			_host.resolveFour(bot, now, elapsed, huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel);
			return;
		}
		if (ColdLife.isHunting(bot.getActivity()))
		{
			bot.addShadowMs(huntedMs); // its shadow weapon is worn only while it hunts, not on the road or in town (FPC-562)
		}

		// Cold sim 4.0 keeps the supply rates as a running average of its hunting spans: a resolve that is not hunting (travelling, in town) runs the 2.0 model below only for
		// the economy, and must not overwrite them with 2.0 numbers (or 0), or the shop in town sees other targets than the plan in the field did.
		final boolean keepRates = ColdBot.smoothRates() && fourHunts && (huntedMs == 0L);
		final double keptKill = bot.getKillRate();
		final double keptShots = bot.getShotsPerKill();
		final double keptPotionRate = bot.getPotionRate();
		final double keptPotionUse = bot.getPotionUse();
		final double keptIncome = bot.getIncomeRate();
		// This bot's own kill rate: its stats against the average monster of the zone it hunts (the flat rate when the model is off).
		final java.util.function.IntToDoubleFunction perKillAt = level ->
		{
			// Like the server, a kill pays less as the bot outlevels the zone's monsters (set by setExpGap); in a real party realParty
			// moves this to the party's top level.
			final double share = ZoneCombat.expShare(level, gapData.mobLevel(bot.getZone()));
			// Experience per kill: the zone's real average (option), else a representative level x ColdExpPerMobLevel.
			final double zoneExp = _host.zoneExp() ? gapData.expPerKill(bot.getZone()) : -1.0;
			return share * ((zoneExp > 0.0) ? (zoneExp * rate) : (level * expPerKillUnitPerRate));
		};
		final int topLevelNow = topLevel;
		final IntToLongFunction expPerMinuteForLevel = level ->
		{
			final double perKill = perKillAt.applyAsDouble(level);
			if (perKill <= 0.0)
			{
				return 0L;
			}
			final double soloRate = _host.ratePerMinute(combat, bot, level, flatKillsPerMinute, huntedMs, economyParams, occupancy);
			final ZoneCombat.PartyOutcome party = _host.partyChoice(combat, bot, level, perKill, soloRate, now, expToNextLevel);
			final double kills = (party == null) ? soloRate : ColdKillOverride.or(_host.capToZone(combat, bot, party.killsPerMinute(), occupancy));
			final double base = Math.max(0.0, perKill * kills * ((party == null) ? 1.0 : party.expShare()));
			return (long) Math.max(0.0, base * PopulationDirector.pressure(level, targetLevel, directorParams) * ColdSeedPlan.expBonus(bot.getName(), level, topLevelNow));
		};
		final ColdProgression.Progress progress = ColdProgression.resolve(bot.getLevel(), bot.getExpIntoLevel(), huntedMs, maxLevel, expToNextLevel, expPerMinuteForLevel);
		// The rate at the level it ends the span on drives the span's kills, adena, soulshots and drops (a span is short).
		final double botKillsPerMinute = _host.ratePerMinute(combat, bot, progress.level(), flatKillsPerMinute, huntedMs, economyParams, occupancy);
		bot.setKillRate(combat.enabled() ? botKillsPerMinute : 0.0); // the shot stock target follows it
		bot.setSoloKillRate(botKillsPerMinute); // its partners' party kill rate counts it
		// Kills at the modeled kill rate (a monitor counter), and the experience this span added (it earns SP).
		final double huntKills = botKillsPerMinute * (huntedMs / 60_000.0);
		final ZoneCombat.PartyOutcome partyNow = _host.partyChoice(combat, bot, progress.level(), perKillAt.applyAsDouble(progress.level()), botKillsPerMinute, now, expToNextLevel);
		bot.setPartyDeaths((partyNow == null) ? 0.0 : partyNow.deathFactor(), (partyNow == null) ? -1.0 : partyNow.deathsPerHour());
		// A solo bot spoils when its class does; in a party it is the party's damage dealer that spoils (a spoiler that is only a simulated member does not).
		final boolean spoils = (partyNow != null) ? partyNow.spoils() : LivingSupplies.isSpoiler(bot.getClassId());
		// In a party the kills are the party's, and each drop is split four ways: the bot gets a quarter of the adena and a quarter of the chance at each item.
		// Shots and potions stay at the bot's own rate (it attacks the whole time).
		final double lootScale = (partyNow == null) ? 1.0 : (ColdKillOverride.or(_host.capToZone(combat, bot, partyNow.killsPerMinute(), occupancy)) * partyNow.lootShare() / Math.max(1e-9, botKillsPerMinute));
		final long huntExp = (experience.getExpForLevel(progress.level()) + progress.expIntoLevel()) - (experience.getExpForLevel(bot.getLevel()) + bot.getExpIntoLevel());
		long huntAdena = 0L;
		final List<DecisionLog.Event> events = new ArrayList<>();
		if ((partyNow != null) && (bot.getParty() == 0L) && _host.realParties().enabled() && ColdLife.isHunting(bot.getActivity()))
		{
			events.add(new DecisionLog.Event("imagined-party", "Wanted a party but no free bot within " + _host.realParties().levelRange() + " levels hunts " + bot.getZone() + ", so it hunts in an imagined party until one comes"));
		}
		if (travel && (_host.gear() != null))
		{
			ColdLife.dropUnwearable(bot, _host.gear(), events);
		}
		if (travel && (_host.gear() != null) && (bot.getGear() == null))
		{
			_host.convertGear(bot, events);
		}
		if (progress.level() > bot.getLevel())
		{
			final int gained = progress.level() - bot.getLevel();
			events.add(new DecisionLog.Event(null, "Reached level " + progress.level() + ((gained > 1) ? (" (up " + gained + " levels)") : "") + " while hunting"));
		}
		bot.setLevel(progress.level());
		bot.setExpIntoLevel(progress.expIntoLevel());
		// After the hunt's level and experience are on the row: a finished quest's experience is added to them, not overwritten by them.
		final ColdQuest.Task questFight = (life == null) ? null : ColdLife.questFight(bot, life);
		if ((questFight != null) && ColdLife.isHunting(bot.getActivity()) && (huntedMs > 0))
		{
			// shortcut: the 2.0 kill model kills the quest's monsters by their share of the ground, upgrade by ColdModel = 4 (real kills).
			// A party member counts its own kills too (FPC-577): a party falls back to 2.0 while a member is live, away or in another zone (coldParty),
			// and its quests stood still for hours.
			ColdLife.questKills(bot, ColdQuest.sample(questFight, huntKills, _host.random()), life, events);
		}
		if ((life != null) && (huntedMs > 0) && ColdLife.isHunting(bot.getActivity()))
		{
			ColdLife.questHunted(bot, huntedMs, now, life, events); // FPC-434
		}
		// SP comes with the experience, at the zone monsters' own SP to experience ratio (a hot bot earns it for real).
		if (travel && _host.travelConfig().skillTraining() && (huntExp > 0))
		{
			bot.setSp(Math.min(ColdEconomy.MAX_ADENA, bot.getSp() + Math.round(huntExp * _host.spRatio(bot.getZone()))));
		}

		// Advance the economy at the (possibly new) level over the same elapsed span.
		if (travel)
		{
			final ColdEconomy.State before = new ColdEconomy.State(bot.getAdena(), bot.getSoulshots(), bot.getPotions(), bot.getGearTier(), bot.isRewardClaimed(), bot.getGoal());
			// A kill pays from the zone monsters' real drop lists when the catalog has them: adena now, loot sold in town.
			final DropYield.Yield yield = _host.travelConfig().dropIncome() ? _host.zoneYield(bot.getZone(), progress.level(), spoils) : null;
			// A mystic fires spiritshots, at its own rate per kill. A bot's own kill rate (zone combat) replaces the flat one.
			final double shotsEach = _host.shotsPerKillOf(combat, bot, progress.level(), economyParams);
			bot.setShotsPerKill(shotsEach); // the shot stock target follows it
			final ColdEconomy.Params shotParams = economyParams.withSoulshotsPerKill(shotsEach);
			final ColdEconomy.Params botEconomy = shotParams.withKillsPerMinute(botKillsPerMinute);
			final ColdEconomy.State accrued = ColdEconomy.accrue(before, progress.level(), huntedMs, botEconomy, (yield == null) ? -1.0 : (yield.adena() * lootScale), events, LivingSupplies.isMystic(bot.getClassId()));
			_host.recordShotDemand(bot, combat, before, accrued, botEconomy, huntedMs, now);
			huntAdena = Math.max(0L, accrued.adena() - before.adena());
			EconomyLedger.get().money(EconomyLedger.Flow.ADENA_DROPS, progress.level(), null, huntAdena, now);
			final long reckoned = AdenaBoost.extra(huntAdena); // FPC-688
			final ColdEconomy.State after = (reckoned <= 0L) ? accrued : new ColdEconomy.State(Math.min(ColdEconomy.MAX_ADENA, accrued.adena() + reckoned), accrued.soulshots(), accrued.potions(), accrued.gearTier(), accrued.rewardClaimed(), accrued.goal());
			final long boost = Math.max(0L, after.adena() - accrued.adena()); // what the cap let in
			if (boost > 0L)
			{
				EconomyLedger.get().money(EconomyLedger.Flow.ADENA_BOOST, progress.level(), null, boost, now);
				huntAdena += boost;
			}
			final long worthBefore = bot.getItemsWorth();
			if ((yield != null) && (huntedMs > 0))
			{
				final double kills = botKillsPerMinute * lootScale * (huntedMs / 60_000.0);
				if (life.storage() != null)
				{
					// Real items in its bag, sold or kept on its next town visit (the adena drops are its purse already).
					ColdLife.pickUp(bot, BotItems.roll(_host.zoneItems(bot.getZone(), progress.level(), spoils), kills, _host.random()), life, events);
				}
				else if (_host.townStockShops() && (bot.getTown() != null))
				{
					// The items go to the town's stock; their owner is paid when they sell in a shop or the stock clears.
					final String town = bot.getTown();
					_host.townStock().deposit(town, bot.getId(), _host.zoneItems(bot.getZone(), progress.level(), spoils), kills, _host.random()).forEach((itemId, count) -> EconomyLedger.get().move(EconomyLedger.Move.HUNTED, town, itemId, count, 0L, now));
				}
				else
				{
					final long lootValue = Math.round(Math.max(0.0, kills * yield.loot()));
					bot.setLoot(Math.min(ColdEconomy.MAX_ADENA, bot.getLoot() + lootValue));
					huntAdena += lootValue;
				}
				_host.soulCrystalSpan(bot, kills, events); // its soul crystal absorbs the span's souls
			}
			// Gear kept per slot: the weapons and armor its kills dropped are rolled for real; it wears the better ones.
			if ((_host.gear() != null) && _host.travelConfig().dropIncome() && (huntedMs > 0))
			{
				final Map<Integer, Double> chances = _host.zoneGear(bot.getZone(), progress.level(), spoils);
				if (!chances.isEmpty())
				{
					final double kills = botKillsPerMinute * lootScale * (huntedMs / 60_000.0);
					final long found = ColdLife.findDrops(bot, LivingGear.roll(chances, kills, _host.random()), life, events);
					bot.setLoot(Math.min(ColdEconomy.MAX_ADENA, bot.getLoot() + found));
					huntAdena += found;
				}
			}
			// Its quests move along by the same kills (cold only: a hot bot is never resolved here, so its quests wait).
			if (huntedMs > 0)
			{
				ColdLife.huntQuests(bot, botKillsPerMinute * lootScale * (huntedMs / 60_000.0), life, events);
			}
			huntAdena += Math.max(0L, bot.getItemsWorth() - worthBefore); // what its new items will sell for
			if ((huntedMs > 0) && (yield != null))
			{
				// What this stretch earned an hour, kills and loot, whether the loot went to the bot or the town's stock.
				bot.setIncomeRate(botKillsPerMinute * 60.0 * lootScale * (yield.adena() + yield.loot()));
			}
			if ((huntedMs > 0) && (partyNow == null))
			{
				ColdLife.sowAndHarvest(bot, huntKills, life, events); // its seeds sown on those kills and the crops harvested (after the income figure: the crops are not counted in what a kill is worth)
			}
			// An archer fires an arrow an attack, about as many as the shots a kill takes.
			ColdLife.useArrows(bot, botKillsPerMinute * (huntedMs / 60_000.0), shotsEach);
			bot.setAdena(after.adena());
			bot.setSoulshots(after.soulshots());
			bot.setRewardClaimed(after.rewardClaimed());
			_host.assignWanted(bot, bot.getLevel(), now, events);
			if (keepRates)
			{
				// The town visit in ColdLife.advance shops by these rates (potion stock and shots follow the drink and shot rates):
				// put the hunting averages back first, or it stocks for a potion rate of 0 and buys nothing (FPC-545).
				bot.setKillRate(keptKill);
				bot.setShotsPerKill(keptShots);
				bot.setPotionRate(keptPotionRate);
				bot.setPotionUse(keptPotionUse);
				bot.setIncomeRate(keptIncome);
			}
			final int deathsBefore = bot.getDeaths();
			ColdLife.advance(bot, now, elapsed, life, events);
			if ((life != null) && (huntedMs > 0))
			{
				// on main the span's death is rolled in ColdLife.advance (3.0 read it from the fight sim): a death counted there is the death of this span
				_host.cursedSpan(bot, huntKills, huntedMs, bot.getDeaths() > deathsBefore, life, now, events);
			}
		}
		else if (economy)
		{
			final ColdEconomy.State before = new ColdEconomy.State(bot.getAdena(), bot.getSoulshots(), bot.getPotions(), bot.getGearTier(), bot.isRewardClaimed(), bot.getGoal());
			final ColdEconomy.State after = ColdEconomy.resolve(before, progress.level(), elapsed, ColdKillOverride.on() ? economyParams.withKillsPerMinute(ColdKillOverride.or(economyParams.killsPerMinute())) : economyParams, events, LivingSupplies.isMystic(bot.getClassId()));
			bot.setAdena(after.adena());
			bot.setSoulshots(after.soulshots());
			bot.setPotions(after.potions());
			bot.setGearTier(after.gearTier());
			bot.setRewardClaimed(after.rewardClaimed());
			bot.setGoal(after.goal());
		}
		bot.getDecisions().addTick(now, events);
		if (huntedMs > 0)
		{
			bot.addHunting(huntKills, huntAdena);
			final LivingClans titheTo = _host.clans();
			if (titheTo != null)
			{
				bot.setAdena(bot.getAdena() - titheTo.tithe(bot, huntAdena, bot.getAdena())); // its clan's share of what it earned
			}
		}

		bot.setLastResolvedAt(now);
		bot.setNextResolveAt(now + _host.config().resolveIntervalMs());
		if (keepRates)
		{
			bot.setKillRate(keptKill);
			bot.setShotsPerKill(keptShots);
			bot.setPotionRate(keptPotionRate);
			bot.setPotionUse(keptPotionUse);
			bot.setIncomeRate(keptIncome); // adena a kill is income over the kill rate: both stay the averages
		}
		bot.setUpdatedAt(now);
		_host.dao().update(bot);
	}
	private final Set<Long> _failedBots = ConcurrentHashMap.newKeySet(); // bots whose resolve failed, logged with the stack once each (FPC-459)
	private int _resolveCursor = 0; // round-robin start index for the resolver, so a large population is advanced fairly

	void resetCursor() { _resolveCursor = 0; }
	void resolveBatch(long now, ExperienceData experience, double rate, int maxLevel, IntToLongFunction expToNextLevel, int targetLevel, PopulationDirector.Params directorParams, ZoneCombat combat, ZoneCombat gapData, double flatKillsPerMinute, double expPerKillUnitPerRate, boolean economy, ColdEconomy.Params economyParams, boolean travel, Map<String, Integer> occupancy, ColdLife.Context life)
	{
	ColdWorld.tick(_host.coldModel() == 4, _host.catalog(), _host.random()); // a change of speed (logged once), and the ledger's monsters whose time has come
	// Resolve up to resolveBatch due bots, starting from a rotating cursor so a population larger than the batch is
	// advanced fairly round-robin. (Starting from index 0 every tick would let the first resolveBatch bots, which
	// become due again by the next tick, monopolize the budget and starve every bot beyond them forever.)
	final int size = _host.bots().size();
	int topLevel = 0;
	for (ColdBot present : _host.bots())
	{
		topLevel = Math.max(topLevel, present.getLevel());
	}
	_host.topLevel(topLevel);
	final int batch = Math.max(1, _host.config().resolveBatch());
	int resolved = 0;
	int examined = 0;
	int index = (size == 0) ? 0 : (_resolveCursor % size);
	while ((examined < size) && (resolved < batch))
	{
		if (_host.closing())
		{
			break; // the server is shutting down: the bots not reached yet resolve on the next run
		}
		final ColdBot bot = _host.bots().get(index);
		index = (index + 1) % size;
		examined++;
		if (bot.isHotLock() || (bot.getNextResolveAt() > now))
		{
			continue;
		}

		try
		{
			if (_host.dao().writesBehind())
			{
				// Above speed 1 (no hot bots): the row flusher reads a bot under its lock, so it never sees a half-resolved bot. At 1x nothing is
				// held here, as on main: rows are written at once and hot and pool threads that need the bot never wait for a resolve.
				// A resolve that started at 1x and ends above it is not locked; its last update() marks the bot again, so the next flush corrects any row read halfway.
				synchronized (bot)
				{
					resolveBot(bot, now, experience, rate, maxLevel, expToNextLevel, targetLevel, directorParams, combat, gapData, flatKillsPerMinute, expPerKillUnitPerRate, economy, economyParams, travel, occupancy, life, topLevel);
				}
			}
			else
			{
				resolveBot(bot, now, experience, rate, maxLevel, expToNextLevel, targetLevel, directorParams, combat, gapData, flatKillsPerMinute, expPerKillUnitPerRate, economy, economyParams, travel, occupancy, life, topLevel);
			}
			resolved++;
		}
		catch (RuntimeException e)
		{
			// One bot's failure skips that bot only: before, it failed the whole tick before the cursor moved, so the same bot failed first on every
			// tick and no cold bot moved for the rest of the run (FPC-459). It is tried again next interval; its row keeps the last good save.
			bot.setNextResolveAt(now + _host.config().resolveIntervalMs());
			resolved++; // its work counts toward the batch, so a run of failing bots cannot stretch the tick
			if (_failedBots.add(bot.getId()))
			{
				_host.logger().log(Level.WARNING, "LivingPopulation: skipped " + bot.getName() + " (id " + bot.getId() + ") this tick, its resolve failed: " + e, e);
			}
		}
	}
	_resolveCursor = index; // resume here next tick so the budget rotates across the whole population
	}

	private static final java.util.logging.Logger LOGGER = java.util.logging.Logger.getLogger(LivingPopulationManager.class.getName());
	private static final int DEATH_PENALTY_SKILL = LivingPopulationRaidRuntime.DEATH_PENALTY_SKILL;
	private static final int DEATH_PENALTY_MAX = LivingPopulationRaidRuntime.DEATH_PENALTY_MAX;
	static boolean holdsCursed(ColdBot bot)
	{
		return (bot.getCharId() > 0) && (CursedWeaponsManager.getInstance().checkOwnsWeaponId((int) bot.getCharId()) >= 0);
	}

	boolean fourHunts()
	{
		return _host.coldModel() == 4; // at any speed: above 1 the kills go in ColdWorld's sim-time monster ledger (the real monsters respawn on the real clock, which the sim outruns)
	}

	static long[] petState(ColdBot bot)
	{
		return LivingPopulationRaidRuntime.petState(bot);
	}

	/**
	 * What opening a treasure box gives a hunter of a level, from the box's real drop list (the one a key opening gives: Chest.doItemDrop).
	 * @param npcId the box
	 * @param level the hunter's level (drops fall off against chests far below it, as against any monster)
	 * @return its adena, and what the other drops sell for
	 */
	DropYield.Yield chestYield(int npcId, int level)
	{
		return _chestYields.computeIfAbsent(npcId + "|" + level, key ->
		{
			final NpcTemplate template = NpcData.getInstance().getTemplate(npcId);
			// shortcut: weapons and armor in a box's list are left out like a kill's (they are rolled as gear there), upgrade by rolling them with LivingGear.roll.
			return (template == null) ? DropYield.Yield.NONE : DropYield.perKill(deathDrops(template), List.of(), false, template.getLevel(), level, dropRates(), dropItems(_host.gear()));
		});
	}

	/** @return what opening a box is worth to a hunter of the level, in adena (its adena and what its other drops sell for) */
	double chestValue(int npcId, int level)
	{
		final DropYield.Yield yield = chestYield(npcId, level);
		return yield.adena() + yield.loot();
	}

	private Map<Integer, Double> chestItems(int npcId, int level)
	{
		return _chestItems.computeIfAbsent(npcId + "|" + level, key ->
		{
			final NpcTemplate template = NpcData.getInstance().getTemplate(npcId);
			return (template == null) ? Map.of() : DropYield.counts(deathDrops(template), List.of(), false, template.getLevel(), level, dropRates(), dropItems(_host.gear()));
		});
	}

	/** @return the level of Unlock a bot knows (0 for none) */
	private static int unlockOf(ColdBot bot)
	{
		final Map<Integer, Integer> known = SkillPlanner.decode(bot.getSkills());
		return (known == null) ? 0 : known.getOrDefault(ChestRules.UNLOCK_SKILL, 0);
	}

	/** @return what a chest key is worth to a bot that holds it: a key it would sell, the vendor's price; the Thief Key it buys, the shop's */
	static long chestKeyPrice(int itemId)
	{
		return (itemId == ChestRules.THIEF_KEY) ? price(itemId) : (price(itemId) / 2L);
	}

	/**
	 * The treasure boxes a cold bot comes across in a hunting span of a zone with boxes: each is opened with the key (or Unlock) that leaves the most
	 * adena when it pays, at the server's chance (ChestRules.openChance); a box that opens gives its droplist, one that fails is gone with the key
	 * (the server deletes it), and one no key pays for is left. Loot goes to the bag, adena to the purse.
	 */
	void huntChests(ColdBot bot, ZoneCatalog.Zone zone, long huntedMs, long now, ColdLife.Context life, List<DecisionLog.Event> events)
	{
		final List<ColdGround.Chests> chests = ChestRules.enabled() ? ColdGround.chestsOf(zone) : List.of();
		if (chests.isEmpty() || (huntedMs <= 0L) || (life.storage() == null))
		{
			return;
		}
		final int unlock = unlockOf(bot);
		final Map<Integer, Long> found = new TreeMap<>();
		long adena = 0L;
		int opened = 0;
		int failed = 0;
		int passed = 0;
		for (ColdGround.Chests kind : chests)
		{
			final NpcTemplate template = NpcData.getInstance().getTemplate(kind.npcId());
			final double expected = ChestRules.met(kind.count(), kind.respawnSec(), huntedMs / 3_600_000.0);
			long met = (long) expected + ((_host.random().nextDouble() < (expected - (long) expected)) ? 1 : 0);
			for (; (template != null) && (met > 0); met--)
			{
				final ChestRules.Way way = ChestRules.best(bot.getItems().carried(), template.getLevel(), unlock, chestValue(kind.npcId(), bot.getLevel()), LivingPopulationColdResolver::chestKeyPrice);
				if (way == null)
				{
					passed++;
					continue;
				}
				bot.getItems().remove(way.itemId(), way.count());
				if (_host.random().nextInt(100) >= way.chance())
				{
					failed++;
					continue;
				}
				opened++;
				adena += Math.round(chestYield(kind.npcId(), bot.getLevel()).adena());
				BotItems.roll(chestItems(kind.npcId(), bot.getLevel()), 1.0, _host.random()).forEach((itemId, count) -> found.merge(itemId, count, Long::sum));
			}
		}
		if ((opened + failed + passed) == 0)
		{
			return;
		}
		ColdLife.pickUp(bot, found, life, events);
		bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + adena));
		EconomyLedger.get().money(EconomyLedger.Flow.ADENA_DROPS, bot.getLevel(), null, adena, now);
		AdenaBoost.payRow(bot, adena, null); // FPC-688
		// shortcut: the chests' adena is not tithed to its clan and the chests are not shared with other hunters of the zone, upgrade by counting them in huntAdena and the zone's occupancy.
		events.add(new DecisionLog.Event(null, "Chests in " + zone.name() + ": opened " + opened + " (" + DecisionLog.num(adena) + " adena, " + found.size() + " kinds of items), " + failed + " broke with a wrong key, left " + passed + " that no key it held paid for"));
	}

	/**
	 * The Thief Keys a bot that knows Unlock wants to carry for the boxes of its zone: what an hour of the boxes it comes across costs, counting only
	 * the boxes whose loot pays for the keys.
	 * @param bot the bot (cold, or the row of a hot one)
	 * @return the Thief Keys to hold, 0 when it knows no Unlock or no box there pays
	 */
	long chestKeysWanted(ColdBot bot)
	{
		final ZoneCatalog.Zone zone = (bot.getZone() == null) ? null : _host.catalog().zone(bot.getZone());
		final int cost = ChestRules.unlockKeys(unlockOf(bot));
		if (!ChestRules.enabled() || (zone == null) || (cost == 0))
		{
			return 0L;
		}
		double perHour = 0.0;
		for (ColdGround.Chests kind : ColdGround.chestsOf(zone))
		{
			if (ChestRules.pays(100, chestValue(kind.npcId(), bot.getLevel()), cost * chestKeyPrice(ChestRules.THIEF_KEY)))
			{
				perHour += ChestRules.met(kind.count(), kind.respawnSec(), 1.0);
			}
		}
		// shortcut: a flat hour of boxes is bought, not what the bot's next trip will use, upgrade by sizing it to the hunting time until its next town visit.
		return (long) Math.ceil(perHour) * cost;
	}

	/** In town after its shopping, a cold bot that knows Unlock buys the Thief Keys its zone's boxes use in an hour, less what it carries. */
	void buyColdChestKeys(ColdBot bot, List<DecisionLog.Event> events)
	{
		final long unit = chestKeyPrice(ChestRules.THIEF_KEY);
		final long buy = (unit <= 0L) ? 0L : Math.min(Math.max(0L, chestKeysWanted(bot) - bot.getItems().carried().getOrDefault(ChestRules.THIEF_KEY, 0L)), bot.getAdena() / unit);
		if (buy > 0L)
		{
			bot.setAdena(bot.getAdena() - (buy * unit));
			bot.getItems().takeIn(ChestRules.THIEF_KEY, buy);
			EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, (bot.getTown() == null) ? "" : bot.getTown(), buy * unit);
			events.add(new DecisionLog.Event(null, "Bought " + buy + " Thief Keys for " + DecisionLog.num(buy * unit) + " adena, for the chests of " + bot.getZone()));
		}
	}

	private static long price(int itemId)
	{
		final ItemTemplate template = ItemData.getInstance().getTemplate(itemId);
		return (template == null) ? 0L : Math.max(0L, template.getReferencePrice());
	}

	static void buyColdPetFood(ColdBot bot, List<DecisionLog.Event> events)
	{
		final int collar = ColdLife.petItemOf(bot);
		final long[] state = (collar == 0) ? null : petState(bot);
		final long[] food = (state == null) ? null : org.l2jmobius.gameserver.managers.PhantomManager.petFood(collar, (int) state[0]);
		if (food == null)
		{
			return;
		}
		final long wanted = (long) Math.ceil((360.0 * food[2]) / food[1]); // 360 feed ticks an hour
		final long buy = Math.min(Math.max(0, wanted - bot.getItems().held().getOrDefault((int) food[0], 0L)), bot.getAdena() / food[4]);
		if (buy > 0)
		{
			bot.setAdena(bot.getAdena() - (buy * food[4]));
			bot.getItems().takeIn((int) food[0], buy);
			EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, (bot.getTown() == null) ? "" : bot.getTown(), buy * food[4]);
			events.add(new DecisionLog.Event(null, "Bought " + buy + " pet food for " + DecisionLog.num(buy * food[4]) + " adena"));
		}
	}

	static void buyColdStriderFood(ColdBot bot, List<DecisionLog.Event> events)
	{
		final long price = org.l2jmobius.gameserver.managers.PhantomManager.striderFoodPrice();
		final long buy = (!ColdLife.mountsOn() || (ColdLife.bugleOf(bot) == 0)) ? 0L : BotMounts.foodToBuy(bot.getItems().held().getOrDefault(BotMounts.FOOD, 0L), bot.getAdena(), price);
		if (buy > 0)
		{
			bot.setAdena(bot.getAdena() - (buy * price));
			bot.getItems().takeIn(BotMounts.FOOD, buy);
			EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, (bot.getTown() == null) ? "" : bot.getTown(), buy * price);
			events.add(new DecisionLog.Event(null, "Bought " + buy + " strider food for " + DecisionLog.num(buy * price) + " adena"));
		}
	}

	static void buyColdSpices(ColdBot bot, ColdLife.Context life, List<DecisionLog.Event> events)
	{
		if (life == null)
		{
			return;
		}
		final ItemTemplate template = ItemData.getInstance().getTemplate(BeastFeeding.GOLDEN_SPICE);
		final long price = (template == null) ? 0L : template.getReferencePrice();
		// shortcut: the 2.0 model has no per-bot buff hook, so a bot it settles buys none; upgrade with the beast's gain in ZoneCombat.
		final long buy = (bot.getColdModel() == 4) ? ColdLife.spicesToBuy(bot, life, price) : 0L;
		if (buy > 0)
		{
			bot.setAdena(bot.getAdena() - (buy * price));
			bot.getItems().takeIn(BeastFeeding.GOLDEN_SPICE, buy);
			EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, (bot.getTown() == null) ? "" : bot.getTown(), buy * price);
			events.add(new DecisionLog.Event(null, "Bought " + buy + " Golden Spice for " + DecisionLog.num(buy * price) + " adena to feed a Beast Farm beast"));
		}
	}

	static <T> T unshot(java.util.function.Supplier<T> build)
	{
		return LivingPopulationRaidRuntime.unshot(build);
	}

	void resolveFour(ColdBot bot, long now, long elapsed, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel)
	{
		final List<DecisionLog.Event> events = new ArrayList<>();
		bot.setColdModel(4);
		ColdLife.dropUnwearable(bot, _host.gear(), events);
		_host.clearBeastRoll(bot.getId()); // a new span: its beast's buffs are rolled again
		if ((_host.gear() != null) && (bot.getGear() == null))
		{
			_host.convertGear(bot, events);
		}
		final ZoneCatalog.Zone zone = _host.catalog().zone(bot.getZone());
		long budget = huntedMs - bot.getColdDebtMs();
		bot.setColdDebtMs(Math.max(0L, -budget));
		if (budget > 0)
		{
			budget = Math.round(budget * ColdLife.manorTimeShare(bot, ColdLife.unsownRate(bot), budget / 60_000.0)); // the seconds its sowing and harvesting take (1 without manor work)
		}
		ColdLoop.Result result = null;
		Player deathBody = null; // its body, read for the death penalty roll
		int summonCrystal = 0;
		double summonUpkeepPerHour = 0;
		int[] petOut = null; // the pet that hunted with it, and the share of the kills' experience the bot kept
		double petOwnerShare = 1;
		if (budget > 0)
		{
			synchronized (ColdBody.class)
			{
				final ColdMatchup table = _host.coldTable(bot);
				if (table != null)
				{
					final ColdSide side = coldSide(bot, table.body());
					deathBody = table.body();
					petOut = side.pet();
					petOwnerShare = side.petOwnerShare();
					summonCrystal = side.summonCrystal();
					summonUpkeepPerHour = side.summonUpkeepPerHour();
					// Pack or single at this spot (section 8): the verdict the hot bot follows too.
					final ColdJudge.Verdict verdict = ColdJudge.verdict(table, zone, bot.getLevel(), (_host.tickOccupancy() == null) ? 0 : Math.max(0, _host.tickOccupancy().getOrDefault(zone.name(), 1) - 1), (ColdRisk.expLossPercent(bot.getLevel()) / 100.0) * expToNextLevel.applyAsLong(bot.getLevel()));
					bot.setPackSize((verdict == null) ? 1 : verdict.pack());
					try
					{
						final ColdLoop.Unshot dry = new ColdLoop.Unshot(() -> unshot(() -> _host.coldTable(bot)), herbs -> unshot(() ->
						{
							final ColdMatchup plain = _host.coldTable(bot);
							return (plain == null) ? null : _host.coldHerbTable(bot, plain, herbs);
						}));
						ColdLoop.startTally();
						result = overrideKills(ColdLoop.hunt(table, coldStart(bot, table.body(), zone, side, bot.getPackSize()), budget, true, _host.random(), herbs -> _host.coldHerbTable(bot, table, herbs), dry));
						final String dryWhy = ColdLoop.takeDryWhy(result);
						if (dryWhy != null)
						{
							events.add(new DecisionLog.Event("dry-why", dryWhy)); // FPC-470: why a span found nothing to fight
						}
					}
					catch (Exception e)
					{
						LOGGER.log(java.util.logging.Level.WARNING, "LivingPopulation: cold 4.0 span failed for " + bot.getName() + ": " + e, e);
						result = null;
					}
					finally
					{
						noKillsWhy(ColdLoop.endTally(), result, zone, events);
					}
					if (result != null)
					{
						final long used = result.fightMs() + result.restMs() + result.walkMs() + result.searchMs();
						bot.setColdDebtMs(Math.max(0L, used - budget));
					}
				}
			}
		}
		applyFour(bot, result, now, elapsed, huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel, events, zone, deathBody, petOut, petOwnerShare, summonCrystal, summonUpkeepPerHour, null, false, 1);
	}

	/**
	 * ColdKillsPerMinuteOverride (test tool): the span's kills set to the override's rate over the time it spent, in the model's monster mix; experience, SP,
	 * drops (adena too) and shots scale with them. Deaths, potions, HP/MP, reagents and times stay as the model fought them. Off, or a span that killed nothing
	 * (no mix to stretch), returns it unchanged.
	 */
	ColdLoop.Result overrideKills(ColdLoop.Result r)
	{
		return overrideKills(r, _host.random());
	}

	/** {@link #overrideKills(ColdLoop.Result)} for any 4.0 span (also the clan quest hunts). */
	static ColdLoop.Result overrideKills(ColdLoop.Result r, java.util.Random rng)
	{
		if (!ColdKillOverride.on() || (r == null) || (r.killCount() <= 0))
		{
			return r;
		}
		final int total = ColdKillOverride.kills(r.fightMs() + r.restMs() + r.walkMs() + r.searchMs(), rng);
		final double f = total / (double) r.killCount();
		return new ColdLoop.Result(ColdKillOverride.spread(r.kills(), total), r.exp() * f, r.sp() * f, ColdKillOverride.scale(r.drops(), f, rng), r.died(), r.potions(), Math.round(r.shots() * f), r.hp(), r.mp(), r.x(), r.y(), r.z(), r.fightMs(), r.restMs(), r.walkMs(), r.searchMs(), r.dry(), r.crystalItem(), r.crystals(), r.potionsWanted(), r.items(), r.state(), r.revives());
	}

	static ColdSide coldSide(ColdBot bot, Player body)
	{
		return LivingPopulationRaidRuntime.coldSide(bot, body);
	}

	ColdLoop.Start coldStart(ColdBot bot, Player body, ZoneCatalog.Zone zone, ColdSide side, int pack)
	{
		final ZoneCatalog.Point here = new ZoneCatalog.Point(bot.getX(), bot.getY(), bot.getZ());
		ZoneCatalog.Point home = here;
		double best = Double.MAX_VALUE;
		for (ZoneCatalog.Point spot : zone.spots())
		{
			if (spot.distance(here) < best)
			{
				best = spot.distance(here);
				home = spot;
			}
		}
		final ZoneCatalog.Point questHome = ColdLife.questHome(bot, zone, _host.quests(), _host.catalog()); // a quest hunt starts beside its monsters (FPC-434)
		final java.util.Set<Integer> prefer = _host.questPrefer(bot);
		ZoneCatalog.Point start = here;
		if (questHome != null)
		{
			// FPC-583: when the zone's spots do not reach its quest monsters it walks out to them and hunts there, at their height (the span keeps
			// one floor, and the ground's table point has none for a territory). FPC-586: every quest hunt does so, to the living quest monster
			// nearest its quest spot, so bots on one quest spread over the monster's spawns instead of waiting on the few at one spot (15 Trial of
			// the Scholar bots camped the 4 Leto Lizardman Warriors at Plains of the Lizardmen Area 2's spot, while others lived across the plains).
			home = questSpawn(prefer, questHome);
			if (here.distance(home) > (ColdLoop.searchRange() + 1500))
			{
				start = new ZoneCatalog.Point(here.x(), here.y(), home.z());
			}
		}
		return coldStart(bot, body, start, home, ColdGround.of(zone).restOf(zone, home), side, pack, prefer);
	}

	/**
	 * FPC-583: where a quest hunt away from its zone's spots starts: the spawned quest monster nearest the ground's table point, or a fixed spawn of one.
	 * @param ids the quest monsters
	 * @param ground the ground's point
	 * @return that place, or the ground's point when none is known
	 */
	static ZoneCatalog.Point questSpawn(java.util.Set<Integer> ids, ZoneCatalog.Point ground)
	{
		ZoneCatalog.Point best = ground;
		double bestFar = Double.MAX_VALUE;
		ZoneCatalog.Point alive = null; // FPC-586: a living one first, so bots follow the respawns instead of camping a dead one's spawn
		double aliveFar = Double.MAX_VALUE;
		for (int id : ids)
		{
			for (org.l2jmobius.gameserver.model.spawns.Spawn spawn : org.l2jmobius.gameserver.data.SpawnTable.getInstance().getSpawns(id))
			{
				final org.l2jmobius.gameserver.model.actor.Npc npc = spawn.getLastSpawn();
				final ZoneCatalog.Point at = (npc != null) ? new ZoneCatalog.Point(npc.getX(), npc.getY(), npc.getZ()) : (((spawn.getSpawnTerritory() == null) && ((spawn.getX() != 0) || (spawn.getY() != 0))) ? new ZoneCatalog.Point(spawn.getX(), spawn.getY(), spawn.getZ()) : null);
				if (at == null)
				{
					continue;
				}
				if (at.distance(ground) < bestFar)
				{
					best = at;
					bestFar = at.distance(ground);
				}
				if ((npc != null) && !npc.isDead() && !ColdWorld.dead(npc) && (npc.getInstanceId() == 0) && (at.distance(ground) < aliveFar))
				{
					alive = at;
					aliveFar = at.distance(ground);
				}
			}
		}
		return (alive != null) ? alive : best;
	}

	static ColdLoop.Start coldStart(ColdBot bot, Player body, ZoneCatalog.Point here, ZoneCatalog.Point home, ZoneCatalog.Point rest, ColdSide side, int pack, java.util.Set<Integer> prefer)
	{
		int potionItem = 0;
		for (int id : LivingSupplies.POTION_IDS)
		{
			if ((potionItem == 0) && (bot.getPotionCount(id) > 0))
			{
				potionItem = id;
			}
		}
		final double hp = (bot.getSimHp() > 0) ? bot.getSimHp() : body.getMaxHp();
		final double mp = (bot.getSimMp() >= 0) ? bot.getSimMp() : body.getMaxMp();
		return new ColdLoop.Start(bot.getLevel(), here.x(), here.y(), here.z(), home.x(), home.y(), home.z(), hp, mp, potionItem, (potionItem == 0) ? 0 : bot.getPotionCount(potionItem), bot.getSoulshots(), LivingSupplies.isSpoiler(bot.getClassId()), side.crystals(), false, rest, pack, prefer);
	}

	void resolveFourParty(ColdBot bot, List<ColdBot> members, long now, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel)
	{
		final ZoneCatalog.Zone zone = _host.catalog().zone(bot.getZone());
		final List<List<DecisionLog.Event>> events = new ArrayList<>();
		// The party's own members are not its competition for the zone's monsters: the pack verdict counts only the other bots there.
		final int ownInZone = (zone == null) ? 1 : (int) members.stream().filter(m -> java.util.Objects.equals(m.getZone(), zone.name())).count();
		final int rivals = ((_host.tickOccupancy() == null) || (zone == null)) ? 0 : BotParties.rivals(_host.tickOccupancy().getOrDefault(zone.name(), 1), ownInZone);
		for (ColdBot member : members)
		{
			member.setColdModel(4);
			_host.clearBeastRoll(member.getId());
			if (member != bot)
			{
				// What it can afford on potions, as the due bot's was set before the span.
				final long unit = ColdLife.pricesFor(member, life).potion();
				member.setPotionPrice(unit);
				member.setPotionCap(ColdLife.potionCapFor(member, unit));
			}
			final List<DecisionLog.Event> own = new ArrayList<>();
			ColdLife.dropUnwearable(member, _host.gear(), own);
			if ((_host.gear() != null) && (member.getGear() == null))
			{
				_host.convertGear(member, own);
			}
			events.add(own);
		}
		long budget = huntedMs - bot.getColdDebtMs();
		final long debtLeft = Math.max(0L, -budget);
		ColdLoop.Result[] results = null;
		final ColdSide[] sides = new ColdSide[members.size()];
		final Player[] bodies = new Player[members.size()];
		if (budget > 0)
		{
			synchronized (ColdBody.class)
			{
				final List<ColdParty.Member> going = _host.coldPartyGoing(members, (member, table, side) ->
				{
					// Pack or single for the member who picks the fight (section 8), as the solo span judges it.
					final ColdJudge.Verdict verdict = ColdJudge.verdict(table, zone, member.getLevel(), rivals, (ColdRisk.expLossPercent(member.getLevel()) / 100.0) * expToNextLevel.applyAsLong(member.getLevel()));
					member.setPackSize((verdict == null) ? 1 : verdict.pack());
					return coldStart(member, table.body(), zone, side, member.getPackSize());
				}, sides, bodies);
				if (!going.isEmpty())
				{
					try
					{
						ColdLoop.startTally();
						results = ColdParty.hunt(going, budget, _host.random());
						for (int i = 0; (results != null) && (i < results.length); i++)
						{
							results[i] = overrideKills(results[i]);
						}
					}
					catch (Exception e)
					{
						LOGGER.log(java.util.logging.Level.WARNING, "LivingPopulation: cold 4.0 party span failed for " + bot.getName() + "'s party: " + e, e);
						results = null;
					}
					finally
					{
						// The party searches as one: the same count goes to each member that killed nothing.
						final ColdLoop.PickTally tally = ColdLoop.endTally();
						for (int i = 0; (results != null) && (i < results.length) && (i < events.size()); i++)
						{
							noKillsWhy(tally, results[i], zone, events.get(i));
						}
					}
				}
			}
		}
		// A quest drop in a party goes to one member on that quest step (QuestState getRandomPartyMember, as the scripts give it): each kill of the party's
		// is handed to a member drawn among those whose quest hunt has that monster (none: nobody's quest counts it).
		final List<Map<Integer, Integer>> questShares = new ArrayList<>();
		for (int i = 0; i < members.size(); i++)
		{
			questShares.add(new HashMap<>());
		}
		if ((results != null) && (life != null))
		{
			// The k-th kill of a monster goes to a member on that step who stood for it (its own count reaches k): a member that fell
			// later keeps the kills it stood for, one raised later gets none it missed.
			final Map<Integer, Integer> partyKills = new HashMap<>();
			for (ColdLoop.Result r : results)
			{
				if (r != null)
				{
					r.kills().forEach((npc, n) -> partyKills.merge(npc, n, Math::max));
				}
			}
			final ColdLoop.Result[] spans = results;
			for (Map.Entry<Integer, Integer> kill : partyKills.entrySet())
			{
				final List<Integer> onStep = new ArrayList<>();
				for (int i = 0; i < members.size(); i++)
				{
					final ColdQuest.Task task = ColdLife.questFight(members.get(i), life);
					if ((results[i] != null) && (task != null) && task.hunts().stream().anyMatch(h -> h.monsters().contains(kill.getKey())))
					{
						onStep.add(i);
					}
				}
				for (int k = 0; k < kill.getValue(); k++)
				{
					final int nth = k + 1;
					final List<Integer> stood = onStep.stream().filter(i -> spans[i].kills().getOrDefault(kill.getKey(), 0) >= nth).toList();
					if (!stood.isEmpty())
					{
						questShares.get(stood.get(_host.random().nextInt(stood.size()))).merge(kill.getKey(), 1, Integer::sum);
					}
				}
			}
			// Zariche and Akamanah: the party's kills roll the drop once (not once per member), and a member still standing takes it up; from its next span
			// it is a bearer as a solo bot is (it leaves the party: no party for a bearer).
			final List<Integer> standing = new ArrayList<>();
			for (int i = 0; i < members.size(); i++)
			{
				if ((results[i] != null) && !results[i].died() && !holdsCursed(members.get(i)))
				{
					standing.add(i);
				}
			}
			if (!standing.isEmpty())
			{
				final int taker = standing.get(_host.random().nextInt(standing.size()));
				final ColdLoop.Result at = results[taker];
				_host.cursedDrop(members.get(taker), partyKills.values().stream().mapToInt(Integer::intValue).sum(), at.x(), at.y(), at.z(), "its party", events.get(taker));
			}
		}
		for (int i = 0; i < members.size(); i++)
		{
			final ColdBot member = members.get(i);
			final ColdLoop.Result result = (results == null) ? null : results[i];
			if (result != null)
			{
				// What the span ran past the time this member had: the due bot had the budget; another member had its own time since its last span, less its debt.
				final long used = result.fightMs() + result.restMs() + result.walkMs() + result.searchMs();
				// Its own time since its last span (less what it owed, plus what it was owed) against what the party span used: an overrun is paid from
				// its next span, time it had and the party did not use is credited to it (no more than one span, so a long absence is not banked).
				final long had = (member == bot) ? budget : (Math.max(0L, now - member.getLastResolvedAt()) - member.getColdDebtMs());
				member.setColdDebtMs(Math.max(result.died() ? 0 : -budget, used - had)); // the fallen get no credit: their time went to the death
			}
			else if (member == bot)
			{
				member.setColdDebtMs(debtLeft);
			}
			final ColdSide side = sides[i];
			// The members spend the span on the due bot's clock; each one's own clock is evened out by the debt or credit above.
			applyFour(member, result, now, Math.max(0L, now - member.getLastResolvedAt()), huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel, events.get(i), zone, bodies[i], (side == null) ? null : side.pet(), (side == null) ? 1 : side.petOwnerShare(), (side == null) ? 0 : side.summonCrystal(), (side == null) ? 0 : side.summonUpkeepPerHour(), questShares.get(i), true, members.size());
		}
		// The party stays together: a member that moved to another spot (its spot ran dry) stands with the due bot, if both still hunt the zone.
		for (ColdBot member : members)
		{
			if ((member != bot) && ColdLife.isHunting(member.getActivity()) && ColdLife.isHunting(bot.getActivity()) && java.util.Objects.equals(member.getZone(), bot.getZone()))
			{
				member.setX(bot.getX());
				member.setY(bot.getY());
				member.setZ(bot.getZ());
			}
		}
	}

	static void noKillsWhy(ColdLoop.PickTally tally, ColdLoop.Result result, ZoneCatalog.Zone zone, List<DecisionLog.Event> events)
	{
		if ((tally == null) || (result == null) || (zone == null) || (events == null) || (result.killCount() > 0) || (tally.emptySearches() <= 0))
		{
			return;
		}
		events.add(new DecisionLog.Event(null, "In " + zone.name() + " " + tally.describe()));
		if (tally.mostlyTaken())
		{
			ZoneChooser.markCrowded(zone.name(), LivingClock.now()); // other bots held what it could reach: others pick it last for a while (FPC-518)
		}
	}

	void applyFour(ColdBot bot, ColdLoop.Result result, long now, long elapsed, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel, List<DecisionLog.Event> events, ZoneCatalog.Zone zone, Player deathBody, int[] petOut, double petOwnerShare, int summonCrystal, double summonUpkeepPerHour, Map<Integer, Integer> questShare, boolean party, int partySize)
	{
		boolean spanDied = false; // the span's death, as ColdLife.died took it
		long huntAdena = 0L;
		double kills = 0;
		if (result != null)
		{
			kills = result.killCount();
			huntAdena = creditFour(bot, result, now, huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel, events, zone, petOut, petOwnerShare, summonCrystal, summonUpkeepPerHour, party ? (1.0 / Math.max(1, partySize)) : 1.0);
			events.add(new DecisionLog.Event("hunt4", "Hunted " + DecisionLog.num((long) kills) + " monsters in " + zone.name() + " (" + (result.fightMs() / 1000) + " s fighting, " + (result.restMs() / 1000) + " s resting, " + (result.searchMs() / 1000) + " s searching)"));
			for (double restored : result.revives())
			{
				// Raised by a party member: the death and the death penalty's chance as any death, less the experience the raise gave back.
				ColdLife.raisedInParty(bot, restored, life, events);
				deathPenalty(bot, deathBody, events);
			}
			if (result.died())
			{
				bot.setSimHp(-1);
				bot.setSimMp(-1);
				// A death takes its buffs, charges and servitor, and may raise its death penalty.
				deathPenalty(bot, deathBody, events);
				bot.setCarriedState(CarriedState.NONE.withPenalty(bot.getCarriedState().penalty()));
				spanDied = ColdLife.died(bot, zone, now, life, events, ""); // false when no town takes it in: then it has not died
				if (spanDied && !party)
				{
					_host.towTrain(bot, zone, now, events);
				}
			}
			else if (result.dry() && (zone.spots().size() > 1) && (ColdLife.questHome(bot, zone, _host.quests(), _host.catalog()) == null)) // a quest hunt keeps to its monsters (FPC-586)
			{
				// A spot that ran dry (most of the span went on searching): it picks another spot of its zone.
				final ZoneCatalog.Point next = zone.spots().get(_host.random().nextInt(zone.spots().size()));
				bot.setX(next.x());
				bot.setY(next.y());
				bot.setZ(next.z());
				events.add(new DecisionLog.Event("spot-dry", "Its spot in " + zone.name() + " ran dry, so it moves to another"));
			}
			if (!spanDied && (life != null))
			{
				ColdLife.zoneHunted(bot, zone, kills, huntedMs, now, life, events); // a zone with nothing it can fight is left (FPC-438)
			}
			_host.assignWanted(bot, bot.getLevel(), now, events);
			if (!party && (life != null))
			{
				ColdLife.sowAndHarvest(bot, kills, life, events); // its seeds sown on those kills and the crops harvested
			}
		}
		if ((result != null) && (life != null))
		{
			// Zariche and Akamanah: its real kills roll the drop as live kills do (a cold kill has no killer, so the server's own roll never fires for it).
			// Before the next decision, so a bearer's duels are with the bots of the zone it hunted, where it hunted. A party's kills roll once in resolveFourParty.
			if (!party)
			{
				_host.cursedSpan(bot, kills, huntedMs, spanDied, life, now, events);
			}
		}
		// shortcut: a span that ended in a death opens no chests (a flat pass, not when in the span they were met), upgrade by drawing the meetings along the span.
		if ((result != null) && (life != null) && !spanDied)
		{
			huntChests(bot, zone, huntedMs, now, life, events); // the treasure boxes of its ground (cold: the hot character opens the ones it meets)
		}
		if ((result != null) && (life != null))
		{
			final ColdQuest.Task questFight = ColdLife.questFight(bot, life);
			if (questFight != null)
			{
				// The class quest's hunt: its real kills roll the script's drops; monsters the script spawns at the bot's feet have no spawn to kill,
				// shortcut: so those are drawn from the ground's mix by its kill count (as 2.0 does), upgrade by fighting their matchup rows.
				// In a party a kill rolls the quest's drop for one member on that step (questShare, the server's party rule).
				final List<Integer> killed = new ArrayList<>();
				((questShare != null) ? questShare : result.kills()).forEach((npc, n) -> killed.addAll(java.util.Collections.nCopies(n, npc)));
				ColdLife.questKills(bot, ColdLife.questDrawn(bot, questFight, life.catalog()) ? ColdQuest.sample(questFight, kills, _host.random()) : killed, life, events);
			}
			ColdLife.questHunted(bot, huntedMs, now, life, events); // a walked quest that stopped moving finishes on the timer (FPC-434)
			// Its starter quests move along by the same kills, drawn from the zone's mix as on 2.0 (the quest monsters added to a zone for quests have no
			// spawn to kill). In a party each member stood for the whole party's kills, so a member counts its share of them, as a party drop goes to one member.
			if (kills > 0)
			{
				ColdLife.huntQuests(bot, kills / Math.max(1, partySize), life, events);
			}
		}
		final long shoppedBefore = bot.getShoppedAt();
		ColdLife.advance(bot, now, elapsed, life, events);
		if (bot.getShoppedAt() != shoppedBefore)
		{
			buyColdPetFood(bot, events); // its pet's food with the rest of its town shopping
			buyColdChestKeys(bot, events); // and the Thief Keys its Unlock spends on its zone's chests
			buyColdStriderFood(bot, events); // and its strider's
			buyColdSpices(bot, life, events); // and the Beast Farm spices, when it hunts there and they pay
		}
		bot.getDecisions().addTick(now, events);
		bot.addHunting(kills, huntAdena);
		titheHunting(bot, huntAdena);
		bot.setLastResolvedAt(now);
		bot.setNextResolveAt(now + _host.config().resolveIntervalMs());
		bot.setUpdatedAt(now);
		_host.dao().update(bot);
	}

	void titheHunting(ColdBot bot, long huntAdena)
	{
		final LivingClans titheTo = _host.clans();
		if ((titheTo != null) && (huntAdena > 0))
		{
			bot.setAdena(bot.getAdena() - titheTo.tithe(bot, huntAdena, bot.getAdena()));
		}
	}

	void deathPenalty(ColdBot bot, Player body, List<DecisionLog.Event> events)
	{
		if ((body != null) && !body.isLucky() && (_host.random().nextInt(100) < (org.l2jmobius.gameserver.config.PlayerConfig.DEATH_PENALTY_CHANCE * body.calcStat(org.l2jmobius.gameserver.model.stats.Stat.REDUCE_DEATH_PENALTY_BY_MOB, 1))))
		{
			bot.setCarriedState(bot.getCarriedState().withPenalty(Math.min(DEATH_PENALTY_MAX, bot.getCarriedState().penalty() + 1)));
			events.add(new DecisionLog.Event(null, "Its death penalty is now level " + bot.getCarriedState().penalty()));
		}
	}

	long creditFour(ColdBot bot, ColdLoop.Result result, long now, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel, List<DecisionLog.Event> events, ZoneCatalog.Zone zone, int[] petOut, double petOwnerShare, int summonCrystal, double summonUpkeepPerHour, double crystalShare)
	{
		final double kills = result.killCount();
		bot.addShadowMs(huntedMs); // its shadow weapon is worn only while it hunts (FPC-562)
		if (zone != null)
		{
			bot.reseedRatesFor(zone.name()); // another zone than the averages came from: they start fresh
		}
		long huntAdena = 0L;
		// Experience: the server's own per kill, with the director's pressure and the named bots' bonus as 2.0 applied them.
		final double exp = result.exp() * PopulationDirector.pressure(bot.getLevel(), targetLevel, directorParams) * ColdSeedPlan.expBonus(bot.getName(), bot.getLevel(), topLevel);
		final int levelBefore = bot.getLevel();
		addExp(bot, Math.round(exp), expToNextLevel, maxLevel);
		if (bot.getLevel() > levelBefore)
		{
			events.add(new DecisionLog.Event(null, "Reached level " + bot.getLevel() + " while hunting"));
		}
		if (_host.travelConfig().skillTraining() && (result.sp() > 0))
		{
			bot.setSp(Math.min(ColdEconomy.MAX_ADENA, bot.getSp() + Math.round(result.sp())));
		}
		// The newbie reward and the purse: the shots it fired, the adena its kills dropped.
		final ColdEconomy.State before = new ColdEconomy.State(bot.getAdena(), bot.getSoulshots(), bot.getPotions(), bot.getGearTier(), bot.isRewardClaimed(), bot.getGoal());
		final ColdEconomy.State after = ColdEconomy.accrue(before, bot.getLevel(), 0L, economyParams.withKillsPerMinute(0.0), -1.0, events, LivingSupplies.isMystic(bot.getClassId()));
		huntAdena = result.drops().getOrDefault(org.l2jmobius.gameserver.model.itemcontainer.Inventory.ADENA_ID, 0L);
		final long reckoned = AdenaBoost.extra(huntAdena); // FPC-688
		final long earnedTo = Math.min(ColdEconomy.MAX_ADENA, after.adena() + huntAdena);
		bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, earnedTo + reckoned));
		final long boost = Math.max(0L, bot.getAdena() - earnedTo); // what the cap let in
		bot.setSoulshots(Math.max(0L, after.soulshots() - result.shots()));
		bot.setRewardClaimed(after.rewardClaimed());
		EconomyLedger.get().money(EconomyLedger.Flow.ADENA_DROPS, bot.getLevel(), null, huntAdena, now);
		if (boost > 0L)
		{
			EconomyLedger.get().money(EconomyLedger.Flow.ADENA_BOOST, bot.getLevel(), null, boost, now);
			huntAdena += boost;
		}
		if (kills > 0)
		{
			final int shot = _host.shotOf(bot, (_host.combat() != null) ? _host.combat().tierStep() : _host.config().gearTierLevelStep());
			final ShotCrafting.Recipe recipe = ShotCrafting.byShot(shot);
			// What it would have fired with shots in its bag, not only what it fired: a bot hunting without (nobody sells its grade)
			// still asks for them, or no crafter ever learns the recipe and the shelf stays empty (as 2.0's recordShotDemand).
			final double perKill = (bot.getShotsPerKill() > 0.0) ? bot.getShotsPerKill() : economyParams.soulshotsPerKill();
			final long wanted = bot.isRewardClaimed() ? Math.max(result.shots(), Math.round(kills * Math.max(0.0, perKill))) : result.shots();
			_host.shotDemand().record((recipe == null) ? bot.getTown() : recipe.saleTown(), shot, result.shots(), wanted, now);
			if ((zone != null) && (!ColdBot.smoothRates() || ((result.shots() > 0.0) && (bot.getSoulshots() > 0L)))) // a span without shots, or one that emptied the bag (ColdLoop caps the shots by it), says too little about shots a kill
	{
		bot.mixShotsPerKill(result.shots() / kills, huntedMs / 3_600_000.0); // a running average, so one short span cannot swing the shot stock
	}
			ColdLife.useArrows(bot, kills, result.shots() / kills);
			_host.soulCrystalKills(bot, result.kills(), crystalShare, events); // its soul crystal absorbs the souls of the monsters it really killed
		}
		bot.drinkPotions(result.potions());
		if (petOut != null)
		{
			_host.tendColdPet(bot, petOut, petOwnerShare, PopulationDirector.pressure(bot.getLevel(), targetLevel, directorParams) * ColdSeedPlan.expBonus(bot.getName(), bot.getLevel(), topLevel), result, events);
		}
		if ((result.crystalItem() != 0) && (result.crystals() > 0))
		{
			bot.getItems().remove(result.crystalItem(), Math.min(result.crystals(), bot.getItems().carried().getOrDefault(result.crystalItem(), 0L)));
		}
		// The reagents and cubic crystals its skills consumed leave its bag.
		final Map<Integer, Double> needs = new TreeMap<>();
		for (Map.Entry<Integer, Double> item : result.items().entrySet())
		{
			final long carried = bot.getItems().carried().getOrDefault(item.getKey(), 0L);
			final long used = Math.min(carried, Math.round(item.getValue()));
			if (used > 0)
			{
				bot.getItems().remove(item.getKey(), used);
			}
			if (zone != null)
	{
		needs.merge(item.getKey(), item.getValue() / Math.max(1e-9, huntedMs / 3_600_000.0), Double::sum);
	}
		}
		// A summoner restocks for what its servitor uses an hour: what it really used, never less than its upkeep (so one out of crystals buys again).
		if ((zone != null) && (summonCrystal != 0) && (summonUpkeepPerHour > 0))
		{
			final double used = (result.crystalItem() == summonCrystal) ? (result.crystals() / Math.max(1e-9, huntedMs / 3_600_000.0)) : 0;
			needs.merge(summonCrystal, Math.max(used, summonUpkeepPerHour), Double::sum);
		}
		// A skill reagent it carries none of: what the same hunt would use with them in its bag (its stock follows it, so it buys some).
		final double hours = Math.max(1e-9, huntedMs / 3_600_000.0);
		if (zone != null)
		{
			needs.putAll(_host.reagentProbe(bot, zone, kills, huntedMs, needs.keySet()));
			bot.setCrystalNeeds(needs);
			bot.mixPotionUse(result.potions() / hours, hours); // the supply rates are a running average over about an hour of hunting
			bot.mixPotionRate(result.potionsWanted() / hours, hours);
			bot.tallyCold(result.killCount(), result.fightMs(), result.restMs(), result.walkMs(), result.searchMs());
			bot.tallyColdKills(result.kills()); // 3.0: its stock follows what its fights reached for, with or without one in the bag
			bot.mixKillRate(kills / Math.max(1e-9, huntedMs / 60_000.0), hours);
		}
		// The items its kills dropped: gear it may wear, the rest to its bag (or the town's stock, or its loot's worth).
		final long worthBefore = bot.getItemsWorth();
		final List<Integer> gearFound = new ArrayList<>();
		final Map<Integer, Long> found = new TreeMap<>();
		for (Map.Entry<Integer, Long> drop : result.drops().entrySet())
		{
			if (drop.getKey() == org.l2jmobius.gameserver.model.itemcontainer.Inventory.ADENA_ID)
			{
				continue;
			}
			if ((_host.gear() != null) && (life.gear() != null) && (life.gear().items().piece(drop.getKey()) != null))
			{
				for (long n = 0; n < drop.getValue(); n++)
				{
					gearFound.add(drop.getKey());
				}
			}
			else
			{
				found.merge(drop.getKey(), drop.getValue(), Long::sum);
			}
		}
		if (!gearFound.isEmpty())
		{
			final long sold = ColdLife.findDrops(bot, gearFound, life, events);
			bot.setLoot(Math.min(ColdEconomy.MAX_ADENA, bot.getLoot() + sold));
			huntAdena += sold;
		}
		if (!found.isEmpty())
		{
			if (life.storage() != null)
			{
				ColdLife.pickUp(bot, found, life, events);
			}
			else if (_host.townStockShops() && (bot.getTown() != null))
			{
				final String town = bot.getTown();
				found.forEach((itemId, count) ->
				{
					_host.townStock().add(town, bot.getId(), itemId, count);
					EconomyLedger.get().move(EconomyLedger.Move.HUNTED, town, itemId, count, 0L, now);
				});
			}
		}
		huntAdena += Math.max(0L, bot.getItemsWorth() - worthBefore);
		if (zone != null)
		{
			bot.mixIncomeRate(huntAdena / hours, hours);
		}
		// Where it stands now, and what it carries into the next span.
		bot.setX(result.x());
		bot.setY(result.y());
		bot.setZ(result.z());
		bot.setSimHp(result.hp());
		bot.setSimMp(result.mp());
		if (result.killCount() > 0)
		{
			bot.setCarriedState(result.state().withPenalty(bot.getCarriedState().penalty())); // its charges, self buffs and servitor as its hunting leaves them
		}
		return huntAdena;
	}

	static void addExp(ColdBot bot, long exp, IntToLongFunction expToNextLevel, int maxLevel)
	{
		long into = bot.getExpIntoLevel() + Math.max(0L, exp);
		int level = bot.getLevel();
		while (level < maxLevel)
		{
			final long need = expToNextLevel.applyAsLong(level);
			if ((need <= 0) || (into < need))
			{
				break;
			}
			into -= need;
			level++;
		}
		bot.setLevel(level);
		bot.setExpIntoLevel((level >= maxLevel) ? 0L : into);
	}

	private long _nextParty; // the next real party id (resolver thread)
	private volatile Set<Long> _seekers = Set.of(); // the bots that look for a party because their area is at its share (rebuilt each crowdTick)
	private static final long PARTY_WINDOW_MS = 4L * 3_600_000L; // a bot keeps its roll (party or alone, who is in it) for this long in a zone
	private static final long INVITE_WINDOW_MS = 4L * 3_600_000L;
	void recordShotDemand(ColdBot bot, ZoneCombat combat, ColdEconomy.State before, ColdEconomy.State after, ColdEconomy.Params params, long huntedMs, long now)
	{
		if ((huntedMs <= 0) || !after.rewardClaimed())
		{
			return;
		}
		final long wanted = Math.round(Math.max(0.0, params.killsPerMinute() * params.soulshotsPerKill() * (huntedMs / 60_000.0)));
		if (wanted <= 0)
		{
			return;
		}
		// The newbie reward lands before the span's shots are fired, so a bot that just claimed it fires from that stock.
		final long available = before.soulshots() + (before.rewardClaimed() ? 0L : params.soulshotMilestoneGrant());
		final int shot = _host.shotOf(bot, combat.tierStep());
		// Every hunter buys D shots in Gludio and C shots in Giran, so the demand the Merchant reads is funnelled to the town it sells in.
		final ShotCrafting.Recipe recipe = ShotCrafting.byShot(shot);
		_host.shotDemand().record((recipe == null) ? bot.getTown() : recipe.saleTown(), shot, Math.min(wanted, available), wanted, now);
	}

	void cursedSpan(ColdBot bot, double kills, long huntedMs, boolean died, ColdLife.Context life, long now, List<DecisionLog.Event> events)
	{
		final CursedWeaponsManager cursed = CursedWeaponsManager.getInstance();
		for (CursedWeapon cw : cursed.getCursedWeapons())
		{
			if (cw.isActivated() && (bot.getCharId() > 0) && (cw.getPlayerId() == bot.getCharId()))
			{
				bearerSpan(bot, cw, huntedMs, died, life, now, events);
				return;
			}
		}
		if (bot.getKarma() >= HotColdHandoff.CURSED_KARMA)
		{
			repairCursedKarma(bot, events);
		}
		if (died)
		{
			return;
		}
		_host.cursedDrop(bot, kills, bot.getX(), bot.getY(), bot.getZ(), "it", events);
	}

	/**
	 * A row that kept a cursed weapon's karma after the weapon left it (FPC-612; captured while it was live, before that fix) takes its
	 * character's karma and PK count back: the weapon wrote those to the character when it left.
	 */
	static void repairCursedKarma(ColdBot bot, List<DecisionLog.Event> events)
	{
		if (bot.getCharId() <= 0)
		{
			bot.setKarma(0);
			return;
		}
		try (java.sql.Connection con = org.l2jmobius.commons.database.DatabaseFactory.getConnection();
			java.sql.PreparedStatement ps = con.prepareStatement("SELECT karma, pkkills FROM characters WHERE charId=?"))
		{
			ps.setInt(1, (int) bot.getCharId());
			try (java.sql.ResultSet rs = ps.executeQuery())
			{
				if (rs.next() && (rs.getInt("karma") < HotColdHandoff.CURSED_KARMA))
				{
					bot.setKarma(rs.getInt("karma"));
					bot.setPkKills(rs.getInt("pkkills"));
					events.add(new DecisionLog.Event(null, "Its karma is back to " + bot.getKarma() + ": the cursed weapon's karma left with the weapon"));
				}
			}
		}
		catch (java.sql.SQLException e)
		{
			LOGGER.log(java.util.logging.Level.WARNING, "LivingPopulation: could not read the karma of " + bot.getName() + ": " + e.getMessage(), e);
		}
	}

	void bearerSpan(ColdBot bot, CursedWeapon cw, long huntedMs, boolean died, ColdLife.Context life, long now, List<DecisionLog.Event> events)
	{
		final List<ColdBot> others = new ArrayList<>();
		for (ColdBot other : _host.bots())
		{
			// Not its own party (a bearer has none, but a stale one is not fought).
			// shortcut: clanmates are not excluded here because ColdBot has no clan id on this branch; exclude them when living clans merges.
			if ((other != bot) && !other.isHotLock() && Objects.equals(other.getZone(), bot.getZone()) && ColdLife.isHunting(other.getActivity()) && ((bot.getParty() == 0L) || (other.getParty() != bot.getParty())))
			{
				others.add(other);
			}
		}
		if (died)
		{
			// The taker's events ("Took up ...", "Left its party") go to its own decisions, and its row is saved (leavePartyForCursed clears its party).
			final ColdBot taker = others.isEmpty() ? null : others.get(_host.random().nextInt(others.size()));
			final List<DecisionLog.Event> takerEvents = new ArrayList<>();
			loseCursed(bot, cw, taker, takerEvents);
			if (!takerEvents.isEmpty())
			{
				taker.getDecisions().addTick(now, takerEvents);
				_host.dao().update(taker);
			}
			return;
		}
		final int fights = ColdCursed.fights(others.size(), huntedMs, _host.random());
		for (int i = 0; i < fights; i++)
		{
			final ColdBot foe = others.remove(_host.random().nextInt(others.size()));
			final List<DecisionLog.Event> foeEvents = new ArrayList<>();
			if (_host.random().nextDouble() < ColdCursed.bearerWins(bot.getLevel(), foe.getLevel()))
			{
				cw.increaseKills();
				events.add(new DecisionLog.Event(null, "Killed " + foe.getName() + " with " + cw.getName()));
				diedToCursed(foe, cw, life, now, foeEvents);
			}
			else
			{
				events.add(new DecisionLog.Event(null, foe.getName() + " killed it and " + cw.getName() + " left it"));
				foeEvents.add(new DecisionLog.Event(null, "Killed " + bot.getName() + ", the bearer of " + cw.getName()));
				diedToCursed(bot, cw, life, now, events);
				loseCursed(bot, cw, foe, foeEvents);
				foe.getDecisions().addTick(now, foeEvents);
				_host.dao().update(foe);
				return;
			}
			foe.getDecisions().addTick(now, foeEvents);
			_host.dao().update(foe);
		}
	}

	void loseCursed(ColdBot bearer, CursedWeapon cw, ColdBot taker, List<DecisionLog.Event> takerEvents)
	{
		if (bearer.isHotLock() || (World.getInstance().getPlayer(cw.getPlayerId()) != null))
		{
			return; // its character is live: the server's own death drop handles the weapon
		}
		final int charId = ((taker == null) || taker.isHotLock()) ? 0 : _host.characterOf(taker); // only a cold taker: a hot one's live character would save over the rows
		if ((charId <= 0) || (CursedWeaponsManager.getInstance().checkOwnsWeaponId(charId) >= 0) || (_host.random().nextInt(100) < cw.getDisapearChance()) || !cw.passOffline(charId))
		{
			cw.endOfLife();
			return;
		}
		takerEvents.add(new DecisionLog.Event(null, "Took up " + cw.getName() + " from " + bearer.getName()));
		leavePartyForCursed(taker, takerEvents);
	}

	static void leavePartyForCursed(ColdBot bot, List<DecisionLog.Event> events)
	{
		if (bot.getParty() != 0L)
		{
			bot.setParty(0L, 0L);
			events.add(new DecisionLog.Event(null, "Left its party: it bears a cursed weapon"));
		}
	}

	static void diedToCursed(ColdBot bot, CursedWeapon cw, ColdLife.Context life, long now, List<DecisionLog.Event> events)
	{
		final ZoneCatalog.Town town = life.catalog().nearestShoppingTown(new ZoneCatalog.Point(bot.getX(), bot.getY(), bot.getZ()));
		if (town != null)
		{
			ColdLife.diedInRaid(bot, town, "the bearer of " + cw.getName(), now, life, events);
		}
	}

	ZoneCombat.PartyOutcome partyChoice(ZoneCombat combat, ColdBot bot, int level, double perKill, double soloKills, long now, IntToLongFunction expToNextLevel)
	{
		if (!combat.enabled() || !combat.knows(bot.getZone()))
		{
			return null;
		}
		// A real party of living bots comes first; the imagined party is what a bot that wants a group gets until it finds one.
		final ZoneCombat.PartyOutcome real = realParty(combat, bot, level, soloKills);
		if (real != null)
		{
			return real;
		}
		final boolean healer = _host.partyHealers() && ZoneCombat.isHealer(bot.getClassId());
		final int hash = Objects.hash(bot.getId(), bot.getZone(), now / PARTY_WINDOW_MS) & 0x7fffffff;
		final ZoneCombat.Stats stats = ColdLife.statsOf(bot, _host.gear(), combat);
		double skills = 1.0;
		if (_host.travelConfig().skillTraining() && (bot.getSkills() != null))
		{
			skills = ZoneCombat.skillFraction(_host.skillTree(bot.getClassId()), SkillPlanner.decode(bot.getSkills()), level);
		}
		final ZoneCombat.PartyOutcome outcome = _host.partyOn() ? combat.party(bot.getZone(), bot.getClassId(), level, stats, skills, 1.0, _host.usesBlessed(bot), hash / 1000) : null;
		bot.setPartyPotionShare(0.0); // the imagined party has a healer
		final boolean wants;
		if (!_host.realParties().groupsAt(level))
		{
			wants = false; // FPC-855: below RealPartyMinLevel a bot hunts alone, with no imagined party and no bot partners (a real player may still invite it)
		}
		else if (healer)
		{
			wants = true;
		}
		else if (perKill <= 0.0)
		{
			wants = false; // no experience here to compare (or only the death rate was asked for): stay alone
		}
		else
		{
			final double base = _host.partyParams().baseDeathsPerHour();
			final double loss = (ColdRisk.expLossPercent(level) / 100.0) * Math.max(1L, expToNextLevel.applyAsLong(level));
			final double soloModel = combat.deathsPerHour(bot.getZone(), bot.getClassId(), level, stats); // deaths an hour from the HP model, or -1 without it
			final double soloDeaths = (soloModel >= 0.0) ? soloModel : (base * combat.deathFactor(bot.getZone(), bot.getClassId(), level, stats));
			final double soloNet = (perKill * soloKills * 60.0) - (soloDeaths * loss);
			// A bot looks for a party once alone is a loss (its deaths cost more than its kills give); while alone still earns, it takes one with a chance that grows with level.
			wants = (soloNet < 0.0) || ((hash % 1000) < (BotParties.groupChance(ZoneCombat.partyChance(level), clanmateHunting(bot)) * 1000.0));
		}
		bot.setWantsParty(wants); // the party pass looks for real partners for it
		return wants ? outcome : null;
	}

	boolean clanmateHunting(ColdBot bot)
	{
		if ((bot.getClanId() == 0L) || (bot.getZone() == null))
		{
			return false;
		}
		final Map<Long, Integer> clans = _host.clansByZone().get(bot.getZone());
		final int count = (clans == null) ? 0 : clans.getOrDefault(bot.getClanId(), 0);
		return count > (ColdLife.isHunting(bot.getActivity()) ? 1 : 0); // itself does not count
	}

	ZoneCombat.PartyOutcome realParty(ZoneCombat combat, ColdBot bot, int level, double soloKills)
	{
		final List<ColdBot> members = (bot.getParty() == 0L) ? null : _host.partyMembers().get(bot.getParty());
		if ((members == null) || (members.size() < 2) || !members.contains(bot))
		{
			return null;
		}
		final int size = members.size();
		final int[] levels = new int[size];
		final double[] rates = new double[size];
		boolean healed = false;
		boolean spoils = false;
		for (int i = 0; i < size; i++)
		{
			final ColdBot member = members.get(i);
			final boolean self = member == bot;
			levels[i] = self ? level : member.getLevel();
			rates[i] = self ? soloKills : ((member.getSoloKillRate() >= 0.0) ? member.getSoloKillRate() : soloKills); // a partner not rated yet counts at the bot's own pace
			rates[i] = _host.ammoRate(member, rates[i], 0L, 1.0);
			healed |= !self && ZoneCombat.isHealer(member.getClassId());
			spoils |= LivingSupplies.isSpoiler(member.getClassId());
		}
		final BotParties.Params params = _host.realParties();
		final ZoneCombat.Stats stats = ColdLife.statsOf(bot, _host.gear(), combat);
		final double soloModel = combat.deathsPerHour(bot.getZone(), bot.getClassId(), level, stats);
		final double deathsPerHour = (soloModel >= 0.0) ? BotParties.deathsPerHour(soloModel, size, healed, params) : -1.0;
		final double factor = BotParties.deathsPerHour(combat.deathFactor(bot.getZone(), bot.getClassId(), level, stats), size, healed, params);
		bot.setPartyPotionShare(healed ? 0.0 : (1.0 / size)); // without a healer each member still drinks, its share of the hits
		// The server takes a party kill's level gap at its highest member's level (Attackable.calculateRewards partyLvl), and the
		// bot's experience per kill came at its own: move it to the top level's share.
		int top = level;
		for (int l : levels)
		{
			top = Math.max(top, l);
		}
		final double mobLevel = combat.mobLevel(bot.getZone());
		final double gap = ZoneCombat.expShare(top, mobLevel) / ZoneCombat.expShare(level, mobLevel); // never 0: a share has no cutoff
		return new ZoneCombat.PartyOutcome(BotParties.killsPerMinute(rates), Math.max(1e-6, factor), deathsPerHour, BotParties.expShare(level, levels) * gap, 1, null, 1.0 / size, spoils);
	}

	/** How often the support line is written (real time, FPC-853). */
	private static final long SUPPORT_LOG_MS = 15L * 60_000L;
	private long _supportLogAt;

	/**
	 * Every {@link #SUPPORT_LOG_MS} one line counts the hunting healers and buffers by how they hunt right now (FPC-853): in a real party of bots, live
	 * alone, cold with the imagined party (a cold bot that wants a group and has none), or cold alone. Sampled each time, so over a run it shows the
	 * share of their time each way.
	 */
	private void logSupports()
	{
		final long wall = System.currentTimeMillis();
		if ((wall - _supportLogAt) < SUPPORT_LOG_MS)
		{
			return;
		}
		_supportLogAt = wall;
		final int[][] counts = new int[2][4]; // [healer, buffer][real party, live alone, cold imagined party, cold alone]
		for (ColdBot bot : _host.bots())
		{
			if (!ColdLife.isHunting(bot.getActivity()) || !ZoneCombat.isSupport(bot.getClassId()))
			{
				continue;
			}
			final int kind = ZoneCombat.isHealer(bot.getClassId()) ? 0 : 1;
			final boolean liveNow = bot.isHotLock() || _host.handoff().isHot(bot.getId());
			final int way = ((bot.getParty() != 0L) || _host.handoff().isPartied(bot.getId())) ? 0 : liveNow ? 1 : (bot.wantsParty() && _host.partyOn()) ? 2 : 3;
			counts[kind][way]++;
		}
		LOGGER.info("LivingPopulation: hunting supports: " + supportLine("healers", counts[0]) + "; " + supportLine("buffers", counts[1]) + ".");
	}

	private static String supportLine(String name, int[] c)
	{
		return name + " " + (c[0] + c[1] + c[2] + c[3]) + " (in a real party " + c[0] + ", live alone " + c[1] + ", cold with the imagined party " + c[2] + ", cold alone " + c[3] + ")";
	}

	static boolean swingsInParty(ColdBot bot)
	{
		final org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass playerClass = org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass.getPlayerClass(bot.getClassId());
		return BotParties.swings(bot.getClassId(), (playerClass != null) && org.l2jmobius.gameserver.managers.PhantomManager.roleForClass(playerClass).isSupport());
	}

	void crowdTick(long now)
	{
		final Map<String, Integer> occupancy = _host.tickOccupancy();
		if (occupancy == null)
		{
			return;
		}
		final Map<String, List<Long>> byZone = new HashMap<>();
		final Map<Long, List<Long>> byParty = new HashMap<>();
		final Map<Long, List<Long>> byClan = new HashMap<>();
		final Set<Long> alive = new HashSet<>();
		final Set<Long> seekers = new HashSet<>();
		final CrowdRules.Params params = _host.crowdParams();
		for (ColdBot bot : _host.bots())
		{
			alive.add(bot.getId());
			final String zone = bot.getZone();
			if (zone == null)
			{
				continue;
			}
			if (!ColdLife.isHunting(bot.getActivity()))
			{
				_host.crowd().leave(bot.getId()); // its stay and its share window start again when it hunts
				continue;
			}
			_host.crowd().arrive(bot.getId(), zone, now);
			final int headCount = occupancy.getOrDefault(zone, 1);
			_host.crowd().see(bot.getId(), zone, Math.max(0, headCount - 1), now);
			byZone.computeIfAbsent(zone, z -> new ArrayList<>()).add(bot.getId());
			if (bot.getParty() != 0L)
			{
				byParty.computeIfAbsent(bot.getParty(), p -> new ArrayList<>()).add(bot.getId());
			}
			if (bot.getClanId() != 0L)
			{
				byClan.computeIfAbsent(bot.getClanId(), c -> new ArrayList<>()).add(bot.getId());
			}
			// Share before fighting, decided here once a tick: a party first, then the shared yield.
			final ZoneCatalog.Zone area = _host.catalog().zone(zone);
			if (area == null)
			{
				continue;
			}
			final boolean inParty = bot.getParty() != 0L;
			final boolean pvpMinded = false; // shortcut: no bot is PvP-minded in this stack; feat/pvp-spot-disputes supplies it, and its dispute goes where the DISPUTE step is handled below
			final CrowdRules.Step step = CrowdRules.stepFor(params, headCount, ZoneChooser.capacityOf(area, _host.travelConfig().zoneCapacity()), inParty, _host.crowd().stayed(bot.getId(), zone, now), pvpMinded);
			if ((step == CrowdRules.Step.SEEK_PARTY) && !area.isStarter())
			{
				seekers.add(bot.getId()); // not in newbie grounds: a crowd there spills to the fields around instead of grouping up (FPC-487)
			}
			else if ((step == CrowdRules.Step.TAKE_SHARED) && !zone.equals(_host.shareNoted().put(bot.getId(), zone)))
			{
				bot.getDecisions().add(now, null, zone + " is crowded and no party took it, so it hunts on and shares the yield");
			}
			// else DISPUTE: the hook for feat/pvp-spot-disputes (a PvP-minded bot would contest the spot here); nothing in this stack does.
		}
		_host.crowd().retain(alive); // bots that left or were deleted
		_host.shareNoted().keySet().retainAll(alive);
		_seekers = seekers;
		for (List<Long> group : byZone.values())
		{
			_host.crowd().share(group);
		}
		for (List<Long> group : byParty.values())
		{
			_host.crowd().share(group);
		}
		for (List<Long> group : byClan.values())
		{
			_host.crowd().share(group);
		}
		// The busy hours are the sim's hours of the day, recorded and read at any speed (the resolver's clock steps a whole interval per tick above 1x, as the samples do at 1x).
		if (CrowdRules.useBusyHours(params.busyHours()))
		{
			final long wall = now;
			for (ZoneCatalog.Zone zone : _host.catalog().zones())
			{
				_host.crowd().sample(zone.name(), occupancy.getOrDefault(zone.name(), 0), wall);
			}
		}
	}

	void partyTick(long now)
	{
		final BotParties.Params params = _host.realParties();
		final Map<Long, List<ColdBot>> parties = new HashMap<>();
		for (ColdBot bot : _host.bots())
		{
			if (bot.getParty() != 0L)
			{
				parties.computeIfAbsent(bot.getParty(), p -> new ArrayList<>()).add(bot);
				_nextParty = Math.max(_nextParty, bot.getParty() + 1L);
			}
		}
		final Set<ColdBot> changed = new HashSet<>();
		final Set<ColdBot> partnered = new HashSet<>(); // members whose party history grew (saved with the changed ones)
		for (List<ColdBot> members : parties.values())
		{
			members.sort(Comparator.comparingLong(ColdBot::getId));
			// Parties form per hunting ground (BotParties.form gets ground(zone)), so they are kept per ground too: members in two areas of one
			// ground stay together. Checked against the exact area, such a party broke up and formed again on every tick, and each join reset its
			// stay, so the break its members wait for never came (FPC-508).
			final String zone = members.stream().filter(m -> ColdLife.isHunting(m.getActivity()) || ColdLife.RESTING.equals(m.getActivity())).map(ColdBot::getZone).filter(Objects::nonNull).map(_host::ground).findFirst().orElse(null);
			final int[] levels = members.stream().mapToInt(ColdBot::getLevel).toArray();
			for (ColdBot member : new ArrayList<>(members))
			{
				String reason = null;
				if (!params.enabled())
				{
					reason = "parties are off";
				}
				else if (_host.handoff().isPartied(member.getId()))
				{
					reason = "joined a player's party";
				}
				else if (!params.groupsAt(member.getLevel()))
				{
					reason = "it is below level " + params.minLevel() + ", where bots do not party with each other"; // FPC-855: formed before RealPartyMinLevel
				}
				else if (holdsCursed(member))
				{
					reason = "it bears a cursed weapon"; // picked up while hot (stock kicks it from the game party) or left over
				}
				else if (!ColdLife.isHunting(member.getActivity()) && !ColdLife.RESTING.equals(member.getActivity()))
				{
					// A rest in the field keeps its party, as a player sits down beside the others. Counted as leaving, it broke up
					// every few minutes and joined again with a new stay, so the break its town errands wait for never came (FPC-528).
					reason = "went off on its own errand (" + member.getActivity() + ((member.getGoal() == null) ? "" : (", goal " + member.getGoal())) + ")";
				}
				else if ((zone == null) || !zone.equals(_host.ground(member.getZone())))
				{
					reason = "moved on to " + member.getZone();
				}
				else
				{
					reason = BotParties.leaveReason(now, member.getPartyLeaveAt(), member.getDeaths() - member.getPartyDeathsAtJoin(), levels, null, params);
				}
				if (reason != null)
				{
					member.setParty(0L, 0L);
					member.getDecisions().add(now, null, "Left its party: " + reason);
					members.remove(member);
					changed.add(member);
				}
			}
			final int cap = members.isEmpty() ? 0 : BotParties.maxSizeFor(members.stream().mapToInt(ColdBot::getLevel).min().getAsInt(), params);
			while (members.size() > Math.max(2, cap))
			{
				// A party bigger than a party at its level holds (one formed before FPC-486): its highest members go first.
				final ColdBot extra = members.stream().max(Comparator.comparingInt(ColdBot::getLevel).thenComparingLong(ColdBot::getId)).get();
				extra.setParty(0L, 0L);
				extra.getDecisions().add(now, null, "Left its party: it is bigger than a party at its level keeps (" + cap + ")");
				members.remove(extra);
				changed.add(extra);
			}
			if ((members.size() >= 2) && members.stream().noneMatch(LivingPopulationColdResolver::swingsInParty))
			{
				// Healers and buffers alone kill nothing (ColdParty: they do not attack): they part and hunt on their own (FPC-441).
				for (ColdBot member : members)
				{
					member.setParty(0L, 0L);
					member.getDecisions().add(now, null, "Left its party: nobody in it attacks, so it hunts on alone");
					changed.add(member);
				}
				members.clear();
			}
			if (members.size() == 1)
			{
				final ColdBot last = members.get(0);
				last.setParty(0L, 0L);
				last.getDecisions().add(now, null, "Its party broke up: the others left, so it hunts on alone");
				members.clear();
				changed.add(last);
			}
		}
		final Map<String, Map<Long, Integer>> clansByZone = new HashMap<>();
		for (ColdBot bot : _host.bots())
		{
			if ((bot.getClanId() != 0L) && (bot.getZone() != null) && ColdLife.isHunting(bot.getActivity()))
			{
				clansByZone.computeIfAbsent(bot.getZone(), z -> new HashMap<>()).merge(bot.getClanId(), 1, Integer::sum);
			}
		}
		_host.setClansByZone(clansByZone);
		if (params.enabled())
		{
			final List<BotParties.Member> candidates = new ArrayList<>();
			final Map<Long, ColdBot> byId = new HashMap<>();
			final Set<Long> liveIds = new HashSet<>(); // the live bots that may group now (FPC-853)
			for (ColdBot bot : _host.bots())
			{
				// A live bot hunting on its own groups too (FPC-853): before, only cold bots formed parties, so with most bots live nobody grouped and a
				// live healer hunted alone. It groups only with live bots or into a live party (BotParties.form), and the game party forms from the rows.
				final boolean liveBot = (bot.getParty() == 0L) && _host.handoff().mayGroupLive(bot);
				final boolean free = (liveBot || (!bot.isHotLock() && ColdLife.isHunting(bot.getActivity()) && !_host.handoff().isPartied(bot.getId()) && !_host.handoff().isHot(bot.getId()))) && !holdsCursed(bot) && !_host.avoidsOwnZone(bot, now); // a cursed weapon's bearer cannot group; a bot avoiding the zone it hunts in is leaving it, not grouping there
				if (liveBot && free)
				{
					liveIds.add(bot.getId());
				}
				// A party with a live member takes cold joiners too: they are pulled hot beside it (HotColdHandoff step 4). Not a player's party: its recruiting is the player's.
				// HotPartyPulls off: a party with a live member stays closed to cold bots, as before.
				final boolean open = (bot.getParty() == 0L) || parties.getOrDefault(bot.getParty(), List.of()).stream().noneMatch(m -> _host.hotPartyPulls() ? _host.handoff().isPartied(m.getId()) : (m.isHotLock() || _host.handoff().isHot(m.getId())));
				if (open)
				{
					candidates.add(new BotParties.Member(bot.getId(), bot.getLevel(), ColdLife.holdsPartySeat(bot.getActivity()) ? _host.ground(bot.getZone()) : null, bot.getParty(), ZoneCombat.isHealer(bot.getClassId()), bot.wantsParty() || _seekers.contains(bot.getId()) || (liveBot && ZoneCombat.isSupport(bot.getClassId())), free, bot.getClanId(), swingsInParty(bot), ZoneCombat.isPartyBuffer(bot.getClassId()), liveBot || bot.isHotLock() || _host.handoff().isHot(bot.getId())));
					byId.put(bot.getId(), bot);
				}
			}
			final Set<Long> hotParties = new HashSet<>();
			for (Map.Entry<Long, List<ColdBot>> party : parties.entrySet())
			{
				if (_host.hotPartyPulls() && party.getValue().stream().anyMatch(m -> m.isHotLock() || _host.handoff().isHot(m.getId())))
				{
					hotParties.add(party.getKey());
				}
			}
			final int room = _host.handoff().liveRoom();
			final List<BotParties.Join> joins = BotParties.form(candidates, () -> _nextParty++, params, hotParties, id -> (room > 0) && _host.handoff().canGoHot(byId.get(id), now));
			for (BotParties.Join join : BotParties.capHotJoins(joins, hotParties, Math.min(BotParties.HOT_PULLS_PER_PASS, room), liveIds))
			{
				final ColdBot bot = byId.get(join.id());
				if (hotParties.contains(join.party()) && !liveIds.contains(bot.getId()))
				{
					_host.handoff().markPulled(bot.getId(), now);
					bot.getDecisions().add(now, null, "Called to a live party in " + bot.getZone() + ": a seat is open there");
					LOGGER.info("LivingPopulation: " + bot.getName() + " (" + bot.getLevel() + ") is called to live party " + join.party() + " in " + bot.getZone());
				}
				bot.setParty(join.party(), now + BotParties.rollStay(params, _host.random()));
				final List<ColdBot> party = parties.computeIfAbsent(join.party(), p -> new ArrayList<>());
				for (ColdBot mate : party)
				{
					if (mate.getParty() == join.party())
					{
						bot.getPartners().record(mate.getId(), now); // each pair counts once: the later of the two records both sides
						mate.getPartners().record(bot.getId(), now);
						partnered.add(mate);
					}
				}
				party.add(bot);
				changed.add(bot);
			}
			for (ColdBot bot : changed)
			{
				if (bot.getParty() != 0L)
				{
					final List<ColdBot> members = parties.get(bot.getParty());
					final String others = members.stream().filter(m -> m != bot).map(m -> m.getName() + " (" + m.getLevel() + ")").collect(Collectors.joining(", "));
					bot.getDecisions().add(now, null, "Joined a party in " + bot.getZone() + " with " + others + ". Shares exp and loot by party rules and stays about " + Math.max(1L, Math.round((bot.getPartyLeaveAt() - now) / 60_000.0)) + " minutes");
				}
			}
		}
		// A live bot that wants a group cannot join a cold party, so it whispers a real player next to it first, and invites on a yes.
		for (ColdBot bot : _host.bots())
		{
			if ((bot.getParty() == 0L) && _host.handoff().isHot(bot.getId()) && !_host.handoff().isPartied(bot.getId()) && !ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()) && (_host.inviteRollAt().getOrDefault(bot.getId(), 0L) <= now) && !_host.avoidsOwnZone(bot, now) && (bot.wantsParty() || (_seekers.contains(bot.getId()) && _host.crowd().claimInvite(bot.getId()))))
			{
				_host.inviteRollAt().put(bot.getId(), now + INVITE_WINDOW_MS);
				ThreadPool.execute(() -> _host.offerPartyToNearbyPlayer(bot));
			}
		}
		// Real players' rooms and waiting list entries in the party matching window get answers now and then (FPC-774).
		_host.answerPartySeekers();
		// A party formed across two areas of one ground hunts from one area (FPC-576): its cold span runs on 4.0 only with every member in the same zone
		// (coldParty), and on 2.0 it lost the members' quest kills. The others walk over to the area the party settles on.
		for (Map.Entry<Long, List<ColdBot>> party : parties.entrySet())
		{
			final List<ColdBot> members = party.getValue().stream().filter(m -> m.getParty() == party.getKey()).toList();
			if ((members.size() >= 2) && BotParties.gather(members, _host.catalog(), _host.quests(), _host.handoff()::isHot, now))
			{
				changed.addAll(members);
			}
		}
		final Map<Long, List<ColdBot>> live = new HashMap<>();
		for (Map.Entry<Long, List<ColdBot>> party : parties.entrySet())
		{
			final List<ColdBot> members = party.getValue().stream().filter(m -> m.getParty() == party.getKey()).sorted(Comparator.comparingLong(ColdBot::getId)).toList();
			if (members.size() >= 2)
			{
				live.put(party.getKey(), members);
			}
		}
		_host.setPartyMembers(live);
		_host.handoff().setParties(live);
		logSupports();
		try
		{
			OfflineRecommends.pass(_host.bots(), _host.handoff()); // cold bots recommend cold party partners with the server's own counts
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: cold recommendations failed: " + e.getMessage(), e);
		}
		changed.addAll(partnered);
		for (ColdBot bot : changed)
		{
			if (!bot.isHotLock() && !_host.handoff().isHot(bot.getId()))
			{
				bot.setUpdatedAt(now);
				_host.dao().update(bot);
			}
		}
	}

	double ratePerMinute(ZoneCombat combat, ColdBot bot, int level, double flat, long huntedMs, ColdEconomy.Params economyParams, Map<String, Integer> occupancy)
	{
		if (ColdKillOverride.on())
		{
			return ColdKillOverride.or(0.0); // test tool (ColdKillsPerMinuteOverride): the set rate replaces the model and the flat rate, manor time included
		}
		final double rate = unsownRate(combat, bot, level, flat, huntedMs, economyParams, occupancy);
		return rate * ColdLife.manorTimeShare(bot, rate, huntedMs / 60_000.0); // the seconds its sowing and harvesting take (1 without manor work)
	}

	double unsownRate(ZoneCombat combat, ColdBot bot, int level, double flat, long huntedMs, ColdEconomy.Params economyParams, Map<String, Integer> occupancy)
	{
		final double full = killsPerMinuteOf(combat, bot, level, flat, 1.0, huntedMs);
		if (!combat.knows(bot.getZone()))
		{
			return _host.ammoRate(bot, full, huntedMs, (economyParams == null) ? 1.0 : shotsPerKillOf(combat, bot, level, economyParams));
		}
		final double shots = shotFractionOf(bot, level, full, huntedMs, economyParams);
		double rate = (shots >= 1.0) ? full : killsPerMinuteOf(combat, bot, level, flat, shots, huntedMs);
		if (_host.respawnLimit() && (occupancy != null))
		{
			// The zone only supplies so many monsters a minute, and its bots share them.
			rate = Math.min(rate, combat.respawnCap(bot.getZone(), occupancy.getOrDefault(bot.getZone(), 1), _host.respawnShare()));
		}
		return _host.ammoRate(bot, rate, huntedMs, (economyParams == null) ? 1.0 : shotsPerKillOf(combat, bot, level, economyParams));
	}

	double shotsPerKillOf(ZoneCombat combat, ColdBot bot, int level, ColdEconomy.Params economyParams)
	{
		if ((combat != null) && combat.shotModel() && combat.knows(bot.getZone()))
		{
			double skills = 1.0;
			if (_host.travelConfig().skillTraining() && (bot.getSkills() != null))
			{
				skills = ZoneCombat.skillFraction(_host.skillTree(bot.getClassId()), SkillPlanner.decode(bot.getSkills()), level);
			}
			final double perKill = combat.shotsPerKill(bot.getZone(), bot.getClassId(), level, ColdLife.statsOf(bot, _host.gear(), combat), skills, _host.usesBlessed(bot));
			if (perKill > 0.0)
			{
				return perKill;
			}
		}
		return LivingSupplies.isMystic(bot.getClassId()) ? _host.travelConfig().spiritshotsPerKill() : economyParams.soulshotsPerKill();
	}

	double potionUseOf(ZoneCombat combat, ColdBot bot, int level)
	{
		if ((bot.getPartyDeathsPerHour() >= 0.0) && (bot.getPartyPotionShare() <= 0.0))
		{
			bot.setPotionRate(0.0);
			bot.setPotionUse(0.0);
			return 0.0;
		}
		final double ceiling = _host.potionCeilingOf(bot);
		if (ceiling <= 0.0)
		{
			return 0.0;
		}
		double skills = 1.0;
		if (_host.travelConfig().skillTraining() && (bot.getSkills() != null))
		{
			skills = ZoneCombat.skillFraction(_host.skillTree(bot.getClassId()), SkillPlanner.decode(bot.getSkills()), level);
		}
		final double chosen = ColdLife.weighedPotions(combat, bot, bot.getZone(), level, ColdLife.statsOf(bot, _host.gear(), combat), skills, _host.usesBlessed(bot), ceiling, _host.capToZone(combat, bot, Double.POSITIVE_INFINITY, _host.tickOccupancy())); // no potions for kills the zone's respawns cannot give
		bot.setPotionUse(chosen);
		bot.setPotionRate(chosen); // the stock it carries follows it
		return chosen;
	}

	double killsPerMinuteOf(ZoneCombat combat, ColdBot bot, int level, double flat, double shotFraction, long huntedMs)
	{
		if (!combat.knows(bot.getZone()))
		{
			return flat;
		}
		final ZoneCombat.Stats stats = ColdLife.statsOf(bot, _host.gear(), combat);
		double skills = 1.0;
		if (_host.travelConfig().skillTraining() && (bot.getSkills() != null))
		{
			skills = ZoneCombat.skillFraction(_host.skillTree(bot.getClassId()), SkillPlanner.decode(bot.getSkills()), level);
		}
		return combat.killsPerMinute(bot.getZone(), bot.getClassId(), level, stats, skills, shotFraction, _host.usesBlessed(bot), potionUseOf(combat, bot, level) * _host.potionFractionOf(combat, bot, level, huntedMs));
	}

	double shotFractionOf(ColdBot bot, int level, double fullKillsPerMinute, long huntedMs, ColdEconomy.Params economyParams)
	{
		if ((economyParams == null) || (level < economyParams.soulshotMilestoneLevel()))
		{
			return 1.0;
		}
		final double perKill = shotsPerKillOf(_host.combat(), bot, level, economyParams);
		final double perMinute = fullKillsPerMinute * Math.max(0.0, perKill);
		final double minutes = huntedMs / 60_000.0;
		if (perMinute <= 0.0)
		{
			return 1.0;
		}
		if (minutes <= 0.0)
		{
			return (bot.getSoulshots() > 0) ? 1.0 : 0.0;
		}
		return Math.max(0.0, Math.min(1.0, (bot.getSoulshots() / perMinute) / minutes));
	}

	Map<String, Integer> zoneOccupancy()
	{
		// Concurrent: a bot that picks a zone updates it at once (ColdLife), on this thread or, for a hot bot, the game's.
		final Map<String, Integer> counts = new ConcurrentHashMap<>();
		for (ColdBot bot : _host.bots())
		{
			if (bot.getZone() != null)
			{
				counts.merge(bot.getZone(), 1, Integer::sum);
			}
		}
		return counts;
	}

	DropYield.Yield zoneYield(String zoneName, int level, boolean spoiler)
	{
		final ZoneCatalog.Zone zone = (zoneName == null) ? null : _host.catalog().zone(zoneName);
		if ((zone == null) || zone.monsters().isEmpty())
		{
			return null;
		}
		final boolean gear = _host.gear() != null;
		final String key = zone.name() + '|' + level + '|' + spoiler + '|' + gear;
		final DropYield.Yield cached = _host.zoneYields().get(key);
		if (cached != null)
		{
			return cached;
		}
		final DropYield.Rates rates = dropRates();
		// With gear kept per slot, weapon and armor drops are rolled one by one (see zoneGear), so they are left out here.
		final DropYield.Items items = dropItems(gear ? _host.gear() : null);
		final List<DropYield.Yield> yields = new ArrayList<>();
		final List<Integer> weights = new ArrayList<>();
		for (ZoneCatalog.Monster monster : zone.monsters())
		{
			final NpcTemplate template = NpcData.getInstance().getTemplate(monster.npcId());
			if (template == null)
			{
				continue;
			}
			final List<DropYield.Drop> drops = deathDrops(template);
			final List<DropYield.Drop> spoils = spoiler ? spoilDrops(template) : List.of();
			yields.add(DropYield.perKill(drops, spoils, spoiler, template.getLevel(), level, rates, items));
			weights.add(monster.count());
		}
		final DropYield.Yield yield = yields.isEmpty() ? null : DropYield.average(yields, weights);
		if (yield != null)
		{
			_host.zoneYields().put(key, yield);
		}
		return yield;
	}

	Map<Integer, Double> zoneItems(String zoneName, int level, boolean spoiler)
	{
		final ZoneCatalog.Zone zone = (zoneName == null) ? null : _host.catalog().zone(zoneName);
		if ((zone == null) || zone.monsters().isEmpty())
		{
			return Map.of();
		}
		return _host.zoneItems().computeIfAbsent(zone.name() + '|' + level + '|' + spoiler, key ->
		{
			final DropYield.Rates rates = dropRates();
			final DropYield.Items items = dropItems(_host.gear()); // weapons and armor are rolled as gear, not stocked
			final Map<Integer, Double> weighted = new HashMap<>();
			double total = 0;
			for (ZoneCatalog.Monster monster : zone.monsters())
			{
				final NpcTemplate template = NpcData.getInstance().getTemplate(monster.npcId());
				if (template == null)
				{
					continue;
				}
				final int weight = Math.max(0, monster.count());
				total += weight;
				for (Map.Entry<Integer, Double> entry : DropYield.counts(deathDrops(template), spoiler ? spoilDrops(template) : List.of(), spoiler, template.getLevel(), level, rates, items).entrySet())
				{
					weighted.merge(entry.getKey(), entry.getValue() * weight, Double::sum);
				}
			}
			final Map<Integer, Double> perKill = new HashMap<>();
			if (total > 0)
			{
				for (Map.Entry<Integer, Double> entry : weighted.entrySet())
				{
					perKill.put(entry.getKey(), entry.getValue() / total);
				}
			}
			return perKill;
		});
	}

	Map<Integer, Double> zoneGear(String zoneName, int level, boolean spoiler)
	{
		final GearCatalog gear = _host.gear();
		final ZoneCatalog.Zone zone = (zoneName == null) ? null : _host.catalog().zone(zoneName);
		if ((gear == null) || (zone == null) || zone.monsters().isEmpty())
		{
			return Map.of();
		}
		return _host.zoneGear().computeIfAbsent(zone.name() + '|' + level + '|' + spoiler, key ->
		{
			final DropYield.Rates rates = dropRates();
			final DropYield.Items items = dropItems(null);
			final Map<Integer, Double> weighted = new HashMap<>();
			double total = 0;
			for (ZoneCatalog.Monster monster : zone.monsters())
			{
				final NpcTemplate template = NpcData.getInstance().getTemplate(monster.npcId());
				if (template == null)
				{
					continue;
				}
				final int weight = Math.max(0, monster.count());
				total += weight;
				for (Map.Entry<Integer, Double> entry : DropYield.chances(deathDrops(template), spoiler ? spoilDrops(template) : List.of(), spoiler, template.getLevel(), level, rates, items).entrySet())
				{
					if (gear.piece(entry.getKey()) != null)
					{
						weighted.merge(entry.getKey(), entry.getValue() * weight, Double::sum);
					}
				}
			}
			final Map<Integer, Double> chances = new HashMap<>();
			if (total > 0)
			{
				for (Map.Entry<Integer, Double> entry : weighted.entrySet())
				{
					chances.put(entry.getKey(), entry.getValue() / total);
				}
			}
			return Map.copyOf(chances);
		});
	}

	static List<DropYield.Drop> deathDrops(NpcTemplate template)
	{
		final List<DropYield.Drop> drops = new ArrayList<>();
		if (template.getDropGroups() != null)
		{
			for (DropGroupHolder group : template.getDropGroups())
			{
				for (DropHolder drop : group.getDropList())
				{
					if (drop.isDisplayOnly())
					{
						continue; // a module's listed entry: the stock roll never drops it
					}
					drops.add(new DropYield.Drop(drop.getItemId(), group.getChance(), drop.getChance(), drop.getMin(), drop.getMax()));
				}
			}
		}
		if (template.getDropList() != null)
		{
			for (DropHolder drop : template.getDropList())
			{
				if (drop.isDisplayOnly())
				{
					continue;
				}
				drops.add(new DropYield.Drop(drop.getItemId(), 100, drop.getChance(), drop.getMin(), drop.getMax()));
			}
		}
		return drops;
	}

	static List<DropYield.Drop> spoilDrops(NpcTemplate template)
	{
		final List<DropYield.Drop> spoils = new ArrayList<>();
		if (template.getSpoilList() != null)
		{
			for (DropHolder drop : template.getSpoilList())
			{
				if (drop.isDisplayOnly())
				{
					continue;
				}
				spoils.add(new DropYield.Drop(drop.getItemId(), 100, drop.getChance(), drop.getMin(), drop.getMax()));
			}
		}
		return spoils;
	}

	void convertGear(ColdBot bot, List<DecisionLog.Event> events)
	{
		final GearCatalog gear = _host.gear();
		final int step = _host.config().gearTierLevelStep();
		final int tier = bot.getGearTier();
		final Map<LivingGear.Slot, Integer> set;
		final String what;
		if ((tier <= 0) || (step <= 0))
		{
			set = gear.starter(bot.getClassId());
			what = "its starter gear";
		}
		else
		{
			final int grade = LivingSupplies.gradeFor(Math.min(bot.getLevel(), tier * step));
			final LivingGear.Fit fit = ColdLife.classFit(gear, bot.getClassId(), bot.getId(), bot.getLevel()); // its own fit (a tank's sword or blunt roll, a dual-sword line)
			set = new java.util.EnumMap<>(gear.kit(fit, grade, ColdLife.wearerOf(bot, fit)));
			if (set.isEmpty())
			{
				return; // the item data is not ready yet: try again next time
			}
			// From level 40 a bot wears the shadow copy of a C or B weapon (main's shadow weapon rule), so a converted row does too.
			final Integer weapon = set.get(LivingGear.Slot.WEAPON);
			final LivingGear.Piece piece = (weapon == null) ? null : gear.piece(weapon);
			if ((piece != null) && !piece.shadow() && (bot.getLevel() >= LivingGear.SHADOW_FROM_LEVEL) && ((piece.grade() == 2) || (piece.grade() == 3)))
			{
				final int shadow = gear.shadowCopy(weapon);
				if (shadow > 0)
				{
					set.put(LivingGear.Slot.WEAPON, shadow);
				}
				// shortcut: a weapon no merchant sells a shadow copy of stays normal; upgrade by picking the best shadow weapon of the grade instead
			}
			what = "a full " + LivingGear.gradeName(grade) + " set for its gear tier " + tier;
		}
		ColdLife.setGear(bot, set, gear);
		events.add(new DecisionLog.Event(null, "Now keeps its gear piece by piece. Wears " + what + ": " + _host.gearNames(set)));
	}

	double spRatio(String zoneName)
	{
		final String key = (zoneName == null) ? "" : zoneName;
		final Double cached = _host.spRatios().get(key);
		if (cached != null)
		{
			return cached;
		}
		final List<ZoneCatalog.Monster> monsters = new ArrayList<>();
		final ZoneCatalog.Zone zone = (zoneName == null) ? null : _host.catalog().zone(zoneName);
		if ((zone != null) && !zone.monsters().isEmpty())
		{
			monsters.addAll(zone.monsters());
		}
		else
		{
			for (ZoneCatalog.Zone any : _host.catalog().zones())
			{
				monsters.addAll(any.monsters());
			}
		}
		double sp = 0;
		double exp = 0;
		for (ZoneCatalog.Monster monster : monsters)
		{
			final NpcTemplate template = NpcData.getInstance().getTemplate(monster.npcId());
			if (template != null)
			{
				sp += template.getSP() * monster.count();
				exp += template.getExp() * monster.count();
			}
		}
		final double ratio = (exp <= 0) ? 0.0 : ((sp / exp) * (Math.max(0.0, RatesConfig.RATE_SP) / Math.max(0.01, RatesConfig.RATE_XP)));
		_host.spRatios().put(key, ratio);
		return ratio;
	}

	/** The server's drop rates and rules from Rates.ini, as the cold income reads them (independent group rolls: no death drop cap, as on the server). */
	static DropYield.Rates dropRates()
	{
		return new DropYield.Rates(RatesConfig.RATE_DEATH_DROP_CHANCE_MULTIPLIER, RatesConfig.RATE_DEATH_DROP_AMOUNT_MULTIPLIER, RatesConfig.RATE_SPOIL_DROP_CHANCE_MULTIPLIER, RatesConfig.RATE_SPOIL_DROP_AMOUNT_MULTIPLIER, (RatesConfig.RATE_DROP_CHANCE_BY_ID == null) ? Map.of() : RatesConfig.RATE_DROP_CHANCE_BY_ID, (RatesConfig.RATE_DROP_AMOUNT_BY_ID == null) ? Map.of() : RatesConfig.RATE_DROP_AMOUNT_BY_ID, RatesConfig.DROP_GROUP_INDEPENDENT_ROLLS ? 0 : RatesConfig.DROP_MAX_OCCURRENCES_NORMAL, new DropYield.Gap(RatesConfig.DROP_ADENA_MIN_LEVEL_DIFFERENCE, RatesConfig.DROP_ADENA_MAX_LEVEL_DIFFERENCE, RatesConfig.DROP_ADENA_MIN_LEVEL_GAP_CHANCE), new DropYield.Gap(RatesConfig.DROP_ITEM_MIN_LEVEL_DIFFERENCE, RatesConfig.DROP_ITEM_MAX_LEVEL_DIFFERENCE, RatesConfig.DROP_ITEM_MIN_LEVEL_GAP_CHANCE), (RatesConfig.RATE_SPOIL_AMOUNT_BY_ID == null) ? Map.of() : RatesConfig.RATE_SPOIL_AMOUNT_BY_ID);
	}

	static DropYield.Items dropItems(GearCatalog gear)
	{
		return new DropYield.Items()
		{
			@Override
			public long sellPrice(int itemId)
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				if ((item == null) || item.isQuestItem() || !item.isSellable() || ((gear != null) && (gear.piece(itemId) != null)))
				{
					return 0L;
				}
				return Math.max(0L, item.getReferencePrice() / 2L);
			}

			@Override
			public boolean herb(int itemId)
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				return (item != null) && item.hasExImmediateEffect();
			}

			@Override
			public boolean carried(int itemId)
			{
				// A real drop no shop pays for (Blood Mark and the like) is still kept in the bag; quest items, herbs and gear are not.
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				return (item != null) && !item.isQuestItem() && !item.hasExImmediateEffect() && ((gear == null) || (gear.piece(itemId) == null));
			}

			@Override
			public boolean neverDrops(int itemId)
			{
				return DropRules.excluded(itemId);
			}

			@Override
			public boolean single(int itemId)
			{
				return DropRules.single(itemId); // a non-stacking item or a recipe, with DropAmountStackableOnly on
			}
		};
	}

	void tendColdPet(ColdBot bot, int[] pet, double ownerShare, double expScale, ColdLoop.Result result, List<DecisionLog.Event> events)
	{
		final org.l2jmobius.gameserver.data.holders.PetData data = org.l2jmobius.gameserver.data.xml.PetDataTable.getInstance().getPetDataByItemId(pet[0]);
		final long[] state = petState(bot);
		if ((data == null) || (state == null))
		{
			return;
		}
		int level = (int) state[0];
		// The kills' experience as the owner's own is scaled (the director and named bots' bonus), and PetXpRate as Pet.addExpAndSp applies it.
		// shortcut: an owner_exp_taken of 0 would give the pet everything, but the owner's share then reads 0, so the pet gets nothing; no pet data has 0.
		long exp = state[1] + ((ownerShare > 0) ? Math.round(((result.exp() * expScale * (1 - ownerShare)) / ownerShare) * org.l2jmobius.gameserver.config.RatesConfig.PET_XP_RATE) : 0L);
		final int maxLevel = Math.min(data.getMaxLevel(), org.l2jmobius.gameserver.data.xml.ExperienceData.getInstance().getMaxPetLevel() - 1); // PetStat.addLevel stops below the table's top
		while ((level < maxLevel) && (data.getPetLevelData(level + 1) != null) && (exp >= data.getPetLevelData(level + 1).getPetMaxExp()))
		{
			level++;
		}
		if ((level >= maxLevel) && (data.getPetLevelData(level + 1) != null))
		{
			exp = Math.min(exp, data.getPetLevelData(level + 1).getPetMaxExp() - 1);
		}
		if (level > state[0])
		{
			events.add(new DecisionLog.Event(null, "Its pet reached level " + level));
		}
		bot.setPet(level + ":" + exp);
		// shortcut: food is checked at the span's start only, so a span that runs out keeps the pet out to its end; upgrade by cutting its exp share at the point the food ran out.
		final long[] food = org.l2jmobius.gameserver.managers.PhantomManager.petFood(pet[0], pet[1]);
		if (food != null)
		{
			final double feed = ((result.fightMs() * (double) food[2]) + ((result.restMs() + result.walkMs() + result.searchMs()) * (double) food[3])) / 10_000.0;
			final double eaten = feed / food[1];
			final long whole = (long) eaten + ((_host.random().nextDouble() < (eaten - (long) eaten)) ? 1 : 0);
			final long have = bot.getItems().held().getOrDefault((int) food[0], 0L);
			if (Math.min(have, whole) > 0)
			{
				bot.getItems().remove((int) food[0], Math.min(have, whole));
			}
		}
	}

	static Map<Integer, Long> coldReagents(ColdBot bot)
	{
		return LivingPopulationRaidRuntime.coldReagents(bot);
	}

	Map<Integer, Double> reagentProbe(ColdBot bot, ZoneCatalog.Zone zone, double kills, long huntedMs, java.util.Set<Integer> have)
	{
		if ((kills <= 0) || (huntedMs <= 0) || (zone == null))
		{
			return Map.of();
		}
		final Map<Integer, Long> missing = new TreeMap<>();
		final Map<Integer, Long> carriedReagents = coldReagents(bot);
		synchronized (ColdBody.class)
		{
			final ColdMatchup own = _host.coldTable(bot);
			if (own == null)
			{
				return Map.of();
			}
			for (org.l2jmobius.gameserver.model.skill.Skill skill : own.body().getAllSkills())
			{
				final int item = skill.getItemConsumeId();
				if (!skill.isPassive() && (item > 0) && (skill.getItemConsumeCount() > 0) && org.l2jmobius.gameserver.managers.PhantomManager.reagentItems().contains(item) && !have.contains(item) && !carriedReagents.containsKey(item))
				{
					missing.merge(item, (long) skill.getItemConsumeCount(), Math::max);
				}
			}
			if (missing.isEmpty())
			{
				return Map.of();
			}
			final Map<Integer, Long> probe = new TreeMap<>(carriedReagents);
			missing.forEach((item, count) -> probe.put(item, Long.valueOf(Integer.MAX_VALUE))); // plenty: only whether it is cast matters
			final ColdMatchup table = _host.coldTable(bot, probe);
			if (table == null)
			{
				return Map.of();
			}
			final ColdGround.Shape shape = ColdGround.of(zone);
			final Map<Integer, Double> perKill = new TreeMap<>();
			double weight = 0;
			for (ColdGround.Type type : shape.types())
			{
				final ColdMatchup.Row row = table.row(type.npcId());
				if ((row == null) || row.full().stalemate())
				{
					continue;
				}
				weight += type.count();
				for (Map.Entry<Integer, Integer> cast : row.full().casts().entrySet())
				{
					final org.l2jmobius.gameserver.model.skill.Skill skill = table.body().getKnownSkill(cast.getKey());
					if ((skill != null) && missing.containsKey(skill.getItemConsumeId()))
					{
						perKill.merge(skill.getItemConsumeId(), (double) type.count() * cast.getValue() * skill.getItemConsumeCount(), Double::sum);
					}
				}
			}
			if (weight <= 0)
			{
				return Map.of();
			}
			final double killsPerHour = kills / (huntedMs / 3_600_000.0);
			final Map<Integer, Double> out = new TreeMap<>();
			final double w = weight;
			perKill.forEach((item, sum) -> out.put(item, (sum / w) * killsPerHour));
			return out;
		}
	}

	double[] judgeFour(ColdBot bot, ZoneCatalog.Zone zone, int others, double lossPerDeath)
	{
		final java.util.function.IntToDoubleFunction money = killMoney(bot);
		synchronized (ColdBody.class)
		{
			final ColdMatchup table = _host.coldTable(bot);
			final ColdJudge.Verdict verdict = (table == null) ? null : ColdJudge.verdict(table, zone, bot.getLevel(), others, lossPerDeath, money);
			final ColdJudge.Worth worth = (verdict == null) ? null : verdict.worth(); // the zone played its best way (packs or single)
			// A zone with monsters of which it can fight none (a buffer that wins against nothing at its level) is worth 0, not NaN: NaN reads as "cannot
			// judge", and with every zone NaN the chooser neither retreats to a zone below that it can fight (retreatIfLosing) nor drops the others.
			if ((worth == null) && (table != null) && (ColdGround.of(zone).total() > 0))
			{
				return new double[]
				{
					0,
					0,
					0
				};
			}
			return (worth == null) ? new double[]
			{
				Double.NaN,
				0,
				0
			} : new double[]
			{
				worth.score(),
				worth.kills(),
				worth.moneyScore()
			};
		}
	}

	java.util.function.IntToDoubleFunction killMoney(ColdBot bot)
	{
		final int level = bot.getLevel();
		final boolean spoiler = LivingSupplies.isSpoiler(bot.getClassId());
		if (!_host.travelConfig().dropIncome())
		{
			return npcId -> 0.0;
		}
		final boolean member = ColdLife.isMemberNow(bot);
		final boolean priced = _host.storage() != null; // swept items priced by the town stock once it is loaded
		return npcId -> _host.killMoney().computeIfAbsent(npcId + "|" + level + '|' + spoiler + '|' + member + '|' + (_host.gear() != null) + '|' + priced, key ->
		{
			final NpcTemplate template = NpcData.getInstance().getTemplate(npcId);
			if (template == null)
			{
				return 0.0;
			}
			final DropYield.Items vendor = dropItems(_host.gear());
			final ColdLife.Storage storage = _host.storage();
			final DropYield.Items plain = (storage == null) ? vendor : new DropYield.Items()
			{
				@Override
				public long sellPrice(int itemId)
				{
					return vendor.sellPrice(itemId);
				}

				@Override
				public long spoilPrice(int itemId)
				{
					// What the bot is paid for a swept item: the town trader's price, or the market price when hunters list their
					// own loot and are paid as it sells; never below what a vendor gives.
					final long base = vendor.sellPrice(itemId);
					if (base <= 0L)
					{
						return base;
					}
					final long paid = storage.huntersOwnLoot() ? storage.stockPrice(itemId) : storage.traderPrice(itemId);
					return Math.max(base, paid);
				}

				@Override
				public boolean herb(int itemId)
				{
					return vendor.herb(itemId);
				}

				@Override
				public boolean carried(int itemId)
				{
					return vendor.carried(itemId);
				}

				@Override
				public boolean neverDrops(int itemId)
				{
					return vendor.neverDrops(itemId);
				}

				@Override
				public boolean single(int itemId)
				{
					return vendor.single(itemId);
				}
			};
			final ItemTemplate ancient = ItemData.getInstance().getTemplate(SevenSignsRules.ANCIENT_ADENA);
			final long ancientPrice = (ancient == null) ? 0L : ancient.getReferencePrice();
			final DropYield.Items items = !member ? plain : new DropYield.Items()
			{
				@Override
				public long sellPrice(int itemId)
				{
					final long stone = SevenSignsRules.stoneSalePrice(itemId, ancientPrice);
					return (stone >= 0L) ? stone : plain.sellPrice(itemId);
				}

				@Override
				public long spoilPrice(int itemId)
				{
					return plain.spoilPrice(itemId);
				}

				@Override
				public boolean herb(int itemId)
				{
					return plain.herb(itemId);
				}

				@Override
				public boolean carried(int itemId)
				{
					return plain.carried(itemId);
				}

				@Override
				public boolean neverDrops(int itemId)
				{
					return plain.neverDrops(itemId);
				}

				@Override
				public boolean single(int itemId)
				{
					return plain.single(itemId);
				}
			};
			final DropYield.Yield yield = DropYield.perKill(deathDrops(template), spoiler ? spoilDrops(template) : List.of(), spoiler, template.getLevel(), level, dropRates(), items);
			return yield.adena() + yield.loot();
		});
	}

	List<ColdBot> coldParty(ColdBot bot)
	{
		final List<ColdBot> members = (bot.getParty() == 0L) ? null : _host.partyMembers().get(bot.getParty());
		if ((members == null) || (members.size() < 2) || !members.contains(bot) || !ColdLife.isHunting(bot.getActivity()) || (_host.catalog().zone(bot.getZone()) == null))
		{
			return null;
		}
		final List<ColdBot> out = new ArrayList<>();
		out.add(bot);
		for (ColdBot member : members)
		{
			if (member == bot)
			{
				continue;
			}
			if (member.isHotLock() || _host.handoff().isHot(member.getId()) || !ColdLife.isHunting(member.getActivity()) || !java.util.Objects.equals(member.getZone(), bot.getZone()))
			{
				return null;
			}
			out.add(member);
		}
		return out;
	}

	List<ColdParty.Member> coldPartyGoing(List<ColdBot> members, PartyStart starts, ColdSide[] sides, Player[] bodies)
	{
		// The buffs each member gives the others, read from its own body.
		final List<List<org.l2jmobius.gameserver.model.skill.Skill>> gives = new ArrayList<>();
		for (ColdBot member : members)
		{
			final ColdMatchup plain = _host.coldTable(member);
			gives.add((plain == null) ? List.of() : ColdParty.buffsOf(plain.body()));
		}
		final List<ColdParty.Member> going = new ArrayList<>();
		for (int i = 0; i < members.size(); i++)
		{
			final ColdBot member = members.get(i);
			final Map<Object, org.l2jmobius.gameserver.model.skill.Skill> given = new HashMap<>();
			for (int j = 0; j < members.size(); j++)
			{
				for (org.l2jmobius.gameserver.model.skill.Skill skill : gives.get(j))
				{
					// A buff for one member goes on the others; a party buff on everyone, its giver too.
					if ((j != i) || (skill.getTargetType() == org.l2jmobius.gameserver.model.skill.targets.TargetType.PARTY))
					{
						given.merge(skill.getAbnormalType(), skill, (a, b) -> (b.getAbnormalLevel() > a.getAbnormalLevel()) ? b : a);
					}
				}
			}
			final List<org.l2jmobius.gameserver.model.skill.Skill> buffsOn = new ArrayList<>(given.values());
			final ColdMatchup table = _host.coldTable(member, coldReagents(member), buffsOn);
			if (table == null)
			{
				return List.of();
			}
			// One round of its buffs on the others: a buff for one member is cast on each, a party buff once.
			double buffMp = 0;
			long buffMs = 0;
			long every = Long.MAX_VALUE;
			for (org.l2jmobius.gameserver.model.skill.Skill skill : gives.get(i))
			{
				final int casts = (skill.getTargetType() == org.l2jmobius.gameserver.model.skill.targets.TargetType.PARTY) ? 1 : (members.size() - 1);
				buffMp += casts * org.l2jmobius.gameserver.managers.PhantomCombatActions.mpCost(table.body(), skill);
				buffMs += casts * ColdRotation.castMs(table.body(), skill);
				every = Math.min(every, skill.getAbnormalTime() * 1000L);
			}
			final org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass playerClass = org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass.getPlayerClass(member.getClassId());
			final boolean support = (playerClass != null) && org.l2jmobius.gameserver.managers.PhantomManager.roleForClass(playerClass).isSupport();
			sides[i] = coldSide(member, table.body());
			bodies[i] = table.body();
			going.add(new ColdParty.Member(table, starts.of(member, table, sides[i]), member.getClassId(), support, buffMp, buffMs, (every == Long.MAX_VALUE) ? 0 : every, () -> unshot(() -> _host.coldTable(member, coldReagents(member), buffsOn))));
		}
		return going;
	}

	double hotExpMultiplier(Player player)
	{
		final long id = PhantomManager.getInstance().livingBotIdOf(player);
		final ColdBot bot = (id > 0) ? _host.botById(id) : null;
		if (bot == null)
		{
			return 1.0;
		}
		final int level = player.getLevel();
		return PopulationDirector.pressure(level, _host.targetLevel(), _host.config().directorParams()) * ColdSeedPlan.expBonus(bot.getName(), level, _host.topLevel());
	}

	java.util.Set<Integer> questPrefer(ColdBot bot)
	{
		final ColdQuest.Data quests = _host.quests();
		if (quests == null)
		{
			return java.util.Set.of();
		}
		final ColdQuest.Task task = (bot.getQuestSkipAt() > 0L) ? null : ColdQuest.current(quests, ColdLife.questState(bot, quests)); // its class quest, or its pet quest (none while a stalled one runs on the timer, FPC-434)
		return ((task != null) && task.hunt() && (task.ground() != null) && !ColdLife.questOnSpot(task, _host.catalog())) ? task.ground().counts().keySet() : java.util.Set.of();
	}
}
