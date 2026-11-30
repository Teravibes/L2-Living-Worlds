package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.data.xml.*;
import org.l2jmobius.gameserver.model.*;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.clan.ClanMember;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;
import static org.l2jmobius.gameserver.network.P110Nov30Test.*;

/** Actual native GM command authorization and all six Classic inspection send paths. */
public final class P110GmMenuTest
{
    public static class TestQuest extends org.l2jmobius.gameserver.model.script.Quest {
        TestQuest(){super(101,"test");}
        @Override public int getId(){return 101;}
    }
    public static class TestQuestState extends org.l2jmobius.gameserver.model.script.QuestState {
        TestQuest quest;
        TestQuestState(){super(null,null,(byte)0);}
        @Override public TestQuest getQuest(){return quest;}
        @Override public boolean isStarted(){return true;}
        @Override public int getCond(){return 7;}
        @Override public String getQuestName(){return quest.getName();}
    }
    static int count;
    static void verify(boolean ok,String text){count++;if(!ok)throw new AssertionError(text);}
    static byte[] request(String name,int command,boolean extra){
        byte[] text=(name+'\0').getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
        var b=ByteBuffer.allocate(text.length+(extra?8:4)).order(ByteOrder.LITTLE_ENDIAN).put(text).putInt(command);
        if(extra)b.putInt(0);return b.array();
    }
    static ByteBuffer frame(byte[] data){var b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);b.position(2);return b;}
    public static void main(String[] args)throws Exception{
        var pf=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");pf.setAccessible(true);var pool=new ScheduledThreadPoolExecutor(1);pf.set(null,pool);
        try{
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);
            var p=(Player)factory.invoke(null);p.getStatus().disableRegeneration();p.setName("Inspect");var c=new Recorder(p);
            @SuppressWarnings("unchecked") var world=(Map<Integer,Player>)P110Fields.value(World.getInstance(),"_allPlayers");world.put(p.getObjectId(),p);CharInfoTable.getInstance().addName(p);
            var access=p.getAccessLevel();
            for(int command=1;command<=6;command++){
                c.clear();var packet=route(c,0x7e,request(p.getName(),command,true));verify(packet!=null,"GM route missing");packet.run();
                verify(c.packets.isEmpty()&&!c.closed,"ordinary player gained GM inspection");
            }
            var restricted=(org.l2jmobius.gameserver.data.holders.AccessLevel)allocate(org.l2jmobius.gameserver.data.holders.AccessLevel.class);field(restricted,"_isGm",true);field(p,"_accessLevel",restricted);
            for(int command=1;command<=6;command++){c.clear();route(c,0x7e,request(p.getName(),command,false)).run();verify(c.packets.isEmpty()&&!c.closed,"allowAltG restriction bypassed");}
            field(p,"_accessLevel",AdminData.getInstance().getMasterAccessLevel());
            verify(p.isGM()&&p.getAccessLevel().allowAltG(),"GM fixture lacks access");
            var clan=(TestClan)allocate(TestClan.class);clan.leader=p;clan.target=(ClanMember)allocate(ClanMember.class);
            field(clan.target,"_name","Member");field(clan.target,"_objectId",77);field(clan.target,"_clan",clan);field(p,"_clan",clan);
            for(boolean populated:new boolean[]{false,true}){
                if(populated){var item=P110GameplayWireTest.inventoryItem(900,57,false);p.getInventory().getItems().add(item);p.getWarehouse().getItems().add(item);}
                for(boolean extra:new boolean[]{false,true})for(int command=1;command<=6;command++){
                    c.clear();var packet=route(c,0x7e,request(p.getName(),command,extra));packet.run();
                    verify(!c.closed&&c.errors.isEmpty(),"GM inspection disconnect "+command+" "+c.errors);
                    int expected=switch(command){case 1->0x95;case 2->0x96;case 3->0x97;case 4->0x99;case 5->0x9a;default->0x9b;};
                    verify(!c.frames.isEmpty()&&(c.frames.getFirst()[2]&255)==expected,"wrong GM response "+command);
                    if(command==1||command==5)verify(c.frames.size()==2&&(c.frames.get(1)[2]&255)==0xf0,"GM henna companion missing");
                    var b=frame(c.frames.getFirst());b.get();
                    if(command==3){verify(string(b).equals(p.getName())&&b.getInt()==0&&!b.hasRemaining(),"empty skills layout");}
                    if(command==4){verify(string(b).equals(p.getName())&&b.getShort()==0&&b.getShort()==0&&!b.hasRemaining(),"empty quest layout");}
                    if(command==5){verify(string(b).equals(p.getName())&&b.getInt()==p.getInventoryLimit()&&b.getShort()==1&&b.getShort()==(populated?1:0),"inventory header/count");}
                    if(command==6){verify(string(b).equals(p.getName())&&b.getLong()==0&&b.getShort()==(populated?1:0),"warehouse header/count");}
                    if(command==1){b.position(b.limit()-32);for(int i=0;i<8;i++)verify(b.getShort()==0,"element field shifted");for(int i=0;i<4;i++)verify(b.getInt()==0,"status trailer shifted");}
                }
            }
            var skill=SkillData.getInstance().getSkill(1001,1);verify(skill!=null,"nonempty skill fixture missing");p.getSkills().put(skill.getId(),skill);
            var skills=body(new GMViewSkillInfo(p),c);verify((skills.get()&255)==0x97&&string(skills).equals(p.getName())&&skills.getInt()==1,"skill count");
            verify(skills.getInt()==(skill.isPassive()?1:0)&&skills.getShort()==skill.getDisplayLevel()&&skills.getShort()==0&&skills.getInt()==skill.getDisplayId()&&skills.getInt()==-1&&skills.get()==0&&skills.get()==0&&!skills.hasRemaining(),"nonempty skill row");p.getSkills().clear();
            var quest=(TestQuest)allocate(TestQuest.class);var state=(TestQuestState)allocate(TestQuestState.class);state.quest=quest;p.setQuestState(state);
            var quests=body(new GmViewQuestInfo(p),c);verify((quests.get()&255)==0x99&&string(quests).equals(p.getName())&&quests.getShort()==1&&quests.getInt()==101&&quests.getInt()==7&&quests.getShort()==0&&!quests.hasRemaining(),"nonempty quest row");p.delQuestState(quest.getName());
            var h=henna(p,1,5000);field(p,"_henna",new org.l2jmobius.gameserver.model.item.Henna[]{h,null,null});
            var hennas=body(new GMHennaInfo(p),c);verify((hennas.get()&255)==0xf0,"henna opcode");hennas.position(hennas.position()+16);verify(hennas.getInt()==3&&hennas.getInt()==1&&hennas.getInt()==1&&hennas.getInt()==1&&hennas.getInt()==0&&hennas.getInt()==0&&hennas.getInt()==0&&!hennas.hasRemaining(),"nonempty henna row and trailer");
            c.clear();route(c,0x7e,request("Missing",5,false)).run();verify(c.packets.isEmpty()&&!c.closed,"missing target did not refuse");
            field(p,"_accessLevel",access);field(p,"_clan",null);world.remove(p.getObjectId());
            for(byte[] bad:new byte[][]{request("",1,false),request("Inspect",0,false),request("Inspect",7,false),new byte[]{65,0},Arrays.copyOf(request("Inspect",5,true),23)}){
                var invalid=new Recorder(p);verify(route(invalid,0x7e,bad)==null&&invalid.closed,"malformed GM fields accepted");
            }
            var old=body(new GMViewSkillInfo(p),client());verify((old.get()&255)==0x91&&string(old).equals(p.getName())&&old.getInt()==0&&!old.hasRemaining(),"native Interlude GM skills changed");
            System.out.println("PASS Classic Alt+G six native inspections, empty/nonempty items, GM authorization and frame validation: "+count+" checks");
        }finally{pool.shutdownNow();}
    }
}
