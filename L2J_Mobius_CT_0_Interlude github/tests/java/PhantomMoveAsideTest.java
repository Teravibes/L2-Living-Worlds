import java.util.List;

import org.l2jmobius.gameserver.managers.PhantomMoveAside;

public class PhantomMoveAsideTest
{
	private static int checks;

	private static void check(boolean condition, String message)
	{
		checks++;
		if (!condition)
		{
			throw new AssertionError(message);
		}
	}

	public static void main(String[] args)
	{
		for (String line : List.of("move", "Move!", "move pls", "can you move", "move aside", "move over", "make way", "step aside", "out of the way",
			"get out of my way", "let me pass", "let me through", "you're blocking me", "you’re blocking", "ur blocking", "blocking my way", "Kael move"))
		{
			check(PhantomMoveAside.isRequest(line), "asks the party to make way: " + line);
		}
		for (String line : List.of("don't move", "dont move", "do not move", "stop moving", "no moving", "move out", "move to giran", "lets move to cruma",
			"removed", "moving on", "follow me", "hold", "nice moves", ""))
		{
			check(!PhantomMoveAside.isRequest(line), "not a make-way order: " + line);
		}
		check(!PhantomMoveAside.isRequest(null), "null is not an order");

		// Leader at the origin facing east (heading 0); a member 80 ahead and slightly left steps left first.
		int[][] spots = PhantomMoveAside.sideSpots(0, 0, 0, 80, 10);
		check((spots[0][0] == 80) && (spots[0][1] == PhantomMoveAside.LATERAL), "preferred side keeps the distance along the line and goes left: " + spots[0][0] + "," + spots[0][1]);
		check((spots[1][0] == 80) && (spots[1][1] == -PhantomMoveAside.LATERAL), "fallback side is the other side: " + spots[1][0] + "," + spots[1][1]);

		// Slightly right of the line steps right first.
		spots = PhantomMoveAside.sideSpots(0, 0, 0, 60, -5);
		check(spots[0][1] == -PhantomMoveAside.LATERAL, "a member right of the line steps right");

		// Facing north (heading 16384): a member straight ahead ends up beside the line, not in front.
		spots = PhantomMoveAside.sideSpots(1000, 1000, 16384, 1000, 1090);
		check((Math.abs(spots[0][0] - 1000) == PhantomMoveAside.LATERAL) && (spots[0][1] == 1090), "north-facing leader: member moves sideways along x: " + spots[0][0] + "," + spots[0][1]);

		// A member behind the leader is moved beside the leader, never further back along the line.
		spots = PhantomMoveAside.sideSpots(0, 0, 0, -70, 20);
		check((spots[0][0] == 0) && (spots[0][1] == PhantomMoveAside.LATERAL), "member behind steps beside the leader");

		System.out.println("PhantomMoveAsideTest: " + checks + " checks passed");
	}
}
