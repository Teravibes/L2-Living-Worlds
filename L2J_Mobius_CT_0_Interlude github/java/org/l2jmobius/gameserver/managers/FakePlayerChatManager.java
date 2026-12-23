/*
 * Copyright (c) 2013 L2jMobius
 * ... (license header unchanged) ...
 */
package org.l2jmobius.gameserver.managers;

import java.io.File;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.w3c.dom.Document;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.IXmlReader;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.managers.PhantomManager.PartyRole;
import org.l2jmobius.gameserver.managers.PhantomManager.Recruit;
import org.l2jmobius.gameserver.model.actor.enums.creature.Race;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.data.SpawnTable;
import org.l2jmobius.gameserver.data.holders.FakePlayerChatHolder;
import org.l2jmobius.gameserver.data.xml.FakePlayerData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.creature.Race;
import org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerAppearance;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerStoreItem;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.groups.PartyDistributionType;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.spawns.Spawn;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.ActionFailed;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.network.serverpackets.L2FriendSay;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;

/**
 * @author Mobius
 */
public class FakePlayerChatManager implements IXmlReader
{
	private static final Logger LOGGER = Logger.getLogger(FakePlayerChatManager.class.getName());
	
	private static final List<FakePlayerChatHolder> MESSAGES = new CopyOnWriteArrayList<>();
	private static final int MIN_DELAY = 5000;
	private static final int MAX_DELAY = 15000;
	// Friend PMs are a direct 1:1 chat, so they use a much shorter "read + react" pause than the ambient
	// whisper delays above - a friend replies in a beat or two, then the length-scaled typing time is added
	// on top (typingDelayMillis). This lands a reply in roughly 1-4s, the way a person actually messages back.
	private static final int FRIEND_THINK_MIN = 800;
	private static final int FRIEND_THINK_MAX = 2600;
	
	// LLM bridge
	// A connect timeout: with the brain off, a refused connection to 127.0.0.1 still takes about 2 s on Windows (it retries), and a dead
	// host could hold a worker much longer (FPC-784).
	private static final HttpClient BRAIN_HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
	/**
	 * While the brain cannot be reached, bots skip asking it until this time and use their prewritten lines at once (FPC-784: with the brain
	 * off every line first waited on a refused connection, and with hundreds of bots those waits queued up, so a clan mate answered
	 * "hi" after 5 to 10 seconds). The next call after it passes tries the brain again, so a brain started later is picked up.
	 */
	private static volatile long _brainDownUntil;
	private static final long BRAIN_DOWN_RETRY_MS = 30_000L;
	/** The longest a clan mate waits for the brain before it says its prewritten answer (FPC-785). */
	private static final long CLAN_CHAT_BRAIN_WAIT_MS = 10_000L;
	private static final String BRAIN_URL = "http://127.0.0.1:5000/chat";
	// Per-request timeout waiting for the brain's reply. A local Ollama model can take ~30s per generation, and
	// the old 20s cap silently dropped every reply (Java gave up, then the brain returned 200 to nobody), which
	// looked like "bots never reply in-game". Sized to outlast a slow local model; a fast provider (DeepSeek) or
	// a smaller Ollama model returns well under this, so it only ever bites when generation is genuinely slow.
	private static final int BRAIN_TIMEOUT_SECONDS = 45;

	// FPC-020: a dedicated, bounded executor for the blocking brain HTTP calls, kept OFF the shared game ThreadPool.
	// FPC-020: blocking brain HTTP must never run on the shared game ThreadPool (a slow or unreachable brain would
	// occupy threads that combat AI, buff ticks and respawns also need). All blocking brain work is handed to the
	// shared BrainExecutor (a bounded, daemon-threaded pool shared by every brain client); the game ThreadPool is
	// used only for the non-blocking "thinking" delay before hand-off.
	// Thin delegators to the shared BrainExecutor so the many call sites in this class stay readable.
	private static void runBrainWork(Runnable work)
	{
		BrainExecutor.runBrainWork(work);
	}

	private static void scheduleBrainWork(Runnable work, long delayMs)
	{
		BrainExecutor.scheduleBrainWork(work, delayMs);
	}

	// As above, but with a guaranteed completion callback (used to release the next conversation turn, FPC-064).
	private static void scheduleBrainWork(Runnable work, long delayMs, Runnable onComplete)
	{
		ThreadPool.schedule(() -> BrainExecutor.runBrainWork(work, onComplete), delayMs);
	}

	/**
	 * FPC-021: atomically reserve one unit of a per-minute cap BEFORE starting expensive brain work. A plain
	 * check-then-increment (get() &gt;= cap, then a later incrementAndGet()) let several concurrent brain workers all
	 * observe free capacity before any of them counted, so the configured cap did not actually bound concurrent
	 * model calls. This compare-and-set reserve either takes a slot or reports the cap is full, with no window in
	 * between.
	 * <p>
	 * A reserved slot is NEVER refunded (the "count admitted attempts" policy). An earlier version released a slot when
	 * the brain returned nothing to say, but a release that crossed the per-minute reset refunded a slot the NEW window
	 * owned, so a window could still over-admit (the counter carried no window identity to make a refund safe). Not
	 * refunding removes that cross-window race entirely and also bounds brain load directly: an attempt that produces
	 * no line still consumes its slot, which throttles pointless retries while a provider is misbehaving. The cost is
	 * that a rare "chose to stay silent" reply also consumes a slot, which the per-minute reset clears.
	 * @param counter the per-minute counter
	 * @param cap the configured maximum
	 * @return {@code true} if a slot was reserved (caller may proceed), {@code false} if the cap is already full
	 */
	private static boolean tryReserve(AtomicInteger counter, int cap)
	{
		int current = counter.get();
		while (current < cap)
		{
			if (counter.compareAndSet(current, current + 1))
			{
				return true;
			}
			current = counter.get();
		}
		return false;
	}

	// ===== Social tuning knobs =====
	private static final boolean SOCIAL_ENABLED = true;
	private static final int REPLY_CHANCE_TO_PLAYER = 50; // % chance a nearby bot reacts to a player (throttle 1)
	private static final int MAX_REPLIERS = 2; // at most N bots answer one line
	// Bot-to-bot chain leash: a message a human (or an ambient seed) started can be answered by a bot, and that
	// answer by one more bot, but the chain stops at the configured depth. Without this a single line spirals into a
	// self-sustaining echo loop ("xD" -> "lol classic" -> "seriously 😂" ...) until the per-minute cap runs out.
	// Ambient timers still seed fresh chatter independently, so idle chat stays alive; only the runaway depth is
	// capped. The depth and the bot-to-bot reply chance are data-driven (FakePlayersConfig), read live so a
	// //reload config applies them: lower them if bots chatter among themselves too much, raise for a livelier feel.
	// A bot should not seed a reply chain off a content-free line (pure laughter, an emote, a one-word ack). These
	// tokens are stripped when deciding whether a line carries enough substance to be worth reacting to.
	private static final Set<String> LOW_CONTENT_TOKENS = Set.of(
		"lol", "lmao", "lmfao", "lmf", "rofl", "haha", "hah", "hehe", "heh", "xd", "xdd", "xddd", "p", "d",
		"gg", "ez", "ya", "yea", "yeah", "ye", "yep", "yup", "nah", "na", "same", "ikr", "fr", "tru", "true",
		"nice", "cool", "wow", "oof", "bruh", "bro", "dude", "mate", "classic", "seriously", "duh", "sup",
		"hi", "hey", "hello", "yo", "ty", "np", "gl", "hf", "gj", "o", "u", "ur", "r");
	private static final int REPLY_STAGGER_MS = 4000; // each extra replier waits this much longer, so a 2nd bot
	// clearly chimes in AFTER the first instead of a simultaneous chorus (the most bot-like tell on a channel).
	// Rough human "typing" time for a chat line: a short pause that scales with length, so a one-word reply pops
	// out fast and a long sentence takes a beat longer - bots no longer all answer at one fixed instant speed.
	private static final long TYPE_BASE_MS = 400;
	private static final long TYPE_PER_CHAR_MS = 45;
	private static final long TYPE_MAX_MS = 4000;
	private static final int SOCIAL_RANGE = 3000; // trade: how close a bot must be to react
	private static final int SAY_RANGE = 1250; // say: local hearing/broadcast range
	// Ambient chatter cadence is data-driven (Custom/FakePlayers.ini, editable in the Config Editor's Fake Players
	// panel) rather than hardcoded: the public rate cap and the two spontaneous-chatter intervals come from
	// FakePlayersConfig. The rate cap is read live at each use, so a //reload config applies it; the two intervals are
	// read once when the timers are scheduled at startup (see startSocial), so a change to them applies on restart.
		private static final AtomicInteger MESSAGES_THIS_MINUTE = new AtomicInteger();
	private static final AtomicInteger TRADE_OFFERS_THIS_MINUTE = new AtomicInteger();
	private static boolean SOCIAL_STARTED = false;
	private static final AtomicBoolean MINUTE_RESET_STARTED = new AtomicBoolean();
	// Base ambient intervals in ms, captured once at startup from config; each cycle self-reschedules with jitter.
	private static long AMBIENT_TRADE_BASE_MS;
	private static long AMBIENT_SHOUT_BASE_MS;

	// Structured deal context kept while a trade responder is negotiating with a player.
	// Keyed by playerName|botName so follow-up whispers can include the same exact item/count/price.
	private static final Map<String, BrainDealContext> ACTIVE_DEALS = new ConcurrentHashMap<>();
	// FPC-199: deals where the bot just asked "u calling it off?" after the model cancelled on words Java did not read
	// as a cancel; a short "yes" in the next message then calls the deal off. Cleared on the next message or deal end.
	private static final Map<String, Long> CANCEL_ASKED = new ConcurrentHashMap<>();
	private static final long CANCEL_ASK_MS = 120_000;

	private static class BrainDealContext
	{
		final String side; // Bot perspective: SELL means bot sells to player, BUY means bot buys from player.
		final String item;
		final int itemId;
		final int count;
		final int unitPrice;
		final long totalPrice;
		// A stackable deal where the player named no amount: the bot asks "how many?" and we hold off on a firm
		// count until they answer. Cleared once the player states an amount (see the whisper handler).
		final boolean needsCount;
		// True once Java has deterministically parsed AND accepted the player's counteroffer (see
		// maybeHandleCounterOffer). From then on unitPrice is server-authoritative and the brain's SHOP-tag price is
		// ignored, so a weak model that re-quotes the pre-haggle price (or any plausible-but-stale number) cannot set
		// the charge. Setting this means "the bot agreed to this price", not merely "the player asked for it".
		final boolean priceLocked;
		// The outcome of the player's most recent price counteroffer, decided by Java: "ACCEPT" (unitPrice is now the
		// agreed price), "REJECT" (too far from the bot's ask; unitPrice still holds the bot's price), or "" (no
		// counter this turn). Passed to the brain so the bot SAYS the decision instead of making it.
		final String counterDecision;
		// The unit price the player last proposed, so the brain can name it ("you wanted 10k, but ...") when refusing.
		final int lastCounter;

		BrainDealContext(String side, String item, int itemId, int count, int unitPrice, boolean needsCount)
		{
			this(side, item, itemId, count, unitPrice, needsCount, false, "", 0);
		}

		BrainDealContext(String side, String item, int itemId, int count, int unitPrice, boolean needsCount, boolean priceLocked)
		{
			this(side, item, itemId, count, unitPrice, needsCount, priceLocked, "", 0);
		}

		BrainDealContext(String side, String item, int itemId, int count, int unitPrice, boolean needsCount, boolean priceLocked, String counterDecision, int lastCounter)
		{
			this.side = side;
			this.item = item;
			this.itemId = itemId;
			this.count = Math.max(1, count);
			this.unitPrice = Math.max(1, unitPrice);
			this.needsCount = needsCount;
			this.priceLocked = priceLocked;
			this.counterDecision = (counterDecision == null) ? "" : counterDecision;
			this.lastCounter = Math.max(0, lastCounter);
			totalPrice = (long) this.count * this.unitPrice;
		}
	}

	/**
	 * A bot's real self-knowledge (level, class, race, gear grade), sent to the brain so it answers "what lvl/class
	 * are you?" truthfully instead of inventing an impossible value (an Interlude character tops out at level 80).
	 * Everything is best-effort: any field the source can't provide is left blank and the brain simply stays vague
	 * about it. Fields are display-ready strings so the brain can drop them straight into the prompt.
	 */
	private static final class BotIdentity
	{
		final String level;
		final String clazz;
		final String race;
		final String gear;

		private BotIdentity(String level, String clazz, String race, String gear)
		{
			this.level = level;
			this.clazz = clazz;
			this.race = race;
			this.gear = gear;
		}

		boolean isEmpty()
		{
			return level.isEmpty() && clazz.isEmpty() && race.isEmpty() && gear.isEmpty();
		}

		/** Identity for an NPC fake player, read from its generated {@link FakePlayerAppearance}. */
		static BotIdentity of(Npc bot)
		{
			if (bot == null)
			{
				return null;
			}
			final FakePlayerAppearance look = bot.getFakePlayerAppearance();
			if (look == null)
			{
				return null;
			}
			final int level = look.getLevel();
			return new BotIdentity(level > 1 ? Integer.toString(level) : "", titleCase(look.getPlayerClass() == null ? "" : look.getPlayerClass().name()), raceName(look.getRace()), npcGearGrade(look));
		}

		/** Identity for a clientless {@link Player} (a regular friend, buddy, or recruited party member). */
		static BotIdentity of(Player player)
		{
			if (player == null)
			{
				return null;
			}
			return new BotIdentity(Integer.toString(player.getLevel()), titleCase(player.getPlayerClass() == null ? "" : player.getPlayerClass().name()), raceName(player.getRace()), playerGearGrade(player));
		}
	}

	/** "DARK_ELF" -&gt; "Dark Elf"; blank stays blank. Shared by race and class formatting. */
	private static String titleCase(String enumName)
	{
		if ((enumName == null) || enumName.isEmpty())
		{
			return "";
		}
		final StringBuilder sb = new StringBuilder();
		for (String word : enumName.toLowerCase().split("_"))
		{
			if (word.isEmpty())
			{
				continue;
			}
			if (sb.length() > 0)
			{
				sb.append(' ');
			}
			sb.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
		}
		return sb.toString();
	}

	private static String raceName(Race race)
	{
		return race == null ? "" : titleCase(race.name());
	}

	/** The highest gear grade an NPC visibly wears (weapon vs. chest), e.g. "C grade"; blank if no-grade/unknown. */
	private static String npcGearGrade(FakePlayerAppearance look)
	{
		return gradeLabel(Math.max(crystalOrdinal(look.getEquipRHand()), crystalOrdinal(look.getEquipChest())));
	}

	/** The grade of a real phantom's equipped weapon, e.g. "C grade"; blank if unarmed/no-grade. */
	private static String playerGearGrade(Player player)
	{
		final ItemTemplate weapon = player.getActiveWeaponItem();
		return weapon == null ? "" : gradeLabel(weapon.getCrystalType().ordinal());
	}

	private static int crystalOrdinal(int itemId)
	{
		if (itemId <= 0)
		{
			return 0;
		}
		final ItemTemplate template = ItemData.getInstance().getTemplate(itemId);
		return template == null ? 0 : template.getCrystalType().ordinal();
	}

	/** CrystalType ordinal (NONE, D, C, B, A, S) -&gt; a readable grade label, blank for no-grade. */
	private static String gradeLabel(int ordinal)
	{
		switch (ordinal)
		{
			case 1:
			{
				return "D grade";
			}
			case 2:
			{
				return "C grade";
			}
			case 3:
			{
				return "B grade";
			}
			case 4:
			{
				return "A grade";
			}
			case 0:
			{
				return "";
			}
			default:
			{
				return "S grade";
			}
		}
	}

	// Control-tag patterns live in FakePlayerChatParsing (unit-tested there); aliased so call sites are unchanged.
	private static final Pattern MEET_TAG = FakePlayerChatParsing.MEET_TAG;
	private static final Pattern SHOP_TAG = FakePlayerChatParsing.SHOP_TAG;

	// Datapack-verified town centres, so a bot can truthfully say where it is when asked.
	private static final String[] TOWN_NAMES =
	{
		"Talking Island", "Gludin", "Gludio", "Dion", "Giran", "Oren", "Aden", "Heine",
		"Goddard", "Rune", "Schuttgart", "the Elven Village", "the Dark Elf Village",
		"the Dwarven Village", "the Orc Village"
	};
	private static final int[][] TOWN_COORDS =
	{
		{ -83990, 243336 }, { -83520, 150560 }, { -14288, 122752 }, { 15670, 142980 }, { 83400, 147600 },
		{ 82200, 53500 }, { 146680, 25800 }, { 111360, 220890 }, { 147300, -56570 }, { 43800, -47700 },
		{ 87386, -143246 }, { 46926, 51511 }, { 12501, 16768 }, { 115072, -178176 }, { -44316, -113136 }
	};
	
	protected FakePlayerChatManager()
	{
		load();
	}
	
	@Override
	public void load()
	{
		if (FakePlayersConfig.FAKE_PLAYERS_ENABLED)
		{
			FakePlayerData.getInstance().report();
			// The custom replies are read whatever FakePlayerChat says: phantoms and living bots answer with them too when the brain gives nothing.
			MESSAGES.clear();
			parseDatapackFile("data/FakePlayerChatData.xml");
			LOGGER.info(getClass().getSimpleName() + ": Loaded " + MESSAGES.size() + " chat templates.");
			if (FakePlayersConfig.FAKE_PLAYER_CHAT)
			{
				startSocial();
			}
		}
	}
	
	@Override
	public void parseDocument(Document document, File file)
	{
		forEach(document, "list", listNode -> forEach(listNode, "fakePlayerChat", fakePlayerChatNode ->
		{
			final StatSet set = new StatSet(parseAttributes(fakePlayerChatNode));
			MESSAGES.add(new FakePlayerChatHolder(set.getString("fpcName"), set.getString("searchMethod"), set.getString("searchText"), set.getString("answers")));
		}));
	}
	
	public void manageChat(Player player, String fpcName, String message)
	{
		enqueuePrivateTurn(player, fpcName, message, MIN_DELAY, MAX_DELAY);
	}

	public void manageChat(Player player, String fpcName, String message, int minDelay, int maxDelay)
	{
		enqueuePrivateTurn(player, fpcName, message, minDelay, maxDelay);
	}

	// FPC-059/FPC-064: serialize private whisper turns per (player, bot) BEFORE the brain request starts, through the
	// shared BrainConversationExecutor (the same mechanism PARTY/BUDDY/FRIEND use). Each whisper was scheduled with its
	// own random "thinking" delay, so two quick messages could reach the brain (and the shared conversation history)
	// out of send order; the Python per-conversation lock only orders by arrival. With one outstanding brain request
	// per conversation here, turns run in send order, a slow turn never leaves a later one waiting inside Python, and
	// the executor bounds/ages the queue so a message cannot sit for minutes and then run as if fresh (FPC-063).
	private void enqueuePrivateTurn(Player player, String fpcName, String message, int minDelay, int maxDelay)
	{
		if (player == null)
		{
			return;
		}
		final String key = BrainConversationExecutor.key(player.getName(), fpcName);
		// The turn keeps its own human-like delay (a non-blocking timer), then the blocking brain call runs on the
		// shared brain executor with a guaranteed completion callback that releases the next queued turn - even if this
		// turn is shed under load, so the conversation can never stall behind a dropped reply.
		BrainConversationExecutor.submit(key, onComplete -> ThreadPool.schedule( //
			() -> BrainExecutor.runBrainWork(() -> manageResponce(player, fpcName, message), onComplete), //
			Rnd.get(minDelay, maxDelay)));
	}

	private void manageResponce(Player player, String fpcName, String message)
	{
		if (player == null)
		{
			return;
		}

		// Static AFK store vendors are treated as offline shops: they do not answer whispers. A bot running a
		// temporary deal store (a trade arranged from chat) DOES still answer, so the player can renegotiate
		// or call the trade off.
		final Npc bot = resolveBot(fpcName);
		if ((bot != null) && isStoreVendor(bot) && !FakePlayerBehaviorManager.getInstance().isDealVendor(bot))
		{
			return;
		}

		// A "which one did you mean?" this bot asked: if the whisper picks an option, the offer follows instead of chat.
		if (maybeResolveClarify(player, message, fpcName))
		{
			return;
		}

		// If this bot has a pending deal that was waiting on a quantity ("how many?"), read the amount from this
		// whisper first and lock it in, so the deal context the brain sees (and the shop opened later) reflect it.
		maybeSetDealCount(player, fpcName, bot, message);

		// Then, once the amount is settled, read any price counteroffer the player just made ("can you do 12k?")
		// and let Java decide accept/reject, recording the outcome on the deal so the bot says the decision and the
		// charge no longer depends on the brain echoing the right number back in its SHOP tag.
		maybeHandleCounterOffer(player, fpcName, bot, message);

		// Talk about partying opens a short window in which the bot's own "yes" (the PARTY tag) means it takes an invite.
		notePartyAsk(player, fpcName, message);

		// LLM brain hook (private whisper). Falls back to canned chat if the bridge is offline.
		// The bot's whereabouts go along so it can truthfully answer "where are you?".
		final String aiReply = askBrain(player, fpcName, message, bot);
		if (aiReply != null)
		{
			sendChat(player, fpcName, handleMeetRequest(takePartyTag(player, bot, aiReply), message, player, bot));
			return;
		}
		
		// Brain offline: a bot asked to party simply says yes, so the invite still works without the brain.
		if ((bot != null) && FakePlayerChatParsing.isPartyAsk(message) && FakePlayerBehaviorManager.getInstance().canLeaveForParty(bot))
		{
			notePartyAgreed(player.getName(), bot.getName());
			sendChat(player, fpcName, Rnd.nextBoolean() ? "sure, inv me" : "ok inv");
			return;
		}

		final String text = message.toLowerCase();
		
		if (text.contains("can you see me"))
		{
			if (bot != null)
			{
				if (bot.calculateDistance2D(player) < 3000)
				{
					if (GeoEngine.getInstance().canSeeTarget(bot, player) && !player.isInvisible())
					{
						sendChat(player, fpcName, Rnd.nextBoolean() ? "i am not blind" : Rnd.nextBoolean() ? "of course i can" : "yes");
					}
					else
					{
						sendChat(player, fpcName, Rnd.nextBoolean() ? "i know you are around" : Rnd.nextBoolean() ? "not at the moment :P" : "no, where are you?");
					}
				}
				else
				{
					sendChat(player, fpcName, Rnd.nextBoolean() ? "nope, can't see you" : Rnd.nextBoolean() ? "nope" : "no");
				}
				return;
			}
		}
		
		final String custom = customReply(fpcName, text);
		if (custom != null)
		{
			sendChat(player, fpcName, custom);
		}
	}
	
	/**
	 * A line from the custom replies (data/FakePlayerChatData.xml) for what a player said to a bot, for when the brain gives nothing: town bots, phantoms
	 * (party, buddy, friend) and living bots all use it. A row for this bot by name wins over an ALL row, and the first row that matches is used.
	 * @param botName the bot's name
	 * @param message what the player said
	 * @return one of the row's answers, or null when no row matches
	 */
	public static String customReply(String botName, String message)
	{
		if ((message == null) || MESSAGES.isEmpty())
		{
			return null;
		}
		final String text = message.toLowerCase().trim();
		FakePlayerChatHolder found = null;
		for (FakePlayerChatHolder chatHolder : MESSAGES)
		{
			final boolean own = chatHolder.getFpcName().equalsIgnoreCase(botName);
			if ((!own && !chatHolder.getFpcName().equalsIgnoreCase("ALL")) || chatHolder.getAnswers().isEmpty() || !customMatches(chatHolder, text))
			{
				continue;
			}
			if (own)
			{
				found = chatHolder;
				break;
			}
			if (found == null)
			{
				found = chatHolder;
			}
		}
		return (found == null) ? null : found.getAnswers().get(Rnd.get(found.getAnswers().size()));
	}
	
	/**
	 * @param botName the bot's name
	 * @param message what the player said
	 * @param otherwise the line to say when no custom reply matches
	 * @return the custom reply, or {@code otherwise}
	 */
	public static String customOr(String botName, String message, String otherwise)
	{
		final String custom = customReply(botName, message);
		return (custom != null) ? custom : otherwise;
	}
	
	private static boolean customMatches(FakePlayerChatHolder chatHolder, String text)
	{
		switch (chatHolder.getSearchMethod())
		{
			case "EQUALS":
			{
				return text.equals(chatHolder.getSearchText().get(0));
			}
			case "STARTS_WITH":
			{
				return text.startsWith(chatHolder.getSearchText().get(0));
			}
			case "CONTAINS":
			{
				for (String word : chatHolder.getSearchText())
				{
					if (!text.contains(word))
					{
						return false;
					}
				}
				return true;
			}
			default:
			{
				return false;
			}
		}
	}
	
	// ===== Social: trade (global) + say (local) + ambient + bot banter =====
	
	private void startSocial()
	{
		if (!SOCIAL_ENABLED || SOCIAL_STARTED)
		{
			return;
		}
		SOCIAL_STARTED = true;
		startMinuteReset();
		// The timers stay on the game ThreadPool, but the ambient body does blocking brain work, so it runs on the
		// dedicated brain executor (FPC-020). Cadence comes from config (seconds -> ms), clamped to a 5s floor so a
		// mistyped 0 cannot busy-spin the timer. The base interval is read once here, so an interval change applies on
		// restart (as the ini documents). Each cycle is then self-rescheduled with a fresh jitter instead of firing on a
		// fixed beat, so ambient posts do not arrive in a robotic lockstep burst and idle chat feels less mechanical.
		AMBIENT_TRADE_BASE_MS = Math.max(5, FakePlayersConfig.FAKE_PLAYER_AMBIENT_TRADE_INTERVAL_SECONDS) * 1000L;
		AMBIENT_SHOUT_BASE_MS = Math.max(5, FakePlayersConfig.FAKE_PLAYER_AMBIENT_SHOUT_INTERVAL_SECONDS) * 1000L;
		scheduleAmbientTrade();
		scheduleAmbientShout();
		LOGGER.info(getClass().getSimpleName() + ": Server-wide social chat enabled.");
	}

	/**
	 * A randomized delay around a base interval: uniform in [base*0.6, base*1.4]. Used to jitter the ambient timers so
	 * spontaneous chatter does not land on a fixed beat.
	 * @param baseMs the configured interval in milliseconds
	 * @return a jittered delay in milliseconds
	 */
	private static long jitteredDelay(long baseMs)
	{
		return Rnd.get((long) (baseMs * 0.6), (long) (baseMs * 1.4));
	}

	/** Starts the once-a-minute reset of the public chat caps, once (the town fakes' chat or the living bot shouts start it). */
	/** Counts the budget's minutes, so a slot is only given back in the minute it was taken. */
	private static final java.util.concurrent.atomic.AtomicLong PUBLIC_CHAT_MINUTE = new java.util.concurrent.atomic.AtomicLong();

	/** @return the budget's current minute (for {@link #refundPublicChat}) */
	public static long publicChatMinute()
	{
		return PUBLIC_CHAT_MINUTE.get();
	}

	/**
	 * Gives back a public chat slot that was taken for a line that never went out (a living bot's answer the brain did not give, or that was dropped),
	 * only while the budget is still in the minute the slot was taken; after the reset there is nothing to give back.
	 * @param minute {@link #publicChatMinute} read right after the slot was taken
	 */
	public static void refundPublicChat(long minute)
	{
		if (minute == PUBLIC_CHAT_MINUTE.get())
		{
			MESSAGES_THIS_MINUTE.updateAndGet(count -> Math.max(0, count - 1));
		}
	}

	private static void startMinuteReset()
	{
		if (MINUTE_RESET_STARTED.compareAndSet(false, true))
		{
			ThreadPool.scheduleAtFixedRate(() ->
			{
				MESSAGES_THIS_MINUTE.set(0);
				TRADE_OFFERS_THIS_MINUTE.set(0);
				PUBLIC_CHAT_MINUTE.incrementAndGet();
			}, 60000, 60000); // reset rate caps each minute
		}
	}

	/**
	 * Takes one line from the world public chat budget (FakePlayerMaxPublicChatsPerMinute) for a line that is not a town fake's:
	 * the living bot shouts (FPC-406) share the cap with the town fakes, so the two together never flood the channels.
	 * @return whether the line may go out this minute
	 */
	public static boolean reservePublicChat()
	{
		startMinuteReset(); // works with the town fakes' chat off too
		return tryReserve(MESSAGES_THIS_MINUTE, FakePlayersConfig.FAKE_PLAYER_MAX_PUBLIC_CHATS_PER_MINUTE);
	}

	/**
	 * Like {@link #reservePublicChat()}, for free chat (FPC-415): it only takes a slot while at least one more stays free
	 * this minute, so free chat can never use up the room an event shout needs.
	 * @return whether the slot was taken
	 */
	public static boolean reserveSparePublicChat()
	{
		startMinuteReset();
		return tryReserve(MESSAGES_THIS_MINUTE, FakePlayersConfig.FAKE_PLAYER_MAX_PUBLIC_CHATS_PER_MINUTE - 1);
	}

	/** Post one spontaneous trade line after a jittered delay, then reschedule itself for the next one. */
	private void scheduleAmbientTrade()
	{
		ThreadPool.schedule(() ->
		{
			runBrainWork(this::ambientTradeChat);
			scheduleAmbientTrade();
		}, jitteredDelay(AMBIENT_TRADE_BASE_MS));
	}

	/** Post one spontaneous shout line after a jittered delay, then reschedule itself for the next one. */
	private void scheduleAmbientShout()
	{
		ThreadPool.schedule(() ->
		{
			runBrainWork(this::ambientShoutChat);
			scheduleAmbientShout();
		}, jitteredDelay(AMBIENT_SHOUT_BASE_MS));
	}
	
	// Called from ChatTrade when a real player uses trade (+) chat.
	public void overheardTradeChat(Player speaker, String text)
	{
		if (SOCIAL_ENABLED && (speaker != null) && !speaker.isBotIgnored() && (text != null) && !text.isEmpty())
		{
			final LivingShoutReplies living = _livingShoutReplies;
			if ((living != null) && living.takesClanRecruit(speaker, text))
			{
				return; // a clan recruiting line (FPC-760): clanless living bots whisper the player
			}
			// A WTS/WTB ad may make one relevant bot PM the player to set up a real trade. The responder
			// calls the LLM (to read slang) so it runs off-thread; plain banter handles everything else.
			final boolean isAd = FakePlayersConfig.TRADE_AD_PARSER_V2 ? (FakePlayerChatParsing.parseTradeAd(text) != null) : TRADE_AD.matcher(text).find();
			if (isAd)
			{
				final Player who = speaker;
				scheduleBrainWork(() -> respondToTradeAd(who, text), Rnd.get(FakePlayersConfig.TRADE_AD_REPLY_MIN_MS, FakePlayersConfig.TRADE_AD_REPLY_MAX_MS));
			}
			else if (!maybeResolveClarify(speaker, text, null))
			{
				reactToChat(speaker, speaker.getName(), text, false, "TRADE");
			}
		}
	}

	// Matches a trade ad and captures the direction (sell/buy) plus the item phrase after it.
	// Pattern + quantity parsing live in FakePlayerChatParsing (unit-tested there); aliased so call sites are unchanged.
	private static final Pattern TRADE_AD = FakePlayerChatParsing.TRADE_AD;

	// ---- WTS/WTB reliability state ------------------------------------------------------------------------------

	/** One item a player wants to trade: the template, the enchant (linked or written as +N), and the stack they own. */
	private static final class TradeRequest
	{
		final ItemTemplate item;
		final int enchant;
		final int linkedCount; // 0 = not a linked item
		final String phrase; // the words that belong to this item (amount / price live here)

		TradeRequest(ItemTemplate item, int enchant, int linkedCount, String phrase)
		{
			this.item = item;
			this.enchant = enchant;
			this.linkedCount = linkedCount;
			this.phrase = phrase == null ? "" : phrase;
		}
	}

	private enum DealOutcome
	{
		OK,
		NO_BOT,
		NO_STOCK,
		PLAYER_CAP,
		GLOBAL_CAP,
		RACE
	}

	/** A "which one did you mean?" the bot asked, waiting for the player's pick. */
	private static final class PendingClarify
	{
		final String botName;
		final boolean selling;
		final List<Integer> itemIds;
		final String phrase;
		final int enchant;
		final String question;
		volatile long expire;

		PendingClarify(String botName, boolean selling, List<Integer> itemIds, String phrase, int enchant, String question, long expire)
		{
			this.botName = botName;
			this.selling = selling;
			this.itemIds = itemIds;
			this.phrase = phrase;
			this.enchant = enchant;
			this.question = question;
			this.expire = expire;
		}
	}

	private static final long CLARIFY_TTL_MS = 120_000;
	// FPC-190: one queue per player, so an ad with two ambiguous items asks about them one at a time instead of the
	// second question overwriting the first. Only the head of the queue is being asked.
	private static final Map<String, java.util.ArrayDeque<PendingClarify>> PENDING_CLARIFY = new ConcurrentHashMap<>();
	// Enchant level of the item an active deal is about, keyed like ACTIVE_DEALS (enchant is not part of the brain context).
	private static final Map<String, Integer> DEAL_ENCHANT = new ConcurrentHashMap<>();
	// Per-player offer timestamps (last minute), for the per-player cap.
	private static final Map<String, java.util.ArrayDeque<Long>> PLAYER_OFFER_TIMES = new ConcurrentHashMap<>();
	// FPC-197: per-player ad timestamps (last minute), checked before any brain call so ad spam cannot run up ITEM calls.
	private static final Map<String, java.util.ArrayDeque<Long>> PLAYER_AD_TIMES = new ConcurrentHashMap<>();
	private static final long RATE_WINDOW_MS = 60_000;

	/**
	 * Takes one slot in a per-player rolling one-minute window. The whole check runs inside {@code compute}, so it is
	 * atomic per player, and an emptied window is removed from the map (FPC-196).
	 */
	private static boolean tryReserveWindow(Map<String, java.util.ArrayDeque<Long>> windows, String playerName, int limit)
	{
		final long now = System.currentTimeMillis();
		final boolean[] reserved = { false };
		windows.compute(playerName.toLowerCase(), (k, times) ->
		{
			final java.util.ArrayDeque<Long> window = (times == null) ? new java.util.ArrayDeque<>() : times;
			pruneWindow(window, now);
			if (window.size() < limit)
			{
				window.addLast(now);
				reserved[0] = true;
			}
			return window.isEmpty() ? null : window;
		});
		return reserved[0];
	}

	private static void pruneWindow(java.util.ArrayDeque<Long> window, long now)
	{
		while (!window.isEmpty() && ((now - window.peekFirst()) > RATE_WINDOW_MS))
		{
			window.pollFirst();
		}
	}

	private static boolean tryReservePlayerOffer(String playerName)
	{
		return tryReserveWindow(PLAYER_OFFER_TIMES, playerName, FakePlayersConfig.TRADE_AD_OFFERS_PER_PLAYER_PER_MINUTE);
	}

	private static void refundPlayerOffer(String playerName)
	{
		PLAYER_OFFER_TIMES.computeIfPresent(playerName.toLowerCase(), (k, times) ->
		{
			times.pollLast();
			return times.isEmpty() ? null : times;
		});
	}

	/** FPC-197: ads a player may post per minute before the bots stop reading them (twice the offer cap, at least 6). */
	private static int adsPerPlayerPerMinute()
	{
		return Math.max(6, FakePlayersConfig.TRADE_AD_OFFERS_PER_PLAYER_PER_MINUTE * 2);
	}

	/** FPC-196: drops expired rate-limit windows and expired clarify questions, so the maps cannot keep stale players. */
	private static void sweepTradeState()
	{
		final long now = System.currentTimeMillis();
		for (Map<String, java.util.ArrayDeque<Long>> windows : List.of(PLAYER_OFFER_TIMES, PLAYER_AD_TIMES))
		{
			for (String key : windows.keySet())
			{
				windows.computeIfPresent(key, (k, times) ->
				{
					pruneWindow(times, now);
					return times.isEmpty() ? null : times;
				});
			}
		}
		for (String key : PENDING_CLARIFY.keySet())
		{
			PENDING_CLARIFY.computeIfPresent(key, (k, queue) ->
			{
				final PendingClarify head = queue.peekFirst();
				return ((head == null) || (now > head.expire)) ? null : queue;
			});
		}
	}

	/**
	 * Tells the player why nothing happened, instead of silence. A nearby bot says it in character; with no bot in
	 * range it is a plain system line. No-op when status replies are switched off.
	 */
	private void tradeStatus(Player player, String botLine, String systemLine)
	{
		if (!FakePlayersConfig.TRADE_AD_STATUS_REPLIES || (player == null))
		{
			return;
		}
		final Npc bot = FakePlayerBehaviorManager.getInstance().pickTradeResponder(player);
		if (bot != null)
		{
			sendChat(player, bot.getName(), botLine);
		}
		else
		{
			player.sendMessage("[Trade] " + systemLine);
		}
	}

	private void statusForOutcome(Player player, DealOutcome outcome, String itemName)
	{
		switch (outcome)
		{
			case NO_BOT:
			{
				tradeStatus(player, "give me a sec, nobody free to deal rn - try again in a minute", "No trader is free nearby right now. Try again in a minute.");
				break;
			}
			case NO_STOCK:
			{
				tradeStatus(player, "cant set that one up rn - " + itemName, "A trader could not set up a deal for " + itemName + ".");
				break;
			}
			case PLAYER_CAP:
			{
				// FPC-195: the cap counts offers started in the last minute; finishing an offer does not free a slot.
				tradeStatus(player, "slow down, too many offers this minute - try again shortly", "You started too many trade offers this minute. Try again shortly.");
				break;
			}
			case GLOBAL_CAP:
			{
				tradeStatus(player, "bit busy rn, ask again in a min", "Traders are busy. Ask again in a minute.");
				break;
			}
			case RACE:
			{
				tradeStatus(player, "sorry someone got me first, ask again", "That trader just got busy. Ask again.");
				break;
			}
			default:
			{
				break;
			}
		}
	}

	private static final class Resolution
	{
		ItemTemplate item; // resolved, tradeable
		List<ItemTemplate> options; // ambiguous: several equally close matches
		ItemTemplate known; // a real item the bots do not trade
	}

	private Resolution resolvePiece(String piece, String adText)
	{
		final Resolution r = new Resolution();
		final String raw = piece.replaceAll("[0-9]+(k|kk)?", " ").replaceAll("[^a-zA-Z ]", " ").trim();
		// Stage 0: the player typed an item's whole name: take it as written. The brain's reading could turn it into a
		// different item (Blue Wolf Breastplate read as Blue Wolf Breastplate Part).
		r.item = FakePlayerStoreFactory.findExactItemByName(raw);
		if (r.item != null)
		{
			return r;
		}
		// Stage 1: ask the AI to turn shorthand ("ssd") or a typo into a plain item name; fall back to the raw words.
		final String aiName = askBrainItem(adText);
		// Stage 2: ground whatever we got to a real datapack item (deterministic search).
		if (aiName != null)
		{
			r.item = FakePlayerStoreFactory.findItemByName(aiName);
		}
		if (r.item == null)
		{
			if (FakePlayersConfig.TRADE_AD_CLARIFY)
			{
				final List<ItemTemplate> close = FakePlayerStoreFactory.findCloseMatches(raw, 3);
				if (close.size() > 1)
				{
					r.options = close;
					return r;
				}
				if (close.size() == 1)
				{
					r.item = close.get(0);
					return r;
				}
			}
			else
			{
				r.item = FakePlayerStoreFactory.findItemByName(raw);
			}
		}
		if (r.item == null)
		{
			// The player named a real item that bots simply do not trade (not in the allow-list): hint that it will
			// not sell, in-character, instead of silent banter. A phrase that names no real item falls through.
			r.known = (aiName == null) ? null : FakePlayerStoreFactory.findKnownItemByName(aiName);
			if (r.known == null)
			{
				r.known = FakePlayerStoreFactory.findKnownItemByName(raw);
			}
		}
		return r;
	}

	/**
	 * Handles a WTS/WTB ad (off the network thread): reads the ad (linked items first, then the AI and the item
	 * search), then arms one nearby roaming bot per item to PM the player, walk to a meet spot, and open a real store
	 * on arrival. Every dead end tells the player why instead of staying silent (when status replies are on).
	 */
	private void respondToTradeAd(Player player, String text)
	{
		if (player == null)
		{
			return;
		}
		final boolean selling;
		final String phrase;
		List<Integer> linkedIds = new ArrayList<>();
		if (FakePlayersConfig.TRADE_AD_PARSER_V2)
		{
			final FakePlayerChatParsing.TradeAd ad = FakePlayerChatParsing.parseTradeAd(text);
			if (ad == null)
			{
				return;
			}
			selling = ad.selling;
			phrase = ad.phrase;
			if (FakePlayersConfig.TRADE_AD_LINKED_ITEMS)
			{
				linkedIds = ad.linkedObjectIds;
			}
		}
		else
		{
			final Matcher matcher = TRADE_AD.matcher(text);
			if (!matcher.find())
			{
				return;
			}
			final String token = matcher.group(1).toLowerCase();
			selling = token.startsWith("wts") || token.startsWith("selling") || token.equals("s>");
			phrase = matcher.group(2);
		}
		sweepTradeState();
		// FPC-197: a cheap per-player ad limit before any brain call; spam beyond it is ignored quietly.
		if (!tryReserveWindow(PLAYER_AD_TIMES, player.getName(), adsPerPlayerPerMinute()))
		{
			return;
		}
		// A fresh ad supersedes any unanswered "which one?" from before.
		PENDING_CLARIFY.remove(player.getName().toLowerCase());
		if (TRADE_OFFERS_THIS_MINUTE.get() >= FakePlayersConfig.TRADE_AD_OFFERS_PER_MINUTE)
		{
			statusForOutcome(player, DealOutcome.GLOBAL_CAP, "");
			return;
		}

		final String cleanText = FakePlayerChatParsing.stripItemLinks(text);
		final List<TradeRequest> requests = new ArrayList<>();
		boolean handled = false; // some reply (no-sell hint / question / status) already went to the player

		// Linked items: exact id, enchant and stack, straight from the player's own inventory. Words beside the links
		// are read as items too (FPC-192), so "WTS [linked Sword], bsoe" handles both the sword and the bsoe.
		final int maxItems = FakePlayersConfig.TRADE_AD_PARSER_V2 ? FakePlayersConfig.TRADE_AD_MAX_ITEMS : 1;
		final List<String> pieces = (maxItems > 1) ? FakePlayerChatParsing.splitTradeItems(phrase, maxItems) : new ArrayList<>(List.of(phrase));
		final List<String> itemPieces = new ArrayList<>();
		final StringBuilder looseWords = new StringBuilder(); // amounts / prices that name no item
		for (String piece : pieces)
		{
			if (linkedIds.isEmpty() || FakePlayerChatParsing.hasItemWord(piece))
			{
				itemPieces.add(piece);
			}
			else
			{
				looseWords.append(' ').append(piece);
			}
		}
		final String linkedPhrase = (linkedIds.size() == 1) ? looseWords.toString().trim() : "";
		for (Integer objectId : linkedIds)
		{
			if (requests.size() >= maxItems)
			{
				break;
			}
			final org.l2jmobius.gameserver.model.item.instance.Item owned = player.getInventory().getItemByObjectId(objectId);
			if (owned == null)
			{
				continue; // not in their inventory: ignore the link, fall back to the words
			}
			final ItemTemplate template = owned.getTemplate();
			if (!FakePlayerStoreEligibility.isAllowed(template.getId()))
			{
				noSellHint(player, template, selling);
				handled = true;
				continue;
			}
			if (selling && owned.isEquipped())
			{
				tradeStatus(player, "take " + spokenItemName(template) + " off first and ask again", "Unequip " + spokenItemName(template) + " first, then post the ad again.");
				handled = true;
				continue;
			}
			requests.add(new TradeRequest(template, owned.getEnchantLevel(), (int) Math.min(Integer.MAX_VALUE, owned.getCount()), linkedPhrase));
		}

		final boolean multi = itemPieces.size() > 1;
		int unknown = 0;
		for (String piece : itemPieces)
		{
			if (requests.size() >= maxItems)
			{
				break;
			}
			// FPC-189: a written "+5" is the item's enchant; strip it so it is not read as an amount or a price.
			final int enchant = FakePlayersConfig.TRADE_AD_PARSER_V2 ? FakePlayerChatParsing.parseEnchant(piece) : 0;
			final String words = FakePlayersConfig.TRADE_AD_PARSER_V2 ? FakePlayerChatParsing.stripEnchant(piece) : piece;
			final String adText = (FakePlayersConfig.TRADE_AD_PARSER_V2 || multi) ? ((selling ? "WTS " : "WTB ") + words) : text;
			final Resolution r = resolvePiece(words, adText);
			if (r.item != null)
			{
				requests.add(new TradeRequest(r.item, enchant, 0, words));
			}
			else if (r.options != null)
			{
				askClarify(player, selling, r.options, words, enchant);
				handled = true;
			}
			else if (r.known != null)
			{
				noSellHint(player, r.known, selling);
				handled = true;
			}
			else
			{
				unknown++;
			}
		}
		if (requests.isEmpty() && !handled)
		{
			if (FakePlayersConfig.TRADE_AD_FORMAT_HINT && FakePlayersConfig.TRADE_AD_STATUS_REPLIES && (unknown > 0))
			{
				tradeStatus(player, "didnt catch the item - " + FakePlayerChatParsing.FORMAT_HINT, "Item not recognised - " + FakePlayerChatParsing.FORMAT_HINT);
			}
			else
			{
				reactToChat(player, player.getName(), text, false, "TRADE"); // nothing recognisable -> banter
			}
			return;
		}
		if (requests.isEmpty())
		{
			return;
		}

		DealOutcome firstFailure = null;
		String failedItem = "";
		int started = 0;
		for (TradeRequest request : requests)
		{
			final DealOutcome outcome = startTradeDeal(player, cleanText, selling, request, null);
			if (outcome == DealOutcome.OK)
			{
				started++;
			}
			else if (firstFailure == null)
			{
				firstFailure = outcome;
				failedItem = spokenItemName(request.item);
			}
		}
		if (firstFailure != null)
		{
			if (FakePlayersConfig.TRADE_AD_STATUS_REPLIES)
			{
				statusForOutcome(player, firstFailure, failedItem);
			}
			else if ((started == 0) && (firstFailure == DealOutcome.NO_BOT))
			{
				reactToChat(player, player.getName(), text, false, "TRADE"); // no roaming bot around -> banter
			}
		}
	}

	/**
	 * Claims a bot and sets up one deal for one item: stock, offer slot, the deal context the brain reads, and the
	 * opening line. Returns why it did not happen, so the caller can tell the player.
	 * @param preferredBot a bot that already spoke with the player and should make the offer, or {@code null}
	 */
	private DealOutcome startTradeDeal(Player player, String adText, boolean playerSelling, TradeRequest request, Npc preferredBot)
	{
		final ItemTemplate item = request.item;
		// A living bot that really has the item, or really wants it, answers first (FPC-634): its own goods or buy order at a
		// fixed price. Only a fresh ad for a plain (+0) item; the town fakes answer whatever it leaves.
		final LivingTradeAnswers living = _livingTradeAnswers;
		if ((living != null) && (preferredBot == null) && (request.enchant == 0))
		{
			final int wanted = parseTradeQuantity(FakePlayerChatParsing.stripStatedPrices(request.phrase), item);
			final long amount = (request.linkedCount > 0) ? ((wanted > 0) ? Math.min(wanted, request.linkedCount) : request.linkedCount) : Math.max(0, wanted);
			try
			{
				if (living.answerAd(player, playerSelling, item.getId(), amount))
				{
					return DealOutcome.OK;
				}
			}
			catch (Exception e)
			{
				LOGGER.warning(getClass().getSimpleName() + ": living bot trade answer failed: " + e.getMessage());
			}
		}
		// The town fakes' deals make their stock up from nothing, so they only answer while the town crowd stands
		// (FakePlayerTownCrowd). With it off the living bots alone trade.
		if (!FakePlayersConfig.FAKE_PLAYER_TOWN_CROWD)
		{
			return DealOutcome.NO_BOT;
		}
		// FPC-066: atomically claim the responder, so two concurrent trade ads cannot both select the same bot and set
		// up two deals (with two ACTIVE_DEALS entries) against one reservation. setupDeal below supersedes the claim.
		Npc bot = (preferredBot != null) ? FakePlayerBehaviorManager.getInstance().tryClaimSpecificTradeResponder(player, preferredBot) : null;
		if (bot == null)
		{
			bot = FakePlayerBehaviorManager.getInstance().tryClaimTradeResponder(player);
		}
		if (bot == null)
		{
			return DealOutcome.NO_BOT;
		}

		// Player selling -> bot buys it; player buying -> bot sells it.
		final int storeType = playerSelling ? PrivateStoreType.BUY.getId() : PrivateStoreType.SELL.getId();
		int requestedCount = parseTradeQuantity(FakePlayerChatParsing.stripStatedPrices(request.phrase), item);
		if (request.linkedCount > 0)
		{
			// A linked stack: with no amount named the bot takes the whole stack; never more than they hold.
			final int held = item.isStackable() ? request.linkedCount : 1;
			requestedCount = playerSelling ? ((requestedCount > 0) ? Math.min(requestedCount, held) : held) : requestedCount;
		}
		// Honor the price the player named in the ad ("wtb ssd 300 adena") when they gave one; the factory clamps it
		// into a sane band around the item's value, so the bot deals at the desired price without opening an exploit.
		// A bare quantity is never read as a price; 0 here means "no stated price", so the factory auto-prices.
		final int playerUnitPrice = FakePlayerChatParsing.parseTradeUnitPrice(request.phrase);
		// The requested enchant carries into the stock both ways: a WTB "+5" makes the bot sell a +5 piece (owner
		// decision, FPC-187 accepted), and a WTS "+5" only accepts a copy at exactly +5 (FPC-186).
		final int enchant = request.enchant;
		final List<FakePlayerStoreItem> stock = playerSelling ? FakePlayerStoreFactory.dealBuyStock(item.getId(), playerUnitPrice, requestedCount, enchant) : FakePlayerStoreFactory.dealSellStock(item.getId(), playerUnitPrice, requestedCount, enchant);
		if (stock.isEmpty())
		{
			FakePlayerBehaviorManager.getInstance().releaseTradeClaim(bot, player); // FPC-066: no deal after all, free the claim now
			return DealOutcome.NO_STOCK;
		}
		// FPC-021: reserve a trade-offer slot atomically before arming the bot and calling the brain, so concurrent
		// responders cannot all pass a check-then-increment and overshoot the per-minute offer cap.
		if (!tryReservePlayerOffer(player.getName()))
		{
			FakePlayerBehaviorManager.getInstance().releaseTradeClaim(bot, player);
			return DealOutcome.PLAYER_CAP;
		}
		if (!tryReserve(TRADE_OFFERS_THIS_MINUTE, FakePlayersConfig.TRADE_AD_OFFERS_PER_MINUTE))
		{
			refundPlayerOffer(player.getName());
			FakePlayerBehaviorManager.getInstance().releaseTradeClaim(bot, player); // FPC-066: offer cap hit, free the claim now
			return DealOutcome.GLOBAL_CAP;
		}
		final String title = FakePlayerStoreFactory.title(playerSelling ? "BUY" : "SELL", stock);
		// Stash the deal terms and reserve the bot, but do NOT walk yet. The bot quotes a price and waits;
		// the player agrees (or haggles) and picks a meet spot over whisper. The whisper handler then walks
		// the bot once a [[MEET:spot]] is agreed, applying any haggled price from the [[SHOP:...]] tag.
		// FPC-078: only create the chat deal context and send the offer if the reservation actually took (the bot was
		// still ours). If setupDeal was refused (someone else's claim slipped in), free our claim and stay quiet.
		if (!FakePlayerBehaviorManager.getInstance().setupDeal(bot, player, storeType, stock, title))
		{
			FakePlayerBehaviorManager.getInstance().releaseTradeClaim(bot, player);
			refundPlayerOffer(player.getName());
			return DealOutcome.RACE;
		}

		final int unit = stock.get(0).getPrice();
		final int actualCount = stock.get(0).getCount();
		final String botSide = playerSelling ? "BUY" : "SELL";
		// A stackable good with no amount named: ask how many rather than pushing a random stack, and reflect the
		// answer in the real shop later (see the whisper handler). A non-stackable is always a single piece.
		final boolean needsCount = item.isStackable() && (requestedCount <= 0);
		final String unitText = FakePlayerStorePricing.priceText(unit);
		// "each" fits only a per-unit deal: a stackable good whose amount is still open, or more than one piece. A
		// single non-stackable item (a weapon, a piece of armor) is one flat price, so the bot must not say "400k
		// each" for one Artisan's Sword.
		final boolean perUnit = needsCount || (actualCount > 1);
		final String eachWord = perUnit ? " each" : "";
		// The spoken name never carries the '*' Common Item marker (FPC-043/FPC-052), and it is what we store on the
		// deal, hand the brain, and match its reply against, so chat, X-Deal-Item and any SHOP re-resolution stay clean.
		final String itemName = spokenItemName(item);
		final String shownName = ((stock.get(0).getEnchant() > 0) ? ("+" + stock.get(0).getEnchant() + " ") : "") + itemName;
		// The opener only quotes a price and asks if they want to deal. The player already named the item in their
		// post, so the bot must not repeat it, and the meeting place is settled later (only after a price is agreed),
		// so the opener never asks where to meet (FPC-054).
		final String deal = needsCount //
			? ((playerSelling ? "buy their " : "sell them ") + shownName + " for about " + unitText
				+ " adena each; ask HOW MANY they want and state your price, and ask if they want to deal - do NOT"
				+ " repeat the item name (they already posted it), do NOT ask where to meet yet, and do not commit to"
				+ " an amount or to walking anywhere yet") //
			: ((playerSelling ? "buy their " : "sell them ")
				+ (actualCount > 1 ? (FakePlayerStorePricing.priceText(actualCount) + "x ") : "")
				+ shownName + " for about " + unitText + " adena" + eachWord
				+ (perUnit ? "" : " (a single item - state one flat price, do not say 'each')")
				+ "; state your price and ask if they want to deal - do NOT repeat the item name (they already posted"
				+ " it), do NOT ask where to meet yet, and do not commit to walking anywhere yet");
		final String fpcName = bot.getName();
		final BrainDealContext dealContext = new BrainDealContext(botSide, itemName, item.getId(), actualCount, unit, needsCount);
		final String key = dealKey(player.getName(), fpcName);
		ACTIVE_DEALS.put(key, dealContext);
		if (stock.get(0).getEnchant() > 0)
		{
			DEAL_ENCHANT.put(key, stock.get(0).getEnchant());
		}
		else
		{
			DEAL_ENCHANT.remove(key);
		}
		final String fallback = needsCount //
			? ("saw ur post - i " + (playerSelling ? "buy" : "sell") + " at " + unitText + " adena each, how many u want?") //
			: ("saw ur post - i can do " + unitText + " adena" + eachWord + ", wanna deal?");
		// FPC-073: the OFFER opener writes the (player, bot) conversation history that later WHISPER turns read, so it
		// must run on the SAME per-conversation lane as those whispers. If it stayed a bare inline brain call, a fast
		// follow-up whisper (already routed through the executor) could reach the brain and be appended to the shared
		// Python history before this opener is - reordering the very history those fixes protect. Route it through the
		// conversation executor keyed (player, bot-name), with the blocking call on the shared brain executor and a
		// guaranteed completion callback that releases the next queued turn on every path.
		final String convKey = BrainConversationExecutor.key(player.getName(), fpcName);
		final Npc offerBot = bot;
		BrainConversationExecutor.submit(convKey, onComplete -> BrainExecutor.runBrainWork(() ->
		{
			final String line = callBridge(fpcName, "OFFER", player.getName(), "", adText, nearestLocation(offerBot), deal, dealContext, BotIdentity.of(offerBot));
			// Prefer the model's natural line and fall back to the canned one only when it gave nothing. The store
			// Java opens always uses the authoritative item, and sanitize()/spokenItemName keep a corrupted name out
			// of chat, so trusting the line here costs at most an occasionally vague line, never a wrong deal.
			sendChat(player, fpcName, ((line == null) || line.isEmpty()) ? fallback : line);
		}, onComplete));
		// The offer slot was reserved atomically before the brain call (FPC-021); it is not counted again here.
		return DealOutcome.OK;
	}

	/**
	 * Asks the player which of several equally close items they meant, and remembers the question. With a question
	 * already open, this one waits in the player's queue and is asked once the first is answered (FPC-190).
	 */
	private void askClarify(Player player, boolean selling, List<ItemTemplate> options, String phrase, int enchant)
	{
		final Npc bot = FakePlayerBehaviorManager.getInstance().pickTradeResponder(player);
		if (bot == null)
		{
			tradeStatus(player, "", "Several items match '" + phrase + "' and no trader is free to ask which. Be more specific.");
			return;
		}
		final List<Integer> ids = new ArrayList<>();
		final StringBuilder question = new StringBuilder("which one - ");
		for (int i = 0; i < options.size(); i++)
		{
			ids.add(options.get(i).getId());
			question.append(i == 0 ? "" : (i == (options.size() - 1) ? " or " : ", ")).append(i + 1).append(") ").append(spokenItemName(options.get(i)));
		}
		question.append("?");
		final PendingClarify pending = new PendingClarify(bot.getName(), selling, ids, phrase, enchant, question.toString(), System.currentTimeMillis() + CLARIFY_TTL_MS);
		final boolean[] first = { false };
		PENDING_CLARIFY.compute(player.getName().toLowerCase(), (k, queue) ->
		{
			final java.util.ArrayDeque<PendingClarify> q = (queue == null) ? new java.util.ArrayDeque<>() : queue;
			first[0] = q.isEmpty();
			q.addLast(pending);
			return q;
		});
		if (first[0])
		{
			sendChat(player, pending.botName, pending.question);
		}
	}

	/**
	 * If the player has an open "which one?" and this message picks an option, carry on with that item, then ask the
	 * next queued question, if any. Returns {@code true} when the message was consumed as the answer.
	 * @param fromBot the bot the player whispered, or {@code null} for a trade-chat line
	 */
	private boolean maybeResolveClarify(Player player, String message, String fromBot)
	{
		if ((player == null) || (message == null))
		{
			return false;
		}
		final String key = player.getName().toLowerCase();
		final java.util.ArrayDeque<PendingClarify> queue = PENDING_CLARIFY.get(key);
		final PendingClarify pending = (queue == null) ? null : queue.peekFirst();
		if (pending == null)
		{
			return false;
		}
		if (System.currentTimeMillis() > pending.expire)
		{
			PENDING_CLARIFY.remove(key);
			return false;
		}
		if ((fromBot != null) && !fromBot.equalsIgnoreCase(pending.botName))
		{
			return false;
		}
		final List<String> names = new ArrayList<>();
		for (int id : pending.itemIds)
		{
			final ItemTemplate t = ItemData.getInstance().getTemplate(id);
			names.add(t == null ? "" : spokenItemName(t));
		}
		final int pick = FakePlayerChatParsing.pickClarifiedOption(message, names);
		if (pick < 0)
		{
			return false;
		}
		// Take this question off the queue (only if it is still the head) and move the next one up.
		final PendingClarify[] next = { null };
		PENDING_CLARIFY.computeIfPresent(key, (k, q) ->
		{
			if (q.peekFirst() == pending)
			{
				q.pollFirst();
			}
			next[0] = q.peekFirst();
			if (next[0] != null)
			{
				next[0].expire = System.currentTimeMillis() + CLARIFY_TTL_MS; // its clock starts when it is asked
			}
			return q.isEmpty() ? null : q;
		});
		if (next[0] != null)
		{
			sendChat(player, next[0].botName, next[0].question);
		}
		final ItemTemplate item = ItemData.getInstance().getTemplate(pending.itemIds.get(pick));
		if (item == null)
		{
			return true;
		}
		// FPC-191: an amount, price or enchant in the answer ("second one @150k") belongs to the deal; the pick words
		// themselves do not.
		final String answer = FakePlayerChatParsing.stripClarifyPick(FakePlayerChatParsing.stripItemLinks(message));
		final int enchant = (pending.enchant > 0) ? pending.enchant : FakePlayerChatParsing.parseEnchant(answer);
		final String phrase = (pending.phrase + " " + FakePlayerChatParsing.stripEnchant(answer)).trim();
		scheduleBrainWork(() ->
		{
			final Npc preferred = resolveBot(pending.botName);
			final String adText = (pending.selling ? "WTS " : "WTB ") + spokenItemName(item);
			final DealOutcome outcome = startTradeDeal(player, adText, pending.selling, new TradeRequest(item, enchant, 0, phrase), preferred);
			if (outcome != DealOutcome.OK)
			{
				statusForOutcome(player, outcome, spokenItemName(item));
			}
		}, Rnd.get(FakePlayersConfig.TRADE_AD_REPLY_MIN_MS, FakePlayersConfig.TRADE_AD_REPLY_MAX_MS));
		return true;
	}

	/**
	 * The item name as it should ever appear in chat: the '*' Common Item marker is a stock-data artefact, not part of
	 * the real name, so it is never spoken (FPC-043/FPC-052). Normal names pass through unchanged.
	 * @param item the deal item
	 * @return the name with any '*' folded to a space and runs of whitespace collapsed
	 */
	private static String spokenItemName(ItemTemplate item)
	{
		return item.getName().replace('*', ' ').replaceAll("\\s+", " ").trim();
	}

	/** Asks the brain to translate trade-chat shorthand into a plain item name; {@code null} if unclear. */
	/**
	 * Tells a player, in-character, that a real item they posted for trade is not something the bots deal, so it will
	 * not sell here. Java owns the fact (the item is outside the trade allow-list); a nearby bot only phrases it, via
	 * the brain's NOSELL mode, with a canned fallback when the brain is offline (FPC-052 follow-up).
	 * @param player the advertiser
	 * @param item the real item they named
	 * @param playerSelling {@code true} for a WTS (nobody buys it), {@code false} for a WTB (nobody sells it)
	 */
	private void noSellHint(Player player, ItemTemplate item, boolean playerSelling)
	{
		final Npc bot = FakePlayerBehaviorManager.getInstance().pickTradeResponder(player);
		if (bot == null)
		{
			if (FakePlayersConfig.TRADE_AD_STATUS_REPLIES)
			{
				player.sendMessage("[Trade] Traders here do not " + (playerSelling ? "buy " : "sell ") + spokenItemName(item) + ".");
			}
			return; // no bot nearby to answer - stay quiet in chat rather than force a line
		}
		final String fpcName = bot.getName();
		final String itemName = spokenItemName(item);
		final String side = playerSelling ? "SELL" : "BUY";
		final String line = callBridge(fpcName, "NOSELL", player.getName(), "", itemName, nearestLocation(bot), side, BotIdentity.of(bot));
		final String fallback = playerSelling //
			? ("nobody here's really buying " + itemName + " tbh") //
			: ("dont think anyone round here sells " + itemName);
		sendChat(player, fpcName, ((line == null) || line.isEmpty()) ? fallback : line);
	}

	private String askBrainItem(String adText)
	{
		final String reply = callBridge("", "ITEM", "", "", adText, "", "");
		if (reply == null)
		{
			return null;
		}
		final String name = reply.trim();
		return (name.isEmpty() || name.equalsIgnoreCase("none")) ? null : name;
	}

	/**
	 * Drops the stored structured trade context for a player/bot deal. Called when the deal lifecycle ends
	 * (store sold out / closed, meet hard-cap, grace timeout, or cancel - all funnel through the behavior
	 * manager's endMeet) so a finished deal's stale X-Deal-* terms never get injected into a later, unrelated
	 * whisper to the same bot. Safe no-op when there is no active deal for that pair.
	 * @param playerName the player the deal was with
	 * @param fpcName the bot that held the deal
	 */
	public void clearDeal(String playerName, String fpcName)
	{
		if ((playerName != null) && (fpcName != null))
		{
			ACTIVE_DEALS.remove(dealKey(playerName, fpcName));
			DEAL_ENCHANT.remove(dealKey(playerName, fpcName));
			CANCEL_ASKED.remove(dealKey(playerName, fpcName));
		}
	}

	// FPC-068: a deal whose current turn Java classified as REJECT or CLARIFY is being held in negotiation, so no
	// SHOP/MEET commit may happen this turn even if the player's message also carries a stray acceptance word (e.g.
	// "ok but can you do 5k?"). The deterministic counter decision outranks generic acceptance. counterDecision is
	// turn-local (maybeHandleCounterOffer clears a stale one when a turn carries no counteroffer).
	private static boolean isNegotiationHold(BrainDealContext deal)
	{
		return (deal != null) && ("REJECT".equals(deal.counterDecision) || "CLARIFY".equals(deal.counterDecision));
	}

	private static String dealKey(String playerName, String fpcName)
	{
		return ((playerName == null ? "" : playerName.trim().toLowerCase()) + "|" + (fpcName == null ? "" : fpcName.trim().toLowerCase()));
	}

	/**
	 * When a stackable deal is still waiting on an amount (the bot asked "how many?"), read the quantity the player
	 * just whispered and lock it into both the bot's pending stock and the shared deal context. Priced numbers are
	 * stripped first so "5k, 300 adena each" is read as 5000, not 300. Once set, the deal no longer needs a count,
	 * so the real shop opened at meet time (from {@code getPendingDealCount}) reflects the agreed amount. No-op when
	 * there is no pending deal, the deal already has a count, the item is not stackable, or no amount was stated.
	 */
	private void maybeSetDealCount(Player player, String fpcName, Npc bot, String message)
	{
		if ((bot == null) || (player == null) || (message == null))
		{
			return;
		}
		final String key = dealKey(player.getName(), fpcName);
		final BrainDealContext deal = ACTIVE_DEALS.get(key);
		if ((deal == null) || !deal.needsCount)
		{
			return;
		}
		final ItemTemplate item = ItemData.getInstance().getTemplate(deal.itemId);
		if ((item == null) || !item.isStackable())
		{
			return;
		}
		final int spoken = FakePlayerChatParsing.parseSpokenQuantity(FakePlayerChatParsing.stripStatedPrices(message));
		if (spoken == 0)
		{
			return; // no amount in this line - keep waiting / let the bot ask again
		}
		// A vague "some / a stack / whatever" answer means "a normal amount", so let the factory auto-size (0).
		final int requested = (spoken == FakePlayerChatParsing.SPOKEN_QUANTITY_DEFAULT) ? 0 : spoken;
		final boolean botSells = "SELL".equalsIgnoreCase(deal.side);
		final List<FakePlayerStoreItem> stock = botSells ? FakePlayerStoreFactory.dealSellStock(deal.itemId, deal.unitPrice, requested, DEAL_ENCHANT.getOrDefault(key, 0)) : FakePlayerStoreFactory.dealBuyStock(deal.itemId, deal.unitPrice, requested, DEAL_ENCHANT.getOrDefault(key, 0));
		if (stock.isEmpty())
		{
			return;
		}
		final int storeType = botSells ? PrivateStoreType.SELL.getId() : PrivateStoreType.BUY.getId();
		final String title = FakePlayerStoreFactory.title(botSells ? "SELL" : "BUY", stock);
		FakePlayerBehaviorManager.getInstance().updateDealStock(bot, storeType, stock, title);
		// Preserve any price already locked before the amount was known (FPC-040), so a price agreed first survives
		// this quantity turn. The stock was restocked at deal.unitPrice, so its price equals the locked price.
		ACTIVE_DEALS.put(key, new BrainDealContext(deal.side, deal.item, deal.itemId, stock.get(0).getCount(), stock.get(0).getPrice(), false, deal.priceLocked));
	}

	/**
	 * When an active deal has a settled amount and the player whispers a price counteroffer ("can you do 12k?",
	 * "make it 10k"), parse it deterministically and let Java - not the model - decide the outcome. A counter within
	 * the bot's haggle tolerance (see {@link FakePlayerChatParsing#acceptsCounter}) is ACCEPTED: the new price is
	 * locked into the deal and the store restocked at it. A counter beyond tolerance is REJECTED: the bot keeps its
	 * quoted price. Either way the decision is recorded on the deal so the brain SAYS it ("ye 12k works" /
	 * "nah, 14k's my price") instead of inventing an answer. This distinguishes "player proposed X" from "bot agreed
	 * to X"; a proposal alone never sets the charge. No-op when there is no deal, the amount is still pending, or the
	 * player named no price this turn.
	 */
	private void maybeHandleCounterOffer(Player player, String fpcName, Npc bot, String message)
	{
		if ((bot == null) || (player == null) || (message == null))
		{
			return;
		}
		final String key = dealKey(player.getName(), fpcName);
		final BrainDealContext deal = ACTIVE_DEALS.get(key);
		if (deal == null)
		{
			return;
		}
		final boolean botSells = "SELL".equalsIgnoreCase(deal.side);
		final int counter = FakePlayerChatParsing.parseCounterOffer(message);
		if (counter <= 0)
		{
			// No explicit price. A bare number with a price cue ("17?", "make it 17") is ambiguous with a plain
			// quantity, so Java never commits it (FPC-042): it records a CLARIFY with the plausible scaled value so
			// the bot asks the player to confirm instead of guessing or silently keeping the old price. A truly
			// ambiguous bare number (no cue) leaves the deal unchanged.
			final int bare = FakePlayerChatParsing.parseBareCounterCandidate(message);
			if (bare > 0)
			{
				final int candidate = FakePlayerChatParsing.scaleBareCounter(bare, deal.unitPrice);
				if ((candidate > 0) && (candidate != deal.unitPrice))
				{
					ACTIVE_DEALS.put(key, new BrainDealContext(deal.side, deal.item, deal.itemId, deal.count, deal.unitPrice, deal.needsCount, deal.priceLocked, "CLARIFY", candidate));
					return;
				}
			}
			// FPC-068: the negotiation decision is turn-local. With no counteroffer this turn, clear a stale
			// REJECT/CLARIFY from a previous turn so it cannot linger and wrongly veto a later accept or colour the
			// prompt. The persistent deal keeps its agreed price/quantity/lock; only "what happened this turn" resets.
			if (!deal.counterDecision.isEmpty())
			{
				ACTIVE_DEALS.put(key, new BrainDealContext(deal.side, deal.item, deal.itemId, deal.count, deal.unitPrice, deal.needsCount, deal.priceLocked, "", 0));
			}
			return;
		}
		// Java's negotiation decision. A counter equal to the current price is not a change, but is still an accept.
		if (!FakePlayerChatParsing.acceptsCounter(counter, deal.unitPrice, botSells))
		{
			// REJECT: hold the bot's quoted price, but record the refused counter so the brain declines and restates
			// the price rather than silently opening a store at the player's number.
			ACTIVE_DEALS.put(key, new BrainDealContext(deal.side, deal.item, deal.itemId, deal.count, deal.unitPrice, deal.needsCount, deal.priceLocked, "REJECT", counter));
			return;
		}
		if (counter == deal.unitPrice)
		{
			// ACCEPT at the price already on the deal: just lock it and mark accepted; no restock needed.
			ACTIVE_DEALS.put(key, new BrainDealContext(deal.side, deal.item, deal.itemId, deal.count, deal.unitPrice, deal.needsCount, true, "ACCEPT", counter));
			return;
		}
		// Exact-ACCEPT invariant (FPC-041): an accepted price must be exactly executable. A counter outside the economy
		// band would be silently clamped to a different number, so it is REJECTED here rather than accepted-then-changed.
		if (!FakePlayerStoreFactory.dealPriceWithinBand(deal.itemId, counter, botSells, DEAL_ENCHANT.getOrDefault(key, 0)))
		{
			ACTIVE_DEALS.put(key, new BrainDealContext(deal.side, deal.item, deal.itemId, deal.count, deal.unitPrice, deal.needsCount, deal.priceLocked, "REJECT", counter));
			return;
		}
		if (deal.needsCount)
		{
			// Price agreed before the amount (FPC-040): lock the exact in-band price now and keep waiting on the
			// quantity. No stack is built yet; maybeSetDealCount sizes it later at this locked price.
			ACTIVE_DEALS.put(key, new BrainDealContext(deal.side, deal.item, deal.itemId, deal.count, counter, true, true, "ACCEPT", counter));
			return;
		}
		// ACCEPT at a new in-band price: restock at exactly the agreed price (the clamp is a no-op here) and lock it.
		final List<FakePlayerStoreItem> stock = botSells ? FakePlayerStoreFactory.dealSellStock(deal.itemId, counter, deal.count, DEAL_ENCHANT.getOrDefault(key, 0)) : FakePlayerStoreFactory.dealBuyStock(deal.itemId, counter, deal.count, DEAL_ENCHANT.getOrDefault(key, 0));
		if (stock.isEmpty())
		{
			return;
		}
		final int storeType = botSells ? PrivateStoreType.SELL.getId() : PrivateStoreType.BUY.getId();
		final String title = FakePlayerStoreFactory.title(botSells ? "SELL" : "BUY", stock);
		FakePlayerBehaviorManager.getInstance().updateDealStock(bot, storeType, stock, title);
		ACTIVE_DEALS.put(key, new BrainDealContext(deal.side, deal.item, deal.itemId, stock.get(0).getCount(), stock.get(0).getPrice(), false, true, "ACCEPT", counter));
	}

	private static int parseTradeQuantity(String phrase, ItemTemplate item)
	{
		return FakePlayerChatParsing.parseTradeQuantity(phrase, (item != null) && item.isStackable());
	}
	
	// Called from ChatGeneral when a real player uses normal (say) chat.
	public void overheardSay(Player speaker, String text)
	{
		if (SOCIAL_ENABLED && (speaker != null) && !speaker.isBotIgnored() && (text != null) && !text.isEmpty())
		{
			reactToChat(speaker, speaker.getName(), text, false, "SAY");
		}
	}

	// Called from ChatShout when a real player uses shout (!) chat - the global world channel for chit-chat
	// and LFM/looking-for-party ads. Bots banter back or answer the call (party/raid mechanics are not wired
	// yet, so this is conversational fluff for now).
	public void overheardShout(Player speaker, String text)
	{
		if (!SOCIAL_ENABLED || (speaker == null) || speaker.isBotIgnored() || (text == null) || text.isEmpty())
		{
			return;
		}

		// A yes to a living bot's group offer ("me", "inv me", "im at Dion wh", FPC-436): that bot sends the invite, so the
		// line is not read as a party call or banter.
		final LivingShoutReplies offers = _livingShoutReplies;
		if ((offers != null) && offers.takesOfferYes(speaker.getName(), text))
		{
			return;
		}
		// A player recruiting for their clan ("Dawn is recruiting", "lfp to join my clan", FPC-760): clanless living bots whisper them, so the
		// line is not read as a party call or as a player looking for a clan.
		if ((offers != null) && offers.takesClanRecruit(speaker, text))
		{
			return;
		}

		// A player looking for a party to join ("lfp", "lfg", "lf pt", "lfp spellsinger 40": the class named is their own),
		// not for members: living bots with a seat free or near their level whisper them (FPC-775). It never hires phantoms.
		final LivingShoutReplies seekers = _livingShoutReplies;
		if ((seekers != null) && FakePlayerChatParsing.isPartySeek(text))
		{
			if (!seekers.seeksParty(speaker, text))
			{
				reactToPlayerShout(speaker, text); // nobody fits: plain banter, as before
			}
			return;
		}

		// LFM/LFP: a real player looking for party members. Parse the wanted roles and recruit a party that walks
		// over (works brain-off via keywords; with the brain online a free-form call is classified for its roles).
		// On a recruit we do NOT also run plain shout banter - the answer IS the bots showing up.
		final List<String> unresolved = new ArrayList<>();
		final List<String> impossible = new ArrayList<>();
		final List<Recruit> roles = parseLfp(text, unresolved, impossible);
		final int wantedLevel = parseLfpLevel(text); // optional "lvl 57"; 0 = match the recruiter's level
		if (!roles.isEmpty())
		{
			if (!FakePlayersConfig.FAKE_PLAYER_SHOUT_RECRUIT)
			{
				// Phantoms are not hired from shout (FPC-775): living bots of the wanted classes near the level ask to join.
				if ((seekers == null) || !seekers.recruits(speaker, roles, wantedLevel))
				{
					reactToPlayerShout(speaker, text);
				}
				return;
			}
			PhantomPartyManager.getInstance().recruitFromShout(speaker, roles, wantedLevel);
			if (!unresolved.isEmpty())
			{
				whisperRecruitClarification(speaker, unresolved); // recruited what we could read; ask about the garbled one(s)
			}
			if (!impossible.isEmpty())
			{
				whisperImpossibleCombos(speaker, impossible); // ... and call out any race/class combo that can't exist
			}
			return;
		}
		if (!impossible.isEmpty())
		{
			whisperImpossibleCombos(speaker, impossible); // nothing spawnable - tell them the combo doesn't exist
			if (!unresolved.isEmpty())
			{
				whisperRecruitClarification(speaker, unresolved);
			}
			return;
		}
		if (!unresolved.isEmpty())
		{
			whisperRecruitClarification(speaker, unresolved); // a party call whose class word(s) we couldn't read - ask, don't spawn a default
			return;
		}
		// A player looking for a group or a clan, with no class named (FPC-426): living bots that fit answer it themselves.
		final LivingShoutReplies living = _livingShoutReplies;
		if ((living != null) && living.takes(text))
		{
			reactToPlayerShout(speaker, text);
			living.groupAskWhispers(speaker, text); // a level ask ("any lvl 40 for pt?") also gets a couple of whispers to join (FPC-775)
			return;
		}
		if (looksLikeLfp(text))
		{
			final Player who = speaker;
			runBrainWork(() ->
			{
				final List<Recruit> aiRoles = askBrainLfp(text);
				if (!aiRoles.isEmpty() && !FakePlayersConfig.FAKE_PLAYER_SHOUT_RECRUIT)
				{
					final LivingShoutReplies bots = _livingShoutReplies;
					if ((bots == null) || !bots.recruits(who, aiRoles, wantedLevel))
					{
						reactToPlayerShout(who, text);
					}
				}
				else if (!aiRoles.isEmpty())
				{
					PhantomPartyManager.getInstance().recruitFromShout(who, aiRoles, wantedLevel);
				}
				else
				{
					reactToPlayerShout(who, text); // brain says it wasn't really an LFP -> normal banter
				}
			});
			return;
		}

		// Shout is a GLOBAL world channel, so a real player's shout should reach bots anywhere - not
		// just the (mostly store-vendor) crowd within SOCIAL_RANGE. Pull from a world-wide pool and
		// guarantee at least one bot answers a human.
		reactToPlayerShout(speaker, text);
	}

	// LFM/LFP triggers - a line must contain one of these to be treated as a party call (so ordinary chat that
	// happens to mention "tank" or "healer" is not mistaken for recruiting).
	/** @return {@code true} if the shout reads like a party call (has an LFM/LFP trigger). */
	private static boolean looksLikeLfp(String text)
	{
		return FakePlayerChatParsing.looksLikeLfp(text);
	}

	/** @return the level requested in an LFP shout (1-80), or 0 when none is given (match the recruiter). */
	private static int parseLfpLevel(String text)
	{
		return FakePlayerChatParsing.parseLfpLevel(text);
	}

	// Specific occupations a player can request by name ("shillien elder", "gladiator") OR by community alias
	// ("se", "wc", "ee"). An alias resolves to the EXACT class it means, so "lfm se" spawns a Shillien Elder and
	// "lfm wc" a Warcryer instead of the role's default class (an Elven Elder / a Prophet) - the tester's "aliases
	// give the wrong mob" bug. Matched longest-first so a multi-word class wins over a shorter substring.
	private static final Map<String, PlayerClass> CLASS_BY_NAME = new LinkedHashMap<>();
	private static final Pattern CLASS_PATTERN;
	// Single-word class names/aliases a one-typo fuzzy match may correct to, restricted to the DISTINCTIVE ones
	// (6+ letters) so an ordinary shout word is never mistaken for a class: e.g. "party"/"more"/"danger"/"fast"
	// stay clear of "pally"/"muse"/"dancer"/"fist". Generic role words ("tank", "dd", "healer") are matched only
	// exactly by PartyRole.fromToken - they are short, common, and easy to type, and fuzzing them collides with
	// everyday words. Multi-word class names ("shillien elder") are matched only exactly, by CLASS_PATTERN.
	private static final Set<String> CLASS_FUZZY;
	static
	{
		for (PlayerClass pc : PlayerClass.values())
		{
			// 2nd+ occupations plus the distinctive multi-word 1st classes (Palus Knight, Elven Knight, ...); generic
			// single-word 1st/base names stay race-flexible role tokens. Every match is level-adjusted at spawn time.
			if (PhantomManager.isRequestableByName(pc))
			{
				CLASS_BY_NAME.put(pc.name().toLowerCase().replace('_', ' '), pc);
			}
		}
		// Community aliases -> the exact class they name (the value must be a full-name key added just above).
		putClassAlias("pp", "prophet");
		putClassAlias("wc", "warcryer");
		putClassAlias("dc", "doomcryer");
		putClassAlias("ol", "overlord");
		putClassAlias("dom", "dominator");
		putClassAlias("ee", "elder"); // Elven Elder
		putClassAlias("se", "shillien elder");
		putClassAlias("shil", "shillien elder");
		putClassAlias("shillien", "shillien elder"); // in a support call "shillien" reads as Shillien Elder
		putClassAlias("bp", "bishop");
		putClassAlias("bish", "bishop");
		putClassAlias("card", "cardinal");
		putClassAlias("hiero", "hierophant");
		putClassAlias("eva", "eva saint");
		putClassAlias("evas", "eva saint");
		putClassAlias("muse", "sword muse");
		putClassAlias("sws", "swordsinger");
		putClassAlias("bd", "bladedancer");
		putClassAlias("spectral", "spectral dancer");
		// A bare "summoner" names the Warlock line (the Human one); the elf and dark elf lines are asked for by their own names.
		putClassAlias("summoner", "warlock");
		putClassAlias("summon", "warlock");
		// "spoiler" is what players ask for when they want a dwarf: it names the Bounty Hunter (Scavenger) line, and
		// the level walk resolves it to Scavenger / Bounty Hunter / Fortune Seeker for the party's level. This is the
		// only way a dwarf now joins as a damage dealer - the generic "dd" pool no longer rolls them (see DPS_RACES).
		putClassAlias("spoiler", "bounty hunter");
		putClassAlias("spoil", "bounty hunter");
		putClassAlias("bh", "bounty hunter");
		// Build the exact-match pattern from every key (names + aliases), longest first so a multi-word class wins
		// over a shorter substring. Trailing "s?" so a plural request ("2 bishops", "3 hawkeyes") still matches.
		final List<String> keys = new ArrayList<>(CLASS_BY_NAME.keySet());
		keys.sort((a, b) -> Integer.compare(b.length(), a.length()));
		final StringBuilder sb = new StringBuilder();
		for (String key : keys)
		{
			if (sb.length() > 0)
			{
				sb.append('|');
			}
			sb.append(Pattern.quote(key));
		}
		CLASS_PATTERN = Pattern.compile("\\b(" + sb + ")s?\\b", Pattern.CASE_INSENSITIVE);
		// Fuzzy targets: distinctive single-word class keys/aliases only (6+ letters).
		final Set<String> fuzzy = new HashSet<>();
		for (String key : CLASS_BY_NAME.keySet())
		{
			if ((key.indexOf(' ') < 0) && (key.length() >= 6))
			{
				fuzzy.add(key);
			}
		}
		CLASS_FUZZY = Set.copyOf(fuzzy);
	}

	/** Registers a community alias -&gt; the class named by an existing full-name key (no-op if the name is unknown). */
	private static void putClassAlias(String alias, String canonicalName)
	{
		final PlayerClass pc = CLASS_BY_NAME.get(canonicalName);
		if (pc != null)
		{
			CLASS_BY_NAME.put(alias, pc);
		}
	}

	/**
	 * Deterministically extracts the recruits a player is shouting for. Specific class names ("lfm 1 shillien
	 * elder") become that exact class; generic role words ("2 dd + healer") become level-appropriate roles.
	 * Numbers before a class/role repeat it. Empty when the line is not an explicit party call.
	 */
	private static List<Recruit> parseLfp(String text, List<String> unresolvedOut, List<String> impossibleOut)
	{
		final List<Recruit> recruits = new ArrayList<>();
		if (!looksLikeLfp(text))
		{
			return recruits;
		}
		// Phase 1: specific class names. Replace each match with spaces so phase 2 doesn't re-read its words
		// (e.g. "shillien elder" must not also count as a generic "elder").
		final StringBuilder working = new StringBuilder(text.toLowerCase());
		final Matcher matcher = CLASS_PATTERN.matcher(working.toString());
		while (matcher.find())
		{
			final PlayerClass pc = CLASS_BY_NAME.get(matcher.group(1).toLowerCase());
			if (pc != null)
			{
				final int count = countBefore(working, matcher.start());
				final PartyRole role = PhantomManager.roleForClass(pc);
				for (int i = 0; (i < count) && (recruits.size() < 8); i++)
				{
					recruits.add(new Recruit(role, pc.getId()));
				}
			}
			for (int i = matcher.start(); i < matcher.end(); i++)
			{
				working.setCharAt(i, ' ');
			}
		}

		// Phase 2: generic role words + one-typo tolerance on whatever text is left. The pure counting state machine
		// (level-token skipping, per-word counts) lives in FakePlayerChatParsing; here we resolve each token to a
		// class/role, forgive a single typo, and collect the ones that look like a garbled class so the caller can
		// ask instead of silently spawning a wrong default.
		for (FakePlayerChatParsing.RoleRequest request : FakePlayerChatParsing.parseRoleRequests(working.toString()))
		{
			final Recruit resolved = resolveRecruitToken(request.token);
			if (resolved != null)
			{
				// A race adjective ("elf archer") re-homes a GENERIC role recruit to that race; a specifically named
				// class (classId > 0) already carries its own race, so the adjective is ignored for it.
				final Race race = (resolved.classId == 0) ? raceFromToken(request.race) : null;
				// A generic "dd"/"dps" is re-rolled FRESH per slot, so a bulk request ("5 dd") fills with a varied mix
				// of races and archetypes instead of N identical clones (Trello #11). A specifically named class or an
				// exact role word keeps its identity across the count ("5 gladiators" stays five gladiators).
				if (isGenericDd(request.token))
				{
					// An explicit race with no damage archetype at all (can't happen for a real race) is called out.
					if ((race != null) && (PhantomManager.randomDpsForRace(race) == null))
					{
						if (impossibleOut != null)
						{
							impossibleOut.add(comboLabel(request.race, resolved.role));
						}
						continue;
					}
					for (int i = 0; (i < request.count) && (recruits.size() < 8); i++)
					{
						final Recruit dd = PhantomManager.rollDpsRecruit(race);
						if (dd != null)
						{
							recruits.add(dd);
						}
					}
					continue;
				}
				final PartyRole role = resolved.role;
				if ((race != null) && !PhantomManager.comboExists(race, role))
				{
					// A specific impossible archetype (e.g. "orc archer") is called out, not spawned in the wrong race.
					if (impossibleOut != null)
					{
						impossibleOut.add(comboLabel(request.race, role));
					}
					continue;
				}
				final Recruit toAdd = (race != null) ? new Recruit(role, 0, race) : resolved;
				for (int i = 0; (i < request.count) && (recruits.size() < 8); i++)
				{
					recruits.add(toAdd);
				}
			}
			else if ((unresolvedOut != null) && looksLikeGarbledClass(request.token))
			{
				unresolvedOut.add(request.token); // close to a class/role but too garbled to be sure - ask, don't guess
			}
			// else: an ordinary non-role word ("cruma", "pls", "for") - ignore silently as before
		}
		return recruits;
	}

	/** Maps a parsed race adjective ("elf", "de", "dark_elf", ...) to the game Race, or {@code null} if unrecognised. */
	private static Race raceFromToken(String token)
	{
		if (token == null)
		{
			return null;
		}
		switch (token)
		{
			case "human":
			{
				return Race.HUMAN;
			}
			case "elf":
			case "elven":
			{
				return Race.ELF;
			}
			case "de":
			case "delf":
			case "darkelf":
			case "dark_elf":
			{
				return Race.DARK_ELF;
			}
			case "orc":
			case "orcish":
			{
				return Race.ORC;
			}
			case "dwarf":
			case "dwarven":
			{
				return Race.DWARF;
			}
			default:
			{
				return null;
			}
		}
	}

	/** A readable "&lt;race&gt; &lt;role&gt;" label for an impossible combo, used in the clarification shout. */
	private static String comboLabel(String raceToken, PartyRole role)
	{
		final String race = "dark_elf".equals(raceToken) ? "dark elf" : (raceToken == null ? "" : raceToken);
		return (race + " " + role.name().toLowerCase()).trim();
	}

	/** @return {@code true} if a token is a generic "any damage dealer" word (whose archetype can be re-rolled for a race). */
	private static boolean isGenericDd(String token)
	{
		return "dd".equals(token) || "dps".equals(token) || "damage".equals(token) || "dealer".equals(token);
	}

	/**
	 * Resolves one phase-2 recruit token to a specific recruit: an exact class name/alias (spawns that class), an
	 * exact generic role word (spawns the role's default class), or a single-typo correction of either. Plurals
	 * fall back to their singular. Returns {@code null} when the word names no class/role - the caller decides
	 * whether it is a garbled class worth a clarification, or just noise.
	 */
	private static Recruit resolveRecruitToken(String token)
	{
		// Exact class name/alias (phase 1 blanks these, but a plural or an alias by punctuation can survive).
		PlayerClass pc = classByNameOrSingular(token);
		if (pc != null)
		{
			return new Recruit(PhantomManager.roleForClass(pc), pc.getId());
		}
		// Exact generic role word.
		PartyRole role = roleByTokenOrSingular(token);
		if (role != null)
		{
			return new Recruit(role, 0); // 0 = the role's default level-appropriate class
		}
		// One-typo correction against the distinctive class names ("warcyer" -> "warcryer", "bishpo" -> "bishop").
		final String near = FakePlayerChatParsing.nearestWithin(token, CLASS_FUZZY, FakePlayerChatParsing.fuzzyBudget(token.length()));
		if (near != null)
		{
			pc = CLASS_BY_NAME.get(near);
			if (pc != null)
			{
				return new Recruit(PhantomManager.roleForClass(pc), pc.getId());
			}
		}
		return null;
	}

	private static PlayerClass classByNameOrSingular(String token)
	{
		PlayerClass pc = CLASS_BY_NAME.get(token);
		if ((pc == null) && (token.length() > 1) && token.endsWith("s"))
		{
			pc = CLASS_BY_NAME.get(token.substring(0, token.length() - 1));
		}
		return pc;
	}

	private static PartyRole roleByTokenOrSingular(String token)
	{
		PartyRole role = PartyRole.fromToken(token);
		if ((role == null) && (token.length() > 1) && token.endsWith("s"))
		{
			role = PartyRole.fromToken(token.substring(0, token.length() - 1));
		}
		return role;
	}

	/**
	 * @return {@code true} if an unresolved token is close enough to a distinctive class name to be a garbled
	 *         request worth a clarification whisper (rather than an ordinary word in the shout) - within one edit
	 *         over the auto-correct budget of a 6+ letter class name. Ordinary shout words ("party", "more",
	 *         "danger") stay clear of the distinctive class set, so they never trigger a spurious "which class?".
	 */
	private static boolean looksLikeGarbledClass(String token)
	{
		if ((token == null) || (token.length() < 4))
		{
			return false; // too short to tell a typo'd class from an ordinary word
		}
		return FakePlayerChatParsing.minDistance(token, CLASS_FUZZY) <= (FakePlayerChatParsing.fuzzyBudget(token.length()) + 1);
	}

	/** @return the count number immediately before position {@code pos} in the text (e.g. "2 dd" -> 2), else 1. */
	private static int countBefore(CharSequence text, int pos)
	{
		return FakePlayerChatParsing.countBefore(text, pos);
	}

	/** Asks the brain (LFP mode) to classify a free-form party call into role tokens; empty when it isn't one. */
	private List<Recruit> askBrainLfp(String text)
	{
		final List<Recruit> recruits = new ArrayList<>();
		final String reply = callBridge("", "LFP", "", "", text, "", "");
		if (reply == null)
		{
			return recruits;
		}
		// The brain answers with bare role words, so any race the player asked for ("lf dwarf dd") survives only in
		// the ORIGINAL text - carry it across or the request silently loses its race and spawns the wrong one.
		final Race race = soleRaceIn(text);
		for (String token : reply.toLowerCase().split("[^a-z]+"))
		{
			if (recruits.size() >= 8)
			{
				break;
			}
			// Same rule as the deterministic path (Trello #11): a generic "dd" is re-rolled FRESH per slot, so a
			// bulk call fills with a varied mix. Resolving it once through fromToken would pick ONE random
			// archetype for every slot - and would ignore the race, which is how "dwarf dd" produced an archer.
			if (isGenericDd(token))
			{
				final Recruit dd = PhantomManager.rollDpsRecruit(((race != null) && (PhantomManager.randomDpsForRace(race) != null)) ? race : null);
				if (dd != null)
				{
					recruits.add(dd);
				}
				continue;
			}
			final PartyRole role = PartyRole.fromToken(token);
			if (role != null)
			{
				// Honour the race only where that archetype actually exists for it (no orc archers).
				recruits.add(((race != null) && PhantomManager.comboExists(race, role)) ? new Recruit(role, 0, race) : new Recruit(role, 0));
			}
		}
		return recruits;
	}

	/** The one race adjective in a free-form party call ("lf dwarf dd"), or {@code null} if there is none or several. */
	private static Race soleRaceIn(String text)
	{
		Race found = null;
		for (String word : text.toLowerCase().split("[^a-z]+"))
		{
			final Race race = raceFromToken(word);
			if (race != null)
			{
				if ((found != null) && (found != race))
				{
					return null; // a mixed-race call - don't guess one for everybody
				}
				found = race;
			}
		}
		return found;
	}

	/**
	 * A nearby fake player whispers the recruiter to clarify the class word(s) the recruit parser couldn't read,
	 * rather than silently spawning the wrong "default" class. Handles the mixed case too: when a shout asked for
	 * several classes and only one or two were garbled, the readable ones are already being recruited and this only
	 * asks about the rest. Rate-limited like other public bot chatter; if no fake player is around to voice it, a
	 * plain "Party" system whisper still gives the player an answer.
	 */
	private void whisperRecruitClarification(Player speaker, List<String> tokens)
	{
		if ((speaker == null) || (tokens == null) || tokens.isEmpty())
		{
			return;
		}
		// FPC-021: reserve the message slot atomically instead of check-then-increment; this line always sends, so
		// the reserved slot is never released.
		if (!tryReserve(MESSAGES_THIS_MINUTE, FakePlayersConfig.FAKE_PLAYER_MAX_PUBLIC_CHATS_PER_MINUTE))
		{
			return;
		}
		final String line = recruitClarifyLine(tokens);
		final Npc voice = pickShoutResponder(speaker);
		if (voice != null)
		{
			sendChat(speaker, voice.getName(), line); // reuses the length-scaled "typing" whisper path
		}
		else
		{
			speaker.sendPacket(new CreatureSay(speaker, ChatType.WHISPER, "Party", line));
		}
	}

	/**
	 * Tells the recruiter, in a nearby fake player's voice, that a requested race/class combo can't exist (an Orc
	 * archer, an Elf buffer, a Dwarf mage), so nothing is silently spawned in the wrong race. Rate-limited like the
	 * other public bot chatter; falls back to a plain "Party" system whisper if no fake player is around to say it.
	 */
	private void whisperImpossibleCombos(Player speaker, List<String> combos)
	{
		if ((speaker == null) || (combos == null) || combos.isEmpty())
		{
			return;
		}
		// FPC-021: reserve the message slot atomically instead of check-then-increment; this line always sends.
		if (!tryReserve(MESSAGES_THIS_MINUTE, FakePlayersConfig.FAKE_PLAYER_MAX_PUBLIC_CHATS_PER_MINUTE))
		{
			return;
		}
		final List<String> shown = new ArrayList<>();
		for (String combo : combos)
		{
			if (!shown.contains(combo))
			{
				shown.add(combo);
			}
			if (shown.size() >= 3)
			{
				break;
			}
		}
		final StringBuilder sb = new StringBuilder();
		for (int i = 0; i < shown.size(); i++)
		{
			if (i > 0)
			{
				sb.append((i == (shown.size() - 1)) ? " or a " : ", a ");
			}
			sb.append(shown.get(i));
		}
		final String line = "there's no such thing as a " + sb + " m8, doesn't exist in this game";
		final Npc voice = pickShoutResponder(speaker);
		if (voice != null)
		{
			sendChat(speaker, voice.getName(), line);
		}
		else
		{
			speaker.sendPacket(new CreatureSay(speaker, ChatType.WHISPER, "Party", line));
		}
	}

	/** Builds the clarification line naming the class word(s) that couldn't be read (de-duped, at most three). */
	private static String recruitClarifyLine(List<String> tokens)
	{
		final List<String> shown = new ArrayList<>();
		for (String token : tokens)
		{
			if (!shown.contains(token))
			{
				shown.add(token);
			}
			if (shown.size() >= 3)
			{
				break;
			}
		}
		if (shown.size() == 1)
		{
			return "which class did you want? didn't catch '" + shown.get(0) + "'";
		}
		final StringBuilder sb = new StringBuilder();
		for (int i = 0; i < shown.size(); i++)
		{
			if (i > 0)
			{
				sb.append((i == (shown.size() - 1)) ? " or " : ", ");
			}
			sb.append('\'').append(shown.get(i)).append('\'');
		}
		return "which classes did you want? didn't catch " + sb;
	}

	/** Picks a fake player to voice a recruit clarification: one near the recruiter, else any online fake player. */
	private Npc pickShoutResponder(Player speaker)
	{
		final String speakerName = speaker.getName();
		final List<Npc> near = new ArrayList<>();
		World.getInstance().forEachVisibleObjectInRange(speaker, Npc.class, SOCIAL_RANGE, npc ->
		{
			if (npc.isFakePlayer() && !isStoreVendor(npc) && !npc.getName().equals(speakerName))
			{
				near.add(npc);
			}
		});
		if (!near.isEmpty())
		{
			return near.get(Rnd.get(near.size()));
		}
		final List<Npc> all = new ArrayList<>();
		final Set<String> seen = new HashSet<>();
		for (WorldObject object : World.getInstance().getVisibleObjects())
		{
			if (object.isNpc())
			{
				final Npc npc = object.asNpc();
				if (npc.isFakePlayer() && !isStoreVendor(npc) && !npc.getName().equals(speakerName) && seen.add(npc.getName()))
				{
					all.add(npc);
				}
			}
		}
		return all.isEmpty() ? null : all.get(Rnd.get(all.size()));
	}

	/**
	 * A real player shouted on the global '!' channel. Gather non-vendor fake players world-wide, then
	 * schedule a guaranteed first reply (the brain is told not to "pass" to a human) plus up to one extra
	 * bot on the usual chance. Bot-to-bot shout banter still flows through {@link #reactToChat} (local).
	 */
	private void reactToPlayerShout(Player speaker, String text)
	{
		// With free chat on, living bots answer a player's shout and the town fakes stay quiet, so it is never answered twice.
		final LivingShoutReplies living = _livingShoutReplies;
		if ((living != null) && living.answer(speaker.getName(), text, true, 0))
		{
			return;
		}
		townFakesAnswerShout(speaker.getName(), text);
	}

	/**
	 * The town fakes answer a real player's shout (when their public chat is on). Also the fallback when the living bot picked to answer gave no line
	 * (the brain was off or its line was dropped), so the shout is not left unanswered while the town fakes could have answered it.
	 * @param speakerName who shouted
	 * @param text what they shouted
	 */
	public void townFakesAnswerShout(String speakerName, String text)
	{
		if (MESSAGES_THIS_MINUTE.get() >= FakePlayersConfig.FAKE_PLAYER_MAX_PUBLIC_CHATS_PER_MINUTE)
		{
			return;
		}
		final List<Npc> bots = new ArrayList<>();
		final Set<String> seenNames = new HashSet<>();
		for (WorldObject object : World.getInstance().getVisibleObjects()) // world-wide: shout is global
		{
			if (object.isNpc())
			{
				final Npc npc = object.asNpc();
				// Dedupe by name; AFK store vendors stay silent.
				if (npc.isFakePlayer() && !isStoreVendor(npc) && !npc.getName().equals(speakerName) && seenNames.add(npc.getName()))
				{
					bots.add(npc);
				}
			}
		}
		if (bots.isEmpty())
		{
			return;
		}
		Collections.shuffle(bots);
		int repliers = 0;
		for (Npc bot : bots)
		{
			if (repliers >= MAX_REPLIERS)
			{
				break;
			}
			// The first eligible bot always answers a real player's shout; any extra rolls the normal chance.
			if ((repliers > 0) && (Rnd.get(100) >= REPLY_CHANCE_TO_PLAYER))
			{
				continue;
			}
			final int slot = repliers++;
			final Npc replier = bot;
			// Stagger extra repliers so a 2nd bot answers a few seconds after the 1st, not in lockstep.
			scheduleBrainWork(() -> botSpeaks(replier, speakerName, text, "SHOUT", true), Rnd.get(MIN_DELAY, MAX_DELAY) + ((long) slot * REPLY_STAGGER_MS));
		}
	}
	
	private void reactToChat(Creature origin, String speakerName, String text, boolean speakerIsBot, String channel)
	{
		// A message from a human (or an ambient seed) starts a fresh chain at depth 0.
		reactToChat(origin, speakerName, text, speakerIsBot, channel, 0);
	}

	private void reactToChat(Creature origin, String speakerName, String text, boolean speakerIsBot, String channel, int depth)
	{
		if (MESSAGES_THIS_MINUTE.get() >= FakePlayersConfig.FAKE_PLAYER_MAX_PUBLIC_CHATS_PER_MINUTE)
		{
			return; // throttle 3: global cap
		}
		// Chain leash: stop a bot-to-bot echo once it has run its allotted hops. Reactions to a human are never
		// gated here (depth is 0 for those), so players always get answered.
		if (speakerIsBot && (depth >= FakePlayersConfig.FAKE_PLAYER_BOT_CHAT_CHAIN_DEPTH))
		{
			return;
		}
		// Defense in depth: a content-free bot line must never become the seed of a new reaction chain, even if a
		// future caller reaches reactToChat directly instead of going through botSpeaks' pre-broadcast quality gate.
		if (speakerIsBot && isLowContentBanter(text))
		{
			return;
		}

		final int range = channel.equals("SAY") ? SAY_RANGE : SOCIAL_RANGE;
		final List<Npc> bots = new ArrayList<>();
		final Set<String> seenNames = new HashSet<>();
		World.getInstance().forEachVisibleObjectInRange(origin, Npc.class, range, npc ->
		{
			// Dedupe by name: several spawns can share one fake player name, but a given
			// character should answer a message only once. AFK store vendors stay silent.
			if (npc.isFakePlayer() && !isStoreVendor(npc) && (npc != origin) && !npc.getName().equals(speakerName) && seenNames.add(npc.getName()))
			{
				bots.add(npc);
			}
		});
		if (bots.isEmpty())
		{
			return;
		}
		
		final int chance = speakerIsBot ? FakePlayersConfig.FAKE_PLAYER_BOT_CHAT_REPLY_CHANCE : REPLY_CHANCE_TO_PLAYER;
		Collections.shuffle(bots);
		int repliers = 0;
		for (Npc bot : bots)
		{
			if (repliers >= MAX_REPLIERS)
			{
				break;
			}
			if (Rnd.get(100) >= chance) // throttles 1 & 2
			{
				continue;
			}
			final int slot = repliers++;
			final Npc replier = bot;
			// Stagger extra repliers so a 2nd bot answers a few seconds after the 1st, not in lockstep.
			scheduleBrainWork(() -> botSpeaks(replier, speakerName, text, channel, !speakerIsBot, depth), Rnd.get(MIN_DELAY, MAX_DELAY) + ((long) slot * REPLY_STAGGER_MS));
		}
	}

	private void botSpeaks(Npc bot, String speakerName, String overheard, String channel, boolean human)
	{
		botSpeaks(bot, speakerName, overheard, channel, human, 0);
	}

	private void botSpeaks(Npc bot, String speakerName, String overheard, String channel, boolean human, int depth)
	{
		if (!publicChatOn(channel))
		{
			return; // FakePlayerPublicChat / FakePlayerTradeChat = False: town fakes say nothing there (whispers and stores go on)
		}
		if (MESSAGES_THIS_MINUTE.get() >= FakePlayersConfig.FAKE_PLAYER_MAX_PUBLIC_CHATS_PER_MINUTE)
		{
			return;
		}
		// SAY is local: don't waste an LLM call if no player is close enough to hear it.
		if (channel.equals("SAY") && !hasPlayerInRange(bot, SAY_RANGE))
		{
			return;
		}
		// FPC-021: reserve a message slot atomically BEFORE the brain call, so concurrent brain workers cannot all
		// pass a check-then-increment and overshoot the per-minute cap. The slot is never refunded (see tryReserve):
		// an empty reply still consumes it, which bounds brain load and keeps the reservation window-safe.
		if (!tryReserve(MESSAGES_THIS_MINUTE, FakePlayersConfig.FAKE_PLAYER_MAX_PUBLIC_CHATS_PER_MINUTE))
		{
			return;
		}
		final String line = askBrainPublic(bot, speakerName, overheard, channel, human);
		if ((line == null) || line.isEmpty())
		{
			return; // nothing to say; the reserved slot stays consumed (no cross-window refund)
		}
		// A prompt telling the model to be meaningful is not an enforcement mechanism. Previously a bot could still
		// broadcast "yeah lol" / "same" / "lol classic" and only AFTER the player saw it would isLowContentBanter
		// prevent that weak line from spawning another bot reply. For autonomous/bot-to-bot chatter, reject the weak
		// line BEFORE broadcast. A reply to a real human is deliberately exempt because short answers such as "np",
		// "sure" or "omw" can be perfectly natural when directly answering a player.
		final boolean lowContent = isLowContentBanter(line);
		if (!human && lowContent)
		{
			return;
		}
		// Party talk on shout: a bot that answers a real player's party call takes that player's invite, and a bot that
		// shouts its own LFM takes an invite from anyone for a while.
		if (channel.equals("SHOUT") && human && (speakerName != null) && !speakerName.isEmpty() && (overheard != null) && FakePlayerChatParsing.looksLikeLfp(overheard))
		{
			notePartyAgreed(speakerName, bot.getName());
		}
		else if (channel.equals("SHOUTAMBIENT") && FakePlayerChatParsing.looksLikeLfp(line))
		{
			final long now = System.currentTimeMillis();
			prunePartyTalk(now);
			PARTY_OPEN.put(bot.getName().toLowerCase(), now + PARTY_AGREED_MS);
		}
		// Defer the broadcast by a length-scaled "typing" time so the line doesn't appear the instant the brain
		// returns, and follow-up bot banter only kicks off once the line is actually visible.
		ThreadPool.schedule(() ->
		{
			if (channel.equals("SAY"))
			{
				sendSayChat(bot, line);
			}
			else if (channel.startsWith("SHOUT"))
			{
				sendShoutChat(bot, line); // SHOUT and SHOUTAMBIENT broadcast to the global shout channel
			}
			else
			{
				sendTradeChat(bot, line); // TRADE and AMBIENT both broadcast to global trade
			}
			// The message slot was reserved atomically before the brain call (FPC-021); it is not counted again here.

			// Bot-to-bot banter (damped): let another bot pick this up only while the chain has hops left AND the
			// line actually carries substance. `lowContent` was calculated before broadcast: autonomous low-content
			// lines never reach this point, while a short human-directed reply may be visible but still must not seed a
			// bot echo chain. Ambient timers keep seeding fresh topics independently.
			if (!lowContent)
			{
				reactToChat(bot, bot.getName(), line, true, channel.equals("SAY") ? "SAY" : channel.startsWith("SHOUT") ? "SHOUT" : "TRADE", depth + 1);
			}
		}, typingDelayMillis(line));
	}

	/**
	 * A line that is only laughter, an emote, or a one-word acknowledgement ("xD", "lol classic", "sup dude") - too
	 * thin to be autonomous living-world chatter. Autonomous/bot-to-bot lines are now dropped before broadcast;
	 * human-directed replies are allowed through because a short answer can be natural, but they still cannot seed
	 * another bot reply.
	 * @param line the bot's outgoing chat line
	 * @return {@code true} when the line has fewer than two substantive words
	 */
	private static boolean isLowContentBanter(String line)
	{
		if ((line == null) || line.isBlank())
		{
			return true;
		}
		// Reduce to letters only (drops emojis, digits, punctuation), then count words that are not filler.
		final String[] words = line.toLowerCase().replaceAll("[^a-z]+", " ").trim().split("\\s+");
		int substantive = 0;
		for (String word : words)
		{
			if ((word.length() >= 2) && !LOW_CONTENT_TOKENS.contains(word))
			{
				substantive++;
			}
		}
		return substantive < 2;
	}
	
	private boolean hasPlayerInRange(Npc npc, int range)
	{
		final boolean[] found =
		{
			false
		};
		World.getInstance().forEachVisibleObjectInRange(npc, Player.class, range, player -> found[0] |= !player.isBotIgnored());
		return found[0];
	}

	private void sendTradeChat(Npc npc, String text)
	{
		final CreatureSay cs = new CreatureSay(npc, ChatType.TRADE, npc.getName(), text);
		for (Player player : World.getInstance().getPlayers()) // GLOBAL
		{
			player.sendPacket(cs);
		}
	}

	private void sendSayChat(Npc npc, String text)
	{
		final CreatureSay cs = new CreatureSay(npc, ChatType.GENERAL, npc.getName(), text);
		World.getInstance().forEachVisibleObjectInRange(npc, Player.class, SAY_RANGE, player -> player.sendPacket(cs)); // LOCAL
	}

	private void sendShoutChat(Npc npc, String text)
	{
		final CreatureSay cs = new CreatureSay(npc, ChatType.SHOUT, npc.getName(), text);
		for (Player player : World.getInstance().getPlayers()) // GLOBAL world channel
		{
			player.sendPacket(cs);
		}
	}
	
	/**
	 * All non-vendor fake players in the world - the pool allowed to post ambient trade/shout. Trade and shout
	 * are broadcast to every player globally, so the speaker no longer has to be standing next to someone; drawing
	 * world-wide keeps global chat alive even when the only player is off in a hunting zone with no bots nearby.
	 */
	private List<Npc> collectAmbientSpeakers()
	{
		final List<Npc> bots = new ArrayList<>();
		for (WorldObject object : World.getInstance().getVisibleObjects())
		{
			if (object.isNpc())
			{
				final Npc npc = object.asNpc();
				if (npc.isFakePlayer() && !isStoreVendor(npc))
				{
					bots.add(npc);
				}
			}
		}
		return bots;
	}

	/**
	 * @param channel SAY, SHOUT, SHOUTAMBIENT, TRADE or AMBIENT (trade)
	 * @return whether the town fakes may talk there: FakePlayerPublicChat opens every channel, FakePlayerTradeChat opens trade alone
	 */
	private static boolean publicChatOn(String channel)
	{
		final boolean trade = !"SAY".equals(channel) && !channel.startsWith("SHOUT");
		return FakePlayersConfig.FAKE_PLAYER_PUBLIC_CHAT || (trade && FakePlayersConfig.FAKE_PLAYER_TRADE_CHAT);
	}

	private void ambientTradeChat()
	{
		if (!SOCIAL_ENABLED || !publicChatOn("AMBIENT") || (MESSAGES_THIS_MINUTE.get() >= FakePlayersConfig.FAKE_PLAYER_MAX_PUBLIC_CHATS_PER_MINUTE))
		{
			return;
		}
		if (World.getInstance().getPlayers().isEmpty())
		{
			return; // nobody online to hear it
		}
		final List<Npc> bots = collectAmbientSpeakers();
		if (!bots.isEmpty())
		{
			botSpeaks(bots.get(Rnd.get(bots.size())), "", "", "AMBIENT", false);
		}
	}

	/** Spontaneous shout: a random bot posts global chit-chat or an LFM/looking-for-party ad now and then. */
	private void ambientShoutChat()
	{
		if (!SOCIAL_ENABLED || !FakePlayersConfig.FAKE_PLAYER_PUBLIC_CHAT || (MESSAGES_THIS_MINUTE.get() >= FakePlayersConfig.FAKE_PLAYER_MAX_PUBLIC_CHATS_PER_MINUTE))
		{
			return;
		}
		if (World.getInstance().getPlayers().isEmpty())
		{
			return; // nobody online to hear it
		}
		final List<Npc> bots = collectAmbientSpeakers();
		if (!bots.isEmpty())
		{
			botSpeaks(bots.get(Rnd.get(bots.size())), "", "", "SHOUTAMBIENT", false);
		}
	}
	
	private String askBrain(Player player, String fpcName, String message, Npc bot)
	{
		// Tell the brain whether this bot is walking to or waiting at a meet with this player, so "where are u" gets a
		// truthful answer instead of a guess from the town name.
		final FakePlayerBehaviorManager behavior = FakePlayerBehaviorManager.getInstance();
		final String meetState = behavior.getMeetState(bot, player);
		final String meetSpot = meetState.isEmpty() ? "" : behavior.getMeetSpot(bot);
		return callBridge(fpcName, "WHISPER", player.getName(), "", message, nearestLocation(bot), "", false, ACTIVE_DEALS.get(dealKey(player.getName(), fpcName)), BotIdentity.of(bot), meetState, meetSpot);
	}

	private String askBrainPublic(Npc bot, String speakerName, String overheard, String mode, boolean human)
	{
		return callBridge(bot.getName(), mode, "", speakerName, overheard, nearestLocation(bot), "", human, BotIdentity.of(bot));
	}

	private String callBridge(String fpcName, String mode, String playerName, String speakerName, String body, String location, String deal)
	{
		// Utility calls (ITEM / LFP) carry no bot identity.
		return callBridge(fpcName, mode, playerName, speakerName, body, location, deal, (BotIdentity) null);
	}

	private String callBridge(String fpcName, String mode, String playerName, String speakerName, String body, String location, String deal, BotIdentity identity)
	{
		return callBridge(fpcName, mode, playerName, speakerName, body, location, deal, false, null, identity);
	}

	private String callBridge(String fpcName, String mode, String playerName, String speakerName, String body, String location, String deal, BrainDealContext dealContext, BotIdentity identity)
	{
		return callBridge(fpcName, mode, playerName, speakerName, body, location, deal, false, dealContext, identity);
	}

	private String callBridge(String fpcName, String mode, String playerName, String speakerName, String body, String location, String deal, boolean human, BotIdentity identity)
	{
		return callBridge(fpcName, mode, playerName, speakerName, body, location, deal, human, null, identity);
	}

	private String callBridge(String fpcName, String mode, String playerName, String speakerName, String body, String location, String deal, boolean human, BrainDealContext dealContext, BotIdentity identity)
	{
		return callBridge(fpcName, mode, playerName, speakerName, body, location, deal, human, dealContext, identity, "", "");
	}

	private String callBridge(String fpcName, String mode, String playerName, String speakerName, String body, String location, String deal, boolean human, BrainDealContext dealContext, BotIdentity identity, String meetState, String meetSpot)
	{
		return callBridge(fpcName, mode, playerName, speakerName, body, location, deal, human, dealContext, identity, meetState, meetSpot, null);
	}

	private String callBridge(String fpcName, String mode, String playerName, String speakerName, String body, String location, String deal, boolean human, BrainDealContext dealContext, BotIdentity identity, String meetState, String meetSpot, String activity)
	{
		return callBridge(fpcName, mode, playerName, speakerName, body, location, deal, human, dealContext, identity, meetState, meetSpot, activity, null);
	}

	private String callBridge(String fpcName, String mode, String playerName, String speakerName, String body, String location, String deal, boolean human, BrainDealContext dealContext, BotIdentity identity, String meetState, String meetSpot, String activity, String livingMemory)
	{
		if (System.currentTimeMillis() < _brainDownUntil)
		{
			return null; // the brain was unreachable moments ago: the caller says its prewritten line now
		}
		try
		{
			final HttpRequest.Builder builder = HttpRequest.newBuilder() //
				.uri(URI.create(BRAIN_URL)) //
				.timeout(Duration.ofSeconds(BRAIN_TIMEOUT_SECONDS)) //
				.header("X-FPC", fpcName) //
				.header("X-Mode", mode) //
				.header("X-Player", playerName) //
				.header("X-Speaker", speakerName) //
				.header("X-Location", location == null ? "" : location) //
				.header("X-Deal", deal == null ? "" : deal) //
				.header("X-Human", human ? "true" : "false") //
				.header("X-Meet-State", meetState == null ? "" : meetState) //
				.header("X-Meet-Spot", meetSpot == null ? "" : meetSpot);

			if ((activity != null) && !activity.isEmpty())
			{
				builder.header("X-Activity", activity); // a Living Population bot: what it is really doing right now
			}
			if ((livingMemory != null) && !livingMemory.isEmpty())
			{
				// A living bot's mood, style, one remembered fact and its last whisper lines with this player (FPC-413), as
				// URL-encoded JSON: a header must be plain ASCII and player lines may not be.
				builder.header("X-Living-Memory", java.net.URLEncoder.encode(livingMemory, java.nio.charset.StandardCharsets.UTF_8));
			}
			if ((identity != null) && !identity.isEmpty())
			{
				builder.header("X-Bot-Level", identity.level);
				builder.header("X-Bot-Class", identity.clazz);
				builder.header("X-Bot-Race", identity.race);
				builder.header("X-Bot-Gear", identity.gear);
			}

			if (dealContext != null)
			{
				builder.header("X-Deal-Side", dealContext.side);
				builder.header("X-Deal-Item", dealContext.item);
				builder.header("X-Deal-Count", Integer.toString(dealContext.count));
				builder.header("X-Deal-Unit-Price", Integer.toString(dealContext.unitPrice));
				builder.header("X-Deal-Total-Price", Long.toString(dealContext.totalPrice));
				builder.header("X-Deal-Needs-Count", dealContext.needsCount ? "true" : "false");
				// Java's accept/reject decision on the player's last counteroffer, so the bot voices it (see the
				// brain's deal_note). Empty when no counter was made this turn.
				builder.header("X-Deal-Decision", dealContext.counterDecision == null ? "" : dealContext.counterDecision);
				builder.header("X-Deal-Last-Counter", Integer.toString(dealContext.lastCounter));
				// The worst price this bot would still settle at after haggling (lowest for a seller, highest for a buyer),
				// so a refusal can name the real number; and the enchant level of the item, if any.
				// FPC-188: the limit is kept inside the economy band, so the bot never names a price Java would reject.
				final Integer dealEnchant = DEAL_ENCHANT.get(dealKey(playerName, fpcName));
				final boolean dealBotSells = "SELL".equalsIgnoreCase(dealContext.side);
				final int[] band = FakePlayerStoreFactory.dealPriceBand(dealContext.itemId, dealBotSells, dealEnchant == null ? 0 : dealEnchant);
				builder.header("X-Deal-Limit-Price", Integer.toString(FakePlayerChatParsing.executableCounterLimit(dealContext.unitPrice, dealBotSells, band[0], band[1])));
				builder.header("X-Deal-Enchant", Integer.toString(dealEnchant == null ? 0 : dealEnchant));
			}

			final HttpRequest request = builder //
				.header("Content-Type", "text/plain; charset=utf-8") //
				.POST(HttpRequest.BodyPublishers.ofString(body)) //
				.build();

			final HttpResponse<String> response = BRAIN_HTTP.send(request, HttpResponse.BodyHandlers.ofString());
			if (response.statusCode() == 200)
			{
				final String reply = response.body().trim();
				if (!reply.isEmpty())
				{
					return reply;
				}
			}
		}
		catch (java.net.ConnectException | java.net.http.HttpTimeoutException e)
		{
			// Nothing listens (the brain is off), the host does not answer, or a reply took past the timeout: stop asking for a while, and say so once per outage.
			final boolean wasUp = System.currentTimeMillis() >= (_brainDownUntil + BRAIN_DOWN_RETRY_MS);
			_brainDownUntil = System.currentTimeMillis() + BRAIN_DOWN_RETRY_MS;
			if (wasUp)
			{
				LOGGER.info(getClass().getSimpleName() + ": Brain bridge not reachable at " + BRAIN_URL + "; bots use their prewritten lines and try again every " + (BRAIN_DOWN_RETRY_MS / 1000) + " s.");
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(getClass().getSimpleName() + ": Brain bridge unreachable: " + e.getMessage());
		}
		return null;
	}
	
	/**
	 * @return a human-like "typing" delay in ms for {@code line}: a short base pause plus time proportional to
	 *         length, capped, with +-25% jitter so two bots typing the same-length line don't fire in lockstep.
	 */
	public static long typingDelayMillis(String line)
	{
		final int len = (line == null) ? 0 : line.length();
		long ms = TYPE_BASE_MS + (len * TYPE_PER_CHAR_MS);
		if (ms > TYPE_MAX_MS)
		{
			ms = TYPE_MAX_MS;
		}
		final int jitter = (int) (ms * 0.25);
		return Math.max(0, ms + Rnd.get(-jitter, jitter));
	}

	public void sendChat(Player player, String fpcName, String message)
	{
		if ((player == null) || (message == null) || message.isEmpty())
		{
			return;
		}
		// Defer the whisper by a length-scaled "typing" time so a reply doesn't pop out instantly (the bot tell):
		// a quick "np" lands fast, a longer sentence takes a beat. Bot is resolved at send time in case it despawns.
		ThreadPool.schedule(() ->
		{
			final Npc npc = resolveBot(fpcName);
			if (npc != null)
			{
				player.sendPacket(new CreatureSay(npc, ChatType.WHISPER, fpcName, message));
			}
		}, typingDelayMillis(message));
	}

	/**
	 * Answers a friend private-message sent to a persistent "regular" phantom (Phase 3 friend tier). A regular
	 * is a clientless Player, not an Npc, so it sits outside the normal whisper path ({@link #resolveBot} only
	 * finds Npc fake players): we call the brain in FRIEND mode with the regular's name - the same stable
	 * persona a whisper would get (the brain's {@code _voice()} hashes the name), but with explicit friendship
	 * awareness (warmer tone, remembered in the brain's memory) - and send the reply back
	 * over the friend channel as an {@link L2FriendSay}, after a short human "read + react" pause plus the
	 * length-scaled typing time (so a friend replies in roughly 1-4s, not the slow ambient-whisper delay).
	 * Falls back to a short canned line if the brain is offline, so a friend PM is never met with silence.
	 * @param player the real player who sent the friend PM
	 * @param regular the regular phantom being messaged
	 * @param message the player's message text
	 */
	public void handleFriendMessage(Player player, Player regular, String message)
	{
		if ((player == null) || (regular == null) || (message == null) || message.isEmpty())
		{
			return;
		}
		final String regularName = regular.getName();
		final String playerName = player.getName();
		// FPC-064: serialize FRIEND turns per (player, regular) like the other private modes, so two quick friend PMs
		// are not reordered against the shared conversation history. FPC-073: keyed (player, bot-name) with no mode, so
		// this shares one lane with WHISPER/OFFER to the same regular (the brain keeps a single history for the pair).
		final String key = BrainConversationExecutor.key(playerName, regularName);
		BrainConversationExecutor.submit(key, onComplete -> scheduleBrainWork(() ->
		{
			// FRIEND mode: same stable persona as a whisper, but the brain knows you two are friends (warmer
			// tone) and writes the friendship into its memory so other channels pick it up too.
			final String aiReply = callBridge(regularName, "FRIEND", playerName, "", message, nearestLocation(regular), "", BotIdentity.of(regular));
			final String reply = ((aiReply != null) && !aiReply.isEmpty()) //
				? aiReply //
				: customOr(regularName, message, Rnd.nextBoolean() ? "hey :)" : Rnd.nextBoolean() ? "sup" : "one sec, kinda busy");
			ThreadPool.schedule(() ->
			{
				if (player.isOnline())
				{
					player.sendPacket(new L2FriendSay(regularName, playerName, reply));
				}
			}, typingDelayMillis(reply));
		}, Rnd.get(FRIEND_THINK_MIN, FRIEND_THINK_MAX), onComplete));
	}

	/**
	 * Answers a whisper (PM) sent to a befriended regular phantom - the same FRIEND-mode brain call as
	 * {@link #handleFriendMessage}, but the reply returns over the whisper channel the player used (before
	 * this hook a PM to a friend hit the clientless-target guard and reported "Player is in offline mode").
	 * @param player the real player who whispered
	 * @param regular the befriended regular being messaged
	 * @param message the player's message text
	 */
	public void handleFriendWhisper(Player player, Player regular, String message)
	{
		if ((player == null) || (regular == null) || (message == null) || message.isEmpty())
		{
			return;
		}
		if (PhantomManager.getInstance().isAutopilot(regular))
		{
			// A real player on autopilot counts as a phantom, but its whispers are its own: deliver it, no bot reply.
			regular.sendPacket(new CreatureSay(player, ChatType.WHISPER, player.getName(), message));
			return;
		}
		final String regularName = regular.getName();
		final String playerName = player.getName();
		// FPC-064: serialize FRIEND turns per (player, regular), like the other private modes. FPC-073: keyed
		// (player, bot-name) with no mode, so it shares one lane with WHISPER/OFFER to the same regular.
		final String key = BrainConversationExecutor.key(playerName, regularName);
		BrainConversationExecutor.submit(key, onComplete -> scheduleBrainWork(() ->
		{
			final String aiReply = callBridge(regularName, "FRIEND", playerName, "", message, nearestLocation(regular), "", BotIdentity.of(regular));
			final String reply = ((aiReply != null) && !aiReply.isEmpty()) //
				? aiReply //
				: customOr(regularName, message, Rnd.nextBoolean() ? "hey :)" : Rnd.nextBoolean() ? "sup" : "one sec, kinda busy");
			ThreadPool.schedule(() ->
			{
				if (player.isOnline())
				{
					player.sendPacket(new CreatureSay(regular, ChatType.WHISPER, regularName, reply));
				}
			}, typingDelayMillis(reply));
		}, Rnd.get(FRIEND_THINK_MIN, FRIEND_THINK_MAX), onComplete));
	}

	// ===== Whispers to Living Population bots =====
	// A Living Population bot is a player character leveling on its own, live near a player or only a row far away. It
	// answers whispers from anywhere like any player, from what it is really doing. Its replies carry no trade or meet
	// tags (it is not selling anything), so any tag the brain adds is dropped.
	private static final Pattern ANY_TAG = Pattern.compile("\\[\\[[^\\]]*\\]\\]?");

	/**
	 * Answers a whisper to a Living Population bot through the brain.
	 * @param player who whispered
	 * @param botName the bot's name
	 * @param level its level
	 * @param className its class, display-ready
	 * @param race its race, display-ready
	 * @param location where it is ("in Gludio", "near Dion")
	 * @param activity what it is doing (see {@code LivingChat.activity})
	 * @param message what the player wrote
	 */
	public void handleLivingWhisper(Player player, String botName, int level, String className, String race, String location, String activity, String message)
	{
		handleLivingWhisper(player, botName, level, className, race, location, activity, message, null);
	}

	/**
	 * Answers a whisper to a Living Population bot through the brain, as above. When the bot asked this player to party
	 * first ({@link #sendLivingPartyOffer}) and is still waiting, {@code offer} is set: a yes runs its invite after the
	 * bot's reply (a plain yes or no is read without the brain; an unclear line counts as yes only when the brain adds
	 * its PARTY tag), and a no drops the offer.
	 * @param offer the waiting party offer, or null
	 */
	public void handleLivingWhisper(Player player, String botName, int level, String className, String race, String location, String activity, String message, PartyOffer offer)
	{
		if ((player == null) || (botName == null) || (message == null) || message.isEmpty())
		{
			return;
		}
		final String playerName = player.getName();
		final BotIdentity identity = new BotIdentity(Integer.toString(level), className == null ? "" : className, race == null ? "" : race, "");
		final String key = BrainConversationExecutor.key(playerName, botName);
		// Talk about partying opens the window in which the bot's own "yes" (the PARTY tag) means it takes an invite. For a
		// living bot, asking to meet up ("come to me", "im at Dion") is party talk too (FPC-435).
		notePartyAsk(player, botName, message);
		final boolean meetUpAsk = FakePlayerChatParsing.isMeetUpAsk(message) || FakePlayerChatParsing.comesToBot(message);
		if (meetUpAsk)
		{
			final long now = System.currentTimeMillis();
			prunePartyTalk(now);
			PARTY_ASKED.put(dealKey(playerName, botName), now);
		}
		final boolean partyAskNow = meetUpAsk || FakePlayerChatParsing.isPartyAsk(message);
		BrainConversationExecutor.submit(key, onComplete -> scheduleBrainWork(() ->
		{
			// What the bot remembers about this player (FPC-413), read when this turn runs, so a quick second whisper sees
			// the first exchange (recorded below before the turn ends). A big moment not talked about yet is said first.
			final LivingTalk talk = livingTalk(player, botName, (offer == null) && !INVITE_OUT_OF_BLUE.equals(message));
			final String opener = (talk == null) ? null : talk.opener();
			final long openerDelay = (opener == null) ? 0L : typingDelayMillis(opener);
			if (opener != null)
			{
				logLivingWhisper(player, botName, null, opener);
				ThreadPool.schedule(() ->
				{
					if (player.isOnline())
					{
						player.sendPacket(new CreatureSay(null, ChatType.WHISPER, botName, opener));
					}
				}, openerDelay);
			}
			final String aiReply = callBridge(botName, "WHISPER", playerName, "", message, location, "", false, null, identity, "", "", activity, (talk == null) ? null : talk.memory());
			final String clean = (aiReply == null) ? "" : ANY_TAG.matcher(aiReply).replaceAll("").trim();
			final boolean tagged = (aiReply != null) && PARTY_TAG.matcher(aiReply).find();
			// An answer to the bot's own party offer: the plain words decide, the brain's tag only settles an unclear line.
			// "ill come to u" and "im at Dion wh" are a yes too (FPC-436).
			final int answer = (offer == null) ? 0 : FakePlayerChatParsing.livingOfferAnswer(message);
			boolean offerYes = (offer != null) && ((answer > 0) || ((answer == 0) && tagged));
			final boolean offerNo = (offer != null) && (answer < 0);
			// The bot's own yes to the player's ask (FPC-435): Java reads it, not only the brain's tag. Inside the party talk
			// window, a line that promises to come or to invite ("omw", "meet u at wh", "sending inv") is a yes, and so is a
			// plain yes ("sure", "k") to a line that asks to party or meet now; a line that turns them down never is.
			boolean agreed = false;
			if ((offer == null) && !INVITE_OUT_OF_BLUE.equals(message) && hasRecentPartyTalk(player, botName))
			{
				final int botAnswer = FakePlayerChatParsing.partyOfferAnswer(clean);
				agreed = (botAnswer >= 0) && (tagged || FakePlayerChatParsing.promisesToCome(clean) || (partyAskNow && (botAnswer > 0)));
			}
			// A clan mate asked to party (FPC-607): the bot drops what it does and says yes, whatever the brain wrote.
			boolean clanYes = false;
			if ((offer == null) && !agreed && partyAskNow && !INVITE_OUT_OF_BLUE.equals(message) && livingClanMate(player, botName))
			{
				agreed = true;
				clanYes = true;
			}
			String refusal = null;
			if (agreed || offerYes)
			{
				// What the server would say no for (level gap, a party the player does not lead, ...) is said instead of a yes it cannot keep.
				refusal = livingPartyRefusal(player, botName);
				if (refusal != null)
				{
					agreed = false;
					offerYes = false;
				}
			}
			if (agreed)
			{
				notePartyAgreed(playerName, botName);
			}
			String said = (clanYes && (refusal == null)) ? (Rnd.nextBoolean() ? "sure, lets go" : "k, on it") : (offerYes && (offer.yesLine() != null)) ? offer.yesLine() : !clean.isEmpty() ? clean : offerYes ? (Rnd.nextBoolean() ? "cool, sending inv" : "k, inv sent") : offerNo ? (Rnd.nextBoolean() ? "np, gl" : "ok np") : agreed ? (Rnd.nextBoolean() ? "sure, lets go" : "k, lets do it") : customOr(botName, message, ((talk != null) && (talk.fallback() != null)) ? talk.fallback() : (Rnd.nextBoolean() ? "sec, busy" : "?"));
			if ((refusal != null) && !refusal.isEmpty())
			{
				said = refusal;
			}
			else if (!agreed && !offerYes && FakePlayerChatParsing.promisesToCome(said))
			{
				said = Rnd.nextBoolean() ? "cant come over rn, sry" : "nah cant rn"; // no party forms, so it does not promise to come (FPC-435)
			}
			final String reply = said;
			final boolean comeToBot = FakePlayerChatParsing.comesToBot(message);
			final long delay = openerDelay + typingDelayMillis(reply);
			// Recorded now, before this turn ends, so the next queued whisper's memory has it (FPC-413). The player's own
			// line only: the invite-out-of-the-blue prompt is the server's, not theirs.
			logLivingWhisper(player, botName, INVITE_OUT_OF_BLUE.equals(message) ? null : message, reply);
			ThreadPool.schedule(() ->
			{
				if (player.isOnline())
				{
					player.sendPacket(new CreatureSay(null, ChatType.WHISPER, botName, reply));
				}
			}, delay);
			if (offerYes)
			{
				ThreadPool.schedule(() -> offer.onYes().accept(comeToBot), delay + Rnd.get(PARTY_ACCEPT_MIN_MS, PARTY_ACCEPT_MAX_MS));
			}
			else if (agreed)
			{
				// The bot said yes to the player's own ask (FPC-412): the party forms for real, not only in words.
				ThreadPool.schedule(() -> livingPartyYes(player, botName, comeToBot), delay + Rnd.get(PARTY_ACCEPT_MIN_MS, PARTY_ACCEPT_MAX_MS));
			}
			else if (offerNo)
			{
				offer.onNo().run();
			}
		}, Rnd.get(FRIEND_THINK_MIN, FRIEND_THINK_MAX), onComplete));
	}

	/** Told when a living bot says yes in a whisper to a player's party ask (FPC-412): the party then forms. */
	public interface LivingPartyYes
	{
		/**
		 * @param player who asked
		 * @param botName the bot that agreed
		 * @param comeToBot whether the player said they come to the bot (it then waits instead of travelling, FPC-436)
		 */
		void agreed(Player player, String botName, boolean comeToBot);

		/**
		 * @param player who asked
		 * @param botName the bot
		 * @return what the bot whispers when the server would not form the party now (FPC-435), an empty line when it is
		 *         already answering an invite, or null when nothing stands in the way
		 */
		default String refusal(Player player, String botName)
		{
			return null;
		}

		/**
		 * @param player who asked
		 * @param botName the bot
		 * @return whether the bot is in the player's clan: it says yes to a party ask without being talked into it (FPC-607)
		 */
		default boolean clanMate(Player player, String botName)
		{
			return false;
		}
	}

	private static volatile LivingPartyYes _livingPartyYes;

	/** @param yes who forms the party when a living bot agrees to one, or null */
	public static void setLivingPartyYes(LivingPartyYes yes)
	{
		_livingPartyYes = yes;
	}

	/** @return what the bot says instead of a yes the server cannot keep, or null (see {@link LivingPartyYes#refusal}) */
	private static String livingPartyRefusal(Player player, String botName)
	{
		final LivingPartyYes yes = _livingPartyYes;
		if (yes == null)
		{
			return null;
		}
		try
		{
			return yes.refusal(player, botName);
		}
		catch (Exception e)
		{
			LOGGER.log(java.util.logging.Level.WARNING, "Living party refusal check failed: " + e.getMessage(), e);
			return null;
		}
	}

	/** @return whether the living bot is in the player's clan (see {@link LivingPartyYes#clanMate}) */
	private static boolean livingClanMate(Player player, String botName)
	{
		final LivingPartyYes yes = _livingPartyYes;
		if ((yes == null) || (player.getClanId() <= 0))
		{
			return false;
		}
		try
		{
			return yes.clanMate(player, botName);
		}
		catch (Exception e)
		{
			LOGGER.log(java.util.logging.Level.WARNING, "Living clan mate check failed: " + e.getMessage(), e);
			return false;
		}
	}

	private static void livingPartyYes(Player player, String botName, boolean comeToBot)
	{
		final LivingPartyYes yes = _livingPartyYes;
		if (yes != null)
		{
			try
			{
				yes.agreed(player, botName, comeToBot);
			}
			catch (Exception e)
			{
				LOGGER.log(java.util.logging.Level.WARNING, "Living party yes failed: " + e.getMessage(), e);
			}
		}
	}

	/**
	 * What a living bot brings to a whisper with one player (FPC-413).
	 * @param memory the JSON for the brain's X-Living-Memory header (mood, style, one fact, last lines), or null
	 * @param opener a fixed line about a big moment, said before the answer, or null
	 * @param fallback the line in its mood when the brain gives nothing, or null
	 */
	public record LivingTalk(String memory, String opener, String fallback)
	{
	}

	/** Gives what a living bot remembers about a player when they whisper (FPC-413). */
	public interface LivingTalkSource
	{
		/**
		 * @param player the player
		 * @param botName the bot
		 * @param allowOpener whether a moment line may be said now (not for an invite or an answer to the bot's own offer)
		 * @return what the bot brings, or null
		 */
		LivingTalk talk(Player player, String botName, boolean allowOpener);
	}

	private static volatile LivingTalkSource _livingTalkSource;

	/** @param source who gives a living bot's memory for its whispers, or null */
	public static void setLivingTalkSource(LivingTalkSource source)
	{
		_livingTalkSource = source;
	}

	private static LivingTalk livingTalk(Player player, String botName, boolean allowOpener)
	{
		final LivingTalkSource source = _livingTalkSource;
		if (source == null)
		{
			return null;
		}
		try
		{
			return source.talk(player, botName, allowOpener);
		}
		catch (Exception e)
		{
			LOGGER.log(java.util.logging.Level.WARNING, "Living talk failed: " + e.getMessage(), e);
			return null;
		}
	}

	/** Told of each whisper exchange with a living bot (FPC-407): the bot remembers it. */
	public interface LivingWhisperLog
	{
		/**
		 * @param player the player
		 * @param botName the bot
		 * @param playerLine what the player whispered, or null (the bot spoke first, or the line was the server's own)
		 * @param botLine what the bot answered, or null
		 */
		void exchanged(Player player, String botName, String playerLine, String botLine);
	}

	private static volatile LivingWhisperLog _livingWhisperLog;

	/** @param log who is told of living bot whisper exchanges, or null */
	public static void setLivingWhisperLog(LivingWhisperLog log)
	{
		_livingWhisperLog = log;
	}

	private static void logLivingWhisper(Player player, String botName, String playerLine, String botLine)
	{
		final LivingWhisperLog log = _livingWhisperLog;
		if (log != null)
		{
			try
			{
				log.exchanged(player, botName, playerLine, botLine);
			}
			catch (Exception e)
			{
				LOGGER.log(java.util.logging.Level.WARNING, "Living whisper log failed: " + e.getMessage(), e);
			}
		}
	}

	/**
	 * A living bot's waiting party offer to one player: what it does when the player says yes (sends the invite; told
	 * whether the player said they come to the bot, FPC-436) and no (forgets the offer). {@code yesLine}, when set, is
	 * what the bot whispers to the yes instead of its usual "sending inv" (an offer to join the player's party, or a seat
	 * its party leader fills, FPC-774/776).
	 */
	public record PartyOffer(java.util.function.Consumer<Boolean> onYes, Runnable onNo, String yesLine)
	{
		public PartyOffer(java.util.function.Consumer<Boolean> onYes, Runnable onNo)
		{
			this(onYes, onNo, null);
		}
	}

	/**
	 * A living bot's line in shout (FPC-415): its own free chat when nothing was heard, else its answer to a shout. The
	 * brain writes it with the bot's real level, class and activity (the activity header marks it as a living bot, so the
	 * brain asks for chat, not a party or trade ad). Nothing is said when the brain is off.
	 * @param speakerName who shouted, or empty for free chat
	 * @param heard what they shouted, or empty for free chat
	 * @param human whether a real player shouted (the brain then always answers)
	 * @param livingMemory the bot's profile and tone examples as JSON (FPC-416), or null
	 * @param onLine told the brain's line (not yet checked) after a typing delay, or null at once when the brain gave none
	 */
	public void askLivingShout(String botName, int level, String className, String race, String location, String activity, String speakerName, String heard, boolean human, String livingMemory, java.util.function.Consumer<String> onLine)
	{
		if ((botName == null) || (onLine == null))
		{
			return;
		}
		final BotIdentity identity = new BotIdentity(Integer.toString(level), className == null ? "" : className, race == null ? "" : race, "");
		final boolean own = (heard == null) || heard.isEmpty();
		scheduleBrainWork(() ->
		{
			final String line = callBridge(botName, own ? "SHOUTAMBIENT" : "SHOUT", "", own ? "" : speakerName, own ? "" : heard, location, "", human, null, identity, "", "", activity, livingMemory);
			if ((line != null) && !line.isBlank())
			{
				final String clean = ANY_TAG.matcher(line).replaceAll("").trim();
				ThreadPool.schedule(() -> onLine.accept(clean), typingDelayMillis(clean));
			}
			else
			{
				onLine.accept(null); // the brain is off or gave nothing: the caller may say a prewritten line
			}
		}, own ? Rnd.get(FRIEND_THINK_MIN, FRIEND_THINK_MAX) : Rnd.get(MIN_DELAY, MAX_DELAY));
	}

	/**
	 * A living bot's line in trade chat or a trade whisper (FPC-634), written by the brain from the deal's facts. {@code onLine} gets
	 * null when the brain is off or gave nothing (an ad is then not posted; a whisper falls back to a plain line).
	 * @param kind AD (its own WTS/WTB), OFFER (its first whisper about a player's ad or its own ad) or REPLY (an answer in a deal)
	 * @param playerName who it whispers, empty for an ad
	 * @param facts the deal, one fact per line
	 */
	public void askLivingTrade(String botName, int level, String className, String race, String location, String activity, String kind, String playerName, String facts, java.util.function.Consumer<String> onLine)
	{
		if ((botName == null) || (onLine == null))
		{
			return;
		}
		final BotIdentity identity = new BotIdentity(Integer.toString(level), className == null ? "" : className, race == null ? "" : race, "");
		scheduleBrainWork(() ->
		{
			final String line = callBridge(botName, "LIVINGTRADE", playerName == null ? "" : playerName, "", facts == null ? "" : facts, location, kind, false, null, identity, "", "", activity, null);
			final String clean = (line == null) ? "" : ANY_TAG.matcher(line).replaceAll("").trim();
			if (!clean.isEmpty() && !"pass".equalsIgnoreCase(clean))
			{
				ThreadPool.schedule(() -> onLine.accept(clean), typingDelayMillis(clean));
			}
			else
			{
				ThreadPool.schedule(() -> onLine.accept(null), Rnd.get(2000, 4000)); // a plain line, after a typing pause
			}
		}, "AD".equals(kind) ? 0L : Rnd.get(1000, 3000));
	}

	/**
	 * A living bot's line in a town conversation with another living bot (hot hunting 2.0 phase 4, FPC-718), written by the brain from
	 * the facts Java sends. {@code onLine} gets null when the brain is off or gave nothing (the caller then says a prewritten line).
	 * @param kind OPEN, REPLY or CLOSE
	 * @param otherName the bot it talks with
	 * @param facts the topic, its mood and what the two share, one fact per line, and what the other just said
	 * @param livingMemory who plays the bot and a few prewritten lines in its style, as for its shout chat
	 */
	public void askLivingTownTalk(String botName, int level, String className, String race, String location, String kind, String otherName, String facts, String livingMemory, java.util.function.Consumer<String> onLine)
	{
		if ((botName == null) || (onLine == null))
		{
			return;
		}
		final BotIdentity identity = new BotIdentity(Integer.toString(level), className == null ? "" : className, race == null ? "" : race, "");
		scheduleBrainWork(() ->
		{
			final String line = callBridge(botName, "TOWNTALK", otherName == null ? "" : otherName, otherName == null ? "" : otherName, facts == null ? "" : facts, location, kind, false, null, identity, "", "", "in town", livingMemory);
			final String clean = (line == null) ? "" : ANY_TAG.matcher(line).replaceAll("").trim();
			if (!clean.isEmpty() && !"pass".equalsIgnoreCase(clean))
			{
				ThreadPool.schedule(() -> onLine.accept(clean), typingDelayMillis(clean));
			}
			else
			{
				onLine.accept(null);
			}
		}, Rnd.get(500, 1500));
	}

	/**
	 * A living clan mate answers a real player in clan chat (FPC-761). The brain words the line from the facts; onLine gets null when the brain is
	 * off or passed, and the caller says a prewritten line instead.
	 * @param kind what the player's line was (HELLO, PARTY, PARTY_NO, ...)
	 * @param playerName the player who spoke
	 * @param facts what the bot knows, one a line
	 * @param activity what the bot is doing, in words
	 */
	public void askLivingClanChat(String botName, int level, String className, String race, String location, String kind, String playerName, String facts, String activity, String livingMemory, java.util.function.Consumer<String> onLine)
	{
		if ((botName == null) || (onLine == null))
		{
			return;
		}
		final BotIdentity identity = new BotIdentity(Integer.toString(level), className == null ? "" : className, race == null ? "" : race, "");
		// A player waits for this line: it goes ahead of other brain work, and when it is shed or goes stale the prewritten line is said (FPC-782).
		final java.util.concurrent.atomic.AtomicBoolean handled = new java.util.concurrent.atomic.AtomicBoolean();
		final java.util.function.Consumer<String> once = line ->
		{
			if (handled.compareAndSet(false, true))
			{
				onLine.accept(line);
			}
		};
		// The player waits: when the brain has not answered in time (busy, slow, or a brain address that takes connections but never answers),
		// the prewritten line is said and a late brain line is dropped (FPC-785).
		ThreadPool.schedule(() -> once.accept(null), CLAN_CHAT_BRAIN_WAIT_MS);
		ThreadPool.schedule(() -> BrainExecutor.runPriorityBrainWork(() ->
		{
			final String line = callBridge(botName, "CLANCHAT", playerName == null ? "" : playerName, playerName == null ? "" : playerName, facts == null ? "" : facts, location, kind, true, null, identity, "", "", activity == null ? "" : activity, livingMemory);
			final String clean = (line == null) ? "" : ANY_TAG.matcher(line).replaceAll("").trim();
			if (!clean.isEmpty() && !"pass".equalsIgnoreCase(clean))
			{
				if (handled.compareAndSet(false, true))
				{
					ThreadPool.schedule(() -> onLine.accept(clean), typingDelayMillis(clean));
				}
			}
			else
			{
				once.accept(null);
			}
		}, () -> once.accept(null)), Rnd.get(200, 800));
	}

	/** Living bots answering players' WTS/WTB ads in trade chat (FPC-634), registered by the living population. */
	public interface LivingTradeAnswers
	{
		/**
		 * @param player the player who posted the ad
		 * @param playerSelling whether they sell (WTS), else buy (WTB)
		 * @param itemId the item (+0)
		 * @param wanted how many they named, 0 for none
		 * @return whether a living bot took it (it whispers the player itself)
		 */
		boolean answerAd(Player player, boolean playerSelling, int itemId, long wanted);
	}

	private static volatile LivingTradeAnswers _livingTradeAnswers;

	/** @param answers who answers trade ads for the living bots, or null */
	public static void setLivingTradeAnswers(LivingTradeAnswers answers)
	{
		_livingTradeAnswers = answers;
	}

	/** Living bots answering shout (FPC-415), registered by the living population. */
	public interface LivingShoutReplies
	{
		/**
		 * @param speakerName who shouted
		 * @param text what they shouted
		 * @param human whether a real player shouted
		 * @param depth the hops so far
		 * @return whether a living bot will answer
		 */
		boolean answer(String speakerName, String text, boolean human, int depth);

		/**
		 * @param text a real player's shout
		 * @return whether living bots take this ask themselves (a player looking for a group or a clan, FPC-426), so it is not read as a party call
		 */
		default boolean takes(String text)
		{
			return false;
		}

		/**
		 * @param speakerName a real player who shouted
		 * @param text what they shouted
		 * @return whether it says yes to a living bot's group offer, which that bot now acts on (FPC-436)
		 */
		default boolean takesOfferYes(String speakerName, String text)
		{
			return false;
		}

		/**
		 * @param speaker a real player who shouted or spoke in trade chat
		 * @param text what they said
		 * @return whether it recruits for their own clan, which clanless living bots answer by whisper (FPC-760), so it is not read as anything else
		 */
		default boolean takesClanRecruit(Player speaker, String text)
		{
			return false;
		}

		/**
		 * @param speaker a real player who shouted that they look for a party ("lfp", "lfg spellsinger 40")
		 * @param text what they shouted
		 * @return whether living bots answer it (bots with a seat free, solo bots near their level, FPC-775)
		 */
		default boolean seeksParty(Player speaker, String text)
		{
			return false;
		}

		/**
		 * A level ask in shout ("any lvl 40 for pt?") got its shout answer: a couple more bots whisper to join (FPC-775).
		 * @param speaker who shouted
		 * @param text what they shouted
		 */
		default void groupAskWhispers(Player speaker, String text)
		{
		}

		/**
		 * @param speaker a real player who shouted for members while phantoms are not hired from shout
		 * @param recruits the classes or roles asked for
		 * @param level the level asked, 0 for the speaker's own
		 * @return whether living bots of those classes answer (FPC-775)
		 */
		default boolean recruits(Player speaker, List<PhantomManager.Recruit> recruits, int level)
		{
			return false;
		}
	}

	private static volatile LivingShoutReplies _livingShoutReplies;

	/** @param replies who answers shout for the living bots, or null */
	public static void setLivingShoutReplies(LivingShoutReplies replies)
	{
		_livingShoutReplies = replies;
	}

	/**
	 * @param line a chat line
	 * @return whether it is too thin to start a bot thread (laughter, an emote, a one-word answer)
	 */
	public static boolean lowContent(String line)
	{
		return isLowContentBanter(line);
	}

	/** What a living bot whispers first when it wants a group, when the brain is off or gives nothing. */
	public static String partyOfferLine(String className, int level)
	{
		return "Hey, want to party? I am " + className + " lvl " + level;
	}

	/**
	 * A living bot that wants a group whispers a player first, instead of sending an invite out of the blue. The brain
	 * writes the line when it runs (told the bot's class and level); otherwise {@link #partyOfferLine}. The bot only
	 * invites after the player says yes ({@link #handleLivingWhisper} with the offer).
	 */
	public void sendLivingPartyOffer(Player player, String botName, int level, String className, String race, String location, String activity)
	{
		if ((player == null) || (botName == null))
		{
			return;
		}
		final String playerName = player.getName();
		final BotIdentity identity = new BotIdentity(Integer.toString(level), className == null ? "" : className, race == null ? "" : race, "");
		final String key = BrainConversationExecutor.key(playerName, botName);
		BrainConversationExecutor.submit(key, onComplete -> scheduleBrainWork(() ->
		{
			final LivingTalk talk = livingTalk(player, botName, false);
			final String aiReply = callBridge(botName, "WHISPER", playerName, "", PARTY_OFFER_OPEN, location, "", false, null, identity, "", "", activity, (talk == null) ? null : talk.memory());
			final String clean = (aiReply == null) ? "" : ANY_TAG.matcher(aiReply).replaceAll("").trim();
			final String line = !clean.isEmpty() ? clean : partyOfferLine(className, level);
			ThreadPool.schedule(() ->
			{
				if (player.isOnline())
				{
					player.sendPacket(new CreatureSay(null, ChatType.WHISPER, botName, line));
					logLivingWhisper(player, botName, null, line);
				}
			}, typingDelayMillis(line));
		}, Rnd.get(FRIEND_THINK_MIN, FRIEND_THINK_MAX), onComplete));
	}

	/**
	 * @param player the inviting player
	 * @param botName a Living Population bot's name
	 * @return whether the bot agreed in a whisper to party with this player and still means it (the town bot rule)
	 */
	public static boolean isLivingPartyAgreed(Player player, String botName)
	{
		return (player != null) && (botName != null) && isPartyAgreed(player, botName);
	}

	/**
	 * A living bot shouted that it looks for a party (FPC-406): like a town fake's LFM, it takes anyone's invite for a while,
	 * so a player who answers the shout with an invite is not turned down. The level gap and the other invite rules still apply.
	 * @param botName the bot
	 */
	public static void openLivingParty(String botName)
	{
		if (botName != null)
		{
			final long now = System.currentTimeMillis();
			prunePartyTalk(now);
			PARTY_OPEN.put(botName.toLowerCase(), now + PARTY_AGREED_MS);
		}
	}

	/**
	 * A living bot agreed to group with this player (FPC-436): their invite to it is taken, as after a whisper yes.
	 * @param player the player
	 * @param botName the bot
	 */
	public static void openLivingPartyFor(Player player, String botName)
	{
		if ((player != null) && (botName != null))
		{
			notePartyAgreed(player.getName(), botName);
		}
	}

	/**
	 * The inviter-side rules of a normal invite, with the stock messages, for an invite to a Living Population bot.
	 * @param player the inviting player
	 * @return whether this player may invite someone now
	 */
	public static boolean mayInviteLivingBot(Player player)
	{
		return mayInviteTownFake(player);
	}

	/**
	 * @param x a world position
	 * @param y a world position
	 * @return the nearest town as "in Gludio" or "near Gludio", for a bot with no live character
	 */
	public static String nearestLocation(int x, int y)
	{
		int best = -1;
		long bestDistanceSq = Long.MAX_VALUE;
		for (int i = 0; i < TOWN_COORDS.length; i++)
		{
			final long dx = x - TOWN_COORDS[i][0];
			final long dy = y - TOWN_COORDS[i][1];
			final long distanceSq = (dx * dx) + (dy * dy);
			if (distanceSq < bestDistanceSq)
			{
				bestDistanceSq = distanceSq;
				best = i;
			}
		}
		return (best < 0) ? "" : ((Math.sqrt(bestDistanceSq) < 3000 ? "in " : "near ") + TOWN_NAMES[best]);
	}

	// ===== Party invites to town fakes =====
	// A town fake is an NPC, so a party invite to it used to fail as "no such player". Now the invite reaches the bot:
	// a bot that agreed to party with this player (in a whisper, or by answering their party shout) steps out of the
	// crowd as a phantom with its own name, look, class, level and gear, and joins. An invite out of the blue is
	// declined and the bot whispers back asking what the player wants. When the party ends the phantom leaves and the
	// same bot comes back as a town fake.

	// A whisper that brings up partying opens this window; the bot's "yes" (the brain's PARTY tag) counts inside it.
	private static final long PARTY_ASK_WINDOW_MS = 300000;
	// How long a bot keeps its word: an invite within this time of agreeing is accepted.
	private static final long PARTY_AGREED_MS = 300000;
	// A bot that answers invites looks at the invite for a moment first, like a person clicking "accept".
	private static final int PARTY_ACCEPT_MIN_MS = 1000;
	private static final int PARTY_ACCEPT_MAX_MS = 2500;
	// A bot whose party ended away from its home crowd reappears at home after this long, as if it had walked or
	// teleported back; one that ended at home just stays where it is.
	private static final long PARTY_RETURN_HOME_MS = 60000;
	// The brain's "yes, invite me" tag. Tolerates the same malformed endings as the other action tags.
	private static final Pattern PARTY_TAG = Pattern.compile("\\[\\[\\s*PARTY\\s*(?::[^\\]\\)]*)?[\\]\\)]{1,2}", Pattern.CASE_INSENSITIVE);
	// What the brain is told when an invite arrives with no talk first. The brain never agrees on this turn.
	public static final String INVITE_OUT_OF_BLUE = "*sends you a party invite without saying anything*";
	// What the brain is told when an invite arrives after party talk the bot never confirmed. It decides now.
	public static final String INVITE_AFTER_TALK = "*sends you a party invite after you talked about partying*";
	// What the brain is told when a living bot wants a group and whispers a player first. It writes the opening line.
	public static final String PARTY_OFFER_OPEN = "*you want a group and whisper this player first to ask if they want to party*";

	private static final Map<String, Long> PARTY_ASKED = new ConcurrentHashMap<>(); // (player, bot) -> last party talk
	private static final Map<String, Long> PARTY_AGREED = new ConcurrentHashMap<>(); // (player, bot) -> agreed until
	private static final Map<String, Long> PARTY_INVITED = new ConcurrentHashMap<>(); // (player, bot) -> last declined invite
	private static final Map<String, Long> PARTY_OPEN = new ConcurrentHashMap<>(); // bot -> takes anyone's invite until (it shouted an LFM)
	private static final Set<String> PARTY_JOINING = ConcurrentHashMap.newKeySet(); // bots answering an invite right now

	/** Drops expired party talk so the maps stay small. */
	private static void prunePartyTalk(long now)
	{
		PARTY_ASKED.values().removeIf(at -> (now - at) > PARTY_ASK_WINDOW_MS);
		PARTY_INVITED.values().removeIf(at -> (now - at) > PARTY_ASK_WINDOW_MS);
		PARTY_AGREED.values().removeIf(until -> now > until);
		PARTY_OPEN.values().removeIf(until -> now > until);
	}

	/** Remembers that the player brought up partying with this bot in a whisper. */
	private static void notePartyAsk(Player player, String botName, String message)
	{
		if ((player != null) && FakePlayerChatParsing.isPartyAsk(message))
		{
			final long now = System.currentTimeMillis();
			prunePartyTalk(now);
			PARTY_ASKED.put(dealKey(player.getName(), botName), now);
		}
	}

	/** @return {@code true} if the player brought up partying with this bot in a whisper in the last few minutes */
	private static boolean hasRecentPartyTalk(Player player, String botName)
	{
		final Long asked = PARTY_ASKED.get(dealKey(player.getName(), botName));
		return (asked != null) && ((System.currentTimeMillis() - asked) <= PARTY_ASK_WINDOW_MS);
	}

	/**
	 * @return {@code true} if the bot may say yes to partying with this player now: they talked about it, or the bot
	 *         just declined their invite and asked what they want (the answer to that question can settle it)
	 */
	private static boolean mayAgreeToParty(Player player, String botName)
	{
		if (hasRecentPartyTalk(player, botName))
		{
			return true;
		}
		final Long invited = PARTY_INVITED.get(dealKey(player.getName(), botName));
		return (invited != null) && ((System.currentTimeMillis() - invited) <= PARTY_ASK_WINDOW_MS);
	}

	/** The bot agreed to party with this player; an invite from them within {@link #PARTY_AGREED_MS} is accepted. */
	private static void notePartyAgreed(String playerName, String botName)
	{
		final long now = System.currentTimeMillis();
		prunePartyTalk(now);
		PARTY_AGREED.put(dealKey(playerName, botName), now + PARTY_AGREED_MS);
	}

	/** @return {@code true} if this bot agreed to party with this player (or shouted an LFM itself) and still means it */
	private static boolean isPartyAgreed(Player player, String botName)
	{
		final long now = System.currentTimeMillis();
		final Long until = PARTY_AGREED.get(dealKey(player.getName(), botName));
		if ((until != null) && (now <= until))
		{
			return true;
		}
		final Long open = PARTY_OPEN.get(botName.toLowerCase());
		return (open != null) && (now <= open);
	}

	/**
	 * Reads the brain's PARTY tag on a whisper reply and removes it. The tag only counts when the player brought up
	 * partying in the last few minutes, so the model cannot make a bot join someone who never asked.
	 * @return the reply without the tag; "inv me" when the reply was only the tag and it counted
	 */
	private String takePartyTag(Player player, Npc bot, String reply)
	{
		if ((reply == null) || !PARTY_TAG.matcher(reply).find())
		{
			return reply;
		}
		final String cleaned = PARTY_TAG.matcher(reply).replaceAll("").trim();
		if (bot == null)
		{
			return cleaned;
		}
		if (!mayAgreeToParty(player, bot.getName()) || !FakePlayerBehaviorManager.getInstance().canLeaveForParty(bot))
		{
			return cleaned;
		}
		notePartyAgreed(player.getName(), bot.getName());
		return cleaned.isEmpty() ? (Rnd.nextBoolean() ? "sure, inv me" : "k inv") : cleaned;
	}

	/**
	 * Called by {@code RequestJoinParty} when the invited name is not an online player. Handles invites to town fakes,
	 * applying the same inviter rules as a normal invite first (FPC-110) and keeping the loot type chosen with this
	 * invite for a party it creates (FPC-111).
	 * @param player the inviting player
	 * @param name the name typed or targeted
	 * @param distribution the loot type sent with this invite, or {@code null} if the client sent an unknown one
	 * @return {@code true} if the name is a town fake and the invite was handled here
	 */
	public boolean onPartyInvite(Player player, String name, PartyDistributionType distribution)
	{
		if (!FakePlayersConfig.FAKE_PLAYERS_ENABLED || (player == null))
		{
			return false;
		}
		final Npc bot = resolveBot(name);
		if ((bot == null) || !bot.isFakePlayer())
		{
			return false;
		}
		if (!mayInviteTownFake(player))
		{
			return true;
		}
		if (distribution == null)
		{
			return true; // an unknown loot type is ignored, as for a normal invite
		}
		if (!player.isInParty())
		{
			player.setPartyDistributionType(distribution); // the party this invite forms uses the chosen loot type
		}
		final String botName = bot.getName();
		final SystemMessage invited = new SystemMessage(SystemMessageId.YOU_HAVE_INVITED_S1_TO_YOUR_PARTY);
		invited.addString(botName);
		player.sendPacket(invited);
		// AFK store vendors act like offline shops: nobody is there to answer the invite.
		if (isStoreVendor(bot) && !FakePlayerBehaviorManager.getInstance().isDealVendor(bot))
		{
			ThreadPool.schedule(() -> player.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY), Rnd.get(PARTY_ACCEPT_MIN_MS, PARTY_ACCEPT_MAX_MS));
			return true;
		}
		if (isPartyAgreed(player, botName))
		{
			scheduleAccept(player, botName);
			return true;
		}
		// A second click while the bot is already answering an invite changes nothing.
		final String joining = botName.toLowerCase();
		if (!PARTY_JOINING.add(joining))
		{
			return true;
		}
		if (hasRecentPartyTalk(player, botName) && FakePlayerBehaviorManager.getInstance().canLeaveForParty(bot))
		{
			// They talked about partying but the bot never said a clear yes: the invite is the question, so it
			// decides now and joins right away if it wants to.
			answerInvite(player, botName, true);
			return true;
		}
		// Out of the blue: decline, then ask what they want, in the bot's own voice. The answer to that question can
		// still settle it, so the next whisper may agree.
		PARTY_INVITED.put(dealKey(player.getName(), botName), System.currentTimeMillis());
		ThreadPool.schedule(() -> player.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY), Rnd.get(PARTY_ACCEPT_MIN_MS, PARTY_ACCEPT_MAX_MS));
		answerInvite(player, botName, false);
		return true;
	}

	/** The bot answers "yes" to an invite after a short look, unless it is already answering one. */
	private void scheduleAccept(Player player, String botName)
	{
		final String joining = botName.toLowerCase();
		if (!PARTY_JOINING.add(joining))
		{
			return;
		}
		ThreadPool.schedule(() ->
		{
			try
			{
				acceptPartyInvite(player, botName);
			}
			finally
			{
				PARTY_JOINING.remove(joining);
			}
		}, Rnd.get(PARTY_ACCEPT_MIN_MS, PARTY_ACCEPT_MAX_MS));
	}

	/**
	 * The inviter-side rules of a normal invite (party ban, event, cursed weapon, jail, Olympiad, a pending request,
	 * leadership, the Dimensional Rift, a full party), with the same messages the stock handler sends (FPC-110).
	 * @return {@code true} if this player may invite someone now
	 */
	private static boolean mayInviteTownFake(Player player)
	{
		final Party party = player.getParty();
		final TownFakeInviteRules.Refusal refusal = TownFakeInviteRules.inviterRefusal(player.isPartyBanned(), player.isRegisteredOnEvent(), player.isCursedWeaponEquipped(), player.isJailed(), player.isInOlympiadMode(), player.isProcessingRequest(), party != null, (party != null) && party.isLeader(player), (party != null) && party.isInDimensionalRift(), (party == null) ? 0 : party.getMemberCount());
		switch (refusal)
		{
			case NONE:
			{
				return true;
			}
			case PARTY_BANNED:
			{
				player.sendMessage("You have been reported as an illegal program user, so participating in a party is not allowed.");
				player.sendPacket(ActionFailed.STATIC_PACKET);
				return false;
			}
			case EVENT:
			{
				player.sendMessage("Event paticipants cannot be invited to parties."); // same text as the stock handler
				return false;
			}
			case CURSED_WEAPON:
			{
				player.sendPacket(SystemMessageId.INVALID_TARGET);
				return false;
			}
			case JAILED:
			{
				player.sendMessage("You cannot invite a player while is in Jail."); // same text as the stock handler
				return false;
			}
			case OLYMPIAD:
			{
				player.sendMessage("A user currently participating in the Olympiad cannot send party and friend invitations.");
				return false;
			}
			case BUSY:
			{
				player.sendPacket(SystemMessageId.WAITING_FOR_ANOTHER_REPLY);
				return false;
			}
			case NOT_LEADER:
			{
				player.sendPacket(SystemMessageId.ONLY_THE_LEADER_CAN_GIVE_OUT_INVITATIONS);
				return false;
			}
			case DIMENSIONAL_RIFT:
			{
				player.sendMessage("You cannot invite a player when you are in the Dimensional Rift.");
				return false;
			}
			default:
			{
				player.sendPacket(SystemMessageId.THE_PARTY_IS_FULL);
				return false;
			}
		}
	}

	/** The agreed bot accepts: it steps out of the crowd as a phantom with its own identity and joins the party. */
	private void acceptPartyInvite(Player player, String botName)
	{
		if ((player == null) || !player.isOnline())
		{
			return;
		}
		final Npc bot = resolveBot(botName);
		final FakePlayerBehaviorManager behavior = FakePlayerBehaviorManager.getInstance();
		if ((bot == null) || !behavior.canLeaveForParty(bot))
		{
			player.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY);
			if (bot != null)
			{
				sendChat(player, botName, Rnd.nextBoolean() ? "cant rn sry" : "sec, busy rn");
			}
			return;
		}
		// The party may have changed while the bot looked at the invite (filled up, leadership passed on). Nothing is
		// spent yet, so the agreement stays and the player can invite again once there is room.
		if (!partyStillTakesMember(player))
		{
			return;
		}
		final boolean targeted = player.getTarget() == bot;
		final FakePlayerBehaviorManager.PartyLeave leave = behavior.leaveForParty(bot);
		if (leave == null)
		{
			player.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY);
			return;
		}
		final Player member = PhantomManager.getInstance().spawnPartyMemberAs(leave.getLook(), leave.getLocation(), leave.getHeading());
		if (member == null)
		{
			// Could not become a phantom (name taken, population cap): put the fake back where it stood.
			behavior.returnFromParty(leave, leave.getLocation());
			player.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY);
			sendChat(player, botName, "cant rn sry");
			return;
		}
		if (!PhantomPartyManager.getInstance().joinFromTownFake(player, member, lastSeen -> returnToTown(leave, lastSeen)))
		{
			// The join failed at the last step; the release already put the fake back. Tell the player and keep the
			// agreement, so the next invite works without talking again (FPC-112).
			if (!partyStillTakesMember(player))
			{
				return;
			}
			player.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY);
			return;
		}
		// Joined: the agreement is used up.
		PARTY_AGREED.remove(dealKey(player.getName(), botName));
		PARTY_OPEN.remove(botName.toLowerCase());
		if (targeted)
		{
			player.setTarget(member); // the fake the player had selected is now this character
		}
	}

	/**
	 * @return {@code true} if the player's party can still take a member; otherwise the player is told why (full party,
	 *         or no longer the leader)
	 */
	private static boolean partyStillTakesMember(Player player)
	{
		final Party party = player.getParty();
		if (party == null)
		{
			return true;
		}
		if (!party.isLeader(player))
		{
			player.sendPacket(SystemMessageId.ONLY_THE_LEADER_CAN_GIVE_OUT_INVITATIONS);
			return false;
		}
		if (!TownFakeInviteRules.mayAddMember(true, true, party.getMemberCount()))
		{
			player.sendPacket(SystemMessageId.THE_PARTY_IS_FULL);
			return false;
		}
		return true;
	}

	/** The party is over: the same bot goes back to being a town fake, where it stood if that is home, else at home later. */
	private static void returnToTown(FakePlayerBehaviorManager.PartyLeave leave, Location lastSeen)
	{
		final FakePlayerBehaviorManager behavior = FakePlayerBehaviorManager.getInstance();
		if (behavior.isHome(leave, lastSeen))
		{
			behavior.returnFromParty(leave, lastSeen);
		}
		else
		{
			ThreadPool.schedule(() -> behavior.returnFromParty(leave, null), PARTY_RETURN_HOME_MS);
		}
	}

	/**
	 * The bot answers an invite it has not agreed to yet, through the brain so the turn stays in the conversation
	 * history, or with a canned line when the brain is offline. Runs while the caller holds the bot in
	 * {@link #PARTY_JOINING} and releases it at the end.
	 * @param player the inviting player
	 * @param botName the invited bot
	 * @param afterTalk {@code true} if they talked about partying first: the bot decides now, and its PARTY tag makes it
	 *            join at once; {@code false} for an invite out of the blue, already declined, where the bot only asks
	 *            what they want and never agrees on this turn
	 */
	private void answerInvite(Player player, String botName, boolean afterTalk)
	{
		final String joining = botName.toLowerCase();
		final AtomicBoolean answered = new AtomicBoolean();
		final AtomicBoolean accepting = new AtomicBoolean();
		// Runs exactly once, also when the brain queue drops this turn: the bot is freed for the next invite, and an
		// invite that got no answer at all is declined so it does not hang.
		final Runnable release = () ->
		{
			if (!accepting.get())
			{
				PARTY_JOINING.remove(joining);
			}
			if (afterTalk && !answered.get())
			{
				player.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY);
			}
		};
		final String key = BrainConversationExecutor.key(player.getName(), botName);
		final boolean queued = BrainConversationExecutor.submit(key, onComplete -> ThreadPool.schedule( //
			() -> BrainExecutor.runBrainWork(() ->
			{
				final Npc bot = resolveBot(botName);
				final String aiReply = (bot == null) ? null : askBrain(player, botName, afterTalk ? INVITE_AFTER_TALK : INVITE_OUT_OF_BLUE, bot);
				final boolean yes = afterTalk && (bot != null) && (aiReply != null) && PARTY_TAG.matcher(aiReply).find() && FakePlayerBehaviorManager.getInstance().canLeaveForParty(bot);
				String line = (aiReply == null) ? "" : stripOwnName(PARTY_TAG.matcher(MEET_TAG.matcher(SHOP_TAG.matcher(aiReply).replaceAll("")).replaceAll("")).replaceAll("").trim(), bot);
				answered.set(true);
				if (yes)
				{
					notePartyAgreed(player.getName(), botName);
					accepting.set(true);
					if (!line.isEmpty())
					{
						sendChat(player, botName, line);
					}
					ThreadPool.schedule(() ->
					{
						try
						{
							acceptPartyInvite(player, botName);
						}
						finally
						{
							PARTY_JOINING.remove(joining);
						}
					}, Rnd.get(PARTY_ACCEPT_MIN_MS, PARTY_ACCEPT_MAX_MS));
					return;
				}
				if (afterTalk)
				{
					player.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY);
				}
				sendChat(player, botName, line.isEmpty() ? cannedInviteQuestion() : line);
			}, () ->
			{
				release.run();
				onComplete.run();
			}), //
			afterTalk ? Rnd.get(PARTY_ACCEPT_MIN_MS, PARTY_ACCEPT_MAX_MS) : Rnd.get(PARTY_ACCEPT_MAX_MS, PARTY_ACCEPT_MAX_MS + 2000)));
		if (!queued)
		{
			release.run();
		}
	}

	/** @return a short "what do you want?" line for when the brain is offline */
	private static String cannedInviteQuestion()
	{
		switch (Rnd.get(4))
		{
			case 0:
			{
				return "?";
			}
			case 1:
			{
				return "wat u need?";
			}
			case 2:
			{
				return "hm? whats up";
			}
			default:
			{
				return "?? do i know u";
			}
		}
	}

	/**
	 * @return the proper-cased name of a whisper-able roaming bot, or {@code null} if the name is not a
	 *         live fake player or it is an AFK store vendor (those are treated as offline shops)
	 */
	public String talkableBotName(String name)
	{
		final Npc bot = resolveBot(name);
		if (bot == null)
		{
			return null;
		}
		// AFK vendors are unreachable; a temporary deal vendor stays reachable for cancel/renegotiate.
		if (isStoreVendor(bot) && !FakePlayerBehaviorManager.getInstance().isDealVendor(bot))
		{
			return null;
		}
		return bot.getName();
	}

	/**
	 * Resolves a fake player by name: template bots through the spawn table, procedurally generated bots
	 * by scanning the live world (their names are not in {@link FakePlayerData}).
	 */
	private Npc resolveBot(String name)
	{
		if ((name == null) || name.isEmpty())
		{
			return null;
		}
		// Template fake players are the only ones registered in FakePlayerData. Guard with getProperName
		// first: getNpcIdByName unboxes a null Integer (NPE) for unknown/generated names.
		final String proper = FakePlayerData.getInstance().getProperName(name);
		if (proper != null)
		{
			final Spawn spawn = SpawnTable.getInstance().getAnySpawn(FakePlayerData.getInstance().getNpcIdByName(proper));
			if ((spawn != null) && (spawn.getLastSpawn() != null))
			{
				return spawn.getLastSpawn();
			}
		}
		// Procedurally generated bots: their names are not in FakePlayerData, so scan the live world.
		for (WorldObject object : World.getInstance().getVisibleObjects())
		{
			if (object.isNpc())
			{
				final Npc npc = object.asNpc();
				if (npc.isFakePlayer() && name.equalsIgnoreCase(npc.getName()))
				{
					return npc;
				}
			}
		}
		return null;
	}

	private static String normalizeMeetSpot(String spot)
	{
		return FakePlayerChatParsing.normalizeMeetSpot(spot);
	}

	/**
	 * If the bot's whisper reply carries a {@code [[MEET:spot]]} tag, send it walking to that spot, then
	 * strip the tag so the player only sees the natural line.
	 * @return the cleaned reply text
	 */
	private String handleMeetRequest(String reply, String playerMessage, Player player, Npc bot)
	{
		if (reply == null)
		{
			return "";
		}

		boolean cancelled = false;
		boolean handledShop = false;
		boolean moved = false; // the bot was actually sent to meet / a store was opened this line (FPC-051 review, finding 6)
		// Java owns what the bot says about where it is once a meet action runs: the model's line is written before
		// the action and often claims arrival ("im at gk") while the bot has only just started walking.
		boolean travelling = false; // a meet started and the bot is walking there now
		String failedSpot = null; // a meet was agreed but no spot could be found beside that landmark
		boolean cancelledByWords = false; // the player's own words called the deal off (no tag needed)
		boolean alreadyThere = false; // a repeat meet for the spot the bot is already waiting at
		boolean cancelAsked = false; // the model cancelled but the player's words were unclear: the bot asks instead
		BrainDealContext deal = null;
		// A SHOP tag, or a MEET tag naming a place: the model proposed an action. If nothing ran, Java says so instead of
		// sending the model's line (or an empty line when the reply was only the tag).
		final Matcher anyMeet = MEET_TAG.matcher(reply);
		final boolean proposedAction = SHOP_TAG.matcher(reply).find() || (anyMeet.find() && !"cancel".equalsIgnoreCase(normalizeMeetSpot(anyMeet.group(1))));

		// Roaming bots and bots running a temporary deal store both negotiate here (the latter so the player
		// can renegotiate or cancel mid-deal); only static AFK vendors are excluded.
		if ((bot != null) && (!isStoreVendor(bot) || FakePlayerBehaviorManager.getInstance().isDealVendor(bot)))
		{
			// SHOP tag: the bot commits to a real store for a specific item/price. Open it now if it is
			// already waiting with the player, otherwise arm it and make sure it walks over to meet.
			//
			// A SHOP tag only ever means "the deal we already negotiated is agreed, open it now". It is NEVER the
			// source of truth for direction, item, or price: a weak model routinely flips SELL/BUY, mangles the item
			// name, and drops the "k" on the price inside the tag. Those terms come only from the Java-owned deal
			// context that the original WTS/WTB ad (or a later accepted counteroffer) stored. So:
			// - If there is NO stored deal for this (player, bot), the tag is unanchored (a model hallucination or an
			//   expired deal); Java refuses to create any real store state from it. The bot may still speak; it just
			//   cannot open a store no server-side deal backs (FPC-051 review, section 6.1).
			// - The executable price is ALWAYS the server-side deal price: the opening quote, or the negotiated price
			//   once maybeHandleCounterOffer locked it. The model can never choose a money value (section 6.2).
			// FPC-060: the model tag is a proposal, not the authority for WHEN the deal commits. Java opens/arms the
			// store only when the player's own latest message reads like acceptance (isDealAccept). A [[SHOP]] paired
			// with a "nah, not interested" is ignored and the deal stays in negotiation, so the model no longer owns
			// the state transition (it never owned the item/side/price, which come from the deal context).
			final Matcher shop = SHOP_TAG.matcher(reply);
			deal = ACTIVE_DEALS.get(dealKey(player.getName(), bot.getName()));

			// The player's own words decide a cancel. "sorry no deal" ends the deal even when the model forgets the
			// [[MEET:cancel]] tag; before, the bot said goodbye while the server kept the offer, meet or store alive. A
			// message that also names a new price ("no deal at 15k, 12k?") is haggling, not a cancel, and is left to the
			// counteroffer handling.
			final Long askedAt = CANCEL_ASKED.remove(dealKey(player.getName(), bot.getName()));
			final boolean confirmsCancel = (askedAt != null) && ((System.currentTimeMillis() - askedAt) < CANCEL_ASK_MS) && FakePlayerChatParsing.isCancelConfirm(playerMessage);
			if ((deal != null) && (confirmsCancel || (FakePlayerChatParsing.isDealCancel(playerMessage) && (FakePlayerChatParsing.parseCounterOffer(playerMessage) <= 0))))
			{
				FakePlayerBehaviorManager.getInstance().cancelDeal(bot, player);
				clearDeal(player.getName(), bot.getName()); // also when the bot held no behavior state for it
				cancelled = true;
				cancelledByWords = true;
			}

			if (!cancelled && shop.find() && (deal != null) && FakePlayerChatParsing.isDealAccept(playerMessage) && !isNegotiationHold(deal))
			{
				final boolean botSells = "SELL".equalsIgnoreCase(deal.side);
				final ItemTemplate item = FakePlayerStoreFactory.findItemByName(deal.item);
				if (item != null)
				{
					final int price = deal.unitPrice;
					final int storeType = botSells ? PrivateStoreType.SELL.getId() : PrivateStoreType.BUY.getId();
					final FakePlayerBehaviorManager behavior = FakePlayerBehaviorManager.getInstance();
					final int requestedCount = behavior.getPendingDealCount(bot, item.getId());
					final List<FakePlayerStoreItem> stock = botSells ? FakePlayerStoreFactory.dealSellStock(item.getId(), price, requestedCount, DEAL_ENCHANT.getOrDefault(dealKey(player.getName(), bot.getName()), 0)) : FakePlayerStoreFactory.dealBuyStock(item.getId(), price, requestedCount, DEAL_ENCHANT.getOrDefault(dealKey(player.getName(), bot.getName()), 0));
					if (!stock.isEmpty())
					{
						final String title = FakePlayerStoreFactory.title(botSells ? "SELL" : "BUY", stock);
						handledShop = true;
						moved = true; // a store was opened or armed and the bot is heading to the meet
						if (behavior.isWaitingAtMeet(bot))
						{
							behavior.openDealNow(bot, storeType, stock, title); // already here -> open immediately
						}
						else if (behavior.setupDeal(bot, player, storeType, stock, title))
						{
							final Matcher meet = MEET_TAG.matcher(reply);
							final String spot = (meet.find() && !"cancel".equalsIgnoreCase(normalizeMeetSpot(meet.group(1)))) ? normalizeMeetSpot(meet.group(1)) : "gatekeeper";
							if (behavior.requestMeet(bot, spot, player))
							{
								travelling = true;
							}
							else
							{
								// The deal stays pending (it lapses on the offer timer) so the player can name another spot.
								moved = false;
								failedSpot = spot;
							}
						}
						else
						{
							moved = false; // the bot is reserved by someone else: nothing was armed
						}
					}
				}
			}

			if (!handledShop && !cancelled)
			{
				// Plain MEET handling (no shop committed this line).
				final Matcher meet = MEET_TAG.matcher(reply);
				if (meet.find())
				{
					final String spot = normalizeMeetSpot(meet.group(1));
					if ("cancel".equalsIgnoreCase(spot))
					{
						// FPC-061: tear the deal down only when a deal actually exists AND the player's own message
						// expresses cancellation. A bare [[MEET:cancel]] with no player cancel intent (a hallucinated
						// or injected tag) must not stand the bot down or drop a live deal.
						if ((deal != null) && FakePlayerChatParsing.isDealCancel(playerMessage))
						{
							// FPC-067: cancel the WHOLE deal lifecycle (pending offer, active meet, or open store) and
							// clear the chat context in one authoritative call, so a pre-meet cancel does not leave the
							// bot reserved until the offer TTL. cancelDeal clears ACTIVE_DEALS itself.
							FakePlayerBehaviorManager.getInstance().cancelDeal(bot, player);
							cancelled = true;
						}
						else if (deal != null)
						{
							cancelAsked = true; // FPC-199: the model heard a cancel the word check missed, so ask
						}
					}
					else if ((deal != null) && FakePlayerChatParsing.isDealAccept(playerMessage) && !isNegotiationHold(deal))
					{
						// Positive anchor (FPC-051 review, finding 6) plus player-intent gate (FPC-060): only move the
						// bot when a real, server-owned deal exists for this (player, bot) AND the player's latest
						// message reads like agreement to meet. Without a deal a [[MEET]] is unanchored, and without
						// acceptance the model does not get to decide the bot walks over.
						final FakePlayerBehaviorManager behavior = FakePlayerBehaviorManager.getInstance();
						if (behavior.isWaitingAtMeet(bot) && spot.equals(behavior.getMeetSpot(bot)))
						{
							// Already standing at that very spot for this meet: nothing to walk to, just keep waiting.
							behavior.noteMeetInteraction(bot, player);
							alreadyThere = true;
						}
						else if (behavior.requestMeet(bot, spot, player))
						{
							moved = true;
							travelling = true;
						}
						else
						{
							failedSpot = spot;
						}
					}
				}
				else
				{
					// No tag: if already waiting for this player, they are still engaged -> keep waiting.
					FakePlayerBehaviorManager.getInstance().noteMeetInteraction(bot, player);
				}
			}
		}

		if (failedSpot != null)
		{
			return meetFailedLine(failedSpot);
		}
		if (travelling)
		{
			return meetTransitLine();
		}
		if (cancelAsked)
		{
			// FPC-199: before, a tag-only [[MEET:cancel]] that the word check refused left the bot silent and the store
			// open. Now it asks, and a short "yes" next calls the deal off.
			CANCEL_ASKED.put(dealKey(player.getName(), bot.getName()), System.currentTimeMillis());
			return Rnd.nextBoolean() ? "so u calling it off?" : "u cancelling the deal?";
		}
		final String cleaned = stripOwnName(MEET_TAG.matcher(SHOP_TAG.matcher(reply).replaceAll("")).replaceAll("").trim(), bot);
		if (cancelledByWords && proposedAction)
		{
			return dealCancelledLine(); // the model's line was written for the meet or store the player just called off
		}
		if (proposedAction && !moved && !alreadyThere && !cancelled)
		{
			// The model proposed a meet or store but Java ran nothing. Without a deal there is nothing to meet for, so
			// the bot must not sound like it is coming; with a deal still in negotiation, keep its line or ask.
			if (deal == null)
			{
				return noDealLine();
			}
			if (cleaned.isEmpty())
			{
				return Rnd.nextBoolean() ? "so we got a deal or not?" : "u want it or not?";
			}
		}
		if (!cleaned.isEmpty())
		{
			return cleaned;
		}
		if (cancelled)
		{
			return "k np";
		}
		// Only answer "omw" when the bot was actually sent somewhere / a store was opened. If the model returned only
		// tags that resolved to no action (an unanchored SHOP/MEET, a foreign tag), stay silent rather than claiming
		// to be on the way when nothing happened (FPC-051 review, finding 6).
		return moved ? "omw" : "";
	}

	/**
	 * Drops a leading "botname:" the model sometimes writes before its line. With a tag-only reply such as
	 * "zephdil: [[MEET:cancel]]" the player otherwise received just "zephdil:" once the tag was removed.
	 * @param line the reply with action tags already removed
	 * @param bot the answering bot, may be null
	 * @return the line without the bot's own name prefix
	 */
	private static String stripOwnName(String line, Npc bot)
	{
		if ((bot == null) || (bot.getName() == null) || bot.getName().isEmpty())
		{
			return line;
		}
		final String name = bot.getName();
		if ((line.length() > name.length()) && line.regionMatches(true, 0, name, 0, name.length()) && (line.charAt(name.length()) == ':'))
		{
			return line.substring(name.length() + 1).trim();
		}
		return line;
	}

	/** What the bot says when a meet has just started: it is on its way, never already there. */
	private static String meetTransitLine()
	{
		switch (Rnd.get(4))
		{
			case 0:
			{
				return "omw";
			}
			case 1:
			{
				return "k omw";
			}
			case 2:
			{
				return "on my way";
			}
			default:
			{
				return "heading there now";
			}
		}
	}

	/** What the bot says when no spot could be found beside the agreed landmark (none nearby, or no free ground). */
	private static String meetFailedLine(String spot)
	{
		final String place = "warehouse".equals(spot) ? "wh" : "shop".equals(spot) ? "shop" : "gk";
		return Rnd.nextBoolean() ? ("cant find the " + place + " from here, where r u?") : ("no " + place + " near me, meet somewhere else?");
	}

	/** What the bot says when the player called the deal off. */
	private static String dealCancelledLine()
	{
		switch (Rnd.get(3))
		{
			case 0:
			{
				return "k np";
			}
			case 1:
			{
				return "np, maybe next time";
			}
			default:
			{
				return "all good, cya";
			}
		}
	}

	/** What the bot says when the model agreed to a meet or store but no server-side deal exists with this player. */
	private static String noDealLine()
	{
		return Rnd.nextBoolean() ? "wait what deal? we never set anything up" : "we got nothing lined up tho, post it in trade";
	}

	/** A seated private-store vendor is an AFK shop and never chats. */
	private static boolean isStoreVendor(Npc npc)
	{
		final FakePlayerAppearance look = npc.getFakePlayerAppearance();
		return (look != null) && (look.getPrivateStoreType() != 0);
	}

	/** @return a short phrase like "in Giran" or "near Aden" for the bot's current position (NPC or phantom). */
	public static String nearestLocation(Creature creature)
	{
		if (creature == null)
		{
			return "";
		}
		int best = -1;
		long bestDistanceSq = Long.MAX_VALUE;
		for (int i = 0; i < TOWN_COORDS.length; i++)
		{
			final long dx = creature.getX() - TOWN_COORDS[i][0];
			final long dy = creature.getY() - TOWN_COORDS[i][1];
			final long distanceSq = (dx * dx) + (dy * dy);
			if (distanceSq < bestDistanceSq)
			{
				bestDistanceSq = distanceSq;
				best = i;
			}
		}
		if (best < 0)
		{
			return "";
		}
		return (Math.sqrt(bestDistanceSq) < 3000 ? "in " : "near ") + TOWN_NAMES[best];
	}
	
	public static FakePlayerChatManager getInstance()
	{
		return SingletonHolder.INSTANCE;
	}
	
	private static class SingletonHolder
	{
		protected static final FakePlayerChatManager INSTANCE = new FakePlayerChatManager();
	}
}
