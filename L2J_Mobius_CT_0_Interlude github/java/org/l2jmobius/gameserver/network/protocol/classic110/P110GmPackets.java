package org.l2jmobius.gameserver.network.protocol.classic110;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;
import java.nio.*;
import java.util.*;
import org.l2jmobius.commons.network.*;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.clan.*;
import org.l2jmobius.gameserver.model.item.Henna;
import org.l2jmobius.gameserver.model.item.holders.ItemInfo;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Read-only Classic GM inspections; native RequestGMCommand retains authorization. */
final class P110GmPackets
{
    private P110GmPackets() { }

    static byte[] request(byte[] body)
    {
        final var input = ReadableBuffer.of(ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN));
        final String name = P110LobbyInput.readString(input);
        if (name.isEmpty() || name.length() > 32 || (input.remaining() != 4 && input.remaining() != 8))
            throw new IllegalArgumentException("Invalid GM inspection fields");
        final int command = input.readInt();
        if (command < 1 || command > 6) throw new IllegalArgumentException("Invalid GM inspection command");
        // Some Classic builds append an unused D field; native CT0 consumes only S,D.
        final byte[] text = (name + '\0').getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
        return ByteBuffer.allocate(text.length + 4).order(ByteOrder.LITTLE_ENDIAN).put(text).putInt(command).array();
    }

    @SuppressWarnings("unchecked")
    static boolean write(ServerPacket packet, GameClient client, WritableBuffer b) throws Exception
    {
        if (packet instanceof GMViewCharacterInfo) { character((Player)value(packet,"_player"), b); return true; }
        if (packet instanceof GMViewItemList)
        {
            final List<Item> items = List.copyOf((Collection<Item>)value(packet,"_items"));
            b.writeByte(0x9A); b.writeString((String)value(packet,"_playerName"));
            b.writeInt(intValue(packet,"_limit")); b.writeShort(1); b.writeShort(items.size());
            for (Item item : items) P110ItemPackets.writeItem(new ItemInfo(item),b);
            return true;
        }
        if (packet instanceof GMViewWarehouseWithdrawList)
        {
            final List<Item> items = List.copyOf((Collection<Item>)value(packet,"_items"));
            b.writeByte(0x9B); b.writeString((String)value(packet,"_playerName"));
            b.writeLong(intValue(packet,"_money")); b.writeShort(items.size());
            for (Item item : items) { P110ItemPackets.writeItem(new ItemInfo(item),b); b.writeInt(item.getObjectId()); }
            return true;
        }
        if (packet instanceof GMViewSkillInfo)
        {
            final Player p = (Player)value(packet,"_player");
            final List<Skill> skills = List.copyOf((Collection<Skill>)value(packet,"_skills"));
            b.writeByte(0x97); b.writeString(p.getName()); b.writeInt(skills.size());
            for (Skill skill : skills)
            {
                b.writeInt(skill.isPassive()); b.writeShort(P110EnchantedSkillPackets.level(skill.getDisplayId(), skill.getDisplayLevel())); b.writeShort(P110EnchantedSkillPackets.sub(skill.getDisplayLevel()));
                b.writeInt(skill.getDisplayId()); b.writeInt(-1);
                b.writeByte(p.getClan()!=null && p.getClan().getReputationScore()<0 && skill.isClanSkill());
                b.writeByte(false); // Inspection only; Classic skill-enchant actions need their own handler.
            }
            return true;
        }
        if (packet instanceof GmViewQuestInfo)
        {
            final Player p = (Player)value(packet,"_player"); final var quests = List.copyOf(p.getAllActiveQuests());
            b.writeByte(0x99); b.writeString(p.getName()); b.writeShort(quests.size());
            for (var quest : quests) { var state=p.getQuestState(quest.getName()); b.writeInt(quest.getId()); b.writeInt(state==null?0:state.getCond()); }
            b.writeShort(0); return true;
        }
        if (packet instanceof GMHennaInfo)
        {
            final Player p = (Player)value(packet,"_player"); final List<Henna> hennas=List.copyOf((List<Henna>)value(packet,"_hennas"));
            b.writeByte(0xF0);
            for(int stat:new int[]{p.getHennaStatINT(),p.getHennaStatSTR(),p.getHennaStatCON(),p.getHennaStatMEN(),p.getHennaStatDEX(),p.getHennaStatWIT(),0,0}) b.writeShort(stat);
            b.writeInt(3); b.writeInt(hennas.size()); for(Henna h:hennas){b.writeInt(h.getDyeId());b.writeInt(1);}
            b.writeInt(0); b.writeInt(0); b.writeInt(0); return true;
        }
        if (packet instanceof GMViewPledgeInfo)
        {
            final Player p = (Player)value(packet,"_player"); final Clan c=(Clan)value(packet,"_clan");
            final List<ClanMember> members = c.getMembers().stream().filter(Objects::nonNull).toList();
            b.writeByte(0x96); b.writeInt(0); b.writeString(p.getName()); b.writeInt(c.getId()); b.writeInt(0);
            b.writeString(c.getName()); b.writeString(c.getLeaderName()); b.writeInt(c.getCrestId()); b.writeInt(c.getLevel());
            b.writeInt(c.getCastleId()); b.writeInt(c.getHideoutId()); b.writeInt(0); b.writeInt(c.getRank()); b.writeInt(c.getReputationScore());
            b.writeInt(0); b.writeInt(0); b.writeInt(0); b.writeInt(c.getAllyId()); b.writeString(c.getAllyName()); b.writeInt(c.getAllyCrestId());
            b.writeInt(c.isAtWar()); b.writeInt(0); b.writeInt(members.size());
            for(ClanMember m:members){b.writeString(m.getName());b.writeInt(m.getLevel());b.writeInt(m.getClassId());b.writeInt(m.getSex());b.writeInt(m.getRaceOrdinal());b.writeByte(m.isOnline());b.writeInt(m.getSponsor()!=0);b.writeInt(0);}
            return true;
        }
        return false;
    }

    private static final int[] SLOTS = {0,2,1,3,5,4,6,7,8,9,10,11,12,13,7,15,16,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1};
    private static int[] getPaperdollOrder() { return SLOTS; }
    private static void character(Player p, WritableBuffer b)
    {
        final double _moveMultiplier=p.getMovementSpeedMultiplier();
        final int _runSpd=(int)Math.round(p.getRunSpeed()/_moveMultiplier), _walkSpd=(int)Math.round(p.getWalkSpeed()/_moveMultiplier);
        final int _swimRunSpd=(int)Math.round(p.getSwimRunSpeed()/_moveMultiplier), _swimWalkSpd=(int)Math.round(p.getSwimWalkSpeed()/_moveMultiplier);
        final int _flyRunSpd=p.isFlying()?_runSpd:0, _flyWalkSpd=p.isFlying()?_walkSpd:0;
        b.writeByte(0x95);
		b.writeInt(p.getX());
		b.writeInt(p.getY());
		b.writeInt(p.getZ());
		b.writeInt(p.getHeading());
		b.writeInt(p.getObjectId());
		b.writeString(p.getName());
		b.writeInt(p.getRace().ordinal());
		final var appearance = p.getAppearance();
		b.writeInt(appearance.isFemale());
		b.writeInt(p.getPlayerClass().getId());
		b.writeInt(p.getLevel());
		b.writeLong(p.getExp());
		b.writeDouble((float) (p.getExp() - org.l2jmobius.gameserver.data.xml.ExperienceData.getInstance().getExpForLevel(p.getLevel())) / (org.l2jmobius.gameserver.data.xml.ExperienceData.getInstance().getExpForLevel(p.getLevel() + 1) - org.l2jmobius.gameserver.data.xml.ExperienceData.getInstance().getExpForLevel(p.getLevel()))); // High Five exp %
		b.writeInt(p.getSTR());
		b.writeInt(p.getDEX());
		b.writeInt(p.getCON());
		b.writeInt(p.getINT());
		b.writeInt(p.getWIT());
		b.writeInt(p.getMEN());
		b.writeInt(0); // LUC
		b.writeInt(0); // CHA
		b.writeInt(p.getMaxHp());
		b.writeInt((int) p.getCurrentHp());
		b.writeInt(p.getMaxMp());
		b.writeInt((int) p.getCurrentMp());
		b.writeLong(p.getSp());
		b.writeInt(p.getCurrentLoad());
		b.writeInt(p.getMaxLoad());
		b.writeInt(p.getPkKills());
		for (int slot : getPaperdollOrder())
		{
			b.writeInt(slot < 0 ? 0 : p.getInventory().getPaperdollObjectId(slot));
		}
		for (int slot : getPaperdollOrder())
		{
			b.writeInt(slot < 0 ? 0 : p.getInventory().getPaperdollItemId(slot));
		}
		for (int slot : getPaperdollOrder())
		{
			final var item = slot < 0 ? null : p.getInventory().getPaperdollItem(slot);
			final var augment = item == null ? null : item.getAugmentation();
			b.writeInt(augment != null ? (augment.getAugmentationId() & 0xffff) : 0); // Confirmed
			b.writeInt(augment != null ? (augment.getAugmentationId() >>> 16) : 0); // Confirmed
		}
		b.writeByte(0); // CT2.3
		b.writeByte(0); // CT2.3
		b.writeInt(0);
		b.writeShort(0);
		b.writeInt((int) p.getPAtk(null));
		b.writeInt((int) p.getPAtkSpd());
		b.writeInt((int) p.getPDef(null));
		b.writeInt(p.getEvasionRate(null));
		b.writeInt(p.getAccuracy());
		b.writeInt(p.getCriticalHit(null, null));
		b.writeInt((int) p.getMAtk(null, null));
		b.writeInt(p.getMAtkSpd());
		b.writeInt((int) p.getPAtkSpd());
		b.writeInt((int) p.getMDef(null, null));
		b.writeInt(0);
		b.writeInt(0);
		b.writeInt(0);
		b.writeInt(p.getPvpFlag()); // 0-non-pvp 1-pvp = violett name
		b.writeInt(p.getKarma());
		b.writeInt(_runSpd);
		b.writeInt(_walkSpd);
		b.writeInt(_swimRunSpd);
		b.writeInt(_swimWalkSpd);
		b.writeInt(_flyRunSpd);
		b.writeInt(_flyWalkSpd);
		b.writeInt(_flyRunSpd);
		b.writeInt(_flyWalkSpd);
		b.writeDouble(_moveMultiplier);
		b.writeDouble(p.getAttackSpeedMultiplier()); // 2.9); //
		b.writeDouble(p.getCollisionRadius()); // scale
		b.writeDouble(p.getCollisionHeight()); // y offset ??!? fem dwarf 4033
		b.writeInt(appearance.getHairStyle());
		b.writeInt(appearance.getHairColor());
		b.writeInt(appearance.getFace());
		b.writeInt(p.isGM()); // builder level
		b.writeString(p.getTitle());
		b.writeInt(p.getClanId()); // pledge id
		b.writeInt(p.getClanCrestId()); // pledge crest id
		b.writeInt(p.getAllyId()); // ally id
		b.writeByte(p.getClientMountType().ordinal()); // mount type
		b.writeByte(p.getPrivateStoreType().getId());
		b.writeByte(p.hasDwarvenCraft());
		b.writeInt(p.getPkKills());
		b.writeInt(p.getPvpKills());
		b.writeShort(p.getRecomLeft());
		b.writeShort(p.getRecomHave()); // Blue value for name (0 = white, 255 = pure blue)
		b.writeInt(p.getPlayerClass().getId());
		b.writeInt(0); // special effects? circles around player...
		b.writeInt(p.getMaxCp());
		b.writeInt((int) p.getCurrentCp());
		b.writeByte(p.isRunning()); // changes the Speed display on Status Window
		b.writeByte(321);
		b.writeInt(p.getPledgeClass()); // changes the text above CP on Status Window
		b.writeByte(p.isNoble());
		b.writeByte(p.isHero());
		b.writeInt(appearance.getNameColor());
		b.writeInt(appearance.getTitleColor());
		for (int i=0;i<8;i++) b.writeShort(0); // No Interlude elemental attributes.
		b.writeInt(0);
		b.writeInt(0);
		b.writeInt(0);
		b.writeInt(0);
    }
}
