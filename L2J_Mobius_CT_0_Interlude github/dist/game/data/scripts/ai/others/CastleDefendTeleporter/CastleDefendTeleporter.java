/*
 * This file is part of the L2J Mobius project.
 * 
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package ai.others.CastleDefendTeleporter;

import java.util.HashMap;
import java.util.Map;

import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.script.Script;
import org.l2jmobius.gameserver.model.siege.Castle;
import org.l2jmobius.gameserver.model.siege.Siege;

/**
 * Living World: the castle defenders' teleporters that the Mercenary Posting Ticket (Teleporter) items place (FPC-840).<br>
 * A defending clan member picks a spot and lands on one of its three points; anyone else gets the refusal line. Spots come from
 * the NPC's pos_xNN/pos_yNN/pos_zNN parameters (first digit = the reply number). Dialogues and logic follow aCis.
 */
public class CastleDefendTeleporter extends Script
{
	private static final Map<Integer, String[]> DIALOGUES = new HashMap<>();
	static
	{
		// Gludio, Dion, Giran, Oren, Innadril, Goddard, Schuttgart: 3 teleporters each.
		for (int first : new int[]
		{
			35092,
			35134,
			35176,
			35218,
			35308,
			35352,
			35544
		})
		{
			for (int i = 0; i < 3; i++)
			{
				DIALOGUES.put(first + i, new String[]
				{
					"first_group_" + (i + 1) + ".html",
					"first_group_" + (i + 1) + "_no.html"
				});
			}
		}
		// Aden and Rune: 5 teleporters each.
		for (int i = 0; i < 5; i++)
		{
			DIALOGUES.put(35261 + i, new String[]
			{
				"second_group_" + (i + 1) + ".html",
				"second_group_no.html"
			});
			DIALOGUES.put(35497 + i, new String[]
			{
				"third_group_" + (i + 1) + ".html",
				"third_group_no.html"
			});
		}
	}
	
	private CastleDefendTeleporter()
	{
		for (int npcId : DIALOGUES.keySet())
		{
			addStartNpc(npcId);
			addTalkId(npcId);
			addFirstTalkId(npcId);
		}
	}
	
	@Override
	public String onEvent(String event, Npc npc, Player player)
	{
		if ((npc == null) || (player == null) || !isDefender(npc, player))
		{
			return null;
		}
		
		final int reply;
		try
		{
			reply = Integer.parseInt(event.trim());
		}
		catch (NumberFormatException e)
		{
			return null;
		}
		
		if ((reply < 0) || (reply > 4))
		{
			return null;
		}
		
		final StatSet params = npc.getTemplate().getParameters();
		final int point = getRandom(1, 3);
		final String key = String.valueOf(reply) + point;
		final int x = params.getInt("pos_x" + key, 0);
		final int y = params.getInt("pos_y" + key, 0);
		final int z = params.getInt("pos_z" + key, 0);
		if ((x == 0) && (y == 0))
		{
			return null;
		}
		
		player.teleToLocation(x, y, z);
		return null;
	}
	
	@Override
	public String onFirstTalk(Npc npc, Player player)
	{
		final String[] dialogue = DIALOGUES.get(npc.getId());
		if (dialogue == null)
		{
			return null;
		}
		
		return isDefender(npc, player) ? dialogue[0] : dialogue[1];
	}
	
	/**
	 * Same rule as aCis Npc.getPledgeCastleState == 2: during a siege the owner and registered defenders, otherwise the owner clan.
	 * @param npc the teleporter
	 * @param player the talker
	 * @return whether the talker may use the teleporter
	 */
	private static boolean isDefender(Npc npc, Player player)
	{
		final Castle castle = npc.getCastle();
		final Clan clan = player.getClan();
		if ((castle == null) || (clan == null))
		{
			return false;
		}
		
		if (castle.getOwnerId() == clan.getId())
		{
			return true;
		}
		
		final Siege siege = castle.getSiege();
		return (siege != null) && siege.isInProgress() && siege.checkIsDefender(clan);
	}
	
	public static void main(String[] args)
	{
		new CastleDefendTeleporter();
	}
}
