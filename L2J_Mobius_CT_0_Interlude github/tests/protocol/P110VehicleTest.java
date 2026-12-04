package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.network.clientpackets.*;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110ClientPackets;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Classic boat packets and ride requests: exact bytes, malformed input rejected, Interlude frames unchanged. */
public final class P110VehicleTest
{
    private static int checks;
    private static final int PLAYER = 0x10203040, BOAT = 0x01020304;

    private static void check(boolean ok, String message)
    {
        checks++;
        if (!ok) throw new AssertionError(message);
    }

    /** Opcode then little-endian ints; doubles and strings are passed as raw bytes by the caller. */
    private static String hex(int opcode, int... ints)
    {
        final var b = ByteBuffer.allocate(1 + 4 * ints.length).order(ByteOrder.LITTLE_ENDIAN).put((byte) opcode);
        for (int i : ints) b.putInt(i);
        return HexFormat.of().formatHex(b.array());
    }

    /** Native (Interlude) frame is a 2-byte length then the Interlude opcode and body: proves it did not change. */
    private static void both(ServerPacket packet, int interludeOpcode, int classicOpcode, int... ints) throws Exception
    {
        P110GameplayWireTest.assertWire(packet, hex(classicOpcode, ints));
        final byte[] frame = wire(packet, client(), false);
        final String expected = HexFormat.of().formatHex(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort((short) (3 + 4 * ints.length)).array()) + hex(interludeOpcode, ints);
        check(HexFormat.of().formatHex(frame).equals(expected), "Interlude frame changed for " + packet.getClass().getSimpleName());
        final var classic = client();
        classic.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
        classic.setConnectionState(ConnectionState.ENTERING);
        final byte[] classicFrame = wire(packet, classic, false);
        check(!classic.isClassicProtocolRejected() && HexFormat.of().formatHex(classicFrame).endsWith(hex(classicOpcode, ints)), "Classic frame rejected or wrong " + packet.getClass().getSimpleName());
        checks++;
    }

    private static <T> T make(Class<T> type, Object... nameValue) throws Exception
    {
        final T packet = type.cast(allocate(type));
        for (int i = 0; i < nameValue.length; i += 2) field(packet, (String) nameValue[i], nameValue[i + 1]);
        return packet;
    }

    private static byte[] ints(int... values)
    {
        final var b = ByteBuffer.allocate(4 * values.length).order(ByteOrder.LITTLE_ENDIAN);
        for (int v : values) b.putInt(v);
        return b.array();
    }

    private static final class Recorder extends GameClient
    {
        boolean closed;
        Recorder() throws Exception
        {
            super(new ProtocolTestConnection());
            selectProtocolProfile(ProtocolProfile.CLASSIC_110);
            setProtocolOk(true);
            field(this, "_classicCryptReady", true);
            setConnectionState(ConnectionState.IN_GAME);
        }
        @Override public void closeNow() { closed = true; }
    }

    private static ClientPacket route(int opcode, byte[] body, boolean valid) throws Exception
    {
        final var c = new Recorder();
        final var raw = ByteBuffer.allocate(body.length + 1).order(ByteOrder.LITTLE_ENDIAN).put((byte) opcode).put(body).flip();
        final var input = ReadableBuffer.of(raw);
        final var request = P110ClientPackets.handle(input, c);
        if (request == null)
        {
            check(!valid && c.isClassicProtocolRejected(), "valid body refused for opcode " + opcode);
            return null;
        }
        request.init(c, input);
        final boolean decoded = ((ClientPacket) request).read();
        check(decoded == valid, "decode result for opcode " + opcode + " len " + body.length + " expected " + valid);
        if (!valid) check(c.isClassicProtocolRejected(), "malformed body not rejected, opcode " + opcode);
        return (ClientPacket) request;
    }

    private static void request(int opcode, Class<?> nativeType, String[] names, int... values) throws Exception
    {
        final ClientPacket request = route(opcode, ints(values), true);
        final Object nativePacket = P110Fields.value(request, "_nativePacket");
        check(nativeType.isInstance(nativePacket), "wrong native request for opcode " + opcode);
        for (int i = 0; i < names.length; i++)
        {
            if (names[i] != null) check(P110Fields.intValue(nativePacket, names[i]) == values[i], names[i] + " opcode " + opcode);
        }
        route(opcode, new byte[0], false);
        route(opcode, new byte[ints(values).length - 1], false);
        route(opcode, new byte[ints(values).length + 1], false);
        route(opcode, new byte[ints(values).length + 4], false);
    }

    public static void main(String[] args) throws Exception
    {
        both(make(VehicleInfo.class, "_objId", BOAT, "_x", -96622, "_y", 261660, "_z", -3610, "_heading", 49152), 0x59, 0x60, BOAT, -96622, 261660, -3610, 49152);
        both(make(VehicleDeparture.class, "_objId", BOAT, "_x", 1, "_y", -2, "_z", 3, "_moveSpeed", 280, "_rotationSpeed", 4000), 0x5A, 0x6C, BOAT, 280, 4000, 1, -2, 3);
        both(make(VehicleStarted.class, "_objectId", BOAT, "_state", 1), 0xC0, 0xC0, BOAT, 1);
        both(make(GetOnVehicle.class, "_objectId", PLAYER, "_boatObjId", BOAT, "_pos", new Location(10, -20, 30)), 0x5C, 0x6E, PLAYER, BOAT, 10, -20, 30);
        both(make(GetOffVehicle.class, "_objectId", PLAYER, "_boatObjId", BOAT, "_x", -7, "_y", 8, "_z", -9), 0x5D, 0x6F, PLAYER, BOAT, -7, 8, -9);
        both(make(MoveToLocationInVehicle.class, "_objectId", PLAYER, "_boatId", BOAT, "_destination", new Location(1, 2, 3), "_origin", new Location(4, 5, 6)), 0x71, 0x7E, PLAYER, BOAT, 1, 2, 3, 4, 5, 6);
        both(make(StopMoveInVehicle.class, "_objectId", PLAYER, "_boatId", BOAT, "_pos", new Location(-1, -2, -3), "_heading", 32768), 0x72, 0x7F, PLAYER, BOAT, -1, -2, -3, 32768);

        // ServerObjectInfo (Fairy Tree style, not attackable): D id, D display+1000000, S name, D attackable, DDD pos, D heading, 4 doubles, D hp, D maxHp, D type, D effects.
        final Npc npc = (Npc) allocate(Npc.class);
        field(npc, "_objectId", 0x0BADF00D);
        final var info = make(ServerObjectInfo.class, "_activeChar", npc, "_x", 100, "_y", -200, "_z", 300, "_heading", 5, "_displayId", 27185, "_isAttackable", false, "_collisionHeight", 24.5, "_collisionRadius", 9.0, "_name", "Tree");
        final var body = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN);
        body.putInt(0x0BADF00D).putInt(27185 + 1000000);
        for (char ch : "Tree".toCharArray()) body.putChar(ch);
        body.putChar((char) 0).putInt(0).putInt(100).putInt(-200).putInt(300).putInt(5).putDouble(1.0).putDouble(1.0).putDouble(9.0).putDouble(24.5).putInt(0).putInt(0).putInt(1).putInt(0);
        final String tail = HexFormat.of().formatHex(body.array(), 0, body.position());
        P110GameplayWireTest.assertWire(info, "92" + tail);
        final String interlude = HexFormat.of().formatHex(wire(info, client(), false));
        check(interlude.equals(HexFormat.of().formatHex(new byte[] {(byte) ((body.position() + 3) & 0xFF), (byte) ((body.position() + 3) >> 8)}) + "8c" + tail), "Interlude ServerObjectInfo frame changed");

        // Incoming Classic requests (Zaken 0x53, 0x54, 0x75, 0x76): same field layouts as the native requests.
        request(0x53, RequestGetOnVehicle.class, new String[] {"_boatId"}, BOAT, 10, 20, 30);
        request(0x54, RequestGetOffVehicle.class, new String[] {"_boatId", "_x", "_y", "_z"}, BOAT, 1, -2, 3);
        request(0x75, RequestMoveToLocationInVehicle.class, new String[] {"_boatId", "_targetX", "_targetY", "_targetZ", "_originX", "_originY", "_originZ"}, BOAT, 1, 2, 3, 4, 5, 6);
        request(0x76, CannotMoveAnymoreInVehicle.class, new String[] {"_boatId", "_x", "_y", "_z", "_heading"}, BOAT, 1, 2, 3, 4);

        System.out.println("PASS " + checks + " checks: 8 Classic boat/object frames with unchanged Interlude frames, 4 ride requests with malformed-input rejection");
    }
}
