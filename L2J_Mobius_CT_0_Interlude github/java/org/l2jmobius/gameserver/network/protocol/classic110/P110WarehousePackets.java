package org.l2jmobius.gameserver.network.protocol.classic110;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;
import java.util.*;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.item.WarehouseItem;
import org.l2jmobius.gameserver.model.item.holders.ItemInfo;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Native warehouse selections and transactions, encoded in the P110 container layouts. */
public final class P110WarehousePackets
{
 private P110WarehousePackets(){}
 @SuppressWarnings("unchecked")
 public static boolean write(ServerPacket packet,GameClient client,WritableBuffer b)
 {
  boolean deposit=packet instanceof WareHouseDepositList;
  if(!deposit && !(packet instanceof WareHouseWithdrawalList) && !(packet instanceof SortedWareHouseWithdrawalList))return false;
  boolean sorted=packet instanceof SortedWareHouseWithdrawalList;
  List<?> items=List.copyOf((Collection<?>)value(packet,sorted?"_objects":"_items"));
  List<Integer> stackable=new ArrayList<>();
  for(Object entry:items){
   var template=sorted?((WarehouseItem)entry).getItem():((Item)entry).getTemplate();
   if(template.isStackable())stackable.add(template.getDisplayId());
  }
  var player=client.getPlayer();
  int inventorySize=player==null?0:player.getInventory().getSize();
  int warehouseSize=player==null || player.getActiveWarehouse()==null?0:player.getActiveWarehouse().getSize();
  b.writeByte(deposit?0x41:0x42);int type=intValue(packet,"_whType");b.writeShort(type==4?1:type);
  b.writeLong(intValue(packet,"_playerAdena"));
  if(deposit)b.writeInt(warehouseSize);else b.writeShort(items.size());
  b.writeShort(stackable.size());for(int id:stackable)b.writeInt(id);
  if(deposit)b.writeShort(items.size());else b.writeInt(inventorySize);
  for(Object entry:items){
   int object;
   if(sorted){var item=(WarehouseItem)entry;object=item.getObjectId();P110ItemPackets.writeItem(item,b);}
   else{var item=(Item)entry;object=item.getObjectId();P110ItemPackets.writeItem(new ItemInfo(item),b);}
   b.writeInt(object);if(!deposit){b.writeInt(0);b.writeInt(0);}
  }
  return true;
 }
}
