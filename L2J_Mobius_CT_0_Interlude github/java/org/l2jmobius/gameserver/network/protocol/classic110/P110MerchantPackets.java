package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.serverpackets.SellList;

/** Classic merchant window lifecycle around the unchanged native transactions. */
public final class P110MerchantPackets
{
	private P110MerchantPackets()
	{
	}

	/** The Classic buy pane opens and clears the window; the sell pane must follow it. */
	public static P110ServerPacket openSell(SellList list)
	{
		final int money = P110Fields.intValue(list, "_money");
		return new P110ServerPacket()
		{
			@Override public void writeImpl(GameClient client, WritableBuffer buffer)
			{
				P110GameplayPackets.opcode(buffer, 0xFEB8);
				buffer.writeInt(0);
				buffer.writeLong(money);
				buffer.writeInt(0); // Native Interlude SellList uses list ID zero.
				buffer.writeInt(client.getPlayer() == null ? 0 : client.getPlayer().getInventory().getNonQuestSize());
				buffer.writeShort(0); // Selling must not expose an unrelated buylist.
			}
		};
	}

	public static P110ServerPacket sellPane(SellList list, boolean done)
	{
		return new P110ServerPacket()
		{
			@Override public void writeImpl(GameClient client, WritableBuffer buffer)
			{
				try
				{
					P110ItemPackets.sell(list, client, buffer, done);
				}
				catch (Exception error)
				{
					throw new IllegalStateException("Cannot encode Classic merchant inventory", error);
				}
			}
		};
	}

	/** Called only after a native buy/sell has completed its normal validations and mutations. */
	public static void transactionComplete(Player player)
	{
		final GameClient client = player.getClient();
		if ((client != null) && (client.getProtocolProfile() == ProtocolProfile.CLASSIC_110))
		{
			player.sendPacket(sellPane(new SellList(player), true));
		}
	}

	public static ClientPacket closeRequest()
	{
		return new ClientPacket()
		{
			@Override protected void readImpl()
			{
			}

			@Override protected void runImpl()
			{
				final Player player = getPlayer();
				if ((player != null) && !player.isInventoryDisabled())
				{
					player.sendItemList(false);
				}
			}
		};
	}
}
