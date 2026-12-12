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
import java.util.Iterator;
import java.util.List;
import java.util.Optional;

import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.custom.AutoPlayConfig;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.managers.PhantomPartyManager.*;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.events.holders.actor.player.inventory.OnPlayerItemAdd;
import org.l2jmobius.gameserver.model.events.holders.actor.player.inventory.OnPlayerItemTransfer;
import org.l2jmobius.gameserver.model.events.holders.actor.player.trade.OnPlayerTradeCancel;
import org.l2jmobius.gameserver.model.events.holders.actor.player.trade.OnPlayerTradeFinish;
import org.l2jmobius.gameserver.model.events.holders.actor.player.trade.OnPlayerTradeStart;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.groups.PartyDistributionType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.skill.Skill;

/** Loot, sweeping and item handover by party phantoms. Bodies moved unchanged from {@link PhantomPartyManager}; state stays in the manager. */
final class PhantomPartyLoot
{
	private final PhantomPartyManager _mgr;

	PhantomPartyLoot(PhantomPartyManager owner)
	{
		_mgr = owner;
	}

	void onPlayerItemAdd(OnPlayerItemAdd event)
	{
		Member npc = _mgr._members.get(event.getPlayer().getObjectId());
		if (npc != null) {
			npc.addItemsToLootingSession(event.getItem());
		}
	}

	void onPlayerItemTransfer(OnPlayerItemTransfer event)
	{
		Member npc = _mgr._members.get(event.getPlayer().getObjectId());
		if (npc != null) {
			npc.removeItemsFromLootingSession(event.getItem());
		}
	}

	void onPlayerTradeStart(OnPlayerTradeStart event)
	{
		final Member npc = _mgr.memberOf(event.getSender(), event.getReceiver());
		if (npc != null) {
			npc.tradingState = LootHandoverRules.State.IS_TRADING;
			npc.tradingSince = System.currentTimeMillis();
		}
	}

	void onPlayerTradeFinish(OnPlayerTradeFinish event)
	{
		final Member npc = _mgr.memberOf(event.getSender(), event.getReceiver());
		if (npc != null) {
			npc.tradingState = LootHandoverRules.State.FINISHED;
		}
	}

	void onPlayerTradeCancel(OnPlayerTradeCancel event)
	{
		// Either side can cancel (a party duel starting cancels the recruit's own trade), so look at both players.
		final Member npc = _mgr.memberOf(event.getSender(), event.getReceiver());
		if (npc != null) {
			npc.tradingState = LootHandoverRules.State.CANCELLED;
		}
	}

	/** Starts the trade of the member whose turn it is in this owner's queue, if it is not already trading. */
	void startNextTrade(Player owner)
	{
		final Member head = _mgr._lootQueues.head(owner.getObjectId());
		if ((head != null) && (head.tradingState == LootHandoverRules.State.NOT_TRADING) && (head.lootingSessionItems != null))
		{
			PhantomExchangeManager.newInstance().runTrade(head.npc, owner, head.lootingSessionItems);
		}
	}

	/**
	 * FakePlayerPartyPickup: once a fight is over and nothing is attacking the party, walks to the nearest ground drop
	 * this member may take and picks it up. What happens to the item is the party's loot mode: Finders keepers leaves
	 * it with the member (tracked for "return loot"), Random/By turn hands it to an eligible member, and adena is
	 * always split by the stock party code. Herbs and cursed weapons are left for the player.
	 * @return {@code true} while it is handling a drop (walking to one or having just picked one up), so the caller
	 *         returns this tick; {@code false} when there is nothing to collect, looting is off, or the party is under
	 *         attack.
	 */
	boolean collectLoot(Member state)
	{
		final Player npc = state.npc;
		if (!FakePlayersConfig.FAKE_PLAYER_PARTY_PICKUP || npc.isDead() || (state.tradingState != LootHandoverRules.State.NOT_TRADING) || _mgr.partyUnderAttack(state))
		{
			state.lootClaimOid = 0;
			return false;
		}
		final Party party = npc.getParty();
		final boolean findersKeepers = (party == null) || (party.getDistributionType() == PartyDistributionType.FINDERS_KEEPERS);
		Item best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Item item : World.getInstance().getVisibleObjectsInRange(npc, Item.class, PARTY_LOOT_SCAN_RANGE))
		{
			if (!mayCollect(state, item, findersKeepers))
			{
				continue;
			}
			final double distance = npc.calculateDistance2D(item);
			if (distance < bestDistance)
			{
				bestDistance = distance;
				best = item;
			}
		}
		if (best == null)
		{
			state.lootClaimOid = 0;
			return false;
		}
		final long now = System.currentTimeMillis();
		final boolean newClaim = best.getObjectId() != state.lootClaimOid;
		if (newClaim)
		{
			state.lootClaimOid = best.getObjectId();
			state.lootClaimAt = now;
		}
		else if ((now - state.lootClaimAt) > PARTY_LOOT_CLAIM_MAX)
		{
			// Could not get to it in time (stuck on geometry): leave it and move on to the next one.
			state.downtime.deferLoot(best.getObjectId(), now);
			state.lootClaimOid = 0;
			return true;
		}
		standIfSitting(npc);
		if (bestDistance > PARTY_LOOT_PICKUP_RANGE)
		{
			if (newClaim || !npc.isMoving())
			{
				npc.setRunning();
				npc.getAI().setIntention(Intention.MOVE_TO, best);
			}
			return true; // still walking to the drop
		}
		final long adenaBefore = npc.getAdena();
		npc.doPickupItem(best);
		org.l2jmobius.gameserver.livingpop.AdenaBoostPickup.after(npc, adenaBefore); // living bot adena boost (FPC-688)
		state.lootClaimOid = 0;
		return true; // picked one up; more may remain for the next tick
	}

	/**
	 * Whether {@code state}'s member may go for this ground drop: the same rules the game applies to a real pickup
	 * (drop protection, owner or owner's party), not an herb or cursed weapon, room in the bag when it keeps what it
	 * picks up, not given up on, not already claimed by another member of the same party, and reachable.
	 */
	private boolean mayCollect(Member state, Item item, boolean findersKeepers)
	{
		final Player npc = state.npc;
		if ((item == null) || !item.isSpawned() || AutoPlayConfig.IGNORED_AUTO_PICK_ITEMS.contains(item.getId()))
		{
			return false;
		}
		if (item.getTemplate().hasExImmediateEffect() || CursedWeaponsManager.getInstance().isCursed(item.getId()))
		{
			return false; // herbs are the player's to use; a cursed weapon is never a bot's pick
		}
		if ((state.allied != null) && (item.getId() != Inventory.ADENA_ID))
		{
			return false; // an allied party takes adena only: the drops are the channel leader's party's (FPC-475)
		}
		if (!item.getDropProtection().tryPickUp(npc) || ((item.getOwnerId() != 0) && (item.getOwnerId() != npc.getObjectId()) && !npc.isInLooterParty(item.getOwnerId())))
		{
			return false; // someone outside the party owns it
		}
		if (findersKeepers && !npc.getInventory().validateCapacity(item))
		{
			return false; // bag full: leave it on the ground
		}
		if (state.downtime.lootDeferred(item.getObjectId(), System.currentTimeMillis()) || (state.owner.calculateDistance2D(item) > LEASH_RANGE))
		{
			return false;
		}
		for (Member other : _mgr._members.values())
		{
			if ((other != state) && (other.owner == state.owner) && (other.lootClaimOid == item.getObjectId()))
			{
				return false; // a partymate is already going for it
			}
		}
		return GeoEngine.getInstance().canMoveToTarget(npc.getX(), npc.getY(), npc.getZ(), item.getX(), item.getY(), item.getZ(), npc.getInstanceId());
	}

	/** @return {@code true} if a corpse this spoiler spoiled is sweepable from where it stands, with no walking */
	boolean spoiledCorpseInReach(Member state)
	{
		final Player npc = state.npc;
		final Skill sweeper = npc.getKnownSkill(SWEEPER_SKILL_ID);
		if ((sweeper == null) || npc.isCastingNow())
		{
			return false;
		}
		for (Monster monster : state.spoiledSeen)
		{
			if (monster.isDead() && monster.isSweepActive() && (npc.calculateDistance2D(monster) <= sweeper.getCastRange()))
			{
				return true;
			}
		}
		return false;
	}

	/** Remembers the monsters this spoiler has spoiled, every tick of a fight, so their corpses can be swept after the fight moves on. */
	void rememberSpoiled(Member state)
	{
		final Player npc = state.npc;
		// Forget the ones that can no longer be swept first, so the list never fills up with them and stops taking new spoils.
		state.spoiledSeen.removeIf(monster -> !stillSpoiledFor(npc, monster));
		for (Monster monster : World.getInstance().getVisibleObjectsInRange(npc, Monster.class, SPOILED_CORPSE_RANGE))
		{
			if (!monster.isDead() && (monster.getSpoilerObjectId() == npc.getObjectId()) && (state.spoiledSeen.size() < 32))
			{
				state.spoiledSeen.add(monster);
			}
		}
	}

	/**
	 * @return {@code false} once a remembered monster can no longer give this spoiler a sweep: gone from the world, respawned
	 *         (a respawn clears the spoil), spoiled by someone else, in another instance, out of reach, or a corpse already swept
	 */
	private static boolean stillSpoiledFor(Player npc, Monster monster)
	{
		if ((World.getInstance().findObject(monster.getObjectId()) == null) || (monster.getSpoilerObjectId() != npc.getObjectId()) || (monster.getInstanceId() != npc.getInstanceId()) || (npc.calculateDistance2D(monster) > SPOILED_CORPSE_RANGE))
		{
			return false;
		}
		return !monster.isDead() || monster.isSweepActive();
	}

	boolean checkForSweepableMobs(Member state)
	{
		final Player npc = state.npc;
		if (!state.scavengerKitLookedUp) {
			state.spoil = npc.getKnownSkill(SPOIL_SKILL_ID);
			state.sweeper = npc.getKnownSkill(SWEEPER_SKILL_ID);
			state.scavengerKitLookedUp = true;
		}

		// Without the Sweeper skill there is nothing to cast on a spoiled corpse; never enter
		// sweeping mode, or runSweepOnSelectedCorpses would dereference a null sweeper.
		if (state.sweeper == null) {
			return false;
		}

		if (!state.fieldSweepingInProcess) {
			final List<Monster> sweepableEntities = new ArrayList<>();
			for (Monster monster : World.getInstance().getVisibleObjectsInRange(npc, Monster.class, DEFAULT_AOE_SWEEP_RADIUS))
			{
				if (monster.isDead() && monster.isSweepActive() && (monster.getSpoilerObjectId() == npc.getObjectId()) && !state.downtime.lootDeferred(monster.getObjectId(), System.currentTimeMillis()))
				{
					sweepableEntities.add(monster);
				}
			}
			// Corpses remembered from the fight, even past the scan radius: the party moves on, the corpse stays for its decay time.
			final long now = System.currentTimeMillis();
			for (Iterator<Monster> it = state.spoiledSeen.iterator(); it.hasNext();)
			{
				final Monster monster = it.next();
				if (!stillSpoiledFor(npc, monster))
				{
					it.remove(); // swept, decayed, respawned, out of reach, or not ours any more
				}
				else if (!monster.isDead())
				{
					continue; // still alive: keep watching
				}
				else if (!sweepableEntities.contains(monster) && !state.downtime.lootDeferred(monster.getObjectId(), now))
				{
					sweepableEntities.add(monster);
				}
			}

			state.fieldSweepingInProcess = !sweepableEntities.isEmpty();
			if (state.fieldSweepingInProcess) {
				state.targetsToSweep = sweepableEntities;
			}
			return state.fieldSweepingInProcess;
		}

		return false;
	}

	void runSweepOnSelectedCorpses(Member state)
	{
		Player npc = state.npc;
		if (npc.isCastingNow() || npc.isCastingSimultaneouslyNow())
		{
			return;
		}
		Optional<Monster> closestMonsterCorpseOptional = state.targetsToSweep
                .stream()
				.min((monster1, monster2) -> {
                    double distanceToPlayer1 = monster1.calculateDistance2D(npc);
                    double distanceToPlayer2 = monster2.calculateDistance2D(npc);

                    return Double.compare(distanceToPlayer1, distanceToPlayer2);
                });

		 if (closestMonsterCorpseOptional.isPresent())
		 {
			 Monster closestMonsterCorpse = closestMonsterCorpseOptional.get();
			 if (!closestMonsterCorpse.isDead() || !closestMonsterCorpse.isSweepActive() || !closestMonsterCorpse.checkSpoilOwner(npc, false)
				 || ((state.nextMonsterCorpseToSweep == closestMonsterCorpse) && ((System.currentTimeMillis() - state.sweepClaimAt) > PARTY_LOOT_CLAIM_MAX)))
			 {
				 state.downtime.deferLoot(closestMonsterCorpse.getObjectId(), System.currentTimeMillis());
				 state.targetsToSweep.remove(closestMonsterCorpse);
				 state.nextMonsterCorpseToSweep = null;
				 return;
			 }
			 if ((state.nextMonsterCorpseToSweep == null) && (npc.calculateDistance2D(closestMonsterCorpse) <= state.sweeper.getCastRange()))
			 {
				 state.nextMonsterCorpseToSweep = closestMonsterCorpse; // already in reach: cast now instead of waiting a tick to claim it
				 state.sweepClaimAt = System.currentTimeMillis();
			 }
			 if (state.nextMonsterCorpseToSweep == closestMonsterCorpse)
			 {
				 npc.setTarget(closestMonsterCorpse);
				 npc.setRunning();
				 npc.getAI().setIntention(Intention.MOVE_TO, closestMonsterCorpse.getLocation());

				 if (npc.calculateDistance2D(closestMonsterCorpse) <= state.sweeper.getCastRange())
				 {
					 npc.getAI().setIntention(Intention.IDLE);
					 if (castManaged(state, state.sweeper))
					 {
						 state.targetsToSweep.remove(closestMonsterCorpse);
						 state.nextMonsterCorpseToSweep = null;
					 }
				 }
			 } else
			 {
				 state.nextMonsterCorpseToSweep = closestMonsterCorpse;
				 state.sweepClaimAt = System.currentTimeMillis();
			 }
		} else
		{
			state.fieldSweepingInProcess = false;
			state.nextMonsterCorpseToSweep = null;
		}
	}
}
