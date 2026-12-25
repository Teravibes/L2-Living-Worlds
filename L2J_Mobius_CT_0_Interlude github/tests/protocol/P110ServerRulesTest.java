package org.l2jmobius.gameserver.network;

import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.*;
import org.l2jmobius.gameserver.data.AugmentationData;
import org.l2jmobius.gameserver.data.xml.*;
import org.l2jmobius.gameserver.managers.ItemManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.MountType;
import org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType;
import org.l2jmobius.gameserver.model.actor.instance.Pet;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.options.Augmentation;
import org.l2jmobius.gameserver.modules.ServerRules;
import org.l2jmobius.gameserver.network.clientpackets.AbstractRefinePacket;
import org.l2jmobius.gameserver.network.serverpackets.ChooseInventoryItem;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;
import static org.l2jmobius.gameserver.network.P110Nov30Test.*;

/** ServerRules: removal fee, possible augment options, the enchant scroll refusals and the adena watcher. */
public final class P110ServerRulesTest
{
    static int checks;
    static void verify(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}

    static int fee(String grade,int crystals,boolean augmented)throws Exception
    {
        var set=new StatSet();set.set("item_id",199500);set.set("name","Fee fixture");set.set("bodypart","rhand");set.set("weapon_type","SWORD");set.set("crystal_type",grade);set.set("crystal_count",crystals);
        var item=new Item(70000,new Weapon(set));
        if(augmented){var augmentation=(Augmentation)allocate(Augmentation.class);field(augmentation,"_effectsId",1);item.setAugmentationUnsaved(augmentation);}
        return ServerRules.augmentRemovalFee(item);
    }

    static void fees()throws Exception
    {
        verify(fee("C",1719,true)==95000&&fee("C",1720,true)==150000&&fee("C",2451,true)==150000&&fee("C",2452,true)==210000,"C fees");
        verify(fee("B",1745,true)==240000&&fee("B",1746,true)==270000,"B fees");
        verify(fee("A",2159,true)==330000&&fee("A",2160,true)==390000&&fee("A",2823,true)==390000&&fee("A",2824,true)==420000,"A fees");
        verify(fee("S",1,true)==480000&&fee("D",100,true)==-1&&fee("NONE",0,true)==-1,"S fee, unpriced grades");
        verify(fee("B",1746,false)==270000&&fee("D",100,false)==-1,"priced by grade before the first augmentation");
    }

    /** Rolls augmentations: every half must be in the set; returns the halves seen. */
    static Set<Integer> roll(AugmentationData data,int stone,boolean magic,int rolls,Set<Integer> possible)
    {
        var seen=new HashSet<Integer>();
        for(int i=0;i<rolls;i++){
            int id=data.generateRandomAugmentation(AbstractRefinePacket.lifeStoneLevel(stone),AbstractRefinePacket.lifeStoneGrade(stone),magic,stone).getAugmentationId();
            seen.add(id&0xFFFF);seen.add(id>>>16);
        }
        for(int id:seen)verify(possible.contains(id),"rolled option "+id+" missing for stone "+stone+" magic "+magic);
        return seen;
    }

    static void retailOptions()throws Exception
    {
        var data=AugmentationData.getInstance();
        var xml=DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new File("data/stats/augmentation/retailchances.xml"));
        var rows=new HashMap<String,Set<Integer>>();
        var augments=xml.getElementsByTagName("augment");
        for(int i=0;i<augments.getLength();i++){
            var augment=(org.w3c.dom.Element)augments.item(i);var stone=(org.w3c.dom.Element)augment.getParentNode().getParentNode().getParentNode();var weapon=(org.w3c.dom.Element)stone.getParentNode();
            if(Float.parseFloat(augment.getAttribute("chance"))>0)rows.computeIfAbsent(weapon.getAttribute("type")+stone.getAttribute("id"),_->new HashSet<>()).add(Integer.parseInt(augment.getAttribute("id")));
        }
        int stones=0;
        for(int stone=8723;stone<=8762;stone++)for(boolean magic:new boolean[]{false,true}){
            var possible=ServerRules.augmentOptions(stone,magic);var expected=rows.get((magic?"mage":"warrior")+stone);
            verify(expected!=null&&possible.equals(expected),"retail set differs from the rows with a chance for stone "+stone+" magic "+magic);stones++;
            roll(data,stone,magic,600,possible);
        }
        verify(stones==80&&ServerRules.augmentOptions(57,false).isEmpty(),"stone count / not a stone");
    }

    static void customOptions()throws Exception
    {
        PlayerConfig.RETAIL_LIKE_AUGMENTATION=false;
        try{
            var constructor=AugmentationData.class.getDeclaredConstructor();constructor.setAccessible(true);var data=constructor.newInstance();
            for(int stone=8723;stone<=8762;stone++)for(boolean magic:new boolean[]{false,true})roll(data,stone,magic,1500,data.possibleOptions(stone,magic));
            // One level 0 stone per grade, rolled until the set is used up: it holds nothing a roll cannot give.
            for(int stone:new int[]{8723,8733,8743,8753}){var possible=data.possibleOptions(stone,false);var seen=roll(data,stone,false,600000,possible);verify(seen.equals(possible),"stone "+stone+" lists "+(possible.size()-seen.size())+" options no roll gave");}
        }finally{PlayerConfig.RETAIL_LIKE_AUGMENTATION=true;}
    }

    static Item give(Player p,int id,int count){return p.getInventory().addItem(ItemProcessType.REWARD,id,count,p,null);}

    static void scrolls(Recorder c)throws Exception
    {
        var p=c.getPlayer();var scroll=give(p,956,3);final int count=scroll.getCount();var other=give(p,1060,1);
        c.clear();verify(ServerRules.canUseEnchantScroll(p,scroll)&&c.packets.isEmpty()&&p.getActiveEnchantItemId()==Player.ID_NONE,"usable scroll: true, silent, nothing opened");
        verify(!ServerRules.canUseEnchantScroll(p,other)&&!ServerRules.canUseEnchantScroll(p,null),"not a scroll");
        field(p,"_mountType",MountType.STRIDER);c.clear();verify(!ServerRules.canUseEnchantScroll(p,scroll)&&c.packets.size()==1,"mounted: the handler's message");field(p,"_mountType",MountType.NONE);
        p.setPrivateStoreType(PrivateStoreType.SELL);c.clear();verify(!ServerRules.canUseEnchantScroll(p,scroll)&&c.packets.size()==2,"store: UseItem's message and ActionFailed");p.setPrivateStoreType(PrivateStoreType.NONE);
        p.setFishing(true);c.clear();verify(!ServerRules.canUseEnchantScroll(p,scroll)&&c.packets.size()==1,"fishing");p.setFishing(false);
        field(p,"_isEnchanting",true);c.clear();verify(!ServerRules.canUseEnchantScroll(p,scroll)&&c.packets.size()==1,"enchant in progress");field(p,"_isEnchanting",false);
        c.clear();verify(ServerRules.canUseEnchantScroll(p,scroll)&&c.packets.stream().noneMatch(x->x instanceof ChooseInventoryItem)&&scroll.getCount()==count&&p.getInventory().getItemByObjectId(scroll.getObjectId())==scroll,"refusals left state behind");
    }

    static final List<String> events=new ArrayList<>();
    static void expect(String... expected){verify(events.equals(List.of(expected)),"adena events "+events+" expected "+List.of(expected));events.clear();}

    /** A pet's pickup is the earning; taking it from the pet only moves it. */
    static void petPickup(Recorder c)throws Exception
    {
        var p=c.getPlayer();
        var database=org.l2jmobius.commons.database.DatabaseFactory.class.getDeclaredField("DATABASE_POOL");database.setAccessible(true);
        database.set(null,new com.zaxxer.hikari.HikariDataSource(){@Override public java.sql.Connection getConnection()throws java.sql.SQLException{throw new java.sql.SQLException("no database fixture");}});
        // The world managers this loads on the way expect a database that fails cleanly; item saves then only log.
        GeoEngineConfig.GEODATA_PATH=java.nio.file.Files.createTempDirectory("geo");
        NpcConfig.INVENTORY_MAXIMUM_PET=12;
        var set=new StatSet();set.set("id",12077);set.set("name","Wolf");set.set("type","Pet");set.set("level",15);set.set("baseHpMax",100);set.set("baseMpMax",100);
        var template=new NpcTemplate(set);template.setSkills(Map.of());
        var pet=new Pet(template,p,give(p,2375,1),(byte)15);pet.getStatus().disableRegeneration();pet.setXYZ(1000,1000,-10000);
        ServerRules.watchAdena((player,change)->events.add("p "+change[0]+" "+change[1]+" "+player.getAdena()));
        int before=p.getAdena();
        for(int amount:new int[]{77,5}){ // a new stack, then merged into it
            var drop=ItemManager.createItem(ItemProcessType.DROP,Inventory.ADENA_ID,amount,null,null);drop.spawnMe(1000,1000,-10000);
            pet.doPickupItem(drop);expect("p "+amount+" 0 "+before);
        }
        var bag=pet.getInventory().getItemByItemId(Inventory.ADENA_ID);verify(bag!=null&&bag.getCount()==82,"adena in the pet bag");
        pet.transferItem(ItemProcessType.TRANSFER,bag.getObjectId(),82,p.getInventory(),p,pet);expect("p 82 1 "+(before+82));
        ServerRules.watchAdena(null);
    }

    static void adena(Recorder c,Recorder d)throws Exception
    {
        var p=c.getPlayer();var q=d.getPlayer();int a=Inventory.ADENA_ID;
        ServerRules.watchAdena((player,change)->events.add((player==p?"p":"q")+" "+change[0]+" "+change[1]+" "+player.getAdena()));
        p.addAdena(ItemProcessType.REWARD,1000,null,false);expect("p 1000 0 1000");
        p.addAdena(ItemProcessType.LOOT,500,null,false);expect("p 500 0 1500");
        verify(p.reduceAdena(ItemProcessType.FEE,300,null,false),"reduce");expect("p -300 0 1200");
        verify(!p.reduceAdena(ItemProcessType.FEE,5000,null,false),"refused reduce");expect();
        give(p,1060,2);expect();
        // Warehouse and back, part and whole.
        var warehouse=p.getWarehouse();
        p.getInventory().transferItem(ItemProcessType.TRANSFER,p.getInventory().getAdenaInstance().getObjectId(),200,warehouse,p,null);expect("p -200 1 1000");
        p.getInventory().transferItem(ItemProcessType.TRANSFER,p.getInventory().getAdenaInstance().getObjectId(),1000,warehouse,p,null);expect("p -1000 1 0");
        warehouse.transferItem(ItemProcessType.TRANSFER,warehouse.getItemByItemId(a).getObjectId(),700,p.getInventory(),p,null);expect("p 700 1 700");
        warehouse.transferItem(ItemProcessType.TRANSFER,warehouse.getItemByItemId(a).getObjectId(),500,p.getInventory(),p,null);expect("p 500 1 1200");
        // Player trade: both sides moved. A payment (manufacture) is spent and earned.
        p.getInventory().transferItem(ItemProcessType.TRANSFER,p.getInventory().getAdenaInstance().getObjectId(),100,q.getInventory(),p,q);expect("p -100 1 1100","q 100 1 100");
        p.getInventory().transferItem(ItemProcessType.FEE,p.getInventory().getAdenaInstance().getObjectId(),100,q.getInventory(),p,q);expect("p -100 0 1000","q 100 0 200");
        // After a move the thread is unmarked again.
        p.addAdena(ItemProcessType.QUEST,1,null,false);expect("p 1 0 1001");
        p.getInventory().dropItem(ItemProcessType.DROP,p.getInventory().getAdenaInstance().getObjectId(),1,p,null);expect("p -1 0 1000");
        p.getInventory().dropItem(ItemProcessType.DROP,p.getInventory().getAdenaInstance(),p,null);expect("p -1000 0 0");
        p.addAdena(ItemProcessType.REWARD,10,null,false);p.getInventory().destroyItemByItemId(ItemProcessType.DESTROY,a,10,p,null);expect("p 10 0 10","p -10 0 0");
        // Phantoms (autopilot is one) and players without a client are skipped.
        @SuppressWarnings("unchecked")var phantoms=(Map<Integer,Object>)org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.value(PhantomManager.getInstance(),"_phantoms");
        phantoms.put(q.getObjectId(),allocate(Class.forName("org.l2jmobius.gameserver.managers.PhantomManager$PhantomData")));
        q.addAdena(ItemProcessType.REWARD,5,null,false);expect();phantoms.remove(q.getObjectId());
        q.setClient(null);q.addAdena(ItemProcessType.REWARD,5,null,false);expect();q.setClient(d);
        // A watcher that throws never breaks the change; null turns it off.
        ServerRules.watchAdena((player,change)->{throw new IllegalStateException("fixture watcher");});
        p.addAdena(ItemProcessType.REWARD,50,null,false);verify(p.getAdena()==50,"throwing watcher broke the change");
        ServerRules.watchAdena(null);p.addAdena(ItemProcessType.REWARD,1,null,false);verify(p.getAdena()==51,"change without watcher");expect();
    }

    public static void main(String[] args)throws Exception
    {
        var f=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");f.setAccessible(true);var pool=new ScheduledThreadPoolExecutor(1);f.set(null,pool);
        try{
            ServerConfig.DATAPACK_ROOT=new File(".");
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);var first=(Player)factory.invoke(null);first.getStatus().disableRegeneration();
            org.l2jmobius.gameserver.managers.IdManager.getInstance();
            var p=P110LearnSkillsTest.player(first,0);var q=P110LearnSkillsTest.player(first,10);var c=new Recorder(p);var d=new Recorder(q);
            P110EnchantTest.storage();ItemData.getInstance();OptionData.getInstance();
            PlayerConfig.RETAIL_LIKE_AUGMENTATION=true;
            PlayerConfig.RETAIL_LIKE_AUGMENTATION_NG_CHANCE=PlayerConfig.RETAIL_LIKE_AUGMENTATION_MID_CHANCE=PlayerConfig.RETAIL_LIKE_AUGMENTATION_HIGH_CHANCE=PlayerConfig.RETAIL_LIKE_AUGMENTATION_TOP_CHANCE=new int[]{55,35,7,3};
            PlayerConfig.AUGMENTATION_NG_SKILL_CHANCE=15;PlayerConfig.AUGMENTATION_MID_SKILL_CHANCE=30;PlayerConfig.AUGMENTATION_HIGH_SKILL_CHANCE=45;PlayerConfig.AUGMENTATION_TOP_SKILL_CHANCE=60;
            PlayerConfig.AUGMENTATION_NG_GLOW_CHANCE=0;PlayerConfig.AUGMENTATION_MID_GLOW_CHANCE=40;PlayerConfig.AUGMENTATION_HIGH_GLOW_CHANCE=70;PlayerConfig.AUGMENTATION_TOP_GLOW_CHANCE=100;
            PlayerConfig.AUGMENTATION_BASESTAT_CHANCE=1;
            fees();
            retailOptions();
            customOptions();
            scrolls(c);
            adena(c,d);
            petPickup(c);
            System.out.println("PASS server rules for modules: "+checks+" checks");
        }finally{ServerRules.watchAdena(null);pool.shutdownNow();}
    }
}
