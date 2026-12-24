package org.l2jmobius.gameserver.network;

import java.lang.reflect.Proxy;
import java.nio.*;
import java.sql.*;
import java.sql.Connection;
import java.util.*;
import com.zaxxer.hikari.HikariDataSource;
import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.network.*;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.ShortcutType;
import org.l2jmobius.gameserver.model.actor.holders.player.*;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Actual native friend frames and macro deletion, with JDBC terminated in memory. */
public final class P110SocialMacroTest
{
    static int checks;
    static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    static ByteBuffer body(ServerPacket packet,GameClient client)throws Exception{
        byte[] bytes=wire(packet,client,false);return ByteBuffer.wrap(Arrays.copyOfRange(bytes,2,bytes.length)).order(ByteOrder.LITTLE_ENDIAN);
    }
    static String string(ByteBuffer b){var s=new StringBuilder();for(char c;(c=b.getChar())!=0;)s.append(c);return s.toString();}
    static TestClient classic(ConnectionState state)throws Exception{
        var c=client();c.selectProtocolProfile(ProtocolProfile.CLASSIC_110);c.setProtocolOk(true);field(c,"_classicCryptReady",true);c.setConnectionState(state);return c;
    }
    static ClientPacketRequest request(TestClient c,byte[] bytes)throws Exception{
        var b=ReadableBuffer.of(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN));var packet=P110ClientPackets.handle(b,c);
        if(packet!=null)packet.init(c,b);return new ClientPacketRequest((ClientPacket)packet);
    }
    record ClientPacketRequest(ClientPacket packet){boolean read(){return packet!=null&&packet.read();}void run(){packet.run();}}
    static byte[] delete(int id){return ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).put((byte)0xce).putInt(id).array();}
    static void string(ByteBuffer b,String text){for(char c:text.toCharArray())b.putChar(c);b.putChar((char)0);}
    static byte[] make(int id,String name,int icon){
        var b=ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN);b.put((byte)0xcd).putInt(id);string(b,name);string(b,"description");string(b,"TEST");
        b.putInt(icon).put((byte)1).put((byte)0).put((byte)0).putInt(0).put((byte)0);string(b,"/target FriendFixture");return Arrays.copyOf(b.array(),b.position());
    }
    record Sql(String text,Map<Integer,Object> values){}
    static final List<Sql> sql=new ArrayList<>();
    static void recordDatabase()throws Exception{
        var f=DatabaseFactory.class.getDeclaredField("DATABASE_POOL");f.setAccessible(true);
        f.set(null,new HikariDataSource(){@Override public Connection getConnection(){return (Connection)Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},(p,m,a)->{
            if(m.getName().equals("close"))return null;
            if(m.getName().equals("prepareStatement")){
                String query=(String)a[0];var values=new HashMap<Integer,Object>();
                return Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),new Class<?>[]{PreparedStatement.class},(x,n,args)->{
                    if(n.getName().startsWith("set")){values.put((Integer)args[0],args[1]);return null;}
                    if(n.getName().equals("execute")){sql.add(new Sql(query,Map.copyOf(values)));return true;}
                    if(n.getName().equals("close"))return null;throw new AssertionError(n);
                });
            }throw new AssertionError(m);
        });}});
    }
    /** Propose, Provoke and Show Off: social ids 28-30 for Classic, nothing for an Interlude connection. */
    static void emotes(Player p)throws Exception{
        for(boolean isClassic:new boolean[]{true,false}){
            var c=isClassic?classic(ConnectionState.IN_GAME):client();c.setConnectionState(ConnectionState.IN_GAME);c.setPlayer(p);field(p,"_client",c);
            for(int action=87;action<=89;action++){
                c.sent=new ArrayList<>();
                var use=new P110ActionUse();use.init(c,ReadableBuffer.of(ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN).putInt(action).putInt(0).put((byte)0).flip()));
                check(use.read(),"action request read");use.run();
                var social=c.sent.stream().filter(SocialAction.class::isInstance).toList();
                if(!isClassic){check(social.isEmpty(),"Interlude connection broadcast a Classic emote");continue;}
                check(social.size()==1,"emote not broadcast");
                var b=body(social.get(0),c);check((b.get()&255)==0x27&&b.getInt()==p.getObjectId()&&b.getInt()==action-59,"emote social id");
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);
        Player p=(Player)factory.invoke(null);p.getStatus().disableRegeneration();p.setName("FriendFixture");
        int id=p.getObjectId();String name=p.getName();
        for(var state:new ConnectionState[]{ConnectionState.IN_GAME,ConnectionState.ENTERING})for(boolean online:new boolean[]{false,true})for(int action:new int[]{1,2,3}){
            field(p,"_isOnline",online);var packet=new L2Friend(p,action);var c=classic(state);var b=body(packet,c);
            check((b.get()&255)==0x76&&b.getInt()==action&&b.getInt()==id,"friend action/stable identity");
            check(string(b).equals(name)&&b.getInt()==(online?1:0)&&b.getInt()==(online?id:0)&&!b.hasRemaining(),"friend online identity/trailing bytes");
            check(!c.closed&&!c.isClassicProtocolRejected(),"friend notification disconnected Classic");
            var old=body(packet,client());check((old.get()&255)==0xfb&&old.getInt()==action&&old.getInt()==0,"native friend header changed");
            check(string(old).equals(name)&&old.getInt()==(online?1:0)&&old.getInt()==id&&!old.hasRemaining(),"native friend body changed");
        }
        for(boolean online:new boolean[]{false,true}){
            var packet=(FriendStatusPacket)allocate(FriendStatusPacket.class);field(packet,"_online",online);field(packet,"_objid",id);field(packet,"_name",name);
            var c=classic(ConnectionState.IN_GAME);var b=body(packet,c);
            check((b.get()&255)==0x77&&b.getInt()==(online?1:0)&&string(b).equals(name),"friend status header");
            check(online?!b.hasRemaining():b.getInt()==id&&!b.hasRemaining(),"online/offline status has incorrect optional identity");
            var old=body(packet,client());check((old.get()&255)==0xfc&&old.getInt()==(online?1:0)&&string(old).equals(name)&&old.getInt()==id&&!old.hasRemaining(),"native status changed");
        }
        var chat=new L2FriendSay("Sender","Receiver","hello");var chatBytes=body(chat,classic(ConnectionState.IN_GAME));
        check((chatBytes.get()&255)==0x78&&chatBytes.getInt()==0&&string(chatBytes).equals("Receiver")&&string(chatBytes).equals("Sender")&&string(chatBytes).equals("hello")&&!chatBytes.hasRemaining(),"friend chat layout");
        var nativeChat=body(chat,client());check((nativeChat.get()&255)==0xfd&&nativeChat.getInt()==0,"native friend chat changed");

        recordDatabase();var c=classic(ConnectionState.IN_GAME);c.setPlayer(p);p.setClient(c);
        var macros=p.getMacros().getAllMacroses();macros.clear();
        for(String macroName:List.of("One","Two")){
            var create=request(c,make(0,macroName,12));check(create.read(),"missing/malformed CD creation route");create.run();
        }
        check(macros.size()==2&&macros.containsKey(1000)&&macros.containsKey(1001),"native macro creation not executed");
        check(sql.stream().filter(s->s.text.startsWith("INSERT INTO character_macroses")&&s.values.get(1).equals(id)).count()==2,"macro creation not persisted for owner");
        var edit=request(c,make(1000,"Edited",7));check(edit.read(),"edit request decode");edit.run();
        check(macros.get(1000).getName().equals("Edited")&&macros.get(1000).getIcon()==7&&macros.get(1000).getCommands().getFirst().getCmd().equals("/target FriendFixture"),"native edit/icon/command conversion");
        Object shortcuts=P110Fields.value(p,"_shortcuts");
        @SuppressWarnings("unchecked") Map<Integer,Shortcut> shortcutMap=(Map<Integer,Shortcut>)P110Fields.value(shortcuts,"_shortcuts");
        shortcutMap.put(0,new Shortcut(0,0,ShortcutType.MACRO,1000,0));shortcutMap.put(1,new Shortcut(1,0,ShortcutType.MACRO,1001,0));
        for(int macroId:new int[]{1000,1001}){
            c.sent.clear();var req=request(c,delete(macroId));check(req.read(),"missing/malformed CE deletion route");req.run();
            check(!macros.containsKey(macroId)&&p.getAllShortcuts().stream().noneMatch(sc->sc.getId()==macroId),"native macro/shortcut deletion not executed");
            check(sql.stream().anyMatch(s->s.text.equals("DELETE FROM character_macroses WHERE charId=? AND id=?")&&s.values.get(1).equals(id)&&s.values.get(2).equals(macroId)),"native owner-scoped database deletion missing");
            for(ServerPacket packet:c.sent)body(packet,c);
            var ack=body(c.sent.getLast(),c);check((ack.get()&255)==0xe8&&ack.get()==0&&ack.getInt()==macroId&&(ack.get()&255)==0&&ack.get()==1&&!ack.hasRemaining(),"explicit Classic deletion acknowledgement");
            check(!c.closed&&!c.isClassicProtocolRejected(),"macro deletion/shortcut refresh disconnected Classic");
        }
        check(macros.isEmpty()&&p.getAllShortcuts().isEmpty(),"last macro/shortcut left behind");
        int writes=sql.size();c.sent.clear();var stale=request(c,delete(9999));check(stale.read(),"stale request read");stale.run();
        check(sql.size()==writes,"stale macro removed database data");
        var staleAck=body(c.sent.getLast(),c);check((staleAck.get()&255)==0xe8&&staleAck.get()==0&&staleAck.getInt()==9999,"stale client macro not cleared");
        macros.put(1003,new Macro(1003,0,"Keep","","",List.of()));
        var queued=request(c,delete(1003));check(queued.read(),"queued request decode");c.setConnectionState(ConnectionState.AUTHENTICATED);queued.run();check(macros.containsKey(1003),"queued deletion escaped world-state gate");
        check(request(c,delete(1003)).packet()==null,"lobby accepts deletion");
        for(byte[] invalid:List.of(new byte[]{(byte)0xce},Arrays.copyOf(delete(1003),4),Arrays.copyOf(delete(1003),6))){var bad=classic(ConnectionState.IN_GAME);var req=request(bad,invalid);check(!req.read()&&bad.isClassicProtocolRejected(),"malformed deletion accepted");}
        for(byte[] invalid:List.of(Arrays.copyOf(make(0,"Bad",1),15),Arrays.copyOf(make(0,"Bad",1),make(0,"Bad",1).length+1))){var bad=classic(ConnectionState.IN_GAME);var req=request(bad,invalid);check(!req.read()&&bad.isClassicProtocolRejected(),"malformed creation accepted");}
        emotes(p);
        System.out.println("PASS native friend notifications and macro deletion: "+checks+" checks");
    }
}
