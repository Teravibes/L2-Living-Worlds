package org.l2jmobius.gameserver.fermata.market;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0018}: one private-store browser page or revalidation answer for the one connection that asked. It holds only immutable values captured by the index.
 */
public class PrivateStoreBrowserReply extends FermataServerPacket
{
	/** Mobius amounts are {@code int}, so this is what a recipient can transact. */
	private static final long ECONOMY_LIMIT = Integer.MAX_VALUE;
	
	private final int _requestId;
	private final MarketKind _kind;
	private final int _scopeTown;
	private final MarketPage _page;
	private final MarketQuote _quote;
	
	private PrivateStoreBrowserReply(int requestId, MarketKind kind, int scopeTown, MarketPage page, MarketQuote quote)
	{
		super(0x0018);
		_requestId = requestId;
		_kind = kind;
		_scopeTown = scopeTown;
		_page = page;
		_quote = quote;
	}
	
	public static PrivateStoreBrowserReply page(int requestId, MarketKind kind, int scopeTown, MarketPage page)
	{
		return new PrivateStoreBrowserReply(requestId, kind, scopeTown, page, null);
	}
	
	public static PrivateStoreBrowserReply quote(int requestId, MarketKind kind, MarketQuote quote)
	{
		return new PrivateStoreBrowserReply(requestId, kind, 0, null, quote);
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		if (_page != null)
		{
			MarketWire.writePage(buffer, _requestId, _kind, _scopeTown, _page, ECONOMY_LIMIT);
		}
		else
		{
			MarketWire.writeQuote(buffer, _requestId, _kind, _quote, ECONOMY_LIMIT);
		}
	}
}
