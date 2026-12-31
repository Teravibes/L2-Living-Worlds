package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.model.item.WarehouseItem;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110TransactionInput;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Warehouse protocol boundaries. No runtime database writes or player inventory mutations. */
public final class P110WarehouseTest
{
 private static int failures;
 private static void check(String name,Check action)throws Exception{try{action.run();System.out.println("PASS "+name);}catch(AssertionError e){failures++;System.out.println("FAIL "+name+": "+e.getMessage());}}
 private interface Check{void run()throws Exception;}
 private static ServerPacket list(boolean deposit,boolean sorted,List<?> items)throws Exception
 {
  Class<? extends ServerPacket> type=deposit?WareHouseDepositList.class:sorted?SortedWareHouseWithdrawalList.class:WareHouseWithdrawalList.class;
  var packet=(ServerPacket)InterludeWireFixtures.allocate(type);
  InterludeWireFixtures.field(packet,"_whType",1);InterludeWireFixtures.field(packet,"_playerAdena",456);
  InterludeWireFixtures.field(packet,sorted?"_objects":"_items",items);return packet;
 }
 private static byte[] rows(long amount){return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(100).putLong(amount).array();}
 private static void rejected(byte[] input){try{P110TransactionInput.normalize(0x3b,input);throw new AssertionError("Invalid warehouse request accepted");}catch(IllegalArgumentException|ArithmeticException expected){}}
 public static void main(String[] args)throws Exception
 {
  PlayerConfig.MAX_ITEM_IN_PACKET=8;
  check("warehouse empty deposit",()->P110GameplayWireTest.assertWire(list(true,false,List.of()),"410100c8010000000000000000000000000000"));
  check("warehouse empty withdrawal",()->P110GameplayWireTest.assertWire(list(false,false,List.of()),"420100c8010000000000000000000000000000"));
  var item=P110GameplayWireTest.inventoryItem(100,57,false);InterludeWireFixtures.field(item.getTemplate(),"_stackable",true);
  String row="0064000000390000000003000000000000000400000000000000000000000000fffffffff1d8ffff01";
  check("warehouse populated deposit",()->P110GameplayWireTest.assertWire(list(true,false,List.of(item)),"410100c801000000000000000000000100390000000100"+row+"64000000"));
  check("warehouse populated withdrawal",()->P110GameplayWireTest.assertWire(list(false,false,List.of(item)),"420100c801000000000000010001003900000000000000"+row+"640000000000000000000000"));
  check("warehouse sorted withdrawal",()->P110GameplayWireTest.assertWire(list(false,true,List.of(new WarehouseItem(item))),"420100c801000000000000010001003900000000000000"+row+"640000000000000000000000"));
  check("warehouse container sizes from recipient",()->{
   var client=InterludeWireFixtures.client();var player=(org.l2jmobius.gameserver.model.actor.Player)InterludeWireFixtures.allocate(org.l2jmobius.gameserver.model.actor.Player.class);
   var inventory=(org.l2jmobius.gameserver.model.itemcontainer.PlayerInventory)InterludeWireFixtures.allocate(org.l2jmobius.gameserver.model.itemcontainer.PlayerInventory.class);
   InterludeWireFixtures.field(inventory,"_items",Set.of(item,P110GameplayWireTest.inventoryItem(101,57,false)));
   var warehouse=new org.l2jmobius.gameserver.model.itemcontainer.PlayerWarehouse(player);warehouse.getItems().add(item);
   InterludeWireFixtures.field(player,"_inventory",inventory);InterludeWireFixtures.field(player,"_activeWarehouse",warehouse);InterludeWireFixtures.field(client,"_player",player);
   P110GameplayWireTest.assertWire(list(true,false,List.of()),"410100c8010000000000000100000000000000",client);
   P110GameplayWireTest.assertWire(list(false,false,List.of()),"420100c8010000000000000000000002000000",client);
  });
  check("warehouse quantity conversion",()->{
   byte[] expected=HexFormat.of().parseHex("010000006400000003000000");
   for(int opcode:new int[]{0x3b,0x3c})if(!Arrays.equals(expected,P110TransactionInput.normalize(opcode,rows(3))))throw new AssertionError("64-bit quantity did not narrow into native row");
  });
  check("warehouse request bounds",()->{rejected(rows(0));rejected(rows(-1));rejected(rows(2147483648L));rejected(Arrays.copyOf(rows(3),15));byte[] duplicate=ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).putInt(2).putInt(100).putLong(1).putInt(100).putLong(2).array();rejected(duplicate);});
  check("warehouse empty request passes through",()->{for(int opcode:new int[]{0x3b,0x3c})if(!Arrays.equals(new byte[4],P110TransactionInput.normalize(opcode,new byte[4])))throw new AssertionError("Empty warehouse list was not passed to the native packet");});
  check("warehouse real native request routing",()->{
   var client=InterludeWireFixtures.client();client.selectProtocolProfile(ProtocolProfile.CLASSIC_110);client.setConnectionState(ConnectionState.IN_GAME);client.setProtocolOk(true);InterludeWireFixtures.field(client,"_classicCryptReady",true);
   var router=new org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler();
   for(int opcode:new int[]{0x3b,0x3c}){
    byte[] frame=ByteBuffer.allocate(17).order(ByteOrder.LITTLE_ENDIAN).put((byte)opcode).put(rows(3)).array();
    var buffer=ReadableBuffer.of(ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN));var packet=router.handlePacket(buffer,client);
    if(packet==null)throw new AssertionError("Missing warehouse request "+opcode);packet.init(client,buffer);if(!((ClientPacket)packet).read() || client.closed)throw new AssertionError("Native warehouse decode failed");
    Object nativePacket=org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.value(packet,"_nativePacket");
    Object parsed=org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.value(nativePacket,"_items");
    var selected=parsed instanceof List<?> list?list:Arrays.asList((Object[])parsed);
    if(selected.size()!=1 || !(((org.l2jmobius.gameserver.model.item.holders.ItemHolder)selected.getFirst()).getId()==100 && ((org.l2jmobius.gameserver.model.item.holders.ItemHolder)selected.getFirst()).getCount()==3))throw new AssertionError("Native transfer selection differs");
   }
  });
  check("clean Exit reply",()->P110GameplayWireTest.assertWire(LeaveWorld.STATIC_PACKET,"84"));
  if(failures>0)throw new AssertionError(failures+" warehouse/Exit protocol checks failed");
 }
}
