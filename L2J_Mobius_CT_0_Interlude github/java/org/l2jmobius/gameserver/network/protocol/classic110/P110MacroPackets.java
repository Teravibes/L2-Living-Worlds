package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.player.Macro;
import org.l2jmobius.gameserver.model.actor.holders.player.MacroCmd;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;

/** Classic mutation deltas; native login snapshots and Interlude updates remain separate. */
public final class P110MacroPackets
{
	private P110MacroPackets() { }

	/** Return true only when this Classic publication replaces the native full-list update. */
	public static boolean update(Player owner, int type, int id, Macro macro)
	{
		final GameClient client = owner.getClient();
		if ((client == null) || (client.getProtocolProfile() != ProtocolProfile.CLASSIC_110))
		{
			return false;
		}
		owner.sendPacket(new Update(type, id, macro));
		return true;
	}

	static void writeMacro(Macro macro, WritableBuffer buffer)
	{
		buffer.writeInt(macro.getId());
		buffer.writeString(macro.getName());
		buffer.writeString(macro.getDescr());
		buffer.writeString(macro.getAcronym());
		buffer.writeInt(macro.getIcon());
		buffer.writeByte(macro.getCommands().size());
		int index = 1;
		for (MacroCmd command : macro.getCommands())
		{
			buffer.writeByte(index++);
			buffer.writeByte(command.getType().ordinal());
			buffer.writeInt(command.getD1());
			buffer.writeByte(command.getD2());
			buffer.writeString(command.getCmd());
		}
	}

	private static final class Update extends P110ServerPacket
	{
		private final int _type;
		private final int _id;
		private final Macro _macro;

		private Update(int type, int id, Macro macro)
		{
			_type = type;
			_id = id;
			_macro = macro;
		}

		@Override
		public void writeImpl(GameClient client, WritableBuffer buffer)
		{
			buffer.writeByte(0xE8);
			buffer.writeByte(_type); // DELETE=0, ADD=1, MODIFY=2.
			buffer.writeInt(_id);
			buffer.writeByte(_type == 0 ? 0 : 1);
			buffer.writeByte(1); // The affected id is present, including stale deletions.
			if (_type != 0)
			{
				writeMacro(_macro, buffer);
			}
		}
	}
}
