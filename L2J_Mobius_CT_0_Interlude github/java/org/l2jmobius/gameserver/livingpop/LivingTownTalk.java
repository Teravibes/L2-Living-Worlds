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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.managers.FakePlayerChatManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;

/**
 * Town conversations (hot hunting 2.0 phase 4, FPC-718): two idle hot living bots standing near each other in town, with a real
 * player near enough to see it, now and then talk three lines in normal chat: an opener, an answer and a goodbye. The brain writes
 * each line when it is up; otherwise, or when it drops a line, the prewritten talk files in data/living/lines are used. The rules
 * are in {@link TownTalk}. What happened to each bot lately (a level up, a death, a good drop) is kept here in memory only: after a
 * restart the bots just make small talk until something new happens.
 */
final class LivingTownTalk
{
	private static final Logger LOGGER = Logger.getLogger(LivingTownTalk.class.getName());

	/** A talk that has not ended by then is let go (a slow brain, a bot that left). */
	private static final long TALK_MAX_MS = 120_000L;
	/** The pause between one line and the next, on top of the typing time. */
	private static final int PAUSE_MIN_MS = 1_500;
	private static final int PAUSE_MAX_MS = 4_000;

	private record Talk(long a, long b, String town, long startedAt)
	{
	}

	private final LivingPopulationSocial _social;
	private final LivingPopulationSocial.Host _host;
	private volatile TownTalk.Settings _settings = TownTalk.OFF;
	private final Map<Long, TownTalk.News> _news = new ConcurrentHashMap<>();
	private final Map<Long, Long> _botAt = new ConcurrentHashMap<>();
	private final Map<String, Long> _pairAt = new ConcurrentHashMap<>();
	private final Map<String, Long> _townAt = new ConcurrentHashMap<>();
	private final Map<String, Talk> _talks = new ConcurrentHashMap<>(); // by town: one talk at a time in a town
	private long _lastPass;

	LivingTownTalk(LivingPopulationSocial social, LivingPopulationSocial.Host host)
	{
		_social = social;
		_host = host;
	}

	void setSettings(TownTalk.Settings settings)
	{
		_settings = (settings == null) ? TownTalk.OFF : settings;
	}

	/** A hot bot picked up something worth telling someone about while hunting. */
	/** @return what happened to the bot lately (a level up, a drop, a death), also with town talk off: clan mates talk about it in clan chat */
	TownTalk.News news(long botId)
	{
		return _news.getOrDefault(botId, TownTalk.News.NONE);
	}

	void noteDrop(long botId, String item, long now)
	{
		if ((botId > 0L) && (item != null) && !item.isBlank())
		{
			_news.compute(botId, (id, old) -> ((old == null) ? TownTalk.News.NONE : old).dropped(item, now));
		}
	}

	/** One pass, on the shout pass: the bots' news, then maybe one talk per town. */
	void tick()
	{
		final long now = System.currentTimeMillis();
		final long passMs = (_lastPass == 0L) ? 30_000L : Math.max(5_000L, Math.min(120_000L, now - _lastPass));
		_lastPass = now;
		for (ColdBot bot : _host.bots())
		{
			if (bot.getId() > 0L)
			{
				final TownTalk.News old = _news.getOrDefault(bot.getId(), TownTalk.News.NONE);
				final TownTalk.News seen = old.seen(bot.getLevel(), bot.getDeaths(), bot.getZone(), now);
				if (!seen.equals(old))
				{
					_news.put(bot.getId(), seen);
				}
			}
		}
		_talks.values().removeIf(talk -> (now - talk.startedAt()) > TALK_MAX_MS);
		final TownTalk.Settings settings = _settings;
		if (!settings.enabled() || (_host.humanPlayerLevels().length == 0))
		{
			return;
		}
		final long sim = LivingClock.now();
		final Map<Long, Player> hot = PhantomManager.getInstance().livingPopulationPhantoms();
		final List<ColdBot> idle = new ArrayList<>();
		for (ColdBot bot : _host.bots())
		{
			final Player live = hot.get(bot.getId());
			if ((live != null) && idle(bot, live, sim, now, settings))
			{
				idle.add(bot);
			}
		}
		if (idle.size() < 2)
		{
			return;
		}
		Collections.shuffle(idle, _host.random());
		for (ColdBot starter : idle)
		{
			final Player a = hot.get(starter.getId());
			final String town = starter.getTown();
			if ((town == null) || _talks.containsKey(town) || ((now - _townAt.getOrDefault(town, 0L)) < settings.townGapMs()) || busy(starter.getId()) || !seen(a))
			{
				continue;
			}
			final TownTalk.News news = _news.getOrDefault(starter.getId(), TownTalk.News.NONE);
			final TownTalk.Mood mood = mood(starter, news, now);
			if (_host.random().nextDouble() >= TownTalk.startChance(settings.chancePercent(), mood, passMs))
			{
				continue;
			}
			ColdBot partner = null;
			for (ColdBot other : idle)
			{
				final Player b = hot.get(other.getId());
				if ((other != starter) && town.equals(other.getTown()) && !busy(other.getId()) && (a.calculateDistance2D(b) <= TownTalk.TALK_RANGE)
					&& ((now - _pairAt.getOrDefault(TownTalk.pairKey(starter.getId(), other.getId()), 0L)) >= settings.pairCooldownMs()))
				{
					partner = other;
					break;
				}
			}
			if (partner != null)
			{
				start(starter, partner, a, hot.get(partner.getId()), news, mood, town, now);
			}
		}
	}

	private boolean busy(long botId)
	{
		for (Talk talk : _talks.values())
		{
			if ((talk.a() == botId) || (talk.b() == botId))
			{
				return true;
			}
		}
		return false;
	}

	/** @return whether a bot may talk now: in town and idle there, alive, not moving, not fighting, trading or selling, off its cooldown */
	private boolean idle(ColdBot bot, Player live, long sim, long now, TownTalk.Settings settings)
	{
		final String activity = bot.getActivity();
		if (!ColdLife.IN_TOWN.equals(activity) && !ColdLife.AFK.equals(activity))
		{
			return false;
		}
		if (!LivingPopulationSocial.canSpeak(bot, live, sim) || ((now - _botAt.getOrDefault(bot.getId(), 0L)) < settings.botCooldownMs()))
		{
			return false;
		}
		return !live.isDead() && !live.isMoving() && !live.isInCombat() && !live.isCastingNow() && (live.getPrivateStoreType() == PrivateStoreType.NONE) && (live.getActiveTradeList() == null) && !live.isInOlympiadMode() && (live.getParty() == null);
	}

	/** @return whether a real player stands near enough to see it */
	private static boolean seen(Player live)
	{
		for (Player player : World.getInstance().getVisibleObjectsInRange(live, Player.class, (int) TownTalk.SEEN_RANGE))
		{
			if (PhantomManager.getInstance().isRealPlayer(player))
			{
				return true;
			}
		}
		return false;
	}

	private static TownTalk.Mood mood(ColdBot bot, TownTalk.News news, long now)
	{
		final BotTraits traits = bot.getTraits();
		final long sinceDeath = (news.diedAt() > 0L) ? (now - news.diedAt()) : -1L;
		return TownTalk.mood(traits.sociability(), traits.aggression(), traits.ambition(), ColdLife.AFK.equals(bot.getActivity()), sinceDeath);
	}

	private void start(ColdBot starter, ColdBot partner, Player a, Player b, TownTalk.News news, TownTalk.Mood mood, String town, long now)
	{
		final boolean sameClan = (starter.getClanId() != 0L) && (starter.getClanId() == partner.getClanId());
		final boolean sameZone = (starter.getZone() != null) && starter.getZone().equals(partner.getZone());
		final TownTalk.Topic topic = TownTalk.topic(news, sameClan, sameZone, now);
		_talks.put(town, new Talk(starter.getId(), partner.getId(), town, now));
		_townAt.put(town, now);
		_botAt.put(starter.getId(), now);
		_botAt.put(partner.getId(), now);
		_pairAt.put(TownTalk.pairKey(starter.getId(), partner.getId()), now);
		final Map<String, String> facts = facts(starter, a, news, topic);
		final ColdBot closer = _host.random().nextBoolean() ? starter : partner;
		final TownTalk.News partnerNews = _news.getOrDefault(partner.getId(), TownTalk.News.NONE);
		final String[] steps =
		{
			topic.open(),
			topic.reply(),
			TownTalk.CLOSE
		};
		final ColdBot[] speakers =
		{
			starter,
			partner,
			closer
		};
		final TownTalk.Mood[] moods =
		{
			mood,
			mood(partner, partnerNews, now),
			(closer == starter) ? mood : mood(partner, partnerNews, now)
		};
		step(town, topic, steps, speakers, moods, facts, 0, "");
	}

	/** The topic's facts, from the starter: its level, its ground (where it died for a death), its drop, its clan, the town. */
	private Map<String, String> facts(ColdBot starter, Player live, TownTalk.News news, TownTalk.Topic topic)
	{
		final Map<String, String> facts = new HashMap<>(_social.chatBlanks(starter, live.getLevel(), live.getPlayerClass()));
		if ((topic == TownTalk.Topic.DEATH) && (news.diedZone() != null))
		{
			facts.put("zone", _host.ground(news.diedZone()));
		}
		facts.put("item", (news.dropItem() == null) ? "" : news.dropItem());
		return facts;
	}

	private void step(String town, TownTalk.Topic topic, String[] steps, ColdBot[] speakers, TownTalk.Mood[] moods, Map<String, String> facts, int index, String heard)
	{
		if (index >= steps.length)
		{
			_talks.remove(town);
			return;
		}
		final ColdBot speaker = speakers[index];
		final ColdBot listener = (speaker == speakers[0]) ? speakers[1] : speakers[0];
		final Map<Long, Player> hot = PhantomManager.getInstance().livingPopulationPhantoms();
		final Player live = hot.get(speaker.getId());
		final Player other = hot.get(listener.getId());
		final long sim = LivingClock.now();
		if ((live == null) || (other == null) || !LivingPopulationSocial.canSpeak(speaker, live, sim) || !LivingPopulationSocial.canSpeak(listener, other, sim) || live.isInCombat() || (live.calculateDistance2D(other) > (TownTalk.TALK_RANGE * 2)))
		{
			_talks.remove(town); // one of them left, died or was attacked: the talk just stops
			return;
		}
		final Map<String, String> blanks = new HashMap<>(facts);
		blanks.put("other", listener.getName());
		final LivingLines lines = LivingLines.get();
		final String fileLine = lines.pick(steps[index], speaker.getTraits(), blanks, _host.random(), System.currentTimeMillis());
		final PlayerClass playerClass = live.getPlayerClass();
		final StringBuilder memory = new StringBuilder("{\"profile\":").append(Relationships.quote(lines.profile(speaker.getId(), speaker.getTraits(), playerClass.getId()))).append(",\"examples\":[");
		final List<String> examples = lines.examples(steps[index], speaker.getTraits(), blanks, 3, _host.random());
		for (int i = 0; i < examples.size(); i++)
		{
			memory.append((i == 0) ? "" : ",").append(Relationships.quote(examples.get(i)));
		}
		memory.append("]}");
		final String kind = (index == 0) ? "OPEN" : (index == (steps.length - 1)) ? "CLOSE" : "REPLY";
		final String body = brainFacts(topic, moods[index], speaker, listener, speakers[0], facts, heard);
		try
		{
			FakePlayerChatManager.getInstance().askLivingTownTalk(speaker.getName(), live.getLevel(), LivingPopulationSocial.displayName(playerClass), LivingPopulationSocial.displayName(speaker.getRace()), FakePlayerChatManager.nearestLocation(live), kind, listener.getName(), body, memory.toString(), line ->
			{
				final String brainLine = (line == null) ? null : LivingChatter.accept(line.trim(), live.getLevel(), heard.isEmpty() ? null : heard);
				final String said = ((brainLine != null) && (LivingLines.spokenProblem(brainLine) == null)) ? brainLine : fileLine;
				if (said == null)
				{
					_talks.remove(town);
					return;
				}
				ThreadPool.schedule(() -> say(town, topic, steps, speakers, moods, facts, index, speaker, listener, said), (line == null) ? FakePlayerChatManager.typingDelayMillis(said) : 0L);
			});
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: town talk failed: " + e.getMessage(), e);
			_talks.remove(town);
		}
	}

	private void say(String town, TownTalk.Topic topic, String[] steps, ColdBot[] speakers, TownTalk.Mood[] moods, Map<String, String> facts, int index, ColdBot speaker, ColdBot listener, String text)
	{
		try
		{
			final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(speaker.getId());
			if ((live == null) || !LivingPopulationSocial.canSpeak(speaker, live, LivingClock.now()) || live.isInCombat())
			{
				_talks.remove(town);
				return;
			}
			live.broadcastPacket(new CreatureSay(live, ChatType.GENERAL, speaker.getName(), text));
			speaker.getDecisions().add(LivingClock.now(), null, "Talked with " + listener.getName() + " in " + town + ": " + text);
			ThreadPool.schedule(() -> step(town, topic, steps, speakers, moods, facts, index + 1, text), _host.random().nextInt(PAUSE_MAX_MS - PAUSE_MIN_MS) + PAUSE_MIN_MS);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: town talk line failed: " + e.getMessage(), e);
			_talks.remove(town);
		}
	}

	/** The facts the brain words its line from, one a line. */
	private static String brainFacts(TownTalk.Topic topic, TownTalk.Mood mood, ColdBot speaker, ColdBot listener, ColdBot starter, Map<String, String> facts, String heard)
	{
		final StringBuilder body = new StringBuilder();
		body.append("topic: ").append(topic.word()).append('\n');
		body.append("your mood: ").append(mood.name().toLowerCase(java.util.Locale.ROOT)).append('\n');
		body.append("talking with: ").append(listener.getName()).append('\n');
		body.append("town: ").append(Objects.toString(facts.get("town"), "")).append('\n');
		final String who = (speaker == starter) ? "you" : starter.getName(); // the news is the starter's
		switch (topic)
		{
			case LEVELUP:
				body.append(who).append(" just reached level ").append(facts.get("level")).append('\n');
				break;
			case DROP:
				body.append(who).append(" just got ").append(facts.get("item")).append(" as a drop\n");
				break;
			case DEATH:
				body.append(who).append(" died hunting in ").append(facts.get("zone")).append(" not long ago\n");
				break;
			case CLAN:
				body.append("you are both in the clan ").append(facts.get("clan")).append('\n');
				break;
			case ZONE:
				body.append("you both hunt in ").append(facts.get("zone")).append('\n');
				break;
			default:
				break;
		}
		if (!heard.isEmpty())
		{
			body.append("they just said: ").append(heard).append('\n');
		}
		return body.toString();
	}
}
