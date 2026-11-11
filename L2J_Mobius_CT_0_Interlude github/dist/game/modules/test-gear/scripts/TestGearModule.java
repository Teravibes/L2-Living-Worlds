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
package modules.testgear;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.l2jmobius.gameserver.handler.IVoicedCommandHandler;
import org.l2jmobius.gameserver.livingpop.LivingGear;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.modules.GameModule;
import org.l2jmobius.gameserver.modules.ModuleContext;

/**
 * GM test command {@code .testgear}: a full set of one grade for each character's class on you, your target, your party
 * or every living bot (whose gear is then held until released). See MODULE.md.
 */
public class TestGearModule implements GameModule
{
	@Override
	public void onEnable(ModuleContext context)
	{
		if (!context.config().getBoolean("Enabled", false))
		{
			return; // Switch off: register nothing, behave as stock.
		}
		context.handlers().registerVoicedCommand(new TestGearCommand());
		context.logging().info("Test Gear module enabled, registered voiced command .testgear");
	}

	private static class TestGearCommand implements IVoicedCommandHandler
	{
		private static final String USAGE = "Usage: .testgear <ng|d|c|b|a|s|auto> [me|target|party|bots] | release | status";
		private static final String[] GRADES =
		{
			"ng",
			"d",
			"c",
			"b",
			"a",
			"s"
		};

		@Override
		public boolean onCommand(String command, Player gm, String params)
		{
			if (!gm.isGM())
			{
				return false;
			}
			final String[] args = (params == null) ? new String[0] : params.trim().toLowerCase().split("\\s+");
			final String first = (args.length > 0) ? args[0] : "";
			final LivingPopulationManager population = LivingPopulationManager.getInstance();
			if (first.equals("release"))
			{
				gm.sendSysMessage(population.testGearRelease(gm::sendSysMessage));
				return true;
			}
			if (first.equals("status"))
			{
				gm.sendSysMessage(population.testGearHeld() + " living bot(s) wear a held test set.");
				return true;
			}
			final int grade = grade(first);
			if (grade == Integer.MIN_VALUE)
			{
				gm.sendSysMessage(USAGE);
				return true;
			}
			final String who = (args.length > 1) ? args[1] : "me";
			if (who.equals("bots"))
			{
				gm.sendSysMessage(population.testGear(grade, null, gm::sendSysMessage));
				return true;
			}
			final List<Player> players = new ArrayList<>();
			if (who.equals("me"))
			{
				players.add(gm);
			}
			else if (who.equals("target"))
			{
				final WorldObject target = gm.getTarget();
				if (!(target instanceof Player))
				{
					gm.sendSysMessage("Target a character first.");
					return true;
				}
				players.add((Player) target);
			}
			else if (who.equals("party"))
			{
				if (gm.getParty() == null)
				{
					gm.sendSysMessage("You are not in a party.");
					return true;
				}
				players.addAll(gm.getParty().getMembers());
			}
			else
			{
				gm.sendSysMessage(USAGE);
				return true;
			}

			final Set<Integer> bots = new HashSet<>();
			int dressed = 0;
			for (Player player : players)
			{
				if (population.isLivingBot(player.getObjectId()))
				{
					bots.add(player.getObjectId()); // its row, its hold and its live character go through the population
				}
				else if (dress(player, grade))
				{
					dressed++;
				}
			}
			if (dressed > 0)
			{
				gm.sendSysMessage(dressed + " character(s) now wear a " + ((grade < 0) ? "level-fit" : LivingGear.gradeName(grade)) + " test set; what they wore is in their bag.");
			}
			if (!bots.isEmpty())
			{
				gm.sendSysMessage(population.testGear(grade, bots, gm::sendSysMessage));
			}
			if ((dressed == 0) && bots.isEmpty())
			{
				gm.sendSysMessage("Nothing was put on: no set of that grade for the class.");
			}
			return true;
		}

		/** Gives a character the set for its class and grade and puts it on; false when there is none. */
		private boolean dress(Player player, int grade)
		{
			return LivingPopulationManager.getInstance().dressPlayer(player, grade) > 0;
		}

		/** @return 0 (no grade) to 5 (S), -1 for auto, MIN_VALUE when not a grade */
		private static int grade(String text)
		{
			if (text.equals("auto"))
			{
				return -1;
			}
			for (int i = 0; i < GRADES.length; i++)
			{
				if (GRADES[i].equals(text))
				{
					return i;
				}
			}
			return Integer.MIN_VALUE;
		}

		@Override
		public String[] getCommandList()
		{
			return new String[]
			{
				"testgear"
			};
		}
	}
}
