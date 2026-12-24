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
package org.l2jmobius.gameserver.network.clientpackets;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.MultisellData;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.PlayerInventory;
import org.l2jmobius.gameserver.model.multisell.Entry;
import org.l2jmobius.gameserver.model.multisell.Ingredient;
import org.l2jmobius.gameserver.model.multisell.PreparedListContainer;
import org.l2jmobius.gameserver.model.multisell.RuneCarry;
import org.l2jmobius.gameserver.model.options.Augmentation;
import org.l2jmobius.gameserver.network.PacketLogger;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.StatusUpdate;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;

/**
 * The Class MultiSellChoose.
 */
public class MultiSellChoose extends ClientPacket
{
	private int _listId;
	private int _entryId;
	private int _amount;
	
	@Override
	protected void readImpl()
	{
		_listId = readInt();
		_entryId = readInt();
		_amount = readInt();
	}
	
	@Override
	protected void runImpl()
	{
		final Player player = getPlayer();
		if (player == null)
		{
			return;
		}
		
		// Ignore the flood click only, the open list must stay valid for the next exchange.
		if (!getClient().getFloodProtectors().canUseMultiSell())
		{
			return;
		}
		
		if ((_amount < 1) || (_amount > GeneralConfig.MULTISELL_AMOUNT_LIMIT))
		{
			player.setMultiSell(null);
			return;
		}
		
		final PreparedListContainer list = player.getMultiSell();
		if ((list == null) || (list.getListId() != _listId))
		{
			player.setMultiSell(null);
			return;
		}
		
		final Npc npc = player.getLastFolkNPC();
		if (!list.isNpcAllowed(-1))
		{
			if ((npc == null) //
				|| !list.isNpcAllowed(npc.getId()) //
				|| !list.checkNpcObjectId(npc.getObjectId()) //
				|| (player.getInstanceId() != npc.getInstanceId()) //
				|| !player.isInsideRadius3D(npc, Npc.INTERACTION_DISTANCE))
			{
				if (player.isGM())
				{
					player.sendMessage("Multisell " + _listId + " is restricted. Under current conditions cannot be used. Only GMs are allowed to use it.");
				}
				else
				{
					player.setMultiSell(null);
					return;
				}
			}
		}
		
		for (Entry entry : list.getEntries())
		{
			if (entry.getEntryId() == _entryId)
			{
				if (!entry.isStackable() && (_amount > 1))
				{
					PacketLogger.warning("Character: " + player.getName() + " is trying to set amount > 1 on non-stackable multisell, id:" + _listId + ":" + _entryId);
					player.setMultiSell(null);
					return;
				}
				
				final PlayerInventory inv = player.getInventory();
				int slots = 0;
				int weight = 0;
				for (Ingredient e : entry.getProducts())
				{
					if (e.getItemId() < 0)
					{
						continue;
					}
					
					if (!e.isStackable())
					{
						slots += e.getItemCount() * _amount;
					}
					else if (player.getInventory().getItemByItemId(e.getItemId()) == null)
					{
						slots++;
					}
					
					weight += e.getItemCount() * _amount * e.getWeight();
				}
				
				if (!inv.validateWeight(weight))
				{
					player.sendPacket(SystemMessageId.YOU_HAVE_EXCEEDED_THE_WEIGHT_LIMIT);
					return;
				}
				
				if (!inv.validateCapacity(slots))
				{
					player.sendPacket(SystemMessageId.YOUR_INVENTORY_IS_FULL);
					return;
				}
				
				final List<Ingredient> ingredientsList = new ArrayList<>(entry.getIngredients().size());
				
				// Generate a list of distinct ingredients and counts in order to check if the correct item-counts
				// are possessed by the player
				boolean newIng;
				for (Ingredient e : entry.getIngredients())
				{
					newIng = true;
					
					// at this point, the template has already been modified so that enchantments are properly included
					// whenever they need to be applied. Uniqueness of items is thus judged by item id AND enchantment level
					for (int i = ingredientsList.size(); --i >= 0;)
					{
						final Ingredient ex = ingredientsList.get(i);
						
						// if the item was already added in the list, merely increment the count
						// this happens if 1 list entry has the same ingredient twice (example 2 swords = 1 dual)
						if ((ex.getItemId() == e.getItemId()) && (ex.getEnchantLevel() == e.getEnchantLevel()))
						{
							if ((ex.getItemCount() + e.getItemCount()) > Integer.MAX_VALUE)
							{
								player.sendPacket(SystemMessageId.YOU_HAVE_EXCEEDED_THE_QUANTITY_THAT_CAN_BE_INPUTTED);
								return;
							}
							
							// two same ingredients, merge into one and replace old
							final Ingredient ing = ex.getCopy();
							ing.setItemCount(ex.getItemCount() + e.getItemCount());
							ingredientsList.set(i, ing);
							newIng = false;
							break;
						}
					}
					
					if (newIng)
					{
						// if it's a new ingredient, just store its info directly (item id, count, enchantment)
						ingredientsList.add(e);
					}
				}
				
				// now check if the player has sufficient items in the inventory to cover the ingredients' expences
				for (Ingredient e : ingredientsList)
				{
					if ((e.getItemCount() * _amount) > Integer.MAX_VALUE)
					{
						player.sendPacket(SystemMessageId.YOU_HAVE_EXCEEDED_THE_QUANTITY_THAT_CAN_BE_INPUTTED);
						return;
					}
					
					if (e.getItemId() < 0)
					{
						if (!MultisellData.hasSpecialIngredient(e.getItemId(), e.getItemCount() * _amount, player))
						{
							return;
						}
					}
					else
					{
						// if this is not a list that maintains enchantment, check the count of all items that have the given id.
						// otherwise, check only the count of items with exactly the needed enchantment level
						final int required = ((PlayerConfig.ALT_BLACKSMITH_USE_RECIPES || !e.getMaintainIngredient()) ? (e.getItemCount() * _amount) : e.getItemCount());
						if (inv.getInventoryItemCount(e.getItemId(), (list.getMaintainEnchantment() || (e.getEnchantLevel() > 0)) ? e.getEnchantLevel() : -1, false) < required)
						{
							player.sendMessage(required + " unit(s) of the item " + e.getTemplate().getName() + " is/are required.");
							return;
						}
					}
				}
				
				// The pieces to destroy are chosen before anything is taken: their runes must be placed or given back.
				final List<List<Item>> picks = new ArrayList<>(entry.getIngredients().size());
				final List<Item> taken = new ArrayList<>();
				for (Ingredient e : entry.getIngredients())
				{
					final List<Item> pick = new ArrayList<>();
					picks.add(pick);
					if ((e.getItemId() < 0) || e.isStackable() || (!PlayerConfig.ALT_BLACKSMITH_USE_RECIPES && e.getMaintainIngredient()))
					{
						continue;
					}
					
					// With the exact enchant level when it matters, else the LOWEST enchanted first.
					final List<Item> held;
					if (list.getMaintainEnchantment() || (e.getEnchantLevel() > 0))
					{
						held = inv.getAllItemsByItemId(e.getItemId(), e.getEnchantLevel(), false);
					}
					else
					{
						held = inv.getAllItemsByItemId(e.getItemId(), false);
						held.sort(Comparator.comparingInt(Item::getEnchantLevel));
					}
					held.removeAll(taken);
					if (held.size() < (e.getItemCount() * _amount))
					{
						player.setMultiSell(null);
						return;
					}
					pick.addAll(held.subList(0, e.getItemCount() * _amount));
					taken.addAll(pick);
				}
				
				// Runes follow the enchant level and augmentation into products with slots; the rest come back as rune items.
				final RuneCarry runes = new RuneCarry(taken);
				final List<int[]> productRunes = new ArrayList<>();
				for (Ingredient e : entry.getProducts())
				{
					if ((e.getItemId() >= 0) && !e.isStackable() && (list.getMaintainEnchantment() || (e.getEnchantLevel() > 0)))
					{
						for (int i = 0; i < (e.getItemCount() * _amount); i++)
						{
							productRunes.add(runes.fill(e.getItemId()));
						}
					}
				}
				
				final List<Integer> returned = runes.leftover();
				if (!returned.isEmpty())
				{
					final Set<Integer> stacks = new HashSet<>();
					for (int id : returned)
					{
						final ItemTemplate rune = ItemData.getInstance().getTemplate(id);
						if (!rune.isStackable() || ((inv.getItemByItemId(id) == null) && stacks.add(id)))
						{
							slots++;
						}
						weight += rune.getWeight();
					}
					
					if (!inv.validateWeight(weight))
					{
						player.sendPacket(SystemMessageId.YOU_HAVE_EXCEEDED_THE_WEIGHT_LIMIT);
						return;
					}
					
					if (!inv.validateCapacity(slots))
					{
						player.sendPacket(SystemMessageId.YOUR_INVENTORY_IS_FULL);
						return;
					}
				}
				
				int productIndex = 0;
				final List<Augmentation> augmentation = new ArrayList<>();
				/** All ok, remove items and add final product */
				for (int row = 0; row < entry.getIngredients().size(); row++)
				{
					final Ingredient e = entry.getIngredients().get(row);
					if (e.getItemId() < 0)
					{
						if (!MultisellData.takeSpecialIngredient(e.getItemId(), e.getItemCount() * _amount, player))
						{
							return;
						}
					}
					else
					{
						Item itemToTake = inv.getItemByItemId(e.getItemId()); // initialize and initial guess for the item to take.
						if (itemToTake == null)
						{ // this is a cheat, transaction will be aborted and if any items already taken will not be returned back to inventory!
							PacketLogger.warning("Character: " + player.getName() + " is trying to cheat in multisell, id:" + _listId + ":" + _entryId);
							player.setMultiSell(null);
							return;
						}
						
						// if (itemToTake.isEquipped())
						// {
						// this is a cheat, transaction will be aborted and if any items already taken will not be returned back to inventory!
						// LOGGER.severe("Character: " + player.getName() + " is trying to cheat in multisell, exchanging equipped item, merchatnt id:" + merchant.getNpcId());
						// player.setMultiSell(null);
						// return;
						// }
						
						if (PlayerConfig.ALT_BLACKSMITH_USE_RECIPES || !e.getMaintainIngredient())
						{
							// if it's a stackable item, just reduce the amount from the first (only) instance that is found in the inventory
							if (itemToTake.isStackable())
							{
								if (!player.destroyItem(ItemProcessType.FEE, itemToTake.getObjectId(), (e.getItemCount() * _amount), player.getTarget(), true))
								{
									player.setMultiSell(null);
									return;
								}
							}
							else
							{
								// for non-stackable items, the pieces chosen above, one by one
								final boolean keepAugmentation = list.getMaintainEnchantment() || (e.getEnchantLevel() > 0);
								for (Item item : picks.get(row))
								{
									if (keepAugmentation && item.isAugmented())
									{
										augmentation.add(item.getAugmentation());
									}
									
									if (!player.destroyItem(ItemProcessType.FEE, item.getObjectId(), 1, player.getTarget(), true))
									{
										player.setMultiSell(null);
										return;
									}
								}
							}
						}
					}
				}
				
				// Generate the appropriate items
				for (Ingredient e : entry.getProducts())
				{
					if (e.getItemId() < 0)
					{
						MultisellData.giveSpecialProduct(e.getItemId(), e.getItemCount() * _amount, player);
					}
					else
					{
						if (e.isStackable())
						{
							inv.addItem(ItemProcessType.BUY, e.getItemId(), e.getItemCount() * _amount, player, player.getTarget());
						}
						else
						{
							Item product = null;
							for (int i = 0; i < (e.getItemCount() * _amount); i++)
							{
								product = inv.addItem(ItemProcessType.BUY, e.getItemId(), 1, player, player.getTarget());
								if ((product != null) && (list.getMaintainEnchantment() || (e.getEnchantLevel() > 0)))
								{
									if (i < augmentation.size())
									{
										product.setAugmentation(new Augmentation(augmentation.get(i).getAugmentationId()));
									}
									
									product.setEnchantLevel(e.getEnchantLevel());
									product.updateDatabase();
								}
								
								if (list.getMaintainEnchantment() || (e.getEnchantLevel() > 0))
								{
									final int[] carried = productRunes.get(productIndex++);
									for (int slot = 0; (product != null) && (slot < carried.length); slot++)
									{
										if (carried[slot] != 0)
										{
											product.setRune(slot, carried[slot]);
										}
									}
								}
							}
						}
						
						// msg part
						SystemMessage sm;
						if ((e.getItemCount() * _amount) > 1)
						{
							sm = new SystemMessage(SystemMessageId.YOU_HAVE_EARNED_S2_S1_S);
							sm.addItemName(e.getItemId());
							sm.addInt(e.getItemCount() * _amount);
							player.sendPacket(sm);
						}
						else
						{
							if (list.getMaintainEnchantment() && (e.getEnchantLevel() > 0))
							{
								sm = new SystemMessage(SystemMessageId.ACQUIRED_S1_S2);
								sm.addInt(e.getEnchantLevel());
								sm.addItemName(e.getItemId());
							}
							else
							{
								sm = new SystemMessage(SystemMessageId.YOU_HAVE_EARNED_S1);
								sm.addItemName(e.getItemId());
							}
							
							player.sendPacket(sm);
						}
					}
				}
				
				for (int id : returned)
				{
					inv.addItem(ItemProcessType.REWARD, id, 1, player, player.getTarget());
					final SystemMessage sm = new SystemMessage(SystemMessageId.YOU_HAVE_EARNED_S1);
					sm.addItemName(id);
					player.sendPacket(sm);
				}
				
				if (runes.lost() > 0)
				{
					player.sendMessage(runes.lost() + " rune abilities could not be kept: no rune holds them.");
					PacketLogger.warning("Character: " + player.getName() + " lost " + runes.lost() + " rune abilities no rune holds, multisell " + _listId + ":" + _entryId);
				}
				
				player.sendItemList(false);
				
				final StatusUpdate su = new StatusUpdate(player);
				su.addAttribute(StatusUpdate.CUR_LOAD, player.getCurrentLoad());
				player.sendPacket(su);
				
				org.l2jmobius.gameserver.network.protocol.classic110.P110MultisellPackets.completed(player, entry);

				// finally, give the tax to the castle...
				if ((npc != null) && (entry.getTaxAmount() > 0))
				{
					npc.getCastle().addToTreasury(entry.getTaxAmount() * _amount);
				}
				break;
			}
		}
	}
}
