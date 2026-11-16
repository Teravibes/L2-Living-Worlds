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
import java.util.List;

/**
 * The dangers of cold hunting, modeled on L2Solo: a hunt can go wrong and the bot dies, losing experience like a player
 * (6.5% minus 0.07% per level of the level's experience) and recovering in the nearest town; it sits down to rest between
 * fights; and after dying twice in the same zone within the avoidance window it stays away from that zone for a while,
 * choosing zones a couple of levels below its own. L2Solo simulates every fight; a cold bot here is resolved in spans, so
 * death is a chance per hour of hunting that grows with how hard the zone is for it. Pure, so it is tested without a
 * server. Only cold bots are subject to it: a hot bot lives and dies for real.
 */
public final class ColdRisk
{
	/** Deaths in the same zone within the avoidance window that make a bot give the zone a rest. */
	public static final int AVOID_AFTER_DEATHS = 2;
	/** How many levels lower a bot picks its zones while avoiding one (L2Solo drops 2 to 6). */
	public static final int AVOID_LEVEL_PENALTY = 2;
	/** How many zones a bot remembers avoiding at once. */
	public static final int MAX_AVOIDS = 3;
	/** The most characters the saved risk text may have (the row's column width). */
	private static final int MAX_TEXT = 255;

	private ColdRisk()
	{
	}

	/**
	 * Tuning, from the module config.
	 * @param deathsPerHour deaths per hour of hunting for a bot in the middle of a fitting zone, stocked and geared
	 * @param recoverMs how long a dead bot takes to get back on its feet in town
	 * @param restEveryMs hunting between rests
	 * @param restMs how long a rest lasts (casters and archers rest half again as long)
	 * @param avoidMs how long a zone is avoided after repeated deaths there; also the window those deaths must fall in
	 */
	public record Params(double deathsPerHour, long recoverMs, long restEveryMs, long restMs, long avoidMs)
	{
	}

	/**
	 * @param zone a zone being avoided
	 * @param until until when
	 */
	public record Avoid(String zone, long until)
	{
	}

	/**
	 * What a bot remembers about the risks it took. Stored on the row as text.
	 * @param huntedSinceRestMs hunting time since its last rest
	 * @param deathZone the zone it last died in, or null
	 * @param zoneDeaths deaths in that zone inside the avoidance window
	 * @param lastDeathAt when it last died
	 * @param avoidZone the zone it is avoiding, or null
	 * @param avoidUntil until when
	 * @param olderAvoids the other zones it is still avoiding (each with its own end), up to {@link #MAX_AVOIDS} with the
	 *            newest in avoidZone; a dry-zone avoid no longer erases an earlier death avoid
	 */
	public record State(long huntedSinceRestMs, String deathZone, int zoneDeaths, long lastDeathAt, String avoidZone, long avoidUntil, List<Avoid> olderAvoids)
	{
		public static final State EMPTY = new State(0L, null, 0, 0L, null, 0L);

		public State
		{
			olderAvoids = (olderAvoids == null) ? List.of() : List.copyOf(olderAvoids);
		}

		// shortcut: callers of this old constructor drop the older avoids, use ColdLife.avoidZone instead; when the last such caller is gone, remove it.
		public State(long huntedSinceRestMs, String deathZone, int zoneDeaths, long lastDeathAt, String avoidZone, long avoidUntil)
		{
			this(huntedSinceRestMs, deathZone, zoneDeaths, lastDeathAt, avoidZone, avoidUntil, List.of());
		}

		/**
		 * @param now the time
		 * @return the zones it still avoids, newest first
		 */
		public List<String> avoidedZones(long now)
		{
			final List<String> zones = new ArrayList<>();
			if ((avoidZone != null) && (now < avoidUntil))
			{
				zones.add(avoidZone);
			}
			for (Avoid older : olderAvoids)
			{
				if ((now < older.until()) && !zones.contains(older.zone()))
				{
					zones.add(older.zone());
				}
			}
			return zones;
		}

		/**
		 * Adds a zone to avoid. One already listed keeps the later of the two ends; ended ones are dropped; at most
		 * {@link ColdRisk#MAX_AVOIDS} stay, the one ending soonest going first.
		 * @param zoneName the zone
		 * @param until until when
		 * @param now the time
		 * @return the new state
		 */
		public State withAvoid(String zoneName, long until, long now)
		{
			final List<Avoid> all = new ArrayList<>();
			long end = until;
			if ((avoidZone != null) && (now < avoidUntil))
			{
				all.add(new Avoid(avoidZone, avoidUntil));
			}
			all.addAll(olderAvoids);
			final List<Avoid> kept = new ArrayList<>();
			for (Avoid avoid : all)
			{
				if (avoid.zone().equals(zoneName))
				{
					end = Math.max(end, avoid.until());
				}
				else if (now < avoid.until())
				{
					kept.add(avoid);
				}
			}
			kept.sort((a, b) -> Long.compare(b.until(), a.until()));
			while (kept.size() >= MAX_AVOIDS)
			{
				kept.remove(kept.size() - 1);
			}
			return new State(huntedSinceRestMs, deathZone, zoneDeaths, lastDeathAt, zoneName, end, kept);
		}

		/**
		 * @param zoneName a zone
		 * @param now the time
		 * @return whether the bot is staying away from that zone right now
		 */
		public boolean avoids(String zoneName, long now)
		{
			return (zoneName != null) && avoidedZones(now).contains(zoneName);
		}

		/**
		 * @param zoneName a zone's name
		 * @param ground its ground
		 * @param now the time
		 * @return whether the bot is staying away from that zone (its own name, or its whole ground after deaths in any area of it)
		 */
		public boolean avoids(String zoneName, String ground, long now)
		{
			return avoids(zoneName, now) || avoids(ground, now);
		}

		/**
		 * @param zoneName a zone's name
		 * @param ground its ground
		 * @param now the time
		 * @param avoidMs how long a death warning lasts
		 * @return whether the bot is on its way out of that zone: it avoids it, or its ground, or died on that ground not long ago
		 */
		public boolean leaving(String zoneName, String ground, long now, long avoidMs)
		{
			return avoids(zoneName, ground, now) || ((zoneDeaths > 0) && (ground != null) && ground.equals(deathZone) && ((now - lastDeathAt) < avoidMs));
		}

		/**
		 * @param now the time
		 * @return whether it is avoiding any zone (and so picks zones a little below its level)
		 */
		public boolean avoiding(long now)
		{
			return !avoidedZones(now).isEmpty();
		}

		public State withHunted(long huntedMs)
		{
			return new State(huntedMs, deathZone, zoneDeaths, lastDeathAt, avoidZone, avoidUntil, olderAvoids);
		}

		/** @return the row text */
		public String encode()
		{
			final String base = huntedSinceRestMs + "|" + text(deathZone) + "|" + zoneDeaths + "|" + lastDeathAt + "|" + text(avoidZone) + "|" + avoidUntil;
			if (olderAvoids.isEmpty())
			{
				return base; // the old six-field text, so older code still reads it
			}
			// The row column holds 255 characters: drop the older avoid that ends soonest until the text fits.
			final List<Avoid> kept = new ArrayList<>(olderAvoids);
			while (true)
			{
				final StringBuilder sb = new StringBuilder(base);
				for (int i = 0; i < kept.size(); i++)
				{
					sb.append((i == 0) ? "|" : ";").append(text(kept.get(i).zone()).replace(';', '/').replace('=', '/')).append('=').append(kept.get(i).until());
				}
				if ((sb.length() <= MAX_TEXT) || kept.isEmpty())
				{
					return sb.toString();
				}
				kept.remove(kept.stream().min(java.util.Comparator.comparingLong(Avoid::until)).get());
			}
		}

		/**
		 * @param text the row text
		 * @return the state, or {@link #EMPTY} for missing or damaged text
		 */
		public static State decode(String text)
		{
			if ((text == null) || text.isEmpty())
			{
				return EMPTY;
			}
			final String[] parts = text.split("\\|", -1);
			if ((parts.length != 6) && (parts.length != 7))
			{
				return EMPTY;
			}
			try
			{
				final List<Avoid> older = new ArrayList<>();
				if ((parts.length == 7) && !parts[6].isEmpty())
				{
					for (String entry : parts[6].split(";"))
					{
						final int eq = entry.lastIndexOf('=');
						older.add(new Avoid(entry.substring(0, eq), Long.parseLong(entry.substring(eq + 1))));
					}
				}
				return new State(Long.parseLong(parts[0]), zone(parts[1]), Integer.parseInt(parts[2]), Long.parseLong(parts[3]), zone(parts[4]), Long.parseLong(parts[5]), older);
			}
			catch (NumberFormatException | IndexOutOfBoundsException e)
			{
				return EMPTY;
			}
		}

		private static String text(String zone)
		{
			return (zone == null) ? "" : zone.replace('|', '/');
		}

		private static String zone(String text)
		{
			return text.isEmpty() ? null : text;
		}
	}

	/**
	 * How dangerous the bot's hunting is right now.
	 * @param deathsPerHour its death rate
	 * @param reasons what makes it riskier than usual, in words (empty when nothing does)
	 */
	public record Danger(double deathsPerHour, List<String> reasons)
	{
	}

	/**
	 * @param params tuning
	 * @param level bot level
	 * @param zoneMin its zone's lowest level
	 * @param zoneMax its zone's highest level
	 * @param potions healing potions carried
	 * @param gearTier gear tier owned
	 * @param tierCeiling gear tier its level allows
	 * @param classId its class (tanks survive better, casters and archers worse)
	 * @return its death rate and why
	 */
	public static Danger danger(Params params, int level, int zoneMin, int zoneMax, long potions, int gearTier, int tierCeiling, int classId)
	{
		return danger(params, level, zoneMin, zoneMax, potions, gearTier, tierCeiling, classId, 0.0);
	}

	/**
	 * Like {@link #danger(Params, int, int, int, long, int, int, int)} with the zone's own factor from {@link ZoneCombat}.
	 * @param zoneFactor the multiple of the base rate its gear and the zone's monsters give it; above 0 it replaces the
	 *            gear-behind step (that is already in it), 0 or less keeps the old behavior
	 */
	public static Danger danger(Params params, int level, int zoneMin, int zoneMax, long potions, int gearTier, int tierCeiling, int classId, double zoneFactor)
	{
		final List<String> reasons = new ArrayList<>();
		// Where it stands in the zone's range: at the bottom the monsters hit twice as hard as in the middle, at the top half.
		final double half = Math.max(1.0, (zoneMax - zoneMin) / 2.0);
		final double weakness = Math.max(-1.5, Math.min(1.5, (((zoneMin + zoneMax) / 2.0) - level) / half));
		double rate = params.deathsPerHour() * Math.pow(2.0, weakness);
		if (level < zoneMin)
		{
			reasons.add("below the zone's level");
		}
		else if (weakness >= 0.5)
		{
			reasons.add("at the low end of the zone's levels");
		}
		if (potions <= 0)
		{
			rate *= 2.0;
			reasons.add("out of potions");
		}
		if (zoneFactor > 0.0)
		{
			rate *= zoneFactor;
			if (zoneFactor >= 1.5)
			{
				reasons.add("the zone's monsters hit hard for its gear");
			}
		}
		else
		{
			final int missing = Math.max(0, tierCeiling - gearTier);
			if (missing > 0)
			{
				rate *= 1.0 + (0.5 * missing);
				reasons.add("gear behind its level");
			}
		}
		if (zoneFactor <= 0.0)
		{
			// Only without the zone model: its factor already uses the role's defence and evasion, which replaces this class guess.
			rate *= LivingSupplies.isTank(classId) ? 0.75 : (LivingSupplies.isLight(classId) ? 1.25 : 1.0);
		}
		return new Danger(Math.max(0.0, rate), List.copyOf(reasons));
	}

	/**
	 * A death rate that is already the answer (the zone model's HP model, which knows the gear, the level against the zone and the monsters): only running out of potions still doubles it.
	 * @param deathsPerHour the model's deaths an hour
	 * @param potions healing potions carried
	 * @return its death rate and why
	 */
	public static Danger fromRate(double deathsPerHour, long potions)
	{
		final List<String> reasons = new ArrayList<>();
		double rate = Math.max(0.0, deathsPerHour);
		if (potions <= 0)
		{
			rate *= 2.0;
			reasons.add("out of potions");
		}
		return new Danger(rate, List.copyOf(reasons));
	}

	/**
	 * @param deathsPerHour a death rate
	 * @param elapsedMs hunting time
	 * @return the chance of at least one death in that time
	 */
	public static double deathChance(double deathsPerHour, long elapsedMs)
	{
		return 1.0 - Math.exp(-Math.max(0.0, deathsPerHour) * (Math.max(0L, elapsedMs) / 3_600_000.0));
	}

	/** The server's experience loss per level (percent of the level's experience span), or null for the built-in estimate. */
	private static volatile double[] _expLossTable;

	/**
	 * @param percentByLevel the server's loss in percent of a level's experience, indexed by level (0 unused); null returns to the estimate
	 */
	public static void setExpLossTable(double[] percentByLevel)
	{
		_expLossTable = (percentByLevel == null) ? null : percentByLevel.clone();
	}

	/**
	 * @param level the level it died at
	 * @return the share of the level's experience it loses, in percent: the server's table when it was loaded (capped at the server's 10%), else a straight-line estimate
	 */
	public static double expLossPercent(int level)
	{
		final double[] table = _expLossTable;
		if ((table != null) && (table.length > 1))
		{
			return Math.max(0.0, Math.min(10.0, table[Math.max(1, Math.min(level, table.length - 1))]));
		}
		return Math.max(0.0, 6.5 - (0.07 * level));
	}

	/**
	 * Records a death.
	 * @param state before
	 * @param zoneName where it died: the ground's name, so deaths in any area of a ground count together (two in Area 2 avoid the whole ground)
	 * @param now when
	 * @param params tuning
	 * @return after; {@link State#avoidZone()} is set to the zone when this death makes it avoid the zone
	 */
	public static State died(State state, String zoneName, long now, Params params)
	{
		final boolean sameZone = (zoneName != null) && zoneName.equals(state.deathZone()) && ((now - state.lastDeathAt()) < params.avoidMs());
		final int deaths = sameZone ? (state.zoneDeaths() + 1) : 1;
		if ((zoneName != null) && (deaths >= AVOID_AFTER_DEATHS))
		{
			return new State(0L, null, 0, now, state.avoidZone(), state.avoidUntil(), state.olderAvoids()).withAvoid(zoneName, now + params.avoidMs(), now);
		}
		return new State(0L, zoneName, deaths, now, state.avoidZone(), state.avoidUntil(), state.olderAvoids());
	}

	/**
	 * @param params tuning
	 * @param classId its class
	 * @return how long this bot rests
	 */
	public static long restMs(Params params, int classId)
	{
		return LivingSupplies.isLight(classId) ? Math.round(params.restMs() * 1.5) : params.restMs();
	}
}
