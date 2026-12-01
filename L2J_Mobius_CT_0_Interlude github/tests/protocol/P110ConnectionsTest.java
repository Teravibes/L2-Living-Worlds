package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;
import static org.l2jmobius.gameserver.network.P110Nov30Test.*;

/** Actual PersonalConnectionsWnd open requests and native ignore-list authorization. */
public final class P110ConnectionsTest
{
    static int checks;
    static void verify(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    static void run(Recorder c,int op,byte[] data)throws Exception{var request=route(c,op,data);verify(request!=null,"Personal Connections request missing "+Integer.toHexString(op));request.run();if(!c.errors.isEmpty())for(Throwable error:c.errors)error.printStackTrace();verify(!c.closed&&c.errors.isEmpty(),"Personal Connections rejected "+c.errors);}
    static byte[] block(int type,String name){var b=ByteBuffer.allocate(4+(name==null?0:(name.length()+1)*2)).order(ByteOrder.LITTLE_ENDIAN).putInt(type);if(name!=null)for(char ch:(name+'\0').toCharArray())b.putChar(ch);return b.array();}
    static List<String> ignored(Recorder c){var frames=c.frames.stream().filter(f->f.length>2&&(f[2]&255)==0xd5).toList();verify(!frames.isEmpty(),"block manager D5 missing");var b=ByteBuffer.wrap(frames.getLast()).order(ByteOrder.LITTLE_ENDIAN);b.position(3);int count=b.getInt();var names=new ArrayList<String>();boolean emptyMemos=true;for(int i=0;i<count;i++){names.add(string(b));emptyMemos=string(b).isEmpty()&&emptyMemos;}verify(emptyMemos,"unexpected block memo");verify(!b.hasRemaining(),"block roster trailing fields");return names;}
    public static void main(String[] args)throws Exception
    {
        var pf=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");pf.setAccessible(true);var pool=new ScheduledThreadPoolExecutor(1);pf.set(null,pool);
        try{
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);var p=(Player)factory.invoke(null);p.setName("ConnectionsOwner");p.getStatus().disableRegeneration();var c=new Recorder(p);
            var target=P110OlympiadTest.player(p,1,"IgnoreTarget");field(target,"_isOnline",true);@SuppressWarnings("unchecked")var world=(Map<Integer,Player>)P110Fields.value(World.getInstance(),"_allPlayers");world.put(target.getObjectId(),target);CharInfoTable.getInstance().addName(p);CharInfoTable.getInstance().addName(target);
            org.l2jmobius.gameserver.managers.IdManager.getInstance();org.l2jmobius.gameserver.managers.PunishmentManager.getInstance();p.getBlockList();
            var offline=P110OlympiadTest.player(p,2,"AnotherIgnore");CharInfoTable.getInstance().addName(offline);
            P110SocialMacroTest.recordDatabase();P110SocialMacroTest.sql.clear();
            // Exact OnShow sequence: friend information, block list and mentors.
            run(c,0x6a,new byte[0]);verify(c.frames.stream().anyMatch(f->f.length>2&&(f[2]&255)==0x75),"friend manager alias did not refresh");
            run(c,0xa9,ints(2));verify(ignored(c).isEmpty(),"new block list nonempty");
            run(c,0x100b6,new byte[0]);var mentors=c.frames.stream().filter(f->f.length>=5&&(f[2]&255)==0xfe&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getShort(3)==0x11b).toList();verify(mentors.size()==1,"mentor list acknowledgement absent");var b=ByteBuffer.wrap(mentors.getFirst()).order(ByteOrder.LITTLE_ENDIAN);b.position(5);verify(b.getInt()==0&&b.getInt()==0&&b.getInt()==0&&!b.hasRemaining(),"unsupported mentoring advertised members/eligibility");verify(P110SocialMacroTest.sql.isEmpty(),"window open mutated persistence");
            c.clear();run(c,0xa9,block(0,target.getName()));verify(p.getBlockList().isInBlockList(target.getObjectId())&&ignored(c).equals(List.of(target.getName())),"native block mutation/UI missing");verify(P110SocialMacroTest.sql.size()==1&&P110SocialMacroTest.sql.getFirst().text().startsWith("INSERT INTO character_friends")&&P110SocialMacroTest.sql.getFirst().values().get(1).equals(p.getObjectId())&&P110SocialMacroTest.sql.getFirst().values().get(2).equals(target.getObjectId()),"block SQL ownership changed");
            var frozen=c.packets.getLast();p.getBlockList().getBlockList().clear();var immutable=body(frozen,c);verify((immutable.get()&255)==0xd5&&immutable.getInt()==1&&string(immutable).equals(target.getName())&&string(immutable).isEmpty()&&!immutable.hasRemaining(),"queued block roster changed after membership mutation");p.getBlockList().getBlockList().add(target.getObjectId());
            p.getBlockList().getBlockList().add(offline.getObjectId());c.clear();run(c,0xa9,ints(2));verify(ignored(c).equals(List.of(offline.getName(),target.getName()))&&P110SocialMacroTest.sql.size()==1,"multirow/offline block names misaligned or caused SQL");p.getBlockList().getBlockList().remove(offline.getObjectId());
            // Native board mutations can run beside a Classic roster request.
            var stop=new java.util.concurrent.atomic.AtomicBoolean();var started=new CountDownLatch(1);var worker=Executors.newSingleThreadExecutor();var churn=worker.submit(()->{started.countDown();while(!stop.get()){p.getBlockList().getBlockList().add(offline.getObjectId());p.getBlockList().getBlockList().remove(offline.getObjectId());}});
            try{verify(started.await(5,TimeUnit.SECONDS),"block mutation worker did not start");for(int i=0;i<50;i++){c.clear();run(c,0xa9,ints(2));var rows=ignored(c);verify(rows.contains(target.getName())&&rows.stream().allMatch(name->name.equals(target.getName())||name.equals(offline.getName())),"concurrent block roster leaked or lost established rows");}}finally{stop.set(true);churn.get(5,TimeUnit.SECONDS);worker.shutdownNow();p.getBlockList().getBlockList().remove(offline.getObjectId());}
            c.clear();run(c,0xa9,ints(2));verify(ignored(c).equals(List.of(target.getName()))&&P110SocialMacroTest.sql.size()==1,"reopen lost block or wrote SQL");
            c.clear();run(c,0xa9,block(1,target.getName()));verify(!p.getBlockList().isInBlockList(target.getObjectId())&&ignored(c).isEmpty()&&P110SocialMacroTest.sql.size()==2,"native unblock/UI missing");verify(P110SocialMacroTest.sql.getLast().text().startsWith("DELETE FROM character_friends"),"unblock persistence missing");
            run(c,0xa9,ints(3));verify(p.getMessageRefusal(),"native block-all not applied");run(c,0xa9,ints(4));verify(!p.getMessageRefusal(),"native allow-all not applied");
            p.getFriendList().add(target.getObjectId());c.clear();run(c,0x6a,new byte[0]);var friends=c.frames.stream().filter(f->f.length>2&&(f[2]&255)==0x75).toList();verify(ByteBuffer.wrap(friends.getLast()).order(ByteOrder.LITTLE_ENDIAN).getInt(3)==1,"populated friend alias lost native friend");run(c,0xa9,block(0,target.getName()));verify(ignored(c).isEmpty()&&P110SocialMacroTest.sql.size()==2,"native friend block refusal bypassed");p.getFriendList().clear();
            run(c,0xa9,block(0,p.getName()));verify(p.getBlockList().getBlockList().isEmpty(),"self-block allowed");@SuppressWarnings("unchecked")var levels=(Map<Integer,Integer>)P110Fields.value(CharInfoTable.getInstance(),"_accessLevels");levels.put(target.getObjectId(),100);run(c,0xa9,block(0,target.getName()));verify(p.getBlockList().getBlockList().isEmpty()&&P110SocialMacroTest.sql.size()==2,"native GM block refusal bypassed");levels.put(target.getObjectId(),0);
            for(int opcode:new int[]{0x6a,0xa9,0x100b6})for(byte[] bad:new byte[][]{new byte[1],new byte[3],new byte[5]}){var reject=new Recorder(p);var raw=ByteBuffer.allocate(3+bad.length).order(ByteOrder.LITTLE_ENDIAN);if(opcode>255)raw.put((byte)0xd0).putShort((short)opcode);else raw.put((byte)opcode);raw.put(bad).flip();var input=org.l2jmobius.commons.network.ReadableBuffer.of(raw);var request=P110ClientPackets.handle(input,reject);if(request!=null)request.init(reject,input);verify(request==null||!((org.l2jmobius.gameserver.network.clientpackets.ClientPacket)request).read(),"malformed connections width accepted");verify(reject.closed,"malformed connections request did not reject");}
            for(int type:new int[]{-1,5,100}){var reject=new Recorder(p);var raw=ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).put((byte)0xa9).putInt(type).flip();var input=org.l2jmobius.commons.network.ReadableBuffer.of(raw);var request=P110ClientPackets.handle(input,reject);if(request!=null)request.init(reject,input);verify(request==null||!((org.l2jmobius.gameserver.network.clientpackets.ClientPacket)request).read(),"unknown block type accepted");}
            world.remove(target.getObjectId());System.out.println("PASS Classic Personal Connections open, friend/block/mentor lists and native ignore rules: "+checks+" checks");
        }finally{pool.shutdownNow();}
    }
}
