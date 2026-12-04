package org.l2jmobius.gameserver.network;

import static org.l2jmobius.gameserver.network.InterludeWireFixtures.allocate;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.field;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.managers.CastleManorManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.siege.manor.CropProcure;
import org.l2jmobius.gameserver.model.siege.manor.Seed;
import org.l2jmobius.gameserver.model.siege.manor.SeedProduction;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Manor windows (exact Classic bytes, unchanged Interlude bytes) and the four Classic manor requests. */
public final class P110ManorTest
{
	private static int checks;

	/** Little-endian byte builder for expected frames. */
	private static final class W
	{
		final ByteBuffer b = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN);
		W b(int v) { b.put((byte) v); return this; }
		W h(int v) { b.putShort((short) v); return this; }
		W i(int v) { b.putInt(v); return this; }
		W l(long v) { b.putLong(v); return this; }
		String hex() { return HexFormat.of().formatHex(java.util.Arrays.copyOf(b.array(), b.position())); }
		byte[] bytes() { return java.util.Arrays.copyOf(b.array(), b.position()); }
	}

	private static void verify(boolean ok, String message)
	{
		checks++;
		if (!ok)
		{
			throw new AssertionError(message);
		}
	}

	private static Seed seed() throws Exception
	{
		final Seed s = (Seed) allocate(Seed.class);
		field(s, "_seedId", 200);
		field(s, "_cropId", 100);
		field(s, "_level", 7);
		field(s, "_reward1", 300);
		field(s, "_reward2", 400);
		field(s, "_limitSeeds", 1000);
		field(s, "_limitCrops", 2000);
		field(s, "_seedReferencePrice", 110);
		field(s, "_cropReferencePrice", 220);
		return s;
	}

	private static void classic(ServerPacket packet, String expected) throws Exception
	{
		final var client = InterludeWireFixtures.client();
		client.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
		P110GameplayWireTest.assertWire(packet, expected, client);
		checks++;
	}

	private static void interlude(ServerPacket packet, String expected) throws Exception
	{
		final byte[] frame = InterludeWireFixtures.wire(packet, InterludeWireFixtures.client(), false);
		verify(HexFormat.of().formatHex(frame, 2, frame.length).equals(expected), packet.getClass().getSimpleName() + " Interlude bytes changed");
	}

	@SuppressWarnings("unchecked")
	private static void windows() throws Exception
	{
		final Seed s = seed();
		final var seeds = (Map<Integer, Seed>) P110Fields.value(CastleManorManager.getInstance(), "_seeds");
		seeds.put(200, s);
		final SeedProduction sp = new SeedProduction(200, 50, 70, 60);
		final CropProcure cp = new CropProcure(100, 5, 2, 6, 8);

		// ExShowSeedInfo
		final var seedInfo = (ExShowSeedInfo) allocate(ExShowSeedInfo.class);
		field(seedInfo, "_manorId", 3);
		field(seedInfo, "_hideButtons", true);
		field(seedInfo, "_seeds", List.of(sp));
		classic(seedInfo, new W().b(0xFE).h(0x23).b(1).i(3).i(0).i(1).i(200).l(50).l(60).l(70).i(7).b(1).i(300).b(1).i(400).hex());
		interlude(seedInfo, new W().b(0xFE).h(0x1C).b(1).i(3).i(0).i(1).i(200).i(50).i(60).i(70).i(7).b(1).i(300).b(1).i(400).hex());
		field(seedInfo, "_seeds", null);
		classic(seedInfo, new W().b(0xFE).h(0x23).b(1).i(3).i(0).i(0).hex());
		interlude(seedInfo, new W().b(0xFE).h(0x1C).b(1).i(3).i(0).i(0).hex());

		// ExShowCropInfo (a crop whose seed is unknown writes the neutral zero rewards)
		final var cropInfo = (ExShowCropInfo) allocate(ExShowCropInfo.class);
		field(cropInfo, "_manorId", 3);
		field(cropInfo, "_hideButtons", false);
		field(cropInfo, "_crops", List.of(cp));
		classic(cropInfo, new W().b(0xFE).h(0x24).b(0).i(3).i(0).i(1).i(100).l(5).l(6).l(8).b(2).i(7).b(1).i(300).b(1).i(400).hex());
		interlude(cropInfo, new W().b(0xFE).h(0x1D).b(0).i(3).i(0).i(1).i(100).i(5).i(6).i(8).b(2).i(7).b(1).i(300).b(1).i(400).hex());
		field(cropInfo, "_crops", null);
		classic(cropInfo, new W().b(0xFE).h(0x24).b(0).i(3).i(0).i(0).hex());
		field(cropInfo, "_crops", List.of(new CropProcure(999, 1, 1, 1, 1)));
		classic(cropInfo, new W().b(0xFE).h(0x24).b(0).i(3).i(0).i(1).i(999).l(1).l(1).l(1).b(1).i(0).b(1).i(0).b(1).i(0).hex());

		// ExShowManorDefaultInfo
		final var def = (ExShowManorDefaultInfo) allocate(ExShowManorDefaultInfo.class);
		field(def, "_hideButtons", true);
		field(def, "_crops", List.of(s));
		final String defRow = new W().i(100).i(7).i(110).i(220).b(1).i(300).b(1).i(400).hex();
		classic(def, "fe250001" + "01000000" + defRow);
		interlude(def, "fe1e0001" + "01000000" + defRow);

		// ExShowSeedSetting: current period set, next period empty
		final var seedSetting = (ExShowSeedSetting) allocate(ExShowSeedSetting.class);
		field(seedSetting, "_manorId", 3);
		field(seedSetting, "_seeds", new LinkedHashSet<>(List.of(s)));
		field(seedSetting, "_current", new HashMap<>(Map.of(200, sp)));
		field(seedSetting, "_next", new HashMap<>());
		classic(seedSetting, new W().b(0xFE).h(0x26).i(3).i(1).i(200).i(7).b(1).i(300).b(1).i(400).i(s.getSeedLimit()).i(110).i(s.getSeedMinPrice()).i(s.getSeedMaxPrice()).l(60).l(70).l(0).l(0).hex());
		interlude(seedSetting, new W().b(0xFE).h(0x1F).i(3).i(1).i(200).i(7).b(1).i(300).b(1).i(400).i(s.getSeedLimit()).i(110).i(s.getSeedMinPrice()).i(s.getSeedMaxPrice()).i(60).i(70).i(0).i(0).hex());

		// ExShowCropSetting: current empty, next period set
		final var cropSetting = (ExShowCropSetting) allocate(ExShowCropSetting.class);
		field(cropSetting, "_manorId", 3);
		field(cropSetting, "_seeds", new LinkedHashSet<>(List.of(s)));
		field(cropSetting, "_current", new HashMap<>());
		field(cropSetting, "_next", new HashMap<>(Map.of(100, cp)));
		classic(cropSetting, new W().b(0xFE).h(0x2B).i(3).i(1).i(100).i(7).b(1).i(300).b(1).i(400).i(s.getCropLimit()).i(0).i(s.getCropMinPrice()).i(s.getCropMaxPrice())
			.l(0).l(0).b(0).l(6).l(8).b(2).hex());
		interlude(cropSetting, new W().b(0xFE).h(0x20).i(3).i(1).i(100).i(7).b(1).i(300).b(1).i(400).i(s.getCropLimit()).i(0).i(s.getCropMinPrice()).i(s.getCropMaxPrice())
			.i(0).i(0).b(0).i(6).i(8).b(2).hex());

		// ExShowSellCropList: crop 100 offered by the castle, crop 101 not (second item uses the 0xFFFFFFFF "no manor" row)
		final Seed s2 = seed();
		field(s2, "_cropId", 101);
		field(s2, "_seedId", 201);
		field(s2, "_level", 9);
		seeds.put(201, s2);
		final Item crop1 = (Item) allocate(Item.class);
		field(crop1, "_objectId", 5001);
		field(crop1, "_itemId", 100);
		field(crop1, "_count", 12);
		final Item crop2 = (Item) allocate(Item.class);
		field(crop2, "_objectId", 5002);
		field(crop2, "_itemId", 101);
		field(crop2, "_count", 3);
		final var sell = (ExShowSellCropList) allocate(ExShowSellCropList.class);
		field(sell, "_manorId", 3);
		field(sell, "_cropsItems", new LinkedHashMap<>(new LinkedHashMap<Integer, Item>() {{ put(100, crop1); put(101, crop2); }}));
		field(sell, "_castleCrops", new HashMap<>(Map.of(100, cp)));
		classic(sell, new W().b(0xFE).h(0x2C).i(3).i(2)
			.i(5001).i(100).i(7).b(1).i(300).b(1).i(400).i(3).l(5).l(8).b(2).l(12)
			.i(5002).i(101).i(9).b(1).i(300).b(1).i(400).i(0xFFFFFFFF).l(0).l(0).b(0).l(3).hex());
		interlude(sell, new W().b(0xFE).h(0x21).i(3).i(2)
			.i(5001).i(100).i(7).b(1).i(300).b(1).i(400).i(3).i(5).i(8).b(2).i(12)
			.i(5002).i(101).i(9).b(1).i(300).b(1).i(400).i(0xFFFFFFFF).i(0).i(0).b(0).i(3).hex());

		// ExShowProcureCropDetail
		final var detail = (ExShowProcureCropDetail) allocate(ExShowProcureCropDetail.class);
		field(detail, "_cropId", 100);
		field(detail, "_castleCrops", new LinkedHashMap<>(Map.of(3, cp)));
		classic(detail, new W().b(0xFE).h(0x79).i(100).i(1).i(3).l(5).l(8).b(2).hex());
		interlude(detail, new W().b(0xFE).h(0x22).i(100).i(1).i(3).i(5).i(8).b(2).hex());

		// BuyListSeed (non-empty and empty)
		final var buy = (BuyListSeed) allocate(BuyListSeed.class);
		field(buy, "_money", 1234);
		field(buy, "_manorId", 3);
		field(buy, "_list", new ArrayList<>(List.of(sp)));
		classic(buy, new W().b(0xE9).l(1234).i(0).i(3).h(1).b(0).i(200).i(200).b(0xFF).l(50).b(5).b(0).h(0).l(0).h(0).i(-1).i(-9999).b(1).l(70).hex());
		interlude(buy, new W().b(0xE8).i(1234).i(3).h(1).h(4).i(0).i(200).i(50).h(4).h(0).i(70).hex());
		field(buy, "_list", new ArrayList<>());
		classic(buy, new W().b(0xE9).l(1234).i(0).i(3).h(0).hex());
		interlude(buy, new W().b(0xE8).i(1234).i(3).h(0).hex());

		// SellListProcure
		final ItemTemplate template = (ItemTemplate) allocate(org.l2jmobius.gameserver.model.item.EtcItem.class);
		field(template, "_type1", 4);
		field(template, "_type2", 5);
		field(template, "_displayId", 100);
		final Item item = (Item) allocate(Item.class);
		field(item, "_objectId", 5001);
		field(item, "_itemTemplate", template);
		final var procure = (SellListProcure) allocate(SellListProcure.class);
		field(procure, "_money", 777);
		field(procure, "_sellList", new LinkedHashMap<>(Map.of(item, 5)));
		classic(procure, new W().b(0xEF).l(777).i(0).h(1).h(4).i(5001).i(100).l(5).h(5).h(0).l(0).hex());
		interlude(procure, new W().b(0xE9).i(777).i(0).h(1).h(4).i(5001).i(100).i(5).h(5).h(0).i(0).hex());
	}

	private static InterludeWireFixtures.TestClient client() throws Exception
	{
		final var c = InterludeWireFixtures.client();
		c.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
		c.setProtocolOk(true);
		c.setConnectionState(ConnectionState.IN_GAME);
		field(c, "_classicCryptReady", true);
		field(c, "_connection", new ProtocolTestConnection());
		field(c, "_closing", new java.util.concurrent.atomic.AtomicBoolean());
		field(c, "_disconnecting", new java.util.concurrent.atomic.AtomicBoolean());
		final var p = (Player) allocate(Player.class);
		field(p, "_client", c);
		field(p, "_quests", new HashMap<>());
		field(c, "_player", p);
		return c;
	}

	/** Returns the native packet behind the P110 wrapper, or null when the request was rejected. */
	private static Object request(byte[] frame)
	{
		try
		{
			final var c = client();
			final var input = ReadableBuffer.of(ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN));
			final var packet = new ProtocolPacketHandler().handlePacket(input, c);
			if (packet == null)
			{
				return null;
			}
			packet.init(c, input);
			if (!((ClientPacket) packet).read() || c.closed)
			{
				return null;
			}
			return P110Fields.value(packet, "_nativePacket");
		}
		catch (Exception e)
		{
			return null;
		}
	}

	private static byte[] frame(int opcode, boolean extended, W body)
	{
		final W w = new W();
		if (extended)
		{
			w.b(0xD0).h(opcode);
		}
		else
		{
			w.b(opcode);
		}
		w.b.put(body.bytes());
		return w.bytes();
	}

	private static void requests() throws Exception
	{
		PlayerConfig.MAX_ITEM_IN_PACKET = 200;

		// RequestBuySeed C5: int manor, int count, {int id, long count}
		var buy = request(frame(0xC5, false, new W().i(3).i(2).i(200).l(7).i(201).l(9)));
		verify(buy instanceof org.l2jmobius.gameserver.network.clientpackets.RequestBuySeed, "C5 not mapped to RequestBuySeed");
		verify(P110Fields.intValue(buy, "_manorId") == 3, "buy seed manor");
		final var buyItems = (List<?>) P110Fields.value(buy, "_items");
		verify(buyItems.size() == 2 && P110Fields.intValue(buyItems.get(0), "_id") == 200 && P110Fields.longValue(buyItems.get(0), "_count") == 7
			&& P110Fields.intValue(buyItems.get(1), "_id") == 201 && P110Fields.longValue(buyItems.get(1), "_count") == 9, "buy seed rows");

		// RequestProcureCropList D0:02: int count, {int objectId, int itemId, int manorId, long count}
		var procure = request(frame(0x02, true, new W().i(1).i(5001).i(100).i(3).l(12)));
		verify(procure instanceof org.l2jmobius.gameserver.network.clientpackets.RequestProcureCropList, "D0:02 not mapped");
		final var crops = (List<?>) P110Fields.value(procure, "_items");
		verify(crops.size() == 1 && P110Fields.intValue(crops.get(0), "_objectId") == 5001 && P110Fields.intValue(crops.get(0), "_id") == 100
			&& P110Fields.intValue(crops.get(0), "_manorId") == 3 && P110Fields.longValue(crops.get(0), "_count") == 12, "procure rows");

		// RequestSetSeed D0:03: int manor, int count, {int id, long sales, long price}
		var setSeed = request(frame(0x03, true, new W().i(3).i(1).i(200).l(60).l(70)));
		verify(setSeed instanceof org.l2jmobius.gameserver.network.clientpackets.RequestSetSeed, "D0:03 not mapped");
		final var setSeeds = (List<?>) P110Fields.value(setSeed, "_items");
		final SeedProduction produced = (SeedProduction) setSeeds.get(0);
		verify(P110Fields.intValue(setSeed, "_manorId") == 3 && setSeeds.size() == 1 && produced.getId() == 200 && produced.getStartAmount() == 60 && produced.getPrice() == 70, "set seed rows");

		// RequestSetCrop D0:04: int manor, int count, {int id, long sales, long price, byte type}
		var setCrop = request(frame(0x04, true, new W().i(3).i(1).i(100).l(6).l(8).b(2)));
		verify(setCrop instanceof org.l2jmobius.gameserver.network.clientpackets.RequestSetCrop, "D0:04 not mapped");
		final var setCrops = (List<?>) P110Fields.value(setCrop, "_items");
		final CropProcure planned = (CropProcure) setCrops.get(0);
		verify(setCrops.size() == 1 && planned.getId() == 100 && planned.getStartAmount() == 6 && planned.getPrice() == 8 && planned.getReward() == 2, "set crop rows");

		// Malformed: wrong length, zero count, count over the cap, 64-bit value that does not fit the native int.
		verify(request(frame(0xC5, false, new W().i(3).i(2).i(200).l(7))) == null, "short buy seed accepted");
		verify(request(frame(0xC5, false, new W().i(3).i(0))) == null, "empty buy seed accepted");
		verify(request(frame(0xC5, false, new W().i(3).i(1).i(200).l(1L << 40))) == null, "oversized buy count accepted");
		verify(request(frame(0x02, true, new W().i(1).i(5001).i(100).i(3).l(12).b(0))) == null, "trailing procure byte accepted");
		verify(request(frame(0x02, true, new W().i(1).i(5001).i(100).i(3).l(1L << 33))) == null, "oversized procure count accepted");
		verify(request(frame(0x03, true, new W().i(3).i(1).i(200).l(60).l(1L << 33))) == null, "oversized seed price accepted");
		verify(request(frame(0x03, true, new W().i(3).i(201))) == null, "seed count over cap accepted");
		verify(request(frame(0x04, true, new W().i(3).i(1).i(100).l(6).l(8))) == null, "crop row missing its type byte accepted");
		verify(request(frame(0x04, true, new W().i(3))) == null, "truncated crop request accepted");
	}

	public static void main(String[] args) throws Exception
	{
		windows();
		requests();
		System.out.println("P110ManorTest passed: " + checks + " checks");
	}
}
