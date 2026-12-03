import org.l2jmobius.gameserver.livingpop.EnchantValue;

/** The enchanted gift's value: base plus the expected cost of enchanting it, by normal and by blessed scrolls. */
public class EnchantValueTest
{
	private static int checks = 0;
	private static int failures = 0;

	private static void truth(boolean ok, String what)
	{
		checks++;
		if (!ok)
		{
			failures++;
		}
		System.out.println((ok ? "  ok   " : "  FAIL ") + what);
	}

	private static double[] chances(int n, double risky)
	{
		final double[] p = new double[n];
		for (int k = 0; k < n; k++)
		{
			p[k] = (k < 3) ? 1.0 : risky; // safe to +3
		}
		return p;
	}

	private static boolean near(double a, double b, double tolerance)
	{
		return Math.abs(a - b) <= tolerance;
	}

	public static void main(String[] args)
	{
		final double base = 2_000_000.0;
		final double scroll = 500_000.0;
		truth(near(EnchantValue.normal(base, scroll, chances(3, 0.66), new double[3]), base + (3 * scroll), 0.5), "up to the safe level it is the base plus one scroll per level");
		truth(EnchantValue.normal(base, scroll, new double[0], new double[0]) == base, "+0 is the base value");
		truth(near(EnchantValue.normal(base, scroll, chances(6, 0.66), new double[6]), 15_818_655.0, 1.0), "+6 at 66% is about 15.82M (hand-checked)");
		truth(near(EnchantValue.normal(base, scroll, chances(10, 0.66), new double[10]), 89_646_585.0, 1.0), "+10 at 66% is about 89.65M (hand-checked)");
		final double[] refund = new double[6];
		java.util.Arrays.fill(refund, 100_000.0);
		truth(EnchantValue.normal(base, scroll, chances(6, 0.66), refund) < EnchantValue.normal(base, scroll, chances(6, 0.66), new double[6]), "a crystal refund lowers it");
		truth(near(EnchantValue.normal(base, scroll, chances(6, 0.66), refund), 15_570_824.0, 1.0), "+6 with a 100K refund is about 15.57M (hand-checked)");
		truth(near(EnchantValue.blessed(base, scroll, 1_000_000.0, chances(3, 0.66)), base + (3 * scroll), 0.5), "blessed: up to the safe level the same");
		truth(near(EnchantValue.blessed(base, scroll, 1_000_000.0, chances(6, 0.66)), 14_506_609.0, 1.0), "+6 with 1M blessed scrolls from +4 is about 14.51M (hand-checked)");
		truth(Double.isNaN(EnchantValue.normal(base, scroll, new double[] {1.0, 0.0, 1.0}, new double[3])) && Double.isNaN(EnchantValue.blessed(base, scroll, 1.0, new double[] {1.0, 0.0})), "a step that can never succeed is undefined");
		truth(EnchantValue.cheaper(base, 15.0, 9.0) == 9.0 && EnchantValue.cheaper(base, 15.0, Double.NaN) == 15.0 && EnchantValue.cheaper(base, Double.NaN, Double.NaN) == base, "the booked value is the cheaper defined one, else the base");
		truth(EnchantValue.describe(base, 15_818_655.0, 9_100_000.0).equals("worth about 15.8M with normal scrolls, 9.1M with blessed from +4"), "text with both values: " + EnchantValue.describe(base, 15_818_655.0, 9_100_000.0));
		truth(EnchantValue.describe(base, 15_818_655.0, Double.NaN).equals("worth about 15.8M with normal scrolls"), "text with one value");
		truth(EnchantValue.describe(base, Double.NaN, Double.NaN).contains("could not be priced"), "text when undefined says it fell back to the base value");
		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}
}
