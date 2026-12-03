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
import java.util.List;

import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.targets.TargetType;
import org.l2jmobius.gameserver.modules.ModuleSupport;

/**
 * Module buff choices for phantom supporters (FPC-654): which buffs a supporter keeps up on each target, whether a
 * party or clan buff may be cast, and whether a cast is free. The supporter AI still decides when to cast. Every
 * method gives the server's own answer while no module registers anything.
 */
final class PhantomBuffPlans
{
	/** Reach of a party or clan buff whose data gives no affect range. */
	private static final int DEFAULT_GROUP_REACH = 1000;

	private PhantomBuffPlans()
	{
	}

	/**
	 * The buffs a supporter keeps up on one target: the module's plan, else the server's pick.
	 * @param corePick the buffs the server would keep up on this target, in order
	 * @param known every buff the supporter knows
	 */
	static List<Skill> forTarget(Player supporter, Creature target, List<Skill> corePick, List<Skill> known)
	{
		if (!ModuleSupport.plannersActive())
		{
			return corePick;
		}
		final List<Skill> plan = ModuleSupport.planBuffs(supporter, target, corePick, known);
		return (plan == null) ? corePick : plan;
	}

	/** Whether a buff reaches several people: a party, clan or party-and-clan buff (chants, songs, dances). */
	static boolean isGroupBuff(Skill skill)
	{
		final TargetType type = skill.getTargetType();
		return (type == TargetType.PARTY) || (type == TargetType.CLAN) || (type == TargetType.PARTY_CLAN);
	}

	/**
	 * Whether a module lets this party or clan buff be cast now. It is asked with the players the buff would reach:
	 * the supporter and its party (or clan) members within the buff's range.
	 */
	static boolean groupAllowed(Player supporter, Skill buff)
	{
		if (!ModuleSupport.groupChecksActive() || !isGroupBuff(buff))
		{
			return true;
		}
		final int reach = (buff.getAffectRange() > 0) ? buff.getAffectRange() : DEFAULT_GROUP_REACH;
		final List<Player> reached = new ArrayList<>();
		reached.add(supporter);
		for (Player player : World.getInstance().getVisibleObjectsInRange(supporter, Player.class, reach))
		{
			if (reaches(supporter, player, buff.getTargetType()))
			{
				reached.add(player);
			}
		}
		return ModuleSupport.allowGroupBuff(supporter, buff, reached);
	}

	private static boolean reaches(Player supporter, Player player, TargetType type)
	{
		final boolean party = supporter.isInParty() && supporter.getParty().containsPlayer(player);
		final boolean clan = (supporter.getClanId() != 0) && (supporter.getClanId() == player.getClanId());
		switch (type)
		{
			case PARTY:
				return party;
			case CLAN:
				return clan;
			default:
				return party || clan;
		}
	}

	/**
	 * Whether a supporter can pay for a buff now: a free cast (module rule) always can; otherwise its MP and item
	 * reagent, checked as before.
	 */
	static boolean canAfford(Player caster, Skill skill)
	{
		if (ModuleSupport.isFreeCast(caster, skill))
		{
			return true;
		}
		return (caster.getCurrentMp() >= skill.getMpConsume()) && PhantomBuffs.canAffordReagent(caster, skill);
	}
}
