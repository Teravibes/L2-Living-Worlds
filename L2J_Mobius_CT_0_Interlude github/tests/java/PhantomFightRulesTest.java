import org.l2jmobius.gameserver.managers.PhantomFightRules;

/** Standalone harness for the fight-refusal rule. Exit code 0 when every check passes. */
public class PhantomFightRulesTest
{
	private static int failures = 0;

	public static void main(String[] args)
	{
		// One mob: 100 HP, hunter deals 10 dps (10 s), the mob deals 5 dps: 50 damage taken.
		check(!PhantomFightRules.outmatched(1000, 10, new double[] { 100 }, new double[] { 5 }), "an easy single fight is taken");
		check(PhantomFightRules.outmatched(50, 10, new double[] { 100 }, new double[] { 5 }), "50 damage against 50 HP is over the budget");
		// Two mobs of 100 HP at 5 dps each: first 10 s both hit (100), then 10 s one hits (50) = 150 taken.
		check(!PhantomFightRules.outmatched(1000, 10, new double[] { 100, 100 }, new double[] { 5, 5 }), "two mobs are fine with plenty of HP");
		check(PhantomFightRules.outmatched(180, 10, new double[] { 100, 100 }, new double[] { 5, 5 }), "150 taken against 180 HP is over the 80% budget");
		check(PhantomFightRules.outmatched(1000, 0, new double[] { 100 }, new double[] { 5 }), "a hunter that deals no damage loses");
		check(!PhantomFightRules.outmatched(1000, 0, new double[] {}, new double[] {}), "no monsters, no fight to lose");
		// A living bot hunting live: near its level and near its spot only; far below only when nothing else is there.
		check(PhantomFightRules.livingFit(30, 33, 500) == PhantomFightRules.LivingFit.FITS, "a monster a little above it, near its spot, fits");
		check(PhantomFightRules.livingFit(30, 36, 500) == PhantomFightRules.LivingFit.NEVER, "six levels above is left alone");
		check(PhantomFightRules.livingFit(30, 21, 500) == PhantomFightRules.LivingFit.LOW, "nine levels below is only a fallback");
		check(PhantomFightRules.livingFit(30, 22, 500) == PhantomFightRules.LivingFit.FITS, "eight levels below still fits");
		check(PhantomFightRules.livingFit(30, 30, 3500) == PhantomFightRules.LivingFit.NEVER, "a monster outside its zone is left alone");
		check(PhantomFightRules.livingFit(4, 1, 500) == PhantomFightRules.LivingFit.FITS, "a level 4 bot still hunts level 1 starter monsters");
		check(PhantomFightRules.livingFit(5, 1, 500) == PhantomFightRules.LivingFit.NEVER, "from level 5 a level 1 starter monster is left alone");
		check(PhantomFightRules.livingFit(10, 1, 500) == PhantomFightRules.LivingFit.NEVER, "not even as a fallback when nothing else is near");
		check(PhantomFightRules.livingFit(10, 2, 500) == PhantomFightRules.LivingFit.FITS, "level 2 monsters still fit a level 10 bot");
		System.out.println(failures == 0 ? "OK" : "FAILED");
		System.exit(failures == 0 ? 0 : 1);
	}

	private static void check(boolean ok, String what)
	{
		if (!ok)
		{
			failures++;
			System.out.println("FAIL: " + what);
		}
	}
}
