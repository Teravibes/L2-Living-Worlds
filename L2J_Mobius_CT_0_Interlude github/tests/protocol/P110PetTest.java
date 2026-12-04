package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HexFormat;
import java.util.List;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.creature.Team;
import org.l2jmobius.gameserver.model.actor.instance.Servitor;
import org.l2jmobius.gameserver.model.actor.stat.SummonStat;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.item.holders.ItemInfo;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110ClientPackets;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Classic owner-side pet/servitor packets and pet requests, built from fixture summons without a world. */
public final class P110PetTest
{
	private static int checks;

	private static void check(boolean ok, String why)
	{
		checks++;
		if (!ok)
		{
			throw new AssertionError(why);
		}
	}

	private static final class FakeStat extends SummonStat
	{
		private FakeStat()
		{
			super(null);
		}

		@Override public long getExp() { return 5000; }
		@Override public long getSp() { return 0x100000002L; }
	}

	private static final class FakeServitor extends Servitor
	{
		private FakeServitor()
		{
			super(null, null);
		}

		@Override public NpcTemplate getTemplate() { return template; }
		@Override public SummonStat getStat() { return stat; }
		@Override public int getX() { return 100; }
		@Override public int getY() { return -200; }
		@Override public int getZ() { return 300; }
		@Override public int getHeading() { return 7; }
		@Override public String getTitle() { return "Owner"; }
		@Override public String getName() { return "Imp"; }
		@Override public byte getPvpFlag() { return 1; }
		@Override public int getKarma() { return 50; }
		@Override public boolean isRunning() { return true; }
		@Override public boolean isInCombat() { return true; }
		@Override public boolean isDead() { return false; }
		@Override public double getCurrentHp() { return 90; }
		@Override public int getMaxHp() { return 100; }
		@Override public double getCurrentMp() { return 40; }
		@Override public int getMaxMp() { return 50; }
		@Override public int getLevel() { return 20; }
		@Override public long getExpForThisLevel() { return 4000; }
		@Override public long getExpForNextLevel() { return 9000; }
		@Override public int getMaxLoad() { return 1234; }
		@Override public double getPAtk(org.l2jmobius.gameserver.model.actor.Creature t) { return 11; }
		@Override public double getPDef(org.l2jmobius.gameserver.model.actor.Creature t) { return 12; }
		@Override public int getAccuracy() { return 13; }
		@Override public int getEvasionRate(org.l2jmobius.gameserver.model.actor.Creature t) { return 14; }
		@Override public int getCriticalHit(org.l2jmobius.gameserver.model.actor.Creature t, org.l2jmobius.gameserver.model.skill.Skill s) { return 15; }
		@Override public double getMAtk(org.l2jmobius.gameserver.model.actor.Creature t, org.l2jmobius.gameserver.model.skill.Skill s) { return 16; }
		@Override public double getMDef(org.l2jmobius.gameserver.model.actor.Creature t, org.l2jmobius.gameserver.model.skill.Skill s) { return 17; }
		@Override public int getMCriticalHit(org.l2jmobius.gameserver.model.actor.Creature t, org.l2jmobius.gameserver.model.skill.Skill s) { return 18; }
		@Override public double getMoveSpeed() { return 120; }
		@Override public double getPAtkSpd() { return 300; }
		@Override public int getMAtkSpd() { return 333; }
		@Override public float getAttackSpeedMultiplier() { return 1.5f; }
		@Override public Team getTeam() { return Team.RED; }
		@Override public short getSoulShotsPerHit() { return 2; }
		@Override public short getSpiritShotsPerHit() { return 3; }
		@Override public int getAbnormalVisualEffects() { return 0x5; }
		@Override public int getAbnormalVisualEffectSpecial() { return 0; }
		@Override public Player getOwner() { return null; }
		@Override public boolean isInsideZone(org.l2jmobius.gameserver.model.zone.ZoneId z) { return false; }
		@Override public boolean isFlying() { return false; }
		@Override public int getObjectId() { return 0x01020304; }
		NpcTemplate template;
		SummonStat stat;
	}

	private static FakeServitor summon() throws Exception
	{
		final NpcTemplate t = (NpcTemplate) InterludeWireFixtures.allocate(NpcTemplate.class);
		InterludeWireFixtures.field(t, "_displayId", 14000);
		InterludeWireFixtures.field(t, "_fCollisionRadius", 8f);
		InterludeWireFixtures.field(t, "_fCollisionHeight", 12f);
		InterludeWireFixtures.field(t, "_usingServerSideName", true);
		final FakeServitor s = (FakeServitor) InterludeWireFixtures.allocate(FakeServitor.class);
		s.template = t;
		s.stat = (SummonStat) InterludeWireFixtures.allocate(FakeStat.class);
		return s;
	}

	private static final class W
	{
		final ByteBuffer b = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN);

		W c(int v) { b.put((byte) v); return this; }
		W h(int v) { b.putShort((short) v); return this; }
		W d(int v) { b.putInt(v); return this; }
		W q(long v) { b.putLong(v); return this; }
		W f(double v) { b.putDouble(v); return this; }
		W s(String v) { for (char ch : v.toCharArray()) b.putChar(ch); b.putChar('\0'); return this; }
		String hex() { return HexFormat.of().formatHex(b.array(), 0, b.position()); }
	}

	private static String legacy(ServerPacket p) throws Exception
	{
		return HexFormat.of().formatHex(InterludeWireFixtures.wire(p, InterludeWireFixtures.client(), false));
	}

	private static Object set(Object o, String name, Object v) throws Exception
	{
		InterludeWireFixtures.field(o, name, v);
		return o;
	}

	private static PetInfo petInfo(FakeServitor s) throws Exception
	{
		final PetInfo p = (PetInfo) InterludeWireFixtures.allocate(PetInfo.class);
		set(p, "_summon", s);
		final String[] ints = { "_x", "_y", "_z", "_heading", "_mAtkSpd", "_pAtkSpd", "_runSpd", "_walkSpd", "_swimRunSpd", "_swimWalkSpd", "_flyRunSpd", "_flyWalkSpd", "_value", "_curFed", "_maxFed" };
		final int[] vals = { 100, -200, 300, 7, 333, 300, 125, 80, 50, 30, 0, 0, 1, 450, 900 };
		for (int i = 0; i < ints.length; i++)
		{
			set(p, ints[i], vals[i]);
		}
		set(p, "_moveMultiplier", 1.25);
		set(p, "_isSummoned", false);
		return p;
	}

	private static PetStatusUpdate statusUpdate(FakeServitor s) throws Exception
	{
		final PetStatusUpdate p = (PetStatusUpdate) InterludeWireFixtures.allocate(PetStatusUpdate.class);
		set(p, "_summon", s);
		set(p, "_curFed", 450);
		set(p, "_maxFed", 900);
		return p;
	}

	private static Item item() throws Exception
	{
		return P110GameplayWireTest.inventoryItem(101, 57, false);
	}

	private static String itemRow()
	{
		// aug 0, objectId 101, itemId 57, location 0, count 3, type2 4, custom1 0, equipped 0, body 0, enchant 0, custom2 0, mana -1, time -9999, available.
		return new W().c(0).d(101).d(57).c(0).q(3).c(4).c(0).h(0).q(0).c(0).c(0).d(-1).d(-9999).c(1).hex();
	}

	private static InterludeWireFixtures.TestClient classic() throws Exception
	{
		final InterludeWireFixtures.TestClient c = InterludeWireFixtures.client();
		c.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
		c.setProtocolOk(true);
		InterludeWireFixtures.field(c, "_classicCryptReady", true);
		c.setConnectionState(ConnectionState.IN_GAME);
		return c;
	}

	private static ClientPacket request(InterludeWireFixtures.TestClient c, byte[] raw)
	{
		final ReadableBuffer b = ReadableBuffer.of(ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN));
		final var p = P110ClientPackets.handle(b, c);
		if (p != null)
		{
			p.init(c, b);
		}
		return (ClientPacket) p;
	}

	private static byte[] frame(int opcode, byte[] body)
	{
		return ByteBuffer.allocate(1 + body.length).put((byte) opcode).put(body).array();
	}

	private static byte[] body(int ints, long amount, int tail, boolean wide)
	{
		final ByteBuffer b = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).putInt(ints);
		if (wide) b.putLong(amount);
		else b.putInt((int) amount);
		if (tail >= 0) b.putInt(tail);
		return java.util.Arrays.copyOf(b.array(), b.position());
	}

	/** The routed Dispatch wraps the native request that holds the decoded fields. */
	private static Object nativeOf(ClientPacket dispatch) throws Exception
	{
		return org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.value(dispatch, "_nativePacket");
	}

	private static void accepted(int opcode, byte[] raw, String field, int expected) throws Exception
	{
		final InterludeWireFixtures.TestClient c = classic();
		final ClientPacket p = request(c, frame(opcode, raw));
		check(p != null && p.read() && !c.isClassicProtocolRejected(), "pet request " + Integer.toHexString(opcode) + " rejected");
		check(org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.intValue(nativeOf(p), field) == expected, "pet request field " + field);
	}

	private static void rejected(int opcode, byte[] raw) throws Exception
	{
		final InterludeWireFixtures.TestClient c = classic();
		final ClientPacket p = request(c, frame(opcode, raw));
		check(p == null || !p.read(), "malformed pet request accepted " + Integer.toHexString(opcode));
		check(c.isClassicProtocolRejected(), "malformed pet request not rejected " + Integer.toHexString(opcode));
	}

	public static void main(String[] args) throws Exception
	{
		final FakeServitor s = summon();

		// PetInfo: Classic owner view (0xB2, summon-points/effects/status-mask layout).
		final String info = new W().c(0xB2).c(1).d(0x01020304).d(1014000).d(100).d(-200).d(300).d(7).d(333).d(300)
			.h(125).h(80).h(50).h(30).h(0).h(0).h(0).h(0).f(1.25).f(1.5).f(8).f(12).d(0).d(0).d(0).c(1)
			.d(-1).s("Imp").d(-1).s("Owner").c(1).d(-50).d(450).d(900).d(90).d(100).d(40).d(50)
			.q(0x100000002L).c(20).q(5000).q(4000).q(9000).d(0).d(1234).d(11).d(12).d(13).d(14).d(15).d(16).d(17)
			.d(0).d(0).d(18).d(120).d(300).d(333).c(0).c(2).c(2).c(3).d(0).d(0).c(0).c(0)
			.h(2).h(1).h(3).c(0x02 | 0x04 | 0x08).hex();
		P110GameplayWireTest.assertWire(petInfo(s), info);
		// Interlude bytes stay on the native layout.
		check(legacy(petInfo(s)).substring(4, 6).equals("b1"), "interlude PetInfo opcode");

		// PetStatusUpdate adds a trailing int for Classic.
		final String status = new W().c(0xB6).d(1).d(0x01020304).d(100).d(-200).d(300).s("Owner").d(450).d(900).d(90).d(100)
			.d(40).d(50).d(20).q(5000).q(4000).q(9000).d(1).hex();
		P110GameplayWireTest.assertWire(statusUpdate(s), status);
		final String statusLegacy = legacy(statusUpdate(s));
		check(statusLegacy.endsWith(new W().q(9000).hex()) && statusLegacy.substring(4, 6).equals("b5"), "interlude PetStatusUpdate has no trailing int");

		// PetStatusShow gains the summon object id (resolved from the owner's summon).
		final InterludeWireFixtures.TestClient owner = classic();
		final Player player = (Player) InterludeWireFixtures.allocate(Player.class);
		InterludeWireFixtures.field(player, "_summon", s);
		owner.setPlayer(player);
		final PetStatusShow show = (PetStatusShow) InterludeWireFixtures.allocate(PetStatusShow.class);
		set(show, "_summonType", 1);
		P110GameplayWireTest.assertWire(show, new W().c(0xB1).d(1).d(0x01020304).hex(), owner);
		check(legacy(show).equals("0700b001000000"), "interlude PetStatusShow bytes");

		// PetDelete and SetSummonRemainTime keep their layout under the Classic opcodes.
		P110GameplayWireTest.assertWire(new PetDelete(1, 0x01020304), new W().c(0xB7).d(1).d(0x01020304).hex());
		check(legacy(new PetDelete(1, 0x01020304)).equals("0b00b60100000004030201"), "interlude PetDelete bytes");
		P110GameplayWireTest.assertWire(new SetSummonRemainTime(1200, 300), new W().c(0xD1).d(1200).d(300).hex());
		check(legacy(new SetSummonRemainTime(1200, 300)).equals("0b00d1b00400002c010000"), "interlude SetSummonRemainTime bytes");

		// PetItemList / PetInventoryUpdate use the Classic item row.
		P110GameplayWireTest.assertWire(new PetItemList(List.of()), "b30000");
		P110GameplayWireTest.assertWire(new PetItemList(List.of(item())), "b30100" + itemRow());
		check(legacy(new PetItemList(List.of())).equals("0500b20000"), "interlude PetItemList empty bytes");
		final PetInventoryUpdate update = new PetInventoryUpdate(List.of(new ItemInfo(item(), 2)));
		P110GameplayWireTest.assertWire(update, "b401000200" + itemRow());
		check(update.getItemEntries().size() == 1, "pet inventory update is not cleared, as native");
		P110GameplayWireTest.assertWire(new PetInventoryUpdate(), "b40000");
		check(legacy(new PetInventoryUpdate()).equals("0500b30000"), "interlude PetInventoryUpdate empty bytes");

		// Incoming: 64-bit counts narrow to the native int fields.
		accepted(0x95, body(77, 5, -1, true), "_amount", 5);
		accepted(0x95, body(77, 5, -1, true), "_objectId", 77);
		accepted(0x2C, body(77, 9, 0, true), "_amount", 9);
		accepted(0x2C, body(77, 9, 0, true), "_objectId", 77);
		accepted(0x94, ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(77).array(), "_objectId", 77);
		accepted(0x94, ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(77).putLong(1).putInt(0).array(), "_objectId", 77);
		accepted(0x98, ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(555).array(), "_objectId", 555);
		final InterludeWireFixtures.TestClient named = classic();
		final byte[] name = "Rex\0".getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
		final ClientPacket rename = request(named, frame(0x93, name));
		check(rename != null && rename.read() && org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.value(nativeOf(rename), "_name").equals("Rex"), "pet rename");

		// Malformed requests disconnect the Classic session and are never guessed.
		rejected(0x95, body(77, 5, -1, false)); // Interlude 32-bit count on a Classic opcode
		rejected(0x95, body(77, 0, -1, true));
		rejected(0x95, body(77, -3, -1, true));
		rejected(0x95, body(77, 1L << 32, -1, true));
		rejected(0x95, body(0, 1, -1, true));
		rejected(0x2C, body(77, 9, -1, true)); // missing trailing int
		rejected(0x2C, body(77, 0, 0, true));
		rejected(0x2C, body(77, Long.MAX_VALUE, 0, true));
		rejected(0x94, new byte[3]);
		rejected(0x94, new byte[8]);
		rejected(0x98, new byte[8]);
		rejected(0x93, "Rex".getBytes(java.nio.charset.StandardCharsets.UTF_16LE)); // unterminated
		rejected(0x93, "Rex\0X".getBytes(java.nio.charset.StandardCharsets.UTF_16LE)); // trailing data

		// Existing pet action (ActionUse 16 = attack with pet) still reaches the Classic action handler.
		final InterludeWireFixtures.TestClient action = classic();
		final ClientPacket use = request(action, frame(0x56, ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN).putInt(16).putInt(0).put((byte) 0).array()));
		check(use != null && nativeOf(use).getClass().getSimpleName().equals("P110ActionUse") && use.read(), "pet action routes through P110ActionUse");

		System.out.println("PASS pet/servitor owner packets, requests and Interlude bytes: " + checks + " checks");
	}
}
