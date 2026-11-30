package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.clientpackets.AllyDismiss;
import org.l2jmobius.gameserver.network.clientpackets.AllyLeave;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.RequestAllyInfo;
import org.l2jmobius.gameserver.network.clientpackets.RequestAnswerJoinAlly;
import org.l2jmobius.gameserver.network.clientpackets.RequestAnswerJoinPledge;
import org.l2jmobius.gameserver.network.clientpackets.RequestDismissAlly;
import org.l2jmobius.gameserver.network.clientpackets.RequestJoinAlly;
import org.l2jmobius.gameserver.network.clientpackets.RequestJoinPledge;
import org.l2jmobius.gameserver.network.clientpackets.RequestOustPledgeMember;
import org.l2jmobius.gameserver.network.clientpackets.RequestPledgeExtendedInfo;
import org.l2jmobius.gameserver.network.clientpackets.RequestPledgeInfo;
import org.l2jmobius.gameserver.network.clientpackets.RequestPledgeMemberInfo;
import org.l2jmobius.gameserver.network.clientpackets.RequestPledgeMemberList;
import org.l2jmobius.gameserver.network.clientpackets.RequestPledgeMemberPowerInfo;
import org.l2jmobius.gameserver.network.clientpackets.RequestPledgePower;
import org.l2jmobius.gameserver.network.clientpackets.RequestPledgePowerGradeList;
import org.l2jmobius.gameserver.network.clientpackets.RequestPledgeReorganizeMember;
import org.l2jmobius.gameserver.network.clientpackets.RequestPledgeSetAcademyMaster;
import org.l2jmobius.gameserver.network.clientpackets.RequestPledgeSetMemberPowerGrade;
import org.l2jmobius.gameserver.network.clientpackets.RequestPledgeWarList;
import org.l2jmobius.gameserver.network.clientpackets.RequestReplyStartPledgeWar;
import org.l2jmobius.gameserver.network.clientpackets.RequestReplyStopPledgeWar;
import org.l2jmobius.gameserver.network.clientpackets.RequestReplySurrenderPledgeWar;
import org.l2jmobius.gameserver.network.clientpackets.RequestSetAllyCrest;
import org.l2jmobius.gameserver.network.clientpackets.RequestSetPledgeCrest;
import org.l2jmobius.gameserver.network.clientpackets.RequestStartPledgeWar;
import org.l2jmobius.gameserver.network.clientpackets.RequestStopPledgeWar;
import org.l2jmobius.gameserver.network.clientpackets.RequestSurrenderPledgeWar;
import org.l2jmobius.gameserver.network.clientpackets.RequestWithdrawalPledge;

/**
 * Donor P110 clan/alliance request schemas, delegated to the existing native authorization and operations.
 * Only wire framing is checked here. Clan ranks, pledge types (including Academy -1), invitation state,
 * leader privileges, war rules and crest permissions remain native decisions.
 * Large crest/chunk requests and Classic recruitment/bonus systems have no adapted reply path.
 */
public final class P110ClanInput
{
	private static final int MAX_NAME_UNITS = 64;

	private P110ClanInput()
	{
	}

	public static ClientPacket world(int opcode)
	{
		return switch (opcode)
		{
			case 0x03 -> new RequestStartPledgeWar();
			case 0x04 -> new RequestReplyStartPledgeWar();
			case 0x05 -> new RequestStopPledgeWar();
			case 0x06 -> new RequestReplyStopPledgeWar();
			case 0x07 -> new RequestSurrenderPledgeWar();
			case 0x08 -> new RequestReplySurrenderPledgeWar();
			case 0x09 -> new RequestSetPledgeCrest();
			case 0x26 -> new RequestJoinPledge();
			case 0x27 -> new RequestAnswerJoinPledge();
			case 0x28 -> new RequestWithdrawalPledge();
			case 0x29 -> new RequestOustPledgeMember();
			case 0x2E -> new RequestAllyInfo();
			case 0x4D -> new RequestPledgeMemberList();
			case 0x65 -> new RequestPledgeInfo();
			case 0x66 -> new RequestPledgeExtendedInfo();
			case 0x8C -> new RequestJoinAlly();
			case 0x8D -> new RequestAnswerJoinAlly();
			case 0x8E -> new AllyLeave();
			case 0x8F -> new AllyDismiss();
			case 0x90 -> new RequestDismissAlly();
			case 0x91 -> new RequestSetAllyCrest();
			case 0xCC -> new RequestPledgePower();
			default -> null;
		};
	}

	public static ClientPacket extended(int opcode)
	{
		return switch (opcode)
		{
			case 0x12 -> new RequestPledgeSetAcademyMaster();
			case 0x13 -> new RequestPledgePowerGradeList();
			case 0x14 -> new RequestPledgeMemberPowerInfo();
			case 0x15 -> new RequestPledgeSetMemberPowerGrade();
			case 0x16 -> new RequestPledgeMemberInfo();
			case 0x17 -> new RequestPledgeWarList();
			case 0x2C -> new RequestPledgeReorganizeMember();
			case 0xB9 -> new RequestJoinPledge();
			default -> null;
		};
	}

	/** Schemas match native Interlude, including the four-byte clan id in RequestPledgeInfo. */
	public static byte[] normalize(int opcode, byte[] body)
	{
		final ByteBuffer input = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		switch (opcode)
		{
			case 0x03, 0x05, 0x07, 0x29, 0x66, 0x8F -> name(input);
			case 0x04, 0x06, 0x08 ->
			{
				name(input);
				input.getInt();
			}
			case 0x09 -> crest(input, 256);
			case 0x26 -> integers(input, 2);
			case 0x27, 0x65, 0x8C, 0x8D -> input.getInt();
			case 0x28, 0x2E, 0x4D, 0x8E, 0x90 ->
			{
				// Empty donor and native bodies.
			}
			case 0x91 -> crest(input, 192);
			case 0xCC ->
			{
				input.getInt(); // Rank; native rules apply.
				if (input.getInt() == 2)
				{
					input.getInt(); // Preserve privilege bits for the native permission checks.
				}
			}
			default ->
			{
				return body;
			}
		}
		complete(input);
		return body;
	}

	public static byte[] normalizeExtended(int opcode, byte[] body)
	{
		final ByteBuffer input = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		switch (opcode)
		{
			case 0x12 ->
			{
				input.getInt();
				name(input);
				name(input);
			}
			case 0x13 ->
			{
				// Empty donor and native bodies.
			}
			case 0x14, 0x16 ->
			{
				input.getInt();
				name(input);
			}
			case 0x15 ->
			{
				name(input);
				input.getInt();
			}
			case 0x17 -> integers(input, 2);
			case 0xB9 ->
			{
				final String playerName = name(input);
				final int pledgeType = input.getInt();
				complete(input); // Validate before resolving any world state.
				int objectId = 0;
				// World.getPlayer(String) can query the database for unknown names. Only online targets qualify.
				for (Player player : World.getInstance().getPlayers())
				{
					if ((player != null) && playerName.equalsIgnoreCase(player.getName()))
					{
						objectId = player.getObjectId();
						break;
					}
				}
				return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(objectId).putInt(pledgeType).array();
			}
			case 0x2C ->
			{
				input.getInt();
				name(input);
				input.getInt();
				name(input);
			}
			default ->
			{
				return body;
			}
		}
		complete(input);
		return body;
	}

	private static void integers(ByteBuffer input, int count)
	{
		for (int i = 0; i < count; i++)
		{
			input.getInt();
		}
	}

	private static String name(ByteBuffer input)
	{
		final StringBuilder result = new StringBuilder();
		for (int units = 0; units <= MAX_NAME_UNITS; units++)
		{
			final char unit = input.getChar();
			if (unit == 0)
			{
				return result.toString();
			}
			result.append(unit);
		}
		throw new IllegalArgumentException("P110 clan name exceeds bound");
	}

	private static void crest(ByteBuffer input, int maximum)
	{
		final int length = input.getInt();
		if ((length < 0) || (length > maximum) || (input.remaining() != length))
		{
			throw new IllegalArgumentException("Invalid P110 crest upload length");
		}
		input.position(input.limit());
	}

	private static void complete(ByteBuffer input)
	{
		if (input.hasRemaining())
		{
			throw new IllegalArgumentException("Trailing P110 clan request data");
		}
	}
}
