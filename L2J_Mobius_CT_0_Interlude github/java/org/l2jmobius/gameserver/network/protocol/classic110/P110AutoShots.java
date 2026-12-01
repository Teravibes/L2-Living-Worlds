package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.RequestAutoSoulShot;
import org.l2jmobius.gameserver.network.serverpackets.ExAutoSoulShot;

/** Classic's four shot categories wrap the native Interlude autoshot state. */
public final class P110AutoShots
{
	private P110AutoShots() { }

	public static int category(int id)
	{
		if (id == 1835 || id == 5789 || id >= 1463 && id <= 1467) return 1;
		if (id >= 2509 && id <= 2514 || id >= 3947 && id <= 3952 || id == 5790) return 2;
		if (id == 6645 || id == 20332) return 3;
		if (id == 6646 || id == 6647 || id == 20333 || id == 20334) return 4;
		final var item = ItemData.getInstance().getTemplate(id);
		if (item == null) return 0;
		return switch (item.getDefaultAction())
		{
			case SOULSHOT -> 1;
			case SPIRITSHOT -> 2;
			case SUMMON_SOULSHOT -> 3;
			case SUMMON_SPIRITSHOT -> 4;
			default -> 0;
		};
	}

	public static byte[] normalize(byte[] body)
	{
		if (body.length != 12) throw new IllegalArgumentException("Invalid Classic autoshot length: bytes=" + body.length);
		final var input = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		final int id = input.getInt(), enabled = input.getInt(), slot = input.getInt();
		if (id < 1 || enabled < 0 || enabled > 3 || slot < 0 || slot > 4) throw new IllegalArgumentException("Invalid Classic autoshot fields: item=" + id + " state=" + enabled + " selector=" + slot);
		final int category = category(id);
		// The client selector is UI metadata, not an authorization rule for the item.
		// The donor accepts it independently; the native inventory and item action select the shot.
		if (category == 0) throw new IllegalArgumentException("Invalid Classic shot item: item=" + id + " state=" + enabled + " selector=" + slot);
		// Popup selection adds bit 1; bit 0 still determines automatic use (1 and 3 are active).
		return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(id).putInt(enabled & 1).array();
	}

	/** Use native authorization/recharge with one selected item per Classic shot category. */
	public static RequestAutoSoulShot request()
	{
		return new Request();
	}

	private static final class Request extends RequestAutoSoulShot
	{
		@Override
		protected void runImpl()
		{
			final var player = getPlayer();
			final int id = P110Fields.intValue(this, "_itemId");
			if (player == null || P110Fields.intValue(this, "_type") != 1)
			{
				super.runImpl();
				return;
			}
			final int selectedCategory = category(id);
			final var previous = player.getAutoSoulShot().stream()
				.filter(old -> category(old) == selectedCategory).toList();
			// Remove competitors before native first-charge; otherwise both magic shots can fire.
			previous.forEach(player::removeAutoSoulShot);
			try
			{
				super.runImpl();
			}
			finally
			{
				// A refused request must not disable the owner's existing choice.
				if (!player.getAutoSoulShot().contains(id)) previous.forEach(player::addAutoSoulShot);
			}
		}
	}

	/** Advertise available shots without enabling them or changing the native selection. */
	public static void synchronize(GameClient client)
	{
		final var player = client.getPlayer();
		if (player == null) return;
		final var weapon = player.getActiveWeaponItem();
		if (weapon == null || weapon == player.getFistsWeaponItem()) return;
		final Item[] selected = new Item[4];
		for (Item item : player.getInventory().getItems())
		{
			// Classify authored shot actions only; avoid catalog lookups for unrelated inventory items.
			final var action = item.getTemplate().getDefaultAction();
			if (action != org.l2jmobius.gameserver.model.item.type.ActionType.SOULSHOT && action != org.l2jmobius.gameserver.model.item.type.ActionType.SPIRITSHOT && action != org.l2jmobius.gameserver.model.item.type.ActionType.SUMMON_SOULSHOT && action != org.l2jmobius.gameserver.model.item.type.ActionType.SUMMON_SPIRITSHOT) continue;
			final int slot = category(item.getId());
			if (slot == 0 || item.getCount() <= 0 || slot <= 2 && item.getTemplate().getCrystalType() != weapon.getCrystalTypePlus()) continue;
			final Item previous = selected[slot - 1];
			if (previous == null || player.getAutoSoulShot().contains(item.getId()) || !player.getAutoSoulShot().contains(previous.getId()) && item.getId() < previous.getId()) selected[slot - 1] = item;
		}
		for (Item item : selected)
		{
			if (item != null) client.sendPacket(new ExAutoSoulShot(item.getId(), player.getAutoSoulShot().contains(item.getId()) ? 1 : 0));
		}
	}
}
