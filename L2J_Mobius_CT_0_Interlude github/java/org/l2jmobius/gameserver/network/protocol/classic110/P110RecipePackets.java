package org.l2jmobius.gameserver.network.protocol.classic110;
import java.nio.ByteBuffer;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Recipe/book/workshop replies, including all P110 price widths and trailers. */
public final class P110RecipePackets {
 private P110RecipePackets() {}
 public static boolean write(ServerPacket packet,GameClient client,WritableBuffer b) throws Exception {
  switch(packet) {
   case RecipeBookItemList ignored -> P110GameplayPackets.copy(packet,client,b,0xDC);
   case RecipeItemMakeInfo ignored -> {P110GameplayPackets.copy(packet,client,b,0xDD);b.writeByte(0);b.writeLong(0);}
   case RecipeShopItemInfo ignored -> {P110GameplayPackets.copy(packet,client,b,0xE0);b.writeLong(0);b.writeByte(0);b.writeLong(0);}
   case FakePlayerRecipeShopItemInfo ignored -> {P110GameplayPackets.copy(packet,client,b,0xE0);b.writeLong(0);b.writeByte(0);b.writeLong(0);}
   case RecipeShopManageList ignored -> manageList(packet,client,b);
   case RecipeShopSellList ignored -> sellList(packet,client,b);
   case FakePlayerRecipeShopSellList ignored -> sellList(packet,client,b);
   default -> {return false;}
  }
  return true;
 }
 /** CT0 body: seller, adena, common flag, book count + (recipe, slot) rows, shop count + (recipe, 0, int cost) rows. P110 widens only the cost. */
 private static void manageList(ServerPacket packet,GameClient client,WritableBuffer b) throws Exception {
  ByteBuffer d=P110GameplayPackets.nativeData(packet,client);b.writeByte(0xDE);
  P110GameplayPackets.append(b,d,12);
  int count=d.getInt();
  if(count<0 || (long)count*8+4>d.remaining())throw new IllegalArgumentException("Unexpected recipe book rows");
  b.writeInt(count);P110GameplayPackets.append(b,d,count*8);
  count=d.getInt();
  if(count<0 || (long)count*12!=d.remaining())throw new IllegalArgumentException("Unexpected recipe management rows");
  b.writeInt(count);
  for(int i=0;i<count;i++){b.writeInt(d.getInt());b.writeInt(d.getInt());b.writeLong(d.getInt());}
 }
 private static void sellList(ServerPacket packet,GameClient client,WritableBuffer b) throws Exception {
  ByteBuffer d=P110GameplayPackets.nativeData(packet,client);b.writeByte(0xDF);
  P110GameplayPackets.append(b,d,12);b.writeLong(d.getInt());
  int count=d.getInt();b.writeInt(count);
  if(count<0 || (long)count*12!=d.remaining())throw new IllegalArgumentException("Unexpected recipe shop rows");
  for(int i=0;i<count;i++){b.writeInt(d.getInt());b.writeInt(d.getInt());b.writeLong(d.getInt());}
 }
}
