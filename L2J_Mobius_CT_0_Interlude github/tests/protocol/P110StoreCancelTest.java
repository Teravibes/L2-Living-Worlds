package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import org.l2jmobius.commons.network.*;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110ClientPackets;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

public final class P110StoreCancelTest
{
    static int checks;
    static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    static TestClient classic()throws Exception{TestClient c=client();c.selectProtocolProfile(ProtocolProfile.CLASSIC_110);c.setProtocolOk(true);field(c,"_classicCryptReady",true);c.setConnectionState(ConnectionState.IN_GAME);return c;}
    static byte[] frame(int opcode,int... ints){ByteBuffer b=ByteBuffer.allocate(1+4*ints.length).order(ByteOrder.LITTLE_ENDIAN).put((byte)opcode);for(int i:ints)b.putInt(i);return b.array();}
    static ClientPacket request(TestClient c,byte[] raw){ReadableBuffer b=ReadableBuffer.of(ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN));var p=P110ClientPackets.handle(b,c);if(p!=null)p.init(c,b);return (ClientPacket)p;}
    public static void main(String[] args)throws Exception
    {
        for(byte[] raw:List.of(frame(0x83,500,0),frame(0x9f,500,0),frame(0x83,0,0),frame(0x9f,0,0),frame(0x9a,0),frame(0x31,0,0)))
        {
            TestClient c=classic();ClientPacket p=request(c,raw);check(p!=null,"valid shop close was rejected: "+HexFormat.of().formatHex(raw));check(p.read(),"shop close native decode failed");p.run();check(!c.isClassicProtocolRejected()&&!c.closed,"shop close disconnected session");
        }
        for(byte[] raw:List.of(frame(0x83,500,-1),frame(0x9f,500,1),frame(0x9f,500,0,0),frame(0x9a,-1),frame(0x9a,0,0),frame(0x31,2,0)))
        {
            TestClient c=classic();ClientPacket p=request(c,raw);check(p==null||!p.read(),"malformed store body accepted");check(c.isClassicProtocolRejected(),"malformed store body was not rejected");
        }
        System.out.println("PASS store closes and malformed boundaries: "+checks+" checks");
    }
}
