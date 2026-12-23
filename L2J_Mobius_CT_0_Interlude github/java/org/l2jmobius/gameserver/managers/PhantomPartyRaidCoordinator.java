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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.NpcConfig;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.livingpop.HotRaidParties;
import org.l2jmobius.gameserver.managers.PhantomManager.PartyRole;
import org.l2jmobius.gameserver.managers.PhantomPartyManager.*;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Attackable;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.npc.AggroInfo;
import org.l2jmobius.gameserver.model.actor.instance.Door;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.util.LocationUtil;

/** Raid and siege coordination of party phantoms: raid gates and releases, the raid ring and backline, threat, kill order, AoE dodging. Bodies moved unchanged from {@link PhantomPartyManager}; state stays in the manager. */
final class PhantomPartyRaidCoordinator
{
	private final PhantomPartyManager _mgr;

	PhantomPartyRaidCoordinator(PhantomPartyManager owner)
	{
		_mgr = owner;
	}

	/**
	 * One snapshot per engaged party: the boss (HP + who it's hating) and every member's role/HP/MP/action, now with
	 * the engage-gate reason so a member reported as {@code idle} also says WHY (e.g. {@code HOLD/TANK_NOT_ORDERED} or
	 * {@code HOLD/NO_TANK_WAIT(6/20s)}). The first snapshot of a fresh engagement also prints a one-time ENGAGE START
	 * banner dumping the initial roster + pull state, so "phantoms standing around" has a full trace from the pull.
	 */
	void logRaidSnapshot()
	{
		final Set<Integer> seenParties = new HashSet<>();
		final Set<Integer> engagedNow = new HashSet<>();
		for (Member state : _mgr._members.values())
		{
			final Player owner = state.owner;
			if (!state.partied || (owner == null) || !owner.isOnline() || !owner.isInParty())
			{
				continue;
			}
			if (!seenParties.add(owner.getObjectId()))
			{
				continue; // already logged this party this pass
			}
			final List<Monster> raids = engagedRaids(state);
			if (raids.isEmpty())
			{
				continue;
			}
			engagedNow.add(owner.getObjectId());
			final StringBuilder bosses = new StringBuilder();
			for (Monster boss : raids)
			{
				if (bosses.length() > 0)
				{
					bosses.append(" | ");
				}
				bosses.append("'").append(boss.getName()).append("' lvl=").append(boss.getLevel()).append(" hp=").append(boss.getCurrentHpPercent()).append("% hating=").append(_mgr.describe(boss.getMostHated()));
			}
			// One-time ENGAGE START banner for a fresh pull: the roster, whether a tank is present/pulling, and the
			// party-wide release flags - the state that decides whether anyone is allowed to swing.
			if (_mgr._raidTraceBannered.add(owner.getObjectId()))
			{
				final Member tank = _mgr.findTankState(state);
				final Player humanTank = humanRaidTank(state);
				_mgr.dbg("##### ENGAGE START party of '" + owner.getName() + "' vs " + bosses + " #####");
				_mgr.dbg("  pull-state: released=" + _mgr._released.contains(owner.getObjectId()) //
					+ " phantomTank=" + ((tank == null) ? "none" : ("'" + tank.npc.getName() + "' pullOrdered=" + tank.pullOrdered + " dead=" + tank.npc.isDead())) //
					+ " humanTank=" + ((humanTank == null) ? "none" : ("'" + humanTank.getName() + "'")));
				for (Player member : owner.getParty().getMembers())
				{
					_mgr.dbg("  roster: " + _mgr.roleLabel(member) + " '" + member.getName() + "' lvl=" + member.getLevel());
				}
			}
			_mgr.dbg("=== raid " + bosses + " ===");
			for (Player member : owner.getParty().getMembers())
			{
				final Member ms = _mgr._members.get(member.getObjectId());
				final String reason = (ms == null) ? "" : (" gate=" + (ms.raidGateReason == null ? "?" : ms.raidGateReason));
				_mgr.dbg("  " + _mgr.roleLabel(member) + " '" + member.getName() + "' hp=" + member.getCurrentHpPercent() + "% mp=" + member.getCurrentMpPercent() + "% " + action(member) + reason);
			}
		}
		// Prune banner flags for parties no longer engaged, so the next pull re-banners from scratch.
		_mgr._raidTraceBannered.retainAll(engagedNow);
	}

	/** A live raid boss in combat near this member, or {@code null} - the boss to report on / the trigger for the trace. */
	Monster engagedRaid(Member state)
	{
		final List<Monster> raids = engagedRaids(state);
		return raids.isEmpty() ? null : raids.get(0);
	}

	/**
	 * Radial hold distance for an archer fighting a raid: just inside its bow's actual reach (so it can fire), still
	 * outside melee-AoE, and never past the normal backline. Derived from the equipped bow so it adapts to grade.
	 */
	int archerHoldRange(Member state)
	{
		final int reach = state.npc.getPhysicalAttackRange();
		return Math.max(350, Math.min(RAID_BACKLINE_RANGE, reach - ARCHER_RANGE_MARGIN));
	}

	/** The engaged main raid boss (a raid that is NOT a minion/add), or {@code null} - the target the tank should hold. */
	Monster engagedBoss(Member state)
	{
		for (Monster raid : engagedRaids(state))
		{
			if (!raid.isRaidMinion())
			{
				return raid;
			}
		}
		return null;
	}

	/** All live raid mobs/adds in combat near this member. */
	List<Monster> engagedRaids(Member state)
	{
		final List<Monster> raids = new ArrayList<>();
		for (Monster mob : World.getInstance().getVisibleObjectsInRange(state.npc, Monster.class, ASSIST_MAX_RANGE))
		{
			if (!mob.isDead() && mob.isRaid() && mob.isInCombat())
			{
				raids.add(mob);
			}
		}
		return raids;
	}

	/**
	 * A healer add: a raid minion its script runs without the core AI (Queen Ant's Nurse Ants only heal the Queen and the larva and
	 * never attack), near a raid boss that is fighting this party. It is never in combat and nobody holds its hate, so the kill order and
	 * the raid gate would pass it by while it undoes the party's damage.
	 */
	private boolean isHealerAdd(Member state, Monster mob)
	{
		return (mob != null) && !mob.isDead() && mob.isRaidMinion() && mob.isCoreAIDisabled() && (bossFightingParty(state) != null);
	}

	/** @return a non-minion raid boss within reach that is fighting this party (its most hated is the leader or a member), or null */
	private Monster bossFightingParty(Member state)
	{
		for (Monster raid : engagedRaids(state))
		{
			if (!raid.isRaidMinion())
			{
				final Creature hated = raid.getMostHated();
				if ((hated != null) && ((hated == state.owner) || _mgr.isPartyMember(state, hated)))
				{
					return raid;
				}
			}
		}
		return null;
	}

	/** @return the lowest-HP healer add within reach while a boss fights this party, or null */
	private Monster healerAddTarget(Member state)
	{
		if (bossFightingParty(state) == null)
		{
			return null;
		}
		Monster best = null;
		double bestHp = Double.MAX_VALUE;
		for (Monster mob : World.getInstance().getVisibleObjectsInRange(state.npc, Monster.class, ASSIST_MAX_RANGE))
		{
			if (!mob.isDead() && mob.isRaidMinion() && mob.isCoreAIDisabled() && (mob.getCurrentHp() < bestHp))
			{
				best = mob;
				bestHp = mob.getCurrentHp();
			}
		}
		return best;
	}

	/**
	 * Siege test support: fights a castle guard or door the leader targeted. Casters stand at cast range and fire their
	 * playstyle; everyone else closes in and keeps a swing going. No raid, pull or threat tactics - a siege target is
	 * just something to bring down.
	 */
	boolean engageSiegeTarget(Member state, Creature target)
	{
		final Player npc = state.npc;
		if (npc.isDead() || npc.isCastingNow())
		{
			return true;
		}
		state.sitOrdered = false;
		standIfSitting(npc);
		npc.setTarget(target);
		if (castsSpells(state) && (npc.getCurrentMpPercent() >= MP_REST_SIT))
		{
			PhantomCombatActions.approachCaster(npc, target, casterReach(state), ((npc.getObjectId() % 5) - 2) * CASTER_SPREAD_STEP);
			if (_mgr.tryPlaystyle(state, target))
			{
				return true;
			}
		}
		if (target instanceof Door door)
		{
			// Walk up to the door's face first: a path to the door itself ends inside it, so the attack never closes in.
			final int reach = npc.getPhysicalAttackRange() + npc.getTemplate().getCollisionRadius() + door.getTemplate().getCollisionRadius();
			if (npc.calculateDistance2D(door) > reach)
			{
				final Location spot = PhantomSiege.doorApproachSpot(npc, door, reach);
				if ((spot != null) && (npc.calculateDistance2D(spot) > 30))
				{
					npc.setRunning();
					npc.getAI().setIntention(Intention.MOVE_TO, spot);
					return true;
				}
			}
		}
		_mgr.keepSwinging(state, target);
		return true;
	}

	static boolean raidEncounterActive(int objectId)
	{
		return (World.getInstance().findObject(objectId) instanceof Monster raid) && !raid.isDead() && raid.isRaid() && raid.isInCombat();
	}

	/**
	 * Raid pull gate. Against a RAID target: the TANK attacks only once ordered ("tank attack"). Every raid mob/add
	 * is released separately only after that tank is most-hated for that exact target. This is deliberately stricter
	 * than a whole-fight release: Zaken-style fights can have a boss, Inferior, and Bats active together, and ranged
	 * DPS should not unload on an untanked add just because the tank briefly owned the first target.
	 */
	/**
	 * Records the raid-gate verdict and its reason code on the member (DEBUG bookkeeping only) and returns the verdict
	 * unchanged. Every {@link #mayAttackRaid} exit funnels through here, so the periodic snapshot can report exactly
	 * WHY a member is holding fire instead of only that it is idle. Has no effect on behaviour: the side effects that
	 * already ran before the return are untouched, and when {@link PhantomPartyManager#DEBUG} is off this is a plain pass-through.
	 */
	boolean gate(Member state, boolean allowed, String reason)
	{
		if (DEBUG)
		{
			state.raidGateReason = (allowed ? "GO/" : "HOLD/") + reason;
		}
		return allowed;
	}

	boolean mayAttackRaid(Member state, Monster raid)
	{
		final Player owner = state.owner;
		final int ownerId = owner.getObjectId();
		// Raid-curse guard (checked first, ahead of even an "all attack" order - the curse is a hard game mechanic, not
		// a risk the player can waive). A member more than RAID_CURSE_LEVEL_GAP levels above this raid mob would only
		// paralyse itself the instant it hit, so it never engages. Mirrors the core curse condition exactly (per
		// attacker, respects the DisableRaidCurse config and the mob's own giveRaidCurse flag; minions delegate to
		// their master). Uses THIS member's level, since level spread can put one recruit over the line alone.
		if (!NpcConfig.RAID_DISABLE_CURSE && raid.giveRaidCurse() && (state.npc.getLevel() > (raid.getLevel() + RAID_CURSE_LEVEL_GAP)))
		{
			return gate(state, false, "RAID_CURSE_GAP(lvl " + state.npc.getLevel() + " vs boss " + raid.getLevel() + ")");
		}
		// A cast near any raid mob in combat that this member is more than the gap above (the boss's own minions, often a level below it) curses it too
		// (Creature's skill see rule), and fighters cast their playstyle skills: a level 34 Rogue on a level 26 boss was cursed by its level 25 minions (FPC-792).
		final Attackable curser = PhantomPartySupport.raidCurser(state.npc);
		if (curser != null)
		{
			return gate(state, false, "RAID_CURSE_NEAR(lvl " + state.npc.getLevel() + " vs " + curser.getName() + " " + curser.getLevel() + ")");
		}
		if (_mgr._released.contains(ownerId))
		{
			return gate(state, true, "ALL_ATTACK_ORDER"); // explicit "all attack" order - the player accepted the risk
		}
		if (_mgr.actsAsTank(state))
		{
			if (!state.pullOrdered)
			{
				// The boss is already on the party (the leader or a member body-pulled it): waiting for an order only
				// lets it chew on someone, so the tank goes in as if told "tank attack". A boss fighting strangers does
				// not count, and "hold"/"stop" still win because a holding member never reaches this gate.
				final Creature onParty = raid.getMostHated();
				if (!state.rescueHold.blocked(PhantomPartyManager::raidEncounterActive) && (onParty != null) && (onParty != state.npc) && _mgr.isPartyMember(state, onParty))
				{
					state.pullOrdered = true;
					state.pullSince = System.currentTimeMillis();
					_mgr.deliver(state, "it's on us, grabbing it");
					return gate(state, true, "TANK_RESCUE");
				}
				return gate(state, false, "TANK_NOT_ORDERED"); // tank waits for the "tank attack" order before pulling
			}
			if (raid.getMostHated() == state.npc)
			{
				_mgr._releasedRaidTargets.add(raidKey(ownerId, raid.getObjectId()));
			}
			return gate(state, true, "TANK_PULLING");
		}

		// Execute rule: a raid minion in its last sliver is finished by anyone.
		if (raid.isRaidMinion() && (raid.getCurrentHpPercent() <= MINION_EXECUTE_PERCENT))
		{
			return gate(state, true, "MINION_EXECUTE");
		}
		// A healer add (Queen Ant's Nurse Ants) never fights, so no tank ever holds it: it is free for every DPS while its boss fights the party.
		if (isHealerAdd(state, raid))
		{
			return gate(state, true, "HEALER_ADD");
		}
		// FPC-862: in a live raid of living bots, a dangerous minion (a damage skill or a bow: Sebek's Priests) already fighting the party is free for
		// every damage dealer, whoever it shoots: nobody holds a ranged minion, and it kills the healer while the party waits for the tank to take it.
		if (raid.isRaidMinion() && livingRaid(state) && (HotRaidParties.minionDanger(raid.getTemplate()) > 0) && (raid.getMostHated() != null) && ((raid.getMostHated() == owner) || _mgr.isPartyMember(state, raid.getMostHated())))
		{
			return gate(state, true, "DANGEROUS_MINION");
		}
		// Defend the leader: a minion whose most-hated is the PLAYER is attackable by everyone - the party helps
		// the human kill the thing that is chasing them (second Ruell attempt: the party watched, gated, while the
		// leader soloed a Wind add from 19% down and eventually died to it).
		if (raid.isRaidMinion() && (raid.getMostHated() == owner))
		{
			return gate(state, true, "DEFEND_LEADER");
		}
		final Member tank = _mgr.findTankState(state);
		// Raid self-defense: this raid mob is ON this member (most-hated) - standing still sheds no hate in L2,
		// so holding fire while it beats on you is pure loss. Always allowed against a minion; against the BOSS
		// only when there is no living tank to reclaim it (with a tank up, the short aggro-ease + taunt hand it
		// back, which beats out-damaging the taunt).
		if ((raid.getMostHated() == state.npc) && (raid.isRaidMinion() || (tank == null) || tank.npc.isDead()))
		{
			return gate(state, true, "SELF_DEFENSE");
		}
		if ((tank == null) || tank.npc.isDead())
		{
			// No recruited phantom tank, but the human leader may be personally tanking. When that human tank actually
			// holds this raid mob's hate, release DPS now (and mark the target released for the pull, mirroring the
			// phantom-tank owns-target path below) instead of making the party wait out the no-tank fail-open timeout.
			// Gated on the human being most-hated so a tank-class leader who is NOT holding aggro still falls through to
			// the timeout rather than freezing DPS behind a tank that is not doing its job.
			final Player humanTank = humanRaidTank(state);
			if (humanTank != null)
			{
				final long humanKey = raidKey(ownerId, raid.getObjectId());
				if (raid.getMostHated() == humanTank)
				{
					_mgr._releasedRaidTargets.add(humanKey);
					_mgr._humanTankLostAt.remove(humanKey);
					_mgr._noTankSince.remove(ownerId);
					return gate(state, true, "HUMAN_TANK_AGGRO");
				}
				// The human already pulled this mob and lost it: hold briefly so the leader can taunt it back, then
				// resume instead of waiting out the long no-tank countdown (FakePlayerRaidHumanTankGraceSeconds).
				if (_mgr._releasedRaidTargets.contains(humanKey))
				{
					final long lostNow = System.currentTimeMillis();
					final long lostAt = _mgr._humanTankLostAt.computeIfAbsent(humanKey, k -> lostNow);
					final long grace = FakePlayersConfig.FAKE_PLAYER_RAID_HUMAN_TANK_GRACE * 1000L;
					if ((lostNow - lostAt) >= grace)
					{
						return gate(state, true, "HUMAN_TANK_GRACE_OVER");
					}
					return gate(state, false, "HUMAN_TANK_REGAIN(" + ((lostNow - lostAt) / 1000) + "/" + (grace / 1000) + "s)");
				}
			}
			// The no-tank fail-open is only for a raid mob that is already fighting someone. Merely targeting an idle
			// boss must never make the party pull it (Trello card 68).
			if (raid.getAggroList().isEmpty())
			{
				_mgr._noTankSince.remove(ownerId);
				return gate(state, false, "NO_TANK_IDLE_RAID");
			}
			final long noTankNow = System.currentTimeMillis();
			final Long since = _mgr._noTankSince.putIfAbsent(ownerId, noTankNow);
			if ((since != null) && ((noTankNow - since) >= NO_TANK_FAILOPEN_MS))
			{
				// No living tank for a while now - the corpse grace window expired unraised, or the party never
				// had one. Fail open instead of holding every non-tank member forever with no visible way out.
				if (_mgr._released.add(ownerId))
				{
					_mgr.deliver(state, "no tank up, going in - say 'hold' to stop");
				}
				return gate(state, true, "NO_TANK_FAILOPEN");
			}
			final long waited = (since == null) ? 0 : (noTankNow - since);
			return gate(state, false, "NO_TANK_WAIT(" + (waited / 1000) + "/" + (NO_TANK_FAILOPEN_MS / 1000) + "s)");
		}
		_mgr._noTankSince.remove(ownerId);
		final long now = System.currentTimeMillis();
		if ((tank.recoveryUntil > now) && (tank.npc.getCurrentHpPercent() < POST_RES_TANK_READY_PERCENT))
		{
			return gate(state, false, "TANK_RECOVERING"); // tank just stood up; let support heal it and let taunts land before DPS resumes
		}
		if (tank.npc.getCurrentHpPercent() >= POST_RES_TANK_READY_PERCENT)
		{
			tank.recoveryUntil = 0;
		}

		final long key = raidKey(ownerId, raid.getObjectId());
		final Creature hated = raid.getMostHated();
		if (hated == tank.npc)
		{
			_mgr._releasedRaidTargets.add(key);
			return gate(state, true, "TANK_HAS_AGGRO");
		}
		// An ADD (raid minion), once opened, stays free for EVERY dps regardless of who currently holds it. The old
		// rule re-locked the add the moment a party member was most-hated on it - but a melee DD out-aggros the tank
		// on an add almost instantly, which (a) locked every OTHER DD out of that add (they all target the same
		// lowest-HP add, so only one ever fought and the rest stood idle) and (b) bounced the holder in and out as the
		// tank re-taunted (the "run to the add, run back, repeat" behaviour). The main BOSS keeps the strict rule so
		// dps still hold off it while it is loose on a squishy and the tank reclaims it.
		if (_mgr._releasedRaidTargets.contains(key) && (raid.isRaidMinion() || (hated == null) || !_mgr.isPartyMember(state, hated)))
		{
			return gate(state, true, "TARGET_RELEASED");
		}
		// non-tank waits for the tank to own this exact raid mob/add - name who currently holds it, the usual culprit
		return gate(state, false, "BOSS_LOCKED(hate=" + _mgr.describe(hated) + ")");
	}

	boolean hasRaidRelease(Player owner)
	{
		if (owner == null)
		{
			return false;
		}
		final int ownerId = owner.getObjectId();
		if (_mgr._released.contains(ownerId))
		{
			return true;
		}
		for (Long key : _mgr._releasedRaidTargets)
		{
			if (raidOwnerId(key) == ownerId)
			{
				return true;
			}
		}
		return false;
	}

	void clearRaidRelease(Player owner)
	{
		if (owner == null)
		{
			return;
		}
		final int ownerId = owner.getObjectId();
		_mgr._released.remove(ownerId);
		_mgr._releasedRaidTargets.removeIf(key -> raidOwnerId(key) == ownerId);
		_mgr._noTankSince.remove(ownerId); // fresh countdown for the next pull, not whatever was left over from the last one
		_mgr._humanTankLostAt.keySet().removeIf(key -> raidOwnerId(key) == ownerId);
	}

	/**
	 * Tank-death re-lock: pull the BOSS back behind the gate but keep already-released minions attackable. The old
	 * full {@link #clearRaidRelease} here starved the party to death in the Ruell wipe - every tank death (it died
	 * three times) re-locked every add, so DPS stood idle waiting for a tank that lived seconds at a time, and the
	 * fight produced almost no damage while the adds farmed the party. The adds are already ON the party; locking
	 * DPS out of them protects nothing.
	 */
	void relockBoss(Player owner)
	{
		if (owner == null)
		{
			return;
		}
		final int ownerId = owner.getObjectId();
		_mgr._released.remove(ownerId);
		_mgr._releasedRaidTargets.removeIf(key ->
		{
			if (raidOwnerId(key) != ownerId)
			{
				return false;
			}
			final WorldObject obj = World.getInstance().findObject((int) (key & 0xffffffffL));
			return !(obj instanceof Monster) || !((Monster) obj).isRaidMinion(); // re-lock the boss (and anything gone); keep live adds open
		});
		_mgr._noTankSince.remove(ownerId);
		_mgr._humanTankLostAt.keySet().removeIf(key -> raidOwnerId(key) == ownerId);
	}

	static long raidKey(int ownerId, int raidObjectId)
	{
		return (((long) ownerId) << 32) ^ (raidObjectId & 0xffffffffL);
	}

	static int raidOwnerId(long key)
	{
		return (int) (key >> 32);
	}

	/**
	 * Holds ranged DPS/support in a spread raid backline instead of FOLLOWing the leader/tank into melee. The lane is
	 * based on the owner-side of the raid so the party stands in a familiar player-side arc, with stable per-member
	 * lateral offsets to reduce shared AoE hits and cast interruption from body-stacking.
	 * @return {@code true} if a move was issued and the caller should skip attacking/casting this tick
	 */
	boolean positionRaidBackline(Member state, Monster raid, int desiredRange, int tolerance)
	{
		return positionRaidBackline(state, raid, desiredRange, tolerance, RAID_SPREAD_STEP);
	}

	boolean positionRaidBackline(Member state, Monster raid, int desiredRange, int tolerance, int spreadStep)
	{
		final Player npc = state.npc;
		if (npc.isCastingNow() || npc.isMovementDisabled() || npc.isSitting())
		{
			return false;
		}
		// Already at a workable RADIAL distance with line of sight: fight from here. The old settled check
		// measured distance to the exact lane point - whose reference is the LEADER, so while the leader kited
		// around, the point never held still and an archer could spend the whole fight "repositioning" without
		// firing one shot (third Ruell attempt: the archer was idle at full HP/MP for the entire fight). The lane
		// is a nice-to-have; being in range and shooting is the job.
		if ((npc.calculateDistance2D(raid) <= (desiredRange + tolerance)) && GeoEngine.getInstance().canSeeTarget(npc, raid))
		{
			state.positionTicks = 0;
			return false;
		}
		// Stall cap: if we've been chasing a stand point for several ticks (geo-clipped lane, moving reference),
		// give up and fight from wherever we are rather than repositioning forever.
		if (state.positionTicks >= 4)
		{
			state.positionTicks = 0;
			return false;
		}
		Creature reference = state.owner;
		if ((reference == null) || (raid.calculateDistance2D(reference) < 120))
		{
			reference = npc;
		}
		double dx = reference.getX() - raid.getX();
		double dy = reference.getY() - raid.getY();
		double distance = Math.hypot(dx, dy);
		if (distance < 1)
		{
			dx = npc.getX() - raid.getX();
			dy = npc.getY() - raid.getY();
			distance = Math.max(1, Math.hypot(dx, dy));
		}
		final double nx = dx / distance;
		final double ny = dy / distance;
		final double perpX = -ny;
		final double perpY = nx;
		final int lane = ((npc.getObjectId() % 7) - 3) * spreadStep; // -3..+3 stable lanes
		// LOS-validated: a far backline lane in a cramped raid room clips behind a wall/pillar, and the core silently
		// rejects an offensive cast with no line of sight - so a caster/archer parked there never fires and reads as
		// idle. Pull the stand point inward until it can actually see the boss instead of committing to a blind lane.
		final Location destination = _mgr.losStandPoint(npc, raid, nx, ny, perpX, perpY, desiredRange, lane);
		if (npc.calculateDistance2D(destination) <= tolerance)
		{
			state.positionTicks = 0;
			return false;
		}
		state.positionTicks++;
		npc.setRunning();
		npc.getAI().setIntention(Intention.MOVE_TO, destination);
		return true;
	}

	/** A boss's danger profile, read once from its skill list per template. */
	private PhantomRaidRing.Danger raidDanger(Monster boss)
	{
		return _mgr._raidDanger.computeIfAbsent(boss.getId(), id -> PhantomRaidDanger.danger(boss.getTemplate().getSkills().values()));
	}

	/** This member's slot on the ring and the ring's size: the owner's living ranged members, by object id. */
	private int[] ringSlot(Member state)
	{
		final List<Integer> ids = new ArrayList<>();
		for (Member other : _mgr._members.values())
		{
			if ((other.owner == state.owner) && isRanged(other.role) && !other.npc.isDead())
			{
				ids.add(other.npc.getObjectId());
			}
		}
		if (!ids.contains(state.npc.getObjectId()))
		{
			ids.add(state.npc.getObjectId());
		}
		ids.sort(null);
		return new int[]
		{
			ids.indexOf(state.npc.getObjectId()),
			ids.size()
		};
	}

	/**
	 * Holds a ranged member (nuker, archer, healer, buffer) in its slot on a ring around a raid boss: a fixed angle that
	 * skips the cone in front of the boss (the tank's side, where frontal attacks land) and, for a boss with a rear
	 * attack, the cone behind it ({@link PhantomRaidRing}). It stands at its own reach, which keeps it outside the boss's
	 * round area attacks whenever its reach allows. It only moves when it is clearly misplaced: out of reach or sight, in
	 * a forbidden cone, needlessly inside the boss's danger, too far from its slot's angle, or (a support) out of reach of
	 * the member it keeps alive.
	 * @param reach how far from the boss it may stand (its spell, bow or support reach)
	 * @param keepNear a member it must stay in reach of (the tank a healer keeps alive), or {@code null}
	 * @param keepRange how close it stays to {@code keepNear}
	 */
	RingMove raidRing(Member state, Monster boss, int reach, Creature keepNear, int keepRange)
	{
		final Player npc = state.npc;
		if (npc.isCastingNow() || npc.isMovementDisabled() || npc.isSitting())
		{
			return RingMove.PLACED;
		}
		final PhantomRaidRing.Danger danger = raidDanger(boss);
		final double facing = LocationUtil.convertHeadingToDegree(boss.getHeading());
		final int[] slot = ringSlot(state);
		final double slotAngle = PhantomRaidRing.slotAngle(facing, slot[0], slot[1], danger.behind());
		final double distance = npc.calculateDistance2D(boss);
		final double angle = PhantomRaidRing.normalize(Math.toDegrees(Math.atan2(npc.getY() - boss.getY(), npc.getX() - boss.getX())));
		final boolean placed = (distance <= (reach + CASTER_REACH_SLACK)) //
			&& !PhantomRaidRing.inForbiddenCone(angle, facing, danger.behind()) //
			&& (Math.abs(PhantomRaidRing.difference(angle, slotAngle)) <= RING_SLOT_SLACK) //
			&& !PhantomRaidRing.needlesslyClose(distance, reach, danger.roundRadius(), RING_DANGER_MARGIN) //
			&& ((keepNear == null) || (npc.calculateDistance2D(keepNear) <= keepRange)) //
			&& GeoEngine.getInstance().canSeeTarget(npc, boss);
		if (placed)
		{
			state.positionTicks = 0;
			return RingMove.PLACED;
		}
		if (state.positionTicks >= RING_STALL_TICKS)
		{
			state.positionTicks = 0;
			return RingMove.FAILED; // chased a slot for several ticks without getting there: fight from where it is
		}
		final Location destination = ringPoint(npc, boss, slotAngle, reach, facing, danger.behind(), keepNear, keepRange);
		if (destination == null)
		{
			return RingMove.FAILED;
		}
		if (npc.calculateDistance2D(destination) <= RING_ARRIVED)
		{
			state.positionTicks = 0;
			return RingMove.PLACED;
		}
		state.positionTicks++;
		npc.setRunning();
		if (!npc.isMoving() || (Math.hypot(npc.getXdestination() - destination.getX(), npc.getYdestination() - destination.getY()) > 50))
		{
			npc.getAI().setIntention(Intention.MOVE_TO, destination);
		}
		return RingMove.MOVED;
	}

	/**
	 * A reachable stand point for a ring slot that can see the boss: the slot's angle at the member's reach first, then
	 * the angles beside it (never inside a forbidden cone) and shorter radii, so a pillar or wall does not leave it blind.
	 * @return the point, or {@code null} when none works
	 */
	private Location ringPoint(Player npc, Monster boss, double slotAngle, int reach, double facing, boolean avoidBehind, Creature keepNear, int keepRange)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		final int instanceId = npc.getInstanceId();
		final int stand = Math.max(LOS_STEP_MIN, reach - RING_REACH_INSET);
		for (int radius = stand; radius >= LOS_STEP_MIN; radius -= LOS_STEP)
		{
			for (int offset : RING_ANGLE_TRIES)
			{
				final double angle = slotAngle + offset;
				if ((offset != 0) && PhantomRaidRing.inForbiddenCone(angle, facing, avoidBehind))
				{
					continue;
				}
				final double rad = Math.toRadians(angle);
				final Location candidate = geo.getValidLocation(npc, new Location(boss.getX() + (int) (Math.cos(rad) * radius), boss.getY() + (int) (Math.sin(rad) * radius), npc.getZ()));
				if ((keepNear != null) && (keepNear.calculateDistance2D(candidate) > keepRange))
				{
					continue;
				}
				if (geo.canSeeTarget(candidate.getX(), candidate.getY(), candidate.getZ(), boss.getX(), boss.getY(), boss.getZ(), instanceId))
				{
					return candidate;
				}
			}
		}
		return null;
	}

	/**
	 * A healer or buffer in a raid: its slot on the ring around the boss within heal reach of the tank (FPC-474), else
	 * the old spread backline lane.
	 * @return whether it is placed or moving there (the caller does not follow the tank then)
	 */
	boolean supportRaidPosition(Member state, Player tank)
	{
		final Monster boss = engagedBoss(state);
		if (boss != null)
		{
			final RingMove ring = raidRing(state, boss, supportRingReach(boss, tank), tank, RING_SUPPORT_HEAL_RANGE);
			if (ring != RingMove.FAILED)
			{
				return true;
			}
		}
		final Monster raid = engagedRaid(state);
		return (raid != null) && positionRaidBackline(state, raid, RAID_BACKLINE_RANGE, RAID_BACKLINE_TOLERANCE);
	}

	/**
	 * How far from the boss a healer or buffer stands on the ring: its backline range, cut so its slot stays within heal
	 * reach of the tank it keeps alive (the tank stands at the boss's front, so a side slot is that much further away).
	 */
	private static int supportRingReach(Monster boss, Creature tank)
	{
		final int tankOff = (tank == null) ? 0 : (int) tank.calculateDistance2D(boss);
		return Math.max(LOS_STEP_MIN, Math.min(RAID_BACKLINE_RANGE, RING_SUPPORT_HEAL_RANGE - tankOff - RING_REACH_INSET));
	}

	/**
	 * Active threat management for a TANK. It is NOT gated behind a raid - a tank holding aggro is useful in any
	 * group fight - but it behaves differently by situation so it doesn't waste taunt cooldowns on trash:
	 * <ul>
	 * <li><b>Raid boss</b> ({@code isRaid()}): keep threat pinned. Re-taunt the boss whenever the taunt is off
	 * cooldown, because a boss makes so much hate the tank must spam taunt to stay on top.</li>
	 * <li><b>Loose mob</b>: any mob whose most-hated is a non-tank party member (it slipped onto the healer/nuker/
	 * leader) is yanked back, in any fight - the nearest such mob is targeted.</li>
	 * <li><b>Plain trash, nothing loose</b>: do nothing special - ordinary melee hate from assisting is enough.</li>
	 * </ul>
	 * The taunt chosen is Aggression (single-target, longer range) when the victim is in cast range, otherwise Aura
	 * of Hate (a self-centred AoE) when the victim is inside its affect radius - so the tank uses whichever can
	 * actually land rather than casting into the void.
	 * @return {@code true} if a taunt was cast (or is in progress) this tick, so the caller skips re-issuing ATTACK
	 */
	/**
	 * FakePlayerRaidTankHate: keeps the phantom tank's hate on a raid mob it is already fighting a margin above whoever
	 * is second, so damage dealers (the human leader included) do not pull it off between taunts. Only tops up the
	 * tank's own entry; nobody else's hate changes, and it stops the moment the tank dies or leaves the fight.
	 */
	void holdRaidHate(Member state, Monster focus)
	{
		final Player npc = state.npc;
		if (!FakePlayersConfig.FAKE_PLAYER_RAID_TANK_HATE || (focus == null) || !focus.isRaid() || focus.isDead() || npc.isDead() || (npc.calculateDistance2D(focus) > RAID_TANK_HATE_RANGE))
		{
			return;
		}
		final long own = focus.getHating(npc);
		if (own <= 0)
		{
			return; // not on its hate list yet: the tank has to open the fight itself
		}
		long second = 0;
		for (AggroInfo info : focus.getAggroList().values())
		{
			if (info.getAttacker() != npc)
			{
				second = Math.max(second, info.getHate());
			}
		}
		final long wanted = (long) Math.ceil(second * FakePlayersConfig.FAKE_PLAYER_RAID_TANK_HATE_MARGIN);
		if (wanted > own)
		{
			focus.addDamageHate(npc, 0, wanted - own);
		}
	}

	boolean maintainThreat(Member state, Monster assistTarget)
	{
		final Player npc = state.npc;
		if (npc.isCastingNow())
		{
			return true; // already taunting; let it land before swinging again
		}
		resolveTaunts(state);
		if ((state.aggression == null) && (state.auraOfHate == null))
		{
			return false; // too low-level to have a taunt yet - just melee (graceful degrade)
		}
		// Floor between taunts. Without it, a tank that has lost aggro (e.g. just after a battle-res) finds every mob
		// "loose" every tick and taunt-spams forever - never auto-attacking, so it does no melee damage, builds no
		// melee hate and stands idle between casts (the "tank didn't resume hitting the boss after res" bug). Throttling
		// taunts makes it spend the in-between ticks auto-attacking, which both does damage and sustains the hate that
		// keeps the mobs on it. The longer most-hated refresh below still applies on top.
		if ((System.currentTimeMillis() - state.lastTauntAt) < TAUNT_MIN_INTERVAL)
		{
			return false;
		}
		// Pick the mob to pin: a mob loose on a squishy first (nearest one), else the raid boss we're tanking.
		final List<Monster> loose = _mgr.findLooseMobs(state);
		// Several mobs loose at once: the tank calls it (throttled) so the party hears the fight going sideways.
		if (loose.size() >= 3)
		{
			final PartyMood mood = _mgr.mood(state.owner);
			final long barkNow = System.currentTimeMillis();
			if ((mood != null) && ((barkNow - mood.overwhelmedBarkAt) >= OVERWHELMED_BARK_COOLDOWN))
			{
				mood.overwhelmedBarkAt = barkNow;
				_mgr.bark(state, "You're the tank and " + loose.size() + " mobs just slipped off you onto your party. Call it out in one very short line.", "can't hold them all, watch aggro");
			}
		}
		final Monster victim;
		if (!loose.isEmpty())
		{
			victim = nearest(npc, loose); // a mob slipped onto a squishy - always grab it back now
		}
		else if (assistTarget.isRaid())
		{
			// Already top of the boss's aggro? DON'T re-taunt every tick - the tank's own auto-attacks keep it on
			// top, so spamming Aggression/Aura of Hate every second just drained the tank's whole MP bar (then it
			// couldn't taunt when a DPS spike finally pulled aggro, and the party wiped). Re-taunt only if aggro is
			// NOT on us, or a slow refresh interval has elapsed as insurance.
			if ((assistTarget.getMostHated() == npc) && ((System.currentTimeMillis() - state.lastTauntAt) < TAUNT_REFRESH_MS))
			{
				return false; // threat is held - keep swinging and save the MP
			}
			victim = assistTarget;
		}
		else
		{
			return false; // plain trash and nothing slipped - ordinary melee hate is enough, save the taunt
		}
		// Prefer Aggression (single-target, precise, 400-800 range) when the victim is in range; otherwise fall back
		// to Aura of Hate (a self-centred AoE) when the victim is inside its affect radius (tank stands in the pack).
		if (castable(npc, state.aggression) && (npc.calculateDistance2D(victim) <= state.aggression.getCastRange()))
		{
			if (DEBUG && victim.isRaid())
			{
				_mgr.dbg("TAUNT " + npc.getName() + " casts Aggression on '" + victim.getName() + "' (was hating " + _mgr.describe(victim.getMostHated()) + ")");
			}
			npc.setTarget(victim);
			npc.setRunning();
			final boolean launched = castManaged(state, state.aggression);
			if (launched)
			{
				state.lastTauntAt = System.currentTimeMillis();
			}
			return launched || (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER && (state.play.combat.lastOutcome() == PhantomCombatController.Outcome.APPROACHING));
		}
		if (castable(npc, state.auraOfHate) && (npc.calculateDistance2D(victim) <= state.auraOfHate.getAffectRange()))
		{
			if (DEBUG && victim.isRaid())
			{
				_mgr.dbg("TAUNT " + npc.getName() + " casts Aura of Hate near '" + victim.getName() + "' (was hating " + _mgr.describe(victim.getMostHated()) + ")");
			}
			npc.setTarget(victim); // AURA taunt centres its effect on the caster; a valid hostile target satisfies the cast
			final boolean launched = castManaged(state, state.auraOfHate);
			if (launched)
			{
				state.lastTauntAt = System.currentTimeMillis();
			}
			return launched || (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER && (state.play.combat.lastOutcome() == PhantomCombatController.Outcome.APPROACHING));
		}
		return false; // taunt on cooldown / out of MP / victim out of reach - keep swinging, retry next tick
	}

	/** Lazily resolves the tank's two taunt skills from its known list (it may know one, both, or neither). */
	void resolveTaunts(Member state)
	{
		if (state.tauntLookedUp)
		{
			return;
		}
		state.tauntLookedUp = true;
		state.aggression = state.npc.getKnownSkill(AGGRESSION_ID);
		state.auraOfHate = state.npc.getKnownSkill(AURA_OF_HATE_ID);
	}

	/**
	 * The human party leader when they are personally acting as the raid tank: a living tank-class player. Returned only
	 * for the human, never a phantom - the recruited tank keeps its own {@link Member} path (recovery, reclaim, taunt
	 * upkeep) which a human does not have. Used to release DPS immediately once the human genuinely holds the boss,
	 * instead of leaning on the no-tank fail-open timeout. It deliberately does NOT stand in for the phantom tank in the
	 * squishy self-defense / reclaim logic: a human is not guaranteed to re-taunt, so those paths stay fail-open.
	 */
	Player humanRaidTank(Member state)
	{
		final Player owner = state.owner;
		if ((owner == null) || owner.isDead())
		{
			return null;
		}
		return (PhantomManager.roleForClass(owner.getPlayerClass()) == PartyRole.TANK) ? owner : null;
	}

	/** {@code true} if a live raid boss is in combat near the party - drives pre-emptive healing and no MP-sitting. */
	boolean raidEngaged(Member state)
	{
		return engagedRaid(state) != null;
	}

	/**
	 * Raid kill order for a DPS member: when the boss has live minions/adds up, clear the adds before the boss. Returns
	 * the add this member should switch to (the lowest-HP one, to finish kills fastest), or {@code null} to stay on the
	 * boss. Only adds the member may legally attack (tank-held or released, per {@link #mayAttackRaid}) are considered,
	 * so this never makes DPS pull an untanked add - it just re-prioritises among targets already in play.
	 */
	Monster raidKillOrderTarget(Member state, Monster bossTarget)
	{
		if (spreading(state))
		{
			return spreadAddTarget(state, bossTarget);
		}
		final Monster healer = healerAddTarget(state);
		if ((healer != null) && (healer != bossTarget) && mayAttackRaid(state, healer))
		{
			return healer; // the boss's healers die first: every heal they land undoes the party's damage
		}
		final Monster dangerous = dangerousAddTarget(state, bossTarget);
		if (dangerous != null)
		{
			return dangerous;
		}
		Monster best = null;
		int bestHp = Integer.MAX_VALUE;
		for (Monster raid : engagedRaids(state))
		{
			if (raid.isDead() || !raid.isRaidMinion() || (raid == bossTarget) || !mayAttackRaid(state, raid))
			{
				continue;
			}
			final int hp = (int) raid.getCurrentHp();
			if (hp < bestHp)
			{
				bestHp = hp;
				best = raid;
			}
		}
		return best;
	}

	/**
	 * The raid mob this member may legally fight when its normal assist focus is missing or gated: the lowest-HP
	 * engaged raid mob that passes {@link #mayAttackRaid} (execute-rule slivers, minions on the leader or on this
	 * member, and released targets all qualify through it), or {@code null} to keep holding. This is what keeps
	 * the party fighting when the raid is beating on THEM while the leader is dead, targetless, or aiming at the
	 * one target that is still gated - the second Ruell attempt had the whole DPS line idle for minutes in
	 * exactly those states.
	 */
	Monster raidFallbackTarget(Member state)
	{
		if (spreading(state))
		{
			final Monster add = spreadAddTarget(state, null);
			if (add != null)
			{
				return add;
			}
		}
		final Monster healer = healerAddTarget(state);
		if ((healer != null) && mayAttackRaid(state, healer))
		{
			return healer;
		}
		final Monster dangerous = dangerousAddTarget(state, null);
		if (dangerous != null)
		{
			return dangerous;
		}
		Monster best = null;
		int bestHp = Integer.MAX_VALUE;
		for (Monster raid : engagedRaids(state))
		{
			if (raid.isDead() || !mayAttackRaid(state, raid))
			{
				continue;
			}
			final int hp = (int) raid.getCurrentHp();
			if (hp < bestHp)
			{
				bestHp = hp;
				best = raid;
			}
		}
		return best;
	}

	/** @return whether this member is in a live raid party of living bots (its leader leads a live raid, FPC-862) */
	private static boolean livingRaid(Member state)
	{
		return (state.owner != null) && PhantomManager.getInstance().isLivingRaidLeader(state.owner);
	}

	/**
	 * FPC-862: in a live raid of living bots, the minion every damage dealer takes first: the most dangerous one it may attack (a damage skill
	 * counts 2, a bow 1: {@link HotRaidParties#minionDanger}), the lowest HP of those, so all of them pick the same one and it dies
	 * fast. At Sebek 2026-12-23 they spread over the two melee Fanatics while the three Priests shot the tank and the healer dead.
	 * @return the minion, or null when no dangerous one is up (the old order: the lowest HP minion)
	 */
	private Monster dangerousAddTarget(Member state, Monster bossTarget)
	{
		if (!livingRaid(state))
		{
			return null;
		}
		Monster best = null;
		int bestDanger = 0;
		double bestHp = Double.MAX_VALUE;
		for (Monster raid : engagedRaids(state))
		{
			if (raid.isDead() || !raid.isRaidMinion() || (raid == bossTarget))
			{
				continue;
			}
			final int danger = HotRaidParties.minionDanger(raid.getTemplate());
			if ((danger <= 0) || (danger < bestDanger) || ((danger == bestDanger) && (raid.getCurrentHp() >= bestHp)) || !mayAttackRaid(state, raid))
			{
				continue;
			}
			best = raid;
			bestDanger = danger;
			bestHp = raid.getCurrentHp();
		}
		return best;
	}

	/** @return {@code true} while this member's leader has told the party to attack freely in the raid fight (FPC-682) */
	private boolean spreading(Member state)
	{
		return (state.owner != null) && _mgr._spreadAdds.contains(state.owner.getObjectId());
	}

	/**
	 * "Attack freely" in a raid (FPC-682): the add this DPS member takes. Of the raid minions it may legally attack (tank-held or
	 * released, {@link #mayAttackRaid}), not the boss: the nearest one no other member of the party is on, else the nearest one.
	 * A healer add (Queen Ant's Nurse Ants) is taken only when nothing else is up, since it never fights back.
	 * @param bossTarget the boss to leave alone, or {@code null}
	 * @return the add, or {@code null} to stay on the boss
	 */
	private Monster spreadAddTarget(Member state, Monster bossTarget)
	{
		final Set<Integer> taken = new HashSet<>();
		for (Member other : _mgr._members.values())
		{
			if ((other != state) && (other.owner == state.owner) && !other.npc.isDead() && (other.npc.getTarget() instanceof Monster mob))
			{
				taken.add(mob.getObjectId());
			}
		}
		Monster best = null;
		double bestScore = Double.MAX_VALUE;
		for (Monster raid : engagedRaids(state))
		{
			if (raid.isDead() || !raid.isRaidMinion() || (raid == bossTarget) || !mayAttackRaid(state, raid))
			{
				continue;
			}
			double score = state.npc.calculateDistance2D(raid);
			if (taken.contains(raid.getObjectId()) && (state.npc.getTarget() != raid))
			{
				score += SPREAD_TAKEN_PENALTY; // someone else is on it: another add first, if there is one
			}
			if (isHealerAdd(state, raid))
			{
				score += SPREAD_HEALER_PENALTY; // it never fights: last
			}
			if (score < bestScore)
			{
				bestScore = score;
				best = raid;
			}
		}
		return best;
	}

	/** Spread order: added distance for an add another member already fights, and for a healer add (FPC-682). */
	private static final double SPREAD_TAKEN_PENALTY = 1000;
	private static final double SPREAD_HEALER_PENALTY = 100000;

	/** A raid mob near the party currently mid-cast of a telegraphed AoE/teleport, or {@code null}. */
	private Monster dangerousCaster(Member state)
	{
		for (Monster raid : engagedRaids(state))
		{
			if (raid.isCastingNow())
			{
				final Skill skill = raid.getLastSkillCast();
				if ((skill != null) && PhantomRaidDanger.dangerous(skill))
				{
					return raid;
				}
			}
		}
		return null;
	}

	/**
	 * If a raid mob is mid-cast of an area attack worth leaving ({@link PhantomRaidDanger#dangerous}: damage, a disable or a
	 * buff strip; an area root is not) and this member stands inside it, it steps out and skips this tick's action. The
	 * blast's centre is the caster for an aura and its target (usually the tank) for an area cast on a target; a blast only
	 * in front of or behind the caster is left alone by a member outside that cone. A member already clear keeps fighting.
	 * @return {@code true} if the member is stepping out (the caller should return)
	 */
	boolean avoidAoe(Member state)
	{
		final Monster src = dangerousCaster(state);
		if (src == null)
		{
			return false;
		}
		final Skill danger = src.getLastSkillCast();
		if (danger == null)
		{
			return false;
		}
		final Player npc = state.npc;
		final double facing = LocationUtil.convertHeadingToDegree(src.getHeading());
		final double bearing = PhantomRaidRing.normalize(Math.toDegrees(Math.atan2(npc.getY() - src.getY(), npc.getX() - src.getX())));
		final double off = Math.abs(PhantomRaidRing.difference(bearing, facing));
		if ((PhantomRaidDanger.frontOnly(danger) && (off >= 90)) || (PhantomRaidDanger.behindOnly(danger) && (off <= 90)))
		{
			return false; // a cone attack on the other side
		}
		final WorldObject victim = src.getTarget();
		final WorldObject centre = (PhantomRaidDanger.targetCentred(danger) && (victim instanceof Creature) && (victim != src)) ? victim : src;
		final int radius = Math.max(danger.getAffectRange(), AOE_MIN_RADIUS) + AOE_STEP_MARGIN + ((centre == src) ? src.getTemplate().getCollisionRadius() : 0);
		if ((centre == npc) || (npc.calculateDistance2D(centre) >= radius))
		{
			return false; // already clear of the blast (or it is the blast's own target, which cannot outrun it)
		}
		standIfSitting(npc);
		if (DEBUG)
		{
			_mgr.dbg("AOE " + npc.getName() + " (" + state.role + ") steps out of '" + danger.getName() + "' cast by '" + src.getName() + "'");
		}
		// Straight away from the blast's centre to past its edge; a step into a cone no slot uses turns to the ring slot.
		double dx = npc.getX() - centre.getX();
		double dy = npc.getY() - centre.getY();
		double distance = Math.hypot(dx, dy);
		if (distance < 1)
		{
			final double slot = Math.toRadians(PhantomRaidRing.slotAngle(facing, ringSlot(state)[0], ringSlot(state)[1], raidDanger(src).behind()));
			dx = Math.cos(slot);
			dy = Math.sin(slot);
			distance = 1;
		}
		Location out = new Location(centre.getX() + (int) ((dx / distance) * radius), centre.getY() + (int) ((dy / distance) * radius), npc.getZ());
		final double outBearing = PhantomRaidRing.normalize(Math.toDegrees(Math.atan2(out.getY() - src.getY(), out.getX() - src.getX())));
		if ((centre == src) && PhantomRaidRing.inForbiddenCone(outBearing, facing, raidDanger(src).behind()))
		{
			final double slot = Math.toRadians(PhantomRaidRing.slotAngle(facing, ringSlot(state)[0], ringSlot(state)[1], raidDanger(src).behind()));
			out = new Location(src.getX() + (int) (Math.cos(slot) * radius), src.getY() + (int) (Math.sin(slot) * radius), npc.getZ());
		}
		npc.setRunning();
		npc.getAI().setIntention(Intention.MOVE_TO, GeoEngine.getInstance().getValidLocation(npc, out));
		return true;
	}
}
