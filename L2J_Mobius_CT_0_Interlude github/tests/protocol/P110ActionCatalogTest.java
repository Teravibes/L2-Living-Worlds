package org.l2jmobius.gameserver.network;
import java.nio.*;
import java.util.*;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110BasicActions;
public final class P110ActionCatalogTest {
 public static void main(String[] args)throws Exception {
  var client=InterludeWireFixtures.client();client.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
  byte[] wire=InterludeWireFixtures.wire(new P110BasicActions(),client,false);
  ByteBuffer b=ByteBuffer.wrap(wire).order(ByteOrder.LITTLE_ENDIAN);b.position(5);int count=b.getInt();Set<Integer> actual=new HashSet<>();
  for(int i=0;i<count;i++)if(!actual.add(b.getInt()))throw new AssertionError("Duplicate action");
  for(int id:new int[]{0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,24,25,26,28,29,30,31,33,34,35,37,38,40,50,51,55,56,57,58,59,60,87,88,89})if(!actual.contains(id))throw new AssertionError("Missing baseline Basic/Party/Social action "+id);
  if(b.hasRemaining())throw new AssertionError("Action catalog framing");
  System.out.println("PASS full Interlude Basic/Party/Social action catalog (36 baseline IDs) plus 87-89");
 }
}
