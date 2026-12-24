package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.network.GameClient;

/** P110 requires an explicit basic-action capability list, absent from CT0 EnterWorld. */
public final class P110BasicActions extends P110ServerPacket
{
 private static final int[] IDS={0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,19,21,22,23,24,25,26,28,29,30,31,32,33,34,35,36,37,38,39,40,41,42,43,44,45,46,47,48,50,51,52,53,54,55,56,57,58,59,60,62,66,87,88,89,1000,1001,1003,1004,1005,1006,1007,1008,1009,1010,1011,1012,1013,1014,1015,1016,1017,1031,1032,1033,1034,1035,1036,1037,1038,1039,1040};
 public P110BasicActions(){}
 @Override public void writeImpl(GameClient client,WritableBuffer buffer)
 {
  buffer.writeByte(0xfe);buffer.writeShort(0x60);buffer.writeInt(IDS.length);
  for(int id:IDS)buffer.writeInt(id);
 }
}
