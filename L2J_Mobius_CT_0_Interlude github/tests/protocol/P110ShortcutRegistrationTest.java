package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.player.Shortcut;
import org.l2jmobius.gameserver.network.clientpackets.RequestShortcutReg;
import org.l2jmobius.gameserver.network.protocol.classic110.P110ShortcutInput;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Captured request through the native handler, with an in-memory storage seam; no database. */
public final class P110ShortcutRegistrationTest
{
 public static final class ProbeShortcuts extends org.l2jmobius.gameserver.model.actor.holders.player.Shortcuts
 {
  private Shortcut stored;
  private ProbeShortcuts(Player owner){super(owner);}
  @Override public void registerShortcut(Shortcut value){stored=value;}
  @Override public Collection<Shortcut> getAllShortcuts(){return List.of(stored);}
 }
 public static void main(String[] args)throws Exception
 {
  byte[] captured=HexFormat.of().parseHex("03000000210000000000000000000000010000000000000000000000");
  var client=InterludeWireFixtures.client();
  var player=(Player)InterludeWireFixtures.allocate(Player.class);
  var shortcuts=new ProbeShortcuts(player);InterludeWireFixtures.field(player,"_shortcuts",shortcuts);
  InterludeWireFixtures.field(client,"_player",player);InterludeWireFixtures.field(player,"_client",client);
  var request=new RequestShortcutReg();
  request.init(client,ReadableBuffer.of(ByteBuffer.wrap(P110ShortcutInput.normalize(0x3d,captured)).order(ByteOrder.LITTLE_ENDIAN)));
  if(!request.read())throw new AssertionError("Captured request failed native decode");
  request.run();
  if(shortcuts.stored==null || shortcuts.stored.getSlot()!=9 || shortcuts.stored.getPage()!=2 || shortcuts.stored.getId()!=0 || shortcuts.stored.getType().ordinal()!=3)throw new AssertionError("Native registration storage fields");
  if(client.sent.size()!=1 || !(client.sent.getFirst() instanceof ShortcutRegister))throw new AssertionError("Native registration acknowledgement");
  P110GameplayWireTest.assertWire(client.sent.getFirst(),"4403000000210000000000000001000000");
  P110GameplayWireTest.assertWire(new ShortcutInit(player),"450100000003000000210000000000000001000000");
  client.sent.clear();captured=HexFormat.of().parseHex("030000001c0000002800000000000000000000000000000000000000");
  request=new RequestShortcutReg();request.init(client,ReadableBuffer.of(ByteBuffer.wrap(P110ShortcutInput.normalize(0x3d,captured)).order(ByteOrder.LITTLE_ENDIAN)));
  if(!request.read())throw new AssertionError("Neutral-owner Recommend decode");request.run();
  if(shortcuts.stored.getId()!=40 || shortcuts.stored.getPage()!=2 || shortcuts.stored.getSlot()!=4)throw new AssertionError("Recommend registration fields");
  P110GameplayWireTest.assertWire(client.sent.getFirst(),"44030000001c0000002800000001000000");
  P110GameplayWireTest.assertWire(new ShortcutInit(player),"4501000000030000001c0000002800000001000000");
  System.out.println("PASS captured 28-byte action through native registration, storage seam, acknowledgement and initialization");
 }
}
