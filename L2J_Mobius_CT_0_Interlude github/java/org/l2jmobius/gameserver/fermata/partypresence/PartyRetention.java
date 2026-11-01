package org.l2jmobius.gameserver.fermata.partypresence;

import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.fermata.FermataConfig;

/**
 * Process-local ownership of dormant parties. Never stores a player or a connection. Index operations never take a party monitor, so callers may hold their own.
 */
public final class PartyRetention
{
	private static final ConcurrentHashMap<Integer, Party> PARTIES = new ConcurrentHashMap<>();
	
	private PartyRetention()
	{
	}
	
	public static boolean reserve(int id, Party party)
	{
		return PARTIES.putIfAbsent(id, party) == null;
	}
	
	public static void release(int id, Party party)
	{
		PARTIES.remove(id, party);
	}
	
	public static Party find(int id)
	{
		return PARTIES.get(id);
	}
	
	/**
	 * Called from EnterWorld: a reserved character rejoins its party.
	 * @param player the entering player
	 * @return {@code true} if the player rejoined a party
	 */
	public static boolean restore(Player player)
	{
		if (!FermataConfig.KEEP_OFFLINE_PARTY_MEMBERS)
		{
			return false;
		}
		
		final Party party = PARTIES.get(player.getObjectId());
		return (party != null) && party.restoreMember(player);
	}
	
	/**
	 * Releases a character that was deleted, immediately or by setting its delete time.
	 * @param id the character object id
	 */
	public static void deleted(int id)
	{
		final Party party = PARTIES.get(id);
		if (party != null)
		{
			party.removeRetainedMember(id);
		}
	}
	
	/**
	 * The connection is gone. Ordinary world cleanup still runs unchanged afterwards.
	 * @param player the player, or {@code null}
	 */
	public static void disconnected(Player player)
	{
		if ((player != null) && (player.getParty() != null))
		{
			player.getParty().memberDisconnected(player);
		}
	}
	
	public static PartyRoster.Identity identity(Player player)
	{
		return new PartyRoster.Identity(player.getObjectId(), player.getName(), player.getPlayerClass().getId(), player.getLevel(), player.getRace().ordinal());
	}
}
