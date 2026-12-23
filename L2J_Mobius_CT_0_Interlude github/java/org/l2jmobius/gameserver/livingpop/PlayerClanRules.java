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
package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The rules and the saved state of a real player's clan that has living bots in it (the clan desk, FPC-753 to FPC-758): how the
 * clan's raid boss loot is routed, whether its bots take upgrades from the clan warehouse, the goals its leader set, and the party
 * lineups its players saved. Pure: no game types, so it is tested on its own. {@link LivingClanDesk} runs it.
 * <p>The book is one text file next to the snapshot ({@code LivingPopulation-player-clans.txt}), written whenever something changes,
 * so every setting, goal and lineup survives a restart (owner rule 2026-10-28).
 */
public final class PlayerClanRules
{
	/** The most goals one clan keeps at a time. */
	public static final int MAX_GOALS = 5;
	/** The most bots a goal names. */
	public static final int MAX_GOAL_BOTS = 9;
	/** The most members of one game party. */
	public static final int PARTY_SIZE = 9;

	/** Where a raid boss's drops go when the clan led the raid (FPC-757). */
	public enum LootMode
	{
		/** As the game does it: on the ground or into the looter's bag, by the party's loot rule. */
		RETAIL("Retail", "Drops fall as the game normally does."),
		/** Into the clan warehouse; the leader hands them out on the Warehouse page. */
		WAREHOUSE("Clan warehouse", "Drops go straight to the clan warehouse. You hand them out."),
		/** Into the clan warehouse, and a bot member that gains from a piece takes it and wears it. */
		SHARED("Warehouse, bots take upgrades", "Drops go to the clan warehouse; a bot that gains from a piece takes it.");

		private final String _label;
		private final String _hint;

		LootMode(String label, String hint)
		{
			_label = label;
			_hint = hint;
		}

		public String label()
		{
			return _label;
		}

		public String hint()
		{
			return _hint;
		}

		/** @return the mode with this name, or RETAIL */
		public static LootMode of(String name)
		{
			for (LootMode mode : values())
			{
				if (mode.name().equalsIgnoreCase(name))
				{
					return mode;
				}
			}
			return RETAIL;
		}
	}

	/** How a clan goal gets its items (FPC-758). */
	public enum Approach
	{
		/** Buy what is on sale within the price, and let the bots farm the rest. */
		AUTO("Auto"),
		/** Buy from players' stores, the town stock and NPC shops with the clan treasury. */
		BUY("Buy"),
		/** The named bots (or any clan bot) hunt where it drops and bring it to the clan warehouse. */
		FARM("Farm"),
		/** A clan crafter makes it from materials the clan gathers, farms and buys. */
		CRAFT("Craft");

		private final String _label;

		Approach(String label)
		{
			_label = label;
		}

		public String label()
		{
			return _label;
		}

		/** @return the approach with this name or label, or AUTO */
		public static Approach of(String name)
		{
			for (Approach approach : values())
			{
				if (approach.name().equalsIgnoreCase(name) || approach._label.equalsIgnoreCase(name))
				{
					return approach;
				}
			}
			return AUTO;
		}

		/** @return whether this approach buys */
		public boolean buys()
		{
			return (this == AUTO) || (this == BUY) || (this == CRAFT);
		}

		/** @return whether this approach sends bots hunting for it */
		public boolean farms()
		{
			return (this == AUTO) || (this == FARM) || (this == CRAFT);
		}
	}

	/**
	 * One goal a clan leader set.
	 * @param id its number within the clan (1 and up), as the page names it
	 * @param itemId the item the clan wants (the product, for a craft)
	 * @param count how many the clan warehouse should hold
	 * @param approach how it gets them
	 * @param maxPrice the most the treasury pays for one (0: a fair price, the town trader's times the clans' store cap)
	 * @param budget the most the goal spends in all (0: no cap but the treasury share)
	 * @param spent what it spent so far
	 * @param setAt when it was set (living clock)
	 * @param paused whether the leader paused it
	 * @param bots the bots it names (farming hunters, or the crafter first for a craft); empty for any clan bot
	 */
	public record Goal(int id, int itemId, long count, Approach approach, long maxPrice, long budget, long spent, long setAt, boolean paused, List<Long> bots)
	{
		public Goal
		{
			bots = List.copyOf(bots);
		}

		/** @return the same goal with this much more spent */
		public Goal spending(long cost)
		{
			return (cost <= 0L) ? this : new Goal(id, itemId, count, approach, maxPrice, budget, spent + cost, setAt, paused, bots);
		}

		/** @return the same goal paused or running */
		public Goal pausedAs(boolean value)
		{
			return new Goal(id, itemId, count, approach, maxPrice, budget, spent, setAt, value, bots);
		}

		/** @return what the goal may still spend: its budget less what it spent, or no cap ({@link Long#MAX_VALUE}) without a budget */
		public long left()
		{
			return (budget <= 0L) ? Long.MAX_VALUE : Math.max(0L, budget - spent);
		}
	}

	/**
	 * A saved party lineup (FPC-755): the living bots of the player's own party and of each allied party, by bot id.
	 * @param main the bots in the player's own party
	 * @param allied the bots of each allied party, in party number order
	 */
	public record Lineup(List<Long> main, List<List<Long>> allied)
	{
		public Lineup
		{
			main = List.copyOf(main);
			final List<List<Long>> copy = new ArrayList<>();
			for (List<Long> party : allied)
			{
				if (!party.isEmpty())
				{
					copy.add(List.copyOf(party));
				}
			}
			allied = List.copyOf(copy);
		}

		/** @return how many bots it holds */
		public int size()
		{
			int size = main.size();
			for (List<Long> party : allied)
			{
				size += party.size();
			}
			return size;
		}
	}

	/**
	 * One clan's settings.
	 * @param loot the raid loot rule
	 * @param share whether its bots take warehouse gear on their own
	 * @param tithe the share in percent of their hunting adena its bots pay into the clan warehouse, or below 0 for the server's
	 *            PlayerClanTithePercent (FPC-777)
	 */
	public record Settings(LootMode loot, boolean share, double tithe)
	{
		/** The steps the leader picks the tithe from, in percent. */
		public static final double[] TITHES = { 0, 2, 4, 6, 10, 15, 25, 50 };

		/** Settings with the server's tithe. */
		public Settings(LootMode loot, boolean share)
		{
			this(loot, share, -1);
		}

		/** @return whether the leader set the tithe (else the server's value counts) */
		public boolean ownTithe()
		{
			return tithe >= 0;
		}
	}

	private PlayerClanRules()
	{
	}

	/** @return a percent as the board shows it: 4%, 2.5% */
	public static String percentLabel(double percent)
	{
		final double p = Math.max(0.0, percent);
		return ((p == Math.rint(p)) ? Long.toString(Math.round(p)) : String.format(Locale.ROOT, "%.1f", p)) + "%";
	}

	/**
	 * The raid loot rule's majority (FPC-757): the clan routes the drops only when most of the raiders are its members.
	 * @param clanRaiders the raiders of the clan
	 * @param raiders all raiders
	 * @return whether the clan holds more than half
	 */
	public static boolean clanMajority(int clanRaiders, int raiders)
	{
		return (raiders > 0) && ((clanRaiders * 2) > raiders);
	}

	/**
	 * The role mix of a clan party (FPC-755): a tank, a healer and a buffer when the clan has them, then damage, then anyone.
	 * @param roles each candidate's role, best candidate first ("tank", "healer", "buffer", anything else is damage)
	 * @param size how many to take
	 * @return the indexes taken, in the order taken
	 */
	public static List<Integer> partyPick(List<String> roles, int size)
	{
		final List<Integer> taken = new ArrayList<>();
		for (String want : new String[]
		{
			"tank",
			"healer",
			"buffer"
		})
		{
			for (int i = 0; (i < roles.size()) && (taken.size() < size); i++)
			{
				if (!taken.contains(i) && want.equals(roles.get(i)))
				{
					taken.add(i);
					break;
				}
			}
		}
		for (int pass = 0; pass < 2; pass++)
		{
			for (int i = 0; (i < roles.size()) && (taken.size() < size); i++)
			{
				final String role = roles.get(i);
				final boolean support = "tank".equals(role) || "healer".equals(role) || "buffer".equals(role);
				if (!taken.contains(i) && ((pass == 1) || !support))
				{
					taken.add(i);
				}
			}
		}
		return taken;
	}

	/**
	 * @param held what the clan warehouse holds of the item
	 * @param goal the goal
	 * @return how many it still lacks
	 */
	public static long missing(long held, Goal goal)
	{
		return Math.max(0L, goal.count() - held);
	}

	/**
	 * How many one purchase may take within the goal's price and budget (FPC-758).
	 * @param missing what the goal lacks
	 * @param unitPrice what a seller asks for one
	 * @param goal the goal
	 * @param treasury what the clan warehouse holds in adena
	 * @param treasuryPercent the most of the treasury one pass spends, in percent
	 * @return how many to buy (0: none)
	 */
	public static long affordable(long missing, long unitPrice, Goal goal, long treasury, double treasuryPercent)
	{
		if ((missing <= 0L) || (unitPrice <= 0L) || ((goal.maxPrice() > 0L) && (unitPrice > goal.maxPrice())))
		{
			return 0L;
		}
		final long share = (long) Math.floor(Math.max(0L, treasury) * Math.max(0.0, Math.min(100.0, treasuryPercent)) / 100.0);
		final long money = Math.min(share, goal.left());
		return Math.min(missing, money / unitPrice);
	}

	/** The book: every player clan's settings and goals, and every player's lineup. Thread safe. */
	public static final class Book
	{
		private final Map<Integer, Settings> _settings = new LinkedHashMap<>();
		private final Map<Integer, List<Goal>> _goals = new LinkedHashMap<>();
		private final Map<Integer, Lineup> _lineups = new LinkedHashMap<>();
		private boolean _dirty;

		/**
		 * @param clanId the clan
		 * @param defaults its settings until its leader changes them
		 * @return its settings
		 */
		public synchronized Settings settings(int clanId, Settings defaults)
		{
			final Settings set = _settings.get(clanId);
			return (set == null) ? defaults : set;
		}

		public synchronized void setSettings(int clanId, Settings settings)
		{
			if (!settings.equals(_settings.put(clanId, settings)))
			{
				_dirty = true;
			}
		}

		public synchronized List<Goal> goals(int clanId)
		{
			final List<Goal> goals = _goals.get(clanId);
			return (goals == null) ? List.of() : List.copyOf(goals);
		}

		/** @return the clans that have goals */
		public synchronized List<Integer> goalClans()
		{
			return new ArrayList<>(_goals.keySet());
		}

		/**
		 * Adds a goal with the next free number (unique over all clans).
		 * @return the goal, or null when the clan has {@link #MAX_GOALS} already
		 */
		public synchronized Goal addGoal(int clanId, int itemId, long count, Approach approach, long maxPrice, long budget, long setAt, List<Long> bots)
		{
			final List<Goal> goals = _goals.computeIfAbsent(clanId, id -> new ArrayList<>());
			if (goals.size() >= MAX_GOALS)
			{
				return null;
			}
			// Numbers run across every clan, so a goal's farm wants never share a key with another clan's.
			int id = 1;
			for (List<Goal> each : _goals.values())
			{
				for (Goal goal : each)
				{
					id = Math.max(id, goal.id() + 1);
				}
			}
			final Goal goal = new Goal(id, itemId, Math.max(1L, count), approach, Math.max(0L, maxPrice), Math.max(0L, budget), 0L, setAt, false, (bots.size() > MAX_GOAL_BOTS) ? bots.subList(0, MAX_GOAL_BOTS) : bots);
			goals.add(goal);
			_dirty = true;
			return goal;
		}

		/** Replaces a goal by its number (a pause, a purchase). */
		public synchronized void putGoal(int clanId, Goal goal)
		{
			final List<Goal> goals = _goals.get(clanId);
			if (goals == null)
			{
				return;
			}
			for (int i = 0; i < goals.size(); i++)
			{
				if ((goals.get(i).id() == goal.id()) && !goals.get(i).equals(goal))
				{
					goals.set(i, goal);
					_dirty = true;
				}
			}
		}

		/**
		 * Books what a goal spent in a pass, keeping what the leader changed meanwhile (a pause).
		 * @param spent what the goal spent in all, as the pass saw it
		 */
		public synchronized void spent(int clanId, int id, long spent)
		{
			final List<Goal> goals = _goals.get(clanId);
			if (goals == null)
			{
				return;
			}
			for (int i = 0; i < goals.size(); i++)
			{
				final Goal goal = goals.get(i);
				if ((goal.id() == id) && (spent > goal.spent()))
				{
					goals.set(i, goal.spending(spent - goal.spent()));
					_dirty = true;
				}
			}
		}

		/** @return the goal it removed, or null */
		public synchronized Goal removeGoal(int clanId, int id)
		{
			final List<Goal> goals = _goals.get(clanId);
			if (goals == null)
			{
				return null;
			}
			for (int i = 0; i < goals.size(); i++)
			{
				if (goals.get(i).id() == id)
				{
					final Goal gone = goals.remove(i);
					if (goals.isEmpty())
					{
						_goals.remove(clanId);
					}
					_dirty = true;
					return gone;
				}
			}
			return null;
		}

		/** Forgets a clan that is gone (its settings and goals). */
		public synchronized void removeClan(int clanId)
		{
			_dirty |= (_settings.remove(clanId) != null) | (_goals.remove(clanId) != null);
		}

		public synchronized Lineup lineup(int playerId)
		{
			return _lineups.get(playerId);
		}

		public synchronized void setLineup(int playerId, Lineup lineup)
		{
			if (lineup == null)
			{
				_dirty |= _lineups.remove(playerId) != null;
			}
			else if (!lineup.equals(_lineups.put(playerId, lineup)))
			{
				_dirty = true;
			}
		}

		public synchronized boolean dirty()
		{
			return _dirty;
		}

		public synchronized void saved()
		{
			_dirty = false;
		}

		/**
		 * The book as text lines, taken as saved in the same step (FPC-812): a change made while the file is being written marks the book
		 * dirty again, so the next save writes it. Clearing the flag after the write could hide such a change until a restart lost it.
		 * @return the lines to write; if writing them fails, call {@link #unsaved()}
		 */
		public synchronized List<String> encodeForSave()
		{
			final List<String> lines = encode();
			_dirty = false;
			return lines;
		}

		/** Marks the book as not saved (a write of {@link #encodeForSave()} failed). */
		public synchronized void unsaved()
		{
			_dirty = true;
		}

		/** @return the book as text lines */
		public synchronized List<String> encode()
		{
			final List<String> lines = new ArrayList<>();
			lines.add("# Living Population: real players' clans with living bots (clan desk). Written by the server.");
			_settings.forEach((clanId, set) -> lines.add("clan|" + clanId + "|" + set.loot().name() + "|" + (set.share() ? 1 : 0) + "|" + (set.ownTithe() ? Double.toString(set.tithe()) : "")));
			_goals.forEach((clanId, goals) ->
			{
				for (Goal goal : goals)
				{
					lines.add("goal|" + clanId + "|" + goal.id() + "|" + goal.itemId() + "|" + goal.count() + "|" + goal.approach().name() + "|" + goal.maxPrice() + "|" + goal.budget() + "|" + goal.spent() + "|" + goal.setAt() + "|" + (goal.paused() ? 1 : 0) + "|" + ids(goal.bots()));
				}
			});
			_lineups.forEach((playerId, lineup) ->
			{
				final List<String> allied = new ArrayList<>();
				lineup.allied().forEach(party -> allied.add(ids(party)));
				lines.add("lineup|" + playerId + "|" + ids(lineup.main()) + "|" + String.join(";", allied));
			});
			return lines;
		}

		/** Reads the book; a line it cannot read is skipped. */
		public synchronized void decode(List<String> lines)
		{
			_settings.clear();
			_goals.clear();
			_lineups.clear();
			for (String line : lines)
			{
				try
				{
					final String[] part = line.trim().split("\\|", -1);
					switch (part[0])
					{
						case "clan":
						{
							_settings.put(Integer.parseInt(part[1]), new Settings(LootMode.of(part[2]), "1".equals(part[3]), ((part.length > 4) && !part[4].isEmpty()) ? Math.max(0.0, Math.min(50.0, Double.parseDouble(part[4]))) : -1)); // a line from before FPC-777 has no tithe
							break;
						}
						case "goal":
						{
							final Goal goal = new Goal(Integer.parseInt(part[2]), Integer.parseInt(part[3]), Long.parseLong(part[4]), Approach.of(part[5]), Long.parseLong(part[6]), Long.parseLong(part[7]), Long.parseLong(part[8]), Long.parseLong(part[9]), "1".equals(part[10]), parseIds(part[11]));
							_goals.computeIfAbsent(Integer.parseInt(part[1]), id -> new ArrayList<>()).add(goal);
							break;
						}
						case "lineup":
						{
							final List<List<Long>> allied = new ArrayList<>();
							if ((part.length > 3) && !part[3].isEmpty())
							{
								for (String party : part[3].split(";", -1))
								{
									allied.add(parseIds(party));
								}
							}
							_lineups.put(Integer.parseInt(part[1]), new Lineup(parseIds(part[2]), allied));
							break;
						}
						default:
						{
							break;
						}
					}
				}
				catch (RuntimeException e)
				{
					// a damaged line: skipped
				}
			}
			_dirty = false;
		}
	}

	static String ids(List<Long> ids)
	{
		final List<String> out = new ArrayList<>();
		ids.forEach(id -> out.add(Long.toString(id)));
		return String.join(",", out);
	}

	static List<Long> parseIds(String text)
	{
		if ((text == null) || text.trim().isEmpty())
		{
			return Collections.emptyList();
		}
		final List<Long> ids = new ArrayList<>();
		for (String part : text.split(","))
		{
			if (!part.trim().isEmpty())
			{
				ids.add(Long.parseLong(part.trim()));
			}
		}
		return ids;
	}

	/** @return a role's name for the page ("Tank", "Healer", "Buffer", "Damage") from the party role's name; singers and dancers count as buffers */
	public static String roleLabel(String partyRole)
	{
		if (partyRole == null)
		{
			return "Damage";
		}
		switch (partyRole.toUpperCase(Locale.ROOT))
		{
			case "TANK":
				return "Tank";
			case "HEALER":
				return "Healer";
			case "BUFFER":
			case "SINGER":
			case "DANCER":
				return "Buffer";
			default:
				return "Damage";
		}
	}
}
