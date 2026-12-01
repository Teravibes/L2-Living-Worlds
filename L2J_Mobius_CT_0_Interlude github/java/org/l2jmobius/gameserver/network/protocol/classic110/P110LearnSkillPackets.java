package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.data.xml.SkillTreeData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.instance.Fisherman;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.RequestAcquireSkill;
import org.l2jmobius.gameserver.model.skill.enums.AcquireSkillType;
import org.l2jmobius.gameserver.model.skill.holders.SkillLearn;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.AcquireSkillDone;
import org.l2jmobius.gameserver.network.serverpackets.AcquireSkillInfo;
import org.l2jmobius.gameserver.network.serverpackets.AcquireSkillList;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;

/** NPC-authorized Interlude learning presented in the Classic trainer windows. */
public final class P110LearnSkillPackets
{
    private P110LearnSkillPackets() { }

    private static int classicType(AcquireSkillType type)
    {
        return type == AcquireSkillType.FISHING ? 10 : type.ordinal();
    }

    /** Keep native request authorization and reject unsupported sublevels/types before dispatch. */
    public static byte[] normalize(int opcode, byte[] body)
    {
        if ((opcode != 0x73) && (opcode != 0x7C)) return body;
        if (body.length != 12) throw new IllegalArgumentException("Invalid Classic learn-skill request size");
        final ByteBuffer input = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
        final int id = input.getInt();
        final int level = input.getInt();
        final int type = input.getInt();
        if ((id <= 0) || (level <= 0) || (level > 1000) || ((type != 0) && (type != 2) && (type != 10)))
            throw new IllegalArgumentException("Invalid Classic learn-skill identity or type");
        if (type != 10) return body;
        final byte[] nativeBody = body.clone();
        ByteBuffer.wrap(nativeBody).order(ByteOrder.LITTLE_ENDIAN).putInt(8, AcquireSkillType.FISHING.ordinal());
        return nativeBody;
    }

    /** Validate and consume the same native trainer offer under one player lock. */
    public static ClientPacket acquireRequest()
    {
        return new Acquisition();
    }

    private static final class Acquisition extends RequestAcquireSkill
    {
        @Override
        protected void runImpl()
        {
            final Player player = getPlayer();
            if (player == null) return;
            synchronized (player)
            {
                final Npc trainer = player.getLastFolkNPC();
                if ((trainer == null) || !trainer.isNpc() || (!trainer.canInteract(player) && !player.isGM())) return;
                final AcquireSkillType type = (AcquireSkillType) value(this, "_skillType");
                if ((type == AcquireSkillType.CLASS) || (type == AcquireSkillType.FISHING))
                {
                    final List<SkillLearn> offered;
                    if (type == AcquireSkillType.CLASS)
                    {
                        // Match Folk.showSkillList, including alternate learning classes and native module policy.
                        if (!trainer.getTemplate().canTeach(player.getLearningClass()) || trainer.getTemplate().getTeachInfo().isEmpty()) return;
                        offered = SkillTreeData.getInstance().getAvailableSkills(player, player.getLearningClass(), false, false);
                    }
                    else
                    {
                        // Native FishSkillList bypass and post-acquisition refresh belong to Fisherman.
                        if (!(trainer instanceof Fisherman)) return;
                        // Native fishing lists carry their own race and previous-level requirements.
                        offered = SkillTreeData.getInstance().getAvailableFishingSkills(player);
                    }
                    final int id = intValue(this, "_id");
                    final int level = intValue(this, "_level");
                    if (offered.stream().noneMatch(skill -> (skill.getSkillId() == id) && (skill.getSkillLevel() == level))) return;
                }
                // Native PLEDGE already validates leader/current offer. All types share the mutation lock.
                super.runImpl();
            }
        }
    }

    static boolean write(ServerPacket packet, GameClient client, WritableBuffer buffer)
    {
        if (packet instanceof AcquireSkillList)
        {
            final AcquireSkillType type = (AcquireSkillType) value(packet, "_skillType");
            final List<?> rows = (List<?>) value(packet, "_skills");
            final Player player = client.getPlayer();
            // 0x90 is the automatic skill tab. FE:FA keeps the NPC trainer's list and learning type.
            buffer.writeByte(0xFE); buffer.writeShort(0xFA);
            buffer.writeShort(classicType(type)); buffer.writeShort(rows.size());
            for (Object row : rows)
            {
                final int id = intValue(row, "id");
                final int level = intValue(row, "nextLevel");
                final SkillLearn learn = player == null ? null : SkillTreeData.getInstance().getSkillLearn(type, id, level, player);
                buffer.writeInt(id); buffer.writeShort(level); buffer.writeShort(intValue(row, "maxLevel"));
                buffer.writeByte(learn == null ? 0 : learn.getGetLevel());
                buffer.writeLong(intValue(row, "spCost")); buffer.writeByte(intValue(row, "requirements"));
            }
            return true;
        }
        if (packet instanceof AcquireSkillInfo)
        {
            final List<?> rows = (List<?>) value(packet, "_reqs");
            buffer.writeByte(0x91); buffer.writeInt(intValue(packet, "_id")); buffer.writeInt(intValue(packet, "_level"));
            buffer.writeLong(intValue(packet, "_spCost")); buffer.writeInt(classicType((AcquireSkillType) value(packet, "_type")));
            buffer.writeInt(rows.size());
            for (Object row : rows)
            {
                buffer.writeInt(intValue(row, "type")); buffer.writeInt(intValue(row, "itemId"));
                buffer.writeLong(longValue(row, "count")); buffer.writeInt(intValue(row, "unk"));
            }
            return true;
        }
        if (packet instanceof AcquireSkillDone)
        {
            buffer.writeByte(0x94);
            return true;
        }
        return false;
    }
}



