/*
 * Copyright (c) 2013 L2jMobius
 *
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.l2jmobius.gameserver.handler.IBypassHandler;
import org.l2jmobius.gameserver.handler.IVoicedCommandHandler;
import org.l2jmobius.gameserver.handler.VoicedCommandHandler;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;

/**
 * The GM panel for the Living Population test tools, a chat window opened with {@code .livingpop}. Four tabs:
 * <ul>
 * <li>Sim: the population status, the sim speed and clock, and the analysis export's new run.</li>
 * <li>Bots: watch, go to, keep live or cool a bot by name or by target, and the list of live (hot) bots.</li>
 * <li>Stuck: the hot bots the stuck watchdog holds stuck now.</li>
 * <li>Pilot: autopilot and follow, when the autopilot module is on.</li>
 * </ul>
 * Every button runs the same code as the matching {@code .livingpop} or {@code .autopilot} command. The layout (tab row,
 * four-column button grid and the client's own button textures) follows the phantom-management module by nekelone_
 * (GPL v3).
 */
public final class LivingPopulationPanel implements IBypassHandler
{
	private static final String BYPASS = "lpanel";
	private static final int MAX_HTML = 8100;
	private static final int GRID_W = 288;
	private static final int CELL_W = 72;
	private static final int TAB_H = 21;
	private static final int BTN_W = 64;
	private static final int BTN_H = 17;
	private static final int LIST_TEXT_W = 160;
	private static final int ROWS_PER_PAGE = 8;
	private static final String TAB_ON = "sek.cbui94";
	private static final String TAB_OFF = "sek.cbui92";
	private static final String BTN_OFF = "L2UI.DefaultButton";
	private static final int[] SPEEDS =
	{
		1,
		10,
		50,
		LivingClock.MAX_SPEED
	};
	private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

	private LivingPopulationPanel()
	{
	}

	/**
	 * Opens the panel on a tab.
	 * @param player the GM
	 * @param tab sim, bots, stuck or pilot
	 */
	public void show(Player player, String tab)
	{
		show(player, tab, 0);
	}

	@Override
	public boolean onCommand(String command, Player player, Creature bypassOrigin)
	{
		if ((player == null) || !player.isGM())
		{
			return false;
		}
		// "lpanel <action> [argument]"
		final String[] parts = command.trim().split("\\s+", 3);
		final String action = (parts.length > 1) ? parts[1].toLowerCase() : "sim";
		final String arg = (parts.length > 2) ? parts[2].trim() : "";
		final LivingPopulationManager manager = LivingPopulationManager.getInstance();
		switch (action)
		{
			case "speed":
			{
				try
				{
					player.sendMessage(manager.setSimSpeed(Integer.parseInt(arg)));
				}
				catch (NumberFormatException e)
				{
					// not a number: just show the tab again
				}
				show(player, "sim", 0);
				break;
			}
			case "newrun":
			{
				player.sendMessage(manager.startAnalysisRun());
				show(player, "sim", 0);
				break;
			}
			case "status":
			{
				player.sendMessage(manager.statusText());
				show(player, "sim", 0);
				break;
			}
			case "watch":
			case "goto":
			case "hot":
			case "cold":
			case "details":
			{
				final String[] target = arg.split("\\s+", 2); // "<name> [tab]": the tab to show again afterwards
				final String name = target[0];
				final String back = (target.length > 1) ? target[1] : "bots";
				if (name.isEmpty())
				{
					player.sendMessage("Type a bot's name in the box first.");
				}
				else if (action.equals("watch"))
				{
					for (String line : manager.watchBot(player, name))
					{
						player.sendMessage(line);
					}
				}
				else if (action.equals("goto"))
				{
					player.sendMessage(manager.gotoBot(player, name));
				}
				else if (action.equals("details"))
				{
					for (String line : manager.botDetailLines(name, 8))
					{
						player.sendMessage(line);
					}
				}
				else
				{
					player.sendMessage(manager.setBotHot(player, name, action.equals("hot")));
				}
				show(player, back, 0);
				break;
			}
			case "unwatch":
			{
				player.sendMessage(manager.unwatch(player));
				show(player, "bots", 0);
				break;
			}
			case "autopilot":
			case "spot":
			case "follow":
			{
				final IVoicedCommandHandler handler = VoicedCommandHandler.getInstance().getHandler(action.equals("follow") ? "follow" : "autopilot");
				if (handler == null)
				{
					player.sendMessage("The autopilot module is off (Enabled in its module.ini).");
				}
				else if (action.equals("follow"))
				{
					handler.onCommand("follow", player, arg);
				}
				else
				{
					handler.onCommand("autopilot", player, action.equals("spot") ? "spot" : null);
				}
				show(player, "pilot", 0);
				break;
			}
			case "bots":
			case "stuck":
			{
				int page = 0;
				try
				{
					page = arg.isEmpty() ? 0 : Integer.parseInt(arg);
				}
				catch (NumberFormatException e)
				{
					// first page
				}
				show(player, action, page);
				break;
			}
			default:
			{
				show(player, action, 0);
				break;
			}
		}
		return true;
	}

	private void show(Player player, String tab, int page)
	{
		final StringBuilder sb = new StringBuilder(4000);
		sb.append("<html><body scroll=\"yes\"><center>");
		sb.append(head("Living Population")).append("<br1>");
		sb.append("<table width=" + GRID_W + " cellspacing=0 cellpadding=0><tr>");
		for (String[] t : new String[][]
		{
			{
				"Sim",
				"sim"
			},
			{
				"Bots",
				"bots"
			},
			{
				"Stuck",
				"stuck"
			},
			{
				"Pilot",
				"pilot"
			}
		})
		{
			sb.append(cell(tabBtn(t[0], BYPASS + " " + t[1], t[1].equals(tab)), CELL_W));
		}
		sb.append("</tr></table>");
		sb.append("<img src=\"L2UI.SquareGray\" width=" + GRID_W + " height=1><br1>");
		final LivingPopulationManager manager = LivingPopulationManager.getInstance();
		if (!manager.isRunning())
		{
			sb.append("The Living Population is not running.");
		}
		else
		{
			switch (tab)
			{
				case "bots":
				{
					botsTab(player, manager, sb, page);
					break;
				}
				case "stuck":
				{
					stuckTab(manager, sb, page);
					break;
				}
				case "pilot":
				{
					pilotTab(player, manager, sb);
					break;
				}
				default:
				{
					simTab(manager, sb);
					break;
				}
			}
		}
		sb.append("</center></body></html>");
		String html = sb.toString();
		if (html.length() > MAX_HTML)
		{
			html = html.substring(0, MAX_HTML) + "</center></body></html>";
		}
		final NpcHtmlMessage message = new NpcHtmlMessage();
		message.setHtml(html);
		player.sendPacket(message);
	}

	private static void simTab(LivingPopulationManager manager, StringBuilder sb)
	{
		sb.append(head("Population")).append("<br1>");
		sb.append(gray(manager.statusText().replace(" | ", "<br1>"))).append("<br>");
		final int speed = LivingClock.speed();
		sb.append(head("Sim speed")).append("<br1>");
		sb.append("Now " + speed + "x, clock " + CLOCK.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(LivingClock.now()), ZoneId.systemDefault()))).append("<br1>");
		final long ahead = LivingClock.offset();
		if (ahead > 0)
		{
			sb.append(gray("Ahead of real time by " + formatSpan(ahead))).append("<br1>");
		}
		final String[] buttons = new String[SPEEDS.length];
		for (int i = 0; i < SPEEDS.length; i++)
		{
			buttons[i] = btn(SPEEDS[i] + "x", BYPASS + " speed " + SPEEDS[i], SPEEDS[i] == speed);
		}
		sb.append(gridRow(buttons));
		sb.append(gray("Above 1x no bot goes hot. Raising it needs every bot cold first; back at 1x they go live near players again.")).append("<br>");
		sb.append(head("Analysis export")).append("<br1>");
		if (manager.analysisExportOn())
		{
			sb.append("On.").append("<br1>");
			sb.append(gridRow(btn("New run", BYPASS + " newrun", false)));
			sb.append(gray("Moves this run's files to LivingPopulation-runs so the next test starts clean.")).append("<br>");
		}
		else
		{
			sb.append(gray("Off (AnalysisExport in the living-population module.ini).")).append("<br>");
		}
		sb.append(gridRow(btn("Refresh", BYPASS + " sim", false), btn("To chat", BYPASS + " status", false)));
	}

	private static void botsTab(Player player, LivingPopulationManager manager, StringBuilder sb, int page)
	{
		sb.append(head("By name")).append("<br1>");
		sb.append("<edit var=\"bot\" width=150 height=15><br1>");
		sb.append(gridRow(btn("Watch", BYPASS + " watch $bot", false), btn("Goto", BYPASS + " goto $bot", false), btn("Hot", BYPASS + " hot $bot", false), btn("Cold", BYPASS + " cold $bot", false)));
		sb.append(gridRow(btn("Details", BYPASS + " details $bot", false), btn("Watch off", BYPASS + " unwatch", false)));
		final String target = targetBot(player, manager);
		if (target != null)
		{
			sb.append("<br1>").append(head("Your target: " + target)).append("<br1>");
			sb.append(gridRow(btn("Watch", BYPASS + " watch " + target, false), btn("Goto", BYPASS + " goto " + target, false), btn("Hot", BYPASS + " hot " + target, false), btn("Cold", BYPASS + " cold " + target, false)));
		}
		final List<String[]> hot = manager.hotBots();
		sb.append("<br1>").append(head("Live bots (" + hot.size() + ")")).append("<br1>");
		if (hot.isEmpty())
		{
			sb.append(gray("No living bot is live. They go live near players."));
			return;
		}
		final int pages = (hot.size() + ROWS_PER_PAGE - 1) / ROWS_PER_PAGE;
		final int shown = Math.max(0, Math.min(page, pages - 1));
		for (int i = shown * ROWS_PER_PAGE; i < Math.min(hot.size(), (shown + 1) * ROWS_PER_PAGE); i++)
		{
			final String[] row = hot.get(i);
			final String name = row[0];
			final String text = name + " Lv." + row[1] + (row[3].isEmpty() ? "" : " <font color=\"LEVEL\">kept</font>") + "<br1>" + gray(row[2]);
			sb.append(listRow(text, btn("Goto", BYPASS + " goto " + name, false), row[3].isEmpty() ? btn("Watch", BYPASS + " watch " + name, false) : btn("Cold", BYPASS + " cold " + name, false)));
		}
		pager(sb, "bots", shown, pages);
	}

	private static void stuckTab(LivingPopulationManager manager, StringBuilder sb, int page)
	{
		final int seconds = manager.hotStuckSeconds();
		if (seconds <= 0)
		{
			sb.append(gray("The stuck watchdog is off (HotStuckSeconds = 0 in the living-population module.ini)."));
			return;
		}
		final List<String[]> stuck = manager.stuckBots();
		sb.append(head("Stuck now (" + stuck.size() + ")")).append("<br1>");
		sb.append(gray("A live bot with no movement, experience or activity change for " + seconds + "s. Party members and autopilots are left out.")).append("<br1>");
		if (stuck.isEmpty())
		{
			sb.append("No live bot is stuck.<br>");
		}
		else
		{
			final int pages = (stuck.size() + ROWS_PER_PAGE - 1) / ROWS_PER_PAGE;
			final int shown = Math.max(0, Math.min(page, pages - 1));
			for (int i = shown * ROWS_PER_PAGE; i < Math.min(stuck.size(), (shown + 1) * ROWS_PER_PAGE); i++)
			{
				final String[] row = stuck.get(i);
				final String name = row[0];
				sb.append(listRow(name + " " + row[1] + "s<br1>" + gray(row[2]), btn("Goto", BYPASS + " goto " + name + " stuck", false), btn("Details", BYPASS + " details " + name + " stuck", false)));
			}
			pager(sb, "stuck", shown, pages);
		}
		sb.append(gridRow(btn("Refresh", BYPASS + " stuck", false)));
	}

	private static void pilotTab(Player player, LivingPopulationManager manager, StringBuilder sb)
	{
		if (VoicedCommandHandler.getInstance().getHandler("autopilot") == null)
		{
			sb.append(gray("The autopilot module is off (Enabled in its module.ini)."));
			return;
		}
		sb.append(head("Autopilot")).append("<br1>");
		if (PhantomManager.getInstance().isAutopilot(player))
		{
			final String doing = manager.pilotStatus(player);
			sb.append("On" + ((doing == null) ? ", hunting around this spot." : (" as a living bot: " + doing + "."))).append("<br1>");
			sb.append(gridRow(btn("Stop", BYPASS + " autopilot", true)));
		}
		else
		{
			sb.append("Off.<br1>");
			sb.append(gridRow(btn("Living bot", BYPASS + " autopilot", false), btn("Spot only", BYPASS + " spot", false)));
			sb.append(gray("It spends adena, sells loot and swaps gear like a bot: use a test character. Click to move to take back control.")).append("<br1>");
		}
		sb.append("<br1>").append(head("Follow")).append("<br1>");
		final String target = targetBot(player, manager);
		if (target != null)
		{
			sb.append(gridRow(btn("Follow", BYPASS + " follow " + target, false), btn("Stop", BYPASS + " follow", false)));
			sb.append(gray("Follows " + target + " hidden and unhurt.")).append("<br1>");
		}
		else
		{
			sb.append("<edit var=\"bot\" width=150 height=15><br1>");
			sb.append(gridRow(btn("Follow", BYPASS + " follow $bot", false), btn("Stop", BYPASS + " follow", false)));
			sb.append(gray("Type a living bot's name, or target one.")).append("<br1>");
		}
		sb.append("<br1>").append(gridRow(btn("Refresh", BYPASS + " pilot", false)));
	}

	/** @return the name of the living bot the GM targets, or null */
	private static String targetBot(Player player, LivingPopulationManager manager)
	{
		final WorldObject target = player.getTarget();
		if ((target == null) || !target.isPlayer() || (target == player))
		{
			return null;
		}
		final LivingPopulationManager.Watched bot = manager.watched(target.getName());
		return (bot == null) ? null : bot.name();
	}

	private static void pager(StringBuilder sb, String tab, int shown, int pages)
	{
		if (pages <= 1)
		{
			return;
		}
		sb.append(gridRow(btn("<", BYPASS + " " + tab + " " + Math.max(0, shown - 1), false), (shown + 1) + " / " + pages, btn(">", BYPASS + " " + tab + " " + Math.min(pages - 1, shown + 1), false)));
	}

	private static String formatSpan(long ms)
	{
		final long minutes = ms / 60_000L;
		return (minutes >= 1440) ? ((minutes / 1440) + "d " + ((minutes % 1440) / 60) + "h") : ((minutes / 60) + "h " + (minutes % 60) + "m");
	}

	private static String head(String text)
	{
		return "<font color=\"LEVEL\">" + text + "</font>";
	}

	private static String gray(String text)
	{
		return "<font color=\"999999\">" + text + "</font>";
	}

	private static String btn(String label, String action, boolean active)
	{
		return "<button value=\"" + label + "\" action=\"bypass -h " + action + "\" width=" + BTN_W + " height=" + BTN_H + " back=\"" + TAB_ON + "\" fore=\"" + (active ? TAB_ON : BTN_OFF) + "\">";
	}

	private static String tabBtn(String label, String action, boolean active)
	{
		return "<button value=\"" + label + "\" action=\"bypass -h " + action + "\" width=" + CELL_W + " height=" + TAB_H + " back=\"" + TAB_ON + "\" fore=\"" + (active ? TAB_ON : TAB_OFF) + "\">";
	}

	private static String cell(String content, int width)
	{
		return "<td width=" + width + " align=center valign=middle>" + content + "</td>";
	}

	/** Up to four controls in the four-column grid, left to right. */
	private static String gridRow(String... contents)
	{
		final StringBuilder sb = new StringBuilder("<table width=" + GRID_W + " cellspacing=2 cellpadding=0><tr>");
		for (int i = 0; i < 4; i++)
		{
			sb.append(cell((i < contents.length) ? contents[i] : "", CELL_W));
		}
		return sb.append("</tr></table>").toString();
	}

	/** One list line: text on the left, two buttons on the right. */
	private static String listRow(String text, String first, String second)
	{
		return "<table width=" + GRID_W + " cellspacing=0 cellpadding=1><tr><td width=" + LIST_TEXT_W + " align=left valign=middle>" + text + "</td>" + cell(first, BTN_W) + cell(second, BTN_W) + "</tr></table>";
	}

	@Override
	public String[] getCommandList()
	{
		return new String[]
		{
			BYPASS
		};
	}

	public static LivingPopulationPanel getInstance()
	{
		return SingletonHolder.INSTANCE;
	}

	private static class SingletonHolder
	{
		protected static final LivingPopulationPanel INSTANCE = new LivingPopulationPanel();
	}
}
