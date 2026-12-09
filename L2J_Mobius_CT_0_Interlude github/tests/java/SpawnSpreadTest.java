import org.l2jmobius.gameserver.model.spawns.SpawnSpread;

public class SpawnSpreadTest
{
	private static void check(boolean condition, String message)
	{
		if (!condition)
		{
			throw new AssertionError(message);
		}
	}

	public static void main(String[] args)
	{
		check(SpawnSpread.tooClose(0, 0, 0, 0, 150), "same spot is too close");
		check(SpawnSpread.tooClose(0, 0, 90, 120, 150), "exactly 150 away (3-4-5) is too close");
		check(!SpawnSpread.tooClose(0, 0, 91, 120, 150), "just past 150 is far enough");
		check(SpawnSpread.tooClose(-100, -100, -50, -50, 150), "negative coordinates");
		System.out.println("SpawnSpreadTest ok");
	}
}
