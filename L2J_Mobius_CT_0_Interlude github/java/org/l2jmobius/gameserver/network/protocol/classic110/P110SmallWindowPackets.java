package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.data.sql.ClanHallTable;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.residences.AuctionableHall;
import org.l2jmobius.gameserver.network.serverpackets.*;
import org.l2jmobius.gameserver.network.serverpackets.ExCursedWeaponLocation.CursedWeaponInfo;

/** Small Classic windows (race track, ping, boss record, town map, dice, calculator, mail, cursed weapons, clan hall list) and the owner's no-kick list. */
public final class P110SmallWindowPackets
{
	/**
	 * Owner decision: these windows are not supported on Classic. The native packet is dropped for a Classic recipient
	 * (the window just does not open) instead of failing the missing-codec check and disconnecting the player.
	 */
	public static final Set<Class<?>> UNSUPPORTED = Set.of(
		PackageSendableList.class, PackageToList.class, ShopPreviewList.class, ShopPreviewInfo.class,
		ExPledgeEmblem.class, SSQStatus.class, ShowXMasSeal.class, ExShowSlideshowKamael.class,
		ExServerPrimitive.class, Snoop.class, SunRise.class, SunSet.class, AdminForgePacket.class, ExColosseumFenceInfo.class);

	private P110SmallWindowPackets()
	{
	}

	private static void extended(WritableBuffer buffer, int id)
	{
		buffer.writeByte(0xFE);
		buffer.writeShort(id);
	}

	/** Classic layout: the native trailing int per racer is not part of it. */
	public static void monRace(MonRaceInfo packet, WritableBuffer buffer)
	{
		final int first = P110Fields.intValue(packet, "_unknown1");
		final Npc[] monsters = (Npc[]) P110Fields.value(packet, "_monsters");
		final int[][] speeds = (int[][]) P110Fields.value(packet, "_speeds");
		buffer.writeByte(0xE3);
		buffer.writeInt(first);
		buffer.writeInt(P110Fields.intValue(packet, "_unknown2"));
		buffer.writeInt(8);
		for (int i = 0; i < 8; i++)
		{
			buffer.writeInt(monsters[i].getObjectId());
			buffer.writeInt(monsters[i].getTemplate().getDisplayId() + 1000000);
			buffer.writeInt(14107);
			buffer.writeInt(181875 + (58 * (7 - i)));
			buffer.writeInt(-3566);
			buffer.writeInt(12080);
			buffer.writeInt(181875 + (58 * (7 - i)));
			buffer.writeInt(-3566);
			buffer.writeDouble(monsters[i].getTemplate().getCollisionHeight());
			buffer.writeDouble(monsters[i].getTemplate().getCollisionRadius());
			buffer.writeInt(120);
			for (int j = 0; j < 20; j++)
			{
				buffer.writeByte(first == 0 ? speeds[i][j] : 0);
			}
		}
	}

	public static void netPing(NetPing packet, WritableBuffer buffer)
	{
		buffer.writeByte(0xD9);
		buffer.writeInt(P110Fields.intValue(packet, "_time"));
	}

	@SuppressWarnings("unchecked")
	public static void bossRecord(ExGetBossRecord packet, WritableBuffer buffer)
	{
		final Map<Integer, Integer> records = (Map<Integer, Integer>) P110Fields.value(packet, "_bossRecordInfo");
		extended(buffer, 0x34);
		buffer.writeInt(P110Fields.intValue(packet, "_ranking"));
		buffer.writeInt(P110Fields.intValue(packet, "_totalPoints"));
		if (records == null)
		{
			// Classic layout for no record: list size 0 plus three more zero ints, as upstream writes it.
			for (int i = 0; i < 4; i++)
			{
				buffer.writeInt(0);
			}
			return;
		}
		buffer.writeInt(records.size());
		for (Map.Entry<Integer, Integer> entry : records.entrySet())
		{
			buffer.writeInt(entry.getKey());
			buffer.writeInt(entry.getValue());
			buffer.writeInt(0);
		}
	}

	public static void townMap(ShowTownMap packet, WritableBuffer buffer)
	{
		buffer.writeByte(0xEA);
		buffer.writeString((String) P110Fields.value(packet, "_texture"));
		buffer.writeInt(P110Fields.intValue(packet, "_x"));
		buffer.writeInt(P110Fields.intValue(packet, "_y"));
	}

	public static void dice(Dice packet, WritableBuffer buffer)
	{
		buffer.writeByte(0xDA);
		for (String field : new String[] {"_objectId", "_itemId", "_number", "_x", "_y", "_z"})
		{
			buffer.writeInt(P110Fields.intValue(packet, field));
		}
	}

	public static void calculator(ShowCalculator packet, WritableBuffer buffer)
	{
		buffer.writeByte(0xE2);
		buffer.writeInt(P110Fields.intValue(packet, "_calculatorId"));
	}

	public static void mailArrived(WritableBuffer buffer)
	{
		extended(buffer, 0x2E);
	}

	@SuppressWarnings("unchecked")
	public static void cursedList(ExCursedWeaponList packet, WritableBuffer buffer)
	{
		final List<Integer> ids = (List<Integer>) P110Fields.value(packet, "_cursedWeaponIds");
		extended(buffer, 0x47);
		buffer.writeInt(ids.size());
		for (int id : ids)
		{
			buffer.writeInt(id);
		}
	}

	/** Classic writes one zero int for an empty list (native writes two; the native handler never sends an empty one). */
	@SuppressWarnings("unchecked")
	public static void cursedLocation(ExCursedWeaponLocation packet, WritableBuffer buffer)
	{
		final List<CursedWeaponInfo> weapons = (List<CursedWeaponInfo>) P110Fields.value(packet, "_cursedWeaponInfo");
		extended(buffer, 0x48);
		buffer.writeInt(weapons.size());
		for (CursedWeaponInfo weapon : weapons)
		{
			buffer.writeInt(weapon.id);
			buffer.writeInt(weapon.activated);
			buffer.writeInt(weapon.pos.getX());
			buffer.writeInt(weapon.pos.getY());
			buffer.writeInt(weapon.pos.getZ());
		}
	}

	/** Same rows and type value as the native Interlude packet (auctionable halls); only the opcode differs. */
	public static void agitInfo(ExShowAgitInfo packet, WritableBuffer buffer)
	{
		agitRows(ClanHallTable.getInstance().getAllAuctionableClanHalls(), id ->
		{
			final Clan clan = ClanTable.getInstance().getClan(id);
			return clan == null ? null : new String[] {clan.getName(), clan.getLeaderName()};
		}, buffer);
	}

	/** Public so the test can feed it without the clan-hall database. The owner lookup returns {clan name, leader name}, or null for a hall without an owner. */
	public static void agitRows(Map<Integer, AuctionableHall> halls, IntFunction<String[]> owners, WritableBuffer buffer)
	{
		extended(buffer, 0x16);
		buffer.writeInt(halls.size());
		for (AuctionableHall hall : halls.values())
		{
			final String[] owner = hall.getOwnerId() <= 0 ? null : owners.apply(hall.getOwnerId());
			buffer.writeInt(hall.getId());
			buffer.writeString(owner == null ? "" : owner[0]);
			buffer.writeString(owner == null ? "" : owner[1]);
			buffer.writeInt(hall.getGrade() < 1 ? 1 : 0);
		}
	}

	/** Extended (D0:xx) request bodies: the three list requests are empty, the boss record request is one int. */
	public static byte[] normalize(int opcode, byte[] body)
	{
		final int expected = switch (opcode)
		{
			case 0x2A, 0x2B, 0x3B -> 0;
			case 0x3D -> Integer.BYTES;
			default -> -1;
		};
		if ((expected >= 0) && (body.length != expected))
		{
			throw new IllegalArgumentException("Invalid P110 small-window request length");
		}
		return body;
	}
}
