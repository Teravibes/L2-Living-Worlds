/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.managers.FakePlayerChatManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.events.Containers;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.actor.player.OnPlayerChat;
import org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Living clan mates answer a real player in clan chat (FPC-761), like the people in a clan would: they say hi back, see them off, cheer their
 * news, say where they are and what they do, answer a question, and answer a call for a party or for help with a yes from the mates who can come
 * (and a no from one when none can). A player's "ok" or "inv" to a party yes invites the mates who said it. The brain words the answers when it
 * is up; otherwise the prewritten data/living/lines/clan.reply.*.txt lines are said. The kinds of line are read by {@link ClanChatTalk}.
 */
final class LivingClanChat
{
	private static final Logger LOGGER = Logger.getLogger(LivingClanChat.class.getName());

	/** What the clan chat needs from the population. */
	interface Host
	{
		List<ColdBot> bots();

		Random random();

		String ground(String zone);

		/** @return why the bot will not party with the player now, or null when it will */
		String partyRefusal(ColdBot bot, Player player);

		boolean onPartyInvite(Player owner, String name);

		/** Says the line in the bot's clan chat to the real members online. */
		void sayInClan(ColdBot bot, Player live, String text);
	}

	/** A mate answers at most once in this long, unless the player names it. */
	private static final long BOT_GAP_MS = 20_000L;
	/** A clan's mates answer a new line at most this often, unless the player names one. */
	private static final long CLAN_GAP_MS = 5_000L;
	/** A party yes stands this long for the player's "ok". */
	private static final long OFFER_MS = 3L * 60_000L;

	private static final AtomicBoolean LISTENING = new AtomicBoolean();
	private static volatile LivingClanChat ACTIVE;

	private record PartyOffer(List<String> names, long until)
	{
	}

	private final Host _host;
	private final Map<Long, Long> _saidAt = new ConcurrentHashMap<>();
	private final Map<Integer, Long> _answeredAt = new ConcurrentHashMap<>();
	private final Map<Integer, PartyOffer> _offers = new ConcurrentHashMap<>();
	private volatile boolean _on = true;
	private volatile int _maxAnswers = 2;

	LivingClanChat(Host host)
	{
		_host = host;
		ACTIVE = this;
		if (LISTENING.compareAndSet(false, true))
		{
			// One listener for the server's life: it reaches the clan chat that is active now.
			Containers.Players().addListener(new ConsumerEventListener(Containers.Players(), EventType.ON_PLAYER_CHAT, (OnPlayerChat event) -> onChat(event), LivingClanChat.class));
		}
	}

	/**
	 * @param on ClanChatReplies in module.ini
	 * @param maxAnswers ClanChatMaxAnswers: the most mates that answer one line
	 */
	void set(boolean on, int maxAnswers)
	{
		_on = on;
		_maxAnswers = Math.max(1, Math.min(5, maxAnswers));
	}

	private static void onChat(OnPlayerChat event)
	{
		final LivingClanChat chat = ACTIVE;
		if ((chat != null) && (event.getChatType() == ChatType.CLAN))
		{
			try
			{
				chat.heard(event.getPlayer(), event.getText());
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: clan chat answer failed: " + e.getMessage(), e);
			}
		}
	}

	void heard(Player speaker, String text)
	{
		if (!_on || (speaker == null) || (text == null) || text.isBlank() || !LivingPopulationSocial.isHuman(speaker) || speaker.isChatBanned())
		{
			return;
		}
		final Clan clan = speaker.getClan();
		if (clan == null)
		{
			return;
		}
		final long now = System.currentTimeMillis();
		final long sim = LivingClock.now();
		final List<ColdBot> mates = new ArrayList<>();
		final List<String> names = new ArrayList<>();
		for (ColdBot bot : _host.bots())
		{
			if ((bot.getClanId() == clan.getId()) && LivingPopulationSocial.canSpeak(bot, live(bot), sim))
			{
				mates.add(bot);
				names.add(bot.getName());
			}
		}
		if (mates.isEmpty())
		{
			return;
		}
		// "ok", "inv", "sure" to a party yes: the mates who said it are invited.
		final PartyOffer offer = _offers.get(speaker.getObjectId());
		if ((offer != null) && (now < offer.until()) && ClanRecruitChat.isYes(text))
		{
			_offers.remove(speaker.getObjectId());
			long wait = 500L;
			for (String name : offer.names())
			{
				ThreadPool.schedule(() -> _host.onPartyInvite(speaker, name), wait);
				wait += 1_500L;
			}
			return;
		}
		final String named = ClanChatTalk.named(text, names);
		final ClanChatTalk.Kind kind = ClanChatTalk.kind(text);
		final Random random = _host.random();
		if (named == null)
		{
			final Long last = _answeredAt.get(clan.getId());
			if (((last != null) && ((now - last) < CLAN_GAP_MS)) || (random.nextInt(100) >= kind.chance()))
			{
				return;
			}
		}
		_answeredAt.put(clan.getId(), now);
		final List<ColdBot> yes = new ArrayList<>();
		final List<ColdBot> no = new ArrayList<>();
		final List<ColdBot> chosen = new ArrayList<>();
		if ((kind == ClanChatTalk.Kind.PARTY) || (kind == ClanChatTalk.Kind.HELP))
		{
			for (ColdBot bot : mates)
			{
				if ((named != null) && !named.equals(bot.getName()))
				{
					continue;
				}
				final Player live = live(bot);
				final int level = (live != null) ? live.getLevel() : bot.getLevel();
				final boolean can = (_host.partyRefusal(bot, speaker) == null) && ((kind == ClanChatTalk.Kind.HELP) ? (level >= (speaker.getLevel() - 5)) : ClanChatTalk.partyLevel(level, speaker.getLevel(), LivingPopulationManager.PARTY_LEVEL_GAP));
				(can ? yes : no).add(bot);
			}
			chosen.addAll(pickSome(yes, Math.min(_maxAnswers, kind.max()), now, named != null));
			if (chosen.isEmpty())
			{
				chosen.addAll(pickSome(no, 1, now, named != null));
			}
		}
		else if (named != null)
		{
			for (ColdBot bot : mates)
			{
				if (named.equals(bot.getName()))
				{
					chosen.add(bot);
				}
			}
		}
		else
		{
			final int want = kind.min() + random.nextInt(Math.max(1, (Math.min(_maxAnswers, kind.max()) - kind.min()) + 1));
			chosen.addAll(pickSome(mates, want, now, false));
		}
		final List<String> partyYes = new ArrayList<>();
		long delay = 2_000L + random.nextInt(3_000);
		for (ColdBot bot : chosen)
		{
			final boolean can = yes.contains(bot);
			if ((kind == ClanChatTalk.Kind.PARTY) && can)
			{
				partyYes.add(bot.getName());
			}
			_saidAt.put(bot.getId(), now);
			final long wait = delay;
			ThreadPool.schedule(() -> answer(bot, speaker, text, kind, can), wait);
			delay += 2_500L + random.nextInt(4_000);
		}
		if (!partyYes.isEmpty())
		{
			_offers.put(speaker.getObjectId(), new PartyOffer(List.copyOf(partyYes), now + OFFER_MS));
		}
	}

	/** @return up to count mates, the sociable more likely, none that answered moments ago unless asked by name */
	private List<ColdBot> pickSome(List<ColdBot> from, int count, long now, boolean named)
	{
		final List<ColdBot> pool = new ArrayList<>();
		for (ColdBot bot : from)
		{
			final Long said = _saidAt.get(bot.getId());
			if (named || (said == null) || ((now - said) >= BOT_GAP_MS))
			{
				pool.add(bot);
			}
		}
		final List<ColdBot> picked = new ArrayList<>();
		final Random random = _host.random();
		while ((picked.size() < count) && !pool.isEmpty())
		{
			int total = 0;
			for (ColdBot bot : pool)
			{
				total += weight(bot);
			}
			int roll = random.nextInt(Math.max(1, total));
			for (int i = 0; i < pool.size(); i++)
			{
				roll -= weight(pool.get(i));
				if ((roll < 0) || (i == (pool.size() - 1)))
				{
					picked.add(pool.remove(i));
					break;
				}
			}
		}
		return picked;
	}

	private static int weight(ColdBot bot)
	{
		final BotTraits traits = bot.getTraits();
		return 10 + ((traits == null) ? 50 : traits.sociability());
	}

	private void answer(ColdBot bot, Player speaker, String heard, ClanChatTalk.Kind kind, boolean can)
	{
		try
		{
			final Player live = live(bot);
			if (!LivingPopulationSocial.canSpeak(bot, live, LivingClock.now()) || (bot.getClanId() == 0L))
			{
				return;
			}
			final int level = (live != null) ? live.getLevel() : bot.getLevel();
			final PlayerClass playerClass = PlayerClass.getPlayerClass((live != null) ? live.getPlayerClass().getId() : bot.getClassId());
			final String zone = (bot.getZone() == null) ? "" : _host.ground(bot.getZone());
			final String town = (bot.getTown() == null) ? "" : bot.getTown();
			final String file = file(kind, can, bot.getActivity());
			final Map<String, String> blanks = new HashMap<>();
			blanks.put("player", speaker.getName());
			blanks.put("level", Integer.toString(level));
			blanks.put("class", (playerClass == null) ? "" : LivingPopulationSocial.displayName(playerClass));
			blanks.put("race", LivingPopulationSocial.displayName(bot.getRace()));
			blanks.put("zone", zone.isEmpty() ? town : zone);
			blanks.put("town", town);
			final Clan clan = speaker.getClan();
			blanks.put("clan", (clan == null) ? "" : clan.getName());
			final LivingLines lines = LivingLines.get();
			final String fileLine = lines.pick(file, bot.getTraits(), blanks, _host.random(), System.currentTimeMillis());
			final StringBuilder memory = new StringBuilder("{\"profile\":").append(Relationships.quote(lines.profile(bot.getId(), bot.getTraits(), (playerClass == null) ? bot.getClassId() : playerClass.getId()))).append(",\"examples\":[");
			final List<String> examples = lines.examples(file, bot.getTraits(), blanks, 3, _host.random());
			for (int i = 0; i < examples.size(); i++)
			{
				memory.append((i == 0) ? "" : ",").append(Relationships.quote(examples.get(i)));
			}
			memory.append("]}");
			final String activity = LivingChat.activity(bot.getActivity(), zone, bot.getTown());
			final String location = (live != null) ? FakePlayerChatManager.nearestLocation(live) : FakePlayerChatManager.nearestLocation(bot.getX(), bot.getY());
			final String facts = facts(kind, can, speaker, heard, level, activity, zone, town);
			FakePlayerChatManager.getInstance().askLivingClanChat(bot.getName(), level, (playerClass == null) ? "" : LivingPopulationSocial.displayName(playerClass), LivingPopulationSocial.displayName(bot.getRace()), location, kind.name() + (can ? "" : "_NO"), speaker.getName(), facts, activity, memory.toString(), line ->
			{
				final String brainLine = (line == null) ? null : LivingChatter.accept(line.trim(), level, heard);
				final String said = ((brainLine != null) && (LivingLines.spokenProblem(brainLine) == null)) ? brainLine : fileLine;
				if ((said != null) && LivingPopulationSocial.canSpeak(bot, live(bot), LivingClock.now()))
				{
					_host.sayInClan(bot, live(bot), said);
					bot.getDecisions().add(LivingClock.now(), null, "Answered " + speaker.getName() + " in clan chat: " + said);
				}
			});
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: clan chat answer failed: " + e.getMessage(), e);
		}
	}

	/** @return the line file for the answer */
	static String file(ClanChatTalk.Kind kind, boolean can, String activity)
	{
		switch (kind)
		{
			case PARTY:
				return can ? kind.file() : ClanChatTalk.PARTY_NO;
			case HELP:
				return can ? kind.file() : ClanChatTalk.HELP_NO;
			case WHERE:
				return LivingLines.chatSituation(activity);
			default:
				return kind.file();
		}
	}

	/** The facts the brain words its answer from, one a line. */
	private static String facts(ClanChatTalk.Kind kind, boolean can, Player speaker, String heard, int level, String activity, String zone, String town)
	{
		final StringBuilder body = new StringBuilder();
		body.append(speaker.getName()).append(" said in clan chat: ").append(heard).append('\n');
		body.append("you are level ").append(level).append(", ").append(activity).append('\n');
		if (!zone.isEmpty())
		{
			body.append("you are at ").append(zone).append('\n');
		}
		else if (!town.isEmpty())
		{
			body.append("you are in ").append(town).append('\n');
		}
		switch (kind)
		{
			case PARTY:
				body.append(can ? ("you can join their party: say yes and that they can invite you") : "you cannot join their party now: say no in a friendly way").append('\n');
				break;
			case HELP:
				body.append(can ? "you can come help: ask where they are or say you are on the way" : "you cannot come help now: say so and wish them luck").append('\n');
				break;
			default:
				break;
		}
		return body.toString();
	}

	private static Player live(ColdBot bot)
	{
		return PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
	}
}
