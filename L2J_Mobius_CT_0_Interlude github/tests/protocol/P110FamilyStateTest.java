package org.l2jmobius.gameserver.network;
import java.util.*;
import org.l2jmobius.gameserver.data.holders.AccessLevel;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.stat.PlayerStat;
import org.l2jmobius.gameserver.model.groups.matching.*;
import org.l2jmobius.gameserver.network.holders.TradeList;
import org.l2jmobius.gameserver.network.serverpackets.*;
import org.l2jmobius.gameserver.network.protocol.classic110.P110PartyPackets;
public final class P110FamilyStateTest {
 private static Player player(int id,String name)throws Exception {
  Player p=(Player)InterludeWireFixtures.allocate(Player.class);
  InterludeWireFixtures.field(p,"_objectId",id);InterludeWireFixtures.field(p,"_name",name);InterludeWireFixtures.field(p,"_friendList",Set.of());InterludeWireFixtures.field(p,"_isOnline",true);InterludeWireFixtures.field(p,"_accessLevel",InterludeWireFixtures.allocate(AccessLevel.class));
  PlayerStat stat=(PlayerStat)InterludeWireFixtures.allocate(PlayerStat.class);InterludeWireFixtures.field(p,"_stat",stat);InterludeWireFixtures.field(stat,"_creature",p);InterludeWireFixtures.field(stat,"_level",(byte)20);
  return p;
 }
 private static final class Room extends PartyMatchRoom {
  Room(Player owner){this(1,owner);}
  Room(int id,Player owner){super(id,"Room",0,1,80,9,owner);}
  @Override public int getLocation(){return 6;}
 }
 /** The P110 client holds 20 rooms per list: 25 rooms go out as 20, then 5 on page 2, the header keeps the total. */
 private static void roomPages()throws Exception {
  var viewer=player(9000,"V");
  for(int id=1;id<=25;id++){var owner=player(1000+id,"R"+id);owner.setPartyRoom(id);PartyMatchRoomList.getInstance().addPartyMatchRoom(id,new Room(id,owner));}
  String first=P110GameplayWireTest.wireHex(new ListPartyWating(viewer,1,0,1));
  if(!first.startsWith("9c1900000014000000"))throw new AssertionError("page 1 must carry total 25 and 20 rooms: "+first.substring(0,18));
  String second=P110GameplayWireTest.wireHex(new ListPartyWating(viewer,2,0,1));
  if(!second.startsWith("9c1900000005000000"))throw new AssertionError("page 2 must carry total 25 and 5 rooms: "+second.substring(0,18));
  // The Interlude client holds 16 rooms per list (engine.dll ListPartyWatingPacket param stack of 140 values, FPC-866): native list pages too.
  int[][] interlude={{1,1,16},{2,1,9},{3,0,0},{0,1,16}};
  for(int[] row:interlude){
   var buf=java.nio.ByteBuffer.wrap(InterludeWireFixtures.wire(new ListPartyWating(viewer,row[0],0,1),InterludeWireFixtures.client(),false)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
   int any=buf.getInt(3),count=buf.getInt(7);
   if(any!=row[1]||count!=row[2])throw new AssertionError("Interlude page "+row[0]+" must carry "+row[1]+"/"+row[2]+", got "+any+"/"+count);
  }
 }
 public static void main(String[] args)throws Exception {
  var owner=player(66,"A");var partner=player(77,"B");var trade=new TradeList(owner);trade.setPartner(partner);InterludeWireFixtures.field(owner,"_activeTradeList",trade);
  TradeStart start=(TradeStart)InterludeWireFixtures.allocate(TradeStart.class);InterludeWireFixtures.field(start,"_player",owner);InterludeWireFixtures.field(start,"_itemList",List.of());
  P110GameplayWireTest.assertWire(start,"144d00000000140000");
  var room=new Room(owner);owner.setPartyRoom(1);PartyMatchRoomList.getInstance().addPartyMatchRoom(1,room);
  try {
   P110GameplayWireTest.assertWire(new PartyMatchDetail(room),"9d01000000090000000100000050000000000000000600000052006f006f006d000000");
   P110GameplayWireTest.assertWire(new ListPartyWating(owner,1,0,1),"9c01000000010000000100000052006f006f006d00000006000000010000005000000009000000410000000100000000000000410000000000000000000000");
   P110GameplayWireTest.assertWire(new ExPartyRoomMember(room,2),"fe0800020000000100000042000000410000000000000014000000060000000100000000000000");
   PartyMatchWaitingList.getInstance().addPlayer(owner);
   P110GameplayWireTest.assertWire(P110PartyPackets.waiting(null,1,1,80,Set.of(),"a"),"fe36000100000001000000410000000000000014000000ffffffff00000000");
   P110GameplayWireTest.assertWire(P110PartyPackets.waiting(null,1,1,80,Set.of(99),""),"fe36000000000000000000");
  } finally {PartyMatchRoomList.getInstance().getRooms().clear();PartyMatchWaitingList.getInstance().getPlayers().clear();}
  try {roomPages();} finally {PartyMatchRoomList.getInstance().getRooms().clear();}
  System.out.println("PASS populated trade, party-room, member-list and waiting-filter wire fixtures, 20 rooms per page on Classic, 16 on Interlude");
 }
}
