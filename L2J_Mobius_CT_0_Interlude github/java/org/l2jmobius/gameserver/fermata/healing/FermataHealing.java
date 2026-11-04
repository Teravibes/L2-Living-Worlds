package org.l2jmobius.gameserver.fermata.healing;

import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0008}: the HP a heal actually restored, after the max-HP clamp. Presentation only: amounts, retail messages and HP updates are unchanged.<br>
 * Mobius's heal effects (Heal, HealPercent, HealOverTime, drain and rebalance effects) are script handlers outside the core, so the core calls the effect through {@link #runInstant} and {@link #runTick}, which measure the HP each call really changed. With no capable participant they only call the effect.
 */
public class FermataHealing extends FermataServerPacket
{
	private final int _sourceId;
	private final int _targetId;
	private final int _skillId;
	private final int _skillLevel;
	private final int _amount;
	
	private FermataHealing(Creature source, Creature target, Skill skill, int amount)
	{
		super(0x0008);
		_sourceId = source.getObjectId();
		_targetId = target.getObjectId();
		_skillId = skill.getId();
		_skillLevel = skill.getLevel();
		_amount = amount;
	}
	
	/**
	 * Notifies only the capable participants, once for a self-heal, and never observers. A heal from a summon, pet or NPC reaches only the healed player; a heal on a summon reaches only its player healer.
	 * @param source the healer
	 * @param target the healed creature
	 * @param skill the skill shown
	 * @param restored the HP actually restored
	 */
	public static void notify(Creature source, Creature target, Skill skill, double restored)
	{
		if (!Double.isFinite(restored) || (restored < 1) || (source == null) || (target == null) || (skill == null))
		{
			return;
		}
		
		final Player healer = capable(source) ? source.asPlayer() : null;
		final Player recipient = (target != source) && capable(target) ? target.asPlayer() : null;
		if ((healer == null) && (recipient == null))
		{
			return;
		}
		
		final FermataHealing packet = new FermataHealing(source, target, skill, (int) Math.min(restored, Integer.MAX_VALUE));
		if (healer != null)
		{
			healer.sendPacket(packet);
		}
		
		if (recipient != null)
		{
			recipient.sendPacket(packet);
		}
	}
	
	private static boolean capable(Creature creature)
	{
		return (creature != null) && creature.isPlayer() && FermataProtocol.supports(creature.asPlayer(), FermataProtocol.HEALING);
	}
	
	/**
	 * Runs one instant effect. Replaces {@code effect.onStart(...)} in {@code Skill.applyEffectScope}.
	 * @param effect the effect
	 * @param effector the caster
	 * @param effected the target
	 * @param skill the skill
	 */
	public static void runInstant(AbstractEffect effect, Creature effector, Creature effected, Skill skill)
	{
		// FERMATA-ADAPT: the effect handlers are not in this source tree. Check that the pack's Heal, HealPercent, HpByLevel and similar restore HP on the effected inside onStart, that drain effects report EffectType.HP_DRAIN and restore the effector, and that Balance Life reports EffectType.REBALANCE_HP.
		final EffectType type = effect.getEffectType();
		if (type == EffectType.REBALANCE_HP)
		{
			runRebalance(effect, effector, effected, skill);
			return;
		}
		
		// Resurrection, MP and CP restoration are not reported; a dead target or an unchanged HP sends nothing.
		final boolean drain = (type == EffectType.HP_DRAIN) && (effector != effected);
		if ((!capable(effector) && !capable(effected)) || (type == EffectType.RESURRECTION) || (type == EffectType.RESURRECTION_SPECIAL) || effected.isDead())
		{
			effect.onStart(effector, effected, skill);
			return;
		}
		
		final double targetBefore = effected.getCurrentHp();
		final double drainBefore = drain ? effector.getCurrentHp() : 0;
		effect.onStart(effector, effected, skill);
		notify(effector, effected, skill, effected.getCurrentHp() - targetBefore);
		if (drain)
		{
			// The drained HP, as a self-heal of the caster.
			notify(effector, effector, skill, effector.getCurrentHp() - drainBefore);
		}
	}
	
	/**
	 * Runs one effect tick, for example HealOverTime under the effect's own skill. Replaces {@code effect.onActionTime(...)} in {@code BuffInfo.onTick}.
	 * @param effect the effect
	 * @param effector the caster
	 * @param effected the target
	 * @param skill the skill
	 * @return the effect's own result
	 */
	public static boolean runTick(AbstractEffect effect, Creature effector, Creature effected, Skill skill)
	{
		// FERMATA-ADAPT: check that the pack's HealOverTime restores HP on the effected inside onActionTime. Any tick that raises the effected's HP by at least 1 is reported, whatever its effect type.
		if (!capable(effector) && !capable(effected))
		{
			return effect.onActionTime(effector, effected, skill);
		}
		
		final double before = effected.getCurrentHp();
		final boolean result = effect.onActionTime(effector, effected, skill);
		if (!effected.isDead())
		{
			notify(effector, effected, skill, effected.getCurrentHp() - before);
		}
		
		return result;
	}
	
	/**
	 * Balance Life moves HP across the party inside one effect call, so every member whose HP rose is reported.
	 * @param effect the effect
	 * @param effector the caster
	 * @param effected the target
	 * @param skill the skill
	 */
	private static void runRebalance(AbstractEffect effect, Creature effector, Creature effected, Skill skill)
	{
		final List<Creature> creatures = new ArrayList<>();
		final Party party = effector.getParty();
		if (party != null)
		{
			for (Player member : party.getMembers())
			{
				addWithSummon(creatures, member);
			}
		}
		else if (effector.isPlayer())
		{
			addWithSummon(creatures, effector.asPlayer());
		}
		else
		{
			creatures.add(effector);
		}
		
		final double[] before = new double[creatures.size()];
		for (int index = 0; index < before.length; index++)
		{
			before[index] = creatures.get(index).getCurrentHp();
		}
		
		effect.onStart(effector, effected, skill);
		
		for (int index = 0; index < before.length; index++)
		{
			final Creature creature = creatures.get(index);
			notify(effector, creature, skill, creature.getCurrentHp() - before[index]);
		}
	}
	
	private static void addWithSummon(List<Creature> creatures, Player player)
	{
		creatures.add(player);
		if (player.hasSummon())
		{
			creatures.add(player.getSummon());
		}
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeInt(_sourceId);
		buffer.writeInt(_targetId);
		buffer.writeInt(_skillId);
		buffer.writeInt(_skillLevel);
		buffer.writeInt(_amount);
	}
}
