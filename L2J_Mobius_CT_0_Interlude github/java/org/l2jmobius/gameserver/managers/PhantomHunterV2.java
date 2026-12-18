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

import static org.l2jmobius.gameserver.managers.PhantomManager.*;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.livingpop.ColdRotation;
import org.l2jmobius.gameserver.livingpop.HotDecisionLog;
import org.l2jmobius.gameserver.livingpop.HotFightBook;
import org.l2jmobius.gameserver.livingpop.HotFightRules;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.targets.TargetType;
import org.l2jmobius.gameserver.model.zone.ZoneId;

/**
 * Hot hunting 2.0 (module.ini {@code HotHunting = V2}): the hot living hunter's decisions read from the fight the cold model plays for it
 * against each monster type ({@link HotFightBook}), by the rules in {@link HotFightRules}. It judges which monster to pull (a fight it may
 * start, the best experience a second), sits down instead of roaming when nothing near is safe yet and stands at its rest line, sits for
 * MP only when its skills need it, and every second of a fight looks at the danger order: finish, heal, run, drink, fight on. A monster
 * type not in the book yet is judged the Classic way. Game thread.
 */
final class PhantomHunterV2
{
	private static final Logger LOGGER = Logger.getLogger(PhantomHunterV2.class.getName());
	/** A pick that found only fights it may start once rested asks for a rest for this long. */
	private static final long REST_WANT_MS = 5_000L;
	/** Below this HP share it always sits when it can, whatever the book says (the Classic floor). */
	private static final double HP_FLOOR = 0.5;
	/** Its own heal between fights instead of sitting, while it has this share of its MP. */
	private static final double HEAL_MP_SHARE = 0.5;
	/** Below this MP share a caster whose skills need MP sits for it. */
	private static final double MP_SIT_SHARE = 0.5;
	/** The potion percent a bot whose fight goes badly drinks at: at once. */
	private static final int DRINK_NOW_PERCENT = 100;
	/** A refused pick is logged at most once in this long per bot. */
	private static final long REFUSE_NOTE_MS = 60_000L;
	/** A holding bot walks back to within this of its spot's centre. */
	private static final int HOLD_BACK_RADIUS = 120;
	/** A holding bot's small step, shortest and longest. */
	private static final int HOLD_STEP_MIN = 60;
	private static final int HOLD_STEP_MAX = 180;
	/** The chance a holding bot steps or turns on a supervise tick (every 5 s) instead of standing. */
	private static final int HOLD_STEP_CHANCE = 40;
	/** Its spot's tally starts again once its spot's centre moves this far (another spot). */
	private static final double SPOT_MOVED = 1500;

	private final PhantomManager _mgr;

	PhantomHunterV2(PhantomManager owner)
	{
		_mgr = owner;
	}

	/** @return whether V2 drives this hunter: a hot living bot of the population (not a player's autopilot, a recruit or an Olympian) */
	static boolean on(PhantomData data)
	{
		return (data != null) && (data.livingBotId != 0) && !data.autopilot && !data.recruited && !data.olympian && !data.role.isBuddy() && HotFightRules.settings().v2();
	}

	/**
	 * A pick judged by the book.
	 * @param allowed a fight it may start now
	 * @param restedAllowed a fight it may start once rested (full HP and MP)
	 * @param score experience a second, to rank the allowed ones
	 * @param death the death chance now
	 */
	record Verdict(boolean allowed, boolean restedAllowed, double score, double death)
	{
	}

	/**
	 * Judges a pull: the target with the aggressive monsters that join it, from the HP, MP and potions it has now and once rested.
	 * @return the verdict, or {@code null} while a type in the fight is not in its book yet (the caller judges it the Classic way)
	 */
	static Verdict judge(Player phantom, PhantomData data, Monster target, List<Monster> pulled)
	{
		HotFightBook.want(data.livingBotId, target.getId());
		for (Monster other : pulled)
		{
			HotFightBook.want(data.livingBotId, other.getId());
		}
		final HotFightBook.Book book = HotFightBook.book(data.livingBotId);
		if (book == null)
		{
			return null;
		}
		final Fight now = fight(phantom, book, target, pulled, phantom.getCurrentMp(), 1.0);
		if (now == null)
		{
			return null;
		}
		final Fight rested = fight(phantom, book, target, pulled, phantom.getMaxMp(), 1.0);
		final double deathNow = now.death(phantom.getCurrentHp(), book, phantom);
		final double deathRested = (rested == null) ? 1 : rested.death(phantom.getMaxHp(), book, phantom);
		final HotFightRules.Settings settings = HotFightRules.settings();
		double exp = target.getExpReward(phantom.getLevel());
		for (Monster other : pulled)
		{
			exp += other.getExpReward(phantom.getLevel());
		}
		final double runSpeed = Math.max(1, phantom.getStat().getRunSpeed());
		final double walkMs = (phantom.calculateDistance2D(target) / runSpeed) * 1000;
		return new Verdict(HotFightRules.mayPick(deathNow, settings), HotFightRules.mayPick(deathRested, settings), HotFightRules.expPerSecond((long) exp, walkMs, now.ms), deathNow);
	}

	/** A fight's totals: its length and what it costs in HP, for the bot's death chance. */
	record Fight(double ms, double taken, double variance, double healed, boolean stalemate)
	{
		double death(double hp, HotFightBook.Book book, Player phantom)
		{
			if (stalemate)
			{
				return 1;
			}
			return HotFightRules.deathChance(hp, taken, variance, healed, potionHeal(phantom, book, ms / 1000.0));
		}
	}

	/**
	 * The fight against the target and the monsters that join it, fought in turn (a pack of the target's own type as the book's pack), the
	 * ones still standing hitting it all along, as the cold loop adds them up.
	 * @param share the share of the target's fight still to go (1 for a fresh one)
	 * @return the totals, or {@code null} when a type is not in the book yet
	 */
	static Fight fight(Player phantom, HotFightBook.Book book, Monster target, List<Monster> others, double mp, double share)
	{
		final boolean pet = phantom.getSummon() != null;
		final HotFightBook.Entry first = book.entry(target.getId());
		if (first == null)
		{
			return null;
		}
		int same = 1;
		final List<ColdRotation.Fight> fights = new ArrayList<>();
		final List<ColdRotation.Fight> rests = new ArrayList<>();
		for (Monster other : others)
		{
			if ((other.getId() == target.getId()) && (same < 3) && (share >= 1))
			{
				same++;
				continue; // fought together with the target as a pack
			}
			final HotFightBook.Entry entry = book.entry(other.getId());
			if (entry == null)
			{
				return null;
			}
			rests.add(entry.at(mp, pet));
		}
		fights.add(first.pack(same, mp, pet));
		fights.addAll(rests);
		double ms = 0;
		double taken = 0;
		double variance = 0;
		double healed = 0;
		boolean stalemate = false;
		double mpLeft = mp;
		for (int i = 0; i < fights.size(); i++)
		{
			final ColdRotation.Fight own = fights.get(i);
			final double part = (i == 0) ? Math.max(0.05, share) : hpShare(others, i, target);
			final double length = own.ms() * part;
			stalemate |= own.stalemate();
			ms += length;
			taken += own.hpTaken() * part;
			variance += own.hpVariance() * part;
			healed += own.hpHealed() * part;
			mpLeft -= own.mpUsed() * part;
			for (int j = i + 1; j < fights.size(); j++)
			{
				final ColdRotation.Fight waiting = fights.get(j);
				if (waiting.ms() > 0)
				{
					taken += waiting.hpTaken() * (length / waiting.ms());
					variance += waiting.hpVariance() * (length / waiting.ms());
				}
			}
		}
		return new Fight(ms, taken, variance, healed, stalemate);
	}

	/** @return the HP share the i-th other fighter (1-based past the target) has left; 1 when unknown */
	private static double hpShare(List<Monster> others, int i, Monster target)
	{
		int seen = 0;
		for (Monster other : others)
		{
			if (other.getId() == target.getId())
			{
				continue;
			}
			if (++seen == i)
			{
				return Math.max(0.05, other.getCurrentHp() / Math.max(1, other.getMaxHp()));
			}
		}
		return 1;
	}

	/** @return what its strongest potion stack gives back over a fight of this many seconds */
	static double potionHeal(Player phantom, HotFightBook.Book book, double seconds)
	{
		for (int i = LIVING_POTION_IDS.length - 1; i >= 0; i--)
		{
			final long carried = phantom.getInventory().getInventoryItemCount(LIVING_POTION_IDS[i], -1);
			final double[] heal = book.potions().get(LIVING_POTION_IDS[i]);
			if ((carried > 0) && (heal != null))
			{
				return HotFightRules.potionHeal(heal[0], heal[1], carried, seconds);
			}
		}
		return 0;
	}

	/** @return whether it carries a healing potion that is off its reuse */
	private static boolean potionReady(Player phantom)
	{
		for (int id : LIVING_POTION_IDS)
		{
			final Item item = phantom.getInventory().getItemByItemId(id);
			if ((item != null) && (item.getCount() > 0) && (phantom.getItemRemainingReuseTime(item.getObjectId()) <= 0))
			{
				return true;
			}
		}
		return false;
	}

	/** Logs a pick it refused, once a minute per bot. */
	static void noteRefused(Player phantom, PhantomData data, Monster target, Verdict verdict, long now)
	{
		if (now >= data.v2RefuseNoteAt)
		{
			data.v2RefuseNoteAt = now + REFUSE_NOTE_MS;
			HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.REFUSE, target.getName() + " lvl " + target.getLevel() + ": death chance " + percent(verdict.death()) + (verdict.restedAllowed() ? ", fine once rested" : ""));
		}
	}

	static String percent(double share)
	{
		return String.format(java.util.Locale.ROOT, "%.1f%%", share * 100);
	}

	/**
	 * Every second (with the self heal tick): the danger order for hot V2 hunters in a fight, and their rest out of one. The hunt, the
	 * PvP tick and the train run keep what they own.
	 */
	void tick()
	{
		if (!HotFightRules.settings().v2())
		{
			return;
		}
		final long now = System.currentTimeMillis();
		for (PhantomData data : _mgr._phantoms.values())
		{
			if (!on(data))
			{
				continue;
			}
			final Player phantom = data.player;
			try
			{
				if (phantom.isDead() || data.dormant || data.dispersing || data.livingIdle || data.eventHeld || data.classRecovering || (data.pvpTargetOid != 0) || (data.trainFleeUntil != 0) || phantom.isInsideZone(ZoneId.PEACE))
				{
					continue;
				}
				final WorldObject target = phantom.getTarget();
				final boolean attacked = isLivingUnderAttack(phantom);
				if ((target instanceof Monster) && !((Monster) target).isDead())
				{
					data.v2LastFightAt = now; // something to fight: its held spot's wait starts again
					if (!phantom.isRunning())
					{
						phantom.setRunning(); // a small step while holding its spot is walked; to a fight it runs
					}
				}
				if ((target instanceof Monster) && !((Monster) target).isDead() && (attacked || phantom.isInCombat()))
				{
					danger(phantom, data, (Monster) target, now);
					continue;
				}
				endDrinking(phantom, data);
				if ((_mgr.livingPartyLeader(phantom) == null) && (data.huntPauseUntil == 0))
				{
					rest(phantom, data, attacked, now);
				}
			}
			catch (Exception e)
			{
				LOGGER.warning("PhantomHunterV2: tick error for " + phantom.getName() + ": " + e.getMessage());
			}
		}
	}

	/** The danger order for one second of a fight. */
	private void danger(Player phantom, PhantomData data, Monster target, long now)
	{
		final HotFightBook.Book book = HotFightBook.book(data.livingBotId);
		if (book == null)
		{
			HotFightBook.want(data.livingBotId, target.getId());
			return;
		}
		final List<Monster> others = new ArrayList<>();
		for (Monster monster : World.getInstance().getVisibleObjectsInRange(phantom, Monster.class, LIVING_ATTACKER_RANGE))
		{
			if ((monster != target) && !monster.isDead() && (monster.getTarget() == phantom))
			{
				others.add(monster);
				HotFightBook.want(data.livingBotId, monster.getId());
			}
		}
		final double share = target.getCurrentHp() / Math.max(1, target.getMaxHp());
		final Fight rest = fight(phantom, book, target, others, phantom.getCurrentMp(), share);
		if (rest == null)
		{
			HotFightBook.want(data.livingBotId, target.getId());
			return;
		}
		final HotFightBook.Entry entry = book.entry(target.getId());
		final boolean finishing = others.isEmpty() && (entry != null) && HotFightRules.finishing(share, entry.at(phantom.getCurrentMp(), phantom.getSummon() != null).ms());
		final double death = rest.death(phantom.getCurrentHp(), book, phantom);
		final Skill heal = (phantom.getCurrentHpPercent() < 90) ? PhantomLivingAdapter.bestLivingSelfHeal(phantom, true) : null;
		final HotFightRules.Settings settings = HotFightRules.settings();
		final HotFightRules.Danger step = HotFightRules.danger(death, finishing, (heal != null) && !phantom.isCastingNow(), potionReady(phantom), (death > settings.runRisk()) && _mgr.livingMayRun(phantom), settings);
		switch (step)
		{
			case FINISH:
			case FIGHT_ON:
			{
				endDrinking(phantom, data);
				if ((step == HotFightRules.Danger.FINISH) && (death > settings.pickRisk()))
				{
					HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.FINISH, target.getName() + " about to die, death chance " + percent(death));
				}
				break;
			}
			case HEAL:
			{
				if (heal.getTargetType() == TargetType.ONE)
				{
					phantom.setTarget(phantom); // the hunt picks its monster back up after the cast
				}
				phantom.doCast(heal);
				HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.HEAL, heal.getName() + " in a fight with " + target.getName() + ", death chance " + percent(death));
				break;
			}
			case DRINK:
			{
				if (!data.v2Drinking)
				{
					data.v2Drinking = true;
					PhantomLivingAdapter.livingPickPotion(phantom); // its strongest, it is under attack
					phantom.getAutoPlaySettings().setAutoPotionPercent(DRINK_NOW_PERCENT);
					HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.DRINK, "fight with " + target.getName() + " going badly, death chance " + percent(death));
				}
				break;
			}
			case RUN:
			{
				endDrinking(phantom, data);
				if (_mgr.livingRetreat(phantom, data, now))
				{
					data.livingNote.set("its fight with " + target.getName() + " went badly (death chance " + percent(death) + "): it runs");
					HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.RUN, target.getName() + (others.isEmpty() ? "" : " and " + others.size() + " more") + ", death chance " + percent(death));
					spot(data).v2SpotRuns++;
					leaveIfBad(phantom, data);
				}
				break;
			}
		}
	}

	/** Puts its potion back to its usual percent once a bad fight is over. */
	private static void endDrinking(Player phantom, PhantomData data)
	{
		if (data.v2Drinking)
		{
			data.v2Drinking = false;
			phantom.getAutoPlaySettings().setAutoPotionPercent(PhantomLivingAdapter.livingPotionPercent(phantom));
		}
	}

	/**
	 * Out of a fight: sits down when the last pick found only fights it may start once rested (or under the HP floor), its own heal first
	 * when that is quicker; stands at its rest line; sits for MP only when its skills need it.
	 */
	private void rest(Player phantom, PhantomData data, boolean attacked, long now)
	{
		final HotFightBook.Book book = HotFightBook.book(data.livingBotId);
		final double line = HotFightRules.restLine((book != null) ? book.aggression() : 50);
		final boolean mpMatters = mpMatters(phantom, data.mage, book);
		final double hp = phantom.getCurrentHp() / Math.max(1, phantom.getMaxHp());
		final double mp = phantom.getCurrentMp() / Math.max(1, phantom.getMaxMp());
		if (data.resting)
		{
			if (attacked || ((hp >= line) && (!mpMatters || (mp >= line))))
			{
				_mgr.phantomHunterDriver().endRest(phantom);
				data.resting = false;
				if (!attacked)
				{
					HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.STAND, "rested to " + Math.round(hp * 100) + "% HP, " + Math.round(mp * 100) + "% MP");
				}
			}
			return;
		}
		if (attacked || phantom.isInCombat() || phantom.isCastingNow() || (phantom.getTarget() instanceof Monster))
		{
			return;
		}
		final boolean wanted = (now - data.v2RestWantedAt) < REST_WANT_MS;
		final boolean lowHp = (hp < line) && (wanted || (hp < HP_FLOOR));
		final boolean lowMp = mpMatters && (mp < MP_SIT_SHARE);
		if (!lowHp && !lowMp)
		{
			return;
		}
		if (lowHp && !lowMp && (mp >= HEAL_MP_SHARE))
		{
			final Skill heal = PhantomLivingAdapter.bestLivingSelfHeal(phantom, true);
			if (heal != null)
			{
				if (heal.getTargetType() == TargetType.ONE)
				{
					phantom.setTarget(phantom);
				}
				phantom.doCast(heal); // quicker than sitting
				HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.HEAL, heal.getName() + " between fights at " + Math.round(hp * 100) + "% HP");
				return;
			}
		}
		data.v2RestWantedAt = 0;
		_mgr.phantomHunterDriver().startRest(phantom);
		data.resting = true;
		HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.REST, (lowHp ? "HP " + Math.round(hp * 100) + "%" : "") + (lowHp && lowMp ? ", " : "") + (lowMp ? "MP " + Math.round(mp * 100) + "%" : "") + ", stands at " + Math.round(line * 100) + "%");
	}

	/** @return whether its skills need MP: from its MP reserve its fights take much longer (or never end), by the types in its book */
	static boolean mpMatters(Player phantom, boolean mage, HotFightBook.Book book)
	{
		if ((book == null) || book.entries().isEmpty())
		{
			return mage; // nothing measured yet: a caster's MP matters, a fighter's does not
		}
		final boolean pet = phantom.getSummon() != null;
		int matters = 0;
		for (HotFightBook.Entry entry : book.entries().values())
		{
			final ColdRotation.Fight full = pet ? entry.full() : entry.fullBare();
			final ColdRotation.Fight low = pet ? entry.low() : entry.lowBare();
			if (HotFightRules.mpMatters(full.ms(), low.ms(), low.stalemate()))
			{
				matters++;
			}
		}
		return (matters * 2) >= book.entries().size();
	}

	/**
	 * Supervise tick (every 5 s), a solo V2 hunter with nothing to fight: it holds its spot instead of the Classic random roam. Far from the
	 * spot's centre it walks back; near it, it waits, now and then turning with a small walked step. After HotSearchSeconds with nothing to
	 * fight it searches once (the caller's roam) and its wait starts again; its life plan may move it to another spot meanwhile.
	 * @return {@code true} while it holds (the caller does nothing more), {@code false} to search (the caller roams)
	 */
	boolean hold(Player phantom, PhantomData data, long now)
	{
		final Location home = data.home;
		if (home == null)
		{
			return false;
		}
		if (data.v2LastFightAt == 0)
		{
			data.v2LastFightAt = now; // just arrived: its wait starts now
		}
		switch (HotFightRules.hold(now - data.v2LastFightAt, HotFightRules.settings().searchSeconds(), phantom.calculateDistance2D(home)))
		{
			case SEARCH:
			{
				data.v2LastFightAt = now;
				HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.SEARCH, "nothing to fight for " + HotFightRules.settings().searchSeconds() + " s at its spot");
				return false;
			}
			case RETURN:
			{
				if (!phantom.isMoving())
				{
					final double angle = Rnd.nextDouble() * 2 * Math.PI;
					final int distance = Rnd.get(0, HOLD_BACK_RADIUS);
					final Location back = GeoEngine.getInstance().getValidLocation(phantom, new Location(home.getX() + (int) (Math.cos(angle) * distance), home.getY() + (int) (Math.sin(angle) * distance), home.getZ()));
					phantom.setRunning();
					phantom.getAI().setIntention(Intention.MOVE_TO, back);
				}
				return true;
			}
			default:
			{
				if (!phantom.isMoving() && (Rnd.get(100) < HOLD_STEP_CHANCE))
				{
					final double angle = Rnd.nextDouble() * 2 * Math.PI;
					final int distance = Rnd.get(HOLD_STEP_MIN, HOLD_STEP_MAX);
					final Location step = GeoEngine.getInstance().getValidLocation(phantom, new Location(phantom.getX() + (int) (Math.cos(angle) * distance), phantom.getY() + (int) (Math.sin(angle) * distance), phantom.getZ()));
					if (GeoEngine.getInstance().canMoveToTarget(phantom.getX(), phantom.getY(), phantom.getZ(), step.getX(), step.getY(), step.getZ(), phantom.getInstanceId()) && (Math.hypot(step.getX() - home.getX(), step.getY() - home.getY()) <= HotFightRules.HOLD_RADIUS))
					{
						phantom.setWalking();
						phantom.getAI().setIntention(Intention.MOVE_TO, step);
					}
				}
				return true;
			}
		}
	}

	/**
	 * A V2 pick scan (nearestFreeMonster): a scan that found a fight clears its spot's refused count; one that found only fights it would
	 * lose, and not ones a rest would fix, counts toward leaving the spot (at most once in REFUSED_SCAN_MS).
	 * @param found whether it found a fight
	 * @param refused whether it refused one it would lose even rested
	 */
	void scanned(Player phantom, PhantomData data, boolean found, boolean refused, long now)
	{
		if (found)
		{
			data.v2LastFightAt = now;
			spot(data).v2RefusedScans = 0;
			return;
		}
		if (!refused || ((now - data.v2RefusedScanAt) < HotFightRules.REFUSED_SCAN_MS))
		{
			return;
		}
		data.v2RefusedScanAt = now;
		spot(data).v2RefusedScans++;
		leaveIfBad(phantom, data);
	}

	/** @return its data with the spot tally on its current spot (started again when its spot's centre moved) */
	private static PhantomData spot(PhantomData data)
	{
		final Location home = data.home;
		if ((home != null) && ((data.v2Spot == null) || (Math.hypot(home.getX() - data.v2Spot.getX(), home.getY() - data.v2Spot.getY()) > SPOT_MOVED)))
		{
			data.v2Spot = home;
			data.v2SpotRuns = 0;
			data.v2RefusedScans = 0;
		}
		return data;
	}

	/** Leaves its spot for an hour when the tally says so (a solo hunter only: a party follows its leader). */
	private void leaveIfBad(Player phantom, PhantomData data)
	{
		final String why = HotFightRules.leaveSpot(data.v2SpotRuns, data.v2RefusedScans);
		if ((why == null) || (_mgr.livingPartyLeader(phantom) != null))
		{
			return;
		}
		data.v2SpotRuns = 0;
		data.v2RefusedScans = 0;
		final String left = LivingPopulationManager.getInstance().leaveHotSpot(data.livingBotId, why);
		HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.LEAVE_SPOT, (left != null) ? (left + ": " + why + ", away for an hour") : ("stays (quest monsters, newbie grounds or a party): " + why));
	}
}
