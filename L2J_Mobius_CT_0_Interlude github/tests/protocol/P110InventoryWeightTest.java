package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import org.l2jmobius.commons.network.WritablePacket;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.serverpackets.*;
import org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

public final class P110InventoryWeightTest
{
    static int checks;
    static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    static final class RecordingClient extends GameClient
    {
        final List<ServerPacket> packets=new ArrayList<>();
        RecordingClient(ProtocolProfile profile,Player p)throws Exception{super(new ProtocolTestConnection());selectProtocolProfile(profile);setProtocolOk(true);setConnectionState(ConnectionState.IN_GAME);field(this,"_classicCryptReady",true);setPlayer(p);p.setClient(this);}
        @Override protected void writePacket(WritablePacket packet){packets.add((ServerPacket)packet);}
    }
    static StatusUpdate load(Player p,int current){StatusUpdate s=new StatusUpdate(p);s.addAttribute(StatusUpdate.CUR_LOAD,current);return s;}
    static List<ServerPacket> weights(RecordingClient c){return c.packets.stream().filter(p->p.getClass().getSimpleName().equals("P110InventoryWeight")).toList();}
    static int[] body(ServerPacket p,GameClient c)throws Exception
    {
        byte[] bytes=wire(p,c,false);check(bytes.length==17,"weight frame length");ByteBuffer b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);check((b.getShort()&65535)==17 && (b.get()&255)==0xfe && (b.getShort()&65535)==0x166,"weight opcode/framing");return new int[]{b.getInt(),b.getInt(),b.getInt()};
    }
    public static void main(String[] args)throws Exception
    {
        var f=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");f.setAccessible(true);
        try(var pool=new ScheduledThreadPoolExecutor(1))
        {
            f.set(null,pool);var factory=P110ActorWireTest.class.getDeclaredMethod("player");factory.setAccessible(true);Player p=(Player)factory.invoke(null);p.getStatus().disableRegeneration();PlayerConfig.ALT_WEIGHT_LIMIT=1;
            RecordingClient c=new RecordingClient(ProtocolProfile.CLASSIC_110,p);field(p.getInventory(),"_totalWeight",7654);
            c.sendPacket(load(p,7654));check(weights(c).size()==1,"Classic current/max inventory weight packet was never sent");
            int[] first=body(weights(c).getFirst(),c);check(first[0]==p.getObjectId()&&first[1]==7654&&first[2]==p.getMaxLoad()&&first[2]>0,"actual load/capacity lost");
            field(p.getInventory(),"_totalWeight",12345);check(body(weights(c).getFirst(),c)[1]==7654,"queued snapshot mutated");
            c.packets.clear();c.sendPacket(load(p,12345));check(body(weights(c).getFirst(),c)[1]==12345,"purchase load change not published");
            c.packets.clear();PlayerConfig.ALT_WEIGHT_LIMIT=2;StatusUpdate max=new StatusUpdate(p);max.addAttribute(StatusUpdate.MAX_LOAD,p.getMaxLoad());c.sendPacket(max);check(body(weights(c).getFirst(),c)[2]==p.getMaxLoad(),"capacity change not published");
            c.packets.clear();StatusUpdate hp=new StatusUpdate(p);hp.addAttribute(StatusUpdate.CUR_HP,50);c.sendPacket(hp);check(weights(c).isEmpty(),"HP combat packet triggered weight spam");
            c.packets.clear();StatusUpdate foreign=new StatusUpdate(p.getObjectId()+1);foreign.addAttribute(StatusUpdate.CUR_LOAD,1);c.sendPacket(foreign);check(weights(c).isEmpty(),"foreign status published own weight");
            c.packets.clear();c.sendPacket(new UserInfo(p));check(weights(c).size()==1,"login/UserInfo capacity missing");
            c.packets.clear();c.sendPacket(new InventoryUpdate());check(weights(c).size()==1,"inventory mutation missing weight");
            c.packets.clear();c.sendPacket(new ItemList(p,false));check(weights(c).size()==1,"inventory refresh missing weight");
            RecordingClient old=new RecordingClient(ProtocolProfile.INTERLUDE_746,p);old.sendPacket(load(p,12345));check(old.packets.size()==1&&weights(old).isEmpty(),"Interlude send path changed");
            pool.shutdownNow();System.out.println("PASS P110 inventory weight: "+checks+" pipeline/framing/snapshot/isolation checks");
        }
    }
}
