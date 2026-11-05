package org.l2jmobius.gameserver.fermata.partyping;

import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Stateless relay. A ping is checked once against the sender's party, budget and view, then sent to each capable party member near the point. There is no result packet, no echo to the sender, no stored ping and no timer: a refused ping is simply not relayed.
 */
public final class PartyPingService
{
	private PartyPingService()
	{
	}
	
	public static boolean capable(Player player)
	{
		final GameClient client = player.getClient();
		return FermataConfig.ENABLE_PARTY_PINGS && (client != null) && (client.getPlayer() == player) && (client.getConnectionState() == ConnectionState.IN_GAME) && client.hasFermataCapability(FermataProtocol.PARTY_PING);
	}
	
	public static void request(GameClient client, PartyPingWire.Request request)
	{
		final Player sender = client.getPlayer();
		if ((sender == null) || (sender.getClient() != client) || !capable(sender))
		{
			return;
		}
		
		// Solo pings are local presentation only; a party is required before spending budget.
		final Party party = sender.getParty();
		if ((party == null) || !client.partyPingView().allow(System.nanoTime()))
		{
			return;
		}
		
		if (sender.inObserverMode() || sender.isTeleporting())
		{
			return;
		}
		
		final int x;
		final int y;
		final int z;
		if (request.targetId() != 0)
		{
			final WorldObject target = pinned(sender, request.targetId());
			if (target == null)
			{
				return;
			}
			
			x = target.getX();
			y = target.getY();
			z = target.getZ();
		}
		else
		{
			if (sender.isInBoat())
			{
				return;
			}
			
			x = request.x();
			y = request.y();
			z = request.z();
		}
		
		if (!withinRange(sender, x, y, z, FermataConfig.PARTY_PING_MAX_RANGE))
		{
			return;
		}
		
		// Never Party.broadcastPacket: every recipient is rechecked for capability and distance.
		final FermataPartyPing ping = new FermataPartyPing(PartyPingWire.notice(sender.getObjectId(), request.kind(), request.targetId(), x, y, z));
		for (Player member : party.getMembers())
		{
			if ((member != sender) && capable(member) && withinRange(member, x, y, z, FermataConfig.PARTY_PING_RELAY_RANGE))
			{
				member.sendPacket(ping);
			}
		}
	}
	
	/**
	 * The sender itself, or a visible creature in the sender's view, which keeps hidden GMs out.
	 */
	private static WorldObject pinned(Player sender, int targetId)
	{
		if (targetId == sender.getObjectId())
		{
			return sender;
		}
		
		final WorldObject target = World.getInstance().findObject(targetId);
		if ((target == null) || !target.isCreature() || !target.isSpawned() || !target.isVisibleFor(sender) || !sender.isInSurroundingRegion(target))
		{
			return null;
		}
		
		return target;
	}
	
	/**
	 * Checks each axis before squaring, so arbitrary signed wire values cannot overflow.
	 */
	private static boolean withinRange(Player player, int x, int y, int z, int range)
	{
		final long dx = (long) x - player.getX();
		final long dy = (long) y - player.getY();
		final long dz = (long) z - player.getZ();
		if ((Math.abs(dx) > range) || (Math.abs(dy) > range) || (Math.abs(dz) > range))
		{
			return false;
		}
		
		return ((dx * dx) + (dy * dy) + (dz * dz)) <= ((long) range * range);
	}
}
