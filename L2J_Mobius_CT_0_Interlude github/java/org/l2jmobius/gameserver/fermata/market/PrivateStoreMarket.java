package org.l2jmobius.gameserver.fermata.market;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.enums.StatType;
import org.l2jmobius.gameserver.data.holders.RecipeStatHolder;
import org.l2jmobius.gameserver.data.xml.RecipeData;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.recipe.ManufactureItem;
import org.l2jmobius.gameserver.model.item.recipe.RecipeList;
import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.network.holders.TradeItem;
import org.l2jmobius.gameserver.network.holders.TradeList;

/**
 * The live side of the private-store browser: the configuration gate, the lifecycle hook, and the capture that reads what one seller's shop publishes now. While the feature is disabled no index exists and {@link #touch} is a configuration test. While it
 * is enabled a hook only marks the seller dirty; the next search re-reads that seller here.
 */
public final class PrivateStoreMarket
{
	private static final Logger LOGGER = Logger.getLogger(PrivateStoreMarket.class.getName());
	
	public static final String SERVER_WIDE = "server-wide";
	public static final String CURRENT_TOWN = "current-town";
	
	private static final MarketPacing SERVER = new MarketPacing(MarketPacing.SERVER_BURST, MarketPacing.SERVER_REFILL_NANOS);
	
	private static volatile PrivateStoreIndex _index;
	private static volatile String _refusal;
	
	private PrivateStoreMarket()
	{
	}
	
	/**
	 * @return {@code true} if this server offers the browser: the flag, a known scope and shop slots within the row bound
	 */
	public static boolean enabled()
	{
		if (!FermataConfig.ENABLE_PRIVATE_STORE_BROWSER)
		{
			return false;
		}
		
		final String refusal = refusal();
		if (refusal == null)
		{
			return true;
		}
		
		if (!refusal.equals(_refusal))
		{
			_refusal = refusal;
			LOGGER.warning("Private-store browser stays disabled: " + refusal);
		}
		
		return false;
	}
	
	/** Why an enabled flag is not honoured, or null when the configuration is usable. */
	private static String refusal()
	{
		final String scope = FermataConfig.PRIVATE_STORE_BROWSER_SCOPE;
		if (!SERVER_WIDE.equals(scope) && !CURRENT_TOWN.equals(scope))
		{
			return "PrivateStoreBrowserScope must be " + SERVER_WIDE + " or " + CURRENT_TOWN;
		}
		
		if (Math.max(Math.max(PlayerConfig.MAX_PVTSTORESELL_SLOTS_DWARF, PlayerConfig.MAX_PVTSTORESELL_SLOTS_OTHER), Math.max(PlayerConfig.MAX_PVTSTOREBUY_SLOTS_DWARF, PlayerConfig.MAX_PVTSTOREBUY_SLOTS_OTHER)) > MarketStore.MAX_OFFERS)
		{
			return "private store slots above " + MarketStore.MAX_OFFERS + " cannot be listed";
		}
		
		return null;
	}
	
	public static boolean currentTownOnly()
	{
		return CURRENT_TOWN.equals(FermataConfig.PRIVATE_STORE_BROWSER_SCOPE);
	}
	
	/**
	 * Lifecycle hook: this seller's shop may have changed. Safe under any lock; it reads no inventory and takes no lock of its own.
	 * @param player the seller
	 */
	public static void touch(Player player)
	{
		if (!enabled())
		{
			_index = null;
			return;
		}
		
		index().markDirty(player.getObjectId());
	}
	
	/**
	 * Lifecycle hook for events that only matter to an open shop: death, revival, teleports and leaving the world.
	 * @param player the player
	 */
	public static void touchIfOpen(Player player)
	{
		if (player.isInStoreMode())
		{
			touch(player);
		}
	}
	
	/**
	 * @param now {@link System#nanoTime()}
	 * @return {@code true} if one search may run now, within the whole server's rate
	 */
	public static boolean admit(long now)
	{
		return SERVER.allow(now);
	}
	
	public static MarketPage query(MarketQuery query, int scopeTown)
	{
		return index().query(query, scopeTown, PrivateStoreMarket::capture);
	}
	
	public static MarketQuote revalidate(MarketQuote.Request request, int scopeTown)
	{
		return index().revalidate(request, scopeTown, PrivateStoreMarket::capture);
	}
	
	private static PrivateStoreIndex index()
	{
		PrivateStoreIndex index = _index;
		if (index != null)
		{
			return index;
		}
		
		synchronized (PrivateStoreMarket.class)
		{
			index = _index;
			if (index == null)
			{
				index = new PrivateStoreIndex(MarketCatalogue::info);
				// Enabled while shops are already open (a configuration reload): read every online player once. At boot nobody is online and this is empty.
				for (Player player : World.getInstance().getPlayers())
				{
					index.markDirty(player.getObjectId());
				}
				
				_index = index;
			}
			
			return index;
		}
	}
	
	private static MarketStore capture(int sellerId)
	{
		final Player player = World.getInstance().getPlayer(sellerId);
		return player == null ? null : capture(player);
	}
	
	/**
	 * The shop this player has open for customers right now, or null. Eligibility is decided here and nowhere else: in the world and online, in a store mode, not dead, not in mid-teleport, and at least one row a customer could act on. Buff sellers publish
	 * buffs, not items, and are not listed.
	 */
	private static MarketStore capture(Player player)
	{
		if (!player.isOnline() || player.isTeleporting() || player.isDead() || player.isSellingBuffs())
		{
			return null;
		}
		
		final PrivateStoreType type = player.getPrivateStoreType();
		if (type == PrivateStoreType.MANUFACTURE)
		{
			return store(player, MarketKind.CRAFT, false, player.getStoreName(), manufacture(player));
		}
		
		if (type == PrivateStoreType.BUY)
		{
			final TradeList list = player.getBuyList();
			// TradeList's settlement methods hold this monitor while they change the rows.
			synchronized (list)
			{
				return store(player, MarketKind.BUY, false, list.getTitle(), wanted(list));
			}
		}
		
		if ((type != PrivateStoreType.SELL) && (type != PrivateStoreType.PACKAGE_SELL))
		{
			return null;
		}
		
		final TradeList list = player.getSellList();
		synchronized (list)
		{
			final List<MarketOffer> offers = selling(player, list);
			final boolean packaged = type == PrivateStoreType.PACKAGE_SELL;
			// A package sells every row at its full count or not at all.
			if (packaged && (offers.size() != list.getItemCount()))
			{
				return null;
			}
			
			return store(player, MarketKind.SELL, packaged, list.getTitle(), offers);
		}
	}
	
	private static MarketStore store(Player player, MarketKind kind, boolean packaged, String title, List<MarketOffer> offers)
	{
		if (offers.isEmpty())
		{
			return null;
		}
		
		return MarketStore.of(player.getObjectId(), player.getName(), title, kind, packaged, player.getX(), player.getY(), player.getZ(), offers);
	}
	
	/** A sell row counts only while its item is still in the bag exactly as listed. */
	private static List<MarketOffer> selling(Player player, TradeList list)
	{
		final List<MarketOffer> offers = new ArrayList<>(list.getItemCount());
		for (TradeItem row : list.getItems())
		{
			final Item item = player.getInventory().getItemByObjectId(row.getObjectId());
			if ((item == null) || (item.getId() != row.getItem().getId()) || (item.getEnchantLevel() != row.getEnchant()))
			{
				continue;
			}
			
			final long count = Math.min(row.getCount(), item.getCount());
			if ((count > 0) && (row.getPrice() >= 0) && (row.getEnchant() >= 0) && (row.getEnchant() <= MarketOffer.MAX_ENCHANT))
			{
				offers.add(MarketOffer.item(row.getObjectId(), MarketCatalogue.of(row.getItem()), row.getEnchant(), count, row.getPrice()));
			}
		}
		
		return offers;
	}
	
	/** A buy row is the owner's wanted amount; a visitor's inventory never enters it. */
	private static List<MarketOffer> wanted(TradeList list)
	{
		final List<MarketOffer> offers = new ArrayList<>(list.getItemCount());
		final HashSet<Long> seen = new HashSet<>();
		for (TradeItem row : list.getItems())
		{
			if ((row.getCount() > 0) && (row.getPrice() >= 0) && (row.getEnchant() >= 0) && (row.getEnchant() <= MarketOffer.MAX_ENCHANT) && seen.add(((long) row.getItem().getId() << 16) | row.getEnchant()))
			{
				offers.add(MarketOffer.item(row.getItem().getId(), MarketCatalogue.of(row.getItem()), row.getEnchant(), row.getCount(), row.getPrice()));
			}
		}
		
		return offers;
	}
	
	/** A crafting row is a service: it lists the recipe and the fee and is never depleted. */
	private static List<MarketOffer> manufacture(Player player)
	{
		final List<ManufactureItem> rows;
		final Map<Integer, ManufactureItem> items = player.getManufactureItems();
		synchronized (items)
		{
			rows = new ArrayList<>(items.values());
		}
		
		final List<MarketOffer> offers = new ArrayList<>(rows.size());
		for (ManufactureItem row : rows)
		{
			// FERMATA-ADAPT: Mobius bounds a recipe shop by the recipe book limits, not by a store slot config. Rows beyond the wire's 32 per shop are not listed; a refused shop would turn every search into NotReady.
			if (offers.size() == MarketStore.MAX_OFFERS)
			{
				break;
			}
			
			final RecipeList recipe = RecipeData.getInstance().getRecipeList(row.getRecipeId());
			if ((recipe == null) || (recipe.getCount() <= 0) || (row.getCost() < 0))
			{
				continue;
			}
			
			final MarketItemInfo product = MarketCatalogue.info(recipe.getItemId());
			final MarketItemInfo scroll = MarketCatalogue.info(recipe.getRecipeId());
			if ((product != null) && (scroll != null))
			{
				offers.add(MarketOffer.craft(recipe.getId(), product, recipe.getCount(), row.getCost(), scroll, Math.clamp(recipe.getSuccessRate(), 0, 100), Math.min(mpCost(recipe), 0xffff), recipe.isDwarvenRecipe()));
			}
		}
		
		return offers;
	}
	
	private static int mpCost(RecipeList recipe)
	{
		int cost = 0;
		for (RecipeStatHolder use : recipe.getStatUse())
		{
			if (use.getType() == StatType.MP)
			{
				cost += Math.max(0, use.getValue());
			}
		}
		
		return cost;
	}
}
