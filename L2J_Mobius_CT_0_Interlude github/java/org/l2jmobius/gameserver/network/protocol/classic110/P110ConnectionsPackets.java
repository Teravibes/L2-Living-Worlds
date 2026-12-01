package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.player.BlockList;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.RequestBlock;

/** Personal Connections requests around native friendship and ignore-list state. */
final class P110ConnectionsPackets
{
    private P110ConnectionsPackets() { }
    static ClientPacket block(){return new Block();}
    static ClientPacket mentors(){return new Mentors();}

    private static final class Block extends RequestBlock
    {
        private int type;
        @Override protected void readImpl()
        {
            super.readImpl();type=P110Fields.intValue(this,"_type");
            if(type<0 || type>4)throw new IllegalArgumentException("Unknown Classic block request type");
        }
        @Override protected void runImpl()
        {
            final Player p=getPlayer();if(p==null)return;
            synchronized(p)
            {
                // Native type 2 prints a chat list; Classic needs its distinct manager roster.
                if(type==3 || type==4)
                {
                    BlockList.setBlockAll(p,type==3);
                    p.sendPacket(type==3?SystemMessageId.MESSAGE_REFUSAL_MODE:SystemMessageId.MESSAGE_ACCEPTANCE_MODE);
                }
                else if(type!=2)super.runImpl(); // Native add/remove authorization and SQL stay authoritative.
                p.sendPacket(new BlockRoster(p));
            }
        }
    }

    private static final class BlockRoster extends P110ServerPacket
    {
        private final List<String> names;
        @SuppressWarnings("unchecked")
        BlockRoster(Player owner)
        {
            // Native startup loads the complete name cache. Do not query once per blocked id on every open.
            final Map<Integer,String> cache=(Map<Integer,String>)P110Fields.value(CharInfoTable.getInstance(),"_names");
            final List<String> snapshot=new ArrayList<>();
            for(int id:List.copyOf(owner.getBlockList().getBlockList()))
            {
                final Player live=World.getInstance().getPlayer(id);
                final String name=live==null?cache.get(id):live.getName();
                if(name!=null && !name.isEmpty())snapshot.add(name);
            }
            names=snapshot.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
        }
        @Override public void writeImpl(GameClient client,WritableBuffer b)
        {
            b.writeByte(0xd5);b.writeInt(names.size());
            for(String name:names){b.writeString(name);b.writeString("");}
        }
    }

    private static final class Mentors extends ClientPacket
    {
        @Override protected void readImpl() { }
        @Override protected void runImpl(){if(getPlayer()!=null)getPlayer().sendPacket(new MentorRoster());}
    }
    private static final class MentorRoster extends P110ServerPacket
    {
        @Override public void writeImpl(GameClient client,WritableBuffer b)
        {
            // This Interlude backend has no mentoring system: neither eligible role nor members.
            b.writeByte(0xfe);b.writeShort(0x11b);b.writeInt(0);b.writeInt(0);b.writeInt(0);
        }
    }
}
