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
	/** The mean wait, in game hours, before a missing clan is founded once a bot may found it (user, 2026-12-21: clans appear at random, not all at once; clans.ini FoundingMeanHours, 0 for at once). */
	public static final double FOUNDING_MEAN_HOURS = 12.0;
	/** The mean wait, in game hours, between two bots joining one living clan (user, 2026-12-21: clans fill over time, not in one pass; clans.ini ClanJoinMeanHours, 0 for no wait). */
	public static final double JOIN_MEAN_HOURS = 2.0;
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

	/**
	 * Each missing clan is founded on a pass with this chance, so the wait for one is random with the mean set (an exponential wait: a
	 * world with all its clans missing sees the first one soon and the last one much later). Nothing is kept between passes.
	 * @param passMs the time between clan passes
	 * @param meanMs the mean wait for a missing clan, 0 or less to found it on the next pass
	 * @return the chance, 0 to 1, that a missing clan is founded this pass
	 */
	public static double foundingChance(long passMs, long meanMs)
	{
		if (meanMs <= 0L)
		{
			return 1.0;
		}
		return 1.0 - Math.exp(-Math.max(0L, passMs) / (double) meanMs);
	}

	/**
	 * @param wanted the clans still missing
	 * @param chance each one's chance to be founded this pass ({@link #foundingChance})
	 * @param roll a random number from 0 (inclusive) to 1 (exclusive) for each missing clan
	 * @return how many clans are founded this pass, 0 to {@code wanted}
	 */
	public static int foundingsNow(int wanted, double chance, java.util.function.DoubleSupplier roll)
	{
		int found = 0;
		for (int i = 0; i < wanted; i++)
		{
			if (roll.getAsDouble() < chance)
			{
				found++;
			}
		}
		return found;
	}

	/**
	 * How many bots one clan takes in this pass: a random count with a mean of one per {@code meanMs} (a Poisson count), so members come
	 * one by one at random times instead of all in the pass the clan has room. Nothing is kept between passes.
	 * @param passMs the time between clan passes
	 * @param meanMs the mean wait between two joins, 0 or less for no limit
	 * @param room the places the clan has
	 * @param roll a random number from 0 (inclusive) to 1 (exclusive)
	 * @return the bots it takes this pass, 0 to {@code room}
	 */
	public static int intake(long passMs, long meanMs, int room, java.util.function.DoubleSupplier roll)
	{
		if (room <= 0)
		{
			return 0;
		}
		if (meanMs <= 0L)
		{
			return room;
		}
		final double limit = Math.exp(-Math.max(0L, passMs) / (double) meanMs);
		int count = 0;
		double product = roll.getAsDouble();
		while ((product >= limit) && (count < room))
		{
			count++;
			product *= roll.getAsDouble();
		}
		return count;
	}

	/** The items the server takes for clan levels 3, 4 and 5 (Clan.java:2584, 2599, 2614): Blood Mark, Alliance Manifesto, Seal of Aspiration. */
	public static final int[] CLAN_ITEMS = {1419, 3874, 3870};
	/** The items the server takes for clan skills (pledgeSkillTree.xml): the A-grade raid trophies the pledge skills list. 8175 (Cradle of Creation) has no source on this server, so Clan Luck (390) is never learnable. */
	public static final int[] SKILL_ITEMS = {8160, 8163, 8166, 8169, 8172, 8175, 8176};
	/** @param itemId an item id
	 * @return whether it is an item a clan skill takes: raid loot that must reach the bag and the clan warehouse, never the trader */
	public static boolean isSkillItem(int itemId)
	{
		return java.util.Arrays.stream(SKILL_ITEMS).anyMatch(id -> id == itemId);
	}
	/** What a bot in a clan keeps from selling and hands to the clan warehouse: the level-up items and the skill items. */
	public static final int[] HANDED_IN = java.util.stream.IntStream.concat(java.util.Arrays.stream(CLAN_ITEMS), java.util.Arrays.stream(SKILL_ITEMS)).toArray();
	/**
	 * MANUAL (for the user to confirm): the tithe a bot pays a real player's clan. The server has no clan tax or tithe of its own
	 * (checked: only castle taxes), and a player's clan rolls nothing, so it is the middle band of the rolled ones (3 to 5 percent).
	 */
	public static final double PLAYER_CLAN_TITHE = 4.0;
	/** The most a server owner may set PlayerClanTithePercent to (FPC-610, was 10). */
	public static final double PLAYER_CLAN_TITHE_MAX = 50.0;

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

	/** @return the smallest size of {@link #SIZES} that is at least {@code size} and holds the members the ambition's clan level needs; the members themselves when no size is that large (level 8 needs 120) */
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
		return need;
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

	/** The server's pledge types (Clan.java:102-114): the main pledge, the academy, the two royal guards and the four orders of knights. */
	public static final int MAIN = 0;
	public static final int ACADEMY = -1;
	static final int[] ROYAL_GUARDS = {100, 200};
	static final int[] KNIGHT_ORDERS = {1001, 1002, 2001, 2002};
	/** The clan level each kind needs (VillageMaster.java:173 academy 5, :191 royal guard 6, :200 order of knights 7). */
	public static final int ACADEMY_CLAN_LEVEL = 5;
	public static final int ROYAL_CLAN_LEVEL = 6;
	public static final int KNIGHT_CLAN_LEVEL = 7;
	/** The academy takes characters of this level or below that have not made their 2nd class change (Clan.java:2274). */
	public static final int ACADEMY_MAX_LEVEL = 40;
	/** An academy member's power grade (RequestAnswerJoinPledge.java:88). */
	public static final int ACADEMY_GRADE = 9;
	/** The graduation gift, the academy circlet (Player.java:2416). */
	public static final int ACADEMY_CIRCLET = 8181;

	/**
	 * @param level the character's level
	 * @param classTier its class changes made (ClassPath.tier; -1 unknown)
	 * @return whether the server lets it join an academy: level 40 or below and no 2nd class change yet (Clan.java:2274)
	 */
	public static boolean mayJoinAcademy(int level, int classTier)
	{
		return (level <= ACADEMY_MAX_LEVEL) && (classTier >= 0) && (classTier < 2);
	}

	/**
	 * @param lvlJoinedAcademy the level it joined the academy at (0: the server gives no graduation)
	 * @param classTier its class changes made
	 * @return whether it graduates: its 2nd class change is made (Player.setPlayerClass, Player.java:2390, THIRD_CLASS_GROUP = the 2nd class)
	 */
	public static boolean graduates(int lvlJoinedAcademy, int classTier)
	{
		return (lvlJoinedAcademy != 0) && (classTier >= 2);
	}

	/**
	 * The clan's reputation for a graduate (Player.setPlayerClass, as old L2J): the most for one that joined at level 16 or below, the least from level 39, and 10 less
	 * for each level between.
	 * @param lvlJoinedAcademy the level it joined the academy at
	 * @param min CompleteAcademyMinPoints
	 * @param max CompleteAcademyMaxPoints
	 * @return the reputation the clan gets
	 */
	public static int graduationReputation(int lvlJoinedAcademy, int min, int max)
	{
		if (lvlJoinedAcademy <= 16)
		{
			return max;
		}
		if (lvlJoinedAcademy >= 39)
		{
			return min;
		}
		return max - ((lvlJoinedAcademy - 16) * 10);
	}

	/** A pledge skill a clan could learn now: the next level of one it has, or level 1 (SkillTreeData.getAvailablePledgeSkills), with the server's cost. */
	public record SkillOption(int skillId, int level, int cost, boolean itemHeld)
	{
	}

	/**
	 * The members' roles a clan skill helps, read from its effect in skills/00300-00399.xml (370-391). Empty: it helps every member (HP, CP, regeneration,
	 * resistances, march, luck, Imperium).
	 * @param skillId the pledge skill
	 * @return the roles it helps
	 */
	public static Set<ClanRole> skillRoles(int skillId)
	{
		switch (skillId)
		{
			case 376: // Might (P.Atk)
			case 380: // Guidance (accuracy)
			case 381: // Agility (evasion)
			{
				return Set.of(ClanRole.DAMAGE, ClanRole.SPOILER);
			}
			case 378: // Empowerment (M.Atk)
			{
				return Set.of(ClanRole.DAMAGE);
			}
			case 377: // Aegis (P.Def)
			case 379: // Magic Protection (M.Def)
			case 382: // Withstand-Attack (shield rate)
			case 383: // Shield Boost (shield defence)
			{
				return Set.of(ClanRole.TANK);
			}
			case 372: // Essence (max MP)
			case 375: // Clarity (MP regeneration)
			{
				return Set.of(ClanRole.HEALER, ClanRole.BUFFER);
			}
			default:
			{
				return Set.of();
			}
		}
	}

	/**
	 * The reputation a clan keeps for its other needs: the next clan level's cost while it is below its ambition (levels 6 to 8, Clan.levelUpClan) plus
	 * the royal guard or order of knights it still wants to make (nextSubUnit).
	 * @param level the clan's level
	 * @param ambition the level it aims for
	 * @param levelCosts the reputation each level costs from level 5 up
	 * @param unitCost the reputation of the paid sub-unit it wants next, 0 for none
	 * @return the reserve
	 */
	public static int skillReserve(int level, int ambition, int[] levelCosts, int unitCost)
	{
		final int step = level - 5;
		return (((level < ambition) && (step >= 0) && (step < levelCosts.length)) ? levelCosts[step] : 0) + unitCost;
	}

	/**
	 * The pledge skill a clan learns next: among those it can pay (reputation left above the reserve, and the items the server takes), the cheapest that
	 * helps a role among its members; when none does, the cheapest that helps everyone. Ties go to the lower skill id and level.
	 * @param options what it can learn now
	 * @param roles the roles of its members
	 * @param reputation its reputation score
	 * @param reserve what it keeps ({@link #skillReserve})
	 * @return the skill, or null when it learns none now
	 */
	public static SkillOption pickSkill(List<SkillOption> options, Set<ClanRole> roles, int reputation, int reserve)
	{
		SkillOption best = null;
		boolean bestHelps = false;
		for (SkillOption option : options)
		{
			if (!option.itemHeld() || ((reputation - option.cost()) < reserve))
			{
				continue;
			}
			final Set<ClanRole> helps = skillRoles(option.skillId());
			final boolean forRoles = helps.stream().anyMatch(roles::contains);
			if (!helps.isEmpty() && !forRoles)
			{
				continue; // helps roles this clan does not have
			}
			if ((best == null) || (forRoles && !bestHelps) || ((forRoles == bestHelps) && (Comparator.comparingInt(SkillOption::cost).thenComparingInt(SkillOption::skillId).thenComparingInt(SkillOption::level).compare(option, best) < 0)))
			{
				best = option;
				bestHelps = forRoles;
			}
		}
		return best;
	}

	/**
	 * The next sub-unit a clan's leader makes, when the units it has cannot hold the members the clan aims for: the academy first (it costs no reputation,
	 * Clan.java:1905), then a royal guard and then an order of knights, each at its clan level and reputation cost (Clan.java:1905, 1923-1933), in the server's
	 * order of free unit numbers (Clan.getAvailablePledgeTypes). A paid unit is not made while the clan saves its reputation for its next level: below its
	 * ambition, when the pledges it has can already hold the members that level needs (room is not what holds it back).
	 * @param clanLevel the clan's level
	 * @param ambition the level it aims for
	 * @param reputation its reputation score
	 * @param target the members it aims for
	 * @param capacity what its main pledge and its units hold together (Clan.getMaxNrOfMembers of each)
	 * @param existing the pledge types of the units it has
	 * @param royalCost CreateRoyalGuardCost
	 * @param knightCost CreateKnightUnitCost
	 * @param requirements the members clan levels 6, 7 and 8 need (ClanLevel6Requirement ...)
	 * @return the pledge type to make, or {@link #MAIN} for none
	 */
	public static int nextSubUnit(int clanLevel, int ambition, int reputation, int target, int capacity, Set<Integer> existing, int royalCost, int knightCost, int[] requirements)
	{
		if (capacity >= target)
		{
			return MAIN;
		}
		if ((clanLevel >= ACADEMY_CLAN_LEVEL) && !existing.contains(ACADEMY))
		{
			return ACADEMY;
		}
		final int step = clanLevel - 5;
		if ((clanLevel < ambition) && (step >= 0) && (step < requirements.length) && (capacity >= requirements[step]))
		{
			return MAIN; // the pledges hold the next level's members: the reputation goes to that level first
		}
		if ((clanLevel >= ROYAL_CLAN_LEVEL) && (reputation >= royalCost))
		{
			for (int type : ROYAL_GUARDS)
			{
				if (!existing.contains(type))
				{
					return type;
				}
			}
		}
		if ((clanLevel >= KNIGHT_CLAN_LEVEL) && (reputation >= knightCost))
		{
			for (int type : KNIGHT_ORDERS)
			{
				if (!existing.contains(type))
				{
					return type;
				}
			}
		}
		return MAIN;
	}

	/**
	 * @param target the members the clan aims for
	 * @param members the members it has, every pledge counted
	 * @param cap what one of its pledges holds at its level (Clan.getMaxNrOfMembers of the pledge type)
	 * @param inUnit the members that pledge has
	 * @return how many more that pledge may take: up to its cap, and the clan all together up to its aim
	 */
	public static int unitRoom(int target, int members, int cap, int inUnit)
	{
		return Math.max(0, Math.min(target - members, cap - inUnit));
	}

	/** What the server takes for a level-up: SP and adena from the leader, and one item (0 for none), Clan.levelUpClan, Clan.java:2557-2608. */
	public record Cost(long sp, long adena, int item)
	{
	}

	/**
	 * @param level the clan's level
	 * @return the server's cost to go up from it, or null when a level up needs clan reputation and members instead (level 5 and up: {@link #reputationCost})
	 */
	public static Cost levelCost(int level)
	{
		switch (level)
		{
			case 0:
			{
				return new Cost(30_000L, 650_000L, 0);
			}
			case 1:
			{
				return new Cost(150_000L, 2_500_000L, 0);
			}
			case 2:
			{
				return new Cost(500_000L, 0L, 1419); // Blood Mark
			}
			case 3:
			{
				return new Cost(1_400_000L, 0L, 3874); // Alliance Manifesto
			}
			case 4:
			{
				return new Cost(3_500_000L, 0L, 3870); // Seal of Aspiration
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
	 * The server's rule for clan levels 6 to 8 (Clan.levelUpClan, Clan.java:2637-2675): the level's reputation cost is taken from the clan's reputation, and the
	 * clan needs that many members ({@code _members.size()}, every pledge counted).
	 * @param level the clan's level
	 * @param ambition the level it aims for
	 * @param reputation the clan's reputation score
	 * @param members its members
	 * @param costs the reputation each level costs from level 5 up (ClanLevel6Cost, ClanLevel7Cost, ClanLevel8Cost)
	 * @param requirements the members each needs (ClanLevel6Requirement ...)
	 * @return the reputation the level-up takes, or -1 when it is not a reputation level, the clan is at its ambition, or it falls short
	 */
	public static int reputationCost(int level, int ambition, int reputation, int members, int[] costs, int[] requirements)
	{
		final int step = level - 5;
		if ((step < 0) || (step >= costs.length) || (level >= ambition) || (reputation < costs[step]) || (members < requirements[step]))
		{
			return -1;
		}
		return costs[step];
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
	public static final Settings DEFAULTS = new Settings(50, 30, 20, 20, 80, 40, 30, 15, 15, 20, 5.0, 0.5, true, 86_400_000L, 10, 7.0, 40, 30, 30, 1, 60, 20, 20, 3_600_000L, 60, PLAYER_CLAN_TITHE, 20, 3.0, 60, CLAN_COUNT, BOTS_PER_CLAN);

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
		/**
		 * One member's tithe waiting for its clan's warehouse.
		 * @param botId the member's id (0 when nobody is named)
		 * @param botName the member's name ("" when nobody is named)
		 * @param adena the adena it paid
		 */
		public record Share(long botId, String botName, long adena)
		{
		}

		/** The members' shares, in the order they were paid, by clan id; the same member's tithes add up in its first share. */
		private final Map<Integer, LinkedHashMap<Long, Share>> _shares = new java.util.HashMap<>();

		public void add(int clanId, long adena)
		{
			add(clanId, 0L, "", adena);
		}

		/**
		 * @param clanId the clan
		 * @param botId the member that paid
		 * @param botName its name
		 * @param adena what it paid
		 */
		public synchronized void add(int clanId, long botId, String botName, long adena)
		{
			if (adena > 0L)
			{
				_shares.computeIfAbsent(clanId, k -> new LinkedHashMap<>()).merge(botId, new Share(botId, (botName == null) ? "" : botName, adena), (old, more) -> new Share(old.botId(), old.botName(), old.adena() + more.adena()));
			}
		}

		/** @return the adena waiting for one clan */
		public synchronized long waiting(int clanId)
		{
			final LinkedHashMap<Long, Share> shares = _shares.get(clanId);
			return (shares == null) ? 0L : shares.values().stream().mapToLong(Share::adena).sum();
		}

		/** @return what waited, by clan id; the ledger is empty after */
		public Map<Integer, Long> drain()
		{
			final Map<Integer, Long> taken = new java.util.HashMap<>();
			for (Map.Entry<Integer, List<Share>> clan : drainShares().entrySet())
			{
				taken.put(clan.getKey(), clan.getValue().stream().mapToLong(Share::adena).sum());
			}
			return taken;
		}

		/** @return each clan's waiting shares, in the order they were paid; the ledger is empty after */
		public synchronized Map<Integer, List<Share>> drainShares()
		{
			final Map<Integer, List<Share>> taken = new java.util.HashMap<>();
			for (Map.Entry<Integer, LinkedHashMap<Long, Share>> clan : _shares.entrySet())
			{
				if (!clan.getValue().isEmpty())
				{
					taken.put(clan.getKey(), new ArrayList<>(clan.getValue().values()));
				}
			}
			_shares.clear();
			return taken;
		}

		/**
		 * Splits what a warehouse took from a clan's shares: the oldest shares are paid in first, and a share the deposit only partly covered is split.
		 * @param shares the clan's shares, oldest first
		 * @param credited the adena the warehouse took
		 * @param left gets the shares (or the parts of them) still to pay in
		 * @return the shares (or the parts of them) the deposit paid in
		 */
		public static List<Share> credit(List<Share> shares, long credited, List<Share> left)
		{
			final List<Share> paid = new ArrayList<>();
			long rest = Math.max(0L, credited);
			for (Share share : shares)
			{
				final long now = Math.min(rest, share.adena());
				rest -= now;
				if (now > 0L)
				{
					paid.add(new Share(share.botId(), share.botName(), now));
				}
				if (share.adena() > now)
				{
					left.add(new Share(share.botId(), share.botName(), share.adena() - now));
				}
			}
			return paid;
		}
	}

	/** What the book keeps for a clan. */
	public record Entry(int clanId, Roll roll, String crest)
	{
	}

	/** The first field of a book line that holds a player's wait before asking a clan again (a clan line starts with its id). */
	static final String REFUSAL = "refusal";
	static final String MEMBER = "member";
	/** The first field of a book line that holds the crest set of an alliance a living clan leads. */
	static final String ALLY_CREST = "allycrest";

	/** The rolls and crest set of every clan the director made, by clan id, and the players' waits to ask again; kept in a side file next to the snapshot. */
	public static final class Book
	{
		private final Map<Integer, Entry> _entries = new LinkedHashMap<>();
		private final Map<Long, Long> _refusals = new java.util.HashMap<>(); // (player id, clan id) -> when that player may ask that clan again
		private final Map<Long, Long> _since = new java.util.HashMap<>(); // (player id, clan id) -> since when that real player is in that living clan
		private final Map<Integer, String> _allyCrests = new LinkedHashMap<>(); // alliance id (its leading clan) -> the ally-* crest set it wears
		private final ClanGoals.Ledger _ledger = new ClanGoals.Ledger(); // the clans' goals and logs (Phase 3)
		private final ClanGrudges _grudges = new ClanGrudges(); // grudges, deeds, lies and chosen wars (Phase 6)
		private boolean _dirty;

		/** @return the clans' grudges, saved with the book */
		public ClanGrudges grudges()
		{
			return _grudges;
		}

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

		/** @return the crest set of the alliance a living clan leads, or null when it has none yet */
		public synchronized String allyCrest(int allyId)
		{
			return _allyCrests.get(allyId);
		}

		/** Keeps the crest set an alliance wears, so it gets the same crest after a restart. */
		public synchronized void allyCrest(int allyId, String crestSet)
		{
			_allyCrests.put(allyId, crestSet);
			_dirty = true;
		}

		/** @return the crest sets the alliances already wear */
		public synchronized Set<String> allyCrestSets()
		{
			return new HashSet<>(_allyCrests.values());
		}

		/**
		 * Forgets the crest sets of the alliances that ended, so another alliance can take them.
		 * @param still the ids of the alliances a living clan still leads
		 */
		public synchronized void keepAllyCrests(Set<Integer> still)
		{
			_dirty |= _allyCrests.keySet().retainAll(still);
		}

		public synchronized void put(Entry entry)
		{
			_entries.put(entry.clanId(), entry);
			_dirty = true;
		}

		public synchronized void remove(int clanId)
		{
			_dirty |= _entries.remove(clanId) != null;
			_dirty |= _allyCrests.remove(clanId) != null; // an alliance's id is its leading clan's id
			_ledger.remove(clanId);
			_grudges.remove(clanId);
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
			return _dirty || _ledger.dirty() || _grudges.dirty();
		}

		/** Marks the book saved. Call it only after the text from {@link #encode} is safely on disk, holding the book's lock across both. */
		public synchronized void saved()
		{
			_dirty = false;
			_ledger.saved();
			_grudges.saved();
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
			for (Map.Entry<Integer, String> ally : _allyCrests.entrySet())
			{
				text.append(ALLY_CREST).append('|').append(ally.getKey()).append('|').append(ally.getValue()).append('\n');
			}
			_ledger.encode(text);
			_grudges.encode(text, ClanGrudges.settings(), id ->
			{
				final Entry entry = _entries.get(id);
				return (entry == null) ? null : entry.roll().stance();
			}, LivingClock.now()); // grudges, wars and peace are on the living clock; the refusals above are real players' real time
			return text.toString();
		}

		/** Reads what {@link #encode} wrote; a line it cannot read is skipped. */
		public synchronized void decode(String text)
		{
			_entries.clear();
			_refusals.clear();
			_since.clear();
			_allyCrests.clear();
			_ledger.clear();
			_grudges.clear();
			for (String line : text.split("\n"))
			{
				final String[] part = line.trim().split("\\|", -1);
				try
				{
					if (_ledger.decode(part) || _grudges.decode(part))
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
					else if ((part.length == 3) && ALLY_CREST.equals(part[0]) && !part[2].isEmpty())
					{
						_allyCrests.put(Integer.parseInt(part[1]), part[2]);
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
			_grudges.saved();
		}
	}

	/**
	 * The living clan that sieges a castle several living clans registered for (a contested siege, MVP): the best paper chance at registration, then the most members, then the lowest id.
	 * @param chance each clan's paper chance
	 * @param members each clan's members
	 * @return the clan id, or 0 for none
	 */
	public static int strongest(Map<Integer, Double> chance, Map<Integer, Integer> members)
	{
		int best = 0;
		for (Map.Entry<Integer, Double> e : chance.entrySet())
		{
			final int id = e.getKey();
			if (best == 0)
			{
				best = id;
				continue;
			}
			final int byChance = Double.compare(e.getValue(), chance.get(best));
			final int bySize = Integer.compare(members.getOrDefault(id, 0), members.getOrDefault(best, 0));
			if ((byChance > 0) || ((byChance == 0) && ((bySize > 0) || ((bySize == 0) && (id < best)))))
			{
				best = id;
			}
		}
		return best;
	}

	/**
	 * A castle's siege profile (siege_waves.tsv, tools/combat_sim/SiegeWaves.java): the artifact the clan goes for, and what it meets on the way, wave by wave.
	 * @param x the artifact
	 * @param y the artifact
	 * @param z the artifact
	 * @param waves the waves, first met first
	 */
	public record SiegeProfile(int x, int y, int z, List<SiegeWave> waves)
	{
	}

	/**
	 * One wave of a siege: guards (npc id to count), or a gate to break.
	 * @param guards the guards, empty for a gate
	 * @param door the gate's door id, 0 for guards
	 * @param doorHp its HP
	 * @param doorPDef its P.Def
	 * @param doorMDef its M.Def
	 * @param walk the way from where the clan's way in starts (its flag) to where the wave is met, along the route (0 when the file has no walk column)
	 * @param hitting of the guards, how many of each kind can land plain hits on the attackers (npc id to count): a guard SiegeGuards.onSpawn roots (not
	 *            SWORD or POLE) reaches only the route within its attack range; every guard when the file has no in_reach column
	 * @param casting of the guards, how many of each kind cast each of its skills at the attackers out of melee, every cast cycle (npc id to skill id to
	 *            count; a rooted guard out of its hit range only when the route passes within the skill's cast range); a kind not in it (the file has no
	 *            skill_reach column): every guard casts every skill
	 * @param meleeCasting of the guards, how many of each kind cast each of its skills in melee, at SiegeGuardAI's in-melee chance (npc id to skill id to
	 *            count; none when the file has no skill_melee column)
	 */
	public record SiegeWave(Map<Integer, Integer> guards, int door, double doorHp, double doorPDef, double doorMDef, double walk, Map<Integer, Integer> hitting, Map<Integer, Map<Integer, Integer>> casting, Map<Integer, Map<Integer, Integer>> meleeCasting)
	{
		/** No guard casts in melee (no skill_melee column). */
		public SiegeWave(Map<Integer, Integer> guards, int door, double doorHp, double doorPDef, double doorMDef, double walk, Map<Integer, Integer> hitting, Map<Integer, Map<Integer, Integer>> casting)
		{
			this(guards, door, doorHp, doorPDef, doorMDef, walk, hitting, casting, Map.of());
		}

		/** Every guard casts every skill (no skill_reach column). */
		public SiegeWave(Map<Integer, Integer> guards, int door, double doorHp, double doorPDef, double doorMDef, double walk, Map<Integer, Integer> hitting)
		{
			this(guards, door, doorHp, doorPDef, doorMDef, walk, hitting, Map.of());
		}

		/** Every guard lands its plain hits. */
		public SiegeWave(Map<Integer, Integer> guards, int door, double doorHp, double doorPDef, double doorMDef, double walk)
		{
			this(guards, door, doorHp, doorPDef, doorMDef, walk, guards);
		}

		/** A wave with no walk known. */
		public SiegeWave(Map<Integer, Integer> guards, int door, double doorHp, double doorPDef, double doorMDef)
		{
			this(guards, door, doorHp, doorPDef, doorMDef, 0.0);
		}

		/** @return how many guards of this kind land plain hits */
		public int hittingOf(int npcId)
		{
			return hitting.getOrDefault(npcId, 0);
		}

		/** @return how many guards of this kind can cast this skill at the attackers (every guard of the kind when the file did not say) */
		public int castingOf(int npcId, int skillId)
		{
			final Map<Integer, Integer> skills = casting.get(npcId);
			return (skills == null) ? guards.getOrDefault(npcId, 0) : skills.getOrDefault(skillId, 0);
		}

		/** @return how many guards of this kind cast this skill in melee (none when the file did not say) */
		public int meleeCastingOf(int npcId, int skillId)
		{
			return meleeCasting.getOrDefault(npcId, Map.of()).getOrDefault(skillId, 0);
		}
	}

	/**
	 * Reads siege_waves.tsv (castle_id, castle, artifact_x, artifact_y, artifact_z, wave, npc_id, count, door_hp, door_pdef, door_mdef, walk, flag_x, flag_y,
	 * flag_z, flag_out, in_reach, skill_reach, skill_melee; a header line first): a row with a door HP is a gate; in_reach is how many of the row's guards land
	 * plain hits (all of them when the column is missing); skill_reach how many cast each skill out of melee (skill:count comma separated, "-" none; every
	 * guard every skill when the column is missing); skill_melee how many cast each skill in melee (none when the column is missing). Lines that cannot be read
	 * are skipped.
	 * @param lines the file's lines
	 * @return the profile of each castle, by castle id
	 */
	public static Map<Integer, SiegeProfile> siegeProfiles(List<String> lines)
	{
		final Map<Integer, int[]> artifacts = new LinkedHashMap<>();
		final Map<Integer, java.util.TreeMap<Integer, SiegeWave>> waves = new LinkedHashMap<>();
		for (String line : lines)
		{
			final String[] f = line.split("\t");
			try
			{
				final int castle = Integer.parseInt(f[0]);
				final int wave = Integer.parseInt(f[5]);
				final int id = Integer.parseInt(f[6]);
				final double hp = (f.length > 8) ? Double.parseDouble(f[8]) : 0.0;
				final double walk = (f.length > 11) ? Double.parseDouble(f[11]) : 0.0;
				final int count = (f.length > 7) ? Integer.parseInt(f[7]) : 0;
				final int inReach = (f.length > 16) ? Math.min(count, Integer.parseInt(f[16])) : count;
				final Map<Integer, Integer> casting = (f.length > 17) ? skillCounts(f[17], count) : null; // null: the column is missing
				final Map<Integer, Integer> melee = (f.length > 18) ? skillCounts(f[18], count) : Map.of();
				artifacts.putIfAbsent(castle, new int[] { Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4]) });
				final java.util.TreeMap<Integer, SiegeWave> castleWaves = waves.computeIfAbsent(castle, c -> new java.util.TreeMap<>());
				if (hp > 0.0)
				{
					castleWaves.put(wave, new SiegeWave(Map.of(), id, hp, Double.parseDouble(f[9]), Double.parseDouble(f[10]), walk));
				}
				else
				{
					final SiegeWave step = castleWaves.computeIfAbsent(wave, w -> new SiegeWave(new LinkedHashMap<>(), 0, 0, 0, 0, walk, new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>()));
					step.guards().merge(id, count, Integer::sum);
					step.hitting().merge(id, inReach, Integer::sum);
					if (casting != null)
					{
						final Map<Integer, Integer> kind = step.casting().computeIfAbsent(id, k -> new LinkedHashMap<>());
						casting.forEach((skill, n) -> kind.merge(skill, n, Integer::sum));
					}
					if (!melee.isEmpty())
					{
						final Map<Integer, Integer> kind = step.meleeCasting().computeIfAbsent(id, k -> new LinkedHashMap<>());
						melee.forEach((skill, n) -> kind.merge(skill, n, Integer::sum));
					}
				}
			}
			catch (RuntimeException e)
			{
				// the header, or a broken line
			}
		}
		final Map<Integer, SiegeProfile> out = new LinkedHashMap<>();
		for (Map.Entry<Integer, int[]> e : artifacts.entrySet())
		{
			final int[] at = e.getValue();
			out.put(e.getKey(), new SiegeProfile(at[0], at[1], at[2], new ArrayList<>(waves.get(e.getKey()).values())));
		}
		return out;
	}

	/** @return a siege_waves.tsv skill column read: skill:count comma separated ("-" none), each count at most the row's guards */
	private static Map<Integer, Integer> skillCounts(String column, int count)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		for (String entry : column.split(","))
		{
			if (!entry.isEmpty() && !entry.equals("-"))
			{
				final String[] kv = entry.split(":");
				out.put(Integer.parseInt(kv[0]), Math.min(count, Integer.parseInt(kv[1])));
			}
		}
		return out;
	}

	/**
	 * A living clan's siege under way, as saved over a restart (LivingSieges): its members stay sieging until it ends.
	 * @param castleId the castle
	 * @param clanId the clan sieging it
	 * @param defenderId the castle's owner when the siege began (0 for the NPCs)
	 * @param endAt when the siege ends for the clan (the sim clock)
	 * @param town where the members go home to
	 * @param x where they stand
	 * @param y where they stand
	 * @param z where they stand
	 * @param castleName the castle's name
	 * @param winChance the paper chance
	 * @param ratio the worst wave's ratio
	 * @param wipes the times the team fell
	 * @param deathChance a member's chance to die on a win
	 * @param buffSeconds the buff rounds
	 * @param killSeconds the fighting on a win
	 * @param lostSeconds the fighting on a loss
	 * @param restSeconds the rests, waits and walks
	 * @param members the attackers' ids
	 * @param defenders the defending clan's members held at the castle
	 * @param exp each attacker's share of the guards' experience: {exp on a win, SP on a win, exp on a loss, SP on a loss} (a loss pays none: {@link #expWaves})
	 * @param defenderFall each held defender's chance to fall when the castle holds (the attackers reached them and lost; the clash rule: 1 - their fight's ratio)
	 * @param tankId the attacker who holds the guards (on cold sim 4.0 the only one who drinks potions, as in a raid: RaidHost.supplies), 0 when not known
	 */
	public record SiegeSave(int castleId, int clanId, int defenderId, long endAt, String town, int x, int y, int z, String castleName, double winChance, double ratio, int wipes, double deathChance, double buffSeconds, double killSeconds, double lostSeconds, double restSeconds, List<Long> members, List<Long> defenders, Map<Long, long[]> exp, double defenderFall, long tankId)
	{
		/** No tank known (a save from before it was kept). */
		public SiegeSave(int castleId, int clanId, int defenderId, long endAt, String town, int x, int y, int z, String castleName, double winChance, double ratio, int wipes, double deathChance, double buffSeconds, double killSeconds, double lostSeconds, double restSeconds, List<Long> members, List<Long> defenders, Map<Long, long[]> exp, double defenderFall)
		{
			this(castleId, clanId, defenderId, endAt, town, x, y, z, castleName, winChance, ratio, wipes, deathChance, buffSeconds, killSeconds, lostSeconds, restSeconds, members, defenders, exp, defenderFall, 0L);
		}

		/** No defender falls (a save from before it was kept, or no defenders). */
		public SiegeSave(int castleId, int clanId, int defenderId, long endAt, String town, int x, int y, int z, String castleName, double winChance, double ratio, int wipes, double deathChance, double buffSeconds, double killSeconds, double lostSeconds, double restSeconds, List<Long> members, List<Long> defenders, Map<Long, long[]> exp)
		{
			this(castleId, clanId, defenderId, endAt, town, x, y, z, castleName, winChance, ratio, wipes, deathChance, buffSeconds, killSeconds, lostSeconds, restSeconds, members, defenders, exp, 0.0);
		}
	}

	/** MANUAL: how much survival weighs against speed in a clash (paper check, 40 against 40: L72 beats L62 about two times in three, L56 loses to L62 about three times in five). */
	public static final double CLASH_SURVIVAL = 4.0;

	/** @return a side's strength in a clash: the share of its team standing after it killed the other side, to {@link #CLASH_SURVIVAL}, per second it took (0 when it cannot) */
	public static double clashStrength(RaidPlanner.Team fight)
	{
		// The share standing is at most the whole side (a tank that outlasts the fight has an infinite ratio in the averaged fight).
		return (fight.winChance() <= 0.0) ? 0.0 : (Math.pow(Math.min(1.0, fight.ratio()), CLASH_SURVIVAL) / Math.max(1.0, fight.killSeconds()));
	}

	/**
	 * A clan's members as foes to fight (a living owner's defenders, or the other clan at the gates): each as the raid host builds it against the siege's
	 * strongest guard (its HP, its defences, its damage a second with its shots), turned into the attack power the averaged fight hits with (damage a second x
	 * that guard's defence / the damage formula's constant: its magic share against the guard's M.Def, struck at the members' M.Def, the rest against its
	 * P.Def), and its HP made worth that guard's P.Def (a sturdier member takes longer to kill), with the attackers' magic worth the foes' M.Def against their
	 * P.Def ({@link RaidPlanner.Boss#magicFactor}). Its buffs raise its numbers as a team's do in {@link RaidPlanner#fight} (the host's measured gains on 4.0,
	 * each from its own party of {@link RaidPlanner#PARTY_SIZE}; else its buffers' multiple), and its healers heal it (the sturdiest first).
	 * @param guardPDef the strongest guard's P.Def (the members' damage was worked out on it)
	 * @param guardMDef its M.Def
	 * @param healerMp the share of its healers' MP left (1 whole)
	 * @param buffs the host's measure (null: the buffers' multiple)
	 * @return the members as a boss (the sturdiest) and the rest as its minions, or null when there are none
	 */
	public static RaidPlanner.Boss asFoes(int clanId, List<RaidPlanner.Member> members, double guardPDef, double guardMDef, RaidPlanner.Params params, double healerMp, RaidPlanner.Buffs buffs)
	{
		if (members.isEmpty())
		{
			return null;
		}
		final double gP = Math.max(1.0, guardPDef);
		final double gM = Math.max(1.0, guardMDef);
		final double multiple = (buffs == null) ? RaidPlanner.damageMultiple(members, params) : 1.0;
		final List<double[]> foes = new ArrayList<>(); // {hp, pDef, mDef, dps, magic share, heal, seat}
		for (int i = 0; i < members.size(); i++)
		{
			final RaidPlanner.Member m = members.get(i);
			RaidPlanner.BuffGain gain = RaidPlanner.BuffGain.NONE;
			if (buffs != null)
			{
				final int start = (i / RaidPlanner.PARTY_SIZE) * RaidPlanner.PARTY_SIZE;
				final RaidPlanner.BuffGain got = buffs.gain(members.subList(start, Math.min(members.size(), start + RaidPlanner.PARTY_SIZE)), m);
				gain = (got == null) ? RaidPlanner.BuffGain.NONE : got;
			}
			foes.add(new double[] { m.hp() * gain.hp(), m.pDef() * gain.pDef(), m.mDef(), m.dps() * multiple * gain.damage(), m.magicShare(), (m.seat() == RaidPlanner.Seat.HEALER) ? m.healPerSecond() : 0.0 });
		}
		foes.sort((a, b) -> Double.compare(b[0] * b[1], a[0] * a[1]));
		final double hitScale = params.hitScale();
		double heal = 0.0;
		double workP = 0.0;
		double workM = 0.0;
		for (double[] f : foes)
		{
			heal += f[5];
			workP += (f[0] * f[1]) / gP;
			workM += (f[0] * Math.max(1.0, f[2])) / gM;
		}
		final double[] lead = foes.get(0);
		final List<RaidPlanner.Strike> rest = new ArrayList<>();
		for (double[] f : foes.subList(1, foes.size()))
		{
			rest.add(new RaidPlanner.Strike((f[3] * (1.0 - f[4]) * gP) / hitScale, 1.0, false, (f[0] * f[1]) / gP, 0.0, 0.0, (f[3] * f[4] * gM) / hitScale));
		}
		if (lead[4] > 0.0)
		{
			rest.add(new RaidPlanner.Strike(0.0, 1.0, false, 0.0, 0.0, 0.0, (lead[3] * lead[4] * gM) / hitScale)); // the lead's spells, on the tank the whole fight
		}
		if (heal > 0.0)
		{
			rest.add(new RaidPlanner.Strike(0.0, 0.0, false, 0.0, 0.0, (heal * lead[1]) / gP)); // the HP they heal, worth the guard's P.Def as their HP
		}
		return new RaidPlanner.Boss(clanId, (lead[0] * lead[1]) / gP, (lead[3] * (1.0 - lead[4]) * gP) / hitScale, 1.0, rest, params.healSeconds() * healerMp, (workM > 0.0) ? (workP / workM) : 1.0, 0.25);
	}

	/**
	 * A wave's heal from one kind of guard with a heal skill, as SiegeGuardAI casts it (factionNotifyAndSupport: on a clanmate below 60% HP while the
	 * healer has over half its MP, skipped when Rnd.get(100) is at most 4, so 95 casts in 100) and the Heal effect works it out.
	 * @param healPerSecond the HP a second at full strength
	 * @param fullSeconds how long it heals at full strength: until its MP is down to half
	 * @param tail the share it keeps up after: as fast as its MP regen brings back a cast's MP over the half (at most 1)
	 */
	public record GuardHeal(double healPerSecond, double fullSeconds, double tail)
	{
	}

	/**
	 * A castle guard's numbers as the server fights with them: its template through the npc stat mods (Formulas.getStdNPCCalculators: STR/CON/INT/level),
	 * read off its body (Creature.getMaxHp, getPAtk, getPDef, getMDef, getMAtk, getPAtkSpd).
	 */
	public record GuardStats(int id, int level, double hp, double pAtk, double pDef, double mDef, double mAtk, double atkSpeed)
	{
	}

	/**
	 * @return HP made worth a reference P.Def: physical damage goes as 1 / P.Def (Formulas.calcPhysDam), so {@code hp} behind {@code pDef} takes as long to
	 *         break as hp x pDef / refPDef behind the reference (a guard kind against the castle's strongest guard, a gate against it, a heal as HP)
	 */
	public static double worthHp(double hp, double pDef, double refPDef)
	{
		return (hp * Math.max(1.0, pDef)) / Math.max(1.0, refPDef);
	}

	/**
	 * @return the seconds between two casts of a skill by an npc: Creature.beginCast starts the reuse (disableSkill / addTimeStamp) at the cast's start, before
	 *         the MagicUseTask that ends the cast, so the next cast comes after the longer of the reuse and the cast time, at least the AI's 1 s think
	 * @param reuseMs the reuse as beginCast works it out
	 * @param castMs the cast time as beginCast works it out (hit + cool time, Formulas.calcAtkSpd)
	 */
	public static double castCycleSeconds(double reuseMs, double castMs)
	{
		return Math.max(1.0, Math.max(reuseMs, castMs) / 1000.0);
	}

	/** SiegeGuardAI: a heal is skipped when {@code chance >= Rnd.get(100)} with chance 4, i.e. 5 times in 100. */
	static final double GUARD_HEAL_CAST_SHARE = 0.95;

	/**
	 * @param count the guards of this kind
	 * @param healPerSecond one guard's heal a second casting each heal skill as soon as it may (each cast: the Heal effect's power + sqrt(2 x M.Atk), Heal.java
	 *            for an npc with no spiritshots; over its reuse and cast time)
	 * @param mpPerSecond the MP that costs it a second
	 * @param maxMp a guard's max MP
	 * @param mpRegenPerSecond a guard's MP regen a second (Formulas.calcMpRegen over the 3 s regen period)
	 * @return the heal, or null when it heals nothing
	 */
	public static GuardHeal guardHeal(int count, double healPerSecond, double mpPerSecond, double maxMp, double mpRegenPerSecond)
	{
		if ((count <= 0) || (healPerSecond <= 0.0))
		{
			return null;
		}
		final double rate = count * healPerSecond * GUARD_HEAL_CAST_SHARE;
		final double spend = mpPerSecond * GUARD_HEAL_CAST_SHARE;
		if (spend <= 0.0)
		{
			return new GuardHeal(rate, Double.POSITIVE_INFINITY, 1.0);
		}
		return new GuardHeal(rate, (maxMp / 2.0) / spend, Math.min(1.0, Math.max(0.0, mpRegenPerSecond) / spend));
	}

	/**
	 * @return when a siege's members come home: the paper siege's time plus the engraving, at most the siege time left; clamped in double before the cast
	 *         (an infinite paper time would overflow the long), and a NaN time counts as the time left
	 */
	public static long siegeEndAt(long now, long siegeLeftMs, double paperSeconds, long engraveMs)
	{
		final double ms = (paperSeconds * 1000.0) + engraveMs;
		return now + (long) (Double.isNaN(ms) ? siegeLeftMs : Math.min((double) siegeLeftMs, ms));
	}

	/**
	 * @return how many of a siege's waves pay their guards' experience: all of them on a win, none on a loss whatever the paper chance was (a lost raid pays
	 *         none of its boss's experience either, RaidDirector.finish)
	 */
	public static int expWaves(boolean won, int waves)
	{
		return won ? waves : 0;
	}

	/**
	 * What the siege director keeps over a restart.
	 * @param assaults the sieges under way
	 * @param strength each clan's paper chance for a castle it registered for (castle id << 32 | clan id), which orders a contested siege
	 */
	public record SiegeBook(List<SiegeSave> assaults, Map<Long, Double> strength)
	{
	}

	/** @return the sieges under way and the paper chances as text (one line each, tab separated) */
	public static String encodeSieges(SiegeBook book)
	{
		final StringBuilder out = new StringBuilder();
		for (Map.Entry<Long, Double> e : book.strength().entrySet())
		{
			out.append("strength\t").append(e.getKey()).append('\t').append(e.getValue()).append('\n');
		}
		for (SiegeSave a : book.assaults())
		{
			final StringBuilder exp = new StringBuilder();
			for (Map.Entry<Long, long[]> e : a.exp().entrySet())
			{
				exp.append((exp.length() == 0) ? "" : ",").append(e.getKey());
				for (long v : e.getValue())
				{
					exp.append(':').append(v);
				}
			}
			out.append(String.join("\t", "assault", String.valueOf(a.castleId()), String.valueOf(a.clanId()), String.valueOf(a.defenderId()), String.valueOf(a.endAt()), clean(a.town()), String.valueOf(a.x()), String.valueOf(a.y()), String.valueOf(a.z()), clean(a.castleName()), String.valueOf(a.winChance()), String.valueOf(a.ratio()), String.valueOf(a.wipes()), String.valueOf(a.deathChance()), String.valueOf(a.buffSeconds()), String.valueOf(a.killSeconds()), String.valueOf(a.lostSeconds()), String.valueOf(a.restSeconds()), ids(a.members()), ids(a.defenders()), exp.toString(), String.valueOf(a.defenderFall()), String.valueOf(a.tankId()))).append('\n');
		}
		return out.toString();
	}

	/** @return what {@link #encodeSieges} wrote; a line that cannot be read is skipped */
	public static SiegeBook decodeSieges(String text)
	{
		final List<SiegeSave> assaults = new ArrayList<>();
		final Map<Long, Double> strength = new LinkedHashMap<>();
		for (String line : text.split("\n"))
		{
			final String[] f = line.split("\t", -1);
			try
			{
				if (f[0].equals("strength") && (f.length == 3))
				{
					strength.put(Long.parseLong(f[1]), Double.parseDouble(f[2]));
				}
				else if (f[0].equals("assault") && (f.length >= 21) && (f.length <= 23))
				{
					final Map<Long, long[]> exp = new LinkedHashMap<>();
					for (String entry : f[20].split(","))
					{
						if (!entry.isEmpty())
						{
							final String[] kv = entry.split(":");
							exp.put(Long.parseLong(kv[0]), new long[] { Long.parseLong(kv[1]), Long.parseLong(kv[2]), Long.parseLong(kv[3]), Long.parseLong(kv[4]) });
						}
					}
					assaults.add(new SiegeSave(Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]), Long.parseLong(f[4]), f[5], Integer.parseInt(f[6]), Integer.parseInt(f[7]), Integer.parseInt(f[8]), f[9], Double.parseDouble(f[10]), Double.parseDouble(f[11]), Integer.parseInt(f[12]), Double.parseDouble(f[13]), Double.parseDouble(f[14]), Double.parseDouble(f[15]), Double.parseDouble(f[16]), Double.parseDouble(f[17]), parseIds(f[18]), parseIds(f[19]), exp, (f.length >= 22) ? Double.parseDouble(f[21]) : 0.0, (f.length == 23) ? Long.parseLong(f[22]) : 0L));
				}
			}
			catch (RuntimeException e)
			{
				// a damaged line costs that siege, never the rest
			}
		}
		return new SiegeBook(assaults, strength);
	}

	private static String clean(String text)
	{
		return (text == null) ? "" : text.replace('\t', ' ').replace('\n', ' ');
	}

	private static String ids(List<Long> ids)
	{
		final StringBuilder out = new StringBuilder();
		for (long id : ids)
		{
			out.append((out.length() == 0) ? "" : ",").append(id);
		}
		return out.toString();
	}

	private static List<Long> parseIds(String text)
	{
		final List<Long> out = new ArrayList<>();
		for (String id : text.split(","))
		{
			if (!id.isEmpty())
			{
				out.add(Long.parseLong(id));
			}
		}
		return out;
	}
}
