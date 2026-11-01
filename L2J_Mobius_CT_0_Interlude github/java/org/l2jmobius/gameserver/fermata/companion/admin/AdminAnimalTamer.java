package org.l2jmobius.gameserver.fermata.companion.admin;

import java.util.StringTokenizer;

import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.companion.CompanionRoster;
import org.l2jmobius.gameserver.fermata.companion.CompanionService;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionReason;
import org.l2jmobius.gameserver.handler.IAdminCommandHandler;

/**
 * {@code //animal_tamer [on|off] [name]}: grants or revokes Animal Tamer on the target, yourself or the named character, online or not. Granting teaches Tame Beast and Beast
 * Lore; revoking stores the active companion and leaves the roster dormant until granted again. Without on/off it reports the flag.
 * <p>
 * FERMATA-ADAPT: add {@code <admin command="admin_animal_tamer" accessLevel="7" />} to this pack's admin command rights file.
 */
public class AdminAnimalTamer implements IAdminCommandHandler
{
	private static final String[] ADMIN_COMMANDS =
	{
		"admin_animal_tamer"
	};
	
	@Override
	public boolean onCommand(String command, Player player)
	{
		final StringTokenizer st = new StringTokenizer(command, " ");
		st.nextToken();
		
		Boolean grant = null;
		String name = null;
		while (st.hasMoreTokens())
		{
			final String token = st.nextToken();
			if ((grant == null) && (token.equalsIgnoreCase("on") || token.equalsIgnoreCase("off")))
			{
				grant = token.equalsIgnoreCase("on");
			}
			else
			{
				name = token;
			}
		}
		
		final Player online;
		final int charId;
		final String charName;
		if (name != null)
		{
			online = World.getInstance().getPlayer(name);
			charId = (online != null) ? online.getObjectId() : CharInfoTable.getInstance().getIdByName(name);
			charName = (online != null) ? online.getName() : name;
			if (charId <= 0)
			{
				player.sendMessage("No character is named " + name + ".");
				return false;
			}
		}
		else
		{
			online = ((player.getTarget() != null) && player.getTarget().isPlayer()) ? player.getTarget().asPlayer() : player;
			charId = online.getObjectId();
			charName = online.getName();
		}
		
		final CompanionService service = CompanionService.getInstance();
		if (grant == null)
		{
			final CompanionRoster roster = service.getRoster(charId);
			if (roster == null)
			{
				player.sendMessage(charName + ": Animal Tamer status is only shown for online characters. Use //animal_tamer on|off [name].");
			}
			else
			{
				player.sendMessage(charName + " is " + (roster.isTamer() ? "an Animal Tamer" : "not an Animal Tamer") + " with " + roster.size() + " companion(s)" + (roster.isDormant() ? " (dormant)." : "."));
			}
			
			return true;
		}
		
		final CompanionReason reason = service.setTamer(charId, online, grant);
		if (reason != CompanionReason.OK)
		{
			player.sendMessage("Couldn't change the Animal Tamer flag of " + charName + ".");
			return false;
		}
		
		player.sendMessage(charName + (grant ? " is now an Animal Tamer." : " is no longer an Animal Tamer; their companions are dormant."));
		if ((online != null) && (online != player))
		{
			online.sendMessage(grant ? "You have become an Animal Tamer." : "You are no longer an Animal Tamer. Your companions rest until you are granted the title again.");
		}
		
		return true;
	}
	
	@Override
	public String[] getCommandList()
	{
		return ADMIN_COMMANDS;
	}
}
