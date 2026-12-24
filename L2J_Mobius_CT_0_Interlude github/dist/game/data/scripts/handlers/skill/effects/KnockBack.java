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

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.fermata.companion.abilities.CompanionMoves;
import org.l2jmobius.gameserver.fermata.companion.hooks.MovementSafety;
import org.l2jmobius.gameserver.fermata.companion.wire.FlyToLocation;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.conditions.Condition;
import org.l2jmobius.gameserver.model.effects.EffectFlag;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.stats.Formulas;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.util.LocationUtil;

/**
 * Pushes a player, summon or monster straight away from the caster, as far as the geodata allows. With {@code knockDown} the target also lies stunned for the
 * skill's abnormal time. Raid bosses and their minions, other NPCs, immobilized or invulnerable targets and event teammates or event players hit from outside
 * the event are immune. Params: distance (50), speed (0), delay (0), animationSpeed (0), chance (100, plain push only), knockDown (false).<br>
 * A knock down is a Stun in flags and AI handling, but it is not of effect type STUN, so a hit does not shake it off early.
 */
public class KnockBack extends Stun
{
	/** Targets being pushed: one push at a time, and a knocked down target is not pushed again until it is up. */
	private static final Set<Creature> PUSHED = ConcurrentHashMap.newKeySet();
	
	private final int _distance;
	private final int _speed;
	private final int _delay;
	private final int _animationSpeed;
	private final int _chance;
	private final boolean _knockDown;
	
	public KnockBack(Condition attachCond, Condition applyCond, StatSet set, StatSet params)
	{
		super(attachCond, applyCond, set, params);
		
		_distance = params.getInt("distance", 50);
		_speed = params.getInt("speed", 0);
		_delay = params.getInt("delay", 0);
		_animationSpeed = params.getInt("animationSpeed", 0);
		_chance = params.getInt("chance", 100);
		_knockDown = params.getBoolean("knockDown", false);
	}
	
	@Override
	public boolean isInstant()
	{
		return !_knockDown;
	}
	
	@Override
	public int getEffectFlags()
	{
		return _knockDown ? super.getEffectFlags() : EffectFlag.NONE.getMask();
	}
	
	@Override
	public EffectType getEffectType()
	{
		return EffectType.NONE;
	}
	
	@Override
	public boolean calcSuccess(Creature effector, Creature effected, Skill skill)
	{
		// A knock down already passed the skill's land rate; only the plain push rolls here (trait resistance included).
		return _knockDown || Formulas.calcProbability(_chance, effector, effected, skill);
	}
	
	@Override
	public boolean canStart(Creature effector, Creature effected, Skill skill)
	{
		return canPush(effector, effected);
	}
	
	@Override
	public void onStart(Creature effector, Creature effected, Skill skill)
	{
		if (_knockDown)
		{
			super.onStart(effector, effected, skill);
		}
		else if (!canPush(effector, effected))
		{
			return;
		}
		
		push(effector, effected);
	}
	
	@Override
	public void onExit(Creature effector, Creature effected, Skill skill)
	{
		PUSHED.remove(effected);
		super.onExit(effector, effected, skill);
	}
	
	private static boolean canPush(Creature effector, Creature effected)
	{
		return (effector != null) && (effected != null) && (effector != effected) && !effected.isDead() && !effected.isRaid() && !effected.isRaidMinion() //
			&& (effected.isPlayable() || effected.isMonster()) && !effected.isImmobilized() && !effected.isInvul() //
			&& !Creature.areEventTeammates(effector, effected) && !Player.isEventOutsider(effector.asPlayer(), effected.asPlayer());
	}
	
	private void push(Creature effector, Creature effected)
	{
		if (!PUSHED.add(effected))
		{
			return;
		}
		
		final long arrivalMs = Math.max(300, _delay + _animationSpeed + 200);
		if (!_knockDown)
		{
			ThreadPool.schedule(() -> PUSHED.remove(effected), arrivalMs);
		}
		
		// The walk below follows the ground, so anything off it (flying, swimming, on a boat) stays where it is.
		final Player player = effected.isPlayer() ? effected.asPlayer() : null;
		if (effected.isFlying() || effected.isInsideZone(ZoneId.WATER) || ((player != null) && player.isInVehicle()))
		{
			return;
		}
		
		final double angle = Math.toRadians(LocationUtil.calculateAngleFrom(effector, effected));
		final Location from = new Location(effected.getX(), effected.getY(), effected.getZ());
		final Location to = MovementSafety.world().walk(from, (int) Math.round(from.getX() + (_distance * Math.cos(angle))), (int) Math.round(from.getY() + (_distance * Math.sin(angle))), effected.getInstanceId());
		
		if (_knockDown)
		{
			effected.setHeading(LocationUtil.calculateHeadingFrom(effected, effector)); // lies down facing the attacker
		}
		
		if ((to.getX() == from.getX()) && (to.getY() == from.getY()))
		{
			return;
		}
		
		if (player != null)
		{
			player.setBlinkActive(true); // the client still reports the old spot for a moment
		}
		
		final FlyToLocation.FlyType type = _knockDown ? FlyToLocation.FlyType.PUSH_DOWN_HORIZONTAL : FlyToLocation.FlyType.PUSH_HORIZONTAL;
		CompanionMoves.move(effected, to, new FlyToLocation(effected, to.getX(), to.getY(), to.getZ(), type, _speed, _delay, _animationSpeed), arrivalMs);
	}
}
