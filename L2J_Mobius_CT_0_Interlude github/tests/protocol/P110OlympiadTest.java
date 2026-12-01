package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.appearance.PlayerAppearance;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.olympiad.Olympiad;
import org.l2jmobius.gameserver.model.olympiad.ClassicOlympiadView;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;
import static org.l2jmobius.gameserver.network.P110Nov30Test.*;

/** Native Olympiad packets and lifecycle through recording Classic clients. */
public final class P110OlympiadTest
{
    static int checks;
    static void verify(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    static void extended(ByteBuffer b,int id){verify((b.get()&255)==0xfe&&Short.toUnsignedInt(b.getShort())==id,"extended opcode "+id);}
    static boolean has(Recorder c,int id){return c.frames.stream().anyMatch(x->x.length>=5&&(x[2]&255)==0xfe&&ByteBuffer.wrap(x).order(ByteOrder.LITTLE_ENDIAN).getShort(3)==id);}
    static void connected(Recorder... clients){for(var c:clients)verify(!c.closed&&c.errors.isEmpty(),"Olympiad lifecycle codec failure "+c.errors);}
    static Player player(Player first,int offset,String name)throws Exception{
        var ctor=Player.class.getDeclaredConstructor(int.class,PlayerTemplate.class,String.class,PlayerAppearance.class);ctor.setAccessible(true);
        var p=ctor.newInstance(first.getObjectId()+offset,first.getTemplate(),"fixture",new PlayerAppearance((byte)0,(byte)0,(byte)0,false));
        p.setBaseClass(57);p.setName(name);p.setTitle("");p.getStatus().disableRegeneration();field(p,"_accessLevel",first.getAccessLevel());return p;
    }
    static Object invoke(Object target,String name,Object...args)throws Exception{
        for(var m:target.getClass().getDeclaredMethods())if(m.getName().equals(name)&&m.getParameterCount()==args.length){m.setAccessible(true);return m.invoke(target,args);}
        throw new AssertionError("missing native method "+name);
    }
    static void hud(Recorder c,Player first,Player second){
        var rows=c.frames.stream().filter(f->f.length>=10&&(f[2]&255)==0xfe&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getShort(3)==0x7b).toList();
        for(Player subject:new Player[]{first,second})verify(rows.stream().anyMatch(f->f[5]==subject.getOlympiadSide()&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getInt(6)==subject.getObjectId()),"participant HUD missing arena side "+subject.getOlympiadSide());
    }
    static ByteBuffer listFrame(Recorder c){var x=c.frames.stream().filter(f->f.length>=5&&(f[2]&255)==0xfe&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getShort(3)==0xd5).findFirst().orElseThrow();return ByteBuffer.wrap(Arrays.copyOfRange(x,5,x.length)).order(ByteOrder.LITTLE_ENDIAN);}
    public static void main(String[] args)throws Exception{
        var pf=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");pf.setAccessible(true);var pool=new ScheduledThreadPoolExecutor(1);pf.set(null,pool);
        try{
            org.l2jmobius.gameserver.config.ServerConfig.DATAPACK_ROOT=new java.io.File(".");
            org.l2jmobius.gameserver.config.FloodProtectorConfig.FLOOD_PROTECTOR_SERVER_BYPASS=new org.l2jmobius.gameserver.util.FloodProtectorSettings("ServerBypass");
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);
            var p=(Player)factory.invoke(null);p.setName("First");p.getStatus().disableRegeneration();var c=new Recorder(p);
            for(int mode:new int[]{0,2,3}){
                c.clear();c.sendPacket(new ExOlympiadMode(mode));
                verify(!c.closed&&c.errors.isEmpty()&&!c.frames.isEmpty(),"native Olympiad mode disconnected Classic: "+c.errors);
                var b=body(new ExOlympiadMode(mode),c);verify((b.get()&255)==0xfe&&b.getShort()==0x7d&&(b.get()&255)==mode&&!b.hasRemaining(),"Classic mode bytes");
                var old=body(new ExOlympiadMode(mode),client());verify((old.get()&255)==0xfe&&old.getShort()==0x2b&&(old.get()&255)==mode&&!old.hasRemaining(),"Interlude mode changed");
            }
            for(int side:new int[]{1,2}){
                var b=body(new ExOlympiadUserInfo(p,side),c);extended(b,0x7b);
                verify(b.get()==side&&b.getInt()==p.getObjectId()&&string(b).equals(p.getName())&&b.getInt()==p.getPlayerClass().getId(),"competitor identity");
                verify(b.getInt()==(int)p.getCurrentHp()&&b.getInt()==p.getMaxHp()&&b.getInt()==(int)p.getCurrentCp()&&b.getInt()==p.getMaxCp()&&!b.hasRemaining(),"competitor resources");
                var old=body(new ExOlympiadUserInfo(p,side),client());extended(old,0x29);
            }
            var end=body(ExOlympiadMatchEnd.STATIC_PACKET,c);extended(end,0x2d);verify(!end.hasRemaining(),"match-end trailing bytes");extended(body(ExOlympiadMatchEnd.STATIC_PACKET,client()),0x2c);
            var buffFactory=P110PartySpelledTest.class.getDeclaredMethod("buff",int.class,boolean.class,boolean.class);buffFactory.setAccessible(true);
            for(int time:new int[]{60,32766,32767,40000}){
                var spell=new ExOlympiadSpelledInfo(p);spell.addSkill((org.l2jmobius.gameserver.model.skill.BuffInfo)buffFactory.invoke(null,time,false,true));
                var b=body(spell,c);extended(b,0x7c);verify(b.getInt()==p.getObjectId()&&b.getInt()==1,"buff identity/count");
                verify(b.getInt()==100&&b.getShort()==3&&b.getShort()==0&&b.getInt()==0,"buff row fields");
                verify(Short.toUnsignedInt(b.getShort())==(time>=32767?32767:time),"buff duration sentinel");if(time>=32767)verify(b.getInt()==time,"extended buff duration");verify(!b.hasRemaining(),"buff trailing bytes");
                extended(body(spell,client()),0x2a);
            }
            var mixed=new ExOlympiadSpelledInfo(p);field(mixed,"_effects",Arrays.asList(null,buffFactory.invoke(null,5,false,false),buffFactory.invoke(null,100,true,true)));
            var b=body(mixed,c);extended(b,0x7c);b.getInt();verify(b.getInt()==1,"expired buff count");b.position(b.position()+12);verify(b.getShort()==-1&&!b.hasRemaining(),"toggle buff duration");
            b=body(new ExOlympiadSpelledInfo(p),c);extended(b,0x7c);verify(b.getInt()==p.getObjectId()&&b.getInt()==0&&!b.hasRemaining(),"empty spectator buff reset");
            var heroes=(ExHeroList)allocate(ExHeroList.class);field(heroes,"_heroList",Map.of());b=body(heroes,c);extended(b,0x7a);verify(b.getInt()==0&&!b.hasRemaining(),"empty heroes");
            var hero=new StatSet();hero.set("char_name","Hero");hero.set("class_id",57);hero.set("count",2);field(heroes,"_heroList",Map.of(1,hero));b=body(heroes,c);extended(b,0x7a);
            verify(b.getInt()==1&&string(b).equals("Hero")&&b.getInt()==57&&string(b).isEmpty()&&b.getInt()==0&&string(b).isEmpty()&&b.getInt()==0&&b.getInt()==2&&b.getInt()==0&&!b.hasRemaining(),"hero row trailer");extended(body(heroes,client()),0x23);
            for(int id:new int[]{1500,1501,1502,1689,1690,1691,1692,1858}){
                var message=new SystemMessage(id);b=body(message,c);verify(b.get()==0x62&&Short.toUnsignedInt(b.getShort())==1983&&b.get()==1&&b.get()==0&&!string(b).isBlank()&&!b.hasRemaining(),"Classic native eligibility reason "+id);
                var old=body(message,client());verify(old.get()==0x64&&old.getInt()==id&&old.getInt()==0&&!old.hasRemaining(),"Interlude eligibility reason changed");
            }
            for(int id:new int[]{1691,1692,1858}){
                c.clear();c.sendPacket(new SystemMessage(id).addPcName(p));connected(c);
                c.clear();c.sendPacket(new SystemMessage(id));connected(c);verify(!c.frames.isEmpty(),"repeat native refusal absent");
            }
            var cursed=new SystemMessage(1750).addItemName(8190);b=body(cursed,c);verify(b.get()==0x62&&Short.toUnsignedInt(b.getShort())==1750&&b.get()==2&&b.get()==0&&string(b).equals(p.getName())&&b.get()==3&&b.getInt()==8190&&!b.hasRemaining(),"Classic cursed weapon registration parameters");
            org.l2jmobius.gameserver.config.OlympiadConfig.OLYMPIAD_ENABLED=false;
            var oly=Olympiad.getInstance();field(oly,"_inCompPeriod",true);field(oly,"_compEnd",System.currentTimeMillis()+3600000);field(oly,"_classBasedRegisters",new java.util.concurrent.ConcurrentHashMap<Integer,List<Player>>());field(oly,"_nonClassBasedRegisters",new java.util.concurrent.CopyOnWriteArrayList<Player>());
            verify(!oly.registerNoble(p,false),"non-noble eligibility bypassed");field(p,"_noble",true);
            @SuppressWarnings("unchecked") var nobles=(Map<Integer,StatSet>)P110Fields.value(oly,"NOBLES");var noble=new StatSet();noble.set("olympiad_points",18);noble.set("class_id",57);noble.set("char_name",p.getName());nobles.put(p.getObjectId(),noble);
            for(boolean classed:new boolean[]{false,true}){verify(oly.registerNoble(p,classed),"native registration");verify(oly.isRegistered(p),"registration list missing");verify(!oly.registerNoble(p,classed),"duplicate registration allowed");verify(oly.unRegisterNoble(p)&&!oly.isRegistered(p),"native cancellation");}connected(c);
            var second=player(p,1,"Second");var sc=new Recorder(second);var spec=player(p,2,"Spectator");var oc=new Recorder(spec);
            var managerType=Class.forName("org.l2jmobius.gameserver.model.olympiad.OlympiadManager");var getManager=managerType.getDeclaredMethod("getInstance");getManager.setAccessible(true);var manager=getManager.invoke(null);
            @SuppressWarnings("unchecked") var games=(Map<Integer,Object>)P110Fields.value(manager,"_olympiadInstances");
            var gameType=Class.forName("org.l2jmobius.gameserver.model.olympiad.OlympiadGame");var competition=Class.forName("org.l2jmobius.gameserver.model.olympiad.CompetitionType");var category=org.l2jmobius.gameserver.model.olympiad.CompetitionType.NON_CLASSED;
            var gameCtor=gameType.getDeclaredConstructor(int.class,competition,List.class);gameCtor.setAccessible(true);var game=gameCtor.newInstance(0,category,List.of(p,second));games.put(0,game);
            c.clear();sc.clear();verify((Boolean)invoke(game,"portPlayersToArena"),"native arena entry failed");connected(c,sc);verify(p.isInOlympiadMode()&&second.isInOlympiadMode()&&has(c,0x7d)&&has(sc,0x7d),"participant mode absent");
            verify(ClassicOlympiadView.matches().size()==1&&ClassicOlympiadView.matches().getFirst().state()==1,"standby arena snapshot");
            p.setTeleporting(false);second.setTeleporting(false);
            verify((Boolean)invoke(game,"makeCompetitionStart"),"native competition start failed");connected(c,sc);verify(ClassicOlympiadView.matches().getFirst().state()==2,"playing arena snapshot");
            // Match the native GameTask's start publication: both opponent packets carry side 1 in Interlude.
            c.clear();sc.clear();p.sendPacket(new ExOlympiadUserInfo(second,1));second.sendPacket(new ExOlympiadUserInfo(p,1));connected(c,sc);hud(c,p,second);hud(sc,p,second);
            var frozen=org.l2jmobius.gameserver.network.protocol.classic110.P110OlympiadPackets.selfStatus(new ExOlympiadUserInfo(p,1),second);
            var frozenOpponent=org.l2jmobius.gameserver.network.protocol.classic110.P110OlympiadPackets.status(new ExOlympiadUserInfo(second,1));
            int savedSide=second.getOlympiadSide();second.setOlympiadSide(-1);b=body(frozen,sc);extended(b,0x7b);verify(b.get()==savedSide,"queued participant side changed during cleanup");b=body(frozenOpponent,c);extended(b,0x7b);verify(b.get()==savedSide,"queued opponent side changed during cleanup");second.setOlympiadSide(savedSide);
            oc.clear();Olympiad.addSpectator(0,spec,true);connected(c,sc,oc);verify(spec.inObserverMode()&&spec.getOlympiadGameId()==0&&has(oc,0x7d)&&has(oc,0x7b),"native spectator enter/competitor publication");
            oc.clear();p.setCurrentHp(p.getMaxHp()/2.0);p.setCurrentCp(p.getMaxCp()/2.0);p.broadcastStatusUpdate();var statusTask=(ScheduledFuture<?>)P110Fields.value(p,"_broadcastStatusUpdateTask");if(statusTask!=null)statusTask.get(5,TimeUnit.SECONDS);connected(c,sc,oc);verify(has(oc,0x7b),"native spectator combat HP/CP update missing");
            oc.clear();route(oc,0x10085,ints(0)).run();connected(oc);b=listFrame(oc);verify(b.getInt()==0&&b.getInt()==1&&b.getInt()==0&&b.getInt()==0&&b.getInt()==1&&b.getInt()==2&&string(b).equals(p.getName())&&string(b).equals(second.getName())&&!b.hasRemaining(),"Classic live arena list");
            oc.clear();route(oc,0x1002e,new byte[0]).run();connected(oc);verify(oc.packets.stream().anyMatch(x->x instanceof NpcHtmlMessage),"native spectator HTML list");
            var effects=p.getEffectList();@SuppressWarnings("unchecked")var buffs=(Collection<org.l2jmobius.gameserver.model.skill.BuffInfo>)P110Fields.value(effects,"_buffs");var activeBuff=(org.l2jmobius.gameserver.model.skill.BuffInfo)buffFactory.invoke(null,60,false,true);field(activeBuff,"_effects",List.of());field(activeBuff,"_effected",p);field(activeBuff,"_effector",p);buffs.add(activeBuff);
            p.updateEffectIcons();var scheduled=(ScheduledFuture<?>)P110Fields.value(effects,"_updateEffectIconTask");if(scheduled!=null)scheduled.get(5,TimeUnit.SECONDS);connected(c,sc,oc);verify(has(oc,0x7c),"native spectator buff publication missing");buffs.clear();
            invoke(game,"PlayersStatusBack");invoke(game,"portPlayersBack");connected(c,sc);
            var next=gameCtor.newInstance(1,org.l2jmobius.gameserver.model.olympiad.CompetitionType.CLASSED,List.of(p,second));games.put(1,next);p.setTeleporting(false);second.setTeleporting(false);
            verify((Boolean)invoke(next,"portPlayersToArena")&&(Boolean)invoke(next,"makeCompetitionStart"),"next native match entry failed");connected(c,sc);
            verify(ClassicOlympiadView.matches().size()==1&&ClassicOlympiadView.matches().getFirst().type()==2&&ClassicOlympiadView.matches().getFirst().arena()==1,"stale/duplicate match was advertised");
            spec.setTeleporting(false);oc.clear();route(oc,0x23,"OlympiadArenaChange 1\0".getBytes(java.nio.charset.StandardCharsets.UTF_16LE)).run();connected(oc);verify(Olympiad.getSpectatorArena(spec)==1&&spec.getOlympiadGameId()==1&&has(oc,0x2d)&&has(oc,0x7d)&&has(oc,0x7b),"native arena switching failed");
            c.clear();sc.clear();oc.clear();invoke(next,"PlayersStatusBack");invoke(next,"cleanEffects");field(next,"_gamestarted",false);invoke(next,"portPlayersBack");spec.sendPacket(ExOlympiadMatchEnd.STATIC_PACKET);connected(c,sc,oc);verify(has(oc,0x2d),"spectator match-end missing");verify(has(c,0x2d)&&has(sc,0x2d)&&has(c,0x7d)&&!p.isInOlympiadMode()&&!second.isInOlympiadMode(),"native participant return/end failed");
            spec.setTeleporting(false);oc.clear();route(oc,0x10029,new byte[0]).run();connected(oc);verify(!spec.inObserverMode()&&spec.getOlympiadGameId()==-1&&has(oc,0x7d),"native spectator leave failed");
            games.clear();oc.clear();route(oc,0x10085,ints(0)).run();connected(oc);b=listFrame(oc);verify(b.getInt()==0&&b.getInt()==0&&b.getInt()==0&&!b.hasRemaining(),"empty arena list");
            for(byte[] metadata:new byte[][]{new byte[0],ints(1)}){oc.clear();route(oc,0x10085,metadata).run();connected(oc);verify(has(oc,0xd5),"compatible refresh metadata did not publish list");}
            for(int op:new int[]{0x29,0x2e,0x85}){var bad=new Recorder(spec);var raw=ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).put((byte)0xd0).putShort((short)op).put((byte)1);raw.flip();var input=org.l2jmobius.commons.network.ReadableBuffer.of(raw);var packet=org.l2jmobius.gameserver.network.protocol.classic110.P110ClientPackets.handle(input,bad);if(packet!=null)packet.init(bad,input);verify(packet==null||!((org.l2jmobius.gameserver.network.clientpackets.ClientPacket)packet).read(),"surplus Olympiad request accepted");verify(bad.closed,"malformed Olympiad request did not reject");}
            System.out.println("PASS Classic Olympiad codec and lifecycle checks: "+checks);
        }finally{pool.shutdownNow();}
    }
}
