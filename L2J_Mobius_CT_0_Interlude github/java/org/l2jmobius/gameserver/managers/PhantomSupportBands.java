/*
 * Copyright (c) 2013 L2jMobius
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package org.l2jmobius.gameserver.managers;

import java.util.Set;

import org.l2jmobius.gameserver.modules.SupportBand;

/**
 * Pure rules for module support bands (FPC-641): when a healer or Elder takes a party member on and when it lets go.
 * A member with no band follows the server's own line. A member with a band is taken on under its start percent and
 * kept until its stop percent (the supporter remembers who it is topping up). A member whose band is off gets no
 * routine heal or Recharge, but still gets an emergency heal under its critical line.
 */
public final class PhantomSupportBands
{
	private PhantomSupportBands()
	{
	}

	/**
	 * Whether the member is being taken on by its band, keeping {@code topping} up to date.
	 * @param topping the members (object ids) this supporter is topping up, per kind
	 * @param band the member's band, never {@code null}
	 * @param id the member's object id
	 * @param percent the member's current HP or MP percent
	 * @return {@code true} while the member is under its start, or was taken on and is still under its stop
	 */
	public static boolean wants(Set<Integer> topping, SupportBand band, int id, int percent)
	{
		if (!band.isOn() || (percent >= band.getStop()))
		{
			topping.remove(id);
			return false;
		}
		if (percent < band.getStart())
		{
			topping.add(id);
			return true;
		}
		return topping.contains(id);
	}

	/** @return the member's emergency HP line: the band's own, else the server's */
	public static int critical(SupportBand band, int coreCritical)
	{
		return ((band == null) || (band.getCritical() < 0)) ? coreCritical : band.getCritical();
	}

	/**
	 * Whether a member qualifies for a routine heal (emergencies included).
	 * @param coreLine the server's routine line for this moment, used when the member has no band
	 */
	public static boolean wantsHeal(Set<Integer> topping, SupportBand band, int id, int hp, int coreLine, int coreCritical)
	{
		if (band == null)
		{
			return hp < coreLine;
		}
		final boolean banded = wants(topping, band, id, hp); // always run, so the topping set stays current
		return banded || (hp < critical(band, coreCritical));
	}

	/** Whether a member is an emergency (under its critical line). */
	public static boolean isCritical(SupportBand band, int hp, int coreCritical)
	{
		return hp < critical(band, coreCritical);
	}
}
