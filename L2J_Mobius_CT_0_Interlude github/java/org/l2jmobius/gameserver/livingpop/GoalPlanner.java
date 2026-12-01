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
import java.util.List;
import java.util.Set;

/**
 * Chooses what a hunting bot does next, the way L2Solo's needs evaluator does: every possible goal is listed as a
 * candidate with a priority and, when it cannot be done yet, a blocker; the highest-priority candidate without a blocker
 * wins. The losing and blocked candidates are kept so the decision log can say what was considered and why.
 *
 * <p>Goals: go to town to restock or upgrade ({@link Goal#TOWN}), move to a zone that fits the bot's level
 * ({@link Goal#RELOCATE}, which also passes through town), or keep hunting ({@link Goal#HUNT}). Pure.
 */
public final class GoalPlanner
{
	/** The class change comes before every other goal. */
	public static final int CLASS_PRIORITY = 90;

	/** The Merchant's craft errand: below gear (75), soulshots (60) and a zone change (65), above the trainer (50). */
	public static final int CRAFT_PRIORITY = 55;
	/** A mid-hunt move from a zone that still fits but went bad (crowded, unsafe, pays far less): above hunting, below town errands. */
	public static final int MOVE_PRIORITY = 45;

	/** The Newbie Helper's buffs: just above hunting (35), below the trainer (50); it only makes a hunter come to town for them. */
	public static final int NEWBIE_PRIORITY = 40;

	/** A bag nearly full: below a zone change (65) and gear (75), above soulshots (60), so loot is not left lying. */
	public static final int BAG_PRIORITY = 62;

	private GoalPlanner()
	{
	}

	/** What a bot can decide to do. */
	public enum Goal
	{
		HUNT,
		TOWN,
		RELOCATE
	}

	/**
	 * One option the planner weighed.
	 * @param goal the goal
	 * @param priority higher wins
	 * @param reason why this option came up, in plain words
	 * @param blocker why it cannot be done yet, or null when it can
	 * @param key a stable key for the situation (for once-per-situation logging)
	 */
	public record Candidate(Goal goal, int priority, String reason, String blocker, String key)
	{
		/** @return whether this option can be acted on now */
		public boolean available()
		{
			return blocker == null;
		}
	}

	/**
	 * The planner's result.
	 * @param chosen the winning option
	 * @param considered every option, highest priority first (includes the chosen one)
	 */
	public record Plan(Candidate chosen, List<Candidate> considered)
	{
	}

	/**
	 * The bot as the planner sees it.
	 * @param level level
	 * @param adena adena
	 * @param potions potions carried
	 * @param soulshots soulshots carried
	 * @param escapes Scrolls of Escape carried
	 * @param gearTier gear tier
	 * @param rewardClaimed whether it uses soulshots yet
	 * @param zoneName the zone it hunts in, or null
	 * @param zoneMin that zone's lowest level (ignored when zoneName is null)
	 * @param zoneMax that zone's highest level (ignored when zoneName is null)
	 * @param betterZone the name of a zone that fits better and that it can reach, or null when there is none
	 * @param classErrand why it needs a class master (to take or to finish its class-change quest), or null
	 * @param classBlocker why it cannot go yet, or null
	 * @param skillErrand why it wants to see its trainer (skills waiting to be learned), or null
	 * @param skillBlocker why it cannot go yet, or null
	 * @param gearErrand a gear upgrade worth a trip to town (gear kept per slot), or null
	 * @param gearBlocker why it cannot go yet, or null
	 * @param gearKey a stable key for that upgrade, for once-per-situation logging
	 * @param zoneLast the highest level it keeps hunting that zone ({@link ZoneCatalog.Zone#lastLevel()}), or 0 for its
	 *            top plus {@link ZoneChooser#OUTLEVEL_SLACK}
	 * @param craftErrand why the Merchant wants a trip to town to learn a recipe or craft shots the hunters want, or null
	 * @param craftBlocker why she cannot go yet, or null
	 * @param bagErrand why its bag wants emptying in town (nearly full), or null
	 * @param bagBlocker why a trip would not help, or null
	 * @param arrowErrand why an archer wants arrows from town (out, or below a quarter of a batch), or null
	 * @param arrowBlocker why a trip would not help (it cannot afford a proper amount), or null
	 * @param arrowsOut whether it has no arrows its bow can fire at all
	 * @param moveReason why it would leave a zone that still fits for {@code betterZone} (died there, crowded, pays far less), or null
	 * @param newbieErrand why it wants the Newbie Helper's buffs (levels 8-25, none on), or null
	 */
	public record View(int level, long adena, long potions, long soulshots, long escapes, int gearTier, boolean rewardClaimed, String zoneName, int zoneMin, int zoneMax, String betterZone, String classErrand, String classBlocker, String skillErrand, String skillBlocker, String gearErrand, String gearBlocker, String gearKey, int zoneLast, String craftErrand, String craftBlocker, String bagErrand, String bagBlocker, String arrowErrand, String arrowBlocker, boolean arrowsOut, String moveReason, String newbieErrand)
	{
		public View(int level, long adena, long potions, long soulshots, long escapes, int gearTier, boolean rewardClaimed, String zoneName, int zoneMin, int zoneMax, String betterZone, String classErrand, String classBlocker, String skillErrand, String skillBlocker, String gearErrand, String gearBlocker, String gearKey, int zoneLast, String craftErrand, String craftBlocker, String bagErrand, String bagBlocker, String arrowErrand, String arrowBlocker, boolean arrowsOut, String moveReason)
		{
			this(level, adena, potions, soulshots, escapes, gearTier, rewardClaimed, zoneName, zoneMin, zoneMax, betterZone, classErrand, classBlocker, skillErrand, skillBlocker, gearErrand, gearBlocker, gearKey, zoneLast, craftErrand, craftBlocker, bagErrand, bagBlocker, arrowErrand, arrowBlocker, arrowsOut, moveReason, null);
		}

		public View(int level, long adena, long potions, long soulshots, long escapes, int gearTier, boolean rewardClaimed, String zoneName, int zoneMin, int zoneMax, String betterZone, String classErrand, String classBlocker, String skillErrand, String skillBlocker, String gearErrand, String gearBlocker, String gearKey, int zoneLast, String craftErrand, String craftBlocker, String bagErrand, String bagBlocker, String arrowErrand, String arrowBlocker, boolean arrowsOut)
		{
			this(level, adena, potions, soulshots, escapes, gearTier, rewardClaimed, zoneName, zoneMin, zoneMax, betterZone, classErrand, classBlocker, skillErrand, skillBlocker, gearErrand, gearBlocker, gearKey, zoneLast, craftErrand, craftBlocker, bagErrand, bagBlocker, arrowErrand, arrowBlocker, arrowsOut, null, null);
		}

		public View(int level, long adena, long potions, long soulshots, long escapes, int gearTier, boolean rewardClaimed, String zoneName, int zoneMin, int zoneMax, String betterZone, String classErrand, String classBlocker, String skillErrand, String skillBlocker, String gearErrand, String gearBlocker, String gearKey, int zoneLast, String craftErrand, String craftBlocker, String bagErrand, String bagBlocker)
		{
			this(level, adena, potions, soulshots, escapes, gearTier, rewardClaimed, zoneName, zoneMin, zoneMax, betterZone, classErrand, classBlocker, skillErrand, skillBlocker, gearErrand, gearBlocker, gearKey, zoneLast, craftErrand, craftBlocker, bagErrand, bagBlocker, null, null, false, null, null);
		}

		public View(int level, long adena, long potions, long soulshots, long escapes, int gearTier, boolean rewardClaimed, String zoneName, int zoneMin, int zoneMax, String betterZone, String classErrand, String classBlocker, String skillErrand, String skillBlocker, String gearErrand, String gearBlocker, String gearKey, int zoneLast, String craftErrand, String craftBlocker)
		{
			this(level, adena, potions, soulshots, escapes, gearTier, rewardClaimed, zoneName, zoneMin, zoneMax, betterZone, classErrand, classBlocker, skillErrand, skillBlocker, gearErrand, gearBlocker, gearKey, zoneLast, craftErrand, craftBlocker, null, null);
		}

		public View(int level, long adena, long potions, long soulshots, long escapes, int gearTier, boolean rewardClaimed, String zoneName, int zoneMin, int zoneMax, String betterZone, String classErrand, String classBlocker, String skillErrand, String skillBlocker, String gearErrand, String gearBlocker, String gearKey, int zoneLast)
		{
			this(level, adena, potions, soulshots, escapes, gearTier, rewardClaimed, zoneName, zoneMin, zoneMax, betterZone, classErrand, classBlocker, skillErrand, skillBlocker, gearErrand, gearBlocker, gearKey, zoneLast, null, null);
		}

		public View(int level, long adena, long potions, long soulshots, long escapes, int gearTier, boolean rewardClaimed, String zoneName, int zoneMin, int zoneMax, String betterZone, String classErrand, String classBlocker, String skillErrand, String skillBlocker, String gearErrand, String gearBlocker, String gearKey, String craftErrand, String craftBlocker)
		{
			this(level, adena, potions, soulshots, escapes, gearTier, rewardClaimed, zoneName, zoneMin, zoneMax, betterZone, classErrand, classBlocker, skillErrand, skillBlocker, gearErrand, gearBlocker, gearKey, 0, craftErrand, craftBlocker);
		}

		public View(int level, long adena, long potions, long soulshots, long escapes, int gearTier, boolean rewardClaimed, String zoneName, int zoneMin, int zoneMax, String betterZone, String classErrand, String classBlocker, String skillErrand, String skillBlocker, String gearErrand, String gearBlocker, String gearKey)
		{
			this(level, adena, potions, soulshots, escapes, gearTier, rewardClaimed, zoneName, zoneMin, zoneMax, betterZone, classErrand, classBlocker, skillErrand, skillBlocker, gearErrand, gearBlocker, gearKey, 0, null, null);
		}

		public View(int level, long adena, long potions, long soulshots, long escapes, int gearTier, boolean rewardClaimed, String zoneName, int zoneMin, int zoneMax, String betterZone, String classErrand, String classBlocker, String skillErrand, String skillBlocker)
		{
			this(level, adena, potions, soulshots, escapes, gearTier, rewardClaimed, zoneName, zoneMin, zoneMax, betterZone, classErrand, classBlocker, skillErrand, skillBlocker, null, null, null, 0, null, null);
		}

		public View(int level, long adena, long potions, long soulshots, long escapes, int gearTier, boolean rewardClaimed, String zoneName, int zoneMin, int zoneMax, String betterZone, String classErrand, String classBlocker)
		{
			this(level, adena, potions, soulshots, escapes, gearTier, rewardClaimed, zoneName, zoneMin, zoneMax, betterZone, classErrand, classBlocker, null, null);
		}

		public View(int level, long adena, long potions, long soulshots, long escapes, int gearTier, boolean rewardClaimed, String zoneName, int zoneMin, int zoneMax, String betterZone)
		{
			this(level, adena, potions, soulshots, escapes, gearTier, rewardClaimed, zoneName, zoneMin, zoneMax, betterZone, null, null, null, null);
		}
	}

	/**
	 * Weighs the options and picks one.
	 * @param view the bot
	 * @param prices unit prices for its level
	 * @param params supply tuning
	 * @return the plan
	 */
	public static Plan plan(View view, SupplyPlanner.Prices prices, SupplyPlanner.Params params)
	{
		return plan(view, prices, params, false);
	}

	/**
	 * As {@link #plan(View, SupplyPlanner.Prices, SupplyPlanner.Params)}, for a bot that may fire spiritshots.
	 * @param spiritshots whether its shots are spiritshots (a caster), for the wording
	 * @return the plan
	 */
	public static Plan plan(View view, SupplyPlanner.Prices prices, SupplyPlanner.Params params, boolean spiritshots)
	{
		final List<Candidate> candidates = new ArrayList<>();
		final long reserve = SupplyPlanner.reserve(view.level(), view.adena(), params);
		final long spendable = SupplyPlanner.spendable(view.adena(), reserve);

		// What a town visit would actually buy right now, in the shop's own order (scrolls, potions, gear, soulshots). A trip
		// for supplies is only worth it when it brings back a proper amount: a player does not break off hunting to buy a
		// handful of potions or twenty soulshots, and keeps hunting to earn more instead.
		final SupplyPlanner.Purchase haul = SupplyPlanner.shop(view.level(), view.adena(), view.escapes(), view.potions(), view.soulshots(), view.gearTier(), view.rewardClaimed(), prices, params);

		// Potions: survival first. Worth a trip when it brings back at least half of what is missing.
		if (SupplyPlanner.potionsLow(view.potions(), params))
		{
			final String reason = "Potions low (" + DecisionLog.num(view.potions()) + " of " + params.potionStock() + ")";
			final long missing = Math.max(0L, params.potionStock() - view.potions());
			// Below its floor, the floor is enough: those potions come out of the reserve, so a poor bot still goes for them.
			final long floorMissing = Math.max(0L, SupplyPlanner.potionFloor(params) - view.potions());
			final long enough = Math.max(1L, (floorMissing > 0L) ? Math.min((missing + 1) / 2, floorMissing) : ((missing + 1) / 2));
			candidates.add(new Candidate(Goal.TOWN, (view.potions() == 0) ? 80 : 70, reason, (haul.potions() >= enough) ? null : "it could only buy " + DecisionLog.num(haul.potions()) + " of the " + DecisionLog.num(missing) + " it needs (" + DecisionLog.num(prices.potion()) + " each, and it keeps " + DecisionLog.num(reserve) + " of its " + DecisionLog.num(view.adena()) + " adena in reserve)", "potions"));
		}

		// Class change: taking the quest from a class master, or handing it in. A milestone players drop everything for, so it
		// outranks every other errand and even a zone that is too hard (a bot that waits for its class change stays weak).
		if (view.classErrand() != null)
		{
			candidates.add(new Candidate(Goal.TOWN, CLASS_PRIORITY, view.classErrand(), view.classBlocker(), "class"));
		}

		// Skills: a batch of new skills waiting at the trainer is worth a trip, below supplies and gear.
		if (view.skillErrand() != null)
		{
			candidates.add(new Candidate(Goal.TOWN, 50, view.skillErrand(), view.skillBlocker(), "skills"));
		}

		// Gear: an unlocked, affordable tier outranks topping up soulshots.
		if (view.gearTier() < SupplyPlanner.tierCeiling(view.level(), params))
		{
			final long price = SupplyPlanner.nextTierPrice(view.gearTier(), prices, params);
			final String reason = "Gear tier " + (view.gearTier() + 1) + " unlocked at level " + view.level();
			candidates.add(new Candidate(Goal.TOWN, 75, reason, (spendable >= price) ? null : "it costs " + DecisionLog.num(price) + " and it can spend " + DecisionLog.num(spendable), "gear-" + (view.gearTier() + 1)));
		}

		// Gear kept per slot: a good upgrade it can afford is worth the trip, the same as a whole gear tier.
		if (view.gearErrand() != null)
		{
			candidates.add(new Candidate(Goal.TOWN, 75, view.gearErrand(), view.gearBlocker(), (view.gearKey() == null) ? "gear" : view.gearKey()));
		}

		// The Merchant's business: shots the hunters want, or a recipe she can learn. Below gear (her own kit comes first) and
		// above the trainer; supplies still outrank it. Only she ever has a craft errand.
		if (view.craftErrand() != null)
		{
			candidates.add(new Candidate(Goal.TOWN, CRAFT_PRIORITY, view.craftErrand(), view.craftBlocker(), "craft"));
		}

		// A bag nearly full: emptied in town (kept items to the warehouse, the rest sold) before loot has to be left lying.
		if (view.bagErrand() != null)
		{
			candidates.add(new Candidate(Goal.TOWN, BAG_PRIORITY, view.bagErrand(), view.bagBlocker(), "bag"));
		}

		// The Newbie Helper's buffs: an hour of free support at levels 8-25. Worth a trip only when nothing better is open.
		if (view.newbieErrand() != null)
		{
			candidates.add(new Candidate(Goal.TOWN, NEWBIE_PRIORITY, view.newbieErrand(), null, "newbie"));
		}

		// Arrows: an archer out of them cannot fight at all, as urgent as running out of potions; below a quarter of a batch it
		// goes for a refill above soulshots, since an archer without shots still hits but one without arrows does not.
		if (view.arrowErrand() != null)
		{
			candidates.add(new Candidate(Goal.TOWN, view.arrowsOut() ? 80 : 65, view.arrowErrand(), view.arrowBlocker(), "arrows"));
		}

		// Soulshots: only once the bot uses them, and only for a real batch (at least half its usual stock). Without one it
		// keeps hunting, without shots if it runs out, and tops them up whenever it is in town for something else.
		if (SupplyPlanner.soulshotsLow(view.soulshots(), view.rewardClaimed(), params))
		{
			final long target = SupplyPlanner.soulshotTarget(view.rewardClaimed(), params);
			final long batch = Math.max(1L, target / 2);
			final String reason = (spiritshots ? "Spiritshots" : "Soulshots") + " low (" + DecisionLog.num(view.soulshots()) + " of " + DecisionLog.num(target) + ")";
			candidates.add(new Candidate(Goal.TOWN, 60, reason, (prices.soulshot() >= SupplyPlanner.NOT_SOLD) ? "nobody sells them now, so it hunts on without and looks again next time in town" : (haul.soulshots() >= batch) ? null : ((haul.soulshots() > 0) ? "it could only buy " + DecisionLog.num(haul.soulshots()) : "it cannot afford the smallest batch of " + DecisionLog.num(SupplyPlanner.soulshotMinPurchase(view.rewardClaimed(), params))) + " and a trip is worth it from " + DecisionLog.num(batch) + " (" + DecisionLog.num(prices.soulshot()) + " each, it can spend " + DecisionLog.num(spendable) + ")", (view.soulshots() <= 0L) ? SHOTS_OUT : "soulshots"));
		}

		// Zone fit: too weak for the zone is urgent; outleveled means it is time to move on.
		if (view.zoneName() != null)
		{
			if (view.level() < view.zoneMin())
			{
				candidates.add(new Candidate(Goal.RELOCATE, 85, "Too low for " + view.zoneName() + " (level " + view.level() + ", zone " + view.zoneMin() + " to " + view.zoneMax() + ")", (view.betterZone() != null) ? null : "no better zone it can reach", "weak-" + view.zoneName()));
			}
			// Outgrown once it is more than a few levels above the zone's monsters, where their drops start to fade, and
			// newbie grounds past their top level (FPC-301). The same limit as the zone chooser's, so it never moves a bot
			// to a zone it would leave again.
			else if (view.level() > ((view.zoneLast() > 0) ? view.zoneLast() : (view.zoneMax() + ZoneChooser.OUTLEVEL_SLACK)))
			{
				candidates.add(new Candidate(Goal.RELOCATE, 65, "Outleveled " + view.zoneName() + " (level " + view.level() + ", zone " + view.zoneMin() + " to " + view.zoneMax() + ")", (view.betterZone() != null) ? null : "no better zone it can reach yet", "outleveled-" + view.zoneName()));
			}
			// Mid-hunt, a zone that still fits but went bad: it moves on, as a player leaves a spot that stopped paying.
			else if ((view.moveReason() != null) && (view.betterZone() != null) && !view.betterZone().equals(view.zoneName()))
			{
				candidates.add(new Candidate(Goal.RELOCATE, MOVE_PRIORITY, "Leaves " + view.zoneName() + " for " + view.betterZone() + ": " + view.moveReason(), null, (ZoneChooser.isAvoidMove(view.moveReason()) ? "avoid-" : ZoneChooser.isStarterSpill(view.moveReason()) ? "spill-" : "move-") + view.zoneName() + "-" + view.betterZone()));
			}
		}
		else if (view.betterZone() != null)
		{
			candidates.add(new Candidate(Goal.RELOCATE, 65, "Has no hunting zone yet", null, "no-zone"));
		}

		candidates.add(new Candidate(Goal.HUNT, 35, "Hunting to level up and earn adena", null, "hunt"));
		candidates.sort(Comparator.comparingInt(Candidate::priority).reversed());

		Candidate chosen = candidates.get(candidates.size() - 1);
		for (Candidate candidate : candidates)
		{
			if (candidate.available())
			{
				chosen = candidate;
				break;
			}
		}
		return new Plan(chosen, List.copyOf(candidates));
	}

	/** The key of a shot errand once it has none left: it leaves its party for it, as for potions (FPC-509). */
	public static final String SHOTS_OUT = "shots-out";

	/** The key prefix of the errand for a stop-gap weapon when it wears none: it leaves its party for it (FPC-509). */
	public static final String WEAPON_KEY = "weapon-";
	/** The key of a gear errand for a weapon of its grade (or a coupon swap) while it wears a weapon below that grade: not held for a party break (FPC-534). */
	public static final String GRADE_WEAPON_KEY = "grade-weapon-";

	/** The town errands a bot in a party of living bots leaves it for: running out of supplies, or its class change. */
	private static final Set<String> URGENT_IN_PARTY = Set.of("potions", "arrows", "class", SHOTS_OUT);

	/**
	 * A plan for a bot hunting in a party of living bots: routine town errands (an optional upgrade, skill training, the
	 * Merchant's business, a full bag, a soulshot top-up) wait for a break, as a player in a party puts them off. Running
	 * out of potions, arrows or shots, wearing no weapon or one below its grade that it can now replace, its class change, a zone it is too low for and a zone it avoids (after deaths, or finding
	 * nothing it could fight: an "avoid-" move) still win, and make it leave the party.
	 * @param plan the plan it would make alone
	 * @return the plan in the party
	 */
	public static Plan inParty(Plan plan)
	{
		final List<Candidate> candidates = new ArrayList<>();
		for (Candidate candidate : plan.considered())
		{
			// A mid-hunt move waits too: the party picked its zone together. A "spill-" move out of crowded newbie grounds is not held back either (FPC-487).
			// An "avoid-" move is not held back: the member leaves the party and goes.
			final boolean routine = (((candidate.goal() == Goal.TOWN) && !URGENT_IN_PARTY.contains(candidate.key()) && !candidate.key().startsWith(WEAPON_KEY) && !candidate.key().startsWith(GRADE_WEAPON_KEY)) || candidate.key().startsWith("move-")) && candidate.available();
			candidates.add(routine ? new Candidate(candidate.goal(), candidate.priority(), candidate.reason(), "it hunts with its party until a break", candidate.key()) : candidate);
		}
		Candidate chosen = candidates.get(candidates.size() - 1);
		for (Candidate candidate : candidates)
		{
			if (candidate.available())
			{
				chosen = candidate;
				break;
			}
		}
		return new Plan(chosen, List.copyOf(candidates));
	}

	/**
	 * The plan as JSON members for the analysis export: "chosen" (the winning option) and "considered" (every option, highest
	 * priority first, each with goal, priority, reason and blocker, null when it can be done).
	 * @param plan the plan
	 * @return the members, without braces, for example {@code "chosen":{...},"considered":[...]}
	 */
	public static String exportJson(Plan plan)
	{
		final StringBuilder sb = new StringBuilder(256);
		sb.append("\"chosen\":").append(candidateJson(plan.chosen())).append(",\"considered\":[");
		boolean first = true;
		for (Candidate candidate : plan.considered())
		{
			sb.append(first ? "" : ",").append(candidateJson(candidate));
			first = false;
		}
		return sb.append(']').toString();
	}

	private static String candidateJson(Candidate candidate)
	{
		return "{\"goal\":" + ColdBotStatus.quote(candidate.goal().name().toLowerCase(java.util.Locale.ROOT)) + ",\"priority\":" + candidate.priority() + ",\"reason\":" + ColdBotStatus.quote(candidate.reason()) + ",\"blocker\":" + ((candidate.blocker() == null) ? "null" : ColdBotStatus.quote(candidate.blocker())) + "}";
	}

	/**
	 * Describes a plan for the decision log: the choice and, briefly, anything it had to put off.
	 * @param plan the plan
	 * @return the text
	 */
	public static String describe(Plan plan)
	{
		final StringBuilder sb = new StringBuilder();
		final Candidate chosen = plan.chosen();
		switch (chosen.goal())
		{
			case TOWN:
			{
				sb.append("Decided to go to town: ").append(chosen.reason());
				break;
			}
			case RELOCATE:
			{
				sb.append("Decided to change zones: ").append(chosen.reason());
				break;
			}
			default:
			{
				sb.append("Keeps hunting");
				break;
			}
		}
		final List<String> putOff = new ArrayList<>();
		for (Candidate candidate : plan.considered())
		{
			if (!candidate.available())
			{
				putOff.add(candidate.reason() + " but " + candidate.blocker());
			}
		}
		if (!putOff.isEmpty())
		{
			sb.append(". Put off: ").append(String.join("; ", putOff));
		}
		return sb.toString();
	}
}
