package org.l2jmobius.gameserver.fermata.autouse;

import java.util.List;

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.skill.EffectScope;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.holders.SkillHolder;

/**
 * Which slot an item belongs to and how often it may fire, from authored Interlude templates and skills.
 */
final class AutoUseItems
{
	static final int HP = 0;
	static final int MP = 1;
	static final int CP = 2;
	static final int SOULSHOT = 3;
	static final int SPIRITSHOT = 4;
	static final int BEAST_SOULSHOT = 5;
	static final int BEAST_SPIRITSHOT = 6;
	static final int ENERGY_STONE = 7;

	private static final int ENERGY_STONE_ITEM = 5589;
	private static final int SONIC_FOCUS = 8;
	private static final int FOCUSED_FORCE = 50;

	private AutoUseItems()
	{
	}

	static boolean energyEligible(Player player)
	{
		return (player.getSkillLevel(SONIC_FOCUS) > 0) || (player.getSkillLevel(FOCUSED_FORCE) > 0);
	}

	/**
	 * @param itemId the item id
	 * @return the slot of the item, or -1 for anything the service does not accept. Fishing shots are not accepted.
	 */
	static int category(int itemId)
	{
		if (itemId == ENERGY_STONE_ITEM)
		{
			return ENERGY_STONE;
		}

		if ((itemId == 1835) || ((itemId >= 1463) && (itemId <= 1467)))
		{
			return SOULSHOT;
		}

		if (((itemId >= 2509) && (itemId <= 2514)) || ((itemId >= 3947) && (itemId <= 3952)) || (itemId == 5790))
		{
			return SPIRITSHOT;
		}

		if (itemId == 6645)
		{
			return BEAST_SOULSHOT;
		}

		if ((itemId == 6646) || (itemId == 6647))
		{
			return BEAST_SPIRITSHOT;
		}

		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		if (!(item instanceof EtcItem etc) || !(item.isPotion() || item.isElixir()) || !isSkillHandler(etc.getHandlerName()) || (etc.getSkills() == null))
		{
			return -1;
		}

		int result = -1;
		for (SkillHolder holder : etc.getSkills())
		{
			final Skill skill = holder.getSkill();
			if (skill == null)
			{
				return -1;
			}

			final int category = skillCategory(skill);
			if ((category < 0) || ((result >= 0) && (result != category)))
			{
				return -1;
			}

			result = category;
		}
		return result;
	}

	/** FERMATA-ADAPT: the item handlers live in the dist scripts. Check that HP, MP and CP potions and elixirs use one of these two handler names. */
	private static boolean isSkillHandler(String handler)
	{
		return "ItemSkills".equals(handler) || "Elixir".equals(handler);
	}

	/**
	 * Mobius has no skill type enum for this, so a skill's category comes from the names of its effects: every general effect must be the same kind of heal.
	 * <p>
	 * FERMATA-ADAPT: the effect handlers and skill XML live in dist. Check these names against {@code handlers/effecthandlers} and the potion skills.
	 */
	private static int skillCategory(Skill skill)
	{
		// Interlude's over-time Healing Potions.
		if ((skill.getId() == 2031) || (skill.getId() == 2032) || (skill.getId() == 2037))
		{
			return HP;
		}

		final List<AbstractEffect> effects = skill.getEffects(EffectScope.GENERAL);
		if ((effects == null) || effects.isEmpty())
		{
			return -1;
		}

		int result = -1;
		for (AbstractEffect effect : effects)
		{
			final int category = effectCategory(effect.getName());
			if ((category < 0) || ((result >= 0) && (result != category)))
			{
				return -1;
			}

			result = category;
		}
		return result;
	}

	private static int effectCategory(String name)
	{
		if (name == null)
		{
			return -1;
		}

		switch (name)
		{
			case "Heal":
			case "HealPercent":
			case "HealOverTime":
			{
				return HP;
			}
			case "ManaHeal":
			case "ManaHealPercent":
			case "ManaHealByLevel":
			case "ManaHealOverTime":
			{
				return MP;
			}
			case "CpHeal":
			case "CpHealPercent":
			case "CpHealOverTime":
			{
				return CP;
			}
			default:
			{
				return -1;
			}
		}
	}

	/**
	 * @param itemId the item id
	 * @return the larger of 500 ms, the item's reuse delay and its skills' reuse delays
	 */
	static int minimum(int itemId)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		if (!(item instanceof EtcItem etc))
		{
			return AutoUseWire.MIN_INTERVAL;
		}

		int value = Math.max(AutoUseWire.MIN_INTERVAL, etc.getReuseDelay());
		if (etc.getSkills() != null)
		{
			for (SkillHolder holder : etc.getSkills())
			{
				if (holder.getSkill() != null)
				{
					value = Math.max(value, holder.getSkill().getReuseDelay());
				}
			}
		}
		return value;
	}
}
