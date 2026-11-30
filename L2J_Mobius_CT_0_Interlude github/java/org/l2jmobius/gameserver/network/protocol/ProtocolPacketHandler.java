package org.l2jmobius.gameserver.network.protocol;

import org.l2jmobius.commons.network.PacketHandler;
import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.commons.network.ReadablePacket;
import org.l2jmobius.gameserver.network.*;
import org.l2jmobius.gameserver.network.protocol.classic110.P110ClientPackets;

/** Fix the wire profile before asynchronous dispatch; Interlude retains its original handler. */
public final class ProtocolPacketHandler implements PacketHandler<GameClient>
{
 private final GamePacketHandler _interlude = new GamePacketHandler();
 @Override public ReadablePacket<GameClient> handlePacket(ReadableBuffer buffer,GameClient client)
 {
  if(client.isProtocolProfileSelected())return client.getProtocolProfile()==ProtocolProfile.CLASSIC_110?P110ClientPackets.handle(buffer,client):_interlude.handlePacket(buffer,client);
  if(client.getConnectionState()==ConnectionState.CONNECTED && buffer.remaining()>0 && Byte.toUnsignedInt(buffer.readByte(0))==0x0E){
   if((buffer.remaining()!=5 && buffer.remaining()!=269) || buffer.readInt(1)!=110 || !client.selectProtocolProfile(ProtocolProfile.CLASSIC_110)){client.closeNow();return null;}
   return P110ClientPackets.handle(buffer,client);
  }
  client.selectProtocolProfile(ProtocolProfile.INTERLUDE_746);
  return _interlude.handlePacket(buffer,client);
 }
}
