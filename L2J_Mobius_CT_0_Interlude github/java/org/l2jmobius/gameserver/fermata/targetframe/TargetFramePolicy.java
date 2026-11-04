package org.l2jmobius.gameserver.fermata.targetframe;

import java.util.Arrays;
import java.util.Locale;

import org.l2jmobius.commons.util.ConfigReader;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.actor.instance.Door;
import org.l2jmobius.gameserver.model.actor.instance.Monster;

/**
 * Server-owned target disclosure, separate from the existing self, party and duel information. Nearby NPC health reads the monster and boss rules even while the target frame itself is off.
 */
public final class TargetFramePolicy
{
	public static final int HIDDEN = 0;
	public static final int BAR = 1;
	public static final int PERCENT = 2;
	public static final int EXACT = 3;
	public static final int BOTH = 4;
	
	public enum Category
	{
		SELF,
		PARTY,
		CLAN,
		ALLIANCE,
		ENEMY,
		PLAYER,
		MONSTER,
		BOSS,
		NPC,
		OWN_SUMMON,
		SUMMON,
		DOOR
	}
	
	public record Rule(int cp, int hp, int mp, boolean level, boolean classId, boolean inspect)
	{
	}
	
	private static volatile Rule[] _rules = defaults();
	
	private TargetFramePolicy()
	{
	}
	
	private static Rule[] defaults()
	{
		final Rule[] rules = new Rule[Category.values().length];
		Arrays.fill(rules, new Rule(HIDDEN, HIDDEN, HIDDEN, false, false, false));
		rules[Category.SELF.ordinal()] = new Rule(EXACT, EXACT, EXACT, true, true, true);
		rules[Category.PARTY.ordinal()] = new Rule(EXACT, EXACT, EXACT, true, true, true);
		rules[Category.MONSTER.ordinal()] = new Rule(HIDDEN, PERCENT, HIDDEN, true, false, false);
		rules[Category.BOSS.ordinal()] = new Rule(HIDDEN, PERCENT, HIDDEN, true, false, false);
		rules[Category.OWN_SUMMON.ordinal()] = new Rule(HIDDEN, EXACT, EXACT, true, false, false);
		rules[Category.DOOR.ordinal()] = new Rule(HIDDEN, BAR, HIDDEN, false, false, false);
		return rules;
	}
	
	/**
	 * Reads the {@code TargetFrame.*} rules. An invalid rule fails configuration loading.
	 * @param config the Fermata configuration
	 */
	public static void load(ConfigReader config)
	{
		final Rule[] rules = defaults();
		for (Category category : Category.values())
		{
			final String value = config.getString("TargetFrame." + category.name(), "").trim();
			if (!value.isEmpty())
			{
				rules[category.ordinal()] = parse(value);
			}
		}
		
		_rules = rules;
	}
	
	/**
	 * @param text {@code cp,hp,mp,level,class,inspect}
	 * @return the parsed rule
	 */
	public static Rule parse(String text)
	{
		final String[] fields = text.split(",", -1);
		if (fields.length != 6)
		{
			throw new IllegalArgumentException("TargetFrame policy needs six fields: " + text);
		}
		
		return new Rule(format(fields[0]), format(fields[1]), format(fields[2]), flag(fields[3]), flag(fields[4]), flag(fields[5]));
	}
	
	private static int format(String text)
	{
		switch (text.trim().toLowerCase(Locale.ROOT))
		{
			case "hidden":
			{
				return HIDDEN;
			}
			case "bar":
			{
				return BAR;
			}
			case "percent":
			{
				return PERCENT;
			}
			case "exact":
			{
				return EXACT;
			}
			case "both":
			{
				return BOTH;
			}
			default:
			{
				throw new IllegalArgumentException("Unknown TargetFrame resource mode: " + text);
			}
		}
	}
	
	private static boolean flag(String text)
	{
		switch (text.trim().toLowerCase(Locale.ROOT))
		{
			case "true":
			{
				return true;
			}
			case "false":
			{
				return false;
			}
			default:
			{
				throw new IllegalArgumentException("TargetFrame flag must be true or false: " + text);
			}
		}
	}
	
	public static Rule forTarget(Player viewer, Creature target)
	{
		return _rules[category(viewer, target).ordinal()];
	}
	
	static Category category(Player viewer, Creature target)
	{
		if (viewer == target)
		{
			return Category.SELF;
		}
		
		if (target.isPlayer())
		{
			final Player player = target.asPlayer();
			if ((viewer.getParty() != null) && (viewer.getParty() == player.getParty()))
			{
				return Category.PARTY;
			}
			
			if ((viewer.getClanId() != 0) && (viewer.getClanId() == player.getClanId()))
			{
				return Category.CLAN;
			}
			
			if ((viewer.getAllyId() != 0) && (viewer.getAllyId() == player.getAllyId()))
			{
				return Category.ALLIANCE;
			}
			
			if ((player.getKarma() > 0) || (player.getPvpFlag() != 0) || ((viewer.getClan() != null) && (player.getClan() != null) && viewer.getClan().isAtWarWith(player.getClanId())))
			{
				return Category.ENEMY;
			}
			
			return Category.PLAYER;
		}
		
		if (target instanceof Door)
		{
			return Category.DOOR;
		}
		
		if (target instanceof Summon summon)
		{
			return summon.getOwner() == viewer ? Category.OWN_SUMMON : Category.SUMMON;
		}
		
		if (target instanceof Monster)
		{
			return target.isRaid() ? Category.BOSS : Category.MONSTER;
		}
		
		return Category.NPC;
	}
}
