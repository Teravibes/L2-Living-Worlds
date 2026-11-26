package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import org.l2jmobius.commons.network.*;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.network.clientpackets.ProtocolVersion;
import org.l2jmobius.gameserver.network.protocol.*;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Immutable legacy bytes, recipient cache isolation and independent connection cipher/profile policy. */
public final class P110InterludeCompatibilityTest
{
 private static int checks;
 private static void check(boolean value,String name){if(!value)throw new AssertionError(name);checks++;}
 private static TestClient classic()throws Exception{var c=client();check(c.selectProtocolProfile(ProtocolProfile.CLASSIC_110),"select Classic");return c;}
 private static void cipher(GameClient c)throws Exception{var e=new Encryption();e.setKey(new byte[]{1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16});field(c,"_encryption",e);}
 public static void main(String[] args)throws Exception
 {
  for(boolean classicFirst:new boolean[]{false,true}){
   var old=client();var modern=classic();var shared=new DeleteObject(0x11223344);shared.sendInBroadcast();
   byte[] first=wire(shared,classicFirst?modern:old,false),second=wire(shared,classicFirst?old:modern,false);
   check(HexFormat.of().formatHex(classicFirst?second:first).equals("0b00124433221100000000"),"Interlude broadcast cache bytes");
   check(HexFormat.of().formatHex(classicFirst?first:second).equals("0800084433221100"),"Classic bypasses Interlude wire cache");
  }
  var router=new ProtocolPacketHandler();var old=client();
  var hello=ReadableBuffer.of(ByteBuffer.wrap(new byte[]{0,(byte)0xea,2,0,0}).order(ByteOrder.LITTLE_ENDIAN));
  var nativePacket=router.handlePacket(hello,old);
  check(nativePacket instanceof ProtocolVersion && old.getProtocolProfile()==ProtocolProfile.INTERLUDE_746,"746 keeps original handler");
  check(!old.selectProtocolProfile(ProtocolProfile.CLASSIC_110),"Interlude profile immutable");
  for(int revision:new int[]{111,166}){
   var unknown=client();var input=ReadableBuffer.of(ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).put((byte)0x0e).putInt(revision).flip());
   check(router.handlePacket(input,unknown)==null && unknown.closed && !unknown.isProtocolProfileSelected(),"unsupported revision has no Interlude fallback");
  }
  var modern=classic();check(!modern.selectProtocolProfile(ProtocolProfile.INTERLUDE_746),"Classic profile immutable");
  var notReady=classic();check(!notReady.decrypt(ReadableBuffer.of(ByteBuffer.wrap(new byte[8])),0,8) && notReady.closed,"Classic rejects input before published key");
  boolean encryption=ServerConfig.PACKET_ENCRYPTION;
  try{
   ServerConfig.PACKET_ENCRYPTION=false;cipher(modern);cipher(old);
   var packet=new DeleteObject(7);byte[] clear=wire(packet,modern,false);
   check(Arrays.equals(clear,wire(packet,modern,true)) && modern.isClassicCryptReady(),"Classic first-key publication enables cipher");
   check(!Arrays.equals(clear,wire(packet,modern,true)),"Classic encrypts even if legacy encryption is disabled");
   check(Arrays.equals(wire(packet,old,false),wire(packet,old,true)),"Interlude retains disabled-encryption policy");
  }finally{ServerConfig.PACKET_ENCRYPTION=encryption;}
  try{new P110BasicActions().writeData(old);throw new AssertionError("Classic packet leaked into Interlude");}catch(IllegalArgumentException expected){checks++;}
  System.out.println("PASS "+checks+" mixed Classic/Interlude cache, profile, routing, cipher and cross-profile checks");
 }
}
