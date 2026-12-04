package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.GameClient;

/** Classic ExAdenaInvenCount (FE:13E): the only source of the inventory adena counter. */
public final class P110AdenaCount extends P110ServerPacket
{
    private final long adena;
    private final int nonQuestSize;

    public P110AdenaCount(Player player)
    {
        adena = player.getAdena();
        nonQuestSize = player.getInventory().getNonQuestSize();
    }

    @Override
    public void writeImpl(GameClient client, WritableBuffer buffer)
    {
        buffer.writeByte(0xFE);
        buffer.writeShort(0x13E);
        buffer.writeLong(adena);
        buffer.writeShort(nonQuestSize);
    }
}
