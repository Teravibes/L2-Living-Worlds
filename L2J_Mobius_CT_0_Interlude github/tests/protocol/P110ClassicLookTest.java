package org.l2jmobius.gameserver.network.protocol.classic110;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import com.zaxxer.hikari.HikariDataSource;
import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.network.ResourcePool;
import org.l2jmobius.commons.network.internal.ArrayPacketBuffer;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.xml.AdminData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.appearance.PlayerAppearance;
import org.l2jmobius.gameserver.network.holders.CharacterInfoHolder;
import org.l2jmobius.gameserver.network.serverpackets.CharInfo;
import org.l2jmobius.gameserver.network.serverpackets.CharSelectionInfo;
import org.l2jmobius.gameserver.network.serverpackets.GMViewCharacterInfo;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;
import org.l2jmobius.gameserver.network.serverpackets.UserInfo;

/** Run from dist/game. The database lives in memory: only the look query of character select returns rows. */
public class P110ClassicLookTest
{
	private static final ResourcePool RESOURCES = new ResourcePool();
	private static final List<String[]> ROWS = new ArrayList<>(); // charId, var, val
	private static int lookQueries;

	private interface Writer
	{
		void write(ArrayPacketBuffer buffer) throws Exception;
	}

	private static void check(boolean ok, String message)
	{
		if (!ok) throw new AssertionError(message);
	}

	private static <T> T database(Class<T> type, boolean looks)
	{
		final int[] row = { -1 };
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
		{
			final boolean lookQuery = args != null && args.length > 0 && String.valueOf(args[0]).startsWith("SELECT charId, var, val FROM character_variables");
			if (lookQuery) lookQueries++;
			return switch (method.getName())
			{
				case "prepareStatement" -> database(PreparedStatement.class, lookQuery);
				case "createStatement" -> database(Statement.class, false);
				case "executeQuery" -> database(ResultSet.class, looks);
				case "executeUpdate" -> 0;
				case "executeBatch" -> new int[0];
				case "next" -> looks && ++row[0] < ROWS.size();
				case "getInt" -> Integer.parseInt(ROWS.get(row[0])[0]);
				case "getString" -> ROWS.get(row[0])["var".equals(args[0]) ? 1 : 2];
				case "setInt", "setLong", "setString", "addBatch", "close" -> null;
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
			public Connection getConnection() { return database(Connection.class, false); }
		});
		PlayerConfig.load("config");
		PlayerConfig.ENABLE_VITALITY = false;
		final PlayerAppearance appearance = new PlayerAppearance((byte) 1, (byte) 2, (byte) 3, true);
		final var ctor = Player.class.getDeclaredConstructor(int.class, org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate.class, String.class, PlayerAppearance.class);
		ctor.setAccessible(true);
		final Player player = ctor.newInstance(0x12000011, PlayerTemplateData.getInstance().getTemplate(57), "fixture", appearance);
		player.setBaseClass(57);
		appearance.setVisibleName("Dwarf");
		player.setTitle("Craft");
		final var access = Player.class.getDeclaredField("_accessLevel");
		access.setAccessible(true);
		access.set(player, AdminData.getInstance().getAccessLevel(0));
		return player;
	}

	private static byte[] bytes(Writer writer) throws Exception
	{
		final var b = new ArrayPacketBuffer(RESOURCES, P110ClassicLookTest.class);
		writer.write(b);
		final byte[] out = new byte[b.position()];
		for (int i = 0; i < out.length; i++) out[i] = b.readByte(i);
		return out;
	}

	private static byte[] classic(ServerPacket packet) throws Exception
	{
		return bytes(b -> check(packet instanceof GMViewCharacterInfo ? P110GmPackets.write(packet, null, b) : P110ActorPackets.write(packet, null, b), "handled"));
	}

	/** True if the three ints hair, color, face appear in a row (little endian). */
	private static boolean has(byte[] data, int hair, int color, int face)
	{
		final var expected = java.nio.ByteBuffer.allocate(12).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(hair).putInt(color).putInt(face).array();
		for (int i = 0; i + 12 <= data.length; i++)
		{
			if (Arrays.equals(data, i, i + 12, expected, 0, 12)) return true;
		}
		return false;
	}

	private static List<byte[]> classicPackets(Player p) throws Exception
	{
		return List.of(classic(new UserInfo(p)), classic(new CharInfo(p, false)), classic(new GMViewCharacterInfo(p)));
	}

	private static List<byte[]> interludePackets(Player p) throws Exception
	{
		final List<byte[]> out = new ArrayList<>();
		final var write = ServerPacket.class.getDeclaredMethod("writeImpl", org.l2jmobius.gameserver.network.GameClient.class, org.l2jmobius.commons.network.WritableBuffer.class);
		write.setAccessible(true);
		for (ServerPacket packet : new ServerPacket[] { new UserInfo(p), new CharInfo(p, false), new GMViewCharacterInfo(p) })
		{
			out.add(bytes(b -> write.invoke(packet, null, b)));
		}
		return out;
	}

	private static void same(List<byte[]> a, List<byte[]> b, String message)
	{
		for (int i = 0; i < a.size(); i++) check(Arrays.equals(a.get(i), b.get(i)), message + " " + i);
	}

	private static void selection() throws Exception
	{
		final var packet = new CharSelectionInfo("fixture", 1);
		final var holder = new CharacterInfoHolder(77, "Lobby");
		holder.setHairStyle(3);
		holder.setHairColor(2);
		holder.setFace(1);
		holder.setLevel(1);
		final var list = CharSelectionInfo.class.getDeclaredField("_characterPackages");
		list.setAccessible(true);
		list.set(packet, new LinkedList<>(List.of(holder, new CharacterInfoHolder(78, "Plain"))));

		check(has(bytes(b -> P110LobbyPackets.selection(packet, b)), 3, 2, 1) && lookQueries == 1, "unset selection, one query for the list");
		final byte[] interlude = bytes(b -> packet.writeImpl(null, b));
		ROWS.add(new String[] { "77", "visualHairId", "10003" });
		ROWS.add(new String[] { "77", "visualHairColorId", "105" });
		ROWS.add(new String[] { "77", "visualFaceId", "20002" });
		check(has(bytes(b -> P110LobbyPackets.selection(packet, b)), 10003, 105, 20002), "set selection");
		check(Arrays.equals(interlude, bytes(b -> packet.writeImpl(null, b))) && has(interlude, 3, 2, 1), "Interlude selection keeps the original");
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
				final Player p = player();
				final var classic = classicPackets(p);
				final var interlude = interludePackets(p);
				for (byte[] data : classic) check(has(data, 3, 2, 1), "unset Classic look");

				check(!p.setVisualHair(10012) && !p.setVisualHair(3) && !p.setVisualHair(15004), "bad hair refused");
				check(!p.setVisualFace(20007) && !p.setVisualFace(1), "bad face refused");
				check(!p.setVisualHairColor(101), "color without a Classic hair refused");
				check(p.setVisualHair(10001) && p.getVisualHairColor() == 101 && p.getVisualFace() == 1, "new hair gets a valid color");
				check(!p.setVisualHairColor(102) && p.setVisualHair(10003) && p.setVisualHairColor(110), "colors follow the hair");
				check(p.setVisualHair(10001) && p.getVisualHairColor() == 101, "color of another hair is not sent");
				check(p.setVisualHair(15001) && p.setVisualFace(20006), "set");

				for (byte[] data : classicPackets(p)) check(has(data, 15001, 101, 20006), "new ids in Classic packets");
				same(interlude, interludePackets(p), "Interlude packet changed");

				check(p.setVisualHair(0) && p.setVisualFace(0) && !p.getVariables().hasVariable("visualHairColorId"), "back to original");
				same(classic, classicPackets(p), "unset bytes changed");
				selection();
			}
			finally
			{
				pool.shutdownNow();
			}
		}
		System.out.println("P110 Classic look: own, others, GM view, character select and Interlude fixtures passed");
	}
}
