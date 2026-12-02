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
package org.l2jmobius.gameserver.modules;

/**
 * When a supporter heals or recharges one party member. A band is on (start and stop percent) or off. {@code start}
 * is the HP or MP percent under which the member is taken on; once taken on it keeps qualifying until it reaches
 * {@code stop}. For HEAL, {@code critical} is the HP percent under which the member is an emergency: it is healed
 * first, with the fast heal, even when its band is off. A critical of {@code -1} keeps the server's own line.
 * Recharge has no emergency, so its critical is ignored. Given to the server by {@link ModuleSupport.SupportBands} (FPC-641).
 */
public final class SupportBand
{
	private static final SupportBand OFF = new SupportBand(false, 0, 0, -1);

	private final boolean _on;
	private final int _start;
	private final int _stop;
	private final int _critical;

	private SupportBand(boolean on, int start, int stop, int critical)
	{
		_on = on;
		_start = clamp(start);
		_stop = Math.max(_start, clamp(stop));
		_critical = (critical < 0) ? -1 : clamp(critical);
	}

	/** Start under {@code start} percent, keep going until {@code stop} percent, the server's own critical line. */
	public static SupportBand of(int start, int stop)
	{
		return new SupportBand(true, start, stop, -1);
	}

	/** Start under {@code start} percent, keep going until {@code stop} percent, emergency under {@code critical} percent (HEAL only). */
	public static SupportBand of(int start, int stop, int critical)
	{
		return new SupportBand(true, start, stop, critical);
	}

	/** No routine heal or Recharge for this member. A heal still comes under the server's critical line. */
	public static SupportBand off()
	{
		return OFF;
	}

	/** No routine heal for this member, but a heal still comes under {@code critical} percent HP. */
	public static SupportBand off(int critical)
	{
		return new SupportBand(false, 0, 0, critical);
	}

	public boolean isOn()
	{
		return _on;
	}

	public int getStart()
	{
		return _start;
	}

	public int getStop()
	{
		return _stop;
	}

	/** @return the emergency HP percent, or {@code -1} for the server's own line */
	public int getCritical()
	{
		return _critical;
	}

	private static int clamp(int percent)
	{
		return Math.max(0, Math.min(100, percent));
	}

	@Override
	public String toString()
	{
		return _on ? ("SupportBand[" + _start + "-" + _stop + ((_critical < 0) ? "" : (", critical " + _critical)) + "]") : ("SupportBand[off" + ((_critical < 0) ? "" : (", critical " + _critical)) + "]");
	}
}
