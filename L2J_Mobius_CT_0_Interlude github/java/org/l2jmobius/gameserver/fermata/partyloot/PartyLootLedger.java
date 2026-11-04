package org.l2jmobius.gameserver.fermata.partyloot;

import java.security.SecureRandom;
import java.util.concurrent.atomic.AtomicLong;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;

/**
 * Party-owned adapter. No actor references or network work are retained in receipt records.
 */
public final class PartyLootLedger implements AutoCloseable
{
	private static final long PROCESS = ((long) new SecureRandom().nextInt()) << 32;
	private static final AtomicLong NEXT = new AtomicLong(1);
	
	private final Ledger _ledger;
	private final LootService _service = new LootService(this);
	
	public record Credit(Ledger.Variant variant, long amount)
	{
	}
	
	public PartyLootLedger()
	{
		final long counter = NEXT.getAndUpdate(value -> value <= 0xffff_ffffL ? value + 1 : value);
		
		// Exhaustion disables history for new parties rather than changing gameplay or reusing ids.
		_ledger = (counter > 0) && (counter <= 0xffff_ffffL) ? new Ledger(PROCESS | counter, System.currentTimeMillis()) : null;
	}
	
	public LootService service()
	{
		return _service;
	}
	
	public Ledger ledger()
	{
		return _ledger;
	}
	
	public void member(Player player, boolean present)
	{
		if (!present)
		{
			_service.leave(player.getClient());
		}
		
		if ((_ledger != null) && _ledger.member(new Ledger.Member(player.getObjectId(), player.getName(), present)))
		{
			_service.wake();
		}
	}
	
	/**
	 * Freezes the fields before an inventory credit can merge, destroy or otherwise change the ground instance.
	 * @param item the item about to be credited
	 * @return the frozen credit
	 */
	public static Credit capture(Item item)
	{
		return new Credit(new Ledger.Variant(item.getId(), item.getEnchantLevel(), item.getAugmentation() == null ? 0 : item.getAugmentation().getAugmentationId(), item.getCustomType1(), item.getCustomType2()), item.getCount());
	}
	
	public void received(Player recipient, Credit credit, Ledger.Source source, int npcTemplate, Ledger.Destination destination)
	{
		if ((_ledger != null) && _ledger.received(recipient.getObjectId(), credit.variant(), credit.amount(), System.currentTimeMillis(), source, npcTemplate, destination))
		{
			_service.wake();
		}
	}
	
	public void received(Player recipient, int item, long amount, Ledger.Source source, int npcTemplate)
	{
		received(recipient, new Credit(new Ledger.Variant(item, 0, 0, 0, 0), amount), source, npcTemplate, Ledger.Destination.PLAYER);
	}
	
	@Override
	public void close()
	{
		_service.close();
		if (_ledger != null)
		{
			_ledger.close();
		}
	}
}
