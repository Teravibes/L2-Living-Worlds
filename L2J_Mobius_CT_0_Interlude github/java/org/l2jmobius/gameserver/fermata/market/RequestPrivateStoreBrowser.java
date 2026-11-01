package org.l2jmobius.gameserver.fermata.market;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0011}: one private-store browser search or revalidation. A read: it never clears spawn protection, interrupts an action, changes a target or reaches a purchase, sale or crafting method. Every gate is enforced here, whatever the
 * client's window believes: capability, configuration, pacing and scope.
 */
public class RequestPrivateStoreBrowser extends ClientPacket
{
	private MarketWire.Request _request;
	
	@Override
	protected void readImpl()
	{
		try
		{
			_request = MarketWire.decode(readBytes(remaining()));
		}
		catch (IllegalArgumentException e)
		{
			getClient().closeNow();
		}
	}
	
	@Override
	protected void runImpl()
	{
		final MarketWire.Request request = _request;
		final GameClient client = getClient();
		final Player player = getPlayer();
		// Without the negotiated capability the client could not read the answer; stay silent.
		if ((request == null) || (player == null) || !FermataProtocol.supports(client, FermataProtocol.PRIVATE_STORE_BROWSER))
		{
			return;
		}
		
		final long now = System.nanoTime();
		final int scope = scope(player);
		if (request.op() == MarketWire.OP_SEARCH)
		{
			player.sendPacket(PrivateStoreBrowserReply.page(request.requestId(), request.kind(), Math.max(scope, MarketTowns.NONE), search(client, request.query(), scope, now)));
		}
		else
		{
			player.sendPacket(PrivateStoreBrowserReply.quote(request.requestId(), request.kind(), revalidate(client, request.quote(), scope, now)));
		}
	}
	
	/**
	 * @return the town a current-town server restricts this player to, {@link MarketTowns#NONE} on a server-wide server, or -1 when a current-town server cannot place the player in a town. The request never chooses it.
	 */
	private static int scope(Player player)
	{
		if (!PrivateStoreMarket.currentTownOnly())
		{
			return MarketTowns.NONE;
		}
		
		if (player.inObserverMode() || player.isTeleporting())
		{
			return -1;
		}
		
		final int town = MarketTowns.at(player.getX(), player.getY());
		return town == MarketTowns.NONE ? -1 : town;
	}
	
	private static MarketPage search(GameClient client, MarketQuery query, int scope, long now)
	{
		if (!PrivateStoreMarket.enabled())
		{
			return MarketPage.refusal(MarketPage.DISABLED);
		}
		
		if (!client.getFermataPacing().marketSearches().allow(now))
		{
			return MarketPage.refusal(MarketPage.THROTTLED);
		}
		
		if (query == null)
		{
			return MarketPage.refusal(MarketPage.FAILED);
		}
		
		if (scope < 0)
		{
			return MarketPage.refusal(MarketPage.RESTRICTED_LOCATION);
		}
		
		if (!PrivateStoreMarket.admit(now))
		{
			return MarketPage.refusal(MarketPage.THROTTLED);
		}
		
		return PrivateStoreMarket.query(query, scope);
	}
	
	private static MarketQuote revalidate(GameClient client, MarketQuote.Request request, int scope, long now)
	{
		if (!PrivateStoreMarket.enabled())
		{
			return MarketQuote.refusal(MarketQuote.DISABLED);
		}
		
		if (!client.getFermataPacing().marketRevalidations().allow(now))
		{
			return MarketQuote.refusal(MarketQuote.THROTTLED);
		}
		
		if (request == null)
		{
			return MarketQuote.refusal(MarketQuote.FAILED);
		}
		
		if (scope < 0)
		{
			return MarketQuote.refusal(MarketQuote.RESTRICTED_LOCATION);
		}
		
		return PrivateStoreMarket.revalidate(request, scope);
	}
}
