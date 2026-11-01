package org.l2jmobius.gameserver.fermata.monsterdebuffs;

import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.creature.EffectList;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Publishes the debuffs of a selected monster. One replacement goes out when the target commits and another only when the visible set changes; there is no polling and no timer packet. The switch-off and no-listener paths never touch the effect list.
 */
public final class MonsterDebuffService
{
	private MonsterDebuffService()
	{
	}
	
	/**
	 * Called from {@link EffectList} after every mutation. Mobius has no single mutation queue to fingerprint around, so the monster keeps the fingerprint of what its listeners last received. Zero means nobody was listening, and the next change always publishes.
	 * @param owner the effect list owner
	 * @param effects its effect list
	 */
	public static void effectsChanged(Creature owner, EffectList effects)
	{
		if (!FermataConfig.ENABLE_MONSTER_DEBUFFS || !(owner instanceof Monster monster))
		{
			return;
		}
		
		synchronized (effects)
		{
			if (!hasEligibleListener(monster))
			{
				monster.setFermataDebuffFingerprint(0);
				return;
			}
			
			final long fingerprint = fingerprint(effects);
			if (fingerprint == monster.getFermataDebuffFingerprint())
			{
				return;
			}
			
			monster.setFermataDebuffFingerprint(fingerprint);
			final FermataMonsterDebuffSnapshot snapshot = capture(monster, effects);
			for (Creature listener : monster.getStatus().getStatusListener())
			{
				// Rechecked per send so a changed target, session or switch never receives stale data.
				if ((listener != null) && listener.isPlayer() && eligible(listener.asPlayer(), monster))
				{
					listener.sendPacket(snapshot);
				}
			}
		}
	}
	
	/**
	 * Sends the initial replacement after {@code Player.setTarget} commits the target.
	 * @param listener the targeting player
	 * @param target the new target
	 */
	public static void publishInitial(Player listener, WorldObject target)
	{
		if (!FermataConfig.ENABLE_MONSTER_DEBUFFS || !(target instanceof Monster monster) || !eligible(listener, monster))
		{
			return;
		}
		
		final EffectList effects = monster.getEffectList();
		synchronized (effects)
		{
			listener.sendPacket(capture(monster, effects));
		}
	}
	
	private static boolean hasEligibleListener(Monster monster)
	{
		for (Creature listener : monster.getStatus().getStatusListener())
		{
			if ((listener != null) && listener.isPlayer() && eligible(listener.asPlayer(), monster))
			{
				return true;
			}
		}
		
		return false;
	}
	
	private static boolean eligible(Player listener, Monster monster)
	{
		if ((listener == null) || (listener.getTarget() != monster))
		{
			return false;
		}
		
		final GameClient client = listener.getClient();
		return (client != null) && (client.getConnectionState() == ConnectionState.IN_GAME) && client.hasFermataCapability(FermataProtocol.MONSTER_DEBUFFS);
	}
	
	/**
	 * @return whole seconds left, {@code -1} for an effect with no end, or {@code 0} when it is not visible
	 */
	private static int remainingSeconds(BuffInfo info)
	{
		if ((info == null) || !info.isInUse() || !info.getSkill().isDebuff())
		{
			return 0;
		}
		
		return info.getAbnormalTime() <= 0 ? -1 : Math.max(info.getTime(), 0);
	}
	
	private static FermataMonsterDebuffSnapshot capture(Monster monster, EffectList effects)
	{
		final List<FermataMonsterDebuffSnapshot.Effect> rows = new ArrayList<>();
		for (BuffInfo info : effects.getDebuffs())
		{
			final int remaining = remainingSeconds(info);
			if (remaining == 0)
			{
				continue;
			}
			
			// AbnormalStatusUpdate also shows the display identity.
			final Skill skill = info.getSkill();
			final int skillId = skill.getDisplayId();
			final int skillLevel = skill.getDisplayLevel();
			if ((skillId <= 0) || (skillLevel <= 0) || (skillLevel > 0xFFFF) || isDuplicate(rows, skillId, skillLevel))
			{
				continue;
			}
			
			rows.add(new FermataMonsterDebuffSnapshot.Effect(skillId, skillLevel, remaining));
			if (rows.size() == FermataMonsterDebuffSnapshot.MAX_EFFECTS)
			{
				break;
			}
		}
		
		return new FermataMonsterDebuffSnapshot(monster.getObjectId(), rows);
	}
	
	private static boolean isDuplicate(List<FermataMonsterDebuffSnapshot.Effect> rows, int skillId, int skillLevel)
	{
		for (FermataMonsterDebuffSnapshot.Effect row : rows)
		{
			if ((row.skillId() == skillId) && (row.skillLevel() == skillLevel))
			{
				return true;
			}
		}
		
		return false;
	}
	
	/**
	 * Hashes identity, not time, so a re-applied debuff of the same skill publishes its new duration and a ticking one never publishes.
	 */
	private static long fingerprint(EffectList effects)
	{
		long hash = 0xcbf29ce484222325L;
		int count = 0;
		for (BuffInfo info : effects.getDebuffs())
		{
			if (remainingSeconds(info) == 0)
			{
				continue;
			}
			
			hash = mix(hash, info.getSkill().getDisplayId());
			hash = mix(hash, info.getSkill().getDisplayLevel());
			hash = mix(hash, System.identityHashCode(info));
			if (++count == FermataMonsterDebuffSnapshot.MAX_EFFECTS)
			{
				break;
			}
		}
		
		final long result = ((long) count << 56) | (hash & 0x00FFFFFFFFFFFFFFL);
		return result == 0 ? 1 : result;
	}
	
	private static long mix(long hash, int value)
	{
		return (hash ^ Integer.toUnsignedLong(value)) * 0x100000001B3L;
	}
}
