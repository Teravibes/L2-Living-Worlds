package org.l2jmobius.gameserver.livingpop;

import static org.l2jmobius.gameserver.livingpop.LivingPopulationFixture.*;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.Delayed;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.managers.CursedWeaponsManager;
import org.l2jmobius.gameserver.managers.FakePlayerChatManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.managers.PhantomPartyManager;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.stat.PlayerStat;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/** Native population party orchestration with captured game/resolver work and controlled party services. */
public class LivingPopulationPlayerPartiesTest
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
		final List<Long> delays = new ArrayList<>();
		Timers() { super(1); }
		@Override public ScheduledFuture<?> schedule(Runnable work, long delay, TimeUnit unit) { Deferred task = new Deferred(work); pending.add(task); delays.add(unit.toMillis(delay)); return task; }
	}
	private static final class Resolver extends ScheduledThreadPoolExecutor
	{
		final Queue<Runnable> pending = new ArrayDeque<>();
		Resolver() { super(1); }
		@Override public void execute(Runnable work) { pending.add(work); }
	}
	private static final class GameQueue extends ThreadPoolExecutor
	{
		final Queue<Runnable> pending = new ArrayDeque<>();
		GameQueue() { super(1, 1, 1, TimeUnit.SECONDS, new LinkedBlockingQueue<>()); }
		@Override public void execute(Runnable work) { pending.add(work); }
	}
	private static Object invoke(Manager manager, String name, Class<?>[] types, Object... args) throws Exception
	{
		Object owner = manager; Class<?> type = LivingPopulationManager.class;
		try { type.getDeclaredMethod(name, types); }
		catch (NoSuchMethodException moved) { owner = field(type, "_playerParties").get(manager); type = owner.getClass(); }
		var method = type.getDeclaredMethod(name, types); method.setAccessible(true);
		try { return method.invoke(owner, args); }
		catch (InvocationTargetException failure) { if (failure.getCause() instanceof Exception cause) { throw cause; } throw failure; }
	}
	private static Player player(int id, String name, int level) throws Exception
	{
		Player player = allocate(Player.class); set(player, "_objectId", id); set(player, "_name", name); set(player, "_isOnline", true); set(player, "_location", new Location(0, 0, 0));
		PlayerTemplate template = allocate(PlayerTemplate.class); set(template, "_playerClass", PlayerClass.FIGHTER); set(player, "_template", template);
		PlayerStat stat = new PlayerStat(player); set(stat, "_level", (byte) level); set(player, "_stat", stat);
		Recorder client = allocate(Recorder.class); client.packets = new ArrayList<>(); set(player, "_client", client); return player;
	}
	private static String refusal(Manager manager, ColdBot bot, Player owner) throws Exception { return (String) invoke(manager, "partyRefusal", new Class<?>[] {ColdBot.class, Player.class}, bot, owner); }
	private static String lastWhisper(Player owner) throws Exception
	{
		List<ServerPacket> packets = ((Recorder) owner.getClient()).packets;
		for (int i = packets.size() - 1; i >= 0; i--) { if (packets.get(i) instanceof CreatureSay) { return (String) get(packets.get(i), "_text"); } }
		return null;
	}
	@SuppressWarnings("unchecked")
	public static void main(String[] args) throws Exception
	{
		Manager manager = manager(Path.of(System.getProperty("lw.test.root"))); field(LivingClock.class, "_speed").setInt(null, 1);
		Player owner = player(9101, "PartyOwner", 20), actor = player(9102, "PartyBot", 20);
		ColdBot bot = bot(81); bot.setName("PartyBot"); bot.setCharId(9102); bots(manager).add(bot);
		Map<Integer, Player> players = (Map<Integer, Player>) field(World.class, "_allPlayers").get(null); Map<Integer, WorldObject> objects = (Map<Integer, WorldObject>) field(World.class, "_allObjects").get(null);
		players.put(9101, owner); CharInfoTable.names.put("partyowner", 9101); CharInfoTable.names.put("partybot", 9102);
		Timers timers = new Timers(); GameQueue game = new GameQueue(); Resolver resolver = new Resolver();
		var timerField = field(ThreadPool.class, "SCHEDULED_POOL"); var gameField = field(ThreadPool.class, "INSTANT_POOL"); Object oldTimer = timerField.get(null), oldGame = gameField.get(null); timerField.set(null, timers); gameField.set(null, game);
		HotColdHandoff handoff = (HotColdHandoff) get(manager, "_handoff"); Set<Long> joining = (Set<Long>) get(manager, "_joining"); Set<Long> pending = (Set<Long>) get(handoff, "_pending");
		try
		{
			check(!manager.onPartyInvite(owner, "PartyBot") && manager.formAlliedParty(owner).equals("Living bots are off on this server."), "disabled party entry points"); set(manager, "_executor", resolver);
			check(!manager.onPartyInvite(null, "PartyBot") && !manager.onPartyInvite(owner, "Unknown"), "missing invitation identity");
			set(owner, "_isOnline", false); check(refusal(manager, bot, owner).equals(""), "offline refusal has no message"); set(owner, "_isOnline", true);
			joining.add(81L); check(refusal(manager, bot, owner).equals(""), "duplicate joining refusal is silent"); joining.clear();
			field(LivingClock.class, "_speed").setInt(null, 2); check(refusal(manager, bot, owner).equals("cant join pts rn, the world runs at 2x"), "speed refusal wording"); field(LivingClock.class, "_speed").setInt(null, 1);
			CursedWeaponsManager.bearer = 9101; check(refusal(manager, bot, owner).equals("no pt with a cursed sword around, sry"), "cursed owner refusal"); CursedWeaponsManager.bearer = -1;
			bot.setActivity(ColdLife.DEAD); check(refusal(manager, bot, owner).equals("im dead rn, ask me later"), "dead bot refusal"); bot.setActivity(ColdLife.CLASS_MASTER); check(refusal(manager, bot, owner).equals("doing my class change rn, ask me after"), "class-change refusal"); bot.setActivity(ColdLife.HUNTING);
			check(refusal(manager, bot, owner) == null, "free same-level hunter may join");
			check(invoke(manager, "levelGapRefusal", new Class<?>[] {int.class, int.class, boolean.class}, 20, 30, false) == null && invoke(manager, "levelGapRefusal", new Class<?>[] {int.class, int.class, boolean.class}, 20, 80, true) == null, "gap boundary and support exception");
			check(invoke(manager, "levelGapRefusal", new Class<?>[] {int.class, int.class, boolean.class}, 20, 31, false).equals("too low for u, im 20 :/"), "low-level refusal wording");
			Party humanParty = allocate(Party.class); set(humanParty, "_members", new java.util.concurrent.CopyOnWriteArrayList<>(List.of(actor, owner))); set(owner, "_party", humanParty);
			check(refusal(manager, bot, owner).equals("ur in a pt already, ask ur leader to inv me"), "human nonleader refusal"); set(owner, "_party", null);
			FakePlayerChatManager.agreed = false; check(manager.onPartyInvite(owner, "PartyBot") && !joining.contains(81L) && timers.pending.size() == 1, "unagreed invite declines after a delay");
			check(FakePlayerChatManager.whisper != null, "out-of-blue invite uses quiet whisper path"); timers.pending.clear(); FakePlayerChatManager.agreed = true;
			check(manager.onPartyInvite(owner, "PartyBot") && joining.contains(81L) && timers.pending.size() == 2, "agreed invite queues activation and readiness checks");
			int delayed = timers.pending.size(); manager.onPartyInvite(owner, "PartyBot"); check(timers.pending.size() == delayed, "duplicate invitation queues no additional activation");
			check(timers.delays.stream().allMatch(delay -> delay >= 1000 && delay <= 2500), "original answer/poll delay ranges");
			timers.pending.remove().run(); check(resolver.pending.size() == 1, "activation stays on original resolver"); timers.pending.clear(); resolver.pending.clear();
			invoke(manager, "waitLiveThenJoin", new Class<?>[] {Player.class, ColdBot.class, long.class}, owner, bot, 0L); timers.pending.remove().run(); check(!joining.contains(81L) && lastWhisper(owner).equals("sry cant rn"), "activation timeout clears joining state");
			PhantomManager.actors.put(81L, actor); objects.put(9102, actor); pending.add(81L); joining.add(81L); set(owner, "_isOnline", false);
			invoke(manager, "waitLiveThenJoin", new Class<?>[] {Player.class, ColdBot.class, long.class}, owner, bot, Long.MAX_VALUE); timers.pending.remove().run(); check(!joining.contains(81L) && PhantomPartyManager.joins == 0, "disconnect before activation prevents joining and cleans wait"); set(owner, "_isOnline", true);
			Map<Integer, Long> botInvites = (Map<Integer, Long>) get(manager, "_botInvites"); botInvites.put(9101, 81L);
			check(manager.onBotInviteAccepted(actor, owner) && joining.contains(81L) && game.pending.size() == 1, "accepted bot invite dispatches game work"); check(!manager.onBotInviteAccepted(actor, owner), "duplicate answer consumed once");
			game.pending.remove().run(); check(PhantomPartyManager.joins == 1 && handoff.isPartied(81) && !joining.contains(81L), "native join uses actual handoff and clears pending flag");
			PhantomPartyManager.release.accept(null); check(!handoff.isPartied(81), "party release returns bot to own plans");
			PhantomPartyManager.accept = false; botInvites.put(9101, 81L); manager.onBotInviteAccepted(actor, owner); game.pending.remove().run(); check(!handoff.isPartied(81) && !joining.contains(81L), "failed service join releases ownership"); PhantomPartyManager.accept = true;
			invoke(manager, "offeredInShout", new Class<?>[] {ColdBot.class, String.class, boolean.class}, bot, "PartyOwner", true);
			FakePlayerChatManager.PartyOffer offer = (FakePlayerChatManager.PartyOffer) invoke(manager, "partyOfferFor", new Class<?>[] {Player.class, ColdBot.class}, owner, bot);
			check(offer != null, "shout offer is available to same player"); offer.onNo().run(); offer.onNo().run(); check(((Map<?, ?>) get(manager, "_partyOffers")).isEmpty(), "duplicate no clears precisely its offer");
			invoke(manager, "offeredInShout", new Class<?>[] {ColdBot.class, String.class, boolean.class}, bot, "PartyOwner", true);
			offer = (FakePlayerChatManager.PartyOffer) invoke(manager, "partyOfferFor", new Class<?>[] {Player.class, ColdBot.class}, owner, bot); offer.onYes().accept(true); int packets = ((Recorder) owner.getClient()).packets.size(); offer.onYes().accept(true);
			check(botInvites.get(9101) == 81L && ((Recorder) owner.getClient()).packets.size() == packets, "yes sends one invite and cannot replay");
			botInvites.clear(); set(owner, "_activeRequester", null); set(actor, "_requestExpireTime", 0); PhantomManager.actors.clear(); objects.remove(9102); pending.clear();
			PhantomPartyManager.refusal = "channel not available"; check(manager.formAlliedParty(owner).equals("channel not available"), "allied service refusal preserved"); PhantomPartyManager.refusal = null;
			field(LivingClock.class, "_speed").setInt(null, 2); check(manager.formAlliedParty(owner).contains("cold simulation runs at 2x"), "allied speed gate"); field(LivingClock.class, "_speed").setInt(null, 1);
			check(manager.formAlliedParty(owner).startsWith("Not enough living bots"), "allied minimum population");
			for (int i = 0; i < 10; i++) { ColdBot next = bot(82 + i); next.setName("Ally" + i); next.setClassId(i == 0 ? PlayerClass.PALADIN.getId() : i == 1 ? PlayerClass.BISHOP.getId() : i == 2 ? PlayerClass.PROPHET.getId() : PlayerClass.FIGHTER.getId()); bots(manager).add(next); }
			List<ColdBot> chosen = (List<ColdBot>) invoke(manager, "alliedPick", new Class<?>[] {Player.class}, owner);
			check(chosen.size() == 9 && chosen.get(0).getClassId() == PlayerClass.PALADIN.getId() && chosen.get(1).getClassId() == PlayerClass.BISHOP.getId() && chosen.get(2).getClassId() == PlayerClass.PROPHET.getId(), "allied role ordering and party cap");
			PhantomPartyManager.open = false; check(manager.formAlliedParty(owner).equals(""), "failed channel creation returns same empty response"); PhantomPartyManager.open = true;
			String allied = manager.formAlliedParty(owner); check(allied.equals("Allied party 4 (living bots): 9 bots are on their way.") && resolver.pending.size() == 9 && joining.size() == 9 && timers.pending.size() == 10, "allied activation count, message and deferred cleanup");
			PhantomPartyManager.open = false; while (!timers.pending.isEmpty()) { timers.pending.remove().run(); } check(joining.isEmpty() && PhantomPartyManager.closed == 1, "closed allied ownership clears waits and empty-group cleanup"); resolver.pending.clear(); PhantomPartyManager.open = true;
			PhantomManager.actors.put(81L, actor); pending.add(81L); PhantomPartyManager.AlliedGroup group = new PhantomPartyManager.AlliedGroup();
			invoke(manager, "joinAllied", new Class<?>[] {Player.class, ColdBot.class, Player.class, PhantomPartyManager.AlliedGroup.class}, owner, bot, actor, group); check(PhantomPartyManager.alliedJoins == 1 && handoff.isPartied(81), "allied join retains handoff ownership"); PhantomPartyManager.release.accept(null); check(!handoff.isPartied(81), "allied release clears ownership");
			System.out.println("OBS:player-parties:joins=" + PhantomPartyManager.joins + ":allied=" + PhantomPartyManager.alliedJoins + ":joining=" + joining.size() + ":chosen=" + chosen.stream().map(ColdBot::getId).toList());
			System.out.println("Player parties: " + checks + " checks passed");
		}
		finally { set(manager, "_executor", null); resolver.shutdownNow(); timers.shutdownNow(); game.shutdownNow(); timerField.set(null, oldTimer); gameField.set(null, oldGame); players.remove(9101); objects.remove(9102); PhantomManager.actors.clear(); pending.clear(); }
	}
}
