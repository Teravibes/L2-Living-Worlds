/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.managers;

import static org.l2jmobius.gameserver.managers.PhantomManager.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.livingpop.WarBattleRules;
import org.l2jmobius.gameserver.livingpop.WarBattleRules.Fighter;
import org.l2jmobius.gameserver.managers.PhantomManager.PhantomData;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDamageReceived;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDeath;
import org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.modules.ModuleSupport;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.taskmanagers.AutoUseTaskManager;

/**
 * The war fighter loop: what a hot bot does once it is in a war battle ({@link WarBattles}). {@code PhantomPvpDriver.pvpCombat} calls
 * {@link #service} every PvP tick for a bot with {@code warBattleId != 0}; {@code WarBattles} writes the bot's {@link WarBattles.Order}, this
 * class acts on it (target, band slot, stance, heal, rez, crowd control). The rules themselves are in {@link WarBattleRules}.
 * It is {@code PhantomEventDriver.serviceTeamFighter} with the war swaps: the order's target, mutual clan war as "enemy", healer triage from
 * the rules, the band slot as the place to stand.
 */
final class PhantomWarFighter
{
	/** pvpTargetOid while a war fighter has no target: non-zero (engaged), and never an object id, so resolvePvpTarget finds nothing. */
	static final int WAR_NO_TARGET = -1;
	private static final int SUPPORT_RANGE = 900;
	private static final int RES_SKILL_ID = 1016;
	private static final int RECHARGE_SKILL_ID = 1013;
	private static final int RES_CLAIM_MS = 6000;
	private static final long HIT_MEMORY_MS = 3000; // "fight back only when hit": a hit this recent counts
	private static final int HEALER_FIGHT_BACK_RANGE = 250; // an enemy this close to a healer with nobody to heal is fought, as on a team
	private static final int ROUT_STEP = 800; // one walk step of a rout, away from the enemy
	private static final double[] ROUT_TURNS = {0, 0.7854, -0.7854, 1.5708, -1.5708}; // radians off straight away: tried in turn when geodata blocks the way
	private static final double MIN_ROUT_PROGRESS = 100; // a valid destination nearer than this is a wall: try the next turn
	private static final int REBUFF_REFRESH_SECONDS = 30;
	private static final int REBUFF_CLEAR_RANGE = 900; // no enemy within this: the party may rebuff

	/** corpse objectId -> the healer that cast Resurrection on it, so {@link WarBattles#onRez} can name the reviver. */
	private static final Map<Integer, Integer> REZ_BY = new ConcurrentHashMap<>();

	private final PhantomManager _mgr;

	PhantomWarFighter(PhantomManager owner)
	{
		_mgr = owner;
	}

	// ------------------------------------------------------------------ entry and exit

	/** See {@link PhantomManager#enterWarBattle}. */
	void enter(Player bot, int battleId)
	{
		final PhantomData data = (bot == null) ? null : _mgr._phantoms.get(bot.getObjectId());
		// A real player's character never enters (a bot has no client); neither does an autopilot, or a bot another driver already owns.
		if ((data == null) || (battleId == 0) || (bot.getClient() != null) || data.autopilot || data.olympian || data.encounterActor || data.teamFighter || data.arenaDuelist)
		{
			return;
		}
		if (data.warBattleId != 0)
		{
			data.warBattleId = battleId; // already a war fighter (a battle merge): only the battle changes
			return;
		}
		if (data.pvpTargetOid != 0)
		{
			_mgr.endPvp(bot, data, _mgr.resolvePvpTarget(data)); // it was in an ordinary fight: that ends, the battle takes it
		}
		data.warBattleId = battleId;
		data.warSeenTargetOid = 0;
		data.warActiveTargetOid = 0;
		data.warLoggedFocus = 0;
		data.warActAt = 0;
		data.warHitAt = 0;
		data.warKillerOid = 0;
		data.warWasDead = false;
		data.warStance = null;
		data.encounterCpPotions = true; // it drinks the CP potions it carries
		data.encounterPrepDone.clear();
		data.encounterPrepUntil = System.currentTimeMillis() + ENC_PREP_MS; // prepareEncounterActor: summon, servitor buffs
		// Engaged for good: pvpTargetOid != 0 makes the party tick stand aside (the party itself stays, so exp share and party chat go on). The
		// 60 s cap never ends it: the war branch in pvpCombat runs before continuePvp. WAR_NO_TARGET holds it until a target is chosen.
		PhantomPvpDriver.claimEngagement(data, WAR_NO_TARGET, Long.MAX_VALUE, DUEL_NONE);
		bot.setAutoPlaying(false);
		AutoUseTaskManager.getInstance().startAutoUseTask(bot); // the PvP tick's combat fires its skills through it
		data.warHitListener = new ConsumerEventListener(bot, EventType.ON_CREATURE_DAMAGE_RECEIVED, (OnCreatureDamageReceived event) -> data.warHitAt = System.currentTimeMillis(), _mgr);
		data.warDeathListener = new ConsumerEventListener(bot, EventType.ON_CREATURE_DEATH, (OnCreatureDeath event) ->
		{
			final Creature killer = event.getAttacker();
			data.warKillerOid = (killer == null) ? 0 : ((killer instanceof Summon pet) ? pet.getOwner().getObjectId() : killer.getObjectId());
		}, _mgr);
		bot.addListener(data.warHitListener);
		bot.addListener(data.warDeathListener);
		// A recruited phantom of a real player's party joins his clan for the battle, so the server's war rules (no karma for a war kill) cover it.
		final Player leader = (data.recruited && bot.isInParty()) ? bot.getParty().getLeader() : null;
		if ((leader != null) && (leader != bot) && !_mgr.isPhantom(leader) && (leader.getClan() != null))
		{
			PhantomSiege.joinClan(bot, leader.getClan());
		}
	}

	/**
	 * See {@link PhantomManager#leaveWarBattle}. The release is {@link PhantomPvpDriver#endPvp}: it forgets the "you hit me" record (so self-defense
	 * does not re-fire on the enemy it just left), clears the engagement and the war clan ids, and hands the bot back to the hunt (or, for a
	 * recruited member, to the party tick). It has no kill, karma or loot side effects, so nothing is skipped from it.
	 */
	void leave(Player bot)
	{
		final PhantomData data = (bot == null) ? null : _mgr._phantoms.get(bot.getObjectId());
		if ((data == null) || (data.warBattleId == 0))
		{
			return;
		}
		data.warBattleId = 0; // first: the PvP tick stops treating it as a war fighter
		if (data.warHitListener != null)
		{
			data.warHitListener.unregisterMe();
			data.warHitListener = null;
		}
		if (data.warDeathListener != null)
		{
			data.warDeathListener.unregisterMe();
			data.warDeathListener = null;
		}
		REZ_BY.remove(bot.getObjectId());
		data.warWasDead = false;
		data.warStance = null;
		data.warActiveTargetOid = 0;
		data.warSeenTargetOid = 0;
		data.encounterPrepUntil = 0;
		bot.setAutoPlaying(false);
		PhantomPartyManager.stopServitorCombat(bot);
		_mgr.endPvp(bot, data, null);
		PhantomSiege.leaveClan(bot);
	}

	// ------------------------------------------------------------------ the loop

	/** One PvP tick of a war fighter. */
	void service(Player phantom, PhantomData data, long now)
	{
		final WarBattles battles = WarBattles.getInstance();
		final int oid = phantom.getObjectId();
		final WarBattles.Order order = battles.orderFor(oid);
		if (order == null)
		{
			leave(phantom); // the battle released it
			return;
		}
		if (phantom.isDead())
		{
			tendDead(phantom, data, battles);
			return;
		}
		if (data.warWasDead)
		{
			data.warWasDead = false;
			final Integer reviver = REZ_BY.remove(oid);
			battles.onRez(oid, (reviver == null) ? 0 : reviver);
		}
		PhantomEventDriver.drinkEncounterPotions(phantom, data);
		final List<Fighter> party = battles.partyOf(oid);
		final List<Fighter> side = battles.sideOf(oid);
		final List<Fighter> enemies = battles.enemiesOf(oid);
		final boolean healer = PhantomEventDriver.isTeamHealer(phantom);
		// A healer looks after its party before its own preparation (a healer joining a fight under way heals at once); a rout comes first of all.
		if ((order.stance() != WarBattleRules.Stance.ROUT) && tendAllies(phantom, data, party, side, enemies, healer))
		{
			phantom.setAutoPlaying(false);
			return;
		}
		if (_mgr.prepareEncounterActor(phantom, data, now))
		{
			return; // casting its buffs or summoning
		}
		if (_mgr.tendHunterServitor(phantom, data, null))
		{
			return; // calling, healing, recharging or buffing its servitor
		}
		noteStance(phantom, data, order.stance());
		if (order.stance() == WarBattleRules.Stance.ROUT)
		{
			phantom.setAutoPlaying(false);
			PhantomPartyManager.stopServitorCombat(phantom);
			routAway(phantom, enemies);
			return;
		}
		if ((order.stance() == WarBattleRules.Stance.REGROUP) && rebuff(phantom, party, enemies))
		{
			phantom.setAutoPlaying(false);
			return;
		}
		if (castCc(phantom, order))
		{
			phantom.setAutoPlaying(false);
			return;
		}
		final Player target = chooseTarget(phantom, data, order, now);
		followTarget(phantom, data, order, target);
		final boolean inReach = (target != null) && (phantom.calculateDistance2D(target) <= reachOf(phantom, data));
		final boolean hit = hitRecently(data, now);
		// The native auto-skill task fires area skills whenever the phantom is auto-playing, target or not: only with an enemy in reach.
		phantom.setAutoPlaying(inReach && !healer && ((order.stance() == WarBattleRules.Stance.ENGAGE) || (order.stance() == WarBattleRules.Stance.HOLD) || hit));
		final boolean hasSlot = (order.slotX() != 0) || (order.slotY() != 0);
		final double slotDistance = hasSlot ? phantom.calculateDistance2D(order.slotX(), order.slotY(), order.slotZ()) : 0;
		final boolean enemyClose = (target != null) && (phantom.calculateDistance2D(target) < HEALER_FIGHT_BACK_RANGE);
		switch (WarBattleRules.fightAction(order.stance(), order.band(), order.peel(), healer, target != null, inReach, hasSlot, slotDistance, phantom.isCastingNow(), hit, enemyClose))
		{
			case FIGHT ->
			{
				if (healer)
				{
					_mgr.engageTarget(phantom, target);
				}
				else
				{
					_mgr.pvpStandCombat(phantom, data, target);
				}
			}
			case TO_SLOT ->
			{
				phantom.setTarget(null);
				PhantomPartyManager.stopServitorCombat(phantom);
				walkToSlot(phantom, order.slotX(), order.slotY(), order.slotZ());
			}
			case STAND ->
			{
				if (target == null)
				{
					PhantomPartyManager.stopServitorCombat(phantom); // no enemy: the servitor stands down too
				}
			}
		}
	}

	// ------------------------------------------------------------------ targets

	/** The order's target after the reaction delay, or the taunt lock's. Null when there is none or it is no legal enemy. */
	private Player chooseTarget(Player phantom, PhantomData data, WarBattles.Order order, long now)
	{
		if (phantom.isLockedTarget() && (phantom.getLockedTarget() instanceof Player locked) && isWarEnemy(phantom, locked))
		{
			data.warActiveTargetOid = locked.getObjectId(); // taunted: it hits that target until the lock ends
			return locked;
		}
		if (order.targetOid() != data.warSeenTargetOid)
		{
			data.warSeenTargetOid = order.targetOid();
			data.warActAt = now + data.warReactionMs;
		}
		if (now >= data.warActAt)
		{
			data.warActiveTargetOid = data.warSeenTargetOid;
		}
		final Player target = (data.warActiveTargetOid == 0) ? null : World.getInstance().getPlayer(data.warActiveTargetOid);
		return ((target != null) && isWarEnemy(phantom, target)) ? target : null;
	}

	/** Keeps the engagement's target field and the decision log current. */
	private void followTarget(Player phantom, PhantomData data, WarBattles.Order order, Player target)
	{
		if (target != null)
		{
			data.pvpTargetOid = target.getObjectId(); // still non-zero: the party tick stays aside
			if ((target.getObjectId() == order.focusOid()) && (data.warLoggedFocus != order.focusOid()))
			{
				data.warLoggedFocus = order.focusOid();
				note(data, "Took the call on " + target.getName());
			}
		}
		else
		{
			data.pvpTargetOid = WAR_NO_TARGET;
		}
	}

	/** @return whether {@code other} is a living enemy: its clan and the fighter's are at mutual war */
	static boolean isWarEnemy(Player me, Player other)
	{
		if ((other == null) || other.isDead() || (other == me))
		{
			return false;
		}
		final Clan mine = me.getClan();
		final Clan theirs = other.getClan();
		return (mine != null) && (theirs != null) && (mine != theirs) && mine.isAtWarWith(theirs) && theirs.isAtWarWith(mine);
	}

	private static double reachOf(Player phantom, PhantomData data)
	{
		return data.mage ? (MAGE_CAST_RANGE + MAGE_RANGE_TOLERANCE) : (phantom.getPhysicalAttackRange() + 80);
	}

	private static boolean hitRecently(PhantomData data, long now)
	{
		return (now - data.warHitAt) <= HIT_MEMORY_MS;
	}

	// ------------------------------------------------------------------ movement

	/** Walks to a slot (the band slot, or the rally point while falling back) when the rules say it should move. */
	private static void walkToSlot(Player phantom, int x, int y, int z)
	{
		if ((x == 0) && (y == 0))
		{
			return; // the battle gave no slot
		}
		if (!WarBattleRules.shouldMove(phantom.calculateDistance2D(x, y, z), phantom.isCastingNow()) || phantom.isMoving())
		{
			return;
		}
		final Location destination = GeoEngine.getInstance().getValidLocation(phantom, new Location(x, y, z));
		phantom.setRunning();
		phantom.getAI().setIntention(Intention.MOVE_TO, destination);
	}

	/**
	 * A rout: no fight. The bot walks away from the enemy's centre (a destination made valid with geodata, re-issued each time it stops); once no
	 * enemy is within {@link WarBattleRules#ROUT_ESCAPE_CLEARANCE} it reads a Scroll of Escape if it carries one, as a player clan routs. With no
	 * scroll it keeps walking away until the battle releases it.
	 */
	private static void routAway(Player phantom, List<Fighter> enemies)
	{
		if (phantom.isCastingNow())
		{
			return;
		}
		if (!WarBattleRules.enemyWithin(enemies, phantom.getX(), phantom.getY(), WarBattleRules.ROUT_ESCAPE_CLEARANCE) && readEscape(phantom))
		{
			return;
		}
		if (phantom.isMoving())
		{
			return;
		}
		final double[] centre = WarBattleRules.centre(enemies);
		if (centre == null)
		{
			return; // nobody left to run from
		}
		final double[] away = WarBattleRules.routPoint(phantom.getX(), phantom.getY(), centre[0], centre[1], ROUT_STEP);
		final double dx = away[0] - phantom.getX();
		final double dy = away[1] - phantom.getY();
		Location destination = null;
		for (double turn : ROUT_TURNS)
		{
			final double cos = Math.cos(turn);
			final double sin = Math.sin(turn);
			final Location valid = GeoEngine.getInstance().getValidLocation(phantom, new Location((int) (phantom.getX() + ((dx * cos) - (dy * sin))), (int) (phantom.getY() + ((dx * sin) + (dy * cos))), phantom.getZ()));
			if (Math.hypot(valid.getX() - phantom.getX(), valid.getY() - phantom.getY()) >= MIN_ROUT_PROGRESS)
			{
				destination = valid;
				break;
			}
		}
		if (destination == null)
		{
			return; // walled in on every side tried: it stands (the battle's rout release still frees it)
		}
		phantom.setTarget(null);
		phantom.setRunning();
		phantom.getAI().setIntention(Intention.MOVE_TO, destination);
	}

	/** Reads one Scroll of Escape through its item handler, as a player does. @return whether the read started */
	private static boolean readEscape(Player phantom)
	{
		final Item scroll = phantom.getInventory().getItemByItemId(LIVING_ESCAPE_ID);
		final IItemHandler handler = (scroll == null) ? null : ItemHandler.getInstance().getHandler(scroll.getEtcItem());
		if ((handler == null) || !handler.onItemUse(phantom, scroll, false))
		{
			return false;
		}
		phantom.setTarget(null);
		return true;
	}

	// ------------------------------------------------------------------ support

	/** Heal triage, group heal, recharge, then rez. @return whether it cast or is casting */
	private boolean tendAllies(Player healer, PhantomData data, List<Fighter> party, List<Fighter> side, List<Fighter> enemies, boolean isHealer)
	{
		if (!isHealer)
		{
			return false;
		}
		if (healer.isCastingNow())
		{
			return true;
		}
		if (party.isEmpty() && side.isEmpty())
		{
			return false; // no snapshot yet: nothing to pick from
		}
		if (WarBattleRules.groupHeal(party, FakePlayersConfig.PHANTOM_HEALER_GROUP_HEAL_HP) && castGroupHeal(healer))
		{
			return true;
		}
		final int pick = WarBattleRules.pickHealTarget(party, side);
		if (pick != 0)
		{
			final Player patient = (pick == healer.getObjectId()) ? healer : World.getInstance().getPlayer(pick);
			if ((patient != null) && castHeal(healer, patient))
			{
				return true;
			}
			if ((patient != null) && (patient != healer) && approachPatient(healer, patient, enemies))
			{
				return true;
			}
		}
		final int recharge = WarBattleRules.rechargeTarget(party);
		if ((recharge != 0) && (recharge != healer.getObjectId()) && castRecharge(healer, World.getInstance().getPlayer(recharge)))
		{
			return true;
		}
		return tryRez(healer, data, party, side, enemies);
	}

	/** The longest cast range among the single heals the healer knows (with its radius), or 0 when it knows none. */
	private static double healRange(Player healer)
	{
		double range = 0;
		for (int id : TEAM_HEAL_SKILLS)
		{
			final Skill skill = healer.getKnownSkill(id);
			if (skill != null)
			{
				range = Math.max(range, skill.getCastRange() + healer.getTemplate().getCollisionRadius());
			}
		}
		return range;
	}

	/**
	 * A patient out of cast range: the healer walks toward it, stopping in range and never inside an enemy's melee reach plus a margin.
	 * @return whether it is walking (or already moving) toward the patient
	 */
	private static boolean approachPatient(Player healer, Player patient, List<Fighter> enemies)
	{
		final double range = healRange(healer);
		if ((range <= 0) || (healer.calculateDistance3D(patient) <= range))
		{
			return false; // no heal known, or in range (the cast failed for another reason)
		}
		if (healer.isMoving())
		{
			return true;
		}
		double reach = WarBattleRules.DEFAULT_MELEE_REACH;
		for (Fighter e : enemies)
		{
			final Player enemy = e.standing() && e.role().isMelee() ? World.getInstance().getPlayer(e.id()) : null;
			if (enemy != null)
			{
				reach = Math.max(reach, enemy.getPhysicalAttackRange());
			}
		}
		final double[] point = WarBattleRules.approachPoint(healer.getX(), healer.getY(), patient.getX(), patient.getY(), range - 50, reach, enemies); // 50 inside range: the patient moves
		if (point == null)
		{
			return false; // no safe step closer: it holds and does its other work
		}
		final Location destination = GeoEngine.getInstance().getValidLocation(healer, new Location((int) point[0], (int) point[1], patient.getZ()));
		healer.setRunning();
		healer.getAI().setIntention(Intention.MOVE_TO, destination);
		return true;
	}

	private static boolean castHeal(Player healer, Player patient)
	{
		final double percent = (patient.getCurrentHp() * 100.0) / patient.getMaxHp();
		for (int id : TEAM_HEAL_SKILLS)
		{
			if ((id == 1217) && (percent > 50))
			{
				continue; // the slow heal only when it is bad
			}
			final Skill skill = healer.getKnownSkill(id);
			if ((skill == null) || ((patient != healer) && (healer.calculateDistance3D(patient) > (skill.getCastRange() + healer.getTemplate().getCollisionRadius()))))
			{
				continue;
			}
			if (PhantomPartyManager.canCastSupportSkill(healer, skill, patient))
			{
				healer.setTarget(patient);
				healer.doCast(skill);
				return true;
			}
		}
		return false;
	}

	/** The group heal the party support code would pick: the strongest castable one, or the module's choice among them. */
	private static boolean castGroupHeal(Player healer)
	{
		final List<Skill> options = new ArrayList<>();
		for (int id : PhantomPartyManager.GROUP_HEAL_PRIORITY)
		{
			final Skill skill = healer.getKnownSkill(id);
			if ((skill != null) && !healer.isSkillDisabled(skill) && (healer.getCurrentMp() >= skill.getMpConsume()) && PhantomBuffs.canAffordReagent(healer, skill) && PhantomPartyManager.canCastSupportSkill(healer, skill, healer))
			{
				options.add(skill);
			}
		}
		if (options.isEmpty())
		{
			return false;
		}
		final Skill skill = ModuleSupport.choose(healer, healer, ModuleSupport.Category.GROUP_HEAL, options.get(0), options);
		healer.setTarget(healer); // a party heal resolves the whole party from the caster
		healer.doCast(skill);
		return true;
	}

	private static boolean castRecharge(Player healer, Player mage)
	{
		final Skill skill = healer.getKnownSkill(RECHARGE_SKILL_ID);
		// A class that knows Recharge itself cannot be recharged in Interlude.
		if ((skill == null) || (mage == null) || mage.isDead() || (mage.getKnownSkill(RECHARGE_SKILL_ID) != null) || (healer.calculateDistance2D(mage) > SUPPORT_RANGE) || !PhantomPartyManager.canCastSupportSkill(healer, skill, mage))
		{
			return false;
		}
		healer.setTarget(mage);
		healer.doCast(skill);
		return true;
	}

	/** Raises the nearest dead ally the rules allow: its own party's corpses first, then its side's. */
	private boolean tryRez(Player healer, PhantomData data, List<Fighter> party, List<Fighter> side, List<Fighter> enemies)
	{
		final Skill res = healer.getKnownSkill(RES_SKILL_ID);
		if ((res == null) || healer.isSkillDisabled(res) || (healer.getCurrentMp() < res.getMpConsume()))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		Player best = pickCorpse(healer, party, party, enemies, now);
		if (best == null)
		{
			best = pickCorpse(healer, side, party, enemies, now);
		}
		if ((best == null) || !PhantomPartyManager.canCastSupportSkill(healer, res, best) || !PhantomBuffs.claimRes(best.getObjectId(), healer.getObjectId(), RES_CLAIM_MS))
		{
			return false;
		}
		REZ_BY.put(best.getObjectId(), healer.getObjectId());
		healer.setTarget(best);
		healer.doCast(res);
		note(data, "Rezzed " + best.getName());
		return true;
	}

	private static Player pickCorpse(Player healer, List<Fighter> candidates, List<Fighter> party, List<Fighter> enemies, long now)
	{
		Player best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Fighter f : candidates)
		{
			if (!f.dead() || (f.id() == healer.getObjectId()))
			{
				continue;
			}
			final Player corpse = World.getInstance().getPlayer(f.id());
			if ((corpse == null) || !corpse.isDead() || corpse.isReviveRequested() || PhantomBuffs.isResClaimed(corpse.getObjectId(), healer.getObjectId(), now))
			{
				continue;
			}
			final double distance = healer.calculateDistance2D(corpse);
			if ((distance > SUPPORT_RANGE) || (distance >= bestDistance) || !WarBattleRules.mayResurrect(party, enemies, corpse.getX(), corpse.getY()))
			{
				continue;
			}
			best = corpse;
			bestDistance = distance;
		}
		return best;
	}

	/** At the rally point with no enemy near, a buffer re-casts the party buffs that lapsed, through the shared reservations. */
	private static boolean rebuff(Player buffer, List<Fighter> party, List<Fighter> enemies)
	{
		if (buffer.isCastingNow())
		{
			return true;
		}
		for (Fighter e : enemies)
		{
			if (e.standing() && (e.distanceTo(buffer.getX(), buffer.getY()) <= REBUFF_CLEAR_RANGE))
			{
				return false;
			}
		}
		for (Fighter f : party)
		{
			if (!f.standing())
			{
				continue;
			}
			final Player target = (f.id() == buffer.getObjectId()) ? buffer : World.getInstance().getPlayer(f.id());
			if ((target == null) || ((target != buffer) && (buffer.calculateDistance2D(target) > SUPPORT_RANGE)))
			{
				continue;
			}
			// The party support's plan for a member's buffs: its archetype kit (no tank-avoided buffs), the module's filter and plan, then MP/reagent,
			// the party-buff check and the shared reservations.
			final boolean caster = PhantomBuffs.isCaster(target);
			final boolean tank = PhantomPartyManager.isTankTarget(target);
			final List<Skill> known = new ArrayList<>();
			for (Skill skill : buffer.getAllSkills())
			{
				if (PhantomPartySupport.isBuffSkill(skill))
				{
					known.add(skill);
				}
			}
			final List<Skill> kit = ModuleSupport.buffs(buffer, known);
			final List<Skill> corePick = new ArrayList<>();
			for (Skill buff : kit)
			{
				if (PhantomBuffs.wanted(buff.getId(), caster, PhantomBuffs.Tier.MEMBER) && !(tank && PhantomBuffs.tankAvoids(buff.getId())))
				{
					corePick.add(buff);
				}
			}
			for (Skill buff : PhantomBuffPlans.forTarget(buffer, target, corePick, known))
			{
				if (!PhantomBuffPlans.canAfford(buffer, buff) || !PhantomBuffPlans.groupAllowed(buffer, buff) || !PhantomBuffs.needsBuff(target, buff, REBUFF_REFRESH_SECONDS) //
					|| PhantomBuffs.coveredByOtherBuffer(target, buff) || buffer.isSkillDisabled(buff) || !PhantomPartyManager.canCastSupportSkill(buffer, buff, target))
				{
					continue;
				}
				if (!PhantomBuffs.reserveBuff(target.getObjectId(), buff, buffer.getObjectId(), PhantomBuffs.buffHoldMillis(buff)))
				{
					continue; // another buffer is landing it
				}
				buffer.setTarget(PhantomBuffPlans.isGroupBuff(buff) ? buffer : target); // a party or clan buff resolves its reach from the caster
				buffer.doCast(buff);
				return true;
			}
		}
		return false;
	}

	/** Casts the crowd control the battle claimed for this fighter. @return whether it cast */
	private static boolean castCc(Player phantom, WarBattles.Order order)
	{
		if ((order.ccTargetOid() == 0) || (order.ccSkillId() == 0) || phantom.isCastingNow())
		{
			return false;
		}
		final Skill skill = phantom.getKnownSkill(order.ccSkillId());
		final Player target = World.getInstance().getPlayer(order.ccTargetOid());
		if ((skill == null) || !isWarEnemy(phantom, target) || (phantom.calculateDistance3D(target) > (skill.getCastRange() + phantom.getTemplate().getCollisionRadius())) || !PhantomPartyManager.canCastSupportSkill(phantom, skill, target))
		{
			return false;
		}
		phantom.setTarget(target);
		phantom.doCast(skill);
		return true;
	}

	// ------------------------------------------------------------------ death and log

	/** A dead war fighter: tells the battle once, then accepts a resurrection and rejoins. The battle (not this loop) releases it. */
	private void tendDead(Player phantom, PhantomData data, WarBattles battles)
	{
		phantom.setAutoPlaying(false);
		if (!data.warWasDead)
		{
			data.warWasDead = true;
			final Player killer = (data.warKillerOid == 0) ? null : World.getInstance().getPlayer(data.warKillerOid);
			battles.onDeath(phantom.getObjectId(), data.warKillerOid);
			note(data, "Died to " + ((killer != null) ? killer.getName() : "an enemy"));
		}
		if (phantom.isReviveRequested())
		{
			phantom.reviveAnswer(1); // the party healer's resurrection; HotColdHandoff.live() does not run for a bot the battle holds
		}
	}

	private static void noteStance(Player phantom, PhantomData data, WarBattleRules.Stance stance)
	{
		final WarBattleRules.Stance before = data.warStance;
		data.warStance = stance;
		if ((before == null) || (before == stance))
		{
			return;
		}
		if ((stance == WarBattleRules.Stance.FALL_BACK) || (stance == WarBattleRules.Stance.ROUT))
		{
			note(data, "Fell back");
		}
		else if ((before == WarBattleRules.Stance.REGROUP) && ((stance == WarBattleRules.Stance.ENGAGE) || (stance == WarBattleRules.Stance.HOLD)))
		{
			note(data, "Regrouped");
		}
	}

	/** One decision-log line for a living bot's row (once per event: callers only call on a change). */
	private static void note(PhantomData data, String text)
	{
		if (data.livingBotId > 0)
		{
			LivingPopulationManager.getInstance().noteDecision(data.livingBotId, text);
		}
	}
}
