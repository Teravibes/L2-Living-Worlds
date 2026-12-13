package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;

/**
 * Classic ExAbnormalStatusUpdateFromTarget (0xFE 0xE6): the buffs and debuffs of the selected target.
 * Only Classic P110 sessions that currently target the creature receive it; Interlude has no such packet.
 * Row layout (from the P110 client's own reader, Engine.dll server type 2, format "dhhhh"): skill id int, level short, sub level short, abnormal type short, time short (0x7FFF then an int when large, -1 = no timer), effector id int.
 * Level and sub level follow P110EnchantedSkillPackets, like the buff rows of the personal and party lists.
 */
public final class P110TargetEffectsPackets
{
	private P110TargetEffectsPackets()
	{
	}

	/** Effect rows are copied when the packet is made, because serialization runs later on another thread. */
	public static final class TargetEffects extends P110ServerPacket
	{
		private record Row(int skillId, int level, int subLevel, int abnormalType, int time, int effectorId)
		{
		}

		private final int _objectId;
		private final List<Row> _rows = new ArrayList<>();

		public TargetEffects(Creature creature)
		{
			_objectId = creature.getObjectId();
			for (BuffInfo info : creature.getEffectList().getEffects())
			{
				if ((info != null) && info.isInUse() && !info.getSkill().isToggle())
				{
					final Skill skill = info.getSkill();
					final Creature effector = info.getEffector();
					_rows.add(new Row(skill.getDisplayId(), P110EnchantedSkillPackets.level(skill.getDisplayId(), skill.getDisplayLevel()), P110EnchantedSkillPackets.sub(skill.getDisplayLevel()), P110AbnormalTypes.clientId(skill.getAbnormalType()), info.getAbnormalTime() < 0 ? -1 : Math.max(0, info.getTime()), effector == null ? 0 : effector.getObjectId()));
				}
			}
		}

		@Override
		public void writeImpl(GameClient client, WritableBuffer buffer)
		{
			buffer.writeByte(0xFE);
			buffer.writeShort(0xE6);
			buffer.writeInt(_objectId);
			buffer.writeShort(_rows.size());
			for (Row row : _rows)
			{
				buffer.writeInt(row.skillId());
				buffer.writeShort(row.level());
				buffer.writeShort(row.subLevel());
				buffer.writeShort(row.abnormalType());
				if (row.time() >= Short.MAX_VALUE)
				{
					buffer.writeShort(Short.MAX_VALUE);
					buffer.writeInt(row.time());
				}
				else
				{
					buffer.writeShort(row.time());
				}
				buffer.writeInt(row.effectorId());
			}
		}
	}

	private static boolean isClassic(Creature viewer)
	{
		final Player player = viewer == null ? null : viewer.asPlayer();
		final GameClient client = player == null ? null : player.getClient();
		return (client != null) && (client.getProtocolProfile() == ProtocolProfile.CLASSIC_110);
	}

	/** A Classic player just selected this creature: show its effects (Zaken sends it after the target packets). */
	public static void selected(Player viewer, Creature target)
	{
		if (isClassic(viewer))
		{
			viewer.sendPacket(new TargetEffects(target));
		}
	}

	/** The effect list of this creature changed: refresh every Classic player who has it selected. */
	// shortcut: one packet per effect change per Classic viewer (Zaken batches ~300 ms), upgrade if live traffic shows spam
	public static void effectsChanged(Creature owner)
	{
		if (owner == null)
		{
			return;
		}
		TargetEffects packet = null;
		for (Creature listener : owner.getStatus().getStatusListener())
		{
			if (isClassic(listener))
			{
				packet = packet == null ? new TargetEffects(owner) : packet;
				listener.sendPacket(packet);
			}
		}
		// The status listener set excludes the owner, so a player targeting himself is added here.
		if ((owner.getTarget() == owner) && isClassic(owner))
		{
			packet = packet == null ? new TargetEffects(owner) : packet;
			owner.sendPacket(packet);
		}
	}
}
