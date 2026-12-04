package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;
import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;
import static org.l2jmobius.gameserver.network.P110Nov30Test.Recorder;

/** Classic skill-enchant layouts, request mapping and clean rejection of enchant types the native system lacks. */
public final class P110SkillEnchantTest
{
    private static int checks;
    private static void verify(boolean ok, String why) { checks++; if (!ok) throw new AssertionError(why); }
    private static ByteBuffer le(int size) { return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN); }
    private static byte[] payload(ServerPacket packet, GameClient c) throws Exception { byte[] b = wire(packet, c, false); return Arrays.copyOfRange(b, 2, b.length); }
    private interface Writer { void write(WritableBuffer b); }
    private static ServerPacket direct(Writer w) { return new P110ServerPacket() { @Override public void writeImpl(GameClient c, WritableBuffer b) { w.write(b); } }; }
    private static TestClient classic() throws Exception
    {
        var c = client(); c.selectProtocolProfile(ProtocolProfile.CLASSIC_110); c.setProtocolOk(true);
        field(c, "_classicCryptReady", true); c.setConnectionState(ConnectionState.IN_GAME); return c;
    }
    private static void bytes(byte[] actual, ByteBuffer expected, String why) { verify(Arrays.equals(actual, expected.array()), why + " " + java.util.HexFormat.of().formatHex(actual)); }
    private static void rejects(Runnable r, String why) { try { r.run(); } catch (IllegalArgumentException expected) { checks++; return; } throw new AssertionError(why); }
    private static ClientPacket route(GameClient c, int ext, byte[] data) throws Exception
    {
        var raw = le(3 + data.length).put((byte) 0xD0).putShort((short) ext).put(data).flip();
        var input = ReadableBuffer.of(raw); var packet = P110ClientPackets.handle(input, c);
        if (packet == null) return null; packet.init(c, input); return ((ClientPacket) packet).read() ? (ClientPacket) packet : null;
    }
    private static byte[] enchant(int type, int id, int level, int sub) { return le(12).putInt(type).putInt(id).putShort((short) level).putShort((short) sub).array(); }
    private static boolean failed(Recorder c) { return c.frames.size() == 1 && (c.frames.getFirst()[2] & 255) == 0x1F; }

    public static void main(String[] args) throws Exception
    {
        // Native level <-> Classic route/enchant sub level.
        int[][] pairs = {{101, 1001}, {130, 1030}, {141, 2001}, {170, 2030}, {201, 3001}, {230, 3030}};
        for (int[] p : pairs) { verify(P110SkillEnchantPackets.subLevel(p[0]) == p[1] && P110SkillEnchantPackets.nativeLevel(p[1]) == p[0], "level mapping " + p[0]); }
        verify(P110SkillEnchantPackets.subLevel(37) == 0 && P110SkillEnchantPackets.subLevel(100) == 0, "plain level has no sub level");
        for (int bad : new int[] {0, 1000, 1031, 2000, 4001, 5, -1}) verify(P110SkillEnchantPackets.nativeLevel(bad) == -1, "invalid sub level " + bad);
        for (int bad : new int[] {131, 140, 171, 231}) rejects(() -> P110SkillEnchantPackets.subLevel(bad), "native level outside every route " + bad);

        // Exact Classic bytes (Zaken ExEnchantSkillList/Info/InfoDetail/Result).
        var c = classic();
        bytes(payload(direct(b -> P110SkillEnchantPackets.writeList(b, List.of(new int[] {1, 37, 0}, new int[] {1235, 40, 2005}))), c),
            le(3 + 8 + 2 * 8).put((byte) 0xFE).putShort((short) 0x29).putInt(0).putInt(2).putInt(1).putShort((short) 37).putShort((short) 0).putInt(1235).putShort((short) 40).putShort((short) 2005), "list");
        bytes(payload(direct(b -> P110SkillEnchantPackets.writeInfo(b, 1, 37, 0, List.of(1, 2))), c),
            le(31).put((byte) 0xFE).putShort((short) 0x2A).putInt(1).putShort((short) 37).putShort((short) 0).putInt(1).putInt(0).putInt(2)
                .putShort((short) 37).putShort((short) 1000).putShort((short) 37).putShort((short) 2000), "info from plain skill");
        bytes(payload(direct(b -> P110SkillEnchantPackets.writeInfo(b, 1, 37, 1005, List.of(1))), c),
            le(27).put((byte) 0xFE).putShort((short) 0x2A).putInt(1).putShort((short) 37).putShort((short) 1005).putInt(1).putInt(1).putInt(1)
                .putShort((short) 37).putShort((short) 1005), "info on route");
        bytes(payload(direct(b -> P110SkillEnchantPackets.writeInfo(b, 1, 37, 1030, List.of())), c),
            le(23).put((byte) 0xFE).putShort((short) 0x2A).putInt(1).putShort((short) 37).putShort((short) 1030).putInt(0).putInt(1).putInt(0), "info at maximum");
        bytes(payload(direct(b -> P110SkillEnchantPackets.writeDetail(b, 1, 37, 1001, 306000L, 82, List.of(new int[] {6622, 1}))), c),
            le(3 + 4 + 4 + 4 + 8 + 4 + 4 + 8).put((byte) 0xFE).putShort((short) 0x5F).putInt(0).putInt(1).putShort((short) 37).putShort((short) 1001).putLong(306000L).putInt(82).putInt(1).putInt(6622).putInt(1), "detail");
        bytes(payload(direct(b -> P110SkillEnchantPackets.writeResult(b, true)), c), le(7).put((byte) 0xFE).putShort((short) 0xA8).putInt(1), "result true");
        bytes(payload(direct(b -> P110SkillEnchantPackets.writeResult(b, false)), c), le(7).put((byte) 0xFE).putShort((short) 0xA8).putInt(0), "result false");

        // Native packets reach the Classic codecs; without a player there is nothing to map, so the list is empty and the info is refused.
        var list = new ExEnchantSkillList(); list.addSkill(1, 101, 306000, 3060000);
        bytes(payload(list, classic()), le(11).put((byte) 0xFE).putShort((short) 0x29).putInt(0).putInt(0), "native list without player");
        rejects(() -> { try { payload(new ExEnchantSkillInfo(1, 101, 306000, 3060000, 82), classic()); } catch (IllegalArgumentException e) { throw e; } catch (Exception e) { throw new AssertionError(e); } }, "info without learnable step");

        // Interlude bytes unchanged.
        var il = payload(list, client());
        bytes(il, le(3 + 4 + 20).put((byte) 0xFE).putShort((short) 0x17).putInt(1).putInt(1).putInt(101).putInt(306000).putLong(3060000L), "Interlude list");
        var info = new ExEnchantSkillInfo(1, 101, 306000, 3060000, 82); info.addRequirement(4, 6622, 1, 0);
        bytes(payload(info, client()), le(3 + 4 + 4 + 4 + 8 + 4 + 4 + 16).put((byte) 0xFE).putShort((short) 0x18).putInt(1).putInt(101).putInt(306000).putLong(3060000L).putInt(82).putInt(1).putInt(4).putInt(6622).putInt(1).putInt(0), "Interlude info");

        // Request normalizer: enchant becomes {status, classic level, id, native level}.
        bytes(P110SkillEnchantPackets.normalize(0x0F, enchant(0, 1, 37, 2005)), le(16).putInt(0).putInt(37).putInt(1).putInt(145), "normal enchant request");
        for (int type = 1; type <= 3; type++) bytes(P110SkillEnchantPackets.normalize(0x0F, enchant(type, 1, 37, 1005)), le(16).putInt(1).putInt(37).putInt(1).putInt(0), "unsupported type " + type);
        bytes(P110SkillEnchantPackets.normalize(0x0F, enchant(3, 1, 37, 0)), le(16).putInt(1).putInt(37).putInt(1).putInt(0), "unsupported type with any sub level");
        for (byte[] bad : new byte[][] {enchant(0, 1, 37, 1031), enchant(0, 1, 37, 0), enchant(0, 0, 37, 1001), enchant(0, 1, 0, 1001), enchant(-1, 1, 37, 1001), enchant(16, 1, 37, 1001), new byte[11], new byte[13]})
            rejects(() -> P110SkillEnchantPackets.normalize(0x0F, bad), "malformed enchant request accepted");
        rejects(() -> P110SkillEnchantPackets.normalize(0x0E, new byte[7]), "short info request accepted");
        rejects(() -> P110SkillEnchantPackets.normalize(0x43, new byte[8]), "short detail request accepted");

        // Routed requests through the Classic input path.
        var factory = Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player"); factory.setAccessible(true);
        var player = (Player) factory.invoke(null); var rec = new Recorder(player);
        // Unsupported types and unavailable steps answer ActionFailed and keep the connection.
        for (int[] request : new int[][] {{3, 1001}, {1, 1001}, {2, 2005}, {0, 1001}})
        {
            rec.clear(); var packet = route(rec, 0xF, enchant(request[0], 1, 37, request[1]));
            verify(packet != null, "enchant request decode type " + request[0]); packet.run();
            verify(failed(rec) && !rec.closed && rec.errors.isEmpty(), "enchant type " + request[0] + " not answered with ActionFailed");
        }
        rec.clear(); route(rec, 0xE, le(8).putInt(1).putShort((short) 37).putShort((short) 0).array()).run(); verify(failed(rec) && !rec.closed, "info below level 76");
        rec.clear(); route(rec, 0x43, le(12).putInt(0).putInt(1).putShort((short) 37).putShort((short) 1001).array()).run(); verify(failed(rec) && !rec.closed, "detail below level 76");
        rec.clear(); route(rec, 0x43, le(12).putInt(2).putInt(1).putShort((short) 37).putShort((short) 1001).array()).run(); verify(failed(rec) && !rec.closed, "detail of an unsupported type");
        // Malformed framing is rejected, never guessed.
        for (int[] bad : new int[][] {{0xF, 11}, {0xF, 13}, {0xE, 7}, {0xE, 9}, {0x43, 11}, {0x43, 13}})
        {
            var reject = new Recorder(player); var raw = le(3 + bad[1]).put((byte) 0xD0).putShort((short) bad[0]).put(new byte[bad[1]]).flip();
            var packet = P110ClientPackets.handle(ReadableBuffer.of(raw), reject);
            verify(packet == null && reject.closed, "malformed enchant width accepted " + Integer.toHexString(bad[0]) + "/" + bad[1]);
        }
        var badSub = new Recorder(player); var raw = le(15).put((byte) 0xD0).putShort((short) 0xF).put(enchant(0, 1, 37, 1031)).flip();
        verify(P110ClientPackets.handle(ReadableBuffer.of(raw), badSub) == null && badSub.closed, "out-of-range sub level accepted");
        System.out.println("PASS Classic skill enchant layouts, request mapping and unsupported-type rejection: " + checks + " checks");
    }
}
