package org.l2jmobius.gameserver.fermata.companion.abilities;

import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.fermata.companion.wire.FlyToLocation.FlyType;
import org.l2jmobius.gameserver.model.actor.Attackable;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.fermata.companion.effects.CompanionTick;

/**
 * The ANIMAL family kits (families 0-10). Every number is read from the skill's {@code cmp*} keys in
 * {@code 09300-09408.xml}; the defaults here only cover a missing key.
 */
final class KitsAnimals
{
	static final int LEAPING_HORNS = 9310;
	static final int GEYSER = 9311;
	static final int FEVER_BITE = 9313;
	static final int SCALDING_SPRAY = 9314;
	static final int CHALLENGING_ROAR = 9316;
	static final int THICK_HIDE = 9317;
	static final int CHURNED_EARTH = 9319;
	static final int MUD_WALLOW = 9320;
	static final int HERD_GUARD = 9322;
	static final int HORN_SWEEP = 9323;
	static final int ALARM_THUMP = 9325;
	static final int WAKE_NUDGE = 9326;
	static final int BURNING_HIDE = 9328;
	static final int GROUND_BREAKER = 9329;
	static final int SLY_FEINT = 9331;
	static final int SLIP_AWAY = 9332;
	static final int MOCKING_CACKLE = 9334;
	static final int PECKING_ORDER = 9335;
	static final int SABER_RAKE = 9337;
	static final int THROAT_CLAMP = 9338;
	static final int DEEP_WOUNDS = 9339;
	static final int RUN_DOWN = 9340;
	static final int HUNTING_HOWL = 9341;

	/** A rush that ends farther than this beyond both bodies' radii did not reach its target and strikes nothing. */
	static final int REACH_SLACK = 60;

	private KitsAnimals()
	{
	}

	static void register()
	{
		// Antelope.
		CompanionDispatch.register(LEAPING_HORNS, KitsAnimals::leapingHorns);
		CompanionDispatch.register(GEYSER, l ->
		{
			for (Creature target : l.targets)
			{
				l.spell(target, l.damage());
			}
		});

		// Bandersnatches.
		CompanionDispatch.register(FEVER_BITE, l -> strikeThenDebuff(l, l.damage()));
		CompanionDispatch.register(SCALDING_SPRAY, l ->
		{
			for (Creature target : l.targets)
			{
				l.spell(target, l.damage());
				l.debuff(target, 0);
			}
		});

		// Bears.
		CompanionDispatch.register(CHALLENGING_ROAR, l ->
		{
			for (Creature monster : l.targets)
			{
				if (CompanionTaunt.bind(monster, l.companion, l.ms("cmpTauntMs", 4000), l.num("cmpHate", 5000)))
				{
					l.buff(monster, 0);
				}
			}
		});
		CompanionDispatch.register(THICK_HIDE, l -> l.buff(l.companion, 0));

		// Boars and hogs.
		CompanionDispatch.register(CHURNED_EARTH, l ->
		{
			for (Creature target : l.targets)
			{
				l.hit(target, l.damage());
				l.debuff(target, 0);
			}
		});
		CompanionDispatch.register(MUD_WALLOW, l ->
		{
			removeDebuffs(l.companion);
			l.buff(l.companion, 0);
		});

		// Buffalo.
		CompanionDispatch.register(HERD_GUARD, KitsAnimals::herdGuard);
		CompanionDispatch.register(HORN_SWEEP, l ->
		{
			int hits = 0;
			for (Creature target : l.targets)
			{
				if (l.hit(target, l.damage()).landed())
				{
					hits++;
				}
			}
			CompanionPassives.setSwept(l.companion, hits);
			if (hits > 0)
			{
				l.buff(l.companion, 0);
			}
		});

		// Elpies.
		CompanionDispatch.register(ALARM_THUMP, l ->
		{
			for (Creature target : l.targets)
			{
				l.buff(target, 0);
			}
		});
		CompanionDispatch.register(WAKE_NUDGE, l ->
		{
			final Creature owner = l.main();
			if (owner == null)
			{
				return;
			}

			wake(owner);
			l.buff(owner, 0);
		});

		// Grendels.
		CompanionDispatch.register(BURNING_HIDE, KitsAnimals::burningHide);
		CompanionDispatch.register(GROUND_BREAKER, l ->
		{
			final Creature main = l.main();
			for (Creature target : l.targets)
			{
				final double base = (target == main) ? l.damage() : l.num("cmpDamageOthers", 0.8);
				final boolean burning = CompanionEffects.effectFrom(target, BURNING_HIDE, null) != null;
				l.hit(target, base * (burning ? l.num("cmpBurningBonus", 1.2) : 1.0));
			}
		});

		// Keltirs and foxes.
		CompanionDispatch.register(SLY_FEINT, KitsAnimals::slyFeint);
		CompanionDispatch.register(SLIP_AWAY, KitsAnimals::slipAway);

		// Kookaburras.
		CompanionDispatch.register(MOCKING_CACKLE, l ->
		{
			for (Creature target : l.targets)
			{
				l.debuff(target, 0);
			}
		});
		CompanionDispatch.register(PECKING_ORDER, l -> strikeThenDebuff(l, l.damage()));

		// Tigers and pantheras.
		CompanionDispatch.register(SABER_RAKE, KitsAnimals::saberRake);
		CompanionDispatch.register(THROAT_CLAMP, KitsAnimals::throatClamp);

		// Wolves and hounds.
		CompanionDispatch.register(RUN_DOWN, l ->
		{
			final Creature target = l.main();
			if (target == null || !rush(l.companion, target, l.num("cmpDash", 650)))
			{
				return;
			}

			l.hit(target, l.damage());
			l.debuff(target, 0);
		});
		CompanionDispatch.register(HUNTING_HOWL, l ->
		{
			for (Creature target : l.targets)
			{
				l.buff(target, 0);
			}
		});
	}

	// ------------------------------------------------------------------
	// Shared pieces.
	// ------------------------------------------------------------------

	/**
	 * One melee strike, then the ability's first effect on the target if it still stands.
	 */
	static void strikeThenDebuff(Landing l, double multiplier)
	{
		final Creature target = l.main();
		if (target == null)
		{
			return;
		}

		l.hit(target, multiplier);
		if (!target.isDead())
		{
			l.debuff(target, 0);
		}
	}

	/**
	 * Rush along the ground to a target (movement safety; the rush stops short of it by the companion's own arrival tolerance).
	 * @param companion : The companion.
	 * @param target : The target.
	 * @param maxDistance : The longest rush.
	 * @return True if the companion ends within striking reach.
	 */
	static boolean rush(Summon companion, Creature target, double maxDistance)
	{
		if (!companion.isMovementDisabled())
		{
			final Location landing = CompanionMoves.dash(CompanionMoves.safety(), CompanionMoves.position(companion), CompanionMoves.position(target), arrival(companion), maxDistance);
			CompanionMoves.move(companion, landing, FlyType.CHARGE);
		}
		return inReach(companion, target);
	}

	/**
	 * @param companion : A companion.
	 * @return How short of its target a rush stops: its own collision radius and a small step (its own arrival tolerance, never the target's body).
	 */
	static double arrival(Creature companion)
	{
		return companion.getTemplate().getCollisionRadius() + 20;
	}

	/**
	 * @param companion : The companion.
	 * @param target : The target.
	 * @return True if the companion is close enough to strike it.
	 */
	static boolean inReach(Creature companion, Creature target)
	{
		return companion.calculateDistance2D(target) <= companion.getTemplate().getCollisionRadius() + target.getTemplate().getCollisionRadius() + REACH_SLACK;
	}

	/**
	 * End every harmful effect on a creature (Mud Wallow).
	 * @param creature : The creature.
	 * @return How many effects ended.
	 */
	static int removeDebuffs(Creature creature)
	{
		int removed = 0;
		for (BuffInfo effect : creature.getEffectList().getEffects())
		{
			final Skill source = effect.getSkill();
			if ((source.isDebuff() || source.hasNegativeEffect()) && source.getAbnormalLevel() != 99 && effect.getEffector() != creature)
			{
				CompanionEffects.end(effect);
				removed++;
			}
		}
		return removed;
	}

	/**
	 * Wake Nudge: Sleep and Fear end on the owner.
	 * @param owner : The owner.
	 */
	static void wake(Creature owner)
	{
		owner.stopEffects(EffectType.SLEEP);
		owner.stopEffects(EffectType.FEAR);
	}

	// ------------------------------------------------------------------
	// Abilities with more to them.
	// ------------------------------------------------------------------

	/**
	 * Leaping Horns: leap in, strike, and bound back beside the owner (unless the owner is too far, then it stays).
	 */
	private static void leapingHorns(Landing l)
	{
		final Creature target = l.main();
		if (target == null || !rush(l.companion, target, l.num("cmpDash", 550)))
		{
			return;
		}

		l.hit(target, l.damage());

		final Summon antelope = l.companion;
		final Player owner = l.owner;
		final double returnRange = l.num("cmpReturnRange", 900);
		final double offset = l.num("cmpReturnOffset", 60);
		ThreadPool.schedule(() ->
		{
			if (owner == null || !antelope.isSpawned() || antelope.isDead() || antelope.isMovementDisabled() || !CompanionTargets.isPresent(owner))
			{
				return;
			}

			if (antelope.calculateDistance2D(owner) > returnRange)
			{
				return;
			}

			final Location back = CompanionMoves.besideOwner(CompanionMoves.safety(), CompanionMoves.position(antelope), CompanionMoves.position(owner), offset);
			CompanionMoves.move(antelope, back, FlyType.DUMMY);
			antelope.getAI().setIntention(Intention.FOLLOW, owner);
		}, l.ms("cmpReturnDelayMs", 700));
	}

	/**
	 * Herd Guard: owner and buffalo take less damage while they stay together; the guard breaks for both when they separate.
	 */
	private static void herdGuard(Landing l)
	{
		final Summon buffalo = l.companion;
		final Player owner = l.owner;
		final BuffInfo own = l.buff(buffalo, 0);
		final BuffInfo ward = (owner != null && contains(l.targets, owner)) ? l.buff(owner, 0) : null;
		final double breakRange = l.num("cmpBreakRange", 200);
		CompanionTimed.watch(buffalo, CompanionEffects.templateMs(CompanionEffects.template(l.skill, 0)), () -> stillTogether(buffalo, owner, breakRange) && own != null && CompanionEffects.isLive(own), () ->
		{
			if (own != null && CompanionEffects.isLive(own))
			{
				CompanionEffects.end(own);
			}

			if (ward != null && CompanionEffects.isLive(ward))
			{
				CompanionEffects.end(ward);
			}
		});
	}

	/**
	 * @param companion : The companion.
	 * @param owner : Its owner.
	 * @param range : How far apart they may be.
	 * @return True while both are out and within range.
	 */
	static boolean stillTogether(Creature companion, Creature owner, double range)
	{
		return owner != null && CompanionTargets.isPresent(companion) && CompanionTargets.isPresent(owner) && companion.calculateDistance2D(owner) <= range;
	}

	/**
	 * Burning Hide: the grendel's hide pulses fire around it every tick of its own effect.
	 */
	private static void burningHide(Landing l)
	{
		final BuffInfo hide = l.buff(l.companion, 0);
		final CompanionTick.State tick = CompanionTick.of(hide);
		if (tick == null)
		{
			return;
		}

		final Summon grendel = l.companion;
		final Skill skill = l.skill;
		final double reach = l.num("cmpRadius", 150);
		final int cap = CompanionTargets.cap(l.t);
		final double pulse = l.num("cmpPulse", 0.35);
		tick.setTick(effect ->
		{
			if (grendel.isDead() || !grendel.isSpawned())
			{
				return false;
			}

			for (Creature enemy : CompanionTargets.enemiesAround(grendel, reach, cap, false))
			{
				if (CompanionCombat.magic(grendel, skill, enemy, pulse).landed())
				{
					CompanionCombat.engage(grendel, enemy);
					CompanionEffects.apply(grendel, enemy, skill, 1, false, 0, 0);
				}
			}
			return true;
		});
	}

	/**
	 * Sly Feint: a nip, the target drops its target, and a monster moves most of its hate for the owner onto the keltir.
	 */
	private static void slyFeint(Landing l)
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

		l.debuff(target, 0);
		if (target instanceof Attackable monster && l.owner != null)
		{
			shiftHate(monster, l.owner, l.companion, l.num("cmpHateShare", 0.8));
		}
	}

	/**
	 * Move a share of a monster's hate from one creature to another.
	 * @param monster : The monster.
	 * @param from : Whose hate moves.
	 * @param to : Who receives it.
	 * @param share : The share (0.8).
	 * @return The hate moved.
	 */
	static double shiftHate(Attackable monster, Creature from, Creature to, double share)
	{
		final double hate = monster.getHating(from);
		if (hate <= 0)
		{
			return 0;
		}

		final double moved = hate * share;
		monster.addDamageHate(from, 0, (long) -moved);
		monster.addDamageHate(to, 0, (long) moved);
		return moved;
	}

	/**
	 * Slip Away: a visible dart to a safe point, then whoever targets the keltir loses it (monsters drop their hate on it; players roll).
	 */
	private static void slipAway(Landing l)
	{
		final Summon keltir = l.companion;
		if (keltir.isMovementDisabled())
		{
			return;
		}

		final Creature threat = (keltir.getTarget() instanceof Creature selected && selected != keltir) ? selected : null;
		final double awayX = (threat == null) ? Math.cos(Math.toRadians(keltir.getHeading() / 182.044444444)) * -1 : keltir.getX() - threat.getX();
		final double awayY = (threat == null) ? Math.sin(Math.toRadians(keltir.getHeading() / 182.044444444)) * -1 : keltir.getY() - threat.getY();
		final Location landing = CompanionMoves.slip(CompanionMoves.safety(), CompanionMoves.position(keltir), awayX, awayY, l.num("cmpMinDart", 200), l.num("cmpMaxDart", 300));
		if (landing == null)
		{
			return;
		}

		keltir.abortAttack();
		keltir.abortCast();
		keltir.stopMove(null);
		CompanionMoves.move(keltir, landing, FlyType.DUMMY);

		World.getInstance().forEachVisibleObject(keltir, Creature.class, creature ->
		{
			if (creature == keltir || creature.getTarget() != keltir)
			{
				return;
			}

			if (creature instanceof Attackable monster)
			{
				monster.stopHating(keltir);
				loseTarget(monster, keltir);
			}
			else if (creature instanceof Player player && l.debuff(player, 0) != null)
			{
				loseTarget(player, keltir);
			}
		});

		if (l.owner != null)
		{
			keltir.getAI().setIntention(Intention.FOLLOW, l.owner);
		}
	}

	/**
	 * @param creature : A creature aiming at {@code target}.
	 * @param target : The creature to lose.
	 */
	static void loseTarget(Creature creature, Creature target)
	{
		if (creature.getTarget() == target)
		{
			creature.setTarget(null);
		}

		if ((creature.isAttackingNow() && (creature.getTarget() == target)))
		{
			creature.abortAttack();
		}

		if ((creature.isCastingNow() && (creature.getTarget() == target)))
		{
			creature.abortCast();
		}

		if (creature instanceof Attackable monster)
		{
			if (monster.getAI().getAttackTarget() == target)
			{
				monster.getAI().setIntention(Intention.ACTIVE);
			}
		}
	}

	/**
	 * Saber Rake: a rake and a deep bleed worth one of the tiger's hits, lengthened by Deep Wounds.
	 */
	private static void saberRake(Landing l)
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

		bleed(l, target);
	}

	/**
	 * Land a tiger's bleed.
	 * @return The bleed, or null.
	 */
	static BuffInfo bleed(Landing l, Creature target)
	{
		final int baseTicks = (int) l.num("cmpBleedTicks", 5);
		final double total = CompanionCombat.physicalBase(l.companion, l.skill, target, l.num("cmpBleed", 1.0));
		final double factor = CompanionKit.is(l.companion, CompanionKit.TIGER) ? CompanionTuning.of(DEEP_WOUNDS).getDouble("cmpBleedFactor", 1.5) : 1.0;
		final int maxTicks = Math.max(1, CompanionEffects.counter(CompanionEffects.template(l.skill, 0)));
		final int ticks = CompanionRules.lengthenedTicks(baseTicks, factor, maxTicks);
		final long periodMs = Math.max(1, CompanionEffects.period(CompanionEffects.template(l.skill, 0))) * 1000L;
		return l.dot(target, 0, ticks * periodMs, total / Math.max(1, baseTicks));
	}

	/**
	 * Throat Clamp: a sure critical bite; on the tiger's own Saber Rake bleed, the bleed ends and its remaining damage lands at once.
	 */
	private static void throatClamp(Landing l)
	{
		final Creature target = l.main();
		if (target == null)
		{
			return;
		}

		l.hit(target, l.damage(), 1.0);
		if (target.isDead())
		{
			return;
		}

		final BuffInfo bleed = CompanionEffects.effectFrom(target, SABER_RAKE, l.companion);
		final CompanionTick.State tick = CompanionTick.of(bleed);
		if (tick == null)
		{
			return;
		}

		final double burst = CompanionRules.bleedBurst(tick.getCount(), tick.getAmount());
		tick.end();
		if (burst > 0)
		{
			target.reduceCurrentHp(burst, l.companion, l.skill);
			l.companion.sendDamageMessage(target, (int) burst, false, false, false);
		}
	}

	static boolean contains(Creature[] creatures, Creature creature)
	{
		for (Creature c : creatures)
		{
			if (c == creature)
			{
				return true;
			}
		}
		return false;
	}
}
