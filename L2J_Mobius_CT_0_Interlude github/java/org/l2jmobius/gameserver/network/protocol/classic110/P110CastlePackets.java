package org.l2jmobius.gameserver.network.protocol.classic110;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.List;
import java.util.function.IntFunction;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.config.FeatureConfig;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.managers.CHSiegeManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.residences.ClanHall;
import org.l2jmobius.gameserver.model.siege.Castle;
import org.l2jmobius.gameserver.model.siege.SiegeClan;
import org.l2jmobius.gameserver.model.siege.SiegeClanType;
import org.l2jmobius.gameserver.model.siege.clanhalls.SiegableHall;
import org.l2jmobius.gameserver.network.serverpackets.ObservationEnter;
import org.l2jmobius.gameserver.network.serverpackets.ObservationExit;
import org.l2jmobius.gameserver.network.serverpackets.SiegeAttackerList;
import org.l2jmobius.gameserver.network.serverpackets.SiegeDefenderList;
import org.l2jmobius.gameserver.network.serverpackets.SiegeInfo;

/** Classic siege windows and spectator mode: wire layouts only, native siege rules stay authoritative. */
public final class P110CastlePackets
{
	private P110CastlePackets()
	{
	}

	/** Classic request bodies are fixed-size 32-bit fields; anything else is malformed. */
	public static byte[] normalize(int opcode, byte[] body)
	{
		final int expected = switch (opcode)
		{
			case 0xAA, 0xC1 -> 0;
			case 0xAB, 0xAC -> 4;
			case 0xAF -> 8;
			case 0xAD, 0xAE -> 12;
			default -> -1;
		};
		if ((expected >= 0) && (body.length != expected))
		{
			throw new IllegalArgumentException("Invalid siege request length for opcode " + opcode);
		}
		return body;
	}

	public static void info(SiegeInfo packet, WritableBuffer b)
	{
		final Player viewer = (Player) value(packet, "_player");
		final Castle castle = (Castle) value(packet, "_castle");
		final IntFunction<Clan> clans = P110CastlePackets::clan;
		if (castle != null)
		{
			castleInfo(b, castle, viewer.getClanId(), viewer.isClanLeader(), clans, System.currentTimeMillis());
			return;
		}
		final ClanHall hall = (ClanHall) value(packet, "_hall");
		hallInfo(b, hall, viewer.getClanId(), viewer.isClanLeader(), clans, System.currentTimeMillis(), CHSiegeManager.getInstance().getSiegableHall(hall.getId()).getNextSiegeTime());
	}

	public static void attackers(SiegeAttackerList packet, WritableBuffer b)
	{
		final IntFunction<Clan> clans = P110CastlePackets::clan;
		final Castle castle = (Castle) value(packet, "_castle");
		if (castle != null)
		{
			attackers(b, castle.getResidenceId(), castle.getSiege().getAttackerClans(), clans);
			return;
		}
		final SiegableHall hall = (SiegableHall) value(packet, "_hall");
		attackers(b, hall.getId(), hall.getSiege().getAttackerClans(), clans);
	}

	public static void defenders(SiegeDefenderList packet, WritableBuffer b)
	{
		final Castle castle = (Castle) value(packet, "_castle");
		defenders(b, castle.getResidenceId(), castle.getOwnerId(), castle.isTimeRegistrationOver(), castle.getSiege().getDefenderClans(), castle.getSiege().getDefenderWaitingClans(), P110CastlePackets::clan);
	}

	public static void observeEnter(ObservationEnter packet, WritableBuffer b)
	{
		b.writeByte(0xEB);
		b.writeInt(intValue(packet, "_x"));
		b.writeInt(intValue(packet, "_y"));
		b.writeInt(intValue(packet, "_z"));
		b.writeInt(0); // Classic 2.5 sends two unnamed ints here (0, 0xC0).
		b.writeInt(0xC0);
	}

	public static void observeExit(ObservationExit packet, WritableBuffer b)
	{
		b.writeByte(0xEC);
		b.writeInt(intValue(packet, "_x"));
		b.writeInt(intValue(packet, "_y"));
		b.writeInt(intValue(packet, "_z"));
	}

	public static void castleInfo(WritableBuffer b, Castle castle, int viewerClanId, boolean viewerLeader, IntFunction<Clan> clans, long nowMillis)
	{
		b.writeByte(0xC9);
		b.writeInt(castle.getResidenceId());
		owner(b, castle.getOwnerId(), viewerClanId, viewerLeader, clans);
		b.writeInt((int) (nowMillis / 1000));
		if (!castle.isTimeRegistrationOver() && viewerLeader && (viewerClanId == castle.getOwnerId()))
		{
			final Calendar cal = Calendar.getInstance();
			cal.setTimeInMillis(castle.getSiegeDate().getTimeInMillis());
			cal.set(Calendar.MINUTE, 0);
			cal.set(Calendar.SECOND, 0);
			b.writeInt(0);
			b.writeInt(FeatureConfig.SIEGE_HOUR_LIST.size());
			for (int hour : FeatureConfig.SIEGE_HOUR_LIST)
			{
				cal.set(Calendar.HOUR_OF_DAY, hour);
				b.writeInt((int) (cal.getTimeInMillis() / 1000));
			}
		}
		else
		{
			b.writeInt((int) (castle.getSiegeDate().getTimeInMillis() / 1000));
			b.writeInt(0);
		}
	}

	public static void hallInfo(WritableBuffer b, ClanHall hall, int viewerClanId, boolean viewerLeader, IntFunction<Clan> clans, long nowMillis, long nextSiegeMillis)
	{
		b.writeByte(0xC9);
		b.writeInt(hall.getId());
		owner(b, hall.getOwnerId(), viewerClanId, viewerLeader, clans);
		b.writeInt((int) (nowMillis / 1000));
		b.writeInt((int) (nextSiegeMillis / 1000));
		b.writeInt(0); // No time choices for a siegable hall (same as native).
	}

	/** Owner block shared by castle and hall info: leader flag, owner id, then clan/leader/ally names. */
	private static void owner(WritableBuffer b, int ownerId, int viewerClanId, boolean viewerLeader, IntFunction<Clan> clans)
	{
		b.writeInt((ownerId == viewerClanId) && viewerLeader);
		b.writeInt(ownerId);
		final Clan owner = ownerId > 0 ? clans.apply(ownerId) : null;
		if (owner != null)
		{
			b.writeString(text(owner.getName()));
			b.writeString(text(owner.getLeaderName()));
			b.writeInt(owner.getAllyId());
			b.writeString(text(owner.getAllyName()));
		}
		else
		{
			// A registered owner id with no clan object would leave the native packet short; send the empty block instead.
			b.writeString("");
			b.writeString("");
			b.writeInt(0);
			b.writeString("");
		}
	}

	public static void attackers(WritableBuffer b, int residenceId, Collection<SiegeClan> attackers, IntFunction<Clan> clans)
	{
		final List<Clan> rows = new ArrayList<>();
		for (SiegeClan siegeClan : attackers)
		{
			final Clan clan = clans.apply(siegeClan.getClanId());
			if (clan != null)
			{
				rows.add(clan);
			}
		}
		b.writeByte(0xCA);
		b.writeInt(residenceId);
		b.writeInt(0);
		b.writeInt(1);
		b.writeInt(0);
		b.writeInt(rows.size());
		if (rows.isEmpty())
		{
			b.writeInt(0);
			return;
		}
		b.writeInt(rows.size());
		for (Clan clan : rows)
		{
			clanRow(b, clan);
			b.writeInt(clan.getAllyId());
			b.writeString(text(clan.getAllyName()));
			b.writeString(""); // Ally leader name: Classic 2.5 sends it empty for attackers too.
			b.writeInt(clan.getAllyCrestId());
		}
	}

	public static void defenders(WritableBuffer b, int residenceId, int ownerId, boolean registrationOver, Collection<SiegeClan> confirmed, Collection<SiegeClan> waiting, IntFunction<Clan> clans)
	{
		final Clan owner = ownerId != 0 ? clans.apply(ownerId) : null;
		final List<Clan> rows = new ArrayList<>();
		if (owner != null)
		{
			rows.add(owner);
		}
		for (SiegeClan siegeClan : confirmed)
		{
			final Clan clan = clans.apply(siegeClan.getClanId());
			if ((clan != null) && (clan != owner))
			{
				rows.add(clan);
			}
		}
		for (SiegeClan siegeClan : waiting)
		{
			final Clan clan = clans.apply(siegeClan.getClanId());
			if (clan != null)
			{
				rows.add(clan);
			}
		}
		b.writeByte(0xCB);
		b.writeInt(residenceId);
		b.writeInt(0);
		b.writeInt((owner != null) && registrationOver);
		b.writeInt(0);
		b.writeInt(rows.size());
		b.writeInt(rows.size());
		for (Clan clan : rows)
		{
			clanRow(b, clan);
			if (clan == owner)
			{
				b.writeInt(SiegeClanType.OWNER.ordinal() + 1);
			}
			else if (confirmed.stream().anyMatch(defender -> defender.getClanId() == clan.getId()))
			{
				b.writeInt(SiegeClanType.DEFENDER.ordinal() + 1);
			}
			else
			{
				b.writeInt(SiegeClanType.DEFENDER_PENDING.ordinal() + 1);
			}
			b.writeInt(clan.getAllyId());
			if (clan.getAllyId() != 0)
			{
				final Clan allyLeader = clans.apply(clan.getAllyId());
				b.writeString(text(clan.getAllyName()));
				b.writeString(allyLeader == null ? "" : text(allyLeader.getLeaderName()));
				b.writeInt(clan.getAllyCrestId());
			}
			else
			{
				b.writeString("");
				b.writeString("");
				b.writeInt(0);
			}
		}
	}

	private static void clanRow(WritableBuffer b, Clan clan)
	{
		b.writeInt(clan.getId());
		b.writeString(text(clan.getName()));
		b.writeString(text(clan.getLeaderName()));
		b.writeInt(clan.getCrestId());
		b.writeInt(0); // Signed-up time is not stored by the server.
	}

	private static Clan clan(int id)
	{
		return ClanTable.getInstance().getClan(id);
	}

	private static String text(String value)
	{
		return value == null ? "" : value;
	}
}
