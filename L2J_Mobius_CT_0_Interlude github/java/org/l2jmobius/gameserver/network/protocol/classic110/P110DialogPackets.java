package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.network.serverpackets.ConfirmDlg;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;

/** P110 confirmation dialogs keep native message ids, timers and requester correlation. */
public final class P110DialogPackets
{
	private P110DialogPackets() { }

	public static byte[] answer(byte[] body)
	{
		if (body.length != 12) throw new IllegalArgumentException("Invalid P110 dialog answer length");
		final var input = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		final int messageId = input.getInt(), answer = input.getInt();
		if ((messageId < 1) || (answer < 0) || (answer > 1))
			throw new IllegalArgumentException("Invalid P110 dialog answer fields");
		return body;
	}

	public static void write(ConfirmDlg packet, WritableBuffer buffer)
	{
		final var message = packet.getSystemMessage();
		final var params = message.getParams();
		buffer.writeByte(0xF3);
		buffer.writeInt(message.getId());
		buffer.writeInt(params.length);
		for (var param : params)
		{
			buffer.writeInt(param.getType());
			switch (param.getType())
			{
				case SystemMessage.TYPE_TEXT, SystemMessage.TYPE_PLAYER_NAME -> buffer.writeString(param.getStringValue());
				case SystemMessage.TYPE_LONG_NUMBER -> buffer.writeLong(param.getLongValue());
				case SystemMessage.TYPE_ELEMENT_NAME -> buffer.writeByte(param.getIntValue());
				case SystemMessage.TYPE_CASTLE_NAME, SystemMessage.TYPE_INSTANCE_NAME, SystemMessage.TYPE_SYSTEM_STRING -> buffer.writeShort(param.getIntValue());
				case SystemMessage.TYPE_INT_NUMBER, SystemMessage.TYPE_NPC_NAME, SystemMessage.TYPE_ITEM_NAME, SystemMessage.TYPE_DOOR_NAME -> buffer.writeInt(param.getIntValue());
				case SystemMessage.TYPE_SKILL_NAME ->
				{
					final int[] skill = param.getIntArrayValue();
					buffer.writeInt(skill[0]); buffer.writeShort(skill[1]); buffer.writeShort(0);
				}
				case SystemMessage.TYPE_ZONE_NAME ->
				{
					for (int coordinate : param.getIntArrayValue()) buffer.writeInt(coordinate);
				}
				default -> throw new IllegalArgumentException("Unsupported native dialog parameter " + param.getType());
			}
		}
		buffer.writeInt(P110Fields.intValue(packet, "_time"));
		buffer.writeInt(P110Fields.intValue(packet, "_requesterId"));
	}
}
