package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.Arrays;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.l2jmobius.commons.network.ResourcePool;
import org.l2jmobius.commons.network.internal.ArrayPacketBuffer;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.stats.MoveType;
import org.l2jmobius.gameserver.model.actor.enums.player.MountType;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.item.enums.ItemLocation;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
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
				final Player player = P110ActorWireTest.player();
				run(player);
				gear(player, pool);
			}
			finally
			{
				pool.shutdownNow();
			}
		}
		System.out.println("P110 agathion and ride mount fixtures passed");
	}

	private static Item give(Player p, int object, int itemId)
	{
		final var item = new Item(object, itemId);
		item.setOwnerId(p.getObjectId());
		item.setItemLocation(ItemLocation.INVENTORY);
		p.getInventory().getItems().add(item);
		return item;
	}

	private static Item hand(Player p, int slot)
	{
		return p.getInventory().getPaperdollItem(slot);
	}

	/** Weapon and shield go back on after a ride; a refused mount stops before the cast. */
	private static void gear(Player p, ScheduledThreadPoolExecutor pool) throws Exception
	{
		p.getStatus().disableRegeneration();
		p.setCurrentHp(p.getMaxHp()); // a cast needs HP
		org.l2jmobius.gameserver.config.ServerConfig.DATAPACK_ROOT = new java.io.File(".");
		org.l2jmobius.gameserver.config.GeoEngineConfig.load("config");
		final var form = new Player.RideForm(106, 45, 45, 170, 170, 0, 31, 32.5f);
		final var ride = skill(0, 106);
		final int rhand = Inventory.PAPERDOLL_RHAND;
		final int lhand = Inventory.PAPERDOLL_LHAND;
		check(!p.isMounted() || p.dismount(), "start on foot");

		// Refused before the cast, so no MP or reuse is spent; getting off is never refused there.
		p.setInOlympiadMode(true);
		check(!p.checkDoCastConditions(ride), "refused before the cast");
		p.setInOlympiadMode(false);
		check(p.checkDoCastConditions(ride), "allowed cast");
		check(p.rideMount(form), "mount");
		check(p.checkDoCastConditions(ride), "the skill still gets off");
		check(p.dismount(), "off");

		final var sword = give(p, 500001, 1);
		final var shield = give(p, 500002, 19);
		final var bow = give(p, 500003, 14);
		give(p, 500004, 17);
		p.getInventory().equipItem(sword);
		p.getInventory().equipItem(shield);
		check(p.rideMount(form) && hand(p, rhand) == null && hand(p, lhand) == null, "mount takes them off");
		check(p.rideMount(form) && hand(p, rhand) == sword && hand(p, lhand) == shield, "both back");

		p.getInventory().equipItem(bow);
		check(hand(p, rhand) == bow && hand(p, lhand) != null && hand(p, lhand).getId() == 17, "bow and arrows");
		check(p.rideMount(form) && hand(p, rhand) == null && hand(p, lhand) == null, "bow off");
		check(p.dismount() && hand(p, rhand) == bow && hand(p, lhand).getId() == 17, "bow and arrows back");

		// A shield put on while riding keeps the two-handed bow off; a weapon that left the bag stays gone.
		check(p.rideMount(form), "mount");
		p.getInventory().equipItem(shield);
		check(p.dismount() && hand(p, rhand) == null && hand(p, lhand) == shield, "two-handed does not take the shield off");
		p.getInventory().equipItem(sword);
		check(p.rideMount(form), "mount");
		p.getInventory().getItems().remove(sword);
		check(p.dismount() && hand(p, rhand) == null && hand(p, lhand) == shield, "only what is still owned");

		// Losing the mount's item puts the gear back a moment later; not in an Olympiad match.
		check(p.rideMount(form), "mount");
		p.onItemSkillRemoved(ride);
		pool.schedule(() -> {}, 50, TimeUnit.MILLISECONDS).get();
		check(!p.isMounted() && hand(p, lhand) == shield, "back after losing the item");
		check(p.rideMount(form), "mount");
		p.setInOlympiadMode(true);
		check(p.dismount() && hand(p, lhand) == null, "nothing back in a match");
		p.setInOlympiadMode(false);
		check(p.rideMount(form) && p.dismount() && hand(p, lhand) == null, "memory was cleared");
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
		final var same = new Player.RideForm(106, template.getBaseMoveSpeed(MoveType.WALK), template.getBaseMoveSpeed(MoveType.WALK), template.getBaseMoveSpeed(MoveType.RUN), template.getBaseMoveSpeed(MoveType.RUN), template.getBaseMoveSpeed(MoveType.FAST_SWIM), 0, 0);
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
		check(p.rideMount(new Player.RideForm(106, 45, 53, 170, 147, 0, 31, 32.5f)), "mount");
		final int run = p.getAppearance().isFemale() ? 147 : 170;
		check(p.getStat().getBaseMoveSpeed(MoveType.RUN) == run && p.getStat().getBaseMoveSpeed(MoveType.WALK) == (p.getAppearance().isFemale() ? 53 : 45), "base speed per sex");
		check(Math.abs(p.getStat().getRunSpeed() - run * walkFactor) < 0.001, "run speed keeps the multipliers");
		check(p.getStat().getBaseMoveSpeed(MoveType.FAST_SWIM) == template.getBaseMoveSpeed(MoveType.FAST_SWIM), "no water speed: own swim speed");
		check(p.getCollisionRadius() == 31f && p.getCollisionHeight() == 32.5f, "collision");
	}
}
