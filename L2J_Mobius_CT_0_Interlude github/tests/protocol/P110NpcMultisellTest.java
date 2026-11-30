package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.*;
import org.l2jmobius.gameserver.config.custom.CommunityBoardConfig;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.handler.*;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.enums.*;
import org.l2jmobius.gameserver.model.itemcontainer.PlayerInventory;
import org.l2jmobius.gameserver.model.multisell.*;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.serverpackets.*;
import org.l2jmobius.gameserver.util.FloodProtectorSettings;

/** Actual native handler/list execution in an offline fixture; no live DB, sockets or servers. */
public final class P110NpcMultisellTest
{
    static void require(boolean ok,String why) { if(!ok) throw new AssertionError(why); }
    static class MemoryInventory extends PlayerInventory {
        int next=0x12340000; boolean capacity=true, weight=true;
        MemoryInventory(Player owner) { super(owner); }
        @Override public Item addItem(ItemProcessType process,int id,int count,Player actor,Object ref) {
            var item=getItemByItemId(id);
            if(item==null) { item=new Item(++next,ItemData.getInstance().getTemplate(id)); item.setCount(0); getItems().add(item); }
            item.setCount(item.getCount()+count);
            if(id==57) try { InterludeWireFixtures.field(this,"_adena",item); } catch(Exception e) { throw new AssertionError(e); }
            return item;
        }
        @Override public Item destroyItem(ItemProcessType process,Item item,int count,Player actor,Object ref) {
            if(item.getCount()<count) return null; item.setCount(item.getCount()-count); return item;
        }
        @Override public boolean validateCapacity(long slots) { return capacity; }
        @Override public boolean validateWeight(long amount) { return weight; }
    }
    static void encodeAll(InterludeWireFixtures.TestClient c) throws Exception {
        for(var p:List.copyOf(c.sent)) P110MultisellTest.body(p,c); require(!c.closed,"board reply disconnected client");
    }
    static void choose(InterludeWireFixtures.TestClient c,int list,int entry,int amount) {
        byte[] payload=ByteBuffer.allocate(42).order(ByteOrder.LITTLE_ENDIAN).putInt(list).putInt(entry).putLong(amount).array();
        var request=P110MultisellTest.route(c,payload); require(request!=null,"missing purchase route"); request.run();
    }
    static int successes(InterludeWireFixtures.TestClient c) throws Exception {
        int n=0; for(var p:List.copyOf(c.sent)) { byte[] b=P110MultisellTest.body(p,c); if(b.length==12 && b[0]==(byte)0xFE && b[1]==(byte)0x82 && b[2]==1) n++; } return n;
    }
    public static void main(String[] args) throws Exception {
        ServerConfig.DATAPACK_ROOT=new java.io.File(".").getCanonicalFile(); ServerConfig.SCRIPT_ROOT=ServerConfig.DATAPACK_ROOT;
        GeneralConfig.load("config"); CommunityBoardConfig.load("config"); FeatureConfig.load("config");
        FeatureConfig.ALT_SEVENSIGNS_NO_SCHEDULE=true;
        GeneralConfig.ENABLE_COMMUNITY_BOARD=true; GeneralConfig.CUSTOM_MULTISELL_LOAD=true; GeneralConfig.MULTISELL_AMOUNT_LIMIT=100;
        CommunityBoardConfig.CUSTOM_CB_ENABLED=true; CommunityBoardConfig.COMMUNITYBOARD_ENABLE_MULTISELLS=true;
        CommunityBoardConfig.COMMUNITYBOARD_PEACE_ONLY=false;
        FloodProtectorConfig.FLOOD_PROTECTOR_MULTISELL=new FloodProtectorSettings("TestMultisell");
        FloodProtectorConfig.FLOOD_PROTECTOR_SERVER_BYPASS=new FloodProtectorSettings("TestBoard");
        var asyncErrors=new CopyOnWriteArrayList<Throwable>();
        var pool=new ScheduledThreadPoolExecutor(1,r->{ var thread=new Thread(r,"BoardFixture"); thread.setUncaughtExceptionHandler((t,error)->asyncErrors.add(error)); return thread; }); var poolField=ThreadPool.class.getDeclaredField("SCHEDULED_POOL"); poolField.setAccessible(true); poolField.set(null,pool);
        try {
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player"); factory.setAccessible(true);
            var player=(Player)factory.invoke(null);
            // Native Interlude inventory publication reads SevenSigns; keep its fixture calendar stationary.
            org.l2jmobius.gameserver.managers.GlobalVariablesManager.getInstance().set("SevenSignsNoSchedulePeriodStart",System.currentTimeMillis());
            var c=P110MultisellTest.client(); c.sent=new CopyOnWriteArrayList<>();
            InterludeWireFixtures.field(player,"_client",c); InterludeWireFixtures.field(c,"_player",player);
            var inv=new MemoryInventory(player); InterludeWireFixtures.field(player,"_inventory",inv); inv.addItem(ItemProcessType.REWARD,57,1000,player,null);
            var data=org.l2jmobius.gameserver.data.xml.MultisellData.getInstance();
            @SuppressWarnings("unchecked") var lists=(Map<Integer,ListContainer>)P110Fields.value(data,"_entries");
            for(int id:new int[]{317606001,317606002,317606003,317606004,1001,1004,1006,1007}) {
                var sourceList=lists.get(id);require(sourceList!=null,"missing actual NPC list "+id);
                var preparedList=new PreparedListContainer(sourceList,false,player,null);
                for(int i=0;i<preparedList.getEntries().size();i+=40) P110MultisellTest.body(new MultiSellList(preparedList,i),c);
            }
            System.out.println("PASS actual Miss Queen and blacksmith XML lists prepare and encode");
            var template=new ListContainer(7); template.allowNpc(-1); var e=new Entry(1);
            e.addProduct(new Ingredient(1835,5,0,false,false)); e.addIngredient(new Ingredient(57,100,0,false,false)); template.getEntries().add(e);
            var prepared=new PreparedListContainer(template,false,player,null); player.setMultiSell(prepared);
            require(prepared.getEntries().getFirst().getEntryId()==100000,"fixture does not use native prepared IDs");
            c.sent.clear(); choose(c,7,100000,1); choose(c,7,100000,3);
            pool.schedule(()->{},350,TimeUnit.MILLISECONDS).get(10,TimeUnit.SECONDS);
            require(inv.getAdena()==600 && inv.getItemByItemId(1835).getCount()==20,"native repeated purchase costs/products differ");
            require(player.getMultiSell()==prepared && successes(c)==2,"repeat list lost or completion reply missing"); encodeAll(c);
            System.out.println("PASS native purchase and repeat preserve costs, products, list and success replies");
            for(int reason=0;reason<7;reason++) {
                player.setMultiSell(prepared); inv.capacity=reason!=1; inv.weight=reason!=2;
                // Insufficient money; capacity; weight; wrong list; unknown entry; native amount cap; NPC restriction.
                if(reason==6) { var restricted=new ListContainer(7); restricted.getEntries().add(e); restricted.allowNpc(999); player.setMultiSell(new PreparedListContainer(restricted,false,player,null)); }
                c.sent.clear(); choose(c,reason==3?8:7,reason==4?999999:100000,reason==0?10:reason==5?101:1);
                require(inv.getAdena()==600 && inv.getItemByItemId(1835).getCount()==20 && successes(c)==0,"refused purchase mutated inventory or acknowledged: "+reason); encodeAll(c);
            }
            System.out.println("PASS seven native purchase refusal paths retain balances and send no success reply");
            inv.capacity=true; inv.weight=true;
            // The same exchange still executes natively for an Interlude recipient, without Classic replies.
            var interlude=InterludeWireFixtures.client(); interlude.sent=new CopyOnWriteArrayList<>();
            InterludeWireFixtures.field(player,"_client",interlude); InterludeWireFixtures.field(interlude,"_player",player);
            player.setMultiSell(prepared); var nativeChoice=new org.l2jmobius.gameserver.network.clientpackets.MultiSellChoose();
            nativeChoice.init(interlude,ReadableBuffer.of(ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(7).putInt(100000).putInt(1).flip()));
            require(nativeChoice.read(),"Interlude choice decode failed"); nativeChoice.run();
            pool.schedule(()->{},350,TimeUnit.MILLISECONDS).get(10,TimeUnit.SECONDS);
            require(inv.getAdena()==500 && inv.getItemByItemId(1835).getCount()==25,"Interlude native purchase changed");
            require(interlude.sent.stream().noneMatch(packet->packet instanceof org.l2jmobius.gameserver.network.protocol.classic110.P110ServerPacket),"Classic completion leaked to Interlude");
            for(var packet:interlude.sent) InterludeWireFixtures.wire(packet,interlude,false);
            InterludeWireFixtures.field(player,"_client",c);
            System.out.println("PASS Interlude executes the same native exchange without Classic packets");
            require(asyncErrors.isEmpty(),"asynchronous fixture failure: "+asyncErrors);
        } finally { pool.shutdownNow(); }

    }
}
