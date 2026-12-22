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

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData;
import org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond;
import org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.PlayEntry;
import org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Playstyle;
import org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Use;
import org.l2jmobius.gameserver.livingpop.ColdHits;
import org.l2jmobius.gameserver.livingpop.HotFightRules;
import org.l2jmobius.gameserver.managers.PhantomCombatPolicy.Availability;
import org.l2jmobius.gameserver.managers.PhantomCombatPolicy.Context;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Attackable;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.item.Armor;
import org.l2jmobius.gameserver.model.item.enums.ShotType;
import org.l2jmobius.gameserver.model.item.type.ArmorType;
import org.l2jmobius.gameserver.model.skill.AbnormalType;
import org.l2jmobius.gameserver.model.skill.EffectScope;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.enums.SkillFinishType;
import org.l2jmobius.gameserver.model.skill.targets.TargetType;
import org.l2jmobius.gameserver.model.stats.Formulas;
import org.l2jmobius.gameserver.util.LocationUtil;

/**
 * Class tactics and role-aware damage selection shared across party, field and Olympiad combat.
 * XML conditions and level windows remain authoritative for listed skills. Caller-owned {@link PlayState}
 * also holds the shared executor state; the native adapter verifies legality and confirms launches.
 * <p>
 * Mechanics come from the live {@link Skill}: reuse via {@code isSkillDisabled}, actor-adjusted MP cost,
 * and cast-time preconditions (Frenzy's HP gate, Backstab's behind check) via {@code checkCondition}.
 * Conditions can still change before launch, so rejected casts are tracked.
 */
public class PhantomPlaystyleEngine
{
	/** Human pacing: a member fires at most one playstyle cast per this floor (plus jitter), so skills read as decisions, not a dump. */
	private static final int DEFAULT_PACE_MS = 1600;
	private static final int PACE_JITTER_MS = 900;
	/** DURABLE_TARGET: a setup debuff/limit amortizes on a raid or on anything whose MAX HP is at least this - i.e.
	 * durability is the target's total health pool (a proxy for how long it will live), not how much is left now. */
	private static final double DURABLE_SECONDS = 8; // a target the member needs this long to bring down is worth a setup cast
	private static final int CONTROL_MAX_TARGETS = 24; // control results remembered per member, LRU like the ledger
	private static final double CONTROL_PRIOR_TRIES = 5; // how many tries the server's own landing chance counts for against what this fight shows
	private static final double RAID_MIN_LAND = 15; // percent: a control or debuff the server lands on a raid less often than this is not cast there (the raid's DefenceTrait skills, Formulas.calcEffectChance)
	private static final long CONTROL_SETTLE_MS = 600; // after the cast time, before the effect is read off the target
	private static final long DURABLE_CACHE_MS = 1000; // how long a kill-time estimate is reused for the same target
	/** Fallback engagement reach for melee skills that report no cast range, plus slack on all range gates. */
	private static final int MELEE_REACH = 80;
	private static final int RANGE_SLACK = 60;
	private static final int CHARGE_CAP = 7; // the most force / sonic charges any builder reaches
	private static final int CHARGE_MP_RESERVE = 10; // MP percent left after topping up
	/** Default affect radius for MOBS_NEAR / the sleeper guard when an AoE skill reports none. */
	private static final int DEFAULT_AOE_RADIUS = 200;
	/** How many recent targets the once-per-target ledger remembers (LRU); enough to span a boss + its adds. */
	private static final int LEDGER_MAX_TARGETS = 24;
	/** Half-angle (degrees) of the frontal/rear arc used to approximate FRONT_AREA / BEHIND_AREA hit geometry. */
	private static final double ARC_HALF_ANGLE = 90.0;

	/** A chosen cast: the skill and who to point it at (self for PANIC/LIMIT, the focus otherwise). */
	public static class CastAction
	{
		public final Skill skill;
		public final Creature target;
		/** True when this cast consumes a once-per-target slot (OPENER / ONCE_PER_TARGET) - committed to the ledger by {@link #confirmCast} only after launch. */
		final boolean oncePerTarget;
		/** The engagement focus this cast belongs to; the ledger key {@link #confirmCast} writes under. */
		final int focusObjectId;
		/** The skill id recorded in the once-per-target ledger on a confirmed launch. */
		final int ledgerSkillId;
		final int repeatMs;
		final int priority;
		final double preference;
		/** True for a CONTROL entry: its landed/failed result feeds the retry estimate (see {@link #controlWorthIt}). */
		final boolean control;
		/** The authored Auto Attack window (ms) that starts once this cast has actually gone off; 0 for none. */
		int attackAfterMs;
		/** Hot hunting 2.0 skill value (damage a second, MP counted as rest time) of an allowed damage ROTATION cast; -infinity otherwise. */
		double value = Double.NEGATIVE_INFINITY;

		CastAction(Skill skill, Creature target, boolean oncePerTarget, int focusObjectId, int ledgerSkillId)
		{
			this(skill, target, oncePerTarget, focusObjectId, ledgerSkillId, 0, 100, 0);
		}

		CastAction(Skill skill, Creature target, boolean oncePerTarget, int focusObjectId, int ledgerSkillId, int repeatMs, int priority, double preference)
		{
			this(skill, target, oncePerTarget, focusObjectId, ledgerSkillId, repeatMs, priority, preference, false);
		}

		CastAction(Skill skill, Creature target, boolean oncePerTarget, int focusObjectId, int ledgerSkillId, int repeatMs, int priority, double preference, boolean control)
		{
			this.control = control;
			this.skill = skill;
			this.target = target;
			this.oncePerTarget = oncePerTarget;
			this.focusObjectId = focusObjectId;
			this.ledgerSkillId = ledgerSkillId;
			this.repeatMs = repeatMs;
			this.priority = priority;
			this.preference = preference;
		}
	}

	/**
	 * Per-member playstyle runtime state, owned by the party manager's Member record. The playstyle
	 * resolves lazily on first use and re-resolves whenever the data generation changes, so a
	 * {@code //phantom playstyle} reload applies to members already in the field.
	 */
	public static class PlayState
	{
		Playstyle playstyle; // the resolved lineage playstyle (null when the class has none)
		boolean lookedUp;
		long chargeHoldUntil; // charging up outside combat: stay put until the builder can be cast again
		long nextCastAt; // pacing gate; PANIC ignores it
		/** Debuff and control skills (ids) a Living Population bot's cold verdict took out of its plan ({@code FightSim.droppedEffects}): {@link #pick} leaves those entries out. Empty for every other phantom. */
		public volatile Set<Integer> skippedSetups = Set.of();
		/** Hot hunting 2.0 (HotSkillValue): among the damage ROTATION casts the playstyle allows now, {@link #pick} takes the best value, not the first. */
		public volatile boolean valueOrder;
		/** With {@link #valueOrder}: whether its MP is priced as sitting time (a class that sits for MP); else MP is free (FPC-714). */
		public volatile boolean valueRestMp = true;
		final PhantomCombatController.State combat = new PhantomCombatController.State();
		// Once-per-target ledger: skill ids already spent, per target object id. An LRU bounded map (not a single
		// current-target set) so a boss -> add -> boss switch does NOT reopen OPENER/ONCE_PER_TARGET on the boss.
		final Map<Integer, Set<Integer>> castLedger = Collections.synchronizedMap(new LinkedHashMap<>(32, 0.75f, true)
		{
			@Override
			protected boolean removeEldestEntry(Map.Entry<Integer, Set<Integer>> eldest)
			{
				return size() > LEDGER_MAX_TARGETS;
			}
		});
		public List<Integer> parkedIds; // autoSkills parked at recruit time so AutoUse doesn't compete (restored on release)
		public List<Integer> parkedBuffIds; // playstyle-listed ids pulled out of autoBuffs (PANIC/LIMIT self-buffs AutoUse would burn at full HP)
		int parkedGeneration = -1; // data generation the current parking reflects; a reload bump re-parks (see syncParkingIfReloaded)
		boolean controllerOwned;
		// Auto Attack window (attackAfterMs): until this time ordinary offensive skills against this focus wait, so the
		// weapon keeps swinging. Written by the cast-outcome watch when a cast is released (finished, hit or not), read by pick and pickFallback.
		volatile long offenseHoldUntil;
		volatile int offenseHoldFocus;
		boolean parkedController;
		boolean parkedFallback;

		int generation = -1; // data generation this resolution came from
		// Skills the server rejected recently (skill id -> when): not tried again for a short backoff, so a cast the core
		// refuses (wrong weapon, lost target, failed condition) does not repeat every tick. See markRejected.
		final Map<Integer, Long> rejectedAt = new HashMap<>();
		// Kill-time estimate for the current target (see durable): recomputed at most once per DURABLE_CACHE_MS.
		int killFocusId;
		long killAt;
		double killSeconds;
		double killDps;
		// Control results against players: (target, skill) -> {attempts, landed}. The last launched control cast waits
		// in ctl* until its cast has finished, then settleControl checks whether the effect is on the target.
		final Map<Long, int[]> controlTries = Collections.synchronizedMap(new LinkedHashMap<>(32, 0.75f, true)
		{
			@Override
			protected boolean removeEldestEntry(Map.Entry<Long, int[]> eldest)
			{
				return size() > CONTROL_MAX_TARGETS;
			}
		});
		int ctlFocusId;
		int ctlSkillId;
		long ctlSettleAt;

		/** Forces re-resolution when the data has been reloaded, so an edit applies without re-recruiting. */
		void refreshIfReloaded()
		{
			final int current = PhantomPlaystyleData.getInstance().getGeneration();
			if (generation != current)
			{
				generation = current;
				lookedUp = false;
			}
		}
	}

	/**
	 * The skills of {@code playstyle} this player can actually act on right now: known (learned) and inside
	 * the entry's level window. This is what makes parking safe - a lineage whose playstyle lists only
	 * skills the member has not reached yet must NOT have its AutoUse emptied, or it would fight with
	 * nothing at all.
	 */
	/** The cold bot sim's virtual clock for this thread while it replays a hot pick (cold sim 4.0 step 2), else unset. */
	private static final ThreadLocal<long[]> VIRTUAL_NOW = new ThreadLocal<>();

	/** @return the time the engine decides at: the wall clock, or the cold sim's virtual clock while it replays a pick */
	static long now()
	{
		final long[] virtual = VIRTUAL_NOW.get();
		return (virtual != null) ? virtual[0] : System.currentTimeMillis();
	}

	/**
	 * Cold sim 4.0: the engine decides at this time on this thread (a cast timeline replayed on an unspawned character), until {@link #clearVirtualNow}.
	 * @param now the virtual time, in ms
	 */
	public static void setVirtualNow(long now)
	{
		long[] virtual = VIRTUAL_NOW.get();
		if (virtual == null)
		{
			virtual = new long[1];
			VIRTUAL_NOW.set(virtual);
		}
		virtual[0] = now;
	}

	/** Back to the wall clock on this thread. */
	public static void clearVirtualNow()
	{
		VIRTUAL_NOW.remove();
		VIRTUAL_PACK.remove();
	}

	/** Cold sim 4.0: the monsters a replayed pick sees around its focus (a pulled pack), 0 for none set. */
	private static final ThreadLocal<int[]> VIRTUAL_PACK = new ThreadLocal<>();

	/**
	 * Cold sim 4.0: while a pick is replayed on an unspawned character there is no world to count a pack in, so the timeline
	 * says how many of the pack still stand (the MOBS_NEAR count), until {@link #clearVirtualNow}.
	 * @param pack the monsters standing, the focus included
	 */
	public static void setVirtualPack(int pack)
	{
		int[] virtual = VIRTUAL_PACK.get();
		if (virtual == null)
		{
			virtual = new int[1];
			VIRTUAL_PACK.set(virtual);
		}
		virtual[0] = pack;
	}

	private static int usableCount(Player npc, Playstyle playstyle)
	{
		if (playstyle == null)
		{
			return 0;
		}
		final int level = npc.getLevel();
		int count = 0;
		for (PlayEntry entry : playstyle.entries)
		{
			// PULL entries are pull-only openers the combat rotation never fires, so they must not, on their own,
			// count as "this playstyle can field something" - otherwise a class listing only a PULL tag would be
			// parked out of AutoUse and then stand silent in a fight (pick() skips PULL).
			if ((entry.use != Use.PULL) && entry.appliesAt(level) && everyday(entry) && (npc.getKnownSkill(entry.skillId) != null))
			{
				count++;
			}
		}
		return count;
	}

	/**
	 * Counts the learned, level-fitting damage entries (OPENER, ROTATION, AOE) of a playstyle. MISSING_ONLY fallback asks
	 * this, not {@link #usableCount}, so a playstyle that lists only buffs, debuffs, panic or stance skills at this level
	 * still lets fallback supply the attack skills it is missing.
	 * @param npc the phantom
	 * @param playstyle the class playstyle, may be null
	 * @return how many damage entries the phantom can field now
	 */
	static int offensiveCount(Player npc, Playstyle playstyle)
	{
		if (playstyle == null)
		{
			return 0;
		}
		final int level = npc.getLevel();
		int count = 0;
		for (PlayEntry entry : playstyle.entries)
		{
			if (((entry.use == Use.OPENER) || (entry.use == Use.ROTATION) || (entry.use == Use.AOE)) && entry.appliesAt(level) && everyday(entry) && (npc.getKnownSkill(entry.skillId) != null))
			{
				count++;
			}
		}
		return count;
	}

	/** Conditions that pick out a kind of target an ordinary hunt never meets (FPC-772). */
	private static final java.util.EnumSet<Cond> NARROW_TARGET = java.util.EnumSet.of(Cond.PVP, Cond.TARGET_FIGHTER, Cond.TARGET_MAGE, Cond.TARGET_HAS_CP, Cond.TARGET_SERVITOR, Cond.TARGET_UNDEAD);

	/**
	 * FPC-772: whether an entry can fire against an ordinary monster. A healer's playstyle lists only undead nukes and PvP controls; counted,
	 * they would park its AutoUse and stop the fallback, so a hunting Cleric would never nuke a living monster again.
	 */
	private static boolean everyday(PlayEntry entry)
	{
		if (entry.mode == PhantomPlaystyleData.Mode.PVP)
		{
			return false;
		}
		for (Cond cond : entry.conds)
		{
			if (NARROW_TARGET.contains(cond))
			{
				return false;
			}
		}
		return true;
	}

	/**
	 * Selects eligible class tactics by action priority and ordinary damage preference. With the controller
	 * disabled, retains the previous first-eligible XML selector. Supports have a dedicated support tick.
	 * @param npc the phantom
	 * @param focus the mob the party wants dead (never null)
	 * @param state the member's playstyle runtime state
	 * @param healerReady a live party healer with MP exists (gates LIMIT entries)
	 * @param underAttack something is actively coming at this member (gates PANIC entries)
	 * @param mpReservePercent below this own-MP percent, spending entries are skipped (PANIC/LIMIT exempt)
	 * @param roleName the member's party role name, used to resolve role-split lineages
	 */
	public static CastAction pick(Player npc, Creature focus, PlayState state, boolean healerReady, boolean underAttack, int mpReservePercent, String roleName)
	{
		return pick(npc, focus, state, healerReady, underAttack, mpReservePercent, roleName, false);
	}

	private static CastAction pick(Player npc, Creature focus, PlayState state, boolean healerReady, boolean underAttack, int mpReservePercent, String roleName, boolean probe)
	{
		final int classId = npc.getPlayerClass().getId();
		state.refreshIfReloaded();
		settleControl(state, focus);
		if (!state.lookedUp)
		{
			state.lookedUp = true;
			state.playstyle = PhantomPlaystyleData.getInstance().getPlaystyle(classId, roleName);
		}
		if (state.playstyle == null)
		{
			return null;
		}
		final List<PlayEntry> entries = state.playstyle.entries;
		if (entries.isEmpty())
		{
			return null;
		}
		final int level = npc.getLevel();

		// The once-per-target ledger for THIS focus (created on first sight, remembered across target switches so
		// returning to a boss after tagging an add does not reopen its OPENER / ONCE_PER_TARGET entries).
		final Set<Integer> spentOnFocus = state.castLedger.computeIfAbsent(focus.getObjectId(), k -> ConcurrentHashMap.newKeySet());

		final long now = now();
		final boolean paced = now < state.nextCastAt;
		final int mpPercent = npc.getCurrentMpPercent();
		final boolean modern = FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER;
		final boolean caster = casterRole(npc, roleName);
		final boolean pressure = modern && PhantomCombatActions.pressure(npc, underAttack);
		final Context context = modern ? PhantomCombatActions.context(npc, focus, pressure) : Context.SOLO_PVE;
		CastAction best = null;

		for (PlayEntry entry : entries)
		{
			// PULL is a pull-only opener consumed by the party manager's pull hook, never part of the combat
			// rotation - so a manager-owned taunt or a cheap tag nuke listed for pulling is not spammed in a fight.
			if (entry.use == Use.PULL)
			{
				continue;
			}
			// Outside its authored level window (a level 80 archer has outgrown Power Shot).
			if (!entry.appliesAt(level) || ((entry.skillId == 254) && !PhantomManager.canUseSpoil(npc)))
			{
				continue;
			}
			// A debuff or control skill that does not pay at this spot (the bot's cold verdict): the same cut the cold plan makes.
			if (((entry.use == Use.DEBUFF) || (entry.use == Use.CONTROL)) && state.skippedSetups.contains(entry.skillId))
			{
				continue;
			}
			// A raid's add (Queen Ant's nurses, a boss's guards) is burned down, not set up: its debuffs are spent on the boss.
			if ((entry.use == Use.DEBUFF) && (focus instanceof Attackable) && ((Attackable) focus).isRaidMinion())
			{
				continue;
			}
			// A raid's own resist skills (DefenceTrait: Shock, Hold, Sleep, Boss...) make a stun or debuff all but never land: the cast
			// costs its time for a hit the weapon rotation beats, so it is not cast there (the server's own chance, not a guess).
			if (((entry.use == Use.CONTROL) || (entry.use == Use.DEBUFF)) && raidResists(npc, focus, npc.getKnownSkill(entry.skillId)))
			{
				continue;
			}
			// Emergencies outrank the human pacing beat; everything else respects it.
			if (!probe && (modern ? !state.combat.reactionReady(now) : paced) && (entry.use != Use.PANIC))
			{
				continue;
			}
			// An Auto Attack window holds only ordinary damage. Openers, stances, control, debuffs, area skills, PANIC and
			// LIMIT stay free, so the window never delays a tactical or emergency action.
			if (modern && !probe && (entry.use == Use.ROTATION) && offenseHeld(state, focus, now))
			{
				continue;
			}
			// Below the role's MP reserve only survival spending is allowed.
			if (!modern && (mpPercent < mpReservePercent) && !entry.use.self())
			{
				continue;
			}
			final boolean oncePerTarget = (entry.use == Use.OPENER) || entry.conds.contains(Cond.ONCE_PER_TARGET);
			// OPENER is once-per-engagement by contract; ONCE_PER_TARGET says so explicitly. The per-target ledger
			// (above) makes either fire at most once against this focus, even across target switches.
			if (oncePerTarget && spentOnFocus.contains(entry.skillId))
			{
				continue;
			}
			if (!modern && PhantomSkillFallbackRules.backedOff(rejectedAt(state, entry.skillId), now))
			{
				continue; // the server refused it a moment ago; give it a short rest
			}
			final Skill skill = npc.getKnownSkill(entry.skillId);
			if ((skill == null) || npc.isSkillDisabled(skill) || (!modern && (npc.getCurrentMp() < skill.getMpConsume())) || !PhantomBuffs.canAffordReagent(npc, skill))
			{
				continue;
			}
			// A stance already on stays on: casting a live toggle again would do nothing (callSkill ignores it).
			if ((entry.use == Use.STANCE) && npc.isAffectedBySkill(entry.skillId))
			{
				continue;
			}
			final boolean selfCast = entry.use.self() || (entry.use == Use.STANCE) || (skill.getTargetType() == TargetType.SELF);
			final double cost = PhantomCombatActions.mpCost(npc, skill);
			if (modern && !entry.use.self() && (entry.use != Use.STANCE) && !PhantomCombatPolicy.affordable(caster, npc.getCurrentMp(), npc.getMaxMp(), cost, mpReservePercent))
			{
				continue;
			}
			if (modern && entry.conds.contains(Cond.CHARGES_BELOW))
			{
				continue; // a builder is selected only as part of an affordable spender plan below
			}
			if (modern && !selfCast && ((entry.use == Use.CONTROL) || (entry.use == Use.DEBUFF)) && PhantomCombatPolicy.suppressSetup(entry.conds.contains(Cond.NOT_SPOILED) || entry.conds.contains(Cond.MOBS_UNSPOILED), context, pressure, durable(npc, focus, state, skill)))
			{
				continue; // do not spend a setup cast on an ordinary safe farming target
			}
			if (modern && !selfCast && (entry.use == Use.ROTATION) && !PhantomCombatPolicy.authoredRotation(roleName, context, skill.getCastRange(), skill.isMagic()))
			{
				continue;
			}
			if (!modern && !selfCast && !inReach(npc, focus, skill))
			{
				continue; // out of range - positioning/auto-attack closes the gap, retry next tick
			}
			if (!conditionsPass(npc, focus, state, entry, skill, healerReady, underAttack))
			{
				continue;
			}
			final Creature target = selfCast ? npc : focus;
			if (modern && !state.combat.ready(entry.skillId, target.getObjectId(), now))
			{
				continue;
			}
			// Last word goes to the skill's own cast-time preconditions (behind checks, HP gates, weapon
			// checks) so the engine never queues a cast the core would reject with a failure message.
			if (modern ? (PhantomCombatActions.availability(npc, target, skill, npc.getCharges()) == Availability.UNAVAILABLE) : !skill.checkCondition(npc, target, false))
			{
				continue;
			}
			final int pace = (entry.paceMs > 0) ? entry.paceMs : DEFAULT_PACE_MS;
			if (modern)
			{
				final int priority = ((entry.use == Use.ROTATION) && !caster) ? 200 : PhantomCombatPolicy.priority(entry.use.name());
				final double preference = caster ? damagePreference(npc, focus, skill, true) : 0;
				if (!selfCast && (entry.use == Use.ROTATION) && !caster && obviousWaste(npc, focus, skill))
				{
					continue;
				}
				if (!selfCast && (entry.use == Use.ROTATION) && !caster && weaponBetter(npc, focus, state, entry, skill, roleName, context, pressure))
				{
					continue; // plain farming: the weapon hits it would interrupt are worth more than this cast
				}
				if ((priority == 100) && !Double.isFinite(preference))
				{
					continue; // a damage cast must improve on the weapon attacks it interrupts
				}
				if ((entry.use == Use.CONTROL) && (skill.getAbnormalTime() > 0) && (focus instanceof Player enemy) && !controlWorthIt(npc, enemy, state, skill))
				{
					continue; // the odds of landing it, against the damage the cast gives up, no longer favor another try
				}
				final CastAction candidate = new CastAction(skill, target, oncePerTarget, focus.getObjectId(), entry.skillId, (entry.paceMs > 0) ? entry.paceMs : (caster ? 0 : 1500), priority, preference, entry.use == Use.CONTROL);
				// Weapon users only: a caster's window would make it stand idle or walk into melee.
				candidate.attackAfterMs = caster ? 0 : entry.attackAfterMs;
				if (state.valueOrder && !selfCast && (entry.use == Use.ROTATION))
				{
					candidate.value = skillValue(npc, focus, skill, state.valueRestMp);
				}
				// Skill value orders only damage casts of the same weight the playstyle already allows; anything else keeps the authored order.
				final boolean byValue = (best != null) && (candidate.priority == best.priority) && Double.isFinite(candidate.value) && Double.isFinite(best.value);
				if ((best == null) || (candidate.priority > best.priority) || (byValue ? (candidate.value > best.value) : ((priority == 100) && (best.priority == 100) && (candidate.preference > best.preference))))
				{
					best = candidate;
				}
				continue;
			}
			state.nextCastAt = now + pace + Rnd.get(PACE_JITTER_MS);
			// The once-per-target ledger is written by confirmCast AFTER the cast actually launches - not here. An
			// opener the core then rejects at doCast (out of range, interrupted, target gone) must stay retryable
			// instead of being permanently marked spent for the life of this target.
			return new CastAction(skill, target, oncePerTarget, focus.getObjectId(), entry.skillId);
		}
		if (modern && (probe || (state.combat.reactionReady(now) && !offenseHeld(state, focus, now))) && ((best == null) || (best.priority < 600)))
		{
			final CastAction plan = pickChargePlan(npc, focus, state, healerReady, underAttack, mpReservePercent, roleName, best);
			if ((plan != null) && ((best == null) || (plan.priority > best.priority)))
			{
				return plan;
			}
		}
		return best;
	}

	/** Authored physical tactics keep their order; ordinary caster damage competes with the learned baseline. */
	public static CastAction choose(Player npc, Creature focus, PlayState state, boolean healerReady, boolean underAttack, int reserve, String role)
	{
		return choose(npc, focus, state, healerReady, underAttack, reserve, role, false);
	}

	private static CastAction choose(Player npc, Creature focus, PlayState state, boolean healerReady, boolean underAttack, int reserve, String role, boolean probe)
	{
		final CastAction authored = pick(npc, focus, state, healerReady, underAttack, reserve, role, probe);
		if ((authored != null) && (!FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER || (authored.priority > 100) || Double.isFinite(authored.value)))
		{
			return authored; // a skill value ordered cast is not overridden by the fallback's older score (FPC-714)
		}
		final CastAction baseline = pickFallback(npc, focus, state, reserve, role, underAttack, probe);
		return ((baseline != null) && ((authored == null) || (baseline.preference > authored.preference))) ? baseline : authored;
	}

	/** Recovery probes the same selection path, ignoring only the shared reaction beat after a cast. */
	public static Availability combatAvailability(Player npc, Creature focus, PlayState state, boolean healerReady, boolean underAttack, int reserve, String role)
	{
		if ((focus == null) || focus.isAlikeDead())
		{
			return Availability.UNAVAILABLE;
		}
		if (npc.isCastingNow() || npc.isCastingSimultaneouslyNow())
		{
			return Availability.READY_NOW;
		}
		if ((state == null) || !state.controllerOwned)
		{
			Availability best = Availability.UNAVAILABLE;
			for (int id : npc.getAutoUseSettings().getAutoSkills())
			{
				final Skill nativeSkill = npc.getKnownSkill(id);
				if ((nativeSkill == null) || !ordinaryAttack(nativeSkill))
				{
					continue;
				}
				final Availability available = PhantomCombatActions.availability(npc, focus, nativeSkill, npc.getCharges());
				if (available == Availability.READY_NOW)
				{
					return available;
				}
				if (available == Availability.APPROACHABLE)
				{
					best = available;
				}
			}
			return best;
		}
		final CastAction action = choose(npc, focus, state, healerReady, underAttack, reserve, role, true);
		return (action == null) ? Availability.UNAVAILABLE : PhantomCombatActions.availability(npc, action.target, action.skill, npc.getCharges());
	}

	private static boolean obviousWaste(Player npc, Creature focus, Skill skill)
	{
		final double normal = 76 * npc.getPAtk(focus) / Math.max(1, focus.getPDef(npc));
		final int reach = (npc.getActiveWeaponItem() == null) ? 40 : npc.getStat().getPhysicalAttackRange();
		return PhantomCombatPolicy.obviousWaste(focus.getCurrentHp(), normal, LocationUtil.checkIfInRange(reach, npc, focus, false), skill.isOverhit(), false);
	}

	/**
	 * Whether a plain ALWAYS physical ROTATION entry should give way to the weapon on this tick: in ordinary farming (solo
	 * or a safe party, no pressure, a target that dies quickly) the cast must beat the weapon damage it interrupts, the same
	 * test caster damage and the learned baseline already pass. Class mechanics the estimate cannot see keep their authored
	 * use: dagger blows (crit based), bow skills, charge spenders, skills that also apply an effect, and any entry with an
	 * authored condition (REAR, TARGET_HP_BELOW and the like), as well as PvP, raids, durable targets and danger.
	 */
	private static boolean weaponBetter(Player npc, Creature focus, PlayState state, PlayEntry entry, Skill skill, String roleName, Context context, boolean pressure)
	{
		if ("DAGGER".equals(roleName) || "ARCHER".equals(roleName) || pressure || ((context != Context.SOLO_PVE) && (context != Context.PARTY_PVE_SAFE)))
		{
			return false;
		}
		if ((entry.conds.size() != 1) || !entry.conds.contains(Cond.ALWAYS) || (skill.getChargeConsumeCount() > 0) || (skill.getAbnormalTime() > 0) || skill.isMagic() || !ordinaryAttack(skill))
		{
			return false;
		}
		if (durable(npc, focus, state, skill))
		{
			return false;
		}
		return !Double.isFinite(damagePreference(npc, focus, skill, false));
	}

	private static CastAction pickChargePlan(Player npc, Creature focus, PlayState state, boolean healerReady, boolean underAttack, int reserve, String role, CastAction immediate)
	{
		final boolean readySpender = (immediate != null) && (immediate.skill.getChargeConsumeCount() > 0);
		int immediateOrder = Integer.MAX_VALUE;
		if (readySpender)
		{
			for (int index = 0; index < state.playstyle.entries.size(); index++)
			{
				if (state.playstyle.entries.get(index).skillId == immediate.skill.getId())
				{
					immediateOrder = index;
					break;
				}
			}
		}
		for (PlayEntry spender : state.playstyle.entries)
		{
			final Skill attack = npc.getKnownSkill(spender.skillId);
			if ((attack == null) || !spender.appliesAt(npc.getLevel()) || !spender.conds.contains(Cond.CHARGES)
				|| spender.use.self() || (spender.use == Use.PULL) || obviousWaste(npc, focus, attack))
			{
				continue;
			}
			if (((spender.use == Use.OPENER) || spender.conds.contains(Cond.ONCE_PER_TARGET))
				&& state.castLedger.getOrDefault(focus.getObjectId(), Set.of()).contains(spender.skillId))
			{
				continue;
			}
			final int required = Math.max(spender.chargesAtLeast, attack.getChargeConsumeCount());
			if ((required <= npc.getCharges()) || !conditionsPass(npc, focus, state, spender, attack, healerReady, underAttack, required)
				|| (PhantomCombatActions.availability(npc, focus, attack, required) == Availability.UNAVAILABLE)
				|| !state.combat.ready(attack.getId(), focus.getObjectId(), now()))
			{
				continue;
			}
			CastAction best = null;
			double bestCost = Double.POSITIVE_INFINITY;
			for (PlayEntry builder : state.playstyle.entries)
			{
				final Skill prepare = npc.getKnownSkill(builder.skillId);
				if ((prepare == null) || !builder.appliesAt(npc.getLevel()) || !builder.conds.contains(Cond.CHARGES_BELOW)
					|| !conditionsPass(npc, focus, state, builder, prepare, healerReady, underAttack))
				{
					continue;
				}
				final Creature target = (prepare.getTargetType() == TargetType.SELF) ? npc : focus;
				if ((PhantomCombatActions.availability(npc, target, prepare, npc.getCharges()) == Availability.UNAVAILABLE)
					|| !state.combat.ready(prepare.getId(), target.getObjectId(), now()))
				{
					continue;
				}
				final PhantomChargePlanner.Plan plan = PhantomChargePlanner.plan(npc.getCharges(), required, PhantomSkillFeasibility.builderCap(prepare, builder.chargesBelow),
					PhantomCombatActions.mpCost(npc, prepare), prepare.getHpConsume(), PhantomCombatActions.mpCost(npc, attack), attack.getHpConsume(),
					npc.getCurrentMp(), npc.getMaxMp(), npc.getCurrentHp(), npc.getMaxHp(), reserve);
				final double shots = npc.isChargedShot(ShotType.SOULSHOTS) ? 2 : 1;
				final double ordinaryHit = 76 * npc.getPAtk(focus) * shots / Math.max(1, focus.getPDef(npc));
				final double builderHit = (target == npc) ? 0 : ordinaryHit + 76 * Math.max(0, prepare.getPower(npc, focus, focus instanceof Player, focus instanceof Monster)) * (Formulas.soulshotDoublesSkillPower(prepare) ? shots : 1) / Math.max(1, focus.getPDef(npc));
				final boolean survivesSetup = (plan != null) && PhantomChargePlanner.survivesSetup(focus.getCurrentHp(), ordinaryHit * plan.casts(), builderHit * plan.casts());
				if (!PhantomChargePlanner.preferPlan(plan, readySpender, state.playstyle.entries.indexOf(spender), immediateOrder, survivesSetup))
				{
					continue;
				}
				// Prefer a ready ranged damage builder over a self builder at equal resource cost.
				final double cost = plan.mpCost() + plan.hpCost() / Math.max(1, npc.getMaxHp())
					+ ((target == npc) ? 1 : 0) + ((PhantomCombatActions.availability(npc, target, prepare, npc.getCharges()) == Availability.APPROACHABLE) ? 2 : 0);
				if (cost < bestCost)
				{
					bestCost = cost;
					best = new CastAction(prepare, target, false, focus.getObjectId(), prepare.getId(), builder.paceMs, 201, 0);
				}
			}
			if (best != null)
			{
				return best; // authored spender order decides which complete plan is wanted
			}
		}
		return null;
	}

	private static boolean casterRole(Player npc, String role)
	{
		return "NUKER".equals(role) || (!PhantomManager.usesPhysicalAttacks(npc, npc.isMageClass()) && PhantomManager.knowsAttackSpell(npc));
	}

	private static double damagePreference(Player npc, Creature focus, Skill skill, boolean caster)
	{
		final double power = skill.getPower(npc, focus, focus instanceof Player, focus instanceof Monster);
		if ((power <= 0) || !ordinaryAttack(skill))
		{
			return Double.NEGATIVE_INFINITY;
		}
		final double weaponDamage = weaponHit(npc, focus);
		final double estimate = hitEstimate(npc, focus, skill, power, weaponDamage);
		final int castMs = Math.max(550, Formulas.calcAtkSpd(npc, skill, skill.getHitTime() + skill.getCoolTime()));
		final double lost = weaponDamage * castMs / Math.max(1, npc.calculateTimeBetweenAttacks() + npc.calculateReuseTime(npc.getActiveWeaponItem()));
		return PhantomCombatPolicy.damageScore(estimate, focus.getCurrentHp(), PhantomCombatActions.mpCost(npc, skill), castMs, lost, caster, (npc.getCurrentHpPercent() < 65) && skill.hasEffectType(EffectType.HP_DRAIN));
	}

	/**
	 * Hot hunting 2.0 skill value: the damage a cast does (no more than the target has left) for the time it takes, its MP counted as the
	 * time sitting to get it back ({@link HotFightRules#skillValue}).
	 * @return damage a second, or -infinity for a skill that does no ordinary damage
	 */
	private static double skillValue(Player npc, Creature focus, Skill skill, boolean restMp)
	{
		final double power = skill.getPower(npc, focus, focus instanceof Player, focus instanceof Monster);
		if ((power <= 0) || !ordinaryAttack(skill))
		{
			return Double.NEGATIVE_INFINITY;
		}
		final double damage = Math.min(hitEstimate(npc, focus, skill, power, weaponHit(npc, focus)), Math.max(0, focus.getCurrentHp()));
		final int castMs = Math.max(550, Formulas.calcAtkSpd(npc, skill, skill.getHitTime() + skill.getCoolTime()));
		// The core's regen is per regen period and already counts how it stands now; sitting regenerates 1.5 times the base, standing 1.1,
		// running 0.7 (Formulas.calcMpRegen).
		final double now = npc.isSitting() ? 1.5 : (!npc.isMoving() ? 1.1 : (npc.isRunning() ? 0.7 : 1.0));
		final double sittingPerSecond = (Formulas.calcMpRegen(npc) * (1.5 / now) * 1000) / Math.max(1, Formulas.getRegeneratePeriod(npc));
		return HotFightRules.skillValue(damage, castMs, restMp ? PhantomCombatActions.mpCost(npc, skill) : 0, sittingPerSecond);
	}

	/** One ordinary weapon hit, from the core's base formula. Crits, resists and proc effects are not predicted. */
	private static double weaponHit(Player npc, Creature focus)
	{
		final double shots = npc.isChargedShot(ShotType.SOULSHOTS) ? 2 : 1;
		return 76 * npc.getPAtk(focus) * shots / Math.max(1, focus.getPDef(npc));
	}

	/** One cast of {@code skill} (with its power already resolved), from the same base formula as {@link #weaponHit}. */
	private static double hitEstimate(Player npc, Creature focus, Skill skill, double power, double weaponDamage)
	{
		if (!skill.isMagic())
		{
			return weaponDamage + (76 * power / Math.max(1, focus.getPDef(npc)));
		}
		final double magicShots = npc.isChargedShot(ShotType.BLESSED_SPIRITSHOTS) ? 4 : (npc.isChargedShot(ShotType.SPIRITSHOTS) ? 2 : 1);
		return 91 * Math.sqrt(Math.max(0, npc.getMAtk(focus, skill) * magicShots)) * power / Math.max(1, focus.getMDef(npc, skill));
	}

	private static long controlKey(int focusObjectId, int skillId)
	{
		return ((long) focusObjectId << 32) | skillId;
	}

	/** Reads the result of the last launched control cast once it has finished: it landed if its effect is on the target. */
	private static void settleControl(PlayState state, Creature focus)
	{
		if ((state.ctlSettleAt == 0) || (now() < state.ctlSettleAt))
		{
			return;
		}
		state.ctlSettleAt = 0;
		if ((focus != null) && (focus.getObjectId() == state.ctlFocusId) && focus.isAffectedBySkill(state.ctlSkillId))
		{
			final int[] tries = state.controlTries.get(controlKey(state.ctlFocusId, state.ctlSkillId));
			if (tries != null)
			{
				tries[1]++;
			}
		}
	}

	/**
	 * Whether {@code skill} brings an effect (stun, debuff, DoT, root...) that {@code focus}, a raid, resists nearly always: the server's
	 * landing chance ({@link Formulas#calcEffectChance}, which reads the raid's DefenceTrait skills and debuff immunity) is under
	 * {@link #RAID_MIN_LAND}, or its stun can never start on a raid (the Stun effect refuses every raid whatever the landing chance, see
	 * {@link ColdHits#holdCanStart}), so an archer no longer fires Stunning Shot at a boss again and again (FPC-515). Plain damage skills
	 * have no effect to land and are never held back here.
	 */
	private static boolean raidResists(Player npc, Creature focus, Skill skill)
	{
		return (skill != null) && focus.isRaid() && skill.hasNegativeEffect() && (skill.getAbnormalTime() > 0) && (!ColdHits.holdCanStart(skill, npc, focus) || (Formulas.calcEffectChance(npc, focus, skill) < RAID_MIN_LAND));
	}

	/**
	 * Whether another attempt at a control skill against a player is worth it. Only for controls that last: Trick, Switch
	 * and Provoke change the target's aggro instantly, have no duration to weigh, and keep their own conditions. A landed control saves the damage the
	 * enemy would deal during it, and a try gives up the member's own damage for the cast (less what the skill itself
	 * hits for), so a try pays when {@code landRate x duration x enemyDps > cast x ownDps}. The land rate starts at the
	 * server's own chance for this skill against this target and moves toward what the fight shows (a miss lowers it,
	 * a landing raises it), so a resistant target is given up on. A target that dies before the cast finishes is not
	 * worth controlling at all.
	 */
	private static boolean controlWorthIt(Player npc, Player enemy, PlayState state, Skill skill)
	{
		final int[] tries = state.controlTries.get(controlKey(enemy.getObjectId(), skill.getId()));
		final double landRate = ((tries == null ? 0 : tries[1]) + (CONTROL_PRIOR_TRIES * Formulas.calcEffectChance(npc, enemy, skill) / 100)) / ((tries == null ? 0 : tries[0]) + CONTROL_PRIOR_TRIES);
		final double castSeconds = Math.max(550, Formulas.calcAtkSpd(npc, skill, skill.getHitTime() + skill.getCoolTime())) / 1000.0;
		final double mine = damagePerSecond(npc, enemy);
		if ((mine > 0) && ((enemy.getCurrentHp() / mine) <= castSeconds))
		{
			return false; // it dies before the cast finishes
		}
		final double power = skill.getPower(npc, enemy, true, false);
		final double ownHit = (power > 0) ? hitEstimate(npc, enemy, skill, power, weaponHit(npc, enemy)) : 0;
		final double given = Math.max(0, (castSeconds * mine) - ownHit);
		return landRate * skill.getAbnormalTime() * damagePerSecond(enemy, npc) > given;
	}

	/**
	 * A target worth a setup cast (debuff, control, a limit skill): a raid, or one the member needs
	 * {@link #DURABLE_SECONDS} or longer to bring down from its present HP. A damage-over-time skill is judged on its own
	 * numbers instead (see {@link #dotPays}). Judged against the member's own damage, so it scales with level and gear
	 * and treats a player the same as a monster. The kill-time estimate is reused for a second per target.
	 */
	private static boolean durable(Player npc, Creature focus, PlayState state, Skill skill)
	{
		if (focus.isRaid())
		{
			return true;
		}
		final long now = now();
		if ((state.killFocusId != focus.getObjectId()) || ((now - state.killAt) > DURABLE_CACHE_MS))
		{
			state.killFocusId = focus.getObjectId();
			state.killAt = now;
			state.killDps = damagePerSecond(npc, focus);
			state.killSeconds = (state.killDps > 0) ? (focus.getCurrentHp() / state.killDps) : Double.MAX_VALUE;
		}
		final double dot = damageOverTime(skill);
		return (dot > 0) ? dotPays(npc, focus, state, skill, dot) : (state.killSeconds >= DURABLE_SECONDS);
	}

	/** What {@code skill} deals each second while it lasts, summed over its damage-over-time effects. */
	private static double damageOverTime(Skill skill)
	{
		double total = 0;
		final List<AbstractEffect> effects = skill.getEffects(EffectScope.GENERAL);
		if (effects != null)
		{
			for (AbstractEffect effect : effects)
			{
				total += effect.getDamagePerSecond();
			}
		}
		return total;
	}

	/**
	 * Whether casting a damage-over-time skill beats spending the same cast on the member's own damage: the chance it
	 * lands, times what it deals while the target is still alive (at most its duration, and until the member's damage
	 * plus the DoT has killed it), against the damage the cast time gives up.
	 */
	private static boolean dotPays(Player npc, Creature focus, PlayState state, Skill skill, double dot)
	{
		if (state.killDps <= 0)
		{
			return true; // the member cannot hurt it at all; the DoT is the only damage there is
		}
		final double castSeconds = Math.max(550, Formulas.calcAtkSpd(npc, skill, skill.getHitTime() + skill.getCoolTime())) / 1000.0;
		final double alive = Math.min(skill.getAbnormalTime(), focus.getCurrentHp() / (state.killDps + dot));
		return (Formulas.calcEffectChance(npc, focus, skill) / 100) * dot * alive > castSeconds * state.killDps;
	}

	/** The member's best sustained damage against {@code focus}: weapon swings or its strongest single-target attack skill, whichever is higher. */
	private static double damagePerSecond(Player npc, Creature focus)
	{
		final double weaponDamage = weaponHit(npc, focus);
		double best = weaponDamage * 1000 / Math.max(1, npc.calculateTimeBetweenAttacks() + npc.calculateReuseTime(npc.getActiveWeaponItem()));
		for (Skill skill : npc.getAllSkills())
		{
			if ((skill.getTargetType() != TargetType.ONE) || !ordinaryAttack(skill) || PhantomSkillFallbackRules.neverCast(skill.getId()))
			{
				continue;
			}
			final double power = skill.getPower(npc, focus, focus instanceof Player, focus instanceof Monster);
			if (power <= 0)
			{
				continue;
			}
			final int castMs = Math.max(550, Formulas.calcAtkSpd(npc, skill, skill.getHitTime() + skill.getCoolTime()));
			best = Math.max(best, hitEstimate(npc, focus, skill, power, weaponDamage) * 1000 / Math.max(castMs, skill.getReuseDelay()));
		}
		return best;
	}

	/**
	 * How far a caster driven by this playstyle should stand to fight: the shortest cast range among the entries that
	 * fire on an ordinary single target at the member's level (ROTATION and OPENER) and that it knows, counting only
	 * ranged spells of at least {@code minRange}. Retired entries (outside their level window), pack-gated AOE entries,
	 * pull tags and self-casts never set it, so a spell the engine will not cast (Flame Strike after 45) cannot drag the
	 * caster in.
	 * @return that range, or {@code 0} when the member has no playstyle or no such entry
	 */
	public static int rotationReach(Player npc, PlayState state, String roleName, int minRange)
	{
		if (state == null)
		{
			return 0;
		}
		state.refreshIfReloaded();
		if (!state.lookedUp)
		{
			state.lookedUp = true;
			state.playstyle = PhantomPlaystyleData.getInstance().getPlaystyle(npc.getPlayerClass().getId(), roleName);
		}
		if (state.playstyle == null)
		{
			return 0;
		}
		final int level = npc.getLevel();
		int reach = 0;
		for (PlayEntry entry : state.playstyle.entries)
		{
			if (((entry.use != Use.ROTATION) && (entry.use != Use.OPENER)) || !entry.appliesAt(level))
			{
				continue;
			}
			final Skill skill = npc.getKnownSkill(entry.skillId);
			if ((skill == null) || (skill.getTargetType() == TargetType.SELF) || (skill.getCastRange() < minRange))
			{
				continue;
			}
			reach = (reach == 0) ? skill.getCastRange() : Math.min(reach, skill.getCastRange());
		}
		return reach;
	}

	/**
	 * Records a once-per-target cast in the member's ledger. Called by the party manager ONLY after {@code doCast}
	 * has actually put the phantom into a casting state - so the OPENER / ONCE_PER_TARGET slot is spent on a real
	 * launch, never on a decision the engine core silently refused. A no-op for ordinary (repeatable) casts.
	 * @param state the member's playstyle runtime state (holds the per-target ledger)
	 * @param action the action returned by {@link #pick} that has now launched
	 */
	public static void confirmCast(PlayState state, CastAction action)
	{
		if (action == null)
		{
			return;
		}
		if (action.control && (action.target instanceof Player))
		{
			state.controlTries.computeIfAbsent(controlKey(action.focusObjectId, action.ledgerSkillId), k -> new int[2])[0]++;
			state.ctlFocusId = action.focusObjectId;
			state.ctlSkillId = action.ledgerSkillId;
			state.ctlSettleAt = now() + action.skill.getHitTime() + action.skill.getCoolTime() + CONTROL_SETTLE_MS;
		}
		if (action.oncePerTarget)
		{
			state.castLedger.computeIfAbsent(action.focusObjectId, k -> ConcurrentHashMap.newKeySet()).add(action.ledgerSkillId);
		}
	}

	/**
	 * Clears the pacing beat, so the next {@link #pick} may cast at once. Called when a PvP engagement starts, so the
	 * opener is not held back by the pacing a PvE skill left.
	 */
	public static void resetPacing(PlayState state)
	{
		if (state != null)
		{
			state.nextCastAt = 0;
			state.combat.resetReaction();
			state.offenseHoldUntil = 0;
		}
	}

	/**
	 * Forgets the once-per-target ledger for one target, so its OPENER and ONCE_PER_TARGET entries can fire again. Called
	 * when a PvP engagement ends, so a later, separate fight with the same player opens the same way.
	 */
	public static void forgetTarget(PlayState state, int objectId)
	{
		if (state != null)
		{
			state.castLedger.remove(objectId);
			state.controlTries.keySet().removeIf(key -> (key >> 32) == objectId);
		}
	}

	/**
	 * Forgets the whole once-per-target ledger (end of an Olympiad match: the next match opens fresh).
	 */
	public static void forgetAllTargets(PlayState state)
	{
		if (state != null)
		{
			state.castLedger.clear();
			state.controlTries.clear();
			state.offenseHoldUntil = 0;
		}
	}

	/**
	 * Turns off every STANCE toggle of the member's playstyle that is on, so a stance that drains MP (Vicious Stance)
	 * does not keep burning it while the member rests or walks between fights. The next fight turns it back on.
	 * @param npc the phantom
	 * @param state the member's playstyle runtime state (a no-op until the playstyle has been resolved)
	 */
	public static void dropStances(Player npc, PlayState state)
	{
		if ((state == null) || (state.playstyle == null))
		{
			return;
		}
		for (PlayEntry entry : state.playstyle.entries)
		{
			if ((entry.use == Use.STANCE) && npc.isAffectedBySkill(entry.skillId))
			{
				npc.stopSkillEffects(SkillFinishType.REMOVED, entry.skillId);
			}
		}
	}

	/**
	 * Records that the server refused a cast this engine chose (the caller's {@code doCast} did not launch), so neither
	 * {@link #pick} nor {@link #pickFallback} offers it again for {@link PhantomSkillFallbackRules#REJECT_BACKOFF_MS}.
	 */
	public static void markRejected(PlayState state, CastAction action)
	{
		if ((state != null) && (action != null))
		{
			state.rejectedAt.put(action.skill.getId(), now());
		}
	}

	/** @return whether an Auto Attack window is holding ordinary offensive skills against {@code focus} right now */
	static boolean offenseHeld(PlayState state, Creature focus, long now)
	{
		return (focus != null) && offenseHeld(state, focus.getObjectId(), now);
	}

	static boolean offenseHeld(PlayState state, int focusId, long now)
	{
		if (now >= state.offenseHoldUntil)
		{
			return false;
		}
		if (state.offenseHoldFocus != focusId)
		{
			// A new focus ends the window for good, so switching A to B and back to A does not revive the old window.
			state.offenseHoldUntil = 0;
			return false;
		}
		return true;
	}

	/**
	 * Starts the Auto Attack window of a cast that was released (finished casting, whether it hit or not). A new focus ends it (target died or switched),
	 * so a window never carries over into another fight.
	 * @param state the phantom's play state
	 * @param focusId the focus the cast was aimed at
	 * @param durationMs the authored window
	 * @param at when the cast went off (wall clock live, the virtual clock in the cold sim)
	 */
	public static void startAttackWindow(PlayState state, int focusId, int durationMs, long at)
	{
		if ((state != null) && (durationMs > 0))
		{
			state.offenseHoldFocus = focusId;
			state.offenseHoldUntil = at + durationMs;
		}
	}

	private static long rejectedAt(PlayState state, int skillId)
	{
		final Long at = state.rejectedAt.get(skillId);
		return (at == null) ? 0 : at;
	}

	/**
	 * The fallback when {@link #pick} found nothing this tick: the best of the phantom's own single-target offensive
	 * skills that its playstyle does NOT list, so a class whose list has run thin at its level (a level 80 Spectral
	 * Dancer with only Arrest left) still fights with its real kit instead of only swinging. Listed skills stay under the
	 * playstyle's control (its level windows and conditions); dances, songs, toggles, passives, heals, buffs, area skills,
	 * taunts and the manager-owned skills in {@link PhantomSkillFallbackRules#neverCast} are never picked here. It shares
	 * the previous global pace and raw-power score only with the controller disabled. The controller uses direct
	 * damage capabilities, per-skill timing, post-cast MP reserves and interrupted weapon damage.
	 * @return the cast, or {@code null} to keep auto-attacking
	 */
	public static CastAction pickFallback(Player npc, Creature focus, PlayState state, int mpReservePercent)
	{
		return pickFallback(npc, focus, state, mpReservePercent, null, false, false);
	}

	private static CastAction pickFallback(Player npc, Creature focus, PlayState state, int mpReservePercent, String role, boolean underAttack, boolean probe)
	{
		if ((state == null) || (focus == null) || !FakePlayersConfig.PHANTOM_SKILL_FALLBACK)
		{
			return null;
		}
		// Only select for an actor whose offensive AutoUse is parked. Controller ownership also covers an eligible
		// learned kit without XML; the previous path requires a usable playstyle.
		if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER ? !state.controllerOwned : ((state.playstyle == null) || (usableCount(npc, state.playstyle) == 0)))
		{
			return null;
		}
		// MISSING_ONLY (the default): a class whose playstyle lists a damage skill it can use at this level keeps to its
		// list. A listed skill on cooldown, short of MP or failing its conditions is a quiet tick, not a missing
		// playstyle. A list with only buffs, debuffs, panic or stance skills does not count as having attacks.
		if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER && !FakePlayersConfig.PHANTOM_SKILL_FALLBACK_HYBRID && (offensiveCount(npc, state.playstyle) > 0))
		{
			return null;
		}
		final long now = now();
		final boolean modern = FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER;
		final boolean caster = casterRole(npc, role);
		final boolean pressure = modern && PhantomCombatActions.pressure(npc, underAttack);
		if (!probe && (modern ? (!state.combat.reactionReady(now) || offenseHeld(state, focus, now)) : ((now < state.nextCastAt) || (npc.getCurrentMpPercent() < mpReservePercent))))
		{
			return null;
		}
		final Set<Integer> listed = new HashSet<>();
		for (PlayEntry entry : (state.playstyle == null) ? List.<PlayEntry>of() : state.playstyle.entries)
		{
			listed.add(entry.skillId);
		}
		Skill best = null;
		double bestScore = Double.NEGATIVE_INFINITY;
		final boolean arena = arenaFight(npc, focus);
		for (Skill skill : npc.getAllSkills())
		{
			final int id = skill.getId();
			// The fixed per-skill test is public so modules can list the same skills (PhantomSkillChecks). Single-target
			// skills anywhere; area and aura skills only in an Olympiad match (FPC-129).
			if (listed.contains(id) || !PhantomSkillChecks.isFallbackCandidate(skill, arena))
			{
				continue;
			}
			final boolean area = arena && isAreaAttack(skill);
			if ((!modern && PhantomSkillFallbackRules.backedOff(rejectedAt(state, id), now)) || npc.isSkillDisabled(skill) || (npc.getCurrentMp() < (modern ? PhantomCombatActions.mpCost(npc, skill) : skill.getMpConsume())) || (npc.getCurrentHp() <= skill.getHpConsume()) || !PhantomBuffs.canAffordReagent(npc, skill))
			{
				continue;
			}
			if (modern && (!state.combat.ready(id, focus.getObjectId(), now) || !PhantomCombatPolicy.affordable(caster, npc.getCurrentMp(), npc.getMaxMp(), PhantomCombatActions.mpCost(npc, skill), mpReservePercent) || !PhantomCombatPolicy.worthwhile(role, caster, focus instanceof Player, pressure, durable(npc, focus, state, skill), PhantomCombatActions.mpCost(npc, skill), npc.getMaxMp(), skill.getCastRange(), skill.isMagic())))
			{
				continue; // ordinaryAttack is part of isFallbackCandidate with the controller on
			}
			if ((skill.getPower() <= 0) && focus.isAffectedBySkill(id))
			{
				continue; // a pure debuff already on the target
			}
			if ((skill.getPower() <= 0) && raidResists(npc, focus, skill))
			{
				continue; // a raid that shrugs the effect off: only its damage is left, and the rotation does that better
			}
			if (PhantomCombatPolicy.walksIntoMelee(caster, skill.getCastRange(), inReach(npc, focus, skill)))
			{
				continue;
			}
			if (modern ? (PhantomCombatActions.availability(npc, focus, skill, npc.getCharges()) == Availability.UNAVAILABLE)
				: (!(area ? areaHits(npc, focus, skill) : inReach(npc, focus, skill)) || !skill.checkCondition(npc, focus, false)))
			{
				continue;
			}
			final double score = modern ? damagePreference(npc, focus, skill, caster) : PhantomSkillFallbackRules.score(skill.getPower(), skill.getMpConsume());
			if (score > bestScore)
			{
				best = skill;
				bestScore = score;
			}
		}
		if (best == null)
		{
			return null;
		}
		if (!modern)
		{
			state.nextCastAt = now + DEFAULT_PACE_MS + Rnd.get(PACE_JITTER_MS);
		}
		return new CastAction(best, focus, false, focus.getObjectId(), best.getId(), caster ? 0 : 1500, 100, bestScore);
	}

	/**
	 * Out-of-combat preparation for a charge class: the self-cast charge-builder that tops the member up to the
	 * builder's own maximum (Focused Force / Sonic Focus: one charge per cast, the skill level is the cap), so every
	 * pull opens fully charged - there is no reason to fight below the maximum when the builder is nearly free. The
	 * builder is identified from the playstyle data: the self-targeted entry gated on {@code CHARGES_BELOW}. Returns
	 * {@code null} when the class has none, the member is already full, or the cast is not affordable or ready now.
	 * @param npc the phantom
	 * @param state the member's playstyle runtime state
	 * @return the builder cast, or {@code null}
	 */
	public static CastAction pickPrep(Player npc, PlayState state)
	{
		state.refreshIfReloaded();
		// FPC-302: no role here, so never cache this lookup - a role-split lineage (daggers, archers) resolves to null
		// without its role, and caching that would stop the combat pick from resolving it. Charge classes are not split.
		final Playstyle playstyle = state.lookedUp ? state.playstyle : PhantomPlaystyleData.getInstance().getPlaystyle(npc.getPlayerClass().getId(), null);
		if (playstyle == null)
		{
			return null;
		}
		final long now = now();
		for (PlayEntry builder : playstyle.entries)
		{
			final Skill skill = npc.getKnownSkill(builder.skillId);
			if ((skill == null) || !builder.appliesAt(npc.getLevel()) || !builder.conds.contains(Cond.CHARGES_BELOW) || (skill.getTargetType() != TargetType.SELF))
			{
				continue;
			}
			final int cap = PhantomSkillFeasibility.builderCap(skill, CHARGE_CAP);
			if ((npc.getCharges() >= cap) || (PhantomCombatActions.availability(npc, npc, skill, npc.getCharges()) != Availability.READY_NOW) || !state.combat.ready(skill.getId(), npc.getObjectId(), now))
			{
				continue;
			}
			if (PhantomChargePlanner.plan(npc.getCharges(), cap, cap, PhantomCombatActions.mpCost(npc, skill), skill.getHpConsume(), 0, 0,
				npc.getCurrentMp(), npc.getMaxMp(), npc.getCurrentHp(), npc.getMaxHp(), CHARGE_MP_RESERVE) != null)
			{
				return new CastAction(skill, npc, false, 0, skill.getId(), builder.paceMs, 200, 0);
			}
		}
		return null;
	}

	/**
	 * The ranged tag a camp puller should open a pull with, so a nuker shoots the mob instead of running into melee to
	 * body-pull it. Returns the first {@code use="PULL"} entry that is castable on {@code prey} RIGHT NOW - learned,
	 * inside its level window, off cooldown, affordable, and already in cast range - else {@code null} (the puller then
	 * keeps closing and body-pulls as before). PULL entries are read only here; the combat rotation never fires them.
	 * <p>
	 * Range is deliberately part of the gate: the puller starts at camp, far from the prey, so this returns {@code null}
	 * on the outbound run and only fires once the puller has closed to the tag skill's range. Below {@code mpReservePercent}
	 * the puller skips the tag and body-pulls, so a low-MP mage does not spend its fight mana just to pull.
	 * @param npc the puller
	 * @param prey the mob being fetched
	 * @param state the member's playstyle runtime state
	 * @param mpReservePercent below this own-MP percent, tag with a skill is skipped in favour of a body-pull
	 * @param roleName the member's party role name, used to resolve role-split lineages
	 */
	public static CastAction pickPullTag(Player npc, Monster prey, PlayState state, int mpReservePercent, String roleName)
	{
		final int classId = npc.getPlayerClass().getId();
		state.refreshIfReloaded();
		if (!state.lookedUp)
		{
			state.lookedUp = true;
			state.playstyle = PhantomPlaystyleData.getInstance().getPlaystyle(classId, roleName);
		}
		if (state.playstyle == null)
		{
			return null;
		}
		final int level = npc.getLevel();
		final int mpPercent = npc.getCurrentMpPercent();
		for (PlayEntry entry : state.playstyle.entries)
		{
			if ((entry.use != Use.PULL) || !entry.appliesAt(level))
			{
				continue;
			}
			if (mpPercent < mpReservePercent)
			{
				return null; // too low on mana to spend on a pull tag - body-pull and keep the mana for the fight
			}
			final Skill skill = npc.getKnownSkill(entry.skillId);
			if ((skill == null) || npc.isSkillDisabled(skill) || (npc.getCurrentMp() < skill.getMpConsume()) || !PhantomBuffs.canAffordReagent(npc, skill))
			{
				continue;
			}
			if (!inReach(npc, prey, skill))
			{
				return null; // still closing the distance - the caller body-pulls this tick and retries when in range
			}
			if (!skill.checkCondition(npc, prey, false))
			{
				continue;
			}
			return new CastAction(skill, prey, false, 0, entry.skillId);
		}
		return null;
	}

	private static boolean conditionsPass(Player npc, Creature focus, PlayState state, PlayEntry entry, Skill skill, boolean healerReady, boolean underAttack)
	{
		return conditionsPass(npc, focus, state, entry, skill, healerReady, underAttack, npc.getCharges());
	}

	private static boolean conditionsPass(Player npc, Creature focus, PlayState state, PlayEntry entry, Skill skill, boolean healerReady, boolean underAttack, int charges)
	{
		if ((skill.getId() == 286) && !(focus instanceof Monster))
		{
			return false; // the general Olympiad area exception must not turn pack hate into a PvP action
		}
		if (!entry.mode.allows(focus.isPlayable()))
		{
			return false; // a PvE entry against a player, or a PvP entry against a monster (FPC-772)
		}
		for (Cond cond : entry.conds)
		{
			switch (cond)
			{
				case ALWAYS:
				{
					break;
				}
				case TARGET_HP_BELOW:
				{
					if (focus.getCurrentHpPercent() >= entry.hpBelow)
					{
						return false;
					}
					break;
				}
				case TARGET_HP_ABOVE:
				{
					if (focus.getCurrentHpPercent() <= entry.hpAbove)
					{
						return false;
					}
					break;
				}
				case SELF_HP_BELOW:
				{
					if (npc.getCurrentHpPercent() >= entry.selfHpBelow)
					{
						return false;
					}
					break;
				}
				case MP_ABOVE:
				{
					// A mana reserve is a farming habit: against a player (a duel, an Olympiad match) the bot spends everything.
					if (!focus.isPlayer() && (npc.getCurrentMpPercent() <= entry.mpAbove))
					{
						return false;
					}
					break;
				}
				case MOBS_NEAR:
				{
					// An AoE justified by a monster pack. A Player focus has no mob pack, so outside an Olympiad match the
					// entry does not fire in PvP. In a match the arena holds only the opponent, so the area skill fires
					// whenever it would hit him: a pole or aura class otherwise has almost no skill left to use (FPC-129).
					if (focus instanceof Monster)
					{
						if (countPack(npc, (Monster) focus, skill) < entry.mobsAtLeast)
						{
							return false;
						}
					}
					else if (!arenaFight(npc, focus) || !areaHits(npc, focus, skill))
					{
						return false;
					}
					break;
				}
				case MOBS_UNSPOILED:
				{
					// PvE-only (AoE-spoil worth gate). Spoil does not apply to a Player, so this never fires in PvP.
					if (!(focus instanceof Monster) || (countUnspoiled((Monster) focus, skill) < entry.mobsAtLeast))
					{
						return false; // not enough unspoiled mobs to make an AoE-spoil worthwhile
					}
					break;
				}
				case REAR:
				{
					if (!npc.isBehind(focus))
					{
						return false;
					}
					break;
				}
				case CHARGES:
				{
					if (charges < entry.chargesAtLeast)
					{
						return false;
					}
					break;
				}
				case CHARGES_BELOW:
				{
					if (charges >= entry.chargesBelow)
					{
						return false;
					}
					break;
				}
				case DEBUFF_MISSING:
				{
					final AbnormalType type = skill.getAbnormalType();
					if ((type != null) && (type != AbnormalType.NONE) && (focus.getEffectList().getBuffInfoByAbnormalType(type) != null))
					{
						return false; // the slot is already held (by us or a partner) - don't re-stack
					}
					break;
				}
				case SELF_ABNORMAL_FREE:
				{
					final AbnormalType selfType = skill.getAbnormalType();
					if ((selfType != null) && (selfType != AbnormalType.NONE) && (npc.getEffectList().getBuffInfoByAbnormalType(selfType) != null))
					{
						return false; // an active self-limit already owns this slot - casting would overwrite it (Guts onto Frenzy)
					}
					break;
				}
				case NOT_SPOILED:
				{
					// Spoil is PvE-only. On a Player focus this condition can never be satisfied usefully, so the
					// spoil skill it guards does not fire in PvP; the PvE path still passes a Monster here.
					if (!(focus instanceof Monster) || ((Monster) focus).isSpoiled())
					{
						return false; // already spoiled (or not a monster) - re-casting is wasted MP; retries next tick
					}
					break;
				}
				case DURABLE_TARGET:
				{
					if (!durable(npc, focus, state, skill))
					{
						return false; // dies too fast - a setup/limit cast never amortizes
					}
					break;
				}
				case HEALER_READY:
				{
					if (!healerReady)
					{
						return false;
					}
					break;
				}
				case ONCE_PER_TARGET:
				{
					// Enforced in pick() against the PlayState ledger (needs the caller's state, not just the entry).
					break;
				}
				case UNDER_ATTACK:
				{
					if (!underAttack)
					{
						return false;
					}
					break;
				}
				case PVP:
				{
					if (!focus.isPlayer())
					{
						return false;
					}
					break;
				}
				case FOCUS_ON_ME:
				{
					if (focus.getTarget() != npc)
					{
						return false;
					}
					break;
				}
				case SHIELD:
				{
					if (!(npc.getSecondaryWeaponItem() instanceof Armor armor) || (armor.getItemType() != ArmorType.SHIELD))
					{
						return false;
					}
					break;
				}
				case TARGET_FIGHTER:
				{
					if (!(focus instanceof Player enemy) || enemy.isMageClass())
					{
						return false;
					}
					break;
				}
				// FPC-772: the Account Companions vocabulary.
				case SELF_HP_ABOVE:
				{
					if (npc.getCurrentHpPercent() <= entry.selfHpAbove)
					{
						return false;
					}
					break;
				}
				case RANGE_MIN:
				{
					// A cold timeline has no positions (the bot is never walked in), so range gates pass there.
					if (!virtualPick() && (npc.calculateDistance2D(focus) < entry.minRange))
					{
						return false;
					}
					break;
				}
				case RANGE_MAX:
				{
					if (!virtualPick() && (npc.calculateDistance2D(focus) > entry.maxRange))
					{
						return false;
					}
					break;
				}
				case ENEMIES_NEAR:
				{
					if (enemiesNear(npc, focus, skill, false) < entry.mobsAtLeast)
					{
						return false;
					}
					break;
				}
				case SAFE_CONTROL_PACK:
				{
					if ((enemiesNear(npc, focus, skill, true) < entry.mobsAtLeast) || bystanderHit(npc, focus, skill))
					{
						return false;
					}
					break;
				}
				case TARGET_CASTING:
				{
					if (!focus.isCastingNow())
					{
						return false;
					}
					break;
				}
				case NOT_RAID:
				{
					if (focus.isRaid() || focus.isRaidMinion())
					{
						return false;
					}
					break;
				}
				case SELF_ROOTED:
				{
					if (!npc.isRooted())
					{
						return false;
					}
					break;
				}
				case TARGET_HAS_CP:
				{
					if (!(focus instanceof Player) || (focus.getCurrentCp() <= 0))
					{
						return false;
					}
					break;
				}
				case TARGET_SERVITOR:
				{
					if (!focus.isSummon() || !focus.asSummon().isServitor())
					{
						return false;
					}
					break;
				}
				case TARGET_BLUFFED:
				{
					if (!focus.isAffectedBySkill(BLUFF))
					{
						return false;
					}
					break;
				}
				case NOT_BEHIND:
				{
					if (npc.isBehind(focus))
					{
						return false;
					}
					break;
				}
				case TARGET_BUFFED:
				{
					if (!dispellable(focus, null))
					{
						return false;
					}
					break;
				}
				case DISPELLABLE_BUFF:
				{
					if (!dispellableFor(npc, focus, skill))
					{
						return false;
					}
					break;
				}
				case PARTY_UNDER_ATTACK:
				{
					final Creature victim = attackedBy(focus);
					if ((victim == null) || (victim == npc) || !victim.isPlayer() || (npc.getParty() == null) || !npc.getParty().containsPlayer(victim.asPlayer()))
					{
						return false;
					}
					break;
				}
				case TARGET_MAGE:
				{
					if (!(focus instanceof Player enemy) || !enemy.isMageClass())
					{
						return false;
					}
					break;
				}
				case SERVITOR_READY:
				{
					if ((npc.getSummon() == null) || !npc.getSummon().isServitor() || npc.getSummon().isAlikeDead())
					{
						return false;
					}
					break;
				}
				case TARGET_UNDEAD:
				{
					if (focus.isPlayable() || !focus.isUndead())
					{
						return false;
					}
					break;
				}
				case FRENZY_OR_GUTS:
				{
					if (!npc.isAffectedBySkill(FRENZY) && !npc.isAffectedBySkill(GUTS))
					{
						return false;
					}
					break;
				}
				case NO_FRENZY_OR_GUTS:
				{
					if ((npc.getKnownSkill(FRENZY) != null) || (npc.getKnownSkill(GUTS) != null))
					{
						return false;
					}
					break;
				}
				case BISON_BONUS:
				{
					if ((skill.getId() != SPIRIT_OF_BISON) || (npc.getCurrentHpPercent() > 60))
					{
						return false;
					}
					break;
				}
			}
		}
		// The once-per-target ledger check (kept out of the switch so the state stays with the caller's loop).
		return true;
	}

	/** FPC-773: the limit skills a party bot lets its HP fall for (Zealot, Frenzy, Guts). */
	private static final Set<Integer> LOW_HP_SKILLS = Set.of(420, 176, 139);

	/**
	 * FPC-773, the Account Companions Destroyer idea, for party bots only: the limit skill this bot should let its HP fall into, or null.
	 * One is waited for only in a fight that needs it (a raid, a raid minion, or a monster the bot needs {@link #DURABLE_SECONDS} or more
	 * to kill) that the party is in, while the skill is listed as LIMIT for its level, learned, ready, affordable, no limit is up yet, and
	 * the bot's HP is still above the skill's own HP gate. Inside the gate the pick casts it at once. The caller checks the healer.
	 * @param npc the party bot
	 * @param focus its target
	 * @param state its playstyle state
	 * @param role its party role name
	 * @return the skill it is waiting for, or null
	 */
	public static Skill lowHpSkillToWaitFor(Player npc, Creature focus, PlayState state, String role)
	{
		if (!(focus instanceof Monster monster) || monster.isDead() || npc.isDead() || (npc.getParty() == null))
		{
			return null;
		}
		final Creature hated = monster.getMostHated();
		if ((hated == null) || !inMyParty(npc, hated))
		{
			return null; // not a fight this party is in
		}
		for (int id : LOW_HP_SKILLS)
		{
			if (npc.isAffectedBySkill(id))
			{
				return null; // a limit is already up
			}
		}
		if (!monster.isRaid() && !monster.isRaidMinion() && ((monster.getCurrentHp() / Math.max(1, damagePerSecond(npc, monster))) < DURABLE_SECONDS))
		{
			return null; // it dies before a limit would pay
		}
		final Playstyle playstyle = ((state != null) && (state.playstyle != null)) ? state.playstyle : PhantomPlaystyleData.getInstance().getPlaystyle(npc.getPlayerClass().getId(), role);
		if (playstyle == null)
		{
			return null;
		}
		for (PlayEntry entry : playstyle.entries)
		{
			if ((entry.use != Use.LIMIT) || !LOW_HP_SKILLS.contains(entry.skillId) || !entry.appliesAt(npc.getLevel()))
			{
				continue;
			}
			final Skill skill = npc.getKnownSkill(entry.skillId);
			if ((skill == null) || npc.isSkillDisabled(skill))
			{
				continue;
			}
			final AbnormalType slot = skill.getAbnormalType();
			if ((slot != null) && (slot != AbnormalType.NONE) && (npc.getEffectList().getBuffInfoByAbnormalType(slot) != null))
			{
				continue; // the slot is held (Guts and Frenzy share one)
			}
			final int limit = hpLimit(skill);
			if ((limit >= 100) || (npc.getCurrentHpPercent() <= limit))
			{
				continue; // no HP gate, or already inside it: the pick casts it now
			}
			if (npc.getCurrentMp() < (npc.getStat().getMpConsume(skill) + npc.getStat().getMpInitialConsume(skill)))
			{
				continue;
			}
			return skill;
		}
		return null;
	}

	/** @return the HP percent a skill's cast conditions require at most, 100 for none (FPC-773) */
	public static int hpLimit(Skill skill)
	{
		int limit = 100;
		if ((skill != null) && (skill.getCastConditions() != null))
		{
			for (org.l2jmobius.gameserver.model.conditions.Condition condition : skill.getCastConditions())
			{
				if (condition instanceof org.l2jmobius.gameserver.model.conditions.ConditionPlayerHp hp)
				{
					limit = Math.min(limit, hp.getHp());
				}
			}
		}
		return limit;
	}

	/** FPC-772 skill ids the Account Companions conditions name. */
	private static final int BLUFF = 358;
	private static final int FRENZY = 176;
	private static final int GUTS = 139;
	private static final int SPIRIT_OF_BISON = 292;

	/** @return whether this pick is a cold timeline's (an unspawned body on a virtual clock) */
	private static boolean virtualPick()
	{
		return VIRTUAL_NOW.get() != null;
	}

	/**
	 * FPC-772 ENEMIES_NEAR and SAFE_CONTROL_PACK: a monster target counts its pack as MOBS_NEAR does; a player target counts the
	 * enemies the skill would hit, and 0 if it would hit anyone else.
	 * @param controlOnly SAFE_CONTROL_PACK: in a monster pack, a slept or held monster counts too (the pack is the point)
	 * @return the enemies the skill would hit
	 */
	private static int enemiesNear(Player npc, Creature focus, Skill skill, boolean controlOnly)
	{
		if (focus instanceof Monster monster)
		{
			return countPack(npc, monster, skill);
		}
		if (!focus.isPlayable() || virtualPick())
		{
			return 0;
		}
		int count = 0;
		for (org.l2jmobius.gameserver.model.WorldObject object : skill.getTargetList(npc, false, focus))
		{
			if (!(object instanceof Creature hit) || !hit.isPlayable() || !hit.isAutoAttackable(npc) || inMyParty(npc, hit))
			{
				return 0;
			}
			count++;
		}
		return count;
	}

	/** @return whether this creature is the caster's party mate or one of their summons */
	private static boolean inMyParty(Player npc, Creature creature)
	{
		final Player player = creature.asPlayer();
		return (player != null) && ((player == npc) || ((npc.getParty() != null) && npc.getParty().containsPlayer(player)));
	}

	/**
	 * FPC-772 SAFE_CONTROL_PACK: a player who is not an enemy stands inside the skill's area (an area sleep or stun beside other players
	 * flags or angers them).
	 */
	private static boolean bystanderHit(Player npc, Creature focus, Skill skill)
	{
		if (virtualPick())
		{
			return false;
		}
		final int radius = (skill.getAffectRange() > 0) ? skill.getAffectRange() : DEFAULT_AOE_RADIUS;
		final Creature center = isCasterCentered(skill) ? npc : focus;
		for (Player player : World.getInstance().getVisibleObjectsInRange(center, Player.class, radius))
		{
			if ((player != focus) && !player.isAlikeDead() && !inMyParty(npc, player) && (!focus.isPlayable() || !player.isAutoAttackable(npc)))
			{
				return true;
			}
		}
		return false;
	}

	/** @return the creature the target is attacking: a monster's most hated, else its attack or hostile cast target */
	private static Creature attackedBy(Creature enemy)
	{
		if (enemy instanceof Attackable attackable)
		{
			return attackable.getMostHated();
		}
		if (!enemy.hasAI())
		{
			return null;
		}
		if (enemy.getAI().getIntention() == org.l2jmobius.gameserver.ai.Intention.ATTACK)
		{
			return enemy.getAI().getAttackTarget();
		}
		if (enemy.isCastingNow() && (enemy.getTarget() instanceof Creature target) && (enemy.getLastSkillCast() != null) && enemy.getLastSkillCast().hasNegativeEffect())
		{
			return target;
		}
		return null;
	}

	/**
	 * FPC-772 TARGET_BUFFED / DISPELLABLE_BUFF: whether the target holds a buff that {@code cast} removes ({@code null}: any buff a cancel
	 * can remove). Speed and attack speed only for the 1344/1350 family, M.Atk and casting speed for 1345/1351, a same-slot buff no higher
	 * than the cast for 1358 to 1361, anything for Cancel (1056, 342). A raid never counts for a named skill.
	 */
	private static boolean dispellable(Creature focus, Skill cast)
	{
		if (focus.isRaid() && (cast != null))
		{
			return false;
		}
		final int id = (cast == null) ? 0 : cast.getId();
		for (org.l2jmobius.gameserver.model.skill.BuffInfo info : focus.getEffectList().getBuffs())
		{
			final Skill buff = info.getSkill();
			if (!info.isInUse() || (buff == null) || buff.isDebuff() || buff.isToggle() || !buff.canBeDispeled())
			{
				continue;
			}
			final AbnormalType slot = buff.getAbnormalType();
			switch (id)
			{
				case 0:
				case 1056:
				case 342:
				{
					return true;
				}
				case 1344:
				case 1350:
				{
					if ((slot == AbnormalType.ATTACK_TIME_DOWN) || (slot == AbnormalType.SPEED_UP))
					{
						return true;
					}
					break;
				}
				case 1345:
				case 1351:
				{
					if ((slot == AbnormalType.MA_UP) || (slot == AbnormalType.CASTING_TIME_DOWN))
					{
						return true;
					}
					break;
				}
				case 1358:
				case 1359:
				case 1360:
				case 1361:
				{
					if ((slot == cast.getAbnormalType()) && (buff.getAbnormalLevel() <= cast.getAbnormalLevel()))
					{
						return true;
					}
					break;
				}
			}
		}
		return false;
	}

	/** FPC-772 DISPELLABLE_BUFF: the target, or for an area skill any creature it would hit, holds a buff this skill removes. */
	private static boolean dispellableFor(Player npc, Creature focus, Skill skill)
	{
		if (!isAreaAttack(skill))
		{
			return dispellable(focus, skill);
		}
		for (org.l2jmobius.gameserver.model.WorldObject hit : skill.getTargetList(npc, false, focus))
		{
			if ((hit instanceof Creature creature) && dispellable(creature, skill))
			{
				return true;
			}
		}
		return false;
	}

	/** Where an AoE's affect area is anchored: on the caster (AURA family) or on the selected target (AREA family). */
	/**
	 * @return true in an Olympiad match against a player, where area skills can only hit the opponent
	 */
	private static boolean arenaFight(Player npc, Creature focus)
	{
		return focus.isPlayer() && npc.isInOlympiadMode();
	}

	/**
	 * @return true for an enemy area or aura skill (centered on the caster or on the target)
	 */
	private static boolean isAreaAttack(Skill skill)
	{
		return PhantomSkillChecks.isAreaAttack(skill);
	}

	/**
	 * @return true if an area skill cast now would hit {@code focus}: inside the aura radius for a caster-centered skill,
	 *         in cast range for a target-centered one, and inside the skill's front or rear arc when it has one
	 */
	private static boolean areaHits(Player npc, Creature focus, Skill skill)
	{
		if (!inArc(npc, focus, arcSign(skill)))
		{
			return false;
		}
		if (isCasterCentered(skill))
		{
			final int radius = (skill.getAffectRange() > 0) ? skill.getAffectRange() : DEFAULT_AOE_RADIUS;
			return LocationUtil.checkIfInRange(radius, npc, focus, false);
		}
		return inReach(npc, focus, skill);
	}

	private static boolean isCasterCentered(Skill skill)
	{
		switch (skill.getTargetType())
		{
			case AURA:
			case AURA_CORPSE_MOB:
			case AURA_FRIENDLY:
			case FRONT_AURA:
			case BEHIND_AURA:
			{
				return true;
			}
			default:
			{
				return false;
			}
		}
	}

	/** The directional restriction of an AoE: only in front of / only behind the caster, or all around (0 = any). */
	private static int arcSign(Skill skill)
	{
		switch (skill.getTargetType())
		{
			case FRONT_AREA:
			case FRONT_AURA:
			{
				return 1; // frontal cone
			}
			case BEHIND_AREA:
			case BEHIND_AURA:
			{
				return -1; // rear cone
			}
			default:
			{
				return 0; // full circle
			}
		}
	}

	/** True if {@code mob} lies within the skill's directional arc relative to the caster's facing (frontal or rear). */
	private static boolean inArc(Player npc, Creature mob, int arcSign)
	{
		if (arcSign == 0)
		{
			return true;
		}
		double delta = Math.abs(npc.calculateDirectionTo(mob) - LocationUtil.convertHeadingToDegree(npc.getHeading()));
		if (delta > 180)
		{
			delta = 360 - delta; // normalize to 0..180 off the caster's heading
		}
		return (arcSign > 0) ? (delta <= ARC_HALF_ANGLE) : (delta >= (180 - ARC_HALF_ANGLE));
	}

	/**
	 * The mobs this AoE skill would actually and usefully hit right now, counting only ENGAGED monsters (in
	 * combat) so idle neutrals wandering into radius never inflate the count and pull the pack. The radius is
	 * measured around the skill's real center - the caster for AURA-family skills, the focus for target-centered
	 * ones - and, for a FRONT/BEHIND skill, each candidate must also fall inside the caster's frontal/rear arc so
	 * a cone is not judged by mobs standing beside or behind the target. BR-005 guard: a SLEEPING mob in the blast
	 * means a partner spent control on it and area damage would break it, so the pack does not count at all.
	 * @return the engaged pack size, or {@code Integer.MIN_VALUE} when a slept mob vetoes the AoE
	 */
	private static int countPack(Player npc, Monster focus, Skill skill)
	{
		final int[] virtual = VIRTUAL_PACK.get();
		if ((virtual != null) && (VIRTUAL_NOW.get() != null))
		{
			return virtual[0]; // a cold timeline's pack: every member stands inside the area (gathered to the bot)
		}
		if (skill.getId() == 286)
		{
			if (focus.isRaid() || focus.isRaidMinion())
			{
				return Integer.MIN_VALUE;
			}
			final int pack = countProvokePack(npc, skill);
			return PhantomCombatPolicy.provokePack(npc.getCurrentHpPercent(), pack) ? pack : Integer.MIN_VALUE;
		}
		final int radius = (skill.getAffectRange() > 0) ? skill.getAffectRange() : DEFAULT_AOE_RADIUS;
		final boolean casterCentered = isCasterCentered(skill);
		final Creature center = casterCentered ? npc : focus;
		final int arc = arcSign(skill);
		// The focus takes the hit when it is inside the affect area (always, for a target-centered blast; only when
		// within reach, for a caster-centered aura) AND inside the skill's directional arc.
		final boolean focusInRange = !casterCentered || (npc.calculateDistance2D(focus) <= radius);
		int count = (focusInRange && inArc(npc, focus, arc)) ? 1 : 0;
		for (Monster mob : World.getInstance().getVisibleObjectsInRange(center, Monster.class, radius))
		{
			if (mob.isDead() || (mob == focus)) // focus already accounted for above
			{
				continue;
			}
			if (mob.isSleeping())
			{
				return Integer.MIN_VALUE; // never AoE into party-owned sleep
			}
			if (!mob.isInCombat() && inArc(npc, mob, arc))
			{
				return Integer.MIN_VALUE; // a real blast would pull this neutral, even though it does not inflate the score
			}
			// Only mobs actually in the fight (not neutral passers-by) and inside the skill's real hit geometry.
			if (mob.isInCombat() && inArc(npc, mob, arc))
			{
				count++;
			}
		}
		return count;
	}

	/** Provoke uses native negative effect-point hate; its whole aura must belong to this existing fight. */
	private static int countProvokePack(Player npc, Skill skill)
	{
		int count = 0;
		int healthyTankHeld = 0;
		for (Creature nearby : World.getInstance().getVisibleObjectsInRange(npc, Creature.class, skill.getAffectRange()))
		{
			if (nearby.isAlikeDead() || (nearby == npc))
			{
				continue;
			}
			if (nearby instanceof Monster mob)
			{
				final boolean ours = (mob.getTarget() == npc) || ((npc.getParty() != null) && npc.getParty().getMembers().contains(mob.getTarget()));
				if (!mob.isInCombat() || mob.isSleeping() || mob.isRaid() || mob.isRaidMinion() || !ours)
				{
					return Integer.MIN_VALUE;
				}
				count++;
				if ((mob.getTarget() instanceof Player victim) && (victim != npc)
					&& (PhantomManager.roleForClass(victim.getPlayerClass()) == PhantomManager.PartyRole.TANK)
					&& (victim.getCurrentHpPercent() >= 70) && !victim.isStunned() && !victim.isSleeping() && !victim.isParalyzed() && !victim.isOutOfControl())
				{
					healthyTankHeld++;
				}
			}
			else if (nearby.isAttackable() || (nearby.isPlayable() && ((npc.getParty() == null) || !npc.getParty().getMembers().contains(nearby))))
			{
				return Integer.MIN_VALUE; // no guards, other players, pets or unrelated fights in the native aura
			}
		}
		return PhantomCombatPolicy.protectedTankPack(count, healthyTankHeld) ? Integer.MIN_VALUE : count;
	}

	/**
	 * Unspoiled, ENGAGED live monsters inside an AoE-spoil's affect radius around the focus - the worth gate for
	 * Spoil Festival. Like {@link #countPack} it counts only in-combat mobs, so a focus flanked by untouched
	 * neutral monsters can't satisfy the pack size and pull them; the sleeper veto is handled the same way.
	 * @return the unspoiled pack size, or {@code Integer.MIN_VALUE} when a slept mob vetoes the AoE
	 */
	private static int countUnspoiled(Monster focus, Skill skill)
	{
		final int radius = (skill.getAffectRange() > 0) ? skill.getAffectRange() : DEFAULT_AOE_RADIUS;
		int count = focus.isSpoiled() ? 0 : 1; // the focus itself, only if it still needs spoiling
		for (Monster mob : World.getInstance().getVisibleObjectsInRange(focus, Monster.class, radius))
		{
			if (mob.isDead() || (mob == focus))
			{
				continue;
			}
			if (mob.isSleeping())
			{
				return Integer.MIN_VALUE; // never AoE into party-owned sleep
			}
			if (!mob.isInCombat())
			{
				return Integer.MIN_VALUE; // Spoil Festival would also pull an untouched neutral
			}
			if (!mob.isSpoiled() && mob.isInCombat()) // unspoiled AND in the fight - not a neutral bystander
			{
				count++;
			}
		}
		return count;
	}

	/** Range gate: melee skills need contact reach, ranged ones their cast range (with slack for drift while both move). */
	public static boolean inReach(Player npc, Creature focus, Skill skill)
	{
		if (unlimitedReach(skill))
		{
			return true;
		}
		final int reach = (skill.getCastRange() > 0) ? (skill.getCastRange() + RANGE_SLACK) : ((skill.getAffectRange() > 0) ? skill.getAffectRange() : MELEE_REACH + RANGE_SLACK);
		// Collision-aware, so this matches the range the rest of the core actually fights at: CreatureAI.maybeMoveToPawn
		// parks the attacker at reach + BOTH collision radii, and LocationUtil.checkIfInRange adds the same. A raw
		// center-to-center check reads a large raid boss (big collision radius) as out of reach while the phantom is
		// physically beside it auto-attacking, wrongly suppressing melee/short-range playstyle skills on exactly the
		// targets they matter most on.
		return LocationUtil.checkIfInRange(reach, npc, focus, false);
	}

	/**
	 * A targeted skill with a negative cast range (Summon Friend, Word of Invitation) reaches its target anywhere in
	 * the world, as stock Player.checkUseMagicConditions treats it: no walking up to the target and no line of sight
	 * check (FPC-274).
	 */
	public static boolean unlimitedReach(Skill skill)
	{
		return (skill.getCastRange() < 0) && (skill.getAffectRange() <= 0) && (skill.getTargetType() == TargetType.ONE);
	}

	/**
	 * Parks the skills this player's playstyle owns out of AutoUse at recruit time so the round-robin
	 * dump can't compete with the engine's decisions. Every OFFENSIVE auto-skill is parked when usable
	 * tactics or a controller baseline exist (unlisted ones return through {@link #pickFallback}). Playstyle-LISTED
	 * ids are additionally pulled out of the auto-BUFF list - PANIC/LIMIT skills (Ultimate Evasion,
	 * Frenzy, Battle Roar...) are continuous self-buffs there, and AutoUse would burn them off cooldown at
	 * full HP on trash (the same bug the tank's Ultimate Defense parking fixed). Unlisted self-buffs keep
	 * their normal AutoUse upkeep. Both lists are stored on {@code state} for restoration at release.
	 */
	public static void parkAutoSkills(Player npc, PlayState state, String roleName)
	{
		// Stamp first so a later //phantom playstyle reload (generation bump) re-parks even a member the current
		// generation could not field a playstyle for (usableCount == 0 below), and so the first combat tick after
		// recruit does not needlessly unpark+repark (syncParkingIfReloaded sees the same generation and no-ops).
		state.parkedGeneration = PhantomPlaystyleData.getInstance().getGeneration();
		state.parkedController = FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER;
		state.parkedFallback = FakePlayersConfig.PHANTOM_SKILL_FALLBACK;
		final Playstyle playstyle = PhantomPlaystyleData.getInstance().getPlaystyle(npc.getPlayerClass().getId(), roleName);
		// FAIL-SAFE: only take over when the playstyle can actually field something at this member's level.
		// A lineage whose entries are all still unlearned (a level 25 member on a 3rd-class rotation) would
		// otherwise be parked into silence - no AutoUse dump AND no playstyle cast. Legacy behavior is the
		// floor: this system may only ever improve a phantom, never leave it fighting bare-handed.
		if ((usableCount(npc, playstyle) == 0) && !(FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER && hasBaseline(npc)))
		{
			return;
		}
		state.controllerOwned = FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER;
		if (!npc.getAutoUseSettings().getAutoSkills().isEmpty())
		{
			state.parkedIds = new ArrayList<>(npc.getAutoUseSettings().getAutoSkills());
			npc.getAutoUseSettings().getAutoSkills().removeAll(state.parkedIds);
		}
		for (PlayEntry entry : (playstyle == null) ? List.<PlayEntry>of() : playstyle.entries)
		{
			parkBuff(npc, state, entry.skillId);
		}
		if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER)
		{
			for (int id : PhantomClassRecovery.RECOVERY_SKILLS)
			{
				parkBuff(npc, state, id);
			}
		}
	}

	private static void parkBuff(Player npc, PlayState state, int id)
	{
		if (npc.getAutoUseSettings().getAutoBuffs().remove(Integer.valueOf(id)))
		{
			if (state.parkedBuffIds == null)
			{
				state.parkedBuffIds = new ArrayList<>();
			}
			state.parkedBuffIds.add(id);
		}
	}

	/**
	 * Returns this member's engine-parked offensive skills and self-buffs to AutoUse (the inverse of
	 * {@link #parkAutoSkills}, minus the manager-owned lists it restores separately). Used both when a member
	 * leaves party service and when a reload changes ownership.
	 */
	public static void unparkAutoSkills(Player npc, PlayState state)
	{
		if (state.controllerOwned && npc.isAffectedBySkill(441))
		{
			PhantomClassRecovery.cancel(npc);
		}
		state.controllerOwned = false;
		if (state.parkedIds != null)
		{
			for (Integer id : state.parkedIds)
			{
				if (!npc.getAutoUseSettings().getAutoSkills().contains(id))
				{
					npc.getAutoUseSettings().getAutoSkills().add(id);
				}
			}
			state.parkedIds = null;
		}
		if (state.parkedBuffIds != null)
		{
			for (Integer id : state.parkedBuffIds)
			{
				if (!npc.getAutoUseSettings().getAutoBuffs().contains(id))
				{
					npc.getAutoUseSettings().getAutoBuffs().add(id);
				}
			}
			state.parkedBuffIds = null;
		}
	}

	/**
	 * Reconciles AutoUse ownership after a {@code //phantom playstyle} reload so live members react to an edit
	 * that ADDS or REMOVES a playstyle without re-recruiting. The old parking is undone and re-run for the
	 * freshly resolved playstyle, atomically, before the tick's {@link #pick} resolves the new generation:
	 * <ul>
	 * <li>ADDED a playstyle - nothing was parked before, so the offensive AutoUse is now parked (no double casting).</li>
	 * <li>REMOVED a playstyle - the controller keeps ownership only if a learned baseline remains; otherwise
	 * offensive AutoUse is restored.</li>
	 * <li>UNCHANGED - the same skills are parked again (idempotent).</li>
	 * </ul>
	 */
	public static void syncParkingIfReloaded(Player npc, PlayState state, String roleName)
	{
		if ((state.parkedGeneration == PhantomPlaystyleData.getInstance().getGeneration()) && (state.parkedController == FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER) && (state.parkedFallback == FakePlayersConfig.PHANTOM_SKILL_FALLBACK))
		{
			return;
		}
		unparkAutoSkills(npc, state); // hand back whatever the previous generation parked...
		parkAutoSkills(npc, state, roleName); // ...then take ownership for the new one (re-stamps parkedGeneration)
	}

	/** Baseline ownership is safe only when the learned kit contains an eligible ordinary attack. */
	public static boolean hasBaseline(Player npc)
	{
		if (!FakePlayersConfig.PHANTOM_SKILL_FALLBACK)
		{
			return false;
		}
		for (Skill skill : npc.getAllSkills())
		{
			if (ordinaryAttack(skill) && (skill.getTargetType() == TargetType.ONE) && !skill.isDance() && !skill.isChanneling() && !skill.isSuicideAttack())
			{
				return true;
			}
		}
		return false;
	}

	/** Direct damage capabilities only. A debuff's numeric power is not its damage output. */
	private static boolean ordinaryAttack(Skill skill)
	{
		return PhantomSkillChecks.isOrdinaryAttack(skill);
	}
}
