/*
 * Copyright (c) 2013 L2jMobius
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package modules.combatrecorder;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.zip.GZIPOutputStream;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.managers.PhantomCombatActions;
import org.l2jmobius.gameserver.managers.PhantomCombatPolicy;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Attackable;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.conditions.Condition;
import org.l2jmobius.gameserver.model.conditions.ConditionLogicAnd;
import org.l2jmobius.gameserver.model.conditions.ConditionLogicNot;
import org.l2jmobius.gameserver.model.conditions.ConditionLogicOr;
import org.l2jmobius.gameserver.model.conditions.ConditionPlayerCallPc;
import org.l2jmobius.gameserver.model.conditions.ConditionPlayerCanCreateBase;
import org.l2jmobius.gameserver.model.conditions.ConditionPlayerCanCreateOutpost;
import org.l2jmobius.gameserver.model.conditions.ConditionPlayerCanResurrect;
import org.l2jmobius.gameserver.model.conditions.ConditionPlayerCanSummon;
import org.l2jmobius.gameserver.model.conditions.ConditionPlayerCanSummonSiegeGolem;
import org.l2jmobius.gameserver.model.conditions.ConditionPlayerCanSweep;
import org.l2jmobius.gameserver.model.conditions.ConditionPlayerCanTakeCastle;
import org.l2jmobius.gameserver.model.conditions.ConditionTargetMyPartyExceptMe;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureAttack;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDeath;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureSkillUse;
import org.l2jmobius.gameserver.model.events.holders.actor.player.OnPlayerMoveRequest;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.item.Armor;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.holders.SkillHolder;
import org.l2jmobius.gameserver.model.skill.targets.TargetType;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.modules.GameModule;
import org.l2jmobius.gameserver.modules.ModuleContext;
import org.l2jmobius.gameserver.taskmanagers.AutoPotionTaskManager;

/**
 * Combat recorder: writes what real players do in fights, the situation they were in and what happened next, to
 * compressed files under log/combat-recordings. The files are the training data for a future learned combat helper for
 * hot bots. Off by default. Only real players are recorded; every bot, autopilot character and party companion is
 * skipped. No account names, character names or chat are written: players appear as random looking ids.
 * <p>
 * Record types (one JSON object per line, field "r"):
 * <ul>
 * <li>head: schema version and the recording's install id, at the start of every file</li>
 * <li>act: a player decision (skill, attack start, item skill such as a potion, move click) with the state before it and the options it had</li>
 * <li>tick: a once a second look during a fight, with what the player was busy doing (casting, attacking, moving, disabled or free)</li>
 * <li>out: what happened in the seconds after an act (damage dealt and taken, kills, death, HP and MP change)</li>
 * <li>fight: a summary when a fight ends (time, damage, kills, death, experience gained)</li>
 * <li>stats: written and dropped record counts, every few minutes</li>
 * </ul>
 * The decision schema is described in MODULE.md. Bump SCHEMA when a field changes meaning.
 */
public class CombatRecorderModule implements GameModule
{
	private static final Logger LOGGER = Logger.getLogger(CombatRecorderModule.class.getName());
	private static final String SCHEMA = "combat-recorder/5";
	private static final String MODULE_VERSION = "0.1.5";
	private static final Path DIR = Paths.get("log", "combat-recordings");
	private static final int HISTORY = 6;
	private static final int MAX_NEAR_MONSTERS = 12;
	private static final int MAX_NEAR_PLAYERS = 6;
	private static final long ATTACK_REPEAT_MS = 3000; // a new swing on the same target within this is the same attack decision
	private static final long MOVE_REPEAT_MS = 500; // move clicks closer together than this are one decision
	private static final long SKILL_FIGHT_GRACE_MS = 1500;

	// Settings (module.ini).
	private static int _nearRadius;
	private static long _fightTimeoutMs;
	private static long _outcomeMs;
	private static long _maxFileBytes;
	private static long _maxTotalBytes;
	private static boolean _recordTown;
	private static boolean _recordGms;

	private static final Map<Integer, Rec> RECS = new ConcurrentHashMap<>();
	/** Item skill id to the item it comes from, and whether that item is a herb (used by itself on pick up). */
	private static final Map<Integer, Integer> ITEM_OF_SKILL = new ConcurrentHashMap<>();
	private static final Map<Integer, Boolean> HERB_SKILL = new ConcurrentHashMap<>();
	private static final BlockingQueue<String> QUEUE = new LinkedBlockingQueue<>(5000); // about 10 MB at most
	/** Entity ids: object id to a short salted id, the same for the whole server run. */
	private static final Map<Integer, String> EIDS = new ConcurrentHashMap<>();
	/** The recordings folder is full: nothing is captured until files are removed. */
	private static volatile boolean _full;
	private static String _gameVersion = "unknown";
	private static long _jarTime;
	private static final AtomicLong WRITTEN = new AtomicLong();
	private static final AtomicLong DROPPED = new AtomicLong();
	private static final AtomicLong FIGHTS = new AtomicLong();
	private static volatile boolean _stopped;
	private static String _installId;
	private static byte[] _salt;
	private static String _serverSession;

	/** One real player's recording state. Every field is guarded by the Rec's own lock. */
	private static final class Rec
	{
		final int objectId;
		final String pid;
		final String session = shortId();
		long seq;
		// Running totals since the player was first seen; outcomes and fights take differences of them.
		double dealt;
		double taken;
		double petDealt;
		int kills;
		int pvpKills;
		int deaths;
		// The current fight (fightId 0: none).
		long fightId;
		long fightStart;
		long lastCombat;
		double fightDealt0;
		double fightTaken0;
		int fightKills0;
		int fightPvpKills0;
		int fightDeaths0;
		long fightExp0;
		int fightActs;
		boolean fightRaid;
		boolean fightPvp;
		final List<Integer> fightNpcs = new ArrayList<>();
		// Recent actions, newest last.
		final ArrayDeque<long[]> history = new ArrayDeque<>(); // {kindCode, id, time, enemy target object id or 0}
		int lastAttackTarget;
		long lastAttackTime;
		long lastMoveTime;
		final List<Pending> pending = new ArrayList<>();

		Rec(int objectId)
		{
			this.objectId = objectId;
			this.pid = pseudonym(objectId);
		}
	}

	/** An act whose outcome is written once its window has passed. */
	private static final class Pending
	{
		long seq;
		long fightId;
		long due;
		double dealt0;
		double taken0;
		double petDealt0;
		int kills0;
		int pvpKills0;
		int deaths0;
		double hp0;
		double mp0;
		double cp0;
		int targetId;
		double targetHp0;
	}

	private static final int K_SKILL = 1;
	private static final int K_ITEM = 2;
	private static final int K_ATTACK = 3;
	private static final int K_MOVE = 4;
	private static final int K_HERB = 5;

	@Override
	public void onEnable(ModuleContext context)
	{
		if (!context.config().getBoolean("Enabled", false))
		{
			return;
		}
		_nearRadius = Math.max(300, context.config().getInt("NearbyRadius", 900));
		_fightTimeoutMs = Math.max(3, context.config().getInt("FightEndSeconds", 8)) * 1000L;
		_outcomeMs = Math.max(1, context.config().getInt("OutcomeSeconds", 5)) * 1000L;
		_maxFileBytes = Math.max(1, context.config().getInt("MaxFileMegabytes", 25)) * 1024L * 1024L;
		_maxTotalBytes = Math.max(10, context.config().getInt("MaxTotalMegabytes", 500)) * 1024L * 1024L;
		_recordTown = context.config().getBoolean("RecordInTown", false);
		_recordGms = context.config().getBoolean("RecordGameMasters", true);
		final long tickMs = Math.max(250, context.config().getInt("TickMilliseconds", 1000));
		try
		{
			loadIdentity();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "Combat recorder: could not set up " + DIR + ", recording stays off.", e);
			return;
		}
		_serverSession = shortId();
		readGameVersion();
		for (ItemTemplate template : ItemData.getInstance().getAllItems())
		{
			if ((template == null) || (template.getSkills() == null))
			{
				continue;
			}
			for (SkillHolder holder : template.getSkills())
			{
				if (holder == null)
				{
					continue;
				}
				ITEM_OF_SKILL.putIfAbsent(holder.getSkillId(), template.getId());
				if (template.hasExImmediateEffect())
				{
					HERB_SKILL.put(holder.getSkillId(), Boolean.TRUE);
				}
			}
		}

		context.events().<OnCreatureSkillUse> onPlayers(EventType.ON_CREATURE_SKILL_USE, CombatRecorderModule::onSkill);
		context.events().<OnCreatureAttack> onPlayers(EventType.ON_CREATURE_ATTACK, CombatRecorderModule::onAttack);
		context.events().<OnPlayerMoveRequest> onGlobal(EventType.ON_PLAYER_MOVE_REQUEST, CombatRecorderModule::onMove);
		context.events().<OnCreatureDeath> onPlayers(EventType.ON_CREATURE_DEATH, CombatRecorderModule::onDeath);
		context.events().<OnCreatureDeath> onMonsters(EventType.ON_CREATURE_DEATH, CombatRecorderModule::onDeath);
		context.damage().addListener(CombatRecorderModule::onDamage);
		ThreadPool.scheduleAtFixedRate(CombatRecorderModule::tick, tickMs, tickMs);
		ThreadPool.scheduleAtFixedRate(CombatRecorderModule::stats, 300000, 300000);

		final Thread writer = new Thread(CombatRecorderModule::writeLoop, "CombatRecorderWriter");
		writer.setDaemon(true);
		writer.start();
		Runtime.getRuntime().addShutdownHook(new Thread(() ->
		{
			_stopped = true;
			try
			{
				writer.join(5000);
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
			}
		}, "CombatRecorderShutdown"));
		LOGGER.info("Combat recorder on: real players' fights are written to " + DIR + ".");
	}

	// ---------------------------------------------------------------------
	// Who is recorded

	/** @return the player if it is a real, connected player that is not driven by any bot logic; otherwise null */
	private static Player human(Creature creature)
	{
		if (_full || (creature == null) || !creature.isPlayer())
		{
			return null;
		}
		final Player player = creature.asPlayer();
		if ((player.getClient() == null) || player.isInOfflineMode() || PhantomManager.getInstance().isPhantom(player))
		{
			return null; // phantoms, living bots, autopilot characters and party companions all live in the phantom map
		}
		if (!_recordGms && player.isGM())
		{
			return null;
		}
		return player;
	}

	private static Player humanOwner(Creature creature)
	{
		if ((creature != null) && creature.isSummon())
		{
			return human(creature.asSummon().getOwner());
		}
		return null;
	}

	private static Rec rec(Player player)
	{
		return RECS.computeIfAbsent(player.getObjectId(), Rec::new);
	}

	private static boolean hostile(Creature target, Player player)
	{
		if ((target == null) || (target == player) || target.isDead())
		{
			return false;
		}
		if (target.isAttackable())
		{
			return true;
		}
		final Player other = target.isSummon() ? target.asSummon().getOwner() : (target.isPlayer() ? target.asPlayer() : null);
		if (other == null)
		{
			return false;
		}
		if (other == player)
		{
			return false; // its own pet
		}
		final Party party = player.getParty();
		if ((party != null) && party.getMembers().contains(other))
		{
			return false;
		}
		if ((player.getClanId() != 0) && (player.getClanId() == other.getClanId()) && !player.isInOlympiadMode())
		{
			return false; // a clan mate (outside an Olympiad game)
		}
		return (player.getAllyId() == 0) || (player.getAllyId() != other.getAllyId()) || player.isInOlympiadMode(); // an alliance mate is a friend
	}

	/** @return the first creature the skill hits that can be an enemy (an area skill's primary target is often the caster), or null */
	private static Creature hostileAmong(java.util.Collection<WorldObject> targets, Player player)
	{
		if (targets == null)
		{
			return null;
		}
		for (WorldObject obj : targets)
		{
			if ((obj != null) && obj.isCreature() && hostile(obj.asCreature(), player))
			{
				return obj.asCreature();
			}
		}
		return null;
	}

	/** @return whether the skill harms its target (damage or a negative effect); buffs, heals and potions do not */
	private static boolean harmful(Skill skill)
	{
		return (skill != null) && (skill.isDamage() || skill.hasNegativeEffect() || skill.isDebuff());
	}

	/** @return whether this action is aimed at an enemy: an attack, or a harmful skill, on a creature that can be one */
	private static boolean enemyAction(int kind, Skill skill, Creature target, Player player)
	{
		if (!hostile(target, player))
		{
			return false;
		}
		return (kind == K_ATTACK) || ((kind == K_SKILL) && harmful(skill));
	}

	/**
	 * @return whether another player (or their pet) is an opponent right now: flagged or red, fighting the player, or met
	 *         where PvP is on (PvP zone, siege, Olympiad, the player itself flagged). A player walked up to, buffed or
	 *         healed is not.
	 */
	private static boolean pvpEnemy(Creature target, Player player)
	{
		if ((target == null) || !hostile(target, player))
		{
			return false;
		}
		final Player other = target.isSummon() ? target.asSummon().getOwner() : (target.isPlayer() ? target.asPlayer() : null);
		if ((other == null) || (other == player))
		{
			return false;
		}
		if (target.isAutoAttackable(player))
		{
			return true; // the game's own rule: flagged or red, at war, an enemy side of a siege, an Olympiad opponent, both in a PvP zone
		}
		return (other.getTarget() == player) && other.isInCombat(); // it is fighting the player
	}

	// ---------------------------------------------------------------------
	// Events

	private static void onSkill(OnCreatureSkillUse event)
	{
		final Player player = human(event.getCaster());
		if (player == null)
		{
			return;
		}
		final Skill skill = event.getSkill();
		if ((skill == null) || skill.isPassive())
		{
			return;
		}
		final Creature target = event.getTarget();
		final long now = System.currentTimeMillis();
		final Rec rec = rec(player);
		synchronized (rec)
		{
			// Only a harmful skill starts or keeps a fight: buffing or healing a player outside the party is not PvP.
			// An area skill's primary target is often the caster itself: the creatures it hits count too.
			final Creature enemy = !harmful(skill) ? null : (hostile(target, player) ? target : hostileAmong(event.getTargets(), player));
			final boolean offensive = enemy != null;
			if (offensive)
			{
				markCombat(rec, player, enemy, now);
			}
			else if ((rec.fightId == 0) && !nearFight(player))
			{
				// A buff or potion outside a fight: kept only when something hostile is close (pre-pull buffs).
				if (!_recordTown && player.isInsideZone(ZoneId.PEACE))
				{
					return;
				}
				if (!anyHostileNear(player))
				{
					return;
				}
			}
			final boolean item = event.isSimultaneously() || skill.isSimultaneousCast() || ITEM_OF_SKILL.containsKey(skill.getId());
			// A herb works by itself when picked up: written for context, but it is not a decision.
			final int kind = HERB_SKILL.containsKey(skill.getId()) ? K_HERB : (item ? K_ITEM : K_SKILL);
			act(rec, player, kind, skill.getId(), skill, target, now);
		}
	}

	private static void onAttack(OnCreatureAttack event)
	{
		final Player player = human(event.getAttacker());
		if (player == null)
		{
			return;
		}
		final Creature target = event.getTarget();
		if (!hostile(target, player))
		{
			return;
		}
		final long now = System.currentTimeMillis();
		final Rec rec = rec(player);
		synchronized (rec)
		{
			markCombat(rec, player, target, now);
			// The next swing, or the attack resuming by itself after a skill, on the same target: not a new decision.
			final boolean sameSwing = (rec.lastAttackTarget == target.getObjectId()) && ((now - rec.lastAttackTime) < ATTACK_REPEAT_MS);
			rec.lastAttackTarget = target.getObjectId();
			rec.lastAttackTime = now;
			if (sameSwing)
			{
				return; // the next swing of an attack the player already chose, not a new decision
			}
			act(rec, player, K_ATTACK, target.getObjectId(), null, target, now);
		}
	}

	private static void onMove(OnPlayerMoveRequest event)
	{
		final Player player = human(event.getPlayer());
		if (player == null)
		{
			return;
		}
		final Rec rec = rec(player);
		final long now = System.currentTimeMillis();
		synchronized (rec)
		{
			if ((now - rec.lastMoveTime) < MOVE_REPEAT_MS)
			{
				return;
			}
			if (rec.fightId == 0)
			{
				// Before the pull: kept only while the player targets a live monster close by (stepping into or out of position).
				final WorldObject aim = player.getTarget();
				if ((aim == null) || !aim.isAttackable() || aim.asAttackable().isDead() || (player.calculateDistance2D(aim) > _nearRadius))
				{
					return;
				}
			}
			rec.lastMoveTime = now;
			final WorldObject focus = player.getTarget();
			final Creature target = ((focus != null) && focus.isCreature()) ? focus.asCreature() : null;
			final J extra = new J();
			extra.num("dx", event.getLocation().getX() - player.getX()).num("dy", event.getLocation().getY() - player.getY()).num("dz", event.getLocation().getZ() - player.getZ());
			if (target != null)
			{
				final double before = player.calculateDistance2D(target);
				final double after = Math.hypot(event.getLocation().getX() - target.getX(), event.getLocation().getY() - target.getY());
				extra.num("targetDistBefore", Math.round(before)).num("targetDistAfter", Math.round(after));
			}
			actWith(rec, player, K_MOVE, 0, null, target, now, extra);
		}
	}

	private static void onDamage(Creature attacker, Creature target, double damage, Skill skill, boolean damageOverTime)
	{
		if ((attacker == null) || (target == null) || (damage <= 0))
		{
			return;
		}
		final long now = System.currentTimeMillis();
		Player owner = human(attacker);
		if ((owner != null) && (target != owner))
		{
			final Rec rec = rec(owner);
			synchronized (rec)
			{
				markCombat(rec, owner, target, now); // the fight starts before the hit is counted, so the hit belongs to it
				rec.dealt += damage;
			}
		}
		else if ((owner = humanOwner(attacker)) != null)
		{
			final Rec rec = rec(owner);
			synchronized (rec)
			{
				markCombat(rec, owner, target, now);
				rec.petDealt += damage;
			}
		}
		final Player victim = human(target);
		if ((victim != null) && (attacker != victim))
		{
			final Rec rec = rec(victim);
			synchronized (rec)
			{
				markCombat(rec, victim, attacker, now);
				rec.taken += damage;
			}
		}
	}

	private static void onDeath(OnCreatureDeath event)
	{
		final Creature dead = event.getTarget();
		final Player victim = human(dead);
		if (victim != null)
		{
			final Rec rec = RECS.get(victim.getObjectId());
			if (rec != null)
			{
				synchronized (rec)
				{
					rec.deaths++;
				}
			}
		}
		Player killer = human(event.getAttacker());
		if (killer == null)
		{
			killer = humanOwner(event.getAttacker());
		}
		if ((killer != null) && (dead != null) && (killer != dead) && (dead.isAttackable() || dead.isPlayer()))
		{
			final Rec rec = RECS.get(killer.getObjectId());
			if (rec != null)
			{
				synchronized (rec)
				{
					if (dead.isPlayer())
					{
						rec.pvpKills++; // a player killed: the victim's death is counted on its own side above
					}
					else
					{
						rec.kills++;
					}
				}
			}
		}
	}

	// ---------------------------------------------------------------------
	// Fights

	private static void markCombat(Rec rec, Player player, Creature other, long now)
	{
		if (rec.fightId == 0)
		{
			rec.fightId = FIGHTS.incrementAndGet();
			rec.fightStart = now;
			rec.fightDealt0 = rec.dealt + rec.petDealt;
			rec.fightTaken0 = rec.taken;
			rec.fightKills0 = rec.kills;
			rec.fightPvpKills0 = rec.pvpKills;
			rec.fightDeaths0 = rec.deaths;
			rec.fightExp0 = player.getExp();
			rec.fightActs = 0;
			rec.fightRaid = false;
			rec.fightPvp = false;
			rec.fightNpcs.clear();
		}
		rec.lastCombat = now;
		if (other != null)
		{
			if (other.isAttackable())
			{
				final Attackable mob = other.asAttackable();
				if (mob.isRaid() || mob.isRaidMinion())
				{
					rec.fightRaid = true;
				}
				if (!rec.fightNpcs.contains(mob.getObjectId()))
				{
					rec.fightNpcs.add(mob.getObjectId());
				}
			}
			else if (other.isPlayer() || other.isSummon())
			{
				rec.fightPvp = true;
			}
		}
	}

	private static boolean nearFight(Player player)
	{
		return player.isInCombat();
	}

	private static boolean anyHostileNear(Player player)
	{
		final List<Attackable> near = World.getInstance().getVisibleObjectsInRange(player, Attackable.class, _nearRadius, a -> !a.isDead());
		return !near.isEmpty();
	}

	private static void endFight(Rec rec, Player player, long now, String why)
	{
		final J j = new J();
		j.str("r", "fight").num("t", now).str("srv", _serverSession).str("ses", rec.session).str("p", rec.pid).num("fight", rec.fightId);
		j.str("end", why).num("ms", now - rec.fightStart).num("acts", rec.fightActs);
		j.num("dealt", Math.round((rec.dealt + rec.petDealt) - rec.fightDealt0)).num("taken", Math.round(rec.taken - rec.fightTaken0));
		j.num("kills", rec.kills - rec.fightKills0).num("pvpKills", rec.pvpKills - rec.fightPvpKills0).bool("died", rec.deaths > rec.fightDeaths0);
		j.num("exp", (player == null) ? 0 : (player.getExp() - rec.fightExp0)).num("mobs", rec.fightNpcs.size()).bool("raid", rec.fightRaid).bool("pvp", rec.fightPvp);
		if (player != null)
		{
			j.num("lvl", player.getLevel()).num("cls", player.getPlayerClass().getId());
		}
		emit(j);
		rec.fightId = 0;
	}

	// ---------------------------------------------------------------------
	// Acts

	private static void act(Rec rec, Player player, int kind, int id, Skill skill, Creature target, long now)
	{
		actWith(rec, player, kind, id, skill, target, now, null);
	}

	private static void actWith(Rec rec, Player player, int kind, int id, Skill skill, Creature target, long now, J extra)
	{
		final long seq = ++rec.seq;
		rec.fightActs++;
		final J j = new J();
		j.str("r", "act").num("t", now).str("srv", _serverSession).str("ses", rec.session).str("p", rec.pid).num("seq", seq).num("fight", rec.fightId);
		j.str("ctrl", control(player, kind, id, skill));
		final J a = new J();
		a.str("kind", kindName(kind));
		if (skill != null)
		{
			a.num("skill", skill.getId()).num("lvl", skill.getLevel());
			final Integer itemId = ITEM_OF_SKILL.get(skill.getId());
			if ((itemId != null) && ((kind == K_ITEM) || (kind == K_HERB)))
			{
				a.num("item", itemId);
			}
		}
		a.str("tgt", relation(player, target));
		if ((target != null) && (target != player))
		{
			a.str("eid", eid(target));
		}
		if (enemyAction(kind, skill, target, player))
		{
			a.bool("switch", isSwitch(rec, player, target));
		}
		if (extra != null)
		{
			a.raw(extra);
		}
		j.obj("act", a);
		j.obj("self", self(player));
		j.obj("target", targetOf(player, target));
		j.obj("around", around(player));
		j.arr("opts", options(player, target, (kind == K_SKILL) ? skill : null));
		j.arr("potions", potions(player));
		j.arr("hist", history(rec, now));
		j.str("ctx", context(player, target));
		emit(j);

		final long[] h = new long[]
		{
			kind,
			id,
			now,
			enemyAction(kind, skill, target, player) ? target.getObjectId() : 0
		};
		rec.history.addLast(h);
		while (rec.history.size() > HISTORY)
		{
			rec.history.removeFirst();
		}

		final Pending p = new Pending();
		p.seq = seq;
		p.fightId = rec.fightId;
		p.due = now + _outcomeMs;
		p.dealt0 = rec.dealt;
		p.taken0 = rec.taken;
		p.petDealt0 = rec.petDealt;
		p.kills0 = rec.kills;
		p.pvpKills0 = rec.pvpKills;
		p.deaths0 = rec.deaths;
		p.hp0 = player.getCurrentHp();
		p.mp0 = player.getCurrentMp();
		p.cp0 = player.getCurrentCp();
		if ((target != null) && (target != player))
		{
			p.targetId = target.getObjectId();
			p.targetHp0 = pct(target.getCurrentHp(), target.getMaxHp());
		}
		rec.pending.add(p);
	}

	/** @return whether the last attack or skill on an enemy was aimed at a different enemy than this one */
	private static boolean isSwitch(Rec rec, Player player, Creature target)
	{
		for (Iterator<long[]> it = rec.history.descendingIterator(); it.hasNext();)
		{
			final long[] h = it.next();
			if (h[3] != 0)
			{
				return h[3] != target.getObjectId();
			}
		}
		return false;
	}

	private static String kindName(int kind)
	{
		switch (kind)
		{
			case K_SKILL:
				return "skill";
			case K_ITEM:
				return "item";
			case K_ATTACK:
				return "attack";
			case K_HERB:
				return "herb";
			default:
				return "move";
		}
	}

	/** @return who chose this action: the player by hand, or one of the server's auto features */
	private static String control(Player player, int kind, int id, Skill skill)
	{
		if (kind == K_HERB)
		{
			return "pickup";
		}
		if (player.isAutoPlaying())
		{
			return "autoplay";
		}
		if ((skill != null) && (player.getAutoUseSettings().isAutoSkill(skill.getId()) || player.getAutoUseSettings().getAutoBuffs().contains(skill.getId())))
		{
			return "autouse";
		}
		if ((kind == K_ITEM) && AutoPotionTaskManager.getInstance().hasPlayer(player))
		{
			return "autopotion?"; // the auto potion feature is on; this item skill may or may not be from it
		}
		return "manual";
	}

	private static String relation(Player player, Creature target)
	{
		if (target == null)
		{
			return "none";
		}
		if (target == player)
		{
			return "self";
		}
		if (target.isAttackable())
		{
			final Attackable mob = target.asAttackable();
			if (mob.isRaid())
			{
				return "raid";
			}
			if (mob.isRaidMinion())
			{
				return "minion";
			}
			return (player.getTarget() == target) || hitsMe(mob, player) ? "monster" : "monster_other";
		}
		if (target.isPlayer())
		{
			final Party party = player.getParty();
			if ((party != null) && party.getMembers().contains(target.asPlayer()))
			{
				return "party";
			}
			return "player";
		}
		if (target.isSummon())
		{
			return target.asSummon().getOwner() == player ? "own_pet" : "pet";
		}
		return "npc";
	}

	/** @return whether the monster is fighting the player: its target, its attack target or its most hated */
	private static boolean hitsMe(Attackable mob, Player player)
	{
		if (mob.getTarget() == player)
		{
			return true;
		}
		if (mob.hasAI() && (mob.getAI().getAttackTarget() == player))
		{
			return true;
		}
		return mob.getMostHated() == player;
	}

	private static String context(Player player, Creature target)
	{
		if (player.isInOlympiadMode())
		{
			return "olympiad";
		}
		if (pvpEnemy(target, player))
		{
			return "pvp";
		}
		final List<Attackable> raids = World.getInstance().getVisibleObjectsInRange(player, Attackable.class, _nearRadius, a -> !a.isDead() && a.isRaid());
		if (!raids.isEmpty())
		{
			return "raid";
		}
		return (player.getParty() != null) ? "party" : "solo";
	}

	// ---------------------------------------------------------------------
	// State pieces

	private static J self(Player player)
	{
		final J s = new J();
		s.num("cls", player.getPlayerClass().getId()).num("race", player.getRace().ordinal()).num("lvl", player.getLevel());
		s.num("hp", Math.round(player.getCurrentHp())).num("mhp", player.getMaxHp()).num("mp", Math.round(player.getCurrentMp())).num("mmp", player.getMaxMp());
		s.num("cp", Math.round(player.getCurrentCp())).num("mcp", player.getMaxCp());
		s.num("patk", Math.round(player.getPAtk(null))).num("matk", Math.round(player.getMAtk(null, null))).num("pdef", Math.round(player.getPDef(null))).num("mdef", Math.round(player.getMDef(null, null)));
		s.num("aspd", Math.round(player.getPAtkSpd())).num("cspd", player.getMAtkSpd()).num("spd", Math.round(player.getRunSpeed()));
		final Item weapon = player.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
		if (weapon != null)
		{
			s.num("wpn", weapon.getId()).num("ench", weapon.getEnchantLevel()).str("grade", String.valueOf(weapon.getTemplate().getCrystalType()));
			final Weapon w = player.getActiveWeaponItem();
			if (w != null)
			{
				s.str("wtype", String.valueOf(w.getItemType()));
			}
		}
		s.num("chest", player.getInventory().getPaperdollItemId(Inventory.PAPERDOLL_CHEST));
		s.bool("shots", !player.getAutoSoulShot().isEmpty()).num("charges", player.getCharges());
		s.bool("sit", player.isSitting()).bool("casting", player.isCastingNow()).bool("attacking", player.isAttackingNow()).bool("moving", player.isMoving());
		s.bool("stun", player.isStunned()).bool("sleep", player.isSleeping()).bool("root", player.isRooted()).bool("para", player.isParalyzed());
		s.bool("fear", player.isAfraid()).bool("mute", player.isMuted()).bool("pmute", player.isPhysicalMuted());
		effects(s, player);
		final Summon pet = player.getSummon();
		if ((pet != null) && !pet.isDead())
		{
			s.obj("pet", new J().num("npc", pet.getId()).num("lvl", pet.getLevel()).num("hp", pct(pet.getCurrentHp(), pet.getMaxHp())).bool("sameTarget", (pet.getTarget() != null) && (pet.getTarget() == player.getTarget())));
		}
		s.num("x", player.getX()).num("y", player.getY()).num("z", player.getZ()).num("head", player.getHeading());
		s.bool("peace", player.isInsideZone(ZoneId.PEACE)).bool("siege", player.isInsideZone(ZoneId.SIEGE)).bool("pvpZone", player.isInsideZone(ZoneId.PVP));
		s.num("flag", player.getPvpFlag()).num("karma", player.getKarma()).bool("gm", player.isGM());
		return s;
	}

	/** Adds the creature's active buffs and debuffs (id, level, seconds left) to the object. */
	private static void effects(J into, Creature creature)
	{
		final List<J> buffs = new ArrayList<>();
		final List<J> debuffs = new ArrayList<>();
		for (BuffInfo info : creature.getEffectList().getEffects())
		{
			final Skill sk = info.getSkill();
			if ((sk == null) || sk.isPassive())
			{
				continue;
			}
			final J b = new J().num("id", sk.getId()).num("lvl", sk.getLevel()).num("left", info.getTime());
			if (sk.isDebuff())
			{
				debuffs.add(b);
			}
			else
			{
				buffs.add(b);
			}
		}
		into.arr("buffs", buffs).arr("debuffs", debuffs);
	}

	/** Adds the skill the creature is casting right now, if any. */
	private static void casting(J into, Creature creature)
	{
		if (creature.isCastingNow())
		{
			final Skill cast = creature.getLastSkillCast();
			if (cast != null)
			{
				into.num("castSkill", cast.getId()).num("castLvl", cast.getLevel());
			}
		}
	}

	/** Adds a player's weapon type and body armor type (HEAVY, LIGHT, MAGIC or NONE). */
	private static void gearKind(J into, Player other)
	{
		final Weapon w = other.getActiveWeaponItem();
		into.str("wtype", (w == null) ? "NONE" : String.valueOf(w.getItemType()));
		final Item chest = other.getInventory().getPaperdollItem(Inventory.PAPERDOLL_CHEST);
		into.str("armor", ((chest != null) && (chest.getTemplate() instanceof Armor)) ? String.valueOf(((Armor) chest.getTemplate()).getItemType()) : "NONE");
	}

	private static J targetOf(Player player, Creature target)
	{
		final J t = new J();
		if ((target == null) || (target == player))
		{
			return t;
		}
		t.str("eid", eid(target)).num("dx", target.getX() - player.getX()).num("dy", target.getY() - player.getY());
		t.num("dist", Math.round(player.calculateDistance2D(target))).num("lvl", target.getLevel()).num("hp", pct(target.getCurrentHp(), target.getMaxHp()));
		t.bool("casting", target.isCastingNow()).bool("onMe", target.isAttackable() ? hitsMe(target.asAttackable(), player) : (target.getTarget() == player)).bool("dead", target.isDead());
		if (target.isAttackable())
		{
			final Attackable mob = target.asAttackable();
			casting(t, mob);
			t.num("npc", mob.getId()).bool("raid", mob.isRaid()).bool("minion", mob.isRaidMinion()).num("patk", Math.round(mob.getPAtk(null))).num("pdef", Math.round(mob.getPDef(null))).num("mdef", Math.round(mob.getMDef(null, null)));
		}
		else if (target.isPlayer())
		{
			final Player other = target.asPlayer();
			t.num("cls", other.getPlayerClass().getId()).bool("bot", PhantomManager.getInstance().isPhantom(other)).num("flag", other.getPvpFlag()).num("karma", other.getKarma());
			t.num("cp", pct(other.getCurrentCp(), other.getMaxCp())).num("mp", pct(other.getCurrentMp(), other.getMaxMp())).bool("enemy", pvpEnemy(other, player));
			gearKind(t, other);
			effects(t, other);
			casting(t, other);
		}
		else if (target.isSummon())
		{
			t.num("npc", target.asSummon().getId());
		}
		return t;
	}

	private static J around(Player player)
	{
		final J a = new J();
		final List<Attackable> mobs = World.getInstance().getVisibleObjectsInRange(player, Attackable.class, _nearRadius, m -> !m.isDead());
		int onMe = 0;
		int fighting = 0;
		for (Attackable m : mobs)
		{
			if (hitsMe(m, player))
			{
				onMe++;
			}
			if (m.isInCombat())
			{
				fighting++;
			}
		}
		Collections.sort(mobs, (m1, m2) -> Double.compare(player.calculateDistance2D(m1), player.calculateDistance2D(m2)));
		final List<J> list = new ArrayList<>();
		Attackable raid = null;
		for (Attackable m : mobs)
		{
			if ((raid == null) && m.isRaid())
			{
				raid = m;
			}
			if (list.size() < MAX_NEAR_MONSTERS)
			{
				list.add(new J().str("eid", eid(m)).num("npc", m.getId()).num("dx", m.getX() - player.getX()).num("dy", m.getY() - player.getY()).num("lvl", m.getLevel()).num("hp", pct(m.getCurrentHp(), m.getMaxHp())).num("dist", Math.round(player.calculateDistance2D(m))).bool("onMe", hitsMe(m, player)).bool("fighting", m.isInCombat()).bool("raid", m.isRaid()));
			}
		}
		a.num("mobs", mobs.size()).num("mobsOnMe", onMe).num("mobsFighting", fighting).arr("near", list);
		if (raid != null)
		{
			final WorldObject rt = raid.getTarget();
			String on = "none";
			if (rt == player)
			{
				on = "me";
			}
			else if ((rt != null) && rt.isPlayer() && (player.getParty() != null) && player.getParty().getMembers().contains(rt.asPlayer()))
			{
				on = "party";
			}
			else if (rt != null)
			{
				on = "other";
			}
			// Angle between where the boss faces and where the player stands: 0 is straight in front, 180 behind.
			final double facing = (raid.getHeading() / 65536.0) * 360.0;
			final double toMe = Math.toDegrees(Math.atan2(player.getY() - raid.getY(), player.getX() - raid.getX()));
			double diff = Math.abs(((toMe - facing) % 360 + 540) % 360 - 180);
			a.obj("raid", new J().str("eid", eid(raid)).num("npc", raid.getId()).num("hp", pct(raid.getCurrentHp(), raid.getMaxHp())).num("dist", Math.round(player.calculateDistance2D(raid))).str("on", on).num("angle", Math.round(diff)).bool("casting", raid.isCastingNow()));
		}
		final Party party = player.getParty();
		if (party != null)
		{
			final List<J> members = new ArrayList<>();
			for (Player m : party.getMembers())
			{
				if (m == player)
				{
					continue;
				}
				members.add(new J().str("eid", eid(m)).num("cls", m.getPlayerClass().getId()).num("dx", m.getX() - player.getX()).num("dy", m.getY() - player.getY()).num("lvl", m.getLevel()).num("hp", pct(m.getCurrentHp(), m.getMaxHp())).num("mp", pct(m.getCurrentMp(), m.getMaxMp())).num("dist", Math.round(player.calculateDistance2D(m))).bool("dead", m.isDead()).bool("bot", PhantomManager.getInstance().isPhantom(m)).bool("leader", party.getLeader() == m));
			}
			a.arr("party", members);
		}
		final List<Player> players = World.getInstance().getVisibleObjectsInRange(player, Player.class, _nearRadius, o -> !o.isDead() && ((o.getPvpFlag() > 0) || (o.getKarma() > 0) || (o.getTarget() == player)) && ((party == null) || !party.getMembers().contains(o)));
		if (!players.isEmpty())
		{
			final List<J> list2 = new ArrayList<>();
			for (Player o : players)
			{
				if (list2.size() >= MAX_NEAR_PLAYERS)
				{
					break;
				}
				final J po = new J();
				gearKind(po, o);
				casting(po, o);
				list2.add(new J().str("eid", eid(o)).num("cls", o.getPlayerClass().getId()).num("dx", o.getX() - player.getX()).num("dy", o.getY() - player.getY()).num("lvl", o.getLevel()).num("hp", pct(o.getCurrentHp(), o.getMaxHp())).num("dist", Math.round(player.calculateDistance2D(o))).bool("onMe", o.getTarget() == player).bool("bot", PhantomManager.getInstance().isPhantom(o)).num("flag", o.getPvpFlag()).num("karma", o.getKarma()).bool("enemy", pvpEnemy(o, player)).raw(po));
			}
			a.arr("players", list2);
		}
		return a;
	}

	/** @return every active skill the player knows, with whether it could be used right now */
	private static List<J> options(Player player, Creature target, Skill chosen)
	{
		final List<J> list = new ArrayList<>();
		final double mp = player.getCurrentMp();
		final List<Skill> skills = new ArrayList<>(player.getAllSkills());
		if ((chosen != null) && !chosen.isPassive() && skills.stream().noneMatch(sk -> (sk != null) && (sk.getId() == chosen.getId())))
		{
			skills.add(chosen); // a skill used from outside the learned list (an item's skill): still one of the options
		}
		for (Skill sk : skills)
		{
			if ((sk == null) || sk.isPassive())
			{
				continue;
			}
			final int cost = sk.getMpConsume() + sk.getMpInitialConsume();
			final long reuse = Math.max(0, player.getSkillRemainingReuseTime(sk.getReuseHashCode()));
			final J o = new J().num("id", sk.getId()).num("lvl", sk.getLevel()).bool("ready", !player.isSkillDisabled(sk) && (reuse <= 0)).num("reuse", reuse).num("mp", cost).bool("mpOk", mp >= cost);
			o.num("range", sk.getCastRange()).bool("magic", sk.isMagic()).bool("debuff", sk.isDebuff()).bool("toggle", sk.isToggle());
			if (sk.isToggle())
			{
				o.bool("on", player.isAffectedBySkill(sk.getId()));
			}
			o.str("use", usable(player, target, sk));
			list.add(o);
		}
		return list;
	}

	/** True when a native cast condition speaks to the player while it is tested (the sweep check does). */
	private static boolean sendsMessages(List<Condition> conditions)
	{
		for (Condition condition : conditions)
		{
			if (sendsMessages(condition))
			{
				return true;
			}
		}
		return false;
	}

	private static boolean sendsMessages(Condition condition)
	{
		if ((condition instanceof ConditionPlayerCanSweep) || (condition instanceof ConditionPlayerCanTakeCastle) || (condition instanceof ConditionPlayerCanCreateBase) || (condition instanceof ConditionPlayerCanCreateOutpost) || (condition instanceof ConditionPlayerCanSummonSiegeGolem) || (condition instanceof ConditionPlayerCanSummon) || (condition instanceof ConditionPlayerCanResurrect) || (condition instanceof ConditionPlayerCallPc) || (condition instanceof ConditionTargetMyPartyExceptMe))
		{
			// These native checks write to the player's chat when they fail (Seal of Ruler, Headquarters, Resurrection ...).
			return true;
		}
		if (condition instanceof ConditionLogicNot)
		{
			return sendsMessages(((ConditionLogicNot) condition).getCondition());
		}
		final Condition[] children = (condition instanceof ConditionLogicAnd) ? ((ConditionLogicAnd) condition).conditions : (condition instanceof ConditionLogicOr) ? ((ConditionLogicOr) condition).conditions : null;
		if (children != null)
		{
			for (Condition child : children)
			{
				if (sendsMessages(child))
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * @return whether the skill could be used on this target right now: now (castable here), approach (castable after
	 *         walking closer or into sight), no (cooldown, MP, HP, charges, reagent, silence, weapon or target rules),
	 *         no_target (needs a target and there is none) or unknown (the check failed)
	 */
	private static String usable(Player player, Creature target, Skill skill)
	{
		try
		{
			final Creature on = (skill.getTargetType() == TargetType.SELF) ? player : target;
			if (on == null)
			{
				return "no_target";
			}
			if (sendsMessages(skill.getCastConditions()))
			{
				// These native checks tell the player why they fail (Sweeper, Seal of Ruler, ...); never run them here.
				return "unknown";
			}
			final PhantomCombatPolicy.Availability availability = PhantomCombatActions.availability(player, on, skill, player.getCharges());
			if (availability == PhantomCombatPolicy.Availability.READY_NOW)
			{
				return "now";
			}
			return (availability == PhantomCombatPolicy.Availability.APPROACHABLE) ? "approach" : "no";
		}
		catch (Exception e)
		{
			return "unknown";
		}
	}

	private static List<J> potions(Player player)
	{
		final List<J> list = new ArrayList<>();
		for (Item item : player.getInventory().getItems())
		{
			if ((item == null) || !(item.getTemplate().isPotion() || item.getTemplate().isElixir()) || (item.getCount() <= 0))
			{
				continue;
			}
			long reuse = Math.max(0, player.getItemRemainingReuseTime(item.getObjectId()));
			if (item.getSharedReuseGroup() > 0)
			{
				reuse = Math.max(reuse, player.getReuseDelayOnGroup(item.getSharedReuseGroup()));
			}
			list.add(new J().num("id", item.getId()).num("count", item.getCount()).num("reuse", reuse));
		}
		return list;
	}

	private static List<J> history(Rec rec, long now)
	{
		final List<J> list = new ArrayList<>();
		for (long[] h : rec.history)
		{
			list.add(new J().str("kind", kindName((int) h[0])).num("id", h[1]).num("ago", now - h[2]));
		}
		return list;
	}

	private static String busy(Player player)
	{
		if (player.isDead())
		{
			return "dead";
		}
		if (player.isStunned() || player.isSleeping() || player.isParalyzed() || player.isAfraid())
		{
			return "disabled";
		}
		if (player.isCastingNow())
		{
			return "casting";
		}
		if (player.isAttackingNow())
		{
			return "attacking";
		}
		if (player.isMoving())
		{
			return "moving";
		}
		if (player.isSitting())
		{
			return "sitting";
		}
		return "free";
	}

	// ---------------------------------------------------------------------
	// Once a second

	private static void tick()
	{
		if (_full)
		{
			RECS.clear(); // paused: fights, pending outcomes and history are dropped, a resume starts fresh sessions
			return;
		}
		final long now = System.currentTimeMillis();
		for (Iterator<Rec> it = RECS.values().iterator(); it.hasNext();)
		{
			final Rec rec = it.next();
			final Player player = World.getInstance().getPlayer(rec.objectId);
			final Player live = (player == null) ? null : human(player);
			try
			{
				synchronized (rec)
				{
					flushOutcomes(rec, live, now, live == null);
					if (live == null)
					{
						if (rec.fightId != 0)
						{
							endFight(rec, null, now, "logout");
						}
						it.remove();
						continue;
					}
					if (rec.fightId == 0)
					{
						continue;
					}
					if (live.isDead())
					{
						endFight(rec, live, now, "died");
						continue;
					}
					if ((now - rec.lastCombat) > _fightTimeoutMs)
					{
						endFight(rec, live, now, "quiet");
						continue;
					}
					final String busy = busy(live);
					final J j = new J();
					j.str("r", "tick").num("t", now).str("srv", _serverSession).str("ses", rec.session).str("p", rec.pid).num("fight", rec.fightId).str("busy", busy);
					j.str("ctrl", live.isAutoPlaying() ? "autoplay" : "manual");
					final WorldObject focus = live.getTarget();
					final Creature target = ((focus != null) && focus.isCreature()) ? focus.asCreature() : null;
					j.str("tgt", relation(live, target));
					j.obj("self", self(live)).obj("target", targetOf(live, target)).obj("around", around(live));
					if ("free".equals(busy))
					{
						// Only a free player could have acted but chose not to: the options show what was available.
						j.arr("opts", options(live, target, null)).arr("potions", potions(live));
					}
					j.arr("hist", history(rec, now)).str("ctx", context(live, target));
					emit(j);
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.FINE, "Combat recorder tick failed for one player.", e);
			}
		}
	}

	private static void flushOutcomes(Rec rec, Player player, long now, boolean all)
	{
		for (Iterator<Pending> it = rec.pending.iterator(); it.hasNext();)
		{
			final Pending p = it.next();
			if (!all && (p.due > now))
			{
				continue;
			}
			it.remove();
			final J j = new J();
			j.str("r", "out").num("t", now).str("srv", _serverSession).str("ses", rec.session).str("p", rec.pid).num("seq", p.seq).num("fight", p.fightId).num("ms", now - (p.due - _outcomeMs));
			j.num("dealt", Math.round(rec.dealt - p.dealt0)).num("petDealt", Math.round(rec.petDealt - p.petDealt0)).num("taken", Math.round(rec.taken - p.taken0));
			j.num("kills", rec.kills - p.kills0).num("pvpKills", rec.pvpKills - p.pvpKills0).bool("died", rec.deaths > p.deaths0);
			if (player != null)
			{
				j.num("hpChange", Math.round(player.getCurrentHp() - p.hp0)).num("mpChange", Math.round(player.getCurrentMp() - p.mp0)).num("cpChange", Math.round(player.getCurrentCp() - p.cp0));
			}
			if (p.targetId != 0)
			{
				final WorldObject obj = World.getInstance().findObject(p.targetId);
				if ((obj != null) && obj.isCreature())
				{
					final Creature c = obj.asCreature();
					j.num("targetHpChange", Math.round((c.isDead() ? 0 : pct(c.getCurrentHp(), c.getMaxHp())) - p.targetHp0)).bool("targetDead", c.isDead());
				}
				else
				{
					j.bool("targetGone", true);
				}
			}
			emit(j);
		}
	}

	private static void stats()
	{
		final J j = new J();
		j.str("r", "stats").num("t", System.currentTimeMillis()).str("srv", _serverSession).num("written", WRITTEN.get()).num("dropped", DROPPED.get()).num("queued", QUEUE.size()).num("players", RECS.size());
		emit(j);
	}

	// ---------------------------------------------------------------------
	// Output

	private static void emit(J j)
	{
		if (_stopped)
		{
			return;
		}
		if (!QUEUE.offer(j.toString()))
		{
			DROPPED.incrementAndGet();
		}
	}

	private static final class Counting extends FilterOutputStream
	{
		long bytes;

		Counting(OutputStream out)
		{
			super(out);
		}

		@Override
		public void write(int b) throws IOException
		{
			out.write(b);
			bytes++;
		}

		@Override
		public void write(byte[] b, int off, int len) throws IOException
		{
			out.write(b, off, len);
			bytes += len;
		}
	}

	private static void writeLoop()
	{
		Writer writer = null;
		Counting counter = null;
		int part = 0;
		final String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
		boolean full = false;
		long fullCheck = 0;
		while (true)
		{
			try
			{
				if (full && ((System.currentTimeMillis() - fullCheck) > 60000))
				{
					fullCheck = System.currentTimeMillis();
					if (folderBytes() < _maxTotalBytes)
					{
						full = false;
						_full = false;
						LOGGER.info("Combat recorder: " + DIR + " has room again, recording resumed.");
					}
				}
				final String line = QUEUE.poll(1, TimeUnit.SECONDS);
				if (line == null)
				{
					if (writer != null)
					{
						writer.flush();
					}
					if (_stopped)
					{
						break;
					}
					continue;
				}
				if (full)
				{
					DROPPED.incrementAndGet();
					continue;
				}
				if ((writer == null) || (counter.bytes >= _maxFileBytes))
				{
					if (writer != null)
					{
						writer.close();
						writer = null;
					}
					if (folderBytes() >= _maxTotalBytes)
					{
						full = true;
						_full = true;
						fullCheck = System.currentTimeMillis();
						DROPPED.incrementAndGet();
						LOGGER.warning("Combat recorder: " + DIR + " reached MaxTotalMegabytes, recording paused. Send the files and delete them; recording resumes within a minute.");
						continue;
					}
					part++;
					final Path file = DIR.resolve("combat-" + stamp + "-" + part + ".jsonl.gz");
					counter = new Counting(Files.newOutputStream(file));
					writer = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(counter, 65536, true), StandardCharsets.UTF_8), 65536);
					final J head = new J().str("r", "head").str("schema", SCHEMA).str("module", MODULE_VERSION).str("install", _installId).str("srv", _serverSession).str("game", _gameVersion).num("jarTime", _jarTime).num("part", part).num("t", System.currentTimeMillis());
					writer.write(head.toString());
					writer.write('\n');
				}
				writer.write(line);
				writer.write('\n');
				WRITTEN.incrementAndGet();
			}
			catch (InterruptedException e)
			{
				break;
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "Combat recorder: write failed.", e);
				try
				{
					if (writer != null)
					{
						writer.close();
					}
				}
				catch (IOException ignored)
				{
					// already broken
				}
				writer = null;
			}
		}
		try
		{
			String line;
			while ((writer != null) && ((line = QUEUE.poll()) != null))
			{
				writer.write(line);
				writer.write('\n');
			}
			if (writer != null)
			{
				writer.close();
			}
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "Combat recorder: could not close the recording.", e);
		}
	}

	private static long folderBytes()
	{
		long total = 0;
		final File[] files = DIR.toFile().listFiles();
		if (files != null)
		{
			for (File f : files)
			{
				total += f.length();
			}
		}
		return total;
	}

	// ---------------------------------------------------------------------
	// Ids

	/** The pack's version (launcher version.txt) and the time GameServer.jar was built, so recordings of different builds are not mixed. */
	private static void readGameVersion()
	{
		for (String name : new String[]
		{
			"../launcher/version.txt",
			"../LivingWorldLauncher/version.txt",
			"../version.txt",
			"version.txt"
		})
		{
			try
			{
				final Path file = Paths.get(name);
				if (Files.isRegularFile(file))
				{
					final String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).trim();
					if (!text.isEmpty() && (text.length() < 64))
					{
						_gameVersion = text;
						break;
					}
				}
			}
			catch (Exception e)
			{
				// try the next place
			}
		}
		for (String name : new String[]
		{
			"../libs/GameServer.jar",
			"libs/GameServer.jar"
		})
		{
			final File jar = new File(name);
			if (jar.isFile())
			{
				_jarTime = jar.lastModified();
				break;
			}
		}
	}

	/** Loads (or creates) this install's random id and the salt that turns character ids into pseudonyms. */
	private static void loadIdentity() throws IOException
	{
		Files.createDirectories(DIR);
		final Path file = DIR.resolve("recorder-id.txt");
		String install = null;
		String salt = null;
		if (Files.exists(file))
		{
			for (String line : Files.readAllLines(file, StandardCharsets.UTF_8))
			{
				if (line.startsWith("install="))
				{
					install = line.substring(8).trim();
				}
				else if (line.startsWith("salt="))
				{
					salt = line.substring(5).trim();
				}
			}
		}
		if ((install == null) || install.isEmpty() || (salt == null) || (salt.length() < 32))
		{
			install = UUID.randomUUID().toString();
			final byte[] bytes = new byte[32];
			new SecureRandom().nextBytes(bytes);
			salt = hex(bytes);
			final String text = "# Combat recorder identity. Keep this file: it makes the same character get the same id across recordings.\n" + "# Do not send it with the recordings.\n" + "install=" + install + "\n" + "salt=" + salt + "\n";
			Files.write(file, text.getBytes(StandardCharsets.UTF_8));
		}
		_installId = install;
		_salt = salt.getBytes(StandardCharsets.UTF_8);
	}

	private static String pseudonym(int objectId)
	{
		try
		{
			final MessageDigest md = MessageDigest.getInstance("SHA-256");
			md.update(_salt);
			md.update(Integer.toString(objectId).getBytes(StandardCharsets.UTF_8));
			return hex(md.digest()).substring(0, 12);
		}
		catch (Exception e)
		{
			return "x" + Integer.toHexString(objectId ^ 0x5bd1e995);
		}
	}

	/** @return a short id for a monster, player or pet, the same for the whole server run and salted like the pseudonyms */
	private static String eid(WorldObject object)
	{
		if (EIDS.size() > 50000)
		{
			EIDS.clear();
		}
		return EIDS.computeIfAbsent(object.getObjectId(), id -> pseudonym(id ^ 0x2f6b3a91).substring(0, 8));
	}

	private static String shortId()
	{
		return UUID.randomUUID().toString().substring(0, 8);
	}

	private static String hex(byte[] bytes)
	{
		final StringBuilder sb = new StringBuilder(bytes.length * 2);
		for (byte b : bytes)
		{
			sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
		}
		return sb.toString();
	}

	private static int pct(double value, double max)
	{
		return (max <= 0) ? 0 : (int) Math.round((100.0 * value) / max);
	}

	// ---------------------------------------------------------------------
	// A tiny JSON object writer (numbers, booleans, plain strings, nested objects and arrays).

	private static final class J
	{
		private final StringBuilder _sb = new StringBuilder(64).append('{');
		private boolean _first = true;

		private StringBuilder key(String key)
		{
			if (!_first)
			{
				_sb.append(',');
			}
			_first = false;
			return _sb.append('"').append(key).append("\":");
		}

		J num(String key, long value)
		{
			key(key).append(value);
			return this;
		}

		J bool(String key, boolean value)
		{
			key(key).append(value);
			return this;
		}

		J str(String key, String value)
		{
			final StringBuilder sb = key(key).append('"');
			for (int i = 0; i < value.length(); i++)
			{
				final char c = value.charAt(i);
				if ((c == '"') || (c == '\\'))
				{
					sb.append('\\').append(c);
				}
				else if (c < 0x20)
				{
					sb.append(' ');
				}
				else
				{
					sb.append(c);
				}
			}
			sb.append('"');
			return this;
		}

		J obj(String key, J value)
		{
			key(key).append(value.toString());
			return this;
		}

		J arr(String key, List<J> values)
		{
			final StringBuilder sb = key(key).append('[');
			for (int i = 0; i < values.size(); i++)
			{
				if (i > 0)
				{
					sb.append(',');
				}
				sb.append(values.get(i).toString());
			}
			sb.append(']');
			return this;
		}

		/** Copies the fields of another object into this one. */
		J raw(J other)
		{
			final String inner = other._sb.substring(1);
			if (!inner.isEmpty())
			{
				if (!_first)
				{
					_sb.append(',');
				}
				_first = false;
				_sb.append(inner);
			}
			return this;
		}

		@Override
		public String toString()
		{
			return _sb.toString() + '}';
		}
	}
}
