package org.l2jmobius.gameserver.network.protocol.classic110;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;
import java.util.Collection;
import java.util.List;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.holders.ItemInfo;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.holders.TradeItem;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Complete CT0 direct-trade reply family, with P110 masked item rows. */
public final class P110TradePackets
{
	private P110TradePackets() {}
	@SuppressWarnings("unchecked")
	public static boolean write(ServerPacket packet, GameClient client, WritableBuffer buffer)
	{
		switch (packet)
		{
			case SendTradeRequest request -> {buffer.writeByte(0x70);buffer.writeInt(intValue(request,"_senderId"));}
			case TradeDone done -> {buffer.writeByte(0x1C);buffer.writeInt(intValue(done,"_num"));}
			case TradeOtherDone ignored -> buffer.writeByte(0x82);
			case TradeOwnAdd added -> {buffer.writeByte(0x1A);buffer.writeShort(1);P110ItemPackets.writeItem(new ItemInfo((TradeItem)value(added,"_item")),buffer);}
			case TradeOtherAdd added -> {buffer.writeByte(0x1B);buffer.writeShort(1);P110ItemPackets.writeItem(new ItemInfo((TradeItem)value(added,"_item")),buffer);}
			case TradeUpdate update ->
			{
				final List<Item> inventory=List.copyOf((Collection<Item>)value(update,"_items"));
				final List<TradeItem> offered=List.copyOf((Collection<TradeItem>)value(update,"_tradeItems"));
				buffer.writeByte(0x81);buffer.writeShort(offered.size());
				for(TradeItem item:offered)
				{
					int available=inventory.stream().filter(i->i.getObjectId()==item.getObjectId()).mapToInt(Item::getCount).findFirst().orElse(0)-item.getCount();
					buffer.writeShort(available>0 && item.getItem().isStackable()?3:2);
					P110ItemPackets.writeItem(new ItemInfo(item),buffer);
				}
			}
			case TradeStart start ->
			{
				final Player player=(Player)value(start,"_player");
				final var trade=player.getActiveTradeList();
				final Player partner=trade==null?null:trade.getPartner();
				if(partner==null){buffer.writeByte(0x1C);buffer.writeInt(0);break;}
				int mask=0;
				if(player.getFriendList().contains(partner.getObjectId()))mask|=1;
				if(player.getClanId()>0 && player.getClanId()==partner.getClanId())mask|=2;
				if(player.getAllyId()>0 && player.getAllyId()==partner.getAllyId())mask|=8;
				if(partner.isGM())mask|=16;
				final List<Item> items=List.copyOf((Collection<Item>)value(start,"_itemList"));
				buffer.writeByte(0x14);buffer.writeInt(partner.getObjectId());buffer.writeByte(mask);
				if((mask&16)==0)buffer.writeByte(partner.getLevel());
				buffer.writeShort(items.size());
				for(Item item:items)P110ItemPackets.writeItem(new ItemInfo(item),buffer);
			}
			default -> {return false;}
		}
		return true;
	}
}
