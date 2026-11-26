package org.l2jmobius.gameserver.network;

import java.lang.reflect.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.l2jmobius.commons.network.ResourcePool;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.commons.network.internal.InternalWritableBuffer;
import org.l2jmobius.loginserver.LoginController;
import org.l2jmobius.loginserver.SessionKey;
import org.l2jmobius.loginserver.network.LoginClient;
import org.l2jmobius.loginserver.network.serverpackets.ServerList;

/** Same account/game data, distinct list formats and one-use Classic session ownership. No database. */
public final class LoginProtocolCompatibilityTest
{
 private static String list(LoginClient recipient)throws Exception
 {
  Object row=InterludeWireFixtures.allocate(Class.forName(ServerList.class.getName()+"$ServerData"));
  InterludeWireFixtures.field(row,"_serverId",1);InterludeWireFixtures.field(row,"_ip",new byte[]{127,0,0,1});InterludeWireFixtures.field(row,"_port",7777);
  InterludeWireFixtures.field(row,"_ageLimit",0);InterludeWireFixtures.field(row,"_pvp",true);InterludeWireFixtures.field(row,"_currentPlayers",2);InterludeWireFixtures.field(row,"_maxPlayers",2000);InterludeWireFixtures.field(row,"_status",1);InterludeWireFixtures.field(row,"_serverType",0);InterludeWireFixtures.field(row,"_brackets",false);
  var packet=(ServerList)InterludeWireFixtures.allocate(ServerList.class);InterludeWireFixtures.field(packet,"_servers",List.of(row));InterludeWireFixtures.field(packet,"_lastServer",1);
  InterludeWireFixtures.field(packet,"_charsOnServers",Map.of(1,2));InterludeWireFixtures.field(packet,"_charsToDelete",Map.of());
  var buffer=InternalWritableBuffer.dynamicOf(new ResourcePool(),ServerList.class);
  try{
   Method writer=ServerList.class.getDeclaredMethod("writeImpl",LoginClient.class,WritableBuffer.class);writer.setAccessible(true);writer.invoke(packet,recipient,buffer);buffer.mark();
   ByteBuffer output=ByteBuffer.allocate(buffer.limit());for(var part:buffer.toByteBuffers())output.put(part.duplicate());return HexFormat.of().formatHex(output.array());
  }finally{buffer.releaseResources();}
 }
 public static void main(String[] args)throws Exception
 {
  var legacy=(LoginClient)InterludeWireFixtures.allocate(LoginClient.class);
  String actual=list(legacy),expected="040101017f000001611e000000010200d007010000000000000001010200";
  if(!expected.equals(actual))throw new AssertionError("Interlude login list changed: "+actual);
  System.out.println("PASS immutable Interlude login server-list bytes");
  if(args.length>0 && args[0].equals("--baseline"))return;
  var type=Class.forName("org.l2jmobius.loginserver.network.protocol.classic110.P110LoginClient");
  var classic=(LoginClient)InterludeWireFixtures.allocate(type);
  actual=list(classic);expected="040101017f000001611e000000010200d007010004000000a4000102";
  if(!expected.equals(actual))throw new AssertionError("Classic login list differs: "+actual);
  var controller=(LoginController)InterludeWireFixtures.allocate(LoginController.class);
  var accounts=new ConcurrentHashMap<String,LoginClient>();InterludeWireFixtures.field(controller,"_loginServerClients",accounts);
  var keys=new SessionKey(1,2,3,4);InterludeWireFixtures.field(classic,"_sessionKey",keys);type.getMethod("allowGameServer",int.class).invoke(classic,1);accounts.put("probe",classic);
  var claim=LoginController.class.getMethod("claimP110Session",String.class,SessionKey.class,int.class);
  for(SessionKey changed:new SessionKey[]{new SessionKey(0,2,3,4),new SessionKey(1,0,3,4),new SessionKey(1,2,0,4),new SessionKey(1,2,3,0)})if((boolean)claim.invoke(controller,"probe",changed,1) || accounts.get("probe")!=classic)throw new AssertionError("Wrong key consumed session");
  if((boolean)claim.invoke(controller,"probe",keys,2) || accounts.get("probe")!=classic)throw new AssertionError("Wrong game server consumed session");
  if(!(boolean)claim.invoke(controller,"probe",keys,1) || accounts.containsKey("probe") || (boolean)claim.invoke(controller,"probe",keys,1))throw new AssertionError("Classic session was not single-use");
  accounts.put("probe",legacy);if((boolean)claim.invoke(controller,"probe",keys,1) || accounts.get("probe")!=legacy)throw new AssertionError("Classic claim consumed Interlude session");
  var replacement=(LoginClient)InterludeWireFixtures.allocate(type);accounts.put("probe",replacement);
  if((boolean)LoginController.class.getMethod("removeAuthedLoginClient",String.class,LoginClient.class).invoke(controller,"probe",classic) || accounts.get("probe")!=replacement)throw new AssertionError("Late close removed replacement session");
  System.out.println("PASS Classic login-list bytes, four keys, server selection, single use and replacement ownership");
 }
}
