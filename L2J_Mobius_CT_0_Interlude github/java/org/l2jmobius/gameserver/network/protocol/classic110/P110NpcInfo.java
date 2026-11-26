package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.EnumSet;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.config.NpcConfig;
import org.l2jmobius.gameserver.config.custom.ChampionMonstersConfig;
import org.l2jmobius.gameserver.config.custom.MultilingualSupportConfig;
import org.l2jmobius.gameserver.data.xml.NpcNameLocalisationData;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.actor.instance.Trap;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.AbstractNpcInfo;
import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;

/** NpcInfo and observer-side SummonInfo share components with different opcodes. */
final class P110NpcInfo
{
	// Declaration order is serialization order. The mask numbers use a different order.
	enum Part
	{
		ID(0, 4), POSITION(4, 12), HEADING(5, 4), ATTACK_SPEED(7, 8), MULTIPLIERS(8, 8),
		EQUIPMENT(9, 12), STOP(10, 1), MOVE(11, 1), SWIM_FLY(14, 1), TEAM(15, 1), ENCHANT(16, 4),
		FLYING(17, 4), EVOLUTION(19, 4), HP(24, 4), MP(25, 4), MAX_HP(26, 4), MAX_MP(27, 4),
		SUMMONED(28, 1), NAME(3, 2), FLAG(33, 1), REPUTATION(34, 4), CLAN(35, 20),
		STATE(37, 1), EFFECTS(36, 0);

		final int bit;
		final int size;
		Part(int bit, int size)
		{
			this.bit = bit;
			this.size = size;
		}
	}

	private P110NpcInfo() {}

	static void write(AbstractNpcInfo packet, GameClient client, WritableBuffer b) throws Exception
	{
		final boolean regular = packet instanceof AbstractNpcInfo.NpcInfo;
		final boolean summoned = packet instanceof AbstractNpcInfo.SummonInfo;
		final Creature actor = (Creature) value(packet, regular ? "_npc" : summoned ? "_summon" : "_trap");
		final Npc npc = actor instanceof Npc n ? n : null;
		if (npc != null && npc.isDecayed())
		{
			return;
		}
		final Player recipient = client.getPlayer();
		final Summon summon = summoned ? (Summon) actor : null;
		final Player owner = summoned ? summon.getOwner() : null;
		String name = regular ? (npc.getTemplate().isUsingServerSideName() ? npc.getName() : "") : (String) value(packet, "_name");
		String title = regular ? (npc.getTemplate().isUsingServerSideTitle() ? npc.getTemplate().getTitle() : npc.getTitle()) : (String) value(packet, "_title");
		if (regular && MultilingualSupportConfig.MULTILANG_ENABLE && recipient != null && recipient.getLang() != null && !"en".equals(recipient.getLang()))
		{
			final String[] localized = NpcNameLocalisationData.getInstance().getLocalisation(recipient.getLang(), npc.getId());
			if (localized != null)
			{
				name = localized[0];
				title = localized[1];
			}
		}
		if (regular)
		{
			title = title(npc, title);
		}
		name = name == null ? "" : name;
		title = title == null ? "" : title;
		// Block 1 has a one-byte length, including attackability, relation and the null terminator.
		if (title.length() > 124)
		{
			int end = 124;
			if (Character.isHighSurrogate(title.charAt(end - 1)))
			{
				end--;
			}
			title = title.substring(0, end);
		}

		final int right = intValue(packet, "_rhand");
		final int left = intValue(packet, "_lhand");
		final int chest = intValue(packet, "_chest");
		final int enchant = intValue(packet, "_enchantEffect");
		final int heading = intValue(packet, "_heading");
		final int pAtkSpd = intValue(packet, "_pAtkSpd");
		final int mAtkSpd = intValue(packet, "_mAtkSpd");
		final int clan = regular ? intValue(packet, "_clanId") : owner == null ? 0 : owner.getClanId();
		final int move = P110ActorPackets.movement(actor);
		final boolean summonAnimation = boolValue(packet, "_isSummoned");
		final int pvp = summoned ? summon.getPvpFlag() : npc instanceof Trap trap ? trap.getPvpFlag() : 0;
		final int karma = actor.getKarma();
		final int[] effects = P110ActorPackets.effects(actor, actor.isInvisible());
		final int state = (actor.isInCombat() ? 1 : 0) | (actor.isDead() ? 2 : 0)
			| (actor.isTargetable() ? 4 : 0) | (npc == null || npc.isShowName() ? 8 : 0);

		final EnumSet<Part> parts = EnumSet.of(Part.ID, Part.POSITION, Part.STOP, Part.MOVE);
		if (!summoned || summon.getTemplate().getDisplayId() != summon.getTemplate().getId()) parts.add(Part.EVOLUTION);
		if (heading > 0) parts.add(Part.HEADING);
		if (pAtkSpd > 0 || mAtkSpd > 0) parts.add(Part.ATTACK_SPEED);
		if (actor.getRunSpeed() > 0) parts.add(Part.MULTIPLIERS);
		if (right != 0 || left != 0 || chest != 0) parts.add(Part.EQUIPMENT);
		if (move != 0) parts.add(Part.SWIM_FLY);
		if (actor.getTeam().getId() != 0) parts.add(Part.TEAM);
		if (enchant != 0) parts.add(Part.ENCHANT);
		if (actor.isFlying()) parts.add(Part.FLYING);
		if (actor.getMaxHp() > 0) parts.add(Part.MAX_HP);
		if (actor.getMaxMp() > 0) parts.add(Part.MAX_MP);
		if (actor.getCurrentHp() <= actor.getMaxHp()) parts.add(Part.HP);
		if (actor.getCurrentMp() <= actor.getMaxMp()) parts.add(Part.MP);
		if (summonAnimation) parts.add(Part.SUMMONED);
		if (!name.isEmpty()) parts.add(Part.NAME);
		if (summoned || pvp != 0) parts.add(Part.FLAG);
		if (karma != 0) parts.add(Part.REPUTATION);
		if (clan != 0) parts.add(Part.CLAN);
		if (state != 0) parts.add(Part.STATE);
		if (effects.length != 0) parts.add(Part.EFFECTS);

		final boolean hasTitle = summoned || !title.isEmpty();
		b.writeByte(summoned ? 0x8B : 0x0C);
		b.writeInt(actor.getObjectId());
		b.writeByte(summoned ? intValue(packet, "_value") : summonAnimation ? 2 : 0);
		b.writeShort(37);
		b.writeBytes(mask(parts, hasTitle));
		b.writeByte(5 + (hasTitle ? (title.length() + 1) * 2 : 0));
		b.writeByte(boolValue(packet, "_isAttackable"));
		b.writeInt(owner != null && recipient != null ? P110ActorPackets.relation(owner.getRelation(recipient), owner, recipient) : 0);
		if (hasTitle)
		{
			b.writeString(title);
		}
		b.writeShort(blockLength(parts, name));
		for (Part part : parts)
		{
			switch (part)
			{
				case ID -> b.writeInt(intValue(packet, "_displayId") + 1000000);
				case POSITION ->
				{
					b.writeInt(intValue(packet, "_x"));
					b.writeInt(intValue(packet, "_y"));
					b.writeInt(intValue(packet, "_z"));
				}
				case HEADING -> b.writeInt(heading);
				case ATTACK_SPEED ->
				{
					b.writeInt(pAtkSpd);
					b.writeInt(mAtkSpd);
				}
				case MULTIPLIERS ->
				{
					b.writeFloat((float) doubleValue(packet, "_moveMultiplier"));
					b.writeFloat(actor.getAttackSpeedMultiplier());
				}
				case EQUIPMENT ->
				{
					b.writeInt(right);
					b.writeInt(chest);
					b.writeInt(left);
				}
				case STOP -> b.writeByte(!actor.isDead());
				case MOVE -> b.writeByte(actor.isRunning());
				case SWIM_FLY -> b.writeByte(move);
				case TEAM -> b.writeByte(actor.getTeam().getId());
				case ENCHANT -> b.writeInt(enchant);
				case FLYING -> b.writeInt(true);
				case EVOLUTION -> b.writeInt(0);
				case HP -> b.writeInt((int) actor.getCurrentHp());
				case MP -> b.writeInt((int) actor.getCurrentMp());
				case MAX_HP -> b.writeInt(actor.getMaxHp());
				case MAX_MP -> b.writeInt(actor.getMaxMp());
				case SUMMONED -> b.writeByte(summoned ? 2 : 0);
				case NAME -> b.writeString(name);
				case FLAG -> b.writeByte(pvp);
				case REPUTATION -> b.writeInt(-karma);
				case CLAN ->
				{
					b.writeInt(clan);
					b.writeInt(regular ? intValue(packet, "_clanCrest") : owner.getClanCrestId());
					b.writeInt(regular ? 0 : owner.getClanCrestLargeId());
					b.writeInt(regular ? intValue(packet, "_allyId") : owner.getAllyId());
					b.writeInt(regular ? intValue(packet, "_allyCrest") : owner.getAllyCrestId());
				}
				case STATE -> b.writeByte(state);
				case EFFECTS ->
				{
					b.writeShort(effects.length);
					for (int effect : effects) b.writeShort(effect);
				}
			}
		}
	}

	static byte[] mask(EnumSet<Part> parts, boolean title)
	{
		final byte[] mask = { 0x60, 0x0c, 0x0c, (byte) (title ? 2 : 0), 0 };
		for (Part part : parts)
		{
			mask[part.bit >> 3] |= (byte) (0x80 >>> (part.bit & 7));
		}
		return mask;
	}

	static int blockLength(EnumSet<Part> parts, String name)
	{
		int length = parts.contains(Part.NAME) ? 2 * name.length() : 0;
		for (Part part : parts)
		{
			length += part.size;
		}
		// The donor excludes the final abnormal effect count and IDs from the declared block size.
		return length;
	}

	private static String title(Npc npc, String original)
	{
		if (npc.isInvisible())
		{
			return "Invisible";
		}
		String result = original == null ? "" : original;
		if (npc.isMonster() && (NpcConfig.SHOW_NPC_LEVEL || NpcConfig.SHOW_NPC_AGGRESSION))
		{
			String prefix = NpcConfig.SHOW_NPC_LEVEL ? "Lv " + npc.getLevel() : "";
			if (NpcConfig.SHOW_NPC_AGGRESSION)
			{
				final var monster = npc.asMonster();
				final String tags = (monster.isAggressive() ? "[A]" : "") +
					(monster.getTemplate().getClans() != null && monster.getTemplate().getClanHelpRange() > 0 ? "[G]" : "");
				prefix = (prefix + " " + tags).trim();
			}
			result = (prefix + " " + result).trim();
			return npc.isChampion() ? ChampionMonstersConfig.CHAMP_TITLE + " " + result : result;
		}
		return ChampionMonstersConfig.CHAMPION_ENABLE && npc.isChampion() ? ChampionMonstersConfig.CHAMP_TITLE : result;
	}
}
