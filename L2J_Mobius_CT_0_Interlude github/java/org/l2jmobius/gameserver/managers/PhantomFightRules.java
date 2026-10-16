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
package org.l2jmobius.gameserver.managers;

/**
 * Whether a hunter should refuse a fight it is going to lose. The fight is the target plus the aggressive monsters that join
 * it; the hunter kills them one after another, and every monster still alive keeps hitting until it dies.
 */
public final class PhantomFightRules
{
	/** The share of its current HP a hunter will spend on one fight. */
	public static final double HP_BUDGET = 0.8;

	private PhantomFightRules()
	{
	}

	/**
	 * @param hunterHp the hunter's current HP
	 * @param hunterDps the damage per second the hunter deals to a monster of the group
	 * @param monsterHp each monster's HP, in the order the hunter kills them
	 * @param monsterDps each monster's damage per second against the hunter, in the same order
	 * @return {@code true} if the damage taken before the last monster dies is over {@link #HP_BUDGET} of the hunter's HP
	 */
	public static boolean outmatched(double hunterHp, double hunterDps, double[] monsterHp, double[] monsterDps)
	{
		if (hunterDps <= 0)
		{
			return monsterHp.length > 0; // it cannot hurt them: any fight is lost
		}
		double elapsed = 0;
		double taken = 0;
		for (int i = 0; i < monsterHp.length; i++)
		{
			final double killTime = monsterHp[i] / hunterDps;
			for (int j = i; j < monsterHp.length; j++)
			{
				taken += monsterDps[j] * killTime; // everything still alive hits for as long as this one takes to die
			}
			elapsed += killTime;
		}
		return (taken > (hunterHp * HP_BUDGET)) && (elapsed > 0);
	}
}
