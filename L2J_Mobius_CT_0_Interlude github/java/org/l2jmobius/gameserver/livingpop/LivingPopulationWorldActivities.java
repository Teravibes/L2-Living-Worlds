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

import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import java.util.concurrent.atomic.AtomicBoolean;
import org.l2jmobius.gameserver.livingpop.LivingPopulationRaidRuntime.SiegeBodies;
import org.l2jmobius.gameserver.livingpop.LivingPopulationRaidRuntime.RaidHost;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import java.util.concurrent.ConcurrentHashMap;
import java.util.HashSet;
import org.l2jmobius.gameserver.model.sevensigns.SevenSignsFestival;
import org.l2jmobius.gameserver.model.sevensigns.SevenSigns;
import org.l2jmobius.gameserver.config.FeatureConfig;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.data.xml.NpcData;
import java.util.logging.Logger;
import java.util.logging.Level;
import java.util.function.IntToLongFunction;
import java.util.TreeMap;
import java.util.Set;
import java.util.Random;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.Collections;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager.PartyStart;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager.ColdSide;
import java.util.ArrayList;
import java.util.List;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.item.ItemTemplate;

/** Existing world activity adapters; all scheduling stays at the original callers. */
final class LivingPopulationWorldActivities
{
	interface Host
	{
		StrifeContest strife();
		AtomicBoolean started();

		SiegeBodies siegeBodies(RaidHost host);
		boolean pvpFree(long botId);
		boolean pvpTryMark(long... botIds);

		int characterOf(ColdBot bot);
		ColdOlympiad.Duelist duelist(ColdBot bot, ColdBot foe, ColdLife.Context life, RaidHost host, SiegeBodies bodies);
		RaidPlanner.Member duelist4(ColdBot bot, RaidDirector.BossInfo reference, ColdLife.Context life, RaidHost host, SiegeBodies bodies);

		List<ColdBot> bots();
		ZoneCatalog catalog();
		TravelConfig travelConfig();
		boolean townStockShops();
		DropYield.Items dropItems(GearCatalog gear);
		long price(int itemId);

		boolean festivalCountsForScore();
		HotColdHandoff handoff();

		int coldModel();
		ColdBotDao dao();
		RaidDirector.Config raidConfig();
		Map<Long, RaidPlanner.Phase> raidShotRate();
		Random random();
		int topLevel();
		List<ColdParty.Member> coldPartyGoing(List<ColdBot> members, PartyStart starts, ColdSide[] sides, Player[] bodies);
		ColdSide coldSide(ColdBot bot, Player body);
		ColdLoop.Start coldStart(ColdBot bot, Player body, ZoneCatalog.Zone zone, ColdSide side, int pack);
		ColdLoop.Start coldStart(ColdBot bot, Player body, ZoneCatalog.Point here, ZoneCatalog.Point home, ZoneCatalog.Point rest, ColdSide side, int pack, java.util.Set<Integer> prefer);
		ColdMatchup coldTable(ColdBot bot);
		ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents);
		ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> given);
		ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> partyGiven, Map<String, Player> bodies);
		long creditFour(ColdBot bot, ColdLoop.Result result, long now, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel, List<DecisionLog.Event> events, ZoneCatalog.Zone zone, int[] petOut, double petOwnerShare, int summonCrystal, double summonUpkeepPerHour, double crystalShare);
		void cursedDrop(ColdBot taker, double kills, int x, int y, int z, String by, List<DecisionLog.Event> events);
		void deathPenalty(ColdBot bot, Player body, List<DecisionLog.Event> events);
		boolean holdsCursed(ColdBot bot);
		long raidFailBoundMs();
		List<RaidPlanner.Strike> strikes(NpcTemplate template, double skillSeconds);
		void titheHunting(ColdBot bot, long huntAdena);
		<T> T unshot(java.util.function.Supplier<T> build);
		Object coldBodyMonitor();
		Logger logger();
		QuestRaid questRaid(ZoneCombat model);

		GearCatalog gear();
		RaidDirector raids();
		ColdLife.Storage storage();
		LivingPopulationOrders orders();
		TownStock townStock();
	}
	private final Host _host;
	LivingPopulationWorldActivities(Host host) { _host = host; }
	ClanGoalDirector.Host clanHost(ColdLife.Context life, java.util.function.Supplier<RaidHost> raidHost) { return new ClanHost(life, raidHost); }

	private final class ClanHost implements ClanGoalDirector.Host
	{
		private final ColdLife.Context _life;
		private final java.util.function.Supplier<RaidHost> _raidHost; // null result: the combat model is off

		ClanHost(ColdLife.Context life, java.util.function.Supplier<RaidHost> raidHost)
		{
			_life = life;
			_raidHost = raidHost;
		}

		@Override
		public ClanWars.PartyMeasure partyMeasure(int level)
		{
			final RaidDirector.Config config = _host.raidConfig();
			final RaidHost raidHost = (_raidHost == null) ? null : _raidHost.get();
			final RaidDirector.BossInfo reference = ((_life != null) && (_host.coldModel() == 4) && (config != null) && (raidHost != null)) ? duelReference(level) : null;
			if (reference == null)
			{
				return null;
			}
			final SiegeBodies bodies = _host.siegeBodies(raidHost);
			final RaidPlanner.Params p = config.planner();
			final RaidPlanner.Params params = new RaidPlanner.Params(1, Integer.MAX_VALUE, p.minWinChance(), p.hitScale(), p.burst(), p.buffCap(), p.healSeconds(), ClanWarBattles.BATTLE_SECONDS, p.skillSeconds(), p.clanWeight());
			return new ClanWars.PartyMeasure(bot -> _host.duelist4(bot, reference, _life, raidHost, bodies), reference.pDef(), reference.mDef(), params);
		}

		@Override
		public ColdLife.Context life()
		{
			return _life;
		}

		@Override
		public RaidDirector raids()
		{
			return ((_life != null) && (_host.gear() != null)) ? _host.raids() : null;
		}

		@Override
		public long traderPrice(int itemId)
		{
			final ColdLife.Storage storage = _host.storage();
			return (storage == null) ? 0L : storage.traderPrice(itemId);
		}

		@Override
		public List<ClanGoals.Seller> stockSellers(int itemId)
		{
			final List<ClanGoals.Seller> sellers = new ArrayList<>();
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			if ((item == null) || (item.getReferencePrice() <= 0))
			{
				return sellers;
			}
			final long reserved = _host.orders().requests().reserved(-1L).getOrDefault(itemId, 0L); // what players' requests set aside is never sold to a clan
			final long price = GearCrafting.stockPrice(item.getReferencePrice());
			for (String town : _host.townStock().totals().keySet())
			{
				final long count = _host.townStock().count(town, TownStock.TRADER, itemId) - reserved;
				if (count > 0L)
				{
					sellers.add(new ClanGoals.Seller(ClanGoals.Source.TOWN_STOCK, price, count, town));
				}
			}
			return sellers;
		}

		@Override
		public Object takeStock(String town, int itemId, long count)
		{
			// Only the trader's own stock: a hunter's crafted piece or a raider's share in the same town stays theirs. The trader paid
			// for it once, so what the clan pays for it leaves the bot economy, as a player's purchase from the stores does.
			return _host.townStock().take(town, TownStock.TRADER, itemId, count);
		}

		@Override
		@SuppressWarnings("unchecked")
		public void restoreStock(Object receipt)
		{
			if (receipt instanceof List<?> taken)
			{
				_host.townStock().restore((List<TownStock.Listing>) taken);
			}
		}

		@Override
		public void stockSold(String town, int itemId, long count)
		{
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, itemId, count, 0L);
		}

		@Override
		public long shopPrice(int itemId)
		{
			final GearCatalog gear = _host.gear();
			return (gear == null) ? 0L : gear.vendorPrice(itemId);
		}
	}
	interface QuestRaid
	{
		void supplies(ColdBot bot, double seconds, boolean tank, List<DecisionLog.Event> events);
		RaidPlanner.Member build(ColdBot bot, RaidDirector.BossInfo boss, ColdLife.Context life, boolean everyone, boolean measured);
		void fourRaid(ColdBot bot, RaidDirector.BossInfo boss, boolean everyone);
		RaidPlanner.Buffs buffs(RaidDirector.BossInfo boss, Map<Long, ColdBot> byId, boolean everyone);
		boolean settled(RaidPlanner.Buffs buffs, RaidPlanner.Team team);
		double[] tankPotions(ColdBot bot, boolean measured);
	}

	LivingClans.QuestHost clanQuestHost(ZoneCombat model, ColdLife.Context life, long now, ColdEconomy.Params economy, IntToLongFunction expToNext, int maxLevel, int targetLevel, PopulationDirector.Params director)
	{
		return new ClanQuestHost(model, life, now, economy, expToNext, maxLevel, targetLevel, director);
	}
	private final class ClanQuestHost implements LivingClans.QuestHost
	{
		private final QuestRaid _raidHost;
		private final ColdLife.Context _life;
		private final long _now;
		private final ColdEconomy.Params _economy;
		private final IntToLongFunction _expToNext;
		private final int _maxLevel;
		private final int _targetLevel;
		private final PopulationDirector.Params _director;

		ClanQuestHost(ZoneCombat model, ColdLife.Context life, long now, ColdEconomy.Params economy, IntToLongFunction expToNext, int maxLevel, int targetLevel, PopulationDirector.Params director)
		{
			_raidHost = _host.questRaid(model);
			_life = life;
			_now = now;
			_economy = economy;
			_expToNext = expToNext;
			_maxLevel = maxLevel;
			_targetLevel = targetLevel;
			_director = director;
		}

		/** One hunter's span on the run goes on its row as a hunting span's does; a death in it clears its buffs (the death itself is paid at the run's end). */
		private void credit(ColdBot bot, ColdLoop.Result result, ColdSide side, Player body)
		{
			if (result == null)
			{
				return;
			}
			synchronized (bot)
			{
				final List<DecisionLog.Event> events = new ArrayList<>();
				final long earned = _host.creditFour(bot, result, _now, spentMs(result), _life, _economy, _expToNext, _maxLevel, _targetLevel, _director, _host.topLevel(), events, null, (side == null) ? null : side.pet(), (side == null) ? 1 : side.petOwnerShare(), (side == null) ? 0 : side.summonCrystal(), (side == null) ? 0 : side.summonUpkeepPerHour(), 1.0);
				events.add(new DecisionLog.Event("hunt4", "Hunted " + DecisionLog.num(result.killCount()) + " monsters on its clan quest (" + (result.fightMs() / 1000) + " s fighting, " + (result.restMs() / 1000) + " s resting, " + (result.searchMs() / 1000) + " s searching)"));
				for (double restored : result.revives())
				{
					ColdLife.raisedInParty(bot, restored, _life, events);
					_host.deathPenalty(bot, body, events);
				}
				if (result.died())
				{
					bot.setSimHp(-1);
					bot.setSimMp(-1);
					bot.setCarriedState(CarriedState.NONE.withPenalty(bot.getCarriedState().penalty()));
				}
				bot.getDecisions().addTick(_now, events);
				bot.addHunting(result.killCount(), earned);
				_host.titheHunting(bot, earned); // hunting income: its clan takes its share
				bot.setUpdatedAt(_now);
				_host.dao().update(bot);
			}
		}

		@Override
		public void death(ColdBot bot, String label, List<DecisionLog.Event> events)
		{
			ColdLife.lostClash(bot, "its foes on the clan quest " + label, _life, events);
			synchronized (_host.coldBodyMonitor())
			{
				final ColdMatchup table = _host.coldTable(bot);
				_host.deathPenalty(bot, (table == null) ? null : table.body(), events);
			}
			bot.setCarriedState(CarriedState.NONE.withPenalty(bot.getCarriedState().penalty()));
		}

		@Override
		public ClanQuests.Span span(ColdBot bot, ColdQuest.Ground ground)
		{
			final ZoneCatalog.Point at = questPoint(ground);
			if (at == null)
			{
				return null;
			}
			try
			{
				synchronized (_host.coldBodyMonitor())
				{
					final ColdMatchup table = _host.coldTable(bot);
					if (table == null)
					{
						return null;
					}
					final ColdSide side = _host.coldSide(bot, table.body());
					final ColdLoop.Result result = LivingPopulationColdResolver.overrideKills(ColdLoop.hunt(table, _host.coldStart(bot, table.body(), at, at, null, side, 1, ground.counts().keySet()), LivingClans.QUEST_SPAN_MS, true, _host.random(), null, new ColdLoop.Unshot(() -> _host.unshot(() -> _host.coldTable(bot)), null)), _host.random()); // the kill/min override, as the other 4.0 hunts
					credit(bot, result, side, table.body());
					cursedRoll(List.of(bot), new ColdLoop.Result[] { result }, result.killCount(), "it");
					return new ClanQuests.Span(spentMs(result), killList(List.of(result)), result.died() ? List.of(bot.getId()) : List.of());
				}
			}
			catch (Exception e)
			{
				_host.logger().log(java.util.logging.Level.WARNING, "LivingPopulation: a clan quest span failed for " + bot.getName() + ": " + e, e);
				return null;
			}
		}

		@Override
		public ClanQuests.Span partySpan(List<ColdBot> team, ColdQuest.Ground ground)
		{
			final ZoneCatalog.Point at = questPoint(ground);
			if (at == null)
			{
				return null;
			}
			try
			{
				synchronized (_host.coldBodyMonitor())
				{
					final ColdSide[] sides = new ColdSide[team.size()];
					final Player[] bodies = new Player[team.size()];
					final List<ColdParty.Member> going = _host.coldPartyGoing(team, (member, table, side) -> _host.coldStart(member, table.body(), at, at, null, side, 1, ground.counts().keySet()), sides, bodies);
					if (going.isEmpty())
					{
						return null;
					}
					final ColdLoop.Result[] results = ColdParty.hunt(going, LivingClans.QUEST_SPAN_MS, _host.random());
					for (int i = 0; i < results.length; i++)
					{
						results[i] = LivingPopulationColdResolver.overrideKills(results[i], _host.random()); // the kill/min override, as the other 4.0 party hunts
					}
					for (int i = 0; i < team.size(); i++)
					{
						credit(team.get(i), results[i], sides[i], bodies[i]); // each member's own result, as resolveFourParty credits a party span
					}
					cursedRoll(team, results, killList(java.util.Arrays.asList(results)).size(), "its party");
					final List<Long> dead = new ArrayList<>();
					long ms = 0L;
					for (int i = 0; i < team.size(); i++)
					{
						ms = Math.max(ms, spentMs(results[i]));
						if (results[i].died())
						{
							dead.add(team.get(i).getId());
						}
					}
					return new ClanQuests.Span(ms, killList(java.util.Arrays.asList(results)), dead);
				}
			}
			catch (Exception e)
			{
				_host.logger().log(java.util.logging.Level.WARNING, "LivingPopulation: a clan quest party span failed for " + team.get(0).getName() + "'s party: " + e, e);
				return null;
			}
		}

		@Override
		public ClanQuests.Span fight(List<ColdBot> team, List<Integer> foes, boolean settle)
		{
			try
			{
				final long[] tankId = new long[1]; // set by fightOrThrow: the member the plan put on the foes (on 4.0 the only one who drinks potions)
				final ClanQuests.Span span = fightOrThrow(team, foes, settle, tankId);
				if (span == ClanQuests.NOT_READY)
				{
					return span;
				}
				if (span != null)
				{
					for (ColdBot bot : team)
					{
						synchronized (bot)
						{
							final List<DecisionLog.Event> events = new ArrayList<>();
							_raidHost.supplies(bot, span.ms() / 1000.0, bot.getId() == tankId[0], events);
							bot.getDecisions().addTick(_now, events);
							_host.dao().update(bot);
						}
					}
				}
				return span;
			}
			catch (Exception e)
			{
				_host.logger().log(java.util.logging.Level.WARNING, "LivingPopulation: a clan quest fight failed: " + e, e);
				return null;
			}
		}

		/**
		 * Queues each given member's 4.0 numbers against every foe (fourRaid queues once per key; one already measured or queued is left as it is), as a quest
		 * fight takes them: everyone in its team swings.
		 */
		@Override
		public void prepare(List<ColdBot> team, List<Integer> foes)
		{
			if (_host.coldModel() != 4)
			{
				return;
			}
			for (int id : foes)
			{
				final NpcTemplate foe = NpcData.getInstance().getTemplate(id);
				if (foe == null)
				{
					continue;
				}
				final RaidDirector.BossInfo boss = bossInfo(foe, List.of());
				for (ColdBot bot : team)
				{
					_raidHost.fourRaid(bot, boss, true);
				}
			}
		}

		/**
		 * How long a quest fight waits for its members' 4.0 numbers: raidFailBoundMs, the bound the raid measurer already keeps a (body, boss) pair that
		 * fails out of raids for (RaidCooldownMinutes); with raids off (no raid settings) that setting's default, 30 minutes (LivingPopulationModule).
		 * A measurement not there by then is not coming soon (failing, or the queue full behind RAID_MEASURE_QUEUE).
		 */
		@Override
		public long measureWaitMs()
		{
			return (_host.raidConfig() != null) ? _host.raidFailBoundMs() : 30L * 60_000L;
		}

		private RaidDirector.BossInfo bossInfo(NpcTemplate lead, List<RaidPlanner.Strike> strikes)
		{
			return new RaidDirector.BossInfo(lead.getId(), lead.getName(), lead.getLevel(), lead.getBaseHpMax(), LivingPopulationRaidRuntime.pDef(lead, null), LivingPopulationRaidRuntime.mDef(lead, null), LivingPopulationRaidRuntime.pAtk(lead, null), LivingPopulationRaidRuntime.mAtk(lead, null), lead.getBasePAtkSpd(), null, 0L, 0L, List.of(), lead.getExp(), lead.getSP(), strikes);
		}

		/**
		 * @param settle play it whatever is measured: on 4.0 a team with a member not measured yet then fights on 2.0's raid math, the whole team (numbers
		 *            from the two models do not compare within one team)
		 * @param tankId out: [0] is set to the played team's tank (RaidPlanner.Team.tankId) when the fight is played
		 * @return the fight, null when it cannot be played, or NOT_READY while a member's 4.0 numbers are measured (all of them are queued)
		 */
		private ClanQuests.Span fightOrThrow(List<ColdBot> team, List<Integer> foes, boolean settle, long[] tankId)
		{
			// The strongest foe stands in as the boss, the rest come as its minions (as raidStrikes counts a boss's minions); the win is rolled on the chance.
			NpcTemplate lead = null;
			final Map<Integer, Integer> counts = new java.util.LinkedHashMap<>();
			for (int id : foes)
			{
				final NpcTemplate foe = NpcData.getInstance().getTemplate(id);
				if (foe == null)
				{
					return null;
				}
				counts.merge(id, 1, Integer::sum);
				if ((lead == null) || (foe.getLevel() > lead.getLevel()) || ((foe.getLevel() == lead.getLevel()) && (foe.getBaseHpMax() > lead.getBaseHpMax())))
				{
					lead = foe;
				}
			}
			if (lead == null)
			{
				return null;
			}
			counts.merge(lead.getId(), -1, Integer::sum);
			final RaidPlanner.Params params = (_host.raidConfig() != null) ? _host.raidConfig().planner() : RaidPlanner.Params.defaults();
			final List<RaidPlanner.Strike> strikes = new ArrayList<>(_host.strikes(lead, params.skillSeconds())); // as raids: on 4.0 the lead's body times its skills' cycle
			for (Map.Entry<Integer, Integer> group : counts.entrySet())
			{
				final NpcTemplate minion = NpcData.getInstance().getTemplate(group.getKey());
				if (group.getValue() > 0)
				{
					strikes.add(new RaidPlanner.Strike(LivingPopulationRaidRuntime.pAtk(minion, null), group.getValue() * Math.max(0.1, minion.getBasePAtkSpd() / 500.0), false, group.getValue() * minion.getBaseHpMax()));
				}
			}
			final RaidDirector.BossInfo boss = bossInfo(lead, strikes);
			// Every member is built (and so queued when not measured), not only up to the first missing one: one tick queues the whole team.
			boolean measured = true;
			final List<RaidPlanner.Member> built = new ArrayList<>();
			for (ColdBot bot : team)
			{
				final RaidPlanner.Member member = _raidHost.build(bot, boss, _life, true, true); // in a small quest fight every member swings, supports too
				measured &= member != null;
				built.add(member);
			}
			if (!measured && (_host.coldModel() == 4) && !settle)
			{
				return ClanQuests.NOT_READY;
			}
			// On 4.0 the party's buffs are its measured gains, as a raid takes them (RaidHost.buffs: FourBuffs), not 2.0's Member.buff on top of 4.0's
			// numbers: a gain not measured yet is queued (settled) and the fight waits for it as for the members' own numbers.
			RaidPlanner.Buffs buffs = null;
			if (measured && (_host.coldModel() == 4))
			{
				final Map<Long, ColdBot> byId = new HashMap<>();
				for (ColdBot bot : team)
				{
					byId.put(bot.getId(), bot);
				}
				buffs = _raidHost.buffs(boss, byId, true); // the members' numbers were measured with everyone swinging (build's everyoneFights)
				if (!_raidHost.settled(buffs, new RaidPlanner.Team(built, 0.0, 0.0, 0.0)))
				{
					if (!settle)
					{
						return ClanQuests.NOT_READY;
					}
					buffs = null;
					measured = false; // waited long enough: 2.0's raid math for the whole team, its buffers' Member.buff included
				}
			}
			if (!measured && (_host.coldModel() == 4))
			{
				built.clear();
				for (ColdBot bot : team)
				{
					built.add(_raidHost.build(bot, boss, _life, true, false)); // waited long enough: 2.0's raid math for the whole team
					_host.raidShotRate().remove(bot.getId()); // so supplies() takes 2.0's shots, not a rate measured against another boss
				}
				_host.logger().info("LivingPopulation: a clan quest fight against " + lead.getName() + " waited " + (measureWaitMs() / 60_000L) + " min for its 4.0 measurements and is played on 2.0's raid math.");
			}
			final List<RaidPlanner.Member> members = new ArrayList<>();
			RaidPlanner.Member sturdiest = null;
			boolean tank = false;
			for (RaidPlanner.Member member : built)
			{
				if (member == null)
				{
					return null; // its class has no template
				}
				members.add(member);
				tank |= member.seat() == RaidPlanner.Seat.TANK;
				// The stand-in tank: the sturdiest damage dealer, so a healer's heals and a buffer's buffs keep counting (any member when there is no other).
				final boolean support = (member.seat() == RaidPlanner.Seat.HEALER) || (member.seat() == RaidPlanner.Seat.BUFFER);
				final boolean sturdierSupportOnly = (sturdiest != null) && ((sturdiest.seat() == RaidPlanner.Seat.HEALER) || (sturdiest.seat() == RaidPlanner.Seat.BUFFER));
				if ((sturdiest == null) || (!support && sturdierSupportOnly) || ((support == sturdierSupportOnly) && ((member.hp() * member.pDef()) > (sturdiest.hp() * sturdiest.pDef()))))
				{
					sturdiest = member;
				}
			}
			if (!tank)
			{
				// The planner needs a tank to take the hits: with none (a lone chest opener, a party of no knights), the sturdiest takes them. On 4.0 it drinks
				// as a tank seat does (supplies charges the planned tank's potions there), so the plan counts its potions by the same rule (RaidHost.tankPotions).
				final RaidPlanner.Member m = sturdiest;
				double[] potions = { m.potionHps(), m.potionSeconds() };
				if (_host.coldModel() == 4)
				{
					for (ColdBot bot : team)
					{
						if (bot.getId() == m.id())
						{
							potions = _raidHost.tankPotions(bot, measured);
						}
					}
				}
				members.set(members.indexOf(m), new RaidPlanner.Member(m.id(), RaidPlanner.Seat.TANK, m.dps(), m.hp(), m.pDef(), m.healPerSecond(), m.buff(), m.plainDps(), m.shotSeconds(), potions[0], potions[1], m.mDef(), m.magicShare(), m.shotPhase(), m.plainPhase())); // every other field kept
			}
			final RaidPlanner.Team played = RaidPlanner.fight(new RaidPlanner.Boss(boss.id(), boss.hp(), boss.pAtk(), Math.max(0.1, boss.atkSpeed() / 500.0), strikes), members, params, buffs);
			tankId[0] = played.tankId();
			final boolean won = _host.random().nextDouble() < played.winChance();
			final List<Long> ids = new ArrayList<>();
			for (ColdBot bot : team)
			{
				ids.add(bot.getId());
			}
			// A lost fight ends when the team falls: the tank lasts ratio x the kill time (the planner's longest fight at most).
			final double kill = Double.isFinite(played.killSeconds()) ? played.killSeconds() : params.maxFightSeconds();
			final double seconds = won ? kill : Math.min(params.maxFightSeconds(), kill * Math.min(1.0, played.ratio()));
			return new ClanQuests.Span(Math.max(1000L, Math.round(seconds * 1000.0)), won ? foes : List.of(), won ? List.of() : ids);
		}

		/** @return the time a span took */
		private long spentMs(ColdLoop.Result result)
		{
			return result.fightMs() + result.restMs() + result.walkMs() + result.searchMs();
		}

		/**
		 * Zariche and Akamanah: a quest span's kills are real kills, so they roll the drop ONCE for the span (as resolveFourParty does for a party span, the
		 * solo roll for one hunter), and a hunter still standing that bears none takes it up and leaves its party.
		 * @param kills the span's kills (a party's at each monster's highest count, as killList takes them)
		 * @param by who killed: "it" or "its party"
		 */
		private void cursedRoll(List<ColdBot> team, ColdLoop.Result[] results, double kills, String by)
		{
			final List<Integer> standing = new ArrayList<>();
			for (int i = 0; i < team.size(); i++)
			{
				if ((results[i] != null) && !results[i].died() && !_host.holdsCursed(team.get(i)))
				{
					standing.add(i);
				}
			}
			if (standing.isEmpty() || (kills <= 0))
			{
				return;
			}
			final int taker = standing.get(_host.random().nextInt(standing.size()));
			final ColdBot bot = team.get(taker);
			final ColdLoop.Result at = results[taker];
			synchronized (bot)
			{
				final List<DecisionLog.Event> events = new ArrayList<>();
				_host.cursedDrop(bot, kills, at.x(), at.y(), at.z(), by, events);
				if (!events.isEmpty())
				{
					bot.getDecisions().addTick(_now, events);
					_host.dao().update(bot);
				}
			}
		}

		/**
		 * @param results the members' results (a party's kills are counted on every member standing, so each monster is taken at its highest count)
		 * @return the kills as a list, in a random order (the span gives counts, not their order)
		 */
		private List<Integer> killList(List<ColdLoop.Result> results)
		{
			final Map<Integer, Integer> kills = new java.util.TreeMap<>();
			for (ColdLoop.Result result : results)
			{
				for (Map.Entry<Integer, Integer> kill : result.kills().entrySet())
				{
					kills.merge(kill.getKey(), kill.getValue(), Math::max);
				}
			}
			final List<Integer> out = new ArrayList<>();
			for (Map.Entry<Integer, Integer> kill : kills.entrySet())
			{
				for (int i = 0; i < kill.getValue(); i++)
				{
					out.add(kill.getKey());
				}
			}
			java.util.Collections.shuffle(out, _host.random());
			return out;
		}

		/**
		 * @return where a hunt is fought: by the live monster of the hunt nearest the ground's point (the tsv's territory centre has no height), else the
		 *         ground's point at the geodata's height; null for a ground the script spawns (none stands in the world)
		 */
		private ZoneCatalog.Point questPoint(ColdQuest.Ground ground)
		{
			if (ground.at() == null)
			{
				return null;
			}
			final ZoneCatalog.Point centre = ground.at();
			org.l2jmobius.gameserver.model.actor.Npc nearest = null;
			for (int id : ground.counts().keySet())
			{
				for (org.l2jmobius.gameserver.model.spawns.Spawn spawn : org.l2jmobius.gameserver.data.SpawnTable.getInstance().getSpawns(id))
				{
					for (org.l2jmobius.gameserver.model.actor.Npc npc : spawn.getSpawnedNpcs())
					{
						if ((npc != null) && ColdWorld.alive(npc) && (npc.getInstanceId() == 0) && ((nearest == null) || (Math.hypot(npc.getX() - centre.x(), npc.getY() - centre.y()) < Math.hypot(nearest.getX() - centre.x(), nearest.getY() - centre.y()))))
						{
							nearest = npc;
						}
					}
				}
			}
			if (nearest != null)
			{
				return new ZoneCatalog.Point(nearest.getX(), nearest.getY(), nearest.getZ());
			}
			return new ZoneCatalog.Point(centre.x(), centre.y(), org.l2jmobius.gameserver.geoengine.GeoEngine.getInstance().getHeight(centre.x(), centre.y(), centre.z()));
		}
	}
	FestivalDirector.Host festivalHost() { return new FestivalHost(); }
	private final class FestivalHost implements FestivalDirector.Host
	{
		@Override
		public boolean open()
		{
			// The stock guide's signup check and the manager's own (SevenSignsFestival.FestivalManager.run): no validation period, no festival under way, and the next
			// period not due before a cycle ends (which does not apply without a schedule: FestivalRules.cycleFits).
			final SevenSigns signs = SevenSigns.getInstance();
			return !signs.isSealValidationPeriod() && !SevenSignsFestival.getInstance().isFestivalInitialized() && FestivalRules.cycleFits(false, signs.msToNextPeriodChange(), FeatureConfig.ALT_FESTIVAL_CYCLE_LENGTH);
		}

		@Override
		public boolean running()
		{
			return SevenSignsFestival.getInstance().isFestivalInProgress();
		}

		@Override
		public boolean scoring()
		{
			return !SevenSigns.getInstance().isSealValidationPeriod();
		}

		@Override
		public int minSize()
		{
			return FeatureConfig.ALT_FESTIVAL_MIN_PLAYER;
		}

		@Override
		public long[] timing()
		{
			return new long[] { FeatureConfig.ALT_FESTIVAL_LENGTH, FeatureConfig.ALT_FESTIVAL_FIRST_SPAWN, FeatureConfig.ALT_FESTIVAL_SECOND_SPAWN };
		}

		@Override
		public int[] spawns(int oracle, int bracket)
		{
			return SevenSignsFestival.monsterSpawns(oracle, bracket);
		}

		@Override
		public long msToPeriodChange()
		{
			return SevenSigns.getInstance().msToNextPeriodChange(); // without a schedule only the day timers (SevenSignsCompetitionDays) move it on
		}

		@Override
		public boolean cold(ColdBot bot)
		{
			return !bot.isHotLock() && !_host.handoff().isHot(bot.getId()) && !_host.handoff().isPartied(bot.getId());
		}

		@Override
		public void paid(int bracket, int stone, long count)
		{
			SevenSignsFestival.getInstance().addAccumulatedBonus(bracket, stone, (int) count);
			SevenSignsFestival.getInstance().saveFestivalData(true); // the pool credit survives a restart, as the fee the members paid is gone for good
		}

		@Override
		public long payout(int oracle, int bracket, long score, int members)
		{
			return SevenSignsFestival.getInstance().payOnCompletion(oracle, bracket, score, members, members);
		}

		@Override
		public boolean submit(int oracle, int bracket, long score, List<String> names)
		{
			// Off (the default): the bots' score stays out of the server's ranking. A ranked bot score would also stop a player party of the same side from
			// earning the competition points (setFinalScore pays a side's points once), so only players decide the competition. The payout still follows.
			return _host.festivalCountsForScore() && SevenSignsFestival.getInstance().setFinalScore(oracle, bracket, score, names);
		}

		@Override
		public void save(ColdBot bot)
		{
			_host.dao().update(bot);
		}
	}
	private volatile int _fishPercent; // share of departures to hunt that go fishing instead (0 off)
	private volatile long _fishMs;
	private volatile int _fishChampionCatches;
	private final Map<Long, Long> _fishRolled = new ConcurrentHashMap<>(); // bot -> the departure it was rolled for (its leg's start)
	private static final int FISH_SPOT_RANGE = 20_000;
	private final Map<Long, Integer> _fishEntered = new ConcurrentHashMap<>(); // bot -> catches entered in this week's Fishing Championship
	private volatile long _fishWeek; // the championship's end the counts are for
	private volatile Set<Integer> _fishItems; // FishData's normal grade fish and treasure chests, the catches of bot fishing; built on first use

	void setFishing(int percent, int minutes, int championCatches)
	{
		_fishPercent = Math.max(0, Math.min(100, percent));
		_fishMs = Math.max(1, minutes) * 60_000L;
		_fishChampionCatches = Math.max(0, championCatches);
	}

	void fishingTick(long now, ColdLife.Context life)
	{
		final org.l2jmobius.gameserver.managers.FishingChampionshipManager champ = org.l2jmobius.gameserver.managers.FishingChampionshipManager.getInstance();
		// Above 1x the championship week runs on the sim calendar (driven every tick by the manager's calendarsTick); at 1x it is the real clock's.
		// getTimeRemaining is in minutes, in whichever calendar runs.
		final boolean fast = LivingClock.speed() > 1;
		final long week = (fast ? now : System.currentTimeMillis()) + (champ.getTimeRemaining() * 60_000L);
		if (Math.abs(week - _fishWeek) > 3_600_000L)
		{
			_fishWeek = week; // a new championship week: the counts start again
			_fishEntered.clear();
		}
		final long lurePrice = Math.max(1L, _host.price(ColdFishing.LURE_ID));
		for (ColdBot bot : _host.bots())
		{
			final boolean hot = bot.isHotLock() || _host.handoff().isHot(bot.getId());
			if (!hot && champ.isWinner(bot.getName())) // shortcut: a hot winner claims it once it is cold again (its purse is the live character's)
			{
				final int prize = champ.claimReward(bot.getName());
				if ((prize > 0) && (org.l2jmobius.gameserver.config.GeneralConfig.ALT_FISH_CHAMPIONSHIP_REWARD_ITEM == DropYield.ADENA))
				{
					synchronized (bot)
					{
						bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + prize));
						bot.getDecisions().add(now, null, "Won the Fishing Championship prize: " + DecisionLog.num(prize) + " adena");
						_host.dao().update(bot);
					}
				}
			}
			final TravelLeg leg = bot.getLeg();
			if (ColdLife.FISHING.equals(bot.getActivity()))
			{
				_fishRolled.remove(bot.getId());
				if (!hot && ((leg == null) || (now >= leg.endAt())))
				{
					endFishing(bot, now, life, lurePrice); // a hot bot's trip ends in the handoff, which plays it out on its live character
				}
				continue;
			}
			if (!ColdLife.TO_ZONE.equals(bot.getActivity()))
			{
				_fishRolled.remove(bot.getId()); // off the road: its next departure rolls again
				continue;
			}
			// Only a trip that left a town on foot: one that paid a gatekeeper starts at the zone's arrival point, far from any town.
			if ((_fishPercent <= 0) || (leg == null) || (bot.getWalkedFrom() == null) || HandoffPolicy.fishingRolled(_fishRolled.get(bot.getId()), leg.startAt(), hot))
			{
				continue;
			}
			_fishRolled.put(bot.getId(), leg.startAt()); // one roll per departure
			// shortcut: the nearest town with a grocer (it buys its lures there), so a bot leaving one without (Giran Harbor) fishes by the next; add an any-town lookup if that shows
			final ZoneCatalog.Town town = life.catalog().nearestShoppingTown(leg.from());
			if ((town == null) || (hot && _host.handoff().isPartied(bot.getId())) || (_host.random().nextInt(100) >= _fishPercent) || (bot.getAdena() < (lurePrice * 10L)) || (ColdFishing.dayMs(now, _fishMs, FISH_MIDNIGHT) < (_fishMs / 2L)))
			{
				continue; // (a trip that would be mostly game night catches little with the bots' ordinary lure: it hunts instead)
			}
			final FishingSpots.Spot spot = FishingSpots.forTown(town.arrival(), FISH_SPOT_RANGE);
			if (spot == null)
			{
				continue; // FPC-799, FPC-861: no water to fish near this town that it can walk to: it hunts (a hot bot sent to the town's arrival point stood there the whole trip with no rod)
			}
			final ZoneCatalog.Point at = new ZoneCatalog.Point(spot.x(), spot.y(), spot.z());
			synchronized (bot)
			{
				if (!ColdLife.TO_ZONE.equals(bot.getActivity()) || (hot && _host.handoff().isPartied(bot.getId())))
				{
					continue; // it changed since the roll (or a hot bot is in a player's party): no trip
				}
				if (!hot)
				{
					ColdLife.moveTo(bot, at); // a hot bot walks there on its live character (HotColdHandoff)
				}
				bot.setTown(town.name());
				bot.setActivity(ColdLife.FISHING);
				bot.setLeg(TravelLeg.stay(at, now, _fishMs));
				bot.getDecisions().add(now, null, "Went fishing by " + town.name() + " instead of hunting");
				bot.setUpdatedAt(now);
				if (!hot)
				{
					_host.dao().update(bot); // a hot row is saved by the handoff
				}
			}
		}
	}

	void walkBackFromFishing(ColdBot bot, long now)
	{
		final ZoneCatalog.Town town = (_host.catalog() == null) ? null : _host.catalog().town(bot.getTown());
		if (town == null)
		{
			bot.setLeg(null); // no town to walk to: it hunts again
			bot.setActivity(ColdLife.HUNTING);
			return;
		}
		bot.setActivity(ColdLife.WALKING_TO_TOWN);
		bot.setLeg(TravelLeg.walk(new ZoneCatalog.Point(bot.getX(), bot.getY(), bot.getZ()), town.arrival(), now, _host.travelConfig().travelParams().moveSpeed()));
	}

	void stowCatch(ColdBot bot, Map<Integer, Long> caught, long now, ColdLife.Context life, List<DecisionLog.Event> events)
	{
		if (caught.isEmpty())
		{
			return;
		}
		if ((life != null) && (life.storage() != null))
		{
			ColdLife.pickUp(bot, caught, life, events);
			return;
		}
		final String town = bot.getTown();
		if (_host.townStockShops() && (town != null))
		{
			for (Map.Entry<Integer, Long> fish : caught.entrySet())
			{
				_host.townStock().add(town, bot.getId(), fish.getKey(), fish.getValue());
				EconomyLedger.get().move(EconomyLedger.Move.FISHED, town, fish.getKey(), fish.getValue(), 0L, now);
			}
			return;
		}
		final DropYield.Items items = _host.dropItems(null);
		long value = 0L;
		for (Map.Entry<Integer, Long> fish : caught.entrySet())
		{
			value += items.sellPrice(fish.getKey()) * fish.getValue();
		}
		bot.setLoot(Math.min(ColdEconomy.MAX_ADENA, bot.getLoot() + value));
	}

	boolean isFish(int itemId)
	{
		Set<Integer> fish = _fishItems;
		if (fish == null)
		{
			fish = new HashSet<>();
			for (int level = 1; level <= 27; level++)
			{
				for (int group = 0; group <= 3; group++) // wide, swift, ugly, fish_box: the groups the bots' green lure draws (ColdFishing.group)
				{
					for (org.l2jmobius.gameserver.model.fishing.Fish f : org.l2jmobius.gameserver.data.xml.FishData.getInstance().getFish(level, group, 1))
					{
						fish.add(f.getItemId());
					}
				}
			}
			fish = Set.copyOf(fish);
			_fishItems = fish;
		}
		return fish.contains(itemId);
	}

	/** The local midnight game days count from, fixed at start like GameTimeTaskManager's reference, for ColdFishing.dayMs. */
	private static final long FISH_MIDNIGHT = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();

	void endFishing(ColdBot bot, long now, ColdLife.Context life, long lurePrice)
	{
		synchronized (bot)
		{
			final int lures = (int) Math.min(Integer.MAX_VALUE, bot.getAdena() / lurePrice);
			// The trip fished only its game daytime: the bots' ordinary lure catches nothing at night, as on the server. Its window is
			// its own leg (it may end well before now after a restart or a slow tick), else the minutes before now.
			final TravelLeg leg = bot.getLeg();
			final boolean ownLeg = (leg != null) && (leg.endAt() > leg.startAt()); // shortcut kept: a spot a hot bot could not reach (a 0 ms leg) still counts as the minutes before now (HotColdHandoff)
			final long from = ownLeg ? leg.startAt() : (now - _fishMs);
			final long span = ownLeg ? Math.min(_fishMs, leg.endAt() - leg.startAt()) : _fishMs;
			final ColdFishing.Trip trip = ColdFishing.trip(bot.getLevel(), ColdFishing.dayMs(from, span, FISH_MIDNIGHT), lures, (level, group) ->
			{
				final List<ColdFishing.Fish> fish = new ArrayList<>();
				for (org.l2jmobius.gameserver.model.fishing.Fish f : org.l2jmobius.gameserver.data.xml.FishData.getInstance().getFish(level, group, 1))
				{
					fish.add(new ColdFishing.Fish(f.getItemId(), f.getStartCombatTime(), f.getCombatDuration()));
				}
				return fish;
			}, _host.random());
			bot.setAdena(Math.max(0L, bot.getAdena() - (trip.casts() * lurePrice)));
			final List<DecisionLog.Event> events = new ArrayList<>();
			stowCatch(bot, trip.caught(), now, (life != null) ? life : _host.handoff().life(), events); // the hunting loot rule: bag limits, or the town stock / loot value when bot items are off
			bot.getDecisions().addTick(now, events);
			final int entered = _fishEntered.getOrDefault(bot.getId(), 0);
			final int enter = (int) Math.min(trip.catches(), Math.max(0, _fishChampionCatches - entered));
			for (int i = 0; i < enter; i++)
			{
				org.l2jmobius.gameserver.managers.FishingChampionshipManager.getInstance().newFishByName(bot.getName(), ColdFishing.LURE_ID);
			}
			_fishEntered.put(bot.getId(), entered + enter);
			walkBackFromFishing(bot, now);
			bot.getDecisions().add(now, null, "Fished " + trip.casts() + " casts and caught " + trip.catches() + " fish (" + DecisionLog.num(trip.casts() * lurePrice) + " adena of lures)");
			bot.setUpdatedAt(now);
			_host.dao().update(bot);
		}
	}
	private long _olympiadRoundAt;
	private long _olympiadHotAt;
	private final java.util.Set<Long> _olympiadPaperIds = new java.util.HashSet<>();
	private final java.util.Set<Long> _olympiadHotIds = new java.util.HashSet<>();
	private static final long OLYMPIAD_CLAIM_MS = 3_600_000L;
	private long _olympiadClaimAt;
	private final java.util.Set<ColdBot> _coldHeroes = java.util.concurrent.ConcurrentHashMap.newKeySet();
	private long _olympiadHeroAt;

	boolean isOlympiadHeld(long botId)
	{
		return _host.handoff().olympiadHeld(botId);
	}

	void olympiadHotTick()
	{
		final long real = LivingClock.now(); // sim time: above speed 1 the round beat and the window are the sim calendar's
		if (((real - _olympiadHotAt) < ColdOlympiad.ROUND_MS) || !org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.inCompPeriod(real))
		{
			return;
		}
		_olympiadHotAt = real;
		_olympiadHotIds.clear();
		final boolean paperCycle = (real - _olympiadRoundAt) < ColdOlympiad.ROUND_MS;
		for (ColdBot bot : _host.bots())
		{
			if (bot.isHotLock() && (bot.getId() > 0) && bot.isNoble() && !bot.isOnSub() && ColdLife.isHunting(bot.getActivity()) && !(paperCycle && _olympiadPaperIds.contains(bot.getId())) && (_host.random().nextDouble() < ColdOlympiad.interest(bot.getId())))
			{
				_olympiadHotIds.add(bot.getId());
				_host.handoff().olympiadSignUp(bot, _host.random().nextBoolean());
			}
		}
	}

	void olympiadTick(ColdLife.Context life, RaidHost host)
	{
		final long real = LivingClock.now(); // sim time, as above
		if (((real - _olympiadRoundAt) < ColdOlympiad.ROUND_MS) || !org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.inCompPeriod(real))
		{
			return;
		}
		_olympiadRoundAt = real;
		_olympiadPaperIds.clear();
		final boolean hotCycle = (real - _olympiadHotAt) < ColdOlympiad.ROUND_MS;
		final Map<Long, ColdBot> byId = new HashMap<>();
		final List<ColdOlympiad.Entrant> entrants = new ArrayList<>();
		for (ColdBot bot : _host.bots())
		{
			if (!bot.isNoble() || bot.isOnSub() || bot.isHotLock() || _host.handoff().olympiadHeld(bot.getId()) || !_host.pvpFree(bot.getId()) || (hotCycle && _olympiadHotIds.contains(bot.getId())) || !ColdLife.isHunting(bot.getActivity()) || (_host.random().nextDouble() >= ColdOlympiad.interest(bot.getId())))
			{
				continue;
			}
			_olympiadPaperIds.add(bot.getId());
			final int charId = _host.characterOf(bot);
			if (charId <= 0)
			{
				continue;
			}
			byId.put(bot.getId(), bot);
			entrants.add(new ColdOlympiad.Entrant(bot.getId(), bot.getClassId(), org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.points(charId, bot.getClassId(), bot.getName())));
		}
		final SiegeBodies bodies = _host.siegeBodies(host);
		for (ColdOlympiad.Pairing match : ColdOlympiad.pair(entrants, _host.random()))
		{
			final ColdBot a = byId.get(match.a().botId());
			final ColdBot b = byId.get(match.b().botId());
			final int result;
			final RaidDirector.Config raidConfig = _host.raidConfig();
			final RaidDirector.BossInfo reference = ((_host.coldModel() == 4) && (raidConfig != null)) ? duelReference(Math.max(a.getLevel(), b.getLevel())) : null;
			if (reference != null)
			{
				final RaidPlanner.Member ma = _host.duelist4(a, reference, life, host, bodies);
				final RaidPlanner.Member mb = _host.duelist4(b, reference, life, host, bodies);
				if ((ma == null) || (mb == null))
				{
					continue; // shortcut: a pair whose numbers are still being measured sits this cycle out (its sign-up is spent), no retry before the next round; upgrade by keeping the pair for the measure to finish
				}
				final RaidPlanner.Params p = raidConfig.planner();
				final RaidPlanner.Params duel = new RaidPlanner.Params(1, 1, p.minWinChance(), p.hitScale(), p.burst(), p.buffCap(), p.healSeconds(), org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.battleSeconds(), p.skillSeconds(), p.clanWeight());
				result = ColdOlympiad.duel(ma, mb, reference.pDef(), reference.mDef(), duel, _host.random());
			}
			else
			{
				final ColdOlympiad.Duelist da = _host.duelist(a, b, life, host, bodies);
				final ColdOlympiad.Duelist db = _host.duelist(b, a, life, host, bodies);
				if ((da == null) || (db == null))
				{
					continue; // shortcut: a bot with no raid numbers on 2.0 sits this cycle out like a pair still being measured; upgrade with a fallback duel
				}
				result = ColdOlympiad.outcome(da, db, org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.battleSeconds(), _host.random());
			}
			final ColdBot winner = (result < 0) ? b : a;
			final ColdBot loser = (result < 0) ? a : b;
			final int diff = ColdOlympiad.pointDiff(match.a().points(), match.b().points(), match.classed(), org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.maxPoints());
			if (!_host.pvpTryMark(a.getId(), b.getId()) || !org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.record((int) winner.getCharId(), (int) loser.getCharId(), diff, result == 0))
			{
				continue;
			}
			final String type = match.classed() ? "a class match" : "a non-class match";
			final long at = LivingClock.now();
			if (result == 0)
			{
				final int max = org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.maxPoints();
				a.getDecisions().add(at, "olympiad", "Drew " + type + " in the Grand Olympiad with " + b.getName() + " (-" + ColdOlympiad.drawLoss(match.a().points(), max) + " points)");
				b.getDecisions().add(at, "olympiad", "Drew " + type + " in the Grand Olympiad with " + a.getName() + " (-" + ColdOlympiad.drawLoss(match.b().points(), max) + " points)");
				continue;
			}
			final int[] reward = org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.reward(match.classed());
			if ((reward[0] > 0) && (reward[1] > 0))
			{
				winner.getItems().takeIn(reward[0], reward[1]);
				_host.dao().update(winner);
			}
			winner.getDecisions().add(at, "olympiad", "Won " + type + " in the Grand Olympiad against " + loser.getName() + " (+" + diff + " points)");
			loser.getDecisions().add(at, "olympiad", "Lost " + type + " in the Grand Olympiad to " + winner.getName() + " (-" + diff + " points)");
		}
	}

	RaidDirector.BossInfo duelReference(int level)
	{
		final RaidDirector raids = _host.raids();
		if (raids == null)
		{
			return null;
		}
		final int band = ((level / 10) * 10) + 5; // one reference per 10 levels, so a bot is measured on few bosses whoever it meets
		RaidDirector.BossInfo best = null;
		for (RaidDirector.BossInfo boss : raids.bosses())
		{
			if ((boss.kind() == RaidDirector.Kind.WORLD) && ((best == null) || (Math.abs(boss.level() - band) < Math.abs(best.level() - band))))
			{
				best = boss;
			}
		}
		return best;
	}

	void olympiadClaims()
	{
		final long real = LivingClock.now();
		if ((real - _olympiadClaimAt) < OLYMPIAD_CLAIM_MS)
		{
			return;
		}
		_olympiadClaimAt = real;
		for (ColdBot bot : _host.bots())
		{
			if (!bot.isNoble() || bot.isHotLock() || (bot.getCharId() <= 0))
			{
				continue;
			}
			final int[] reward = org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.claimPasses((int) bot.getCharId());
			if ((reward != null) && (reward[1] > 0))
			{
				bot.getItems().takeIn(reward[0], reward[1]);
				_host.dao().update(bot);
				bot.getDecisions().add(LivingClock.now(), "olympiad", "Took its Grand Olympiad reward: " + reward[1] + " Noblesse Gate Passes");
			}
		}
	}

	void coldHeroShout()
	{
		if (!ColdHeroes.enabled() || _coldHeroes.isEmpty())
		{
			return;
		}
		final long base = Math.max(5, org.l2jmobius.gameserver.config.custom.FakePlayersConfig.FAKE_PLAYER_AMBIENT_SHOUT_INTERVAL_SECONDS) * 1000L;
		if (!ColdHeroes.shoutDue(LivingClock.now(), base, _host.random()))
		{
			return;
		}
		final List<ColdBot> speakers = new ArrayList<>();
		for (ColdBot hero : _coldHeroes)
		{
			if (!hero.isHotLock())
			{
				speakers.add(hero);
			}
		}
		if (!speakers.isEmpty())
		{
			PhantomManager.getInstance().livingHeroShout(speakers.get(_host.random().nextInt(speakers.size())).getName(), ColdHeroes.shoutLine(_host.random()));
		}
	}

	void olympiadHeroes(ColdLife.Context life)
	{
		final long real = LivingClock.now();
		if ((real - _olympiadHeroAt) < OLYMPIAD_CLAIM_MS)
		{
			return;
		}
		_olympiadHeroAt = real;
		for (ColdBot bot : _host.bots())
		{
			if (!bot.isHotLock() && (bot.getCharId() > 0))
			{
				olympiadHero(bot, life);
			}
		}
	}

	void olympiadHero(ColdBot bot, ColdLife.Context life)
	{
		if (!ColdHeroes.enabled())
		{
			return; // BotHeroes off
		}
		if (bot.isOnSub())
		{
			return; // heroes are made on the main class: a bot on its subclass takes the weapon (or loses it) when it is back on the main
		}
		final int charId = (int) bot.getCharId();
		int state = org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.heroState(charId);
		if (state == ColdHeroes.UNCLAIMED)
		{
			org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.claimHero(charId, (int) bot.getClanId());
			state = ColdHeroes.HERO;
			_host.logger().info("LivingPopulation: " + bot.getName() + " claimed the hero status");
			bot.getDecisions().add(LivingClock.now(), "hero", "Claimed the hero status at the Monument of Heroes");
		}
		if (state == ColdHeroes.HERO)
		{
			_coldHeroes.add(bot);
		}
		else
		{
			_coldHeroes.remove(bot);
		}
		final String change = ColdHeroes.sync(bot, state, life.gear());
		if (change != null)
		{
			_host.logger().info("LivingPopulation: " + bot.getName() + ": " + change);
			bot.getDecisions().add(LivingClock.now(), "hero", change);
			_host.dao().update(bot);
		}
	}

	/** Above SimSpeed 1: each rotating auto-spawn's place on the sim clock (spawn instance object id), see {@link MammonRotation}. */
	private static final Map<Integer, MammonRotation.State> MAMMON_SIM = new java.util.concurrent.ConcurrentHashMap<>();

	static ZoneCatalog.Point mammonAt(int npcId)
	{
		if (LivingClock.speed() > 1)
		{
			return mammonSimAt(npcId);
		}
		MAMMON_SIM.clear(); // back at 1x the stock rotation is the truth again
		for (org.l2jmobius.gameserver.model.spawns.AutoSpawnHandler.AutoSpawnInstance spawn : org.l2jmobius.gameserver.model.spawns.AutoSpawnHandler.getInstance().getAutoSpawnInstances(npcId))
		{
			for (org.l2jmobius.gameserver.model.actor.Npc npc : spawn.getNpcList())
			{
				if (npc.isSpawned() && !npc.isDecayed())
				{
					return new ZoneCatalog.Point(npc.getX(), npc.getY(), npc.getZ());
				}
			}
		}
		return null;
	}

	/**
	 * Above SimSpeed 1 the stock AutoSpawnHandler still moves the Mammon merchants every real respawn delay, which is N
	 * times longer in sim time. The bots read where the rotation would have them on the sim clock instead
	 * ({@link MammonRotation}: same delays, same random or in-order pick). A spawn that does not rotate (no despawn
	 * delay) stands where the stock one stands.
	 * shortcut: the sim rotation starts at the switch from where the real one stands then, with a full respawn delay to
	 * go (the stock task's phase is not read); every later move follows the stock rule
	 */
	private static ZoneCatalog.Point mammonSimAt(int npcId)
	{
		final long now = LivingClock.now();
		for (org.l2jmobius.gameserver.model.spawns.AutoSpawnHandler.AutoSpawnInstance spawn : org.l2jmobius.gameserver.model.spawns.AutoSpawnHandler.getInstance().getAutoSpawnInstances(npcId))
		{
			final List<org.l2jmobius.gameserver.model.Location> places = spawn.getLocationList();
			if (!spawn.isSpawnActive() || places.isEmpty())
			{
				continue;
			}
			if (spawn.getDespawnDelay() <= 0)
			{
				for (org.l2jmobius.gameserver.model.actor.Npc npc : spawn.getNpcList())
				{
					if (npc.isSpawned() && !npc.isDecayed())
					{
						return new ZoneCatalog.Point(npc.getX(), npc.getY(), npc.getZ());
					}
				}
				continue;
			}
			final MammonRotation.State state = MAMMON_SIM.compute(spawn.getObjectId(), (id, was) ->
			{
				final MammonRotation.State from = (was != null) ? was : new MammonRotation.State(nearest(places, spawn), now, now + spawn.getRespawnDelay());
				return MammonRotation.step(from, now, spawn.getRespawnDelay(), places.size(), spawn.isRandomSpawn(), LivingPopulationManager.seededRandom());
			});
			if (MammonRotation.shown(state, now, spawn.getDespawnDelay()))
			{
				final org.l2jmobius.gameserver.model.Location at = places.get(state.index());
				return new ZoneCatalog.Point(at.getX(), at.getY(), at.getZ());
			}
		}
		return null;
	}

	/** @return the index of the location the spawn's NPC stands nearest to now (its last index when it stands nowhere) */
	private static int nearest(List<org.l2jmobius.gameserver.model.Location> places, org.l2jmobius.gameserver.model.spawns.AutoSpawnHandler.AutoSpawnInstance spawn)
	{
		for (org.l2jmobius.gameserver.model.actor.Npc npc : spawn.getNpcList())
		{
			if (npc.isSpawned() && !npc.isDecayed())
			{
				int best = 0;
				double bestDistance = Double.MAX_VALUE;
				for (int i = 0; i < places.size(); i++)
				{
					final double distance = npc.calculateDistance2D(places.get(i));
					if (distance < bestDistance)
					{
						best = i;
						bestDistance = distance;
					}
				}
				return best;
			}
		}
		return 0;
	}

	int strifeHolder()
	{
		if (org.l2jmobius.gameserver.model.sevensigns.SevenSignsAutoClose.manualCycle())
		{
			return _host.strife().holder(); // no day timers: the server may never reach a validation period, so the bots' own contest stands in for the seal and its winner holds Strife for the whole contest
		}
		return SevenSigns.getInstance().getStrifeEffectOwner(); // owner decision R9: with the day timers the server's own cycle decides Strife, whose effects apply only in the Seal Validation period, for live and paper sieges alike
	}

	void onStonesExchanged(Player player, int value)
	{
		if ((player != null) && (value > 0) && org.l2jmobius.gameserver.model.sevensigns.SevenSignsAutoClose.manualCycle() && _host.started().get())
		{
			_host.strife().add(SevenSigns.getInstance().getPlayerCabal(player.getObjectId()), -player.getObjectId(), value);
		}
	}

	int castleOf(ColdBot bot)
	{
		final org.l2jmobius.gameserver.model.clan.Clan clan = (bot.getClanId() <= 0L) ? null : org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan((int) bot.getClanId());
		if (clan == null)
		{
			return SevenSignsRules.NO_CASTLE;
		}
		if (clan.getCastleId() > 0)
		{
			return SevenSignsRules.CLAN_CASTLE;
		}
		if (clan.getAllyId() > 0)
		{
			for (org.l2jmobius.gameserver.model.clan.Clan ally : org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClanAllies(clan.getAllyId()))
			{
				if (ally.getCastleId() > 0)
				{
					return SevenSignsRules.ALLY_CASTLE;
				}
			}
		}
		return SevenSignsRules.NO_CASTLE;
	}

	void releaseClanQuests(LivingClans clans)
	{
		for (ColdBot bot : _host.bots())
		{
			if (ColdLife.CLAN_QUEST.equals(bot.getActivity()) && ((clans == null) || !clans.onQuest(bot.getId())))
			{
				bot.setLeg(null);
				bot.setActivity(ColdLife.HUNTING);
			}
		}
	}
}
