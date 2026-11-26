package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.Locale;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.commons.util.StringUtil;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.data.xml.FakePlayerData;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.CharSelectionInfo;

final class P110Lobby
{
	private P110Lobby()
	{
	}

	static void refresh(GameClient client)
	{
		final CharSelectionInfo selection = new CharSelectionInfo(client.getAccountName(), client.getSessionId().playOkID1);
		client.setCharSelection(selection.getCharInfo());
		client.sendPacket(selection);
	}

	static void secondaryAuthStatus(GameClient client)
	{
		// Living World has no secondary PIN feature. The donor reports the same status when PINs are disabled.
		client.sendPacket(new ExtendedResult(0x105, 2, 0));
	}

	static void checkName(GameClient client, String name)
	{
		client.sendPacket(new ExtendedResult(0x10B, nameResult(name)));
	}

	private static int nameResult(String name)
	{
		if (name.isEmpty() || (name.length() > 16))
		{
			return 3; // Invalid length.
		}
		if (!StringUtil.isAlphaNumeric(name) || !ServerConfig.CHARNAME_TEMPLATE_PATTERN.matcher(name).matches())
		{
			return 4; // Invalid name.
		}
		final String canonical = name.toLowerCase(Locale.ROOT);
		for (String forbidden : PlayerConfig.FORBIDDEN_NAMES)
		{
			if (canonical.contains(forbidden.toLowerCase(Locale.ROOT)))
			{
				return 4;
			}
		}
		if (CharInfoTable.getInstance().doesCharNameExist(name) || (FakePlayerData.getInstance().getProperName(name) != null))
		{
			return 2; // Name already in use.
		}
		return -1; // Allowed. CharacterCreate checks the name again under the native creation lock.
	}

	private static final class ExtendedResult extends P110ServerPacket
	{
		private final int _opcode;
		private final int[] _fields;

		private ExtendedResult(int opcode, int... fields)
		{
			_opcode = opcode;
			_fields = fields;
		}

		@Override
		public void writeImpl(GameClient client, WritableBuffer buffer)
		{
			buffer.writeByte(0xFE);
			buffer.writeShort(_opcode);
			for (int field : _fields)
			{
				buffer.writeInt(field);
			}
		}
	}
}
