/*
 * This file is part of the L2J Mobius project.
 * 
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package handlers.skill.effects;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.conditions.Condition;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.network.serverpackets.ValidateLocation;
import org.l2jmobius.gameserver.util.LocationUtil;

/**
 * Pushes a player or monster straight away from the caster, as far as the geodata allows. Raid bosses and their minions, other NPCs, and immobilized or
 * invulnerable targets stay put. Params: distance (50), chance in percent (100).
 */
public class KnockBack extends AbstractEffect
{
	private final int _distance;
	private final int _chance;
	
	public KnockBack(Condition attachCond, Condition applyCond, StatSet set, StatSet params)
	{
		super(attachCond, applyCond, set, params);
		
		_distance = params.getInt("distance", 50);
		_chance = params.getInt("chance", 100);
	}
	
	@Override
	public boolean isInstant()
	{
		return true;
	}
	
	@Override
	public void onStart(Creature effector, Creature effected, Skill skill)
	{
		if ((effector == effected) || effected.isAlikeDead() || effected.isRaid() || effected.isRaidMinion() || !(effected.isPlayable() || effected.isMonster()) || effected.isImmobilized() || effected.isInvul() || (Rnd.get(100) >= _chance))
		{
			return;
		}
		
		final double angle = Math.toRadians(LocationUtil.calculateAngleFrom(effector, effected));
		final int x = (int) (effected.getX() + (_distance * Math.cos(angle)));
		final int y = (int) (effected.getY() + (_distance * Math.sin(angle)));
		final Location to = GeoEngine.getInstance().getValidLocation(effected.getX(), effected.getY(), effected.getZ(), x, y, effected.getZ(), effected.getInstanceId());
		
		effected.stopMove(null);
		effected.setXYZ(to.getX(), to.getY(), to.getZ());
		effected.broadcastPacket(new ValidateLocation(effected));
		effected.revalidateZone(true);
	}
}
