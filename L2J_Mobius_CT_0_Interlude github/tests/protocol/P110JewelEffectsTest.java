package org.l2jmobius.gameserver.network;

import java.lang.reflect.Method;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.custom.ClassBalanceConfig;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.appearance.PlayerAppearance;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.EffectScope;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.stats.Formulas;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.model.stats.functions.FuncAdd;

import handlers.skill.effects.AbsorbDamage;

/** The jewels' own effects on two detached players: the AbsorbDamage shield, the soulshot / spiritshot split and ignoreInvul. */
public final class P110JewelEffectsTest
{
	static int checks;
	static Player a;
	static Player t;
	static final Object GEAR = new Object();
	
	static void verify(boolean ok, String message)
	{
		checks++;
		if (!ok)
		{
			throw new AssertionError(message);
		}
	}
	
	static void near(double actual, double expected, String message)
	{
		verify(Math.abs(actual - expected) < (1e-9 * Math.max(1, Math.abs(expected))), message + ": " + actual + " expected " + expected);
	}
	
	static Skill skill(int id, Object... fields)
	{
		final var set = new StatSet();
		set.set("skill_id", id);
		set.set("level", 1);
		set.set(".level", 1);
		set.set("name", "fixture" + id);
		set.set("operateType", "A2");
		set.set("targetType", "SELF");
		set.set("power", 1000);
		for (int i = 0; i < fields.length; i += 2)
		{
			set.set((String) fields[i], String.valueOf(fields[i + 1]));
		}
		return new Skill(set);
	}
	
	static void shots()
	{
		final Skill phys = skill(9001, "isMagic", 0);
		final Skill magic = skill(9002, "isMagic", 1);
		final double soul = Formulas.calcPhysDam(a, t, phys, (byte) 0, false, true);
		final double spirit = Formulas.calcMagicDam(a, t, magic, (byte) 0, true, false, false);
		
		a.addStatFunc(new FuncAdd(Stat.SOULSHOTS_BONUS, 30, GEAR, 0.2, null));
		near(Formulas.calcPhysDam(a, t, phys, (byte) 0, false, true), soul * 1.2, "soulshotsBonus on a soulshot");
		near(Formulas.calcMagicDam(a, t, magic, (byte) 0, true, false, false), spirit, "soulshotsBonus leaves spiritshots alone");
		a.removeStatsOwner(GEAR);
		
		a.addStatFunc(new FuncAdd(Stat.SPIRITSHOTS_BONUS, 30, GEAR, 0.2, null));
		near(Formulas.calcMagicDam(a, t, magic, (byte) 0, true, false, false), spirit * 1.2, "spiritshotsBonus on a spiritshot");
		near(Formulas.calcPhysDam(a, t, phys, (byte) 0, false, true), soul, "spiritshotsBonus leaves soulshots alone");
		a.addStatFunc(new FuncAdd(Stat.SHOTS_BONUS, 30, GEAR, 0.1, null));
		near(Formulas.shotsBonus(a, true), 1.1 * 1.2, "shotsBonus still covers both, on top");
		near(Formulas.shotsBonus(a, false), 1.1, "shotsBonus alone on a soulshot");
		a.removeStatsOwner(GEAR);
	}
	
	static BuffInfo wear(Skill shield, double amount)
	{
		final var set = new StatSet();
		set.set("name", "AbsorbDamage");
		final var params = new StatSet();
		params.set("damage", amount);
		final BuffInfo info = new BuffInfo(t, t, shield);
		info.addEffect(new AbsorbDamage(null, null, set, params));
		t.getEffectList().add(info);
		return info;
	}
	
	/** One hit on full HP and the given CP; @return the CP and HP it cost together. */
	static double hit(Creature by, double damage, double cp, boolean isDOT)
	{
		t.setCurrentCp(cp);
		t.setCurrentHp(t.getMaxHp());
		final double before = t.getCurrentCp() + t.getCurrentHp();
		t.reduceCurrentHp(damage, by, true, isDOT, null);
		return before - t.getCurrentCp() - t.getCurrentHp();
	}
	
	static void shield()
	{
		final Skill shield = skill(9100);
		near(hit(a, 40, 0, false), 40, "no shield");
		
		wear(shield, 100);
		near(hit(a, 30, 0, false), 0, "partial");
		near(hit(a, 40, 0, false), 0, "second hit, from the same shield");
		near(hit(a, 30, 0, false), 0, "exactly what is left");
		verify(!t.getEffectList().isAffectedBySkill(9100), "used up: the effect ends");
		near(hit(a, 40, 0, false), 40, "gone");
		
		wear(shield, 25);
		near(hit(a, 40, 50, false), 15, "more than the shield: the rest gets through");
		near(t.getCurrentHp(), t.getMaxHp(), "and CP takes it first, as ever");
		verify(!t.getEffectList().isAffectedBySkill(9100), "used up by one hit");
		
		wear(shield, 100);
		near(hit(a, 40, 0, true), 40, "damage over time passes the shield");
		near(hit(t, 40, 0, false), 0, "any direct damage counts, not only a player's");
		t.getEffectList().stopSkillEffects(org.l2jmobius.gameserver.model.skill.enums.SkillFinishType.NORMAL, 9100); // time out
		near(hit(a, 40, 0, false), 40, "time ran out");
		
		wear(shield, 10);
		wear(shield, 100);
		near(hit(a, 60, 0, false), 0, "a recast is a full new shield");
		t.getEffectList().stopSkillEffects(org.l2jmobius.gameserver.model.skill.enums.SkillFinishType.NORMAL, 9100);
	}
	
	/** A hostile skill does nothing to an invulnerable target unless it is marked ignoreInvul (removing the invulnerability). */
	static void invulnerable()
	{
		final int[] landed = new int[1];
		t.setInvul(true);
		for (boolean ignore : new boolean[]
		{
			false,
			true
		})
		{
			final Skill removal = skill(9200, "operateType", "A1", "targetType", "ONE", "effectPoint", -100, "ignoreInvul", ignore);
			final var set = new StatSet();
			set.set("name", "fixture");
			removal.addEffect(EffectScope.GENERAL, new AbstractEffect(null, null, set, new StatSet())
			{
				@Override
				public boolean isInstant()
				{
					return true;
				}
				
				@Override
				public void onStart(Creature effector, Creature effected, Skill cast)
				{
					landed[0]++;
				}
			});
			removal.applyEffects(a, t, false, false, true, 0);
			verify(landed[0] == (ignore ? 1 : 0), "ignoreInvul " + ignore);
		}
		t.setInvul(false);
	}
	
	public static void main(String[] args) throws Exception
	{
		final var pf = ThreadPool.class.getDeclaredField("SCHEDULED_POOL");
		pf.setAccessible(true);
		final var pool = new ScheduledThreadPoolExecutor(1);
		pf.set(null, pool);
		try
		{
			final Method factory = Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");
			factory.setAccessible(true);
			a = (Player) factory.invoke(null);
			ClassBalanceConfig.load("config");
			PlayerConfig.RANDOMIZE_PHYSICAL_SKILL_DAMAGE = false;
			PlayerConfig.RANDOMIZE_MAGICAL_SKILL_DAMAGE = false;
			PlayerConfig.ALT_GAME_MAGICFAILURES = false;
			final var ctor = Player.class.getDeclaredConstructor(int.class, PlayerTemplate.class, String.class, PlayerAppearance.class);
			ctor.setAccessible(true);
			t = ctor.newInstance(0x12000012, a.getTemplate(), "other", new PlayerAppearance((byte) 1, (byte) 2, (byte) 3, true));
			t.setBaseClass(57);
			t.getStatus().disableRegeneration();
			final var region = WorldObject.class.getDeclaredField("_worldRegion");
			region.setAccessible(true);
			region.set(t, org.l2jmobius.gameserver.model.World.getInstance().getRegion(t));
			
			shots();
			shield();
			invulnerable();
			System.out.println("P110JewelEffectsTest ok, " + checks + " checks");
		}
		finally
		{
			pool.shutdownNow();
		}
		System.exit(0);
	}
}
