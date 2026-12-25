package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.model.clan.*;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** P110 clan login layouts from the actual ClassicLude P110 donor. No database or sockets. */
public final class P110ClanTest
{
 public static void main(String[] args) throws Exception {
  ServerConfig.SERVER_ID=7;
  var clan=(WireClan)InterludeWireFixtures.allocate(WireClan.class);
  var skills=(PledgeSkillList)InterludeWireFixtures.allocate(PledgeSkillList.class);
  InterludeWireFixtures.field(skills,"_skills",List.of());
  P110GameplayWireTest.assertWire(skills,"fe3a000000000000000000");
  var skill=(Skill)InterludeWireFixtures.allocate(Skill.class);
  InterludeWireFixtures.field(skill,"_displayId",370); InterludeWireFixtures.field(skill,"_displayLevel",3);
  InterludeWireFixtures.field(skills,"_skills",List.of(skill));
  P110GameplayWireTest.assertWire(skills,"fe3a0001000000000000007201000003000000");
  P110GameplayWireTest.assertWire(new PledgeStatusChanged(clan),"cd0000000002000000010000000300000004000000050000000600000000000000");
  P110GameplayWireTest.assertWire(new PledgeInfo(clan),"8907000000010000004300000041000000");
  P110GameplayWireTest.assertWire(new PledgeSkillListAdd(370,3),"fe3b007201000003000000");
  P110GameplayWireTest.assertWire(new PledgeShowMemberListDelete("M"),"5d4d000000");
  var all=new PledgeShowMemberListAll(clan,null);
  P110GameplayWireTest.assertWire(all,roster(false));
  clan.populated=true;
  P110GameplayWireTest.assertWire(all,roster(true));
  // The same packet remains reusable and must not enqueue native writer side effects.
  P110GameplayWireTest.assertWire(all,roster(true));
  var update=(PledgeShowMemberListUpdate)InterludeWireFixtures.allocate(PledgeShowMemberListUpdate.class);
  InterludeWireFixtures.field(update,"_name","M"); InterludeWireFixtures.field(update,"_level",40);
  InterludeWireFixtures.field(update,"_classId",88); InterludeWireFixtures.field(update,"_objectId",123);
  InterludeWireFixtures.field(update,"_isOnline",true);
  P110GameplayWireTest.assertWire(update,"5b4d000000280000005800000000000000000000007b000000000000000000000001");
  InterludeWireFixtures.field(update,"_isOnline",false);
  P110GameplayWireTest.assertWire(update,"5b4d0000002800000058000000000000000000000000000000000000000000000000");
  P110GameplayWireTest.assertWire(new PledgeShowInfoUpdate(clan),"8e01000000070000000300000005000000080000000000000009000000000000000a0000000b0000000000000000000000040000004100000005000000000000000000000000000000");
  P110GameplayWireTest.assertWire(new ManagePledgePower(clan,1,9),"2a090000000100000078563412");
  P110GameplayWireTest.assertWire(new ManagePledgePower(clan,2,9),"2a090000000200000078563412");
  P110GameplayWireTest.assertWire(new PledgePowerGradeList(List.of(new Clan.RankPrivs(9,1,0x12345678))),"fe3d00010000000900000001000000");
  var m=(ClanMember)InterludeWireFixtures.allocate(ClanMember.class);
  InterludeWireFixtures.field(m,"_clan",clan);InterludeWireFixtures.field(m,"_name","M");InterludeWireFixtures.field(m,"_title","T");InterludeWireFixtures.field(m,"_powerGrade",9);
  P110GameplayWireTest.assertWire(new PledgeReceivePowerInfo(m),"fe3e00090000004d00000078563412");
  P110GameplayWireTest.assertWire(new PledgeReceiveMemberInfo(m),"fe3f00000000004d0000005400000009000000430000000000");
  P110GameplayWireTest.assertWire(new PledgeReceiveSubPledgeCreated(new Clan.SubPledge(-1,"S",0),clan),"fe410001000000ffffffff530000000000");
  P110GameplayWireTest.assertWire(new JoinPledge(1),"2d01000000");
  P110GameplayWireTest.assertWire(new AskJoinPledge(123,null,0,"C"),"2c7b000000000043000000");
  P110GameplayWireTest.assertWire(new AskJoinPledge(123,"S",-1,"C"),"2c7b000000000043000000ffffffff");
  P110GameplayWireTest.assertWire(new AskJoinAlly(123,"L"),"bb7b000000000000004c000000");
  P110GameplayWireTest.assertWire(new PledgeShowMemberListAdd(m),"5c4d000000000000000000000000000000010000000000000000000000");
  P110GameplayWireTest.assertWire(PledgeShowMemberListDeleteAll.STATIC_PACKET,"88");
  P110GameplayWireTest.assertWire(new PledgeReceiveWarList(clan,0),"fe40000000000000000000");
  var frames=org.l2jmobius.gameserver.network.protocol.classic110.P110ClanPackets.rosters(all);
  if(frames.size()!=2)throw new AssertionError("Missing subpledge frame");
  P110GameplayWireTest.assertWire(frames.get(1),roster(true));
  ByteBuffer sub=ByteBuffer.wrap(HexFormat.of().parseHex(roster(false))).order(ByteOrder.LITTLE_ENDIAN);
  sub.putInt(1,1);sub.putInt(13,-1);sub.putChar(17,'S');sub.putChar(21,(char)0);
  // Empty subpledge leader removes the previous leader character.
  byte[] sb=sub.array();byte[] expected=new byte[sb.length-2];System.arraycopy(sb,0,expected,0,23);System.arraycopy(sb,25,expected,23,sb.length-25);
  P110GameplayWireTest.assertWire(frames.get(0),HexFormat.of().formatHex(expected));
  var alliance=(AllianceInfo)InterludeWireFixtures.allocate(AllianceInfo.class);
  for(String field:new String[]{"_name","_leaderC","_leaderP"})InterludeWireFixtures.field(alliance,field,"A");
  var allies=AllianceInfo.class.getDeclaredField("_allies");
  InterludeWireFixtures.field(alliance,"_allies",java.lang.reflect.Array.newInstance(allies.getType().componentType(),0));
  P110GameplayWireTest.assertWire(alliance,"b5410000000000000000000000410000004100000000000000");
  P110GameplayWireTest.assertWire(new StartPledgeWar("C","L"),"634c00000043000000");
  P110GameplayWireTest.assertWire(new StopPledgeWar("C","L"),"65430000004c000000");
  P110GameplayWireTest.assertWire(new SurrenderPledgeWar("C","L"),"67430000004c000000");
  var nativeClient=InterludeWireFixtures.client();
  var classicClient=InterludeWireFixtures.client();classicClient.selectProtocolProfile(org.l2jmobius.gameserver.network.protocol.ProtocolProfile.CLASSIC_110);
  classicClient.setConnectionState(ConnectionState.IN_GAME);
  for(ServerPacket shared:new ServerPacket[]{skills,new PledgeInfo(clan),new PledgeStatusChanged(clan),update}){
   byte[] before=InterludeWireFixtures.wire(shared,nativeClient,false);
   byte[] classic=InterludeWireFixtures.wire(shared,classicClient,false);
   if(classicClient.closed || classic.length<3)throw new AssertionError("Real P110 writer rejected clan packet");
   if(!Arrays.equals(before,InterludeWireFixtures.wire(shared,nativeClient,false)))throw new AssertionError("Classic mutated shared native clan packet");
  }
  System.out.println("PASS clan privileges, invitation, member info, subpledge roster and empty war layouts");
  // FPC-872: FE:13D ExPledgeCount for Classic's bottom bar (Mobius Classic 2.5 Zaken layout: one int, the online number).
  P110GameplayWireTest.assertWire(org.l2jmobius.gameserver.network.protocol.classic110.P110ClanPackets.onlineCount(clan),"fe3d0100000000");
  System.out.println("PASS clan login skill, roster, status, info, skill add and online/offline update layouts");
 }
 private static String roster(boolean populated) {
  ByteBuffer b=ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN); b.put((byte)0x5a);
  for(int n:new int[]{0,1,7,0})b.putInt(n); str(b,"C");str(b,"L");
  for(int n:new int[]{3,5,8,0,9,0,10,11,0,0,4})b.putInt(n);
  str(b,"A");for(int n:new int[]{5,0,0,populated?1:0})b.putInt(n);
  if(populated){str(b,"M");for(int n:new int[]{40,88,1,1,0,0})b.putInt(n);b.put((byte)0);}
  return HexFormat.of().formatHex(Arrays.copyOf(b.array(),b.position()));
 }
 private static void str(ByteBuffer b,String s){for(char c:s.toCharArray())b.putChar(c);b.putChar((char)0);}
 public static class WireClan extends Clan {
  boolean populated;
  WireClan(){super(0);}
  @Override public int getId(){return 1;}
  @Override public int getLeaderId(){return 2;}
  @Override public String getName(){return "C";}
  @Override public String getLeaderName(){return "L";}
  @Override public int getCrestId(){return 3;}
  @Override public int getAllyId(){return 4;}
  @Override public String getAllyName(){return "A";}
  @Override public int getAllyCrestId(){return 5;}
  @Override public int getCrestLargeId(){return 6;}
  @Override public int getLevel(){return 5;}
  @Override public int getCastleId(){return 8;}
  @Override public int getHideoutId(){return 9;}
  @Override public int getRank(){return 10;}
  @Override public int getReputationScore(){return 11;}
  @Override public boolean isAtWar(){return false;}
  @Override public Collection<ClanMember> getMembers(){
   if(!populated)return List.of();
   try {var m=(ClanMember)InterludeWireFixtures.allocate(ClanMember.class);
    InterludeWireFixtures.field(m,"_name","M");InterludeWireFixtures.field(m,"_level",40);InterludeWireFixtures.field(m,"_classId",88);
    return List.of(m);
   }catch(Exception e){throw new AssertionError(e);}
  }
  @Override public Collection<SubPledge> getAllSubPledges(){return List.of(new SubPledge(-1,"S",0));}
  @Override public ClanPrivileges getRankPrivs(int rank){return new ClanPrivileges(0x12345678);}
  @Override public Set<Integer> getWarList(){return Set.of();}
  @Override public Set<Integer> getAttackerList(){return Set.of();}
 }
}
