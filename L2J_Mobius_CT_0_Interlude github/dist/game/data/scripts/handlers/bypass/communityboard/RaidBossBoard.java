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
import org.l2jmobius.gameserver.cache.HtmCache;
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
	private static final String NAVIGATION_PATH = "data/html/CommunityBoard/Custom/navigation.html";
	private static final String PAGE_PATH = "data/html/CommunityBoard/Custom/raidboss/main.html";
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

		String html = HtmCache.getInstance().getHtm(player, PAGE_PATH);
		if (html == null)
		{
			return false;
		}

		html = html.replace("%navigation%", HtmCache.getInstance().getHtm(player, NAVIGATION_PATH));
		html = buildPage(html, player, filter, page, message);
		CommunityBoardHandler.separateAndSend(html, player);
		return true;
	}

	private String respawn(Player player, int bossId)
	{
		if (!canRespawn(player))
		{
			return "<font color=\"FF6666\">You cannot respawn raid bosses.</font>";
		}

		final NpcTemplate template = NpcData.getInstance().getTemplate(bossId);
		final String name = template != null ? template.getName() : String.valueOf(bossId);
		if (RaidBossSpawnManager.getInstance().respawnNow(bossId))
		{
			return "<font color=\"66CC66\">" + name + " has respawned.</font>";
		}
		return "<font color=\"FF6666\">" + name + " is not dead, it cannot be respawned.</font>";
	}

	private String locate(Player player, int bossId)
	{
		final Spawn spawn = RaidBossSpawnManager.getInstance().getSpawns().get(bossId);
		if (spawn == null)
		{
			return "<font color=\"FF6666\">That raid boss has no known spawn.</font>";
		}

		player.sendPacket(new ShowMiniMap(-1));
		ThreadPool.schedule(() ->
		{
			player.getRadar().addMarker(spawn.getX(), spawn.getY(), spawn.getZ());
			player.sendPacket(new RadarControl(0, 2, spawn.getX(), spawn.getY(), spawn.getZ()));
		}, 500);

		final NpcTemplate template = NpcData.getInstance().getTemplate(bossId);
		return "<font color=\"LEVEL\">" + (template != null ? template.getName() : String.valueOf(bossId)) + " is marked on your map.</font>";
	}

	private static boolean canRespawn(Player player)
	{
		return CommunityBoardConfig.COMMUNITY_RAID_BOSS_RESPAWN && (!CommunityBoardConfig.COMMUNITY_RAID_BOSS_RESPAWN_GM_ONLY || player.isGM());
	}

	private String buildPage(String html, Player player, String filter, int page, String message)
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
		final StringBuilder sb = new StringBuilder();
		final int start = (current - 1) * PER_PAGE;
		final int end = Math.min(rows.size(), start + PER_PAGE);
		for (int i = start; i < end; i++)
		{
			final BossRow row = rows.get(i);
			sb.append("<tr><td width=40 align=center>").append(row.level).append("</td>");
			sb.append("<td width=200><a action=\"bypass _bbsraid locate ").append(row.id).append(' ').append(filter).append(' ').append(current).append("\">").append(row.name).append("</a></td>");
			sb.append("<td width=140 align=center>").append(statusText(row)).append("</td>");
			sb.append("<td width=100 align=center>");
			if (respawnButton && (row.status == RaidBossStatus.DEAD))
			{
				sb.append("<button value=\"Respawn\" action=\"bypass _bbsraid respawn ").append(row.id).append(' ').append(filter).append(' ').append(current).append("\" width=70 height=20 back=\"sek.cbui94\" fore=\"sek.cbui92\">");
			}
			sb.append("</td></tr>");
		}
		if (rows.isEmpty())
		{
			sb.append("<tr><td width=480 align=center>No raid bosses match this filter.</td></tr>");
		}
		html = html.replace("%list%", sb.toString());

		sb.setLength(0);
		for (String f : FILTERS)
		{
			final String label = f.equals("all") ? "All (" + all.size() + ")" : f.equals("alive") ? "Alive (" + alive + ")" : "Dead (" + dead + ")";
			sb.append("<td><button value=\"").append(label).append("\" action=\"bypass _bbsraid list ").append(f).append(" 1\" width=100 height=20 back=\"sek.cbui94\" fore=\"sek.cbui92\"></td>");
		}
		html = html.replace("%filters%", sb.toString());

		sb.setLength(0);
		if (current > 1)
		{
			sb.append("<td><button action=\"bypass _bbsraid list ").append(filter).append(' ').append(current - 1).append("\" back=\"l2ui_ch3.prev1_down\" fore=\"l2ui_ch3.prev1\" width=16 height=16></td>");
		}
		sb.append("<td width=80 align=center>Page ").append(current).append(" / ").append(pages).append("</td>");
		if (current < pages)
		{
			sb.append("<td><button action=\"bypass _bbsraid list ").append(filter).append(' ').append(current + 1).append("\" back=\"l2ui_ch3.next1_down\" fore=\"l2ui_ch3.next1\" width=16 height=16></td>");
		}
		html = html.replace("%pages%", sb.toString());
		return html.replace("%message%", message);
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
				return "<font color=\"66CC66\">Alive</font>";
			}
			case DEAD:
			{
				final long left = row.respawnTime - System.currentTimeMillis();
				if ((row.respawnTime <= 0) || (left <= 0))
				{
					return "<font color=\"FF6666\">Dead</font>";
				}
				return "<font color=\"FF6666\">Dead</font> <font color=\"A0A0A0\">(" + formatTime(left) + ")</font>";
			}
			default:
			{
				return "<font color=\"A0A0A0\">Not spawned</font>";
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
