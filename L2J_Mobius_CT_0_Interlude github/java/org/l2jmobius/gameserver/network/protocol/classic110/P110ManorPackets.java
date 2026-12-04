package org.l2jmobius.gameserver.network.protocol.classic110;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;
import static org.l2jmobius.gameserver.network.protocol.classic110.P110GameplayPackets.opcode;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.siege.manor.CropProcure;
import org.l2jmobius.gameserver.model.siege.manor.Seed;
import org.l2jmobius.gameserver.model.siege.manor.SeedProduction;
import org.l2jmobius.gameserver.managers.CastleManorManager;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Castle manor windows and requests: Classic widens counts and prices to 64 bits over the unchanged native manor. */
public final class P110ManorPackets
{
	private P110ManorPackets()
	{
	}

	@SuppressWarnings("unchecked")
	public static boolean write(ServerPacket packet, GameClient client, WritableBuffer b)
	{
		switch (packet)
		{
			case ExShowSeedInfo seeds ->
			{
				opcode(b, 0xFE23);
				b.writeByte(boolValue(seeds, "_hideButtons"));
				b.writeInt(intValue(seeds, "_manorId"));
				b.writeInt(0);
				final List<SeedProduction> list = (List<SeedProduction>) value(seeds, "_seeds");
				if (list == null)
				{
					b.writeInt(0);
					return true;
				}
				b.writeInt(list.size());
				for (SeedProduction seed : list)
				{
					b.writeInt(seed.getId());
					b.writeLong(seed.getAmount());
					b.writeLong(seed.getStartAmount());
					b.writeLong(seed.getPrice());
					rewards(b, CastleManorManager.getInstance().getSeed(seed.getId()));
				}
			}
			case ExShowCropInfo crops ->
			{
				opcode(b, 0xFE24);
				b.writeByte(boolValue(crops, "_hideButtons"));
				b.writeInt(intValue(crops, "_manorId"));
				b.writeInt(0);
				final List<CropProcure> list = (List<CropProcure>) value(crops, "_crops");
				if (list == null)
				{
					b.writeInt(0);
					return true;
				}
				b.writeInt(list.size());
				for (CropProcure crop : list)
				{
					b.writeInt(crop.getId());
					b.writeLong(crop.getAmount());
					b.writeLong(crop.getStartAmount());
					b.writeLong(crop.getPrice());
					b.writeByte(crop.getReward());
					rewards(b, CastleManorManager.getInstance().getSeedByCrop(crop.getId()));
				}
			}
			case ExShowManorDefaultInfo info ->
			{
				opcode(b, 0xFE25);
				b.writeByte(boolValue(info, "_hideButtons"));
				final List<Seed> crops = (List<Seed>) value(info, "_crops");
				b.writeInt(crops.size());
				for (Seed crop : crops)
				{
					b.writeInt(crop.getCropId());
					b.writeInt(crop.getLevel());
					b.writeInt(crop.getSeedReferencePrice());
					b.writeInt(crop.getCropReferencePrice());
					b.writeByte(1);
					b.writeInt(crop.getReward(1));
					b.writeByte(1);
					b.writeInt(crop.getReward(2));
				}
			}
			case ExShowSeedSetting setting ->
			{
				opcode(b, 0xFE26);
				final Map<Integer, SeedProduction> current = (Map<Integer, SeedProduction>) value(setting, "_current");
				final Map<Integer, SeedProduction> next = (Map<Integer, SeedProduction>) value(setting, "_next");
				final java.util.Set<Seed> seeds = (java.util.Set<Seed>) value(setting, "_seeds");
				b.writeInt(intValue(setting, "_manorId"));
				b.writeInt(seeds.size());
				for (Seed s : seeds)
				{
					b.writeInt(s.getSeedId());
					b.writeInt(s.getLevel());
					b.writeByte(1);
					b.writeInt(s.getReward(1));
					b.writeByte(1);
					b.writeInt(s.getReward(2));
					b.writeInt(s.getSeedLimit());
					b.writeInt(s.getSeedReferencePrice());
					b.writeInt(s.getSeedMinPrice());
					b.writeInt(s.getSeedMaxPrice());
					seedPeriod(b, current.get(s.getSeedId()));
					seedPeriod(b, next.get(s.getSeedId()));
				}
			}
			case ExShowCropSetting setting ->
			{
				opcode(b, 0xFE2B);
				final Map<Integer, CropProcure> current = (Map<Integer, CropProcure>) value(setting, "_current");
				final Map<Integer, CropProcure> next = (Map<Integer, CropProcure>) value(setting, "_next");
				final java.util.Set<Seed> seeds = (java.util.Set<Seed>) value(setting, "_seeds");
				b.writeInt(intValue(setting, "_manorId"));
				b.writeInt(seeds.size());
				for (Seed s : seeds)
				{
					b.writeInt(s.getCropId());
					b.writeInt(s.getLevel());
					b.writeByte(1);
					b.writeInt(s.getReward(1));
					b.writeByte(1);
					b.writeInt(s.getReward(2));
					b.writeInt(s.getCropLimit());
					b.writeInt(0);
					b.writeInt(s.getCropMinPrice());
					b.writeInt(s.getCropMaxPrice());
					cropPeriod(b, current.get(s.getCropId()));
					cropPeriod(b, next.get(s.getCropId()));
				}
			}
			case ExShowSellCropList sell ->
			{
				opcode(b, 0xFE2C);
				final Map<Integer, Item> items = (Map<Integer, Item>) value(sell, "_cropsItems");
				final Map<Integer, CropProcure> castleCrops = (Map<Integer, CropProcure>) value(sell, "_castleCrops");
				final int manorId = intValue(sell, "_manorId");
				b.writeInt(manorId);
				b.writeInt(items.size());
				for (Item item : items.values())
				{
					final Seed seed = CastleManorManager.getInstance().getSeedByCrop(item.getId());
					b.writeInt(item.getObjectId());
					b.writeInt(item.getId());
					b.writeInt(seed.getLevel());
					b.writeByte(1);
					b.writeInt(seed.getReward(1));
					b.writeByte(1);
					b.writeInt(seed.getReward(2));
					final CropProcure crop = castleCrops.get(item.getId());
					if (crop != null)
					{
						b.writeInt(manorId);
						b.writeLong(crop.getAmount());
						b.writeLong(crop.getPrice());
						b.writeByte(crop.getReward());
					}
					else
					{
						b.writeInt(0xFFFFFFFF);
						b.writeLong(0);
						b.writeLong(0);
						b.writeByte(0);
					}
					b.writeLong(item.getCount());
				}
			}
			case ExShowProcureCropDetail detail ->
			{
				opcode(b, 0xFE79);
				final Map<Integer, CropProcure> castleCrops = (Map<Integer, CropProcure>) value(detail, "_castleCrops");
				b.writeInt(intValue(detail, "_cropId"));
				b.writeInt(castleCrops.size());
				for (Map.Entry<Integer, CropProcure> entry : castleCrops.entrySet())
				{
					b.writeInt(entry.getKey());
					b.writeLong(entry.getValue().getAmount());
					b.writeLong(entry.getValue().getPrice());
					b.writeByte(entry.getValue().getReward());
				}
			}
			case BuyListSeed buy ->
			{
				b.writeByte(0xE9);
				b.writeLong(intValue(buy, "_money"));
				b.writeInt(0); // shortcut: Zaken's unknown field, native Interlude has no equivalent; zero is its value for manor lists.
				b.writeInt(intValue(buy, "_manorId"));
				final List<SeedProduction> list = (List<SeedProduction>) value(buy, "_list");
				b.writeShort(list.size());
				for (SeedProduction s : list)
				{
					b.writeByte(0);
					b.writeInt(s.getId());
					b.writeInt(s.getId());
					b.writeByte(0xFF);
					b.writeLong(s.getAmount());
					b.writeByte(5);
					b.writeByte(0);
					b.writeShort(0);
					b.writeLong(0);
					b.writeShort(0);
					b.writeInt(-1);
					b.writeInt(-9999);
					b.writeByte(1);
					b.writeLong(s.getPrice());
				}
			}
			case SellListProcure sell ->
			{
				b.writeByte(0xEF);
				b.writeLong(intValue(sell, "_money"));
				b.writeInt(0);
				final Map<Item, Integer> list = (Map<Item, Integer>) value(sell, "_sellList");
				b.writeShort(list.size());
				for (Map.Entry<Item, Integer> entry : list.entrySet())
				{
					final Item item = entry.getKey();
					b.writeShort(item.getTemplate().getType1());
					b.writeInt(item.getObjectId());
					b.writeInt(item.getDisplayId());
					b.writeLong(entry.getValue());
					b.writeShort(item.getTemplate().getType2());
					b.writeShort(0);
					b.writeLong(0);
				}
			}
			default ->
			{
				return false;
			}
		}
		return true;
	}

	private static void rewards(WritableBuffer b, Seed seed)
	{
		b.writeInt(seed == null ? 0 : seed.getLevel());
		b.writeByte(1);
		b.writeInt(seed == null ? 0 : seed.getReward(1));
		b.writeByte(1);
		b.writeInt(seed == null ? 0 : seed.getReward(2));
	}

	private static void seedPeriod(WritableBuffer b, SeedProduction sp)
	{
		b.writeLong(sp == null ? 0 : sp.getStartAmount());
		b.writeLong(sp == null ? 0 : sp.getPrice());
	}

	private static void cropPeriod(WritableBuffer b, CropProcure cp)
	{
		b.writeLong(cp == null ? 0 : cp.getStartAmount());
		b.writeLong(cp == null ? 0 : cp.getPrice());
		b.writeByte(cp == null ? 0 : cp.getReward());
	}

	/**
	 * Classic requests to native bodies. D0:02 procure crops (int objectId, int itemId, int manorId, long count), D0:03 set seed
	 * (int manor, count, {int id, long sales, long price}), D0:04 set crop (same plus byte type), C5 buy seed (int manor, count, {int id, long count}).
	 * Returns the body unchanged for other opcodes. Any malformed length or out-of-int64-to-int range throws, which rejects the packet.
	 */
	public static byte[] normalize(int opcode, boolean extended, byte[] body)
	{
		final int rowIn;
		final int head;
		if (!extended && (opcode == 0xC5))
		{
			head = 8;
			rowIn = 12;
		}
		else if (extended && (opcode == 0x2))
		{
			head = 4;
			rowIn = 20;
		}
		else if (extended && (opcode == 0x3))
		{
			head = 8;
			rowIn = 20;
		}
		else if (extended && (opcode == 0x4))
		{
			head = 8;
			rowIn = 21;
		}
		else
		{
			return body;
		}
		final ByteBuffer in = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		if (body.length < head)
		{
			throw new IllegalArgumentException("Short manor request");
		}
		final int manorId = head == 8 ? in.getInt() : 0;
		final int count = in.getInt();
		if ((count < 1) || (count > PlayerConfig.MAX_ITEM_IN_PACKET) || ((long) count * rowIn != in.remaining()))
		{
			throw new IllegalArgumentException("Invalid manor row count");
		}
		final int rowOut = rowIn - (opcode == 0xC5 ? 4 : opcode == 0x2 ? 4 : 8);
		final ByteBuffer out = ByteBuffer.allocate(head + (count * rowOut)).order(ByteOrder.LITTLE_ENDIAN);
		if (head == 8)
		{
			out.putInt(manorId);
		}
		out.putInt(count);
		for (int i = 0; i < count; i++)
		{
			if (extended && (opcode == 0x2))
			{
				out.putInt(in.getInt()).putInt(in.getInt()).putInt(in.getInt()).putInt(Math.toIntExact(in.getLong()));
			}
			else
			{
				out.putInt(in.getInt()).putInt(Math.toIntExact(in.getLong()));
				if (opcode != 0xC5)
				{
					out.putInt(Math.toIntExact(in.getLong()));
					if (opcode == 0x4)
					{
						out.put(in.get());
					}
				}
			}
		}
		return out.array();
	}
}
