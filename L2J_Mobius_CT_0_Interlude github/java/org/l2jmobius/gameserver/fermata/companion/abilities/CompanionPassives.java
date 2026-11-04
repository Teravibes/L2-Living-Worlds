package org.l2jmobius.gameserver.fermata.companion.abilities;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.skill.EffectScope;
import org.l2jmobius.gameserver.model.stats.functions.FuncTemplate;
import org.l2jmobius.gameserver.fermata.companion.hooks.CompanionCondition;
import org.l2jmobius.gameserver.fermata.companion.hooks.CombatHooks;
import org.l2jmobius.gameserver.fermata.companion.hooks.CombatHooks.DamageEvent;
import org.l2jmobius.gameserver.fermata.companion.hooks.CombatHooks.EffectEvent;
import org.l2jmobius.gameserver.fermata.companion.hooks.CombatHooks.Handle;
import org.l2jmobius.gameserver.taskmanagers.AttackStanceTaskManager;

/**
 * The 33 family passives. Most are plain stat funcs in the XML (resistances, evasion, Final Frenzy style {@code <player hp="..."/>} conditions,
 * {@code <target race_id="..."/>} for Primeval Apex). The rest are wired here:
 * <ul>
 * <li>conditional stat funcs decided by code ({@link CompanionCondition}), attached to the passive at start: Bristling Temper, Shared Quarry, Tribal
 * Muster, Keen-Eyed Diver, Ambush Instinct, Blood Scent; and to two actives' own effects: Horn Sweep's armour, Mark the Quarry's focus;</li>
 * <li>combat hooks that exist only while a companion of the family is out ({@link CompanionPresence#gate}): Underfoot, Stalker's Patience, Venomous
 * Locks, Mana Hunger, Slick Skin. They are scoped hook listeners: each out companion of these families carries a hook interest, so they run only for
 * the damage, hits and effects that involve one of them;</li>
 * <li>the sweep's ticker: Restless Spirits;</li>
 * <li>rules the abilities read: Spring Step ({@link CompanionDispatch#afterAbility}), Keen Eye ({@link CompanionEffects}), Deep Wounds (Saber Rake),
 * Steady Hooves ({@link CompanionMoves#isMovable}), Windcaller ({@link #attackRange}).</li>
 * </ul>
 */
public final class CompanionPassives
{
	/** How long a counted neighbourhood (Bristling Temper, Tribal Muster) is reused before it is counted again. */
	static final long COUNT_CACHE_MS = 500;

	/** Stalker's Patience: the most targets a prowler remembers having struck. */
	static final int PATIENCE_MEMORY = 32;

	private static final Map<Integer, long[]> COUNTS = new ConcurrentHashMap<>();
	private static final Map<Integer, Set<Integer>> STRUCK = new ConcurrentHashMap<>();
	private static final Map<Integer, Integer> SWEPT = new ConcurrentHashMap<>();

	/** The skill objects that already carry their code-decided funcs (weak: a reloaded skill table drops the old ones). */
	private static final Set<Skill> ATTACHED = Collections.newSetFromMap(new WeakHashMap<>());

	private static boolean _attached;

	private CompanionPassives()
	{
	}

	/**
	 * Attach the code-decided funcs and register the gates and tickers. Called once at start, after the skill table loaded.
	 */
	static synchronized void attach()
	{
		if (!_attached)
		{
			_attached = true;
			registerGates();
		}
		attachFuncs();
	}

	/**
	 * Attach the code-decided funcs to the skills the skill table holds now. Idempotent per skill object, so it is safe to call again after the
	 * skill table reloaded (the reloaded skills are new objects without them).
	 */
	static synchronized void attachFuncs()
	{
		for (int family = 0; family < CompanionKit.FAMILY_COUNT; family++)
		{
			final Skill passive = SkillData.getInstance().getSkill(CompanionKit.passive(family), 1);
			if (passive == null || !ATTACHED.add(passive))
			{
				continue;
			}

			attachRules(family, passive);
		}

		attachEffectRules();
	}

	/**
	 * The family gates (scoped listeners: they hear only events that involve a companion carrying hook interest), the ticker and the memory cleanup
	 * (no skill table needed).
	 */
	static void registerGates()
	{
		CompanionPresence.onForget(id ->
		{
			COUNTS.remove(id);
			STRUCK.remove(id);
			SWEPT.remove(id);
		});

		CompanionPresence.gate(CompanionKit.ELPY, () -> new Handle[]
		{
			CombatHooks.addScopedDamageListener(CompanionPassives::underfoot)
		});
		CompanionPresence.gate(CompanionKit.PROWLER, () -> new Handle[]
		{
			CombatHooks.addScopedDamageListener(CompanionPassives::stalkersPatience)
		});
		CompanionPresence.gate(CompanionKit.GORGON, () -> new Handle[]
		{
			CombatHooks.addScopedHitListener(CompanionPassives::venomousLocks)
		});
		CompanionPresence.gate(CompanionKit.SERPENT, () -> new Handle[]
		{
			CombatHooks.addScopedHitListener(CompanionPassives::manaHunger)
		});
		CompanionPresence.gate(CompanionKit.TOAD, () -> new Handle[]
		{
			CombatHooks.addScopedEffectListener(CompanionPassives::slickSkin)
		});
		CompanionPresence.ticker(CompanionKit.GRENDEL, CompanionPassives::restlessSpirits);
	}

	private static void attachRules(int family, Skill passive)
	{
		final StatSet t = CompanionTuning.of(passive.getId());
		switch (family)
		{
			case CompanionKit.BOAR ->
			{
				final double radius = t.getDouble("cmpRadius", 150);
				final double step = t.getDouble("cmpStep", 0.04);
				final int steps = t.getInt("cmpMaxSteps", 5);
				for (int k = 1; k <= steps; k++)
				{
					final int need = k;
					passive.attach(rule((c, e, s) -> enemiesNear(c, radius) >= need, Stat.POWER_ATTACK, CompanionRules.stepRatio(k, step)));
				}
			}
			case CompanionKit.WOLF -> passive.attach(rule((c, e, s) -> sharesQuarry(c), Stat.POWER_ATTACK_SPEED, t.getDouble("cmpBonus", 1.10)));
			case CompanionKit.CROKIAN ->
			{
				final double radius = t.getDouble("cmpRadius", 300);
				final double step = t.getDouble("cmpStep", 0.03);
				final int steps = t.getInt("cmpMaxSteps", 4);
				for (int k = 1; k <= steps; k++)
				{
					final int need = k;
					final double ratio = CompanionRules.stepRatio(k, step);
					passive.attach(rule((c, e, s) -> partyNear(c, radius) >= need, Stat.POWER_ATTACK, ratio));
					passive.attach(rule((c, e, s) -> partyNear(c, radius) >= need, Stat.POWER_DEFENCE, ratio));
				}
			}
			case CompanionKit.PTEROSAUR -> passive.attach(rule((c, e, s) -> keenEyedDiver(c, e), Stat.POWER_ATTACK, t.getDouble("cmpBonus", 1.20)));
			case CompanionKit.RAPTOR -> passive.attach(rule((c, e, s) -> ambushInstinct(c, e), Stat.CRITICAL_RATE, t.getDouble("cmpBonus", 1.30)));
			case CompanionKit.SHARK ->
			{
				passive.attach(rule((c, e, s) -> bloodScent(c, e), Stat.POWER_ATTACK, t.getDouble("cmpBonus", 1.15)));
				passive.attach(rule((c, e, s) -> c.isMoving() && c.getTarget() instanceof Creature prey && bloodScent(c, prey), Stat.MOVE_SPEED, t.getDouble("cmpSpeed", 1.10)));
			}
			default ->
			{
				// Pure XML, or read by the abilities.
			}
		}
	}

	/**
	 * Funcs of two actives' own effects: Horn Sweep's armour grows with the enemies the sweep hit, Mark the Quarry's focus applies only against the
	 * marked enemy.
	 */
	private static void attachEffectRules()
	{
		final Skill hornSweep = SkillData.getInstance().getSkill(KitsAnimals.HORN_SWEEP, 1);
		final Skill armourCarrier = (hornSweep == null) ? null : CompanionEffects.template(hornSweep, 0);
		final AbstractEffect armour = ((armourCarrier == null) || !ATTACHED.add(armourCarrier)) ? null : firstEffect(armourCarrier);
		if (armour != null)
		{
			final StatSet t = CompanionTuning.of(KitsAnimals.HORN_SWEEP);
			final double step = t.getDouble("cmpStep", 0.05);
			final int steps = t.getInt("cmpMaxSteps", 5);
			for (int k = 1; k <= steps; k++)
			{
				final int need = k;
				armour.attach(rule((c, e, s) -> sweptCount(c) >= need, Stat.POWER_DEFENCE, CompanionRules.stepRatio(k, step)));
			}
		}

		final Skill mark = SkillData.getInstance().getSkill(KitsBeasts.MARK_THE_QUARRY, 1);
		final Skill focusCarrier = (mark == null) ? null : CompanionEffects.template(mark, 1);
		final AbstractEffect focus = ((focusCarrier == null) || !ATTACHED.add(focusCarrier)) ? null : firstEffect(focusCarrier);
		if (focus != null)
		{
			focus.attach(rule((c, e, s) -> isMarkedFor(c, e), Stat.CRITICAL_RATE, CompanionTuning.of(KitsBeasts.MARK_THE_QUARRY).getDouble("cmpBonus", 1.25)));
		}
	}

	private static AbstractEffect firstEffect(Skill carrier)
	{
		final java.util.List<AbstractEffect> effects = carrier.getEffects(EffectScope.GENERAL);
		return ((effects == null) || effects.isEmpty()) ? null : effects.get(0);
	}
	
	static FuncTemplate rule(CompanionCondition.Rule rule, Stat stat, double multiplier)
	{
		return new FuncTemplate(null, new CompanionCondition(rule), "Mul", 0x30, stat, multiplier);
	}

	// ------------------------------------------------------------------
	// Conditional stat rules.
	// ------------------------------------------------------------------

	/**
	 * Bristling Temper: enemies within reach, counted at most every {@link #COUNT_CACHE_MS} (a known-list radius query of this companion only).
	 */
	static int enemiesNear(Creature companion, double radius)
	{
		if (!(companion instanceof Summon summon))
		{
			return 0;
		}

		final long now = System.currentTimeMillis();
		final int cached = cachedCount(companion, now);
		if (cached >= 0)
		{
			return cached;
		}

		int count = 0;
		for (Creature creature : World.getInstance().getVisibleObjectsInRange(summon, Creature.class, (int) radius))
		{
			if (CompanionTargets.isEnemy(summon, creature))
			{
				count++;
			}
		}
		return storeCount(companion, now, count);
	}

	/**
	 * Tribal Muster: party members (the owner counts) within reach, counted at most every {@link #COUNT_CACHE_MS}.
	 */
	static int partyNear(Creature companion, double radius)
	{
		if (!(companion instanceof Summon summon) || summon.getOwner() == null)
		{
			return 0;
		}

		final long now = System.currentTimeMillis();
		final int cached = cachedCount(companion, now);
		if (cached >= 0)
		{
			return cached;
		}

		final Player owner = summon.getOwner();
		final Party party = owner.getParty();
		if (party == null)
		{
			return storeCount(companion, now, summon.isInsideRadius3D(owner, (int) radius) ? 1 : 0);
		}

		int count = 0;
		for (Player member : party.getMembers())
		{
			if (!member.isDead() && member.isSpawned() && summon.isInsideRadius3D(member, (int) radius))
			{
				count++;
			}
		}
		return storeCount(companion, now, count);
	}

	/**
	 * @return The count cached for this companion within {@link #COUNT_CACHE_MS}, or -1 (the stat rules ask this on every calculation, so a hit
	 *         allocates nothing but the id's boxing).
	 */
	private static int cachedCount(Creature companion, long now)
	{
		final long[] cached = COUNTS.get(companion.getObjectId());
		return (cached != null && now - cached[0] < COUNT_CACHE_MS) ? (int) cached[1] : -1;
	}

	private static int storeCount(Creature companion, long now, int count)
	{
		COUNTS.put(companion.getObjectId(), new long[]
		{
			now,
			count
		});
		return count;
	}

	/**
	 * Shared Quarry: the wolf and its owner attack the same enemy.
	 */
	static boolean sharesQuarry(Creature companion)
	{
		if (!(companion instanceof Summon summon) || summon.getOwner() == null)
		{
			return false;
		}

		final Player owner = summon.getOwner();
		final boolean fighting = owner.isAttackingNow() || owner.isCastingNow() || AttackStanceTaskManager.getInstance().hasAttackStanceTask(owner);
		return CompanionRules.sharedQuarry(companion.getTarget(), owner.getTarget(), companion, owner, fighting);
	}

	/**
	 * Keen-Eyed Diver: the creature the pterosaur attacks is casting.
	 */
	static boolean keenEyedDiver(Creature companion, Creature target)
	{
		return target != null && target != companion && target.isCastingNow();
	}

	/**
	 * Ambush Instinct: the creature the raptor attacks is busy with someone else.
	 */
	static boolean ambushInstinct(Creature companion, Creature target)
	{
		return target != null && target != companion && target.getTarget() != companion;
	}

	/**
	 * Blood Scent: the creature the shark attacks bleeds, whatever caused it.
	 */
	static boolean bloodScent(Creature companion, Creature target)
	{
		return target != null && target != companion && CompanionEffects.isBleeding(target);
	}

	/**
	 * Horn Sweep: how many enemies the buffalo's last sweep hit.
	 */
	static int sweptCount(Creature companion)
	{
		final Integer count = SWEPT.get(companion.getObjectId());
		return (count == null) ? 0 : count;
	}

	static void setSwept(Creature companion, int count)
	{
		SWEPT.put(companion.getObjectId(), count);
	}

	/**
	 * Mark the Quarry: the attack target carries the mark of this raptor (the raptor attacks), or of the raptor of this owner (the owner attacks).
	 */
	static boolean isMarkedFor(Creature attacker, Creature target)
	{
		if (target == null)
		{
			return false;
		}

		final BuffInfo mark = CompanionEffects.effectFrom(target, KitsBeasts.MARK_THE_QUARRY, null);
		if (mark == null)
		{
			return false;
		}

		final Creature raptor = mark.getEffector();
		return raptor == attacker || (raptor instanceof Summon summon && summon.getOwner() == attacker);
	}

	/**
	 * Windcaller: a swamp mystic's ordinary attack reaches {@code cmpRange} unless it is silenced. The companion's status asks this for its attack
	 * range (the core's {@code CapturedBeast}).
	 * @param companion : The companion.
	 * @param base : Its ordinary attack range.
	 * @return The attack range.
	 */
	public static int attackRange(Summon companion, int base)
	{
		final boolean mystic = CompanionKit.is(companion, CompanionKit.SWAMP_MYSTIC);
		return CompanionRules.windcallerRange(mystic, mystic && companion.isMuted(), base, CompanionTuning.of(CompanionKit.passive(CompanionKit.SWAMP_MYSTIC)).getInt("cmpRange", 400));
	}

	// ------------------------------------------------------------------
	// Gated combat hooks.
	// ------------------------------------------------------------------

	/**
	 * Underfoot: area attacks deal half damage to an elpy.
	 */
	static void underfoot(DamageEvent event)
	{
		if (!event.isPrimaryHit() || event.skill() == null || !CompanionKit.is(event.target(), CompanionKit.ELPY))
		{
			return;
		}

		if (isAreaSkill(event.skill()))
		{
			event.scale(CompanionTuning.of(CompanionKit.passive(CompanionKit.ELPY)).getDouble("cmpAreaTaken", 0.5));
		}
	}

	/**
	 * @param skill : A skill.
	 * @return True for an area skill (the retail area targets, a companion area ability).
	 */
	static boolean isAreaSkill(Skill skill)
	{
		if (skill.isAOE())
		{
			return true;
		}

		return CompanionKit.isActive(skill.getId()) && CompanionTargets.shape(CompanionTuning.of(skill.getId())).isArea();
	}

	/**
	 * Stalker's Patience: a prowler's first hit on a creature it has not struck yet deals more.
	 */
	static void stalkersPatience(DamageEvent event)
	{
		if (!event.isPrimaryHit() || event.isLanded() || !CompanionKit.is(event.attacker(), CompanionKit.PROWLER) || event.target() == event.attacker())
		{
			return;
		}

		if (firstStrike(event.attacker(), event.target()))
		{
			event.scale(CompanionTuning.of(CompanionKit.passive(CompanionKit.PROWLER)).getDouble("cmpBonus", 1.30));
		}
	}

	/**
	 * @param prowler : A prowler.
	 * @param target : What it strikes.
	 * @return True the first time it strikes that creature (remembered for its last {@link #PATIENCE_MEMORY} targets while it is out).
	 */
	static boolean firstStrike(Creature prowler, Creature target)
	{
		final Set<Integer> struck = STRUCK.computeIfAbsent(prowler.getObjectId(), id -> ConcurrentHashMap.newKeySet());
		if (!struck.add(target.getObjectId()))
		{
			return false;
		}

		if (struck.size() > PATIENCE_MEMORY)
		{
			struck.clear();
		}

		struck.add(target.getObjectId());
		return true;
	}

	/**
	 * Venomous Locks: a gorgon's ordinary melee hits sometimes poison.
	 */
	static void venomousLocks(DamageEvent hit)
	{
		final Creature gorgon = hit.attacker();
		if (hit.kind() != CombatHooks.DamageKind.MELEE || !CompanionKit.is(gorgon, CompanionKit.GORGON))
		{
			return;
		}

		final StatSet t = CompanionTuning.of(CompanionKit.passive(CompanionKit.GORGON));
		if (Rnd.get(100) >= t.getInt("cmpChance", 10))
		{
			return;
		}

		final Creature target = hit.target();
		final double perTick = hit.amount() * t.getDouble("cmpPoison", 0.4) / Math.max(1, t.getInt("cmpTicks", 4));
		ThreadPool.execute(() ->
		{
			final Skill locks = SkillData.getInstance().getSkill(CompanionKit.passive(CompanionKit.GORGON), 1);
			if (locks != null && gorgon.isSpawned() && !target.isDead())
			{
				CompanionEffects.apply(gorgon, target, locks, 0, true, 0, perTick);
			}
		});
	}

	/**
	 * Mana Hunger: a serpent's ordinary melee hits burn the target's MP; the serpent keeps part of it (never its owner).
	 */
	static void manaHunger(DamageEvent hit)
	{
		final Creature serpent = hit.attacker();
		if (hit.kind() != CombatHooks.DamageKind.MELEE || !CompanionKit.is(serpent, CompanionKit.SERPENT))
		{
			return;
		}

		final StatSet t = CompanionTuning.of(CompanionKit.passive(CompanionKit.SERPENT));
		final Creature target = hit.target();
		final double burned = CompanionRules.manaBurn(hit.amount(), target.getCurrentMp(), t.getDouble("cmpBurn", 0.1));
		if (burned <= 0)
		{
			return;
		}

		target.reduceCurrentMp(burned);
		serpent.setCurrentMp(Math.min(serpent.getMaxMp(), serpent.getCurrentMp() + burned * t.getDouble("cmpKeep", 0.5)));
	}

	/**
	 * Slick Skin: slows sometimes slide off a toad (roots are resisted through its root vulnerability in the XML).
	 */
	static void slickSkin(EffectEvent event)
	{
		if (!event.isHarmful() || !CompanionKit.is(event.effected(), CompanionKit.TOAD) || !CompanionEffects.slows(event.template()))
		{
			return;
		}

		if (Rnd.get(100) < CompanionTuning.of(CompanionKit.passive(CompanionKit.TOAD)).getInt("cmpSlowResist", 40))
		{
			event.block();
		}
	}

	// ------------------------------------------------------------------
	// Ticking passives.
	// ------------------------------------------------------------------

	/**
	 * Restless Spirits: in combat, the grendel moves to the next of four beast spirits every {@code cmpPeriodMs}; out of combat the spirit leaves.
	 */
	static void restlessSpirits(CompanionPresence.Entry entry, long now)
	{
		final Creature grendel = entry.creature;
		final Skill spirits = SkillData.getInstance().getSkill(CompanionKit.passive(CompanionKit.GRENDEL), 1);
		if (spirits == null)
		{
			return;
		}

		final long period = CompanionTuning.of(spirits.getId()).getLong("cmpPeriodMs", 15_000);
		if (AttackStanceTaskManager.getInstance().hasAttackStanceTask(grendel) && !grendel.isDead())
		{
			if (entry.spirit < 0 || entry.spiritEffect == null || CompanionRules.ready(entry.spiritAt, now, period))
			{
				if (entry.spiritEffect instanceof BuffInfo previous && CompanionEffects.isLive(previous))
				{
					CompanionEffects.end(previous);
				}

				entry.spirit = CompanionRules.nextSpirit(entry.spirit);
				entry.spiritAt = now;
				entry.spiritEffect = CompanionEffects.apply(grendel, grendel, spirits, entry.spirit, false, period + CompanionPresence.SWEEP_MS, 0);
			}
		}
		else if (entry.spiritEffect instanceof BuffInfo effect)
		{
			if (CompanionEffects.isLive(effect))
			{
				CompanionEffects.end(effect);
			}

			entry.spiritEffect = null;
		}
	}
}
