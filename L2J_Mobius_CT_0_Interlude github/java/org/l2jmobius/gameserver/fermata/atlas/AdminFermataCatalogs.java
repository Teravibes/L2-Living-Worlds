package org.l2jmobius.gameserver.fermata.atlas;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.handler.IAdminCommandHandler;

/**
 * {@code //fermata_catalogs_reload} rebuilds the Atlas and crafting catalogues, for example after {@code //reload buylist}, which does not rebuild them on its own.
 */
// FERMATA-ADAPT: add admin_fermata_catalogs_reload to the pack's AdminCommands config; until then AdminData grants it to the highest access level only.
public class AdminFermataCatalogs implements IAdminCommandHandler
{
	private static final String[] ADMIN_COMMANDS =
	{
		"admin_fermata_catalogs_reload"
	};
	
	@Override
	public boolean onCommand(String command, Player player)
	{
		FermataCatalogs.reload();
		player.sendMessage("Fermata catalogues rebuilt.");
		return true;
	}
	
	@Override
	public String[] getCommandList()
	{
		return ADMIN_COMMANDS;
	}
}
