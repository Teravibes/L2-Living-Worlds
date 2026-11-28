package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.serverpackets.InventoryUpdate;

/** Reuse the real pending packet across combat-style updates, without a database or sockets. */
public final class P110InventoryLifecycleTest
{
    private static void require(boolean ok, String message)
    {
        if (!ok) throw new AssertionError(message);
    }

    private static byte[] send(InventoryUpdate pending, InterludeWireFixtures.TestClient client, int expectedRows) throws Exception
    {
        byte[] frame = InterludeWireFixtures.wire(pending, client, false);
        int rows = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN).getShort(3) & 0xffff;
        require(rows == expectedRows, client.getProtocolProfile() + " sent " + rows + " rows, expected " + expectedRows);
        require(pending.getItemEntries().isEmpty(), client.getProtocolProfile() + " retained sent entries for replay");
        require(!client.closed, "Inventory update disconnected client");
        return frame;
    }

    private static void lifecycle(ProtocolProfile profile) throws Exception
    {
        var client = InterludeWireFixtures.client();
        client.selectProtocolProfile(profile);
        client.setConnectionState(ConnectionState.IN_GAME);
        var pending = new InventoryUpdate();
        var digest = MessageDigest.getInstance("SHA-256");
        for (int i = 0; i < 5; i++) pending.addNewItem(P110GameplayWireTest.inventoryItem(100 + i, 10 + i, false));
        digest.update(send(pending, client, 5));
        var shot = P110GameplayWireTest.inventoryItem(200, 3947, false);
        for (int count = 10; count > 0; count--)
        {
            InterludeWireFixtures.field(shot, "_count", count);
            var change = new InventoryUpdate();
            change.addModifiedItem(shot);
            pending.putAll(change.getItemEntries()); // The merge used by Player.sendInventoryUpdate.
            byte[] frame = send(pending, client, 1);
            digest.update(frame);
            var row = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN);
            require(row.getShort(5) == 2, "Shot update was sent as ADD");
            if (profile == ProtocolProfile.CLASSIC_110)
            {
                require(row.getInt(8) == 200 && row.getLong(17) == count, "Classic shot identity/count changed");
            }
        }
        // An empty flush cannot resurrect earlier additions, modifications or removals.
        digest.update(send(pending, client, 0));
        pending.addRemovedItem(shot);
        byte[] removed = send(pending, client, 1);
        require(ByteBuffer.wrap(removed).order(ByteOrder.LITTLE_ENDIAN).getShort(5) == 3, "Removal changed");
        digest.update(removed);
        digest.update(send(pending, client, 0));
        // Updates coalesce by object id before send, preserving the latest action and count.
        pending.addNewItem(shot);
        InterludeWireFixtures.field(shot, "_count", 42);
        pending.addModifiedItem(shot);
        digest.update(send(pending, client, 1));
        String hash = HexFormat.of().formatHex(digest.digest());
        if (profile == ProtocolProfile.INTERLUDE_746)
            require(hash.equals("148f82e901562ca95d8fda4d64b9e7cfec862d82787069dd26efdc6fbb3daeeb"), "Interlude frames differ from the pre-fix baseline");
        System.out.println("PASS " + profile + " inventory lifecycle SHA256=" + hash);
    }

    public static void main(String[] args) throws Exception
    {
        lifecycle(ProtocolProfile.INTERLUDE_746);
        lifecycle(ProtocolProfile.CLASSIC_110);
        System.out.println("PASS repeated combat updates drain additions, modifications and removals; empty flush and coalescing preserved");
    }
}
