package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.skill.EffectScope;
import org.l2jmobius.gameserver.model.item.Armor;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.enums.ItemLocation;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.model.stats.functions.FuncTemplate;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.*;
import org.l2jmobius.gameserver.network.serverpackets.*;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;
import static org.l2jmobius.gameserver.network.P110Nov30Test.*;
import static org.l2jmobius.gameserver.network.P110GearSlotsTest.*;

/** Brooch and jewel slots on a detached inventory: equip rules, one jewel level per family, client unequip, P110 wire. */
public final class P110BroochSlotsTest
{
	static int checks;
	static int object = 40000;
	/** A test-only jewel family skill: level n adds 100 * n max HP. */
	static final int FAMILY = 99002;
	/** A test-only brooch skill: level n opens n jewel slots through the real JewelSlot effect. */
	static final int BROOCH_SKILL = 99001;
	static Player p;

	static void verify(boolean ok, String message)
	{
		checks++;
		if (!ok)
		{
			throw new AssertionError(message);
		}
	}

	static Item item(int id, String bodyPart, String skill)
	{
		final var set = new StatSet();
		set.set("item_id", id);
		set.set("name", "Brooch fixture");
		set.set("bodypart", bodyPart);
		set.set("weight", 0);
		if (skill != null)
		{
			set.set("item_skill", skill);
		}
		final var item = new Item(object++, new Armor(set));
		item.setOwnerId(p.getObjectId());
		item.setItemLocation(ItemLocation.INVENTORY);
		p.getInventory().getItems().add(item);
		return item;
	}

	static Item brooch(int slots)
	{
		return item(9100 + slots, "brooch", slots == 0 ? null : BROOCH_SKILL + "-" + slots);
	}

	/** The item worn in jewel slot n (1 to 6). */
	static Item jewel(int n)
	{
		return p.getInventory().getPaperdollItem(Inventory.PAPERDOLL_JEWEL1 + n - 1);
	}

	static int worn()
	{
		int count = 0;
		for (int n = 1; n <= 6; n++)
		{
			count += jewel(n) == null ? 0 : 1;
		}
		return count;
	}

	/** The UserInfo byte that tells the client how many jewel slots are open. */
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
		return b.readByte(position + 3);
	}

	static byte[] bytes(ServerPacket packet, GameClient client) throws Exception
	{
		final var b = buffer();
		final var write = packet.getClass().getDeclaredMethod("writeImpl", GameClient.class, org.l2jmobius.commons.network.WritableBuffer.class);
		write.setAccessible(true);
		write.invoke(packet, client, b);
		final var out = new byte[b.position()];
		for (int i = 0; i < out.length; i++)
		{
			out[i] = b.readByte(i);
		}
		return out;
	}

	@SuppressWarnings("unchecked")
	static void registerSkills() throws Exception
	{
		final var field = SkillData.class.getDeclaredField("_skillsByHash");
		field.setAccessible(true);
		final var skills = (Map<Integer, Skill>) field.get(SkillData.getInstance());
		for (int slots = 1; slots <= 6; slots++)
		{
			final var set = new StatSet();
			set.set("skill_id", BROOCH_SKILL);
			set.set("level", slots);
			set.set("name", "Test Brooch");
			set.set("operateType", "P");
			final var skill = new Skill(set);
			final var effect = new StatSet();
			effect.set("name", "JewelSlot");
			final var params = new StatSet();
			params.set("slots", slots);
			skill.addEffect(EffectScope.PASSIVE, new handlers.skill.effects.JewelSlot(null, null, effect, params));
			skills.put(SkillData.getSkillHashCode(skill), skill);
		}
		for (int level : new int[] { 2, 5 })
		{
			final var set = new StatSet();
			set.set("skill_id", FAMILY);
			set.set("level", level);
			set.set("name", "Test Jewel");
			set.set("operateType", "P");
			final var skill = new Skill(set);
			skill.attach(new FuncTemplate(null, null, "add", -1, Stat.MAX_HP, 100 * level));
			skills.put(SkillData.getSkillHashCode(skill), skill);
		}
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
			P110GearSlotsTest.p = p; // its item() is not used, its buffer() and mask() are
			p.getStatus().disableRegeneration();
			final var c = new Recorder(p);
			final var inventory = p.getInventory();
			registerSkills();

			// Saved slot numbers keep their meaning; the new ones follow the belt.
			verify(Inventory.PAPERDOLL_UNDER == 0 && Inventory.PAPERDOLL_HAIR2 == 16 && Inventory.PAPERDOLL_RBRACELET == 17 && Inventory.PAPERDOLL_DECO1 == 19 && Inventory.PAPERDOLL_DECO6 == 24 && Inventory.PAPERDOLL_BELT == 25, "old slots moved");
			verify(Inventory.PAPERDOLL_BROOCH == 26 && Inventory.PAPERDOLL_JEWEL1 == 27 && Inventory.PAPERDOLL_JEWEL6 == 32 && Inventory.PAPERDOLL_TOTALSLOTS == 33, "new slots");
			verify(BodyPart.fromName("brooch") == BodyPart.BROOCH && BodyPart.fromName("brooch_jewel") == BodyPart.BROOCH_JEWEL && BodyPart.fromPaperdollSlot(Inventory.PAPERDOLL_JEWEL6) == BodyPart.BROOCH_JEWEL, "names");

			// Open slots 0 to 6.
			final var jewels = new ArrayList<Item>();
			for (int i = 0; i < 7; i++)
			{
				jewels.add(item(9001 + i, "brooch_jewel", null));
			}
			p.useEquippableItem(jewels.get(0), false);
			verify(!jewels.get(0).isEquipped() && worn() == 0, "jewel worn with no brooch");
			for (int slots = 0; slots <= 6; slots++)
			{
				final var brooch = brooch(slots);
				p.useEquippableItem(brooch, false);
				verify(brooch.isEquipped() && inventory.getBroochJewelSlots() == slots && openSlotsOnWire() == slots, "open " + slots);
				jewels.forEach(j -> p.useEquippableItem(j, false));
				verify(worn() == slots, "worn " + worn() + " of " + slots);
				verify(slots == 0 || jewel(1) == jewels.get(6), "a full brooch replaces the first jewel");
				p.useEquippableItem(brooch, false);
				verify(!brooch.isEquipped() && worn() == 0 && openSlotsOnWire() == 0 && jewels.stream().noneMatch(Item::isEquipped), "brooch off " + slots);
			}

			// Same jewel replaces its worn copy; using a worn one takes that one off.
			final var three = brooch(3);
			p.useEquippableItem(three, false);
			final var first = jewels.get(0);
			final var second = jewels.get(1);
			final var third = jewels.get(2);
			p.useEquippableItem(first, false);
			p.useEquippableItem(second, false);
			p.useEquippableItem(third, false);
			final var secondAgain = item(9002, "brooch_jewel", null);
			p.useEquippableItem(secondAgain, false);
			verify(jewel(2) == secondAgain && !second.isEquipped(), "same jewel");
			p.useEquippableItem(third, false);
			verify(jewel(3) == null && jewel(1) == first && jewel(2) == secondAgain, "use took off the wrong jewel");
			p.useEquippableItem(third, false);

			// The client names jewel slot n with BROOCH_JEWEL's bit plus n - 1; 3 to 6 are above 32 bits.
			for (int n = 0; n < 6; n++)
			{
				final var one = ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putLong(0x40000000L << n).array();
				verify(P110TransactionInput.unequipSlot(one) == Inventory.PAPERDOLL_JEWEL1 + n, "mask of jewel " + (n + 1));
			}
			verify(P110TransactionInput.unequipSlot(0x20000000) == Inventory.PAPERDOLL_BROOCH, "brooch mask");
			c.clear();
			route(c, 0x16, ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putLong(0x40000000L << 2).array()).run();
			verify(c.errors.isEmpty() && jewel(3) == null && !third.isEquipped() && jewel(1) == first && jewel(2) == secondAgain, "drag " + c.errors);
			p.useEquippableItem(third, false);

			// Wire order after the belt: brooch, six jewels.
			final var b = buffer();
			P110ActorPackets.equipment(p).writeImpl(c, b);
			final Item[] wire = { three, first, secondAgain, third, null, null, null };
			for (int i = 0; i < wire.length; i++)
			{
				verify(b.readInt(14 + ((26 + i) * 22) + 2) == (wire[i] == null ? 0 : wire[i].getObjectId()), "wire slot " + (26 + i));
			}

			// A smaller brooch keeps what still fits.
			final var two = brooch(2);
			p.useEquippableItem(two, false);
			verify(jewel(1) == first && jewel(2) == secondAgain && jewel(3) == null && !third.isEquipped() && third.getItemLocation() == ItemLocation.INVENTORY, "swap to smaller");
			p.useEquippableItem(three, false);
			verify(worn() == 2 && openSlotsOnWire() == 3, "swap to bigger");

			// Loading: a jewel keeps its saved slot, and goes to the bag if no slot is open for it.
			p.useEquippableItem(three, false);
			first.setItemLocation(ItemLocation.PAPERDOLL, Inventory.PAPERDOLL_JEWEL3);
			inventory.equipItem(first);
			verify(!first.isEquipped() && worn() == 0, "ghost jewel");
			three.setItemLocation(ItemLocation.PAPERDOLL, Inventory.PAPERDOLL_BROOCH);
			inventory.equipItem(three);
			first.setItemLocation(ItemLocation.PAPERDOLL, Inventory.PAPERDOLL_JEWEL3);
			inventory.equipItem(first);
			verify(jewel(3) == first && jewel(1) == null, "saved slot lost");

			// Destroying the worn brooch: the jewel that comes off is in the update the client gets.
			c.clear();
			inventory.destroyItem(org.l2jmobius.gameserver.model.item.enums.ItemProcessType.DESTROY, three, p, null);
			p.flushInventoryUpdate();
			verify(!first.isEquipped() && worn() == 0 && c.packets.stream().anyMatch(x -> x instanceof InventoryUpdate), "destroyed brooch kept its jewel");

			// One family, two levels: the highest worn one counts, whatever the order.
			p.useEquippableItem(brooch(6), false);
			final var low = item(9008, "brooch_jewel", FAMILY + "-2");
			final var high = item(9009, "brooch_jewel", FAMILY + "-5");
			final int none = p.getMaxHp();
			p.useEquippableItem(low, false);
			final int lowHp = p.getMaxHp();
			p.useEquippableItem(low, false);
			p.useEquippableItem(high, false);
			final int highHp = p.getMaxHp();
			p.useEquippableItem(high, false);
			verify(none < lowHp && lowHp < highHp && p.getMaxHp() == none && p.getSkillLevel(FAMILY) <= 0, "fixture levels " + none + " " + lowHp + " " + highHp);
			for (Item[] on : new Item[][] { { low, high }, { high, low } })
			{
				for (Item off : new Item[] { low, high })
				{
					p.useEquippableItem(on[0], false);
					p.useEquippableItem(on[1], false);
					verify(low.isEquipped() && high.isEquipped() && p.getSkillLevel(FAMILY) == 5 && p.getMaxHp() == highHp, "both worn " + on[0].getId() + " first: " + p.getSkillLevel(FAMILY) + " " + p.getMaxHp());
					final var chest = item(9010, "chest", null);
					p.useEquippableItem(chest, false);
					p.useEquippableItem(chest, false);
					verify(p.getSkillLevel(FAMILY) == 5, "other armor changed the jewel level");
					final var other = off == low ? high : low;
					p.useEquippableItem(off, false);
					verify(p.getSkillLevel(FAMILY) == (other == high ? 5 : 2) && p.getMaxHp() == (other == high ? highHp : lowHp), "after taking off " + off.getId());
					p.useEquippableItem(other, false);
					verify(p.getSkillLevel(FAMILY) <= 0 && p.getMaxHp() == none, "bonus left behind");
				}
			}

			// Taking the brooch off with two levels worn leaves no bonus behind.
			final var both = inventory.getPaperdollItem(Inventory.PAPERDOLL_BROOCH);
			p.useEquippableItem(high, false);
			p.useEquippableItem(low, false);
			p.useEquippableItem(both, false);
			verify(!low.isEquipped() && !high.isEquipped() && p.getSkillLevel(FAMILY) <= 0 && p.getMaxHp() == none, "brooch off left a jewel bonus");
			p.useEquippableItem(both, false);

			// Without the Classic client nothing here can be equipped, and its packets do not change.
			final var sixth = inventory.getPaperdollItem(Inventory.PAPERDOLL_BROOCH);
			p.useEquippableItem(first, false);
			field(c, "_protocolProfile", ProtocolProfile.INTERLUDE_746);
			final var withJewel = bytes(new CharInfo(p, false), c);
			final var withJewelSelf = bytes(new UserInfo(p), c);
			inventory.setPaperdollItem(Inventory.PAPERDOLL_JEWEL1, null);
			inventory.setPaperdollItem(Inventory.PAPERDOLL_BROOCH, null);
			verify(Arrays.equals(withJewel, bytes(new CharInfo(p, false), c)) && Arrays.equals(withJewelSelf, bytes(new UserInfo(p), c)), "Archive packets changed");
			c.clear();
			p.useEquippableItem(sixth, false);
			p.useEquippableItem(first, false);
			verify(!sixth.isEquipped() && !first.isEquipped(), "Interlude equipped a brooch or jewel");
			System.out.println("PASS brooch and jewel slots: " + checks + " checks");
		}
		finally
		{
			pool.shutdownNow();
		}
	}
}
