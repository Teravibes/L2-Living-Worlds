package org.l2jmobius.gameserver.network.protocol.classic110;
import java.util.logging.Logger;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.clientpackets.RequestEvaluate;
/** Both client recommendation entry points retain native target, level and credit rules. */
public final class P110Recommendation extends RequestEvaluate {
 @Override protected void runImpl() {
  var player=getPlayer();
  if(player!=null && player.getTarget()==null){player.sendPacket(SystemMessageId.SELECT_TARGET);return;}
  super.runImpl();
 }
}
