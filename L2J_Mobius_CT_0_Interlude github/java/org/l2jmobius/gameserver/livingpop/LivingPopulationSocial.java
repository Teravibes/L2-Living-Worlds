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
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDamageReceived;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDeath;
import org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.managers.FakePlayerChatManager;
import org.l2jmobius.gameserver.managers.FakePlayerChatParsing;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;

/** Relationship memory and living chat on existing clocks, RNG and callback owners. */
final class LivingPopulationSocial
{
	interface Host
	{
		List<ColdBot> bots();
		LivingClans clans();
		boolean closing();
		ScheduledExecutorService executor();
		HotColdHandoff handoff();
		RaidDirector raids();
		Random random();
		long worldLfpAt();
		long worldLfpBot();
		void worldLfpAt(long value);
		void worldLfpBot(long value);
		Object listenerOwner();
		ColdBot botById(long id);
		ColdBot botNamed(String name);
		String ground(String zone);
		boolean handleRequestCommand(Player sender, ColdBot bot, String text);
		int[] humanPlayerLevels();
		void offeredInShout(ColdBot bot, String speakerName, boolean human);
		FakePlayerChatManager.PartyOffer partyOfferFor(Player player, ColdBot bot);
		boolean seatOnWhisper(Player player, ColdBot bot, String text);
		void requestClanJoin(Player player, String clanName);
		boolean shoutReply(String speakerName, String text, boolean human, int depth);
		void rememberKiller(long botId, Player character, Player acting, Player blamedHuman, long wall);

		/** @return whether a whisper about the bot's trade chat ad or deal was answered (FPC-634) */
		default boolean tradeWhisper(Player sender, ColdBot bot, String text)
		{
			return false;
		}
	}
	private final Host _host;
	private static final Logger LOGGER = Logger.getLogger(LivingPopulationManager.class.getName());
	private volatile LivingShouts.Settings _shoutSettings = LivingShouts.Settings.defaults();
	private volatile long _worldRecruitAt; // the last clan recruiting shout of any bot (not saved, the same)
	private volatile LivingChatter.Settings _chatter = LivingChatter.OFF;
	private volatile long _worldChatAt; // the last free chat shout of any bot (not saved: a restart waits one interval at most)
	private final Map<String, Long> _partyTogether = new ConcurrentHashMap<>(); // "botId:charId" -> since when the bot and the player share a party
	private final Map<Long, Player> _relationWatched = new ConcurrentHashMap<>(); // bot id -> the live character carrying the fight listeners
	private final Map<String, Long> _fightAt = new ConcurrentHashMap<>(); // "botId:charId" -> the last hit, to group hits into one fight
	private volatile boolean _memoryPromptFull; // LivingMemoryPrompt = Full: every fact and all saved lines go to the brain
	private final Map<Long, LivingChatter.Presence> _presence = new ConcurrentHashMap<>();
	private final Map<Long, Integer> _afkPasses = new ConcurrentHashMap<>();
	private final Set<Long> _saidAfk = ConcurrentHashMap.newKeySet();
	private final Map<Integer, Long> _clanChatAt = new ConcurrentHashMap<>();
	private volatile long _worldGossipAt;
	private static final long FIGHT_GAP_MS = 120_000L;
	private static final long CLAN_CHAT_GAP_MS = 3L * 60_000L;
	private static final long GOSSIP_INTERVAL_MS = 10L * 60_000L;
	private static final long RECRUIT_ANSWER_MS = 30L * 60_000L;
	LivingPopulationSocial(Host host)
	{
		_host = host;
		_townTalk = new LivingTownTalk(this, host);
	}

	/** Town conversations between idle hot bots (hot hunting 2.0 phase 4, FPC-718). */
	private final LivingTownTalk _townTalk;

	LivingTownTalk townTalk() { return _townTalk; }
	LivingShouts.Settings shouts() { return _shoutSettings; }
	LivingChatter.Settings chatter() { return _chatter; }
	void setChatter(LivingChatter.Settings settings)
	{
		_chatter = (settings == null) ? LivingChatter.OFF : settings;
	}

	void setShouts(LivingShouts.Settings settings)
	{
		_shoutSettings = (settings == null) ? LivingShouts.Settings.defaults() : settings;
	}

	void setMemoryPrompt(boolean full)
	{
		_memoryPromptFull = full;
	}

	void rememberWhisper(Player player, String botName, String playerLine, String botLine)
	{
		if (!isHuman(player))
		{
			return;
		}
		final ColdBot bot = _host.botNamed(botName);
		if (bot != null)
		{
			bot.getRelationships().whisper(player.getObjectId(), player.getName(), playerLine, botLine, System.currentTimeMillis());
		}
	}

	FakePlayerChatManager.LivingTalk livingTalk(Player player, String botName, boolean allowOpener)
	{
		if (!isHuman(player))
		{
			return null;
		}
		final ColdBot bot = _host.botNamed(botName);
		if (bot == null)
		{
			return null;
		}
		final long now = System.currentTimeMillis();
		final Relationships.Memory memory = bot.getRelationships().memory(player.getObjectId(), now);
		final BotTraits traits = bot.getTraits();
		final java.util.Random dice = java.util.concurrent.ThreadLocalRandom.current();
		final LivingLines lines = LivingLines.get();
		final String opener = allowOpener ? LivingVoice.momentLine(memory, traits, dice, lines, player.getName(), now) : null;
		final String profile = lines.profile(bot.getId(), traits, bot.getClassId());
		String json = LivingVoice.toJson(memory, traits, now, _memoryPromptFull, opener, profile);
		final LivingClans clans = _host.clans();
		final int clanId = (int) bot.getClanId();
		if ((clans != null) && (clanId > 0) && clans.isLivingClan(clanId))
		{
			// What the bot's clan thinks of the player (Phase 6): a grudge, or lies it told about the clan, make the bot colder.
			final ClanGrudges.Settings rules = ClanGrudges.settings();
			final String feeling = ClanGrudges.feeling(clans.book().grudges().towardPlayer(clanId, player.getObjectId(), rules.temper(clans.stance(clanId)), LivingClock.now()));
			final boolean liar = clans.book().grudges().lies(clanId, player.getObjectId(), LivingClock.now(), (long) (rules.lieDays() * ClanGrudges.DAY_MS)) >= rules.liarAt();
			final Clan clan = ClanTable.getInstance().getClan(clanId);
			if ((clan != null) && (liar || !feeling.isEmpty()) && json.endsWith("}"))
			{
				json = json.substring(0, json.length() - 1) + ",\"ownClan\":" + Relationships.quote(clan.getName()) + (feeling.isEmpty() ? "" : ",\"feel\":" + Relationships.quote(feeling)) + (liar ? ",\"liar\":true" : "") + "}";
			}
		}
		return new FakePlayerChatManager.LivingTalk(json, opener, LivingVoice.fallback(LivingVoice.mood(memory), traits, dice, lines, player.getName(), now));
	}

	void safeRelationTick()
	{
		if (_host.closing())
		{
			return;
		}
		try
		{
			relationTick();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: relationship pass failed: " + e.getMessage(), e);
		}
	}

	void relationTick()
	{
		final long now = System.currentTimeMillis();
		final Map<Long, Player> live = PhantomManager.getInstance().livingPopulationPhantoms();
		final Set<String> together = new HashSet<>();
		for (Map.Entry<Long, Player> entry : live.entrySet())
		{
			final long botId = entry.getKey();
			final Player character = entry.getValue();
			if (_relationWatched.get(botId) != character)
			{
				watchFights(botId, character);
			}
			final org.l2jmobius.gameserver.model.groups.Party party = character.getParty();
			if (party == null)
			{
				continue;
			}
			for (Player member : party.getMembers())
			{
				if (!isHuman(member))
				{
					continue;
				}
				final String key = botId + ":" + member.getObjectId();
				together.add(key);
				if (_partyTogether.putIfAbsent(key, now) == null)
				{
					final ColdBot bot = _host.botById(botId);
					if (bot != null)
					{
						bot.getRelationships().partyStarted(member.getObjectId(), member.getName(), now);
						LivingClans.playerDeed((int) bot.getClanId(), member.getObjectId(), member.getClanId(), ClanGrudges.Hit.PARTIED, ClanGrudges.Deed.PARTIED);
					}
				}
			}
		}
		for (Map.Entry<String, Long> entry : new ArrayList<>(_partyTogether.entrySet()))
		{
			if (!together.contains(entry.getKey()) && _partyTogether.remove(entry.getKey(), entry.getValue()))
			{
				endPartyMemory(entry.getKey(), entry.getValue(), now);
			}
		}
		_relationWatched.keySet().removeIf(id -> !live.containsKey(id)); // gone cold: its character is gone
		_fightAt.values().removeIf(at -> (now - at) > FIGHT_GAP_MS);
	}

	void endPartyMemories(long now)
	{
		for (Map.Entry<String, Long> entry : new ArrayList<>(_partyTogether.entrySet()))
		{
			if (_partyTogether.remove(entry.getKey(), entry.getValue()))
			{
				endPartyMemory(entry.getKey(), entry.getValue(), now);
			}
		}
	}

	void endPartyMemory(String key, long since, long now)
	{
		final int colon = key.indexOf(':');
		final ColdBot bot = _host.botById(Long.parseLong(key.substring(0, colon)));
		if (bot != null)
		{
			bot.getRelationships().partyEnded(Long.parseLong(key.substring(colon + 1)), null, now - since, now);
		}
	}

	void watchFights(long botId, Player character)
	{
		final boolean has = character.getListeners(EventType.ON_CREATURE_DAMAGE_RECEIVED).stream().anyMatch(listener -> listener.getOwner() == _host.listenerOwner());
		if (!has)
		{
			character.addListener(new ConsumerEventListener(character, EventType.ON_CREATURE_DAMAGE_RECEIVED, (OnCreatureDamageReceived event) -> onBotHit(botId, character, event.getAttacker()), _host.listenerOwner()));
			character.addListener(new ConsumerEventListener(character, EventType.ON_CREATURE_DEATH, (OnCreatureDeath event) -> onBotKilled(botId, character, event.getAttacker()), _host.listenerOwner()));
		}
		_relationWatched.put(botId, character);
	}

	static boolean isHuman(Player player)
	{
		return PhantomManager.getInstance().isRealPlayer(player) && player.isOnline() && (player.getClient() != null);
	}

	static Player blamed(Player character, org.l2jmobius.gameserver.model.actor.Creature attacker, boolean startedFight)
	{
		final Player player = (attacker == null) ? null : attacker.asPlayer();
		if (!isHuman(player) || (player == character) || player.isInOlympiadMode() || player.isInDuel() || character.isInDuel())
		{
			return null;
		}
		if ((character.getParty() != null) && (character.getParty() == player.getParty()))
		{
			return null;
		}
		if (!startedFight && ((character.getPvpFlag() != 0) || (character.getKarma() > 0)))
		{
			return null; // it was fighting players itself, or is a player killer: fair game
		}
		return player;
	}

	void onBotHit(long botId, Player character, org.l2jmobius.gameserver.model.actor.Creature attacker)
	{
		final Player acting = (attacker == null) ? null : attacker.asPlayer();
		final long now = System.currentTimeMillis();
		final Long started = (acting == null) ? null : _fightAt.get(botId + ":" + acting.getObjectId());
		final Player player = blamed(character, attacker, (started != null) && ((now - started) <= FIGHT_GAP_MS));
		if (player == null)
		{
			return;
		}
		final Long last = _fightAt.put(botId + ":" + player.getObjectId(), now);
		if ((last == null) || ((now - last) > FIGHT_GAP_MS))
		{
			final ColdBot bot = _host.botById(botId);
			if (bot != null)
			{
				bot.getRelationships().attacked(player.getObjectId(), player.getName(), now);
				LivingClans.playerDeed((int) bot.getClanId(), player.getObjectId(), player.getClanId(), ClanGrudges.Hit.MEMBER_ATTACKED, ClanGrudges.Deed.ATTACKED_BY_PLAYER);
			}
		}
	}

	void onBotKilled(long botId, Player character, org.l2jmobius.gameserver.model.actor.Creature killer)
	{
		noteKiller(character, killer);
		final Player acting = (killer == null) ? null : killer.asPlayer();
		final long now = System.currentTimeMillis();
		final Long started = (acting == null) ? null : _fightAt.get(botId + ":" + acting.getObjectId());
		final Player player = blamed(character, killer, (started != null) && ((now - started) <= FIGHT_GAP_MS));
		try
		{
			_host.rememberKiller(botId, character, acting, player, now);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: remembering a killer failed: " + e.getMessage(), e);
		}
		if (player == null)
		{
			return;
		}
		final ColdBot bot = _host.botById(botId);
		if (bot != null)
		{
			bot.getRelationships().killed(player.getObjectId(), player.getName(), now);
			LivingClans.playerDeed((int) bot.getClanId(), player.getObjectId(), player.getClanId(), ClanGrudges.Hit.MEMBER_KILLED, ClanGrudges.Deed.KILLED_BY_PLAYER);
		}
	}

	/**
	 * Writes what killed a hot bot and where it stood to the hot hunting log. A bot killed by itself was killed by the world:
	 * drowning (its breath ran out in a water zone) or a damage zone; the water and zone flags tell which.
	 */
	static void noteKiller(Player character, org.l2jmobius.gameserver.model.actor.Creature killer)
	{
		try
		{
			final String by;
			if (killer == null)
			{
				by = "nobody";
			}
			else if (killer == character)
			{
				by = "itself (the world)";
			}
			else
			{
				by = killer.getName() + " lvl " + killer.getLevel() + (killer.isPlayer() ? " (player)" : killer.isMonster() ? " (monster)" : (" (" + killer.getClass().getSimpleName() + ")"));
			}
			final StringBuilder flags = new StringBuilder();
			for (org.l2jmobius.gameserver.model.zone.ZoneId zone : new org.l2jmobius.gameserver.model.zone.ZoneId[]
			{
				org.l2jmobius.gameserver.model.zone.ZoneId.TOWN,
				org.l2jmobius.gameserver.model.zone.ZoneId.PEACE,
				org.l2jmobius.gameserver.model.zone.ZoneId.WATER,
				org.l2jmobius.gameserver.model.zone.ZoneId.SWAMP,
				org.l2jmobius.gameserver.model.zone.ZoneId.DANGER_AREA,
				org.l2jmobius.gameserver.model.zone.ZoneId.PVP
			})
			{
				if (character.isInsideZone(zone))
				{
					flags.append(' ').append(zone.name().toLowerCase());
				}
			}
			if (character.isInWater())
			{
				flags.append(" breath-out");
			}
			HotDecisionLog.note(character.getName(), character.getLevel(), HotDecisionLog.Event.KILLED_BY, by + " at " + character.getX() + "," + character.getY() + "," + character.getZ() + ", max HP " + character.getMaxHp() + ", zones:" + ((flags.length() == 0) ? " none" : flags.toString()));
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.FINE, "LivingPopulation: noting a killer failed: " + e.getMessage(), e);
		}
	}

	void resurrectionOffered(Player character, Player reviver)
	{
		// Answered a moment later, like a player clicking the box (FPC-879): a Salvation offer comes from inside Playable.doDie,
		// and taking it at once revived the bot before Player.doDie had taken the death exp and cleared the old restore value,
		// so the bot lost levels instead of getting its exp back.
		ThreadPool.schedule(() -> answerResurrection(character, reviver), 1000L + Rnd.get(1500));
	}

	private void answerResurrection(Player character, Player reviver)
	{
		try
		{
			final long botId = PhantomManager.getInstance().livingBotIdOf(character);
			if ((botId <= 0) || !character.isSpawned() || !character.isDead() || !character.isReviveRequested() || character.isRevivingPet())
			{
				return;
			}
			character.reviveAnswer(1);
			if (character.isDead() || !isHuman(reviver) || (reviver == character))
			{
				return;
			}
			final ColdBot bot = _host.botById(botId);
			if (bot != null)
			{
				bot.getRelationships().resurrected(reviver.getObjectId(), reviver.getName(), System.currentTimeMillis());
				LivingClans.playerDeed((int) bot.getClanId(), reviver.getObjectId(), reviver.getClanId(), ClanGrudges.Hit.RAISED, ClanGrudges.Deed.RAISED_BY_PLAYER);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: resurrection answer failed: " + e.getMessage(), e);
		}
	}

	void safeShoutTick()
	{
		if (_host.closing())
		{
			return;
		}
		try
		{
			shoutTick();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: shout pass failed: " + e.getMessage(), e);
		}
		try
		{
			_townTalk.tick();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: town talk pass failed: " + e.getMessage(), e);
		}
	}

	void shoutTick()
	{
		final LivingShouts.Settings settings = _shoutSettings;
		if (!settings.enabled() || (_host.humanPlayerLevels().length == 0))
		{
			_presence.clear(); // nobody saw them: no goodbye for a bot that logged off while no player was on
			return;
		}
		final long now = System.currentTimeMillis();
		final long sim = LivingClock.now();
		final LivingClans clans = _host.clans();
		final List<ShoutCandidate> candidates = new ArrayList<>();
		final Map<Long, Player> hot = PhantomManager.getInstance().livingPopulationPhantoms(); // a new map each call: once per pass
		presenceTick(hot, now, sim);
		gossipTick(hot, now, sim);
		for (ColdBot bot : _host.bots())
		{
			if ((bot.getId() <= 0L) || (bot.getName() == null) || ColdLife.DEAD.equals(bot.getActivity()) || ColdLife.loggedOff(bot, sim))
			{
				continue;
			}
			final Player live = hot.get(bot.getId());
			if ((live != null) && (live.isDead() || !live.isOnline()))
			{
				continue;
			}
			final int level = (live != null) ? live.getLevel() : bot.getLevel();
			final int classId = (live != null) ? live.getPlayerClass().getId() : bot.getClassId();
			final PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
			if (playerClass == null)
			{
				continue;
			}
			final ShoutLog log = bot.getShouts();
			final int told = log.classId();
			final PlayerClass toldClass = (told >= 0) ? PlayerClass.getPlayerClass(told) : null;
			final int boss = log.raidBoss();
			final NpcTemplate bossTemplate = (boss > 0) ? NpcData.getInstance().getTemplate(boss) : null;
			// A hunter that wants a group and has none, cold or hot: a player can invite it by name (onPartyInvite) or whisper it.
			// A hot one shouts from its live character, and not while it serves in a party already.
			final boolean lookingForParty = bot.wantsParty() && (bot.getParty() == 0L) && ColdLife.isHunting(bot.getActivity()) && ((live == null) || (!live.isInParty() && !_host.handoff().isPartied(bot.getId())));
			String recruitClan = null;
			int clanLevel = 0;
			if ((clans != null) && (bot.getClanId() != 0L) && clans.isLivingClan((int) bot.getClanId()))
			{
				final Clan clan = ClanTable.getInstance().getClan((int) bot.getClanId());
				if ((clan != null) && (clan.getLeaderId() == bot.getCharId()) && (clan.getMembersCount() < clan.getMaxNrOfMembers(ClanRules.MAIN)))
				{
					recruitClan = clan.getName();
					clanLevel = clan.getLevel();
				}
			}
			final LivingShouts.Facts facts = new LivingShouts.Facts(level, classId, playerClass.level(), (toldClass == null) ? 0 : toldClass.level(), displayName(playerClass), _host.ground(bot.getZone()), lookingForParty, recruitClan, clanLevel, (bossTemplate == null) ? null : bossTemplate.getName());
			final LivingShouts.Shout shout = LivingShouts.consider(log, facts, settings, now, _host.worldLfpAt(), _worldRecruitAt, _host.random());
			if (shout != null)
			{
				candidates.add(new ShoutCandidate(bot, live, facts, shout));
			}
		}
		final ShoutCandidate best = LivingShouts.pick(candidates, ShoutCandidate::shout, _host.random());
		if (best == null)
		{
			chatterTick(hot, now, sim); // nothing real to tell: maybe some free chat (FPC-415)
			return;
		}
		if (!FakePlayerChatManager.reservePublicChat())
		{
			return; // offered again on the next pass
		}
		final CreatureSay packet = new CreatureSay(best.live(), ChatType.SHOUT, best.bot().getName(), best.shout().line());
		for (Player player : World.getInstance().getPlayers())
		{
			if ((player != null) && player.isOnline() && (player.getClient() != null) && !player.isBuddyBot())
			{
				player.sendPacket(packet);
			}
		}
		LivingShouts.sent(best.bot().getShouts(), best.shout(), best.facts(), now);
		if (best.shout().kind() == LivingShouts.Kind.LFP)
		{
			_host.worldLfpAt(now);
			_host.worldLfpBot(best.bot().getId());
			FakePlayerChatManager.openLivingParty(best.bot().getName()); // an invite answering the shout is taken
		}
		else if (best.shout().kind() == LivingShouts.Kind.RECRUIT)
		{
			_worldRecruitAt = now;
		}
		best.bot().getDecisions().add(LivingClock.now(), null, "Shouted: " + best.shout().line());
	}

	void chatterTick(Map<Long, Player> hot, long now, long sim)
	{
		final LivingChatter.Settings chatter = _chatter;
		final LivingShouts.Settings shouts = _shoutSettings;
		if (!chatter.enabled() || ((now - _worldChatAt) < chatter.intervalMs()))
		{
			return;
		}
		final List<ColdBot> speakers = new ArrayList<>();
		final List<Double> weights = new ArrayList<>();
		for (ColdBot bot : _host.bots())
		{
			if (!canSpeak(bot, hot.get(bot.getId()), sim) || !LivingChatter.mayChat(bot.getShouts(), chatter, shouts.botCooldownMs(), now))
			{
				continue;
			}
			final double weight = LivingChatter.weight(bot.getTraits().sociability());
			if (weight > 0.0)
			{
				speakers.add(bot);
				weights.add(weight);
			}
		}
		final int chosen = LivingChatter.pick(weights.stream().mapToDouble(Double::doubleValue).toArray(), _host.random());
		if ((chosen < 0) || !FakePlayerChatManager.reserveSparePublicChat())
		{
			return;
		}
		final ColdBot bot = speakers.get(chosen);
		_worldChatAt = now;
		bot.getShouts().chatted(now); // now, so a slow brain answer cannot make it two lines
		askShout(bot, hot.get(bot.getId()), "", "", false, 0, 0, -1L, -1, -1, "", null);
	}

	boolean shoutReply(String speakerName, String text, boolean human, int depth)
	{
		if (!_chatter.enabled() || (speakerName == null) || (text == null) || text.isBlank())
		{
			return false;
		}
		if (!human && ((depth >= FakePlayersConfig.FAKE_PLAYER_BOT_CHAT_CHAIN_DEPTH) || FakePlayerChatManager.lowContent(text)))
		{
			return false; // a thin line ("lol", "gg") never starts a bot thread
		}
		final Map<Long, Player> hot = PhantomManager.getInstance().livingPopulationPhantoms();
		final long sim = LivingClock.now();
		// A player who names a living clan ("BloodRaven ganked me") is answered by a member of that clan, in the clan's
		// temperament (FPC-420); when none of its members is on, anyone answers as usual.
		final int namedClan = human ? namedLivingClan(text, hot, sim) : -1;
		// A player asking for someone to group with ("any level 21 around?") is answered by a bot that fits: within a few
		// levels of the level asked (or of the player's own) and free to group; it offers itself and takes the player's
		// invite. With none that fits, anyone answers and says it does not fit.
		final int asked = (human && (namedClan <= 0)) ? LivingChatter.groupAsk(text) : -1;
		final Player asker = (asked >= 0) ? World.getInstance().getPlayer(speakerName) : null;
		final int wanted = (asked > 0) ? asked : ((asked == 0) && (asker != null)) ? asker.getLevel() : -1;
		boolean anyFits = false;
		if (wanted > 0)
		{
			for (ColdBot bot : _host.bots())
			{
				if (canSpeak(bot, hot.get(bot.getId()), sim) && !bot.getName().equalsIgnoreCase(speakerName) && fitsGroup(bot, hot.get(bot.getId()), wanted))
				{
					anyFits = true;
					break;
				}
			}
		}
		final int groupFit = (wanted <= 0) ? -1 : anyFits ? 1 : 0;
		// A player looking for a clan ("any clan recruiting?", "lf clan", FPC-426) is answered by a member of a living clan that would take them.
		final Set<Integer> takers = new HashSet<>();
		int clanFit = -1;
		final LivingClans livingClans = _host.clans();
		if (human && (namedClan <= 0) && (asked < 0) && LivingChatter.clanAsk(text) && (livingClans != null))
		{
			final Player seeker = World.getInstance().getPlayer(speakerName);
			if (seeker != null)
			{
				takers.addAll(livingClans.wouldTake(seeker));
			}
			takers.removeIf(clanId -> _host.bots().stream().noneMatch(bot -> (bot.getClanId() == clanId) && canSpeak(bot, hot.get(bot.getId()), sim) && (LivingChatter.replyWeight(bot.getTraits().sociability()) > 0.0)));
			clanFit = takers.isEmpty() ? 0 : 1;
		}
		// Raids, places and spots (FPC-427): the bot that knows answers, or anyone with the real facts.
		final WorldAsk worldAsk = (human && (namedClan <= 0) && (asked < 0) && (clanFit < 0)) ? worldAsk(text, speakerName, hot, sim) : null;
		final List<ColdBot> speakers = new ArrayList<>();
		final List<Double> weights = new ArrayList<>();
		for (ColdBot bot : _host.bots())
		{
			if (!canSpeak(bot, hot.get(bot.getId()), sim) || bot.getName().equalsIgnoreCase(speakerName) || ((namedClan > 0) && (bot.getClanId() != namedClan)))
			{
				continue;
			}
			if ((groupFit == 1) && !fitsGroup(bot, hot.get(bot.getId()), wanted))
			{
				continue;
			}
			if ((clanFit == 1) && !takers.contains((int) bot.getClanId()))
			{
				continue;
			}
			if ((worldAsk != null) && (worldAsk.speakers() != null) && !worldAsk.speakers().contains(bot.getId()))
			{
				continue;
			}
			final int sociability = bot.getTraits().sociability();
			final double weight = human ? LivingChatter.replyWeight(sociability) : LivingChatter.weight(sociability);
			if ((weight > 0.0) && (human || (_host.random().nextInt(100) < FakePlayersConfig.FAKE_PLAYER_BOT_CHAT_REPLY_CHANCE)))
			{
				speakers.add(bot);
				weights.add(weight);
			}
		}
		final int chosen = LivingChatter.pick(weights.stream().mapToDouble(Double::doubleValue).toArray(), _host.random());
		if ((chosen < 0) || !(human ? FakePlayerChatManager.reservePublicChat() : FakePlayerChatManager.reserveSparePublicChat()))
		{
			return false;
		}
		final long slotMinute = FakePlayerChatManager.publicChatMinute();
		final ColdBot bot = speakers.get(chosen);
		askShout(bot, hot.get(bot.getId()), speakerName, text, human, depth, (namedClan > 0) ? namedClan : 0, slotMinute, groupFit, clanFit, (worldAsk == null) ? "" : worldAsk.memory().apply(bot), (worldAsk == null) ? null : worldAsk.fallback());
		return true;
	}

	WorldAsk worldAsk(String text, String speakerName, Map<Long, Player> hot, long sim)
	{
		final WorldAsk castle = castleAsk(text, hot, sim);
		if (castle != null)
		{
			return castle;
		}
		final RaidDirector raids = _host.raids();
		if (raids != null)
		{
			final Map<Integer, String> bosses = new HashMap<>();
			for (RaidDirector.BossInfo boss : raids.bosses())
			{
				bosses.put(boss.id(), boss.name());
			}
			final int bossId = LivingChatter.raidAsk(text, bosses);
			if (bossId >= 0)
			{
				for (RaidDirector.RaidNews news : raids.news())
				{
					if ((bossId == 0) || (news.bossId() == bossId))
					{
						final Set<Long> members = new HashSet<>();
						for (long id : news.members())
						{
							final ColdBot member = _host.botById(id);
							if ((member != null) && canSpeak(member, hot.get(id), sim))
							{
								members.add(id);
							}
						}
						if (!members.isEmpty())
						{
							final String boss = news.boss();
							return new WorldAsk(members, bot -> ",\"raid\":" + Relationships.quote("going") + ",\"boss\":" + Relationships.quote(boss), "yeah we're heading to " + boss + " rn");
						}
					}
				}
				String status = "";
				if (bossId > 0)
				{
					final org.l2jmobius.gameserver.model.actor.enums.npc.RaidBossStatus state = org.l2jmobius.gameserver.managers.RaidBossSpawnManager.getInstance().getRaidBossStatusId(bossId);
					status = (state == org.l2jmobius.gameserver.model.actor.enums.npc.RaidBossStatus.ALIVE) ? "up" : (state == org.l2jmobius.gameserver.model.actor.enums.npc.RaidBossStatus.DEAD) ? "dead" : "";
				}
				final String fields = ",\"raid\":" + Relationships.quote("none") + ((bossId > 0) ? (",\"boss\":" + Relationships.quote(bosses.get(bossId))) : "") + (status.isEmpty() ? "" : (",\"bossState\":" + Relationships.quote(status)));
				final String bossName = (bossId > 0) ? bosses.get(bossId) : null;
				final String plain = "no " + ((bossName != null) ? (bossName + " ") : "raid ") + "group going that i know of" + ("up".equals(status) ? ", its up tho" : "dead".equals(status) ? ", its dead atm" : "");
				return new WorldAsk(null, bot -> fields, plain);
			}
		}
		final Map<String, Set<Long>> at = new HashMap<>(); // place -> the bots there
		for (ColdBot bot : _host.bots())
		{
			final Player live = hot.get(bot.getId());
			if (!canSpeak(bot, live, sim))
			{
				continue;
			}
			if ((live == null) && (bot.getZone() != null) && ColdLife.isHunting(bot.getActivity()))
			{
				at.computeIfAbsent(_host.ground(bot.getZone()), k -> new HashSet<>()).add(bot.getId());
			}
			else if ((live == null) && (bot.getTown() != null) && ColdLife.IN_TOWN.equals(bot.getActivity()))
			{
				at.computeIfAbsent(bot.getTown(), k -> new HashSet<>()).add(bot.getId());
			}
			else if (live != null)
			{
				final String near = FakePlayerChatManager.nearestLocation(live).replaceFirst("^(?:in|near)\\s+", "");
				at.computeIfAbsent(near, k -> new HashSet<>()).add(bot.getId());
			}
		}
		final String place = LivingChatter.placeAsk(text, at.keySet());
		if (place != null)
		{
			return new WorldAsk(at.get(place), bot -> ",\"here\":" + Relationships.quote(place), "im at " + place + " rn");
		}
		final int spotLevel = LivingChatter.spotAsk(text);
		if (spotLevel >= 0)
		{
			final Player asker = World.getInstance().getPlayer(speakerName);
			final int level = (spotLevel > 0) ? spotLevel : (asker != null) ? asker.getLevel() : 0;
			if (level <= 0)
			{
				return null;
			}
			final Map<String, Integer> zones = new HashMap<>();
			for (ColdBot bot : _host.bots())
			{
				if ((bot.getZone() != null) && ColdLife.isHunting(bot.getActivity()) && (Math.abs(bot.getLevel() - level) <= LivingChatter.GROUP_LEVEL_FIT))
				{
					zones.merge(_host.ground(bot.getZone()), 1, Integer::sum);
				}
			}
			final List<String> top = zones.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(3).map(Map.Entry::getKey).toList();
			if (top.isEmpty())
			{
				return null;
			}
			final StringBuilder fields = new StringBuilder(",\"spotLevel\":").append(level).append(",\"spots\":[");
			for (int i = 0; i < top.size(); i++)
			{
				fields.append((i == 0) ? "" : ",").append(Relationships.quote(top.get(i)));
			}
			final String json = fields.append(']').toString();
			final String plain = "ppl around " + level + " are at " + String.join(" or ", top.subList(0, Math.min(2, top.size()))) + " rn";
			return new WorldAsk(null, bot -> json, plain);
		}
		return null;
	}

	WorldAsk castleAsk(String text, Map<Long, Player> hot, long sim)
	{
		final Map<Integer, String> names = new HashMap<>();
		for (org.l2jmobius.gameserver.model.siege.Castle castle : org.l2jmobius.gameserver.managers.CastleManager.getInstance().getCastles())
		{
			names.put(castle.getResidenceId(), castle.getName());
		}
		final LivingChatter.CastleAsk ask = LivingChatter.castleAsk(text, names);
		if (ask == null)
		{
			return null;
		}
		final long now = System.currentTimeMillis();
		final List<org.l2jmobius.gameserver.model.siege.Castle> asked = new ArrayList<>();
		for (org.l2jmobius.gameserver.model.siege.Castle castle : org.l2jmobius.gameserver.managers.CastleManager.getInstance().getCastles())
		{
			if ((ask.castleId() > 0) ? (castle.getResidenceId() == ask.castleId()) : (siegeDay(castle, now) != null))
			{
				asked.add(castle);
			}
		}
		if ((ask.castleId() == 0) && asked.isEmpty())
		{
			return new WorldAsk(null, bot -> ",\"castleAsk\":" + Relationships.quote("siege") + ",\"sieges\":[]", "no sieges this week");
		}
		final LivingClans clans = _host.clans();
		final Map<Integer, String> roles = new HashMap<>(); // living clan id -> its part ("owner", "attacker", "defender") and castle
		String plain;
		final StringBuilder facts = new StringBuilder(",\"castleAsk\":").append(Relationships.quote(ask.siege() ? "siege" : "owner"));
		if (ask.castleId() > 0)
		{
			final org.l2jmobius.gameserver.model.siege.Castle castle = asked.get(0);
			final Clan owner = ClanTable.getInstance().getClan(castle.getOwnerId());
			plain = (owner != null) ? (owner.getName() + " holds " + castle.getName()) : ("nobody holds " + castle.getName() + " rn");
			facts.append(",\"castle\":").append(Relationships.quote(castle.getName())).append(",\"castleOwner\":").append(Relationships.quote((owner != null) ? owner.getName() : ""));
			if (ask.siege())
			{
				final String day = siegeDay(castle, now);
				final List<String> attackerNames = new ArrayList<>();
				facts.append(",\"siegeDay\":").append(Relationships.quote((day != null) ? day : "")).append(",\"attackers\":[");
				int listed = 0;
				for (org.l2jmobius.gameserver.model.siege.SiegeClan attacker : (castle.getSiege() == null) ? java.util.List.<org.l2jmobius.gameserver.model.siege.SiegeClan>of() : castle.getSiege().getAttackerClans())
				{
					final Clan clan = ClanTable.getInstance().getClan(attacker.getClanId());
					if ((clan != null) && (listed < 4))
					{
						facts.append((listed++ == 0) ? "" : ",").append(Relationships.quote(clan.getName()));
						attackerNames.add(clan.getName());
					}
				}
				facts.append(']');
				plain = ((day == null) ? ("no " + castle.getName() + " siege this week") : "now".equals(day) ? (castle.getName() + " siege is on rn") : (castle.getName() + " siege is " + day)) + (attackerNames.isEmpty() ? "" : (", " + String.join(", ", attackerNames.subList(0, Math.min(2, attackerNames.size()))) + ((attackerNames.size() > 2) ? (" and " + (attackerNames.size() - 2) + " more") : "") + " signed up"));
			}
		}
		else
		{
			final List<String> coming = new ArrayList<>();
			for (org.l2jmobius.gameserver.model.siege.Castle castle : asked)
			{
				coming.add(castle.getName() + " " + siegeDay(castle, now));
			}
			plain = "sieges this week: " + String.join(", ", coming.subList(0, Math.min(3, coming.size()))) + ((coming.size() > 3) ? (" and " + (coming.size() - 3) + " more") : "");
			facts.append(",\"sieges\":[");
			for (int i = 0; i < asked.size(); i++)
			{
				facts.append((i == 0) ? "" : ",").append(Relationships.quote(asked.get(i).getName() + " " + siegeDay(asked.get(i), now)));
			}
			facts.append(']');
		}
		for (org.l2jmobius.gameserver.model.siege.Castle castle : asked)
		{
			if (castle.getOwnerId() > 0)
			{
				roles.put(castle.getOwnerId(), "owner:" + castle.getName());
			}
			if (ask.siege() && (castle.getSiege() != null))
			{
				for (org.l2jmobius.gameserver.model.siege.SiegeClan attacker : castle.getSiege().getAttackerClans())
				{
					roles.putIfAbsent(attacker.getClanId(), "attacker:" + castle.getName());
				}
				for (org.l2jmobius.gameserver.model.siege.SiegeClan defender : castle.getSiege().getDefenderClans())
				{
					roles.putIfAbsent(defender.getClanId(), "defender:" + castle.getName());
				}
			}
		}
		if (clans != null)
		{
			roles.keySet().removeIf(clanId -> clans.stance(clanId) == null);
		}
		else
		{
			roles.clear();
		}
		final Set<Long> members = new HashSet<>();
		for (ColdBot bot : _host.bots())
		{
			if (roles.containsKey((int) bot.getClanId()) && canSpeak(bot, hot.get(bot.getId()), sim))
			{
				members.add(bot.getId());
			}
		}
		final String shared = facts.toString();
		final String said = plain;
		return new WorldAsk(members.isEmpty() ? null : members, bot ->
		{
			final String role = roles.get((int) bot.getClanId());
			if (role == null)
			{
				return shared;
			}
			final ClanRules.Stance stance = clans.stance((int) bot.getClanId());
			final int colon = role.indexOf(':');
			return shared + ",\"castleRole\":" + Relationships.quote(role.substring(0, colon)) + ",\"roleCastle\":" + Relationships.quote(role.substring(colon + 1)) + ((stance != null) ? (",\"castleStance\":" + Relationships.quote(stance.name().toLowerCase())) : "");
		}, said);
	}

	static String siegeDay(org.l2jmobius.gameserver.model.siege.Castle castle, long now)
	{
		final org.l2jmobius.gameserver.model.siege.Siege siege = castle.getSiege();
		if (siege == null)
		{
			return null;
		}
		if (siege.isInProgress())
		{
			return "now";
		}
		final java.util.Calendar date = siege.getSiegeDate();
		if ((date == null) || (date.getTimeInMillis() <= now) || ((date.getTimeInMillis() - now) > (7L * 24 * 60 * 60 * 1000)))
		{
			return null;
		}
		return date.getDisplayName(java.util.Calendar.DAY_OF_WEEK, java.util.Calendar.LONG, java.util.Locale.ENGLISH) + String.format(java.util.Locale.ROOT, " %02d:%02d", date.get(java.util.Calendar.HOUR_OF_DAY), date.get(java.util.Calendar.MINUTE));
	}

	boolean fitsGroup(ColdBot bot, Player live, int wanted)
	{
		final int level = (live != null) ? live.getLevel() : bot.getLevel();
		if (Math.abs(level - wanted) > LivingChatter.GROUP_LEVEL_FIT)
		{
			return false;
		}
		if (live != null)
		{
			return !live.isInParty() && !live.isInOlympiadMode();
		}
		final LivingClans clans = _host.clans();
		return (bot.getParty() == 0L) && ColdLife.isHunting(bot.getActivity()) && ((clans == null) || !clans.onQuest(bot.getId()));
	}

	int namedLivingClan(String text, Map<Long, Player> hot, long sim)
	{
		final LivingClans clans = _host.clans();
		if (clans == null)
		{
			return -1;
		}
		final Map<Integer, String> names = new HashMap<>();
		for (int clanId : clans.livingClanIds())
		{
			final Clan clan = ClanTable.getInstance().getClan(clanId);
			if (clan != null)
			{
				names.put(clanId, clan.getName());
			}
		}
		final int clanId = LivingChatter.namedClan(text, names);
		if (clanId <= 0)
		{
			return -1;
		}
		for (ColdBot bot : _host.bots())
		{
			if ((bot.getClanId() == clanId) && canSpeak(bot, hot.get(bot.getId()), sim) && (LivingChatter.replyWeight(bot.getTraits().sociability()) > 0.0))
			{
				return clanId;
			}
		}
		return -1;
	}

	static String credibility(LivingClans clans, int clanId, Player speaker, String heard)
	{
		final ClanGrudges grudges = clans.book().grudges();
		final ClanGrudges.Settings rules = ClanGrudges.settings();
		final ClanGrudges.Temper temper = rules.temper(clans.stance(clanId));
		final long now = LivingClock.now(); // grudge stamps are on the living clock
		final long lieMs = (long) (rules.lieDays() * ClanGrudges.DAY_MS);
		final boolean liar = grudges.lies(clanId, speaker.getObjectId(), now, lieMs) >= rules.liarAt();
		final StringBuilder fields = new StringBuilder();
		if (ClanGrudges.accusesOfKilling(heard))
		{
			final long since = now - (long) (rules.deedDays() * ClanGrudges.DAY_MS);
			final String verdict = ClanGrudges.judge(grudges.happened(clanId, speaker.getObjectId(), ClanGrudges.Deed.KILLED_PLAYER, since), grudges.met(clanId, speaker.getObjectId(), since));
			if ("false".equals(verdict))
			{
				grudges.lied(clanId, speaker.getObjectId(), now, lieMs); // only with no contact at all on record
			}
			fields.append(",\"accusation\":").append(Relationships.quote(verdict));
		}
		if (liar)
		{
			fields.append(",\"liar\":true");
		}
		final String feeling = ClanGrudges.feeling(grudges.towardPlayer(clanId, speaker.getObjectId(), temper, now));
		if (!feeling.isEmpty())
		{
			fields.append(",\"feel\":").append(Relationships.quote(feeling));
		}
		return fields.toString();
	}

	static String clanTalk(LivingClans clans, ColdBot bot)
	{
		final int clanId = (int) bot.getClanId();
		if ((clans == null) || (clanId <= 0) || !clans.isLivingClan(clanId))
		{
			return "";
		}
		final Clan clan = ClanTable.getInstance().getClan(clanId);
		if (clan == null)
		{
			return "";
		}
		final StringBuilder fields = new StringBuilder(",\"ownClan\":").append(Relationships.quote(clan.getName()));
		for (int enemyId : clan.getWarList())
		{
			final Clan enemy = ClanTable.getInstance().getClan(enemyId);
			if (enemy != null)
			{
				return fields.append(",\"war\":").append(Relationships.quote(enemy.getName())).toString();
			}
		}
		final ClanGrudges.Temper temper = ClanGrudges.settings().temper(clans.stance(clanId));
		final Clan rival = ClanTable.getInstance().getClan(clans.book().grudges().rival(clanId, temper, LivingClock.now(), 30.0));
		return (rival == null) ? "" : fields.append(",\"rival\":").append(Relationships.quote(rival.getName())).toString();
	}

	static boolean canSpeak(ColdBot bot, Player live, long sim)
	{
		if ((bot.getId() <= 0L) || (bot.getName() == null) || ColdLife.DEAD.equals(bot.getActivity()) || ColdLife.loggedOff(bot, sim) || ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()))
		{
			return false;
		}
		return (live == null) || (!live.isDead() && live.isOnline());
	}

	void askShout(ColdBot bot, Player live, String speakerName, String heard, boolean human, int depth, int namedClan, long slotMinute, int groupFit, int clanFit, String worldFacts, String worldFallback)
	{
		final int level = (live != null) ? live.getLevel() : bot.getLevel();
		final int classId = (live != null) ? live.getPlayerClass().getId() : bot.getClassId();
		final PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
		final String location = (live != null) ? FakePlayerChatManager.nearestLocation(live) : FakePlayerChatManager.nearestLocation(bot.getX(), bot.getY());
		final String activity = LivingChat.activity(bot.getActivity(), _host.ground(bot.getZone()), bot.getTown());
		final boolean own = heard.isEmpty();
		final LivingLines lines = LivingLines.get();
		final Map<String, String> blanks = chatBlanks(bot, level, playerClass);
		final String situation = LivingLines.chatSituation(bot.getActivity());
		// Who plays the bot, and for its own lines a few prewritten ones in its style to copy the tone from (FPC-416).
		final StringBuilder memory = new StringBuilder("{\"profile\":").append(Relationships.quote(lines.profile(bot.getId(), bot.getTraits(), classId)));
		if (own)
		{
			memory.append(",\"examples\":[");
			final List<String> examples = lines.examples(situation, bot.getTraits(), blanks, 3, _host.random());
			for (int i = 0; i < examples.size(); i++)
			{
				memory.append((i == 0) ? "" : ",").append(Relationships.quote(examples.get(i)));
			}
			memory.append(']');
		}
		final LivingClans clans = _host.clans();
		final ClanRules.Stance stance = ((namedClan > 0) && (clans != null)) ? clans.stance(namedClan) : null;
		final Clan named = (stance != null) ? ClanTable.getInstance().getClan(namedClan) : null;
		if (named != null)
		{
			// The player talks about the bot's own clan: its name and temperament (the stance it rolled when founded).
			memory.append(",\"clan\":").append(Relationships.quote(named.getName())).append(",\"stance\":").append(Relationships.quote(stance.name().toLowerCase()));
			final Player speaker = human ? World.getInstance().getPlayer(speakerName) : null;
			if (speaker != null)
			{
				memory.append(credibility(clans, namedClan, speaker, heard));
			}
		}
		memory.append(clanTalk(clans, bot));
		if (groupFit >= 0)
		{
			memory.append(",\"group\":").append(Relationships.quote((groupFit == 1) ? "fit" : "nofit"));
		}
		memory.append(worldFacts);
		if (clanFit >= 0)
		{
			final Clan offered = (clanFit == 1) ? ClanTable.getInstance().getClan((int) bot.getClanId()) : null;
			memory.append(",\"clanAsk\":").append(Relationships.quote((offered != null) ? "fit" : "nofit"));
			if (offered != null)
			{
				memory.append(",\"recruitClan\":").append(Relationships.quote(offered.getName()));
			}
		}
		memory.append('}');
		FakePlayerChatManager.getInstance().askLivingShout(bot.getName(), level, displayName(playerClass), displayName(bot.getRace()), location, activity, speakerName, heard, human, memory.toString(), line ->
		{
			String checked = LivingChatter.accept(line, level, own ? null : heard);
			if ((checked != null) && !own && FakePlayerChatParsing.promisesToCome(checked))
			{
				// "omw", "meet u at wh" or "sending inv" in shout (FPC-435): nothing moves a bot but a party, so it does not promise one.
				checked = null;
			}
			if ((checked != null) && ((groupFit == 1) || (clanFit == 1)) && LivingChatter.declines(checked))
			{
				// Java decided this bot offers itself (or its clan): a brain line with any no in it gives way to the plain offer, so what the player
				// reads and the open invite window always agree.
				checked = null;
			}
			if (checked != null)
			{
				if (groupFit == 1)
				{
					FakePlayerChatManager.openLivingParty(bot.getName()); // it offered itself: the player's invite is taken, as after its own LFP shout
					_host.offeredInShout(bot, speakerName, human);
				}
				if ((clanFit == 1) && (bot.getClanId() != 0L))
				{
					bot.getShouts().shouted(LivingShouts.Kind.RECRUIT, System.currentTimeMillis()); // it offered its clan: "can I join?" whispered to it goes to the leader
				}
				sayInShout(bot, checked, own, speakerName, depth);
				return;
			}
			// The brain is off or dropped its line, but Java knows the answer (FPC-432): say it plainly, so the player is answered
			// whatever the town fakes' public chat switch says.
			final String plainAnswer = (!own && human && (depth == 0)) ? LivingChatter.accept(plainAnswer(bot, level, playerClass, groupFit, clanFit, worldFallback, heard), level, heard) : null; // the same checks as a brain line
			if (plainAnswer != null)
			{
				if (groupFit == 1)
				{
					FakePlayerChatManager.openLivingParty(bot.getName());
					_host.offeredInShout(bot, speakerName, human);
				}
				if ((clanFit == 1) && (bot.getClanId() != 0L))
				{
					bot.getShouts().shouted(LivingShouts.Kind.RECRUIT, System.currentTimeMillis());
				}
				ThreadPool.schedule(() -> sayInShout(bot, plainAnswer, false, speakerName, depth), (line == null) ? FakePlayerChatManager.typingDelayMillis(plainAnswer) : 0L);
				return;
			}
			if (!own)
			{
				// A prewritten line cannot answer what someone said. The slot goes back (in the same minute), and a real player's shout goes to the
				// town fakes, who answer when their public chat is on, so it is not left unanswered because a living bot was picked.
				FakePlayerChatManager.refundPublicChat(slotMinute);
				if (human && (depth == 0))
				{
					FakePlayerChatManager.getInstance().townFakesAnswerShout(speakerName, heard);
				}
				return;
			}
			// The brain is off or its line was dropped: a prewritten line about what the bot is doing, now and then a
			// general one or a bit of real life, said after a typing pause.
			final int roll = _host.random().nextInt(12);
			String text = (roll == 0) ? lines.pick("irl.misc", bot.getTraits(), blanks, _host.random(), System.currentTimeMillis()) : null;
			if (text == null)
			{
				text = lines.pick((roll <= 3) ? "chat.general" : situation, bot.getTraits(), blanks, _host.random(), System.currentTimeMillis());
			}
			if (text == null)
			{
				text = lines.pick("chat.general", bot.getTraits(), blanks, _host.random(), System.currentTimeMillis());
			}
			if (text != null)
			{
				final String said = text;
				ThreadPool.schedule(() -> sayInShout(bot, said, true, speakerName, depth), (line == null) ? FakePlayerChatManager.typingDelayMillis(said) : 0L);
			}
		});
	}

	void presenceTick(Map<Long, Player> hot, long now, long sim)
	{
		if (!_chatter.enabled())
		{
			return;
		}
		final LivingLines lines = LivingLines.get();
		for (ColdBot bot : _host.bots())
		{
			if ((bot.getId() <= 0L) || (bot.getName() == null))
			{
				continue;
			}
			final long id = bot.getId();
			final LivingChatter.Presence presence = ColdLife.loggedOff(bot, sim) ? LivingChatter.Presence.OFF : ColdLife.AFK.equals(bot.getActivity()) ? LivingChatter.Presence.AFK : LivingChatter.Presence.ON;
			final LivingChatter.Presence before = _presence.put(id, presence);
			final int afkPasses = (presence == LivingChatter.Presence.AFK) ? _afkPasses.merge(id, 1, Integer::sum) : 0;
			if (presence != LivingChatter.Presence.AFK)
			{
				_afkPasses.remove(id);
			}
			final boolean saidAfk = (presence == LivingChatter.Presence.ON) ? _saidAfk.remove(id) : _saidAfk.contains(id);
			if (presence == LivingChatter.Presence.OFF)
			{
				_saidAfk.remove(id);
			}
			final String situation = LivingChatter.presenceLine(before, presence, afkPasses, saidAfk);
			if ((situation == null) || (bot.getClanId() == 0L))
			{
				continue;
			}
			final int chance = situation.equals("irl.leave") ? 60 : situation.equals("irl.arrive") ? 30 : situation.equals("irl.afk") ? 40 : 70;
			if (_host.random().nextInt(100) >= chance)
			{
				continue;
			}
			final String text = lines.pick(situation, bot.getTraits(), Map.of(), _host.random(), now);
			if ((text != null) && sayInClan(bot, hot.get(id), text, now))
			{
				if (situation.equals("irl.afk"))
				{
					_saidAfk.add(id);
				}
				bot.getDecisions().add(sim, null, "Said in clan chat: " + text);
			}
		}
	}

	void gossipTick(Map<Long, Player> hot, long now, long sim)
	{
		if (!_chatter.enabled() || ((now - _worldGossipAt) < GOSSIP_INTERVAL_MS))
		{
			return;
		}
		_worldGossipAt = now;
		final Map<Long, List<ColdBot>> byClan = new HashMap<>();
		for (ColdBot bot : _host.bots())
		{
			if ((bot.getClanId() != 0L) && canSpeak(bot, hot.get(bot.getId()), sim))
			{
				byClan.computeIfAbsent(bot.getClanId(), k -> new ArrayList<>()).add(bot);
			}
		}
		final List<ColdBot> tellers = new ArrayList<>();
		for (List<ColdBot> members : byClan.values())
		{
			if (members.size() >= 2)
			{
				tellers.addAll(members);
			}
		}
		Collections.shuffle(tellers, _host.random());
		for (ColdBot teller : tellers)
		{
			for (Relationships.Relation relation : teller.getRelationships().all())
			{
				final String kind = Relationships.gossipKind(relation);
				if ((kind == null) || (relation.name() == null))
				{
					continue;
				}
				final List<ColdBot> listeners = new ArrayList<>(byClan.get(teller.getClanId()));
				listeners.remove(teller);
				Collections.shuffle(listeners, _host.random());
				for (ColdBot listener : listeners)
				{
					final Relationships.Relation known = listener.getRelationships().get(relation.charId(), now);
					if (((known != null) && (known.heard() > 0)) || !listener.getRelationships().heard(relation.charId(), relation.name(), kind, teller.getName(), relation.resentment(), relation.trust(), now))
					{
						continue; // it heard already, or has no room for a stranger
					}
					teller.getDecisions().add(sim, null, "Told " + listener.getName() + " about " + relation.name() + " (" + kind + ")");
					listener.getDecisions().add(sim, null, teller.getName() + " told me about " + relation.name() + " (" + kind + ")");
					final Clan clan = ClanTable.getInstance().getClan((int) teller.getClanId());
					if ((clan != null) && (clan.getClanMember(relation.name()) == null) && _host.random().nextBoolean())
					{
						final String line = LivingLines.get().pick("gossip." + kind, teller.getTraits(), Map.of("other", relation.name(), "zone", (teller.getZone() == null) ? "" : _host.ground(teller.getZone())), _host.random(), now);
						if (line != null)
						{
							sayInClan(teller, hot.get(teller.getId()), line, now);
						}
					}
					return;
				}
			}
		}
	}

	boolean sayInClan(ColdBot bot, Player live, String text, long now)
	{
		final Clan clan = ClanTable.getInstance().getClan((int) bot.getClanId());
		if (clan == null)
		{
			return false;
		}
		final List<Player> humans = new ArrayList<>();
		for (Player member : clan.getOnlineMembers(0))
		{
			if (isHuman(member))
			{
				humans.add(member);
			}
		}
		final Long last = _clanChatAt.get(clan.getId());
		if (humans.isEmpty() || ((last != null) && ((now - last) < CLAN_CHAT_GAP_MS)))
		{
			return false;
		}
		_clanChatAt.put(clan.getId(), now);
		final CreatureSay packet = new CreatureSay(live, ChatType.CLAN, bot.getName(), text);
		for (Player human : humans)
		{
			human.sendPacket(packet);
		}
		return true;
	}

	/**
	 * A clan mate's answer to a real player in clan chat (FPC-761): said at once to the real members online, with no wait after the clan's last
	 * line, and the clan's own chatter waits after it as after any clan line.
	 */
	void answerInClan(ColdBot bot, Player live, String text)
	{
		final Clan clan = ClanTable.getInstance().getClan((int) bot.getClanId());
		if (clan == null)
		{
			return;
		}
		final CreatureSay packet = new CreatureSay(live, ChatType.CLAN, bot.getName(), text);
		for (Player member : clan.getOnlineMembers(0))
		{
			if (isHuman(member))
			{
				member.sendPacket(packet);
			}
		}
		_clanChatAt.put(clan.getId(), System.currentTimeMillis());
	}

	Map<String, String> chatBlanks(ColdBot bot, int level, PlayerClass playerClass)
	{
		final Map<String, String> blanks = new HashMap<>();
		blanks.put("level", Integer.toString(level));
		blanks.put("class", (playerClass == null) ? "" : displayName(playerClass));
		blanks.put("race", displayName(bot.getRace()));
		blanks.put("zone", (bot.getZone() == null) ? "" : _host.ground(bot.getZone()));
		blanks.put("town", (bot.getTown() == null) ? "" : bot.getTown());
		final Clan clan = (bot.getClanId() != 0L) ? ClanTable.getInstance().getClan((int) bot.getClanId()) : null;
		blanks.put("clan", (clan == null) ? "" : clan.getName());
		return blanks;
	}

	static String plainAnswer(ColdBot bot, int level, PlayerClass playerClass, int groupFit, int clanFit, String worldFallback, String heard)
	{
		if (groupFit == 0)
		{
			final int wanted = LivingChatter.groupAsk(heard); // no living bot fits: say so rather than leave the player unanswered
			return (wanted > 0) ? ("dont think anyone around " + wanted + " is free rn") : "dont think anyone is free for a party rn";
		}
		if (clanFit == 0)
		{
			return "dont know a clan with room for u rn";
		}
		if (groupFit == 1)
		{
			return "lvl " + level + " " + displayName(playerClass).toLowerCase(java.util.Locale.ROOT) + " here, inv me";
		}
		if (clanFit == 1)
		{
			final Clan clan = ClanTable.getInstance().getClan((int) bot.getClanId());
			return (clan == null) ? null : (clan.getName() + " has room, whisper me if u want in");
		}
		return worldFallback;
	}

	void sayInShout(ColdBot bot, String text, boolean own, String speakerName, int depth)
	{
		final Player speaker = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		if (!canSpeak(bot, speaker, LivingClock.now()))
		{
			return;
		}
		final CreatureSay packet = new CreatureSay(speaker, ChatType.SHOUT, bot.getName(), text);
		for (Player player : World.getInstance().getPlayers())
		{
			if ((player != null) && player.isOnline() && (player.getClient() != null) && !player.isBuddyBot())
			{
				player.sendPacket(packet);
			}
		}
		bot.getDecisions().add(LivingClock.now(), null, (own ? "Chatted in shout: " : ("Answered " + speakerName + " in shout: ")) + text);
		_host.shoutReply(bot.getName(), text, false, depth + 1); // a short "np" to a player does not start a bot thread (lowContent)
	}

	void handlePartyChat(Player sender, String text)
	{
		final LivingClans clans = _host.clans();
		if ((clans == null) || (sender == null) || (sender.getParty() == null) || !LivingChat.asksToJoinClan(text))
		{
			return;
		}
		final Map<Long, Player> hot = PhantomManager.getInstance().livingPopulationPhantoms();
		final List<org.l2jmobius.gameserver.model.clan.Clan> found = new ArrayList<>();
		for (Map.Entry<Long, Player> entry : hot.entrySet())
		{
			if (!sender.getParty().containsPlayer(entry.getValue()))
			{
				continue;
			}
			final ColdBot bot = _host.botById(entry.getKey());
			final org.l2jmobius.gameserver.model.clan.Clan clan = ((bot == null) || (bot.getClanId() == 0L) || !clans.isLivingClan((int) bot.getClanId())) ? null : org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan((int) bot.getClanId());
			if ((clan != null) && !found.contains(clan))
			{
				found.add(clan);
			}
		}
		if (found.isEmpty())
		{
			return;
		}
		org.l2jmobius.gameserver.model.clan.Clan chosen = (found.size() == 1) ? found.get(0) : null;
		final String lower = text.toLowerCase(java.util.Locale.ROOT);
		for (org.l2jmobius.gameserver.model.clan.Clan clan : found)
		{
			if (lower.contains(clan.getName().toLowerCase(java.util.Locale.ROOT)))
			{
				chosen = clan;
				break;
			}
		}
		if (chosen == null) // bots of several living clans in the party and none named: ask instead of guessing
		{
			final List<String> names = new ArrayList<>();
			for (org.l2jmobius.gameserver.model.clan.Clan clan : found)
			{
				names.add(clan.getName());
			}
			names.sort(String.CASE_INSENSITIVE_ORDER);
			sender.sendMessage("Your party has members of several clans: " + String.join(", ", names) + ". Say the clan's name, or use .clanjoin <clan name>.");
			return;
		}
		_host.requestClanJoin(sender, chosen.getName());
	}

	boolean handleWhisper(Player sender, String name, String text)
	{
		if ((_host.executor() == null) || (sender == null) || (name == null) || !FakePlayersConfig.FAKE_PLAYER_CHAT)
		{
			return false; // only FakePlayerChat decides: EnableFakePlayers is the town fake switch, and with it off a whisper fell to "offline mode" (FPC-669)
		}
		final ColdBot bot = _host.botNamed(name);
		if (bot == null)
		{
			return false;
		}
		if (_host.handleRequestCommand(sender, bot, text))
		{
			return true; // a command for a gear crafter's trade (any of them since FPC-636): it answered it
		}
		final String wear = LivingGifts.wearOnRequest() ? LivingGifts.wearRequest(text) : null;
		if (wear != null)
		{
			// FPC-687: "wear it" / "equip <item>": the live bot puts on armor or jewelry it was given at its next step and answers then
			sender.sendPacket(new CreatureSay(sender, ChatType.WHISPER, "->" + bot.getName(), text));
			final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
			if (live == null)
			{
				whisper(sender, bot.getName(), "I'm not around you right now. Ask me again when we're together.");
			}
			else
			{
				LivingGifts.ask(live.getObjectId(), sender, wear);
			}
			return true;
		}
		if (LivingClanDesk.chatWhisper(sender, bot, text))
		{
			sender.sendPacket(new CreatureSay(sender, ChatType.WHISPER, "->" + bot.getName(), text));
			return true; // a clanless bot asked into the sender's clan, or their yes to its offer (FPC-760): it answers itself
		}
		final LivingClans clans = _host.clans();
		if ((clans != null) && (bot.getClanId() != 0L) && clans.isLivingClan((int) bot.getClanId()) && (LivingChat.asksToJoinClan(text) || (answersRecruiting(bot) && LivingChat.asksToJoin(text))))
		{
			final org.l2jmobius.gameserver.model.clan.Clan clan = org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan((int) bot.getClanId());
			if (clan != null)
			{
				sender.sendPacket(new CreatureSay(sender, ChatType.WHISPER, "->" + bot.getName(), text));
				_host.requestClanJoin(sender, clan.getName());
				return true; // its leader answers
			}
		}
		if ((_host.partyOfferFor(sender, bot) == null) && _host.tradeWhisper(sender, bot, text))
		{
			return true; // about its trade chat ad or a deal it offered (FPC-634)
		}
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		final int level = (live != null) ? live.getLevel() : bot.getLevel();
		final PlayerClass playerClass = PlayerClass.getPlayerClass((live != null) ? live.getPlayerClass().getId() : bot.getClassId());
		final String location = (live != null) ? FakePlayerChatManager.nearestLocation(live) : FakePlayerChatManager.nearestLocation(bot.getX(), bot.getY());
		final String activity = LivingChat.activity(bot.getActivity(), _host.ground(bot.getZone()), bot.getTown());
		sender.sendPacket(new CreatureSay(sender, ChatType.WHISPER, "->" + bot.getName(), text));
		if ((_host.partyOfferFor(sender, bot) == null) && _host.seatOnWhisper(sender, bot, text))
		{
			return true; // in a party of bots with a seat free: it offers the seat (FPC-776)
		}
		FakePlayerChatManager.getInstance().handleLivingWhisper(sender, bot.getName(), level, displayName(playerClass), displayName(bot.getRace()), location, activity, text, _host.partyOfferFor(sender, bot));
		return true;
	}

	void handleWhisperQuietly(Player sender, ColdBot bot, String text)
	{
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		final int level = (live != null) ? live.getLevel() : bot.getLevel();
		final PlayerClass playerClass = PlayerClass.getPlayerClass((live != null) ? live.getPlayerClass().getId() : bot.getClassId());
		final String location = (live != null) ? FakePlayerChatManager.nearestLocation(live) : FakePlayerChatManager.nearestLocation(bot.getX(), bot.getY());
		FakePlayerChatManager.getInstance().handleLivingWhisper(sender, bot.getName(), level, displayName(playerClass), displayName(bot.getRace()), location, LivingChat.activity(bot.getActivity(), _host.ground(bot.getZone()), bot.getTown()), text);
	}

	static boolean answersRecruiting(ColdBot bot)
	{
		final ShoutLog log = bot.getShouts();
		final long recruitAt = log.recruitAt();
		return (recruitAt > 0) && (recruitAt >= log.lfpAt()) && ((System.currentTimeMillis() - recruitAt) <= RECRUIT_ANSWER_MS);
	}

	static boolean resents(ColdBot bot, Player player)
	{
		return isHuman(player) && RelationRules.refuses(bot.getRelationships().memory(player.getObjectId(), System.currentTimeMillis()), RelationRules.settings());
	}

	static void whisper(Player player, String botName, String text)
	{
		if ((player != null) && player.isOnline())
		{
			player.sendPacket(new CreatureSay(null, ChatType.WHISPER, botName, text));
		}
	}

	static String displayName(Object value)
	{
		if (value == null)
		{
			return "";
		}
		final String raw = (value instanceof Enum<?> e) ? e.name() : value.toString().replaceAll("([a-z])([A-Z])", "$1_$2");
		final StringBuilder out = new StringBuilder();
		for (String word : raw.toLowerCase().split("_"))
		{
			if (!word.isEmpty())
			{
				out.append(out.isEmpty() ? "" : " ").append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
			}
		}
		return out.toString();
	}

	private record ShoutCandidate(ColdBot bot, Player live, LivingShouts.Facts facts, LivingShouts.Shout shout)
	{
	}
	private record WorldAsk(Set<Long> speakers, java.util.function.Function<ColdBot, String> memory, String fallback)
	{
	}
}
