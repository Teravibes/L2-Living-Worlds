/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.modules;

import java.util.Set;
import java.util.function.BiConsumer;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.AugmentationData;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.clientpackets.UseItem;

/**
 * Server rules that modules ask for instead of keeping their own copy. The server's own requests run the same code.
 */
public final class ServerRules
{
	private static final Logger LOGGER = Logger.getLogger(ServerRules.class.getName());
	private static final ThreadLocal<Boolean> MOVING_ADENA = new ThreadLocal<>();
	
	private static volatile BiConsumer<Player, long[]> _adenaWatcher;
	
	private ServerRules()
	{
	}
	
	/**
	 * @param item an item, augmented or not
	 * @return what RequestRefineCancel charges to remove an augmentation from an item of this grade, -1 for a grade it does not price
	 */
	public static int augmentRemovalFee(Item item)
	{
		switch (item.getTemplate().getCrystalType())
		{
			case C:
			{
				return item.getCrystalCount() < 1720 ? 95000 : item.getCrystalCount() < 2452 ? 150000 : 210000;
			}
			case B:
			{
				return item.getCrystalCount() < 1746 ? 240000 : 270000;
			}
			case A:
			{
				return item.getCrystalCount() < 2160 ? 330000 : item.getCrystalCount() < 2824 ? 390000 : 420000;
			}
			case S:
			{
				return 480000;
			}
			default:
			{
				return -1;
			}
		}
	}
	
	/**
	 * @param lifeStoneId a Life Stone
	 * @param magicWeapon whether the item is a magic weapon
	 * @return every option id one roll with this stone can put in either half
	 */
	public static Set<Integer> augmentOptions(int lifeStoneId, boolean magicWeapon)
	{
		return AugmentationData.getInstance().possibleOptions(lifeStoneId, magicWeapon);
	}
	
	/**
	 * Whether using this scroll now would open the enchant dialog; a refusal sends the server's own message. Opens nothing.
	 * @param player the user
	 * @param scroll an enchant scroll of the player's inventory
	 * @return {@code true} when nothing refuses it
	 */
	public static boolean canUseEnchantScroll(Player player, Item scroll)
	{
		if (UseItem.jailed(player) || (scroll == null) || (player.getInventory().getItemByObjectId(scroll.getObjectId()) != scroll))
		{
			return false;
		}
		
		final EtcItem etcItem = scroll.getEtcItem();
		return (etcItem != null) && "EnchantScrolls".equals(etcItem.getHandlerName()) && !UseItem.refuses(player, scroll) && !refusesEnchantScroll(player);
	}
	
	/**
	 * The refusals of the EnchantScrolls item handler.
	 * @param player the user
	 * @return {@code true} when the scroll cannot be used now
	 */
	public static boolean refusesEnchantScroll(Player player)
	{
		if (player.isMounted())
		{
			player.sendPacket(SystemMessageId.INAPPROPRIATE_ENCHANT_CONDITIONS);
			return true;
		}
		
		if (player.isCastingNow())
		{
			return true;
		}
		
		if (player.isEnchanting())
		{
			player.sendMessage("Another enchantment is in progress. Please complete the previous task, then try again.");
			return true;
		}
		
		return false;
	}
	
	/**
	 * Watches the adena connected players carry. Called once after each change, on the thread that made it, with {delta, moved}; moved is 1 when the adena only changed hands or place.
	 * Adena a player's pet picks up into its bag is reported then, as earned; taking it from the pet is a move.
	 * @param watcher the watcher, or null to stop
	 */
	public static void watchAdena(BiConsumer<Player, long[]> watcher)
	{
		_adenaWatcher = watcher;
	}
	
	public static boolean watchingAdena()
	{
		return _adenaWatcher != null;
	}
	
	/** Item containers mark the changes this thread makes while it only moves adena. */
	public static void movingAdena(boolean moving)
	{
		MOVING_ADENA.set(moving);
	}
	
	/** Player inventories report each change of their adena here, and pets what they pick up into their bag. */
	public static void adenaChanged(Player player, int delta)
	{
		final BiConsumer<Player, long[]> watcher = _adenaWatcher;
		if ((watcher == null) || (delta == 0) || (player == null))
		{
			return;
		}
		
		try
		{
			final GameClient client = player.getClient();
			if ((client == null) || client.isDetached() || PhantomManager.getInstance().isPhantom(player)) // isPhantom covers autopilot
			{
				return;
			}
			
			watcher.accept(player, new long[]
			{
				delta,
				Boolean.TRUE.equals(MOVING_ADENA.get()) ? 1 : 0
			});
		}
		catch (Throwable t) // the change is made; a watcher must never break it
		{
			LOGGER.log(Level.WARNING, "Adena watcher failed for " + player, t);
		}
	}
}
