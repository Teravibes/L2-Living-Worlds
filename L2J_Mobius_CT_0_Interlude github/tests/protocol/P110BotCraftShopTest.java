package org.l2jmobius.gameserver.network;
import java.nio.*;
import java.util.*;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerCraftItem;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Uses real native packets; catches header fields hidden by handwritten wire fixtures. */
public class P110BotCraftShopTest {
 static int checks;
 static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
 static class Crafter extends Npc {
  Crafter(){super(null);}
  @Override public int getObjectId(){return 700;}
  @Override public double getCurrentMp(){return 45;}
  @Override public int getMaxMp(){return 90;}
 }
 public static void main(String[] args)throws Exception {
  var npc=(Crafter)allocate(Crafter.class);var c=P110MultisellTest.client();
  for(int count:new int[]{0,1,3}) {
   var packet=(FakePlayerRecipeShopSellList)allocate(FakePlayerRecipeShopSellList.class);
   field(packet,"_npc",npc);field(packet,"_buyerAdena",1234567890);
   var rows=new ArrayList<FakePlayerCraftItem>();for(int i=0;i<count;i++)rows.add(new FakePlayerCraftItem(100+i,2000000000-i));
   field(packet,"_recipes",rows);
   byte[] nativeWire=wire(packet,client(),false);byte[] classic=P110MultisellTest.body(packet,c);
   check(classic.length==25+16*count,"Classic craft list row/header width");
   var b=ByteBuffer.wrap(classic).order(ByteOrder.LITTLE_ENDIAN);
   check((b.get()&255)==0xdf && b.getInt()==700 && b.getInt()==45 && b.getInt()==90,"crafter MP identity");
   check(b.getLong()==1234567890L && b.getInt()==count,"adena/count shifted");
   for(int i=0;i<count;i++)check(b.getInt()==100+i && b.getInt()==0 && b.getLong()==2000000000L-i,"recipe or fee narrowed/shifted");
   check(Arrays.equals(nativeWire,wire(packet,client(),false)),"Interlude native packet mutated");
  }
  var info=new FakePlayerRecipeShopItemInfo(npc,101);byte[] body=P110MultisellTest.body(info,c);
  check(body.length==38 && body[0]==(byte)0xe0,"bot preview missing Classic trailer");
  var raw=ByteBuffer.wrap(wire(info,client(),false)).order(ByteOrder.LITTLE_ENDIAN);
  check(raw.get(2)==(byte)0xda,"Interlude preview opcode changed");
  var poolField=org.l2jmobius.commons.threads.ThreadPool.class.getDeclaredField("SCHEDULED_POOL");poolField.setAccessible(true);
  try(var pool=new java.util.concurrent.ScheduledThreadPoolExecutor(1)) {
   poolField.set(null,pool);
   var factory=Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");factory.setAccessible(true);
   var player=(org.l2jmobius.gameserver.model.actor.Player)factory.invoke(null);player.getStatus().disableRegeneration();
   field(player,"_manufactureItems",new java.util.HashMap<>());
   byte[] empty=P110MultisellTest.body(new RecipeShopSellList(player,player),c);check(empty.length==25,"real empty player shop header shifted");
   player.getManufactureItems().put(100,new org.l2jmobius.gameserver.model.item.recipe.ManufactureItem(100,1234567890));
   byte[] actual=P110MultisellTest.body(new RecipeShopSellList(player,player),c);
   var b=ByteBuffer.wrap(actual).order(ByteOrder.LITTLE_ENDIAN);check(actual.length==41 && b.getInt(21)==1 && b.getInt(25)==100 && b.getLong(33)==1234567890L,"real player recipe count/fee shifted");
   pool.shutdownNow();
  }
  for(int op:new int[]{0xbe,0xbf,0xc0}) {
   int size=op==0xbf?17:op==0xbe?9:1;
   var b=ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).put((byte)op);
   if(op!=0xc0)b.putInt(700).putInt(100);if(op==0xbf)b.putLong(1);
   var input=org.l2jmobius.commons.network.ReadableBuffer.of(b.flip());
   var packet=(org.l2jmobius.gameserver.network.clientpackets.ClientPacket)org.l2jmobius.gameserver.network.protocol.classic110.P110ClientPackets.handle(input,c);
   check(packet!=null,"missing craft-shop route");packet.init(c,input);check(packet.read()&&!c.isClassicProtocolRejected(),"craft-shop request rejected");
  }
  System.out.println("PASS real bot crafting list/preview: "+checks+" checks");
 }
}
