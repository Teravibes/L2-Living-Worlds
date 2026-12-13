package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.List;

/** Recipient choice for combat text sent to an untargeting attacker; pure, no world. */
public final class P110CombatRecipientTest
{
	private static void check(boolean ok, String why)
	{
		if (!ok)
		{
			throw new AssertionError(why);
		}
	}
	
	public static void main(String[] args)
	{
		final String target = "mob";
		final String attacker = "attacker";
		check(P110CombatText.extraViewer(attacker, target, List.of(), v -> true) == attacker, "untargeting classic attacker must get the packet");
		check(P110CombatText.extraViewer(attacker, target, List.of(attacker), v -> true) == null, "listener must not get a duplicate");
		check(P110CombatText.extraViewer(attacker, target, List.of(), v -> false) == null, "non-classic client excluded");
		check(P110CombatText.extraViewer(target, target, List.of(), v -> true) == null, "target itself excluded");
		check(P110CombatText.extraViewer(null, target, List.of(), v -> true) == null, "unknown source excluded");
		System.out.println("P110CombatRecipientTest ok");
	}
}
