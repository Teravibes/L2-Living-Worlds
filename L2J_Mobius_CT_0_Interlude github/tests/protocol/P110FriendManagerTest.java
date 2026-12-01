package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import java.lang.reflect.Proxy;
import java.sql.*;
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

/** Exercises actual native acceptance and manager rows, distinct from mail recipient list 58. */
public final class P110FriendManagerTest
{
    static int checks;
    static void verify(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    record Row(int id,String name,int online,int object,int level,int job,String memo){}
    static Map<Integer,Row> manager(Recorder c){
        verify(c.errors.isEmpty()&&!c.closed,"friend frame rejected "+c.errors);
        var frames=c.frames.stream().filter(x->x.length>2&&(x[2]&255)==0x75).toList();
        verify(!frames.isEmpty(),"friend manager 75 snapshot missing; 58 only updates mail recipients");
        var b=ByteBuffer.wrap(frames.getLast()).order(ByteOrder.LITTLE_ENDIAN);b.position(3);int count=b.getInt();var rows=new HashMap<Integer,Row>();
        for(int i=0;i<count;i++){var r=new Row(b.getInt(),string(b),b.getInt(),b.getInt(),b.getInt(),b.getInt(),string(b));verify(rows.put(r.id(),r)==null,"duplicate manager identity");}
        verify(!b.hasRemaining(),"manager row alignment/trailer");return rows;
    }
    static void row(Map<Integer,Row> rows,Player p,boolean online){
        var r=rows.get(p.getObjectId());verify(r!=null,"accepted friend absent");
        verify(r.name().equals(p.getName())&&r.online()==(online?1:0)&&r.object()==(online?p.getObjectId():0),"manager name/presence/object identity");
        verify(r.level()==p.getLevel()&&r.job()==p.getPlayerClass().getId()&&r.memo().isEmpty(),"manager level/class/memo order");
    }
    static final class OfflineDatabase extends com.zaxxer.hikari.HikariDataSource {
        final List<Player> friends;int connections,queries;boolean fail,failQuery;
        OfflineDatabase(List<Player> friends){this.friends=friends;}
        @Override public Connection getConnection()throws SQLException{
            connections++;if(fail)throw new SQLException("offline metadata unavailable");
            return (Connection)Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},(p,m,x)->{
                if(m.getName().equals("close"))return null;
                if(m.getName().equals("prepareStatement")){
                    verify(((String)x[0]).equals("SELECT charId,char_name,level,classid FROM characters WHERE charId IN (?,?)"),"offline batch lookup shape");var bound=new HashMap<Integer,Integer>();
                    return Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),new Class<?>[]{PreparedStatement.class},(q,n,y)->{
                        if(n.getName().equals("close"))return null;if(n.getName().equals("setInt")){bound.put((Integer)y[0],(Integer)y[1]);return null;}
                        if(n.getName().equals("executeQuery")){
                            queries++;if(failQuery)throw new SQLException("offline query unavailable");verify(new HashSet<>(bound.values()).equals(friends.stream().map(Player::getObjectId).collect(java.util.stream.Collectors.toSet())),"batch query was not bound to exact friend snapshot");var index=new int[]{-1};
                            return Proxy.newProxyInstance(ResultSet.class.getClassLoader(),new Class<?>[]{ResultSet.class},(v,z,t)->{
                                if(z.getName().equals("close"))return null;if(z.getName().equals("next"))return ++index[0]<=friends.size();
                                if(index[0]==friends.size())return z.getName().equals("getString")?"UnrelatedSqlCharacter":999999;
                                var friend=friends.get(index[0]);
                                if(z.getName().equals("getString"))return friend.getName();
                                if(z.getName().equals("getInt"))return switch((String)t[0]){case "charId"->friend.getObjectId();case "level"->friend.getLevel();case "classid"->friend.getPlayerClass().getId();default->throw new AssertionError(t[0]);};
                                throw new AssertionError(z);
                            });
                        }throw new AssertionError(n);
                    });
                }throw new AssertionError(m);
            });
        }
    }
    public static void main(String[] args)throws Exception{
        var pf=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");pf.setAccessible(true);var pool=new ScheduledThreadPoolExecutor(1);pf.set(null,pool);
        try{
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);
            var a=(Player)factory.invoke(null);a.setName("ManagerOwner");a.getStatus().disableRegeneration();
            var ctor=Player.class.getDeclaredConstructor(int.class,PlayerTemplate.class,String.class,PlayerAppearance.class);ctor.setAccessible(true);
            var b=ctor.newInstance(a.getObjectId()+1,a.getTemplate(),"friend-account",new PlayerAppearance((byte)0,(byte)0,(byte)0,false));b.setBaseClass(57);b.setName("ManagerFriend");b.getStatus().disableRegeneration();field(b,"_accessLevel",AdminData.getInstance().getAccessLevel(0));
 
            var bot=ctor.newInstance(a.getObjectId()+2,a.getTemplate(),"bot-account",new PlayerAppearance((byte)0,(byte)0,(byte)0,false));bot.setBaseClass(88);bot.setName("ClientlessBot");bot.getStatus().disableRegeneration();field(bot,"_isOnline",true);
            var ac=new Recorder(a);var bc=new Recorder(b);field(a,"_isOnline",true);field(b,"_isOnline",true);
            @SuppressWarnings("unchecked") var world=(Map<Integer,Player>)P110Fields.value(World.getInstance(),"_allPlayers");world.put(a.getObjectId(),a);world.put(b.getObjectId(),b);
            CharInfoTable.getInstance().addName(a);CharInfoTable.getInstance().addName(b);org.l2jmobius.gameserver.managers.PhantomManager.getInstance();
            P110SocialMacroTest.recordDatabase();P110SocialMacroTest.sql.clear();
            route(ac,0x77,P110FriendInviteTest.name(b.getName())).run();route(bc,0x78,P110FriendInviteTest.answer(1,1)).run();
            row(manager(ac),b,true);row(manager(bc),a,true);verify(P110SocialMacroTest.sql.size()==1,"native acceptance persistence changed");
            verify(ac.frames.stream().anyMatch(x->x.length>2&&(x[2]&255)==0x58),"mail recipient list removed");
            ac.clear();route(ac,0x10084,new byte[0]).run();row(manager(ac),b,true);
            // Same native FriendList publication used by EnterWorld after restoration.
            var relog=new Recorder(a);relog.setConnectionState(ConnectionState.ENTERING);relog.sendPacket(new FriendList(a));row(manager(relog),b,true);
            // Clientless regular/phantom presence publication must refresh the manager too.
            ac=new Recorder(a);ac.sendPacket(new L2Friend(b,1));row(manager(ac),b,true);
            world.put(bot.getObjectId(),bot);a.getFriendList().add(bot.getObjectId());ac.clear();ac.sendPacket(new L2Friend(bot,1));var both=manager(ac);verify(both.size()==2,"multirow manager truncated");row(both,b,true);row(both,bot,true);verify(bot.getClient()==null,"clientless presence fixture acquired client");a.getFriendList().remove(Integer.valueOf(bot.getObjectId()));world.remove(bot.getObjectId());
            field(b,"_isOnline",false);ac.clear();ac.sendPacket(new FriendList(a));row(manager(ac),b,false);
            // Two unloaded offline friends share one connection/query, including name and stats.
            world.remove(b.getObjectId());a.getFriendList().add(bot.getObjectId());field(bot,"_accessLevel",AdminData.getInstance().getAccessLevel(0));CharInfoTable.getInstance().addName(bot);
            var db=org.l2jmobius.commons.database.DatabaseFactory.class.getDeclaredField("DATABASE_POOL");db.setAccessible(true);
            var offline=new OfflineDatabase(List.of(b,bot));db.set(null,offline);CharInfoTable.getInstance().removeName(bot.getObjectId());
            ac.clear();ac.sendPacket(new L2Friend(bot,1));var unloaded=manager(ac);verify(unloaded.size()==2,"batch lookup leaked unrelated SQL character");row(unloaded,b,false);row(unloaded,bot,false);
            verify(offline.connections==1&&offline.queries==1,"offline roster used more than one connection/query");
            // Every known row survives metadata failure; one roster attempts just one connection.
            CharInfoTable.getInstance().addName(bot);var failure=new OfflineDatabase(List.of(b,bot));failure.fail=true;db.set(null,failure);
            ac.clear();ac.sendPacket(new FriendList(a));var fallback=manager(ac);verify(failure.connections==1&&failure.queries==0,"failure retried separately for each friend");
            for(var friend:List.of(b,bot)){var r=fallback.get(friend.getObjectId());verify(r!=null&&r.name().equals(friend.getName())&&r.online()==0&&r.object()==0&&r.level()==0&&r.job()==0,"metadata failure hid known offline friend or invented presence");}
            verify(fallback.size()==2,"metadata failure dropped roster rows");
            var queryFailure=new OfflineDatabase(List.of(b,bot));queryFailure.failQuery=true;db.set(null,queryFailure);
            ac.clear();ac.sendPacket(new FriendList(a));var queryFallback=manager(ac);verify(queryFailure.connections==1&&queryFailure.queries==1,"failed query retried for individual friends");
            verify(queryFallback.size()==2&&queryFallback.values().stream().allMatch(r->r.online()==0&&r.object()==0&&r.level()==0&&r.job()==0),"failed batch query dropped friends or retained partial metadata");a.getFriendList().remove(Integer.valueOf(bot.getObjectId()));
            db.set(null,failure);
            // Snapshot freezes recipient membership and row data before queued serialization.
            var snapshot=P110FriendPackets.companion(ac,new FriendList(a));a.getFriendList().clear();var frozen=body(snapshot,ac);verify((frozen.get()&255)==0x75&&frozen.getInt()==1,"manager snapshot changed after membership mutation");a.getFriendList().add(b.getObjectId());
            world.put(b.getObjectId(),b);field(b,"_isOnline",true);P110SocialMacroTest.recordDatabase();ac.clear();bc.clear();route(ac,0x7a,P110FriendInviteTest.name(b.getName())).run();verify(manager(ac).isEmpty()&&manager(bc).isEmpty(),"removed friend retained in manager");
            var legacy=client();legacy.setPlayer(a);verify(P110FriendPackets.companion(legacy,new FriendList(a))==null,"Interlude got Classic manager companion");
            verify(P110FriendPackets.companion(ac,ActionFailed.STATIC_PACKET)==null,"unrelated packet triggered manager publication");
            world.remove(a.getObjectId());world.remove(b.getObjectId());
            System.out.println("PASS Classic manager native acceptance, reopen/login publication, offline rows, clientless presence, removal and immutable snapshots: "+checks+" checks");
        }finally{pool.shutdownNow();}
    }
}
