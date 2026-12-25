package org.l2jmobius.gameserver.network.protocol.classic110;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;
import static org.l2jmobius.gameserver.network.protocol.classic110.P110GameplayPackets.*;

import java.nio.ByteBuffer;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.actor.holders.player.Macro;
import org.l2jmobius.gameserver.model.actor.holders.player.Shortcut;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.item.Henna;
import org.l2jmobius.gameserver.model.script.QuestState;
import org.l2jmobius.gameserver.model.skill.AbnormalType;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Login initialization, party status and reusable UI state packets. */
final class P110WorldPackets
{
	/** The death penalty passive skill of Interlude (Player.increaseDeathPenaltyBuffLevel). */
	private static final int DEATH_PENALTY_SKILL = 5076;
	
	private P110WorldPackets()
	{
	}

	static boolean write(ServerPacket packet, GameClient client, WritableBuffer buffer) throws Exception
	{
		switch (packet)
		{
			case ShortcutInit shortcuts -> shortcutInit(shortcuts, buffer);
			case ShortcutRegister register ->
			{
				buffer.writeByte(0x44);
				shortcut((Shortcut) value(register, "_shortcut"), buffer, true);
			}
			case SkillList skills -> skillList(skills, client, buffer);
			case SkillCoolTime cooldowns -> skillCoolTime(cooldowns, client, buffer);
			case HennaInfo hens -> hennaInfo(hens, buffer);
			case QuestList quests -> questList(quests, buffer);
			case EtcStatusUpdate status -> etcStatus(status, buffer);
			case ExStorageMaxCount storage -> storage(storage, buffer);
			case FriendAddRequest request ->
			{
				buffer.writeByte(0x83); buffer.writeByte(0); // Normal friend invitation, not a block/mentor request.
				buffer.writeString((String)value(request, "_requestorName"));
			}
			case FriendList friends -> friends(friends, buffer);
			case L2Friend friend ->
			{
				final int id = intValue(friend, "_objectId");
				final int online = intValue(friend, "_isOnline");
				buffer.writeByte(0x76);
				buffer.writeInt(intValue(friend, "_action"));
				buffer.writeInt(id);
				buffer.writeString((String) value(friend, "_name"));
				buffer.writeInt(online);
				buffer.writeInt(online != 0 ? id : 0);
			}
			case FriendStatusPacket friend ->
			{
				final boolean online = boolValue(friend, "_online");
				buffer.writeByte(0x77);
				buffer.writeInt(online ? 1 : 0);
				buffer.writeString((String) value(friend, "_name"));
				if (!online)
				{
					buffer.writeInt(intValue(friend, "_objid"));
				}
			}
			case SendMacroList macros -> macroList(macros, buffer);
			case AbnormalStatusUpdate status -> abnormalStatus(status, client, buffer);
			case PartySmallWindowAll party -> partyAll(party, buffer);
			case PartySmallWindowAdd party ->
			{
				final Party group = (Party) value(party, "_party");
				buffer.writeByte(0x4F);
				buffer.writeInt(group.getLeaderObjectId());
				buffer.writeInt(group.getDistributionType().getId());
				partyMember((Player) value(party, "_member"), buffer, false);
			}
			case PartySmallWindowUpdate party -> partyUpdate((Player) value(party, "_member"), buffer);
			case ExAutoSoulShot shots ->
			{
				opcode(buffer, 0xFE0C);
				buffer.writeInt(intValue(shots, "_itemId"));
				buffer.writeInt(intValue(shots, "_type"));
				buffer.writeInt(P110AutoShots.category(intValue(shots, "_itemId")) - 1); // P110 wire slots are 0..3; the client adds one for UI slots.
			}
			case Die die -> die(die, client, buffer);
			default ->
			{
				return false;
			}
		}
		return true;
	}

	@SuppressWarnings("unchecked")
	private static void shortcutInit(ShortcutInit packet, WritableBuffer buffer) throws Exception
	{
		final Collection<Shortcut> shortcuts = (Collection<Shortcut>) value(packet, "_shortcuts");
		buffer.writeByte(0x45);
		buffer.writeInt(shortcuts.size());
		for (Shortcut shortcut : shortcuts)
		{
			shortcut(shortcut, buffer, false);
		}
	}

	private static void shortcut(Shortcut shortcut, WritableBuffer buffer, boolean register)
	{
		buffer.writeInt(shortcut.getType().ordinal()); // CT0 and P110 agree for NONE through RECIPE.
		buffer.writeInt(shortcut.getSlot() + (shortcut.getPage() * 12));
		buffer.writeInt(shortcut.getId());
		switch (shortcut.getType())
		{
			case ITEM ->
			{
				buffer.writeInt(1);
				buffer.writeInt(-1);
				buffer.writeBytes(new byte[5 * Integer.BYTES]); // Reuse times, augment option IDs, visual item.
			}
			case SKILL ->
			{
				buffer.writeShort(P110EnchantedSkillPackets.level(shortcut.getId(), shortcut.getLevel()));
				buffer.writeShort(P110EnchantedSkillPackets.sub(shortcut.getLevel()));
				buffer.writeInt(-1);
				buffer.writeByte(0);
				buffer.writeInt(1);
				if (register)
				{
					buffer.writeInt(0);
					buffer.writeInt(0);
				}
			}
			default -> buffer.writeInt(1);
		}
	}

	/** D count, then DDDD per reuse (id, level, reuse, remaining); Zaken has no sub level here, so the level is the base level. */
	private static void skillCoolTime(SkillCoolTime packet, GameClient client, WritableBuffer buffer) throws Exception
	{
		final ByteBuffer data = nativeData(packet, client);
		buffer.writeByte(0xC7);
		final int count = data.getInt();
		buffer.writeInt(count);
		for (int index = 0; index < count; index++)
		{
			final int id = data.getInt();
			buffer.writeInt(id);
			buffer.writeInt(P110EnchantedSkillPackets.level(id, data.getInt()));
			buffer.writeInt(data.getInt());
			buffer.writeInt(data.getInt());
		}
	}

	private static void skillList(SkillList packet, GameClient client, WritableBuffer buffer) throws Exception
	{
		final ByteBuffer data = nativeData(packet, client);
		final Set<Integer> enchantable = P110SkillEnchantPackets.enchantableSkills(client.getPlayer());
		buffer.writeByte(0x5F);
		final int count = data.getInt();
		buffer.writeInt(count);
		for (int index = 0; index < count; index++)
		{
			buffer.writeInt(data.getInt()); // Passive.
			final int level = data.getInt();
			final int id = data.getInt();
			buffer.writeShort(P110EnchantedSkillPackets.level(id, level));
			buffer.writeShort(P110EnchantedSkillPackets.sub(level));
			buffer.writeInt(id);
			buffer.writeInt(-1); // Classic sentinel for independent native skill reuse.
			buffer.writeByte(data.get());
			buffer.writeByte(enchantable.contains(id)); // CanEnchant: the Classic skill window shows its enchant button only for these.
		}
		buffer.writeInt(0); // Native SkillList does not carry last learned ID.
	}

	@SuppressWarnings("unchecked")
	private static void hennaInfo(HennaInfo packet, WritableBuffer buffer) throws Exception
	{
		final Player player = (Player) value(packet, "_player");
		final List<Henna> hennas = (List<Henna>) value(packet, "_hennas");
		buffer.writeByte(0xE5);
		buffer.writeShort(player.getHennaStatINT());
		buffer.writeShort(player.getHennaStatSTR());
		buffer.writeShort(player.getHennaStatCON());
		buffer.writeShort(player.getHennaStatMEN());
		buffer.writeShort(player.getHennaStatDEX());
		buffer.writeShort(player.getHennaStatWIT());
		buffer.writeShort(0);
		buffer.writeShort(0);
		buffer.writeInt(3 - player.getHennaEmptySlots());
		buffer.writeInt(hennas.size());
		for (Henna henna : hennas)
		{
			buffer.writeInt(henna.getDyeId());
			buffer.writeInt(1);
		}
		buffer.writeBytes(new byte[3 * Integer.BYTES]); // No premium dye slot in CT0.
	}

	@SuppressWarnings("unchecked")
	private static void questList(QuestList packet, WritableBuffer buffer) throws Exception
	{
		final Player player = (Player) value(packet, "_player");
		final List<QuestState> states = List.copyOf(((Map<String, QuestState>) value(player, "_quests")).values());
		final List<QuestState> active = states.stream()
			.filter(state -> (state.getQuest() != null) && (state.getQuest().getId() > 0) && (state.getQuest().getId() < 20000) && state.isStarted())
			.toList();
		buffer.writeByte(0x86);
		buffer.writeShort(active.size());
		for (QuestState state : active)
		{
			buffer.writeInt(state.getQuest().getId());
			final int flags = state.getInt("__compltdStateFlags");
			buffer.writeInt(flags != 0 ? flags : state.getCond());
		}
		final byte[] completed = new byte[128];
		for (QuestState state : states)
		{
			if (state.isCompleted() && (state.getQuest() != null))
			{
				final int id = state.getQuest().getId();
				if (((id > 0) && (id <= 255)) || ((id >= 10256) && (id <= 11023)))
				{
					completed[(id % 10000) / 8] |= (byte) (1 << (id % 8));
				}
			}
		}
		buffer.writeBytes(completed);
	}

	private static void etcStatus(EtcStatusUpdate packet, WritableBuffer buffer) throws Exception
	{
		final Player player = (Player) value(packet, "_player");
		final boolean chatDisabled = player.getMessageRefusal() || player.isChatBanned() || player.isSilenceMode();
		final int mask = (chatDisabled ? 1 : 0) | (player.isInsideZone(ZoneId.DANGER_AREA) ? 2 : 0) | (player.hasCharmOfCourage() ? 4 : 0);
		buffer.writeByte(0xF9);
		buffer.writeByte(player.getCharges());
		buffer.writeInt(player.getWeightPenalty());
		buffer.writeByte(player.getExpertiseWeaponPenalty());
		buffer.writeByte(player.getExpertiseArmorPenalty());
		buffer.writeByte(0); // P110 no longer uses this death penalty field.
		buffer.writeByte(0); // CT0 has no charged souls resource.
		buffer.writeByte(mask);
	}

	private static void storage(ExStorageMaxCount packet, WritableBuffer buffer) throws Exception
	{
		opcode(buffer, 0xFE2F);
		buffer.writeInt(intValue(packet, "_inventory"));
		buffer.writeInt(intValue(packet, "_warehouse"));
		buffer.writeInt(PlayerConfig.ALT_FREIGHT_SLOTS);
		buffer.writeInt(intValue(packet, "_privateSell"));
		buffer.writeInt(intValue(packet, "_privateBuy"));
		buffer.writeInt(intValue(packet, "_receipeD"));
		buffer.writeInt(intValue(packet, "_recipe"));
		buffer.writeInt(intValue(packet, "_inventoryExtraSlots"));
		buffer.writeInt(100); // Donor default quest inventory slots.
		buffer.writeInt(40);
		buffer.writeInt(40);
	}

	@SuppressWarnings("unchecked")
	private static void friends(FriendList packet, WritableBuffer buffer) throws Exception
	{
		final List<Object> friends = (List<Object>) value(packet, "_info");
		buffer.writeByte(0x58);
		buffer.writeInt(friends.size());
		for (Object friend : friends)
		{
			final int id = intValue(friend, "_objId");
			final boolean online = boolValue(friend, "_online");
			final Player player = online ? World.getInstance().getPlayer(id) : null;
			buffer.writeInt(id);
			buffer.writeString((String) value(friend, "_name"));
			buffer.writeInt(online);
			buffer.writeInt(online ? id : 0);
			buffer.writeInt(player == null ? 0 : player.getPlayerClass().getId());
			buffer.writeInt(player == null ? 0 : player.getLevel());
		}
	}

	private static void macroList(SendMacroList packet, WritableBuffer buffer) throws Exception
	{
		final Macro macro = (Macro) value(packet, "_macro");
		buffer.writeByte(0xE8);
		buffer.writeByte(1); // Native SendMacroList always resends the list.
		buffer.writeInt(0);
		buffer.writeByte(intValue(packet, "_count"));
		buffer.writeByte(macro != null);
		if (macro != null)
		{
			P110MacroPackets.writeMacro(macro, buffer);
		}
	}

	@SuppressWarnings("unchecked")
	private static void abnormalStatus(AbnormalStatusUpdate packet, GameClient client, WritableBuffer buffer) throws Exception
	{
		final List<BuffInfo> effects = ((List<BuffInfo>) value(packet, "_effects")).stream().filter(Objects::nonNull).filter(BuffInfo::isInUse).toList();
		// Interlude shows the death penalty in the status bar (EtcStatusUpdate), which P110 no longer has: Classic shows it as
		// a debuff, so the owner's death penalty (the passive skill 5076, no effect of its own) is added as a row without a timer.
		final Player player = client.getPlayer();
		final int deathPenalty = (player == null) ? 0 : player.getDeathPenaltyBuffLevel();
		buffer.writeByte(0x85);
		buffer.writeShort(effects.size() + ((deathPenalty > 0) ? 1 : 0));
		for (BuffInfo effect : effects)
		{
			buffRow(effect, buffer);
		}
		if (deathPenalty > 0)
		{
			buffer.writeInt(DEATH_PENALTY_SKILL);
			buffer.writeShort(deathPenalty);
			buffer.writeShort(0);
			buffer.writeInt(P110AbnormalTypes.clientId(AbnormalType.DEATH_PENALTY));
			buffer.writeShort(-1); // lasts until it is lifted
		}
	}

	/** Shared P110 active-effect row for personal and party buff lists. */
	static void buffRow(BuffInfo effect, WritableBuffer buffer)
	{
			final var skill = effect.getSkill();
			buffer.writeInt(skill.getDisplayId());
			buffer.writeShort(P110EnchantedSkillPackets.level(skill.getDisplayId(), skill.getDisplayLevel()));
			buffer.writeShort(P110EnchantedSkillPackets.sub(skill.getDisplayLevel()));
			buffer.writeInt(P110AbnormalTypes.clientId(skill.getAbnormalType()));
			final int time = skill.isToggle() ? -1 : effect.getTime();
			buffer.writeShort(Math.min(time, Short.MAX_VALUE));
			if (time >= Short.MAX_VALUE)
			{
				buffer.writeInt(time);
			}
	}

	private static void partyAll(PartySmallWindowAll packet, WritableBuffer buffer) throws Exception
	{
		final Party party = (Party) value(packet, "_party");
		final Player exclude = (Player) value(packet, "_exclude");
		final List<Player> members = party.getMembers().stream().filter(member -> (member != null) && (member != exclude)).toList();
		buffer.writeByte(0x4E);
		buffer.writeInt(party.getLeaderObjectId());
		buffer.writeByte(party.getDistributionType().getId());
		buffer.writeByte(members.size());
		for (Player member : members)
		{
			partyMember(member, buffer, true);
			final Summon summon = member.getSummon();
			buffer.writeInt(summon == null ? 0 : 1);
			if (summon != null)
			{
				buffer.writeInt(summon.getObjectId());
				buffer.writeInt(summon.getId() + 1000000);
				buffer.writeByte(summon.getSummonType());
				buffer.writeString(summon.getName());
				buffer.writeInt((int) summon.getCurrentHp());
				buffer.writeInt(summon.getMaxHp());
				buffer.writeInt((int) summon.getCurrentMp());
				buffer.writeInt(summon.getMaxMp());
				buffer.writeByte(summon.getLevel());
			}
		}
	}

	private static void partyMember(Player member, WritableBuffer buffer, boolean all)
	{
		buffer.writeInt(member.getObjectId());
		buffer.writeString(member.getName());
		partyVitals(member, buffer);
		buffer.writeInt(member.getVitalityPoints());
		buffer.writeByte(member.getLevel());
		buffer.writeShort(member.getPlayerClass().getId());
		buffer.writeByte(all);
		buffer.writeShort(member.getRace().ordinal());
	}

	private static void partyUpdate(Player member, WritableBuffer buffer)
	{
		buffer.writeByte(0x52);
		buffer.writeInt(member.getObjectId());
		buffer.writeShort(0x3FF); // The native update sends all state fields.
		partyVitals(member, buffer);
		buffer.writeByte(member.getLevel());
		buffer.writeShort(member.getPlayerClass().getId());
		buffer.writeByte(0);
		buffer.writeInt(member.getVitalityPoints());
	}

	private static void partyVitals(Player member, WritableBuffer buffer)
	{
		buffer.writeInt((int) member.getCurrentCp());
		buffer.writeInt(member.getMaxCp());
		buffer.writeInt((int) member.getCurrentHp());
		buffer.writeInt(member.getMaxHp());
		buffer.writeInt((int) member.getCurrentMp());
		buffer.writeInt(member.getMaxMp());
	}

	private static void die(Die packet, GameClient client, WritableBuffer buffer) throws Exception
	{
		final ByteBuffer data = nativeData(packet, client);
		buffer.writeByte(0x00);
		append(buffer, data, 7 * Integer.BYTES); // Village, clan hall, castle, outpost, sweepable, feather.
		buffer.writeInt(0); // No fortress destination in Interlude.
		buffer.writeInt(0); // No feather disable timer.
		buffer.writeInt(0); // No Adventurer's Song.
		buffer.writeByte(false);
		buffer.writeInt(false);
		buffer.writeInt(0);
	}
}
