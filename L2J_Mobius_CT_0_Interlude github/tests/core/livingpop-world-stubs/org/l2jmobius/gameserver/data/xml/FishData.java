package org.l2jmobius.gameserver.data.xml;
import java.util.List;
import org.l2jmobius.gameserver.model.fishing.Fish;
public final class FishData
{
	private static final FishData INSTANCE = new FishData();
	public static List<Fish> fish = List.of();
	public static int calls;
	public static FishData getInstance() { return INSTANCE; }
	public List<Fish> getFish(int level, int group, int grade) { calls++; return fish; }
}
