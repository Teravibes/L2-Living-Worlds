package org.l2jmobius.gameserver.network;

import java.net.InetSocketAddress;
import java.lang.reflect.*;

/** Separate Classic login must never replace or conflict with the configured Interlude listener. */
public final class P110LoginConfigTest
{
 public static void main(String[] args)throws Exception
 {
  var listener=Class.forName("org.l2jmobius.loginserver.network.protocol.classic110.P110LoginListener");
  var address=listener.getMethod("configuredAddress",String.class,int.class,int.class,boolean.class);
  if(address.invoke(null,"127.0.0.1",0,2106,false)!=null)throw new AssertionError("Disabled listener changed legacy license policy");
  var result=(InetSocketAddress)address.invoke(null,"127.0.0.1",12306,2106,true);
  if(result.getPort()!=12306 || !result.getAddress().isLoopbackAddress())throw new AssertionError("Classic endpoint differs");
  for(int port:new int[]{-1,65536,2106}){
   try{address.invoke(null,"127.0.0.1",port,2106,true);throw new AssertionError("Invalid Classic endpoint accepted");}catch(InvocationTargetException expected){if(!(expected.getCause() instanceof IllegalArgumentException))throw expected;}
  }
  try{address.invoke(null,"127.0.0.1",12306,2106,false);throw new AssertionError("Classic four-key license prerequisite omitted");}catch(InvocationTargetException expected){if(!(expected.getCause() instanceof IllegalArgumentException))throw expected;}
  System.out.println("PASS separate Classic login endpoint, disabled policy, port conflicts and four-key prerequisite");
 }
}
