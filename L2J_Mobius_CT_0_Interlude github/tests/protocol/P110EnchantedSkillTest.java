package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.enums.player.ShortcutType;
import org.l2jmobius.gameserver.model.actor.holders.player.Shortcut;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110ShortcutInput;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Enchanted native levels reach the Classic client as (base level, route*1000+enchant) in every skill-level field. */
public final class P110EnchantedSkillTest
{
	private static void check(boolean ok, String why)
	{
		if (!ok) throw new AssertionError(why);
	}

	private static TestClient classic() throws Exception
	{
		var c = client();
		c.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
		c.setProtocolOk(true);
		field(c, "_classicCryptReady", true);
		c.setConnectionState(ConnectionState.IN_GAME);
		return c;
	}

	private static ByteBuffer body(ServerPacket packet, GameClient c) throws Exception
	{
		final byte[] bytes = wire(packet, c, false);
		return ByteBuffer.wrap(Arrays.copyOfRange(bytes, 2, bytes.length)).order(ByteOrder.LITTLE_ENDIAN);
	}

	private static final class Actor extends Npc
	{
		private Actor()
		{
			super(null);
		}

		@Override
		public int getX()
		{
			return 10;
		}

		@Override
		public int getY()
		{
			return 20;
		}

		@Override
		public int getZ()
		{
			return 30;
		}
	}

	private static byte[] shortcutRequest(int level, int sub)
	{
		return ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).putInt(2).putInt(5).putInt(401).putShort((short) level).putShort((short) sub).putInt(1).array();
	}

	public static void main(String[] args) throws Exception
	{
		ServerConfig.DATAPACK_ROOT = new java.io.File(".");
		final int base = SkillData.getInstance().getMaxLevel(401); // Judgment: stock enchant routes 1 (101-130) and 2 (141-170).
		check(base > 0 && base < 100, "fixture skill 401 has no base level");
		// native level -> expected sub level
		final int[][] steps = {{base, 0}, {101, 1001}, {115, 1015}, {130, 1030}, {141, 2001}, {170, 2030}, {201, 3001}, {230, 3030}};
		final var list = new SkillList();
		for (int[] s : steps) list.addSkill(401, s[0], false, false);
		var b = body(list, classic());
		check((b.get() & 255) == 0x5f && b.getInt() == steps.length, "skill list header");
		for (int[] s : steps)
		{
			check(b.getInt() == 0 && b.getShort() == base && b.getShort() == s[1] && b.getInt() == 401, "skill list level/sub for native " + s[0]);
			check(b.getInt() == -1 && b.get() == 0 && b.get() == 0, "skill list row tail");
		}
		check(b.getInt() == 0 && !b.hasRemaining(), "skill list trailer");
		// Interlude client still gets the native level untouched.
		var old = body(list, client());
		check((old.get() & 255) == 0x58 && old.getInt() == steps.length && old.getInt() == 0 && old.getInt() == base, "Interlude list changed");

		final var actor = (Actor) allocate(Actor.class);
		field(actor, "_objectId", 700);
		for (int[] s : steps)
		{
			final var cast = body(new MagicSkillUse(actor, actor, 401, s[0], 1250, 0), classic());
			cast.position(1 + 4 * 3);
			check(cast.getInt() == 401 && cast.getInt() == (s[1] == 0 ? s[0] : base), "cast level for native " + s[0]);
			final var effect = body(new ShortBuffStatusUpdate(401, s[0], 30), classic());
			check((effect.get() & 255) == 0xFA && effect.getInt() == 401 && effect.getShort() == base && effect.getShort() == s[1], "short buff level/sub for native " + s[0]);
			final var sc = body(new ShortcutRegister(new Shortcut(1, 0, ShortcutType.SKILL, 401, s[0])), classic());
			check((sc.get() & 255) == 0x44 && sc.getInt() == 2 && sc.getInt() == 1 && sc.getInt() == 401 && sc.getShort() == base && sc.getShort() == s[1], "shortcut level/sub for native " + s[0]);
			// Incoming shortcut with the sub level returns to the native level.
			final var in = ByteBuffer.wrap(P110ShortcutInput.normalize(0x3d, shortcutRequest(base, s[1]))).order(ByteOrder.LITTLE_ENDIAN);
			check(in.getInt() == 2 && in.getInt() == 5 && in.getInt() == 401 && in.getInt() == s[0], "shortcut input native level for sub " + s[1]);
		}
		// Cooldown list: enchanted level goes out as the base level, the rest of the row is unchanged.
		final var owner = (org.l2jmobius.gameserver.model.actor.Player) allocate(org.l2jmobius.gameserver.model.actor.Player.class);
		field(owner, "_reuseTimeStampsSkills", new java.util.concurrent.ConcurrentHashMap<Integer, org.l2jmobius.gameserver.model.actor.holders.creature.TimeStamp>());
		final var enchantedSkill = SkillData.getInstance().getSkill(401, 115);
		check(enchantedSkill != null, "fixture skill 401 level 115 missing");
		owner.addTimeStamp(enchantedSkill, 60000);
		final var cool = body(new SkillCoolTime(owner), classic());
		check((cool.get() & 255) == 0xC7 && cool.getInt() == 1 && cool.getInt() == 401 && cool.getInt() == base && cool.getInt() == 60 && cool.getInt() > 0 && !cool.hasRemaining(), "cooldown row level");
		// A plain level with a plain skill is untouched, and unknown sub levels are still rejected.
		for (int sub : new int[] {1, 999, 1031, 4001, 1000, 2000})
		{
			try
			{
				P110ShortcutInput.normalize(0x3d, shortcutRequest(base, sub));
				throw new AssertionError("accepted sub level " + sub);
			}
			catch (IllegalArgumentException expected)
			{
			}
		}
		System.out.println("PASS P110 enchanted skill level/sub mapping");
	}
}
