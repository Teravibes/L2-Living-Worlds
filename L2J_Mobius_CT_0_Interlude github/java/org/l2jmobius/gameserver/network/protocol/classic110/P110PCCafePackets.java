package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.serverpackets.ExPCCafePointInfo;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/** Classic Cafe presentation and the unsupported optional quest NPC-counter view. */
final class P110PCCafePackets
{
    private P110PCCafePackets() { }
    static boolean write(ServerPacket packet,GameClient client,WritableBuffer b)
    {
        if(!(packet instanceof ExPCCafePointInfo))return false;
        final int period=P110Fields.intValue(packet,"_mPeriodType");
        int color=P110Fields.intValue(packet,"_pointType");
        if(period!=0){if(color==0)color=1;else if(color==3)color=2;}
        // The shipped decoder reads ddcdcd; amounts and timing remain native.
        b.writeByte(0xfe);b.writeShort(0x32);
        b.writeInt(P110Fields.intValue(packet,"_points"));b.writeInt(P110Fields.intValue(packet,"_mAddPoint"));
        b.writeByte(period);b.writeInt(P110Fields.intValue(packet,"_remainTime"));b.writeByte(color);
        b.writeInt(P110Fields.intValue(packet,"_time")*3);return true;
    }
    static ClientPacket questAlarm(){return new QuestAlarm();}
    private static final class QuestAlarm extends ClientPacket
    {
        private int quest;
        @Override protected void readImpl(){quest=readInt();}
        @Override protected void runImpl()
        {
            final var p=getPlayer();if(p==null)return;
            if(p.getAllActiveQuests().stream().anyMatch(q->q.getId()==quest))p.sendPacket(new QuestCounters(quest));
        }
    }
    private static final class QuestCounters extends P110ServerPacket
    {
        private final int quest;
        QuestCounters(int quest){this.quest=quest;}
        @Override public void writeImpl(GameClient client,WritableBuffer b)
        {
            // CT0 has no modern NPC-log provider. Clear that optional view without inventing progress.
            b.writeByte(0xfe);b.writeShort(0xc6);b.writeInt(quest);b.writeByte(0);
        }
    }
}
