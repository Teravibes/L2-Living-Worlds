package org.l2jmobius.gameserver.network.protocol.classic110;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
/** Preserve native transaction checks while narrowing the P110 trade quantity explicitly. */
public final class P110TransactionInput {
 private P110TransactionInput() {}
 public static byte[] normalize(int opcode,byte[] body) {
  if(opcode==0x40 || opcode==0x37){
   boolean buy=opcode==0x40;
   if(body.length<8)throw new IllegalArgumentException("Truncated NPC shop selection");
   ByteBuffer in=ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
   int list=in.getInt(),count=in.getInt(),row=buy?12:16;
   if(list<0 || count<1 || count>org.l2jmobius.gameserver.config.PlayerConfig.MAX_ITEM_IN_PACKET || (long)count*row!=in.remaining())throw new IllegalArgumentException("Invalid NPC shop selection");
   ByteBuffer out=ByteBuffer.allocate(8+count*(row-4)).order(ByteOrder.LITTLE_ENDIAN).putInt(list).putInt(count);
   for(int i=0;i<count;i++){
    int id=in.getInt();if(id<1)throw new IllegalArgumentException("Invalid NPC shop item/object");out.putInt(id);
    if(!buy){int item=in.getInt();if(item<1)throw new IllegalArgumentException("Invalid NPC shop item");out.putInt(item);}
    int quantity=Math.toIntExact(in.getLong());if(quantity<1)throw new IllegalArgumentException("Invalid NPC shop quantity");out.putInt(quantity);
   }
   return out.array();
  }
  if(opcode==0x3B || opcode==0x3C){
   if(body.length<4)throw new IllegalArgumentException("Invalid warehouse request");
   ByteBuffer in=ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);int size=in.getInt();
   // An empty list (OK with nothing picked, e.g. after a search that hides every item) does nothing natively; it must not kick the player.
   if(size==0 && body.length==4)return body;
   if(size<1 || size>org.l2jmobius.gameserver.config.PlayerConfig.MAX_ITEM_IN_PACKET || (long)size*12!=in.remaining())throw new IllegalArgumentException("Invalid warehouse rows");
   ByteBuffer out=ByteBuffer.allocate(4+size*8).order(ByteOrder.LITTLE_ENDIAN).putInt(size);
   java.util.Set<Integer> objects=new java.util.HashSet<>();
   for(int i=0;i<size;i++){
    int object=in.getInt(),count=Math.toIntExact(in.getLong());
    if(object<1 || count<1 || !objects.add(object))throw new IllegalArgumentException("Invalid warehouse item/count");
    out.putInt(object).putInt(count);
   }
   return out.array();
  }
  if(opcode==0x16){
   int slot=unequipSlot(body);
   if(slot<0)throw new IllegalArgumentException("Unsupported unequip slot");
   return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(slot).array();
  }
  if(opcode==0x17 || opcode==0x60){
   int expected=opcode==0x17?24:12;if(body.length!=expected)throw new IllegalArgumentException("Invalid item manipulation");
   ByteBuffer in=ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);int object=in.getInt(),count=Math.toIntExact(in.getLong());
   if(object<1 || count<1)throw new IllegalArgumentException("Invalid item/count");
   ByteBuffer out=ByteBuffer.allocate(expected-4).order(ByteOrder.LITTLE_ENDIAN).putInt(object).putInt(count);
   while(in.hasRemaining())out.putInt(in.getInt());return out.array();
  }
  if(opcode==0x83 || opcode==0x9F){
   boolean buy=opcode==0x83;ByteBuffer in=ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);int owner=in.getInt(),count=in.getInt(),row=buy?20:42;
   if(owner<0 || (count>0 && owner==0) || count<0 || count>org.l2jmobius.gameserver.config.PlayerConfig.MAX_ITEM_IN_PACKET || (buy?(long)count*row!=in.remaining():(long)count*row>in.remaining()))throw new IllegalArgumentException("Invalid private-store transaction");
   ByteBuffer out=ByteBuffer.allocate(8+count*(buy?12:20)).order(ByteOrder.LITTLE_ENDIAN).putInt(owner).putInt(count);
   for(int i=0;i<count;i++){
    int object=in.getInt();if(object<1)throw new IllegalArgumentException("Invalid store object/slot");out.putInt(object);
    if(!buy){int item=in.getInt();if(item<1)throw new IllegalArgumentException("Invalid store item");out.putInt(item).putShort(in.getShort()).putShort(in.getShort());}
    int quantity=Math.toIntExact(in.getLong()),price=Math.toIntExact(in.getLong());if(quantity<1 || price<0)throw new IllegalArgumentException("Invalid store count/price");out.putInt(quantity).putInt(price);
    if(!buy){if(in.getInt()!=0 || in.getInt()!=0 || in.getInt()!=0)throw new IllegalArgumentException("Unsupported store options");P110StoreInput.skipRunes(in);}
   }
   if(in.hasRemaining())throw new IllegalArgumentException("Invalid private-store transaction");
   return out.array();
  }
  if(opcode==0xBB){
   // An empty list (Start with no recipe added) is how the client closes the workshop; the native packet does the same.
   if(body.length==4 && ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).getInt()==0)return body;
   ByteBuffer in=ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);int count=in.getInt();
   if(count<1 || count>org.l2jmobius.gameserver.config.PlayerConfig.MAX_ITEM_IN_PACKET || (long)count*12!=in.remaining())throw new IllegalArgumentException("Invalid workshop rows");
   ByteBuffer out=ByteBuffer.allocate(4+8*count).order(ByteOrder.LITTLE_ENDIAN).putInt(count);
   for(int i=0;i<count;i++){int id=in.getInt(),price=Math.toIntExact(in.getLong());if(id<1 || price<0)throw new IllegalArgumentException("Invalid recipe/price");out.putInt(id).putInt(price);}
   return out.array();
  }
  if(opcode==0xBF){
   if(body.length!=16)throw new IllegalArgumentException("Invalid workshop make request");
   ByteBuffer in=ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
   return ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(in.getInt()).putInt(in.getInt()).putInt(Math.toIntExact(in.getLong())).array();
  }
  if(opcode!=0x1B)return body;
  if(body.length!=16)throw new IllegalArgumentException("Invalid P110 trade item row");
  ByteBuffer input=ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
  int trade=input.getInt(),item=input.getInt(),count=Math.toIntExact(input.getLong());
  if(item<1 || count<1)throw new IllegalArgumentException("Invalid P110 trade item/count");
  return ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(trade).putInt(item).putInt(count).array();
 }
 /** The shipped client drag sender uses cQ; retain the older cD form too. */
 public static int unequipSlot(byte[] body) {
   if(body.length!=4 && body.length!=8)throw new IllegalArgumentException("Invalid unequip slot width");
   ByteBuffer input=ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
   long mask=body.length==8 ? input.getLong() : Integer.toUnsignedLong(input.getInt());
   // Later-chronicle slots must not alias native slots through narrowing; jewels 3 to 6 sit above 32 bits.
   if((mask & 0xffffffff00000000L)!=0)return sixSlot(mask);
   return unequipSlot((int)mask);
 }
 public static int unequipSlot(int mask) {
   final int resolvedMask = mask==0x4080 ? 0x4000 : mask; // Donor SLOT_MULTI_ALLWEAPON shares the right-hand slot.
   final int numbered=sixSlot(Integer.toUnsignedLong(resolvedMask));
   if(numbered>=0)return numbered;
   var part=java.util.Arrays.stream(org.l2jmobius.gameserver.model.item.enums.BodyPart.values()).filter(p->p.getMask()==resolvedMask).findFirst().orElse(null);
   if(part==null)return -1;
   int slot=switch(part){
    case LR_EAR -> org.l2jmobius.gameserver.model.itemcontainer.Inventory.PAPERDOLL_REAR;
    case LR_FINGER -> org.l2jmobius.gameserver.model.itemcontainer.Inventory.PAPERDOLL_RFINGER;
    case NONE,WOLF,HATCHLING,STRIDER,BABYPET,GREATWOLF -> -1;
    default -> org.l2jmobius.gameserver.model.item.enums.BodyPart.getPaperdollIndex(part);
   };
   return slot;
 }
 /** The client names the six talisman slots with the six bits from DECO up, and the six jewel slots with the six from BROOCH_JEWEL up. */
 private static int sixSlot(long mask) {
   if(Long.bitCount(mask)!=1)return -1;
   final int bit=Long.numberOfTrailingZeros(mask);
   final int deco=bit-Integer.numberOfTrailingZeros(org.l2jmobius.gameserver.model.item.enums.BodyPart.DECO.getMask());
   if(deco>=0 && deco<6)return org.l2jmobius.gameserver.model.itemcontainer.Inventory.PAPERDOLL_DECO1+deco;
   final int jewel=bit-Integer.numberOfTrailingZeros(org.l2jmobius.gameserver.model.item.enums.BodyPart.BROOCH_JEWEL.getMask());
   if(jewel>=0 && jewel<6)return org.l2jmobius.gameserver.model.itemcontainer.Inventory.PAPERDOLL_JEWEL1+jewel;
   return -1;
 }
}
