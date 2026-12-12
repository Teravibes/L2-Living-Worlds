package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * A Classic hotbar request (0x3D register, 0x3F delete) that P110ShortcutInput refuses is answered with ActionFailed instead
 * of closing the connection, and its fields and the reason are logged (at most once per client every 5 seconds) so the
 * shortcut kind the client sent can be read from the server log.
 */
public final class P110ShortcutDiagnostics
{
	private static final Logger LOGGER = Logger.getLogger(P110ShortcutDiagnostics.class.getName());
	private static final Map<GameClient, Long> LAST_LOG = new WeakHashMap<>();
	private static final long LOG_INTERVAL_NANOS = 5_000_000_000L;

	private P110ShortcutDiagnostics()
	{
	}

	/** @return whether the opcode is a shortcut register (0x3D) or delete (0x3F) request */
	public static boolean isRequest(int opcode)
	{
		return (opcode == 0x3D) || (opcode == 0x3F);
	}

	/**
	 * Logs a refused shortcut request, at most once per client every 5 seconds.
	 * @param client the client
	 * @param opcode the request's opcode
	 * @param body the request body (after the opcode)
	 * @param reason why it was refused
	 */
	public static void refused(GameClient client, int opcode, byte[] body, RuntimeException reason)
	{
		final long now = System.nanoTime();
		synchronized (LAST_LOG)
		{
			final Long last = LAST_LOG.get(client);
			if ((last != null) && ((now - last) < LOG_INTERVAL_NANOS))
			{
				return;
			}
			LAST_LOG.put(client, now);
		}
		LOGGER.warning(describe(client, opcode, body, reason));
	}

	public static String describe(GameClient client, int opcode, byte[] body, RuntimeException reason)
	{
		final StringBuilder sb = new StringBuilder(384);
		sb.append("P110 shortcut refused: opcode=").append(Integer.toHexString(opcode));
		sb.append(" bytes=").append(body.length + 1).append(" bodyBytes=").append(body.length);
		sb.append(" state=").append(client.getConnectionState());
		final Player player = client.getPlayer();
		sb.append(" dead=").append((player == null) ? "unavailable" : Boolean.toString(player.isDead()));
		final ByteBuffer input = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		if (opcode == 0x3D)
		{
			integer(sb, input, "type", 0);
			integer(sb, input, "slot", 4);
			integer(sb, input, "id", 8);
			sb.append(" level=").append((body.length >= 14) ? Integer.toString(Short.toUnsignedInt(input.getShort(12))) : "missing");
			sb.append(" subLevel=").append((body.length >= 16) ? Integer.toString(Short.toUnsignedInt(input.getShort(14))) : "missing");
			integer(sb, input, "owner", 16);
			integer(sb, input, "extra0", 20);
			integer(sb, input, "extra1", 24);
		}
		else if (opcode == 0x3F)
		{
			integer(sb, input, "slot", 0);
		}
		String message = reason.getMessage();
		if (message == null)
		{
			message = "no message";
		}
		message = message.replace('\r', ' ').replace('\n', ' ');
		sb.append(" reason=").append(reason.getClass().getSimpleName()).append(':').append(message, 0, Math.min(160, message.length()));
		return sb.toString();
	}

	private static void integer(StringBuilder sb, ByteBuffer input, String name, int offset)
	{
		sb.append(' ').append(name).append('=').append((input.limit() >= (offset + 4)) ? Integer.toString(input.getInt(offset)) : "missing");
	}
}
