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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.config.PvpConfig;
import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.KarmaLossData;
import org.l2jmobius.gameserver.managers.CursedWeaponsManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.stats.Formulas;

/**
 * Player killing among the bots, one pass every {@link #PASS_INTERVAL_MS}. The rules are {@link ColdKarma}'s.
 * <ul>
 * <li>Cold: a PK-prone bot hunting in a zone with a weaker lone bot may strike it; the win is rolled on their levels like a clan war skirmish
 * ({@link ClanGrudges#skirmishWinChance}), the loser dies, and a won strike on a victim that did not hit back first is a PK: the server's karma gain, PK
 * count and red name.</li>
 * <li>Hot: a PK-prone live bot attacks a weaker lone bot in sight ({@code PhantomManager.livingStrike}); the server does the rest (flag, karma, drops).</li>
 * <li>Every cold red name: karma is worked off by the experience it gains, a death takes a quarter of it and may drop items; the town guards kill it on
 * arrival ({@code ColdLife.arriveInTown}). A hot bot's character lives all of this for real, and its row reads karma and PK count back at capture.</li>
 * </ul>
 */
final class LivingPk
{
	private static final Logger LOGGER = Logger.getLogger(LivingPk.class.getName());

	/** Time between two passes, in LivingClock (sim) time like the {@code now} the resolver passes in. shortcut: a round number, not a measured rate; upgrade by tuning BotPkChancePercent against how often the live population meets. */
	static final long PASS_INTERVAL_MS = 10L * 60_000L;

	private final ColdBotDao _dao;
	private final Random _random;
	private final PvpReferee _referee;
	private final Map<Long, long[]> _seen = new HashMap<>(); // bot id -> {total experience, deaths, hot runs} at the last pass
	private long _nextPassAt;

	LivingPk(ColdBotDao dao, Random random, PvpReferee referee)
	{
		_dao = dao;
		_random = random;
		_referee = referee;
	}

	/**
	 * One tick of the resolver thread.
	 * @param now the time
	 * @param bots the bots
	 * @param life the world, or null to play nothing
	 */
	void tick(long now, List<ColdBot> bots, ColdLife.Context life)
	{
		if ((life == null) || (now < _nextPassAt))
		{
			return;
		}
		_nextPassAt = now + PASS_INTERVAL_MS;
		try
		{
			for (ColdBot bot : bots)
			{
				upkeep(bot, now);
			}
			if (ColdKarma.chancePercent() > 0.0)
			{
				coldStrikes(now, bots, life);
				hotStrikes(bots, now);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: the PK pass failed: " + e.getMessage(), e);
		}
	}

	/** A cold red name since the last pass: the karma its experience worked off, and what its deaths cost (a hot bot's character does both itself). */
	private void upkeep(ColdBot bot, long now)
	{
		final long total = ExperienceData.getInstance().getExpForLevel(bot.getLevel()) + bot.getExpIntoLevel();
		final long[] last = _seen.put(bot.getId(), new long[]
		{
			total,
			bot.getDeaths(),
			bot.getHotRuns()
		});
		// A pass that spanned a hot run counts nothing: the character took those deaths and that experience under the server's own rules (the row reads the karma back).
		if ((last == null) || !ColdKarma.coldSince((int) last[2], bot.getHotRuns(), bot.isHotLock()) || (bot.getKarma() <= 0))
		{
			return;
		}
		synchronized (bot)
		{
			if (bot.isHotLock())
			{
				return; // turned hot meanwhile: its character owns the karma now
			}
			workOff(bot, now, total, last);
		}
	}

	private void workOff(ColdBot bot, long now, long total, long[] last)
	{
		final List<DecisionLog.Event> events = new ArrayList<>();
		final long gained = total - last[0];
		if (gained > 0L)
		{
			final int lost = ColdKarma.lostByExp(gained, RatesConfig.RATE_KARMA_LOST, KarmaLossData.getInstance().getModifier(bot.getLevel()));
			if (lost > 0)
			{
				bot.setKarma(bot.getKarma() - lost);
				events.add(new DecisionLog.Event(null, "Its experience worked off " + lost + " karma" + ((bot.getKarma() > 0) ? (", " + bot.getKarma() + " left") : ": no longer a red name")));
				if (bot.getKarma() == 0)
				{
					LOGGER.info("LivingPopulation: " + bot.getName() + " worked off its karma (PK count " + bot.getPkKills() + ").");
				}
			}
		}
		for (long deaths = bot.getDeaths() - last[1]; (deaths > 0) && (bot.getKarma() > 0); deaths--)
		{
			died(bot, events);
		}
		if (!events.isEmpty())
		{
			bot.getDecisions().addTick(now, events);
			bot.setUpdatedAt(now);
			_dao.update(bot);
		}
	}

	/** Player.doDie for a red name: the drops (Player.onDieDropItem), then a quarter of the karma goes. */
	private void died(ColdBot bot, List<DecisionLog.Event> events)
	{
		final Map<LivingGear.Slot, Integer> gear = (bot.getGear() == null) ? null : LivingGear.decode(bot.getGear());
		final List<ColdKarma.Piece> pieces = new ArrayList<>();
		final Map<Integer, LivingGear.Slot> worn = new HashMap<>();
		if (gear != null)
		{
			gear.forEach((slot, itemId) ->
			{
				if (itemId > 0)
				{
					pieces.add(new ColdKarma.Piece(itemId, true, slot == LivingGear.Slot.WEAPON));
					worn.put(itemId, slot);
				}
			});
		}
		bot.getItems().carried().keySet().forEach(itemId -> pieces.add(new ColdKarma.Piece(itemId, false, false)));
		pieces.removeIf(piece -> !droppable(piece.itemId()));
		final ColdKarma.DropRates rates = new ColdKarma.DropRates(RatesConfig.KARMA_RATE_DROP, RatesConfig.KARMA_RATE_DROP_EQUIP, RatesConfig.KARMA_RATE_DROP_EQUIP_WEAPON, RatesConfig.KARMA_RATE_DROP_ITEM, RatesConfig.KARMA_DROP_LIMIT, PvpConfig.KARMA_PK_LIMIT);
		final List<ColdKarma.Piece> dropped = ColdKarma.dropped(_random, bot.getKarma(), bot.getPkKills(), rates, pieces);
		// shortcut: a piece worn in two slots (two rings, two earrings) maps to one slot, so only one of them can drop; upgrade by keying the pieces by slot
		// shortcut: what a red name drops is lost (the server leaves it on the floor for anyone), shadow and time-limited pieces are not told apart, and shots, potions and arrows (kept as counts on the row) never drop; upgrade by putting the drops on the ground for the killer
		for (ColdKarma.Piece piece : dropped)
		{
			if (piece.worn() && (gear != null))
			{
				gear.remove(worn.get(piece.itemId()));
			}
			else
			{
				bot.getItems().remove(piece.itemId(), bot.getItems().carried().getOrDefault(piece.itemId(), 0L));
			}
		}
		if (!dropped.isEmpty())
		{
			if (gear != null)
			{
				bot.setGear(LivingGear.encode(gear));
			}
			events.add(new DecisionLog.Event(null, "Died as a red name and dropped " + dropped.size() + " items (ids " + dropped.stream().map(piece -> String.valueOf(piece.itemId())).toList() + ")"));
			LOGGER.info("LivingPopulation: " + bot.getName() + " died with karma " + bot.getKarma() + " and PK count " + bot.getPkKills() + " and dropped " + dropped.size() + " items.");
		}
		bot.setKarma(ColdKarma.afterDeath(bot.getKarma()));
		events.add(new DecisionLog.Event(null, "Its death took a quarter of its karma: " + bot.getKarma() + " left"));
	}

	/** Player.onDieDropItem's filter: not shadow, time-limited, quest, non-dropable or listed items, no pet items the bot keeps, no cursed or hero weapons. */
	private static boolean droppable(int itemId)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		if (item == null)
		{
			return false;
		}
		final boolean listed = (Arrays.binarySearch(PvpConfig.KARMA_LIST_NONDROPPABLE_ITEMS, itemId) >= 0) || (Arrays.binarySearch(PvpConfig.KARMA_LIST_NONDROPPABLE_PET_ITEMS, itemId) >= 0);
		final boolean petItem = ColdLife.PET_ITEMS.contains(itemId) || ColdLife.PET_FOODS.contains(itemId) || ColdLife.PET_REVIVE_ITEMS.contains(itemId);
		return ColdKarma.mayDrop(item.isDropable(), item.getType2() == ItemTemplate.TYPE2_QUEST, item.getDuration() > 0, item.getTime() > 0, item.isHeroItem() || CursedWeaponsManager.getInstance().isCursed(itemId), listed, petItem);
	}

	/**
	 * PK-prone cold bots hunting a zone with a weaker lone cold bot may strike it.
	 * shortcut: the zone is not checked for PvP, siege or peace rules (the server gives no PK in a PvP or siege zone, and lostByExp's no-karma-work-off in a PvP zone is skipped too); upgrade by reading the zone's type from the catalog.
	 * shortcut: a clanmate is spared but an ally is not (a live bot spares both); upgrade by reading the clans' alliance.
	 */
	private void coldStrikes(long now, List<ColdBot> bots, ColdLife.Context life)
	{
		final Map<String, List<ColdBot>> zones = new HashMap<>();
		for (ColdBot bot : bots)
		{
			if ((bot.getZone() != null) && !bot.isHotLock() && (bot.getParty() == 0L) && ColdLife.isHunting(bot.getActivity()))
			{
				zones.computeIfAbsent(bot.getZone(), k -> new ArrayList<>()).add(bot);
			}
		}
		for (Map.Entry<String, List<ColdBot>> zone : zones.entrySet())
		{
			final List<ColdBot> here = zone.getValue();
			for (ColdBot killer : new ArrayList<>(here))
			{
				if (!_referee.free(killer.getId(), now) || !ColdKarma.prone(killer.getTraits()))
				{
					continue;
				}
				final List<ColdBot> victims = new ArrayList<>();
				for (ColdBot other : here)
				{
					if ((other != killer) && _referee.free(other.getId(), now) && ColdKarma.mayStrike(killer.getLevel(), other.getLevel(), other.getKarma(), false, (killer.getClanId() > 0) && (killer.getClanId() == other.getClanId())))
					{
						victims.add(other);
					}
				}
				if (!ColdKarma.strikes(true, !victims.isEmpty(), ColdKarma.chancePercent(), _random.nextDouble()))
				{
					continue;
				}
				final ColdBot victim = victims.get(_random.nextInt(victims.size()));
				strike(killer, victim, zone.getKey(), now, life);
			}
		}
	}

	private void strike(ColdBot killer, ColdBot victim, String zone, long now, ColdLife.Context life)
	{
		final PvpReferee.Verdict verdict = _referee.fight(_random, now, List.of(killer), List.of(victim), killer.getLevel(), 0, victim.getLevel(), 0);
		if (verdict == null)
		{
			return; // one of them took another fight or penalty in this pass
		}
		final double win = verdict.chance();
		final boolean killerWins = verdict.firstWins();
		final boolean pk = killerWins && ColdKarma.diedUnflagged(win, _random.nextDouble());
		final ColdBot loser = killerWins ? victim : killer;
		final ColdBot winner = killerWins ? killer : victim;
		if (winner.isHotLock())
		{
			_referee.release(List.of(killer, victim));
			return;
		}
		synchronized (loser)
		{
			if (loser.isHotLock() || !ColdLife.isHunting(loser.getActivity()))
			{
				_referee.release(List.of(killer, victim));
				return;
			}
			final List<DecisionLog.Event> events = new ArrayList<>();
			ColdLife.lostClash(loser, killerWins ? (killer.getName() + " (a player killer) in " + zone) : (victim.getName() + ", whom it attacked in " + zone), life, events);
			loser.getDecisions().addTick(now, events);
			loser.setUpdatedAt(now);
			_dao.update(loser);
		}
		synchronized (winner)
		{
			if (winner.isHotLock())
			{
				return; // turned hot meanwhile: its character is not given a PK it did not make
			}
			if (killerWins)
			{
				final boolean flaggedVictim = !pk;
				if (pk)
				{
					final int gain = Formulas.calculateKarmaGain(killer.getPkKills(), false);
					killer.setKarma(killer.getKarma() + gain);
					killer.setPkKills(killer.getPkKills() + 1);
					_seen.put(killer.getId(), new long[]
					{
						ExperienceData.getInstance().getExpForLevel(killer.getLevel()) + killer.getExpIntoLevel(),
						killer.getDeaths(),
						killer.getHotRuns()
					}); // what came before it turned red is not a red name's death or experience
					killer.getDecisions().add(now, null, "Killed " + victim.getName() + " (level " + victim.getLevel() + ") in " + zone + ": a PK, +" + gain + " karma (" + killer.getKarma() + "), PK count " + killer.getPkKills());
					LOGGER.info("LivingPopulation: PK: " + killer.getName() + " (level " + killer.getLevel() + ") killed " + victim.getName() + " (level " + victim.getLevel() + ") in " + zone + ", karma +" + gain + " to " + killer.getKarma() + ", PK count " + killer.getPkKills() + ".");
				}
				else if (flaggedVictim)
				{
					killer.getDecisions().add(now, null, "Killed " + victim.getName() + " (level " + victim.getLevel() + ") in " + zone + " after it hit back: a PvP kill, no PK");
					LOGGER.info("LivingPopulation: PvP kill: " + killer.getName() + " killed " + victim.getName() + " in " + zone + " after it hit back (no PK).");
				}
			}
			else
			{
				winner.getDecisions().add(now, null, "Beat " + killer.getName() + " (level " + killer.getLevel() + "), who attacked it in " + zone);
				LOGGER.info("LivingPopulation: " + killer.getName() + " attacked " + victim.getName() + " in " + zone + " and fell to it.");
			}
			winner.setUpdatedAt(now);
			_dao.update(winner);
		}
	}

	/** PK-prone live bots may attack a weaker lone bot in sight (the server's own flag, karma and drop rules do the rest). */
	private void hotStrikes(List<ColdBot> bots, long now)
	{
		Map<Long, Player> live = null;
		for (ColdBot bot : bots)
		{
			if (!bot.isHotLock() || !_referee.free(bot.getId(), now) || !ColdKarma.prone(bot.getTraits()) || !ColdKarma.strikes(true, true, ColdKarma.chancePercent(), _random.nextDouble()))
			{
				continue;
			}
			if (live == null)
			{
				live = PhantomManager.getInstance().livingPopulationPhantoms();
			}
			final Player attacker = live.get(bot.getId());
			if (attacker == null)
			{
				continue;
			}
			// The phantom tick (pvpCombat) picks the target and starts the fight on its own thread; this only asks.
			PhantomManager.getInstance().requestLivingStrike(attacker, ColdKarma.againstPlayers(), target ->
			{
				_referee.mark(bot.getId(), LivingClock.now()); // the strike has begun: the bot and a bot victim are claimed
				_referee.mark(PhantomManager.getInstance().livingBotIdOf(target), LivingClock.now());
				bot.getDecisions().add(LivingClock.now(), null, "Attacks " + target.getName() + " (level " + target.getLevel() + ") as a player killer");
				LOGGER.info("LivingPopulation: PK-prone " + attacker.getName() + " (level " + attacker.getLevel() + ") attacks " + target.getName() + " (level " + target.getLevel() + ").");
			});
		}
	}
}
