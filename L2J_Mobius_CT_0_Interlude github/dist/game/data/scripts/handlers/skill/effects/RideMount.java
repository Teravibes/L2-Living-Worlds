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
package handlers.skill.effects;

import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.conditions.Condition;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.skill.Skill;

/**
 * Puts the player on a mount that the Classic client draws as a riding transformation; using it again gets off.<br>
 * Parameters: transformId, walk, femaleWalk (default walk), run, femaleRun (default run), waterRun, collisionRadius, collisionHeight (0 keeps the player's own value).
 */
public class RideMount extends AbstractEffect
{
	private final Player.RideForm _form;
	
	public RideMount(Condition attachCond, Condition applyCond, StatSet set, StatSet params)
	{
		super(attachCond, applyCond, set, params);
		
		_form = new Player.RideForm(params.getInt("transformId", 0), params.getDouble("walk", 0), params.getDouble("femaleWalk", params.getDouble("walk", 0)), params.getDouble("run", 0), params.getDouble("femaleRun", params.getDouble("run", 0)), params.getDouble("waterRun", 0), params.getFloat("collisionRadius", 0), params.getFloat("collisionHeight", 0));
		if (_form.transformationId() <= 0)
		{
			LOGGER.warning(getClass().getSimpleName() + ": must have a transformId.");
		}
	}
	
	@Override
	public int getRideTransformationId()
	{
		return _form.transformationId();
	}
	
	@Override
	public boolean isInstant()
	{
		return true;
	}
	
	@Override
	public void onStart(Creature effector, Creature effected, Skill skill)
	{
		if (effected.isPlayer() && (_form.transformationId() > 0))
		{
			effected.asPlayer().rideMount(_form);
		}
	}
}
