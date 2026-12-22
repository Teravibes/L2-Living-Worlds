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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.l2jmobius.gameserver.config.custom.ClassBalanceConfig;
import org.l2jmobius.gameserver.managers.PhantomCombatActions;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.managers.PhantomPartyDowntime;
import org.l2jmobius.gameserver.managers.PhantomSkillFeasibility;
import org.l2jmobius.gameserver.managers.PhantomPlaystyleEngine;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.npc.AIType;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.item.enums.ShotType;
import org.l2jmobius.gameserver.model.skill.AbnormalType;
import org.l2jmobius.gameserver.model.skill.EffectScope;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.targets.TargetType;
import org.l2jmobius.gameserver.model.stats.Formulas;
import org.l2jmobius.gameserver.model.stats.Stat;

/**
 * Cold bot sim 4.0, step 2: one fight's cast timeline (gate 0 spike B). The hot engine's own pick
 * ({@link PhantomPlaystyleEngine#choose}, the controller's reaction floor and repeat pace through
 * {@link PhantomCombatActions#executeVirtual}) runs on the bot's unspawned body against the monster's, on a virtual clock:
 * a decision once a second as the hot hunter tick, real MP, reuse, cast times, charges and stances, the auto-attacks between
 * casts, and the server's damage for every action ({@link ColdHits}, expected values). The monster's own swings land on
 * the bot's HP, so the file's HP conditions and PANIC entries fire when the fight gets that low. Self buffs and stances are
 * put on the body for real (its stats move) and taken off at their virtual end; debuffs and control land with the server's
 * chance and hold the monster for their duration (it does not hit while stunned, asleep or paralysed; a hit breaks a stun 1
 * time in 10 and a sleep marked removedOnDamage). This is a timeline of expected numbers made once per class, level, gear
 * and monster type, not a fight played out: the loop settles real fights from it.
 * The monster casts its SHORT_RANGE and LONG_RANGE skills as AttackableAI.thinkAttack does (see the fight's setup): damage on
 * the bot or its servitor, its debuffs put on the bot's body for their expected hold, a stun, sleep or paralysis stopping the
 * bot that long.
 * Its heals on itself are cast as the HEAL branch of thinkAttack casts them.
 * shortcut: the monster's root branch (movementDisable) and the NPC Skill0N_ parameter gates are not modelled, nor a
 * positive skill's effect (it only costs the monster the cast), nor a monster's heal on a hurt ally; a stun on the bot does
 * not cancel the cast in its hands; a bot that is out of reach is not walked in (cold has no positions). Steady state between
 * fights: kept self buffs are up from the first blow, a banking bot opens at its cap whatever MP banking leaves it, and a
 * servitor starts each fight whole (it is tended between fights). In a pack the bot's holds and debuffs land on its target
 * only, and the others' casts are counted as more of the target's thinks.
 */
public final class ColdRotation
{
	/** AttackableThinkTaskManager.TASK_DELAY: a monster thinks once a second. */
	private static final long MOB_THINK_MS = 1000;
	/** AttackableAI.thinkAttack: the short-range list is only used within this. */
	private static final int MOB_SHORT_RANGE = 150;
	/** PhantomClassRecovery.CHARGE_HOLD_MS: a banking bot holds this long after each builder cast. */
	private static final long CHARGE_HOLD_MS = 1200;
	/** PhantomPlaystyleEngine.CHARGE_CAP: the authored cap builderCap falls back on. */
	private static final int BANK_CAP = 7;
	/** PhantomManager.HUNTER_REAR_GRACE_MS: a dagger's step behind its target. */
	private static final long REAR_STEP_MS = 1500;
	/** The hot hunter tick: one decision a second. */
	private static final long DECISION_MS = 1000;
	/** The server's regeneration tick. */
	private static final long REGEN_MS = 3000;
	/** A fight that would last this long is a stalemate the bot does not take (3.0). */
	public static final long STALEMATE_MS = 300_000;
	/** PhantomManager.HUNTER_MP_RESERVE. */
	static final int HUNTER_MP_RESERVE = 15;
	/** PhantomManager.LIVING_SELF_HEAL_PERCENT: a bot with a heal of its own casts it on itself below this HP. */
	public static final int SELF_HEAL_PERCENT = 60;
	/** PhantomManager.MAGE_CAST_RANGE: where a hunting mage stands to cast. */
	private static final int MAGE_CAST_RANGE = 650;
	/** PhantomManager.KITE_STEP, KITE_MAX_STEPS, KITE_PAUSE, KITE_MOVE_MS: a mage steps back from a melee monster on it. */
	private static final int KITE_STEP = 300;
	private static final int KITE_MAX_STEPS = 3;
	private static final long KITE_PAUSE = 4000;
	/** A baby pet's think (BabyPet.CastTask: first at 3 s, then every 2 s). */
	private static final long BABY_THINK_MS = 2000;
	private static final int BABY_HEAL_MINOR = 4717;
	private static final int BABY_HEAL_MAJOR = 4718;
	private static final long KITE_MOVE_MS = 1500;
	/** The virtual clock's start (the engine's pacing and the controller compare with it). */
	private static final long EPOCH = 1_000_000_000L;

	/**
	 * What one fight against one monster costs and gives, as expected values.
	 * @param ms how long the fight lasts (STALEMATE_MS when the bot cannot kill it)
	 * @param stalemate the bot cannot kill it in time
	 * @param mpUsed MP spent on casts, net of the regen during the fight
	 * @param hpTaken the monster's expected damage on the bot over the fight
	 * @param hpVariance its variance (the death roll reads the spread)
	 * @param hpHealed what its own heals gave back during the fight
	 * @param soulshots soulshots fired
	 * @param spiritshots spiritshots fired
	 * @param casts casts per skill
	 * @param chargesEnd the charges left at the end
	 * @param spoiled the chance its spoil landed on the monster (0 when it does not spoil)
	 * @param pet its servitor in the fight (null when it fought without one)
	 * @param areaTaken the part of {@code hpTaken} from the monster's area skills (in a party they hit every member)
	 * @param areaVariance its variance
	 * @param dotTaken the part of {@code hpTaken} from damage over time (a cure stops it)
	 * @param dotSeconds the DoTs' expected time on the bot, summed
	 * @param dotCount how many DoTs landed (expected)
	 */
	public record Fight(long ms, boolean stalemate, double mpUsed, double hpTaken, double hpVariance, double hpHealed, double soulshots, double spiritshots, Map<Integer, Integer> casts, int chargesEnd, double spoiled, Pet pet, double upkeepMpPerMs, double upkeepCastShare, Map<Integer, Double> upkeepItemsPerMs, java.util.List<Integer> keptBuffs, double areaTaken, double areaVariance, double dotTaken, double dotSeconds, double dotCount)
	{
		/** A fight with no self buff kept up across fights. */
		public Fight(long ms, boolean stalemate, double mpUsed, double hpTaken, double hpVariance, double hpHealed, double soulshots, double spiritshots, Map<Integer, Integer> casts, int chargesEnd, double spoiled, Pet pet)
		{
			this(ms, stalemate, mpUsed, hpTaken, hpVariance, hpHealed, soulshots, spiritshots, casts, chargesEnd, spoiled, pet, 0, 0, Map.of(), java.util.List.of(), 0, 0, 0, 0, 0);
		}

		/** @return this fight with its self buffs' upkeep */
		Fight withUpkeep(double mpPerMs, double castShare, Map<Integer, Double> itemsPerMs, java.util.List<Integer> kept)
		{
			return new Fight(ms, stalemate, mpUsed, hpTaken, hpVariance, hpHealed, soulshots, spiritshots, casts, chargesEnd, spoiled, pet, mpPerMs, castShare, itemsPerMs, kept, areaTaken, areaVariance, dotTaken, dotSeconds, dotCount);
		}
	}

	/**
	 * A summoner's servitor in a fight.
	 * @param summonSkill the summon skill that calls it
	 * @param expShare the share of a kill's experience its owner keeps while it is out (the Summon effect's expMultiplier)
	 * @param died whether the monster killed it (its owner summons again between fights)
	 * @param crystalItem the crystal its upkeep takes (0 for none)
	 * @param crystalsPerMs how many of them a millisecond out costs (count over the consume interval)
	 */
	public record Pet(int summonSkill, double expShare, boolean died, int crystalItem, double crystalsPerMs)
	{
	}

	/** Shots the bot has charged for this fight. */
	public record Shots(boolean soulshots, boolean spiritshots, boolean blessed)
	{
		public static final Shots NONE = new Shots(false, false, false);
	}

	private ColdRotation()
	{
	}

	/**
	 * Runs one fight's timeline from the given start (the monster at full HP).
	 * @param body the bot's unspawned body (its MP and charges are set from the start values; its buffs and stances are left as the fight ends them)
	 * @param mob the monster's unspawned body
	 * @param startMp the MP the bot starts with
	 * @param startCharges the charges it holds
	 * @param shots the shots it has
	 * @return the fight
	 */
	public static Fight fight(Player body, Monster mob, double startMp, int startCharges, Shots shots)
	{
		return fight(body, mob, startMp, startCharges, shots, true);
	}

	/**
	 * @param withPet whether a summoner fights with its servitor out (the strongest it has learned), as the hot hunter
	 *            summons between fights; false for a summoner whose verdict, or empty crystal bag, says no servitor
	 * @see #fight(Player, Monster, double, int, Shots)
	 */
	public static Fight fight(Player body, Monster mob, double startMp, int startCharges, Shots shots, boolean withPet)
	{
		return fight(body, mob, startMp, startCharges, shots, withPet, 1);
	}

	/**
	 * @param pack how many of this monster it fights at once (a pulled pack, step 3: its area skills hit them all, every one hits it), 1 for one
	 * @see #fight(Player, Monster, double, int, Shots, boolean)
	 */
	public static Fight fight(Player body, Monster mob, double startMp, int startCharges, Shots shots, boolean withPet, int pack)
	{
		return fight(body, mob, startMp, startCharges, shots, withPet, pack, 0, null, null);
	}

	/**
	 * How long a raid member's damage window runs. A raid fight lasts RaidPlanner's kill time, which is only known once the team is
	 * planned, and the planner needs each member's damage a second first. A bot spends its MP fastest at the start (a full bar of skills)
	 * and then settles to the pace its regen pays for; stopping when its MP runs out would measure only that opening burst. So the window
	 * runs the whole STALEMATE_MS, the longest any fight on this timeline runs: a bot whose MP runs dry before then shows its MP-limited
	 * pace for the rest of the window, and one whose MP lasts the whole window is not MP-limited over a fight that long. The same run is split
	 * where its MP ran out ({@link Window#damage}): the planner counts the burst for as long as it lasted and the steady pace after it.
	 * shortcut: a bot whose MP never ran out in the window keeps its window rate past it (no steady phase measured); upgrade by a longer window
	 * for those bots when a raid's planned kill time is longer.
	 */
	public static final long WINDOW_MS = STALEMATE_MS;

	/**
	 * A raid member's damage window (see {@link #damageWindow}), as rates a second.
	 * @param ms the window's length
	 * @param dps damage a second on the boss (its own hits, skills, DoTs, servitor and cubics)
	 * @param soulshotsPerSecond soulshots fired a second
	 * @param spiritshotsPerSecond spiritshots fired a second
	 * @param selfBuffs the self buffs and stances it cast in the window that it keeps up the whole time (a stance, or a buff that lasts at least
	 *            the time between two casts, {@link RaidPlanner#uptimeShare}), by skill id: the raid reads its HP and P.Def with them on
	 * @param partBuffs the self buffs it cast that are up only part of the time, by skill id, with their share of the time (its HP and P.Def
	 *            count each by that share; its damage already has them for the time the timeline held them)
	 * @param damage its damage a second as the burst while its MP lasted and the steady pace after ({@code dps} is the whole window's average)
	 * @param shots its shots (soul and spirit) a second, the same way
	 * @param mp its net MP spent a second, the same way (its kept buffs' recast MP not counted, as in the window)
	 */
	public record Window(long ms, double dps, double soulshotsPerSecond, double spiritshotsPerSecond, java.util.List<Integer> selfBuffs, Map<Integer, Double> partBuffs, RaidPlanner.Phase damage, RaidPlanner.Phase shots, RaidPlanner.Phase mp)
	{
	}

	/**
	 * A raid member's damage window: the same timeline as {@link #fight} (the same picks, cast and reuse times, MP rules, shots, charges
	 * and kept self buffs) but someone else holds the boss's hate, so the boss never hits it (no damage taken, no pressure, no potions,
	 * no self heals) and casts nothing on it, and its HP is unlimited, so the run stops at {@link #WINDOW_MS}, not at a kill. It starts
	 * on full MP (the raid rests before the pull, RaidHost.prepMs) and at its banked charges, as a hunter opens a fight.
	 * shortcut: the boss is held at full HP for the bot's choices, so playstyle entries on the target's HP below a mark (finishers) never
	 * fire; upgrade by walking the boss's HP down over the window at the team's pace.
	 * @param body the bot's body
	 * @param boss the boss's unspawned body
	 * @param shots the shots it fires (Shots.NONE for its plain damage)
	 * @param withPet whether its servitor and cubics are out
	 * @return the window
	 */
	public static Window damageWindow(Player body, Monster boss, Shots shots, boolean withPet)
	{
		final double[] dealt = new double[5];
		final java.util.Set<Skill> cast = new java.util.HashSet<>();
		final Fight fight = fight(body, boss, body.getMaxMp(), 0, shots, withPet, 1, WINDOW_MS, dealt, cast);
		final double seconds = WINDOW_MS / 1000.0;
		final double busy = 1 - fight.upkeepCastShare(); // the share of the time not spent recasting kept buffs and cubics (as ColdLoop charges it)
		// A self buff counts by its share of the time (RaidPlanner.uptimeShare): kept up (share 1) it is on for HP and P.Def; up part of the time (a short one on
		// a long reuse, such as Ultimate Defense) its HP and P.Def gain is weighted by the share (RaidHost.defence). Its damage needs no weighting: the timeline
		// casts it whenever the playstyle picks it and takes it off when it runs out, so the window's damage already has it for the time it is up.
		final Map<Integer, Double> shares = shares(body, cast);
		final java.util.List<Integer> held = shares.entrySet().stream().filter(entry -> entry.getValue() >= 1.0).map(Map.Entry::getKey).sorted().toList();
		final Map<Integer, Double> part = new java.util.TreeMap<>();
		shares.forEach((id, share) -> { if (share < 1.0) part.put(id, share); });
		// The burst: from the start to where its MP ran out (play's windowOut[1..4]); the steady pace: the rest of the window. Both scaled by busy, as the average is.
		final double burstS = (dealt[1] < 0) ? seconds : Math.max(REGEN_MS, dealt[1]) / 1000.0;
		final double restS = seconds - burstS;
		final double allShots = fight.soulshots() + fight.spiritshots();
		final RaidPlanner.Phase damage = phase(burstS, restS, (dealt[1] < 0) ? dealt[0] : dealt[2], dealt[0], busy);
		final RaidPlanner.Phase shotPhase = phase(burstS, restS, (dealt[1] < 0) ? allShots : dealt[3], allShots, busy);
		final RaidPlanner.Phase mp = phase(burstS, restS, (dealt[1] < 0) ? fight.mpUsed() : dealt[4], fight.mpUsed(), 1.0);
		return new Window(WINDOW_MS, (dealt[0] * busy) / seconds, (fight.soulshots() * busy) / seconds, (fight.spiritshots() * busy) / seconds, held, part, damage, shotPhase, mp);
	}

	/** @return a window's two phases from the amount at the burst's end and at the window's end, scaled by {@code scale}; no rest = the burst's rate throughout */
	private static RaidPlanner.Phase phase(double burstS, double restS, double atBurst, double atEnd, double scale)
	{
		final double burst = (atBurst * scale) / burstS;
		return (restS <= 0) ? RaidPlanner.Phase.flat(burst) : new RaidPlanner.Phase(burstS, burst, (Math.max(0, atEnd - atBurst) * scale) / restS);
	}

	/**
	 * @param body the bot's body
	 * @param buffs self buffs and stances it casts
	 * @return each one's share of the time it is up when recast as soon as it can (a stance 1; else {@link RaidPlanner#uptimeShare} of its abnormal time,
	 *         its reuse and its cast time on this body, as Creature.beginCast computes them), by skill id
	 */
	public static Map<Integer, Double> shares(Player body, java.util.Collection<Skill> buffs)
	{
		final Map<Integer, Double> out = new HashMap<>();
		for (Skill skill : buffs)
		{
			out.put(skill.getId(), skill.isToggle() ? 1.0 : RaidPlanner.uptimeShare(skill.getAbnormalTime() * 1000.0, reuseMs(body, skill), castMs(body, skill)));
		}
		return out;
	}

	/**
	 * The self buffs and stances a bot that plays no damage window (a raid's healer or buffer) would cast on itself: its playstyle's entries for its
	 * level that land on itself ({@link #onSelf}, the rule the window's timeline applies them by) and could fire at a boss someone else holds, as in the
	 * damage window (its HP stays full and it fights one target): not a pull tag, not an HP-gated limit or panic entry, not one for a pack, a player
	 * target or a shield it does not carry.
	 * shortcut: those conditions are read off the entry, not run through the engine's own check (PhantomPlaystyleEngine.conditionsPass is private);
	 * upgrade by exposing that check and asking it with the boss as the target.
	 * @param body the bot's body
	 * @return those skills
	 */
	/** FPC-772 conditions that never hold for a self buff at a boss someone else holds: a player target, a pack, a cast, a root, low HP. */
	private static final java.util.EnumSet<org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond> NOT_AT_A_BOSS = java.util.EnumSet.of(org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.ENEMIES_NEAR, org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.SAFE_CONTROL_PACK, org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.TARGET_MAGE, org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.TARGET_HAS_CP, org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.TARGET_SERVITOR, org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.TARGET_CASTING, org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.SELF_ROOTED, org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.NOT_RAID, org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.FRENZY_OR_GUTS, org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.BISON_BONUS, org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.PARTY_UNDER_ATTACK);

	/** @return whether a self entry could fire at a boss someone else holds (FPC-772: not a PvP entry, none of {@link #NOT_AT_A_BOSS}) */
	private static boolean bossSelfBuff(org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.PlayEntry entry)
	{
		if (entry.mode == org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Mode.PVP)
		{
			return false;
		}
		for (org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond cond : entry.conds)
		{
			if (NOT_AT_A_BOSS.contains(cond))
			{
				return false;
			}
		}
		return true;
	}

	public static java.util.List<Skill> playstyleSelfBuffs(Player body)
	{
		final PlayerClass playerClass = PlayerClass.getPlayerClass(body.getPlayerClass().getId());
		final String role = (playerClass == null) ? "DPS" : PhantomManager.roleForClass(playerClass).name();
		final org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Playstyle playstyle = org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.getInstance().getPlaystyle(body.getPlayerClass().getId(), role);
		final java.util.List<Skill> out = new java.util.ArrayList<>();
		if (playstyle == null)
		{
			return out;
		}
		final boolean shield = (body.getSecondaryWeaponItem() instanceof org.l2jmobius.gameserver.model.item.Armor armor) && (armor.getItemType() == org.l2jmobius.gameserver.model.item.type.ArmorType.SHIELD); // the engine's SHIELD check
		for (org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.PlayEntry entry : playstyle.entries)
		{
			final Skill skill = body.getKnownSkill(entry.skillId);
			if ((skill == null) || !entry.appliesAt(body.getLevel()) || !onSelf(skill) || out.contains(skill))
			{
				continue;
			}
			final org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Use use = entry.use;
			if ((use == org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Use.PULL) || (use == org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Use.LIMIT) || entry.conds.contains(org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.SELF_HP_BELOW) || entry.conds.contains(org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.MOBS_NEAR) || entry.conds.contains(org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.MOBS_UNSPOILED) || entry.conds.contains(org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.PVP) || entry.conds.contains(org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.FOCUS_ON_ME) || entry.conds.contains(org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.TARGET_FIGHTER) || (entry.conds.contains(org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData.Cond.SHIELD) && !shield) || !bossSelfBuff(entry))
			{
				continue;
			}
			out.add(skill);
		}
		return out;
	}

	/**
	 * @param windowMs 0 for a fight to the kill; above 0 a damage window that long (the monster never acts and never dies)
	 * @param dealt the damage the window dealt goes in [0] (null for a fight to the kill)
	 * @param castOut the lasting self buffs and stances it cast go in here (null when not wanted)
	 */
	private static Fight fight(Player body, Monster mob, double startMp, int startCharges, Shots shots, boolean withPet, int pack, long windowMs, double[] dealt, java.util.Set<Skill> castOut)
	{
		// Self buffs that outlast a fight are kept up across fights, as the hot bot keeps them: the fight is played again with
		// them already on, and their recast is charged by the time they last (upkeep MP a millisecond, and the share of the time
		// spent casting them), on every millisecond the bot spends, fighting or not.
		// A charge class banks its charges to the builder's cap between fights while safe at 30% MP or more
		// (PhantomClassRecovery.chargeUp): the fight opens at the cap, and the charges it spent are built again after it, one
		// cast at a time (the builder's hit time plus CHARGE_HOLD_MS each), MP paid, added to the fight's time and MP.
		final Skill builder = bankBuilder(body);
		final boolean banks = (builder != null) && ((startMp * 100) >= (PhantomPartyDowntime.MP_SIT * body.getMaxMp()));
		final int bankCap = banks ? PhantomSkillFeasibility.builderCap(builder, BANK_CAP) : 0;
		final int opening = banks ? Math.max(startCharges, bankCap) : startCharges;
		final java.util.Set<Skill> selfCast = new java.util.HashSet<>();
		// A damage window is one long fight with no fight after it: its charges are not rebuilt (the timeline builds them as it plays).
		final Fight first = settle(body, builder, bankCap, windowMs, play(body, mob, startMp, opening, shots, withPet, java.util.Set.of(), selfCast, pack, windowMs, dealt));
		if (castOut != null)
		{
			castOut.addAll(selfCast);
		}
		final java.util.Set<Skill> kept = new java.util.HashSet<>();
		for (Skill skill : selfCast)
		{
			if (!skill.isToggle() && ((skill.getAbnormalTime() * 1000L) > first.ms()))
			{
				kept.add(skill);
			}
		}
		// Its cubics are recast when they run out (PhantomManager.tendHunterCubics, between fights): their MP, cast time and crystals are upkeep too.
		final Map<Skill, Double> recast = new HashMap<>(); // skill -> how long one cast lasts
		for (Skill skill : kept)
		{
			recast.put(skill, skill.getAbnormalTime() * 1000.0);
		}
		if (withPet)
		{
			for (ColdCubics.Action cubic : ColdCubics.of(body, mob))
			{
				recast.put(cubic.summon(), cubic.durationMs());
			}
		}
		if (recast.isEmpty())
		{
			return first;
		}
		final Fight steady = kept.isEmpty() ? first : settle(body, builder, bankCap, windowMs, play(body, mob, startMp, opening, shots, withPet, kept, null, pack, windowMs, dealt));
		double mpPerMs = 0;
		double castShare = 0;
		final Map<Integer, Double> items = new HashMap<>();
		for (Map.Entry<Skill, Double> entry : recast.entrySet())
		{
			final Skill skill = entry.getKey();
			final double lasts = Math.max(1, entry.getValue());
			mpPerMs += PhantomCombatActions.mpCost(body, skill) / lasts;
			castShare += castMs(body, skill) / lasts;
			if ((skill.getItemConsumeId() > 0) && (skill.getItemConsumeCount() > 0))
			{
				items.merge(skill.getItemConsumeId(), skill.getItemConsumeCount() / lasts, Double::sum);
			}
		}
		return steady.withUpkeep(mpPerMs, Math.min(0.5, castShare), items, kept.stream().map(Skill::getId).sorted().toList());
	}

	/**
	 * What a bot hunting in the steady state of these fights carries when it stops (section 7's carried state): the charges
	 * the fight left (banked back to the cap when it banks), its kept self buffs and its servitor. A buff or a servitor's life
	 * is somewhere in its run at a random moment, so its time left is half of its whole time, as an expected value; the
	 * servitor is tended back to full between fights, as the timeline starts it.
	 * @param body the bot's body
	 * @param fight its last fight
	 * @return the state, NONE for nothing to carry
	 */
	static CarriedState steadyState(Player body, Fight fight)
	{
		final java.util.List<CarriedState.Buff> buffs = new java.util.ArrayList<>();
		for (int id : fight.keptBuffs())
		{
			final Skill skill = body.getKnownSkill(id);
			if (skill != null)
			{
				buffs.add(new CarriedState.Buff(id, skill.getLevel(), (skill.getAbnormalTime() * 1000L) / 2));
			}
		}
		CarriedState.Servitor servitor = null;
		final Pet pet = fight.pet();
		final Skill summon = (pet == null) ? null : body.getKnownSkill(pet.summonSkill());
		if (summon != null)
		{
			for (AbstractEffect effect : ColdHits.general(summon))
			{
				if (effect.getClass().getSimpleName().equals("Summon"))
				{
					final org.l2jmobius.gameserver.model.actor.instance.Servitor shape = ColdBody.servitor(ColdHitsFields.intField(effect, "_npcId", 0), body);
					final long life = ColdHitsFields.intField(effect, "_lifeTime", 0); // ms (Summon reads lifeTime seconds x 1000)
					if (shape != null)
					{
						servitor = new CarriedState.Servitor(pet.summonSkill(), shape.getMaxHp(), shape.getMaxMp(), life / 2);
					}
				}
			}
		}
		return new CarriedState(fight.chargesEnd(), java.util.List.copyOf(buffs), servitor, 0); // the caller keeps its death penalty
	}

	/** @return the charge builder the hot bot banks with between fights (PhantomPlaystyleEngine.pickPrep: the playstyle's self entry gated on CHARGES_BELOW), or null */
	private static Skill bankBuilder(Player body)
	{
		final int held = body.getCharges();
		final double mp = body.getCurrentMp();
		setCharges(body, 0);
		body.setCurrentMp(body.getMaxMp()); // asked as a rested bot would be: whether it has a builder, not whether it can pay now
		try
		{
			final PhantomPlaystyleEngine.CastAction prep = PhantomPlaystyleEngine.pickPrep(body, new PhantomPlaystyleEngine.PlayState());
			return (prep == null) ? null : prep.skill;
		}
		finally
		{
			setCharges(body, held);
			body.setCurrentMp(mp);
		}
	}

	/** @return a fight to the kill with its charge rebuild added ({@link #banked}); a damage window as it is */
	private static Fight settle(Player body, Skill builder, int cap, long windowMs, Fight fight)
	{
		return (windowMs > 0) ? fight : banked(body, builder, cap, fight);
	}

	/** @return the fight with the rebuild of the charges it spent added (each builder cast's hold and MP), when the bot banks */
	private static Fight banked(Player body, Skill builder, int cap, Fight fight)
	{
		if ((builder == null) || (cap <= 0) || (fight.chargesEnd() >= cap))
		{
			return fight;
		}
		final int gain = Math.max(1, chargeGain(builder));
		final int casts = (int) Math.ceil((double) (cap - fight.chargesEnd()) / gain);
		final long ms = casts * (builder.getHitTime() + CHARGE_HOLD_MS);
		final double mp = casts * PhantomCombatActions.mpCost(body, builder);
		return new Fight(fight.ms() + ms, fight.stalemate(), fight.mpUsed() + mp, fight.hpTaken(), fight.hpVariance(), fight.hpHealed(), fight.soulshots(), fight.spiritshots(), fight.casts(), cap, fight.spoiled(), fight.pet(), fight.upkeepMpPerMs(), fight.upkeepCastShare(), fight.upkeepItemsPerMs(), fight.keptBuffs(), fight.areaTaken(), fight.areaVariance(), fight.dotTaken(), fight.dotSeconds(), fight.dotCount());
	}

	/**
	 * @param kept self buffs already on at the start (kept up across fights), held for the whole fight
	 * @param selfCast collects the self buffs cast in the fight, or null
	 * @param windowMs 0 for a fight to the kill; above 0 a damage window: the monster never swings, thinks or casts (its hate is on
	 *            someone else), its HP is topped back up after every blow and does not regenerate, and the run stops at windowMs
	 * @param windowOut for a window, the damage dealt is written to [0]
	 */
	private static Fight play(Player body, Monster mob, double startMp, int startCharges, Shots shots, boolean withPet, java.util.Set<Skill> kept, java.util.Set<Skill> selfCast, int pack, long windowMs, double[] windowOut)
	{
		final boolean window = windowMs > 0;
		final long limit = window ? windowMs : STALEMATE_MS;
		double windowDealt = 0;
		// A window's samples at each regen tick (time, MP, damage dealt, shots fired, net MP spent so far), to find where its burst ends (windowOut).
		final List<double[]> samples = window ? new java.util.ArrayList<>() : null;
		double maxCost = 0; // the dearest cast it paid
		// The rest of a pulled pack: each stands at full HP until its turn as the target; area skills hit them all meanwhile.
		final double[] packHp = new double[Math.max(0, pack - 1)];
		java.util.Arrays.fill(packHp, mob.getMaxHp());
		final PlayerClass playerClass = PlayerClass.getPlayerClass(body.getPlayerClass().getId());
		final String role = (playerClass == null) ? "DPS" : PhantomManager.roleForClass(playerClass).name();
		final boolean mage = (playerClass != null) && playerClass.isMage();
		final boolean swings = PhantomManager.usesPhysicalAttacks(body, mage);
		final PhantomPlaystyleEngine.PlayState play = new PhantomPlaystyleEngine.PlayState();
		PhantomPlaystyleEngine.parkAutoSkills(body, play, role);

		body.setChargedShot(ShotType.SOULSHOTS, shots.soulshots());
		body.setChargedShot(ShotType.SPIRITSHOTS, shots.spiritshots() && !shots.blessed());
		body.setChargedShot(ShotType.BLESSED_SPIRITSHOTS, shots.spiritshots() && shots.blessed());
		ColdHits.face(body, mob, false);
		// The monster's body is one cached template shared by every fight (ColdBody.monster): a real skill hit can bring its HP to 0
		// and mark it dead, and a dead target makes every later cast unavailable, so a caster that never swings would stalemate
		// against it in every fight after the first (FPC-417). Each fight starts it, and the bot's body, alive.
		if (mob.isDead())
		{
			mob.setDead(false);
		}
		if (body.isDead())
		{
			body.setDead(false);
		}
		mob.setCurrentHp(mob.getMaxHp());
		body.setCurrentHp(body.getMaxHp());
		double mp = Math.min(body.getMaxMp(), startMp);
		double botHp = body.getMaxHp();
		double mobHp = mob.getMaxHp();
		int charges = startCharges;

		final Map<Integer, Long> readyAt = new HashMap<>();
		final Map<Skill, Long> heldOnBody = new HashMap<>(); // self buffs and stances put on the body, with their end (Long.MAX_VALUE for a stance)
		final Map<Skill, Long> heldOnMob = new HashMap<>(); // debuffs and holds put on the monster, with their expected end
		final Map<Integer, Integer> casts = new HashMap<>();
		long mobDisabledUntil = 0;
		boolean sleepBreaks = false;
		double dotPerMs = 0;
		long dotUntil = 0;
		double hpTaken = 0;
		double hpVariance = 0;
		double areaTaken = 0;
		double areaVariance = 0;
		double dotTaken = 0;
		double dotSeconds = 0;
		double dotCount = 0;
		double ss = 0;
		double sps = 0;
		double mpSpent = 0;
		double mpRegained = 0;
		double hpHealed = 0;
		double spoiled = 0;

		for (Skill skill : kept)
		{
			skill.applyEffects(body, body);
			heldOnBody.put(skill, Long.MAX_VALUE);
		}
		ColdHits.Hit swing = swings ? ColdHits.swing(body, mob, shots.soulshots()) : ColdHits.Hit.NONE;
		final double swingMs = Math.max(1, ColdHits.swingMs(body));
		final ColdHits.Hit mobSwing = ColdHits.swing(mob, body, false);
		final double mobSwingMs = Math.max(1, ColdHits.swingMs(mob));
		// The servitor: it swings at the monster, the monster hits whoever it hates more (damage is hate; a heal on the servitor
		// puts 1.5 x its effect point of hate on the healer; a servitor's death puts 500 killer hate on its owner).
		final Summoned summon = withPet ? summoned(body) : null;
		// A bot's own pet (a wolf or a hatchling, not a summoner's servitor): it swings at the monster and takes its share of the experience.
		// shortcut: the pet never draws the monster (the bot tanks) and never dies (the hot side revives it at once), upgrade by giving it the servitor's hate and HP.
		final org.l2jmobius.gameserver.model.actor.Summon ownPet = ((summon == null) && withPet) ? ColdBody.petOf(body) : null;
		final org.l2jmobius.gameserver.model.actor.Summon pet = (summon != null) ? ColdBody.servitor(summon.npcId(), body) : ownPet;
		double petHp = (pet == null) ? 0 : pet.getMaxHp();
		final ColdHits.Hit petSwing = (pet == null) ? ColdHits.Hit.NONE : ColdHits.swing(pet, mob, false);
		final double petSwingMs = (pet == null) ? 1 : Math.max(1, ColdHits.swingMs(pet));
		final ColdHits.Hit mobOnPet = (pet == null) ? ColdHits.Hit.NONE : ColdHits.swing(mob, pet, false);
		final Skill petHeal = (pet == null) ? null : body.getKnownSkill(org.l2jmobius.gameserver.managers.PhantomServitorRules.SERVITOR_HEAL);
		double hateBot = 0;
		final double hateRatio = mob.getHateRatio(body); // the template's SetHateGroup / Occupation / Race on the bot's damage (Attackable.addDamage; step 1b row 10)
		double hatePet = 0;
		long nextPetSwing = 0;
		// A baby pet's heals on its owner (BabyPet.CastTask): Greater Heal Trick under 15% HP on 75% of its thinks, Heal Trick under 80% on 25%, as expected values.
		// shortcut: its MP does not regenerate inside one fight and it casts no buff (the three pets' data has only the two heals), upgrade by reading the pet's MP regen.
		// shortcut: the heal is applied through the real status of the shared dummy body (a combat capture could record it), and the pet's MP resets each fight so cold heals slightly
		// stronger than hot, upgrade by healing a copy of the status and carrying the pet's MP across fights.
		final Skill babyMinor0 = babyHeal(ownPet, BABY_HEAL_MINOR);
		final Skill babyMajor = (babyHeal(ownPet, BABY_HEAL_MAJOR) != null) ? babyHeal(ownPet, BABY_HEAL_MAJOR) : babyMinor0; // with one heal known, BabyPet.onSpawn sets both to it
		final Skill babyMinor = (babyMinor0 != null) ? babyMinor0 : babyMajor;
		double babyMp = (babyMajor == null) ? 0 : ownPet.getMaxMp();
		double babyCredit = 0;
		long nextBabyThink = 3000;
		long babyLandAt = -1;
		Skill babyCasting = null;
		final Map<Integer, Long> babyReadyAt = new HashMap<>();

		// A ranged bot (a bow, or a mage at its casting range) lands its first hits before the monster walks up (step 4);
		// the monster's own reach counts (a ranged monster shoots back from there).
		final boolean bow = (body.getActiveWeaponItem() != null) && (body.getActiveWeaponItem().getItemType() == org.l2jmobius.gameserver.model.item.type.WeaponType.BOW);
		final int botRange = mage ? MAGE_CAST_RANGE : body.getPhysicalAttackRange();
		final int mobRange = mob.getPhysicalAttackRange();
		final double mobSpeed = Math.max(1, mob.getRunSpeed());
		final long approachMs = Math.max(0, Math.round(((botRange - mobRange) / mobSpeed) * 1000));
		final boolean kites = mage && !bow && (mobRange < KITE_STEP); // PhantomManager.kiteBack: a mage, from a melee monster (hot archers do not kite monsters)
		final Skill heal = selfHeal(body);
		// The monster's skills (AttackableAI.thinkAttack, once a second while it is not casting: a MAGE casts while it walks up,
		// the others once they stand): the SHORT_RANGE list within 150 of its target, then the LONG_RANGE list, each on the
		// skill chance (Npc.hasSkillChance), one skill of the list at random, cast when its MP, reuse and range let it.
		// As expected values: each think adds the chance to a credit, and a whole credit casts the list's next skill in turn.
		// Its heals first (the HEAL list, only for a monster with a GENERAL list): on itself with chance (100 - HP%) / 3 out of
		// 100 a think, the first that passes; a PARTY heal whenever it can (the ally heal never fires on this server).
		final List<Skill> mobHeals = mob.getTemplate().getAISkills(org.l2jmobius.gameserver.model.actor.enums.npc.AISkillScope.GENERAL).isEmpty() ? List.of() : mob.getTemplate().getAISkills(org.l2jmobius.gameserver.model.actor.enums.npc.AISkillScope.HEAL);
		double healCredit = 0;
		final List<Skill> mobShort = mob.getShortRangeSkills();
		final List<Skill> mobLong = mob.getLongRangeSkills();
		final double skillChance = (mob.getMinSkillChance() + mob.getMaxSkillChance()) / 200.0; // P(Rnd.get(100) < Rnd.get(min, max))
		final boolean mobNear = mobRange < MOB_SHORT_RANGE; // a monster that stands at its own reach is within 150 once it walked up
		final Map<Integer, Long> mobReadyAt = new HashMap<>();
		double mobMp = mob.getMaxMp();
		double shortCredit = 0;
		double longCredit = 0;
		int shortTurn = 0;
		int longTurn = 0;
		long nextThink = window ? Long.MAX_VALUE : (mob.getAiType() == AIType.MAGE) ? 0 : approachMs;
		long mobCastUntil = 0;
		Skill mobPending = null;
		long botHeldUntil = 0; // a stun, sleep or paralysis from the monster's skill on the bot
		final boolean dagger = "DAGGER".equals(role);
		final boolean pole = (body.getActiveWeaponItem() != null) && (body.getActiveWeaponItem().getItemType() == org.l2jmobius.gameserver.model.item.type.WeaponType.POLE);
		final int attackCount = (int) body.calcStat(Stat.ATTACK_COUNT_MAX, 1, null, null);
		final int poleExtras = (pole && !body.isAffected(org.l2jmobius.gameserver.model.effects.EffectFlag.POLEARM_SINGLE_TARGET) && (attackCount > 1)) ? attackCount : 0; // the server's loop takes up to ATTACK_COUNT_MAX more
		// Its cubics act from the first blow (CubicAction runs while the owner is in combat stance).
		final java.util.List<ColdCubics.Action> cubics = withPet ? ColdCubics.of(body, mob) : java.util.List.of();
		final long[] nextCubic = new long[cubics.size()];
		boolean behind = false; // a dagger at the monster's back (PhantomManager.positionHunterRear)
		int kiteSteps = 0;
		long nextKiteAt = 0;

		long t = 0;
		long busyUntil = 0;
		long nextDecision = 0;
		long nextSwing = 0;
		long nextMobSwing = window ? Long.MAX_VALUE : approachMs; // a window's monster never swings at the bot (nor its servitor)
		long nextRegen = REGEN_MS;
		Skill pending = null; // the cast whose effect lands when it ends
		try
		{
			while ((window || (mobHp > 0) || (standing(packHp) > 0)) && (t < limit))
			{
				// The next thing that happens.
				long next = Math.min(Math.max(nextDecision, botHeldUntil), nextRegen);
				next = Math.min(next, nextMobSwing);
				next = Math.min(next, (mobPending != null) ? mobCastUntil : Math.max(nextThink, mobCastUntil));
				for (long at : nextCubic)
				{
					next = Math.min(next, at);
				}
				if (pending != null)
				{
					next = Math.min(next, busyUntil);
				}
				if (swings)
				{
					next = Math.min(next, Math.max(Math.max(busyUntil, botHeldUntil), nextSwing));
				}
				if (window)
				{
					next = Math.min(next, limit); // the window ends on time
				}
				// Damage over time ticks continuously.
				if (dotPerMs > 0)
				{
					mobHp -= dotPerMs * Math.max(0, Math.min(next, dotUntil) - t);
				}
				t = Math.max(t, next);
				if (window)
				{
					// Unlimited HP: what the last events took is counted and the monster stands full again.
					windowDealt += mob.getMaxHp() - mobHp;
					mobHp = mob.getMaxHp();
					if (t >= limit)
					{
						break;
					}
				}
				if (mobHp <= 0)
				{
					// The target is down: the next of the pack is the target, fresh of the holds and DoT that were on the dead one.
					int nextUp = -1;
					for (int i = 0; i < packHp.length; i++)
					{
						if ((packHp[i] > 0) && (nextUp < 0))
						{
							nextUp = i;
						}
					}
					if (nextUp < 0)
					{
						break;
					}
					mobHp = packHp[nextUp];
					packHp[nextUp] = 0;
					for (Skill held : heldOnMob.keySet())
					{
						mob.stopSkillEffects(org.l2jmobius.gameserver.model.skill.enums.SkillFinishType.REMOVED, held.getId());
					}
					heldOnMob.clear();
					mobDisabledUntil = t;
					dotPerMs = 0;
					mobPending = null; // the dead one's cast in hand dies with it
					mobCastUntil = t;
					hateBot = 0; // the new target's hate starts over (it was pulled onto the bot)
					hatePet = 0;
				}

				// Expired holds on the body (a self buff's virtual end).
				final long nowT = t;
				heldOnBody.entrySet().removeIf(entry ->
				{
					if (entry.getValue() <= nowT)
					{
						body.stopSkillEffects(org.l2jmobius.gameserver.model.skill.enums.SkillFinishType.REMOVED, entry.getKey().getId());
						return true;
					}
					return false;
				});
				heldOnMob.entrySet().removeIf(entry ->
				{
					if (entry.getValue() <= nowT)
					{
						mob.stopSkillEffects(org.l2jmobius.gameserver.model.skill.enums.SkillFinishType.REMOVED, entry.getKey().getId());
						return true;
					}
					return false;
				});

				// A cast ends: its effect lands.
				if ((pending != null) && (t >= busyUntil))
				{
					final Skill skill = pending;
					pending = null;
					final String kind = ColdHits.damageKind(skill);
					if (kind != null)
					{
						setCharges(body, charges + skill.getChargeConsumeCount()); // EnergyDamage counts the charges held before the spend
						final ColdHits.Hit hit = ColdHits.skill(body, mob, skill, shots.soulshots(), shots.spiritshots() && !shots.blessed(), shots.spiritshots() && shots.blessed());
						final double drained = drainShare(skill) * Math.min(hit.mean(), Math.max(0, mobHp)); // HpDrain: power x the damage the monster had HP for
						if (drained > 0)
						{
							final double healed = Math.min(drained, body.getMaxHp() - botHp);
							botHp += healed;
							hpHealed += healed;
							body.setCurrentHp(botHp);
						}
						mobHp -= hit.mean();
						hateBot += hit.mean() * hateRatio;
						if (area(skill))
						{
							// An area skill hits the rest of the pack too (they stand gathered at the bot).
							for (int i = 0; i < packHp.length; i++)
							{
								if (packHp[i] > 0)
								{
									packHp[i] -= hit.mean() + ColdHits.lethal(body, mob, skill, Math.max(0, packHp[i] - hit.mean()));
								}
							}
						}
						final double lethal = ColdHits.lethal(body, mob, skill, Math.max(0, mobHp)); // Lethal and Lethal Blow's instant kill, expected
						mobHp -= lethal;
						hateBot += lethal * hateRatio;
						if (hit.mean() > 0)
						{
							mobDisabledUntil = afterHit(mobDisabledUntil, t, sleepBreaks);
						}
						if (skill.isPhysical() && shots.soulshots())
						{
							ss++;
						}
						else if (skill.isMagic() && skill.useSpiritShot() && shots.spiritshots())
						{
							sps++;
						}
					}
					if (hasEffect(skill, "Spoil"))
					{
						// Spoil lands on the server's magic success roll (the Spoil effect's calcSuccess); the hot bot recasts it (NOT_SPOILED)
						// until it holds, so the monster counts as spoiled once that is more likely than not.
						spoiled = 1 - ((1 - spoiled) * (1 - spoilChance(body, mob, skill)));
						if (spoiled >= 0.5)
						{
							mob.setSpoilerObjectId(body.getObjectId());
						}
					}
					final int gained = chargeGain(skill);
					if (gained > 0)
					{
						charges = Math.min(chargeCap(skill), charges + gained);
					}
					if (onSelf(skill))
					{
						skill.applyEffects(body, body);
						heldOnBody.put(skill, skill.isToggle() ? Long.MAX_VALUE : (t + (Math.max(1, skill.getAbnormalTime()) * 1000L)));
						if (selfCast != null)
						{
							selfCast.add(skill);
						}
						swing = swings ? ColdHits.swing(body, mob, shots.soulshots()) : ColdHits.Hit.NONE; // a buff can move its attack
					}
					if (skill.hasNegativeEffect() && (skill.getAbnormalType() != AbnormalType.NONE) && (skill.getAbnormalTime() > 0) && !mob.getEffectList().isMezHeld(skill))
					{
						// A debuff, control or DoT on the monster (alone or riding a damage skill), with the server's land chance:
						// it is put on the monster's body for real (its stats move, the engine sees it there) for its duration
						// times that chance, the expected time it holds.
						final double land = Math.max(0, Math.min(1, Formulas.calcEffectChance(body, mob, skill) / 100.0));
						final long held = Math.round(skill.getAbnormalTime() * 1000L * land);
						if (held > 0)
						{
							skill.applyEffects(body, mob);
							heldOnMob.put(skill, t + held);
							final AbnormalType type = skill.getAbnormalType();
							if (holds(type) && ColdHits.holdCanStart(skill, body, mob)) // a raid or grand boss is immune to Stun, as on the server
							{
								mobDisabledUntil = Math.max(mobDisabledUntil, t + held);
								sleepBreaks = (type == AbnormalType.SLEEP) && skill.isRemovedOnDamage();
							}
							final double dot = dotPerSecond(skill);
							if (dot > 0)
							{
								dotPerMs = dot / 1000.0;
								dotUntil = t + held;
							}
						}
					}
				}

				// A dagger steps behind a monster that cannot turn on it (stunned, asleep, paralysed, or on the servitor) and stands
				// there until it turns on the bot again (PhantomManager.positionHunterRear: not while casting, the step takes
				// HUNTER_REAR_GRACE_MS); from behind the server's own formulas give the blow and proximity bonuses and Backstab.
				if (dagger && (t >= approachMs))
				{
					final boolean turned = !window && (t >= mobDisabledUntil) && !((pet != null) && (petHp > 0) && (hatePet > hateBot)); // in a window it faces whoever holds it
					if (behind && turned)
					{
						behind = false;
						ColdHits.face(body, mob, false);
						swing = swings ? ColdHits.swing(body, mob, shots.soulshots()) : ColdHits.Hit.NONE;
					}
					else if (!behind && !turned && (t >= busyUntil) && (t >= botHeldUntil))
					{
						behind = true;
						ColdHits.face(body, mob, true);
						swing = swings ? ColdHits.swing(body, mob, shots.soulshots()) : ColdHits.Hit.NONE;
						busyUntil = t + REAR_STEP_MS;
						nextSwing = Math.max(nextSwing, busyUntil);
					}
				}

				// The bot's swing.
				if (swings && (t >= busyUntil) && (t >= botHeldUntil) && (t >= nextSwing))
				{
					final double dealt = Math.min(swing.mean(), Math.max(0, mobHp));
					mobHp -= swing.mean();
					hateBot += swing.mean() * hateRatio;
					if (swing.mean() > 0)
					{
						mobDisabledUntil = afterHit(mobDisabledUntil, t, sleepBreaks);
					}
					if (!bow)
					{
						// Creature.onHit: absorb buffs (Vampiric Rage and the like) give back their share of a melee hit's damage, HP and MP.
						final double healed = Math.min((body.calcStat(Stat.ABSORB_DAMAGE_PERCENT, 0, null, null) / 100.0) * dealt, body.getMaxHp() - botHp);
						if (healed > 0)
						{
							botHp += healed;
							hpHealed += healed;
							body.setCurrentHp(botHp);
						}
						final double mpBack = (body.calcStat(Stat.ABSORB_MANA_DAMAGE_PERCENT, 0, null, null) / 100.0) * dealt;
						mp = Math.min(body.getMaxMp(), mp + mpBack);
						mpRegained += mpBack;
					}
					if (poleExtras > 0)
					{
						// Creature.doAttackHitByPole: a pole also hits others in its arc, 85% of a hit then / 1.15 each, up to
						// ATTACK_COUNT_MAX of them (a gathered pack stands in its arc).
						double percent = 85;
						int left = poleExtras;
						for (int i = 0; (i < packHp.length) && (left > 0); i++)
						{
							if (packHp[i] > 0)
							{
								packHp[i] -= swing.mean() * (percent / 100.0);
								percent /= 1.15;
								left--;
							}
						}
					}
					if (shots.soulshots())
					{
						ss++;
					}
					nextSwing = t + Math.round(swingMs);
				}

				// A mage steps back from a melee monster on it (between casts, at most 3 times, 4 s apart): the monster walks the step again.
				if (kites && (t >= nextMobSwing) && (t >= busyUntil) && (kiteSteps < KITE_MAX_STEPS) && (t >= nextKiteAt) && (t >= mobDisabledUntil))
				{
					kiteSteps++;
					nextKiteAt = t + KITE_PAUSE;
					busyUntil = t + KITE_MOVE_MS;
					nextMobSwing = t + Math.round((KITE_STEP / mobSpeed) * 1000);
				}

				// The servitor's swing.
				if ((pet != null) && (petHp > 0) && (t >= nextPetSwing))
				{
					mobHp -= petSwing.mean();
					hatePet += (ownPet == null) ? petSwing.mean() : 0; // a bot's own pet draws nothing: the bot tanks
					nextPetSwing = t + Math.round(petSwingMs);
				}

				// The monster's swing (not while stunned, asleep or paralysed), on whoever it hates more; the rest of a pack
				// (tagged with hate for the bot when it was pulled) swings at the bot at the same pace.
				if (t >= nextMobSwing)
				{
					final int others = standing(packHp);
					if (others > 0)
					{
						botHp = Math.max(1, botHp - (others * mobSwing.mean()));
						hpTaken += others * mobSwing.mean();
						hpVariance += others * mobSwing.variance();
						body.setCurrentHp(botHp);
					}
					if ((t >= mobDisabledUntil) && (t >= mobCastUntil) && (mobHp > 0))
					{
						if ((pet != null) && (petHp > 0) && (hatePet > hateBot))
						{
							petHp -= mobOnPet.mean();
							if (petHp <= 0)
							{
								hateBot += 500; // Summon.addKillerHate
							}
						}
						else
						{
							botHp = Math.max(1, botHp - mobSwing.mean());
							hpTaken += mobSwing.mean();
							hpVariance += mobSwing.variance();
							body.setCurrentHp(botHp);
						}
					}
					nextMobSwing = t + Math.round(mobSwingMs);
				}

				// The cubics' actions: damage and holds on the monster, a drain's heal on the bot.
				for (int c = 0; c < nextCubic.length; c++)
				{
					if (t >= nextCubic[c])
					{
						final ColdCubics.Action cubic = cubics.get(c);
						mobHp -= cubic.damage();
						hateBot += cubic.damage() * hateRatio;
						if (cubic.holdMs() > 0)
						{
							mobDisabledUntil = Math.max(mobDisabledUntil, t + Math.round(cubic.holdMs()));
						}
						final double missing = body.getMaxHp() - botHp;
						final double healed = cubic.lifeHeal() ? ((missing > cubic.heal()) ? cubic.heal() : 0) : Math.min(cubic.heal(), missing); // CubicHeal waits until it misses more than one heal
						botHp += healed;
						hpHealed += healed;
						body.setCurrentHp(botHp);
						nextCubic[c] = t + Math.max(1, Math.round(cubic.delayMs()));
					}
				}

				// The baby pet's cast lands (its cast time after the think), then its next think.
				if ((babyCasting != null) && (t >= babyLandAt))
				{
					body.setCurrentHp(botHp);
					babyCasting.applyEffects(ownPet, body);
					hpHealed += Math.max(0, body.getCurrentHp() - botHp);
					botHp = body.getCurrentHp();
					babyCasting = null;
				}
				if ((babyMajor != null) && (babyCasting == null) && (t >= nextBabyThink) && (botHp > 0))
				{
					nextBabyThink = t + BABY_THINK_MS;
					final double hpShare = botHp / body.getMaxHp();
					final Skill pick = (hpShare < 0.15) ? babyMajor : ((babyMinor != babyMajor) && (hpShare < 0.8)) ? babyMinor : null;
					if (pick != null)
					{
						babyCredit += (pick == babyMajor) ? 0.75 : 0.25;
						if ((babyCredit >= 1) && (babyReadyAt.getOrDefault(pick.getId(), 0L) <= t) && (babyMp >= pick.getMpConsume()))
						{
							babyCredit -= 1;
							babyMp -= pick.getMpConsume();
							babyCasting = pick;
							babyLandAt = t + pick.getHitTime();
							babyReadyAt.put(pick.getId(), t + pick.getReuseDelay());
						}
					}
				}

				// The monster's cast ends: it lands on whoever it hates more.
				if ((mobPending != null) && (t >= mobCastUntil) && (mobHp > 0))
				{
					final Skill skill = mobPending;
					mobPending = null;
					if (mobHeals.contains(skill))
					{
						// A heal on itself, put on its body for real.
						mob.setCurrentHp(Math.max(1, mobHp));
						skill.applyEffects(mob, mob);
						mobHp = mob.getCurrentHp();
					}
					else
					{
						final boolean onPet = (pet != null) && (petHp > 0) && (hatePet > hateBot);
						final Creature victim = onPet ? pet : body;
						final double land = (skill.hasNegativeEffect() && (skill.getAbnormalType() != AbnormalType.NONE) && (skill.getAbnormalTime() > 0)) ? Math.max(0, Math.min(1, Formulas.calcEffectChance(mob, victim, skill) / 100.0)) : 0;
						final long held = Math.round(skill.getAbnormalTime() * 1000L * land);
						double damage = 0;
						double variance = 0;
						if (ColdHits.damageKind(skill) != null)
						{
							final ColdHits.Hit hit = ColdHits.skill(mob, victim, skill, false, false, false);
							damage = hit.mean();
							variance = hit.variance();
						}
						final double dot = dotPerSecond(skill) * (held / 1000.0); // a DoT's expected whole damage at once
						damage += dot;
						if (onPet)
						{
							petHp -= damage;
							if (petHp <= 0)
							{
								hateBot += 500; // Summon.addKillerHate
							}
						}
						else
						{
							botHp = Math.max(1, botHp - damage);
							hpTaken += damage;
							hpVariance += variance;
							if (skill.isAOE())
							{
								areaTaken += damage;
								areaVariance += variance;
							}
							if (dot > 0)
							{
								dotTaken += dot;
								dotSeconds += held / 1000.0;
								dotCount += land;
							}
							body.setCurrentHp(botHp);
							if (held > 0)
							{
								// A debuff on the bot is put on its body for real (its stats move) for its expected hold; a stun, sleep or
								// paralysis stops its decisions and swings that long.
								skill.applyEffects(mob, body);
								heldOnBody.put(skill, t + held);
								if (holds(skill.getAbnormalType()))
								{
									botHeldUntil = Math.max(botHeldUntil, t + held);
									if ((pending != null) && (busyUntil > t))
									{
										// The hold breaks the cast in its hands (Creature.abortCast): the effect never lands, the MP it
										// would pay at the cast's end (mpConsume) is not paid; the reuse already started stays.
										final double refund = pending.getMpConsume() * (PhantomCombatActions.mpCost(body, pending) / Math.max(1, pending.getMpInitialConsume() + pending.getMpConsume()));
										mp = Math.min(body.getMaxMp(), mp + refund);
										mpSpent -= refund;
										pending = null;
										busyUntil = t;
									}
								}
								swing = swings ? ColdHits.swing(body, mob, shots.soulshots()) : ColdHits.Hit.NONE;
							}
						}
					}
				}

				// The monster thinks: it may start a cast (not while held by the bot or casting).
				if ((t >= nextThink) && (mobPending == null) && (t >= mobCastUntil) && (mobHp > 0))
				{
					nextThink = t + MOB_THINK_MS;
					if (t >= mobDisabledUntil)
					{
						final int reach = (t < approachMs) ? botRange : mobRange; // how far apart they stand
						Skill cast = null;
						if (!mobHeals.isEmpty())
						{
							healCredit += Math.max(0, (100 - ((100 * mobHp) / mob.getMaxHp())) / 300.0);
							if (healCredit >= 1)
							{
								healCredit -= 1;
								for (Skill mobHeal : mobHeals)
								{
									if ((cast == null) && mobCan(mobHeal, mobMp, mobReadyAt, t, 0))
									{
										cast = mobHeal;
									}
								}
							}
							for (Skill mobHeal : mobHeals)
							{
								if ((cast == null) && (mobHeal.getTargetType() == TargetType.PARTY) && mobCan(mobHeal, mobMp, mobReadyAt, t, 0))
								{
									cast = mobHeal;
								}
							}
						}
						if ((cast == null) && !mobShort.isEmpty() && mobNear && (t >= approachMs))
						{
							shortCredit += skillChance * (1 + standing(packHp)); // each of a pack thinks and casts
							if (shortCredit >= 1)
							{
								shortCredit -= 1;
								final Skill pick = mobShort.get(shortTurn++ % mobShort.size());
								cast = mobCan(pick, mobMp, mobReadyAt, t, reach) ? pick : null;
							}
						}
						if ((cast == null) && !mobLong.isEmpty())
						{
							longCredit += skillChance * (1 + standing(packHp));
							if (longCredit >= 1)
							{
								longCredit -= 1;
								final Skill pick = mobLong.get(longTurn++ % mobLong.size());
								cast = mobCan(pick, mobMp, mobReadyAt, t, reach) ? pick : null;
							}
						}
						if (cast != null)
						{
							mobMp -= cast.getMpInitialConsume() + cast.getMpConsume();
							mobReadyAt.put(cast.getId(), t + reuseMs(mob, cast));
							mobCastUntil = t + Math.max(1, castMs(mob, cast));
							mobPending = cast;
						}
					}
				}

				// The server's regen tick: the bot's MP and HP, the monster's HP.
				if (t >= nextRegen)
				{
					final double mpTick = Formulas.calcMpRegen(body);
					mp = Math.min(body.getMaxMp(), mp + mpTick);
					mpRegained += mpTick;
					if ((mobHp > 0) && !window)
					{
						mobHp = Math.min(mob.getMaxHp(), mobHp + Formulas.calcHpRegen(mob)); // a dead target does not come back
					}
					mobMp = Math.min(mob.getMaxMp(), mobMp + Formulas.calcMpRegen(mob));
					nextRegen = t + REGEN_MS;
					if (samples != null)
					{
						samples.add(new double[] { t, mp, windowDealt, ss + sps, mpSpent - mpRegained });
					}
				}

				// The hunter's decision.
				if ((t >= nextDecision) && (t >= botHeldUntil))
				{
					nextDecision = t + DECISION_MS;
					// The hot servitor tending (PhantomManager.tendHunterServitor): it heals its servitor below 60% HP, at any time.
					if ((t >= busyUntil) && (petHeal != null) && (petHp > 0) && ((petHp * 100) < (60 * pet.getMaxHp())) && (readyAt.getOrDefault(petHeal.getId(), 0L) <= t) && (mp >= PhantomCombatActions.mpCost(body, petHeal)))
					{
						pet.setCurrentHp(petHp);
						petHeal.applyEffects(body, pet);
						petHp = pet.getCurrentHp();
						hateBot += 1.5 * Math.abs(petHeal.getEffectPoint());
						final double cost = PhantomCombatActions.mpCost(body, petHeal);
						maxCost = Math.max(maxCost, cost);
						mp -= cost;
						mpSpent += cost;
						casts.merge(petHeal.getId(), 1, Integer::sum);
						readyAt.put(petHeal.getId(), t + reuseMs(body, petHeal));
						busyUntil = t + castMs(body, petHeal);
					}
					// The hot self heal (PhantomManager.livingSelfHeal): below 60% HP a heal of its own, cast for real on the body.
					if ((t >= busyUntil) && (heal != null) && ((botHp * 100) < (SELF_HEAL_PERCENT * body.getMaxHp())) && (readyAt.getOrDefault(heal.getId(), 0L) <= t) && (mp >= PhantomCombatActions.mpCost(body, heal)))
					{
						body.setCurrentHp(botHp);
						heal.applyEffects(body, body);
						hpHealed += body.getCurrentHp() - botHp;
						botHp = body.getCurrentHp();
						final double cost = PhantomCombatActions.mpCost(body, heal);
						maxCost = Math.max(maxCost, cost);
						mp -= cost;
						mpSpent += cost;
						casts.merge(heal.getId(), 1, Integer::sum);
						readyAt.put(heal.getId(), t + reuseMs(body, heal));
						busyUntil = t + castMs(body, heal);
					}
					if (t >= busyUntil)
					{
						body.setCurrentMp(mp);
						setCharges(body, charges);
						mob.setCurrentHp(Math.max(1, mobHp));
						for (Map.Entry<Integer, Long> entry : readyAt.entrySet())
						{
							final Skill skill = body.getKnownSkill(entry.getKey());
							if (skill != null)
							{
								final long left = entry.getValue() - t;
								if (left > 0)
								{
									body.disableSkill(skill, left);
								}
								else
								{
									body.enableSkill(skill);
								}
							}
						}
						final long now = EPOCH + t;
						PhantomPlaystyleEngine.setVirtualNow(now);
						PhantomPlaystyleEngine.setVirtualPack(1 + standing(packHp)); // its MOBS_NEAR entries see the pack
						final PhantomPlaystyleEngine.CastAction action = PhantomPlaystyleEngine.choose(body, mob, play, true, true, HUNTER_MP_RESERVE, role);
						final long at = t;
						final double mpNow = mp;
						final int chargesNow = charges;
						final Skill[] launched = new Skill[1];
						PhantomCombatActions.executeVirtual(body, play, action, now, false, skill ->
						{
							final double cost = PhantomCombatActions.mpCost(body, skill);
							if ((cost > mpNow) || (chargesNow < skill.getChargeConsumeCount()))
							{
								return false;
							}
							launched[0] = skill;
							return true;
						});
						if (launched[0] != null)
						{
							final Skill skill = launched[0];
							final double cost = PhantomCombatActions.mpCost(body, skill);
							maxCost = Math.max(maxCost, cost);
							mp -= cost;
							mpSpent += cost;
							charges -= skill.getChargeConsumeCount();
							casts.merge(skill.getId(), 1, Integer::sum);
							readyAt.put(skill.getId(), at + reuseMs(body, skill));
							busyUntil = at + castMs(body, skill);
							pending = skill;
						}
					}
				}
			}
		}
		finally
		{
			PhantomPlaystyleEngine.clearVirtualNow();
			for (Skill held : heldOnBody.keySet())
			{
				body.stopSkillEffects(org.l2jmobius.gameserver.model.skill.enums.SkillFinishType.REMOVED, held.getId());
			}
			mob.stopAllEffects(); // the monster's body is shared: it starts the next timeline clean
			// A damage skill or DoT put on it for real adds the bot's body (and its pet) to its hate list (Attackable.addDamage) and sets its AI to
			// attack, which puts it on the think task. The template is kept for the whole uptime, so without this every body that ever fought it stays
			// in memory with its whole inventory, and the unspawned monster thinks every second (FPC-458).
			mob.clearAggroList();
			// Every hit also puts the body (and its pet) on the monster's attacker list (NpcStatus.reduceHp), which only death, a teleport or the AI's
			// think ever clears. The template never dies or thinks, so each body that hit it stayed reachable for the whole uptime (FPC-483).
			mob.getAttackByList().clear();
			if (mob.hasAI())
			{
				mob.getAI().stopAITask();
				mob.detachAI();
			}
			mob.setSpoilerObjectId(0);
			for (Integer id : readyAt.keySet())
			{
				final Skill skill = body.getKnownSkill(id);
				if (skill != null)
				{
					body.enableSkill(skill);
				}
			}
		}
		if (window)
		{
			windowOut[0] = windowDealt + (mob.getMaxHp() - mobHp);
			if (windowOut.length > 4)
			{
				// The burst ends where its MP ran out: down to the reserve the hot hunter keeps (HUNTER_MP_RESERVE) within one cast and one regen
				// tick, the most its MP swings once it only spends what regen gives back (RaidPlanner.burstEnd). -1: it never ran out in the window.
				// shortcut: read at the regen ticks (3 s apart), and the MP its kept buffs' recasts cost (upkeep, charged outside the timeline) is not in this
				// MP, so a bot with costly kept buffs runs out a little later here than it would; upgrade by charging the upkeep inside the window's MP.
				final double[] mps = new double[samples.size()];
				for (int i = 0; i < mps.length; i++)
				{
					mps[i] = samples.get(i)[1];
				}
				final int end = RaidPlanner.burstEnd(mps, (HUNTER_MP_RESERVE / 100.0) * body.getMaxMp(), maxCost + Formulas.calcMpRegen(body));
				final double[] at = (end < 0) ? null : samples.get(end);
				windowOut[1] = (at == null) ? -1 : at[0];
				windowOut[2] = (at == null) ? 0 : at[2];
				windowOut[3] = (at == null) ? 0 : at[3];
				windowOut[4] = (at == null) ? 0 : at[4];
			}
		}
		final boolean stalemate = !window && ((mobHp > 0) || (standing(packHp) > 0));
		final Pet petOut = (pet == null) ? null : (summon == null) ? new Pet(0, ColdBody.ownerExpShare(ownPet), false, 0, 0) : new Pet(summon.skill().getId(), summon.expShare(), petHp <= 0, summon.crystalItem(), summon.crystalsPerMs());
		return new Fight(window ? t : stalemate ? STALEMATE_MS : t, stalemate, mpSpent - mpRegained, hpTaken, hpVariance, hpHealed, ss, sps, casts, charges, spoiled, petOut, 0, 0, Map.of(), java.util.List.of(), areaTaken, areaVariance, dotTaken, dotSeconds, dotCount);
	}

	/** @return the baby pet's heal skill of this id at its level (PetData.getAvailableLevel, as BabyPet.onSpawn reads it), or null for any other pet */
	private static Skill babyHeal(org.l2jmobius.gameserver.model.actor.Summon pet, int skillId)
	{
		if ((pet == null) || !pet.getTemplate().isType("BabyPet"))
		{
			return null;
		}
		final int level = org.l2jmobius.gameserver.data.xml.PetDataTable.getInstance().getPetData(pet.getId()).getAvailableLevel(skillId, pet.getLevel());
		return (level == 0) ? null : org.l2jmobius.gameserver.data.xml.SkillData.getInstance().getSkill(skillId, level);
	}

	/** @return how many of the rest of a pack still stand */
	private static int standing(double[] packHp)
	{
		int n = 0;
		for (double hp : packHp)
		{
			n += (hp > 0) ? 1 : 0;
		}
		return n;
	}

	/** @return whether a skill hits an area (3.0's isArea: AREA, FRONT_AREA, AURA, FRONT_AURA, BEHIND_AURA) */
	static boolean area(Skill skill)
	{
		final TargetType type = skill.getTargetType();
		return (type == TargetType.AREA) || (type == TargetType.FRONT_AREA) || (type == TargetType.AURA) || (type == TargetType.FRONT_AURA) || (type == TargetType.BEHIND_AURA);
	}

	/**
	 * 3.0's packFor: the biggest pack a bot can finish with its area skills, the smaller of the pull cap
	 * (PhantomPartyManager.MAX_PULL_SIZE) and its best damaging area skill's fewest targets; 1 without one.
	 */
	public static int packCap(Player body)
	{
		int cap = 1;
		for (Skill skill : body.getAllSkills())
		{
			if (!skill.isPassive() && area(skill) && (skill.getAffectRange() > 0) && (skill.getPower() > 0) && !skill.isDebuff())
			{
				cap = Math.max(cap, Math.min(org.l2jmobius.gameserver.managers.PhantomPartyManager.MAX_PULL_SIZE, skill.getAffectLimitMin()));
			}
		}
		return cap;
	}

	/** @return the strongest heal the body can put on itself (PhantomManager.bestLivingSelfHeal), or null */
	private static Skill selfHeal(Player body)
	{
		Skill best = null;
		for (Skill skill : body.getAllSkills())
		{
			if ((skill == null) || skill.isPassive() || skill.isToggle() || skill.isDebuff() || !skill.hasEffectType(org.l2jmobius.gameserver.model.effects.EffectType.HEAL))
			{
				continue;
			}
			final TargetType target = skill.getTargetType();
			if (((target == TargetType.SELF) || (target == TargetType.ONE) || (target == TargetType.PARTY)) && ((best == null) || (skill.getMagicLevel() > best.getMagicLevel())))
			{
				best = skill;
			}
		}
		return best;
	}

	/** Sets the body's charges (the server's own counter, read by EnergyDamage and the playstyle's charge conditions). */
	private static void setCharges(Player body, int charges)
	{
		if (body.getCharges() != charges)
		{
			body.clearCharges();
			if (charges > 0)
			{
				body.increaseCharges(charges, charges);
			}
		}
	}

	/**
	 * A hit on a held monster: a sleep marked removedOnDamage ends; a stun or paralysis breaks 1 time in 10, so as an
	 * expected value a tenth of the hold left is lost.
	 * @return when the hold ends now
	 */
	private static long afterHit(long disabledUntil, long t, boolean sleepBreaks)
	{
		if (disabledUntil <= t)
		{
			return disabledUntil;
		}
		return sleepBreaks ? t : (t + Math.round((disabledUntil - t) * 0.9));
	}

	/** @return AttackableAI.checkSkillCastConditions and the cast range test: MP above the skill's consume, off reuse, and in reach (edge to edge) */
	private static boolean mobCan(Skill skill, double mp, Map<Integer, Long> readyAt, long t, int reach)
	{
		return (skill.getMpConsume() < mp) && (readyAt.getOrDefault(skill.getId(), 0L) <= t) && ((skill.getCastRange() < 1) || (reach <= skill.getCastRange()));
	}

	/** @return whether a hold of this kind stops the monster hitting (root and fear stop only its walk) */
	private static boolean holds(AbnormalType type)
	{
		return (type == AbnormalType.STUN) || (type == AbnormalType.SLEEP) || (type == AbnormalType.PARALYZE);
	}

	/** @return whether the skill is one the bot casts on itself that lasts (a self buff or a stance) */
	private static boolean onSelf(Skill skill)
	{
		return !skill.hasNegativeEffect() && ((skill.getTargetType() == TargetType.SELF) || skill.isToggle()) && (skill.isContinuous() || skill.isToggle());
	}

	/** @return a DoT skill's damage a second (DamOverTime: power x ticks x tick ratio / 1000 every ticks x tick ratio, AbstractEffect.getDamagePerSecond) */
	private static double dotPerSecond(Skill skill)
	{
		double total = 0;
		for (AbstractEffect effect : ColdHits.general(skill))
		{
			total += Math.max(0, effect.getDamagePerSecond());
		}
		return total;
	}

	/**
	 * The servitor a summoner calls: its strongest learned summon (PhantomServitorRules.pickSummon) and that skill's Summon
	 * effect parameters (the servitor template, its experience share, its crystal upkeep).
	 */
	record Summoned(Skill skill, int npcId, double expShare, int crystalItem, double crystalsPerMs)
	{
	}

	/** @return the servitor this body summons, or null when it knows no summon */
	static Summoned summoned(Player body)
	{
		final int skillId = org.l2jmobius.gameserver.managers.PhantomServitorRules.pickSummon(id -> body.getKnownSkill(id) != null);
		final Skill skill = (skillId == 0) ? null : body.getKnownSkill(skillId);
		if (skill == null)
		{
			return null;
		}
		for (AbstractEffect effect : ColdHits.general(skill))
		{
			if (effect.getClass().getSimpleName().equals("Summon"))
			{
				final int npcId = ColdHitsFields.intField(effect, "_npcId", 0);
				final double share = ColdHitsFields.floatField(effect, "_expMultiplier", 1);
				final org.l2jmobius.gameserver.model.item.holders.ItemHolder consume = ColdHitsFields.objectField(effect, "_consumeItem");
				final org.l2jmobius.gameserver.model.actor.templates.NpcTemplate template = org.l2jmobius.gameserver.data.xml.NpcData.getInstance().getTemplate(npcId);
				final int written = ColdHitsFields.intField(effect, "_consumeItemInterval", 0);
				// Summon.onStart: no interval written means 240 s (60 s for a siege weapon).
				final int interval = (written > 0) ? written : (((template != null) && (template.getRace() == org.l2jmobius.gameserver.model.actor.enums.creature.Race.SIEGE_WEAPON)) ? 60 : 240);
				final int item = ((consume == null) || (interval <= 0)) ? 0 : consume.getId();
				final double perMs = (item == 0) ? 0 : (consume.getCount() / (interval * 1000.0));
				return (npcId == 0) ? null : new Summoned(skill, npcId, share, item, perMs);
			}
		}
		return null;
	}

	/** @return an HpDrain skill's share of its damage the caster gets back (its power), 0 for another skill */
	private static double drainShare(Skill skill)
	{
		for (AbstractEffect effect : ColdHits.general(skill))
		{
			if (effect.getClass().getSimpleName().equals("HpDrain"))
			{
				return ColdHits.field(effect, "_power", 0d);
			}
		}
		return 0;
	}

	/** @return whether the skill carries an effect of this handler */
	static boolean hasEffect(Skill skill, String handler)
	{
		for (AbstractEffect effect : ColdHits.general(skill))
		{
			if (effect.getClass().getSimpleName().equals(handler))
			{
				return true;
			}
		}
		return false;
	}

	/** @return the chance one Spoil cast lands (Formulas.calcMagicSuccess, sampled) */
	private static double spoilChance(Player body, Monster mob, Skill skill)
	{
		int landed = 0;
		for (int i = 0; i < 40; i++)
		{
			landed += Formulas.calcMagicSuccess(body, mob, skill) ? 1 : 0;
		}
		return landed / 40.0;
	}

	/** @return the charges a builder adds (FocusEnergy/FocusMaxEnergy), 0 for any other skill */
	private static int chargeGain(Skill skill)
	{
		for (AbstractEffect effect : ColdHits.general(skill))
		{
			final String name = effect.getClass().getSimpleName();
			if (name.equals("FocusEnergy"))
			{
				return 1;
			}
			if (name.equals("FocusMaxEnergy"))
			{
				return 7;
			}
		}
		return 0;
	}

	/** @return the most charges the builder reaches (its effect's charge parameter) */
	private static int chargeCap(Skill skill)
	{
		for (AbstractEffect effect : ColdHits.general(skill))
		{
			if (effect.getClass().getSimpleName().startsWith("FocusEnergy") || effect.getClass().getSimpleName().startsWith("FocusMaxEnergy"))
			{
				try
				{
					final java.lang.reflect.Field field = effect.getClass().getDeclaredField("_charge");
					field.setAccessible(true);
					return ((Number) field.get(effect)).intValue();
				}
				catch (ReflectiveOperationException | RuntimeException e)
				{
					return 7;
				}
			}
		}
		return 7;
	}

	/** @return a cast's time on this body (Creature.beginCast: attack or casting speed, spiritshots x0.7 for magic, the client's floors) */
	public static long castMs(Creature body, Skill skill)
	{
		int skillTime = skill.getHitTime() + skill.getCoolTime();
		if (!skill.isChanneling() || (skill.getChannelingSkillId() == 0))
		{
			if (!skill.isStatic())
			{
				skillTime = Formulas.calcAtkSpd(body, skill, skillTime);
			}
			if (skill.isMagic() && (body.isChargedShot(ShotType.SPIRITSHOTS) || body.isChargedShot(ShotType.BLESSED_SPIRITSHOTS)))
			{
				skillTime = (int) (0.7 * skillTime);
			}
		}
		if (skill.isMagic() && ((skill.getHitTime() + skill.getCoolTime()) > 550) && (skillTime < 550))
		{
			skillTime = 550;
		}
		else if (!skill.isStatic() && ((skill.getHitTime() + skill.getCoolTime()) >= 500) && (skillTime < 500))
		{
			skillTime = 500;
		}
		return Math.max(0, skillTime);
	}

	/** @return a cast's reuse on this body (Creature.beginCast: the reuse rates and the Interlude speed adjustment) */
	public static long reuseMs(Creature body, Skill skill)
	{
		double reuse;
		if (skill.isStaticReuse() || skill.isStatic())
		{
			reuse = skill.getReuseDelay();
		}
		else if (skill.isMagic())
		{
			reuse = (int) (skill.getReuseDelay() * body.calcStat(Stat.MAGIC_REUSE_RATE, 1, null, null));
			reuse *= 333f / body.getMAtkSpd();
		}
		else if (skill.isPhysical())
		{
			reuse = (int) (skill.getReuseDelay() * body.calcStat(Stat.P_REUSE, 1, null, null));
			reuse *= 333f / body.getPAtkSpd();
		}
		else
		{
			reuse = (int) (skill.getReuseDelay() * body.calcStat(Stat.DANCE_REUSE, 1, null, null));
			reuse *= 333f / body.getPAtkSpd();
		}
		return body.isPlayer() ? (long) (reuse * ClassBalanceConfig.SKILL_REUSE_MULTIPLIERS[body.asPlayer().getPlayerClass().getId()]) : (long) reuse; // Creature.beginCast: the class multiplier is a playable's
	}
}
