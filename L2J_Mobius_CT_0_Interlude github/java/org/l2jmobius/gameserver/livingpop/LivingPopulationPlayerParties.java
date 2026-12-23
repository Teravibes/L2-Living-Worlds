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
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.managers.PhantomPartyManager;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2jmobius.gameserver.managers.FakePlayerChatManager;
import org.l2jmobius.gameserver.managers.FakePlayerChatParsing;
import org.l2jmobius.gameserver.managers.CursedWeaponsManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.groups.PartyDistributionType;
import org.l2jmobius.gameserver.network.serverpackets.AskJoinParty;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;

/** Human party invitations, activation waits and allied-party recruitment on existing dispatch paths. */
final class LivingPopulationPlayerParties
{
	interface Host
	{
		List<ColdBot> bots();
		boolean closing();
		ScheduledExecutorService executor();
		HotColdHandoff handoff();
		long worldLfpAt();
		long worldLfpBot();
		void worldLfpBot(long value);
		ColdBot botById(long id);
		ColdBot botNamed(String name);
		String displayName(Object value);
		String ground(String zone);
		void handleWhisperQuietly(Player player, ColdBot bot, String text);
		boolean holdsCursed(ColdBot bot);
		boolean isOlympiadHeld(long id);
		boolean resents(ColdBot bot, Player player);
		void whisper(Player player, String name, String text);
		String partyRefusal(ColdBot bot, Player player);
		boolean onPartyInvite(Player player, String name);
	}
	private final Host _host;
	private static final int PARTY_LEVEL_GAP = LivingPopulationManager.PARTY_LEVEL_GAP;
	private final Map<Long, Integer> _comesToBot = new ConcurrentHashMap<>();
	private final Set<Long> _joining = ConcurrentHashMap.newKeySet();
	private final Map<Integer, Long> _botInvites = new ConcurrentHashMap<>(); // player object id to the bot that last asked it to group (the invite waits for the player's answer)
	private final Map<Integer, PartyOfferWait> _partyOffers = new ConcurrentHashMap<>(); // player object id to the bot that whispered it a party offer
	private final Map<Integer, Long> _partyOfferedAt = new ConcurrentHashMap<>(); // player object id to when a bot last whispered it a party offer (real time)
	private static final int PARTY_MAX_MEMBERS = 9;
	private static final int LFP_YES_MAX_WORDS = 6;
	private static final java.util.regex.Pattern LFP_YES_WORD = java.util.regex.Pattern.compile("\\b(?:me|inv|invite|pt|party|join|grp|group)\\b", java.util.regex.Pattern.CASE_INSENSITIVE);
	private static final int PARTY_ANSWER_MIN_MS = 1000;
	private static final int PARTY_ANSWER_MAX_MS = 2500;
	private static final long PARTY_GO_LIVE_TIMEOUT_MS = 20_000L;
	private static final long PARTY_OFFER_ANSWER_MS = 3L * 60_000L;
	private static final long PARTY_OFFER_PLAYER_GAP_MS = 10L * 60_000L;
	/** Player object id to the bots that offered it a group because it looks for one or for members (FPC-774 to 776), each with its kind and time. */
	private final Map<Integer, Map<Long, SeekOffer>> _seekOffers = new ConcurrentHashMap<>();
	LivingPopulationPlayerParties(Host host) { _host = host; }

	/** @return what this class runs on, for the seekers that share its offers (FPC-774 to 776) */
	Host host()
	{
		return _host;
	}
	void onPartyAgreed(Player player, String botName, boolean comeToBot)
	{
		if ((player == null) || !player.isOnline() || _host.closing())
		{
			return;
		}
		final ColdBot bot = _host.botNamed(botName);
		if (bot != null)
		{
			formParty(bot, player, comeToBot);
		}
	}

	String partyRefusal(ColdBot bot, Player player)
	{
		if ((player == null) || !player.isOnline())
		{
			return "";
		}
		final SeekOffer seat = seekOffer(player, bot);
		if ((seat != null) && (seat.kind() == OfferKind.SEAT))
		{
			return seatRefusal(bot, player); // it offered a seat in its own party: being in that party is the point
		}
		if (_joining.contains(bot.getId()))
		{
			return ""; // already answering an invite
		}
		if (_host.handoff().isDrafted(bot.getId()))
		{
			return "in an event rn, ask me after"; // drafted into a PvP event: only the event drives it
		}
		if (_host.resents(bot, player))
		{
			return RelationRules.partyRefusal(bot.getTraits(), java.util.concurrent.ThreadLocalRandom.current());
		}
		if (LivingClock.speed() > 1)
		{
			return "cant join pts rn, the world runs at " + LivingClock.speed() + "x"; // above speed 1 no bot goes hot
		}
		if ((CursedWeaponsManager.getInstance().checkOwnsWeaponId(player.getObjectId()) >= 0) || _host.holdsCursed(bot))
		{
			return "no pt with a cursed sword around, sry";
		}
		if (ColdLife.DEAD.equals(bot.getActivity()))
		{
			return "im dead rn, ask me later";
		}
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		if ((live != null) && live.isInParty())
		{
			return (live.getParty() == player.getParty()) ? "" : "already in a pt, sry";
		}
		if (ColdLife.CLASS_MASTER.equals(bot.getActivity()) || ColdLife.VILLAGE_MASTER.equals(bot.getActivity()))
		{
			return "doing my class change rn, ask me after";
		}
		final org.l2jmobius.gameserver.model.groups.Party party = player.getParty();
		if ((party != null) && !party.isLeader(player))
		{
			return "ur in a pt already, ask ur leader to inv me";
		}
		if ((party != null) && (party.getMemberCount() >= PARTY_MAX_MEMBERS))
		{
			return "ur pt is full";
		}
		final PlayerClass playerClass = PlayerClass.getPlayerClass((live != null) ? live.getPlayerClass().getId() : bot.getClassId());
		final boolean support = (playerClass != null) && PhantomManager.roleForClass(playerClass).isSupport();
		return levelGapRefusal((live != null) ? live.getLevel() : bot.getLevel(), player.getLevel(), support);
	}

	void formParty(ColdBot bot, Player player, boolean comeToBot)
	{
		final String refusal = _host.partyRefusal(bot, player);
		if (refusal != null)
		{
			if (!refusal.isEmpty())
			{
				_host.whisper(player, bot.getName(), refusal);
			}
			return;
		}
		if (comeToBot)
		{
			_comesToBot.put(bot.getId(), player.getObjectId());
		}
		else
		{
			_comesToBot.remove(bot.getId());
		}
		if (player.getParty() != null)
		{
			// It leads a party: the bot cannot invite it, so it joins as if the player had invited it.
			FakePlayerChatManager.openLivingPartyFor(player, bot.getName());
			_host.onPartyInvite(player, bot.getName());
			return;
		}
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		if (live != null)
		{
			invitePlayer(bot, player);
			return;
		}
		// A row only: it becomes a live character where it is, then sends the invite.
		final ScheduledExecutorService executor = _host.executor();
		if (executor == null)
		{
			return;
		}
		bot.getDecisions().add(LivingClock.now(), null, "Agreed to group with " + player.getName() + ": going live to send the invite");
		executor.execute(() -> _host.handoff().activateForParty(bot, LivingClock.now()));
		waitLiveThenInvite(player, bot, LivingClock.now() + PARTY_GO_LIVE_TIMEOUT_MS);
	}

	void waitLiveThenInvite(Player player, ColdBot bot, long giveUpAt)
	{
		ThreadPool.schedule(() ->
		{
			final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
			if ((live == null) || !_host.handoff().isHot(bot.getId()) || (World.getInstance().findObject(live.getObjectId()) == null))
			{
				if (LivingClock.now() < giveUpAt)
				{
					waitLiveThenInvite(player, bot, giveUpAt);
					return;
				}
				_host.whisper(player, bot.getName(), "sry cant rn");
				return;
			}
			invitePlayer(bot, player);
		}, 1000);
	}

	void offeredInShout(ColdBot bot, String speakerName, boolean human)
	{
		final Player player = human ? World.getInstance().getPlayer(speakerName) : null;
		if ((player == null) || PhantomManager.getInstance().isPhantom(player))
		{
			return;
		}
		final long now = System.currentTimeMillis();
		_partyOffers.put(player.getObjectId(), new PartyOfferWait(bot.getId(), now));
		_partyOfferedAt.put(player.getObjectId(), now);
	}

	boolean takeShoutYes(String speakerName, String text)
	{
		final Player player = World.getInstance().getPlayer(speakerName);
		if ((player == null) || PhantomManager.getInstance().isPhantom(player))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		final PartyOfferWait wait = _partyOffers.get(player.getObjectId());
		ColdBot bot = null;
		if ((wait != null) && ((now - wait.at()) <= PARTY_OFFER_ANSWER_MS))
		{
			bot = _host.botById(wait.botId());
		}
		else if ((_host.worldLfpBot() != 0L) && ((now - _host.worldLfpAt()) <= PARTY_OFFER_ANSWER_MS))
		{
			final ColdBot shouter = _host.botById(_host.worldLfpBot());
			// Anyone may answer it, so a stray "ok" is not enough: the line names the bot, or is short and offers the speaker ("me", "inv me").
			if ((shouter != null) && (namesBot(text, shouter.getName()) || ((text.trim().split("\\s+").length <= LFP_YES_MAX_WORDS) && LFP_YES_WORD.matcher(text).find())))
			{
				bot = shouter;
			}
		}
		if (bot == null)
		{
			return false;
		}
		final int answer = FakePlayerChatParsing.livingOfferAnswer(text);
		if (answer < 0)
		{
			if (wait != null)
			{
				_partyOffers.remove(player.getObjectId(), wait);
			}
			return false; // a no: the brain may still answer it in shout
		}
		if ((answer == 0) && !(namesBot(text, bot.getName()) && FakePlayerChatParsing.isPartyAsk(text)))
		{
			return false; // not an answer to the offer
		}
		if (wait != null)
		{
			_partyOffers.remove(player.getObjectId(), wait);
		}
		if (bot.getId() == _host.worldLfpBot())
		{
			_host.worldLfpBot(0L); // its group is taken
		}
		final boolean comeToBot = FakePlayerChatParsing.comesToBot(text);
		bot.getDecisions().add(LivingClock.now(), null, "Heard " + player.getName() + " say yes in shout to its group offer");
		final ColdBot answering = bot;
		ThreadPool.schedule(() ->
		{
			if (_host.partyRefusal(answering, player) == null)
			{
				final boolean invites = player.getParty() == null; // a party leader is joined, not invited
				_host.whisper(player, answering.getName(), invites ? (comeToBot ? "k, sending pt inv, ill wait for u" : "k, sending pt inv") : (comeToBot ? "k, joining, ill wait for u" : "k, joining"));
			}
			formParty(answering, player, comeToBot);
		}, Rnd.get(PARTY_ANSWER_MIN_MS, PARTY_ANSWER_MAX_MS) + 1500);
		return true;
	}

	static boolean namesBot(String text, String botName)
	{
		return (text != null) && (botName != null) && java.util.regex.Pattern.compile("(?<![\\p{L}\\p{N}])" + java.util.regex.Pattern.quote(botName) + "(?![\\p{L}\\p{N}])", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text).find();
	}

	boolean onBotInviteAccepted(Player botCharacter, Player answerer)
	{
		final Long id = _botInvites.remove(answerer.getObjectId());
		final ColdBot bot = (id == null) ? null : _host.botNamed(botCharacter.getName());
		if ((bot == null) || (bot.getId() != id))
		{
			return false;
		}
		if (_joining.add(bot.getId()))
		{
			ThreadPool.execute(() ->
			{
				try
				{
					joinParty(answerer, bot, botCharacter);
				}
				finally
				{
					_joining.remove(bot.getId());
				}
			});
		}
		return true;
	}

	void offerPartyToNearbyPlayer(ColdBot bot)
	{
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		if ((live == null) || live.isInParty() || live.isProcessingRequest() || _host.holdsCursed(bot) || _joining.contains(bot.getId()))
		{
			return; // a cursed weapon's bearer cannot be in a party (stock rule)
		}
		final long now = System.currentTimeMillis();
		_partyOffers.values().removeIf(wait -> (now - wait.at()) > PARTY_OFFER_ANSWER_MS);
		_partyOfferedAt.values().removeIf(at -> (now - at) > PARTY_OFFER_PLAYER_GAP_MS);
		// Whom to ask (FPC-414): never a player it resents; a player it trusts is likelier to be asked first.
		final RelationRules.Settings rules = RelationRules.settings();
		final List<Player> candidates = new ArrayList<>();
		final List<Double> weights = new ArrayList<>();
		for (Player other : World.getInstance().getVisibleObjects(live, Player.class))
		{
			if (!mayAskToGroup(live, other) || _partyOffers.containsKey(other.getObjectId()) || _partyOfferedAt.containsKey(other.getObjectId()))
			{
				continue;
			}
			final Relationships.Memory memory = bot.getRelationships().memory(other.getObjectId(), now);
			if (RelationRules.avoids(memory, rules))
			{
				continue;
			}
			candidates.add(other);
			weights.add(RelationRules.offerWeight(memory, rules));
		}
		final int chosen = RelationRules.pick(weights.stream().mapToDouble(Double::doubleValue).toArray(), java.util.concurrent.ThreadLocalRandom.current());
		if (chosen >= 0)
		{
			final Player other = candidates.get(chosen);
			_partyOffers.put(other.getObjectId(), new PartyOfferWait(bot.getId(), now));
			_partyOfferedAt.put(other.getObjectId(), now);
			final PlayerClass playerClass = PlayerClass.getPlayerClass(live.getPlayerClass().getId());
			final String activity = LivingChat.activity(bot.getActivity(), _host.ground(bot.getZone()), bot.getTown());
			FakePlayerChatManager.getInstance().sendLivingPartyOffer(other, bot.getName(), live.getLevel(), _host.displayName(playerClass), _host.displayName(bot.getRace()), FakePlayerChatManager.nearestLocation(live), activity);
			bot.getDecisions().add(LivingClock.now(), null, "Whispered " + other.getName() + " to ask for a group");
			return;
		}
	}

	static boolean mayAskToGroup(Player live, Player other)
	{
		return (other != null) && !PhantomManager.getInstance().isPhantom(other) && (other.getClient() != null) && !other.getClient().isDetached() && other.isOnline() && !other.isInParty() //
			&& !other.isProcessingRequest() && !other.isPartyBanned() && (CursedWeaponsManager.getInstance().checkOwnsWeaponId(other.getObjectId()) < 0) //
			&& (Math.abs(live.getLevel() - other.getLevel()) <= PARTY_LEVEL_GAP);
	}

	FakePlayerChatManager.PartyOffer partyOfferFor(Player player, ColdBot bot)
	{
		final FakePlayerChatManager.PartyOffer seek = seekPartyOffer(player, bot);
		if (seek != null)
		{
			return seek;
		}
		final long now = System.currentTimeMillis();
		final PartyOfferWait wait = _partyOffers.get(player.getObjectId());
		if ((wait == null) || (wait.botId() != bot.getId()) || ((now - wait.at()) > PARTY_OFFER_ANSWER_MS))
		{
			if ((_host.worldLfpBot() == bot.getId()) && ((now - _host.worldLfpAt()) <= PARTY_OFFER_ANSWER_MS) && !PhantomManager.getInstance().isPhantom(player))
			{
				// A whisper answering its looking-for-party shout (FPC-436): a yes has it send the invite, as after a whisper offer.
				return new FakePlayerChatManager.PartyOffer(comeToBot ->
				{
					if (_host.worldLfpBot() == bot.getId())
					{
						_host.worldLfpBot(0L);
					}
					formParty(bot, player, comeToBot);
				}, () ->
				{
					// a no from one player leaves the shout open for others
				});
			}
			return null;
		}
		final int playerId = player.getObjectId();
		return new FakePlayerChatManager.PartyOffer(comeToBot ->
		{
			if (_partyOffers.remove(playerId, wait))
			{
				formParty(bot, player, comeToBot); // a cold bot (its offer was in shout) first goes live where it is (FPC-436)
			}
		}, () -> _partyOffers.remove(playerId, wait));
	}

	void invitePlayer(ColdBot bot, Player other)
	{
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		if ((live == null) || live.isInParty() || _host.holdsCursed(bot) || _joining.contains(bot.getId()) || (other == null) || !other.isOnline() || other.isInParty() || other.isPartyBanned())
		{
			return;
		}
		if (live.isProcessingRequest() || other.isProcessingRequest())
		{
			_host.whisper(other, bot.getName(), "ur busy, whisper me again in a sec"); // it agreed: say why no invite comes (FPC-435)
			return;
		}
		_botInvites.put(other.getObjectId(), bot.getId());
		other.setActiveRequester(live);
		live.onTransactionRequest(other);
		other.sendPacket(new AskJoinParty(live.getName(), PartyDistributionType.RANDOM_INCLUDING_SPOIL));
		bot.getDecisions().add(LivingClock.now(), null, "Asked " + other.getName() + " to group");
	}

	static String levelGapRefusal(int botLevel, int inviterLevel, boolean support)
	{
		if (support || (Math.abs(botLevel - inviterLevel) <= PARTY_LEVEL_GAP))
		{
			return null;
		}
		return (botLevel < inviterLevel) ? ("too low for u, im " + botLevel + " :/") : ("lvl gap too big, im " + botLevel);
	}

	boolean onPartyInvite(Player owner, String name)
	{
		if ((_host.executor() == null) || (owner == null) || (name == null))
		{
			return false;
		}
		final ColdBot bot = _host.botNamed(name);
		if (bot == null)
		{
			return false;
		}
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		final Player online = World.getInstance().getPlayer(name);
		if ((online != null) && (online != live))
		{
			// Another character online carries this name (an !lfm recruit, a buddy or a friend phantom). The invite is
			// meant for that one: the living row only shares its name, and answering for it turned the recruit's
			// "add me" into a cold-invite refusal (FPC-307).
			return false;
		}
		if ((CursedWeaponsManager.getInstance().checkOwnsWeaponId(owner.getObjectId()) >= 0) || _host.holdsCursed(bot)) // the manager's state: a hot spawn whose weapon is not equipped yet still counts
		{
			owner.sendPacket(SystemMessageId.INVALID_TARGET); // as RequestJoinParty: no party with a cursed weapon's bearer
			return true;
		}
		if (LivingClock.speed() > 1)
		{
			owner.sendMessage("Bots do not join parties while the cold simulation runs at " + LivingClock.speed() + "x.");
			return true; // above speed 1 no bot goes hot, so none can join a party
		}
		if ((live != null) && live.isInParty())
		{
			if (live.getParty() != owner.getParty())
			{
				owner.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY);
				_host.whisper(owner, bot.getName(), "already in a pt, sry");
			}
			return true;
		}
		if (!FakePlayerChatManager.mayInviteLivingBot(owner))
		{
			return true; // the stock refusal was sent
		}
		final SystemMessage invited = new SystemMessage(SystemMessageId.YOU_HAVE_INVITED_S1_TO_YOUR_PARTY);
		invited.addString(bot.getName());
		owner.sendPacket(invited);
		final int answerIn = Rnd.get(PARTY_ANSWER_MIN_MS, PARTY_ANSWER_MAX_MS);
		if (_host.resents(bot, owner))
		{
			// It remembers what this player did (FPC-414): no party, whatever was said before.
			final String line = RelationRules.partyRefusal(bot.getTraits(), java.util.concurrent.ThreadLocalRandom.current());
			ThreadPool.schedule(() ->
			{
				owner.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY);
				_host.whisper(owner, bot.getName(), line);
			}, answerIn);
			bot.getDecisions().add(LivingClock.now(), null, "Refused a party invite from " + owner.getName() + " (resents them)");
			return true;
		}
		// A clan mate's invite is no stranger's (FPC-607): the bot joins without being talked into it first, as long as it is free.
		if (!clanMate(owner, bot) && !FakePlayerChatManager.isLivingPartyAgreed(owner, bot.getName()))
		{
			// Out of the blue: decline, then ask what they want, in its own voice.
			ThreadPool.schedule(() -> owner.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY), answerIn);
			_host.handleWhisperQuietly(owner, bot, FakePlayerChatManager.INVITE_OUT_OF_BLUE);
			return true;
		}
		final PlayerClass playerClass = PlayerClass.getPlayerClass((live != null) ? live.getPlayerClass().getId() : bot.getClassId());
		final boolean support = (playerClass != null) && PhantomManager.roleForClass(playerClass).isSupport();
		final String gap = levelGapRefusal((live != null) ? live.getLevel() : bot.getLevel(), owner.getLevel(), support);
		if (gap != null)
		{
			ThreadPool.schedule(() ->
			{
				owner.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY);
				_host.whisper(owner, bot.getName(), gap);
			}, answerIn);
			return true;
		}
		if (ColdLife.CLASS_MASTER.equals(bot.getActivity()) || ColdLife.VILLAGE_MASTER.equals(bot.getActivity()))
		{
			ThreadPool.schedule(() ->
			{
				owner.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY);
				_host.whisper(owner, bot.getName(), "doing my class change rn, inv me after");
			}, answerIn);
			return true;
		}
		if (!_joining.add(bot.getId()))
		{
			return true; // already answering an invite
		}
		bot.getDecisions().add(LivingClock.now(), null, "Accepted a party invite from " + owner.getName());
		final ScheduledExecutorService executor = _host.executor();
		ThreadPool.schedule(() -> executor.execute(() -> _host.handoff().activateForParty(bot, LivingClock.now())), answerIn);
		waitLiveThenJoin(owner, bot, LivingClock.now() + answerIn + PARTY_GO_LIVE_TIMEOUT_MS);
		return true;
	}

	/** @return whether the bot belongs to the inviting player's clan */
	static boolean clanMate(Player owner, ColdBot bot)
	{
		return (owner.getClanId() > 0) && (bot.getClanId() == owner.getClanId());
	}

	void waitLiveThenJoin(Player owner, ColdBot bot, long giveUpAt)
	{
		ThreadPool.schedule(() ->
		{
			final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
			if ((live == null) || !_host.handoff().isHot(bot.getId()) || (World.getInstance().findObject(live.getObjectId()) == null))
			{
				if (LivingClock.now() < giveUpAt)
				{
					waitLiveThenJoin(owner, bot, giveUpAt);
					return;
				}
				_joining.remove(bot.getId());
				owner.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY);
				_host.whisper(owner, bot.getName(), "sry cant rn");
				return;
			}
			try
			{
				joinParty(owner, bot, live);
			}
			finally
			{
				_joining.remove(bot.getId());
			}
		}, 1000);
	}

	void joinParty(Player owner, ColdBot bot, Player live)
	{
		if (!owner.isOnline())
		{
			return;
		}
		final ColdLife.Context life = _host.handoff().life();
		final LivingPartyTravel travel = new LivingPartyTravel((life == null) ? null : life.catalog(), (life == null) ? 120.0 : life.travel().moveSpeed(), (life == null) ? 0 : life.travel().freeTeleportLevel());
		_host.handoff().setPartied(bot, true);
		synchronized (live) // the bot party sync adopts under this lock too: it cannot slip in between the two
		{
			PhantomPartyManager.getInstance().leaveLivingBotParty(live); // out of its bots' party AI before the player's takes it
			PhantomManager.getInstance().adoptLivingForParty(live);
		}
		if (!PhantomPartyManager.getInstance().joinFromTownFake(owner, live, lastSeen -> _host.handoff().setPartied(bot, false), travel))
		{
			return; // released at once: back on its own
		}
		bot.getDecisions().add(LivingClock.now(), null, "Joined " + owner.getName() + "'s party");
		final Integer comesToBot = _comesToBot.remove(bot.getId());
		if ((comesToBot != null) && (comesToBot == owner.getObjectId()) && (live.calculateDistance2D(owner) > LivingPartyTravel.ARRIVE_RANGE))
		{
			// The player said they come to it (FPC-436): it stays where it is and says where that is.
			travel.waitForLeader();
			final String zone = bot.getZone();
			final String where = ((zone != null) && !zone.isBlank() && ColdLife.isHunting(bot.getActivity())) ? ("at " + zone) : FakePlayerChatManager.nearestLocation(live);
			_host.whisper(owner, bot.getName(), "k, im " + where + ", ill wait here");
			bot.getDecisions().add(LivingClock.now(), null, "Waits " + where + " for " + owner.getName() + " to come");
			return;
		}
		if (live.calculateDistance2D(owner) > LivingPartyTravel.ARRIVE_RANGE)
		{
			final LivingPartyTravel.Plan plan = travel.start(live, owner);
			final long minutes = Math.max(1L, Math.round(plan.seconds() / 60.0));
			_host.whisper(owner, bot.getName(), plan.teleports() ? ("omw, gk to " + plan.town() + ", ~" + minutes + " min") : ("omw, ~" + minutes + " min walk"));
		}
	}

	String formAlliedParty(Player owner)
	{
		final String refusal = alliedFormRefusal(owner);
		if (refusal != null)
		{
			return refusal;
		}
		final List<ColdBot> chosen = alliedPick(owner);
		if (chosen.size() < 2)
		{
			return "Not enough living bots within " + PARTY_LEVEL_GAP + " levels of you are free to form a party.";
		}
		return formAlliedParty(owner, chosen);
	}

	/** @return why the player cannot bring an allied party of living bots now ("" for nothing to say), or null */
	String alliedFormRefusal(Player owner)
	{
		if (_host.executor() == null)
		{
			return "Living bots are off on this server.";
		}
		final String refusal = PhantomPartyManager.getInstance().alliedRefusal(owner);
		if (refusal != null)
		{
			return refusal;
		}
		if (LivingClock.speed() > 1)
		{
			return "Bots do not join parties while the cold simulation runs at " + LivingClock.speed() + "x.";
		}
		return null;
	}

	/**
	 * An allied party of these bots (the clan desk's clan party and a restored lineup, FPC-755): each goes live and travels to the player.
	 * The caller checked {@link #alliedFormRefusal} and each bot's {@link #alliedRefusal}.
	 * @return what to tell the player
	 */
	String formAlliedParty(Player owner, List<ColdBot> chosen)
	{
		final PhantomPartyManager.AlliedGroup group = PhantomPartyManager.getInstance().openAlliedGroup(owner, true);
		if (group == null)
		{
			return "";
		}
		final long now = LivingClock.now();
		for (ColdBot bot : chosen)
		{
			sendAllied(owner, bot, group, now);
		}
		// A party no bot reached (all of them failed to go live) is not kept as one of the player's.
		ThreadPool.schedule(() -> PhantomPartyManager.getInstance().closeAlliedIfEmpty(owner, group), PARTY_GO_LIVE_TIMEOUT_MS + 5000L);
		return "Allied party " + group.number() + " (living bots): " + chosen.size() + " bots are on their way.";
	}

	/** One bot on its way into an allied party: it goes live, then joins and travels to the player. */
	private void sendAllied(Player owner, ColdBot bot, PhantomPartyManager.AlliedGroup group, long now)
	{
		final ScheduledExecutorService executor = _host.executor();
		_joining.add(bot.getId());
		bot.getDecisions().add(now, null, "Agreed to join " + owner.getName() + "'s raid as allied party " + group.number());
		executor.execute(() -> _host.handoff().activateForParty(bot, LivingClock.now()));
		waitLiveThenJoinAllied(owner, bot, group, now + PARTY_GO_LIVE_TIMEOUT_MS);
	}

	/**
	 * One bot into the player's newest allied party of living bots that has room, or a new one (the clan desk's Raid button, FPC-755).
	 * @return what to tell the player
	 */
	String joinAlliedOne(Player owner, ColdBot bot)
	{
		final String why = alliedRefusal(bot, owner);
		if (why != null)
		{
			return bot.getName() + " cannot come now (" + why + ").";
		}
		final PhantomPartyManager manager = PhantomPartyManager.getInstance();
		final List<PhantomPartyManager.AlliedGroup> groups = manager.alliedGroups(owner);
		for (int i = groups.size() - 1; i >= 0; i--)
		{
			final PhantomPartyManager.AlliedGroup group = groups.get(i);
			if (group.living() && manager.alliedOpen(owner, group) && ((manager.alliedMembers(owner, group).size() + joiningCount(group)) < PARTY_MAX_MEMBERS))
			{
				sendAllied(owner, bot, group, LivingClock.now());
				_joiningGroup.put(bot.getId(), group);
				return bot.getName() + " is on the way to allied party " + group.number() + ".";
			}
		}
		final String refusal = alliedFormRefusal(owner);
		if (refusal != null)
		{
			return refusal.isEmpty() ? "You cannot bring an allied party now." : refusal;
		}
		return formAlliedParty(owner, List.of(bot)).replace("1 bots are", "1 bot is");
	}

	/** Bots sent to an allied party one at a time that have not joined it yet, so two quick Raid clicks do not overfill a party. */
	private final java.util.concurrent.ConcurrentHashMap<Long, PhantomPartyManager.AlliedGroup> _joiningGroup = new java.util.concurrent.ConcurrentHashMap<>();

	private int joiningCount(PhantomPartyManager.AlliedGroup group)
	{
		_joiningGroup.keySet().removeIf(id -> !_joining.contains(id));
		int count = 0;
		for (PhantomPartyManager.AlliedGroup joining : _joiningGroup.values())
		{
			if (joining == group)
			{
				count++;
			}
		}
		return count;
	}

	/**
	 * The clan desk's clan party (FPC-755): only the player's clan's living bots that may come, near the player's level, a tank, a healer
	 * and a buffer first.
	 * @return the bots, at most a party's worth
	 */
	List<ColdBot> clanPick(Player owner)
	{
		final List<ColdBot> free = new ArrayList<>();
		for (ColdBot bot : _host.bots())
		{
			if (clanMate(owner, bot) && (alliedRefusal(bot, owner) == null))
			{
				free.add(bot);
			}
		}
		free.sort(Comparator.comparingInt(bot -> Math.abs(bot.getLevel() - owner.getLevel())));
		final List<ColdBot> chosen = new ArrayList<>();
		alliedTake(free, chosen, role -> role == PhantomManager.PartyRole.TANK, 1);
		alliedTake(free, chosen, role -> role == PhantomManager.PartyRole.HEALER, 1);
		alliedTake(free, chosen, role -> role == PhantomManager.PartyRole.BUFFER, 1);
		alliedTake(free, chosen, role -> !role.isSupport(), PARTY_MAX_MEMBERS - chosen.size());
		alliedTake(free, chosen, role -> true, PARTY_MAX_MEMBERS - chosen.size());
		return chosen;
	}

	List<ColdBot> alliedPick(Player owner)
	{
		final List<ColdBot> free = new ArrayList<>();
		for (ColdBot bot : _host.bots())
		{
			if (alliedRefusal(bot, owner) == null)
			{
				free.add(bot);
			}
		}
		// The player's own clan's bots first (FPC-755), then the nearest levels.
		free.sort(Comparator.comparingInt((ColdBot bot) -> clanMate(owner, bot) ? 0 : 1).thenComparingInt(bot -> Math.abs(bot.getLevel() - owner.getLevel())));
		final List<ColdBot> chosen = new ArrayList<>();
		alliedTake(free, chosen, role -> role == PhantomManager.PartyRole.TANK, 1);
		alliedTake(free, chosen, role -> role == PhantomManager.PartyRole.HEALER, 1);
		alliedTake(free, chosen, role -> role == PhantomManager.PartyRole.BUFFER, 1);
		alliedTake(free, chosen, role -> !role.isSupport(), PARTY_MAX_MEMBERS - chosen.size());
		alliedTake(free, chosen, role -> true, PARTY_MAX_MEMBERS - chosen.size());
		return chosen;
	}

	static void alliedTake(List<ColdBot> free, List<ColdBot> chosen, java.util.function.Predicate<PhantomManager.PartyRole> fits, int count)
	{
		int taken = 0;
		for (java.util.Iterator<ColdBot> it = free.iterator(); it.hasNext() && (taken < count);)
		{
			final ColdBot bot = it.next();
			final PlayerClass playerClass = PlayerClass.getPlayerClass(bot.getClassId());
			if ((playerClass != null) && fits.test(PhantomManager.roleForClass(playerClass)))
			{
				chosen.add(bot);
				it.remove();
				taken++;
			}
		}
	}

	String alliedRefusal(ColdBot bot, Player owner)
	{
		if (_joining.contains(bot.getId()) || _host.handoff().isPartied(bot.getId()) || bot.isHotLock() || _host.holdsCursed(bot) || _host.isOlympiadHeld(bot.getId()))
		{
			return "busy";
		}
		final String activity = bot.getActivity();
		if (ColdLife.DEAD.equals(activity) || ColdLife.CLASS_MASTER.equals(activity) || ColdLife.VILLAGE_MASTER.equals(activity) || ColdLife.RAIDING.equals(activity) || ColdLife.SIEGING.equals(activity) || ColdLife.FESTIVAL.equals(activity) || ColdLife.CLAN_QUEST.equals(activity))
		{
			return "busy";
		}
		final ColdLife.Context life = _host.handoff().life();
		if ((life != null) && ColdLife.staysCold(bot, life))
		{
			return "stays cold";
		}
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		if ((live != null) && live.isInParty())
		{
			return "in a party";
		}
		if (Math.abs(((live != null) ? live.getLevel() : bot.getLevel()) - owner.getLevel()) > PARTY_LEVEL_GAP)
		{
			return "level";
		}
		return _host.resents(bot, owner) ? "resents" : null;
	}

	void waitLiveThenJoinAllied(Player owner, ColdBot bot, PhantomPartyManager.AlliedGroup group, long giveUpAt)
	{
		ThreadPool.schedule(() ->
		{
			final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
			if ((live == null) || !_host.handoff().isHot(bot.getId()) || (World.getInstance().findObject(live.getObjectId()) == null))
			{
				if ((LivingClock.now() < giveUpAt) && PhantomPartyManager.getInstance().alliedOpen(owner, group))
				{
					waitLiveThenJoinAllied(owner, bot, group, giveUpAt);
					return;
				}
				_joining.remove(bot.getId());
				return;
			}
			try
			{
				joinAllied(owner, bot, live, group);
			}
			finally
			{
				_joining.remove(bot.getId());
			}
		}, 1000);
	}

	void joinAllied(Player owner, ColdBot bot, Player live, PhantomPartyManager.AlliedGroup group)
	{
		if (!owner.isOnline() || live.isInParty() || !PhantomPartyManager.getInstance().alliedOpen(owner, group))
		{
			return;
		}
		final ColdLife.Context life = _host.handoff().life();
		final LivingPartyTravel travel = new LivingPartyTravel((life == null) ? null : life.catalog(), (life == null) ? 120.0 : life.travel().moveSpeed(), (life == null) ? 0 : life.travel().freeTeleportLevel());
		_host.handoff().setPartied(bot, true);
		synchronized (live) // the bot party sync adopts under this lock too: it cannot slip in between the two
		{
			PhantomPartyManager.getInstance().leaveLivingBotParty(live);
			PhantomManager.getInstance().adoptLivingForParty(live);
		}
		if (!PhantomPartyManager.getInstance().joinAlliedLiving(owner, live, group, lastSeen -> _host.handoff().setPartied(bot, false), travel))
		{
			return; // released at once: back on its own
		}
		bot.getDecisions().add(LivingClock.now(), null, "Joined " + owner.getName() + "'s command channel in allied party " + group.number());
		if (live.calculateDistance2D(owner) > LivingPartyTravel.ARRIVE_RANGE)
		{
			travel.start(live, owner);
		}
	}

	private record PartyOfferWait(long botId, long at)
	{
	}

	// ===== Offers to players who look for a group or for members (FPC-774 to 776) =====

	/** What a bot offers a player who looks for a group or for members. */
	enum OfferKind
	{
		/** The bot asks the player to group: on a yes it sends the invite and leads (a solo bot to a player looking for a party). */
		INVITE,
		/** The bot asks to join the player: on a yes it joins the player's party as if invited (a room, an lfm, a level ask). */
		JOIN,
		/** The bot's own party has a free seat: on a yes its party leader invites the player. */
		SEAT
	}

	private record SeekOffer(OfferKind kind, long at)
	{
	}

	/** @return the offer this bot made this player and still waits on, or null */
	private SeekOffer seekOffer(Player player, ColdBot bot)
	{
		final Map<Long, SeekOffer> offers = _seekOffers.get(player.getObjectId());
		final SeekOffer offer = (offers == null) ? null : offers.get(bot.getId());
		if ((offer != null) && ((System.currentTimeMillis() - offer.at()) > PARTY_OFFER_ANSWER_MS))
		{
			offers.remove(bot.getId(), offer);
			return null;
		}
		return offer;
	}

	/** @return whether this bot already made this player an offer it still waits on, of any kind */
	boolean hasOffered(Player player, ColdBot bot)
	{
		if (seekOffer(player, bot) != null)
		{
			return true;
		}
		final PartyOfferWait wait = _partyOffers.get(player.getObjectId());
		return (wait != null) && (wait.botId() == bot.getId()) && ((System.currentTimeMillis() - wait.at()) <= PARTY_OFFER_ANSWER_MS);
	}

	/** @return how many bots wait on an answer from this player */
	int offersWaiting(Player player)
	{
		final Map<Long, SeekOffer> offers = _seekOffers.get(player.getObjectId());
		if (offers == null)
		{
			return 0;
		}
		final long now = System.currentTimeMillis();
		offers.values().removeIf(offer -> (now - offer.at()) > PARTY_OFFER_ANSWER_MS);
		return offers.size();
	}

	/** Drops offers nobody answered in time, and players with none left (called from the seekers' pass). */
	void pruneSeekOffers()
	{
		final long now = System.currentTimeMillis();
		_seekOffers.values().forEach(offers -> offers.values().removeIf(offer -> (now - offer.at()) > PARTY_OFFER_ANSWER_MS));
		_seekOffers.values().removeIf(Map::isEmpty);
	}

	/** @return whether this bot is answering an invite now */
	boolean isJoining(ColdBot bot)
	{
		return _joining.contains(bot.getId());
	}

	/**
	 * The bot whispers the player an offer and waits up to {@link #PARTY_OFFER_ANSWER_MS} for a yes in a whisper. An
	 * {@link OfferKind#INVITE} is said in the bot's own voice (as its offer to a nearby player); the others say {@code line}.
	 * @param player the real player
	 * @param bot the bot that offers
	 * @param kind what it offers
	 * @param line what it whispers (not used for an invite)
	 */
	void offerSeek(Player player, ColdBot bot, OfferKind kind, String line)
	{
		if ((player == null) || !player.isOnline())
		{
			return;
		}
		final long now = System.currentTimeMillis();
		_seekOffers.computeIfAbsent(player.getObjectId(), id -> new ConcurrentHashMap<>()).put(bot.getId(), new SeekOffer(kind, now));
		_partyOfferedAt.put(player.getObjectId(), now); // its own nearby offers do not ask the same player again soon
		if (kind == OfferKind.INVITE)
		{
			final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
			final PlayerClass playerClass = PlayerClass.getPlayerClass((live != null) ? live.getPlayerClass().getId() : bot.getClassId());
			final String location = (live != null) ? FakePlayerChatManager.nearestLocation(live) : FakePlayerChatManager.nearestLocation(bot.getX(), bot.getY());
			FakePlayerChatManager.getInstance().sendLivingPartyOffer(player, bot.getName(), (live != null) ? live.getLevel() : bot.getLevel(), _host.displayName(playerClass), _host.displayName(bot.getRace()), location, LivingChat.activity(bot.getActivity(), _host.ground(bot.getZone()), bot.getTown()));
		}
		else
		{
			_host.whisper(player, bot.getName(), line);
		}
		bot.getDecisions().add(LivingClock.now(), null, "Whispered " + player.getName() + " " + ((kind == OfferKind.SEAT) ? "a free seat in its party" : (kind == OfferKind.JOIN) ? "to join their group" : "to group") + ": they look for " + ((kind == OfferKind.JOIN) ? "members" : "a group"));
	}

	/** @return the waiting seek offer as a whisper answer, or null when this bot made the player none */
	private FakePlayerChatManager.PartyOffer seekPartyOffer(Player player, ColdBot bot)
	{
		final SeekOffer offer = seekOffer(player, bot);
		if (offer == null)
		{
			return null;
		}
		final int playerId = player.getObjectId();
		final Runnable forget = () ->
		{
			final Map<Long, SeekOffer> offers = _seekOffers.get(playerId);
			if (offers != null)
			{
				offers.remove(bot.getId(), offer);
			}
		};
		switch (offer.kind())
		{
			case JOIN:
			{
				return new FakePlayerChatManager.PartyOffer(comeToBot ->
				{
					forget.run();
					joinPlayer(bot, player, comeToBot);
				}, forget, Rnd.nextBoolean() ? "cool, joining" : "k, joining u");
			}
			case SEAT:
			{
				final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
				final boolean leads = (live != null) && live.isInParty() && live.getParty().isLeader(live);
				return new FakePlayerChatManager.PartyOffer(comeToBot ->
				{
					forget.run();
					seatInvite(bot, player);
				}, forget, leads ? (Rnd.nextBoolean() ? "k, sending inv" : "cool, inv sent") : (Rnd.nextBoolean() ? "k, told our lead, inv coming" : "cool, our lead will inv u"));
			}
			default:
			{
				return new FakePlayerChatManager.PartyOffer(comeToBot ->
				{
					forget.run();
					formParty(bot, player, comeToBot);
				}, forget);
			}
		}
	}

	/** A yes to a bot that asked to join the player: it joins the player's party as if the player had invited it. */
	void joinPlayer(ColdBot bot, Player player, boolean comeToBot)
	{
		if ((player == null) || !player.isOnline() || _host.closing())
		{
			return;
		}
		if (comeToBot)
		{
			_comesToBot.put(bot.getId(), player.getObjectId());
		}
		FakePlayerChatManager.openLivingPartyFor(player, bot.getName()); // it asked first: the invite is no stranger's
		_host.onPartyInvite(player, bot.getName());
	}

	/**
	 * @param live a live bot
	 * @return its game party when a living bot leads it and a seat is free, else null (a real player's party is theirs to fill; a live raid party takes
	 *         no player, FPC-818)
	 */
	org.l2jmobius.gameserver.model.groups.Party openBotParty(Player live)
	{
		if ((live == null) || !live.isInParty())
		{
			return null;
		}
		final org.l2jmobius.gameserver.model.groups.Party party = live.getParty();
		final Player leader = party.getLeader();
		if ((leader == null) || !PhantomManager.getInstance().isPhantom(leader) || (botByLive(leader) == null) || (party.getMemberCount() >= PartyRoomRules.MAX_MEMBERS) || PhantomManager.getInstance().isLivingRaidLeader(leader))
		{
			return null;
		}
		return party;
	}

	/** @return the living bot whose live character this is, or null (a phantom, a town fake, a real player) */
	ColdBot botByLive(Player live)
	{
		final ColdBot bot = (live == null) ? null : _host.botNamed(live.getName());
		return ((bot != null) && (PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId()) == live)) ? bot : null;
	}

	/** @return why a seat the bot offered cannot be given now, or null when nothing stands in the way */
	String seatRefusal(ColdBot bot, Player player)
	{
		if (_host.resents(bot, player))
		{
			return RelationRules.partyRefusal(bot.getTraits(), java.util.concurrent.ThreadLocalRandom.current());
		}
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		final org.l2jmobius.gameserver.model.groups.Party party = openBotParty(live);
		if (party == null)
		{
			return ((live != null) && live.isInParty()) ? "nvm, pt is full now sry" : "nvm, our pt broke up";
		}
		if (player.getParty() == party)
		{
			return "";
		}
		if (player.isInParty())
		{
			return "leave ur pt first then";
		}
		if ((CursedWeaponsManager.getInstance().checkOwnsWeaponId(player.getObjectId()) >= 0) || _host.holdsCursed(bot))
		{
			return "no pt with a cursed sword around, sry";
		}
		if (Math.abs(party.getLeader().getLevel() - player.getLevel()) > PARTY_LEVEL_GAP)
		{
			return "lvl gap too big for our pt, sry";
		}
		return null;
	}

	/** A yes to a free seat: the leader of the bot's party asks the player in, with the stock invite. */
	void seatInvite(ColdBot bot, Player player)
	{
		final String refusal = seatRefusal(bot, player);
		if (refusal != null)
		{
			if (!refusal.isEmpty())
			{
				_host.whisper(player, bot.getName(), refusal);
			}
			return;
		}
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		final org.l2jmobius.gameserver.model.groups.Party party = (live == null) ? null : live.getParty();
		final Player leader = (party == null) ? null : party.getLeader();
		if ((leader == null) || player.isPartyBanned())
		{
			return;
		}
		if (leader.isProcessingRequest() || player.isProcessingRequest() || (party.getPendingInvitation() && !party.isInvitationRequestExpired()))
		{
			_host.whisper(player, bot.getName(), "ur busy, whisper me again in a sec");
			return;
		}
		leader.onTransactionRequest(player);
		player.sendPacket(new AskJoinParty(leader.getName(), party.getDistributionType()));
		party.setPendingInvitation(true);
		final ColdBot leaderBot = botByLive(leader);
		(leaderBot != null ? leaderBot : bot).getDecisions().add(LivingClock.now(), null, "Asked " + player.getName() + " into its party: a free seat " + bot.getName() + " offered");
	}
}
