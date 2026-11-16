package org.l2jmobius.gameserver.livingpop;

import static org.l2jmobius.gameserver.livingpop.LivingPopulationFixture.*;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.Delayed;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.managers.FakePlayerChatManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDamageReceived;
import org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/** Actual social orchestration; brain responses and actor lookup are isolated per-fixture boundaries. */
public class LivingPopulationSocialTest
{
	private static final class Recorder extends GameClient
	{
		List<ServerPacket> packets;
		Recorder() { super(null); }
		@Override public void sendPacket(ServerPacket packet) { packets.add(packet); }
	}
	private static final class Deferred extends FutureTask<Void> implements ScheduledFuture<Void>
	{
		Deferred(Runnable work) { super(work, null); }
		@Override public long getDelay(TimeUnit unit) { return 0; }
		@Override public int compareTo(Delayed other) { return 0; }
	}
	private static final class Timers extends ScheduledThreadPoolExecutor
	{
		final Queue<Runnable> pending = new ArrayDeque<>();
		Timers() { super(1); }
		@Override public ScheduledFuture<?> schedule(Runnable work, long delay, TimeUnit unit) { Deferred task = new Deferred(work); pending.add(task); return task; }
	}
	private static Object invoke(Manager manager, String name, Class<?>[] types, Object... args) throws Exception
	{
		Object owner = manager; Class<?> type = LivingPopulationManager.class;
		try { type.getDeclaredMethod(name, types); }
		catch (NoSuchMethodException moved) { owner = field(type, "_social").get(manager); type = owner.getClass(); }
		var method = type.getDeclaredMethod(name, types); method.setAccessible(true);
		try { return method.invoke(owner, args); }
		catch (InvocationTargetException failure) { if (failure.getCause() instanceof Exception cause) { throw cause; } throw failure; }
	}
	private static void ask(Manager manager, ColdBot bot, String fallback) throws Exception
	{
		invoke(manager, "askShout", new Class<?>[] {ColdBot.class, Player.class, String.class, String.class, boolean.class, int.class, int.class, long.class, int.class, int.class, String.class, String.class}, bot, null, "Human", "where is a quiet spot", true, 0, 0, 123L, -1, -1, "", fallback);
	}
	@SuppressWarnings("unchecked")
	public static void main(String[] args) throws Exception
	{
		Manager manager = manager(Path.of(System.getProperty("lw.test.root"))); freezeTime(1_800_000_000_000L); set(manager, "_random", new java.util.Random(42));
		ColdBot bot = bot(71); bot.setName("SocialBot"); bot.setTown("FixtureTown"); bots(manager).add(bot);
		Player human = allocate(Player.class); set(human, "_objectId", 9001); set(human, "_name", "Human"); set(human, "_isOnline", true);
		Recorder recorder = allocate(Recorder.class); recorder.packets = new ArrayList<>(); set(human, "_client", recorder);
		Player character = allocate(Player.class); set(character, "_objectId", 9002); set(character, "_name", "SocialBot"); set(character, "_isOnline", true);
		PlayerTemplate template = allocate(PlayerTemplate.class); set(template, "_playerClass", PlayerClass.FIGHTER); set(human, "_template", template); set(character, "_template", template);
		Map<Integer, Player> players = (Map<Integer, Player>) field(World.class, "_allPlayers").get(null); players.put(9001, human);
		Timers timers = new Timers(); var scheduleField = field(ThreadPool.class, "SCHEDULED_POOL"); Object oldSchedule = scheduleField.get(null); scheduleField.set(null, timers);
		ScheduledThreadPoolExecutor resolver = new ScheduledThreadPoolExecutor(1);
		boolean oldEnabled = FakePlayersConfig.FAKE_PLAYERS_ENABLED, oldChat = FakePlayersConfig.FAKE_PLAYER_CHAT;
		try
		{
			check(!manager.shoutReply("Human", "hello", true, 0), "chatter disabled"); manager.setChatter(new LivingChatter.Settings(true, 0, 0));
			check(!manager.shoutReply(null, "hello", true, 0) && !manager.shoutReply("Human", " ", true, 0), "missing shout input refused");
			FakePlayersConfig.FAKE_PLAYER_BOT_CHAT_CHAIN_DEPTH = 2; check(!manager.shoutReply("OtherBot", "hello", false, 2), "chain depth gate");
			FakePlayerChatManager.thin = true; check(!manager.shoutReply("OtherBot", "lol", false, 0), "thin bot line cannot start chain"); FakePlayerChatManager.thin = false;
			FakePlayerChatManager.allowBudget = false; check(!manager.shoutReply("Human", "great weather today", true, 0), "public budget gate"); FakePlayerChatManager.allowBudget = true;
			check(manager.shoutReply("Human", "great weather today", true, 0), "human shout selects bot");
			check(FakePlayerChatManager.pending != null && FakePlayerChatManager.memory.contains("profile"), "brain receives actual contextual prompt");
			int sent = recorder.packets.size(); FakePlayerChatManager.pending.accept("nice evening for hunting");
			check(recorder.packets.size() == sent + 1 && get(recorder.packets.get(sent), "_text").equals("nice evening for hunting"), "supplied brain line broadcast unchanged");
			ask(manager, bot, null); int refunds = FakePlayerChatManager.refunded; int fallbackCount = FakePlayerChatManager.townFallbacks; FakePlayerChatManager.pending.accept("im lvl 99");
			check(FakePlayerChatManager.refunded == refunds + 1 && FakePlayerChatManager.townFallbacks == fallbackCount + 1, "invalid level claim refunds slot and delegates player answer");
			ask(manager, bot, "near the village"); FakePlayerChatManager.pending.accept(null); check(timers.pending.size() == 1, "brain timeout queues existing typing fallback");
			sent = recorder.packets.size(); timers.pending.remove().run(); check(recorder.packets.size() == sent + 1 && get(recorder.packets.get(sent), "_text").equals("near the village"), "timeout fallback text preserved");
			ask(manager, bot, null); bot.setActivity(ColdLife.DEAD); sent = recorder.packets.size(); FakePlayerChatManager.pending.accept("nice evening for hunting"); check(recorder.packets.size() == sent, "pending reply suppressed after bot becomes ineligible"); bot.setActivity(ColdLife.HUNTING);
			long since = System.currentTimeMillis() - 10_000L; bot.getRelationships().partyStarted(9001, "Human", since);
			Map<String, Long> together = (Map<String, Long>) get(manager, "_partyTogether"); together.put("71:9001", since);
			invoke(manager, "endPartyMemories", new Class<?>[] {long.class}, since + 6000);
			Relationships.Memory memory = bot.getRelationships().memory(9001, System.currentTimeMillis()); check(together.isEmpty() && memory.parties() == 1 && memory.partyMs() == 6000, "party lifetime remembered exactly once");
			invoke(manager, "endPartyMemories", new Class<?>[] {long.class}, since + 7000); check(bot.getRelationships().memory(9001, System.currentTimeMillis()).partyMs() == 6000, "repeated finalization cannot duplicate party time");
			invoke(manager, "rememberWhisper", new Class<?>[] {Player.class, String.class, String.class, String.class}, human, "socialbot", "hello", "welcome");
			memory = bot.getRelationships().memory(9001, System.currentTimeMillis()); check(memory.lines().size() == 2 && memory.met() == 2, "case-insensitive whisper memory");
			set(human, "_isOnline", false); invoke(manager, "rememberWhisper", new Class<?>[] {Player.class, String.class, String.class, String.class}, human, "SocialBot", "ignored", "ignored");
			check(bot.getRelationships().memory(9001, System.currentTimeMillis()).lines().size() == 2, "offline whisper is not remembered");
			check(invoke(manager, "livingTalk", new Class<?>[] {Player.class, String.class, boolean.class}, human, "SocialBot", false) == null, "nonhuman live-talk gate"); set(human, "_isOnline", true);
			manager.setMemoryPrompt(true); Object talk = invoke(manager, "livingTalk", new Class<?>[] {Player.class, String.class, boolean.class}, human, "SocialBot", false);
			check(talk instanceof FakePlayerChatManager.LivingTalk && ((FakePlayerChatManager.LivingTalk) talk).memory().contains("hello"), "living talk includes recorded memory");
			Object foreign = new Object(); character.addListener(new ConsumerEventListener(character, EventType.ON_CREATURE_DAMAGE_RECEIVED, (OnCreatureDamageReceived event) -> { }, foreign));
			invoke(manager, "watchFights", new Class<?>[] {long.class, Player.class}, 71L, character); invoke(manager, "watchFights", new Class<?>[] {long.class, Player.class}, 71L, character);
			check(character.getListeners(EventType.ON_CREATURE_DAMAGE_RECEIVED).size() == 2 && character.getListeners(EventType.ON_CREATURE_DEATH).size() == 1, "fight listeners registered once with foreign listener retained");
			check(character.getListeners(EventType.ON_CREATURE_DAMAGE_RECEIVED).stream().filter(l -> l.getOwner() == manager).count() == 1, "original manager is listener owner");
			invoke(manager, "onBotHit", new Class<?>[] {long.class, Player.class, Creature.class}, 71L, character, human); invoke(manager, "onBotHit", new Class<?>[] {long.class, Player.class, Creature.class}, 71L, character, human);
			check(bot.getRelationships().memory(9001, System.currentTimeMillis()).attacks() == 1, "close hits count as one fight");
			((Map<String, Long>) get(manager, "_fightAt")).put("71:9001", System.currentTimeMillis() - 120001L);
			invoke(manager, "onBotHit", new Class<?>[] {long.class, Player.class, Creature.class}, 71L, character, human); check(bot.getRelationships().memory(9001, System.currentTimeMillis()).attacks() == 2, "later fight is remembered");
			invoke(manager, "onBotKilled", new Class<?>[] {long.class, Player.class, Creature.class}, 71L, character, human); check(bot.getRelationships().memory(9001, System.currentTimeMillis()).kills() == 1, "player kill memory");
			character.removeListenerIf(EventType.ON_CREATURE_DAMAGE_RECEIVED, listener -> listener.getOwner() == manager); check(character.getListeners(EventType.ON_CREATURE_DAMAGE_RECEIVED).size() == 1, "identity removal retains foreign registration");
			Map<Long, LivingChatter.Presence> presence = (Map<Long, LivingChatter.Presence>) get(manager, "_presence"); manager.setChatter(null); invoke(manager, "presenceTick", new Class<?>[] {Map.class, long.class, long.class}, Map.of(), 1000L, LivingClock.now()); check(presence.isEmpty(), "disabled presence has no effect");
			manager.setChatter(new LivingChatter.Settings(true, 0, 0)); invoke(manager, "presenceTick", new Class<?>[] {Map.class, long.class, long.class}, Map.of(), 1000L, LivingClock.now()); check(presence.get(71L) == LivingChatter.Presence.ON, "first presence pass only records state");
			bot.setActivity(ColdLife.AFK); invoke(manager, "presenceTick", new Class<?>[] {Map.class, long.class, long.class}, Map.of(), 2000L, LivingClock.now()); check(presence.get(71L) == LivingChatter.Presence.AFK, "AFK presence transition"); bot.setActivity(ColdLife.HUNTING);
			invoke(manager, "presenceTick", new Class<?>[] {Map.class, long.class, long.class}, Map.of(), 3000L, LivingClock.now()); check(!((Map<?, ?>) get(manager, "_afkPasses")).containsKey(71L), "returning clears AFK pass state");
			invoke(manager, "gossipTick", new Class<?>[] {Map.class, long.class, long.class}, Map.of(), 600001L, LivingClock.now()); check(((Long) get(manager, "_worldGossipAt")) == 600001L, "gossip attempt advances world cooldown");
			invoke(manager, "gossipTick", new Class<?>[] {Map.class, long.class, long.class}, Map.of(), 600002L, LivingClock.now()); check(((Long) get(manager, "_worldGossipAt")) == 600001L, "gossip cooldown blocks repeat");
			check((Boolean) invoke(manager, "fitsGroup", new Class<?>[] {ColdBot.class, Player.class, int.class}, bot, null, 20), "free cold hunter fits same-level group");
			bot.setParty(99, 71); check(!(Boolean) invoke(manager, "fitsGroup", new Class<?>[] {ColdBot.class, Player.class, int.class}, bot, null, 20), "bot party membership blocks shout offer"); bot.setParty(0, 0);
			check(!(Boolean) invoke(manager, "fitsGroup", new Class<?>[] {ColdBot.class, Player.class, int.class}, bot, null, 80), "group level mismatch");
			PhantomManager.actors.put(71L, character); invoke(manager, "relationTick", new Class<?>[0]); check(((Map<?, ?>) get(manager, "_relationWatched")).containsKey(71L), "relation pass tracks current actor");
			PhantomManager.actors.clear(); invoke(manager, "relationTick", new Class<?>[0]); check(((Map<?, ?>) get(manager, "_relationWatched")).isEmpty(), "relation pass drops cooled actor bookkeeping");
			check(!manager.handleWhisper(human, "SocialBot", "hello"), "whisper routing disabled without resolver");
			set(manager, "_executor", resolver); FakePlayersConfig.FAKE_PLAYERS_ENABLED = true; FakePlayersConfig.FAKE_PLAYER_CHAT = true;
			check(manager.handleWhisper(human, "sOcIaLbOt", "hello again") && FakePlayerChatManager.whisper.equals("SocialBot:hello again"), "public whisper delegates resolved identity and exact line");
			check(!manager.handleWhisper(human, "Unknown", "hello"), "unknown recipient declined");
			FakePlayersConfig.FAKE_PLAYER_CHAT = false; check(!manager.handleWhisper(human, "SocialBot", "hello"), "live chat configuration gate");
			manager.handlePartyChat(null, "join clan"); set(manager, "_closing", true); call(manager, "safeRelationTick"); call(manager, "safeShoutTick");
			memory = bot.getRelationships().memory(9001, System.currentTimeMillis());
			System.out.println("OBS:social:parties=" + memory.parties() + ":partyMs=" + memory.partyMs() + ":attacks=" + memory.attacks() + ":kills=" + memory.kills() + ":refunds=" + FakePlayerChatManager.refunded + ":fallbacks=" + FakePlayerChatManager.townFallbacks);
			System.out.println("Social: " + checks + " checks passed");
		}
		finally { set(manager, "_executor", null); resolver.shutdownNow(); FakePlayersConfig.FAKE_PLAYERS_ENABLED = oldEnabled; FakePlayersConfig.FAKE_PLAYER_CHAT = oldChat; players.remove(9001); scheduleField.set(null, oldSchedule); timers.shutdownNow(); PhantomManager.actors.clear(); }
	}
}


