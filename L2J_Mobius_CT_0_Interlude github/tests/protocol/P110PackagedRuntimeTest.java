package org.l2jmobius.gameserver.network;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.jar.JarFile;

/** Exercises the shipped server JARs without the other server or build/bin on their classpath. */
public final class P110PackagedRuntimeTest
{
	public static void main(String[] args) throws Exception
	{
		final Path libs = Path.of(args[0]);
		final var dependencies = new ArrayList<URL>();
		try (var files = Files.list(libs))
		{
			for (Path file : files.filter(p -> p.toString().endsWith(".jar")).toList())
			{
				if (!file.getFileName().toString().endsWith("Server.jar"))
				{
					dependencies.add(file.toUri().toURL());
				}
			}
		}
		final var failures = new ArrayList<Throwable>();
		for (String server : new String[] {"GameServer", "LoginServer"})
		{
			final var urls = new ArrayList<>(dependencies);
			urls.add(libs.resolve(server + ".jar").toUri().toURL());
			try (var loader = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader()))
			{
				try (var jar = new JarFile(libs.resolve(server + ".jar").toFile()))
				{
					for (String name : jar.stream().map(entry -> entry.getName())
						.filter(name -> name.contains("/classic110/") && name.endsWith(".class")).toList())
					{
						final Class<?> type = loader.loadClass(name.substring(0, name.length() - 6).replace('/', '.'));
						type.getDeclaredMethods();
						type.getDeclaredConstructors();
						type.getDeclaredFields();
					}
				}
				final Class<?> codec = loader.loadClass("org.l2jmobius.commons.network.protocol.classic110.P110SessionCodec");
				final Class<?> packet = loader.loadClass("org.l2jmobius.commons.network.base.BaseWritablePacket");
				final long id = 0x0102030405060708L;
				final Object request = codec.getMethod("request", long.class, String.class, int.class, int.class, int.class, int.class)
					.invoke(null, id, "a", 33, 44, 11, 22);
				final byte[] requestBytes = (byte[]) packet.getMethod("getSendableBytes").invoke(request);
				checkBody(requestBytes, "0c0807060504030201210000002c0000000b0000001600000061000000");
				final Object parsed = codec.getMethod("readRequest", byte[].class).invoke(null, padded(requestBytes));
				if (parsed == null || !parsed.getClass().getMethod("account").invoke(parsed).equals("a")
					|| !parsed.getClass().getMethod("id").invoke(parsed).equals(id)) throw new AssertionError("Request round trip");
				for (String field : new String[] {"login1", "login2", "play1", "play2"})
				{
					final int expected = switch (field) {case "login1" -> 33; case "login2" -> 44; case "play1" -> 11; default -> 22;};
					if (!parsed.getClass().getMethod(field).invoke(parsed).equals(expected)) throw new AssertionError("Key order: " + field);
				}
				for (boolean accepted : new boolean[] {true, false})
				{
					final Object response = codec.getMethod("response", long.class, String.class, boolean.class).invoke(null, id, "a", accepted);
					final byte[] bytes = (byte[]) packet.getMethod("getSendableBytes").invoke(response);
					checkBody(bytes, "070807060504030201" + (accepted ? "01" : "00") + "61000000");
					final Object result = codec.getMethod("readResponse", byte[].class).invoke(null, padded(bytes));
					if (result == null || !result.getClass().getMethod("accepted").invoke(result).equals(accepted)) throw new AssertionError("Response round trip");
				}
				if (codec.getMethod("readRequest", byte[].class).invoke(null, new byte[0]) != null) throw new AssertionError("Truncated request accepted");
				if (server.equals("GameServer"))
				{
					final Class<?> auth = loader.loadClass("org.l2jmobius.gameserver.network.protocol.classic110.P110Authentication");
					final Class<?> login = loader.loadClass("org.l2jmobius.gameserver.LoginServerThread");
					auth.getMethod("handleResponse", login, byte[].class).invoke(null, null, new byte[0]);
				}
				else
				{
					loader.loadClass("org.l2jmobius.loginserver.network.protocol.classic110.P110SessionExchange").getDeclaredMethods();
				}
				System.out.println(server + " isolated P110 authentication linkage passed");
			}
			catch (Throwable failure)
			{
				failures.add(failure);
				System.err.println(server + ": " + failure);
				if (failure.getCause() != null) System.err.println(failure.getCause());
			}
		}
		if (!failures.isEmpty()) throw new AssertionError("Packaged runtime failures: " + failures.size(), failures.getFirst());
	}

	private static void checkBody(byte[] bytes, String expected)
	{
		if (!HexFormat.of().formatHex(Arrays.copyOfRange(bytes, 2, bytes.length)).equals(expected)) throw new AssertionError("Authentication wire changed");
	}

	private static byte[] padded(byte[] bytes)
	{
		final int bodyLength = bytes.length - 2;
		final byte[] result = new byte[(bodyLength + 4 + 7) & ~7];
		System.arraycopy(bytes, 2, result, 0, bodyLength);
		return result;
	}
}
