package org.l2jmobius.gameserver.network;

import java.util.Arrays;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.skill.*;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Actual native party-buff objects serialized to donor-format bytes, without a running world. */
public final class P110PartySpelledTest
{
 private static final class TimedBuff extends BuffInfo
 {
  private int seconds;
  private TimedBuff(){super(null,null,null);}
  @Override public int getTime(){return seconds;}
 }
 private static BuffInfo buff(int time,boolean toggle,boolean active)throws Exception
 {
  var skill=(Skill)InterludeWireFixtures.allocate(Skill.class);
  InterludeWireFixtures.field(skill,"_displayId",100);InterludeWireFixtures.field(skill,"_displayLevel",3);
  InterludeWireFixtures.field(skill,"_abnormalType",AbnormalType.AB_HAWK_EYE);
  InterludeWireFixtures.field(skill,"_operateType",toggle?SkillOperateType.T:SkillOperateType.A2);
  var effect=(TimedBuff)InterludeWireFixtures.allocate(TimedBuff.class);
  effect.seconds=time;InterludeWireFixtures.field(effect,"_skill",skill);effect.setInUse(active);return effect;
 }
 public static void main(String[] args)throws Exception
 {
  var player=(Player)InterludeWireFixtures.allocate(Player.class);InterludeWireFixtures.field(player,"_objectId",123);
  var packet=new PartySpelled(player);
  P110GameplayWireTest.assertWire(packet,"f4000000007b00000000000000");
  var pet=(org.l2jmobius.gameserver.model.actor.instance.Pet)InterludeWireFixtures.allocate(org.l2jmobius.gameserver.model.actor.instance.Pet.class);InterludeWireFixtures.field(pet,"_objectId",124);
  var summon=(org.l2jmobius.gameserver.model.actor.instance.Servitor)InterludeWireFixtures.allocate(org.l2jmobius.gameserver.model.actor.instance.Servitor.class);InterludeWireFixtures.field(summon,"_objectId",125);
  P110GameplayWireTest.assertWire(new PartySpelled(pet),"f4010000007c00000000000000");
  P110GameplayWireTest.assertWire(new PartySpelled(summon),"f4020000007d00000000000000");
  String row="640000000300000000000000";
  var shortBuff=buff(60,false,true);packet.addSkill(shortBuff);
  P110GameplayWireTest.assertWire(packet,"f4000000007b00000001000000"+row+"3c00");
  // Native serialization remains the original DWORD-duration row.
  String legacy=java.util.HexFormat.of().formatHex(InterludeWireFixtures.wire(packet,InterludeWireFixtures.client(),false));
  if(!legacy.equals("1900ee000000007b000000010000006400000003003c000000"))throw new AssertionError("Legacy party-buff frame: "+legacy);
  for(int time:new int[]{32766,32767,40000}){
   var one=new PartySpelled(player);one.addSkill(buff(time,false,true));
   String duration=time<32767?"fe7f":time==32767?"ff7fff7f0000":"ff7f409c0000";
   P110GameplayWireTest.assertWire(one,"f4000000007b00000001000000"+row+duration);
  }
  var mixed=new PartySpelled(player);InterludeWireFixtures.field(mixed,"_effects",Arrays.asList(null,buff(10,false,false),buff(50,true,true),shortBuff));
  P110GameplayWireTest.assertWire(mixed,"f4000000007b00000002000000"+row+"ffff"+row+"3c00");
  var personal=new AbnormalStatusUpdate();personal.addSkill(shortBuff);
  P110GameplayWireTest.assertWire(personal,"850100"+row+"3c00");
  System.out.println("PASS party buff empty/populated/filter/toggle/duration bounds, shared personal row and legacy bytes");
 }
}
