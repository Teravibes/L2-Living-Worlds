package org.l2jmobius.gameserver.fermata.market;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.IntFunction;

/**
 * The browsable index of open player shops.<br>
 * Shop code never updates the index itself. A lifecycle edge only calls {@link #markDirty}, a single concurrent-set insert that is safe under any lock. The next query re-reads each dirty seller's current shop through the {@link Source} and replaces that
 * seller's rows. Because the index always stores what the shop publishes now, never a queued event, a late update cannot resurrect a closed shop or overwrite a newer publication, and an idle index does no work.<br>
 * A search is one pass over its candidates that keeps only the page being asked for; it never sorts or retains the whole result. Lock order: the drain mutex, then (inside the source only) one seller's own shop lock, then the index write lock. A source
 * capture runs with no index lock held; a search holds only the read lock and never calls the source.
 */
public final class PrivateStoreIndex
{
	/**
	 * Reads one seller's eligible open shop, or null when the seller has none.
	 */
	public interface Source
	{
		MarketStore capture(int sellerId);
	}
	
	/** Hard capacity. Beyond it the index reports NOT_READY instead of hiding shops. */
	public static final int MAX_STORES = 32768;
	/** Searches running at once across the whole server; further ones are answered THROTTLED. */
	public static final int MAX_CONCURRENT_QUERIES = 4;
	
	/** The values a row is ordered by; an anchor carries the same values without a live row. */
	private abstract static class Rank
	{
		abstract boolean bundle();
		
		abstract String seller();
		
		abstract int town();
		
		abstract String name();
		
		abstract long count();
		
		abstract int enchant();
		
		abstract int success();
		
		/** Unit price, service fee, or a bundle's total. */
		abstract long price();
		
		abstract int sellerId();
		
		abstract int key();
		
		final long identity()
		{
			return mix(mix(sellerId()) ^ (((long) key() << 16) | enchant()));
		}
	}
	
	private static final class Entry
	{
		final MarketStore _store;
		final int _revision;
		final Hit[] _hits;
		/** Positions in the shelf's dense lists; written only under the index write lock. */
		int _slot;
		int _townSlot;
		
		Entry(MarketStore store, int revision)
		{
			_store = store;
			_revision = revision;
			if (store.packaged())
			{
				_hits = new Hit[]
				{
					new Hit(this, null)
				};
			}
			else
			{
				_hits = new Hit[store.offers().size()];
				for (int i = 0; i < _hits.length; i++)
				{
					_hits[i] = new Hit(this, store.offers().get(i));
				}
			}
		}
	}
	
	/** One result candidate: an ordinary offer, or (null offer) the shop's whole bundle. */
	private static final class Hit extends Rank
	{
		final Entry _entry;
		final MarketOffer _offer;
		
		Hit(Entry entry, MarketOffer offer)
		{
			_entry = entry;
			_offer = offer;
		}
		
		@Override
		boolean bundle()
		{
			return _offer == null;
		}
		
		@Override
		String seller()
		{
			return _entry._store.sellerKey();
		}
		
		@Override
		int town()
		{
			return _entry._store.town();
		}
		
		@Override
		String name()
		{
			return _offer == null ? "" : _offer.item().key();
		}
		
		@Override
		long count()
		{
			return _offer == null ? 1 : _offer.count();
		}
		
		@Override
		int enchant()
		{
			return _offer == null ? 0 : _offer.enchant();
		}
		
		@Override
		int success()
		{
			return _offer == null ? 0 : _offer.successRate();
		}
		
		@Override
		long price()
		{
			return _offer == null ? _entry._store.bundleTotal() : _offer.price();
		}
		
		@Override
		int sellerId()
		{
			return _entry._store.sellerId();
		}
		
		@Override
		int key()
		{
			return _offer == null ? MarketQuote.Request.BUNDLE : _offer.key();
		}
		
		MarketPage.Row row()
		{
			return new MarketPage.Row(_entry._store, _entry._revision, _offer);
		}
	}
	
	private static final class Edge extends Rank
	{
		final MarketQuery.Anchor _anchor;
		final String _name;
		
		Edge(MarketQuery.Anchor anchor, String name)
		{
			_anchor = anchor;
			_name = name;
		}
		
		@Override
		boolean bundle()
		{
			return _anchor.bundle();
		}
		
		@Override
		String seller()
		{
			return _anchor.sellerKey();
		}
		
		@Override
		int town()
		{
			return _anchor.town();
		}
		
		@Override
		String name()
		{
			return _name;
		}
		
		@Override
		long count()
		{
			return _anchor.count();
		}
		
		@Override
		int enchant()
		{
			return _anchor.enchant();
		}
		
		@Override
		int success()
		{
			return _anchor.successRate();
		}
		
		@Override
		long price()
		{
			return _anchor.price();
		}
		
		@Override
		int sellerId()
		{
			return _anchor.sellerId();
		}
		
		@Override
		int key()
		{
			return _anchor.key();
		}
	}
	
	/** Keeps the one page a search asks for while every matching row passes through once. */
	private static final class Selection
	{
		final int _sort;
		final int _direction;
		final boolean _craft;
		final boolean _backward;
		final Edge _edge;
		final PriorityQueue<Hit> _page;
		int _total;
		int _farCount;
		long _farHash;
		
		Selection(MarketQuery query, Edge edge)
		{
			_sort = query.sort();
			_direction = query.descending() ? -1 : 1;
			_craft = query.kind() == MarketKind.CRAFT;
			_edge = edge;
			_backward = (edge != null) && edge._anchor.backward();
			// Forward keeps the lowest rows after the anchor, so the worst kept row is on top; backward keeps the highest rows before it.
			_page = new PriorityQueue<>(MarketQuery.PAGE + 1, _backward ? this::order : (a, b) -> order(b, a));
		}
		
		int order(Rank a, Rank b)
		{
			return compare(a, b, _sort, _craft, _direction);
		}
		
		void offer(Hit hit)
		{
			_total++;
			if (_edge != null)
			{
				final int side = order(hit, _edge);
				if (_backward ? side >= 0 : side > 0)
				{
					if (_backward)
					{
						return;
					}
				}
				else
				{
					_farCount++;
					_farHash += hit.identity();
					if (!_backward)
					{
						return;
					}
				}
			}
			
			_page.add(hit);
			if (_page.size() > MarketQuery.PAGE)
			{
				_page.poll();
			}
		}
		
		MarketPage page()
		{
			if (_total == 0)
			{
				return MarketPage.refusal(MarketPage.EMPTY);
			}
			
			final Hit[] kept = _page.toArray(new Hit[0]);
			Arrays.sort(kept, this::order);
			long hash = 0;
			final List<MarketPage.Row> rows = new ArrayList<>(kept.length);
			for (Hit hit : kept)
			{
				hash += hit.identity();
				rows.add(hit.row());
			}
			
			final boolean changed = (_edge != null) && ((_farCount != _edge._anchor.seenCount()) || (_farHash != _edge._anchor.seenHash()));
			// Backward: the far side is everything before the anchor, which includes this page.
			final int offset = _backward ? _farCount - kept.length : _farCount;
			final long before = _backward ? _farHash - hash : _farHash;
			return new MarketPage(MarketPage.READY, _total, offset, before, before + hash, changed, rows);
		}
	}
	
	private static final class Bucket
	{
		final MarketItemInfo _info;
		final ArrayList<Hit> _hits = new ArrayList<>();
		
		Bucket(MarketItemInfo info)
		{
			_info = info;
		}
	}
	
	private static final class Shelf
	{
		final HashMap<Integer, Bucket> _byItem = new HashMap<>();
		final HashMap<Integer, ArrayList<Hit>> _byRecipe = new HashMap<>();
		// Dense lists, so the broadest searches walk memory in order instead of chasing hash nodes.
		final HashMap<Integer, ArrayList<Entry>> _byTown = new HashMap<>();
		final ArrayList<Entry> _stores = new ArrayList<>();
	}
	
	private final IntFunction<MarketItemInfo> _catalogue;
	private final Set<Integer> _dirty = ConcurrentHashMap.newKeySet();
	private final ReentrantLock _drain = new ReentrantLock();
	private final ReentrantReadWriteLock _lock = new ReentrantReadWriteLock();
	private final Semaphore _gate = new Semaphore(MAX_CONCURRENT_QUERIES);
	private final HashMap<Integer, Entry> _bySeller = new HashMap<>();
	private final Shelf[] _shelves =
	{
		new Shelf(),
		new Shelf(),
		new Shelf()
	};
	/** Sellers whose open shop could not be indexed. While any remain, the index is incomplete. */
	private final HashSet<Integer> _refused = new HashSet<>();
	private int _revision;
	
	/**
	 * @param catalogue resolves an anchor's item id to the same name the indexed rows are ordered by
	 */
	public PrivateStoreIndex(IntFunction<MarketItemInfo> catalogue)
	{
		_catalogue = catalogue;
	}
	
	/**
	 * Records that a seller's shop may have changed. Safe to call under any lock.
	 * @param sellerId the seller's object id
	 */
	public void markDirty(int sellerId)
	{
		_dirty.add(sellerId);
	}
	
	/** Re-reads every dirty seller and replaces its rows. Never call while holding a shop lock. */
	private void drain(Source source)
	{
		if (_dirty.isEmpty())
		{
			return;
		}
		
		_drain.lock();
		try
		{
			final List<Integer> ids = new ArrayList<>();
			for (Iterator<Integer> it = _dirty.iterator(); it.hasNext();)
			{
				ids.add(it.next());
				it.remove();
			}
			
			final List<MarketStore> stores = new ArrayList<>(ids.size());
			final List<Integer> failed = new ArrayList<>();
			for (Integer id : ids)
			{
				MarketStore store = null;
				try
				{
					store = source.capture(id);
					if ((store != null) && (store.sellerId() != id))
					{
						throw new IllegalArgumentException("Capture names another seller");
					}
				}
				catch (RuntimeException e)
				{
					store = null;
					failed.add(id);
				}
				
				stores.add(store);
			}
			
			_lock.writeLock().lock();
			try
			{
				for (int i = 0; i < ids.size(); i++)
				{
					apply(ids.get(i), stores.get(i));
				}
				
				_refused.addAll(failed);
				// A refused seller is retried by the next drain, which follows the next query.
				_dirty.addAll(_refused);
			}
			finally
			{
				_lock.writeLock().unlock();
			}
		}
		finally
		{
			_drain.unlock();
		}
	}
	
	private void apply(int sellerId, MarketStore store)
	{
		final Entry old = _bySeller.get(sellerId);
		if ((old != null) && (store != null) && old._store.equals(store))
		{
			return;
		}
		
		if (old != null)
		{
			remove(old);
		}
		
		_refused.remove(sellerId);
		if (store == null)
		{
			return;
		}
		
		if (_bySeller.size() >= MAX_STORES)
		{
			_refused.add(sellerId);
			return;
		}
		
		if (++_revision == 0)
		{
			_revision = 1;
		}
		
		insert(new Entry(store, _revision));
	}
	
	private void insert(Entry entry)
	{
		final MarketStore store = entry._store;
		final Shelf shelf = _shelves[store.kind().ordinal()];
		_bySeller.put(store.sellerId(), entry);
		entry._slot = shelf._stores.size();
		shelf._stores.add(entry);
		final ArrayList<Entry> town = shelf._byTown.computeIfAbsent(store.town(), _ -> new ArrayList<>());
		entry._townSlot = town.size();
		town.add(entry);
		for (Hit hit : entry._hits)
		{
			for (MarketOffer offer : hit._offer == null ? store.offers() : List.of(hit._offer))
			{
				add(shelf._byItem.computeIfAbsent(offer.item().itemId(), _ -> new Bucket(offer.item()))._hits, hit);
				if (offer.isCraft())
				{
					add(shelf._byItem.computeIfAbsent(offer.scroll().itemId(), _ -> new Bucket(offer.scroll()))._hits, hit);
					add(shelf._byRecipe.computeIfAbsent(offer.key(), _ -> new ArrayList<>()), hit);
				}
			}
		}
	}
	
	private void remove(Entry entry)
	{
		final MarketStore store = entry._store;
		final Shelf shelf = _shelves[store.kind().ordinal()];
		_bySeller.remove(store.sellerId());
		final Entry last = shelf._stores.remove(shelf._stores.size() - 1);
		if (last != entry)
		{
			shelf._stores.set(entry._slot, last);
			last._slot = entry._slot;
		}
		
		final ArrayList<Entry> town = shelf._byTown.get(store.town());
		final Entry lastInTown = town.remove(town.size() - 1);
		if (lastInTown != entry)
		{
			town.set(entry._townSlot, lastInTown);
			lastInTown._townSlot = entry._townSlot;
		}
		
		if (town.isEmpty())
		{
			shelf._byTown.remove(store.town());
		}
		
		for (Hit hit : entry._hits)
		{
			for (MarketOffer offer : hit._offer == null ? store.offers() : List.of(hit._offer))
			{
				drop(shelf._byItem, offer.item().itemId(), hit);
				if (offer.isCraft())
				{
					drop(shelf._byItem, offer.scroll().itemId(), hit);
					final ArrayList<Hit> recipe = shelf._byRecipe.get(offer.key());
					if ((recipe != null) && take(recipe, hit) && recipe.isEmpty())
					{
						shelf._byRecipe.remove(offer.key());
					}
				}
			}
		}
	}
	
	private static void drop(HashMap<Integer, Bucket> buckets, int itemId, Hit hit)
	{
		final Bucket bucket = buckets.get(itemId);
		if ((bucket != null) && take(bucket._hits, hit) && bucket._hits.isEmpty())
		{
			buckets.remove(itemId);
		}
	}
	
	/** A bundle lists one item in several rows; it still enters that item's list once. */
	private static void add(ArrayList<Hit> hits, Hit hit)
	{
		if (hits.isEmpty() || (hits.get(hits.size() - 1) != hit))
		{
			hits.add(hit);
		}
	}
	
	/** Dense lists make every search a linear walk; removal pays one scan of one item's list. */
	private static boolean take(ArrayList<Hit> hits, Hit hit)
	{
		final int at = hits.lastIndexOf(hit);
		if (at < 0)
		{
			return false;
		}
		
		final Hit last = hits.remove(hits.size() - 1);
		if (last != hit)
		{
			hits.set(at, last);
		}
		
		return true;
	}
	
	/**
	 * Answers one page.
	 * @param query the search
	 * @param scopeTown {@link MarketTowns#NONE} for a server-wide search or the querying character's own town for a current-town search; it overrides the query's town
	 * @param source reads a dirty seller's shop
	 * @return the page or a refusal
	 */
	public MarketPage query(MarketQuery query, int scopeTown, Source source)
	{
		Edge edge = null;
		if (query.anchor() != null)
		{
			final MarketQuery.Anchor anchor = query.anchor();
			final MarketItemInfo info = anchor.bundle() ? null : _catalogue.apply(anchor.itemId());
			if (!anchor.bundle() && (info == null))
			{
				return MarketPage.refusal(MarketPage.FAILED);
			}
			
			edge = new Edge(anchor, info == null ? "" : info.key());
		}
		
		if (!_gate.tryAcquire())
		{
			return MarketPage.refusal(MarketPage.THROTTLED);
		}
		
		try
		{
			drain(source);
			final int town = scopeTown != MarketTowns.NONE ? scopeTown : query.town();
			final Selection selection = new Selection(query, edge);
			_lock.readLock().lock();
			try
			{
				if (!_refused.isEmpty())
				{
					return MarketPage.refusal(MarketPage.NOT_READY);
				}
				
				collect(_shelves[query.kind().ordinal()], query, town, selection);
			}
			finally
			{
				_lock.readLock().unlock();
			}
			
			return selection.page();
		}
		finally
		{
			_gate.release();
		}
	}
	
	private static void collect(Shelf shelf, MarketQuery query, int town, Selection out)
	{
		switch (query.match())
		{
			case MarketQuery.ITEM:
			{
				final Bucket bucket = shelf._byItem.get(query.matchId());
				if (bucket != null)
				{
					accept(bucket._hits, query, town, out, null);
				}
				
				break;
			}
			case MarketQuery.RECIPE:
			{
				final ArrayList<Hit> recipe = shelf._byRecipe.get(query.matchId());
				if (recipe != null)
				{
					accept(recipe, query, town, out, null);
				}
				
				break;
			}
			case MarketQuery.NAME:
			{
				// A bundle or a recipe sits in several buckets; report it once.
				final HashSet<Hit> seen = new HashSet<>();
				for (Bucket bucket : shelf._byItem.values())
				{
					if (bucket._info.key().contains(query.text()))
					{
						accept(bucket._hits, query, town, out, seen);
					}
				}
				
				break;
			}
			default:
			{
				final ArrayList<Entry> stores = (town != MarketTowns.NONE) && (town != MarketTowns.OUTSIDE) ? shelf._byTown.get(town) : shelf._stores;
				for (int i = 0, size = stores == null ? 0 : stores.size(); i < size; i++)
				{
					for (Hit hit : stores.get(i)._hits)
					{
						if (accepts(hit, query, town, false))
						{
							out.offer(hit);
						}
					}
				}
				
				break;
			}
		}
	}
	
	/** Rows reached through an item or recipe list already satisfy the search's match. */
	private static void accept(ArrayList<Hit> hits, MarketQuery query, int town, Selection out, HashSet<Hit> seen)
	{
		for (int i = 0, size = hits.size(); i < size; i++)
		{
			final Hit hit = hits.get(i);
			if (accepts(hit, query, town, true) && ((seen == null) || ((hit._offer != null) && !hit._offer.isCraft()) || seen.add(hit)))
			{
				out.offer(hit);
			}
		}
	}
	
	private static boolean accepts(Hit hit, MarketQuery query, int town, boolean matched)
	{
		final MarketStore store = hit._entry._store;
		if (town == MarketTowns.OUTSIDE ? store.town() != MarketTowns.NONE : (town != MarketTowns.NONE) && (store.town() != town))
		{
			return false;
		}
		
		if (!query.seller().isEmpty() && !store.sellerKey().contains(query.seller()))
		{
			return false;
		}
		
		if (hit._offer != null)
		{
			return (matched || named(hit._offer, query)) && filtered(hit._offer, query) && (hit._offer.price() >= query.priceMin()) && (hit._offer.price() <= query.priceMax());
		}
		
		// A bundle is found through any one of its contents and priced as a whole.
		if ((store.bundleTotal() < query.priceMin()) || (store.bundleTotal() > query.priceMax()))
		{
			return false;
		}
		
		for (MarketOffer offer : store.offers())
		{
			if (named(offer, query) && filtered(offer, query))
			{
				return true;
			}
		}
		
		return false;
	}
	
	private static boolean named(MarketOffer offer, MarketQuery query)
	{
		final MarketItemInfo item = offer.item();
		switch (query.match())
		{
			case MarketQuery.ITEM:
			{
				return (item.itemId() == query.matchId()) || (offer.isCraft() && (offer.scroll().itemId() == query.matchId()));
			}
			case MarketQuery.RECIPE:
			{
				return offer.isCraft() && (offer.key() == query.matchId());
			}
			case MarketQuery.NAME:
			{
				return item.key().contains(query.text()) || (offer.isCraft() && offer.scroll().key().contains(query.text()));
			}
			default:
			{
				return true;
			}
		}
	}
	
	private static boolean filtered(MarketOffer offer, MarketQuery query)
	{
		final MarketItemInfo item = offer.item();
		return ((query.category() == 0) || (item.category() == query.category())) && ((query.grade() == 0) || (item.grade() == query.grade())) && (offer.enchant() >= query.enchantMin()) && (offer.enchant() <= query.enchantMax()) && (offer.isCraft() ? offer.successRate() >= query.minSuccess() : offer.count() >= query.minCount());
	}
	
	private static long mix(long input)
	{
		long value = (input ^ (input >>> 33)) * 0xFF51AFD7ED558CCDL;
		value = (value ^ (value >>> 33)) * 0xC4CEB9FE1A85EC53L;
		return value ^ (value >>> 33);
	}
	
	/**
	 * A total order: bundles after ordinary offers, then the requested column, then unit price, then the stable identity (seller, key, enchant). Only the requested column follows the direction, so equal rows keep one deterministic order in both directions.
	 */
	private static int compare(Rank a, Rank b, int sort, boolean craft, int direction)
	{
		final boolean bundle = a.bundle();
		if (bundle != b.bundle())
		{
			return bundle ? 1 : -1;
		}
		
		int c = 0;
		if (sort == MarketQuery.SORT_SELLER)
		{
			c = direction * a.seller().compareTo(b.seller());
		}
		else if (sort == MarketQuery.SORT_TOWN)
		{
			c = direction * Integer.compare(a.town(), b.town());
		}
		
		if ((c == 0) && !bundle)
		{
			switch (sort)
			{
				case MarketQuery.SORT_PRICE:
				{
					// Crafting fees only compare within one recipe, so recipes stay grouped by product.
					c = craft ? recipeOrder(a, b) : 0;
					break;
				}
				case MarketQuery.SORT_NAME:
				{
					c = direction * a.name().compareTo(b.name());
					break;
				}
				case MarketQuery.SORT_COUNT:
				{
					c = direction * Long.compare(a.count(), b.count());
					break;
				}
				case MarketQuery.SORT_ENCHANT:
				case MarketQuery.SORT_VARIANT:
				{
					c = direction * Integer.compare(a.enchant(), b.enchant());
					break;
				}
				case MarketQuery.SORT_SUCCESS:
				{
					c = direction * Integer.compare(a.success(), b.success());
					break;
				}
			}
		}
		
		if (c == 0)
		{
			c = (sort == MarketQuery.SORT_PRICE ? direction : 1) * Long.compare(a.price(), b.price());
		}
		
		if (c == 0)
		{
			c = Integer.compare(a.sellerId(), b.sellerId());
		}
		
		if (c == 0)
		{
			c = Integer.compare(a.key(), b.key());
		}
		
		return c != 0 ? c : Integer.compare(a.enchant(), b.enchant());
	}
	
	private static int recipeOrder(Rank a, Rank b)
	{
		final int c = a.name().compareTo(b.name());
		return c != 0 ? c : Integer.compare(a.key(), b.key());
	}
	
	/**
	 * Compares what the player was shown with what the shop publishes now. The seller is re-read first, so the answer never depends on a lifecycle edge having been reported.
	 * @param request what the player was shown
	 * @param scopeTown as in {@link #query}
	 * @param source reads a dirty seller's shop
	 * @return the current terms or why they are gone
	 */
	public MarketQuote revalidate(MarketQuote.Request request, int scopeTown, Source source)
	{
		markDirty(request.sellerId());
		drain(source);
		_lock.readLock().lock();
		try
		{
			final Entry entry = _bySeller.get(request.sellerId());
			if ((entry == null) || (entry._store.kind() != request.kind()) || ((scopeTown != MarketTowns.NONE) && (entry._store.town() != scopeTown)))
			{
				return MarketQuote.unavailable(MarketQuote.SHOP_CLOSED);
			}
			
			final MarketStore store = entry._store;
			if (request.key() == MarketQuote.Request.BUNDLE)
			{
				if (!store.packaged())
				{
					return MarketQuote.unavailable(MarketQuote.OFFER_GONE);
				}
				
				final boolean same = (entry._revision == request.revision()) && (store.bundleTotal() == request.price());
				return new MarketQuote(same ? MarketQuote.UNCHANGED : MarketQuote.CHANGED, MarketQuote.NONE, entry._hits[0].row());
			}
			
			if (store.packaged())
			{
				return MarketQuote.unavailable(MarketQuote.OFFER_GONE);
			}
			
			for (Hit hit : entry._hits)
			{
				if ((hit._offer.key() == request.key()) && (hit._offer.enchant() == request.enchant()))
				{
					final boolean same = (hit._offer.price() == request.price()) && (hit._offer.count() == request.count()) && (store.x() == request.x()) && (store.y() == request.y()) && (store.z() == request.z());
					return new MarketQuote(same ? MarketQuote.UNCHANGED : MarketQuote.CHANGED, MarketQuote.NONE, hit.row());
				}
			}
			
			return MarketQuote.unavailable(MarketQuote.OFFER_GONE);
		}
		finally
		{
			_lock.readLock().unlock();
		}
	}
}
