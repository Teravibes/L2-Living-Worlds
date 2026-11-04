package org.l2jmobius.gameserver.fermata.polymorph;

import java.util.StringTokenizer;

import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.handler.IAdminCommandHandler;
import org.l2jmobius.gameserver.network.SystemMessageId;

/**
 * {@code //polymorph <npcId>} acts on the targeted player, or on the GM when there is no creature target. On a target that is already polymorphed it unpolymorphs instead and ignores the id. A mounted target is dismounted first.
 */
public class AdminPolymorph implements IAdminCommandHandler
{
	// FERMATA-ADAPT: add admin_polymorph to the pack's AdminCommands.xml; without an entry only the highest access level gets it. Check that the pack's scripts register no handler with the same name.
	private static final String[] ADMIN_COMMANDS =
	{
		"admin_polymorph"
	};
	
	@Override
	public boolean onCommand(String command, Player player)
	{
		final WorldObject target = player.getTarget();
		if ((target != null) && target.isCreature() && !target.isPlayer())
		{
			// FERMATA-ADAPT: players only. Mobius has no NPC polymorph state and this feature doesn't need one.
			player.sendMessage("Only players can be polymorphed.");
			return false;
		}
		
		final Player targetPlayer = (target != null) && target.isPlayer() ? target.asPlayer() : player;
		if (targetPlayer.isMounted())
		{
			targetPlayer.dismount();
		}
		
		if (targetPlayer.getPolymorphTemplate() != null)
		{
			FermataPolymorph.unpolymorph(targetPlayer);
			return true;
		}
		
		final int npcId;
		try
		{
			final StringTokenizer st = new StringTokenizer(command);
			st.nextToken();
			npcId = Integer.parseInt(st.nextToken());
		}
		catch (Exception e)
		{
			player.sendMessage("Usage: //polymorph npcId");
			return false;
		}
		
		if (!FermataPolymorph.polymorph(targetPlayer, npcId))
		{
			player.sendPacket(SystemMessageId.APPLICANT_INFORMATION_IS_INCORRECT);
			return false;
		}
		
		return true;
	}
	
	@Override
	public String[] getCommandList()
	{
		return ADMIN_COMMANDS;
	}
}
