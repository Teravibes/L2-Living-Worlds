package modules.autopilot;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.handler.IVoicedCommandHandler;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureTeleported;
import org.l2jmobius.gameserver.model.events.holders.actor.player.OnPlayerLogout;
import org.l2jmobius.gameserver.model.events.holders.actor.player.OnPlayerMoveRequest;
import org.l2jmobius.gameserver.modules.GameModule;
import org.l2jmobius.gameserver.modules.ModuleContext;
import org.l2jmobius.gameserver.network.serverpackets.ExShowScreenMessage;

/**
 * Testing tools for the bots.
 * <ul>
 * <li>{@code .autopilot}: your own character lives as a hot Living Population bot (the same life step and hunter logic the
 * hot living bots run): it hunts, leaves a zone it has outgrown, goes to town, shops, trains and changes class. It spends
 * and changes the character like a bot, so use a test character. {@code .autopilot spot} only hunts around where you
 * stand (the plain field hunter). Clicking to move, the command again, or logging out hands control back.</li>
 * <li>{@code .follow <name>}: you follow a real living bot, hidden and unhurt, so it stays live and you see what it does.
 * {@code .follow} alone or a click to move stops it.</li>
 * </ul>
 */
public class AutopilotModule implements GameModule
{
	private static final double WATCH_FOLLOW_RANGE = 200;
	private static final double WATCH_JUMP_RANGE = 2500;
	private static final double WATCH_WAKE_RANGE = 1000;

	/** A watcher's target and the hide/invulnerable state it had before. */
	private static final class Watch
	{
		final String name;
		final boolean invisible;
		final boolean invul;

		Watch(String name, Player watcher)
		{
			this.name = name;
			invisible = watcher.isInvisible();
			invul = watcher.isInvul();
		}
	}

	private final Map<Integer, Boolean> _shown = new ConcurrentHashMap<>();
	private final Map<Integer, Watch> _watches = new ConcurrentHashMap<>();

	@Override
	public void onEnable(ModuleContext context)
	{
		if (!context.config().getBoolean("Enabled", false))
		{
			return;
		}
		final boolean gmOnly = context.config().getBoolean("GmOnly", true);
		final boolean showStatus = context.config().getBoolean("ShowStatus", true);
		ThreadPool.scheduleAtFixedRate(() -> tick(showStatus), 1000, 1000);
		context.handlers().registerVoicedCommand(new IVoicedCommandHandler()
		{
			@Override
			public boolean onCommand(String command, Player player, String params)
			{
				if (gmOnly && !player.isGM())
				{
					player.sendMessage("Autopilot: GM only (GmOnly = True in config/module.ini).");
					return true;
				}
				if ("follow".equals(command))
				{
					watch(player, (params == null) ? "" : params.trim());
				}
				else
				{
					autopilot(player, (params != null) && params.trim().equalsIgnoreCase("spot"));
				}
				return true;
			}

			@Override
			public String[] getCommandList()
			{
				return new String[]
				{
					"autopilot",
					"follow"
				};
			}
		});
		// The client sends a move request only for your own click; the bots move you server side.
		context.events().<OnPlayerMoveRequest> onGlobal(EventType.ON_PLAYER_MOVE_REQUEST, e ->
		{
			stop(e.getPlayer(), "Autopilot off: you took control.");
			unwatch(e.getPlayer(), "Follow off: you moved.");
		});
		context.events().<OnCreatureTeleported> onGlobal(EventType.ON_CREATURE_TELEPORTED, e ->
		{
			// A living bot teleports on its own (gatekeeper, Scroll of Escape, back to town after dying): only a spot autopilot stops.
			if (e.getCreature().isPlayer() && (LivingPopulationManager.getInstance().pilotStatus(e.getCreature().asPlayer()) == null))
			{
				stop(e.getCreature().asPlayer(), "Autopilot off: you teleported.");
			}
		});
		context.events().<OnPlayerLogout> onGlobal(EventType.ON_PLAYER_LOGOUT, e ->
		{
			stop(e.getPlayer(), null);
			unwatch(e.getPlayer(), null);
		});
		context.logging().info("Autopilot enabled: .autopilot, .follow" + (gmOnly ? " (GM only)." : "."));
	}

	private void autopilot(Player player, boolean spot)
	{
		final PhantomManager manager = PhantomManager.getInstance();
		if (manager.stopAutopilot(player))
		{
			player.sendMessage("Autopilot off.");
			return;
		}
		if (_watches.containsKey(player.getObjectId()))
		{
			player.sendMessage("Stop following first (.follow).");
			return;
		}
		if (!manager.startAutopilot(player))
		{
			player.sendMessage("Autopilot cannot start right now (dead, Olympiad, private store, or already driven by the bots).");
			return;
		}
		_shown.put(player.getObjectId(), Boolean.TRUE);
		final String refused = spot ? "" : LivingPopulationManager.getInstance().pilot(player);
		if (refused == null)
		{
			player.sendMessage("Autopilot on as a living bot: it hunts, changes zones, goes to town, shops, trains and changes class like the living bots.");
			player.sendMessage("It spends your adena, sells loot and swaps gear like a bot. Use a test character. Click to move or type .autopilot to take back control.");
		}
		else
		{
			player.sendMessage("Autopilot on: the bot logic hunts around this spot" + (spot ? "" : (" (not as a living bot: " + refused + ")")) + ". Click to move or type .autopilot to take back control.");
		}
	}

	private void watch(Player player, String name)
	{
		if (unwatch(player, "Follow off."))
		{
			return;
		}
		if (name.isEmpty())
		{
			player.sendMessage("Usage: .follow <living bot name>. Type .follow again to stop.");
			return;
		}
		if (PhantomManager.getInstance().isAutopilot(player))
		{
			player.sendMessage("Turn autopilot off first (.autopilot).");
			return;
		}
		final LivingPopulationManager.Watched bot = LivingPopulationManager.getInstance().watched(name);
		if (bot == null)
		{
			player.sendMessage("No living bot is named " + name + ".");
			return;
		}
		_watches.put(player.getObjectId(), new Watch(bot.name(), player));
		player.setInvisible(true);
		player.setInvul(true);
		player.broadcastUserInfo();
		player.setRunning();
		player.sendMessage("Following " + bot.name() + ": you are hidden and cannot be hurt. Type .follow or click to move to stop.");
	}

	/** @return whether the player was watching */
	private boolean unwatch(Player player, String message)
	{
		final Watch watch = (player == null) ? null : _watches.remove(player.getObjectId());
		if (watch == null)
		{
			return false;
		}
		player.setInvisible(watch.invisible);
		player.setInvul(watch.invul);
		player.broadcastUserInfo();
		if (!player.isDead())
		{
			player.getAI().setIntention(Intention.IDLE);
		}
		if (message != null)
		{
			player.sendMessage(message);
		}
		return true;
	}

	private void tick(boolean showStatus)
	{
		for (Integer id : _shown.keySet())
		{
			final Player player = World.getInstance().getPlayer(id);
			final String status = (player == null) ? null : PhantomManager.getInstance().autopilotStatus(player);
			if (status == null)
			{
				_shown.remove(id); // stopped (any reason) or logged out
				continue;
			}
			if (showStatus)
			{
				player.sendPacket(new ExShowScreenMessage(status, ExShowScreenMessage.TOP_CENTER, 1500));
			}
		}
		for (Map.Entry<Integer, Watch> entry : _watches.entrySet())
		{
			final Player watcher = World.getInstance().getPlayer(entry.getKey());
			if (watcher == null)
			{
				_watches.remove(entry.getKey());
				continue;
			}
			if (watcher.isDead())
			{
				unwatch(watcher, "Follow off: you died.");
				continue;
			}
			if (watcher.isTeleporting())
			{
				continue; // still loading in from the last jump
			}
			try
			{
				follow(watcher, entry.getValue(), showStatus);
			}
			catch (RuntimeException e)
			{
				unwatch(watcher, "Follow off: " + e.getMessage());
			}
		}
	}

	/** Keeps the watcher beside its bot: walks after it, jumps when it teleported, and waits at its row while it is cold. */
	private void follow(Player watcher, Watch watch, boolean showStatus)
	{
		final LivingPopulationManager.Watched bot = LivingPopulationManager.getInstance().watched(watch.name);
		if (bot == null)
		{
			unwatch(watcher, "Follow off: " + watch.name + " is gone.");
			return;
		}
		final Player live = World.getInstance().getPlayer(bot.name());
		final boolean hot = (live != null) && PhantomManager.getInstance().isLivingPopulation(live);
		if (hot)
		{
			final double distance = watcher.calculateDistance2D(live);
			if (distance > WATCH_JUMP_RANGE)
			{
				watcher.teleToLocation(live.getX(), live.getY(), live.getZ());
			}
			else if ((distance > WATCH_FOLLOW_RANGE) && (watcher.getAI().getIntention() != Intention.FOLLOW))
			{
				watcher.setRunning();
				watcher.getAI().setIntention(Intention.FOLLOW, live);
			}
		}
		else if (Math.hypot(watcher.getX() - bot.x(), watcher.getY() - bot.y()) > WATCH_WAKE_RANGE)
		{
			watcher.teleToLocation(bot.x(), bot.y(), bot.z()); // stand by its row so it goes live
		}
		if (showStatus)
		{
			final String line = "Following " + bot.name() + " (level " + (hot ? live.getLevel() : bot.level()) + "): " + bot.doing() + (hot ? "" : "  |  cold, waiting for it to go live");
			watcher.sendPacket(new ExShowScreenMessage(line, ExShowScreenMessage.TOP_CENTER, 1500));
		}
	}

	private static void stop(Player player, String message)
	{
		if (PhantomManager.getInstance().stopAutopilot(player) && (message != null))
		{
			player.sendMessage(message);
		}
	}
}
