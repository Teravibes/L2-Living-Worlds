package org.l2jmobius.gameserver.fermata.companion.wire;

import java.util.function.Supplier;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.fermata.companion.CompanionLog;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionApi;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionViews;

/**
 * The protocol layer's {@link CompanionApi.Output}: encodes each view once with {@link CompanionWire} and sends it to the player's own session. A player whose session did
 * not negotiate the capability receives nothing.
 */
public final class CompanionOutput implements CompanionApi.Output
{
	private static final CompanionLog LOGGER = new CompanionLog(CompanionOutput.class.getName());
	
	public static void register()
	{
		CompanionApi.registerOutput(new CompanionOutput());
	}
	
	@Override
	public boolean supports(Player player)
	{
		return FermataProtocol.supports(player, FermataProtocol.COMPANIONS);
	}
	
	@Override
	public void roster(Player player, long opId, CompanionViews.Roster roster)
	{
		send(player, "roster", () -> CompanionWire.roster(opId, roster));
	}
	
	@Override
	public void inspect(Player player, CompanionViews.Inspect inspect)
	{
		send(player, "inspect", () -> CompanionWire.inspect(0, inspect));
	}
	
	@Override
	public void result(Player player, CompanionViews.Result result)
	{
		send(player, "result", () -> CompanionWire.result(result));
	}
	
	@Override
	public void abilities(Player player, CompanionViews.Abilities abilities)
	{
		send(player, "abilities", () -> CompanionWire.abilities(0, abilities));
	}
	
	private void send(Player player, String kind, Supplier<byte[]> body)
	{
		if (!supports(player))
		{
			return;
		}
		
		final byte[] bytes;
		try
		{
			bytes = body.get();
		}
		catch (IllegalArgumentException e)
		{
			// A view outside the contract is a server defect: never put it on the wire.
			LOGGER.warn("Refused an invalid companion {} for {}: {}", kind, player.getName(), e.getMessage());
			return;
		}
		
		player.sendPacket(new FermataCompanionReply(bytes));
	}
}
