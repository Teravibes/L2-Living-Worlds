package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.l2jmobius.commons.network.*;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.clientpackets.*;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Client requests must reach native handlers without bypassing GM authorization or tutorial events. */
public final class P110AdminTutorialTest
{
 private static int failures;
 private interface Check{void run()throws Exception;}
 private static void check(String name,Check action)throws Exception{try{action.run();System.out.println("PASS "+name);}catch(AssertionError error){failures++;System.out.println("FAIL "+name+": "+error.getMessage());}}
 private static InterludeWireFixtures.TestClient client()throws Exception
 {
  var c=InterludeWireFixtures.client();c.selectProtocolProfile(ProtocolProfile.CLASSIC_110);c.setProtocolOk(true);c.setConnectionState(ConnectionState.IN_GAME);
  InterludeWireFixtures.field(c,"_classicCryptReady",true);InterludeWireFixtures.field(c,"_connection",new ProtocolTestConnection());
  InterludeWireFixtures.field(c,"_closing",new java.util.concurrent.atomic.AtomicBoolean());InterludeWireFixtures.field(c,"_disconnecting",new java.util.concurrent.atomic.AtomicBoolean());
  var p=(Player)InterludeWireFixtures.allocate(Player.class);InterludeWireFixtures.field(p,"_accessLevel",new org.l2jmobius.gameserver.data.holders.AccessLevel());
  InterludeWireFixtures.field(p,"_client",c);InterludeWireFixtures.field(p,"_quests",new HashMap<>());InterludeWireFixtures.field(c,"_player",p);return c;
 }
 private static byte[] text(String value){return (value+'\0').getBytes(StandardCharsets.UTF_16LE);}
 private static byte[] tutorial(int window,String value){return ByteBuffer.allocate(4+text(value).length).order(ByteOrder.LITTLE_ENDIAN).putInt(window).put(text(value)).array();}
 private static ClientPacket request(InterludeWireFixtures.TestClient c,int opcode,byte[] body)
 {
  var bytes=ByteBuffer.allocate(body.length+1).order(ByteOrder.LITTLE_ENDIAN).put((byte)opcode).put(body).flip();var input=ReadableBuffer.of(bytes);
  var packet=new org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler().handlePacket(input,c);
  if(packet==null)throw new AssertionError("Missing input opcode "+Integer.toHexString(opcode));packet.init(c,input);
  if(!((ClientPacket)packet).read() || c.closed)throw new AssertionError("Input decode rejected");return (ClientPacket)packet;
 }
 public static void main(String[] args)throws Exception
 {
  check("plain and prefixed GM command preserve native dispatch",()->{
   for(String command:new String[]{"admin"," admin_admin ","admin_teleport 1 2 3"}){
    var c=client();var packet=request(c,0x74,text(command));var nativePacket=P110Fields.value(packet,"_nativePacket");
    if(!(nativePacket instanceof SendBypassBuildCmd))throw new AssertionError("Admin permission handler replaced");
    String expected=command.contains("teleport")?"teleport 1 2 3":"admin";
    if(!expected.equals(P110Fields.value(nativePacket,"_command")))throw new AssertionError("Native admin prefix/arguments differ");
    packet.run();if(c.getPlayer().isGM() || !c.sent.isEmpty())throw new AssertionError("Non-GM command elevated or produced admin output");
   }
  });
  check("tutorial blue link reaches native tutorial handler",()->{
   for(int window:new int[]{0,1,7}){
    var packet=request(client(),0x85,tutorial(window,"TE02"));var nativePacket=P110Fields.value(packet,"_nativePacket");
    if(!(nativePacket instanceof RequestTutorialLinkHtml) || !"TE02".equals(P110Fields.value(nativePacket,"_bypass")))throw new AssertionError("Tutorial event lost");
   }
  });
  check("tutorial close link returns actual close response",()->{
   var c=client();var packet=request(c,0x85,tutorial(1,"close"));packet.run();
   if(c.sent.size()!=1 || !(c.sent.getFirst() instanceof TutorialCloseHtml))throw new AssertionError("Native tutorial close did not execute");
   P110GameplayWireTest.assertWire(c.sent.getFirst(),"a9");
  });
  check("tutorial question mark retains event number",()->{
   for(int index:new int[]{0,1,255}){
    var packet=request(client(),0x87,new byte[]{(byte)index,3,0,0,0});var nativePacket=P110Fields.value(packet,"_nativePacket");
    if(!(nativePacket instanceof RequestTutorialQuestionMark) || P110Fields.intValue(nativePacket,"_number")!=3)throw new AssertionError("Question-mark event differs");
   }
  });
  check("unterminated tutorial string rejected",()->{
   var c=client();var input=ReadableBuffer.of(ByteBuffer.wrap(new byte[]{(byte)0x85,1,0,0,0,65,0}).order(ByteOrder.LITTLE_ENDIAN));
   new org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler().handlePacket(input,c);if(!c.closed)throw new AssertionError("Malformed tutorial input accepted");
  });
  check("tutorial pass-command and client-event native fields preserved",()->{
   var command=request(client(),0x86,text("TE02"));var nativeCommand=P110Fields.value(command,"_nativePacket");
   if(!(nativeCommand instanceof RequestTutorialPassCmdToServer) || !"TE02".equals(P110Fields.value(nativeCommand,"_bypass")))throw new AssertionError("Tutorial pass-command differs");
   var event=request(client(),0x88,new byte[]{8,0,0,0});var nativeEvent=P110Fields.value(event,"_nativePacket");
   if(!(nativeEvent instanceof RequestTutorialClientEvent) || P110Fields.intValue(nativeEvent,"_eventId")!=8)throw new AssertionError("Tutorial client event differs");
  });
  check("tutorial replies match window and mark selectors",()->{
   String html="<html><body>A</body></html>";
   P110GameplayWireTest.assertWire(new TutorialShowHtml(html),"a601000000"+HexFormat.of().formatHex(text(html)));
   P110GameplayWireTest.assertWire(new TutorialShowQuestionMark(3),"a70003000000");
   P110GameplayWireTest.assertWire(new TutorialEnableClientEvent(8),"a808000000");
   P110GameplayWireTest.assertWire(TutorialCloseHtml.STATIC_PACKET,"a9");
  });
  check("tutorial incomplete and surplus prefix layouts rejected",()->{
   for(byte[] frame:new byte[][]{new byte[]{(byte)0x85,1,0,0,0},new byte[]{(byte)0x87,3,0,0,0},new byte[]{(byte)0x87,0,3,0,0,0,0},new byte[]{(byte)0x85,1,0,0,0,65,0,0,0,0,0}}){
    var c=client();new org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler().handlePacket(ReadableBuffer.of(ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN)),c);if(!c.closed)throw new AssertionError("Malformed tutorial layout accepted");
   }
  });
  if(failures>0)throw new AssertionError(failures+" admin/tutorial checks failed");
 }
}
