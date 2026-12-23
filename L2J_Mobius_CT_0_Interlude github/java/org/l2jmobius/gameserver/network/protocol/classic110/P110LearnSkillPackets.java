package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.data.xml.SkillTreeData;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.instance.Fisherman;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.RequestAcquireSkill;
import org.l2jmobius.gameserver.network.clientpackets.RequestAcquireSkillInfo;
import org.l2jmobius.gameserver.model.skill.enums.AcquireSkillType;
import org.l2jmobius.gameserver.model.skill.holders.SkillLearn;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.serverpackets.AcquireSkillDone;
import org.l2jmobius.gameserver.network.serverpackets.AcquireSkillInfo;
import org.l2jmobius.gameserver.network.serverpackets.AcquireSkillList;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;

/** NPC-authorized Interlude learning presented in the Classic trainer windows. */
public final class P110LearnSkillPackets
{
    private static final Logger LOGGER = Logger.getLogger(P110LearnSkillPackets.class.getName());

    private P110LearnSkillPackets() { }

    /** Optional module hook for trainerless Classic class learning; {id, level}, true when learned. Null = off. */
    private static volatile BiPredicate<Player, int[]> _skillWindowLearn;

    /** Registers (or with null removes) the module that learns class skills requested from the Classic Alt+K window. */
    public static void setSkillWindowLearning(BiPredicate<Player, int[]> learn)
    {
        _skillWindowLearn = learn;
    }

    /** True for a player who learns class skills from the skill window without a trainer. Null = off; when set it replaces the hook above. */
    private static volatile Predicate<Player> _learnAnywhere;

    public static void setLearnAnywhere(Predicate<Player> anywhere)
    {
        _learnAnywhere = anywhere;
    }

    private static boolean learnsAnywhere(Predicate<Player> anywhere, Player player)
    {
        try
        {
            return anywhere.test(player);
        }
        catch (RuntimeException e)
        {
            LOGGER.log(Level.WARNING, "Learn anywhere check failed for " + player, e);
            return false;
        }
    }

    /** Whether this player's skill window offers learning. */
    private static boolean windowLearning(Player player)
    {
        final Predicate<Player> anywhere = _learnAnywhere;
        return (anywhere != null) ? learnsAnywhere(anywhere, player) : (_skillWindowLearn != null);
    }

    /** Rows of the Classic skill window: learnable now plus the next class skills (Zaken getNextAvailableSkills). */
    private static List<SkillLearn> windowRows(Player player)
    {
        final List<SkillLearn> rows = new ArrayList<>();
        // Zaken sends an empty list while the player is changing class.
        if (player.isChangingClass()) return rows;
        final PlayerClass learningClass = player.getLearningClass();
        final SkillTreeData trees = SkillTreeData.getInstance();
        rows.addAll(trees.getAvailableSkills(player, learningClass, false, false));
        final var tree = trees.getCompleteClassSkillTree(learningClass);
        final int minLevelForNewSkill = trees.getMinLevelForNewSkill(player, tree);
        if (minLevelForNewSkill > 0)
        {
            for (SkillLearn skill : tree.values())
            {
                // shortcut: no removed-skill rows, Interlude skill trees define none, upgrade if they ever do.
                if ((skill.getGetLevel() > PlayerConfig.PLAYER_MAXIMUM_LEVEL) || !skill.isLearnedByNpc() || (minLevelForNewSkill > skill.getGetLevel())) continue;
                final int known = player.getSkillLevel(skill.getSkillId());
                if ((known > 0) ? (known == (skill.getSkillLevel() - 1)) : (skill.getSkillLevel() == 1)) rows.add(skill);
            }
        }
        return rows;
    }

    private static SkillLearn windowRow(Player player, int id, int level)
    {
        for (SkillLearn row : windowRows(player))
            if ((row.getSkillId() == id) && (row.getSkillLevel() == level)) return row;
        return null;
    }

    private static boolean classic(Player player)
    {
        final GameClient client = player.getClient();
        return (client != null) && (client.getProtocolProfile() == ProtocolProfile.CLASSIC_110);
    }

    /** Called after every skill list send: gives Classic clients the Alt+K Learn tab list while a module is registered. */
    public static void skillListSent(Player player)
    {
        if (((_skillWindowLearn == null) && (_learnAnywhere == null)) || !classic(player) || !windowLearning(player)) return;
        player.sendPacket(new WindowList(player, windowRows(player)));
    }

    private static final class WindowList extends P110ServerPacket
    {
        private final Player _player;
        private final List<SkillLearn> _rows;

        private WindowList(Player player, List<SkillLearn> rows)
        {
            _player = player;
            _rows = rows;
        }

        @Override
        public void writeImpl(GameClient client, WritableBuffer buffer)
        {
            buffer.writeByte(0x90);
            buffer.writeShort(_rows.size());
            for (SkillLearn skill : _rows)
            {
                buffer.writeInt(skill.getSkillId());
                buffer.writeShort(skill.getSkillLevel());
                buffer.writeLong(skill.getCalculatedLevelUpSp(_player.getPlayerClass(), _player.getLearningClass()));
                buffer.writeByte(skill.getGetLevel());
                buffer.writeByte(0); // Dual class level.
                buffer.writeByte(skill.getRequiredItems().size());
                for (ItemHolder item : skill.getRequiredItems())
                {
                    buffer.writeInt(item.getId());
                    buffer.writeLong(item.getCount());
                }
                buffer.writeByte(0); // Removed skills.
            }
        }
    }

    private static final class ClassInfo extends P110ServerPacket
    {
        private final Player _player;
        private final SkillLearn _skill;

        private ClassInfo(Player player, SkillLearn skill)
        {
            _player = player;
            _skill = skill;
        }

        @Override
        public void writeImpl(GameClient client, WritableBuffer buffer)
        {
            buffer.writeByte(0xFE); buffer.writeShort(0xFC);
            buffer.writeInt(_skill.getSkillId());
            buffer.writeInt(_skill.getSkillLevel());
            buffer.writeLong(_skill.getCalculatedLevelUpSp(_player.getPlayerClass(), _player.getLearningClass()));
            buffer.writeShort(_skill.getGetLevel());
            buffer.writeShort(0); // Dual class level.
            buffer.writeInt(_skill.getRequiredItems().size());
            for (ItemHolder item : _skill.getRequiredItems())
            {
                buffer.writeInt(item.getId());
                buffer.writeLong(item.getCount());
            }
            buffer.writeInt(0); // Removed skills.
        }
    }

    /** Classic answers class skill info with FE:FC and no trainer while a module handles window learning. */
    public static ClientPacket acquireInfoRequest()
    {
        return new ClassInfoRequest();
    }

    private static final class ClassInfoRequest extends RequestAcquireSkillInfo
    {
        @Override
        protected void runImpl()
        {
            final Player player = getPlayer();
            if ((player == null) || (value(this, "_skillType") != AcquireSkillType.CLASS) || !windowLearning(player))
            {
                super.runImpl();
                return;
            }
            final SkillLearn row = windowRow(player, intValue(this, "_id"), intValue(this, "_level"));
            if (row != null) player.sendPacket(new ClassInfo(player, row));
        }
    }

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
                final AcquireSkillType type = (AcquireSkillType) value(this, "_skillType");
                if ((trainer == null) || !trainer.isNpc() || (!trainer.canInteract(player) && !player.isGM()))
                {
                    if (type == AcquireSkillType.CLASS) learnWithoutTrainer(player);
                    return;
                }
                if ((type == AcquireSkillType.CLASS) || (type == AcquireSkillType.FISHING))
                {
                    final List<SkillLearn> offered;
                    if (type == AcquireSkillType.CLASS)
                    {
                        // Match Folk.showSkillList, including alternate learning classes and native module policy.
                        if (!trainer.getTemplate().canTeach(player.getLearningClass()) || trainer.getTemplate().getTeachInfo().isEmpty())
                        {
                            // Any Folk counts as last NPC (merchants too): this one cannot teach, so the Alt+K window request goes to the hook.
                            learnWithoutTrainer(player);
                            return;
                        }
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

        /** A class skill asked for with no trainer able to teach it; the caller holds the player lock. */
        private void learnWithoutTrainer(Player player)
        {
            final int id = intValue(this, "_id");
            final int level = intValue(this, "_level");
            final Predicate<Player> anywhere = _learnAnywhere;
            if (anywhere == null)
            {
                final BiPredicate<Player, int[]> window = _skillWindowLearn;
                if (window != null) window.test(player, new int[]{id, level});
                return;
            }
            if (!learnsAnywhere(anywhere, player)) return;
            if (player.isAlikeDead() || player.isJailed() || player.isInStoreMode() || (player.getActiveTradeList() != null))
            {
                player.sendMessage("You cannot learn skills while dead, jailed, in a private store or trading.");
                return;
            }
            if (SkillTreeData.getInstance().getAvailableSkills(player, player.getLearningClass(), false, false).stream().noneMatch(skill -> (skill.getSkillId() == id) && (skill.getSkillLevel() == level))) return;
            runWithoutTrainer(player);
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



