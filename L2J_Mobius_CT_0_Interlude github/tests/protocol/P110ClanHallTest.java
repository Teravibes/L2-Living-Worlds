package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Map;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.residences.AuctionableHall;
import org.l2jmobius.gameserver.model.residences.ClanHall;
import org.l2jmobius.gameserver.model.residences.ClanHall.ClanHallFunction;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.serverpackets.AgitDecoInfo;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/** The real clan-hall zone/NPC reply, without database-backed residence constructors or listeners. */
public final class P110ClanHallTest
{
    private static final int HALL_ID = 0x11223344;
    private static int checks;

    private static final class Hall extends AuctionableHall
    {
        private int grade;
        private Map<Integer, ClanHallFunction> functions;
        private Hall() { super(null); }
        @Override public int getId() { return HALL_ID; }
        @Override public int getGrade() { return grade; }
        @Override public ClanHallFunction getFunction(int type) { return functions.get(type); }
    }

    private static Hall hall(int grade) throws Exception
    {
        final var hall = (Hall) InterludeWireFixtures.allocate(Hall.class);
        hall.grade = grade;
        hall.functions = new HashMap<>();
        return hall;
    }

    private static void function(Hall hall, int type, int level) throws Exception
    {
        final var value = (ClanHallFunction) InterludeWireFixtures.allocate(ClanHallFunction.class);
        InterludeWireFixtures.field(value, "_level", level);
        hall.functions.put(type, value);
    }

    private static String body(int opcode, byte[] decorations)
    {
        final var b = ByteBuffer.allocate(17).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) opcode).putInt(HALL_ID).put(decorations);
        return HexFormat.of().formatHex(b.array());
    }

    private static void wire(Hall hall, byte[] decorations) throws Exception
    {
        P110GameplayWireTest.assertWire(new AgitDecoInfo(hall), body(0xFD, decorations));
        checks++;
    }

    public static void main(String[] args) throws Exception
    {
        wire(hall(0), new byte[12]);
        final int[] kinds = {ClanHall.FUNC_RESTORE_HP, ClanHall.FUNC_RESTORE_MP,
            ClanHall.FUNC_RESTORE_EXP, ClanHall.FUNC_TELEPORT, ClanHall.FUNC_DECO_CURTAINS,
            ClanHall.FUNC_ITEM_CREATE, ClanHall.FUNC_SUPPORT, ClanHall.FUNC_DECO_FRONTPLATEFORM};
        final int[][] positions = {{0}, {1,2}, {3}, {4}, {6}, {7,11}, {8,9}, {10}};
        final int[][] thresholds = {{220,25,25,2,2,3,2,2}, {160,25,30,2,2,3,4,2},
            {260,30,40,2,2,3,5,2}, {300,40,50,2,2,3,8,2}};
        for (int grade = 0; grade < 4; grade++)
        {
            for (int kind = 0; kind < kinds.length; kind++)
            {
                final int threshold = thresholds[grade][kind];
                final var levels = new LinkedHashSet<Integer>(Arrays.asList(0,1,threshold-1,threshold,threshold+1));
                for (int level : levels)
                {
                    final var hall = hall(grade);
                    function(hall, kinds[kind], level);
                    final byte[] expected = new byte[12];
                    for (int position : positions[kind]) expected[position] = (byte) (level == 0 ? 0 : level < threshold ? 1 : 2);
                    wire(hall, expected);
                }
            }
        }
        final var mixed = hall(3);
        final int[] levels = {299,40,49,2,1,3,7,2};
        for (int i = 0; i < kinds.length; i++) function(mixed, kinds[i], levels[i]);
        final byte[] flags = HexFormat.of().parseHex("010202010200010201010202");
        wire(mixed, flags);

        final var shared = new AgitDecoInfo(mixed);
        final var interlude = InterludeWireFixtures.client();
        final var classic = InterludeWireFixtures.client();
        classic.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
        classic.setConnectionState(ConnectionState.ENTERING);
        final byte[] before = InterludeWireFixtures.wire(shared, interlude, false);
        final String expectedNative = "1300" + body(0xF7, flags);
        if (!HexFormat.of().formatHex(before).equals(expectedNative)) throw new AssertionError("Native hall frame changed");
        for (int i = 0; i < 3; i++)
        {
            final byte[] encoded = InterludeWireFixtures.wire(shared, classic, false);
            if (!HexFormat.of().formatHex(encoded).equals("1300" + body(0xFD, flags)) || classic.isClassicProtocolRejected() || classic.closed)
                throw new AssertionError("World-entry clan-hall reply rejected or misframed");
        }
        if (!Arrays.equals(before, InterludeWireFixtures.wire(shared, interlude, false)))
            throw new AssertionError("Classic hall encoding changed the shared Interlude frame");

        final var unknownClient = InterludeWireFixtures.client();
        unknownClient.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
        unknownClient.setConnectionState(ConnectionState.ENTERING);
        final var unknown = new ServerPacket() {
            @Override public void writeImpl(GameClient client, WritableBuffer buffer) { buffer.writeByte(0); }
        };
        try {
            InterludeWireFixtures.wire(unknown, unknownClient, false);
            throw new AssertionError("Unknown packet bypassed the Classic codec boundary");
        } catch (IllegalArgumentException expected) {
            if (!unknownClient.isClassicProtocolRejected()) throw new AssertionError("Unknown packet did not reject the session");
        }
        System.out.println("PASS " + checks + " empty/populated clan-hall decoration and grade-boundary frames");
        System.out.println("PASS real ENTERING-state writer, repeated/mixed-client packets and unchanged Interlude frame");
        System.out.println("PASS unrelated unknown packets retain strict codec rejection");
    }
}
