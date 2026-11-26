package org.l2jmobius.gameserver.network;
import java.nio.*;
import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.stat.PlayerStat;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
public final class P110RecommendationTest {
 private static void expect(InterludeWireFixtures.TestClient c,SystemMessageId id){
  if(c.sent.size()!=1 || !(c.sent.get(0) instanceof SystemMessage m) || m.getSystemMessageId()!=id)throw new AssertionError("Expected "+id+", received "+c.sent);
  c.sent.clear();
 }
 public static void main(String[] args)throws Exception {
  var client=InterludeWireFixtures.client();Player player=(Player)InterludeWireFixtures.allocate(Player.class);Player other=(Player)InterludeWireFixtures.allocate(Player.class);
  InterludeWireFixtures.field(client,"_player",player);InterludeWireFixtures.field(player,"_client",client);
  var stat=(PlayerStat)InterludeWireFixtures.allocate(PlayerStat.class);InterludeWireFixtures.field(player,"_stat",stat);InterludeWireFixtures.field(stat,"_creature",player);InterludeWireFixtures.field(stat,"_level",(byte)3);
  var packet=new P110Recommendation();packet.init(client,ReadableBuffer.of(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0).flip()));if(!packet.read())throw new AssertionError();packet.run();expect(client,SystemMessageId.SELECT_TARGET);
  InterludeWireFixtures.field(player,"_target",other);packet.run();expect(client,SystemMessageId.ONLY_CHARACTERS_OF_LEVEL_10_OR_ABOVE_ARE_AUTHORIZED_TO_MAKE_RECOMMENDATIONS);
  var action=new P110ActionUse();action.init(client,ReadableBuffer.of(ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN).putInt(40).putInt(0).put((byte)0).flip()));if(!action.read())throw new AssertionError();action.run();expect(client,SystemMessageId.ONLY_CHARACTERS_OF_LEVEL_10_OR_ABOVE_ARE_AUTHORIZED_TO_MAKE_RECOMMENDATIONS);
  InterludeWireFixtures.field(stat,"_level",(byte)10);packet.run();expect(client,SystemMessageId.YOU_ARE_NOT_AUTHORIZED_TO_MAKE_FURTHER_RECOMMENDATIONS_AT_THIS_TIME_YOU_WILL_RECEIVE_MORE_RECOMMENDATION_CREDITS_EACH_DAY_AT_1_P_M);
  client.selectProtocolProfile(org.l2jmobius.gameserver.network.protocol.ProtocolProfile.CLASSIC_110);client.setProtocolOk(true);InterludeWireFixtures.field(client,"_classicCryptReady",true);client.setConnectionState(ConnectionState.IN_GAME);
  var router=new org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler();
  InterludeWireFixtures.field(client,"_connection",new ProtocolTestConnection());
  InterludeWireFixtures.field(client,"_closing",new java.util.concurrent.atomic.AtomicBoolean());InterludeWireFixtures.field(client,"_disconnecting",new java.util.concurrent.atomic.AtomicBoolean());
  for(int scenario=0;scenario<3;scenario++){
   InterludeWireFixtures.field(player,"_target",scenario==0?null:other);InterludeWireFixtures.field(stat,"_level",(byte)(scenario==2?10:3));
   var buffer=ReadableBuffer.of(ByteBuffer.wrap(new byte[]{(byte)0xd0,0x7b,0,0,0,0,0}).order(ByteOrder.LITTLE_ENDIAN));
   var request=router.handlePacket(buffer,client);if(request==null)throw new AssertionError("Actual extended Recommend route missing");request.init(client,buffer);if(!((org.l2jmobius.gameserver.network.clientpackets.ClientPacket)request).read())throw new AssertionError("Extended Recommend decoding");request.run();
   expect(client,scenario==0?SystemMessageId.SELECT_TARGET:scenario==1?SystemMessageId.ONLY_CHARACTERS_OF_LEVEL_10_OR_ABOVE_ARE_AUTHORIZED_TO_MAKE_RECOMMENDATIONS:SystemMessageId.YOU_ARE_NOT_AUTHORIZED_TO_MAKE_FURTHER_RECOMMENDATIONS_AT_THIS_TIME_YOU_WILL_RECEIVE_MORE_RECOMMENDATION_CREDITS_EACH_DAY_AT_1_P_M);
  }
  System.out.println("PASS Recommendation target, level and credit rules through all three P110 entry points, including actual extended route");
 }
}
