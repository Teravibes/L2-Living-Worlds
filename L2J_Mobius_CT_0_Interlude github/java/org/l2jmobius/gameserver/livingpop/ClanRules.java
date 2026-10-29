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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;

/**
 * Pure rules for the real clans of living bots (specs/clans.md, Phase C1): who may found one, how many there are, the
 * rolls each clan carries, whom a leader recruits, and the book that keeps the rolls across restarts. The server's own
 * {@code Clan} does the founding and the membership; this holds only what the server has no place for.
 */
public final class ClanRules
{
	/** The server's founding level, {@code ClanTable.createClan} (ClanTable.java:181). */
	public static final int MIN_FOUNDER_LEVEL = 10;
	/** The server's name length, {@code ClanTable.createClan} (ClanTable.java:206-214). */
	public static final int NAME_MIN = 2;
	public static final int NAME_MAX = 16;
	/** The Interlude third classes (user decision 2). */
	public static final int FIRST_THIRD = 88;
	public static final int LAST_THIRD = 118;
	/** MANUAL (user decision 1): about one clan for this many bots, when no clan count is set (clans.ini BotsPerClan). */
	public static final int BOTS_PER_CLAN = 100;
	/** The number of living clans the server keeps (user, 2026-10-29: about 15; clans.ini ClanCount, 0 for one per BotsPerClan bots). */
	public static final int CLAN_COUNT = 15;
	/** MANUAL (user decisions 2b, 2c): the size and ambition choices, from the server limits. Sizes roll with equal weights. */
	public static final int[] SIZES = {15, 30, 40, 80};
	public static final int[] AMBITIONS = {2, 5, 7, 8};
	/** MANUAL (user decision 2c): the weights of the ambitions in percent, low to top. */
	static final int[] AMBITION_WEIGHTS = {40, 30, 20, 10};
	/** MANUAL (user decision 3): the tithe band in percent of income for each ambition. */
	public static final double[][] TITHE_BANDS = {{1, 2}, {3, 5}, {6, 8}, {9, 10}};

	/** MANUAL (user decision 3): the war stance and the weight of each in percent. */
	public enum Stance
	{
		PEACEFUL(70),
		AGGRESSIVE(25),
		BLOODTHIRSTY(5);

		final int _weight;

		Stance(int weight)
		{
			_weight = weight;
		}
	}

	private ClanRules()
	{
	}

	/**
	 * @param level the would-be founder's level
	 * @param clanId its clan, 0 for none
	 * @param createExpiry when its clan-create penalty ends, epoch milliseconds (0 for none)
	 * @param now the time
	 * @return whether the server would let it found a clan (ClanTable.java:181-192)
	 */
	public static boolean mayFound(int level, int clanId, long createExpiry, long now)
	{
		return (level >= MIN_FOUNDER_LEVEL) && (clanId == 0) && (now >= createExpiry);
	}

	/** @return whether the name is one the server accepts: letters and digits, 2 to 16 of them (ClanTable.java:200-214); uniqueness is the caller's */
	public static boolean validName(String name)
	{
		if ((name == null) || (name.length() < NAME_MIN) || (name.length() > NAME_MAX))
		{
			return false;
		}
		return name.chars().allMatch(Character::isLetterOrDigit);
	}

	/** @return whether the class is one of the 31 third classes */
	public static boolean isThird(int classId)
	{
		return (classId >= FIRST_THIRD) && (classId <= LAST_THIRD);
	}

	/**
	 * @param bots how many bots the population holds
	 * @param count the clan count set (ClanCount), or 0 to follow the population
	 * @param botsPerClan bots per clan when no count is set (BotsPerClan)
	 * @return how many living clans there should be: the count set, else one per {@code botsPerClan} bots (at least one)
	 */
	public static int clanCount(int bots, int count, int botsPerClan)
	{
		return (count > 0) ? count : Math.max(1, bots / Math.max(1, botsPerClan));
	}

	/** The items the server takes for clan levels 3, 4 and 5 (Clan.java:2584, 2599, 2614): Blood Mark, Alliance Manifesto, Seal of Aspiration. */
	public static final int[] CLAN_ITEMS = {1419, 3874, 3870};
	/**
	 * MANUAL (for the user to confirm): the tithe a bot pays a real player's clan. The server has no clan tax or tithe of its own
	 * (checked: only castle taxes), and a player's clan rolls nothing, so it is the middle band of the rolled ones (3 to 5 percent).
	 */
	public static final double PLAYER_CLAN_TITHE = 4.0;

	/** One clan's rolls: the members it aims for, the clan level it aims for, the share of members' income it asks, and its war stance. */
	public record Roll(int size, int ambition, double tithe, Stance stance)
	{
	}

	/**
	 * Rolls a clan (user decisions 2b, 2c, 3).
	 * @param random the dice
	 * @param req6 the members clan level 6 needs ({@code FeatureConfig.CLAN_LEVEL_6_REQUIREMENT})
	 * @param req7 the same for level 7
	 * @param req8 the same for level 8
	 * @return the rolls; the size is raised to the smallest one that can reach the ambition
	 */
	public static Roll roll(Random random, int req6, int req7, int req8)
	{
		final int ambitionIndex = weighted(random, AMBITION_WEIGHTS);
		final int ambition = AMBITIONS[ambitionIndex];
		final int size = fitSize(SIZES[random.nextInt(SIZES.length)], ambition, req6, req7, req8);
		final double[] band = TITHE_BANDS[ambitionIndex];
		final double tithe = Math.round((band[0] + (random.nextDouble() * (band[1] - band[0]))) * 100.0) / 100.0;
		final int[] stanceWeights = new int[Stance.values().length];
		for (Stance stance : Stance.values())
		{
			stanceWeights[stance.ordinal()] = stance._weight;
		}
		return new Roll(size, ambition, tithe, Stance.values()[weighted(random, stanceWeights)]);
	}

	/** @return the smallest size of {@link #SIZES} that is at least {@code size} and holds the members the ambition's clan level needs */
	public static int fitSize(int size, int ambition, int req6, int req7, int req8)
	{
		final int need = Math.max(size, (ambition >= 8) ? req8 : (ambition >= 7) ? req7 : (ambition >= 6) ? req6 : 0);
		for (int candidate : SIZES)
		{
			if (candidate >= need)
			{
				return candidate;
			}
		}
		return SIZES[SIZES.length - 1];
	}

	private static int weighted(Random random, int[] weights)
	{
		int total = 0;
		for (int weight : weights)
		{
			total += weight;
		}
		int pick = random.nextInt(total);
		for (int i = 0; i < weights.length; i++)
		{
			pick -= weights[i];
			if (pick < 0)
			{
				return i;
			}
		}
		return weights.length - 1;
	}

	/**
	 * A bot the director may use.
	 * @param id the bot's id
	 * @param level its level
	 * @param third the third class at the end of its class path
	 * @param zone where it hunts, null for none
	 */
	public record Candidate(long id, int level, int third, String zone)
	{
	}

	/**
	 * Picks the leaders for new clans: a third class that has no leader yet first, then the highest levels (user decision 2), never
	 * more than {@code wanted} (the clan count is the limit, 2026-10-29).
	 * @param eligible bots that may found a clan
	 * @param covered the third classes that already have a clan leader
	 * @param wanted how many clans are still wanted
	 * @return the chosen leaders
	 */
	public static List<Candidate> chooseLeaders(List<Candidate> eligible, Set<Integer> covered, int wanted)
	{
		return chooseLeaders(eligible, covered, wanted, c -> 0.0);
	}

	/**
	 * Picks the leaders for new clans as {@link #chooseLeaders(List, Set, int)} does, the best leader score first instead of the
	 * highest level (Phase 2); the level breaks a tie.
	 * @param eligible bots that may found a clan
	 * @param covered the third classes that already have a clan leader
	 * @param wanted how many clans are still wanted
	 * @param score each bot's leader score ({@link #leaderScore})
	 * @return the chosen leaders
	 */
	public static List<Candidate> chooseLeaders(List<Candidate> eligible, Set<Integer> covered, int wanted, java.util.function.ToDoubleFunction<Candidate> score)
	{
		final List<Candidate> byLevel = new ArrayList<>(eligible);
		byLevel.sort(Comparator.comparingDouble((Candidate c) -> -score.applyAsDouble(c)).thenComparingInt(c -> -c.level()).thenComparingLong(Candidate::id));
		final List<Candidate> chosen = new ArrayList<>();
		final Set<Integer> taken = new HashSet<>(covered);
		for (Candidate candidate : byLevel)
		{
			if (chosen.size() >= wanted)
			{
				return chosen;
			}
			if (isThird(candidate.third()) && taken.add(candidate.third()))
			{
				chosen.add(candidate);
			}
		}
		for (Candidate candidate : byLevel)
		{
			if (chosen.size() >= wanted)
			{
				break;
			}
			if (!chosen.contains(candidate))
			{
				chosen.add(candidate);
			}
		}
		return chosen;
	}

	/**
	 * @param leader the clan leader
	 * @param pool bots that may join
	 * @param count how many to take
	 * @return up to {@code count} bots, those in the leader's zone first and then the nearest in level
	 */
	public static List<Candidate> nearest(Candidate leader, List<Candidate> pool, int count)
	{
		final List<Candidate> sorted = new ArrayList<>(pool);
		sorted.sort(Comparator.<Candidate>comparingInt(c -> ((c.zone() != null) && Objects.equals(c.zone(), leader.zone())) ? 0 : 1).thenComparingInt(c -> Math.abs(c.level() - leader.level())).thenComparingLong(Candidate::id));
		return sorted.subList(0, Math.max(0, Math.min(count, sorted.size())));
	}

	/**
	 * @param target the members the clan aims for
	 * @param cap what the server lets its main pledge hold at its level ({@code Clan.getMaxNrOfMembers(0)})
	 * @param members the members it has
	 * @return how many more it may recruit
	 */
	public static int room(int target, int cap, int members)
	{
		return Math.max(0, Math.min(target, cap) - members);
	}

	/** What the server takes for a level-up: SP and adena from the leader, and one item (0 for none), Clan.levelUpClan, Clan.java:2557-2608. */
	public record Cost(long sp, long adena, int item)
	{
	}

	/**
	 * @param level the clan's level
	 * @return the server's cost to go up from it, or null when a level up needs clan reputation and members instead (level 5 and up: Phase C3)
	 */
	public static Cost levelCost(int level)
	{
		switch (level)
		{
			case 0:
			{
				return new Cost(20_000L, 650_000L, 0);
			}
			case 1:
			{
				return new Cost(100_000L, 2_500_000L, 0);
			}
			case 2:
			{
				return new Cost(350_000L, 0L, 1419); // Blood Mark
			}
			case 3:
			{
				return new Cost(1_000_000L, 0L, 3874); // Alliance Manifesto
			}
			case 4:
			{
				return new Cost(2_500_000L, 0L, 3870); // Seal of Aspiration
			}
			default:
			{
				return null;
			}
		}
	}

	/**
	 * @param level the clan's level
	 * @param ambition the level it aims for
	 * @param leaderSp the leader's SP
	 * @param treasury the adena in the clan warehouse
	 * @param holds whether the leader holds an item
	 * @return the cost to pay for the next level, or null when the clan is at its ambition, the next level needs reputation, or the leader or treasury cannot pay
	 */
	public static Cost levelUpCost(int level, int ambition, long leaderSp, long treasury, java.util.function.IntPredicate holds)
	{
		final Cost cost = (level < ambition) ? levelCost(level) : null;
		if ((cost == null) || (leaderSp < cost.sp()) || (treasury < cost.adena()) || ((cost.item() != 0) && !holds.test(cost.item())))
		{
			return null;
		}
		return cost;
	}

	/**
	 * @param income what a member earned
	 * @param tithe the clan's tithe in percent
	 * @param held the adena the member holds
	 * @return what it pays into the treasury: the share of its income, never more than it holds
	 */
	public static long tithe(long income, double tithe, long held)
	{
		return Math.max(0L, Math.min(held, (long) Math.floor((Math.max(0L, income) * tithe) / 100.0)));
	}

	/**
	 * @param sets the crest sets to pick from
	 * @param used the sets already worn by a clan
	 * @param random the dice
	 * @return a set no clan wears, or null when they are all used
	 */
	public static String pickCrest(List<String> sets, Set<String> used, Random random)
	{
		final List<String> free = new ArrayList<>();
		for (String set : sets)
		{
			if (!used.contains(set))
			{
				free.add(set);
			}
		}
		return free.isEmpty() ? null : free.get(random.nextInt(free.size()));
	}

	/**
	 * Gives the bots their clan from the server's own character rows, so membership survives a restart and a hot/cold change.
	 * @param bots the bots
	 * @param clanByChar character id to clan id, for the characters in a clan
	 */
	public static void restoreMembership(List<ColdBot> bots, Map<Long, Integer> clanByChar)
	{
		for (ColdBot bot : bots)
		{
			bot.setClanId((bot.getCharId() > 0) ? clanByChar.getOrDefault(bot.getCharId(), 0) : 0);
		}
	}

	/**
	 * @param botClanId the clan its row says
	 * @param memberIsThisPlayer whether the clan's member for it is linked to its live character
	 * @param playerClanId the clan its live character wears
	 * @return whether a hot character must be attached to its clan (it joined while cold, or was just loaded)
	 */
	public static boolean needsAttach(int botClanId, boolean memberIsThisPlayer, int playerClanId)
	{
		return (botClanId != 0) && (!memberIsThisPlayer || (playerClanId != botClanId));
	}

	/**
	 * The clan settings a server owner can change (module config {@code clans.ini}). The defaults are the MANUAL values the user agreed
	 * (2026-10-28); {@link #DEFAULTS} holds them.
	 * @param leaderAmbition weight of ambition in the leader score
	 * @param leaderSociability weight of sociability in the leader score
	 * @param leaderPartners weight of the number of different party partners in the leader score
	 * @param lookBase percent chance a clanless bot looks for a clan in a pass, before sociability
	 * @param lookSociability percent added to it at sociability 100 (in proportion below)
	 * @param fitRole weight of the role a bot would fill in its fit to a clan
	 * @param fitPartners weight of the party runs it has had with the clan's members
	 * @param fitZone weight of hunting in the leader's zone
	 * @param fitLevel weight of a level close to the leader's
	 * @param joinMinFit the lowest fit (0 to 100) at which a bot joins a clan
	 * @param leavePercentPerDay percent chance a day that a fully unhappy member with no loyalty leaves
	 * @param playerClanLeaveFactor the share of that chance for a bot in a real player's clan
	 * @param playerClanKeepWhileLeaderOnline whether bots never leave a real player's clan while its leader is online
	 * @param rejoinWaitMs how long a bot that left a clan stays away from that clan
	 * @param leavesPerPass the most leaves in one pass, over the whole server
	 * @param stagnantDays days in a clan below its ambition before an ambitious member counts it against the clan
	 * @param moodPartners weight of having few party partners among clanmates in a member's unhappiness
	 * @param moodStagnant weight of a clan that does not grow toward its ambition
	 * @param moodBetterClan weight of a clan elsewhere that fits it much better
	 * @param playerMinLevel the lowest level of a player a bot clan accepts
	 * @param playerBaseChance percent chance a bot clan's leader says yes to a player
	 * @param playerRoleBonus percent added when the player fills a role the clan lacks
	 * @param playerSociabilitySwing percent the leader's sociability moves it up or down at most
	 * @param playerRetryMs how long a refused player waits before asking that clan again
	 * @param inviteAcceptPercent percent chance a bot accepts a real player clan's invite
	 * @param playerClanTithe the tithe in percent a bot pays a real player's clan
	 * @param officerPercent the share in percent of a living clan's members (leader not counted) its leader makes officers
	 * @param officerMinDays the days a member has been in the clan before it can be made an officer
	 * @param officerMinLoyalty the loyalty a bot needs to be made an officer (players have no loyalty roll)
	 * @param clanCount the living clans the server keeps (0 for one per {@code botsPerClan} bots)
	 * @param botsPerClan bots per living clan when no count is set
	 */
	public record Settings(double leaderAmbition, double leaderSociability, double leaderPartners, double lookBase, double lookSociability, double fitRole, double fitPartners, double fitZone, double fitLevel, double joinMinFit, double leavePercentPerDay, double playerClanLeaveFactor, boolean playerClanKeepWhileLeaderOnline, long rejoinWaitMs, int leavesPerPass, double stagnantDays, double moodPartners, double moodStagnant, double moodBetterClan, int playerMinLevel, double playerBaseChance, double playerRoleBonus, double playerSociabilitySwing, long playerRetryMs, double inviteAcceptPercent, double playerClanTithe, double officerPercent, double officerMinDays, int officerMinLoyalty, int clanCount, int botsPerClan)
	{
	}

	/** MANUAL values agreed by the user (2026-10-28): the rejoin wait is 1 day, everything else as proposed in the Phase 2 plan; officers: MANUAL proposals. */
	public static final Settings DEFAULTS = new Settings(50, 30, 20, 20, 80, 40, 30, 15, 15, 20, 5.0, 0.5, true, 86_400_000L, 10, 7.0, 40, 30, 30, 20, 60, 20, 20, 3_600_000L, 60, PLAYER_CLAN_TITHE, 20, 3.0, 60, CLAN_COUNT, BOTS_PER_CLAN);

	/**
	 * @param members the clan's members, leader not counted
	 * @param percent the share of them that may be officers
	 * @return how many officers the clan may have: at least one once it has a member
	 */
	public static int officerSlots(int members, double percent)
	{
		return (members <= 0) ? 0 : Math.max(1, (int) Math.round((members * percent) / 100.0));
	}

	/**
	 * @param days the days the member has been in the clan
	 * @param loyalty a bot's loyalty, or a negative number for a player (who has no roll)
	 * @param settings the clan settings
	 * @return whether the leader trusts it enough to make it an officer
	 */
	public static boolean officerReady(double days, int loyalty, Settings settings)
	{
		return (days >= settings.officerMinDays()) && ((loyalty < 0) || (loyalty >= settings.officerMinLoyalty()));
	}

	/** The part a member plays in a clan, read from the class line it is on. */
	public enum ClanRole
	{
		TANK,
		HEALER,
		BUFFER,
		DAMAGE,
		CRAFTER,
		SPOILER;

		/** MANUAL: the share of a clan this role is wanted to make up (crafters and spoilers: at least one). */
		double share()
		{
			switch (this)
			{
				case TANK:
				case HEALER:
				case BUFFER:
				{
					return 0.15;
				}
				case CRAFTER:
				case SPOILER:
				{
					return 0.05;
				}
				default:
				{
					return 0.45;
				}
			}
		}
	}

	/** Interlude class ids by role (the knights, the healing and buffing lines, the Dwarf lines); every other class deals damage. */
	private static final Set<Integer> TANKS = Set.of(4, 5, 6, 90, 91, 19, 20, 99, 32, 33, 106);
	private static final Set<Integer> HEALERS = Set.of(15, 16, 97, 29, 30, 105, 42, 43, 112);
	private static final Set<Integer> BUFFERS = Set.of(17, 98, 21, 100, 34, 107, 50, 51, 52, 115, 116);
	private static final Set<Integer> CRAFTERS = Set.of(56, 57, 118);
	private static final Set<Integer> SPOILERS = Set.of(54, 55, 117);

	/**
	 * @param classId a class id (a bot passes the class at the end of its path, so a young one counts for what it will be)
	 * @return the role that class plays in a clan
	 */
	public static ClanRole roleOf(int classId)
	{
		if (TANKS.contains(classId))
		{
			return ClanRole.TANK;
		}
		if (HEALERS.contains(classId))
		{
			return ClanRole.HEALER;
		}
		if (BUFFERS.contains(classId))
		{
			return ClanRole.BUFFER;
		}
		if (CRAFTERS.contains(classId))
		{
			return ClanRole.CRAFTER;
		}
		if (SPOILERS.contains(classId))
		{
			return ClanRole.SPOILER;
		}
		return ClanRole.DAMAGE;
	}

	/**
	 * @param role the role a newcomer would fill
	 * @param roles the roles of the clan's members now
	 * @return how much the clan needs it: 1 when nobody plays it, 0.5 when it is under its wanted share, else 0
	 */
	public static double roleNeed(ClanRole role, java.util.Collection<ClanRole> roles)
	{
		int have = 0;
		for (ClanRole member : roles)
		{
			if (member == role)
			{
				have++;
			}
		}
		if (have == 0)
		{
			return 1.0;
		}
		return (have < Math.ceil(role.share() * (roles.size() + 1))) ? 0.5 : 0.0;
	}

	private static double weighted(double[] values, double[] weights)
	{
		double total = 0.0;
		double sum = 0.0;
		for (int i = 0; i < values.length; i++)
		{
			total += Math.max(0.0, weights[i]);
			sum += Math.max(0.0, weights[i]) * Math.max(0.0, Math.min(1.0, values[i]));
		}
		return (total <= 0.0) ? 0.0 : (sum / total);
	}

	/**
	 * @param traits the bot's personality
	 * @param partners how many different bots it has partied with
	 * @param settings the weights
	 * @return its leader score, 0 to 1: ambition, sociability and party partners (20 partners count fully)
	 */
	public static double leaderScore(BotTraits traits, int partners, Settings settings)
	{
		return weighted(new double[]
		{
			traits.ambition() / 100.0,
			traits.sociability() / 100.0,
			partners / (double) PartyHistory.MAX_PARTNERS
		}, new double[]
		{
			settings.leaderAmbition(),
			settings.leaderSociability(),
			settings.leaderPartners()
		});
	}

	/**
	 * @param sociability the bot's sociability, 0 to 100
	 * @param settings the chances
	 * @return the chance, 0 to 1, that a clanless bot looks for a clan in a pass
	 */
	public static double lookChance(int sociability, Settings settings)
	{
		return Math.max(0.0, Math.min(1.0, (settings.lookBase() + ((settings.lookSociability() * sociability) / 100.0)) / 100.0));
	}

	/**
	 * How well a bot fits a clan, 0 to 1.
	 * @param roleNeed {@link #roleNeed} of the bot's role in the clan
	 * @param runsWithMembers the party runs the bot has had with the clan's members
	 * @param sameZone whether it hunts in the leader's zone
	 * @param levelGap the levels between it and the leader
	 * @param settings the weights
	 * @return the fit; five runs together count fully, a gap of 20 levels or more counts nothing
	 */
	public static double fit(double roleNeed, int runsWithMembers, boolean sameZone, int levelGap, Settings settings)
	{
		return weighted(new double[]
		{
			roleNeed,
			runsWithMembers / 5.0,
			sameZone ? 1.0 : 0.0,
			1.0 - (Math.abs(levelGap) / 20.0)
		}, new double[]
		{
			settings.fitRole(),
			settings.fitPartners(),
			settings.fitZone(),
			settings.fitLevel()
		});
	}

	/** A member's unhappiness with its clan, 0 to 1, and the main reason in words (null when it is content). */
	public record Mood(double unhappiness, String why)
	{
	}

	/**
	 * @param partnerShare the share of its clanmates (bots, not counting itself) it has partied with, 0 to 1
	 * @param belowAmbition whether the clan is below the level it aims for
	 * @param daysInClan days since it joined
	 * @param ambition its ambition trait, 0 to 100
	 * @param betterFitBy how much better the best other clan with room fits it (0 for none), on the 0 to 1 fit scale
	 * @param settings the weights
	 * @return its mood: few partners among its clanmates, a clan that has not grown in {@code stagnantDays} (in proportion to its own
	 *         ambition), and a clan elsewhere that fits it at least 0.25 better (in full at 0.5)
	 */
	public static Mood mood(double partnerShare, boolean belowAmbition, double daysInClan, int ambition, double betterFitBy, Settings settings)
	{
		final double lonely = 1.0 - Math.max(0.0, Math.min(1.0, partnerShare * 4.0)); // a quarter of the clan partied with is enough
		final double stagnant = (belowAmbition && (daysInClan >= settings.stagnantDays())) ? (ambition / 100.0) : 0.0;
		final double better = Math.max(0.0, Math.min(1.0, (betterFitBy - 0.25) / 0.25));
		final double unhappiness = weighted(new double[]
		{
			lonely,
			stagnant,
			better
		}, new double[]
		{
			settings.moodPartners(),
			settings.moodStagnant(),
			settings.moodBetterClan()
		});
		if (unhappiness < 0.05)
		{
			return new Mood(unhappiness, null);
		}
		final double a = lonely * settings.moodPartners();
		final double b = stagnant * settings.moodStagnant();
		final double c = better * settings.moodBetterClan();
		final String why = ((a >= b) && (a >= c)) ? "few friends in the clan" : (b >= c) ? "the clan is not growing" : "another clan suits it better";
		return new Mood(unhappiness, why);
	}

	/**
	 * @param unhappiness the member's {@link Mood#unhappiness}
	 * @param loyalty its loyalty, 0 to 100
	 * @param playerClan whether it is in a real player's clan
	 * @param passMs the time between passes
	 * @param settings the chances
	 * @return the chance, 0 to 1, that it leaves in this pass: the daily chance spread over the passes of a day
	 */
	public static double leaveChance(double unhappiness, int loyalty, boolean playerClan, long passMs, Settings settings)
	{
		final double daily = Math.max(0.0, Math.min(1.0, (settings.leavePercentPerDay() / 100.0) * Math.max(0.0, Math.min(1.0, unhappiness)) * (1.0 - (Math.max(0, Math.min(100, loyalty)) / 100.0)) * (playerClan ? settings.playerClanLeaveFactor() : 1.0)));
		return 1.0 - Math.pow(1.0 - daily, Math.max(1L, passMs) / 86_400_000.0);
	}

	/** Why a bot clan turns a player down before any roll, or null when nothing stands in the way. */
	public static String playerRefusal(int level, int playerClanId, long joinExpiry, int members, int cap, long clanPenaltyExpiry, long now, Settings settings)
	{
		if (playerClanId != 0)
		{
			return "You are already in a clan.";
		}
		if (joinExpiry > now)
		{
			return "You left a clan too recently, come back when your clan penalty is over.";
		}
		if (clanPenaltyExpiry > now)
		{
			return "We can't take anyone new for a while.";
		}
		if (members >= cap)
		{
			return "Sorry, we're full right now.";
		}
		if (level < settings.playerMinLevel())
		{
			return "Come back when you're level " + settings.playerMinLevel() + ".";
		}
		return null;
	}

	/**
	 * @param fillsMissingRole whether the player's class plays a role the clan lacks
	 * @param leaderSociability the leader's sociability, 0 to 100
	 * @param settings the chances
	 * @return the chance, 0 to 1, that the leader says yes to a player who meets the rules
	 */
	public static double playerJoinChance(boolean fillsMissingRole, int leaderSociability, Settings settings)
	{
		final double percent = settings.playerBaseChance() + (fillsMissingRole ? settings.playerRoleBonus() : 0.0) + ((settings.playerSociabilitySwing() * (leaderSociability - 50)) / 50.0);
		return Math.max(0.0, Math.min(1.0, percent / 100.0));
	}

	/** Tithes and items on their way to the clans' warehouses, by clan id: added as members earn, drained at every snapshot. */
	public static final class Pending
	{
		private final Map<Integer, Long> _adena = new java.util.concurrent.ConcurrentHashMap<>();

		public void add(int clanId, long adena)
		{
			if (adena > 0L)
			{
				_adena.merge(clanId, adena, Long::sum);
			}
		}

		/** @return the adena waiting for one clan */
		public long waiting(int clanId)
		{
			return _adena.getOrDefault(clanId, 0L);
		}

		/** @return what waited, by clan id; the ledger is empty after */
		public Map<Integer, Long> drain()
		{
			final Map<Integer, Long> taken = new java.util.HashMap<>();
			for (Integer clanId : new ArrayList<>(_adena.keySet()))
			{
				final Long amount = _adena.remove(clanId);
				if ((amount != null) && (amount > 0L))
				{
					taken.put(clanId, amount);
				}
			}
			return taken;
		}
	}

	/** What the book keeps for a clan. */
	public record Entry(int clanId, Roll roll, String crest)
	{
	}

	/** The first field of a book line that holds a player's wait before asking a clan again (a clan line starts with its id). */
	static final String REFUSAL = "refusal";
	static final String MEMBER = "member";

	/** The rolls and crest set of every clan the director made, by clan id, and the players' waits to ask again; kept in a side file next to the snapshot. */
	public static final class Book
	{
		private final Map<Integer, Entry> _entries = new LinkedHashMap<>();
		private final Map<Long, Long> _refusals = new java.util.HashMap<>(); // (player id, clan id) -> when that player may ask that clan again
		private final Map<Long, Long> _since = new java.util.HashMap<>(); // (player id, clan id) -> since when that real player is in that living clan
		private final ClanGoals.Ledger _ledger = new ClanGoals.Ledger(); // the clans' goals and logs (Phase 3)
		private boolean _dirty;

		/** @return the clans' goals and logs, saved with the book */
		public ClanGoals.Ledger ledger()
		{
			return _ledger;
		}

		/**
		 * Remembers that a clan's leader said no to a player, so the player waits before asking that clan again.
		 * @param playerId the player's object id
		 * @param clanId the clan
		 * @param until when the player may ask again
		 */
		public synchronized void refuse(int playerId, int clanId, long until)
		{
			_refusals.put(refusalKey(playerId, clanId), until);
			_dirty = true;
		}

		/** @return when the player may ask the clan again (0 when it may now or never asked) */
		public synchronized long refusedUntil(int playerId, int clanId, long now)
		{
			final Long until = _refusals.get(refusalKey(playerId, clanId));
			return ((until == null) || (until <= now)) ? 0L : until;
		}

		/**
		 * Since when a real player is in a living clan. The first time the book sees it there, it starts counting from now.
		 * @param playerId the player's object id
		 * @param clanId the clan
		 * @param now the time
		 * @return since when it is in that clan
		 */
		public synchronized long memberSince(int playerId, int clanId, long now)
		{
			final Long since = _since.get(refusalKey(playerId, clanId));
			if (since != null)
			{
				return since;
			}
			_since.put(refusalKey(playerId, clanId), now);
			_dirty = true;
			return now;
		}

		/**
		 * Forgets the players no longer in a living clan, so a player who comes back counts from its return.
		 * @param still the (player id, clan id) keys from {@link #memberKey} of the players still in their clan
		 */
		public synchronized void keepMembers(Set<Long> still)
		{
			_dirty |= _since.keySet().retainAll(still);
		}

		public static long memberKey(int playerId, int clanId)
		{
			return refusalKey(playerId, clanId);
		}

		private static long refusalKey(int playerId, int clanId)
		{
			return (((long) playerId) << 32) | (clanId & 0xFFFFFFFFL);
		}

		public synchronized void put(Entry entry)
		{
			_entries.put(entry.clanId(), entry);
			_dirty = true;
		}

		public synchronized void remove(int clanId)
		{
			_dirty |= _entries.remove(clanId) != null;
			_ledger.remove(clanId);
		}

		public synchronized Entry get(int clanId)
		{
			return _entries.get(clanId);
		}

		/** @return a snapshot of the entries: the game thread records hot foundings while the clan pass reads */
		public synchronized java.util.Collection<Entry> entries()
		{
			return List.copyOf(_entries.values());
		}

		public synchronized Set<String> crests()
		{
			final Set<String> result = new HashSet<>();
			for (Entry entry : _entries.values())
			{
				result.add(entry.crest());
			}
			return result;
		}

		public synchronized boolean dirty()
		{
			return _dirty || _ledger.dirty();
		}

		/** Marks the book saved. Call it only after the text from {@link #encode} is safely on disk, holding the book's lock across both. */
		public synchronized void saved()
		{
			_dirty = false;
			_ledger.saved();
		}

		/** @return the book as text; it stays dirty until {@link #saved} */
		public synchronized String encode()
		{
			final StringBuilder text = new StringBuilder();
			for (Entry e : _entries.values())
			{
				text.append(e.clanId()).append('|').append(e.roll().size()).append('|').append(e.roll().ambition()).append('|').append(e.roll().tithe()).append('|').append(e.roll().stance().name()).append('|').append(e.crest()).append('\n');
			}
			final long now = System.currentTimeMillis();
			for (Map.Entry<Long, Long> refusal : _refusals.entrySet())
			{
				if (refusal.getValue() > now) // a wait that is over is not kept
				{
					text.append(REFUSAL).append('|').append((int) (refusal.getKey() >>> 32)).append('|').append((int) (long) refusal.getKey()).append('|').append(refusal.getValue()).append('\n');
				}
			}
			for (Map.Entry<Long, Long> since : _since.entrySet())
			{
				text.append(MEMBER).append('|').append((int) (since.getKey() >>> 32)).append('|').append((int) (long) since.getKey()).append('|').append(since.getValue()).append('\n');
			}
			_ledger.encode(text);
			return text.toString();
		}

		/** Reads what {@link #encode} wrote; a line it cannot read is skipped. */
		public synchronized void decode(String text)
		{
			_entries.clear();
			_refusals.clear();
			_since.clear();
			_ledger.clear();
			for (String line : text.split("\n"))
			{
				final String[] part = line.trim().split("\\|", -1);
				try
				{
					if (_ledger.decode(part))
					{
						continue; // a goal or a clan log line
					}
					if ((part.length == 4) && REFUSAL.equals(part[0]))
					{
						_refusals.put(refusalKey(Integer.parseInt(part[1]), Integer.parseInt(part[2])), Long.parseLong(part[3]));
					}
					else if ((part.length == 4) && MEMBER.equals(part[0]))
					{
						_since.put(refusalKey(Integer.parseInt(part[1]), Integer.parseInt(part[2])), Long.parseLong(part[3]));
					}
					else if (part.length == 6)
					{
						final int clanId = Integer.parseInt(part[0]);
						_entries.put(clanId, new Entry(clanId, new Roll(Integer.parseInt(part[1]), Integer.parseInt(part[2]), Double.parseDouble(part[3]), Stance.valueOf(part[4])), part[5]));
					}
				}
				catch (RuntimeException e)
				{
					// skipped: a damaged line costs that clan its rolls, never the rest
				}
			}
			_dirty = false;
			_ledger.saved();
		}
	}
}
