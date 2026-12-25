package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.Arrays;
import org.l2jmobius.commons.network.ResourcePool;
import org.l2jmobius.commons.network.internal.ArrayPacketBuffer;
import org.l2jmobius.gameserver.model.actor.enums.creature.Race;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerAppearance;

public class P110ActorTest
{
	private static void check(boolean condition, String message)
	{
		if (!condition)
		{
			throw new AssertionError(message);
		}
	}

	public static void main(String[] args)
	{
		final int[] nativeSlots = { 0, 2, 1, 3, 5, 4, 6, 7, 8, 9, 10, 11, 12, 13, 7, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32 };
		for (int i = 0; i < 33; i++)
		{
			check(P110ActorPackets.equipmentSlot(i) == ((i < nativeSlots.length) ? nativeSlots[i] : -1), "slot " + i);
		}
		// Generated NPC appearance can be exercised without booting managers or connecting a database.
		final FakePlayerAppearance look = new FakePlayerAppearance().setRace(Race.DWARF).setFemale(true)
			.setPlayerClass(PlayerClass.WARSMITH).setWeapon(1003, 1004).setArmor(1002, 1006, 1007, 1005, 1008, 1009)
			.setHairStyle(3).setHairColor(2).setFace(1).setTitle("Vendor").setStore(3, "Buying").setWeaponEnchantLevel(9);
		final var face = P110CharacterAppearance.generated(look);
		final var buffer = new ArrayPacketBuffer(new ResourcePool(), P110ActorTest.class);
		face.writeModel(buffer);
		check(buffer.position() == 55, "race H, sex C, base class D and twelve item IDs");
		check(buffer.readShort(0) == Race.DWARF.ordinal() && buffer.readByte(2) == 1, "generated race/sex");
		check(buffer.readInt(3) == 53 && face.activeClass() == 57, "root dwarf and active warsmith");
		final int[] ids = {0, 1002, 1003, 1004, 1005, 1006, 1007, 1008, 1009, 1003, 0, 0};
		for (int i = 0; i < ids.length; i++)
		{
			check(buffer.readInt(7 + i * 4) == ids[i], "generated visible item " + i);
		}
		check(face.title().equals("Vendor") && face.sitting() && face.store() == 3 && face.enchant() == 9, "native shop and title");
		check(Arrays.equals(P110ActorPackets.abnormalIds(0x84100041, 0, true), new int[] {1, 7, 21, 32}), "skip unsupported blind, deduplicate stealth");
		System.out.println("P110 actor appearance, equipment slot and visual effect fixtures passed");
	}
}
