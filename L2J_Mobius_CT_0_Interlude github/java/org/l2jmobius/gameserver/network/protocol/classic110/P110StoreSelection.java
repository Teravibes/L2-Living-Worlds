package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.holders.TradeItem;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Resolves Classic buy-window slots to the exact inventory objects advertised to that session. */
public final class P110StoreSelection
{
 private record Row(int objectId, int itemId, int enchant, int price, int available, int wanted) {}
 private record Selection(int owner, List<Row> rows) {}
 // Values contain only primitives, so a disconnected client cannot be retained by its snapshot.
 private static final Map<GameClient, Selection> SELECTIONS = Collections.synchronizedMap(new WeakHashMap<>());
 private P110StoreSelection() {}
 public static void clear(GameClient client) { SELECTIONS.remove(client); }
 public static boolean isWindow(ServerPacket packet)
 {
  return packet instanceof FakePlayerStoreListBuy || packet instanceof PrivateStoreListBuy
   || packet instanceof PrivateStoreListSell || packet instanceof FakePlayerStoreListSell;
 }

 /** Recheck the exact selected instance at execution, after any queue delay or inventory change. */
 public static boolean live(GameClient client, byte[] body)
 {
  ByteBuffer input=ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
  input.getInt();int count=input.getInt();
  if(count==0) return true;
  var player=client.getPlayer();if(player==null) return false;
  for(int i=0;i<count;i++)
  {
   int object=input.getInt(),id=input.getInt(),enchant=Short.toUnsignedInt(input.getShort());
   input.getShort();int quantity=input.getInt();input.getInt();
   var item=player.getInventory().getItemByObjectId(object);
   if(item==null || item.getId()!=id || item.getEnchantLevel()!=enchant || item.getCount()<quantity) return false;
  }
  return true;
 }

 public static void remember(GameClient client, ServerPacket packet)
 {
  if (packet instanceof FakePlayerStoreListBuy)
  {
   List<Row> rows = new ArrayList<>();
   for (Object row : (List<?>) P110Fields.value(packet, "_rows"))
    rows.add(new Row(P110Fields.intValue(row,"itemObjectId"), P110Fields.intValue(row,"itemId"), P110Fields.intValue(row,"enchant"), P110Fields.intValue(row,"price"), P110Fields.intValue(row,"sellable"), P110Fields.intValue(row,"wanted")));
   SELECTIONS.put(client, new Selection(P110Fields.intValue(packet,"_objectId"), List.copyOf(rows)));
  }
  else if (packet instanceof PrivateStoreListBuy)
  {
   List<Row> rows = new ArrayList<>();
   for (Object value : (Collection<?>) P110Fields.value(packet,"_items"))
   {
    TradeItem item = (TradeItem) value;
    rows.add(new Row(item.getObjectId(),item.getItem().getId(),item.getEnchant(),item.getPrice(),item.getCount(),item.getStoreCount()));
   }
   SELECTIONS.put(client,new Selection(P110Fields.intValue(packet,"_objId"),List.copyOf(rows)));
  }
  else if (packet instanceof PrivateStoreListSell || packet instanceof FakePlayerStoreListSell) clear(client);
 }

 /** Input has already passed exact-length, option and numeric-width validation. */
 public static byte[] resolve(GameClient client, byte[] body)
 {
  ByteBuffer input = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
  int owner=input.getInt(),count=input.getInt();
  if (count==0) { clear(client); return body; }
  Selection selection=SELECTIONS.get(client);
  if (selection==null || selection.owner()!=owner) return null;
  byte[] translated=body.clone();ByteBuffer output=ByteBuffer.wrap(translated).order(ByteOrder.LITTLE_ENDIAN);
  Set<Integer> objects=new HashSet<>();
  for(int i=0;i<count;i++)
  {
   int offset=input.position(),slot=input.getInt(),item=input.getInt(),enchant=Short.toUnsignedInt(input.getShort());
   input.getShort();int quantity=input.getInt(),price=input.getInt();
   if(slot<1 || slot>selection.rows().size()) return null;
   Row row=selection.rows().get(slot-1);
   if(row.objectId()<1 || item!=row.itemId() || enchant!=row.enchant() || price!=row.price()
     || quantity<1 || quantity>row.available() || quantity>row.wanted() || !objects.add(row.objectId())) return null;
   output.putInt(offset,row.objectId());
  }
  // Native execution still checks live inventory ownership, eligibility, demand, funds and shop locking.
  return translated;
 }
}
