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
   case RecipeShopManageList ignored -> {
    ByteBuffer d=P110GameplayPackets.nativeData(packet,client);b.writeByte(0xDE);
    P110GameplayPackets.append(b,d,16);int count=d.getInt();b.writeInt(count);
    P110GameplayPackets.append(b,d,Math.multiplyExact(count,8));b.writeInt(d.getInt());count=d.getInt();b.writeInt(count);
    for(int i=0;i<count;i++){b.writeInt(d.getInt());b.writeInt(d.getInt());b.writeLong(d.getInt());}
    if(d.hasRemaining())throw new IllegalArgumentException("Unexpected recipe management fields");
   }
   case RecipeShopSellList ignored -> sellList(packet,client,b);
   case FakePlayerRecipeShopSellList ignored -> sellList(packet,client,b);
   default -> {return false;}
  }
  return true;
 }
 private static void sellList(ServerPacket packet,GameClient client,WritableBuffer b) throws Exception {
  ByteBuffer d=P110GameplayPackets.nativeData(packet,client);b.writeByte(0xDF);
  P110GameplayPackets.append(b,d,12);b.writeLong(d.getInt());
  int count=d.getInt();b.writeInt(count);
  if(count<0 || (long)count*12!=d.remaining())throw new IllegalArgumentException("Unexpected recipe shop rows");
  for(int i=0;i<count;i++){b.writeInt(d.getInt());b.writeInt(d.getInt());b.writeLong(d.getInt());}
 }
}
