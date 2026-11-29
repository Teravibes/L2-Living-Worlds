package org.l2jmobius.gameserver.network;
import java.nio.*;
import java.util.*;
import org.l2jmobius.commons.network.*;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

public class P110StoreSelectionTest {
 static int checks;
 static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
 static class Client extends GameClient {
  Client()throws Exception{super(new ProtocolTestConnection());selectProtocolProfile(ProtocolProfile.CLASSIC_110);setProtocolOk(true);setConnectionState(ConnectionState.IN_GAME);field(this,"_classicCryptReady",true);}
  @Override protected void writePacket(WritablePacket p){}
 }
 static FakePlayerStoreListBuy shop(int owner,int object)throws Exception {
  var p=(FakePlayerStoreListBuy)allocate(FakePlayerStoreListBuy.class);field(p,"_objectId",owner);field(p,"_playerAdena",1000);
  var ctor=Class.forName(FakePlayerStoreListBuy.class.getName()+"$Row").getDeclaredConstructors()[0];ctor.setAccessible(true);
  field(p,"_rows",new ArrayList<>(List.of(ctor.newInstance(object,2450,0,2,100,0,1,150,2))));return p;
 }
 static byte[] raw(int owner,int slot,int item,int enchant,int qty,int price,int count){
  ByteBuffer b=ByteBuffer.allocate(9+42*count).order(ByteOrder.LITTLE_ENDIAN).put((byte)0x9f).putInt(owner).putInt(count);
  for(int i=0;i<count;i++)b.putInt(slot).putInt(item).putShort((short)enchant).putShort((short)0).putLong(qty).putLong(price).putInt(0).putInt(0).putInt(0).put((byte)0).put((byte)0);
  return b.array();
 }
 static ClientPacket request(Client c,byte[] raw){var b=ReadableBuffer.of(ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN));var p=(ClientPacket)P110ClientPackets.handle(b,c);check(p!=null&&!c.isClassicProtocolRejected(),"selection rejected session");p.init(c,b);check(p.read(),"native decoder rejected selection");return (ClientPacket)p;}
 static void mapped(Client c,int owner,int object)throws Exception{
  var p=request(c,raw(owner,1,2450,0,1,150,1));byte[] nativeBody=(byte[])P110Fields.value(p,"_body");
  check(nativeBody!=null&&ByteBuffer.wrap(nativeBody).order(ByteOrder.LITTLE_ENDIAN).getInt(8)==object,"shop slot was passed as inventory object ID");
  Object nativePacket=P110Fields.value(p,"_nativePacket");Object[] items=(Object[])P110Fields.value(nativePacket,"_items");
  var method=items[0].getClass().getMethod("getObjectId");check((int)method.invoke(items[0])==object,"native handler lost item identity");
 }
 public static void main(String[] args)throws Exception{
  org.l2jmobius.gameserver.config.PlayerConfig.MAX_ITEM_IN_PACKET=125;Client c=new Client();var snapshot=shop(500,900001);c.sendPacket(snapshot);mapped(c,500,900001);
  for(byte[] bad:List.of(raw(501,1,2450,0,1,150,1),raw(500,2,2450,0,1,150,1),raw(500,1,2451,0,1,150,1),raw(500,1,2450,1,1,150,1),raw(500,1,2450,0,3,150,1),raw(500,1,2450,0,1,151,1),raw(500,1,2450,0,1,150,2))){var p=request(c,bad);check(P110Fields.value(p,"_nativePacket")==null,"stale/forged/duplicate selection reached native trade");}
  Client other=new Client();check(P110Fields.value(request(other,raw(500,1,2450,0,1,150,1)),"_nativePacket")==null,"selection leaked across sessions");
  c.sendPacket(shop(501,900002));mapped(c,501,900002);
  request(c,raw(501,0,0,0,0,0,0));check(P110Fields.value(request(c,raw(501,1,2450,0,1,150,1)),"_nativePacket")==null,"closed shop selection survived");
  c.sendPacket(shop(500,0));check(P110Fields.value(request(c,raw(500,1,2450,0,1,150,1)),"_nativePacket")==null,"unowned row accepted");
  var player=(org.l2jmobius.gameserver.model.actor.Player)allocate(org.l2jmobius.gameserver.model.actor.Player.class);
  var inv=new org.l2jmobius.gameserver.model.itemcontainer.PlayerInventory(player);field(player,"_inventory",inv);c.setPlayer(player);
  var owned=P110GameplayWireTest.inventoryItem(900001,2450,false);field(owned.getTemplate(),"_itemId",2450);field(owned,"_itemId",2450);inv.getItems().add(owned);
  c.sendPacket(shop(500,900001));var selected=request(c,raw(500,1,2450,0,1,150,1));byte[] translated=(byte[])P110Fields.value(selected,"_body");
  check(P110StoreSelection.live(c,translated),"live owned selection rejected");
  field(owned,"_enchantLevel",3);check(!P110StoreSelection.live(c,translated),"enchantment changed after selection was accepted");
  field(owned,"_enchantLevel",0);inv.getItems().clear();check(!P110StoreSelection.live(c,translated),"removed object remained sellable");inv.getItems().add(owned);
  var real=(PrivateStoreListBuy)allocate(PrivateStoreListBuy.class);field(real,"_objId",500);field(real,"_playerAdena",0);
  var trade=new org.l2jmobius.gameserver.network.holders.TradeItem(owned,2,150);field(trade,"_storeCount",2);field(real,"_items",List.of(trade));c.sendPacket(real);mapped(c,500,900001);
  c.setPlayer(null);check(P110Fields.value(request(c,raw(500,1,2450,0,1,150,1)),"_nativePacket")==null,"character change retained old shop");
  System.out.println("PASS store slot/native identity and cancellation isolation: "+checks+" checks");
 }
}
