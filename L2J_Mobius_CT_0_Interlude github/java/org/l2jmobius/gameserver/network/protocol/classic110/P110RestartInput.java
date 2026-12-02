package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Translates Classic death-window choices without changing native revival eligibility. */
public final class P110RestartInput
{
    private P110RestartInput()
    {
    }

    /** Returns the native body, or null for a Classic choice with no supported native destination. */
    public static byte[] request(byte[] body)
    {
        if (body.length != Integer.BYTES)
        {
            throw new IllegalArgumentException("Invalid Classic restart-point length");
        }
        final int requested = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).getInt();
        final int nativePoint = switch (requested)
        {
            case 0, 1, 2, 27 -> requested;
            case 4 -> 3; // Classic siege HQ.
            case 5 -> 4; // Classic fixed revival / Use Feather.
            default -> -1; // Fortress, agathion, later choices and invalid values.
        };
        if (nativePoint < 0)
        {
            return null;
        }
        return ByteBuffer.allocate(Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN).putInt(nativePoint).array();
    }
}
