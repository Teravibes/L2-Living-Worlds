package org.l2jmobius.gameserver.modules;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.itemcontainer.ItemContainer;

public final class WarehouseDepositFeeProvider
{
	public static final int DEFAULT_FEE = 30;

	@FunctionalInterface
	public interface Rule
	{
		int getDepositFeePerItem(Player player, ItemContainer warehouse, Npc manager);
	}

	private static final AtomicReference<Rule> ACTIVE = new AtomicReference<>();

	private WarehouseDepositFeeProvider()
	{
	}

	public static void register(Rule rule)
	{
		if (!ACTIVE.compareAndSet(null, Objects.requireNonNull(rule)))
		{
			throw new IllegalStateException("A warehouse deposit fee rule is already registered.");
		}
	}

	public static void unregister(Rule rule)
	{
		ACTIVE.compareAndSet(rule, null);
	}

	public static int getDepositFeePerItem(Player player, ItemContainer warehouse, Npc manager)
	{
		final Rule rule = ACTIVE.get();
		if (rule == null)
		{
			return DEFAULT_FEE;
		}

		final int fee = rule.getDepositFeePerItem(player, warehouse, manager);
		return (fee >= 0) ? fee : DEFAULT_FEE;
	}
}
