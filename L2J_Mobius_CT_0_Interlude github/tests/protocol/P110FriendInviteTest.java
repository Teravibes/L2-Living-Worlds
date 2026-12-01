package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.data.xml.AdminData;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.appearance.PlayerAppearance;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;
import static org.l2jmobius.gameserver.network.P110Nov30Test.*;

/** Two actual native players: invite, decline, accept, chat, refresh, remove and persistence ownership. */
public final class P110FriendInviteTest
{
    static int checks;
    static void verify(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    static byte[] name(String name){return (name+'\0').getBytes(java.nio.charset.StandardCharsets.UTF_16LE);}
    static byte[] answer(int type,int accepted){return ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).put((byte)type).putInt(accepted).array();}
    static boolean has(Recorder c,int op){return c.frames.stream().anyMatch(x->x.length>2&&(x[2]&255)==op);}
    static void clean(Recorder a,Recorder b){a.clear();b.clear();}
    static void connected(Recorder a,Recorder b){verify(!a.closed&&!b.closed&&a.errors.isEmpty()&&b.errors.isEmpty(),"friend session/codec failure "+a.errors+" "+b.errors);}
    static void refreshCount(Recorder c,int expected){
        var frames=c.frames.stream().filter(x->x.length>2&&(x[2]&255)==0x58).toList();verify(!frames.isEmpty(),"modern friend-list refresh missing");
        verify(ByteBuffer.wrap(frames.getLast()).order(ByteOrder.LITTLE_ENDIAN).getInt(3)==expected,"friend-list row count");
    }
    public static void main(String[] args)throws Exception{
        var pf=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");pf.setAccessible(true);var pool=new ScheduledThreadPoolExecutor(1);pf.set(null,pool);
        try{
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);
            var a=(Player)factory.invoke(null);a.setName("Inviter");a.getStatus().disableRegeneration();
            var ctor=Player.class.getDeclaredConstructor(int.class,PlayerTemplate.class,String.class,PlayerAppearance.class);ctor.setAccessible(true);
            var b=ctor.newInstance(a.getObjectId()+1,a.getTemplate(),"account2",new PlayerAppearance((byte)0,(byte)0,(byte)0,false));b.setBaseClass(57);b.setName("Receiver");b.getStatus().disableRegeneration();field(b,"_accessLevel",AdminData.getInstance().getAccessLevel(0));
            var ac=new Recorder(a);var bc=new Recorder(b);field(a,"_isOnline",true);field(b,"_isOnline",true);
            @SuppressWarnings("unchecked") var world=(Map<Integer,Player>)P110Fields.value(World.getInstance(),"_allPlayers");world.put(a.getObjectId(),a);world.put(b.getObjectId(),b);
            CharInfoTable.getInstance().addName(a);CharInfoTable.getInstance().addName(b);
            org.l2jmobius.gameserver.managers.PhantomManager.getInstance();
            var databaseField=org.l2jmobius.commons.database.DatabaseFactory.class.getDeclaredField("DATABASE_POOL");databaseField.setAccessible(true);var emptyDatabase=databaseField.get(null);
            P110SocialMacroTest.recordDatabase();P110SocialMacroTest.sql.clear();
            var prompt=body(new FriendAddRequest(a.getName()),bc);verify((prompt.get()&255)==0x83&&prompt.get()==0&&string(prompt).equals(a.getName())&&!prompt.hasRemaining(),"Classic prompt type/name");
            var nativePrompt=body(new FriendAddRequest(a.getName()),client());verify((nativePrompt.get()&255)==0x7d&&string(nativePrompt).equals(a.getName())&&nativePrompt.getInt()==0&&!nativePrompt.hasRemaining(),"Interlude prompt changed");
            for(int accepted:new int[]{0,1}){
                clean(ac,bc);route(ac,0x77,name(b.getName())).run();connected(ac,bc);verify(has(bc,0x83)&&b.getActiveRequester()==a&&a.isProcessingRequest(),"native invitation did not reach target");
                route(ac,0x77,name(b.getName())).run();connected(ac,bc);verify(bc.frames.stream().filter(x->x.length>2&&(x[2]&255)==0x83).count()==1&&b.getActiveRequester()==a,"busy recipient was invited twice");
                route(bc,0x78,answer(0,accepted)).run();connected(ac,bc);verify(b.getActiveRequester()==null&&!a.isProcessingRequest(),"friend transaction not released");
                verify(a.getFriendList().contains(b.getObjectId())==(accepted==1)&&b.getFriendList().contains(a.getObjectId())==(accepted==1),"accept/decline did not preserve native friendship state");
                if(accepted==0)verify(P110SocialMacroTest.sql.isEmpty(),"decline wrote friendship");
                else {verify(has(ac,0x76)&&has(bc,0x76),"native notifications missing");refreshCount(ac,1);refreshCount(bc,1);}
            }
            verify(P110SocialMacroTest.sql.size()==1,"acceptance SQL count");var insert=P110SocialMacroTest.sql.getFirst();
            verify(insert.text().startsWith("INSERT INTO character_friends")&&insert.values().get(1).equals(a.getObjectId())&&insert.values().get(2).equals(b.getObjectId())&&insert.values().get(3).equals(b.getObjectId())&&insert.values().get(4).equals(a.getObjectId()),"friendship SQL ownership/directions");
            clean(ac,bc);route(ac,0x77,name(b.getName())).run();connected(ac,bc);verify(!has(bc,0x83)&&P110SocialMacroTest.sql.size()==1,"duplicate invitation wrote friendship");
            clean(ac,bc);route(ac,0x6b,("hello\0Receiver\0").getBytes(java.nio.charset.StandardCharsets.UTF_16LE)).run();connected(ac,bc);verify(has(bc,0x78),"native friend message missing");
            clean(ac,bc);route(ac,0x10084,new byte[0]).run();connected(ac,bc);refreshCount(ac,1);
            clean(ac,bc);route(ac,0x79,new byte[0]).run();connected(ac,bc);verify(ac.packets.stream().anyMatch(x->x instanceof SystemMessage),"native friend-list chat request missing");
            clean(ac,bc);route(ac,0x7a,name(b.getName())).run();connected(ac,bc);verify(a.getFriendList().isEmpty()&&b.getFriendList().isEmpty(),"native reciprocal friend removal failed");refreshCount(ac,0);refreshCount(bc,0);
            verify(P110SocialMacroTest.sql.size()==2&&P110SocialMacroTest.sql.getLast().text().startsWith("DELETE FROM character_friends"),"native deletion SQL missing");
            databaseField.set(null,emptyDatabase);
            clean(ac,bc);route(ac,0x77,name("Missing")).run();route(ac,0x77,name(a.getName())).run();connected(ac,bc);verify(!has(bc,0x83)&&P110SocialMacroTest.sql.size()==2,"missing/self invite mutated state");
            clean(ac,bc);route(bc,0x78,answer(0,1)).run();connected(ac,bc);verify(P110SocialMacroTest.sql.size()==2,"unsolicited answer wrote friendship");
            route(bc,0x78,ints(0)).run();connected(ac,bc);verify(a.getFriendList().isEmpty()&&b.getFriendList().isEmpty(),"legacy-width unsolicited answer mutated friends");
            P110SocialMacroTest.recordDatabase();
            for(int accepted:new int[]{0,1}){
                clean(ac,bc);route(ac,0x77,name(b.getName())).run();route(bc,0x78,answer(1,accepted)).run();connected(ac,bc);
                verify(b.getActiveRequester()==null&&!a.isProcessingRequest()&&a.getFriendList().contains(b.getObjectId())==(accepted==1)&&b.getFriendList().contains(a.getObjectId())==(accepted==1),"shipped-client kind 1 reply failed");
                if(accepted==1){refreshCount(ac,1);refreshCount(bc,1);}
            }
            route(ac,0x7a,name(b.getName())).run();connected(ac,bc);verify(a.getFriendList().isEmpty()&&b.getFriendList().isEmpty(),"kind 1 acceptance removal failed");
            databaseField.set(null,new com.zaxxer.hikari.HikariDataSource(){@Override public java.sql.Connection getConnection()throws java.sql.SQLException{throw new java.sql.SQLException("friend fixture refusal");}});
            clean(ac,bc);route(ac,0x77,name(b.getName())).run();route(bc,0x78,answer(0,1)).run();connected(ac,bc);
            verify(a.getFriendList().isEmpty()&&b.getFriendList().isEmpty()&&b.getActiveRequester()==null&&!a.isProcessingRequest()&&!has(ac,0x58)&&!has(bc,0x58),"failed native SQL published success or left request busy");databaseField.set(null,emptyDatabase);
            for(byte[] invalid:new byte[][]{new byte[0],new byte[1],new byte[3],new byte[6],answer(2,1),answer(255,1),answer(0,2),answer(0,-1)}){
                var invalidClient=new Recorder(b);verify(route(invalidClient,0x78,invalid)==null&&invalidClient.closed,"malformed answer accepted");
            }
            for(int opcode:new int[]{0x77,0x7a,0x6b})for(byte[] bad:new byte[][]{new byte[]{65,0},new byte[]{0},new byte[]{0,0,1}}){
                var invalidClient=new Recorder(a);verify(route(invalidClient,opcode,bad)==null&&invalidClient.closed,"malformed friend string accepted");
            }
            world.remove(a.getObjectId());world.remove(b.getObjectId());
            System.out.println("PASS Classic two-session friend invitation, decline/accept, native SQL ownership, messaging, refresh and removal: "+checks+" checks");
        }finally{pool.shutdownNow();}
    }
}
