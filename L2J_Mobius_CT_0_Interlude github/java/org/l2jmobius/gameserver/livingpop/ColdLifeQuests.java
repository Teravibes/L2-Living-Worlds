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

import static org.l2jmobius.gameserver.livingpop.ColdLife.*;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Zone;

/** The quest half of {@link ColdLife}: class changes, skills, class, side and pet quests, subclasses, the noblesse path and the newbie guide. Bodies moved unchanged; state stays in ColdLife. */
final class ColdLifeQuests
{
	private ColdLifeQuests()
	{
	}

	/**
	 * A bot with a class change to do (its quest under way, or its level due for the next one) is not asked to raid: the class
	 * change comes first.
	 * @param bot the bot
	 * @param life the shared context (class changes are off when it has no quest lengths)
	 * @return whether the bot still has its class change to finish
	 */
	public static boolean classChangePending(ColdBot bot, Context life)
	{
		return (life.classQuestMs() != null) && ((bot.getQuest() != null) || (!bot.isOnSub() && ClassPath.due(bot.getClassId(), bot.getLevel())));
	}

	/**
	 * A class change that falls due while the bot is on its way to a zone, resting or on a break ends that early: the bot
	 * does not wait for the next hunting tick to notice. Only when it can set out for the master (it can afford the way or run).
	 * @return whether the bot's trip was cut short and the step is handled
	 */
	static boolean cutShortForClassChange(ColdBot bot, String activity, TravelLeg leg, long now, Context context, List<DecisionLog.Event> events)
	{
		if ((context.classQuestMs() == null) || !(AFK.equals(activity) || RESTING.equals(activity) || TO_ZONE.equals(activity)))
		{
			return false;
		}
		progressClassQuest(bot, now, context, events);
		progressPetQuest(bot, context, events);
		progressSideQuest(bot, now, context, events);
		final ClassPath.Quest quest = bot.getQuest();
		if ((quest == null) || !quest.needsMaster())
		{
			return false;
		}
		final boolean onBreak = AFK.equals(activity);
		final Town town = onBreak ? context.catalog().town(bot.getTown()) : townFor(bot, context.catalog().zone(bot.getZone()), context.catalog());
		if ((town == null) || (classErrand(bot, town, context)[1] != null))
		{
			return false;
		}
		if (onBreak)
		{
			events.add(new DecisionLog.Event(null, "Its class change is due: ends its break early"));
			return visitClassMaster(bot, town, now, context, events);
		}
		// On the way to a zone, or resting in one: it stops where it is and hunts, which lets the planner send it to the master.
		events.add(new DecisionLog.Event(null, "Its class change is due: ends " + (TO_ZONE.equals(activity) ? ("its trip to " + bot.getZone()) : "its rest") + " early"));
		if (TO_ZONE.equals(activity))
		{
			moveTo(bot, leg.to());
		}
		bot.setLeg(null);
		bot.setActivity(HUNTING);
		return true;
	}

	/**
	 * Adena a bot keeps out of the shops for its class master: the fees of the whole gatekeeper route and the reserve floor.
	 * Nothing when the master is in this town, the gatekeepers are free for it, or it cannot cover the route anyway (it runs).
	 */
	static long classTripHold(ColdBot bot, Town town, Context context)
	{
		final ClassPath.Quest quest = bot.getQuest();
		if ((context.classQuestMs() == null) || (quest == null) || !quest.needsMaster() || freeTeleport(bot, context))
		{
			return 0L;
		}
		final String script = ClassPath.master(bot.getClassId(), quest.target());
		if ((script == null) || (town.master(script) != null))
		{
			return 0L;
		}
		final ZoneCatalog.Route route = context.catalog().masterRoute(script, town);
		if ((route == null) || (route.fee() <= 0L))
		{
			return 0L;
		}
		final long hold = route.fee() + context.supply().reserveFloor();
		return (hold <= bot.getAdena()) ? hold : 0L;
	}

	/**
	 * Moves the class-change quest along while hunting: a bot that reaches the level of its next class change sets out to
	 * take the quest, and one whose quest hunt is over heads back to hand it in.
	 */
	static void progressClassQuest(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		if (context.classQuestMs() == null)
		{
			return;
		}
		final ClassPath.Quest quest = bot.getQuest();
		if (quest == null)
		{
			// On its way to a pet quest NPC it finishes that stop first: a class change set now would be taken at that NPC's town.
			if (bot.isOnSub() || CLASS_MASTER.equals(bot.getActivity()) || !(ClassPath.due(bot.getClassId(), bot.getLevel()) || (!classChangeAtMaster && (ClassPath.tier(bot.getClassId()) == 1) && (bot.getLevel() >= EARLIEST_CLASS_QUEST)))) // a subclass takes no class change
			{
				return;
			}
			final int target = ClassPath.next(bot.getClassId(), bot.getId(), bot.getName());
			if ((target < 0) || (ClassPath.master(bot.getClassId(), target) == null) || !classQuestsOpen(bot.getClassId(), bot.getLevel(), target, context.quests()))
			{
				return;
			}
			bot.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, target, 0L));
			events.add(new DecisionLog.Event(null, "Reached level " + bot.getLevel() + ": time to become a " + ClassPath.name(target) + ". Needs the quest from a class master"));
		}
		else if (classChangeAtMaster && ((quest.stage() == ClassPath.Stage.HUNT) || (quest.stage() == ClassPath.Stage.RUN) || ((quest.stage() == ClassPath.Stage.TAKE) && !ClassPath.due(bot.getClassId(), bot.getLevel()))))
		{
			// Switched on while it was on its class quests: the quests end. With the level it goes to the master to change; below it, it waits for the level.
			bot.setQuestRun(null);
			if (ClassPath.due(bot.getClassId(), bot.getLevel()))
			{
				bot.setQuest(new ClassPath.Quest(ClassPath.Stage.RETURN, quest.target(), 0L));
				events.add(new DecisionLog.Event(null, "Class changes at the master are on: stops its quests for " + ClassPath.name(quest.target()) + " and goes to a class master"));
			}
			else
			{
				bot.setQuest(null);
				events.add(new DecisionLog.Event(null, "Class changes at the master are on: stops its quests for " + ClassPath.name(quest.target()) + " until level " + changeLevel(bot)));
			}
		}
		else if ((quest.stage() == ClassPath.Stage.HUNT) && (now >= quest.endAt()))
		{
			bot.setQuest(new ClassPath.Quest(ClassPath.Stage.RETURN, quest.target(), 0L));
			events.add(new DecisionLog.Event(null, "Finished the quest hunt for " + ClassPath.name(quest.target()) + ". Needs to hand it in to a class master"));
		}
		else if (quest.runs() && (questState(bot, context) != null) && !questState(bot, context).finished() && (context.quests().plan(questState(bot, context).quests().get(0)) == null) && (context.classQuestMs() != null))
		{
			// Its quest is no longer walked (set False in quests.ini): the change finishes on the flat quest timer instead.
			final long[] questMs = context.classQuestMs();
			final int off = questState(bot, context).quests().get(0);
			bot.setQuest(new ClassPath.Quest(ClassPath.Stage.HUNT, quest.target(), now + questMs[Math.max(0, Math.min(questMs.length - 1, ClassPath.tier(bot.getClassId())))]));
			bot.setQuestRun(null);
			events.add(new DecisionLog.Event(null, "The quest Q" + off + " for " + ClassPath.name(quest.target()) + " is no longer walked: finishes it on the flat quest timer"));
		}
		else if (quest.runs() && ((questState(bot, context) == null) || questState(bot, context).finished() || (ColdQuest.current(context.quests(), questState(bot, context)) == null)))
		{
			// Done with its quests, or a row whose quest place is lost: the class master is next.
			bot.setQuest(new ClassPath.Quest(ClassPath.Stage.RETURN, quest.target(), 0L));
			events.add(new DecisionLog.Event(null, "Finished the quests for " + ClassPath.name(quest.target()) + ". Needs to hand them in to a class master"));
		}
	}

	/**
	 * Quests in town: hands in what is ready and was given here (a quest paid per item also hands in what it has when the
	 * bot has outgrown it), gives up what it has outgrown, then takes the best quests this town offers up to its limit.
	 * Called on every town visit, before the shopping, so a reward of potions or shots means less to buy.
	 */
	static void townQuests(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final Quests quests = context.starterQuests();
		if ((quests == null) || (quests.book() == null) || (town == null))
		{
			return;
		}
		final QuestBook book = quests.book();
		final QuestBook.State state = bot.getQuests();
		for (int id : state.active().keySet())
		{
			final QuestBook.Quest quest = book.quest(id);
			if (quest == null)
			{
				state.drop(id);
				continue;
			}
			final int[] progress = state.progress(id);
			final boolean here = town.name().equals(book.town(id));
			final boolean ready = QuestBook.ready(quest, progress);
			final boolean outgrown = bot.getLevel() > quest.maxLevel();
			if (here && (ready || (outgrown && quest.paidPerItem() && (QuestBook.collected(progress) > 0))))
			{
				handInQuest(bot, town, quest, progress, context, events);
			}
			else if (outgrown && (!ready || (bot.getLevel() > (quest.maxLevel() + Zone.OUTGROWN_GAP))))
			{
				state.finish(quest, false, false);
				events.add(new DecisionLog.Event(null, "Gave up " + quest.name() + ": at level " + bot.getLevel() + " it has outgrown it"));
			}
		}
		if (state.count() >= quests.maxActive())
		{
			return;
		}
		for (QuestBook.Quest quest : book.offered(town.name(), bot.getLevel(), bot.getRace(), state, q -> questHuntable(bot, q, context), itemId -> (context.gear() != null) && (context.gear().items().piece(itemId) != null)))
		{
			if (state.count() >= quests.maxActive())
			{
				break;
			}
			state.take(quest);
			events.add(new DecisionLog.Event(null, "Took the quest " + quest.name() + " in " + town.name() + (quest.repeat() ? "" : " (done once)")));
		}
	}

	/**
	 * Rule 2 of the weapon rules for Miss Queen, the Adventurers' Guide, in the towns her script spawns her in: once per character she gives a
	 * bot of levels 6 to 25 a weapon exchange coupon for trainees before its first class change and one for travelers after it. It takes the
	 * strongest weapon of her list its class may use (a tie: a type its goal class's row lists, then the lower id) and puts it in its bag,
	 * worn or not (the Traveler weapon is its free failsafe); rule 1 then wears the strongest weapon it owns. A bot with a PK count may use
	 * none of her weapons: it does not take the coupon, and may come back.
	 */
	public static void couponWeapons(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final Quests quests = context.starterQuests();
		final GearShop shop = context.gear();
		if ((quests == null) || (quests.book() == null) || (shop == null) || (town == null) || !weaponRules(bot) || (fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel()) == LivingGear.HELD))
		{
			return;
		}
		final QuestBook book = quests.book();
		final QuestBook.State state = bot.getQuests();
		final int tier = ClassPath.tier(bot.getClassId());
		final int goal = ClassPath.gearClass(bot.getClassId(), bot.getId());
		for (QuestBook.Coupon coupon : book.coupons())
		{
			if (!coupon.towns().contains(town.name()) || state.hadCoupon(coupon.id()) || !coupon.gives(tier, bot.getLevel()))
			{
				continue;
			}
			final List<LivingGear.Piece> choices = new ArrayList<>();
			for (int itemId : coupon.weapons())
			{
				final LivingGear.Piece piece = shop.items().piece(itemId);
				if ((piece != null) && shop.wearable(itemId))
				{
					choices.add(piece);
				}
			}
			final LivingGear.Piece chosen = WeaponRules.couponPick(choices, bot.getClassId(), mageOf(bot), bot.getPkKills(), bot.getLevel(), goal);
			if (chosen == null)
			{
				continue;
			}
			state.takeCoupon(coupon.id());
			bot.getItems().takeIn(chosen.itemId(), 1L);
			events.add(new DecisionLog.Event(null, "Got the " + coupon.name() + " from Miss Queen in " + town.name() + " and took " + chosen.name() + " from the Adventurers' Guild"));
			wearSaved(bot, context, events);
		}
	}

	/** Hands a quest in: the reward goes into its purse, its supplies, its gear or its bag. */
	private static void handInQuest(ColdBot bot, Town town, QuestBook.Quest quest, int[] progress, Context context, List<DecisionLog.Event> events)
	{
		final QuestBook book = context.starterQuests().book();
		final QuestBook.HandIn handIn = book.handIn(quest, progress, LivingSupplies.isMystic(bot.getClassId()), bot.getQuests().newbie(), context.random());
		bot.getQuests().finish(quest, true, handIn.newbiePaid());
		final Map<Integer, Long> items = new TreeMap<>(handIn.items());
		final long adena = items.getOrDefault(DropYield.ADENA, 0L);
		items.remove(DropYield.ADENA);
		if (adena > 0L)
		{
			bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + adena));
			EconomyLedger.get().money(EconomyLedger.Flow.QUEST_REWARDS, bot, town.name(), adena);
		}
		final RewardItems sorted = sortReward(bot, items, context);
		final List<String> used = sorted.used();
		final List<Integer> pieces = sorted.pieces();
		final Map<Integer, Long> bag = sorted.bag();
		final Storage storage = context.storage();
		final String gift = ((adena > 0L) ? (DecisionLog.num(adena) + " adena") : "") + (used.isEmpty() ? "" : (((adena > 0L) ? ", " : "") + String.join(", ", used)));
		final String things = bag.isEmpty() && pieces.isEmpty() ? "" : ((gift.isEmpty() ? "" : " and ") + ((storage == null) ? (bag.size() + pieces.size()) + " items" : describe(merge(bag, pieces), storage)));
		events.add(new DecisionLog.Event(null, "Handed in " + quest.name() + " in " + town.name() + ": " + (gift.isEmpty() ? "" : gift) + things + ((handIn.exp() > 0L) ? (", " + DecisionLog.num(handIn.exp()) + " exp") : "")));
		takeReward(bot, sorted, context, events);
		addQuestExp(bot, handIn.exp(), context, events);
		if (handIn.sp() > 0L)
		{
			bot.setSp(Math.min(ColdEconomy.MAX_ADENA, bot.getSp() + handIn.sp()));
		}
	}

	/** Puts a reward's supplies on the bot (potions, Scrolls of Escape, shots it fires, its arrows) and sorts the rest into gear and bag items. */
	private static RewardItems sortReward(ColdBot bot, Map<Integer, Long> items, Context context)
	{
		final List<String> used = new ArrayList<>();
		final List<Integer> pieces = new ArrayList<>();
		final Map<Integer, Long> bag = new TreeMap<>();
		final GearShop shop = context.gear();
		final int soulshot = LivingSupplies.shotIdForGrade(bot.getClassId(), 0, false);
		for (Map.Entry<Integer, Long> entry : items.entrySet())
		{
			final int itemId = entry.getKey();
			final long count = entry.getValue();
			if (LivingSupplies.healOf(itemId) > 0.0)
			{
				bot.addPotions(itemId, count);
				used.add(DecisionLog.num(count) + " potions");
			}
			else if (itemId == LivingSupplies.SCROLL_OF_ESCAPE)
			{
				bot.setEscapes(bot.getEscapes() + count);
				used.add(DecisionLog.num(count) + " Scroll of Escape");
			}
			else if (noGradeShot(itemId) != 0)
			{
				// Newbie shots fire like the no grade ones: they join its stock while it fires no grade shots of that kind.
				final int kind = noGradeShot(itemId);
				final int current = (bot.getShotItem() == 0) ? soulshot : bot.getShotItem();
				if (current == kind)
				{
					bot.setShotItem(kind);
					bot.setSoulshots(bot.getSoulshots() + count);
					used.add(DecisionLog.num(count) + " shots");
				}
				else
				{
					bag.merge(itemId, count, Long::sum);
				}
			}
			else if ((bot.getArrowItem() == itemId) && (itemId != 0))
			{
				bot.setArrows(itemId, bot.getArrows() + count);
				used.add(DecisionLog.num(count) + " arrows");
			}
			else if ((shop != null) && (shop.items().piece(itemId) != null))
			{
				for (long i = 0; i < Math.min(count, 10L); i++)
				{
					pieces.add(itemId);
				}
			}
			else
			{
				bag.merge(itemId, count, Long::sum);
			}
		}
		return new RewardItems(used, pieces, bag);
	}

	/** Wears the reward's gear when it is better (the rest is loot it sells) and picks up its other items; with no item model (no storage) they go into its bag as they are. */
	static void takeReward(ColdBot bot, RewardItems sorted, Context context, List<DecisionLog.Event> events)
	{
		if (context.storage() == null)
		{
			merge(sorted.bag(), sorted.pieces()).forEach((itemId, count) -> bot.getItems().takeIn(itemId, count));
			return;
		}
		if (!sorted.pieces().isEmpty())
		{
			bot.setLoot(Math.min(ColdEconomy.MAX_ADENA, bot.getLoot() + findDrops(bot, sorted.pieces(), context, events)));
		}
		if (!sorted.bag().isEmpty())
		{
			pickUp(bot, sorted.bag(), context, events);
		}
	}

	/** Quest experience, with the levels it makes. */
	private static void addQuestExp(ColdBot bot, long exp, Context context, List<DecisionLog.Event> events)
	{
		if ((exp <= 0L) || (context.expToNext() == null))
		{
			return;
		}
		int level = bot.getLevel();
		long into = Math.max(0L, bot.getExpIntoLevel()) + exp;
		for (long need = context.expToNext().applyAsLong(level); (need > 0L) && (into >= need); need = context.expToNext().applyAsLong(level))
		{
			into -= need;
			level++;
		}
		if (level > bot.getLevel())
		{
			events.add(new DecisionLog.Event(null, "Reached level " + level + " from its quest reward"));
		}
		bot.setLevel(level);
		bot.setExpIntoLevel(into);
	}

	/**
	 * @return whether a bot can hunt for a quest now: one of the monsters its first open step needs lives in a zone it may
	 *         use at its level (its own race's newbie grounds while it is young, or a zone that fits it)
	 */
	static boolean questHuntable(ColdBot bot, QuestBook.Quest quest, Context context)
	{
		final int[] progress = bot.getQuests().active(quest.id()) ? bot.getQuests().progress(quest.id()) : new int[quest.steps().size()];
		final java.util.Set<Integer> targets = QuestBook.targets(quest, progress);
		for (Zone zone : context.catalog().zones())
		{
			if (zone.isStarter() ? (!zone.starterRace().equals(bot.getRace()) || (bot.getLevel() > zone.maxLevel())) : ((bot.getLevel() < (zone.questFirst() - 3)) || (bot.getLevel() > zone.questLastLevel())))
			{
				continue;
			}
			if (questMeets(zone, targets, context.starterQuests().book()))
			{
				return true;
			}
		}
		return false;
	}

	private static boolean questMeets(Zone zone, java.util.Set<Integer> targets, QuestBook book)
	{
		for (ZoneCatalog.Monster monster : zone.monsters())
		{
			if (targets.contains(monster.npcId()))
			{
				return true;
			}
		}
		for (int npcId : book.hunts(zone.name()).keySet())
		{
			if (targets.contains(npcId))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Moves a hunting bot's quests along by the kills of a stretch: each monster of its zone is killed as often as it spawns
	 * there, the quest monsters the quest tool added to the zone with them, and every kill of one its quests needs rolls
	 * the item. Called by the resolver for cold bots only; a hot bot's live kills move its quests through {@link #killQuests}.
	 * @param bot the bot
	 * @param kills the stretch's kills (its share, in a party)
	 * @param context the world
	 * @param events receives a quest that has everything it needs
	 */
	public static void huntQuests(ColdBot bot, double kills, Context context, List<DecisionLog.Event> events)
	{
		final Quests quests = context.starterQuests();
		if ((quests == null) || (quests.book() == null) || (kills <= 0.0) || (bot.getQuests().count() == 0))
		{
			return;
		}
		final Zone zone = context.catalog().zone(bot.getZone());
		if (zone == null)
		{
			return;
		}
		final QuestBook book = quests.book();
		progressBook(bot, book, questKills(zone, kills, book), context, events);
	}

	/**
	 * A live bot's kill of one monster: moves every starter quest of its that needs that monster along by that one kill (it rolls the item), as
	 * a cold stretch does. Under the bot's lock; a monster none of its quests needs changes nothing.
	 * @param bot the bot
	 * @param npcId the monster it killed
	 * @param context the world
	 * @param events receives a quest that has everything it needs
	 */
	public static void killQuests(ColdBot bot, int npcId, Context context, List<DecisionLog.Event> events)
	{
		final Quests quests = context.starterQuests();
		if ((quests == null) || (quests.book() == null) || (bot.getQuests().count() == 0))
		{
			return;
		}
		progressBook(bot, quests.book(), Map.of(npcId, 1.0), context, events);
	}

	private static void progressBook(ColdBot bot, QuestBook book, Map<Integer, Double> perMonster, Context context, List<DecisionLog.Event> events)
	{
		for (Map.Entry<Integer, int[]> entry : bot.getQuests().active().entrySet())
		{
			final QuestBook.Quest quest = book.quest(entry.getKey());
			if ((quest == null) || (bot.getLevel() > quest.maxLevel()))
			{
				continue;
			}
			final int[] progress = bot.getQuests().progress(quest.id());
			final boolean before = QuestBook.ready(quest, progress);
			if ((QuestBook.progress(quest, progress, perMonster, context.random()) > 0) && !before && QuestBook.ready(quest, progress))
			{
				final String town = book.town(quest.id());
				events.add(new DecisionLog.Event("quest-ready-" + quest.id(), "Has what it needs for " + quest.name() + ((town == null) ? "" : (": hands it in on its next visit to " + town))));
			}
		}
	}

	/** @return every monster id the starter quests hunt: the templates a live kill listens on */
	public static java.util.Set<Integer> bookMonsters(QuestBook book)
	{
		final java.util.Set<Integer> out = new java.util.TreeSet<>();
		if (book != null)
		{
			for (QuestBook.Quest quest : book.quests().values())
			{
				for (QuestBook.Step step : quest.steps())
				{
					for (QuestBook.Source source : step.sources())
					{
						out.add(source.npcId());
					}
				}
			}
		}
		return out;
	}

	/**
	 * @return whether a hunting bot has starter quests open and none of what they still need has a spawn in the world: a live character could
	 *         never kill it, so the quest hunt is played cold (the same stall the quest runner's {@link #onlyScriptSpawned} guards)
	 */
	static boolean starterHuntStalls(ColdBot bot, Context context)
	{
		final Quests quests = context.starterQuests();
		if ((quests == null) || (quests.book() == null) || (bot.getQuests().count() == 0))
		{
			return false;
		}
		final java.util.function.IntPredicate spawned = _spawned;
		boolean open = false;
		for (Map.Entry<Integer, int[]> entry : bot.getQuests().active().entrySet())
		{
			final QuestBook.Quest quest = quests.book().quest(entry.getKey());
			if ((quest == null) || (bot.getLevel() > quest.maxLevel()) || QuestBook.ready(quest, entry.getValue()))
			{
				continue;
			}
			open = true;
			if (QuestBook.targets(quest, entry.getValue()).stream().anyMatch(spawned::test))
			{
				return false;
			}
		}
		return open;
	}

	/** @return how many of each monster a stretch of kills in a zone met, its own monsters and the quest monsters added to it */
	static Map<Integer, Double> questKills(Zone zone, double kills, QuestBook book)
	{
		final Map<Integer, Integer> counts = new java.util.HashMap<>();
		for (ZoneCatalog.Monster monster : zone.monsters())
		{
			counts.merge(monster.npcId(), monster.count(), Integer::sum);
		}
		book.hunts(zone.name()).forEach((npcId, count) -> counts.merge(npcId, count, Integer::sum));
		long total = 0L;
		for (int count : counts.values())
		{
			total += count;
		}
		final Map<Integer, Double> out = new java.util.HashMap<>();
		if (total <= 0L)
		{
			return out;
		}
		for (Map.Entry<Integer, Integer> entry : counts.entrySet())
		{
			out.put(entry.getKey(), (kills * entry.getValue()) / total);
		}
		return out;
	}

	/** @return whether a zone holds a monster one of the bot's quests needs now */
	static boolean questZone(ColdBot bot, Zone zone, Context context)
	{
		final Quests quests = context.starterQuests();
		if ((quests == null) || (quests.book() == null) || (bot.getQuests().count() == 0))
		{
			return false;
		}
		for (Map.Entry<Integer, int[]> entry : bot.getQuests().active().entrySet())
		{
			final QuestBook.Quest quest = quests.book().quest(entry.getKey());
			if ((quest != null) && !QuestBook.ready(quest, entry.getValue()) && questMeets(zone, QuestBook.targets(quest, entry.getValue()), quests.book()))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Why this bot needs a class master, for the planner, and what stops it going.
	 * @return the reason (null when it has no business with one) and the blocker (null when it can go)
	 */
	static String[] classErrand(ColdBot bot, Town town, Context context)
	{
		final ClassPath.Quest quest = bot.getQuest();
		final ColdQuest.Task step = questVisit(bot, context);
		if (step != null)
		{
			return new String[]
			{
				"see " + step.npcName() + " for the " + questKind(bot) + " " + ColdQuest.name(context.quests(), questState(bot, context)),
				questBlocker(step, bot, town, context)
			};
		}
		if ((context.classQuestMs() == null) || (quest == null) || !quest.needsMaster())
		{
			return new String[2];
		}
		final String name = ClassPath.name(quest.target());
		final String reason = (quest.stage() == ClassPath.Stage.TAKE) ? ("take the class change quest for " + name) : ("hand in its quest and become a " + name);
		return new String[]
		{
			reason,
			changeWaits(bot, quest) ? ("changes class at level " + changeLevel(bot)) : (bot.getAdena() < classChangeFee(bot)) ? ("saving " + classChangeFee(bot) + " adena for the class master's fee") : masterBlocker(ClassPath.master(bot.getClassId(), quest.target()), "class master", bot, town, context)
		};
	}

	/**
	 * Why this bot wants to see its trainer, for the planner, and what stops it going: a batch of skills it can pay for.
	 * @return the reason (null when too few skills wait) and the blocker (null when it can go)
	 */
	static String[] skillErrand(ColdBot bot, Town town, Context context)
	{
		if (windowLearns(bot))
		{
			return new String[2]; // it learns where it stands: no trip for skills
		}
		final SkillPlanner.Lesson lesson = previewLesson(bot, trainingBudget(bot, purse(bot, context), context), context);
		if ((lesson == null) || (lesson.learned().size() < SKILL_TRIP_MIN) || !skillTripDue(bot, lesson))
		{
			return new String[2];
		}
		final String reason = "learn " + lesson.learned().size() + " skill levels at its trainer (" + DecisionLog.num(lesson.sp()) + " SP" + ((lesson.books() > 0) ? (", " + lesson.books() + ((lesson.books() == 1) ? " spellbook" : " spellbooks") + " for " + DecisionLog.num(lesson.adena()) + " adena") : "") + ")";
		return new String[]
		{
			reason,
			((town != null) && (town.trainer(bot.getClassId()) != null)) ? null : masterBlocker(ClassPath.trainer(bot.getClassId()), "trainer", bot, town, context)
		};
	}

	/**
	 * FPC-628: whether skills waiting are worth a trip to the trainer of their own. At high XP rates a bot gained a level
	 * every 10 to 20 minutes and went to its trainer after each one (36% of all town trips in a x100 run). Now a trip of
	 * its own waits until a big batch waits or the oldest skill has waited a few levels; smaller batches are learned on the
	 * next town visit for anything else (visitTrainer runs after every visit's errands).
	 * @return whether the waiting lesson is big enough, or old enough, for a trip of its own
	 */
	static boolean skillTripDue(ColdBot bot, SkillPlanner.Lesson lesson)
	{
		if (lesson.learned().size() >= SKILL_TRIP_BIG)
		{
			return true;
		}
		int oldest = Integer.MAX_VALUE;
		for (SkillPlanner.Entry entry : lesson.learned())
		{
			oldest = Math.min(oldest, entry.minLevel());
		}
		return (oldest != Integer.MAX_VALUE) && ((bot.getLevel() - oldest) >= SKILL_TRIP_LAG);
	}

	/** @return whether the bot has done its class quests (FPC-532: taken early) but is below the level the class change itself needs */
	static boolean changeWaits(ColdBot bot, ClassPath.Quest quest)
	{
		return (quest != null) && (quest.stage() == ClassPath.Stage.RETURN) && !ClassPath.due(bot.getClassId(), bot.getLevel());
	}

	/** @return the level the bot's next class change needs */
	private static int changeLevel(ColdBot bot)
	{
		final int tier = ClassPath.tier(bot.getClassId());
		return ((tier >= 0) && (tier < ClassPath.CHANGE_LEVELS.length)) ? ClassPath.CHANGE_LEVELS[tier] : 0;
	}

	/** @return whether a bot too poor for the gatekeepers runs to this master: its class change is worth the walk, a few skills are not */
	private static boolean mayRun(String what)
	{
		return "class master".equals(what);
	}

	/**
	 * Works out the whole trip to a master before the bot sets out.
	 * @return why the bot cannot reach this master from its town, or null when it can: by gatekeeper (free, or the fees of
	 *         every hop and the reserve floor are in its purse) or, failing that, on foot to a master on its land
	 */
	private static String masterBlocker(String script, String what, ColdBot bot, Town town, Context context)
	{
		if (town == null)
		{
			return "no " + what + " it can reach";
		}
		return routeBlocker(context.catalog().masterRoute(script, town), mayRun(what) && (context.catalog().walkableMasterTown(script, town) != null), what, bot, town, context);
	}

	/** @return why the bot cannot make a trip by this gatekeeper route (or on foot when {@code canRun}), or null when it can */
	private static String routeBlocker(ZoneCatalog.Route route, boolean canRun, String what, ColdBot bot, Town town, Context context)
	{
		if ((route != null) && (route.last() == town))
		{
			return null;
		}
		// A bot the gatekeepers teleport for free needs no money for the way. Otherwise the fees of the whole route leave at
		// least the reserve floor, the money it leaves the master's town with for the way back out.
		if ((route != null) && (freeTeleport(bot, context) || ((route.fee() + context.supply().reserveFloor()) <= purse(bot, context))))
		{
			return null;
		}
		if (canRun)
		{
			return null; // too poor for the gatekeepers: it can still run there
		}
		return (route == null) ? ("no " + what + " it can reach") : ("cannot afford the gatekeepers (" + DecisionLog.num(route.fee()) + " adena to " + route.last().name() + ") and cannot walk there");
	}

	/** @return what a trainer visit would teach it now, on a copy of its skills, or null when skills are not tracked */
	static SkillPlanner.Lesson previewLesson(ColdBot bot, long budget, Context context)
	{
		if ((context.skills() == null) || (bot.getSkills() == null))
		{
			return null;
		}
		return SkillPlanner.learn(context.skills().tree(bot.getClassId()), SkillPlanner.decode(bot.getSkills()), bot.getLevel(), trainableSp(bot), budget);
	}

	/** @return the SP it may spend at its trainer: a living clan leader keeps what its clan's next level takes (FPC-439) */
	private static long trainableSp(ColdBot bot)
	{
		return Math.max(0L, bot.getSp() - ClanHooks.leaderSpToKeep(bot));
	}

	/**
	 * A row from before skills were tracked starts with every skill its level allows, as the character it was given, so
	 * nothing is taken away; from then on it learns at the trainer.
	 */
	static void trackSkills(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		if ((context.skills() == null) || (bot.getSkills() != null))
		{
			return;
		}
		final Map<Integer, Integer> known = new TreeMap<>();
		SkillPlanner.grantAll(context.skills().tree(bot.getClassId()), known, bot.getLevel());
		bot.setSkills(SkillPlanner.encode(known));
		if (bot.getLevel() > 1)
		{
			events.add(new DecisionLog.Event(null, "Starts learning at the trainer, knowing the " + known.size() + " skills of a level " + bot.getLevel() + " " + ClassPath.name(bot.getClassId())));
		}
	}

	/** At its trainer (or, with the skill window option, where it stands, town null): learns every skill it can pay for in SP and spellbooks, keeping its adena reserve. */
	static void learnSkills(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		if (((town == null) && !windowLearns(bot)) || (context.skills() == null) || (bot.getSkills() == null))
		{
			return;
		}
		final Map<Integer, Integer> known = SkillPlanner.decode(bot.getSkills());
		final SkillPlanner.Lesson lesson = SkillPlanner.learn(context.skills().tree(bot.getClassId()), known, bot.getLevel(), trainableSp(bot), trainingBudget(bot, bot.getAdena(), context));
		if (!lesson.any())
		{
			return;
		}
		bot.setSp(Math.max(0L, bot.getSp() - lesson.sp()));
		bot.setAdena(Math.max(0L, bot.getAdena() - lesson.adena()));
		EconomyLedger.get().money(EconomyLedger.Flow.SKILLS, bot, null, lesson.adena());
		bot.setSkills(SkillPlanner.encode(known));
		final StringBuilder text = new StringBuilder("Learned ").append(lesson.learned().size()).append(" skill levels ").append((town == null) ? "from its skill window" : ("from its trainer in " + town.name())).append(" for ").append(DecisionLog.num(lesson.sp())).append(" SP");
		if (lesson.books() > 0)
		{
			text.append(", buying ").append(lesson.books()).append((lesson.books() == 1) ? " spellbook" : " spellbooks").append(" for ").append(DecisionLog.num(lesson.adena())).append(" adena");
		}
		if (lesson.shortSp() > 0)
		{
			text.append(". ").append(lesson.shortSp()).append(" more wait for SP");
		}
		if (lesson.shortAdena() > 0)
		{
			text.append((lesson.shortSp() > 0) ? ", " : ". ").append(lesson.shortAdena()).append(" wait for spellbook money");
		}
		events.add(new DecisionLog.Event(null, text.toString()));
	}

	/**
	 * After its errands, a bot with business at a class master walks to one in this town, or pays the gatekeeper to the
	 * nearest town that has one and runs its errands there.
	 * @return whether it set off
	 */
	static boolean visitClassMaster(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		final ColdQuest.Task step = questVisit(bot, context);
		if (step != null)
		{
			if (waitsForFateWeapon(bot, town, context, events))
			{
				return false; // no trip to Reorin without the weapon: it hunts, its crafter order is posted (wishFor) and picked up (takeFateWeapon)
			}
			return (questCost(bot, context) <= bot.getAdena()) && visitQuestNpc(bot, town, step, now, context, events); // it waits until it can pay what the NPC is handed
		}
		final ClassPath.Quest quest = bot.getQuest();
		if ((context.classQuestMs() == null) || (quest == null) || !quest.needsMaster() || changeWaits(bot, quest))
		{
			return false;
		}
		return visitMaster(bot, town, ClassPath.master(bot.getClassId(), quest.target()), CLASS_MASTER, "class master", now, context, events);
	}

	/**
	 * After its errands, a bot with skills waiting walks to its trainer in this town; for a batch worth a trip of its own
	 * it also pays the gatekeeper to the nearest town that has one.
	 * @return whether it set off
	 */
	static boolean visitTrainer(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		if ((town == null) || windowLearns(bot))
		{
			return false;
		}
		final SkillPlanner.Lesson lesson = previewLesson(bot, trainingBudget(bot, bot.getAdena(), context), context);
		if ((lesson == null) || !lesson.any())
		{
			return false;
		}
		// A guild master in this town that teaches its class (every village has them for its races): it learns here.
		final Point local = town.trainer(bot.getClassId());
		if (local != null)
		{
			walkToMaster(bot, local, TRAINER, now, context);
			return true;
		}
		final String trainer = ClassPath.trainer(bot.getClassId());
		if ((town.master(trainer) == null) && ((lesson.learned().size() < SKILL_TRIP_MIN) || !skillTripDue(bot, lesson)))
		{
			return false; // a skill or two can wait for a visit to a town with its trainer
		}
		return visitMaster(bot, town, trainer, TRAINER, "trainer", now, context, events);
	}

	/** Sets the bot walking to a master or trainer in its town, as {@code activity}, with the stop there. */
	private static void walkToMaster(ColdBot bot, Point master, String activity, long now, Context context)
	{
		final Point from = point(bot);
		final long walk = TravelLeg.walk(from, master, 0L, context.travel().moveSpeed()).durationMs();
		bot.setActivity(activity);
		bot.setLeg(new TravelLeg(from, master, now, now + walk + context.travel().errandStopMs()));
	}

	/**
	 * Walks to a class master in this town (as {@code activity}), or pays the gatekeeper to the nearest town that has one
	 * and runs its errands there first.
	 * @return whether it set off
	 */
	private static boolean visitMaster(ColdBot bot, Town town, String script, String activity, String what, long now, Context context, List<DecisionLog.Event> events)
	{
		final Point master = town.master(script);
		if (master != null)
		{
			walkToMaster(bot, master, activity, now, context);
			return true;
		}
		// The whole trip is worked out first: what every hop costs, whether the purse covers it, and if not whether it can run.
		final ZoneCatalog.Route route = context.catalog().masterRoute(script, town);
		if (gatekeeperHop(bot, town, route, what, now, context, events))
		{
			return true;
		}
		final Town walkTo = mayRun(what) ? context.catalog().walkableMasterTown(script, town) : null;
		if ((walkTo != null) && (walkTo != town))
		{
			// Too poor for the way (or no gatekeeper goes there): it runs, as a player with no money would.
			final Point from = point(bot);
			final TravelLeg walk = TravelLeg.walk(from, shopsOf(walkTo), now, travelSpeed(bot, context.travel().moveSpeed()));
			bot.setTown(walkTo.name());
			bot.setActivity(WALKING_TO_TOWN);
			bot.setLeg(walk);
			events.add(new DecisionLog.Event(null, ((route == null) ? ("No gatekeeper reaches a " + what) : ("Cannot afford the gatekeepers (" + DecisionLog.num(route.fee()) + " adena)")) + ", so runs to the " + what + " in " + walkTo.name() + " (about " + minutes(walk.durationMs()) + ")"));
			return true;
		}
		events.add(new DecisionLog.Event((route == null) ? ("nomaster-" + script) : ("masterfee-" + route.last().name()), (route == null) ? ("No " + what + " it can reach from " + town.name()) : ("Cannot afford the gatekeepers to the " + what + " in " + route.last().name() + " yet")));
		return false;
	}

	/**
	 * @return where the bot is in the quests it walks: its class quests while it changes class, else its pet quest (paused while a class change is due), or
	 *         null when it is not on the quest runner
	 */
	static ColdQuest.State questState(ColdBot bot, Context context)
	{
		return questState(bot, context.quests());
	}

	/** @return questState(bot, context) for the tables alone */
	public static ColdQuest.State questState(ColdBot bot, ColdQuest.Data quests)
	{
		final ClassPath.Quest quest = bot.getQuest();
		if ((quests == null) || ((quest != null) && !quest.runs()))
		{
			return null;
		}
		return (quest != null) ? ColdQuest.State.decode(bot.getQuestRun()) : petInProgress(bot) ? ColdQuest.State.decode(bot.getPetRun()) : ColdQuest.State.decode(bot.getSideRun()); // class change first, then its pet, then a side quest
	}

	/** @return what the quest the bot walks is for, in the decision log */
	private static String questKind(ColdBot bot)
	{
		return (bot.getQuest() != null) ? "class change quest" : petInProgress(bot) ? "pet quest" : "quest";
	}

	/** @return whether the bot is on its pet quest (taken and not done) */
	static boolean petInProgress(ColdBot bot)
	{
		return (bot.getPetRun() != null) && !PET_DONE.equals(bot.getPetRun());
	}

	/** @return whether something more valuable than levelling its subclass wants its main class now: its clan's siege (a raid takes it on its own, RaidDirector) */
	private static boolean mainWanted(ColdBot bot)
	{
		return (bot.getClanId() != 0) && _siegeSoon.test((int) bot.getClanId());
	}

	/**
	 * What the gear its subclass lacks costs: the C grade pieces (and D bridges) the gear milestone fills from the town's shops at the subclass's level
	 * ({@link LivingGear#fillGaps}), so a bot never takes or plays a subclass it would level weaponless.
	 * @param subClass the subclass
	 * @param level its level
	 * @param gear what it wears (LivingGear text), null or empty for nothing
	 * @return the adena, 0 without gear kept per slot, {@link Long#MAX_VALUE} when no shop in the town sells it a weapon
	 */
	static long subGearCost(ColdBot bot, int subClass, int level, String gear, Context context)
	{
		final GearShop shop = context.gear();
		final Town town = context.catalog().town(bot.getTown());
		if ((shop == null) || (town == null) || (bot.getGear() == null))
		{
			return 0L;
		}
		final Map<LivingGear.Slot, Integer> worn = ((gear == null) || gear.isEmpty()) ? new EnumMap<>(LivingGear.Slot.class) : LivingGear.decode(gear);
		final Map<LivingGear.Slot, Integer> filled = (worn == null) ? new EnumMap<>(LivingGear.Slot.class) : worn;
		long cost = 0L;
		// The weapon is the weapon rules' (not a gap to fill): the cheapest weapon its subclass may wear at its level is what an unarmed bot needs at least.
		for (LivingGear.Change change : LivingGear.fillGaps(filled, fitOf(shop, subClass, bot.getId(), level), level, Long.MAX_VALUE, offersIn(shop, town, bot.getId()), shop.items(), java.util.EnumSet.of(LivingGear.Slot.WEAPON)))
		{
			cost += change.price();
		}
		if (filled.containsKey(LivingGear.Slot.WEAPON))
		{
			return cost;
		}
		long cheapest = Long.MAX_VALUE;
		for (LivingGear.Offer offer : weapons(offersIn(shop, town, bot.getId()), true))
		{
			if (offer.shop() && (offer.price() > 0L) && (offer.price() < cheapest) && WeaponRules.wearable(subClass, LivingSupplies.isMystic(subClass), bot.getPkKills(), level, offer.piece()))
			{
				cheapest = offer.price();
			}
		}
		return (cheapest == Long.MAX_VALUE) ? Long.MAX_VALUE : cost + cheapest;
	}

	/**
	 * @return whether its subclass has a weapon to go back to (its own, or one it can buy now): the gear it bought for its subclass is kept with it, so
	 *         only a weapon lost meanwhile (a shadow weapon worn out) holds it on its main class
	 */
	private static boolean subArmed(ColdBot bot, ColdBot.ClassRecord sub, Context context)
	{
		final Map<LivingGear.Slot, Integer> worn = (sub.gear() == null) ? null : LivingGear.decode(sub.gear());
		return ((worn != null) && worn.containsKey(LivingGear.Slot.WEAPON)) || subGearAffordable(bot, sub.classId(), sub.level(), sub.gear(), context);
	}

	/** @return whether it can buy the gear its subclass lacks (see {@link #subGearCost}) */
	private static boolean subGearAffordable(ColdBot bot, int subClass, int level, String gear, Context context)
	{
		final long cost = subGearCost(bot, subClass, level, gear, context);
		return (cost == 0L) || ((cost != Long.MAX_VALUE) && (cost <= upgradeBudget(bot, bot.getAdena(), context)));
	}

	/**
	 * @return whether a bot on its subclass may be taken to a raid on its main class instead (RaidDirector): not a noble (it plays its main class
	 *         anyway), not live, and with no piece being made for it (it fetches that first)
	 */
	public static boolean mayRaidOnMain(ColdBot bot, Context context)
	{
		return bot.isOnSub() && !bot.isNoble() && !bot.isHotLock() && noGearOrder(bot, context);
	}

	/**
	 * A bot on its subclass was taken to a raid on its main class (RaidDirector switched its row): the switch's bookkeeping. It goes back to its subclass
	 * at its first town visit after the raid.<br>
	 * shortcut: it switches where it is, not at a village master (the raid gathers it in town); walk it to one when raids gather at a spot in town.
	 */
	public static void onMainForRaid(ColdBot bot, long now, Context context)
	{
		afterSwitch(bot, now, context);
	}

	/** @return whether the bot has no gear order a crafter took: a piece being made for one class is fetched before it plays the other (a mere wish is dropped at the switch) */
	private static boolean noGearOrder(ColdBot bot, Context context)
	{
		final GearOrders.Order order = (context.workshop() == null) ? null : context.workshop().gearOrder(bot.getId());
		return (order == null) || (order.state() == GearOrders.State.WISH);
	}

	/**
	 * Switches the bot's class (not while a crafter makes or holds a piece it ordered: it fetches that first), notes when, reads its gear tier from what the class wears (a row saved before the tier was kept per class), leaves its
	 * party (made for the other class's level) and forgets the other class's hunting rates.
	 */
	private static boolean switchClass(ColdBot bot, long now, Context context)
	{
		if (!noGearOrder(bot, context))
		{
			return false;
		}
		if (bot.isHotLock() && !VILLAGE_MASTER.equals(bot.getActivity()))
		{
			// A live bot changes class in front of a village master, as players do, never in the street (as the class change, FPC-387).
			final Town town = context.catalog().town(bot.getTown());
			Point master = null;
			if (town != null)
			{
				for (Point at : town.masters().values())
				{
					if ((master == null) || (TravelLeg.walk(point(bot), at, 0L, 1.0).durationMs() < TravelLeg.walk(point(bot), master, 0L, 1.0).durationMs()))
					{
						master = at;
					}
				}
			}
			if (master != null)
			{
				walkToMaster(bot, master, VILLAGE_MASTER, now, context);
				return false; // switched once there (advance)
			}
		}
		if (!bot.switchClass())
		{
			return false;
		}
		afterSwitch(bot, now, context);
		return true;
	}

	private static void afterSwitch(ColdBot bot, long now, Context context)
	{
		bot.setClassSince(now);
		if (context.workshop() != null)
		{
			context.workshop().gearClear(bot.getId()); // a wish for the other class's piece (an order a crafter took is never left behind: noGearOrder)
		}
		if ((context.gear() != null) && (bot.getGear() != null))
		{
			setGear(bot, gearOf(bot), context.gear());
		}
		bot.setParty(0L, 0L);
		bot.setKillRate(0.0);
		bot.setSoloKillRate(0.0);
		bot.setShotsPerKill(0.0);
		bot.setPotionRate(0.0);
	}

	/**
	 * @return whether the bot's way on its subclass is closed: the path is switched off, the server allows no subclass, or the next Possessor quest is not
	 *         walked (off in quests.ini) or waits on a raid boss it cannot be sent against; a bot then goes back to (or stays on) its main class
	 */
	private static boolean subPathClosed(ColdBot bot, Context context)
	{
		if (!_noblessePath || !_subclassesAllowed || (context.quests() == null))
		{
			return true;
		}
		final boolean raidsUnread = _raidBosses.on() && _raidBosses.levels().isEmpty(); // a start: the raid director has not read its bosses yet, so raids wait
		for (int[] step : POSSESSOR) // every quest still ahead, so a raid stop no party goes for closes the way before the bot spends on it
		{
			if (!bot.questDone(step[0]))
			{
				final ColdQuest.Plan plan = context.quests().plan(step[0]);
				if ((plan == null) || (!raidsUnread && !raidsReachable(plan, Math.max(step[1], bot.isOnSub() ? bot.getLevel() : bot.getSubLevel()))))
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * The noblesse path, as players walked it (a bot with nothing else under way, in town). On its main class from level 75:
	 * Fate's Whisper (Q234), the Pure Silver from Q373's urn, Mimir's Elixir (Q235) (all three skipped when the server adds
	 * subclasses without quests), then Q373's Lunargent and Hellfire Oil for later; then it takes a subclass (Subclasses.pick)
	 * and plays it. On the subclass, each Possessor quest once the subclass reaches its level (Q241 at 50, Q242 at 60, Q246 at
	 * 65, Q247 at 75); the last makes it a noble. A noble goes back to its main class and stays there.
	 * @return whether it did something (took a quest or switched class): no side quest is drawn then
	 */
	public static boolean noblessePath(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		return noblessePath(bot, now, context, events, true);
	}

	/**
	 * @param inTown whether it is in town (its class changes there only, at the village master: never in the middle of a trip to a zone of its other level)
	 */
	public static boolean noblessePath(ColdBot bot, long now, Context context, List<DecisionLog.Event> events, boolean inTown)
	{
		if (bot.isHotLock() && _classLocked.test(bot.getId()))
		{
			return false; // a real player's character the autopilot drives: no subclass, no class switch
		}
		if (bot.isOnSub() && !bot.isNoble() && subPathClosed(bot, context))
		{
			// The way to noblesse is closed (switched off, a quest taken out, a boss no party goes for): back to its main class, so it is not left on its
			// subclass (and cold) for good.
			if (inTown && switchClass(bot, now, context))
			{
				events.add(new DecisionLog.Event(null, "Goes back to its main class " + ClassPath.name(bot.getClassId()) + ": the way to noblesse on its subclass is closed"));
				return true;
			}
			return false;
		}
		if (bot.isNoble())
		{
			if (inTown && bot.isOnSub() && switchClass(bot, now, context))
			{
				events.add(new DecisionLog.Event(null, "Goes back to its main class " + ClassPath.name(bot.getClassId()) + " now that it is a noble"));
				return true;
			}
			return false;
		}
		if (!_noblessePath)
		{
			return false;
		}
		if (bot.getSubClass() == 0)
		{
			if (!_subclassesAllowed || (bot.getLevel() < Subclasses.MAIN_LEVEL) || (Subclasses.second(bot.getClassId()) < 0) || isCrafter(bot.getClassId()) || subPathClosed(bot, context))
			{
				return false; // (no quests toward a subclass the server does not allow, nor one whose way is closed; a crafter stays a crafter)
			}
			if (!_subclassWithoutQuests)
			{
				if (!bot.questDone(Q_FATE))
				{
					return startPathQuest(bot, Q_FATE, context, events);
				}
				if (!bot.questDone(Q_MIMIR))
				{
					return startPathQuest(bot, held(bot, PURE_SILVER, 1) ? Q_MIMIR : Q_PURE_SILVER, context, events);
				}
			}
			if (!(held(bot, LUNARGENT, 5) && held(bot, HELLFIRE_OIL, 1)) && !bot.questDone(POSSESSOR[0][0]))
			{
				return startPathQuest(bot, Q_REAGENTS, context, events); // on the main class, where the reagent grounds suit it
			}
			if (!inTown || subPathClosed(bot, context))
			{
				return false;
			}
			final int sub = Subclasses.pick(bot.getClassId(), bot.getRace(), LivingSupplies.isMystic(bot.getClassId()), Subclasses.healer(ClassPath.gearClass(bot.getClassId(), bot.getId())), bot.getId());
			if ((sub <= 0) || !subGearAffordable(bot, sub, Subclasses.startLevel(), null, context))
			{
				return false; // it farms on its main class until it can buy its subclass's C grade gear: it never levels a class weaponless
			}
			if (!bot.addSubClass(sub))
			{
				return false;
			}
			bot.setClassSince(now);
			events.add(new DecisionLog.Event(null, "Takes the subclass " + ClassPath.name(sub) + " at the village master and plays it from level " + Subclasses.startLevel()));
			return true;
		}
		if (!bot.isOnSub())
		{
			// Back on its main class (for a raid, a siege, or after a restart): it levels its subclass again once nothing more valuable wants its main class.
			final ColdBot.ClassRecord other = bot.otherClass();
			if (inTown && !mainWanted(bot) && !subPathClosed(bot, context) && (other != null) && subArmed(bot, other, context) && switchClass(bot, now, context))
			{
				events.add(new DecisionLog.Event(null, "Switches to its subclass " + ClassPath.name(bot.getClassId()) + " to level it toward noblesse: nothing needs its main class now"));
				return true;
			}
			return false;
		}
		if (mainWanted(bot))
		{
			// Its clan's siege needs it on its main class: no new Possessor quest, it switches at its next town visit and comes back after.
			if (inTown && switchClass(bot, now, context))
			{
				events.add(new DecisionLog.Event(null, "Switches to its main class " + ClassPath.name(bot.getClassId()) + " for its clan's siege, then back to its subclass"));
				return true;
			}
			return false;
		}
		for (int[] step : POSSESSOR)
		{
			if (bot.questDone(step[0]))
			{
				continue;
			}
			if (bot.getLevel() < step[1])
			{
				return false; // it levels its subclass first
			}
			if ((step[0] == POSSESSOR[0][0]) && !(held(bot, LUNARGENT, 5) && held(bot, HELLFIRE_OIL, 1)))
			{
				return startPathQuest(bot, Q_REAGENTS, context, events);
			}
			return startPathQuest(bot, step[0], context, events);
		}
		return false;
	}

	/** @return the items the noblesse path keeps for a quest still ahead (item id to how many) */
	static Map<Integer, Long> pathItems(ColdBot bot)
	{
		if (!_noblessePath || bot.isNoble())
		{
			return Map.of();
		}
		final Map<Integer, Long> items = new HashMap<>();
		if (!bot.questDone(Q_MIMIR))
		{
			items.put(PURE_SILVER, 1L);
			items.put(STAR_OF_DESTINY, 1L);
		}
		if (!bot.questDone(POSSESSOR[0][0]))
		{
			items.put(LUNARGENT, 5L);
			items.put(HELLFIRE_OIL, 1L);
		}
		return items;
	}

	/** @return whether the bot holds that many of an item */
	static boolean held(ColdBot bot, int itemId, long count)
	{
		return bot.getItems().held().getOrDefault(itemId, 0L) >= count;
	}

	/** Starts a quest of the noblesse path when it is walked, the bot can pay for it and reach its raids. @return whether it did */
	private static boolean startPathQuest(ColdBot bot, int quest, Context context, List<DecisionLog.Event> events)
	{
		final ColdQuest.Plan plan = context.quests().plan(quest);
		final long sink = ((quest == Q_FATE) && _fateWeaponSink) ? FATE_WEAPON_PRICE : 0L; // Q234WeaponSink: the weapon's price at the last stop
		if ((plan == null) || ((context.quests().totalCost(quest) + sink) > bot.getAdena()) || !raidsReachable(plan, bot.getLevel()))
		{
			return false; // it hunts and comes back to it
		}
		final ColdQuest.State state = new ColdQuest.State(List.of(quest), 0, new HashMap<>());
		bot.setSideRun(state.encode());
		events.add(new DecisionLog.Event(null, "Takes the quest " + ColdQuest.name(context.quests(), state) + " on its way to noblesse"));
		return true;
	}

	/** @return whether this is Q234's last stop, the one that takes the B-grade weapon */
	static boolean fateWeaponStep(ColdQuest.State state, ColdQuest.Task step)
	{
		return (state != null) && !state.quests().isEmpty() && (state.quests().get(0) == 234) && (step != null) && step.takes().containsKey(FATE_WEAPONS.get(0));
	}

	/** @return a weapon of Q234's list in its bag or warehouse, 0 for none */
	public static int heldFateWeapon(ColdBot bot)
	{
		final Map<Integer, Long> held = bot.getItems().held();
		for (int weapon : FATE_WEAPONS)
		{
			if (held.getOrDefault(weapon, 0L) > 0L)
			{
				return weapon;
			}
		}
		return 0;
	}

	/** @return whether the bot stands at Q234's last stop without a weapon of the list (it orders one from a crafter) */
	static boolean needsFateWeapon(ColdBot bot, Context context)
	{
		final ColdQuest.State state = (context.quests() == null) ? null : questState(bot, context);
		return !_fateWeaponSink && (state != null) && !state.finished() && fateWeaponStep(state, ColdQuest.current(context.quests(), state)) && (heldFateWeapon(bot) == 0);
	}

	/**
	 * Before it walks to Q234's last stop without a weapon: one bought second-hand from this town's trader when there is one.
	 * @return whether it still has none (it does not go to Reorin then)
	 */
	private static boolean waitsForFateWeapon(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		if (!needsFateWeapon(bot, context))
		{
			return false;
		}
		final int bought = ((context.storage() == null) || (town == null)) ? 0 : context.storage().buyFromTrader(bot, town.name(), FATE_WEAPONS);
		if (bought != 0)
		{
			events.add(new DecisionLog.Event(null, "Bought item " + bought + " second-hand in " + town.name() + " for Fate's Whisper"));
			return false;
		}
		return true;
	}

	/** @return the clan reputation the end of this quest gives (the script's range, rolled), 0 for a quest that gives none */
	public static int questReputation(int quest, Random random)
	{
		final int[] range = QUEST_REPUTATION.get(quest);
		return (range == null) ? 0 : (range[0] + random.nextInt((range[1] - range[0]) + 1));
	}

	/**
	 * @return whether a bot meets one side gate of a quest: {@code item:ID} or {@code item:IDxN} when it holds that many,
	 *         {@code pet_level>=N} from its pet, {@code hatchling_level>=N} only when that pet is a hatchling, anything else as the game says ({@link ColdLife#setQuestGates}); a PK count, an
	 *         academy pair or a Seven Signs side is never met by a bot here
	 */
	public static boolean questGate(ColdBot bot, String gate)
	{
		try
		{
			if (gate.startsWith("item:"))
			{
				final String spec = gate.substring(5);
				final int x = spec.indexOf('x');
				final int itemId = Integer.parseInt((x < 0) ? spec : spec.substring(0, x));
				final long count = (x < 0) ? 1L : Long.parseLong(spec.substring(x + 1));
				return bot.getItems().held().getOrDefault(itemId, 0L) >= count;
			}
			if (gate.startsWith("subclass>="))
			{
				return bot.isOnSub() && (bot.getLevel() >= Integer.parseInt(gate.substring(10))); // the script reads the active subclass
			}
			if (gate.equals("noble"))
			{
				return bot.isNoble();
			}
			if (gate.startsWith("pk>=") || gate.equals(ColdQuest.SIN_EATER_GATE))
			{
				return ColdQuest.pkGate(bot.getPkKills()).test(gate); // its PK count; Q422's Sin Eater level is the quest's run (ColdKarma.reliefRoll)
			}
			if (gate.equals("path"))
			{
				return false; // a path quest is started by its path, never drawn
			}
			if (gate.startsWith("hatchling_level>="))
			{
				final String pet = bot.getPet();
				final int colon = (pet == null) ? -1 : pet.indexOf(':');
				return petIsHatchling(bot.getId()) && (colon > 0) && (Integer.parseInt(pet.substring(0, colon)) >= Integer.parseInt(gate.substring(17)));
			}
			if (gate.startsWith("pet_level>="))
			{
				final String pet = bot.getPet();
				final int colon = (pet == null) ? -1 : pet.indexOf(':');
				return (colon > 0) && (Integer.parseInt(pet.substring(0, colon)) >= Integer.parseInt(gate.substring(11)));
			}
		}
		catch (NumberFormatException e)
		{
			return false; // a gate that does not read is not met
		}
		return _questGates.meets(bot, gate);
	}

	/** Q422 Repent Your Sins: takes the PK count down. */
	public static final int REPENT_QUEST = 422;

	/** @return whether the bot is on its Q422 run: its Black Judge visits are not met with guards (shortcut: the guards' attack on the Black Judge's towns is skipped for the run; upgrade with a guard row) */
	static boolean onRepentRun(ColdBot bot)
	{
		final ColdQuest.State run = ColdQuest.State.decode(bot.getSideRun());
		return (run != null) && run.quests().contains(REPENT_QUEST);
	}

	/** Starts Q422 for a bot with a lot of PKs when it may take it (its level window, the adena its visits cost). */
	static boolean startRepent(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final ColdQuest.Side listed = context.quests().sides().get(REPENT_QUEST);
		// The script has no level cap, but the table gives a side quest without one 10 levels above its minimum (Q422 would end at 51): a repent has no cap here, as in the script.
		final ColdQuest.Side side = (listed == null) ? null : new ColdQuest.Side(listed.minLevel(), Integer.MAX_VALUE, listed.races(), listed.mage(), listed.repeat(), listed.after(), listed.classes(), listed.gates());
		if ((side == null) || !side.allows(bot.getLevel(), bot.getRace(), LivingSupplies.isMystic(bot.getClassId()), bot.getClassId(), bot::questDone, REPENT_QUEST, bot.getPkKills()) || (context.quests().totalCost(REPENT_QUEST) > bot.getAdena()))
		{
			return false;
		}
		final ColdQuest.State state = new ColdQuest.State(List.of(REPENT_QUEST), 0, new HashMap<>());
		bot.setSideRun(state.encode());
		events.add(new DecisionLog.Event(null, "Takes the quest " + ColdQuest.name(context.quests(), state) + " to work off its " + bot.getPkKills() + " PKs"));
		return true;
	}

	/** Q422 done: a Sin Eater level took 1 to 10 PKs off (ColdKarma.reliefRoll). A hot bot's live character loses them at its next quest reward (HotColdHandoff). */
	static void repented(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final int removed = ColdKarma.reliefRoll(context.random());
		final int left = ColdKarma.relieved(bot.getPkKills(), removed);
		if (bot.isHotLock())
		{
			bot.holdPkRelief(removed);
		}
		bot.setPkKills(left);
		events.add(new DecisionLog.Event(null, "Repented at the Black Judge: " + removed + " PKs gone, " + left + " left"));
	}

	/**
	 * Side quests: a bot with no class change, pet quest or side quest under way takes, at {@link ColdLife#_sideQuestChance} a town visit, one of the side quests it may
	 * start (ColdQuest.Side: its level window, race, class, fighter or mystic, the quests it needs done, a one-time quest not done yet) and can pay for (the adena
	 * its visits cost), picked at random. A repeatable quest may be drawn again on a later visit, as a player repeats it, while the bot is in its level window.
	 * A side quest no longer walked (set False in quests.ini, gone from the tables) is dropped, and so is one waiting on a raid boss the bot can no longer be
	 * sent against (raidReachable), one waiting while raids are off, and one whose boss no raid party has killed within the director's give-up bound
	 * (RaidBosses.giveUpMs). Before the director has read its bosses (just after a start) a raid stop waits.
	 * The pick is weighed: each quest it may take by its reward an hour against what hunting earns it an hour (sideWorthRatio), drawn with that weight, and
	 * taken when that ratio times the bot's quester trait (questerTrait: 0.5 to 2, fixed per bot) is at least 1; SideQuestChance stays the overall scale.
	 */
	static void progressSideQuest(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		progressSideQuest(bot, now, context, events, false);
	}

	/** @param inTown whether it is in town (the noblesse path changes its class only there) */
	public static void progressSideQuest(ColdBot bot, long now, Context context, List<DecisionLog.Event> events, boolean inTown)
	{
		if (inTown && bot.isOnSub() && !bot.isNoble() && (bot.getQuest() == null) && subPathClosed(bot, context))
		{
			// The way to noblesse closed: back to its main class at once, whatever side quest or pet quest it has under way on the subclass.
			if (bot.getSideRun() != null)
			{
				bot.setSideRun(null);
				events.add(new DecisionLog.Event(null, "Drops the quest it walked on its subclass"));
			}
			noblessePath(bot, now, context, events, true);
			return;
		}
		if ((context.quests() == null) || (bot.getQuest() != null) || petInProgress(bot))
		{
			return;
		}
		if (bot.getSideRun() != null)
		{
			final ColdQuest.State run = ColdQuest.State.decode(bot.getSideRun());
			final ColdQuest.Task task = (run == null) ? null : ColdQuest.current(context.quests(), run);
			if (task == null)
			{
				bot.setSideRun(null);
				events.add(new DecisionLog.Event(null, "Drops a quest that is no longer walked"));
			}
			else if (task.raid())
			{
				waitOnRaid(bot, run, task, now, context, events);
			}
			return;
		}
		if (noblessePath(bot, now, context, events, inTown) || VILLAGE_MASTER.equals(bot.getActivity()))
		{
			return; // (a live bot walking to the village master for its switch takes no side quest on the way)
		}
		if ((bot.getPkKills() >= ColdKarma.repentPkKills()) && startRepent(bot, context, events))
		{
			return; // a bot with this many PKs goes to the Black Judge before anything else
		}
		if ((bot.getId() >= 0) && (bot.getLevel() < NOOB_SHOT_LEVEL) && takeNoobShotQuest(bot, context, events))
		{
			return; // a young bot's beginner shots come before the chance roll and the worth weighing
		}
		if (context.random().nextDouble() >= _sideQuestChance)
		{
			return;
		}
		final boolean mystic = LivingSupplies.isMystic(bot.getClassId());
		// Q234 and Q235 are walked by the noblesse path only (it starts them in order, and not at all with the path off or no subclasses).
		// A real player's character on autopilot (negative row id) never takes Q234: its last stop spends the player's own weapon or adena, the player's call.
		final List<Integer> open = new ArrayList<>();
		final List<Double> weights = new ArrayList<>();
		double total = 0.0;
		boolean wantsFragments = false;
		for (Map.Entry<Integer, ColdQuest.Side> side : context.quests().sides().entrySet())
		{
			if (mayStart(bot, side.getKey(), side.getValue(), mystic, context))
			{
				if (side.getKey() == ColdLife.FRAGMENT_QUEST)
				{
					wantsFragments = ColdLife.wantsFragments(bot, now); // not drawn by its pay (it pays nothing but the fragments): taken when the bot wants them
					continue;
				}
				final double ratio = sideWorthRatio(bot, side.getKey(), context);
				final double weight = Double.isNaN(ratio) ? 1.0 : ratio; // no figures yet (a fresh bot): every quest weighs the same
				if (weight > 0.0)
				{
					open.add(side.getKey());
					weights.add(weight);
					total += weight;
				}
			}
		}
		if (wantsFragments)
		{
			// shortcut: the forced pick skips sideWorthRatio, questerTrait and the weights (Q634 pays only fragments, which the ratio cannot value); upgrade by pricing a fragment against the rift's loot
			final ColdQuest.State state = new ColdQuest.State(List.of(ColdLife.FRAGMENT_QUEST), 0, new HashMap<>());
			bot.setSideRun(state.encode());
			events.add(new DecisionLog.Event(null, "Takes the quest " + ColdQuest.name(context.quests(), state) + " for fragments to enter the Dimensional Rift"));
			return;
		}
		if (open.isEmpty())
		{
			return;
		}
		double pick = context.random().nextDouble() * total;
		int chosen = 0;
		while ((chosen < (open.size() - 1)) && ((pick -= weights.get(chosen)) >= 0.0))
		{
			chosen++;
		}
		final ColdQuest.State state = new ColdQuest.State(List.of(open.get(chosen)), 0, new HashMap<>());
		if ((weights.get(chosen) * questerTrait(bot.getId())) < 1.0)
		{
			return; // passes on it; not logged, as it would be at every town visit
		}
		bot.setSideRun(state.encode());
		events.add(new DecisionLog.Event(null, "Takes the quest " + ColdQuest.name(context.quests(), state) + " for its reward"));
	}

	/** Bots below this level take the quests that pay shots first (see {@link #takeNoobShotQuest}). */
	static final int NOOB_SHOT_LEVEL = 20;

	/** The beginner shot rewards of the quests the runner walks (its plans carry none: the starter book paid them), by quest. Set once at load. */
	private static volatile Map<Integer, List<QuestBook.Reward>> _newbieRewards = Map.of();

	/**
	 * Keeps the beginner shot rewards (newbie="village" or "weapon" in quests.xml) of the quests the runner walks, before the starter book drops them.
	 * @param book the starter quest book
	 * @param walked the quest numbers the runner walks
	 */
	static void setNewbieRewards(QuestBook book, Set<Integer> walked)
	{
		final Map<Integer, List<QuestBook.Reward>> found = new HashMap<>();
		if (book != null)
		{
			for (QuestBook.Quest quest : book.quests().values())
			{
				final List<QuestBook.Reward> newbie = quest.rewards().stream().filter(r -> r.newbie() != null).toList();
				if (walked.contains(quest.id()) && !newbie.isEmpty())
				{
					found.put(quest.id(), newbie);
				}
			}
		}
		_newbieRewards = found;
	}

	/** @return the beginner shots this quest would pay the bot now (its class, and fewer payouts so far than the script's limit), empty for none or for an autopilot row */
	static List<QuestBook.Reward> newbiePayable(ColdBot bot, int quest)
	{
		final List<QuestBook.Reward> listed = _newbieRewards.get(quest);
		if ((listed == null) || (bot.getId() < 0))
		{
			return List.of();
		}
		final boolean mystic = LivingSupplies.isMystic(bot.getClassId());
		return listed.stream().filter(r -> r.fits(mystic) && (bot.getQuests().newbie() < ("weapon".equals(r.newbie()) ? QuestBook.NEWBIE_WEAPON_LIMIT : QuestBook.NEWBIE_VILLAGE_LIMIT))).toList();
	}

	/** @return whether the bot may start this side quest now: its level, race, class and gates, the adena its visits cost, a reachable raid */
	private static boolean mayStart(ColdBot bot, int quest, ColdQuest.Side side, boolean mystic, Context context)
	{
		return (quest != Q_FATE) && (quest != Q_MIMIR) && side.allows(bot.getLevel(), bot.getRace(), mystic, bot.getClassId(), bot::questDone, quest, gate -> questGate(bot, gate)) && (context.quests().totalCost(quest) <= bot.getAdena()) && raidsReachable(context.quests().plan(quest), bot.getLevel());
	}

	/** @return 0 when the quest pays beginner shots the bot has not had yet, 1 when its plan pays no grade shots, else 2 */
	static int shotPriority(ColdBot bot, int quest, Context context)
	{
		if (!newbiePayable(bot, quest).isEmpty())
		{
			return 0;
		}
		final ColdQuest.Plan plan = context.quests().plan(quest);
		final ColdQuest.Task last = ((plan == null) || plan.tasks().isEmpty()) ? null : plan.tasks().get(plan.tasks().size() - 1);
		final boolean mystic = LivingSupplies.isMystic(bot.getClassId());
		final ColdQuest.Reward paid = (last == null) ? null : context.quests().forClass(quest, ColdQuest.best(last, null), mystic);
		if ((paid != null) && paid.items().keySet().stream().anyMatch(id -> (ColdLife.noGradeShot(id) != 0) && ((ColdLife.noGradeShot(id) == 2509) == mystic))) // only the shots it fires
		{
			return 1;
		}
		return 2;
	}

	/**
	 * A living bot below level 20 with no other quest under way takes an open quest that pays shots at once (no SideQuestChance roll, no worth weighing):
	 * the one with beginner shots it has not had yet first, then the ones paying no grade shots; the rest stay with the weighed pick.
	 * @return whether it took one
	 */
	private static boolean takeNoobShotQuest(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final boolean mystic = LivingSupplies.isMystic(bot.getClassId());
		final List<Integer> best = new ArrayList<>();
		int rank = 2;
		for (Map.Entry<Integer, ColdQuest.Side> side : context.quests().sides().entrySet())
		{
			if ((side.getKey() == ColdLife.FRAGMENT_QUEST) || !mayStart(bot, side.getKey(), side.getValue(), mystic, context))
			{
				continue;
			}
			final int priority = shotPriority(bot, side.getKey(), context);
			if (priority < rank)
			{
				rank = priority;
				best.clear();
			}
			if (priority == rank)
			{
				best.add(side.getKey());
			}
		}
		if ((rank >= 2) || best.isEmpty())
		{
			return false;
		}
		final ColdQuest.State state = new ColdQuest.State(List.of(best.get(context.random().nextInt(best.size()))), 0, new HashMap<>());
		bot.setSideRun(state.encode());
		events.add(new DecisionLog.Event(null, "Takes the quest " + ColdQuest.name(context.quests(), state) + " for its shots"));
		return true;
	}

	/**
	 * A bot's quester trait: fixed for its id (its id mixed into a number from 0 to 1, bits apart from the pet picks), spread evenly on a log scale from
	 * {@link ColdLife#QUESTER_MIN} to {@link ColdLife#QUESTER_MAX}, so half the bots take quests that pay less than hunting and half want more. Not saved: it comes back the same.
	 * shortcut: the range 0.5 to 2 is a design choice, not a number from the game; upgrade by tuning it against the live population.
	 */
	public static double questerTrait(long botId)
	{
		final double u = (((botId + 1) * 0xD1B54A32D192ED03L) >>> 11) * 0x1.0p-53;
		return QUESTER_MIN * Math.pow(QUESTER_MAX / QUESTER_MIN, u);
	}

	/**
	 * What a side quest pays this bot an hour against what hunting pays it: (its reward, the best of a choice, less what its visits cost, plus what its kills
	 * earn as hunting does) over (its hours x hunting's pay an hour). Hunting pays the bot's adena an hour (ColdBot.getIncomeRate) and, when the zone model
	 * prices experience, its experience weighed as the gear and potion planners weigh it ({@link ColdLife#POTION_EXP_WEIGHT}); the reward's items are worth their sale
	 * price (saleWorth). Hours: the kills its hunts need at the bot's kill rate (each drop's need over its chance, its count and its monsters' share of the
	 * ground; the slowest drop of a hunt), plus one errand stop a visit.
	 * shortcut: the walks between its NPCs, a fishing stop's casts and the wait for a raid party are not timed (a visit is one errand stop, a raid stop
	 * nothing), and the quest's kills earn what the bot's own zone does; upgrade by pricing the routes.
	 * @return the ratio (1: as good as hunting), 0 for a quest whose hunt has none of its monsters on its ground, NaN when the bot has no figures yet
	 */
	public static double sideWorthRatio(ColdBot bot, int quest, Context context)
	{
		final ColdQuest.Plan plan = context.quests().plan(quest);
		if ((plan == null) || (bot.getIncomeRate() <= 0.0) || (bot.getKillRate() <= 0.0))
		{
			return Double.NaN;
		}
		final double perExp = adenaPerExp(bot, context);
		final double hunt = bot.getIncomeRate() * (Double.isNaN(perExp) ? 1.0 : (1.0 + POTION_EXP_WEIGHT));
		final ColdQuest.Task last = plan.tasks().get(plan.tasks().size() - 1);
		final java.util.function.ToDoubleFunction<ColdQuest.Reward> worth = rewardWorth(bot, context, quest);
		double reward = worth.applyAsDouble(context.quests().forClass(quest, ColdQuest.best(last, worth), LivingSupplies.isMystic(bot.getClassId())));
		for (QuestBook.Reward shots : newbiePayable(bot, quest)) // the beginner shots the plan does not carry
		{
			reward += itemWorth(bot, shots.itemId(), shots.rated() ? ColdQuest.rewardItem(shots.itemId(), shots.count()) : shots.count(), context);
		}
		if (Double.isNaN(reward))
		{
			return Double.NaN;
		}
		double kills = 0.0;
		int visits = 0;
		for (ColdQuest.Task task : plan.tasks())
		{
			if (task.hunt())
			{
				kills += huntKills(task);
			}
			else if (!task.raid())
			{
				visits++;
			}
		}
		if (Double.isInfinite(kills))
		{
			return 0.0;
		}
		final double killHours = kills / (bot.getKillRate() * 60.0);
		final double hours = killHours + ((visits * context.travel().errandStopMs()) / 3_600_000.0);
		return (hours <= 0.0) ? Double.NaN : ((reward - context.quests().totalCost(quest)) + (hunt * killHours)) / (hunt * hours);
	}

	/**
	 * The kills a quest hunt takes on average, as the runner plays it (ColdQuest.kills): every kill is one monster of the ground, drawn by its share, and
	 * rolls every drop of the task at once, so the drops fill side by side and the task ends when the last one is full. That is the expected maximum of
	 * their finishing kills (sum over k of 1 - P(every drop full after k kills)), worked out exactly from each drop's chain of steps: a drop needing n
	 * rolls (its need over its count) moves on a step with its chance per kill (its chance x its monsters' share); a pool (Q403) of n pieces moves on from
	 * j held with share x (n - j) / n. Drops are taken as independent (one kill gives several at most as often as their chances say).
	 * @return the kills, infinite when one drop has no monster on the ground
	 */
	public static double huntKills(ColdQuest.Task task)
	{
		return HUNT_KILLS.computeIfAbsent(task, ColdLife::playHuntKills); // the tasks never change once loaded
	}

	static double playHuntKills(ColdQuest.Task task)
	{
		final Map<Integer, Integer> counts = (task.ground() == null) ? Map.of() : task.ground().counts();
		final double all = counts.values().stream().mapToInt(Integer::intValue).sum();
		final Map<Integer, Double> perKill = new HashMap<>();
		final Map<Integer, Integer> steps = new HashMap<>();
		final Map<Integer, Integer> pools = new HashMap<>();
		for (ColdQuest.Hunt hunt : task.hunts())
		{
			final double share = (all <= 0.0) ? 0.0 : (hunt.monsters().stream().mapToInt(m -> counts.getOrDefault(m, 0)).sum() / all);
			perKill.merge(hunt.item(), share * (hunt.pool().isEmpty() ? hunt.chance() : 1.0), Double::sum);
			steps.merge(hunt.item(), hunt.pool().isEmpty() ? (int) Math.ceil((double) hunt.need() / Math.max(1, hunt.perDrop())) : hunt.pool().size(), Math::max);
			if (!hunt.pool().isEmpty())
			{
				pools.put(hunt.item(), hunt.pool().size());
			}
		}
		final List<double[]> chains = new ArrayList<>(); // per drop: the chance of each step, then the walk is played kill by kill
		for (Map.Entry<Integer, Integer> drop : steps.entrySet())
		{
			final double rate = Math.min(1.0, perKill.get(drop.getKey()));
			if (rate <= 0.0)
			{
				return Double.POSITIVE_INFINITY;
			}
			final int n = Math.max(1, drop.getValue());
			final double[] step = new double[n];
			for (int j = 0; j < n; j++)
			{
				step[j] = pools.containsKey(drop.getKey()) ? ((rate * (n - j)) / n) : rate;
			}
			chains.add(step);
		}
		final List<double[]> where = new ArrayList<>(); // per drop: the chance it stands at each step (the last cell: full)
		for (double[] step : chains)
		{
			final double[] at = new double[step.length + 1];
			at[0] = 1.0;
			where.add(at);
		}
		double kills = 0.0;
		for (int k = 0; k < HUNT_KILLS_MAX; k++)
		{
			double allFull = 1.0;
			for (double[] at : where)
			{
				allFull *= at[at.length - 1];
			}
			if ((1.0 - allFull) < 1e-9)
			{
				return kills;
			}
			kills += 1.0 - allFull;
			for (int d = 0; d < chains.size(); d++)
			{
				final double[] step = chains.get(d);
				final double[] at = where.get(d);
				for (int j = step.length - 1; j >= 0; j--)
				{
					final double move = at[j] * step[j];
					at[j] -= move;
					at[j + 1] += move;
				}
			}
		}
		return kills; // shortcut: cut at HUNT_KILLS_MAX kills (a drop rarer than that is priced as that many), upgrade with a closed form if such hunts matter
	}

	/** @return what one experience point is worth to the bot in adena where it hunts (as gearValue weighs it), NaN when the zone model cannot say */
	public static double adenaPerExp(ColdBot bot, Context context)
	{
		final ZoneCombat combat = context.combat();
		if ((combat == null) || !combat.enabled() || (bot.getZone() == null) || !combat.knows(bot.getZone()) || (bot.getKillRate() <= 0.0) || (bot.getIncomeRate() <= 0.0))
		{
			return Double.NaN;
		}
		final double expPerKill = combat.expPerKill(bot.getZone()) * ZoneCombat.expShare(bot.getLevel(), combat.mobLevel(bot.getZone())) * combat.expRate(); // the experience a kill gives at the server's XP rate and level gap, the same units as a reward after RateQuestRewardXP
		return (expPerKill <= 0.0) ? Double.NaN : (((bot.getIncomeRate() / (bot.getKillRate() * 60.0)) * POTION_EXP_WEIGHT) / expPerKill);
	}

	/** @return what an item sells for: the town trader's price or the vendor's, whichever is more (adena 1 each), 0 when unknown */
	static long saleWorth(int itemId, Context context)
	{
		if (itemId == 57)
		{
			return 1L;
		}
		final Storage storage = context.storage();
		return (storage != null) ? Math.max(storage.traderPrice(itemId), storage.catalog().vendorPrice(itemId)) : ((context.priceBook() == null) ? 0L : context.priceBook().vendorPrice(itemId));
	}

	/**
	 * What a quest reward is worth to the bot in adena: its items at their sale price (saleWorth) and its experience at adenaPerExp.
	 * shortcut: a reward's SP is not valued and gear is valued at its sale price, not by whether the bot's class wears it; upgrade by valuing the piece with
	 * gearValue when it fits.
	 * @return the valuation (NaN for a reward with experience when the zone model cannot price it)
	 */
	static java.util.function.ToDoubleFunction<ColdQuest.Reward> rewardWorth(ColdBot bot, Context context)
	{
		return rewardWorth(bot, context, 0);
	}

	/** As {@link #rewardWorth(ColdBot, Context)} for one quest's reward: an item its script gives unrated is not scaled by the quest reward rate. */
	static java.util.function.ToDoubleFunction<ColdQuest.Reward> rewardWorth(ColdBot bot, Context context, int quest)
	{
		final double perExp = adenaPerExp(bot, context);
		return reward ->
		{
			double worth = (reward.exp() <= 0L) ? 0.0 : (ColdQuest.rewardExp(reward.exp()) * perExp);
			for (Map.Entry<Integer, Integer> item : reward.items().entrySet())
			{
				worth += itemWorth(bot, item.getKey(), (context.quests() == null) ? ColdQuest.rewardItem(item.getKey(), Math.max(0, item.getValue())) : context.quests().rewarded(quest, item.getKey(), Math.max(0, item.getValue())), context); // at the server's quest reward rates, where the script applies them
			}
			return worth;
		};
	}

	/**
	 * What a stack of a reward item is worth to the bot: an item it uses itself (the no grade shot of its kind, a healing potion, a Scroll of Escape) at the
	 * shop price it would pay, for as many as it carries at most (shots {@link SupplyPlanner#SOULSHOT_MAX_STOCK}, potions and scrolls the planner's stock), the
	 * rest and every other item at its sale price. Beginner shots (5789, 5790) count as the no grade shot of the same kind.
	 * shortcut: shots are priced even where the bot buys none (NoGradeSoulshots off below D grade): the cap is the planner's top stock, not the bot's real use; upgrade by pricing the shots it would fire in the level band.
	 */
	static double itemWorth(ColdBot bot, int itemId, long count, Context context)
	{
		final boolean mystic = LivingSupplies.isMystic(bot.getClassId());
		final int shot = ColdLife.noGradeShot(itemId);
		long cap = 0L;
		int priced = itemId;
		if ((shot != 0) && ((shot == 2509) == mystic))
		{
			cap = SupplyPlanner.SOULSHOT_MAX_STOCK;
			priced = shot;
		}
		else if (LivingSupplies.healOf(itemId) > 0.0)
		{
			cap = context.supply().potionStock();
		}
		else if (itemId == LivingSupplies.SCROLL_OF_ESCAPE)
		{
			cap = context.supply().escapeStock();
		}
		final long buy = (context.priceBook() == null) ? 0L : context.priceBook().listPrice(priced);
		final long own = (buy > 0L) ? Math.min(count, cap) : 0L;
		return ((double) own * buy) + ((double) (count - own) * saleWorth(itemId, context));
	}

	/** @return the quest items of the bot's side quest (empty without one) */
	public static Map<Integer, Integer> sideBag(ColdBot bot)
	{
		final ColdQuest.State state = ColdQuest.State.decode(bot.getSideRun());
		return (state == null) ? Map.of() : state.bag();
	}

	/**
	 * @return whether a bot pursues a pet at all: its id mixed into a number from 0 to 1 (bits apart from the wolf-or-hatchling pick), under PetQuestChance.
	 *         Summoners never do (they keep to their servitors, as the hot side does).
	 */
	public static boolean wantsPet(long botId, int classId)
	{
		return !LivingSupplies.isSummoner(classId) && (((((botId + 1) * 0xBF58476D1CE4E5B9L) >>> 11) * 0x1.0p-53) < _petQuestChance);
	}

	/** @return whether a bot picks a hatchling (else a wolf): the top bit of its id mixed by the golden ratio, so neighbouring ids pick apart */
	public static boolean petIsHatchling(long botId)
	{
		return ((botId * 0x9E3779B97F4A7C15L) >>> 63) == 1L;
	}

	/**
	 * @return the baby pet quest this bot takes in place of a wolf or hatchling (4201 Buffalo, 4301 Cougar, 4401 Kookaburra), or 0. Only fighters take one:
	 *         a mystic has its own heals and a summoner its servitors, and the baby pet is a heal for a class that has none. Fixed per bot, from its id.
	 */
	public static int babyPetQuest(long botId, int classId)
	{
		if (LivingSupplies.isMystic(classId) || LivingSupplies.isSummoner(classId) || (((((botId + 1) * 0x94D049BB133111EBL) >>> 11) * 0x1.0p-53) >= _babyPetShare))
		{
			return 0;
		}
		return List.of(4201, 4301, 4401).get((int) Long.remainderUnsigned((botId * 0xD6E8FEB86659FD93L) >>> 3, 3));
	}

	/** @return the first collar or flute the bot holds, in its bag or its warehouse (a town visit stores kept items), or 0 */
	public static int petItemOf(ColdBot bot)
	{
		for (int id : PET_ITEMS)
		{
			if (bot.getItems().held().getOrDefault(id, 0L) > 0)
			{
				return id;
			}
		}
		return 0;
	}

	/** @return the flute the bot holds (bag and warehouse: a town visit stores kept items) when it holds exactly one flute (Q00421: flutes of any kind in total), else 0 */
	public static int fluteOf(ColdBot bot)
	{
		int flute = 0;
		long count = 0;
		for (int id : List.of(3500, 3501, 3502))
		{
			final long have = bot.getItems().held().getOrDefault(id, 0L); // bag and warehouse, cold or hot: the hand-over gives the live character both (petItemsOf)
			flute = (have > 0) ? id : flute;
			count += have;
		}
		return (count == 1L) ? flute : 0;
	}

	/**
	 * Starts the pet quest of a bot without one and without a class change due: each bot picks a wolf (Q419, from level 15) or a hatchling (Q420, from level
	 * 35) at random once (seeded by its id, the same pick every time) and takes the quest when it has the level. Martin's quiz is always answered right.
	 */
	static void progressPetQuest(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		if ((context.quests() == null) || (bot.getQuest() != null))
		{
			return;
		}
		if (wantsStrider(bot)) // its hatchling is grown: Q421 in the same pet slot, after a class change due (bot.getQuest() above)
		{
			if (context.quests().plan(421) != null)
			{
				bot.setPetRun(new ColdQuest.State(List.of(421), 0, new HashMap<>()).encode());
				events.add(new DecisionLog.Event(null, "Its hatchling is level " + bot.getPetLevel() + ": takes the pet quest " + ColdQuest.name(context.quests(), new ColdQuest.State(List.of(421), 0, new HashMap<>()))));
			}
			return;
		}
		if ((bot.getPetRun() != null) || !wantsPet(bot.getId(), bot.getClassId()))
		{
			return;
		}
		final int baby = babyPetQuest(bot.getId(), bot.getClassId());
		final boolean hatchling = (baby == 0) && petIsHatchling(bot.getId());
		final int quest = (baby != 0) ? baby : hatchling ? 420 : (41900 + PET_RACES.indexOf(bot.getRace()));
		if ((bot.getLevel() < ((baby != 0) ? BABY_PET_LEVEL : hatchling ? 35 : 15)) || (context.quests().plan(quest) == null))
		{
			return;
		}
		final ColdQuest.State state = new ColdQuest.State(List.of(quest), 0, new HashMap<>());
		bot.setPetRun(state.encode());
		events.add(new DecisionLog.Event(null, "Reached level " + bot.getLevel() + ": wants a " + ((baby != 0) ? "baby pet" : hatchling ? "hatchling" : "wolf") + ". Takes the pet quest " + ColdQuest.name(context.quests(), state)));
	}

	/** @return the stop the bot is on when it is a visit (talk, hand in), else null */
	private static ColdQuest.Task questVisit(ColdBot bot, Context context)
	{
		if (classQuestWaits(bot, context.quests()))
		{
			return null; // its next class quest opens at a higher level (FPC-532)
		}
		final ColdQuest.Task task = ColdQuest.current(context.quests(), questState(bot, context));
		return ((task != null) && !task.hunt() && !task.raid()) ? task : null; // a raid stop waits on the raid party (raidKilled), it is no visit
	}

	/**
	 * @param bot the bot
	 * @param context the world
	 * @return the quest hunt the bot is on, or null
	 */
	public static ColdQuest.Task questHunt(ColdBot bot, Context context)
	{
		if (bot.getQuestSkipAt() > 0L)
		{
			return null; // a stalled quest it no longer walks: it hunts where it fits until the timer ends it (FPC-434)
		}
		if (classQuestWaits(bot, context.quests()))
		{
			return null; // its next class quest opens at a higher level (FPC-532)
		}
		final ColdQuest.Task task = ColdQuest.current(context.quests(), questState(bot, context));
		return ((task != null) && task.hunt()) ? task : null;
	}

	/**
	 * @param bot the bot
	 * @param context the world
	 * @return whether the bot's walked quest has an NPC to see next (FPC-530: such stops are walked back to back in one turn)
	 */
	static boolean onQuestStop(ColdBot bot, Context context)
	{
		return (context.quests() != null) && (questVisit(bot, context) != null);
	}

	/**
	 * The level each second class quest opens at (FPC-532), from the quest scripts: the Trials at 35, the Testimonies at 37, the Tests at 39. A bot
	 * takes its second class quests at the first one's level and starts each next one when it reaches that one's level, as players do them in
	 * doses; it still changes class at level 40.
	 * shortcut: the level is the highest any step of the script checks (Trials 36, Testimonies 38), so no step is walked below its check; upgrade by
	 * gating each step at its own level.
	 */
	static final Map<Integer, Integer> CLASS_QUEST_LEVELS = classQuestLevels();

	/** The lowest level in CLASS_QUEST_LEVELS: below it no second class quest opens. */
	static final int EARLIEST_CLASS_QUEST = 36;

	/**
	 * module.ini ClassChangeAtMaster (FPC-683): True changes a bot's class on its first visit to the class master once it has the level, with no
	 * class change quest walked or timed (the master's coupons are still handed over). False (the default) keeps the quests.
	 */
	static volatile boolean classChangeAtMaster;

	/**
	 * module.ini ClassChangeFee1/2/3 (FPC-843): the adena a bot pays the class master for its first, second and third class change when
	 * ClassChangeAtMaster is on, so the quests it skips cost it farming time instead. 0 (the default) is free.
	 */
	static volatile long[] classChangeFees = new long[3];

	/**
	 * @param bot the bot
	 * @return the adena its next class change at the master costs: 0 with the quests on, past the third change, or with no fee set
	 */
	static long classChangeFee(ColdBot bot)
	{
		final int tier = ClassPath.tier(bot.getClassId());
		final long[] fees = classChangeFees;
		return (!classChangeAtMaster || (tier < 0) || (tier >= fees.length)) ? 0L : Math.max(0L, fees[tier]);
	}

	/**
	 * module.ini SkillWindowLearning: True lets a bot learn its skills where it stands, as a player does from the Alt+K skill window, instead of walking
	 * to a trainer. False (the default) keeps the trainer visits.
	 */
	static volatile boolean skillWindow;

	/** @return whether this bot learns on the spot: the option is on and it is not a real player's character on autopilot (negative row id), which keeps main's behaviour */
	static boolean windowLearns(ColdBot bot)
	{
		return skillWindow && (bot.getId() >= 0L);
	}

	/** With the skill window option on, learns what the bot can pay for wherever it is (no town, no trainer); a no-op otherwise. */
	static void learnInPlace(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		if (windowLearns(bot) && !ColdLife.DEAD.equals(bot.getActivity())) // a dead character learns nothing
		{
			learnSkills(bot, null, context, events);
		}
	}

	private static Map<Integer, Integer> classQuestLevels()
	{
		final Map<Integer, Integer> levels = new HashMap<>();
		for (int quest = 211; quest <= 233; quest++)
		{
			levels.put(quest, (quest <= 216) ? 36 : (quest <= 221) ? 38 : 39);
		}
		return levels;
	}

	/** @return the level the quest opens at (its CLASS_QUEST_LEVELS entry), 0 for a quest with no such gate */
	static int classQuestLevel(int quest)
	{
		return CLASS_QUEST_LEVELS.getOrDefault(quest, 0);
	}

	/**
	 * @param bot the bot
	 * @param quests the quest tables
	 * @return whether the bot is on its class quests but the next one has not started and opens above its level (FPC-532): it hunts until then
	 */
	static boolean classQuestWaits(ColdBot bot, ColdQuest.Data quests)
	{
		final ClassPath.Quest quest = bot.getQuest();
		if ((quest == null) || !quest.runs() || (quests == null))
		{
			return false;
		}
		final ColdQuest.State state = ColdQuest.State.decode(bot.getQuestRun());
		return (state != null) && !state.finished() && (state.task() == 0) && (bot.getLevel() < classQuestLevel(state.quests().get(0)));
	}

	/**
	 * @param classId the bot's class
	 * @param level its level
	 * @param target the class it changes into
	 * @param quests the quest tables
	 * @return whether it takes its class quests now: at the change level, or for a second class change at the level its first quest opens (FPC-532)
	 */
	static boolean classQuestsOpen(int classId, int level, int target, ColdQuest.Data quests)
	{
		if (ClassPath.due(classId, level))
		{
			return true;
		}
		if ((quests == null) || (ClassPath.tier(classId) != 1) || (quests.timerReason(classId, target) != null))
		{
			return false;
		}
		final List<Integer> list = quests.quests(classId, target);
		return (list != null) && !list.isEmpty() && (classQuestLevel(list.get(0)) > 0) && (level >= classQuestLevel(list.get(0)));
	}

	/**
	 * @param bot the bot
	 * @param context the world
	 * @return the quest hunt the bot fights now (it is hunting in the zone nearest the monsters' spawns, or the monsters are spawned on the spot), or null
	 */
	public static ColdQuest.Task questFight(ColdBot bot, Context context)
	{
		final ColdQuest.Task task = questHunt(bot, context);
		if (task == null)
		{
			return null;
		}
		final Zone zone = ColdQuest.zoneOf(context.catalog(), task.ground(), bot.getId());
		return ((zone == null) || zone.name().equals(bot.getZone()) || questOutOfReach(bot.getLevel(), zone) || questTooStrong(bot.getLevel(), task)) ? task : null;
	}

	/**
	 * Whether the zone a quest hunt maps to is too strong for the bot to fight in (FPC-419): its monsters stand on average above the
	 * levels a living bot takes on (PhantomFightRules.LIVING_LEVELS_ABOVE), so going there earns no kill and the quest never moves.
	 * Tanor Canyon (monsters 46 to 51) is the nearest zone to eleven second-class quests' hunting grounds, open to a level 40 bot.
	 * shortcut: such a hunt is not walked to; its kills are drawn from the ground's mix by the kills the bot makes where it hunts,
	 * as for a ground no zone reaches (questOnSpot), upgrade by giving those grounds a spot of their own at the spawns.
	 * @param level the bot's level
	 * @param zone the zone the hunt maps to
	 * @return whether the bot cannot hunt there yet
	 */
	public static boolean questOutOfReach(int level, Zone zone)
	{
		return (zone != null) && (zone.mobLevel() > (level + org.l2jmobius.gameserver.managers.PhantomFightRules.LIVING_LEVELS_ABOVE));
	}

	/** The level of a monster type, set from the server's npc data at start; 0 (unknown) until then (FPC-586). */
	private static volatile java.util.function.IntUnaryOperator _monsterLevel = id -> 0;

	/** @param monsterLevel a monster type's level, or null for none known */
	public static void setMonsterLevels(java.util.function.IntUnaryOperator monsterLevel)
	{
		_monsterLevel = (monsterLevel == null) ? (id -> 0) : monsterLevel;
	}

	/**
	 * FPC-586: whether every monster of a quest hunt stands above the levels a living bot takes on, whatever its zone's level: the Trial of the
	 * Scholar's Shackle is level 45 in Dragon Valley Entrance Area 1 (zone level 34), so a level 37 bot walked there, could fight nothing, and the
	 * step ran out its three hours. Such a hunt is drawn where the bot hunts, as one in a zone out of its reach (questOutOfReach, FPC-419).
	 * @param level the bot's level
	 * @param task its quest hunt
	 * @return whether it cannot fight any of the hunt's monsters yet (false when their levels are not known)
	 */
	public static boolean questTooStrong(int level, ColdQuest.Task task)
	{
		if ((task == null) || (task.ground() == null) || task.ground().counts().isEmpty())
		{
			return false;
		}
		final java.util.function.IntUnaryOperator levels = _monsterLevel;
		for (int id : task.ground().counts().keySet())
		{
			final int monster = levels.applyAsInt(id);
			if ((monster <= 0) || (monster <= (level + org.l2jmobius.gameserver.managers.PhantomFightRules.LIVING_LEVELS_ABOVE)))
			{
				return false;
			}
		}
		return true;
	}

	/**
	 * @param bot the bot
	 * @param task its quest hunt
	 * @param catalog the zones
	 * @return whether the hunt's kills are drawn from its ground's mix: on the spot (questOnSpot) or out of the bot's reach (questOutOfReach)
	 */
	public static boolean questDrawn(ColdBot bot, ColdQuest.Task task, ZoneCatalog catalog)
	{
		return questOnSpot(task, catalog) || questOutOfReach(bot.getLevel(), ColdQuest.zoneOf(catalog, task.ground(), bot.getId())) || questTooStrong(bot.getLevel(), task);
	}

	/**
	 * The spot a cold bot hunts its quest from (FPC-434): its zone's spot nearest the quest monsters' spawns, so they stand within its hunt radius
	 * (a bot that hunted from the spot nearest where it stood could hunt for hours beside them and never meet one); when no spot of the zone reaches
	 * them, the monsters' own ground, which it walks out to (FPC-583).
	 * @param bot the bot
	 * @param zone the zone it hunts
	 * @param quests the quest tables
	 * @param catalog the zones
	 * @return that spot, or null when it hunts no walked quest there or its quest's kills are drawn
	 */
	public static ZoneCatalog.Point questHome(ColdBot bot, Zone zone, ColdQuest.Data quests, ZoneCatalog catalog)
	{
		if ((zone == null) || (quests == null) || (bot.getQuestSkipAt() > 0L) || classQuestWaits(bot, quests))
		{
			return null;
		}
		final ColdQuest.Task task = ColdQuest.current(quests, questState(bot, quests));
		if ((task == null) || !task.hunt() || (task.ground() == null) || (task.ground().at() == null) || questOnSpot(task, catalog) || questTooStrong(bot.getLevel(), task))
		{
			return null;
		}
		final Zone mapped = ColdQuest.zoneOf(catalog, task.ground(), bot.getId());
		if ((mapped == null) || !mapped.name().equals(zone.name()))
		{
			return null;
		}
		ZoneCatalog.Point best = null;
		for (ZoneCatalog.Point spot : zone.spots())
		{
			if ((best == null) || (spot.distance(task.ground().at()) < best.distance(task.ground().at())))
			{
				best = spot;
			}
		}
		if ((best != null) && !questZoneReaches(task, zone))
		{
			// FPC-583: the zone's spots do not reach the monsters, so it hunts at their ground: the first spawn, or the middle of their territory
			// (whose height the table leaves at 0, so it keeps the spot's).
			final ZoneCatalog.Point at = task.ground().at();
			return new ZoneCatalog.Point(at.x(), at.y(), (task.ground().kind() == 'P') ? at.z() : best.z());
		}
		return best;
	}

	/**
	 * A zone where the bot finds nothing it can fight (FPC-438): its hunting time there since its last kill adds up, and past
	 * {@link ColdLife#DRY_ZONE_MS} it stays away from the zone for the risk's avoid time (ColdRisk avoidZone), so the planner moves it to
	 * another zone that fits. A kill, or another zone, starts the count again.
	 * @param bot the bot
	 * @param zone the zone it hunted
	 * @param kills its kills in the span
	 * @param huntedMs the span's hunting time
	 * @param now the sim time
	 * @param context the world
	 * @param events its decisions
	 * @return whether it gave up on the zone
	 */
	public static boolean zoneHunted(ColdBot bot, Zone zone, double kills, long huntedMs, long now, Context context, List<DecisionLog.Event> events)
	{
		final ColdQuest.Task quest = ((zone == null) || (context == null) || (context.quests() == null) || (context.catalog() == null)) ? null : questHunt(bot, context);
		final Zone questZone = (quest == null) ? null : ColdQuest.zoneOf(context.catalog(), quest.ground(), bot.getId());
		final boolean questWait = (questZone != null) && questZone.name().equals(zone.name()) && !questDrawn(bot, quest, context.catalog());
		if ((zone != null) && !zone.isStarter() && !questWait)
		{
			// What every bot learns of the zone (FPC-546). A bot there for its walked quest hunt waits for its quest monsters and takes little else, so its
			// hunting says nothing of the zone: counted, its empty hours marked Swampland Area 5 and Tanor Canyon dry for every bot (FPC-625).
			ColdLife.zoneYield().record(zone.name(), kills, huntedMs, now);
		}
		if ((zone == null) || zone.isStarter() || (kills > 0))
		{
			if (bot.getDryZone() != null)
			{
				bot.setDry(null, 0L);
			}
			return false;
		}
		if (questWait)
		{
			// FPC-586: the zone of its walked quest hunt is not left for a dry spell: it came for its quest monsters, which the stall net
			// (QuestStallMinutes) settles if they never come. Leaving sent Halor to other zones from Swampland Area 5 and back for 16 hours.
			if (bot.getDryZone() != null)
			{
				bot.setDry(null, 0L);
			}
			return false;
		}
		final long dry = (zone.name().equals(bot.getDryZone()) ? bot.getDryMs() : 0L) + Math.max(0L, huntedMs);
		if (dry < DRY_ZONE_MS)
		{
			bot.setDry(zone.name(), dry);
			return false;
		}
		bot.setDry(null, 0L);
		final long avoidMs = ((context != null) && (context.risk() != null)) ? context.risk().avoidMs() : 3_600_000L;
		avoidZone(bot, zone.name(), zone.ground(), now, avoidMs);
		events.add(new DecisionLog.Event(null, "Found nothing it could fight in " + zone.name() + " for " + minutes(dry) + " of hunting: stays away from it for " + minutes(avoidMs) + " and hunts another zone"));
		return true;
	}

	/**
	 * Adds a zone to the ones the bot stays away from (up to {@link ColdRisk#MAX_AVOIDS}, each with its own end), without erasing the others.
	 * @param bot the bot
	 * @param zoneName the zone
	 * @param now the sim time
	 * @param avoidMs how long
	 */
	public static void avoidZone(ColdBot bot, String zoneName, long now, long avoidMs)
	{
		avoidZone(bot, zoneName, null, now, avoidMs);
	}

	/**
	 * As {@link #avoidZone(ColdBot, String, long, long)}, but does nothing when the bot already avoids that zone or its ground: a second entry for it would only push an older avoid out of the slots.
	 * @param ground the zone's ground, or null
	 */
	public static void avoidZone(ColdBot bot, String zoneName, String ground, long now, long avoidMs)
	{
		if (!bot.getRisk().avoids(zoneName, ground, now))
		{
			bot.setRisk(bot.getRisk().withAvoid(zoneName, now + avoidMs, now));
		}
	}

	/**
	 * The stall check for every walked quest (class change, pet, side), FPC-434: hunting time on one hunt step adds up, and past the limit the bot
	 * stops walking it. Items trickling in do not start the count again (FPC-442): a step whose drop is rare (Path to a Scavenger's Honey Jars, 4%
	 * from three Hunter Bears) moved now and then and so never stalled, while the bot outlevelled the zone. A class or pet quest then finishes on the flat quest timer (the bot hunts where it fits meanwhile) and pays its
	 * reward as if walked; a side quest is dropped. Called after each hunting span, after its kills were counted.
	 * @param bot the bot
	 * @param huntedMs the span's hunting time
	 * @param now the sim time
	 * @param context the world
	 * @param events its decisions
	 */
	public static void questHunted(ColdBot bot, long huntedMs, long now, Context context, List<DecisionLog.Event> events)
	{
		if ((context == null) || (context.quests() == null))
		{
			return;
		}
		final ColdQuest.State state = questState(bot, context);
		if (bot.getQuestSkipAt() > 0L)
		{
			if ((state == null) || state.finished())
			{
				bot.setQuestSkipAt(0L); // its quest ended some other way meanwhile
			}
			else if (now >= bot.getQuestSkipAt())
			{
				bot.setQuestSkipAt(0L);
				bot.setQuestStall(null, 0L);
				events.add(new DecisionLog.Event(null, "Finished the " + questKind(bot) + " " + ColdQuest.name(context.quests(), state) + " on the timer"));
				questAdvanced(bot, state, ColdQuest.skip(context.quests(), state, rewardWorth(bot, context, state.quests().isEmpty() ? 0 : state.quests().get(0))), context, events);
			}
			return;
		}
		final ColdQuest.Task task = classQuestWaits(bot, context.quests()) ? null : ColdQuest.current(context.quests(), state); // FPC-532: waiting for a level is no stall
		if ((task == null) || !task.hunt() || (_questStallMs <= 0L))
		{
			if (bot.getQuestStall() != null)
			{
				bot.setQuestStall(null, 0L);
			}
			return;
		}
		final String step = questKind(bot) + ":" + state.quests() + ":" + state.task(); // the step, not its bag (FPC-442)
		if (!step.equals(bot.getQuestStall()))
		{
			bot.setQuestStall(step, 0L); // a new step: it starts timing again
			return;
		}
		final long stalled = bot.getQuestStallMs() + Math.max(0L, huntedMs);
		if (stalled < _questStallMs)
		{
			bot.setQuestStall(step, stalled);
			return;
		}
		bot.setQuestStall(null, 0L);
		final String name = ColdQuest.name(context.quests(), state);
		if ((bot.getQuest() == null) && !petInProgress(bot))
		{
			bot.setSideRun(null);
			if (state.quests().get(0) == FRAGMENT_QUEST)
			{
				bot.setFragmentRestUntil(now + FRAGMENT_REST_MS);
			}
			events.add(new DecisionLog.Event(null, "Gave up the quest " + name + " at step " + (state.task() + 1) + ": still not done after " + minutes(stalled) + " of hunting on it"));
			return;
		}
		// FPC-586 (Nick): the hours already hunted on the step are its wait. It used to wait the whole flat quest timer (ClassQuestMinutes) on top, so a
		// second class quest that gave up after 3 hours of hunting took 6.
		events.add(new DecisionLog.Event(null, "Gave up walking the " + questKind(bot) + " " + name + " at step " + (state.task() + 1) + " (still not done after " + minutes(stalled) + " of hunting on it): finishes it now as if walked"));
		questAdvanced(bot, state, ColdQuest.skip(context.quests(), state, rewardWorth(bot, context, state.quests().isEmpty() ? 0 : state.quests().get(0))), context, events);
	}

	/**
	 * Whether a quest hunt's kills are drawn from its ground's mix instead of counted from real kills: the script spawns the monsters at the bot's feet ('H'),
	 * or no zone on the same land as their spawns is left to walk out from. Spawns that the zone nearest them does not reach (none of them live there, or it holds
	 * under half of them and its nearest spot is beyond the hunt radius) are walked to from that zone, and the bot hunts at them (questHome, FPC-583): the
	 * Trial of the Pilgrim's Black Willows stand 14,000 from the nearest zone, and a bot there killed nothing for hours.
	 * @param task a quest hunt
	 * @param catalog the zones
	 * @return whether its kills are drawn
	 */
	public static boolean questOnSpot(ColdQuest.Task task, ZoneCatalog catalog)
	{
		return questWayOf(task, catalog) != QuestScriptSpawns.Way.ORDINARY;
	}

	/**
	 * How a quest hunt is played where it is fought: its real spawns (ORDINARY), the quest script's spawns ('H' at the player's feet, or monsters with no spawn
	 * of their own: FPC-601), or real spawns across the water from every zone (TELEPORT: the walk is a swim). questOnSpot is every way but ORDINARY.
	 * @param task a quest hunt
	 * @param catalog the zones
	 * @return the way
	 */
	public static QuestScriptSpawns.Way questWayOf(ColdQuest.Task task, ZoneCatalog catalog)
	{
		final ColdQuest.Ground ground = task.ground();
		if ((ground == null) || (ground.kind() == 'H') || (ground.at() == null))
		{
			return QuestScriptSpawns.wayOf(ground, false, false);
		}
		final Zone zone = ColdQuest.zoneOf(catalog, ground);
		return QuestScriptSpawns.wayOf(ground, onlyScriptSpawned(ground), (zone != null) && zone.spots().stream().anyMatch(spot -> catalog.sameLand(spot, ground.at()))); // across the water the walk is a swim
	}

	/** What the quest scripts spawn (quest_script_spawns.tsv), set at start; empty until then, so these hunts stay cold. */
	private static volatile QuestScriptSpawns.Table _scriptSpawns = new QuestScriptSpawns.Table();

	/** @param table what the quest scripts spawn, or null for none known */
	public static void setScriptSpawns(QuestScriptSpawns.Table table)
	{
		_scriptSpawns = (table == null) ? new QuestScriptSpawns.Table() : table;
	}

	/**
	 * A quest hunt a live character plays itself (see {@link QuestScriptSpawns}).
	 * @param quest the quest
	 * @param task its task number
	 * @param way SPAWN or TELEPORT
	 * @param spawns what the script spawns for it (SPAWN)
	 * @param ground where the hunt is fought
	 */
	/** module.ini HotQuestSpawns: a live bot plays the quest hunts whose monsters a quest script spawns (True, the default); False keeps them cold. */
	static volatile boolean hotQuestSpawns = true;

	public record LiveHunt(int quest, int task, QuestScriptSpawns.Way way, List<QuestScriptSpawns.Spawn> spawns, ColdQuest.Ground ground)
	{
	}

	/**
	 * @param bot the bot
	 * @param context the world
	 * @return the hunt the bot is on when it is one a live character plays by spawning what the script spawns, or by going to its ground; null for an ordinary hunt,
	 *         and for one whose spawns the table does not know (those stay cold)
	 */
	public static LiveHunt liveHunt(ColdBot bot, Context context)
	{
		if (!hotQuestSpawns)
		{
			return null; // module.ini HotQuestSpawns = False: these hunts are played cold, as before
		}
		final ColdQuest.Task task = questHunt(bot, context);
		final ColdQuest.State state = (task == null) ? null : questState(bot, context);
		if ((task == null) || (state == null) || state.quests().isEmpty() || (context.catalog() == null))
		{
			return null;
		}
		final QuestScriptSpawns.Way way = questWayOf(task, context.catalog());
		final int quest = state.quests().get(0);
		final List<QuestScriptSpawns.Spawn> spawns = (way == QuestScriptSpawns.Way.SPAWN) ? _scriptSpawns.of(quest, task.number()) : List.of();
		if (!QuestScriptSpawns.live(way, spawns, bot.getParty() != 0L) || ((way == QuestScriptSpawns.Way.TELEPORT) && (ColdQuest.zoneOf(context.catalog(), task.ground()) == null)))
		{
			return null;
		}
		return new LiveHunt(quest, task.number(), way, spawns, task.ground());
	}

	/** Whether a monster type has a spawn in the world's spawn data, set from the server at start; every type counts as spawned until then (FPC-601). */
	private static volatile java.util.function.IntPredicate _spawned = id -> true;

	/** @param spawned whether a monster type has a spawn in the world's spawn data, or null for every type */
	public static void setSpawnedMonsters(java.util.function.IntPredicate spawned)
	{
		_spawned = (spawned == null) ? (id -> true) : spawned;
	}

	/**
	 * FPC-601: whether none of a quest hunt's monsters has a spawn of its own in the world (only the quest script puts them there). FPC-583 walked
	 * every hunt whose zone does not reach its point, so a bot on the Elven Oracle's lizardmen (spawned by the script beside Allana) searched an
	 * empty Windmill Hill for its three hours. Such a hunt is drawn where the bot hunts, as it was before FPC-583.
	 * @param ground a quest hunt's ground
	 * @return whether its monsters only ever come from the script
	 */
	static boolean onlyScriptSpawned(ColdQuest.Ground ground)
	{
		final java.util.function.IntPredicate spawned = _spawned;
		return !ground.counts().isEmpty() && ground.counts().keySet().stream().noneMatch(spawned::test);
	}

	/**
	 * Whether a quest hunt's zone reaches its monsters from its own spots (FPC-583): it holds at least half of their spawns (the ground's point is one of the
	 * spawns, not their middle, so such an area reaches them however far that one lies), or a spot stands within the hunt radius of the ground's point.
	 * Otherwise the bot walks out from the zone and hunts at the spawns.
	 * @param task a walked quest hunt
	 * @param zone the zone it maps to
	 * @return whether the zone's spots reach the monsters
	 */
	static boolean questZoneReaches(ColdQuest.Task task, Zone zone)
	{
		final ColdQuest.Ground ground = task.ground();
		if (zone.monsters().stream().noneMatch(m -> ground.counts().containsKey(m.npcId())))
		{
			return false;
		}
		final int total = ground.counts().values().stream().mapToInt(Integer::intValue).sum();
		final int held = zone.monsters().stream().filter(m -> ground.counts().containsKey(m.npcId())).mapToInt(m -> Math.max(1, m.count())).sum();
		if ((total > 0) && ((held * 2) >= total))
		{
			return true;
		}
		return zone.spots().stream().mapToDouble(spot -> spot.distance(ground.at())).min().orElse(Double.MAX_VALUE) <= org.l2jmobius.gameserver.managers.PhantomFightRules.LIVING_HUNT_RADIUS;
	}

	/** @return the way to the zone of the bot's quest hunt when it can pay it and does not avoid it after its deaths there, else null (it then hunts where the zone chooser puts it) */
	static ZoneChooser.Choice questWay(ColdBot bot, Town town, long now, Context context)
	{
		final ColdQuest.Task task = questHunt(bot, context);
		final Zone zone = (task == null) ? null : ColdQuest.zoneOf(context.catalog(), task.ground(), bot.getId());
		if ((zone == null) || bot.getRisk().avoids(zone.name(), zone.ground(), now) || questOutOfReach(bot.getLevel(), zone) || questTooStrong(bot.getLevel(), task))
		{
			return null;
		}
		final ZoneChooser.Choice way = ZoneChooser.route(zone, town, context.catalog(), freeTeleport(bot, context));
		return ((way != null) && (way.fee() <= bot.getAdena())) ? way : null;
	}

	/** @return the town nearest the NPC of a stop, which the bot walks from to the NPC (this one for an NPC the script spawns on the spot) */
	private static Town questTown(ColdQuest.Task step, Town town, Context context)
	{
		return (step.at() == null) ? town : context.catalog().nearestTown(step.at());
	}

	/**
	 * @return whether a bot that has just seen a quest NPC walks back to the town before its next stop: it stands farther from the town's shops than a bot walks
	 *         (escapeMinDistance), and the next stop is not an NPC of the same town, which it walks on to from where it stands
	 */
	static boolean walksBack(ColdBot bot, Town town, Context context)
	{
		final ColdQuest.Task next = questVisit(bot, context);
		return (point(bot).distance(shopsOf(town)) > context.travel().escapeMinDistance()) && ((next == null) || !questTown(next, town, context).name().equals(town.name()));
	}

	private static String questBlocker(ColdQuest.Task step, ColdBot bot, Town town, Context context)
	{
		final long cost = questCost(bot, context);
		if (cost > bot.getAdena())
		{
			return "needs " + DecisionLog.num(cost) + " adena for what " + step.npcName() + " is handed";
		}
		if (needsFateWeapon(bot, context))
		{
			return "waits for a B-grade weapon of Fate's Whisper's list (bought second-hand or ordered from a crafter)";
		}
		final Town target = (town == null) ? null : questTown(step, town, context);
		if (target == null)
		{
			return "no quest NPC it can reach";
		}
		return routeBlocker(context.catalog().townRoute(target, town), context.catalog().sameLand(town.arrival(), target.arrival()), "quest NPC", bot, town, context);
	}

	/**
	 * Walks to the NPC of the quest's next stop: in this town on foot, or through the gatekeepers (on foot when too poor) to the town nearest it, then on foot
	 * from there (a bot far from its town walked back first, see walksBack).
	 * @return whether it set off
	 */
	private static boolean visitQuestNpc(ColdBot bot, Town town, ColdQuest.Task step, long now, Context context, List<DecisionLog.Event> events)
	{
		final Town target = questTown(step, town, context);
		if (target == null)
		{
			return false;
		}
		final Point from = point(bot);
		if (target.name().equals(town.name()))
		{
			final Point to = (step.at() == null) ? from : new Point(step.at().x(), step.at().y(), step.at().z());
			final long walk = TravelLeg.walk(from, to, 0L, context.travel().moveSpeed()).durationMs();
			long stay = context.travel().errandStopMs();
			String fished = "";
			if (step.fish() > 0)
			{
				// The trip is played now and its time is the stay; the fish is the stop's gift on arrival. Lures are paid now, one a cast.
				// shortcut: a bot whose purse runs out of lures before the fish bites does not set off (it tries again on a later visit) instead of fishing
				// and coming back empty; upgrade by letting a stop end without its gift.
				final ColdFishing.Trip trip = fishFor(step.fish(), (int) Math.min(Integer.MAX_VALUE, bot.getAdena() / _lurePrice), context.random());
				if ((trip == null) || trip.caught().isEmpty())
				{
					events.add(new DecisionLog.Event(null, "Cannot fish up item " + step.fish() + " for the " + questKind(bot) + " " + ColdQuest.name(context.quests(), questState(bot, context)) + ((trip == null) ? " (no fish table, or no fish of the server is that item)" : (": " + trip.casts() + " lures, all it can pay for, were not enough"))));
					return false;
				}
				final long paid = trip.casts() * _lurePrice;
				bot.setAdena(bot.getAdena() - paid);
				EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, town.name(), paid);
				stay = trip.ms();
				fished = ": fishes it in " + trip.casts() + " casts (" + DecisionLog.num(paid) + " adena of lures, about " + minutes(trip.ms()) + ")";
			}
			bot.setActivity(CLASS_MASTER);
			bot.setLeg(new TravelLeg(from, to, now, now + walk + stay));
			events.add(new DecisionLog.Event(null, "Heads to " + step.npcName() + " for the " + questKind(bot) + " " + ColdQuest.name(context.quests(), questState(bot, context)) + (((walk > 0L) ? (" (about " + minutes(walk) + ")") : "")) + fished));
			return true;
		}
		final ZoneCatalog.Route route = context.catalog().townRoute(target, town);
		if (gatekeeperHop(bot, town, route, "quest NPC", now, context, events))
		{
			return true;
		}
		if (context.catalog().sameLand(town.arrival(), target.arrival()))
		{
			final TravelLeg walk = TravelLeg.walk(from, shopsOf(target), now, travelSpeed(bot, context.travel().moveSpeed()));
			bot.setTown(target.name());
			bot.setActivity(WALKING_TO_TOWN);
			bot.setLeg(walk);
			events.add(new DecisionLog.Event(null, ((route == null) ? "No gatekeeper reaches " : ("Cannot afford the gatekeepers (" + DecisionLog.num(route.fee()) + " adena) to ")) + target.name() + ", so runs to " + step.npcName() + " there (about " + minutes(walk.durationMs()) + ")"));
			return true;
		}
		return false;
	}

	/**
	 * At the class master with the quest taken: the runner walks the quest script's steps when every quest of the change is modelled, otherwise the flat timer
	 * runs and the decision log says why.
	 * @return whether the runner took the quest
	 */
	private static boolean startQuestRun(ColdBot bot, ClassPath.Quest quest, String where, Context context, List<DecisionLog.Event> events)
	{
		if (context.quests() == null)
		{
			return false;
		}
		final String timer = context.quests().timerReason(bot.getClassId(), quest.target());
		final ColdQuest.State state = (timer == null) ? ColdQuest.begin(context.quests(), bot.getClassId(), quest.target()) : null;
		if (state == null)
		{
			events.add(new DecisionLog.Event(null, "The quest for " + ClassPath.name(quest.target()) + " runs on the flat timer: " + timer));
			return false;
		}
		bot.setQuestRun(state.encode());
		bot.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, quest.target(), 0L));
		events.add(new DecisionLog.Event(null, "Took the quests for " + ClassPath.name(quest.target()) + " from the class master in " + where + ": " + ColdQuest.name(context.quests(), state) + " and " + (state.quests().size() - 1) + " more"));
		return true;
	}

	/** @return the adena the bot pays at its quest stop for bought materials (pet_quests.tsv's adena column), 0 for none */
	static long questCost(ColdBot bot, Context context)
	{
		final ColdQuest.State state = questState(bot, context);
		if ((state == null) || state.finished())
		{
			return 0L;
		}
		final ColdQuest.Task task = ColdQuest.current(context.quests(), state);
		final long fate = (_fateWeaponSink && fateWeaponStep(state, task)) ? FATE_WEAPON_PRICE : 0L; // Q234WeaponSink: the weapon's price, held for and paid like any stop's cost
		return ((task != null) && (task.fish() > 0)) ? 0L : (context.quests().cost(state.quests().get(0), state.task()) + fate); // a fishing stop pays its lures as it casts (visitQuestNpc), nothing is held for it
	}

	/** At a quest NPC: does the stop (items handed over and taken, the reward on the last one). @return whether it was a quest stop */
	static boolean finishQuestVisit(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final ColdQuest.State state = questState(bot, context);
		final ColdQuest.Task step = questVisit(bot, context);
		if (step == null)
		{
			return false;
		}
		final boolean fateWeapon = fateWeaponStep(state, step);
		final long cost = (step.fish() > 0) ? 0L : questCost(bot, context); // a fishing stop paid its lures when it set off (with Q234WeaponSink, Q234's weapon price is in it)
		if (fateWeapon && !_fateWeaponSink)
		{
			// Q234's last stop takes a B-grade weapon of the script's list: one the bot owns, else one bought second-hand here; else it orders one from a gear crafter (wishFor) and comes back.
			int weapon = heldFateWeapon(bot);
			if ((weapon == 0) && (context.storage() != null) && (bot.getTown() != null))
			{
				weapon = context.storage().buyFromTrader(bot, bot.getTown(), FATE_WEAPONS);
				if (weapon != 0)
				{
					events.add(new DecisionLog.Event(null, "Bought item " + weapon + " second-hand in " + bot.getTown() + " to hand to " + step.npcName()));
				}
			}
			if (weapon == 0)
			{
				events.add(new DecisionLog.Event(null, "Saw " + step.npcName() + " for Fate's Whisper but has no B-grade weapon of the quest's list to hand over: it orders one from a crafter"));
				return true;
			}
			bot.getItems().remove(weapon, 1L);
		}
		if (cost > bot.getAdena())
		{
			events.add(new DecisionLog.Event(null, "Saw " + step.npcName() + " for the " + questKind(bot) + " " + ColdQuest.name(context.quests(), state) + " but cannot pay the " + DecisionLog.num(cost) + " adena of what it is handed"));
			return true;
		}
		if (cost > 0L)
		{
			bot.setAdena(bot.getAdena() - cost); // shortcut: the materials are paid at their shop price on the spot, not bought on a grocer trip
			EconomyLedger.get().money(EconomyLedger.Flow.CRAFT_MATERIALS, bot, (bot.getTown() == null) ? "" : bot.getTown(), cost);
		}
		events.add(new DecisionLog.Event(null, "Saw " + step.npcName() + " for the " + questKind(bot) + " " + ColdQuest.name(context.quests(), state) + ((cost > 0L) ? (" (paid " + DecisionLog.num(cost) + " adena for the materials)") : "")));
		questAdvanced(bot, state, ColdQuest.visit(context.quests(), state, rewardWorth(bot, context, state.quests().isEmpty() ? 0 : state.quests().get(0))), context, events);
		return true;
	}

	/**
	 * The kills of a span of the quest's hunt: each rolls the script's drop chance (ColdQuest.kills).
	 * @param bot the bot (hunting the quest's monsters)
	 * @param killed the npc ids it killed
	 * @param context the world
	 * @param events receives the decisions made
	 */
	public static void questKills(ColdBot bot, List<Integer> killed, Context context, List<DecisionLog.Event> events)
	{
		final ColdQuest.State state = questState(bot, context);
		if ((state != null) && !killed.isEmpty())
		{
			final ColdQuest.Advance step = ColdQuest.kills(context.quests(), state, killed, context.random(), rewardWorth(bot, context, state.quests().isEmpty() ? 0 : state.quests().get(0)));
			if (step.state().finished() || (step.state().task() != state.task()))
			{
				events.add(new DecisionLog.Event(null, "Has what the quest " + ColdQuest.name(context.quests(), state) + " asks of the hunt"));
			}
			questAdvanced(bot, state, step, context, events);
		}
	}

	/**
	 * Keeps the place the runner reached and gives what a finished quest gives. The experience levels the bot like the raid's does (ColdProgression.resolve,
	 * several levels at once); its skills and next class change are found by the errands that read its level.
	 */
	private static void questAdvanced(ColdBot bot, ColdQuest.State before, ColdQuest.Advance step, Context context, List<DecisionLog.Event> events)
	{
		if (bot.getQuest() == null)
		{
			if (petInProgress(bot))
			{
				petAdvanced(bot, before, step, context, events);
			}
			else
			{
				sideAdvanced(bot, before, step, context, events);
			}
			return;
		}
		bot.setQuestRun(paidAdena(bot, step, null).state().encode());
		rewardExp(bot, before, step, context, events);
		if (step.state().finished())
		{
			bot.setQuest(new ClassPath.Quest(ClassPath.Stage.RETURN, bot.getQuest().target(), 0L));
			events.add(new DecisionLog.Event(null, "Finished the quests for " + ClassPath.name(bot.getQuest().target()) + ". Needs to hand them in to a class master"));
		}
	}

	/**
	 * The reward's adena (57 in reward_items, as the Sagas' 5,000,000, at RateQuestRewardAdena) is money, not a quest item: paid to the bot (a hot bot's live character is given it).
	 * @return the step with the adena out of its bag
	 */
	private static ColdQuest.Advance paidAdena(ColdBot bot, ColdQuest.Advance step, ColdQuest.Data quests)
	{
		final long adena = (step.done() == 0) ? 0L : ((quests == null) ? ColdQuest.rewardItem(57, step.state().bag().getOrDefault(57, 0)) : quests.rewarded(step.done(), 57, step.state().bag().getOrDefault(57, 0))); // giveAdena(..., true): RateQuestRewardAdena
		if (adena <= 0L)
		{
			return step;
		}
		final Map<Integer, Integer> bag = new HashMap<>(step.state().bag());
		bag.remove(57);
		if (bot.isHotLock())
		{
			bot.holdQuestItem(57, adena); // the live character takes it (HotColdHandoff) and the next capture reads it back
		}
		else
		{
			bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + adena));
			EconomyLedger.get().money(EconomyLedger.Flow.QUEST_REWARDS, bot, (bot.getTown() == null) ? "" : bot.getTown(), adena);
		}
		return new ColdQuest.Advance(new ColdQuest.State(step.state().quests(), step.state().task(), bag), step.exp(), step.sp(), step.done());
	}

	/**
	 * A side quest's place; its last task pays the reward: experience, SP, adena and the reward items at the server's quest reward rates, used the way a
	 * starter quest's are (potions, shots and arrows to its supplies, better gear worn, the rest into its bag), and a one-time quest is marked done.
	 */
	static void sideAdvanced(ColdBot bot, ColdQuest.State before, ColdQuest.Advance step, Context context, List<DecisionLog.Event> events)
	{
		if (step.done() == 0)
		{
			bot.setSideRun(step.state().encode());
			return;
		}
		paidAdena(bot, step, context.quests());
		rewardExp(bot, before, step, context, events);
		if (step.done() == Q_NOBLESSE)
		{
			bot.setNoble(true);
			events.add(new DecisionLog.Event(null, "Becomes a noble"));
		}
		// The bag items the script takes at its hand-in (the runner only takes from the quest's own bag).
		final Map<Integer, Long> handedIn = (step.done() == Q_MIMIR) ? Map.of(PURE_SILVER, 1L, STAR_OF_DESTINY, 1L) : (step.done() == POSSESSOR[0][0]) ? Map.of(LUNARGENT, 5L, HELLFIRE_OIL, 1L) : Map.of();
		handedIn.forEach((itemId, count) -> bot.getItems().remove(itemId, Math.min(count, bot.getItems().held().getOrDefault(itemId, 0L))));
		final int points = (bot.getClanId() == 0L) ? 0 : questReputation(step.done(), context.random());
		if (points > 0)
		{
			// The clan reputation quests' real reward (Q508 to Q510: the script's addReputationScore), which the reward columns do not hold.
			_clanReputation.accept(bot, points);
			events.add(new DecisionLog.Event(null, "Earned its clan " + points + " reputation"));
		}
		final Map<Integer, Long> items = new TreeMap<>();
		final ColdQuest.Reward given = context.quests().forClass(step.done(), new ColdQuest.Reward(step.reward(), 0L, 0L), LivingSupplies.isMystic(bot.getClassId())); // a mystic's shots and staff, as the script's isMageClass gives them
		for (Map.Entry<Integer, Integer> item : given.items().entrySet()) // the reward it got (the best of a choice)
		{
			if ((item.getKey() == 57) || (item.getValue() <= 0))
			{
				continue;
			}
			final long count = (item.getKey() == DimensionalRifts.FRAGMENT) ? item.getValue() : context.quests().rewarded(step.done(), item.getKey(), item.getValue()); // fragments are drops in the script (no quest reward rate)
			if (count > 0L)
			{
				items.put(item.getKey(), count);
			}
		}
		final List<QuestBook.Reward> newbie = newbiePayable(bot, step.done()); // the beginner shots, once or twice a bot (the starter book's rule)
		for (QuestBook.Reward shots : newbie)
		{
			items.merge(shots.itemId(), shots.rated() ? ColdQuest.rewardItem(shots.itemId(), shots.count()) : shots.count(), Long::sum);
		}
		if (!newbie.isEmpty())
		{
			bot.getQuests().newbiePaid();
		}
		if (step.done() == REPENT_QUEST)
		{
			repented(bot, context, events);
		}
		bot.addQuestDone(step.done()); // a repeatable one too: a later quest may need it done (Side.after); Side.allows still lets a repeatable be taken again
		bot.setSideRun(null);
		if (items.isEmpty())
		{
			return;
		}
		if (bot.isHotLock())
		{
			items.forEach((itemId, count) -> bot.holdQuestItem(itemId, count)); // the live character takes them (HotColdHandoff)
			events.add(new DecisionLog.Event(null, "The quest " + ColdQuest.name(context.quests(), before) + " gave " + items.size() + " kinds of items"));
			return;
		}
		final RewardItems sorted = sortReward(bot, items, context);
		final String used = String.join(", ", sorted.used());
		final Map<Integer, Long> kept = merge(sorted.bag(), sorted.pieces());
		final List<String> listed = new ArrayList<>();
		kept.forEach((itemId, count) -> listed.add(count + " x item " + itemId));
		final String things = kept.isEmpty() ? "" : ((used.isEmpty() ? "" : " and ") + ((context.storage() == null) ? String.join(", ", listed) : describe(kept, context.storage())));
		events.add(new DecisionLog.Event(null, "The quest " + ColdQuest.name(context.quests(), before) + " gave " + used + things));
		takeReward(bot, sorted, context, events);
	}

	/** Gives a finished quest's experience and SP: levels the bot like the raid's does (several levels at once), or holds them for a hot bot's live character. */
	private static void rewardExp(ColdBot bot, ColdQuest.State before, ColdQuest.Advance step, Context context, List<DecisionLog.Event> events)
	{
		if (step.done() != 0)
		{
			if (bot.isHotLock())
			{
				bot.holdQuestReward(step.exp(), step.sp()); // the live character takes it (HotColdHandoff) and the next capture reads it back: the row is not given it too
			}
			else
			{
				final int level = bot.getLevel();
				final ColdProgression.Progress progress = (context.expToNext() == null) ? new ColdProgression.Progress(level, bot.getExpIntoLevel() + ColdQuest.rewardExp(step.exp())) : ColdProgression.resolve(level, bot.getExpIntoLevel() + ColdQuest.rewardExp(step.exp()), 1L, context.maxLevel(), context.expToNext(), l -> 0L);
				bot.setLevel(progress.level());
				bot.setExpIntoLevel(progress.expIntoLevel());
				if (progress.level() > level)
				{
					events.add(new DecisionLog.Event(null, "Reached level " + progress.level() + ((progress.level() - level > 1) ? (" (up " + (progress.level() - level) + " levels)") : "") + " from the quest"));
				}
				bot.setSp(Math.min(ColdEconomy.MAX_ADENA, bot.getSp() + ColdQuest.rewardSp(step.sp()))); // the server gives quest SP whatever the bot's skill training
			}
			events.add(new DecisionLog.Event(null, "Finished the quest " + ColdQuest.name(context.quests(), before) + ": " + DecisionLog.num(ColdQuest.rewardExp(step.exp())) + " experience, " + DecisionLog.num(ColdQuest.rewardSp(step.sp())) + " SP"));
		}
	}

	/**
	 * The pet quest's place; the last stop gives the pet's item: the Wolf Collar, or a Dragonflute rolled as Mimyu does for Shamhai's egg without Fairy Dust
	 * (Q00420_LittleWing.java: Wind 85%, Star 15%). A hot bot's live character takes it (HotColdHandoff) and the next capture reads it back.
	 */
	private static void petAdvanced(ColdBot bot, ColdQuest.State before, ColdQuest.Advance step, Context context, List<DecisionLog.Event> events)
	{
		if (step.done() == 0)
		{
			bot.setPetRun(step.state().encode());
			return;
		}
		if (step.done() == 421)
		{
			striderSwap(bot, events);
			bot.setPetRun(PET_DONE);
			return;
		}
		final int item = BABY_QUESTS.containsKey(step.done()) ? BABY_QUESTS.get(step.done()) : (step.done() != 420) ? 2375 : (context.random().nextInt(100) < 85) ? 3500 : 3501;
		bot.setPetRun(PET_DONE);
		if (bot.isHotLock())
		{
			bot.holdQuestItem(item);
		}
		else
		{
			bot.getItems().takeIn(item, 1L);
		}
		events.add(new DecisionLog.Event(null, "Finished the pet quest " + ColdQuest.name(context.quests(), before) + ": got " + ((item == 2375) ? "a Wolf Collar" : (item == 3500) ? "a Dragonflute of Wind" : (item == 6648) ? "a Baby Buffalo Panpipe" : (item == 6649) ? "a Baby Cougar Chime" : (item == 6650) ? "a Baby Kookaburra Ocarina" : "a Dragonflute of Star")));
	}

	/**
	 * Q421's last stop: Mimyu takes the Dragonflute and gives the Dragon Bugle of its id + 922 (Q00421: giveItems(i + 922) at the flute's enchant level, the pet's
	 * level), and the pet keeps its level and experience (the row's pet text is untouched). A hot bot's live character is swapped by HotColdHandoff
	 * (the bugle is held for it; it takes the flute out); the next capture reads both back.
	 * Hot: the quest is marked done only when the live swap succeeds (giveQuestReward, right after advance); a missing live flute leaves it undone, so it may start again.
	 * shortcut: the strider is no fighting pet in the model (it is a mount, it earns nothing more), its level and experience stay as they were, upgrade if mounts ever matter.
	 */
	private static void striderSwap(ColdBot bot, List<DecisionLog.Event> events)
	{
		final int flute = fluteOf(bot);
		if (flute == 0)
		{
			return; // the flute is gone (the script curses a bot that changed flutes): nothing to swap
		}
		final int bugle = flute + 922;
		bot.getItems().remove(flute, 1L); // the row is swapped at once either way, so the quest cannot start again in this same advance
		bot.getItems().takeIn(bugle, 1L);
		if (bot.isHotLock())
		{
			bot.holdQuestItem(bugle); // HotColdHandoff.giveQuestReward does the live swap, marks Q421 done and logs it only when it really happens; if the live flute is missing the next capture drops the bugle again
			return;
		}
		bot.addQuestDone(421);
		events.add(striderEvent(bugle));
	}

	/** @return the decision log line for the swap to this bugle */
	public static DecisionLog.Event striderEvent(int bugle)
	{
		return new DecisionLog.Event(null, "Finished Little Wing's Big Adventure: the hatchling became a " + ((bugle == 4422) ? "Wind" : (bugle == 4423) ? "Star" : "Twilight") + " Strider");
	}

	/** At the class master: takes the quest, or hands it in and changes class. */
	static void finishClassMaster(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final ClassPath.Quest quest = bot.getQuest();
		if ((quest == null) || !quest.needsMaster())
		{
			return;
		}
		final String where = (bot.getTown() == null) ? "town" : bot.getTown();
		if (classChangeAtMaster && !ClassPath.due(bot.getClassId(), bot.getLevel()))
		{
			return; // set out early (a second class quest from level 36) before the switch: no change below the level
		}
		if ((quest.stage() == ClassPath.Stage.TAKE) && !classChangeAtMaster)
		{
			if (startQuestRun(bot, quest, where, context, events))
			{
				return;
			}
			final long[] questMs = context.classQuestMs();
			final int tier = Math.max(0, Math.min(questMs.length - 1, ClassPath.tier(bot.getClassId())));
			final long huntMs = questMs[tier];
			if (huntMs > 0)
			{
				bot.setQuest(new ClassPath.Quest(ClassPath.Stage.HUNT, quest.target(), now + huntMs));
				events.add(new DecisionLog.Event(null, "Took the quest for " + ClassPath.name(quest.target()) + " from the class master in " + where + ". Hunts for it for about " + minutes(huntMs)));
				return;
			}
		}
		if (changeWaits(bot, quest))
		{
			events.add(new DecisionLog.Event(null, "Has the quests for " + ClassPath.name(quest.target()) + " done but changes class at level " + changeLevel(bot)));
			return;
		}
		final long fee = classChangeFee(bot);
		if (fee > 0L)
		{
			if (bot.getAdena() < fee)
			{
				events.add(new DecisionLog.Event(null, "Cannot pay the class master's fee of " + fee + " adena for " + ClassPath.name(quest.target()) + " yet: hunts for it"));
				return;
			}
			bot.setAdena(bot.getAdena() - fee);
			events.add(new DecisionLog.Event(null, "Paid the class master " + fee + " adena for the change to " + ClassPath.name(quest.target())));
		}
		final int tierBefore = ClassPath.tier(bot.getClassId());
		bot.setClassId(quest.target());
		dropHennas(bot, context, events);
		bot.setQuest(null);
		bot.setQuestRun(null);
		events.add(new DecisionLog.Event(null, "Became a " + ClassPath.name(quest.target()) + " at the class master in " + where));
		// What the class master's script hands over with the change: shadow weapon coupons, D at the first and C at the second.
		final int coupon = (tierBefore == 0) ? COUPON_D : ((tierBefore == 1) ? COUPON_C : 0);
		if (coupon != 0)
		{
			bot.getItems().takeIn(coupon, COUPONS_PER_CLASS_CHANGE);
			events.add(new DecisionLog.Event(null, "Got " + COUPONS_PER_CLASS_CHANGE + " Shadow Item Exchange Coupons: " + ((coupon == COUPON_D) ? "D" : "C") + " Grade from the class master"));
		}
	}

	/**
	 * @param classId a class id
	 * @return whether the class is in the server's BEGINNER_MAGE category (CategoryData.xml ids 10-17, 25-30, 38-43)
	 */
	static boolean isBeginnerMage(int classId)
	{
		return ((classId >= 10) && (classId <= 17)) || ((classId >= 25) && (classId <= 30)) || ((classId >= 38) && (classId <= 43));
	}

	private static int[] newbieSet(int classId, int level)
	{
		final List<Integer> ids = new ArrayList<>();
		for (int[] buff : isBeginnerMage(classId) ? NEWBIE_MAGE : NEWBIE_FIGHTER)
		{
			if ((level >= buff[1]) && (level <= buff[2]))
			{
				ids.add(buff[0]);
			}
		}
		return ids.stream().mapToInt(Integer::intValue).toArray();
	}

	/**
	 * What the Newbie Guide's support magic gives (the server's SupportMagic bypass).
	 * @param classId the bot's class
	 * @param level the bot's level
	 * @return the skill ids it would be given, none outside levels 8-25 or after the 3rd class transfer (and none at level 25 itself)
	 */
	public static int[] newbieBuffs(int classId, int level)
	{
		return (level < NEWBIE_FROM_LEVEL) || (level > NEWBIE_TO_LEVEL) || (ClassPath.tier(classId) >= 3) ? new int[0] : newbieSet(classId, level);
	}

	/**
	 * @param bot the bot
	 * @param now the time
	 * @return the Newbie Helper's buffs it has on now: the set for the level it was buffed at, until they end (none after that)
	 */
	public static int[] activeNewbieBuffs(ColdBot bot, long now)
	{
		return (now < bot.getNewbieBuffUntil()) ? newbieSet(bot.getClassId(), bot.getNewbieBuffLevel()) : new int[0];
	}

	/**
	 * @param bot the bot
	 * @param now the time
	 * @return whether the Newbie Guide has buffs for it and its last ones end within the next span
	 */
	public static boolean newbieDue(ColdBot bot, long now)
	{
		return newbieGuideOpen && (newbieBuffs(bot.getClassId(), bot.getLevel()).length > 0) && (bot.getNewbieBuffUntil() <= (now + NEWBIE_SPAN_MS));
	}

	/**
	 * Why this bot wants the Newbie Helper's buffs, for the planner: it is due and a guide is within reach (a free way, or the
	 * gatekeepers' fees and the reserve in its purse). A bot that cannot get there has no errand and keeps hunting.
	 * @return the reason, or null
	 */
	static String newbieErrand(ColdBot bot, Town town, long now, Context context)
	{
		if (!newbieDue(bot, now) || (town == null))
		{
			return null;
		}
		final ZoneCatalog.Route route = context.catalog().guideRoute(town);
		final boolean reachable = (route != null) && (freeTeleport(bot, context) || ((route.fee() + context.supply().reserveFloor()) <= purse(bot, context)));
		return reachable ? ("get the Newbie Helper's buffs at level " + bot.getLevel()) : null;
	}

	/**
	 * Walks to the Newbie Guide in this town, or takes the gatekeeper to the nearest town with one (its errands run again there).
	 * @return whether it set off
	 */
	static boolean visitGuide(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		if (!newbieDue(bot, now))
		{
			return false;
		}
		final Point guide = town.newbieGuide();
		if (guide == null)
		{
			return gatekeeperHop(bot, town, context.catalog().guideRoute(town), "Newbie Guide", now, context, events);
		}
		final Point from = point(bot);
		final long walk = TravelLeg.walk(from, guide, 0L, context.travel().moveSpeed()).durationMs();
		bot.setActivity(NEWBIE_GUIDE);
		bot.setLeg(new TravelLeg(from, guide, now, now + walk + context.travel().errandStopMs()));
		return true;
	}

	/** @return the adena a gambler may stake: what is above its operating reserve */
	static long gamblingSpare(ColdBot bot, Context context)
	{
		return SupplyPlanner.spendable(bot.getAdena(), SupplyPlanner.reserve(bot.getLevel(), bot.getAdena(), context.supply()));
	}

	/**
	 * A gambler with a race to bet on or a finished race's ticket to claim rides the town gatekeeper's free ride to the Monster
	 * Race Track and walks to the Race Manager ({@link BotRace}); the bet or the claim is made there, see {@link #finishRaceTrack}.
	 * @return whether it set off
	 */
	static boolean raceTrip(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		if (!BotRace.wantsTrip(bot, town.name(), gamblingSpare(bot, context), now, context.random(), events))
		{
			return false;
		}
		final Point from = BotRace.ARRIVAL;
		final long walk = TravelLeg.walk(from, BotRace.MANAGER, 0L, context.travel().moveSpeed()).durationMs();
		moveTo(bot, from);
		bot.setActivity(RACE_TRACK);
		bot.setLeg(new TravelLeg(from, BotRace.MANAGER, now, now + walk + context.travel().errandStopMs()));
		events.add(new DecisionLog.Event(null, "Took the " + town.name() + " gatekeeper (free) to the Monster Race Track"));
		return true;
	}

	/** At the Race Manager: claims and bets (see {@link BotRace#atManager}), then rides back to the town it left; its errands run again on arrival. */
	static void finishRaceTrack(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final Town town = context.catalog().town(bot.getTown());
		if (town == null)
		{
			bot.setLeg(null);
			bot.setActivity(HUNTING);
			return;
		}
		BotRace.atManager(bot, town.name(), gamblingSpare(bot, context), now, context.random(), events);
		bot.setRaceBack(true);
		bot.setActivity(TO_TOWN);
		bot.setLeg(TravelLeg.stay(point(bot), now, context.travel().escapeCastMs()));
		events.add(new DecisionLog.Event(null, "Rode back to " + town.name() + " from the Race Manager (free)"));
	}

	/**
	 * A raid member with no Newbie Helper buffs on fetches them before it sets off (FPC-571, owner's call): the raid planned it with them on
	 * (LivingPopulationRaidRuntime.raidTable). None past the level the guide buffs.
	 */
	static void newbieBuffsForRaid(ColdBot bot, long now, List<DecisionLog.Event> events)
	{
		if (ColdLife.newbieGuideOpen && (newbieBuffs(bot.getClassId(), bot.getLevel()).length > 0) && (activeNewbieBuffs(bot, now).length == 0))
		{
			bot.setNewbieBuff(now + NEWBIE_BUFF_MS, bot.getLevel());
			events.add(new DecisionLog.Event(null, "Got the Newbie Helper's buffs before the raid"));
		}
	}

	/** At the Newbie Guide: the buffs last an hour, for the level it has now. */
	static void finishNewbieGuide(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		if (newbieBuffs(bot.getClassId(), bot.getLevel()).length > 0)
		{
			bot.setNewbieBuff(now + NEWBIE_BUFF_MS, bot.getLevel());
			events.add(new DecisionLog.Event(null, "Got the Newbie Helper's buffs in " + bot.getTown()));
		}
	}
}
