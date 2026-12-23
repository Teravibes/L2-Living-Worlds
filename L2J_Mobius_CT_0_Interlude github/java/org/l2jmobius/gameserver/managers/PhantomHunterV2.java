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
import org.l2jmobius.gameserver.livingpop.HotFightLearning;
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
import org.l2jmobius.gameserver.model.stats.Formulas;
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
	static final int DRINK_NOW_PERCENT = 100;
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

	private final PhantomManager _mgr;
	/** Whether V2 ran since the last switch off, so its state is cleared once. */
	private boolean _drinkingLeft;

	PhantomHunterV2(PhantomManager owner)
	{
		_mgr = owner;
	}

	/** @return whether V2 drives this hunter: a hot living bot of the population (not a player's autopilot, a recruit or an Olympian) */
	static boolean on(PhantomData data)
	{
		// Solo hunters only: a living party leader judged party fights with its own solo book (FPC-714), so parties hunt the Classic way
		// until a party-aware judgment exists.
		return (data != null) && (data.livingBotId != 0) && !data.autopilot && !data.recruited && !data.olympian && !data.role.isBuddy() && (data.player != null) && (data.player.getParty() == null) && HotFightRules.settings().v2();
	}

	/**
	 * Party V2 (FPC-715): the leader of a party of hot living bots judges its pulls with the party's strength. Its members stay with the party
	 * AI (heals, buffs, their own rest); only the leader's picks, pulls and the party's rest before a pull change.
	 * @return whether V2 judges this bot's pulls for its party
	 */
	static boolean partyOn(PhantomData data)
	{
		return (data != null) && (data.livingBotId != 0) && !data.autopilot && !data.recruited && !data.olympian && !data.role.isBuddy() && (data.player != null) && HotFightRules.settings().v2() && PhantomManager.getInstance().leadsLivingParty(data);
	}

	/** @return the leader and its members that fight with it: alive, near, each a living bot with its PhantomData; the leader first */
	private static List<PhantomData> mates(Player leader, PhantomData data)
	{
		final List<PhantomData> mates = new ArrayList<>();
		mates.add(data);
		if (leader.getParty() == null)
		{
			return mates;
		}
		for (Player member : leader.getParty().getMembers())
		{
			if ((member == leader) || member.isDead() || (member.calculateDistance2D(leader) > AUTOPILOT_PARTY_WAIT_RANGE))
			{
				continue;
			}
			final PhantomData other = PhantomManager.getInstance()._phantoms.get(member.getObjectId());
			if ((other != null) && (other.livingBotId != 0))
			{
				mates.add(other);
			}
		}
		return mates;
	}

	/**
	 * Judges a party pull: the target and the monsters that join it, killed at the party's summed rate, the monsters on the tank (or on the
	 * leader that pulls when there is none), its own heals and the healers' heals against them, its potions. Now and with everyone rested.
	 * @return the verdict, or {@code null} while a member's book lacks a type in the fight (judged the Classic way meanwhile)
	 */
	static Verdict judgeParty(Player leader, PhantomData data, Monster target, List<Monster> pulled)
	{
		final List<PhantomData> mates = mates(leader, data);
		final List<HotFightBook.Book> books = new ArrayList<>();
		boolean missing = false;
		for (PhantomData mate : mates)
		{
			HotFightBook.want(mate.livingBotId, target.getId());
			for (Monster other : pulled)
			{
				HotFightBook.want(mate.livingBotId, other.getId());
			}
			final HotFightBook.Book book = HotFightBook.book(mate.livingBotId);
			missing |= (book == null);
			books.add(book);
		}
		if (missing)
		{
			return null;
		}
		// The monsters hit the tank once it holds them, but the leader that pulls takes the first hits (FPC-716): the worse of the two counts.
		int tankAt = 0;
		for (int i = 0; i < mates.size(); i++)
		{
			if (PhantomPartyManager.getInstance().roleOf(mates.get(i).player) == PartyRole.TANK)
			{
				tankAt = i;
				break;
			}
		}
		final int[] holders = (tankAt == 0) ? new int[]
		{
			0
		} : new int[]
		{
			tankAt,
			0
		};
		final List<HotFightRules.PartyPart> parts = partyParts(mates, books, target, pulled);
		if (parts == null)
		{
			return null;
		}
		final HotFightRules.Settings settings = HotFightRules.settings();
		final PartyOdds now = partyOdds(mates, books, holders, parts, -1);
		final PartyOdds rested = partyOdds(mates, books, holders, parts, 1);
		final boolean allowed = HotFightRules.mayPick(now.death, settings);
		final boolean restedAllowed = HotFightRules.mayPick(rested.death, settings);
		// The share of HP and MP every member needs for the fight to be allowed (FPC-716: the party stood at its rest line although the fight
		// needed more, refused it and sat again).
		double need = 0;
		if (!allowed && restedAllowed)
		{
			double low = 0;
			double high = 1;
			for (int step = 0; step < 7; step++)
			{
				final double mid = (low + high) / 2;
				if (HotFightRules.mayPick(partyOdds(mates, books, holders, parts, mid).death, settings))
				{
					high = mid;
				}
				else
				{
					low = mid;
				}
			}
			need = high;
		}
		double exp = target.getExpReward(leader.getLevel());
		for (Monster other : pulled)
		{
			exp += other.getExpReward(leader.getLevel());
		}
		final double walkMs = (leader.calculateDistance2D(target) / Math.max(1, leader.getStat().getRunSpeed())) * 1000;
		return new Verdict(allowed, restedAllowed, HotFightRules.expPerSecond((long) exp, walkMs, now.ms), now.death, need, need);
	}

	private record PartyOdds(double death, double ms)
	{
	}

	/**
	 * @param share every member's share of HP and MP to judge at, or a negative number for what each has now
	 * @return the worst death chance over the members that may hold the monsters, and the fight's length
	 */
	private static PartyOdds partyOdds(List<PhantomData> mates, List<HotFightBook.Book> books, int[] holders, List<HotFightRules.PartyPart> parts, double share)
	{
		final List<HotFightRules.Mate> list = partyMates(mates, share);
		double death = 0;
		double ms = 0;
		for (int holder : holders)
		{
			final HotFightRules.Total fight = HotFightRules.composeParty(list, holder, parts);
			final Player body = mates.get(holder).player;
			final double hp = (share < 0) ? body.getCurrentHp() : (share * body.getMaxHp());
			death = Math.max(death, partyDeath(fight, hp, mates, list, holder, books.get(holder), share >= 0));
			ms = Math.max(ms, fight.ms());
		}
		return new PartyOdds(death, ms);
	}

	/** @return the parts of a party fight, each with every member's fights against its type; null when a member's book lacks one */
	private static List<HotFightRules.PartyPart> partyParts(List<PhantomData> mates, List<HotFightBook.Book> books, Monster target, List<Monster> pulled)
	{
		final List<HotFightRules.PartyPart> parts = new ArrayList<>();
		int same = 1;
		final List<Monster> rests = new ArrayList<>();
		for (Monster other : pulled)
		{
			// A pack only of unhurt monsters (FPC-716: one share for the whole pack read a target at 5% as a pack at 5%).
			if ((other.getId() == target.getId()) && (same < 3) && (target.getCurrentHp() >= target.getMaxHp()) && (other.getCurrentHp() >= other.getMaxHp()))
			{
				same++;
				continue;
			}
			rests.add(other);
		}
		final List<HotFightRules.Fights> first = partyFights(mates, books, target.getId());
		if (first == null)
		{
			return null;
		}
		parts.add(new HotFightRules.PartyPart(first, same, Math.max(0.05, target.getCurrentHp() / Math.max(1, target.getMaxHp()))));
		for (Monster other : rests)
		{
			final List<HotFightRules.Fights> fights = partyFights(mates, books, other.getId());
			if (fights == null)
			{
				return null;
			}
			parts.add(new HotFightRules.PartyPart(fights, 1, Math.max(0.05, other.getCurrentHp() / Math.max(1, other.getMaxHp()))));
		}
		return parts;
	}

	private static List<HotFightRules.Fights> partyFights(List<PhantomData> mates, List<HotFightBook.Book> books, int npcId)
	{
		final List<HotFightRules.Fights> fights = new ArrayList<>();
		for (int i = 0; i < mates.size(); i++)
		{
			final HotFightBook.Entry entry = books.get(i).entry(npcId);
			if (entry == null)
			{
				return null;
			}
			fights.add(entry.fights(mates.get(i).player.getSummon() != null));
		}
		return fights;
	}

	private static List<HotFightRules.Mate> partyMates(List<PhantomData> mates, double share)
	{
		final List<HotFightRules.Mate> list = new ArrayList<>();
		for (PhantomData mate : mates)
		{
			final Player player = mate.player;
			final PartyRole role = PhantomPartyManager.getInstance().roleOf(player);
			list.add(new HotFightRules.Mate((role != PartyRole.HEALER) && (role != PartyRole.BUFFER), (share < 0) ? player.getCurrentMp() : (share * player.getMaxMp())));
		}
		return list;
	}

	/** @return the holder's death chance in a party fight: its own heals, the party's healers on it (on the MP each starts with), its potions */
	private static double partyDeath(HotFightRules.Total fight, double hp, List<PhantomData> mates, List<HotFightRules.Mate> list, int holder, HotFightBook.Book holderBook, boolean rested)
	{
		if (fight.stalemate())
		{
			return 1;
		}
		final Player tank = mates.get(holder).player;
		double healPerSecond = 0;
		for (int i = 0; i < mates.size(); i++)
		{
			final Player healer = mates.get(i).player;
			// A sitting healer heals nothing now, but rested it stands with the party (FPC-717)
			if ((i != holder) && (PhantomPartyManager.getInstance().roleOf(healer) == PartyRole.HEALER) && (rested || !healer.isSitting()))
			{
				healPerSecond += HotFightBook.partyHealPerSecond(healer, list.get(i).mp(), (long) fight.ms());
			}
		}
		return HotFightRules.deathChance(hp, fight.taken(), fight.variance(), fight.healed() + (healPerSecond * (fight.ms() / 1000.0)), potionHeal(tank, holderBook, fight.ms() / 1000.0));
	}

	/**
	 * The party's rest before a pull (FPC-715): when the leader's last scan found only fights the party may start once rested, the leader sits
	 * (its members, seeing it sit, rest to full as the party AI does) and stands once every member near is at its rest line in HP, and in MP
	 * for those whose skills use it.
	 */
	private void partyRest(Player leader, PhantomData data, boolean attacked, long now)
	{
		final HotFightBook.Book book = HotFightBook.book(data.livingBotId);
		final double line = HotFightRules.restLine((book != null) ? book.aggression() : 50);
		if (data.resting)
		{
			if (attacked || partyReady(leader, data, line))
			{
				data.v2NeedHp = 0;
				data.v2NeedMp = 0;
				_mgr.phantomHunterDriver().endRest(leader);
				data.resting = false;
				if (!attacked)
				{
					HotDecisionLog.note(leader.getName(), leader.getLevel(), HotDecisionLog.Event.STAND, "party rested to " + Math.round(line * 100) + "%");
				}
			}
			return;
		}
		if (attacked || leader.isInCombat() || leader.isCastingNow() || (leader.getTarget() instanceof Monster))
		{
			return;
		}
		if ((data.restWalkUntil != 0) && partyReady(leader, data, line))
		{
			stopRestWalk(leader, data);
			return;
		}
		if (((now - data.v2RestWantedAt) >= REST_WANT_MS) && (data.restWalkUntil == 0))
		{
			return;
		}
		if (_mgr.walkToRestPoint(leader, data, now))
		{
			return;
		}
		if (_mgr.livingRestAway(leader, data, now))
		{
			return; // FPC-791
		}
		data.v2RestWantedAt = 0;
		_mgr.phantomHunterDriver().startRest(leader);
		data.resting = true;
		HotDecisionLog.note(leader.getName(), leader.getLevel(), HotDecisionLog.Event.REST, "party rests: only fights it may start once rested are near");
	}

	/**
	 * A pick judged by the book.
	 * @param allowed a fight it may start now
	 * @param restedAllowed a fight it may start once rested (full HP and MP)
	 * @param score experience a second, to rank the allowed ones
	 * @param death the death chance now
	 * @param needHp the HP share it must rest to before the fight is allowed (0 when allowed now or never)
	 * @param needMp the MP share it must rest to (0 when its MP now is enough)
	 */
	record Verdict(boolean allowed, boolean restedAllowed, double score, double death, double needHp, double needMp)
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
		final HotFightRules.Total now = withDrain(fight(phantom, book, target, pulled, phantom.getCurrentMp(), 1.0), phantom, data); // FPC-721: what is hitting it now keeps hitting
		if (now == null)
		{
			return null;
		}
		final HotFightRules.Total rested = fight(phantom, book, target, pulled, phantom.getMaxMp(), 1.0);
		final HotFightRules.Settings settings = HotFightRules.settings();
		final double deathNow = death(now, phantom.getCurrentHp(), book, phantom, true);
		final double deathRested = (rested == null) ? 1 : death(rested, phantom.getMaxHp(), book, phantom, true);
		// FPC-731: a caster under its cast line cannot cast at all, yet the book's fight from its MP reserve still nukes; a slow monster
		// then cost "0%" and it walked back to melee it with an empty mana bar until it died. Out of MP it picks nothing and rests for MP.
		final boolean dry = dry(phantom, data);
		// FPC-764: and with no potion drunk the fight must still be unlikely to kill it (potions are the reserve, not the plan).
		final boolean allowed = !dry && pickable(now, phantom.getCurrentHp(), book, phantom, settings);
		final boolean restedAllowed = (rested != null) && pickable(rested, phantom.getMaxHp(), book, phantom, settings);
		double needHp = 0;
		double needMp = 0;
		if (!allowed && restedAllowed)
		{
			// The HP (and MP) it must rest to before this fight is allowed: it stands up only then (FPC-714).
			final boolean mpEnough = !dry && pickable(now, phantom.getMaxHp(), book, phantom, settings);
			final HotFightRules.Total basis = mpEnough ? now : rested;
			needMp = mpEnough ? 0 : 1;
			double low = phantom.getCurrentHp();
			double high = phantom.getMaxHp();
			for (int i = 0; i < 12; i++)
			{
				final double mid = (low + high) / 2;
				if (pickable(basis, mid, book, phantom, settings))
				{
					high = mid;
				}
				else
				{
					low = mid;
				}
			}
			needHp = Math.min(1, high / Math.max(1, phantom.getMaxHp()));
		}
		double exp = target.getExpReward(phantom.getLevel());
		for (Monster other : pulled)
		{
			exp += other.getExpReward(phantom.getLevel());
		}
		final double runSpeed = Math.max(1, phantom.getStat().getRunSpeed());
		final double walkMs = (phantom.calculateDistance2D(target) / runSpeed) * 1000;
		return new Verdict(allowed, restedAllowed, HotFightRules.expPerSecond((long) exp, walkMs, now.ms()), deathNow, needHp, needMp);
	}

	/** @return whether a fight from this HP may be started: its death chance with potions under the pick line, and without any under BARE_PICK_RISK (FPC-764) */
	private static boolean pickable(HotFightRules.Total fight, double hp, HotFightBook.Book book, Player phantom, HotFightRules.Settings settings)
	{
		return HotFightRules.mayPick(death(fight, hp, book, phantom, true), death(fight, hp, book, phantom, false), settings);
	}

	/**
	 * @param fight the fight's totals
	 * @param hp the HP it starts with
	 * @param potions whether its potions count (from when their reuse ends)
	 * @return the death chance
	 */
	static double death(HotFightRules.Total fight, double hp, HotFightBook.Book book, Player phantom, boolean potions)
	{
		if (fight.stalemate())
		{
			return 1;
		}
		return HotFightRules.deathChance(hp, fight.taken(), fight.variance(), fight.healed(), potions ? potionHeal(phantom, book, fight.ms() / 1000.0) : potionLeft(phantom, book, fight.ms() / 1000.0));
	}

	/**
	 * The fight against the target and the monsters that join it, fought in turn (a pack of the target's own type as the book's pack when
	 * it can afford one), each with the MP left when it begins and its own HP left, the ones still standing hitting it all along.
	 * @param share the share of the target's fight still to go (1 for a fresh one)
	 * @return the totals, or {@code null} when a type is not in the book yet
	 */
	static HotFightRules.Total fight(Player phantom, HotFightBook.Book book, Monster target, List<Monster> others, double mp, double share)
	{
		return fight(phantom, book, target, others, mp, share, true);
	}

	/**
	 * @param learned whether each type's HP cost is corrected by what its real fights taught (FPC-720); false gives the raw book, the one
	 *            real fights are measured against
	 * @see #fight(Player, HotFightBook.Book, Monster, List, double, double)
	 */
	static HotFightRules.Total fight(Player phantom, HotFightBook.Book book, Monster target, List<Monster> others, double mp, double share, boolean learned)
	{
		final PhantomData data = learned ? PhantomManager.getInstance()._phantoms.get(phantom.getObjectId()) : null;
		final long botId = (data == null) ? 0 : data.livingBotId;
		final boolean pet = phantom.getSummon() != null;
		final HotFightBook.Entry first = book.entry(target.getId());
		if (first == null)
		{
			return null;
		}
		int same = 1;
		final List<HotFightRules.Part> rests = new ArrayList<>();
		for (Monster other : others)
		{
			final HotFightBook.Entry entry = book.entry(other.getId());
			if (entry == null)
			{
				return null;
			}
			if ((other.getId() == target.getId()) && (same < 3) && (share >= 1) && (other.getCurrentHp() >= other.getMaxHp()))
			{
				same++;
				continue; // fought together with the target as a pack
			}
			rests.add(new HotFightRules.Part(scaled(entry.fights(pet), botId, other.getId(), phantom.getMaxHp()), 1, Math.max(0.05, other.getCurrentHp() / Math.max(1, other.getMaxHp()))));
		}
		final List<HotFightRules.Part> parts = new ArrayList<>();
		parts.add(new HotFightRules.Part(scaled(first.fights(pet), botId, target.getId(), phantom.getMaxHp()), same, share));
		parts.addAll(rests);
		return HotFightRules.compose(parts, mp);
	}

	/**
	 * @return a type's fights with their HP cost (and its spread) multiplied by what this bot's real fights against it taught (FPC-720); the
	 *         book's own when nothing is learned
	 */
	private static HotFightRules.Fights scaled(HotFightRules.Fights fights, long botId, int npcId, double maxHp)
	{
		final double factor = (botId == 0) ? 1 : HotFightLearning.factor(botId, npcId);
		if (factor == 1)
		{
			return fights;
		}
		return new HotFightRules.Fights()
		{
			@Override
			public HotFightRules.Leg alone(double mp)
			{
				return scaled(fights.alone(mp), factor, maxHp);
			}

			@Override
			public HotFightRules.Leg together(int size, double mp)
			{
				return scaled(fights.together(size, mp), factor, maxHp);
			}
		};
	}

	private static HotFightRules.Leg scaled(HotFightRules.Leg leg, double factor, double maxHp)
	{
		// FPC-721: corrected the way the factor was learned (with the floor), so a fight the book called free is not free once learned.
		return (leg == null) ? null : new HotFightRules.Leg(leg.ms(), leg.stalemate(), leg.mpUsed(), HotFightLearning.corrected(leg.taken(), factor, maxHp), leg.variance() * factor * factor, leg.healed());
	}

	/** Seconds of HP history the drain is read over. */
	private static final int DRAIN_SECONDS = 10;

	/**
	 * Every second: its HP into the last {@link #DRAIN_SECONDS} seconds' history (FPC-721).
	 */
	static void trackDrain(Player phantom, PhantomData data)
	{
		final long now = System.currentTimeMillis();
		if ((now - data.v2HpAt) > 3_000L)
		{
			data.v2HpFilled = 0; // back from town, a death or a break: the old seconds say nothing about now
		}
		data.v2HpAt = now;
		data.v2HpWindow[data.v2HpIndex] = phantom.getCurrentHp();
		data.v2HpIndex = (data.v2HpIndex + 1) % DRAIN_SECONDS;
		if (data.v2HpFilled < DRAIN_SECONDS)
		{
			data.v2HpFilled++;
		}
	}

	/**
	 * @return the HP a second it really lost over the last {@link #DRAIN_SECONDS} seconds, heals and potions counted (0 while it holds or gains)
	 */
	static double drainPerSecond(Player phantom, PhantomData data)
	{
		if (data.v2HpFilled < DRAIN_SECONDS)
		{
			return 0;
		}
		final double oldest = data.v2HpWindow[data.v2HpIndex]; // the next slot to be written is the oldest
		return Math.max(0, oldest - phantom.getCurrentHp()) / DRAIN_SECONDS;
	}

	/**
	 * A fight's totals with the HP it is really losing now taken into account (FPC-721): over the fight, or at least the next
	 * {@link #DRAIN_SECONDS} seconds, it loses no less than it lost a second lately. A fight the book calls free while monsters it never
	 * counted keep hitting it (Cadodil drank six potions from 40% to 3% against one level 38 monster and never ran) is then priced at what
	 * it costs.
	 */
	static HotFightRules.Total withDrain(HotFightRules.Total fight, Player phantom, PhantomData data)
	{
		if ((fight == null) || (data == null))
		{
			return fight;
		}
		final double drain = drainPerSecond(phantom, data);
		if (drain <= 0)
		{
			return fight;
		}
		final double taken = Math.max(fight.taken(), drain * Math.max(DRAIN_SECONDS, fight.ms() / 1000.0));
		return (taken <= fight.taken()) ? fight : new HotFightRules.Total(fight.ms(), taken, fight.variance(), fight.healed(), fight.stalemate(), fight.mpLeft());
	}

	/** Fights measured longer than this are dropped (it lost the monster, or the fight turned into something else). */
	private static final long LEARN_MAX_MS = 180_000L;

	/**
	 * A solo V2 pick starts measuring the fight against its raw book (FPC-720).
	 * @return the words the PICK line adds: the HP cost the corrected and the raw book expect
	 */
	static String startLearning(Player phantom, PhantomData data, Monster target, List<Monster> pulled)
	{
		data.v2LearnOid = 0;
		final HotFightBook.Book book = HotFightBook.book(data.livingBotId);
		if (book == null)
		{
			return "";
		}
		final HotFightRules.Total raw = fight(phantom, book, target, pulled, phantom.getCurrentMp(), 1.0, false);
		final HotFightRules.Total learned = withDrain(fight(phantom, book, target, pulled, phantom.getCurrentMp(), 1.0, true), phantom, data);
		if ((raw == null) || (learned == null))
		{
			return "";
		}
		data.v2LearnOid = target.getObjectId();
		data.v2LearnNpc = pulled.isEmpty() ? target.getId() : 0; // with other monsters in it, only its cost over all fights learns
		data.v2LearnBooked = raw.taken();
		data.v2LearnReal = 0;
		data.v2LearnLastHp = phantom.getCurrentHp();
		data.v2LearnAt = System.currentTimeMillis();
		return ", HP cost " + share(learned.taken(), phantom) + " (book " + share(raw.taken(), phantom) + ")";
	}

	/** Every second: the HP it lost since the last second counts toward the fight it measures (heals and potions in between are not). */
	static void trackLearning(Player phantom, PhantomData data)
	{
		if (data.v2LearnOid == 0)
		{
			return;
		}
		if ((System.currentTimeMillis() - data.v2LearnAt) > LEARN_MAX_MS)
		{
			data.v2LearnOid = 0;
			return;
		}
		final double hp = phantom.getCurrentHp();
		if (hp < data.v2LearnLastHp)
		{
			data.v2LearnReal += data.v2LearnLastHp - hp;
		}
		data.v2LearnLastHp = hp;
	}

	/**
	 * A kill (or its death) ends the fight it measures, when it is that fight's monster (or it died): the real cost is booked.
	 * @param killedOid the monster it just killed, or 0 when it died
	 * @return the words the KILL or DEATH line adds, empty when no fight was measured
	 */
	static String finishLearning(Player phantom, PhantomData data, int killedOid)
	{
		if ((data.v2LearnOid == 0) || ((killedOid != 0) && (killedOid != data.v2LearnOid)))
		{
			return "";
		}
		trackLearning(phantom, data);
		if (data.v2LearnOid == 0)
		{
			return ""; // measured too long: dropped
		}
		data.v2LearnOid = 0;
		final double real = data.v2LearnReal + ((killedOid == 0) ? data.v2LearnLastHp : 0); // a death cost all it had left
		final double ratio = HotFightLearning.record(data.livingBotId, data.v2LearnNpc, data.v2LearnBooked, real, phantom.getMaxHp());
		return ", took " + share(real, phantom) + " (book " + share(data.v2LearnBooked, phantom) + ", x" + String.format(java.util.Locale.ROOT, "%.1f", ratio) + ")";
	}

	/** @return ", zone ..." for the log, empty when it has none (FPC-720) */
	private static String zoneWords(PhantomData data)
	{
		final String zone = LivingPopulationManager.getInstance().huntingZoneOf(data.livingBotId);
		return (zone == null) ? "" : ", zone " + zone;
	}

	private static String share(double hp, Player phantom)
	{
		return Math.round((100 * hp) / Math.max(1, phantom.getMaxHp())) + "%";
	}

	/**
	 * @return what its potions give back over a fight of this many seconds: the best stack (its first only once its reuse is over, FPC-714), the
	 *         same one the drink picks (FPC-716), plus what is left of the one it drank last
	 */
	static double potionHeal(Player phantom, HotFightBook.Book book, double seconds)
	{
		final double left = potionLeft(phantom, book, seconds);
		// The potion the drink picks, no other (FPC-717: the best stack over the fight could be one the drink would not take now).
		final int id = PhantomLivingAdapter.livingPotionChoice(phantom, true);
		final double[] heal = (id == 0) ? null : book.potions().get(id);
		if (heal == null)
		{
			return left;
		}
		final Item item = phantom.getInventory().getItemByItemId(id);
		final double waitS = (item == null) ? 0 : (phantom.getItemRemainingReuseTime(item.getObjectId()) / 1000.0);
		return left + HotFightRules.potionHeal(heal[0], heal[1], phantom.getInventory().getInventoryItemCount(id, -1), Math.max(0, seconds - waitS));
	}

	/** @return what is left of the potion it drank last, over a fight of this many seconds (FPC-716) */
	static double potionLeft(Player phantom, HotFightBook.Book book, double seconds)
	{
		final PhantomData data = PhantomManager.getInstance()._phantoms.get(phantom.getObjectId());
		if ((data == null) || (data.v2PotionDrunkId == 0))
		{
			return 0;
		}
		final double[] heal = book.potions().get(data.v2PotionDrunkId);
		return (heal == null) ? 0 : heal[0] * Math.min(seconds, Math.max(0, heal[1] - ((System.currentTimeMillis() - data.v2PotionDrunkAt) / 1000.0)));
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

	/**
	 * @return whether this is a caster under its cast line (FPC-731): it can cast nothing, so it starts no fight until it has rested for MP
	 */
	static boolean dry(Player phantom, PhantomData data)
	{
		if (!data.mage)
		{
			data.v2Dry = false;
			return false;
		}
		// FPC-766: once under its cast line it stays dry until it has rested to DRY_UNTIL_MP_PERCENT. Right at the line its regen lifted it to 21%,
		// it picked a fight, cast once and was dry again: overnight mages picked, refused "out of MP" and picked again without ever sitting.
		final double mp = phantom.getCurrentMpPercent();
		if (mp < PhantomManager.MAGE_CAST_MP_PERCENT)
		{
			data.v2Dry = true;
		}
		else if (mp >= DRY_UNTIL_MP_PERCENT)
		{
			data.v2Dry = false;
		}
		return data.v2Dry;
	}

	/** FPC-766: a dry caster picks fights again from this MP percent. */
	private static final double DRY_UNTIL_MP_PERCENT = 60;

	/** Logs a pick it refused, once a minute per bot. */
	static void noteRefused(Player phantom, PhantomData data, Monster target, Verdict verdict, long now)
	{
		if (now >= data.v2RefuseNoteAt)
		{
			data.v2RefuseNoteAt = now + REFUSE_NOTE_MS;
			HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.REFUSE, target.getName() + " lvl " + target.getLevel() + ": " + (dry(phantom, data) ? "out of MP" : ("death chance " + percent(verdict.death()))) + (verdict.restedAllowed() ? ", fine once rested" : ""));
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
			if (_drinkingLeft)
			{
				// V2 was switched off: no bot keeps the 100% potion V2 set in a bad fight (FPC-714).
				for (PhantomData data : _mgr._phantoms.values())
				{
					if (data.v2Drinking && (data.player != null))
					{
						endDrinking(data.player, data);
					}
					data.v2NeedHp = 0;
					data.v2NeedMp = 0;
				}
				_drinkingLeft = false;
			}
			return;
		}
		_drinkingLeft = true;
		final long now = System.currentTimeMillis();
		for (PhantomData data : _mgr._phantoms.values())
		{
			final boolean solo = on(data);
			final boolean party = !solo && partyOn(data);
			if (!solo && data.v2Drinking && (data.player != null))
			{
				endDrinking(data.player, data); // out of solo V2 (a party, recruited, its own player): its usual potion again (FPC-716)
			}
			if (!solo && !party)
			{
				data.v2NeedHp = 0;
				data.v2NeedMp = 0;
				continue;
			}
			final Player phantom = data.player;
			try
			{
				if (phantom.isDead() || data.dormant || data.dispersing || data.livingIdle || data.eventHeld || (data.livingRaidPhase != 0) || data.classRecovering || (data.pvpTargetOid != 0) || (data.trainFleeUntil != 0) || phantom.isInsideZone(ZoneId.PEACE))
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
					if (solo)
					{
						danger(phantom, data, (Monster) target, now); // a party's leader keeps the party AI's heals and its Classic potion
					}
					continue;
				}
				endDrinking(phantom, data);
				if (data.huntPauseUntil == 0)
				{
					if (solo)
					{
						rest(phantom, data, attacked, now);
					}
					else
					{
						partyRest(phantom, data, attacked, now);
					}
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
		final HotFightRules.Total rest = withDrain(fight(phantom, book, target, others, phantom.getCurrentMp(), share), phantom, data); // FPC-721
		if (rest == null)
		{
			HotFightBook.want(data.livingBotId, target.getId());
			return;
		}
		data.v2PricedAt = now; // V2 decides its heal this second; the Classic self heal stays off only then (FPC-716)
		final HotFightBook.Entry entry = book.entry(target.getId());
		boolean finishing = others.isEmpty() && (entry != null) && HotFightRules.finishing(share, entry.at(phantom.getCurrentMp(), phantom.getSummon() != null).ms());
		if (finishing)
		{
			// FPC-739: "about to die" is the book's guess; a monster that takes longer than the book said is finished for FINISH_MS of real time
			// at most, then the fight is priced as any other (Gorvyn swung 7 s at a 100% death chance on a Werewolf that outlasted the book).
			final long wall = System.currentTimeMillis();
			if (data.v2FinishTarget != target.getObjectId())
			{
				data.v2FinishTarget = target.getObjectId();
				data.v2FinishSince = wall;
			}
			finishing = HotFightRules.finishWindow(wall - data.v2FinishSince);
		}
		// Each way out is priced on its own (FPC-714): no potion at all, a potion drunk now (only when one is off its reuse), its heal cast now
		// (only when it heals more than the fight takes away during the cast, and it lives through the cast).
		final double hp = phantom.getCurrentHp();
		final double death = death(rest, hp, book, phantom, false);
		final boolean potion = potionReady(phantom);
		final double deathDrink = death(rest, hp, book, phantom, true); // its potions as the pick counts them, a potion on its reuse from when it comes off (FPC-723)
		final Skill heal = ((phantom.getCurrentHpPercent() < 90) && !phantom.isCastingNow()) ? PhantomLivingAdapter.bestLivingSelfHeal(phantom, true) : null;
		boolean healWorth = false;
		double deathHealed = 1;
		if (heal != null)
		{
			final double healAmount = LivingPopulationManager.healPower(heal);
			final double castMs = Formulas.calcAtkSpd(phantom, heal, heal.getHitTime());
			final double duringCast = (rest.taken() / Math.max(1, rest.ms())) * castMs;
			healWorth = HotFightRules.healWorth(healAmount, duringCast, hp, phantom.getMaxHp());
			if (healWorth)
			{
				// After the cast: the hits taken during it, and the rest of the fight on the MP the heal leaves (FPC-716: it counted neither).
				final double mpAfter = Math.max(0, phantom.getCurrentMp() - PhantomCombatActions.mpCost(phantom, heal));
				final HotFightRules.Total after = withDrain(fight(phantom, book, target, others, mpAfter, share), phantom, data); // FPC-721
				deathHealed = (after == null) ? 1 : death(after, Math.min(phantom.getMaxHp(), (hp - duringCast) + healAmount), book, phantom, false);
			}
		}
		final HotFightRules.Settings settings = HotFightRules.settings();
		// FPC-765: it runs only from monsters it can outrun, and not again from the same one within RUN_AGAIN_MS: else it drinks, heals or fights.
		final boolean canRun = (death > settings.runRisk()) && (deathDrink > settings.runRisk()) && outruns(phantom, target, others) && HotFightRules.mayRunAgain(System.currentTimeMillis() - data.v2RunAt, data.v2RunTarget == target.getObjectId()) && _mgr.livingMayRun(phantom);
		HotFightRules.Danger step = HotFightRules.danger(death, deathHealed, deathDrink, finishing, healWorth, potion, canRun, settings);
		if ((step == HotFightRules.Danger.RUN) && !_mgr.livingRetreat(phantom, data, now))
		{
			// No safe way out: the order again without running (FPC-716: it drank or did nothing, never its heal).
			step = HotFightRules.danger(death, deathHealed, deathDrink, finishing, healWorth, potion, false, settings);
		}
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
				drink(phantom, data, target, death);
				break;
			}
			case RUN:
			{
				endDrinking(phantom, data);
				data.v2RunAt = System.currentTimeMillis();
				data.v2RunTarget = target.getObjectId();
				// livingRetreat above has started the run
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

	/** @return whether it is faster than the target and every other monster on it (FPC-765) */
	private static boolean outruns(Player phantom, Monster target, List<Monster> others)
	{
		double fastest = target.getStat().getRunSpeed();
		for (Monster other : others)
		{
			fastest = Math.max(fastest, other.getStat().getRunSpeed());
		}
		return HotFightRules.outruns(phantom.getStat().getRunSpeed(), fastest);
	}

	/** Drinks at once: its strongest potion with the auto potion at 100% until the fight is no longer going badly. */
	private static void drink(Player phantom, PhantomData data, Monster target, double death)
	{
		PhantomLivingAdapter.livingPickPotion(phantom); // its strongest off its reuse, it is under attack
		// Set on every DRINK (FPC-717: a potion switch could put it back to its usual percent while it still meant to drink).
		phantom.getAutoPlaySettings().setAutoPotionPercent(DRINK_NOW_PERCENT);
		if (!data.v2Drinking)
		{
			data.v2Drinking = true;
			HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.DRINK, "fight with " + target.getName() + " going badly, death chance " + percent(death));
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

	/** @return whether every member near is at the share the fight it wants needs and at its rest line (FPC-716), HP for all, MP for casters */
	private static boolean partyReady(Player leader, PhantomData data, double line)
	{
		final double stand = Math.min(1, Math.max(line, Math.max(data.v2NeedHp, data.v2NeedMp)));
		for (PhantomData mate : mates(leader, data))
		{
			final Player player = mate.player;
			final boolean usesMp = mate.mage || PhantomPartyMovement.usesMp(PhantomPartyManager.getInstance().roleOf(player)); // archers, songs and dances too (FPC-717)
			if ((player.getCurrentHp() < (stand * player.getMaxHp())) || (usesMp && (player.getCurrentMp() < (stand * player.getMaxMp()))))
			{
				return false;
			}
		}
		return true;
	}

	/** Ends a walk to its rest point it no longer needs (FPC-716: healed on the way, it stood parked with its auto hunt stopped). */
	private void stopRestWalk(Player phantom, PhantomData data)
	{
		if (data.restWalkUntil != 0)
		{
			data.restWalkUntil = 0;
			data.v2RestWantedAt = 0;
			_mgr.wake(phantom);
		}
	}

	/**
	 * Out of a fight: sits down when the last pick found only fights it may start once rested (or under the HP floor), its own heal first
	 * when that is quicker; stands at its rest line; sits for MP only when its skills need it.
	 */
	private void rest(Player phantom, PhantomData data, boolean attacked, long now)
	{
		final HotFightBook.Book book = HotFightBook.book(data.livingBotId);
		data.v2PricedAt = now; // out of a fight its heals are decided here
		final double line = HotFightRules.restLine((book != null) ? book.aggression() : 50);
		final boolean mpMatters = mpMatters(phantom, data.mage, book);
		final double hp = phantom.getCurrentHp() / Math.max(1, phantom.getMaxHp());
		final double mp = phantom.getCurrentMp() / Math.max(1, phantom.getMaxMp());
		// It stands at its rest line, and no lower than what the easiest fight a rest opens needs (FPC-714: it stood at 94% when that fight
		// needed 98%, then refused it and never sat again).
		final double standHp = Math.max(line, data.v2NeedHp);
		final double standMp = Math.max(Math.max(mpMatters ? line : 0, data.v2NeedMp), dry(phantom, data) ? (DRY_UNTIL_MP_PERCENT / 100) : 0); // FPC-766
		if (data.resting)
		{
			if (attacked || ((hp >= Math.min(1, standHp)) && (mp >= Math.min(1, standMp))))
			{
				data.v2NeedHp = 0;
				data.v2NeedMp = 0;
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
		final boolean wanted = ((now - data.v2RestWantedAt) < REST_WANT_MS) || (data.restWalkUntil != 0);
		final boolean lowHp = (hp < standHp) && (wanted || (hp < HP_FLOOR));
		final boolean lowMp = (mpMatters && (mp < MP_SIT_SHARE)) || (wanted && (mp < data.v2NeedMp)) || dry(phantom, data); // FPC-766: a dry caster sits for MP
		if (!lowHp && !lowMp)
		{
			stopRestWalk(phantom, data);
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
		if (_mgr.walkToRestPoint(phantom, data, now))
		{
			return; // to its spot's rest point first, as Classic does
		}
		if (_mgr.livingRestAway(phantom, data, now))
		{
			return; // FPC-791: not where an aggressive monster would reach it sitting
		}
		data.v2RestWantedAt = 0;
		_mgr.phantomHunterDriver().startRest(phantom);
		data.resting = true;
		HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.REST, (lowHp ? "HP " + Math.round(hp * 100) + "%" : "") + (lowHp && lowMp ? ", " : "") + (lowMp ? "MP " + Math.round(mp * 100) + "%" : "") + ", stands at " + Math.round(Math.min(1, standHp) * 100) + "%");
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
				HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.SEARCH, "nothing to fight for " + HotFightRules.settings().searchSeconds() + " s at its spot" + zoneWords(data));
				spot(data).v2EmptySearches++; // an empty or crowded spot: after a few in a row it moves on (FPC-730)
				leaveIfBad(phantom, data);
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
		if (found || !refused)
		{
			// A fight found, or nothing alive near (or only fights a rest opens): the run of refused scans is broken (FPC-714).
			if (found)
			{
				data.v2LastFightAt = now;
				data.v2NeedHp = 0;
				data.v2NeedMp = 0;
				spot(data).v2EmptySearches = 0;
			}
			spot(data).v2RefusedScans = 0;
			return;
		}
		if ((now - data.v2RefusedScanAt) < HotFightRules.REFUSED_SCAN_MS)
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
		// A new hunt is a new spot: its home is set again whenever it starts one (FPC-716: a new spot within 1500 of the old one kept its tally).
		if ((home != null) && ((data.v2Spot != home) || (data.v2Spot == null)))
		{
			data.v2Spot = home;
			data.v2SpotRuns = 0;
			data.v2RefusedScans = 0;
			data.v2EmptySearches = 0;
		}
		return data;
	}

	/** Leaves its spot for an hour when the tally says so (a solo hunter only: a party follows its leader). */
	private void leaveIfBad(Player phantom, PhantomData data)
	{
		final String why = HotFightRules.leaveSpot(data.v2SpotRuns, data.v2RefusedScans, data.v2EmptySearches);
		if ((why == null) || (_mgr.livingPartyLeader(phantom) != null))
		{
			return;
		}
		data.v2SpotRuns = 0;
		data.v2RefusedScans = 0;
		data.v2EmptySearches = 0;
		final String left = LivingPopulationManager.getInstance().leaveHotSpot(data.livingBotId, why);
		HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.LEAVE_SPOT, (left != null) ? (left + ": " + why + ", away for an hour") : ("stays (quest monsters, newbie grounds or a party): " + why));
	}
}
