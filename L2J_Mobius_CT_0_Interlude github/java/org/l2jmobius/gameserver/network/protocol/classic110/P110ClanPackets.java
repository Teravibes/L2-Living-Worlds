package org.l2jmobius.gameserver.network.protocol.classic110;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;
import static org.l2jmobius.gameserver.network.protocol.classic110.P110GameplayPackets.*;

import java.util.*;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.livingpop.LivingClans;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.clan.ClanMember;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** ClassicLude P110 clan layouts over the native clan and privilege model. */
public final class P110ClanPackets
{
 private P110ClanPackets() {}
 @SuppressWarnings("unchecked")
 public static boolean write(ServerPacket packet, GameClient client, WritableBuffer b) throws Exception {
  switch(packet) {
   case PledgeSkillList skills -> {
    var entries=(Collection<Skill>)value(skills,"_skills"); opcode(b,0xfe3a);
    b.writeInt(entries.size()); b.writeInt(0); // Native CT0 packet has no squad skills.
    for(var skill:entries){b.writeInt(skill.getDisplayId());b.writeShort(skill.getDisplayLevel());b.writeShort(0);}
   }
   case PledgeStatusChanged status -> {
    Clan c=(Clan)value(status,"_clan"); b.writeByte(0xcd); b.writeInt(0);
    b.writeInt(c.getLeaderId());b.writeInt(c.getId());b.writeInt(c.getCrestId());
    b.writeInt(c.getAllyId());b.writeInt(c.getAllyCrestId());b.writeInt(c.getCrestLargeId());b.writeInt(0);
   }
   case PledgeInfo info -> {b.writeByte(0x89);b.writeInt(ServerConfig.SERVER_ID);var c=(Clan)value(info,"_clan");b.writeInt(c.getId());b.writeString(c.getName());b.writeString(c.getAllyName());}
   case PledgeShowMemberListAll all -> roster((Clan)value(all,"_clan"),null,b);
   case PledgeShowMemberListUpdate update -> {copy(packet,client,b,0x5b);b.writeByte(boolValue(update,"_isOnline"));}
   case PledgeShowInfoUpdate update -> info((Clan)value(update,"_clan"),b);
   case AskJoinPledge ask -> {
    b.writeByte(0x2c);int id=intValue(ask,"_requestorObjId");b.writeInt(id);
    var player=World.getInstance().getPlayer(id);b.writeString(player==null?"":player.getName());
    b.writeString((String)value(ask,"_pledgeName"));int type=intValue(ask,"_pledgeType");if(type!=0)b.writeInt(type);
   }
   case AskJoinAlly ask -> {
    b.writeByte(0xbb);int id=intValue(ask,"_requestorObjId");b.writeInt(id);
    var player=World.getInstance().getPlayer(id);b.writeString(player==null || player.getClan()==null?"":player.getClan().getAllyName());
    b.writeString("");b.writeString((String)value(ask,"_requestorName"));
   }
   case ManagePledgePower power -> {
    var c=(Clan)value(power,"_clan");b.writeByte(0x2a);b.writeInt(intValue(power,"_rank"));b.writeInt(intValue(power,"_action"));b.writeInt(c.getRankPrivs(intValue(power,"_rank")).getMask());
   }
   case PledgeReceiveWarList war -> warList((Clan)value(war,"_clan"),intValue(war,"_tab"),b);
   default -> {
    int id=switch(packet){
     case AgitDecoInfo ignored -> 0xFD; // Same hall id and twelve native decoration bytes.
     case AllianceInfo ignored -> 0xb5; case JoinPledge ignored -> 0x2d;
     case PledgePowerGradeList ignored -> 0xfe3d;
     case PledgeReceiveMemberInfo ignored -> 0xfe3f;case PledgeReceivePowerInfo ignored -> 0xfe3e;
     case PledgeReceiveSubPledgeCreated ignored -> 0xfe41;case PledgeShowMemberListAdd ignored -> 0x5c;
     case PledgeShowMemberListDelete ignored -> 0x5d;case PledgeShowMemberListDeleteAll ignored -> 0x88;
     case PledgeSkillListAdd ignored -> 0xfe3b;case StartPledgeWar ignored -> 0x63;
     case StopPledgeWar ignored -> 0x65;case SurrenderPledgeWar ignored -> 0x67;
     default -> -1;
    };
    if(id<0)return false;
    copy(packet,client,b,id);
   }
  }
  return true;
 }
 /** One complete roster per native subpledge, then main roster, without invoking the side-effecting CT0 writer. */
 public static List<P110ServerPacket> rosters(PledgeShowMemberListAll packet) {
  Clan clan=(Clan)value(packet,"_clan");List<P110ServerPacket> result=new ArrayList<>();
  for(var sub:List.copyOf(clan.getAllSubPledges()))result.add(rosterPacket(clan,sub));
  result.add(rosterPacket(clan,null));return List.copyOf(result);
 }
 /**
  * FE:13D ExPledgeCount, the clan online number on Classic's bottom bar (FPC-872). Native CT0 has no such packet. Counted when written,
  * with living clan bots that the clan window shows online.
  */
 public static P110ServerPacket onlineCount(Clan clan) {
  return new P110ServerPacket(){@Override public void writeImpl(GameClient client,WritableBuffer b){b.writeByte(0xfe);b.writeShort(0x13d);b.writeInt(shownOnline(clan));}};
 }
 /** @return members the clan window shows online: real players online, plus living bots in play */
 public static int shownOnline(Clan clan) {
  int count=0;for(ClanMember m:List.copyOf(clan.getMembers()))if(m!=null && LivingClans.shownOnline(m.getObjectId(),m.isOnline()))count++;return count;
 }
 private static P110ServerPacket rosterPacket(Clan c,Clan.SubPledge sub){return new P110ServerPacket(){@Override public void writeImpl(GameClient client,WritableBuffer b){roster(c,sub,b);}};}
 private static void roster(Clan c,Clan.SubPledge sub,WritableBuffer b) {
  int type=sub==null?0:sub.getId();var members=List.copyOf(c.getMembers()).stream().filter(m->m.getPledgeType()==type).toList();
  String leader=sub==null?c.getLeaderName():sub.getLeaderId()==0 || c.getClanMember(sub.getLeaderId())==null?"":c.getClanMember(sub.getLeaderId()).getName();
  b.writeByte(0x5a);b.writeInt(sub==null?0:1);b.writeInt(c.getId());b.writeInt(ServerConfig.SERVER_ID);b.writeInt(type);
  b.writeString(sub==null?c.getName():sub.getName());b.writeString(leader);
  b.writeInt(c.getCrestId());b.writeInt(c.getLevel());b.writeInt(c.getCastleId());b.writeInt(0);b.writeInt(c.getHideoutId());b.writeInt(0);
  b.writeInt(c.getRank());b.writeInt(c.getReputationScore());b.writeInt(0);b.writeInt(0);b.writeInt(c.getAllyId());b.writeString(c.getAllyName());
  b.writeInt(c.getAllyCrestId());b.writeInt(c.isAtWar());b.writeInt(0);b.writeInt(members.size());
  for(ClanMember m:members){
   b.writeString(m.getName());b.writeInt(m.getLevel());b.writeInt(m.getClassId());var player=m.getPlayer();
   b.writeInt(player==null?1:player.getAppearance().isFemale()?1:0);b.writeInt(player==null?1:player.getRace().ordinal());
   boolean online=LivingClans.shownOnline(m.getObjectId(),m.isOnline());b.writeInt(online?m.getObjectId():0);b.writeInt(m.getSponsor()!=0);b.writeByte(online?1:0);
  }
 }
 private static void info(Clan c,WritableBuffer b){
  b.writeByte(0x8e);b.writeInt(c.getId());b.writeInt(ServerConfig.SERVER_ID);b.writeInt(c.getCrestId());b.writeInt(c.getLevel());
  b.writeInt(c.getCastleId());b.writeInt(0);b.writeInt(c.getHideoutId());b.writeInt(0);b.writeInt(c.getRank());b.writeInt(c.getReputationScore());
  b.writeInt(0);b.writeInt(0);b.writeInt(c.getAllyId());b.writeString(c.getAllyName());b.writeInt(c.getAllyCrestId());b.writeInt(c.isAtWar());b.writeInt(0);b.writeInt(0);
 }
 private static void warList(Clan c,int tab,WritableBuffer b){
  Set<Integer> ids=new LinkedHashSet<>(c.getWarList());ids.addAll(c.getAttackerList());List<Clan> wars=new ArrayList<>();
  for(int id:ids){var enemy=ClanTable.getInstance().getClan(id);if(enemy!=null)wars.add(enemy);}
  opcode(b,0xfe40);b.writeInt(tab);b.writeInt(wars.size());
  for(Clan enemy:wars){b.writeString(enemy.getName());b.writeInt(c.isAtWarWith(enemy.getId()) && c.isAtWarAttacker(enemy.getId())?2:c.isAtWarWith(enemy.getId())?1:0);for(int i=0;i<4;i++)b.writeInt(0);}
 }
}
