package org.l2jmobius.gameserver.fermata.armorsetaura;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.data.holders.ArmorSet;
import org.l2jmobius.gameserver.data.xml.ArmorSetData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x000C}: the cosmetic aura tier of a character, exactly 8 bytes. 1 when every required set piece is at least +6, 2 at least +10, 3 at least +16, 0 for none. Grants nothing and changes no retail packet. The tier is frozen on the producing thread.
 */
public class FermataArmorSetAura extends FermataServerPacket
{
	private static final int[] SLOTS =
	{
		Inventory.PAPERDOLL_CHEST,
		Inventory.PAPERDOLL_LEGS,
		Inventory.PAPERDOLL_HEAD,
		Inventory.PAPERDOLL_GLOVES,
		Inventory.PAPERDOLL_FEET
	};
	
	private final int _objectId;
	private final int _tier;
	
	/**
	 * @param objectId the object the appearance packet introduced
	 * @param subject the player whose equipment decides the tier
	 */
	public FermataArmorSetAura(int objectId, Player subject)
	{
		super(0x000C);
		_objectId = objectId;
		_tier = tier(subject);
	}
	
	private static int tier(Player subject)
	{
		final Inventory inventory = subject.getInventory();
		final Item chest = inventory.getPaperdollItem(Inventory.PAPERDOLL_CHEST);
		if (chest == null)
		{
			return 0;
		}
		
		final ArmorSet set = ArmorSetData.getInstance().getSet(chest.getId());
		if ((set == null) || !set.containAll(subject))
		{
			return 0;
		}
		
		// The shield never counts, and a slot the set does not list is not required, as for full-body armor.
		int minimum = Integer.MAX_VALUE;
		for (int slot : SLOTS)
		{
			final Item item = inventory.getPaperdollItem(slot);
			if ((item != null) && set.containItem(slot, item.getId()))
			{
				minimum = Math.min(minimum, item.getEnchantLevel());
			}
		}
		
		return minimum >= 16 ? 3 : minimum >= 10 ? 2 : minimum >= 6 ? 1 : 0;
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeInt(_objectId);
		buffer.writeByte(_tier);
	}
}
