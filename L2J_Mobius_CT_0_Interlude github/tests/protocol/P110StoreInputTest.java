package org.l2jmobius.gameserver.network;
import java.nio.*;
import java.util.Arrays;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.network.protocol.classic110.P110StoreInput;
public final class P110StoreInputTest {
 private static void check(boolean b){if(!b)throw new AssertionError();}
 private static byte[] sell(long count,long price){return ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).putInt(0).putInt(1).putInt(100).putLong(count).putLong(price).array();}
 private static void reject(byte[] b){try{P110StoreInput.normalize(0x31,b);throw new AssertionError("Accepted invalid transaction");}catch(IllegalArgumentException|ArithmeticException expected){}}
 public static void main(String[] args){
  PlayerConfig.MAX_ITEM_IN_PACKET=8;
  byte[] result=P110StoreInput.normalize(0x31,sell(3,7));
  check(Arrays.equals(result,ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).putInt(0).putInt(1).putInt(100).putInt(3).putInt(7).array()));
  reject(sell(2147483648L,7));reject(sell(3,2147483648L));reject(sell(0,7));reject(sell(3,-1));reject(Arrays.copyOf(sell(3,7),29));
  ByteBuffer b=ByteBuffer.allocate(58).order(ByteOrder.LITTLE_ENDIAN);b.putInt(1).putInt(57).putShort((short)0).putShort((short)0).putLong(3).putLong(7).putInt(0).putInt(0).putShort((short)-2);
  byte[] bought=P110StoreInput.normalize(0x9a,b.array());
  check(Arrays.equals(bought,ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(57).putInt(0).putInt(3).putInt(7).array()));
  b.putInt(28,1);try{P110StoreInput.normalize(0x9a,b.array());throw new AssertionError("Accepted unsupported augmentation");}catch(IllegalArgumentException expected){}
  System.out.println("PASS P110 store width, bounds, shape and option checks");
 }
}
