package org.l2jmobius.gameserver.fermata.companion.effects;

import org.l2jmobius.gameserver.ai.Action;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.conditions.Condition;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.effects.EffectFlag;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.stats.TraitType;
import org.l2jmobius.gameserver.model.StatSet;

/**
 * The lasting statuses of the companion abilities (param {@code kind}): BUFF and DEBUFF carry only their stat functions; STUN, ROOT, MUTE, PHYSICAL_MUTE, PARALYZE, FEAR and
 * IMMOBILE set the usual flags. Owning this class keeps the skill file independent of the effect handler names of a pack's scripts.
 */
public class CompanionStatus extends AbstractEffect
{
	private final String _kind;
	/** Defence trait values (params {@code trait_<TRAIT>}), kept on the stat object while the effect lasts: above 1 resists, below 1 weakens. */
	private final double[] _traits = new double[TraitType.values().length];
	private final boolean _hasTraits;
	
	public CompanionStatus(Condition attachCond, Condition applyCond, StatSet set, StatSet params)
	{
		super(attachCond, applyCond, set, params);
		_kind = params.getString("kind", "BUFF");
		boolean hasTraits = false;
		for (TraitType trait : TraitType.values())
		{
			_traits[trait.ordinal()] = params.getDouble("trait_" + trait.name(), 0);
			hasTraits |= _traits[trait.ordinal()] > 0;
		}
		
		_hasTraits = hasTraits;
	}
	
	@Override
	public EffectType getEffectType()
	{
		switch (_kind)
		{
			case "DEBUFF":
			{
				return EffectType.DEBUFF;
			}
			case "STUN":
			{
				return EffectType.STUN;
			}
			case "ROOT":
			case "IMMOBILE":
			{
				return EffectType.ROOT;
			}
			case "MUTE":
			case "PHYSICAL_MUTE":
			{
				return EffectType.MUTE;
			}
			case "PARALYZE":
			{
				return EffectType.PARALYZE;
			}
			case "FEAR":
			{
				return EffectType.FEAR;
			}
			default:
			{
				return EffectType.BUFF;
			}
		}
	}
	
	@Override
	public int getEffectFlags()
	{
		switch (_kind)
		{
			case "STUN":
			{
				return EffectFlag.STUNNED.getMask();
			}
			case "ROOT":
			case "IMMOBILE":
			{
				return EffectFlag.ROOTED.getMask();
			}
			case "MUTE":
			{
				return EffectFlag.MUTED.getMask();
			}
			case "PHYSICAL_MUTE":
			{
				return EffectFlag.PSYCHICAL_MUTED.getMask();
			}
			case "PARALYZE":
			{
				return EffectFlag.PARALYZED.getMask();
			}
			case "FEAR":
			{
				return EffectFlag.FEAR.getMask();
			}
			default:
			{
				return EffectFlag.NONE.getMask();
			}
		}
	}
	
	@Override
	public void onStart(Creature effector, Creature effected, Skill skill)
	{
		applyTraits(effected, true);
		switch (_kind)
		{
			case "STUN":
			{
				effected.getAI().notifyAction(Action.STUNNED);
				break;
			}
			case "ROOT":
			case "IMMOBILE":
			{
				effected.stopMove(null);
				effected.getAI().notifyAction(Action.ROOTED);
				break;
			}
			case "MUTE":
			case "PHYSICAL_MUTE":
			{
				effected.getAI().notifyAction(Action.MUTED);
				break;
			}
			case "PARALYZE":
			{
				effected.getAI().notifyAction(Action.PARALYZED);
				break;
			}
			case "FEAR":
			{
				// FERMATA-ADAPT: the running-away movement lives in the pack's Fear handler; a feared creature here stops acting until the effect ends.
				effected.abortAttack();
				effected.abortCast();
				effected.stopMove(null);
				effected.getAI().notifyAction(Action.CONFUSED);
				break;
			}
			default:
			{
				break;
			}
		}
	}
	
	@Override
	public void onExit(Creature effector, Creature effected, Skill skill)
	{
		applyTraits(effected, false);
		if (!"BUFF".equals(_kind) && !"DEBUFF".equals(_kind) && !effected.isPlayer())
		{
			effected.getAI().notifyAction(Action.THINK);
		}
	}
	
	private void applyTraits(Creature effected, boolean start)
	{
		if (!_hasTraits)
		{
			return;
		}
		
		final float[] values = effected.getStat().getDefenceTraits();
		final int[] counts = effected.getStat().getDefenceTraitsCount();
		for (int i = 0; i < _traits.length; i++)
		{
			if (_traits[i] > 0)
			{
				values[i] = start ? values[i] * (float) _traits[i] : values[i] / (float) _traits[i];
				counts[i] += start ? 1 : -1;
			}
		}
	}
}
