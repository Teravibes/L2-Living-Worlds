/*
 * Copyright (c) 2013 L2jMobius
 *
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import static org.l2jmobius.gameserver.livingpop.LivingClans.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.livingpop.LivingClans.*;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.ClanWarehouse;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.modules.ModuleClans;
import org.l2jmobius.gameserver.model.itemcontainer.ItemContainer;
import org.l2jmobius.gameserver.model.options.Augmentation;

/** The clan warehouse and treasury of living clans: what a clan keeps, hand-me-downs, materials, tithes and deposits. Bodies moved unchanged from {@link LivingClans}; state stays in the clan director. */
final class LivingClanWarehouse
{
	private final LivingClans _mgr;

	LivingClanWarehouse(LivingClans owner)
	{
		_mgr = owner;
	}

	/**
	 * Keep hook (ColdLife.keep): a member of a living clan keeps, besides what it keeps for itself, the materials its clan's craft still
	 * needs and a piece of gear a clanmate would put on, so the clan pass puts them in the warehouse instead of them being sold.
	 * @param bot the bot
	 * @param context the world
	 * @param held what it holds
	 * @param keep what it keeps (added to)
	 */
	public static void clanKeeps(ColdBot bot, ColdLife.Context context, Map<Integer, Long> held, Map<Integer, Long> keep)
	{
		final Integer clanId = (ACTIVE == null) ? null : CLAN_OF.get(bot.getId());
		if (clanId == null)
		{
			return;
		}
		final Clan lord = ClanTable.getInstance().getClan(clanId);
		if ((lord != null) && (lord.getCastleId() > 0) && (lord.getLeaderId() == bot.getCharId()) && (held.getOrDefault(ClanCastleDirector.CROWN, 0L) > 0L))
		{
			keep.merge(ClanCastleDirector.CROWN, held.get(ClanCastleDirector.CROWN), Math::max); // the lord's crown is never sold
		}
		final Map<Integer, Long> wants = WANTS.getOrDefault(clanId, Map.of());
		final boolean share = sharesGear(clanId) && (context.gear() != null);
		for (Map.Entry<Integer, Long> entry : held.entrySet())
		{
			final long own = keep.getOrDefault(entry.getKey(), 0L);
			final long free = entry.getValue() - own;
			if (free <= 0L)
			{
				continue;
			}
			final long wanted = Math.min(free, wants.getOrDefault(entry.getKey(), 0L));
			if (wanted > 0L)
			{
				keep.put(entry.getKey(), own + wanted);
			}
			else if (share && mateWears(bot, clanId, entry.getKey(), context))
			{
				keep.put(entry.getKey(), own + 1L);
			}
		}
	}

	/**
	 * Whether a real player's clan shares gear among its bots (the clan desk's warehouse setting, FPC-754). A living clan follows
	 * clans.ini ShareGear; a player's clan only gets into these views when the clan desk runs.
	 */
	static volatile java.util.function.IntPredicate PLAYER_SHARE = clanId -> false;

	/** @return whether this clan's members share gear: ShareGear for a living clan, the clan desk's setting for a player's clan */
	static boolean sharesGear(int clanId)
	{
		final LivingClans clans = ACTIVE;
		return (clans != null) && (clans.isLivingClan(clanId) ? GOALS.shareGear() : PLAYER_SHARE.test(clanId));
	}

	/** @return whether a cold clanmate of the bot would put this piece on now */
	static boolean mateWears(ColdBot bot, int clanId, int itemId, ColdLife.Context context)
	{
		final ColdLife.GearShop shop = context.gear();
		if ((shop == null) || !shop.wearable(itemId) || !sharesGear(clanId))
		{
			return false;
		}
		for (ColdBot mate : MATES.getOrDefault(clanId, List.of()))
		{
			if ((mate != bot) && !mate.isHotLock() && (ColdLife.wearGain(mate, itemId, context) > 0))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Shopping hook (ColdLife.shopGear): a member of a living clan puts a piece it just took off in the clan warehouse, instead of
	 * selling it, when a clanmate would wear it and the warehouse has room (user decision 2).
	 * @return whether the piece went to the warehouse
	 */
	public static boolean giveOutgrown(ColdBot bot, int itemId, ColdLife.Context context)
	{
		final LivingClans clans = ACTIVE;
		final Integer clanId = (clans == null) ? null : CLAN_OF.get(bot.getId());
		if ((clanId == null) || !sharesGear(clanId) || !mateWears(bot, clanId, itemId, context))
		{
			return false;
		}
		final Clan clan = ClanTable.getInstance().getClan(clanId);
		if ((clan == null) || !clan.getWarehouse().validateCapacity(1))
		{
			return false;
		}
		synchronized (clans)
		{
			final Item item = depositItem(clan, itemId, 1);
			if (item != null)
			{
				clans._book.ledger().share(clanId, item.getObjectId()); // a member's own piece: the clan may hand it out
				// It goes in at the enchant and with the augmentation it wore (FPC-484), unless it wears a second copy, which keeps the +N (ColdBot.keepEnchants).
				final Map<LivingGear.Slot, Integer> worn = LivingGear.decode(bot.getGear());
				if ((worn != null) && (worn.values().stream().filter(id -> id == itemId).count() == 1L))
				{
					applyState(item, bot.getEnchant(itemId), (bot.getAugWeapon() == itemId) ? bot.getAugId() : 0);
				}
			}
			return item != null;
		}
	}

	/**
	 * Gives a piece in a clan warehouse the enchant and augmentation of the bot's copy it stands for, saved at once (FPC-484).
	 * @param item the warehouse piece (null does nothing)
	 * @param enchant its enchant (0 for none)
	 * @param augmentId its augmentation id (0 for none; only a weapon takes one)
	 */
	static void applyState(Item item, int enchant, int augmentId)
	{
		if ((item == null) || item.isStackable() || ((enchant <= 0) && (augmentId == 0)))
		{
			return;
		}
		if (enchant > 0)
		{
			item.setEnchantLevel(enchant);
		}
		if ((augmentId != 0) && item.isWeapon() && !item.isAugmented())
		{
			item.setAugmentation(new Augmentation(augmentId));
		}
		item.updateDatabase(true);
	}

	/** @return the enchant and augmentation of a warehouse piece, as a bot's spare copy (FPC-484) */
	static BotSpares.Spare stateOf(Item item)
	{
		return new BotSpares.Spare(item.getId(), item.getEnchantLevel(), item.isAugmented() ? item.getAugmentation().getAugmentationId() : 0);
	}

	/**
	 * Crafting hook (ColdLife.gearTrip): a crafter in a living clan takes its clanmates' wishes before anyone else's.
	 * @param crafter the crafter
	 * @param wishes the wishes in the book's order
	 * @return the wishes, its clanmates' first, each part in the book's order
	 */
	public static List<GearOrders.Order> clanmatesFirst(ColdBot crafter, List<GearOrders.Order> wishes)
	{
		final Integer clanId = (ACTIVE == null) ? null : CLAN_OF.get(crafter.getId());
		if (clanId == null)
		{
			return wishes;
		}
		final List<GearOrders.Order> first = new ArrayList<>();
		final List<GearOrders.Order> rest = new ArrayList<>();
		for (GearOrders.Order wish : wishes)
		{
			(clanId.equals(CLAN_OF.get(wish.botId())) ? first : rest).add(wish);
		}
		first.addAll(rest);
		return first;
	}

	/** @return the living clan both bots are in, or 0 when they are not clanmates */
	public static int sharedClan(long botA, long botB)
	{
		final Integer a = (ACTIVE == null) ? null : CLAN_OF.get(botA);
		// A player's clan lends its warehouse materials to its crafters only while its leader lets the bots take from it (FPC-754).
		return ((a != null) && a.equals(CLAN_OF.get(botB)) && (LivingClans.isLivingClanId(a) || sharesGear(a))) ? a : 0;
	}

	/**
	 * Crafting hook (the manager's gearAccept): a clan crafter takes the materials of a clanmate's order from the clan warehouse.
	 * @param clanId the clan
	 * @param itemId the material
	 * @param count how many the craft needs
	 * @return how many it took (0 to count)
	 */
	public static long takeMaterials(int clanId, int itemId, long count)
	{
		final LivingClans clans = ACTIVE;
		final Clan clan = (clans == null) ? null : ClanTable.getInstance().getClan(clanId);
		if ((clan == null) || (count <= 0L))
		{
			return 0L;
		}
		synchronized (clans)
		{
			final Item held = clan.getWarehouse().getItemByItemId(itemId);
			final int take = (held == null) ? 0 : (int) Math.min(count, held.isStackable() ? held.getCount() : 1);
			return ((take > 0) && withdraw(clan, itemId, take)) ? take : 0L;
		}
	}

	/** Puts materials back in the clan warehouse (the order fell through). */
	public static void returnMaterials(int clanId, int itemId, long count)
	{
		final LivingClans clans = ACTIVE;
		final Clan clan = (clans == null) ? null : ClanTable.getInstance().getClan(clanId);
		if ((clan != null) && (count > 0L))
		{
			synchronized (clans)
			{
				deposit(clan, itemId, (int) Math.min(Integer.MAX_VALUE, count));
			}
		}
	}

	/**
	 * A member's tithe on income it was just credited: the percent a module set for its clan, else the rolled tithe of its living clan, or
	 * {@link ClanRules#PLAYER_CLAN_TITHE} for a real player's clan.
	 * @param bot the member
	 * @param income what it earned
	 * @param held the adena it holds
	 * @return the adena to take from it (0 for a bot in no clan); the caller takes it
	 */
	public long tithe(ColdBot bot, long income, long held)
	{
		if (bot.getClanId() == 0L)
		{
			return 0L;
		}
		final int clanId = (int) bot.getClanId();
		final ClanRules.Entry entry = _mgr._book.get(clanId);
		final Double override = ModuleClans.tithePercent(clanId); // a module's percent for this clan wins over the rolled or player tithe
		final Double leader = ((override == null) && (entry == null)) ? LivingClanDesk.tithePercent(clanId) : null; // a player clan leader's choice on the My Clan board (FPC-777)
		final double percent = (override != null) ? override : (entry != null) ? entry.roll().tithe() : (leader != null) ? leader : SETTINGS.playerClanTithe();
		final long paid = Math.min(ClanRules.tithe(income, percent, held), treasuryRoom(clanId));
		_mgr._pending.add(clanId, bot.getId(), bot.getName(), paid);
		if (paid > 0L)
		{
			ModuleClans.tithed(bot.getId(), bot.getName(), clanId, paid); // modules see each member's tithe before it joins the clan's waiting total
		}
		return Math.max(0L, paid);
	}

	/** @return the adena the clan warehouse can still take, counting the tithes waiting for it (the server caps a stack at MaxAdena) */
	private long treasuryRoom(int clanId)
	{
		final Clan clan = ClanTable.getInstance().getClan(clanId);
		if (clan == null)
		{
			return 0L;
		}
		final Item held = clan.getWarehouse().getItemByItemId(Inventory.ADENA_ID);
		return Math.max(0L, PlayerConfig.MAX_ADENA - ((held == null) ? 0L : held.getCount()) - _mgr._pending.waiting(clanId));
	}

	/**
	 * Puts items into the clan warehouse through the server's container code, saved at once (it works with nobody online). The row is
	 * written with the item's whole count, so a write the database refused is made good by the next save of the same stack.
	 * @return the count added (0 when the server took none)
	 */
	static int deposit(Clan clan, int itemId, int count)
	{
		final ItemTemplate template = ItemData.getInstance().getTemplate(itemId);
		if ((template != null) && !template.isStackable() && (count > 1))
		{
			// One at a time: the container makes a single piece of a non-stackable item when MultipleItemDrop is off.
			int added = 0;
			while ((added < count) && (depositItem(clan, itemId, 1) != null))
			{
				added++;
			}
			return added;
		}
		return (depositItem(clan, itemId, count) == null) ? 0 : count;
	}

	/**
	 * @return whether the item may go into a clan warehouse: not a shadow item (a player cannot put one there, Item.isDepositable). A cold
	 *         bot's bag holds item ids only, so the warehouse made a fresh shadow piece with its full time from a bot's shadow weapon (FPC-460).
	 *         Quest items the clan levels need (Alliance Manifesto, Seal of Aspiration) are not depositable for players either, but the clan's
	 *         level up reads them from the warehouse, so only shadow items are refused here.
	 */
	static boolean clanDepositable(int itemId)
	{
		final ItemTemplate template = ItemData.getInstance().getTemplate(itemId);
		return (template != null) && (template.getDuration() < 0);
	}

	/**
	 * As {@link #deposit}.
	 * @return the warehouse item the items went to (a new one for a piece of gear), or null when the server took none
	 */
	static Item depositItem(Clan clan, int itemId, int count)
	{
		if ((count <= 0) || !clanDepositable(itemId))
		{
			return null;
		}
		final Item item = clan.getWarehouse().addItem(ItemProcessType.TRANSFER, itemId, count, null, null);
		if (item == null)
		{
			LOGGER.warning("LivingPopulation: the warehouse of clan " + clan.getName() + " refused " + count + " of item " + itemId + ".");
			return null;
		}
		item.updateDatabase(true);
		return item;
	}

	/**
	 * Warehouse hook (SendWareHouseWithDrawList, SendWareHouseDepositList): an item a player moves out of or into a clan warehouse is
	 * no longer the clan's to hand out automatically. A piece keeps its object id through a withdrawal and a deposit, so without this a
	 * piece an officer took out and put back before the next pass would still carry the clan's mark (FPC-376).
	 */
	public static void playerMoved(ItemContainer warehouse, int objectId)
	{
		final LivingClans clans = ACTIVE;
		if ((clans != null) && (warehouse instanceof ClanWarehouse))
		{
			clans._book.ledger().unshare(warehouse.getOwnerId(), objectId);
		}
	}

	/** @return whether the clan warehouse held this one item (a piece of gear) and gave it up (saved at once) */
	static boolean withdrawObject(Clan clan, int objectId)
	{
		final Item held = clan.getWarehouse().getItemByObjectId(objectId);
		return (held != null) && !held.isStackable() && (clan.getWarehouse().destroyItem(ItemProcessType.TRANSFER, held, 1, null, null) != null);
	}
}
