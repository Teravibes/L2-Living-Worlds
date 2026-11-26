package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HexFormat;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.commons.network.ResourcePool;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.commons.network.internal.InternalWritableBuffer;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.loginserver.SessionKey;

public final class P110AuthWireTest
{
	public static void main(String[] args) throws ReflectiveOperationException
	{
		final ByteBuffer lobby = ByteBuffer.allocate(104).order(ByteOrder.LITTLE_ENDIAN);
		for (int i = 0; i < lobby.capacity(); i++)
		{
			lobby.put((byte) (i + 1));
		}
		lobby.flip();
		final Class<?> input = Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110LobbyInput");
		final byte[] nativeBody = (byte[]) input.getDeclaredMethod("enterWorld", ReadableBuffer.class).invoke(null, ReadableBuffer.of(lobby));
		check(nativeBody.length == 104, "EnterWorld CT0 body length");
		check(Arrays.equals(Arrays.copyOfRange(nativeBody, 84, 104), Arrays.copyOfRange(lobby.array(), 0, 20)), "EnterWorld CT0 tracer offset");

		final byte[] authFrame = HexFormat.of().parseHex("41000000160000000b000000210000002c000000");
		final Object auth = input.getDeclaredMethod("auth", ReadableBuffer.class).invoke(null, buffer(authFrame));
		check(auth.getClass().getDeclaredMethod("account").invoke(auth).equals("a"), "canonical auth account");
		final Object keys = auth.getClass().getDeclaredMethod("keys").invoke(auth);
		check(keys.getClass().getField("playOkID1").getInt(keys) == 11, "play key 1 order");
		check(keys.getClass().getField("playOkID2").getInt(keys) == 22, "play key 2 order");
		check(keys.getClass().getField("loginOkID1").getInt(keys) == 33, "login key 1 order");
		check(keys.getClass().getField("loginOkID2").getInt(keys) == 44, "login key 2 order");
		try
		{
			input.getDeclaredMethod("auth", ReadableBuffer.class).invoke(null, buffer(Arrays.copyOf(authFrame, authFrame.length - 1)));
			throw new AssertionError("Accepted a truncated authentication frame");
		}
		catch (java.lang.reflect.InvocationTargetException e)
		{
			check(e.getCause() instanceof IllegalArgumentException, "truncated authentication frame rejected");
		}

		final Class<?> exchange = Class.forName("org.l2jmobius.loginserver.network.protocol.classic110.P110SessionExchange");
		final var matches = exchange.getDeclaredMethod("matches", SessionKey.class, SessionKey.class);
		final SessionKey session = new SessionKey(33, 44, 11, 22);
		check((boolean) matches.invoke(null, session, new SessionKey(33, 44, 11, 22)), "all four keys accepted");
		for (SessionKey altered : new SessionKey[]
		{
			new SessionKey(0, 44, 11, 22), new SessionKey(33, 0, 11, 22), new SessionKey(33, 44, 0, 22), new SessionKey(33, 44, 11, 0)
		})
		{
			check(!(boolean) matches.invoke(null, session, altered), "reject a mismatch in each key");
		}

		final byte[] key = HexFormat.of().parseHex("04e9e5534aed05abc8279301a16c3197");
		ServerConfig.SERVER_ID = 1;
		final Class<?> keyPacket = Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110KeyPacket");
		final Object packet = keyPacket.getDeclaredConstructor(byte[].class).newInstance(key);
		final InternalWritableBuffer data = InternalWritableBuffer.arrayBacked(new ResourcePool(), keyPacket);
		try
		{
			keyPacket.getMethod("writeImpl", org.l2jmobius.gameserver.network.GameClient.class, WritableBuffer.class).invoke(packet, null, data);
			final byte[] bytes = new byte[data.position()];
			for (int i = 0; i < bytes.length; i++)
			{
				bytes[i] = data.readByte(i);
			}
			check(HexFormat.of().formatHex(bytes).equals("2e0104e9e5534aed05ab0100000001000000010000000001"), "donor bootstrap body");
		}
		finally
		{
			data.releaseResources();
		}
		System.out.println("P110 auth wire fixtures passed");
	}

	private static ReadableBuffer buffer(byte[] bytes)
	{
		return ReadableBuffer.of(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN));
	}

	private static void check(boolean condition, String description)
	{
		if (!condition)
		{
			throw new AssertionError(description);
		}
	}
}
