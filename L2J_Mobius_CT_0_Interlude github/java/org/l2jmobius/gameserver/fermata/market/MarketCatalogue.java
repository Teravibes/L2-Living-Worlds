package org.l2jmobius.gameserver.fermata.market;

import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.item.Armor;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.type.EtcItemType;

/**
 * The browser's view of the server's item templates: one immutable {@link MarketItemInfo} per template, built on first use. Names are the server's own template names, so custom templates search and order like any other.
 */
public final class MarketCatalogue
{
	private static final ConcurrentHashMap<Integer, MarketItemInfo> CACHE = new ConcurrentHashMap<>();
	
	private MarketCatalogue()
	{
	}
	
	/**
	 * @param itemId a template id
	 * @return the facts for that template, or {@code null} when the server has no such template
	 */
	public static MarketItemInfo info(int itemId)
	{
		final MarketItemInfo cached = CACHE.get(itemId);
		if (cached != null)
		{
			return cached;
		}
		
		final ItemTemplate template = itemId > 0 ? ItemData.getInstance().getTemplate(itemId) : null;
		return template == null ? null : of(template);
	}
	
	public static MarketItemInfo of(ItemTemplate template)
	{
		return CACHE.computeIfAbsent(template.getId(), _ -> describe(template));
	}
	
	/** The frozen category and grade rule of the browser contract. */
	private static MarketItemInfo describe(ItemTemplate template)
	{
		final int category;
		if (template instanceof Weapon)
		{
			category = MarketItemInfo.WEAPON;
		}
		else if (template.getType2() == ItemTemplate.TYPE2_ACCESSORY)
		{
			category = MarketItemInfo.ACCESSORY;
		}
		else if (template instanceof Armor)
		{
			category = MarketItemInfo.ARMOR;
		}
		else if (template instanceof EtcItem etc)
		{
			final EtcItemType type = etc.getItemType();
			if (type == EtcItemType.MATERIAL)
			{
				category = MarketItemInfo.MATERIAL;
			}
			else if (type == EtcItemType.RECIPE)
			{
				category = MarketItemInfo.RECIPE;
			}
			else
			{
				category = (etc.getHandlerName() != null) || (type == EtcItemType.ARROW) ? MarketItemInfo.CONSUMABLE : MarketItemInfo.OTHER;
			}
		}
		else
		{
			category = MarketItemInfo.OTHER;
		}
		
		final String name = template.getName() == null ? "" : template.getName();
		return MarketItemInfo.of(template.getId(), name, category, template.getCrystalType().getLevel() + MarketItemInfo.NO_GRADE);
	}
}
