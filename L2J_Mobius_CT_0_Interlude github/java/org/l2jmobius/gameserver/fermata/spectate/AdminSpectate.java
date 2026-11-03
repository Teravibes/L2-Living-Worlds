package org.l2jmobius.gameserver.fermata.spectate;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.handler.IAdminCommandHandler;

/**
 * {@code //spectate <online character name>}. The client's compact panel provides Exit.
 */
public class AdminSpectate implements IAdminCommandHandler
{
	private static final String[] ADMIN_COMMANDS =
	{
		"admin_spectate"
	};

	@Override
	public boolean onCommand(String command, Player player)
	{
		final String[] parts = command.trim().split("\\s+", 2);
		if (parts.length != 2)
		{
			player.sendMessage("Usage: //spectate playerName");
			return false;
		}

		SpectateManager.start(player, parts[1]);
		return true;
	}

	@Override
	public String[] getCommandList()
	{
		return ADMIN_COMMANDS;
	}
}
