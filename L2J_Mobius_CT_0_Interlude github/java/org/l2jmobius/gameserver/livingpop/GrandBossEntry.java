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

import java.util.Map;

/**
 * What a cold raid on a grand boss needs besides a team that wins on paper: the lair's entry rules, read from the boss scripts (ai/bosses) and their entry npcs.
 * Pure rules (no game types), so they are tested on their own; {@link RaidDirector} and the manager's raid host apply them.
 * <ul>
 * <li>Antharas: a Portal Stone (3865) for each bot, no limit in the script (200 as for Valakas, MANUAL).</li>
 * <li>Valakas: a Vacualite Floating Stone (7267) for each bot, the Hall of Flames takes 200 (ValakasTeleporters).</li>
 * <li>Baium: a Blooded Fabric (4295) for each bot, no limit in the script (200, MANUAL).</li>
 * <li>Frintezza: one Magic Force Field Removal Scroll (8073) for the command channel's leader, a channel of 4 to 5 parties, members of level 74 or more, 45 inside at most.</li>
 * <li>Zaken: no item; his tower door opens only at night (ZakenDoor), so he is raided only while it is night.</li>
 * <li>Queen Ant, Core, Orfen: plain lairs, nothing needed.</li>
 * </ul>
 * Status 0 is "idle, nobody has started it" for Antharas, Valakas, Baium and Frintezza. Queen Ant, Core, Orfen and Zaken have only ALIVE (0) and DEAD (1), so for them status 0 does
 * not mean idle: the player check (a real player in or near the lair, or in its zone) is the real guard.
 */
public final class GrandBossEntry
{
	/**
	 * What one adena buys an entry item for. The four items are quest rewards (Q337, Q348, Q618, Q654), which cold bots do not do, and are not sold or dropped; the server's own
	 * Mr. Cat multisell (202) sells three of them for this price, so a bot without the item pays it (MANUAL for Blooded Fabric, which that list lacks).
	 */
	// shortcut: one flat price for all four items (Mr. Cat sells them at 10000 each; Blooded Fabric is not on his list), no market price, when a bot's shops or quests give the real one
	public static final long ITEM_PRICE = 10_000L;

	/** The entry items: Portal Stone, Floating Stone, Blooded Fabric, Frintezza's Magic Force Field Removal Scroll. A bot never sells them. */
	public static final int[] ENTRY_ITEMS = { 3865, 7267, 4295, 8073 };

	/** Zones of the lairs whose boss spot is not in a boss zone (Baium's and Antharas's NoRestartZones, Valakas's lair zone): a real player inside keeps the bots out. */
	public static final Map<Integer, Integer> LAIR_ZONES = Map.of(29020, 70051, 29019, 70050, 29028, 12010);

	/** The status every grand boss script uses for "alive, idle, nobody inside". */
	public static final int IDLE = 0;

	/**
	 * @param bossId the grand boss npc
	 * @param minLevel the lowest level the lair lets in (0 = the director's level window only)
	 * @param itemId the item entry takes (0 = none)
	 * @param leaderOnly the item is taken from the channel's leader only, not from every member
	 * @param minBots the fewest bots the raid takes (0 = the module's RaidMinParty)
	 * @param maxBots the most bots the lair lets in (0 = the module's RaidMaxParty)
	 * @param night the boss can be reached only at night
	 * @param inWorld the boss stands in the world while idle (else it is a statue or not spawned until players wake it)
	 * @param at where the party fights when the boss is not in the world (null = where it stands)
	 * @param foughtAs the npc whose numbers, drops and experience the paper fight uses
	 */
	public record Rule(int bossId, int minLevel, int itemId, boolean leaderOnly, int minBots, int maxBots, boolean night, boolean inWorld, int[] at, int foughtAs)
	{
	}

	private static final Map<Integer, Rule> RULES = Map.of(
		29001, new Rule(29001, 0, 0, false, 0, 0, false, true, null, 29001),
		29006, new Rule(29006, 0, 0, false, 0, 0, false, true, null, 29006),
		29014, new Rule(29014, 0, 0, false, 0, 0, false, true, null, 29014),
		29022, new Rule(29022, 0, 0, false, 0, 0, true, true, null, 29022),
		29019, new Rule(29019, 0, 3865, false, 0, 200, false, true, null, 29019),
		29028, new Rule(29028, 0, 7267, false, 0, 200, false, true, null, 29028),
		29020, new Rule(29020, 0, 4295, false, 0, 200, false, false, new int[] { 116033, 17447, 10107 }, 29020),
		// Frintezza is fought as the strong Scarlet van Halisha (29047), the form whose death ends the fight; 4 parties at least (three full ones and one more), 5 at most.
		29045, new Rule(29045, 74, 8073, true, ((4 - 1) * RaidPlanner.PARTY_SIZE) + 1, 5 * RaidPlanner.PARTY_SIZE, false, false, new int[] { 174232, -88020, -5116 }, 29047));

	private GrandBossEntry()
	{
	}

	/** @return the rules of a grand boss, or null when the npc is not one a cold raid takes */
	public static Rule of(int bossId)
	{
		return RULES.get(bossId);
	}

	/** @return the npc a boss is fought as (itself unless its rule says otherwise: Frintezza as the strong Scarlet) */
	public static int foughtId(int bossId)
	{
		final Rule rule = RULES.get(bossId);
		return (rule == null) ? bossId : rule.foughtAs();
	}

	/** @return whether an item is taken from this bot (the leader is the channel's tank) */
	public static boolean needsItem(Rule rule, boolean leader)
	{
		return (rule.itemId() > 0) && (!rule.leaderOnly() || leader);
	}

	/**
	 * @param rule the lair's rule
	 * @param level the bot's level
	 * @param leader whether it would lead the channel (the tank)
	 * @param itemsHeld how many of the entry item it owns
	 * @param adena what it can spend
	 * @return whether the bot may be picked: level, and the entry item owned or paid for
	 */
	public static boolean qualifies(Rule rule, int level, boolean leader, long itemsHeld, long adena)
	{
		return (level >= rule.minLevel()) && affords(rule, leader, itemsHeld, adena);
	}

	/** @return whether a bot in this seat owns the entry item or can pay for it (true when the seat needs none) */
	public static boolean affords(Rule rule, boolean leader, long itemsHeld, long adena)
	{
		return !needsItem(rule, leader) || (itemsHeld > 0L) || (adena >= ITEM_PRICE);
	}

	/**
	 * @param allowed the module's BotGrandBosses switch (False: bots never touch a grand boss, whatever else is true)
	 * @param rule the lair's rule
	 * @param status the boss's status in the boss manager
	 * @param night whether it is night in the game
	 * @param playerThere whether a real player is in the lair or near the boss
	 * @return why the bots stay away (a short text for the log), or null when they may go
	 */
	public static String why(boolean allowed, Rule rule, int status, boolean night, boolean playerThere)
	{
		if (!allowed)
		{
			return "BotGrandBosses is off";
		}
		if (status != IDLE)
		{
			return "its status is " + status + " (dead, or players have started it)";
		}
		if (playerThere)
		{
			return "a player is in or near the lair";
		}
		if (rule.night() && !night)
		{
			return "its door is shut by day";
		}
		return null;
	}

	/** @return the planner's limits for this lair: the lair's cap and floor over the module's */
	public static RaidPlanner.Params params(Rule rule, RaidPlanner.Params base)
	{
		return new RaidPlanner.Params(Math.max(base.minSize(), rule.minBots()), (rule.maxBots() > 0) ? rule.maxBots() : base.maxSize(), base.minWinChance(), base.hitScale(), base.burst(), base.buffCap(), base.healSeconds(), base.maxFightSeconds(), base.skillSeconds(), base.clanWeight(), base.checks());
	}
}
