package modules.autopilot;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.handler.IVoicedCommandHandler;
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
 * {@code .autopilot}: the hot-bot field-hunter logic in {@link PhantomManager} plays your own character around where you
 * stand, exactly as it plays a field phantom of your class. Clicking to move hands control back (keyboard movement does not);
 * the camera, windows and selecting a target do not. Teleporting or logging out also stops it; dying stops it in the core.
 */
public class AutopilotModule implements GameModule
{
	/** Players who turned autopilot on, for the on-screen status line. */
	private final Set<Integer> _shown = ConcurrentHashMap.newKeySet();

	@Override
	public void onEnable(ModuleContext context)
	{
		if (!context.config().getBoolean("Enabled", false))
		{
			return;
		}
		final boolean gmOnly = context.config().getBoolean("GmOnly", true);
		if (context.config().getBoolean("ShowStatus", true))
		{
			// The bot's current decision as white text at the top of the screen, like the Invasion and Survival timers.
			ThreadPool.scheduleAtFixedRate(this::showStatus, 1000, 1000);
		}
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
				final PhantomManager manager = PhantomManager.getInstance();
				if (manager.stopAutopilot(player))
				{
					player.sendMessage("Autopilot off.");
				}
				else if (manager.startAutopilot(player))
				{
					_shown.add(player.getObjectId());
					player.sendMessage("Autopilot on: the bot logic plays your character around this spot. Click to move or type .autopilot to take back control.");
				}
				else
				{
					player.sendMessage("Autopilot cannot start right now (dead, Olympiad, private store, or already driven by the bots).");
				}
				return true;
			}

			@Override
			public String[] getCommandList()
			{
				return new String[]
				{
					"autopilot"
				};
			}
		});
		// The client sends a move request only for your own click or key press; the bot logic moves you server side.
		context.events().<OnPlayerMoveRequest> onGlobal(EventType.ON_PLAYER_MOVE_REQUEST, e -> stop(e.getPlayer(), "Autopilot off: you took control."));
		context.events().<OnCreatureTeleported> onGlobal(EventType.ON_CREATURE_TELEPORTED, e ->
		{
			if (e.getCreature().isPlayer())
			{
				stop(e.getCreature().asPlayer(), "Autopilot off: you teleported.");
			}
		});
		context.events().<OnPlayerLogout> onGlobal(EventType.ON_PLAYER_LOGOUT, e -> stop(e.getPlayer(), null));
		context.logging().info("Autopilot enabled: .autopilot" + (gmOnly ? " (GM only)." : "."));
	}

	private void showStatus()
	{
		for (Integer id : _shown)
		{
			final Player player = World.getInstance().getPlayer(id);
			final String status = (player == null) ? null : PhantomManager.getInstance().autopilotStatus(player);
			if (status == null)
			{
				_shown.remove(id); // stopped (any reason) or logged out
				continue;
			}
			player.sendPacket(new ExShowScreenMessage(status, ExShowScreenMessage.TOP_CENTER, 1500));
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
