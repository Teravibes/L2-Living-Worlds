package org.l2jmobius.gameserver.network;
import java.nio.*;
import java.util.*;
import org.l2jmobius.gameserver.network.protocol.classic110.P110TransactionInput;
import org.l2jmobius.gameserver.config.PlayerConfig;
public final class P110TransactionInputTest {
 private static byte[] trade(long count){return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(100).putLong(count).array();}
 private static void reject(int opcode,byte[] body){try{P110TransactionInput.normalize(opcode,body);throw new AssertionError("Accepted invalid transaction");}catch(IllegalArgumentException|ArithmeticException expected){}}
 public static void main(String[] args){
  PlayerConfig.MAX_ITEM_IN_PACKET=8;
  byte[] result=P110TransactionInput.normalize(0x1b,trade(3));
  if(!Arrays.equals(result,ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(100).putInt(3).array()))throw new AssertionError("Trade quantity conversion");
  reject(0x1b,trade(2147483648L));reject(0x1b,trade(0));reject(0x1b,Arrays.copyOf(trade(3),17));
  reject(0x16,new byte[]{-1,-1,-1,-1});
  for(int mask:new int[]{0x80,0x4000}){
   byte[] unequip=P110TransactionInput.normalize(0x16,ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(mask).array());
   if(ByteBuffer.wrap(unequip).order(ByteOrder.LITTLE_ENDIAN).getInt()!=org.l2jmobius.gameserver.model.itemcontainer.Inventory.PAPERDOLL_RHAND)throw new AssertionError("Weapon mask mapping");
  }

  byte[] invalidRecipe=ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(100).putLong(2147483648L).array();reject(0xbb,invalidRecipe);
  byte[] emptyWorkshop=ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0).array();if(P110TransactionInput.normalize(0xbb,emptyWorkshop)!=emptyWorkshop)throw new AssertionError("Empty workshop list closes natively");
  reject(0xbb,ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(-1).array());
  byte[] invalidBuy=ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).putInt(100).putInt(1).putInt(200).putLong(1).putLong(-1).array();reject(0x83,invalidBuy);
  System.out.println("PASS audited trade/shop/workshop/item bounds and narrowing checks");
 }
}
