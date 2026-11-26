package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import org.l2jmobius.commons.network.internal.InternalWritableBuffer;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

public final class P110Support
{
 private P110Support(){}
 /** Native payload INCLUDING its legacy opcode, but WITHOUT the 2-byte frame header. */
 public static byte[] legacyBody(ServerPacket packet,GameClient client) throws Exception
 {
  InternalWritableBuffer b=InternalWritableBuffer.dynamicOf(client.getResourcePool(),packet.getClass());
  try {
   b.position(0);packet.writeLegacyForAdapter(client,b);b.mark();
   ByteBuffer out=ByteBuffer.allocate(b.limit());
   for(ByteBuffer part:b.toByteBuffers())out.put(part.duplicate());
   return out.array();
  }finally{b.releaseResources();}
 }
}
