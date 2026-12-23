package org.l2jmobius.gameserver.network.protocol.classic110;
import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;
import java.nio.ByteBuffer;
import java.util.*;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchRoom;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchWaitingList;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Party matching, channel and duel codecs checked against the P110 reply families. */
public final class P110PartyPackets {
 /** Rooms per ListPartyWaiting page: the P110 client keeps room titles and leader names in stack tables of 20 rows, so a 21st room overruns them and crashes the client (P110-INT-058). */
 static final int ROOMS_PER_PAGE=20;
 private P110PartyPackets() {}
 @SuppressWarnings("unchecked")
 public static boolean write(ServerPacket packet,GameClient client,WritableBuffer b) throws Exception {
  switch(packet) {
   case PartySpelled spells -> {
    var creature=(org.l2jmobius.gameserver.model.actor.Creature)value(spells,"_creature");
    var effects=((List<org.l2jmobius.gameserver.model.skill.BuffInfo>)value(spells,"_effects")).stream().filter(Objects::nonNull).filter(org.l2jmobius.gameserver.model.skill.BuffInfo::isInUse).toList();
    b.writeByte(0xF4);b.writeInt(creature.isServitor()?2:creature.isPet()?1:0);b.writeInt(creature.getObjectId());b.writeInt(effects.size());
    for(var effect:effects)P110WorldPackets.buffRow(effect,b);
   }
   case ListPartyWating list -> {
    // Run the native room cleanup/filter once, then encode its result in P110 layout.
    P110GameplayPackets.nativeData(list,client);
    List<PartyMatchRoom> rooms=List.copyOf((Collection<PartyMatchRoom>)value(list,"_rooms"));
    int page=Math.max(1,intValue(list,"_page"));int start=(int)Math.min((long)(page-1)*ROOMS_PER_PAGE,rooms.size());int end=Math.min(start+ROOMS_PER_PAGE,rooms.size());
    b.writeByte(0x9C);b.writeInt(rooms.size());b.writeInt(end-start);
    for(PartyMatchRoom room:rooms.subList(start,end)) {
     List<Player> members=List.copyOf(room.getPartyMembers());
     b.writeInt(room.getId());b.writeString(room.getTitle());b.writeInt(room.getLocation());b.writeInt(room.getMinLevel());b.writeInt(room.getMaxLevel());b.writeInt(room.getMaxMembers());b.writeString(room.getOwner().getName());b.writeInt(members.size());
     for(Player member:members){b.writeInt(member.getActiveClass());b.writeString(member.getName());}
    }
    var parties=World.getInstance().getPlayers().stream().map(Player::getParty).filter(Objects::nonNull).distinct().toList();
    b.writeInt(parties.size());b.writeInt(parties.stream().mapToInt(p->p.getMemberCount()).sum());
   }
   case ExAskJoinMPCC ignored -> {P110GameplayPackets.copy(packet,client,b,0xFE1A);b.writeInt(0);}
   case ExAskJoinPartyRoom invitation -> {
    P110GameplayPackets.copy(packet,client,b,0xFE35);
    Player inviter=World.getInstance().getPlayer((String)value(invitation,"_charName"));
    var room=inviter==null?null:org.l2jmobius.gameserver.model.groups.matching.PartyMatchRoomList.getInstance().getRoom(inviter.getPartyRoom());
    b.writeString(room==null?"":room.getTitle());
   }
   case ExListPartyMatchingWaitingRoom list -> {
    if(intValue(list,"_mode")==0){P110GameplayPackets.opcode(b,0xFE36);b.writeInt(0);b.writeInt(0);}
    else writeWaiting(b,(Player)value(list,"_player"),1,intValue(list,"_minLevel"),intValue(list,"_maxLevel"),Set.of(),"");
   }
   default -> {return false;}
  }
  return true;
 }
 /** CT0 has no command-channel matching rooms; send the P110 empty list shape. */
 public static P110ServerPacket emptyCommandChannelRooms() {
  return new P110ServerPacket(){@Override public void writeImpl(GameClient client,WritableBuffer b){P110GameplayPackets.opcode(b,0xFE9D);b.writeInt(0);b.writeInt(0);}};
 }
 public static P110ServerPacket waiting(Player viewer,int page,int min,int max,Set<Integer> classes,String query) {
  return new P110ServerPacket(){@Override public void writeImpl(GameClient client,WritableBuffer b){writeWaiting(b,viewer,page,min,max,classes,query);}};
 }
 private static void writeWaiting(WritableBuffer b,Player viewer,int page,int min,int max,Set<Integer> classes,String query) {
  var players=PartyMatchWaitingList.getInstance().getPlayers().stream().filter(Objects::nonNull).filter(p->p!=viewer && p.isPartyWaiting() && p.getLevel()>=min && p.getLevel()<=max).filter(p->classes.isEmpty() || classes.contains(p.getActiveClass())).filter(p->query.isEmpty() || p.getName().toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))).toList();
  int start=(int)Math.min((long)(Math.max(1,page)-1)*64,players.size()),end=Math.min(start+64,players.size());
  P110GameplayPackets.opcode(b,0xFE36);b.writeInt(players.size());b.writeInt(end-start);
  for(Player p:players.subList(start,end)){b.writeString(p.getName());b.writeInt(p.getActiveClass());b.writeInt(p.getLevel());b.writeInt(-1);b.writeInt(0);}
 }
}
