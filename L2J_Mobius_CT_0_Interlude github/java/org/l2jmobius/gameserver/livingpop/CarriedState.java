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
package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.List;

/**
 * Cold bot sim 4.0, section 7's carried state that 3.0 did not carry (decided 2026-10-26): the charges it holds, its own
 * self buffs with their time left, and its servitor (which summon, its HP and MP, its life left). Carried across the
 * hot/cold handoff and, with HP and MP, saved with the row so a restart keeps it; and its death penalty level (the server's
 * debuff 5076, lifted a level per Scroll: Recovery). Plain text: "h=..;m=..;c=..;p=..;b=id:lvl:ms,..;s=skill:hp:mp:ms".
 * @param charges the charges it holds
 * @param buffs its self buffs and their time left
 * @param servitor its servitor, or null when none is out
 * @param penalty its death penalty level (0 for none)
 */
public record CarriedState(int charges, List<Buff> buffs, Servitor servitor, int penalty)
{
	/** Nothing carried. */
	public static final CarriedState NONE = new CarriedState(0, List.of(), null, 0);

	/**
	 * @param penalty its death penalty level
	 * @return this state with that death penalty
	 */
	public CarriedState withPenalty(int penalty)
	{
		return new CarriedState(charges, buffs, servitor, Math.max(0, penalty));
	}

	/**
	 * A self buff with its time left.
	 * @param skillId the skill
	 * @param level its level
	 * @param remainingMs its time left
	 */
	public record Buff(int skillId, int level, long remainingMs)
	{
	}

	/**
	 * A servitor that is out.
	 * @param summonSkill the summon skill that calls it
	 * @param hp its HP
	 * @param mp its MP
	 * @param lifeMs its life left
	 */
	public record Servitor(int summonSkill, double hp, double mp, long lifeMs)
	{
	}

	/**
	 * @param hp the HP it carries (-1 for full)
	 * @param mp the MP it carries (-1 for full)
	 * @param state the rest
	 * @return the text saved with the row
	 */
	public static String format(double hp, double mp, CarriedState state)
	{
		final StringBuilder sb = new StringBuilder();
		sb.append("h=").append(Math.round(hp)).append(";m=").append(Math.round(mp)).append(";c=").append(state.charges()).append(";p=").append(state.penalty());
		if (!state.buffs().isEmpty())
		{
			sb.append(";b=");
			for (int i = 0; i < state.buffs().size(); i++)
			{
				final Buff buff = state.buffs().get(i);
				sb.append((i > 0) ? "," : "").append(buff.skillId()).append(':').append(buff.level()).append(':').append(buff.remainingMs());
			}
		}
		if (state.servitor() != null)
		{
			final Servitor s = state.servitor();
			sb.append(";s=").append(s.summonSkill()).append(':').append(Math.round(s.hp())).append(':').append(Math.round(s.mp())).append(':').append(s.lifeMs());
		}
		return sb.toString();
	}

	/**
	 * Reads saved text back; anything it cannot read is left out.
	 * @param text the saved text, or null
	 * @return [hp, mp] in {@code hpMp} (-1 when not saved) and the rest
	 */
	public static CarriedState parse(String text, double[] hpMp)
	{
		hpMp[0] = -1;
		hpMp[1] = -1;
		if ((text == null) || text.isBlank())
		{
			return NONE;
		}
		int charges = 0;
		int penalty = 0;
		final List<Buff> buffs = new ArrayList<>();
		Servitor servitor = null;
		for (String part : text.split(";"))
		{
			final int eq = part.indexOf('=');
			if (eq <= 0)
			{
				continue;
			}
			final String key = part.substring(0, eq);
			final String value = part.substring(eq + 1);
			try
			{
				switch (key)
				{
					case "h" -> hpMp[0] = Double.parseDouble(value);
					case "m" -> hpMp[1] = Double.parseDouble(value);
					case "c" -> charges = Integer.parseInt(value);
					case "p" -> penalty = Integer.parseInt(value);
					case "b" ->
					{
						for (String one : value.split(","))
						{
							final String[] f = one.split(":");
							if (f.length == 3)
							{
								buffs.add(new Buff(Integer.parseInt(f[0]), Integer.parseInt(f[1]), Long.parseLong(f[2])));
							}
						}
					}
					case "s" ->
					{
						final String[] f = value.split(":");
						if (f.length == 4)
						{
							servitor = new Servitor(Integer.parseInt(f[0]), Double.parseDouble(f[1]), Double.parseDouble(f[2]), Long.parseLong(f[3]));
						}
					}
					default ->
					{
					}
				}
			}
			catch (NumberFormatException e)
			{
				// a damaged part is left out
			}
		}
		return new CarriedState(charges, List.copyOf(buffs), servitor, penalty);
	}
}
