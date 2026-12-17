package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.type.CrystalType;
import org.l2jmobius.gameserver.model.skill.CommonSkill;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.serverpackets.ActionFailed;

/**
 * Classic inventory crystallization (P110-INT-056). The Classic client asks for a preview first (D0:8E
 * RequestCrystallizeEstimate), shows the crystals in a confirmation window, then sends 0x2F RequestCrystallizeItem
 * or D0:8F RequestCrystallizeItemCancel. The preview only reads; the confirmation runs the unchanged native
 * RequestCrystallizeItem, which repeats every check itself. No crystallize state is set by the preview, because the
 * native handler refuses a player that is already marked as crystallizing.
 */
public final class P110CrystallizePackets
{
	private P110CrystallizePackets()
	{
	}

	static ClientPacket estimate()
	{
		return new Estimate();
	}

	static ClientPacket cancel()
	{
		return new Cancel();
	}

	/**
	 * Classic 0x2F sends the count as a 64-bit value (d objectId, Q count); the native Interlude handler reads two
	 * 32-bit values. Counts above the int range are capped (the native handler caps them to the stack size anyway).
	 * Counts below 1 become 0 so the native handler applies its own illegal-count rule.
	 */
	static byte[] confirmBody(byte[] body)
	{
		if (body.length != 12)
		{
			throw new IllegalArgumentException("Invalid crystallize request width");
		}
		final ByteBuffer input = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		final int objectId = input.getInt();
		final long count = input.getLong();
		final int narrowed = count < 1 ? 0 : (int) Math.min(count, Integer.MAX_VALUE);
		return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(objectId).putInt(narrowed).array();
	}

	/** Same refusals as the native RequestCrystallizeItem, without changing anything. Returns null when refused. */
	static Item crystallizable(Player player, int objectId)
	{
		if (player.isInStoreMode() || (player.getActiveTradeList() != null) || player.isInCrystallize())
		{
			player.sendPacket(SystemMessageId.WHILE_OPERATING_A_PRIVATE_STORE_OR_WORKSHOP_YOU_CANNOT_DISCARD_DESTROY_OR_TRADE_AN_ITEM);
			player.sendPacket(ActionFailed.STATIC_PACKET);
			return null;
		}
		final int skillLevel = player.getSkillLevel(CommonSkill.CRYSTALLIZE.getId());
		if (skillLevel <= 0)
		{
			player.sendPacket(SystemMessageId.YOU_MAY_NOT_CRYSTALLIZE_THIS_ITEM_YOUR_CRYSTALLIZATION_SKILL_LEVEL_IS_TOO_LOW);
			player.sendPacket(ActionFailed.STATIC_PACKET);
			return null;
		}
		final Item item = player.getInventory().getItemByObjectId(objectId);
		if ((item == null) || item.isHeroItem() || (!PlayerConfig.ALT_ALLOW_AUGMENT_DESTROY && item.isAugmented()) || item.isShadowItem() || item.isTimeLimitedItem())
		{
			player.sendPacket(ActionFailed.STATIC_PACKET);
			return null;
		}
		final ItemTemplate template = item.getTemplate();
		if (!template.isCrystallizable() || (template.getCrystalCount() <= 0) || (template.getCrystalType() == CrystalType.NONE) || !player.getInventory().canManipulateWithItemId(item.getId()))
		{
			player.sendPacket(ActionFailed.STATIC_PACKET);
			return null;
		}
		if (skillLevel < template.getCrystalTypePlus().getLevel())
		{
			player.sendPacket(SystemMessageId.YOU_MAY_NOT_CRYSTALLIZE_THIS_ITEM_YOUR_CRYSTALLIZATION_SKILL_LEVEL_IS_TOO_LOW);
			player.sendPacket(ActionFailed.STATIC_PACKET);
			return null;
		}
		return item;
	}

	private static final class Estimate extends ClientPacket
	{
		private int _objectId;
		private long _count;

		@Override
		protected void readImpl()
		{
			_objectId = readInt();
			_count = readLong();
		}

		@Override
		protected void runImpl()
		{
			final Player player = getPlayer();
			if ((player == null) || (_count < 1))
			{
				return; // A zero count is refused for real (with the native illegal-action rule) on confirmation.
			}
			final Item item = crystallizable(player, _objectId);
			if (item != null)
			{
				// Interlude crystallization always gives the grade crystal of the item, enchant bonus included.
				player.sendPacket(new Estimation(item.getTemplate().getCrystalItemId(), item.getCrystalCount()));
			}
		}
	}

	private static final class Cancel extends ClientPacket
	{
		@Override
		protected void readImpl()
		{
		}

		@Override
		protected void runImpl()
		{
			// Nothing is pending on this server: the preview keeps no state.
		}
	}

	/** FE:E1 ExGetCrystalizingEstimation: d count, then per reward d itemId, Q count, f chance (percent). */
	public static final class Estimation extends P110ServerPacket
	{
		private final int _crystalId;
		private final long _crystalCount;

		public Estimation(int crystalId, long crystalCount)
		{
			_crystalId = crystalId;
			_crystalCount = crystalCount;
		}

		@Override
		public void writeImpl(GameClient client, WritableBuffer buffer)
		{
			buffer.writeByte(0xFE);
			buffer.writeShort(0xE1);
			buffer.writeInt(1);
			buffer.writeInt(_crystalId);
			buffer.writeLong(_crystalCount);
			buffer.writeDouble(100);
		}
	}
}
