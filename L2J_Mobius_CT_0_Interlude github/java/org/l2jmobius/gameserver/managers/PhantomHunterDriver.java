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
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.ai.Action;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.custom.AutoPlayConfig;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.livingpop.BeastFeeding;
import org.l2jmobius.gameserver.livingpop.ChestRules;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.LivingManor;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.livingpop.ManorPlanner;
import org.l2jmobius.gameserver.managers.PhantomManager.*;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.livingpop.FlagTrainRules;
import org.l2jmobius.gameserver.livingpop.HotDecisionLog;
import org.l2jmobius.gameserver.livingpop.HotFightRules;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.actor.holders.npc.AggroInfo;
import org.l2jmobius.gameserver.model.actor.holders.player.AutoPlaySettingsHolder;
import org.l2jmobius.gameserver.model.actor.instance.Chest;
import org.l2jmobius.gameserver.model.actor.instance.FeedableBeast;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.actor.instance.TamedBeast;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.type.WeaponType;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.holders.SkillHolder;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.taskmanagers.AutoPlayTaskManager;
import org.l2jmobius.gameserver.taskmanagers.AutoUseTaskManager;

/** How a field phantom hunts: targets, playstyle, mage and melee handling, servitors, spot defense, loot, rest and sleep. Bodies moved unchanged from {@link PhantomManager}; state stays in the manager. */
final class PhantomHunterDriver
{
	private final PhantomManager _mgr;

	PhantomHunterDriver(PhantomManager owner)
	{
		_mgr = owner;
	}

	/**
	 * A Living Population hunter's cubic upkeep: the cubics it knows that its cold verdict kept, at most its Cubic Mastery count
	 * ({@link PhantomServitorRules#livingCubics}), summoned the way a recruited member's are ({@link PhantomPartyManager#summonMissingCubic}), out of a fight, from the D crystals
	 * it carries (nobody tops it up). The cubics then act on their own (stock Cubic tasks).
	 * @return {@code true} if the hunter is busy with a summon this tick
	 */
	private boolean tendHunterCubics(Player phantom, PhantomData data)
	{
		if ((data.livingBotId == 0) || phantom.isCastingNow() || phantom.isInsideZone(ZoneId.PEACE))
		{
			return false;
		}
		final List<Integer> wanted = PhantomServitorRules.livingCubics(id -> (phantom.getKnownSkill(id) != null) && !data.livingSkippedSetups.contains(id), PhantomPartyManager.cubicLimit(phantom));
		if (wanted.isEmpty())
		{
			return false;
		}
		return PhantomPartyManager.summonMissingCubic(phantom, wanted, 0, phantom.isAttackingNow() || underAttack(phantom), false, id ->
		{
		}, skill ->
		{
			phantom.doCast(skill);
			return true;
		});
	}

	/**
	 * A Living Population hunter at the Beast Farm feeds a wild beast with the spice it carries, through the server's own handler (BeastSpice casts skill 2188 or
	 * 2189, FeedableBeasts grows it), {@link BeastFeeding#MAX_FEEDS_PER_BEAST} times at most per beast and never one with a real player by it. A beast that
	 * grows turns on its feeder (the script's doing); the hunt loop fights it, and a tamed one follows and buffs by the server's own TamedBeast code.
	 * shortcut: a grown beast is known as the one it raised by its turning on the bot within a few seconds of the feed, not by the script's private feed list; upgrade with a getter on FeedableBeasts.
	 * @return {@code true} if the hunter is busy casting at a beast this tick
	 */
	boolean tendBeastFeed(Player phantom, PhantomData data)
	{
		if ((data.livingBotId == 0) || phantom.isDead() || phantom.isInsideZone(ZoneId.PEACE) || (phantom.getKarma() > 0))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		if (phantom.isCastingNow())
		{
			return (now - data.beastFedAt) < 2000; // its own spice cast: the hunt loop must not retarget it
		}
		// shortcut: Crystal Spice is never bought (only the Golden Spice every stage-0 beast takes); upgrade by buying it for a bot that raises past stage 0.
		// The nearest beast it may feed now, not merely the nearest that takes a spice it holds: a closer one it may not feed (raised by
		// someone else, a real player beside it) must not hide a farther one it can.
		FeedableBeast best = null;
		Item spice = null;
		int bestFeeds = 0;
		for (FeedableBeast beast : World.getInstance().getVisibleObjectsInRange(phantom, FeedableBeast.class, 500))
		{
			final int spiceId = (beast instanceof TamedBeast) || beast.isDead() ? 0 : BeastFeeding.spiceFor(beast.getId()); // 0 for a grown beast too
			final Item held = (spiceId == 0) ? null : phantom.getInventory().getItemByItemId(spiceId);
			if ((held == null) || ((best != null) && (phantom.calculateDistance2D(beast) >= phantom.calculateDistance2D(best))))
			{
				continue;
			}
			final int feeds = (data.beastOid == beast.getObjectId()) ? data.beastFeeds : 0;
			final boolean raisedByUs = ((now - data.beastFedAt) < 8000) && (beast.getTarget() == phantom) && (Math.hypot(beast.getX() - data.beastX, beast.getY() - data.beastY) <= 50) && (phantom.getCurrentHp() >= (phantom.getMaxHp() * 0.5));
			boolean realNear = false;
			for (Player other : World.getInstance().getVisibleObjectsInRange(beast, Player.class, 900))
			{
				realNear |= (other != phantom) && !other.isBotIgnored() && (_mgr.livingBotIdOf(other) <= 0); // a real player, even on autopilot (isPhantom is true for that)
			}
			if (!BeastFeeding.feedNow(beast.getId(), feeds, raisedByUs, realNear, held.getCount()) || (!raisedByUs && phantom.isInCombat()))
			{
				continue;
			}
			best = beast;
			spice = held;
			bestFeeds = feeds;
		}
		if (best == null)
		{
			return false;
		}
		final int feeds = bestFeeds;
		final IItemHandler handler = ItemHandler.getInstance().getHandler(spice.getEtcItem());
		if (handler == null)
		{
			return false;
		}
		phantom.setTarget(best);
		if (!handler.onItemUse(phantom, spice, false))
		{
			return false;
		}
		data.beastOid = best.getObjectId();
		data.beastFeeds = feeds + 1;
		data.beastFedAt = now;
		data.beastX = best.getX();
		data.beastY = best.getY();
		LOGGER.info("LivingPopulation: " + phantom.getName() + " fed a " + best.getName() + " (stage " + BeastFeeding.stage(best.getId()) + ", feed " + data.beastFeeds + ") with " + spice.getTemplate().getName());
		return true;
	}

	/** @return whether the bot carries a pet collar, dragonflute or dragon bugle */
	static boolean hasPetItem(Player phantom)
	{
		for (int itemId : ColdLife.PET_KEPT)
		{
			if (phantom.getInventory().getItemByItemId(itemId) != null)
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Configures the auto-hunt preferences and starts the native AutoPlay + AutoUse tasks. Soulshots
	 * would be registered here too (via {@code addAutoSoulShot}) once phantoms are geared with a weapon.
	 */
	void enableAutoHunt(Player phantom, boolean mage, PhantomData data)
	{
		if (data.autopilot && (_mgr._phantoms.get(phantom.getObjectId()) != data))
		{
			return; // autopilot was turned off while a tick still held this record
		}
		final AutoPlaySettingsHolder settings = phantom.getAutoPlaySettings();
		settings.setNextTargetMode(TARGET_MODE_MONSTER);
		// Long-range search so they actively seek mobs across the zone (short range left them standing idle
		// unless a mob aggroed them - AutoPlay doesn't roam beyond its search radius). Clumping is instead
		// held down by spaced spawns + respectful hunting (below).
		settings.setShortRange(false);
		settings.setRespectfulHunting(true); // skip mobs already being fought, so phantoms don't converge on one
		// A living bot's targets come from the hunter's own pick (level window, fight cost, fewest joiners). When that pick
		// refuses everything, AutoPlay's nearest-monster scan used to hand the bot a target anyway, so a hurt bot fought on
		// instead of resting. Other phantoms keep AutoPlay's scan.
		settings.setOwnTargetScan(data.livingBotId == 0);
		settings.setPickup(true);

		// Fighters auto-attack (action id 2). Mages are pure casters: no auto-attack, so AutoPlay only picks
		// the target and AutoUse casts their nukes - the mage combat tick keeps them at casting range and
		// kites them out when they run low on MP (it does the moving AutoPlay won't do for a caster).
		// Idempotent: this runs again on every re-activation and post-kill resume, so guard against stacking
		// duplicate auto-attack actions on the same phantom.
		if (!mage && !phantom.getAutoUseSettings().getAutoActions().contains(AUTO_ATTACK_ACTION))
		{
			phantom.getAutoUseSettings().getAutoActions().add(AUTO_ATTACK_ACTION);
		}

		// Hand a field hunter's offensive casting to the shared playstyle engine (once) before the AutoUse task
		// starts, so the round-robin dump never fires a nuke in the window between start and park. Fighters cast from
		// the assign tick, mages from the mage tick. No-op for classes without a generic playstyle, or an already
		// parked hunter (see parkHunterPlaystyle).
		parkHunterPlaystyle(phantom, data);

		AutoPlayTaskManager.getInstance().startAutoPlay(phantom);
		AutoUseTaskManager.getInstance().startAutoUseTask(phantom);
	}

	/**
	 * Hands a field FIGHTER's offensive casting to the shared {@link PhantomPlaystyleEngine} when its class has a
	 * playstyle for its class role ({@link #hunterRole}), exactly as {@link PhantomPartyManager} does for recruited members: the engine's
	 * listed offensive skills (and any PANIC/LIMIT self-buffs) are pulled out of AutoUse so the native round-robin
	 * dump can't compete with the engine's paced, condition-gated decisions, while auto-attack, shots and potions
	 * stay on AutoUse (a fighter); a mage's nukes are likewise parked and driven from the mage tick instead of AutoUse.
	 * Idempotent and additive:
	 * <ul>
	 * <li>Feature off, a buddy, or a recruited member - never parked (the party manager owns recruits/buddies).</li>
	 * <li>A class with no playstyle for its role - not parked, so it stays on exactly today's AutoUse behavior.</li>
	 * <li>A low-level phantom whose listed skills are all still unlearned - parkAutoSkills self-guards and leaves
	 * AutoUse intact (so a mage still nukes via AutoUse, a fighter still auto-uses), never parked into silence.</li>
	 * <li>Already parked - a no-op (a reload re-park is handled by syncParkingIfReloaded in the combat tick).</li>
	 * </ul>
	 */
	void parkHunterPlaystyle(Player phantom, PhantomData data)
	{
		if (!FakePlayersConfig.PHANTOM_HUNTER_PLAYSTYLES || data.role.isBuddy() || data.recruited || data.playstyleParked)
		{
			return;
		}
		if ((PhantomPlaystyleData.getInstance().getPlaystyle(phantom.getPlayerClass().getId(), hunterRole(phantom)) == null) && !(FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER && PhantomPlaystyleEngine.hasBaseline(phantom)))
		{
			return; // no rotation for this class - leave it on native AutoUse (unchanged behavior)
		}
		if (data.play == null)
		{
			data.play = new PhantomPlaystyleEngine.PlayState();
			data.play.skippedSetups = data.livingSkippedSetups;
		}
		// The class's own role resolves its style (FPC-131); parkAutoSkills self-guards (leaves AutoUse intact) when
		// the playstyle can field nothing at this level, so a low-level hunter is never parked into silence.
		PhantomPlaystyleEngine.parkAutoSkills(phantom, data.play, hunterRole(phantom));
		data.playstyleParked = true;
	}

	/**
	 * Returns a field fighter's engine-parked offensive skills and self-buffs to AutoUse (the inverse of
	 * {@link #parkHunterPlaystyle}). Called on teardown and, importantly, when a friend-regular is adopted into a
	 * party - so {@link PhantomPartyManager}'s own parkAutoSkills captures the full AutoUse list, not an already
	 * emptied one. A no-op when the hunter was never parked.
	 */
	void unparkHunterPlaystyle(Player phantom, PhantomData data)
	{
		if (!data.playstyleParked || (data.play == null))
		{
			return;
		}
		PhantomPlaystyleEngine.unparkAutoSkills(phantom, data.play);
		data.playstyleParked = false;
	}

	/**
	 * The combat role a field hunter or Olympiad noble resolves its playstyle with: the one its class maps to, exactly as
	 * for a recruited member of that class. Without it the dagger and archer lines, whose playstyles are role-split
	 * because their first classes are shared, found no playstyle outside a party and fought on raw AutoUse (FPC-131).
	 * A class with only a role-less playstyle still resolves that one.
	 */
	private static String hunterRole(Player phantom)
	{
		return roleForClass(phantom.getPlayerClass()).name();
	}

	/**
	 * The playstyle state this phantom casts through on the hunter and PvP ticks. A field hunter or Olympiad noble uses
	 * its own (once {@link #parkHunterPlaystyle} has handed its AutoUse to the engine). A recruited party member uses the
	 * party manager's: its offensive AutoUse is parked into that state, so a party-defense PvP engagement driven from here
	 * must cast through it too, or the member fights with no skills at all.
	 * @return the state, or {@code null} when the engine does not drive this phantom
	 */
	static PhantomPlaystyleEngine.PlayState playStateFor(Player phantom, PhantomData data)
	{
		if (data.recruited)
		{
			return PhantomPartyManager.getInstance().playStateOf(phantom);
		}
		return data.playstyleParked ? data.play : null;
	}

	/**
	 * @return the role this phantom's playstyle resolves with: a recruited member's party role, otherwise its class role
	 */
	private static String playRole(Player phantom, PhantomData data)
	{
		if (data.recruited)
		{
			final String role = PhantomPartyManager.getInstance().roleNameOf(phantom);
			if (role != null)
			{
				return role;
			}
		}
		return hunterRole(phantom);
	}

	/**
	 * One playstyle decision for a field hunter against its claimed {@code focus}: asks the shared engine for the
	 * first listed skill whose moment has come and hand-casts it with the same guards the party uses, then restores
	 * the mob as the target so combat bookkeeping (and, for a fighter, native AutoPlay auto-attack) stays on the focus
	 * even after a self-cast. When the engine has nothing this tick a fighter is kept swinging via
	 * {@link #keepMeleeAttacking} (the melee loop is otherwise left wedged after a cast) and a mage just waits for its
	 * next listed skill. Called for fighters from the assign tick (once they own a focus) and for mages from the mage
	 * tick (once at casting range); buddies and recruited members are excluded upstream by their own ticks.
	 */
	void tryHunterPlaystyle(Player phantom, Creature focus, PhantomData data)
	{
		if ((data.livingPack > 1) && !data.recruited && focus.isMonster())
		{
			_mgr.gatherPack(phantom, focus.asMonster(), data); // AoE farming: a Living Population hunter whose cold verdict says a pack pays pulls one
		}
		final PhantomPlaystyleEngine.PlayState play = playStateFor(phantom, data);
		if (play == null)
		{
			return;
		}
		// Live off-switch: a config reload that turned the feature off hands casting straight back to AutoUse on the
		// next tick, so the previous field-hunter behavior returns without waiting for the zone to cycle or a rebuild.
		// A recruited member's skills belong to the party manager, which keeps its own playstyle switch.
		if (!data.recruited && !FakePlayersConfig.PHANTOM_HUNTER_PLAYSTYLES)
		{
			unparkHunterPlaystyle(phantom, data);
			return;
		}
		final String role = playRole(phantom, data);
		// Hot hunting 2.0 (HotSkillValue): a V2 hunter fighting a monster takes, of the damage casts its playstyle allows now, the one with the
		// best damage for the time taken, MP counted as rest time. PvP and every other phantom keep the authored order.
		play.valueOrder = focus.isMonster() && (PhantomHunterV2.on(data) || PhantomHunterV2.partyOn(data)) && HotFightRules.settings().skillValue();
		if (play.valueOrder)
		{
			// MP is priced as sitting time only for a class whose fights need it (FPC-714: a fighter never sits for MP).
			play.valueRestMp = PhantomHunterV2.mpMatters(phantom, data.mage, org.l2jmobius.gameserver.livingpop.HotFightBook.book(data.livingBotId));
		}
		// A PvP engagement just began: whatever pacing the last PvE skill left must not hold back the PvP opener
		// (Ultimate Evasion), so the first cast of the fight comes at once.
		if (data.freshEngagement)
		{
			data.freshEngagement = false;
			PhantomPlaystyleEngine.resetPacing(play);
		}
		// A recruited member keeps its party tactics in a party-defense fight: its role's MP reserve and its real party
		// healer for HEALER_READY entries. A solo phantom has no healer to wait for, so its HEALER_READY is always open.
		final PhantomPartyManager party = PhantomPartyManager.getInstance();
		final int mpReserve = data.recruited ? party.mpReserveOf(phantom, HUNTER_MP_RESERVE) : HUNTER_MP_RESERVE;
		final boolean healerReady = data.recruited ? party.healerReadyOf(phantom) : (phantom.getParty() == null);
		if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER)
		{
			PhantomPlaystyleEngine.syncParkingIfReloaded(phantom, play, role);
			PhantomCombatActions.observe(phantom, play);
			final PhantomPlaystyleEngine.CastAction action = PhantomPlaystyleEngine.choose(phantom, focus, play, healerReady, underAttack(phantom), mpReserve, role);
			PhantomCombatActions.execute(phantom, focus, play, action, !data.mage);
			hunterDbg(phantom, focus, data, "combat " + play.combat.summary() + ((action == null) ? "" : (" skill=" + action.skill.getId() + " " + action.skill.getName())));
			return;
		}
		if (phantom.isCastingNow() || phantom.isCastingSimultaneouslyNow())
		{
			hunterDbg(phantom, focus, data, "casting");
			return; // a cast is in flight; the swing resumes on a later no-cast tick
		}
		if (phantom.isSitting())
		{
			hunterDbg(phantom, focus, data, "sitting");
			return;
		}
		// Movement-locked (rooted/held) blocks repositioning and casting, but a melee can still swing where it stands,
		// so only the cast attempt is skipped - the attack-keeper below still runs (a real stun is caught by doAttack's
		// own isAttackDisabled, so it never swings early).
		if (!phantom.isMovementDisabled())
		{
			// React to a //phantom playstyle reload that added or removed this class's style before deciding.
			PhantomPlaystyleEngine.syncParkingIfReloaded(phantom, play, role);
			// healerReady and mpReserve were resolved above (party tactics for a recruit). underAttack drives PANIC self-buffs.
			PhantomPlaystyleEngine.CastAction action = PhantomPlaystyleEngine.pick(phantom, focus, play, healerReady, underAttack(phantom), mpReserve, role);
			if (action == null)
			{
				// Nothing listed fits: try the phantom's own unlisted attack skills before settling for a swing.
				action = PhantomPlaystyleEngine.pickFallback(phantom, focus, play, mpReserve);
			}
			if (action != null)
			{
				phantom.setTarget(action.target);
				phantom.doCast(action.skill);
				// Commit a once-per-target opener to the ledger only after the cast actually launched (mirrors the party)
				// - a cast the core rejected stays retryable next tick instead of being burned for the life of this target.
				// A toggle (a STANCE) finishes inside doCast; being on now is what shows that it went off.
				if (phantom.isCastingNow() || phantom.isCastingSimultaneouslyNow() || (action.skill.isToggle() && phantom.isAffectedBySkill(action.skill.getId())))
				{
					PhantomPlaystyleEngine.confirmCast(play, action);
				}
				else
				{
					PhantomPlaystyleEngine.markRejected(play, action); // refused: rest it briefly instead of retrying every tick
				}
				hunterDbg(phantom, focus, data, "cast " + action.skill.getName() + (action.target == phantom ? " (self)" : ""));
				// Restore the mob as the target so the assign claim bookkeeping (and the attack-keeper below, next tick)
				// stay on the focus after a self-cast. Creature.beginCast already snapshotted the launched cast's own
				// target, so this can't abort it.
				if (action.target != focus)
				{
					phantom.setTarget(focus);
				}
				return; // cast this tick; the swing resumes next tick via the attack-keeper
			}
		}
		// No skill cast this tick. A FIGHTER must keep swinging between skills: after a doCast the melee loop is left
		// wedged (the AI still INTENDS attack on the focus but has no swing scheduled), and native AutoPlay will not
		// relaunch it because the intention is already ATTACK. Re-arm it here. A mage does not melee - it just waits
		// for its next listed skill.
		hunterDbg(phantom, focus, data, phantom.isMovementDisabled() ? "move-locked" : "no-pick");
		if (!data.mage)
		{
			keepMeleeAttacking(phantom, focus);
		}
	}

	/**
	 * Dagger rear positioning for a field hunter, a PvP fighter or an Olympiad noble (FPC-144), the solo counterpart of the
	 * party's {@code positionRear}: steps to the target's back while it cannot turn on the dagger, so Backstab (REAR) and
	 * the rear crit bonus land by play instead of by chance. A target cannot turn while it is stunned, asleep or
	 * paralyzed, or while it fights someone else (a monster's most hated, a player's selected target). A target that has
	 * the dagger itself in its sights is fought face to face, as a real dagger would. Gives up after a few blocked steps
	 * per target (a wall at its back) rather than circling forever.
	 * @return {@code true} while stepping - the caller skips re-issuing the attack and the playstyle this tick
	 */
	boolean positionHunterRear(Player phantom, PhantomData data, Creature target)
	{
		if (!"DAGGER".equals(playRole(phantom, data)) || phantom.isCastingNow() || phantom.isMovementDisabled() || target.isMoving() || target.isDead())
		{
			return false;
		}
		if (phantom.calculateDistance2D(target) > HUNTER_REAR_RANGE)
		{
			return false; // still closing in - the normal engage walks it up first
		}
		final boolean helpless = target.isStunned() || target.isSleeping() || target.isParalyzed();
		final WorldObject busyWith = target.isAttackable() ? target.asAttackable().getMostHated() : target.getTarget();
		if (!helpless && ((busyWith == null) || (busyWith == phantom)))
		{
			return false; // it is facing us (or nobody): fight from where we stand
		}
		if (target.getObjectId() != data.rearTargetId)
		{
			data.rearTargetId = target.getObjectId();
			data.rearTries = 0;
		}
		final long now = System.currentTimeMillis();
		if (phantom.isMoving() && ((now - data.rearMoveAt) < HUNTER_REAR_GRACE_MS))
		{
			return true; // still stepping around it - let the move finish
		}
		if (phantom.isBehind(target))
		{
			data.rearTries = 0;
			return false; // already at its back - stab away
		}
		if (data.rearTries >= HUNTER_REAR_MAX_TRIES)
		{
			return false; // its back is out of reach (wall?) - fight from the front rather than orbit forever
		}
		// The target faces the way its heading points; its back is directly opposite, just outside its body.
		final double facing = (target.getHeading() * 2 * Math.PI) / 65536.0;
		final double distance = target.getTemplate().getCollisionRadius() + HUNTER_REAR_GAP;
		final Location rear = new Location(target.getX() - (int) (Math.cos(facing) * distance), target.getY() - (int) (Math.sin(facing) * distance), target.getZ());
		data.rearMoveAt = now;
		data.rearTries++;
		phantom.setTarget(target);
		phantom.setRunning();
		phantom.getAI().setIntention(Intention.MOVE_TO, GeoEngine.getInstance().getValidLocation(phantom, rear));
		return true;
	}

	/**
	 * Keeps a parked FIGHTER swinging between engine skill casts. After a {@code doCast} the melee loop is interrupted
	 * and the AI is left INTENDING attack on the focus with no swing scheduled; re-issuing
	 * {@code setIntention(ATTACK, focus)} then no-ops, because {@code CreatureAI} treats "already ATTACK on this target"
	 * as nothing to do, so the fighter stands idle taking hits until some other event disturbs its intention. This
	 * mirrors the party's ATTACK-RESUME fix ({@link PhantomPartyManager}): in that wedged state poke {@code THINK} to
	 * relaunch the swing ({@code doAttack} self-guards via {@code isAttackDisabled}, so it can never swing early - e.g.
	 * while stunned); any other case engages/retargets normally through {@code setIntention}.
	 */
	void keepMeleeAttacking(Player phantom, Creature focus)
	{
		if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER)
		{
			PhantomCombatActions.maintainAttack(phantom, focus);
			return;
		}
		if (phantom.isCastingNow() || phantom.isCastingSimultaneouslyNow())
		{
			return; // let a real cast finish; the swing resumes on a later tick
		}
		if (phantom.isAttackingNow() && (phantom.getTarget() == focus))
		{
			return; // already mid-swing on the focus - nothing to do (isAttackingNow stays true across the attack interval)
		}
		phantom.setTarget(focus);
		phantom.setRunning();
		if ((phantom.getAI().getIntention() == Intention.ATTACK) && (phantom.getAI().getAttackTarget() == focus))
		{
			phantom.getAI().notifyAction(Action.THINK); // the wedge: relaunch the interrupted swing
		}
		else
		{
			phantom.getAI().setIntention(Intention.ATTACK, focus); // fresh engage / retarget relaunches on its own
		}
	}

	/**
	 * Per-tick combat trace for one field fighter, gated on the same {@code //debug_on} toggle the party tracer uses
	 * ({@link PhantomPartyManager#DEBUG}) and throttled per phantom so a single watched hunter stays readable. Prints
	 * the state that explains a stall - distance to focus, AI intention, attacking/moving/casting flags, under-attack,
	 * HP/MP - plus what the engine decided this tick ({@code note}). Off entirely when DEBUG is off.
	 */
	void hunterDbg(Player phantom, Creature focus, PhantomData data, String note)
	{
		if (!PhantomPartyManager.DEBUG)
		{
			return;
		}
		final long now = System.currentTimeMillis();
		if (now < data.nextDbgAt)
		{
			return;
		}
		data.nextDbgAt = now + 1200;
		LOGGER.info("HUNTER '" + phantom.getName() + "' (" + phantom.getPlayerClass() + ") foc='" + focus.getName() + "' d=" + (int) phantom.calculateDistance2D(focus) + " int=" + phantom.getAI().getIntention() + " atk=" + phantom.isAttackingNow() + " mov=" + phantom.isMoving() + " cast=" + phantom.isCastingNow() + " ua=" + underAttack(phantom) + " hp=" + phantom.getCurrentHpPercent() + "% mp=" + phantom.getCurrentMpPercent() + "% -> " + note);
	}

	/**
	 * @return true if a live monster within danger range is currently targeting this phantom, or, in a player fight (an
	 *         Olympiad match, a duel, or while flagged), a live player is (feeds PANIC and UNDER_ATTACK playstyle entries)
	 */
	static boolean underAttack(Player phantom)
	{
		for (Monster monster : World.getInstance().getVisibleObjectsInRange(phantom, Monster.class, REST_DANGER_RANGE))
		{
			if (!monster.isDead() && (monster.getTarget() == phantom))
			{
				return true;
			}
		}
		if (phantom.isInOlympiadMode() || phantom.isInDuel() || (phantom.getPvpFlag() != 0))
		{
			for (Player player : World.getInstance().getVisibleObjectsInRange(phantom, Player.class, REST_DANGER_RANGE))
			{
				if (!player.isDead() && (player.getTarget() == phantom))
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Keeps awake mage phantoms at casting range of their target and kites them out when low on MP, since
	 * the native AutoPlay never moves a pure caster. Once in range the nuke is cast by the playstyle engine when the
	 * mage's class has a generic playstyle (its offensive AutoUse is parked, exactly like a party caster); a mage
	 * without a playstyle, or one too low-level to field its listed skills, keeps nuking via AutoUse instead.
	 */
	void mageCombat()
	{
		for (PhantomData data : _mgr._phantoms.values())
		{
			if (!data.mage || data.olympian || data.role.isBuddy() || data.recruited || data.dormant || data.resting || data.dispersing || data.livingIdle || (data.huntPauseUntil > 0) || (data.pvpTargetOid != 0) || (data.trainFleeUntil != 0))
			{
				continue; // buddies/recruits never auto-hunt; otherwise skip if fanning out, on a breather, resting, asleep, or PvP-engaged
			}
			final Player mage = data.player;
			try
			{
				if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER)
				{
					PhantomCombatActions.observe(mage, data.play);
				}
				if (mage.isDead() || mage.isCastingNow() || (!FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER && mage.isMovementDisabled()))
				{
					continue; // don't interrupt a cast or fight a stun
				}
				// Out of MP: a caster must NOT melee. Disengage and rest to regen; if a mob is on it, back away
				// first and rest once clear. Stop the hunt so AutoPlay doesn't re-target it while it recovers.
				if ((mage.getCurrentMpPercent() < MAGE_CAST_MP_PERCENT) && (!FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER || !(mage.getTarget() instanceof Monster active) || active.isDead() || (PhantomPlaystyleEngine.combatAvailability(mage, active, data.play, true, underAttack(mage), HUNTER_MP_RESERVE, playRole(mage, data)) == PhantomCombatPolicy.Availability.UNAVAILABLE)))
				{
					// A living caster out of mana that has backed off a few steps and is still being hit stops running: it hits back
					// with its weapon and keeps drinking (its auto potion stays on), instead of stepping away every second while the
					// monster follows and hits it to death (FPC-710).
					if ((data.livingBotId != 0) && (data.oomRetreatSteps >= OOM_RETREAT_STEPS) && isLivingUnderAttack(mage) && oomFightBack(mage, data))
					{
						continue;
					}
					// Stop the hunt so AutoPlay doesn't re-target it while it recovers.
					if (mage.isAutoPlaying())
					{
						AutoPlayTaskManager.getInstance().stopAutoPlay(mage);
						if (data.livingBotId == 0)
						{
							AutoUseTaskManager.getInstance().stopAutoUseTask(mage);
						}
					}
					mage.setTarget(null);
					if (mage.isInCombat() || isMonsterNear(mage))
					{
						retreatMage(mage); // kite away from the nearest mob; rest once safe
						data.oomRetreatSteps++;
					}
					else
					{
						data.oomRetreatSteps = 0; // clear of the fight: the next one counts its steps afresh (FPC-714)
						startRest(mage);
						data.resting = true;
					}
					continue;
				}
				data.oomRetreatSteps = 0;
				// MP back above the floor: if the OOM handling above had stopped the hunt (recovered while
				// backing off, without ever sitting), resume it now.
				if (!mage.isAutoPlaying())
				{
					enableAutoHunt(mage, true, data);
				}
				final WorldObject target = mage.getTarget();
				if (tendHunterServitor(mage, data, (target instanceof Monster) ? (Monster) target : null))
				{
					continue; // a summoner busy calling, buffing or healing its servitor
				}
				if (!(target instanceof Monster) || ((Monster) target).isDead())
				{
					continue; // AutoPlay will pick a target; nothing to position around yet
				}
				final Monster focus = (Monster) target;
				final long kiteNow = System.currentTimeMillis();
				if (kiteNow < data.kiteUntil)
				{
					continue; // still stepping back
				}
				if (PhantomHunterV2.on(data) ? mageSpacing(mage, focus, data, kiteNow) : kiteBack(mage, focus, data, kiteNow))
				{
					continue;
				}
				positionMage(mage, focus);
				// Once at casting range, drive the nuke through the engine (offensive AutoUse is parked for a mage with
				// a playstyle, same as a party caster). Out of range, positionMage is walking it in and this is skipped;
				// tryHunterPlaystyle no-ops for an unparked mage, so a no-playstyle caster keeps its AutoUse nuking.
				if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER || (mage.calculateDistance2D(focus) <= (MAGE_CAST_RANGE + MAGE_RANGE_TOLERANCE)))
				{
					tryHunterPlaystyle(mage, focus, data);
				}
			}
			catch (Exception e)
			{
				LOGGER.warning(_mgr.getClass().getSimpleName() + ": Mage combat error for " + mage.getName() + ": " + e.getMessage());
			}
		}
	}

	/**
	 * A summoner hunter's pet upkeep: calls the strongest servitor it can, gives each new one the spawn buff kit,
	 * heals and recharges it, keeps its shields up, and sends it at the owner's target.
	 * @return {@code true} if the summoner is busy with a cast this tick
	 */
	boolean tendHunterServitor(Player phantom, PhantomData data, Creature focus)
	{
		if (!phantom.getPlayerClass().isSummoner() || phantom.isDead())
		{
			return false;
		}
		final Summon pet = phantom.getSummon();
		if (phantom.isInsideZone(ZoneId.PEACE))
		{
			PhantomPartyManager.stopServitorCombat(phantom); // never send the servitor at anything inside a town
			focus = null;
		}
		if (phantom.isCastingNow())
		{
			return false;
		}
		final boolean busy = phantom.isAttackingNow() || underAttack(phantom);
		if (pet == null)
		{
			if (busy || data.livingNoPet)
			{
				return false; // a living summoner whose servitor does not pay at its spot hunts alone
			}
			PhantomPartyManager.stockServitorCrystals(phantom);
			final int summonId = PhantomServitorRules.pickSummon(id -> PhantomPartyManager.canCastSupportSkill(phantom, phantom.getKnownSkill(id), phantom));
			if (summonId == 0)
			{
				return false; // none learned yet, on reuse, or short of MP: retried next tick
			}
			if (!PhantomPartyManager.readyToCast(phantom))
			{
				return true;
			}
			phantom.setTarget(phantom);
			phantom.doCast(phantom.getKnownSkill(summonId));
			return true;
		}
		if (!pet.isServitor() || pet.isDead())
		{
			return false;
		}
		if ((data.livingBotId == 0) && (data.encounterPetBuffedOid != pet.getObjectId()))
		{
			// A field phantom's pet gets the spawn kit; a Living Population bot's pet gets only its owner's servitor buffs.
			data.encounterPetBuffedOid = pet.getObjectId();
			PhantomBuffs.applyFullBuffsToServitor(pet); // the same kit a spawned phantom gets
		}
		final Skill heal = phantom.getKnownSkill(PhantomServitorRules.SERVITOR_HEAL);
		if (PhantomServitorRules.servitorNeedsHeal(pet.getCurrentHpPercent()) && PhantomPartyManager.canCastSupportSkill(phantom, heal, pet) && PhantomPartyManager.readyToCast(phantom))
		{
			phantom.setTarget(pet);
			phantom.doCast(heal);
			return true;
		}
		if (!busy)
		{
			final Skill recharge = phantom.getKnownSkill(PhantomServitorRules.SERVITOR_RECHARGE);
			if (PhantomServitorRules.servitorNeedsRecharge(pet.getCurrentMpPercent()) && PhantomPartyManager.canCastSupportSkill(phantom, recharge, pet) && PhantomPartyManager.readyToCast(phantom))
			{
				phantom.setTarget(pet);
				phantom.doCast(recharge);
				return true;
			}
			for (int buffId : PhantomServitorRules.SERVITOR_BUFFS)
			{
				final Skill buff = phantom.getKnownSkill(buffId);
				if ((buff != null) && PhantomPartyManager.servitorBuffLands(pet, buff) && PhantomPartyManager.canCastSupportSkill(phantom, buff, pet) && PhantomPartyManager.readyToCast(phantom))
				{
					phantom.setTarget(pet);
					phantom.doCast(buff);
					return true;
				}
			}
		}
		if ((focus != null) && !focus.isDead() && !focus.isInsideZone(ZoneId.PEACE))
		{
			commandPetAttack(phantom, data, focus, false);
		}
		return false;
	}

	/**
	 * Holds a mage within casting range so AutoUse can nuke. Walks IN when out of range; once inside range it stands
	 * and casts and does not back off as the mob closes. The bounded step back between casts lives in {@link #kiteBack}
	 * (a few steps per monster, so it cannot kite indefinitely into fresh spawns). (Out-of-MP break-off lives in
	 * {@link #mageCombat} via {@link #retreatMage}.)
	 */
	void positionMage(Player mage, Creature target)
	{
		if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER)
		{
			final PhantomData data = _mgr._phantoms.get(mage.getObjectId());
			final PhantomPlaystyleEngine.PlayState play = (data == null) ? null : playStateFor(mage, data);
			final int reach = PhantomCombatActions.casterReach(mage, play, (data == null) ? null : playRole(mage, data), MAGE_CAST_RANGE);
			PhantomCombatActions.approachCaster(mage, target, reach, 0);
			return;
		}
		double dx = mage.getX() - target.getX();
		double dy = mage.getY() - target.getY();
		double distance = Math.hypot(dx, dy);
		if (distance <= (MAGE_CAST_RANGE + MAGE_RANGE_TOLERANCE))
		{
			return; // within casting range - stand and cast; never back off just because it closed in
		}
		if (distance < 1)
		{
			distance = 1;
		}
		// Too far to cast: close the gap to a point MAGE_CAST_RANGE units from the target, on the line toward the mage.
		final int standX = target.getX() + (int) ((dx / distance) * MAGE_CAST_RANGE);
		final int standY = target.getY() + (int) ((dy / distance) * MAGE_CAST_RANGE);
		final Location destination = GeoEngine.getInstance().getValidLocation(mage, new Location(standX, standY, mage.getZ()));
		mage.setRunning();
		mage.getAI().setIntention(Intention.MOVE_TO, destination);
	}

	/**
	 * Gains distance between casts: a hunter mage with its target in its face steps back, so the monster has to run to it again
	 * and the mage casts while it comes. Bounded so it cannot kite indefinitely into fresh spawns: a few steps per monster, a
	 * pause between them, never toward other monsters, and never into a wall.
	 * @return {@code true} if the mage started stepping back
	 */
	private boolean kiteBack(Player mage, Monster focus, PhantomData data, long now)
	{
		return kiteBack(mage, focus, data, now, KITE_STEP, false, KITE_TRIGGER_RANGE, KITE_MAX_STEPS);
	}

	/**
	 * Hot hunting 2.0, a solo V2 caster (FPC-771): kites like a bow user. When a melee monster it outruns closes in, it steps back toward
	 * its casting reach less {@link PhantomPartyManager#ARCHER_RANGE_MARGIN}, more steps against a clearly slower monster
	 * ({@link HotFightRules#kiteSteps}), along a path geodata allows. A monster as fast as it, or one that shoots or casts, gets no steps.
	 * @return {@code true} while it steps back (the caller casts nothing this tick: a cast would stop the move)
	 */
	private boolean mageSpacing(Player mage, Monster focus, PhantomData data, long now)
	{
		if (focus.getPhysicalAttackRange() > ARCHER_MELEE_REACH)
		{
			return false; // a monster that shoots or casts: no room to win by stepping back
		}
		final int steps = HotFightRules.kiteSteps(mage.getStat().getRunSpeed(), focus.getStat().getRunSpeed());
		if (steps <= 0)
		{
			return false; // it would catch the mage while it steps: cast instead
		}
		final PhantomPlaystyleEngine.PlayState play = playStateFor(mage, data);
		final int reach = PhantomCombatActions.casterReach(mage, play, playRole(mage, data), MAGE_CAST_RANGE);
		final int step = HotFightRules.archerStep(mage.calculateDistance2D(focus), reach, PhantomPartyManager.ARCHER_RANGE_MARGIN, KITE_STEP);
		if ((step <= 0) || !kiteBack(mage, focus, data, now, step, true, HotFightRules.archerTrigger(reach, PhantomPartyManager.ARCHER_RANGE_MARGIN), steps))
		{
			return false;
		}
		if (data.kiteSteps == 1)
		{
			HotDecisionLog.note(mage.getName(), mage.getLevel(), HotDecisionLog.Event.STEP_BACK, focus.getName() + " closed in, steps back " + step + " (up to " + steps + " steps)");
		}
		return true;
	}

	/**
	 * Hot hunting 2.0, a solo V2 bow user: when a melee monster closes in on it, it steps back to its bow's reach less
	 * {@link PhantomPartyManager#ARCHER_RANGE_MARGIN} (the party archer's margin), by the mage's step back rules: at most
	 * {@link #KITE_MAX_STEPS} steps per monster with a pause between them, never toward another monster, along a path geodata allows.
	 * @return {@code true} while it steps back (the caller casts nothing this tick: a cast would stop the move)
	 */
	private boolean archerSpacing(Player archer, Monster focus, PhantomData data)
	{
		if ((archer.getParty() != null) || !PhantomHunterV2.on(data) || (archer.getActiveWeaponItem() == null) || (archer.getActiveWeaponItem().getItemType() != WeaponType.BOW))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		if (now < data.kiteUntil)
		{
			return true; // still stepping back
		}
		if (focus.getPhysicalAttackRange() > ARCHER_MELEE_REACH)
		{
			return false; // a monster that shoots or casts: no room to win by stepping back
		}
		if (archer.isCastingNow() || archer.isAttackingNow())
		{
			return false; // a shot or a cast under way is not thrown away for a step (FPC-714)
		}
		final int steps = HotFightRules.kiteSteps(archer.getStat().getRunSpeed(), focus.getStat().getRunSpeed());
		if (steps <= 0)
		{
			return false; // FPC-771: a monster as fast as it catches it while it steps: it keeps shooting
		}
		final int reach = archer.getPhysicalAttackRange();
		final int step = HotFightRules.archerStep(archer.calculateDistance2D(focus), reach, PhantomPartyManager.ARCHER_RANGE_MARGIN, KITE_STEP);
		if ((step <= 0) || !kiteBack(archer, focus, data, now, step, true, HotFightRules.archerTrigger(reach, PhantomPartyManager.ARCHER_RANGE_MARGIN), steps))
		{
			return false;
		}
		if (data.kiteSteps == 1)
		{
			HotDecisionLog.note(archer.getName(), archer.getLevel(), HotDecisionLog.Event.STEP_BACK, focus.getName() + " closed in, steps back " + step);
		}
		return true;
	}

	/**
	 * One bounded step back from {@code focus}.
	 * @param step how far
	 * @param pathChecked whether the whole path must be clear in geodata (not only the end point valid)
	 * @param maxSteps steps back allowed against this monster
	 */
	private boolean kiteBack(Player mage, Monster focus, PhantomData data, long now, int step, boolean pathChecked, int trigger, int maxSteps)
	{
		if ((now < data.nextKiteAt) || (mage.calculateDistance2D(focus) > trigger) || (focus.getTarget() != mage))
		{
			return false;
		}
		if (data.kiteOid != focus.getObjectId())
		{
			data.kiteOid = focus.getObjectId();
			data.kiteSteps = 0;
		}
		if (data.kiteSteps >= maxSteps)
		{
			return false; // stand and cast: it has been given its room
		}
		double dx = mage.getX() - focus.getX();
		double dy = mage.getY() - focus.getY();
		final double length = Math.max(1, Math.hypot(dx, dy));
		dx /= length;
		dy /= length;
		final Location destination = GeoEngine.getInstance().getValidLocation(mage, new Location(mage.getX() + (int) (dx * step), mage.getY() + (int) (dy * step), mage.getZ()));
		if (Math.hypot(destination.getX() - mage.getX(), destination.getY() - mage.getY()) < (step / 2))
		{
			return false; // a wall behind it: no room to give
		}
		if (pathChecked && !GeoEngine.getInstance().canMoveToTarget(mage.getX(), mage.getY(), mage.getZ(), destination.getX(), destination.getY(), destination.getZ(), mage.getInstanceId()))
		{
			return false; // no straight path back
		}
		for (Monster other : World.getInstance().getVisibleObjectsInRange(mage, Monster.class, KITE_STEP * 3))
		{
			if ((other != focus) && !other.isDead() && !isPhantomForbiddenTarget(other) && (Math.hypot(other.getX() - destination.getX(), other.getY() - destination.getY()) < KITE_CLEARANCE))
			{
				return false; // it would back into another monster
			}
			if (pathChecked && (other != focus) && !other.isDead() && other.isAggressive() && (other.getTarget() != mage) && (Math.abs(other.getZ() - mage.getZ()) <= OTHER_FLOOR_Z) && (HotFightRules.segmentDistance(mage.getX(), mage.getY(), destination.getX(), destination.getY(), other.getX(), other.getY()) < (other.getAggroRange() + 100)))
			{
				return false; // its way back crosses another monster's aggro (FPC-714)
			}
		}
		data.kiteSteps++;
		data.nextKiteAt = now + KITE_PAUSE;
		data.kiteUntil = now + KITE_MOVE_MS;
		mage.setRunning();
		mage.getAI().setIntention(Intention.MOVE_TO, destination);
		return true;
	}

	/**
	 * An out of mana living caster that could not get away: it turns on the nearest monster hitting it and swings its weapon, with its
	 * auto potion on. Once nothing hits it, the out of mana branch sits it down to rest as before. It looks as far as "under attack" does
	 * (FPC-714: it looked only within 700 for an attacker seen within 1500).
	 * @return whether it found the monster to fight back
	 */
	private boolean oomFightBack(Player mage, PhantomData data)
	{
		Monster attacker = null;
		double best = Double.MAX_VALUE;
		for (Monster monster : World.getInstance().getVisibleObjectsInRange(mage, Monster.class, LIVING_ATTACKER_RANGE))
		{
			if (!monster.isDead() && (monster.getTarget() == mage) && monster.isAutoAttackable(mage))
			{
				final double distance = mage.calculateDistance2D(monster);
				if (distance < best)
				{
					best = distance;
					attacker = monster;
				}
			}
		}
		if (attacker == null)
		{
			return false; // nothing found hitting it after all: it backs off as before
		}
		AutoUseTaskManager.getInstance().startAutoUseTask(mage);
		if ((mage.getTarget() != attacker) || (mage.getAI().getIntention() != Intention.ATTACK))
		{
			if (mage.getTarget() != attacker)
			{
				HotDecisionLog.note(mage.getName(), mage.getLevel(), HotDecisionLog.Event.OOM_FIGHT, attacker.getName() + ", HP " + Math.round(mage.getCurrentHpPercent()) + "%, MP " + Math.round(mage.getCurrentMpPercent()) + "%");
			}
			mage.setTarget(attacker);
			mage.getAI().setIntention(Intention.ATTACK, attacker);
		}
		return true;
	}

	/** Kites a mage one short step directly away from the nearest mob so it can break off and rest when OOM. */
	private void retreatMage(Player mage)
	{
		Monster nearest = null;
		double best = Double.MAX_VALUE;
		for (Monster monster : World.getInstance().getVisibleObjectsInRange(mage, Monster.class, REST_DANGER_RANGE))
		{
			if (monster.isDead())
			{
				continue;
			}
			final double distance = mage.calculateDistance2D(monster);
			if (distance < best)
			{
				best = distance;
				nearest = monster;
			}
		}
		if (nearest == null)
		{
			return;
		}
		double dx = mage.getX() - nearest.getX();
		double dy = mage.getY() - nearest.getY();
		double length = Math.hypot(dx, dy);
		if (length < 1)
		{
			dx = 1;
			dy = 0;
			length = 1;
		}
		final int x = mage.getX() + (int) ((dx / length) * 300);
		final int y = mage.getY() + (int) ((dy / length) * 300);
		final Location destination = GeoEngine.getInstance().getValidLocation(mage, new Location(x, y, mage.getZ()));
		mage.setRunning();
		mage.getAI().setIntention(Intention.MOVE_TO, destination);
	}
	private static final String[] SPOT_YIELD_LINES =
	{
		"fine, fine, i'll go",
		"ok ok, it's yours. moving on",
		"not worth it, i'll find another spot",
		"alright, leaving"
	};

	/** @return a currently eligible real player with positive native damage against this monster. */
	private Player realPlayerOn(Player phantom, Monster monster, long now)
	{
		for (Map.Entry<Creature, AggroInfo> entry : monster.getAggroList().entrySet())
		{
			final Creature attacker = entry.getKey();
			if (attacker.isPlayer() && (entry.getValue().getDamage() > 0) && _mgr.spotOffender(phantom, attacker.asPlayer(), now))
			{
				return attacker.asPlayer();
			}
		}
		return null;
	}

	static void resetSpotEngagement(PhantomData data)
	{
		data.spotEngagedMonster = null;
		data.spotEngagedDamage = null;
		data.spotEngagedAt = 0;
	}

	/** All claim changes invalidate earlier theft evidence, including dropping and reclaiming the same mob. */
	static void setClaimedMob(PhantomData data, int objectId)
	{
		synchronized (data)
		{
			if (data.claimedOid != objectId)
			{
				resetSpotEngagement(data);
			}
			data.claimedOid = objectId;
		}
	}

	static void resetSpotObservation(PhantomData data)
	{
		data.spotScoreAt = 0;
		data.spotCrowding.clear();
		data.spotAttackAt = 0;
		data.spotWarnedOid = 0;
		resetSpotEngagement(data);
	}

	/** Reloading either off switch forgets all grievances, even for actors skipped by the normal PvP driver. */
	static void clearSpotDefenseState(PhantomData data)
	{
		synchronized (data)
		{
			resetSpotObservation(data);
			data.spotScores.clear();
			data.spotNextAt = 0;
			data.spotWarnNextAt = 0;
			data.spotCooldownUntil = 0;
			data.spotStealOid = 0;
		}
	}

	void noteKillStealLocked(PhantomData data, Monster monster, long now)
	{
		if (!PhantomPvpManager.pvpEnabled() || !FakePlayersConfig.PHANTOM_PVP_SPOT_DEFENSE)
		{
			clearSpotDefenseState(data);
			return;
		}
		if (!PhantomPvpManager.pvpEnabled() || !FakePlayersConfig.PHANTOM_PVP_SPOT_DEFENSE || data.resting || data.dormant || data.dispersing || data.recruited || data.role.isBuddy() || data.olympian || data.encounterActor || (data.pvpTargetOid != 0) || (now < data.spotCooldownUntil) || (data.claimedOid != monster.getObjectId()) || (data.spotStealOid == monster.getObjectId()))
		{
			return;
		}
		final AggroInfo hunterDamage = monster.getAggroList().get(data.player);
		if ((data.spotEngagedMonster != monster) || (data.spotEngagedDamage != hunterDamage) || (hunterDamage == null) || (hunterDamage.getDamage() <= 0) || (now <= data.spotEngagedAt) || ((now - data.spotEngagedAt) > (3 * DECONFLICT_INTERVAL)))
		{
			return; // an internal reservation or unordered damage totals are not evidence of a stolen pull
		}
		final Player thief = realPlayerOn(data.player, monster, now);
		if (thief == null)
		{
			return;
		}
		data.spotStealOid = monster.getObjectId();
		data.spotScores.merge(thief.getObjectId(), FakePlayersConfig.PHANTOM_PVP_SPOT_STEAL_POINTS, Double::sum);
	}

	/**
	 * Spot defense: a hunter that a player keeps annoying (stolen kills, hunting right on top of it) complains, warns,
	 * then attacks. How much it takes depends on the hunter's temper.
	 */
	void spotDefense(Player phantom, PhantomData data, long now)
	{
		synchronized (data)
		{
			spotDefenseLocked(phantom, data, now);
		}
	}

	private void spotDefenseLocked(Player phantom, PhantomData data, long now)
	{
		if (!PhantomPvpManager.pvpEnabled() || !FakePlayersConfig.PHANTOM_PVP_SPOT_DEFENSE)
		{
			clearSpotDefenseState(data);
			return;
		}
		if (!PhantomPvpManager.pvpEnabled() || !FakePlayersConfig.PHANTOM_PVP_SPOT_DEFENSE || data.resting || data.dormant || data.dispersing || data.recruited || data.role.isBuddy() || data.olympian || data.encounterActor || (data.pvpTargetOid != 0) || phantom.isDead() || phantom.isInsideZone(ZoneId.PEACE) || phantom.isInsideZone(ZoneId.NO_PVP) || (now < data.spotCooldownUntil))
		{
			resetSpotObservation(data);
			return;
		}
		if (now < data.spotNextAt)
		{
			return;
		}
		data.spotNextAt = now + 2000;
		if (data.spotTemper == null)
		{
			data.spotTemper = PhantomSpotRules.rollTemper(Rnd.get(100), FakePlayersConfig.PHANTOM_PVP_SPOT_HOT_PERCENT, FakePlayersConfig.PHANTOM_PVP_SPOT_NORMAL_PERCENT);
		}
		final long gap = now - data.spotScoreAt;
		// Only adjacent observed samples count. PvP, dormancy and disabled ticks leave gaps.
		final long elapsed = ((data.spotScoreAt != 0) && (gap >= 0) && (gap <= 4000)) ? gap : 0;
		if (elapsed == 0)
		{
			data.spotAttackAt = 0;
			data.spotWarnedOid = 0;
		}
		data.spotScoreAt = now;
		final Set<Integer> crowding = new HashSet<>();
		Player worst = null;
		for (Player p : World.getInstance().getVisibleObjectsInRange(phantom, Player.class, FakePlayersConfig.PHANTOM_PVP_SPOT_RADIUS))
		{
			if (_mgr.spotOffender(phantom, p, now) && (p.isAttackingNow() || ((p.getTarget() instanceof Monster) && p.isInCombat())))
			{
				crowding.add(p.getObjectId());
				if (data.spotCrowding.contains(p.getObjectId()) && (elapsed > 0))
				{
					data.spotScores.merge(p.getObjectId(), PhantomSpotRules.crowd(0, elapsed), Double::sum);
				}
			}
		}
		data.spotCrowding.clear();
		data.spotCrowding.addAll(crowding);
		final double limit = PhantomSpotRules.thresholdFor(data.spotTemper, FakePlayersConfig.PHANTOM_PVP_SPOT_HOT_LIMIT, FakePlayersConfig.PHANTOM_PVP_SPOT_NORMAL_LIMIT, FakePlayersConfig.PHANTOM_PVP_SPOT_PATIENT_LIMIT);
		double worstScore = 0;
		final Iterator<Map.Entry<Integer, Double>> it = data.spotScores.entrySet().iterator();
		while (it.hasNext())
		{
			final Map.Entry<Integer, Double> e = it.next();
			final Player p = World.getInstance().getPlayer(e.getKey());
			if ((p == null) || !_mgr.spotOffender(phantom, p, now))
			{
				it.remove(); // protected/offline players cannot retain hidden actionable grievances
				continue;
			}
			if (!crowding.contains(e.getKey()))
			{
				e.setValue(PhantomSpotRules.fade(e.getValue(), elapsed)); // not offending right now: cools down
			}
			if (e.getValue() <= 0)
			{
				it.remove();
				continue;
			}
			if ((p != null) && (e.getValue() > worstScore) && _mgr.spotOffender(phantom, p, now) && (phantom.calculateDistance2D(p) <= (FakePlayersConfig.PHANTOM_PVP_SPOT_RADIUS * 1.5)))
			{
				worstScore = e.getValue();
				worst = p;
			}
		}
		if ((worst == null) || (worstScore < PhantomSpotRules.warnAt(limit)))
		{
			data.spotAttackAt = 0; // calmed down, or the player is gone
			data.spotWarnedOid = 0;
			return;
		}
		if (worstScore < limit)
		{
			data.spotAttackAt = 0;
			data.spotWarnedOid = 0;
			if (now >= data.spotWarnNextAt)
			{
				data.spotWarnNextAt = now + 120_000L;
				sayNearby(phantom, SPOT_WARN_LINES);
			}
			return;
		}
		if ((data.spotAttackAt == 0) || (data.spotWarnedOid != worst.getObjectId()))
		{
			data.spotWarnedOid = worst.getObjectId();
			data.spotAttackAt = now + ((data.spotTemper == PhantomSpotRules.Temper.HOT) ? 3000 : 6000);
			sayNearby(phantom, SPOT_ULTIMATUM_LINES);
			return;
		}
		if (now < data.spotAttackAt)
		{
			return;
		}
		data.spotAttackAt = 0;
		data.spotWarnedOid = 0;
		data.spotScores.clear();
		data.spotCrowding.clear();
		data.spotScoreAt = 0;
		final long cooldownMs = FakePlayersConfig.PHANTOM_PVP_SPOT_COOLDOWN_SECONDS * 1000L;
		data.spotCooldownUntil = now + cooldownMs;
		final boolean attackable = worst.isAutoAttackable(phantom);
		boolean botFights = false;
		if (_mgr.livingBotIdOf(worst) > 0)
		{
			// Another bot: it answers the ultimatum. It leaves (and moves on to another spot), or it fights back (stronger, or either is PvP-minded).
			final Boolean fights = LivingPopulationManager.getInstance().answerSpotDispute(_mgr.livingBotIdOf(phantom), _mgr.livingBotIdOf(worst));
			if (fights == null)
			{
				return; // disputes are off, or one of the two just went cold: dropped, nothing marked
			}
			if (!fights)
			{
				sayNearby(worst, SPOT_YIELD_LINES);
				return;
			}
			botFights = true;
		}
		// A clean white farmer can be warned and challenged, but never gains a forced PvP exception.
		final boolean realFight = attackable && (botFights || PhantomSpotRules.realFight(Rnd.get(100), FakePlayersConfig.PHANTOM_PVP_SPOT_FIGHT_PERCENT));
		if (!realFight)
		{
			if (PhantomPvpManager.duelsEnabled() && phantom.canDuel() && worst.canDuel() && !phantom.isProcessingRequest() && !worst.isProcessingRequest() && armDuel(data, worst, DUEL_APPROACH))
			{
				_mgr._duelTargetCooldownUntil.put(worst.getObjectId(), now + DUEL_TARGET_COOLDOWN_MS);
			}
			// The selected duel is authoritative. An unavailable challenge never becomes ordinary PvP.
			return;
		}
		// Hitting a player who is neither flagged nor red flags the bot: not beside a town guard. Only this unprovoked start asks (self-defense and
		// defending clan or party are never held back); it runs once per spot cooldown, so the scan and the note cannot repeat every tick.
		if (FlagTrainRules.settings().avoidGuards() && !FlagTrainRules.mayFlagHere((worst.getPvpFlag() != 0) || (worst.getKarma() > 0), PhantomPvpDriver.guardNear(phantom)))
		{
			if (data.livingBotId != 0)
			{
				data.livingNote.set("Would have fought " + worst.getName() + " over the spot but that would flag it beside a guard, so it left it");
			}
			return;
		}
		_mgr._pvpVictimCooldownUntil.put(worst.getObjectId(), now + cooldownMs);
		_mgr.beginPvp(phantom, data, worst, now);
	}

	void assignTargets()
	{
		final long now = System.currentTimeMillis();
		final Map<Integer, Player> owner = new HashMap<>();
		final List<PhantomData> needsTarget = new ArrayList<>();

		// Pass 1: keep valid targets, resolve collisions, detect kills, manage breathers and rest-on-threat.
		for (PhantomData data : _mgr._phantoms.values())
		{
			final Player phantom = data.player;
			try
			{
				if (data.olympian || data.role.isBuddy() || data.recruited || data.dormant || data.dispersing || data.livingIdle || phantom.isDead())
				{
					continue; // Olympiad nobles, buddies, recruited party members and traveling living bots are not part of the hunt/deconflict
				}
				if ((data.livingRaidPhase != 0) && raidLead(phantom, data, now))
				{
					continue; // the leader of a live raid party (HotRaids): it holds at the boss or fights it, never hunts the spot
				}
				if ((data.play != null) && PhantomClassRecovery.tick(phantom, data.play,
					FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER && (data.huntPauseUntil == 0) && (data.pvpTargetOid == 0) && !phantom.isInCombat() && !hasLiveMonsterTarget(phantom) && !isMonsterNear(phantom)))
				{
					data.classRecovering = true;
					AutoPlayTaskManager.getInstance().stopAutoPlay(phantom);
					continue;
				}
				if (data.classRecovering)
				{
					data.classRecovering = false;
					if (data.pvpTargetOid == 0)
					{
						enableAutoHunt(phantom, data.mage, data);
					}
				}

				// PvP owns this phantom this tick: the pvpCombat tick has it engaged with (or fleeing from) a player.
				// Leave its target and intention alone so the hunt loop does not yank it back onto a monster.
				if (data.pvpTargetOid != 0)
				{
					continue;
				}

				// A train of monsters it did not pull: it fights if it can win, else runs or escapes.
				if ((data.livingBotId != 0) && _mgr.livingTrainReaction(phantom, data, now))
				{
					continue;
				}

				// Resting phantom that just came under threat: stand now, don't wait for the 5s supervise tick. A living bot
				// stands only when something is going for it: a monster merely walking by (any within 700) used to stand it up
				// again and again, so in a busy spot it never finished resting.
				if (data.resting)
				{
					if (phantom.isInCombat() || ((data.livingBotId != 0) ? isLivingUnderAttack(phantom) : isMonsterNear(phantom)))
					{
						endRest(phantom);
						data.resting = false;
						needsTarget.add(data);
					}
					continue;
				}

				if (chestBusy(phantom, data, now))
				{
					continue; // a Living Population hunter opening a treasure box: the hunt must not take the box for a monster
				}
				if (tendHunterCubics(phantom, data))
				{
					continue; // a Living Population hunter busy summoning a cubic
				}

				if (tendBeastFeed(phantom, data))
				{
					continue; // a Living Population hunter busy feeding a Beast Farm beast
				}

				// Post-kill breather + looting: a fighter is already on the corpse; a mage was sent to walk to it.
				// Collect the drops here (adena + items) rather than relying on the native AutoPlay pickup, which is
				// starved because the hunt loop re-assigns a target the instant the breather ends. Resume the hunt once
				// the minimum pause has elapsed and there is nothing left to collect (nor a mage still en route), or
				// when the hard loot cap is hit.
				if (data.huntPauseUntil > 0)
				{
					if ((data.livingBotId != 0) && isLivingUnderAttack(phantom))
					{
						// Hit while looting: the window ends at once and the attacker is fought, instead of standing on the drops
						// taking hits for up to the whole loot cap (FPC-709). The drops wait for the next window.
						data.huntPauseUntil = 0;
						enableAutoHunt(phantom, data.mage, data);
						needsTarget.add(data);
						HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.LOOT_HIT, "HP " + Math.round(phantom.getCurrentHpPercent()) + "%");
						continue;
					}
					if ((now < data.lootCapAt) && (harvestCorpse(phantom, data, now) || sweepFieldCorpses(phantom, data)))
					{
						continue; // corpse work owns the same bounded post-kill window before pickup or a fresh pull
					}
					final boolean enRoute = data.mage && ((data.lastMobX != 0) || (data.lastMobY != 0)) && (Math.hypot(phantom.getX() - data.lastMobX, phantom.getY() - data.lastMobY) > LOOT_WALK_RANGE);
					final boolean looting = grabLoot(phantom, data);
					if (((!enRoute && !looting && (now >= data.huntPauseUntil)) || (now >= data.lootCapAt)) && ((_mgr.autopilotPartyWait(data) == null) || ((data.partyRecoverOid == 0) && (now >= (data.lootCapAt + AUTOPILOT_PARTY_MAX_WAIT_MS)))))
					{
						data.huntPauseUntil = 0;
						enableAutoHunt(phantom, data.mage, data);
						needsTarget.add(data);
					}
					continue;
				}

				final WorldObject target = phantom.getTarget();
				final boolean liveMonster = (target instanceof Monster) && !((Monster) target).isDead();

				// Did we lose the mob we owned? If it died, take a breather; if merely lost, re-acquire at once.
				if ((data.claimedOid != 0) && (!liveMonster || (((Monster) target).getObjectId() != data.claimedOid)))
				{
					final WorldObject claimed = World.getInstance().findObject(data.claimedOid);
					final boolean killed = (claimed == null) || ((claimed instanceof Monster) && ((Monster) claimed).isDead());
					setClaimedMob(data, 0);
					if (killed)
					{
						beginHuntPause(phantom, data, now);
						continue;
					}
				}

				// A kill it never claimed (the stock auto hunt picked the monster between ticks, or it hit a mob another
				// hunter owned): still take the breather and pick up the drops, which used to stay on the ground (skipping
				// adena report). Drop protection keeps it off drops that are not its own.
				if ((target instanceof Monster) && ((Monster) target).isDead() && (phantom.calculateDistance2D(target) <= LOOT_SCAN_RANGE * 3))
				{
					data.lastMobX = target.getX();
					data.lastMobY = target.getY();
					beginHuntPause(phantom, data, now);
					continue;
				}
				if (!liveMonster)
				{
					needsTarget.add(data);
					continue;
				}
				final Monster monster = (Monster) target;
				// Always defer to a real player fighting this monster.
				if (isContestedByPlayer(monster, phantom))
				{
					_mgr.noteKillSteal(data, monster, System.currentTimeMillis());
					yieldTarget(phantom);
					setClaimedMob(data, 0);
					needsTarget.add(data);
					continue;
				}
				_mgr.observeSpotEngagement(data, monster, now);
				// Retaliation: turn on a mob that is attacking this hunter while it IGNORES it - typically an add that
				// jumped the hunter while it was running to a not-yet-engaged target. Only when the current focus is
				// NOT itself already fighting the hunter: once the hunter is trading blows with a mob, a second mob
				// also on it is not a reason to keep flipping targets (that ping-pongs forever between two attackers,
				// since each becomes the other's "attacker" the moment it stops being the focus). The switch also
				// respects the anti-thrash cooldown and never abandons a near-kill. It goes through the same yield +
				// owner-claim path as normal hunting, so mob spread and player deference are preserved; fighters engage
				// now, a mage just takes the target (its tick positions and nukes it).
				// A focus that is already on the hunter is also left for an aggressive attacker: the mob that came for it goes first,
				// the one it pulled second. That switch only ever runs from a non-aggressive focus to an aggressive attacker, so it
				// cannot flip back and forth.
				final boolean focusOnMe = monster.getTarget() == phantom;
				if (FakePlayersConfig.PHANTOM_HUNTER_RETALIATE && (!focusOnMe || !monster.isAggressive()) && (now >= data.nextRetargetAt) && (monster.getCurrentHpPercent() > RETALIATE_NEAR_KILL_PERCENT))
				{
					final Monster attacker = nearestAttacker(phantom, owner, monster, focusOnMe);
					if (attacker != null)
					{
						yieldTarget(phantom); // drop the old focus (it was not yet claimed by us this tick)
						final int attackerId = attacker.getObjectId();
						owner.put(attackerId, phantom);
						setClaimedMob(data, attackerId);
						data.nextRetargetAt = now + RETARGET_COOLDOWN;
						data.lastMobX = attacker.getX();
						data.lastMobY = attacker.getY();
						phantom.setTarget(attacker);
						if (!data.mage)
						{
							phantom.getAI().setIntention(Intention.ATTACK, attacker);
						}
						continue; // switched; the next tick (or the mage tick) drives combat on the new target
					}
				}
				// Remember where the mob is, so a caster can walk to its drop after the kill (loot is at the
				// corpse, well outside a mage's cast-range pickup radius).
				data.lastMobX = monster.getX();
				data.lastMobY = monster.getY();
				final int id = monster.getObjectId();
				final Player cur = owner.get(id);
				if (cur == null)
				{
					owner.put(id, phantom);
					setClaimedMob(data, id);
				}
				else if (keepsContestedMob(phantom, cur, monster))
				{
					// This phantom is already fighting it (or, when both or neither are, is closer): it keeps the mob,
					// the previous owner is bumped to re-acquire.
					yieldTarget(cur);
					final PhantomData curData = _mgr._phantoms.get(cur.getObjectId());
					if (curData != null)
					{
						setClaimedMob(curData, 0);
						needsTarget.add(curData);
					}
					owner.put(id, phantom);
					setClaimedMob(data, id);
				}
				else
				{
					yieldTarget(phantom);
					setClaimedMob(data, 0);
					needsTarget.add(data);
				}
				// A field fighter that owns this live focus drives its class playstyle from here (paced by the
				// engine, so the 1s tick does not machine-gun). Mages cast from the mage tick instead (positioning
				// first); a phantom that just yielded (claimedOid 0) is skipped - it re-acquires in pass 2 first.
				if ((data.claimedOid == id) && trySow(phantom, data, monster))
				{
					continue; // the Sowing cast owns this tick
				}
				if (!data.mage && (data.claimedOid == id) && !positionHunterRear(phantom, data, monster) && !archerSpacing(phantom, monster, data))
				{
					tryHunterPlaystyle(phantom, monster, data);
				}
			}
			catch (Exception e)
			{
				LOGGER.warning(_mgr.getClass().getSimpleName() + ": Assign(pass1) error for " + phantom.getName() + ": " + e.getMessage());
			}
		}

		// Pass 2: hand each idle phantom the nearest free, unclaimed monster so they spread over the spawn.
		for (PhantomData data : needsTarget)
		{
			final Player phantom = data.player;
			try
			{
				if (data.dormant || data.dispersing || data.resting || (data.huntPauseUntil > 0) || phantom.isDead())
				{
					continue;
				}
				if (autoPlayWillLoot(phantom))
				{
					continue; // let AutoPlay finish picking up (e.g. a party member's drops); a new target here made the two fight every tick
				}
				// A mob already on it comes first: the free-monster pick weighs level, path, home and whether the fight is
				// winnable at its current HP, so a hurt bot used to judge the mob hitting it a lost fight and stand there until
				// it died (FPC-405). It fights back whatever those say; only a real player's kill is still left alone.
				// FPC-731: a V2 caster out of MP takes no target here; the mage tick backs it off and, still hit after a few steps, fights back
				// itself (FPC-710). A target handed here every second undid that retreat and walked it back into the fight.
				final boolean dryCaster = PhantomHunterV2.on(data) && PhantomHunterV2.dry(phantom, data);
				if (dryCaster && FakePlayersConfig.PHANTOM_HUNTER_RETALIATE)
				{
					// FPC-789: a V2 caster out of MP with a monster on it runs when it is faster (it refused that monster for MP and stood there
					// until it died: 103 of 490 deaths in the 2026-12-22 log came right after a refusal); a slower one is left to the mage tick.
					final Monster attacker = nearestAttacker(phantom, owner, null, false);
					if ((attacker != null) && HotFightRules.outruns(phantom.getStat().getRunSpeed(), attacker.getStat().getRunSpeed()) && _mgr.livingRetreat(phantom, data, now))
					{
						HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.RUN, attacker.getName() + ", out of MP");
						continue;
					}
				}
				Monster mob = (FakePlayersConfig.PHANTOM_HUNTER_RETALIATE && !dryCaster) ? nearestAttacker(phantom, owner, null, false) : null;
				if ((mob == null) && tryOpenChest(phantom, data))
				{
					continue; // it goes to a treasure box with a key before the next monster
				}
				if (mob == null)
				{
					mob = nearestFreeMonster(phantom, owner);
				}
				if (mob != null)
				{
					owner.put(mob.getObjectId(), phantom);
					setClaimedMob(data, mob.getObjectId());
					phantom.setTarget(mob);
					// Fighters engage now; mages just take the target - the mage tick positions and AutoUse nukes.
					if (!data.mage)
					{
						phantom.getAI().setIntention(Intention.ATTACK, mob);
					}
				}
			}
			catch (Exception e)
			{
				LOGGER.warning(_mgr.getClass().getSimpleName() + ": Assign(pass2) error for " + phantom.getName() + ": " + e.getMessage());
			}
		}
	}

	/** How long a non-tank raid leader waits for its party's tank to take the boss before it hits the boss itself (ms). */
	private static final long RAID_TANK_WAIT_MS = 20_000L;

	/**
	 * The leader of a live raid party (HotRaids, {@link org.l2jmobius.gameserver.livingpop.HotRaidParties}). Holding: it stands at the staging point,
	 * fights back only what attacks it, and rests when hurt or low on MP while nothing is on it. Fighting: the boss is its target (the party AI reads
	 * the leader's target as the raid to fight); a tank class leader hits it at once, any other waits until a tank of its party has it (at most
	 * {@link #RAID_TANK_WAIT_MS}) and then joins. A caster only takes the target here: the mage tick moves and casts. 1 s tick.
	 * @return whether the raid took this tick (false when the boss is gone: the normal hunt takes over, which picks up the drops)
	 */
	private boolean raidLead(Player phantom, PhantomData data, long now)
	{
		final WorldObject found = World.getInstance().findObject(data.livingRaidBossOid);
		final Monster boss = ((found instanceof Monster mob) && !mob.isDead()) ? mob : null;
		if ((data.livingRaidPhase == org.l2jmobius.gameserver.livingpop.HotRaidParties.PHASE_FIGHT) && (boss == null))
		{
			return false;
		}
		if (data.livingRaidPhase == org.l2jmobius.gameserver.livingpop.HotRaidParties.PHASE_PULL)
		{
			return raidPull(phantom, data, boss);
		}
		// FPC-794: clearing the aggressive monsters around the boss before the pull. Its oid names the monster: the leader fights it and the party AI
		// follows the leader's target as in any party fight; once it is dead the leader only fights back what attacks it until the next one is named.
		final boolean clearing = data.livingRaidPhase == org.l2jmobius.gameserver.livingpop.HotRaidParties.PHASE_CLEAR;
		setClaimedMob(data, 0);
		data.huntPauseUntil = 0;
		Monster onMe = null;
		for (Monster mob : World.getInstance().getVisibleObjectsInRange(phantom, Monster.class, 900))
		{
			if (!mob.isDead() && (mob.getTarget() == phantom) && (mob != boss) && !(mob.isRaid() && !mob.isRaidMinion()) && !isPhantomForbiddenTarget(mob))
			{
				onMe = mob;
				break;
			}
		}
		Monster focus = null;
		if (data.livingRaidPhase == org.l2jmobius.gameserver.livingpop.HotRaidParties.PHASE_FIGHT)
		{
			focus = boss;
			if (!raidLeaderMayHit(phantom, data, boss, now))
			{
				phantom.setTarget(boss); // the party AI's raid target; its tank pulls it
				if (phantom.isAttackingNow())
				{
					phantom.abortAttack();
				}
				return true;
			}
			if (raidTank(phantom, data, boss, now))
			{
				return true;
			}
		}
		else if (clearing && (boss != null) && !boss.isRaid())
		{
			focus = boss; // the monster being cleared
		}
		else if (onMe != null)
		{
			focus = onMe;
		}
		if (data.resting)
		{
			if (focus == null)
			{
				return true; // the supervise tick stands it up once rested
			}
			endRest(phantom);
			data.resting = false;
		}
		if (focus == null)
		{
			if ((phantom.getTarget() instanceof Monster) && !phantom.isCastingNow())
			{
				phantom.setTarget(null);
			}
			return true;
		}
		if (!phantom.isAutoPlaying())
		{
			enableAutoHunt(phantom, data.mage, data);
		}
		if (phantom.getTarget() != focus)
		{
			phantom.setTarget(focus);
		}
		if (!data.mage)
		{
			if (!phantom.isAttackingNow() && !phantom.isCastingNow())
			{
				phantom.getAI().setIntention(Intention.ATTACK, focus);
			}
			tryHunterPlaystyle(phantom, focus, data);
		}
		return true;
	}

	/**
	 * FPC-826: a tank class leading a live raid keeps the fight as the party's tank does (the party AI's tank routine only runs for the members it
	 * drives, never for the leader): Ultimate Defense when low with the boss on it, a minion on a party member taunted back, the boss taunted
	 * whenever it is off the leader (else every 6 s), and its hate kept a margin above the next one (FakePlayerRaidTankHate).
	 * @return whether it cast this tick (the caller does not swing over it)
	 */
	private boolean raidTank(Player phantom, PhantomData data, Monster boss, long now)
	{
		if ((boss == null) || (PhantomManager.roleForClass(phantom.getPlayerClass()) != PhantomManager.PartyRole.TANK))
		{
			return false;
		}
		if (phantom.isCastingNow())
		{
			return true;
		}
		if (FakePlayersConfig.FAKE_PLAYER_RAID_TANK_HATE && (phantom.calculateDistance2D(boss) <= PhantomPartyManager.RAID_TANK_HATE_RANGE))
		{
			final long own = boss.getHating(phantom);
			if (own > 0)
			{
				long second = 0;
				for (org.l2jmobius.gameserver.model.actor.holders.npc.AggroInfo info : boss.getAggroList().values())
				{
					if (info.getAttacker() != phantom)
					{
						second = Math.max(second, info.getHate());
					}
				}
				final long wanted = (long) Math.ceil(second * FakePlayersConfig.FAKE_PLAYER_RAID_TANK_HATE_MARGIN);
				if (wanted > own)
				{
					boss.addDamageHate(phantom, 0, wanted - own);
				}
			}
		}
		final org.l2jmobius.gameserver.model.skill.Skill defense = phantom.getKnownSkill(110); // Ultimate Defense
		int onMe = 0;
		for (Monster mob : World.getInstance().getVisibleObjectsInRange(phantom, Monster.class, 600))
		{
			if (!mob.isDead() && mob.isRaid() && (mob.getTarget() == phantom))
			{
				onMe++;
			}
		}
		// FPC-835: under 30% with a raid mob on it, or under 50% with two or more on it (the party AI's own tank does the same).
		if ((defense != null) && (onMe > 0) && ((phantom.getCurrentHpPercent() < 30) || ((onMe >= 2) && (phantom.getCurrentHpPercent() < 50))) && !phantom.isSkillDisabled(defense) && (phantom.getCurrentMp() >= defense.getMpConsume()) && !phantom.isAffectedBySkill(defense.getId()))
		{
			return phantom.useMagic(defense, false, false);
		}
		return raidTaunt(phantom, data, boss, now, true);
	}

	/**
	 * The raid leader's taunt (FPC-826, FPC-835): the boss first when it is on someone else (it is the one that kills), else a minion on a party member
	 * that a taunt reaches, else the boss again every 6 s. A minion out of reach no longer blocks the boss taunt.
	 * @param minions whether minions may be taunted (not on the drag)
	 * @return whether it cast
	 */
	private boolean raidTaunt(Player phantom, PhantomData data, Monster boss, long now, boolean minions)
	{
		if ((now - data.livingRaidTauntAt) < 1500L)
		{
			return false;
		}
		final org.l2jmobius.gameserver.model.skill.Skill aggression = usableTaunt(phantom, phantom.getKnownSkill(PhantomPartyManager.AGGRESSION_ID));
		final org.l2jmobius.gameserver.model.skill.Skill aura = usableTaunt(phantom, phantom.getKnownSkill(PhantomPartyManager.AURA_OF_HATE_ID));
		if ((aggression == null) && (aura == null))
		{
			return false;
		}
		Monster victim = null;
		if ((boss.getMostHated() != phantom) && (boss.getTarget() != phantom) && reaches(phantom, boss, aggression, aura))
		{
			victim = boss;
		}
		if ((victim == null) && minions && phantom.isInParty())
		{
			for (Monster mob : World.getInstance().getVisibleObjectsInRange(phantom, Monster.class, 900))
			{
				if (!mob.isDead() && mob.isRaidMinion() && (mob.getTarget() instanceof Player hit) && (hit != phantom) && phantom.getParty().containsPlayer(hit) && reaches(phantom, mob, aggression, aura))
				{
					victim = mob;
					break;
				}
			}
		}
		if ((victim == null) && ((now - data.livingRaidTauntAt) >= PhantomPartyManager.TAUNT_REFRESH_MS) && reaches(phantom, boss, aggression, aura))
		{
			victim = boss;
		}
		if (victim == null)
		{
			return false;
		}
		final org.l2jmobius.gameserver.model.skill.Skill taunt = ((aggression != null) && (phantom.calculateDistance2D(victim) <= aggression.getCastRange())) ? aggression : aura;
		phantom.setTarget(victim);
		if (phantom.useMagic(taunt, false, false))
		{
			data.livingRaidTauntAt = now;
			return true;
		}
		return false;
	}

	private static org.l2jmobius.gameserver.model.skill.Skill usableTaunt(Player phantom, org.l2jmobius.gameserver.model.skill.Skill skill)
	{
		return ((skill != null) && !phantom.isSkillDisabled(skill) && (phantom.getCurrentMp() >= skill.getMpConsume())) ? skill : null;
	}

	private static boolean reaches(Player phantom, Monster mob, org.l2jmobius.gameserver.model.skill.Skill aggression, org.l2jmobius.gameserver.model.skill.Skill aura)
	{
		final double distance = phantom.calculateDistance2D(mob);
		return ((aggression != null) && (distance <= aggression.getCastRange())) || ((aura != null) && (distance <= aura.getAffectRange()));
	}

	/**
	 * FPC-803: the raid leader drags the boss to the party's quiet spot. It hits the boss until the boss is on it, then runs back to the spot and waits
	 * there; the raid runtime starts the fight once the boss has followed it in.
	 */
	private boolean raidPull(Player phantom, PhantomData data, Monster boss)
	{
		if (boss == null)
		{
			return true; // the raid runtime ends the run
		}
		if (data.resting)
		{
			endRest(phantom);
			data.resting = false;
		}
		if (phantom.isAutoPlaying())
		{
			AutoPlayTaskManager.getInstance().stopAutoPlay(phantom);
		}
		// FPC-814: never the first hit on a boss someone outside the party holds; the raid runtime calls the run off.
		final org.l2jmobius.gameserver.model.actor.Creature hated = boss.getMostHated();
		final Player holder = (hated == null) ? null : hated.asPlayer();
		if ((hated != null) && (holder != phantom) && ((holder == null) || !phantom.isInParty() || !phantom.getParty().containsPlayer(holder)))
		{
			if (phantom.isAttackingNow())
			{
				phantom.abortAttack();
			}
			return true;
		}
		// FPC-832: the boss turned on a party member during the drag (a healer's heals draw it): taunt it back, no Ultimate Defense here (it roots).
		if ((boss.getTarget() instanceof Player hit) && (hit != phantom) && phantom.isInParty() && phantom.getParty().containsPlayer(hit) && (PhantomManager.roleForClass(phantom.getPlayerClass()) == PhantomManager.PartyRole.TANK) && raidTaunt(phantom, data, boss, System.currentTimeMillis(), false))
		{
			return true;
		}
		final Location spot = data.livingRaidPullTo;
		final boolean onMe = (boss.getMostHated() == phantom) || (boss.getTarget() == phantom);
		if (!onMe || (spot == null))
		{
			if (phantom.getTarget() != boss)
			{
				phantom.setTarget(boss);
			}
			if (!phantom.isAttackingNow() && !phantom.isCastingNow())
			{
				phantom.getAI().setIntention(Intention.ATTACK, boss);
			}
			return true;
		}
		if (phantom.calculateDistance2D(spot) > RAID_PULL_ARRIVE)
		{
			if (phantom.isAttackingNow())
			{
				phantom.abortAttack();
			}
			phantom.setRunning();
			if (!phantom.isMoving() || (phantom.getAI().getIntention() != Intention.MOVE_TO))
			{
				phantom.getAI().setIntention(Intention.MOVE_TO, spot);
			}
			return true;
		}
		if (phantom.getTarget() != boss)
		{
			phantom.setTarget(boss);
		}
		return true;
	}

	/** FPC-803: a raid leader dragging the boss stops running this close to the quiet spot. */
	private static final int RAID_PULL_ARRIVE = 120;

	/** @return whether the raid leader may hit the boss now: it is a tank, it has no living tank in its party, the boss is already on the party, or the wait is over */
	private static boolean raidLeaderMayHit(Player phantom, PhantomData data, Monster boss, long now)
	{
		if (PhantomManager.roleForClass(phantom.getPlayerClass()) == PartyRole.TANK)
		{
			return true;
		}
		final Creature hated = boss.getMostHated();
		if ((hated != null) && (hated.getParty() != null) && (hated.getParty() == phantom.getParty()))
		{
			return true;
		}
		if ((now - data.livingRaidSince) >= RAID_TANK_WAIT_MS)
		{
			return true;
		}
		if (phantom.getParty() != null)
		{
			for (Player member : phantom.getParty().getMembers())
			{
				if ((member != phantom) && !member.isDead() && (PhantomManager.roleForClass(member.getPlayerClass()) == PartyRole.TANK))
				{
					return false; // its tank pulls first
				}
			}
		}
		return true;
	}

	/**
	 * The raid leader's rest at the staging point (supervise, 5 s): sits while nothing is on it and it is hurt or low on MP, stands when full. Fighting
	 * it never sits.
	 */
	void raidRest(Player phantom, PhantomData data)
	{
		final boolean holding = data.livingRaidPhase == org.l2jmobius.gameserver.livingpop.HotRaidParties.PHASE_HOLD;
		final boolean danger = phantom.isInCombat() || isLivingUnderAttack(phantom);
		if (data.resting)
		{
			if (!holding || danger || ((phantom.getCurrentHpPercent() >= 98) && (phantom.getCurrentMpPercent() >= 95)))
			{
				endRest(phantom);
				data.resting = false;
			}
			return;
		}
		// FPC-838: it sits below the raid's ready line (it sat only under 85% HP or 70% MP, so a leader at 72% MP stood and held up the pull).
		if (holding && !danger && !phantom.isMoving() && !phantom.isCastingNow() && ((phantom.getCurrentHpPercent() < org.l2jmobius.gameserver.livingpop.HotRaidParties.READY_HP) || (phantom.getCurrentMpPercent() < org.l2jmobius.gameserver.livingpop.HotRaidParties.READY_MP)))
		{
			startRest(phantom);
			data.resting = true;
		}
	}

	/**
	 * Two hunters on one mob: the one already fighting it keeps it. Only when both or neither are does the closer one win.
	 * Bumping the hunter the mob was already hitting sent it to a second mob with the first still on its back, which
	 * it could not turn to, so it pulled a train of mobs behind it (FPC-313).
	 * @param challenger the hunter checked this tick
	 * @param incumbent the hunter that claimed the mob earlier this tick
	 * @param monster the mob both target
	 * @return whether the challenger takes the mob
	 */
	private static boolean keepsContestedMob(Player challenger, Player incumbent, Monster monster)
	{
		final boolean challengerFights = fightsMob(challenger, monster);
		final boolean incumbentFights = fightsMob(incumbent, monster);
		if (challengerFights != incumbentFights)
		{
			return challengerFights;
		}
		return challenger.calculateDistance2D(monster) < incumbent.calculateDistance2D(monster);
	}

	/** @return whether the mob is on this hunter, or the hunter has already hurt it */
	private static boolean fightsMob(Player hunter, Monster monster)
	{
		if (monster.getTarget() == hunter)
		{
			return true;
		}
		final AggroInfo info = monster.getAggroList().get(hunter);
		return (info != null) && (info.getDamage() > 0);
	}

	/** How far a living bot looks for a treasure box, and how often. */
	private static final int CHEST_REACH = 900;
	private static final long CHEST_SCAN_MS = 5_000L;
	private static final long CHEST_OPEN_MS = 12_000L;

	/** @return whether a living bot is still on its way to open the box it picked (the box is untouched and alive), so the hunt leaves it alone */
	private boolean chestBusy(Player phantom, PhantomData data, long now)
	{
		if (data.chestOid == 0)
		{
			return false;
		}
		final boolean attacked = phantom.isInCombat() || isLivingUnderAttack(phantom);
		final WorldObject box = World.getInstance().findObject(data.chestOid);
		if (!attacked && (data.chestUntil > now) && (box instanceof Chest chest) && !chest.isDead() && !chest.isInteracted() && (phantom.getTarget() == chest))
		{
			return true;
		}
		// Over: it opened (the box died or the server deleted it), ran out of time, or was attacked. An opened box leaves drops: the kill's loot window picks them up.
		final boolean opened = !attacked && ((box == null) || ((box instanceof Chest chest) && (chest.isDead() || chest.isInteracted())));
		data.chestOid = 0;
		data.chestUntil = 0;
		if (opened)
		{
			data.lastMobX = phantom.getX();
			data.lastMobY = phantom.getY();
			beginHuntPause(phantom, data, now);
			return true;
		}
		return false;
	}

	/**
	 * A living bot with a key that fits (or Unlock with its Thief Keys) opens the nearest treasure box it sees when the box pays for the key (the cold rule,
	 * {@link ChestRules#best}), once per box and never one a real player has a hand on: the key item goes through its item handler and Unlock through the
	 * skill, so the server's own OpenChest effect rolls the chance. It never attacks a box (that makes it explode).
	 * @return whether it is busy with a box
	 */
	private boolean tryOpenChest(Player phantom, PhantomData data)
	{
		if ((data.livingBotId == 0) || data.recruited || !ChestRules.enabled())
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		if (chestBusy(phantom, data, now))
		{
			return true;
		}
		if ((now < data.nextChestAt) || phantom.isCastingNow() || phantom.isDead())
		{
			return false;
		}
		data.nextChestAt = now + CHEST_SCAN_MS;
		final Map<Integer, Long> held = new HashMap<>();
		for (int itemId : ChestRules.CARRIED)
		{
			final long count = phantom.getInventory().getInventoryItemCount(itemId, -1);
			if (count > 0)
			{
				held.put(itemId, count);
			}
		}
		final int unlock = phantom.getSkillLevel(ChestRules.UNLOCK_SKILL);
		if (held.isEmpty() || ((unlock <= 0) && held.keySet().stream().noneMatch(ChestRules.KEY_ITEMS::contains)))
		{
			return false;
		}
		Chest nearest = null;
		for (Chest chest : World.getInstance().getVisibleObjectsInRange(phantom, Chest.class, CHEST_REACH))
		{
			if (chest.isDead() || chest.isInteracted() || !chest.isBox() || data.chestsTried.contains(chest.getObjectId()) || isContestedByPlayer(chest, phantom) || realPlayerOn(chest, phantom))
			{
				continue;
			}
			if (!GeoEngine.getInstance().canSeeTarget(phantom, chest) || (Math.abs(phantom.getZ() - chest.getZ()) >= 400) || !GeoEngine.getInstance().canMoveToTarget(phantom.getX(), phantom.getY(), phantom.getZ(), chest.getX(), chest.getY(), chest.getZ(), phantom.getInstanceId()))
			{
				continue;
			}
			if ((nearest == null) || (phantom.calculateDistance2D(chest) < phantom.calculateDistance2D(nearest)))
			{
				nearest = chest;
			}
		}
		if (nearest == null)
		{
			return false;
		}
		final ChestRules.Way way = ChestRules.best(held, nearest.getLevel(), unlock, LivingPopulationManager.getInstance().chestValue(nearest.getId(), phantom.getLevel()), LivingPopulationManager::chestKeyPrice);
		if (way == null)
		{
			return false; // looked at and left: weighed again at the next scan (its keys may have changed)
		}
		phantom.setTarget(nearest);
		try
		{
			final boolean unlockWay = way.itemId() == ChestRules.THIEF_KEY;
			final Item key = unlockWay ? null : phantom.getInventory().getItemByItemId(way.itemId());
			if (!unlockWay && ((key == null) || (key.getEtcItem() == null)))
			{
				return false; // the key is gone: no other way in is tried
			}
			final boolean used = unlockWay ? phantom.useMagic(phantom.getKnownSkill(ChestRules.UNLOCK_SKILL), false, false) : ItemHandler.getInstance().getHandler(key.getEtcItem()).onItemUse(phantom, key, false);
			LOGGER.info(PhantomManager.class.getSimpleName() + ": " + phantom.getName() + " " + (used ? "goes to open" : "could not start opening") + " " + nearest.getName() + " (level " + nearest.getLevel() + ") with " + (unlockWay ? ("Unlock (" + way.count() + " Thief Keys)") : key.getName()) + " at " + way.chance() + "%");
			if (!used)
			{
				return false;
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(PhantomManager.class.getSimpleName() + ": Chest opening failed for " + phantom.getName() + ": " + e.getMessage());
			return false;
		}
		if (data.chestsTried.size() >= 32)
		{
			data.chestsTried.clear();
		}
		data.chestsTried.add(nearest.getObjectId());
		data.chestOid = nearest.getObjectId();
		data.chestUntil = now + CHEST_OPEN_MS;
		return true;
	}

	/** @return whether a real player (not the hunter or its party) has the box selected: it may be about to open it */
	private static boolean realPlayerOn(Chest chest, Player hunter)
	{
		for (Player player : World.getInstance().getVisibleObjectsInRange(chest, Player.class, 1000))
		{
			if (!player.isInOfflineMode() && !player.isBotIgnored() && !isOwnSide(hunter, player) && (player.getTarget() == chest))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether a phantom must never attack this monster - whether hunting on its own OR assisting a target its owner
	 * explicitly picked. Three categories are off-limits:
	 * <ul>
	 * <li>fake players ({@link org.l2jmobius.gameserver.model.actor.Npc#isFakePlayer()}): living-world population -
	 * shopkeepers, wanderers - not mobs. Attacking one flags the phantom for PvP and is never intended, even when the
	 * owner clicks it;</li>
	 * <li>treasure boxes (a {@link Chest} where {@link Chest#isBox()}): openable only with a key, they just explode
	 * and drop nothing when attacked. A mimic (a non-box {@code Chest}) is a real monster with loot, so it is NOT
	 * excluded;</li>
	 * <li>quest monsters ({@link org.l2jmobius.gameserver.model.actor.Npc#isQuestMonster()}): title-flagged mobs
	 * that give no grind XP or drops.</li>
	 * </ul>
	 * Raid bosses stay excluded by each caller's own {@code isRaid()} gate, so they are not repeated here.
	 * @param monster the candidate target
	 * @return {@code true} if a phantom must not attack this monster
	 */
	public static boolean isPhantomForbiddenTarget(Monster monster)
	{
		return monster.isFakePlayer() || (monster instanceof TamedBeast) || ((monster instanceof Chest) && ((Chest) monster).isBox()) || monster.isQuestMonster();
	}

	/**
	 * @return the live, auto-attackable monster a hunter should take next, not already claimed this tick (nor fought by a
	 *         player): among the few nearest, the one that drags the fewest other aggressive monsters into the fight, so
	 *         an aggressive monster that is going to come anyway is killed first and a mob inside another's aggro range is
	 *         left for last. The nearest wins a tie.
	 */
	private Monster nearestFreeMonster(Player phantom, Map<Integer, Player> claimed)
	{
		// A living bot hunts near its level and stays in its zone; far-below monsters only when nothing else is there.
		final PhantomData data = _mgr._phantoms.get(phantom.getObjectId());
		final Location home = ((data != null) && (data.livingBotId != 0) && !data.recruited) ? data.home : null;
		final List<Monster> low = new ArrayList<>();
		final List<Monster> nearby = new ArrayList<>();
		final List<Monster> candidates = new ArrayList<>();
		for (Monster monster : World.getInstance().getVisibleObjectsInRange(phantom, Monster.class, AutoPlayConfig.AUTO_PLAY_LONG_RANGE))
		{
			if (monster.isDead() || monster.isAlikeDead())
			{
				continue;
			}
			nearby.add(monster);
			if (claimed.containsKey(monster.getObjectId()) || isContestedByPlayer(monster, phantom) || isPhantomForbiddenTarget(monster))
			{
				continue;
			}
			if (!monster.isAutoAttackable(phantom) || !GeoEngine.getInstance().canSeeTarget(phantom, monster))
			{
				continue;
			}
			// Only a monster it can walk to, as stock auto play picks them: one up a cliff or behind a fence it sees but
			// cannot reach left it running into the wall (combat pathing report).
			if ((Math.abs(phantom.getZ() - monster.getZ()) >= 800) || !GeoEngine.getInstance().canMoveToTarget(phantom.getX(), phantom.getY(), phantom.getZ(), monster.getX(), monster.getY(), monster.getZ(), phantom.getInstanceId()))
			{
				continue;
			}
			final PhantomFightRules.LivingFit fit = (home == null) ? PhantomFightRules.LivingFit.FITS : PhantomFightRules.livingFit(phantom.getLevel(), monster.getLevel(), monster.calculateDistance2D(home));
			if (fit == PhantomFightRules.LivingFit.FITS)
			{
				candidates.add(monster);
			}
			else if (fit == PhantomFightRules.LivingFit.LOW)
			{
				low.add(monster);
			}
		}
		if (candidates.isEmpty())
		{
			candidates.addAll(low);
		}
		// A living bot on a class quest's hunt takes the quest's monsters first when any is in reach (the cold loop does the same).
		final java.util.function.Function<Player, java.util.Set<Integer>> preferOf = _livingPrefer;
		final java.util.Set<Integer> prefer = ((home != null) && (preferOf != null)) ? preferOf.apply(phantom) : null;
		if ((prefer != null) && !prefer.isEmpty())
		{
			final List<Monster> wanted = new ArrayList<>();
			for (Monster monster : candidates)
			{
				if (prefer.contains(monster.getId()))
				{
					wanted.add(monster);
				}
			}
			for (Monster monster : low)
			{
				if (wanted.isEmpty() && prefer.contains(monster.getId()))
				{
					wanted.add(monster);
				}
			}
			if (!wanted.isEmpty())
			{
				candidates.clear();
				candidates.addAll(wanted);
			}
		}
		candidates.sort(Comparator.comparingDouble(phantom::calculateDistance2D));
		Monster best = null;
		int bestPulled = Integer.MAX_VALUE;
		// Hot hunting 2.0: a fight is judged by the cold model's fight for this bot (death chance at most HotPickRisk), and of the ones it
		// may start the best experience a second wins. A type not measured yet is judged the Classic way and taken only when no measured
		// one is allowed. When only a rest stands between it and a fight, it asks for one instead of roaming off.
		final boolean partyV2 = PhantomHunterV2.partyOn(data); // a party's leader judges its pulls with the party's strength (FPC-715)
		final boolean v2 = PhantomHunterV2.on(data) || partyV2;
		Monster bestV2 = null;
		double bestScore = -1;
		double bestDeath = 0;
		boolean restHelps = false;
		boolean refused = false;
		double needHp = 0;
		double needMp = 0;
		final long now = System.currentTimeMillis();
		for (int i = 0; (i < candidates.size()) && (i < AGGRO_CANDIDATES); i++)
		{
			final Monster candidate = candidates.get(i);
			final List<Monster> pulledMobs = v2 ? pathPulled(phantom, candidate, nearby, joinPulled(candidate, nearby)) : aggroPulled(candidate, nearby); // FPC-790: and the aggro its walk passes
			final PhantomHunterV2.Verdict verdict = !v2 ? null : (partyV2 ? PhantomHunterV2.judgeParty(phantom, data, candidate, pulledMobs) : PhantomHunterV2.judge(phantom, data, candidate, pulledMobs));
			if (verdict != null)
			{
				if (verdict.allowed())
				{
					if (verdict.score() > bestScore)
					{
						bestScore = verdict.score();
						bestV2 = candidate;
						bestDeath = verdict.death();
					}
				}
				else
				{
					if (verdict.restedAllowed() && (!restHelps || ((verdict.needHp() + verdict.needMp()) < (needHp + needMp))))
					{
						needHp = verdict.needHp(); // the easiest fight a rest opens: it rests to that and no further (FPC-714)
						needMp = verdict.needMp();
					}
					restHelps |= verdict.restedAllowed();
					refused = true;
					PhantomHunterV2.noteRefused(phantom, data, candidate, verdict, now);
				}
				continue;
			}
			if (v2 && PhantomHunterV2.dry(phantom, data))
			{
				refused = true; // FPC-731: out of MP a V2 caster starts no fight, not even one its book does not know yet; it rests first
				restHelps = true;
				needMp = 1;
				continue;
			}
			if (outmatchedBy(phantom, candidate, pulledMobs))
			{
				continue; // a fight it would lose: not worth the pull, however near it is
			}
			final int pulled = pulledMobs.size();
			if (pulled < bestPulled) // sorted by distance, so the nearest of equals keeps it
			{
				bestPulled = pulled;
				best = candidate;
			}
		}
		if (v2)
		{
			if ((bestV2 == null) && (best != null) && restHelps && !partyV2)
			{
				// FPC-766: a fight its book judged said "fine once rested": it rests, not a pick of a type the book does not know yet taken the
				// Classic way (overnight 386 of 794 such refusals were followed by such a pick, and 142 by a death within a minute).
				best = null;
			}
			// Phase 2: a scan that finds a fight restarts its held spot's wait; one that finds only fights it would lose even rested counts
			// toward leaving the spot.
			_mgr.phantomHunterV2().scanned(phantom, data, (bestV2 != null) || (best != null), refused && !restHelps, now);
			if (bestV2 != null)
			{
				final List<Monster> bestPulledMobs = joinPulled(bestV2, nearby);
				final String cost = partyV2 ? "" : PhantomHunterV2.startLearning(phantom, data, bestV2, bestPulledMobs); // FPC-720: solo fights teach its book
				HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.PICK, bestV2.getName() + " lvl " + bestV2.getLevel() + ", pulls " + bestPulledMobs.size() + ", death chance " + PhantomHunterV2.percent(bestDeath) + cost + onItNote(phantom, claimed, bestV2));
				return bestV2;
			}
			if ((best == null) && restHelps)
			{
				data.v2RestWantedAt = now; // PhantomHunterV2 sits it down on its next second
				data.v2NeedHp = needHp;
				data.v2NeedMp = needMp;
			}
		}
		if ((best != null) && (data != null) && (data.livingBotId != 0) && !data.autopilot)
		{
			HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.PICK, best.getName() + " lvl " + best.getLevel() + ", pulls " + bestPulled + (v2 ? ", not in its book yet" : "") + onItNote(phantom, claimed, best));
		}
		return best;
	}

	/**
	 * For the PICK line (FPC-723): a monster already on the hunter that the pick passed over, and why the fight back skipped it. A mob on it
	 * is taken before any free monster, so this names the one rule that let it pick another.
	 * @return ", while X lvl N is on it (why)" or "" when no other monster is on it
	 */
	private String onItNote(Player phantom, Map<Integer, Player> claimed, Monster picked)
	{
		for (Monster monster : World.getInstance().getVisibleObjectsInRange(phantom, Monster.class, RETALIATE_RANGE))
		{
			if (monster.isDead() || (monster == picked) || (monster.getTarget() != phantom))
			{
				continue;
			}
			final String why;
			if (!FakePlayersConfig.PHANTOM_HUNTER_RETALIATE)
			{
				why = "fight back off";
			}
			else if (Math.abs(phantom.getZ() - monster.getZ()) >= 800)
			{
				why = "another floor";
			}
			else if (claimed.containsKey(monster.getObjectId()))
			{
				why = "claimed by " + claimed.get(monster.getObjectId()).getName();
			}
			else if (isContestedByPlayer(monster, phantom))
			{
				why = "a player's kill";
			}
			else if (!monster.isAutoAttackable(phantom))
			{
				why = "not attackable";
			}
			else
			{
				why = "came on it after the fight back looked";
			}
			return ", while " + monster.getName() + " lvl " + monster.getLevel() + " is on it (" + why + ", " + (int) phantom.calculateDistance2D(monster) + " away)";
		}
		return "";
	}

	/** A monster this far above or below another is on another floor (the same gap the retaliation and cold searches use, FPC-488). */
	static final int OTHER_FLOOR_Z = 800;

	/** @return the OTHER live aggressive monsters on its floor that would join a fight with {@code target}: those whose aggro range covers it */
	public static List<Monster> aggroPulled(Monster target, List<Monster> nearby)
	{
		final List<Monster> pulled = new ArrayList<>();
		for (Monster other : nearby)
		{
			// Not one on another floor: a dungeon under the field (Catacomb of Dark Omens under Dark Forest) cannot join the fight
			// through the rock, and counting its level 50 to 75 monsters made every field monster above a fight to lose (FPC-544).
			if ((other != target) && other.isAggressive() && (other.getAggroRange() > 0) && (Math.abs(other.getZ() - target.getZ()) < OTHER_FLOOR_Z) && (other.calculateDistance2D(target) <= other.getAggroRange()))
			{
				pulled.add(other);
			}
		}
		return pulled;
	}

	/**
	 * Hot hunting 2.0 (FPC-741): the monsters that join a fight with {@code target}. Besides the aggressive ones whose aggro range covers it,
	 * an idle monster of the target's clan inside the clan help range comes to help once the target is hit (AttackableAI calls them). Turek
	 * Orcs and Ol Mahums fight in clans like that, and 2 of every 3 deaths in the 2026-12-21 log came from a monster that was not the pick.
	 * @return the monsters that would join, aggressive ones first
	 */
	public static List<Monster> joinPulled(Monster target, List<Monster> nearby)
	{
		final List<Monster> pulled = aggroPulled(target, nearby);
		final NpcTemplate template = target.getTemplate();
		final Set<Integer> clans = template.getClans();
		if ((clans == null) || clans.isEmpty() || (template.getClanHelpRange() <= 0))
		{
			return pulled;
		}
		final int range = template.getClanHelpRange() + template.getCollisionRadius();
		for (Monster other : nearby)
		{
			if ((other == target) || pulled.contains(other) || other.isDead() || !other.hasAI() || (Math.abs(other.getZ() - target.getZ()) > CLAN_HELP_Z) || (other.calculateDistance2D(target) > range))
			{
				continue;
			}
			final Intention intention = other.getAI().getIntention();
			if ((intention != Intention.IDLE) && (intention != Intention.ACTIVE))
			{
				continue; // busy: AttackableAI does not call it either
			}
			final NpcTemplate otherTemplate = other.getTemplate();
			if (template.isClan(otherTemplate.getClans()) && !(otherTemplate.hasIgnoreClanNpcIds() && otherTemplate.getIgnoreClanNpcIds().contains(target.getId())))
			{
				pulled.add(other);
			}
		}
		return pulled;
	}

	/** How much further than its aggro range an aggressive monster near a hunter's walk to its pick is counted as joining (FPC-790). */
	static final int PATH_AGGRO_MARGIN = 100;

	/**
	 * Hot hunting 2.0 (FPC-790): the aggressive monsters a hunter's walk to {@code target} passes join the fight too. The pick counted only those
	 * whose aggro covers the target, and in the 2026-12-22 log 64% of the killers were not the monster picked (245 deaths after picks priced 0%).
	 * One busy with someone else is left out.
	 * @param pulled the monsters already counted (added to)
	 * @return {@code pulled}
	 */
	public static List<Monster> pathPulled(Player hunter, Monster target, List<Monster> nearby, List<Monster> pulled)
	{
		for (Monster other : nearby)
		{
			if ((other == target) || pulled.contains(other) || other.isDead() || !other.isAggressive() || (other.getAggroRange() <= 0) || (Math.abs(other.getZ() - hunter.getZ()) >= OTHER_FLOOR_Z))
			{
				continue;
			}
			if (busyElsewhere(other, hunter))
			{
				continue;
			}
			if (HotFightRules.segmentDistance(hunter.getX(), hunter.getY(), target.getX(), target.getY(), other.getX(), other.getY()) <= (other.getAggroRange() + PATH_AGGRO_MARGIN))
			{
				pulled.add(other);
			}
		}
		return pulled;
	}

	/** @return whether the monster is fighting someone other than {@code hunter} (it will not turn on the hunter for now) */
	static boolean busyElsewhere(Monster monster, Player hunter)
	{
		final WorldObject busy = monster.getTarget();
		return monster.isInCombat() && (busy instanceof Creature) && (busy != hunter) && !((Creature) busy).isDead();
	}

	/** The height gap AttackableAI allows a clan helper (same as its faction call). */
	static final int CLAN_HELP_Z = 600;

	/**
	 * @return {@code true} if the hunter would lose a fight with {@code target} and the aggressive monsters that join it: the
	 *         damage it takes while killing them all (rough P.Atk / M.Atk formulas, no crits or potions) is over its HP budget
	 */
	public static boolean outmatchedBy(Player hunter, Monster target, List<Monster> joined)
	{
		final List<Monster> group = new ArrayList<>(joined); // the aggressive ones come first: a hunter turns on those that came for it
		group.add(target);
		final double[] killTime = new double[group.size()]; // seconds each takes to die at the hunter's damage rate
		final double[] monsterDps = new double[group.size()];
		final boolean caster = hunter.getPlayerClass().isMage();
		for (int i = 0; i < group.size(); i++)
		{
			final Monster monster = group.get(i);
			final double physical = (70 * hunter.getPAtk(monster) * (hunter.getPAtkSpd() / 500)) / Math.max(1, monster.getPDef(hunter));
			final double magical = caster ? ((91 * Math.sqrt(hunter.getMAtk(monster, null)) * 50 / 3) / Math.max(1, monster.getMDef(hunter, null))) : 0;
			killTime[i] = monster.getCurrentHp() / Math.max(0.01, Math.max(physical, magical));
			monsterDps[i] = (70 * monster.getPAtk(hunter) * (monster.getPAtkSpd() / 500)) / Math.max(1, hunter.getPDef(monster));
		}
		return PhantomFightRules.outmatched(hunter.getCurrentHp(), 1.0, killTime, monsterDps);
	}

	/**
	 * The mob a hunter should retaliate against: the nearest live, auto-attackable monster within {@link PhantomManager#RETALIATE_RANGE}
	 * that is currently targeting this phantom, is not its current focus, is not fought by a real player, and is not
	 * already owned by another phantom this tick ({@code claimed}). Free-claim only on purpose - taking a mob a closer
	 * phantom already owns would require bumping that owner mid-pass, and an attacker on this hunter is almost always
	 * unclaimed anyway; the acquisition pass handles any residual case next tick.
	 * @param currentFocus the hunter's current focus, or {@code null} when it has none
	 * @param aggressiveOnly {@code true} to consider only aggressive attackers (the current focus is already on the hunter)
	 * @return the attacker to switch to, or {@code null} when the hunter should keep its current focus
	 */
	private Monster nearestAttacker(Player phantom, Map<Integer, Player> claimed, Monster currentFocus, boolean aggressiveOnly)
	{
		Monster best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Monster monster : World.getInstance().getVisibleObjectsInRange(phantom, Monster.class, RETALIATE_RANGE))
		{
			if (monster.isDead() || (monster == currentFocus) || (monster.getTarget() != phantom))
			{
				continue; // only a live OTHER mob that is actually on this phantom
			}
			if (Math.abs(phantom.getZ() - monster.getZ()) >= 800)
			{
				continue; // on another level (the surface over a dungeon, FPC-488): attacking it would lift the hunter through the rock
			}
			if (claimed.containsKey(monster.getObjectId()) || isContestedByPlayer(monster, phantom) || !monster.isAutoAttackable(phantom))
			{
				continue; // taken by another phantom this tick, a real player's kill, or not attackable
			}
			if (aggressiveOnly && !monster.isAggressive())
			{
				continue; // the focus is already on the hunter: only an aggressive attacker is worth leaving it for
			}
			final double distance = phantom.calculateDistance2D(monster);
			if (distance < bestDistance)
			{
				bestDistance = distance;
				best = monster;
			}
		}
		return best;
	}

	/**
	 * A Living Population bot whose cold verdict is manor work uses its seed on the monster it has just claimed, before the first blow, when the crops
	 * this monster should bring are worth more than the seed: the seed item's own handler (target, castle of the land, Sowing skill), as a player's click.
	 * It tries each monster once, whether or not the seed took.
	 * @return {@code true} when the Sowing cast has begun or is under way
	 */
	private boolean trySow(Player phantom, PhantomData data, Monster monster)
	{
		final ManorPlanner.Plan plan = data.livingSow;
		if (plan == null)
		{
			return false;
		}
		if (phantom.isCastingNow())
		{
			return (phantom.getLastSkillCast() != null) && (phantom.getLastSkillCast().getId() == SOWING_SKILL_ID);
		}
		if (data.sown.contains(monster.getObjectId()) || monster.isSeeded() || monster.isRaid() || (monster.getCurrentHpPercent() < 99) || !monster.getTemplate().canBeSown())
		{
			return false;
		}
		if ((phantom.getCurrentHpPercent() < SOW_MIN_HP_PERCENT) || isLivingUnderAttack(phantom))
		{
			return false; // hurt, or something else is on it: it fights first (and tries this monster again next tick)
		}
		final Item seed = phantom.getInventory().getItemByItemId(plan.seed().seedId());
		final IItemHandler handler = (seed == null) ? null : ItemHandler.getInstance().getHandler(seed.getEtcItem());
		final org.l2jmobius.gameserver.model.skill.holders.SkillHolder[] skills = (seed == null) ? null : seed.getTemplate().getSkills();
		if ((handler == null) || (skills == null) || (skills.length == 0) || phantom.isSkillDisabled(skills[0].getSkill()))
		{
			return false; // the Sowing skill is still resting
		}
		data.sown.add(monster.getObjectId());
		while (data.sown.size() > SOWN_REMEMBERED)
		{
			data.sown.remove(data.sown.iterator().next());
		}
		if (!plan.sowOn(phantom.getLevel(), monster.getLevel(), LivingManor.strongOf(monster.getTemplate())))
		{
			return false;
		}
		phantom.setTarget(monster);
		return handler.onItemUse(phantom, seed, false);
	}

	/**
	 * After the kill, a bot that sowed on a monster uses its Harvester on the corpse (the item's own handler and Harvesting skill) inside the same
	 * bounded post-kill window as the sweep and the pickup. The crops land in its bag like any loot. It remembers the last few monsters it sowed on, so
	 * the next claim does not lose the previous corpse.
	 * @return {@code true} while the harvest is being cast
	 */
	private boolean harvestCorpse(Player phantom, PhantomData data, long now)
	{
		if (now < data.harvestUntil)
		{
			return true;
		}
		final Item harvester = data.sown.isEmpty() ? null : phantom.getInventory().getItemByItemId(ManorPlanner.HARVESTER);
		final IItemHandler handler = (harvester == null) ? null : ItemHandler.getInstance().getHandler(harvester.getEtcItem());
		for (java.util.Iterator<Integer> it = data.sown.iterator(); it.hasNext();)
		{
			final WorldObject found = World.getInstance().findObject(it.next());
			if (!(found instanceof Monster))
			{
				it.remove(); // gone
				continue;
			}
			final Monster corpse = (Monster) found;
			if (!corpse.isDead())
			{
				continue; // still alive: its turn comes after its kill
			}
			it.remove();
			if ((handler == null) || !corpse.isSeeded() || (corpse.getSeederId() != phantom.getObjectId()) || (phantom.calculateDistance2D(corpse) > FIELD_SWEEP_RANGE))
			{
				continue;
			}
			phantom.setTarget(corpse);
			if (handler.onItemUse(phantom, harvester, false))
			{
				data.harvestUntil = now + HARVEST_CAST_MS;
				return true;
			}
		}
		return false;
	}

	/**
	 * Managed field Sweeper runs before pickup while the existing post-kill deadline still owns the scanner. A phantom
	 * that is already being hit by the next monster still sweeps a spoiled corpse at its feet (a half second cast): it
	 * used to skip the sweep whenever anything was on it, fight on, and the spoil rotted away (FPC-295). It does not
	 * walk off to a farther corpse while under attack.
	 */
	private boolean sweepFieldCorpses(Player phantom, PhantomData data)
	{
		if (!FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER)
		{
			return false;
		}
		// A spoiler whose playstyle the controller does not own still spoils through AutoUse, so it must still sweep:
		// it gets its own cast state rather than a full play state (that would switch on class recovery for it).
		final boolean owned = (data.play != null) && data.play.controllerOwned;
		if (!owned && (data.sweepPlay == null))
		{
			data.sweepPlay = new PhantomPlaystyleEngine.PlayState();
		}
		final PhantomPlaystyleEngine.PlayState play = owned ? data.play : data.sweepPlay;
		final int range = underAttack(phantom) ? FIELD_SWEEP_THREAT_RANGE : FIELD_SWEEP_RANGE;
		final Skill sweeper = phantom.getKnownSkill(FIELD_SWEEP_SKILL_ID);
		if (sweeper == null)
		{
			return false;
		}
		if (phantom.isCastingNow())
		{
			return (phantom.getLastSkillCast() != null) && (phantom.getLastSkillCast().getId() == FIELD_SWEEP_SKILL_ID);
		}
		Monster closest = null;
		double distance = Double.MAX_VALUE;
		for (Monster corpse : World.getInstance().getVisibleObjectsInRange(phantom, Monster.class, range))
		{
			if (corpse.isDead() && corpse.isSweepActive() && (corpse.getSpoilerObjectId() == phantom.getObjectId()) && corpse.checkSpoilOwner(phantom, false)
				&& (phantom.calculateDistance2D(corpse) < distance))
			{
				closest = corpse;
				distance = phantom.calculateDistance2D(corpse);
			}
		}
		if (closest == null)
		{
			return false;
		}
		// Sweeper's canSweep condition reads the caster's own target, which beginHuntPause has just cleared: target the
		// corpse first, as the party sweep does, or the check never sees it and the spoil rots away (FPC-359).
		phantom.setTarget(closest);
		if (PhantomCombatActions.availability(phantom, closest, sweeper, phantom.getCharges()) == PhantomCombatPolicy.Availability.UNAVAILABLE)
		{
			phantom.setTarget(null);
			return false;
		}
		final PhantomPlaystyleEngine.CastAction action = new PhantomPlaystyleEngine.CastAction(sweeper, closest, false, 0, FIELD_SWEEP_SKILL_ID, 1000, 200, 0);
		final PhantomCombatController.Outcome outcome = PhantomCombatActions.execute(phantom, null, play, action, false);
		return (outcome == PhantomCombatController.Outcome.STARTED) || (outcome == PhantomCombatController.Outcome.BUSY) || (outcome == PhantomCombatController.Outcome.APPROACHING);
	}

	/**
	 * Stops the auto-hunt and opens a bounded post-kill window for sweep and pickup before a fresh pull.
	 * A fighter stays near the corpse; a mage walks in from cast range. lootCapAt bounds every loot action.
	 */
	private void beginHuntPause(Player phantom, PhantomData data, long now)
	{
		if (phantom.isAutoPlaying())
		{
			AutoPlayTaskManager.getInstance().stopAutoPlay(phantom);
			if (data.livingBotId == 0)
			{
				AutoUseTaskManager.getInstance().stopAutoUseTask(phantom);
			}
			// A living bot keeps its auto potion and shots while it loots: an add that hits it at the corpse used to find it unable
			// to drink for the whole window (FPC-709). Auto skills stay off, they only run while the auto hunt plays.
		}
		if ((data.livingBotId != 0) && !data.autopilot)
		{
			final long exp = phantom.getExp();
			final long gained = (data.hotExpSeen > 0) ? Math.max(0, exp - data.hotExpSeen) : 0;
			data.hotExpSeen = exp;
			final int killed = (phantom.getTarget() == null) ? -1 : phantom.getTarget().getObjectId();
			// FPC-740: the kill, and the adena picked up since the last one (a drop in its purse, spent in town, counts as none), go to its row.
			final long purse = phantom.getAdena();
			final long earned = (data.hotAdenaSeen >= 0) ? Math.max(0L, purse - data.hotAdenaSeen) : 0L;
			data.hotAdenaSeen = purse;
			LivingPopulationManager.getInstance().hotKill(data.livingBotId, earned);
			HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.KILL, "HP " + Math.round(phantom.getCurrentHpPercent()) + "%, MP " + Math.round(phantom.getCurrentMpPercent()) + "%, exp " + gained + PhantomHunterV2.finishLearning(phantom, data, killed));
		}
		phantom.setTarget(null);
		data.huntPauseUntil = now + Rnd.get((int) POST_KILL_DELAY_MIN, (int) POST_KILL_DELAY_MAX);
		data.lootCapAt = now + LOOT_WALK_MAX;
		if (data.mage && ((data.lastMobX != 0) || (data.lastMobY != 0)))
		{
			final Location loot = GeoEngine.getInstance().getValidLocation(phantom, new Location(data.lastMobX, data.lastMobY, phantom.getZ()));
			phantom.setRunning();
			phantom.getAI().setIntention(Intention.MOVE_TO, loot);
		}
		else
		{
			phantom.getAI().setIntention(Intention.IDLE);
		}
	}

	/**
	 * Collects the nearest reachable ground drop for a phantom during its post-kill loot window: walks to it and, once
	 * close enough, picks it up. Mirrors the native AutoPlay pickup filters (spawned, not on the ignore list,
	 * geo-reachable, and either unprotected or owned by this phantom) - needed because that native pickup only runs
	 * when a phantom has no target, which the hunt loop almost never allows.
	 * @return {@code true} while it is still handling a drop (moving toward one or having just picked one up), so the
	 *         caller keeps the loot window open; {@code false} when nothing pickable is in range.
	 */
	private boolean grabLoot(Player phantom, PhantomData data)
	{
		if (!phantom.isInventoryUnder90(false))
		{
			return false;
		}
		// Drops lie around the corpse, which can be a cast range away: scan far enough to cover both spots.
		final boolean corpseKnown = (data.lastMobX != 0) || (data.lastMobY != 0);
		final double toCorpse = corpseKnown ? Math.hypot(phantom.getX() - data.lastMobX, phantom.getY() - data.lastMobY) : 0;
		Item best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Item item : World.getInstance().getVisibleObjectsInRange(phantom, Item.class, (int) Math.min(LOOT_SCAN_RANGE + toCorpse, LOOT_SCAN_RANGE * 6)))
		{
			if ((item == null) || !item.isSpawned() || AutoPlayConfig.IGNORED_AUTO_PICK_ITEMS.contains(item.getId()))
			{
				continue;
			}
			if ((phantom.calculateDistance2D(item) > LOOT_SCAN_RANGE) && (!corpseKnown || (Math.hypot(item.getX() - data.lastMobX, item.getY() - data.lastMobY) > LOOT_SCAN_RANGE)))
			{
				continue; // near neither the phantom nor its last kill: not its drop
			}
			if (!item.getDropProtection().tryPickUp(phantom)) // isProtected() is the auto-destroy flag, not loot rights (FPC-309)
			{
				continue; // someone else's drop-protection window - not ours to take
			}
			if (!GeoEngine.getInstance().canMoveToTarget(phantom.getX(), phantom.getY(), phantom.getZ(), item.getX(), item.getY(), item.getZ(), phantom.getInstanceId()))
			{
				continue; // unreachable - skip so the loot window can close instead of looping on it
			}
			final double distance = phantom.calculateDistance2D(item);
			if (distance < bestDistance)
			{
				bestDistance = distance;
				best = item;
			}
		}
		if (best == null)
		{
			return false;
		}
		if (bestDistance > LOOT_PICKUP_RANGE)
		{
			if (!phantom.isMoving())
			{
				phantom.setRunning();
				phantom.getAI().setIntention(Intention.MOVE_TO, best);
			}
			return true; // still walking to the drop
		}
		final long adenaBefore = phantom.getAdena();
		final org.l2jmobius.gameserver.model.item.ItemTemplate picked = best.getTemplate();
		phantom.doPickupItem(best);
		if ((data.livingBotId != 0) && !best.isSpawned() && org.l2jmobius.gameserver.livingpop.TownTalk.goodDrop(picked.getReferencePrice(), picked.isStackable(), picked.getId() == 57))
		{
			org.l2jmobius.gameserver.livingpop.LivingPopulationManager.getInstance().noteTownTalkDrop(data.livingBotId, picked.getName()); // something to tell in town (FPC-718)
		}
		org.l2jmobius.gameserver.livingpop.AdenaBoostPickup.after(phantom, adenaBefore); // living bot adena boost (FPC-688)
		return true; // picked one up (or attempted); more may remain for the next tick
	}

	/** Begins the initial fan-out: marks the phantom dispersing and sends it toward its area's perimeter. */
	void beginDisperse(Player phantom, PhantomData data)
	{
		data.dispersing = true;
		data.disperseUntil = System.currentTimeMillis() + DISPERSE_DURATION;
		data.resting = false;
		data.huntPauseUntil = 0;
		setClaimedMob(data, 0);
		if (phantom.isSitting())
		{
			phantom.standUp();
		}
		disperseMove(phantom, data);
	}

	/** Pushes a phantom outward from its group's centre toward the perimeter (with jitter) so the group fans out. */
	private void disperseMove(Player phantom, PhantomData data)
	{
		final Location center = (data.population != null) ? data.population.center : data.home;
		final int radius = (data.population != null) ? Math.max(ROAM_MIN_DISTANCE + 100, data.population.radius) : ROAM_RADIUS;
		final double dx = phantom.getX() - center.getX();
		final double dy = phantom.getY() - center.getY();
		final double outward = (Math.hypot(dx, dy) < 1) ? (Rnd.nextDouble() * 2 * Math.PI) : Math.atan2(dy, dx);
		Location fallback = null;
		for (int attempt = 0; attempt < ROAM_ATTEMPTS; attempt++)
		{
			// +-45 degrees of jitter around the outward heading so a clustered group spreads in a fan, not a line.
			final double angle = outward + ((Rnd.nextDouble() - 0.5) * (Math.PI / 2));
			final int distance = (int) (radius * (DISPERSE_MIN_RADIUS_PCT + (Rnd.nextDouble() * (1.0 - DISPERSE_MIN_RADIUS_PCT))));
			final int x = center.getX() + (int) (Math.cos(angle) * distance);
			final int y = center.getY() + (int) (Math.sin(angle) * distance);
			final Location destination = GeoEngine.getInstance().getValidLocation(phantom, new Location(x, y, center.getZ()));
			if (fallback == null)
			{
				fallback = destination;
			}
			if (GeoEngine.getInstance().canMoveToTarget(phantom.getX(), phantom.getY(), phantom.getZ(), destination.getX(), destination.getY(), destination.getZ(), phantom.getInstanceId()))
			{
				phantom.setRunning();
				phantom.getAI().setIntention(Intention.MOVE_TO, destination);
				return;
			}
		}
		if (fallback != null)
		{
			phantom.setRunning();
			phantom.getAI().setIntention(Intention.MOVE_TO, fallback);
		}
	}

	/** @return {@code true} if a real, client-connected player is fighting this monster (phantoms must defer). */
	private static boolean isContestedByPlayer(Monster monster, Player hunter)
	{
		// Phantoms/offline players have no client; only a genuine player counts as "the player is hitting it". The hunter
		// itself and its own party never count: an autopilot hunter IS a real player, and deferring to itself made it drop
		// every mob the moment the mob turned on it or it landed a hit (an ordinary phantom has no client, so for it this
		// changes nothing).
		final WorldObject monsterTarget = monster.getTarget();
		if ((monsterTarget instanceof Player) && !((Player) monsterTarget).isInOfflineMode() && !isOwnSide(hunter, (Player) monsterTarget))
		{
			return true;
		}
		// getTarget() alone misses it once a phantom has locked the mob (the mob then targets the phantom), so
		// also honour the aggro list: if any real player has put damage/hate on it, the phantom yields.
		for (Creature attacker : monster.getAggroList().keySet())
		{
			if (attacker.isPlayer() && !attacker.asPlayer().isInOfflineMode() && !isOwnSide(hunter, attacker.asPlayer()))
			{
				return true;
			}
		}
		return false;
	}

	/** @return whether this player is the hunter itself or a member of the hunter's party */
	private static boolean isOwnSide(Player hunter, Player player)
	{
		return (player == hunter) || ((hunter.getParty() != null) && hunter.getParty().containsPlayer(player));
	}

	/** Drops a phantom's current target and stops its attack so AutoPlay re-selects a free monster. */
	/** @return whether AutoPlay's own pickup pass has a drop to walk to (same rules as its pickup block). */
	private static boolean autoPlayWillLoot(Player phantom)
	{
		if (!phantom.getAutoPlaySettings().doPickup() || !phantom.isInventoryUnder90(false))
		{
			return false;
		}
		for (Item item : World.getInstance().getVisibleObjectsInRange(phantom, Item.class, 200))
		{
			if ((item != null) && item.isSpawned() && !AutoPlayConfig.IGNORED_AUTO_PICK_ITEMS.contains(item.getId()) && item.getDropProtection().tryPickUp(phantom) && GeoEngine.getInstance().canMoveToTarget(phantom.getX(), phantom.getY(), phantom.getZ(), item.getX(), item.getY(), item.getZ(), phantom.getInstanceId()))
			{
				return true;
			}
		}
		return false;
	}

	void yieldTarget(Player phantom)
	{
		if (phantom.getAI().getIntention() == Intention.ATTACK)
		{
			phantom.getAI().setIntention(Intention.IDLE);
		}
		phantom.setTarget(null);
	}

	/** @return {@code true} if the phantom currently has a living monster target (engaged - don't rest). */
	static boolean hasLiveMonsterTarget(Player phantom)
	{
		final WorldObject target = phantom.getTarget();
		return (target instanceof Monster) && !((Monster) target).isDead();
	}

	/**
	 * Walks an idle phantom to a random reachable spot inside its home area, so the next native AutoPlay
	 * scan can find monsters it could not previously reach. Without this a phantom that runs out of nearby
	 * mobs just stands still, because AutoPlay never roams beyond its own search radius.
	 */
	void roam(Player phantom, PhantomData data)
	{
		final int radius = (data.population != null) ? Math.max(ROAM_MIN_DISTANCE + 100, data.population.radius) : ROAM_RADIUS;
		Location fallback = null;
		for (int attempt = 0; attempt < ROAM_ATTEMPTS; attempt++)
		{
			final double angle = Rnd.nextDouble() * 2 * Math.PI;
			final int distance = Rnd.get(ROAM_MIN_DISTANCE, radius);
			final int x = data.home.getX() + (int) (Math.cos(angle) * distance);
			final int y = data.home.getY() + (int) (Math.sin(angle) * distance);
			final Location destination = GeoEngine.getInstance().getValidLocation(phantom, new Location(x, y, data.home.getZ()));
			if (fallback == null)
			{
				fallback = destination;
			}
			if (GeoEngine.getInstance().canMoveToTarget(phantom.getX(), phantom.getY(), phantom.getZ(), destination.getX(), destination.getY(), destination.getZ(), phantom.getInstanceId()))
			{
				phantom.setRunning();
				phantom.getAI().setIntention(Intention.MOVE_TO, destination);
				return;
			}
		}
		if (fallback != null)
		{
			phantom.setRunning();
			phantom.getAI().setIntention(Intention.MOVE_TO, fallback);
		}
	}

	/** @return {@code true} if a live monster is close enough that the phantom should not sit to rest. */
	static boolean isMonsterNear(Player phantom)
	{
		for (Monster monster : World.getInstance().getVisibleObjectsInRange(phantom, Monster.class, REST_DANGER_RANGE))
		{
			if (!monster.isDead())
			{
				return true;
			}
		}
		return false;
	}

	/** Sits the phantom down to regenerate, pausing the auto-hunt while it rests. */
	void startRest(Player phantom)
	{
		// Stop both unconditionally: the OOM-mage path may have already stopped AutoPlay on its own, and a
		// sitting phantom must not keep an AutoUse task trying to act.
		if (phantom.isAutoPlaying())
		{
			AutoPlayTaskManager.getInstance().stopAutoPlay(phantom);
		}
		AutoUseTaskManager.getInstance().stopAutoUseTask(phantom);
		if (!phantom.isSitting())
		{
			// sitDown(false): a phantom mage's lingering cast flag would otherwise hit the "Cannot sit while
			// casting" guard in sitDown(true) and never rest.
			phantom.abortCast();
			phantom.sitDown(false);
		}
	}

	/** Stands the phantom back up and resumes the auto-hunt after resting. */
	void endRest(Player phantom)
	{
		if (phantom.isSitting())
		{
			phantom.standUp();
		}
		wake(phantom);
	}

	/**
	 * Genuine, client-connected players (excludes phantoms and offline shops, which have no client). A dead player still
	 * counts: the player is still there watching, and the phantoms nearby used to park until the player got up (FPC-290).
	 */
	static List<Player> onlineObservers()
	{
		final List<Player> observers = new ArrayList<>();
		for (Player player : World.getInstance().getPlayers())
		{
			if (!player.isInOfflineMode() && !player.isBotIgnored()) // a module's test dummy never wakes a sleeping bot
			{
				observers.add(player);
			}
		}
		return observers;
	}

	/** Distance to the closest observer, or {@code MAX_VALUE} if there are none. */
	static double nearestObserverDistance(Player phantom, List<Player> observers)
	{
		double best = Double.MAX_VALUE;
		for (Player observer : observers)
		{
			final double distance = phantom.calculateDistance2D(observer);
			if (distance < best)
			{
				best = distance;
			}
		}
		return best;
	}

	/** Resumes the native auto-hunt for a phantom a real player has approached. */
	void wake(Player phantom)
	{
		if (phantom.isSitting())
		{
			phantom.standUp();
		}
		phantom.setRunning();
		if (!phantom.isAutoPlaying())
		{
			AutoPlayTaskManager.getInstance().startAutoPlay(phantom);
			AutoUseTaskManager.getInstance().startAutoUseTask(phantom);
		}
	}

	/** Pauses the auto-hunt and freezes a phantom that no real player is near (saves the per-tick cost). */
	void sleep(Player phantom)
	{
		if (phantom.isAutoPlaying())
		{
			AutoPlayTaskManager.getInstance().stopAutoPlay(phantom);
			AutoUseTaskManager.getInstance().stopAutoUseTask(phantom);
		}
		phantom.getAI().setIntention(Intention.IDLE); // stop any in-progress movement so it parks
	}

	/** Brings a dead phantom back to full health at its home spot and resumes the auto-hunt. */
	void revive(PhantomData data)
	{
		final Player phantom = data.player;
		phantom.doRevive();
		phantom.setCurrentHp(phantom.getMaxHp());
		phantom.setCurrentMp(phantom.getMaxMp());
		phantom.setCurrentCp(phantom.getMaxCp());
		phantom.teleToLocation(data.home);
		phantom.onTeleported(); // a clientless player stays decayed and frozen until this runs
		phantom.setRunning();
		data.deadSince = 0;
		// AutoPlay keeps the player pooled across death; only restart if it somehow dropped out.
		if (!phantom.isAutoPlaying())
		{
			AutoPlayTaskManager.getInstance().startAutoPlay(phantom);
			AutoUseTaskManager.getInstance().startAutoUseTask(phantom);
		}
	}
}
