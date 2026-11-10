/*
 * Copyright (c) 2013 L2jMobius
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package org.l2jmobius.gameserver.managers;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.l2jmobius.gameserver.data.SpawnTable;
import org.l2jmobius.gameserver.data.xml.BuyListData;
import org.l2jmobius.gameserver.data.xml.InitialEquipmentData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.MultisellData;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.data.xml.RecipeData;
import org.l2jmobius.gameserver.managers.PlayerGearRules.Facts;
import org.l2jmobius.gameserver.managers.PlayerGearRules.Shelf;
import org.l2jmobius.gameserver.managers.PlayerGearRules.Swap;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.holders.npc.DropGroupHolder;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.buylist.BuyListHolder;
import org.l2jmobius.gameserver.model.buylist.Product;
import org.l2jmobius.gameserver.model.item.Armor;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.holders.InitialEquipment;
import org.l2jmobius.gameserver.model.item.recipe.RecipeList;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.multisell.Entry;
import org.l2jmobius.gameserver.model.multisell.ListContainer;

/**
 * Allow-list of item ids that fake players, phantoms and living bots may wear: gear a player can really get that renders
 * safely, decided by {@link PlayerGearRules} from the loaded game data. No GM shop list takes part (bots never use a GM shop,
 * and the GM lists sell test items such as the 30,000 P.Atk Kamex knife). The sources are the buylists whose merchants stand
 * in the world, the multisell exchanges, monster drops and spoils, recipes, quest rewards and starting gear.
 * <p>
 * Items with an UNMEETABLE equip gate (Clan Oath's academy pledgeClass, hero/noble gear) are not filtered here, they are
 * caught per-phantom at equip time in {@code PhantomManager.equipArmorSet} via {@link ItemTemplate#checkCondition}.
 * <p>
 * The allow-list is resolved lazily the first time gear is built. It is only cached once the data it reads is loaded, so a
 * premature call fails soft and rebuilds on the next call rather than caching a partial allow-list.
 */
public class FakePlayerGearFilter
{
	private static volatile Set<Integer> _allowed = null;
	private static volatile Set<Integer> _obtainable = Set.of();
	private static volatile int _version = 0;

	private FakePlayerGearFilter()
	{
	}

	/**
	 * Invalidates the allow-list. Called when the buylists, multisells, npcs, recipes or spawns finish (re)loading: the allow-list
	 * reads all of them. Dependent gear caches compare {@link #getVersion()} before use and rebuild lazily when this version changes.
	 */
	public static synchronized void invalidate()
	{
		_allowed = null;
		_version++;
	}

	/** @return the current allow-list generation used by dependent caches. */
	public static int getVersion()
	{
		return _version;
	}

	private static Set<Integer> allowed()
	{
		Set<Integer> set = _allowed;
		if (set != null)
		{
			return set;
		}
		synchronized (FakePlayerGearFilter.class)
		{
			set = _allowed;
			if (set != null)
			{
				return set;
			}
			final List<Shelf> buyLists = new ArrayList<>();
			for (BuyListHolder holder : BuyListData.getInstance().getBuyLists())
			{
				final List<Integer> sold = new ArrayList<>();
				for (Product product : holder.getProducts())
				{
					sold.add(product.getItemId());
				}
				buyLists.add(new Shelf((holder.getNpcsAllowed() == null) ? Set.of() : holder.getNpcsAllowed(), sold));
			}
			final List<Shelf> multisells = new ArrayList<>();
			for (ListContainer list : MultisellData.getInstance().getLists())
			{
				final Set<Integer> given = new HashSet<>();
				for (Entry entry : list.getEntries())
				{
					entry.getProducts().forEach(product -> given.add(product.getItemId()));
				}
				multisells.add(new Shelf((list.getNpcsAllowed() == null) ? Set.of() : list.getNpcsAllowed(), given));
			}
			final List<Swap> swaps = new ArrayList<>();
			for (ListContainer list : MultisellData.getInstance().getLists())
			{
				for (Entry entry : list.getEntries())
				{
					int from = 0;
					int taken = 0;
					for (org.l2jmobius.gameserver.model.multisell.Ingredient part : entry.getIngredients())
					{
						if ((part.getItemId() != Inventory.ADENA_ID) && (part.getItemId() != Inventory.ANCIENT_ADENA_ID))
						{
							from = part.getItemId();
							taken++;
						}
					}
					if ((taken == 1) && (entry.getProducts().size() == 1))
					{
						swaps.add(new Swap((list.getNpcsAllowed() == null) ? Set.of() : list.getNpcsAllowed(), from, entry.getProducts().get(0).getItemId()));
					}
				}
			}
			final Set<Integer> dropped = new HashSet<>();
			for (NpcTemplate npc : NpcData.getInstance().getTemplates(t -> (t.getDropGroups() != null) || (t.getDropList() != null) || (t.getSpoilList() != null)))
			{
				if (npc.getDropGroups() != null)
				{
					for (DropGroupHolder group : npc.getDropGroups())
					{
						group.getDropList().forEach(drop -> dropped.add(drop.getItemId()));
					}
				}
				if (npc.getDropList() != null)
				{
					npc.getDropList().forEach(drop -> dropped.add(drop.getItemId()));
				}
				if (npc.getSpoilList() != null)
				{
					npc.getSpoilList().forEach(drop -> dropped.add(drop.getItemId()));
				}
			}
			final List<int[]> recipes = new ArrayList<>();
			for (RecipeList recipe : RecipeData.getInstance().getAllRecipes())
			{
				recipes.add(new int[]
				{
					recipe.getRecipeId(),
					recipe.getItemId()
				});
			}
			final Set<Integer> starter = new HashSet<>();
			for (PlayerClass playerClass : PlayerClass.values())
			{
				final java.util.Collection<InitialEquipment> equipment = InitialEquipmentData.getInstance().getClassEquipment(playerClass);
				if (equipment != null)
				{
					equipment.forEach(item -> starter.add(item.getId()));
				}
			}
			// Not ready yet (the buylists, spawns or monsters are still loading): don't cache a partial allow-list, retry next call.
			if (buyLists.isEmpty() || dropped.isEmpty() || SpawnTable.getInstance().getSpawnTable().isEmpty())
			{
				return Set.of();
			}
			final List<Facts> items = new ArrayList<>();
			for (ItemTemplate item : ItemData.getInstance().getAllItems())
			{
				if ((item != null) && (item.isWeapon() || item.isArmor()))
				{
					items.add(facts(item));
				}
			}
			_obtainable = PlayerGearRules.obtainableFrom(items, buyLists, multisells, swaps, npcId -> !SpawnTable.getInstance().getSpawns(npcId).isEmpty(), dropped, recipes, starter);
			_allowed = set = PlayerGearRules.allowed(items, _obtainable);
			return set;
		}
	}

	private static Facts facts(ItemTemplate item)
	{
		final String type = (item instanceof Weapon weapon) ? weapon.getItemType().name() : ((item instanceof Armor armor) ? armor.getItemType().name() : "");
		return new Facts(item.getId(), item.getName(), item.isWeapon(), item.isArmor(), type, item.getBodyPart().name(), item.isForNpc(), item.isQuestItem(), item.hasSkills(), item.getIcon());
	}

	/**
	 * NPC weapons without the for_npc flag (the monster icon, or a guard's spear) and weapons no player can get in
	 * Interlude (FPC-357), among them the 30,000 P.Atk Kamex test weapons. No bot may wear one.
	 * @param item an item
	 * @return whether it is a weapon that is not player gear
	 */
	public static boolean isNotPlayerWeapon(ItemTemplate item)
	{
		return (item != null) && PlayerGearRules.notPlayerWeapon(item.getId(), item.isWeapon(), item.getIcon());
	}

	/** @return {@code true} if {@code itemId} is player gear a player can really get (safe to render on any race/class). */
	public static boolean isPlayerGear(int itemId)
	{
		return allowed().contains(itemId);
	}

	/** @return {@code true} if {@code item} is player gear a player can really get (safe to render on any race/class). */
	public static boolean isPlayerGear(ItemTemplate item)
	{
		return (item != null) && allowed().contains(item.getId());
	}

	/** @return whether the data the allow-list reads is loaded (an allow-list built before is empty and not cached) */
	public static boolean isReady()
	{
		return !allowed().isEmpty();
	}

	/** @return {@code true} if a player can get {@code itemId} (any item, gear or not: a shop, a drop, a recipe, an exchange, a quest). */
	public static boolean isObtainable(int itemId)
	{
		allowed();
		return _obtainable.contains(itemId);
	}
}
