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

import java.util.List;

/**
 * The fastest way to what a bot is saving for, the way players weigh it: a spoiler (or any hunter) short of the adena for
 * the gear it wants compares the zone it levels best in with the zone that pays the most adena an hour (drops and, for a
 * spoiler, spoils, at their sale value). When the paying zone gets it the adena clearly sooner, it farms there until it
 * can buy, then goes back to leveling. A short wait is not worth a move: it keeps leveling. Pure, so the standalone test
 * lane covers it.
 */
public final class GoalRoute
{
	/**
	 * @param enabled whether bots farm for their goals at all (off: they always level)
	 * @param fasterBy how many times faster the paying zone must reach the goal (1.5 = it takes two thirds of the time or less)
	 * @param minHours the goal must be at least this many hours away while leveling for a move to be worth it
	 */
	public record Params(boolean enabled, double fasterBy, double minHours)
	{
		public static Params defaults()
		{
			return new Params(true, 1.5, 1.0);
		}
	}

	/**
	 * A zone it could hunt.
	 * @param zone its name
	 * @param expPerHour the net experience an hour there (after deaths)
	 * @param incomePerHour the adena an hour there, drops and spoils at their sale value
	 */
	public record Option(String zone, double expPerHour, double incomePerHour)
	{
	}

	/**
	 * What it does.
	 * @param farm whether it farms adena instead of leveling
	 * @param levelZone the zone it levels best in
	 * @param farmZone the zone that pays the most (null when none pays)
	 * @param hoursLeveling hours to the goal while leveling (infinite when that zone pays nothing)
	 * @param hoursFarming hours to the goal while farming
	 */
	public record Route(boolean farm, String levelZone, String farmZone, double hoursLeveling, double hoursFarming)
	{
		public static final Route LEVEL = new Route(false, null, null, 0.0, 0.0);
	}

	private GoalRoute()
	{
	}

	/**
	 * A zone's worth to a bot that weighs adena against experience (its greed): each measured against the best the bot could get of it,
	 * then mixed by the money weight. A zone where it loses experience keeps that loss, so it is never picked for its adena.
	 * @param exp the zone's net experience an hour (its score), NaN when it cannot be judged
	 * @param bestExp the most net experience an hour any zone it could hunt gives
	 * @param money the zone's adena an hour (same safety rule)
	 * @param bestMoney the most adena an hour any zone it could hunt gives
	 * @param weight the share money weighs, 0 to 1 (0: the experience score, unchanged)
	 * @return the mixed worth, from 0 to 1 for a zone where it gains experience
	 */
	public static double blend(double exp, double bestExp, double money, double bestMoney, double weight)
	{
		if ((weight <= 0) || Double.isNaN(exp) || (exp < 0))
		{
			return exp;
		}
		final double w = Math.min(1, weight);
		final double e = (bestExp > 0) ? (exp / bestExp) : 0;
		final double m = (bestMoney > 0) ? (Math.max(0, money) / bestMoney) : 0;
		return ((1 - w) * e) + (w * m);
	}

	/**
	 * @param gap the adena it still lacks for its goal (0 or less: nothing to save for)
	 * @param options the zones it could hunt (ones that fit it); a zone where it loses experience is never farmed
	 * @param params the tuning
	 * @return what it does
	 */
	public static Route decide(long gap, List<Option> options, Params params)
	{
		if ((params == null) || !params.enabled() || (gap <= 0L) || options.isEmpty())
		{
			return Route.LEVEL;
		}
		Option level = null;
		Option pays = null;
		for (Option option : options)
		{
			if (Double.isNaN(option.expPerHour()) || Double.isNaN(option.incomePerHour()))
			{
				continue;
			}
			if ((level == null) || (option.expPerHour() > level.expPerHour()))
			{
				level = option;
			}
			if ((option.expPerHour() >= 0.0) && (option.incomePerHour() > 0.0) && ((pays == null) || (option.incomePerHour() > pays.incomePerHour())))
			{
				pays = option;
			}
		}
		if ((level == null) || (pays == null))
		{
			return Route.LEVEL;
		}
		final double hoursLeveling = (level.incomePerHour() > 0.0) ? (gap / level.incomePerHour()) : Double.POSITIVE_INFINITY;
		final double hoursFarming = gap / pays.incomePerHour();
		final boolean farm = (pays != level) && (hoursLeveling >= params.minHours()) && ((hoursFarming * Math.max(1.0, params.fasterBy())) <= hoursLeveling);
		return new Route(farm, level.zone(), pays.zone(), hoursLeveling, hoursFarming);
	}
}
