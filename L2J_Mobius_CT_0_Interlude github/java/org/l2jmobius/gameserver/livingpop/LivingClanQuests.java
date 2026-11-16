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

import static org.l2jmobius.gameserver.livingpop.LivingClans.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.logging.Level;

import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.livingpop.LivingClans.*;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.model.clan.Clan;

/** Clan quests of living clans: quest grounds, the quest tick, after a restart, rewards and the saved quest text. Bodies moved unchanged from {@link LivingClans}; state stays in the clan director. */
final class LivingClanQuests
{
	private final LivingClans _mgr;

	LivingClanQuests(LivingClans owner)
	{
		_mgr = owner;
	}

	/** @param lines clan_quest_hunts.tsv (quest_id, hunt, ground; a header line first); lines that cannot be read are skipped */
	public void setQuestGrounds(List<String> lines)
	{
		final Map<String, ColdQuest.Ground> grounds = new HashMap<>();
		for (String line : lines)
		{
			final String[] f = line.split("\t");
			try
			{
				grounds.put(f[0] + ":" + f[1], ColdQuest.ground(f[2], null));
			}
			catch (RuntimeException e)
			{
				// the header, or a broken line
			}
		}
		_mgr._questGrounds = grounds;
	}

	/** @return whether the bot is on a clan quest */
	public boolean onQuest(long botId)
	{
		for (QuestRun run : _mgr._runs.values())
		{
			for (ColdBot member : run.members)
			{
				if (member.getId() == botId)
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * The clan quests (ClanQuests), on the resolver thread: plays the runs under way one fight further when it is due, ends the runs that are over,
	 * and sends a clan whose next level needs a quest item on its quest: Q501 at clan level 3 for the Alliance Manifesto, Q503 at level 4 for the Seal
	 * of Aspiration, when its ambition goes past that level and the item is not in its warehouse yet. Its members are held ({@link ColdLife#CLAN_QUEST})
	 * from the moment they set off until the run's end, and at least as long as the run took on its own clock.
	 * Not synchronized: the runs are touched by the resolver thread only (and no bot lock is taken under the clan lock).
	 * A run is saved ({@link #encodeQuests}): after a restart it goes on where it was. Each fight is played when the run's clock reaches it in real time (the
	 * walks before it waited out), every death is paid, and the trips' gatekeeper fees are charged at the end.
	 * @param now now
	 * @param bots all bots
	 * @param life the shared context
	 * @param host the fights
	 */
	public void questTick(long now, List<ColdBot> bots, ColdLife.Context life, QuestHost host)
	{
		for (QuestRun run : new ArrayList<>(_mgr._runs.values()))
		{
			if (run.result == null)
			{
				try
				{
					run.result = replay(run, now, life, host);
					run.endAt = Math.max(now, run.startAt + run.result.ms());
					final Clan clan = ClanTable.getInstance().getClan(run.clanId);
					LOGGER.info("LivingPopulation: clan " + ((clan == null) ? run.clanId : clan.getName()) + " played " + run.label + " to its end (" + (run.result.done() ? "done" : ("fails: " + run.result.reason())) + " in " + (run.result.ms() / 60_000L) + " minutes).");
				}
				catch (Waiting e)
				{
					continue;
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: the clan quest of clan " + run.clanId + " failed: " + e.getMessage(), e);
					run.result = new ClanQuests.Result(false, now - run.startAt, Map.of(), 0L, 0L, "it broke off", List.of());
					run.endAt = now;
				}
			}
			if (now >= run.endAt)
			{
				_mgr._runs.remove(run.clanId);
				_mgr._questsDirty = true;
				try
				{
					finishQuest(run, now, life, host);
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: finishing the clan quest of clan " + run.clanId + " failed: " + e.getMessage(), e);
				}
			}
		}
		if (_mgr._questGrounds.isEmpty() || (now < _mgr._nextQuestAt))
		{
			return;
		}
		_mgr._nextQuestAt = now + PASS_INTERVAL_MS;
		final Map<Long, ColdBot> byChar = new HashMap<>();
		for (ColdBot bot : bots)
		{
			if (bot.getCharId() > 0)
			{
				byChar.put(bot.getCharId(), bot);
			}
		}
		for (ClanRules.Entry entry : new ArrayList<>(_mgr._book.entries()))
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			if ((clan == null) || _mgr._runs.containsKey(clan.getId()) || (_mgr._questRetryAt.getOrDefault(clan.getId(), 0L) > now))
			{
				continue;
			}
			final int level = clan.getLevel();
			final int item = (level == 3) ? ClanQuests.ALLIANCE_MANIFESTO : (level == 4) ? ClanQuests.SEAL_OF_ASPIRATION : 0;
			if ((item == 0) || (entry.roll().ambition() <= level) || (clan.getWarehouse().getItemByItemId(item) != null))
			{
				continue;
			}
			final ColdBot leader = byChar.get((long) clan.getLeaderId());
			if ((leader == null) || !free(leader, life))
			{
				continue;
			}
			final List<ColdBot> others = new ArrayList<>();
			for (ColdBot bot : bots)
			{
				if ((bot != leader) && (bot.getClanId() == clan.getId()) && free(bot, life) && ((item == ClanQuests.SEAL_OF_ASPIRATION) || (bot.getLevel() >= ClanQuests.STATUE_MIN_LEVEL)))
				{
					others.add(bot);
				}
			}
			others.sort((a, b) -> Integer.compare(b.getLevel(), a.getLevel()));
			final int wanted = (item == ClanQuests.ALLIANCE_MANIFESTO) ? ClanQuests.SYMBOLS : (PARTY_SIZE - 1);
			if ((item == ClanQuests.ALLIANCE_MANIFESTO) && (others.size() < wanted))
			{
				continue; // three members above level 39 take the symbols
			}
			final List<ColdBot> members = new ArrayList<>();
			members.add(leader);
			members.addAll(others.subList(0, Math.min(wanted, others.size())));
			final Map<Long, Point> at = new LinkedHashMap<>();
			final Map<Long, Long> adena = new HashMap<>();
			for (ColdBot bot : members.subList(1, members.size()))
			{
				at.put(bot.getId(), ColdLife.point(bot));
				adena.put(bot.getId(), bot.getAdena());
			}
			final Map<Long, ClanQuests.Purse> purses = new HashMap<>();
			for (ColdBot bot : members)
			{
				// The replays choose the same ways. shortcut: the adena its quest spans earn on the way is not counted for the fees (nor a level reached on the
				// way for the free teleport); upgrade by recording each trip's choice with the played fights.
				purses.put(bot.getId(), new ClanQuests.Purse(bot.getAdena(), bot.getEscapes(), ColdLife.freeTeleport(bot, life)));
			}
			final QuestRun run = new QuestRun(clan.getId(), item, members, ColdLife.point(leader), at, adena, _mgr._random.nextLong(), (life.risk() == null) ? 0L : life.risk().recoverMs(), now, new ArrayList<>(), purses);
			for (ColdBot bot : members)
			{
				synchronized (bot)
				{
					bot.setZone(null);
					bot.setTown(null);
					bot.setActivity(ColdLife.CLAN_QUEST);
					bot.setLeg(TravelLeg.stay(ColdLife.point(bot), now, QUEST_RETRY_MS)); // held; the run sends it home when it ends
					bot.getDecisions().add(now, null, "Set off on the clan quest " + run.label + " for " + clan.getName() + " with " + (members.size() - 1) + " members");
					bot.setUpdatedAt(now);
					_mgr._dao.update(bot);
				}
			}
			_mgr._runs.put(clan.getId(), run);
			_mgr._questsDirty = true;
			host.prepare(ClanQuests.spawnedFighters(item, members), ClanQuests.spawnedFoes(item)); // measured while they walk and hunt, before the first spawned fight comes up
			LOGGER.info("LivingPopulation: clan " + clan.getName() + " set off on " + run.label + " with " + members.size() + " members.");
		}
	}

	/**
	 * Plays the run's script from the start with its own dice: fights played before are answered from the record, and the first new one is fought now
	 * if it is due, else the replay stops ({@link Waiting}).
	 * @return how the run went, once the script reaches its end
	 */
	ClanQuests.Result replay(QuestRun run, long now, ColdLife.Context life, QuestHost host)
	{
		final Map<Long, ColdBot> byId = new HashMap<>();
		for (ColdBot bot : run.members)
		{
			byId.put(bot.getId(), bot);
		}
		final int[] next = { 0 };
		final long[] due = { 0L }; // the next fight's start on the run's clock
		final ClanQuests.Fights fights = new ClanQuests.Fights()
		{
			@Override
			public void due(long ms)
			{
				due[0] = ms;
			}

			/** @return the fight the script asks for next: from the record, or fought now when it is due */
			private ClanQuests.Span play(java.util.function.Supplier<ClanQuests.Span> fight)
			{
				if (next[0] < run.played.size())
				{
					return run.played.get(next[0]++);
				}
				if (now < (run.startAt + due[0]))
				{
					throw WAITING; // the walks and fights before it have not taken their time yet
				}
				final ClanQuests.Span span = fight.get();
				run.played.add(span);
				_mgr._questsDirty = true;
				next[0]++;
				return span;
			}

			@Override
			public ClanQuests.Span span(long id, String hunt)
			{
				final ColdQuest.Ground ground = _mgr._questGrounds.get(run.quest + ":" + hunt);
				final ColdBot bot = byId.get(id);
				return play(() -> ((ground == null) || (bot == null)) ? null : onlyHunted(host.span(bot, ground), ground));
			}

			@Override
			public ClanQuests.Span partySpan(List<Long> team, String hunt)
			{
				final ColdQuest.Ground ground = _mgr._questGrounds.get(run.quest + ":" + hunt);
				final List<ColdBot> party = new ArrayList<>();
				for (long id : team)
				{
					party.add(byId.get(id));
				}
				return play(() -> (ground == null) ? null : onlyHunted(host.partySpan(party, ground), ground));
			}

			@Override
			public Point at(String hunt)
			{
				final ColdQuest.Ground ground = _mgr._questGrounds.get(run.quest + ":" + hunt);
				return (ground == null) ? null : ground.at();
			}

			@Override
			public long travelMs(Point from, Point to)
			{
				return way(from, to).walkMs();
			}

			@Override
			public ClanQuests.Way way(Point from, Point to)
			{
				return ClanQuests.ways(from, to, life.catalog(), life.travel().moveSpeed(), life.travel().escapeCastMs());
			}

			@Override
			public ClanQuests.Purse purse(long id)
			{
				final ClanQuests.Purse purse = run.purses.get(id);
				if (purse != null)
				{
					return purse;
				}
				// A run saved before purses were: its trips were taken by time alone and their fees are owed (free as the bot's level says now).
				final ColdBot bot = byId.get(id);
				return new ClanQuests.Purse(Long.MAX_VALUE, Long.MAX_VALUE, (bot != null) && ColdLife.freeTeleport(bot, life));
			}

			@Override
			public ClanQuests.Span fight(List<Long> team, List<Integer> foes)
			{
				final List<ColdBot> party = new ArrayList<>();
				for (long id : team)
				{
					party.add(byId.get(id));
				}
				return play(() ->
				{
					final boolean settle = (run.notReadySince > 0L) && !ClanQuests.waitForMeasures(run.notReadySince, now, host.measureWaitMs());
					final ClanQuests.Span span = host.fight(party, foes, settle);
					if (span == ClanQuests.NOT_READY)
					{
						if (run.notReadySince == 0L)
						{
							run.notReadySince = now;
							host.prepare(party, ClanQuests.spawnedFoes(run.item)); // the fight just came up: its team against the run's other foes too (Q501: the payer alone)
						}
						throw WAITING; // not recorded: played again on a later tick
					}
					run.notReadySince = 0L;
					return span;
				});
			}
		};
		final Random dice = new Random(run.seed);
		final long leaderId = run.members.get(0).getId();
		return (run.item == ClanQuests.ALLIANCE_MANIFESTO) ? ClanQuests.alliance(leaderId, run.leaderAt, run.at, fights, run.adena, run.recoverMs, dice) : ClanQuests.aspiration(leaderId, run.leaderAt, run.at, fights, run.recoverMs, dice);
	}

	/**
	 * @return the span with only the kills of the hunt's own monsters (the hunter picks them first, but takes another monster when none of them is in
	 *         reach, and the script counts any kill it is told of)
	 */
	private static ClanQuests.Span onlyHunted(ClanQuests.Span span, ColdQuest.Ground ground)
	{
		if ((span == null) || (ground.counts() == null) || ground.counts().isEmpty())
		{
			return span;
		}
		final List<Integer> kept = new ArrayList<>();
		for (int id : span.killed())
		{
			if (ground.counts().containsKey(id))
			{
				kept.add(id);
			}
		}
		return new ClanQuests.Span(span.ms(), kept, span.dead());
	}

	/**
	 * @return whether the bot can leave for a clan quest: cold, hunting, in no party, no class change due, a Scroll of Escape to come home with, no cursed
	 *         weapon (its bearer cannot group: it leaves any party it is in)
	 */
	boolean free(ColdBot bot, ColdLife.Context life)
	{
		return !bot.isHotLock() && (bot.getParty() == 0L) && ColdLife.isHunting(bot.getActivity()) && !ColdLife.classChangePending(bot, life) && (bot.getEscapes() >= 1L) && !onQuest(bot.getId()) && !LivingPopulationManager.holdsCursed(bot);
	}

	/**
	 * The run is over: Athrea's fee, the gatekeeper fees and every death are paid, a done run puts the item in the clan warehouse and the quest's SP on the
	 * leader, and everyone goes home (the deaths' recovery was on the run's clock).
	 */
	private void finishQuest(QuestRun run, long now, ColdLife.Context life, QuestHost host)
	{
		final Clan clan = ClanTable.getInstance().getClan(run.clanId);
		final ClanQuests.Result result = run.result;
		boolean done = result.done() && (clan != null);
		if (done)
		{
			try
			{
				deposit(clan, run.item, 1);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: the clan quest item could not be put in the warehouse of clan " + clan.getName() + ": " + e.getMessage(), e);
				done = false; // no item, no reward: the clan tries again later
				_mgr._questRetryAt.put(run.clanId, now + QUEST_RETRY_MS);
			}
			if (done)
			{
				LOGGER.info("LivingPopulation: clan " + clan.getName() + " finished " + run.label + ".");
			}
		}
		else
		{
			_mgr._questRetryAt.put(run.clanId, now + QUEST_RETRY_MS);
		}
		final ColdBot leader = run.members.get(0);
		for (ColdBot bot : run.members)
		{
			try
			{
				synchronized (bot)
				{
					if (!ColdLife.CLAN_QUEST.equals(bot.getActivity()))
					{
						continue; // taken off the quest meanwhile (removed from the population, say)
					}
					final List<DecisionLog.Event> events = new ArrayList<>();
					if ((bot.getId() == result.payer()) && (result.fee() > 0L))
					{
						bot.setAdena(Math.max(0L, bot.getAdena() - result.fee()));
						events.add(new DecisionLog.Event(null, "Paid Athrea " + DecisionLog.num(result.fee()) + " adena for the chests"));
					}
					if (done && (bot == leader))
					{
						final long sp = ColdQuest.rewardSp(run.sp());
						bot.setSp(Math.min(ColdEconomy.MAX_ADENA, bot.getSp() + sp));
						events.add(new DecisionLog.Event(null, "Finished " + run.label + ": the item is in the clan warehouse, " + DecisionLog.num(sp) + " SP"));
					}
					else if (!done)
					{
						events.add(new DecisionLog.Event(null, "The clan quest " + run.label + " failed: " + result.reason()));
					}
					for (int death = result.deaths().getOrDefault(bot.getId(), 0); death > 0; death--)
					{
						host.death(bot, run.label, events);
					}
					final int tripEscapes = result.escapes().getOrDefault(bot.getId(), 0);
					bot.setEscapes(Math.max(0L, bot.getEscapes() - 1L - tripEscapes)); // one per teleported trip, and the one home
					if (tripEscapes > 0)
					{
						events.add(new DecisionLog.Event(null, "Used " + tripEscapes + " Scroll" + ((tripEscapes == 1) ? "" : "s") + " of Escape on the clan quest's trips"));
					}
					final Point from = ColdLife.point(bot);
					final ZoneCatalog.Town town = life.catalog().nearestShoppingTown(from);
					final long fees = Math.min(Math.max(0L, bot.getAdena()), result.fees().getOrDefault(bot.getId(), 0L)); // what it holds at most
					if (fees > 0L)
					{
						bot.setAdena(bot.getAdena() - fees);
						EconomyLedger.get().money(EconomyLedger.Flow.TELEPORTS, bot, (town == null) ? null : town.name(), fees);
						events.add(new DecisionLog.Event(null, "Paid the gatekeepers " + DecisionLog.num(fees) + " adena on the clan quest's trips"));
					}
					if (town != null)
					{
						ColdLife.moveTo(bot, town.arrival());
						bot.setTown(town.name());
					}
					bot.setActivity(ColdLife.TO_TOWN);
					bot.setLeg(TravelLeg.stay(ColdLife.point(bot), now, life.travel().escapeCastMs()));
					bot.getDecisions().addTick(now, events);
					bot.setUpdatedAt(now);
					_mgr._dao.update(bot);
				}
			}
			catch (Exception e)
			{
				// One member's failure must not leave the others held on the quest.
				LOGGER.log(Level.WARNING, "LivingPopulation: sending " + bot.getName() + " home from its clan quest failed: " + e.getMessage(), e);
				bot.setActivity(ColdLife.TO_TOWN);
				bot.setLeg(null);
			}
		}
	}

	/**
	 * Drops every run under way (clan quests cannot be played now). Resolver thread.
	 * @return whether there were any
	 */
	public boolean dropQuests()
	{
		if (_mgr._runs.isEmpty())
		{
			return false;
		}
		_mgr._runs.clear();
		_mgr._questsDirty = true;
		return true;
	}

	/** The runs were written to disk: nothing waits to be saved. Resolver thread. */
	public void questsSaved()
	{
		_mgr._questsDirty = false;
	}

	/** @return whether the runs changed since they were last saved ({@link #questsSaved}) */
	public boolean questsDirty()
	{
		return _mgr._questsDirty;
	}

	/** @return the runs under way and the clans waiting to try again, as text (LivingPopulation-clanquests.txt). Resolver thread. */
	public String encodeQuests()
	{
		final List<ClanQuests.Saved> runs = new ArrayList<>();
		for (QuestRun run : _mgr._runs.values())
		{
			runs.add(run.saved());
		}
		return ClanQuests.encode(new ClanQuests.Book(runs, new HashMap<>(_mgr._questRetryAt)));
	}

	/**
	 * Puts back the runs saved before a restart: a run goes on where it was when its clan stands and all its members are still held on it (the caller sends
	 * the members of a run not put back to hunting). Called once the bots are loaded, before the first tick.
	 * @param text what {@link #encodeQuests} wrote
	 * @param bots the bots
	 */
	public void restoreQuests(String text, List<ColdBot> bots)
	{
		final ClanQuests.Book book = ClanQuests.decode(text);
		_mgr._questRetryAt.putAll(book.retryAt());
		final Map<Long, ColdBot> byId = new HashMap<>();
		for (ColdBot bot : bots)
		{
			byId.put(bot.getId(), bot);
		}
		for (ClanQuests.Saved saved : book.runs())
		{
			final List<Long> ids = new ArrayList<>();
			ids.add(saved.leader());
			ids.addAll(saved.at().keySet());
			final List<ColdBot> members = new ArrayList<>();
			boolean whole = ClanTable.getInstance().getClan(saved.clanId()) != null;
			for (long id : ids)
			{
				final ColdBot bot = byId.get(id);
				whole &= (bot != null) && ColdLife.CLAN_QUEST.equals(bot.getActivity());
				members.add(bot);
			}
			if (!whole)
			{
				LOGGER.warning("LivingPopulation: the saved clan quest of clan " + saved.clanId() + " lost a member or its clan; its members go back to hunting.");
				continue;
			}
			final QuestRun run = new QuestRun(saved.clanId(), saved.item(), members, saved.leaderAt(), saved.at(), saved.adena(), saved.seed(), saved.recoverMs(), saved.startAt(), saved.played(), saved.purses());
			_mgr._runs.put(run.clanId, run);
			LOGGER.info("LivingPopulation: clan " + saved.clanId() + " goes on with " + run.label + " (" + saved.played().size() + " fights played).");
		}
	}
}
