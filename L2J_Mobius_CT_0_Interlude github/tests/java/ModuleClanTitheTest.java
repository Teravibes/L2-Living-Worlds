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

import java.lang.reflect.Constructor;

import org.l2jmobius.gameserver.livingpop.ClanRules;
import org.l2jmobius.gameserver.modules.ModuleClans;
import org.l2jmobius.gameserver.modules.ModuleHandles;

/** The per-clan tithe override a module sets through ModuleClans: clamped, NaN refused, gone after clear. Pure classes, no server. */
public class ModuleClanTitheTest
{
	private static int failures;

	private static void check(String name, boolean ok)
	{
		if (!ok)
		{
			failures++;
			System.out.println("FAIL: " + name);
		}
	}

	public static void main(String[] args) throws Exception
	{
		// the constructor is package-private (the module loader makes it), so the test reaches it by reflection
		final Constructor<ModuleClans> constructor = ModuleClans.class.getDeclaredConstructor(ModuleHandles.class);
		constructor.setAccessible(true);
		final ModuleClans clans = constructor.newInstance(new ModuleHandles("test"));
		check("no override by default", ModuleClans.tithePercent(7) == null);

		clans.setTithePercent(7, 12.5);
		check("value is kept", ModuleClans.tithePercent(7) != null && ModuleClans.tithePercent(7) == 12.5);
		check("other clans are untouched", ModuleClans.tithePercent(8) == null);

		clans.setTithePercent(7, -3.0);
		check("negative becomes 0", ModuleClans.tithePercent(7) != null && ModuleClans.tithePercent(7) == 0.0);

		clans.setTithePercent(7, ClanRules.PLAYER_CLAN_TITHE_MAX + 40.0);
		check("above max becomes max", ModuleClans.tithePercent(7) != null && ModuleClans.tithePercent(7) == ClanRules.PLAYER_CLAN_TITHE_MAX);

		boolean refused = false;
		try
		{
			clans.setTithePercent(7, Double.NaN);
		}
		catch (IllegalArgumentException e)
		{
			refused = true;
		}
		check("NaN is refused", refused);
		check("a refused value keeps the last one", ModuleClans.tithePercent(7) != null && ModuleClans.tithePercent(7) == ClanRules.PLAYER_CLAN_TITHE_MAX);

		clans.clearTithePercent(7);
		check("null after clear", ModuleClans.tithePercent(7) == null);

		if (failures > 0)
		{
			System.out.println(failures + " check(s) failed.");
			System.exit(1);
		}
		System.out.println("ModuleClanTitheTest: all checks passed.");
	}
}
