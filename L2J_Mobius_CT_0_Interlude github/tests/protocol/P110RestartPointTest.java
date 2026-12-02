package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.xml.AdminData;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.PlayerInventory;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener;
import org.l2jmobius.gameserver.model.script.Event;
import org.l2jmobius.gameserver.model.punishment.*;
import org.l2jmobius.gameserver.data.holders.PunishmentHolder;
import org.l2jmobius.gameserver.managers.PunishmentManager;
import org.l2jmobius.gameserver.network.clientpackets.*;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Real Classic dispatch and stock restart handler, with socket-free clients and in-memory inventory/JDBC. */
public final class P110RestartPointTest
{
    static int checks;
    static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    static byte[] ints(int n){return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).array();}
    static final class Recorder extends GameClient {
        final List<ServerPacket> sent=new ArrayList<>();boolean closed;
        Recorder(Player p){super(new ProtocolTestConnection());selectProtocolProfile(ProtocolProfile.CLASSIC_110);setProtocolOk(true);try{field(this,"_classicCryptReady",true);}catch(Exception e){throw new AssertionError(e);}setConnectionState(ConnectionState.IN_GAME);setPlayer(p);if(p!=null)p.setClient(this);}
        @Override public void closeNow(){closed=true;}
        @Override public void sendPacket(ServerPacket p){sent.add(p);}
    }
    static ClientPacket route(Recorder c,byte[] body){var b=ByteBuffer.allocate(body.length+1).order(ByteOrder.LITTLE_ENDIAN).put((byte)0x7d).put(body).flip();var input=ReadableBuffer.of(b);var request=P110ClientPackets.handle(input,c);if(request==null)return null;request.init(c,input);check(((ClientPacket)request).read(),"request decode");return (ClientPacket)request;}
    static RequestRestartPoint nativePacket(ClientPacket request){return (RequestRestartPoint)P110Fields.value(request,"_nativePacket");}
    static int point(ClientPacket request){return (int)P110Fields.value(nativePacket(request),"_requestedPointType");}
    static void dead(Player p)throws Exception{field(p,"_isDead",true);p.setCanRevive(true);p.setIsPendingRevive(false);field(p,"_isTeleporting",false);}
    static final class MemoryInventory extends PlayerInventory {
        int consumed;boolean allowDestroy=true;
        MemoryInventory(Player p){super(p);}
        @Override public Item destroyItemByItemId(ItemProcessType process,int id,int count,Player actor,Object ref){var item=getItemByItemId(id);if(!allowDestroy||item==null||item.getCount()<count)return null;item.setCount(item.getCount()-count);consumed+=count;return item;}
        Item feather(int id,boolean allowed){var s=new StatSet();s.set("item_id",id);s.set("name","Fixture feather");s.set("is_stackable",true);s.set("allow_self_resurrection",allowed);var item=new Item(70000+id,new EtcItem(s));item.setCount(2);getItems().add(item);return item;}
    }
    public static final class TestEvent extends Event {
        static int called;
        @Override public boolean eventStart(Player p){return false;}
        @Override public boolean eventStop(){return false;}
        @Override public boolean eventBypass(Player p,String bypass){return false;}
        @Override public void notifyEvent(String name,Npc npc,Player p){check(name.equals("ResurrectPlayer"),"event name");called++;}
    }
    public static void main(String[] args)throws Exception {
        // Regression: untranslated Classic fixed revival selects native agathion.
        check(point(route(new Recorder(null),ints(5)))==4,"Classic fixed revival5 must map to native4 (enum mismatch)");
        for(int[] pair:new int[][]{{0,0},{1,1},{2,2},{4,3},{5,4},{27,27}})check(point(route(new Recorder(null),ints(pair[0])))==pair[1],"restart enum mapping "+pair[0]);
        for(int unsupported:new int[]{-1,3,6,7,8,26,28,Integer.MIN_VALUE,Integer.MAX_VALUE}){var c=new Recorder(null);var request=route(c,ints(unsupported));check(request!=null&&nativePacket(request)==null,"unsupported type reached native fallback "+unsupported);request.run();check(!c.closed&&!c.isClassicProtocolRejected()&&c.sent.size()==1&&c.sent.getFirst() instanceof ActionFailed,"unsupported request should safely refuse "+unsupported);}
        for(int length:new int[]{0,1,2,3,5,7,8,16}){var c=new Recorder(null);check(route(c,new byte[length])==null&&c.closed&&c.isClassicProtocolRejected(),"invalid restart body accepted "+length);}
        var asyncErrors=new CopyOnWriteArrayList<Throwable>();var pool=new ScheduledThreadPoolExecutor(1,r->{var t=new Thread(r,"RestartFixture");t.setUncaughtExceptionHandler((thread,error)->asyncErrors.add(error));return t;});var pf=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");pf.setAccessible(true);pf.set(null,pool);
        try {
            org.l2jmobius.gameserver.config.ServerConfig.DATAPACK_ROOT=new java.io.File(".").getCanonicalFile();
            org.l2jmobius.gameserver.config.GeneralConfig.load("config");
            org.l2jmobius.gameserver.config.FeatureConfig.load("config");
            org.l2jmobius.gameserver.config.FeatureConfig.ALT_SEVENSIGNS_NO_SCHEDULE=true;
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);var p=(Player)factory.invoke(null);p.getStatus().disableRegeneration();
            org.l2jmobius.gameserver.managers.GlobalVariablesManager.getInstance().set("SevenSignsNoSchedulePeriodStart",System.currentTimeMillis());
            var access=p.getAccessLevel();var inv=new MemoryInventory(p);field(p,"_inventory",inv);var c=new Recorder(p);
            dead(p);route(c,ints(5)).run();check(p.isDead()&&inv.consumed==0,"ordinary player without feather gained revival");
            field(p,"_accessLevel",AdminData.getInstance().getMasterAccessLevel());check(p.isGM(),"GM fixture");
            dead(p);route(c,ints(5)).run();check(!p.isDead()&&inv.consumed==0,"GM fixed revival did not execute native branch");
            dead(p);p.setCanRevive(false);route(c,ints(5)).run();check(p.isDead(),"canRevive restriction bypassed");p.setCanRevive(true);
            field(p,"_isDead",false);route(c,ints(5)).run();check(!p.isDead()&&inv.consumed==0,"living player changed");
            field(p,"_accessLevel",access);
            for(int id:new int[]{10649,13300,13128}){
                inv=new MemoryInventory(p);field(p,"_inventory",inv);var feather=inv.feather(id,true);dead(p);route(c,ints(5)).run();check(!p.isDead()&&feather.getCount()==1&&inv.consumed==1,"native eligible item not consumed exactly once "+id);
                route(c,ints(5)).run();check(feather.getCount()==1&&inv.consumed==1,"repeated living request consumed another item");
            }
            inv=new MemoryInventory(p);field(p,"_inventory",inv);var forbidden=inv.feather(10649,false);dead(p);route(c,ints(5)).run();check(p.isDead()&&forbidden.getCount()==2&&inv.consumed==0,"template eligibility bypassed");
            inv=new MemoryInventory(p);field(p,"_inventory",inv);var raced=inv.feather(10649,true);inv.allowDestroy=false;dead(p);route(c,ints(5)).run();check(p.isDead()&&raced.getCount()==2&&inv.consumed==0,"failed inventory consumption mutated item or revived offline fixture");
            field(p,"_accessLevel",AdminData.getInstance().getMasterAccessLevel());inv=new MemoryInventory(p);field(p,"_inventory",inv);dead(p);p.setOnEvent(true);var owner=(TestEvent)allocate(TestEvent.class);var listener=new ConsumerEventListener(p,EventType.ON_CREATURE_DEATH,e->{},owner);p.addListener(listener);
            try{route(c,ints(5)).run();check(TestEvent.called==1&&p.isDead(),"custom event resurrection authority bypassed");}finally{p.removeListener(listener);p.setOnEvent(false);}
            @SuppressWarnings("unchecked") var tasks=(Map<PunishmentAffect,PunishmentHolder>)P110Fields.value(PunishmentManager.getInstance(),"_tasks");
            @SuppressWarnings("unchecked") var jailMap=(Map<String,Map<PunishmentType,PunishmentTask>>)P110Fields.value(tasks.get(PunishmentAffect.CHARACTER),"_holder");
            var jail=(PunishmentTask)allocate(PunishmentTask.class);field(jail,"_key",String.valueOf(p.getObjectId()));field(jail,"_type",PunishmentType.JAIL);field(jail,"_affect",PunishmentAffect.CHARACTER);field(jail,"_expirationTime",Long.MAX_VALUE);jailMap.put(String.valueOf(p.getObjectId()),Map.of(PunishmentType.JAIL,jail));
            try{dead(p);check(p.isJailed(),"jail fixture missing");var request=route(c,ints(5));request.run();check(point(request)==27&&p.isDead()&&inv.consumed==0,"fixed request bypassed native jail override");}finally{jailMap.remove(String.valueOf(p.getObjectId()));}
            var festival=org.l2jmobius.gameserver.model.sevensigns.SevenSignsFestival.getInstance();var managerField=festival.getClass().getDeclaredField("_managerInstance");managerField.setAccessible(true);var oldManager=managerField.get(festival);managerField.set(festival,allocate(managerField.getType()));
            @SuppressWarnings("unchecked") var participants=(Map<Integer,List<Integer>>)P110Fields.value(festival,"_dawnFestivalParticipants");var previous=participants.put(0,List.of(p.getObjectId()));
            try{dead(p);check(p.isFestivalParticipant(),"festival fixture missing");var request=route(c,ints(5));request.run();check(point(request)==5&&p.isDead()&&inv.consumed==0,"native festival override changed");}finally{if(previous==null)participants.remove(0);else participants.put(0,previous);managerField.set(festival,oldManager);}
            dead(p);var jailRequest=route(c,ints(27));jailRequest.run();check(point(jailRequest)==27&&p.isDead(),"non-jailed native27 should refuse");
            var legacy=client();legacy.setPlayer(p);var old=new RequestRestartPoint();old.init(legacy,ReadableBuffer.of(ByteBuffer.wrap(ints(4)).order(ByteOrder.LITTLE_ENDIAN)));check(old.read(),"native Interlude decode");check((int)P110Fields.value(old,"_requestedPointType")==4,"native Interlude enum changed");
            check(!c.closed&&!c.isClassicProtocolRejected(),"valid gameplay requests rejected session");
            check(asyncErrors.isEmpty(),"asynchronous fixture error "+asyncErrors);
            System.out.println("PASS Classic resurrection enum, bounded input, native GM/item/eligibility/event/jail checks: "+checks+" checks");
        } finally {pool.shutdownNow();}
    }
}
