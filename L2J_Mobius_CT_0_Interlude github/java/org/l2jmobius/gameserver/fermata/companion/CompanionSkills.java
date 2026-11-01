package org.l2jmobius.gameserver.fermata.companion;

import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.model.skill.Skill;

/**
 * The core companion skill ids and the cast-time rule for the two channelled ones.
 */
public final class CompanionSkills
{
	public static final int TAME_BEAST = 9300;
	public static final int BEAST_LORE = 9301;
	public static final int CALL_COMPANION = 9302;
	/** Status and trait rows the client shows (never learned or cast). */
	public static final int CAPTURE_COOLDOWN = 9303;
	public static final int NIGHT_BORN = 9304;
	public static final int PACK_BORN = 9305;
	public static final int BATTLE_SCARRED = 9306;
	public static final int REGION_BORN = 9307;
	public static final int WOUNDED = 9308;
	/** 9309 is reserved and has no row. */
	public static final int RESERVED = 9309;

	/** Beast Lore's static cast. */
	private static final int BEAST_LORE_CAST_MS = 1000;
	
	/** The skills an Animal Tamer is taught. */
	public static final int[] TAMER_SKILLS =
	{
		TAME_BEAST,
		BEAST_LORE
	};

	private CompanionSkills()
	{
	}

	/**
	 * The channel lengths are server tuning ({@code TameChannelMs}, {@code CallCastMs}); the skill rows carry the defaults with a static hit time.
	 * @param skill : The skill being cast.
	 * @param hitTime : The hit time the cast computed.
	 * @return The hit time to use.
	 */
	public static int castTime(Skill skill, int hitTime)
	{
		final int type = skill.getId();
		if (type == TAME_BEAST)
		{
			return FermataConfig.TAME_CHANNEL_MS;
		}
		if (type == BEAST_LORE)
		{
			return BEAST_LORE_CAST_MS;
		}
		
		if (type == CALL_COMPANION)
		{
			return FermataConfig.CALL_CAST_MS;
		}
		return hitTime;
	}

	/**
	 * @param skill : A skill.
	 * @return True for Tame Beast, Beast Lore and Call Companion.
	 */
	public static boolean isCoreSkill(Skill skill)
	{
		final int type = skill.getId();
		return (type == TAME_BEAST) || (type == BEAST_LORE) || (type == CALL_COMPANION);
	}
}
