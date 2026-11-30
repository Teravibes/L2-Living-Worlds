package org.l2jmobius.loginserver.network.protocol.classic110;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.l2jmobius.commons.network.ConnectionManager;
import org.l2jmobius.loginserver.config.LoginConfig;
import org.l2jmobius.loginserver.network.LoginClient;
import org.l2jmobius.loginserver.network.LoginPacketHandler;

/** P110 login replies require a separate listener; Interlude keeps its original endpoint and policy. */
public final class P110LoginListener
{
 private static final Logger LOGGER=Logger.getLogger(P110LoginListener.class.getName());
 private P110LoginListener(){}
 public static InetSocketAddress configuredAddress(String bind,int classicPort,int interludePort,boolean licence)
 {
  if(classicPort==0)return null;
  if(classicPort<1 || classicPort>65535 || classicPort==interludePort)throw new IllegalArgumentException("ClassicLoginPort must be separate from LoginserverPort, or0 to disable");
  if(!licence)throw new IllegalArgumentException("Classic login requires ShowLicence=True for four-key authentication");
  return new InetSocketAddress(bind,classicPort);
 }
 public static void startIfConfigured()
 {
  try{
   var address=configuredAddress(LoginConfig.LOGIN_BIND_ADDRESS,LoginConfig.CLASSIC_LOGIN_PORT,LoginConfig.PORT_LOGIN,LoginConfig.SHOW_LICENCE);
   if(address==null)return;
   new ConnectionManager<LoginClient>(address,P110LoginClient::new,new LoginPacketHandler());
   LOGGER.info("Classic P110 login listener started on "+LoginConfig.LOGIN_BIND_ADDRESS+":"+LoginConfig.CLASSIC_LOGIN_PORT);
  }catch(IOException|IllegalArgumentException error){
   // A Classic configuration problem must not prevent existing Interlude clients from logging in.
   LOGGER.log(Level.SEVERE,"Classic P110 login listener unavailable; Interlude listener remains active",error);
  }
 }
}
