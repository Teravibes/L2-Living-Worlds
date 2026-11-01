package org.l2jmobius.gameserver.fermata.coordination;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.Party;

/**
 * One party's or one solo player's coordination state. The scope itself is the monitor, independent of Mobius's party flow.
 */
public final class CoordinationScope
{
	final CoordinationState _state = new CoordinationState();
	final Party _party;
	final Player _solo;
	
	public CoordinationScope(Party party)
	{
		_party = party;
		_solo = null;
	}
	
	public CoordinationScope(Player solo)
	{
		_solo = solo;
		_party = null;
	}
	
	public CoordinationState state()
	{
		return _state;
	}
	
	int leaderId()
	{
		return _party == null ? _solo.getObjectId() : _party.getLeaderObjectId();
	}
	
	boolean owns(Player player)
	{
		return _party == null ? ((player == _solo) && (player.getParty() == null)) : ((player.getParty() == _party) && _party.containsPlayer(player));
	}
}
