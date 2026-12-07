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

import java.util.List;

/**
 * How the answers of the loot share rules of {@link ModuleLoot} combine into one decision. Pure on purpose: no game classes, so it is unit tested without a server.
 */
public final class LootShareRules
{
	private LootShareRules()
	{
	}

	/**
	 * Any {@code false} wins, then any {@code true}; {@code null} answers (no opinion) are ignored.
	 * @param answers what each rule said
	 * @param fallback the server's own decision, used when no rule has an opinion
	 * @return whether the member may share
	 */
	public static boolean decide(List<Boolean> answers, boolean fallback)
	{
		boolean allowed = false;
		for (Boolean answer : answers)
		{
			if (answer == null)
			{
				continue;
			}
			if (!answer)
			{
				return false;
			}
			allowed = true;
		}
		return allowed || fallback;
	}
}
