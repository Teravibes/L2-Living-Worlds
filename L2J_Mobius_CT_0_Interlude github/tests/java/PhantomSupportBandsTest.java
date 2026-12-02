import java.util.HashSet;
import java.util.Set;

import org.l2jmobius.gameserver.managers.PhantomSupportBands;
import org.l2jmobius.gameserver.modules.SupportBand;

/** Module heal and Recharge bands (FPC-642): start, keep topping up until stop, off, critical line. */
public class PhantomSupportBandsTest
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
		final Set<Integer> topping = new HashSet<>();
		final SupportBand band = SupportBand.of(60, 90);

		// Taken on under start, kept until stop, then let go; not taken on again until under start.
		check(!PhantomSupportBands.wants(topping, band, 1, 75), "75% is above start, not yet taken on");
		check(PhantomSupportBands.wants(topping, band, 1, 59), "59% is under start");
		check(PhantomSupportBands.wants(topping, band, 1, 75), "75% is kept while topping up");
		check(PhantomSupportBands.wants(topping, band, 1, 89), "89% is still under stop");
		check(!PhantomSupportBands.wants(topping, band, 1, 90), "90% reaches stop");
		check(!topping.contains(1), "let go at stop");
		check(!PhantomSupportBands.wants(topping, band, 1, 80), "80% after stop is not taken on again");
		check(!PhantomSupportBands.wants(topping, band, 2, 70), "another member is tracked on its own");

		// Off: no routine pick, but the critical line still heals.
		final SupportBand off = SupportBand.off();
		check(!PhantomSupportBands.wantsHeal(topping, off, 3, 55, 60, 50), "off: no routine heal at 55%");
		check(PhantomSupportBands.wantsHeal(topping, off, 3, 40, 60, 50), "off: server critical line still heals");
		check(PhantomSupportBands.wantsHeal(topping, SupportBand.off(30), 3, 29, 60, 50) && !PhantomSupportBands.wantsHeal(topping, SupportBand.off(30), 3, 40, 60, 50), "off with the module's critical line");

		// No band: the server's line.
		check(PhantomSupportBands.wantsHeal(topping, null, 4, 59, 60, 50) && !PhantomSupportBands.wantsHeal(topping, null, 4, 60, 60, 50), "no band keeps the server line");

		// Critical line set by the module, else the server's.
		check(PhantomSupportBands.critical(SupportBand.of(60, 90, 35), 50) == 35, "module critical");
		check(PhantomSupportBands.critical(band, 50) == 50, "server critical when the band has none");
		check(PhantomSupportBands.critical(null, 50) == 50, "server critical with no band");
		check(PhantomSupportBands.isCritical(SupportBand.of(60, 90, 35), 34, 50) && !PhantomSupportBands.isCritical(SupportBand.of(60, 90, 35), 40, 50), "below the module critical is an emergency");

		// Values are clamped and stop is never below start.
		final SupportBand odd = SupportBand.of(80, 20, 150);
		check((odd.getStart() == 80) && (odd.getStop() == 80) && (odd.getCritical() == 100), "clamped band");
		check(SupportBand.of(-5, 120).getStart() == 0 && SupportBand.of(-5, 120).getStop() == 100, "clamped to 0..100");

		System.out.println("PhantomSupportBandsTest: " + checks + " checks passed");
	}
}
