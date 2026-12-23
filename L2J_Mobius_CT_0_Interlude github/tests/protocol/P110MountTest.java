package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.Arrays;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import org.l2jmobius.commons.network.ResourcePool;
import org.l2jmobius.commons.network.internal.ArrayPacketBuffer;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.stats.MoveType;
import org.l2jmobius.gameserver.model.actor.enums.player.MountType;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.EffectScope;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.CharInfo;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;
import org.l2jmobius.gameserver.network.serverpackets.UserInfo;

/** Agathion and ride mount packet fields and speed. Run from the copied dist/game. */
public class P110MountTest
{
	private static final ResourcePool RESOURCES = new ResourcePool();

	private static void check(boolean ok, String message)
	{
		if (!ok) throw new AssertionError(message);
	}

	private interface Writer
	{
		void write(ArrayPacketBuffer buffer) throws Exception;
	}

	private static byte[] bytes(Writer writer) throws Exception
	{
		final var b = new ArrayPacketBuffer(RESOURCES, P110MountTest.class);
		writer.write(b);
		final byte[] result = new byte[b.position()];
		for (int i = 0; i < result.length; i++) result[i] = b.readByte(i);
		return result;
	}

	private static int intAt(byte[] data, int offset)
	{
		return java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(offset);
	}

	private static byte[] classic(ServerPacket packet) throws Exception
	{
		return bytes(b -> P110ActorPackets.write(packet, null, b));
	}

	/** A skill with one effect, as an item would name it. */
	private static Skill skill(int agathion, int ride)
	{
		final var set = new StatSet();
		set.set("name", "fixture");
		final var skillSet = new StatSet();
		skillSet.set("skill_id", 50000);
		skillSet.set("level", 1);
		skillSet.set("name", "fixture");
		skillSet.set("operateType", "A1");
		final Skill skill = new Skill(skillSet);
		skill.addEffect(EffectScope.GENERAL, new AbstractEffect(null, null, set, new StatSet())
		{
			@Override public int getAgathionNpcId() { return agathion; }
			@Override public int getRideTransformationId() { return ride; }
		});
		return skill;
	}

	public static void main(String[] args) throws Exception
	{
		final var poolField = ThreadPool.class.getDeclaredField("SCHEDULED_POOL");
		poolField.setAccessible(true);
		try (var pool = new ScheduledThreadPoolExecutor(1))
		{
			poolField.set(null, pool);
			try
			{
				run(P110ActorWireTest.player());
			}
			finally
			{
				pool.shutdownNow();
			}
		}
		System.out.println("P110 agathion and ride mount fixtures passed");
	}

	private static void run(Player p) throws Exception
	{
		final var connection = new org.l2jmobius.commons.network.Connection<GameClient>(null, null, null, null)
		{
			@Override public boolean isOpen() { return true; }
			@Override public String getRemoteAddress() { return "fixture"; }
		};
		final var client = new GameClient(connection);
		client.setPlayer(p);
		final Writer archiveChar = b -> new CharInfo(p, false).writeLegacyForAdapter(client, b);
		final Writer archiveUser = b -> new UserInfo(p).writeLegacyForAdapter(client, b);

		final byte[] archiveCharBefore = bytes(archiveChar);
		final byte[] archiveUserBefore = bytes(archiveUser);
		final byte[] charBefore = classic(new CharInfo(p, false));
		final byte[] userBefore = classic(new UserInfo(p));
		// With no effects shown, agathion is 33 bytes from the end and the transformation 4 before it.
		final int agathionAt = charBefore.length - 33;
		final int rideAt = agathionAt - 4;
		check(intAt(charBefore, agathionAt) == 0 && intAt(charBefore, rideAt) == 0, "neither: CharInfo zeros");
		byte[] cubics = bytes(b -> P110ActorPackets.cubics(p).writeImpl(null, b));
		check(intAt(cubics, cubics.length - 4) == 0, "neither: cubics zero");

		p.setAgathionId(16001);
		final byte[] charAgathion = classic(new CharInfo(p, false));
		final byte[] expected = charBefore.clone();
		java.nio.ByteBuffer.wrap(expected).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(agathionAt, 16001);
		check(Arrays.equals(expected, charAgathion), "agathion changes only its CharInfo field");
		cubics = bytes(b -> P110ActorPackets.cubics(p).writeImpl(null, b));
		check(intAt(cubics, cubics.length - 4) == 16001, "cubics agathion");
		check(Arrays.equals(archiveCharBefore, bytes(archiveChar)) && Arrays.equals(archiveUserBefore, bytes(archiveUser)), "Archive ignores agathion");

		// A mount as fast as the player and with no collision of its own: everything but the transformation id stays equal.
		final var template = p.getTemplate();
		final var same = new Player.RideForm(106, template.getBaseMoveSpeed(MoveType.WALK), template.getBaseMoveSpeed(MoveType.RUN), template.getBaseMoveSpeed(MoveType.FAST_SWIM), 0, 0);
		p.setInOlympiadMode(true);
		check(!p.rideMount(same) && !p.isMounted(), "refused in an Olympiad match");
		p.setInOlympiadMode(false);
		check(p.rideMount(same) && p.getMountType() == MountType.STRIDER && p.getMountNpcId() == 0 && !p.isHungry(), "server side strider rider");
		check(Arrays.equals(archiveCharBefore, bytes(archiveChar)), "Archive CharInfo: no mount type or id");
		check(Arrays.equals(archiveUserBefore, bytes(archiveUser)), "Archive UserInfo: no mount type or id");
		check(Arrays.equals(userBefore, classic(new UserInfo(p))), "Classic UserInfo mount type 0");
		java.nio.ByteBuffer.wrap(expected).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(rideAt, 106);
		check(Arrays.equals(expected, classic(new CharInfo(p, false))), "both: CharInfo");
		byte[] abnormal = bytes(b -> P110ActorPackets.abnormal(p).writeImpl(null, b));
		check(intAt(abnormal, 7) == 106, "abnormal packet transformation");

		p.setAgathionId(0);
		java.nio.ByteBuffer.wrap(expected).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(agathionAt, 0);
		check(Arrays.equals(expected, classic(new CharInfo(p, false))), "mounted only: CharInfo");

		// Losing the item skill takes away only what that skill gave.
		p.onItemSkillRemoved(skill(0, 109));
		check(p.isMounted(), "another mount's skill");
		p.onItemSkillRemoved(skill(0, 106));
		check(!p.isMounted() && p.getRideTransformationId() == 0, "mount skill lost");
		check(Arrays.equals(charBefore, classic(new CharInfo(p, false))), "after dismount: today's bytes");
		p.setAgathionId(16001);
		p.onItemSkillRemoved(skill(16002, 0));
		check(p.getAgathionId() == 16001, "another agathion's skill");
		p.onItemSkillRemoved(skill(16001, 0));
		check(p.getAgathionId() == 0, "agathion skill lost");

		// Speed and collision come from the mount, with the usual stat multipliers on top.
		final double walkFactor = p.getStat().getRunSpeed() / template.getBaseMoveSpeed(MoveType.RUN);
		check(p.rideMount(new Player.RideForm(106, 45, 170, 0, 31, 32.5f)), "mount");
		check(p.getStat().getBaseMoveSpeed(MoveType.RUN) == 170 && p.getStat().getBaseMoveSpeed(MoveType.WALK) == 45, "base speed");
		check(Math.abs(p.getStat().getRunSpeed() - 170 * walkFactor) < 0.001, "run speed keeps the multipliers");
		check(p.getStat().getBaseMoveSpeed(MoveType.FAST_SWIM) == template.getBaseMoveSpeed(MoveType.FAST_SWIM), "no water speed: own swim speed");
		check(p.getCollisionRadius() == 31f && p.getCollisionHeight() == 32.5f, "collision");
	}
}
