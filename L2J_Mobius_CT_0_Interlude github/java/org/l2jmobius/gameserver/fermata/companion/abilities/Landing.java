package org.l2jmobius.gameserver.fermata.companion.abilities;

import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.fermata.companion.abilities.CompanionCombat.Strike;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.Skill;

/**
 * One ability landing, as a family script sees it: who, with what, on whom, and the ability's numbers from the XML. The helpers apply the kit
 * rules every script shares: damage relative to the companion, debuffs with the landing roll and the shorter control against players
 * ({@code cmpPvpMs} for the first effect, {@code cmpPvpMs1} for the second), buffs that always land.
 */
final class Landing
{
	final Summon companion;
	final Player owner;
	final Skill skill;
	final StatSet t;
	final Creature[] targets;

	Landing(Summon companion, Player owner, Skill skill, StatSet t, Creature[] targets)
	{
		this.companion = companion;
		this.owner = owner;
		this.skill = skill;
		this.t = t;
		this.targets = targets;
	}

	/**
	 * @return The selected enemy (or the single creature of a self or owner ability), or null when nothing is left to land on.
	 */
	Creature main()
	{
		return (targets.length > 0) ? targets[0] : null;
	}

	double num(String key, double fallback)
	{
		return t.getDouble(key, fallback);
	}

	long ms(String key, long fallback)
	{
		return t.getLong(key, fallback);
	}

	/**
	 * @param target : A creature.
	 * @return True for a player or a player's summon.
	 */
	static boolean pvp(Creature target)
	{
		return CompanionCombat.isPlayerSide(target);
	}

	/**
	 * @return The ability's main damage multiple ({@code cmpDamage}).
	 */
	double damage()
	{
		return t.getDouble("cmpDamage", 1.0);
	}

	Strike hit(Creature target, double multiplier)
	{
		return CompanionCombat.physical(companion, skill, target, multiplier, 0);
	}

	Strike hit(Creature target, double multiplier, double critChance)
	{
		return CompanionCombat.physical(companion, skill, target, multiplier, critChance);
	}

	Strike spell(Creature target, double standardMultiple)
	{
		return CompanionCombat.magic(companion, skill, target, standardMultiple);
	}

	/**
	 * @param index : An effect template.
	 * @param target : Its target.
	 * @return The duration against that target: the ability's against-player duration for a player, else 0 (the template's).
	 */
	long controlMs(int index, Creature target)
	{
		final long pvp = t.getLong((index == 0) ? "cmpPvpMs" : "cmpPvpMs" + index, 0);
		return CompanionRules.controlMs(0, pvp, pvp(target));
	}

	/**
	 * A hostile effect: rolled, shorter against players.
	 */
	BuffInfo debuff(Creature target, int index)
	{
		return CompanionEffects.apply(companion, target, skill, index, true, controlMs(index, target), 0);
	}

	/**
	 * A hostile effect with a duration chosen by the script (the against-player duration is the script's to pick).
	 */
	BuffInfo debuff(Creature target, int index, long durationMs)
	{
		return CompanionEffects.apply(companion, target, skill, index, true, durationMs, 0);
	}

	/**
	 * A hostile ticking effect (bleed, burn, poison) worth {@code amount} per tick, lasting {@code durationMs} (0 for the template's).
	 */
	BuffInfo dot(Creature target, int index, long durationMs, double amount)
	{
		return CompanionEffects.apply(companion, target, skill, index, true, durationMs, amount);
	}

	/**
	 * A friendly or self effect: always lands.
	 */
	BuffInfo buff(Creature target, int index)
	{
		return CompanionEffects.apply(companion, target, skill, index, false, 0, 0);
	}

	BuffInfo buff(Creature target, int index, long durationMs, double amount)
	{
		return CompanionEffects.apply(companion, target, skill, index, false, durationMs, amount);
	}
}
