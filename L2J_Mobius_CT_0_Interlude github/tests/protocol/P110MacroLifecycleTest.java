package org.l2jmobius.gameserver.network;

import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.sql.*;
import java.util.*;
import com.zaxxer.hikari.HikariDataSource;
import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.ShortcutType;
import org.l2jmobius.gameserver.model.actor.holders.player.*;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;
import static org.l2jmobius.gameserver.network.P110SocialMacroTest.*;

/** Real macro handlers, SQL bindings/restore and wire updates; no sockets or runtime database. */
public final class P110MacroLifecycleTest
{
    static int checks;
    static void verify(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    static final Map<Integer,Map<Integer,Object>> rows=new LinkedHashMap<>();
    static final List<String> queries=new ArrayList<>();
    static final List<Integer> displayed=new ArrayList<>();
    static void database()throws Exception{
        var f=DatabaseFactory.class.getDeclaredField("DATABASE_POOL");f.setAccessible(true);
        f.set(null,new HikariDataSource(){@Override public Connection getConnection(){return (Connection)Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},(p,m,a)->{
            if(m.getName().equals("close"))return null;
            if(m.getName().equals("prepareStatement")){
                String query=(String)a[0];var values=new HashMap<Integer,Object>();
                return Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),new Class<?>[]{PreparedStatement.class},(x,n,args)->{
                    if(n.getName().startsWith("set")){values.put((Integer)args[0],args[1]);return null;}
                    if(n.getName().equals("execute")){
                        queries.add(query);verify(values.get(1).equals(0x12000011),"foreign SQL owner");
                        if(query.startsWith("INSERT INTO character_macroses"))rows.put((Integer)values.get(2),Map.copyOf(values));
                        else if(query.equals("DELETE FROM character_macroses WHERE charId=? AND id=?"))rows.remove((Integer)values.get(2));
                        // Shortcut cleanup has its own owner-scoped native SQL.
                        else verify(query.startsWith("DELETE FROM character_shortcuts"),"unexpected mutation SQL: "+query);
                        return true;
                    }
                    if(n.getName().equals("executeQuery")){
                        verify(query.endsWith("FROM character_macroses WHERE charId=?")&&values.get(1).equals(0x12000011),"restore SQL scope");
                        var snapshot=new ArrayList<>(rows.values());int[] cursor={-1};
                        return Proxy.newProxyInstance(ResultSet.class.getClassLoader(),new Class<?>[]{ResultSet.class},(r,k,v)->{
                            if(k.getName().equals("close"))return null;
                            if(k.getName().equals("next"))return ++cursor[0]<snapshot.size();
                            int column=switch((String)v[0]){case "id"->2;case "icon"->3;case "name"->4;case "descr"->5;case "acronym"->6;case "commands"->7;default->throw new AssertionError(v[0]);};
                            return snapshot.get(cursor[0]).get(column);
                        });
                    }
                    if(n.getName().equals("close"))return null;throw new AssertionError(n);
                });
            }throw new AssertionError(m);
        });}});
    }
    record Update(int type,int id,int count,int present,Integer row,Integer icon){}
    static List<Update> updates(TestClient c)throws Exception{
        var result=new ArrayList<Update>();
        for(ServerPacket packet:c.sent){
            var b=body(packet,c);if((b.get()&255)!=0xe8)continue;
            int type=b.get()&255,id=b.getInt(),count=b.get()&255,present=b.get()&255;Integer row=null,icon=null;
            if(type!=0&&present!=0){
                row=b.getInt();string(b);string(b);string(b);icon=b.getInt();int commands=b.get()&255;
                for(int i=0;i<commands;i++){b.get();b.get();b.getInt();b.get();string(b);}
            }
            verify(!b.hasRemaining(),"macro frame trailing bytes");result.add(new Update(type,id,count,present,row,icon));
        }
        c.sent.clear();return result;
    }
    static void delta(TestClient c,int type,int id,int icon)throws Exception{
        var all=updates(c);verify(all.size()==1,"mutation must emit exactly one macro delta: "+all);
        var u=all.getFirst();verify(u.type==type&&u.id==id&&u.count==(type==0?0:1)&&u.present==1,"incorrect delta header: "+u);
        if(type!=0)verify(u.row==id&&u.icon==icon,"delta loses macro identity or full icon: "+u);
        if(type==1)displayed.add(id);else if(type==2)verify(displayed.contains(id),"modify unknown client row");else displayed.remove(Integer.valueOf(id));
        verify(new HashSet<>(displayed).size()==displayed.size(),"duplicate client row after mutation");
        verify(!c.closed&&!c.isClassicProtocolRejected(),"macro operation disconnected");
    }
    static void execute(TestClient c,byte[] wire)throws Exception{var r=request(c,wire);verify(r.read(),"valid macro decode");r.run();}
    static Player player()throws Exception{
        var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);
        var p=(Player)factory.invoke(null);p.getStatus().disableRegeneration();p.setName("MacroLifecycle");return p;
    }
    public static void main(String[] args)throws Exception{
        Player p=player();database();var c=classic(ConnectionState.IN_GAME);c.setPlayer(p);p.setClient(c);
        var macros=p.getMacros().getAllMacroses();macros.clear();
        int[] icons={12,255,256,1000,65536,0x10000001,Integer.MAX_VALUE,Integer.MIN_VALUE,-1};
        for(int i=0;i<icons.length;i++){
            execute(c,make(0,"Icon"+i,icons[i]));int id=1000+i;delta(c,1,id,icons[i]);
            verify(macros.get(id).getIcon()==icons[i]&&rows.get(id).get(3).equals(icons[i]),"icon narrowed in model/SQL");
        }
        for(int i=0;i<icons.length;i++){
            int id=1000+i,icon=icons[icons.length-1-i];execute(c,make(id,"Edit"+i,icon));delta(c,2,id,icon);
            verify(macros.size()==icons.length&&rows.get(id).get(3).equals(icon),"edit added row or lost icon");
        }
        // Recreate MacroList from recorded SQL, then exercise the login snapshot.
        var restored=new MacroList(p);verify(restored.restoreMe(),"native restore failed");field(p,"_macros",restored);
        for(int i=0;i<icons.length;i++)verify(restored.getAllMacroses().get(1000+i).getIcon()==icons[icons.length-1-i]&&restored.getAllMacroses().get(1000+i).getCommands().getFirst().getCmd().equals("/target FriendFixture"),"relog icon/commands changed");
        displayed.clear();restored.sendUpdate();var list=updates(c);verify(list.size()==icons.length,"login snapshot incomplete");
        for(var u:list){verify(u.type==1&&u.id==0&&u.count==icons.length&&u.present==1,"login list header");displayed.add(u.row);}
        @SuppressWarnings("unchecked")
        var shortcutMap=(Map<Integer,Shortcut>)org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.value(org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.value(p,"_shortcuts"),"_shortcuts");
        shortcutMap.put(0,new Shortcut(0,0,ShortcutType.MACRO,1000,0));
        for(int i=0;i<icons.length;i++){execute(c,delete(1000+i));delta(c,0,1000+i,0);verify(!rows.containsKey(1000+i),"deleted macro remains persisted");}
        verify(p.getAllShortcuts().isEmpty()&&displayed.isEmpty(),"last macro/shortcut/client row left behind");
        int writes=queries.size();execute(c,delete(9999));delta(c,0,9999,0);verify(queries.size()==writes,"stale delete mutated SQL");
        restored.sendUpdate();var empty=updates(c);verify(empty.size()==1&&empty.getFirst().count==0&&empty.getFirst().present==0,"empty login list");
        // Native validation still refuses empty/long/duplicate names and the 25th new macro.
        for(String bad:new String[]{"","x".repeat(41)}){execute(c,make(0,bad,65536));verify(updates(c).isEmpty()&&rows.isEmpty(),"invalid name persisted");}
        for(int i=0;i<24;i++){execute(c,make(0,"Limit"+i,65536));var u=updates(c);verify(u.size()==1,"allowed macro missing");}
        writes=queries.size();execute(c,make(0,"OverLimit",65536));verify(updates(c).isEmpty()&&queries.size()==writes,"25th macro accepted");
        int keep=restored.getAllMacroses().keySet().iterator().next();execute(c,make(keep,"AtLimitEdit",Integer.MIN_VALUE));var changed=updates(c);verify(changed.size()==1&&changed.getFirst().type==2,"edit at limit refused");
        execute(c,make(keep,"Limit1",1));verify(updates(c).isEmpty(),"duplicate name accepted");
        var queued=request(c,make(keep,"Queued",256));verify(queued.read(),"queued read");c.setConnectionState(ConnectionState.AUTHENTICATED);writes=queries.size();queued.run();verify(queries.size()==writes&&c.sent.isEmpty(),"queued operation escaped state guard");
        verify(request(c,make(0,"Lobby",256)).packet()==null,"lobby accepts macro input");c.setConnectionState(ConnectionState.IN_GAME);
        byte[] valid=make(0,"Malformed",256);
        byte[] tooMany=valid.clone();tooMany[1+4+2*("Malformed".length()+1+"description".length()+1+"TEST".length()+1)+4]=13;
        for(byte[] malformed:List.of(tooMany,Arrays.copyOf(valid,15),Arrays.copyOf(valid,valid.length-1),Arrays.copyOf(valid,valid.length+1))){var bad=classic(ConnectionState.IN_GAME);verify(!request(bad,malformed).read()&&bad.closed,"malformed frame accepted");}
        // Direct native request still reads one byte and its wire snapshots stay byte-for-byte unchanged.
        var nativeClient=client();nativeClient.setConnectionState(ConnectionState.IN_GAME);nativeClient.setPlayer(p);
        byte[] nativeBody=Arrays.copyOfRange(make(0,"Native",255),1,make(0,"Native",255).length);
        int pos=4+2*("Native".length()+1+"description".length()+1+"TEST".length()+1);
        var narrow=new byte[nativeBody.length-3];System.arraycopy(nativeBody,0,narrow,0,pos);narrow[pos]=(byte)255;System.arraycopy(nativeBody,pos+4,narrow,pos+1,nativeBody.length-pos-4);
        var nativeRequest=new org.l2jmobius.gameserver.network.clientpackets.RequestMakeMacro();nativeRequest.init(nativeClient,org.l2jmobius.commons.network.ReadableBuffer.of(ByteBuffer.wrap(narrow).order(java.nio.ByteOrder.LITTLE_ENDIAN)));verify(nativeRequest.read(),"native byte icon no longer decodes");
        var parsed=(Macro)org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.value(nativeRequest,"_macro");verify(parsed.getIcon()==-1,"native icon width changed");
        // Interlude mutations must still produce native full-list snapshots and byte icons.
        p.setClient(nativeClient);nativeClient.sent.clear();
        p.registerMacro(new Macro(keep,12,"NativeEdit","","",List.of()));
        verify(nativeClient.sent.size()==24,"Interlude mutation no longer resends all macros");
        for(ServerPacket packet:nativeClient.sent){
            verify(packet instanceof SendMacroList,"Classic delta leaked to Interlude");
            var b=body(packet,nativeClient);b.get();b.getInt();verify(b.get()==0&&(b.get()&255)==24&&b.get()==1,"native snapshot header changed");
        }
        nativeClient.sent.clear();p.deleteMacro(keep);verify(nativeClient.sent.size()==23,"native deletion snapshot changed");
        verify(nativeClient.sent.stream().allMatch(packet->packet instanceof SendMacroList),"Classic deletion leaked to Interlude");
        System.out.println("PASS Classic macro lifecycle, full-width icons, SQL restore, deltas and native preservation: "+checks+" checks");
    }
}

