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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.managers.FakePlayerChatManager;
import org.l2jmobius.gameserver.managers.FakePlayerChatParsing;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchRoom;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchRoomList;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchWaitingList;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.network.serverpackets.ExManagePartyRoomMember;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;

/**
 * Living bots answer real players who look for a group or for members, as players would (FPC-774 to 776):
 * <ul>
 * <li>A room a player keeps in the party matching window, or a player standing in its waiting list (FPC-774): every
 * {@link #PASS_MS} the pass looks at those players only, and now and then (a random wait, at most {@link #MAX_ANSWERS}
 * answers) a bot that fits answers. A free bot near the room's owner enters the room and says so in room chat; one
 * further away whispers to ask to join. A player in the waiting list gets a free seat from a party of bots, or a solo
 * bot that wants a group asks to duo.</li>
 * <li>A shout that looks for a party ("lfp", "lfg spellsinger 40", "looking for party"): up to {@link #SHOUT_MAX}
 * bots whisper, spaced out (FPC-775). A shout for members ("lfm healer 40") goes to living bots of that role when
 * FakePlayerShoutRecruit is off, and a level ask ("any lvl 40 for pt?") gets a couple of whispers on top of the shout
 * answer.</li>
 * <li>A whisper that asks a partied bot to group: when its party of bots has a seat free, it offers it (FPC-776).</li>
 * </ul>
 * What a yes does is in {@link LivingPopulationPlayerParties} (the offers wait there). Cost: the pass does nothing
 * when no real player keeps a room or stands in the waiting list, and one scan of the bots per answer when one is due;
 * the state is a few small maps keyed by player that empty as soon as the player leaves the window.
 */
final class PartySeekers
{
	private static final Logger LOGGER = Logger.getLogger(PartySeekers.class.getName());
	/** How often the window pass looks at the players' rooms and the waiting list. */
	static final long PASS_MS = 30_000L;
	/** The first answer to a new room or waiting list entry comes this long after it is seen, at random. */
	private static final long FIRST_MIN_MS = 20_000L;
	private static final long FIRST_MAX_MS = 180_000L;
	/** The wait between two answers to the same player. */
	private static final long NEXT_MIN_MS = 45_000L;
	private static final long NEXT_MAX_MS = 180_000L;
	/** The most bots that answer one room or waiting list entry (while the player keeps it unchanged). */
	static final int MAX_ANSWERS = 3;
	/** A free bot this close to the room's owner enters the room; one further away whispers. */
	private static final double ROOM_ENTER_RANGE = 2500.0;
	/** A bot that entered a room and was not invited leaves it after this long. */
	private static final long ROOM_STAY_MS = 4L * 60_000L;
	/** The most bots that whisper one shout. */
	static final int SHOUT_MAX = 3;
	/** The most bots that whisper on top of the shout answer to a level ask ("any lvl 40 for pt?"). */
	private static final int GROUP_ASK_EXTRA = 2;
	/** The most bots that answer one shout for members (with FakePlayerShoutRecruit off). */
	private static final int RECRUIT_MAX = 5;

	/** module.ini PlayerRoomAnswers: bots answer players' rooms and the waiting list. */
	private static volatile boolean _rooms = true;
	/** module.ini ShoutPartySeekAnswers: bots answer a shout that looks for a party. */
	private static volatile boolean _shouts = true;
	/** module.ini PartySeatOffers: a partied bot offers a free seat to a player who asks it to group. */
	private static volatile boolean _seats = true;

	private final LivingPopulationPlayerParties _parties;
	/** Player object id to the state of its room or waiting list entry. */
	private final Map<Integer, Seen> _seen = new ConcurrentHashMap<>();
	private volatile long _nextPass;

	PartySeekers(LivingPopulationPlayerParties parties)
	{
		_parties = parties;
	}

	/**
	 * @param rooms module.ini PlayerRoomAnswers
	 * @param shouts module.ini ShoutPartySeekAnswers
	 * @param seats module.ini PartySeatOffers
	 */
	static void configure(boolean rooms, boolean shouts, boolean seats)
	{
		_rooms = rooms;
		_shouts = shouts;
		_seats = seats;
	}

	private LivingPopulationPlayerParties.Host host()
	{
		return _parties.host();
	}

	// ===== The party matching window (FPC-774) =====

	/** Answers the real players' rooms and waiting list entries that are due. Called from the cold resolver pass. */
	void pass()
	{
		if (!_rooms || host().closing() || (LivingClock.speed() > 1))
		{
			_seen.clear();
			return;
		}
		final long now = System.currentTimeMillis();
		if (now < _nextPass)
		{
			return;
		}
		_nextPass = now + PASS_MS;
		_parties.pruneSeekOffers();
		final Map<Integer, Seeker> seekers = new HashMap<>();
		for (PartyMatchRoom room : PartyMatchRoomList.getInstance().getRooms())
		{
			final Player owner = room.getOwner();
			if (isReal(owner) && (room.getMembers() < room.getMaxMembers()) && leadsWithSeats(owner))
			{
				seekers.put(owner.getObjectId(), new Seeker(owner, room));
			}
		}
		for (Player player : PartyMatchWaitingList.getInstance().getPlayers())
		{
			if (isReal(player) && !player.isInParty() && !player.isInPartyMatchRoom())
			{
				seekers.putIfAbsent(player.getObjectId(), new Seeker(player, null));
			}
		}
		_seen.keySet().retainAll(seekers.keySet());
		for (Seeker seeker : seekers.values())
		{
			final int roomId = (seeker.room() == null) ? 0 : seeker.room().getId();
			Seen seen = _seen.get(seeker.player().getObjectId());
			if ((seen == null) || (seen.roomId != roomId))
			{
				seen = new Seen(roomId, now + Rnd.get(FIRST_MIN_MS, FIRST_MAX_MS));
				_seen.put(seeker.player().getObjectId(), seen);
				continue;
			}
			if ((now < seen.nextAt) || (seen.answers >= MAX_ANSWERS))
			{
				continue;
			}
			seen.nextAt = now + Rnd.get(NEXT_MIN_MS, NEXT_MAX_MS);
			try
			{
				if ((seeker.room() != null) ? answerRoom(seeker.player(), seeker.room()) : answerWaiting(seeker.player()))
				{
					seen.answers++;
				}
			}
			catch (Exception e)
			{
				LOGGER.warning("PartySeekers: could not answer " + seeker.player().getName() + ": " + e.getMessage());
			}
		}
	}

	/** A free bot in the room's level range answers: near the owner it enters the room, further away it whispers. */
	private boolean answerRoom(Player owner, PartyMatchRoom room)
	{
		final List<Candidate> candidates = new ArrayList<>();
		for (ColdBot bot : host().bots())
		{
			final Player live = live(bot);
			final int level = level(bot, live);
			if ((level >= room.getMinLevel()) && (level <= room.getMaxLevel()) && free(bot, live, owner))
			{
				candidates.add(new Candidate(bot, live, LivingPopulationPlayerParties.OfferKind.JOIN, joinWeight(bot)));
			}
		}
		final Candidate chosen = pick(candidates);
		if (chosen == null)
		{
			return false;
		}
		if ((chosen.live() != null) && (chosen.live().getInstanceId() == owner.getInstanceId()) && (chosen.live().calculateDistance2D(owner) <= ROOM_ENTER_RANGE) && enterRoom(chosen.bot(), chosen.live(), owner, room))
		{
			return true;
		}
		_parties.offerSeek(owner, chosen.bot(), LivingPopulationPlayerParties.OfferKind.JOIN, roomJoinLine(chosen.bot(), chosen.live()));
		return true;
	}

	/** A party of bots with a seat free offers it; else a solo bot that wants a group asks to duo. */
	private boolean answerWaiting(Player player)
	{
		final List<Candidate> candidates = new ArrayList<>();
		addSeats(candidates, player, LivingPopulationManager.PARTY_LEVEL_GAP, 2.0);
		addSolos(candidates, player, player.getLevel(), PartySeekRules.SEEK_LEVEL_FIT, true);
		final Candidate chosen = pick(candidates);
		if (chosen == null)
		{
			return false;
		}
		offer(player, chosen);
		return true;
	}

	/** The bot enters the player's room as the window does, says hi in room chat, and leaves after a while if not invited. */
	private boolean enterRoom(ColdBot bot, Player live, Player owner, PartyMatchRoom room)
	{
		synchronized (room) // the stock packets change the member list too
		{
			if ((PartyMatchRoomList.getInstance().getRoom(room.getId()) != room) || (room.getMembers() >= room.getMaxMembers()) || live.isInPartyMatchRoom())
			{
				return false;
			}
			PartyMatchWaitingList.getInstance().removePlayer(live);
			live.setPartyRoom(room.getId());
			for (Player member : new ArrayList<>(room.getPartyMembers()))
			{
				if (member != null)
				{
					member.sendPacket(new ExManagePartyRoomMember(live, room, 0));
					final SystemMessage entered = new SystemMessage(SystemMessageId.S1_HAS_ENTERED_THE_PARTY_ROOM);
					entered.addString(live.getName());
					member.sendPacket(entered);
				}
			}
			room.addMember(live);
		}
		FakePlayerChatManager.openLivingPartyFor(owner, bot.getName()); // it came to group: the owner's invite is taken
		bot.getDecisions().add(LivingClock.now(), null, "Entered " + owner.getName() + "'s party room \"" + room.getTitle() + "\" to ask for an invite");
		final String line = PartySeekRules.roomChatLine(level(bot, live), className(bot, live), ThreadLocalRandom.current());
		ThreadPool.schedule(() -> roomChat(live, room, line), Rnd.get(3000, 8000));
		ThreadPool.schedule(() -> leaveRoomIfIdle(bot, live, owner, room), ROOM_STAY_MS);
		return true;
	}

	private static void roomChat(Player live, PartyMatchRoom room, String line)
	{
		if ((live.getPartyRoom() != room.getId()) || (PartyMatchRoomList.getInstance().getRoom(room.getId()) != room))
		{
			return;
		}
		final List<Player> members;
		synchronized (room)
		{
			members = new ArrayList<>(room.getPartyMembers());
		}
		for (Player member : members)
		{
			if ((member != null) && (member != live))
			{
				member.sendPacket(new CreatureSay(live, ChatType.PARTYMATCH_ROOM, live.getName(), line));
			}
		}
	}

	/** A bot nobody invited goes back to what it did; one in the owner's party stays (party members keep their room seat). */
	private static void leaveRoomIfIdle(ColdBot bot, Player live, Player owner, PartyMatchRoom room)
	{
		if ((live.getPartyRoom() != room.getId()) || (live.isInParty() && (live.getParty() == owner.getParty())))
		{
			return;
		}
		synchronized (room)
		{
			if ((PartyMatchRoomList.getInstance().getRoom(room.getId()) == room) && room.getPartyMembers().contains(live) && (room.getOwner() != live))
			{
				room.deleteMember(live);
			}
		}
		live.setPartyRoom(0);
		bot.getDecisions().add(LivingClock.now(), null, "Left " + owner.getName() + "'s party room: no invite came");
	}

	// ===== Shouts (FPC-775) =====

	/**
	 * A real player shouted that they look for a party: bots with a free seat and solo bots near their level whisper.
	 * @param speaker who shouted
	 * @param text what they shouted
	 * @return whether any bot will answer
	 */
	boolean seekFromShout(Player speaker, String text)
	{
		if (!_shouts || !isReal(speaker) || speaker.isInParty() || (LivingClock.speed() > 1))
		{
			return false;
		}
		final int asked = FakePlayerChatParsing.parseLfpLevel(text);
		final int level = (asked > 0) ? asked : speaker.getLevel();
		final List<Candidate> candidates = new ArrayList<>();
		addSeats(candidates, speaker, PartySeekRules.SEEK_LEVEL_FIT, 2.0);
		addSolos(candidates, speaker, level, PartySeekRules.SEEK_LEVEL_FIT, true);
		return whisperSome(speaker, candidates, SHOUT_MAX, 4000, 12000);
	}

	/**
	 * A level ask in shout ("any lvl 40 for pt?") got its shout answer: a couple more bots near that level whisper to
	 * join the player, as players would ("hey can i join, im lvl 41").
	 * @param speaker who shouted
	 * @param wanted the level asked, 0 for the speaker's own
	 */
	void groupAskWhispers(Player speaker, int wanted)
	{
		if (!_shouts || !isReal(speaker) || !leadsWithSeats(speaker) || (LivingClock.speed() > 1))
		{
			return;
		}
		final int level = (wanted > 0) ? wanted : speaker.getLevel();
		final List<Candidate> candidates = new ArrayList<>();
		addSolos(candidates, speaker, level, PartySeekRules.SEEK_LEVEL_FIT, false);
		whisperSome(speaker, candidates, GROUP_ASK_EXTRA, 10000, 20000); // after the shout answer, which goes first
	}

	/**
	 * A shout for members while phantoms are not hired from shout (FakePlayerShoutRecruit off): living bots of the
	 * wanted classes or roles near the level ask to join.
	 * @param speaker who shouted
	 * @param recruits what was asked for
	 * @param wanted the level asked, 0 for the speaker's own
	 * @return whether any bot will answer
	 */
	boolean recruitFromShout(Player speaker, List<PhantomManager.Recruit> recruits, int wanted)
	{
		if (!isReal(speaker) || !leadsWithSeats(speaker) || (LivingClock.speed() > 1) || (recruits == null) || recruits.isEmpty())
		{
			return false;
		}
		final int level = (wanted > 0) ? wanted : speaker.getLevel();
		final int seats = PartyRoomRules.MAX_MEMBERS - (speaker.isInParty() ? speaker.getParty().getMemberCount() : 1);
		final Set<Long> taken = new HashSet<>();
		int answered = 0;
		for (PhantomManager.Recruit recruit : recruits)
		{
			if ((answered >= Math.min(RECRUIT_MAX, seats)))
			{
				break;
			}
			final List<Candidate> candidates = new ArrayList<>();
			for (ColdBot bot : host().bots())
			{
				final Player live = live(bot);
				final PlayerClass playerClass = PlayerClass.getPlayerClass((live != null) ? live.getPlayerClass().getId() : bot.getClassId());
				if (!taken.contains(bot.getId()) && (playerClass != null) && PartySeekRules.fitsRecruit(recruit.role, recruit.classId, recruit.race, PhantomManager.roleForClass(playerClass), playerClass.getId(), playerClass.getRace()) && (Math.abs(level(bot, live) - level) <= PartySeekRules.SEEK_LEVEL_FIT) && free(bot, live, speaker))
				{
					candidates.add(new Candidate(bot, live, LivingPopulationPlayerParties.OfferKind.JOIN, joinWeight(bot)));
				}
			}
			final Candidate chosen = pick(candidates);
			if (chosen == null)
			{
				continue;
			}
			taken.add(chosen.bot().getId());
			final String wantedWord = (recruit.classId > 0) ? host().displayName(PlayerClass.getPlayerClass(recruit.classId)) : PartySeekRules.roleWord(recruit.role.name());
			final String line = PartySeekRules.recruitLine(wantedWord, level(chosen.bot(), chosen.live()), className(chosen.bot(), chosen.live()), ThreadLocalRandom.current());
			final Candidate answer = chosen;
			ThreadPool.schedule(() ->
			{
				if (speaker.isOnline() && free(answer.bot(), live(answer.bot()), speaker) && leadsWithSeats(speaker))
				{
					_parties.offerSeek(speaker, answer.bot(), LivingPopulationPlayerParties.OfferKind.JOIN, line);
				}
			}, (answered * Rnd.get(4000, 12000)) + Rnd.get(3000, 9000));
			answered++;
		}
		return answered > 0;
	}

	// ===== Whispers (FPC-776) =====

	/**
	 * A real player whispered a party ask to a bot whose party of bots has a free seat: it offers the seat, and on a yes
	 * its leader invites them.
	 * @param sender the real player
	 * @param bot the bot
	 * @param text what they whispered
	 * @return whether the bot offered a seat (nothing else answers the line)
	 */
	boolean seatOnWhisper(Player sender, ColdBot bot, String text)
	{
		if (!_seats || !isReal(sender) || sender.isInParty() || !FakePlayerChatParsing.isPartyAsk(text) || _parties.hasOffered(sender, bot))
		{
			return false;
		}
		final Player live = live(bot);
		final Party party = _parties.openBotParty(live);
		if ((party == null) || (Math.abs(party.getLeader().getLevel() - sender.getLevel()) > LivingPopulationManager.PARTY_LEVEL_GAP) || host().resents(bot, sender))
		{
			return false; // the usual answer: "already in a pt", a level gap, or what it holds against them
		}
		final String line = seatLine(bot, live, party, false);
		ThreadPool.schedule(() -> _parties.offerSeek(sender, bot, LivingPopulationPlayerParties.OfferKind.SEAT, line), Rnd.get(1500, 3500));
		return true;
	}

	// ===== Shared =====

	private void addSeats(List<Candidate> candidates, Player player, int levelGap, double weight)
	{
		if (!_seats)
		{
			return;
		}
		for (Player live : PhantomManager.getInstance().livingPopulationPhantoms().values())
		{
			final Party party = _parties.openBotParty(live);
			if ((party == null) || !party.isLeader(live) || party.getMembers().contains(player) || (Math.abs(live.getLevel() - player.getLevel()) > levelGap))
			{
				continue;
			}
			final ColdBot bot = _parties.botByLive(live);
			if ((bot != null) && !_parties.hasOffered(player, bot) && !host().resents(bot, player) && !RelationRules.avoids(bot.getRelationships().memory(player.getObjectId(), System.currentTimeMillis()), RelationRules.settings()))
			{
				candidates.add(new Candidate(bot, live, LivingPopulationPlayerParties.OfferKind.SEAT, weight));
			}
		}
	}

	private void addSolos(List<Candidate> candidates, Player player, int level, int levelGap, boolean invites)
	{
		for (ColdBot bot : host().bots())
		{
			final Player live = live(bot);
			if ((Math.abs(level(bot, live) - level) <= levelGap) && (!invites || bot.wantsParty()) && free(bot, live, player))
			{
				candidates.add(new Candidate(bot, live, invites ? LivingPopulationPlayerParties.OfferKind.INVITE : LivingPopulationPlayerParties.OfferKind.JOIN, joinWeight(bot)));
			}
		}
	}

	/** Up to {@code max} of the candidates whisper, the first after {@code firstMs} at most, the others spaced out. */
	private boolean whisperSome(Player player, List<Candidate> candidates, int max, int firstMs, int gapMs)
	{
		final List<Candidate> pool = new ArrayList<>(candidates);
		int sent = 0;
		while ((sent < max) && !pool.isEmpty())
		{
			final Candidate chosen = pick(pool);
			if (chosen == null)
			{
				break;
			}
			pool.removeIf(candidate -> candidate.bot().getId() == chosen.bot().getId());
			final long delay = Rnd.get(firstMs / 2, firstMs) + ((long) sent * Rnd.get(gapMs / 2, gapMs));
			ThreadPool.schedule(() ->
			{
				if (!player.isOnline() || _parties.hasOffered(player, chosen.bot()))
				{
					return;
				}
				final boolean seat = chosen.kind() == LivingPopulationPlayerParties.OfferKind.SEAT;
				if (seat ? (_parties.openBotParty(live(chosen.bot())) == null) || player.isInParty() : !free(chosen.bot(), live(chosen.bot()), player))
				{
					return; // things changed while it waited: its party filled, or it got busy
				}
				offer(player, chosen);
			}, delay);
			sent++;
		}
		return sent > 0;
	}

	private void offer(Player player, Candidate chosen)
	{
		final String line;
		switch (chosen.kind())
		{
			case SEAT:
			{
				final Player live = live(chosen.bot());
				final Party party = _parties.openBotParty(live);
				if (party == null)
				{
					return;
				}
				line = seatLine(chosen.bot(), live, party, true);
				break;
			}
			case JOIN:
			{
				line = PartySeekRules.joinLine(level(chosen.bot(), chosen.live()), className(chosen.bot(), chosen.live()), ThreadLocalRandom.current());
				break;
			}
			default:
			{
				line = null; // the bot's own voice
				break;
			}
		}
		_parties.offerSeek(player, chosen.bot(), chosen.kind(), line);
	}

	private String seatLine(ColdBot bot, Player live, Party party, boolean unasked)
	{
		final Player leader = party.getLeader();
		final ColdBot leaderBot = _parties.botByLive(leader);
		final String zone = (leaderBot != null) ? leaderBot.getZone() : bot.getZone();
		final String where = ((zone != null) && !zone.isBlank()) ? host().ground(zone) : FakePlayerChatManager.nearestLocation(live);
		return PartySeekRules.seatLine(PartyRoomRules.MAX_MEMBERS - party.getMemberCount(), where, PartyRoomRules.minLevel(leader.getLevel(), LivingPopulationManager.PARTY_LEVEL_GAP), Math.min(80, leader.getLevel() + LivingPopulationManager.PARTY_LEVEL_GAP), party.isLeader(live), unasked, ThreadLocalRandom.current());
	}

	private String roomJoinLine(ColdBot bot, Player live)
	{
		return PartySeekRules.roomWhisperLine(level(bot, live), className(bot, live), ThreadLocalRandom.current());
	}

	/** @return whether the bot is free to group with this player now (no party, not busy, nothing against them) */
	private boolean free(ColdBot bot, Player live, Player player)
	{
		final long sim = LivingClock.now();
		if (!LivingPopulationSocial.canSpeak(bot, live, sim) || !freeActivity(bot.getActivity()) || (bot.getParty() != 0L))
		{
			return false;
		}
		if ((live != null) && (live.isInParty() || live.isInOlympiadMode() || live.isProcessingRequest() || live.isInPartyMatchRoom()))
		{
			return false;
		}
		final HotColdHandoff handoff = host().handoff();
		if (handoff.isPartied(bot.getId()) || handoff.isDrafted(bot.getId()) || host().holdsCursed(bot) || host().isOlympiadHeld(bot.getId()) || _parties.isJoining(bot))
		{
			return false;
		}
		return (player == null) || (!_parties.hasOffered(player, bot) && !host().resents(bot, player) && !RelationRules.avoids(bot.getRelationships().memory(player.getObjectId(), System.currentTimeMillis()), RelationRules.settings()));
	}

	/**
	 * @param activity the bot's life step
	 * @return whether a bot doing this may stop to group: not while it changes class, raids, sieges, runs a clan quest,
	 *         sits in a festival or is away from the keyboard
	 */
	private static boolean freeActivity(String activity)
	{
		return !ColdLife.CLASS_MASTER.equals(activity) && !ColdLife.VILLAGE_MASTER.equals(activity) && !ColdLife.AFK.equals(activity) && !ColdLife.RAIDING.equals(activity) && !ColdLife.SIEGING.equals(activity) && !ColdLife.FESTIVAL.equals(activity) && !ColdLife.CLAN_QUEST.equals(activity) && !ColdLife.DEAD.equals(activity);
	}

	private static double joinWeight(ColdBot bot)
	{
		return PartySeekRules.weight(bot.wantsParty(), ColdLife.isHunting(bot.getActivity()));
	}

	private static Candidate pick(List<Candidate> candidates)
	{
		if (candidates.isEmpty())
		{
			return null;
		}
		final double[] weights = new double[candidates.size()];
		for (int i = 0; i < weights.length; i++)
		{
			weights[i] = candidates.get(i).weight();
		}
		final int chosen = RelationRules.pick(weights, ThreadLocalRandom.current());
		return (chosen < 0) ? null : candidates.get(chosen);
	}

	private static boolean isReal(Player player)
	{
		return (player != null) && player.isOnline() && (player.getClient() != null) && !player.getClient().isDetached() && !PhantomManager.getInstance().isPhantom(player);
	}

	/** @return whether the player has no party, or leads one with a seat free */
	private static boolean leadsWithSeats(Player player)
	{
		final Party party = player.getParty();
		return (party == null) || (party.isLeader(player) && (party.getMemberCount() < PartyRoomRules.MAX_MEMBERS));
	}

	private static Player live(ColdBot bot)
	{
		return PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
	}

	private static int level(ColdBot bot, Player live)
	{
		return (live != null) ? live.getLevel() : bot.getLevel();
	}

	private String className(ColdBot bot, Player live)
	{
		return host().displayName(PlayerClass.getPlayerClass((live != null) ? live.getPlayerClass().getId() : bot.getClassId()));
	}

	private record Seeker(Player player, PartyMatchRoom room)
	{
	}

	private record Candidate(ColdBot bot, Player live, LivingPopulationPlayerParties.OfferKind kind, double weight)
	{
	}

	/** One room or waiting list entry: when the next answer is due and how many came. */
	private static final class Seen
	{
		final int roomId;
		long nextAt;
		int answers;

		Seen(int roomId, long nextAt)
		{
			this.roomId = roomId;
			this.nextAt = nextAt;
		}
	}
}
