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

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntPredicate;
import java.util.function.ToDoubleFunction;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;

/**
 * The class-change quest as a cold bot lives it (item 17B): the steps the quest script has (talk to an NPC, hand items in, kill monsters for a drop),
 * read from {@code quest_steps.tsv} (tools/combat_sim/build_quest_steps.py), and the bot's place in them, kept as text on its row.
 * Pure: no engine classes. A change whose quests the runner cannot walk stays on the flat quest timer ({@link #timerReason}).
 */
public final class ColdQuest
{
	/** Rates.ini RateQuestRewardXP / RateQuestRewardSP, set by the manager: Quest.addExpAndSp multiplies a script's reward by them, so a cold bot's reward is multiplied the same way (a hot bot's goes through the server's own call). */
	private static volatile double _rewardXpRate = 1.0;
	private static volatile double _rewardSpRate = 1.0;

	/** Rates.ini RateQuestReward (adena, potions, scrolls, recipes, materials), set by the manager: Quest.rewardItems and giveAdena(..., true) multiply a script's item rewards by them. */
	private static volatile java.util.function.LongBinaryOperator _rewardItemRate = (itemId, count) -> count;

	public static void setRewardRates(double xp, double sp)
	{
		_rewardXpRate = xp;
		_rewardSpRate = sp;
	}

	/** @param itemRate a script's reward count of an item (itemId, count) as the server gives it */
	public static void setRewardItemRate(java.util.function.LongBinaryOperator itemRate)
	{
		_rewardItemRate = (itemRate == null) ? (itemId, count) -> count : itemRate;
	}

	/** @return a script's item (or adena) reward count as the server gives it */
	public static long rewardItem(int itemId, long count)
	{
		return _rewardItemRate.applyAsLong(itemId, count);
	}

	/** @return a script's experience reward as the server gives it */
	public static long rewardExp(long exp)
	{
		return (long) (exp * _rewardXpRate);
	}

	/** @return a script's SP reward as the server gives it */
	public static long rewardSp(long sp)
	{
		return (long) (sp * _rewardSpRate);
	}

	/** The bag key under which a raid stop keeps the minute the bot began to wait on it (ColdLife's give-up timer); items are positive, a task's other marks negative. */
	public static final int RAID_WAIT_KEY = 0;

	/**
	 * One drop a hunt collects.
	 * @param monsters the monsters that carry it
	 * @param item the quest item (a negative number: the task itself, done by one kill of these monsters)
	 * @param need how many it takes
	 * @param chance the chance per kill
	 * @param perDrop items per drop (the script's count rule)
	 * @param equip the items one of which must be wielded for the kill to count (empty: none)
	 * @param requires the item conditions of the script ("has N" / "lacks N")
	 * @param pool the items one kill gives at random, one of them, unless it is held (Q403's stolen goods); the hunt is done when all are held (empty: the item above)
	 */
	public record Hunt(Set<Integer> monsters, int item, int need, double chance, int perDrop, Set<Integer> equip, List<String> requires, List<Integer> pool)
	{
	}

	/**
	 * Where a hunt is fought.
	 * @param kind T: scattered over a territory, P: fixed spawns, H: spawned by the script where the bot stands
	 * @param at the territory's centre or the first spawn (null for H)
	 * @param area the area they spread over (0: one point)
	 * @param counts monsters by id
	 */
	public record Ground(char kind, Point at, double area, Map<Integer, Integer> counts)
	{
	}

	/**
	 * One stop of a quest: a visit (talk or hand in) or a hunt.
	 * @param number its place among the quest's tasks
	 * @param npc the NPC visited (0 for a hunt)
	 * @param npcName its name
	 * @param at where the NPC stands (null: where the bot is, as for an NPC the script spawns on the spot)
	 * @param gives items the NPC hands over
	 * @param takes items the NPC takes (-1: all of it)
	 * @param hunts the drops a hunt collects (empty for a visit)
	 * @param ground where the hunt is fought
	 * @param reward the quest's reward items, on its last task
	 * @param exp the quest's experience, on its last task
	 * @param sp the quest's skill points, on its last task
	 * @param spPerItem extra skill points by held items (null: none)
	 * @param fish the fish the bot catches at this stop (a fishing spot, npc 0; kind 'fish' in the tables), 0 for an NPC
	 * @param raids the raid bosses the bot's raid party must kill at this stop (kind 'raid': one boss each, its item rolled at the kill, or the kill itself
	 *            as item minus the boss id), empty for any other stop
	 * @param choices the rewards the script lets the player choose from at the last task (reward_choice), empty when it gives {@code reward} alone
	 */
	public record Task(int number, int npc, String npcName, Point at, Map<Integer, Integer> gives, Map<Integer, Integer> takes, List<Hunt> hunts, Ground ground, Map<Integer, Integer> reward, long exp, long sp, SpPerItem spPerItem, int fish, List<Hunt> raids, List<Reward> choices)
	{
		/** @return whether this task is a hunt */
		public boolean hunt()
		{
			return !hunts.isEmpty();
		}

		/** @return whether this task waits on raid boss kills (RaidDirector), not a visit or a hunt */
		public boolean raid()
		{
			return !raids.isEmpty();
		}
	}

	/**
	 * One reward a quest's last task can give.
	 * @param items the items (adena is item 57)
	 * @param exp its experience
	 * @param sp its skill points
	 */
	public record Reward(Map<Integer, Integer> items, long exp, long sp)
	{
	}

	/**
	 * A reward of skill points that grows with the items held: base + per x (held - free), as Q402 hands in its coins of lords
	 * (Q00402_PathOfTheHumanKnight.java:158, {@code 1500 + (1920 * (coinCount - 3))}).
	 * @param base the points at {@code free} items
	 * @param per the points for each item above that
	 * @param free the fewest items the script takes the reward at
	 * @param items the item ids counted together
	 */
	public record SpPerItem(long base, long per, int free, Set<Integer> items)
	{
		/**
		 * @param bag the quest items held
		 * @return the points, 0 when fewer than {@code free} are held (the script does not offer the reward then)
		 */
		public long sp(Map<Integer, Integer> bag)
		{
			final int held = items.stream().mapToInt(i -> bag.getOrDefault(i, 0)).sum();
			return (held < free) ? 0L : (base + (per * (held - free)));
		}
	}

	/**
	 * A quest the runner walks.
	 * @param id the quest number
	 * @param name its name
	 * @param tasks its tasks in order, the last one gives the reward
	 */
	public record Plan(int id, String name, List<Task> tasks)
	{
	}

	/**
	 * Where a bot is in its quests: the quests still to do (the first is under way), the task it is on and the quest items it holds.
	 * @param quests quest numbers, the current one first
	 * @param task the index of the current task in the current quest
	 * @param bag quest items by id
	 */
	public record State(List<Integer> quests, int task, Map<Integer, Integer> bag)
	{
		/** @return the row text: quests, task, bag */
		public String encode()
		{
			final StringBuilder sb = new StringBuilder();
			for (int q : quests)
			{
				sb.append(sb.isEmpty() ? "" : ",").append(q);
			}
			sb.append('|').append(task).append('|');
			boolean first = true;
			for (Map.Entry<Integer, Integer> e : new TreeMap<>(bag).entrySet())
			{
				sb.append(first ? "" : ";").append(e.getKey()).append(':').append(e.getValue());
				first = false;
			}
			return sb.toString();
		}

		/**
		 * @param text the row text
		 * @return the state, or null for missing or damaged text
		 */
		public static State decode(String text)
		{
			if ((text == null) || text.isEmpty())
			{
				return null;
			}
			final String[] parts = text.split("\\|", -1);
			if (parts.length != 3)
			{
				return null;
			}
			try
			{
				final List<Integer> quests = new ArrayList<>();
				for (String q : parts[0].split(","))
				{
					if (!q.isEmpty())
					{
						quests.add(Integer.parseInt(q));
					}
				}
				final Map<Integer, Integer> bag = new HashMap<>();
				for (String item : parts[2].split(";"))
				{
					if (!item.isEmpty())
					{
						final String[] kv = item.split(":");
						bag.put(Integer.parseInt(kv[0]), Integer.parseInt(kv[1]));
					}
				}
				return new State(quests, Integer.parseInt(parts[1]), bag);
			}
			catch (RuntimeException e)
			{
				return null;
			}
		}

		/** @return whether every quest is done */
		public boolean finished()
		{
			return quests.isEmpty();
		}
	}

	/**
	 * What a step did.
	 * @param state where the bot is now
	 * @param exp experience the quest gave (0 until its last task)
	 * @param sp skill points the quest gave
	 * @param done the quest that was finished, or 0
	 * @param reward the reward items the finished quest gave (the chosen one when it offers a choice), empty until then
	 */
	public record Advance(State state, long exp, long sp, int done, Map<Integer, Integer> reward)
	{
		public Advance(State state, long exp, long sp, int done)
		{
			this(state, exp, sp, done, Map.of());
		}
	}

	/**
	 * Who may take a side quest (a quest a bot takes for its own reward, not for a class change or its pet), read from the start branch of the script's
	 * onTalk (side_quests.tsv, build_side_quests.py).
	 * @param minLevel the lowest level the script lets start it
	 * @param maxLevel the highest (the script's own cap, else {@link #SIDE_LEVEL_SPAN} above minLevel: a bot does not go back to quests far below it)
	 * @param races the races the script lets start it (empty: any)
	 * @param mage 1: mystics only, 0: fighters only, -1: either
	 * @param repeat whether a bot may take it again once finished (the script ends it with exitQuest(true))
	 * @param after quests that must be done first
	 * @param classes the classes the script lets start it (empty: any)
	 * @param gates the start conditions beyond level, race and class (side_gate: subclass>=N, noble, clan_level>=N, clan_leader, academy_pair, pk>=N,
	 *            pet_level>=N, cabal_dawn, cabal_dusk, item:ID or item:IDxN (holds it), other:... (never met)), empty for none
	 */
	public record Side(int minLevel, int maxLevel, Set<String> races, int mage, boolean repeat, Set<Integer> after, Set<Integer> classes, Set<String> gates)
	{
		/**
		 * @param level the bot's level
		 * @param race its race (ColdBot.getRace: Human, Elf, DarkElf, Orc, Dwarf)
		 * @param mystic whether its class is a mystic
		 * @param classId its class
		 * @param done whether it has finished a quest
		 * @param quest this quest's number
		 * @return whether the bot may start it
		 */
		public boolean allows(int level, String race, boolean mystic, int classId, IntPredicate done, int quest)
		{
			return allows(level, race, mystic, classId, done, quest, gate -> false);
		}

		/**
		 * As {@link #allows(int, String, boolean, int, IntPredicate, int)}, with the bot's side gates.
		 * @param gate whether the bot meets one gate (an {@code other:} gate is never met)
		 */
		public boolean allows(int level, String race, boolean mystic, int classId, IntPredicate done, int quest, java.util.function.Predicate<String> gate)
		{
			return gatesOpen(gate) && (classes.isEmpty() || classes.contains(classId)) && (level >= minLevel) && (level <= maxLevel) && (races.isEmpty() || races.contains(race)) && ((mage < 0) || ((mage == 1) == mystic)) && (repeat || !done.test(quest)) && after.stream().allMatch(done::test);
		}

		/**
		 * @param pkKills the bot's PK count (the {@code pk>=N} gate)
		 * @see #allows(int, String, boolean, int, IntPredicate, int, java.util.function.Predicate)
		 */
		public boolean allows(int level, String race, boolean mystic, int classId, IntPredicate done, int quest, int pkKills)
		{
			return allows(level, race, mystic, classId, done, quest, pkGate(pkKills));
		}

		/**
		 * @param gate whether the bot meets one gate
		 * @return whether it meets every side gate ({@code other:} gates, prose for the hand-folded cases, never)
		 */
		public boolean gatesOpen(java.util.function.Predicate<String> gate)
		{
			for (String g : gates)
			{
				if ((g.startsWith("other:") && !SIN_EATER_GATE.equals(g)) || !gate.test(g))
				{
					return false;
				}
			}
			return true;
		}

		/** @return whether the quest opens with no gate at all */
		public boolean gatesOpen()
		{
			return gatesOpen(gate -> false);
		}

		/**
		 * @param pkKills the bot's PK count
		 * @return whether the bot meets the side gates it can: {@code pk>=N} from its PK count, and Q422's Sin Eater gate counted as met. The other gates stay closed.
		 *         shortcut: a bot has no Sin Eater to level, so the quest's run stands for one Sin Eater level (ColdKarma.reliefRoll); upgrade when bot pets level on hunts
		 */
		public boolean gatesOpen(int pkKills)
		{
			return gatesOpen(pkGate(pkKills));
		}
	}

	/** Q422's side_gate text for the Sin Eater (side_quests.tsv). */
	public static final String SIN_EATER_GATE = "other:Sin Eater pet gains a level before the final hand-in";

	/**
	 * @param pkKills the bot's PK count
	 * @return the gates a PK count meets: {@code pk>=N}, and Q422's Sin Eater gate (counted as met)
	 */
	public static java.util.function.Predicate<String> pkGate(int pkKills)
	{
		return gate -> SIN_EATER_GATE.equals(gate) || (gate.startsWith("pk>=") && (pkKills >= Integer.parseInt(gate.substring(4).trim())));
	}

	/** Levels above a side quest's lowest start level a bot still takes it, when the script sets no cap (it does not go back to quests far below it). */
	public static final int SIDE_LEVEL_SPAN = 10;

	/** The quests the runner walks and the class changes they belong to. */
	public static final class Data
	{
		private final Map<Integer, Side> _sides = new TreeMap<>();

		/** @return the side quests the runner walks, each with who may take it (quest number order) */
		public Map<Integer, Side> sides()
		{
			final Map<Integer, Side> out = new TreeMap<>(_sides);
			out.keySet().retainAll(_plans.keySet());
			return out;
		}

		private final Map<Integer, Plan> _plans = new HashMap<>();
		private final Map<Integer, Set<Integer>> _unrated = new HashMap<>(); // quest -> the reward items its script gives with giveItems (no quest reward rate)

		/**
		 * @param quest a quest
		 * @param item a reward item (57 for adena)
		 * @param count the count the plan gives
		 * @return the count the server gives: the script's rewardItems / giveAdena(.., true) take the quest reward rate, giveItems does not (reward_unrated)
		 */
		public long rewarded(int quest, int item, long count)
		{
			return _unrated.getOrDefault(quest, Set.of()).contains(item) ? count : rewardItem(item, count);
		}

		private final Map<Integer, Map<Integer, Integer>> _mystic = new HashMap<>(); // quest -> what a mystic's reward changes (item -> count, 0 takes it out)

		/**
		 * @param quest a quest
		 * @param reward the reward the plan gives (a fighter's)
		 * @param mystic whether the bot is a mystic (the script's isMageClass)
		 * @return the reward for that bot: a mystic's reward changes the items the table's reward_mystic column lists (spiritshots for soulshots, a staff for a sword)
		 */
		public Reward forClass(int quest, Reward reward, boolean mystic)
		{
			final Map<Integer, Integer> changes = mystic ? _mystic.get(quest) : null;
			if ((changes == null) || (reward == null))
			{
				return reward;
			}
			final Map<Integer, Integer> items = new LinkedHashMap<>(reward.items());
			changes.forEach((item, count) ->
			{
				if (count > 0)
				{
					items.put(item, count);
				}
				else
				{
					items.remove(item);
				}
			});
			return new Reward(items, reward.exp(), reward.sp());
		}
		private final Map<Integer, String> _timers = new HashMap<>();
		private final Map<Long, List<Integer>> _changes = new HashMap<>();
		private final Map<Long, Long> _costs = new HashMap<>();

		/**
		 * @param quest a quest
		 * @param task a task's index in it
		 * @return the adena the bot pays at that visit for what it hands over beyond quest items (bought materials), 0 for none
		 */
		public long cost(int quest, int task)
		{
			return _costs.getOrDefault(key(quest, task), 0L);
		}

		/** @return the adena all the visits of a quest cost together */
		public long totalCost(int quest)
		{
			final Plan plan = _plans.get(quest);
			long total = 0L;
			for (int task = 0; (plan != null) && (task < plan.tasks().size()); task++)
			{
				total += cost(quest, task);
			}
			return total;
		}

		/** @return the plan of a quest, or null when it stays on the timer */
		public Plan plan(int quest)
		{
			return _plans.get(quest);
		}

		/**
		 * @param from the class the bot changes from
		 * @param target the class it becomes
		 * @return the quests of the change, or null when the tables do not list it
		 */
		public List<Integer> quests(int from, int target)
		{
			return _changes.get(key(from, target));
		}

		/**
		 * @param from the class the bot changes from
		 * @param target the class it becomes
		 * @return why the change stays on the flat quest timer ({@code shortcut: <limit>, <when to upgrade>}), or null when the runner walks every quest of it
		 */
		public String timerReason(int from, int target)
		{
			final List<Integer> quests = quests(from, target);
			if (quests == null)
			{
				return "shortcut: the change has no quest list in quest_classes.tsv, upgrade by listing it";
			}
			for (int q : quests)
			{
				if (!_plans.containsKey(q))
				{
					return "Q" + q + ": " + _timers.getOrDefault(q, "shortcut: not read from the quest scripts, upgrade by modelling it");
				}
			}
			return null;
		}

		/**
		 * Takes quests out of the runner (quests.ini set to False): a class change that needs one runs on the flat quest timer, a pet quest is not taken.
		 * @param off the quest numbers as the scripts have them (419 also takes out the per-race plans 41900-41904, 373 the noblesse path's 37301-37302)
		 */
		public void disable(Set<Integer> off)
		{
			for (int q : Set.copyOf(_plans.keySet()))
			{
				if (off.contains(q) || ((q >= 41900) && (q <= 41904) && off.contains(419)) || ((q >= 37301) && (q <= 37302) && off.contains(373)))
				{
					_plans.remove(q);
					_timers.put(q, "off in quests.ini");
				}
			}
		}

		/** @return the quest numbers the runner walks */
		public Set<Integer> planned()
		{
			return Collections.unmodifiableSet(_plans.keySet());
		}

		/** @return every monster some hunt of a walked quest collects from (a live bot's kill of one rolls the quest drop) */
		public Set<Integer> monsters()
		{
			final Set<Integer> out = new HashSet<>();
			_plans.values().forEach(plan -> plan.tasks().forEach(task -> task.hunts().forEach(hunt -> out.addAll(hunt.monsters()))));
			return out;
		}
	}

	private ColdQuest()
	{
	}

	private static long key(int from, int target)
	{
		return (((long) from) << 32) | target;
	}

	/**
	 * Reads the quest tables.
	 * @param dir the folder with quest_steps.tsv and quest_classes.tsv
	 * @param knownMonster whether the server knows this monster (a quest hunting one it lacks stays on the timer), or null for all
	 * @return the data
	 * @throws IOException when a table cannot be read
	 */
	public static Data load(Path dir, IntPredicate knownMonster) throws IOException
	{
		final Data data = new Data();
		final Map<Integer, Map<Integer, List<Map<String, String>>>> byQuest = new HashMap<>();
		final Map<Integer, String> names = new HashMap<>();
		final Set<Integer> notRun = new HashSet<>();
		for (Map<String, String> r : table(dir.resolve("quest_steps.tsv")))
		{
			final int quest = Integer.parseInt(r.get("quest_id"));
			names.put(quest, r.get("quest_name"));
			if (!"yes".equals(r.get("quest_run")))
			{
				data._timers.putIfAbsent(quest, r.get("quest_timer_reason"));
				notRun.add(quest);
			}
			else if (!r.get("task").isEmpty())
			{
				byQuest.computeIfAbsent(quest, k -> new HashMap<>()).computeIfAbsent(Integer.parseInt(r.get("task")), k -> new ArrayList<>()).add(r);
			}
		}
		for (Map.Entry<Integer, Map<Integer, List<Map<String, String>>>> q : byQuest.entrySet())
		{
			if (notRun.contains(q.getKey()))
			{
				continue;
			}
			final Plan plan = plan(q.getKey(), names.get(q.getKey()), q.getValue(), knownMonster);
			if (plan.tasks().isEmpty() || (plan.tasks().get(plan.tasks().size() - 1).reward() == null))
			{
				data._timers.put(q.getKey(), "shortcut: the quest has no step that gives its reward, upgrade by reading it");
			}
			else if (plan.tasks().stream().anyMatch(t -> t.hunt() && (t.ground() == null)))
			{
				data._timers.put(q.getKey(), "shortcut: a hunt has a monster the server does not know (NpcData), upgrade by fixing quest_steps.tsv");
			}
			else
			{
				data._plans.put(q.getKey(), plan);
			}
		}
		for (Map<String, String> r : table(dir.resolve("quest_classes.tsv")))
		{
			final List<Integer> quests = new ArrayList<>();
			for (String q : r.get("quests").split(";"))
			{
				quests.add(Integer.parseInt(q.replaceFirst("^Q0*", "")));
			}
			data._changes.put(key(Integer.parseInt(r.get("from_class_id")), Integer.parseInt(r.get("class_id"))), quests);
		}
		return data;
	}

	/**
	 * Adds plans written outside the generator to the data: the pet quests (pet_quests.tsv, build_pet_quests.py), the class quests the generator leaves on
	 * the timer, folded by hand (class_quests.tsv, build_class_quests.py), and the Sagas (saga_quests.tsv, build_saga_quests.py). Same columns as
	 * quest_steps.tsv, plus the adena a visit costs; a plan here is walked in place of the timer.
	 * @param data the class quest data
	 * @param file the table
	 * @param knownMonster whether the server knows this monster
	 * @throws IOException when the table cannot be read
	 */
	public static void loadPlans(Data data, Path file, IntPredicate knownMonster) throws IOException
	{
		final Map<Integer, Map<Integer, List<Map<String, String>>>> byQuest = new HashMap<>();
		final Map<Integer, String> names = new HashMap<>();
		for (Map<String, String> r : table(file))
		{
			final int quest = Integer.parseInt(r.get("quest_id"));
			names.put(quest, r.get("quest_name"));
			byQuest.computeIfAbsent(quest, k -> new HashMap<>()).computeIfAbsent(Integer.parseInt(r.get("task")), k -> new ArrayList<>()).add(r);
			if (!r.getOrDefault("reward_unrated", "").isEmpty())
			{
				final Set<Integer> unrated = new HashSet<>();
				for (String id : r.get("reward_unrated").split(";"))
				{
					unrated.add(Integer.parseInt(id.trim()));
				}
				data._unrated.put(quest, unrated);
			}
			if (!r.getOrDefault("reward_mystic", "").isEmpty())
			{
				data._mystic.put(quest, items(r.get("reward_mystic")));
			}
			if (!r.getOrDefault("adena", "").isEmpty())
			{
				data._costs.put(key(quest, Integer.parseInt(r.get("task")) - 1), Long.parseLong(r.get("adena")));
			}
		}
		for (Map.Entry<Integer, Map<Integer, List<Map<String, String>>>> q : byQuest.entrySet())
		{
			final Plan plan = plan(q.getKey(), names.get(q.getKey()), q.getValue(), knownMonster);
			if (!plan.tasks().isEmpty() && (plan.tasks().get(plan.tasks().size() - 1).reward() != null) && plan.tasks().stream().noneMatch(t -> t.hunt() && (t.ground() == null)))
			{
				data._plans.put(q.getKey(), plan);
				final Map<String, String> first = q.getValue().values().iterator().next().get(0);
				if (!first.getOrDefault("side_min", "").isEmpty())
				{
					final int min = Integer.parseInt(first.get("side_min"));
					final String max = first.getOrDefault("side_max", "");
					final String races = first.getOrDefault("side_races", "");
					data._sides.put(q.getKey(), new Side(min, max.isEmpty() ? (min + SIDE_LEVEL_SPAN) : Integer.parseInt(max), races.isEmpty() ? Set.of() : Set.of(races.split(";")), first.getOrDefault("side_mage", "").isEmpty() ? -1 : Integer.parseInt(first.get("side_mage")), "yes".equals(first.get("side_repeat")), new HashSet<>(ints(first.getOrDefault("side_after", ""))), new HashSet<>(ints(first.getOrDefault("side_classes", ""))), first.getOrDefault("side_gate", "").isEmpty() ? Set.of() : Set.of(first.get("side_gate").split(";"))));
				}
			}
		}
	}

	private static Plan plan(int id, String name, Map<Integer, List<Map<String, String>>> rows, IntPredicate known)
	{
		final List<Task> tasks = new ArrayList<>();
		for (Map.Entry<Integer, List<Map<String, String>>> e : new TreeMap<>(rows).entrySet())
		{
			final List<Map<String, String>> group = e.getValue();
			final Map<String, String> first = group.get(0);
			final boolean hunt = "hunt".equals(first.get("kind")) || "unparsed".equals(first.get("kind"));
			final boolean raid = "raid".equals(first.get("kind"));
			final List<Hunt> raids = new ArrayList<>();
			for (Map<String, String> r : raid ? group : List.<Map<String, String>> of())
			{
				final int boss = Integer.parseInt(r.get("monster_ids"));
				raids.add(new Hunt(Set.of(boss), r.get("item_id").isEmpty() ? -boss : Integer.parseInt(r.get("item_id")), 1, r.get("chance").isEmpty() ? 1.0 : Double.parseDouble(r.get("chance")), 1, Set.of(), List.of(), List.of()));
			}
			final List<Hunt> hunts = new ArrayList<>();
			Ground ground = null;
			if (hunt)
			{
				for (Map<String, String> r : group)
				{
					final Set<Integer> monsters = new HashSet<>(ints(r.get("monster_ids")));
					final boolean item = !r.get("item_id").isEmpty();
					hunts.add(new Hunt(monsters, item ? Integer.parseInt(r.get("item_id")) : -e.getKey(), !r.get("need_count").isEmpty() ? Integer.parseInt(r.get("need_count")) : 1, r.get("chance").isEmpty() ? 1.0 : Double.parseDouble(r.get("chance")), r.get("count_rule").isEmpty() ? 1 : Integer.parseInt(r.get("count_rule")), new HashSet<>(ints(r.get("equip_item"))), r.get("requires").isEmpty() ? List.of() : List.of(r.get("requires").split(";")), ints(r.getOrDefault("drop_pool", ""))));
				}
				ground = ground(first.get("ground"), known);
			}
			final Map<String, String> last = group.get(group.size() - 1);
			final boolean done = "done".equals(last.get("next_step"));
			tasks.add(new Task(e.getKey(), (hunt || raid) ? 0 : Integer.parseInt(first.get("npc_id")), first.get("npc_name"), (hunt || raid) ? null : npcAt(first), items(first.get("gives")), items(first.get("takes")), hunts, ground, done ? items(last.get("reward_items")) : null, done ? number(last.get("reward_exp")) : 0, done ? number(last.get("reward_sp")) : 0, done ? spPerItem(last.get("sp_per_item")) : null, "fish".equals(first.get("kind")) ? Integer.parseInt(first.get("item_id")) : 0, raids, done ? choices(last.getOrDefault("reward_choice", "")) : List.of()));
		}
		return new Plan(id, name, tasks);
	}

	/** Where an NPC stands: its spawn in the datapack, else the point the quest script spawns it at; null when the script spawns it on the spot. */
	private static Point npcAt(Map<String, String> r)
	{
		String text = r.get("npc_spawns");
		if (text.isEmpty())
		{
			text = "";
			for (String entry : r.get("spawn_at").split(";"))
			{
				if (entry.startsWith(r.get("npc_id") + "@"))
				{
					text = entry.substring(entry.indexOf('@') + 1).split("\\|")[0];
				}
			}
		}
		else
		{
			text = text.split("[|;]")[0]; // the first of several spawns ("group@x,y,z;group@x,y,z;(+N more)")
			text = text.substring(text.indexOf('@') + 1);
		}
		text = text.replaceFirst("x\\d+$", ""); // "x,y,zxN": N of them stand there
		final String[] xyz = text.split(",");
		return (xyz.length == 3) ? new Point(Integer.parseInt(xyz[0].trim()), Integer.parseInt(xyz[1].trim()), Integer.parseInt(xyz[2].trim())) : null;
	}

	/** "base:per:free:item;item" (quest_steps.tsv sp_per_item), or null when blank */
	private static SpPerItem spPerItem(String text)
	{
		if ((text == null) || text.isEmpty())
		{
			return null;
		}
		final String[] p = text.split(":");
		return new SpPerItem(Long.parseLong(p[0]), Long.parseLong(p[1]), Integer.parseInt(p[2]), new HashSet<>(ints(p[3])));
	}

	static Ground ground(String text, IntPredicate known)
	{
		if (text.isEmpty())
		{
			return null;
		}
		final String[] p = text.split(":", 4);
		final boolean here = p[0].equals("H");
		final Map<Integer, Integer> counts = new LinkedHashMap<>();
		for (String m : (here ? text.substring(2) : p[3]).split(";"))
		{
			final String[] kv = m.split("=");
			final int id = Integer.parseInt(kv[0]);
			if ((known != null) && !known.test(id))
			{
				return null;
			}
			counts.put(id, Integer.parseInt(kv[1]));
		}
		if (here)
		{
			return new Ground('H', null, 0, counts);
		}
		final String[] xyz = p[1].split(",");
		return new Ground(p[0].charAt(0), new Point(Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2])), Double.parseDouble(p[2]), counts);
	}

	private static List<Integer> ints(String text)
	{
		final List<Integer> out = new ArrayList<>();
		for (String s : text.split(";"))
		{
			if (s.matches("\\d+"))
			{
				out.add(Integer.parseInt(s));
			}
		}
		return out;
	}

	private static long number(String text)
	{
		return text.matches("\\d+") ? Long.parseLong(text) : 0L;
	}

	/** "opt|opt", each option "id:count;exp:N;sp:N" (reward_choice), or no options for blank text */
	private static List<Reward> choices(String text)
	{
		final List<Reward> out = new ArrayList<>();
		for (String option : text.isEmpty() ? new String[0] : text.split("\\|"))
		{
			long exp = 0L;
			long sp = 0L;
			for (String s : option.split(";"))
			{
				exp = s.startsWith("exp:") ? Long.parseLong(s.substring(4)) : exp;
				sp = s.startsWith("sp:") ? Long.parseLong(s.substring(3)) : sp;
			}
			out.add(new Reward(items(option), exp, sp));
		}
		return out;
	}

	/** "id:count;id:count" (count -1: all of it); a count the script computes ("7562:expr:..") is left out. */
	private static Map<Integer, Integer> items(String text)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		for (String s : text.split(";"))
		{
			if (s.matches("\\d+:-?\\d+"))
			{
				final String[] kv = s.split(":");
				out.put(Integer.parseInt(kv[0]), Integer.parseInt(kv[1]));
			}
		}
		return out;
	}

	private static List<Map<String, String>> table(Path file) throws IOException
	{
		final List<Map<String, String>> out = new ArrayList<>();
		try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8))
		{
			final String[] header = reader.readLine().split("\t", -1);
			String line;
			while ((line = reader.readLine()) != null)
			{
				if (line.isBlank())
				{
					continue;
				}
				final String[] cells = line.split("\t", -1);
				final Map<String, String> row = new HashMap<>();
				for (int i = 0; i < header.length; i++)
				{
					row.put(header[i], (i < cells.length) ? cells[i] : "");
				}
				out.add(row);
			}
		}
		return out;
	}

	// ----------------------------------------------------------------------------- a bot's quest

	/**
	 * @param data the tables
	 * @param from the class the bot changes from
	 * @param target the class it becomes
	 * @return the start of its quests, or null when the change stays on the timer
	 */
	public static State begin(Data data, int from, int target)
	{
		final List<Integer> quests = data.quests(from, target);
		return ((quests == null) || (data.timerReason(from, target) != null)) ? null : new State(new ArrayList<>(quests), 0, new HashMap<>());
	}

	/**
	 * @param data the tables
	 * @param state the bot's place
	 * @return the task it is on, or null when its quests are done
	 */
	public static Task current(Data data, State state)
	{
		if ((state == null) || state.finished())
		{
			return null;
		}
		final Plan plan = data.plan(state.quests().get(0));
		return ((plan == null) || (state.task() >= plan.tasks().size())) ? null : plan.tasks().get(state.task());
	}

	/** @return the name of the quest the state is on */
	public static String name(Data data, State state)
	{
		final Plan plan = ((state == null) || state.finished()) ? null : data.plan(state.quests().get(0));
		return (plan == null) ? "" : plan.name();
	}

	/**
	 * A visit: the NPC takes and gives its items; the last task of a quest gives the quest's reward.
	 * @return the new place
	 */
	public static Advance visit(Data data, State state)
	{
		return visit(data, state, null);
	}

	/**
	 * A visit, the reward of a choice picked by its worth.
	 * @param worth what a reward is worth to the bot (NaN: cannot tell), or null to take the first
	 * @return the new place
	 */
	public static Advance visit(Data data, State state, ToDoubleFunction<Reward> worth)
	{
		final Task task = current(data, state);
		final Map<Integer, Integer> bag = new HashMap<>(state.bag());
		for (Map.Entry<Integer, Integer> e : task.takes().entrySet())
		{
			final int have = bag.getOrDefault(e.getKey(), 0);
			final int left = (e.getValue() < 0) ? 0 : Math.max(0, have - e.getValue());
			if (left > 0)
			{
				bag.put(e.getKey(), left);
			}
			else
			{
				bag.remove(e.getKey());
			}
		}
		task.gives().forEach((item, count) -> bag.merge(item, count, Integer::sum));
		return next(data, state, bag, worth);
	}

	/**
	 * A stalled quest finished without walking the rest of it (FPC-434): its reward, as its last task gives it, and the place after it
	 * (the next quest of the run, or done).
	 * @param worth what a reward is worth to the bot (NaN: cannot tell), or null to take the first
	 * @return the new place, or a no-op advance when the state is done or its quest has no plan
	 */
	public static Advance skip(Data data, State state, ToDoubleFunction<Reward> worth)
	{
		final Plan plan = ((state == null) || state.finished()) ? null : data.plan(state.quests().get(0));
		if ((plan == null) || plan.tasks().isEmpty())
		{
			return new Advance(state, 0, 0, 0);
		}
		final Map<Integer, Integer> bag = new HashMap<>(state.bag());
		return next(data, new State(state.quests(), plan.tasks().size() - 1, bag), new HashMap<>(bag), worth);
	}

	/** The next task, or the next quest after the last task (which gives the reward, the best of a choice). */
	private static Advance next(Data data, State state, Map<Integer, Integer> bag, ToDoubleFunction<Reward> worth)
	{
		final Plan plan = data.plan(state.quests().get(0));
		final Task task = plan.tasks().get(state.task());
		bag.keySet().removeIf(key -> key <= 0); // a task's own marks (kill counts -task, raid kills -boss, the raid wait RAID_WAIT_KEY) end with it: a later task with the same number must count from 0
		if (state.task() + 1 < plan.tasks().size())
		{
			return new Advance(new State(state.quests(), state.task() + 1, bag), 0, 0, 0);
		}
		final Reward reward = best(task, worth);
		reward.items().forEach((item, count) -> bag.merge(item, count, Integer::sum));
		return new Advance(new State(new ArrayList<>(state.quests().subList(1, state.quests().size())), 0, bag), reward.exp(), reward.sp() + ((task.spPerItem() == null) ? 0L : task.spPerItem().sp(state.bag())), plan.id(), reward.items());
	}

	/**
	 * @param task a quest's last task
	 * @param worth what a reward is worth to the bot (NaN: cannot tell), or null
	 * @return its reward: of a choice the one worth most (the first on a tie, or when any option cannot be valued), else its only one
	 */
	public static Reward best(Task task, ToDoubleFunction<Reward> worth)
	{
		if (task.choices().isEmpty())
		{
			return new Reward(task.reward(), task.exp(), task.sp());
		}
		Reward best = task.choices().get(0);
		if (worth == null)
		{
			return best;
		}
		double top = worth.applyAsDouble(best);
		for (Reward option : task.choices())
		{
			final double value = worth.applyAsDouble(option);
			if (Double.isNaN(value) || Double.isNaN(top))
			{
				return task.choices().get(0);
			}
			if (value > top)
			{
				best = option;
				top = value;
			}
		}
		return best;
	}

	/**
	 * The bot's raid party killed a boss: a raid stop wanting it rolls its item (the script's chance), and the stop is done when every boss of it is.
	 * @param boss the boss killed
	 * @param worth what a reward is worth to the bot, or null
	 * @return the new place (the same state when the stop does not want this boss or its roll missed)
	 */
	public static Advance raidKill(Data data, State state, int boss, Random random, ToDoubleFunction<Reward> worth)
	{
		final Task task = current(data, state);
		if ((task == null) || !task.raid())
		{
			return new Advance(state, 0, 0, 0);
		}
		final Map<Integer, Integer> bag = new HashMap<>(state.bag());
		for (Hunt raid : task.raids())
		{
			if (raid.monsters().contains(boss) && !bag.containsKey(raid.item()) && ((raid.chance() >= 1.0) || (random.nextDouble() < raid.chance())))
			{
				bag.put(raid.item(), 1);
			}
		}
		if (task.raids().stream().allMatch(r -> bag.containsKey(r.item())))
		{
			return next(data, state, bag, worth);
		}
		return new Advance(new State(state.quests(), state.task(), bag), 0, 0, 0);
	}

	/**
	 * @return the hunt that collects the pieces of this one when this one is a product (the pieces are handed over for it when enough are held, as Q00217_TestimonyOfTrust.java:563-570
	 *         turns ten Giant Aphids into Honey Dew), else null: the same monsters, a piece that may only drop while the product is not held
	 */
	private static Hunt pieceOf(Task task, Hunt product)
	{
		return (product.need() != 1) ? null : task.hunts().stream().filter(h -> (h != product) && (h.need() > 1) && h.monsters().equals(product.monsters()) && h.requires().contains("lacks " + product.item())).findFirst().orElse(null);
	}

	private static boolean done(Task task, Hunt hunt, Map<Integer, Integer> bag)
	{
		if (!hunt.pool().isEmpty())
		{
			return bag.keySet().containsAll(hunt.pool());
		}
		final Hunt product = task.hunts().stream().filter(p -> pieceOf(task, p) == hunt).findFirst().orElse(null);
		return (bag.getOrDefault(hunt.item(), 0) >= hunt.need()) || ((product != null) && bag.containsKey(product.item()));
	}

	/** @return whether the bot holds one of the wielded items a hunt needs (none needed: yes) */
	private static boolean equipped(Hunt hunt, Map<Integer, Integer> bag)
	{
		return hunt.equip().isEmpty() || hunt.equip().stream().anyMatch(bag::containsKey);
	}

	private static boolean allowed(Hunt hunt, Map<Integer, Integer> bag)
	{
		for (String c : hunt.requires())
		{
			final int item = Integer.parseInt(c.substring(c.indexOf(' ') + 1).trim());
			if (c.startsWith("has") != bag.containsKey(item))
			{
				return false;
			}
		}
		return equipped(hunt, bag);
	}

	/**
	 * The drops of the kills of a span: each kill of a monster a hunt wants rolls that hunt's chance, and a drop adds the script's count (never past what the
	 * hunt needs). The task is done when every drop it collects is in the bag.
	 * @param killed the npc ids killed
	 * @return the new place (the same state when nothing changed), advanced past the hunt when it is done
	 */
	public static Advance kills(Data data, State state, List<Integer> killed, Random random)
	{
		return kills(data, state, killed, random, null);
	}

	/** kills(...) with a reward choice picked by its worth (null: the first). */
	public static Advance kills(Data data, State state, List<Integer> killed, Random random, ToDoubleFunction<Reward> worth)
	{
		final Task task = current(data, state);
		if ((task == null) || !task.hunt())
		{
			return new Advance(state, 0, 0, 0);
		}
		final Map<Integer, Integer> bag = new HashMap<>(state.bag());
		for (int npc : killed)
		{
			for (Hunt hunt : task.hunts())
			{
				if (pieceOf(task, hunt) != null)
				{
					continue; // a product comes from its pieces, not from a roll of its own
				}
				if (!hunt.pool().isEmpty() && hunt.monsters().contains(npc) && allowed(hunt, bag))
				{
					bag.putIfAbsent(hunt.pool().get(random.nextInt(hunt.pool().size())), 1); // Q00403_PathOfTheRogue.java:277-280
				}
				else if (hunt.pool().isEmpty() && hunt.monsters().contains(npc) && (bag.getOrDefault(hunt.item(), 0) < hunt.need()) && allowed(hunt, bag) && ((hunt.chance() >= 1.0) || (random.nextDouble() < hunt.chance())))
				{
					bag.put(hunt.item(), Math.min(hunt.need(), bag.getOrDefault(hunt.item(), 0) + hunt.perDrop()));
				}
			}
		}
		for (Hunt product : task.hunts())
		{
			final Hunt piece = pieceOf(task, product);
			if ((piece != null) && (bag.getOrDefault(piece.item(), 0) >= piece.need()))
			{
				bag.remove(piece.item());
				bag.put(product.item(), 1);
			}
		}
		if (task.hunts().stream().allMatch(h -> done(task, h, bag)))
		{
			return next(data, state, bag, worth);
		}
		return new Advance(new State(state.quests(), state.task(), bag), 0, 0, 0);
	}

	/**
	 * Monsters for the old kill model, which has kill counts but no fights: the hunt's ground monsters by their share of it.
	 * @param kills how many
	 * @return their npc ids
	 */
	public static List<Integer> sample(Task task, double kills, Random random)
	{
		final List<Integer> out = new ArrayList<>();
		final int total = task.ground().counts().values().stream().mapToInt(Integer::intValue).sum();
		final int n = (int) Math.floor(kills) + ((random.nextDouble() < (kills - Math.floor(kills))) ? 1 : 0);
		for (int i = 0; (i < n) && (total > 0); i++)
		{
			int pick = random.nextInt(total);
			for (Map.Entry<Integer, Integer> e : task.ground().counts().entrySet())
			{
				if ((pick -= e.getValue()) < 0)
				{
					out.add(e.getKey());
					break;
				}
			}
		}
		return out;
	}

	/** How far from the ground a zone that lists its monsters may be and still be where they are fought (the quest tool's own HUNT_RADIUS). */
	private static final double LISTED_REACH = 30_000;
	/**
	 * How much farther than the nearest zone that lists the ground's monsters another such zone may be and still be preferred for holding more of them:
	 * a split ground's nearest area can hold one spawn of the quest monster while the area beside it holds ten.
	 */
	private static final double HOLDER_SLACK = 6_000;
	/**
	 * FPC-722: how much farther than the nearest holder another may be and still take a share of the bots, when they are spread: the five areas
	 * of Plains of the Lizardmen lie within 12,000 of each other, while the area holding the most is 4,000 from the Trial of Duty's ground.
	 */
	private static final double SPREAD_SLACK = 12_000;

	/**
	 * @param catalog the catalog
	 * @param ground the hunt's ground
	 * @return among the hunting zones that list the ground's monsters within {@link #LISTED_REACH} (on the same land), the one holding the most spawns of them
	 *         no more than {@link #HOLDER_SLACK} farther than the nearest such zone (a split ground's nearest part may hold one of them while a sibling part holds
	 *         many); else the nearest zone (the walk to the real spawns is not modelled); null for a ground on the spot
	 */
	public static ZoneCatalog.Zone zoneOf(ZoneCatalog catalog, Ground ground)
	{
		return zoneOf(catalog, ground, 0L);
	}

	/**
	 * FPC-722: the same, spread over the bots. With a seed (a bot's id), each holder no more than {@link #SPREAD_SLACK} farther than the nearest is
	 * picked with a chance in proportion to the spawns of the ground's monsters it lists, the same pick for the same bot every time. 45 of 55 bots on
	 * second class quests hunted the 9 Leto Lizardmen of Plains of the Lizardmen Area 5 (the area listing the most), while Areas 1, 2 and 4 listing 10
	 * more stood nearly empty.
	 * @param seed the bot's id, or 0 for the area listing the most (as before)
	 * @return see {@link #zoneOf(ZoneCatalog, Ground)}
	 */
	public static ZoneCatalog.Zone zoneOf(ZoneCatalog catalog, Ground ground, long seed)
	{
		if ((ground == null) || (ground.at() == null))
		{
			return null;
		}
		ZoneCatalog.Zone best = null;
		double bestDistance = Double.MAX_VALUE;
		final List<ZoneCatalog.Zone> holders = new ArrayList<>();
		final List<double[]> held = new ArrayList<>(); // per holder: its nearest spot's distance, the spawns of the ground's monsters it lists
		double nearestHolder = Double.MAX_VALUE;
		for (ZoneCatalog.Zone zone : catalog.zones())
		{
			int spawns = 0;
			for (ZoneCatalog.Monster monster : zone.monsters())
			{
				if (ground.counts().containsKey(monster.npcId()))
				{
					spawns += Math.max(1, monster.count());
				}
			}
			double reach = Double.MAX_VALUE;
			for (Point spot : zone.spots())
			{
				final double d = spot.distance(ground.at());
				if (d < bestDistance)
				{
					best = zone;
					bestDistance = d;
				}
				if ((spawns > 0) && (d < reach) && catalog.sameLand(spot, ground.at())) // not across water
				{
					reach = d;
				}
			}
			if (reach <= LISTED_REACH)
			{
				holders.add(zone);
				held.add(new double[] { reach, spawns });
				nearestHolder = Math.min(nearestHolder, reach);
			}
		}
		ZoneCatalog.Zone holder = null;
		double[] top = null;
		double total = 0;
		for (int i = 0; i < holders.size(); i++)
		{
			final double[] h = held.get(i);
			if (h[0] <= (nearestHolder + SPREAD_SLACK))
			{
				total += h[1];
			}
			if ((h[0] <= (nearestHolder + HOLDER_SLACK)) && ((top == null) || (h[1] > top[1]) || ((h[1] == top[1]) && (h[0] < top[0]))))
			{
				holder = holders.get(i);
				top = h;
			}
		}
		if ((seed != 0L) && (total > 0))
		{
			double roll = spreadRoll(seed, ground.at()) * total;
			for (int i = 0; i < holders.size(); i++)
			{
				final double[] h = held.get(i);
				if ((h[0] <= (nearestHolder + SPREAD_SLACK)) && (h[1] > 0))
				{
					roll -= h[1];
					if (roll < 0)
					{
						return holders.get(i);
					}
				}
			}
		}
		return (holder != null) ? holder : best;
	}

	/** @return a number in [0, 1) fixed by the bot and the ground (a mix of both), so the same bot picks the same area for the same hunt */
	static double spreadRoll(long seed, Point at)
	{
		long z = seed ^ (((long) at.x() * 0x9E3779B97F4A7C15L) + ((long) at.y() * 0xC2B2AE3D27D4EB4FL));
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		z = z ^ (z >>> 31);
		return (z >>> 11) * 0x1.0p-53;
	}
}
