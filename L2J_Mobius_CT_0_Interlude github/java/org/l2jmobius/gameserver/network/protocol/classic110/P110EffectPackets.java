package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.network.serverpackets.Earthquake;
import org.l2jmobius.gameserver.network.serverpackets.ExFishingEnd;
import org.l2jmobius.gameserver.network.serverpackets.ExFishingStart;
import org.l2jmobius.gameserver.network.serverpackets.ExUseSharedGroupItem;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;
import org.l2jmobius.gameserver.network.serverpackets.SpecialCamera;

/** Classic opcodes for screen effects, the shared-reuse-group notice and fishing as seen by other players. */
final class P110EffectPackets
{
    private P110EffectPackets() { }

    static boolean write(ServerPacket packet, WritableBuffer b)
    {
        if (packet instanceof Earthquake)
        {
            // Same field set as Interlude (x,y,z,intensity,duration,0); only the opcode differs.
            b.writeByte(0xd3);
            ints(packet, b, "_x", "_y", "_z", "_intensity", "_duration");
            b.writeInt(0);
            return true;
        }
        if (packet instanceof SpecialCamera)
        {
            // Native constructors all end in the one 11-int layout that Classic uses unchanged.
            b.writeByte(0xd6);
            ints(packet, b, "_id", "_force", "_angle1", "_angle2", "_time", "_duration", "_relYaw", "_relPitch", "_isWide", "_relAngle", "_unk");
            return true;
        }
        if (packet instanceof ExUseSharedGroupItem)
        {
            b.writeByte(0xfe);
            b.writeShort(0x4b);
            ints(packet, b, "_itemId", "_grpId", "_remainingTime", "_totalTime");
            return true;
        }
        if (packet instanceof ExFishingStart)
        {
            // Classic sends a byte type before the bait position and a byte rank after it (0 newbie, 1 normal, 2 night).
            // Native carries the fish group (not what Classic means) and a night-lure flag, so both bytes are night ? 2 : 1.
            // shortcut: newbie lures are not distinguished, upgrade when a live Classic check shows the type byte drives a visible difference
            final int type = P110Fields.boolValue(packet, "_isNightLure") ? 2 : 1;
            b.writeByte(0xfe);
            b.writeShort(0x1e);
            b.writeInt(creatureId(packet));
            b.writeByte(type);
            ints(packet, b, "_x", "_y", "_z");
            b.writeByte(type);
            return true;
        }
        if (packet instanceof ExFishingEnd)
        {
            // Classic reason byte: 0 lose, 1 win (2 would be stop, which native never sends).
            b.writeByte(0xfe);
            b.writeShort(0x1f);
            b.writeInt(creatureId(packet));
            b.writeByte(P110Fields.boolValue(packet, "_win") ? 1 : 0);
            return true;
        }
        return false;
    }

    private static int creatureId(ServerPacket packet)
    {
        return ((org.l2jmobius.gameserver.model.actor.Creature) P110Fields.value(packet, "_creature")).getObjectId();
    }

    private static void ints(ServerPacket packet, WritableBuffer b, String... names)
    {
        for (String name : names)
        {
            b.writeInt(P110Fields.intValue(packet, name));
        }
    }
}
