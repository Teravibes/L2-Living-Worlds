package org.l2jmobius.gameserver.data.sql;

import java.util.HashMap;
import java.util.Map;

/** Explicit fixture names only; no character-table loading. */
public class CharInfoTable
{
	private static final CharInfoTable INSTANCE = new CharInfoTable();
	public static final Map<String, Integer> names = new HashMap<>();
	public static CharInfoTable getInstance() { return INSTANCE; }
	public int getIdByName(String name) { return names.getOrDefault(name.toLowerCase(java.util.Locale.ROOT), 0); }
}
