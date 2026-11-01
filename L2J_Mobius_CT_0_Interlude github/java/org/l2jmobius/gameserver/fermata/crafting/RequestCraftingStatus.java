package org.l2jmobius.gameserver.fermata.crafting;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.fermata.crafting.FermataCraftingCatalog.Snapshot;
import org.l2jmobius.gameserver.model.skill.CommonSkill;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0015}: asks which recipes the character has learned. It reads the recipe books and the two craft skill levels, and opens or changes nothing. A zero token closes the connection.
 */
public class RequestCraftingStatus extends ClientPacket
{
	public static final int PAYLOAD_LENGTH = 2;
	
	private int _request;
	
	@Override
	protected void readImpl()
	{
		_request = Short.toUnsignedInt(readShort());
		if (_request == 0)
		{
			getClient().closeNow();
		}
	}
	
	@Override
	protected void runImpl()
	{
		final GameClient client = getClient();
		if ((_request == 0) || !FermataProtocol.supports(client, FermataProtocol.CRAFTING_PLANNER | FermataProtocol.ATLAS) || !client.getFermataPacing().allowCraftingStatus())
		{
			return;
		}
		
		final Player player = getPlayer();
		if (player == null)
		{
			return;
		}
		
		final Snapshot catalog = FermataCraftingCatalog.getInstance().snapshot();
		if (!catalog.available())
		{
			player.sendPacket(CraftingStatus.unavailable(_request));
			return;
		}
		
		player.sendPacket(CraftingStatus.known(_request, catalog.revision(), player.getSkillLevel(CommonSkill.CREATE_DWARVEN.getId()), player.getSkillLevel(CommonSkill.CREATE_COMMON.getId()), player.getDwarvenRecipeBook(), player.getCommonRecipeBook()));
	}
}
