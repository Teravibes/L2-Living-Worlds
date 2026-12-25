package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.Armor;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.enums.ItemLocation;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;
import static org.l2jmobius.gameserver.network.P110Nov30Test.*;

/** Shipped client's 16,Q drag frame through native unequip and actual inventory mutation. */
public final class P110UnequipDragTest
{
    static int checks;
    static void verify(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    static byte[] mask(long mask,int width){var b=ByteBuffer.allocate(width).order(ByteOrder.LITTLE_ENDIAN);if(width==8)b.putLong(mask);else b.putInt((int)mask);return b.array();}
    static Item item(Player p,BodyPart part,int object){
        var set=new StatSet();set.set("item_id",9000);set.set("name","Drag fixture");set.set("bodypart",part==BodyPart.DECO?"talisman":part==BodyPart.BROOCH_JEWEL?"brooch_jewel":part.name().replace("_","").toLowerCase(Locale.ROOT));set.set("weight",0);
        var item=new Item(object,new Armor(set));item.setOwnerId(p.getObjectId());return item;
    }
    public static void main(String[] args)throws Exception{
        var pf=ThreadPool.class.getDeclaredField("SCHEDULED_POOL");pf.setAccessible(true);var pool=new ScheduledThreadPoolExecutor(1);pf.set(null,pool);
        try{
            var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);
            org.l2jmobius.gameserver.config.FloodProtectorConfig.FLOOD_PROTECTOR_USE_ITEM=new org.l2jmobius.gameserver.util.FloodProtectorSettings("UseItem");
            var p=(Player)factory.invoke(null);p.getStatus().disableRegeneration();var c=new Recorder(p);var inventory=p.getInventory();
            var masks=new LinkedHashSet<Integer>();for(BodyPart part:BodyPart.values())if(P110TransactionInput.unequipSlot(part.getMask())>=0)masks.add(part.getMask());masks.add(0x4080);
            int object=10000;
            for(int width:new int[]{4,8})for(int bits:masks){
                final int slot=P110TransactionInput.unequipSlot(bits);var equipped=item(p,BodyPart.fromPaperdollSlot(slot),object++);
                inventory.getItems().add(equipped);inventory.setPaperdollItem(slot,equipped);c.clear();
                verify(equipped.isEquipped()&&inventory.getPaperdollItem(slot)==equipped,"fixture not equipped");
                var request=route(c,0x16,mask(Integer.toUnsignedLong(bits),width));verify(request!=null,"drag packet refused "+width);
                var nativePacket=P110Fields.value(request,"_nativePacket");verify(P110Fields.value(nativePacket,"_slot")==BodyPart.fromPaperdollSlot(slot),"wrong native slot");request.run();p.flushInventoryUpdate();
                verify(!c.closed&&c.errors.isEmpty(),"drag disconnected "+bits+" "+c.errors);
                verify(inventory.getPaperdollItem(slot)==null&&!equipped.isEquipped()&&equipped.getItemLocation()==ItemLocation.INVENTORY&&inventory.getItemByObjectId(equipped.getObjectId())==equipped,"native inventory mutation missing "+bits);
                verify(c.packets.stream().anyMatch(x->x instanceof InventoryUpdate),"changed item update missing");inventory.getItems().remove(equipped);
            }
            var chest=item(p,BodyPart.CHEST,object++);inventory.getItems().add(chest);inventory.setPaperdollItem(Inventory.PAPERDOLL_CHEST,chest);
            for(long unsupported:new long[]{0,-1L,(1L<<32)|BodyPart.CHEST.getMask(),(1L<<32)|(1L<<33),1L<<36,1L<<40,Long.MIN_VALUE}){
                c.clear();var request=route(c,0x16,mask(unsupported,8));verify(request!=null,"unsupported 64-bit slot rejected session");request.run();
                verify(!c.closed&&!c.isClassicProtocolRejected()&&c.errors.isEmpty()&&c.packets.getLast() instanceof ActionFailed&&inventory.getPaperdollItem(Inventory.PAPERDOLL_CHEST)==chest,"high slot narrowed/unequipped/disconnected");
            }
            field(p,"_isParalyzed",true);c.clear();route(c,0x16,mask(BodyPart.CHEST.getMask(),8)).run();
            verify(!c.closed&&c.errors.isEmpty()&&inventory.getPaperdollItem(Inventory.PAPERDOLL_CHEST)==chest,"native paralyzed refusal bypassed");field(p,"_isParalyzed",false);
            c.clear();route(c,0x19,ints(chest.getObjectId(),0)).run();p.flushInventoryUpdate();
            verify(!c.closed&&c.errors.isEmpty()&&!chest.isEquipped()&&inventory.getPaperdollItem(Inventory.PAPERDOLL_CHEST)==null,"right-click native UseItem unequip regressed "+c.errors);
            for(int width:new int[]{0,1,2,3,5,6,7,9,10,12,16,24}){
                var invalid=new Recorder(p);verify(route(invalid,0x16,new byte[width])==null&&invalid.closed,"invalid unequip width accepted "+width);
            }
            System.out.println("PASS Classic equipped-item drag 16,Q and legacy 16,D across all supported masks, native inventory mutation and refusals: "+checks+" checks");
        }finally{pool.shutdownNow();}
    }
}
