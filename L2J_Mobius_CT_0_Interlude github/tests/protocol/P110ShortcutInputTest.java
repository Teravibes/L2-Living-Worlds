package org.l2jmobius.gameserver.network;
import java.nio.*;
import java.util.Arrays;
import org.l2jmobius.gameserver.network.protocol.classic110.P110ShortcutInput;
public final class P110ShortcutInputTest {
 private static byte[] input(int type,int slot,int id,int sub,int character){return ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).putInt(type).putInt(slot).putInt(id).putShort((short)3).putShort((short)sub).putInt(character).array();}
 private static void reject(int opcode,byte[] b){try{P110ShortcutInput.normalize(opcode,b);throw new AssertionError("Accepted invalid shortcut");}catch(IllegalArgumentException expected){}}
 public static void main(String[] args){
  for(int type=1;type<=5;type++){
   byte[] expected=ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(type).putInt(131).putInt(100).putInt(type==2?3:-1).array();
   if(!Arrays.equals(expected,P110ShortcutInput.normalize(0x3d,input(type,131,100,0,1))))throw new AssertionError("Shortcut conversion");
  }
  reject(0x3d,input(4,-1,0,0,1));reject(0x3d,input(4,132,0,0,1));reject(0x3d,input(6,1,1,0,1));reject(0x3d,input(7,1,1,0,1));
  reject(0x3d,input(1,1,0,0,1));reject(0x3d,input(2,1,100,1,1));reject(0x3d,input(4,1,0,0,2));
  byte[] action=ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).putInt(3).putInt(2).putInt(2).putInt(-1).putInt(1).array();
  byte[] normalized=P110ShortcutInput.normalize(0x3d,action);
  if(ByteBuffer.wrap(normalized).order(ByteOrder.LITTLE_ENDIAN).getInt(12)!=-1)throw new AssertionError("Action sentinels must not be interpreted as skill sublevels");
  for(int type:new int[]{1,3,4,5})P110ShortcutInput.normalize(0x3d,input(type,1,100,65535,1));
  for(int id:new int[]{0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,24,25,26,28,29,30,31,33,34,35,37,38,40,50,51,55,56,57,58,59,60}){
   for(int length:new int[]{20,28}){
    byte[] playerAction=Arrays.copyOf(input(3,28,id,0,1),length),neutralAction=Arrays.copyOf(input(3,28,id,0,0),length);
    if(!Arrays.equals(P110ShortcutInput.normalize(0x3d,playerAction),P110ShortcutInput.normalize(0x3d,neutralAction)))throw new AssertionError("Neutral action metadata "+id);
   }
  }
  for(int type:new int[]{1,2,4,5})reject(0x3d,input(type,1,100,0,0));
  reject(0x3d,input(3,1,40,0,2));reject(0x3d,input(3,1,40,0,-1));
  byte[] captured=java.util.HexFormat.of().parseHex("03000000210000000000000000000000010000000000000000000000");
  byte[] expectedCaptured=ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(3).putInt(33).putInt(0).putInt(-1).array();
  if(!Arrays.equals(expectedCaptured,P110ShortcutInput.normalize(0x3d,captured)))throw new AssertionError("Captured live action registration");
  for(int type=1;type<=5;type++)if(!Arrays.equals(P110ShortcutInput.normalize(0x3d,input(type,1,100,0,1)),P110ShortcutInput.normalize(0x3d,Arrays.copyOf(input(type,1,100,0,1),28))))throw new AssertionError("Extended registration type "+type);
  for(int offset:new int[]{20,24}){byte[] invalid=captured.clone();invalid[offset]=1;reject(0x3d,invalid);}
  reject(0x3d,Arrays.copyOf(input(4,1,0,0,1),21));reject(0x3f,new byte[]{-1,-1,-1,-1});
  System.out.println("PASS P110 hotbar field, page, type and surplus-byte checks");
 }
}
