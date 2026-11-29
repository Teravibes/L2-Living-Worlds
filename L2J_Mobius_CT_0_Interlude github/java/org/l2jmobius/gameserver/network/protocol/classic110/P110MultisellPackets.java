package org.l2jmobius.gameserver.network.protocol.classic110;

import static org.l2jmobius.gameserver.data.xml.MultisellData.PAGE_SIZE;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.multisell.Entry;
import org.l2jmobius.gameserver.model.multisell.Ingredient;
import org.l2jmobius.gameserver.model.multisell.ItemInfo;
import org.l2jmobius.gameserver.model.multisell.ListContainer;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.serverpackets.MultiSellList;

/** Classic framing around the native, server-authoritative multisell exchange. */
public final class P110MultisellPackets
{
	private P110MultisellPackets() { }

	public static byte[] choice(byte[] body)
	{
		// Some interface builds append two empty ensoul option counts.
		if ((body.length != 42) && (body.length != 44)) throw new IllegalArgumentException("Invalid multisell choice size");
		final ByteBuffer in = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		final int list = in.getInt();
		final int entry = in.getInt();
		final int count = Math.toIntExact(in.getLong());
		if (count <= 0) throw new IllegalArgumentException("Invalid multisell quantity");
		in.getShort(); in.getInt(); in.getInt(); // Display-only enchant and augment echo; native prepared entry is authoritative.
		while (in.hasRemaining()) if (in.get() != 0) throw new IllegalArgumentException("Unsupported multisell element/ensoul metadata");
		return ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(list).putInt(entry).putInt(count).array();
	}

	public static void list(MultiSellList packet, WritableBuffer out)
	{
		final ListContainer list = (ListContainer) P110Fields.value(packet, "_list");
		final int index = P110Fields.intValue(packet, "_index");
		final int size = P110Fields.intValue(packet, "_size");
		out.writeByte(0xD0); out.writeByte(0); out.writeInt(list.getListId()); out.writeByte(0);
		out.writeInt(1 + (index / PAGE_SIZE)); out.writeInt(P110Fields.boolValue(packet, "_finished"));
		out.writeInt(PAGE_SIZE); out.writeInt(size); out.writeByte(0); out.writeByte(0); out.writeInt(32);
		// Do not advance MultiSellList's native mutable cursor while serializing a Classic recipient.
		for (int i = index; i < index + size; i++)
		{
			final Entry entry = list.getEntries().get(i);
			ItemInfo info = null;
			for (Ingredient ingredient : entry.getIngredients()) if (ingredient.getItemInfo() != null) { info = ingredient.getItemInfo(); break; }
			if (info == null) for (Ingredient product : entry.getProducts()) if (product.getItemInfo() != null) { info = product.getItemInfo(); break; }
			out.writeInt(entry.getEntryId()); // Never replace native prepared IDs with donor row ordinals.
			out.writeByte(entry.isStackable()); out.writeShort(info == null ? 0 : info.getEnchantLevel());
			options(out, info); out.writeShort(entry.getProducts().size()); out.writeShort(entry.getIngredients().size());
			for (Ingredient product : entry.getProducts()) item(out, product, true);
			for (Ingredient ingredient : entry.getIngredients()) item(out, ingredient, false);
		}
	}

	private static void item(WritableBuffer out, Ingredient ingredient, boolean product)
	{
		final var template = ingredient.getTemplate();
		out.writeInt(template == null ? ingredient.getItemId() : template.getDisplayId());
		if (product) out.writeLong(template == null ? 0 : template.getBodyPart().getMask());
		out.writeShort(template == null ? 65535 : template.getType2());
		out.writeLong(ingredient.getItemCount()); out.writeShort(ingredient.getEnchantLevel());
		if (product) out.writeInt(100); // Native CT0 multisell has no chance exchange system.
		options(out, ingredient.getItemInfo());
	}

	private static void options(WritableBuffer out, ItemInfo info)
	{
		final int augmentation = info == null ? 0 : info.getAugmentId();
		out.writeInt(augmentation & 0xFFFF); out.writeInt(augmentation >>> 16);
		for (int i = 0; i < 8; i++) out.writeShort(0); // CT0 has no elemental attributes.
		out.writeByte(0); out.writeByte(0);
	}

	/** Called only after the native exchange has succeeded, never for a refusal or invalid request. */
	public static void completed(Player player, Entry entry)
	{
		if ((player.getClient() == null) || (player.getClient().getProtocolProfile() != ProtocolProfile.CLASSIC_110)) return;
		for (Ingredient product : entry.getProducts())
		{
			if (product.getItemId() <= 0) continue;
			final var item = player.getInventory().getItemByItemId(product.getItemId());
			if (item == null) continue;
			final int count = item.getCount();
			player.sendPacket(new P110ServerPacket()
			{
				@Override public void writeImpl(GameClient client, WritableBuffer out)
				{
					out.writeByte(0xFE); out.writeShort(0x182); out.writeByte(1); out.writeInt(0); out.writeInt(count);
				}
			});
		}
	}
}
