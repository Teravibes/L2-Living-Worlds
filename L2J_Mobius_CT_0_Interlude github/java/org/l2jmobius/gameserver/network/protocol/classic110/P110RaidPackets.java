package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.IntFunction;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.managers.GrandBossManager;
import org.l2jmobius.gameserver.managers.RaidBossSpawnManager;
import org.l2jmobius.gameserver.model.actor.enums.npc.RaidBossStatus;
import org.l2jmobius.gameserver.network.GameClient;

/** Read-only Classic map availability, using the native raid and epic managers. */
public final class P110RaidPackets
{
	public static final int MAX_RAIDS = 500;

	private P110RaidPackets()
	{
	}

	/** The client iterates at most 500 map records and sends count followed by NPC IDs. */
	public static List<Integer> request(byte[] body)
	{
		if ((body.length < Integer.BYTES) || (body.length > Integer.BYTES * (MAX_RAIDS + 1)))
		{
			throw new IllegalArgumentException("Invalid raid list size");
		}
		final ByteBuffer input = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		final int count = input.getInt();
		if ((count < 0) || (count > MAX_RAIDS) || (input.remaining() != count * Integer.BYTES))
		{
			throw new IllegalArgumentException("Invalid raid list count");
		}
		final LinkedHashSet<Integer> ids = new LinkedHashSet<>();
		for (int i = 0; i < count; i++)
		{
			final int id = input.getInt();
			if (id <= 0)
			{
				throw new IllegalArgumentException("Invalid raid NPC id");
			}
			ids.add(id);
		}
		return List.copyOf(ids);
	}

	/** Unknown/dead ordinary raids cannot become available through an epic fallback. */
	public static List<Integer> availableIds(List<Integer> requested, IntFunction<RaidBossStatus> raids, IntFunction<Integer> epics)
	{
		final List<Integer> available = new ArrayList<>();
		for (int id : new LinkedHashSet<>(requested))
		{
			final RaidBossStatus status = raids.apply(id);
			if ((status == RaidBossStatus.ALIVE) || ((status == RaidBossStatus.UNDEFINED) && Integer.valueOf(0).equals(epics.apply(id))))
			{
				available.add(id);
			}
		}
		return List.copyOf(available);
	}

	public static void reply(GameClient client, List<Integer> requested)
	{
		if (client.getPlayer() == null)
		{
			return;
		}
		if (requested.isEmpty())
		{
			client.sendPacket(spawnInfo(List.of()));
			return;
		}
		final RaidBossSpawnManager raids = RaidBossSpawnManager.getInstance();
		final GrandBossManager epics = GrandBossManager.getInstance();
		client.sendPacket(spawnInfo(availableIds(requested, raids::getRaidBossStatusId,
			id -> epics.getStatSet(id) == null ? null : epics.getStatus(id))));
	}

	/** FE:1B9 contains only the count and NPC IDs available at query time. */
	public static P110ServerPacket spawnInfo(List<Integer> values)
	{
		final List<Integer> ids = List.copyOf(values);
		return new P110ServerPacket()
		{
			@Override
			public void writeImpl(GameClient client, WritableBuffer buffer)
			{
				buffer.writeByte(0xFE);
				buffer.writeShort(0x1B9);
				buffer.writeInt(ids.size());
				for (int id : ids)
				{
					buffer.writeInt(id);
				}
			}
		};
	}
}
