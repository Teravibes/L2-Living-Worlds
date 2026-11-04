package org.l2jmobius.gameserver.fermata.market;

/**
 * One published offer inside a captured shop.
 * <ul>
 * <li>Sell: {@code key} is the item's object id, {@code count} the amount on sale, {@code price} the unit price.</li>
 * <li>Buy: {@code key} is the wanted item id, {@code count} the owner's wanted amount (never a visitor's inventory), {@code price} the unit price the owner pays.</li>
 * <li>Craft: {@code key} is the internal recipe id, {@code item} the product, {@code count} the product amount of one craft, {@code price} the service fee (zero is valid), {@code scroll} the recipe-scroll item.</li>
 * </ul>
 * Amounts are exact integers; nothing here is ever a float.
 */
public record MarketOffer(int key, MarketItemInfo item, int enchant, long count, long price, MarketItemInfo scroll, int successRate, int mpCost, boolean dwarven)
{
	public static final int MAX_ENCHANT = 0xffff;
	
	public MarketOffer
	{
		if ((key <= 0) || (item == null) || (enchant < 0) || (enchant > MAX_ENCHANT) || (count <= 0) || (price < 0) || (successRate < 0) || (successRate > 100) || (mpCost < 0) || (mpCost > 0xffff))
		{
			throw new IllegalArgumentException("Invalid market offer");
		}
	}
	
	public static MarketOffer item(int key, MarketItemInfo item, int enchant, long count, long price)
	{
		return new MarketOffer(key, item, enchant, count, price, null, 0, 0, false);
	}
	
	public static MarketOffer craft(int recipeId, MarketItemInfo product, long productCount, long fee, MarketItemInfo scroll, int successRate, int mpCost, boolean dwarven)
	{
		if (scroll == null)
		{
			throw new IllegalArgumentException("Invalid market recipe");
		}
		
		return new MarketOffer(recipeId, product, 0, productCount, fee, scroll, successRate, mpCost, dwarven);
	}
	
	public boolean isCraft()
	{
		return scroll != null;
	}
}
