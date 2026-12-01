package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import org.l2jmobius.commons.network.WritablePacket;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.custom.PremiumSystemConfig;
import org.l2jmobius.gameserver.managers.PcCafePointsManager;
import org.l2jmobius.gameserver.managers.ScriptManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.script.*;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;
import static org.l2jmobius.gameserver.network.P110Nov30Test.*;

/** Native periodic Cafe award plus bounded quest-counter request through Classic sessions. */
public final class P110PCCafeTest
{
    static int checks;
    static void verify(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    static final class TimerClient extends GameClient
    {
        final List<byte[]> frames=new CopyOnWriteArrayList<>();final List<Throwable> errors=new CopyOnWriteArrayList<>();final CountDownLatch update=new CountDownLatch(1);volatile boolean closed;
        TimerClient(Player p)throws Exception{super(new ProtocolTestConnection());selectProtocolProfile(ProtocolProfile.CLASSIC_110);setProtocolOk(true);field(this,"_classicCryptReady",true);setConnectionState(ConnectionState.IN_GAME);setPlayer(p);p.setClient(this);}
        @Override public void closeNow(){closed=true;}
        @Override protected void writePacket(WritablePacket packet){try{frames.add(wire((ServerPacket)packet,this,false));}catch(Throwable error){errors.add(error);}finally{if(packet instanceof ExPCCafePointInfo)update.countDown();}}
    }
    public static void main(String[] args)throws Exception
    {
        var pf=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");pf.setAccessible(true);var pool=new ScheduledThreadPoolExecutor(1);pf.set(null,pool);
        try{
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);var p=(Player)factory.invoke(null);p.setName("CafeFixture");p.getStatus().disableRegeneration();var c=new Recorder(p);
            c.sendPacket(new ExPCCafePointInfo());verify(!c.closed&&c.errors.isEmpty(),"native Cafe reset disconnected Classic "+c.errors);
            var empty=body(new ExPCCafePointInfo(),c);verify((empty.get()&255)==0xfe&&empty.getShort()==0x32&&empty.getInt()==0&&empty.getInt()==0&&empty.get()==0&&empty.getInt()==0&&empty.get()==0&&empty.getInt()==0&&!empty.hasRemaining(),"Classic Cafe reset layout");
            for(int points:new int[]{0,123,Integer.MAX_VALUE})for(int delta:new int[]{Integer.MIN_VALUE,-9,0,9,Integer.MAX_VALUE})for(int time:new int[]{0,1,300}){
                var packet=new ExPCCafePointInfo(points,delta,time);var b=body(packet,c);verify((b.get()&255)==0xfe&&b.getShort()==0x32,"Classic Cafe opcode");verify(b.getInt()==points&&b.getInt()==delta&&b.get()==1&&b.getInt()==42,"Cafe amount/period/remaining changed");verify(b.get()==(delta<0?2:1)&&b.getInt()==time*3&&!b.hasRemaining(),"Classic Cafe color or timing");
                var old=body(packet,client());verify((old.get()&255)==0xfe&&old.getShort()==0x31&&old.getInt()==points&&old.getInt()==delta&&old.get()==1&&old.getInt()==42&&old.get()==(delta<0?3:0)&&old.getInt()==time*3&&!old.hasRemaining(),"Interlude Cafe bytes changed");
            }
            // Actual scheduled retail callback, with native cap and no random/double awards.
            PremiumSystemConfig.PC_CAFE_ENABLED=true;PremiumSystemConfig.PC_CAFE_RETAIL_LIKE=true;PremiumSystemConfig.PC_CAFE_ONLY_PREMIUM=false;PremiumSystemConfig.PC_CAFE_MAX_POINTS=101;PremiumSystemConfig.ACQUISITION_PC_CAFE_RETAIL_LIKE_POINTS=25;PremiumSystemConfig.PC_CAFE_RANDOM_POINT=false;PremiumSystemConfig.PC_CAFE_ENABLE_DOUBLE_POINTS=false;PremiumSystemConfig.PC_CAFE_REWARD_TIME=500;
            field(p,"_isOnline",true);field(p,"_enteredWorld",true);p.setPcCafePoints(100);var timer=new TimerClient(p);var before=new HashSet<Runnable>(pool.getQueue());PcCafePointsManager.getInstance().run(p);var task=pool.getQueue().stream().filter(x->!before.contains(x)).findFirst().orElseThrow();
            verify(timer.update.await(5,TimeUnit.SECONDS),"native Cafe timer did not publish");((Future<?>)task).cancel(false);pool.submit(()->{}).get(5,TimeUnit.SECONDS);verify(!timer.closed&&timer.errors.isEmpty()&&p.getPcCafePoints()==101,"native idle timer disconnected or changed cap "+timer.errors);
            var pointFrames=timer.frames.stream().filter(f->f.length>=5&&(f[2]&255)==0xfe&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getShort(3)==0x32).toList();verify(!pointFrames.isEmpty(),"timer lacks Classic points frame");var tick=ByteBuffer.wrap(pointFrames.getFirst()).order(ByteOrder.LITTLE_ENDIAN);tick.position(5);verify(tick.getInt()==101&&tick.getInt()==1,"native capped award not retained");
            int sent=timer.frames.size();field(p,"_isOnline",false);PcCafePointsManager.getInstance().giveRetailPcCafePont(p);verify(timer.frames.size()==sent&&p.getPcCafePoints()==101,"offline Cafe refusal bypassed");PremiumSystemConfig.PC_CAFE_ENABLED=false;field(p,"_isOnline",true);PcCafePointsManager.getInstance().giveRetailPcCafePont(p);verify(timer.frames.size()==sent&&p.getPcCafePoints()==101,"disabled Cafe refusal bypassed");p.setClient(c);
            // Only a requester's active native quest may produce an empty unsupported NPC-counter list.
            var quest=(Quest)allocate(Quest.class);field(quest,"_questId",42);ScriptManager.getInstance().addQuest(quest);var state=new QuestState(quest,p,State.STARTED);field(state,"_cond",5);
            c.clear();var request=route(c,0x1007a,ints(42));verify(request!=null,"quest alarm request missing");request.run();verify(!c.closed&&c.errors.isEmpty(),"quest alarm disconnected");var logs=c.frames.stream().filter(f->f.length>=5&&(f[2]&255)==0xfe&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getShort(3)==0xc6).toList();verify(logs.size()==1,"active quest counter acknowledgement missing");var log=ByteBuffer.wrap(logs.getFirst()).order(ByteOrder.LITTLE_ENDIAN);log.position(5);verify(log.getInt()==42&&log.get()==0&&!log.hasRemaining(),"invented quest counters");verify(state.isStarted()&&state.getCond()==5,"quest alarm mutated native progress");
            for(int id:new int[]{-1,0,43,Integer.MAX_VALUE}){c.clear();route(c,0x1007a,ints(id)).run();verify(!c.closed&&c.errors.isEmpty()&&c.frames.isEmpty()&&state.getCond()==5,"foreign/inactive alarm leaked or changed progress");}
            field(state,"_state",State.COMPLETED);c.clear();route(c,0x1007a,ints(42)).run();verify(c.frames.isEmpty()&&state.isCompleted(),"completed quest incorrectly advertised active counters");
            for(int width:new int[]{0,1,3,5,8,12}){var bad=new Recorder(p);var raw=ByteBuffer.allocate(3+width).order(ByteOrder.LITTLE_ENDIAN).put((byte)0xd0).putShort((short)0x7a).put(new byte[width]).flip();var input=org.l2jmobius.commons.network.ReadableBuffer.of(raw);var malformed=P110ClientPackets.handle(input,bad);if(malformed!=null)malformed.init(bad,input);verify(malformed==null||!((org.l2jmobius.gameserver.network.clientpackets.ClientPacket)malformed).read(),"malformed quest alarm accepted");verify(bad.closed,"malformed alarm did not reject");}
            System.out.println("PASS Classic native scheduled Cafe awards, exact dual-profile frames and bounded quest alarms: "+checks+" checks");
        }finally{pool.shutdownNow();}
    }
}
