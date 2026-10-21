package org.l2jmobius.gameserver.ui;

import org.l2jmobius.commons.ui.ServerCenterBridge;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;

/** Game-only counters for the local server center, installed after server initialization. */
public final class ServerCenterMetrics
{
	private ServerCenterMetrics()
	{
	}

	public static void ready()
	{
		ServerCenterBridge.ready(ServerCenterMetrics::population);
	}

	private static int[] population()
	{
		int players = 0;
		final PhantomManager manager = PhantomManager.getInstance();
		for (Player player : World.getInstance().getPlayers())
		{
			if (!manager.isPhantom(player) && player.isOnline() && !player.isInOfflineMode() && (player.getClient() != null))
			{
				players++;
			}
		}
		return new int[] { players, LivingPopulationManager.getInstance().botCount() };
	}
}
