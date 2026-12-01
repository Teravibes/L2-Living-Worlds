package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.List;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Classic keeps carrying capacity in a separate packet rather than the main UserInfo. */
public final class P110InventoryWeight extends P110ServerPacket
{
    private final int objectId;
    private final int currentLoad;
    private final int maxLoad;

    private P110InventoryWeight(Player player)
    {
        objectId = player.getObjectId();
        currentLoad = player.getCurrentLoad();
        maxLoad = player.getMaxLoad();
    }

    public static P110InventoryWeight companion(GameClient client, ServerPacket packet)
    {
        Player player = client.getPlayer();
        if (client.getProtocolProfile() != ProtocolProfile.CLASSIC_110 || player == null) return null;
        if (packet instanceof UserInfo)
        {
            if (P110Fields.value(packet, "_player") != player) return null;
            return new P110InventoryWeight(player);
        }
        if (packet instanceof ItemList || packet instanceof InventoryUpdate) return new P110InventoryWeight(player);
        if (packet instanceof StatusUpdate && P110Fields.intValue(packet, "_objectId") == player.getObjectId())
        {
            for (Object attribute : (List<?>) P110Fields.value(packet, "_attributes"))
            {
                int type = P110Fields.intValue(attribute, "id");
                if (type == StatusUpdate.CUR_LOAD || type == StatusUpdate.MAX_LOAD) return new P110InventoryWeight(player);
            }
        }
        return null;
    }

    @Override
    public void writeImpl(GameClient client, WritableBuffer buffer)
    {
        buffer.writeByte(0xFE);
        buffer.writeShort(0x166);
        buffer.writeInt(objectId);
        buffer.writeInt(currentLoad);
        buffer.writeInt(maxLoad);
    }
}
