package org.l2jmobius.gameserver.fermata.equipmentpreview;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x000E}: asks for a read-only projection of one inventory item. It never equips, moves, persists or broadcasts anything, and it does not clear spawn protection.
 */
public class RequestEquipmentPreview extends ClientPacket
{
	public static final int PAYLOAD_LENGTH = 5;
	
	private int _objectId;
	private int _targetSlot;
	
	@Override
	protected void readImpl()
	{
		_objectId = readInt();
		_targetSlot = readUnsignedByte();
	}
	
	@Override
	protected void runImpl()
	{
		if (_objectId <= 0)
		{
			return;
		}
		
		final GameClient client = getClient();
		final Player player = client.getPlayer();
		if ((player == null) || !FermataProtocol.supports(client, FermataProtocol.EQUIPMENT_PREVIEW))
		{
			return;
		}
		
		if (!client.allowFermataEquipmentPreview(FermataConfig.EQUIPMENT_PREVIEW_TIME))
		{
			player.sendPacket(new FermataEquipmentPreview(_objectId, EquipmentProjection.refused(EquipmentProjection.RESULT_THROTTLED)));
			return;
		}
		
		final Item candidate = player.getInventory().getItemByObjectId(_objectId);
		if (candidate == null)
		{
			player.sendPacket(new FermataEquipmentPreview(_objectId, EquipmentProjection.refused(EquipmentProjection.RESULT_UNKNOWN_OBJECT)));
			return;
		}
		
		player.sendPacket(new FermataEquipmentPreview(_objectId, EquipmentProjection.project(player, candidate, _targetSlot)));
	}
}
