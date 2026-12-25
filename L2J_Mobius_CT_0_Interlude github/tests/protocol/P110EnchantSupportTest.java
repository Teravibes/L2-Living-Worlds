package org.l2jmobius.gameserver.network;

import java.io.File;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.*;
import org.l2jmobius.gameserver.data.xml.*;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.*;
import org.l2jmobius.gameserver.model.item.enchant.*;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.modules.*;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;
import static org.l2jmobius.gameserver.network.P110Nov30Test.*;
import static org.l2jmobius.gameserver.network.P110EnchantTest.*;

/** Enchant support items (lucky stones): data rows, fit rules, window reply, chance and consumption. */
public final class P110EnchantSupportTest
{
    static final int PLAIN=199010,BLESSED=199011,FOR_BLESSED=199012,SURE=199013,WEAPON=199014,SAFE=199015,LISTED=199016,ONEPIECE=199017,NONE=199018,NOT_STONE=956;
    static ItemTemplate register(int id,ItemTemplate template,String map)throws Exception{
        @SuppressWarnings("unchecked")var byId=(Map<Integer,ItemTemplate>)P110Fields.value(ItemData.getInstance(),map);byId.put(id,template);
        var all=(ItemTemplate[])P110Fields.value(ItemData.getInstance(),"_allTemplates");if(all.length<=id){all=Arrays.copyOf(all,id+1);field(ItemData.getInstance(),"_allTemplates",all);}all[id]=template;return template;
    }
    static ItemTemplate etc(int id,String type)throws Exception{var set=new StatSet();set.set("item_id",id);set.set("name","Support fixture "+id);set.set("default_action","SKILL_REDUCE");set.set("etcitem_type",type);set.set("handler","EnchantScrolls");set.set("is_stackable",true);return register(id,new EtcItem(set),"_etcItems");}
    static File xml(Path folder,String name,String rows)throws Exception{
        var xsd=new File("data/xsd/enchantItemData.xsd").getAbsoluteFile().toURI();Files.createDirectories(folder);
        return Files.writeString(folder.resolve(name),"<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<list xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:noNamespaceSchemaLocation=\""+xsd+"\">"+rows+"</list>").toFile();
    }
    static String row(int id,int bonus,String flags){return "<support id=\""+id+"\" targetGrade=\"D\" minEnchant=\"3\" maxEnchant=\"10\""+(bonus==0?"":" bonusRate=\""+bonus+"\"")+flags+" />";}
    static EnchantSupportItem stone(Player p,int id){var i=add(p,ItemData.getInstance().getTemplate(id),1);var s=EnchantItemData.getInstance().getSupportItem(i);p.getInventory().getItems().remove(i);return s;}
    static boolean fits(Player p,int stoneId,int scrollId,Item target,int level){
        var scroll=add(p,ItemData.getInstance().getTemplate(scrollId),1);var template=EnchantItemData.getInstance().getEnchantScroll(scroll);p.getInventory().getItems().remove(scroll);
        target.setEnchantLevel(level);return stone(p,stoneId).fits(template,target);
    }
    static int window(Recorder c,Item support,Item target)throws Exception{
        c.clear();route(c,0x1004a,ints(support.getObjectId(),target.getObjectId())).run();connected(c);
        var frame=c.frames.stream().filter(f->f.length==9&&(f[2]&255)==0xfe&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getShort(3)==0x83).findFirst().orElseThrow();
        return ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN).getInt(5);
    }
    static void confirm(Recorder c,Item scroll,Item target,int support)throws Exception{use(c,scroll);c.clear();route(c,0x5f,ints(target.getObjectId(),support)).run();}

    public static void main(String[] args)throws Exception
    {
        var pf=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");pf.setAccessible(true);var pool=new ScheduledThreadPoolExecutor(1);pf.set(null,pool);
        var temp=Files.createTempDirectory("support");
        try{
            ServerConfig.DATAPACK_ROOT=new File(".");
            FloodProtectorConfig.FLOOD_PROTECTOR_USE_ITEM=new org.l2jmobius.gameserver.util.FloodProtectorSettings("UseItem");
            FloodProtectorConfig.FLOOD_PROTECTOR_ENCHANT_ITEM=new org.l2jmobius.gameserver.util.FloodProtectorSettings("EnchantItem");
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);
            var p=(Player)factory.invoke(null);p.setName("Enchanter");p.getStatus().disableRegeneration();field(p,"_isOnline",true);var c=new Recorder(p);
            ItemData.getInstance();EnchantItemGroupsData.getInstance();ItemHandler.getInstance().registerHandler(new handlers.items.EnchantScrolls());
            org.l2jmobius.gameserver.managers.IdManager.getInstance();storage();
            for(int id:new int[]{PLAIN,BLESSED,FOR_BLESSED,SURE,ONEPIECE,NONE})etc(id,"SCRL_INC_ENCHANT_PROP_AM");
            etc(WEAPON,"SCRL_INC_ENCHANT_PROP_WP");etc(SAFE,"ANCIENT_CRYSTAL_ENCHANT_AM");etc(LISTED,"SCRL_ENCHANT_AM");

            // Data: module rows load (and pass the xsd); a scroll used as a stone does not; a stock row beats a module row of the same id.
            var module=temp.resolve("module");
            xml(module,"support.xml",row(PLAIN,20,"")+row(BLESSED,0," blessed=\"true\"")+row(FOR_BLESSED,30," forBlessed=\"true\"")+row(SURE,100,"")+row(NONE,0,"")+row(WEAPON,20,"")+row(NOT_STONE,20,""));
            ModuleResourceRegistry.getInstance().register(ModuleResourceType.ENCHANT_SCROLLS,module.toFile(),"support-test");
            var data=EnchantItemData.getInstance();data.load();
            var probe=add(p,ItemData.getInstance().getTemplate(PLAIN),1);verify(data.getSupportItem(probe).getBonusRate()==20&&!data.getSupportItem(probe).isBlessed()&&data.getSupportItem(probe).getMaxEnchantLevel()==10,"module support row not read");
            var scrollAsStone=add(p,ItemData.getInstance().getTemplate(NOT_STONE),1);verify(data.getSupportItem(scrollAsStone)==null&&data.getEnchantScroll(scrollAsStone)!=null,"a scroll was accepted as a support item");
            data.parseFile(xml(temp.resolve("stock"),"stock.xml",row(ONEPIECE,7,"")));data.parseFile(xml(module,"clash.xml",row(ONEPIECE,99,"")));
            var clash=add(p,ItemData.getInstance().getTemplate(ONEPIECE),1);verify(data.getSupportItem(clash).getBonusRate()==7,"stock row did not win");
            p.getInventory().getItems().remove(probe);p.getInventory().getItems().remove(scrollAsStone);p.getInventory().getItems().remove(clash);
            @SuppressWarnings("unchecked")var scrolls=(Map<Integer,EnchantScroll>)P110Fields.value(data,"_scrolls");
            var safeData=new StatSet();safeData.set("id",SAFE);safeData.set("targetGrade","D");safeData.set("maxEnchant",16);scrolls.put(SAFE,new EnchantScroll(safeData));

            // Rules.
            var legs=armor(p,true);
            var fullSet=new StatSet();fullSet.set("item_id",199020);fullSet.set("name","One-piece fixture");fullSet.set("bodypart","onepiece");fullSet.set("crystal_type","D");fullSet.set("enchant_enabled",true);
            var full=add(p,register(199020,new Armor(fullSet),"_armors"),1);
            var cSet=new StatSet();cSet.set("item_id",199021);cSet.set("name","C fixture");cSet.set("bodypart","legs");cSet.set("crystal_type","C");cSet.set("enchant_enabled",true);
            var cArmor=add(p,register(199021,new Armor(cSet),"_armors"),1);
            verify(!fits(p,PLAIN,956,legs,2)&&fits(p,PLAIN,956,legs,3)&&fits(p,PLAIN,956,legs,9)&&!fits(p,PLAIN,956,legs,10),"level range");
            verify(!fits(p,PLAIN,956,full,3)&&fits(p,PLAIN,956,full,4)&&fits(p,PLAIN,956,full,9)&&!fits(p,PLAIN,956,full,10),"one-piece level range");
            // An Improved stone (+10 to +15) starts at 10 on one-piece armor too.
            data.parseFile(xml(temp.resolve("stock"),"improved.xml","<support id=\""+PLAIN+"\" targetGrade=\"D\" minEnchant=\"10\" maxEnchant=\"16\" bonusRate=\"20\" />"));
            verify(!fits(p,PLAIN,956,full,9)&&fits(p,PLAIN,956,full,10),"one-piece improved level range");
            data.load(); // back to the module rows
            scrolls=(Map<Integer,EnchantScroll>)P110Fields.value(data,"_scrolls");scrolls.put(SAFE,new EnchantScroll(safeData));
            verify(!fits(p,PLAIN,956,cArmor,3),"wrong grade");
            verify(!fits(p,WEAPON,956,legs,3)&&!fits(p,PLAIN,955,legs,3),"weapon/armor mismatch");
            verify(fits(p,BLESSED,956,legs,3)&&!fits(p,PLAIN,6576,legs,3)&&!fits(p,BLESSED,6576,legs,3),"a plain or blessed stone needs a normal scroll");
            verify(fits(p,FOR_BLESSED,6576,legs,3)&&!fits(p,FOR_BLESSED,956,legs,3),"a forBlessed stone needs a blessed scroll");
            verify(!fits(p,PLAIN,SAFE,legs,3)&&!fits(p,FOR_BLESSED,SAFE,legs,3),"crystal scroll took a stone");
            var listedData=new StatSet();listedData.set("id",LISTED);listedData.set("targetGrade","D");listedData.set("maxEnchant",16);var listed=new EnchantScroll(listedData);listed.addItem(199000,-1);
            legs.setEnchantLevel(3);verify(listed.isValid(legs)&&!stone(p,PLAIN).fits(listed,legs),"listed-items scroll took a stone");

            // Window reply, then the enchant.
            var scroll=add(p,ItemData.getInstance().getTemplate(956),20);var plain=add(p,ItemData.getInstance().getTemplate(PLAIN),2);
            legs.setEnchantLevel(3);use(c,scroll);verify(window(c,plain,legs)==plain.getObjectId(),"fitting stone refused by the window");
            legs.setEnchantLevel(2);verify(window(c,plain,legs)==0&&p.getActiveEnchantItemId()==scroll.getObjectId(),"window accepted a stone that does not fit, or dropped the session");

            // A refused enchant takes nothing.
            PlayerConfig.ENCHANT_RATE_ARMOR=new int[]{100};
            confirm(c,scroll,legs,plain.getObjectId());outcome(c,2,0,0,0);verify(scroll.getCount()==20&&plain.getCount()==2&&legs.getEnchantLevel()==2,"refused enchant took something");
            legs.setEnchantLevel(3);
            confirm(c,scroll,legs,scroll.getObjectId());outcome(c,2,0,0,0);verify(scroll.getCount()==20&&legs.getEnchantLevel()==3,"a scroll was taken as a stone");
            // Both or neither: a stone stack that cannot be taken keeps the scroll.
            var empty=add(p,ItemData.getInstance().getTemplate(PLAIN),1);empty.setCount(0);
            confirm(c,scroll,legs,empty.getObjectId());verify(scroll.getCount()==20&&legs.getEnchantLevel()==3,"scroll taken without its stone");p.getInventory().getItems().remove(empty);

            // Success takes one of each.
            confirm(c,scroll,legs,plain.getObjectId());outcome(c,0,4,0,0);verify(scroll.getCount()==19&&plain.getCount()==1&&legs.getEnchantLevel()==4,"success did not take one of each");

            // The bonus is part of the scroll's chance, capped at 100; a sure success is not reported to the module hook.
            var told=new ArrayList<int[]>();EnchantScroll.ENCHANT_HOOK=(who,what)->told.add(what);
            var sure=add(p,ItemData.getInstance().getTemplate(SURE),3);
            for(int rate:new int[]{1,50,100}){PlayerConfig.ENCHANT_RATE_ARMOR=new int[]{rate};legs.setEnchantLevel(5);confirm(c,scroll,legs,sure.getObjectId());outcome(c,0,6,0,0);}
            verify(told.isEmpty()&&sure.getObjectId()>0&&p.getInventory().getItemByObjectId(sure.getObjectId())==null&&scroll.getCount()==16,"sure success was a gamble, or the stack was not used up");
            confirm(c,scroll,legs,sure.getObjectId());outcome(c,2,0,0,0);verify(scroll.getCount()==16&&legs.getEnchantLevel()==6,"a used-up stone still enchanted");
            PlayerConfig.ENCHANT_RATE_ARMOR=new int[]{50};legs.setEnchantLevel(5);confirm(c,scroll,legs,plain.getObjectId());
            verify(told.size()==1&&p.getInventory().getItemByObjectId(plain.getObjectId())==null,"a risky enchant with a stone was not reported");
            EnchantScroll.ENCHANT_HOOK=null;

            // Failure with a plain stone crystallizes as before; with a blessed stone the item stays at +0. Both take the stone.
            PlayerConfig.ENCHANT_RATE_ARMOR=new int[]{0};
            var blessed=add(p,ItemData.getInstance().getTemplate(BLESSED),2);var kept=armor(p,true);kept.setEnchantLevel(5);int scrollsBefore=scroll.getCount();
            confirm(c,scroll,kept,blessed.getObjectId());outcome(c,3,0,0,0);verify(kept.getEnchantLevel()==0&&p.getInventory().getItemByObjectId(kept.getObjectId())==kept&&blessed.getCount()==1&&scroll.getCount()==scrollsBefore-1,"blessed stone failure");
            // This row has no bonus, so chance 0 is a sure failure.
            var nothing=add(p,ItemData.getInstance().getTemplate(NONE),2);legs.setEnchantLevel(5);confirm(c,scroll,legs,nothing.getObjectId());
            verify(p.getInventory().getItemByObjectId(legs.getObjectId())==null&&nothing.getCount()==1,"failure with a plain stone");
            System.out.println("PASS enchant support items: "+P110EnchantTest.checks+" checks");
        }finally{
            pool.shutdownNow();
            try(var files=Files.walk(temp)){files.sorted(Comparator.reverseOrder()).forEach(f->f.toFile().delete());}
        }
    }
}
