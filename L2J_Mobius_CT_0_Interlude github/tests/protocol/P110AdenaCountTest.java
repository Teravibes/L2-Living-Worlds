package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import org.l2jmobius.commons.network.WritablePacket;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.serverpackets.*;
import org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

public final class P110AdenaCountTest
{
    static int checks;
    static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    static final class RecordingClient extends GameClient
    {
        final List<ServerPacket> packets=new ArrayList<>();
        RecordingClient(ProtocolProfile profile,Player p)throws Exception{super(new ProtocolTestConnection());selectProtocolProfile(profile);setProtocolOk(true);setConnectionState(ConnectionState.IN_GAME);field(this,"_classicCryptReady",true);setPlayer(p);p.setClient(this);}
        @Override protected void writePacket(WritablePacket packet){packets.add((ServerPacket)packet);}
    }
    static long count(RecordingClient c){return c.packets.stream().filter(p->p.getClass().getSimpleName().equals("P110AdenaCount")).count();}
    public static void main(String[] args)throws Exception
    {
        var f=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");f.setAccessible(true);
        try(var pool=new ScheduledThreadPoolExecutor(1))
        {
            f.set(null,pool);var factory=P110ActorWireTest.class.getDeclaredMethod("player");factory.setAccessible(true);Player p=(Player)factory.invoke(null);p.getStatus().disableRegeneration();
            RecordingClient c=new RecordingClient(ProtocolProfile.CLASSIC_110,p);
            c.sendPacket(new ItemList(p,false));c.sendPacket(new InventoryUpdate());c.sendPacket(new InventoryUpdate());
            check(count(c)==0,"adena packet must be debounced, not immediate");
            check(pool.getQueue().size()>=1,"no debounced task queued");
            c.packets.clear();c.sendP110Adena();
            check(count(c)==1,"adena packet not sent");
            byte[] b=wire(c.packets.getFirst(),c,false);
            ByteBuffer bb=ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
            check(b.length==15,"frame length "+b.length);
            check((bb.getShort()&65535)==15&&(bb.get()&255)==0xFE&&(bb.getShort()&65535)==0x13E,"opcode/framing");
            check(bb.getLong()==p.getAdena()&&(bb.getShort()&65535)==p.getInventory().getNonQuestSize(),"adena/size fields");
            RecordingClient old=new RecordingClient(ProtocolProfile.INTERLUDE_746,p);
            old.sendPacket(new ItemList(p,false));old.sendPacket(new InventoryUpdate());old.sendP110Adena();
            check(count(old)==0,"Interlude must not receive the Classic adena packet");
            pool.shutdownNow();System.out.println("PASS P110 adena count: "+checks+" checks");
        }
    }
}
