package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.Arrays;
import java.util.List;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.Henna;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;

/** Classic dye menus/previews retain native costs, classes and stat calculations. */
final class P110HennaPackets
{
	private P110HennaPackets() { }
	@SuppressWarnings("unchecked")
	static boolean write(ServerPacket packet, GameClient client, WritableBuffer b)
	{
		if (packet instanceof HennaEquipList)
		{
			final Player p = (Player) value(packet, "_player");
			final List<Henna> rows = ((List<Henna>) value(packet, "_hennaEquipList")).stream()
				.filter(h -> p.getInventory().getItemByItemId(h.getDyeItemId()) != null).toList();
			list(p, rows, false, b); return true;
		}
		if (packet instanceof HennaRemoveList)
		{
			final Player p = (Player) value(packet, "_player");
			list(p, Arrays.stream(p.getHennaList()).filter(h -> h != null).toList(), true, b); return true;
		}
		if (packet instanceof HennaItemDrawInfo || packet instanceof HennaItemRemoveInfo)
		{
			preview((Player) value(packet, "_player"), (Henna) value(packet, "_henna"), packet instanceof HennaItemRemoveInfo, b);
			return true;
		}
		return false;
	}
	private static void list(Player p, List<Henna> rows, boolean remove, WritableBuffer b)
	{
		b.writeByte(remove ? 0xE6 : 0xEE); b.writeLong(p.getAdena()); b.writeInt(3); b.writeInt(rows.size());
		for (Henna h : rows)
		{
			b.writeInt(h.getDyeId()); b.writeInt(h.getDyeItemId());
			b.writeLong(remove ? h.getCancelCount() : h.getWearCount());
			b.writeLong(remove ? h.getCancelFee() : h.getWearFee());
			b.writeInt(h.isAllowedClass(p.getPlayerClass()));
		}
	}
	private static void preview(Player p, Henna h, boolean remove, WritableBuffer b)
	{
		b.writeByte(remove ? 0xE7 : 0xE4); b.writeInt(h.getDyeId()); b.writeInt(h.getDyeItemId());
		b.writeLong(remove ? h.getCancelCount() : h.getWearCount());
		b.writeLong(remove ? h.getCancelFee() : h.getWearFee());
		b.writeInt(h.isAllowedClass(p.getPlayerClass())); b.writeLong(p.getAdena());
		final int[] current = {p.getINT(), p.getSTR(), p.getCON(), p.getMEN(), p.getDEX(), p.getWIT()};
		final int[] delta = {h.getStatINT(), h.getStatSTR(), h.getStatCON(), h.getStatMEN(), h.getStatDEX(), h.getStatWIT()};
		for (int i = 0; i < current.length; i++) { b.writeInt(current[i]); b.writeShort(current[i] + (remove ? -delta[i] : delta[i])); }
		if (remove) { b.writeInt(0); b.writeShort(0); b.writeInt(0); b.writeShort(0); }
		b.writeInt(0);
	}
}
