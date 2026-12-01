package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.xml.*;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Folk;
import org.l2jmobius.gameserver.model.actor.templates.*;
import org.l2jmobius.gameserver.model.actor.appearance.PlayerAppearance;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.gameserver.model.skill.enums.AcquireSkillType;
import org.l2jmobius.gameserver.model.skill.holders.SkillLearn;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;
import static org.l2jmobius.gameserver.network.P110Nov30Test.*;

/** Actual native trainer publications, request dispatch and resource checks through Classic recipients. */
public final class P110LearnSkillsTest
{
    static int checks;
    static void verify(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    static void connected(Recorder c){verify(!c.closed&&c.errors.isEmpty(),"native NPC learning rejects Classic recipient: "+c.errors);}
    static void run(Recorder c,int op,int id,int level,int type)throws Exception{var r=route(c,op,ints(id,level,type));verify(r!=null,"native learn route missing "+op);r.run();connected(c);}
    static Player player(Player first,int cls)throws Exception{
        var ctor=Player.class.getDeclaredConstructor(int.class,PlayerTemplate.class,String.class,PlayerAppearance.class);ctor.setAccessible(true);
        var p=ctor.newInstance(first.getObjectId()+cls+1,PlayerTemplateData.getInstance().getTemplate(cls),"fixture",new PlayerAppearance((byte)0,(byte)0,(byte)0,false));
        p.setBaseClass(cls);p.setLearningClass(p.getPlayerClass());p.setName("Student"+cls);p.setTitle("");p.getStatus().disableRegeneration();p.getStat().setLevel((byte)20);field(p,"_accessLevel",first.getAccessLevel());return p;
    }
    static void list(Recorder c,List<SkillLearn> expected)throws Exception{
        var packet=c.packets.stream().filter(x->x instanceof AcquireSkillList).findFirst().orElseThrow();
        var b=body(packet,c);verify((b.get()&255)==0xfe&&b.getShort()==0xfa,"NPC trainer must use FE:FA, not automatic tab90");
        verify(b.getShort()==0&&Short.toUnsignedInt(b.getShort())==expected.size(),"trainer type/count");
        for(var s:expected){verify(b.getInt()==s.getSkillId()&&b.getShort()==s.getSkillLevel()&&b.getShort()==s.getSkillLevel(),"trainer id/next/max");verify(Byte.toUnsignedInt(b.get())==s.getGetLevel()&&b.getLong()==s.getCalculatedLevelUpSp(c.getPlayer().getPlayerClass(),c.getPlayer().getLearningClass())&&b.get()==0,"trainer required level/SP/count");}
        verify(!b.hasRemaining(),"trainer row trailing fields");
        var old=body(packet,client());verify((old.get()&255)==0x8a&&old.getInt()==0&&old.getInt()==expected.size()&&old.remaining()==20*expected.size(),"Interlude trainer frame changed");
    }
    static void acquisitionGuards(Player first,Folk trainer,NpcTemplate template)throws Exception{
        var p=player(first,0);p.getStat().setLevel((byte)80);p.setXYZ(trainer.getX(),trainer.getY(),trainer.getZ());p.setCurrentHp(p.getMaxHp());p.setLastFolkNPC(trainer);var c=new Recorder(p);template.getTeachInfo().clear();template.addTeachInfo(List.of(p.getPlayerClass()));
        var available=SkillTreeData.getInstance().getAvailableSkills(p,p.getPlayerClass(),false,false);var selected=available.stream().filter(s->s.getLevelUpSp()>0&&s.getRequiredItems().isEmpty()&&s.getPreReqSkills().isEmpty()&&SkillData.getInstance().getSkill(s.getSkillId(),s.getSkillLevel())!=null).findFirst().orElseThrow();int id=selected.getSkillId(),level=selected.getSkillLevel(),sp=selected.getCalculatedLevelUpSp(p.getPlayerClass(),p.getLearningClass());
        P110SocialMacroTest.recordDatabase();P110SocialMacroTest.sql.clear();var failures=new ArrayList<String>();
        template.getTeachInfo().clear();p.setSp(10000000);run(c,0x7c,id,level,0);if(p.getSkillLevel(id)>=level||p.getSp()!=10000000||!P110SocialMacroTest.sql.isEmpty())failures.add("wrong trainer acquisition without info");p.getSkills().remove(id);p.setSp(10000000);P110SocialMacroTest.sql.clear();template.addTeachInfo(List.of(p.getPlayerClass()));
        var future=SkillTreeData.getInstance().getCompleteClassSkillTree(p.getPlayerClass()).values().stream().filter(s->s.getSkillId()==id&&s.getSkillLevel()>level+1&&s.getGetLevel()<=80&&s.getRequiredItems().isEmpty()&&s.getPreReqSkills().isEmpty()&&SkillData.getInstance().getSkill(s.getSkillId(),s.getSkillLevel())!=null).findFirst().orElseThrow();run(c,0x7c,id,future.getSkillLevel(),0);if(p.getSkillLevel(id)>level||p.getSp()!=10000000||!P110SocialMacroTest.sql.isEmpty())failures.add("unoffered future level acquisition");p.getSkills().remove(id);p.setSp(10000000);P110SocialMacroTest.sql.clear();
        run(c,0x7c,id,level,0);run(c,0x7c,id,level,0);if(p.getSkillLevel(id)!=level||p.getSp()!=10000000-sp||P110SocialMacroTest.sql.size()!=1)failures.add("repeated request charges/persists twice");p.getSkills().remove(id);p.setSp(10000000);P110SocialMacroTest.sql.clear();
        var a=route(c,0x7c,ints(id,level,0));var b=route(c,0x7c,ints(id,level,0));var start=new CountDownLatch(1);var workers=Executors.newFixedThreadPool(2);
        try{var one=workers.submit(()->{try{start.await();a.run();}catch(InterruptedException e){throw new AssertionError(e);}});var two=workers.submit(()->{try{start.await();b.run();}catch(InterruptedException e){throw new AssertionError(e);}});start.countDown();one.get(5,TimeUnit.SECONDS);two.get(5,TimeUnit.SECONDS);}finally{workers.shutdownNow();}
        if(p.getSkillLevel(id)!=level||p.getSp()!=10000000-sp||P110SocialMacroTest.sql.size()!=1)failures.add("concurrent requests charge/persist twice");verify(failures.isEmpty(),"native acquisition guard failures: "+failures);
    }
    static void fishingTrainer(Player first,Folk wrongTrainer,NpcTemplate template)throws Exception{
        var p=player(first,0);p.getStat().setLevel((byte)80);p.setXYZ(wrongTrainer.getX(),wrongTrainer.getY(),wrongTrainer.getZ());p.setCurrentHp(p.getMaxHp());p.setLastFolkNPC(wrongTrainer);var c=new Recorder(p);template.getTeachInfo().clear();template.addTeachInfo(List.of(p.getPlayerClass()));
        var selected=SkillTreeData.getInstance().getAvailableFishingSkills(p).stream().filter(s->s.getPreReqSkills().isEmpty()&&SkillData.getInstance().getSkill(s.getSkillId(),s.getSkillLevel())!=null).findFirst().orElseThrow();int id=selected.getSkillId(),level=selected.getSkillLevel(),sp=selected.getCalculatedLevelUpSp(p.getPlayerClass(),p.getLearningClass());
        // A configured fee-free fixture isolates NPC authorization from native inventory checks (covered above).
        var originalItems=new HashSet<>(selected.getRequiredItems());selected.getRequiredItems().clear();
        try{
            P110SocialMacroTest.recordDatabase();P110SocialMacroTest.sql.clear();p.setSp(sp+500);run(c,0x7c,id,level,10);verify(p.getSkillLevel(id)<level&&p.getSp()==sp+500&&P110SocialMacroTest.sql.isEmpty(),"non-Fisherman raw fishing purchase learned/charged/persisted");
            var fisherman=new org.l2jmobius.gameserver.model.actor.instance.Fisherman(template);fisherman.getStatus().disableRegeneration();fisherman.setXYZ(wrongTrainer.getX(),wrongTrainer.getY(),wrongTrainer.getZ());p.setLastFolkNPC(fisherman);
            c.clear();fisherman.onBypassFeedback(p,"FishSkillList");connected(c);verify(c.packets.stream().anyMatch(x->x instanceof AcquireSkillList&&P110Fields.value(x,"_skillType")==AcquireSkillType.FISHING),"native Fisherman bypass did not offer fishing list");
            c.clear();run(c,0x7c,id,level,10);verify(p.getSkillLevel(id)==level&&p.getSp()==500&&P110SocialMacroTest.sql.size()==1,"native Fisherman acquisition charge/persistence failed");verify(c.packets.stream().anyMatch(x->x instanceof AcquireSkillList&&P110Fields.value(x,"_skillType")==AcquireSkillType.FISHING),"native fishing acquisition refreshed class list");
            run(c,0x7c,id,level,10);verify(p.getSp()==500&&P110SocialMacroTest.sql.size()==1,"repeated fishing purchase charged/persisted twice");
        }finally{selected.getRequiredItems().clear();selected.getRequiredItems().addAll(originalItems);}
    }
    public static void main(String[] args)throws Exception
    {
        var f=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");f.setAccessible(true);var pool=new ScheduledThreadPoolExecutor(1);f.set(null,pool);
        try{
            ServerConfig.DATAPACK_ROOT=new java.io.File(".");
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);var first=(Player)factory.invoke(null);first.getStatus().disableRegeneration();
            // Reproduce the real publication that disconnects immediately, before any info/acquire request.
            var c0=new Recorder(first);var initial=new AcquireSkillList(AcquireSkillType.CLASS);initial.addSkill(1001,1,1,123,0);c0.sendPacket(initial);connected(c0);
            org.l2jmobius.gameserver.managers.IdManager.getInstance();
            var set=new StatSet();set.set("id",30057);set.set("name","TrainerFixture");set.set("type","Folk");set.set("baseHpMax",100);set.set("baseMpMax",100);
            var template=new NpcTemplate(set);template.setSkills(Map.of());var trainer=new Folk(template);trainer.getStatus().disableRegeneration();trainer.setXYZ(1000,1000,-10000);
            if(args.length>0&&args[0].equals("guard")){acquisitionGuards(first,trainer,template);System.out.println("PASS acquisition authorization guards: "+checks);return;}
            // Human, elf, dark elf, orc and dwarf classes all publish their native eligible rows.
            var databaseField=org.l2jmobius.commons.database.DatabaseFactory.class.getDeclaredField("DATABASE_POOL");databaseField.setAccessible(true);var emptyDatabase=databaseField.get(null);
            for(int cls:new int[]{0,10,18,25,31,38,44,49,53}){
                databaseField.set(null,emptyDatabase);
                var p=player(first,cls);var c=new Recorder(p);template.getTeachInfo().clear();template.addTeachInfo(List.of(p.getPlayerClass()));p.setLastFolkNPC(trainer);p.setXYZ(trainer.getX(),trainer.getY(),trainer.getZ());p.setCurrentHp(p.getMaxHp());
                var available=SkillTreeData.getInstance().getAvailableSkills(p,p.getPlayerClass(),false,false).stream().filter(s->SkillData.getInstance().getSkill(s.getSkillId(),s.getSkillLevel())!=null).toList();verify(!available.isEmpty(),"native class fixture lacks skills "+cls);
                c.clear();Folk.showSkillList(p,trainer,p.getPlayerClass());connected(c);list(c,available);
                P110SocialMacroTest.recordDatabase();P110SocialMacroTest.sql.clear();
                var selected=available.stream().filter(s->s.getLevelUpSp()>0&&s.getRequiredItems().isEmpty()&&s.getPreReqSkills().isEmpty()).findFirst().orElseThrow();int id=selected.getSkillId(),level=selected.getSkillLevel(),sp=selected.getCalculatedLevelUpSp(p.getPlayerClass(),p.getLearningClass());
                c.clear();run(c,0x73,id,level,0);verify(c.packets.stream().anyMatch(x->x instanceof AcquireSkillInfo),"authorized native trainer info missing");
                var info=c.packets.stream().filter(x->x instanceof AcquireSkillInfo).findFirst().orElseThrow();var b=body(info,c);verify((b.get()&255)==0x91&&b.getInt()==id&&b.getInt()==level&&b.getLong()==sp&&b.getInt()==0&&b.getInt()==0&&!b.hasRemaining(),"Classic native skill info fields");
                var old=body(info,client());verify((old.get()&255)==0x8b&&old.getInt()==id&&old.getInt()==level&&old.getInt()==sp&&old.getInt()==0&&old.getInt()==0&&!old.hasRemaining(),"Interlude native info changed");
                p.setSp(sp+500);p.setLastFolkNPC(null);c.clear();run(c,0x7c,id,level,0);verify(p.getSkillLevel(id)<level&&p.getSp()==sp+500&&c.packets.isEmpty(),"remote/no-trainer learn accepted");p.setLastFolkNPC(trainer);
                p.setXYZ(trainer.getX()+10000,trainer.getY(),trainer.getZ());run(c,0x7c,id,level,0);verify(p.getSkillLevel(id)<level&&p.getSp()==sp+500,"out-of-range learn accepted");p.setXYZ(trainer.getX(),trainer.getY(),trainer.getZ());
                // Native teacher authorization remains in list and info; the adapter never creates its own skill offer.
                template.getTeachInfo().clear();c.clear();run(c,0x73,id,level,0);verify(c.packets.stream().noneMatch(x->x instanceof AcquireSkillInfo),"wrong-class trainer info accepted");c.clear();run(c,0x7c,id,level,0);verify(p.getSkillLevel(id)<level&&p.getSp()==sp+500&&P110SocialMacroTest.sql.isEmpty(),"wrong-trainer acquire without info learned/charged/persisted");template.addTeachInfo(List.of(p.getPlayerClass()));
                p.setSp(0);c.clear();run(c,0x7c,id,level,0);verify(p.getSkillLevel(id)<level&&p.getSp()==0&&c.packets.stream().anyMatch(x->x instanceof AcquireSkillList),"insufficient SP learned/did not refresh trainer class="+cls);
                p.setSp(sp+500);selected.getRequiredItems().add(new ItemHolder(57,100));c.clear();run(c,0x7c,id,level,0);verify(p.getSkillLevel(id)<level&&p.getSp()==sp+500,"missing native adena requirement consumed SP or learned");selected.getRequiredItems().clear();
                selected.getRequiredItems().add(new ItemHolder(1099,1));c.clear();run(c,0x73,id,level,0);var required=c.packets.stream().filter(x->x instanceof AcquireSkillInfo).findFirst().orElseThrow();var r=body(required,c);r.position(21);verify(r.getInt()==1&&r.getInt()==99&&r.getInt()==1099&&r.getLong()==1&&r.getInt()==50&&!r.hasRemaining(),"native spellbook info lost");c.clear();run(c,0x7c,id,level,0);verify(p.getSkillLevel(id)<level&&p.getSp()==sp+500,"missing native spellbook learned/consumed SP");selected.getRequiredItems().clear();
                verify(P110SocialMacroTest.sql.isEmpty(),"refused learning wrote persistence");c.clear();run(c,0x7c,id,level,0);verify(p.getSkillLevel(id)==level&&p.getSp()==500,"native acquire did not learn/charge exact SP");verify(P110SocialMacroTest.sql.stream().anyMatch(q->q.text().startsWith("REPLACE INTO character_skills")&&q.values().get(1).equals(p.getObjectId())&&q.values().get(2).equals(id)),"native learned skill persistence missing");pool.schedule(()->{},400,TimeUnit.MILLISECONDS).get(5,TimeUnit.SECONDS);connected(c);verify(c.packets.stream().anyMatch(x->x instanceof SkillList)&&c.packets.stream().anyMatch(x->x instanceof AcquireSkillList),"native skill-list/trainer refresh lost class="+cls+" packets="+c.packets);
            }
            for(var type:AcquireSkillType.values()){
                var c=new Recorder(first);var l=new AcquireSkillList(type);l.addSkill(1001,1,2,Integer.MAX_VALUE,0);var b=body(l,c);verify((b.get()&255)==0xfe&&b.getShort()==0xfa&&b.getShort()==(type==AcquireSkillType.FISHING?10:type.ordinal())&&b.getShort()==1,"learning type mapping");b.position(16);verify(b.getLong()==Integer.MAX_VALUE&&b.get()==0&&!b.hasRemaining(),"widened list SP or row shifted");
                var empty=body(new AcquireSkillList(type),c);verify((empty.get()&255)==0xfe&&empty.getShort()==0xfa&&empty.getShort()==(type==AcquireSkillType.FISHING?10:type.ordinal())&&empty.getShort()==0&&!empty.hasRemaining(),"empty trainer list frame");
                var skillSet=new StatSet();skillSet.set("skillName","WireFixture");skillSet.set("skillId",1001);skillSet.set("skillLevel",3);skillSet.set("getLevel",20);skillSet.set("levelUpSp",123);var learn=new SkillLearn(skillSet);learn.getRequiredItems().add(new ItemHolder(57,2));learn.getRequiredItems().add(new ItemHolder(1099,2));
                var detailed=new AcquireSkillInfo(type,learn,Integer.MAX_VALUE);for(Object req:(List<?>)P110Fields.value(detailed,"_reqs"))if(P110Fields.intValue(req,"itemId")==57)field(req,"count",0x100000002L);var info=body(detailed,c);verify((info.get()&255)==0x91&&info.getInt()==1001&&info.getInt()==3&&info.getLong()==Integer.MAX_VALUE&&info.getInt()==(type==AcquireSkillType.FISHING?10:type.ordinal())&&info.getInt()==2,"multi-requirement info header");var quantities=new HashMap<Integer,Long>();for(int i=0;i<2;i++){verify(info.getInt()==99,"native requirement type");int item=info.getInt();long count=info.getLong();quantities.put(item,count);verify(info.getInt()==50,"native requirement unknown field");}verify(quantities.equals(Map.of(57,0x100000002L,1099,2L))&&!info.hasRemaining(),"64-bit requirements truncated/reordered fields");
                var done=body(AcquireSkillDone.STATIC_PACKET,c);verify((done.get()&255)==0x94&&!done.hasRemaining(),"Classic trainer completion frame");var old=body(AcquireSkillDone.STATIC_PACKET,client());verify((old.get()&255)==0x8e&&!old.hasRemaining(),"Interlude done changed");
            }
            var fishing=SkillTreeData.getInstance().getFishingSkillTree().values().iterator().next();var fishClient=new Recorder(first);var fishInfo=body(new AcquireSkillInfo(AcquireSkillType.FISHING,fishing),fishClient);verify(fishInfo.getInt(17)==10,"fishing info type must be10");
            for(int op:new int[]{0x73,0x7c}){
                var c=new Recorder(first);var r=route(c,op,ints(fishing.getSkillId(),fishing.getSkillLevel(),10));verify(r!=null,"fishing native route missing");var nativePacket=P110Fields.value(r,"_nativePacket");verify(P110Fields.value(nativePacket,"_skillType")==AcquireSkillType.FISHING,"Classic fishing10 did not reach native fishing1");
                for(byte[] bad:new byte[][]{new byte[0],new byte[11],new byte[13],ints(1,1,1),ints(1,1,3),ints(1,65537,0),ints(0,1,0)}){var reject=new Recorder(first);verify(route(reject,op,bad)==null&&reject.closed,"malformed learn-skill request accepted");}
            }
            databaseField.set(null,emptyDatabase);acquisitionGuards(first,trainer,template);databaseField.set(null,emptyDatabase);fishingTrainer(first,trainer,template);
            System.out.println("PASS Classic native NPC trainer lists, info/acquire resource authorization and unchanged Interlude frames: "+checks+" checks");
        }finally{pool.shutdownNow();}
    }
}














