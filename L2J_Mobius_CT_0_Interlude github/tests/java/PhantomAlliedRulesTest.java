import java.util.List;

import org.l2jmobius.gameserver.managers.PhantomAlliedRules;
import org.l2jmobius.gameserver.managers.PhantomAlliedRules.Kind;

public class PhantomAlliedRulesTest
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

	private static Kind kind(String line)
	{
		final PhantomAlliedRules.Order order = PhantomAlliedRules.parse(line);
		return (order == null) ? null : order.kind();
	}

	public static void main(String[] args)
	{
		// FPC-475: the orders, whole lines only, any case and spacing.
		check(kind("raid party") == Kind.FORM_PHANTOMS, "raid party brings phantoms");
		check(kind("  Raid  Party ") == Kind.FORM_PHANTOMS, "case and spacing do not matter");
		check(kind("raid party phantoms") == Kind.FORM_PHANTOMS, "raid party phantoms");
		check(kind("raid party living") == Kind.FORM_LIVING, "raid party living brings living bots");
		check(kind("raid party bots") == Kind.FORM_LIVING, "raid party bots brings living bots");
		check(kind("raid parties") == Kind.LIST, "raid parties lists them");
		check(kind("dismiss party 2") == Kind.DISMISS_ONE, "dismiss party 2");
		check(PhantomAlliedRules.parse("dismiss raid party 3").number() == 3, "dismiss raid party 3 names party 3");
		check(kind("dismiss raid parties") == Kind.DISMISS_ALL, "dismiss raid parties");
		check(kind("dismiss all allies") == Kind.DISMISS_ALL, "dismiss all allies");
		check(kind("raid party at 8?") == null, "a sentence about a raid party is plain chat");
		check(kind("anyone up for a raid party") == null, "a raid party mentioned mid line is plain chat");
		check(kind("dismiss party") == null, "dismiss party without a number is not an order");
		check(kind(null) == null, "no line, no order");

		// Numbering: the lowest free number from 1.
		check(PhantomAlliedRules.nextNumber(List.of()) == 1, "the first allied party is 1");
		check(PhantomAlliedRules.nextNumber(List.of(1, 2)) == 3, "then 3");
		check(PhantomAlliedRules.nextNumber(List.of(1, 3)) == 2, "a dismissed number is used again");

		// Main tank line: own party first, then allied parties by number, lower object id within one.
		check(PhantomAlliedRules.compareTanks(0, 900, 1, 100) < 0, "the player's own tank comes before an allied one");
		check(PhantomAlliedRules.compareTanks(2, 100, 1, 900) > 0, "allied party 1's tank comes before party 2's");
		check(PhantomAlliedRules.compareTanks(1, 100, 1, 200) < 0, "within one party the lower object id first");
		check(PhantomAlliedRules.compareTanks(1, 100, 1, 100) == 0, "a tank ties with itself");

		// Command channel rule: the server forms it unless FakePlayerAlliedRetailChannel is on.
		check(PhantomAlliedRules.mayFormChannel(false, false, false, false, false), "default: anyone may form the channel");
		check(!PhantomAlliedRules.mayFormChannel(true, false, false, false, false), "retail: a player with no right may not");
		check(PhantomAlliedRules.mayFormChannel(true, false, true, false, false), "retail: a level 5 clan leader may");
		check(PhantomAlliedRules.mayFormChannel(true, false, false, true, false), "retail: a Strategy Guide carrier may");
		check(PhantomAlliedRules.mayFormChannel(true, false, false, false, true), "retail: a Baron with Clan Imperium may");
		check(PhantomAlliedRules.mayFormChannel(true, true, false, false, false), "retail: a channel already led needs nothing more");

		System.out.println("PhantomAlliedRulesTest: " + checks + " checks passed");
	}
}
