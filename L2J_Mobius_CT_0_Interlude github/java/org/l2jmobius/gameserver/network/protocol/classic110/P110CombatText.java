package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.Collection;
import java.util.function.Predicate;

import org.l2jmobius.gameserver.fermata.targetframe.TargetFrames;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.serverpackets.StatusUpdate;

/** Combat origin captured when a status packet is created, before asynchronous serialization. */
public final class P110CombatText
{
    public record Change(int targetId, int sourceId, int type) { }
    private static final Change NONE = new Change(0, 0, 0);
    private static final ThreadLocal<Change> CURRENT = new ThreadLocal<>();
    private P110CombatText() { }

    public static Scope enter(int targetId, int sourceId, boolean damageOverTime)
    {
        Change previous = CURRENT.get();
        CURRENT.set(new Change(targetId, sourceId, damageOverTime ? 6 : 2));
        return new Scope(previous);
    }

    public static Change capture(int targetId)
    {
        Change change = CURRENT.get();
        return change != null && change.targetId() == targetId && change.sourceId() != 0 ? change : NONE;
    }

    public static boolean isClassic(Creature viewer)
    {
        Player player = viewer == null ? null : viewer.asPlayer();
        return player != null && player.getClient() != null && player.getClient().getProtocolProfile() == ProtocolProfile.CLASSIC_110;
    }

    /** Who gets a combat packet beyond the status listeners: the viewer, once, if eligible and not the target or a listener. */
    static <T> T extraViewer(T viewer, T target, Collection<? extends T> listeners, Predicate<T> eligible)
    {
        return viewer != null && viewer != target && !listeners.contains(viewer) && eligible.test(viewer) ? viewer : null;
    }

    /** Sends a damage update to the Classic attacker (or its owner, for a summon) when it is not already a listener, so untargeted AoE/DoT hits show numbers. */
    public static void sendToSource(Creature target, StatusUpdate packet)
    {
        final int sourceId = capture(target.getObjectId()).sourceId();
        if (sourceId == 0) return;
        final WorldObject source = World.getInstance().findObject(sourceId);
        final Creature viewer = source instanceof Summon summon ? summon.getOwner() : source instanceof Player player ? player : null;
        final Creature extra = extraViewer(viewer, target, target.getStatus().getStatusListener(), v -> isClassic(v) && !TargetFrames.replacesTargetStatus(v, target));
        if (extra != null) extra.sendPacket(packet);
    }

    /** Player's ordinary status task runs later; enqueue committed HP now while its source is known. */
    public static void playerStatusChanged(Player player)
    {
        if (capture(player.getObjectId()).sourceId() == 0) return;
        StatusUpdate packet = new StatusUpdate(player);
        packet.addAttribute(StatusUpdate.MAX_HP, player.getMaxHp());
        packet.addAttribute(StatusUpdate.CUR_HP, (int) player.getCurrentHp());
        if (isClassic(player)) player.sendPacket(packet);
        for (Creature viewer : player.getStatus().getStatusListener())
        {
            if (viewer != player && isClassic(viewer)) viewer.sendPacket(packet);
        }
        sendToSource(player, packet);
    }

    public static final class Scope implements AutoCloseable
    {
        private final Change previous;
        private boolean closed;
        private Scope(Change previous) { this.previous = previous; }
        @Override
        public void close()
        {
            if (!closed)
            {
                closed = true;
                if (previous == null) CURRENT.remove();
                else CURRENT.set(previous);
            }
        }
    }
}
