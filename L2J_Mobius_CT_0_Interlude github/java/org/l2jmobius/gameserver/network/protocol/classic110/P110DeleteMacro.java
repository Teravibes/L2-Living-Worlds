package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.RequestDeleteMacro;

/** Keep native macro persistence/shortcut cleanup and acknowledge Classic deletions. */
public final class P110DeleteMacro extends RequestDeleteMacro
{
	@Override
	protected void runImpl()
	{
		final Player player = getPlayer();
		if (player == null)
		{
			return;
		}
		final int id = P110Fields.intValue(this, "_id");
		super.runImpl();
		// Also clear stale client macros that were never persisted by an older adapter.
		if (!player.getMacros().getAllMacroses().containsKey(id))
		{
			player.sendPacket(new Deleted(id, player.getMacros().getAllMacroses().size()));
		}
	}

	private static final class Deleted extends P110ServerPacket
	{
		private final int _id;
		private final int _count;

		private Deleted(int id, int count)
		{
			_id = id;
			_count = count;
		}

		@Override
		public void writeImpl(GameClient client, WritableBuffer buffer)
		{
			buffer.writeByte(0xE8);
			buffer.writeByte(0); // Classic MacroUpdateType.DELETE.
			buffer.writeInt(_id);
			buffer.writeByte(_count);
			buffer.writeByte(1); // A deleted macro is present; no macro body follows.
		}
	}
}
