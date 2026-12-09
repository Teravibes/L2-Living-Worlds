import org.l2jmobius.gameserver.model.stats.HitChance;

/** The hit chance: 88% at even, 2% per point, floor 27.5%, cap 98%, condition bonus applied before the clamp. */
public class HitChanceTest
{
	public static void main(String[] args)
	{
		check(HitChance.permille(0, 1.0) == 880, "even accuracy and evasion is 88%");
		check(HitChance.permille(3, 1.0) == 940, "3 points ahead is 94%");
		check(HitChance.permille(-100, 1.0) == 275, "far behind is floored at 27.5%");
		check(HitChance.permille(100, 1.0) == 980, "far ahead is capped at 98%");
		check(HitChance.permille(-10, 1.0) == 680, "10 points behind is 68%");
		check(HitChance.permille(0, 1.1) == 968, "10% condition bonus lifts even to 96.8%");
		check(HitChance.permille(0, 0.9) == 792, "night penalty lowers even to 79.2%");
		check(HitChance.permille(5, 1.2) == 980, "the bonus cannot pass the cap");
		System.out.println("HitChanceTest ok");
	}
	
	private static void check(boolean ok, String what)
	{
		if (!ok)
		{
			throw new AssertionError(what);
		}
	}
}
