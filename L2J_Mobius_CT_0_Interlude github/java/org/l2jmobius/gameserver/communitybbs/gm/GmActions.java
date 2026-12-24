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
package org.l2jmobius.gameserver.communitybbs.gm;

import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The GM Panel's actions: a fixed list of keys. A bypass carries a key and its values, never an admin command; this class
 * checks the values and builds the stock command. An unknown key does nothing, a bad value gets one plain message.
 * Everything that touches the server goes through {@link Gm}, so the rules run in tests without one.
 */
public final class GmActions
{
	/** What an action needs from the server (the live one is in {@link GmPanel}). */
	public interface Gm
	{
		/** GM, and the access level may use admin_admin. */
		boolean allowed();

		String name();

		int ownId();

		/** Object id of the current target, or 0. */
		int targetId();

		/** The target's name when it is a player, else null. */
		String playerTarget();

		/** The account of a player target that has a client, else null. */
		String targetAccount();

		boolean npcTarget();

		/** Runs the stock command: access level, audit log and confirm prompt as usual. */
		void stock(String command);

		boolean confirms(String command);

		boolean may(String command);

		void audit(String action);

		void say(String text);

		void toggleSilence();

		void toggleDiet();

		void toggleTradeRefusal();

		/** @param listed true to show on the GM list */
		void gmList(boolean listed);

		boolean hidden();

		boolean gmListed();

		void addExpSp(long exp, long sp);

		void gmOnly(boolean on);

		/** As //create_item, without its window. */
		void giveSelf(int itemId, int count);

		void npcInfo();

		/** @return the town's x, y, z, or null */
		int[] town(int index);

		/** @return the raid boss's x, y, z, or null when it has no known place */
		int[] raid(int bossId);

		/** @return false when the server has no Living Population running */
		boolean population();

		void botWatch(String name);

		void botGoto(String name);

		void botKeep(String name, boolean keep);

		void botDetails(String name);

		void simSpeed(int speed);

		void newRun();

		void custom(String name, boolean on);
	}

	private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,24}");
	private static final Pattern ACCOUNT = Pattern.compile("[A-Za-z0-9_.@-]{1,45}");
	private static final String REASON = "GM Panel";
	/** The stock //reload words the panel offers (AdminReload). */
	static final String[] RELOADS = {"npc", "quest", "htm", "item", "skill", "buylist", "multisell", "teleport", "zone", "door", "config", "access"};
	private static final int MAX_COUNT = 1_000_000_000;

	private GmActions()
	{
	}

	/** A bad value: its message is shown to the GM. */
	private static final class Bad extends RuntimeException
	{
		private static final long serialVersionUID = 1L;

		Bad(String message)
		{
			super(message, null, false, false);
		}
	}

	/** The one gate of every page: null (nothing is built or sent) for anyone who may not use the panel. */
	public static <T> T gated(Gm gm, Supplier<T> page)
	{
		return gm.allowed() ? page.get() : null;
	}

	/**
	 * @param gm the GM
	 * @param key the action
	 * @param rest its values, as typed
	 * @return true when the page should be shown again to show the new state
	 */
	public static boolean perform(Gm gm, String key, String rest)
	{
		if (!gm.allowed())
		{
			return false;
		}
		try
		{
			return run(gm, key, rest.trim());
		}
		catch (Bad e)
		{
			gm.say(e.getMessage());
			return false;
		}
	}

	private static boolean run(Gm gm, String key, String rest)
	{
		final String[] a = rest.isEmpty() ? new String[0] : rest.split("\\s+");
		switch (key)
		{
			// ---- Me
			case "invis":
				return stock(gm, gm.hidden() ? "admin_hide off" : "admin_hide on");
			case "invul":
				return stock(gm, "admin_invul");
			case "silence":
				return direct(gm, "admin_silence", gm::toggleSilence);
			case "diet":
				return direct(gm, "admin_diet", gm::toggleDiet);
			case "trades":
				return direct(gm, "admin_tradeoff", gm::toggleTradeRefusal);
			case "gmlist":
			{
				final boolean listed = gm.gmListed();
				return direct(gm, listed ? "admin_gmlistoff" : "admin_gmliston", () -> gm.gmList(!listed));
			}
			case "haste":
				return stock(gm, "admin_superhaste " + number(a, 0, 0, 4, "Haste is 0 to 4."));
			case "selfheal":
				return stock(gm, "admin_heal " + gm.name());
			case "gmbuffs":
				return stock(gm, "admin_switch_gm_buffs");
			case "unbuff":
				return stock(gm, "admin_stopallbuffs " + gm.ownId());
			case "strider":
				return mount(gm, "admin_ride_strider");
			case "wyvern":
				return mount(gm, "admin_ride_wyvern");
			case "dismount":
				return mount(gm, "admin_unride");
			case "chat":
				return stock(gm, "admin_gmchat " + text(rest, 100));
			case "stockmenu":
				stock(gm, "admin_admin1");
				return false;
			// ---- Target
			case "target":
				return stock(gm, "admin_target " + name(a, 0));
			case "heal":
				sameTarget(gm, a);
				return stock(gm, "admin_heal");
			case "res":
				sameTarget(gm, a);
				return stock(gm, "admin_res");
			case "kill":
				sameTarget(gm, a);
				return stock(gm, "admin_kill");
			case "buff":
			{
				sameTarget(gm, a);
				final String usage = "Type a skill id (or id and level) in the box, then press Buff.";
				final int skill = number(a, 1, 1, 999999, usage);
				return stock(gm, "admin_buff " + skill + ((a.length > 2) ? " " + number(a, 2, 1, 999, usage) : ""));
			}
			case "goto":
				return window(gm, "admin_teleportto " + player(gm, a));
			case "recall":
				return stock(gm, "admin_recall " + player(gm, a));
			case "level":
				player(gm, a);
				return stock(gm, "admin_set_level " + number(a, 1, 1, 99, "Type a level in the box."));
			case "class":
				player(gm, a);
				return stock(gm, "admin_setclass " + number(a, 1, 0, 200, "Type a class id in the box."));
			case "karma":
				player(gm, a);
				return stock(gm, "admin_setkarma " + number(a, 1, 0, 999999999, "Type a karma value of 0 or more in the box."));
			case "title":
			{
				player(gm, a);
				return stock(gm, "admin_settitle " + text(after(rest, 1), 16));
			}
			case "name":
			{
				player(gm, a);
				if ((a.length != 2) || !a[1].matches("[A-Za-z0-9]{1,16}"))
				{
					throw new Bad("Type a name of up to 16 letters and digits in the box.");
				}
				return stock(gm, "admin_changename " + a[1]);
			}
			case "exp":
			{
				player(gm, a);
				final long exp = amount(a, "Type the Exp to add in the box.");
				return direct(gm, "admin_add_exp_sp", () -> gm.addExpSp(exp, 0));
			}
			case "sp":
			{
				player(gm, a);
				final long sp = amount(a, "Type the SP to add in the box.");
				return direct(gm, "admin_add_exp_sp", () -> gm.addExpSp(0, sp));
			}
			case "noble":
				player(gm, a);
				return stock(gm, "admin_setnoble");
			// ---- Target: stock windows
			case "skills":
				player(gm, a);
				return window(gm, "admin_show_skills");
			case "giveskills":
				player(gm, a);
				return window(gm, "admin_give_all_skills");
			case "clanskills":
				player(gm, a);
				return window(gm, "admin_give_clan_skills");
			case "resetskills":
				player(gm, a);
				return window(gm, "admin_reset_skills");
			case "removeskills":
				player(gm, a);
				return window(gm, "admin_remove_all_skills");
			case "itemwindow":
				player(gm, a);
				return window(gm, "admin_itemcreate");
			case "enchant":
				player(gm, a);
				return window(gm, "admin_enchant");
			case "quests":
				player(gm, a);
				return window(gm, "admin_charquestmenu");
			// ---- Target: account (player() first: the account is the shown target's)
			case "premium1":
				player(gm, a);
				return window(gm, "admin_premium_add1 " + account(gm.targetAccount()));
			case "premium2":
				player(gm, a);
				return window(gm, "admin_premium_add2 " + account(gm.targetAccount()));
			case "premium3":
				player(gm, a);
				return window(gm, "admin_premium_add3 " + account(gm.targetAccount()));
			case "premiuminfo":
				player(gm, a);
				return window(gm, "admin_premium_info " + account(gm.targetAccount()));
			case "premiumremove":
				player(gm, a);
				return window(gm, "admin_premium_remove " + account(gm.targetAccount()));
			case "pcpoints":
				player(gm, a);
				return window(gm, "admin_pccafepoints");
			// ---- Punish (player() first: the command takes the shown target's name)
			case "chatban":
				return punish(gm, a, "CHAT_BAN");
			case "jail":
				return punish(gm, a, "JAIL");
			case "unchat":
				return window(gm, "admin_punishment_remove " + player(gm, a) + " CHARACTER CHAT_BAN");
			case "unjail":
				return window(gm, "admin_punishment_remove " + player(gm, a) + " CHARACTER JAIL");
			case "kick":
				return stock(gm, "admin_kick " + player(gm, a));
			case "banchar":
				return window(gm, "admin_ban_char " + player(gm, a));
			case "unbanchar":
				return window(gm, "admin_unban_char " + player(gm, a));
			case "banacc":
				player(gm, a);
				return window(gm, "admin_ban_acc " + account(gm.targetAccount()));
			case "unbanacc":
				player(gm, a);
				return window(gm, "admin_unban_acc " + account(gm.targetAccount()));
			// ---- Punishments of someone who is not here
			case "offunchat":
				return window(gm, "admin_punishment_remove " + name(a, 0) + " CHARACTER CHAT_BAN");
			case "offunjail":
				return window(gm, "admin_punishment_remove " + name(a, 0) + " CHARACTER JAIL");
			case "offunbanchar":
				return window(gm, "admin_unban_char " + name(a, 0));
			case "offunbanacc":
				return window(gm, "admin_unban_acc " + account((a.length == 1) ? a[0] : null));
			// ---- Monster or NPC target
			case "npcheal":
				npc(gm, a);
				return stock(gm, "admin_heal");
			case "delete":
				npc(gm, a);
				// by object id: //delete acts on whatever is targeted and asks nothing
				return stock(gm, "admin_deleteNpcByObjectId objectId=" + gm.targetId());
			case "info":
				npc(gm, a);
				gm.audit("gmpanel npc info");
				gm.npcInfo();
				return false;
			// ---- Go
			case "town":
				return move(gm, gm.town(number(a, 0, 0, 100000, "No such town.")));
			case "raid":
				return move(gm, gm.raid(number(a, 0, 1, 999999, "No such raid boss.")));
			case "move":
			{
				final String usage = "Type x y z in the box.";
				if (a.length != 3)
				{
					throw new Bad(usage);
				}
				return move(gm, new int[]
				{
					number(a, 0, -400000, 400000, usage),
					number(a, 1, -400000, 400000, usage),
					number(a, 2, -30000, 30000, usage)
				});
			}
			case "pgoto":
				return window(gm, "admin_teleportto " + name(a, 0));
			case "precall":
				return stock(gm, "admin_recall " + name(a, 0));
			// ---- Create
			case "giveme":
			{
				final int item = number(a, 0, 1, 999999, "No such item.");
				final int count = count(a, 1, MAX_COUNT);
				return direct(gm, "admin_create_item", () -> gm.giveSelf(item, count));
			}
			case "givet":
			{
				final int item = number(a, 0, 1, 999999, "No such item.");
				final int count = count(a, 1, MAX_COUNT);
				if (gm.playerTarget() == null)
				{
					throw new Bad("Target a player first.");
				}
				return window(gm, "admin_give_item_target " + item + " " + count);
			}
			case "spawn":
				return stock(gm, "admin_spawn_once " + number(a, 0, 1, 999999, "No such monster.") + " " + count(a, 1, 50));
			// ---- Bots
			case "bgoto":
				return bot(gm, a, "goto", gm::botGoto, false);
			case "bwatch":
				return bot(gm, a, "watch", gm::botWatch, false);
			case "bkeep":
				return bot(gm, a, "keep live", n -> gm.botKeep(n, true), true);
			case "bcold":
				return bot(gm, a, "send cold", n -> gm.botKeep(n, false), true);
			case "bdetails":
				return bot(gm, a, "decisions", gm::botDetails, false);
			case "speed":
			{
				final int speed = number(a, 0, 1, 100, "Sim speed is 1 to 100.");
				population(gm);
				gm.audit("gmpanel sim speed " + speed);
				gm.simSpeed(speed);
				return true;
			}
			case "newrun":
				population(gm);
				gm.audit("gmpanel new analysis run");
				gm.newRun();
				return true;
			case "custom":
			{
				final String design = name(a, 0);
				if ((a.length != 2) || (!a[1].equals("on") && !a[1].equals("off")))
				{
					return false;
				}
				population(gm);
				gm.audit("gmpanel custom bot " + design + " " + a[1]);
				gm.custom(design, a[1].equals("on"));
				return true;
			}
			// ---- World
			case "grandboss":
				return window(gm, "admin_grandboss " + number(a, 0, 1, 999999, "No such boss."));
			case "bossrespawn":
				return window(gm, "admin_grandboss_respawn " + number(a, 0, 1, 999999, "No such boss."));
			case "castle":
				return window(gm, "admin_siege " + name(a, 0));
			case "olysave":
				return stock(gm, "admin_saveolymp");
			case "olyend":
				return stock(gm, "admin_endolympiad");
			case "mammon":
				return window(gm, "admin_mammon_find " + number(a, 0, 1, 2, "No such Mammon."));
			case "mammonwhen":
				return window(gm, "admin_mammon_respawn");
			// ---- World: tools
			case "instances":
				return window(gm, "admin_html instancezone.htm");
			case "fences":
				return window(gm, "admin_listfence");
			case "manor":
				return window(gm, "admin_manor");
			case "cursed":
				return window(gm, "admin_cw_info_menu");
			case "geoedit":
				return window(gm, "admin_geoedit");
			case "zonebuild":
				return window(gm, "admin_zone_build");
			case "zonecheck":
				return window(gm, "admin_zone_check");
			// ---- Server
			case "announce":
			{
				final String kind = (a.length > 0) ? a[0] : "";
				final String command = kind.equals("chat") ? "admin_announce" : kind.equals("crit") ? "admin_announce_crit" : kind.equals("screen") ? "admin_announce_screen" : null;
				if (command == null)
				{
					return false;
				}
				return stock(gm, command + " " + text(after(rest, 1), 200));
			}
			case "reload":
				for (String word : RELOADS)
				{
					if (word.equals(rest))
					{
						return stock(gm, "admin_reload " + word);
					}
				}
				return false;
			case "login":
			{
				if (!rest.equals("all") && !rest.equals("gm"))
				{
					return false;
				}
				final boolean gmOnly = rest.equals("gm");
				return direct(gm, gmOnly ? "admin_server_gm_only" : "admin_server_all", () -> gm.gmOnly(gmOnly));
			}
			case "restart":
				return stock(gm, "admin_server_restart " + seconds(a));
			case "shutdown":
				return stock(gm, "admin_server_shutdown " + seconds(a));
			case "abort":
				return stock(gm, "admin_server_abort");
			default:
				return false;
		}
	}

	/** Runs a stock command that changes what the page shows; no redraw while its confirm prompt is up. */
	private static boolean stock(Gm gm, String command)
	{
		final int space = command.indexOf(' ');
		final boolean asks = gm.confirms((space < 0) ? command : command.substring(0, space));
		gm.stock(command);
		return !asks;
	}

	/** A stock command that opens its own window (or teleports): the page is not drawn over it. */
	private static boolean window(Gm gm, String command)
	{
		gm.stock(command);
		return false;
	}

	/** The stock command opens a stock window over the panel, so the same thing is done here, with the same access check and audit line. */
	private static boolean direct(Gm gm, String command, Runnable action)
	{
		if (!gm.may(command))
		{
			gm.say("You don't have the access rights to use this command!");
			return false;
		}
		gm.audit(command);
		action.run();
		return true;
	}

	private static boolean mount(Gm gm, String command)
	{
		// the stock mount commands act on another targeted player
		if ((gm.targetId() != gm.ownId()) && (gm.playerTarget() != null))
		{
			throw new Bad("Drop your target first: mounting would act on " + gm.playerTarget() + ".");
		}
		return stock(gm, command);
	}

	private static boolean move(Gm gm, int[] to)
	{
		if ((to == null) || ((to[0] == 0) && (to[1] == 0)))
		{
			throw new Bad("That place is not known right now.");
		}
		return window(gm, "admin_move_to " + to[0] + " " + to[1] + " " + to[2]);
	}

	private static boolean punish(Gm gm, String[] a, String type)
	{
		final String name = player(gm, a);
		final int minutes = (a.length < 2) ? 0 : number(a, 1, 0, 5256000, "Minutes is a number; empty means no end."); // 0 = no end
		return window(gm, "admin_punishment_add " + name + " CHARACTER " + type + " " + minutes + " " + REASON);
	}

	private interface BotCall
	{
		void run(String name);
	}

	private static boolean bot(Gm gm, String[] a, String what, BotCall call, boolean redraw)
	{
		final String name = name(a, 0);
		population(gm);
		gm.audit("gmpanel bot " + what + " " + name);
		call.run(name);
		return redraw;
	}

	private static void population(Gm gm)
	{
		if (!gm.population())
		{
			throw new Bad("The Living Population is not running.");
		}
	}

	/** The first value is the object id the page showed: refuse when the GM has another target by now. */
	private static void sameTarget(Gm gm, String[] a)
	{
		if ((gm.targetId() == 0) || (a.length < 1) || !a[0].equals(Integer.toString(gm.targetId())))
		{
			throw new Bad("Your target changed. Press Refresh.");
		}
	}

	private static String player(Gm gm, String[] a)
	{
		sameTarget(gm, a);
		final String name = gm.playerTarget();
		if (name == null)
		{
			throw new Bad("Target a player first.");
		}
		return name;
	}

	private static void npc(Gm gm, String[] a)
	{
		sameTarget(gm, a);
		if (!gm.npcTarget())
		{
			throw new Bad("Target a monster or NPC first.");
		}
	}

	private static String name(String[] a, int i)
	{
		if ((a.length <= i) || !NAME.matcher(a[i]).matches())
		{
			throw new Bad("Type a name first.");
		}
		return a[i];
	}

	private static String account(String account)
	{
		if ((account == null) || !ACCOUNT.matcher(account).matches())
		{
			throw new Bad("No account name for that.");
		}
		return account;
	}

	private static int number(String[] a, int i, int min, int max, String message)
	{
		try
		{
			final long n = Long.parseLong(a[i]);
			if ((n >= min) && (n <= max))
			{
				return (int) n;
			}
		}
		catch (NumberFormatException | ArrayIndexOutOfBoundsException e)
		{
			// the message below
		}
		throw new Bad(message);
	}

	/** An optional count: 1 when the box was left empty. */
	private static int count(String[] a, int i, int max)
	{
		return (a.length <= i) ? 1 : number(a, i, 1, max, "Quantity is 1 to " + max + ".");
	}

	private static long amount(String[] a, String message)
	{
		try
		{
			final long n = Long.parseLong(a[1]);
			if ((n > 0) && (n <= 100_000_000_000L))
			{
				return n;
			}
		}
		catch (NumberFormatException | ArrayIndexOutOfBoundsException e)
		{
			// the message below
		}
		throw new Bad(message);
	}

	private static int seconds(String[] a)
	{
		return number(a, 0, 5, 86400, "Type the seconds (5 or more) in the box.");
	}

	/** {@code rest} without its first {@code words} words. */
	private static String after(String rest, int words)
	{
		String s = rest;
		for (int i = 0; i < words; i++)
		{
			final int space = s.indexOf(' ');
			s = (space < 0) ? "" : s.substring(space + 1).trim();
		}
		return s;
	}

	/** Typed text for a chat line or title: no control characters, markup or bypass variables. */
	private static String text(String typed, int max)
	{
		final String s = typed.replaceAll("[\\p{Cntrl}<>\"\\$\\\\]", "").replaceAll("\\s+", " ").trim();
		if (s.isEmpty() || (s.length() > max))
		{
			throw new Bad("Type 1 to " + max + " characters in the box.");
		}
		return s;
	}
}
