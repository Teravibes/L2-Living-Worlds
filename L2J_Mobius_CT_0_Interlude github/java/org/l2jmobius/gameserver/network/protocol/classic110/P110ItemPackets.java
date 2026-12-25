package org.l2jmobius.gameserver.network.protocol.classic110;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerStoreItem;
import org.l2jmobius.gameserver.model.buylist.Product;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.holders.ItemInfo;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.holders.TradeItem;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Inventory, ground items and shop rows using the donor's masked item representation. */
final class P110ItemPackets
{
	private P110ItemPackets()
	{
	}

	@SuppressWarnings("unchecked")
	static void list(ItemList packet, WritableBuffer buffer) throws Exception
	{
		final List<Item> items = List.copyOf((Collection<Item>) value(packet, "_items")).stream().filter(item -> !item.isQuestItem()).toList();
		buffer.writeByte(0x11);
		buffer.writeShort(boolValue(packet, "_showWindow"));
		buffer.writeShort(items.size());
		for (Item item : items)
		{
			writeItem(new ItemInfo(item), buffer);
		}
		buffer.writeShort(0); // No native inventory block.
	}

	@SuppressWarnings("unchecked")
	static P110ServerPacket questList(ItemList packet)
	{
		final List<ItemInfo> items = List.copyOf((Collection<Item>) value(packet, "_items")).stream()
			.filter(Item::isQuestItem).map(ItemInfo::new).toList();
		return new P110ServerPacket()
		{
			@Override
			public void writeImpl(GameClient client, WritableBuffer buffer)
			{
				buffer.writeByte(0xFE);
				buffer.writeShort(0xC7);
				buffer.writeShort(items.size());
				for (ItemInfo item : items)
				{
					writeItem(item, buffer);
				}
				buffer.writeShort(0); // No native inventory block.
			}
		};
	}

	static void update(InventoryUpdate packet, WritableBuffer buffer)
	{
		final Map<Integer, ItemInfo> items = packet.getItemEntries();
		buffer.writeByte(0x21);
		synchronized (items)
		{
			buffer.writeShort(items.size());
			for (ItemInfo item : items.values())
			{
				buffer.writeShort(item.getChange());
				writeItem(item, buffer);
			}
			// Match the native lifecycle of the reusable pending inventory update.
			items.clear();
		}
	}

	static void writeItem(ItemInfo item, WritableBuffer buffer)
	{
		writeItem(buffer, item.getItem(), item.getObjectId(), item.getCount(), item.getLocation(), item.getEquipped(),
			item.getEnchant(), item.getCustomType1(), item.getCustomType2(), item.getMana(), item.getTime(), true, item.getAugmentationBonus(),
			item.getRunes(false), item.getRunes(true));
	}

	static void writeItem(org.l2jmobius.gameserver.model.item.WarehouseItem item, WritableBuffer buffer)
	{
		writeItem(buffer, item.getItem(), item.getObjectId(), item.getCount(), item.getLocationSlot(), 0,
			item.getEnchantLevel(), item.getCustomType1(), item.getCustomType2(), item.getMana(), item.getTime(), true, item.getAugmentationId(),
			item.getRunes(false), item.getRunes(true));
	}

	private static void writeItem(WritableBuffer buffer, ItemTemplate item, int objectId, long count, int location,
		int equipped, int enchant, int customType1, int customType2, int mana, int time, boolean available, int augmentation,
		List<Integer> runes, List<Integer> specialRunes)
	{
		writeItem(buffer, item.getDisplayId(), item.getType2(), item.getBodyPart().getMask(), item.isQuestItem(),
			objectId, count, location, equipped, enchant, customType1, customType2, mana, time, available, augmentation,
			runes, specialRunes);
	}

	private static void writeItem(WritableBuffer buffer, int itemId, int type, int body, boolean quest,
		int objectId, long count, int location, int equipped, int enchant, int customType1, int customType2,
		int mana, int time, boolean available, int augmentation, List<Integer> runes, List<Integer> specialRunes)
	{
		final boolean hasRunes = !runes.isEmpty() || !specialRunes.isEmpty();
		buffer.writeByte((augmentation != 0 ? 1 : 0) | (hasRunes ? 0x80 : 0));
		buffer.writeInt(objectId);
		buffer.writeInt(itemId);
		buffer.writeByte(quest || (equipped == 1) ? 0xFF : location);
		buffer.writeLong(count);
		buffer.writeByte(type);
		buffer.writeByte(customType1);
		buffer.writeShort(equipped);
		buffer.writeLong(body);
		buffer.writeByte(enchant);
		buffer.writeByte(customType2);
		buffer.writeInt(mana);
		buffer.writeInt(time > 0 ? time : -9999);
		buffer.writeByte(available);
		if (augmentation != 0)
		{
			// Classic retains the native legacy option IDs as separate unsigned words.
			buffer.writeInt(augmentation & 0xFFFF);
			buffer.writeInt(augmentation >>> 16);
		}
		if (hasRunes)
		{
			writeRunes(buffer, runes);
			writeRunes(buffer, specialRunes);
		}
	}
	
	/** A counted list of rune ability ids, the last part of an item block (mask 0x80). */
	static void writeRunes(WritableBuffer buffer, List<Integer> runes)
	{
		buffer.writeByte(runes.size());
		for (int ability : runes)
		{
			buffer.writeInt(ability);
		}
	}

	static void ground(ServerPacket packet, boolean dropped, WritableBuffer buffer) throws Exception
	{
		final Item item = (Item) value(packet, "_item");
		buffer.writeByte(dropped ? 0x16 : 0x05);
		if (dropped)
		{
			buffer.writeInt(intValue(packet, "_objectId"));
		}
		buffer.writeInt(item.getObjectId());
		buffer.writeInt(item.getDisplayId());
		buffer.writeInt(item.getX());
		buffer.writeInt(item.getY());
		buffer.writeInt(item.getZ());
		if (dropped)
		{
			buffer.writeByte(item.isStackable());
		}
		else
		{
			buffer.writeInt(item.isStackable());
		}
		buffer.writeLong(item.getCount());
		if (dropped)
		{
			buffer.writeByte(0);
		}
		else
		{
			buffer.writeInt(0);
		}
		buffer.writeByte(item.getEnchantLevel());
		buffer.writeByte(item.isAugmented());
		buffer.writeByte(0);
	}

	@SuppressWarnings("unchecked")
	static void buy(BuyList packet, GameClient client, WritableBuffer buffer) throws Exception
	{
		final Collection<Product> products = (Collection<Product>) value(packet, "_list");
		final List<Product> stock = products.stream().filter(product -> (product.getCount() > 0) || !product.hasLimitedStock()).toList();
		final double tax = doubleValue(packet, "_taxRate");
		P110GameplayPackets.opcode(buffer, 0xFEB8);
		buffer.writeInt(0); // Buy pane.
		buffer.writeLong(intValue(packet, "_money"));
		buffer.writeInt(intValue(packet, "_listId"));
		buffer.writeInt(inventorySlots(client));
		buffer.writeShort(stock.size());
		for (Product product : stock)
		{
			final ItemTemplate item = product.getItem();
			writeItem(buffer, item, 0, product.getCount(), 0, 0, 0, item.getType1(), item.getType2(), -1, -9999, true, 0, List.of(), List.of());
			final int id = product.getItemId();
			final double price = (id >= 3960) && (id <= 4026) ? product.getPrice() * (double) RatesConfig.RATE_SIEGE_GUARDS_PRICE : product.getPrice();
			buffer.writeLong((int) (price * (1 + tax)));
		}
	}

	@SuppressWarnings("unchecked")
	static void sell(SellList packet, GameClient client, WritableBuffer buffer) throws Exception
	{
		sell(packet, client, buffer, false);
	}

	@SuppressWarnings("unchecked")
	static void sell(SellList packet, GameClient client, WritableBuffer buffer, boolean done) throws Exception
	{
		final List<Item> items = (List<Item>) value(packet, "_items");
		P110GameplayPackets.opcode(buffer, 0xFEB8);
		buffer.writeInt(1); // Sell pane.
		buffer.writeInt(inventorySlots(client));
		buffer.writeShort(items.size());
		for (Item item : items)
		{
			writeItem(new ItemInfo(item), buffer);
			buffer.writeLong(org.l2jmobius.gameserver.config.custom.MerchantZeroSellPriceConfig.MERCHANT_ZERO_SELL_PRICE ? 0 : item.getReferencePrice() / 2);
		}
		buffer.writeShort(0); // CT0 has no merchant refund list.
		buffer.writeByte(done);
	}

	private static int inventorySlots(GameClient client)
	{
		final Player player = client.getPlayer();
		return player == null ? 0 : player.getInventory().getNonQuestSize();
	}

	static void privateSell(PrivateStoreListSell packet, WritableBuffer buffer) throws Exception
	{
		final Player seller = (Player) value(packet, "_seller");
		final Player viewer = (Player) value(packet, "_player");
		if (seller.isSellingBuffs())
		{
			throw new IllegalArgumentException("The native buff store must open through an HTML packet");
		}
		final var store = seller.getSellList();
		final List<TradeItem> items = List.copyOf(store.getItems());
		writePrivateSellHeader(buffer, seller.getObjectId(), store.isPackaged(), viewer.getAdena(), items.size());
		for (TradeItem item : items)
		{
			writeItem(new ItemInfo(item), buffer);
			buffer.writeLong(item.getPrice());
			buffer.writeLong(item.getItem().getReferencePrice() * 2L);
		}
	}

	@SuppressWarnings("unchecked")
	static void manageSell(PrivateStoreManageListSell packet, WritableBuffer buffer)
	{
		buffer.writeByte(0xA0);
		buffer.writeInt(intValue(packet, "_objId"));
		buffer.writeInt(boolValue(packet, "_packageSale"));
		buffer.writeLong(intValue(packet, "_playerAdena"));
		final List<TradeItem> available = List.copyOf((Collection<TradeItem>) value(packet, "_itemList"));
		buffer.writeInt(available.size());
		for (TradeItem item : available)
		{
			writeItem(new ItemInfo(item), buffer);
			buffer.writeLong((long) item.getItem().getReferencePrice() * 2);
		}
		final List<TradeItem> listed = List.copyOf((Collection<TradeItem>) value(packet, "_sellList"));
		buffer.writeInt(listed.size());
		for (TradeItem item : listed)
		{
			writeItem(new ItemInfo(item), buffer);
			buffer.writeLong(item.getPrice());
			buffer.writeLong((long) item.getItem().getReferencePrice() * 2);
		}
	}

	@SuppressWarnings("unchecked")
	static void manageBuy(PrivateStoreManageListBuy packet, WritableBuffer buffer)
	{
		buffer.writeByte(0xBD);
		buffer.writeInt(intValue(packet, "_objId"));
		buffer.writeLong(intValue(packet, "_playerAdena"));
		final List<Item> available = List.copyOf((Collection<Item>) value(packet, "_itemList"));
		buffer.writeInt(available.size());
		for (Item item : available)
		{
			writeItem(new ItemInfo(item), buffer);
			buffer.writeLong((long) item.getTemplate().getReferencePrice() * 2);
		}
		final List<TradeItem> listed = List.copyOf((Collection<TradeItem>) value(packet, "_buyList"));
		buffer.writeInt(listed.size());
		for (TradeItem item : listed)
		{
			writeItem(new ItemInfo(item), buffer);
			buffer.writeLong(item.getPrice());
			buffer.writeLong((long) item.getItem().getReferencePrice() * 2);
			buffer.writeLong(item.getCount());
		}
	}

	@SuppressWarnings("unchecked")
	static void privateBuy(PrivateStoreListBuy packet, WritableBuffer buffer) throws Exception
	{
		final List<TradeItem> items = List.copyOf((Collection<TradeItem>) value(packet, "_items"));
		writePrivateBuyHeader(buffer, intValue(packet, "_objId"), intValue(packet, "_playerAdena"), items.size());
		int slot = 0;
		for (TradeItem item : items)
		{
			writeItem(new ItemInfo(item), buffer);
			writePrivateBuyPrice(buffer, ++slot, item.getPrice(), item.getItem().getReferencePrice(), item.getStoreCount());
		}
	}

	@SuppressWarnings("unchecked")
	static void fakeSell(FakePlayerStoreListSell packet, WritableBuffer buffer) throws Exception
	{
		final List<FakePlayerStoreItem> items = List.copyOf((Collection<FakePlayerStoreItem>) value(packet, "_items"));
		writePrivateSellHeader(buffer, intValue(packet, "_objectId"), boolValue(packet, "_packaged"), intValue(packet, "_playerAdena"), items.size());
		for (FakePlayerStoreItem entry : items)
		{
			final ItemTemplate item = entry.getItem();
			writeItem(buffer, item, entry.getObjectId(), entry.getCount(), 0, 0, entry.getEnchant(), 0, 0, -1, -9999, true, 0, List.of(), List.of());
			buffer.writeLong(entry.getPrice());
			buffer.writeLong(item.getReferencePrice() * 2L);
		}
	}

	@SuppressWarnings("unchecked")
	static void fakeBuy(FakePlayerStoreListBuy packet, WritableBuffer buffer) throws Exception
	{
		final List<Object> rows = (List<Object>) value(packet, "_rows");
		writePrivateBuyHeader(buffer, intValue(packet, "_objectId"), intValue(packet, "_playerAdena"), rows.size());
		int slot = 0;
		for (Object row : rows)
		{
			final int count = intValue(row, "sellable");
			final int type = intValue(row, "type2");
			writeItem(buffer, intValue(row, "itemId"), type, intValue(row, "bodyMask"), type == ItemTemplate.TYPE2_QUEST,
				intValue(row, "itemObjectId"), count, 0, 0, intValue(row, "enchant"), 0, 0, -1, -9999, count > 0, 0, List.of(), List.of());
			writePrivateBuyPrice(buffer, ++slot, intValue(row, "price"), intValue(row, "referencePrice"), intValue(row, "wanted"));
		}
	}

	private static void writePrivateSellHeader(WritableBuffer buffer, int objectId, boolean packaged, long adena, int size)
	{
		buffer.writeByte(0xA1);
		buffer.writeInt(objectId);
		buffer.writeInt(packaged);
		buffer.writeLong(adena);
		buffer.writeInt(0);
		buffer.writeInt(size);
	}

	private static void writePrivateBuyHeader(WritableBuffer buffer, int objectId, long adena, int size)
	{
		buffer.writeByte(0xBE);
		buffer.writeInt(objectId);
		buffer.writeLong(adena);
		buffer.writeInt(0);
		buffer.writeInt(size);
	}

	private static void writePrivateBuyPrice(WritableBuffer buffer, int slot, long price, long referencePrice, long count)
	{
		buffer.writeInt(slot);
		buffer.writeLong(price);
		buffer.writeLong(referencePrice * 2);
		buffer.writeLong(count);
	}
}
