package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.xml.*;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Folk;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.gameserver.model.skill.holders.SkillLearn;
import org.l2jmobius.gameserver.network.clientpackets.RequestAcquireSkillInfo;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;
import static org.l2jmobius.gameserver.network.P110Nov30Test.*;

/** Classic Alt+K skill window: 0x90 list, FE:FC class info and trainerless learning hook, off unless a module registers. */
public final class P110SkillWindowTest
{
    static int checks;
    static void verify(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    static void run(Recorder c,int op,int id,int level,int type)throws Exception{var r=route(c,op,ints(id,level,type));verify(r!=null,"route missing "+op);r.run();verify(!c.closed&&c.errors.isEmpty(),"Classic recipient rejected: "+c.errors);}
    static boolean sent90(Recorder c){return c.frames.stream().anyMatch(f->(f[2]&255)==0x90);}
    static ByteBuffer frame(Recorder c,int op){var f=c.frames.stream().filter(x->(x[2]&255)==op).findFirst().orElseThrow();return ByteBuffer.wrap(Arrays.copyOfRange(f,2,f.length)).order(ByteOrder.LITTLE_ENDIAN);}
    static void settle(ScheduledThreadPoolExecutor pool)throws Exception{pool.schedule(()->{},500,TimeUnit.MILLISECONDS).get(5,TimeUnit.SECONDS);}
    static long sp(SkillLearn s,Player p){return s.getCalculatedLevelUpSp(p.getPlayerClass(),p.getLearningClass());}
    static void info(ByteBuffer b,SkillLearn s,Player p){
        verify((b.get()&255)==0xfe&&b.getShort()==0xfc&&b.getInt()==s.getSkillId()&&b.getInt()==s.getSkillLevel()&&b.getLong()==sp(s,p)&&b.getShort()==s.getGetLevel()&&b.getShort()==0&&b.getInt()==s.getRequiredItems().size(),"FE:FC header");
        for(var i:s.getRequiredItems())verify(b.getInt()==i.getId()&&b.getLong()==i.getCount(),"FE:FC item");
        verify(b.getInt()==0&&!b.hasRemaining(),"FE:FC removed skills/trailing");
    }
    public static void main(String[] args)throws Exception
    {
        var f=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");f.setAccessible(true);var pool=new ScheduledThreadPoolExecutor(1);f.set(null,pool);
        try{
            ServerConfig.DATAPACK_ROOT=new java.io.File(".");
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);var first=(Player)factory.invoke(null);first.getStatus().disableRegeneration();
            org.l2jmobius.gameserver.managers.IdManager.getInstance();
            var set=new StatSet();set.set("id",30057);set.set("name","TrainerFixture");set.set("type","Folk");set.set("baseHpMax",100);set.set("baseMpMax",100);
            var template=new NpcTemplate(set);template.setSkills(Map.of());var trainer=new Folk(template);trainer.getStatus().disableRegeneration();trainer.setXYZ(1000,1000,-10000);
            var databaseField=org.l2jmobius.commons.database.DatabaseFactory.class.getDeclaredField("DATABASE_POOL");databaseField.setAccessible(true);var emptyDatabase=databaseField.get(null);
            var p=P110LearnSkillsTest.player(first,0);var c=new Recorder(p);P110SocialMacroTest.recordDatabase();
            var trees=SkillTreeData.getInstance();var cls=p.getPlayerClass();
            var available=trees.getAvailableSkills(p,cls,false,false);verify(!available.isEmpty(),"fixture class has no learnable skills");
            var selected=available.stream().filter(s->s.getLevelUpSp()>0&&s.getRequiredItems().isEmpty()&&s.getPreReqSkills().isEmpty()&&SkillData.getInstance().getSkill(s.getSkillId(),s.getSkillLevel())!=null).findFirst().orElseThrow();
            int id=selected.getSkillId(),level=selected.getSkillLevel();long cost=sp(selected,p);

            // Hook off: nothing changes. No 0x90, no trainerless learning, native 0x73 handler.
            P110LearnSkillPackets.setSkillWindowLearning(null);
            p.sendSkillList();settle(pool);verify(!sent90(c)&&c.packets.stream().anyMatch(x->x instanceof org.l2jmobius.gameserver.network.serverpackets.SkillList),"hook off must send the skill list and no 0x90");
            p.setSp(10000000);p.setLastFolkNPC(null);c.clear();P110SocialMacroTest.sql.clear();run(c,0x7c,id,level,0);
            verify(p.getSkillLevel(id)<level&&p.getSp()==10000000&&c.packets.isEmpty()&&P110SocialMacroTest.sql.isEmpty(),"hook off: no-trainer CLASS learn must stay refused");
            var off=route(c,0x73,ints(id,level,0));off.run();verify(c.packets.isEmpty(),"hook off: no-trainer 0x73 answered");
            verify(P110Fields.value(off,"_nativePacket") instanceof RequestAcquireSkillInfo,"0x73 must stay a native RequestAcquireSkillInfo");

            // Hook on: records what reaches it, learns nothing itself.
            var calls=new ArrayList<int[]>();java.util.function.BiPredicate<Player,int[]> hook=(pl,req)->{calls.add(req);return false;};
            P110LearnSkillPackets.setSkillWindowLearning(hook);
            selected.getRequiredItems().add(new ItemHolder(1099,2));
            try{
                // 0x90 bytes: available rows, then next-available rows (first-level class skills above the player's level).
                c.clear();p.sendSkillList();settle(pool);verify(sent90(c),"hook on: Classic client got no 0x90");
                var expected=new ArrayList<>(available);var tree=trees.getCompleteClassSkillTree(cls);int min=trees.getMinLevelForNewSkill(p,tree);verify(min>20,"fixture has no next level");
                for(var s:tree.values())if(s.isLearnedByNpc()&&s.getSkillLevel()==1&&s.getGetLevel()>=min&&s.getGetLevel()<=PlayerConfig.PLAYER_MAXIMUM_LEVEL)expected.add(s);
                verify(expected.size()>available.size(),"fixture has no next-available row");
                var b=frame(c,0x90);verify((b.get()&255)==0x90&&Short.toUnsignedInt(b.getShort())==expected.size(),"0x90 count");
                var seen=new ArrayList<SkillLearn>();
                for(int i=0;i<expected.size();i++){
                    int rid=b.getInt(),rlevel=Short.toUnsignedInt(b.getShort());var row=trees.getClassSkill(rid,rlevel,cls);verify(row!=null&&expected.contains(row)&&!seen.contains(row),"0x90 row not offered/duplicated "+rid+"/"+rlevel);seen.add(row);
                    verify(b.getLong()==sp(row,p)&&(b.get()&255)==row.getGetLevel()&&b.get()==0&&b.get()==row.getRequiredItems().size(),"0x90 row fields");
                    for(var item:row.getRequiredItems())verify(b.getInt()==item.getId()&&b.getLong()==item.getCount(),"0x90 item");
                    verify(b.get()==0,"0x90 removed skills");
                }
                verify(!b.hasRemaining()&&seen.containsAll(expected)&&expected.indexOf(seen.get(available.size()))>=available.size(),"0x90 trailing/missing rows or next rows not after available rows");
                verify(seen.subList(0,available.size()).equals(available),"0x90 available rows order");

                // FE:FC bytes, without a trainer and with one; next-available row too.
                var next=expected.get(expected.size()-1);
                for(var row:new SkillLearn[]{selected,next}){
                    p.setLastFolkNPC(null);c.clear();run(c,0x73,row.getSkillId(),row.getSkillLevel(),0);verify(c.packets.size()==1&&!c.frames.isEmpty(),"no-trainer FE:FC missing");info(frame(c,0xfe),row,p);
                }
                p.setXYZ(trainer.getX(),trainer.getY(),trainer.getZ());p.setLastFolkNPC(trainer);c.clear();run(c,0x73,id,level,0);verify(c.packets.size()==1,"trainer FE:FC missing");info(frame(c,0xfe),selected,p);
                // Unoffered: future level of an offered skill, and a skill id that is not in the class tree.
                c.clear();run(c,0x73,id,level+7,0);run(c,0x73,1,1,0);verify(c.packets.isEmpty(),"unoffered class skill info answered");
                // Non-CLASS types never reach the hook and 0x73 stays native for them (no trainer).
                p.setLastFolkNPC(null);c.clear();for(int type:new int[]{10,2}){run(c,0x7c,id,level,type);run(c,0x73,id,level,type);}verify(calls.isEmpty()&&c.packets.isEmpty(),"fishing/pledge request reached the hook or was answered");
                // No-trainer CLASS learn reaches the hook with {id, level}; the hook decides, the core changes nothing.
                p.setSp(10000000);c.clear();run(c,0x7c,id,level,0);verify(calls.size()==1&&calls.get(0)[0]==id&&calls.get(0)[1]==level,"hook did not get {id, level}");
                verify(p.getSkillLevel(id)<level&&p.getSp()==10000000&&c.packets.isEmpty(),"core changed state on a hooked request");
                // A valid trainer keeps the native path: the hook is not called.
                p.setXYZ(trainer.getX(),trainer.getY(),trainer.getZ());p.setLastFolkNPC(trainer);template.getTeachInfo().clear();template.addTeachInfo(List.of(cls));calls.clear();run(c,0x7c,id,level,0);verify(calls.isEmpty(),"valid trainer request went to the hook");
                // A Folk in range that cannot teach this class (merchant) is the last NPC: the request still reaches the hook; hook off it stays refused.
                template.getTeachInfo().clear();calls.clear();p.setLastFolkNPC(trainer);p.setSp(10000000);c.clear();run(c,0x7c,id,level,0);verify(calls.size()==1&&calls.get(0)[0]==id&&calls.get(0)[1]==level,"non-teaching Folk request did not reach the hook");
                P110LearnSkillPackets.setSkillWindowLearning(null);calls.clear();run(c,0x7c,id,level,0);verify(calls.isEmpty()&&p.getSkillLevel(id)<level&&p.getSp()==10000000&&c.packets.isEmpty(),"hook off: non-teaching Folk request changed state");P110LearnSkillPackets.setSkillWindowLearning(hook);
                // Class change in progress sends an empty list.
                field(p,"_subclassLock",true);p.setLastFolkNPC(null);c.clear();p.sendSkillList();settle(pool);var e=frame(c,0x90);verify((e.get()&255)==0x90&&e.getShort()==0&&!e.hasRemaining(),"changing class must send an empty list");field(p,"_subclassLock",false);
                // setLearnAnywhere wins over the hook: the native checks, charges and messages run with no trainer.
                calls.clear();p.setLastFolkNPC(null);p.setSp(10000000);var allow=new boolean[]{false};P110LearnSkillPackets.setLearnAnywhere(pl->allow[0]);
                // The jail check loads the punishments once: give that load a database that refuses, then record again.
                databaseField.set(null,new com.zaxxer.hikari.HikariDataSource(){@Override public java.sql.Connection getConnection()throws java.sql.SQLException{throw new java.sql.SQLException("no punishments fixture");}});
                org.l2jmobius.gameserver.managers.PunishmentManager.getInstance();P110SocialMacroTest.recordDatabase();
                selected.getRequiredItems().add(new ItemHolder(1099,2));
                c.clear();p.sendSkillList();settle(pool);run(c,0x7c,id,level,0);verify(!sent90(c)&&calls.isEmpty()&&p.getSkillLevel(id)<level&&p.getSp()==10000000,"predicate false: must offer and learn nothing");
                allow[0]=true;c.clear();run(c,0x7c,id,level,0);verify(p.getSkillLevel(id)<level&&p.getSp()==10000000&&!c.packets.isEmpty(),"missing item: native refusal message, no charge");
                selected.getRequiredItems().clear();
                c.clear();run(c,0x7c,id,level+7,0);verify(c.packets.isEmpty()&&p.getSp()==10000000,"unoffered level learned without trainer");
                p.setPrivateStoreType(org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType.SELL);c.clear();run(c,0x7c,id,level,0);verify(p.getSkillLevel(id)<level&&p.getSp()==10000000&&c.packets.size()==1,"store mode must refuse with a message");p.setPrivateStoreType(org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType.NONE);
                c.clear();run(c,0x7c,id,level,0);settle(pool);verify(p.getSkillLevel(id)==level&&p.getSp()==10000000-cost&&calls.isEmpty()&&sent90(c),"trainerless learn: skill, one SP charge, refreshed window");
                P110LearnSkillPackets.setLearnAnywhere(null);

                // Interlude client never gets 0x90.
                databaseField.set(null,emptyDatabase);var old=P110LearnSkillsTest.player(first,0);var legacy=client();old.setClient(legacy);P110LearnSkillPackets.skillListSent(old);verify(legacy.sent.isEmpty(),"Interlude client got a skill window packet");
                verify((body(org.l2jmobius.gameserver.network.serverpackets.AcquireSkillDone.STATIC_PACKET,legacy).get()&255)==0x8e,"Interlude bytes changed");
            }finally{selected.getRequiredItems().clear();P110LearnSkillPackets.setSkillWindowLearning(null);P110LearnSkillPackets.setLearnAnywhere(null);}
            System.out.println("PASS Classic skill window list, class info and learning hook, off by default: "+checks+" checks");
        }finally{pool.shutdownNow();}
    }
}
