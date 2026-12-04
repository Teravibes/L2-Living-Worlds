package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HexFormat;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.serverpackets.*;

import static org.l2jmobius.gameserver.network.InterludeWireFixtures.wire;
import static org.l2jmobius.gameserver.network.P110Nov30Test.Recorder;

/** Screen effects, shared-group cooldown and fishing as seen by others reach Classic in its layout. */
public final class P110EffectTest
{
    private static int checks;

    private static void verify(boolean ok, String why)
    {
        checks++;
        if (!ok)
        {
            throw new AssertionError(why);
        }
    }

    private static String hex(Object... parts)
    {
        final ByteBuffer b = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN);
        for (Object part : parts)
        {
            if (part instanceof Byte v) b.put(v);
            else if (part instanceof Short v) b.putShort(v);
            else b.putInt((Integer) part);
        }
        return HexFormat.of().formatHex(Arrays.copyOf(b.array(), b.position()));
    }

    /** Sends through the real Classic GameClient and returns the single frame body (no length header), or null if nothing was written. */
    private static String classic(Recorder c, ServerPacket packet)
    {
        c.clear();
        c.sendPacket(packet);
        verify(!c.closed && c.errors.isEmpty(), "Classic session failed on " + packet.getClass().getSimpleName() + " " + c.errors);
        if (c.frames.isEmpty())
        {
            return null;
        }
        verify(c.frames.size() == 1, "duplicate frames for " + packet.getClass().getSimpleName());
        final byte[] f = c.frames.getFirst();
        return HexFormat.of().formatHex(f, 2, f.length);
    }

    private static void both(Recorder c, ServerPacket packet, String classic, String interlude) throws Exception
    {
        final String actual = classic(c, packet);
        verify(classic.equals(actual), packet.getClass().getSimpleName() + " Classic expected " + classic + " got " + actual);
        final byte[] f = wire(packet, InterludeWireFixtures.client(), false);
        final String inter = HexFormat.of().formatHex(f, 2, f.length);
        verify(interlude.equals(inter), packet.getClass().getSimpleName() + " Interlude expected " + interlude + " got " + inter);
    }

    public static void main(String[] args) throws Exception
    {
        final var factory = Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");
        factory.setAccessible(true);
        final var p = (Player) factory.invoke(null);
        p.getStatus().disableRegeneration();
        final var c = new Recorder(p);
        final int id = p.getObjectId();
        final byte B0 = 0, B1 = 1, B2 = 2;

        both(c, new Earthquake(1, -2, 3, 4, 5), hex((byte) 0xd3, 1, -2, 3, 4, 5, 0), hex((byte) 0xc4, 1, -2, 3, 4, 5, 0));

        // All three native constructors end in the same field set; the 11-argument one passes (range, duration) to the 12-argument one in swapped order, exactly like Zaken, so its duration field is the range argument (5); the talker one likewise ends with duration 0.
        both(c, new SpecialCamera(p, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10), hex((byte) 0xd6, id, 1, 2, 3, 4, 5, 7, 8, 9, 10, 0), hex((byte) 0xc7, id, 1, 2, 3, 4, 5, 7, 8, 9, 10, 0));
        both(c, new SpecialCamera(p, p, 1, 2, 3, 4, 5, 6, 7, 8, 9), hex((byte) 0xd6, id, 1, 2, 3, 4, 0, 6, 7, 8, 9, 0), hex((byte) 0xc7, id, 1, 2, 3, 4, 0, 6, 7, 8, 9, 0));
        both(c, new SpecialCamera(p, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11), hex((byte) 0xd6, id, 1, 2, 3, 4, 6, 7, 8, 9, 10, 11), hex((byte) 0xc7, id, 1, 2, 3, 4, 6, 7, 8, 9, 10, 11));

        both(c, new ExUseSharedGroupItem(1539, 7, 5000L, 30000), hex((byte) 0xfe, (short) 0x4b, 1539, 7, 5, 30), hex((byte) 0xfe, (short) 0x49, 1539, 7, 5, 30));

        both(c, new ExFishingStart(p, 3, 10, 20, 30, false), hex((byte) 0xfe, (short) 0x1e, id, (byte) -1, 10, 20, 30, B1), hex((byte) 0xfe, (short) 0x13, id, 3, 10, 20, 30, B0, B0));
        both(c, new ExFishingStart(p, -1, 10, 20, 30, true), hex((byte) 0xfe, (short) 0x1e, id, (byte) -1, 10, 20, 30, B1), hex((byte) 0xfe, (short) 0x13, id, -1, 10, 20, 30, B1, B0));
        both(c, new ExFishingEnd(true, p), hex((byte) 0xfe, (short) 0x1f, id, B1), hex((byte) 0xfe, (short) 0x14, id, B1));
        both(c, new ExFishingEnd(false, p), hex((byte) 0xfe, (short) 0x1f, id, B0), hex((byte) 0xfe, (short) 0x14, id, B0));

        // The Interlude minigame has no Classic packet: skipped without a frame, a disconnect or an error.
        verify(classic(c, new ExFishingStartCombat(p, 1, 2, 3, 4, 5)) == null, "minigame start reached Classic");
        verify(classic(c, new ExFishingHpRegen(p, 1, 2, 3, 4, 5, 6, 7)) == null, "minigame regen reached Classic");
        // Interlude still serializes them.
        verify(wire(new ExFishingStartCombat(p, 1, 2, 3, 4, 5), InterludeWireFixtures.client(), false).length > 2, "Interlude minigame start");

        System.out.println("PASS P110EffectTest " + checks + " checks");
    }
}
