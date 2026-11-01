package org.l2jmobius.gameserver.fermata.polymorph;

import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.network.serverpackets.DeleteObject;

/**
 * Player polymorph. Mobius has no polymorph, so the state lives in {@code Player._polymorphTemplate}, in memory only, and a logout clears it. Speeds, collision, actions and identity stay the player's.
 */
public final class FermataPolymorph
{
	private FermataPolymorph()
	{
	}
	
	/**
	 * @param player the player
	 * @param npcId the NPC to appear as
	 * @return {@code false} for an unknown NPC id
	 */
	public static boolean polymorph(Player player, int npcId)
	{
		final NpcTemplate template = NpcData.getInstance().getTemplate(npcId);
		if (template == null)
		{
			return false;
		}
		
		player.setPolymorphTemplate(template);
		refresh(player);
		return true;
	}
	
	public static void unpolymorph(Player player)
	{
		player.setPolymorphTemplate(null);
		refresh(player);
	}
	
	/**
	 * Everyone nearby learns the character again. Only the watchers are re-introduced, which avoids Mobius's spawn events and its removal from the world maps.
	 * @param player the player
	 */
	private static void refresh(Player player)
	{
		World.getInstance().forEachVisibleObject(player, Player.class, watcher ->
		{
			if (player.isVisibleFor(watcher))
			{
				watcher.sendPacket(new DeleteObject(player));
				player.sendInfo(watcher);
				player.getAI().describeStateToPlayer(watcher);
			}
		});
		
		// Its FD:0023 companion follows through FermataCompanions, including the clear.
		player.updateUserInfo();
	}
}
