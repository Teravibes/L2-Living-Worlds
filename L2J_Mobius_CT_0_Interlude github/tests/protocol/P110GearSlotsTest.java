package org.l2jmobius.gameserver.network;

import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import org.l2jmobius.commons.network.ResourcePool;
import org.l2jmobius.commons.network.internal.ArrayPacketBuffer;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.Armor;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.enums.ItemLocation;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;
import static org.l2jmobius.gameserver.network.P110Nov30Test.*;

/** Bracelet, talisman and belt slots on a detached inventory: equip rules, client unequip, P110 wire. */
public final class P110GearSlotsTest
{
	static int checks;
	static int object = 20000;
	static Player p;

	static void verify(boolean ok, String message)
	{
		checks++;
		if (!ok)
		{
			throw new AssertionError(message);
		}
	}

	static Item item(int id, String bodyPart)
	{
		final var set = new StatSet();
		set.set("item_id", id);
		set.set("name", "Slot fixture");
		set.set("bodypart", bodyPart);
		set.set("weight", 0);
		final var item = new Item(object++, new Armor(set));
		item.setOwnerId(p.getObjectId());
		item.setItemLocation(ItemLocation.INVENTORY);
		p.getInventory().getItems().add(item);
		return item;
	}

	/** The item worn in talisman slot n (1 to 6). */
	static Item deco(int n)
	{
		return p.getInventory().getPaperdollItem(Inventory.PAPERDOLL_DECO1 + n - 1);
	}

	static byte[] mask(int mask)
	{
		return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(mask).array();
	}

	static ArrayPacketBuffer buffer()
	{
		return new ArrayPacketBuffer(new ResourcePool(), P110GearSlotsTest.class);
	}

	/** The UserInfo byte that tells the client how many talisman slots are open. */
	static int openSlotsOnWire() throws Exception
	{
		final var b = buffer();
		P110ActorPackets.write(new UserInfo(p), null, b);
		int position = 18;
		for (int block = 0; block < 17; block++)
		{
			position += b.readShort(position);
		}
		verify(b.readShort(position) == 9, "not at the SLOTS block");
		return b.readByte(position + 2);
	}

	public static void main(String[] args) throws Exception
	{
		final var pf = ThreadPool.class.getDeclaredField("SCHEDULED_POOL");
		pf.setAccessible(true);
		final var pool = new ScheduledThreadPoolExecutor(1);
		pf.set(null, pool);
		try
		{
			final var factory = Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");
			factory.setAccessible(true);
			org.l2jmobius.gameserver.config.FloodProtectorConfig.FLOOD_PROTECTOR_USE_ITEM = new org.l2jmobius.gameserver.util.FloodProtectorSettings("UseItem");
			p = (Player) factory.invoke(null);
			p.getStatus().disableRegeneration();
			final var c = new Recorder(p);
			final var inventory = p.getInventory();

			// The bracelet's passive skill, stood in for by its real effect: item 9100 + n opens n slots.
			inventory.addPaperdollListener(new Inventory.PaperdollListener()
			{
				private void effect(Item item, boolean start)
				{
					try
					{
						final var set = new StatSet();
						set.set("name", "TalismanSlot");
						final var params = new StatSet();
						params.set("slots", item.getId() - 9100);
						final var effect = new handlers.skill.effects.TalismanSlot(null, null, set, params);
						if (start)
						{
							effect.onStart(p, p, null);
						}
						else
						{
							effect.onExit(p, p, null);
						}
					}
					catch (Exception e)
					{
						throw new AssertionError(e);
					}
				}

				@Override
				public void notifyEquiped(int slot, Item item, Inventory owner)
				{
					if (slot == Inventory.PAPERDOLL_RBRACELET)
					{
						effect(item, true);
					}
				}

				@Override
				public void notifyUnequiped(int slot, Item item, Inventory owner)
				{
					if (slot == Inventory.PAPERDOLL_RBRACELET)
					{
						effect(item, false);
					}
				}
			});

			verify(BodyPart.fromName("rbracelet") == BodyPart.R_BRACELET && BodyPart.fromName("talisman") == BodyPart.DECO && BodyPart.fromName("deco1") == BodyPart.DECO && BodyPart.fromName("waist") == BodyPart.BELT && BodyPart.fromName("lbracelet") == BodyPart.L_BRACELET, "names");

			// No bracelet, no talisman.
			final var first = item(9001, "talisman");
			p.useEquippableItem(first, false);
			verify(inventory.getTalismanSlots() == 0 && !first.isEquipped() && deco(1) == null && openSlotsOnWire() == 0, "talisman worn with no open slot");

			final var three = item(9103, "rbracelet");
			p.useEquippableItem(three, false);
			verify(inventory.getPaperdollItem(Inventory.PAPERDOLL_RBRACELET) == three && openSlotsOnWire() == 3, "bracelet");
			final var second = item(9002, "talisman");
			final var third = item(9003, "talisman");
			p.useEquippableItem(first, false);
			p.useEquippableItem(second, false);
			p.useEquippableItem(third, false);
			verify(deco(1) == first && deco(2) == second && deco(3) == third && deco(4) == null, "first free open slot");

			// The same talisman replaces the worn copy; with every slot full another one replaces the first.
			final var secondAgain = item(9002, "talisman");
			p.useEquippableItem(secondAgain, false);
			verify(deco(2) == secondAgain && !second.isEquipped(), "same talisman");
			final var fourth = item(9004, "talisman");
			p.useEquippableItem(fourth, false);
			verify(deco(1) == fourth && !first.isEquipped() && deco(4) == null, "full");

			// Using a worn talisman takes off that one.
			p.useEquippableItem(third, false);
			verify(deco(3) == null && deco(1) == fourth && deco(2) == secondAgain, "use took off the wrong talisman");
			p.useEquippableItem(third, false);

			// Dragging talisman 3 off takes off talisman 3.
			verify(P110TransactionInput.unequipSlot(0x400000) == Inventory.PAPERDOLL_DECO1 && P110TransactionInput.unequipSlot(0x8000000) == Inventory.PAPERDOLL_DECO6 && P110TransactionInput.unequipSlot(0x10000000) == Inventory.PAPERDOLL_BELT, "masks");
			c.clear();
			route(c, 0x16, mask(0x400000 << 2)).run();
			verify(c.errors.isEmpty() && deco(3) == null && !third.isEquipped() && deco(1) == fourth && deco(2) == secondAgain, "drag " + c.errors);
			p.useEquippableItem(third, false);

			final var belt = item(9010, "belt");
			final var left = item(9011, "lbracelet");
			p.useEquippableItem(belt, false);
			p.useEquippableItem(left, false);

			// Wire order after HAIR2: right bracelet, left bracelet, six talismans, belt.
			final var b = buffer();
			P110ActorPackets.equipment(p).writeImpl(c, b);
			final Item[] wire = { three, left, fourth, secondAgain, third, null, null, null, belt };
			for (int i = 17; i < 33; i++)
			{
				final Item expected = (i - 17) < wire.length ? wire[i - 17] : null;
				verify(b.readInt(14 + (i * 22) + 2) == (expected == null ? 0 : expected.getObjectId()), "wire slot " + i);
			}

			// A smaller bracelet keeps what still fits; a bigger one keeps everything; none takes all off.
			final var two = item(9102, "rbracelet");
			c.clear();
			p.useEquippableItem(two, false);
			verify(deco(1) == fourth && deco(2) == secondAgain && deco(3) == null && !third.isEquipped() && third.getItemLocation() == ItemLocation.INVENTORY, "swap to smaller");
			final var six = item(9106, "rbracelet");
			p.useEquippableItem(six, false);
			verify(deco(1) == fourth && deco(2) == secondAgain && openSlotsOnWire() == 6, "swap to bigger");
			p.useEquippableItem(six, false);
			verify(deco(1) == null && deco(2) == null && !fourth.isEquipped() && !secondAgain.isEquipped() && openSlotsOnWire() == 0 && belt.isEquipped(), "bracelet off");

			// Loading: a talisman keeps its saved slot, and goes to the bag if no slot is open for it.
			first.setItemLocation(ItemLocation.PAPERDOLL, Inventory.PAPERDOLL_DECO3);
			inventory.equipItem(first);
			verify(!first.isEquipped() && deco(3) == null, "ghost talisman");
			p.useEquippableItem(three, false);
			first.setItemLocation(ItemLocation.PAPERDOLL, Inventory.PAPERDOLL_DECO3);
			inventory.equipItem(first);
			verify(deco(3) == first && deco(1) == null, "saved slot lost");

			// Destroying the worn bracelet: the talisman that comes off is in the update the client gets.
			c.clear();
			final int worn = first.getObjectId();
			inventory.destroyItem(org.l2jmobius.gameserver.model.item.enums.ItemProcessType.DESTROY, inventory.getPaperdollItem(Inventory.PAPERDOLL_RBRACELET), p, null);
			p.flushInventoryUpdate();
			verify(!first.isEquipped() && deco(3) == null, "destroyed bracelet kept its talisman");
			boolean told = false;
			for (int i = 0; i < c.packets.size(); i++)
			{
				if (c.packets.get(i) instanceof InventoryUpdate)
				{
					final var frame = ByteBuffer.wrap(c.frames.get(i)).order(ByteOrder.LITTLE_ENDIAN);
					for (int at = 0; at <= (frame.limit() - 21); at++)
					{
						told |= (frame.getInt(at) == worn) && (frame.getShort(at + 19) == 0); // object id, then "equipped" 19 bytes on
					}
				}
			}
			verify(told, "client not told the talisman came off");

			// The Interlude try-on window still announces 17 slots.
			final var preview = buffer();
			new ShopPreviewInfo(Map.of()).writeImpl(c, preview);
			final int length = preview.position();
			boolean seventeen = false;
			for (int at = 0; at <= (length - 4); at++)
			{
				seventeen |= preview.readInt(at) == 17;
			}
			verify(seventeen && length <= 72, "preview count");

			// Without the Classic client (Interlude, Fermata, bots) none of this can be equipped.
			field(c, "_protocolProfile", ProtocolProfile.INTERLUDE_746);
			final var refused = item(9020, "belt");
			inventory.setPaperdollItem(Inventory.PAPERDOLL_BELT, null);
			c.clear();
			p.useEquippableItem(refused, false);
			verify(!refused.isEquipped() && inventory.getPaperdollItem(Inventory.PAPERDOLL_BELT) == null, "Interlude equipped a belt");
			System.out.println("PASS bracelet, talisman and belt slots: " + checks + " checks");
		}
		finally
		{
			pool.shutdownNow();
		}
	}
}
