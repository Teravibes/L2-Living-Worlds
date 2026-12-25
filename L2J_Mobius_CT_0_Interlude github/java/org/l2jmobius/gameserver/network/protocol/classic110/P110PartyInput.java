package org.l2jmobius.gameserver.network.protocol.classic110;
import java.nio.*;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchRoomList;
import org.l2jmobius.gameserver.network.GameClient;
/** P110 matching joins lack one obsolete native DWORD; preserve native join checks. */
public final class P110PartyInput {
 private P110PartyInput() {}
 public static byte[] normalize(int opcode,byte[] body,GameClient client) {
  if(opcode==0x7F) requireLength(body,12);
  if(opcode==0x80) {
   var input=org.l2jmobius.commons.network.ReadableBuffer.of(ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN));
   for(int i=0;i<5;i++)input.readInt();
   P110LobbyInput.readString(input);
   if(input.remaining()!=0)throw new IllegalArgumentException("Unexpected party-room fields");
  }
  if(opcode!=0x81)return body;
  if(body.length!=12)throw new IllegalArgumentException("Invalid party room join");
  ByteBuffer in=ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);int id=in.getInt(),location=in.getInt(),level=in.getInt();
  if(id<=0 && client.getPlayer()!=null){
   var player=client.getPlayer();var room=PartyMatchRoomList.getInstance().getRooms().stream().filter(r->(location<=0 || r.getLocation()==location) && player.getLevel()>=r.getMinLevel() && player.getLevel()<=r.getMaxLevel() && r.getMembers()<r.getMaxMembers()).findFirst();
   id=room.map(r->r.getId()).orElse(0);
  }
  return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(id).putInt(location).putInt(level).putInt(0).array();
 }
 public static boolean isRequest(int opcode) {
  return switch(opcode) {
   case 0x7F,0x80,0x81,0x10009,0x1000A,0x1000B,0x10025,0x1002F,0x10030,0x10031,0x1005A -> true;
   default -> false;
  };
 }
 public static byte[] extended(int opcode,byte[] body) {
  switch(opcode) {
   case 0x09,0x30 -> requireLength(body,4);
   case 0x0A -> {
    // Classic room disband: room id plus one unused DWORD (the donor reads both), padded when the client sends only the id.
    if(body.length!=4 && body.length!=8)throw new IllegalArgumentException("Invalid party room disband");
    return java.util.Arrays.copyOf(body,8);
   }
   case 0x0B -> {requireLength(body,4);return java.util.Arrays.copyOf(body,8);}
   case 0x25 -> requireLength(body,0);
   case 0x2F -> {
    var input=org.l2jmobius.commons.network.ReadableBuffer.of(ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN));
    P110LobbyInput.readString(input);
    if(input.remaining()!=0)throw new IllegalArgumentException("Unexpected party-room invitation fields");
   }
  }
  return body;
 }
 private static void requireLength(byte[] body,int expected) {
  if(body.length!=expected)throw new IllegalArgumentException("Invalid party-matching body length");
 }
}
