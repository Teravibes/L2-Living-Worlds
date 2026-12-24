package org.l2jmobius.gameserver.network.protocol.classic110;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import com.zaxxer.hikari.HikariDataSource;
import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.network.ResourcePool;
import org.l2jmobius.commons.network.internal.ArrayPacketBuffer;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.IdManagerConfig;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.xml.AdminData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.appearance.PlayerAppearance;
import org.l2jmobius.gameserver.model.actor.enums.creature.Race;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerAppearance;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.AbstractNpcInfo;
import org.l2jmobius.gameserver.network.serverpackets.CharInfo;
import org.l2jmobius.gameserver.network.serverpackets.FakePlayerInfo;
import org.l2jmobius.gameserver.network.serverpackets.UserInfo;

/** Run from the copied dist/game. JDBC calls made by native constructors terminate in memory. */
public class P110ActorWireTest
{
	private static final ResourcePool RESOURCES = new ResourcePool();

	private static void check(boolean ok, String message)
	{
		if (!ok) throw new AssertionError(message);
	}

	private static <T> T emptyDatabase(Class<T> type)
	{
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
		{
			return switch (method.getName())
			{
				case "prepareStatement" -> emptyDatabase(PreparedStatement.class);
				case "createStatement" -> emptyDatabase(Statement.class);
				case "executeQuery" -> emptyDatabase(ResultSet.class);
				case "executeUpdate" -> 0;
				case "next" -> false;
				case "setInt", "setLong", "setString", "close" -> null;
				default -> throw new AssertionError("unexpected JDBC " + method);
			};
		}));
	}

	private static Player player() throws Exception
	{
		final var pool = DatabaseFactory.class.getDeclaredField("DATABASE_POOL");
		pool.setAccessible(true);
		check(pool.get(null) == null, "run fixture in a fresh JVM");
		pool.set(null, new HikariDataSource()
		{
			@Override
			public Connection getConnection() { return emptyDatabase(Connection.class); }
		});
		PlayerConfig.load("config");
		PlayerConfig.ENABLE_VITALITY = false;
		final PlayerTemplate template = PlayerTemplateData.getInstance().getTemplate(57);
		final PlayerAppearance appearance = new PlayerAppearance((byte) 1, (byte) 2, (byte) 3, true);
		final var ctor = Player.class.getDeclaredConstructor(int.class, PlayerTemplate.class, String.class, PlayerAppearance.class);
		ctor.setAccessible(true);
		final Player player = ctor.newInstance(0x12000011, template, "fixture", appearance);
		player.setBaseClass(57);
		appearance.setVisibleName("Dwarf");
		player.setTitle("Craft");
		final var access = Player.class.getDeclaredField("_accessLevel");
		access.setAccessible(true);
		access.set(player, AdminData.getInstance().getAccessLevel(0));
		return player;
	}

	private static ArrayPacketBuffer buffer()
	{
		return new ArrayPacketBuffer(RESOURCES, P110ActorWireTest.class);
	}

	private static void self(Player p) throws Exception
	{
		final var b = buffer();
		check(P110ActorPackets.write(new UserInfo(p), null, b), "UserInfo handled");
		check(b.readByte(0) == 0x32 && b.readInt(1) == p.getObjectId(), "self opcode/object");
		check(b.readInt(5) == b.position() - 9, "self declared size vs payload");
		check(b.readShort(9) == 23 && b.readByte(11) == -1 && b.readByte(12) == -1 && b.readByte(13) == -2, "self mask");
		check(b.readShort(20) == 5 && b.readInt(35) == 53 && b.readInt(39) == 57, "self root and active class");
		final int[] lengths = {26,18,14,38,4,15,6,56,14,18,18,18,18,5,42,22,15,9,4,10,9,9};
		int position = 18;
		for (int expected : lengths)
		{
			check(b.readShort(position) == expected, "component at " + position);
			position += expected;
		}
		check(position == b.position(), "all self bytes consumed");

		final var e = buffer();
		P110ActorPackets.equipment(p).writeImpl(null, e);
		check(e.readByte(0) == (byte) 0xfe && e.readShort(1) == 0x156 && e.readInt(3) == p.getObjectId(), "equipment id");
		check(e.position() == 14 + 33 * 22 && e.readShort(7) == 33 && e.readByte(13) == -128, "33 slots");
		for (int i = 0; i < 33; i++)
		{
			check(e.readShort(14 + i * 22) == 22, "equipment block " + i);
		}
		final var a = buffer();
		P110ActorPackets.abnormal(p).writeImpl(null, a);
		check(a.position() == 15 && a.readShort(1) == 0x158 && a.readInt(11) == 0, "self visual effects");
	}

	private static void observer(Player player) throws Exception
	{
		final var b = buffer();
		check(P110ActorPackets.write(new CharInfo(player, false), null, b), "CharInfo handled");
		check(b.readByte(0) == 0x31 && b.readByte(1) == 0 && b.readInt(18) == player.getObjectId(), "observer opcode/object");
		check(b.readShort(34) == 4 && b.readByte(36) == 1 && b.readInt(37) == 53, "observer dwarf visual model");
		// Offsets after 12 items, 6 augment ints, armor C, 9 visual IDs, combat and run stats, and 4 doubles.
		check(b.readInt(211) == 3 && b.readInt(215) == 2 && b.readInt(219) == 1, "observer face");
		check(b.readShort(223) == 'C', "observer title");
		check(b.readInt(268) == 57, "observer active class follows store and movement fields");
	}

	private static void generatedNpc(Player recipient) throws Exception
	{
		IdManagerConfig.load("config");
		IdManagerConfig.DATABASE_CLEAN_UP = false;
		final var fields = new StatSet();
		fields.set("id", 70001);
		fields.set("name", "Template");
		fields.set("fakePlayer", true);
		fields.set("classId", 0);
		fields.set("baseHpMax", 500);
		final NpcTemplate npcTemplate = new NpcTemplate(fields);
		npcTemplate.setSkills(java.util.Map.of());
		final Npc npc = new Npc(npcTemplate);
		npc.setFakePlayerAppearance(new FakePlayerAppearance().setName("Dwarf").setTitle("Craft").setRace(Race.DWARF)
			.setFemale(true).setPlayerClass(PlayerClass.WARSMITH).setWeapon(1003, 1004).setArmor(0, 1006, 0, 0, 0, 0)
			.setHairStyle(3).setHairColor(2).setFace(1).setStore(3, "Buying").setWeaponEnchantLevel(9));
		final var b = buffer();
		check(P110ActorPackets.write(new FakePlayerInfo(npc), null, b), "native FakePlayerInfo handled");
		check(b.readByte(0) == 0x31 && b.readInt(18) == npc.getObjectId(), "generated NPC uses character wire identity");
		check(b.readShort(34) == 4 && b.readByte(36) == 1 && b.readInt(37) == 53, "generated model overrides human base template");
		check(b.readInt(49) == 1003 && b.readInt(53) == 1004 && b.readInt(61) == 1006 && b.readInt(77) == 1003, "per-instance gear");
		check(b.readByte(251) == 0 && b.readByte(257) == 3 && b.readInt(268) == 57 && b.readByte(276) == 9, "shop, class, enchant");
		check(b.readShort(223) == 'C' && b.readInt(211) == 3, "generated title and hairstyle");

		final var connection = new org.l2jmobius.commons.network.Connection<GameClient>(null, null, null, null)
		{
			@Override public boolean isOpen() { return true; }
			@Override public String getRemoteAddress() { return "fixture"; }
		};
		final var client = new GameClient(connection);
		client.setPlayer(recipient);
		final var n = buffer();
		check(P110ActorPackets.write(new AbstractNpcInfo.NpcInfo(npc, recipient), client, n), "NPC mask packet handled");
		check(n.readByte(0) == 12 && n.readInt(1) == npc.getObjectId() && n.readShort(6) == 37, "NPC mask header");
		final int second = 14 + Byte.toUnsignedInt(n.readByte(13));
		check(n.readShort(second) == n.position() - second - 2, "NPC mask size matches written payload");
		check(n.readInt(second + 2) == 1070001, "NPC template display ID");

		// ValidateLocation: plain Z for a targeted NPC (matches its NpcInfo), +16 only for the recipient's own character.
		npc.setXYZ(100, 200, -3000);
		final var v = buffer();
		check(P110GameplayPackets.write(new org.l2jmobius.gameserver.network.serverpackets.ValidateLocation(npc), client, v), "NPC ValidateLocation handled");
		check(v.readByte(0) == 0x79 && v.readInt(1) == npc.getObjectId() && v.readInt(13) == -3000, "NPC ValidateLocation keeps plain Z");
		recipient.setXYZ(100, 200, -3000);
		final var s = buffer();
		check(P110GameplayPackets.write(new org.l2jmobius.gameserver.network.serverpackets.ValidateLocation(recipient), client, s), "self ValidateLocation handled");
		check(s.readInt(1) == recipient.getObjectId() && s.readInt(13) == -2984, "own ValidateLocation keeps +16");

		npcVisuals(npc, client);
	}

	private static byte[] written(org.l2jmobius.gameserver.network.serverpackets.ServerPacket packet, GameClient client) throws Exception
	{
		final var b = buffer();
		check(P110ActorPackets.write(packet, client, b), "packet handled");
		final byte[] bytes = new byte[b.position()];
		for (int i = 0; i < bytes.length; i++)
		{
			bytes[i] = b.readByte(i);
		}
		return bytes;
	}

	/** Extra visual ids on an NPC: in NpcInfo and FakePlayerInfo, gone without a trace after removal or decay. */
	private static void npcVisuals(Npc npc, GameClient client) throws Exception
	{
		final byte[] plain = written(new AbstractNpcInfo.NpcInfo(npc, client.getPlayer()), client);
		final byte[] plainFake = written(new FakePlayerInfo(npc), client);
		check(npc.getVisualEffects().isEmpty(), "no visuals by default");

		npc.addVisualEffect(700);
		npc.addVisualEffect(701);
		final byte[] two = written(new AbstractNpcInfo.NpcInfo(npc, client.getPlayer()), client);
		final var tail = java.nio.ByteBuffer.wrap(two, two.length - 6, 6).order(java.nio.ByteOrder.LITTLE_ENDIAN);
		check(tail.getShort() == 2 && tail.getShort() + tail.getShort() == 1401, "NpcInfo carries both ids");
		check(written(new FakePlayerInfo(npc), client).length == plainFake.length + 4, "fake player packet carries both ids");

		npc.removeVisualEffect(700);
		check(npc.getVisualEffects().equals(java.util.Set.of(701)), "one id removed");
		npc.clearVisualEffects();
		check(Arrays.equals(plain, written(new AbstractNpcInfo.NpcInfo(npc, client.getPlayer()), client)), "cleared: NpcInfo bytes unchanged");
		check(Arrays.equals(plainFake, written(new FakePlayerInfo(npc), client)), "cleared: FakePlayerInfo bytes unchanged");

		npc.addVisualEffect(700);
		npc.onDecay();
		npc.addVisualEffect(702); // ignored on a corpse
		npc.setDecayed(false); // as Spawn does when it reuses the object
		check(npc.getVisualEffects().isEmpty(), "respawned NPC keeps no visuals");
		check(Arrays.equals(plain, written(new AbstractNpcInfo.NpcInfo(npc, client.getPlayer()), client)), "respawned: NpcInfo bytes unchanged");
	}

	public static void main(String[] args) throws Exception
	{
		final var poolField = ThreadPool.class.getDeclaredField("SCHEDULED_POOL");
		poolField.setAccessible(true);
		try (var pool = new ScheduledThreadPoolExecutor(1))
		{
			poolField.set(null, pool);
			try
			{
				final Player player = player();
				self(player);
				observer(player);
				generatedNpc(player);
			}
			finally
			{
				pool.shutdownNow();
			}
		}
		final var parts = EnumSet.of(P110NpcInfo.Part.ID, P110NpcInfo.Part.POSITION, P110NpcInfo.Part.NAME, P110NpcInfo.Part.STOP,
			P110NpcInfo.Part.MOVE, P110NpcInfo.Part.EVOLUTION, P110NpcInfo.Part.STATE, P110NpcInfo.Part.EFFECTS);
		check(Arrays.equals(P110NpcInfo.mask(parts, true), new byte[]{(byte) 0xf8, 0x3c, 0x1c, 2, 0x0c}), "NPC MSB-first mask");
		check(P110NpcInfo.blockLength(parts, "Mob") == 31, "NPC block length excludes trailing effects");
		System.out.println("P110 native UserInfo, CharInfo, generated FakePlayerInfo, equipment, abnormal and NpcInfo wire fixtures passed");
	}
}
