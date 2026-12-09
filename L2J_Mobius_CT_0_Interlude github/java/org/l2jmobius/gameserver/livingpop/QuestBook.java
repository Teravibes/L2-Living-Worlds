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

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * The quests living bots take, read from the module's {@code quests.xml} (written by hand from the server's quest
 * scripts) and {@code quest_places.xml} (where each quest's NPC stands and where its monsters are hunted, written by
 * {@code tools/build_living_quests.py}). A bot takes a quest at its NPC's town, collects the quest's items from the kills
 * it makes while hunting, and hands the quest in on a later visit to that town for the script's reward. Pure rules and
 * state, so the cold life and the tests use the same code; the caller applies the rewards.
 */
public final class QuestBook
{
	/** The newbie shot payouts a village quest pays while a bot has had fewer than this many (PlayerVariables NEWBIE_SHOTS_RECEIVED). */
	public static final int NEWBIE_VILLAGE_LIMIT = 1;
	/** The newbie shot payouts a race weapon quest pays while a bot has had fewer than this many. */
	public static final int NEWBIE_WEAPON_LIMIT = 2;

	/**
	 * A monster that drops a quest item.
	 * @param npcId the monster
	 * @param chance the chance per kill, 0 to 1
	 * @param min the fewest items a drop gives
	 * @param max the most
	 */
	public record Source(int npcId, double chance, int min, int max)
	{
		/** @return the items one kill gives on average */
		public double perKill()
		{
			return Math.max(0.0, Math.min(1.0, chance)) * ((min + max) / 2.0);
		}
	}

	/**
	 * An item a quest needs.
	 * @param itemId the quest item
	 * @param count how many the script needs; 0 for any number, paid per item
	 * @param sources the monsters that drop it
	 */
	public record Step(int itemId, int count, List<Source> sources)
	{
	}

	/**
	 * An item a quest gives on hand-in.
	 * @param itemId the item (57 for adena)
	 * @param count how many
	 * @param forClass "fighter" or "mystic" for the script's isMageClass split, or null for both
	 * @param rated whether the server's quest reward rates apply (the script uses rewardItems or giveAdena with rates)
	 * @param newbie "village" or "weapon" for the newbie shots, null for an ordinary reward
	 * @param weight the weight among the quest's random picks (unused for an ordinary reward)
	 */
	public record Reward(int itemId, long count, String forClass, boolean rated, String newbie, int weight)
	{
		/**
		 * @param mystic whether the bot is a mystic
		 * @return whether this reward is for it
		 */
		public boolean fits(boolean mystic)
		{
			return (forClass == null) || (mystic == "mystic".equals(forClass));
		}
	}

	/**
	 * A quest.
	 * @param id the script's quest id
	 * @param name its name
	 * @param npcId its start NPC
	 * @param minLevel the level the script asks for
	 * @param maxLevel the highest level a bot still takes or works on it
	 * @param races the races that may take it (empty for all)
	 * @param notRaces the races that may not
	 * @param repeat whether it can be taken again after it is handed in
	 * @param handIn for a quest paid per item, how many items a bot brings in at once
	 * @param steps the items to collect, in order (all at once for a quest paid per item)
	 * @param rewards what it gives
	 * @param picks rewards of which one is given at random, by weight (empty for none)
	 * @param pay adena for each item handed in, by quest item (empty for a quest with a set reward)
	 * @param bonusAt how many items earn the bonus (0 for none)
	 * @param bonus the bonus adena
	 * @param exp experience given
	 * @param sp skill points given
	 */
	public record Quest(int id, String name, int npcId, int minLevel, int maxLevel, Set<String> races, Set<String> notRaces, boolean repeat, int handIn, List<Step> steps, List<Reward> rewards, List<Reward> picks, Map<Integer, Long> pay, int bonusAt, long bonus, long exp, long sp)
	{
		/**
		 * @param race a bot's race
		 * @return whether the script lets that race take it
		 */
		public boolean allows(String race)
		{
			return (races.isEmpty() || races.contains(race)) && !notRaces.contains(race);
		}

		/** @return whether it pays per item collected rather than once for a full set */
		public boolean paidPerItem()
		{
			return !pay.isEmpty();
		}

		/** @return whether one of its rewards is a weapon, armor or jewel the bot may wear (any non-stacking reward but adena) */
		public boolean givesGear(java.util.function.IntPredicate gear)
		{
			for (Reward reward : rewards)
			{
				if (gear.test(reward.itemId()))
				{
					return true;
				}
			}
			for (Reward reward : picks)
			{
				if (gear.test(reward.itemId()))
				{
					return true;
				}
			}
			return false;
		}

		/** @return the adena it pays for a full hand-in, before rates (per-item quests counted at their hand-in size) */
		public long adena()
		{
			long total = 0L;
			for (Reward reward : rewards)
			{
				if ((reward.itemId() == DropYield.ADENA) && (reward.newbie() == null))
				{
					total += reward.count();
				}
			}
			if (paidPerItem())
			{
				long each = 0L;
				for (long value : pay.values())
				{
					each = Math.max(each, value);
				}
				total += (each * Math.max(1, handIn)) + ((handIn >= bonusAt) && (bonusAt > 0) ? bonus : 0L);
			}
			return total;
		}
	}

	/**
	 * What a quest's hand-in gives a bot.
	 * @param items item id to count, after rates (adena under 57)
	 * @param exp experience, before the caller's rates
	 * @param sp skill points, before the caller's rates
	 * @param newbiePaid whether this hand-in paid the newbie shots (the bot's counter goes up by one)
	 */
	public record HandIn(Map<Integer, Long> items, long exp, long sp, boolean newbiePaid)
	{
	}

	/**
	 * A weapon exchange coupon of Miss Queen, the Adventurers' Guide: once per character, it buys one weapon of its list,
	 * and a weapon of the list can be traded back for a new coupon.
	 * @param id its number in a bot's state (1 or 2)
	 * @param name the coupon's name
	 * @param itemId the coupon item
	 * @param classTier the class tier it is for (0 before the first class change, 1 after it)
	 * @param minLevel the lowest level she gives it at
	 * @param maxLevel the highest
	 * @param towns the towns she stands in
	 * @param weapons what it buys
	 */
	public record Coupon(int id, String name, int itemId, int classTier, int minLevel, int maxLevel, Set<String> towns, List<Integer> weapons)
	{
		/**
		 * @param tier a bot's class tier
		 * @param level its level
		 * @return whether she gives it this coupon
		 */
		public boolean gives(int tier, int level)
		{
			return (tier == classTier) && (level >= minLevel) && (level <= maxLevel);
		}
	}

	/** The quest reward rates of Rates.ini: how many of an item a rated reward gives. */
	public interface Rates
	{
		/** No rates: every reward as the script writes it. */
		Rates PLAIN = new Rates()
		{
			@Override
			public long rate(int itemId, long count)
			{
				return count;
			}

			@Override
			public long exp(long exp)
			{
				return exp;
			}

			@Override
			public long sp(long sp)
			{
				return sp;
			}
		};

		/**
		 * @param itemId the reward
		 * @param count as the script gives it
		 * @return as the server pays it (RateQuestReward, RateQuestRewardAdena and the per-type multipliers)
		 */
		long rate(int itemId, long count);

		/**
		 * @param exp as the script gives it
		 * @return as the server pays it (RateQuestRewardXP)
		 */
		long exp(long exp);

		/**
		 * @param sp as the script gives it
		 * @return as the server pays it (RateQuestRewardSP)
		 */
		long sp(long sp);
	}

	private final Map<Integer, Quest> _quests;
	private final Map<Integer, String> _towns;
	private final Map<String, Map<Integer, Integer>> _hunts;
	private final Rates _rates;
	private final List<Coupon> _coupons;

	/**
	 * @param quests the quests, by id
	 * @param towns the town each quest is given in, by quest id (a quest with none is never taken)
	 * @param hunts per zone, the quest monsters added to it and their spawn counts (besides the zone's own monsters)
	 * @param rates the quest reward rates
	 */
	public QuestBook(Map<Integer, Quest> quests, Map<Integer, String> towns, Map<String, Map<Integer, Integer>> hunts, Rates rates)
	{
		this(quests, towns, hunts, rates, List.of());
	}

	/**
	 * @param quests the quests, by id
	 * @param towns the town each quest is given in, by quest id (a quest with none is never taken)
	 * @param hunts per zone, the quest monsters added to it and their spawn counts (besides the zone's own monsters)
	 * @param rates the quest reward rates
	 * @param coupons Miss Queen's weapon exchange coupons
	 */
	public QuestBook(Map<Integer, Quest> quests, Map<Integer, String> towns, Map<String, Map<Integer, Integer>> hunts, Rates rates, List<Coupon> coupons)
	{
		_coupons = List.copyOf(coupons);
		_quests = Collections.unmodifiableMap(new LinkedHashMap<>(quests));
		_towns = Map.copyOf(towns);
		final Map<String, Map<Integer, Integer>> copy = new HashMap<>();
		hunts.forEach((zone, monsters) -> copy.put(zone, Map.copyOf(monsters)));
		_hunts = Map.copyOf(copy);
		_rates = (rates == null) ? Rates.PLAIN : rates;
	}

	/**
	 * @param rates the quest reward rates
	 * @return this book with those rates
	 */
	public QuestBook withRates(Rates rates)
	{
		return new QuestBook(_quests, _towns, _hunts, rates, _coupons);
	}

	/**
	 * @param excluded quest ids to leave out
	 * @return this book without them (a bot that had one under way drops it on its next town visit)
	 */
	public QuestBook without(Set<Integer> excluded)
	{
		if ((excluded == null) || excluded.isEmpty())
		{
			return this;
		}
		final Map<Integer, Quest> kept = new LinkedHashMap<>(_quests);
		kept.keySet().removeAll(excluded);
		return new QuestBook(kept, _towns, _hunts, _rates, _coupons);
	}

	/** @return every quest, by id, in file order */
	public Map<Integer, Quest> quests()
	{
		return _quests;
	}

	/**
	 * @param id a quest id
	 * @return the quest, or null
	 */
	public Quest quest(int id)
	{
		return _quests.get(id);
	}

	/**
	 * @param id a quest id
	 * @return the town its NPC stands in, or null when it has none (it is never taken)
	 */
	public String town(int id)
	{
		return _towns.get(id);
	}

	/**
	 * @param zone a zone name
	 * @return the quest monsters added to it, with their spawn counts
	 */
	public Map<Integer, Integer> hunts(String zone)
	{
		return _hunts.getOrDefault(zone, Map.of());
	}

	/** @return the quest reward rates */
	public Rates rates()
	{
		return _rates;
	}

	/** @return Miss Queen's weapon exchange coupons */
	public List<Coupon> coupons()
	{
		return _coupons;
	}

	/**
	 * @param itemId an item
	 * @return the coupon whose list holds it, or null when it is no coupon weapon
	 */
	public Coupon couponOf(int itemId)
	{
		for (Coupon coupon : _coupons)
		{
			if (coupon.weapons().contains(itemId))
			{
				return coupon;
			}
		}
		return null;
	}

	/**
	 * The quests a bot could take in a town now: given there, for its level and race, not under way, not done when they
	 * are done once, and with a monster it can hunt for them. The best first: gear rewards (the race weapons, shields
	 * and armor), then the most adena.
	 * @param town the town it is in
	 * @param level its level
	 * @param race its race
	 * @param state its quests
	 * @param huntable whether it can hunt for a quest now (one of its first step's monsters lives in a zone it can use)
	 * @param gear whether an item is a piece of gear it may wear
	 * @return the quests, best first
	 */
	public List<Quest> offered(String town, int level, String race, State state, java.util.function.Predicate<Quest> huntable, java.util.function.IntPredicate gear)
	{
		final List<Quest> offered = new ArrayList<>();
		for (Quest quest : _quests.values())
		{
			if (!town.equals(_towns.get(quest.id())) || (level < quest.minLevel()) || (level > quest.maxLevel()) || !quest.allows(race) || state.active(quest.id()) || (!quest.repeat() && state.done(quest.id())) || !huntable.test(quest))
			{
				continue;
			}
			offered.add(quest);
		}
		offered.sort((a, b) ->
		{
			final boolean gearA = a.givesGear(gear);
			final boolean gearB = b.givesGear(gear);
			if (gearA != gearB)
			{
				return gearA ? -1 : 1;
			}
			return Long.compare(b.adena(), a.adena());
		});
		return offered;
	}

	/**
	 * The monsters a quest still needs killed: those of its current step, or of every step for a quest paid per item.
	 * @param quest the quest
	 * @param progress its progress, item counts per step
	 * @return the monster ids (empty when nothing is left to collect)
	 */
	public static Set<Integer> targets(Quest quest, int[] progress)
	{
		final Set<Integer> targets = new TreeSet<>();
		if (quest.paidPerItem())
		{
			for (Step step : quest.steps())
			{
				for (Source source : step.sources())
				{
					targets.add(source.npcId());
				}
			}
			return targets;
		}
		final int current = currentStep(quest, progress);
		if (current >= 0)
		{
			for (Source source : quest.steps().get(current).sources())
			{
				targets.add(source.npcId());
			}
		}
		return targets;
	}

	/**
	 * @param quest a quest with a set count per step
	 * @param progress its progress
	 * @return the step being worked on, or -1 when every step is complete
	 */
	public static int currentStep(Quest quest, int[] progress)
	{
		for (int i = 0; i < quest.steps().size(); i++)
		{
			if (((i >= progress.length) ? 0 : progress[i]) < quest.steps().get(i).count())
			{
				return i;
			}
		}
		return -1;
	}

	/**
	 * @param quest a quest
	 * @param progress its progress
	 * @return whether it can be handed in: every step complete, or for a quest paid per item at least its hand-in size
	 */
	public static boolean ready(Quest quest, int[] progress)
	{
		if (quest.paidPerItem())
		{
			return collected(progress) >= Math.max(1, quest.handIn());
		}
		return currentStep(quest, progress) < 0;
	}

	/** @return all the items collected so far, over every step */
	public static int collected(int[] progress)
	{
		int total = 0;
		for (int count : progress)
		{
			total += Math.max(0, count);
		}
		return total;
	}

	/**
	 * Moves a quest along by a stretch of hunting: each kill of a monster that drops what it needs rolls the item, in
	 * step order for a quest with set counts (kills left over when a step fills go on to the next), all steps at once for a
	 * quest paid per item. A step never goes past its count.
	 * @param quest the quest
	 * @param progress its progress, changed in place
	 * @param kills how many of each monster the stretch killed (fractions allowed: the expected kills)
	 * @param random the dice
	 * @return how many quest items the stretch gave
	 */
	public static int progress(Quest quest, int[] progress, Map<Integer, Double> kills, Random random)
	{
		int gained = 0;
		if (quest.paidPerItem())
		{
			for (int i = 0; i < quest.steps().size(); i++)
			{
				final int got = (int) Math.min(Integer.MAX_VALUE / 4, roll(expected(quest.steps().get(i), kills, 1.0), random));
				progress[i] += got;
				gained += got;
			}
			return gained;
		}
		double share = 1.0; // the part of the stretch's kills not spent on earlier steps
		for (int i = 0; (i < quest.steps().size()) && (share > 1e-9); i++)
		{
			final Step step = quest.steps().get(i);
			final int need = step.count() - progress[i];
			if (need <= 0)
			{
				continue;
			}
			final double mean = expected(step, kills, share);
			if (mean <= 0.0)
			{
				break; // this step's monsters were not met: the later steps wait for it
			}
			final int got = (int) Math.min(need, roll(mean, random));
			progress[i] += got;
			gained += got;
			if (got < need)
			{
				break;
			}
			share *= Math.max(0.0, 1.0 - (need / mean)); // the kills it took to fill this step are spent
		}
		return gained;
	}

	private static double expected(Step step, Map<Integer, Double> kills, double share)
	{
		double mean = 0.0;
		for (Source source : step.sources())
		{
			final Double count = kills.get(source.npcId());
			if (count != null)
			{
				mean += count * share * source.perKill();
			}
		}
		return mean;
	}

	/**
	 * @param mean the expected number
	 * @param random the dice
	 * @return a Poisson draw with that mean (a normal approximation for large means)
	 */
	static long roll(double mean, Random random)
	{
		if (mean <= 0.0)
		{
			return 0L;
		}
		if (mean > 30.0)
		{
			return Math.max(0L, Math.round(mean + (Math.sqrt(mean) * random.nextGaussian())));
		}
		final double limit = Math.exp(-mean);
		long count = 0L;
		double product = random.nextDouble();
		while (product > limit)
		{
			count++;
			product *= random.nextDouble();
		}
		return count;
	}

	/**
	 * What handing a quest in gives, as the script pays it: its rewards for the bot's class, one random pick, the adena
	 * per item and the bonus for a quest paid per item, and the newbie shots while the bot is under the script's limit.
	 * @param quest the quest
	 * @param progress its progress (a quest paid per item pays for what it holds)
	 * @param mystic whether the bot is a mystic (the script's isMageClass)
	 * @param newbiePayouts how many newbie shot payouts the bot has had
	 * @param random the dice for a random pick
	 * @return the hand-in
	 */
	public HandIn handIn(Quest quest, int[] progress, boolean mystic, int newbiePayouts, Random random)
	{
		final Map<Integer, Long> items = new TreeMap<>();
		boolean newbie = false;
		for (Reward reward : quest.rewards())
		{
			if (!reward.fits(mystic))
			{
				continue;
			}
			if (reward.newbie() != null)
			{
				final int limit = "weapon".equals(reward.newbie()) ? NEWBIE_WEAPON_LIMIT : NEWBIE_VILLAGE_LIMIT;
				if (newbiePayouts >= limit)
				{
					continue;
				}
				newbie = true;
			}
			add(items, reward);
		}
		if (!quest.picks().isEmpty())
		{
			int total = 0;
			for (Reward pick : quest.picks())
			{
				total += Math.max(0, pick.weight());
			}
			int roll = (total <= 0) ? 0 : random.nextInt(total);
			for (Reward pick : quest.picks())
			{
				roll -= Math.max(0, pick.weight());
				if (roll < 0)
				{
					add(items, pick);
					break;
				}
			}
		}
		if (quest.paidPerItem())
		{
			long adena = 0L;
			int count = 0;
			for (int i = 0; i < quest.steps().size(); i++)
			{
				final Long each = quest.pay().get(quest.steps().get(i).itemId());
				if (each != null)
				{
					adena += each * progress[i];
				}
				count += progress[i];
			}
			if ((quest.bonusAt() > 0) && (count >= quest.bonusAt()))
			{
				adena += quest.bonus();
			}
			if (adena > 0L)
			{
				items.merge(DropYield.ADENA, _rates.rate(DropYield.ADENA, adena), Long::sum); // the scripts pay it with giveAdena(..., true)
			}
		}
		return new HandIn(items, _rates.exp(quest.exp()), _rates.sp(quest.sp()), newbie);
	}

	private void add(Map<Integer, Long> items, Reward reward)
	{
		final long count = reward.rated() ? _rates.rate(reward.itemId(), reward.count()) : reward.count();
		if (count > 0L)
		{
			items.merge(reward.itemId(), count, Long::sum);
		}
	}

	/**
	 * A bot's quests: the ones under way with their item counts per step, the ones done that are done once, and how many
	 * newbie shot payouts it has had. Saved on its row as text.
	 */
	public static final class State
	{
		private final Map<Integer, int[]> _active = new TreeMap<>();
		private final Set<Integer> _done = new TreeSet<>();
		private int _newbie;
		private int _coupons; // Miss Queen's coupons it has had, one bit each (bit 0 = coupon 1)

		/** @return the quests under way, by id, with their counts per step (live view: change through the methods) */
		public synchronized Map<Integer, int[]> active()
		{
			return Collections.unmodifiableMap(new TreeMap<>(_active));
		}

		/**
		 * @param id a quest id
		 * @return whether it is under way
		 */
		public synchronized boolean active(int id)
		{
			return _active.containsKey(id);
		}

		/**
		 * @param id a quest id
		 * @return its counts per step (the array itself, changed in place by {@link QuestBook#progress}), or null
		 */
		public synchronized int[] progress(int id)
		{
			return _active.get(id);
		}

		/**
		 * @param id a quest id
		 * @return whether it was handed in (for a quest done once)
		 */
		public synchronized boolean done(int id)
		{
			return _done.contains(id);
		}

		/** @return how many quests are under way */
		public synchronized int count()
		{
			return _active.size();
		}

		/**
		 * @param id a coupon number
		 * @return whether Miss Queen has given it that coupon
		 */
		public synchronized boolean hadCoupon(int id)
		{
			return (id > 0) && (id <= 30) && ((_coupons & (1 << (id - 1))) != 0);
		}

		/**
		 * Records a coupon Miss Queen gave it.
		 * @param id the coupon number
		 */
		public synchronized void takeCoupon(int id)
		{
			if ((id > 0) && (id <= 30))
			{
				_coupons |= 1 << (id - 1);
			}
		}

		/** @return how many newbie shot payouts it has had */
		public synchronized int newbie()
		{
			return _newbie;
		}

		/**
		 * Takes a quest.
		 * @param quest the quest
		 */
		public synchronized void take(Quest quest)
		{
			_active.putIfAbsent(quest.id(), new int[quest.steps().size()]);
		}

		/**
		 * Ends a quest: handed in (a quest done once is remembered) or given up.
		 * @param quest the quest
		 * @param handedIn whether it was handed in
		 * @param newbiePaid whether the hand-in paid the newbie shots
		 */
		public synchronized void finish(Quest quest, boolean handedIn, boolean newbiePaid)
		{
			_active.remove(quest.id());
			if (handedIn && !quest.repeat())
			{
				_done.add(quest.id());
			}
			if (newbiePaid)
			{
				_newbie++;
			}
		}

		/** Counts one newbie shot payout made by a quest the runner walks (the book's own hand-in counts it in {@link #finish}). */
		public synchronized void newbiePaid()
		{
			_newbie++;
		}

		/**
		 * Drops a quest under way that is no longer in the book (left out in the settings or gone from the file).
		 * @param id the quest id
		 */
		public synchronized void drop(int id)
		{
			_active.remove(id);
		}

		/** @return whether there is nothing to save */
		public synchronized boolean isEmpty()
		{
			return _active.isEmpty() && _done.isEmpty() && (_newbie == 0) && (_coupons == 0);
		}

		/** @return the row text: "a=101:1.0,313:4|d=3,102|n=1", with "|c=3" once it has had Miss Queen's coupons */
		public synchronized String encode()
		{
			if (isEmpty())
			{
				return null;
			}
			final StringBuilder sb = new StringBuilder("a=");
			boolean first = true;
			for (Map.Entry<Integer, int[]> entry : _active.entrySet())
			{
				sb.append(first ? "" : ",").append(entry.getKey()).append(':');
				for (int i = 0; i < entry.getValue().length; i++)
				{
					sb.append((i == 0) ? "" : ".").append(entry.getValue()[i]);
				}
				first = false;
			}
			sb.append("|d=");
			first = true;
			for (int id : _done)
			{
				sb.append(first ? "" : ",").append(id);
				first = false;
			}
			sb.append("|n=").append(_newbie);
			return (_coupons == 0) ? sb.toString() : sb.append("|c=").append(_coupons).toString();
		}

		/**
		 * @param text the row text, or null
		 * @param book the quests, to size each quest's counts (a quest no longer in the book is dropped), or null to keep all
		 * @return the state (empty for missing or damaged text)
		 */
		public static State decode(String text, QuestBook book)
		{
			final State state = new State();
			if ((text == null) || text.isEmpty())
			{
				return state;
			}
			for (String part : text.split("\\|"))
			{
				try
				{
					if (part.startsWith("a="))
					{
						for (String quest : part.substring(2).split(","))
						{
							if (quest.isEmpty())
							{
								continue;
							}
							try
							{
								final String[] pair = quest.split(":", 2);
								final int id = Integer.parseInt(pair[0].trim());
								final String[] counts = (pair.length < 2) ? new String[0] : pair[1].split("\\.");
								final Quest known = (book == null) ? null : book.quest(id);
								if ((book != null) && (known == null))
								{
									continue;
								}
								final int[] progress = new int[(known == null) ? counts.length : known.steps().size()];
								for (int i = 0; (i < counts.length) && (i < progress.length); i++)
								{
									progress[i] = Math.max(0, Integer.parseInt(counts[i].trim()));
								}
								state._active.put(id, progress);
							}
							catch (NumberFormatException e)
							{
								// a damaged quest is skipped; the others still load
							}
						}
					}
					else if (part.startsWith("d="))
					{
						for (String id : part.substring(2).split(","))
						{
							if (!id.isEmpty())
							{
								state._done.add(Integer.parseInt(id.trim()));
							}
						}
					}
					else if (part.startsWith("n="))
					{
						state._newbie = Math.max(0, Integer.parseInt(part.substring(2).trim()));
					}
					else if (part.startsWith("c="))
					{
						state._coupons = Math.max(0, Integer.parseInt(part.substring(2).trim()));
					}
				}
				catch (NumberFormatException e)
				{
					// a damaged part is skipped; the rest still loads
				}
			}
			return state;
		}
	}

	/**
	 * Reads the quest files.
	 * @param quests the quests file
	 * @param places the places file (may be missing: then no quest is taken)
	 * @return the book, or null when the quests file is missing
	 * @throws Exception when a file exists but cannot be parsed
	 */
	public static QuestBook load(Path quests, Path places) throws Exception
	{
		if (!Files.isRegularFile(quests))
		{
			return null;
		}
		final String placesXml = Files.isRegularFile(places) ? Files.readString(places, StandardCharsets.UTF_8) : "<places/>";
		return parse(Files.readString(quests, StandardCharsets.UTF_8), placesXml);
	}

	/**
	 * @param questsXml the quests file's text
	 * @param placesXml the places file's text
	 * @return the book
	 * @throws Exception when the XML cannot be parsed
	 */
	public static QuestBook parse(String questsXml, String placesXml) throws Exception
	{
		final Map<Integer, Quest> quests = new LinkedHashMap<>();
		for (Element element : children(read(questsXml).getDocumentElement(), "quest"))
		{
			final List<Step> steps = new ArrayList<>();
			for (Element step : children(element, "step"))
			{
				final List<Source> sources = new ArrayList<>();
				for (Element source : children(step, "from"))
				{
					final int min = intOf(source, "min", 1);
					sources.add(new Source(intOf(source, "npc", 0), Double.parseDouble(source.getAttribute("chance")), min, Math.max(min, intOf(source, "max", min))));
				}
				steps.add(new Step(intOf(step, "item", 0), intOf(step, "count", 0), List.copyOf(sources)));
			}
			final List<Reward> rewards = new ArrayList<>();
			for (Element reward : children(element, "reward"))
			{
				rewards.add(reward(reward));
			}
			final List<Reward> picks = new ArrayList<>();
			for (Element pick : children(element, "pick"))
			{
				for (Element reward : children(pick, "reward"))
				{
					picks.add(reward(reward));
				}
			}
			final Map<Integer, Long> pay = new HashMap<>();
			for (Element each : children(element, "pay"))
			{
				pay.put(intOf(each, "item", 0), Long.parseLong(each.getAttribute("each")));
			}
			int bonusAt = 0;
			long bonus = 0L;
			for (Element extra : children(element, "bonus"))
			{
				bonusAt = intOf(extra, "at", 0);
				bonus = Long.parseLong(extra.getAttribute("amount"));
			}
			long exp = 0L;
			for (Element extra : children(element, "exp"))
			{
				exp += Long.parseLong(extra.getAttribute("amount"));
			}
			long sp = 0L;
			for (Element extra : children(element, "sp"))
			{
				sp += Long.parseLong(extra.getAttribute("amount"));
			}
			final int id = intOf(element, "id", 0);
			final int handIn = intOf(element, "handIn", (bonusAt > 0) ? bonusAt : 1);
			quests.put(id, new Quest(id, element.getAttribute("name"), intOf(element, "npc", 0), intOf(element, "minLevel", 1), intOf(element, "maxLevel", 99), names(element.getAttribute("races")), names(element.getAttribute("notRaces")), Boolean.parseBoolean(element.getAttribute("repeat")), handIn, List.copyOf(steps), List.copyOf(rewards), List.copyOf(picks), Map.copyOf(pay), bonusAt, bonus, exp, sp));
		}
		final List<Coupon> coupons = new ArrayList<>();
		for (Element element : children(read(questsXml).getDocumentElement(), "coupon"))
		{
			final List<Integer> weapons = new ArrayList<>();
			for (Element weapon : children(element, "weapon"))
			{
				weapons.add(intOf(weapon, "item", 0));
			}
			coupons.add(new Coupon(intOf(element, "id", 0), element.getAttribute("name"), intOf(element, "item", 0), intOf(element, "classTier", 0), intOf(element, "minLevel", 1), intOf(element, "maxLevel", 99), names(element.getAttribute("towns")), List.copyOf(weapons)));
		}
		final Map<Integer, String> towns = new HashMap<>();
		final Map<String, Map<Integer, Integer>> hunts = new HashMap<>();
		final Element root = read(placesXml).getDocumentElement();
		for (Element giver : children(root, "giver"))
		{
			towns.put(intOf(giver, "quest", 0), giver.getAttribute("town"));
		}
		for (Element hunt : children(root, "hunt"))
		{
			hunts.computeIfAbsent(hunt.getAttribute("zone"), zone -> new HashMap<>()).merge(intOf(hunt, "npc", 0), Math.max(1, intOf(hunt, "count", 1)), Integer::sum);
		}
		return new QuestBook(quests, towns, hunts, Rates.PLAIN, coupons);
	}

	private static Reward reward(Element element)
	{
		final String forClass = element.getAttribute("class");
		final String newbie = element.getAttribute("newbie");
		return new Reward(intOf(element, "item", 0), Long.parseLong(element.getAttribute("count")), forClass.isEmpty() ? null : forClass, Boolean.parseBoolean(element.getAttribute("rated")), newbie.isEmpty() ? null : newbie, intOf(element, "weight", 1));
	}

	private static Set<String> names(String list)
	{
		final Set<String> names = new TreeSet<>();
		for (String name : list.split(","))
		{
			if (!name.isBlank())
			{
				names.add(name.trim());
			}
		}
		return Set.copyOf(names);
	}

	private static int intOf(Element element, String name, int fallback)
	{
		final String value = element.getAttribute(name);
		return value.isEmpty() ? fallback : Integer.parseInt(value.trim());
	}

	private static Document read(String xml) throws Exception
	{
		final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		final DocumentBuilder builder = factory.newDocumentBuilder();
		try (InputStream in = new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))
		{
			return builder.parse(in);
		}
	}

	private static List<Element> children(Element parent, String tag)
	{
		final List<Element> out = new ArrayList<>();
		final NodeList nodes = parent.getChildNodes();
		for (int i = 0; i < nodes.getLength(); i++)
		{
			final Node node = nodes.item(i);
			if ((node.getNodeType() == Node.ELEMENT_NODE) && tag.equals(node.getNodeName()))
			{
				out.add((Element) node);
			}
		}
		return out;
	}
}
