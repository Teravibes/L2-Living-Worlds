/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General
 * Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;

/**
 * The clan quests a living clan's leader runs for its level-up items, played cold from start to end (LivingClans holds the members while it runs):
 * Q501 Proof of Clan Alliance (Alliance Manifesto 3874, clan level 3 to 4) and Q503 Pursuit of Clan Ambition (Seal of Aspiration 3870, level 4 to 5).
 * Each step is the script's (Q00501_ProofOfClanAlliance.java, Q00503_PursuitOfClanAmbition.java): its NPC visits, rolls, drops, caps, fees and deadline. The
 * trip between stops is timed by the caller as a cold bot travels ({@link Fights#travelMs}); a hunt is fought in spans of cold sim 4.0 on the live monsters ({@link Fights}), its
 * kills taken in time order across the hunters, each kill rolled as the script rolls it. Pure: the fights and the trips are handed in.
 * <p>shortcut: quest items move between clan members as the script needs them (symbols, herbs and Blood to the rooted leader): the script has them traded.
 * <p>The kills' experience, loot and supply use are credited by the caller as it plays each fight (LivingClans: the spans as hunting spans); every death is
 * counted ({@link Result#deaths}) and its recovery time is on the run's clock; the gatekeeper fees of the trips are added up per traveller ({@link Result#fees}).
 * <p>shortcut: a death's walk back from the town it rises in is not timed (the recovery time stands for it).
 * <p>Not played: the Imperial Gravekeeper's teleport (4% a hit below half HP).
 */
public final class ClanQuests
{
	/** Proof of Alliance (Q00501 PROOF_OF_ALLIANCE): the item clan level 3 to 4 takes. */
	public static final int ALLIANCE_MANIFESTO = 3874;
	/** Proof of Aspiration (Q00503 PROOF_ASPIRATION): the item clan level 4 to 5 takes. */
	public static final int SEAL_OF_ASPIRATION = 3870;
	/** Q00501: the Statue of Offering takes members above level 39 ({@code player.getLevel() > 39}). */
	public static final int STATUE_MIN_LEVEL = 40;
	/** Q00501: how many Symbols of Loyalty Kalis takes (three takeItems). */
	public static final int SYMBOLS = 3;
	/** Q00501: Poison of Death (skill 4082, abnormalTime 4200 s): the herbs and the Blood must be back at Kalis before it wears off. */
	public static final long POISON_MS = 4_200_000L;
	/** Q00501: Athrea's fee for the chests (takeItems ADENA 10000). */
	public static final long CHEST_FEE = 10_000L;
	/** Q00501: CHESTS_SPAWN has 16 points. */
	public static final int CHESTS = 16;
	/** Q00501 CHEST_IDS: Box of Athrea 1 to 5. */
	static final int[] CHEST_IDS = { 27173, 27174, 27175, 27176, 27177 };
	/** Q00503: Blitz Wyrm, two spawned at the corpse of Lutz and two at Fritz's. */
	static final int BLITZ_WYRM = 27178;
	/** Q00503: Grave Keymaster, spawned at the killer of a Grave Guard. */
	static final int GRAVE_KEYMASTER = 27179;
	/** Q00501 / Q00503 rewards: addExpAndSp(player, 0, 120000) and (player, 0, 250000), before the server's quest reward rate. */
	public static final long ALLIANCE_SP = 120_000L;
	public static final long ASPIRATION_SP = 250_000L;
	/** A hunt that makes no progress in this many spans in a row is given up (a guard for the paper play, not a game rule). */
	static final int STALL_SPANS = 5;

	// NPCs where they stand (data/spawns).
	static final Point KRISTOF = new Point(84521, 146372, -3404); // Sir Kristof Rodemai 30756
	static final Point KALIS = new Point(95359, 22208, -2879); // Kalis 30759
	static final Point STATUE = new Point(95348, 22298, -2882); // Statue of Offering 30757
	static final Point ATHREA = new Point(102069, 103120, -3504); // Athrea 30758
	static final Point GUSTAF = new Point(80036, 56568, -1557); // Sir Gustav Athebaldt 30760
	static final Point MARTIEN = new Point(84274, 143740, -3403); // Martien 30645
	static final Point KURTZ = new Point(124664, 110047, -3104); // Corpse of Kurtz 30763
	static final Point LUTZ = new Point(112268, 112761, -2784); // Corpse of Lutz 30762
	static final Point FRITZ = new Point(103898, 116896, -3024); // Corpse of Fritz 30761
	static final Point KUSTO = new Point(77659, 148089, -3595); // Kusto 30512
	static final Point BALTHAZAR = new Point(117380, 75616, -2664); // Balthazar 30764
	static final Point RODEMAI = new Point(147456, 27488, -2204); // Sir Eric Rodemai 30868
	static final Point CLEO = new Point(160611, 21236, -3714); // Cleo 30766

	/**
	 * One span of fighting.
	 * @param ms how long it took
	 * @param killed the monsters killed, in order
	 * @param dead the fighters that died in it
	 */
	public record Span(long ms, List<Integer> killed, List<Long> dead)
	{
	}

	/**
	 * A spawned fight whose fighters' numbers are not measured yet (cold sim 4.0 measures each member's damage window on the measuring thread): the caller
	 * (LivingClans) does not record it and plays the fight again on a later tick; the script itself never sees it. Compared by identity.
	 */
	public static final Span NOT_READY = new Span(0L, List.of(), List.of());

	/**
	 * @param since when the fight was first not ready
	 * @param now now
	 * @param capMs how long a fight waits for its measurements at most
	 * @return whether it waits on (else it is played with the numbers there are)
	 */
	public static boolean waitForMeasures(long since, long now, long capMs)
	{
		return (now - since) < capMs;
	}

	/** @return the npc ids of the foes the quest's script spawns and fights as sets (measured for every member when a run sets off) */
	public static List<Integer> spawnedFoes(int item)
	{
		if (item == ALLIANCE_MANIFESTO)
		{
			final List<Integer> chests = new ArrayList<>();
			for (int id : CHEST_IDS)
			{
				chests.add(id);
			}
			return chests;
		}
		return (item == SEAL_OF_ASPIRATION) ? List.of(BLITZ_WYRM, GRAVE_KEYMASTER) : List.of();
	}

	/**
	 * @param item the quest's item
	 * @param members the run's members, the leader first
	 * @return the members who may fight its spawned foes: Q501's chests only the member who finds the first herb (one of the three, not the leader; who is
	 *         not known when the run sets off), Q503's every member
	 */
	public static <T> List<T> spawnedFighters(int item, List<T> members)
	{
		return (item == ALLIANCE_MANIFESTO) ? members.subList(Math.min(1, members.size()), members.size()) : members;
	}

	/** The fights, handed in (cold sim 4.0 spans and the raid planner in the server, LivingClans; a stub in the tests). */
	public interface Fights
	{
		/**
		 * @param bot the hunter
		 * @param hunt the hunt's name (clan_quest_hunts.tsv)
		 * @return one span of it hunting there alone, or null when it cannot fight there
		 */
		Span span(long bot, String hunt);

		/**
		 * @param team the party
		 * @param hunt the hunt's name
		 * @return one span of the party hunting there together, or null when it cannot fight there
		 */
		Span partySpan(List<Long> team, String hunt);

		/** @return where the hunt's ground is (null: where the hunter stands, for foes the script spawns there) */
		Point at(String hunt);

		/** @return how long a trip from one point to another takes on foot (the trip when {@link #way} gives none) */
		long travelMs(Point from, Point to);

		/**
		 * @param from where it leaves
		 * @param to where it goes
		 * @return the trip's two ways ({@link #ways}), or null for a walk of {@link #travelMs}
		 */
		default Way way(Point from, Point to)
		{
			return null;
		}

		/**
		 * @param bot the traveller
		 * @return what it set off with for its trips, or null when that is not known (a run saved before purses were: a teleport is taken whenever it is
		 *         sooner, and its fee is owed)
		 */
		default Purse purse(long bot)
		{
			return null;
		}

		/**
		 * Told before each fight the script asks for (span, partySpan, fight) when it starts on the run's clock, so the caller can wait for that moment in
		 * real time (the walks before it included).
		 * @param ms the fight's start, from the run's start
		 */
		default void due(long ms)
		{
		}

		/**
		 * One fight of a team against foes the script spawns, all of them at once (a party against a fixed set, as RaidPlanner plays a boss and its minions).
		 * @param team the fighters
		 * @param foes the foes' npc ids
		 * @return how long it took, the foes killed in order (all of them on a win, none on a loss), and the whole team dead when it lost
		 */
		Span fight(List<Long> team, List<Integer> foes);
	}

	/**
	 * A trip's two ways ({@link #ways}).
	 * @param walkMs on foot
	 * @param teleportMs by a Scroll of Escape and the gatekeepers (Long.MAX_VALUE: no such way)
	 * @param fee the gatekeepers' listed fees of the teleported way
	 */
	public record Way(long walkMs, long teleportMs, long fee)
	{
	}

	/**
	 * What a traveller set off with, as the run's trips spend it (taken when the run sets off, so a replay of the script chooses the same ways).
	 * @param adena its adena
	 * @param escapes its Scrolls of Escape (one is kept for the way home at the run's end)
	 * @param free whether its teleports are free (at or below the free teleport level, ColdLife.freeTeleport)
	 */
	public record Purse(long adena, long escapes, boolean free)
	{
	}

	/**
	 * How a run went.
	 * @param done whether the reward item was earned
	 * @param ms how long the run took, from the leader setting off to the end
	 * @param deaths the deaths of each participant
	 * @param fee the adena paid and by whom (0: none)
	 * @param payer the bot that paid it
	 * @param reason why it stopped, when not done
	 * @param log what happened, step by step
	 * @param fees the gatekeeper fees each traveller's trips cost
	 * @param escapes the Scrolls of Escape each traveller's teleported trips used (the one home at the run's end not counted)
	 */
	public record Result(boolean done, long ms, Map<Long, Integer> deaths, long fee, long payer, String reason, List<String> log, Map<Long, Long> fees, Map<Long, Integer> escapes)
	{
		public Result(boolean done, long ms, Map<Long, Integer> deaths, long fee, long payer, String reason, List<String> log)
		{
			this(done, ms, deaths, fee, payer, reason, log, Map.of(), Map.of());
		}
	}

	/** A participant's clock and place while the run is played. */
	private static final class Actor
	{
		final long id;
		long ms;
		Point at;

		Actor(long id, Point at)
		{
			this.id = id;
			this.at = at;
		}
	}

	/** The run's shared state. */
	private static final class Run
	{
		final Fights fights;
		final Random random;
		final long recoverMs;
		final Map<Long, Integer> deaths = new LinkedHashMap<>();
		final Map<Long, Long> fees = new LinkedHashMap<>();
		final Map<Long, Integer> escapes = new LinkedHashMap<>();
		final Map<Long, Long> reserve = new HashMap<>(); // adena a traveller's teleports must leave in its purse (Q501: Athrea's fee)
		final List<String> log = new ArrayList<>();
		int spawnedFought; // spawned fights that were played (a null fight could not be played at all)

		Run(Fights fights, Random random, long recoverMs)
		{
			this.fights = fights;
			this.random = random;
			this.recoverMs = recoverMs;
		}

		void die(Actor actor)
		{
			deaths.merge(actor.id, 1, Integer::sum);
			actor.ms += recoverMs;
		}
	}

	private ClanQuests()
	{
	}

	/**
	 * A trip: the teleported way when it is sooner and the traveller can take it (a Scroll of Escape beyond the one it keeps for home, and the fee from
	 * what its purse has left after the trips before and its reserve), else on foot. A teleported trip uses one Scroll of Escape and owes its fee (none when free).
	 */
	private static void walk(Run run, Actor actor, Point to)
	{
		if ((actor.at != null) && (to != null))
		{
			final Way way = run.fights.way(actor.at, to);
			if (way == null)
			{
				actor.ms += run.fights.travelMs(actor.at, to);
			}
			else
			{
				final Purse purse = run.fights.purse(actor.id);
				final long fee = ((purse != null) && purse.free()) ? 0L : way.fee();
				final boolean teleport = (way.teleportMs() < way.walkMs()) && ((purse == null) || (canTeleport(purse, run.escapes.getOrDefault(actor.id, 0), run.fees.getOrDefault(actor.id, 0L), fee, run.reserve.getOrDefault(actor.id, 0L))));
				actor.ms += teleport ? way.teleportMs() : way.walkMs();
				if (teleport)
				{
					run.escapes.merge(actor.id, 1, Integer::sum);
					if (fee > 0L)
					{
						run.fees.merge(actor.id, fee, Long::sum);
					}
				}
			}
		}
		actor.at = to;
	}

	/**
	 * @param purse what it set off with
	 * @param usedEscapes the Scrolls of Escape its trips used so far
	 * @param spentFees the fees its trips owe so far
	 * @param fee this trip's fee
	 * @return whether it can take the teleported way: a scroll beyond the one kept for home, and the fee from what is left
	 */
	public static boolean canTeleport(Purse purse, int usedEscapes, long spentFees, long fee)
	{
		return canTeleport(purse, usedEscapes, spentFees, fee, 0L);
	}

	/**
	 * @param reserve adena the purse must still hold after a paid fee (a free trip spends nothing, so it never touches the reserve)
	 * @return {@link #canTeleport(Purse, int, long, long)}, keeping the reserve
	 */
	public static boolean canTeleport(Purse purse, int usedEscapes, long spentFees, long fee, long reserve)
	{
		return ((purse.escapes() - usedEscapes) > 1L) && ((purse.adena() - spentFees - fee) >= ((fee > 0L) ? reserve : 0L));
	}

	/** What a kill does to the run: @return true once the hunt has what it came for. */
	private interface OnKill
	{
		/**
		 * @param killer who killed it (a kill that starts a fight of its own sets the killer's clock from {@code at}: its other queued kills are fought again)
		 * @param npcId what died
		 * @param at when
		 */
		boolean kill(Actor killer, int npcId, long at);
	}

	/**
	 * The hunters fight on the hunt's ground at once, each on its own clock, and their kills are taken in time order until the hunt has what it came for.
	 * @return false when the hunt stalled (no kills for {@link #STALL_SPANS} spans in a row from every hunter, or nobody can fight there)
	 */
	private static boolean hunt(Run run, List<Actor> hunters, String hunt, OnKill onKill)
	{
		final Point ground = run.fights.at(hunt);
		for (Actor hunter : hunters)
		{
			if (ground != null)
			{
				walk(run, hunter, ground);
			}
		}
		final Map<Actor, List<long[]>> queued = new HashMap<>(); // per hunter: its next kills as {time, npc}
		final Map<Actor, Integer> stalls = new HashMap<>();
		for (Actor hunter : hunters)
		{
			queued.put(hunter, new ArrayList<>());
			stalls.put(hunter, 0);
		}
		while (true)
		{
			// Every hunter with no kill waiting fights its next span (a death in it costs the recovery).
			for (Actor hunter : hunters)
			{
				final List<long[]> next = queued.get(hunter);
				while (next.isEmpty() && (stalls.get(hunter) < STALL_SPANS))
				{
					run.fights.due(hunter.ms);
					final Span span = run.fights.span(hunter.id, hunt);
					if (span == null)
					{
						stalls.put(hunter, STALL_SPANS);
						break;
					}
					final long start = hunter.ms;
					final int kills = span.killed().size();
					for (int k = 0; k < kills; k++)
					{
						next.add(new long[] { start + ((span.ms() * (k + 1)) / kills), span.killed().get(k) });
					}
					hunter.ms = start + span.ms();
					if (span.dead().contains(hunter.id))
					{
						run.die(hunter);
					}
					stalls.put(hunter, (kills == 0) ? (stalls.get(hunter) + 1) : 0);
				}
			}
			Actor first = null;
			for (Actor hunter : hunters)
			{
				final List<long[]> next = queued.get(hunter);
				if (!next.isEmpty() && ((first == null) || (next.get(0)[0] < queued.get(first).get(0)[0])))
				{
					first = hunter;
				}
			}
			if (first == null)
			{
				run.log.add("Gave up the " + hunt + " hunt: no kills");
				return false;
			}
			final long[] kill = queued.get(first).remove(0);
			final long before = first.ms;
			if (onKill.kill(first, (int) kill[1], kill[0]))
			{
				// The hunt is over at this kill: every hunter stops at that moment (its later kills did not happen).
				for (Actor hunter : hunters)
				{
					hunter.ms = ((hunter == first) && (first.ms != before)) ? first.ms : kill[0];
				}
				return true;
			}
			if (first.ms != before)
			{
				queued.get(first).clear(); // the kill started a fight of its own: the rest of that span is fought again from its end
			}
		}
	}

	/**
	 * The team fights a set of spawned foes until it is down (they stay where they were spawned until killed): a lost fight costs every fighter a death,
	 * and they come back for another try, at most {@link #STALL_SPANS} times.
	 * @return the foes killed in order, or null when the team never beat them
	 */
	private static List<Integer> fightSpawned(Run run, List<Actor> team, List<Integer> foes)
	{
		final List<Long> ids = new ArrayList<>();
		for (Actor actor : team)
		{
			ids.add(actor.id);
		}
		for (int attempt = 0; attempt < STALL_SPANS; attempt++)
		{
			final long start = meet(team);
			run.fights.due(start);
			final Span span = run.fights.fight(ids, foes);
			if (span == null)
			{
				return null;
			}
			run.spawnedFought++;
			for (Actor actor : team)
			{
				actor.ms = start + span.ms();
				if (span.dead().contains(actor.id))
				{
					run.die(actor);
				}
			}
			if (span.killed().size() >= foes.size())
			{
				return span.killed();
			}
		}
		return null;
	}

	/**
	 * The team hunts on the hunt's ground as one party, span after span, its kills taken in order until the hunt has what it came for. Those who die in a
	 * span pay their recovery and the party waits for them.
	 * @return false when the hunt stalled ({@link #STALL_SPANS} spans in a row with no kill)
	 */
	private static boolean partyHunt(Run run, List<Actor> team, String hunt, OnKill onKill)
	{
		final Point ground = run.fights.at(hunt);
		for (Actor actor : team)
		{
			if (ground != null)
			{
				walk(run, actor, ground);
			}
		}
		final List<Long> ids = new ArrayList<>();
		for (Actor actor : team)
		{
			ids.add(actor.id);
		}
		int stalls = 0;
		while (stalls < STALL_SPANS)
		{
			final long start = meet(team);
			run.fights.due(start);
			final Span span = run.fights.partySpan(ids, hunt);
			if (span == null)
			{
				break;
			}
			final int kills = span.killed().size();
			stalls = (kills == 0) ? (stalls + 1) : 0;
			boolean cut = false;
			for (int k = 0; k < kills; k++)
			{
				final long at = start + ((span.ms() * (k + 1)) / kills);
				for (Actor actor : team)
				{
					actor.ms = at;
				}
				if (onKill.kill(team.get(0), span.killed().get(k), at))
				{
					for (Actor actor : team)
					{
						if (span.dead().contains(actor.id))
						{
							run.die(actor); // the span was credited: its deaths are paid too
						}
					}
					return true;
				}
				if (team.get(0).ms != at)
				{
					cut = true; // the kill started a fight of its own: the rest of the span is fought again from its end
					for (Actor actor : team)
					{
						if (span.dead().contains(actor.id))
						{
							run.deaths.merge(actor.id, 1, Integer::sum); // credited, so paid; its recovery is not on this clock (the span is fought again)
						}
					}
					break;
				}
			}
			if (!cut)
			{
				for (Actor actor : team)
				{
					actor.ms = start + span.ms();
					if (span.dead().contains(actor.id))
					{
						run.die(actor);
					}
				}
			}
		}
		run.log.add("Gave up the " + hunt + " hunt: no kills");
		return false;
	}

	/** @return the latest clock among the actors (they meet when the last arrives) */
	private static long meet(List<Actor> actors)
	{
		long t = 0L;
		for (Actor actor : actors)
		{
			t = Math.max(t, actor.ms);
		}
		for (Actor actor : actors)
		{
			actor.ms = t;
		}
		return t;
	}

	/**
	 * Q501 Proof of Clan Alliance, as the script runs it:
	 * the leader accepts from Sir Kristof (30756-07) and talks to Kalis (30759-03); three members above level 39 take a Symbol of Loyalty at the Statue of
	 * Offering, each surviving the statue's roll ({@code getRandom(10) > 5}) or dying to its skill and getting the symbol anyway (30757-03, "die"); Kalis takes
	 * the symbols and poisons the leader (30759-07, Poison of Death, {@link #POISON_MS}); each member hunts one herb, one in ten a kill of its monster
	 * ({@code getRandom(10) == 1}), one herb per member and per kind; the member who found the first herb pays Athrea {@link #CHEST_FEE} for
	 * {@link #CHESTS} chests (30758-03) and they are fought until the fourth "bingo" (a chest is a bingo on {@code getRandom(4) == 0}, and the last ones
	 * surely: {@code chests == 12 + bingo}); Athrea gives the Blood of Eva; back at Kalis while the poison holds, the Voucher of Faith (state 5 to 6);
	 * Sir Kristof gives the Alliance Manifesto ({@link #ALLIANCE_SP} SP). A run the poison outlasts is lost (Kalis sends the leader back to state 1).
	 * @param leader the leader
	 * @param leaderAt where it stands
	 * @param members the three members (above level 39) and where they stand, in the order they take the herbs (Harit, Vanor, Oel Mahum)
	 * @param fights the fights (hunts "harit", "vanor", "oel"; the chests as a spawned set)
	 * @param adena the adena each member holds (the fee comes from the member who found the first herb)
	 * @param recoverMs what a death costs in time
	 * @param random the dice
	 * @return how it went
	 */
	public static Result alliance(long leader, Point leaderAt, Map<Long, Point> members, Fights fights, Map<Long, Long> adena, long recoverMs, Random random)
	{
		final Run run = new Run(fights, random, recoverMs);
		final Actor lead = new Actor(leader, leaderAt);
		final List<Actor> crew = new ArrayList<>();
		for (Map.Entry<Long, Point> member : members.entrySet())
		{
			crew.add(new Actor(member.getKey(), member.getValue()));
			run.reserve.put(member.getKey(), CHEST_FEE); // any herb hunter may become the payer: its teleports keep Athrea's fee
		}
		walk(run, lead, KRISTOF);
		walk(run, lead, KALIS);
		for (Actor member : crew)
		{
			walk(run, member, STATUE);
			if (random.nextInt(10) > 5)
			{
				run.log.add("Member " + member.id + " took a Symbol of Loyalty");
			}
			else
			{
				run.die(member);
				run.log.add("Member " + member.id + " died to the Statue of Offering and took its symbol");
			}
			walk(run, member, KALIS);
		}
		final List<Actor> all = new ArrayList<>(crew);
		all.add(lead);
		final long poisoned = meet(all);
		run.log.add("Kalis took the symbols and poisoned the leader");
		final String[] herbs = { "harit", "vanor", "oel" };
		Actor firstHerb = null;
		long firstAt = Long.MAX_VALUE;
		for (int i = 0; i < herbs.length; i++)
		{
			final Actor member = crew.get(i);
			final boolean found = hunt(run, List.of(member), herbs[i], (killer, npc, at) -> run.random.nextInt(10) == 1);
			if (!found)
			{
				return new Result(false, meet(all), run.deaths, 0L, 0L, "could not hunt the " + herbs[i] + " herb", run.log, run.fees, run.escapes);
			}
			run.log.add("Member " + member.id + " found the " + herbs[i] + " herb");
			if (member.ms < firstAt)
			{
				firstAt = member.ms;
				firstHerb = member;
			}
		}
		final Actor payer = firstHerb;
		for (Actor member : crew)
		{
			if (member != payer)
			{
				run.reserve.remove(member.id); // the payer keeps it: its later trips come after the fee
			}
		}
		walk(run, payer, ATHREA);
		payer.ms = Math.max(payer.ms, maxOf(crew)); // Athrea talks only once all three herbs are found
		final long tripFees = (fights.purse(payer.id) == null) ? 0L : run.fees.getOrDefault(payer.id, 0L); // its trips' fees came out of the same adena
		if ((adena.getOrDefault(payer.id, 0L) - tripFees) < CHEST_FEE)
		{
			return new Result(false, meet(all), run.deaths, 0L, 0L, "the member who found the first herb cannot pay Athrea", run.log, run.fees, run.escapes);
		}
		// The boxes stand passive (not aggressive): they are opened one at a time, each fighting back, until the fourth "bingo".
		int chests = 0;
		int bingo = 0;
		final int foughtBefore = run.spawnedFought;
		while ((chests < CHESTS) && (bingo < 4))
		{
			if (fightSpawned(run, List.of(payer), List.of(CHEST_IDS[random.nextInt(CHEST_IDS.length)])) == null) // CHEST_IDS.get(getRandom(CHEST_IDS.size()))
			{
				break;
			}
			if (((chests == 15) && (bingo == 3)) || ((chests == 14) && (bingo == 2)) || ((chests == 13) && (bingo == 1)) || ((chests == 12) && (bingo == 0)) || ((bingo < 4) && (random.nextInt(4) == 0)))
			{
				bingo++;
			}
			chests++;
		}
		if (bingo < 4)
		{
			// Athrea is paid only when the chests were fought: a chest fight that could not be played at all (null) spawned nothing to pay for.
			final boolean fought = run.spawnedFought > foughtBefore;
			return new Result(false, meet(all), run.deaths, fought ? CHEST_FEE : 0L, fought ? payer.id : 0L, fought ? "the chests gave no Blood of Eva" : "the chests could not be fought", run.log, run.fees, run.escapes);
		}
		run.log.add("Opened " + chests + " chests for the Blood of Eva");
		walk(run, payer, KALIS);
		if ((payer.ms - poisoned) > POISON_MS)
		{
			return new Result(false, meet(all), run.deaths, CHEST_FEE, payer.id, "the poison wore off before the Blood came back", run.log, run.fees, run.escapes);
		}
		lead.ms = Math.max(lead.ms, payer.ms);
		walk(run, lead, KRISTOF);
		run.log.add("Sir Kristof gave the Alliance Manifesto");
		return new Result(true, Math.max(lead.ms, maxOf(crew)), run.deaths, CHEST_FEE, payer.id, null, run.log, run.fees, run.escapes);
	}

	/**
	 * Q503 Pursuit of Clan Ambition, as the script runs it (every clan member's kill counts for the leader's quest and its items go to the leader):
	 * Sir Gustav (30760-08), Martien (30645-03, cond 2); the corpses of Kurtz (6 Mi Drake Eggs and the Brooch), Lutz (4 Mi Drake Eggs, 3 Blitz Wyrm Eggs, two
	 * Blitz Wyrms) and Fritz (3 Blitz Wyrm Eggs, two Blitz Wyrms); the four Blitz Wyrms (an egg each), Drake Eggs and Thunder Wyrm Eggs to 10 (DROPLIST chances,
	 * giveItemRandomly up to 10); Martien (cond 3), Gustaf (cond 4), Kusto (Brooch for the Anvil Coin), Balthazar (cond 5, the Power Stone recipe); the Lesser
	 * Giants: a Nebulite Crystal at the chance, and one kill in four a Broken Power Stone and a Power Stone at the chance, each to 10; Balthazar (cond 6),
	 * Gustaf (cond 7), Sir Eric Rodemai (cond 8), Cleo (cond 9), Rodemai (cond 10); the Cemetery: each Grave Guard killed while the leader holds fewer than 6
	 * Imperial Keys brings a Grave Keymaster (a key at 80%), then an Imperial Gravekeeper brings the Coffer, opened with the 6 keys for the Scepter of Judgement;
	 * Rodemai (cond 12) and Gustaf: the Seal of Aspiration ({@link #ASPIRATION_SP} SP).
	 * @param leader the leader (it walks every visit and hunts with the others)
	 * @param leaderAt where it stands
	 * @param hunters the other members who hunt, where they stand
	 * @param fights the fights (hunts "drake", "thunder", "giants", "graveguard", "gravekeeper"; the Blitz Wyrms and Grave Keymasters as spawned sets)
	 * @param recoverMs what a death costs in time
	 * @param random the dice
	 * @return how it went
	 */
	public static Result aspiration(long leader, Point leaderAt, Map<Long, Point> hunters, Fights fights, long recoverMs, Random random)
	{
		final Run run = new Run(fights, random, recoverMs);
		final Actor lead = new Actor(leader, leaderAt);
		final List<Actor> team = new ArrayList<>();
		team.add(lead);
		for (Map.Entry<Long, Point> e : hunters.entrySet())
		{
			team.add(new Actor(e.getKey(), e.getValue()));
		}
		walk(run, lead, GUSTAF);
		walk(run, lead, MARTIEN);
		walk(run, lead, KURTZ);
		// Lutz and Fritz each spawn two Blitz Wyrms on their corpse; the hunters fight them there (each kill an egg: BLITZ_WYRM 1000000, 3 + 3 + 4 = 10).
		for (Point corpse : List.of(LUTZ, FRITZ))
		{
			for (Actor actor : team)
			{
				walk(run, actor, corpse);
			}
			if (fightSpawned(run, team, List.of(BLITZ_WYRM, BLITZ_WYRM)) == null)
			{
				return new Result(false, meet(team), run.deaths, 0L, 0L, "could not kill the Blitz Wyrms", run.log, run.fees, run.escapes);
			}
		}
		final int[] drake = { 0 };
		if (!partyHunt(run, team, "drake", (killer, npc, at) -> (drake[0] = Math.min(10, drake[0] + (run.random.nextDouble() < ((npc == 20285) ? 0.25 : 0.2) ? 1 : 0))) >= 10))
		{
			return new Result(false, meet(team), run.deaths, 0L, 0L, "could not hunt the Drake Eggs", run.log, run.fees, run.escapes);
		}
		final int[] thunder = { 0 };
		if (!partyHunt(run, team, "thunder", (killer, npc, at) -> (thunder[0] = Math.min(10, thunder[0] + (run.random.nextDouble() < ((npc == 20282) ? 0.2 : 0.15) ? 1 : 0))) >= 10))
		{
			return new Result(false, meet(team), run.deaths, 0L, 0L, "could not hunt the Thunder Wyrm Eggs", run.log, run.fees, run.escapes);
		}
		run.log.add("Gathered the eggs");
		meet(team);
		walk(run, lead, MARTIEN);
		walk(run, lead, GUSTAF);
		walk(run, lead, KUSTO);
		walk(run, lead, BALTHAZAR);
		meet(team);
		final int[] nebulite = { 0 };
		final int[] power = { 0 };
		if (!partyHunt(run, team, "giants", (killer, npc, at) ->
		{
			final double chance = (npc == 20656) ? 0.35 : 0.25;
			if (run.random.nextDouble() < chance)
			{
				nebulite[0] = Math.min(10, nebulite[0] + 1);
			}
			if (run.random.nextInt(4) == 0)
			{
				run.random.nextDouble(); // the Broken Power Stone's roll
				if (run.random.nextDouble() < chance)
				{
					power[0] = Math.min(10, power[0] + 1);
				}
			}
			return (nebulite[0] >= 10) && (power[0] >= 10);
		}))
		{
			return new Result(false, meet(team), run.deaths, 0L, 0L, "could not hunt the Power Stones", run.log, run.fees, run.escapes);
		}
		run.log.add("Gathered the Power Stones and Nebulite Crystals");
		meet(team);
		walk(run, lead, BALTHAZAR);
		walk(run, lead, GUSTAF);
		walk(run, lead, RODEMAI);
		walk(run, lead, CLEO);
		walk(run, lead, RODEMAI);
		meet(team);
		final int[] keys = { 0 };
		final boolean[] stuck = { false };
		if (!partyHunt(run, team, "graveguard", (killer, npc, at) ->
		{
			if (run.random.nextDouble() >= 0.15) // GRAVE_GUARD 150000: a Grave Guard brings a Keymaster only now and then
			{
				return false;
			}
			// The Grave Keymaster comes at the killer; the party fights it where it stands, from the moment the guard died.
			if (fightSpawned(run, team, List.of(GRAVE_KEYMASTER)) == null)
			{
				stuck[0] = true;
				return true;
			}
			if (run.random.nextDouble() < 0.8) // GRAVE_KEYMASTER 800000
			{
				keys[0]++;
			}
			return keys[0] >= 6;
		}) || stuck[0])
		{
			return new Result(false, meet(team), run.deaths, 0L, 0L, "could not get the Imperial Keys", run.log, run.fees, run.escapes);
		}
		if (!partyHunt(run, team, "gravekeeper", (killer, npc, at) -> true))
		{
			return new Result(false, meet(team), run.deaths, 0L, 0L, "could not kill the Imperial Gravekeeper", run.log, run.fees, run.escapes);
		}
		run.log.add("Opened the Coffer for the Scepter of Judgement");
		meet(team);
		walk(run, lead, RODEMAI);
		walk(run, lead, GUSTAF);
		run.log.add("Sir Gustav gave the Seal of Aspiration");
		return new Result(true, Math.max(lead.ms, maxOf(team)), run.deaths, 0L, 0L, null, run.log, run.fees, run.escapes);
	}

	/**
	 * A run under way as it is saved over a restart (LivingClans): who went and from where, the dice, and every fight played so far, so the script replays
	 * to the same point and goes on.
	 * @param clanId the clan
	 * @param item the quest's reward item ({@link #ALLIANCE_MANIFESTO} or {@link #SEAL_OF_ASPIRATION})
	 * @param seed the run's dice
	 * @param recoverMs what a death costs in time
	 * @param startAt when the leader set off
	 * @param leader the leader
	 * @param leaderAt where it stood
	 * @param at the other members and where they stood, in order
	 * @param adena the adena each other member held
	 * @param played every fight played, in the order the script asked for them (null: it could not be fought)
	 * @param purses what each traveller (the leader too) set off with for its trips (empty for a run saved before purses were)
	 */
	public record Saved(int clanId, int item, long seed, long recoverMs, long startAt, long leader, Point leaderAt, Map<Long, Point> at, Map<Long, Long> adena, List<Span> played, Map<Long, Purse> purses)
	{
		public Saved(int clanId, int item, long seed, long recoverMs, long startAt, long leader, Point leaderAt, Map<Long, Point> at, Map<Long, Long> adena, List<Span> played)
		{
			this(clanId, item, seed, recoverMs, startAt, leader, leaderAt, at, adena, played, new LinkedHashMap<>());
		}
	}

	/**
	 * The saved clan quests: the runs under way and the clans waiting to try again.
	 * @param runs the runs
	 * @param retryAt by clan, no new run before this time
	 */
	public record Book(List<Saved> runs, Map<Integer, Long> retryAt)
	{
	}

	/** @return the book as text: {@code retry|clan|at}, {@code run|clan|item|seed|recoverMs|startAt|leader|x,y,z}, then its {@code member|id|x,y,z|adena}, {@code purse|id|adena|escapes|free} and {@code span|ms|kills|dead} (or {@code none}) lines */
	public static String encode(Book book)
	{
		final StringBuilder text = new StringBuilder();
		for (Map.Entry<Integer, Long> retry : book.retryAt().entrySet())
		{
			text.append("retry|").append(retry.getKey()).append('|').append(retry.getValue()).append('\n');
		}
		for (Saved run : book.runs())
		{
			text.append("run|").append(run.clanId()).append('|').append(run.item()).append('|').append(run.seed()).append('|').append(run.recoverMs()).append('|').append(run.startAt()).append('|').append(run.leader()).append('|').append(point(run.leaderAt())).append('\n');
			for (Map.Entry<Long, Point> member : run.at().entrySet())
			{
				text.append("member|").append(member.getKey()).append('|').append(point(member.getValue())).append('|').append(run.adena().getOrDefault(member.getKey(), 0L)).append('\n');
			}
			for (Map.Entry<Long, Purse> purse : run.purses().entrySet())
			{
				text.append("purse|").append(purse.getKey()).append('|').append(purse.getValue().adena()).append('|').append(purse.getValue().escapes()).append('|').append(purse.getValue().free() ? 1 : 0).append('\n');
			}
			for (Span span : run.played())
			{
				if (span == null)
				{
					text.append("none\n");
					continue;
				}
				text.append("span|").append(span.ms()).append('|').append(join(span.killed())).append('|').append(join(span.dead())).append('\n');
			}
		}
		return text.toString();
	}

	/**
	 * @param text what {@link #encode} wrote
	 * @return the book (a line that cannot be read ends the run it belongs to: the run is dropped)
	 */
	public static Book decode(String text)
	{
		final List<Saved> runs = new ArrayList<>();
		final Map<Integer, Long> retryAt = new LinkedHashMap<>();
		Saved run = null;
		boolean broken = false;
		for (String line : text.split("\n"))
		{
			if (line.isBlank())
			{
				continue;
			}
			final String[] f = line.split("\\|", -1);
			try
			{
				switch (f[0])
				{
					case "retry":
					{
						retryAt.put(Integer.parseInt(f[1]), Long.parseLong(f[2]));
						break;
					}
					case "run":
					{
						if ((run != null) && !broken)
						{
							runs.add(run);
						}
						run = null; // a run line that cannot be read leaves its member and span lines nowhere to go: they break it too
						broken = false;
						run = new Saved(Integer.parseInt(f[1]), Integer.parseInt(f[2]), Long.parseLong(f[3]), Long.parseLong(f[4]), Long.parseLong(f[5]), Long.parseLong(f[6]), point(f[7]), new LinkedHashMap<>(), new LinkedHashMap<>(), new ArrayList<>());
						break;
					}
					case "member":
					{
						run.at().put(Long.parseLong(f[1]), point(f[2]));
						run.adena().put(Long.parseLong(f[1]), Long.parseLong(f[3]));
						break;
					}
					case "purse":
					{
						run.purses().put(Long.parseLong(f[1]), new Purse(Long.parseLong(f[2]), Long.parseLong(f[3]), "1".equals(f[4])));
						break;
					}
					case "span":
					{
						final List<Integer> killed = new ArrayList<>();
						for (String id : f[2].isEmpty() ? new String[0] : f[2].split(","))
						{
							killed.add(Integer.parseInt(id));
						}
						final List<Long> dead = new ArrayList<>();
						for (String id : f[3].isEmpty() ? new String[0] : f[3].split(","))
						{
							dead.add(Long.parseLong(id));
						}
						run.played().add(new Span(Long.parseLong(f[1]), killed, dead));
						break;
					}
					case "none":
					{
						run.played().add(null);
						break;
					}
					default:
					{
						broken = true;
					}
				}
			}
			catch (RuntimeException e)
			{
				broken = true;
			}
		}
		if ((run != null) && !broken)
		{
			runs.add(run);
		}
		return new Book(runs, retryAt);
	}

	private static String point(Point at)
	{
		return at.x() + "," + at.y() + "," + at.z();
	}

	private static Point point(String text)
	{
		final String[] xyz = text.split(",");
		return new Point(Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2]));
	}

	private static String join(List<? extends Number> ids)
	{
		final StringBuilder text = new StringBuilder();
		for (Number id : ids)
		{
			text.append((text.length() == 0) ? "" : ",").append(id);
		}
		return text.toString();
	}

	/**
	 * A trip's two ways between two stops, as a cold bot goes: on foot, or a Scroll of Escape to the town nearest where it stands (ColdLife.townFor), the
	 * gatekeepers' cheapest route to the town nearest the stop (ZoneCatalog.townRoute, each hop a teleport of {@code escapeCastMs} as ColdLife's own hops) and
	 * a walk from there. Walks at the bots' move speed, point to point, as the hunting walks are timed (TravelLeg.walk). The script takes the teleported way
	 * when it is sooner and the traveller can take it ({@link #canTeleport}).
	 * @param from where it leaves
	 * @param to where it goes
	 * @param catalog the towns and their gatekeepers
	 * @param speed the move speed, game units a second
	 * @param escapeCastMs a Scroll of Escape's cast, and a gatekeeper hop
	 * @return the two ways (teleportMs Long.MAX_VALUE when no gatekeeper route reaches the stop's town)
	 */
	public static Way ways(Point from, Point to, ZoneCatalog catalog, double speed, long escapeCastMs)
	{
		final long walk = TravelLeg.walk(from, to, 0L, speed).durationMs();
		final ZoneCatalog.Town escape = catalog.nearestShoppingTown(from);
		final ZoneCatalog.Town near = catalog.nearestTown(to);
		final ZoneCatalog.Route route = ((escape == null) || (near == null)) ? null : catalog.townRoute(near, escape);
		if (route == null)
		{
			return new Way(walk, Long.MAX_VALUE, 0L);
		}
		int hops = 0;
		for (ZoneCatalog.Town at = escape; !at.name().equals(near.name()) && (hops <= catalog.towns().size()); hops++)
		{
			final ZoneCatalog.Route next = catalog.townRoute(near, at);
			if (next == null)
			{
				return new Way(walk, Long.MAX_VALUE, 0L);
			}
			at = next.first();
		}
		final long teleported = (escapeCastMs * (1L + hops)) + TravelLeg.walk(near.arrival(), to, 0L, speed).durationMs();
		return new Way(walk, teleported, route.fee());
	}

	private static long maxOf(List<Actor> actors)
	{
		long t = 0L;
		for (Actor actor : actors)
		{
			t = Math.max(t, actor.ms);
		}
		return t;
	}
}
