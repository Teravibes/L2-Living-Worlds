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
package org.l2jmobius.gameserver.managers;

import static org.l2jmobius.gameserver.managers.PhantomPartyManager.*;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.managers.PhantomManager.PartyRole;
import org.l2jmobius.gameserver.managers.PhantomPartyManager.*;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.skill.Skill;

/** Where party phantoms stand and walk: following, formation, caster and rear positions, kiting, camps and pulls, resting. Bodies moved unchanged from {@link PhantomPartyManager}; state stays in the manager. */
final class PhantomPartyMovement
{
	private final PhantomPartyManager _mgr;

	PhantomPartyMovement(PhantomPartyManager owner)
	{
		_mgr = owner;
	}

	/**
	 * Recruit-only AutoPlay handoff: let the party tick handle downtime before another mob is selected, and keep the
	 * scanner off a member the PvP tick is driving. A free-hunting member keeps AutoPlay running (monster target mode),
	 * so without this the scanner dropped the player target for the nearest monster every pass while the PvP tick put
	 * the player back, and the member ran back and forth between the two (FPC-279).
	 */
	public boolean deferFreeHuntScan(Player player)
	{
		final Member state = _mgr._members.get(player.getObjectId());
		if (state == null)
		{
			return false;
		}
		if (PhantomManager.getInstance().isPvpEngaged(player))
		{
			return true; // the PvP engagement owns its target until it ends
		}
		if (state.assist || state.holding || !state.partied || (state.owner == null) || _mgr._camps.containsKey(state.owner.getObjectId()))
		{
			return false;
		}
		final WorldObject target = player.getTarget();
		final int deadTargetId = ((target instanceof Monster monster) && monster.isDead()) ? monster.getObjectId() : 0;
		final boolean betweenKills = !(target instanceof Monster monster) || monster.isDead();
		final boolean recovery = betweenKills && (mpRecovery(state, false, false) == PhantomPartyDowntime.Recovery.REST);
		return state.downtime.deferScan(deadTargetId, recovery, System.currentTimeMillis());
	}

	/**
	 * Teleports a recruited member and finalizes it for a clientless player ({@code onTeleported} re-spawns +
	 * broadcasts; without it the member shows on radar but renders for nobody), then re-grabs follow on arrival.
	 */
	void teleportMember(Member state, Location destination)
	{
		final Player npc = state.npc;
		npc.abortCast();
		npc.teleToLocation(destination);
		npc.onTeleported();
		npc.broadcastUserInfo();
		// Commit to the destination: wait here for the leader rather than letting the follow watchdog immediately
		// teleport us back to where the leader still is (that was the "everyone tped to the player's spot" bug).
		state.travelUntil = System.currentTimeMillis() + TRAVEL_GRACE;
	}

	/**
	 * This member's personal formation slot around {@code target}: a stable per-member compass direction and
	 * distance, geo-validated. Following the SLOT instead of the target keeps a travelling party spread out like
	 * people, instead of every member converging on the leader's exact tile via the shared engine follow.
	 * <p>
	 * The slot is validated from the TARGET's side (leader -> slot), never from the member's: validating from the
	 * member clips a slot behind a wall to the member's side of it, so the member "arrived" at the wall and stood
	 * there (the stuck-at-the-gate bug). Leader-side validation only keeps the slot out of solid geometry around
	 * the leader; the member's own walk to it goes through real pathfinding (MOVE_TO), which routes around walls.
	 */
	Location formationSpot(Member state, Creature target)
	{
		final int x = target.getX() + (int) (Math.cos(state.formAngle) * state.formDist);
		final int y = target.getY() + (int) (Math.sin(state.formAngle) * state.formDist);
		return GeoEngine.getInstance().getValidLocation(target, new Location(x, y, target.getZ()));
	}

	/**
	 * "move" order: steps off the leader's walking line (to the side the member already leans to, or the other side
	 * when a wall is there) and turns its formation slot to that side, so it keeps following beside the leader instead
	 * of walking back into the way. A sitting member stands up first.
	 */
	void stepAside(Member state, Player owner)
	{
		final Player npc = state.npc;
		if ((state.owner != owner) || npc.isMovementDisabled() || (npc.calculateDistance2D(owner) > PhantomMoveAside.RANGE))
		{
			return;
		}
		if (npc.isSitting())
		{
			state.sitOrdered = false;
			state.restToFull = false;
			state.noSitUntil = System.currentTimeMillis() + STAND_SUPPRESS;
			npc.standUp();
			ThreadPool.schedule(() ->
			{
				if (_mgr._members.containsKey(npc.getObjectId()) && !npc.isDead() && !npc.isSitting())
				{
					stepAside(state, owner);
				}
			}, MOVE_ASIDE_STAND_DELAY);
			return;
		}
		Location spot = null;
		double bestMiss = Double.MAX_VALUE;
		for (int[] side : PhantomMoveAside.sideSpots(owner.getX(), owner.getY(), owner.getHeading(), npc.getX(), npc.getY()))
		{
			final Location valid = GeoEngine.getInstance().getValidLocation(npc, new Location(side[0], side[1], npc.getZ()));
			final double miss = Math.hypot(valid.getX() - side[0], valid.getY() - side[1]);
			if (miss < bestMiss)
			{
				bestMiss = miss;
				spot = valid;
			}
			if (miss <= FORMATION_TOLERANCE)
			{
				break; // the preferred side is open
			}
		}
		state.formAngle = Math.atan2(spot.getY() - owner.getY(), spot.getX() - owner.getX()) + ((Rnd.nextDouble() - 0.5) * 0.4);
		state.asideUntil = System.currentTimeMillis() + PhantomMoveAside.HOLD_MS;
		state.moveDelayUntil = 0;
		state.stuckTicks = 0;
		if (npc.isAttackingNow())
		{
			npc.abortAttack();
		}
		npc.setRunning();
		npc.getAI().setIntention(Intention.MOVE_TO, spot);
		state.lastDestX = spot.getX();
		state.lastDestY = spot.getY();
	}

	/**
	 * Keeps a member moving to its formation slot around {@code target}, re-kicking a stalled walk and teleporting
	 * it to catch up if it gets stuck or falls a long way behind - so a recruit never says "coming" while standing
	 * still. Members start moving after their personal jitter (not all on the same tick) and hold once settled in
	 * their slot, so a travelling party reads as individuals, not a stack.
	 */
	void driveFollow(Member state, Player target)
	{
		final Player npc = state.npc;
		if (npc.isSitting())
		{
			return;
		}
		final Location spot = formationSpot(state, target);
		// Fallen far behind (the leader teleported or outran it): catch up by teleport, checked FIRST and
		// unconditionally - it used to sit below the "settled" check, which a wall-clipped slot could satisfy
		// while the leader was a zone away, so the teleport never fired.
		if (npc.calculateDistance2D(target) > CATCHUP_TP_RANGE)
		{
			npc.abortCast();
			npc.teleToLocation(new Location(spot.getX() + Rnd.get(-40, 40), spot.getY() + Rnd.get(-40, 40), spot.getZ()));
			npc.onTeleported();
			npc.broadcastUserInfo();
			state.stuckTicks = 0;
			state.moveDelayUntil = 0;
			state.lastX = npc.getX();
			state.lastY = npc.getY();
			return;
		}
		// Just stepped out of the leader's way ("move"): let the side-step finish before tracking the slot again.
		if (System.currentTimeMillis() < state.asideUntil)
		{
			state.stuckTicks = 0;
			state.lastX = npc.getX();
			state.lastY = npc.getY();
			return;
		}
		// Settled means near the slot AND actually near the follow target - distance to the slot alone is not
		// enough, because geometry can put the reachable end of a path short of the true slot.
		if ((npc.calculateDistance2D(spot) <= FORMATION_TOLERANCE) && (npc.calculateDistance2D(target) <= (FORMATION_MAX_DIST + FORMATION_TOLERANCE + 130)))
		{
			// Settled in the slot - hold, and re-arm the start-up stagger for the next time the leader moves off.
			state.stuckTicks = 0;
			state.moveDelayUntil = 0;
			state.lastX = npc.getX();
			state.lastY = npc.getY();
			return;
		}
		// Starting from a standstill: wait out this member's personal beat first, so the party doesn't lurch into
		// motion as one. Already-moving members just keep tracking the slot.
		if (!npc.isMoving())
		{
			final long now = System.currentTimeMillis();
			if (state.moveDelayUntil == 0)
			{
				state.moveDelayUntil = now + state.moveJitter;
				if (state.moveJitter > 0)
				{
					return;
				}
			}
			else if (now < state.moveDelayUntil)
			{
				return;
			}
		}
		state.moveDelayUntil = 0;
		if ((Math.abs(npc.getX() - state.lastX) + Math.abs(npc.getY() - state.lastY)) < 30)
		{
			state.stuckTicks++;
		}
		else
		{
			state.stuckTicks = 0;
		}
		if (state.stuckTicks >= 4) // blocked walk (bad path, clipped slot, crowd): pop through to the slot
		{
			npc.abortCast();
			npc.teleToLocation(new Location(spot.getX() + Rnd.get(-40, 40), spot.getY() + Rnd.get(-40, 40), spot.getZ()));
			npc.onTeleported();
			npc.broadcastUserInfo();
			state.stuckTicks = 0;
		}
		// Re-path only when idle or the slot has drifted (the leader ran on) - not every tick, which caused the
		// whole party to re-path on one shared heartbeat.
		else if (!npc.isMoving() || ((Math.abs(spot.getX() - state.lastDestX) + Math.abs(spot.getY() - state.lastDestY)) > FORMATION_REISSUE_DELTA))
		{
			npc.setRunning();
			npc.getAI().setIntention(Intention.MOVE_TO, spot);
			state.lastDestX = spot.getX();
			state.lastDestY = spot.getY();
		}
		state.lastX = npc.getX();
		state.lastY = npc.getY();
	}

	/** Runs before upkeep and the archer starvation gate, while AutoPlay yields through deferFreeHuntScan. */
	boolean freeHuntDowntime(Member state)
	{
		final Player npc = state.npc;
		final long now = System.currentTimeMillis();
		final double ownerDistance = npc.calculateDistance2D(state.owner);
		if ((ownerDistance > LEASH_RANGE) || (state.regrouping && (ownerDistance > SUPPORT_RANGE)) || ((ownerDistance > SUPPORT_RANGE) && (npc.isSitting() || (restNeed(state) < PhantomPartyDowntime.REST_SIT))))
		{
			state.regrouping = true;
			state.downtime.pause(now);
			state.lootClaimOid = 0;
			standIfSitting(npc);
			if (!npc.isSitting() && !npc.isParalyzed())
			{
				driveFollow(state, state.owner);
			}
			return true;
		}
		state.regrouping = false;
		if (npc.isSitting())
		{
			state.downtime.pause(now);
			if (restForMp(state) || npc.isParalyzed())
			{
				return true;
			}
		}
		final Monster target = (npc.getTarget() instanceof Monster monster) && !monster.isDead() ? monster : null;
		final boolean fighting = (target != null) && (npc.isAttackingNow() || target.isInCombat());
		final Weapon weapon = npc.getActiveWeaponItem();
		final boolean starved = castsSpells(state) ? ((target == null) || (PhantomPlaystyleEngine.combatAvailability(npc, target, state.play, _mgr.healerReady(state), underAttack(npc), mpReserve(state.role), state.role.name()) == PhantomCombatPolicy.Availability.UNAVAILABLE)) : ((state.role == PartyRole.ARCHER) && (weapon != null) && (npc.getCurrentMp() < weapon.getMpConsume()));
		if ((target != null) && (mpRecovery(state, fighting, starved) != PhantomPartyDowntime.Recovery.REST))
		{
			state.downtime.resume();
			return false; // finish an affordable fight; threat also prevents sitting
		}
		state.downtime.pause(now);
		if (target != null)
		{
			// An exhausted member can yield an unthreatened fight rather than stare at its target forever.
			npc.abortAttack();
			npc.setTarget(null);
			npc.getAI().setIntention(Intention.IDLE);
			npc.getAI().clientStopMoving(null);
		}
		if (npc.isAttackingNow() || npc.isParalyzed())
		{
			return true;
		}
		if ((state.role == PartyRole.BOUNTY_HUNTER) && (state.fieldSweepingInProcess || _mgr.checkForSweepableMobs(state)))
		{
			_mgr.runSweepOnSelectedCorpses(state);
			return true; // keep AutoPlay paused until sweep acceptance, before loot or a new pull
		}
		if (_mgr.collectLoot(state) || restForMp(state))
		{
			return true;
		}
		state.downtime.resume();
		return false;
	}

	/**
	 * One camp-mode tick for a combat member. The party holds at the anchor and fights only what is at the camp; the
	 * designated puller runs out to fetch the next mob when the camp is clear and drags it home.
	 */
	void campTick(Member state, Camp camp)
	{
		final Player npc = state.npc;
		final long now = System.currentTimeMillis();
		final boolean isPuller = (npc.getObjectId() == camp.pullerId);

		// Retire a finished pull run - delivered to camp, the mob died, or the fetch timed out (mob stuck/unreachable) -
		// and start the rest beat before the next one.
		// A puller back at camp with a mob that never latched on (the pull missed) also ends the run, and that mob is
		// skipped for a while: it used to wait out the timeout and then run back to the same mob, forever (FPC-315).
		final boolean failedRun = isPuller && (camp.pulling != null) && !camp.pulling.isDead() && (camp.pulling.calculateDistance2D(camp.anchor) > CAMP_ENGAGE_RANGE) //
			&& (((npc.calculateDistance2D(camp.anchor) <= CAMP_ENGAGE_RANGE) && camp.hauling && (camp.pulling.getMostHated() != npc)) || ((now - camp.pullStartedAt) > PULL_TIMEOUT));
		if (isPuller && (camp.pulling != null) //
			&& (camp.pulling.isDead() //
				|| ((npc.calculateDistance2D(camp.anchor) <= CAMP_ENGAGE_RANGE) && (camp.pulling.calculateDistance2D(camp.anchor) <= CAMP_ENGAGE_RANGE)) //
				|| failedRun))
		{
			if (failedRun)
			{
				camp.skipOid = camp.pulling.getObjectId();
				camp.skipUntil = now + PULL_SKIP_MS;
			}
			camp.pulling = null;
			camp.hauling = false;
			camp.pullTagged = false;
			camp.tagMissed = false;
			camp.nextPullAt = now + PULL_INTERVAL;
		}

		final Monster focus = campFocus(state, camp);
		if (focus != null)
		{
			// Something is at the camp - everyone (the puller too, between runs) burns it down here.
			if (_mgr.engageFocus(state, focus))
			{
				return;
			}
			// a mage that ran dry falls through to rest at camp
		}
		else if (isPuller && (camp.pulling != null))
		{
			haulBack(state, camp); // actively dragging one home
			return;
		}
		else if (isPuller && (now >= camp.nextPullAt))
		{
			runPull(state, camp, now); // camp clear and off the rest beat: go fetch the next mob
			return;
		}
		// Idle camp fighter or a resting puller: collect the drops around the camp first (FakePlayerPartyPickup).
		if ((focus == null) && _mgr.collectLoot(state))
		{
			return;
		}
		// Idle camp fighter, a resting puller, or a dry mage: recover MP when safe, then hold at the anchor.
		if (restForMp(state))
		{
			return;
		}
		holdAtCamp(state, camp.anchor);
	}

	/** The nearest live, non-raid mob within {@link PhantomPartyManager#CAMP_ENGAGE_RANGE} of the camp anchor - what the camp fights. */
	Monster campFocus(Member state, Camp camp)
	{
		final Player npc = state.npc;
		Monster best = null;
		double bestD = Double.MAX_VALUE;
		// Scan around the member a little wider than the engage radius (it stands up to a formation slot off the anchor)
		// then filter to mobs actually at the camp, so the party never wanders off to a mob the puller didn't bring in.
		for (Monster mob : World.getInstance().getVisibleObjectsInRange(npc, Monster.class, CAMP_ENGAGE_RANGE + (2 * FORMATION_MAX_DIST)))
		{
			if (mob.isDead() || mob.isRaid() || PhantomManager.isPhantomForbiddenTarget(mob))
			{
				continue;
			}
			final double d = mob.calculateDistance2D(camp.anchor);
			if ((d <= CAMP_ENGAGE_RANGE) && (d < bestD))
			{
				bestD = d;
				best = mob;
			}
		}
		return best;
	}

	/** The puller heads out to tag the nearest free mob and start dragging it home (or recovers first if hurt). */
	private void runPull(Member state, Camp camp, long now)
	{
		final Player npc = state.npc;
		if (npc.getCurrentHpPercent() < PULL_RETREAT_HP) // too hurt to pull - recover at camp first
		{
			if (restForMp(state))
			{
				return;
			}
			holdAtCamp(state, camp.anchor);
			return;
		}
		final Monster prey = findPullTarget(state, camp);
		if (prey == null)
		{
			camp.nextPullAt = now + PULL_INTERVAL; // nothing free nearby - wait a beat and rescan
			if (restForMp(state))
			{
				return;
			}
			holdAtCamp(state, camp.anchor);
			return;
		}
		camp.pulling = prey;
		camp.hauling = false;
		camp.pullTagged = false;
		camp.tagMissed = false;
		camp.pullStartedAt = now;
		standIfSitting(npc);
		npc.setTarget(prey);
		npc.setRunning();
		npc.getAI().setIntention(Intention.ATTACK, prey); // run out and tag it (a skill opener lands once in range, see haulBack)
		_mgr.bark(state, "You're the camp's puller and you're running out to grab " + prey.getName() + " to bring back to the party. Say it in one very short line.", "pulling, get ready");
	}

	/** Drag the current pull home: grab another free mob if a multi-pull has room, else leg it back to the anchor. */
	private void haulBack(Member state, Camp camp)
	{
		final Player npc = state.npc;
		final Monster prey = camp.pulling;
		if (prey == null)
		{
			return;
		}
		// A pull-tag skill (tank taunt / nuker tag) is still going out - let it finish before any branch below
		// re-issues a move or attack that would interrupt it. Physical body-pulling never trips this (auto-attack
		// is not a cast), so it only holds for the ranged opener.
		if (npc.isCastingNow())
		{
			return;
		}
		// Multi-pull: chain another free mob if we still have room and one is right beside us.
		if (mobsHating(npc) < camp.pullSize)
		{
			final Monster extra = findPullTarget(state, camp);
			if ((extra != null) && (npc.calculateDistance2D(extra) <= PULL_GRAB_RANGE))
			{
				camp.hauling = false;
				standIfSitting(npc);
				npc.setTarget(extra);
				npc.setRunning();
				npc.getAI().setIntention(Intention.ATTACK, extra);
				return;
			}
		}
		// Have a load on us (or nothing else close): run back to camp, dragging whatever aggroed. Issue the MOVE_TO
		// once (not every tick - that re-paths and stutters the run) and only re-nudge it if the run stalls.
		// camp.pullTagged: once a ranged opener has been thrown, head home IMMEDIATELY even if the tag's hate has not
		// registered yet this tick - otherwise the body-pull branch below would run a caster INTO melee in that gap
		// (the "stopped at range, then got dragged onto the mob mid/after cast and died" bug).
		final boolean latched = (mobsHating(npc) > 0) || (prey.getMostHated() == npc);
		if (!latched && camp.pullTagged && ((System.currentTimeMillis() - camp.pullTaggedAt) > PULL_TAG_CONFIRM))
		{
			// The opener went out but nothing hates the puller: it missed or was resisted. Stop running home with nothing
			// behind it, and body-pull the mob for the rest of this run (FPC-315).
			camp.pullTagged = false;
			camp.tagMissed = true;
			camp.hauling = false;
		}
		if (latched || camp.pullTagged)
		{
			if (!camp.hauling || !npc.isMoving())
			{
				npc.setRunning();
				npc.getAI().setIntention(Intention.MOVE_TO, new Location(camp.anchor.getX(), camp.anchor.getY(), camp.anchor.getZ()));
				camp.hauling = true;
			}
			return;
		}
		// Nothing has latched on yet. A ranged puller opens with a skill once it has closed to cast range - a TANK
		// taunts, a nuker fires its use="PULL" tag - so it does not run into melee to body-pull. A puller still out of
		// range, low on MP, or with no pull skill falls through and body-pulls exactly as before.
		if (tryPullTag(state, camp, prey))
		{
			return;
		}
		camp.hauling = false;
		standIfSitting(npc);
		npc.setTarget(prey);
		npc.setRunning();
		npc.getAI().setIntention(Intention.ATTACK, prey);
	}

	/**
	 * The puller's ranged pull opener, fired at most once per pull run and only once the puller is in cast range: a
	 * TANK grabs the mob with the manager-owned taunt (Aggression - single-target, long range, hate without needing
	 * to land damage); any other class fires the cheap single-target nuke its playstyle marks {@code use="PULL"}. This
	 * is what makes a nuker shoot the mob instead of running into melee, and a tank pull with hate instead of its face.
	 * Returns {@code false} - so the caller body-pulls as before - when the puller has no pull skill, is still closing,
	 * is low on MP, or the opener is on cooldown / refused by the core.
	 * @return {@code true} if a skill cast launched this tick (caller skips the body-pull attack re-issue)
	 */
	private boolean tryPullTag(Member state, Camp camp, Monster prey)
	{
		if (camp.pullTagged || camp.tagMissed) // already opened this run (or it missed) - the body-pull carries it from here
		{
			return false;
		}
		final Player npc = state.npc;
		if (npc.isCastingNow()) // a tag launched on an earlier tick is still going out - let it finish
		{
			return true;
		}
		// TANK: pull with Aggression, which is manager-owned and so never listed in the playstyle. Resolve it lazily
		// (the tank may not have taunted yet this session) exactly as maintainThreat does.
		if (state.role == PartyRole.TANK)
		{
			_mgr.resolveTaunts(state);
			if (castable(npc, state.aggression) && (npc.calculateDistance2D(prey) <= state.aggression.getCastRange()))
			{
				standIfSitting(npc);
				// Drop the run-out ATTACK pursuit BEFORE casting: it seeks melee range, and left active it drags the
				// puller onto the mob during the cast. Stand where we are, tag, then haulBack runs the mob home.
				npc.getAI().setIntention(Intention.IDLE);
				npc.setTarget(prey);
				castManaged(state, state.aggression);
				if (npc.isCastingNow() || npc.isCastingSimultaneouslyNow())
				{
					camp.pullTagged = true;
					camp.pullTaggedAt = System.currentTimeMillis() + Math.max(0, state.aggression.getHitTime());
					return true;
				}
			}
			return false; // out of range / on cooldown / core refused - keep closing and body-pull, retry next tick
		}
		// Everyone else: the class's use="PULL" tag (a cheap single-target nuke), if it has one and is in range with
		// mana to spare. Melee and archers list none, so they body-pull as before (an archer's bow auto-shot already
		// tags from range).
		final PhantomPlaystyleEngine.CastAction action = PhantomPlaystyleEngine.pickPullTag(npc, prey, state.play, mpReserve(state.role), state.role.name());
		if (action == null)
		{
			return false;
		}
		standIfSitting(npc);
		// Drop the run-out ATTACK pursuit BEFORE casting (see the tank branch): for a caster it seeks melee range, so
		// left active it drags her onto the mob mid-cast where she takes hits. Stand and tag from range; haulBack then
		// runs the tagged mob back to camp.
		npc.getAI().setIntention(Intention.IDLE);
		npc.setTarget(action.target);
		castManaged(state, action.skill);
		if (npc.isCastingNow() || npc.isCastingSimultaneouslyNow())
		{
			camp.pullTagged = true;
			camp.pullTaggedAt = System.currentTimeMillis() + Math.max(0, action.skill.getHitTime());
			return true;
		}
		return false; // core refused the cast (range/interrupt/target gone) - body-pull this tick, retry the tag next
	}

	/** Nearest live, non-raid mob within pull range of the anchor that isn't already on the puller or the party. */
	private Monster findPullTarget(Member state, Camp camp)
	{
		final Player npc = state.npc;
		final Player owner = state.owner;
		Monster best = null;
		double bestD = Double.MAX_VALUE;
		for (Monster mob : World.getInstance().getVisibleObjectsInRange(npc, Monster.class, PULL_SEARCH_RANGE))
		{
			if (mob.isDead() || mob.isRaid() || (mob.getMostHated() == npc) || PhantomManager.isPhantomForbiddenTarget(mob))
			{
				continue;
			}
			if ((mob.getObjectId() == camp.skipOid) && (System.currentTimeMillis() < camp.skipUntil))
			{
				continue; // a run just failed to bring this one home - try another (FPC-315)
			}
			if ((mob.calculateDistance2D(camp.anchor) > PULL_SEARCH_RANGE) || isPartyCreature(owner, mob.getMostHated()))
			{
				continue; // too far from camp, or already engaged with the party - leave it
			}
			final double d = npc.calculateDistance2D(mob);
			if (d < bestD)
			{
				bestD = d;
				best = mob;
			}
		}
		return best;
	}

	/** How many live mobs are currently hating this member (the size of the load it's dragging). */
	private int mobsHating(Player npc)
	{
		int n = 0;
		for (Monster mob : World.getInstance().getVisibleObjectsInRange(npc, Monster.class, PULL_SEARCH_RANGE))
		{
			if (!mob.isDead() && (mob.getMostHated() == npc))
			{
				n++;
			}
		}
		return n;
	}

	/** Holds a member in its formation slot around a fixed camp anchor: idle when settled, walk in when off, teleport if very far. */
	void holdAtCamp(Member state, Location anchor)
	{
		final Player npc = state.npc;
		if (npc.isSitting())
		{
			return;
		}
		final int sx = anchor.getX() + (int) (Math.cos(state.formAngle) * state.formDist);
		final int sy = anchor.getY() + (int) (Math.sin(state.formAngle) * state.formDist);
		final Location slot = GeoEngine.getInstance().getValidLocation(npc, new Location(sx, sy, anchor.getZ()));
		if (npc.calculateDistance2D(slot) <= FORMATION_TOLERANCE)
		{
			state.stuckTicks = 0;
			if (npc.isMoving())
			{
				npc.getAI().setIntention(Intention.IDLE); // settled - stop shuffling
			}
			return;
		}
		// Far from the camp (walked out on a pull, or the anchor was planted a way off): teleport in if really far.
		if (npc.calculateDistance2D(anchor) > CATCHUP_TP_RANGE)
		{
			npc.abortCast();
			npc.teleToLocation(new Location(slot.getX() + Rnd.get(-40, 40), slot.getY() + Rnd.get(-40, 40), slot.getZ()));
			npc.onTeleported();
			npc.broadcastUserInfo();
			state.stuckTicks = 0;
			return;
		}
		if (!npc.isMoving())
		{
			npc.setRunning();
			npc.getAI().setIntention(Intention.MOVE_TO, slot);
		}
	}

	/** {@code true} if {@code who} is the leader or one of its recruited party members (so a mob on it is already engaged). */
	static boolean isPartyCreature(Player owner, Creature who)
	{
		if ((who == null) || !who.isPlayer() || (owner == null) || !owner.isInParty())
		{
			return false;
		}
		for (Player member : channelPlayers(owner)) // the allied parties of its command channel too (FPC-475)
		{
			if (member == who)
			{
				return true;
			}
		}
		return false;
	}

	/** Plants a camp at the leader's current spot and drops every member out of free-hunt into it. @return {@code true} if a new camp was created (so only one member announces it). */
	boolean startCamp(Player owner)
	{
		return (owner != null) && startCamp(owner, new Location(owner.getX(), owner.getY(), owner.getZ()));
	}

	/** Plants a camp at {@code anchor} and drops every member out of free-hunt into it. @return {@code true} if a new camp was created. */
	boolean startCamp(Player owner, Location anchor)
	{
		if ((owner == null) || (anchor == null))
		{
			return false;
		}
		final int id = owner.getObjectId();
		if (_mgr._camps.containsKey(id))
		{
			return false; // already camping - idempotent, so a party-wide "camp" doesn't get eight confirmations
		}
		_mgr._camps.put(id, new Camp(anchor));
		for (Member m : _mgr._members.values())
		{
			if ((m.owner == owner) && m.partied)
			{
				_mgr.setFree(m, false); // out of free-hunt; campTick drives movement/targeting from here
				m.following = true;
			}
		}
		return true;
	}

	/** Makes the addressed member the camp's puller (planting a camp first if there isn't one), sized by "pull N". */
	void startCampPuller(Member state, int size)
	{
		final Player owner = state.owner;
		// A support runs through supportTick, which has no fetch logic - it would just stand at camp and never pull.
		// Refuse instead of silently doing nothing, so the player picks a damage dealer.
		if (state.isSupport())
		{
			_mgr.deliver(state, "i'm support, better to have a dd pull");
			return;
		}
		startCamp(owner); // "<name> pull" with no camp yet plants one at the leader's feet so the order just works
		final Camp camp = _mgr._camps.get(owner.getObjectId());
		if (camp == null)
		{
			return;
		}
		camp.pullerId = state.npc.getObjectId();
		camp.pullSize = Math.max(1, Math.min(MAX_PULL_SIZE, size));
		camp.nextPullAt = 0; // go now
		_mgr.deliver(state, (camp.pullSize > 1) ? ("on it, pulling " + camp.pullSize + " at a time") : "on it, i'll pull");
	}

	/** Ends the owner's camp. @return {@code true} if a camp was actually cleared. */
	boolean stopCamp(Player owner)
	{
		return (owner != null) && (_mgr._camps.remove(owner.getObjectId()) != null);
	}

	/**
	 * Living World module API (Interlude+ Banner of Command Boon): the leader's party camps at {@code anchor}, the same as the "camp
	 * here" order but at any spot. Replaces a camp already set.
	 * @param leader the party's owner
	 * @param anchor where the party holds
	 * @return {@code true} if the camp was set
	 */
	public boolean setCampAnchor(Player leader, Location anchor)
	{
		if ((leader == null) || (anchor == null))
		{
			return false;
		}
		_mgr._camps.remove(leader.getObjectId()); // replace whatever camp was set, in one step with the new one below
		_mgr._camps.put(leader.getObjectId(), new Camp(anchor));
		for (Member m : _mgr._members.values())
		{
			if ((m.owner == leader) && m.partied && !m.olympiadHeld)
			{
				_mgr.setFree(m, false); // out of free-hunt; campTick drives movement and targeting from here
				m.following = true;
			}
		}
		return true;
	}

	/**
	 * Living World module API: ends a camp set by {@link #setCampAnchor} (or by the "camp" order).
	 * @param leader the party's owner
	 * @return {@code true} if a camp was cleared
	 */
	public boolean clearCampAnchor(Player leader)
	{
		return stopCamp(leader);
	}

	/** A member waiting on the tank's pull: stop attacking and stay near the leader (no target, so AutoUse stays quiet). */
	void holdForPull(Member state)
	{
		stopServitorCombat(state.npc);
		final Player npc = state.npc;
		standIfSitting(npc);
		npc.setTarget(null);
		final WorldObject target = state.owner.getTarget();
		final Monster raid = ((target instanceof Monster) && ((Monster) target).isRaid()) ? (Monster) target : _mgr.engagedRaid(state);
		// Only RANGED roles wait in the spread backline; a melee DD holding for the pull stays near the leader instead
		// of running 720 out to a ranged lane and back (it has nothing to do at range anyway).
		if (isRanged(state.role) && (raid != null) && _mgr.positionRaidBackline(state, raid, RAID_BACKLINE_RANGE, RAID_BACKLINE_TOLERANCE))
		{
			return;
		}
		if (npc.calculateDistance2D(state.owner) > FOLLOW_RANGE)
		{
			if (state.following)
			{
				driveFollow(state, state.owner);
			}
		}
		else if (npc.isInCombat() || npc.isAttackingNow())
		{
			npc.abortAttack();
			npc.getAI().setIntention(Intention.IDLE);
		}
	}

	/**
	 * Holds a nuker within casting range of the assist target so AutoUse can nuke it, instead of letting a physical
	 * ATTACK intention drag it into melee. Walks IN (spread) when out of range; once inside range it stands and
	 * casts and does <b>not</b> back off as the mob closes - a caster that retreats every time its own kill target
	 * steps toward it kites indefinitely and wanders into fresh mobs. Peeling a <i>different</i> mob that latched
	 * onto it is the bounded {@link #kiteAwayFrom}. Mirrors the free-roam mage positioning in {@link PhantomManager}.
	 * Against a raid boss it holds its slot on the ring around the boss instead ({@link PhantomPartyManager#raidRing}).
	 * @return whether it is walking to its raid ring slot (the caller holds the cast this tick so it does not stop the walk)
	 */
	boolean positionCaster(Member state, Monster target)
	{
		// A raid boss: the nuker holds its slot on the ring around it, at its spell reach (FPC-474).
		if (target.isRaid() && !target.isRaidMinion())
		{
			final RingMove ring = _mgr.raidRing(state, target, casterReach(state), null, 0);
			if (ring != RingMove.FAILED)
			{
				return ring == RingMove.MOVED;
			}
		}
		if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER)
		{
			PhantomCombatActions.approachCaster(state.npc, target, casterReach(state), ((state.npc.getObjectId() % 5) - 2) * CASTER_SPREAD_STEP);
			return false;
		}
		if (target.isRaid() && _mgr.positionRaidBackline(state, target, CASTER_CAST_RANGE, CASTER_RANGE_TOLERANCE))
		{
			return false;
		}
		final Player npc = state.npc;
		if (npc.isCastingNow() || npc.isMovementDisabled())
		{
			return false; // don't interrupt a cast or fight a stun
		}
		// Stand inside the reach of the member's own spells, not a fixed 650 + 150: most early nukes reach only 600,
		// so a caster parked at 700 to 800 was out of range for every spell it had and never cast.
		final int reach = casterReach(state);
		double dx = npc.getX() - target.getX();
		double dy = npc.getY() - target.getY();
		double distance = Math.hypot(dx, dy);
		final boolean canSee = GeoEngine.getInstance().canSeeTarget(npc, target);
		if ((distance <= (reach + CASTER_REACH_SLACK)) && canSee)
		{
			return false; // within casting range with line of sight - stand and cast; never back off just because it closed in
		}
		if (distance < 1)
		{
			distance = 1;
		}
		// Too far to cast, or no line of sight (the core silently refuses a spell it cannot see through): close the gap.
		// AoE spread offsets each caster sideways by a fixed per-member amount so several don't stack on one tile and
		// all eat the same boss AoE. The offset is perpendicular to the target line and stable per member (objId), so it
		// fans them out around the boss without jittering. The stand point is pulled in until it can see the target.
		final double nx = dx / distance;
		final double ny = dy / distance;
		final int standRange = Math.max(CASTER_REACH_SLACK, Math.min(reach, (int) distance) - CASTER_REACH_SLACK);
		// -2..+2 lanes, kept to a third of the stand range so the sideways step never carries it back out of reach.
		final int lateral = ((npc.getObjectId() % 5) - 2) * Math.min(CASTER_SPREAD_STEP, standRange / 6);
		final Location destination = (standRange >= LOS_STEP_MIN) ? losStandPoint(npc, target, nx, ny, -ny, nx, standRange, lateral) : GeoEngine.getInstance().getValidLocation(npc, new Location(target.getX() + (int) (nx * standRange), target.getY() + (int) (ny * standRange), npc.getZ()));
		npc.setRunning();
		npc.getAI().setIntention(Intention.MOVE_TO, destination);
		return false;
	}

	/**
	 * How far this caster can cast its attack spells from. With a playstyle it is the shortest ranged spell among the
	 * entries the engine actually fires on a single target at this level ({@link PhantomPlaystyleEngine#rotationReach}),
	 * so a retired or pack-only spell never drags it in. Without one (AutoUse casts) it is the shortest known ranged
	 * nuke (cast range {@link PhantomPartyManager#CASTER_NUKE_MIN_RANGE} or more). Either way it is capped at {@link PhantomPartyManager#CASTER_CAST_RANGE}.
	 * Close-range spells such as Aura Burn (150) only set the reach when the member has no ranged nuke at all, so one
	 * short spell never drags a whole caster into melee. A member with no attack spell falls back to the cap.
	 */
	static int casterReach(Member state)
	{
		final Player npc = state.npc;
		if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER)
		{
			return PhantomCombatActions.casterReach(npc, state.play, state.role.name(), CASTER_CAST_RANGE);
		}
		final int authored = PhantomPlaystyleEngine.rotationReach(npc, state.play, state.role.name(), CASTER_NUKE_MIN_RANGE);
		if (authored > 0)
		{
			return Math.min(authored, CASTER_CAST_RANGE);
		}
		int ranged = Integer.MAX_VALUE;
		int shortOnly = 0;
		for (Skill skill : npc.getAllSkills())
		{
			if (!PhantomManager.isAttackSpell(skill) || (skill.getCastRange() <= 0))
			{
				continue;
			}
			if (skill.getCastRange() >= CASTER_NUKE_MIN_RANGE)
			{
				ranged = Math.min(ranged, skill.getCastRange());
			}
			else
			{
				shortOnly = Math.max(shortOnly, skill.getCastRange());
			}
		}
		if (ranged != Integer.MAX_VALUE)
		{
			return Math.min(ranged, CASTER_CAST_RANGE);
		}
		return (shortOnly > 0) ? shortOnly : CASTER_CAST_RANGE;
	}

	/**
	 * Whether this member fights as a caster: a mage role that knows at least one attack spell. A mystic that has none
	 * yet (an Orc Mystic below level 7, or an alt that never learned one) melees with its weapon instead of standing
	 * there with nothing to cast.
	 */
	static boolean castsSpells(Member state)
	{
		return state.role.mage && PhantomManager.knowsAttackSpell(state.npc);
	}

	/**
	 * A ranged stand point at {@code desiredRange} from {@code target} on the {@code (nx,ny)} bearing with a lateral
	 * {@code lane} offset, but pulled inward toward the target until it has line of sight. A cramped raid room clips a
	 * far, fanned-out backline point behind a wall or the boss's own bulk, and the core silently rejects an offensive
	 * cast with no LOS, so a member parked there never lands a spell. Steps in along the bearing first (keeping the
	 * anti-stack fan when it can), then straight in without the fan, and finally falls back to a close point on the
	 * target line - being in melee AoE and casting beats standing far back doing nothing.
	 */
	Location losStandPoint(Player npc, Creature target, double nx, double ny, double perpX, double perpY, int desiredRange, int lane)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		final int instanceId = npc.getInstanceId();
		final int tx = target.getX();
		final int ty = target.getY();
		final int tz = target.getZ();
		for (int range = desiredRange; range >= LOS_STEP_MIN; range -= LOS_STEP)
		{
			final Location candidate = geo.getValidLocation(npc, new Location(tx + (int) (nx * range) + (int) (perpX * lane), ty + (int) (ny * range) + (int) (perpY * lane), npc.getZ()));
			if (geo.canSeeTarget(candidate.getX(), candidate.getY(), candidate.getZ(), tx, ty, tz, instanceId))
			{
				return candidate;
			}
		}
		// The fanned lane never cleared (a tight room); drop the lateral offset and step straight in on the target line.
		for (int range = desiredRange; range >= LOS_STEP_MIN; range -= LOS_STEP)
		{
			final Location candidate = geo.getValidLocation(npc, new Location(tx + (int) (nx * range), ty + (int) (ny * range), npc.getZ()));
			if (geo.canSeeTarget(candidate.getX(), candidate.getY(), candidate.getZ(), tx, ty, tz, instanceId))
			{
				return candidate;
			}
		}
		// Last resort: hug the target line at the minimum range - almost always has LOS, and a close cast beats none.
		return geo.getValidLocation(npc, new Location(tx + (int) (nx * LOS_STEP_MIN), ty + (int) (ny * LOS_STEP_MIN), npc.getZ()));
	}

	/**
	 * DAGGER rear positioning: slide to the target's back arc while it's busy with someone else (backstab-style
	 * crits land from behind; face-tanking is how daggers die), face-fight only when the mob turns on the dagger
	 * itself. Gives up after a few blocked attempts (mob backed into a wall) rather than circling forever.
	 * @return {@code true} while repositioning - the caller skips re-issuing the attack this tick
	 */
	boolean positionRear(Member state, Monster target)
	{
		final Player npc = state.npc;
		if ((target.getMostHated() == npc) || npc.isCastingNow() || npc.isMovementDisabled())
		{
			return false; // it's facing us anyway (or we can't move) - just fight
		}
		if (target.getObjectId() != state.rearTargetId)
		{
			state.rearTargetId = target.getObjectId();
			state.rearTries = 0;
		}
		if (state.rearTries >= 3)
		{
			return false; // rear spot unreachable (wall?) - fight from the front rather than orbit forever
		}
		final long now = System.currentTimeMillis();
		if ((now - state.rearMoveAt) < REAR_MOVE_GRACE)
		{
			return true; // still sliding around it - let the move finish
		}
		// The mob faces its current victim; its back is directly opposite its heading.
		final double facing = (target.getHeading() * 2 * Math.PI) / 65536.0;
		final Location rear = new Location(target.getX() - (int) (Math.cos(facing) * REAR_ATTACK_DISTANCE), target.getY() - (int) (Math.sin(facing) * REAR_ATTACK_DISTANCE), target.getZ());
		if (npc.calculateDistance2D(rear) <= REAR_TOLERANCE)
		{
			state.rearTries = 0;
			return false; // already behind it - stab away
		}
		state.rearMoveAt = now;
		state.rearTries++;
		npc.setRunning();
		npc.getAI().setIntention(Intention.MOVE_TO, GeoEngine.getInstance().getValidLocation(npc, rear));
		return true;
	}

	/**
	 * Steps a ranged member directly away from {@code threat}, throttled so it doesn't re-path every tick.
	 * @return {@code true} if a disengage move was issued (or one is still running) - the caller must skip
	 *         engaging, since an ATTACK intention would cancel it
	 */
	boolean kiteAwayFrom(Member state, Monster threat)
	{
		final Player npc = state.npc;
		final long now = System.currentTimeMillis();
		if (npc.isCastingNow() || npc.isMovementDisabled())
		{
			return false; // let the cast finish / can't move anyway - keep fighting normally
		}
		if ((now - state.peelMoveAt) < PEEL_MOVE_GRACE)
		{
			return true; // a step is already running - don't stomp it with an attack order
		}
		double dx = npc.getX() - threat.getX();
		double dy = npc.getY() - threat.getY();
		double distance = Math.hypot(dx, dy);
		final int desired = (state.role == PartyRole.ARCHER) ? _mgr.archerHoldRange(state) : CASTER_CAST_RANGE;
		if (distance >= desired)
		{
			return false; // already out of its face - nothing to do but keep firing at the party's target
		}
		if (distance < 1)
		{
			// Standing on top of us: pick any direction rather than divide by zero.
			dx = 1;
			dy = 0;
			distance = 1;
		}
		// One SHORT step directly away, capped so it never snaps onto a distant ring: open the gap by at most
		// KITE_STEP_MAX per tick and re-evaluate next tick. A player backs off a step at a time, it does not
		// teleport to a fixed radius. Never overshoot past the range it actually wants (desired + a small margin).
		final int step = (int) Math.min(KITE_STEP_MAX, (desired - distance) + PEEL_STEP_BACK);
		final int standX = npc.getX() + (int) ((dx / distance) * step);
		final int standY = npc.getY() + (int) ((dy / distance) * step);
		// Never kite out of the party's cleared bubble - backing into unexplored ground is exactly how a kite pulls
		// fresh mobs. If this step would take it too far from the leader, don't move: hold here and keep working the
		// assist target (and once its own HP drops, shouldEscalatePeel turns it on the attacker instead of fleeing).
		final Player owner = state.owner;
		if ((owner != null) && (Math.hypot((double) standX - owner.getX(), (double) standY - owner.getY()) > KITE_MAX_FROM_PARTY))
		{
			return false;
		}
		state.peelMoveAt = now;
		if (DEBUG)
		{
			_mgr.dbg("PEEL " + _mgr.roleLabel(npc) + " '" + npc.getName() + "' steps back from '" + threat.getName() + "' (was " + (int) distance + " away, capped step " + step + ")");
		}
		npc.setRunning();
		npc.getAI().setIntention(Intention.MOVE_TO, GeoEngine.getInstance().getValidLocation(npc, new Location(standX, standY, npc.getZ())));
		return true;
	}

	/**
	 * Walks a support back to the party member best able to take the mob off it - the tank first, then any melee,
	 * then the leader. Throttled like the ranged kite so it doesn't re-path every tick.
	 * @return {@code true} if a retreat move was issued or is still running
	 */
	boolean fallBackToProtector(Member state, Monster threat)
	{
		final Player npc = state.npc;
		final long now = System.currentTimeMillis();
		if (npc.isCastingNow() || npc.isMovementDisabled())
		{
			return false;
		}
		if ((now - state.peelMoveAt) < PEEL_MOVE_GRACE)
		{
			return true; // already moving - don't stomp it
		}
		Player protector = null;
		int bestDistance = Integer.MAX_VALUE;
		for (Member m : _mgr._members.values())
		{
			if ((m.owner != state.owner) || (m.npc == npc) || m.npc.isDead() || m.isSupport())
			{
				continue;
			}
			final int distance = (int) npc.calculateDistance2D(m.npc);
			// A tank is always the right answer; otherwise take the closest body that fights in melee.
			if (m.role == PartyRole.TANK)
			{
				protector = m.npc;
				break;
			}
			if (((m.role == PartyRole.WARRIOR) || (m.role == PartyRole.DAGGER) || (m.role == PartyRole.MONK) || (m.role == PartyRole.BOUNTY_HUNTER)) && (distance < bestDistance))
			{
				bestDistance = distance;
				protector = m.npc;
			}
		}
		if ((protector == null) && (state.owner != null) && !state.owner.isDead())
		{
			protector = state.owner; // no melee in the party - the human player is the only body available
		}
		if ((protector == null) || (npc.calculateDistance2D(protector) <= PROTECTOR_REACHED_RANGE))
		{
			return false; // nobody to hide behind, or already there - carry on supporting and hope the heal outpaces it
		}
		state.peelMoveAt = now;
		if (DEBUG)
		{
			_mgr.dbg("PEEL " + _mgr.roleLabel(npc) + " '" + npc.getName() + "' falls back to " + _mgr.describe(protector) + " with '" + threat.getName() + "' on it");
		}
		npc.setRunning();
		npc.getAI().setIntention(Intention.MOVE_TO, GeoEngine.getInstance().getValidLocation(npc, new Location(protector.getX(), protector.getY(), protector.getZ())));
		return true;
	}

	/** MP-dependent roles rest for MP or HP; everyone else rests only for HP. */
	private static boolean usesMp(Member state)
	{
		return state.isSupport() || usesMp(state.role);
	}

	/** @return whether a member in this role needs its MP to fight (casters, songs and dances, bow shots); also hot hunting 2.0's party rest (FPC-717) */
	static boolean usesMp(PartyRole role)
	{
		return (role != null) && (role.isSupport() || (role == PartyRole.NUKER) || (role == PartyRole.SINGER) || (role == PartyRole.DANCER) || (role == PartyRole.ARCHER));
	}

	private static int restNeed(Member state)
	{
		return PhantomPartyDowntime.need(usesMp(state), state.npc.getCurrentMpPercent(), state.npc.getCurrentHpPercent());
	}

	private PhantomPartyDowntime.Recovery mpRecovery(Member state, boolean fighting, boolean starved)
	{
		final Player npc = state.npc;
		final Player owner = state.owner;
		return PhantomPartyDowntime.recovery(npc.isSitting(), restNeed(state), underAttack(npc) || _mgr.raidEngaged(state), npc.calculateDistance2D(owner) > SUPPORT_RANGE, fighting, starved, System.currentTimeMillis() < state.noSitUntil, owner.isSitting(), state.restToFull, state.sitOrdered);
	}

	/**
	 * MP sustain for casters (support roles + nuker): sit to recharge WHILE the party fights, standing instantly
	 * if a monster comes at the member itself or the leader runs off. Using the leader's combat state here would
	 * mean a caster farming with you is "in danger" almost always and never actually sits.
	 * @return {@code true} if the member is resting (caller should not also follow)
	 */
	boolean restForMp(Member state)
	{
		final Player npc = state.npc;
		final Player owner = state.owner;
		// ARCHER belongs in this list even though it is not a caster: in Interlude a BOW ATTACK ITSELF COSTS MP
		// (Creature.doAttack charges the weapon's mp_consume per shot, 1 at no-grade/D up to 10 at S), and at
		// zero MP the attack is REFUSED outright - "not enough MP", retried once a second - so a dry archer just
		// stands there shooting nothing. MP is an archer's ammunition, not a spell budget, so it must be allowed
		// to sit and recover like a caster. Free hunt can also yield a starved, unthreatened target.
		// Every role rests now: MP users when MP or HP is low, the others for HP only (their auto-attack is free).
		final int mp = npc.getCurrentMpPercent();
		final int need = restNeed(state);
		// "threat" must mean "something is actually attacking ME" - not just "a monster exists nearby". While the
		// party farms there is always a live mob within DANGER_RANGE, so the old isMonsterNear() check left a
		// caster permanently "in danger" and it never sat - it just drained to empty (see the gameserver log:
		// threat=true every tick from 45% down to 1%). A real support sits to recharge between casts and only
		// pops up when a mob comes at it directly, which is exactly what underAttack() detects.
		// A raid counts as "threat" even though the tank is holding aggro (so the healer itself isn't being hit):
		// a support must NEVER sit to meditate mid-boss - a sitting healer heals nothing and the party wipes. This
		// is the normal-farm "sit between pulls" behaviour staying intact, but switched off while a raid is engaged.
		final boolean threat = underAttack(npc) || _mgr.raidEngaged(state);
		final boolean ownerFar = npc.calculateDistance2D(owner) > SUPPORT_RANGE;
		final boolean leaderSitting = owner.isSitting();
		final PhantomPartyDowntime.Recovery recovery = PhantomPartyDowntime.recovery(npc.isSitting(), need, threat, ownerFar, false, false, System.currentTimeMillis() < state.noSitUntil, leaderSitting, state.restToFull, state.sitOrdered);
		if (npc.isSitting())
		{
			if (leaderSitting)
			{
				state.restToFull = true; // the leader is resting too: once it stands, finish topping up before getting up
			}
			if (recovery == PhantomPartyDowntime.Recovery.STAND)
			{
				LOGGER.info("===== PARTY-MP [stand] " + npc.getName() + " ===== standing (need=" + need + "% underAttack=" + threat + " ownerFar=" + ownerFar + " mp=" + mp + "%)");
				npc.standUp();
				state.oomBarked = false; // re-arm the "oom, sec" call for the next rest
				state.restToFull = false;
				state.sitOrdered = false; // a threat or the leader leaving ends a "sit" order too
				return false;
			}
			return true;
		}
		// Sit to recover MP when it drops to the low mark, it's safe, the leader is close, and a recent "stand"
		// order isn't still holding it on its feet.
		if (recovery == PhantomPartyDowntime.Recovery.REST)
		{
			// sitDown(false) bypasses the "Cannot sit while casting" guard (a clientless caster's cast flag can
			// linger and otherwise blocks the sit forever - it warns but never actually sits).
			npc.abortCast();
			npc.abortAttack();
			npc.getAI().clientStopMoving(null);
			npc.getAI().setIntention(Intention.IDLE);
			npc.sitDown(false);
			if (npc.isSitting())
			{
				state.restToFull = leaderSitting || state.sitOrdered;
				LOGGER.info("===== PARTY-MP [sit] " + npc.getName() + " ===== sitting to recover (need=" + need + "% mp=" + mp + "% leaderSitting=" + leaderSitting + " ordered=" + state.sitOrdered + ")");
				// A support announces its mana break - the party's healing/buffs pausing silently reads as a bug.
				if (state.isSupport() && !state.oomBarked && (mp < PhantomPartyDowntime.REST_SIT) && !leaderSitting && !state.sitOrdered)
				{
					state.oomBarked = true;
					_mgr.bark(state, "You just ran out of mana and sat down to recover before you can heal or buff again. Tell your party in one very short line.", "oom, sec");
				}
			}
			else
			{
				LOGGER.info("===== PARTY-MP [sit-FAILED] " + npc.getName() + " ===== sitDown(false) rejected at mp=" + mp + "%:"
					+ " sitInProgress=" + npc.isSittingProgress()
					+ " castingNow=" + npc.isCastingNow()
					+ " attackingNow=" + npc.isAttackingNow()
					+ " attackDisabled=" + npc.isAttackDisabled()
					+ " immobilized=" + npc.isImmobilized()
					+ " outOfControl=" + npc.isOutOfControl()
					+ " paralyzed=" + npc.isParalyzed());
			}
			return true;
		}
		return false;
	}

	/**
	 * One-shot nudge back onto the leader: start moving to this member's formation slot now (no start-up jitter -
	 * this is called on events like joining, a res, or an explicit "follow" order, where reacting promptly is
	 * right); the per-tick {@link #driveFollow} keeps it tracking from there.
	 */
	void ensureFollow(Member state)
	{
		final Player npc = state.npc;
		if (!state.following || (state.owner == null) || npc.isDead())
		{
			return;
		}
		final Location spot = formationSpot(state, state.owner);
		if (npc.calculateDistance2D(spot) <= FORMATION_TOLERANCE)
		{
			return; // already in position
		}
		npc.setRunning();
		npc.getAI().setIntention(Intention.MOVE_TO, spot);
		state.lastDestX = spot.getX();
		state.lastDestY = spot.getY();
	}

	static void standIfSitting(Player npc)
	{
		if (npc.isSitting())
		{
			npc.standUp();
		}
	}
}
