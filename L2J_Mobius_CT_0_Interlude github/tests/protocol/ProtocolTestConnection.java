package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import org.l2jmobius.commons.network.*;

/** Socket-free connection for real GameClient initialization in protocol tests. */
final class ProtocolTestConnection extends Connection<GameClient>
{
 private final ResourcePool pool=new ResourcePool();
 ProtocolTestConnection(){super(null,null,null,null);}
 @Override public boolean isOpen(){return true;}
 @Override public String getRemoteAddress(){return "127.0.0.1";}
 @Override public ResourcePool getResourcePool(){return pool;}
 @Override public boolean dropPackets(){return false;}
 @Override public boolean releaseWritingBuffer(){return false;}
 @Override public boolean write(ByteBuffer[] buffers){return true;}
}
