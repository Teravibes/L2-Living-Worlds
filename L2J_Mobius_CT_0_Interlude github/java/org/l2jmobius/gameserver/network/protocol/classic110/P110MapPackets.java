package org.l2jmobius.gameserver.network.protocol.classic110;
import java.util.ArrayList;
import java.util.List;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.managers.CastleManager;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.ExShowCastleInfo;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;
/** Map residence information from the unchanged native castle state. */
public final class P110MapPackets {
 private P110MapPackets() {}
 public record CastleStatus(int id,String owner,int tax,int siegeDate,boolean siegeActive) {}
 public static boolean write(ServerPacket packet,GameClient client,WritableBuffer buffer) {
  if(!(packet instanceof ExShowCastleInfo))return false;
  List<CastleStatus> rows=new ArrayList<>();
  for(var castle:List.copyOf(CastleManager.getInstance().getCastles())){
   var clan=castle.getOwnerId()>0?ClanTable.getInstance().getClan(castle.getOwnerId()):null;
   rows.add(new CastleStatus(castle.getResidenceId(),clan==null?"":clan.getName(),castle.getTaxPercent(),(int)(castle.getSiege().getSiegeDate().getTimeInMillis()/1000),castle.getSiege().isInProgress()));
  }
  castleInfo(rows).writeImpl(client,buffer);return true;
 }
 public static P110ServerPacket castleInfo(List<CastleStatus> values) {
  List<CastleStatus> rows=List.copyOf(values);
  return new P110ServerPacket(){@Override public void writeImpl(GameClient client,WritableBuffer b){
   b.writeByte(0xfe);b.writeShort(0x14);b.writeInt(rows.size());
   for(CastleStatus c:rows){b.writeInt(c.id());b.writeString(c.owner());b.writeInt(c.tax());b.writeInt(c.siegeDate());b.writeByte(c.siegeActive());}
  }};
 }
 public static P110ServerPacket emptyFortresses() {
  // Native Interlude has no fortress residence system.
  return new P110ServerPacket(){@Override public void writeImpl(GameClient client,WritableBuffer b){b.writeByte(0xfe);b.writeShort(0x15);b.writeInt(0);}};
 }
}
