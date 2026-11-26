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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.l2jmobius.gameserver.managers.PhantomCombatActions;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.targets.TargetType;
import org.l2jmobius.gameserver.model.stats.Formulas;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.model.actor.enums.npc.DropType;

/**
 * Cold bot sim 4.0, section 10: a cold party of living bots spends its span fight by fight on real monsters, each fight settled for the whole party at
 * once from the members' own matchup tables (step 2), never played out.
 * <ul>
 * <li>Picking: the party's first fighter picks the monster the way the solo hunter does ({@link ColdLoop}); with a pack verdict it pulls the free
 * monsters by its prey, and each member fights the pack with its own pack fight (its area skills hit them all), or the pulled ones in turn.</li>
 * <li>Damage: the members' rates add up (each member's fight against the monster: one monster per fight length), so the fight lasts one over the sum;
 * supports (healers and buffers, PhantomManager.PartyRole) do not swing, except the Warcryer line, as the hot party AI. Each swinging member pays the
 * MP, shots and reagents of its share, and its servitor's crystals (and a new servitor when the monster killed it).</li>
 * <li>Taking: the monster hits the member holding its hate (the party's tank, LivingSupplies.isTank, else the top damage dealer) at that member's own
 * rate against it; the joiners still standing hit it too; the monster's area skills hit every member at each member's own defences.</li>
 * <li>Support: the healers heal the hate holder first, then the most hurt, with their best heal for others (cast for real on the patient's body to
 * read what it gives), as often as cast time, reuse and MP allow; a cure stops a DoT at the healer's next decision; between fights the healers top the
 * members up to 85% HP above the caster's MP floor; after a fight a member with a resurrection raises the fallen (the server's revive HP/MP, the
 * experience the skill gives back). Every cast is paid and the party waits for the casts.</li>
 * <li>Deaths: every member hit rolls its death on what got through ({@link ColdMatchup#deathChance}, drinking its own potions); when the hate holder
 * falls, what the monster still had to do passes to the next tank, else the sturdiest fighter, else the one dealing the most damage.</li>
 * <li>Rewards: a survived fight kills every monster in it for real; experience and SP by the server's party rules (bonus for the size, split by level
 * squared, BotParties.expShare, at the party's highest level; a pet or servitor takes its share); each drop to a living member at random, adena
 * split; the best spoiler sweeps.</li>
 * <li>Buffs and rest: the buffs the members give each other are on their bodies (the manager builds their tables with them), the giver paying each
 * round; each member's own kept self buffs are recast as they run out (their MP, items and time, the party waiting for the slowest); the party rests
 * together at the spot's rest point until every member is back up, and walks at the slowest member's pace.</li>
 * </ul>
 * shortcut: any cure stops any DoT, and holds are not cured (they are in the member's fight time); a member fights a pulled pack in turn when it has
 * no pack fight of its own; the Life Cubic's heals out of a fight are the solo hunter's only.
 */
public final class ColdParty
{
	/** The hot hunter's decision pace: a healer casts at most one heal a second. */
	private static final long DECISION_MS = 1000;
	/** The party AI's caster MP floor (PhantomPartyManager.CASTER_MIN_MP): below it a caster stops casting and rests. */
	private static final int CASTER_REST_MP = 20;

	/**
	 * A member going in.
	 * @param table its matchup table on its body (with the party's buffs on it)
	 * @param start where and how it starts (the leader's position and spot are the party's)
	 * @param classId its class
	 * @param support a healer or buffer (does not swing unless it is of the Warcryer line)
	 * @param buffMp the MP one round of the buffs it gives the others costs (0 when it gives none)
	 * @param buffMs the cast time of that round, which the party waits through
	 * @param buffEveryMs how often the round is cast again (its shortest buff's duration)
	 * @param unshot its table with no shots charged (the same buffs), fought from once the shots it started with are spent; null to keep its table
	 */
	public record Member(ColdMatchup table, ColdLoop.Start start, int classId, boolean support, double buffMp, long buffMs, long buffEveryMs, java.util.function.Supplier<ColdMatchup> unshot)
	{
		public Member(ColdMatchup table, ColdLoop.Start start, int classId, boolean support)
		{
			this(table, start, classId, support, 0, 0, 0, null);
		}

		public Member(ColdMatchup table, ColdLoop.Start start, int classId, boolean support, double buffMp, long buffMs, long buffEveryMs)
		{
			this(table, start, classId, support, buffMp, buffMs, buffEveryMs, null);
		}
	}

	private ColdParty()
	{
	}

	/** A member while the hunt runs. */
	private static final class Sit
	{
		final Member member;
		final Player body;
		final double maxHp;
		final double maxMp;
		final double hpRegen;
		final double mpRegen;
		final double speed;
		final boolean swings;
		final boolean tank;
		final Map<Integer, Integer> kills = new HashMap<>();
		final Map<Integer, Long> drops = new HashMap<>();
		final Map<Integer, Double> items = new HashMap<>(); // reagents its casts used
		final List<Double> revives = new ArrayList<>(); // the experience percent each raise gave back
		ColdRotation.Fight last;
		ColdMatchup table; // its fights' table: the member's, or the uncharged one once its shots are spent
		boolean charged; // it fights from a table with shots it may run out of
		int crystalItem;
		double crystals; // its servitor's crystals used
		double hp;
		double mp;
		double exp;
		double sp;
		long potions;
		long shots;
		double shotsUsed;
		long wanted;
		boolean died;

		Sit(Member member)
		{
			this.member = member;
			body = member.table().body();
			maxHp = body.getMaxHp();
			maxMp = body.getMaxMp();
			hpRegen = Formulas.calcHpRegen(body) / ColdLoop.REGEN_TICK_S;
			mpRegen = Formulas.calcMpRegen(body) / ColdLoop.REGEN_TICK_S;
			speed = Math.max(1, body.getRunSpeed());
			swings = BotParties.swings(member.classId(), member.support());
			tank = LivingSupplies.isTank(member.classId());
			hp = Math.min(maxHp, member.start().hp());
			mp = Math.min(maxMp, member.start().mp());
			potions = member.start().potions();
			shots = member.start().shots();
			table = member.table();
			charged = (member.unshot() != null) && (shots > 0);
		}

		void regen(long ms, double factor)
		{
			hp = Math.min(maxHp, hp + (hpRegen * factor * (ms / 1000.0)));
			mp = Math.min(maxMp, mp + (mpRegen * factor * (ms / 1000.0)));
		}

		boolean low()
		{
			return ((hp * 100) < (ColdLoop.SIT_HP * maxHp)) || ((mp * 100) < (ColdLoop.SIT_MP * maxMp));
		}
	}

	/**
	 * The party's start with the quest monsters of every member first, not only the leader's (FPC-560): the party's targets are picked from the
	 * leader's start, so a member on a class quest hunt in a party led by a bot that was not on one almost never met its quest monsters (22 of 27
	 * Palus Knights, 17 of 23 Elven Knights and 14 of 15 Warriors ran out the walked quest's three hours, mostly in parties). A party helps its
	 * members' quests, as players do. A leader with no quest hunt of its own also takes that member's home (FPC-583), so the party walks out to quest
	 * monsters that stand away from the zone's spots.
	 * @param start the leader's start
	 * @param members the members
	 * @return the start the party picks from
	 */
	public static ColdLoop.Start questPrefer(ColdLoop.Start start, List<Member> members)
	{
		Set<Integer> prefer = null;
		ColdLoop.Start home = start; // FPC-583: a leader with no quest hunt of its own hunts where the first member's quest hunt starts (at its monsters)
		for (Member member : members)
		{
			final Set<Integer> own = member.start().prefer();
			if (!own.isEmpty() && !start.prefer().containsAll(own))
			{
				if (prefer == null)
				{
					prefer = new HashSet<>(start.prefer());
				}
				prefer.addAll(own);
			}
			if (start.prefer().isEmpty() && (home == start) && !own.isEmpty())
			{
				home = member.start();
			}
		}
		if (prefer == null)
		{
			return start;
		}
		return new ColdLoop.Start(start.level(), start.x(), start.y(), start.z(), home.homeX(), home.homeY(), home.homeZ(), start.hp(), start.mp(), start.potionItem(), start.potions(), start.shots(), start.spoiler(), start.crystals(), start.noPet(), (home == start) ? start.rest() : home.rest(), start.pack(), Set.copyOf(prefer));
	}

	/**
	 * Spends a party's span. Resolver thread, holding ColdBody.class; it reads the live world and kills real monsters.
	 * @param members the members, the leader first (its spot and position are the party's)
	 * @param budgetMs the span's time
	 * @param rng the random source
	 * @return each member's outcome, in the order of {@code members}
	 */
	public static ColdLoop.Result[] hunt(List<Member> members, long budgetMs, Random rng)
	{
		ColdWorld.sweep(rng); // above speed 1: the monsters whose respawn time has come are back before the party looks
		final List<Sit> sits = new ArrayList<>();
		for (Member member : members)
		{
			sits.add(new Sit(member));
		}
		final Sit leader = sits.get(0);
		final ColdLoop.Start start = questPrefer(leader.member.start(), members);
		final Set<Integer> taken = new HashSet<>();
		final Map<String, Double> healPerCast = new HashMap<>();
		double x = start.x();
		double y = start.y();
		final int z = start.z();
		long spent = 0;
		long fightMs = 0;
		long restMs = 0;
		long walkMs = 0;
		long searchMs = 0;
		long upkept = 0;
		// Buffs last longer than a span: each giver is at a random point of its round's cycle when the span starts, so a span pays its rounds on average.
		final Map<Sit, Long> buffAt = new HashMap<>();
		for (Sit s : sits)
		{
			if (s.member.buffMp() > 0)
			{
				buffAt.put(s, (long) (rng.nextDouble() * Math.max(60_000L, s.member.buffEveryMs())));
			}
		}
		while ((spent < budgetMs) && sits.stream().anyMatch(s -> !s.died))
		{
			final List<Sit> alive = sits.stream().filter(s -> !s.died).toList();
			// Each member's own kept self buffs are recast as they run out, fighting or not (their MP, items and cast time, as the solo hunter pays them);
			// the party waits for the slowest.
			if (spent > upkept)
			{
				final long since = spent - upkept;
				long recast = 0;
				for (Sit s : alive)
				{
					if (s.last == null)
					{
						continue;
					}
					s.mp = Math.max(0, s.mp - (s.last.upkeepMpPerMs() * since));
					for (Map.Entry<Integer, Double> item : s.last.upkeepItemsPerMs().entrySet())
					{
						s.items.merge(item.getKey(), item.getValue() * since, Double::sum);
					}
					recast = Math.max(recast, Math.round(since * s.last.upkeepCastShare()));
				}
				final long wait = Math.max(0, Math.min(budgetMs - spent, recast));
				alive.forEach(s -> s.regen(wait, 1.0));
				walkMs += wait;
				spent += wait;
				upkept = spent;
			}
			// A giver casts its round of buffs on the others when they run out (the party waits), paying the MP; the buffs are on their bodies already.
			long buffing = 0;
			for (Sit s : alive)
			{
				if ((s.member.buffMp() > 0) && (spent >= buffAt.getOrDefault(s, 0L)))
				{
					s.mp = Math.max(0, s.mp - s.member.buffMp());
					buffing = Math.max(buffing, s.member.buffMs());
					buffAt.put(s, spent + Math.max(60_000L, s.member.buffEveryMs()));
				}
			}
			if (buffing > 0)
			{
				final long cast = Math.max(0, Math.min(budgetMs - spent, buffing));
				alive.forEach(s -> s.regen(cast, 1.0));
				walkMs += cast;
				spent += cast;
				continue;
			}
			final double pace = alive.stream().mapToDouble(s -> s.speed).min().orElse(1);

			// Between fights the healers top the members up with their heals (MP for time, as the hot support AI does) before anyone sits.
			final long topped = topUp(alive, healPerCast);
			if (topped > 0)
			{
				final long wait = Math.max(0, Math.min(budgetMs - spent, topped));
				alive.forEach(s -> s.regen(wait, 1.0));
				walkMs += wait;
				spent += wait;
			}

			// The party rests together: any member low, all sit until every one is back up (85% HP, full MP).
			if (alive.stream().anyMatch(Sit::low))
			{
				// They walk to the spot's rest point first, as the solo hunter does.
				if ((start.rest() != null) && (Math.hypot(start.rest().x() - x, start.rest().y() - y) > ColdLoop.REST_POINT_ARRIVE))
				{
					final long toRest = Math.max(0, Math.min(budgetMs - spent, Math.round((Math.hypot(start.rest().x() - x, start.rest().y() - y) / pace) * 1000)));
					alive.forEach(s -> s.regen(toRest, ColdLoop.RUN_OVER_STAND));
					x = start.rest().x();
					y = start.rest().y();
					walkMs += toRest;
					spent += toRest;
				}
				double longest = 0;
				for (Sit s : alive)
				{
					final double hpS = (s.hpRegen > 0) ? Math.max(0, ((ColdLoop.STAND_HP / 100.0) * s.maxHp) - s.hp) / (s.hpRegen * ColdLoop.SIT_OVER_STAND) : 0;
					final double mpS = (s.mpRegen > 0) ? Math.max(0, ((ColdLoop.STAND_MP / 100.0) * s.maxMp) - s.mp) / (s.mpRegen * ColdLoop.SIT_OVER_STAND) : 0;
					longest = Math.max(longest, Math.max(hpS, mpS));
				}
				final long sit = Math.max(0, Math.min(budgetMs - spent, Math.max(1000, Math.round(longest * 1000))));
				alive.forEach(s -> s.regen(sit, ColdLoop.SIT_OVER_STAND));
				restMs += sit;
				spent += sit;
				continue;
			}

			// The party's first fighter picks a real monster the way the hot hunter picks.
			final Sit picker = alive.stream().filter(s -> s.swings).findFirst().orElse(alive.get(0));
			ColdLoop.bodyHp(picker.body, picker.hp);
			final List<Monster> around = ColdLoop.monsters((int) x, (int) y, z, ColdLoop.searchRange() + 1500);
			final Monster target = ColdLoop.pick(picker.body, start, around, x, y, z, taken, new ColdLoop.Judge(picker.member.table(), picker.mp, false)); // judged by its matchup table, as a solo hunter (FPC-584)
			if ((target == null) && (picker.mpRegen > 0) && ((picker.maxMp - picker.mp) > (picker.mpRegen * ColdLoop.SIT_OVER_STAND)) && (ColdLoop.pick(picker.body, start, around, x, y, z, taken, new ColdLoop.Judge(picker.member.table(), picker.maxMp, false)) != null))
			{
				// FPC-602: a fight lost only on the picker's MP now is won on full MP: the party sits until the picker's MP is full, as the solo hunter does.
				final long sit = Math.max(0, Math.min(budgetMs - spent, Math.max(1000, Math.round(((picker.maxMp - picker.mp) / (picker.mpRegen * ColdLoop.SIT_OVER_STAND)) * 1000))));
				alive.forEach(s -> s.regen(sit, ColdLoop.SIT_OVER_STAND));
				restMs += sit;
				spent += sit;
				continue;
			}
			if (target == null)
			{
				final double angle = rng.nextDouble() * Math.PI * 2;
				final double radius = ColdLoop.ROAM_MIN + (rng.nextDouble() * (ColdLoop.ROAM_MAX - ColdLoop.ROAM_MIN));
				final double nx = start.homeX() + (Math.cos(angle) * radius);
				final double ny = start.homeY() + (Math.sin(angle) * radius);
				final long walk = Math.max(0, Math.min(budgetMs - spent, Math.max(1000, Math.round((Math.hypot(nx - x, ny - y) / pace) * 1000))));
				alive.forEach(s -> s.regen(walk, ColdLoop.RUN_OVER_STAND));
				x = nx;
				y = ny;
				searchMs += walk;
				spent += walk;
				continue;
			}
			final long walk = Math.round((Math.max(0, Math.hypot(target.getX() - x, target.getY() - y) - picker.body.getPhysicalAttackRange()) / pace) * 1000);
			alive.forEach(s -> s.regen(walk, ColdLoop.RUN_OVER_STAND));
			walkMs += walk;
			spent += walk;

			// A pack: the picker's pack verdict pulls the free monsters standing by its prey (as the solo hunter pulls), and each member fights the pack
			// with its own pack fight (its area skills hit them all) where it has one; a member without one fights them in turn.
			final List<Monster> pulled = (picker.member.start().pack() > 1) ? ColdLoop.pull(target, around, taken, picker.member.start().pack() - 1) : List.of();
			final List<Monster> foes = new ArrayList<>(ColdLoop.joiners(target, around, taken));
			foes.removeAll(pulled);
			foes.add(target);

			// The fight: the target and its joiners in turn, the party's damage added up, the monster on the member with its hate; its area skills on all.
			final Sit hated = alive.stream().filter(s -> s.tank).findFirst().orElse(null);
			double fightTime = 0;
			boolean stalemate = false;
			final Map<Sit, double[]> load = new HashMap<>(); // per member: {damage taken, variance, mp used, damage over time, DoTs landed}
			Sit holder = hated;
			boolean any = false;
			double spoiled = 0;
			Sit spoiler = null;
			final Set<Sit> resummoned = new HashSet<>();
			long summonWait = 0;
			for (int i = 0; i < foes.size(); i++)
			{
				final Monster foe = foes.get(i);
				final boolean withPack = (foe == target) && !pulled.isEmpty();
				double rate = 0; // monsters (or the whole pack) a millisecond, the party's
				double best = 0;
				Sit topDealer = null;
				final Map<Sit, ColdRotation.Fight> fights = new HashMap<>();
				for (Sit s : alive)
				{
					final ColdMatchup.Row row = s.table.row(foe.getId());
					if (row == null)
					{
						continue;
					}
					final double room = s.mp - load.getOrDefault(s, new double[6])[2];
					ColdRotation.Fight fight = row.at(room, !s.member.start().noPet());
					if (withPack)
					{
						final ColdRotation.Fight packFight = s.table.pack(foe.getId(), 1 + pulled.size(), !s.member.start().noPet());
						fight = ((packFight != null) && !packFight.stalemate() && (room >= packFight.mpUsed())) ? packFight : sequential(fight, s, pulled);
					}
					fights.put(s, fight);
					s.last = fight; // its kept buffs and servitor, swinging or not
					if (s.swings && !fight.stalemate() && (fight.ms() > 0))
					{
						rate += 1.0 / fight.ms();
						if ((1.0 / fight.ms()) > best)
						{
							best = 1.0 / fight.ms();
							topDealer = s;
						}
					}
				}
				if (fights.isEmpty())
				{
					continue;
				}
				any = true;
				// Nobody can kill it: the party fights it the solo hunter's stalemate time and gives up (ColdLoop: the stalemate fight is charged
				// in full, its HP, MP, shots and potions, and the fight's time is STALEMATE_MS); each member pays its share of that time below.
				stalemate = rate <= 0;
				final double scale = Math.max(0.05, foe.getCurrentHp() / Math.max(1, ColdBody.monster(foe.getId()).getMaxHp()));
				final double ms = stalemate ? ColdRotation.STALEMATE_MS : (scale / rate);
				fightTime += ms;
				holder = (hated != null) ? hated : ((holder != null) ? holder : ((topDealer != null) ? topDealer : picker)); // no tank, no killer: the picker pulled it
				for (Map.Entry<Sit, ColdRotation.Fight> entry : fights.entrySet())
				{
					final Sit s = entry.getKey();
					final ColdRotation.Fight fight = entry.getValue();
					if (fight.ms() <= 0)
					{
						continue;
					}
					final double share = ms / fight.ms();
					final double[] l = load.computeIfAbsent(s, k -> new double[6]);
					if (s.swings)
					{
						// Each swinging member pays the MP, shots and reagents of its share of the fight.
						l[2] += Math.max(0, fight.mpUsed() * share);
						s.shotsUsed += (fight.soulshots() + fight.spiritshots()) * share;
						for (Map.Entry<Integer, Integer> cast : fight.casts().entrySet())
						{
							final Skill skill = s.body.getKnownSkill(cast.getKey());
							if ((skill != null) && (skill.getItemConsumeId() > 0) && (skill.getItemConsumeCount() > 0))
							{
								s.items.merge(skill.getItemConsumeId(), cast.getValue() * skill.getItemConsumeCount() * share, Double::sum);
							}
						}
					}
					// Its servitor's crystals while it fought, and a new servitor called when the monster killed it, as the solo hunter pays them.
					final ColdRotation.Pet pet = fight.pet();
					if ((pet != null) && (pet.crystalItem() != 0))
					{
						s.crystalItem = pet.crystalItem();
						s.crystals += pet.crystalsPerMs() * ms;
						if (pet.died() && (s == holder) && resummoned.add(s)) // only the member the monster hits loses its servitor to it
						{
							// The monster killed its servitor: a new one after the fight, once, its cast time waited for (as the solo hunter).
							final Skill summon = s.body.getKnownSkill(pet.summonSkill());
							if (summon != null)
							{
								l[2] += summon.getMpConsume();
								s.crystals += Math.max(0, summon.getItemConsumeCount());
								summonWait = Math.max(summonWait, ColdRotation.castMs(s.body, summon));
							}
						}
					}
					l[5] += fight.hpHealed() * share; // its own heals (self heals, drains, cubics), as the solo hunter counts them
					if (s == holder)
					{
						// The monster hits the member with its hate, at that member's own rate against it, area skills and DoTs included.
						l[0] += fight.hpTaken() * share;
						l[1] += fight.hpVariance() * share;
						l[3] += fight.dotTaken() * share;
						l[4] += fight.dotCount() * share;
					}
					else
					{
						// Its area skills hit every member, each at its own defences (its own fight against the monster).
						l[0] += fight.areaTaken() * share;
						l[1] += fight.areaVariance() * share;
					}
				}
				// The ones still standing hit the member with their hate meanwhile.
				if (holder != null)
				{
					final double[] l = load.computeIfAbsent(holder, k -> new double[6]);
					for (int j = i + 1; j < foes.size(); j++)
					{
						final ColdMatchup.Row other = holder.table.row(foes.get(j).getId());
						if ((other != null) && (other.full().ms() > 0))
						{
							l[0] += other.full().hpTaken() * (ms / other.full().ms());
							l[1] += other.full().hpVariance() * (ms / other.full().ms());
						}
					}
				}
				if (foe == target)
				{
					for (Map.Entry<Sit, ColdRotation.Fight> entry : fights.entrySet())
					{
						if (entry.getKey().member.start().spoiler() && (entry.getValue().spoiled() > spoiled))
						{
							spoiled = entry.getValue().spoiled();
							spoiler = entry.getKey();
						}
					}
				}
				if (stalemate)
				{
					break;
				}
			}
			if (!any)
			{
				taken.add(target.getObjectId());
				continue;
			}
			if (stalemate)
			{
				fightTime = ColdRotation.STALEMATE_MS; // as ColdLoop: a stalemate's time is the stalemate time, whatever was fought before it
			}
			// As ColdLoop: a fight that ran to the stalemate time is given up, its costs paid all the same (below), its monsters left alive.
			final boolean gaveUp = stalemate || (fightTime >= ColdRotation.STALEMATE_MS);
			final long ms = Math.round(fightTime) + summonWait;
			fightMs += ms;
			spent += ms;

			// A healer with a cure (Cure Poison, Purify ...) stops a DoT at its next decision: what the DoT does after that is not taken.
			cure(alive, load, ms);
			// The healers heal what the monsters do, the hate holder first, then the others most hurt first, as often as their cast time and MP allow.
			final Map<Sit, Double> healed = heal(alive, load, ms, holder, healPerCast);
			// Everyone pays its MP and shots.
			for (Sit s : alive)
			{
				final double[] l = load.getOrDefault(s, new double[6]);
				s.mp = Math.max(0, s.mp - l[2]);
				final long fired = Math.round(Math.min(s.shots, s.shotsUsed));
				s.shots -= fired;
				s.shotsUsed -= fired;
				if (s.charged && (s.shots <= 0))
				{
					// Out of shots: its next fights are settled uncharged, as the hot fighter's with an empty shot stack (its body's other stats are the same).
					s.charged = false;
					final ColdMatchup dry = s.member.unshot().get();
					s.table = (dry != null) ? dry : s.table;
				}
			}
			// Every member hit rolls its death on what got through. When the one with the hate falls, the hate passes on (the next tank, else the sturdiest
			// fighter, else the one dealing the most damage) with what the monster still had to do to it.
			final Sit hateHolder = holder;
			final Sit heir = nextHolder(alive, hateHolder);
			final List<Sit> order = new ArrayList<>(alive);
			order.sort(java.util.Comparator.comparing((Sit a) -> a != hateHolder)); // the hate holder first
			double passed = 0;
			double passedVariance = 0;
			for (Sit s : order)
			{
				final double[] l = load.getOrDefault(s, new double[6]);
				if ((passed > 0) && (s == heir))
				{
					l[0] += passed;
					l[1] += passedVariance;
					passed = 0;
				}
				if (l[0] <= 0)
				{
					continue;
				}
				final double gave = healed.getOrDefault(s, 0.0) + l[5];
				final ColdRotation.Fight whole = new ColdRotation.Fight(ms, false, l[2], l[0], l[1], gave, 0, 0, Map.of(), 0, 0, null);
				final double[] drank = s.table.potions(s.member.start().potionItem(), s.potions, s.hp, s.maxHp, whole);
				s.wanted += (long) s.table.potions((s.member.start().potionItem() != 0) ? s.member.start().potionItem() : LivingSupplies.POTION_IDS[0], Long.MAX_VALUE, s.hp, s.maxHp, whole)[0];
				s.potions -= (long) drank[0];
				if (rng.nextDouble() < ColdMatchup.deathChance(s.hp, whole, drank[1]))
				{
					if (s == holder)
					{
						// What the monster still had to do: the damage beyond what it could take, or (a death in the bad tail of the roll) the half of
						// the fight still ahead on average, the death falling anywhere in it.
						final double over = Math.max(Math.max(0, l[0] - (s.hp + gave + drank[1])), l[0] / 2.0);
						passed = over;
						passedVariance = (l[0] > 0) ? (l[1] * (over / l[0])) : 0;
					}
					s.died = true;
					s.hp = 0;
				}
				else
				{
					s.hp = Math.max(1, Math.min(s.maxHp, (s.hp + gave + drank[1]) - l[0]));
				}
			}
			final List<Sit> atTheKill = sits.stream().filter(s -> !s.died).toList(); // the fallen raised after the kill get none of it
			// A member with a resurrection raises the fallen after the fight (the party waits for the cast), paying the MP: the fallen gets up with the
			// server's revive HP and MP and keeps the share of its lost experience the skill gives back.
			final long raising = raise(sits, rng);
			if (raising > 0)
			{
				final long wait = Math.max(0, Math.min(budgetMs - spent, raising));
				sits.stream().filter(s -> !s.died).forEach(s -> s.regen(wait, 1.0));
				walkMs += wait;
				spent += wait;
			}
			final List<Sit> standing = atTheKill;
			if (standing.isEmpty())
			{
				break; // the party fell: the monster lives on
			}
			if (gaveUp)
			{
				taken.add(target.getObjectId()); // it gave up on a fight it could not win (ColdLoop)
				continue;
			}

			// Every monster in it dies for real; the reward goes by the server's party rules.
			foes.addAll(pulled); // the pack died with its prey
			final int[] levels = standing.stream().mapToInt(s -> s.member.start().level()).toArray();
			final int top = java.util.Arrays.stream(levels).max().orElse(start.level());
			for (Monster foe : foes)
			{
				taken.add(foe.getObjectId());
				if (!ColdLoop.kill(foe, rng))
				{
					continue; // a player took it first: no credit for a death the party did not cause (ColdLoop)
				}
				final double[] expSp = foe.soloExpSp(top);
				for (Sit s : standing)
				{
					final double share = BotParties.expShare(s.member.start().level(), levels);
					s.exp += s.body.calcStat(Stat.EXPSP_RATE, expSp[0], null, null) * share * (((s.last == null) || (s.last.pet() == null)) ? 1 : s.last.pet().expShare()); // a pet or servitor out takes its share, as solo
					s.sp += s.body.calcStat(Stat.EXPSP_RATE, expSp[1], null, null) * share;
					s.kills.merge(foe.getId(), 1, Integer::sum);
				}
				// The party's spoiler's spoil on the target, with the chance it landed in its fight; its sweep takes the spoil list's real roll.
				if ((foe == target) && (spoiler != null) && !spoiler.died && (rng.nextDouble() < spoiled))
				{
					final List<ItemHolder> swept = foe.getTemplate().calculateDrops(DropType.SPOIL, foe, spoiler.body);
					if (swept != null)
					{
						for (ItemHolder item : swept)
						{
							spoiler.drops.merge(item.getId(), (long) item.getCount(), Long::sum);
						}
					}
				}
				// The drop roll's level penalty at the party's level (its highest member, as its experience), not whoever stands first.
				final Sit roller = standing.stream().max(java.util.Comparator.comparingInt((Sit m) -> m.member.start().level())).orElse(standing.get(0));
				final List<ItemHolder> rolled = foe.getTemplate().calculateDrops(DropType.DROP, foe, roller.body);
				if (rolled != null)
				{
					for (ItemHolder drop : rolled)
					{
						final org.l2jmobius.gameserver.model.item.ItemTemplate item = org.l2jmobius.gameserver.data.xml.ItemData.getInstance().getTemplate(drop.getId());
						if ((item != null) && item.hasExImmediateEffect())
						{
							// A herb is used where it drops by the member who picks it up, as the solo hunter uses it (ColdLoop.useHerb), never carried.
							// shortcut: a buff herb's timed buff is not put on the member's table in a party (the solo hunter's herbed table); only its instant HP and MP.
							final Sit herbTaker = standing.get(rng.nextInt(standing.size()));
							final double[] after = ColdLoop.useHerb(herbTaker.body, item, herbTaker.hp, herbTaker.mp);
							herbTaker.hp = Math.min(herbTaker.maxHp, after[0]);
							herbTaker.mp = Math.min(herbTaker.maxMp, after[1]);
							continue;
						}
						if (drop.getId() == DropYield.ADENA)
						{
							// Adena is split among the members as the server's party distribution splits it; the remainder goes to one of them.
							final long each = drop.getCount() / standing.size();
							standing.forEach(m -> m.drops.merge(DropYield.ADENA, each, Long::sum));
							standing.get(rng.nextInt(standing.size())).drops.merge(DropYield.ADENA, drop.getCount() - (each * standing.size()), Long::sum);
						}
						else
						{
							standing.get(rng.nextInt(standing.size())).drops.merge(drop.getId(), (long) drop.getCount(), Long::sum);
						}
					}
				}
			}
			x = target.getX();
			y = target.getY();
			final long pause = ColdLoop.PAUSE_MIN + (long) (rng.nextDouble() * (ColdLoop.PAUSE_MAX - ColdLoop.PAUSE_MIN));
			standing.forEach(s -> s.regen(pause, 1.0));
			walkMs += pause;
			spent += pause;
		}
		final boolean dry = (budgetMs > 0) && (searchMs > (budgetMs / 2));
		final ColdLoop.Result[] out = new ColdLoop.Result[sits.size()];
		for (int i = 0; i < sits.size(); i++)
		{
			final Sit s = sits.get(i);
			final long crystals = Math.round(Math.min(s.member.start().crystals(), s.crystals));
			out[i] = new ColdLoop.Result(s.kills, s.exp, s.sp, s.drops, s.died, s.member.start().potions() - s.potions, s.member.start().shots() - s.shots, s.hp, s.mp, (int) x, (int) y, z, fightMs, restMs, walkMs, searchMs, dry, s.crystalItem, crystals, s.wanted, s.items, (s.last == null) ? CarriedState.NONE : ColdRotation.steadyState(s.body, s.last), List.copyOf(s.revives));
		}
		return out;
	}

	/** @return the pack fought one monster after another: the fights' times, costs and damage added up (a member with no pack fight of its own) */
	private static ColdRotation.Fight sequential(ColdRotation.Fight first, Sit s, List<Monster> pulled)
	{
		long ms = first.ms();
		double mp = first.mpUsed();
		double taken = first.hpTaken();
		double variance = first.hpVariance();
		double area = first.areaTaken();
		double areaVariance = first.areaVariance();
		double dot = first.dotTaken();
		double dotSeconds = first.dotSeconds();
		double dotCount = first.dotCount();
		double ss = first.soulshots();
		double sps = first.spiritshots();
		boolean stalemate = first.stalemate();
		for (Monster m : pulled)
		{
			final ColdMatchup.Row row = s.table.row(m.getId());
			if (row == null)
			{
				continue;
			}
			final ColdRotation.Fight f = row.at(s.mp, !s.member.start().noPet());
			ms += f.ms();
			mp += f.mpUsed();
			taken += f.hpTaken();
			variance += f.hpVariance();
			area += f.areaTaken();
			areaVariance += f.areaVariance();
			dot += f.dotTaken();
			dotSeconds += f.dotSeconds();
			dotCount += f.dotCount();
			ss += f.soulshots();
			sps += f.spiritshots();
			stalemate |= f.stalemate();
		}
		return new ColdRotation.Fight(ms, stalemate, mp, taken, variance, first.hpHealed(), ss, sps, first.casts(), first.chargesEnd(), first.spoiled(), first.pet(), first.upkeepMpPerMs(), first.upkeepCastShare(), first.upkeepItemsPerMs(), first.keptBuffs(), area, areaVariance, dot, dotSeconds, dotCount);
	}

	/** @return who takes the hate when the holder falls: the next tank standing, else the sturdiest fighter, else the one dealing the most damage */
	private static Sit nextHolder(List<Sit> alive, Sit holder)
	{
		Sit best = null;
		for (Sit s : alive)
		{
			if ((s == holder) || s.died)
			{
				continue;
			}
			if (best == null)
			{
				best = s;
				continue;
			}
			final int rank = (s.tank ? 2 : 0) + (s.swings ? 1 : 0);
			final int bestRank = (best.tank ? 2 : 0) + (best.swings ? 1 : 0);
			if ((rank > bestRank) || ((rank == bestRank) && ((s.maxHp * s.body.getPDef(null)) > (best.maxHp * best.body.getPDef(null)))))
			{
				best = s;
			}
		}
		return best;
	}

	/**
	 * The healers' cures: a member's DoTs stop at the healer's next decision plus the cure's cast time, so of each DoT only that much is taken; each cure
	 * cast is paid. shortcut: any cure stops any DoT (poison or bleeding alike), and holds and paralysis are not cured (they are in the member's fight time).
	 */
	private static void cure(List<Sit> alive, Map<Sit, double[]> load, long ms)
	{
		Sit curer = null;
		Skill cure = null;
		for (Sit s : alive)
		{
			if (!s.member.support())
			{
				continue;
			}
			final Skill c = cureOf(s.body);
			if (c != null)
			{
				curer = s;
				cure = c;
				break;
			}
		}
		if (curer == null)
		{
			return;
		}
		final double cost = PhantomCombatActions.mpCost(curer.body, cure);
		final double reach = (DECISION_MS + ColdRotation.castMs(curer.body, cure)) / 1000.0; // seconds until the cure lands
		final double[] own = load.computeIfAbsent(curer, k -> new double[6]);
		for (Sit s : alive)
		{
			final double[] l = load.get(s);
			if ((l == null) || (l[3] <= 0) || (l[4] <= 0) || (s.last == null) || (s.last.dotSeconds() <= 0))
			{
				continue;
			}
			if ((curer.mp - own[2]) < (cost * l[4]))
			{
				continue; // no MP for the casts
			}
			final double perDot = s.last.dotSeconds() / Math.max(1e-9, s.last.dotCount()); // a DoT's mean time on the member
			final double kept = Math.min(1.0, reach / Math.max(1e-9, perDot));
			l[0] -= l[3] * (1.0 - kept);
			own[2] += cost * l[4];
		}
	}

	/** @return the member's cure for others (a DISPEL_BY_SLOT skill on another member or the party, no debuff), or null */
	static Skill cureOf(Player body)
	{
		for (Skill skill : body.getAllSkills())
		{
			if ((skill != null) && !skill.isPassive() && !skill.isDebuff() && skill.hasEffectType(EffectType.DISPEL_BY_SLOT) && ((skill.getTargetType() == TargetType.ONE) || (skill.getTargetType() == TargetType.PARTY)))
			{
				return skill;
			}
		}
		return null;
	}

	/**
	 * The healers heal what the fight did: the hate holder first, then the most hurt, each healer as often as its cast time, reuse and MP allow over the
	 * fight; each cast paid.
	 * @return the HP each member was given (its own heals in the fight are added by the caller)
	 */
	private static Map<Sit, Double> heal(List<Sit> alive, Map<Sit, double[]> load, long ms, Sit holder, Map<String, Double> healPerCast)
	{
		final Map<Sit, Double> given = new HashMap<>();
		final List<Sit> patients = new ArrayList<>();
		for (Sit s : alive)
		{
			if (load.getOrDefault(s, new double[6])[0] > 0)
			{
				patients.add(s);
			}
		}
		patients.sort(java.util.Comparator.comparing((Sit a) -> a != holder).thenComparing((Sit a) -> -load.get(a)[0])); // the hate holder first, then the most hurt
		for (Sit healer : alive)
		{
			if (!healer.member.support())
			{
				continue;
			}
			final Skill heal = healFor(healer.body);
			if (heal == null)
			{
				continue;
			}
			final double cost = PhantomCombatActions.mpCost(healer.body, heal);
			final long every = Math.max(DECISION_MS, Math.max(ColdRotation.castMs(healer.body, heal), ColdRotation.reuseMs(healer.body, heal)));
			double casts = Math.floor(ms / (double) every) + 1;
			final double[] own = load.computeIfAbsent(healer, k -> new double[6]);
			for (Sit patient : patients)
			{
				final double per = healPerCast.computeIfAbsent(healer.body.getObjectId() + ">" + patient.body.getObjectId() + ":" + heal.getId(), k -> perCast(healer.body, patient.body, heal));
				final double need = load.get(patient)[0] - load.get(patient)[5] - given.getOrDefault(patient, 0.0); // its own heals first
				if ((per <= 0) || (cost <= 0) || (need <= 0) || (casts <= 0))
				{
					continue;
				}
				final double room = Math.max(0, healer.mp - own[2]);
				final double used = Math.min(Math.min(casts, Math.floor(room / cost)), Math.ceil(need / per));
				if (used > 0)
				{
					given.merge(patient, used * per, Double::sum);
					own[2] += used * cost;
					casts -= used;
				}
			}
		}
		return given;
	}

	/**
	 * Between fights the healers heal the members back to the stand-up mark (85% HP) while they have MP above the caster's rest floor, as the hot support
	 * AI tops up a party between pulls.
	 * @return the time it took (the party waits)
	 */
	private static long topUp(List<Sit> alive, Map<String, Double> healPerCast)
	{
		long took = 0;
		for (Sit healer : alive)
		{
			if (!healer.member.support())
			{
				continue;
			}
			final Skill heal = healFor(healer.body);
			if (heal == null)
			{
				continue;
			}
			final double cost = PhantomCombatActions.mpCost(healer.body, heal);
			final long every = Math.max(DECISION_MS, ColdRotation.castMs(healer.body, heal));
			for (Sit patient : alive)
			{
				final double need = ((ColdLoop.STAND_HP / 100.0) * patient.maxHp) - patient.hp;
				if (need <= 0)
				{
					continue;
				}
				final double per = healPerCast.computeIfAbsent(healer.body.getObjectId() + ">" + patient.body.getObjectId() + ":" + heal.getId(), k -> perCast(healer.body, patient.body, heal));
				final double spare = healer.mp - ((CASTER_REST_MP / 100.0) * healer.maxMp);
				if ((per <= 0) || (cost <= 0) || (spare < cost))
				{
					continue;
				}
				final double casts = Math.min(Math.ceil(need / per), Math.floor(spare / cost));
				patient.hp = Math.min(patient.maxHp, patient.hp + (casts * per));
				healer.mp -= casts * cost;
				took += Math.round(casts * every);
			}
		}
		return took;
	}

	/**
	 * Raises the fallen: a standing member with a resurrection for others casts it on each, paying its MP; the fallen gets up with the server's revive HP and
	 * MP (RespawnRestoreHP/MP) and keeps the experience share the skill gives back (Formulas.calculateSkillResurrectRestorePercent).
	 * @return the time the casts took (the party waits)
	 */
	private static long raise(List<Sit> sits, Random rng)
	{
		long took = 0;
		for (Sit fallen : sits)
		{
			if (!fallen.died)
			{
				continue;
			}
			for (Sit raiser : sits)
			{
				if (raiser.died)
				{
					continue;
				}
				final Skill res = resurrectionOf(raiser.body);
				if (res == null)
				{
					continue;
				}
				final double cost = PhantomCombatActions.mpCost(raiser.body, res);
				if (raiser.mp < cost)
				{
					continue;
				}
				raiser.mp -= cost;
				took += ColdRotation.castMs(raiser.body, res);
				fallen.died = false;
				fallen.hp = Math.max(1, fallen.maxHp * org.l2jmobius.gameserver.config.PlayerConfig.RESPAWN_RESTORE_HP);
				fallen.mp = fallen.maxMp * org.l2jmobius.gameserver.config.PlayerConfig.RESPAWN_RESTORE_MP;
				fallen.revives.add(org.l2jmobius.gameserver.model.stats.Formulas.calculateSkillResurrectRestorePercent(resurrectPower(res), raiser.body));
				break;
			}
		}
		return took;
	}

	/** @return the member's resurrection for others (a RESURRECTION skill, not on itself), or null */
	static Skill resurrectionOf(Player body)
	{
		for (Skill skill : body.getAllSkills())
		{
			if ((skill != null) && !skill.isPassive() && skill.hasEffectType(EffectType.RESURRECTION) && java.util.EnumSet.of(TargetType.PC_BODY, TargetType.CORPSE, TargetType.CORPSE_CLAN, TargetType.ONE, TargetType.PARTY).contains(skill.getTargetType()))
			{
				return skill;
			}
		}
		return null;
	}

	/** @return the resurrection effect's power (the experience percent it restores), read from the effect handler, which has no getter */
	private static double resurrectPower(Skill res)
	{
		for (org.l2jmobius.gameserver.model.effects.AbstractEffect effect : ColdHits.general(res))
		{
			try
			{
				final java.lang.reflect.Field field = effect.getClass().getDeclaredField("_power");
				field.setAccessible(true);
				return field.getInt(effect);
			}
			catch (ReflectiveOperationException | RuntimeException e)
			{
				// not this effect
			}
		}
		return 0;
	}

	/**
	 * The buffs a member casts on the others, as the hot support AI keeps them up: its active skills on another member or the party (TargetType ONE or
	 * PARTY) that put a timed effect that is no debuff and no heal; of two with the same effect slot (abnormal type), the higher.
	 * @param giver the member's body
	 * @return the buffs
	 */
	public static List<Skill> buffsOf(Player giver)
	{
		final Map<Object, Skill> bySlot = new HashMap<>();
		for (Skill skill : giver.getAllSkills())
		{
			if ((skill == null) || skill.isPassive() || skill.isToggle() || skill.isDebuff() || skill.hasNegativeEffect() || skill.hasEffectType(EffectType.HEAL) || (skill.getAbnormalTime() <= 0) || (skill.getAbnormalType() == org.l2jmobius.gameserver.model.skill.AbnormalType.NONE))
			{
				continue;
			}
			final TargetType target = skill.getTargetType();
			if ((target == TargetType.ONE) || (target == TargetType.PARTY))
			{
				bySlot.merge(skill.getAbnormalType(), skill, (a, b) -> (b.getAbnormalLevel() > a.getAbnormalLevel()) ? b : a);
			}
		}
		return new ArrayList<>(bySlot.values());
	}

	/** @return the healer's best heal it can cast on another member (TargetType ONE or PARTY, a HEAL effect), or null */
	static Skill healFor(Player healer)
	{
		Skill best = null;
		for (Skill skill : healer.getAllSkills())
		{
			if ((skill == null) || skill.isPassive() || skill.isToggle() || skill.isDebuff() || !skill.hasEffectType(EffectType.HEAL))
			{
				continue;
			}
			final TargetType target = skill.getTargetType();
			if (((target == TargetType.ONE) || (target == TargetType.PARTY)) && ((best == null) || (skill.getMagicLevel() > best.getMagicLevel())))
			{
				best = skill;
			}
		}
		return best;
	}

	/**
	 * A healer's HP a second over a window of steady healing (a raid's healer seat), by the rule {@link #heal} uses in a fight: its best heal for
	 * others ({@link #healFor}), what one cast gives a patient at half HP ({@link #perCast}), as often as the decision pace, cast time and reuse
	 * allow, and only as many casts as its full bar plus its standing regen over the window pay for.
	 * @param healer the healer's body (its charged shots as it fights)
	 * @param patient the body healed
	 * @param windowMs the window
	 * @return HP a second, 0 when it has no heal for others
	 */
	static double healPerSecond(Player healer, Player patient, long windowMs)
	{
		return healPerSecond(healer, patient, windowMs, 0.5);
	}

	/** @param startShare the patient's HP share before each cast (0.5 above; a raid's near-empty patient lets the heal's whole power count) */
	static double healPerSecond(Player healer, Player patient, long windowMs, double startShare)
	{
		final Skill heal = healFor(healer);
		if ((heal == null) || (windowMs <= 0))
		{
			return 0;
		}
		final double per = perCast(healer, patient, heal, startShare);
		final double cost = PhantomCombatActions.mpCost(healer, heal);
		final long every = Math.max(DECISION_MS, Math.max(ColdRotation.castMs(healer, heal), ColdRotation.reuseMs(healer, heal)));
		final double seconds = windowMs / 1000.0;
		final double regen = org.l2jmobius.gameserver.model.stats.Formulas.calcMpRegen(healer) / ColdLoop.REGEN_TICK_S; // a second, standing
		final double byTime = windowMs / (double) every;
		final double casts = (cost > 0) ? Math.min(byTime, (healer.getMaxMp() + (regen * seconds)) / cost) : byTime;
		return (casts * per) / seconds;
	}

	/**
	 * @return the healer's heal on its MP terms for the raid checks (FPC-573): what one cast gives the patient, the time a cast takes, its MP cost,
	 *         the healer's max MP and its MP regen a second standing (the numbers {@link #healPerSecond} uses over one window); null without a heal
	 */
	static RaidPlanner.HealMana healMana(Player healer, Player patient, double startShare)
	{
		final Skill heal = healFor(healer);
		if (heal == null)
		{
			return null;
		}
		final long every = Math.max(DECISION_MS, Math.max(ColdRotation.castMs(healer, heal), ColdRotation.reuseMs(healer, heal)));
		final double regen = org.l2jmobius.gameserver.model.stats.Formulas.calcMpRegen(healer) / ColdLoop.REGEN_TICK_S;
		return new RaidPlanner.HealMana(perCast(healer, patient, heal, startShare), every / 1000.0, PhantomCombatActions.mpCost(healer, heal), healer.getMaxMp(), regen);
	}

	/** @return what one cast of the heal gives the patient, read by casting it for real on the patient's body at half its HP */
	static double perCast(Player healer, Player patient, Skill heal)
	{
		return perCast(healer, patient, heal, 0.5);
	}

	/** @param startShare the patient's HP share before the cast */
	static double perCast(Player healer, Player patient, Skill heal, double startShare)
	{
		final double before = patient.getCurrentHp();
		final double half = Math.max(1, patient.getMaxHp() * startShare);
		patient.setCurrentHp(half);
		heal.applyEffects(healer, patient);
		final double given = Math.max(0, patient.getCurrentHp() - half);
		patient.setCurrentHp(before);
		return given;
	}
}
