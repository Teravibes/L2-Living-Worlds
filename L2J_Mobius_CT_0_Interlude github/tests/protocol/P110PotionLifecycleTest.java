package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import org.l2jmobius.commons.network.WritablePacket;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.skill.*;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Native healing startup, asynchronous effect-icon publication, and reset without a live DB/socket. */
public final class P110PotionLifecycleTest
{
    static int checks, failures;
    static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    interface Check { void run() throws Exception; }
    static void run(String name,Check action){try{action.run();System.out.println("PASS "+name);}catch(Throwable error){failures++;System.out.println("FAIL "+name+": "+error);error.printStackTrace(System.out);}}
    static InterludeWireFixtures.TestClient classic(ConnectionState state)throws Exception {
        var c=client();c.selectProtocolProfile(ProtocolProfile.CLASSIC_110);c.setProtocolOk(true);field(c,"_classicCryptReady",true);c.setConnectionState(state);return c;
    }
    static ByteBuffer body(byte[] bytes){return ByteBuffer.wrap(Arrays.copyOfRange(bytes,2,bytes.length)).order(ByteOrder.LITTLE_ENDIAN);}
    static final class RecordingClient extends GameClient {
        final List<ServerPacket> packets=new CopyOnWriteArrayList<>();final List<byte[]> frames=new CopyOnWriteArrayList<>();
        final List<Throwable> errors=new CopyOnWriteArrayList<>();final CountDownLatch icons=new CountDownLatch(1);boolean closed;
        RecordingClient(Player player,ConnectionState state)throws Exception{super(new ProtocolTestConnection());selectProtocolProfile(ProtocolProfile.CLASSIC_110);setProtocolOk(true);field(this,"_classicCryptReady",true);setConnectionState(state);setPlayer(player);player.setClient(this);}
        @Override public void closeNow(){closed=true;}
        @Override protected void writePacket(WritablePacket packet){
            try{var p=(ServerPacket)packet;packets.add(p);frames.add(wire(p,this,false));}catch(Throwable error){errors.add(error);}
            finally{if(packet instanceof AbnormalStatusUpdate)icons.countDown();}
        }
    }
    public static void main(String[] args)throws Exception {
        run("short-buff apply/restore/reset exact Classic and unchanged Interlude frames",()->{
            // Plain levels only: a native level above 100 is an enchanted level and goes out as base level + sub level (P110EnchantedSkillPackets).
            for(var state:new ConnectionState[]{ConnectionState.IN_GAME,ConnectionState.ENTERING}) for(int level:new int[]{0,1,2,100}) {
                var c=classic(state);var p=level==0?ShortBuffStatusUpdate.RESET_SHORT_BUFF:new ShortBuffStatusUpdate(2031,level,120);
                var b=body(wire(p,c,false));check(b.remaining()==13 && (b.get()&255)==0xfa,"missing short-buff opcode/layout");
                check(b.getInt()==(level==0?0:2031) && Short.toUnsignedInt(b.getShort())==level && b.getShort()==0,"skill/level/sublevel shifted");
                check(b.getInt()==(level==0?0:120) && !b.hasRemaining(),"duration/reset changed");
                var old=body(wire(p,client(),false));check((old.get()&255)==0xf4 && old.getInt()==(level==0?0:2031) && old.getInt()==level && old.getInt()==(level==0?0:120),"Interlude frame changed");
                check(!c.closed&&!c.isClassicProtocolRejected(),"short buff disconnected client");
            }
        });
        run("native healing effect and restored-effect icon sequence stays connected",()->{
            var poolField=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");poolField.setAccessible(true);
            try(var pool=new ScheduledThreadPoolExecutor(1)) {
                poolField.set(null,pool);var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);
                Player p=(Player)factory.invoke(null);p.getStatus().disableRegeneration();var settings=new StatSet();settings.set("skill_id",2031);settings.set("level",1);settings.set("operateType","A1");settings.set("abnormalType","HP_RECOVER");settings.set("abnormalTime",120);
                Skill skill=new Skill(settings);var effectSettings=new StatSet();effectSettings.set("ticks",3);effectSettings.set("name","HealOverTime");var parameters=new StatSet();parameters.set("power",25);
                var effect=new handlers.skill.effects.HealOverTime(null,null,effectSettings,parameters);
                for(var state:new ConnectionState[]{ConnectionState.IN_GAME,ConnectionState.ENTERING}) {
                    var c=new RecordingClient(p,state);
                    effect.onStart(p,p,skill);var info=new BuffInfo(p,p,skill);var list=p.getEffectList();
                    @SuppressWarnings("unchecked") var buffs=(Queue<BuffInfo>)P110Fields.value(list,"_buffs");buffs.add(info);
                    list.updateEffectIcons(false);var task=(Future<?>)P110Fields.value(list,"_updateEffectIconTask");task.get(5,TimeUnit.SECONDS);check(c.icons.await(5,TimeUnit.SECONDS),"native icon publication did not finish");
                    check(c.errors.isEmpty(),"native potion sequence could not encode "+c.errors);
                    check(c.packets.stream().anyMatch(x->x instanceof ExRegenMax) && c.packets.stream().anyMatch(x->x instanceof ShortBuffStatusUpdate) && c.packets.stream().anyMatch(x->x instanceof AbnormalStatusUpdate),"native sequence omitted regeneration or icons");
                    check(list.getShortBuff()==info && !c.closed&&!c.isClassicProtocolRejected(),"active/restored healing potion disconnected session");
                    list.shortBuffStatusUpdate(null);check(list.getShortBuff()==null && !c.closed && c.errors.isEmpty(),"native potion reset rejected");
                    var reset=body(c.frames.getLast());check((reset.get()&255)==0xfa && reset.getInt()==0 && reset.getInt()==0 && reset.getInt()==0,"native reset body changed");buffs.clear();
                }
                pool.shutdownNow();
            }
        });
        if(failures!=0)throw new AssertionError(failures+" potion lifecycle regressions failed");
        System.out.println("PASS native potion lifecycle: "+checks+" checks");
    }
}
