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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.config.NpcConfig;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;

/**
 * Organizes the cold bots into raid parties that kill raid bosses. Whenever a boss is up, it looks for a team among the bots
 * that are hunting and free to go; if a team can kill the boss ({@link RaidPlanner}) it takes them off hunting, they fight,
 * and the loot is split as evenly as whole items allow into the town stock under the members' own ids. If no team can kill it,
 * the boss waits and is looked at again. The bots are cold for the whole raid. Not covered by the standalone tests (it uses
 * game types); the planner and the loot split it relies on are.
 */
public final class RaidDirector
{
	/** Tuning, from the module settings. {@code sync}: the world's own boss is the one that is killed (see {@link Host#open}), else the director keeps a respawn clock of its own. {@code excluded}: boss ids parties leave alone. {@code retries}: how many times a party that wiped goes again with the same members before it is disbanded; {@code cooldownMs}: how long each member of a disbanded party stays out of every raid party. {@code botGrandBosses}: bots may take the grand bosses at all (RaidWorldSync also needed; off: no bot ever goes for one). */
	public record Config(int minLevel, int maxLevel, int levelsBelow, int levelsAbove, long checkMs, long gatherMs, long cooldownMs, int retries, RaidPlanner.Params planner, boolean sync, Set<Integer> excluded, boolean questBosses, boolean botGrandBosses, boolean formulaFallback)
	{
		/**
		 * No formula fallback: a bot whose damage on a boss is not measured yet is left out of that boss's check, and a team waits on its buff
		 * measures. {@code formulaFallback} (RaidFormulaFallback, FPC-573): such a bot counts at the 2.0 formula's damage at 85%, and a team whose buff
		 * gains are not measured yet goes with none counted.
		 */
		public Config(int minLevel, int maxLevel, int levelsBelow, int levelsAbove, long checkMs, long gatherMs, long cooldownMs, int retries, RaidPlanner.Params planner, boolean sync, Set<Integer> excluded, boolean questBosses, boolean botGrandBosses)
		{
			this(minLevel, maxLevel, levelsBelow, levelsAbove, checkMs, gatherMs, cooldownMs, retries, planner, sync, excluded, questBosses, botGrandBosses, false);
		}
	}

	/**
	 * What kind of boss: WORLD a raid boss with its own spawn, open to every party; QUEST a world raid boss a player quest needs (QUEST_BOSSES), fought only
	 * for bots at that quest's raid stop (RaidQuestBosses); ALTAR a boss a quest script summons at its altar (Q604, Q610, Q616, Q625), spawned by the
	 * director for a bot at that raid stop and removed after; SEPULCHER a Four Sepulchers run for Q620 (the rooms as waves, then the Halisha shadow);
	 * RIFT a Dimensional Rift run of one area (-> {@link DimensionalRifts}): a party of fragment holders fights the rooms of a run as waves, on paper.
	 */
	public enum Kind
	{
		WORLD,
		QUEST,
		ALTAR,
		SEPULCHER,
		RIFT;

		/** @return whether the director puts this boss in the world itself (Host.summon) */
		public boolean summoned()
		{
			return (this == ALTAR) || (this == SEPULCHER);
		}
	}

	/**
	 * A raid boss as the director knows it.
	 * @param delayMs the boss's mean respawn (ALTAR: the script's wait after a kill; SEPULCHER: the give-up wait, see the manager)
	 * @param kind its kind
	 * @param limitMs the longest fight the world allows (ALTAR: the script's despawn timer; SEPULCHER: set per run from the entry time), 0 for none
	 * @param waves SEPULCHER: the rooms fought before the boss, in order (the boss is the last); empty otherwise
	 * @param waveExp SEPULCHER: the experience of every room monster together (before the XP rate)
	 * @param boxKills SEPULCHER: the room kills that roll a Sealed Box (Sepulchers.BOX_MONSTER_MIN..MAX)
	 */
	public record BossInfo(int id, String name, int level, double hp, double pDef, double mDef, double pAtk, double mAtk, int atkSpeed, Point at, long delayMs, long randomMs, List<RaidLoot.Group> loot, double exp, double sp, List<RaidPlanner.Strike> strikes, Kind kind, long limitMs, List<RaidPlanner.Boss> waves, double waveExp, int boxKills)
	{
		/** A world raid boss. */
		public BossInfo(int id, String name, int level, double hp, double pDef, double mDef, double pAtk, double mAtk, int atkSpeed, Point at, long delayMs, long randomMs, List<RaidLoot.Group> loot, double exp, double sp, List<RaidPlanner.Strike> strikes)
		{
			this(id, name, level, hp, pDef, mDef, pAtk, mAtk, atkSpeed, at, delayMs, randomMs, loot, exp, sp, strikes, Kind.WORLD, 0L, List.of(), 0.0, 0);
		}

		/** @return the boss as the planner fights it */
		public RaidPlanner.Boss planned()
		{
			return new RaidPlanner.Boss(id, hp, pAtk, Math.max(0.1, atkSpeed / 500.0), strikes);
		}
	}

	/**
	 * Grand bosses cold raids take (world sync only, and only with {@link Config#botGrandBosses}, True by default; with it off no bot gathers for, pays for, enters or kills one), all eight; each one's lair rules (entry item, night, bot limits, whether it stands in the world) are in {@link GrandBossEntry}.
	 * <ul>
	 * <li>In the world while idle (Queen Ant, Core, Orfen, Zaken, Antharas in its nest, Valakas hidden and dormant): the command kill is handed to the boss's ai/bosses script, whose
	 * onKill sets it DEAD and starts its respawn (none of them uses the killer).</li>
	 * <li>Not in the world while idle (Baium is a statue, Frintezza is spawned by the entry scene): a win does what the script does on the kill (status DEAD, respawn time saved,
	 * its unlock timer started, Baium's statue removed).</li>
	 * </ul>
	 * shortcut: the minions their scripts spawn are on paper once (a few waves of Zaken's, Antharas's first behemoths, Baium's archangels, Frintezza's demons and portraits and the
	 * weak Scarlet), without respawns; Frintezza's songs, Antharas's bombers and the rest of each script's play are not modeled.
	 */
	public static final Set<Integer> GRAND_BOSSES = Set.of(29001, 29006, 29014, 29022, 29019, 29028, 29020, 29045);

	/**
	 * Raid bosses that player quests need killed (Noblesse, Fate's Whisper, the clan reputation and fame quests, Ketra and
	 * Varka, Skirmish with Orcs, Subjugation of Lizardmen). A command kill runs no quest hooks, so parties leave these
	 * alone (whatever RaidExcludeBosses says) unless RaidQuestBosses is on, and then fight one only for a bot whose quest waits on it (Kind.QUEST).
	 */
	public static final Set<Integer> QUEST_BOSSES = Set.of(25035, 25051, 25054, 25126, 25140, 25146, 25220, 25223, 25245, 25252, 25255, 25293, 25299, 25302, 25309, 25312, 25322, 25325, 25514, 25523, 25524);

	/** What the director needs from the manager. */
	public interface Host
	{
		/** @return the bot as a team member against this boss, or null when it cannot go (not free, not strong enough to count) */
		RaidPlanner.Member member(ColdBot bot, BossInfo boss, ColdLife.Context life);

		/**
		 * @return what the bot's body brought to its last raid damage measure (P.Atk, attack speed, accuracy, the boss's P.Def), for the raid check's
		 *         detail line (FPC-571), or null when not measured
		 */
		default String raidNote(long botId)
		{
			return null;
		}

		/**
		 * @param boss the boss being planned for
		 * @param byId the candidates' bots by id
		 * @return the host's own measure of what a party's buffs give each member, or null for the buffers' {@link RaidPlanner.Member#buff} on the whole team
		 */
		default RaidPlanner.Buffs buffs(BossInfo boss, Map<Long, ColdBot> byId)
		{
			return null;
		}

		/**
		 * @param team the team assemble returned
		 * @return whether every buff gain of this team's members (in its own parties) is measured (false: the team is not taken, the boss waits a pass)
		 */
		default boolean settled(RaidPlanner.Buffs buffs, RaidPlanner.Team team)
		{
			return true;
		}

		/**
		 * @param members the raid's members
		 * @param team the planned team
		 * @return the time the team spends getting ready at the boss before the pull (a round of buffs, then rest to full MP)
		 */
		default long prepMs(List<ColdBot> members, RaidPlanner.Team team)
		{
			return 0; // shortcut: a host that cannot read the members' buffs counts no preparation
		}

		/**
		 * @return the bot's MP in a fight against this boss (cold sim 4.0: what its measured damage window spends), or null when not known (2.0, no window):
		 *         a siege then follows only its healers' MP
		 */
		default RaidPlanner.Mana mana(ColdBot bot, BossInfo boss)
		{
			return null;
		}

		/** @return where the boss stands now: the world's boss while it lives (a boss that moves, such as Orfen, is followed), else its saved place */
		default Point where(BossInfo boss)
		{
			return boss.at();
		}

		/** @return whether the boss stands alive in the world with nobody fighting it or near it, so a party may go for it (with sync on) */
		boolean open(BossInfo boss);

		/**
		 * Kills the world's boss with a command kill, so its own respawn timer starts (with sync on). It checks again that the
		 * boss is open, and clears its hate and attacker lists first, so nobody near it gets the boss's real drops.
		 * @return whether the boss died; if not, the party did not take it
		 */
		boolean kill(BossInfo boss);

		/** @return what an item is worth, for splitting the loot */
		long value(int itemId);

		/** @return whether an item is on the wanted list (a boss that drops one is raided first) */
		default boolean wanted(int itemId)
		{
			return false;
		}

		/**
		 * Hands a raider its share of an item: into the town's stock under the bot, or, while bots keep real items, sold
		 * to the town trader at the raid loot price (special loot) or into its bag to sell like other loot.
		 */
		void stock(ColdBot bot, String town, int itemId, long count, List<DecisionLog.Event> events);

		/** Adds experience (and SP) to a bot, with the level-ups. */
		void experience(ColdBot bot, long exp, long sp, List<DecisionLog.Event> events);

		/** Takes what a bot used up in a fight of this many seconds (shots, potions) as it does in hunting, and records the shot demand; {@code tank}: it held the boss (on 4.0 the only one who drinks). */
		void supplies(ColdBot bot, double fightSeconds, boolean tank, List<DecisionLog.Event> events);

		/** Writes the bot's row now, so a raid's result (and the bot being away) is not lost if the server stops before its next resolve. */
		void save(ColdBot bot);

		/**
		 * Gives a bot back something it paid (a clan hall registration), whether it is cold or hot at this moment: a cold bot on its row under its lock, a hot one through
		 * its live character's bag on a game thread.
		 * @param bot the bot
		 * @param itemId the item (57 for adena)
		 * @param count how many
		 * @return whether it was paid; false only while the bot is between cold and hot (no row to write and no character to pay), so the caller tries again
		 */
		boolean refund(ColdBot bot, int itemId, long count);

		/**
		 * The raid points a member of the party that killed the boss earns (RaidBoss.doDie, RaidBoss.java:83: each member of the killer's party), which rank it
		 * for the weekly clan reputation of the raid ranking (RaidBossPointsManager.java:173).
		 */
		default void raidPoints(ColdBot bot, BossInfo boss)
		{
		}

		/**
		 * The boss's souls for the soul crystal a member of the winning raid holds (LevelUpCrystalData: the whole killer's party, one random member of it, or
		 * the last hit, by the boss's absorb type for the crystal's stage).
		 * @param inKillerParty whether it is in the party that landed the last hit
		 * @param chosen whether it is the one member of that party the random and last-hit souls go to
		 */
		default void raidSouls(ColdBot bot, BossInfo boss, boolean inKillerParty, boolean chosen, List<DecisionLog.Event> events)
		{
		}

		/** @return whether a world boss is up and free apart from players standing near it (a live raid may be fought with them watching) */
		default boolean upForLive(BossInfo boss)
		{
			return false;
		}

		/** @return whether live raids are switched on (HotRaids); off by default: every raid is fought on paper */
		default boolean hotRaidsOn()
		{
			return false;
		}

		/** @return whether another live raid may start now (a run slot free) */
		default boolean hotRaidRoom()
		{
			return false;
		}

		/** @return whether a live (hot) bot may join a raid that is fought live (FPC-800) */
		default boolean hotRaidCandidate(ColdBot bot)
		{
			return false;
		}

		/**
		 * Hands a world raid to the live raid runtime (HotRaids, {@link HotRaidParties}): its members go live near the boss and fight the real one.
		 * @param boss the boss
		 * @param leaderId the planned tank, who leads the party (0 for none)
		 * @param members the members
		 * @param town the town they go home to
		 * @return null when the raid is fought live, else why it stays on paper for now (tried again on the next pass until its paper end)
		 */
		default String hotRaid(BossInfo boss, long leaderId, List<ColdBot> members, String town)
		{
			return "live raids are off";
		}

		/** @return how a live raid on this boss stands: null when none runs */
		default HotRaidParties.Outcome hotRaidResult(int bossId)
		{
			return null;
		}

		/** @return the bots that really fought the live raid on this boss (FPC-813), or null to credit the whole plan */
		default java.util.Set<Long> hotRaidFought(int bossId)
		{
			return null;
		}

		/** @return why the live raid on this boss ended */
		default String hotRaidWhy(int bossId)
		{
			return "";
		}

		/** The director has the live raid's result: its party breaks up and goes home. */
		default void hotRaidDone(int bossId)
		{
		}

		/** FPC-864: @return how dangerous the boss's minions are (each minion's skill 2 + bow 1, added up); 0 with none or none dangerous */
		default int minionDanger(BossInfo boss)
		{
			return 0;
		}

		/** FPC-862: @return whether the bot was found short of supplies at a live raid and has not restocked since */
		default boolean raidShort(ColdBot bot)
		{
			return false;
		}

		/** FPC-858: @return the members of the live raid on this boss that the director must replace, keep or drop (bot id to why) */
		default Map<Long, String> hotRaidMissing(int bossId)
		{
			return Map.of();
		}

		/** FPC-858: puts the bot in the missing member's place. @return null when it was taken, else why not */
		default String hotRaidReplace(BossInfo boss, long oldId, ColdBot bot)
		{
			return "live raids are off";
		}

		/** FPC-858: no bot takes the missing member's place: it goes as it is (keep), the raid is called off (fatal), or it is dropped. */
		default void hotRaidUnreplaced(int bossId, long oldId, boolean keep, String fatal)
		{
		}

		/** @return whether the director may put this ALTAR or SEPULCHER boss in the world now (the altar is free, the hall empty of players) */
		boolean summonable(BossInfo boss);

		/** Puts the boss in the world with the server's own spawn call; @return false when it could not (a player's summon came first) */
		boolean summon(BossInfo boss);

		/** @return whether the boss the director summoned still stands alive */
		boolean summoned(BossInfo boss);

		/** Takes the summoned boss out of the world (and puts back what the script would: the altar's totem, the respawn wait after a kill). */
		void unsummon(BossInfo boss, boolean killed);

		/** @return whether a cold run may go into this RIFT area now: it has a free room and no real player stands in any room of it (none by default: no rift runs) */
		default boolean riftOpen(BossInfo area)
		{
			return false;
		}

		/** @return the RIFT area's run through these rooms (waves, experience, loot, hold time), or null when its data is missing */
		default BossInfo riftRun(BossInfo area, List<Integer> rooms)
		{
			return null;
		}
	}

	private static final double[] PARTY_EXP = { 1.0, 1.30, 1.39, 1.50, 1.54, 1.58, 1.63, 1.67, 1.72 };

	/**
	 * @param fightAt when the party is at the boss: an ALTAR or SEPULCHER boss is summoned then (a SEPULCHER run enters then)
	 * @param riders bots whose quest waits on the boss but stand too far above it to fight (the raid curse): they go with the party, do not fight, and take
	 *            only the quest's item from the kill (FPC-877); not in the team, so the fight, the loot, the experience and the deaths are the members' alone
	 */
	private record Raid(BossInfo boss, List<ColdBot> members, RaidPlanner.Team team, long endAt, String town, int attempt, long fightAt, ClanRaid clan, List<ColdBot> riders)
	{
		Raid(BossInfo boss, List<ColdBot> members, RaidPlanner.Team team, long endAt, String town, int attempt, long fightAt, ClanRaid clan)
		{
			this(boss, members, team, endAt, town, attempt, fightAt, clan, List.of());
		}

		/** @return the members and the riders: every bot the raid holds */
		List<ColdBot> held()
		{
			if (riders.isEmpty())
			{
				return members;
			}
			final List<ColdBot> all = new ArrayList<>(members);
			all.addAll(riders);
			return all;
		}
	}

	/**
	 * A living clan's raid goal (Phase 3): the director looks for a party among the clan's free members first and fills it with
	 * other bots only when the clan alone cannot win, never more of them than {@code outsiderPercent} of the party. The drop a
	 * member wants goes to that member first.
	 * @param clanId the clan
	 * @param members the bot ids of its members
	 * @param bossId the boss
	 * @param wanted the drop a member wants (0 for the loot)
	 * @param forBot the member who wants it (0 for none)
	 * @param outsiderPercent the most outside bots in the party, in percent of it
	 */
	public record ClanRaid(int clanId, Set<Long> members, int bossId, int wanted, long forBot, double outsiderPercent)
	{
	}

	/**
	 * How a clan raid went.
	 * @param clanId the clan
	 * @param bossId the boss
	 * @param boss its name
	 * @param won whether the party killed it
	 * @param gone whether the boss was gone or busy, so the party never fought
	 * @param members the clan members in the party
	 * @param outsiders the other bots in it
	 * @param gotWanted whether the drop a member wanted came and went to that member
	 */
	public record ClanResult(int clanId, int bossId, String boss, boolean won, boolean gone, int members, int outsiders, boolean gotWanted)
	{
	}

	private final Map<Integer, ClanRaid> _clanRaids = new HashMap<>(); // clan -> the raid its leader asked for
	private volatile Set<Integer> _clanBossIds = Set.of(); // the bosses of _clanRaids, read without the lock by the measurer's queue (FPC-568)
	private final List<ClanResult> _clanResults = new ArrayList<>();
	private final Map<Integer, String> _clanWhy = new HashMap<>(); // clan -> why its raid did not set off at the last check (FPC-514), not saved: worked out again at each check

	private static final Logger LOGGER = Logger.getLogger(RaidDirector.class.getName());

	private final Random _random;
	private final Config _config;
	private final Map<Integer, Long> _respawnAt = new HashMap<>(); // boss -> when it is up again (0 = up)
	private final Map<Integer, Long> _retryAt = new HashMap<>(); // boss -> not before (after a party found it gone)
	private final Map<Long, Long> _cooldownUntil = new HashMap<>(); // bot -> not in a raid party before (after a disbanded party)
	private final List<Raid> _raids = new ArrayList<>();
	private final Set<Raid> _entered = new HashSet<>(); // raids whose summon (or sepulcher entry) was tried, or whose live fight (HotRaids) was offered
	private final Set<Raid> _live = new HashSet<>(); // raids fought live by the hot raid runtime (HotRaids): their end is its result, not endAt
	private final Set<Raid> _liveOnly = new HashSet<>(); // raids with a live member (FPC-800): they go live at once or are called off, never fought on paper
	private final Set<Integer> _summoned = new HashSet<>(); // ALTAR and SEPULCHER bosses of running raids the director has put in the world
	private final Map<Integer, String> _grandNote = new HashMap<>(); // grand boss -> the last thing logged about it (logged again only when it changes)
	private final RaidStats _stats = new RaidStats(20); // how each boss has gone, against what the model said
	private List<BossInfo> _bosses = List.of();
	private List<BossInfo> _rifts = List.of(); // the six Dimensional Rift areas (Kind.RIFT), kept apart from the raid bosses
	private long _nextCheck;
	private final Map<Integer, Boolean> _bossUp = new HashMap<>(); // world boss -> whether it was free at the last check (FPC-556); unknown counts as up
	private long _nextSurvey; // when the next hourly raid survey line is due (FPC-558)
	private boolean _sepulcherSpeedLogged; // the 'halls run on the sim clock' line is logged once per faster stretch
	private volatile boolean _dirty;
	private volatile Host _host; // the host of the last pass, for clanMayUse (FPC-819)

	public RaidDirector(Random random, Config config)
	{
		_random = random;
		_config = config;
	}

	/** @param on module.ini BotDimensionalRift */
	public static void setRiftRuns(boolean on)
	{
		DimensionalRifts.setRuns(on);
	}

	/** @param areas the Dimensional Rift areas cold parties may run (Kind.RIFT, one per area) */
	public synchronized void setRifts(List<BossInfo> areas)
	{
		_rifts = List.copyOf(areas);
	}

	/** @param bosses the raid bosses this server has, in the level range (set once the game data is loaded) */
	public synchronized void setBosses(List<BossInfo> bosses)
	{
		_bosses = List.copyOf(bosses);
		final Map<Integer, Integer> levels = new HashMap<>();
		final Map<Integer, Long> giveUp = new HashMap<>();
		final Set<Integer> rideAlong = new HashSet<>();
		for (BossInfo boss : bosses)
		{
			levels.put(boss.id(), boss.level());
			giveUp.put(boss.id(), giveUpMs(boss));
			if (boss.kind() == Kind.QUEST)
			{
				rideAlong.add(boss.id()); // FPC-877: a quest holder above the curse goes along without fighting (riders)
			}
		}
		ColdLife.setRaidBosses(levels, giveUp, levelsAbove(), rideAlong); // a side quest's raid stop is only taken for a boss parties go to
	}

	/**
	 * How long a bot waits at a raid stop for this boss before it drops the quest: the boss's longest respawn (delay + random: it may have just died),
	 * plus one director check for every party attempt (RaidCheckMinutes x (RaidRetries + 1)) to send a team once it is up.
	 * shortcut: a boss that is up but too strong for every team keeps a bot waiting this long; upgrade by counting the checks that found no team.
	 */
	public long giveUpMs(BossInfo boss)
	{
		return boss.delayMs() + boss.randomMs() + ((_config.retries() + 1L) * _config.checkMs());
	}

	/** @return the record of how the raid fights have gone (see {@link RaidStats}) */
	public RaidStats stats()
	{
		return _stats;
	}

	public synchronized int bossCount()
	{
		return _bosses.size();
	}

	/** @return whether any raid is under way (the bots in it are held) */
	public synchronized boolean busy(long botId)
	{
		for (Raid raid : _raids)
		{
			for (ColdBot member : raid.held())
			{
				if (member.getId() == botId)
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Frees bots whose saved activity says they were raiding when the server stopped: raids are not saved, so they go back to hunting.
	 * @param bots all bots
	 */
	public synchronized void recover(List<ColdBot> bots)
	{
		for (ColdBot bot : bots)
		{
			if (ColdLife.RAIDING.equals(bot.getActivity()) && !busy(bot.getId()))
			{
				bot.setLeg(null);
				bot.setActivity(ColdLife.HUNTING);
			}
		}
	}

	/**
	 * One step: ends the raids that are over, then looks for teams for the bosses that are up.
	 * @param now now
	 * @param bots all bots
	 * @param life the shared context
	 * @param host the manager
	 */
	public synchronized void tick(long now, List<ColdBot> bots, ColdLife.Context life, Host host)
	{
		_host = host;
		for (Raid raid : new ArrayList<>(_raids))
		{
			if ((raid.boss().kind() == Kind.SEPULCHER) && (now >= raid.fightAt()) && !_entered.contains(raid) && !Sepulchers.entryOpen(hallClock(now)))
			{
				// A late tick reached the entry after the window closed: no pass is spent, the party waits for the next window when its planned fight fits
				// that window's time (entry at minute 55: the shortest); else it turns back as from a hall that was taken (no loss).
				_raids.remove(raid);
				final Raid later = sepulcherLater(raid, now);
				if (later != null)
				{
					_raids.add(later);
				}
				else
				{
					finish(raid, now, life, host);
				}
				continue;
			}
			if ((raid.boss().kind() == Kind.RIFT) && (now >= raid.fightAt()) && _entered.add(raid) && host.riftOpen(raid.boss()) && enterRift(raid, host))
			{
				_summoned.add(raid.boss().id()); // the run is in: a run turned back at the door (a player in the area, a missing Fragment) is gone at its end
			}
			if (raid.boss().kind().summoned() && (now >= raid.fightAt()) && _entered.add(raid))
			{
				if (host.summonable(raid.boss()) && host.summon(raid.boss()))
				{
					_summoned.add(raid.boss().id());
					if (raid.boss().kind() == Kind.SEPULCHER)
					{
						raid.members().forEach(ColdLife::sepulcherEntered); // the passes are spent at entry, win or lose
					}
				}
			}
			if (_live.contains(raid))
			{
				final HotRaidParties.Outcome outcome = host.hotRaidResult(raid.boss().id());
				if (outcome == HotRaidParties.Outcome.RUNNING)
				{
					refill(raid, bots, now, life, host); // FPC-858: missing members replaced, kept or dropped while the party gathers
					continue;
				}
				_raids.remove(raid);
				_entered.remove(raid);
				_live.remove(raid);
				_liveOnly.remove(raid);
				finishLive(raid, (outcome == null) ? HotRaidParties.Outcome.GONE : outcome, now, life, host);
				continue;
			}
			// A live raid does not need the boss free of players (they may watch, as in L2Solo): only alive and not fought by someone else.
			// A refusal (the live limit, a member that cannot go live, the boss busy) is logged once and tried again on the next pass until the paper end.
			if (_liveOnly.contains(raid) && !(livable(raid) && host.hotRaidsOn()))
			{
				callOffLive(raid, "live raids are off or the raid is not one that can be fought live", now, life, host);
				continue;
			}
			if (livable(raid) && (now >= raid.fightAt()) && (now < raid.endAt()) && host.hotRaidsOn())
			{
				final String refused = host.hotRaid(raid.boss(), raid.team().tankId(), raid.members(), raid.town());
				if (refused == null)
				{
					_live.add(raid);
					_entered.add(raid);
					continue;
				}
				if (_liveOnly.contains(raid))
				{
					callOffLive(raid, refused, now, life, host); // FPC-800: a raid with live members is never fought on paper
					continue;
				}
				if (_entered.add(raid))
				{
					LOGGER.info("LivingPopulation: the raid party of " + raid.members().size() + " on " + raid.boss().name() + " cannot go live yet (" + refused + "); it stays on paper until it can.");
					for (ColdBot bot : raid.members())
					{
						synchronized (bot)
						{
							bot.getDecisions().add(now, null, "Its raid party on " + raid.boss().name() + " cannot fight live yet: " + refused);
						}
					}
				}
			}
			if (now >= raid.endAt())
			{
				_raids.remove(raid);
				_entered.remove(raid);
				finish(raid, now, life, host);
			}
		}
		if ((now < _nextCheck) || (_bosses.isEmpty() && _rifts.isEmpty()))
		{
			return;
		}
		_nextCheck = now + _config.checkMs();
		if (LivingClock.speed() <= 1)
		{
			_sepulcherSpeedLogged = false;
		}
		else if (!_sepulcherSpeedLogged)
		{
			_sepulcherSpeedLogged = true;
			LOGGER.info("LivingPopulation: the Four Sepulchers halls run on the sim calendar at " + LivingClock.speed() + "x (the entry minute is the sim hour's minute, the stock schedule: entry open from minute " + Sepulchers.ENTRY_TIME + ", rooms at the next hour, put out " + Sepulchers.EVENT_TIME + " minutes after the entry).");
		}
		ColdLife.setSepulcherLongestHunt(longestSepulcherHunt(bots, life));
		_cooldownUntil.values().removeIf(until -> until <= now);
		final Set<Long> taken = new HashSet<>();
		for (Raid raid : _raids)
		{
			for (ColdBot member : raid.held())
			{
				taken.add(member.getId());
			}
		}
		final Survey survey = (now >= _nextSurvey) ? new Survey(bots) : null;
		if (survey != null)
		{
			_nextSurvey = now + SURVEY_MS;
		}
		final List<BossInfo> bosses = new ArrayList<>(_bosses);
		if (DimensionalRifts.runs())
		{
			bosses.addAll(_rifts); // a stated choice: rift areas sort in with the world bosses by level (never ahead as a wanted drop), so a rift can take bots before lower-level bosses are considered
		}
		// A boss that drops something on the wanted list first (a recipe the server is after), then the best loot.
		final Map<Integer, Boolean> wants = new HashMap<>();
		for (BossInfo boss : bosses)
		{
			wants.put(boss.id(), (boss.kind() != Kind.RIFT) && dropsWanted(boss, host)); // a rift area's Anakazel loot never puts it ahead of the world bosses
		}
		// FPC-864: among bosses that would be fought live, the one with the least dangerous minions first (the live raid limit is often 1, and the
		// highest level boss with skill and archer minions only lost it); a wanted drop still comes first, paper raids keep the level order.
		final Map<Integer, Integer> danger = new HashMap<>();
		for (BossInfo boss : bosses)
		{
			danger.put(boss.id(), live(boss, host) ? host.minionDanger(boss) : 0);
		}
		bosses.sort((x, y) ->
		{
			final int byWant = Boolean.compare(wants.get(y.id()), wants.get(x.id()));
			if (byWant != 0)
			{
				return byWant;
			}
			final int byDanger = Integer.compare(danger.get(x.id()), danger.get(y.id()));
			return (byDanger != 0) ? byDanger : Integer.compare(y.level(), x.level());
		});
		for (ClanRaid clan : new ArrayList<>(_clanRaids.values()))
		{
			final BossInfo boss = boss(clan.bossId());
			// shortcut: a clan's goal never takes a grand boss (the lair rules - entry item, team size, night - are applied on the world path only); upgrade by running them in clanTeam
			if ((boss == null) || (boss.kind() != Kind.WORLD) || GRAND_BOSSES.contains(boss.id()) || !free(boss, now, host) || _raids.stream().anyMatch(raid -> clan.equals(raid.clan())))
			{
				_clanWhy.put(clan.clanId(), ((boss == null) || (boss.kind() != Kind.WORLD) || GRAND_BOSSES.contains(boss.id())) ? "the boss is not one a clan raid takes" : _raids.stream().anyMatch(raid -> clan.equals(raid.clan())) ? "its raid is under way" : "the boss was not up or not free (dead, fought, a player near it, or a retry wait)");
				continue;
			}
			final Map<Long, ColdBot> byId = new HashMap<>();
			final List<ColdBot> switched = new ArrayList<>();
			try
			{
				final List<RaidPlanner.Member> candidates = candidates(boss, bots, life, host, taken, now, byId, switched);
				final java.util.function.LongUnaryOperator clanOf = id -> byId.containsKey(id) ? byId.get(id).getClanId() : 0L;
				final RaidPlanner.Buffs buffs = candidates.isEmpty() ? null : host.buffs(boss, byId);
				final RaidPlanner.Team team = clanTeam(boss, clan, candidates, clanOf, buffs);
				final Point at = host.where(boss);
				final Town town = life.catalog().nearestShoppingTown(at);
				if ((team == null) || (town == null) || !host.settled(buffs, team))
				{
					_clanWhy.put(clan.clanId(), (town == null) ? "no shopping town near the boss" : (team != null) ? "its team's buffs are still being measured" : clanShortfall(boss, clan, bots, candidates, byId, life, taken, now));
					continue; // the goal waits (or its team's buffs are still being measured)
				}
				_clanRaids.remove(clan.clanId());
				clanBossesChanged();
				_clanWhy.remove(clan.clanId());
				final long arrive = now + _config.gatherMs() + travelMs(at, town);
				final boolean started = start(boss, team, byId, at, now, arrive, arrive, arrive, town, life, taken, host, clan, List.of());
				settle(switched, started ? team : null, now, life); // after the start: if it threw, the finally puts them back; a raid that did not start books no switch
			}
			finally
			{
				settle(switched, null, now, life); // the bots that did not go back to their subclass
			}
		}
		for (BossInfo boss : bosses)
		{
			if (boss.kind() == Kind.RIFT)
			{
				if (LivingClock.speed() > 1)
				{
					continue; // the rooms' jump timers are wall time (DimensionalRift): no runs are planned while the cold simulation runs faster
				}
				startRift(boss, bots, life, host, taken, now);
				continue;
			}
			final boolean summoned = boss.kind().summoned();
			final boolean up = free(boss, now, host);
			if (boss.kind() == Kind.WORLD)
			{
				_bossUp.put(boss.id(), up);
			}
			if (!up)
			{
				if ((survey != null) && (boss.kind() == Kind.WORLD) && !GRAND_BOSSES.contains(boss.id()) && survey.near(boss))
				{
					survey._down++;
				}
				continue;
			}
			final Map<Long, ColdBot> byId = new HashMap<>();
			final List<ColdBot> switched = new ArrayList<>();
			try
			{
				final List<RaidPlanner.Member> candidates = candidates(boss, bots, life, host, taken, now, byId, switched);
				final GrandBossEntry.Rule entry = GrandBossEntry.of(boss.id());
				final int inLevel = candidates.size();
				if (entry != null)
				{
					// A lair's entry: the level it lets in, and the entry item owned or paid for. A leader-only item (Frintezza's scroll) is checked on the elected tank below.
					candidates.removeIf(m -> !GrandBossEntry.qualifies(entry, byId.get(m.id()).getLevel(), !entry.leaderOnly() && (m.seat() == RaidPlanner.Seat.TANK), byId.get(m.id()).getItems().held(entry.itemId()), byId.get(m.id()).getAdena()));
				}
				final Set<Long> questers = new HashSet<>();
				for (RaidPlanner.Member member : candidates)
				{
					if (ColdLife.waitsOnRaid(byId.get(member.id()), boss.id(), life))
					{
						questers.add(member.id());
					}
				}
				final List<ColdBot> riders = riders(boss, bots, life, taken, now); // FPC-877: quest holders above the curse go along without fighting
				if ((boss.kind() != Kind.WORLD) && questers.isEmpty() && riders.isEmpty())
				{
					continue; // a quest's boss is fought only for a bot whose quest waits on it
				}
				final Point at = summoned ? boss.at() : host.where(boss); // a world boss that moves (Orfen) is followed; a summoned one appears where the script puts it
				final Town town = life.catalog().nearestShoppingTown(at);
				if (town == null)
				{
					continue;
				}
				final long arrive = now + _config.gatherMs() + travelMs(at, town);
				final Sepulchers.Window window = (boss.kind() == Kind.SEPULCHER) ? Sepulchers.window(now, hallClock(now), arrive) : null; // the script's entry minute is on the wall clock at 1x, the sim hour's minute above it
				final long entryAt = (window != null) ? window.entryAt() : arrive;
				final long limitMs = (window != null) ? window.limitMs() : boss.limitMs();
				final RaidPlanner.Params p = live(boss, host) ? planner(boss, host) : (entry == null) ? _config.planner() : GrandBossEntry.params(entry, _config.planner());
				// The raid checks (FPC-573) are for raid bosses and grand bosses; a sepulcher run (rooms in waves) keeps the win chance.
				final RaidPlanner.Params limited = (limitMs <= 0L) ? p : p.withMaxFight(Math.min(p.maxFightSeconds(), limitMs / 1000.0));
				final RaidPlanner.Params params = (boss.kind() == Kind.SEPULCHER) ? new RaidPlanner.Params(limited.minSize(), limited.maxSize(), limited.minWinChance(), limited.hitScale(), limited.burst(), limited.buffCap(), limited.healSeconds(), limited.maxFightSeconds(), limited.skillSeconds(), limited.clanWeight()) : limited;
				final java.util.function.LongUnaryOperator clanOf = id -> byId.containsKey(id) ? byId.get(id).getClanId() : 0L;
				// shortcut: a sepulcher run is fought with the buffers' Member.buff on the whole team (RaidPlanner.fightWaves takes no host buff measure), so it waits on no measuring; upgrade with a fightWaves that takes Buffs.
				final RaidPlanner.Buffs buffs = (candidates.isEmpty() || (boss.kind() == Kind.SEPULCHER)) ? null : host.buffs(boss, byId);
				RaidPlanner.Team team = (boss.kind() == Kind.SEPULCHER) ? sepulcherTeam(boss, candidates, questers, byId, params) : (boss.kind() == Kind.WORLD) ? RaidPlanner.assemble(boss.planned(), candidates, params, clanOf, buffs) : questTeam(boss, candidates, questers, params, clanOf, buffs, !riders.isEmpty());
				// The seat that pays for a leader-only item is the elected tank: one who cannot pay is passed over and the team is made again.
				while ((team != null) && (entry != null) && entry.leaderOnly())
				{
					final long tank = leaderOf(team);
					final ColdBot leader = byId.get(tank);
					if ((leader == null) || GrandBossEntry.affords(entry, true, leader.getItems().held(entry.itemId()), leader.getAdena()))
					{
						break;
					}
					candidates.removeIf(m -> m.id() == tank);
					team = RaidPlanner.assemble(boss.planned(), candidates, params, clanOf, buffs);
				}
				if (entry != null)
				{
					note(boss, team != null, (team == null) ? (candidates.size() + " of " + inLevel + " bots in its level window qualify (entry item owned or " + GrandBossEntry.ITEM_PRICE + " adena); no team of " + params.minSize() + " to " + params.maxSize() + " wins") : ("a team of " + team.members().size() + " goes, win chance " + Math.round(team.winChance() * 100.0) + "%"));
				}
				if ((team != null) && (window != null))
				{
					// The rooms start when the party is ready (start: max(rooms, arrive + prep)) but the hall puts it out at the window's end all the same: a
					// party that gets ready late has that much less time, so the run is planned again on what is left, and must still fit after its own prep.
					final long left = window.leftMs(readyAt(team, byId, arrive, host));
					if (left < limitMs)
					{
						team = (left <= 0L) ? null : sepulcherTeam(boss, candidates, questers, byId, new RaidPlanner.Params(p.minSize(), p.maxSize(), p.minWinChance(), p.hitScale(), p.burst(), p.buffCap(), p.healSeconds(), Math.min(p.maxFightSeconds(), left / 1000.0), p.skillSeconds(), p.clanWeight()));
						if ((team != null) && ((team.killSeconds() * 1000.0) > window.leftMs(readyAt(team, byId, arrive, host))))
						{
							team = null;
						}
					}
				}
				if ((team != null) && (team.members().size() > RaidPlanner.PARTY_SIZE) && team.members().stream().anyMatch(member -> (byId.get(member.id()) != null) && byId.get(member.id()).isHotLock()))
				{
					// FPC-800: a team with live bots is only fought live, and a live raid is one party: plan it again from the cold bots alone.
					candidates.removeIf(member -> (byId.get(member.id()) != null) && byId.get(member.id()).isHotLock());
					team = candidates.isEmpty() ? null : RaidPlanner.assemble(boss.planned(), candidates, params, clanOf, buffs);
				}
				final boolean settled = (team != null) && host.settled(buffs, team);
				if ((survey != null) && (entry == null) && (boss.kind() == Kind.WORLD) && (inLevel > 0))
				{
					survey.add(boss, candidates, team, settled, params, clanOf, buffs, byId, host);
				}
				if (!settled)
				{
					continue; // the boss waits (or its team's buffs are still being measured)
				}
				final List<ColdBot> riding = ridersFor(team, riders);
				if ((boss.kind() == Kind.QUEST) && riding.isEmpty() && team.members().stream().noneMatch(member -> questers.contains(member.id())))
				{
					continue; // no quest holder fights in it and none has room to ride along: nobody's quest gains from the kill
				}
				final boolean started = start(boss, team, byId, at, now, arrive, entryAt, (window != null) ? window.roomsAt() : arrive, town, life, taken, host, null, riding);
				settle(switched, started ? team : null, now, life); // after the start: if it threw, the finally puts them back; a raid that did not start (an entry item unpaid) books no switch
			}
			finally
			{
				settle(switched, null, now, life); // the bots that did not go back to their subclass
			}
		}
		if (survey != null)
		{
			survey.log();
		}
	}

	/** How often the raid survey line is written: once a sim hour (FPC-558). */
	private static final long SURVEY_MS = 3_600_000L;

	/** The most bosses the survey line names among those whose best team falls short of the win chance. */
	private static final int SURVEY_NAMED = 5;

	/** How many of the closest bosses get a detail line with their best team's numbers (FPC-566). */
	private static final int SURVEY_DETAIL = 3;

	/** How many of a team's damage dealers the raid check's dealers line names (FPC-571). */
	private static final int SURVEY_DEALERS = 8;

	/**
	 * One check's account of why the world raid bosses with bots in their level range got no party (FPC-558). Before this only the grand
	 * bosses said why they waited; a run where no boss above level 25 was ever raided said nothing about the cause.
	 */
	private final class Survey
	{
		private final int _lowest;
		private final int _highest;
		int _down;
		int _went;
		int _few;
		int _noTank;
		int _noHealer;
		int _measuring;
		int _weak;
		private final List<double[]> _short = new ArrayList<>(); // {chance, team size, kill minutes, index into _shortNames}
		private final List<String> _shortNames = new ArrayList<>();
		private final List<String> _shortDetail = new ArrayList<>(); // RaidPlanner.explain of each best team (FPC-566)
		private final List<String> _shortDealers = new ArrayList<>(); // each best team's damage dealers one by one (FPC-571)

		/** @return the team's damage dealers, strongest first: level, class, measured damage with and without shots, weapon, shots held, body note */
		private String dealers(RaidPlanner.Team team, Map<Long, ColdBot> byId, Host host)
		{
			final List<RaidPlanner.Member> dealers = new ArrayList<>();
			for (RaidPlanner.Member member : team.members())
			{
				if (member.seat() == RaidPlanner.Seat.DAMAGE)
				{
					dealers.add(member);
				}
			}
			dealers.sort((a, b) -> Double.compare(b.dps(), a.dps()));
			final StringBuilder sb = new StringBuilder();
			for (int i = 0; (i < dealers.size()) && (i < SURVEY_DEALERS); i++)
			{
				final RaidPlanner.Member member = dealers.get(i);
				final ColdBot bot = byId.get(member.id());
				sb.append((i == 0) ? "" : "; ");
				if (bot == null)
				{
					sb.append("bot ").append(member.id());
				}
				else
				{
					final Integer weapon = ColdLife.gearOf(bot).get(LivingGear.Slot.WEAPON);
					sb.append(bot.getName()).append(" level ").append(bot.getLevel()).append(" class ").append(bot.getClassId());
					sb.append(" weapon ").append((weapon == null) ? "none" : ClanGoalDirector.name(weapon));
					sb.append(", shots ").append(bot.getSoulshots());
				}
				sb.append(": ").append(Math.round(member.dps())).append("/s, without shots ").append(Math.round(member.plainDps())).append("/s");
				final String note = host.raidNote(member.id());
				if (note != null)
				{
					sb.append(" (").append(note).append(')');
				}
			}
			return (sb.length() == 0) ? "none" : sb.toString();
		}

		Survey(List<ColdBot> bots)
		{
			int lowest = Integer.MAX_VALUE;
			int highest = 0;
			for (ColdBot bot : bots)
			{
				lowest = Math.min(lowest, bot.getLevel());
				highest = Math.max(highest, bot.getLevel());
			}
			_lowest = lowest;
			_highest = highest;
		}

		/** @return whether some bot's level could be in the boss's range */
		boolean near(BossInfo boss)
		{
			return (_highest >= (boss.level() - _config.levelsBelow())) && (_lowest <= topLevel(boss));
		}

		void add(BossInfo boss, List<RaidPlanner.Member> candidates, RaidPlanner.Team team, boolean settled, RaidPlanner.Params params, java.util.function.LongUnaryOperator clanOf, RaidPlanner.Buffs buffs, Map<Long, ColdBot> byId, Host host)
		{
			if (team != null)
			{
				if (settled)
				{
					_went++;
				}
				else
				{
					_measuring++;
				}
				return;
			}
			if (candidates.size() < params.minSize())
			{
				_few++;
				return;
			}
			if (candidates.stream().noneMatch(m -> m.seat() == RaidPlanner.Seat.TANK))
			{
				_noTank++;
				return;
			}
			if (candidates.stream().noneMatch(m -> m.seat() == RaidPlanner.Seat.HEALER))
			{
				_noHealer++;
				return;
			}
			_weak++;
			// The best this pass could do: every candidate in (up to the size cap), whatever the chance.
			final int all = Math.min(params.maxSize(), candidates.size());
			final RaidPlanner.Team best = RaidPlanner.assemble(boss.planned(), candidates, params.withSizes(all, all, 0.0), clanOf, buffs);
			if (best != null)
			{
				_shortNames.add(boss.name() + " (level " + boss.level() + ")");
				_shortDetail.add(RaidPlanner.explain(boss.planned(), best, params, buffs));
				_shortDealers.add(dealers(best, byId, host));
				_short.add(new double[]
				{
					best.winChance(),
					best.members().size(),
					best.killSeconds() / 60.0,
					_shortNames.size() - 1
				});
			}
		}

		void log()
		{
			final int looked = _down + _went + _few + _noTank + _noHealer + _measuring + _weak;
			if (looked == 0)
			{
				return;
			}
			_short.sort((x, y) -> Double.compare(y[0], x[0]));
			final StringBuilder closest = new StringBuilder();
			for (int i = 0; (i < _short.size()) && (i < SURVEY_NAMED); i++)
			{
				final double[] row = _short.get(i);
				closest.append((i == 0) ? "" : "; ").append(_shortNames.get((int) row[3])).append(' ').append(Math.round(row[0] * 100.0)).append("% with ").append((int) row[1]).append(" bots, kill ").append(Double.isFinite(row[2]) ? Math.round(row[2]) + " min" : "never");
			}
			LOGGER.info("LivingPopulation: raid check, world bosses in the bots' level range: " + _went + " got a party, " + _down + " down (dead, fought or a retry wait), " + _few + " with under " + _config.planner().minSize() + " free bots in range, " + _noTank + " with no tank among them, " + _noHealer + " with no healer, " + _measuring + " waiting on buff measuring, " + _weak + " where the best team stays under the " + Math.round(_config.planner().minWinChance() * 100.0) + "% win chance" + (closest.length() == 0 ? "" : (" (closest: " + closest + ")")) + ".");
			// The closest bosses' best teams in numbers (FPC-566): what the fight model was given and what it made of it.
			for (int i = 0; (i < _short.size()) && (i < SURVEY_DETAIL); i++)
			{
				final double[] row = _short.get(i);
				LOGGER.info("LivingPopulation: raid check detail, " + _shortNames.get((int) row[3]) + " at " + Math.round(row[0] * 100.0) + "%: " + _shortDetail.get((int) row[3]) + ".");
				LOGGER.info("LivingPopulation: raid check dealers, " + _shortNames.get((int) row[3]) + ": " + _shortDealers.get((int) row[3]) + ".");
			}
		}
	}

	/**
	 * Whether a clan's raid goal may be (or stay) on this boss (FPC-556): a world boss (not a grand boss, a quest boss or a rift) that was up at the
	 * last check and that no other clan's raid goal or raid is on. Its own raid under way counts as fine.
	 * @param bossId the boss
	 * @param clanId the clan
	 * @return whether the clan may aim at it
	 */
	public synchronized boolean clanMayTake(int bossId, int clanId)
	{
		final BossInfo boss = boss(bossId);
		if ((boss == null) || (boss.kind() != Kind.WORLD) || GRAND_BOSSES.contains(bossId))
		{
			return false;
		}
		for (Raid raid : _raids)
		{
			if (raid.boss().id() == bossId)
			{
				return (raid.clan() != null) && (raid.clan().clanId() == clanId);
			}
		}
		for (ClanRaid other : _clanRaids.values())
		{
			if ((other.clanId() != clanId) && (other.bossId() == bossId))
			{
				return false;
			}
		}
		return _bossUp.getOrDefault(bossId, true);
	}

	/** @return whether a party may go for the boss now: it is up, nobody is at it and no party of ours is on it */
	private boolean free(BossInfo boss, long now, Host host)
	{
		if (boss.kind() == Kind.RIFT)
		{
			return (_retryAt.getOrDefault(boss.id(), 0L) <= now) && _raids.stream().noneMatch(raid -> raid.boss().id() == boss.id()) && host.riftOpen(boss);
		}
		if (!_config.botGrandBosses() && GRAND_BOSSES.contains(boss.id()))
		{
			return false; // BotGrandBosses off: no bot ever goes for a grand boss
		}
		final boolean summoned = boss.kind().summoned();
		return !((!summoned && !_config.sync() && (_respawnAt.getOrDefault(boss.id(), 0L) > now)) || (_retryAt.getOrDefault(boss.id(), 0L) > now) || _raids.stream().anyMatch(raid -> raid.boss().id() == boss.id()) || (!summoned && _config.sync() && !host.open(boss) && !((boss.kind() == Kind.WORLD) && host.hotRaidsOn() && host.upForLive(boss))) || (summoned && !host.summonable(boss)));
	}

	/**
	 * @param switched receives the bots on their subclass that are candidates on their main class: their rows are switched to it for the planning, and
	 *            {@link #settle} switches them back unless their team goes
	 * @return the bots free to go against the boss, as team members (byId receives them by id)
	 */
	/**
	 * FPC-819: whether a clan raid goal may count this member, by the same rule the raid planner uses: a cold bot, or with every bot live a live
	 * hunting bot free for a raid that is fought live (a world boss, sync on, live raids on with room). The clan goal took no live bot at all, so with
	 * every bot live no clan picked a raid.
	 * @return whether the member counts
	 */
	public boolean clanMayUse(BossInfo boss, ColdBot bot)
	{
		if (!bot.isHotLock())
		{
			return true;
		}
		final Host host = _host;
		return (host != null) && (boss.kind() == Kind.WORLD) && !GRAND_BOSSES.contains(boss.id()) && _config.sync() && host.hotRaidsOn() && host.hotRaidCandidate(bot);
	}

	/** FPC-849: at least this many members in a raid fought live. */
	static final int LIVE_MIN_MEMBERS = 7;

	/**
	 * FPC-848/842: whether a raid on this boss would be fought live (a world raid boss, sync on, live raids on with a run free), so the live rules
	 * apply to its team: members from the boss's level up (none under it), two support seats, at least {@link #LIVE_MIN_MEMBERS}, and a tank class
	 * seated as tank only with a shield and heavy armor.
	 */
	private boolean live(BossInfo boss, Host host)
	{
		return (host != null) && (boss != null) && (boss.kind() == Kind.WORLD) && !GRAND_BOSSES.contains(boss.id()) && _config.sync() && host.hotRaidsOn() && (host.hotRaidRoom() || _refilling);
	}

	/** FPC-858: set while {@link #refill} looks for a replacement: the raid's own run holds the live slot, so the live rules and live candidates still apply. */
	private boolean _refilling;

	/**
	 * FPC-858: answers for the members a gathering live raid reports missing (never came live, still dead or fighting after the wait, short of shots or
	 * with a heavy death penalty). Each gets a free bot of its seat in the boss's window in its place when one can go live; with none, one that came
	 * but is short of supplies goes as it is (a damage dealer or buffer), a missing damage dealer or buffer is dropped (the run needs
	 * {@link HotRaidParties#LIVE_MIN_MEMBERS}), and a missing tank or healer calls the raid off.
	 */
	private void refill(Raid raid, List<ColdBot> bots, long now, ColdLife.Context life, Host host)
	{
		final BossInfo boss = raid.boss();
		final Map<Long, String> missing = host.hotRaidMissing(boss.id());
		if (missing.isEmpty())
		{
			return;
		}
		Raid current = raid;
		for (Map.Entry<Long, String> entry : missing.entrySet())
		{
			final long oldId = entry.getKey();
			final String why = entry.getValue();
			final ColdBot oldBot = current.members().stream().filter(m -> m.getId() == oldId).findFirst().orElse(null);
			final RaidPlanner.Member oldSeat = current.team().members().stream().filter(m -> m.id() == oldId).findFirst().orElse(null);
			final RaidPlanner.Seat seat = (oldSeat == null) ? RaidPlanner.Seat.DAMAGE : oldSeat.seat();
			final boolean absent = why.startsWith(HotRaidParties.ABSENT); // never came, or still dead or fighting; else it came short of supplies
			final Set<Long> taken = new HashSet<>();
			for (Raid other : _raids)
			{
				other.held().forEach(m -> taken.add(m.getId()));
			}
			final Map<Long, ColdBot> byId = new HashMap<>();
			final List<ColdBot> switched = new ArrayList<>();
			final List<RaidPlanner.Member> pool = new ArrayList<>();
			_refilling = true;
			try
			{
				for (RaidPlanner.Member member : candidates(boss, bots, life, host, taken, now, byId, switched))
				{
					if (member.seat() == seat)
					{
						pool.add(member);
					}
				}
			}
			finally
			{
				_refilling = false;
			}
			pool.sort(Comparator.comparingDouble((RaidPlanner.Member m) -> switch (seat)
			{
				case TANK -> m.hp() * m.pDef();
				case HEALER -> m.healPerSecond();
				case BUFFER -> m.buff();
				default -> m.dps();
			}).reversed());
			ColdBot chosen = null;
			RaidPlanner.Member chosenSeat = null;
			try
			{
				for (RaidPlanner.Member member : pool)
				{
					final ColdBot bot = byId.get(member.id());
					if ((bot != null) && (host.hotRaidReplace(boss, oldId, bot) == null))
					{
						chosen = bot;
						chosenSeat = member;
						break;
					}
				}
			}
			finally
			{
				// A main class switch goes back unless it is the bot that took the place (as settle does for a planned team).
				final long chosenId = (chosen == null) ? -1L : chosen.getId();
				for (ColdBot bot : switched)
				{
					if (bot.getId() == chosenId)
					{
						ColdLife.onMainForRaid(bot, now, life);
					}
					else
					{
						bot.switchClass();
					}
				}
			}
			final String oldName = (oldBot == null) ? String.valueOf(oldId) : oldBot.getName();
			if (chosen != null)
			{
				final List<ColdBot> members = new ArrayList<>(current.members());
				members.replaceAll(m -> (m.getId() == oldId) ? null : m);
				members.removeIf(java.util.Objects::isNull);
				members.add(chosen);
				final List<RaidPlanner.Member> seats = new ArrayList<>(current.team().members());
				seats.removeIf(m -> m.id() == oldId);
				seats.add(chosenSeat);
				final RaidPlanner.Team team = current.team();
				final Raid next = new Raid(boss, members, new RaidPlanner.Team(seats, team.killSeconds(), team.ratio(), team.winChance(), team.tankSpent(), team.othersSpent(), team.damageGains(), (team.tankId() == oldId) ? chosen.getId() : team.tankId(), team.checks()), current.endAt(), current.town(), current.attempt(), current.fightAt(), current.clan(), current.riders());
				swapRaid(current, next);
				current = next;
				synchronized (chosen)
				{
					chosen.getDecisions().add(now, null, "Joined a live raid party of " + members.size() + " for " + boss.name() + " (level " + boss.level() + ") in place of " + oldName + " (" + why + ")");
				}
				leaveLive(oldBot, boss, why + "; " + chosen.getName() + " takes its place", now, life, host);
				continue;
			}
			final boolean mustHave = (seat == RaidPlanner.Seat.TANK) || (seat == RaidPlanner.Seat.HEALER);
			final boolean keep = !absent && !mustHave;
			final String fatal = (!keep && mustHave) ? ("its " + seat.name().toLowerCase() + " " + oldName + " is missing (" + why + ") and no free bot could take its place") : null;
			host.hotRaidUnreplaced(boss.id(), oldId, keep, fatal);
			if (!keep && (fatal == null))
			{
				final List<ColdBot> members = new ArrayList<>(current.members());
				members.removeIf(m -> m.getId() == oldId);
				final List<RaidPlanner.Member> seats = new ArrayList<>(current.team().members());
				seats.removeIf(m -> m.id() == oldId);
				final RaidPlanner.Team team = current.team();
				final Raid next = new Raid(boss, members, new RaidPlanner.Team(seats, team.killSeconds(), team.ratio(), team.winChance(), team.tankSpent(), team.othersSpent(), team.damageGains(), team.tankId(), team.checks()), current.endAt(), current.town(), current.attempt(), current.fightAt(), current.clan(), current.riders());
				swapRaid(current, next);
				current = next;
				leaveLive(oldBot, boss, why + "; no bot could take its place, the party goes on without it", now, life, host);
			}
		}
	}

	/** FPC-858: puts the changed raid in the old one's place everywhere the director keeps it. */
	private void swapRaid(Raid old, Raid next)
	{
		final int at = _raids.indexOf(old);
		if (at >= 0)
		{
			_raids.set(at, next);
		}
		for (Set<Raid> set : List.of(_entered, _live, _liveOnly))
		{
			if (set.remove(old))
			{
				set.add(next);
			}
		}
	}

	/** FPC-858: a member that left a gathering live raid goes back to what it did: a live one hunts on, a cold one heads to town. */
	private void leaveLive(ColdBot bot, BossInfo boss, String why, long now, ColdLife.Context life, Host host)
	{
		if (bot == null)
		{
			return;
		}
		synchronized (bot)
		{
			bot.getDecisions().add(now, null, "Left the live raid on " + boss.name() + " before it formed: " + why);
			if (bot.isHotLock())
			{
				bot.setActivity(ColdLife.HUNTING);
			}
			else
			{
				bot.setActivity(ColdLife.TO_TOWN);
				bot.setLeg(TravelLeg.stay(ColdLife.point(bot), now, life.travel().escapeCastMs()));
			}
			bot.setUpdatedAt(now);
			host.save(bot);
		}
		_dirty = true;
	}

	/** @return the planner settings for a raid on this boss: the live rules on top when it would be fought live (FPC-849) */
	private RaidPlanner.Params planner(BossInfo boss, Host host)
	{
		return live(boss, host) ? _config.planner().forLive(LIVE_MIN_MEMBERS) : _config.planner();
	}

	/**
	 * FPC-849: whether a tank class may hold the tank seat of a live raid: a shield, a heavy chest and heavy legs (or a heavy full body armor). Every
	 * knight wore a two-handed sword and no shield on 2026-12-22, and the boss hit the tank for three times what the healer could put back.
	 */
	static boolean tankGeared(Map<LivingGear.Slot, Integer> gear)
	{
		final Integer shield = gear.get(LivingGear.Slot.SHIELD);
		final Integer chest = gear.get(LivingGear.Slot.CHEST);
		final Integer legs = gear.get(LivingGear.Slot.LEGS);
		if ((shield == null) || (chest == null) || !heavy(chest))
		{
			return false;
		}
		final org.l2jmobius.gameserver.model.item.ItemTemplate body = org.l2jmobius.gameserver.data.xml.ItemData.getInstance().getTemplate(chest);
		final boolean fullBody = (body != null) && (body.getBodyPart() == org.l2jmobius.gameserver.model.item.enums.BodyPart.FULL_ARMOR);
		return fullBody || ((legs != null) && heavy(legs));
	}

	private static boolean heavy(int itemId)
	{
		final org.l2jmobius.gameserver.model.item.ItemTemplate item = org.l2jmobius.gameserver.data.xml.ItemData.getInstance().getTemplate(itemId);
		return (item instanceof org.l2jmobius.gameserver.model.item.Armor armor) && (armor.getItemType() == org.l2jmobius.gameserver.model.item.type.ArmorType.HEAVY);
	}

	private List<RaidPlanner.Member> candidates(BossInfo boss, List<ColdBot> bots, ColdLife.Context life, Host host, Set<Long> taken, long now, Map<Long, ColdBot> byId, List<ColdBot> switched)
	{
		final boolean liveRules = live(boss, host);
		final List<RaidPlanner.Member> candidates = new ArrayList<>();
		// FPC-800: a live bot may join a raid only when the raid will be fought live (a world raid boss, sync on, a live run slot free); a raid with a
		// live member is never fought on paper (see _liveOnly).
		final boolean hotOk = (boss.kind() == Kind.WORLD) && !GRAND_BOSSES.contains(boss.id()) && _config.sync() && host.hotRaidsOn() && (host.hotRaidRoom() || _refilling);
		for (ColdBot bot : bots)
		{
			if (taken.contains(bot.getId()) || (_cooldownUntil.getOrDefault(bot.getId(), 0L) > now) || (bot.isHotLock() && !(hotOk && host.hotRaidCandidate(bot))))
			{
				continue;
			}
			// A bot levelling its subclass goes on its main class when that is the one the boss wants (a good raid boss is worth more than its sub's hunt).
			final boolean onMain = !bot.isHotLock() && (boss.kind() != Kind.RIFT) && !inRange(boss, bot.getLevel()) && ColdLife.isHunting(bot.getActivity()) && ColdLife.mayRaidOnMain(bot, life) && inRange(boss, bot.getMainLevel()) && bot.switchClass();
			if (onMain)
			{
				switched.add(bot); // in the list at once: settle switches it back whatever happens below
			}
			// A bot with no weapon (its shadow weapon wore out and it has not rearmed yet) is no member of a raid (FPC-579): Morlin raided Sirocco unarmed.
			final boolean unarmed = (bot.getGear() != null) && (ColdLife.gearOf(bot).get(LivingGear.Slot.WEAPON) == null);
			// FPC-848: a raid fought live takes nobody under the boss's level (a level 25 healer and a level 29 tank went at a level 30 boss).
			final boolean underBoss = liveRules && (bot.getLevel() < boss.level());
			// FPC-862: a bot that came short of supplies to a live raid is left out of the next ones until it has restocked.
			final boolean shortOf = liveRules && host.raidShort(bot);
			RaidPlanner.Member member = (unarmed || underBoss || shortOf || ColdLife.classChangePending(bot, life) || !ColdLife.canSupplyForRaid(bot, life) || !((boss.kind() == Kind.RIFT) ? riftReady(riftRules(), DimensionalRifts.typeOf(boss.id()), bot) : inRange(boss, bot.getLevel()))) ? null : host.member(bot, boss, life);
			if ((member != null) && liveRules && (member.seat() == RaidPlanner.Seat.TANK) && (bot.getGear() != null) && !tankGeared(ColdLife.gearOf(bot)))
			{
				member = member.withSeat(RaidPlanner.Seat.DAMAGE); // FPC-849: no shield or heavy armor: it deals damage, another tank leads
			}
			if (member == null)
			{
				if (onMain)
				{
					switched.remove(bot);
					bot.switchClass(); // back to its subclass: not a candidate on its main class either
				}
				continue;
			}
			candidates.add(member);
			byId.put(bot.getId(), bot);
		}
		return candidates;
	}

	/**
	 * The bots {@link #candidates} put on their main class: those in the team that goes stay on it (the switch is booked), the others go back to their
	 * subclass as if nothing happened.
	 * @param team the team that goes, or null
	 */
	static void settle(List<ColdBot> switched, RaidPlanner.Team team, long now, ColdLife.Context life)
	{
		final Set<Long> going = new HashSet<>();
		if (team != null)
		{
			team.members().forEach(member -> going.add(member.id()));
		}
		for (ColdBot bot : switched)
		{
			if (going.contains(bot.getId()))
			{
				ColdLife.onMainForRaid(bot, now, life);
			}
			else
			{
				bot.switchClass();
			}
		}
		switched.clear();
	}

	/**
	 * A clan's party: its own members alone when they can win, else with as few outside bots as it takes (the ones filling the
	 * seats the clan lacks first, then the strongest), never more than the clan allows.
	 * @return the team, or null when the clan cannot raise one now (its goal waits)
	 */
	private RaidPlanner.Team clanTeam(BossInfo boss, ClanRaid clan, List<RaidPlanner.Member> candidates, java.util.function.LongUnaryOperator clanOf, RaidPlanner.Buffs buffs)
	{
		final List<RaidPlanner.Member> own = new ArrayList<>();
		final List<RaidPlanner.Member> others = new ArrayList<>();
		for (RaidPlanner.Member member : candidates)
		{
			(clan.members().contains(member.id()) ? own : others).add(member);
		}
		if (own.isEmpty())
		{
			return null;
		}
		final RaidPlanner.Team alone = RaidPlanner.assemble(boss.planned(), own, planner(boss, _host), clanOf, buffs);
		if (alone != null)
		{
			return alone;
		}
		final Set<RaidPlanner.Seat> lacking = java.util.EnumSet.of(RaidPlanner.Seat.TANK, RaidPlanner.Seat.HEALER);
		own.forEach(member -> lacking.remove(member.seat()));
		others.sort((x, y) ->
		{
			final int need = Boolean.compare(lacking.contains(y.seat()), lacking.contains(x.seat()));
			return (need != 0) ? need : Double.compare(y.dps(), x.dps());
		});
		final ClanGoals.Settings mix = new ClanGoals.Settings(0, 0, 0L, 0.0, clan.outsiderPercent(), 0.0, false, 0L, 0, 0L, 0.0);
		for (int count = 1; count <= Math.min(others.size(), _config.planner().maxSize()); count++)
		{
			final List<RaidPlanner.Member> pool = new ArrayList<>(own);
			pool.addAll(others.subList(0, count));
			final RaidPlanner.Team team = RaidPlanner.assemble(boss.planned(), pool, planner(boss, _host), clanOf, buffs);
			if (team == null)
			{
				continue;
			}
			final int outsiders = (int) team.members().stream().filter(member -> !clan.members().contains(member.id())).count();
			return ClanGoals.raidMix(team.members().size() - outsiders, outsiders, mix) ? team : null;
		}
		return null;
	}

	/** The most levels a character may stand above a raid boss before the server's raid curse strikes it (Creature.java: level above boss + 8). */
	static final int RAID_CURSE_GAP = 8;

	/** @return how many levels above a boss a member may be: RaidLevelsAbove, but never into the raid curse while the server gives it (DisableRaidCurse False) */
	int levelsAbove()
	{
		return NpcConfig.RAID_DISABLE_CURSE ? _config.levelsAbove() : Math.min(_config.levelsAbove(), RAID_CURSE_GAP);
	}

	/**
	 * The lowest level of a boss's party: its own and its minions' (the runtime reads the minions; null leaves the boss's own level). A minion curses
	 * like its boss (Monster.giveRaidCurse asks the master), so a member 8 levels above a level 26 boss is cursed by its level 25 minions (FPC-792).
	 */
	static volatile java.util.function.ToIntFunction<BossInfo> curseLevelOf;

	/** @return the highest level a member may have against this boss: RaidLevelsAbove over the boss, and never into the curse of the boss or its minions */
	int topLevel(BossInfo boss)
	{
		final int top = boss.level() + levelsAbove();
		if (NpcConfig.RAID_DISABLE_CURSE)
		{
			return top;
		}
		final java.util.function.ToIntFunction<BossInfo> lowest = curseLevelOf;
		return (lowest == null) ? top : Math.min(top, lowest.applyAsInt(boss) + RAID_CURSE_GAP);
	}

	/** @return whether the boss's loot holds an item on the wanted list */
	static boolean dropsWanted(BossInfo boss, Host host)
	{
		if (boss.loot() == null)
		{
			return false;
		}
		for (RaidLoot.Group group : boss.loot())
		{
			for (RaidLoot.Entry entry : group.entries())
			{
				if (host.wanted(entry.itemId()))
				{
					return true;
				}
			}
		}
		return false;
	}


	/** @return whether a bot of this level may go against the boss */
	public boolean inRange(BossInfo boss, int level)
	{
		return (level >= (boss.level() - _config.levelsBelow())) && (level <= topLevel(boss));
	}

	/** @return the boss with this id, or null */
	private BossInfo boss(int id)
	{
		for (BossInfo boss : _bosses)
		{
			if (boss.id() == id)
			{
				return boss;
			}
		}
		return null;
	}

	/** @return the raid bosses parties may go for */
	public synchronized List<BossInfo> bosses()
	{
		return _bosses;
	}

	/**
	 * A raid under way, as a player may hear of it (FPC-427).
	 * @param bossId the boss
	 * @param boss its name
	 * @param members the bots in the party
	 */
	public record RaidNews(int bossId, String boss, List<Long> members)
	{
	}

	/** @return the raids under way */
	public synchronized List<RaidNews> news()
	{
		final List<RaidNews> news = new ArrayList<>();
		for (Raid raid : _raids)
		{
			final List<Long> ids = new ArrayList<>();
			for (ColdBot member : raid.members())
			{
				ids.add(member.getId());
			}
			news.add(new RaidNews(raid.boss().id(), raid.boss().name(), ids));
		}
		return news;
	}

	/**
	 * Puts a clan's raid goal in front of the director (it replaces one the clan asked for before).
	 * @param raid the raid
	 */
	public synchronized void requestClanRaid(ClanRaid raid)
	{
		_clanRaids.put(raid.clanId(), raid);
		clanBossesChanged();
	}

	/** Takes a new snapshot of the clan raids' bosses. Hold this director's lock. */
	private void clanBossesChanged()
	{
		final Set<Integer> ids = new HashSet<>();
		for (ClanRaid raid : _clanRaids.values())
		{
			ids.add(raid.bossId());
		}
		_clanBossIds = Set.copyOf(ids);
	}

	/**
	 * @return the bosses clans asked to raid, as of the last change: safe to read without this director's lock (the raid measurer reads it under
	 *         ColdBody.class to measure their teams first, FPC-568)
	 */
	public Set<Integer> clanBossIds()
	{
		return _clanBossIds;
	}

	/** Drops a clan's raid goal that has not set off. */
	/**
	 * Calls off every raid one of whose members is leaving (a population reset, FPC-600): no loot, no exp, no kill, and a world
	 * boss stays up for the new population; a boss the director put in the world (an altar or a hall) is taken out again.
	 * @param leaving whether a bot id is on its way out
	 * @param host the manager
	 * @return how many raids were called off
	 */
	public synchronized int callOff(java.util.function.LongPredicate leaving, Host host)
	{
		int called = 0;
		for (Raid raid : new ArrayList<>(_raids))
		{
			if (raid.held().stream().noneMatch(member -> leaving.test(member.getId())))
			{
				continue;
			}
			_raids.remove(raid);
			_entered.remove(raid);
			_liveOnly.remove(raid);
			final BossInfo boss = raid.boss();
			if (_live.remove(raid))
			{
				host.hotRaidDone(boss.id()); // the live party breaks up where it stands
			}
			if (_summoned.remove(boss.id()) && boss.kind().summoned() && (boss.kind() != Kind.RIFT))
			{
				host.unsummon(boss, false);
			}
			if (raid.clan() != null)
			{
				_clanRaids.remove(raid.clan().clanId());
			}
			called++;
		}
		if (called > 0)
		{
			clanBossesChanged();
			_dirty = true;
		}
		return called;
	}

	public synchronized void cancelClanRaid(int clanId)
	{
		_clanRaids.remove(clanId);
		_clanWhy.remove(clanId);
		clanBossesChanged();
	}

	/** @return why the clan's raid did not set off at the last check, or null when it was not looked at (FPC-514) */
	public synchronized String clanRaidWhy(int clanId)
	{
		return _clanWhy.get(clanId);
	}

	/**
	 * Why no team could be put together for a clan's raid: how many of its members were candidates, and for each one that was not, the first
	 * gate it failed. Before this a clan raid that never set off said nothing about why (FPC-514).
	 * @param candidates the bots that are candidates against the boss (members and others)
	 * @param byId the candidates by id
	 * @return the reason, for the clan's log
	 */
	private String clanShortfall(BossInfo boss, ClanRaid clan, List<ColdBot> bots, List<RaidPlanner.Member> candidates, Map<Long, ColdBot> byId, ColdLife.Context life, Set<Long> taken, long now)
	{
		final Map<String, Integer> gates = new java.util.LinkedHashMap<>();
		int own = 0;
		for (ColdBot bot : bots)
		{
			if (!clan.members().contains(bot.getId()))
			{
				continue;
			}
			final String gate;
			if (byId.containsKey(bot.getId()))
			{
				own++;
				continue;
			}
			else if (taken.contains(bot.getId()))
			{
				gate = "in another raid";
			}
			else if (_cooldownUntil.getOrDefault(bot.getId(), 0L) > now)
			{
				gate = "resting after a wipe";
			}
			else if (bot.isHotLock())
			{
				gate = "played live";
			}
			else if (!inRange(boss, bot.getLevel()))
			{
				gate = "outside the boss's levels";
			}
			else if (!ColdLife.isHunting(bot.getActivity()))
			{
				gate = "not hunting";
			}
			else if (bot.getEscapes() < 1L)
			{
				gate = "no Scroll of Escape";
			}
			else if (ColdLife.classChangePending(bot, life))
			{
				gate = "class change pending";
			}
			else if (!ColdLife.canSupplyForRaid(bot, life))
			{
				gate = "cannot afford its potions";
			}
			else
			{
				gate = "fight not measured yet";
			}
			gates.merge(gate, 1, Integer::sum);
		}
		final StringBuilder sb = new StringBuilder();
		sb.append(own).append(" members ready, ").append(candidates.size() - own).append(" others");
		if (own > 0)
		{
			sb.append(", but no team of ").append(_config.planner().minSize()).append(" or more with a tank and a healer reached the win chance");
		}
		for (Map.Entry<String, Integer> gate : gates.entrySet())
		{
			sb.append("; ").append(gate.getValue()).append(' ').append(gate.getKey());
		}
		return sb.toString();
	}

	/** @return whether the clan's raid is waiting for a party or under way */
	public synchronized boolean clanRaidPending(int clanId)
	{
		return _clanRaids.containsKey(clanId) || _raids.stream().anyMatch(raid -> (raid.clan() != null) && (raid.clan().clanId() == clanId));
	}

	/** @return how the clan raids that ended since the last call went (the list is emptied) */
	public synchronized List<ClanResult> takeClanResults()
	{
		final List<ClanResult> results = List.copyOf(_clanResults);
		_clanResults.clear();
		return results;
	}

	/** @return when the team is ready at the boss: its arrival plus its preparation (Host.prepMs, as start charges it) */
	private static long readyAt(RaidPlanner.Team team, Map<Long, ColdBot> byId, long arrive, Host host)
	{
		return arrive + host.prepMs(team.members().stream().map(member -> byId.get(member.id())).filter(java.util.Objects::nonNull).toList(), team);
	}

	/**
	 * FPC-877: the bots whose quest waits on this QUEST boss (a world raid boss a quest needs, such as Fate's Whisper's Cabrio) but who stand above the
	 * highest level a member may have against it (RaidLevelsAbove, the raid curse). As players did, such a quest holder goes with a party that can fight
	 * the boss, does not fight (no curse), and opens the chest or takes the item the kill leaves for its quest. It must be hunting, free, cold, and
	 * have a Scroll of Escape to come home with, as a member must.
	 */
	private List<ColdBot> riders(BossInfo boss, List<ColdBot> bots, ColdLife.Context life, Set<Long> taken, long now)
	{
		if (boss.kind() != Kind.QUEST)
		{
			return List.of();
		}
		final int top = topLevel(boss);
		final List<ColdBot> riders = new ArrayList<>();
		for (ColdBot bot : bots)
		{
			if ((bot.getLevel() > top) && !bot.isHotLock() && !taken.contains(bot.getId()) && (_cooldownUntil.getOrDefault(bot.getId(), 0L) <= now) && ColdLife.isHunting(bot.getActivity()) && (bot.getEscapes() >= 1L) && !ColdLife.classChangePending(bot, life) && ColdLife.waitsOnRaid(bot, boss.id(), life))
			{
				riders.add(bot);
			}
		}
		return riders;
	}

	/** @return the riders that fit in the team's last party (a party holds RaidPlanner.PARTY_SIZE: a rider is a party member, it just does not fight) */
	static List<ColdBot> ridersFor(RaidPlanner.Team team, List<ColdBot> riders)
	{
		if ((team == null) || riders.isEmpty())
		{
			return List.of();
		}
		final int size = team.members().size();
		final int room = (RaidPlanner.PARTY_SIZE - (size % RaidPlanner.PARTY_SIZE)) % RaidPlanner.PARTY_SIZE;
		return List.copyOf(riders.subList(0, Math.min(room, riders.size())));
	}

	/**
	 * The team for a QUEST or ALTAR boss: the planner's smallest team, which must hold a bot whose quest waits on the boss; when it holds none, the team is
	 * built again for each such bot with the other bots of its seat left out, so the planner seats it.
	 * shortcut: leaving out the quester's seat-mates may miss a team that has the quester in a lesser seat; upgrade by a planner that takes a must-have member.
	 * @param riders whether quest holders too high to fight wait on the boss (FPC-877): then the smallest winning team serves, with or without a quester
	 */
	private static RaidPlanner.Team questTeam(BossInfo boss, List<RaidPlanner.Member> candidates, Set<Long> questers, RaidPlanner.Params params, java.util.function.LongUnaryOperator clanOf, RaidPlanner.Buffs buffs, boolean riders)
	{
		final RaidPlanner.Team team = RaidPlanner.assemble(boss.planned(), candidates, params, clanOf, buffs);
		if ((team != null) && (riders || team.members().stream().anyMatch(m -> questers.contains(m.id())))) // with riders waiting (FPC-877) any winning team serves
		{
			return team;
		}
		for (RaidPlanner.Member quester : candidates)
		{
			if (!questers.contains(quester.id()))
			{
				continue;
			}
			final List<RaidPlanner.Member> pool = new ArrayList<>();
			for (RaidPlanner.Member member : candidates)
			{
				if ((member == quester) || (member.seat() != quester.seat()))
				{
					pool.add(member);
				}
			}
			final RaidPlanner.Team again = RaidPlanner.assemble(boss.planned(), pool, params, clanOf, buffs);
			if ((again != null) && again.members().contains(quester))
			{
				return again;
			}
		}
		return null;
	}

	/**
	 * The team for a SEPULCHER run: only bots on Q620's raid stop for this sepulcher with an Entrance Pass may enter (FourSepulchers.java L596-608), at least
	 * Sepulchers.PARTY_MEMBER_COUNT and at most one party of RaidPlanner.PARTY_SIZE (the strongest by damage first); it goes when its run through every room and the shadow
	 * (RaidPlanner.fightWaves, inside the time the hall allows) clears the win chance.
	 */
	private static RaidPlanner.Team sepulcherTeam(BossInfo boss, List<RaidPlanner.Member> candidates, Set<Long> questers, Map<Long, ColdBot> byId, RaidPlanner.Params params)
	{
		final List<RaidPlanner.Member> members = new ArrayList<>();
		for (RaidPlanner.Member member : candidates)
		{
			if (questers.contains(member.id()) && (ColdLife.sideBag(byId.get(member.id())).getOrDefault(Sepulchers.ENTRANCE_PASS, 0) > 0))
			{
				members.add(member);
			}
		}
		members.sort((x, y) -> Double.compare(y.dps(), x.dps()));
		final List<RaidPlanner.Member> team = members.subList(0, Math.min(members.size(), Math.min(params.maxSize(), RaidPlanner.PARTY_SIZE))); // one party enters (no command channel)
		final List<Map<Integer, Integer>> bags = new ArrayList<>();
		team.forEach(member -> bags.add(ColdLife.sideBag(byId.get(member.id()))));
		if (!Sepulchers.canEnter(bags))
		{
			return null;
		}
		final List<RaidPlanner.Boss> waves = new ArrayList<>(boss.waves());
		waves.add(boss.planned());
		final RaidPlanner.Team run = RaidPlanner.fightWaves(waves, team, params);
		return (run.winChance() >= params.minWinChance()) ? run : null;
	}

	/** @return the server's rift settings as the rules read them */
	public static DimensionalRifts.Rules riftRules()
	{
		return new DimensionalRifts.Rules(GeneralConfig.RIFT_MIN_PARTY_SIZE, GeneralConfig.RIFT_MAX_JUMPS, List.of(GeneralConfig.RIFT_ENTER_COST_RECRUIT, GeneralConfig.RIFT_ENTER_COST_SOLDIER, GeneralConfig.RIFT_ENTER_COST_OFFICER, GeneralConfig.RIFT_ENTER_COST_CAPTAIN, GeneralConfig.RIFT_ENTER_COST_COMMANDER, GeneralConfig.RIFT_ENTER_COST_HERO), GeneralConfig.RIFT_SPAWN_DELAY, GeneralConfig.RIFT_AUTO_JUMPS_TIME_MIN, GeneralConfig.RIFT_AUTO_JUMPS_TIME_MAX, GeneralConfig.RIFT_BOSS_ROOM_TIME_MUTIPLY);
	}

	/** @return the Dimensional Fragments the bot holds, bag and warehouse as BotItems.remove takes them (none unless something gave it some: no bot source exists on main) */
	private static long fragments(ColdBot bot)
	{
		return bot.getItems().held(DimensionalRifts.FRAGMENT);
	}

	/** @return whether the bot may go into the area: its level in the band first (no item lookup for the rest), then the entry cost in its items */
	private static boolean riftReady(DimensionalRifts.Rules rules, int type, ColdBot bot)
	{
		return DimensionalRifts.inBand(type, bot.getLevel()) && (fragments(bot) >= DimensionalRifts.cost(rules, type));
	}

	/**
	 * A cold party enters a rift area now and then: once enough free fragment holders of the area's level band are about (so with no fragment source, never),
	 * RUN_CHANCE of the checks it rolls the run's rooms and fights them on paper (RaidPlanner.fightWaves over the real room monsters), and goes when its win chance
	 * clears the planner's bar. Fragments are paid at entry (enterRift).
	 * shortcut: only cold bots are sent (hot bots in the rift, with real players, are the server's own); a hot bot never starts a run. Upgrade by a live rift
	 * runner that walks a hot party to the Dimensional Gate and into DimensionalRiftManager.start.
	 */
	private void startRift(BossInfo area, List<ColdBot> bots, ColdLife.Context life, Host host, Set<Long> taken, long now)
	{
		final DimensionalRifts.Rules rules = riftRules();
		final int type = DimensionalRifts.typeOf(area.id());
		if ((bots.stream().filter(bot -> !taken.contains(bot.getId()) && riftReady(rules, type, bot)).count() < DimensionalRifts.minParty(rules)) || !free(area, now, host) || (_random.nextDouble() >= DimensionalRifts.RUN_CHANCE))
		{
			return;
		}
		final Map<Long, ColdBot> byId = new HashMap<>();
		final List<RaidPlanner.Member> candidates = candidates(area, bots, life, host, taken, now, byId, new ArrayList<>()); // no class switch for a rift: onMain skips it
		final List<RaidPlanner.Member> party = riftParty(candidates);
		final List<Integer> rooms = DimensionalRifts.pickRooms(rules, _random);
		final BossInfo run = host.riftRun(area, rooms);
		if ((run == null) || (party.size() < DimensionalRifts.minParty(rules)))
		{
			return;
		}
		final int[] levels = party.stream().mapToInt(member -> byId.get(member.id()).getLevel()).toArray();
		final long[] held = party.stream().mapToLong(member -> fragments(byId.get(member.id()))).toArray();
		final RaidPlanner.Params p = _config.planner();
		final RaidPlanner.Params params = new RaidPlanner.Params(p.minSize(), p.maxSize(), p.minWinChance(), p.hitScale(), p.burst(), p.buffCap(), p.healSeconds(), Math.min(p.maxFightSeconds(), DimensionalRifts.fightMs(rules, rooms) / 1000.0), p.skillSeconds(), p.clanWeight());
		final RaidPlanner.Team team = DimensionalRifts.canEnter(rules, type, levels, held) ? RaidPlanner.fightWaves(run.waves(), party, params) : null;
		final Town town = (team == null) ? null : life.catalog().nearestShoppingTown(ColdLife.point(byId.get(party.get(0).id())));
		if ((team == null) || (team.winChance() < params.minWinChance()) || (town == null))
		{
			return; // the party cannot clear these rooms in their time: no run this check
		}
		LOGGER.info("LivingPopulation: " + party.size() + " bots set off for the Dimensional Rift (" + DimensionalRifts.NAMES.get(type - 1) + "), rooms " + rooms + ", win chance " + Math.round(team.winChance() * 100.0) + "%, " + DimensionalRifts.cost(rules, type) + " fragments each.");
		// shortcut: the walk or scroll to the rift's Ziggurat is not modeled: the party gathers in the town nearest its first member and goes in from there.
		final long arrive = now + _config.gatherMs();
		start(run, team, byId, town.arrival(), now, arrive, arrive, arrive, town, life, taken, host, null, List.of());
	}

	/** @return one party's seats from the candidates, in the planner's order: the sturdiest tank, the best healer, the best buffer, then the strongest dealers */
	private static List<RaidPlanner.Member> riftParty(List<RaidPlanner.Member> candidates)
	{
		final List<RaidPlanner.Member> party = new ArrayList<>();
		final List<RaidPlanner.Member> rest = new ArrayList<>(candidates);
		rest.sort((x, y) -> Double.compare(y.dps(), x.dps()));
		for (RaidPlanner.Seat seat : List.of(RaidPlanner.Seat.TANK, RaidPlanner.Seat.HEALER, RaidPlanner.Seat.BUFFER))
		{
			final RaidPlanner.Member best = rest.stream().filter(m -> m.seat() == seat).max((x, y) -> (seat == RaidPlanner.Seat.TANK) ? Double.compare(x.hp(), y.hp()) : (seat == RaidPlanner.Seat.HEALER) ? Double.compare(x.healPerSecond(), y.healPerSecond()) : Double.compare(x.buff(), y.buff())).orElse(null);
			if (best != null)
			{
				party.add(best);
				rest.remove(best);
			}
		}
		for (RaidPlanner.Member member : rest)
		{
			if (party.size() >= DimensionalRifts.PARTY_MAX)
			{
				break;
			}
			party.add(member);
		}
		return party;
	}

	/**
	 * The party goes through the door (DimensionalRiftManager.start): every member pays the area's cost, or none does and the run is turned back.
	 * @return whether the run is in
	 */
	private static boolean enterRift(Raid raid, Host host)
	{
		final int cost = DimensionalRifts.cost(riftRules(), DimensionalRifts.typeOf(raid.boss().id()));
		if (raid.members().stream().anyMatch(member -> fragments(member) < cost))
		{
			return false;
		}
		final List<ColdBot> paid = new ArrayList<>();
		for (ColdBot member : raid.members())
		{
			boolean took;
			synchronized (member)
			{
				took = member.getItems().remove(DimensionalRifts.FRAGMENT, cost);
			}
			if (!took)
			{
				for (ColdBot back : paid) // one member can no longer pay: the others get theirs back and the party turns back
				{
					synchronized (back)
					{
						back.getItems().takeIn(DimensionalRifts.FRAGMENT, cost);
					}
				}
				return false;
			}
			paid.add(member);
		}
		raid.members().forEach(host::save); // the fragments are spent whether the run is won or lost
		LOGGER.info("LivingPopulation: a party of " + raid.members().size() + " entered the Dimensional Rift (" + raid.boss().name() + "), " + cost + " fragments each.");
		return true;
	}

	/**
	 * Sends the team: it gathers, travels to {@code at}, gets ready (Host.prepMs: a round of buffs, then rest) and fights.
	 * @param arrive when the party is at the boss
	 * @param entry SEPULCHER: the entry minute it waits for (else the arrival)
	 */
	private boolean start(BossInfo boss, RaidPlanner.Team team, Map<Long, ColdBot> byId, Point at, long now, long arrive, long entry, long rooms, Town town, ColdLife.Context life, Set<Long> taken, Host host, ClanRaid clan, List<ColdBot> riders)
	{
		if (!canEnter(boss, team, team.members().stream().map(member -> byId.get(member.id())).filter(java.util.Objects::nonNull).toList(), 0))
		{
			return false; // a member cannot pay for the entry item any more: the boss is looked at again next time
		}
		final boolean withHot = team.members().stream().anyMatch(member -> (byId.get(member.id()) != null) && byId.get(member.id()).isHotLock());
		if (withHot && ((boss.kind() != Kind.WORLD) || GRAND_BOSSES.contains(boss.id()) || !_config.sync() || (team.members().size() < 2) || (team.members().size() > RaidPlanner.PARTY_SIZE)))
		{
			return false; // FPC-800: a team with live bots must be one live party
		}
		final long prepMs = host.prepMs(team.members().stream().map(member -> byId.get(member.id())).filter(java.util.Objects::nonNull).toList(), team);
		// An ALTAR boss is summoned once the party is ready (its despawn timer runs from the summon); a SEPULCHER party enters at its entry minute and gets ready
		// in the wait for the rooms (the next full hour).
		// A party whose preparation outlasts that wait starts the rooms late; tick planned it on the time the hall leaves it after that.
		// A team with live bots goes live at once (FPC-800): its live members hunt on where they are until the live run calls them to the boss.
		final long fightAt = withHot ? now : (boss.kind() == Kind.SEPULCHER) ? entry : (arrive + prepMs);
		final long fightStart = (boss.kind() == Kind.SEPULCHER) ? Math.max(rooms, arrive + prepMs) : (arrive + prepMs);
		final long endAt = fightStart + ((boss.kind() == Kind.RIFT) ? boss.limitMs() : fightMs(team)); // a rift run lasts its jump timers, not its kill time
		final List<ColdBot> members = new ArrayList<>();
		for (RaidPlanner.Member member : team.members())
		{
			final ColdBot bot = byId.get(member.id());
			if (bot == null)
			{
				continue;
			}
			synchronized (bot)
			{
				final List<DecisionLog.Event> joined = new ArrayList<>();
				if (bot.isHotLock())
				{
					// A live member: its row is the live character's (captured from it), so nothing is bought or moved on paper. Only its activity says it
					// raids; its zone and town stay, so a call-off puts it straight back to hunting (FPC-800).
					bot.setActivity(ColdLife.RAIDING);
					joined.add(new DecisionLog.Event(null, "Joined a live raid party of " + team.members().size() + " for " + boss.name() + " (level " + boss.level() + "). Win chance " + Math.round(team.winChance() * 100.0) + "%"));
					bot.getDecisions().addTick(now, joined);
					members.add(bot);
					taken.add(bot.getId());
					continue;
				}
				buyEntry(boss, team, bot, town.name(), joined); // the entry item is paid in full first, before the supplies spend the adena
				ColdLife.prepareForRaid(bot, life, joined); // consumables first, quickly: the fight uses them
				ColdLife.newbieBuffsForRaid(bot, now, joined); // planned with them on (FPC-571)
				ColdLife.moveTo(bot, at);
				bot.setZone(null);
				bot.setTown(null);
				bot.setActivity(ColdLife.RAIDING);
				bot.setLeg(TravelLeg.stay(at, now, Math.max(1L, endAt - now)));
				joined.add(new DecisionLog.Event(null, "Joined a " + (((clan != null) && clan.members().contains(bot.getId())) ? "clan " : "") + "raid party of " + team.members().size() + " for " + boss.name() + " (level " + boss.level() + "). Win chance " + Math.round(team.winChance() * 100.0) + "%. Fights in " + Math.max(0L, (fightAt - now) / 60_000L) + " min"));
				bot.getDecisions().addTick(now, joined);
			}
			members.add(bot);
			taken.add(bot.getId());
		}
		final List<ColdBot> riding = new ArrayList<>();
		for (ColdBot bot : riders)
		{
			synchronized (bot)
			{
				// FPC-877: too far above the boss to fight it (the raid curse), it goes with the party for its quest and stays back during the fight.
				final List<DecisionLog.Event> joined = new ArrayList<>();
				ColdLife.moveTo(bot, at);
				bot.setZone(null);
				bot.setTown(null);
				bot.setActivity(ColdLife.RAIDING);
				bot.setLeg(TravelLeg.stay(at, now, Math.max(1L, endAt - now)));
				joined.add(new DecisionLog.Event(null, "Goes with a raid party of " + team.members().size() + " to " + boss.name() + " (level " + boss.level() + ") for its quest. It is too far above the boss to fight it, so it stays back and only takes what its quest needs from the kill"));
				bot.getDecisions().addTick(now, joined);
			}
			riding.add(bot);
			taken.add(bot.getId());
		}
		final Raid raid = new Raid(boss, members, team, endAt, town.name(), 1, fightAt, clan, List.copyOf(riding));
		_raids.add(raid);
		for (ColdBot bot : raid.held())
		{
			bot.setUpdatedAt(now);
			host.save(bot); // saved as raiding: after a restart the bot is put back to hunting
		}
		if (withHot)
		{
			_liveOnly.add(raid);
			// Live members go live in the same step (FPC-800): left raiding for a tick, the handoff would act out "raiding" on their live characters.
			final String refused = livable(raid) && host.hotRaidsOn() ? host.hotRaid(boss, team.tankId(), members, town.name()) : "live raids are off";
			if (refused == null)
			{
				_live.add(raid);
				_entered.add(raid);
			}
			else
			{
				callOffLive(raid, refused, now, life, host);
			}
		}
		return true;
	}

	/** @return the minutes of the longest pass hunt (need at its own known kill rate) among the bots waiting at a sepulcher stop (Q620), 0 when none is known */
	private static double longestSepulcherHunt(List<ColdBot> bots, ColdLife.Context life)
	{
		double longest = 0.0;
		for (ColdBot bot : bots)
		{
			final double minutes = ColdLife.sepulcherWaiterHunt(bot, life);
			if (minutes > longest) // NaN (not waiting, or no known rate) never is
			{
				longest = minutes;
			}
		}
		return longest;
	}

	/**
	 * A kill's experience among a team of several parties (a command channel of parties of 9 in the team's order, the last one the rest): each party gets its
	 * share of the damage (the members' damage a second, as the planner has it; by member count when nobody's damage is known), and splits it among its
	 * members with its own party bonus. One party gets it all.
	 * @param order the members' ids in the team's order
	 * @param team the planner's members (their damage)
	 * @return each member's multiple of the kill's experience, in order
	 */
	static double[] expShares(List<Long> order, List<RaidPlanner.Member> team)
	{
		final Map<Long, Double> dpsOf = new HashMap<>();
		for (RaidPlanner.Member member : team)
		{
			dpsOf.put(member.id(), Math.max(0.0, member.dps()));
		}
		return expShares(order, dpsOf);
	}

	/**
	 * As {@link #expShares(List, List)} for a planned raid: each member's damage with its own party's buffs when the team carries 4.0's measured gains
	 * ({@link RaidPlanner.Team#buffedDps}), else its plain damage.
	 */
	static double[] expShares(List<Long> order, RaidPlanner.Team team)
	{
		final Map<Long, Double> dpsOf = new HashMap<>();
		final List<RaidPlanner.Member> planned = team.members();
		for (int i = 0; i < planned.size(); i++)
		{
			dpsOf.put(planned.get(i).id(), Math.max(0.0, team.buffedDps(i)));
		}
		return expShares(order, dpsOf);
	}

	private static double[] expShares(List<Long> order, Map<Long, Double> dpsOf)
	{
		final int size = order.size();
		final double[] shares = RaidPlanner.partyShares(dpsIn(order, dpsOf));
		final double[] out = new double[size];
		for (int i = 0; i < size; i++)
		{
			final int party = i / RaidPlanner.PARTY_SIZE;
			final int partySize = Math.min(RaidPlanner.PARTY_SIZE, size - (party * RaidPlanner.PARTY_SIZE));
			out[i] = (shares[party] * PARTY_EXP[partySize - 1]) / partySize;
		}
		return out;
	}

	/** @return each member's damage a second in the team's order */
	private static double[] dpsIn(List<Long> order, Map<Long, Double> dpsOf)
	{
		final double[] dps = new double[order.size()];
		for (int i = 0; i < dps.length; i++)
		{
			dps[i] = dpsOf.getOrDefault(order.get(i), 0.0);
		}
		return dps;
	}

	/** @return each party's share of the damage, by the same numbers the experience split takes ({@link #expShares(List, RaidPlanner.Team)}) */
	static double[] partyShares(List<Long> order, RaidPlanner.Team team)
	{
		final Map<Long, Double> dpsOf = new HashMap<>();
		final List<RaidPlanner.Member> planned = team.members();
		for (int i = 0; i < planned.size(); i++)
		{
			dpsOf.put(planned.get(i).id(), Math.max(0.0, team.buffedDps(i)));
		}
		return RaidPlanner.partyShares(dpsIn(order, dpsOf));
	}

	/**
	 * @param now the living clock
	 * @return the clock the hall's entry minute is read on: the script's wall clock at speed 1 (unchanged), the sim clock above it, where the halls follow the stock schedule on the sim hour
	 */
	private static long hallClock(long now)
	{
		return (LivingClock.speed() > 1) ? now : System.currentTimeMillis();
	}

	/**
	 * A sepulcher run whose entry came when the hall's window was shut (Sepulchers.entryOpen on the wall clock): the same party, moved to the next window,
	 * its members held at the stop until the new end.
	 * @return the moved run, or null when its planned fight does not fit the next window's time (it was planned for a later minute of the window)
	 */
	private static Raid sepulcherLater(Raid raid, long now)
	{
		final Sepulchers.Window window = Sepulchers.window(now, hallClock(now), now);
		if ((raid.team().killSeconds() * 1000.0) > window.limitMs())
		{
			return null;
		}
		final long endAt = window.roomsAt() + fightMs(raid.team());
		for (ColdBot bot : raid.members())
		{
			synchronized (bot)
			{
				bot.setLeg(TravelLeg.stay(raid.boss().at(), now, Math.max(1L, endAt - now)));
			}
		}
		return new Raid(raid.boss(), raid.members(), raid.team(), endAt, raid.town(), raid.attempt(), window.entryAt(), raid.clan(), raid.riders());
	}

	/**
	 * The drop a clan member wanted goes to that member's share (moved from whoever the split gave it to).
	 * @return whether it dropped and went to the member
	 */
	private static boolean giveWanted(Raid raid, List<List<RaidLoot.Drop>> loot)
	{
		final ClanRaid clan = raid.clan();
		if ((clan == null) || (clan.wanted() == 0) || (clan.forBot() == 0L))
		{
			return false;
		}
		int to = -1;
		for (int i = 0; i < raid.members().size(); i++)
		{
			if (raid.members().get(i).getId() == clan.forBot())
			{
				to = i;
			}
		}
		if (to < 0)
		{
			return false; // the member was not in the party after all
		}
		for (int i = 0; i < loot.size(); i++)
		{
			for (RaidLoot.Drop drop : loot.get(i))
			{
				if (drop.itemId() == clan.wanted())
				{
					if (i != to)
					{
						loot.get(i).remove(drop);
						loot.get(to).add(drop);
					}
					return true;
				}
			}
		}
		return false;
	}

	/** Logs what the director thinks of a grand boss when it changes between a team found and none (it looks every few minutes). */
	private void note(BossInfo boss, boolean teamFound, String text)
	{
		if (!String.valueOf(teamFound).equals(_grandNote.put(boss.id(), String.valueOf(teamFound))))
		{
			LOGGER.info("LivingPopulation: grand boss " + boss.name() + (teamFound ? ": " : " waits: ") + text);
		}
	}

	/** @return the id of the tank that leads the team (the first tank seat, who pays a leader-only entry item), or -1 */
	private static long leaderOf(RaidPlanner.Team team)
	{
		return team.members().stream().filter(member -> member.seat() == RaidPlanner.Seat.TANK).findFirst().map(RaidPlanner.Member::id).orElse(-1L);
	}

	/** @return whether every member that must have the lair's entry item owns it or can pay for it, counting the item a wipe has already used up ({@code used}) */
	private static boolean canEnter(BossInfo boss, RaidPlanner.Team team, List<ColdBot> members, int used)
	{
		final GrandBossEntry.Rule entry = GrandBossEntry.of(boss.id());
		if (entry == null)
		{
			return true;
		}
		final long leader = leaderOf(team);
		for (ColdBot bot : members)
		{
			if (!GrandBossEntry.affords(entry, bot.getId() == leader, Math.max(0L, bot.getItems().held(entry.itemId()) - used), bot.getAdena()))
			{
				return false;
			}
		}
		return true;
	}

	/**
	 * Gets the entry item into the bag of a bot that must have it: it keeps the one it owns, else it pays the whole {@link GrandBossEntry#ITEM_PRICE} now (before the raid's
	 * supplies spend its adena) and holds the item. The item is used up by {@link #useEntry} when the party goes in.
	 */
	private static void buyEntry(BossInfo boss, RaidPlanner.Team team, ColdBot bot, String town, List<DecisionLog.Event> events)
	{
		final GrandBossEntry.Rule entry = GrandBossEntry.of(boss.id());
		if ((entry == null) || !GrandBossEntry.needsItem(entry, bot.getId() == leaderOf(team)) || (bot.getItems().held(entry.itemId()) > 0L))
		{
			return;
		}
		if (bot.getAdena() < GrandBossEntry.ITEM_PRICE)
		{
			return; // canEnter checked the purse, but it may have been spent since: never below zero (the bot then goes in without the item, as useEntry finds none)
		}
		bot.setAdena(bot.getAdena() - GrandBossEntry.ITEM_PRICE);
		bot.getItems().takeIn(entry.itemId(), 1L);
		EconomyLedger.get().money(EconomyLedger.Flow.ENTRY_ITEMS, bot, town, GrandBossEntry.ITEM_PRICE);
		events.add(new DecisionLog.Event(null, "Bought the entry item (" + entry.itemId() + ") for " + DecisionLog.num(GrandBossEntry.ITEM_PRICE) + " adena to enter " + boss.name() + "'s lair"));
	}

	/** The party goes in: each bot that must have the lair's entry item uses it up. */
	private static void useEntry(BossInfo boss, Raid raid, ColdBot bot, List<DecisionLog.Event> events)
	{
		final GrandBossEntry.Rule entry = GrandBossEntry.of(boss.id());
		if ((entry != null) && GrandBossEntry.needsItem(entry, bot.getId() == leaderOf(raid.team())) && bot.getItems().remove(entry.itemId(), 1L))
		{
			events.add(new DecisionLog.Event(null, "Used the entry item (" + entry.itemId() + ") to enter " + boss.name() + "'s lair"));
		}
	}

	private static long travelMs(Point at, Town town)
	{
		return Math.round(Math.hypot(at.x() - town.arrival().x(), at.y() - town.arrival().y()) * 1.4 / 130.0 * 1000.0);
	}

	private static long fightMs(RaidPlanner.Team team)
	{
		return (long) Math.min(team.killSeconds() * 1000.0, 3_600_000.0);
	}

	/** The party wiped: its members pay for the death and try again together, after getting back on their feet and to the boss. */
	private void retry(Raid raid, double fightSeconds, long now, ColdLife.Context life, Host host)
	{
		final BossInfo boss = raid.boss();
		final Town town = life.catalog().town(raid.town());
		_stats.record(boss.id(), boss.name(), boss.level(), raid.team().winChance(), false, raid.members().size(), raid.team().killSeconds(), raid.team().ratio());
		final Point at = host.where(boss); // it may have moved meanwhile: the party goes where it stands now
		final long backMs = life.risk().recoverMs() + _config.gatherMs() + ((town == null) ? 0L : travelMs(at, town)) + host.prepMs(raid.members(), raid.team()) + fightMs(raid.team());
		for (ColdBot bot : raid.members())
		{
			synchronized (bot)
			{
				final List<DecisionLog.Event> events = new ArrayList<>();
				host.supplies(bot, fightSeconds, bot.getId() == raid.team().tankId(), events);
				useEntry(boss, raid, bot, events); // the first way in is used up; the second needs another item
				buyEntry(boss, raid.team(), bot, raid.town(), events);
				ColdLife.wipedInRaid(bot, boss.name(), life, events);
				ColdLife.moveTo(bot, at);
				bot.setLeg(TravelLeg.stay(at, now, backMs));
				bot.getDecisions().addTick(now, events);
				bot.setUpdatedAt(now);
				host.save(bot);
			}
		}
		for (ColdBot bot : raid.riders())
		{
			synchronized (bot)
			{
				ColdLife.moveTo(bot, at);
				bot.setLeg(TravelLeg.stay(at, now, backMs));
				bot.getDecisions().addTick(now, List.of(new DecisionLog.Event(null, "The party it went with wiped on " + boss.name() + " and goes again. It waits with them")));
				bot.setUpdatedAt(now);
				host.save(bot);
			}
		}
		_raids.add(new Raid(boss, raid.members(), raid.team(), now + backMs, raid.town(), raid.attempt() + 1, now + backMs, raid.clan(), raid.riders()));
	}

	private void finish(Raid raid, long now, ColdLife.Context life, Host host)
	{
		final BossInfo boss = raid.boss();
		final boolean summoned = boss.kind().summoned();
		// Killed by a player meanwhile, or a player is at it; a summoned boss: the altar or hall was taken first, or a player killed it. The party turns back.
		final boolean rift = boss.kind() == Kind.RIFT;
		boolean gone = rift ? !_summoned.remove(boss.id()) : summoned ? (!_summoned.contains(boss.id()) || !host.summoned(boss)) : (_config.sync() && !host.open(boss));
		boolean won = !gone && (_random.nextDouble() < raid.team().winChance());
		if (summoned && _summoned.remove(boss.id()))
		{
			host.unsummon(boss, won);
		}
		if (won && !summoned && !rift && _config.sync() && !host.kill(boss))
		{
			// The world's boss could not be taken at the last moment (a player came, or it died another way): the party turns back with nothing.
			won = false;
			gone = true;
		}
		// A party that found the boss gone never fought; one that won fought the whole modeled fight; one that wiped fought until its tank fell.
		final double fightSeconds = gone ? 0.0 : won ? Math.min(raid.team().killSeconds(), 3600.0) : (Math.min(raid.team().killSeconds(), 3600.0) * Math.max(0.1, Math.min(1.0, raid.team().ratio())));
		if (!won && !gone && !summoned && !rift && (raid.attempt() <= _config.retries()) && canEnter(boss, raid.team(), raid.members(), 1)) // a summoned boss is gone after a wipe (the altar's ritual fails, the hall puts the party out)
		{
			retry(raid, fightSeconds, now, life, host);
			return;
		}
		if (rift)
		{
			LOGGER.info("LivingPopulation: the Dimensional Rift (" + boss.name() + ") run of " + raid.members().size() + " bots " + (gone ? "was turned back at the door (no fragments spent)." : won ? "cleared its rooms." : "wiped."));
		}
		if (!gone && !rift)
		{
			_stats.record(boss.id(), boss.name(), boss.level(), raid.team().winChance(), won, raid.members().size(), raid.team().killSeconds(), raid.team().ratio());
		}
		final Town town = life.catalog().town(raid.town());
		final List<DecisionLog.Event> shared = new ArrayList<>();
		final int size = raid.members().size();
		List<List<RaidLoot.Drop>> loot = null;
		boolean gotWanted = false;
		if (won)
		{
			final boolean monster = (boss.kind() == Kind.SEPULCHER) || rift; // the Halisha shadows and the rift invaders are Monster npcs: the normal drop rates (Anakazel, a RaidBoss, too: shortcut)
			// The server's level gap check uses the party leader's level; a bot party has no leader, so the highest member stands in (never more loot than the server would give).
			int top = 0;
			for (ColdBot member : raid.members())
			{
				top = Math.max(top, member.getLevel());
			}
			// A raid boss's drops take the server's raid level gap (Rates.ini DropRaid*, items and adena alike); a Halisha shadow is a Monster: the normal gaps.
			final double raidGap = RaidLoot.levelGapChance(boss.level(), top, org.l2jmobius.gameserver.config.RatesConfig.DROP_RAID_MIN_LEVEL_DIFFERENCE, org.l2jmobius.gameserver.config.RatesConfig.DROP_RAID_MAX_LEVEL_DIFFERENCE, org.l2jmobius.gameserver.config.RatesConfig.DROP_RAID_MIN_LEVEL_GAP_CHANCE);
			final double itemGap = !monster ? raidGap : RaidLoot.levelGapChance(boss.level(), top, org.l2jmobius.gameserver.config.RatesConfig.DROP_ITEM_MIN_LEVEL_DIFFERENCE, org.l2jmobius.gameserver.config.RatesConfig.DROP_ITEM_MAX_LEVEL_DIFFERENCE, org.l2jmobius.gameserver.config.RatesConfig.DROP_ITEM_MIN_LEVEL_GAP_CHANCE);
			final double adenaGap = !monster ? raidGap : RaidLoot.levelGapChance(boss.level(), top, org.l2jmobius.gameserver.config.RatesConfig.DROP_ADENA_MIN_LEVEL_DIFFERENCE, org.l2jmobius.gameserver.config.RatesConfig.DROP_ADENA_MAX_LEVEL_DIFFERENCE, org.l2jmobius.gameserver.config.RatesConfig.DROP_ADENA_MIN_LEVEL_GAP_CHANCE);
			// Each item takes the rate the server gives it: Rates.ini DropChanceMultiplierByItemId / DropAmountMultiplierByItemId first (adena chance at most 100), then the herb rates, then the raid (or normal) rates.
			final java.util.function.IntToDoubleFunction chanceRate = id -> lootChanceRate(id, monster);
			final java.util.function.IntToDoubleFunction amountRate = id -> lootAmountRate(id, monster);
			final List<RaidLoot.Drop> drops = org.l2jmobius.gameserver.config.RatesConfig.DROP_GROUP_INDEPENDENT_ROLLS ? RaidLoot.rollIndependent(boss.loot(), chanceRate, amountRate, monster ? org.l2jmobius.gameserver.config.RatesConfig.DROP_MAX_OCCURRENCES_NORMAL : org.l2jmobius.gameserver.config.RatesConfig.DROP_MAX_OCCURRENCES_RAIDBOSS, itemGap, adenaGap, org.l2jmobius.gameserver.model.drops.DropRules::excluded, org.l2jmobius.gameserver.model.drops.DropRules::single, _random) : RaidLoot.roll(boss.loot(), chanceRate, amountRate, monster ? org.l2jmobius.gameserver.config.RatesConfig.DROP_MAX_OCCURRENCES_NORMAL : org.l2jmobius.gameserver.config.RatesConfig.DROP_MAX_OCCURRENCES_RAIDBOSS, itemGap, adenaGap, org.l2jmobius.gameserver.model.drops.DropRules::excluded, org.l2jmobius.gameserver.model.drops.DropRules::single, _random);
			loot = RaidLoot.share(drops, size, DropYield.ADENA, drop -> host.value(drop.itemId()) * drop.count(), _random.nextInt(Math.max(1, size)));
			ColdLife.fitRaidGear(loot, raid.members(), life);
			gotWanted = giveWanted(raid, loot);
			if (!_config.sync() && !summoned && !rift) // with sync on the world's boss died above and its own respawn timer runs; a summoned boss's wait is the script's (unsummon)
			{
				_respawnAt.put(boss.id(), now + Math.max(60_000L, boss.delayMs() - boss.randomMs() + (long) (_random.nextDouble() * 2.0 * boss.randomMs())));
				_dirty = true;
			}
		}
		else
		{
			if (gone)
			{
				_retryAt.put(boss.id(), now + _config.checkMs());
			}
			else
			{
				for (ColdBot member : raid.members())
				{
					_cooldownUntil.put(member.getId(), now + _config.cooldownMs()); // the party is disbanded: no raid party for any of them for a while
				}
			}
		}
		if (raid.clan() != null)
		{
			final int own = (int) raid.members().stream().filter(member -> raid.clan().members().contains(member.getId())).count();
			_clanResults.add(new ClanResult(raid.clan().clanId(), boss.id(), boss.name(), won, gone, own, size - own, gotWanted));
		}
		final double deathChance = won ? Math.max(0.03, Math.min(0.4, 0.35 * (1.6 - raid.team().ratio()))) : (gone ? 0.0 : 1.0);
		// A raid of more than one party is a command channel of parties of 9 in the team's order (the last one the rest): the boss's experience goes to each
		// party by its share of the damage (the members' damage a second, as the planner has it: on 4.0 with each member's measured buff gain), and each
		// party splits it among its members with its own party bonus. One party gets it all.
		final List<Long> order = raid.members().stream().map(ColdBot::getId).toList();
		final double[] shares = expShares(order, raid.team());
		// The raid points go to the party that lands the last hit (RaidBoss.doDie, RaidBoss.java:83): drawn by each party's share of the damage, the same
		// numbers the experience split takes (one party: always it).
		final int lastHit = won ? RaidPlanner.lastHitParty(partyShares(order, raid.team()), _random.nextDouble()) : -1;
		// A sepulcher run also pays its rooms' monsters, credited as a raid boss is (template experience at the XP rate, the party bonus, no level gap).
		// The boss itself pays at the boss rate (Rates.ini BossRateXp/BossRateSp, else RateXp/RateSp), as Npc.getExpReward does for a raid; the sepulcher rooms' monsters at the plain rate.
		final double expBoss = won ? ((boss.exp() * Math.max(0.0, org.l2jmobius.gameserver.config.RatesConfig.bossXpRate())) + (boss.waveExp() * Math.max(0.01, org.l2jmobius.gameserver.config.RatesConfig.RATE_XP))) : 0.0;
		final double spBoss = won ? (boss.sp() * Math.max(0.0, org.l2jmobius.gameserver.config.RatesConfig.bossSpRate())) : 0.0;
		// Sealed Boxes: Sepulchers.BOX_CHANCE of the room kills, each to one member on the quest (all of them are), opened at once at their expected payout.
		// shortcut: boxes are opened on the spot (no walk to Wigoth) and only a won run pays them (a lost run's cleared rooms are not counted); upgrade with the dungeon runner.
		final double boxesEach = (won && (boss.kind() == Kind.SEPULCHER)) ? ((Sepulchers.BOX_CHANCE * boss.boxKills()) / size) : 0.0;
		// The soul crystals' share: one member of the last-hit party, drawn evenly, takes the souls that go to one (RaidBoss.doDie's absorb, stock random member).
		final int soulTaker = won ? ((lastHit * RaidPlanner.PARTY_SIZE) + _random.nextInt(Math.max(1, Math.min(RaidPlanner.PARTY_SIZE, size - (lastHit * RaidPlanner.PARTY_SIZE))))) : -1;
		for (int i = 0; i < size; i++)
		{
			final ColdBot bot = raid.members().get(i);
			final double expEach = expBoss * shares[i];
			final double spEach = spBoss * shares[i];
			synchronized (bot)
			{
				final List<DecisionLog.Event> events = new ArrayList<>(shared);
				if (fightSeconds > 0.0)
				{
					host.supplies(bot, fightSeconds, bot.getId() == raid.team().tankId(), events);
				}
				if (!gone)
				{
					useEntry(boss, raid, bot, events);
				}
				final Point back = (town == null) ? ColdLife.point(bot) : town.arrival();
				bot.setEscapes(Math.max(0L, bot.getEscapes() - 1L));
				if (town != null)
				{
					ColdLife.moveTo(bot, back);
					bot.setTown(town.name());
				}
				if (won)
				{
					for (RaidLoot.Drop drop : loot.get(i))
					{
						if (drop.itemId() == DropYield.ADENA)
						{
							bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + drop.count()));
							EconomyLedger.get().money(EconomyLedger.Flow.RAID_ADENA, bot, null, drop.count());
						}
						else if (town != null)
						{
							final boolean worn = ColdLife.wearRaidPiece(bot, drop.itemId(), life, events);
							final long rest = worn ? (drop.count() - 1L) : drop.count();
							if (rest > 0L)
							{
								host.stock(bot, town.name(), drop.itemId(), rest, events);
							}
						}
					}
					if (boxesEach > 0.0)
					{
						for (Map.Entry<Integer, Long> box : Sepulchers.openBoxes(boxesEach, _random).entrySet())
						{
							if (box.getKey() == DropYield.ADENA)
							{
								bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + box.getValue()));
								EconomyLedger.get().money(EconomyLedger.Flow.RAID_ADENA, bot, null, box.getValue());
							}
							else if (town != null)
							{
								host.stock(bot, town.name(), box.getKey(), box.getValue(), events);
							}
						}
					}
					host.experience(bot, Math.round(expEach), Math.round(spEach), events);
					if (((i / RaidPlanner.PARTY_SIZE) == lastHit) && !rift)
					{
						host.raidPoints(bot, boss);
					}
					host.raidSouls(bot, boss, (i / RaidPlanner.PARTY_SIZE) == lastHit, i == soulTaker, events);
					events.add(new DecisionLog.Event(null, (rift ? "Cleared the rooms of the " : "Killed ") + boss.name() + " with a party of " + size + ". Its share: " + loot.get(i).size() + " drops"));
					ColdLife.raidKilled(bot, boss.id(), life, events); // a side quest waiting on this boss goes on
					if ((i == 0) && (boss.kind() != Kind.SEPULCHER) && !rift)
					{
						bot.getShouts().raidKilled(boss.id(), System.currentTimeMillis()); // the party's first member tells the world (LivingShouts)
					}
				}
				else
				{
					events.add(new DecisionLog.Event(null, gone ? (rift ? ("The " + boss.name() + " was taken by players or short of fragments. The party turns back") : ("Found " + boss.name() + " already gone or busy. The party turns back")) : ("The party wiped on " + boss.name() + ((raid.attempt() > 1) ? " again" : "") + " and is disbanded. It stays out of raid parties for " + (_config.cooldownMs() / 60_000L) + " minutes")));
				}
				if ((town != null) && (_random.nextDouble() < deathChance))
				{
					ColdLife.diedInRaid(bot, town, boss.name(), now, life, events);
				}
				else
				{
					bot.setActivity(ColdLife.TO_TOWN);
					bot.setLeg(TravelLeg.stay(back, now, life.travel().escapeCastMs()));
				}
				bot.getDecisions().addTick(now, events);
				bot.setUpdatedAt(now);
				host.save(bot); // the result is on disk now, not at the bot's next resolve
			}
		}
		for (ColdBot bot : raid.riders())
		{
			// FPC-877: a rider stayed back from the fight: no loot share, no experience, no death; a win gives its quest what the kill leaves for it.
			synchronized (bot)
			{
				final List<DecisionLog.Event> events = new ArrayList<>();
				final Point back = (town == null) ? ColdLife.point(bot) : town.arrival();
				bot.setEscapes(Math.max(0L, bot.getEscapes() - 1L));
				if (town != null)
				{
					ColdLife.moveTo(bot, back);
					bot.setTown(town.name());
				}
				if (won)
				{
					events.add(new DecisionLog.Event(null, "The party it went with killed " + boss.name() + ". It did not fight, and takes only what its quest needs"));
					ColdLife.raidKilled(bot, boss.id(), life, events); // its side quest goes on
				}
				else
				{
					events.add(new DecisionLog.Event(null, gone ? ("Found " + boss.name() + " already gone or busy with the party it went with. It turns back") : ("The party it went with wiped on " + boss.name() + ". It stayed back and comes home")));
				}
				bot.setActivity(ColdLife.TO_TOWN);
				bot.setLeg(TravelLeg.stay(back, now, life.travel().escapeCastMs()));
				bot.getDecisions().addTick(now, events);
				bot.setUpdatedAt(now);
				host.save(bot);
			}
		}
	}

	/**
	 * @return whether a raid may be fought live (HotRaids): a world raid boss (no grand boss lair, no quest or summoned boss), the real boss in the
	 *         world (RaidWorldSync), one party of at most 9
	 */
	private boolean livable(Raid raid)
	{
		final BossInfo boss = raid.boss();
		return (boss.kind() == Kind.WORLD) && !GRAND_BOSSES.contains(boss.id()) && _config.sync() && (raid.members().size() >= 2) && (raid.members().size() <= RaidPlanner.PARTY_SIZE);
	}

	/**
	 * A live raid (HotRaids) is over. Nothing is rolled on paper: a won fight's drops, experience, raid points and souls were the real boss's, picked
	 * up and earned by the live characters, and a lost one's deaths were real. The record, the cooldown or retry wait, the clan result and the quest
	 * hook are kept as for a paper raid, and every member is sent home by Scroll of Escape (the live party casts it as it breaks up).
	 */
	/**
	 * A raid with live members (FPC-800) that could not go live is called off: no fight, no loss. The live members go back to hunting where they are;
	 * cold ones turn back to town. The boss waits a cooldown before it is planned again (the reason would likely hold at the next check).
	 */
	private void callOffLive(Raid raid, String refused, long now, ColdLife.Context life, Host host)
	{
		_raids.remove(raid);
		_entered.remove(raid);
		_liveOnly.remove(raid);
		final BossInfo boss = raid.boss();
		_retryAt.put(boss.id(), now + Math.max(_config.checkMs(), _config.cooldownMs()));
		if (raid.clan() != null)
		{
			_clanRaids.remove(raid.clan().clanId());
			clanBossesChanged();
		}
		LOGGER.info("LivingPopulation: the raid party of " + raid.members().size() + " on " + boss.name() + " (with live members) is called off: it cannot go live (" + refused + ").");
		final Town town = life.catalog().town(raid.town());
		for (ColdBot bot : raid.members())
		{
			synchronized (bot)
			{
				final List<DecisionLog.Event> events = new ArrayList<>();
				events.add(new DecisionLog.Event(null, "Its raid party on " + boss.name() + " is called off: it cannot fight live (" + refused + ")"));
				if (bot.isHotLock())
				{
					bot.setActivity(ColdLife.HUNTING);
				}
				else
				{
					if (town != null)
					{
						bot.setTown(town.name());
					}
					bot.setActivity(ColdLife.TO_TOWN);
					bot.setLeg(TravelLeg.stay(ColdLife.point(bot), now, life.travel().escapeCastMs()));
				}
				bot.getDecisions().addTick(now, events);
				bot.setUpdatedAt(now);
				host.save(bot);
			}
		}
		_dirty = true;
	}

	private void finishLive(Raid raid, HotRaidParties.Outcome outcome, long now, ColdLife.Context life, Host host)
	{
		final BossInfo boss = raid.boss();
		final boolean won = outcome == HotRaidParties.Outcome.WON;
		final boolean gone = outcome == HotRaidParties.Outcome.GONE;
		final String why = host.hotRaidWhy(boss.id());
		final java.util.Set<Long> fought = host.hotRaidFought(boss.id());
		if (!gone)
		{
			_stats.record(boss.id(), boss.name(), boss.level(), raid.team().winChance(), won, raid.members().size(), raid.team().killSeconds(), raid.team().ratio());
		}
		if (gone)
		{
			_retryAt.put(boss.id(), now + _config.checkMs());
		}
		else if (!won)
		{
			for (ColdBot member : raid.members())
			{
				_cooldownUntil.put(member.getId(), now + _config.cooldownMs()); // the party is disbanded: no raid party for any of them for a while
			}
		}
		final int size = raid.members().size();
		if (raid.clan() != null)
		{
			final int own = (int) raid.members().stream().filter(member -> raid.clan().members().contains(member.getId())).count();
			_clanResults.add(new ClanResult(raid.clan().clanId(), boss.id(), boss.name(), won, gone, own, size - own, false));
		}
		LOGGER.info("LivingPopulation: the live raid party of " + size + " on " + boss.name() + " (level " + boss.level() + ", planned win chance " + Math.round(raid.team().winChance() * 100.0) + "%) " + (won ? "won" : gone ? "never fought" : "lost") + ((why == null) || why.isEmpty() ? "." : (": " + why + ".")));
		final Town town = life.catalog().town(raid.town());
		boolean shouted = false;
		for (int i = 0; i < size; i++)
		{
			final ColdBot bot = raid.members().get(i);
			synchronized (bot)
			{
				final List<DecisionLog.Event> events = new ArrayList<>();
				if (won)
				{
					// FPC-813: only the bots that were in the party when the fight began get the kill, the side quest step and the shout; one that never
					// came or never joined the party is sent home with the rest.
					if ((fought == null) || fought.contains(bot.getId()))
					{
						events.add(new DecisionLog.Event(null, "Killed " + boss.name() + " live with a party of " + ((fought == null) ? size : fought.size()) + " (the real boss: its own drops and experience)"));
						ColdLife.raidKilled(bot, boss.id(), life, events); // a side quest waiting on this boss goes on
						if (!shouted)
						{
							shouted = true;
							bot.getShouts().raidKilled(boss.id(), System.currentTimeMillis()); // the party's first fighter tells the world (LivingShouts)
						}
					}
					else
					{
						events.add(new DecisionLog.Event(null, "Its live raid party killed " + boss.name() + " without it (it never joined the fight) and it turns back"));
					}
				}
				else
				{
					events.add(new DecisionLog.Event(null, gone ? ("The live raid on " + boss.name() + " never fought (" + why + "). The party turns back") : ("The live raid party lost to " + boss.name() + " (" + why + ") and is disbanded. It stays out of raid parties for " + (_config.cooldownMs() / 60_000L) + " minutes")));
				}
				if (town != null)
				{
					bot.setTown(town.name());
				}
				bot.setActivity(ColdLife.TO_TOWN);
				bot.setLeg(TravelLeg.stay(ColdLife.point(bot), now, life.travel().escapeCastMs()));
				bot.getDecisions().addTick(now, events);
				bot.setUpdatedAt(now);
				host.save(bot);
			}
		}
		host.hotRaidDone(boss.id());
	}

	/** @return the boss timers as text: one {@code boss|respawnAt} line each, the ones still in the future */
	public synchronized String encode(long now)
	{
		final StringBuilder sb = new StringBuilder();
		for (Map.Entry<Integer, Long> entry : _respawnAt.entrySet())
		{
			if (entry.getValue() > now)
			{
				sb.append(entry.getKey()).append('|').append(entry.getValue()).append('\n');
			}
		}
		_dirty = false;
		return sb.toString();
	}

	/** Reads the timers {@link #encode} wrote; lines that cannot be read are skipped. */
	public synchronized void decode(String text)
	{
		_respawnAt.clear();
		if (text == null)
		{
			return;
		}
		for (String line : text.split("\n"))
		{
			try
			{
				final String[] part = line.trim().split("\\|");
				_respawnAt.put(Integer.parseInt(part[0]), Long.parseLong(part[1]));
			}
			catch (RuntimeException e)
			{
				// skip the line
			}
		}
	}

	public boolean dirty()
	{
		return _dirty;
	}

	/**
	 * The drop chance rate the server gives an item of a raid kill (NpcTemplate.calculateDrops): its Rates.ini DropChanceMultiplierByItemId
	 * entry (adena at most 100), else the herb rate for a herb, else the raid rate (the normal rate for a Monster boss).
	 * @param itemId the item
	 * @param monster whether the boss is a Monster npc (normal rates)
	 * @return the rate
	 */
	static double lootChanceRate(int itemId, boolean monster)
	{
		final Float byId = org.l2jmobius.gameserver.config.RatesConfig.RATE_DROP_CHANCE_BY_ID.get(itemId);
		if (byId != null)
		{
			return (itemId == DropYield.ADENA) ? Math.min(100.0, byId) : byId;
		}
		final org.l2jmobius.gameserver.model.item.ItemTemplate item = org.l2jmobius.gameserver.data.xml.ItemData.getInstance().getTemplate(itemId);
		if ((item != null) && item.hasExImmediateEffect())
		{
			return org.l2jmobius.gameserver.config.RatesConfig.RATE_HERB_DROP_CHANCE_MULTIPLIER;
		}
		return monster ? org.l2jmobius.gameserver.config.RatesConfig.RATE_DEATH_DROP_CHANCE_MULTIPLIER : org.l2jmobius.gameserver.config.RatesConfig.RATE_RAID_DROP_CHANCE_MULTIPLIER;
	}

	/**
	 * The drop amount rate the server gives an item of a raid kill (NpcTemplate.calculateGroupDrop): its DropAmountMultiplierByItemId entry,
	 * else the herb rate for a herb, else the raid rate (the normal rate for a Monster boss).
	 * @param itemId the item
	 * @param monster whether the boss is a Monster npc (normal rates)
	 * @return the rate
	 */
	static double lootAmountRate(int itemId, boolean monster)
	{
		final Float byId = org.l2jmobius.gameserver.config.RatesConfig.RATE_DROP_AMOUNT_BY_ID.get(itemId);
		if (byId != null)
		{
			return byId;
		}
		final org.l2jmobius.gameserver.model.item.ItemTemplate item = org.l2jmobius.gameserver.data.xml.ItemData.getInstance().getTemplate(itemId);
		if ((item != null) && item.hasExImmediateEffect())
		{
			return org.l2jmobius.gameserver.config.RatesConfig.RATE_HERB_DROP_AMOUNT_MULTIPLIER;
		}
		return monster ? org.l2jmobius.gameserver.config.RatesConfig.RATE_DEATH_DROP_AMOUNT_MULTIPLIER : org.l2jmobius.gameserver.config.RatesConfig.RATE_RAID_DROP_AMOUNT_MULTIPLIER;
	}
}
