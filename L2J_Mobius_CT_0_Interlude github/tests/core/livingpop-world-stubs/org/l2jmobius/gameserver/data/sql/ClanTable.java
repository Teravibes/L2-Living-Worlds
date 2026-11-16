package org.l2jmobius.gameserver.data.sql;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import org.l2jmobius.gameserver.model.clan.Clan;
public final class ClanTable
{
	private static final ClanTable INSTANCE = new ClanTable();
	public static final Map<Integer, Clan> clans = new HashMap<>();
	public static List<Clan> allies = List.of();
	public static ClanTable getInstance() { return INSTANCE; }
	public Clan getClan(int id) { return clans.get(id); }
	public List<Clan> getClanAllies(int id) { return allies; }
}
