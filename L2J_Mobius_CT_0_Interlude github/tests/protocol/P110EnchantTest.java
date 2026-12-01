package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.*;
import org.l2jmobius.gameserver.data.xml.*;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.*;
import org.l2jmobius.gameserver.model.item.enums.ItemLocation;
import org.l2jmobius.gameserver.model.item.enchant.EnchantScroll;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;
import static org.l2jmobius.gameserver.network.P110Nov30Test.*;

/** Native scroll use and enchant mutations through actual Classic requests. */
public final class P110EnchantTest
{
    static int checks,object=80000;
    static final List<String> sql=new ArrayList<>();
    static void storage()throws Exception{
        var database=org.l2jmobius.commons.database.DatabaseFactory.class.getDeclaredField("DATABASE_POOL");database.setAccessible(true);database.set(null,new com.zaxxer.hikari.HikariDataSource(){@Override public java.sql.Connection getConnection(){return (java.sql.Connection)java.lang.reflect.Proxy.newProxyInstance(java.sql.Connection.class.getClassLoader(),new Class<?>[]{java.sql.Connection.class},(p,m,a)->{
            if(m.getName().equals("close"))return null;
            if(m.getName().equals("prepareStatement")){
                String query=(String)a[0];return java.lang.reflect.Proxy.newProxyInstance(java.sql.PreparedStatement.class.getClassLoader(),new Class<?>[]{java.sql.PreparedStatement.class},(x,n,args)->{
                    if(n.getName().startsWith("set")||n.getName().equals("close"))return null;
                    if(n.getName().equals("executeUpdate")){sql.add(query);return 1;}
                    if(n.getName().equals("execute")){sql.add(query);return true;}
                    if(n.getName().equals("executeQuery"))return java.lang.reflect.Proxy.newProxyInstance(java.sql.ResultSet.class.getClassLoader(),new Class<?>[]{java.sql.ResultSet.class},(q,t,z)->{if(t.getName().equals("next"))return false;if(t.getName().equals("close"))return null;throw new AssertionError(t);});
                    throw new AssertionError(n);
                });
            }throw new AssertionError(m);
        });}});
    }
    static void verify(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    static void connected(Recorder c){verify(!c.closed&&c.errors.isEmpty(),"enchant session/codec failure "+c.errors);}
    static Item add(Player p,ItemTemplate template,int count){var i=new Item(object++,template);i.setOwnerId(p.getObjectId());i.setItemLocation(ItemLocation.INVENTORY);i.setCount(count);p.getInventory().getItems().add(i);return i;}
    static Item armor(Player p,boolean crystals)throws Exception{var set=new StatSet();set.set("item_id",199000);set.set("name","Enchant fixture");set.set("bodypart","legs");set.set("crystal_type","D");set.set("crystal_count",crystals?100:0);set.set("enchant_enabled",true);var template=new Armor(set);@SuppressWarnings("unchecked")var armors=(Map<Integer,Armor>)P110Fields.value(ItemData.getInstance(),"_armors");armors.put(199000,template);var templates=(ItemTemplate[])P110Fields.value(ItemData.getInstance(),"_allTemplates");templates=Arrays.copyOf(templates,Math.max(templates.length,199001));templates[199000]=template;field(ItemData.getInstance(),"_allTemplates",templates);return add(p,template,1);}
    static ByteBuffer result(Recorder c){var rows=c.frames.stream().filter(f->f.length>2&&(f[2]&255)==0x87).toList();verify(rows.size()==1,"missing/duplicate enchant result");return ByteBuffer.wrap(Arrays.copyOfRange(rows.getFirst(),3,rows.getFirst().length)).order(ByteOrder.LITTLE_ENDIAN);}
    static void outcome(Recorder c,int expected,int level,int crystal,long count){connected(c);var b=result(c);verify(b.getInt()==expected&&b.getInt()==crystal&&b.getLong()==count,"enchant result status/crystals");verify(b.getInt()==0&&b.getInt()==0&&b.getInt()==0&&b.getInt()==level&&!b.hasRemaining(),"enchant result options/level/width");}
    static void use(Recorder c,Item scroll)throws Exception{c.clear();route(c,0x19,ints(scroll.getObjectId(),0)).run();connected(c);verify(c.frames.stream().anyMatch(f->f.length==7&&(f[2]&255)==0x7c&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getInt(3)==scroll.getId()),"native scroll use did not open Classic picker");}
    public static void main(String[] args)throws Exception
    {
        var pf=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");pf.setAccessible(true);var pool=new ScheduledThreadPoolExecutor(1);pf.set(null,pool);
        try{
            ServerConfig.DATAPACK_ROOT=new java.io.File(".");
            FloodProtectorConfig.FLOOD_PROTECTOR_USE_ITEM=new org.l2jmobius.gameserver.util.FloodProtectorSettings("UseItem");
            FloodProtectorConfig.FLOOD_PROTECTOR_ENCHANT_ITEM=new org.l2jmobius.gameserver.util.FloodProtectorSettings("EnchantItem");
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);
            var p=(Player)factory.invoke(null);p.setName("Enchanter");p.getStatus().disableRegeneration();field(p,"_isOnline",true);var c=new Recorder(p);
            c.sendPacket(new ChooseInventoryItem(956));connected(c);var b=body(new ChooseInventoryItem(956),c);verify(b.get()==0x7c&&b.getInt()==956&&!b.hasRemaining(),"Classic chooser bytes");
            var old=body(new ChooseInventoryItem(956),client());verify(old.get()==0x6f&&old.getInt()==956&&!old.hasRemaining(),"Interlude chooser changed");
            old=body(new EnchantResult(6),client());verify((old.get()&255)==0x81&&old.getInt()==6&&!old.hasRemaining(),"Interlude result changed");
            var legacy=client();legacy.setPlayer(p);p.setClient(legacy);for(int state:new int[]{0,1,2,3,4,5}){var nativeResult=P110EnchantPackets.outcome(p,6,state,1458,9,6);verify(nativeResult instanceof EnchantResult,"Interlude got Classic result object");old=body(nativeResult,legacy);verify((old.get()&255)==0x81&&old.getInt()==6&&!old.hasRemaining(),"native publication changed Interlude result");}p.setClient(c);
            ItemData.getInstance();EnchantItemData.getInstance();EnchantItemGroupsData.getInstance();ItemHandler.getInstance().registerHandler(new handlers.items.EnchantScrolls());
            org.l2jmobius.gameserver.managers.IdManager.getInstance();storage();
            var scroll=add(p,ItemData.getInstance().getTemplate(956),8);var target=armor(p,true);
            final int selectedObject=target.getObjectId();use(c,scroll);c.clear();route(c,0x10049,ints(target.getObjectId())).run();connected(c);verify(c.frames.stream().anyMatch(f->f.length==9&&(f[2]&255)==0xfe&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getShort(3)==0x82&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getInt(5)==selectedObject),"target selection acknowledgement");
            c.clear();route(c,0x100e4,new byte[0]).run();connected(c);verify(c.frames.stream().anyMatch(f->f.length==5&&(f[2]&255)==0xfe&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getShort(3)==0x153),"UI support-removal acknowledgement missing");
            c.clear();route(c,0x1004b,new byte[0]).run();outcome(c,2,0,0,0);verify(p.getActiveEnchantItemId()==Player.ID_NONE&&scroll.getCount()==8&&target.getEnchantLevel()==0,"cancel mutated inventory");
            use(c,scroll);var replacement=add(p,ItemData.getInstance().getTemplate(956),1);c.clear();route(c,0x100e3,ints(replacement.getObjectId(),target.getObjectId())).run();connected(c);verify(p.getActiveEnchantItemId()==replacement.getObjectId()&&c.frames.stream().anyMatch(f->f.length==9&&(f[2]&255)==0xfe&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getShort(3)==0x152),"replacement scroll acknowledgement missing");route(c,0x100e3,ints(scroll.getObjectId(),target.getObjectId())).run();connected(c);verify(p.getActiveEnchantItemId()==scroll.getObjectId()&&replacement.getCount()==1,"scroll replacement changed inventory");c.clear();route(c,0x1004a,ints(replacement.getObjectId(),target.getObjectId())).run();connected(c);verify(c.frames.stream().anyMatch(f->f.length==9&&(f[2]&255)==0xfe&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getShort(3)==0x83&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getInt(5)==0),"unsupported support item left UI waiting");
            p.setFishing(true);c.clear();route(c,0x100e3,ints(replacement.getObjectId(),target.getObjectId())).run();connected(c);verify(p.getActiveEnchantItemId()==scroll.getObjectId()&&replacement.getCount()==1&&c.frames.stream().anyMatch(f->f.length==9&&(f[2]&255)==0xfe&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getShort(3)==0x152&&ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getInt(5)==0),"refused replacement lost previous selection, consumed a scroll or omitted refusal");p.setFishing(false);connected(c);verify(p.getActiveEnchantItemId()==scroll.getObjectId(),"refused replacement lost previous selection before Continue");
            for(int width:new int[]{4,8}){PlayerConfig.ENCHANT_RATE_ARMOR=new int[]{100};c.clear();route(c,0x100e4,new byte[0]).run();c.clear();route(c,0x5f,width==4?ints(target.getObjectId()):ints(target.getObjectId(),0)).run();outcome(c,0,target.getEnchantLevel(),0,0);verify(target.getEnchantLevel()==(width==4?1:2)&&scroll.getCount()==(width==4?7:6)&&p.getActiveEnchantItemId()==Player.ID_NONE,"native success/scroll consumption missing");}
            var gate=P110Fields.value(c.getFloodProtectors(),"_enchantItem");FloodProtectorConfig.FLOOD_PROTECTOR_ENCHANT_ITEM.setProtectionInterval(1);field(gate,"_nextGameTick",Integer.MAX_VALUE);c.clear();route(c,0x5f,ints(target.getObjectId(),0)).run();connected(c);verify(p.getActiveEnchantItemId()==Player.ID_NONE&&scroll.getCount()==6&&target.getEnchantLevel()==2,"throttled Continue leaked active scroll or mutated items");field(gate,"_nextGameTick",0);FloodProtectorConfig.FLOOD_PROTECTOR_ENCHANT_ITEM.setProtectionInterval(0);
            verify(sql.stream().anyMatch(x->x.startsWith("UPDATE items")||x.startsWith("INSERT INTO items")),"native enchant persistence not called");
            use(c,scroll);c.clear();route(c,0x5f,ints(987654,0)).run();outcome(c,2,0,0,0);verify(scroll.getCount()==6&&target.getEnchantLevel()==2,"unknown target consumed scroll");
            use(c,scroll);c.clear();route(c,0x5f,ints(target.getObjectId(),1234)).run();outcome(c,2,0,0,0);verify(scroll.getCount()==6&&target.getEnchantLevel()==2,"unsupported support consumed inventory");
            var blessed=add(p,ItemData.getInstance().getTemplate(6576),2);target.setEnchantLevel(4);PlayerConfig.ENCHANT_RATE_ARMOR=new int[]{0};use(c,blessed);c.clear();route(c,0x5f,ints(target.getObjectId(),0)).run();outcome(c,3,0,0,0);verify(target.getEnchantLevel()==0&&p.getInventory().getItemByObjectId(target.getObjectId())==target&&blessed.getCount()==1,"native blessed failure not preserved");
            for(boolean crystals:new boolean[]{true,false}){target=armor(p,crystals);target.setEnchantLevel(4);int before=p.getInventory().getInventoryItemCount(1458,-1);use(c,scroll);c.clear();route(c,0x5f,ints(target.getObjectId(),0)).run();int gained=p.getInventory().getInventoryItemCount(1458,-1)-before;outcome(c,crystals?1:4,0,crystals?1458:0,gained);verify(p.getInventory().getItemByObjectId(target.getObjectId())==null&&(!crystals||gained>0),"native failure/crystal mutation missing");}
            // Native crystal bonus can report successful +0: unchanged level is not an error code.
            var zeroTarget=armor(p,true);var crystalScroll=add(p,ItemData.getInstance().getTemplate(958),1);use(c,crystalScroll);c.clear();route(c,0x5f,ints(zeroTarget.getObjectId(),0)).run();outcome(c,0,0,0,0);verify(zeroTarget.getEnchantLevel()==0&&p.getInventory().getItemByObjectId(crystalScroll.getObjectId())==null,"native zero-level success changed");
            // Native safe-scroll failure retains the old level and consumes the last scroll.
            var safeSet=new StatSet();safeSet.set("item_id",199001);safeSet.set("name","Safe fixture scroll");safeSet.set("default_action","SKILL_REDUCE");safeSet.set("etcitem_type","ANCIENT_CRYSTAL_ENCHANT_AM");safeSet.set("handler","EnchantScrolls");var safeTemplate=new EtcItem(safeSet);
            var templates=(ItemTemplate[])P110Fields.value(ItemData.getInstance(),"_allTemplates");templates=Arrays.copyOf(templates,199002);templates[199001]=safeTemplate;field(ItemData.getInstance(),"_allTemplates",templates);
            var safeData=new StatSet();safeData.set("id",199001);safeData.set("targetGrade","D");safeData.set("maxEnchant",16);@SuppressWarnings("unchecked")var scrolls=(Map<Integer,EnchantScroll>)P110Fields.value(EnchantItemData.getInstance(),"_scrolls");scrolls.put(199001,new EnchantScroll(safeData));
            target=armor(p,true);target.setEnchantLevel(4);var safe=add(p,safeTemplate,1);use(c,safe);c.clear();route(c,0x5f,ints(target.getObjectId(),0)).run();outcome(c,5,4,0,0);verify(target.getEnchantLevel()==4&&p.getInventory().getItemByObjectId(safe.getObjectId())==null,"safe failure or last-scroll consumption changed");
            var one=add(p,ItemData.getInstance().getTemplate(956),1);PlayerConfig.ENCHANT_RATE_ARMOR=new int[]{100};use(c,one);c.clear();route(c,0x5f,ints(target.getObjectId(),0)).run();outcome(c,0,5,0,0);verify(target.getEnchantLevel()==5&&p.getInventory().getItemByObjectId(one.getObjectId())==null,"last-scroll success not applied");
            c.clear();route(c,0x100e3,ints(replacement.getObjectId(),target.getObjectId())).run();connected(c);verify(p.getActiveEnchantItemId()==replacement.getObjectId(),"exhausted scroll session rejected a fresh scroll");route(c,0x1004b,new byte[0]).run();
            c.clear();route(c,0x5f,ints(target.getObjectId(),0)).run();outcome(c,2,0,0,0);verify(target.getEnchantLevel()==5,"unsolicited confirmation changed enchant");
            var wrongGrade=add(p,ItemData.getInstance().getTemplate(948),1);use(c,wrongGrade);c.clear();route(c,0x10049,ints(target.getObjectId())).run();connected(c);verify(p.getActiveEnchantItemId()==Player.ID_NONE&&p.getInventory().getItemByObjectId(wrongGrade.getObjectId())==wrongGrade,"incompatible grade target accepted or scroll consumed");
            use(c,scroll);c.clear();p.setPrivateStoreType(org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType.SELL);route(c,0x5f,ints(target.getObjectId(),0)).run();outcome(c,2,0,0,0);verify(target.getEnchantLevel()==5&&p.getActiveEnchantItemId()==Player.ID_NONE,"native store restriction bypassed");p.setPrivateStoreType(org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType.NONE);
            for(int opcode:new int[]{0x5f,0x10049,0x1004b,0x100e3,0x100e4,0x1004a})for(int width:new int[]{1,3,5,9}){var bad=new Recorder(p);var raw=ByteBuffer.allocate(3+width).order(ByteOrder.LITTLE_ENDIAN);if(opcode>255)raw.put((byte)0xd0).putShort((short)opcode);else raw.put((byte)opcode);raw.put(new byte[width]);raw.flip();var input=org.l2jmobius.commons.network.ReadableBuffer.of(raw);var request=P110ClientPackets.handle(input,bad);if(request!=null)request.init(bad,input);verify(request==null||!((org.l2jmobius.gameserver.network.clientpackets.ClientPacket)request).read(),"malformed enchant width accepted");verify(bad.closed,"malformed enchant width did not reject");}
            System.out.println("PASS Classic native scroll use, target/cancel, enchant success/failure, persistence and exact frames: "+checks+" checks");
        }finally{pool.shutdownNow();}
    }
}
