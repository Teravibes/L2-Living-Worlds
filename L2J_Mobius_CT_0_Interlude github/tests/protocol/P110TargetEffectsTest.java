package org.l2jmobius.gameserver.network;

import java.lang.reflect.Method;
import java.util.HexFormat;
import java.util.Queue;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.skill.*;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110EnchantedSkillPackets;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.protocol.classic110.P110TargetEffectsPackets;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/** Classic target-effects packet bytes and its Classic-only delivery, without a world, socket or database. */
public final class P110TargetEffectsTest
{
	private static final class TimedBuff extends BuffInfo
	{
		private int seconds;
		private TimedBuff() { super(null, null, null); }
		@Override public int getTime() { return seconds; }
	}

	static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }

	static BuffInfo buff(int id, int level, AbnormalType type, int time, boolean toggle, boolean active, Player effector) throws Exception
	{
		var skill = (Skill) InterludeWireFixtures.allocate(Skill.class);
		InterludeWireFixtures.field(skill, "_displayId", id);
		InterludeWireFixtures.field(skill, "_displayLevel", level);
		InterludeWireFixtures.field(skill, "_abnormalType", type);
		InterludeWireFixtures.field(skill, "_operateType", toggle ? SkillOperateType.T : SkillOperateType.A2);
		var info = (TimedBuff) InterludeWireFixtures.allocate(TimedBuff.class);
		info.seconds = time;
		InterludeWireFixtures.field(info, "_abnormalTime", time < 0 && time != -1 ? 60 : time);
		InterludeWireFixtures.field(info, "_skill", skill);
		InterludeWireFixtures.field(info, "_effector", effector);
		info.setInUse(active);
		return info;
	}

	static GameClient client(boolean classic) throws Exception
	{
		var c = InterludeWireFixtures.client();
		if (classic)
		{
			c.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
			c.setProtocolOk(true);
			InterludeWireFixtures.field(c, "_classicCryptReady", true);
		}
		c.setConnectionState(ConnectionState.IN_GAME);
		return c;
	}

	static int sent(GameClient c) throws Exception
	{
		return ((java.util.List<?>) P110Fields.value(c, "sent")).size();
	}

	public static void main(String[] args) throws Exception
	{
		Method factory = Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");
		factory.setAccessible(true);
		Player p = (Player) factory.invoke(null);
		p.getStatus().disableRegeneration();
		int self = p.getObjectId();
		String selfHex = HexFormat.of().withUpperCase().formatHex(java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(self).array()).toLowerCase();

		@SuppressWarnings("unchecked") Queue<BuffInfo> buffs = (Queue<BuffInfo>) P110Fields.value(p.getEffectList(), "_buffs");
		buffs.add(buff(1204, 2, AbnormalType.AB_HAWK_EYE, 60, false, true, p)); // kept, type 0
		buffs.add(buff(1, 1, AbnormalType.ALL_ATTACK_DOWN, 10, true, true, p)); // toggle dropped
		buffs.add(buff(2, 1, AbnormalType.ALL_ATTACK_DOWN, 10, false, false, p)); // not in use dropped
		buffs.add(buff(1040, 3, AbnormalType.ALL_ATTACK_DOWN, 40000, false, true, null)); // long time, no effector
		buffs.add(buff(1500, 1, AbnormalType.ALL_ATTACK_DOWN, 32766, false, true, p)); // short-time bound

		// Exact Classic bytes: fe e6 00, object id, count, rows (skill d, level h, sub level h, type h, time h[+d], effector d).
		String expected = "fee600" + selfHex + "0300"
			+ "b4040000" + "0200" + "0000" + "0000" + "3c00" + selfHex
			+ "10040000" + "0300" + "0000" + "0100" + "ff7f409c0000" + "00000000"
			+ "dc050000" + "0100" + "0000" + "0100" + "fe7f" + selfHex;
		P110GameplayWireTest.assertWire(new P110TargetEffectsPackets.TargetEffects(p), expected, client(true));

		// No-timer effect: abnormal time -1 but a counter that keeps falling; timed effect already past its end.
		buffs.clear();
		var permanent = buff(3000, 1, AbnormalType.AB_HAWK_EYE, -37, false, true, p);
		InterludeWireFixtures.field(permanent, "_abnormalTime", -1);
		buffs.add(permanent);
		buffs.add(buff(3001, 1, AbnormalType.AB_HAWK_EYE, -5, false, true, p)); // abnormal time 60, remaining -5
		P110GameplayWireTest.assertWire(new P110TargetEffectsPackets.TargetEffects(p), "fee600" + selfHex + "0200"
			+ "b80b0000" + "0100" + "0000" + "0000" + "ffff" + selfHex
			+ "b90b0000" + "0100" + "0000" + "0000" + "0000" + selfHex, client(true));

		// Enchanted native levels: 101 = route 1 +1 -> sub 1001, 142 = route 2 +2 -> sub 2002; the level field is the base level.
		buffs.clear();
		buffs.add(buff(1204, 101, AbnormalType.AB_HAWK_EYE, 60, false, true, p));
		buffs.add(buff(1204, 142, AbnormalType.AB_HAWK_EYE, 60, false, true, p));
		String base = String.format("%02x00", P110EnchantedSkillPackets.level(1204, 101)); // base level (1 when no skill data is loaded)
		P110GameplayWireTest.assertWire(new P110TargetEffectsPackets.TargetEffects(p), "fee600" + selfHex + "0200"
			+ "b4040000" + base + "e903" + "0000" + "3c00" + selfHex
			+ "b4040000" + base + "d207" + "0000" + "3c00" + selfHex, client(true));

		// Empty effect list: id and a zero count only.
		buffs.clear();
		P110GameplayWireTest.assertWire(new P110TargetEffectsPackets.TargetEffects(p), "fee600" + selfHex + "0000", client(true));
		buffs.add(buff(1204, 2, AbnormalType.AB_HAWK_EYE, 60, false, true, p));

		// Delivery: a Classic session that targets the creature receives the packet, an Interlude session never does.
		var classic = client(true);
		p.setClient(classic);
		P110TargetEffectsPackets.selected(p, p);
		check(sent(classic) == 1, "classic selection did not send the effects");
		P110TargetEffectsPackets.effectsChanged(p); // not targeting itself and not a listener yet
		check(sent(classic) == 1, "effect change reached a player who does not target the creature");
		p.getStatus().getStatusListener().add(p);
		P110TargetEffectsPackets.effectsChanged(p);
		check(sent(classic) == 2, "classic listener was not refreshed");
		check(((ServerPacket) ((java.util.List<?>) P110Fields.value(classic, "sent")).get(1)) instanceof P110TargetEffectsPackets.TargetEffects, "wrong packet class");

		var interlude = client(false);
		p.setClient(interlude);
		P110TargetEffectsPackets.selected(p, p);
		P110TargetEffectsPackets.effectsChanged(p);
		check(sent(interlude) == 0, "Interlude session received a target-effects packet");
		System.out.println("PASS target effects: classic bytes, empty list, filters, delivery only to Classic listeners, Interlude receives nothing");
	}
}
