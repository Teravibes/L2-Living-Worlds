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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;

/** Held test kits and administrative dispatch; existing resolver/game-thread paths remain distinct. */
final class LivingPopulationTestGear
{
	interface Host
	{
		List<ColdBot> bots();
		GearCatalog gear();
		ColdBotDao dao();
		HotColdHandoff handoff();
		ScheduledExecutorService executor();
		void saveTestGear();
		ColdBot botById(long id);
		int shotOf(ColdBot bot, int tierStep);
		String gearNames(Map<LivingGear.Slot, Integer> gear);
		int dressPlayer(Player player, int grade);
		void stockTestConsumables(Player player, int grade);
	}
	private final Host _host;
	private static final Logger LOGGER = Logger.getLogger(LivingPopulationManager.class.getName());
	private static final int TEST_GEAR_OFF = LivingPopulationManager.TEST_GEAR_OFF;
	private final Map<Long, String> _testGearBefore = new ConcurrentHashMap<>();
	private final Map<Long, Boolean> _testGearReward = new ConcurrentHashMap<>();
	private final Map<Long, Long> _testGearGen = new ConcurrentHashMap<>();
	private final java.util.concurrent.atomic.AtomicLong _testGearGens = new java.util.concurrent.atomic.AtomicLong();
	private volatile int _testGearAll = TEST_GEAR_OFF;
	private final Map<Long, Integer> _testGearGrade = new ConcurrentHashMap<>(); // the grade the timed pass last dressed (or tried to dress) a bot in
	private final Set<Long> _testGearManual = ConcurrentHashMap.newKeySet(); // bots the .testgear command dressed: the timed pass does not redress them (not saved)
	private volatile GearCatalog _kitCatalog; // item data only, for test sets when bots do not keep gear per slot
	private static final long TEST_SOULSHOTS = 10_000L;
	private static final long TEST_SPIRITSHOTS = 5_000L;
	private static final long TEST_ARROWS = 10_000L;
	private static final long TEST_POTIONS = 200L;
	private static final long TEST_ESCAPES = 5L;
	private static final long TEST_REAGENT_CASTS = 1_000L;
	private static final int GREATER_HEALING_POTION = 1539;
	LivingPopulationTestGear(Host host) { _host = host; }
	Map<Long, String> before() { return _testGearBefore; }
	Map<Long, Boolean> reward() { return _testGearReward; }
	String testGear(int grade, Set<Integer> charIds, java.util.function.Consumer<String> reply)
	{
		return onPopulationThread(reply, () ->
		{
			final GearCatalog gear = _host.gear();
			if (gear == null)
			{
				return "Bots do not keep gear per slot here (GearSlots off), so there is nothing to dress.";
			}
			int dressed = 0;
			int skipped = 0;
			int busy = 0;
			for (ColdBot bot : _host.bots())
			{
				if ((charIds != null) && !charIds.contains((int) bot.getCharId()))
				{
					continue;
				}
				final int result = dressTestGear(bot, grade, gear);
				if (result > 0)
				{
					dressed++;
					_testGearManual.add(bot.getId()); // dressed by the command: TestGearAll leaves it alone until a release
				}
				else if (result < 0)
				{
					busy++;
				}
				else
				{
					skipped++;
				}
			}
			_host.saveTestGear();
			return dressed + " bot(s) now wear a held " + ((grade < 0) ? "level-fit" : LivingGear.gradeName(grade)) + " test set" + ((skipped > 0) ? (", " + skipped + " skipped (no set of that grade for the class, or gear not set up yet)") : "") + ((busy > 0) ? (", " + busy + " skipped while going live or cooling (run it again)") : "") + ". Release with .testgear release.";
		});
	}

	String testGearRelease(java.util.function.Consumer<String> reply)
	{
		return onPopulationThread(reply, () ->
		{
			final GearCatalog gear = _host.gear();
			int restored = 0;
			for (Map.Entry<Long, String> entry : new ArrayList<>(_testGearBefore.entrySet()))
			{
				final long id = entry.getKey();
				final ColdBot bot = _host.botById(id);
				if (bot == null)
				{
					endTestHold(id, null); // the bot is gone: nothing to give back
					continue;
				}
				if (gear == null)
				{
					continue; // kept, with its hold: a later release once gear is set up gives it back
				}
				final Map<LivingGear.Slot, Integer> own = LivingGear.decode(entry.getValue());
				final long gen = _testGearGens.incrementAndGet();
				_testGearGen.put(id, gen);
				// The backup and the hold end only once its own gear is back on (for a live bot, after the game thread put it on): a restart or
				// a failure before that keeps the backup on file, and the next release tries again. A newer dressing makes this callback stale.
				wearTestGear(bot, own, gear, "Test set taken off: wears its own gear again", worn ->
				{
					if (!_testGearGen.remove(id, gen))
					{
						return;
					}
					if (worn)
					{
						endTestHold(id, bot);
					}
					else
					{
						LOGGER.warning("LivingPopulation: " + bot.getName() + " could not put all of its own gear back on; its test hold and backup stay (run .testgear release again).");
					}
				});
				restored++;
			}
			_testGearGrade.clear();
			_testGearManual.clear();
			_host.saveTestGear();
			return restored + " bot(s) are given their own gear back and shop for gear as before" + (_testGearBefore.isEmpty() ? "." : " (a live bot's backup is kept until its gear is on).");
		});
	}

	void endTestHold(long id, ColdBot bot)
	{
		final Boolean reward = _testGearReward.remove(id);
		if ((bot != null) && (reward != null))
		{
			synchronized (bot)
			{
				bot.setRewardClaimed(reward);
				if (!bot.isHotLock())
				{
					_host.dao().update(bot);
				}
			}
		}
		_testGearBefore.remove(id);
		ColdLife.holdGear(id, false);
		_host.saveTestGear();
	}

	void setTestGearAll(int grade)
	{
		_testGearAll = grade;
	}

	void safeTestGearTick()
	{
		final int setting = _testGearAll;
		final GearCatalog gear = _host.gear();
		if ((setting == TEST_GEAR_OFF) || (gear == null))
		{
			return;
		}
		try
		{
			boolean changed = false;
			for (ColdBot bot : _host.bots())
			{
				final int wanted = (setting < 0) ? LivingGear.allowedGrade(bot.getLevel()) : setting;
				final Integer done = _testGearGrade.get(bot.getId());
				if ((bot.getGear() == null) || _testGearManual.contains(bot.getId()))
				{
					continue; // not converted to per-slot gear yet, or wearing the set the .testgear command gave it
				}
				if ((done != null) && (done == wanted) && _testGearBefore.containsKey(bot.getId()))
				{
					if (!bot.isHotLock() && (bot.getSoulshots() < (TEST_SPIRITSHOTS / 5L)))
					{
						stockTestBot(bot, gear); // in its set already: its shots topped up
					}
					continue;
				}
				final int result = dressTestGear(bot, wanted, gear);
				if (result >= 0)
				{
					_testGearGrade.put(bot.getId(), wanted); // dressed, or no set of that grade for it: not tried again until its grade changes
				}
				changed |= result > 0;
			}
			if (changed)
			{
				_host.saveTestGear();
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: test gear for every bot failed: " + e.getMessage(), e);
		}
	}

	int dressPlayer(Player player, int grade)
	{
		GearCatalog catalog = _host.gear();
		if (catalog == null)
		{
			catalog = _kitCatalog;
			if (catalog == null)
			{
				catalog = new GearCatalog(false, 0);
				_kitCatalog = catalog;
			}
		}
		if (PhantomManager.getInstance().livingBotIdOf(player) < 0)
		{
			player.sendSysMessage("Test gear: not while the autopilot drives this character (its bag review would sell the gear taken off).");
			return 0;
		}
		final int wanted = (grade < 0) ? LivingGear.allowedGrade(player.getLevel()) : grade;
		final Map<LivingGear.Slot, Integer> set = catalog.kit(player.getPlayerClass().getId(), wanted);
		int worn = 0;
		for (int itemId : LivingGear.items(set))
		{
			// A piece it already holds (an earlier test set) is put on again rather than given twice.
			final org.l2jmobius.gameserver.model.item.instance.Item held = player.getInventory().getItemByItemId(itemId);
			final org.l2jmobius.gameserver.model.item.instance.Item item = (held != null) ? held : player.getInventory().addItem(org.l2jmobius.gameserver.model.item.enums.ItemProcessType.REWARD, itemId, 1, player, null);
			if (item != null)
			{
				player.getInventory().equipItem(item);
				if (item.isEquipped())
				{
					worn++;
				}
			}
		}
		if (!set.isEmpty())
		{
			_host.stockTestConsumables(player, wanted);
			player.broadcastUserInfo();
			if (worn < set.size())
			{
				player.sendSysMessage("Test gear: " + (set.size() - worn) + " piece(s) could not be put on and are in your bag.");
			}
		}
		return worn; // the pieces it wears, not the pieces of the set: a set it could not put on is no success
	}

	void stockTestConsumables(Player player, int grade)
	{
		final Map<Integer, Long> wanted = new java.util.LinkedHashMap<>();
		// The shots its class fires only: the other kind would be sold as loot when the bot cools, adena from nothing.
		if (player.isMageClass())
		{
			wanted.put(LivingSupplies.shotIdForGrade(10, grade, true), TEST_SPIRITSHOTS); // class 10 (a mage): blessed spiritshots
		}
		else
		{
			wanted.put(LivingSupplies.shotIdForGrade(0, grade, false), TEST_SOULSHOTS); // class 0 (a fighter): soulshots
		}
		final org.l2jmobius.gameserver.model.item.instance.Item weapon = player.getActiveWeaponInstance();
		if ((weapon != null) && (weapon.getItemType() == org.l2jmobius.gameserver.model.item.type.WeaponType.BOW))
		{
			wanted.put(LivingSupplies.arrowIdForGrade(grade), TEST_ARROWS);
		}
		wanted.put(GREATER_HEALING_POTION, TEST_POTIONS);
		wanted.put(LivingSupplies.SCROLL_OF_ESCAPE, TEST_ESCAPES);
		for (org.l2jmobius.gameserver.model.skill.Skill skill : player.getAllSkills())
		{
			if ((skill != null) && !skill.isPassive() && (skill.getItemConsumeId() > 0) && (skill.getItemConsumeCount() > 0))
			{
				wanted.merge(skill.getItemConsumeId(), skill.getItemConsumeCount() * TEST_REAGENT_CASTS, Math::max);
			}
		}
		for (Map.Entry<Integer, Long> entry : wanted.entrySet())
		{
			final long lack = entry.getValue() - player.getInventory().getInventoryItemCount(entry.getKey(), -1);
			if ((entry.getKey() > 0) && (lack > 0L) && (ItemData.getInstance().getTemplate(entry.getKey()) != null))
			{
				player.getInventory().addItem(org.l2jmobius.gameserver.model.item.enums.ItemProcessType.REWARD, entry.getKey(), (int) Math.min(Integer.MAX_VALUE, lack), player, null);
			}
		}
	}

	void stockTestBot(ColdBot bot, GearCatalog gear)
	{
		synchronized (bot)
		{
			final int shot = _host.shotOf(bot, gear.tierStep());
			if (bot.getShotItem() != shot)
			{
				bot.setShotItem(shot);
				bot.setSoulshots(0L);
			}
			bot.setSoulshots(Math.max(bot.getSoulshots(), LivingSupplies.isMystic(bot.getClassId()) ? TEST_SPIRITSHOTS : TEST_SOULSHOTS));
			final int arrow = ColdLife.arrowFor(bot, gear, gear.tierStep());
			if (arrow != 0)
			{
				bot.setArrows(arrow, Math.max((bot.getArrowItem() == arrow) ? bot.getArrows() : 0L, TEST_ARROWS));
			}
			bot.setRewardClaimed(true);
		}
	}

	void onPlayerLevel(Player player, int oldLevel, int newLevel)
	{
		if ((_testGearAll != -1) || (player == null) || (player.getClient() == null) || player.isBuddyBot() || (LivingGear.allowedGrade(newLevel) <= LivingGear.allowedGrade(oldLevel)))
		{
			return;
		}
		if (_host.dressPlayer(player, LivingGear.allowedGrade(newLevel)) > 0) // (the event fires before the level is raised: the grade comes from the new level)
		{
			player.sendSysMessage("Test gear: you reached " + LivingGear.gradeName(LivingGear.allowedGrade(newLevel)) + " grade and got its test set.");
		}
	}

	int testGearHeld()
	{
		int held = 0;
		for (ColdBot bot : _host.bots())
		{
			if (_testGearBefore.containsKey(bot.getId()))
			{
				held++;
			}
		}
		return held;
	}

	String onPopulationThread(java.util.function.Consumer<String> reply, java.util.function.Supplier<String> work)
	{
		final ScheduledExecutorService executor = _host.executor();
		if (executor == null)
		{
			return "The simulation is not running.";
		}
		try
		{
			executor.execute(() ->
			{
				try
				{
					reply.accept(work.get());
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: test gear failed: " + e.getMessage(), e);
					reply.accept("That failed, see the server log.");
				}
			});
		}
		catch (RejectedExecutionException e)
		{
			return "The simulation is stopping.";
		}
		return "Working on it...";
	}

	int dressTestGear(ColdBot bot, int grade, GearCatalog gear)
	{
		final int wanted;
		final Map<LivingGear.Slot, Integer> set;
		synchronized (bot)
		{
			if (bot.getGear() == null)
			{
				return 0; // a row from before gear was kept per slot: the resolver converts it first
			}
			if (bot.isHotLock() && ((World.getInstance().getPlayer((int) bot.getCharId()) == null) || !_host.handoff().isHot(bot.getId())))
			{
				return -1;
			}
			wanted = (grade < 0) ? LivingGear.allowedGrade(bot.getLevel()) : grade;
			final LivingGear.Fit fit = ColdLife.classFit(gear, bot.getClassId(), bot.getId(), bot.getLevel());
			set = gear.kit(fit, wanted, ColdLife.wearerOf(bot, fit));
			if (set.isEmpty())
			{
				return 0;
			}
			if (_testGearBefore.putIfAbsent(bot.getId(), bot.getGear()) == null) // its own gear, not an earlier test set
			{
				_testGearReward.put(bot.getId(), bot.isRewardClaimed()); // stockTestBot marks it claimed for the hold; a release gives this back
			}
			_testGearGen.put(bot.getId(), _testGearGens.incrementAndGet()); // a pending release's callback is stale now
			ColdLife.holdGear(bot.getId(), true);
		}
		wearTestGear(bot, set, gear, "Wears a held " + LivingGear.gradeName(wanted) + " test set: " + _host.gearNames(set), worn ->
		{
		});
		stockTestBot(bot, gear);
		return 1;
	}

	void wearTestGear(ColdBot bot, Map<LivingGear.Slot, Integer> set, GearCatalog gear, String note, java.util.function.Consumer<Boolean> after)
	{
		final boolean live;
		synchronized (bot)
		{
			ColdLife.setGear(bot, set, gear);
			bot.getDecisions().add(LivingClock.now(), null, note);
			live = bot.isHotLock();
			if (!live)
			{
				_host.dao().update(bot);
			}
		}
		final Player player = live ? World.getInstance().getPlayer((int) bot.getCharId()) : null;
		if (player == null)
		{
			after.accept(true);
			return;
		}
		// The live character changes on a game thread, under the bot's monitor like the handoff's own steps.
		ThreadPool.execute(() ->
		{
			synchronized (bot)
			{
				if (bot.isHotLock() && _host.handoff().isHot(bot.getId()) && (World.getInstance().getPlayer((int) bot.getCharId()) == player))
				{
					boolean worn = false;
					try
					{
						PhantomManager.getInstance().livingWearGear(player, LivingGear.items(set)); // (its test shots and arrows come from the row: stockTestBot, then the supply sync)
						final Map<LivingGear.Slot, Integer> on = PhantomManager.getInstance().livingGearOf(player);
						ColdLife.setGear(bot, on, gear); // what it could put on
						worn = LivingGear.items(on).containsAll(LivingGear.items(set));
					}
					catch (Exception e)
					{
						LOGGER.log(Level.WARNING, "LivingPopulation: putting gear on " + bot.getName() + " failed: " + e.getMessage(), e);
					}
					after.accept(worn); // a release lifts the hold and drops the backup only when its own gear is all on
					return;
				}
			}
			// It cooled in between and the handoff wrote its live gear back: set the row again on the population thread.
			final ScheduledExecutorService executor = _host.executor();
			if (executor != null)
			{
				executor.execute(() ->
				{
					synchronized (bot)
					{
						if (!bot.isHotLock())
						{
							ColdLife.setGear(bot, set, gear);
							_host.dao().update(bot);
						}
					}
					after.accept(true);
				});
			}
			else
			{
				after.accept(false); // stopping: the backup stays for the next start
			}
		});
	}
}
