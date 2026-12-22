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

import static org.l2jmobius.gameserver.managers.PhantomManager.*;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.livingpop.BotDuels;
import org.l2jmobius.gameserver.livingpop.ClanWarFights;
import org.l2jmobius.gameserver.livingpop.ColdKarma;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.FlagTrainRules;
import org.l2jmobius.gameserver.livingpop.HotDecisionLog;
import org.l2jmobius.gameserver.livingpop.HotFightRules;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.livingpop.Revenge;
import org.l2jmobius.gameserver.managers.PhantomManager.*;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.player.CursedWeapon;
import org.l2jmobius.gameserver.model.actor.holders.player.Duel;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDamageReceived;
import org.l2jmobius.gameserver.model.events.listeners.AbstractEventListener;
import org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.actor.instance.Guard;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.type.WeaponType;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.modules.ModuleTeams;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.network.serverpackets.ExDuelAskStart;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2jmobius.gameserver.taskmanagers.AutoPlayTaskManager;

/** Phantom PvP and duels: defense, engagement, kiting, cursed weapon hunts and duel challenges. Bodies moved from {@link PhantomManager}; it holds the PvP asks and help calls, so the manager makes exactly one. */
final class PhantomPvpDriver
{
	private final PhantomManager _mgr;

	/** Victims (object id) whose call for help is still heard, until when: clanmates and party members come from further away for them. */
	private final ConcurrentHashMap<Integer, HelpCall> _helpCalls = new ConcurrentHashMap<>();

	/** One call for help: how long it is heard and who has come from beyond the normal radius (at most the setting's helpers). */
	private record HelpCall(long until, Set<Integer> joined)
	{
	}
	/** A living bot looks for a killer it holds a grudge against this often. */
	private static final long REVENGE_SCAN_MS = 3000L;

	PhantomPvpDriver(PhantomManager owner)
	{
		_mgr = owner;
	}

	/**
	 * Authoritative target assignment (runs every {@link PhantomManager#DECONFLICT_INTERVAL}). Two passes:
	 * <ol>
	 * <li>Honor each phantom's current valid target, resolving collisions so the closest phantom keeps a mob
	 * and the rest are bumped; detect kills (claimed mob now dead) and start a short post-kill breather.</li>
	 * <li>Give every phantom that has no mob (and is past its breather) the nearest <i>unclaimed</i>, free
	 * monster, claiming it. This is what stops phantoms ganging up: a freed mob is handed to ONE phantom
	 * rather than left for the native AutoPlay scan to re-pick simultaneously.</li>
	 * </ol>
	 * Also stands a resting phantom up immediately if a threat appears, rather than waiting for the slow tick.
	 */
	/**
	 * Phantom PvP self-defense tick (Phase 1). For each awake field hunter, either continues an active PvP
	 * engagement or notices a hostile player/phantom that has attacked it and starts one. The stand-or-flee call and
	 * the personality that shapes it live in {@link PhantomPvpManager}; this method is the wiring that reads state,
	 * sets the target/intention, and drives the retreat. It early-returns when the master switch (or self-defense) is
	 * off, so it costs nothing on a server with PvP disabled.
	 *
	 * <p>
	 * Scope for Phase 1 is field hunters. Recruited party members and buddies are driven by PhantomPartyManager and
	 * their PvP (party defense) is a later phase. Because the opponent is just a {@link Player}, a phantom defending
	 * itself against another phantom is already covered here with no extra logic.
	 * </p>
	 */
	void pvpCombat()
	{
		if (!PhantomPvpManager.pvpEnabled() || !FakePlayersConfig.PHANTOM_PVP_SPOT_DEFENSE)
		{
			for (PhantomData data : _mgr._phantoms.values())
			{
				clearSpotDefenseState(data);
			}
		}
		// Gate on the master switch, not one behavior: this driver also services active engagements, react-to-flagged,
		// and party/clan-defense engagements armed by startPvpDefense. Each behavior is gated individually below.
		if (!PhantomPvpManager.pvpEnabled())
		{
			_mgr.removeDisabledEncounters();
			_mgr.removeDisabledTeamFighters(); // FPC-245: nothing drives them while PvP is off
			_mgr.removeDisabledDuelists(); // FPC-254: nor arena duelists
			// FPC-115: switched off (a config reload). Release every open engagement once, or the hunt and party ticks
			// would keep deferring to phantoms nothing drives any more. Idle after that, as before.
			if (_mgr._pvpWasEnabled)
			{
				_mgr._pvpWasEnabled = false;
				releaseAllPvpEngagements(System.currentTimeMillis());
				WarBattles.getInstance().endAll(System.currentTimeMillis(), "PvP switched off"); // its members were let go above; the battles and the bots' war hold end with them
			}
		}
		// A duel released at switch-off may still start after its countdown; cancel it then, even if PvP was switched
		// back on meanwhile, since nothing is driving that phantom's side of it any more.
		if (!_mgr._duelsToCancel.isEmpty())
		{
			cancelPendingDuels(System.currentTimeMillis());
		}
		if (!PhantomPvpManager.pvpEnabled())
		{
			return;
		}
		_mgr._pvpWasEnabled = true;
		final long now = System.currentTimeMillis();
		WarBattles.getInstance().tick(now); // the war battles' orders for this tick, before the fighters read them
		for (PhantomData data : _mgr._phantoms.values())
		{
			final Player phantom = data.player;
			if (data.olympian || data.encounterActor || data.recruited || data.role.isBuddy() || data.resting || data.dormant || data.dispersing || phantom.isDead() || (data.pvpTargetOid != 0) || phantom.isInsideZone(ZoneId.PEACE) || phantom.isInsideZone(ZoneId.NO_PVP))
			{
				synchronized (data)
				{
					resetSpotObservation(data);
				}
			}
			if (data.olympian || data.autopilot || phantom.isInOlympiadMode() || (data.livingRaidPhase != 0))
			{
				continue; // an Olympiad noble fights only in its matches, driven by serviceOlympian; an autopilot never starts PvP; a live raid's leader fights its boss
			}
			try
			{
				// A danger-encounter actor runs its own one-fight script (approach, fight, leave).
				if (data.encounterActor)
				{
					_mgr.serviceEncounter(phantom, data, now);
					continue;
				}
				// A team fighter runs its own loop: buff, then hunt the nearest enemy of the other team (ModuleTeams).
				if (data.teamFighter)
				{
					_mgr.serviceTeamFighter(phantom, data, now);
					continue;
				}
				// A war fighter runs its battle order (WarBattles); the 60 s engagement cap never ends it.
				if (data.warBattleId != 0)
				{
					_mgr.phantomWarFighter().service(phantom, data, now);
					continue;
				}
				// An arena duelist does nothing on its own: it only plays out the duel it was sent to or asked into.
				if (data.arenaDuelist)
				{
					if (!PhantomPvpManager.duelsEnabled() && !phantom.isInDuel())
					{
						_mgr.despawnRecruit(phantom); // FPC-254: duels switched off while PvP stays on
						continue;
					}
					if ((data.pvpTargetOid != 0) && !phantom.isDead())
					{
						continuePvp(phantom, data, now);
					}
					else
					{
						tendArenaDuelist(phantom, data, now); // FPC-268
					}
					continue;
				}
				// Peace zone, dead, dormant, or mid-disperse: drop any engagement and skip (applies to every role).
				if (phantom.isDead() || data.dormant || data.dispersing || phantom.isInsideZone(ZoneId.PEACE))
				{
					if (data.pvpTargetOid != 0)
					{
						endPvp(phantom, data, resolvePvpTarget(data));
					}
					continue;
				}
				// Service an active engagement for ANY phantom: a field hunter defending itself or reacting, or a
				// recruited member / buddy that PhantomPartyManager peeled onto an attacker for party/clan defense.
				if (data.pvpTargetOid != 0)
				{
					maybeCallForHelp(phantom, data, resolvePvpTarget(data), now); // a fight it is losing: it shouts once the odds turn
					continuePvp(phantom, data, now);
					continue;
				}
				// Initiation (self-defense detection and react-to-flagged) is field hunters only. A recruited member or
				// buddy is engaged for defense by PhantomPartyManager via startPvpDefense, never self-initiated here.
				if (data.recruited || data.role.isBuddy())
				{
					continue;
				}
				if (PhantomPvpManager.selfDefenseEnabled())
				{
					final Player attacker = hostilePvpAttacker(phantom, data, now);
					if (attacker != null)
					{
						maybeCallForHelp(phantom, data, attacker, now);
						beginPvp(phantom, data, attacker, now);
						continue;
					}
				}
				// Clan/alliance defense for field hunters: help a clanmate or allymate under attack nearby. These are the
				// phantoms the player actually meets in the open world, so this is where clan defense is visible. Not
				// personality-gated (defending your own is not aggression); bounded by the defend radius and clan membership.
				if (PhantomPvpManager.clanDefenseEnabled())
				{
					final Player defendAgainst = clanDefendTarget(phantom, now);
					if (defendAgainst != null)
					{
						if (data.livingBotId > 0)
						{
							LivingPopulationManager.getInstance().noteDecision(data.livingBotId, "Went to help a clanmate against " + defendAgainst.getName());
						}
						beginPvp(phantom, data, defendAgainst, now);
						continue;
					}
				}
				// A living bot that remembers who killed it goes after that killer when it meets it alone and fairly (only a killer that
				// started it, for a real player). Same stand-or-flee driver as any other engagement.
				final Player avenge = revengeTarget(phantom, data, now);
				if (avenge != null)
				{
					stampBotAttack(data, avenge);
					beginPvp(phantom, data, avenge, now);
					continue;
				}
				servePendingStrike(phantom, data);
				if (data.pvpTargetOid != 0)
				{
					continue; // a player-killer strike began
				}
				if (seekCursed(phantom, data, now))
				{
					continue; // Zariche/Akamanah nearby: its bearer is fought, a dropped one is taken up
				}
				servePendingWarFight(phantom, data);
				if (data.pvpTargetOid != 0)
				{
					continue; // a clan war fight just began
				}
				// Phase 2: an idle aggressor may react to a nearby flagged (purple) or red (PK) target. Personality,
				// a per-consideration roll, cooldowns, level band, newbie protection, peace zones, and clan/ally
				// membership all gate it, so reacting is occasional and never touches a friendly target.
				reactToFlagged(phantom, data, now);
				// Phase 4: an aggressor field phantom may, rarely, start on a white player (or phantom) in the open field.
				if (data.pvpTargetOid == 0)
				{
					considerGank(phantom, data, now);
				}
				if (data.pvpTargetOid == 0)
				{
					_mgr.spotDefense(phantom, data, now);
				}
				// Phase 3: an idle, honorable phantom occasionally challenges a nearby player (or phantom) to a duel.
				if (data.pvpTargetOid == 0)
				{
					considerIssuingDuel(phantom, data, now);
				}
			}
			catch (Exception e)
			{
				LOGGER.warning(_mgr.getClass().getSimpleName() + ": pvpCombat error for " + phantom.getName() + ": " + e.getMessage());
			}
		}
	}

	/**
	 * Ends every open PvP engagement and duel (used once when the master switch is turned off by a reload). A stock
	 * duel the phantom is already in is canceled first (FPC-115), so it never keeps running with nothing driving the
	 * phantom. One that was accepted but is still counting down is canceled as soon as it starts.
	 */
	private void releaseAllPvpEngagements(long now)
	{
		for (PhantomData data : _mgr._phantoms.values())
		{
			if (data.pvpTargetOid == 0)
			{
				continue;
			}
			try
			{
				if (data.warBattleId != 0)
				{
					_mgr.leaveWarBattle(data.player); // PvP switched off: the war fighter leaves its battle cleanly, not just its engagement
					continue;
				}
				if (data.duelPhase != DUEL_NONE)
				{
					if (data.player.isInDuel())
					{
						cancelStockDuel(data.player);
					}
					else if ((data.duelPhase == DUEL_ASKED) || (data.duelPhase == DUEL_COUNTDOWN))
					{
						// Accepted (or maybe accepted just now) but not started: cancel it once it starts.
						_mgr._duelsToCancel.put(data.player.getObjectId(), now + DUEL_COUNTDOWN_MAX_MS);
					}
				}
				endPvp(data.player, data, resolvePvpTarget(data));
			}
			catch (Exception e)
			{
				LOGGER.warning(_mgr.getClass().getSimpleName() + ": PvP release error for " + data.player.getName() + ": " + e.getMessage());
			}
		}
	}

	/**
	 * While PvP is off: cancels any duel that was still counting down when the switch was turned off, the moment it
	 * starts, and forgets entries whose countdown window has passed without a duel starting.
	 */
	private void cancelPendingDuels(long now)
	{
		for (Map.Entry<Integer, Long> entry : _mgr._duelsToCancel.entrySet())
		{
			final PhantomData data = _mgr._phantoms.get(entry.getKey());
			if ((data != null) && (data.pvpTargetOid != 0))
			{
				_mgr._duelsToCancel.remove(entry.getKey()); // PvP is back on and a new engagement owns this phantom now
				continue;
			}
			final WorldObject object = World.getInstance().findObject(entry.getKey());
			if ((object instanceof Player) && ((Player) object).isInDuel())
			{
				cancelStockDuel((Player) object);
				_mgr._duelsToCancel.remove(entry.getKey());
			}
			else if ((now >= entry.getValue()) || !(object instanceof Player))
			{
				_mgr._duelsToCancel.remove(entry.getKey());
			}
		}
	}

	/**
	 * Cancels a running 1v1 stock duel through its own interruption path: an interrupted duelist makes the duel's next
	 * check end it as canceled, with the stock messages and HP restore, and no winner. A duel already decided (a
	 * winner or a defeated side) is left to finish normally.
	 */
	private static void cancelStockDuel(Player phantom)
	{
		if (phantom.getDuelState() == Duel.DUELSTATE_DUELLING)
		{
			phantom.setDuelState(Duel.DUELSTATE_INTERRUPTED);
		}
	}

	/**
	 * @param phantom the defending phantom
	 * @param data the phantom's state bag (holds the recorded last attacker)
	 * @param now the current time
	 * @return the {@link Player} (real player or another phantom) that recently hit this phantom and that the phantom
	 *         may legally strike back, or {@code null} if none. Detection is the damage record written by
	 *         {@link #attachPvpDamageListener}: a Player's stock attack-by list is never populated, so this cannot use
	 *         {@code getAttackByList()}. The recorded attacker must still be recent, in range, out of a peace zone,
	 *         and legally attackable (an assault on a phantom flags the attacker, so this holds for a genuine one).
	 */
	Player hostilePvpAttacker(Player phantom, PhantomData data, long now)
	{
		final int attackerOid = recentPvpAttackerOid(phantom, now);
		if (attackerOid == 0)
		{
			return null;
		}
		final WorldObject object = World.getInstance().findObject(attackerOid);
		if (!(object instanceof Player))
		{
			return null;
		}
		final Player attacker = (Player) object;
		if (!validPvpOpponent(phantom, attacker) || attacker.isDead() || attacker.isInsideZone(ZoneId.PEACE))
		{
			return null; // includes the phantom-versus-phantom gate: ignore a phantom attacker when that is disabled
		}
		if ((phantom.calculateDistance2D(attacker) > PVP_DANGER_RANGE) || !(attacker.isAutoAttackable(phantom) || (phantom.isCursedWeaponEquipped() && bearerMayAttack(phantom, attacker))))
		{
			return null; // a cursed weapon's bearer hits back at anyone it may attack, flagged or not (FPC-829)
		}
		return attacker;
	}

	/**
	 * Registers the self-defense damage listener on a phantom, so a hit from a Player is recorded on its state bag for
	 * the pvpCombat tick to react to. Only attached when PvP self-defense is enabled, so a PvP-disabled server registers
	 * nothing and the stock damage path stays free of any phantom listener. The stock {@code ON_CREATURE_DAMAGE_RECEIVED}
	 * event is used because a Player never populates its own attack-by list (that is Attackable/NPC-only).
	 * @param phantom the phantom to watch
	 * @param data the phantom's state bag (unused now; the record lives in the manager-level map)
	 */
	void attachPvpDamageListener(Player phantom, PhantomData data)
	{
		// Self-defense reads a phantom's own record; party defense reads a party-mate phantom's record, so either
		// behavior being on is reason to watch this phantom. Both off: register nothing (a PvP-disabled server is free).
		if (!PhantomPvpManager.selfDefenseEnabled() && !PhantomPvpManager.partyDefenseEnabled())
		{
			return;
		}
		final int victimOid = phantom.getObjectId();
		phantom.addListener(new ConsumerEventListener(phantom, EventType.ON_CREATURE_DAMAGE_RECEIVED, (OnCreatureDamageReceived event) -> recordPvpHit(victimOid, event), _mgr));
	}

	/** Records a Player-on-Player hit (real player or another phantom) on a watched victim into the shared record map. */
	private void recordPvpHit(int victimOid, OnCreatureDamageReceived event)
	{
		final Creature attacker = event.getAttacker();
		if (!(attacker instanceof Player) || (attacker.getObjectId() == victimOid))
		{
			return; // PvE damage from monsters, or self-inflicted, is not a PvP attacker
		}
		final Creature victim = event.getTarget();
		if ((victim != null) && attacker.isInDuel() && victim.isInDuel() && (attacker.getDuelId() == victim.getDuelId()))
		{
			return; // a hit between two duelists of the same duel is consensual: never grounds for self, party, or clan defense
		}
		_mgr._recentPvpVictims.put(victimOid, new long[]
		{
			attacker.getObjectId(),
			System.currentTimeMillis()
		});
	}

	/**
	 * Phase 2 react-to-flagged: an idle aggressor phantom occasionally engages a nearby flagged (purple) or red (PK)
	 * target. When configured, any phantom may consider red targets. Red targets are selected ahead of purple targets,
	 * then the nearest target within that reputation class is considered. Whether it engages or declines, it waits out
	 * the engage cooldown before reconsidering, so reactions are occasional rather than an every-tick dogpile.
	 */
	private void reactToFlagged(Player phantom, PhantomData data, long now)
	{
		if (!PhantomPvpManager.reactToFlaggedEnabled() || (now < data.nextInitiateAt))
		{
			return;
		}
		if (!PhantomPvpManager.mayReactToTarget(data.aggressor, FakePlayersConfig.PHANTOM_PVP_RED_REACT_ALL, true))
		{
			return;
		}
		final Player target = flaggedReactTarget(phantom, data.aggressor, now);
		if (target == null)
		{
			data.nextInitiateAt = now + PVP_REACT_SCAN_INTERVAL_MS; // nothing to react to; scan again shortly
			return;
		}
		final long cooldownMs = FakePlayersConfig.PHANTOM_PVP_ENGAGE_COOLDOWN_SECONDS * 1000L;
		data.nextInitiateAt = now + cooldownMs; // decided (engage or decline); hold off reconsidering until it passes
		if ((target.getKarma() > 0) ? PhantomPvpManager.rollRedReactEngage() : PhantomPvpManager.rollReactEngage())
		{
			_mgr._pvpVictimCooldownUntil.put(target.getObjectId(), now + cooldownMs); // stop other phantoms dogpiling it
			stampBotAttack(data, target);
			beginPvp(phantom, data, target, now);
		}
	}

	/**
	 * Phase 4 open-world ganking: an idle aggressor field phantom occasionally starts PvP on an unflagged (white) target near
	 * it, out of town and no-PvP zones. Rare (a roll per consideration and a long per-phantom cooldown whether it attacks or
	 * not), never on the same target twice in a while (a per-target cooldown shared by every phantom), never on a newbie or a
	 * target under the protection floor, and only inside a fair level band, so a fight it starts is one it can lose. A phantom
	 * target counts only with phantom-versus-phantom on, and only when it is idle (no fight, duel, party or helper role), so
	 * the field never chains into a brawl. The kill follows the server's own rules: the ganker turns red, and red phantoms
	 * draw the reactions of Phase 2. Living-population bots keep their own player-killer rules and never gank here.
	 */
	private void considerGank(Player phantom, PhantomData data, long now)
	{
		if (!PhantomPvpManager.mayGank(PhantomPvpManager.openWorldGankEnabled(), data.aggressor, data.livingBotId > 0, data.recruited || data.role.isBuddy() || (data.friendOwnerId != 0) || data.autopilot) || (now < data.nextGankAt))
		{
			return;
		}
		if (data.resting || phantom.isInParty() || phantom.isInDuel() || phantom.isInOlympiadMode() || (phantom.getInstanceId() != 0) || (phantom.getKarma() > 0) || phantom.isInsideZone(ZoneId.PEACE) || phantom.isInsideZone(ZoneId.NO_PVP) || data.olympian || data.encounterActor || data.teamFighter || data.arenaDuelist)
		{
			data.nextGankAt = now + PVP_REACT_SCAN_INTERVAL_MS;
			return;
		}
		final Player target = gankTarget(phantom, now);
		if (target == null)
		{
			data.nextGankAt = now + PVP_REACT_SCAN_INTERVAL_MS; // nobody fair nearby; look again shortly
			return;
		}
		data.nextGankAt = now + (Math.max(1, FakePlayersConfig.PHANTOM_PVP_GANK_COOLDOWN_MINUTES) * 60_000L); // decided either way: a long wait
		if (!PhantomPvpManager.rollGank())
		{
			return;
		}
		_mgr._gankTargetCooldownUntil.put(target.getObjectId(), now + (Math.max(1, FakePlayersConfig.PHANTOM_PVP_GANK_TARGET_COOLDOWN_MINUTES) * 60_000L));
		_mgr._pvpVictimCooldownUntil.put(target.getObjectId(), now + (FakePlayersConfig.PHANTOM_PVP_ENGAGE_COOLDOWN_SECONDS * 1000L)); // no dogpile
		beginPvp(phantom, data, target, now);
	}

	/** @return the nearest white player or idle phantom a ganker may start on, or {@code null} */
	private Player gankTarget(Player phantom, long now)
	{
		Player best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Player p : World.getInstance().getVisibleObjectsInRange(phantom, Player.class, PVP_DANGER_RANGE))
		{
			if (!validPvpOpponent(phantom, p) || p.isDead() || p.isGM() || p.isNewbie() || (p.getPvpFlag() != 0) || (p.getKarma() > 0) || p.isInDuel() || p.isInOlympiadMode() || (p.getInstanceId() != 0) || p.isInsideZone(ZoneId.PEACE) || p.isInsideZone(ZoneId.NO_PVP) || sameClanOrAlly(phantom, p))
			{
				continue; // flagged and red targets are Phase 2's; never a newbie, a duel, an event or a clanmate
			}
			if (!PhantomPvpManager.gankLevelOk(phantom.getLevel(), p.getLevel(), FakePlayersConfig.PHANTOM_PVP_GANK_MIN_TARGET_LEVEL, FakePlayersConfig.PHANTOM_PVP_MAX_LEVEL_GAP_ABOVE_PLAYER, FakePlayersConfig.PHANTOM_PVP_GANK_MAX_LEVELS_BELOW_TARGET))
			{
				continue;
			}
			final PhantomData other = _mgr._phantoms.get(p.getObjectId());
			if ((other != null) && ((other.pvpTargetOid != 0) || other.recruited || other.role.isBuddy() || (other.friendOwnerId != 0) || other.autopilot || other.olympian || other.encounterActor || other.teamFighter || other.arenaDuelist || p.isInParty()))
			{
				continue; // a phantom target must be idle and on its own: no chain into a running fight, never a player's ally
			}
			if ((_mgr.livingBotIdOf(p) > 0) && !LivingPopulationManager.getInstance().pvpFree(_mgr.livingBotIdOf(p)))
			{
				continue; // a living bot the living rules keep out of fights right now
			}
			if (cooling(_mgr._gankTargetCooldownUntil, p.getObjectId(), now) || cooling(_mgr._pvpVictimCooldownUntil, p.getObjectId(), now))
			{
				continue;
			}
			final double distance = phantom.calculateDistance2D(p);
			if (distance < bestDistance)
			{
				bestDistance = distance;
				best = p;
			}
		}
		return best;
	}

	/** @return whether the target is still inside a cooldown in that map (a stale entry is pruned) */
	private static boolean cooling(Map<Integer, Long> cooldowns, int objectId, long now)
	{
		final Long until = cooldowns.get(objectId);
		if (until == null)
		{
			return false;
		}
		if (now < until)
		{
			return true;
		}
		cooldowns.remove(objectId, until);
		return false;
	}

	/**
	 * Zariche and Akamanah draw every field hunter above level 20: a bearer in sight is attacked whatever the reaction roll, cooldown
	 * or level gap (it is fair game for all), and a dropped one within reach is walked to and taken up. A bot already
	 * holding one leaves both alone. A bot of level 20 or below never goes for the bearer: the stock rule (PlayableAI) refuses its every
	 * swing, so it stood still beside the bearer (FPC-829).
	 * @return {@code true} when it is busy with a cursed weapon this tick
	 */
	private boolean seekCursed(Player phantom, PhantomData data, long now)
	{
		if (phantom.isCursedWeaponEquipped())
		{
			return huntAsBearer(phantom, data, now);
		}
		for (Player p : World.getInstance().getVisibleObjectsInRange(phantom, Player.class, PVP_DANGER_RANGE))
		{
			if (p.isCursedWeaponEquipped() && (phantom.getLevel() > 20) && !p.isDead() && validPvpOpponent(phantom, p) && !p.isInsideZone(ZoneId.PEACE) && p.isAutoAttackable(phantom))
			{
				beginPvp(phantom, data, p, now);
				return true;
			}
		}
		for (CursedWeapon cw : CursedWeaponsManager.getInstance().getCursedWeapons())
		{
			final Item item = cw.isDropped() ? cw.getItem() : null;
			if ((item == null) || !item.isSpawned() || (phantom.calculateDistance2D(item) > CURSED_SEEK_RANGE) || !item.getDropProtection().tryPickUp(phantom))
			{
				continue;
			}
			if (phantom.calculateDistance2D(item) > LOOT_PICKUP_RANGE)
			{
				if (!phantom.isMoving())
				{
					phantom.setRunning();
					phantom.getAI().setIntention(Intention.MOVE_TO, item);
				}
			}
			else
			{
				phantom.doPickupItem(item);
			}
			return true;
		}
		return false;
	}

	/**
	 * A bot that bears Zariche or Akamanah hunts players and bots as a cursed weapon's bearer does (Nick, 2026-11-12): the nearest one in
	 * {@link PhantomManager#CURSED_SEEK_RANGE} outside a peace or no-PvP zone is attacked, whatever the reaction roll or cooldown. The stock rules stay: no
	 * target of level 20 or below (PlayableAI), none under newbie protection 10 or more levels below it, no clan or alliance mate, nobody hidden, watching, in a duel or an event, and a
	 * phantom only when PhantomPvpBetweenPhantoms allows it. Its trips to town are cut to what it needs (ColdLife.bearsCursed).
	 * @return {@code true} when it went after someone this tick
	 */
	private boolean huntAsBearer(Player phantom, PhantomData data, long now)
	{
		if (phantom.isInsideZone(ZoneId.PEACE) || phantom.isInsideZone(ZoneId.NO_PVP))
		{
			return false;
		}
		Player best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Player p : World.getInstance().getVisibleObjectsInRange(phantom, Player.class, CURSED_SEEK_RANGE))
		{
			if (!bearerMayAttack(phantom, p) || !validPvpOpponent(phantom, p))
			{
				continue;
			}
			final double distance = phantom.calculateDistance3D(p);
			if (distance < bestDistance)
			{
				best = p;
				bestDistance = distance;
			}
		}
		if (best == null)
		{
			return false;
		}
		beginPvp(phantom, data, best, now);
		return data.pvpTargetOid != 0;
	}

	/**
	 * @param bearer a bot holding a cursed weapon
	 * @param target someone near it
	 * @return whether the bearer may go after the target (the stock attack rules for a cursed weapon's bearer, and no friend of its own)
	 */
	static boolean bearerMayAttack(Player bearer, Player target)
	{
		return (target != null) && (target != bearer) && !target.isDead() && !target.isInvisible() && !target.inObserverMode() && !target.isInOlympiadMode() && !target.isInDuel() && !target.isOnEvent() //
			&& (target.getLevel() > 20) && !(target.isProtectionBlessingAffected() && ((bearer.getLevel() - target.getLevel()) >= 10)) //
			&& !target.isInsideZone(ZoneId.PEACE) && !target.isInsideZone(ZoneId.NO_PVP) && !sameClanOrAlly(bearer, target) //
			&& ((bearer.getParty() == null) || (target.getParty() != bearer.getParty()));
	}

	/**
	 * @param phantom the aggressor considering a reaction
	 * @param now the current time
	 * @return the nearest eligible flagged/red target, or {@code null}. A candidate is a living {@link Player} (real
	 *         player or another phantom) that is flagged (purple) or carries karma (red), out of a peace / no-PvP
	 *         zone, not a clan or ally member, not newbie-protected, inside the initiate level band, not on the
	 *         per-target dogpile cooldown, and legally attackable by the phantom.
	 */
	private Player flaggedReactTarget(Player phantom, boolean aggressor, long now)
	{
		Player best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Player p : World.getInstance().getVisibleObjectsInRange(phantom, Player.class, PVP_DANGER_RANGE))
		{
			if (!validPvpOpponent(phantom, p) || p.isDead() || p.isInsideZone(ZoneId.PEACE) || p.isInsideZone(ZoneId.NO_PVP))
			{
				continue; // includes the phantom-versus-phantom gate: skip a phantom target when that is disabled
			}
			final boolean red = p.getKarma() > 0;
			if (((p.getPvpFlag() == 0) && !red) || !PhantomPvpManager.mayReactToTarget(aggressor, FakePlayersConfig.PHANTOM_PVP_RED_REACT_ALL, red))
			{
				continue; // only flagged or red targets, and only red for non-aggressors
			}
			if (sameClanOrAlly(phantom, p) || p.isNewbie() || !p.isAutoAttackable(phantom))
			{
				continue; // never a clanmate/allymate, a newbie, or anyone the phantom may not legally strike
			}
			if (!PhantomPvpManager.mayInitiateByLevel(phantom.getLevel(), p.getLevel(), FakePlayersConfig.PHANTOM_PVP_MAX_LEVEL_GAP_ABOVE_PLAYER))
			{
				continue;
			}
			final Long until = _mgr._pvpVictimCooldownUntil.get(p.getObjectId());
			if (until != null)
			{
				if (now < until)
				{
					continue; // another phantom recently engaged this target; leave it alone
				}
				_mgr._pvpVictimCooldownUntil.remove(p.getObjectId(), until); // stale entry; prune it
			}
			final double distance = phantom.calculateDistance2D(p);
			if ((best == null) || PhantomPvpManager.preferReactTarget(red, distance, best.getKarma() > 0, bestDistance))
			{
				bestDistance = distance;
				best = p;
			}
		}
		return best;
	}

	/**
	 * Central participant check for every PvP path: whether {@code phantom} may take {@code target} as an opponent.
	 * Rejects a null or self target and, when phantom-versus-phantom is disabled, any phantom target, so the
	 * {@code PhantomPvpBetweenPhantoms} toggle actually governs phantom-on-phantom combat across self-defense,
	 * reaction, and party/clan defense alike. Zone, legality, and side checks stay with each caller; this is only the
	 * opponent-kind gate.
	 * @param phantom the phantom choosing an opponent
	 * @param target the candidate opponent
	 * @return {@code true} if this opponent is a permitted kind
	 */
	public boolean validPvpOpponent(Player phantom, Player target)
	{
		if ((target == null) || (target == phantom) || target.isBotIgnored()) // a module's test dummy is nobody's opponent
		{
			return false;
		}
		return PhantomPvpManager.opponentKindAllowed(_mgr.isPhantom(target), PhantomPvpManager.betweenPhantomsEnabled());
	}

	/** @return {@code true} if the two players share a clan or an alliance (a phantom never initiates on its own side). */
	public static boolean sameClanOrAlly(Player phantom, Player other)
	{
		final Clan clan = phantom.getClan();
		if ((clan != null) && (other.getClan() == clan))
		{
			return true;
		}
		final int allyId = phantom.getAllyId();
		return (allyId != 0) && (allyId == other.getAllyId());
	}

	/**
	 * Watches a real-player owner for the party-defense system, so a phantom can tell when its owner is attacked. A
	 * Player never populates its own attack-by list, so this uses the stock damage event, mirroring the per-phantom
	 * listener. Idempotent and gated on party defense being enabled; the listener is detached on the owner's logout.
	 * @param owner the real player to watch
	 */
	public void watchOwnerForPvp(Player owner)
	{
		if (!PhantomPvpManager.partyDefenseEnabled() || (owner == null) || _mgr.isPhantom(owner))
		{
			return;
		}
		final int ownerOid = owner.getObjectId();
		_mgr._pvpWatchedOwners.computeIfAbsent(ownerOid, k ->
		{
			final ConsumerEventListener listener = new ConsumerEventListener(owner, EventType.ON_CREATURE_DAMAGE_RECEIVED, (OnCreatureDamageReceived event) -> recordPvpHit(ownerOid, event), _mgr);
			owner.addListener(listener);
			return listener;
		});
	}

	/** Detaches a watched owner's defense listener and forgets its attacker record (called on logout). */
	void unwatchOwnerForPvp(int ownerObjectId)
	{
		final AbstractEventListener listener = _mgr._pvpWatchedOwners.remove(ownerObjectId);
		if (listener != null)
		{
			final WorldObject object = World.getInstance().findObject(ownerObjectId);
			if (object instanceof Player)
			{
				((Player) object).removeListener(listener);
			}
		}
		_mgr._recentPvpVictims.remove(ownerObjectId);
	}

	/**
	 * @param victim a watched player: a phantom (its own listener) or a watched owner
	 * @param now the current time
	 * @return the objectId of the Player that recently hit {@code victim} (within {@link PhantomManager#PVP_ATTACKER_MEMORY_MS}), or 0.
	 *         A stale entry is pruned as it is read, so the record map never accumulates dead victims.
	 */
	public int recentPvpAttackerOid(Player victim, long now)
	{
		if (victim == null)
		{
			return 0;
		}
		final int victimOid = victim.getObjectId();
		final long[] record = _mgr._recentPvpVictims.get(victimOid);
		if (record == null)
		{
			return 0;
		}
		if ((record[0] != 0) && ((now - record[1]) <= PVP_ATTACKER_MEMORY_MS))
		{
			return (int) record[0];
		}
		_mgr._recentPvpVictims.remove(victimOid, record); // stale; prune it
		return 0;
	}

	/** @return a snapshot of the objectIds of players hit recently enough to still be defended (for the clan-defense scan). */
	public Set<Integer> recentlyAttackedVictimOids()
	{
		return new HashSet<>(_mgr._recentPvpVictims.keySet());
	}

	/** @return {@code true} if this phantom is currently in a PvP engagement (so PhantomPartyManager should defer to it). */
	public boolean isPvpEngaged(Player phantom)
	{
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		return (data != null) && (data.pvpTargetOid != 0);
	}

	/**
	 * Peels a recruited member or buddy onto an attacker for party/clan defense. This only ARMS the engagement (records
	 * the target on the member's state bag); the actual driving happens on the next pvpCombat tick via continuePvp, so
	 * all of a phantom's AI manipulation stays on the one PvP thread rather than the party tick that called this. No-op
	 * if the phantom is not tracked, already engaged, dead, or the attacker is gone / in a peace zone / not attackable.
	 * @param memberPhantom the defending phantom
	 * @param attacker the hostile to engage
	 */
	public void startPvpDefense(Player memberPhantom, Player attacker)
	{
		if ((memberPhantom == null) || (attacker == null))
		{
			return;
		}
		final PhantomData data = _mgr._phantoms.get(memberPhantom.getObjectId());
		if ((data == null) || (data.pvpTargetOid != 0) || memberPhantom.isDead() || memberPhantom.isInsideZone(ZoneId.PEACE))
		{
			return;
		}
		if (!validPvpOpponent(memberPhantom, attacker) || attacker.isDead() || attacker.isInsideZone(ZoneId.PEACE) || !attacker.isAutoAttackable(memberPhantom))
		{
			return; // includes the phantom-versus-phantom gate for a phantom attacker when that is disabled
		}
		// Arm only. Setting pvpTargetOid makes the next pvpCombat tick drive it (continuePvp -> drivePvp) and makes
		// PhantomPartyManager defer to it (isPvpEngaged), so the party thread never drives this phantom's AI directly.
		// The claim is atomic (FPC-114): this runs on the party thread, so a duel answer or the PvP tick may race it.
		claimEngagement(data, attacker.getObjectId(), System.currentTimeMillis() + PVP_ENGAGE_MAX_MS, DUEL_NONE);
	}

	/**
	 * Atomically claims an idle phantom for a PvP engagement or a duel (FPC-114). Every path that starts one goes
	 * through here, and {@link #endPvp} releases under the same lock, so two threads (the PvP tick, the duel answer
	 * task, the party tick) can never both claim the same phantom. Sets pvpTargetOid last, so a phantom only reads as
	 * engaged once the rest of its engagement state is in place.
	 * @param data the phantom's state bag
	 * @param opponentOid the opponent's objectId
	 * @param until the engagement's (or duel step's) deadline
	 * @param duelPhase {@link PhantomManager#DUEL_NONE} for an ordinary PvP engagement, otherwise the duel step it starts in
	 * @return {@code true} if claimed; {@code false} if the phantom was already engaged
	 */
	static boolean claimEngagement(PhantomData data, int opponentOid, long until, int duelPhase)
	{
		synchronized (data)
		{
			if (data.pvpTargetOid != 0)
			{
				return false;
			}
			data.duelPhase = duelPhase;
			data.duelAnsweredAt = 0;
			data.duelOutcome = DUEL_OUTCOME_NONE;
			data.pvpFleeing = false;
			data.nextPvpDecisionAt = 0;
			data.pvpUntil = until;
			data.freshEngagement = true;
			data.pvpTargetOid = opponentOid;
			return true;
		}
	}

	/**
	 * @return nearby actual allies minus nearby actual hostiles, a numbers input for stand-or-flee. Counts real sides
	 *         only: an ally is a party/clan/ally member, a hostile is a genuinely flagged or red player the phantom may
	 *         strike. A neutral white bystander is neither, so uninvolved players never inflate the phantom's courage.
	 */
	private int pvpAllyAdvantage(Player phantom)
	{
		int allies = 0;
		int enemies = 0;
		final boolean inParty = phantom.isInParty();
		for (Player p : World.getInstance().getVisibleObjectsInRange(phantom, Player.class, PVP_DANGER_RANGE))
		{
			if ((p == phantom) || p.isDead() || p.isBotIgnored())
			{
				continue;
			}
			if (sameClanOrAlly(phantom, p) || (inParty && (p.getParty() == phantom.getParty())))
			{
				allies++; // a real ally: same clan, alliance, or party
			}
			else if (p.isAutoAttackable(phantom) && ((p.getPvpFlag() != 0) || (p.getKarma() > 0)))
			{
				enemies++; // a genuine hostile: flagged/red and legally strikeable (not a neutral bystander)
			}
			// else: a neutral, uninvolved player - counts as neither side
		}
		return allies - enemies;
	}

	/**
	 * Field-hunter clan/alliance defense: the nearest hostile that is attacking a clanmate or allymate of
	 * {@code defender} within the defend radius, that the defender may legally strike and that is not on the
	 * defender's own side, or {@code null}. Iterates only players hit recently (no world scan), so it is cheap when no
	 * PvP is happening. Recruited members and buddies get clan defense through {@link PhantomPartyManager} instead.
	 * @param defender the field-hunter phantom considering a defense
	 * @param now the current time
	 * @return the attacker to engage, or {@code null}
	 */
	private Player clanDefendTarget(Player defender, long now)
	{
		Player best = null;
		double bestDistance = Double.MAX_VALUE;
		for (int victimOid : _mgr._recentPvpVictims.keySet())
		{
			final WorldObject victimObject = World.getInstance().findObject(victimOid);
			if (!(victimObject instanceof Player))
			{
				continue;
			}
			final Player victim = (Player) victimObject;
			// A clanmate/allymate being hit, near enough to reach, and not the defender itself.
			if ((victim == defender) || victim.isDead() || !sameClanOrAlly(defender, victim) || !withinDefendRange(defender, victim, now))
			{
				continue;
			}
			final int attackerOid = recentPvpAttackerOid(victim, now);
			if (attackerOid == 0)
			{
				continue;
			}
			final WorldObject attackerObject = World.getInstance().findObject(attackerOid);
			if (!(attackerObject instanceof Player))
			{
				continue;
			}
			final Player attacker = (Player) attackerObject;
			if ((attacker == defender) || attacker.isDead() || attacker.isInsideZone(ZoneId.PEACE))
			{
				continue;
			}
			// Never our own side, must be a permitted opponent kind (phantom-vs-phantom gate), and legal to strike.
			if (sameClanOrAlly(defender, attacker) || !validPvpOpponent(defender, attacker) || !attacker.isAutoAttackable(defender))
			{
				continue;
			}
			final double distance = defender.calculateDistance2D(attacker);
			if (distance < bestDistance)
			{
				bestDistance = distance;
				best = attacker;
			}
		}
		return best;
	}

	/** Begins a PvP engagement: records the opponent, detaches the phantom from the hunt, and drives the first decision. */
	void beginPvp(Player phantom, PhantomData data, Player attacker, long now)
	{
		// Claim atomically (FPC-114); nextPvpDecisionAt starts at 0 so stand-or-flee is decided now.
		if (!claimEngagement(data, attacker.getObjectId(), now + PVP_ENGAGE_MAX_MS, DUEL_NONE))
		{
			return; // a duel answer or party defense claimed this phantom first
		}
		detachFromHunt(phantom, data);
		// The playstyle skills stay PARKED in the engine: drivePvp drives them through tryHunterPlaystyle against the
		// Player target (the engine is now Creature-typed), so every class uses its tuned rotation in PvP, not just a
		// round-robin AutoUse dump, and a mage kites and nukes instead of meleeing. A no-playstyle phantom has nothing
		// parked, so its AutoUse keeps casting as before.
		drivePvp(phantom, data, attacker, now);
	}

	private record WarAsk(boolean playersAllowed, long expiresAt, java.util.function.Consumer<Player> fights)
	{
	}

	private static final long WAR_ASK_MS = 10_000L; // an ask not served in this long is dropped (the bot was busy)

	private final Map<Integer, WarAsk> _pendingWarFights = new java.util.concurrent.ConcurrentHashMap<>(); // phantom oid -> its ask

	/**
	 * Asks for a clan war fight on the next phantom tick (pvpCombat), so it starts on the thread that drives PvP. A second ask before then replaces the first;
	 * an ask not served within {@link #WAR_ASK_MS} is dropped.
	 * @param phantom the live bot of a clan at war
	 * @param playersAllowed whether a real player of the enemy clan is a target too (BotWarFightPlayers)
	 * @param fights told which enemy it fights, if it found one
	 */
	void requestLivingWarFight(Player phantom, boolean playersAllowed, java.util.function.Consumer<Player> fights)
	{
		final long now = System.currentTimeMillis();
		_pendingWarFights.values().removeIf(ask -> ask.expiresAt() < now);
		_pendingWarFights.put(phantom.getObjectId(), new WarAsk(playersAllowed, now + WAR_ASK_MS, fights));
	}

	/** @return whether both clans have declared war on each other (the server's own mutual war, which ignores academy members) */
	static boolean mutualWar(Player a, Player b)
	{
		final Clan ca = a.getClan();
		final Clan cb = b.getClan();
		return (ca != null) && (cb != null) && (ca != cb) && (a.getPledgeType() != Clan.SUBUNIT_ACADEMY) && (b.getPledgeType() != Clan.SUBUNIT_ACADEMY) && ca.isAtWarWith(cb.getId()) && cb.isAtWarWith(ca.getId());
	}

	/** @return whether a fighter or target may not be in a war fight right now */
	static boolean warBusy(Player p)
	{
		return p.isDead() || p.isGM() || p.isInDuel() || p.isInOlympiadMode() || p.isOnEvent() || p.isInSiege() || (p.getInstanceId() != 0) || p.isInsideZone(ZoneId.PEACE) || p.isInsideZone(ZoneId.NO_PVP);
	}

	private void servePendingWarFight(Player phantom, PhantomData data)
	{
		final WarAsk ask = _pendingWarFights.remove(phantom.getObjectId());
		if ((ask == null) || (ask.expiresAt() < System.currentTimeMillis()) || data.autopilot || data.dormant || data.dispersing || (phantom.getClan() == null) || data.recruited || data.role.isBuddy() || data.encounterActor || data.teamFighter || data.arenaDuelist || data.resting || phantom.isInParty() || warBusy(phantom))
		{
			return;
		}
		Player best = null;
		for (Player p : World.getInstance().getVisibleObjectsInRange(phantom, Player.class, PVP_DANGER_RANGE))
		{
			final PhantomData other = _mgr._phantoms.get(p.getObjectId());
			if (warBusy(p) || p.isInParty() || ((other != null) && (other.dormant || other.dispersing)) || !validPvpOpponent(phantom, p) || !ClanWarFights.mayStart(mutualWar(phantom, p), phantom.getLevel(), p.getLevel(), (other != null) && (other.livingBotId > 0), ask.playersAllowed()))
			{
				continue;
			}
			if ((best == null) || (phantom.calculateDistance2D(p) < phantom.calculateDistance2D(best)))
			{
				best = p;
			}
		}
		if (best == null)
		{
			return;
		}
		beginPvp(phantom, data, best, System.currentTimeMillis());
		if (data.pvpTargetOid == best.getObjectId())
		{
			data.warClanId = phantom.getClanId();
			data.warEnemyClanId = best.getClanId();
			ask.fights().accept(best);
		}
	}

	/** @return whether a war fight no longer has its war: not mutual any more or a side left its clan, and the target is not flagged (a flagged target is fought as any PvP) */
	private static boolean warOver(Player phantom, PhantomData data, Player target)
	{
		return (data.warClanId != 0) && (target != null) && (target.getPvpFlag() == 0) && (!mutualWar(phantom, target) || (phantom.getClanId() != data.warClanId) || (target.getClanId() != data.warEnemyClanId));
	}

	/**
	 * A PK-prone live bot picks a weaker lone white target in sight and attacks it. Nothing here gives karma: the attack flags the bot and a kill of an
	 * unflagged player is a PK by the server's own rules (Player.onKillUpdatePvPKarma), karma, red name and drops included. The target fights back through the
	 * usual self-defense. Needs PvP on (FakePlayers.ini PhantomPvpEnabled) and, for a bot target, PhantomPvpBetweenPhantoms.
	 * @param phantom the live bot
	 * @param againstPlayers whether a real player is a target too (module.ini BotPkPlayers)
	 * @return the target it attacks, or null when it is busy or has none
	 */
	private final Map<Integer, Object[]> _pendingStrikes = new java.util.concurrent.ConcurrentHashMap<>(); // phantom oid -> {againstPlayers, Consumer<Player> told who it attacked}

	/**
	 * Asks for a {@link #livingStrike} on the next phantom tick (pvpCombat), so the fight starts on the thread that drives PvP. A second ask before then replaces the first.
	 * shortcut: an ask waits until the bot is next idle in pvpCombat (long if it goes to town) and a despawned bot's ask is never removed (one small entry); upgrade by stamping and expiring asks
	 * @param phantom the live bot
	 * @param againstPlayers whether a real player is a target too
	 * @param attacked told which target it attacked, if it found one
	 */
	void requestLivingStrike(Player phantom, boolean againstPlayers, java.util.function.Consumer<Player> attacked)
	{
		_pendingStrikes.put(phantom.getObjectId(), new Object[]
		{
			againstPlayers,
			attacked
		});
	}

	@SuppressWarnings("unchecked")
	private void servePendingStrike(Player phantom, PhantomData data)
	{
		final Object[] ask = _pendingStrikes.remove(phantom.getObjectId());
		if (ask == null)
		{
			return;
		}
		final Player target = livingStrike(phantom, (Boolean) ask[0]);
		if (target != null)
		{
			((java.util.function.Consumer<Player>) ask[1]).accept(target);
		}
	}

	private Player livingStrike(Player phantom, boolean againstPlayers)
	{
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		if ((data == null) || !PhantomPvpManager.pvpEnabled() || phantom.isDead() || data.recruited || data.role.isBuddy() || data.olympian || data.encounterActor || data.teamFighter || data.arenaDuelist || data.dormant || data.dispersing || data.resting || (data.pvpTargetOid != 0) || phantom.isInParty() || phantom.isInDuel() || (phantom.getInstanceId() != 0) || phantom.isInsideZone(ZoneId.PEACE) || phantom.isInsideZone(ZoneId.NO_PVP))
		{
			return null;
		}
		Player best = null;
		for (Player p : World.getInstance().getVisibleObjectsInRange(phantom, Player.class, PVP_DANGER_RANGE))
		{
			// Only a living-population bot counts as a bot: isPhantom is also true for a real player's own character on autopilot.
			if (!ColdKarma.mayTarget(_mgr.isLivingPopulation(p), againstPlayers) || ((_mgr.livingBotIdOf(p) > 0) && !LivingPopulationManager.getInstance().pvpFree(_mgr.livingBotIdOf(p))) || p.isDead() || p.isGM() || (p.getPvpFlag() != 0) || p.isInDuel() || p.isInOlympiadMode() || (p.getInstanceId() != 0) || p.isInsideZone(ZoneId.PEACE) || p.isInsideZone(ZoneId.NO_PVP) || !validPvpOpponent(phantom, p))
			{
				continue;
			}
			if (!ColdKarma.mayStrike(phantom.getLevel(), p.getLevel(), p.getKarma(), p.isInParty(), sameClanOrAlly(phantom, p)))
			{
				continue;
			}
			if ((best == null) || (phantom.calculateDistance2D(p) < phantom.calculateDistance2D(best)))
			{
				best = p;
			}
		}
		if (best == null)
		{
			return null;
		}
		beginPvp(phantom, data, best, System.currentTimeMillis());
		return (data.pvpTargetOid == best.getObjectId()) ? best : null;
	}


	/**
	 * @param defender a phantom that may come to help
	 * @param victim the one being attacked
	 * @param now the current time
	 * @return whether the defender is close enough to help: within the defend radius, or, for a victim whose call for help is still heard, within the
	 *         call's reach (same height band)
	 */
	public boolean withinDefendRange(Player defender, Player victim, long now)
	{
		final double distance = defender.calculateDistance2D(victim);
		if (distance <= FakePlayersConfig.PHANTOM_PVP_DEFEND_RADIUS)
		{
			return true;
		}
		final HelpCall call = _helpCalls.get(victim.getObjectId());
		if ((call == null) || (now >= call.until()) || !Revenge.inHelpRange(distance, defender.getZ() - victim.getZ(), Revenge.settings().helpRadius()))
		{
			return false;
		}
		synchronized (call.joined())
		{
			return call.joined().contains(defender.getObjectId()) || ((call.joined().size() < Revenge.settings().helpers()) && call.joined().add(defender.getObjectId()));
		}
	}

	/**
	 * A living bot in a fight it is losing shouts in its party chat (or its clan chat) with a short line, and for a while its clanmates and party
	 * members come from further away (through the clanmate and party defense that already exist). Once a minute at most.
	 */
	void maybeCallForHelp(Player phantom, PhantomData data, Player attacker, long now)
	{
		final Revenge.Settings settings = Revenge.settings();
		if ((data.livingBotId <= 0) || (attacker == null) || !settings.callForHelp() || attacker.isDead() //
			|| !Revenge.shouldCallForHelp(settings, Revenge.fightChance(phantom.getLevel(), attacker.getLevel(), (int) phantom.getCurrentHpPercent()), data.lastHelpCallAt, now))
		{
			return;
		}
		data.lastHelpCallAt = now;
		// A real player is called on only when they started it: not one the bot went after, and not one hitting a bot that was already flagged or a player killer.
		if (isRealPlayer(attacker) && (LivingPopulationManager.getInstance().botStartedIt(data.livingBotId, attacker) || (phantom.getPvpFlag() != 0) || (phantom.getKarma() > 0)))
		{
			return;
		}
		if (LivingPopulationManager.getInstance().callForHelp(data.livingBotId, phantom, attacker.getName()))
		{
			_helpCalls.values().removeIf(call -> now >= call.until()); // old calls go here, so the map never outgrows the calls still heard
			_helpCalls.put(phantom.getObjectId(), new HelpCall(now + Revenge.HELP_HEARD_MS, new HashSet<>()));
		}
	}

	/** A living bot starts a fight with a real player: the player hitting back is not the aggressor. */
	void stampBotAttack(PhantomData data, Player target)
	{
		if ((data.livingBotId > 0) && isRealPlayer(target))
		{
			LivingPopulationManager.getInstance().botAttacked(data.livingBotId, target);
		}
	}

	/**
	 * @return the killer this living bot holds a grudge against, when it is in sight, may legally be attacked, has nobody of its side with it, and
	 *         the bot has a fair chance against it; otherwise {@code null}. A real player matches only a remembered entry for that player (kept
	 *         only when the player started the fight), a bot only an entry for that bot.
	 */
	Player revengeTarget(Player phantom, PhantomData data, long now)
	{
		final Revenge.Settings settings = Revenge.settings();
		if (!settings.revenge() || (data.livingBotId <= 0) || !PhantomPvpManager.pvpEnabled() || (now < data.nextRevengeAt) || !LivingPopulationManager.getInstance().pvpFree(data.livingBotId))
		{
			return null;
		}
		data.nextRevengeAt = now + REVENGE_SCAN_MS;
		final List<Revenge.Entry> entries = LivingPopulationManager.getInstance().revengeEntries(data.livingBotId);
		final long camped = settings.corpseCamping() ? LivingPopulationManager.getInstance().campVictim(data.livingBotId) : 0L;
		if (entries.isEmpty() && (camped == 0L))
		{
			return null;
		}
		final Collection<Player> near = World.getInstance().getVisibleObjectsInRange(phantom, Player.class, PVP_DANGER_RANGE);
		final int hp = (int) phantom.getCurrentHpPercent();
		Player best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Player p : near)
		{
			if (p.isDead() || p.isInsideZone(ZoneId.PEACE) || sameClanOrAlly(phantom, p) || !validPvpOpponent(phantom, p))
			{
				continue;
			}
			final long botId = _mgr.livingBotIdOf(p);
			final boolean human = isRealPlayer(p);
			if (!human && (botId <= 0))
			{
				continue; // a field phantom is neither a real player nor a living bot: no score to settle
			}
			if (!human && !LivingPopulationManager.getInstance().pvpFree(botId))
			{
				continue; // the referee holds it: it fought or was penalised this pass
			}
			final long id = human ? p.getObjectId() : botId;
			Revenge.Entry entry = null;
			for (Revenge.Entry e : entries)
			{
				if ((e.human() == human) && (e.id() == id))
				{
					entry = e;
					break;
				}
			}
			// A camper (bots only, for minutes) also takes on the bot it waits for when it shows up, if that bot is legal to attack; shortcut: it never starts a fight with an unflagged bot.
			final boolean campTarget = !human && (botId == camped) && p.isAutoAttackable(phantom) && (Revenge.fightChance(phantom.getLevel(), p.getLevel(), hp) >= 0.5);
			if ((entry == null) && !campTarget)
			{
				continue;
			}
			int others = 0; // its side in sight: clanmates, allies, party
			for (Player o : near)
			{
				if ((o != p) && !o.isDead() && (sameClanOrAlly(p, o) || ((p.getParty() != null) && (p.getParty() == o.getParty()))))
				{
					others++;
				}
			}
			final double distance = phantom.calculateDistance2D(p);
			if ((distance < bestDistance) && (others == 0) && (campTarget || Revenge.mayAttack(settings, entry.human(), human, entry.lastAt(), now, p.isAutoAttackable(phantom), others, phantom.getLevel(), p.getLevel(), hp)))
			{
				bestDistance = distance;
				best = p;
			}
		}
		if ((best != null) && !LivingPopulationManager.getInstance().pvpTryMark(data.livingBotId, _mgr.livingBotIdOf(best)))
		{
			return null; // another feature took one of them since the scan
		}
		if (best != null)
		{
			LivingPopulationManager.getInstance().noteDecision(data.livingBotId, "Went after " + best.getName() + (((camped != 0L) && (_mgr.livingBotIdOf(best) == camped)) ? ", the bot it waits for" : ", who killed it: revenge"));
		}
		return best;
	}

	/** @return whether a live town guard stands within the setting's range of the character */
	static boolean guardNear(Player phantom)
	{
		for (Guard guard : World.getInstance().getVisibleObjectsInRange(phantom, Guard.class, FlagTrainRules.settings().guardRange()))
		{
			if (!guard.isDead())
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * A living hunter that monsters it did not pull are going for (at least TrainMinMobs): it fights when it can win, else it runs for
	 * TrainFleeSeconds, steering away from other players so the train does not land on them, and with a Scroll of Escape in its bag it also asks
	 * the module to read it once nothing is hitting it. It remembers nobody for it: no per-bot grudge list exists to keep a name in.
	 * @return whether it is running, so the hunt leaves it alone this tick
	 */
	boolean livingTrainReaction(Player phantom, PhantomData data, long now)
	{
		final FlagTrainRules.Settings settings = FlagTrainRules.settings();
		// A run already under way (a train's, or a V2 hunter's from a losing fight) is followed to its end even with TrainReact off.
		if ((!settings.trainReact() && (data.trainFleeUntil == 0)) || data.autopilot || data.recruited || data.encounterActor || phantom.isDead() || phantom.isInsideZone(ZoneId.PEACE))
		{
			return false;
		}
		if (data.trainFleeUntil != 0)
		{
			if ((now < data.trainFleeUntil) && trainFleeStep(phantom, settings, data.v2Run))
			{
				return true;
			}
			data.trainFleeUntil = 0; // over, or a real player is in the way: back to the hunt
			data.v2Run = false;
			_mgr.enableAutoHunt(phantom, data.mage, data); // the run is over: back to hunting (it fights whatever is still on it)
			return false;
		}
		final WorldObject focus = phantom.getTarget();
		final List<Monster> foreign = new ArrayList<>();
		for (Monster monster : World.getInstance().getVisibleObjectsInRange(phantom, Monster.class, LIVING_ATTACKER_RANGE))
		{
			if (!monster.isDead() && monster.isInCombat() && (monster.getTarget() == phantom) && (monster != focus) && (monster.getObjectId() != data.claimedOid))
			{
				foreign.add(monster);
			}
		}
		if (foreign.size() < Math.max(1, settings.trainMinMobs()))
		{
			return false;
		}
		final boolean outmatched = outmatchedBy(phantom, foreign.get(0), foreign.subList(1, foreign.size()));
		final boolean scroll = phantom.getInventory().getInventoryItemCount(LIVING_ESCAPE_ID, -1) > 0;
		final FlagTrainRules.Reaction reaction = FlagTrainRules.trainReaction(foreign.size(), settings.trainMinMobs(), outmatched, scroll);
		if (reaction == FlagTrainRules.Reaction.FIGHT)
		{
			if (now >= data.trainFightNoteAt)
			{
				data.trainFightNoteAt = now + 60_000L;
				data.livingNote.set(foreign.size() + " monsters it did not pull came for it: it can win, so it fights");
			}
			return false;
		}
		// Running leads the train wherever it goes: with a real player on every side it does not run (it fights, or only reads its scroll).
		final boolean mayRun = FlagTrainRules.mayRun(trainHeading(phantom, settings.trainFleeSteer()).clearance());
		if (!mayRun && (reaction == FlagTrainRules.Reaction.FLEE))
		{
			if (now >= data.trainFightNoteAt)
			{
				data.trainFightNoteAt = now + 60_000L;
				data.livingNote.set(foreign.size() + " monsters it did not pull came for it and it would lose, but a player is in every way out: it holds and fights");
			}
			return false;
		}
		if (now >= data.trainFightNoteAt)
		{
			data.trainFightNoteAt = now + 60_000L;
			data.livingNote.set(foreign.size() + " monsters it did not pull came for it and it would lose: " + (mayRun ? "runs" : "stays put") + ((reaction == FlagTrainRules.Reaction.ESCAPE) ? ", then reads a Scroll of Escape" : ""));
		}
		if (reaction == FlagTrainRules.Reaction.ESCAPE)
		{
			data.trainEscape.set(true);
			data.trainEscapeUntil = now + 60_000L;
		}
		if (!mayRun)
		{
			return false; // the scroll, once nothing is hitting it, is all it does
		}
		data.trainFleeUntil = now + settings.trainFleeMs();
		data.v2Run = false;
		detachFromHunt(phantom, data);
		phantom.setTarget(null);
		trainFleeStep(phantom, settings, false);
		HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.RUN, "train of " + foreign.size() + " it did not pull");
		return true;
	}

	/**
	 * Hot hunting 2.0: a living hunter whose fight has turned too risky (its death chance past HotRunRisk) breaks off and runs the way a
	 * trained bot does, for TrainFleeSeconds, steering off players, and with a Scroll of Escape in its bag reads it once nothing hits it.
	 * @return whether it runs: {@code false} when a real player is in every way out, so it fights on
	 */
	boolean livingRetreat(Player phantom, PhantomData data, long now)
	{
		final FlagTrainRules.Settings settings = FlagTrainRules.settings();
		if (!FlagTrainRules.mayRun(trainHeading(phantom, settings.trainFleeSteer()).clearance()))
		{
			return false;
		}
		// FPC-714: the route out must be open and clear of the aggro of monsters not on it yet, or there is no run (it drinks or fights on).
		if (safeRunStep(phantom, trainHeading(phantom, settings.trainFleeSteer()).angle()) == null)
		{
			return false;
		}
		if (phantom.getInventory().getInventoryItemCount(LIVING_ESCAPE_ID, -1) > 0)
		{
			data.trainEscape.set(true);
			data.trainEscapeUntil = now + 60_000L;
		}
		data.trainFleeUntil = now + settings.trainFleeMs();
		data.v2Run = true;
		detachFromHunt(phantom, data);
		phantom.setTarget(null);
		trainFleeStep(phantom, settings, true);
		return true;
	}


	/** Its run step may turn this far off the straight way out, either side, in these steps. */
	private static final double[] RUN_TURNS = {0, Math.PI / 6, -Math.PI / 6, Math.PI / 3, -Math.PI / 3, Math.PI / 2, -Math.PI / 2};
	/** A run step stays this much further from a monster than its aggro range. */
	private static final int RUN_AGGRO_MARGIN = 100;

	/**
	 * A run step near the heading that geodata lets it take in a straight line, at least half a step long, clear of real players, and
	 * that passes no monster not already on it (same floor) within its aggro range (FPC-714: a bot running from two monsters could pull
	 * three more).
	 * @return the step's end, or {@code null} when every heading near it is blocked
	 */
	private Location safeRunStep(Player phantom, double heading)
	{
		final List<Monster> monsters = World.getInstance().getVisibleObjectsInRange(phantom, Monster.class, LIVING_ATTACKER_RANGE);
		final List<Player> real = new ArrayList<>();
		for (Player p : World.getInstance().getVisibleObjectsInRange(phantom, Player.class, LIVING_ATTACKER_RANGE))
		{
			if ((p != phantom) && !p.isDead() && isRealPlayer(p))
			{
				real.add(p);
			}
		}
		for (double turn : RUN_TURNS)
		{
			final double angle = heading + turn;
			final Location end = GeoEngine.getInstance().getValidLocation(phantom, new Location(phantom.getX() + (int) (Math.cos(angle) * PVP_FLEE_STEP), phantom.getY() + (int) (Math.sin(angle) * PVP_FLEE_STEP), phantom.getZ()));
			if ((Math.hypot(end.getX() - phantom.getX(), end.getY() - phantom.getY()) < (PVP_FLEE_STEP / 2)) || !GeoEngine.getInstance().canMoveToTarget(phantom.getX(), phantom.getY(), phantom.getZ(), end.getX(), end.getY(), end.getZ(), phantom.getInstanceId()))
			{
				continue;
			}
			double clear = Double.MAX_VALUE;
			for (Player p : real)
			{
				clear = Math.min(clear, Math.hypot(p.getX() - end.getX(), p.getY() - end.getY()));
			}
			if (!FlagTrainRules.mayRun(clear))
			{
				continue;
			}
			boolean blocked = false;
			for (Monster monster : monsters)
			{
				if (monster.isDead() || (monster.getTarget() == phantom) || !monster.isAggressive() || (monster.getAggroRange() <= 0) || (Math.abs(monster.getZ() - phantom.getZ()) > PhantomHunterDriver.OTHER_FLOOR_Z))
				{
					continue;
				}
				final double reach = monster.getAggroRange() + RUN_AGGRO_MARGIN;
				final double from = Math.hypot(monster.getX() - phantom.getX(), monster.getY() - phantom.getY());
				// Already inside its reach, only a step that ends nearer to it is refused (FPC-716: every way out was refused, also straight away).
				if ((from < reach) ? (Math.hypot(monster.getX() - end.getX(), monster.getY() - end.getY()) < from) : (HotFightRules.segmentDistance(phantom.getX(), phantom.getY(), end.getX(), end.getY(), monster.getX(), monster.getY()) < reach))
				{
					blocked = true;
					break;
				}
			}
			if (!blocked)
			{
				return end;
			}
		}
		return null;
	}

	/** How much further than its aggro range an aggressive monster must be from where a living bot sits (FPC-791). */
	private static final int REST_AGGRO_MARGIN = 200;
	/** How long a living bot waits for a safe place to sit before it sits where it is anyway (FPC-791). */
	private static final long REST_AWAY_GIVE_UP_MS = 20_000L;
	/** How far it steps to find a safe place to sit. */
	private static final int[] REST_AWAY_STEPS = {400, 700, 1000};

	/**
	 * Hot hunting 2.0 (FPC-791): before a living bot sits it checks for aggressive monsters near it. Sitting inside one's aggro range (plus a
	 * margin, for its walk) only waits for the hit, so it first moves to a spot near by that is clear of them; with none in reach it stands and
	 * waits (its potions and normal regen still work) and sits where it is after {@link #REST_AWAY_GIVE_UP_MS}.
	 * @return {@code true} while it must not sit here yet (moving away or waiting)
	 */
	boolean livingRestAway(Player phantom, PhantomData data, long now)
	{
		final List<Monster> monsters = World.getInstance().getVisibleObjectsInRange(phantom, Monster.class, LIVING_ATTACKER_RANGE);
		if (!restUnsafe(phantom, phantom.getX(), phantom.getY(), monsters))
		{
			data.restAwaySince = 0;
			return false;
		}
		if ((data.restAwaySince == 0) || ((now - data.restAwaySince) > (3 * REST_AWAY_GIVE_UP_MS)))
		{
			data.restAwaySince = now; // a new wish to sit (an old wait it gave up on or outgrew does not count)
		}
		else if ((now - data.restAwaySince) >= REST_AWAY_GIVE_UP_MS)
		{
			data.restAwaySince = 0;
			return false; // nowhere safe near: it sits here rather than not at all
		}
		if (phantom.isMoving())
		{
			return true;
		}
		final Location spot = safeRestStep(phantom, monsters);
		if (spot != null)
		{
			phantom.setTarget(null);
			phantom.setRunning();
			phantom.getAI().setIntention(Intention.MOVE_TO, spot);
		}
		if (now >= data.restAwayNoteAt)
		{
			data.restAwayNoteAt = now + 30_000L;
			HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.REST_AWAY, (spot != null) ? "aggressive monster near, moves off before it sits" : "aggressive monster near and no safe place in reach, waits standing");
		}
		return true;
	}

	/** @return whether an aggressive monster not busy with someone else would reach a bot sitting at x, y (or a monster is already on it) */
	private static boolean restUnsafe(Player phantom, int x, int y, List<Monster> monsters)
	{
		for (Monster monster : monsters)
		{
			if (monster.isDead() || (Math.abs(monster.getZ() - phantom.getZ()) > PhantomHunterDriver.OTHER_FLOOR_Z))
			{
				continue;
			}
			if (monster.getTarget() == phantom)
			{
				return true;
			}
			if (!monster.isAggressive() || (monster.getAggroRange() <= 0) || PhantomHunterDriver.busyElsewhere(monster, phantom))
			{
				continue;
			}
			if (Math.hypot(monster.getX() - x, monster.getY() - y) < (monster.getAggroRange() + REST_AGGRO_MARGIN))
			{
				return true;
			}
		}
		return false;
	}

	/** @return a reachable spot near by where no aggressive monster would reach it sitting and whose walk passes none, or {@code null} */
	private Location safeRestStep(Player phantom, List<Monster> monsters)
	{
		final double away = trainHeading(phantom, false).angle(); // away from what is on it, if anything; else any way
		for (int step : REST_AWAY_STEPS)
		{
			for (int i = 0; i < 8; i++)
			{
				final double angle = away + ((i % 2) == 0 ? 1 : -1) * ((i + 1) / 2) * (Math.PI / 4);
				final Location end = GeoEngine.getInstance().getValidLocation(phantom, new Location(phantom.getX() + (int) (Math.cos(angle) * step), phantom.getY() + (int) (Math.sin(angle) * step), phantom.getZ()));
				if ((Math.hypot(end.getX() - phantom.getX(), end.getY() - phantom.getY()) < (step / 2)) || !GeoEngine.getInstance().canMoveToTarget(phantom.getX(), phantom.getY(), phantom.getZ(), end.getX(), end.getY(), end.getZ(), phantom.getInstanceId()))
				{
					continue;
				}
				if (restUnsafe(phantom, end.getX(), end.getY(), monsters))
				{
					continue;
				}
				boolean passes = false;
				for (Monster monster : monsters)
				{
					if (!monster.isDead() && monster.isAggressive() && (monster.getAggroRange() > 0) && (monster.getTarget() != phantom) && !PhantomHunterDriver.busyElsewhere(monster, phantom) && (Math.abs(monster.getZ() - phantom.getZ()) <= PhantomHunterDriver.OTHER_FLOOR_Z))
					{
						final double from = Math.hypot(monster.getX() - phantom.getX(), monster.getY() - phantom.getY());
						if ((from >= (monster.getAggroRange() + RUN_AGGRO_MARGIN)) && (HotFightRules.segmentDistance(phantom.getX(), phantom.getY(), end.getX(), end.getY(), monster.getX(), monster.getY()) < (monster.getAggroRange() + RUN_AGGRO_MARGIN)))
						{
							passes = true; // the walk there would pull one it is not inside the range of yet
							break;
						}
					}
				}
				if (!passes)
				{
					return end;
				}
			}
		}
		return null;
	}

	/** @return whether a way out is clear of real players for a run */
	boolean livingMayRun(Player phantom)
	{
		return FlagTrainRules.mayRun(trainHeading(phantom, FlagTrainRules.settings().trainFleeSteer()).clearance());
	}

	/** @return whether this player is a real person: not a phantom or living bot (the one test for "a real player" in the PvP rules) */
	public boolean isRealPlayer(Player p)
	{
		final PhantomData other = (p == null) ? null : _mgr._phantoms.get(p.getObjectId());
		return (p != null) && !p.isBotIgnored() && ((other == null) || other.autopilot);
	}

	/**
	 * The heading of the next run step: straight away from the monsters, turned off other players, scored at one step.
	 * @return the heading and its clearance to the nearest REAL player (Double.MAX_VALUE when none is near)
	 */
	private FlagTrainRules.Heading trainHeading(Player phantom, boolean steer)
	{
		double sx = 0;
		double sy = 0;
		for (Monster monster : World.getInstance().getVisibleObjectsInRange(phantom, Monster.class, LIVING_ATTACKER_RANGE))
		{
			if (!monster.isDead() && (monster.getTarget() == phantom))
			{
				sx += monster.getX() - phantom.getX();
				sy += monster.getY() - phantom.getY();
			}
		}
		final double away = Math.atan2(-sy, -sx); // straight away from the crowd
		final List<Player> others = new ArrayList<>();
		final List<Player> real = new ArrayList<>();
		for (Player p : World.getInstance().getVisibleObjectsInRange(phantom, Player.class, LIVING_ATTACKER_RANGE))
		{
			if ((p != phantom) && !p.isDead() && !p.isBotIgnored() && ((phantom.getParty() == null) || (phantom.getParty() != p.getParty())))
			{
				others.add(p);
				if (isRealPlayer(p))
				{
					real.add(p);
				}
			}
		}
		final FlagTrainRules.Heading steered = FlagTrainRules.fleeHeading(phantom.getX(), phantom.getY(), away, xs(steer ? others : real), ys(steer ? others : real), PVP_FLEE_STEP);
		if (!steer)
		{
			return steered;
		}
		// The chosen heading keeps away from everyone; whether running is safe at all is about real players only.
		final double endX = phantom.getX() + (Math.cos(steered.angle()) * PVP_FLEE_STEP);
		final double endY = phantom.getY() + (Math.sin(steered.angle()) * PVP_FLEE_STEP);
		double clear = Double.MAX_VALUE;
		for (Player p : real)
		{
			clear = Math.min(clear, Math.hypot(p.getX() - endX, p.getY() - endY));
		}
		return new FlagTrainRules.Heading(steered.angle(), clear);
	}

	private static double[] xs(List<Player> players)
	{
		final double[] result = new double[players.size()];
		for (int i = 0; i < result.length; i++)
		{
			result[i] = players.get(i).getX();
		}
		return result;
	}

	private static double[] ys(List<Player> players)
	{
		final double[] result = new double[players.size()];
		for (int i = 0; i < result.length; i++)
		{
			result[i] = players.get(i).getY();
		}
		return result;
	}

	/**
	 * One short step of the run, re-issued as each finishes (see fleeFrom).
	 * @return {@code false} when running would lead the train onto a real player: the run is off
	 */
	private boolean trainFleeStep(Player phantom, FlagTrainRules.Settings settings, boolean checkRoute)
	{
		final FlagTrainRules.Heading heading = trainHeading(phantom, settings.trainFleeSteer());
		if (!FlagTrainRules.mayRun(heading.clearance()))
		{
			return false;
		}
		if (phantom.isCastingNow() || phantom.isMoving())
		{
			return true;
		}
		if (checkRoute)
		{
			final Location step = safeRunStep(phantom, heading.angle());
			if (step == null)
			{
				return false; // no safe step left: the run ends and the fight goes on (V2 drinks or fights)
			}
			phantom.setRunning();
			phantom.getAI().setIntention(Intention.MOVE_TO, step);
			return true;
		}
		final int x = phantom.getX() + (int) (Math.cos(heading.angle()) * PVP_FLEE_STEP);
		final int y = phantom.getY() + (int) (Math.sin(heading.angle()) * PVP_FLEE_STEP);
		phantom.setRunning();
		phantom.getAI().setIntention(Intention.MOVE_TO, GeoEngine.getInstance().getValidLocation(phantom, new Location(x, y, phantom.getZ())));
		return true;
	}

	/**
	 * @param phantom a hot Living Population character
	 * @return the line for its decision log about a flag or train decision since the last call (one per call), or {@code null}
	 */
	public String takeLivingNote(Player phantom)
	{
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		return (data == null) ? null : data.livingNote.getAndSet(null);
	}

	/**
	 * @param phantom a hot Living Population character
	 * @return whether a trained bot that ran wants to go to town now (it has a scroll and nothing is hitting it); asked once, then forgotten
	 */
	public boolean takeLivingTrainEscape(Player phantom)
	{
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		if ((data == null) || !data.trainEscape.get())
		{
			return false;
		}
		if (System.currentTimeMillis() >= data.trainEscapeUntil)
		{
			data.trainEscape.set(false); // it never got clear of them in time: it fights it out
			return false;
		}
		return !isLivingUnderAttack(phantom) && data.trainEscape.getAndSet(false);
	}

	/**
	 * Detaches a field hunter from its hunt for a PvP engagement or a duel. Idempotent, so a duel phase can call it
	 * every tick. A recruited member or buddy is left alone: PhantomPartyManager defers while pvpTargetOid != 0.
	 */
	private void detachFromHunt(Player phantom, PhantomData data)
	{
		if (data.recruited || data.role.isBuddy())
		{
			return;
		}
		// Stop the native auto-play target scanner so it does not re-acquire a monster over our player target; keep
		// AutoUse running so shots, self-buffs, and (for a no-playstyle phantom) offensive skills still fire in PvP.
		if (phantom.isAutoPlaying())
		{
			AutoPlayTaskManager.getInstance().stopAutoPlay(phantom);
		}
		if (data.resting)
		{
			_mgr.endRest(phantom);
			data.resting = false;
		}
		setClaimedMob(data, 0); // release any monster it owned to the hunt pool
	}

	/** Validates the current opponent (alive, in range, out of a peace zone, engagement not expired) then drives it, or disengages. */
	void continuePvp(Player phantom, PhantomData data, long now)
	{
		if (data.duelPhase != DUEL_NONE)
		{
			continueDuel(phantom, data, now); // a formal duel has its own lifecycle, cap, and no flee
			return;
		}
		final Player target = resolvePvpTarget(data);
		// A living bot never turns flagged or a player killer from a fight with a real player or a field phantom: once the player is no longer legal to attack (the flag ran out) it stops.
		final boolean illegal = (target != null) && PhantomPvpManager.livingFightIllegal(data.livingBotId > 0, phantom.isCursedWeaponEquipped(), _mgr.livingBotIdOf(target) > 0, target.isAutoAttackable(phantom));
		final boolean gone = (target == null) || illegal || target.isDead() || target.isInsideZone(ZoneId.PEACE) || (phantom.calculateDistance2D(target) > PVP_LEASH_RANGE);
		if ((now >= data.pvpUntil) || gone || warOver(phantom, data, target))
		{
			endPvp(phantom, data, target);
			return;
		}
		drivePvp(phantom, data, target, now);
	}

	/**
	 * The per-tick stand-or-flee driver. Re-decides at most once per {@link PhantomManager#PVP_DECISION_HOLD_MS} to avoid thrashing.
	 * A fleeing phantom that still cannot open distance from its attacker (cornered) turns and fights.
	 */
	void drivePvp(Player phantom, PhantomData data, Player target, long now)
	{
		PhantomClassRecovery.cancel(phantom); // release meditation before either fighting or fleeing
		if (now >= data.nextPvpDecisionAt)
		{
			data.nextPvpDecisionAt = now + PVP_DECISION_HOLD_MS;
			final boolean cornered = data.pvpFleeing && (phantom.calculateDistance2D(target) < PVP_CORNERED_RANGE);
			// Situational sizing (FPC-081): outnumbering the enemy lets it stand longer, being outnumbered flees sooner,
			// and an out-of-mana caster flees sooner. allyAdvantage is nearby allies minus nearby hostiles.
			final int allyAdvantage = pvpAllyAdvantage(phantom);
			final boolean casterLowMp = data.mage && (phantom.getCurrentMpPercent() < PVP_CASTER_LOW_MP_PERCENT);
			final boolean flee = !data.encounterActor && !cornered && PhantomPvpManager.shouldFlee((int) phantom.getCurrentHpPercent(), FakePlayersConfig.PHANTOM_PVP_FLEE_HP_PERCENT, data.bravery, phantom.getLevel(), target.getLevel(), allyAdvantage, casterLowMp);
			data.pvpFleeing = flee;
		}
		if (data.pvpFleeing)
		{
			fleeFrom(phantom, target);
		}
		else
		{
			pvpStandCombat(phantom, data, target);
		}
	}

	/**
	 * Stand-and-fight combat for a PvP tick, using the same class-combat primitives as the PvE hunt so every class
	 * fights in PvP the way it fights monsters. A mage kites to cast range and nukes (it never melees); a fighter
	 * approaches and auto-attacks. Offensive skills come from the (now Creature-typed) playstyle engine via
	 * {@link PhantomManager#tryHunterPlaystyle}; a no-playstyle class falls back to its AutoUse casting, exactly as in PvE.
	 */
	void pvpStandCombat(Player phantom, PhantomData data, Player target)
	{
		phantom.setTarget(target);
		if (phantom.isCursedWeaponEquipped())
		{
			engageTarget(phantom, target); // the cursed weapon is its weapon: it swings it, a mage too (its spells would need a forced cast on a white target)
			return;
		}
		if (data.encounterActor && phantom.getPlayerClass().isSummoner())
		{
			commandEncounterPet(phantom, data, target); // a summoner's servitor fights beside it
		}
		else if (data.teamFighter && phantom.getPlayerClass().isSummoner())
		{
			commandTeamPet(phantom, data, target);
		}
		else if ((data.warBattleId != 0) && phantom.getPlayerClass().isSummoner())
		{
			commandPetAttack(phantom, data, target, true);
		}
		if (data.mage)
		{
			if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER)
			{
				_mgr.positionMage(phantom, target);
				_mgr.tryHunterPlaystyle(phantom, target, data);
				return;
			}
			// Caster: hold at cast range and nuke, never walk in to melee. Out of range, close the gap first.
			if (phantom.calculateDistance2D(target) > (MAGE_CAST_RANGE + MAGE_RANGE_TOLERANCE))
			{
				_mgr.positionMage(phantom, target);
				return;
			}
			_mgr.tryHunterPlaystyle(phantom, target, data); // in range: cast the tuned rotation (or AutoUse for a no-playstyle mage)
			return;
		}
		// Archer: step back from a melee opponent that has closed in, then shoot from range again (L2Solo style).
		if (kiteFrom(phantom, data, target))
		{
			return;
		}
		// Dagger: step to the opponent's back while it cannot turn on us (FPC-144); the attack resumes once there.
		if (_mgr.positionHunterRear(phantom, data, target))
		{
			return;
		}
		// A team fighter out of reach only walks in: casting a skill that needs no target in range (a taunt, an area
		// shout) every tick would interrupt the walk and it would never arrive.
		if (data.teamFighter && (phantom.calculateDistance2D(target) > (phantom.getPhysicalAttackRange() + 80)))
		{
			engageTarget(phantom, target);
			return;
		}
		// Fighter: approach and auto-attack (the base ATTACK intention), then let the engine fire its class skills at
		// the paced moments. tryHunterPlaystyle no-ops for a no-playstyle fighter, whose AutoUse casts as before.
		engageTarget(phantom, target);
		_mgr.tryHunterPlaystyle(phantom, target, data);
	}

	/**
	 * Archer kiting in PvP: a bow phantom whose melee opponent has closed to {@link PhantomPvpManager#KITE_TRIGGER_RANGE}
	 * runs straight away from it to about {@link PhantomPvpManager#KITE_RETREAT_DISTANCE}, at most once per
	 * {@link PhantomPvpManager#KITE_COOLDOWN_MS}, and is left to finish that run before it re-engages. A party member
	 * never kites to a spot far from its leader, and a spot the geodata cannot reach is skipped (it shoots on instead).
	 * @return {@code true} while a kite step is under way (the caller skips its attack this tick)
	 */
	private boolean kiteFrom(Player phantom, PhantomData data, Player target)
	{
		final long now = System.currentTimeMillis();
		if ((data.lastKiteAt > 0) && ((now - data.lastKiteAt) < KITE_RUN_MS) && phantom.isMoving())
		{
			return true; // mid-step: let it land before re-engaging (an ATTACK now would cancel the run)
		}
		final Weapon weapon = phantom.getActiveWeaponItem();
		final Weapon opponentWeapon = target.getActiveWeaponItem();
		final boolean bow = (weapon != null) && (weapon.getItemType() == WeaponType.BOW);
		final boolean opponentMelee = !target.getPlayerClass().isMage() && ((opponentWeapon == null) || (opponentWeapon.getItemType() != WeaponType.BOW));
		final boolean canMove = !phantom.isMovementDisabled() && !phantom.isCastingNow();
		if (!PhantomPvpManager.shouldKite(PhantomPvpManager.archerKitingEnabled(), bow, opponentMelee, phantom.calculateDistance2D(target), canMove, phantom.isInsideZone(ZoneId.PEACE), data.lastKiteAt, now))
		{
			return false;
		}
		final double angle = Math.atan2(phantom.getY() - target.getY(), phantom.getX() - target.getX());
		final int x = target.getX() + (int) (Math.cos(angle) * PhantomPvpManager.KITE_RETREAT_DISTANCE);
		final int y = target.getY() + (int) (Math.sin(angle) * PhantomPvpManager.KITE_RETREAT_DISTANCE);
		final Location destination = GeoEngine.getInstance().getValidLocation(phantom, new Location(x, y, phantom.getZ()));
		if (phantom.calculateDistance2D(destination) < KITE_MIN_STEP)
		{
			data.lastKiteAt = now; // cornered: no room to back off, so shoot on and try again after the cooldown
			return false;
		}
		final Party party = phantom.getParty();
		if ((party != null) && (party.getLeader() != phantom) && (party.getLeader().calculateDistance2D(destination) > KITE_LEADER_LEASH))
		{
			data.lastKiteAt = now;
			return false;
		}
		data.lastKiteAt = now;
		if (phantom.isAttackingNow())
		{
			phantom.abortAttack();
		}
		phantom.setRunning();
		phantom.getAI().setIntention(Intention.MOVE_TO, destination);
		return true;
	}

	/** Turns the phantom to attack the target, letting the core AI drive the approach, swing, and AutoUse casting. */
	void engageTarget(Player phantom, Player target)
	{
		phantom.setTarget(target);
		if ((phantom.getAI().getIntention() != Intention.ATTACK) || (phantom.getAI().getAttackTarget() != target))
		{
			phantom.getAI().setIntention(Intention.ATTACK, target);
		}
	}

	/**
	 * Retreats the phantom one short {@link PhantomManager#PVP_FLEE_STEP} away from its attacker, re-issued each time the previous
	 * step finishes so the client animates a continuous run rather than one long lurch. Two things keep it from
	 * reading as a teleport: it never yanks the phantom out of a cast mid-animation (that abrupt cast-to-move handoff
	 * is what the client snaps), and it drops the attack target only once at the start of the flight rather than every
	 * tick, so AutoUse does not keep pulling it back into a swing.
	 */
	private void fleeFrom(Player phantom, Player attacker)
	{
		// Let any in-progress cast finish before moving; issuing MOVE_TO mid-cast is what pops the client position.
		if (phantom.isCastingNow() || phantom.isMoving())
		{
			return;
		}
		// Stop aiming a target while running, so AutoUse does not re-engage; do it once (target is null after).
		if (phantom.getTarget() != null)
		{
			phantom.setTarget(null);
		}
		final double angle = Math.atan2(phantom.getY() - attacker.getY(), phantom.getX() - attacker.getX());
		final int x = phantom.getX() + (int) (Math.cos(angle) * PVP_FLEE_STEP);
		final int y = phantom.getY() + (int) (Math.sin(angle) * PVP_FLEE_STEP);
		final Location destination = GeoEngine.getInstance().getValidLocation(phantom, new Location(x, y, phantom.getZ()));
		phantom.getAI().setIntention(Intention.MOVE_TO, destination);
	}

	/** Ends a PvP engagement, forgets the opponent so it does not instantly re-trigger, and resumes normal hunting. */
	void endPvp(Player phantom, PhantomData data, Player target)
	{
		// Clear the "you hit me" record so self-defense does not immediately re-fire on the same, now-resolved attacker.
		// A fresh hit after this point rewrites it through the damage listener and re-engages normally.
		_mgr._recentPvpVictims.remove(phantom.getObjectId());
		if (data.duelPhase == DUEL_ASKED)
		{
			releaseDuelRequest(phantom, target); // FPC-113: never leave a challenge open that nothing will follow up
		}
		// The next engagement starts fresh: its openers (Ultimate Evasion) may fire again on this same player, and a dagger
		// that gave up reaching this player's back (a wall) tries again.
		if (target != null)
		{
			PhantomPlaystyleEngine.forgetTarget(playStateFor(phantom, data), target.getObjectId());
		}
		data.rearTargetId = 0;
		data.rearTries = 0;
		synchronized (data)
		{
			data.pvpUntil = 0;
			data.pvpFleeing = false;
			data.nextPvpDecisionAt = 0;
			data.duelPhase = DUEL_NONE;
			data.duelAnsweredAt = 0;
			data.duelOutcome = DUEL_OUTCOME_NONE;
			data.pvpTargetOid = 0; // last, under the claim lock (FPC-114)
			data.warClanId = 0;
			data.warEnemyClanId = 0;
		}
		if (phantom.isDead() || data.dormant || data.dispersing)
		{
			return; // nothing to resume
		}
		if (!data.recruited && !data.role.isBuddy())
		{
			_mgr.yieldTarget(phantom);
			_mgr.enableAutoHunt(phantom, data.mage, data);
			return;
		}
		// A recruited member or buddy defender: hand control back to PhantomPartyManager by dropping the PvP target and
		// idling. It is no longer deferred (pvpTargetOid == 0), so its next party tick re-establishes follow/assist.
		phantom.setTarget(null);
		phantom.getAI().setIntention(Intention.IDLE);
	}

	/**
	 * Stock seam, called from {@code RequestDuelStart} once every stock check has passed for a 1v1 challenge. A
	 * phantom has no client to show the challenge dialog to, so the phantom answers it here after a short pause.
	 * @param challenger the player issuing the challenge
	 * @param target the challenged player
	 * @return {@code true} if the target is a phantom and the challenge was taken over here, so the stock handler must
	 *         not send it to a client; {@code false} for any other target (the stock flow runs unchanged)
	 */
	public boolean answerDuelChallenge(Player challenger, Player target)
	{
		if ((challenger == null) || (target == null) || !_mgr.isPhantom(target) || _mgr.isAutopilot(target))
		{
			return false;
		}
		if (target.isProcessingRequest())
		{
			return false; // busy with another request: the stock handler sends its normal "busy" reply
		}
		challenger.onTransactionRequest(target);
		final SystemMessage challenged = new SystemMessage(SystemMessageId.S1_HAS_BEEN_CHALLENGED_TO_A_DUEL);
		challenged.addString(target.getName());
		challenger.sendPacket(challenged);
		ThreadPool.schedule(() -> resolveDuelChallenge(challenger, target), Rnd.get(DUEL_ANSWER_DELAY_MIN_MS, DUEL_ANSWER_DELAY_MAX_MS));
		return true;
	}

	/**
	 * Stock seam, called from {@code RequestDuelStart} for a party duel whose opposing party leader is a phantom. A
	 * phantom never leads a party today, so this is a safety net: the challenge is declined instead of left unanswered.
	 * @param challenger the party leader issuing the challenge
	 * @param partyLeader the opposing party's leader
	 * @return {@code true} if the leader is a phantom and the challenge was declined here
	 */
	public boolean declinePartyDuelChallenge(Player challenger, Player partyLeader)
	{
		if ((challenger == null) || !_mgr.isPhantom(partyLeader))
		{
			return false;
		}
		challenger.sendPacket(SystemMessageId.THE_OPPOSING_PARTY_HAS_DECLINED_YOUR_CHALLENGE_TO_A_DUEL);
		return true;
	}

	/** Answers a pending challenge to a phantom: accept or decline, with the same messages the stock answer handler sends. */
	private void resolveDuelChallenge(Player challenger, Player phantom)
	{
		if (phantom.getActiveRequester() != challenger)
		{
			return; // the request expired or was replaced while the phantom was "thinking"
		}
		try
		{
			final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
			// Reserve the phantom before starting the duel (FPC-114), so a claim that won the race makes it decline.
			if ((data != null) && mayAcceptDuel(challenger, phantom, data) && armDuel(data, challenger, DUEL_COUNTDOWN))
			{
				final SystemMessage accepted = new SystemMessage(SystemMessageId.S1_HAS_ACCEPTED_YOUR_CHALLENGE_TO_A_DUEL_THE_DUEL_WILL_BEGIN_IN_A_FEW_MOMENTS);
				accepted.addString(phantom.getName());
				challenger.sendPacket(accepted);
				sayNearby(phantom, DUEL_ACCEPT_LINES);
				DuelManager.getInstance().addDuel(challenger, phantom, 0);
			}
			else
			{
				final SystemMessage declined = new SystemMessage(SystemMessageId.S1_HAS_DECLINED_YOUR_CHALLENGE_TO_A_DUEL);
				declined.addPcName(phantom);
				challenger.sendPacket(declined);
				sayNearby(phantom, DUEL_DECLINE_LINES);
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": duel answer error for " + phantom.getName() + ": " + e.getMessage());
		}
		finally
		{
			phantom.setActiveRequester(null);
			challenger.onTransactionResponse();
		}
	}

	/**
	 * @param challenger the player (or phantom) issuing the challenge
	 * @param phantom the challenged phantom
	 * @param data the challenged phantom's state bag
	 * @return {@code true} if the phantom accepts. It must be free (not already fighting, dispersing, or dormant) and
	 *         both sides must still pass the stock {@code canDuel} checks, since a monster may have pulled either one
	 *         while the phantom was deciding. A recruited member, buddy, or befriended regular of the challenger
	 *         always spars with it; anyone else rolls on honor and the level gap.
	 */
	private boolean mayAcceptDuel(Player challenger, Player phantom, PhantomData data)
	{
		if (!PhantomPvpManager.duelsEnabled() || !challenger.isOnline() || challenger.isDead() || phantom.isDead())
		{
			return false;
		}
		if (data.olympian || data.dormant || data.dispersing || (data.pvpTargetOid != 0) || challenger.isInDuel() || phantom.isInDuel())
		{
			return false;
		}
		if ((phantom.getPvpFlag() != 0) || (challenger.getPvpFlag() != 0))
		{
			return false; // the stock duel refuses to start while either side is PvP-flagged
		}
		if (!validPvpOpponent(phantom, challenger) || !phantom.canDuel() || !challenger.canDuel())
		{
			return false; // includes the phantom-versus-phantom gate for a phantom challenger
		}
		if (data.arenaDuelist || isBoundTo(phantom, data, challenger))
		{
			return true; // a duelist is there to be dueled
		}
		if (data.livingBotId != 0)
		{
			// A Living Population bot answers by its own personality (aggression) and the level gap, not the phantom honor roll.
			return BotDuels.accepts(LivingPopulationManager.getInstance().traitsOf(data.livingBotId), phantom.getLevel(), challenger.getLevel());
		}
		return PhantomPvpManager.shouldAcceptDuel(Rnd.get(100), data.honor, phantom.getLevel(), challenger.getLevel());
	}

	/** @return {@code true} if this phantom serves {@code player}: its recruited party member, buddy, or befriended regular. */
	private static boolean isBoundTo(Player phantom, PhantomData data, Player player)
	{
		if (data.friendOwnerId == player.getObjectId())
		{
			return true;
		}
		if (!(data.recruited || data.role.isBuddy()) || !phantom.isInParty() || !player.isInParty())
		{
			return false;
		}
		// Its own party, or an allied party in the player's command channel (FPC-475).
		return (phantom.getParty() == player.getParty()) || ((phantom.getParty().getCommandChannel() != null) && (phantom.getParty().getCommandChannel() == player.getParty().getCommandChannel()));
	}

	/**
	 * Claims a phantom for a duel step. Only records state (the pvpCombat tick does all AI work), so it is safe to call
	 * from the duel answer task. The claim is atomic, so a phantom already engaged is never double-booked.
	 * @return {@code true} if the phantom was free and is now reserved for this duel
	 */
	static boolean armDuel(PhantomData data, Player opponent, int phase)
	{
		final long until = System.currentTimeMillis() + ((phase == DUEL_APPROACH) ? DUEL_APPROACH_MAX_MS : DUEL_COUNTDOWN_MAX_MS);
		return claimEngagement(data, opponent.getObjectId(), until, phase);
	}

	/**
	 * Withdraws a phantom's open duel challenge to a real player (FPC-113): the player's pending request, if it still
	 * points at this phantom, and the phantom's own request timer. After this a late click on the player's dialog does
	 * nothing, exactly as if the request had expired. Phantoms send no other transaction requests, so clearing the
	 * phantom's timer never cancels anything else.
	 */
	static void releaseDuelRequest(Player phantom, Player opponent)
	{
		if ((opponent != null) && (opponent.getActiveRequester() == phantom))
		{
			opponent.setActiveRequester(null);
		}
		phantom.onTransactionResponse();
	}

	/** @return {@code true} if this phantom is in any step of a formal duel (so PhantomBuddyManager holds its support routine). */
	public boolean isDuelEngaged(Player phantom)
	{
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		return (data != null) && (data.pvpTargetOid != 0) && (data.duelPhase != DUEL_NONE);
	}

	/** Drives one pvpCombat tick of a duel engagement through its current phase. */
	private void continueDuel(Player phantom, PhantomData data, long now)
	{
		final Player opponent = resolvePvpTarget(data);
		switch (data.duelPhase)
		{
			case DUEL_APPROACH -> approachDuel(phantom, data, opponent, now);
			case DUEL_ASKED -> awaitDuelAnswer(phantom, data, opponent, now);
			case DUEL_COUNTDOWN -> awaitDuelStart(phantom, data, opponent, now);
			default -> fightDuel(phantom, data, opponent, now);
		}
	}

	/**
	 * A challenging phantom walks up to its opponent, then asks. A real player gets the stock challenge dialog and
	 * answers through the stock {@code RequestDuelAnswerStart}; a phantom opponent answers here at once.
	 */
	private void approachDuel(Player phantom, PhantomData data, Player opponent, long now)
	{
		if ((opponent == null) || opponent.isDead() || (now >= data.pvpUntil) || opponent.isProcessingRequest())
		{
			endPvp(phantom, data, opponent);
			return;
		}
		detachFromHunt(phantom, data);
		if (phantom.calculateDistance2D(opponent) > DUEL_ASK_RANGE)
		{
			phantom.getAI().setIntention(Intention.MOVE_TO, opponent.getLocation()); // re-aimed each tick as the opponent moves
			return;
		}
		holdForDuel(phantom, opponent);
		if (!phantom.canDuel() || !opponent.canDuel())
		{
			endPvp(phantom, data, opponent); // something pulled one of them into a fight on the way over
			return;
		}
		sayNearby(phantom, DUEL_CHALLENGE_LINES);
		final PhantomData other = _mgr._phantoms.get(opponent.getObjectId());
		if ((other != null) && !other.autopilot)
		{
			// Phantom versus phantom: the opponent has no client either, so it answers right here.
			// Reserve the opponent first (FPC-114), so it cannot be booked by another challenge or engagement meanwhile.
			if (mayAcceptDuel(phantom, opponent, other) && armDuel(other, phantom, DUEL_COUNTDOWN))
			{
				sayNearby(opponent, DUEL_ACCEPT_LINES);
				DuelManager.getInstance().addDuel(phantom, opponent, 0);
				data.duelPhase = DUEL_COUNTDOWN;
				data.pvpUntil = now + DUEL_COUNTDOWN_MAX_MS;
			}
			else
			{
				sayNearby(opponent, DUEL_DECLINE_LINES);
				endPvp(phantom, data, opponent);
			}
			return;
		}
		// A real player: the same packets the stock RequestDuelStart sends, so the normal accept dialog appears.
		phantom.onTransactionRequest(opponent);
		opponent.sendPacket(new ExDuelAskStart(phantom.getName(), 0));
		final SystemMessage challenged = new SystemMessage(SystemMessageId.S1_HAS_CHALLENGED_YOU_TO_A_DUEL);
		challenged.addString(phantom.getName());
		opponent.sendPacket(challenged);
		data.duelPhase = DUEL_ASKED;
		data.duelAnsweredAt = 0;
		data.pvpUntil = now + (Player.REQUEST_TIMEOUT * 1000L) + DUEL_COUNTDOWN_MAX_MS;
	}

	/**
	 * A challenging phantom waits for a real player's answer. Accepting starts the stock countdown and the phantom sees
	 * itself enter the duel; declining or letting the request expire ends the wait once the countdown window passes.
	 */
	private void awaitDuelAnswer(Player phantom, PhantomData data, Player opponent, long now)
	{
		// Answered or expired once the request timer clears. An acceptance starts the duel within the stock countdown;
		// nothing starting by then means a decline or no answer. endPvp withdraws any request still open (FPC-113).
		final boolean pending = phantom.isProcessingRequest();
		if (!pending && (data.duelAnsweredAt == 0))
		{
			data.duelAnsweredAt = now;
		}
		applyDuelWaitStep(phantom, data, opponent, now, PhantomPvpManager.duelWaitStep(opponent != null, phantom.isInDuel(), pending, data.duelAnsweredAt, now, data.pvpUntil, DUEL_COUNTDOWN_MAX_MS));
	}

	/** An accepted duel is counting down: hold still facing the opponent until the stock duel starts. */
	private void awaitDuelStart(Player phantom, PhantomData data, Player opponent, long now)
	{
		detachFromHunt(phantom, data);
		// No request is pending here, so this holds until the duel starts or the deadline passes (it never started).
		applyDuelWaitStep(phantom, data, opponent, now, PhantomPvpManager.duelWaitStep(opponent != null, phantom.isInDuel(), false, 0, now, data.pvpUntil, DUEL_COUNTDOWN_MAX_MS));
	}

	/** Carries out a {@link PhantomPvpManager#duelWaitStep} verdict for the asked and countdown steps. */
	void applyDuelWaitStep(Player phantom, PhantomData data, Player opponent, long now, int step)
	{
		if (step == PhantomPvpManager.DUEL_WAIT_FIGHT)
		{
			startDuelFight(data, now);
		}
		else if (step == PhantomPvpManager.DUEL_WAIT_END)
		{
			endPvp(phantom, data, opponent);
		}
		else
		{
			holdForDuel(phantom, opponent);
		}
	}

	private void startDuelFight(PhantomData data, long now)
	{
		data.duelPhase = DUEL_FIGHTING;
		data.pvpUntil = now + DUEL_FIGHT_MAX_MS;
		data.nextPvpDecisionAt = 0;
	}

	/**
	 * The duel is running: fight with the class playstyle through the shared PvP driver, never flee (running past the
	 * stock 1600 range would only cancel the duel), and let a timid phantom that is losing surrender instead. Once the
	 * stock duel ends for any reason the phantom says its closing line and goes back to what it was doing.
	 */
	private void fightDuel(Player phantom, PhantomData data, Player opponent, long now)
	{
		if (!phantom.isInDuel() || (now >= data.pvpUntil))
		{
			finishDuel(phantom, data, opponent);
			return;
		}
		final int state = phantom.getDuelState();
		if (state == Duel.DUELSTATE_WINNER)
		{
			if (data.duelOutcome == DUEL_OUTCOME_NONE)
			{
				data.duelOutcome = DUEL_OUTCOME_WON;
			}
			return; // the stock duel stops the fighting and ends it shortly
		}
		if (state == Duel.DUELSTATE_DEAD)
		{
			if (data.duelOutcome == DUEL_OUTCOME_NONE)
			{
				data.duelOutcome = DUEL_OUTCOME_LOST;
			}
			return;
		}
		if ((state != Duel.DUELSTATE_DUELLING) || (opponent == null))
		{
			return; // interrupted: the stock duel is about to cancel
		}
		if (now >= data.nextPvpDecisionAt)
		{
			data.nextPvpDecisionAt = now + PVP_DECISION_HOLD_MS;
			if (PhantomPvpManager.shouldSurrenderDuel((int) phantom.getCurrentHpPercent(), FakePlayersConfig.PHANTOM_PVP_FLEE_HP_PERCENT, data.bravery, phantom.getLevel(), opponent.getLevel()))
			{
				data.duelOutcome = DUEL_OUTCOME_SURRENDERED;
				sayNearby(phantom, DUEL_SURRENDER_LINES);
				DuelManager.getInstance().doSurrender(phantom);
				return;
			}
		}
		if (phantom.isSitting())
		{
			phantom.standUp(); // a buddy or party member resting when it accepted would sit out the whole duel (FPC-316)
			return;
		}
		if (phantom.getPlayerClass().isSummoner())
		{
			commandPetAttack(phantom, data, opponent, true); // the servitor joins the duel as a player's would; the stock duel end stops it
		}
		if (data.mage && (playStateFor(phantom, data) == null))
		{
			// A caster with no playstyle state (a support buddy, or a hunter whose playstyles are off) has nothing for the
			// mage branch to cast, so it stood still for the whole duel. Attack with the weapon instead: AutoUse still
			// fires whatever offensive skills it holds at the duel target (FPC-316).
			engageTarget(phantom, opponent);
			return;
		}
		pvpStandCombat(phantom, data, opponent);
	}

	/** Closes a finished duel: the closing line (unless it already surrendered), then the normal engagement teardown. */
	private void finishDuel(Player phantom, PhantomData data, Player opponent)
	{
		if (data.duelOutcome == DUEL_OUTCOME_WON)
		{
			sayNearby(phantom, DUEL_WIN_LINES);
		}
		else if (data.duelOutcome == DUEL_OUTCOME_LOST)
		{
			sayNearby(phantom, DUEL_LOSE_LINES);
		}
		endPvp(phantom, data, opponent);
	}

	/** Stands the phantom still facing its duel opponent (countdown, or waiting for an answer). */
	private static void holdForDuel(Player phantom, Player opponent)
	{
		phantom.setTarget(opponent);
		final Intention intention = phantom.getAI().getIntention();
		if ((intention != Intention.ACTIVE) && (intention != Intention.IDLE))
		{
			phantom.getAI().setIntention(Intention.ACTIVE);
		}
	}

	/**
	 * An idle, honorable field hunter occasionally challenges a nearby player of a similar level, or (when phantoms may
	 * fight each other) another idle field hunter while a real player is close enough to watch. Considered at most
	 * once per {@link PhantomManager#DUEL_CONSIDER_INTERVAL_MS}; a challenge then puts the phantom on a long cooldown, and its
	 * opponent on a per-target cooldown so no one is asked over and over.
	 */
	private void considerIssuingDuel(Player phantom, PhantomData data, long now)
	{
		if (!PhantomPvpManager.duelsEnabled() || (now < data.nextDuelConsiderAt))
		{
			return;
		}
		data.nextDuelConsiderAt = now + DUEL_CONSIDER_INTERVAL_MS;
		if (((data.livingBotId != 0) ? !BotDuels.mayChallenge(LivingPopulationManager.getInstance().traitsOf(data.livingBotId)) : (data.honor < PhantomPvpManager.DUEL_CHALLENGER_MIN_HONOR)) || data.resting || (data.claimedOid != 0) || (data.huntPauseUntil > 0))
		{
			return; // not the challenging kind, or busy with a monster, a breather, or a rest
		}
		if (phantom.isProcessingRequest() || (phantom.getPvpFlag() != 0) || !phantom.canDuel())
		{
			return;
		}
		final Player opponent = duelChallengeTarget(phantom, data, now);
		if ((opponent == null) || !PhantomPvpManager.rollIssueDuel())
		{
			return;
		}
		if (!armDuel(data, opponent, DUEL_APPROACH))
		{
			return; // something else claimed this phantom first
		}
		data.nextDuelConsiderAt = now + DUEL_CHALLENGE_COOLDOWN_MS;
		_mgr._duelTargetCooldownUntil.put(opponent.getObjectId(), now + DUEL_TARGET_COOLDOWN_MS);
	}

	/** @return the nearest opponent this phantom may challenge to a duel right now, or {@code null}. */
	private Player duelChallengeTarget(Player phantom, PhantomData data, long now)
	{
		Player best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Player p : World.getInstance().getVisibleObjectsInRange(phantom, Player.class, DUEL_NOTICE_RANGE))
		{
			if ((p == phantom) || p.isDead() || p.isBotIgnored() || p.isInDuel() || (p.getPvpFlag() != 0) || p.isProcessingRequest() || !p.canDuel())
			{
				continue;
			}
			if ((data.livingBotId != 0) ? (Math.abs(phantom.getLevel() - p.getLevel()) > BotDuels.MAX_LEVEL_GAP) : !PhantomPvpManager.mayIssueDuel(data.honor, phantom.getLevel(), p.getLevel()))
			{
				continue;
			}
			final Long until = _mgr._duelTargetCooldownUntil.get(p.getObjectId());
			if (until != null)
			{
				if (now < until)
				{
					continue; // challenged recently; leave it alone
				}
				_mgr._duelTargetCooldownUntil.remove(p.getObjectId(), until); // stale entry; prune it
			}
			final PhantomData other = _mgr._phantoms.get(p.getObjectId());
			if ((other != null) && !other.autopilot) // an autopilot character is a real player: it gets the normal dialog
			{
				// Another phantom: only when phantoms may fight each other, only an idle field hunter, and only with a
				// real player close enough to see it.
				if (!validPvpOpponent(phantom, p) || other.recruited || other.olympian || other.role.isBuddy() || (other.pvpTargetOid != 0) || (other.claimedOid != 0) || !realPlayerNear(p, DUEL_AUDIENCE_RANGE))
				{
					continue;
				}
			}
			final double distance = phantom.calculateDistance2D(p);
			if (distance < bestDistance)
			{
				bestDistance = distance;
				best = p;
			}
		}
		return best;
	}

	/** @return {@code true} if a real (non-phantom) player is within {@code range} of {@code center}. */
	private boolean realPlayerNear(Player center, int range)
	{
		for (Player p : World.getInstance().getVisibleObjectsInRange(center, Player.class, range))
		{
			if (!_mgr.isPhantom(p) && !p.isBotIgnored())
			{
				return true;
			}
		}
		return false;
	}

	/** Says one random line from {@code lines} in normal (nearby) chat. */
	static void sayNearby(Player phantom, String[] lines)
	{
		phantom.broadcastPacket(new CreatureSay(phantom, ChatType.GENERAL, phantom.getName(), lines[Rnd.get(lines.length)]));
	}

	/** @return the phantom's current PvP opponent as a {@link Player}, or {@code null} if it left the world or is not a player. */
	Player resolvePvpTarget(PhantomData data)
	{
		if (data.pvpTargetOid == 0)
		{
			return null;
		}
		final WorldObject target = World.getInstance().findObject(data.pvpTargetOid);
		return (target instanceof Player) ? (Player) target : null;
	}
}
