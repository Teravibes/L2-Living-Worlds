import org.l2jmobius.gameserver.managers.PhantomRaidRing;

public class PhantomRaidRingTest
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
		// FPC-474: a boss facing east (0 degrees). Every slot stays out of the front cone and spreads round the boss.
		for (int slots = 1; slots <= 8; slots++)
		{
			for (int slot = 0; slot < slots; slot++)
			{
				final double angle = PhantomRaidRing.slotAngle(0, slot, slots, false);
				check(!PhantomRaidRing.inForbiddenCone(angle, 0, false), "slot " + slot + "/" + slots + " outside the front cone: " + angle);
				final double rear = PhantomRaidRing.slotAngle(0, slot, slots, true);
				check(!PhantomRaidRing.inForbiddenCone(rear, 0, true), "slot " + slot + "/" + slots + " outside both cones: " + rear);
			}
		}
		check(Math.abs(PhantomRaidRing.slotAngle(0, 0, 1, false) - 180) < 0.001, "a lone ranged member stands behind the boss: " + PhantomRaidRing.slotAngle(0, 0, 1, false));
		check(Math.abs(PhantomRaidRing.difference(PhantomRaidRing.slotAngle(0, 0, 2, false), PhantomRaidRing.slotAngle(0, 1, 2, false))) >= 100, "two members stand well apart");
		final double a = PhantomRaidRing.slotAngle(0, 0, 2, true);
		final double b = PhantomRaidRing.slotAngle(0, 1, 2, true);
		check(((a > 0) && (a < 180)) != ((b > 0) && (b < 180)), "with a tail attack the two take opposite flanks: " + a + ", " + b);
		// The slots turn with the boss.
		check(Math.abs(PhantomRaidRing.difference(PhantomRaidRing.slotAngle(90, 0, 1, false), 270)) < 0.001, "a boss facing north puts the lone slot south");
		check(PhantomRaidRing.inForbiddenCone(30, 0, false) && PhantomRaidRing.inForbiddenCone(330, 0, false), "both edges of the front cone");
		check(!PhantomRaidRing.inForbiddenCone(180, 0, false) && PhantomRaidRing.inForbiddenCone(180, 0, true), "behind is free unless the boss strikes behind");
		// Stand outside the round danger only when the reach allows it.
		check(PhantomRaidRing.needlesslyClose(300, 600, 300, 120), "inside a 300 aura with reach 600: move out");
		check(!PhantomRaidRing.needlesslyClose(450, 600, 300, 120), "past the aura and margin: stay");
		check(!PhantomRaidRing.needlesslyClose(300, 400, 300, 120), "reach too short to clear the aura: stay in reach");
		check(!PhantomRaidRing.needlesslyClose(100, 600, 0, 120), "no round danger: no move");
		check(Math.abs(PhantomRaidRing.difference(10, 350) - 20) < 0.001, "angle difference wraps");
		check(Math.abs(PhantomRaidRing.normalize(-30) - 330) < 0.001, "normalize wraps negatives");
		System.out.println("PhantomRaidRingTest: " + checks + " checks passed.");
	}
}
