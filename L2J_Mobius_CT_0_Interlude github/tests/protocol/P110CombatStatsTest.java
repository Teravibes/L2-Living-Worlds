package org.l2jmobius.gameserver.network;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import org.l2jmobius.commons.network.ResourcePool;
import org.l2jmobius.commons.network.internal.ArrayPacketBuffer;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.custom.ClassBalanceConfig;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.appearance.PlayerAppearance;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.stats.Formulas;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.model.stats.functions.AbstractFunction;
import org.l2jmobius.gameserver.model.stats.functions.FuncAdd;
import org.l2jmobius.gameserver.network.protocol.classic110.P110ActorPackets;
import org.l2jmobius.gameserver.network.serverpackets.SkillCoolTime;
import org.l2jmobius.gameserver.network.serverpackets.UserInfo;
import org.l2jmobius.gameserver.util.DocumentItem;

/** The newer gear's combat stats on two detached players: absent is today's number, present is upstream's. Also casting by the shown id. */
public final class P110CombatStatsTest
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
	
	static void add(Creature c, Stat stat, double value)
	{
		c.addStatFunc(new FuncAdd(stat, 30, GEAR, value, null));
	}
	
	static void bare()
	{
		a.removeStatsOwner(GEAR);
		t.removeStatsOwner(GEAR);
	}
	
	static Skill skill(int id, int shownId, Object... fields)
	{
		final var set = new StatSet();
		set.set("skill_id", id);
		set.set("level", 1);
		set.set(".level", 1);
		set.set("name", "fixture" + id);
		set.set("operateType", "A1");
		set.set("power", 1000);
		if (shownId != id)
		{
			set.set("displayId", shownId);
		}
		for (int i = 0; i < fields.length; i += 2)
		{
			set.set((String) fields[i], String.valueOf(fields[i + 1]));
		}
		return new Skill(set);
	}
	
	static Player player(int objectId) throws Exception
	{
		final var ctor = Player.class.getDeclaredConstructor(int.class, PlayerTemplate.class, String.class, PlayerAppearance.class);
		ctor.setAccessible(true);
		final Player p = ctor.newInstance(objectId, a.getTemplate(), "other", new PlayerAppearance((byte) 1, (byte) 2, (byte) 3, true));
		p.setBaseClass(57);
		return p;
	}
	
	static void formulas() throws Exception
	{
		final Skill phys = skill(9001, 9001, "isMagic", 0);
		final Skill magic = skill(9002, 9002, "isMagic", 1);
		final boolean side = !a.isBehind(t) && !a.isInFrontOf(t);
		final double proximity = a.isBehind(t) ? 1.2 : side ? 1.1 : 1;
		
		// Absent: the formulas as they were, written out.
		final double physToday = Formulas.calcPhysDam(a, t, phys, (byte) 0, false, true);
		near(physToday, a.calcStat(Stat.PHYSICAL_SKILL_POWER, (76 * ((a.getPAtk(t) * 2) + 1000) * proximity) / t.getPDef(a) * Formulas.calcAttackTraitBonus(a, t), null, null) * Formulas.calcAttributeBonus(a, t, phys), "physical skill, no stats");
		final double magicToday = Formulas.calcMagicDam(a, t, magic, (byte) 0, true, false, false);
		near(magicToday, (91 * Math.sqrt(a.getMAtk(t, magic) * 2) / t.getMDef(a, magic)) * 1000 * 1, "magic, no stats");
		final double blowToday = Formulas.calcBlowDamage(a, t, phys, (byte) 0, true);
		
		add(a, Stat.SKILL_POWER_ADD, 100);
		near(Formulas.calcMagicDam(a, t, magic, (byte) 0, true, false, false), magicToday * 1.1, "skillPowerAdd magic");
		near(Formulas.calcBlowDamage(a, t, phys, (byte) 0, true), blowToday * ((1100 + (a.getPAtk(t) * 1.458)) / (1000 + (a.getPAtk(t) * 1.458))), "skillPowerAdd blow");
		near(Formulas.calcPhysDam(a, t, phys, (byte) 0, false, true), physToday * ((1100 + (a.getPAtk(t) * 2)) / (1000 + (a.getPAtk(t) * 2))), "skillPowerAdd physical");
		bare();
		
		add(a, Stat.SHOTS_BONUS, 0.2);
		near(Formulas.calcPhysDam(a, t, phys, (byte) 0, false, true), physToday * 1.2, "shotsBonus soulshot");
		near(Formulas.calcMagicDam(a, t, magic, (byte) 0, true, false, false), magicToday * 1.2, "shotsBonus spiritshot");
		near(Formulas.calcBlowDamage(a, t, phys, (byte) 0, true), blowToday * 1.2, "shotsBonus blow");
		near(Formulas.calcMagicDam(a, t, magic, (byte) 0, false, false, false), magicToday / Math.sqrt(2), "shotsBonus without a shot");
		bare();
		
		final double magicCrit = Formulas.calcMagicDam(a, t, magic, (byte) 0, true, false, true);
		add(a, Stat.MAGIC_CRIT_DMG_ADD, 300);
		add(t, Stat.DEFENCE_MAGIC_CRITICAL_DAMAGE_ADD, -100);
		near(Formulas.calcMagicDam(a, t, magic, (byte) 0, true, false, true), magicCrit + 200, "mCritPowerAdd and defMCritDamageAdd");
		near(Formulas.calcMagicDam(a, t, magic, (byte) 0, true, false, false), magicToday, "no flat damage without a critical");
		add(t, Stat.DEFENCE_MAGIC_CRITICAL_DAMAGE_ADD, -900);
		near(Formulas.calcMagicDam(a, t, magic, (byte) 0, true, false, true), magicCrit, "flat magic critical never below zero");
		bare();
		
		final double physCrit = Formulas.calcPhysDam(a, t, phys, (byte) 0, true, true);
		add(a, Stat.PHYSICAL_SKILL_CRIT_DMG, 0.5);
		add(a, Stat.PHYSICAL_SKILL_CRIT_DMG_ADD, 70);
		near(Formulas.calcPhysDam(a, t, phys, (byte) 0, true, true), (physCrit * 1.25) + 70, "physicalSkillCritDmg(+Add)");
		near(Formulas.calcPhysDam(a, t, phys, (byte) 0, false, true), physToday, "not without a critical");
		bare();
		
		final Skill critical = skill(9003, 9003, "isMagic", 0, "baseCritRate", 10);
		add(a, Stat.PHYSICAL_SKILL_CRITICAL_RATE, 100);
		for (int i = 0; i < 200; i++)
		{
			verify(Formulas.calcCrit(a, t, critical), "physicalSkillCriticalRate +100 points always crits");
		}
		add(a, Stat.PHYSICAL_SKILL_CRITICAL_RATE, -1100);
		for (int i = 0; i < 200; i++)
		{
			verify(!Formulas.calcCrit(a, t, critical), "physicalSkillCriticalRate below zero never crits");
		}
		bare();
		
		// Debuff resistance: CON skills count as physical, MEN skills as magic.
		final Skill stun = skill(9004, 9004, "isMagic", 0, "basicProperty", "CON", "activateRate", 50, "isDebuff", true);
		final Skill sleep = skill(9005, 9005, "isMagic", 0, "basicProperty", "MEN", "activateRate", 50, "isDebuff", true);
		final double stunToday = Formulas.calcEffectChance(a, t, stun);
		final double sleepToday = Formulas.calcEffectChance(a, t, sleep);
		add(t, Stat.ABNORMAL_RESIST_PHYSICAL, 10);
		near(Formulas.calcEffectChance(a, t, stun), stunToday - 10, "abnormalResPhysical");
		near(Formulas.calcEffectChance(a, t, sleep), sleepToday, "physical resistance leaves magic debuffs alone");
		bare();
		add(t, Stat.ABNORMAL_RESIST_MAGICAL, 10);
		near(Formulas.calcEffectChance(a, t, sleep), sleepToday - 10, "abnormalResMagical");
		near(Formulas.calcEffectChance(a, t, stun), stunToday, "magic resistance leaves physical debuffs alone");
		bare();
		
		// Magic accuracy and evasion.
		verify((Formulas.magicEvasionFail(0) == 0) && (Formulas.magicEvasionFail(-19) == 0) && (Formulas.magicEvasionFail(-20) == 30) && (Formulas.magicEvasionFail(-25) == 60) && (Formulas.magicEvasionFail(-30) == 90) && (Formulas.magicEvasionFail(-35) == 100), "upstream's steps");
		add(t, Stat.MAGIC_EVASION_RATE, 50);
		for (int i = 0; i < 200; i++)
		{
			verify(!Formulas.calcMagicSuccess(a, t, magic), "mEvas 50 above always evades");
		}
		add(a, Stat.ACCURACY_MAGIC, 50);
		int landed = 0;
		for (int i = 0; i < 200; i++)
		{
			landed += Formulas.calcMagicSuccess(a, t, magic) ? 1 : 0;
		}
		verify(landed > 180, "accMagic offsets mEvas: " + landed);
		bare();
		
		// Damage taken and drain.
		near(Formulas.damageTaken(t, a, 500, false, null), 500, "no pvpDamageTaken");
		t.setCurrentHp(t.getMaxHp());
		add(t, Stat.PVP_DAMAGE_TAKEN, -0.1);
		near(Formulas.damageTaken(t, a, 500, false, null), 450, "pvpDamageTaken");
		near(Formulas.damageTaken(t, a, 50, true, null), 45, "pvpDamageTaken over time");
		near(Formulas.damageTaken(t, t, 500, false, null), 500, "own damage untouched");
		add(t, Stat.PVP_DAMAGE_TAKEN, -5);
		near(Formulas.damageTaken(t, a, 500, false, null), 100, "never below 0.2");
		bare();
		
		near(Formulas.drainPercent(a, 8), 8, "no drain stats");
		add(a, Stat.ABSORB_DAMAGE_PERCENT, 5);
		near(Formulas.drainPercent(a, 5), 5, "drain without a chance always happens");
		final Object item = new Object();
		a.addStatFunc(new FuncAdd(Stat.ABSORB_DAMAGE_PERCENT, 30, item, 3, null));
		final AbstractFunction chance = new FuncAdd(Stat.ABSORB_DAMAGE_CHANCE, 30, item, 0, null);
		a.addStatFunc(chance);
		near(Formulas.drainPercent(a, 8), 5, "chance 0: only the drain without a chance");
		a.removeStatsOwner(item);
		a.addStatFunc(new FuncAdd(Stat.ABSORB_DAMAGE_PERCENT, 30, item, 3, null));
		a.addStatFunc(new FuncAdd(Stat.ABSORB_DAMAGE_CHANCE, 30, item, 100, null));
		near(Formulas.drainPercent(a, 8), 8, "chance 100");
		a.removeStatsOwner(item);
		bare();
	}
	
	/** Reflect and drain defence sit inside the normal hit itself. */
	static void hit() throws Exception
	{
		for (Player p : new Player[]
		{
			a,
			t
		})
		{
			p.getStatus().disableRegeneration();
			final var region = WorldObject.class.getDeclaredField("_worldRegion");
			region.setAccessible(true);
			region.set(p, org.l2jmobius.gameserver.model.World.getInstance().getRegion(p));
		}
		add(t, Stat.REFLECT_DAMAGE_PERCENT, 50);
		add(a, Stat.ABSORB_DAMAGE_PERCENT, 50);
		near(hitOnce(), 50, "today: 50 HP, 20 reflected back, 20 drained");
		add(a, Stat.REFLECT_DAMAGE_PERCENT_DEFENSE, 20);
		near(hitOnce(), 58, "reflectDamDef takes 20 points off 50");
		add(t, Stat.ABSORB_DAMAGE_DEFENCE, -0.5);
		near(hitOnce(), 48, "absorbDamDefence halves the drain");
		bare();
	}
	
	/** One 40 damage hit by a player at 50 HP; @return its HP after. */
	static double hitOnce()
	{
		a.setCurrentCp(0);
		a.setCurrentHp(50);
		t.setCurrentCp(0);
		t.setCurrentHp(t.getMaxHp());
		a.onHitTimer(t, 40, false, false, (byte) 0, false, false);
		verify(t.getCurrentHp() < t.getMaxHp(), "the hit landed");
		return a.getCurrentHp();
	}
	
	static void items() throws Exception
	{
		verify(Stat.valueOfXml("moveSpeed") == Stat.MOVE_SPEED, "moveSpeed is run speed");
		final File file = Files.createTempFile("gear", ".xml").toFile();
		file.deleteOnExit();
		Files.writeString(file.toPath(), "<?xml version=\"1.0\" encoding=\"UTF-8\"?><list><item id=\"99001\" name=\"fixture\" type=\"Armor\"><set name=\"bodypart\" val=\"chest\" /><stats><stat type=\"pAtk\">40</stat><stat type=\"accMagic\">3</stat><stat type=\"moveSpeed\">7</stat></stats></item></list>");
		final DocumentItem document = new DocumentItem(file);
		document.parse();
		final ItemTemplate armor = document.getItemList().get(0);
		final var funcs = armor.getStatFuncs(null, a);
		double speed = 0;
		int found = 0;
		for (AbstractFunction function : funcs)
		{
			if ((function.getStat() == Stat.POWER_ATTACK) || (function.getStat() == Stat.ACCURACY_MAGIC) || (function.getStat() == Stat.MOVE_SPEED))
			{
				verify(function instanceof FuncAdd, "armor adds " + function.getStat());
				found++;
				speed += function.getStat() == Stat.MOVE_SPEED ? function.calc(a, null, null, 0) : 0;
			}
		}
		verify((found == 3) && (speed == 7), "armor carries the three stats: " + found);
	}
	
	static void shownId() throws Exception
	{
		final Skill own = skill(9100, 9200);
		final Skill twinA = skill(9101, 9201);
		final Skill twinB = skill(9102, 9201);
		final Skill plain = skill(9200 + 1, 9201);
		verify(Player.onlyShownAs(List.of(own, twinA), 9200) == own, "one skill shown under the id");
		verify(Player.onlyShownAs(List.of(twinA, twinB), 9201) == null, "two shown under one id: neither");
		verify(Player.onlyShownAs(List.of(own), 9999) == null, "unknown id");
		a.addSkill(own);
		a.addSkill(twinA);
		a.addSkill(twinB);
		verify(a.getShownSkill(9100) == own, "by its own id");
		verify(a.getShownSkill(9200) == own, "by the shown id");
		verify(a.getShownSkill(9201) == null, "ambiguous shown id");
		a.addSkill(plain);
		verify(a.getShownSkill(9201) == plain, "an id the player has is that skill");
		
		a.addTimeStamp(own, 60000);
		final var buffer = new ArrayPacketBuffer(new ResourcePool(), P110CombatStatsTest.class);
		new SkillCoolTime(a).writeImpl(null, buffer);
		verify((buffer.readInt(1) == 1) && (buffer.readInt(5) == 9200), "reuse is shown under the shown id: " + buffer.readInt(5));
	}
	
	static void window() throws Exception
	{
		verify(magicBonuses()[0] == 0 && magicBonuses()[1] == 0, "nothing worn: zeros as before");
		add(a, Stat.MAGIC_EVASION_RATE, 5);
		add(a, Stat.ACCURACY_MAGIC, 3);
		verify(magicBonuses()[0] == 5 && magicBonuses()[1] == 3, "magic evasion and accuracy");
		bare();
	}
	
	/** The STATS block of the Classic UserInfo: magic evasion and magic accuracy. */
	static int[] magicBonuses() throws Exception
	{
		final var b = new ArrayPacketBuffer(new ResourcePool(), P110CombatStatsTest.class);
		P110ActorPackets.write(new UserInfo(a), null, b);
		int position = 18;
		for (int block = 0; block < 7; block++)
		{
			position += b.readShort(position);
		}
		verify(b.readShort(position) == 56, "not at the STATS block");
		return new int[]
		{
			b.readInt(position + 40),
			b.readInt(position + 48)
		};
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
			t = player(0x12000012);
			
			formulas();
			items();
			shownId();
			window();
			hit();
			System.out.println("P110CombatStatsTest ok, " + checks + " checks");
		}
		finally
		{
			pool.shutdownNow();
		}
		System.exit(0);
	}
}
