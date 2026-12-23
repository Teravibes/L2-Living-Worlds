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
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.FeatureConfig;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.livingpop.LivingClans.*;
import org.l2jmobius.gameserver.managers.BotClanManager;
import org.l2jmobius.gameserver.managers.IdManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.clan.ClanMember;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.PledgeShowInfoUpdate;
import org.l2jmobius.gameserver.network.serverpackets.PledgeShowMemberListAdd;
import org.l2jmobius.gameserver.network.serverpackets.PledgeShowMemberListDelete;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;

/** Who is in a living clan: founding, recruiting, joining, leaving, pledge units and what a clan would take. Bodies moved unchanged from {@link LivingClans}; state stays in the clan director. */
final class LivingClanMembership
{
	private final LivingClans _mgr;

	LivingClanMembership(LivingClans owner)
	{
		_mgr = owner;
	}

	/** Clears the clan of a bot the server no longer counts as a member, and links the hot ones to their clan. */
	void reconcile(List<ColdBot> bots)
	{
		Map<Long, Player> hot = null;
		for (ColdBot bot : bots)
		{
			if (bot.getClanId() == 0L)
			{
				continue;
			}
			final Clan clan = ClanTable.getInstance().getClan((int) bot.getClanId());
			if ((clan == null) || !clan.isMember((int) bot.getCharId()))
			{
				if (!(_mgr._academyOf.containsKey(bot.getId()) && ClanRules.graduates(1, ClassPath.tier(bot.getClassId()))))
				{
					bot.getClanLife().left((int) bot.getClanId(), LivingClock.now()); // it stays away from that clan for the rejoin wait (not a graduate: the server gives it none)
				}
				bot.setClanId(0L); // dismissed by a real clan's leader, or the clan is gone
				continue;
			}
			if (bot.getClanLife().joinedAt() == 0L)
			{
				bot.getClanLife().joined(LivingClock.now()); // in a clan from before its join time was kept: it counts from now
			}
			if (hot == null)
			{
				hot = PhantomManager.getInstance().livingPopulationPhantoms();
			}
			final Player player = hot.get(bot.getId());
			if (player != null)
			{
				final ClanMember member = clan.getClanMember(player.getObjectId());
				if (ClanRules.needsAttach(clan.getId(), (member != null) && (member.getPlayer() == player), player.getClanId()))
				{
					ThreadPool.execute(() -> attach(player, clan));
				}
			}
		}
	}

	void found(long now, List<ColdBot> bots, Map<Long, long[]> rows, Map<Long, ColdBot> byChar)
	{
		final Set<Integer> covered = new HashSet<>();
		for (ClanRules.Entry entry : _mgr._book.entries())
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			final ColdBot leader = (clan == null) ? null : byChar.get((long) clan.getLeaderId());
			if (leader != null)
			{
				covered.add(ClassPath.gearClass(leader.getClassId(), leader.getId()));
			}
		}
		int foundingNow = 0; // hot foundings still on the game thread: their clans are not in the book yet
		for (Flight flight : _mgr._inFlight.values())
		{
			if (flight.founding())
			{
				covered.add(flight.gearClass());
				foundingNow++;
			}
		}
		final Map<Long, ColdBot> eligible = new HashMap<>();
		final List<ClanRules.Candidate> candidates = new ArrayList<>();
		for (ColdBot bot : bots)
		{
			final long[] row = rows.get(bot.getCharId());
			if (!usable(bot) || _mgr._inFlight.containsKey(bot.getId()) || !ClanRules.mayFound(bot.getLevel(), (int) bot.getClanId(), (row == null) ? 0L : row[2], now))
			{
				continue;
			}
			final int third = ClassPath.gearClass(bot.getClassId(), bot.getId());
			if (ClanRules.isThird(third))
			{
				eligible.put(bot.getId(), bot);
				candidates.add(new ClanRules.Candidate(bot.getId(), bot.getLevel(), third, _mgr.groundOf(bot.getZone())));
			}
		}
		final ClanRules.Settings settings = SETTINGS;
		final int wanted = ClanRules.clanCount(bots.size(), settings.clanCount(), settings.botsPerClan()) - _mgr._book.entries().size() - foundingNow;
		if (wanted <= 0)
		{
			return; // as many clans as set, or more (a lowered count founds no new ones; the clans there stay)
		}
		if (candidates.isEmpty())
		{
			return;
		}
		// Not every missing clan at once: each one is founded this pass by chance, a random wait with the mean FoundingMeanHours.
		final int foundings = ClanRules.foundingsNow(wanted, ClanRules.foundingChance(PASS_INTERVAL_MS, FOUNDING_MEAN_MS), _mgr._random::nextDouble);
		if (foundings <= 0)
		{
			return;
		}
		for (ClanRules.Candidate chosen : ClanRules.chooseLeaders(candidates, covered, foundings, c -> ClanRules.leaderScore(eligible.get(c.id()).getTraits(), eligible.get(c.id()).getPartners().partners().size(), settings)))
		{
			found(eligible.get(chosen.id()), now);
		}
	}

	/**
	 * @param clan a clan
	 * @return its pledges in the order a recruit fills them: the academy first (it pays the clan reputation when its members graduate), then the main
	 *         pledge, then the royal guards and orders of knights it has made
	 */
	static List<Integer> pledgeOrder(Clan clan)
	{
		final List<Integer> types = new ArrayList<>();
		if (clan.getSubPledge(ClanRules.ACADEMY) != null)
		{
			types.add(ClanRules.ACADEMY);
		}
		types.add(ClanRules.MAIN);
		final List<Integer> units = new ArrayList<>();
		for (Clan.SubPledge unit : clan.getAllSubPledges())
		{
			if (unit.getId() != ClanRules.ACADEMY)
			{
				units.add(unit.getId());
			}
		}
		units.sort(null);
		types.addAll(units);
		return types;
	}

	/** @return how many more one pledge of the clan takes: up to its cap at the clan's level, and the clan all together up to the members it aims for */
	static int pledgeRoom(Clan clan, int target, int type)
	{
		return ClanRules.unitRoom(target, clan.getMembersCount(), clan.getMaxNrOfMembers(type), clan.getSubPledgeMembersCount(type));
	}

	/** @return the pledge of the clan the bot joins (pledgeOrder: the academy only for a bot it may take), or null when none has room for it */
	private static Integer pledgeFor(ColdBot bot, ClanView view)
	{
		for (int type : pledgeOrder(view.clan()))
		{
			if ((pledgeRoom(view.clan(), view.entry().roll().size(), type) > 0) && ((type != ClanRules.ACADEMY) || ClanRules.mayJoinAcademy(bot.getLevel(), ClassPath.tier(bot.getClassId()))))
			{
				return type;
			}
		}
		return null;
	}

	/** @return the living clans that can take members now (a leader among the bots, no clan penalty), with their members' roles */
	List<ClanView> views(long now, List<ColdBot> bots, Map<Long, ColdBot> byChar)
	{
		final Map<Integer, Set<Long>> membersByClan = new HashMap<>();
		for (ColdBot bot : bots)
		{
			if (bot.getClanId() != 0L)
			{
				membersByClan.computeIfAbsent((int) bot.getClanId(), k -> new HashSet<>()).add(bot.getId());
			}
		}
		final List<ClanView> views = new ArrayList<>();
		for (ClanRules.Entry entry : new ArrayList<>(_mgr._book.entries()))
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			final ColdBot leader = (clan == null) ? null : byChar.get((long) clan.getLeaderId());
			if (leader == null)
			{
				continue;
			}
			final List<ClanRules.ClanRole> roles = new ArrayList<>();
			for (ClanMember member : clan.getMembers())
			{
				final ColdBot bot = byChar.get((long) member.getObjectId());
				roles.add(ClanRules.roleOf((bot != null) ? ClassPath.gearClass(bot.getClassId(), bot.getId()) : member.getClassId()));
			}
			views.add(new ClanView(clan, leader, entry, roles, membersByClan.getOrDefault(entry.clanId(), Set.of())));
		}
		return views;
	}

	/** @return how well the bot fits the clan, 0 to 1 */
	double fit(ColdBot bot, ClanView view, ClanRules.Settings settings)
	{
		int runs = 0;
		for (PartyHistory.Partner partner : bot.getPartners().partners())
		{
			if (view.memberBots().contains(partner.botId()))
			{
				runs += partner.runs();
			}
		}
		final List<ClanRules.ClanRole> others = new ArrayList<>(view.roles());
		if (bot.getClanId() == view.clan().getId())
		{
			others.remove(ClanRules.roleOf(ClassPath.gearClass(bot.getClassId(), bot.getId()))); // judged as if it were not counted yet
		}
		final boolean sameZone = (bot.getZone() != null) && _mgr.groundOf(bot.getZone()).equals(_mgr.groundOf(view.leader().getZone())); // the same ground: its areas lie within a walk
		return ClanRules.fit(ClanRules.roleNeed(ClanRules.roleOf(ClassPath.gearClass(bot.getClassId(), bot.getId())), others), runs, sameZone, bot.getLevel() - view.leader().getLevel(), settings);
	}

	/**
	 * Phase 2 joining: a clanless bot that wants a clan this pass (by its sociability) looks at every living clan with room and joins
	 * the one that fits it best (the role it would fill, the clanmates it partied with, the leader's zone and level), when the fit is
	 * good enough. The best matches go first; a clan it left stays out of reach for the rejoin wait. It joins the clan's academy when the
	 * academy may take it and has room, else the main pledge, else a royal guard or an order of knights (pledgeFor), so a clan grows past
	 * its main pledge into the members its levels 6 to 8 need.
	 */
	void recruit(long now, List<ColdBot> bots, Map<Long, long[]> rows, Map<Long, ColdBot> byChar)
	{
		final ClanRules.Settings settings = SETTINGS;
		final List<ClanView> views = new ArrayList<>();
		for (ClanView view : views(now, bots, byChar))
		{
			if ((view.clan().getCharPenaltyExpiryTime() <= now) && (view.room() > 0))
			{
				views.add(view);
			}
		}
		if (views.isEmpty())
		{
			return;
		}
		record Match(ColdBot bot, List<ClanView> options, double fit)
		{
		}
		final List<Match> matches = new ArrayList<>();
		final long real = LivingClock.now(); // the bots' own stamps (when each left a clan) are on the living clock
		for (ColdBot bot : bots)
		{
			final long[] row = rows.get(bot.getCharId());
			if (!usable(bot) || _mgr._inFlight.containsKey(bot.getId()) || (bot.getClanId() != 0L) || ((row != null) && (row[1] > 0L) && ((row[1] + OfflineRecommends.stockOffset()) > now))) // no join penalty (Clan.java:2266); the column is real time, read on the sim's clock
			{
				continue;
			}
			if (_mgr._random.nextDouble() >= ClanRules.lookChance(bot.getTraits().sociability(), settings))
			{
				continue; // not looking this pass
			}
			// Every clan that fits it well enough, best first, so a full first choice falls through to the next one.
			final Map<ClanView, Double> fits = new HashMap<>();
			for (ClanView view : views)
			{
				if (!bot.getClanLife().staysAway(view.clan().getId(), real, settings.rejoinWaitMs()))
				{
					final double fit = fit(bot, view, settings);
					if ((fit * 100.0) >= settings.joinMinFit())
					{
						fits.put(view, fit);
					}
				}
			}
			if (!fits.isEmpty())
			{
				final List<ClanView> options = new ArrayList<>(fits.keySet());
				options.sort(Comparator.comparingDouble((ClanView v) -> -fits.get(v)).thenComparingInt(v -> v.clan().getId()));
				matches.add(new Match(bot, options, fits.get(options.get(0))));
			}
		}
		matches.sort(Comparator.comparingDouble((Match m) -> -m.fit()).thenComparingLong(m -> m.bot().getId()));
		final Map<Integer, Integer> room = new HashMap<>();
		for (ClanView view : views)
		{
			// Members come one by one at random times (ClanJoinMeanHours), not all in the pass the clan has room: the best fitting bots are
			// still the ones it takes.
			room.put(view.clan().getId(), ClanRules.intake(PASS_INTERVAL_MS, JOIN_MEAN_MS, view.room(), _mgr._random::nextDouble));
		}
		int joins = JOINS_PER_PASS;
		for (Match match : matches)
		{
			if (joins <= 0)
			{
				break;
			}
			for (ClanView view : match.options())
			{
				final int clanId = view.clan().getId();
				final Integer pledge = (room.get(clanId) > 0) ? pledgeFor(match.bot(), view) : null;
				if ((pledge != null) && joinRecruited(match.bot(), view.clan(), pledge))
				{
					room.merge(clanId, -1, Integer::sum);
					joins--;
					break;
				}
			}
		}
	}

	/**
	 * Phase 2 leaving: every member but a leader judges its clan (few partners among its clanmates, a clan that does not grow toward its
	 * ambition, a clan elsewhere that suits it much better) and may leave by the daily chance its unhappiness and loyalty give, through the
	 * server's own withdraw with its join penalty. A bot in a real player's clan leaves at a share of that chance, and not while the
	 * clan's leader is online. At most {@code LeavesPerPass} leave in a pass.
	 */
	void leave(List<ColdBot> bots, Map<Long, ColdBot> byChar)
	{
		final ClanRules.Settings settings = SETTINGS;
		final long now = LivingClock.now(); // the bots' join times and rejoin waits are on the living clock
		final List<ClanView> views = views(now, bots, byChar);
		final Map<Integer, ClanView> byClan = new HashMap<>();
		for (ClanView view : views)
		{
			byClan.put(view.clan().getId(), view);
		}
		int leaves = settings.leavesPerPass();
		final List<ColdBot> shuffled = new ArrayList<>(bots);
		java.util.Collections.shuffle(shuffled, _mgr._random);
		for (ColdBot bot : shuffled)
		{
			final Clan clan = (bot.getClanId() == 0L) ? null : ClanTable.getInstance().getClan((int) bot.getClanId());
			if ((clan == null) || (clan.getLeaderId() == bot.getCharId()) || !usable(bot) || _mgr._inFlight.containsKey(bot.getId()))
			{
				continue;
			}
			final ClanView own = byClan.get(clan.getId());
			final boolean playerClan = !_mgr.isLivingClan(clan.getId());
			// The share of its clanmates (bots) it partied with.
			int mates = 0;
			int partied = 0;
			for (ClanMember member : clan.getMembers())
			{
				final ColdBot mate = byChar.get((long) member.getObjectId());
				if ((mate != null) && (mate != bot))
				{
					mates++;
					if (bot.getPartners().runsWith(mate.getId()) > 0)
					{
						partied++;
					}
				}
			}
			final double share = (mates == 0) ? 1.0 : (partied / (double) mates);
			final ClanRules.Entry entry = _mgr._book.get(clan.getId());
			final boolean belowAmbition = (entry != null) && (clan.getLevel() < entry.roll().ambition());
			final double days = (bot.getClanLife().joinedAt() == 0L) ? 0.0 : ((now - bot.getClanLife().joinedAt()) / 86_400_000.0);
			double betterBy = 0.0;
			if (!playerClan && !views.isEmpty()) // a bot in a real player's clan is not lured away to a living clan
			{
				final double current = (own == null) ? 0.0 : fit(bot, own, settings);
				for (ClanView view : views)
				{
					if ((view.clan() != clan) && (view.room() > 0) && !bot.getClanLife().staysAway(view.clan().getId(), now, settings.rejoinWaitMs()))
					{
						betterBy = Math.max(betterBy, fit(bot, view, settings) - current);
					}
				}
			}
			final ClanRules.Mood mood = ClanRules.mood(share, belowAmbition, days, bot.getTraits().ambition(), betterBy, settings);
			bot.getClanLife().mood(mood.unhappiness(), mood.why());
			if (leaves <= 0)
			{
				continue; // still judged, so the tools show every member's mood
			}
			if (playerClan && settings.playerClanKeepWhileLeaderOnline() && (clan.getLeader() != null) && clan.getLeader().isOnline())
			{
				continue;
			}
			if (_mgr._random.nextDouble() < ClanRules.leaveChance(mood.unhappiness(), bot.getTraits().loyalty(), playerClan, PASS_INTERVAL_MS, settings))
			{
				if (_mgr.withdraw(bot, clan, mood.why()))
				{
					leaves--;
				}
			}
		}
	}

	void leaveNow(ColdBot bot, Clan clan, Player player, String why)
	{
		final long now = LivingClock.now(); // the bot's join penalty is the living clock's: it lasts its days of sim time at any speed (the row is read back against it in recruit)
		clan.removeClanMember((int) bot.getCharId(), (now - OfflineRecommends.stockOffset()) + java.util.concurrent.TimeUnit.DAYS.toMillis(PlayerConfig.ALT_CLAN_JOIN_DAYS)); // also writes the character row
		final SystemMessage left = new SystemMessage(SystemMessageId.S1_HAS_WITHDRAWN_FROM_THE_CLAN);
		left.addString(bot.getName());
		clan.broadcastToOnlineMembers(left);
		clan.broadcastToOnlineMembers(new PledgeShowMemberListDelete(bot.getName()));
		if (player != null)
		{
			player.sendPacket(SystemMessageId.YOU_HAVE_WITHDRAWN_FROM_THE_CLAN);
			player.broadcastUserInfo();
		}
		bot.setClanId(0L);
		bot.getClanLife().left(clan.getId(), now);
		bot.getDecisions().add(now, null, "Left the clan " + clan.getName() + ((why == null) ? "" : (" (" + why + ")")));
		if (!bot.isHotLock())
		{
			_mgr._dao.update(bot);
		}
		LOGGER.fine("LivingPopulation: " + bot.getName() + " left the clan " + clan.getName() + ".");
	}

	/**
	 * Founds a clan with the bot as leader: the server's own {@code Clan} (what {@code ClanTable.createClan} does after its checks,
	 * ClanTable.java:196-233, without a Player and its packets), stored by {@code Clan.store}.
	 */
	boolean found(ColdBot leader, long now)
	{
		final int charId = characterOf(leader);
		final int[] look = (charId == 0) ? null : appearance(charId);
		if (look == null)
		{
			return false;
		}
		final String name = ColdSeedPlan.newName(_mgr._random, n -> (ClanTable.getInstance().getClanByName(n) != null) || inFlightName(n));
		if (!ClanRules.validName(name))
		{
			return false;
		}
		final Set<String> used = _mgr._book.crests();
		used.addAll(BotClanManager.getInstance().crestSets());
		for (Flight flight : _mgr._inFlight.values()) // the crests of foundings still waiting on the game thread
		{
			if (flight.founding())
			{
				used.add(flight.crest());
			}
		}
		final String crest = ClanRules.pickCrest(_mgr.crestSets(), used, _mgr._random);
		if (crest == null)
		{
			LOGGER.warning("LivingPopulation: every crest set is used; the clan " + name + " has none.");
		}
		final String crestSet = (crest == null) ? "" : crest;
		final Player player = live(leader);
		if (player != null)
		{
			// A hot leader founds it as a player does: the server's own ClanTable.createClan on its live character, on the game thread.
			if (_mgr._inFlight.putIfAbsent(leader.getId(), new Flight(name, crestSet, ClassPath.gearClass(leader.getClassId(), leader.getId()))) == null)
			{
				ThreadPool.execute(() -> foundHot(leader, player, charId, name, crestSet, now));
			}
			return true;
		}
		final Clan clan = new Clan(IdManager.getInstance().getNextId(), name);
		clan.setLeader(new ClanMember(clan, leader.getName(), leader.getLevel(), leader.getClassId(), charId, look[0] != 0, look[1]));
		clan.store(); // Clan.java:1036
		ClanTable.getInstance().registerClan(clan);
		if (!store(charId, clan.getId(), LEADER_GRADE))
		{
			// shortcut: destroyClan gives the leader's row the server's clan-create penalty (Clan.removeMemberInDatabase); only on a failed
			// character write, so the bot just waits that penalty out. Clear it here if such failures turn out to happen.
			ClanTable.getInstance().destroyClan(clan.getId()); // no clan left behind with a leader whose row does not point to it
			return false;
		}
		recordFounding(leader, clan, crestSet, now);
		return true;
	}

	/**
	 * The hot founding on the game thread (ClanTable.createClan sends the character's packets and fires the clan-create event). It runs only
	 * while the character is still this bot's live one; else nothing happens and a later pass decides again. The book gets the clan only
	 * once the server made it and the character row points to it; a clan whose row write failed is dissolved again.
	 */
	private void foundHot(ColdBot leader, Player player, int charId, String name, String crest, long now)
	{
		try
		{
			synchronized (leader) // the cooling captures under this lock, so the bot does not change hands mid-founding
			{
				synchronized (_mgr) // against answerInvite joining it to a real clan at the same moment
				{
					if (!stillLive(leader, player) || (leader.getClanId() != 0L))
					{
						return;
					}
					final long createPenalty = player.getClanCreateExpiryTime();
					final Clan clan = ClanTable.getInstance().createClan(player, name);
					if (clan == null)
					{
						return; // the server refused (for example the name was just taken): a later pass picks again
					}
					if (!store(charId, clan.getId(), LEADER_GRADE))
					{
						ClanTable.getInstance().destroyClan(clan.getId());
						player.setClanCreateExpiryTime(createPenalty); // the dissolution's create penalty is not the bot's doing
						return;
					}
					recordFounding(leader, clan, crest, now);
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: the hot founding of " + name + " failed: " + e.getMessage(), e);
		}
		finally
		{
			_mgr._inFlight.remove(leader.getId());
		}
	}

	/** @return whether a hot founding still on the game thread holds this clan name (ClanTable.getClanByName ignores case too) */
	private boolean inFlightName(String name)
	{
		for (Flight flight : _mgr._inFlight.values())
		{
			if (flight.founding() && flight.name().equalsIgnoreCase(name))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * @param clan a clan
	 * @return the members its main pledge takes, for bots and players alike: the server's cap at its level, and for a living clan no more
	 *         than its rolled size
	 */
	int memberCap(Clan clan)
	{
		final ClanRules.Entry entry = _mgr._book.get(clan.getId());
		return (entry == null) ? clan.getMaxNrOfMembers(0) : Math.min(entry.roll().size(), clan.getMaxNrOfMembers(0));
	}

	/** @return the names of the living clans that have room now, at most {@code max} of them */
	public List<String> openClans(int max)
	{
		final List<String> names = new ArrayList<>();
		for (ClanRules.Entry entry : _mgr._book.entries())
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			if ((clan != null) && (clan.getSubPledgeMembersCount(0) < memberCap(clan)) && (names.size() < max))
			{
				names.add(clan.getName() + " (level " + clan.getLevel() + ", " + clan.getSubPledgeMembersCount(0) + "/" + memberCap(clan) + ")");
			}
		}
		return names;
	}

	/**
	 * The living clans that would take this player now (a clan ask in shout, FPC-426): room, the server's rules ({@link ClanRules#playerRefusal}), no
	 * wait after a no, and nothing the clan holds against the player (a grudge or lies, Phase 6). The leader still decides by its roll when asked.
	 * @param player the player
	 * @return the clan ids
	 */
	public List<Integer> wouldTake(Player player)
	{
		final List<Integer> ids = new ArrayList<>();
		final long now = System.currentTimeMillis();
		final ClanGrudges.Settings grudgeRules = ClanGrudges.settings();
		for (ClanRules.Entry entry : _mgr._book.entries())
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			if ((clan == null) || (_mgr._book.refusedUntil(player.getObjectId(), clan.getId(), now) > 0L))
			{
				continue;
			}
			if (ClanRules.playerRefusal(player.getLevel(), player.getClanId(), player.getClanJoinExpiryTime(), clan.getSubPledgeMembersCount(0), memberCap(clan), clan.getCharPenaltyExpiryTime(), now, SETTINGS) != null)
			{
				continue;
			}
			final ClanGrudges.Temper temper = grudgeRules.temper(entry.roll().stance());
			if (ClanGrudges.refusesHurter(temper, _mgr._book.grudges().towardPlayer(clan.getId(), player.getObjectId(), temper, LivingClock.now()), grudgeRules.hurterRefuseAt(), player.getLevel() >= averageLevel(clan)) || (_mgr._book.grudges().lies(clan.getId(), player.getObjectId(), LivingClock.now(), (long) (grudgeRules.lieDays() * ClanGrudges.DAY_MS)) >= grudgeRules.liarAt()))
			{
				continue;
			}
			ids.add(clan.getId());
		}
		return ids;
	}

	/**
	 * A real player asks to join a living clan (Phase 2): {@code .clanjoin <clan>} or a whisper to one of its members. The leader, hot
	 * or cold, answers in a whisper after a moment: no when a rule stands in the way (a clan already, a join penalty, the clan full or
	 * under a penalty, too low a level), else yes by a chance that grows when the player fills a role the clan lacks and moves with the
	 * leader's sociability. A yes joins the player through the server's own join steps (RequestAnswerJoinPledge); a no by the roll makes
	 * the player wait before asking that clan again (saved in the book). A real player is never tithed (user decision, 2026-10-28).
	 * @param player the player
	 * @param clan a living clan
	 * @param leader its leader bot
	 */
	public void requestJoin(Player player, Clan clan, ColdBot leader)
	{
		final ClanRules.Settings settings = SETTINGS;
		final long now = System.currentTimeMillis();
		if (!_mgr._asking.add(player.getObjectId()))
		{
			return; // an answer is already on its way
		}
		final long waitUntil = _mgr._book.refusedUntil(player.getObjectId(), clan.getId(), now);
		// What the leader remembers of this player (FPC-414): a player it resents is turned down, trust adds to the yes.
		final Relationships.Memory memory = leader.getRelationships().memory(player.getObjectId(), now);
		final RelationRules.Settings relationRules = RelationRules.settings();
		String rule = (waitUntil > 0L) ? ("I already gave you my answer. Ask again in " + Math.max(1L, (waitUntil - now + 59_999L) / 60_000L) + " minute(s).") : ClanRules.playerRefusal(player.getLevel(), player.getClanId(), player.getClanJoinExpiryTime(), clan.getSubPledgeMembersCount(0), memberCap(clan), clan.getCharPenaltyExpiryTime(), now, settings);
		if ((rule == null) && RelationRules.refuses(memory, relationRules))
		{
			rule = RelationRules.clanRefusal(leader.getTraits(), _mgr._random);
		}
		if (rule == null)
		{
			// What the clan as a whole holds against the player (Phase 6): a player who hurt its members, or lied about it in shout, is turned down.
			final ClanGrudges.Settings grudgeRules = ClanGrudges.settings();
			final ClanGrudges.Temper temper = grudgeRules.temper(_mgr.stance(clan.getId()));
			final double grudge = _mgr._book.grudges().towardPlayer(clan.getId(), player.getObjectId(), temper, LivingClock.now()); // grudges are on the living clock, the rest of a real player's ask is real time
			if (ClanGrudges.refusesHurter(temper, grudge, grudgeRules.hurterRefuseAt(), player.getLevel() >= averageLevel(clan)))
			{
				rule = RelationRules.clanRefusal(leader.getTraits(), _mgr._random);
			}
			else if (_mgr._book.grudges().lies(clan.getId(), player.getObjectId(), LivingClock.now(), (long) (grudgeRules.lieDays() * ClanGrudges.DAY_MS)) >= grudgeRules.liarAt())
			{
				rule = "We don't take people who lie about us.";
			}
		}
		final String answer = rule;
		boolean yes = false;
		if (rule == null)
		{
			final List<ClanRules.ClanRole> roles = new ArrayList<>();
			for (ClanMember member : clan.getMembers())
			{
				roles.add(ClanRules.roleOf(member.getClassId()));
			}
			final boolean fills = ClanRules.roleNeed(ClanRules.roleOf(player.getPlayerClass().getId()), roles) >= 1.0;
			yes = _mgr._random.nextDouble() < RelationRules.withTrust(ClanRules.playerJoinChance(fills, leader.getTraits().sociability(), settings), memory, relationRules);
		}
		final boolean accepted = yes;
		ThreadPool.schedule(() ->
		{
			try
			{
				_mgr.answerPlayer(player, clan, leader, answer, accepted);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: the answer to " + player.getName() + " for clan " + clan.getName() + " failed: " + e.getMessage(), e);
			}
			finally
			{
				_mgr._asking.remove(player.getObjectId());
			}
		}, 2_000L + _mgr._random.nextInt(4_000));
	}

	/** @return the average level of the clan's members (0 for none) */
	private static int averageLevel(Clan clan)
	{
		int sum = 0;
		int count = 0;
		for (ClanMember member : clan.getMembers())
		{
			sum += member.getLevel();
			count++;
		}
		return (count == 0) ? 0 : sum / count;
	}

	/** Records a founded clan: the bot's clan, the book entry with its rolls and crest, and the decision. */
	private void recordFounding(ColdBot leader, Clan clan, String crest, long now)
	{
		leader.setClanId(clan.getId());
		leader.getClanLife().joined(LivingClock.now());
		_mgr._book.put(new ClanRules.Entry(clan.getId(), ClanRules.roll(_mgr._random, FeatureConfig.CLAN_LEVEL_6_REQUIREMENT, FeatureConfig.CLAN_LEVEL_7_REQUIREMENT, FeatureConfig.CLAN_LEVEL_8_REQUIREMENT), crest));
		_mgr.setCrest(clan, crest);
		leader.getDecisions().add(now, null, "Founded the clan " + clan.getName());
	}

	/** Adds the bot to the clan's main pledge ({@link #join(ColdBot, Clan, int, int, int)} with the bot's row). */
	public boolean join(ColdBot bot, Clan clan)
	{
		return join(bot, clan, ClanRules.MAIN, bot.getLevel(), ClassPath.tier(bot.getClassId()));
	}

	/**
	 * Adds the bot to a pledge of the clan as the server does for a joining character (RequestAnswerJoinPledge.java:84-98): the member list of
	 * the clan and the character row (its pledge type, power grade, and for the academy the level it joined at). The caps and the academy's rule are
	 * the server's (Clan.java:2274, 2283).
	 * @param bot the bot, cold or hot
	 * @param clan the clan
	 * @param pledgeType the pledge it joins ({@link ClanRules#MAIN}, the academy, a royal guard or an order of knights the clan has)
	 * @param level its level (a hot bot's live one)
	 * @param classTier its class changes made (a hot bot's live class)
	 * @return whether it joined
	 */
	boolean join(ColdBot bot, Clan clan, int pledgeType, int level, int classTier)
	{
		if (((pledgeType != ClanRules.MAIN) && (clan.getSubPledge(pledgeType) == null)) || ((pledgeType == ClanRules.ACADEMY) && !ClanRules.mayJoinAcademy(level, classTier)))
		{
			return false;
		}
		final int charId = characterOf(bot);
		final int[] look = (charId == 0) ? null : appearance(charId);
		if (look == null)
		{
			return false;
		}
		final boolean academy = pledgeType == ClanRules.ACADEMY;
		synchronized (clan) // the cap check and the roster add together, against a player's admission (answerPlayer) taking the last place
		{
			final int cap = (pledgeType == ClanRules.MAIN) ? memberCap(clan) : clan.getMaxNrOfMembers(pledgeType);
			final ClanRules.Entry entry = _mgr._book.get(clan.getId());
			if ((clan.getSubPledgeMembersCount(pledgeType) >= cap) || ((entry != null) && (clan.getMembersCount() >= entry.roll().size())) || !store(charId, clan.getId(), academy ? ClanRules.ACADEMY_GRADE : MEMBER_GRADE, pledgeType, academy ? level : 0))
			{
				return false;
			}
			final ClanMember member = new ClanMember(clan, bot.getName(), bot.getLevel(), bot.getClassId(), charId, look[0] != 0, look[1]); // the public way to put an offline member in the roster
			if (pledgeType != ClanRules.MAIN)
			{
				member.setPledgeType(pledgeType); // its roster entry (the row holds it already)
			}
			clan.addBotMember(member);
		}
		if (live(bot) == null)
		{
			// A bot out of the world joins with no live character, so the online members are told here, as the server tells them when a player
			// accepts an invite (RequestAnswerJoinPledge); a live bot's join tells them in joinHot. Without this the clan window kept the old list
			// until the player logged in again.
			final SystemMessage joined = new SystemMessage(SystemMessageId.S1_HAS_JOINED_THE_CLAN);
			joined.addString(bot.getName());
			clan.broadcastToOnlineMembers(joined);
			final ClanMember added = clan.getClanMember(bot.getName());
			if (added != null)
			{
				clan.broadcastToOnlineMembers(new PledgeShowMemberListAdd(added));
			}
			clan.broadcastToOnlineMembers(new PledgeShowInfoUpdate(clan));
		}
		bot.setClanId(clan.getId());
		bot.getClanLife().joined(LivingClock.now());
		bot.getDecisions().add(LivingClock.now(), null, "Joined the clan " + clan.getName() + (academy ? " as an academy member" : (pledgeType != ClanRules.MAIN) ? (" in its " + clan.getSubPledge(pledgeType).getName()) : ""));
		if (!bot.isHotLock())
		{
			_mgr._dao.update(bot);
		}
		return true;
	}

	/**
	 * A bot the director recruited. A cold one joins at once; a hot one joins on the game thread ({@link #joinHot}): as a cold one does, then its live
	 * character is linked to the clan and the clan's online members are told, as the server does when a player accepts an invite (RequestAnswerJoinPledge).
	 */
	boolean joinRecruited(ColdBot bot, Clan clan, int pledgeType)
	{
		final Player player = live(bot);
		if (player == null)
		{
			return join(bot, clan, pledgeType, bot.getLevel(), ClassPath.tier(bot.getClassId()));
		}
		if (_mgr._inFlight.putIfAbsent(bot.getId(), JOINING) != null)
		{
			return false;
		}
		ThreadPool.execute(() -> joinHot(bot, player, clan, pledgeType));
		return true; // counted against this pass's joins; the game thread may still skip it
	}

	/**
	 * The hot join on the game thread, only while the character is still the bot's live one and the clan still stands: its live character takes the
	 * pledge type, power grade and academy level as RequestAnswerJoinPledge sets them (lines 84-91), so the server's own graduation runs at its class change.
	 */
	void joinHot(ColdBot bot, Player player, Clan clan, int pledgeType)
	{
		try
		{
			synchronized (bot)
			{
				synchronized (_mgr) // against answerInvite joining it to another clan at the same moment
				{
					if (!stillLive(bot, player) || (bot.getClanId() != 0L) || (ClanTable.getInstance().getClan(clan.getId()) != clan) || !join(bot, clan, pledgeType, player.getLevel(), player.getPlayerClass().level()))
					{
						return; // cooled, already in a clan, the clan is gone, or no room: a later pass decides again
					}
					player.setPledgeType(pledgeType);
					if (pledgeType == ClanRules.ACADEMY)
					{
						player.setPowerGrade(ClanRules.ACADEMY_GRADE);
						player.setLvlJoinedAcademy(player.getLevel());
					}
					attach(player, clan);
					final SystemMessage joined = new SystemMessage(SystemMessageId.S1_HAS_JOINED_THE_CLAN);
					joined.addString(player.getName());
					clan.broadcastToOnlineMembers(joined);
					clan.broadcastToOtherOnlineMembers(new PledgeShowMemberListAdd(player), player);
					clan.broadcastToOnlineMembers(new PledgeShowInfoUpdate(clan));
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: the hot join of bot " + bot.getId() + " failed: " + e.getMessage(), e);
		}
		finally
		{
			_mgr._inFlight.remove(bot.getId());
		}
	}

	/**
	 * Links a hot character to its clan, as the server does when a character enters the world (Player.java:6981-7003, EnterWorld.java:738).
	 * Runs on the game thread.
	 */
	static void attach(Player player, Clan clan)
	{
		final ClanMember member = clan.getClanMember(player.getObjectId());
		if (member == null)
		{
			return;
		}
		member.setPlayer(player);
		player.setClan(clan);
		if (clan.getLeaderId() == player.getObjectId())
		{
			player.setPowerGrade(LEADER_GRADE);
			player.getClanPrivileges().enableAll();
		}
		else
		{
			if (player.getPowerGrade() == 0)
			{
				player.setPowerGrade(MEMBER_GRADE);
			}
			player.setClanPrivileges(clan.getRankPrivs(player.getPowerGrade()));
		}
		player.setPledgeClass(ClanMember.calculatePledgeClass(player));
		player.broadcastUserInfo();
	}

	/** @return the bot's character id, making the character (not spawned) when it has none yet; 0 when it cannot be made */
	private int characterOf(ColdBot bot)
	{
		if (bot.getCharId() > 0)
		{
			return (int) bot.getCharId();
		}
		final int charId = PhantomManager.getInstance().livingCharacterId(bot.getName(), bot.getMainClass());
		if (charId > 0)
		{
			bot.setCharId(charId);
			_mgr._dao.update(bot);
		}
		return charId;
	}
}
