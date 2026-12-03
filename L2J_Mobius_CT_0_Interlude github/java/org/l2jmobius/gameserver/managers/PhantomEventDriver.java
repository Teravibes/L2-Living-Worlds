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

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.data.xml.PetSkillData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.managers.PhantomManager.*;
import org.l2jmobius.gameserver.managers.PhantomWeaponSets.GearContext;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.actor.appearance.PlayerAppearance;
import org.l2jmobius.gameserver.model.actor.enums.creature.Race;
import org.l2jmobius.gameserver.model.actor.enums.creature.Team;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.modules.ModuleTeams;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.MagicSkillUse;
import org.l2jmobius.gameserver.taskmanagers.AttackStanceTaskManager;
import org.l2jmobius.gameserver.taskmanagers.AutoPlayTaskManager;
import org.l2jmobius.gameserver.taskmanagers.AutoUseTaskManager;

/** Phantoms in events: encounters, team fighters, arena duelists and the Olympiad. Bodies moved unchanged from {@link PhantomManager}; state stays in the manager. */
final class PhantomEventDriver
{
	private final PhantomManager _mgr;

	PhantomEventDriver(PhantomManager owner)
	{
		_mgr = owner;
	}

	/** Exactly {@link PhantomManager#ENC_POTION_COUNT} each of the best healing, CP and mana potions (the outfit's larger healing stack is trimmed). */
	static void stockEncounterPotions(Player actor, boolean cpPotions)
	{
		for (int id : new int[] { HP_POTION_ID, ENC_CP_POTION_ID, ENC_MP_POTION_ID })
		{
			if (!cpPotions && (id == ENC_CP_POTION_ID))
			{
				continue;
			}
			final Item have = actor.getInventory().getItemByItemId(id);
			final int count = (have == null) ? 0 : (int) have.getCount();
			if (count < ENC_POTION_COUNT)
			{
				actor.getInventory().addItem(ItemProcessType.REWARD, id, ENC_POTION_COUNT - count, actor, null);
			}
			else if (count > ENC_POTION_COUNT)
			{
				actor.getInventory().destroyItemByItemId(ItemProcessType.DESTROY, id, count - ENC_POTION_COUNT, actor, null);
			}
		}
		actor.getAutoUseSettings().setAutoPotionItem(HP_POTION_ID);
	}

	/**
	 * Once, when HP first falls under {@link PhantomManager#ENC_ESCAPE_BELOW_PERCENT}: a its own percent chance to read the
	 * scroll (also on a rout, if the actor is set to). It then vanishes and counts as defeated, exactly as if it had died (the group's wipe and any reward follow).
	 */
	private boolean tryEncounterEscape(Player phantom, PhantomData data, Player victim, PhantomEncounterRules.EncounterGroup group, long now)
	{
		if (data.encounterEscapeRolled)
		{
			return false;
		}
		final boolean lowHp = phantom.getCurrentHpPercent() < ENC_ESCAPE_BELOW_PERCENT;
		// A rout: three quarters of the group is down and the player's side now has more people than what is left.
		final int victimSide = ((victim == null) || (victim.getParty() == null)) ? 1 : victim.getParty().getMemberCount();
		final boolean rout = data.encounterEscapeOnRout && (group.size() > 1) && ((group.deadCount() * 4) >= (group.size() * 3)) && ((group.size() - group.deadCount()) < victimSide);
		if (!lowHp && !rout)
		{
			return false;
		}
		data.encounterEscapeRolled = true;
		final Item scroll = phantom.getInventory().getItemByItemId(ENC_ESCAPE_SCROLL_ID);
		if ((scroll == null) || (Rnd.get(100) >= data.encounterEscapeChance))
		{
			return false;
		}
		sayNearby(phantom, ENC_ESCAPE_LINES); // a parting shot, then the scroll
		phantom.getInventory().destroyItemByItemId(ItemProcessType.DESTROY, ENC_ESCAPE_SCROLL_ID, 1, phantom, null);
		phantom.broadcastPacket(new MagicSkillUse(phantom, phantom, ENC_ESCAPE_SKILL_ID, 1, 0, 0));
		PhantomEncounterRules.clearHostile(phantom.getObjectId());
		stopEncounterCombat(phantom);
		if (data.pvpTargetOid != 0)
		{
			_mgr.endPvp(phantom, data, victim);
		}
		phantom.setTarget(null);
		phantom.getAI().setIntention(Intention.IDLE);
		data.encounterEndAt = now + 1000;
		if (group.memberDied() && (group.listener() != null) && (victim != null))
		{
			try
			{
				group.listener().onGroupDefeated(victim.getObjectId(), phantom.getObjectId());
			}
			catch (Exception e)
			{
				LOGGER.warning(_mgr.getClass().getSimpleName() + ": Encounter listener failed: " + e.getMessage());
			}
		}
		return true;
	}

	/** A summon finishing after the cast budget still receives its kit before combat. */
	static void prepareEncounterPet(Player phantom, PhantomData data)
	{
		final Summon pet = phantom.getSummon();
		if ((pet != null) && pet.isServitor() && !pet.isDead() && (data.encounterPetBuffedOid != pet.getObjectId()))
		{
			PhantomBuffs.applyFullBuffsToServitor(pet);
			data.encounterPetBuffedOid = pet.getObjectId();
		}
	}

	/** Encounter companions leave immediately when their owner's one fight ends. */
	static void stopEncounterCombat(Player phantom)
	{
		phantom.abortAttack();
		phantom.abortCast();
		final Summon pet = phantom.getSummon();
		PhantomPartyManager.stopServitorCombat(phantom);
		if (pet != null)
		{
			pet.unSummon(phantom);
		}
	}

	/** Send the servitor at the fight's target and periodically try a native damage skill. */
	static void commandEncounterPet(Player phantom, PhantomData data, Player target)
	{
		final Summon pet = phantom.getSummon();
		if (!encounterPetAttackAllowed(phantom, data, target))
		{
			PhantomPartyManager.stopServitorCombat(phantom);
			if (pet != null)
			{
				pet.unSummon(phantom);
			}
			return;
		}
		commandPetAttack(phantom, data, target, true);
	}

	/**
	 * Sends a summoner's servitor at an already authorized target (an encounter's player or a field hunter's mob), and
	 * now and then has it use a utility or damage skill.
	 */
	static void commandPetAttack(Player phantom, PhantomData data, Creature target, boolean forceUse)
	{
		final Summon pet = phantom.getSummon();
		if ((pet == null) || !pet.isServitor() || pet.isDead() || pet.isCastingNow())
		{
			return;
		}
		if ((pet.getAI().getIntention() != Intention.ATTACK) || (pet.getAI().getAttackTarget() != target))
		{
			pet.doSummonAttack(target);
		}
		final long now = System.currentTimeMillis();
		if ((now - data.encounterPetSkillAt) < ENC_PET_SKILL_GAP_MS)
		{
			return;
		}
		if (PhantomPartyManager.tryServitorUtility(pet, target, forceUse))
		{
			data.encounterPetSkillAt = now;
			return;
		}
		for (Skill skill : PetSkillData.getInstance().getKnownSkills(pet))
		{
			if (!skill.isPassive() && skill.isDamage() && !pet.isSkillDisabled(skill) && (pet.getCurrentMp() >= skill.getMpConsume()))
			{
				pet.setTarget(target);
				if (pet.useMagic(skill, forceUse, false))
				{
					data.encounterPetSkillAt = now;
					return;
				}
			}
		}
	}

	/**
	 * Every tick, each potion that is needed and off its own cooldown is drunk: CP and HP below full, MP below 90%. Each
	 * kind waits on its item's reuse (CP and mana 0.5 s, healing 10 s), so CP and mana are spammed and healing goes the
	 * moment it is ready.
	 */
	private static void drinkEncounterPotions(Player phantom, PhantomData data)
	{
		if (phantom.isDead() || phantom.isAlikeDead())
		{
			return;
		}
		final int[] ids = { ENC_CP_POTION_ID, HP_POTION_ID, ENC_MP_POTION_ID };
		final boolean[] needed = { data.encounterCpPotions && (phantom.getCurrentCpPercent() < ENC_CP_BELOW_PERCENT), phantom.getCurrentHpPercent() < ENC_HP_BELOW_PERCENT, phantom.getCurrentMpPercent() < ENC_MP_BELOW_PERCENT };
		for (int i = 0; i < ids.length; i++)
		{
			if (!needed[i])
			{
				continue;
			}
			final Item potion = phantom.getInventory().getItemByItemId(ids[i]);
			if ((potion == null) || (potion.getCount() <= 0) || (potion.getEtcItem() == null) || (phantom.getItemRemainingReuseTime(potion.getObjectId()) > 0))
			{
				continue;
			}
			try
			{
				ItemHandler.getInstance().getHandler(potion.getEtcItem()).onItemUse(phantom, potion, false);
			}
			catch (Exception e)
			{
				LOGGER.warning(PhantomManager.class.getSimpleName() + ": Encounter potion failed: " + e.getMessage());
			}
		}
	}

	/** @return {@code true} if this phantom was made by {@link PhantomManager#spawnTeamFighter} */
	public boolean isTeamFighter(Player player)
	{
		final PhantomData data = (player == null) ? null : _mgr._phantoms.get(player.getObjectId());
		return (data != null) && data.teamFighter;
	}

	/**
	 * Holds or releases a team fighter. A held fighter still buffs and drinks, but does not move, fight or take damage
	 * (it stands there invulnerable). A fresh fighter starts held.
	 */
	public void holdTeamFighter(Player fighter, boolean hold)
	{
		final PhantomData data = (fighter == null) ? null : _mgr._phantoms.get(fighter.getObjectId());
		if ((data == null) || !data.teamFighter)
		{
			return;
		}
		data.teamHold = hold;
		fighter.setInvul(hold);
		fighter.setImmobilized(hold);
		if (hold)
		{
			data.pvpTargetOid = 0;
		}
	}

	/** Changes where a team fighter heads when no enemy is in sight. */
	public void setTeamRally(Player fighter, Location rally)
	{
		final PhantomData data = (fighter == null) ? null : _mgr._phantoms.get(fighter.getObjectId());
		if ((data != null) && data.teamFighter)
		{
			data.teamRally = rally;
		}
	}

	/** Brings a dead team fighter back at full strength at a spot, keeping its team. */
	public void reviveTeamFighter(Player fighter, Location where)
	{
		final PhantomData data = (fighter == null) ? null : _mgr._phantoms.get(fighter.getObjectId());
		if ((data == null) || !data.teamFighter)
		{
			return;
		}
		if (fighter.isDead())
		{
			fighter.doRevive();
		}
		fighter.setCurrentHp(fighter.getMaxHp());
		fighter.setCurrentMp(fighter.getMaxMp());
		fighter.setCurrentCp(fighter.getMaxCp());
		if (where != null)
		{
			fighter.teleToLocation(where);
			fighter.onTeleported(); // a clientless player stays invisible and mid-teleport (and cannot be revived again) until this runs
			fighter.broadcastUserInfo();
		}
		fighter.setRunning();
		data.pvpTargetOid = 0;
		PhantomBuffs.applyFullBuffs(fighter, roleForClass(fighter.getPlayerClass()) == PartyRole.TANK); // death wiped the buffs
		data.encounterPrepDone.clear();
		data.encounterPrepUntil = System.currentTimeMillis() + ENC_PREP_MS;
	}

	/**
	 * Takes a living bot into a PvP event (ModuleTeams.draft): from here only the PvP tick drives it. It stops whatever it was doing (a hunt, a
	 * fight with a player, fishing, a ride, a rest) and the hunter ticks leave it alone, as for a bot the module walks through town.
	 * @return {@code false} if this is not a living bot of the population (a player's autopilot never is one)
	 */
	public boolean holdDrafted(Player bot)
	{
		final PhantomData data = (bot == null) ? null : _mgr._phantoms.get(bot.getObjectId());
		if ((data == null) || (data.livingBotId == 0) || data.autopilot)
		{
			return false;
		}
		data.eventHeld = true; // first: the hunter tick stops driving it now
		if (data.pvpTargetOid != 0)
		{
			_mgr.endPvp(bot, data, _mgr.resolvePvpTarget(data)); // a fight with a player, or a duel, is over
		}
		data.trainFleeUntil = 0;
		data.resting = false;
		data.dormant = false;
		data.dispersing = false;
		_mgr.livingStopFishing(bot);
		_mgr.livingDismount(bot, System.currentTimeMillis(), true);
		if (bot.isSitting())
		{
			bot.standUp();
		}
		bot.abortCast();
		bot.abortAttack();
		_mgr.setLivingIdle(bot, true); // no auto-hunt, no hunter tick
		bot.setTarget(null);
		bot.getAI().setIntention(Intention.IDLE);
		return true;
	}

	/** @return {@code true} if this living bot is drafted into a PvP event (held, enlisted or not) */
	public boolean isDrafted(Player bot)
	{
		final PhantomData data = (bot == null) ? null : _mgr._phantoms.get(bot.getObjectId());
		return (data != null) && data.eventHeld;
	}

	/**
	 * Makes a drafted bot a team fighter exactly like {@link PhantomManager#spawnTeamFighter} makes one, without the spawn and without the stocked
	 * potions (it drinks its own): held, on its team, invulnerable and immobilized until a module releases it, in no party that crosses teams, fully
	 * buffed as after a revive. {@code teamFighter} goes on last, so the PvP tick sees a finished fighter.
	 * @return {@code false} if the bot is not drafted, or team fighters cannot run (fake players or phantom PvP are off)
	 */
	public boolean enlistDrafted(Player fighter, Team team, boolean solo)
	{
		final PhantomData data = (fighter == null) ? null : _mgr._phantoms.get(fighter.getObjectId());
		if ((data == null) || !data.eventHeld || !FakePlayersConfig.FAKE_PLAYERS_ENABLED || !PhantomPvpManager.pvpEnabled() || (team == null) || (!solo && (team == Team.NONE)))
		{
			return false;
		}
		data.teamRally = null;
		data.teamHold = true; // a module releases it when its event starts
		data.encounterCpPotions = true; // it drinks the CP potions it carries
		data.pvpTargetOid = 0;
		fighter.setTeam(solo ? Team.NONE : team);
		fighter.setOnEvent(true);
		fighter.setOnSoloEvent(solo);
		fighter.setInvul(true);
		fighter.setImmobilized(true);
		if (solo)
		{
			if (fighter.isInParty())
			{
				fighter.leaveParty(); // a free-for-all has no parties
			}
		}
		else
		{
			ModuleTeams.leaveMixedParty(fighter);
		}
		data.encounterPrepDone.clear();
		data.encounterPrepUntil = System.currentTimeMillis() + ENC_PREP_MS;
		if (!fighter.isDead())
		{
			PhantomBuffs.applyFullBuffs(fighter, roleForClass(fighter.getPlayerClass()) == PartyRole.TANK);
		}
		AutoUseTaskManager.getInstance().startAutoUseTask(fighter); // the hold stopped it; the PvP tick's combat fires its skills through it
		data.teamFighter = true; // last: the pvp tick treats it as a team fighter from here on
		return true;
	}

	/**
	 * First half of a drafted bot's release: the event flags come off as {@link #discardTeamFighter} takes them off a made fighter, but it is not
	 * removed. It is revived if dead, its event buffs and fight tasks end. The hold stays until {@link #endDraftHold}, so the hunter does not touch it
	 * while the module puts its place back.
	 * @return {@code false} if the bot is not drafted
	 */
	public boolean endDraftEvent(Player fighter)
	{
		final PhantomData data = (fighter == null) ? null : _mgr._phantoms.get(fighter.getObjectId());
		if ((data == null) || !data.eventHeld)
		{
			return false;
		}
		data.teamFighter = false;
		data.teamHold = false;
		data.pvpTargetOid = 0;
		fighter.setInvul(false);
		fighter.setImmobilized(false);
		fighter.setOnEvent(false);
		fighter.setOnSoloEvent(false);
		fighter.setTeam(Team.NONE);
		fighter.setAutoPlaying(false);
		AutoPlayTaskManager.getInstance().stopAutoPlay(fighter);
		AutoUseTaskManager.getInstance().stopAutoUseTask(fighter);
		PhantomPartyManager.stopServitorCombat(fighter);
		fighter.abortAttack();
		fighter.abortCast();
		fighter.setTarget(null);
		if (fighter.isDead())
		{
			fighter.doRevive();
		}
		fighter.stopAllEffects(); // shortcut: the event's buffs go, and with them any buff it wore before; upgrade by recording what it wore at the draft
		return true;
	}

	/** Last half of a drafted bot's release: the hunter and the life step drive it again. */
	public void endDraftHold(Player fighter)
	{
		final PhantomData data = (fighter == null) ? null : _mgr._phantoms.get(fighter.getObjectId());
		if (data != null)
		{
			fighter.getAI().setIntention(Intention.IDLE);
			data.eventHeld = false; // livingIdle stays on: the life step puts the hunt on again, or goes on with its trip
		}
	}

	/** Takes a team fighter off its team and removes it. A drafted living bot is released instead, and never removed. */
	public void discardTeamFighter(Player fighter)
	{
		final PhantomData data = (fighter == null) ? null : _mgr._phantoms.get(fighter.getObjectId());
		if ((data != null) && data.eventHeld)
		{
			LivingPopulationManager.getInstance().releaseDrafted(fighter);
			return;
		}
		if (data != null)
		{
			data.teamFighter = false;
		}
		if (fighter != null)
		{
			fighter.setInvul(false);
			fighter.setImmobilized(false);
			fighter.setOnEvent(false);
			fighter.setOnSoloEvent(false);
			fighter.setTeam(Team.NONE);
			_mgr.despawnRecruit(fighter);
		}
	}

	/** @return {@code true} if {@code other} is a living member of a team that is not {@code phantom}'s */
	private static boolean isTeamEnemy(Player phantom, Player other)
	{
		if ((other == phantom) || other.isDead() || !other.isOnEvent() || !ModuleTeams.isParticipant(other) || other.isInvul()) // a held fighter waiting its turn is not a target; FPC-272: nor a stock event player
		{
			return false;
		}
		if (phantom.isOnSoloEvent())
		{
			return other.isOnSoloEvent();
		}
		return (other.getTeam() != Team.NONE) && (other.getTeam() != phantom.getTeam());
	}

	/** Brings a creature (a player, with its servitor) to full HP, MP and CP. */
	public void fullHeal(Player player)
	{
		if ((player == null) || player.isDead())
		{
			return;
		}
		player.setCurrentHp(player.getMaxHp());
		player.setCurrentMp(player.getMaxMp());
		player.setCurrentCp(player.getMaxCp());
		final Summon pet = player.getSummon();
		if ((pet != null) && !pet.isDead())
		{
			pet.setCurrentHp(pet.getMaxHp());
			pet.setCurrentMp(pet.getMaxMp());
		}
	}

	/**
	 * Gives a player the buffs a spawned phantom arrives with: every buff the player has is removed first, then the full
	 * buff set for its archetype plus the class's own self-buffs it knows is applied. Used so a real player in an event is as buffed as the bots.
	 */
	public void buffLikeFighter(Player player)
	{
		if ((player == null) || player.isDead())
		{
			return;
		}
		player.stopAllEffects(); // nobody comes in pre-buffed: everyone gets the same kit
		PhantomBuffs.applyFullBuffs(player, roleForClass(player.getPlayerClass()) == PartyRole.TANK);
		for (int id : PhantomEncounterBuffs.forClass(player.getPlayerClass().getId()))
		{
			final Skill skill = player.getKnownSkill(id);
			if (skill != null)
			{
				skill.applyEffects(player, player);
			}
		}
	}

	/** @return the nearest living enemy of the other team in sight, or {@code null} */
	private static Player nearestTeamEnemy(Player phantom)
	{
		Player best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Player p : World.getInstance().getVisibleObjectsInRange(phantom, Player.class, TEAM_SIGHT_RANGE))
		{
			if (!isTeamEnemy(phantom, p))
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

	void serviceTeamFighter(Player phantom, PhantomData data, long now)
	{
		if (phantom.isDead())
		{
			data.pvpTargetOid = 0; // a module revives it when its event says so
			return;
		}
		if (_mgr.prepareEncounterActor(phantom, data, now))
		{
			return; // casting its buffs or summoning
		}
		drinkEncounterPotions(phantom, data);
		// FPC-251: a summoner keeps its servitor up for the whole event, not only in the preparation window.
		if (_mgr.tendHunterServitor(phantom, data, null))
		{
			return; // calling, healing, recharging or buffing its servitor
		}
		if (data.teamHold)
		{
			phantom.setAutoPlaying(false); // held: no auto skills either
			PhantomPartyManager.stopServitorCombat(phantom);
			return;
		}
		// FPC-250: a healer looks after its team whether or not an enemy is in sight.
		if (teamHeal(phantom))
		{
			phantom.setAutoPlaying(false);
			return;
		}
		Player target = _mgr.resolvePvpTarget(data);
		if ((target == null) || !isTeamEnemy(phantom, target) || (phantom.calculateDistance2D(target) > TEAM_LOSE_RANGE) || (now >= data.teamRetargetAt))
		{
			target = nearestTeamEnemy(phantom);
			data.pvpTargetOid = (target == null) ? 0 : target.getObjectId();
			data.teamRetargetAt = now + TEAM_RETARGET_MS;
		}
		// The native auto-skill task fires area skills (a taunt, a shout) whenever the phantom is "auto-playing", target
		// or not. Only let it run while an enemy is within reach, so nothing is cast into empty air on the way in.
		final double reach = data.mage ? (MAGE_CAST_RANGE + MAGE_RANGE_TOLERANCE) : (phantom.getPhysicalAttackRange() + 80);
		phantom.setAutoPlaying((target != null) && !isTeamHealer(phantom) && (phantom.calculateDistance2D(target) <= reach));
		if (target == null)
		{
			PhantomPartyManager.stopServitorCombat(phantom); // FPC-252: no enemy, so the servitor stands down too
			final Location rally = data.teamRally;
			if ((rally != null) && !phantom.isMoving() && !phantom.isCastingNow() && (phantom.calculateDistance2D(rally) > TEAM_RALLY_RADIUS))
			{
				phantom.setRunning();
				phantom.getAI().setIntention(Intention.MOVE_TO, rally);
			}
			return;
		}
		if (isTeamHealer(phantom))
		{
			holdBehindTeam(phantom, target); // nothing to heal: it stays back behind its team
			return;
		}
		_mgr.pvpStandCombat(phantom, data, target);
	}

	/** @return {@code true} if the phantom is a healer class that knows a single-target heal (a summoner that happens to know Heal is not one) */
	private static boolean isTeamHealer(Player phantom)
	{
		if (roleForClass(phantom.getPlayerClass()) != PartyRole.HEALER)
		{
			return false;
		}
		for (int id : TEAM_HEAL_SKILLS)
		{
			if (phantom.getKnownSkill(id) != null)
			{
				return true;
			}
		}
		return false;
	}

	/** A healer on a team heals the most hurt teammate in range (itself included) below 90% HP, because PvP is fast. @return {@code true} if it cast or is casting */
	private boolean teamHeal(Player healer)
	{
		if (!isTeamHealer(healer))
		{
			return false;
		}
		if (healer.isCastingNow())
		{
			return true;
		}
		// FPC-248/249: the healer itself is a candidate (the visible-object scan never returns it), and only
		// teammates within the heals' native cast range count; doCast does not enforce that range itself.
		int scanRange = 0;
		for (int id : TEAM_HEAL_SKILLS)
		{
			final Skill skill = healer.getKnownSkill(id);
			if (skill != null)
			{
				scanRange = Math.max(scanRange, skill.getCastRange());
			}
		}
		final List<Player> candidates = new ArrayList<>();
		candidates.add(healer);
		if (scanRange > 0)
		{
			candidates.addAll(World.getInstance().getVisibleObjectsInRange(healer, Player.class, scanRange));
		}
		Player worst = null;
		double worstPercent = 100;
		for (Player p : candidates)
		{
			if (!sameTeam(healer, p) || p.isDead())
			{
				continue;
			}
			final double percent = (p.getCurrentHp() * 100.0) / p.getMaxHp();
			if ((percent < worstPercent) && (percent < TEAM_HEAL_BELOW_PERCENT))
			{
				worst = p;
				worstPercent = percent;
			}
		}
		if (worst == null)
		{
			return false;
		}
		for (int id : TEAM_HEAL_SKILLS)
		{
			if ((id == 1217) && (worstPercent > 50))
			{
				continue; // the slow heal only when it is bad
			}
			final Skill skill = healer.getKnownSkill(id);
			if ((skill == null) || ((worst != healer) && (healer.calculateDistance3D(worst) > (skill.getCastRange() + healer.getTemplate().getCollisionRadius()))))
			{
				continue;
			}
			if (PhantomPartyManager.canCastSupportSkill(healer, skill, worst)) // FPC-244: native conditions too
			{
				healer.setTarget(worst);
				healer.doCast(skill);
				return true;
			}
		}
		return false;
	}

	/**
	 * A healer with nobody to heal stands behind its team: at the middle of its living teammates, pushed away from the
	 * nearest enemy. With no teammates (a free-for-all) or an enemy right on top of it, it fights back.
	 */
	private void holdBehindTeam(Player healer, Player enemy)
	{
		long x = 0;
		long y = 0;
		int allies = 0;
		for (Player p : World.getInstance().getVisibleObjectsInRange(healer, Player.class, HEALER_RANGE_TO_TEAM))
		{
			if ((p != healer) && !p.isDead() && sameTeam(healer, p) && !isTeamHealer(p))
			{
				x += p.getX();
				y += p.getY();
				allies++;
			}
		}
		if ((allies == 0) || (healer.calculateDistance2D(enemy) < 250))
		{
			_mgr.engageTarget(healer, enemy);
			return;
		}
		healer.setTarget(null);
		// the team's middle, then back away from the enemy
		final double awayX = ((x / (double) allies) - enemy.getX());
		final double awayY = ((y / (double) allies) - enemy.getY());
		final double awayLength = Math.max(1, Math.hypot(awayX, awayY));
		final int destX = (int) ((x / (double) allies) + ((awayX / awayLength) * HEALER_BACK_DISTANCE));
		final int destY = (int) ((y / (double) allies) + ((awayY / awayLength) * HEALER_BACK_DISTANCE));
		final Location destination = GeoEngine.getInstance().getValidLocation(healer, new Location(destX, destY, healer.getZ()));
		if (!healer.isMoving() && !healer.isCastingNow() && (healer.calculateDistance2D(destination) > 120))
		{
			healer.setRunning();
			healer.getAI().setIntention(Intention.MOVE_TO, destination);
		}
	}

	/**
	 * A team summoner's servitor fights only a current enemy of a released fighter. The encounter gate in
	 * {@link #commandEncounterPet} does not apply here: event players are never encounter targets.
	 */
	static void commandTeamPet(Player phantom, PhantomData data, Player target)
	{
		if (data.teamHold || (target == null) || !isTeamEnemy(phantom, target))
		{
			PhantomPartyManager.stopServitorCombat(phantom);
			return;
		}
		commandPetAttack(phantom, data, target, true);
	}

	/** @return {@code true} if {@code other} is on the same event team as {@code phantom} (or is itself); a free-for-all has no teammates */
	private static boolean sameTeam(Player phantom, Player other)
	{
		if (other == phantom)
		{
			return true;
		}
		return !phantom.isOnSoloEvent() && other.isOnEvent() && ModuleTeams.isParticipant(other) && (phantom.getTeam() != Team.NONE) && (other.getTeam() == phantom.getTeam());
	}

	/**
	 * FPC-268: between duels an arena duelist looks after itself. Killed outside a duel, it gets back up at its post
	 * after {@link PhantomManager#ARENA_REVIVE_MS}; sent to challenge someone, or left wherever its last duel ended, it walks back.
	 */
	static void tendArenaDuelist(Player duelist, PhantomData data, long now)
	{
		if (duelist.isDead())
		{
			if (data.deadSince == 0)
			{
				data.deadSince = now;
			}
			else if ((now - data.deadSince) >= ARENA_REVIVE_MS)
			{
				data.deadSince = 0;
				duelist.doRevive();
				duelist.setCurrentHp(duelist.getMaxHp());
				duelist.setCurrentMp(duelist.getMaxMp());
				duelist.setCurrentCp(duelist.getMaxCp());
				duelist.teleToLocation(data.home);
				duelist.onTeleported(); // a clientless player stays decayed and frozen until this runs
			}
			return;
		}
		data.deadSince = 0;
		if (duelist.isInDuel() || duelist.isProcessingRequest() || duelist.isInCombat() || duelist.isMoving() || (duelist.calculateDistance2D(data.home) <= ARENA_POST_RADIUS))
		{
			return;
		}
		duelist.setTarget(null);
		duelist.getAI().setIntention(Intention.MOVE_TO, data.home);
	}

	/** @return {@code true} if this is a duelist made by {@link PhantomManager#spawnArenaDuelist} */
	public boolean isArenaDuelist(Player player)
	{
		final PhantomData data = (player == null) ? null : _mgr._phantoms.get(player.getObjectId());
		return (data != null) && data.arenaDuelist;
	}

	/** @return {@code true} if this duelist is alive and neither in a duel nor on its way to one */
	public boolean isArenaDuelistFree(Player duelist)
	{
		final PhantomData data = (duelist == null) ? null : _mgr._phantoms.get(duelist.getObjectId());
		return (data != null) && data.arenaDuelist && !duelist.isDead() && !duelist.isInDuel() && !duelist.isProcessingRequest() && (data.pvpTargetOid == 0);
	}

	/** Sends a duelist to walk up to {@code target} and challenge it. @return {@code false} if either side cannot duel right now */
	public boolean challengeToDuel(Player duelist, Player target)
	{
		final PhantomData data = (duelist == null) ? null : _mgr._phantoms.get(duelist.getObjectId());
		if ((data == null) || !data.arenaDuelist || (target == null) || (target == duelist) || !PhantomPvpManager.duelsEnabled())
		{
			return false;
		}
		if (!_mgr.validPvpOpponent(duelist, target))
		{
			return false; // FPC-269: a duelist challenging another phantom needs phantom-versus-phantom PvP on
		}
		if (duelist.isDead() || target.isDead() || duelist.isInDuel() || target.isInDuel() || duelist.isProcessingRequest() || target.isProcessingRequest() || !duelist.canDuel() || !target.canDuel())
		{
			return false;
		}
		if ((duelist.getPvpFlag() != 0) || (target.getPvpFlag() != 0))
		{
			return false;
		}
		return armDuel(data, target, DUEL_APPROACH);
	}

	/** @return how many encounters are running (a group of actors counts once, until its last actor is gone). */
	public int activeEncounterCount()
	{
		final java.util.Set<PhantomEncounterRules.EncounterGroup> groups = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
		for (PhantomData data : _mgr._phantoms.values())
		{
			if (data.encounterActor && (data.encounterGroup != null))
			{
				groups.add(data.encounterGroup);
			}
		}
		return groups.size();
	}

	/** @return {@code true} if an encounter actor is currently out for this player. */
	public boolean hasEncounterFor(Player victim)
	{
		if (victim == null)
		{
			return false;
		}
		final int oid = victim.getObjectId();
		for (PhantomData data : _mgr._phantoms.values())
		{
			if (data.encounterActor && (data.encounterVictimOid == oid))
			{
				return true;
			}
		}
		return false;
	}

	private Player encounterVictim(PhantomData data)
	{
		final WorldObject object = World.getInstance().findObject(data.encounterVictimOid);
		return (object instanceof Player) ? (Player) object : null;
	}

	/** One tick of an encounter actor's script: close in, (maybe ask), fight once, then leave. */
	void serviceEncounter(Player phantom, PhantomData data, long now)
	{
		final PhantomEncounterRules.EncounterGroup group = data.encounterGroup;
		final PhantomEncounterRules.Style style = group.style();
		if (data.encounterEndAt > 0)
		{
			if (now >= data.encounterEndAt)
			{
				_mgr.despawnRecruit(phantom);
			}
			return;
		}
		final Player victim = encounterVictim(data);
		if (phantom.isDead())
		{
			PhantomEncounterRules.clearHostile(phantom.getObjectId());
			stopEncounterCombat(phantom);
			if ((style.defeatLines.length > 0) && group.claimDefeatLine())
			{
				sayNearby(phantom, style.defeatLines); // the first to fall whines
			}
			data.encounterEndAt = now + ENC_CORPSE_MS; // it lost: the body lies there a moment, then goes
			if (group.memberDied() && (group.listener() != null) && (victim != null))
			{
				try
				{
					group.listener().onGroupDefeated(victim.getObjectId(), phantom.getObjectId()); // the whole group is down
				}
				catch (Exception e)
				{
					LOGGER.warning(_mgr.getClass().getSimpleName() + ": Encounter listener failed: " + e.getMessage());
				}
			}
			return;
		}
		final boolean gone = (victim == null) || !victim.isOnline() || victim.isInsideZone(ZoneId.PEACE) || victim.isInsideZone(ZoneId.NO_PVP) || (victim.getInstanceId() != 0) //
			|| phantom.isInsideZone(ZoneId.PEACE) || phantom.isInsideZone(ZoneId.NO_PVP) || (phantom.getInstanceId() != 0) //
			|| victim.isInDuel() || phantom.isInDuel() || victim.isInOlympiadMode() || phantom.isInOlympiadMode() //
			|| victim.isOnEvent() || phantom.isOnEvent() || victim.inObserverMode() || (phantom.calculateDistance2D(victim) > ENC_LEASH);
		if (gone || (!data.encounterPreparing && (now >= data.encounterDeadline)))
		{
			_mgr.endEncounter(phantom, data, victim, now, 1500, false); // victim escaped or the clock ran out: it simply leaves
			return;
		}
		if (victim.isDead())
		{
			_mgr.endEncounter(phantom, data, victim, now, ENC_LEAVE_MS, true); // it won
			return;
		}
		if ((data.encounterEscapeChance > 0) && tryEncounterEscape(phantom, data, victim, group, now))
		{
			return; // it read its scroll and is gone: counted as down
		}
		prepareEncounterPet(phantom, data);
		if (data.encounterPreparing)
		{
			if (_mgr.prepareEncounterActor(phantom, data, now))
			{
				return; // let an initial cast finish, even if the group's fight has started
			}
			data.encounterPreparing = false;
			data.encounterDeadline = now + (style.approachSeconds * 1000L);
		}
		final double distance = phantom.calculateDistance2D(victim);
		switch (data.encounterPhase)
		{
			case ENC_APPROACH:
			{
				// Once any actor of the group attacks, they all join in.
				if (group.isFighting() || (style.approach == PhantomEncounterRules.Approach.STRIKE_ON_ARRIVAL))
				{
					startEncounterFight(phantom, data, victim, now);
					return;
				}
				if (style.approach == PhantomEncounterRules.Approach.ASK_FIRST)
				{
					if (distance > ENC_CLOSE_RANGE)
					{
						walkToward(phantom, victim);
						return;
					}
					phantom.getAI().setIntention(Intention.IDLE);
					phantom.setTarget(victim);
					if (group.claimSpeech(now) && (style.askLines.length > 0))
					{
						sayNearby(phantom, style.askLines); // one of the group asks, the rest stand by
					}
					data.encounterPhase = ENC_WARN;
					return;
				}
				// WAIT_FOR_MOMENT: close in quietly, then pick the moment.
				if (distance > ENC_STRIKE_RANGE)
				{
					walkToward(phantom, victim);
					return;
				}
				if ((Math.abs(victim.getX() - data.encounterLastX) + Math.abs(victim.getY() - data.encounterLastY)) > 40)
				{
					data.encounterLastX = victim.getX();
					data.encounterLastY = victim.getY();
					data.encounterLastMoveAt = now;
				}
				final boolean busy = (victim.getTarget() != null) && victim.getTarget().isMonster() && AttackStanceTaskManager.getInstance().hasAttackStanceTask(victim);
				if (PhantomEncounterRules.momentReady(busy, now - data.encounterLastMoveAt, style.stillSeconds * 1000L))
				{
					startEncounterFight(phantom, data, victim, now);
				}
				else if (distance > (ENC_CLOSE_RANGE * 2))
				{
					walkToward(phantom, victim); // keep on its tail while it moves
				}
				return;
			}
			case ENC_WARN:
			{
				final boolean hitFirst = _mgr.hostilePvpAttacker(phantom, data, now) == victim;
				if (group.isFighting() || PhantomEncounterRules.mayStrikeAfterWarning(now, group.warnedAt(), style.warnSeconds * 1000L, hitFirst))
				{
					startEncounterFight(phantom, data, victim, now);
				}
				return;
			}
			default:
			{
				drinkEncounterPotions(phantom, data);
				if (data.pvpTargetOid != 0)
				{
					_mgr.continuePvp(phantom, data, now);
				}
				else if (distance <= PVP_LEASH_RANGE)
				{
					_mgr.beginPvp(phantom, data, victim, now); // the 60 s engagement cap lapsed mid-fight: it is still one fight
				}
				else
				{
					_mgr.endEncounter(phantom, data, victim, now, 1500, false);
				}
			}
		}
	}

	private void startEncounterFight(Player phantom, PhantomData data, Player victim, long now)
	{
		if (data.encounterGroup.claimStrikeLine() && (data.encounterGroup.style().strikeLines.length > 0))
		{
			sayNearby(phantom, data.encounterGroup.style().strikeLines); // one of them talks trash as it starts
		}
		data.encounterGroup.startFight();
		data.encounterPhase = ENC_FIGHT;
		data.encounterDeadline = now + (data.encounterGroup.style().fightSeconds * 1000L);
		PhantomEncounterRules.markHostile(phantom.getObjectId(), victim.getObjectId());
		LOGGER.info(_mgr.getClass().getSimpleName() + ": Encounter fight starts: " + phantom.getName() + " (lvl " + phantom.getLevel() + ") vs " + victim.getName() + " (lvl " + victim.getLevel() + ").");
		_mgr.beginPvp(phantom, data, victim, now);
	}

	private static void walkToward(Player phantom, Player victim)
	{
		if (phantom.isCastingNow())
		{
			return;
		}
		phantom.setRunning();
		phantom.getAI().setIntention(Intention.MOVE_TO, new Location(victim.getX(), victim.getY(), victim.getZ()));
	}

	/** @return charId to base class id of every roster noble stored on the {@link PhantomManager#ACCOUNT_NAME_NOBLE} account */
	public Map<Integer, Integer> loadOlympiadRoster()
	{
		final Map<Integer, Integer> roster = new HashMap<>();
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT charId, base_class FROM characters WHERE account_name=?"))
		{
			ps.setString(1, ACCOUNT_NAME_NOBLE);
			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					roster.put(rs.getInt("charId"), rs.getInt("base_class"));
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to load the Olympiad roster: " + e.getMessage());
		}
		return roster;
	}

	/** @return {@code false} only when the database says this roster noble's row is gone (errors count as present) */
	public boolean olympiadNobleExists(int charId)
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT 1 FROM characters WHERE charId=? AND account_name=?"))
		{
			ps.setInt(1, charId);
			ps.setString(2, ACCOUNT_NAME_NOBLE);
			try (ResultSet rs = ps.executeQuery())
			{
				return rs.next();
			}
		}
		catch (Exception e)
		{
			return true;
		}
	}

	/**
	 * Creates a new persistent roster noble of the given third class and logs it in at {@code location}.
	 * @return the noble, or {@code null} on failure (nothing is left behind)
	 */
	public Player createOlympiadNoble(int classId, int level, Location location)
	{
		if (_mgr._phantoms.size() >= FakePlayersConfig.PHANTOM_MAX_COUNT)
		{
			return null;
		}
		final PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
		final PlayerTemplate template = (playerClass == null) ? null : PlayerTemplateData.getInstance().getTemplate(playerClass);
		if (template == null)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": No player template for Olympiad noble class " + classId + ".");
			return null;
		}
		// Orc and dwarf bodies skew male, like the field phantoms.
		final Race race = playerClass.getRace();
		final boolean female = ((race == Race.ORC) || (race == Race.DWARF)) ? (Rnd.get(100) < 30) : Rnd.nextBoolean();
		final PlayerAppearance appearance = new PlayerAppearance((byte) Rnd.get(0, 2), (byte) Rnd.get(0, 3), (byte) Rnd.get(0, 2), female);
		final Player noble = Player.create(template, ACCOUNT_NAME_NOBLE, _mgr.nextName(), appearance, true);
		if (noble == null)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Player.create returned null for an Olympiad noble (duplicate name / db error?).");
			return null;
		}
		try
		{
			return spawnOlympian(noble, location, level, false);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, _mgr.getClass().getSimpleName() + ": Failed to create Olympiad noble '" + noble.getName() + "'", e);
			_mgr._phantoms.remove(noble.getObjectId());
			try
			{
				noble.deleteMe();
			}
			catch (Exception ignored)
			{
				// best effort; the row delete below is what matters
			}
			GameClient.deleteCharByObjId(noble.getObjectId()); // don't leave a half-made row behind
			return null;
		}
	}

	/**
	 * Logs a stored roster noble in at {@code location} (near an Olympiad Manager, not its last stored spot).
	 * @return the noble, or {@code null} if it is already online, the cap is reached, or it failed to load
	 */
	public Player spawnOlympiadNoble(int charId, Location location)
	{
		if (_mgr._phantoms.containsKey(charId) || (_mgr._phantoms.size() >= FakePlayersConfig.PHANTOM_MAX_COUNT))
		{
			return null;
		}
		Player noble = null;
		try
		{
			noble = Player.load(charId);
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to load Olympiad noble " + charId + ": " + e.getMessage());
		}
		if ((noble == null) || !ACCOUNT_NAME_NOBLE.equals(noble.getAccountName()))
		{
			return null;
		}
		try
		{
			// A row left at a low level (e.g. by a failed creation) is brought up to the roster minimum, not logged in as a level 1.
			return spawnOlympian(noble, location, Math.max(noble.getLevel(), org.l2jmobius.gameserver.config.custom.PhantomOlympiadConfig.PHANTOM_OLYMPIAD_MIN_LEVEL), true);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, _mgr.getClass().getSimpleName() + ": Failed to log in Olympiad noble '" + noble.getName() + "'", e);
			return null;
		}
	}

	/**
	 * Gears a created-or-loaded roster noble with the full friend kit, makes it noble, drops it into the world and
	 * registers it. It gets no hunt: serviceOlympian drives it from here.
	 */
	private Player spawnOlympian(Player noble, Location location, int level, boolean loaded)
	{
		noble.setDietMode(true); // same reason as finishSpawn: potions and shots must never overload it
		noble.setOnlineStatus(true, false);
		if (loaded)
		{
			noble.getInventory().destroyAllItems(ItemProcessType.DESTROY, noble, null);
		}
		final boolean mage = noble.getPlayerClass().isMage();
		_mgr.outfitFriend(noble, level, mage, GearContext.OLYMPIAD); // a fixed weapon, no spare
		noble.setNoble(true);
		noble.refreshOverloaded();
		_mgr.enterWorld(noble, location);
		final PhantomData data = new PhantomData(noble, location, null, mage, BuddyRole.NONE);
		data.olympian = true;
		data.olyNextWanderAt = System.currentTimeMillis() + Rnd.get(OLYMPIAN_WANDER_MIN_MS, OLYMPIAN_WANDER_MAX_MS);
		_mgr._phantoms.put(noble.getObjectId(), data);
		if (!loaded)
		{
			noble.storeMe(); // keep its level, class and noble status even if the server is killed before it logs out
		}
		_mgr.startSupervising(); // the supervisor forgets a noble that left the world
		LOGGER.info(_mgr.getClass().getSimpleName() + ": Olympiad noble '" + noble.getName() + "' logged in (objId=" + noble.getObjectId() + ", " + noble.getPlayerClass() + ", level " + noble.getLevel() + ").");
		return noble;
	}

	/** @return {@code true} if the player is a live Olympiad roster noble. */
	public boolean isOlympian(Player player)
	{
		final PhantomData data = (player == null) ? null : _mgr._phantoms.get(player.getObjectId());
		return (data != null) && data.olympian;
	}

	/** @return {@code true} if this roster noble is logged in (spawned, or decayed mid-teleport) */
	public boolean isOlympianLoggedIn(int charId)
	{
		final PhantomData data = _mgr._phantoms.get(charId);
		return (data != null) && data.olympian;
	}

	/**
	 * @return every roster noble that is logged in. A noble in the middle of a teleport is decayed and out of the
	 *         world's object list, but it is still included: its tick is what finishes the teleport.
	 */
	public List<Player> onlineOlympians()
	{
		final List<Player> nobles = new ArrayList<>();
		for (PhantomData data : _mgr._phantoms.values())
		{
			if (data.olympian && (data.player != null))
			{
				nobles.add(data.player);
			}
		}
		return nobles;
	}

	/** Logs a roster noble out, keeping its row (and with it its Olympiad record). */
	public void despawnOlympian(Player noble)
	{
		final PhantomData data = (noble == null) ? null : _mgr._phantoms.get(noble.getObjectId());
		if ((data != null) && data.olympian)
		{
			_mgr.despawn(data);
		}
	}

	/**
	 * One tick of a roster noble's body, from PhantomOlympiadManager. In a match it holds still through the countdown,
	 * then fights its opponent with the same stand-and-fight combat as PvP (its class playstyle, never fleeing: the
	 * match is timed and ends at 0 HP without death). Out of a match it strolls near its Olympiad Manager.
	 */
	public void serviceOlympian(Player noble, long now)
	{
		final PhantomData data = _mgr._phantoms.get(noble.getObjectId());
		if ((data == null) || !data.olympian)
		{
			return;
		}
		try
		{
			if (olympiadMatchTick(noble, data, now))
			{
				return;
			}
			if (noble.isDead())
			{
				// A loser stays "dead" until the stock return teleport revives it. If that did not happen, stand it up.
				if (data.deadSince == 0)
				{
					data.deadSince = now;
				}
				else if ((now - data.deadSince) >= OLYMPIAN_REVIVE_DELAY_MS)
				{
					noble.doRevive();
					noble.setCurrentHpMp(noble.getMaxHp(), noble.getMaxMp());
					noble.setCurrentCp(noble.getMaxCp());
					data.deadSince = 0;
				}
				return;
			}
			data.deadSince = 0;
			wanderOlympian(noble, data, now);
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Olympiad noble error for " + noble.getName() + ": " + e.getMessage());
		}
	}

	/**
	 * The match part of a noble's tick, for a roster noble and for a live (Living Population) bot signed up in the real queue alike: finishes the stock
	 * teleports, fights the match with the same stand-and-fight combat as PvP, and takes the fight kit off when the match is over.
	 * @return {@code true} while the noble is in a match (the tick is its fight), {@code false} otherwise
	 */
	boolean olympiadMatchTick(Player noble, PhantomData data, long now)
	{
		// The stock match teleports (to the stadium and back) only finish by themselves for a player with a client;
		// a clientless one stays decayed and frozen until onTeleported runs, so finish them here. Only on a later
		// tick than the one that first saw it: the stock teleport runs on another thread and sets the flag before it
		// decays and moves the body, so finishing at once could respawn the noble at its old spot and leave the moved
		// body out of the world with the flag already cleared (FPC-124).
		if (noble.isTeleporting())
		{
			if (data.olyTeleportSeenAt == 0)
			{
				data.olyTeleportSeenAt = now;
			}
			else if (!noble.isSpawned())
			{
				data.olyTeleportSeenAt = 0;
				noble.onTeleported();
				noble.broadcastUserInfo();
			}
		}
		else
		{
			data.olyTeleportSeenAt = 0;
			if (!noble.isSpawned() && (World.getInstance().getPlayer(noble.getObjectId()) == noble))
			{
				// A body left out of the world with no teleport pending (and not logging out): put it back where it
				// stands.
				noble.spawnMe(noble.getX(), noble.getY(), noble.getZ());
				noble.broadcastUserInfo();
			}
		}
		if (noble.isInOlympiadMode())
		{
			if (!data.olyInMatch)
			{
				data.olyInMatch = true;
				if (data.livingBotId != 0)
				{
					_mgr.setLivingIdle(noble, true); // a live bot's hunt and town life stand aside for the match
				}
				// Checks the "Olympiad bug after update" report: where the noble really is when its match starts.
				LOGGER.info(_mgr.getClass().getSimpleName() + ": Olympiad noble " + noble.getName() + " match start at " + noble.getX() + ", " + noble.getY() + ", " + noble.getZ() + " (spawned " + noble.isSpawned() + ", teleporting " + noble.isTeleporting() + ", region " + (noble.getWorldRegion() != null) + ", online " + noble.isOnline() + ").");
				prepareOlympiadFight(noble, data);
			}
			final Player opponent = (noble.isDead() || !noble.isOlympiadStart()) ? null : olympiadOpponent(noble);
			if ((opponent == null) || opponent.isDead())
			{
				holdOlympiadPosition(noble); // the countdown, a finished fight, or no opponent in sight
				return true;
			}
			keepOlympiadShots(noble, data);
			_mgr.pvpStandCombat(noble, data, opponent);
			return true;
		}
		if (data.olyInMatch)
		{
			data.olyInMatch = false;
			endOlympiadFight(noble, data);
			if (data.olympian)
			{
				PhantomOlympiadManager.getInstance().onMatchEnded(noble, now);
			}
		}
		return false;
	}

	/** Arms the fight kit once the noble is moved to a stadium: auto-attack, class playstyle, AutoUse. */
	private void prepareOlympiadFight(Player noble, PhantomData data)
	{
		if (noble.isSitting())
		{
			noble.standUp();
		}
		noble.setRunning();
		if (!data.mage && !noble.getAutoUseSettings().getAutoActions().contains(AUTO_ATTACK_ACTION))
		{
			noble.getAutoUseSettings().getAutoActions().add(AUTO_ATTACK_ACTION);
		}
		_mgr.parkHunterPlaystyle(noble, data);
		AutoUseTaskManager.getInstance().startAutoUseTask(noble);
	}

	/**
	 * The stock match prep (run just after the move to the stadium) switches every auto shot off; switch the weapon's
	 * own shots back on. Called every fight tick, since that prep may land after prepareOlympiadFight (a set, so cheap).
	 */
	private void keepOlympiadShots(Player noble, PhantomData data)
	{
		final Weapon weapon = noble.getActiveWeaponItem();
		if (weapon != null)
		{
			noble.addAutoSoulShot(data.mage ? spiritshotIdFor(weapon.getCrystalType()) : soulshotIdFor(weapon.getCrystalType()));
		}
	}

	/** Takes the fight kit off again after the match. */
	private void endOlympiadFight(Player noble, PhantomData data)
	{
		AutoUseTaskManager.getInstance().stopAutoUseTask(noble);
		PhantomPlaystyleEngine.dropStances(noble, data.play); // before unparking, while the playstyle is still resolved
		PhantomPlaystyleEngine.forgetAllTargets(data.play); // the next match opens fresh, even against the same noble
		data.rearTargetId = 0;
		data.rearTries = 0;
		_mgr.unparkHunterPlaystyle(noble, data);
		noble.setTarget(null);
		noble.getAI().setIntention(Intention.IDLE);
	}

	/** Stands still without a target (the countdown, or after the fight is decided). Self-buffs may still land. */
	private static void holdOlympiadPosition(Player noble)
	{
		if (noble.getTarget() != null)
		{
			noble.setTarget(null);
		}
		if (noble.isAttackingNow())
		{
			noble.abortAttack();
		}
		if (!noble.isCastingNow() && (noble.getAI().getIntention() != Intention.IDLE))
		{
			noble.getAI().setIntention(Intention.IDLE);
		}
	}

	/** @return the other side of this noble's match, or {@code null} if it is not in sight */
	private static Player olympiadOpponent(Player noble)
	{
		for (Player other : World.getInstance().getVisibleObjectsInRange(noble, Player.class, OLYMPIAD_OPPONENT_RANGE))
		{
			if ((other != noble) && other.isInOlympiadMode() && (other.getOlympiadGameId() == noble.getOlympiadGameId()) && (other.getOlympiadSide() != noble.getOlympiadSide()))
			{
				return other;
			}
		}
		return null;
	}

	/** Every so often, walks an idle noble to a nearby spot around where it logged in. */
	private static void wanderOlympian(Player noble, PhantomData data, long now)
	{
		if ((now < data.olyNextWanderAt) || noble.isMoving() || noble.isCastingNow() || noble.isSitting())
		{
			return;
		}
		data.olyNextWanderAt = now + Rnd.get(OLYMPIAN_WANDER_MIN_MS, OLYMPIAN_WANDER_MAX_MS);
		final double angle = Rnd.nextDouble() * 2 * Math.PI;
		final int radius = Rnd.get(40, OLYMPIAN_WANDER_RADIUS);
		final int x = data.home.getX() + (int) (Math.cos(angle) * radius);
		final int y = data.home.getY() + (int) (Math.sin(angle) * radius);
		final Location destination = GeoEngine.getInstance().getValidLocation(noble, new Location(x, y, noble.getZ()));
		noble.setWalking();
		noble.getAI().setIntention(Intention.MOVE_TO, destination);
	}
}
