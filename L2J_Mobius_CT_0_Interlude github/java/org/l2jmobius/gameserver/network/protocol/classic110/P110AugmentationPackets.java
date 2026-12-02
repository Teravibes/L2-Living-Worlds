package org.l2jmobius.gameserver.network.protocol.classic110;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.*;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Classic dialog layouts around the canonical native augmentation transactions. */
public final class P110AugmentationPackets
{
	private P110AugmentationPackets()
	{
	}

	public static ClientPacket request(int opcode)
	{
		return switch (opcode)
		{
			case 0x26 -> new RequestConfirmTargetItem();
			case 0x27 -> new RequestConfirmRefinerItem();
			case 0x28 -> new RequestConfirmGemStone();
			case 0x3E -> new RequestRefine();
			case 0x3F -> new RequestConfirmCancelItem();
			case 0x40 -> new RequestRefineCancel();
			default -> null;
		};
	}

	/** The matched client sends chdddQ for fee preview and final augmentation. */
	public static byte[] normalize(int opcode, byte[] body)
	{
		final int size = switch (opcode)
		{
			case 0x26, 0x3F, 0x40 -> 4;
			case 0x27 -> 8;
			case 0x28, 0x3E -> 20;
			default -> -1;
		};
		if (size < 0) return body;
		if (body.length != size) throw new IllegalArgumentException("Invalid Classic augmentation fields");
		if (size != 20) return body;
		final ByteBuffer input = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		final long count = input.getLong(12);
		if ((count <= 0) || (count > Integer.MAX_VALUE)) throw new IllegalArgumentException("Invalid Classic augmentation fee count");
		return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
			.putInt(input.getInt()).putInt(input.getInt()).putInt(input.getInt()).putInt((int) count).array();
	}

	private static void opcode(WritableBuffer buffer, int opcode)
	{
		buffer.writeByte(0xFE);
		buffer.writeShort(opcode);
	}

	private static Item item(GameClient client, int objectId)
	{
		final Item item = client.getPlayer() == null ? null : client.getPlayer().getInventory().getItemByObjectId(objectId);
		if ((item == null) || (item.getOwnerId() != client.getPlayer().getObjectId())) return null;
		return item;
	}

	public static boolean write(ServerPacket packet, GameClient client, WritableBuffer buffer)
	{
		switch (packet)
		{
			case ExShowVariationMakeWindow ignored -> opcode(buffer, 0x52);
			case ExShowVariationCancelWindow ignored -> opcode(buffer, 0x53);
			case ExPutItemResultForVariationMake preview ->
			{
				opcode(buffer, 0x54);
				buffer.writeInt(intValue(preview, "_itemObjId"));
				buffer.writeInt(intValue(preview, "_itemId"));
				buffer.writeInt(1);
			}
			case ExPutIntensiveResultForVariationMake preview ->
			{
				opcode(buffer, 0x55);
				buffer.writeInt(intValue(preview, "_refinerItemObjId"));
				buffer.writeInt(intValue(preview, "_lifestoneItemId"));
				buffer.writeInt(intValue(preview, "_gemstoneItemId"));
				buffer.writeLong(intValue(preview, "_gemstoneCount"));
				buffer.writeInt(1);
			}
			case ExPutCommissionResultForVariationMake preview ->
			{
				final int objectId = intValue(preview, "_gemstoneObjId");
				final Item gemstone = item(client, objectId);
				final int count = intValue(preview, "_gemstoneCount");
				final boolean valid = (gemstone != null) && (gemstone.getItemLocation() == org.l2jmobius.gameserver.model.item.enums.ItemLocation.INVENTORY) && (count > 0) && (gemstone.getCount() >= count);
				opcode(buffer, 0x56);
				buffer.writeInt(objectId);
				buffer.writeInt(valid ? gemstone.getId() : 0);
				buffer.writeLong(valid ? count : 0);
				buffer.writeLong(0);
				buffer.writeInt(valid ? 1 : 0);
			}
			case ExVariationResult result ->
			{
				opcode(buffer, 0x57);
				buffer.writeInt(intValue(result, "_stat12"));
				buffer.writeInt(intValue(result, "_stat34"));
				buffer.writeInt(intValue(result, "_unk3"));
			}
			case ExPutItemResultForVariationCancel preview ->
			{
				final int objectId = intValue(preview, "_itemObjId");
				final Item target = item(client, objectId);
				final boolean valid = (target != null) && target.isAugmented()
					&& ((target.getItemLocation() == org.l2jmobius.gameserver.model.item.enums.ItemLocation.INVENTORY)
						|| (target.getItemLocation() == org.l2jmobius.gameserver.model.item.enums.ItemLocation.PAPERDOLL));
				final int augmentation = valid ? target.getAugmentation().getAugmentationId() : 0;
				opcode(buffer, 0x58);
				buffer.writeInt(objectId);
				buffer.writeInt(valid ? target.getId() : 0);
				buffer.writeInt(augmentation & 0xFFFF);
				buffer.writeInt(augmentation >>> 16);
				buffer.writeLong(valid ? intValue(preview, "_price") : 0);
				buffer.writeInt(valid ? 1 : 0);
			}
			case ExVariationCancelResult result ->
			{
				opcode(buffer, 0x59);
				buffer.writeInt(intValue(result, "_result"));
			}
			default -> { return false; }
		}
		return true;
	}
}
