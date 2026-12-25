package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Arrays;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.GeoEngineConfig;
import org.l2jmobius.gameserver.fermata.companion.wire.FlyToLocation;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.geodata.regions.Region;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.holders.creature.EffectList;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.actor.stat.NpcStat;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.effects.EffectFlag;
import org.l2jmobius.gameserver.model.skill.AbnormalType;
import org.l2jmobius.gameserver.model.skill.AbnormalVisualEffect;
import org.l2jmobius.gameserver.model.skill.EffectScope;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.stats.Formulas;
import org.l2jmobius.gameserver.model.stats.TraitType;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

import handlers.skill.effects.AttackTrait;
import handlers.skill.effects.DefenceTrait;
import handlers.skill.effects.DispelBySlot;
import handlers.skill.effects.KnockBack;
import handlers.skill.effects.Stun;

/** Knock back and knock down on creatures without a world, and a push over two geodata blocks built here (a flat floor with a wall). */
public final class P110KnockDownTest
{
	private static int checks;

	private static void check(boolean ok, String why)
	{
		checks++;
		if (!ok)
		{
			throw new AssertionError(why);
		}
	}

	/** A monster that lives nowhere: real effect list, stats, flags and looks; everything that needs the world is recorded or dropped. */
	private static class Dummy extends Monster
	{
		int x;
		int y;
		int stunned;
		boolean raid;
		boolean invul;
		ServerPacket flight;

		Dummy()
		{
			super(null);
		}

		@Override public int getX() { return x; }
		@Override public int getY() { return y; }
		@Override public int getZ() { return 0; }
		@Override public void setXYZ(int nx, int ny, int nz) { x = nx; y = ny; }
		@Override public boolean isRaid() { return raid; }
		@Override public boolean isRaidMinion() { return false; }
		@Override public boolean isInvul() { return invul; }
		@Override public boolean isDead() { return false; }
		@Override public org.l2jmobius.gameserver.model.item.Weapon getActiveWeaponItem() { return null; }
		@Override public org.l2jmobius.gameserver.model.item.instance.Item getActiveWeaponInstance() { return null; }
		@Override public org.l2jmobius.gameserver.model.actor.status.AttackableStatus getStatus() { return (org.l2jmobius.gameserver.model.actor.status.AttackableStatus) super.getStatus(); }
		@Override public boolean isFlying() { return false; }
		@Override public boolean isMonster() { return true; }
		@Override public int getInstanceId() { return 0; }
		@Override public int getLevel() { return 80; }
		@Override public int getObjectId() { return 7; }
		@Override public boolean isInsideZone(org.l2jmobius.gameserver.model.zone.ZoneId zone) { return false; }
		@Override public void startStunning() { stunned++; }
		@Override public void stopStunning(boolean removeEffects) { stunned--; }
		@Override public void updateAbnormalEffect() { }
		@Override public void broadcastPacket(ServerPacket packet) { if (packet instanceof FlyToLocation) { flight = packet; } }
		@Override public void revalidateZone(boolean force) { }
		@Override public void stopMove(org.l2jmobius.gameserver.model.Location loc) { }
		@Override public void setHeading(int heading) { }
		@Override public void addBuffInfoTime(org.l2jmobius.gameserver.model.skill.BuffInfo info) { }
		@Override public void removeBuffInfoTime(org.l2jmobius.gameserver.model.skill.BuffInfo info) { }
	}

	private static Object allocate(Class<?> type) throws Exception
	{
		final java.lang.reflect.Field f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
		f.setAccessible(true);
		return ((sun.misc.Unsafe) f.get(null)).allocateInstance(type);
	}

	private static void field(Object o, Class<?> owner, String name, Object value) throws Exception
	{
		final java.lang.reflect.Field f = owner.getDeclaredField(name);
		f.setAccessible(true);
		f.set(o, value);
	}

	private static Dummy dummy(int x, int y) throws Exception
	{
		final Dummy d = (Dummy) allocate(Dummy.class);
		field(d, Creature.class, "_effectList", new EffectList(d));
		field(d, Creature.class, "_stat", new NpcStat(d));
		field(d, Creature.class, "_invulAgainst", new java.util.HashMap<>());
		field(d, Creature.class, "_calculators", new org.l2jmobius.gameserver.model.stats.Calculator[org.l2jmobius.gameserver.model.stats.Stat.NUM_STATS]);
		field(d, Creature.class, "_status", new org.l2jmobius.gameserver.model.actor.status.AttackableStatus(d));
		field(d, Creature.class, "_disabledSkills", new java.util.concurrent.ConcurrentHashMap<>());
		field(d, Creature.class, "_reuseTimeStampsSkills", new java.util.concurrent.ConcurrentHashMap<>());
		field(d, Creature.class, "_template", allocate(org.l2jmobius.gameserver.model.actor.templates.NpcTemplate.class));
		field(d, Creature.class, "_skills", new java.util.concurrent.ConcurrentHashMap<>());
		d.x = x;
		d.y = y;
		field(d.getStatus(), org.l2jmobius.gameserver.model.actor.status.CreatureStatus.class, "_currentHp", 100.0);
		return d;
	}

	private static AbstractEffect effect(java.util.function.BiFunction<StatSet, StatSet, AbstractEffect> make, String name, String... params)
	{
		final StatSet set = new StatSet();
		set.set("name", name);
		final StatSet p = new StatSet();
		for (int i = 0; i < params.length; i += 2)
		{
			p.set(params[i], params[i + 1]);
		}
		return make.apply(set, p);
	}

	private static Skill skill(int id, String abnormalType, AbstractEffect... effects)
	{
		final StatSet set = new StatSet();
		set.set("skill_id", id);
		set.set("level", 1);
		set.set("name", "test " + id);
		set.set("operateType", "A2");
		set.set("isDebuff", true);
		set.set("trait", "KNOCKDOWN");
		set.set("abnormalTime", 3);
		set.set("abnormalLevel", 1);
		if (abnormalType != null)
		{
			set.set("abnormalType", abnormalType);
			set.set("abnormalVisualEffect", abnormalType);
		}
		final Skill skill = new Skill(set);
		for (AbstractEffect e : effects)
		{
			skill.addEffect(EffectScope.GENERAL, e);
		}
		return skill;
	}

	private static boolean has(int[] ids, int id)
	{
		return Arrays.stream(ids).anyMatch(i -> i == id);
	}

	/** One region around world 0,0: flat ground at height 0, except the block 512..639 east of it, which is a wall 500 high. */
	private static void ground() throws Exception
	{
		GeoEngineConfig.GEODATA_PATH = Files.createTempDirectory("knock-geo");
		final GeoEngine geo = GeoEngine.getInstance();
		final int wallBlock = (GeoEngine.getGeoX(512) % 2048) / 8;
		final ByteBuffer region = ByteBuffer.allocate(65536 * 3).order(ByteOrder.LITTLE_ENDIAN);
		for (int block = 0; block < 65536; block++)
		{
			region.put((byte) 0).putShort((short) ((block / 256) == wallBlock ? 500 : 0));
		}
		region.flip();
		geo.setRegion(GeoEngine.getGeoX(0) / 2048, GeoEngine.getGeoY(0) / 2048, new Region(region));
	}

	public static void main(String[] args)
	{
		int status = 1;
		try
		{
			run();
			System.out.println("P110KnockDownTest: " + checks + " checks passed");
			status = 0;
		}
		catch (Throwable e)
		{
			e.printStackTrace();
		}
		System.exit(status); // the thread pool would keep a failed run alive
	}

	/** The one skill a knocked down creature may still use on itself: a self cast that dispels KNOCKDOWN. */
	private static void getUp(Dummy caster, Skill wrath, KnockBack down) throws Exception
	{
		final AbstractEffect dispel = effect((s, p) -> new DispelBySlot(null, null, s, p), "DispelBySlot", "dispel", "KNOCKDOWN,9");
		final Skill earring = button(3, "SELF", dispel);
		final Skill onOther = button(4, "ONE", dispel);
		final Skill other = button(5, "SELF", effect((s, p) -> new DispelBySlot(null, null, s, p), "DispelBySlot", "dispel", "STUN,9"));
		final Dummy user = dummy(100, 0);
		check(!user.canGetUpWith(earring), "nothing to get up from");
		wrath.applyEffects(caster, user);
		check(user.isAllSkillsDisabled() && !user.isSkillDisabled(earring) && user.checkDoCastConditions(earring), "usable while only knocked down");
		check(user.isSkillDisabled(other) && !user.checkDoCastConditions(other), "other self skills refused");
		check(user.isSkillDisabled(onOther), "a dispel aimed at someone else refused");

		final Skill stun = skill(6, "STUN", effect((s, p) -> new Stun(null, null, s, p), "Stun"));
		stun.applyEffects(caster, user);
		check(user.isSkillDisabled(earring) && !user.checkDoCastConditions(earring), "refused when also stunned");
		user.getEffectList().stopSkillEffects(org.l2jmobius.gameserver.model.skill.enums.SkillFinishType.REMOVED, AbnormalType.STUN);
		check(!user.isSkillDisabled(earring), "usable again once the stun is off");

		// The real cast: it starts, runs its hit time and lands while the user is still down.
		user.setCastingNow(true);
		user.doCast(earring);
		check(user.isStunned() && user.isCastingNow(), "cast started");
		for (int i = 0; (i < 100) && (user.isStunned() || user.isCastingNow()); i++)
		{
			Thread.sleep(50);
		}
		check(!user.isStunned() && !user.isSkillDisabled(other), "landing it gets the user up: stunned " + user.isStunned() + ", casting " + user.isCastingNow());
	}

	private static Skill button(int id, String targetType, AbstractEffect effect)
	{
		final StatSet set = new StatSet();
		set.set("skill_id", id);
		set.set("level", 1);
		set.set("name", "button " + id);
		set.set("operateType", "A2");
		set.set("targetType", targetType);
		set.set("hitTime", 200);
		set.set("isMagic", 2); // static: the hit time is taken as written, a fixture has no casting speed
		final Skill skill = new Skill(set);
		skill.addEffect(EffectScope.GENERAL, effect);
		return skill;
	}

	private static void run() throws Exception
	{
		ThreadPool.init("./config/");
		org.l2jmobius.gameserver.handler.TargetHandler.getInstance().registerHandler(new handlers.skill.targets.Self());
		ground();

		final KnockBack down = (KnockBack) effect((s, p) -> new KnockBack(null, null, s, p), "KnockBack", "distance", "50", "speed", "400", "knockDown", "true");
		final KnockBack push = (KnockBack) effect((s, p) -> new KnockBack(null, null, s, p), "KnockBack", "distance", "50", "speed", "400");
		check(!down.isInstant() && push.isInstant(), "a knock down lasts, a plain push does not");
		check((down.getEffectFlags() == EffectFlag.STUNNED.getMask()) && (push.getEffectFlags() == EffectFlag.NONE.getMask()), "only the knock down blocks actions");

		final Dummy caster = dummy(0, 0);

		// Traits: same resist and full immunity rules as the other resistances.
		for (TraitType type : new TraitType[] { TraitType.KNOCKBACK, TraitType.KNOCKDOWN, TraitType.PULL })
		{
			final Dummy target = dummy(100, 0);
			final AbstractEffect resist = effect((s, p) -> new DefenceTrait(null, null, s, p), "DefenceTrait", type.name(), "40");
			resist.onStart(caster, target, null);
			check(Math.abs(Formulas.calcGeneralTraitBonus(caster, target, type, false) - 0.6) < 0.001, type + " resist 40");
			final AbstractEffect attack = effect((s, p) -> new AttackTrait(null, null, s, p), "AttackTrait", type.name(), "40");
			attack.onStart(caster, caster, null);
			check(Math.abs(Formulas.calcGeneralTraitBonus(caster, target, type, false) - 1.0) < 0.001, type + " attack 40 against resist 40");
			attack.onExit(caster, caster, null);
			resist.onExit(caster, target, null);
			final AbstractEffect immune = effect((s, p) -> new DefenceTrait(null, null, s, p), "DefenceTrait", type.name(), "100");
			immune.onStart(caster, target, null);
			check(Formulas.calcGeneralTraitBonus(caster, target, type, false) == 0, type + " immunity");
			immune.onExit(caster, target, null);
			check(Formulas.calcGeneralTraitBonus(caster, target, type, false) == 1, type + " back to normal");
		}

		// Knock down on, then off by DispelBySlot.
		final Skill wrath = skill(1, "KNOCKDOWN", down);
		final Dummy target = dummy(100, 0);
		wrath.applyEffects(caster, target);
		check(target.getEffectList().getBuffInfoByAbnormalType(AbnormalType.KNOCKDOWN) != null, "knock down lands");
		check(target.isStunned() && target.isAllSkillsDisabled() && target.isMovementDisabled(), "cannot act");
		check(target.stunned == 1, "stun handling ran (stops attack and cast)");
		check((target.x == 150) && (target.y == 0), "pushed 50 away, got " + target.x + "," + target.y);
		check(target.flight != null, "flight sent");

		// Looks: Interlude sees the stun, Classic sees id 51 and no stun stars.
		check(target.hasAbnormalVisualEffect(AbnormalVisualEffect.KNOCKDOWN), "knock down look on");
		check(target.getAbnormalVisualEffects() == AbnormalVisualEffect.STUN.getMask(), "Interlude mask is the plain stun");
		check(has(P110ActorPackets.effects(target, false), 51) && !has(P110ActorPackets.effects(target, false), 7), "Classic ids " + Arrays.toString(P110ActorPackets.effects(target, false)));
		target.startAbnormalVisualEffect(false, AbnormalVisualEffect.STUN);
		check(has(P110ActorPackets.effects(target, false), 51) && has(P110ActorPackets.effects(target, false), 7), "a real stun keeps its own look");
		target.stopAbnormalVisualEffect(false, AbnormalVisualEffect.STUN);

		// Classic flight body: 0xD4, ids, destination, origin, push-down type 7, speed. Interlude: 0xC5 and THROW_HORIZONTAL.
		final byte[] classic = body((FlyToLocation) target.flight, true);
		check((classic.length == 45) && ((classic[0] & 0xFF) == 0xD4) && (le(classic, 5) == 150) && (le(classic, 17) == 100) && (le(classic, 29) == 7) && (le(classic, 33) == 400), "Classic flight " + Arrays.toString(classic));
		final byte[] interlude = body((FlyToLocation) target.flight, false);
		check((interlude.length == 33) && ((interlude[0] & 0xFF) == 0xC5) && (le(interlude, 29) == 1), "Interlude flight " + Arrays.toString(interlude));

		// No second push while down.
		push.onStart(caster, target, wrath);
		check(target.x == 150, "no stacked push");

		final AbstractEffect dispel = effect((s, p) -> new DispelBySlot(null, null, s, p), "DispelBySlot", "dispel", "KNOCKDOWN,9");
		dispel.onStart(target, target, null);
		check(!target.isStunned() && (target.stunned == 0), "action block off");
		check(target.getAbnormalVisualEffects() == 0 && !target.hasAbnormalVisualEffect(AbnormalVisualEffect.KNOCKDOWN), "look off");

		getUp(caster, wrath, down);

		// The wall: the block at x 512 is not entered.
		final Dummy walled = dummy(480, 0);
		push.onStart(dummy(400, 0), walled, wrath);
		check((walled.x > 480) && (walled.x < 512), "stops at the wall, got " + walled.x);

		// Immune targets are neither pushed nor knocked down.
		for (boolean raid : new boolean[] { true, false })
		{
			final Dummy immune = dummy(100, 0);
			immune.raid = raid;
			immune.invul = !raid;
			check(!down.canStart(caster, immune, wrath), "immune: cannot start");
			push.onStart(caster, immune, wrath);
			check(immune.x == 100, "immune: not pushed");
		}
		final Dummy boss = dummy(100, 0);
		boss.raid = true;
		skill(2, "KNOCKDOWN", down, effect((s, p) -> new DefenceTrait(null, null, s, p), "DefenceTrait", "SLEEP", "100")).applyEffects(caster, boss);
		check(!boss.isStunned() && !boss.hasAbnormalVisualEffect(AbnormalVisualEffect.KNOCKDOWN) && (boss.x == 100), "raid with another effect on the skill is not shown lying down");

	}

	/** The packet as that client would get it, through the real writer, without the 2 byte frame header. */
	private static byte[] body(FlyToLocation flight, boolean classic) throws Exception
	{
		final Class<?> fixtures = Class.forName("org.l2jmobius.gameserver.network.InterludeWireFixtures");
		final java.lang.reflect.Method make = fixtures.getDeclaredMethod("client");
		make.setAccessible(true);
		final GameClient client = (GameClient) make.invoke(null);
		if (classic)
		{
			check(client.selectProtocolProfile(ProtocolProfile.CLASSIC_110), "classic session");
		}
		final java.lang.reflect.Method wire = fixtures.getDeclaredMethod("wire", ServerPacket.class, GameClient.class, boolean.class);
		wire.setAccessible(true);
		final byte[] frame = (byte[]) wire.invoke(null, flight, client, false);
		return Arrays.copyOfRange(frame, 2, frame.length);
	}

	private static int le(byte[] data, int at)
	{
		return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getInt(at);
	}
}
