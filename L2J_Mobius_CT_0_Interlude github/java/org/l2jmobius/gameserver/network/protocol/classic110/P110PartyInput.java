package org.l2jmobius.gameserver.network.protocol.classic110;
import java.nio.*;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchRoomList;
import org.l2jmobius.gameserver.network.GameClient;
/** P110 matching joins lack one obsolete native DWORD; preserve native join checks. */
public final class P110PartyInput {
 private P110PartyInput() {}
 public static byte[] normalize(int opcode,byte[] body,GameClient client) {
  if(opcode!=0x81)return body;
  if(body.length!=12)throw new IllegalArgumentException("Invalid party room join");
  ByteBuffer in=ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);int id=in.getInt(),location=in.getInt(),level=in.getInt();
  if(id<=0 && client.getPlayer()!=null){
   var player=client.getPlayer();var room=PartyMatchRoomList.getInstance().getRooms().stream().filter(r->(location<=0 || r.getLocation()==location) && player.getLevel()>=r.getMinLevel() && player.getLevel()<=r.getMaxLevel() && r.getMembers()<r.getMaxMembers()).findFirst();
   id=room.map(r->r.getId()).orElse(0);
  }
  return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(id).putInt(location).putInt(level).putInt(0).array();
 }
}
