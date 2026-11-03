package org.l2jmobius.gameserver.fermata.cctv;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.spectate.SpectateManager;
import org.l2jmobius.gameserver.handler.IAdminCommandHandler;

/**
 * {@code //cctv <online character name>}: opens one of up to four passive picture-in-picture windows without suspending the admin.
 */
public class AdminCctv implements IAdminCommandHandler
{
	private static final String[] ADMIN_COMMANDS =
	{
		"admin_cctv"
	};

	@Override
	public boolean onCommand(String command, Player player)
	{
		final String[] parts = command.trim().split("\\s+", 2);
		if (parts.length != 2)
		{
			player.sendMessage("Usage: //cctv playerName");
			return false;
		}

		SpectateManager.startCctv(player, parts[1]);
		return true;
	}

	@Override
	public String[] getCommandList()
	{
		return ADMIN_COMMANDS;
	}
}
