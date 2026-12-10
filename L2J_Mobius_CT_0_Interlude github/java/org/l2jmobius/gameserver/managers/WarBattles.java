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
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.managers;

import org.l2jmobius.gameserver.livingpop.WarBattleRules;

/**
 * War battles: hot parties of two clans at mutual war fighting in the open field. This class is the battle runtime (start, sides, joining, clan call,
 * snapshot, commander, tactician, end); it writes one {@link Order} per fighter each PvP tick, and the war fighter loop in the phantom code reads it.
 * The rules themselves live in {@link WarBattleRules}. Everything runs on the phantom PvP tick ({@code PhantomPvpDriver.pvpCombat}).
 */
public final class WarBattles
{
	/**
	 * What one fighter does this tick.
	 * @param battleId the battle it fights in
	 * @param targetOid what it attacks: the party's focus, or its own pick (a peel, an off-focus melee target); 0 = none
	 * @param focusOid the party's focus; 0 = none
	 * @param band its band
	 * @param stance its party's stance
	 * @param slotX where it stands (its band slot; the rally point while falling back or regrouping)
	 * @param slotY
	 * @param slotZ
	 * @param rallyX the party's rally point
	 * @param rallyY
	 * @param rallyZ
	 * @param ccTargetOid a target claimed for this fighter's crowd control; 0 = none
	 * @param ccSkillId the skill to use on it; 0 = none
	 * @param peel whether {@code targetOid} is a backline threat it peels
	 */
	public record Order(int battleId, int targetOid, int focusOid, WarBattleRules.Band band, WarBattleRules.Stance stance, int slotX, int slotY, int slotZ, int rallyX, int rallyY, int rallyZ, int ccTargetOid, int ccSkillId, boolean peel)
	{
	}

	private WarBattles()
	{
	}

	/** Called once per PvP tick by {@code PhantomPvpDriver.pvpCombat}. (Builder D.) */
	public void tick(long now)
	{
	}

	/** @return the fighter's order for this tick, or null when it is in no battle (the battle released it). (Builder D.) */
	public Order orderFor(int objectId)
	{
		return null;
	}

	/** @return whether the character fights in a battle now. (Builder D.) */
	public boolean isInBattle(int objectId)
	{
		return false;
	}

	/** @return this tick's snapshot of the fighter's own party (itself included); empty when in no battle. (Builder D.) */
	public java.util.List<WarBattleRules.Fighter> partyOf(int objectId)
	{
		return java.util.List.of();
	}

	/** @return this tick's snapshot of the fighter's whole side (its party included); empty when in no battle. (Builder D.) */
	public java.util.List<WarBattleRules.Fighter> sideOf(int objectId)
	{
		return java.util.List.of();
	}

	/** @return this tick's snapshot of the enemy side; empty when in no battle. (Builder D.) */
	public java.util.List<WarBattleRules.Fighter> enemiesOf(int objectId)
	{
		return java.util.List.of();
	}

	/** A fighter died. (Builder D; called by the war fighter loop.) */
	public void onDeath(int objectId, int killerOid)
	{
	}

	/** A dead fighter was resurrected. (Builder D; called by the war fighter loop.) */
	public void onRez(int objectId, int reviverOid)
	{
	}

	public static WarBattles getInstance()
	{
		return SingletonHolder.INSTANCE;
	}

	private static class SingletonHolder
	{
		protected static final WarBattles INSTANCE = new WarBattles();
	}
}
