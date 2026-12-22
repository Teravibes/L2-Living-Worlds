/*
 * Copyright (c) 2013 L2jMobius
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package handlers.bypass.communityboard;

import java.util.ArrayList;
import java.util.List;
import java.util.Map.Entry;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.communitybbs.BoardKit;
import org.l2jmobius.gameserver.config.custom.CommunityBoardConfig;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.handler.CommunityBoardHandler;
import org.l2jmobius.gameserver.handler.IParseBoardHandler;
import org.l2jmobius.gameserver.managers.RaidBossSpawnManager;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.npc.RaidBossStatus;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.spawns.Spawn;
import org.l2jmobius.gameserver.network.serverpackets.RadarControl;
import org.l2jmobius.gameserver.network.serverpackets.ShowMiniMap;

/**
 * Community Board page that lists every raid boss with its status and respawn time, and can respawn a dead one.
 * Bypass: {@code _bbsraid [list|respawn|locate] [bossId] [filter] [page]}.
 */
public class RaidBossBoard implements IParseBoardHandler
{
	private static final int PER_PAGE = 12;
	private static final String[] FILTERS =
	{
		"all",
		"alive",
		"dead"
	};
	private static final String[] COMMAND =
	{
		"_bbsraid"
	};

	private static class BossRow
	{
		final int id;
		final String name;
		final int level;
		final RaidBossStatus status;
		final long respawnTime;

		BossRow(int id, String name, int level, RaidBossStatus status, long respawnTime)
		{
			this.id = id;
			this.name = name;
			this.level = level;
			this.status = status;
			this.respawnTime = respawnTime;
		}
	}

	public RaidBossBoard()
	{
		if (CommunityBoardConfig.COMMUNITY_RAID_BOSS_BOARD)
		{
			CommunityBoardHandler.getInstance().addNavigationTab("Raid Bosses", COMMAND[0]);
		}
	}

	@Override
	public boolean onCommand(String command, Player player)
	{
		if (!CommunityBoardConfig.COMMUNITY_RAID_BOSS_BOARD)
		{
			player.sendMessage("The Raid Bosses page is disabled.");
			return false;
		}

		final String[] params = command.trim().split(" ");
		final String action = params.length > 1 ? params[1] : "list";
		String filter = "all";
		int page = 1;
		String message = "";
		int bossId = 0;
		int next = 2;
		if (!action.equals("list"))
		{
			bossId = parseInt(params, next++, 0);
		}
		if (params.length > next)
		{
			filter = params[next];
		}
		page = parseInt(params, next + 1, 1);
		if (!filter.equals("alive") && !filter.equals("dead"))
		{
			filter = "all";
		}

		switch (action)
		{
			case "respawn":
			{
				message = respawn(player, bossId);
				break;
			}
			case "locate":
			{
				message = locate(player, bossId);
				break;
			}
		}

		CommunityBoardHandler.separateAndSend(buildPage(player, filter, page, message), player);
		return true;
	}

	private String respawn(Player player, int bossId)
	{
		if (!canRespawn(player))
		{
			return BoardKit.font(BoardKit.RED, "You cannot respawn raid bosses.");
		}

		final NpcTemplate template = NpcData.getInstance().getTemplate(bossId);
		final String name = template != null ? template.getName() : String.valueOf(bossId);
		if (RaidBossSpawnManager.getInstance().respawnNow(bossId))
		{
			return BoardKit.font(BoardKit.GREEN, name + " has respawned.");
		}
		return BoardKit.font(BoardKit.RED, name + " is not dead, it cannot be respawned.");
	}

	private String locate(Player player, int bossId)
	{
		final Spawn spawn = RaidBossSpawnManager.getInstance().getSpawns().get(bossId);
		if (spawn == null)
		{
			return BoardKit.font(BoardKit.RED, "That raid boss has no known spawn.");
		}

		player.sendPacket(new ShowMiniMap(-1));
		ThreadPool.schedule(() ->
		{
			player.getRadar().addMarker(spawn.getX(), spawn.getY(), spawn.getZ());
			player.sendPacket(new RadarControl(0, 2, spawn.getX(), spawn.getY(), spawn.getZ()));
		}, 500);

		final NpcTemplate template = NpcData.getInstance().getTemplate(bossId);
		return BoardKit.font(BoardKit.GOLD, (template != null ? template.getName() : String.valueOf(bossId)) + " is marked on your map.");
	}

	private static boolean canRespawn(Player player)
	{
		return CommunityBoardConfig.COMMUNITY_RAID_BOSS_RESPAWN && (!CommunityBoardConfig.COMMUNITY_RAID_BOSS_RESPAWN_GM_ONLY || player.isGM());
	}

	private String buildPage(Player player, String filter, int page, String message)
	{
		final List<BossRow> all = collectBosses();
		final List<BossRow> rows = new ArrayList<>();
		int alive = 0;
		int dead = 0;
		for (BossRow row : all)
		{
			if (row.status == RaidBossStatus.ALIVE)
			{
				alive++;
			}
			else if (row.status == RaidBossStatus.DEAD)
			{
				dead++;
			}

			if (filter.equals("all") || (filter.equals("alive") && (row.status == RaidBossStatus.ALIVE)) || (filter.equals("dead") && (row.status == RaidBossStatus.DEAD)))
			{
				rows.add(row);
			}
		}

		final int pages = Math.max(1, ((rows.size() + PER_PAGE) - 1) / PER_PAGE);
		final int current = Math.max(1, Math.min(page, pages));
		final boolean respawnButton = canRespawn(player);
		final StringBuilder html = BoardKit.start();
		BoardKit.title(html, "Raid Bosses", alive + " alive, " + dead + " dead of " + all.size());
		final String[][] tabs = new String[FILTERS.length][];
		int picked = 0;
		for (int i = 0; i < FILTERS.length; i++)
		{
			final String f = FILTERS[i];
			tabs[i] = new String[]
			{
				f.equals("all") ? "All (" + all.size() + ")" : f.equals("alive") ? "Alive (" + alive + ")" : "Dead (" + dead + ")",
				"_bbsraid list " + f + " 1"
			};
			if (f.equals(filter))
			{
				picked = i;
			}
		}
		BoardKit.tabs(html, tabs, picked);
		if (!message.isEmpty())
		{
			html.append("<table border=0 cellpadding=0 cellspacing=0 width=").append(BoardKit.WIDTH).append("><tr><td align=center height=20>").append(message).append("</td></tr></table>");
			BoardKit.gap(html, BoardKit.GAP_S);
		}
		BoardKit.section(html, "Raid bosses", rows.size() + ((rows.size() == 1) ? " boss" : " bosses") + ", by level");
		if (rows.isEmpty())
		{
			BoardKit.text(html, "center", BoardKit.DIM, "No raid bosses match this filter.");
		}
		else
		{
			BoardKit.head(html, new int[]
			{
				50,
				300,
				220,
				90,
				90
			}, ">Lvl", "Name", "Status", "", "");
			final int start = (current - 1) * PER_PAGE;
			final int end = Math.min(rows.size(), start + PER_PAGE);
			for (int i = start; i < end; i++)
			{
				final BossRow row = rows.get(i);
				final String args = row.id + " " + filter + " " + current;
				html.append("<tr><td align=right>").append(row.level).append("</td><td>").append(BoardKit.clean(row.name)).append("</td><td>").append(statusText(row)).append("</td>");
				html.append("<td height=").append(BoardKit.ROW_H).append('>').append(BoardKit.button("Find", "_bbsraid locate " + args, 80, BoardKit.Style.BLUE)).append("</td><td>");
				html.append((respawnButton && (row.status == RaidBossStatus.DEAD)) ? BoardKit.button("Respawn", "_bbsraid respawn " + args, 80, BoardKit.Style.RED) : "&nbsp;").append("</td></tr>");
			}
			BoardKit.tableEnd(html);
		}
		BoardKit.pager(html, "_bbsraid list " + filter + " " + (current - 1), current - 1, pages, "_bbsraid list " + filter + " " + (current + 1));
		BoardKit.hint(html, "Find marks the boss's spawn on your map. Grand bosses are not listed.");
		return BoardKit.end(html);
	}

	private static List<BossRow> collectBosses()
	{
		final RaidBossSpawnManager manager = RaidBossSpawnManager.getInstance();
		final List<BossRow> list = new ArrayList<>();
		for (Entry<Integer, Spawn> entry : manager.getSpawns().entrySet())
		{
			final int id = entry.getKey();
			final NpcTemplate template = NpcData.getInstance().getTemplate(id);
			if (template == null)
			{
				continue;
			}

			final StatSet info = manager.getStoredInfo().get(id);
			final long respawnTime = info != null ? info.getLong("respawnTime", 0) : 0;
			list.add(new BossRow(id, template.getName(), template.getLevel(), manager.getRaidBossStatusId(id), respawnTime));
		}

		list.sort((a, b) -> a.level != b.level ? Integer.compare(a.level, b.level) : a.name.compareToIgnoreCase(b.name));
		return list;
	}

	private static String statusText(BossRow row)
	{
		switch (row.status)
		{
			case ALIVE:
			{
				return BoardKit.font(BoardKit.GREEN, "Alive");
			}
			case DEAD:
			{
				final long left = row.respawnTime - System.currentTimeMillis();
				if ((row.respawnTime <= 0) || (left <= 0))
				{
					return BoardKit.font(BoardKit.RED, "Dead");
				}
				return BoardKit.font(BoardKit.RED, "Dead") + " " + BoardKit.dim("back in " + formatTime(left));
			}
			default:
			{
				return BoardKit.dim("Not spawned");
			}
		}
	}

	private static String formatTime(long millis)
	{
		final long minutes = Math.max(1, millis / 60000);
		final long hours = minutes / 60;
		if (hours >= 24)
		{
			return (hours / 24) + "d " + (hours % 24) + "h";
		}
		if (hours > 0)
		{
			return hours + "h " + (minutes % 60) + "m";
		}
		return minutes + "m";
	}

	private static int parseInt(String[] params, int index, int fallback)
	{
		if (params.length <= index)
		{
			return fallback;
		}
		try
		{
			return Integer.parseInt(params[index]);
		}
		catch (NumberFormatException e)
		{
			return fallback;
		}
	}

	@Override
	public String[] getCommandList()
	{
		return COMMAND;
	}
}
