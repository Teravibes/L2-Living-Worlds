package org.l2jmobius.gameserver.fermata.companion.abilities;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.model.item.type.WeaponType;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.fermata.companion.wire.FlyToLocation.FlyType;
import org.l2jmobius.gameserver.model.actor.Attackable;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.network.serverpackets.MagicSkillLaunched;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.AbnormalType;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.fermata.companion.hooks.CombatHooks;
import org.l2jmobius.gameserver.fermata.companion.hooks.CombatHooks.DamageListener;
import org.l2jmobius.gameserver.fermata.companion.hooks.CombatHooks.EvadeListener;
import org.l2jmobius.gameserver.fermata.companion.hooks.CombatHooks.Handle;
import org.l2jmobius.gameserver.fermata.companion.hooks.CombatHooks.HitListener;
import org.l2jmobius.gameserver.fermata.companion.effects.CompanionTick;

/**
 * The BEAST family kits (families 11-32). Every number is read from the skill's {@code cmp*} keys in
 * {@code 09300-09408.xml}. The reactions that need a combat hook (Granite Vigil, Sentinel's Reprisal, Bloated Toxins, Feeding Frenzy, Marsh
 * Feint) are built by small factories that take their checks as arguments.
 */
final class KitsBeasts
{
	static final int SCORCHING_BREATH = 9343;
	static final int SEARING_BITE = 9344;
	static final int LEECHING_BITE = 9346;
	static final int CAVE_SCREECH = 9347;
	static final int LOCKING_JAWS = 9349;
	static final int THRASHING_JAWS = 9350;
	static final int MIGHT_OF_THE_SWAMP_TRIBE = 9352;
	static final int HIDE_SPLITTER = 9353;
	static final int GRANITE_VIGIL = 9355;
	static final int SENTINELS_REPRISAL = 9356;
	static final int STONE_GAZE = 9358;
	static final int BINDING_COILS = 9359;
	static final int MENDING_PLUMES = 9361;
	static final int CLEANSING_GUST = 9362;
	static final int DOME_CHARGE = 9364;
	static final int RINGING_HEADBUTT = 9365;
	static final int SEARCHING_LIGHT = 9367;
	static final int DAZZLING_FLARE = 9368;
	static final int STALKERS_RUSH = 9370;
	static final int SAVAGE_MAUL = 9371;
	static final int STOOPING_DIVE = 9373;
	static final int BUFFETING_WINGS = 9374;
	static final int SICKLE_CLAW = 9376;
	static final int MARK_THE_QUARRY = 9377;
	static final int GRIT_KICK = 9379;
	static final int DECOY_CHASE = 9380;
	static final int SERPENTS_HUSH = 9382;
	static final int SPELL_UNWEAVING = 9383;
	static final int FEEDING_FRENZY = 9385;
	static final int TEARING_BITE = 9386;
	static final int TWIN_FANGS = 9388;
	static final int MARSH_FEINT = 9389;
	static final int MARSH_MENDING = 9391;
	static final int SWAMP_MIASMA = 9392;
	static final int LONG_TONGUE = 9394;
	static final int BLOATED_TOXINS = 9395;
	static final int TROLL_BLOOD = 9397;
	static final int CRUSHING_SMASH = 9398;
	static final int PRIMEVAL_ROAR = 9400;
	static final int RENDING_JAWS = 9401;
	static final int DREAD_BELLOW = 9403;
	static final int EXECUTIONERS_BLOW = 9404;
	static final int STEADY_ESCORT = 9406;
	static final int QUELLING_STRIKE = 9407;

	/** Stalker's Rush: the last rush of each prowler, {target object id, when}. */
	private static final Map<Integer, long[]> RUSHES = new ConcurrentHashMap<>();

	private KitsBeasts()
	{
	}

	static void register()
	{
		CompanionPresence.onForget(RUSHES::remove);

		// Basilisks.
		CompanionDispatch.register(SCORCHING_BREATH, l ->
		{
			for (Creature target : l.targets)
			{
				l.spell(target, l.damage());
			}
		});
		CompanionDispatch.register(SEARING_BITE, l ->
		{
			final Creature target = l.main();
			if (target == null)
			{
				return;
			}

			l.hit(target, l.damage());
			if (target.isDead())
			{
				return;
			}

			final int ticks = Math.max(1, CompanionEffects.counter(CompanionEffects.template(l.skill, 0)));
			l.dot(target, 0, 0, CompanionCombat.physicalBase(l.companion, l.skill, target, l.num("cmpBurn", 0.45)) / ticks);
			l.debuff(target, 1);
		});

		// Bats.
		CompanionDispatch.register(LEECHING_BITE, l ->
		{
			final Creature target = l.main();
			if (target == null)
			{
				return;
			}

			final CompanionCombat.Strike bite = l.hit(target, l.damage());
			if (bite.landed())
			{
				CompanionCombat.heal(l.companion, l.companion, CompanionRules.leech(bite.damage(), l.num("cmpLeech", 0.5)), l.skill);
			}
		});
		CompanionDispatch.register(CAVE_SCREECH, KitsBeasts::debuffAll);

		// Crocodiles.
		CompanionDispatch.register(LOCKING_JAWS, l ->
		{
			final Creature target = l.main();
			if (target == null)
			{
				return;
			}

			l.hit(target, l.damage());
			if (target.isDead())
			{
				return;
			}

			final long ms = (l.controlMs(0, target) > 0) ? l.controlMs(0, target) : CompanionEffects.templateMs(CompanionEffects.template(l.skill, 0));
			if (l.debuff(target, 0) != null)
			{
				l.buff(l.companion, 1, ms, 0);
			}
		});
		CompanionDispatch.register(THRASHING_JAWS, l ->
		{
			final Creature target = l.main();
			if (target == null)
			{
				return;
			}

			final BuffInfo hold = CompanionEffects.effectFrom(target, LOCKING_JAWS, l.companion);
			final boolean held = hold != null && !Landing.pvp(target);
			l.hit(target, held ? l.damage() : l.num("cmpDamageFree", 0.9));
			release(hold);
			release(CompanionEffects.effectFrom(l.companion, LOCKING_JAWS, l.companion));
		});

		// Crokians.
		CompanionDispatch.register(MIGHT_OF_THE_SWAMP_TRIBE, l ->
		{
			for (Creature ally : l.targets)
			{
				l.buff(ally, 0);
			}
		});
		CompanionDispatch.register(HIDE_SPLITTER, l -> KitsAnimals.strikeThenDebuff(l, l.damage()));

		// Gargoyles.
		CompanionDispatch.register(GRANITE_VIGIL, KitsBeasts::graniteVigil);
		CompanionDispatch.register(SENTINELS_REPRISAL, KitsBeasts::sentinelsReprisal);

		// Gorgons.
		CompanionDispatch.register(STONE_GAZE, l ->
		{
			final Creature target = l.main();
			if (target == null)
			{
				return;
			}

			final long[] ms =
			{
				l.ms("cmpMs", 5000),
				l.ms("cmpPoisonedMs", 7000),
				l.ms("cmpPvpMs", 2500),
				l.ms("cmpPvpPoisonedMs", 3500)
			};
			l.debuff(target, 0, CompanionRules.gazeMs(CompanionEffects.isPoisoned(target), Landing.pvp(target), ms));
		});
		CompanionDispatch.register(BINDING_COILS, KitsBeasts::debuffAll);

		// Harpies.
		CompanionDispatch.register(MENDING_PLUMES, l ->
		{
			final Creature owner = l.main();
			if (owner == null)
			{
				return;
			}

			final int ticks = Math.max(1, CompanionEffects.counter(CompanionEffects.template(l.skill, 0)));
			l.buff(owner, 0, 0, owner.getMaxHp() * l.num("cmpHealShare", 0.10) / ticks);
		});
		CompanionDispatch.register(CLEANSING_GUST, l ->
		{
			final Creature owner = l.main();
			if (owner != null)
			{
				cleanse(owner);
			}
		});

		// Headbutters.
		CompanionDispatch.register(DOME_CHARGE, l ->
		{
			final Creature target = l.main();
			if (target == null || !KitsAnimals.rush(l.companion, target, l.num("cmpDash", 550)))
			{
				return;
			}

			l.hit(target, l.damage());
			if (!target.isDead())
			{
				l.debuff(target, 0);
			}
		});
		CompanionDispatch.register(RINGING_HEADBUTT, l -> KitsAnimals.strikeThenDebuff(l, l.damage()));

		// Light Bringer.
		CompanionDispatch.register(SEARCHING_LIGHT, KitsBeasts::debuffAll);
		CompanionDispatch.register(DAZZLING_FLARE, KitsBeasts::debuffAll);

		// Prowlers.
		CompanionDispatch.register(STALKERS_RUSH, l ->
		{
			final Creature target = l.main();
			if (target == null)
			{
				return;
			}

			final double start = l.companion.calculateDistance2D(target);
			if (!KitsAnimals.rush(l.companion, target, l.num("cmpDash", 650)))
			{
				return;
			}

			final double crit = CompanionRules.rushCriticalChance(start, l.num("cmpCritDistance", 300), Landing.pvp(target), l.num("cmpPvpCritChance", 0.5));
			l.hit(target, l.damage(), crit);
			RUSHES.put(l.companion.getObjectId(), new long[]
			{
				target.getObjectId(),
				System.currentTimeMillis()
			});
		});
		CompanionDispatch.register(SAVAGE_MAUL, l ->
		{
			final Creature target = l.main();
			if (target == null)
			{
				return;
			}

			final long[] rush = RUSHES.remove(l.companion.getObjectId());
			final double followUp = (rush == null) ? 1 : CompanionRules.followUpMultiplier((int) rush[0], rush[1], target.getObjectId(), System.currentTimeMillis(), l.ms("cmpWindowMs", 5000), l.num("cmpFollowUp", 0.6));
			l.hit(target, l.damage() * followUp);
		});

		// Pterosaur.
		CompanionDispatch.register(STOOPING_DIVE, l ->
		{
			final Creature target = l.main();
			if (target == null || !KitsAnimals.rush(l.companion, target, l.num("cmpDash", 650)))
			{
				return;
			}

			final boolean casting = target.isCastingNow();
			l.hit(target, l.damage());
			if (!casting || target.isDead())
			{
				return;
			}

			// Monsters are always interrupted; a player's interrupt rolls the template's land rate.
			if (!Landing.pvp(target) || l.debuff(target, 0) != null)
			{
				target.abortCast();
			}
		});
		CompanionDispatch.register(BUFFETING_WINGS, l ->
		{
			for (Creature target : l.targets)
			{
				l.hit(target, l.damage());
				if (target.isDead() || !CompanionMoves.isMovable(target))
				{
					continue;
				}

				if (Landing.pvp(target) && l.debuff(target, 0) == null)
				{
					continue;
				}

				final Location to = CompanionMoves.push(CompanionMoves.safety(), CompanionMoves.position(target), CompanionMoves.position(l.companion), l.num("cmpPush", 100));
				CompanionMoves.move(target, to, FlyType.THROW_HORIZONTAL);
			}
		});

		// Raptors.
		CompanionDispatch.register(SICKLE_CLAW, l ->
		{
			final Creature target = l.main();
			if (target == null)
			{
				return;
			}

			final double chance;
			if (Landing.pvp(target))
			{
				chance = ordinaryCritChance(l.companion, target);
			}
			else
			{
				final boolean behind = l.companion.isBehind(target);
				final boolean side = !behind && !l.companion.isInFrontOf(target);
				chance = CompanionRules.flankCriticalChance(l.num("cmpCrit", 0.25), side, behind, l.num("cmpSideCrit", 0.15), l.num("cmpBehindCrit", 0.30));
			}
			l.hit(target, l.damage(), chance);
		});
		CompanionDispatch.register(MARK_THE_QUARRY, l ->
		{
			final Creature target = l.main();
			if (target == null)
			{
				return;
			}

			final BuffInfo mark = l.debuff(target, 0);
			if (mark == null)
			{
				return;
			}

			final long ms = (l.controlMs(0, target) > 0) ? l.controlMs(0, target) : CompanionEffects.templateMs(CompanionEffects.template(l.skill, 0));
			l.buff(l.companion, 1, ms, 0);
			if (l.owner != null)
			{
				l.buff(l.owner, 1, ms, 0);
			}
		});

		// Runners.
		CompanionDispatch.register(GRIT_KICK, l ->
		{
			final Creature target = l.main();
			if (target == null)
			{
				return;
			}

			l.hit(target, l.damage());
			if (!target.isDead())
			{
				l.debuff(target, 0);
			}

			l.buff(l.companion, 1);
		});
		CompanionDispatch.register(DECOY_CHASE, KitsBeasts::decoyChase);

		// Serpents.
		CompanionDispatch.register(SERPENTS_HUSH, KitsBeasts::debuffAll);
		CompanionDispatch.register(SPELL_UNWEAVING, l ->
		{
			final Creature target = l.main();
			if (target != null)
			{
				unweave(l.companion, target, Landing.pvp(target) ? (int) l.num("cmpPvpMax", 1) : (int) l.num("cmpMax", 2), l.num("cmpPower", 60), l.skill);
			}
		});

		// Shark.
		CompanionDispatch.register(FEEDING_FRENZY, KitsBeasts::feedingFrenzy);
		CompanionDispatch.register(TEARING_BITE, l ->
		{
			final Creature target = l.main();
			if (target == null)
			{
				return;
			}

			l.hit(target, l.damage());
			if (target.isDead())
			{
				return;
			}

			final int ticks = Math.max(1, CompanionEffects.counter(CompanionEffects.template(l.skill, 0)));
			l.dot(target, 0, 0, CompanionCombat.physicalBase(l.companion, l.skill, target, l.num("cmpBleed", 0.8)) / ticks);
		});

		// Swamp blades.
		CompanionDispatch.register(TWIN_FANGS, l ->
		{
			final Creature target = l.main();
			if (target == null)
			{
				return;
			}

			final Summon blade = l.companion;
			l.hit(target, l.damage(), ordinaryCritChance(blade, target));
			ThreadPool.schedule(() ->
			{
				if (!blade.isDead() && blade.isSpawned() && !target.isDead() && KitsAnimals.inReach(blade, target))
				{
					l.hit(target, l.damage(), ordinaryCritChance(blade, target));
				}
			}, l.ms("cmpGapMs", 300));
		});
		CompanionDispatch.register(MARSH_FEINT, KitsBeasts::marshFeint);

		// Swamp mystics.
		CompanionDispatch.register(MARSH_MENDING, l ->
		{
			final Creature ally = l.main();
			if (ally == null)
			{
				return;
			}

			final double amount = CompanionRules.smallHealPower(l.companion.getLevel()) + Math.sqrt(l.companion.getMAtk(ally, l.skill));
			CompanionCombat.heal(l.companion, ally, amount, l.skill);
			l.buff(ally, 0);
		});
		CompanionDispatch.register(SWAMP_MIASMA, l ->
		{
			final int ticks = Math.max(1, CompanionEffects.counter(CompanionEffects.template(l.skill, 0)));
			for (Creature target : l.targets)
			{
				l.dot(target, 0, 0, CompanionCombat.magicBase(l.companion, l.skill, target, l.num("cmpPoison", 0.6)) / ticks);
				l.debuff(target, 1);
			}
		});

		// Toads.
		CompanionDispatch.register(LONG_TONGUE, KitsBeasts::longTongue);
		CompanionDispatch.register(BLOATED_TOXINS, KitsBeasts::bloatedToxins);

		// Trolls and formors.
		CompanionDispatch.register(TROLL_BLOOD, l ->
		{
			final int ticks = Math.max(1, CompanionEffects.counter(CompanionEffects.template(l.skill, 0)));
			l.buff(l.companion, 0, 0, l.companion.getMaxHp() * l.num("cmpHealShare", 0.30) / ticks);
		});
		CompanionDispatch.register(CRUSHING_SMASH, l -> KitsAnimals.strikeThenDebuff(l, l.damage()));

		// Tyrannosaurus.
		CompanionDispatch.register(PRIMEVAL_ROAR, KitsBeasts::debuffAll);
		CompanionDispatch.register(RENDING_JAWS, l ->
		{
			final Creature main = l.main();
			for (Creature target : l.targets)
			{
				l.hit(target, (target == main) ? l.damage() : l.num("cmpDamageOthers", 0.7));
			}
		});

		// Tyrants and minotaur.
		CompanionDispatch.register(DREAD_BELLOW, KitsBeasts::debuffAll);
		CompanionDispatch.register(EXECUTIONERS_BLOW, l ->
		{
			final Creature target = l.main();
			if (target == null)
			{
				return;
			}

			final double execute = CompanionRules.executionerMultiplier((target.getCurrentHp() / target.getMaxHp()), l.num("cmpThreshold", 0.3), Landing.pvp(target), l.num("cmpBonus", 1.0), l.num("cmpPvpBonus", 0.5));
			l.hit(target, l.damage() * execute);
		});

		// Wild striders.
		CompanionDispatch.register(STEADY_ESCORT, KitsBeasts::steadyEscort);
		CompanionDispatch.register(QUELLING_STRIKE, l -> KitsAnimals.strikeThenDebuff(l, l.damage()));
	}

	// ------------------------------------------------------------------
	// Shared pieces.
	// ------------------------------------------------------------------

	/**
	 * The ability's first effect on every creature of its footprint (a pure control or debuff ability).
	 */
	static void debuffAll(Landing l)
	{
		for (Creature target : l.targets)
		{
			l.debuff(target, 0);
		}
	}

	private static void release(BuffInfo effect)
	{
		if (effect != null && CompanionEffects.isLive(effect))
		{
			CompanionEffects.end(effect);
		}
	}

	/**
	 * @param companion : The companion.
	 * @param target : Its target.
	 * @return The companion's ordinary critical chance against the target (0-1).
	 */
	static double ordinaryCritChance(Creature companion, Creature target)
	{
		return Math.max(0.001, companion.getCriticalHit(target, null) / 1000.0);
	}

	/**
	 * Cleansing Gust: end one poison, bleed or slow on the owner; never a stun, root, sleep or fear.
	 * @param owner : The owner.
	 * @return The effect removed, or null.
	 */
	static BuffInfo cleanse(Creature owner)
	{
		for (BuffInfo effect : owner.getEffectList().getEffects())
		{
			if (!CompanionEffects.isLive(effect) || !isCleansable(effect))
			{
				continue;
			}

			CompanionEffects.end(effect);
			return effect;
		}
		return null;
	}

	/**
	 * @param effect : An effect.
	 * @return True for a hostile poison, bleed or slow that is not a stun, root, sleep or fear.
	 */
	/**
	 * @return The type of the effect's first handler (Mobius types a handler, not a template).
	 */
	private static EffectType effectTypeOf(BuffInfo effect)
	{
		return effect.getEffects().isEmpty() ? EffectType.NONE : effect.getEffects().get(0).getEffectType();
	}
	
	static boolean isCleansable(BuffInfo effect)
	{
		switch (effectTypeOf(effect))
		{
			case STUN, ROOT, SLEEP, FEAR, PARALYZE:
				return false;

			default:
				break;
		}

		if (CompanionEffects.isBleed(effect) || CompanionEffects.isPoison(effect))
		{
			return true;
		}

		final Skill source = effect.getSkill();
		return CompanionEffects.slows(source) && (source.hasEffectType(EffectType.DEBUFF) || source.isDebuff() || source.hasNegativeEffect());
	}

	/**
	 * Spell Unweaving: strip casting-speed and M.Atk buffs with the Mage Bane rules.
	 * @return How many buffs were stripped.
	 */
	static int unweave(Creature companion, Creature target, int max, double power, Skill skill)
	{
		final List<BuffInfo> effects = new ArrayList<>(target.getEffectList().getEffects());
		Collections.shuffle(effects);
		// Mobius keeps cancel resistance in CANCEL_VULN (additive percent).
		final double vulnerability = 1 + (target.calcStat(Stat.CANCEL_VULN, 0, companion, skill) / 100.);
		int considered = 0;
		int stripped = 0;
		for (BuffInfo effect : effects)
		{
			if (considered >= max)
			{
				break;
			}

			if (!isUnweavable(effect))
			{
				continue;
			}

			considered++;
			if (Rnd.get(100) < CompanionRules.unweaveChance(companion.getLevel(), target.getLevel(), power, effect.getAbnormalTime(), vulnerability))
			{
				CompanionEffects.end(effect);
				stripped++;
			}
		}
		return stripped;
	}

	/**
	 * @param effect : An effect.
	 * @return True for a buff Mage Bane may strip: casting speed or M.Atk.
	 */
	static boolean isUnweavable(BuffInfo effect)
	{
		if (effect.getSkill().isToggle() || effect.getSkill().isDebuff() || !effect.getSkill().canBeDispeled())
		{
			return false;
		}

		// FERMATA-ADAPT: the "casting_time_down" and "ma_up" stack types; check these are the abnormal types of this pack's casting speed and M.Atk buffs.
		final AbnormalType stack = effect.getSkill().getAbnormalType();
		return (stack == AbnormalType.CASTING_TIME_DOWN) || (stack == AbnormalType.MA_UP);
	}

	// ------------------------------------------------------------------
	// Gargoyles.
	// ------------------------------------------------------------------

	/**
	 * Granite Vigil: beside its owner the gargoyle turns to stone (rooted, no attacks, defences doubled) and takes a share of the damage its owner
	 * takes while the owner stays within reach; it ends early if the gargoyle falls.
	 */
	private static void graniteVigil(Landing l)
	{
		final Summon gargoyle = l.companion;
		final Player owner = l.owner;
		final BuffInfo stone = l.buff(gargoyle, 0);
		if (stone == null || owner == null)
		{
			return;
		}

		gargoyle.abortAttack();
		gargoyle.stopMove(null);
		gargoyle.getAI().setIntention(Intention.IDLE);

		final BooleanSupplier active = () -> CompanionEffects.isLive(stone) && !gargoyle.isDead() && gargoyle.isSpawned();
		// Scoped: the share hears only the owner's damage, the stillness rule only the gargoyle's targeting.
		final Handle share = CombatHooks.addScopedDamageListener(vigil(gargoyle, owner, active, l.num("cmpRange", 600), l.num("cmpShare", 0.3)));
		final Handle still = CombatHooks.addScopedTargetRule((who, target) -> who != gargoyle || !active.getAsBoolean());
		CompanionTimed.watch(gargoyle, CompanionEffects.templateMs(CompanionEffects.template(l.skill, 0)), active, null, share, still, CombatHooks.addInterest(owner), CombatHooks.addInterest(gargoyle));
	}

	/**
	 * The vigil's damage listener: a share of every damage the owner takes moves to the gargoyle while it is active and within range.
	 */
	static DamageListener vigil(Creature gargoyle, Creature owner, BooleanSupplier active, double range, double share)
	{
		return event ->
		{
			if (event.target() != owner || event.isRedirected() || event.amount() <= 0 || !active.getAsBoolean())
			{
				return;
			}

			if (gargoyle.calculateDistance2D(owner) <= range)
			{
				event.redirect(gargoyle, event.amount() * share);
			}
		};
	}

	/**
	 * Sentinel's Reprisal: while it lasts, an enemy that strikes the owner in melee takes a stone shard from the gargoyle, at most once every
	 * {@code cmpGapMs}, within {@code cmpRange}. Works while the gargoyle stands in Granite Vigil.
	 */
	private static void sentinelsReprisal(Landing l)
	{
		final Summon gargoyle = l.companion;
		final Player owner = l.owner;
		final BuffInfo watch = l.buff(gargoyle, 0);
		if (watch == null || owner == null)
		{
			return;
		}

		final Skill skill = l.skill;
		final double shard = l.num("cmpDamage", 0.6);
		final BooleanSupplier active = () -> CompanionEffects.isLive(watch) && !gargoyle.isDead() && gargoyle.isSpawned();
		final Handle handle = CombatHooks.addScopedMeleeHitReceivedListener(reprisal(gargoyle, owner, active, l.num("cmpRange", 400), l.ms("cmpGapMs", 2000), System::currentTimeMillis, attacker -> ThreadPool.execute(() ->
		{
			if (!active.getAsBoolean() || attacker.isDead())
			{
				return;
			}

			gargoyle.broadcastPacket(new MagicSkillLaunched(gargoyle, skill.getDisplayId(), skill.getDisplayLevel(), attacker));
			CompanionCombat.physical(gargoyle, skill, attacker, shard, 0);
			CompanionCombat.engage(gargoyle, attacker);
		})));
		// Scoped: the reprisal hears only the hits its owner receives.
		CompanionTimed.watch(gargoyle, CompanionEffects.templateMs(CompanionEffects.template(skill, 0)), active, null, handle, CombatHooks.addInterest(owner));
	}

	/**
	 * The reprisal's hit listener.
	 * @param shard : Throws the shard (scheduled outside the hit).
	 */
	static HitListener reprisal(Creature gargoyle, Creature owner, BooleanSupplier active, double range, long gapMs, LongSupplier clock, Consumer<Creature> shard)
	{
		final long[] last =
		{
			Long.MIN_VALUE / 2
		};
		return hit ->
		{
			final Creature attacker = hit.attacker();
			if (hit.target() != owner || attacker == null || attacker == gargoyle || !active.getAsBoolean() || gargoyle.calculateDistance2D(attacker) > range)
			{
				return;
			}

			synchronized (last)
			{
				final long now = clock.getAsLong();
				if (!CompanionRules.ready(last[0], now, gapMs))
				{
					return;
				}

				last[0] = now;
			}
			shard.accept(attacker);
		};
	}

	// ------------------------------------------------------------------
	// Runners.
	// ------------------------------------------------------------------

	/**
	 * Decoy Chase: the runner sprints and up to three monsters fighting its owner or party chase it; when it ends they lose interest and go home.
	 */
	private static void decoyChase(Landing l)
	{
		final Summon runner = l.companion;
		final long ms = l.ms("cmpChaseMs", 6000);
		l.buff(runner, 0);

		final List<Creature> lured = new ArrayList<>();
		for (Creature monster : l.targets)
		{
			if (CompanionTaunt.bind(monster, runner, ms, l.num("cmpHate", 5000)))
			{
				l.buff(monster, 1);
				lured.add(monster);
			}
		}

		if (lured.isEmpty())
		{
			return;
		}

		ThreadPool.schedule(() ->
		{
			for (Creature monster : lured)
			{
				CompanionTaunt.release(monster, runner);
				if (monster instanceof Attackable attackable && !attackable.isDead())
				{
					loseInterest(attackable);
				}
			}
		}, ms);
	}

	/**
	 * A lured monster forgets the chase and returns to its post.
	 * @param monster : The monster.
	 */
	static void loseInterest(Attackable monster)
	{
		monster.clearAggroList();
		monster.getAI().setIntention(Intention.ACTIVE);
		monster.abortAttack();
		monster.abortCast();
		monster.stopMove(null);
		monster.returnHome();
	}

	// ------------------------------------------------------------------
	// Shark.
	// ------------------------------------------------------------------

	/**
	 * Feeding Frenzy: attack speed up, and each bite refreshes the shark's Tearing Bite bleed on what it bites.
	 */
	private static void feedingFrenzy(Landing l)
	{
		final Summon shark = l.companion;
		final BuffInfo frenzy = l.buff(shark, 0);
		if (frenzy == null)
		{
			return;
		}

		final BooleanSupplier active = () -> CompanionEffects.isLive(frenzy) && !shark.isDead();
		// Scoped: the frenzy hears only the shark's own bites.
		final Handle handle = CombatHooks.addScopedHitListener(frenzy(shark, active, KitsBeasts::refreshBleed));
		CompanionTimed.watch(shark, CompanionEffects.templateMs(CompanionEffects.template(l.skill, 0)), active, null, handle, CombatHooks.addInterest(shark));
	}

	/**
	 * The frenzy's hit listener: each melee bite of the shark refreshes its bleed on the bitten creature.
	 */
	static HitListener frenzy(Creature shark, BooleanSupplier active, java.util.function.BiConsumer<Creature, Creature> refresh)
	{
		return hit ->
		{
			if (hit.attacker() != shark || hit.kind() != CombatHooks.DamageKind.MELEE || !active.getAsBoolean())
			{
				return;
			}

			refresh.accept(shark, hit.target());
		};
	}

	/**
	 * @param shark : The shark.
	 * @param target : What it bit.
	 * @return True if a Tearing Bite bleed of this shark was refreshed to its full count.
	 */
	static boolean refreshBleed(Creature shark, Creature target)
	{
		final BuffInfo bleed = CompanionEffects.effectFrom(target, TEARING_BITE, shark);
		final CompanionTick.State tick = CompanionTick.of(bleed);
		if (tick == null)
		{
			return false;
		}

		tick.setCount(CompanionEffects.counter(tick.getCarrier()));
		return true;
	}

	// ------------------------------------------------------------------
	// Swamp blades.
	// ------------------------------------------------------------------

	/**
	 * Marsh Feint: evasion up, and each evaded melee attack draws a counter-cut, at most one per {@code cmpGapMs}.
	 */
	private static void marshFeint(Landing l)
	{
		final Summon blade = l.companion;
		final BuffInfo feint = l.buff(blade, 0);
		if (feint == null)
		{
			return;
		}

		final Skill skill = l.skill;
		final double cut = l.num("cmpCounter", 0.5);
		final BooleanSupplier active = () -> CompanionEffects.isLive(feint) && !blade.isDead() && blade.isSpawned();
		final Handle handle = CombatHooks.addScopedEvadeListener(feint(blade, active, l.ms("cmpGapMs", 1000), System::currentTimeMillis, attacker -> ThreadPool.execute(() ->
		{
			if (!active.getAsBoolean() || attacker.isDead())
			{
				return;
			}

			blade.broadcastPacket(new MagicSkillLaunched(blade, skill.getDisplayId(), skill.getDisplayLevel(), attacker));
			CompanionCombat.physical(blade, skill, attacker, cut, 0);
		})));
		// Scoped: the feint hears only the swings the blade evades.
		CompanionTimed.watch(blade, CompanionEffects.templateMs(CompanionEffects.template(skill, 0)), active, null, handle, CombatHooks.addInterest(blade));
	}

	/**
	 * The feint's evade listener: a melee attack (not a bow shot) the blade evaded draws a counter, rate limited.
	 */
	static EvadeListener feint(Creature blade, BooleanSupplier active, long gapMs, LongSupplier clock, Consumer<Creature> counter)
	{
		final long[] last =
		{
			Long.MIN_VALUE / 2
		};
		return (attacker, target) ->
		{
			if (target != blade || attacker == blade || attacker.getAttackType() == WeaponType.BOW || !active.getAsBoolean())
			{
				return;
			}

			synchronized (last)
			{
				final long now = clock.getAsLong();
				if (!CompanionRules.ready(last[0], now, gapMs))
				{
					return;
				}

				last[0] = now;
			}
			counter.accept(attacker);
		};
	}

	// ------------------------------------------------------------------
	// Toads.
	// ------------------------------------------------------------------

	/**
	 * Long Tongue: drag the target along the ground to the toad (half the way for a player, who also rolls against it), then bite.
	 */
	private static void longTongue(Landing l)
	{
		final Creature target = l.main();
		if (target == null)
		{
			return;
		}

		final boolean pvp = Landing.pvp(target);
		if (CompanionMoves.isMovable(target) && (!pvp || l.debuff(target, 0) != null))
		{
			// The pull stops by the pulled creature's own arrival tolerance, never at the toad's body.
			final double distance = CompanionRules.pullDistance(l.companion.calculateDistance2D(target), KitsAnimals.arrival(target), pvp);
			final Location to = CompanionMoves.pull(CompanionMoves.safety(), CompanionMoves.position(target), CompanionMoves.position(l.companion), distance);
			CompanionMoves.move(target, to, FlyType.THROW_HORIZONTAL);
		}
		l.hit(target, l.damage());
	}

	/**
	 * Bloated Toxins: P.Def up, and each enemy that strikes the toad in melee is poisoned once (at most {@code cmpMaxPoisoned}).
	 */
	private static void bloatedToxins(Landing l)
	{
		final Summon toad = l.companion;
		final BuffInfo bloat = l.buff(toad, 0);
		if (bloat == null)
		{
			return;
		}

		final Skill skill = l.skill;
		final double share = l.num("cmpPoison", 0.3);
		final int ticks = Math.max(1, CompanionEffects.counter(CompanionEffects.template(skill, 1)));
		final BooleanSupplier active = () -> CompanionEffects.isLive(bloat) && !toad.isDead();
		final Handle handle = CombatHooks.addScopedMeleeHitReceivedListener(toxins(toad, active, (int) l.num("cmpMaxPoisoned", 5), attacker -> ThreadPool.execute(() ->
		{
			if (!active.getAsBoolean() || attacker.isDead())
			{
				return;
			}

			if (CompanionEffects.apply(toad, attacker, skill, 1, true, 0, CompanionCombat.physicalBase(toad, skill, attacker, share) / ticks) != null)
			{
				CompanionCombat.engage(toad, attacker);
			}
		})));
		// Scoped: the toxins hear only the hits the toad receives.
		CompanionTimed.watch(toad, CompanionEffects.templateMs(CompanionEffects.template(skill, 0)), active, null, handle, CombatHooks.addInterest(toad));
	}

	/**
	 * The toxins' hit listener: each attacker is poisoned once, up to {@code max} attackers.
	 */
	static HitListener toxins(Creature toad, BooleanSupplier active, int max, Consumer<Creature> poison)
	{
		final Set<Integer> poisoned = ConcurrentHashMap.newKeySet();
		return hit ->
		{
			final Creature attacker = hit.attacker();
			if (hit.target() != toad || attacker == null || attacker == toad || !active.getAsBoolean())
			{
				return;
			}

			synchronized (poisoned)
			{
				if (poisoned.size() >= max || !poisoned.add(attacker.getObjectId()))
				{
					return;
				}
			}
			poison.accept(attacker);
		};
	}

	// ------------------------------------------------------------------
	// Wild striders.
	// ------------------------------------------------------------------

	/**
	 * Steady Escort: the owner resists stun and root and the strider hardens, until it ends or they separate beyond {@code cmpBreakRange}.
	 */
	private static void steadyEscort(Landing l)
	{
		final Summon strider = l.companion;
		final Player owner = l.owner;
		if (owner == null || !KitsAnimals.contains(l.targets, owner))
		{
			return;
		}

		final BuffInfo escort = l.buff(owner, 0);
		final BuffInfo bulk = l.buff(strider, 1);
		final double breakRange = l.num("cmpBreakRange", 600);
		CompanionTimed.watch(strider, CompanionEffects.templateMs(CompanionEffects.template(l.skill, 0)), () -> KitsAnimals.stillTogether(strider, owner, breakRange) && escort != null && CompanionEffects.isLive(escort), () ->
		{
			release(escort);
			release(bulk);
		});
	}
}
