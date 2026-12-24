/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package handlers.bypass.communityboard;

import org.l2jmobius.gameserver.communitybbs.gm.GmPanel;
import org.l2jmobius.gameserver.handler.IParseBoardHandler;
import org.l2jmobius.gameserver.model.actor.Player;

/**
 * The GM Panel's board command; the panel itself is {@link GmPanel}. No navigation tab is registered here: every player would
 * see it, so the board adds the button for GMs when it sends a page.
 */
public class GmPanelBoard implements IParseBoardHandler
{
	@Override
	public boolean onCommand(String command, Player player)
	{
		return GmPanel.onCommand(command, player);
	}

	@Override
	public String[] getCommandList()
	{
		return new String[]
		{
			GmPanel.COMMAND
		};
	}
}
