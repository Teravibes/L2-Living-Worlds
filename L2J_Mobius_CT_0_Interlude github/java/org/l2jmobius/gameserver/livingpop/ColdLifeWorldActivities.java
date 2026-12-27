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

import static org.l2jmobius.gameserver.livingpop.ColdLife.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Zone;

/** The world activity half of {@link ColdLife}: manor, Seven Signs, the festival, Mammon, fishing, raids, deaths, private stores and time off. Bodies moved unchanged; state stays in ColdLife. */
final class ColdLifeWorldActivities
{
	private ColdLifeWorldActivities()
	{
	}

	/**
	 * Whether a bot spends this off-hours window logged off: rolled once a window, from its id and the window, so it stays the same for the whole window and
	 * across restarts.
	 * @param botId the bot
	 * @param now the time (LivingClock)
	 * @return whether its current off-hours (if any) are spent logged off
	 */
	static boolean logsOff(long botId, long now)
	{
		if ((_downtimeShare <= 0) || (_downtimeMs <= 0L) || (_downtimeLogoutPercent <= 0))
		{
			return false;
		}
		final long cycle = Math.max(_downtimeMs + 1, Math.round(_downtimeMs / _downtimeShare));
		final long phase = Math.floorMod((botId + 7) * 0x9E3779B97F4A7C15L, cycle);
		final long window = Math.floorDiv(now + phase, cycle);
		final long roll = Math.floorMod(((botId * 31L) + window) * 0xBF58476D1CE4E5B9L >>> 17, 100L);
		return roll < _downtimeLogoutPercent;
	}

	/**
	 * FPC-389: a bot sitting out its off-hours logged off (AFK in town in a window {@link #logsOff} picked): it is out of the world, so no player sees it go
	 * live and the clan window shows it offline.
	 * @param bot the bot
	 * @param now the time (LivingClock)
	 * @return whether it is logged off now
	 */
	public static boolean loggedOff(ColdBot bot, long now)
	{
		return AFK.equals(bot.getActivity()) && (bot.getParty() == 0L) && (offDutyUntil(bot, now) > now) && logsOff(bot.getId(), now);
	}

	/**
	 * As {@link #offDutyUntil(long, long)}, but a bot takes no off-hours until it has played as long as one stretch of them since
	 * it was born (FPC-470): off-hours are set by the bot's id, so a bot born inside its window otherwise went to town and logged
	 * off at level 1 for about DowntimeHours before its first kill.
	 * @param bot the bot
	 * @param now the time (LivingClock)
	 * @return when its current off-hours end, or 0 when it is on duty
	 */
	public static long offDutyUntil(ColdBot bot, long now)
	{
		if ((bot.getCreatedAt() > 0L) && ((now - bot.getCreatedAt()) < _downtimeMs))
		{
			return 0L;
		}
		return offDutyUntil(bot.getId(), now);
	}

	/**
	 * @param botId the bot
	 * @param now the time (LivingClock)
	 * @return when its current off-hours end, or 0 when it is on duty
	 */
	public static long offDutyUntil(long botId, long now)
	{
		if ((_downtimeShare <= 0) || (_downtimeMs <= 0L))
		{
			return 0L;
		}
		final long cycle = Math.max(_downtimeMs + 1, Math.round(_downtimeMs / _downtimeShare));
		final long phase = Math.floorMod((botId + 7) * 0x9E3779B97F4A7C15L, cycle); // spread over the cycle by id
		final long into = Math.floorMod(now + phase, cycle);
		return (into < _downtimeMs) ? (now + (_downtimeMs - into)) : 0L;
	}

	/**
	 * A bearer of Zariche or Akamanah lives in the field: it goes to town only for an errand it needs (supplies, gear, its class), takes no
	 * off-hours or AFK break there and leaves as soon as its errands are done (Nick, 2026-11-12). It hunts players and bots while hot (PhantomManager).
	 * @param bot the bot
	 * @return whether it bears one
	 */
	static boolean bearsCursed(ColdBot bot)
	{
		return _cursedBearer.test(bot);
	}

	/**
	 * A bot AFK or resting in town opens a private store: it SELLS the surplus its bag holds (what the trader would not take at
	 * its visit), or, with nothing to sell and its shots short while the shot shelf is empty, BUYS shots. The store closes, with
	 * the unsold items back in its bag, as soon as it is no longer idle in town, so no item is listed twice or lost.
	 */
	static void tendStore(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final Storage storage = context.storage();
		if ((storage == null) || !_privateStores)
		{
			return;
		}
		final String activity = bot.getActivity();
		final Town town = context.catalog().town(bot.getTown());
		final boolean crafter = isCrafter(bot.getClassId());
		final boolean idle = (town != null) && (bot.getParty() == 0L) && (!crafter || (bot.isHotLock() && !isMerchant(bot))) && (AFK.equals(activity) || RESTING.equals(activity)); // a crafter's stock under its id is its own trade: it opens a manufacture store instead (hot only; Sateya has her own trade)
		if (storage.storeOpen(bot))
		{
			if (idle && !storage.storeStale(bot))
			{
				return;
			}
			closeStore(bot, storage, events);
		}
		if (!idle)
		{
			return;
		}
		if (now < _storeRetryAt.getOrDefault(bot.getId(), 0L))
		{
			return;
		}
		if (crafter)
		{
			if (_manufactureStores)
			{
				tendWorkshop(bot, now, context, storage, events);
			}
			return;
		}
		final boolean bought = buyIdleShots(bot, town, context, events);
		final Map<Integer, Long> keep = keep(bot, context);
		final BotItems.Market market = storage.market(bot, town.name());
		final List<BotStores.Line> sell = BotStores.sellLines(bot.getItems().held(), keep, storage::usedPrice, itemId -> (market != null) && !market.vendorOnly(itemId), BotStores.MAX_LINES);
		final List<BotStores.Line> buy = (!sell.isEmpty() || !bot.isHotLock()) ? List.of() : shotBuyLine(bot, context);
		if (sell.isEmpty() && buy.isEmpty())
		{
			if (!bought)
			{
				_storeRetryAt.put(bot.getId(), now + STORE_RETRY_MS); // nothing to list or buy: it looks again in a minute, not on every step
			}
			return;
		}
		for (BotStores.Line line : sell)
		{
			bot.getItems().remove(line.itemId(), line.count());
		}
		_storeRetryAt.remove(bot.getId());
		if (!storage.openStore(bot, town.name(), sell, buy))
		{
			sell.forEach(line -> bot.getItems().takeIn(line.itemId(), line.count()));
			return;
		}
		events.add(new DecisionLog.Event(null, sell.isEmpty() ? ("Opened a private store in " + town.name() + " to buy " + DecisionLog.num(buy.get(0).count()) + " shots at " + DecisionLog.num(buy.get(0).price()) + " each")
			: ("Opened a private store in " + town.name() + " selling " + describe(sell.stream().collect(java.util.stream.Collectors.toMap(BotStores.Line::itemId, BotStores.Line::count)), storage))));
	}

	/** Holds a bot's next store attempt back by the retry delay (a hot store that could not open, so it is not restaged every step). */
	static void deferStore(ColdBot bot, long now)
	{
		_storeRetryAt.put(bot.getId(), now + STORE_RETRY_MS);
	}

	/** Closes a bot's store and puts what is left of its goods back in its bag. */
	static void closeStore(ColdBot bot, Storage storage, List<DecisionLog.Event> events)
	{
		final Map<Integer, Long> back = storage.closeStore(bot);
		back.forEach((itemId, count) -> bot.getItems().takeIn(itemId, count));
		events.add(new DecisionLog.Event(null, back.isEmpty() ? "Closed its private store" : ("Closed its private store with " + describe(back, storage) + " unsold, back in its bag")));
	}

	/**
	 * Called when a cold bot goes hot, before the live character takes over: a cold listing in the town stock comes back to its
	 * bag, so the items are not offered twice.
	 */
	static void recallStore(ColdBot bot, Context context)
	{
		final Storage storage = context.storage();
		if ((storage != null) && storage.storeOpen(bot) && storage.storeStale(bot))
		{
			closeStore(bot, storage, new ArrayList<>());
		}
	}

	/** @return whether a cold bot has a tamed beast's buffs now: it holds Golden Spice and hunts a Beast Farm ground (a hot bot has its real beast) */
	public static boolean beastFed(ColdBot bot, ZoneCatalog catalog)
	{
		return BeastFeeding.enabled() && !bot.isHotLock() && (bot.getItems().held().getOrDefault(BeastFeeding.GOLDEN_SPICE, 0L) > 0L) && huntsBeastFarm(bot, catalog);
	}

	/**
	 * A cold bot hunting a Beast Farm ground feeds its tamed beast the spices it bought: an hour of a beast eats {@link BeastFeeding#spicesPerBeastHour}. A hot bot's
	 * spices are eaten by the real beasts (PhantomManager.tendBeastFeed), so only a cold one is charged here.
	 * The beast's buffs reach its 4.0 body through LivingPopulationManager.withBeastBuffs.
	 */
	static void feedColdBeast(ColdBot bot, long elapsedMs, Context context)
	{
		final long held = bot.getItems().held().getOrDefault(BeastFeeding.GOLDEN_SPICE, 0L);
		if (!BeastFeeding.enabled() || bot.isHotLock() || (held <= 0L) || (elapsedMs <= 0L) || !huntsBeastFarm(bot, context.catalog()))
		{
			return;
		}
		final double expected = (elapsedMs / 3_600_000.0) * BeastFeeding.spicesPerBeastHour(BeastFeeding.TAMED_MINUTES);
		long eaten = (long) Math.floor(expected);
		if (context.random().nextDouble() < (expected - eaten))
		{
			eaten++;
		}
		bot.getItems().remove(BeastFeeding.GOLDEN_SPICE, Math.min(held, eaten));
	}

	/**
	 * Rolls whether this span of hunting went wrong. A dead bot loses experience, goes back to the nearest town to recover
	 * and then runs its errands like any visit (selling loot and restocking), and after its second death in a zone within
	 * the avoidance window it stays away from that zone for a while.
	 * @return whether it died
	 */
	static boolean dies(ColdBot bot, Zone zone, long now, long elapsedMs, Context context, List<DecisionLog.Event> events)
	{
		final ColdRisk.Params risk = context.risk();
		final GearShop shop = context.gear();
		// Gear behind its level: tiers not bought yet, or with gear kept per slot, grades its weapon or chest armor lag.
		final int gearHave = (shop == null) ? bot.getGearTier() : 0;
		final int gearWant = (shop == null) ? SupplyPlanner.tierCeiling(bot.getLevel(), context.supply()) : LivingGear.behind(gearOf(bot), bot.getLevel(), shop.items());
		final ZoneCombat combat = context.combat();
		// The HP model's deaths an hour, in the party or alone, are the answer as they are; without rest data for the zone the old factor times the base rate applies.
		final boolean zoned = (combat != null) && combat.knows(zone.name());
		final double modelRate = (bot.getPartyDeathsPerHour() >= 0.0) ? bot.getPartyDeathsPerHour() : ((bot.getPartyDeathFactor() <= 0.0) && zoned) ? combat.deathsPerHour(zone.name(), bot.getClassId(), bot.getLevel(), statsOf(bot, shop, combat)) : -1.0;
		final double zoneFactor = (bot.getPartyDeathFactor() > 0.0) ? bot.getPartyDeathFactor() : zoned ? combat.deathFactor(zone.name(), bot.getClassId(), bot.getLevel(), statsOf(bot, shop, combat)) : 0.0;
		final ColdRisk.Danger danger = (modelRate >= 0.0) ? ColdRisk.fromRate(modelRate, bot.getPotions()) : ColdRisk.danger(risk, bot.getLevel(), zone.minLevel(), zone.maxLevel(), bot.getPotions(), gearHave, gearWant, bot.getClassId(), zoneFactor);
		if (context.random().nextDouble() >= ColdRisk.deathChance(danger.deathsPerHour(), elapsedMs))
		{
			return false;
		}
		return died(bot, zone, now, context, events, danger.reasons().isEmpty() ? "" : (" (" + String.join(", ", danger.reasons()) + ")"));
	}

	/**
	 * A bot died hunting (2.0's roll above, or cold sim 4.0's fight loop): it loses experience, goes back to the nearest town to
	 * recover and then runs its errands like any visit, and after its second death in a zone within the avoidance window it
	 * stays away from that zone for a while.
	 * @param why the reason shown in its decision log ("" for none)
	 * @return whether the death was carried out (false only without a town to go back to)
	 */
	public static boolean died(ColdBot bot, Zone zone, long now, Context context, List<DecisionLog.Event> events, String why)
	{
		final ColdRisk.Params risk = context.risk();
		final Town town = townFor(bot, zone, context.catalog());
		if (town == null)
		{
			return false;
		}

		final long lost = deathExpLoss(bot, context);
		bot.setExpIntoLevel(bot.getExpIntoLevel() - lost);
		bot.setDeaths(bot.getDeaths() + 1);
		bot.setMoveTarget(null);
		bot.setNewbieBuff(0L, 0); // buffs do not survive a death
		final ColdRisk.State after = ColdRisk.died(bot.getRisk(), zone.ground(), now, risk);
		final boolean avoidsNow = after.avoids(zone.name(), zone.ground(), now) && !bot.getRisk().avoids(zone.name(), zone.ground(), now);
		bot.setRisk(after);

		events.add(new DecisionLog.Event(null, "Died in " + zone.name() + why + " and lost " + DecisionLog.num(lost) + " exp. Went back to " + town.name() + " to recover" + ((avoidsNow || newbieGrounds(bot, zone.name(), context)) ? "" : (". Wary of " + zone.name() + " now: picks another zone that fits if there is one"))));
		if (avoidsNow)
		{
			events.add(new DecisionLog.Event(null, "Died twice in " + zone.ground() + ": stays away from it for " + minutes(risk.avoidMs()) + " and picks easier zones meanwhile"));
		}
		moveTo(bot, town.arrival());
		bot.setTown(town.name());
		bot.setActivity(DEAD);
		bot.setLeg(TravelLeg.stay(town.arrival(), now, ClanHooks.recoverMs(bot, town.name(), risk.recoverMs())));
		return true;
	}

	/**
	 * A raid party wiped and tries again: the bot dies and loses experience as for any death, but stays with the party (it runs back to the boss).
	 */
	/**
	 * Whether a bot would go into a raid with potions: it has them, or a stop at the grocer (with its loot sold first) would
	 * leave it with enough. A bot that is out of potions and too poor to buy any would only die in the fight, so the raid
	 * director leaves it hunting. (Its other needs, such as gear, do not matter for a raid.)
	 * @param bot the bot
	 * @param context the shared context
	 * @return whether it can be ready for a raid
	 */
	public static boolean canSupplyForRaid(ColdBot bot, Context context)
	{
		final SupplyPlanner.Params supply = supplyFor(bot, context);
		if (!SupplyPlanner.potionsLow(bot.getPotions(), supply))
		{
			return true;
		}
		final SupplyPlanner.Prices listed = pricesFor(bot, context);
		final SupplyPlanner.Prices prices = new SupplyPlanner.Prices(listed.potion(), gradedShots(bot, context) ? NO_GROCER_SHOTS : listed.soulshot(), listed.escape(), NO_GROCER_SHOTS);
		final long adena = purse(bot, context);
		final SupplyPlanner.Purchase bought = SupplyPlanner.shop(bot.getLevel(), adena, bot.getEscapes(), bot.getPotions(), bot.getSoulshots(), bot.getGearTier(), bot.isRewardClaimed(), prices, supply);
		return !SupplyPlanner.potionsLow(bot.getPotions() + bought.potions(), supply);
	}

	/**
	 * A bot picked for a raid stops at the nearest grocer first and stocks up on what the fight uses: it sells its loot, then
	 * buys potions, soulshots and scrolls up to its usual stock with what it can spend. It buys no gear (that waits for its
	 * next town visit) and no D or better shots (those come only from the Merchant's shops).
	 * @param bot the bot
	 * @param context the world
	 * @param events receives what it did
	 */
	public static void prepareForRaid(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final Town town = context.catalog().nearestShoppingTown(point(bot));
		if ((town == null) || !town.hasGrocer())
		{
			return;
		}
		sellItems(bot, town, context, events);
		final SupplyPlanner.Prices listed = pricesFor(bot, context);
		final SupplyPlanner.Prices prices = new SupplyPlanner.Prices(listed.potion(), gradedShots(bot, context) ? NO_GROCER_SHOTS : listed.soulshot(), listed.escape(), NO_GROCER_SHOTS);
		final SupplyPlanner.Params supply = supplyFor(bot, context);
		final SupplyPlanner.Purchase bought = SupplyPlanner.shop(bot.getLevel(), bot.getAdena(), bot.getEscapes(), bot.getPotions(), bot.getSoulshots(), bot.getGearTier(), bot.isRewardClaimed(), prices, supply);
		if (!bought.any())
		{
			return;
		}
		bot.setAdena(Math.max(0L, bot.getAdena() - bought.cost()));
		EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, town.name(), bought.cost());
		bot.setEscapes(bot.getEscapes() + bought.escapes());
		addBoughtPotions(bot, context, bought.potions());
		bot.setSoulshots(bot.getSoulshots() + bought.soulshots());
		events.add(new DecisionLog.Event(null, "Stopped at the grocer in " + town.name() + " to stock up for the raid: " + describe(bought, bot.getGearTier(), LivingSupplies.isMystic(bot.getClassId())) + " for " + DecisionLog.num(bought.cost()) + " adena"));
	}

	/** The experience a death costs this bot: the real death rate for its level, never more than it has into the level. */
	private static long deathExpLoss(ColdBot bot, Context context)
	{
		final double karmaFactor = (bot.getKarma() > 0) ? ColdKarma.karmaExpLostRate() : 1.0; // Player.calculateDeathExpPenalty: RateKarmaExpLost for a red name
		return Math.min(bot.getExpIntoLevel(), Math.round(context.expToNext().applyAsLong(bot.getLevel()) * (ColdRisk.expLossPercent(bot.getLevel()) * karmaFactor / 100.0)));
	}

	/**
	 * A bot whose clan lost a fight against another clan at a castle (contested siege or defence, on paper): it pays a death, the experience it costs, where it stands.
	 * @param bot the bot
	 * @param against what beat it
	 * @param context the shared context
	 * @param events where the decision is logged
	 */
	static void lostClash(ColdBot bot, String against, Context context, List<DecisionLog.Event> events)
	{
		final long lost = deathExpLoss(bot, context);
		bot.setExpIntoLevel(bot.getExpIntoLevel() - lost);
		bot.setDeaths(bot.getDeaths() + 1);
		events.add(new DecisionLog.Event(null, "Fell to " + against + " and lost " + DecisionLog.num(lost) + " exp"));
	}

	/** Fell to an enemy clan's member in a clan war skirmish (Phase 6): a clan war death costs a quarter of the usual experience (the server's rule). */
	static void lostWarSkirmish(ColdBot bot, String against, Context context, List<DecisionLog.Event> events)
	{
		final long lost = deathExpLoss(bot, context) / 4L;
		bot.setExpIntoLevel(bot.getExpIntoLevel() - lost);
		bot.setDeaths(bot.getDeaths() + 1);
		events.add(new DecisionLog.Event(null, "Fell to " + against + " and lost " + DecisionLog.num(lost) + " exp"));
	}

	/**
	 * A party member that fell and was raised on the spot by a member's resurrection: the death counts, and the experience it costs minus the share the
	 * raise gave back (Player.restoreExp).
	 * @param bot the bot
	 * @param restorePercent the experience percent the raise gave back
	 * @param context the shared context
	 * @param events where the decision is logged
	 */
	static void raisedInParty(ColdBot bot, double restorePercent, Context context, List<DecisionLog.Event> events)
	{
		final long lost = Math.round(deathExpLoss(bot, context) * (1.0 - (Math.max(0.0, Math.min(100.0, restorePercent)) / 100.0)));
		bot.setExpIntoLevel(bot.getExpIntoLevel() - lost);
		bot.setDeaths(bot.getDeaths() + 1);
		events.add(new DecisionLog.Event(null, "Fell in its party's fight and was raised (" + Math.round(restorePercent) + "% of the experience back), lost " + DecisionLog.num(lost) + " exp"));
	}

	static void wipedInRaid(ColdBot bot, String bossName, Context context, List<DecisionLog.Event> events)
	{
		final long lost = deathExpLoss(bot, context);
		bot.setExpIntoLevel(bot.getExpIntoLevel() - lost);
		bot.setDeaths(bot.getDeaths() + 1);
		bot.setNewbieBuff(0L, 0);
		events.add(new DecisionLog.Event(null, "The party wiped on " + bossName + " and it lost " + DecisionLog.num(lost) + " exp. It runs back with the party for another try"));
	}

	/**
	 * A member of a raid party died in the fight: the experience a death costs, then it recovers in the town the party came back to.
	 * @param bot the bot
	 * @param town the town it recovers in
	 * @param bossName the boss
	 * @param now when
	 * @param context the shared context
	 * @param events where the decision is logged
	 */
	static void diedInRaid(ColdBot bot, Town town, String bossName, long now, Context context, List<DecisionLog.Event> events)
	{
		final long lost = deathExpLoss(bot, context);
		bot.setExpIntoLevel(bot.getExpIntoLevel() - lost);
		bot.setDeaths(bot.getDeaths() + 1);
		bot.setNewbieBuff(0L, 0);
		events.add(new DecisionLog.Event(null, "Died fighting " + bossName + " and lost " + DecisionLog.num(lost) + " exp. Recovers in " + town.name()));
		moveTo(bot, town.arrival());
		bot.setTown(town.name());
		bot.setActivity(DEAD);
		bot.setLeg(TravelLeg.stay(town.arrival(), now, ClanHooks.recoverMs(bot, town.name(), context.risk().recoverMs())));
	}

	/**
	 * A hot bot died for real and its character went back to a town, the way a player does (the experience loss was the
	 * game's own). The row follows: it recovers in the nearest town with shops, then runs its errands like any visit, and
	 * a second death in the same zone keeps it away from that zone for a while, as for a cold death.
	 * @param bot the row
	 * @param where where the character stands up again
	 * @param inTown whether it died inside a town: then the death is not its hunting zone's, and the zone is not blamed for it
	 * @param now when
	 * @param context the shared context
	 * @param events where the decision is logged
	 * @return the town it recovers in, or {@code null} if no town is known (the row is left as it was)
	 */
	public static Town diedHot(ColdBot bot, Point where, boolean inTown, long now, Context context, List<DecisionLog.Event> events)
	{
		final Town town = context.catalog().nearestShoppingTown(where);
		if (town == null)
		{
			return null;
		}
		final ColdRisk.Params risk = context.risk();
		final String zone = inTown ? null : bot.getZone();
		final Zone died = (zone == null) ? null : context.catalog().zone(zone);
		final String ground = (died == null) ? zone : died.ground();
		bot.setDeaths(bot.getDeaths() + 1);
		bot.setMoveTarget(null);
		bot.setNewbieBuff(0L, 0);
		final ColdRisk.State after = ColdRisk.died(bot.getRisk(), ground, now, risk);
		final boolean avoidsNow = (zone != null) && after.avoids(zone, ground, now) && !bot.getRisk().avoids(zone, ground, now);
		bot.setRisk(after);
		events.add(new DecisionLog.Event(null, "Died" + (inTown ? (" in " + town.name()) : (zone == null) ? "" : (" in " + zone)) + " while hot and went back to " + town.name() + " to recover"));
		if (avoidsNow)
		{
			events.add(new DecisionLog.Event(null, "Died twice in " + ground + ": stays away from it for " + minutes(risk.avoidMs()) + " and picks easier zones meanwhile"));
		}
		moveTo(bot, where);
		bot.setTown(town.name());
		bot.setActivity(DEAD);
		bot.setLeg(TravelLeg.stay(where, now, ClanHooks.recoverMs(bot, town.name(), risk.recoverMs())));
		return town;
	}

	/**
	 * The manor work that pays this bot in the zone it hunts, weighed against the kills its casts cost (the potion planner's rule, {@link ManorPlanner}).
	 * @param buying true: among the seeds the castle's manager has in stock, to buy; false: among the seeds it holds, to sow
	 * @return the plan, or null when it does no manor work (no manor, in a party, no zone or no earnings to weigh against yet, nothing pays)
	 */
	static ManorPlanner.Plan manorPlan(ColdBot bot, boolean buying)
	{
		final Manor manor = _manor;
		if ((manor == null) || (bot.getZone() == null) || (bot.getParty() != 0L) || (bot.getKillRate() <= 0.0) || (bot.getIncomeRate() <= 0.0))
		{
			return null;
		}
		final int castle = manor.castleOfZone(bot.getZone());
		if (castle <= 0)
		{
			return null;
		}
		final List<ManorPlanner.Seed> offered = new ArrayList<>();
		for (ManorPlanner.Seed seed : manor.seeds(castle))
		{
			if (buying ? (seed.amount() > 0L) : (bot.getItems().carried().getOrDefault(seed.seedId(), 0L) > 0L))
			{
				offered.add(seed);
			}
		}
		if (offered.isEmpty())
		{
			return null;
		}
		final double valuePerKill = (bot.getIncomeRate() / (bot.getKillRate() * 60.0)) * (1.0 + POTION_EXP_WEIGHT); // income and kills both come from the same (sowing) span, so the ratio is per kill
		return ManorPlanner.choose(offered, manor.procures(castle), manor::vendorPrice, manor.mobs(bot.getZone()), bot.getLevel(), manor.rate(), unsownRate(bot), valuePerKill);
	}

	/** @return the bot's kills a minute without the time sowing takes: its stored rate (measured while sowing) over its manor share */
	public static double unsownRate(ColdBot bot)
	{
		return bot.getKillRate() / Math.max(1e-9, bot.getManorShare());
	}

	/**
	 * @param killsPerMinute the bot's kills a minute without manor work (never a rate already cut by sowing)
	 * @param minutes the span's length
	 * @return the share of its hunting time it keeps while it sows and harvests, 1 when it does no manor work or holds no seeds; also kept on the bot
	 *         so the rate stored from the span can be put back without it
	 */
	public static double manorTimeShare(ColdBot bot, double killsPerMinute, double minutes)
	{
		final ManorPlanner.Plan plan = manorPlan(bot, false);
		final double share = ManorPlanner.timeShare(plan, (plan == null) ? 0L : bot.getItems().carried().getOrDefault(plan.seed().seedId(), 0L), killsPerMinute, minutes);
		bot.setManorShare(share);
		return share;
	}

	/**
	 * A cold bot's kills in a span: it sows its seeds on the monsters where that pays, harvests them, and puts the crops in its bag. The seeds it
	 * holds limit the sows; the expected crops are rounded by chance. A bot that does no manor work (see {@link #manorPlan}) does nothing.
	 * @param kills the kills of its span
	 */
	public static void sowAndHarvest(ColdBot bot, double kills, Context context, List<DecisionLog.Event> events)
	{
		final ManorPlanner.Plan plan = (kills > 0.0) ? manorPlan(bot, false) : null;
		final Storage storage = context.storage();
		if ((plan == null) || (storage == null))
		{
			return;
		}
		final int seedId = plan.seed().seedId();
		final long sows = Math.min(bot.getItems().carried().getOrDefault(seedId, 0L), roundBy(kills * plan.sown(), context.random()));
		if (sows <= 0L)
		{
			return;
		}
		final long crops = roundBy(sows * plan.cropsPerSow(), context.random());
		bot.getItems().remove(seedId, sows);
		if (crops > 0L)
		{
			pickUp(bot, Map.of(plan.seed().cropId(), crops), context, events);
		}
		events.add(new DecisionLog.Event(null, "Sowed " + DecisionLog.num(sows) + " seeds of " + describe(Map.of(seedId, 1L), storage) + " on its kills in " + bot.getZone() + " and harvested " + DecisionLog.num(crops) + " crops"));
	}

	/**
	 * In a town of the castle whose land it hunts, a bot that manor work pays buys the seeds of the zone's monsters from the castle's manager (the real
	 * stock and price, taken off his list and paid to the castle's treasury) for the same minutes of stock as its shots, and a Harvester once. It buys
	 * nothing it cannot pay above its reserve.
	 * shortcut: it plans for the zone it hunts now; if it moves to another castle's land the seeds wait or are not used.
	 */
	static void shopAtManor(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events, long hold)
	{
		final Manor manor = _manor;
		final Storage storage = context.storage();
		if ((manor == null) || (storage == null) || (bot.getZone() == null))
		{
			return;
		}
		final int castle = manor.castleOfTown(town.name());
		if ((castle <= 0) || (castle != manor.castleOfZone(bot.getZone())))
		{
			return;
		}
		final ManorPlanner.Plan plan = manorPlan(bot, true);
		if (plan == null)
		{
			return;
		}
		final int seedId = plan.seed().seedId();
		final long price = Math.max(1L, plan.seed().price());
		final long wanted = (long) Math.ceil(plan.sown() * bot.getKillRate() * context.supply().soulshotStockMinutes()) - bot.getItems().carried().getOrDefault(seedId, 0L);
		final long harvester = (bot.getItems().carried().getOrDefault(ManorPlanner.HARVESTER, 0L) > 0L) ? 0L : Math.max(1L, manor.harvesterPrice());
		final long spendable = Math.max(0L, SupplyPlanner.spendable(bot.getAdena(), SupplyPlanner.reserve(bot.getLevel(), bot.getAdena(), context.supply())) - hold);
		final long count = Math.min(wanted, (spendable - harvester) / price);
		if (count <= 0L)
		{
			return;
		}
		final long bought = manor.buySeeds(castle, seedId, count);
		if (bought <= 0L)
		{
			return;
		}
		final long cost = bought * price;
		bot.setAdena(Math.max(0L, bot.getAdena() - cost - harvester));
		bot.getItems().takeIn(seedId, bought);
		if (harvester > 0L)
		{
			bot.getItems().takeIn(ManorPlanner.HARVESTER, 1L);
		}
		EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, town.name(), cost + harvester);
		events.add(new DecisionLog.Event(null, "Bought " + DecisionLog.num(bought) + " seeds of " + describe(Map.of(seedId, 1L), storage) + " for zone " + bot.getZone() + " from the " + manor.castleName(castle) + " manor for " + DecisionLog.num(cost) + " adena" + ((harvester > 0L) ? (" and a Harvester for " + DecisionLog.num(harvester)) : "")));
	}

	/**
	 * In a town, a bot sells the crops it holds to the castle manager under his list: what he still takes, at his price, in his reward items (which
	 * the vendor sale after this turns into adena). The rest of the crops go to the vendor with its other loot.
	 */
	static void sellCrops(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final Manor manor = _manor;
		final Storage storage = context.storage();
		final int castle = (manor == null) ? 0 : manor.castleOfTown(town.name());
		if ((castle <= 0) || (storage == null) || bot.getItems().isEmpty())
		{
			return;
		}
		final Map<Integer, ManorPlanner.Procure> procures = manor.procures(castle);
		for (Map.Entry<Integer, Long> held : new TreeMap<>(bot.getItems().carried()).entrySet())
		{
			final ManorPlanner.Sale sale = ManorPlanner.sell(held.getValue(), procures.get(held.getKey()), manor.vendorPrice(held.getKey()));
			if (sale.crops() <= 0L)
			{
				continue;
			}
			if (!bot.getItems().remove(held.getKey(), sale.crops()))
			{
				continue; // the crops leave the bag first: nothing is paid for crops it no longer holds
			}
			final long[] paid = manor.sellCrops(castle, held.getKey(), sale.crops());
			if (paid[2] < sale.crops())
			{
				bot.getItems().takeIn(held.getKey(), sale.crops() - paid[2]); // what the manager did not take comes back
			}
			if (paid[1] <= 0L)
			{
				continue;
			}
			bot.getItems().takeIn((int) paid[0], paid[1]);
			events.add(new DecisionLog.Event(null, "Sold " + DecisionLog.num(paid[2]) + " crops (" + describe(Map.of(held.getKey(), 1L), storage) + ") to the " + manor.castleName(castle) + " manor for " + describe(Map.of((int) paid[0], paid[1]), storage) + ", about " + DecisionLog.num(paid[1] * manor.vendorPrice((int) paid[0])) + " adena"));
		}
	}

	/** Raids are on but the director has not read its bosses yet (a start or a reload): raid stops wait. */
	public static void raidBossesLoading()
	{
		_raidBosses = new RaidBosses(Map.of(), Map.of(), 0, true);
		_sepulcherLongestHunt = 0.0; // a new or restarted director publishes it again at its first check
	}

	/** Raids are off: no side quest with a raid stop is taken, and a bot waiting at one drops it. */
	public static void raidsOff()
	{
		_raidBosses = new RaidBosses(Map.of(), Map.of(), 0, false);
		_sepulcherLongestHunt = 0.0;
	}

	/**
	 * @return whether a raid party may still take a bot of this level to the boss: the director fights it and the bot has not outgrown its level window. A
	 *         world raid boss a quest needs (RaidBosses.rideAlong, the director's QUEST bosses) has no top level: a quest holder too far above it goes along without fighting
	 *         (FPC-877, RaidDirector riders), as players did for Fate's Whisper's Cabrio
	 */
	static boolean raidReachable(int boss, int level)
	{
		if (STRIKE_ONLY.contains(boss))
		{
			return true;
		}
		final RaidBosses raids = _raidBosses;
		final Integer bossLevel = raids.levels().get(boss);
		return raids.on() && (bossLevel != null) && ((level <= (bossLevel + raids.above())) || raids.rideAlong().contains(boss));
	}

	/**
	 * A bot at a raid stop: waits while the director has not read its bosses; drops the quest when raids are off, when a boss is out of its reach
	 * (raidReachable), or when no raid party has killed the boss within the longest giveUpMs of the stop's bosses since it began to wait (that minute is kept
	 * in its bag under ColdQuest.RAID_WAIT_KEY, so a restart does not reset it).
	 */
	static void waitOnRaid(ColdBot bot, ColdQuest.State run, ColdQuest.Task task, long now, Context context, List<DecisionLog.Event> events)
	{
		final RaidBosses raids = _raidBosses;
		final String name = ColdQuest.name(context.quests(), run);
		if (!task.raids().isEmpty() && task.raids().stream().allMatch(r -> STRIKE_ONLY.contains(r.monsters().iterator().next())))
		{
			// shortcut: a stop that only needs a strike on a grand boss (Q234's Pipette Knife on Baium) is taken as done when the bot gets to it:
			// no Blooded Fabric, no fight and no change to the world's boss. Upgrade with a grand boss director.
			final int boss = task.raids().get(0).monsters().iterator().next();
			events.add(new DecisionLog.Event(null, "Strikes " + ((boss == BAIUM) ? "Baium" : ("boss " + boss)) + " for the quest " + name + " while it sleeps"));
			raidKilled(bot, boss, context, events);
			return;
		}
		if (raids.on() && raids.levels().isEmpty())
		{
			return; // not loaded yet: wait
		}
		if (!raids.on() || !task.raids().stream().allMatch(r -> raidReachable(r.monsters().iterator().next(), bot.getLevel())))
		{
			bot.setSideRun(null);
			events.add(new DecisionLog.Event(null, "Drops the quest " + name + ": no raid party will take it to the boss it needs"));
			return;
		}
		if (task.raids().stream().anyMatch(r -> (Sepulchers.sepulcherOf(r.monsters().iterator().next()) > 0) && !run.bag().containsKey(r.item())) && (run.bag().getOrDefault(Sepulchers.ENTRANCE_PASS, 0) <= 0))
		{
			// A failed sepulcher run spent its pass: back to the latest earlier task that hunts passes (Q619's kills), as a player would go.
			final List<ColdQuest.Task> tasks = context.quests().plan(run.quests().get(0)).tasks();
			for (int back = run.task() - 1; back >= 0; back--)
			{
				if (tasks.get(back).hunts().stream().anyMatch(h -> h.item() == Sepulchers.ENTRANCE_PASS))
				{
					final Map<Integer, Integer> bag = new HashMap<>(run.bag());
					bag.remove(ColdQuest.RAID_WAIT_KEY);
					bot.setSideRun(new ColdQuest.State(run.quests(), back, bag).encode());
					events.add(new DecisionLog.Event(null, "Has no Entrance Pass left for the quest " + name + ": goes back to hunt for passes"));
					return;
				}
			}
		}
		final Integer since = run.bag().get(ColdQuest.RAID_WAIT_KEY);
		final int minute = (int) (now / 60_000L);
		if (since == null)
		{
			final Map<Integer, Integer> bag = new HashMap<>(run.bag());
			bag.put(ColdQuest.RAID_WAIT_KEY, minute);
			bot.setSideRun(new ColdQuest.State(run.quests(), run.task(), bag).encode());
			return;
		}
		long bound = task.raids().stream().mapToLong(r -> raids.giveUpMs().getOrDefault(r.monsters().iterator().next(), Long.MAX_VALUE)).max().orElse(Long.MAX_VALUE);
		if (task.raids().stream().anyMatch(r -> Sepulchers.sepulcherOf(r.monsters().iterator().next()) > 0))
		{
			final long extra = sepulcherWaitMs(bot, run, context);
			if (extra < 0L)
			{
				return; // its kill rate is not known yet (a restart): the bound is judged after its next hunting span
			}
			bound = ((Long.MAX_VALUE - bound) < extra) ? Long.MAX_VALUE : (bound + extra);
		}
		if (((minute - since) * 60_000L) > bound)
		{
			bot.setSideRun(null);
			final String span = (bound < 3_600_000L) ? (Math.round(bound / 60_000.0) + " minutes") : (Math.round(bound / 3_600_000.0) + " hours");
			events.add(new DecisionLog.Event(null, "Drops the quest " + name + ": no raid party killed the boss it needs in " + span));
		}
	}

	/**
	 * @return the minutes of the bot's pass hunt at its own kill rate when it waits at a sepulcher stop of its side quest (Q620), what RaidDirector publishes
	 *         the longest of; NaN when it does not wait at one or its rate is not known
	 */
	public static double sepulcherWaiterHunt(ColdBot bot, Context context)
	{
		final ColdQuest.State state = ((context.quests() == null) || (bot.getQuest() != null) || petInProgress(bot)) ? null : ColdQuest.State.decode(bot.getSideRun()); // as waitsOnRaid
		final ColdQuest.Task task = (state == null) ? null : ColdQuest.current(context.quests(), state);
		if ((task == null) || task.raids().stream().noneMatch(r -> (Sepulchers.sepulcherOf(r.monsters().iterator().next()) > 0) && !state.bag().containsKey(r.item())))
		{
			return Double.NaN;
		}
		final double minutes = passHuntMinutes(bot, state, context);
		return (minutes > 0.0) && Double.isFinite(minutes) ? minutes : Double.NaN;
	}

	/**
	 * The bot's pass hunt: the latest task before the run's stop that hunts Entrance Passes (huntKills: the need at the pass chance from the ground's monsters).
	 * @return its minutes at the bot's own kill rate; NaN when the plan hunts no passes or no monster of the ground drops them; -1 while the rate is unknown
	 */
	private static double passHuntMinutes(ColdBot bot, ColdQuest.State run, Context context)
	{
		final List<ColdQuest.Task> tasks = context.quests().plan(run.quests().get(0)).tasks();
		for (int back = run.task() - 1; back >= 0; back--)
		{
			if (tasks.get(back).hunts().stream().anyMatch(h -> h.item() == Sepulchers.ENTRANCE_PASS))
			{
				final double kills = huntKills(tasks.get(back));
				if (Double.isInfinite(kills))
				{
					return Double.NaN;
				}
				return (bot.getKillRate() <= 0.0) ? -1.0 : (kills / bot.getKillRate());
			}
		}
		return Double.NaN;
	}

	/**
	 * How much longer than the director's bound (its checks) a bot waits at a Q620 sepulcher stop: the run needs Sepulchers.PARTY_MEMBER_COUNT members at the
	 * stop and waits for all of them, each after the plan's pass hunt. That hunt is taken as the LONGEST known among the bots waiting at a sepulcher stop
	 * (each one's need at its own kill rate), or this bot's own when longer or alone, plus one hour: the halls open once an hour (Sepulchers.ENTRY_TIME,
	 * minute 55 to the end of the hour), so a member that arrives just after a window waits up to an hour for the next.
	 * @return the ms; 0 when the plan hunts no passes or no monster of the ground drops them (no quester can come); -1 while the bot's kill rate is unknown
	 */
	public static long sepulcherWaitMs(ColdBot bot, ColdQuest.State run, Context context)
	{
		final double own = passHuntMinutes(bot, run, context);
		if (Double.isNaN(own))
		{
			return 0L;
		}
		if (own < 0.0)
		{
			return -1L;
		}
		return Math.round(Math.max(own, _sepulcherLongestHunt) * 60_000.0) + 3_600_000L;
	}

	/**
	 * A member of a sepulcher run entered (Sepulchers.enter): its pass is spent and its Chapel Keys taken, win or lose. The run is progress on the quest:
	 * its give-up clock (ColdQuest.RAID_WAIT_KEY) starts again.
	 */
	public static void sepulcherEntered(ColdBot bot)
	{
		synchronized (bot)
		{
			final ColdQuest.State state = ColdQuest.State.decode(bot.getSideRun());
			if (state != null)
			{
				final Map<Integer, Integer> bag = new HashMap<>(Sepulchers.enter(state.bag()));
				bag.remove(ColdQuest.RAID_WAIT_KEY);
				bot.setSideRun(new ColdQuest.State(state.quests(), state.task(), bag).encode());
			}
		}
	}

	/** @return whether the bot's side quest is at a raid stop that still wants this boss (RaidDirector forms quest bosses' parties only for such bots) */
	public static boolean waitsOnRaid(ColdBot bot, int boss, Context context)
	{
		final ColdQuest.State state = ((context.quests() == null) || (bot.getQuest() != null) || petInProgress(bot)) ? null : ColdQuest.State.decode(bot.getSideRun());
		final ColdQuest.Task task = (state == null) ? null : ColdQuest.current(context.quests(), state);
		return (task != null) && task.raids().stream().anyMatch(r -> r.monsters().contains(boss) && !state.bag().containsKey(r.item()));
	}

	/**
	 * @return whether every raid stop of a plan can be done by a bot of this level: the director fights each boss and the bot has not outgrown one (it may still
	 *         be below one's window and grow into it). A quest whose boss the director leaves alone (a grand boss, a quest boss on RaidDirector.QUEST_BOSSES, a
	 *         boss only its script spawns) is never taken.
	 */
	static boolean raidsReachable(ColdQuest.Plan plan, int level)
	{
		return (plan == null) || plan.tasks().stream().flatMap(t -> t.raids().stream()).allMatch(r -> raidReachable(r.monsters().iterator().next(), level));
	}

	/**
	 * The bot's raid party killed a boss (RaidDirector.finish, on a win, for each member): a side quest waiting on that boss rolls its item and goes on, and
	 * pays its reward when that was its last stop.
	 * @param bot a member of the party
	 * @param boss the boss killed
	 * @param context the world
	 * @param events receives the decisions made
	 */
	public static void raidKilled(ColdBot bot, int boss, Context context, List<DecisionLog.Event> events)
	{
		final ColdQuest.State state = (context.quests() == null) ? null : ColdQuest.State.decode(bot.getSideRun());
		final ColdQuest.Task task = (state == null) ? null : ColdQuest.current(context.quests(), state);
		if ((task == null) || task.raids().stream().noneMatch(r -> r.monsters().contains(boss)))
		{
			return;
		}
		ColdQuest.Advance step = ColdQuest.raidKill(context.quests(), state, boss, context.random(), rewardWorth(bot, context));
		final boolean on = step.state().finished() || (step.state().task() != state.task());
		if (!on && step.state().bag().containsKey(ColdQuest.RAID_WAIT_KEY))
		{
			// progress at the same stop (one of several bosses down, e.g. a Q620 goblet): the give-up clock starts again
			final Map<Integer, Integer> bag = new HashMap<>(step.state().bag());
			bag.remove(ColdQuest.RAID_WAIT_KEY);
			step = new ColdQuest.Advance(new ColdQuest.State(step.state().quests(), step.state().task(), bag), step.exp(), step.sp(), step.done(), step.reward());
		}
		events.add(new DecisionLog.Event(null, on ? ("Has what the quest " + ColdQuest.name(context.quests(), state) + " asks of the raid") : ("The raid kill gave nothing for the quest " + ColdQuest.name(context.quests(), state) + " yet")));
		sideAdvanced(bot, state, step, context, events);
	}

	/**
	 * A quest's fishing stop (the Saga fish of Q70-Q74), played cast by cast with ColdFishing until the fish is caught.
	 * shortcut: the bot fishes at the Fishing Expertise of the fish's level (24 for the Saga fish), as a player who stopped learning it there or drank the
	 * matching Fisherman's Potion does; a bot that learned more is not held back; upgrade by modelling the potion.
	 * @param lures the most casts it can pay for
	 * @return the trip (its catch holds the fish, or is empty when that many casts (at most QUEST_FISH_MAX_CASTS) were cast without it), or null when the fish
	 *         table is not set or no fish of the server is that item
	 */
	public static ColdFishing.Trip fishFor(int item, int lures, Random random)
	{
		final ColdFishing.Table table = _fishTable;
		if (table == null)
		{
			return null;
		}
		int level = 0;
		for (int l = 1; (l <= 27) && (level == 0); l++)
		{
			for (int g = 0; g <= 3; g++)
			{
				final List<ColdFishing.Fish> fish = table.fish(l, g);
				if ((fish != null) && fish.stream().anyMatch(f -> f.itemId() == item))
				{
					level = l;
				}
			}
		}
		if (level == 0)
		{
			return null;
		}
		long ms = 0L;
		int casts = 0;
		while (casts < Math.min(lures, QUEST_FISH_MAX_CASTS))
		{
			final ColdFishing.Trip cast = ColdFishing.trip((3 * level) - 2, Long.MAX_VALUE, 1, table, random); // the bot level whose expertise is the fish's level
			if (cast.casts() == 0)
			{
				break;
			}
			casts++;
			ms += cast.ms();
			if (cast.caught().containsKey(item))
			{
				return new ColdFishing.Trip(Map.of(item, 1L), casts, ms);
			}
		}
		return new ColdFishing.Trip(Map.of(), casts, ms);
	}

	/**
	 * @param bot a bot
	 * @param state the Seven Signs
	 * @return whether it is a member of either side in this cycle ({@link ColdBot#getSignsCabal} says which)
	 */
	public static boolean isMember(ColdBot bot, SevenSignsRules.State state)
	{
		return (state != null) && (bot.getSignsSeal() > 0) && (bot.getSignsCycle() == state.cycle());
	}

	/** @return whether the bot is a Seven Signs member in the cycle the server is in now */
	public static boolean isMemberNow(ColdBot bot)
	{
		final java.util.function.Supplier<SevenSignsRules.State> signs = _signs;
		return (signs != null) && isMember(bot, signs.get());
	}

	/**
	 * @param bot a bot
	 * @param zone a zone
	 * @return whether the bot may be in it now: always for an ordinary zone, for a Catacomb or Necropolis what {@link SevenSignsRules#mayBeIn} says
	 *         for the Seven Signs of the moment and the bot's side
	 */
	public static boolean mayEnter(ColdBot bot, Zone zone)
	{
		if (!zone.isSevenSigns())
		{
			return true;
		}
		final java.util.function.Supplier<SevenSignsRules.State> signs = _signs;
		final SevenSignsRules.State state = (signs == null) ? null : signs.get();
		return SevenSignsRules.mayBeIn(state, zone.signs(), isMember(bot, state) ? bot.getSignsCabal() : SevenSignsRules.CABAL_NULL);
	}

	/**
	 * In town, a bot of its first class change or later joins a side at that side's priest (the visit takes no time):
	 * <ul>
	 * <li>the side ({@link SevenSignsRules#sideFor}, user decision): Dawn when its clan or its clan's alliance holds a castle, else Dusk, since Dusk
	 * wears castles down and Dawn shores them up;</li>
	 * <li>the seal: always Strife, the one seal the sides contest ({@link StrifeContest}); Avarice and Gnosis only matter in a validation week, which this
	 * server's no-schedule mode never reaches on its own;</li>
	 * <li>the stock rules hold ({@link SevenSignsRules#mayJoin}, {@link SevenSignsRules#dawnFee}): the competition period, its own clan's castle bars Dusk,
	 * Dawn costs the fee from the second class change on unless its own clan holds the castle. A bot that cannot pay waits for a later visit.</li>
	 * <li>changing sides (no-schedule mode with both day timers off only): the cycle never ends there, so a member whose side no longer fits (its clan took or lost a castle) may
	 * change once a new Strife contest has begun since it joined, as a new cycle would let it. The stock rules never let a member change within a cycle.</li>
	 * </ul>
	 */
	static void joinSide(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final SevenSignsRules.State state = signsState();
		final int tier = ClassPath.tier(bot.getClassId());
		if ((state == null) || (bot.getId() < 0) || (tier < SevenSignsRules.JOIN_CLASS_TIER))
		{
			return; // a negative id is a real player's character on autopilot: its side is the player's own choice
		}
		final StrifeContest contest = _contest;
		final int round = (contest == null) ? 0 : contest.round();
		final boolean member = isMember(bot, state);
		if (member && (!state.manualCycle() || (bot.getSignsRound() == round)))
		{
			return; // a member reconsiders its side once per Strife contest, and only while the server's cycle never moves on its own (no day timers); else at a new cycle, as players
		}
		final int castle = _castleOf.applyAsInt(bot);
		final int side = SevenSignsRules.sideFor(castle);
		final boolean clanCastle = castle == SevenSignsRules.CLAN_CASTLE;
		if (member && (bot.getSignsCabal() == side))
		{
			bot.setSignsSide(side, round); // still the right side: looked at for this contest
			return;
		}
		// Only where that side's priest stands, and not again this cycle once the server refused it (its clan owns a castle, HotColdHandoff.mirrorSigns).
		final Integer refused = DUSK_REFUSED.get(bot.getId());
		if ((town.priestFor(side) == null) || ((side == SevenSignsRules.CABAL_DUSK) && (refused != null) && (refused == state.cycle())) || !SevenSignsRules.mayJoin(state, side, tier, false, clanCastle))
		{
			return;
		}
		final long fee = (side == SevenSignsRules.CABAL_DAWN) ? SevenSignsRules.dawnFee(state, tier, clanCastle) : 0L;
		if (fee > SupplyPlanner.spendable(bot.getAdena(), context.supply().reserveFloor()))
		{
			return; // the Dawn fee: it joins on a later visit, once it can pay and keep its reserve
		}
		if (fee > 0L)
		{
			bot.setAdena(bot.getAdena() - fee);
			EconomyLedger.get().money(EconomyLedger.Flow.SIGNS_FEES, bot, town.name(), fee);
		}
		final String sideName = (side == SevenSignsRules.CABAL_DAWN) ? "the Lords of Dawn" : "the Revolutionaries of Dusk";
		final String why = (castle == SevenSignsRules.CLAN_CASTLE) ? "its clan holds a castle" : ((castle == SevenSignsRules.ALLY_CASTLE) ? "its alliance holds a castle" : "its clan holds no castle");
		bot.setSigns(SevenSignsRules.SEAL_STRIFE, state.cycle());
		bot.setSignsSide(side, round);
		if (!member)
		{
			bot.setSignsAccount(0, bot.getSignsOwed()); // a new cycle starts the score again, what it is owed stays (SevenSigns.java:1013 resets the score only)
		}
		events.add(new DecisionLog.Event(null, (member ? "Changed sides to " : "Joined ") + sideName + " at the priest in " + town.name() + " (" + why + "), for the Seal of Strife" + ((fee > 0L) ? (". Paid the " + DecisionLog.num(fee) + " adena fee") : "")));
	}

	/**
	 * @param bot a bot the server refused as a Dusk member this cycle (its clan owns a castle)
	 * @param cycle the cycle
	 */
	public static void duskRefused(ColdBot bot, int cycle)
	{
		DUSK_REFUSED.put(bot.getId(), cycle);
	}

	/** Ancient Adena a bot got from its priest enters the ledger at its price (the stones it came from are not ledgered). */
	private static void ledgerAncientAdena(ColdBot bot, Context context, long count)
	{
		final GearShop shop = context.gear();
		EconomyLedger.get().move(EconomyLedger.Move.ANCIENT_ADENA_IN, (bot.getTown() == null) ? MAMMON_LEDGER : bot.getTown(), SevenSignsRules.ANCIENT_ADENA, count, (shop == null) ? 0L : (count * shop.ancientAdenaPrice()));
	}

	/** @return whether the validation period's festival bonus waits for this winning-side bot (once a cycle: a second claim would take another share) */
	private static boolean festivalPending(ColdBot bot, SevenSignsRules.State state)
	{
		final FestivalDesk desk = _festivalDesk;
		return (desk != null) && (state.period() == SevenSignsRules.PERIOD_SEAL_VALIDATION) && (state.winner() == bot.getSignsCabal()) && (bot.getFestivalPaid() != Math.max(1, state.cycle())) && (desk.pending(bot) > 0L);
	}

	private static long[] stonesOf(ColdBot bot)
	{
		final Map<Integer, Long> held = bot.getItems().held(); // bag and warehouse: the stones it keeps may have been stored
		return new long[] { held.getOrDefault(SevenSignsRules.STONE_BLUE, 0L), held.getOrDefault(SevenSignsRules.STONE_GREEN, 0L), held.getOrDefault(SevenSignsRules.STONE_RED, 0L) };
	}

	/**
	 * @return whether its priest has something for this member now: in the no-schedule mode any stones, traded for Ancient Adena at once (case 18 has no
	 *         period check on this server); on the weekly schedule stones it takes for score, or Ancient Adena to pay (the menus of DuskPriest.java:57-105)
	 */
	private static boolean priestWants(ColdBot bot, SevenSignsRules.State state)
	{
		final long[] have = stonesOf(bot);
		if (state.noSchedule())
		{
			return ((have[0] + have[1] + have[2]) > 0) || festivalPending(bot, state); // the day timers reach seal validation: a winner collects its festival bonus too
		}
		if (state.period() == SevenSignsRules.PERIOD_COMPETITION)
		{
			final long[] take = SevenSignsRules.contribute(bot.getSignsScore(), state.maxContribution(), have[0], have[1], have[2]);
			return (take[0] + take[1] + take[2]) > 0;
		}
		return (state.period() == SevenSignsRules.PERIOD_SEAL_VALIDATION) && (state.winner() == bot.getSignsCabal()) && (((have[0] + have[1] + have[2]) > 0) || (bot.getSignsOwed() >= SevenSignsRules.MIN_CLAIM) || festivalPending(bot, state));
	}

	/**
	 * A Dusk member with stones to hand in (or Ancient Adena to collect) walks to its priestess when this town has one, an errand like the grocer's.
	 * shortcut: a town without a priestess sends it nowhere (the stones wait for a visit to a town that has one), upgrade by a gatekeeper hop when the haul pays the fee.
	 * @return whether it set off
	 */
	static boolean visitPriest(ColdBot bot, Town town, long now, Context context)
	{
		final SevenSignsRules.State state = signsState();
		final Point priest = (town == null) ? null : town.priestFor(bot.getSignsCabal());
		if ((priest == null) || (bot.getId() < 0) || !isMember(bot, state) || !priestWants(bot, state)) // a real player on autopilot trades its own stones
		{
			return false;
		}
		final Point from = point(bot);
		final long walk = TravelLeg.walk(from, priest, 0L, context.travel().moveSpeed()).durationMs();
		bot.setActivity(SIGNS_PRIEST);
		bot.setLeg(new TravelLeg(from, priest, now, now + walk + context.travel().errandStopMs()));
		return true;
	}

	/**
	 * At the priestess, as the server does it: in the competition period it takes every stone that fits under the contribution cap for score and puts the
	 * Ancient Adena they are worth on the member's account; in the validation period, for the winning side, it pays out that account (case 9) and exchanges
	 * the stones left for Ancient Adena at once (case 18). The Ancient Adena is a plain item in the bot's bag, the server's record is told through the {@link SignsDesk}.
	 */
	static void finishPriest(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final SevenSignsRules.State state = signsState();
		if (!isMember(bot, state) || !priestWants(bot, state))
		{
			return;
		}
		final long[] have = stonesOf(bot);
		final int[] ids = { SevenSignsRules.STONE_BLUE, SevenSignsRules.STONE_GREEN, SevenSignsRules.STONE_RED };
		final SignsDesk desk = _desk;
		final String priestName = (bot.getSignsCabal() == SevenSignsRules.CABAL_DAWN) ? "the Priest of Dawn" : "the Dusk priestess";
		if (state.noSchedule())
		{
			// No schedule: it trades its stones for Ancient Adena at once (case 18); handed in for score they would pay the same only if its side won, and add
			// bot score to the real competition. Without day timers their value counts for its side in the bots' Strife contest.
			collectFestival(bot, state, events);
			final long value = SevenSignsRules.stoneValue(have[0], have[1], have[2]);
			if (value > 0L)
			{
				for (int i = 0; i < ids.length; i++)
				{
					bot.getItems().remove(ids[i], have[i]);
				}
				bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, value);
				ledgerAncientAdena(bot, context, value);
				final StrifeContest contest = _contest;
				final boolean counts = state.manualCycle() && (contest != null);
				if (counts)
				{
					contest.add(bot.getSignsCabal(), bot.getId(), value);
				}
				events.add(new DecisionLog.Event(null, "Traded " + DecisionLog.num(have[0] + have[1] + have[2]) + " seal stones for " + DecisionLog.num(value) + " Ancient Adena at " + priestName + (counts ? (", " + value + " toward its side's Seal of Strife") : "")));
			}
		}
		else if (state.period() == SevenSignsRules.PERIOD_COMPETITION)
		{
			final long[] take = SevenSignsRules.contribute(bot.getSignsScore(), state.maxContribution(), have[0], have[1], have[2]);
			for (int i = 0; i < ids.length; i++)
			{
				bot.getItems().remove(ids[i], take[i]);
			}
			final int value = (int) Math.min(Integer.MAX_VALUE, SevenSignsRules.stoneValue(take[0], take[1], take[2])); // capped by the contribution limit
			bot.setSignsAccount(bot.getSignsScore() + value, bot.getSignsOwed() + value);
			if (desk != null)
			{
				desk.contributed(bot, take[0], take[1], take[2]);
			}
			events.add(new DecisionLog.Event(null, "Handed " + priestName + " " + DecisionLog.num(take[0] + take[1] + take[2]) + " seal stones: " + value + " score for its side, " + value + " Ancient Adena owed"));
		}
		else
		{
			final long owed = bot.getSignsOwed();
			if (owed >= SevenSignsRules.MIN_CLAIM)
			{
				bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, owed);
				ledgerAncientAdena(bot, context, owed);
				bot.setSignsAccount(bot.getSignsScore(), 0L);
				if (desk != null)
				{
					desk.claimed(bot);
				}
				events.add(new DecisionLog.Event(null, "Collected " + DecisionLog.num(owed) + " Ancient Adena for its seal stones from " + priestName));
			}
			collectFestival(bot, state, events);
			final long value = SevenSignsRules.stoneValue(have[0], have[1], have[2]);
			if (value > 0)
			{
				for (int i = 0; i < ids.length; i++)
				{
					bot.getItems().remove(ids[i], have[i]);
				}
				bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, value);
				ledgerAncientAdena(bot, context, value);
				events.add(new DecisionLog.Event(null, "Exchanged " + DecisionLog.num(have[0] + have[1] + have[2]) + " seal stones for " + DecisionLog.num(value) + " Ancient Adena at " + priestName));
			}
		}
		refreshWorth(bot, context);
	}

	/** A winning member's share of the period-end festival bonus (FestivalPayOnCompletion off), once a cycle, at its priest in seal validation. */
	private static void collectFestival(ColdBot bot, SevenSignsRules.State state, List<DecisionLog.Event> events)
	{
		if (!festivalPending(bot, state))
		{
			return;
		}
		final long bonus = _festivalDesk.collect(bot);
		bot.setFestivalPaid(state.cycle()); // once a cycle, whatever the server paid
		if (bonus > 0L)
		{
			bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, bonus);
			events.add(new DecisionLog.Event(null, "Collected " + DecisionLog.num(bonus) + " Ancient Adena, its share of the Festival of Darkness bonus"));
		}
		_festivalDesk.saved(bot); // the server's pool is down: the row says so now (with the Ancient Adena), or a restart would claim again
	}

	/**
	 * @param bot a bot
	 * @return where the Blacksmith of Mammon stands now when he is spawned and the server lets this bot talk to him ({@link MammonRules#mayUse}), else null;
	 *         never for a real player's character on autopilot, whose Ancient Adena and sealed gear are the player's own
	 */
	static Point mammonSpot(ColdBot bot)
	{
		final MammonDesk desk = _mammon;
		final SevenSignsRules.State state = signsState();
		if ((desk == null) || (state == null) || (bot.getId() < 0))
		{
			return null;
		}
		final Point at = desk.blacksmith();
		return ((at != null) && MammonRules.mayUse(desk.strict(), state.winner(), state.gnosisOwner(), bot.getSignsCabal())) ? at : null;
	}

	/**
	 * The unsealing this bot would do next with {@code aaLeft} Ancient Adena: of the sealed pieces it holds (in its bag or worn: crafted A and S armor comes
	 * sealed) that the Blacksmith's multisell takes, those it can pay for and that pay ({@link MammonRules#pays}: wearing the unsealed piece gains by the gear
	 * valuation and the cost is within its gear budget), the one that gains the most (the cheaper on a tie). A worn piece is unsealed only into a piece it
	 * would put on in its place (never into gloves of another armor type, which would leave the slot empty); it is ranked by what the product adds to the slot
	 * as it stands ({@link #wornUnsealRank}); one that adds nothing is left sealed, unless it is of the worn chest's set ({@link #ofWornSet}), which counts as
	 * an upgrade for the budget test once that chest is unsealed or its own unsealing comes first ({@link #chestUnsealing}).
	 */
	private static MammonRules.Unseal nextUnseal(ColdBot bot, Context context, long aaLeft)
	{
		return nextUnseal(bot, context, aaLeft, Map.of());
	}

	/**
	 * @return the unsealings the Blacksmith would do for it, in order, worked out as if it could already pay ({@link #nextUnseal}), while it could reach him
	 *         ({@link #reachable}), else none: what {@link ColdLife#keep} holds back for them
	 */
	static List<MammonRules.Unseal> plannedUnseals(ColdBot bot, Context context)
	{
		final List<MammonRules.Unseal> plan = new ArrayList<>();
		if (!reachable(bot, context, LivingClock.now()))
		{
			return plan;
		}
		final Map<Integer, Integer> planned = new HashMap<>();
		for (MammonRules.Unseal unseal = nextUnseal(bot, context, Long.MAX_VALUE, planned); unseal != null; unseal = nextUnseal(bot, context, Long.MAX_VALUE, planned))
		{
			plan.add(unseal);
			planned.merge(unseal.sealedId(), 1, Integer::sum);
		}
		return plan;
	}

	/**
	 * @return the Ancient Adena it holds above what its planned unsealings take ({@link #plannedUnseals}): the unsealings come first, so a Mammon dual made in
	 *         town before the trip to him only ever spends this
	 */
	static long freeAncientAdena(ColdBot bot, Context context)
	{
		final long reserve = plannedUnseals(bot, context).stream().mapToLong(MammonRules.Unseal::ancientAdena).sum();
		return Math.max(0L, bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) - reserve);
	}

	/** @param planned sealed pieces (item id to how many) already set aside by the plan, which are not offered again */
	private static MammonRules.Unseal nextUnseal(ColdBot bot, Context context, long aaLeft, Map<Integer, Integer> planned)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || (context.storage() == null))
		{
			return null;
		}
		final Map<Integer, Long> held = bot.getItems().held();
		final Map<LivingGear.Slot, Integer> worn = gearOf(bot);
		final long aaPrice = shop.ancientAdenaPrice();
		MammonRules.Unseal best = null;
		int bestGain = 0;
		for (MammonRules.Unseal unseal : shop.unseals())
		{
			final long inBag = held.getOrDefault(unseal.sealedId(), 0L);
			final int set = planned.getOrDefault(unseal.sealedId(), 0);
			final boolean fromBag = inBag > set; // the bag's copies go first, then the worn ones
			if ((!fromBag && ((inBag + Collections.frequency(worn.values(), unseal.sealedId())) <= set)) || !MammonRules.canAfford(aaLeft, unseal.ancientAdena()))
			{
				continue;
			}
			final LivingGear.Piece product = shop.items().piece(unseal.productId());
			if ((product == null) || !shop.bodyCanEquip(unseal.productId()))
			{
				continue; // a piece the body cannot put on is no upgrade: the Ancient Adena is not spent on it, cold or hot
			}
			final LivingGear.Piece sealed = shop.items().piece(unseal.sealedId());
			final long sealedSell = (sealed == null) ? 0L : sealed.sellPrice();
			if (!fromBag && (wornUnsealGain(bot, unseal, context) <= 0))
			{
				continue; // it would not put the product on in the sealed piece's place (gloves for another armor type): its slot would go empty
			}
			// A worn piece is ranked by what the product adds to the slot as it stands (0 for the same stats, more when it completes the chest's set),
			// so a bag piece that gains more goes first. A worn piece of the worn chest's set (or that chest), as when a sealed set is unsealed piece by
			// piece, counts as an upgrade for the budget test though the slot gains nothing yet (the set bonus); any other worn piece that adds nothing
			// is left sealed, so no Ancient Adena is spent or kept for it.
			final int gain = fromBag ? wearGain(bot, unseal.productId(), context) : wornUnsealRank(bot, unseal, context);
			final int worth = (fromBag || !ofWornSet(bot, unseal, context) || !chestUnsealing(bot, unseal, context, planned)) ? gain : Math.max(1, gain);
			if (!fromBag && (worth <= 0))
			{
				continue;
			}
			final long budget = rawUpgradeBudget(bot, bot.getAdena() + (unseal.ancientAdena() * aaPrice) + sealedSell, context);
			if (!MammonRules.pays(worth, unseal.ancientAdena(), aaPrice, sealedSell, product.sellPrice(), budget))
			{
				continue;
			}
			if ((best == null) || (gain > bestGain) || ((gain == bestGain) && (unseal.ancientAdena() < best.ancientAdena())))
			{
				best = unseal;
				bestGain = gain;
			}
		}
		return best;
	}

	/** @return how much the unsealed piece beats the gear a bot wears with the sealed one taken off (the unsealed one goes in its place), 0 when it would not put it on */
	private static int wornUnsealGain(ColdBot bot, MammonRules.Unseal unseal, Context context)
	{
		final GearShop shop = context.gear();
		final LivingGear.Piece product = shop.items().piece(unseal.productId());
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		if ((product == null) || (bot.getGear() == null) || !shop.wearable(unseal.productId()) || !gear.values().remove(Integer.valueOf(unseal.sealedId())))
		{
			return 0;
		}
		final List<LivingGear.Change> worn = wearDrops(bot, shop, gear, List.of(product), withEnchants(bot, shop.items()));
		return worn.isEmpty() ? 0 : Math.max(0, worn.get(0).gain());
	}

	/**
	 * @return whether the unsealed piece is the chest of an armor set the bot wears, or a piece of it: the worn chest's set, or, for a sealed chest, the set
	 *         of the chest Mammon unseals it into (a sealed set worn and unsealed piece by piece)
	 */
	private static boolean ofWornSet(ColdBot bot, MammonRules.Unseal unseal, Context context)
	{
		final GearShop shop = context.gear();
		final Integer chest = gearOf(bot).get(LivingGear.Slot.CHEST);
		if (chest == null)
		{
			return false;
		}
		final List<Integer> heads = new ArrayList<>(List.of(chest));
		for (MammonRules.Unseal other : shop.unseals())
		{
			if (other.sealedId() == chest)
			{
				heads.add(other.productId());
			}
		}
		for (int head : heads)
		{
			if (shop.items().setChest(head) && ((head == unseal.productId()) || shop.items().inSet(head, unseal.productId())))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * @return whether a worn piece of the worn set may count the set bonus ({@link #ofWornSet}): it is the worn chest itself, or that chest is already
	 *         unsealed, or its unsealing is planned; else a sealed chest that stays sealed would have its pieces unsealed for nothing
	 */
	private static boolean chestUnsealing(ColdBot bot, MammonRules.Unseal unseal, Context context, Map<Integer, Integer> planned)
	{
		final Integer chest = gearOf(bot).get(LivingGear.Slot.CHEST);
		if ((chest == null) || (unseal.sealedId() == chest) || (planned.getOrDefault(chest, 0) > 0))
		{
			return true;
		}
		for (MammonRules.Unseal other : context.gear().unseals())
		{
			if (other.sealedId() == chest)
			{
				return false; // the chest is sealed and not (yet) planned
			}
		}
		return true;
	}

	/** @return how much the unsealed piece adds to the slot the sealed one fills, as the slot stands (0 or more; the stats are the same, a completed set counts) */
	private static int wornUnsealRank(ColdBot bot, MammonRules.Unseal unseal, Context context)
	{
		final GearShop shop = context.gear();
		final LivingGear.Piece product = shop.items().piece(unseal.productId());
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		for (Map.Entry<LivingGear.Slot, Integer> worn : gear.entrySet())
		{
			if ((product != null) && (worn.getValue() == unseal.sealedId()))
			{
				return Math.max(0, LivingGear.gain(gear, worn.getKey(), product, fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel()), shop.items()));
			}
		}
		return 0;
	}

	/** @return whether it took a worn copy of the piece off into its bag (the unsealing takes it from there; the unsealed piece is put on after) */
	private static boolean takeOff(ColdBot bot, int itemId, GearShop shop)
	{
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		if ((bot.getGear() == null) || !gear.values().remove(Integer.valueOf(itemId)))
		{
			return false;
		}
		setGear(bot, gear, shop);
		bot.getItems().takeIn(itemId, 1L);
		return true;
	}

	/** @return the trip this bot would make to the Blacksmith now (he is spawned, the bot may use him and has a piece to unseal and the Ancient Adena for it), else null */
	private static MammonTrip mammonTrip(ColdBot bot, Context context)
	{
		final Point at = mammonSpot(bot);
		if (at == null)
		{
			return null;
		}
		final ZoneCatalog.Island island = context.catalog().islandAt(at);
		final Zone zone = (island == null) ? null : context.catalog().zone(island.name());
		if ((zone == null) || !zone.isSevenSigns() || (nextUnseal(bot, context, bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L)) == null))
		{
			return null;
		}
		return new MammonTrip(at, zone);
	}

	/** @return the way from this town to the dungeon where the Blacksmith stands, when the bot has a trip, may enter, suits the dungeon and can pay the gatekeeper, else null */
	static ZoneChooser.Choice mammonWay(ColdBot bot, Town town, long now, Context context)
	{
		final MammonTrip trip = mammonTrip(bot, context);
		return (trip == null) ? null : mammonRoute(bot, trip, town, now, context);
	}

	/** @return the way to the trip's dungeon from a town, or null when the bot may not enter it, does not suit it, avoids it, or cannot pay the gatekeeper */
	private static ZoneChooser.Choice mammonRoute(ColdBot bot, MammonTrip trip, Town town, long now, Context context)
	{
		if ((town == null) || !mayEnter(bot, trip.zone()) || !trip.zone().suits(bot.getLevel()) || bot.getRisk().avoids(trip.zone().name(), now))
		{
			return null;
		}
		final ZoneChooser.Choice way = ZoneChooser.route(trip.zone(), town, context.catalog(), freeTeleport(bot, context));
		return ((way != null) && (way.fee() <= bot.getAdena())) ? way : null;
	}

	/**
	 * @return whether the bot could go to the Blacksmith now if it held the Ancient Adena: he is spawned and it may use him, and from its town (or the one nearest
	 *         where it stands) it may enter his dungeon, suits it and can pay the way. What the bot keeps for an unsealing it could not make is sold instead.
	 */
	static boolean reachable(ColdBot bot, Context context, long now)
	{
		final Point at = mammonSpot(bot);
		if (at == null)
		{
			return false;
		}
		final ZoneCatalog.Island island = context.catalog().islandAt(at);
		final Zone zone = (island == null) ? null : context.catalog().zone(island.name());
		if ((zone == null) || !zone.isSevenSigns())
		{
			return false;
		}
		final Town town = (bot.getTown() != null) ? context.catalog().town(bot.getTown()) : context.catalog().nearestTown(point(bot));
		return mammonRoute(bot, new MammonTrip(at, zone), town, now, context) != null;
	}

	/**
	 * @return whether a bot on its way to the Blacksmith has lost him: he despawned, moved to another dungeon or spot, or the bot can no longer pay or use him
	 * @param bot a bot with the {@link ColdLife#MAMMON} activity
	 */
	public static boolean mammonGone(ColdBot bot, Context context)
	{
		final MammonTrip trip = mammonTrip(bot, context);
		return (trip == null) || !trip.zone().name().equals(bot.getZone()) || (bot.getLeg() == null) || (bot.getLeg().to().distance(trip.at()) > MAMMON_REACH);
	}

	/**
	 * A bot that has just reached the dungeon where the Blacksmith stands, with a piece to unseal, walks to him from where it arrived (the walk is timed from his real spot).
	 * shortcut: a bot already hunting in a dungeon when he moves in does not notice until its next arrival there, upgrade by looking each hunting hour.
	 * @return whether it set off
	 */
	static boolean startMammon(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final MammonTrip trip = mammonTrip(bot, context);
		if ((trip == null) || !trip.zone().name().equals(bot.getZone()))
		{
			return false;
		}
		final TravelLeg walk = TravelLeg.walk(point(bot), trip.at(), now, context.travel().moveSpeed());
		bot.setActivity(MAMMON);
		bot.setLeg(walk);
		events.add(new DecisionLog.Event(null, "Sets off for the Blacksmith of Mammon in " + trip.zone().name() + " (about " + minutes(walk.durationMs()) + ") with " + DecisionLog.num(bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L)) + " Ancient Adena to unseal gear"));
		return true;
	}

	/**
	 * At the Blacksmith: the server's multisell entry takes the sealed piece and its Ancient Adena and gives the unsealed piece, for as many as it can pay and
	 * that pay. A worn sealed piece is taken off into the bag just before its exchange and the unsealed piece put on after it ({@link ColdLife#wearSaved}): a live body
	 * swaps the one for the other when the row's gear changes, so nothing is made twice. The costs are taken first; the one exchange is done in the row, for a live bot as well (a hot bot's bag is its row, as at the priest), so a handoff
	 * cannot do it twice. If he has moved on in the hour it took to get there, it keeps its Ancient Adena and the sealed gear and goes on hunting.
	 */
	static void finishMammon(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		bot.setLeg(null);
		bot.setActivity(HUNTING);
		final MammonTrip trip = mammonTrip(bot, context);
		if ((trip == null) || !trip.zone().name().equals(bot.getZone()) || (point(bot).distance(trip.at()) > MAMMON_REACH))
		{
			events.add(new DecisionLog.Event(null, "The Blacksmith of Mammon was not where it went in " + bot.getZone() + " any more (he moves every hour); keeps its Ancient Adena and sealed gear"));
			return;
		}
		final GearShop shop = context.gear();
		final long aaPrice = shop.ancientAdenaPrice();
		boolean any = false;
		for (MammonRules.Unseal unseal = nextUnseal(bot, context, bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L)); unseal != null; unseal = nextUnseal(bot, context, bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L)))
		{
			if (!bot.getItems().remove(SevenSignsRules.ANCIENT_ADENA, unseal.ancientAdena()))
			{
				break;
			}
			if (((bot.getItems().held().getOrDefault(unseal.sealedId(), 0L) <= 0L) && !takeOff(bot, unseal.sealedId(), shop)) || !bot.getItems().remove(unseal.sealedId(), 1L))
			{
				bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, unseal.ancientAdena()); // not held after all: nothing is taken
				break;
			}
			bot.getItems().takeIn(unseal.productId(), 1L);
			EconomyLedger.get().move(EconomyLedger.Move.UNSEALED, MAMMON_LEDGER, unseal.sealedId(), 1L, unseal.ancientAdena() * aaPrice);
			final LivingGear.Piece product = shop.items().piece(unseal.productId());
			events.add(new DecisionLog.Event(null, "Had the Blacksmith of Mammon unseal " + ((product == null) ? ("item " + unseal.productId()) : product.name()) + " for " + DecisionLog.num(unseal.ancientAdena()) + " Ancient Adena"));
			wearSaved(bot, context, events);
			any = true;
		}
		if (any)
		{
			refreshWorth(bot, context);
		}
	}

	/**
	 * The Merchant of Mammon, seen from a town visit (before the loot is sold): a bot with the Ancient Adena for his cheapest good looks at what he sells. It buys
	 * only what the bot economy already wants, below the market price ({@link MammonRules#merchantBuys}); nothing he sells qualifies at this server's prices, and the
	 * log says so.
	 * shortcut: the trip to the Merchant is not built; if a good ever qualifies the log says it would buy it, and nothing is bought, upgrade by a Necropolis trip like the Blacksmith's.
	 */
	static void lookAtMerchantOfMammon(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final MammonDesk desk = _mammon;
		final GearShop shop = context.gear();
		final SevenSignsRules.State state = signsState();
		if ((desk == null) || (shop == null) || (state == null) || (bot.getId() < 0) || (desk.merchant() == null) || !MammonRules.mayUse(desk.strict(), state.winner(), state.avariceOwner(), bot.getSignsCabal()))
		{
			return;
		}
		final long aa = bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L);
		final long aaPrice = shop.ancientAdenaPrice();
		boolean affordable = false;
		for (MammonRules.Good good : shop.merchantGoods())
		{
			if (!MammonRules.canAfford(aa, good.ancientAdena()))
			{
				continue;
			}
			affordable = true;
			final LivingGear.Piece piece = shop.items().piece(good.productId());
			final boolean wanted = shop.mammonWanted(good.productId()) || ((piece != null) && (wearGain(bot, good.productId(), context) > 0));
			if (MammonRules.merchantBuys(wanted, good.ancientAdena(), aaPrice, good.extra(), good.market()))
			{
				events.add(new DecisionLog.Event("mammon-merchant", "Could buy " + good.name() + " from the Merchant of Mammon for " + DecisionLog.num(good.ancientAdena()) + " Ancient Adena, but the trip to him is not built"));
				return;
			}
		}
		if (affordable)
		{
			events.add(new DecisionLog.Event("mammon-merchant", "Skips the Merchant of Mammon: nothing he sells that it can pay for in Ancient Adena is something the bot economy buys at under its market price"));
		}
	}

	/**
	 * The server put a live bot's body out of its dungeon (its own ejection at a period change, a tie at the results included): the row goes to
	 * the nearest town as the body did.
	 */
	public static void ejected(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final Zone zone = context.catalog().zone(bot.getZone());
		if ((zone != null) && zone.isSevenSigns())
		{
			thrownOut(bot, zone, now, context, events);
		}
	}

	/** The server threw the bot out of its dungeon (a period began that shuts its side out): it stands in the nearest town. */
	static void thrownOut(ColdBot bot, Zone zone, long now, Context context, List<DecisionLog.Event> events)
	{
		sentBack(bot, zone, "the server teleported it to ", now, context, events);
	}

	private static void sentBack(ColdBot bot, Zone zone, String how, long now, Context context, List<DecisionLog.Event> events)
	{
		final Town town = townFor(bot, zone, context.catalog());
		if (town == null)
		{
			return;
		}
		events.add(new DecisionLog.Event(null, "The Seven Signs shut its side out of " + zone.name() + ": " + how + town.name()));
		bot.setTown(town.name());
		moveTo(bot, town.arrival());
		arriveInTown(bot, now, context, events, false);
	}

	/**
	 * @return the Ancient Adena the priestess' hunting-grounds hop costs this bot: the cheaper price for a Gnosis member of the winning side in the
	 *         validation period (HuntingGroundsTeleport.java, the {@code check} that picks low_ or hg_), else the ordinary one
	 */
	static long priestPrice(ColdBot bot, ZoneCatalog.Teleport hop)
	{
		final SevenSignsRules.State state = signsState();
		final boolean low = (state != null) && (state.period() == SevenSignsRules.PERIOD_SEAL_VALIDATION) && (state.gnosisOwner() == bot.getSignsCabal()) && (bot.getSignsSeal() == SevenSignsRules.SEAL_GNOSIS);
		return low ? hop.ancientLow() : hop.ancient();
	}

	/**
	 * A member holding the Ancient Adena takes its priest's hop in this town (SignsPriest.java:696, case 11; the Priest of Dawn and the Dusk priestess of a
	 * town share one list in HuntingGroundsTeleport) instead of the gatekeeper's way
	 * when it lands it nearer the Dungeon Gatekeeper than the walk from where the gatekeeper's way leaves it.
	 * shortcut: the walk to its priest inside the town takes no time, like the other priest visit; upgrade by walking to {@code town.priestFor(side)} first.
	 */
	static ZoneChooser.Choice priestHop(ColdBot bot, ZoneChooser.Choice choice, Town town, Context context)
	{
		final Zone zone = choice.zone();
		final ZoneCatalog.Teleport hop = (choice.way() == ZoneChooser.Way.ENTRANCE) ? zone.teleportFrom(town.name()) : null;
		if ((hop == null) || (town.priestFor(bot.getSignsCabal()) == null) || !isMember(bot, signsState()) || (bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) < priestPrice(bot, hop)))
		{
			return choice;
		}
		final Point gate = zone.entrance().gate();
		final Point gatekeeperStart = town.name().equals(choice.viaTown()) ? point(bot) : choice.arrival();
		return (hop.arrival().distance(gate) < gatekeeperStart.distance(gate)) ? new ZoneChooser.Choice(zone, ZoneChooser.Way.PRIEST, null, 0L, hop.arrival()) : choice;
	}

	/**
	 * At the Dungeon Gatekeeper: his teleport is free (DungeonGatekeeper.java doTeleport) when the Seven Signs let the bot in
	 * ({@link SevenSignsRules#mayBeIn}), and it lands inside the dungeon and walks to its spot; else he turns it away (cata_no and necro_no) and it
	 * goes back to the nearest town.
	 */
	static void enterDungeon(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final Zone zone = context.catalog().zone(bot.getZone());
		if ((zone == null) || (zone.entrance() == null))
		{
			bot.setLeg(null);
			bot.setActivity(HUNTING);
			return;
		}
		if (!mayEnter(bot, zone))
		{
			sentBack(bot, zone, "the Dungeon Gatekeeper turned it away and it went back to ", now, context, events);
			return;
		}
		final Point spot = zone.spots().get(context.random().nextInt(zone.spots().size()));
		moveTo(bot, zone.entrance().landing());
		bot.setActivity(TO_ZONE);
		bot.setLeg(TravelLeg.walk(zone.entrance().landing(), spot, now, context.travel().moveSpeed()));
		events.add(new DecisionLog.Event(null, "The Dungeon Gatekeeper let it into " + zone.name()));
	}

	/**
	 * At the Fishing Guild member of the town a bot opens the fish and chests that are worth opening, exchanges the oil, scales, gems and bones that
	 * are worth more as proofs than sold, and learns the Expand Inventory / Expand Storage level its proofs pay for ({@link FishRewards}). It exchanges only when its bag is crowded
	 * (nearly as full as the share that sends it to town) or it already holds proofs; skills not tracked: nothing but a sale.
	 */
	// shortcut: every town counts as having a Fishing Guild member and a hot bot does not walk to him (the row settles it in place), upgrade when guild NPC locations are in the catalog
	// shortcut: proofs are kept forever by a bot below level 10 or with every level learned, upgrade to selling them if that piles up
	static void fishingGuild(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final Storage storage = context.storage();
		final FishRewards.Data data = ((storage == null) || !_fishRewards) ? null : storage.fishRewards();
		if ((data == null) || bot.getItems().isEmpty())
		{
			return;
		}
		final BotItems.Catalog catalog = storage.catalog();
		final Map<Integer, Integer> known = SkillPlanner.decode(bot.getSkills());
		final boolean pressed = bot.getItems().held().getOrDefault(FishRewards.PROOF, 0L) > 0L || (bot.getItems().carriedSlots(catalog) >= Math.max(1.0, Math.ceil(storage.carryLimit(bot) * storage.townAt())));
		final FishRewards.Bag bag = new FishRewards.Bag()
		{
			@Override
			public long held(int itemId)
			{
				return bot.getItems().held().getOrDefault(itemId, 0L);
			}
			
			@Override
			public void take(int itemId, long count)
			{
				bot.getItems().remove(itemId, count);
			}
			
			@Override
			public void give(int itemId, long count)
			{
				bot.getItems().takeIn(itemId, count);
			}
		};
		final FishRewards.Result done = FishRewards.visit(data, bag, itemId -> Math.max(0L, catalog.vendorPrice(itemId)), known, bot.getLevel(), pressed, bot.getItems().held().keySet(), context.random());
		if (!done.any())
		{
			return;
		}
		if (!done.opened().isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Opened " + describe(done.opened(), storage) + " in " + town.name() + " into " + (done.got().isEmpty() ? "nothing" : describe(done.got(), storage)) + ": worth more than selling them"));
		}
		if (!done.exchanged().isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Exchanged " + describe(done.exchanged(), storage) + " at the Fisherman in " + town.name() + " for " + DecisionLog.num(done.proofs()) + " Proof of Catching a Fish: worth more than selling them"));
		}
		for (FishRewards.Step step : done.learned())
		{
			final boolean bag1 = step.skillId() == FishRewards.INVENTORY_SKILL;
			events.add(new DecisionLog.Event(null, "Used " + DecisionLog.num(step.proofs()) + " Proof of Catching a Fish for " + (bag1 ? "Expand Inventory " : "Expand Storage ") + step.level() + ": " + (bag1 ? "bag" : "warehouse") + " +" + FishRewards.SLOTS_PER_LEVEL + " slots (" + (step.level() * FishRewards.SLOTS_PER_LEVEL) + " in all)"));
		}
		if (!done.learned().isEmpty())
		{
			bot.setSkills(SkillPlanner.encode(known));
		}
		refreshWorth(bot, context);
	}

	/**
	 * Hands each piece of gear in the loot to the member who would put it on and gains the most from it, as players roll for
	 * a piece they need (FPC-353). A piece its owner already wants stays with it; a piece nobody can use stays where the
	 * even split put it, to be sold.
	 * @param loot per member, the drops (moved in place)
	 * @param members the members, in the same order
	 * @param life the world
	 */
	public static void fitRaidGear(List<List<RaidLoot.Drop>> loot, List<ColdBot> members, ColdLife.Context life)
	{
		for (int owner = 0; owner < loot.size(); owner++)
		{
			final List<RaidLoot.Drop> mine = loot.get(owner);
			for (int k = mine.size() - 1; k >= 0; k--)
			{
				final RaidLoot.Drop drop = mine.get(k);
				if ((drop.itemId() == DropYield.ADENA) || (ColdLife.wearGain(members.get(owner), drop.itemId(), life) > 0))
				{
					continue;
				}
				int best = -1;
				int bestGain = 0;
				for (int i = 0; i < members.size(); i++)
				{
					final int gain = (i == owner) ? 0 : ColdLife.wearGain(members.get(i), drop.itemId(), life);
					if (gain > bestGain)
					{
						best = i;
						bestGain = gain;
					}
				}
				if (best >= 0)
				{
					mine.remove(k);
					loot.get(best).add(drop);
				}
			}
		}
	}

	/**
	 * Puts on a piece of raid loot when it beats what the bot wears (FPC-353): the piece it takes off goes into its bag (or,
	 * without item storage, to its loot value) to sell or keep on its town visit like any find.
	 * @return whether it put the piece on
	 */
	public static boolean wearRaidPiece(ColdBot bot, int itemId, Context context, List<DecisionLog.Event> events)
	{
		if (wearGain(bot, itemId, context) <= 0)
		{
			return false;
		}
		final GearShop shop = context.gear();
		final LivingGear.Items items = withEnchants(bot, shop.items()); // its +N pieces count, as findDrops weighs them
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		final List<LivingGear.Change> worn = wearDrops(bot, shop, gear, List.of(shop.items().piece(itemId)), items);
		if (worn.isEmpty())
		{
			return false;
		}
		for (int removed : worn.get(0).removed())
		{
			if (context.storage() != null)
			{
				bot.getItems().takeIn(removed, 1L);
			}
			else
			{
				final LivingGear.Piece old = items.piece(removed);
				bot.setLoot(Math.min(ColdEconomy.MAX_ADENA, bot.getLoot() + ((old == null) ? 0L : old.sellPrice())));
			}
		}
		setGear(bot, gear, shop);
		events.add(new DecisionLog.Event(null, "Took " + LivingGear.describe(worn.get(0), fit) + " from the raid and put it on"));
		return true;
	}

	/**
	 * @param bot a bot
	 * @param catalog the zones
	 * @return whether the ground its zone belongs to has a hunting spot within reach of the Beast Farm's beasts (any area of the ground counts, as areas share the ground)
	 */
	public static boolean huntsBeastFarm(ColdBot bot, ZoneCatalog catalog)
	{
		final ZoneCatalog.Zone zone = (bot.getZone() == null) ? null : catalog.zone(bot.getZone());
		if (zone == null)
		{
			return false;
		}
		for (ZoneCatalog.Zone part : catalog.groundOf(zone.ground()))
		{
			for (ZoneCatalog.Point spot : part.spots())
			{
				if (BeastFeeding.nearFarm(spot.x(), spot.y()))
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * The Golden Spices a bot buys on a town visit (cold and hot alike): see {@link BeastFeeding#toBuy}. The spice is the one every stage-0 beast takes.
	 * shortcut: bought with the rest of its town shopping wherever it is, not walked to the Feed Seller (31366, Rune); upgrade with a stop on its errand route.
	 * @param bot the bot
	 * @param context the world
	 * @param price adena a spice costs
	 * @return the spices to buy, 0 for none (not near the farm, no income figure yet, or it does not pay)
	 */
	public static long spicesToBuy(ColdBot bot, Context context, long price)
	{
		if (!huntsBeastFarm(bot, context.catalog()))
		{
			return 0L;
		}
		if ((bot.getKillRate() <= 0.0) || (bot.getIncomeRate() <= 0.0) || (price <= 0L))
		{
			return 0L;
		}
		final double perKill = bot.getIncomeRate() / (bot.getKillRate() * 60.0);
		return BeastFeeding.toBuy(true, bot.getKillRate(), perKill * (1.0 + POTION_EXP_WEIGHT), price, (bot.getIncomeRate() * POTION_SPEND_SHARE) / price, bot.getItems().held().getOrDefault(BeastFeeding.GOLDEN_SPICE, 0L), bot.getAdena());
	}

	/** @return whether the exchange is a town blacksmith's, or Mammon's (it takes Ancient Adena) while he is spawned and talks to the bot, never for a player's own character ({@link #mammonSpot}) */
	static boolean mammonOpen(ColdBot bot, LivingGear.Smithing smithing)
	{
		return (smithing.ancientAdena() <= 0L) || (mammonSpot(bot) != null);
	}
}
