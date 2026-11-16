package org.l2jmobius.gameserver.model.spawns;
import java.util.List;
import java.util.Queue;
import java.util.ArrayDeque;
import org.l2jmobius.gameserver.model.actor.Npc;
public final class AutoSpawnHandler
{
	private static final AutoSpawnHandler INSTANCE = new AutoSpawnHandler();
	public static List<AutoSpawnInstance> spawns = List.of();
	public static AutoSpawnHandler getInstance() { return INSTANCE; }
	public List<AutoSpawnInstance> getAutoSpawnInstances(int npc) { return spawns; }
	public static final class AutoSpawnInstance
	{
		public final Queue<Npc> npcs = new ArrayDeque<>();
		public Queue<Npc> getNpcList() { return npcs; }
	}
}
