package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.logging.Logger;
import org.l2jmobius.commons.network.ConnectionConfig;
import org.l2jmobius.commons.network.internal.InternalWritableBuffer;
import org.l2jmobius.gameserver.network.*;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/** Per-recipient P110 bytes are created before any legacy broadcast-cache lookup. */
public final class P110PacketWriter
{
 private static final Logger LOGGER=Logger.getLogger(P110PacketWriter.class.getName());
 private static final java.util.Set<Class<?>> FAILED=java.util.concurrent.ConcurrentHashMap.newKeySet();
 private P110PacketWriter(){}
 public static InternalWritableBuffer writeData(ServerPacket packet,GameClient client) throws Exception
 {
  long started=System.nanoTime();
  InternalWritableBuffer b=InternalWritableBuffer.dynamicOf(client.getResourcePool(),packet.getClass());
  try {
   b.position(ConnectionConfig.HEADER_SIZE);
   if(!client.isDetached() && client.getConnectionState()!=ConnectionState.DISCONNECTED) {
    if(packet instanceof P110ServerPacket direct)direct.writeImpl(client,b);
    else if(!P110ActorPackets.write(packet,client,b) && !P110GameplayPackets.write(packet,client,b)) {
     LOGGER.warning("P110 codec unavailable: "+packet.getClass().getName());
     client.rejectClassicProtocol("P110 codec unavailable: "+packet.getClass().getSimpleName());
     throw new IllegalArgumentException("P110 codec unavailable: "+packet.getClass().getName());
    }
   }
   b.mark();return b;
  }catch(Exception error){
   b.releaseResources();
   // The network layer drops a failed write without a word, so name each broken codec once.
   if(!(error instanceof IllegalArgumentException && String.valueOf(error.getMessage()).startsWith("P110 codec unavailable")) && FAILED.add(packet.getClass()))
    LOGGER.warning("P110 codec failed: "+packet.getClass().getSimpleName()+" ("+error+")");
   throw error;
  }
  finally {long elapsed=(System.nanoTime()-started)/1000000;if(elapsed>=100)LOGGER.warning("P110 serialization slow: "+packet.getClass().getSimpleName()+" "+elapsed+"ms");}
 }
}
