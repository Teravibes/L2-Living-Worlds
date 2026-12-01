package org.l2jmobius.gameserver.network;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.util.*;
import sun.misc.Unsafe;
import org.l2jmobius.commons.network.*;
import org.l2jmobius.commons.network.internal.InternalWritableBuffer;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.holders.CharacterInfoHolder;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Offline fixtures from the unmodified core; no database-backed constructors or sockets. */
public class InterludeWireFixtures
{
	static final Unsafe UNSAFE;
	static
	{
		try
		{
			Field f = Unsafe.class.getDeclaredField("theUnsafe");
			f.setAccessible(true);
			UNSAFE = (Unsafe) f.get(null);
		}
		catch (Exception e)
		{
			throw new ExceptionInInitializerError(e);
		}
	}

	public static class TestClient extends GameClient
	{
		ResourcePool pool;
		public boolean closed;
		public List<ServerPacket> sent;

		private TestClient()
		{
			super(new ProtocolTestConnection());
		}

		@Override
		public ResourcePool getResourcePool()
		{
			return pool;
		}

		@Override
		public void closeNow()
		{
			closed = true;
		}

		@Override
		public void sendPacket(ServerPacket p)
		{
			sent.add(p);
		}
	}

	static TestClient client() throws Exception
	{
		TestClient c = new TestClient();
		c.pool = new ResourcePool();
		c.sent = new ArrayList<>();
		c.setConnectionState(ConnectionState.CONNECTED);
		return c;
	}

	static void field(Object o, String name, Object value) throws Exception
	{
		Class<?> type = o.getClass();
		while (type != null)
		{
			try
			{
				Field f = type.getDeclaredField(name);
				f.setAccessible(true);
				f.set(o, value);
				return;
			}
			catch (NoSuchFieldException e)
			{
				type = type.getSuperclass();
			}
		}
		throw new NoSuchFieldException(name);
	}

	static Object allocate(Class<?> type) throws Exception
	{
		return UNSAFE.allocateInstance(type);
	}

	static byte[] wire(ServerPacket p, GameClient c, boolean encrypt) throws Exception
	{
		InternalWritableBuffer b = p.writeData(c);
		try
		{
			if (encrypt)
				c.encrypt(b, ConnectionConfig.HEADER_SIZE, b.limit() - ConnectionConfig.HEADER_SIZE);
			p.writeHeader(b, b.limit());
			ByteBuffer out = ByteBuffer.allocate(b.limit());
			for (ByteBuffer part : b.toByteBuffers())
				out.put(part.duplicate());
			return out.array();
		}
		finally
		{
			b.releaseResources();
		}
	}

	static CharSelectionInfo characters(boolean populated) throws Exception
	{
		CharSelectionInfo p = (CharSelectionInfo) allocate(CharSelectionInfo.class);
		field(p, "_loginName", "fixture-account");
		field(p, "_sessionId", 0x11223344);
		field(p, "_activeId", -1);
		List<CharacterInfoHolder> rows = new ArrayList<>();
		if (populated)
		{
			for (int i = 0; i < 2; i++)
			{
				CharacterInfoHolder h = (CharacterInfoHolder) allocate(CharacterInfoHolder.class);
				field(h, "_name", i == 0 ? "Hero" : "Тест");
				field(h, "_objectId", 0x10203040 + i);
				field(h, "_level", 76 + i);
				field(h, "_baseClassId", 88 + i);
				field(h, "_classId", 88 + i);
				field(h, "_race", i);
				field(h, "_sex", i);
				field(h, "_clanId", 19);
				field(h, "_sp", 0x100000003L + i);
				field(h, "_exp", 0x102030405060L + i);
				field(h, "_maxHp", 900);
				field(h, "_currentHp", 712.5);
				field(h, "_maxMp", 300);
				field(h, "_currentMp", 201.25);
				field(h, "_lastAccess", 1000L + i);
				field(h, "_accessLevel", i == 0 ? 0 : -1);
				field(h, "_hairColor", 3);
				field(h, "_face", 2);
				field(h, "_augmentationId", 123456);
				int[][] doll = new int[32][3];
				for (int slot = 0; slot < doll.length; slot++)
				{
					doll[slot][0] = 1000 + slot;
					doll[slot][1] = 2000 + slot;
					doll[slot][2] = 7;
				}
				field(h, "_paperdoll", doll);
				rows.add(h);
			}
		}
		field(p, "_characterPackages", rows);
		return p;
	}

	static FakePlayerStoreListBuy fakeStore() throws Exception
	{
		FakePlayerStoreListBuy p = (FakePlayerStoreListBuy) allocate(FakePlayerStoreListBuy.class);
		field(p, "_objectId", 1234);
		field(p, "_playerAdena", 900000);
		Class<?> row = Class.forName(FakePlayerStoreListBuy.class.getName() + "$Row");
		Object r = allocate(row);
		String[] names =
		{
			"itemObjectId",
			"itemId",
			"enchant",
			"sellable",
			"referencePrice",
			"bodyMask",
			"type2",
			"price",
			"wanted"
		};
		int[] values =
		{
			345,
			57,
			7,
			3,
			150,
			128,
			4,
			12345,
			2
		};
		for (int i = 0; i < names.length; i++)
			field(r, names[i], values[i]);
		field(p, "_rows", List.of(r));
		return p;
	}

	static Map<String, String> capture() throws Exception
	{
		Map<String, String> results = new TreeMap<>();
		TestClient c = client();
		byte[] key =
		{
			1,
			2,
			3,
			4,
			5,
			6,
			7,
			8,
			(byte) 0xc8,
			0x27,
			(byte) 0x93,
			1,
			(byte) 0xa1,
			0x6c,
			0x31,
			(byte) 0x97
		};
		ServerConfig.SERVER_ID = 3;
		for (boolean enabled : new boolean[]
		{
			false,
			true
		})
		{
			ServerConfig.PACKET_ENCRYPTION = enabled;
			results.put("key-" + enabled, HexFormat.of().formatHex(wire(new KeyPacket(key, 1), c, false)));
		}
		ServerConfig.PACKET_ENCRYPTION = true;
		results.put("login-fail", HexFormat.of().formatHex(wire(new LoginFail(7), c, false)));
		results.put("delete", HexFormat.of().formatHex(wire(new DeleteObject(0x11223344), c, false)));
		results.put("action-failed", HexFormat.of().formatHex(wire(ActionFailed.STATIC_PACKET, c, false)));
		results.put("characters-empty", HexFormat.of().formatHex(wire(characters(false), c, false)));
		results.put("characters-two", HexFormat.of().formatHex(wire(characters(true), c, false)));
		results.put("fake-store-buy", HexFormat.of().formatHex(wire(fakeStore(), c, false)));
		results.put("chat-unicode", HexFormat.of().formatHex(wire(new CreatureSay(null, ChatType.GENERAL, "Bot", "Hello Тест"), c, false)));
		DeleteObject shared = new DeleteObject(0x11223344);
		shared.sendInBroadcast();
		results.put("broadcast-first", HexFormat.of().formatHex(wire(shared, c, false)));
		results.put("broadcast-second", HexFormat.of().formatHex(wire(shared, client(), false)));
		Encryption enc = new Encryption();
		enc.setKey(key);
		field(c, "_encryption", enc);
		results.put("crypt-first-key", HexFormat.of().formatHex(wire(new KeyPacket(key, 1), c, true)));
		results.put("crypt-delete-one", HexFormat.of().formatHex(wire(shared, c, true)));
		results.put("crypt-delete-two", HexFormat.of().formatHex(wire(shared, c, true)));
		GamePacketHandler handler = new GamePacketHandler();
		for (ConnectionState state : ConnectionState.values())
		{
			c.setConnectionState(state);
			for (byte[] bytes : new byte[][]
			{
				{
					0
				},
				{
					8
				},
				{
					13
				},
				{
					14
				},
				{
					3
				},
				{
					1
				},
				{
					4
				},
				{
					(byte) 0xd0,
					13,
					0
				}
			})
			{
				ReadablePacket<GameClient> p = handler.handlePacket(ReadableBuffer.of(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)), c);
				results.put("dispatch-" + state + "-" + HexFormat.of().formatHex(bytes), p == null ? "null" : p.getClass().getName());
			}
		}
		return results;
	}

	public static void main(String[] args) throws Exception
	{
		Path fixture = Path.of(args[0]);
		Map<String, String> actual = capture();
		if (args.length > 1 && args[1].equals("--record"))
		{
			if (Files.exists(fixture))
				throw new AssertionError("Refusing to overwrite baseline");
			List<String> lines = new ArrayList<>();
			actual.forEach((k, v) -> lines.add(k + "=" + v));
			Files.createDirectories(fixture.getParent());
			Files.write(fixture, lines);
			System.out.println("Recorded " + actual.size() + " unmodified-core byte/dispatch fixtures");
			return;
		}
		Map<String, String> expected = new TreeMap<>();
		for (String line : Files.readAllLines(fixture))
		{
			int sep = line.indexOf('=');
			expected.put(line.substring(0, sep), line.substring(sep + 1));
		}
		if (!expected.equals(actual))
		{
			expected.forEach((k, v) ->
			{
				if (!v.equals(actual.get(k)))
					System.err.println("Mismatch: " + k);
			});
			throw new AssertionError("Interlude baseline changed");
		}
		System.out.println("PASS " + actual.size() + " Interlude byte/dispatch fixtures");
	}
}
