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
 * Remembers, per thread, that a magic formula just resisted a cast, so the next hit outcome reported on that thread for the
 * same attacker, target and skill (identity) can say so. Pure on purpose: no game classes, so it is unit tested without a server.
 */
public final class OutcomeResist
{
	private static final ThreadLocal<Object[]> MARK = new ThreadLocal<>();

	private OutcomeResist()
	{
	}

	/** Remember a resist for this thread, replacing any earlier one. */
	public static void mark(Object attacker, Object target, Object skill)
	{
		MARK.set(new Object[]
		{
			attacker,
			target,
			skill
		});
	}

	/**
	 * Read and clear this thread's mark.
	 * @return {@code true} only if a mark exists and its attacker, target and skill are the very same objects
	 */
	public static boolean take(Object attacker, Object target, Object skill)
	{
		final Object[] mark = MARK.get();
		if (mark == null)
		{
			return false;
		}
		MARK.remove();
		return (mark[0] == attacker) && (mark[1] == target) && (mark[2] == skill);
	}
}
