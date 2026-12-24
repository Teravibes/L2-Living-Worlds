package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/** Full P110 UserInfo. Each CT0 UserInfo update contains the complete native player state. */
final class P110UserInfo
{
	private P110UserInfo() {}

	static void write(ServerPacket packet, Player p, WritableBuffer b) throws Exception
	{
		final var appearance = p.getAppearance();
		final String name = appearance.getVisibleName();
		final String title = p.isGM() && p.isInvisible() ? "[Invisible]" : p.getTitle();
		b.writeByte(0x32);
		b.writeInt(p.getObjectId());
		// Five-byte mask header plus all 23 donor block lengths, excluding variable UTF-16 data.
		b.writeInt(377 + 2 * (name.length() + title.length()));
		b.writeShort(23);
		b.writeBytes((byte) 0xff, (byte) 0xff, (byte) 0xfe);
		// RELATION
		b.writeInt(selfRelation(p));
		// BASIC_INFO
		b.writeShort(16 + name.length() * 2);
		b.writeSizedString(name);
		b.writeByte(p.isGM());
		b.writeByte(p.getRace().ordinal());
		b.writeByte(appearance.isFemale());
		b.writeInt(p.getBaseTemplate().getPlayerClass().getRootClass().getId());
		b.writeInt(p.getPlayerClass().getId());
		b.writeByte(p.getLevel());
		// BASE_STATS
		b.writeShort(18);
		b.writeShort(p.getSTR());
		b.writeShort(p.getDEX());
		b.writeShort(p.getCON());
		b.writeShort(p.getINT());
		b.writeShort(p.getWIT());
		b.writeShort(p.getMEN());
		b.writeShort(0x00);
		b.writeShort(0x00);
		// MAX_HPCPMP
		b.writeShort(14);
		b.writeInt(p.getMaxHp());
		b.writeInt(p.getMaxMp());
		b.writeInt(p.getMaxCp());
		// CURRENT_HPMPCP_EXP_SP
		b.writeShort(38);
		b.writeInt((int) Math.round(p.getCurrentHp()));
		b.writeInt((int) Math.round(p.getCurrentMp()));
		b.writeInt((int) Math.round(p.getCurrentCp()));
		b.writeLong(p.getSp());
		b.writeLong(p.getExp());
		b.writeDouble(experienceFraction(p));
		// ENCHANTLEVEL
		b.writeShort(4);
		b.writeByte(p.getEnchantEffect());
		b.writeByte(0);
		// APPAREANCE
		b.writeShort(15);
		b.writeInt(appearance.getHairStyle());
		b.writeInt(appearance.getHairColor());
		b.writeInt(appearance.getFace());
		b.writeByte(true);
		// STATUS
		b.writeShort(6);
		b.writeByte(p.getClientMountType().ordinal());
		b.writeByte(p.getPrivateStoreType().getId());
		b.writeByte(p.hasDwarvenCraft() || p.getSkillLevel(248) > 0);
		b.writeByte(0x00);
		// STATS
		b.writeShort(56);
		b.writeShort(p.getActiveWeaponItem() != null ? 40 : 20);
		b.writeInt((int) p.getPAtk(null));
		b.writeInt((int) p.getPAtkSpd());
		b.writeInt((int) p.getPDef(null));
		b.writeInt(p.getEvasionRate(null));
		b.writeInt(p.getAccuracy());
		b.writeInt(p.getCriticalHit(null, null));
		b.writeInt((int) p.getMAtk(null, null));
		b.writeInt(p.getMAtkSpd());
		b.writeInt((int) p.getPAtkSpd()); // Seems like atk speed - 1
		b.writeInt((int) p.calcStat(Stat.MAGIC_EVASION_RATE, 0, null, null)); // magic evasion bonus
		b.writeInt((int) p.getMDef(null, null));
		b.writeInt((int) p.calcStat(Stat.ACCURACY_MAGIC, 0, null, null)); // magic accuracy bonus
		b.writeInt(p.getMCriticalHit(null, null));
		// ELEMENTALS
		b.writeShort(14);
		b.writeShort(0x00);
		b.writeShort(0x00);
		b.writeShort(0x00);
		b.writeShort(0x00);
		b.writeShort(0x00);
		b.writeShort(0x00);
		// POSITION
		b.writeShort(18);
		b.writeInt(p.getX());
		b.writeInt(p.getY());
		b.writeInt(p.getZ());
		b.writeInt(p.getVehicle() != null ? p.getVehicle().getObjectId() : 0x00);
		// SPEED
		b.writeShort(18);
		P110ActorPackets.writeSpeed(packet, b, false);
		// MULTIPLIER
		b.writeShort(18);
		b.writeDouble(P110Fields.doubleValue(packet, "_moveMultiplier"));
		b.writeDouble(p.getAttackSpeedMultiplier());
		// COL_RADIUS_HEIGHT
		b.writeShort(18);
		b.writeDouble(p.getCollisionRadius());
		b.writeDouble(p.getCollisionHeight());
		// ATK_ELEMENTAL
		b.writeShort(5);
		b.writeByte(0x00);
		b.writeShort(0x00);
		// CLAN
		b.writeShort(32 + title.length() * 2);
		b.writeSizedString(title);
		b.writeShort(p.getPledgeType());
		b.writeInt(p.getClanId());
		b.writeInt(p.getClanCrestLargeId());
		b.writeInt(p.getClanCrestId());
		b.writeInt(p.getClanPrivileges().getMask());
		b.writeByte(p.isClanLeader());
		b.writeInt(p.getAllyId());
		b.writeInt(p.getAllyCrestId());
		b.writeByte(p.isInPartyMatchRoom());
		// SOCIAL
		b.writeShort(22);
		b.writeByte(p.getPvpFlag());
		b.writeInt(-p.getKarma()); // Reputation
		b.writeByte(p.isNoble());
		b.writeByte(P110ActorPackets.hero(p));
		b.writeByte(p.getPledgeClass());
		b.writeInt(p.getPkKills());
		b.writeInt(p.getPvpKills());
		b.writeShort(p.getRecomLeft());
		b.writeShort(p.getRecomHave());
		// VITA_FAME
		b.writeShort(15);
		b.writeInt(0);
		b.writeByte(0x00); // Vita Bonus
		b.writeInt(0);
		b.writeInt(0);
		// SLOTS
		b.writeShort(9);
		b.writeByte(p.getInventory().getTalismanSlots());
		b.writeByte(p.getInventory().getBroochJewelSlots());
		b.writeByte(p.getTeam().getId());
		b.writeByte(0x00); // (1 = Red, 2 = White, 3 = White Pink) dotted ring on the floor
		b.writeByte(0x00);
		b.writeByte(0x00);
		b.writeByte(0x00);
		// MOVEMENTS
		b.writeShort(4);
		b.writeByte(P110ActorPackets.movement(p));
		b.writeByte(p.isRunning());
		// COLOR
		b.writeShort(10);
		b.writeInt(appearance.getNameColor());
		b.writeInt(appearance.getTitleColor());
		// INVENTORY_LIMIT
		b.writeShort(9);
		b.writeShort(0x00);
		b.writeShort(0x00);
		b.writeShort(p.getInventoryLimit());
		b.writeByte(P110ActorPackets.cursedLevel(p));
		// TRUE_HERO
		b.writeShort(9);
		b.writeInt(0);
		b.writeShort(0);
		b.writeByte(0);
	}

	private static double experienceFraction(Player p)
	{
		final ExperienceData experience = ExperienceData.getInstance();
		final long start = experience.getExpForLevel(p.getLevel());
		final long next = experience.getExpForLevel(p.getLevel() + 1);
		return next > start ? (double) (p.getExp() - start) / (next - start) : 1;
	}

	private static int selfRelation(Player p)
	{
		final var party = p.getParty();
		int relation = party == null ? 0 : party.getLeader() == p ? 0x18 : 0x08;
		if (p.getClan() != null)
		{
			relation |= p.isClanLeader() ? 0x60 : 0x20;
		}
		if (p.getSiegeState() != 0)
		{
			relation |= 0x80;
		}
		return relation;
	}
}
