package org.l2jmobius.gameserver.network.protocol.classic110;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.List;
import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.serverpackets.FriendList;
import org.l2jmobius.gameserver.network.serverpackets.L2Friend;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/** Manager 75 roster, separate from the native mail/chat recipient list 58. */
public final class P110FriendPackets extends P110ServerPacket
{
    private record Row(int id, String name, boolean online, int level, int classId) { }
    private final List<Row> rows;

    @SuppressWarnings("unchecked")
    private P110FriendPackets(Player owner)
    {
        final Map<Integer, Row> snapshot = new LinkedHashMap<>();
        final List<Integer> offline = new ArrayList<>();
        // getNameById may query once per cache miss. Read the native cache so the companion
        // performs at most one database lookup for the entire unloaded roster, including names.
        final Map<Integer, String> names = (Map<Integer, String>) P110Fields.value(CharInfoTable.getInstance(), "_names");
        for (int id : List.copyOf(owner.getFriendList()))
        {
            if (snapshot.containsKey(id)) continue;
            final Player friend = World.getInstance().getPlayer(id);
            snapshot.put(id, new Row(id, friend != null ? friend.getName() : names.get(id),
                friend != null && friend.isOnline(), friend != null ? friend.getLevel() : 0,
                friend != null ? friend.getPlayerClass().getId() : 0));
            if (friend == null) offline.add(id);
        }
        if (!offline.isEmpty()) loadOffline(snapshot, offline);
        rows = snapshot.values().stream().filter(row -> row.name() != null && !row.name().isEmpty()).toList();
    }

    private static void loadOffline(Map<Integer, Row> snapshot, List<Integer> offline)
    {
        // CT0's name cache has no offline level/class metadata. Presence comes only from World.
        final String sql = "SELECT charId,char_name,level,classid FROM characters WHERE charId IN ("
            + String.join(",", Collections.nCopies(offline.size(), "?")) + ")";
        final Set<Integer> ids = Set.copyOf(offline);
        final Map<Integer, Row> resolved = new HashMap<>();
        try (Connection con = DatabaseFactory.getConnection();
            PreparedStatement statement = con.prepareStatement(sql))
        {
            for (int index = 0; index < offline.size(); index++) statement.setInt(index + 1, offline.get(index));
            try (ResultSet result = statement.executeQuery())
            {
                while (result.next())
                {
                    final int id = result.getInt("charId");
                    final Row original = snapshot.get(id);
                    // Enrich only the captured unloaded friends, never a live row or a SQL-only id.
                    if (original == null || !ids.contains(id)) continue;
                    final String name = result.getString("char_name");
                    resolved.put(id, new Row(id, name != null && !name.isEmpty() ? name : original.name(),
                        false, result.getInt("level"), result.getInt("classid")));
                }
            }
        }
        catch (SQLException | RuntimeException ignored)
        {
            // One failed metadata batch must not hide established friends with cached names.
            return;
        }
        snapshot.putAll(resolved);
    }

    public static P110FriendPackets companion(GameClient client, ServerPacket packet)
    {
        if (client.getProtocolProfile() != ProtocolProfile.CLASSIC_110) return null;
        if (!(packet instanceof FriendList) && !(packet instanceof L2Friend)) return null;
        final Player owner = client.getPlayer();
        return owner == null ? null : new P110FriendPackets(owner);
    }

    @Override
    public void writeImpl(GameClient client, WritableBuffer buffer)
    {
        buffer.writeByte(0x75);
        buffer.writeInt(rows.size());
        for (Row row : rows)
        {
            buffer.writeInt(row.id());
            buffer.writeString(row.name());
            buffer.writeInt(row.online());
            buffer.writeInt(row.online() ? row.id() : 0);
            buffer.writeInt(row.level());
            buffer.writeInt(row.classId());
            buffer.writeString(""); // P110 dSddddS: final field is the friend memo.
        }
    }
}
