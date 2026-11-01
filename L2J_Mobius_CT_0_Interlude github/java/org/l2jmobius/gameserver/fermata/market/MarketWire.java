package org.l2jmobius.gameserver.fermata.market;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.commons.network.WritableBuffer;

/**
 * Exact layouts of the private-store browser. Every amount is a 64-bit integer on every connection, even though Mobius amounts are {@code int}: the family has no 32-bit layout. A row beyond what the recipient can transact is still sent,
 * flagged, never dropped.
 */
public final class MarketWire
{
	public static final int OP_PAGE = 0;
	public static final int OP_QUOTE = 1;
	public static final int OP_SEARCH = 0;
	public static final int OP_REVALIDATE = 1;
	public static final int SEARCH_DESCENDING = 1;
	public static final int SEARCH_ANCHOR = 2;
	public static final int SEARCH_BACKWARD = 4;
	public static final int SEARCH_BUNDLE = 8;
	public static final int SCOPE_SERVER = 0;
	public static final int SCOPE_TOWN = 1;
	public static final int PAGE_EARLIER_CHANGED = 1;
	public static final int STORE_PACKAGED = 1;
	public static final int ROW_BUNDLE = 1;
	public static final int ROW_BEYOND_ECONOMY = 2;
	/** Payload bytes after the sub-opcode: an exact revalidation, and a search with maximum text and an anchor. */
	public static final int MIN_REQUEST = 48;
	public static final int MAX_REQUEST = 225;
	
	/**
	 * One decoded request. A request whose layout is sound but whose values do not form a valid search (a filter that does not apply to the kind, an amount beyond 63 bits) keeps its request id and kind and carries a null body; it is answered FAILED, never
	 * dropped.
	 */
	public record Request(int op, int requestId, MarketKind kind, MarketQuery query, MarketQuote.Request quote)
	{
	}
	
	/**
	 * The values of an anchor exactly as a client sends them.
	 */
	private record AnchorFields(String seller, int town, int itemId, long count, int enchant, int successRate, long price, int sellerId, int key, int seenCount, long seenHash)
	{
	}
	
	private MarketWire()
	{
	}
	
	/**
	 * Strict decoder for the payload after the {@code 0xFD} envelope and sub-opcode {@code 0x0011}.
	 * @param payload the complete payload
	 * @return the decoded request
	 * @throws IllegalArgumentException for what no client may send; the connection closes
	 */
	public static Request decode(byte[] payload)
	{
		final ByteBuffer b = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN);
		try
		{
			final int op = b.get() & 0xff;
			final int requestId = b.getInt();
			final int kind = b.get() & 0xff;
			final Request request;
			if (op == OP_SEARCH)
			{
				final int match = b.get() & 0xff;
				final int matchId = b.getInt();
				final String text = text(b, MarketQuery.MAX_TEXT);
				final int town = b.getShort() & 0xffff;
				final String seller = text(b, MarketStore.MAX_NAME);
				final int category = b.get() & 0xff;
				final int grade = b.get() & 0xff;
				final int enchantMin = b.getShort() & 0xffff;
				final int enchantMax = b.getShort() & 0xffff;
				final long priceMin = b.getLong();
				final long priceMax = b.getLong();
				final long minCount = b.getLong();
				final int minSuccess = b.get() & 0xff;
				final int sort = b.get() & 0xff;
				final int flags = b.get() & 0xff;
				AnchorFields anchor = null;
				if ((flags & SEARCH_ANCHOR) != 0)
				{
					final String anchorSeller = text(b, MarketStore.MAX_NAME);
					final int anchorTown = b.getShort() & 0xffff;
					final int anchorItem = b.getInt();
					final long anchorCount = b.getLong();
					final int anchorEnchant = b.getShort() & 0xffff;
					final int anchorSuccess = b.get() & 0xff;
					final long anchorPrice = b.getLong();
					final int anchorSellerId = b.getInt();
					final int anchorKey = b.getInt();
					final int seenCount = b.getInt();
					final long seenHash = b.getLong();
					anchor = new AnchorFields(anchorSeller, anchorTown, anchorItem, anchorCount, anchorEnchant, anchorSuccess, anchorPrice, anchorSellerId, anchorKey, seenCount, seenHash);
				}
				
				request = search(requestId, kind, match, matchId, text, town, seller, category, grade, enchantMin, enchantMax, priceMin, priceMax, minCount, minSuccess, sort, flags, anchor);
			}
			else if (op == OP_REVALIDATE)
			{
				final int sellerId = b.getInt();
				final int key = b.getInt();
				final int enchant = b.getShort() & 0xffff;
				final int revision = b.getInt();
				final long price = b.getLong();
				final long count = b.getLong();
				final int x = b.getInt();
				final int y = b.getInt();
				final int z = b.getInt();
				request = revalidate(requestId, kind, sellerId, key, enchant, revision, price, count, x, y, z);
			}
			else
			{
				throw new IllegalArgumentException("Invalid market operation");
			}
			
			if (b.hasRemaining())
			{
				throw new IllegalArgumentException("Trailing market request bytes");
			}
			
			return request;
		}
		catch (BufferUnderflowException e)
		{
			throw new IllegalArgumentException("Truncated market request");
		}
	}
	
	private static Request search(int requestId, int kind, int match, int matchId, String text, int town, String seller, int category, int grade, int enchantMin, int enchantMax, long priceMin, long priceMax, long minCount, int minSuccess, int sort, int flags, AnchorFields anchor)
	{
		if ((requestId == 0) || ((flags & ~(SEARCH_DESCENDING | SEARCH_ANCHOR | SEARCH_BACKWARD | SEARCH_BUNDLE)) != 0) || (((flags & SEARCH_ANCHOR) != 0) != (anchor != null)) || ((anchor == null) && ((flags & (SEARCH_BACKWARD | SEARCH_BUNDLE)) != 0)))
		{
			throw new IllegalArgumentException("Invalid market search");
		}
		
		final MarketKind of = MarketKind.of(kind);
		try
		{
			final MarketQuery.Anchor edge = anchor == null ? null : new MarketQuery.Anchor((flags & SEARCH_BACKWARD) != 0, (flags & SEARCH_BUNDLE) != 0, MarketItemInfo.normalize(anchor.seller()), anchor.town(), anchor.itemId(), anchor.count(), anchor.enchant(), anchor.successRate(), anchor.price(), anchor.sellerId(), anchor.key(), anchor.seenCount(), anchor.seenHash());
			return new Request(OP_SEARCH, requestId, of, new MarketQuery(of, match, matchId, MarketItemInfo.normalize(text), town, MarketItemInfo.normalize(seller), category, grade, enchantMin, enchantMax, priceMin, priceMax, minCount, minSuccess, sort, (flags & SEARCH_DESCENDING) != 0, edge), null);
		}
		catch (IllegalArgumentException e)
		{
			return new Request(OP_SEARCH, requestId, of, null, null);
		}
	}
	
	private static Request revalidate(int requestId, int kind, int sellerId, int key, int enchant, int revision, long price, long count, int x, int y, int z)
	{
		if (requestId == 0)
		{
			throw new IllegalArgumentException("Invalid market revalidation");
		}
		
		final MarketKind of = MarketKind.of(kind);
		try
		{
			return new Request(OP_REVALIDATE, requestId, of, null, new MarketQuote.Request(of, sellerId, key, enchant, revision, price, count, x, y, z));
		}
		catch (IllegalArgumentException e)
		{
			return new Request(OP_REVALIDATE, requestId, of, null, null);
		}
	}
	
	/** A bounded NUL-terminated UTF-16LE string; the bound is checked before anything is built. */
	private static String text(ByteBuffer source, int maximum)
	{
		final StringBuilder out = new StringBuilder();
		for (char c = source.getChar(); c != 0; c = source.getChar())
		{
			if (out.length() == maximum)
			{
				throw new IllegalArgumentException("Market text too long");
			}
			
			out.append(c);
		}
		
		return out.toString();
	}
	
	/**
	 * Writes a page body after the envelope and sub-opcode. A page never repeats a shop: every row names its shop by position in the table.
	 */
	public static void writePage(WritableBuffer out, int requestId, MarketKind kind, int scopeTown, MarketPage page, long economyLimit)
	{
		final List<MarketStore> stores = new ArrayList<>();
		final List<MarketPage.Row> rows = page.rows();
		final int[] refs = new int[rows.size()];
		for (int i = 0; i < refs.length; i++)
		{
			final MarketPage.Row row = rows.get(i);
			// One shop is one captured object, so identity finds it without comparing contents.
			int ref = stores.size() - 1;
			while ((ref >= 0) && (stores.get(ref) != row.store()))
			{
				ref--;
			}
			
			if (ref < 0)
			{
				ref = stores.size();
				stores.add(row.store());
			}
			
			refs[i] = ref;
		}
		
		out.writeByte(OP_PAGE);
		out.writeInt(requestId);
		out.writeByte(page.status());
		out.writeByte(kind.ordinal());
		out.writeByte(scopeTown == MarketTowns.NONE ? SCOPE_SERVER : SCOPE_TOWN);
		out.writeShort(scopeTown);
		out.writeInt(page.total());
		out.writeInt(page.offset());
		out.writeLong(page.before());
		out.writeLong(page.through());
		out.writeByte(page.changed() ? PAGE_EARLIER_CHANGED : 0);
		out.writeByte(stores.size());
		final int[] revisions = new int[stores.size()];
		for (int i = 0; i < refs.length; i++)
		{
			revisions[refs[i]] = rows.get(i).revision();
		}
		
		for (int i = 0; i < revisions.length; i++)
		{
			writeStore(out, stores.get(i), revisions[i]);
		}
		
		out.writeByte(refs.length);
		for (int i = 0; i < refs.length; i++)
		{
			writeRow(out, refs[i], rows.get(i), economyLimit);
		}
	}
	
	/**
	 * Writes a revalidation body after the envelope and sub-opcode.
	 */
	public static void writeQuote(WritableBuffer out, int requestId, MarketKind kind, MarketQuote quote, long economyLimit)
	{
		final MarketPage.Row row = quote.row();
		out.writeByte(OP_QUOTE);
		out.writeInt(requestId);
		out.writeByte(quote.outcome());
		out.writeByte(quote.reason());
		out.writeByte(kind.ordinal());
		out.writeByte(row == null ? 0 : 1);
		if (row != null)
		{
			writeStore(out, row.store(), row.revision());
			writeRow(out, 0, row, economyLimit);
		}
	}
	
	private static void writeStore(WritableBuffer out, MarketStore store, int revision)
	{
		out.writeInt(store.sellerId());
		out.writeInt(revision);
		out.writeString(store.sellerName());
		out.writeString(store.title());
		out.writeInt(store.x());
		out.writeInt(store.y());
		out.writeInt(store.z());
		out.writeShort(store.town());
		out.writeByte(store.packaged() ? STORE_PACKAGED : 0);
	}
	
	private static void writeRow(WritableBuffer out, int ref, MarketPage.Row row, long economyLimit)
	{
		final MarketStore store = row.store();
		if (!row.bundle())
		{
			final MarketOffer offer = row.offer();
			out.writeByte(ref);
			out.writeByte(beyond(offer, economyLimit) ? ROW_BEYOND_ECONOMY : 0);
			writeOffer(out, offer);
			return;
		}
		
		boolean beyond = store.bundleTotal() > economyLimit;
		for (MarketOffer offer : store.offers())
		{
			beyond |= beyond(offer, economyLimit);
		}
		
		out.writeByte(ref);
		out.writeByte(ROW_BUNDLE | (beyond ? ROW_BEYOND_ECONOMY : 0));
		out.writeLong(store.bundleTotal());
		out.writeByte(store.offers().size());
		for (MarketOffer offer : store.offers())
		{
			writeOffer(out, offer);
		}
	}
	
	private static boolean beyond(MarketOffer offer, long economyLimit)
	{
		return (offer.price() > economyLimit) || (offer.count() > economyLimit);
	}
	
	private static void writeOffer(WritableBuffer out, MarketOffer offer)
	{
		out.writeInt(offer.key());
		out.writeInt(offer.item().itemId());
		out.writeShort(offer.enchant());
		out.writeLong(offer.count());
		out.writeLong(offer.price());
		if (offer.isCraft())
		{
			out.writeInt(offer.scroll().itemId());
			out.writeByte(offer.successRate());
			out.writeShort(offer.mpCost());
			out.writeByte(offer.dwarven() ? 1 : 0);
		}
	}
}
