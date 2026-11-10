package org.l2jmobius.gameserver.managers;

import java.io.File;

import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.model.skill.Skill;

/**
 * The public fallback check ({@link PhantomSkillChecks#isFallbackCandidate}) on real skill data: damage skills qualify,
 * taunts, sleeps, debuffs, heals, buffs, toggles, dances and manager-owned skills do not, and area attacks only in an
 * Olympiad match. Run with {@code tests/run_skill_checks.py}.
 */
public class PhantomSkillChecksTest
{
	private static int _passed;
	private static int _failed;

	private static void expect(int skillId, boolean normal, boolean olympiad)
	{
		final Skill skill = SkillData.getInstance().getSkill(skillId, 1);
		if (skill == null)
		{
			_failed++;
			System.out.println("FAIL skill " + skillId + " missing from the datapack");
			return;
		}
		final boolean gotNormal = PhantomSkillChecks.isFallbackCandidate(skill);
		final boolean gotOlympiad = PhantomSkillChecks.isFallbackCandidate(skill, true);
		if ((gotNormal == normal) && (gotOlympiad == olympiad))
		{
			_passed++;
		}
		else
		{
			_failed++;
			System.out.println("FAIL " + skill.getName() + " (" + skillId + "): normal " + gotNormal + ", Olympiad " + gotOlympiad);
		}
	}

	public static void main(String[] args) throws Exception
	{
		ServerConfig.DATAPACK_ROOT = new File(args[0]);
		Class.forName("handlers.EffectMasterHandler").getMethod("main", String[].class).invoke(null, (Object) new String[0]);
		FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER = true;

		expect(1177, true, true); // Wind Strike
		expect(1184, true, true); // Ice Bolt
		expect(56, true, true); // Power Shot
		expect(16, true, true); // Mortal Blow
		expect(1339, true, true); // Fire Vortex
		expect(36, false, true); // Whirlwind: aura, Olympiad only
		expect(1296, false, true); // Rain of Fire: area, Olympiad only
		expect(28, false, false); // Aggression: taunt
		expect(18, false, false); // Aura of Hate
		expect(1069, false, false); // Sleep
		expect(1056, false, false); // Cancellation: no damage
		expect(1285, false, false); // Seed of Fire: no damage
		expect(1015, false, false); // Battle Heal
		expect(1016, false, false); // Resurrection
		expect(312, false, false); // Vicious Stance: toggle
		expect(271, false, false); // Dance of the Warrior
		expect(254, false, false); // Spoil: owned by the spoil routine
		expect(42, false, false); // Sweeper

		System.out.println("Skill checks: " + _passed + "/" + (_passed + _failed) + " checks passed");
		if (_failed > 0)
		{
			System.exit(1);
		}
	}
}
