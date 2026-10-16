import java.util.List;

import org.l2jmobius.gameserver.managers.LootHandoverRules;
import org.l2jmobius.gameserver.managers.LootHandoverRules.State;
import org.l2jmobius.gameserver.managers.LootHandoverRules.Step;

public class LootHandoverRulesTest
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
		// The tick step: finished and cancelled are cleared for any recruit, an open trade waits, then times out.
		check(LootHandoverRules.step(State.NOT_TRADING, 0, 5000) == Step.NONE, "idle recruit does nothing");
		check(LootHandoverRules.step(State.FINISHED, 0, 5000) == Step.FINISH, "finished is cleared");
		check(LootHandoverRules.step(State.CANCELLED, 0, 5000) == Step.CANCEL, "cancelled is cleared");
		check(LootHandoverRules.step(State.IS_TRADING, 1000, 1000 + LootHandoverRules.TRADE_TIMEOUT_MS) == Step.WAIT, "open trade waits up to the timeout");
		check(LootHandoverRules.step(State.IS_TRADING, 1000, 1001 + LootHandoverRules.TRADE_TIMEOUT_MS) == Step.TIMEOUT, "a trade stuck open times out");
		check(LootHandoverRules.step(State.IS_TRADING, 0, 999_999) == Step.WAIT, "no start time recorded: never times out on a zero");

		// Two owners keep separate queues.
		final LootHandoverRules.Queues<String> queues = new LootHandoverRules.Queues<>();
		queues.start(1, List.of("a1", "a2", "a3"));
		queues.start(2, List.of("b1"));
		check("a1".equals(queues.head(1)) && "b1".equals(queues.head(2)), "each owner has its own head");
		queues.start(2, List.of("b2", "b3"));
		check("a1".equals(queues.head(1)), "restarting owner 2 does not touch owner 1");
		check("a2".equals(queues.remove(1, "a1")), "finishing the head moves to the next recruit");
		check("a3".equals(queues.remove(1, "a2")), "and the next");
		check(queues.remove(1, "a3") == null && queues.head(1) == null, "the last recruit empties the queue");
		queues.start(1, List.of("x", "y", "z"));
		check("x".equals(queues.remove(1, "z")), "a released recruit leaves from anywhere in the queue");
		check("y".equals(queues.remove(1, "x")), "the head moves on after a middle one left");
		check(queues.remove(9, "nobody") == null, "removing from an unknown owner is harmless");
		queues.clear(2);
		check(queues.head(2) == null, "clear empties an owner's queue");
		queues.start(1, List.of());
		check(queues.head(1) == null, "starting with no members clears the queue");

		System.out.println("LootHandoverRulesTest: " + checks + " checks passed");
	}
}
