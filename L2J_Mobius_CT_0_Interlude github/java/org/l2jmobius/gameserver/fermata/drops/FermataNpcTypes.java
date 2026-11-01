package org.l2jmobius.gameserver.fermata.drops;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.model.actor.instance.GrandBoss;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.actor.instance.RaidBoss;

/**
 * Classifies NPC template types for the Fermata drop and Atlas packets. Mobius spawns an NPC by resolving its template type against the instance package (see {@code Spawn}), so the same lookup decides whether a template is an attackable monster.
 * Results are cached per type name; an unknown type is never a monster.
 */
public final class FermataNpcTypes
{
	private static final String INSTANCE_PACKAGE = "org.l2jmobius.gameserver.model.actor.instance.";
	private static final Class<?> UNKNOWN = FermataNpcTypes.class;
	private static final Map<String, Class<?>> RESOLVED = new ConcurrentHashMap<>();
	
	private FermataNpcTypes()
	{
	}
	
	/**
	 * @param type the template's {@code type}
	 * @return {@code true} if the type spawns a {@link Monster} or one of its subclasses
	 */
	public static boolean isMonsterType(String type)
	{
		return Monster.class.isAssignableFrom(resolve(type));
	}
	
	/**
	 * @param type the template's {@code type}
	 * @return {@code true} if the type spawns a raid or grand boss, which use the raid drop multipliers
	 */
	public static boolean isRaidType(String type)
	{
		final Class<?> resolved = resolve(type);
		return RaidBoss.class.isAssignableFrom(resolved) || GrandBoss.class.isAssignableFrom(resolved);
	}
	
	/**
	 * @param type the template's {@code type}
	 * @return {@code true} if the type spawns a grand boss
	 */
	public static boolean isGrandBossType(String type)
	{
		return GrandBoss.class.isAssignableFrom(resolve(type));
	}
	
	private static Class<?> resolve(String type)
	{
		if ((type == null) || type.isEmpty() || !type.chars().allMatch(Character::isLetterOrDigit))
		{
			return UNKNOWN;
		}
		
		return RESOLVED.computeIfAbsent(type, name ->
		{
			try
			{
				return Class.forName(INSTANCE_PACKAGE + name);
			}
			catch (ClassNotFoundException | LinkageError e)
			{
				return UNKNOWN;
			}
		});
	}
}
