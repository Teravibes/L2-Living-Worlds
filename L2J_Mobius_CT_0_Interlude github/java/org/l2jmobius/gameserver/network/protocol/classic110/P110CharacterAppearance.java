package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.enums.player.Sex;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerAppearance;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerHolder;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;

/** Visible character model, independent of whether Living World created a Player or an NPC. */
record P110CharacterAppearance(int race, boolean female, int rootClass, int activeClass, int[] gear,
	int hair, int color, int face, String title, int nameColor, int titleColor, boolean sitting, int store, int enchant)
{
	private static final int[] VISIBLE_SLOTS = {
		Inventory.PAPERDOLL_UNDER, Inventory.PAPERDOLL_HEAD, Inventory.PAPERDOLL_RHAND, Inventory.PAPERDOLL_LHAND,
		Inventory.PAPERDOLL_GLOVES, Inventory.PAPERDOLL_CHEST, Inventory.PAPERDOLL_LEGS, Inventory.PAPERDOLL_FEET,
		Inventory.PAPERDOLL_CLOAK, Inventory.PAPERDOLL_RHAND, Inventory.PAPERDOLL_HAIR, Inventory.PAPERDOLL_HAIR2
	};

	/** The lobby row sends the base class id and the P110 client does not know a custom class id: send the stock class it mirrors (the id itself for a stock class). In-world rows already send the root class. */
	static int visualBaseClass(int classId)
	{
		final PlayerClass playerClass = PlayerClass.forSaved(classId);
		return (playerClass == null) ? classId : playerClass.getMirror().getId();
	}

	static P110CharacterAppearance player(Player player, boolean gmSeeInvisible)
	{
		final var appearance = player.getAppearance();
		final int[] gear = new int[VISIBLE_SLOTS.length];
		for (int i = 0; i < gear.length; i++)
		{
			gear[i] = player.getInventory().getPaperdollItemDisplayId(VISIBLE_SLOTS[i]);
		}
		return new P110CharacterAppearance(player.getRace().ordinal(), appearance.isFemale(),
			player.getBaseTemplate().getPlayerClass().getRootClass().getId(), player.getPlayerClass().getId(), gear,
			player.getVisualHair(), player.getVisualHairColor(), player.getVisualFace(), gmSeeInvisible ? "Invisible" : appearance.getVisibleTitle(),
			appearance.getNameColor(), appearance.getTitleColor(), player.isSitting(), player.getPrivateStoreType().getId(),
			player.isMounted() ? 0 : player.getEnchantEffect());
	}

	static P110CharacterAppearance generated(FakePlayerAppearance look)
	{
		final int[] gear = { 0, look.getEquipHead(), look.getEquipRHand(), look.getEquipLHand(), look.getEquipGloves(),
			look.getEquipChest(), look.getEquipLegs(), look.getEquipFeet(), look.getEquipCloak(), look.getEquipRHand(),
			look.getEquipHair(), look.getEquipHair2() };
		return new P110CharacterAppearance(look.getRace().ordinal(), look.isFemale(), look.getPlayerClass().getRootClass().getId(),
			look.getPlayerClass().getId(), gear, look.getHairStyle(), look.getHairColor(), look.getFace(), look.getTitle(),
			look.getNameColor(), look.getTitleColor(), look.isSitting(), look.getPrivateStoreType(), look.getWeaponEnchantLevel());
	}

	static P110CharacterAppearance template(Npc npc, FakePlayerHolder holder)
	{
		final int[] gear = { 0, holder.getEquipHead(), holder.getEquipRHand(), holder.getEquipLHand(), holder.getEquipGloves(),
			holder.getEquipChest(), holder.getEquipLegs(), holder.getEquipFeet(), holder.getEquipCloak(), holder.getEquipRHand(),
			holder.getEquipHair(), holder.getEquipHair2() };
		return new P110CharacterAppearance(holder.getPlayerClass().getRace().ordinal(), npc.getTemplate().getSex() == Sex.FEMALE,
			holder.getPlayerClass().getRootClass().getId(), holder.getPlayerClass().getId(), gear, holder.getHair(), holder.getHairColor(),
			holder.getFace(), npc.getTemplate().getTitle(), holder.getNameColor(), holder.getTitleColor(), holder.isSitting(),
			holder.getPrivateStoreType(), holder.getWeaponEnchantLevel());
	}

	void writeModel(WritableBuffer buffer)
	{
		buffer.writeShort(race);
		buffer.writeByte(female);
		buffer.writeInt(rootClass);
		for (int item : gear)
		{
			buffer.writeInt(item);
		}
	}
}
