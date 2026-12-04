package org.l2jmobius.gameserver.fermata.drops;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.actor.holders.npc.DropGroupHolder;
import org.l2jmobius.gameserver.model.actor.holders.npc.DropHolder;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.drops.DropRules;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;

/**
 * Turns one Mobius template into the chances {@code NpcTemplate.calculateDrops} actually rolls, in the wire's category form.
 * <ul>
 * <li>Spoil and ungrouped drops: every item rolls on its own at {@code chance * rate}. One certain category, {@code item_chance} is that product.</li>
 * <li>Drop groups at rate 1 with DropGroupIndependentRolls off: items roll in authored (low to high) order against the running sum of their chances times the group chance and the first hit ends the group. The running sum means an item's real chance is not {@code group * chance}, so the
 * product of the walk is what gets published.</li>
 * <li>Drop groups at any other rate, or with DropGroupIndependentRolls on (the default): every item rolls on its own at {@code chance * group * rate}, the group no longer stops at one.</li>
 * <li>Mobius has no multi-roll rate, a rate scales the chance and the amount. {@code rolls} is therefore always 1, or 0 when the occurrence limit disables the drops.</li>
 * </ul>
 * Not published: the level-gap penalty. Not representable in a template: premium, champion and bonus-stat multipliers, and the per-kill {@code DROP_MAX_OCCURRENCES} cap.
 */
public final class FermataDropTable
{
	public static final int GROUP_SPOIL = 0;
	public static final int GROUP_CURRENCY = 1;
	public static final int GROUP_DROP = 2;
	public static final int GROUP_HERB = 3;
	public static final int MAX_ITEMS_PER_CATEGORY = 64;
	/** The scale the wire uses: millionths of certainty. */
	public static final int MAX_CHANCE = 1_000_000;
	public static final int PERCENT_CHANCE = 10_000;
	
	private static final double CERTAIN = 100;
	
	/**
	 * One item of a category.
	 * @param itemId the static item id
	 * @param min the smallest quantity of one success, at least 1
	 * @param max the largest quantity of one success, at least {@code min}
	 * @param chance the percent chance inside its category
	 */
	public record Item(int itemId, int min, int max, double chance)
	{
	}
	
	/**
	 * One wire category.
	 * @param group the wire group
	 * @param chance the percent chance of the category
	 * @param rolls the rolls per kill
	 * @param items at most {@link #MAX_ITEMS_PER_CATEGORY} items
	 */
	public record Category(int group, double chance, int rolls, List<Item> items)
	{
	}
	
	private FermataDropTable()
	{
	}
	
	/**
	 * @param template the monster template
	 * @return its drop and spoil tables, spoil first, then groups, then ungrouped drops
	 */
	public static List<Category> of(NpcTemplate template)
	{
		final boolean raid = FermataNpcTypes.isRaidType(template.getType());
		final int rolls = (raid ? RatesConfig.DROP_MAX_OCCURRENCES_RAIDBOSS : RatesConfig.DROP_MAX_OCCURRENCES_NORMAL) > 0 ? 1 : 0;
		final List<Category> result = new ArrayList<>();
		if (template.getSpoilList() != null)
		{
			final List<Item> spoil = new ArrayList<>(template.getSpoilList().size());
			for (DropHolder drop : template.getSpoilList())
			{
				if (template(drop) != null)
				{
					spoil.add(item(drop, RatesConfig.spoilAmountRate(drop.getItemId()), Math.min(CERTAIN, drop.getChance() * RatesConfig.RATE_SPOIL_DROP_CHANCE_MULTIPLIER)));
				}
			}
			
			addCategories(result, GROUP_SPOIL, CERTAIN, rolls, spoil);
		}
		
		if (template.getDropGroups() != null)
		{
			for (DropGroupHolder group : template.getDropGroups())
			{
				addGroup(result, group, raid, rolls);
			}
		}
		
		if (template.getDropList() != null)
		{
			final Map<Integer, List<Item>> byGroup = new LinkedHashMap<>();
			for (DropHolder drop : template.getDropList())
			{
				final ItemTemplate item = template(drop);
				if (item != null)
				{
					byGroup.computeIfAbsent(wireGroup(item), _ -> new ArrayList<>()).add(item(drop, amountRate(item, raid), Math.min(CERTAIN, drop.getChance() * chanceRate(item, raid))));
				}
			}
			
			for (Map.Entry<Integer, List<Item>> entry : byGroup.entrySet())
			{
				addCategories(result, entry.getKey(), CERTAIN, rolls, entry.getValue());
			}
		}
		
		return result;
	}
	
	/**
	 * Walks one group the way {@code NpcTemplate.calculateGroupDrops} does. The group keeps its authored chance as the category chance while the walked chances still fit under it, so the client's grouped view reads like the data.
	 */
	private static void addGroup(List<Category> result, DropGroupHolder group, boolean raid, int rolls)
	{
		final List<DropHolder> drops = group.getDropList();
		final double[] rolled = new double[drops.size()];
		final double groupChance = group.getChance() / CERTAIN;
		double reach = 1;
		double running = 0;
		double peak = 0;
		for (int i = 0; i < rolled.length; i++)
		{
			final DropHolder drop = drops.get(i);
			final ItemTemplate item = template(drop);
			if (item == null)
			{
				continue;
			}
			
			final double rate = chanceRate(item, raid);
			final boolean onePick = (rate == 1) && !RatesConfig.DROP_GROUP_INDEPENDENT_ROLLS; // as NpcTemplate.calculateDrops: DropGroupIndependentRolls rolls every item on its own
			running = onePick ? running + drop.getChance() : drop.getChance();
			final double roll = Math.clamp((running * groupChance * rate) / CERTAIN, 0d, 1d);
			rolled[i] = reach * roll;
			peak = Math.max(peak, rolled[i]);
			if (onePick)
			{
				reach *= 1 - roll;
			}
		}
		
		final double scale = (groupChance > 0) && (groupChance <= 1) && (peak <= groupChance) ? groupChance : 1;
		final Map<Integer, List<Item>> byGroup = new LinkedHashMap<>();
		for (int i = 0; i < rolled.length; i++)
		{
			final DropHolder drop = drops.get(i);
			final ItemTemplate item = template(drop);
			if (item != null)
			{
				byGroup.computeIfAbsent(wireGroup(item), _ -> new ArrayList<>()).add(item(drop, amountRate(item, raid), (rolled[i] / scale) * CERTAIN));
			}
		}
		
		for (Map.Entry<Integer, List<Item>> entry : byGroup.entrySet())
		{
			addCategories(result, entry.getKey(), scale * CERTAIN, rolls, entry.getValue());
		}
	}
	
	/** A longer list continues in another category with the same chance rather than losing rows. */
	private static void addCategories(List<Category> result, int group, double chance, int rolls, List<Item> items)
	{
		for (int from = 0; from < items.size(); from += MAX_ITEMS_PER_CATEGORY)
		{
			result.add(new Category(group, chance, rolls, List.copyOf(items.subList(from, Math.min(items.size(), from + MAX_ITEMS_PER_CATEGORY)))));
		}
	}
	
	private static ItemTemplate template(DropHolder drop)
	{
		return ((drop.getItemId() > 0) && !DropRules.excluded(drop.getItemId())) ? ItemData.getInstance().getTemplate(drop.getItemId()) : null; // an item that never drops is not listed
	}
	
	private static Item item(DropHolder drop, double amountRate, double chance)
	{
		final double rate = DropRules.single(drop.getItemId()) ? 1.0 : amountRate; // a single item drops one copy (DropAmountStackableOnly)
		final int min = scaled(drop.getMin(), rate);
		return new Item(drop.getItemId(), min, Math.max(min, scaled(drop.getMax(), rate)), chance);
	}
	
	private static int scaled(int count, double rate)
	{
		return (int) Math.clamp((long) (count * rate), 1L, Integer.MAX_VALUE);
	}
	
	/** Adena and Seal Stones are the currency group, the same ids the seeded-monster filter in {@code calculateDrops} keeps. */
	private static int wireGroup(ItemTemplate item)
	{
		switch (item.getId())
		{
			case Inventory.ADENA_ID:
			case 6360:
			case 6361:
			case 6362:
			{
				return GROUP_CURRENCY;
			}
		}
		
		return item.hasExImmediateEffect() ? GROUP_HERB : GROUP_DROP;
	}
	
	private static double chanceRate(ItemTemplate item, boolean raid)
	{
		final Float byId = RatesConfig.RATE_DROP_CHANCE_BY_ID.get(item.getId());
		if (byId != null)
		{
			return item.getId() == Inventory.ADENA_ID ? Math.min(byId, CERTAIN) : byId;
		}
		
		if (item.hasExImmediateEffect())
		{
			return RatesConfig.RATE_HERB_DROP_CHANCE_MULTIPLIER;
		}
		
		return raid ? RatesConfig.RATE_RAID_DROP_CHANCE_MULTIPLIER : RatesConfig.RATE_DEATH_DROP_CHANCE_MULTIPLIER;
	}
	
	private static double amountRate(ItemTemplate item, boolean raid)
	{
		final Float byId = RatesConfig.RATE_DROP_AMOUNT_BY_ID.get(item.getId());
		if (byId != null)
		{
			return byId;
		}
		
		if (item.hasExImmediateEffect())
		{
			return RatesConfig.RATE_HERB_DROP_AMOUNT_MULTIPLIER;
		}
		
		return raid ? RatesConfig.RATE_RAID_DROP_AMOUNT_MULTIPLIER : RatesConfig.RATE_DEATH_DROP_AMOUNT_MULTIPLIER;
	}
	
	/**
	 * @param percent a percent chance
	 * @return millionths of certainty, clamped to the wire's range
	 */
	public static int millionths(double percent)
	{
		if (!Double.isFinite(percent) || (percent <= 0))
		{
			return 0;
		}
		
		return (int) Math.min(MAX_CHANCE, Math.round(percent * PERCENT_CHANCE));
	}
}
