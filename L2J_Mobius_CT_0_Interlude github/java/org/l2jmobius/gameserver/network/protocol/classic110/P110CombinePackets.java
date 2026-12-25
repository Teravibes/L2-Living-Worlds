package org.l2jmobius.gameserver.network.protocol.classic110;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.data.xml.CombinationData;
import org.l2jmobius.gameserver.data.xml.CombinationData.Recipe;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemLocation;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * The Classic combine window (ItemJewelEnchantWnd): D0:F4-FA requests, FE:168-173 answers. The player's two picks are
 * only object ids kept per client; everything is checked again at the try, which takes both inputs or neither.
 */
public final class P110CombinePackets
{
	private static final int ONE_OK = 0x168;
	private static final int ONE_FAIL = 0x169;
	private static final int ONE_REMOVE_OK = 0x16A;
	private static final int ONE_REMOVE_FAIL = 0x16B;
	private static final int TWO_OK = 0x16C;
	private static final int TWO_FAIL = 0x16D;
	private static final int TWO_REMOVE_OK = 0x16E;
	private static final int TWO_REMOVE_FAIL = 0x16F;
	private static final int RETRY_OK = 0x172;
	private static final int RETRY_FAIL = 0x173;
	
	/** The player is held weakly so the value never keeps its client (the map key) alive; object id 0 is an empty slot. */
	private record Selection(WeakReference<Player> owner, int one, int two)
	{
	}
	
	private static final Map<GameClient, Selection> SELECTED = Collections.synchronizedMap(new WeakHashMap<>());
	
	private P110CombinePackets()
	{
	}
	
	/** Drops the picks: the window was closed, or the player began a trade or a private store. */
	public static void clear(GameClient client)
	{
		SELECTED.remove(client);
	}
	
	static ClientPacket request(int opcode)
	{
		return new Request(opcode);
	}
	
	private static final class Request extends ClientPacket
	{
		private final int _opcode;
		private int _first;
		private int _second;
		
		private Request(int opcode)
		{
			_opcode = opcode;
		}
		
		@Override
		protected void readImpl()
		{
			if ((_opcode != 0xF8) && (_opcode != 0xF9))
			{
				_first = readInt();
			}
			if (_opcode == 0xFA)
			{
				_second = readInt();
			}
		}
		
		@Override
		protected void runImpl()
		{
			final Player player = getPlayer();
			if (player == null)
			{
				return;
			}
			
			final GameClient client = getClient();
			synchronized (player) // Two quick tries must not use one item twice.
			{
				switch (_opcode)
				{
					case 0xF4 -> putOne(client, player, _first);
					case 0xF5 -> remove(client, player, _first, true);
					case 0xF6 -> putTwo(client, player, _first);
					case 0xF7 -> remove(client, player, _first, false);
					case 0xF8 -> clear(client);
					case 0xF9 -> tryCombine(client, player);
					case 0xFA -> retry(client, player, _first, _second);
				}
			}
		}
	}
	
	/** Trade, store, enchant and crystallize lock the items; any of them also drops the picks. */
	private static boolean busy(GameClient client, Player player)
	{
		if (!player.isInStoreMode() && !player.isProcessingTransaction() && !player.isProcessingRequest() && (player.getActiveEnchantItemId() == Player.ID_NONE) && !player.isEnchanting() && !player.isInCrystallize())
		{
			return false;
		}
		
		clear(client);
		player.sendPacket(SystemMessageId.WHILE_OPERATING_A_PRIVATE_STORE_OR_WORKSHOP_YOU_CANNOT_DISCARD_DESTROY_OR_TRADE_AN_ITEM);
		return true;
	}
	
	/** @return the item if it is the player's, in the bag, plain (not enchanted or augmented) and free to destroy */
	private static Item usable(Player player, int objectId)
	{
		final Item item = player.getInventory().getItemByObjectId(objectId);
		if ((item == null) || (item.getOwnerId() != player.getObjectId()) || (item.getItemLocation() != ItemLocation.INVENTORY) || (item.getCount() < 1) || (item.getEnchantLevel() > 0) || item.isAugmented())
		{
			return null;
		}
		if (!player.getInventory().canManipulateWithItemId(item.getId()) || (player.hasSummon() && (player.getSummon().getControlObjectId() == objectId)) || (player.isMounted() && (player.getMountObjectID() == objectId)))
		{
			return null;
		}
		return item;
	}
	
	/** @return the recipe for two usable items in this order; one stack may fill both slots if it holds two */
	private static Recipe recipe(Item one, Item two)
	{
		if ((one == null) || (two == null) || ((one == two) && (!one.isStackable() || (one.getCount() < 2))))
		{
			return null;
		}
		return CombinationData.getInstance().get(one.getId(), two.getId());
	}
	
	private static Selection selection(GameClient client, Player player)
	{
		final Selection selected = SELECTED.get(client);
		return (selected != null) && (selected.owner().get() == player) ? selected : null;
	}
	
	private static void select(GameClient client, Player player, int one, int two)
	{
		SELECTED.put(client, new Selection(new WeakReference<>(player), one, two));
	}
	
	private static void putOne(GameClient client, Player player, int objectId)
	{
		clear(client);
		final Item item = busy(client, player) ? null : usable(player, objectId);
		if ((item == null) || !CombinationData.getInstance().isFirstInput(item.getId()))
		{
			client.sendPacket(new Reply(ONE_FAIL));
			return;
		}
		
		select(client, player, objectId, 0);
		client.sendPacket(new Reply(ONE_OK));
	}
	
	private static void putTwo(GameClient client, Player player, int objectId)
	{
		final Selection selected = busy(client, player) ? null : selection(client, player);
		if ((selected == null) || (recipe(usable(player, selected.one()), usable(player, objectId)) == null))
		{
			client.sendPacket(new Reply(TWO_FAIL));
			return;
		}
		
		select(client, player, selected.one(), objectId);
		client.sendPacket(new Reply(TWO_OK));
	}
	
	private static void remove(GameClient client, Player player, int objectId, boolean first)
	{
		final Selection selected = busy(client, player) ? null : selection(client, player);
		if ((selected == null) || (objectId == 0) || ((first ? selected.one() : selected.two()) != objectId))
		{
			client.sendPacket(new Reply(first ? ONE_REMOVE_FAIL : TWO_REMOVE_FAIL));
			return;
		}
		
		select(client, player, first ? 0 : selected.one(), first ? selected.two() : 0);
		client.sendPacket(new Reply(first ? ONE_REMOVE_OK : TWO_REMOVE_OK));
	}
	
	private static void retry(GameClient client, Player player, int first, int second)
	{
		clear(client);
		if (busy(client, player) || (recipe(usable(player, first), usable(player, second)) == null))
		{
			client.sendPacket(new Reply(RETRY_FAIL));
			return;
		}
		
		select(client, player, first, second);
		client.sendPacket(new Reply(RETRY_OK));
	}
	
	private static void tryCombine(GameClient client, Player player)
	{
		final Selection selected = busy(client, player) ? null : selection(client, player);
		clear(client); // One try per pick.
		if (selected != null)
		{
			final Item one = usable(player, selected.one());
			final Item two = usable(player, selected.two());
			final Recipe recipe = recipe(one, two);
			if ((recipe != null) && fits(player, recipe.success(), one, two) && fits(player, recipe.failure(), one, two) && take(player, one, two))
			{
				final boolean success = Rnd.nextDouble() * 100 < recipe.chance();
				final ItemHolder reward = success ? recipe.success() : recipe.failure();
				give(player, reward);
				client.sendPacket(success ? new Success(reward.getId()) : new Fail(reward.getId()));
				return;
			}
		}
		
		client.sendPacket(new Fail(0)); // Item id 0 makes the window close itself.
	}
	
	/** Room and weight for one outcome, counting what the two inputs free. Tells the player what is lacking. */
	private static boolean fits(Player player, ItemHolder reward, Item one, Item two)
	{
		final ItemTemplate template = ItemData.getInstance().getTemplate(reward.getId());
		int freed = 0;
		if (one == two)
		{
			freed = one.getCount() == 2 ? 1 : 0;
		}
		else
		{
			freed += one.getCount() == 1 ? 1 : 0;
			freed += two.getCount() == 1 ? 1 : 0;
		}
		
		int needed = reward.getCount();
		if (template.isStackable())
		{
			final int held = player.getInventory().getInventoryItemCount(reward.getId(), -1);
			final int left = held - (one.getId() == reward.getId() ? 1 : 0) - (two.getId() == reward.getId() ? 1 : 0);
			needed = left > 0 ? 0 : 1;
			if (((long) left + reward.getCount()) > Integer.MAX_VALUE)
			{
				player.sendPacket(SystemMessageId.YOU_HAVE_EXCEEDED_THE_QUANTITY_THAT_CAN_BE_INPUTTED);
				return false;
			}
		}
		
		if (!player.getInventory().validateCapacity(Math.max(0, needed - freed), template.isQuestItem()))
		{
			player.sendPacket(SystemMessageId.YOUR_INVENTORY_IS_FULL);
			return false;
		}
		
		final long weight = ((long) template.getWeight() * reward.getCount()) - one.getTemplate().getWeight() - two.getTemplate().getWeight();
		if ((weight > 0) && !player.getInventory().validateWeight(weight))
		{
			player.sendPacket(SystemMessageId.YOU_HAVE_EXCEEDED_THE_WEIGHT_LIMIT);
			return false;
		}
		return true;
	}
	
	/** Takes one of each input, or nothing. */
	private static boolean take(Player player, Item one, Item two)
	{
		// Both items stay locked so nothing else can move or use one between the two removals.
		final boolean ordered = one.getObjectId() <= two.getObjectId();
		synchronized (ordered ? one : two)
		{
			synchronized (ordered ? two : one)
			{
				if ((usable(player, one.getObjectId()) != one) || (usable(player, two.getObjectId()) != two) || (recipe(one, two) == null) || !player.destroyItem(ItemProcessType.FEE, one, 1, null, true))
				{
					return false;
				}
				if (player.destroyItem(ItemProcessType.FEE, two, 1, null, true))
				{
					return true;
				}
				player.addItem(ItemProcessType.REFUND, one.getId(), 1, null, true);
				return false;
			}
		}
	}
	
	private static void give(Player player, ItemHolder reward)
	{
		if (ItemData.getInstance().getTemplate(reward.getId()).isStackable())
		{
			player.addItem(ItemProcessType.REWARD, reward.getId(), reward.getCount(), null, true);
			return;
		}
		
		for (int i = 0; i < reward.getCount(); i++) // One call makes one unstackable item unless multiple drops are on.
		{
			player.addItem(ItemProcessType.REWARD, reward.getId(), 1, null, true);
		}
	}
	
	/** An answer with no fields. */
	private static final class Reply extends P110ServerPacket
	{
		private final int _opcode;
		
		private Reply(int opcode)
		{
			_opcode = opcode;
		}
		
		@Override
		public void writeImpl(GameClient client, WritableBuffer buffer)
		{
			buffer.writeByte(0xFE);
			buffer.writeShort(_opcode);
		}
	}
	
	/** FE:170 ExEnchantSucess: d item id. */
	private static final class Success extends P110ServerPacket
	{
		private final int _itemId;
		
		private Success(int itemId)
		{
			_itemId = itemId;
		}
		
		@Override
		public void writeImpl(GameClient client, WritableBuffer buffer)
		{
			buffer.writeByte(0xFE);
			buffer.writeShort(0x170);
			buffer.writeInt(_itemId);
		}
	}
	
	/**
	 * FE:171 ExEnchantFail: d, d. The client shows one of them as the item got back; both carry it, because the Classic
	 * server's (input one, input two) shows a consumed input whenever the failure item is not that input.
	 */
	private static final class Fail extends P110ServerPacket
	{
		private final int _itemId;
		
		private Fail(int itemId)
		{
			_itemId = itemId;
		}
		
		@Override
		public void writeImpl(GameClient client, WritableBuffer buffer)
		{
			buffer.writeByte(0xFE);
			buffer.writeShort(0x171);
			buffer.writeInt(_itemId);
			buffer.writeInt(_itemId);
		}
	}
}
