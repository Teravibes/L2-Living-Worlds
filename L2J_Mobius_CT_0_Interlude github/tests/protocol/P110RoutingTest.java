package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import org.l2jmobius.commons.network.*;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Exercises the actual profile router and shared-packet wire cache boundary. */
public final class P110RoutingTest
{
 private static int checks;
 private static void check(boolean value,String label){if(!value)throw new AssertionError(label);checks++;}
 private static TestClient selected() throws Exception
 {
  TestClient c=client();
  Class profile=Class.forName("org.l2jmobius.gameserver.network.protocol.ProtocolProfile");
  Object p=Enum.valueOf(profile,"CLASSIC_110");
  check((boolean)GameClient.class.getMethod("selectProtocolProfile",profile).invoke(c,p),"110 profile selected once");
  return c;
 }
 public static void main(String[] args) throws Exception
 {
  TestClient modern=selected();
  check(modern.getProtocolProfile().getRevision()==110,"revision");
  check(modern.getProtocolProfile().requiresEncryption(),"P110 encryption mandatory");
  modern.setConnectionState(ConnectionState.ENTERING);
  modern.setConnectionState(ConnectionState.IN_GAME);
  check(modern.getConnectionState()==ConnectionState.IN_GAME,"P110 world state allowed");
  modern.setConnectionState(ConnectionState.CONNECTED);
  for(boolean modernFirst:new boolean[]{false,true})
  {
   TestClient old=client();DeleteObject packet=new DeleteObject(0x11223344);packet.sendInBroadcast();
   byte[] a=wire(packet,modernFirst?modern:old,false),b=wire(packet,modernFirst?old:modern,false);
   String legacy=HexFormat.of().formatHex(modernFirst?b:a),p110=HexFormat.of().formatHex(modernFirst?a:b);
   check(legacy.equals("0b00124433221100000000"),"legacy cached bytes retained");
   check(p110.equals("0800084433221100"),"P110 donor DeleteObject and no legacy cache reuse");
  }
  PacketHandler<GameClient> router=(PacketHandler<GameClient>)Class.forName("org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler").getConstructor().newInstance();
  TestClient first=client();
  field(first,"_connection",new ProtocolTestConnection());
  field(first,"_closing",new java.util.concurrent.atomic.AtomicBoolean());
  field(first,"_disconnecting",new java.util.concurrent.atomic.AtomicBoolean());
  ReadableBuffer body=ReadableBuffer.of(ByteBuffer.wrap(new byte[]{0x0e,110,0,0,0}).order(ByteOrder.LITTLE_ENDIAN));
  ReadablePacket<GameClient> packet=router.handlePacket(body,first);
  check(packet!=null,"P110 negotiation dispatched");packet.init(first,body);
  check(((ClientPacket)packet).read(),"P110 bootstrap decoded");packet.run();
  check(first.getProtocolProfile().getRevision()==110 && first.isProtocolOk(),"router chose P110");
  check(first.sent.size()==1,"bootstrap key queued");
  byte[] key=wire(first.sent.get(0),first,true);
  check(key.length==26 && key[2]==0x2e && key[3]==1,"actual P110 key frame");
  check(first.isClassicCryptReady(),"cipher activation published");
  TestClient bad=client();ReadableBuffer invalid=ReadableBuffer.of(ByteBuffer.wrap(new byte[]{0x0e,111,0,0,0}).order(ByteOrder.LITTLE_ENDIAN));
  check(router.handlePacket(invalid,bad)==null && bad.closed,"unknown revision rejected");
  TestClient full=client();byte[] fullHello=new byte[269];fullHello[0]=0x0e;fullHello[1]=110;
  ReadablePacket<GameClient> fullPacket=router.handlePacket(ReadableBuffer.of(ByteBuffer.wrap(fullHello).order(ByteOrder.LITTLE_ENDIAN)),full);
  check(fullPacket!=null && !full.closed && full.getProtocolProfile().getRevision()==110,"observed 269-byte P110 negotiation supported");
  TestClient moving=selected();moving.setConnectionState(ConnectionState.IN_GAME);moving.setProtocolOk(true);field(moving,"_classicCryptReady",true);
  byte[] position=ByteBuffer.allocate(25).order(ByteOrder.LITTLE_ENDIAN).put((byte)0x59).putInt(10).putInt(20).putInt(30).putInt(40).putInt(0).putInt(123).array();
  ReadableBuffer positionBody=ReadableBuffer.of(ByteBuffer.wrap(position).order(ByteOrder.LITTLE_ENDIAN));
  ReadablePacket<GameClient> movement=router.handlePacket(positionBody,moving);movement.init(moving,positionBody);
  check(((ClientPacket)movement).read() && !moving.closed,"ValidatePosition donor prefix with trailing metadata");
  ReadableBuffer mapBody=ReadableBuffer.of(ByteBuffer.wrap(new byte[]{0x6c}).order(ByteOrder.LITTLE_ENDIAN));
  ReadablePacket<GameClient> mapRequest=router.handlePacket(mapBody,moving);
  check(mapRequest!=null,"P110 map request routed");mapRequest.init(moving,mapBody);
  check(((ClientPacket)mapRequest).read(),"P110 empty map request decoded");
  ServerPacket actions=(ServerPacket)Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110BasicActions").getConstructor().newInstance();
  byte[] actionWire=wire(actions,selected(),false);
  check(actionWire[2]==(byte)0xfe && actionWire[3]==0x60 && actionWire[4]==0,"P110 basic action list opcode");
  ByteBuffer actionData=ByteBuffer.wrap(actionWire).order(ByteOrder.LITTLE_ENDIAN);actionData.position(5);int count=actionData.getInt();boolean attack=false,pickup=false;
  for(int i=0;i<count;i++){int id=actionData.getInt();attack|=id==2;pickup|=id==5;}
  actionData.position(9);boolean recommendation=false;for(int i=0;i<count;i++)recommendation|=actionData.getInt()==40;
  check(recommendation,"Recommendation action advertised");
  check(count>=50,"Native-supported action catalog includes social and summon actions");
  check(attack && pickup && !actionData.hasRemaining(),"attack/pickup action IDs advertised with exact framing");
  Class<?> teleport=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110Teleport");
  var activate=teleport.getMethod("afterRelocation",GameClient.class,int.class,org.l2jmobius.gameserver.model.Location.class);
  TestClient traveller=selected();traveller.setConnectionState(ConnectionState.IN_GAME);
  activate.invoke(null,traveller,0x11223344,new org.l2jmobius.gameserver.model.Location(10,20,30,40));
  check(traveller.sent.size()==1,"P110 relocation activates destination once");
  check(HexFormat.of().formatHex(wire(traveller.sent.get(0),traveller,false)).equals("2100fe4a01443322110a000000140000001e000000000000002800000000000000"),"P110 FE014A activation frame matches donor");
  TestClient legacyTraveller=client();
  activate.invoke(null,legacyTraveller,1,new org.l2jmobius.gameserver.model.Location(10,20,30,40));
  check(legacyTraveller.sent.isEmpty(),"Interlude receives no P110 teleport activation");
  activate.invoke(null,null,1,new org.l2jmobius.gameserver.model.Location(10,20,30,40));
  ReadableBuffer appeared=ReadableBuffer.of(ByteBuffer.wrap(new byte[]{0x3a}).order(ByteOrder.LITTLE_ENDIAN));
  ReadablePacket<GameClient> arrival=router.handlePacket(appeared,moving);check(arrival!=null,"P110 arrival acknowledgement routed");arrival.init(moving,appeared);
  check(((ClientPacket)arrival).read(),"P110 arrival acknowledgement decoded");
  org.l2jmobius.gameserver.config.PlayerConfig.MAX_ITEM_IN_PACKET=8;
  String[] storeFrames={"c264000000","3100000000010000006400000003000000000000000700000000000000","97500072006f00620065000000","96","9d500072006f00620065000000","9c","42500072006f0062006500000000000000","4301000000","44","45500072006f00620065000000"};
  for(String frame:storeFrames){
   ReadableBuffer input=ReadableBuffer.of(ByteBuffer.wrap(HexFormat.of().parseHex(frame)).order(ByteOrder.LITTLE_ENDIAN));
   ReadablePacket<GameClient> request=router.handlePacket(input,moving);
   check(request!=null,"Store/party request routed: "+frame.substring(0,2));request.init(moving,input);
   check(((ClientPacket)request).read(),"Store/party request decoded: "+frame.substring(0,2));
  }
  String[] shortcutFrames={"3d030000001c0000002800000000000000000000000000000000000000","3d03000000210000000000000000000000010000000000000000000000","3d030000000200000002000000ffffffff01000000","3d030000000c000000280000000000000001000000","3d010000000d000000640000000000000001000000","3f0c000000"};
  for(String frame:shortcutFrames){
   ReadableBuffer input=ReadableBuffer.of(ByteBuffer.wrap(HexFormat.of().parseHex(frame)).order(ByteOrder.LITTLE_ENDIAN));
   ReadablePacket<GameClient> request=router.handlePacket(input,moving);
   check(request!=null,"Hotbar registration/deletion routed: "+frame.substring(0,2));request.init(moving,input);
   check(((ClientPacket)request).read(),"P110 hotbar request decoded to native fields");
  }
  String[] auditFrames={"d03900","d03a00","1a64000000","1b01000000640000000300000000000000","1c01000000","5501000000","7f010000000000000001000000","800000000009000000010000005000000000000000500072006f00620065000000","812a0000000000000000000000","1601000000","17640000000100000000000000000000000000000000000000","60640000000100000000000000","836400000001000000c800000001000000000000000100000000000000","9f6400000001000000010000003900000000000000010000000000000001000000000000000000000000000000000000000000","b501000000","b664000000","b764000000","b864000000","b9","ba500072006f00620065000000","bb01000000640000000300000000000000","bc","be6400000064000000","bf64000000640000000000000000000000","c0","d00600500072006f00620065000000","d0070001000000","d00800500072006f00620065000000","d0090064000000","d00a000100000000000000","d00b0001000000","d00c00500072006f00620065000000","d01b00500072006f0062006500000000000000","d01c00000000000000000001000000","d02500","d02d0064000000","d02f00500072006f00620065000000","d0300001000000","d0310001000000010000005000000000000000","d04200"};
  for(String frame:auditFrames){
   ReadableBuffer input=ReadableBuffer.of(ByteBuffer.wrap(HexFormat.of().parseHex(frame)).order(ByteOrder.LITTLE_ENDIAN));
   ReadablePacket<GameClient> request=router.handlePacket(input,moving);
   check(request!=null,"Audited request routed: "+frame.substring(0,Math.min(6,frame.length())));request.init(moving,input);
   check(((ClientPacket)request).read(),"Audited request decoded without surplus native fields");
  }
  System.out.println("P110 routing checks: "+checks);
 }
}
