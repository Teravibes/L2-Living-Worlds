package org.l2jmobius.gameserver.network.protocol.classic110;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.network.clientpackets.RequestActionUse;
/** Client variants may execute Recommend through the generic action packet. */
public final class P110ActionUse extends RequestActionUse {
 @Override protected void runImpl() {
  if(P110Fields.intValue(this,"_actionId")==40){
   var player=getPlayer();if(player==null)return;
   int target=player.getTarget()==null?0:player.getTarget().getObjectId();
   var evaluate=new P110Recommendation();evaluate.init(getClient(),ReadableBuffer.of(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(target).flip()));
   if(evaluate.read())evaluate.run();return;
  }
  super.runImpl();
 }
}
