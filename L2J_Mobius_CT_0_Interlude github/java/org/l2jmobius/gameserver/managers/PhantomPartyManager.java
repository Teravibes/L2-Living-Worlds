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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.data.xml.PetSkillData;
import org.l2jmobius.gameserver.ai.Action;
import org.l2jmobius.gameserver.config.custom.AutoPlayConfig;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.NpcConfig;
import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.managers.PhantomManager.PartyRole;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Cubic;
import org.l2jmobius.gameserver.model.actor.instance.Defender;
import org.l2jmobius.gameserver.model.actor.instance.Door;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.events.Containers;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.actor.holders.npc.AggroInfo;
import org.l2jmobius.gameserver.model.events.holders.actor.player.inventory.OnPlayerItemAdd;
import org.l2jmobius.gameserver.model.events.holders.actor.player.inventory.OnPlayerItemTransfer;
import org.l2jmobius.gameserver.model.events.holders.actor.player.trade.OnPlayerTradeCancel;
import org.l2jmobius.gameserver.model.events.holders.actor.player.trade.OnPlayerTradeFinish;
import org.l2jmobius.gameserver.model.events.holders.actor.player.trade.OnPlayerTradeStart;
import org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.model.groups.CommandChannel;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.instancezone.Instance;
import org.l2jmobius.gameserver.model.olympiad.Olympiad;
import org.l2jmobius.gameserver.model.sevensigns.SevenSigns;
import org.l2jmobius.gameserver.model.groups.PartyDistributionType;
import org.l2jmobius.gameserver.model.groups.PartyMessageType;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.type.WeaponType;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.skill.AbnormalType;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.stats.Formulas;
import org.l2jmobius.gameserver.model.skill.targets.TargetType;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.modules.ModuleSupport;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.network.serverpackets.SocialAction;
import org.l2jmobius.gameserver.util.LocationUtil;

/**
 * Recruited combat-party brain.
 * <p>
 * When a real player shouts an LFM/LFP, {@link FakePlayerChatManager} parses the wanted roles and calls
 * {@link #recruitFromShout}. For each open slot this manager spawns a level-matched combat phantom of that role
 * (via {@link PhantomManager#spawnPartyMember}) a little way off, out of sight, then walks it to the player and
 * has it ask for an invite - so it reads as a real player who saw the shout and jogged over, not an NPC popping
 * into existence. The invite is auto-accepted server-side ({@code RequestJoinParty} -> {@link #onInvited}).
 * <p>
 * Once partied, a member follows the leader and (default) <b>assists</b> the leader's target - the party focus-
 * fires together; an "attack freely" order flips it to hunt nearby mobs on its own. Healers heal the hurt party
 * member and raise the dead; buffers keep the whole party buffed. Everything is rule-based and works with the
 * LLM brain offline; free-form orders fall through to the brain for a natural reply only when it is online.
 */
public class PhantomPartyManager
{
	private PhantomPartyMembership _phantomPartyMembership; // made on first use: holds only this manager, so a second copy made by a racing thread is harmless

	PhantomPartyMembership phantomPartyMembership()
	{
		PhantomPartyMembership helper = _phantomPartyMembership;
		if (helper == null)
		{
			helper = new PhantomPartyMembership(this);
			_phantomPartyMembership = helper;
		}
		return helper;
	}

	private PhantomPartyCommands _phantomPartyCommands; // made on first use: holds only this manager, so a second copy made by a racing thread is harmless

	PhantomPartyCommands phantomPartyCommands()
	{
		PhantomPartyCommands helper = _phantomPartyCommands;
		if (helper == null)
		{
			helper = new PhantomPartyCommands(this);
			_phantomPartyCommands = helper;
		}
		return helper;
	}

	private PhantomPartyMovement _phantomPartyMovement; // made on first use: holds only this manager, so a second copy made by a racing thread is harmless

	PhantomPartyMovement phantomPartyMovement()
	{
		PhantomPartyMovement helper = _phantomPartyMovement;
		if (helper == null)
		{
			helper = new PhantomPartyMovement(this);
			_phantomPartyMovement = helper;
		}
		return helper;
	}

	private PhantomPartySupport _phantomPartySupport; // made on first use: holds only this manager, so a second copy made by a racing thread is harmless

	PhantomPartySupport phantomPartySupport()
	{
		PhantomPartySupport helper = _phantomPartySupport;
		if (helper == null)
		{
			helper = new PhantomPartySupport(this);
			_phantomPartySupport = helper;
		}
		return helper;
	}

	private PhantomPartyLoot _phantomPartyLoot; // made on first use: holds only this manager, so a second copy made by a racing thread is harmless

	PhantomPartyLoot phantomPartyLoot()
	{
		PhantomPartyLoot helper = _phantomPartyLoot;
		if (helper == null)
		{
			helper = new PhantomPartyLoot(this);
			_phantomPartyLoot = helper;
		}
		return helper;
	}

	private PhantomPartyRaidCoordinator _phantomPartyRaidCoordinator; // made on first use: holds only this manager, so a second copy made by a racing thread is harmless

	PhantomPartyRaidCoordinator phantomPartyRaidCoordinator()
	{
		PhantomPartyRaidCoordinator helper = _phantomPartyRaidCoordinator;
		if (helper == null)
		{
			helper = new PhantomPartyRaidCoordinator(this);
			_phantomPartyRaidCoordinator = helper;
		}
		return helper;
	}

	static final Logger LOGGER = Logger.getLogger(PhantomPartyManager.class.getName());

	/**
	 * Raid combat trace. When on, the manager logs (to the gameserver log) a periodic snapshot of every party with a
	 * raid boss engaged - boss HP and who it's hating, plus each member's role/HP/MP/action - and event lines for
	 * taunts, heals, res and deaths. Raid-only, so it's silent during normal farming. Toggle live with
	 * {@code //phantom debug on|off} (or the {@code //debug_on} / {@code //debug_off} shortcuts). Defaults off;
	 * turn it on for a raid session when a trace is needed, so a normal live server does not carry the log cost.
	 */
	public static volatile boolean DEBUG = false;
	private static final long RAID_LOG_INTERVAL = 1500; // throttle for the periodic snapshot
	private long _lastRaidLog;

	private static final long TICK_INTERVAL = 1000;
	// A clientless phantom's cast flag can stick set after a skill has actually finished. Past this window (longer than
	// any melee playstyle skill's cast/hit time) the flag is treated as stale so the member's auto-attack resumes
	// instead of standing idle "mid-cast" - the freeze a low-MP dagger showed when its only skill was gated out.
	private static final long CAST_FLAG_STALE_MS = 1500;
	static final int MAX_PER_REQUEST = 8; // a full party (minus the leader) from one shout, slots permitting
	static final int APPROACH_MIN = 700; // how far out a recruit spawns before walking in (close, so a raid party assembles fast)
	static final int APPROACH_MAX = 1300;
	// Outside a peace zone (open field, dungeon) the long walk-in is fragile: a random far anchor can land in a wall,
	// off a ledge, or in another room, and a recruit jogging hundreds of units through mob packs aggros them or gets
	// stuck. There a recruit instead spawns right beside the leader (this offset band), on a geo-validated reachable
	// tile, and reports in on the spot. The charming walk-in is kept only in peace zones (towns), where it is safe and
	// other players can see it.
	static final int ADJACENT_MIN = 60;
	static final int ADJACENT_MAX = 130;
	private static final long ARRIVE_RANGE = 220; // close enough to the leader to say "here, inv me"
	private static final long RECRUIT_TIMEOUT = 150000; // give up + despawn if never invited within this window
	static final long SPAWN_STAGGER = 500; // small gap so arrivals don't pop on one tile, but a full comp still assembles in a few seconds
	static final int FOLLOW_RANGE = 250;
	// Formation follow: each member keeps a STABLE personal slot (own compass direction + distance) around the
	// leader and moves to that slot, instead of the engine FOLLOW intention aimed at the leader itself - which
	// walked every member to within 50-100 of the same point on the same 1s heartbeat, so they stacked on one tile
	// and lurched in perfect sync. The slot band tops out so a settled member still counts as "arrived" for the
	// invite check (max slot 110 + tolerance 60 <= ARRIVE_RANGE 220).
	private static final int FORMATION_MIN_DIST = 50;
	static final int FORMATION_MAX_DIST = 110;
	static final int FORMATION_TOLERANCE = 60; // settled when this close to the slot - don't micro-adjust
	static final int FORMATION_REISSUE_DELTA = 50; // re-path only when the slot moved this far (leader ran on)
	private static final int MOVE_JITTER_MAX = 700; // per-member idle->move delay so the party doesn't lurch as one
	static final int CATCHUP_TP_RANGE = 2000; // fallen this far behind the follow target: teleport to catch up
	static final int LEASH_RANGE = 1400; // free-hunting member is pulled back if it strays this far
	static final long TRAVEL_GRACE = 180000; // after a "go to X" order, wait at the spot this long for the leader
	private static final int REGROUP_RANGE = 1500; // ...resuming normal follow once the leader arrives within this
	static final int SUPPORT_RANGE = 900; // heal/buff/res only when the target is this close
	static final int REBUFF_MAX_REFUSALS = 3; // a forced rebuff skips a buff the server refused this many times in a row
	static final int ASSIST_MAX_RANGE = 2200; // don't assist a mob the leader targeted across the map
	static final int DANGER_RANGE = 700;
	private static final int PARTY_DEFENSE_RANGE = 900; // how far around the leader a mob on the party is noticed and answered
	// FakePlayerPartyPickup: after a fight a member collects ground drops this close to it...
	static final int PARTY_LOOT_SCAN_RANGE = SUPPORT_RANGE;
	static final int PARTY_LOOT_PICKUP_RANGE = 40; // ...picking each one up once this close...
	static final long PARTY_LOOT_CLAIM_MAX = 6000; // ...and giving up on a drop it could not reach in this long
	static final int RAID_TANK_DANGER_PERCENT = 75; // under a raid a tank this low is healed before a res or recharge starts
	static final int BUFF_REFRESH_SECONDS = 20;
	static final int CASTER_CAST_RANGE = 650; // a nuker walks IN to within this of the assist target so it nukes from range, never melees
	static final int[] SUPPORT_MELEE_SKILLS = // Warcryer-line melee openers: Hammer Crush (stun), Steal Essence (drain)
	{
		260,
		1245
	};
	static final int SUPPORT_MELEE_SKILL_MP = 60; // a Warcryer only spends MP on these above this percent, so its buffs never run dry
	static final int CASTER_NUKE_MIN_RANGE = 400; // a spell reaching at least this counts as a ranged nuke when working out where a caster stands
	static final int CASTER_REACH_SLACK = 40; // a caster holds within its spell reach plus this (the playstyle's own reach check allows 60 plus collision)
	static final int CASTER_RANGE_TOLERANCE = 150; // ...and stands and casts anywhere inside CAST_RANGE + this, never backing off as the mob closes
	static final int CASTER_MIN_MP = 20; // below this percent a nuker stops casting and rests instead of meleeing
	static final int CASTER_SPREAD_STEP = 110; // lateral spacing between casters so several don't stack and eat one AoE
	static final int RAID_BACKLINE_RANGE = 720; // raid ranged/support lane: far enough to avoid melee AoE, close enough for heals
	static final int RAID_BACKLINE_TOLERANCE = 140;
	static final int RAID_SPREAD_STEP = 140;
	// Raid ring (FPC-474): ranged members hold fixed slots on a circle around a raid boss (PhantomRaidRing).
	static final int RING_SLOT_SLACK = 40; // degrees off its slot a member may stand before it moves
	static final int RING_DANGER_MARGIN = 120; // stand this far past the boss's round area attack when reach allows
	static final int RING_REACH_INSET = 60; // a new stand point sits this far inside the member's reach
	static final int RING_ARRIVED = 60; // this close to its stand point it has arrived
	static final int RING_STALL_TICKS = 5; // ticks spent chasing a slot before it fights from where it is
	// Allied parties (FPC-475): whole bot parties in the player's command channel, under the player's orders.
	static final int MAX_ALLIED_PARTIES = PhantomAlliedRules.MAX_ALLIED_PARTIES;
	static final int STRATEGY_GUIDE_ID = 8871; // with FakePlayerAlliedRetailChannel, lets a player form a command channel
	static final int CLAN_IMPERIUM_ID = 391;
	static final int ALLIED_LEVEL_SPREAD = 2; // allied phantoms roll their level this far around the player's
	static final int RING_SUPPORT_HEAL_RANGE = 600; // a healer's slot stays this close to the tank (most heals reach 600)
	static final int[] RING_ANGLE_TRIES = { 0, 15, -15, 30, -30 }; // angles tried beside a blind or blocked slot
	static final int LOS_STEP = 150; // when a backline stand point can't see the boss, pull it this much closer and retry
	static final int LOS_STEP_MIN = 200; // closest a ranged member is pulled in to regain line of sight (still outside melee)
	// Archers must hold INSIDE bow reach (the generic 720 backline is past a bow's ~500 range, so they could never fire
	// from it - the big ranged DPS bug). Hold range is derived from the bow's actual reach; the spread is tighter than
	// the caster lane so the outer lanes (radial + lateral) still land within reach.
	static final int ARCHER_RANGE_MARGIN = 80; // hold this far inside the bow's reach so it actually shoots
	private static final int ARCHER_BACKLINE_TOLERANCE = 110;
	private static final int ARCHER_SPREAD_STEP = 70;
	static final int MP_REST_SIT = PhantomPartyDowntime.MP_SIT; // a caster may still finish a fight below this when a skill is available
	static final Pattern SIT_ORDER = Pattern.compile("\\bsit(?:\\s+down)?\\b"); // "sit" / "sit down" as a whole word, not "sitting" or "situation"
	static final long MOVE_ASIDE_STAND_DELAY = 2600; // a sitting member told to "move" steps aside once it is up
	static final String[] MOVE_ASIDE_REPLIES =
	{
		"oops, moving",
		"sry",
		"my bad",
		"moving"
	};
	static final long STAND_SUPPRESS = 30000; // a "stand" order keeps it on its feet this long before auto-rest resumes
	private static final long OFFLINE_GRACE = 120000;
	// A member found outside its owner's party is put back into it for this long before it is let go (a stale or lost party flag
	// must not make a recruit vanish a second after it joined).
	private static final long PARTY_LOST_GRACE = 5000;
	static final long BRB_GRACE = 360000;
	private static final long CORPSE_GRACE = 60000; // keep a fallen member as a raisable corpse this long before despawning it
	private static final long SIEGE_RESPAWN_MS = 15000; // in a running siege, how long a fallen member waits for a res before going back to its HQ flag
	static final int RES_CLAIM_MS = 4500; // one rezzer claims a corpse long enough for the cast/request to land
	private static final long POST_RES_HOLD_MS = 6500; // after a tank battle-res, hold DPS while it is healed and regains hate
	static final int POST_RES_TANK_READY_PERCENT = 85;
	static final int RES_SKILL_ID = 1016; // Resurrection (granted to healers on spawn)
	static final int RES_SCROLL_ID = 737; // Scroll of Resurrection: the item a recruit carries as a fallback rez
	static final int RES_SCROLL_CAST_RANGE = 400; // skill 2014's cast range - a scroll-rezzer closes to this first
	static final int RES_SCROLL_CLAIM_MS = 16000; // hold the corpse claim across the scroll's long (~15s) cast so no second scroll is burned on it
	// Knight cubics (Temple Knight / Shillien Knight trees). A knight keeps its core cubic (Life / Vampiric) up on its own
	// and summons the others only when the leader asks. The mass cubic summons (Warlock, Elemental and Phantom Summoner) are ordered as "mass storm / aqua / phantom".
	static final int SUMMON_STORM_CUBIC = 10;
	static final int SUMMON_VAMPIRIC_CUBIC = 22;
	static final int SUMMON_PHANTOM_CUBIC = 33;
	static final int SUMMON_LIFE_CUBIC = 67;
	static final int SUMMON_VIPER_CUBIC = 278;
	private static final int SUMMON_ATTRACTIVE_CUBIC = 449;
	static final int SUMMON_BINDING_CUBIC = 1279;
	static final int SUMMON_AQUA_CUBIC = 1280;
	static final int SUMMON_SPARK_CUBIC = 1281;
	static final int SUMMON_MASS_STORM_CUBIC = 1328;
	static final int SUMMON_MASS_AQUA_CUBIC = 1329;
	static final int SUMMON_MASS_PHANTOM_CUBIC = 1330;
	static final Map<Integer, Integer> CUBIC_BY_SKILL = Map.ofEntries( //
		Map.entry(SUMMON_STORM_CUBIC, Cubic.STORM_CUBIC), //
		Map.entry(SUMMON_VAMPIRIC_CUBIC, Cubic.VAMPIRIC_CUBIC), //
		Map.entry(SUMMON_PHANTOM_CUBIC, Cubic.POLTERGEIST_CUBIC), // Phantom Cubic's stock id is POLTERGEIST_CUBIC
		Map.entry(SUMMON_LIFE_CUBIC, Cubic.LIFE_CUBIC), //
		Map.entry(SUMMON_VIPER_CUBIC, Cubic.VIPER_CUBIC), //
		Map.entry(SUMMON_ATTRACTIVE_CUBIC, Cubic.ATTRACT_CUBIC), //
		Map.entry(SUMMON_BINDING_CUBIC, Cubic.BINDING_CUBIC), //
		Map.entry(SUMMON_AQUA_CUBIC, Cubic.AQUA_CUBIC), //
		Map.entry(SUMMON_SPARK_CUBIC, Cubic.SPARK_CUBIC), //
		Map.entry(SUMMON_MASS_STORM_CUBIC, Cubic.STORM_CUBIC), //
		Map.entry(SUMMON_MASS_AQUA_CUBIC, Cubic.AQUA_CUBIC), //
		Map.entry(SUMMON_MASS_PHANTOM_CUBIC, Cubic.POLTERGEIST_CUBIC)); // the mass summons give the same cubics to the whole party
	static final int CUBIC_CRYSTAL_ID = PhantomServitorRules.CUBIC_CRYSTAL_ID; // Crystal: D-Grade, consumed by every cubic summon (3-20 each)
	static final int CUBIC_CRYSTAL_STOCK = 1000; // top-up when a knight runs short, like the buffers' reagent stock
	// "drop / no / stop / dismiss the viper cubic": remove a cubic instead of summoning it.
	static final Pattern DROP_CUBIC = Pattern.compile("\\b(no|drop|remove|unsummon|dismiss|lose|stop|cancel|without)\\b|don'?t");
	static final long SUMMON_ORDER_MS = 60000; // a Summon Friend order that cannot be carried out is dropped after this
	static final int SERVITOR_CRYSTAL_STOCK = 300; // top-up per crystal grade for a summoner, like the knights' cubic crystals
	static final int SERVITOR_CRYSTAL_LOW = 60;
	static final int AGGRESSION_ID = 28; // single-target taunt (knight tree) - "provokes a target to attack"
	static final int AURA_OF_HATE_ID = 18; // AoE taunt (knight tree) - "provokes nearby enemies to attack"
	private static final int THREAT_SCAN_RANGE = 1000; // how far a tank looks for a mob loose on a squishy party member
	static final long TAUNT_REFRESH_MS = 6000; // while already top of aggro, only re-taunt this often (its auto-attacks hold hate; spamming taunt just drains MP)
	static final long TAUNT_MIN_INTERVAL = 1500; // floor between ANY two taunts, so the tank auto-attacks in between instead of taunt-spamming and standing idle (the post-res behaviour)
	static final int RECHARGE_ID = 1013; // Recharge - an Elder/Shillien Elder refills a party caster's MP
	static final int RECHARGE_MP_PERCENT = 45; // recharge a mana-user below this MP%
	static final int RECHARGE_RAID_MP_PERCENT = 65; // raid support starts battery work before healers are already dry
	private static final long CAST_WATCHDOG_FLOOR_MS = 6000; // never abort a cast sooner than this (covers every fast cast)
	private static final long CAST_WATCHDOG_MARGIN_MS = 2000; // slack over a slow cast's own duration before it counts as wedged
	// Raid tactics: kill-order, AoE step-out and debuff cleanse (all raid-gated, so normal farming is unaffected).
	static final int AOE_MIN_RADIUS = 150; // treat a raid cast as "AoE" if its affect radius is at least this (also catches splash on single-target skills)
	static final int AOE_STEP_MARGIN = 250; // ...and step this far PAST the blast radius when getting clear
	static final int PURIFY_ID = 1018; // dispels poison / bleed / paralyze / petrify
	static final int CURE_POISON_ID = 1012;
	static final int CURE_BLEEDING_ID = 61;
	static final int[] CLEANSE_PRIORITY = { PURIFY_ID, CURE_POISON_ID, CURE_BLEEDING_ID };
	static final Set<AbnormalType> CLEANSE_PURIFY = Collections.unmodifiableSet(EnumSet.of(AbnormalType.POISON, AbnormalType.BLEEDING, AbnormalType.PARALYZE, AbnormalType.TURN_STONE));
	static final Set<AbnormalType> CLEANSE_POISON = Collections.unmodifiableSet(EnumSet.of(AbnormalType.POISON));
	static final Set<AbnormalType> CLEANSE_BLEEDING = Collections.unmodifiableSet(EnumSet.of(AbnormalType.BLEEDING));
	// If a raid's tank corpse expires unraised (or the party simply has none), mayAttackRaid held every non-tank
	// member forever with no visible way out but the player guessing "all attack". Fail open after this long instead.
	static final long NO_TANK_FAILOPEN_MS = 20000;
	// FakePlayerRaidTankHate: the phantom tank only tops up its hate on a raid it is actually fighting, close by.
	static final int RAID_TANK_HATE_RANGE = 1200;
	// Execute rule: a raid minion in its last sliver may be finished by ANYONE - killing it removes a raid mob
	// from the fight, which outweighs any hate-discipline argument at that HP. (Second Ruell attempt: a Wind add
	// sat at 0-1% HP for two minutes, still swinging, while the gated DPS line watched it.)
	static final int MINION_EXECUTE_PERCENT = 10;

	// Class competence (party plan Bucket 2): songs/dances, archer discipline, tank panic button, dagger
	// positioning, DPS aggro-easing, nuker crowd control.
	// SWS/BD keep their FULL learned song/dance kit running (the whole point of bringing one - and legitimate to
	// maintain mid-raid, unlike 20-minute buffs). Unlike the 20-minute buffs (which the buffer tops up a little
	// before they lapse), a music class re-sings ONLY once its own copy of the effect has fully expired - it lets
	// the cycle die and then rebuilds it, so it is not paying to refresh a song that still has value. The rotation
	// is no longer pinned to a fixed 3: songs and dances share the target's 12-slot music pool (MaxDanceAmount), so
	// resolveSongs caps a member to its SHARE of that pool (see songRotationCap) - a SwS and a BD in the same party
	// split it instead of evicting each other's music in an endless re-cast loop.
	static final int SONG_REACH = 1000; // a song/dance's affectRange: party members farther than this from the singer get nothing (FPC-615)
	static final int MUSIC_POOL_SLOTS = 12; // MaxDanceAmount: songs + dances share one 12-slot pool per target
	// All Interlude songs are party buffs, so the singer auto-maintains every one it has learned (best-value first;
	// resolveSongs filters to what it actually knows). A specific song can also be asked for by name (requestedSong).
	static final int[] SINGER_SONGS =
	{
		269, // Song of Hunter (crit rate)
		264, // Song of Earth (p.def)
		304, // Song of Vitality (max HP)
		267, // Song of Warding (m.def)
		268, // Song of Wind (speed)
		305, // Song of Vengeance (damage reflect)
		270, // Song of Invocation (max MP)
		265, // Song of Life (HP regen)
		306, // Song of Flame Guard (fire resist)
		308, // Song of Storm Guard (wind resist)
		266, // Song of Water (water resist)
		349, // Song of Renewal (shorter re-use/cast penalties)
		363, // Song of Meditation (MP regen)
		364 // Song of Champion (P.Atk / Atk. speed)
	};
	// Bladedancer dances, melee-comp order. Party-beneficial dances only: the self-only Siren's Dance (365) and
	// Dance of Shadows (366, silent-move), and the offensive Dance of Medusa (367, enemy petrify), are left OUT of
	// the auto rotation - they are still castable on an explicit by-name request (requestedSong).
	static final int[] DANCER_DANCES =
	{
		275, // Dance of Fury (atk. speed)
		271, // Dance of the Warrior (p.atk)
		274, // Dance of Fire (crit damage)
		310, // Dance of the Vampire (HP drain on hit)
		276, // Dance of Concentration (cast speed)
		273, // Dance of the Mystic (m.atk)
		272, // Dance of Inspiration (bow power)
		277, // Dance of Light
		311, // Dance of Protection
		307, // Dance of Aqua Guard (water resist)
		309 // Dance of Earth Guard (earth resist)
	};
	static final int[] DANCER_DANCES_MAGE = // mage-heavy comp: feed the casters first
	{
		273, // Dance of the Mystic (m.atk)
		276, // Dance of Concentration (cast speed)
		275, // Dance of Fury (atk. speed)
		271, // Dance of the Warrior (p.atk)
		274, // Dance of Fire (crit damage)
		310, // Dance of the Vampire (HP drain on hit)
		272, // Dance of Inspiration (bow power)
		277, // Dance of Light
		311, // Dance of Protection
		307, // Dance of Aqua Guard (water resist)
		309 // Dance of Earth Guard (earth resist)
	};
	// The leader's "mage dance" / "fighter songs" sets (FPC-609): only what helps that kind of party, so no slot of the
	// 12 slot music pool goes to a song the party does not use. Songs and dances reach the whole party, so the set is
	// the party's, not one member's.
	static final int[] SINGER_SONGS_MAGE =
	{
		267, // Song of Warding (m.def)
		363, // Song of Meditation (MP regen)
		349, // Song of Renewal (shorter re-use/cast penalties)
		270, // Song of Invocation (max MP)
		264, // Song of Earth (p.def)
		304, // Song of Vitality (max HP)
		268, // Song of Wind (speed)
		265, // Song of Life (HP regen)
		306, // Song of Flame Guard (fire resist)
		308, // Song of Storm Guard (wind resist)
		266 // Song of Water (water resist)
	};
	static final int[] SINGER_SONGS_FIGHTER =
	{
		269, // Song of Hunter (crit rate)
		364, // Song of Champion (P.Atk / Atk. speed)
		264, // Song of Earth (p.def)
		304, // Song of Vitality (max HP)
		268, // Song of Wind (speed)
		267, // Song of Warding (m.def)
		305, // Song of Vengeance (damage reflect)
		349, // Song of Renewal (shorter re-use/cast penalties)
		265, // Song of Life (HP regen)
		306, // Song of Flame Guard (fire resist)
		308, // Song of Storm Guard (wind resist)
		266 // Song of Water (water resist)
	};
	static final int[] DANCER_DANCES_MAGE_ONLY =
	{
		273, // Dance of the Mystic (m.atk)
		276, // Dance of Concentration (cast speed)
		311, // Dance of Protection
		307, // Dance of Aqua Guard (water resist)
		309 // Dance of Earth Guard (earth resist)
	};
	static final int[] DANCER_DANCES_FIGHTER =
	{
		275, // Dance of Fury (atk. speed)
		271, // Dance of the Warrior (p.atk)
		274, // Dance of Fire (crit damage)
		310, // Dance of the Vampire (HP drain on hit)
		272, // Dance of Inspiration (bow power)
		277, // Dance of Light
		311, // Dance of Protection
		307, // Dance of Aqua Guard (water resist)
		309 // Dance of Earth Guard (earth resist)
	};
	/** ownerId -> the song and dance set the leader asked for (FPC-609); no entry runs the set the party's makeup picks. */
	final Map<Integer, PhantomPartyCommandRules.MusicSet> _musicSets = new ConcurrentHashMap<>();
	/** ownerIds whose leader switched the singers' fight songs off ("no songs"); a "sing" order still sings once (FPC-615). */
	final Set<Integer> _songsOff = ConcurrentHashMap.newKeySet();
	final Set<Integer> _sleepOff = ConcurrentHashMap.newKeySet(); // owners whose party casters must not sleep or root on their own ("no sleep", FPC-872)
	/** ownerIds whose leader switched the dancers' fight dances off ("no dances"); a "dance" order still dances once (FPC-615). */
	final Set<Integer> _dancesOff = ConcurrentHashMap.newKeySet();
	// TANK panic button: Ultimate Defense, hand-cast at low HP while still being hit - instead of the AutoUse
	// auto-buff loop burning it the moment it's off cooldown (it's a SELF-target buff, so registerAutoSkills
	// puts it in the auto-buff list; recruits get it parked out of there and cast by the manager).
	private static final int UD_SKILL_ID = 110; // Ultimate Defense (knight tree)
	private static final int UD_HP_PERCENT = 30;
	// Under multi-raid burst the 1s tick can't catch 30% in time (the Ruell tank went 44% -> 5% between two
	// ticks); with two or more raid mobs on the tank the panic button fires this early instead.
	private static final int UD_HP_BURST_PERCENT = 50;
	// ARCHER skill discipline: below the park mark it stops firing skills and plinks with plain soulshotted
	// auto-shots (which still cost a small per-shot bow MP - see manageArcherMp), resuming skills once MP recovers
	// - instead of dumping every skill off cooldown
	// straight into an empty bar. Plus a short human beat before swinging onto the leader's NEW target.
	static final int ARCHER_SKILL_PARK_MP = 30;
	private static final int ARCHER_SKILL_RESUME_MP = 55;
	private static final int BOW_REST_RESUME_SHOTS = 4; // resume firing once this many bow shots' worth of MP is back
	private static final long ASSIST_SWITCH_MIN = 400;
	private static final long ASSIST_SWITCH_MAX = 1200;
	// DPS aggro-easing (raid only): a DPS that rips the boss off the tank holds fire briefly so the taunt can
	// land, rather than dragging the boss around the room by its face. Re-arm floor stops a hold-resume stutter.
	private static final long AGGRO_EASE_MS = 4000;
	private static final long AGGRO_EASE_REARM_MS = 8000;
	// DAGGER rear positioning: slide behind a target that is busy with someone else (backstab arc), face-fight
	// only when the mob turns on the dagger itself.
	static final int REAR_ATTACK_DISTANCE = 45;
	static final int REAR_TOLERANCE = 60;
	static final long REAR_MOVE_GRACE = 1200; // let a rear reposition walk before re-evaluating
	// NUKER crowd control: a loose add beating on a squishy gets slept/rooted before the nuker resumes its DPS.
	private static final int SLEEP_ID = 1069; // Sleep (human/elf/DE nuker 2nd classes)
	private static final int DRYAD_ROOT_ID = 1201; // Dryad Root (fallback where known)
	private static final int STUNNING_SHOT_ID = 101; // archer peel: stun what closed on us (learned from 36)
	private static final int HAMSTRING_SHOT_ID = 354; // ...or slow it, so we can walk away (2nd class up)
	private static final int CC_SCAN_RANGE = 900;
	// ===== Ranged self-preservation (ARCHER / NUKER peel) =====
	// A ranged DD that a mob has latched onto does NOT abandon the party's kill target - focus fire is how a party
	// kills anything. It breaks contact instead: control the attacker, back off to its own range, keep shooting the
	// assist target. Only when that is clearly failing does survival outrank damage and it turns on the attacker.
	private static final int PEEL_SELF_HP_PERCENT = 55; // below this, stop kiting and kill what's chewing on us
	private static final int PEEL_EXECUTE_PERCENT = 15; // ...or just finish the attacker if it's nearly dead anyway
	static final int PEEL_CONTROL_COOLDOWN_MS = 9000; // floor between peel control casts, so it isn't a stun-lock
	static final int PEEL_STEP_BACK = 250; // how far to disengage past the attacker's reach when kiting
	static final int PEEL_MOVE_GRACE = 1500; // let a kite step finish before issuing another
	static final int KITE_STEP_MAX = 250; // a peel step opens the gap by at most this from the CURRENT spot (re-evaluated next tick), so it never snaps onto a distant 650/900 ring
	static final int KITE_MAX_FROM_PARTY = 1100; // ...and never kites past this from the leader - staying inside the group's cleared bubble instead of backing into fresh spawns
	static final int PROTECTOR_REACHED_RANGE = 150; // a support that is this close to its protector has arrived
	// The disable a SUPPORT peels with, best first. Sleep is the cleanest (the mob stops entirely), Dryad Root and
	// Trance are the elf/human alternatives, Dreaming Spirit is the Orc-shaman-line sleep.
	static final int[] SUPPORT_CONTROL_PRIORITY =
	{
		SLEEP_ID,
		1394, // Trance (Eva's Saint / Cardinal line)
		1097, // Dreaming Spirit (Warcryer / Overlord line)
		DRYAD_ROOT_ID
	};
	private static final long CC_COOLDOWN_MS = 15000; // floor between two CC casts by the same nuker

	// Camp-and-pull (party plan Bucket 3): "camp here" plants a fixed anchor at the leader's feet; the party holds
	// there, rests between pulls, and fights only what is brought in. "<name> pull [N]" names the puller, which
	// fetches up to N free mobs back to the camp. Lets the player park a self-running kill camp (and still swing in
	// if they want). Any follow/assist/move order breaks camp.
	static final int CAMP_ENGAGE_RANGE = 700; // a mob this close to the anchor is "at the camp" - fought here
	static final int PULL_SEARCH_RANGE = 1400; // how far the puller ranges from the anchor to find a mob
	public static final int PULL_GRAB_RANGE = 250; // a multi-pull only chains an extra mob this close to the puller
	static final long PULL_TIMEOUT = 12000; // abort a pull run that can't deliver in this long (mob stuck/unreachable)
	static final long PULL_INTERVAL = 4000; // rest beat between one pull dying/arriving and the next fetch
	static final long PULL_TAG_CONFIRM = 2500; // a tag that put no hate on the puller this long after it fired missed (FPC-315)
	static final long PULL_SKIP_MS = 30000; // a mob a run failed to bring home is not pulled again for this long
	static final int PULL_RETREAT_HP = 40; // a puller this hurt recovers at camp before heading out again
	public static final int MAX_PULL_SIZE = 3; // "pull 3" cap - a puller drags at most this many at once

	// "Human touches": level spread, order latency, event barks (proactive party chat), emotes and small talk.
	// A recruit matching the leader spawns at the leader's level +/- this (a real pickup group is never 8 identical
	// levels). An explicit "lfm buffer lvl 57" request stays exact. The level spread is why the raid-curse guard
	// (see RAID_CURSE_LEVEL_GAP / mayAttackRaid) must check EACH member's level against the boss, not the leader's.
	private static final int RECRUIT_LEVEL_SPREAD = 3;
	// Raid-curse guard: the boss curses (paralyses + heavy DoT) any attacker whose level exceeds the boss's by MORE
	// than this. The core check is per attacker (Creature: getLevel() > raid.getLevel() + 8), so a level-spread party
	// can carry one member high enough to be cursed while the leader is fine - that member must never touch the boss.
	static final int RAID_CURSE_LEVEL_GAP = 8;
	// A visible order (follow / stay / stand / tp) lands after a human-ish beat instead of the same instant it was
	// typed. State-flag orders (assist/free, pull, brb...) already take effect on the next 1s tick, so they aren't delayed.
	static final long ORDER_DELAY_MIN = 400;
	static final long ORDER_DELAY_MAX = 1100;
	// Bark throttles: a member speaks up on its own at most this often, and the whole party keeps a floor between
	// ANY two barks - eight bots must never turn party chat into a firehose. Life-cycle replies (answering the
	// player) are not barks and bypass these.
	static final long BARK_MEMBER_COOLDOWN = 45000;
	static final long BARK_PARTY_COOLDOWN = 10000;
	private static final int LOW_HP_BARK_PERCENT = 30; // "getting low here" - once per drop below this...
	private static final int LOW_HP_BARK_CLEAR = 60; // ...re-armed only after recovering above this
	static final long OVERWHELMED_BARK_COOLDOWN = 30000; // tank "can't hold them all" at most this often
	static final long SMALLTALK_MIN_MS = 7 * 60000; // downtime-only spontaneous party chat, one random member,
	static final long SMALLTALK_MAX_MS = 18 * 60000; // same cadence the personal buddies use
	// Player social-action ids (see RequestActionUse): the visible emotes a clientless member can broadcast.
	static final int SOCIAL_GREETING = 2;
	static final int SOCIAL_VICTORY = 3;
	static final int SOCIAL_BOW = 7;
	static final int SOCIAL_APPLAUD = 11;
	static final int SOCIAL_DANCE = 12;

	// LLM brain bridge (optional): a free-form whisper/party-chat line that isn't a recognised command is sent
	// here for a natural reply that may carry an action tag, executed and stripped before the member speaks.
	static final HttpClient BRAIN_HTTP = HttpClient.newHttpClient();
	static final String BRAIN_URL = "http://127.0.0.1:5000/chat";
	// Outlast a slow local Ollama model (~30s); the old 20s cap silently dropped every reply. See the same
	// constant in FakePlayerChatManager.
	static final int BRAIN_TIMEOUT_SECONDS = 45;
	// Closing bracket is tolerant ([\]\)]{1,2}) because local Ollama models sometimes emit a malformed close
	// (e.g. "[[TP:roa)"); a strict "\]\]" would neither act on the tag nor strip it, leaking it into player chat.
	static final Pattern TAG_ASSIST = Pattern.compile("\\[\\[\\s*ASSIST\\s*[\\]\\)]{1,2}", Pattern.CASE_INSENSITIVE);
	static final Pattern TAG_FREE = Pattern.compile("\\[\\[\\s*FREE\\s*[\\]\\)]{1,2}", Pattern.CASE_INSENSITIVE);
	static final Pattern TAG_FOLLOW = Pattern.compile("\\[\\[\\s*(FOLLOW|GATHER)\\s*[\\]\\)]{1,2}", Pattern.CASE_INSENSITIVE);
	static final Pattern TAG_STAY = Pattern.compile("\\[\\[\\s*(STAY|HOLD)\\s*[\\]\\)]{1,2}", Pattern.CASE_INSENSITIVE);
	static final Pattern TAG_DISBAND = Pattern.compile("\\[\\[\\s*DISBAND\\s*[\\]\\)]{1,2}", Pattern.CASE_INSENSITIVE);
	static final Pattern TAG_TP = Pattern.compile("\\[\\[\\s*TP\\s*:\\s*([^\\]]+?)\\s*[\\]\\)]{1,2}", Pattern.CASE_INSENSITIVE);
	static final Pattern TAG_GRACE = Pattern.compile("\\[\\[\\s*GRACE\\s*:\\s*(\\d{1,3})\\s*[\\]\\)]{1,2}", Pattern.CASE_INSENSITIVE);
	static final Pattern ANY_TAG = Pattern.compile("\\[\\[[^\\]]*[\\]\\)]{1,2}");

	// FAST heals (2s cast) - the reactive workhorse for emergencies and combat spikes, where cast SPEED beats raw
	// power (a slow heal can land after the target is already dead). Greater Battle Heal is exactly what defines a
	// Bishop as a healer - fast spam healing - so it's the primary here, with base Battle Heal behind it. The slow
	// (5s) big heals are deliberately kept OFF this path.
	static final int[] FAST_HEAL_PRIORITY =
	{
		1218, // Greater Battle Heal (2s cast) - the primary reactive heal
		1015 // Battle Heal (2s cast)
	};

	// STRONG heals for a big but non-critical gap, where there's time to cast (5s). Greater Battle Heal still leads
	// (a Bishop's fast casting makes it the default even here); Major Heal follows as the MP-smart option - it heals
	// as much as Greater Battle Heal for less than half the MP (~48 vs ~108) at the cost of cast time + 1 Spirit Ore,
	// so it doubles as the graceful fallback when the healer is low on MP; Vitalize (no reagent) covers an empty Spirit Ore stock;
	// Greater Heal (5s, +HP-regen HoT) is last.
	static final int[] STRONG_HEAL_PRIORITY =
	{
		1218, // Greater Battle Heal
		1401, // Major Heal (Bishop/Cardinal 56+, +1 Spirit Ore) - big heal, very MP-cheap; also the low-MP fallback
		1020, // Vitalize (Bishop/Elder lines 48+) - about twice Greater Heal's power with no reagent, so the Spirit Ore-free step down
		1217 // Greater Heal (+HP-regen HoT)
	};

	// Party/group heals a healer may know, strongest first. Cast only when SEVERAL members are hurt at once - these
	// are slow (7s cast) with a long reuse (25s for 1027/1219), so they're a pre-emptive AoE-damage answer, not a
	// reactive one; near-death members are covered by the fast emergency heal first. Major Group Heal eats Spirit Ore
	// (the reagent guard steps down to a free group heal when the stock runs dry).
	static final int[] GROUP_HEAL_PRIORITY =
	{
		1402, // Major Group Heal (Bishop 58+, +4 Spirit Ore)
		1219, // Greater Group Heal (Bishop 40+)
		1027 // Group Heal (Cleric)
	};
	static final int GROUP_HEAL_MIN_TARGETS = 3; // only worth a slow group heal when at least this many are hurt at once

	// Cheap heals for small top-offs, weakest first - so a 15% tank top-off doesn't burn a Greater Battle Heal.
	static final int[] LIGHT_HEAL_PRIORITY =
	{
		1011, // Heal
		1015 // Battle Heal
	};
	static final int BIG_HEAL_DEFICIT = 35; // missing HP% at/above which the strong heal is worth its MP
    /** AOE radius for phantoms to check for mobs with their respective spoiledByObjectId */
    static final int DEFAULT_AOE_SWEEP_RADIUS = 600;
	static final int SPOILED_CORPSE_RANGE = 1500; // how far a remembered spoiled corpse is still worth walking back to
    static final int SPOIL_SKILL_ID = 254;
    static final int SWEEPER_SKILL_ID = 42;

	/** Per-member state. */
	static class Member
	{
		final Player npc;
		final PartyRole role;
		Player owner; // the recruiter; the party bond forms when the invite is accepted
		boolean partied;
		long deadSince; // 0 while alive; set when first seen dead so the corpse persists for a battle-res window
		boolean pullOrdered; // TANK only: the leader ordered the tank to initiate a raid pull ("tank attack")
		long pullSince; // when that order was given - release the rest of the party shortly after even if aggro reads flaky
		final PhantomPartyCommandRules.RescueHold rescueHold = new PhantomPartyCommandRules.RescueHold();
		volatile boolean assist = true; // assist the leader's target (default) vs. free-hunt
		boolean following = true;
		boolean holding; // "hold" (stands still) or "stop" (keeps following): ignore the leader's target; only fight back when hit
		boolean reminded; // already whispered "here, inv me" while waiting
		boolean rezOnArrival; // summoned to a dead solo player: self-invite on arrival (a corpse can't answer /invite) so the rez lands at once
		Consumer<Location> afterRelease; // a town fake that joined: brings the fake back, given where the member was when it left
		// A member that reaches its owner its own way while far (a Living Population bot travelling on the clock): true
		// while it is still on the way, and the party behavior (follow, assist, catch-up teleport) stands aside.
		BiPredicate<Player, Player> travel;
		boolean livingParty; // a Living Population bot in a party of living bots: the owner is the living leader, not a player
		AlliedGroup allied; // a member of an allied party in its owner's command channel (FPC-475); null in the owner's own party
		long pendingSince; // spawn time; despawn if never invited within RECRUIT_TIMEOUT
		boolean olympiadHeld; // waiting while the owner is in an Olympiad match; rejoins the owner's party after it
		long graceUntil;
		boolean lowHpWait; // FPC-773: letting its HP fall into a limit skill's gate (no potions, healers hold off)
		int potionPercentBefore; // its auto potion percent before that, put back after
		List<Skill> buffs; // lazy
		List<Skill> knownBuffs; // every buff it knows, before module buff filters: an explicit "give me X" request may use any of them
		List<Skill> fastHealKit; // lazy (known 2s-cast heals, best first); emergencyHeal() picks the strongest affordable
		boolean fastHealLookedUp;
		List<Skill> strongHealKit; // lazy (known big heals for non-critical gaps, best first)
		boolean strongHealLookedUp;
		List<Skill> groupHealKit; // lazy (all known party/group heals, strongest first)
		boolean groupHealLookedUp;
		Skill lightHeal; // lazy (cheapest known heal, for small top-offs)
		boolean lightHealLookedUp;
		Skill res; // lazy (any class that naturally learned Resurrection, not just the HEALER role)
		boolean resLookedUp; // whether the res skill has been resolved from the known list yet
		Skill aggression; // lazy (TANK): single-target taunt
		Skill auraOfHate; // lazy (TANK): AoE taunt
		boolean tauntLookedUp; // whether the two taunt skills have been resolved from the known list yet
		long lastTauntAt; // TANK: when it last taunted, so it doesn't re-taunt every tick and drain its own MP
		Skill recharge; // lazy (support): Recharge, to refill party casters' MP
		boolean rechargeLookedUp;
		long supportKitSkills = Long.MIN_VALUE; // skillSignature the support kits were resolved for; a new skill or a level up re-resolves them
		int lastX; // follow-stuck watchdog
		int lastY;
		int stuckTicks;
		long castSince; // abort a wedged cast instead of freezing the member
		int castSkillId; // the skill castSince times: a new cast right after the last one starts its own clock (FPC-626)
		Set<Integer> heldSelfBuffs; // its own AutoUse self buffs, held back while a leader order runs (FPC-626)
		long heldSelfBuffsSince;
		boolean songMpWarned; // said "low on mp" once for the open song order (FPC-626)
		long travelUntil; // sent ahead to a destination; wait there (don't follow-yank back) until the leader arrives
		long partyLostAt; // when the member and its owner were first seen in different parties (0 = in the same one); see PARTY_LOST_GRACE
		boolean expelled; // the leader kicked it from the party window: let it go, never put it back
		boolean rebuffing; // "rebuff" order: recast the full kit regardless of time left
		boolean rebuffTurn; // in a fight a "rebuff" order takes every other free tick from the heals, so it is not starved (FPC-614)
		int rebuffIdx; // which buff in the list is next for the current target
		int rebuffRefusals; // consecutive native refusals of the current rebuff buff (skipped at REBUFF_MAX_REFUSALS)
		List<Creature> rebuffQueue; // targets still owed a full kit (leader only, a named member, or the whole party with its pets)
		Set<Integer> rebuffPartyCast; // party-wide buffs (chants, songs, dances) this order already cast (FPC-364)
		List<String> rebuffTooFar; // who this order passed over as more than SUPPORT_RANGE away, said when the order ends (FPC-516)
		int raidCurseWarnedId; // the raid this member last said it cannot cast near (it would draw the Raid Curse), so it says it once (FPC-516)
		boolean healNow; // "heal me" order: heal the leader once even at full HP
		Skill pendingBuff; // "give me X" / "X on <name>" order: a specific buff to cast next tick
		Player pendingBuffTarget; // who that on-demand buff goes on (the leader, or a named party member)
		Player rechargeTarget; // "recharge" / "recharge <name>" order: keep refilling this member's MP until it is full or the leader says stop
		final Set<Integer> healTopping = new HashSet<>(); // members a module heal band has this support topping up (FPC-642)
		final Set<Integer> rechargeTopping = new HashSet<>(); // members a module Recharge band has this support topping up (FPC-642)
		long noSitUntil; // "stand" order: don't auto-sit for MP until this time (so it doesn't pop straight back down)
		boolean sitOrdered; // "sit" order: sit now and stay down until another order, a threat or the leader leaving
		boolean restToFull; // this rest began with the leader sitting or on an order: stay down until full, not 90%
		long recoveryUntil; // after a battle-res, especially the tank, pause DPS until it is stable again
		long lastBarkAt; // proactive-chat throttle: when this member last spoke up on its own
		boolean lowHpBarked; // said "getting low" for the current HP dip; re-armed on recovery
		boolean oomBarked; // said "oom, sec" for the current MP rest; re-armed on standing
		double formAngle; // formation slot: this member's own compass direction from the follow target (a "move" order turns it to the side it stepped to)...
		final int formDist; // ...and its own distance, so members spread instead of stacking on the leader's tile
		final int moveJitter; // personal idle->move delay (ms) so members don't all start moving the same instant
		long moveDelayUntil; // the pending start-up stagger; 0 when none
		long asideUntil; // "move" order: stepped out of the leader's way; the follow logic leaves it there until this time
		int lastDestX; // last formation destination actually issued, to avoid re-pathing to the same spot
		int lastDestY;
		List<Skill> songs; // lazy (SINGER/DANCER): the full learned song/dance kit this member keeps running (capped to its music-pool share)
		boolean songsLookedUp;
		boolean songsRequested; // explicit "sing"/"dance" order: run the rotation now even out of combat
		List<Skill> songQueue; // songs/dances still to cast this cycle or this order, in rotation order (FPC-614/615)
		List<Integer> cubics; // lazy (cubic knights): summon skill ids to keep up, oldest first; starts as the core cubic only
		int urgentCubic; // a cubic the leader just asked for: summon it even mid-fight (plain upkeep waits for a lull)
		Skill pendingSong; // explicit "<song/dance> by name" order (SINGER/DANCER): cast that exact one next tick, even if it's outside the auto rotation
		Skill spoil;
		Skill sweeper;
		long sweepClaimAt;
		boolean scavengerKitLookedUp;
		boolean fieldSweepingInProcess;
		Monster nextMonsterCorpseToSweep;
		List<Monster> targetsToSweep;
		final Set<Monster> spoiledSeen = new LinkedHashSet<>(); // monsters this spoiler spoiled while alive; swept when they die, however far the fight has moved on
		Map<Integer, Integer> lootingSessionItems; // Map of Item.getObjectId() to Item.getCount()
		LootHandoverRules.State tradingState = LootHandoverRules.State.NOT_TRADING;
		long tradingSince;
		volatile int lootClaimOid; // FakePlayerPartyPickup: the ground drop this member is going for (0 = none), so two members never race for one item
		long lootClaimAt; // ...when it set out, so a drop it can't reach is given up after PARTY_LOOT_CLAIM_MAX
		final PhantomPartyDowntime.State downtime = new PhantomPartyDowntime.State();
		boolean regrouping; // free hunt: reach support range before selecting another target
		Skill survival; // lazy (TANK): Ultimate Defense, hand-cast at low HP (parked out of the auto-buff loop)
		boolean survivalLookedUp;
		Skill cc; // lazy (NUKER): Sleep / Dryad Root for a loose add
		boolean ccLookedUp;
		long lastCcAt; // NUKER: floor between CC casts
		List<Integer> parkedAutoSkills; // ARCHER: auto-skills parked while MP-saving (plain shots only)
		boolean bowResting; // ARCHER: holding fire to recover MP because a bow shot's MP cost can't be met (hysteresis)
		int lastAssistTargetId; // ARCHER: the assist target it last committed to...
		long assistSwitchGate; // ...and the human beat before swinging onto a new one
		long easeUntil; // DPS: holding fire after ripping raid aggro off the tank
		long lastEaseAt; // ...and when it last did, so it doesn't stutter hold-resume-hold
		int positionTicks; // consecutive raid-backline reposition ticks; capped so positioning can never block firing
		long rearMoveAt; // DAGGER: when it last started sliding behind the target
		int rearTargetId; // ...which target that was, so the give-up counter resets on a new fight
		int rearTries; // blocked rear attempts on the current target; past a few, fight from the front
		long castStuckSince; // engageFocus: when this member first looked idle-but-still-"casting" at the attack re-issue, so a lingering clientless cast flag can be cleared once it outlives any real cast (0 = not watching)
		final PhantomPlaystyleEngine.PlayState play = new PhantomPlaystyleEngine.PlayState(); // per-class combat playstyle runtime (entries resolve lazily)
		long lastPeelControlAt; // ARCHER/NUKER: when it last stunned/slowed something that was on it
		long peelMoveAt; // ...and when it last stepped away from it, so kite moves aren't re-issued every tick
		Player summonFor; // summoner lineage: the party member the leader asked it to Summon Friend (null when none)
		long summonAskedAt; // ...when it was asked, so an order that cannot be carried out times out
		boolean summonWaitSaid; // ...already said "wait till you're out of combat" for this order
		int buffedPetOid; // object id of the servitor that already got the spawn buff kit
		long lastServitorSkillAt; // summoner lineage: when its servitor last used one of its own skills
		Skill peelControl; // lazy: the control skill it peels with (Stunning Shot / Sleep / Root ...)
		boolean peelControlLookedUp;
		String raidGateReason; // DEBUG: the reason code the raid engage gate (mayAttackRaid) last recorded for this member
		String raidGateLogged; // DEBUG: the reason last written to the log, so a steady state is logged once, not every tick

		Member(Player npc, PartyRole role)
		{
			this.npc = npc;
			this.role = role;
			formAngle = Rnd.nextDouble() * 2 * Math.PI;
			formDist = Rnd.get(FORMATION_MIN_DIST, FORMATION_MAX_DIST);
			moveJitter = Rnd.get(MOVE_JITTER_MAX);
		}

		boolean isSupport()
		{
			return role.isSupport();
		}

        public void addItemsToLootingSession(Item item)
		{
            if (lootingSessionItems == null)
			{
				lootingSessionItems = new ConcurrentHashMap<>();
			}
			lootingSessionItems.put(item.getObjectId(), item.getCount());
        }

        public void removeItemsFromLootingSession(Item item)
		{
            if (lootingSessionItems == null || lootingSessionItems.isEmpty() || !lootingSessionItems.containsKey(item.getObjectId()))
			{
				return;
			}
			if (item.getCount() == 0)
			{
				lootingSessionItems.remove(item.getObjectId());
			}
			else
			{
				lootingSessionItems.put(item.getObjectId(), item.getCount());
			}
        }
	}

	/**
	 * Per-party (per owner) social state driving the proactive "human touches": the party-wide bark throttle, the
	 * leader level/death transitions ("gz!" / "omg"), the engaged-raid handle for the victory celebration, and the
	 * downtime small-talk timer. Created lazily on the first tick a party exists; dropped when its members are gone.
	 */
	static class PartyMood
	{
		long lastBarkAt; // party-wide floor between any two barks
		int leaderLevel; // last seen leader level, to catch a level-up
		boolean leaderDead; // last seen leader life state, to react once per death
		Monster engagedRaid; // the raid this party is fighting; checked for isDead() = victory (cleared when the fight ends)
		boolean wipeCalled; // said "this is lost, pull out" for the current raid fight; re-armed when it ends
		long nextSmallTalkAt;
		long overwhelmedBarkAt; // tank "can't hold them all" throttle
	}

	/**
	 * Per-party (per owner) camp-and-pull state. Present in {@link #_camps} only while the party is camping; the
	 * anchor is the leader's position when "camp" was ordered. One member (the {@code pullerId}) fetches mobs back.
	 */
	static class Camp
	{
		final Location anchor; // fixed camp spot (the leader's position when camp was called)
		int pullSize = 1; // "pull N" - how many mobs the puller drags at once
		int pullerId; // objectId of the designated puller (0 = passive camp: hold and fight only what wanders in)
		Monster pulling; // the mob currently being fetched/dragged home (null between runs)
		boolean hauling; // true while running the load home, so the MOVE_TO isn't re-issued every tick (path stutter)
		boolean pullTagged; // the current run's ranged opener (tank taunt / nuker tag) has fired - at most once per pull
		long pullStartedAt; // when the current fetch began, for the stuck/timeout guard
		long pullTaggedAt; // when the ranged opener fired; no hate on the puller soon after means it missed (FPC-315)
		boolean tagMissed; // the opener missed or was resisted: body-pull for the rest of this run instead
		int skipOid; // a mob a run just failed to bring home, left alone until skipUntil so the next run picks another
		long skipUntil;
		long nextPullAt; // don't launch the next fetch until this time (the rest beat between pulls)

		Camp(Location anchor)
		{
			this.anchor = anchor;
		}
	}

	final ConcurrentHashMap<Integer, Member> _members = new ConcurrentHashMap<>();
	// ownerId -> that player's allied parties, numbered 1 to MAX_ALLIED_PARTIES (FPC-475)
	final ConcurrentHashMap<Integer, List<AlliedGroup>> _allied = new ConcurrentHashMap<>();

	/**
	 * An allied party (FPC-475): a game party of bots in the owner's command channel. Its members keep the owner as their
	 * owner, so the owner's orders, raid gate and ring cover them; the game party only scopes party heals, party buffs,
	 * resurrection and party experience.
	 */
	public static final class AlliedGroup
	{
		final int number; // as the player names it: "dismiss party 2"
		final boolean living; // living bots (true) or phantoms (false)
		volatile Party party; // its game party once the first member is in

		AlliedGroup(int number, boolean living)
		{
			this.number = number;
			this.living = living;
		}

		/** @return the number the player names this party by */
		public int number()
		{
			return number;
		}

		/** @return whether its members are living bots (else phantoms) */
		public boolean living()
		{
			return living;
		}
	}
	/** Loot handover queues, one per owner: one owner's "return loot" never touches another's. */
	final LootHandoverRules.Queues<Member> _lootQueues = new LootHandoverRules.Queues<>();
	final ConcurrentHashMap<Integer, PartyMood> _moods = new ConcurrentHashMap<>();
	final ConcurrentHashMap<Integer, Camp> _camps = new ConcurrentHashMap<>();
	// Raid pull control: "all attack" force-releases an owner's party, but normal tank release is per raid mob/add.
	// The old whole-fight release let archers swap from a tank-owned boss to an untanked Bat/Inferior and pull hate.
	final Set<Integer> _released = ConcurrentHashMap.newKeySet();
	final Set<Long> _releasedRaidTargets = ConcurrentHashMap.newKeySet();
	/** Owners whose party was told to focus the raid boss (FPC-608): DPS stay on the boss instead of clearing the adds first, until the fight ends or a stop, hold fire or free hunt order. */
	final Set<Integer> _focusBoss = ConcurrentHashMap.newKeySet();
	/** Owners whose party was told "attack freely" during a raid fight (FPC-682): DPS spread over the nearest adds instead of all taking the boss's healers first, until the fight ends or another order. */
	final Set<Integer> _spreadAdds = ConcurrentHashMap.newKeySet();
	/** Raid ring: each boss template's danger profile, read once from its skills (FPC-474). */
	final Map<Integer, PhantomRaidRing.Danger> _raidDanger = new ConcurrentHashMap<>();
	// ownerId -> first tick a raid check found no living tank. Cleared once a tank exists again or the raid
	// gate resets (clearRaidRelease); see NO_TANK_FAILOPEN_MS.
	final ConcurrentHashMap<Integer, Long> _noTankSince = new ConcurrentHashMap<>();
	// Human tank: when the leader lost a raid mob it had already pulled (raidKey -> when), so DPS hold only briefly.
	final ConcurrentHashMap<Long, Long> _humanTankLostAt = new ConcurrentHashMap<>();
	// DEBUG only: ownerIds whose current raid engagement has already printed its one-time "ENGAGE START" banner, so a
	// fresh pull banners once instead of every snapshot. Pruned when the party is no longer engaged with a raid.
	final Set<Integer> _raidTraceBannered = ConcurrentHashMap.newKeySet();
	// Targets a support has already committed a heal to THIS tick. Cleared each tick. Stops two healers (processed in
	// the same tick pass) both landing a big heal on the same target before either is flagged "casting" - the in-game
	// double/triple overheal that burned the healers' MP twice as fast and ended raids in a mass-OOM wipe.
	final Set<Integer> _healedThisTick = ConcurrentHashMap.newKeySet();
	private boolean _ticking = false;

	private final ConsumerEventListener addItemEventListener =
			new ConsumerEventListener(
					Containers.Players(),
					EventType.ON_PLAYER_ITEM_ADD,
					(OnPlayerItemAdd event) -> onPlayerItemAdd(event),
					this
			);

	private final ConsumerEventListener transferItemEventListener =
			new ConsumerEventListener(
					Containers.Players(),
					EventType.ON_PLAYER_ITEM_TRANSFER,
					(OnPlayerItemTransfer event) -> onPlayerItemTransfer(event),
					this
			);

	private final ConsumerEventListener onPlayerTradeStartListener =
			new ConsumerEventListener(
					Containers.Players(),
					EventType.ON_PLAYER_TRADE_START,
					(OnPlayerTradeStart event) -> onPlayerTradeStart(event),
					this
			);

	private final ConsumerEventListener onPlayerTradeFinishListener =
			new ConsumerEventListener(
					Containers.Players(),
					EventType.ON_PLAYER_TRADE_FINISH,
					(OnPlayerTradeFinish event) -> onPlayerTradeFinish(event),
					this
			);

	private final ConsumerEventListener onPlayerTradeCancelListener =
			new ConsumerEventListener(
					Containers.Players(),
					EventType.ON_PLAYER_TRADE_CANCEL,
					(OnPlayerTradeCancel event) -> onPlayerTradeCancel(event),
					this
			);

	protected PhantomPartyManager()
	{
		Containers.Players().addListener(addItemEventListener);
		Containers.Players().addListener(transferItemEventListener);
		Containers.Players().addListener(onPlayerTradeStartListener);
		Containers.Players().addListener(onPlayerTradeFinishListener);
		Containers.Players().addListener(onPlayerTradeCancelListener);
	}

	// ===== Recruitment =====

	/** See {@link PhantomPartyMembership#recruitFromShout}. */
	public void recruitFromShout(Player leader, List<PhantomManager.Recruit> recruits, int level)
	{
		phantomPartyMembership().recruitFromShout(leader, recruits, level);
	}

	/** See {@link PhantomPartyLoot#onPlayerItemAdd}. */
	void onPlayerItemAdd(OnPlayerItemAdd event)
	{
		phantomPartyLoot().onPlayerItemAdd(event);
	}

	/** See {@link PhantomPartyLoot#onPlayerItemTransfer}. */
	void onPlayerItemTransfer(OnPlayerItemTransfer event)
	{
		phantomPartyLoot().onPlayerItemTransfer(event);
	}

	/** See {@link PhantomPartyLoot#onPlayerTradeStart}. */
	void onPlayerTradeStart(OnPlayerTradeStart event)
	{
		phantomPartyLoot().onPlayerTradeStart(event);
	}

	/** See {@link PhantomPartyLoot#onPlayerTradeFinish}. */
	void onPlayerTradeFinish(OnPlayerTradeFinish event)
	{
		phantomPartyLoot().onPlayerTradeFinish(event);
	}

	/** See {@link PhantomPartyLoot#onPlayerTradeCancel}. */
	void onPlayerTradeCancel(OnPlayerTradeCancel event)
	{
		phantomPartyLoot().onPlayerTradeCancel(event);
	}

	/** See {@link PhantomPartyMembership#memberOf}. */
	Member memberOf(Player a, Player b)
	{
		return phantomPartyMembership().memberOf(a, b);
	}

	/** See {@link PhantomPartyLoot#startNextTrade}. */
	void startNextTrade(Player owner)
	{
		phantomPartyLoot().startNextTrade(owner);
	}

	// ===== Allied parties (FPC-475) =====

	/** See {@link PhantomPartyMembership#alliedOf}. */
	List<AlliedGroup> alliedOf(Player owner)
	{
		return phantomPartyMembership().alliedOf(owner);
	}

	/** See {@link PhantomPartyMembership#alliedRefusal}. */
	public String alliedRefusal(Player owner)
	{
		return phantomPartyMembership().alliedRefusal(owner);
	}

	/** See {@link PhantomPartyMembership#openAlliedGroup}. */
	public AlliedGroup openAlliedGroup(Player owner, boolean living)
	{
		return phantomPartyMembership().openAlliedGroup(owner, living);
	}

	/** See {@link PhantomPartyMembership#closeAlliedGroup}. */
	public void closeAlliedGroup(Player owner, AlliedGroup group)
	{
		phantomPartyMembership().closeAlliedGroup(owner, group);
	}

	/** See {@link PhantomPartyMembership#closeAlliedIfEmpty}. */
	public void closeAlliedIfEmpty(Player owner, AlliedGroup group)
	{
		phantomPartyMembership().closeAlliedIfEmpty(owner, group);
	}

	/** See {@link PhantomPartyMembership#alliedOpen}. */
	public boolean alliedOpen(Player owner, AlliedGroup group)
	{
		return phantomPartyMembership().alliedOpen(owner, group);
	}

	/** See {@link PhantomPartyMembership#formAlliedPhantoms}. */
	public String formAlliedPhantoms(Player owner)
	{
		return phantomPartyMembership().formAlliedPhantoms(owner);
	}

	/** See {@link PhantomPartyMembership#joinAlliedLiving}. */
	public boolean joinAlliedLiving(Player owner, Player member, AlliedGroup group, Consumer<Location> afterRelease, BiPredicate<Player, Player> travel)
	{
		return phantomPartyMembership().joinAlliedLiving(owner, member, group, afterRelease, travel);
	}

	/** See {@link PhantomPartyMembership#dismissAllied}. */
	public String dismissAllied(Player owner, int number)
	{
		return phantomPartyMembership().dismissAllied(owner, number);
	}

	/** See {@link PhantomPartyMembership#alliedStatus}. */
	public List<String> alliedStatus(Player owner)
	{
		return phantomPartyMembership().alliedStatus(owner);
	}

	/** @return the player's allied parties, numbered from 1 (the clan desk, FPC-755) */
	public List<AlliedGroup> alliedGroups(Player owner)
	{
		return List.copyOf(alliedOf(owner));
	}

	/**
	 * @param owner the player
	 * @param group one of its allied parties
	 * @return the characters of that allied party's members (on their way ones too)
	 */
	public List<Player> alliedMembers(Player owner, AlliedGroup group)
	{
		final List<Player> members = new ArrayList<>();
		for (Member member : _members.values())
		{
			if ((member.allied == group) && (member.owner == owner))
			{
				members.add(member.npc);
			}
		}
		return members;
	}

	/**
	 * A party order from the clan desk (FPC-755) for one of the player's parties: the same words the player would type in party chat,
	 * given only to that party's members.
	 * @param owner the player
	 * @param number 0 for the player's own party, an allied party's number, or -1 for all of them
	 * @param phrase the order ("hold", "follow", "assist")
	 * @return how many members took it
	 */
	public int orderGroup(Player owner, int number, String phrase)
	{
		return phantomPartyCommands().orderGroup(owner, number, phrase);
	}

	/** See {@link PhantomPartyMembership#homeParty}. */
	static Party homeParty(Member state)
	{
		return PhantomPartyMembership.homeParty(state);
	}

	/** See {@link PhantomPartyMembership#partyAnchor}. */
	static Player partyAnchor(Member state)
	{
		return PhantomPartyMembership.partyAnchor(state);
	}

	/** See {@link PhantomPartyMembership#channelPlayers}. */
	static List<Player> channelPlayers(Player owner)
	{
		return PhantomPartyMembership.channelPlayers(owner);
	}

	// ===== Invite (called by RequestJoinParty) =====

	/** See {@link PhantomPartyMembership#isRecruit}. */
	public boolean isRecruit(Player player)
	{
		return phantomPartyMembership().isRecruit(player);
	}

	/** See {@link PhantomPartyMembership#onExpelled}. */
	public void onExpelled(Player leader, String name)
	{
		phantomPartyMembership().onExpelled(leader, name);
	}

	/** See {@link PhantomPartyMovement#deferFreeHuntScan}. */
	public boolean deferFreeHuntScan(Player player)
	{
		return phantomPartyMovement().deferFreeHuntScan(player);
	}

	/**
	 * Whether {@code member} should be dropped as a recipient of a party song/dance. A party's music classes
	 * otherwise clog each other's 12-slot music pool (a SwS's songs and a BD's dances share it), so each keeps
	 * evicting the other's music and re-casting it - a steady mana drain. Excluding the music phantoms from each
	 * other's (and their own kind's) songs/dances keeps their pool clear, so with the wait-for-expiry upkeep they
	 * re-sing only when a cycle actually lapses. Scoped to managed phantom SINGER/DANCER members only, so real
	 * players are never dropped from a party buff, and only to dance/song skills. The caster still lands its own
	 * music on itself (the target handler adds the caster separately), so its upkeep proxy is unaffected. Called by
	 * the {@code PARTY} target handler.
	 * @param skill the skill being resolved
	 * @param member a candidate party recipient
	 * @return {@code true} to skip this recipient for a song/dance
	 */
	public boolean isExcludedMusicRecipient(Skill skill, Player member)
	{
		if ((skill == null) || (member == null) || !skill.isDance())
		{
			return false;
		}
		final Member state = _members.get(member.getObjectId());
		return (state != null) && ((state.role == PartyRole.SINGER) || (state.role == PartyRole.DANCER));
	}

	/** See {@link PhantomPartyMembership#getRecruitOwner}. */
	public Player getRecruitOwner(Player member)
	{
		return phantomPartyMembership().getRecruitOwner(member);
	}

	/** See {@link PhantomPartyMembership#onInvited}. */
	public boolean onInvited(Player owner, Player member)
	{
		return phantomPartyMembership().onInvited(owner, member);
	}

	/** See {@link PhantomPartyMembership#onInvitedFriend}. */
	public boolean onInvitedFriend(Player owner, Player friend)
	{
		return phantomPartyMembership().onInvitedFriend(owner, friend);
	}

	/** See {@link PhantomPartyMembership#joinFromTownFake}. */
	public boolean joinFromTownFake(Player owner, Player member, Consumer<Location> afterRelease)
	{
		return phantomPartyMembership().joinFromTownFake(owner, member, afterRelease);
	}

	/** See {@link PhantomPartyMembership#joinFromTownFake}. */
	public boolean joinFromTownFake(Player owner, Player member, Consumer<Location> afterRelease, BiPredicate<Player, Player> travel)
	{
		return phantomPartyMembership().joinFromTownFake(owner, member, afterRelease, travel);
	}

	/** See {@link PhantomPartyMembership#joinLivingBotParty}. */
	public boolean joinLivingBotParty(Player leader, Player member, Runnable afterRelease)
	{
		return phantomPartyMembership().joinLivingBotParty(leader, member, afterRelease);
	}

	/** See {@link PhantomPartyMembership#leaveLivingBotParty}. */
	public void leaveLivingBotParty(Player member)
	{
		phantomPartyMembership().leaveLivingBotParty(member);
	}

	/** See {@link PhantomPartyMembership#joinCompanion}. */
	public boolean joinCompanion(Player owner, Player companion)
	{
		return phantomPartyMembership().joinCompanion(owner, companion);
	}

	// ===== Commands (whisper + party chat, called from chat handlers) =====

	/** See {@link PhantomPartyCommands#handleWhisper}. */
	public String handleWhisper(Player owner, Player member, String message)
	{
		return phantomPartyCommands().handleWhisper(owner, member, message);
	}

	/** See {@link PhantomPartyCommands#handlePartyChat}. */
	public void handlePartyChat(Player speaker, String message)
	{
		phantomPartyCommands().handlePartyChat(speaker, message);
	}

	/** See {@link PhantomPartyCommands#setFree}. */
	void setFree(Member state, boolean free)
	{
		phantomPartyCommands().setFree(state, free);
	}

	/** See {@link PhantomPartyMovement#teleportMember}. */
	void teleportMember(Member state, Location destination)
	{
		phantomPartyMovement().teleportMember(state, destination);
	}

	/** See {@link PhantomPartyMovement#formationSpot}. */
	Location formationSpot(Member state, Creature target)
	{
		return phantomPartyMovement().formationSpot(state, target);
	}

	/** See {@link PhantomPartyMovement#stepAside}. */
	void stepAside(Member state, Player owner)
	{
		phantomPartyMovement().stepAside(state, owner);
	}

	/** See {@link PhantomPartyMovement#driveFollow}. */
	void driveFollow(Member state, Player target)
	{
		phantomPartyMovement().driveFollow(state, target);
	}

	/** See {@link PhantomPartyCommands#deliver}. */
	void deliver(Member state, String text)
	{
		phantomPartyCommands().deliver(state, text);
	}

	/** See {@link PhantomPartyCommands#shout}. */
	void shout(Player npc, String text)
	{
		phantomPartyCommands().shout(npc, text);
	}

	/** See {@link PhantomPartyCommands#speakEvent}. */
	void speakEvent(Member state, boolean asShout, String situation, String fallback)
	{
		phantomPartyCommands().speakEvent(state, asShout, situation, fallback);
	}

	// ===== Slow housekeeping tick (called by PhantomManager supervisor ~5s) =====

	public void supervise(Player member)
	{
		final Member state = _members.get(member.getObjectId());
		if ((state != null) && member.isDead())
		{
			handleDead(state, System.currentTimeMillis());
		}
	}

	/**
	 * A fallen member is kept as a corpse so a healer can battle-res it, instead of despawning the instant it dies
	 * (the old behaviour that made the party melt permanently on a long fight). Each call: auto-accepts a pending
	 * resurrection (a clientless phantom can't click the confirm dialog, so we answer "yes" for it), starts the
	 * corpse window on first death, and only releases once that window elapses or the party/owner is gone.
	 */
	private void handleDead(Member state, long now)
	{
		final Player npc = state.npc;
		// A healer's Resurrection lands as a revive *request* (ConfirmDlg) the corpse must accept - do it server-side.
		if (npc.isReviveRequested())
		{
			npc.reviveAnswer(1); // it stands on the next tick, where deadSince is cleared and it rejoins
			return;
		}
		if (state.deadSince == 0)
		{
			state.deadSince = now; // open the res window
			if (state.role == PartyRole.TANK)
			{
				relockBoss(state.owner); // the BOSS is no longer safe for DPS; already-open adds stay fightable
			}
			// The fallen member can't talk - another member reacts (a healer says it's coming with the res).
			if (Rnd.get(100) < 60)
			{
				final Member mourner = pickPartiedMember(state.owner, m -> (m != state) && !m.npc.isDead());
				if (mourner != null)
				{
					if (res(mourner) != null)
					{
						bark(mourner, npc.getName() + " of your party just died in combat. You can resurrect - say one very short line that you'll res them.", "got you " + npc.getName() + ", rezzing");
					}
					else
					{
						bark(mourner, npc.getName() + " of your party just died in combat. React in one very short line.", Rnd.nextBoolean() ? "rip " + npc.getName() : "F");
					}
				}
			}
			if (DEBUG)
			{
				final Monster boss = engagedRaid(state);
				dbg("DEATH " + roleLabel(npc) + " '" + npc.getName() + "' died" + ((boss != null) ? (" | boss '" + boss.getName() + "' was hating " + describe(boss.getMostHated())) : ""));
			}
			return;
		}
		// In a running siege a fallen attacker does not wait out the whole window: after a short one it goes back to its clan's HQ flag.
		if (((now - state.deadSince) >= SIEGE_RESPAWN_MS) && PhantomSiege.respawnAtFlag(npc))
		{
			return;
		}
		// Window elapsed, or there's no longer a party/owner to be raised by: let the corpse go.
		if (((now - state.deadSince) >= CORPSE_GRACE) || !isPartiedWith(state) || (state.owner == null) || !state.owner.isOnline())
		{
			release(state, false);
		}
	}

	// ===== Fast behaviour tick =====

	synchronized void startTicking()
	{
		if (_ticking)
		{
			return;
		}
		_ticking = true;
		ThreadPool.scheduleAtFixedRate(this::tick, TICK_INTERVAL, TICK_INTERVAL);
	}

	void tick()
	{
		final long now = System.currentTimeMillis();
		_healedThisTick.clear(); // fresh per-tick heal claims, so two healers don't stack on one target this tick
		if (DEBUG && ((now - _lastRaidLog) >= RAID_LOG_INTERVAL))
		{
			_lastRaidLog = now;
			try
			{
				logRaidSnapshot();
			}
			catch (Exception e)
			{
				LOGGER.warning(getClass().getSimpleName() + ": Raid snapshot log error: " + e.getMessage());
			}
		}
		for (Member state : _members.values())
		{
			final Player npc = state.npc;
			try
			{
				if ((npc == null) || (World.getInstance().findObject(npc.getObjectId()) == null))
				{
					_members.remove(npc == null ? -1 : npc.getObjectId());
					continue;
				}
				// The owner is in an Olympiad match, which removed them from the party: wait here, then rejoin.
				if (state.partied && holdForOwnerMatch(state))
				{
					continue;
				}
				if (npc.isDead())
				{
					handleDead(state, now); // keep the corpse for a res window instead of despawning on the spot
					continue;
				}
				if (state.deadSince != 0)
				{
					// Stood back up since last tick (a healer raised it): clear the corpse timer and rejoin the fight.
					// The shared res claim carries its own expiry, so there is nothing to release here.
					state.deadSince = 0;
					state.recoveryUntil = now + POST_RES_HOLD_MS;
					if (state.role == PartyRole.TANK)
					{
						state.pullSince = now;
						relockBoss(state.owner); // hold BOSS DPS while the tank is healed; open adds stay fightable
					}
					ensureFollow(state);
					bark(state, "You just got resurrected by a party healer mid-hunt and are back on your feet. Say one very short thanks.", "ty");
				}
				if (!state.partied)
				{
					pendingTick(state, now);
					continue;
				}
				serve(state, now);
			}
			catch (Exception e)
			{
				LOGGER.warning(getClass().getSimpleName() + ": Party tick error for " + (npc == null ? "?" : npc.getName()) + ": " + e.getMessage());
			}
		}
		try
		{
			partyMoodTick(now); // per-party social pass: gz on level-up, leader-down reaction, raid victory, small talk
		}
		catch (Exception e)
		{
			LOGGER.warning(getClass().getSimpleName() + ": Party mood tick error: " + e.getMessage());
		}
	}

	// ===== Raid combat trace (toggle with //phantom debug on|off; raid-only so it's silent during farming) =====

	void dbg(String line)
	{
		if (DEBUG)
		{
			LOGGER.info("PARTY-RAID " + line);
		}
	}

	/**
	 * Diagnostic: logs every buff a support phantom actually casts, so we can see exactly what a buffer is doing (and
	 * spot a re-cast loop, e.g. two different skills fighting over the same abnormal slot). Toggle with the existing
	 * {@code //phantom debug on|off}. {@code via} says which path issued it (upkeep / rebuff / on-demand).
	 */
	void dbgBuff(Player npc, Creature target, Skill buff, String via)
	{
		if (DEBUG && (buff != null))
		{
			final BuffInfo existing = (target == null) ? null : target.getEffectList().getBuffInfoBySkillId(buff.getId());
			final BuffInfo slot = ((target == null) || (buff.getAbnormalType() == null)) ? null : target.getEffectList().getBuffInfoByAbnormalType(buff.getAbnormalType());
			LOGGER.info("PARTY-BUFF " + npc.getName() + " -> " + (target == null ? "?" : target.getName()) //
				+ " : " + buff.getName() + " (id " + buff.getId() + " lvl " + buff.getLevel() + ", abnormal " + buff.getAbnormalType() + ") [" + via + "]" //
				+ " | this-buff " + (existing == null ? "absent" : existing.getTime() + "s left") //
				+ " | abnormal-slot held by " + ((slot == null) ? "nothing" : (slot.getSkill().getName() + " id " + slot.getSkill().getId())));
		}
	}

	/** See {@link PhantomPartyRaidCoordinator#logRaidSnapshot}. */
	void logRaidSnapshot()
	{
		phantomPartyRaidCoordinator().logRaidSnapshot();
	}

	/** See {@link PhantomPartyRaidCoordinator#engagedRaid}. */
	Monster engagedRaid(Member state)
	{
		return phantomPartyRaidCoordinator().engagedRaid(state);
	}

	/** See {@link PhantomPartyRaidCoordinator#archerHoldRange}. */
	int archerHoldRange(Member state)
	{
		return phantomPartyRaidCoordinator().archerHoldRange(state);
	}

	/** See {@link PhantomPartyRaidCoordinator#engagedBoss}. */
	Monster engagedBoss(Member state)
	{
		return phantomPartyRaidCoordinator().engagedBoss(state);
	}

	/** See {@link PhantomPartyRaidCoordinator#engagedRaids}. */
	List<Monster> engagedRaids(Member state)
	{
		return phantomPartyRaidCoordinator().engagedRaids(state);
	}

	/** Role tag for a party member: its recruited role, or PLAYER for a real human (the leader). */
	String roleLabel(Player member)
	{
		final Member m = _members.get(member.getObjectId());
		return (m != null) ? m.role.name() : "PLAYER";
	}

	/** Short label for who a creature is (name + role), used for the boss's most-hated target. */
	String describe(Creature who)
	{
		if (who == null)
		{
			return "none";
		}
		return who.isPlayer() ? (roleLabel((Player) who) + " '" + who.getName() + "'") : who.getName();
	}

	static String action(Player npc)
	{
		if (npc.isDead())
		{
			return "DEAD";
		}
		if (npc.isSitting())
		{
			return "sitting";
		}
		if (npc.isCastingNow())
		{
			return "casting";
		}
		if (npc.isAttackingNow())
		{
			return "attacking";
		}
		return "idle";
	}

	/** A recruit on its way over: keep walking to the leader, ask for the invite on arrival, give up on timeout. */
	private void pendingTick(Member state, long now)
	{
		final Player npc = state.npc;
		final Player owner = state.owner;
		if ((owner == null) || !owner.isOnline() || ((now - state.pendingSince) > RECRUIT_TIMEOUT))
		{
			if ((owner != null) && owner.isOnline() && !state.reminded)
			{
				deliver(state, "guess not, gl");
			}
			release(state, false);
			return;
		}
		if (npc.calculateDistance2D(owner) <= ARRIVE_RANGE)
		{
			// Summoned to a dead solo player: skip the "invite me" handshake a corpse can't complete and bind into the
			// party server-side (self-invite), so the rez can land at once. Gated to a still-dead summoner - if they
			// got back up on their own before we arrived, fall through to the normal invite handshake below.
			if (state.rezOnArrival && owner.isDead())
			{
				state.rezOnArrival = false;
				if (onInvited(owner, npc)) // sets partied; the next serve() tick rezzes the dead owner (skill or scroll)
				{
					return;
				}
			}
			if (!state.reminded)
			{
				state.reminded = true;
				if (owner.isOnline())
				{
					speakEvent(state, false, //
						"You are standing right next to " + owner.getName() + ", who is looking for a hunting party. Tell them in one line to invite you to the party.", //
						"here, inv me");
					emote(state, SOCIAL_GREETING, 300 + Rnd.get(700)); // wave hello once beside the leader
				}
			}
		}
		else if (state.following)
		{
			driveFollow(state, owner); // keep closing the distance; teleport in if pathing stalls
		}
	}

	/** One service step for a partied member. @return {@code false} if released. */
	private boolean serve(Member state, long now)
	{
		final Player npc = state.npc;
		final Player owner = state.owner;

		// A living party is the bots' own: the AI lets go as soon as the bot or its leader leaves it or goes about its own life.
		if (state.livingParty && !PhantomManager.getInstance().livingPartyHolds(npc, owner))
		{
			release(state, false);
			return false;
		}
		if (!isPartiedWith(state) && state.expelled)
		{
			// The leader kicked it: leave as before, without trying to put it back.
			release(state, false);
			return false;
		}
		if (!isPartiedWith(state))
		{
			// Not in its owner's party: put it back if the owner still has one, and only let it go if that does not work for a few seconds.
			if (state.partyLostAt == 0)
			{
				state.partyLostAt = now;
				LOGGER.info("Recruit " + npc.getName() + " is not in " + (owner == null ? "its owner's" : owner.getName() + "'s") + " party (it: " + describeParty(npc) + ", owner: " + describeParty(owner) + "); trying to put it back");
			}
			if (repairParty(state))
			{
				state.partyLostAt = 0;
			}
			else if ((now - state.partyLostAt) >= PARTY_LOST_GRACE)
			{
				LOGGER.info("Recruit " + npc.getName() + " released: still not in its owner's party after " + (PARTY_LOST_GRACE / 1000) + "s");
				release(state, false);
				return false;
			}
			else
			{
				return true;
			}
		}
		else
		{
			state.partyLostAt = 0;
		}
		// Expire Hold Fire against its captured encounters even while the leader keeps a raid selected or changes modes.
		state.rescueHold.blocked(PhantomPartyManager::raidEncounterActive);

		// Owner offline: hold on a grace window (extended by "brb"), then let go.
		if (!owner.isOnline() || (World.getInstance().findObject(owner.getObjectId()) == null))
		{
			if (state.graceUntil == 0)
			{
				state.graceUntil = now + OFFLINE_GRACE;
			}
			if (now >= state.graceUntil)
			{
				release(state, false);
				return false;
			}
			return true;
		}
		if ((state.graceUntil != 0) && (state.graceUntil <= now))
		{
			state.graceUntil = 0;
		}

		// Still on its way from afar (travelling on the clock): nothing to follow, assist or catch up to yet.
		if ((state.travel != null) && !npc.isDead() && state.travel.test(npc, owner))
		{
			traceOrder(state, "tick skipped: still travelling to the leader");
			return true;
		}

		// PvP owns this member: a party/clan/self defense engagement is driving it via PhantomManager's PvP tick.
		// Defer all party behavior (assist, camp, raid, follow) until that engagement ends and hands control back.
		if (PhantomManager.getInstance().isPvpEngaged(npc))
		{
			traceOrder(state, "tick skipped: PvP defense owns this bot");
			return true;
		}
		// Party/clan defense: peel this member onto a hostile attacking the owner or a party-mate (or itself), unless
		// it is tied up on a raid boss (then it only defends itself). Starts an engagement it defers to next tick.
		maybeDefendParty(state, now);
		if (PhantomManager.getInstance().isPvpEngaged(npc))
		{
			traceOrder(state, "tick skipped: just peeled into PvP defense");
			return true;
		}

		if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER)
		{
			PhantomCombatActions.observe(npc, state.play);
		}
		// Cast watchdog: a clientless caster can wedge with its casting flag stuck; abort an over-long cast so the
		// member recovers instead of freezing (stops buffing/healing AND following). The limit tracks the LIVE skill's
		// own expected duration at the member's real casting speed (a caster below 333 casts slower than the skill's
		// base time, FPC-437) plus a margin, floored at 6s - so a legitimate slow cast (base Resurrection 6s, Greater
		// Group Heal 7s, any heal from a slow caster) runs to completion, while a truly stuck flag (which never clears) still trips.
		holdSelfBuffsForOrder(state, now);
		if (npc.isCastingNow())
		{
			// Each cast gets its own clock: back to back self buffs at a fighter's slow casting speed are not one wedged cast (FPC-626).
			final Skill current = npc.getLastSkillCast();
			final int currentId = (current == null) ? 0 : current.getId();
			if ((state.castSince == 0) || (currentId != state.castSkillId))
			{
				state.castSince = now;
				state.castSkillId = currentId;
			}
			else
			{
				final Skill casting = npc.getLastSkillCast();
				final long limit = (casting == null) ? CAST_WATCHDOG_FLOOR_MS : Math.max(CAST_WATCHDOG_FLOOR_MS, castDuration(npc, casting) + CAST_WATCHDOG_MARGIN_MS);
				if ((now - state.castSince) > limit)
				{
					npc.abortCast();
					state.castSince = 0;
					traceOrder(state, "cast watchdog aborted a stuck cast");
				}
			}
			traceOrder(state, "tick skipped: busy, " + PhantomOrderTrace.doing(npc));
			return true;
		}
		state.castSince = 0;

		// Sent ahead to a destination by a "go to X" order: wait there for the leader instead of being pulled
		// back by the follow watchdog. Resume normal behaviour once the leader arrives near us (or grace elapses).
		if (state.travelUntil > now)
		{
			if (npc.calculateDistance2D(owner) > REGROUP_RANGE)
			{
				traceOrder(state, "tick skipped: holding at a 'go to' destination");
				return true; // hold at the destination
			}
			state.travelUntil = 0;
		}

		// Proactive state call: a member that gets low says so, once per dip (re-armed after recovering) - a real
		// player announces trouble instead of silently dying.
		final int hpPercent = npc.getCurrentHpPercent();
		if (!state.lowHpBarked && (hpPercent < LOW_HP_BARK_PERCENT) && npc.isInCombat())
		{
			state.lowHpBarked = true;
			bark(state, "Your HP just dropped to " + hpPercent + "% mid-fight. Call it out to your party in one very short line.", "getting low here");
		}
		else if (state.lowHpBarked && (hpPercent >= LOW_HP_BARK_CLEAR))
		{
			state.lowHpBarked = false;
		}

		// Emergency scroll rez, ahead of the support/combat split so a pure-DPS member reaches it too: only fires when
		// the party has no living member that can cast Resurrection itself (an all-DPS group, or a group whose only
		// healer is also down). A healer-led party never gets here - partyHasLiveSkillRezzer short-circuits - and the
		// shared claim keeps a single phantom on each corpse, so scrolls are never spammed.
		if (tryScrollRez(state, now))
		{
			traceOrder(state, "tick taken by a scroll resurrection");
			return true;
		}

		// The trade state is read for every recruit on its own tick, so a finished or cancelled trade is always cleared.
		switch (LootHandoverRules.step(state.tradingState, state.tradingSince, now))
		{
			case WAIT:
			{
				return true;
			}
			case TIMEOUT:
			{
				npc.cancelActiveTrade();
				state.tradingState = LootHandoverRules.State.NOT_TRADING;
				_lootQueues.clear(owner.getObjectId());
				return true;
			}
			case FINISH:
			{
				state.lootingSessionItems = null;
				deliver(state, "thank you for your time boss o7");
				state.tradingState = LootHandoverRules.State.NOT_TRADING;
				_lootQueues.remove(owner.getObjectId(), state);
				startNextTrade(owner);
				return true;
			}
			case CANCEL:
			{
				deliver(state, "not now, got you, back to the grind");
				state.tradingState = LootHandoverRules.State.NOT_TRADING;
				_lootQueues.clear(owner.getObjectId());
				return true;
			}
			default:
			{
				break;
			}
		}

		// In a fight, every member (healers and buffers too) drinks the speed potions it carries when nothing better
		// holds the slot. A potion does not use the cast bar, so the tick goes on.
		// A pure healer never auto attacks and may never be hit, so its own combat flag stays off through a whole fight:
		// the party's fight counts too (the owner fighting, a raid engaged, or a monster on the party).
		if (npc.isInCombat() || ((state.owner != null) && state.owner.isInCombat()) || raidEngaged(state) || ((state.role.mage || state.isSupport()) && partyUnderAttack(state)))
		{
			drinkCombatPotions(state);
		}

		final boolean traced = orderPending(state);
		if (state.isSupport())
		{
			supportTick(state, now);
		}
		else
		{
			combatTick(state);
		}
		if (traced)
		{
			traceOrder(state, (state.isSupport() ? "support" : "combat") + " tick done (" + orderSummary(state) + "): now " + PhantomOrderTrace.doing(npc) + ", controller " + ((state.play == null) ? "none" : state.play.combat.lastOutcome()));
		}
		return true;
	}

	/** How long a leader order may hold the member's own self buffs back before they are given back anyway. */
	private static final long SELF_BUFF_HOLD_MAX_MS = 60_000;

	/**
	 * While a sing, dance or buff order runs, the member's own AutoUse self buffs (a Bladedancer's Defense Aura, Attack Aura,
	 * Deflect Arrow) are held back: with a 4 second cast at a fighter's casting speed they took the tick from the ordered dances
	 * for several seconds after every resurrection (FPC-626). They come back when the order is done, after a minute at most,
	 * and when the member leaves the party ({@link #restoreAutoSkills}).
	 */
	static void holdSelfBuffsForOrder(Member state, long now)
	{
		final boolean ordered = state.songsRequested || (state.pendingSong != null) || state.rebuffing || (state.pendingBuff != null);
		if (ordered && (state.heldSelfBuffs == null))
		{
			if (state.heldSelfBuffsSince == 0)
			{
				final Collection<Integer> autoBuffs = state.npc.getAutoUseSettings().getAutoBuffs();
				state.heldSelfBuffsSince = now;
				if (!autoBuffs.isEmpty())
				{
					state.heldSelfBuffs = new LinkedHashSet<>(autoBuffs);
					autoBuffs.removeAll(state.heldSelfBuffs);
				}
			}
		}
		if ((state.heldSelfBuffs != null) && (!ordered || ((now - state.heldSelfBuffsSince) > SELF_BUFF_HOLD_MAX_MS)))
		{
			giveBackSelfBuffs(state);
		}
		if (!ordered)
		{
			state.heldSelfBuffsSince = 0; // the next order may hold them again
			state.songMpWarned = false;
		}
	}

	/** Returns the self buffs {@link #holdSelfBuffsForOrder} held back to the member's AutoUse list. */
	static void giveBackSelfBuffs(Member state)
	{
		if (state.heldSelfBuffs == null)
		{
			return;
		}
		final Collection<Integer> autoBuffs = state.npc.getAutoUseSettings().getAutoBuffs();
		for (Integer id : state.heldSelfBuffs)
		{
			if (!autoBuffs.contains(id))
			{
				autoBuffs.add(id);
			}
		}
		state.heldSelfBuffs = null;
	}

	/** {@code true} while a leader order this member acknowledged is still waiting to be carried out (debug trace only). */
	static boolean orderPending(Member state)
	{
		return state.rebuffing || state.songsRequested || (state.pendingSong != null) || (state.pendingBuff != null) || state.healNow;
	}

	/** Short text naming the orders still open on this member (debug trace only). */
	static String orderSummary(Member state)
	{
		final StringBuilder sb = new StringBuilder("role=" + state.role);
		if (state.rebuffing)
		{
			sb.append(" rebuff[targets=").append((state.rebuffQueue == null) ? 0 : state.rebuffQueue.size()).append(" idx=").append(state.rebuffIdx).append(" refusals=").append(state.rebuffRefusals).append(" turn=").append(state.rebuffTurn).append(']');
		}
		if (state.songsRequested)
		{
			sb.append(" songs[queue=").append((state.songQueue == null) ? "new" : String.valueOf(state.songQueue.size())).append(']');
		}
		if (state.pendingSong != null)
		{
			sb.append(" song=").append(state.pendingSong.getName());
		}
		if (state.pendingBuff != null)
		{
			sb.append(" buff=").append(state.pendingBuff.getName());
		}
		if (state.healNow)
		{
			sb.append(" healMe");
		}
		return sb.toString();
	}

	/** Logs why an open order did not move this tick, only while //debug_on is set and an order is open. */
	static void traceOrder(Member state, String message)
	{
		if (PhantomOrderTrace.on() && orderPending(state))
		{
			PhantomOrderTrace.log(state.npc, message);
		}
	}

	/**
	 * @return how long this cast really takes: the skill's hit and cool time at the caster's own casting or attack speed,
	 *         never less than the base time (a slow caster takes longer than the base, FPC-437)
	 */
	private static long castDuration(Player npc, Skill skill)
	{
		final int base = skill.getHitTime() + skill.getCoolTime();
		return Math.max(base, Formulas.calcAtkSpd(npc, skill, base));
	}

	/** See {@link PhantomPartySupport#partyHasLiveSkillRezzer}. */
	boolean partyHasLiveSkillRezzer(Party party)
	{
		return phantomPartySupport().partyHasLiveSkillRezzer(party);
	}

	/** See {@link PhantomPartySupport#tryScrollRez}. */
	boolean tryScrollRez(Member state, long now)
	{
		return phantomPartySupport().tryScrollRez(state, now);
	}

	// ===== Combat roles: assist the leader's target, or free-hunt =====

	void combatTick(Member state)
	{
		final Player npc = state.npc;
		final Player owner = state.owner;
		lowHpSkillHold(state);
		if (PhantomClassRecovery.tick(npc, state.play,
			FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER && !partyUnderAttack(state) && !raidEngaged(state) && !npc.isInCombat() && !owner.isInCombat()
			&& (npc.calculateDistance2D(owner) <= SUPPORT_RANGE) && (System.currentTimeMillis() >= state.noSitUntil)
			&& !((owner.getTarget() instanceof Monster leaderTarget) && !leaderTarget.isDead())
			&& !((npc.getTarget() instanceof Monster active) && !active.isDead())))
		{
			state.downtime.pause(System.currentTimeMillis());
			traceOrder(state, "combat tick taken by class recovery (charge up / MP skill)");
			return;
		}
		if (!state.assist && !state.holding && !_camps.containsKey(owner.getObjectId()) && freeHuntDowntime(state))
		{
			traceOrder(state, "combat tick taken by free hunt downtime");
			return;
		}

		// Summoner lineages: a leader's "summon me" (Summon Friend), then servitor upkeep (call it, heal it, buff it).
		if (serveSummonFriend(state) || maintainServitor(state))
		{
			traceOrder(state, "combat tick taken by servitor upkeep");
			return;
		}
		// A summoner also keeps up the curated buffs it knows on itself and the party. maintainPartyBuffs already leaves a slot
		// alone when a stronger buff holds it (PhantomBuffs.needsBuff) and when another buffer is landing it (reserveBuff),
		// so a Prophet's better buffs are never overwritten by the summoner's.
		if (npc.getPlayerClass().isSummoner() && !npc.isCastingNow() && !npc.isAttackingNow() && !underAttack(npc) && maintainPartyBuffs(state))
		{
			return;
		}

		// SWS/BD: keeping the songs/dances running beats swinging - it's the whole point of the class, and the
		// 2-minute recast loop is legitimate to maintain mid-fight (unlike 20-minute buffs). Runs in both assist
		// and free-hunt modes.
		if (maintainSongs(state))
		{
			return;
		}
		if ((state.role == PartyRole.SINGER) || (state.role == PartyRole.DANCER))
		{
			traceOrder(state, "songs gave the tick back to fighting");
		}
		// TANK panic button: pop Ultimate Defense when critically low and still being hit.
		if ((state.role == PartyRole.TANK) && maybeSurvival(state))
		{
			return;
		}
		// Knight cubic upkeep: resummon any wanted cubic that expired or was lost on death.
		if (maintainCubics(state))
		{
			return;
		}
		// ARCHER skill discipline: park the skill bar when MP runs low (plain soulshotted auto-shots keep firing
		// for free), restore it once recovered.
		if (state.role == PartyRole.ARCHER)
		{
			manageArcherSkills(state);
			if (manageArcherMp(state))
			{
				restForMp(state);
				return; // out of MP for even a bow shot - recover when safe
			}
		}

		if (state.role == PartyRole.BOUNTY_HUNTER && state.fieldSweepingInProcess)
		{
			runSweepOnSelectedCorpses(state);
			return;
		}

		// Sweep a corpse this spoiler spoiled as soon as nothing is hitting it, even mid-fight: the sweep scan used to run only
		// once the whole fight was over, and a corpse swept after the party's next pull had already decayed was simply lost.
		if (state.role == PartyRole.BOUNTY_HUNTER)
		{
			rememberSpoiled(state);
		}
		// A corpse already within Sweeper range is swept at once, like a player would, even with something still hitting the bot;
		// one it has to walk to waits for a free moment.
		if ((state.role == PartyRole.BOUNTY_HUNTER) && (!underAttack(npc) || spoiledCorpseInReach(state)) && checkForSweepableMobs(state))
		{
			return;
		}

		// Out of the fight a stance that drains MP (Vicious Stance) goes off; the next fight turns it back on. Not while a fight is about to start
		// (a live monster on this member's or the leader's target, or the leader fighting): a member that has not swung yet is not "in combat",
		// so its new stance went off every tick and was cast again on the next, and it never attacked (FPC-870, Orc Mystic Soul Cry).
		if (!npc.isInCombat() && !owner.isInCombat() && !((npc.getTarget() instanceof Monster ownFocus) && !ownFocus.isDead()) && !((owner.getTarget() instanceof Monster leaderFocus) && !leaderFocus.isDead()))
		{
			PhantomPlaystyleEngine.dropStances(npc, state.play);
		}

		// Camp-and-pull overrides both assist and free-hunt: the party holds at a fixed anchor and fights only what
		// the puller brings in. The songs/survival/archer upkeep above still applies (a camp fighter still sings,
		// pops UD, etc.), so the camp branch sits below it.
		final Camp camp = _camps.get(owner.getObjectId());
		if (camp != null)
		{
			campTick(state, camp);
			return;
		}

		// Holding ("hold" stays put, "stop" keeps following): ignore the leader's target. Only a mob actually hitting this member
		// is fought, so a held member is never left standing there taking hits. Raids are excluded by attackerOnMe.
		if (state.holding)
		{
			final Monster onMe = attackerOnMe(state, null, false);
			if ((onMe != null) && engageFocus(state, onMe))
			{
				return;
			}
			stopServitorCombat(npc);
			if (!restForMp(state) && state.following)
			{
				driveFollow(state, owner); // "stop": passive, but still with the leader ("hold" clears following)
			}
			return;
		}

		if (state.assist)
		{
			final WorldObject t = owner.getTarget();
			// Siege test support (off by default): with the siege target flag on, a castle guard or door the leader
			// targets is a legal party target even though it is not a Monster. Handled on its own small path.
			// Defending works like it does against monsters: the leader's guard target comes first; a guard on this
			// member beats a door target (doors do not hit back); with no siege target, a guard on anyone in the party.
			final boolean siegeTarget = PhantomSiege.isSiegeTarget(npc, t) && (owner.calculateDistance2D(t) <= ASSIST_MAX_RANGE);
			Creature siegeFocus = null;
			if (siegeTarget)
			{
				siegeFocus = (t instanceof Defender) ? (Creature) t : PhantomSiege.guardOnParty(npc, owner, true);
				if (siegeFocus == null)
				{
					siegeFocus = (Creature) t;
				}
			}
			else if (PhantomSiege.isActive())
			{
				siegeFocus = PhantomSiege.guardOnParty(npc, owner, false);
			}
			if ((siegeFocus != null) && engageSiegeTarget(state, siegeFocus))
			{
				return;
			}
			// Assist only real, legal mob targets. A forbidden target the owner clicked - a fake-player shopkeeper
			// (attacking it flags the phantom for PvP, the "seller got nuked in town" bug), a treasure box, or a quest
			// monster - is never assisted, exactly as it is never picked while free-hunting.
			final boolean haveTarget = (t instanceof Monster) && !((Monster) t).isDead() && !PhantomManager.isPhantomForbiddenTarget((Monster) t) && (owner.calculateDistance2D(t) <= ASSIST_MAX_RANGE);

			// Raid pull control: against a RAID target the party HOLDS until the tank initiates. The tank engages only
			// when ordered ("tank attack"); once it has the boss's threat the rest of the party is released to assist
			// (and can then freely switch between the boss and its adds). Normal mobs are unaffected. When no raid is
			// targeted AND none is engaged near the party, the fight is over - re-arm the hold for the next pull.
			final boolean raidTarget = haveTarget && ((Monster) t).isRaid();
			if (!raidTarget)
			{
				// Re-arm the hold once the fight is over, but only pay for the raid scan if we're actually in a pull
				// state (so normal farming, the common case, never scans here).
				if ((state.pullOrdered || hasRaidRelease(owner)) && (engagedRaid(state) == null))
				{
					state.pullOrdered = false;
					state.rescueHold.clear();
					clearRaidRelease(owner);
					_focusBoss.remove(owner.getObjectId()); // the boss focus lasts one fight (FPC-608)
					_spreadAdds.remove(owner.getObjectId()); // so does spreading over the adds (FPC-682)
				}
				else if (_noTankSince.containsKey(owner.getObjectId()) && (engagedRaid(state) == null))
				{
					_noTankSince.remove(owner.getObjectId()); // clicked off an idle boss: no partial countdown left behind
				}
			}
			Monster gatedFallback = null;
			if (raidTarget && !mayAttackRaid(state, (Monster) t))
			{
				// The leader's raid target is still gated - but don't just idle if there is something this member
				// may legally fight instead (an execute-range add, a minion on the leader or on this member, a
				// released target). Standing down while the raid chewed the party was most of the second wipe.
				gatedFallback = (state.role != PartyRole.TANK) ? raidFallbackTarget(state) : null;
				if (gatedFallback == null)
				{
					holdForPull(state); // wait near the leader, don't feed the raid yet
					return;
				}
			}

			// Raid tactics for a DPS member. (a) Kill order: while the boss has live minions/adds up, clear the adds
			// first (only adds the tank already holds/are released, so this never pulls an untanked add). (b) Ranged
			// step-out: an archer/nuker breaks out of a telegraphed boss AoE before it lands, then resumes fire.
			Monster focus = (gatedFallback != null) ? gatedFallback : (haveTarget ? (Monster) t : null);
			if (raidTarget && isDps(state.role))
			{
				if (isRanged(state.role) && avoidAoe(state))
				{
					return; // get clear of the AoE before resuming fire
				}
				final Monster boss = _focusBoss.contains(owner.getObjectId()) ? engagedBoss(state) : null;
				if ((boss != null) && mayAttackRaid(state, boss))
				{
					focus = boss; // "focus boss": every DPS on the boss, adds or not, whatever the leader has targeted (FPC-608)
				}
				else
				{
					final Monster add = raidKillOrderTarget(state, (Monster) t);
					if (add != null)
					{
						focus = add;
					}
				}
			}

			// The TANK holds and hits the raid BOSS itself, not whatever add the player happens to be shooting - so it
			// melees the boss (sustaining the hate that keeps the boss off the squishies) while the DPS burn the adds.
			// Only once it's allowed to engage the raid (after the "tank attack" order), so the pre-pull hold still works.
			if (actsAsTank(state))
			{
				final Monster boss = engagedBoss(state);
				if ((boss != null) && mayAttackRaid(state, boss))
				{
					focus = boss;
				}
			}

			// Leader dead or targetless while a raid fight is still running: fight what we legally can (the
			// fallback scan) instead of standing in the fire doing nothing - the party must not go passive the
			// moment the human dies. Gated on the mood's engaged-raid handle so normal farming never pays the scan.
			if ((focus == null) && (state.role != PartyRole.TANK))
			{
				final PartyMood mood = mood(owner);
				if ((mood != null) && (mood.engagedRaid != null))
				{
					focus = raidFallbackTarget(state);
				}
			}

			// Self-preservation for the squishy ranged roles: something has latched onto us and no tank is holding
			// it. Usually it controls/steps away and we carry on shooting the party's target; only when that is
			// losing does the attacker become the focus. Gated on actually HAVING a party target - kiting exists to
			// protect focus fire, so with nothing to assist there is nothing to protect and the block below simply
			// engages the attacker instead.
			if ((focus != null) && peels(state))
			{
				final Monster onMe = attackerOnMe(state, focus);
				if (onMe != null)
				{
					if (shouldEscalatePeel(state, onMe))
					{
						focus = onMe;
					}
					else if (peelDefend(state, onMe))
					{
						return; // disengaging this tick - engaging now would cancel the move
					}
				}
			}

			// Nothing to assist - the leader's target just died, or they have none. The "don't break focus fire"
			// rule that keeps a member on the party's target has nothing to protect here, so with no kill target
			// EVERY role, melee included, simply kills whatever is on it. Without this a member walks back to its
			// formation slot between pulls while a mob chews on it, which reads as completely broken.
			if (focus == null)
			{
				focus = attackerOnMe(state, null, false);
			}
			// Defend the party: a mob that has latched onto the leader or another member is everybody's problem, the
			// way a human party reacts when something aggros mid-hunt. Covers "nothing targeted" and also a leader
			// target nobody is fighting yet (still walking in) while another mob is already chewing on a partymate.
			if ((focus == null) || (!focus.isRaid() && !isHatingParty(state, focus)))
			{
				final Monster defend = partyAttacker(state, focus);
				if (defend != null)
				{
					focus = defend;
				}
			}

			// Engage the chosen focus - the shared fight logic (raid aggro-easing, nuker CC, caster range-hold, tank
			// threat, dagger rear, archer positioning, auto-attack upkeep), reused by camp mode. Returns false only
			// when a mage just ran dry, so we fall through to the rest path instead of meleeing on an empty bar.
			if ((focus != null) && engageFocus(state, focus))
			{
				return;
			}

			// if the battle is over, then it's probably a good time to look for spoiled mobs and spoil them
			if (focus == null) {
				if ((state.role == PartyRole.BOUNTY_HUNTER) && checkForSweepableMobs(state))
				{
					return;
				}
				// Fight's over and nothing is on the party: pick up what dropped (FakePlayerPartyPickup).
				if (collectLoot(state))
				{
					return;
				}
			}
			// Nothing to assist (or a nuker that just ran dry): a caster low on MP sits to recover when safe;
			// otherwise stick with the leader.
			if (restForMp(state))
			{
				return;
			}
			if (state.following)
			{
				driveFollow(state, owner);
			}
			return;
		}

		// Free-hunt mode: AutoPlay drives target selection.
		// Ranged self-preservation runs FIRST and regardless of what we're already shooting: a member that is busy
		// killing something else while a second mob eats it is exactly the "he ignored the thing hitting him" case.
		// Normally this controls/kites and returns null (carry on with AutoPlay's pick); a returned target means
		// kiting is losing and it should fight that instead.
		if (peels(state))
		{
			// In free hunt the "focus" is simply whatever AutoPlay currently has us on.
			final Monster onMe = attackerOnMe(state, (npc.getTarget() instanceof Monster) ? (Monster) npc.getTarget() : null);
			if (onMe != null)
			{
				if (shouldEscalatePeel(state, onMe))
				{
					standIfSitting(npc);
					npc.setTarget(onMe);
					if (!tryPlaystyle(state, onMe) && !castsSpells(state))
					{
						keepSwinging(state, onMe);
					}
					return;
				}
				if (peelDefend(state, onMe))
				{
					return;
				}
			}
		}
		// Belt-and-braces retaliation for the roles the peel logic doesn't cover (melee): if a mob is beating on this
		// member and it still has no target, engage the attacker directly - the scanner can be slow or shy
		// (respectful-hunt edge cases), and a member standing there being hit without answering reads as broken.
		if ((npc.getTarget() == null) && !npc.isAttackingNow() && !npc.isCastingNow())
		{
			final Monster defend = freeHuntDefenseTarget(state);
			if (defend != null)
			{
				standIfSitting(npc);
				npc.setTarget(defend);
				if (!castsSpells(state))
				{
					npc.setRunning();
					npc.getAI().setIntention(Intention.ATTACK, defend); // a caster holds the target for AutoUse
				}
			}
		}
		// With this member's offensive AutoUse list parked (the playstyle engine owns it), free-hunt still gets
		// its skills: play the class on whatever AutoPlay/retaliation is currently targeting. Between skills a
		// melee member or archer keeps swinging: AutoPlay only issues an attack when the AI is not already set to
		// attack, so a swing loop a cast stopped would otherwise never restart (the member stood there casting
		// until its MP ran out, then took hits doing nothing).
		if (npc.getTarget() instanceof Monster)
		{
			final Monster freeTarget = (Monster) npc.getTarget();
			if (!freeTarget.isDead())
			{
				final boolean caster = castsSpells(state);
				// AutoPlay never walks a caster into spell range (it stops at "mage, does not auto hit"), so a nuker that
				// picked a mob beyond its reach would stand there for good: close in the same way assist does.
				if (caster)
				{
					positionCaster(state, freeTarget);
				}
				if (!tryPlaystyle(state, freeTarget) && !caster)
				{
					keepSwinging(state, freeTarget);
				}
			}
		}
	}

	/** See {@link PhantomPartyMovement#freeHuntDowntime}. */
	boolean freeHuntDowntime(Member state)
	{
		return phantomPartyMovement().freeHuntDowntime(state);
	}

	/** See {@link PhantomPartyLoot#collectLoot}. */
	boolean collectLoot(Member state)
	{
		return phantomPartyLoot().collectLoot(state);
	}

	/** @return {@code true} if a live mob near this member is on anyone in its party (or on a party member's summon). */
	boolean partyUnderAttack(Member state)
	{
		for (Monster mob : World.getInstance().getVisibleObjectsInRange(state.npc, Monster.class, SUPPORT_RANGE))
		{
			if (isHatingParty(state, mob))
			{
				return true;
			}
		}
		return false;
	}

	/** See {@link PhantomPartyLoot#spoiledCorpseInReach}. */
	boolean spoiledCorpseInReach(Member state)
	{
		return phantomPartyLoot().spoiledCorpseInReach(state);
	}

	/** See {@link PhantomPartyLoot#rememberSpoiled}. */
	void rememberSpoiled(Member state)
	{
		phantomPartyLoot().rememberSpoiled(state);
	}

	/** See {@link PhantomPartyLoot#checkForSweepableMobs}. */
	boolean checkForSweepableMobs(Member state)
	{
		return phantomPartyLoot().checkForSweepableMobs(state);
	}

	/** See {@link PhantomPartyLoot#runSweepOnSelectedCorpses}. */
	void runSweepOnSelectedCorpses(Member state)
	{
		phantomPartyLoot().runSweepOnSelectedCorpses(state);
	}

	/**
	 * Drives a member to fight one chosen {@code focus} mob: the shared engage logic used by both assist mode and
	 * camp mode. Handles raid aggro-easing (a no-op on trash), nuker CC + cast-range hold, the archer target-switch
	 * beat and raid backline, tank threat, dagger rear positioning, and keeping a live auto-attack on the focus.
	 * @return {@code true} if the member is now acting on the focus (caller should return this tick); {@code false}
	 *         only when a mage just ran dry of MP (its target was dropped) so the caller falls through to resting.
	 */
	boolean engageFocus(Member state, Monster focus)
	{
		final Player npc = state.npc;
		// Never fight inside a peace zone. Mobs don't live in one, so a focus here is a town target (e.g. a fake-player
		// shopkeeper the owner clicked, or a mob chased to the border); attacking it is both illegal for the player and
		// the "phantoms nuked a seller in Gludio" bug. Stand down - dropping the target lets the caller rest/hold.
		if (npc.isInsideZone(ZoneId.PEACE) || focus.isInsideZone(ZoneId.PEACE))
		{
			stopServitorCombat(npc);
			npc.setTarget(null);
			return false;
		}
		state.sitOrdered = false; // fighting ends a "sit" order: after the fight the normal rest rules decide
		// A DPS that ripped raid aggro off the tank holds fire for a beat so the taunt can land (raid-only; no-op on trash).
		if (isDps(state.role) && easeAggro(state, focus))
		{
			stopServitorCombat(npc);
			return true;
		}
		commandServitor(state, focus); // a servitor or pet respects its master's hold-fire gate
		if (castsSpells(state))
		{
			// A nuker casts from range - it must NEVER be given a physical ATTACK intention (that walked a caster into
			// melee to auto-hit even on a full MP bar). Hold at cast range; AutoUse fires the nukes. Out of MP, drop the
			// target and return false so the caller sits it down to recharge instead of meleeing. A mystic with no
			// attack spell at all (a starter Orc Mystic) is not a caster yet and falls through to melee below.
			if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER ? (npc.isCastingNow() || (npc.getCurrentMpPercent() >= MP_REST_SIT) || (PhantomPlaystyleEngine.combatAvailability(npc, focus, state.play, healerReady(state), underAttack(npc), mpReserve(state.role), state.role.name()) != PhantomCombatPolicy.Availability.UNAVAILABLE)) : (npc.getCurrentMpPercent() >= CASTER_MIN_MP))
			{
				if (maybeCrowdControl(state, focus)) // a loose add on a squishy gets slept/rooted first
				{
					return true;
				}
				standIfSitting(npc);
				npc.setTarget(focus);
				if (!positionCaster(state, focus)) // walking to its raid ring slot: the cast waits a tick or two, or it would stop the walk
				{
					tryPlaystyle(state, focus); // with AutoUse parked, the engine fires the class's nukes/debuffs
				}
				return true;
			}
			npc.setTarget(null);
			return false;
		}
		// An archer takes a short human beat before swinging onto a NEW target instead of snapping the same tick.
		if ((state.role == PartyRole.ARCHER) && assistSwitchPending(state, focus))
		{
			return true;
		}
		standIfSitting(npc);
		if ((state.role == PartyRole.ARCHER) && focus.isRaid())
		{
			npc.setTarget(focus);
			// A boss: its slot on the ring around it, inside bow reach (FPC-474). A minion: the old spread lane.
			// Hold inside bow reach (not the 720 backline a bow can't shoot from), tight spread so outer lanes reach too.
			final RingMove ring = focus.isRaidMinion() ? RingMove.FAILED : raidRing(state, focus, archerHoldRange(state), null, 0);
			if ((ring == RingMove.MOVED) || ((ring == RingMove.FAILED) && positionRaidBackline(state, focus, archerHoldRange(state), ARCHER_BACKLINE_TOLERANCE, ARCHER_SPREAD_STEP)))
			{
				return true;
			}
		}
		// A tank actively holds threat; a dagger slides to the rear. If either acted this tick, skip the attack re-issue.
		if (actsAsTank(state))
		{
			holdRaidHate(state, focus);
		}
		if ((state.role == PartyRole.TANK) && (!focus.isRaid() || actsAsTank(state)) && maintainThreat(state, focus))
		{
			return true;
		}
		if ((state.role == PartyRole.DAGGER) && positionRear(state, focus))
		{
			return true;
		}
		// Class playstyle: the first listed skill whose moment has come (opener from the rear, a banked-charge
		// spender, a pack AoE, a healer-gated limit). Firing one skips the attack re-issue this tick; the swing
		// resumes next tick.
		if (tryPlaystyle(state, focus))
		{
			state.castStuckSince = 0L; // a fresh cast launched this tick - nothing stale for the watchdog below to clear
			return true;
		}
		keepSwinging(state, focus);
		return true;
	}

	/** See {@link PhantomPartyRaidCoordinator#engageSiegeTarget}. */
	boolean engageSiegeTarget(Member state, Creature target)
	{
		return phantomPartyRaidCoordinator().engageSiegeTarget(state, target);
	}

	/**
	 * Keeps a live auto-attack on {@code focus}: engages or retargets through the AI, and relaunches a swing loop that a
	 * skill cast stopped. Phantoms cast by calling {@code doCast} directly, so the AI is never told to go back to
	 * attacking, and a swing that comes due mid-cast is dropped (AbstractAI ignores READY_TO_ACT while casting). Used by
	 * assist, camp and free hunt, and by a Warcryer-line support meleeing between buffs.
	 */
	void keepSwinging(Member state, Creature focus)
	{
		if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER)
		{
			PhantomCombatActions.observe(state.npc, state.play);
			PhantomCombatActions.maintainAttack(state.npc, focus);
			return;
		}
		// Keep a live auto-attack on the focus so a clientless melee/archer keeps plinking with soulshots between skills
		// instead of dropping to IDLE. THE CORE PROBLEM: after a playstyle skill the cast interrupts the melee loop, and
		// the AI is left INTENDING attack on this same focus but with no swing scheduled. Re-issuing setIntention(ATTACK,
		// focus) then does nothing, because CreatureAI.onIntentionAttack treats "already ATTACK on this target" as a
		// no-op (it just sends ActionFailed) instead of relaunching - so the member stands idle taking hits until some
		// other event disturbs its intention (why a "follow" order temporarily un-sticks it, and why this is not tied to
		// MP: it happens after every cast). isAttackingNow() stays true for the whole attack interval (attackEndTime =
		// now + timeBetweenAttacks), so it is false ONLY when the loop is genuinely stopped - exactly this wedge. In that
		// wedged case we poke THINK to relaunch the swing (doAttack self-guards via isAttackDisabled, so it can never
		// swing early); any other case re-engages/retargets normally through setIntention.
		final Player npc = state.npc;
		final long now = System.currentTimeMillis();
		boolean casting = npc.isCastingNow();
		if (casting)
		{
			// Safety net for the separate clientless quirk where a cast flag lingers set after the skill finished (the
			// same one restForMp clears with abortCast before sitting). If it outlives any real melee cast, treat it as
			// stuck, clear it, and attack this tick so a stuck flag can never suppress the swing either.
			if (state.castStuckSince == 0L)
			{
				state.castStuckSince = now;
			}
			else if ((now - state.castStuckSince) >= CAST_FLAG_STALE_MS)
			{
				npc.abortCast();
				state.castStuckSince = 0L;
				casting = false;
			}
		}
		else
		{
			state.castStuckSince = 0L;
		}
		if (!casting && (!npc.isAttackingNow() || (npc.getTarget() != focus)))
		{
			npc.setTarget(focus);
			npc.setRunning();
			if ((npc.getAI().getIntention() == Intention.ATTACK) && (npc.getAI().getAttackTarget() == focus))
			{
				// The wedge: setIntention(ATTACK, focus) would no-op here. Poke THINK so onActionThink -> thinkAttack ->
				// doAttack relaunches the interrupted swing.
				npc.getAI().notifyAction(Action.THINK);
				if (DEBUG)
				{
					dbg("ATTACK-RESUME '" + npc.getName() + "' (" + state.role + ") re-launched auto-attack on '" + focus.getName() + "' (" + npc.getCurrentHpPercent() + "% HP / " + npc.getCurrentMpPercent() + "% MP)");
				}
			}
			else
			{
				npc.getAI().setIntention(Intention.ATTACK, focus); // fresh engage or retarget - onIntentionAttack relaunches on its own
			}
		}
	}

	// ===== Summoner lineages: servitor upkeep, servitor combat, Summon Friend =====

	/** See {@link PhantomPartySupport#servitorBuffLands}. */
	static boolean servitorBuffLands(Summon pet, Skill buff)
	{
		return PhantomPartySupport.servitorBuffLands(pet, buff);
	}

	/** See {@link PhantomPartySupport#stockServitorCrystals}. */
	static void stockServitorCrystals(Player npc)
	{
		PhantomPartySupport.stockServitorCrystals(npc);
	}

	/** See {@link PhantomPartySupport#maintainServitor}. */
	boolean maintainServitor(Member state)
	{
		return phantomPartySupport().maintainServitor(state);
	}

	/** Summons that never attack on command (Summon.PASSIVE_SUMMONS, private there). */
	private static final java.util.Set<Integer> PASSIVE_SUMMONS = java.util.Set.of(12564, 12621, 14702, 14703, 14704, 14705, 14706, 14707, 14708, 14709, 14710, 14711, 14712, 14713, 14714, 14715, 14716, 14717, 14718, 14719, 14720, 14721, 14722, 14723, 14724, 14725, 14726, 14727, 14728, 14729, 14730, 14731, 14732, 14733, 14734, 14735, 14736);

	/**
	 * The checks a player's own attack order goes through (Summon.canAttack), without the owner's target: a passive summon,
	 * a hungry pet that no longer obeys, or a pet more than 20 levels above its owner is not sent in.
	 */
	static boolean mayAttack(Summon pet, Player owner)
	{
		return !PASSIVE_SUMMONS.contains(pet.getId()) && !pet.isBetrayed() && !(pet.isPet() && ((pet.getLevel() - owner.getLevel()) > 20));
	}

	/** See {@link PhantomPartySupport#commandServitor}. */
	void commandServitor(Member state, Monster focus)
	{
		phantomPartySupport().commandServitor(state, focus);
	}

	/** See {@link PhantomPartySupport#drinkCombatPotions}. */
	void drinkCombatPotions(Member state)
	{
		phantomPartySupport().drinkCombatPotions(state);
	}

	/** See {@link PhantomPartyMembership#isPhantomMember}. */
	boolean isPhantomMember(Player player)
	{
		return phantomPartyMembership().isPhantomMember(player);
	}

	/** See {@link PhantomPartyCommands#serveSummonFriend}. */
	boolean serveSummonFriend(Member state)
	{
		return phantomPartyCommands().serveSummonFriend(state);
	}

	// ===== Camp-and-pull (Bucket 3): hold a fixed camp; a named puller drags mobs back to be killed there =====

	/** See {@link PhantomPartyMovement#campTick}. */
	void campTick(Member state, Camp camp)
	{
		phantomPartyMovement().campTick(state, camp);
	}

	/** See {@link PhantomPartyMovement#campFocus}. */
	Monster campFocus(Member state, Camp camp)
	{
		return phantomPartyMovement().campFocus(state, camp);
	}

	/** See {@link PhantomPartyMovement#holdAtCamp}. */
	void holdAtCamp(Member state, Location anchor)
	{
		phantomPartyMovement().holdAtCamp(state, anchor);
	}

	/** See {@link PhantomPartyMovement#isPartyCreature}. */
	static boolean isPartyCreature(Player owner, Creature who)
	{
		return PhantomPartyMovement.isPartyCreature(owner, who);
	}

	/** See {@link PhantomPartyMovement#startCamp}. */
	boolean startCamp(Player owner)
	{
		return phantomPartyMovement().startCamp(owner);
	}

	/** See {@link PhantomPartyMovement#startCamp}. */
	boolean startCamp(Player owner, Location anchor)
	{
		return phantomPartyMovement().startCamp(owner, anchor);
	}

	/** See {@link PhantomPartyMovement#startCampPuller}. */
	void startCampPuller(Member state, int size)
	{
		phantomPartyMovement().startCampPuller(state, size);
	}

	/** See {@link PhantomPartyMovement#stopCamp}. */
	boolean stopCamp(Player owner)
	{
		return phantomPartyMovement().stopCamp(owner);
	}

	/**
	 * Living World module API (Interlude+ Hunter's Mark Boon): every bot in the leader's party leaves free-hunt, hold and camp and
	 * assists the leader's current target, the same as the "assist" order but silent.
	 * @param leader the party's owner
	 * @return how many members were switched to assist
	 */
	public int focusLeaderTarget(Player leader)
	{
		if (leader == null)
		{
			return 0;
		}
		stopCamp(leader);
		int switched = 0;
		for (Member m : _members.values())
		{
			if ((m.owner == leader) && m.partied && !m.olympiadHeld)
			{
				setFree(m, false);
				m.following = true;
				switched++;
			}
		}
		return switched;
	}

	/** See {@link PhantomPartyMovement#setCampAnchor}. */
	public boolean setCampAnchor(Player leader, Location anchor)
	{
		return phantomPartyMovement().setCampAnchor(leader, anchor);
	}

	/** See {@link PhantomPartyMovement#clearCampAnchor}. */
	public boolean clearCampAnchor(Player leader)
	{
		return phantomPartyMovement().clearCampAnchor(leader);
	}

	/** Stop remains passive while following; Hold also stops movement. Both revoke earlier attack permission. */
	void stopCombat(Member state, Player owner, boolean holdPosition)
	{
		state.summonFor = null;
		stopServitorCombat(state.npc);
		if (state.npc.isCastingNow() && (state.npc.getLastSkillCast() != null) && (state.npc.getLastSkillCast().getId() == PhantomServitorRules.SUMMON_FRIEND))
		{
			state.npc.abortCast();
		}
		stopCamp(owner);
		clearRaidRelease(owner);
		_focusBoss.remove(owner.getObjectId());
		_spreadAdds.remove(owner.getObjectId());
		state.pullOrdered = false;
		setFree(state, false);
		state.following = !holdPosition;
		state.holding = true; // after setFree, which clears it: passive until a later positive order
		afterHumanDelay(state, () ->
		{
			final Player npc = state.npc;
			if (npc.isAttackingNow() || npc.isInCombat())
			{
				npc.abortAttack();
				npc.setTarget(null);
			}
			npc.getAI().setIntention(Intention.IDLE);
			if (!holdPosition)
			{
				ensureFollow(state);
			}
		});
		deliver(state, holdPosition ? "holding here" : "stopping, right behind you");
	}

	/** See {@link PhantomPartyRaidCoordinator#raidEncounterActive}. */
	static boolean raidEncounterActive(int objectId)
	{
		return PhantomPartyRaidCoordinator.raidEncounterActive(objectId);
	}

	/** An attack order ("tank attack", "all attack") ends an earlier "stop"/"hold" so the member actually fights again. */
	void resumeAttackOrder(Member state)
	{
		state.rescueHold.clear();
		state.sitOrdered = false;
		if (state.holding)
		{
			state.following = true;
			setFree(state, false); // clears holding and moves the member back with the leader
		}
	}

	/** See {@link PhantomPartyRaidCoordinator#gate}. */
	boolean gate(Member state, boolean allowed, String reason)
	{
		return phantomPartyRaidCoordinator().gate(state, allowed, reason);
	}

	/** See {@link PhantomPartyRaidCoordinator#mayAttackRaid}. */
	boolean mayAttackRaid(Member state, Monster raid)
	{
		return phantomPartyRaidCoordinator().mayAttackRaid(state, raid);
	}

	/** See {@link PhantomPartyRaidCoordinator#hasRaidRelease}. */
	boolean hasRaidRelease(Player owner)
	{
		return phantomPartyRaidCoordinator().hasRaidRelease(owner);
	}

	/** See {@link PhantomPartyRaidCoordinator#clearRaidRelease}. */
	void clearRaidRelease(Player owner)
	{
		phantomPartyRaidCoordinator().clearRaidRelease(owner);
	}

	/** See {@link PhantomPartyRaidCoordinator#relockBoss}. */
	void relockBoss(Player owner)
	{
		phantomPartyRaidCoordinator().relockBoss(owner);
	}

	/** See {@link PhantomPartyRaidCoordinator#raidKey}. */
	static long raidKey(int ownerId, int raidObjectId)
	{
		return PhantomPartyRaidCoordinator.raidKey(ownerId, raidObjectId);
	}

	/** See {@link PhantomPartyRaidCoordinator#raidOwnerId}. */
	static int raidOwnerId(long key)
	{
		return PhantomPartyRaidCoordinator.raidOwnerId(key);
	}

	/** See {@link PhantomPartyMovement#holdForPull}. */
	void holdForPull(Member state)
	{
		phantomPartyMovement().holdForPull(state);
	}

	/** See {@link PhantomPartyMovement#positionCaster}. */
	boolean positionCaster(Member state, Monster target)
	{
		return phantomPartyMovement().positionCaster(state, target);
	}

	/** See {@link PhantomPartyMovement#casterReach}. */
	static int casterReach(Member state)
	{
		return PhantomPartyMovement.casterReach(state);
	}

	/** See {@link PhantomPartyMovement#castsSpells}. */
	static boolean castsSpells(Member state)
	{
		return PhantomPartyMovement.castsSpells(state);
	}

	/** See {@link PhantomPartyRaidCoordinator#positionRaidBackline}. */
	boolean positionRaidBackline(Member state, Monster raid, int desiredRange, int tolerance)
	{
		return phantomPartyRaidCoordinator().positionRaidBackline(state, raid, desiredRange, tolerance);
	}

	/** See {@link PhantomPartyRaidCoordinator#positionRaidBackline}. */
	boolean positionRaidBackline(Member state, Monster raid, int desiredRange, int tolerance, int spreadStep)
	{
		return phantomPartyRaidCoordinator().positionRaidBackline(state, raid, desiredRange, tolerance, spreadStep);
	}

	/** What {@link #raidRing} did this tick. */
	enum RingMove
	{
		/** It is in its slot (or close enough): fight from here. */
		PLACED,
		/** It was sent towards its slot: skip this tick's action. */
		MOVED,
		/** No usable slot (a cramped room, the ring does not reach the anchor): the caller keeps its old placement. */
		FAILED
	}

	/** See {@link PhantomPartyRaidCoordinator#raidRing}. */
	RingMove raidRing(Member state, Monster boss, int reach, Creature keepNear, int keepRange)
	{
		return phantomPartyRaidCoordinator().raidRing(state, boss, reach, keepNear, keepRange);
	}

	/** See {@link PhantomPartyRaidCoordinator#supportRaidPosition}. */
	boolean supportRaidPosition(Member state, Player tank)
	{
		return phantomPartyRaidCoordinator().supportRaidPosition(state, tank);
	}

	/** See {@link PhantomPartyMovement#losStandPoint}. */
	Location losStandPoint(Player npc, Creature target, double nx, double ny, double perpX, double perpY, int desiredRange, int lane)
	{
		return phantomPartyMovement().losStandPoint(npc, target, nx, ny, perpX, perpY, desiredRange, lane);
	}

	/** See {@link PhantomPartyRaidCoordinator#holdRaidHate}. */
	void holdRaidHate(Member state, Monster focus)
	{
		phantomPartyRaidCoordinator().holdRaidHate(state, focus);
	}

	/** See {@link PhantomPartyRaidCoordinator#maintainThreat}. */
	boolean maintainThreat(Member state, Monster assistTarget)
	{
		return phantomPartyRaidCoordinator().maintainThreat(state, assistTarget);
	}

	/** {@code true} if the member knows the skill and can cast it right now (not on cooldown, enough MP). */
	static boolean castable(Player npc, Skill skill)
	{
		return (skill != null) && !npc.isSkillDisabled(skill) && (npc.getCurrentMp() >= skill.getMpConsume());
	}

	/** See {@link PhantomPartySupport#tryServitorUtility}. */
	static boolean tryServitorUtility(Summon pet, Creature focus, boolean forceUse)
	{
		return PhantomPartySupport.tryServitorUtility(pet, focus, forceUse);
	}

	/** See {@link PhantomPartySupport#canCastSupportSkill}. */
	static boolean canCastSupportSkill(Player npc, Skill skill, WorldObject target)
	{
		return PhantomPartySupport.canCastSupportSkill(npc, skill, target);
	}

	/** See {@link PhantomPartySupport#canSummonFriendTarget}. */
	static boolean canSummonFriendTarget(Player caster, Player target)
	{
		return PhantomPartySupport.canSummonFriendTarget(caster, target);
	}

	/** See {@link PhantomPartySupport#stopServitorCombat}. */
	static void stopServitorCombat(Player npc)
	{
		PhantomPartySupport.stopServitorCombat(npc);
	}

	/** See {@link PhantomPartyRaidCoordinator#resolveTaunts}. */
	void resolveTaunts(Member state)
	{
		phantomPartyRaidCoordinator().resolveTaunts(state);
	}

	// ===== Class competence (Bucket 2): songs/dances, panic buttons, discipline, positioning, CC =====

	/** See {@link PhantomPartySupport#maintainCubics}. */
	boolean maintainCubics(Member state)
	{
		return phantomPartySupport().maintainCubics(state);
	}

	/** See {@link PhantomPartySupport#summonMissingCubic}. */
	static boolean summonMissingCubic(Player npc, List<Integer> wanted, int urgent, boolean busy, boolean freeCrystals, IntConsumer present, Predicate<Skill> cast)
	{
		return PhantomPartySupport.summonMissingCubic(npc, wanted, urgent, busy, freeCrystals, present, cast);
	}

	/** See {@link PhantomPartySupport#wantedCubics}. */
	List<Integer> wantedCubics(Member state)
	{
		return phantomPartySupport().wantedCubics(state);
	}

	/** See {@link PhantomPartySupport#coreOrFirstCubic}. */
	static int coreOrFirstCubic(Player npc)
	{
		return PhantomPartySupport.coreOrFirstCubic(npc);
	}

	/** See {@link PhantomPartySupport#cubicLimit}. */
	static int cubicLimit(Player npc)
	{
		return PhantomPartySupport.cubicLimit(npc);
	}

	/** See {@link PhantomPartySupport#dismissCubic}. */
	static void dismissCubic(Player npc, int cubicId)
	{
		PhantomPartySupport.dismissCubic(npc, cubicId);
	}

	/** See {@link PhantomPartySupport#partyKnightKnows}. */
	boolean partyKnightKnows(Member state, int skillId)
	{
		return phantomPartySupport().partyKnightKnows(state, skillId);
	}

	/** See {@link PhantomPartySupport#maintainSongs}. */
	boolean maintainSongs(Member state)
	{
		return phantomPartySupport().maintainSongs(state);
	}

	/** See {@link PhantomPartySupport#resolveSongs}. */
	List<Skill> resolveSongs(Member state)
	{
		return phantomPartySupport().resolveSongs(state);
	}

	/** See {@link PhantomPartySupport#songRotationCap}. */
	int songRotationCap(Member state)
	{
		return phantomPartySupport().songRotationCap(state);
	}

	/** See {@link PhantomPartyCommands#requestedSong}. */
	static Skill requestedSong(Player npc, String text)
	{
		return PhantomPartyCommands.requestedSong(npc, text);
	}

	/**
	 * Parks skills the manager casts by hand out of the AutoUse lists at recruit time. Ultimate Defense is a
	 * SELF-target continuous buff, so {@code registerAutoSkills} queued it as an auto-buff - and AutoUse re-cast
	 * it the moment it was off cooldown, burning the tank's panic button on trash at full HP. The party manager
	 * pops it itself at low HP instead (see {@link #maybeSurvival}).
	 */
	static void parkPanicButtons(Member member)
	{
		if (member.role == PartyRole.TANK)
		{
			member.npc.getAutoUseSettings().getAutoBuffs().remove(Integer.valueOf(UD_SKILL_ID));
		}
	}

	/** Returns hand-managed skills to the AutoUse lists when a member leaves party service (a released friend resumes its ambient life). */
	static void restoreAutoSkills(Member state)
	{
		final Player npc = state.npc;
		giveBackSelfBuffs(state); // self buffs held for an open order (FPC-626)
		// Ultimate Defense is intentionally NOT restored to the auto-buff list. It is a panic button that roots the
		// caster and sits on a 30-minute reuse, so auto-maintaining it froze an ambient phantom out of combat -
		// registerAutoSkills now excludes it (and every emergency self-buff) from the ambient loadout as well, so a
		// released friend resumes ambient life without it. In party it stays hand-cast at low HP by maybeSurvival.
		if (state.parkedAutoSkills != null)
		{
			for (Integer id : state.parkedAutoSkills)
			{
				if (!npc.getAutoUseSettings().getAutoSkills().contains(id))
				{
					npc.getAutoUseSettings().getAutoSkills().add(id);
				}
			}
			state.parkedAutoSkills = null;
		}
		if (state.play.parkedIds != null)
		{
			for (Integer id : state.play.parkedIds)
			{
				if (!npc.getAutoUseSettings().getAutoSkills().contains(id))
				{
					npc.getAutoUseSettings().getAutoSkills().add(id);
				}
			}
			state.play.parkedIds = null;
		}
		if (state.play.parkedBuffIds != null)
		{
			for (Integer id : state.play.parkedBuffIds)
			{
				if (!npc.getAutoUseSettings().getAutoBuffs().contains(id))
				{
					npc.getAutoUseSettings().getAutoBuffs().add(id);
				}
			}
			state.play.parkedBuffIds = null;
		}
	}

	/**
	 * TANK survival: pop Ultimate Defense when critically low and still being hit - a real tank hits its panic
	 * button instead of flatlining with it off cooldown. The engine tracks the (15-min) reuse; {@code castable}
	 * gates re-attempts.
	 * @return {@code true} if the cast fired - the caller skips re-issuing an attack over it this tick
	 */
	private boolean maybeSurvival(Member state)
	{
		final Player npc = state.npc;
		if (!state.survivalLookedUp)
		{
			state.survivalLookedUp = true;
			state.survival = npc.getKnownSkill(UD_SKILL_ID);
		}
		if ((state.survival == null) || npc.isCastingNow() || (npc.getCurrentHpPercent() > UD_HP_BURST_PERCENT) || !castable(npc, state.survival) || !underAttack(npc))
		{
			return false;
		}
		// Between the normal (30%) and burst (50%) marks, pop early only under real burst - two or more raid mobs
		// on this tank chew through 20% HP faster than the 1s tick can see (Ruell: 44% -> 5% between two ticks).
		if (npc.getCurrentHpPercent() > UD_HP_PERCENT)
		{
			int raidsOnMe = 0;
			for (Monster raid : engagedRaids(state))
			{
				if (raid.getMostHated() == npc)
				{
					raidsOnMe++;
				}
			}
			if (raidsOnMe < 2)
			{
				return false;
			}
		}
		if (DEBUG)
		{
			dbg("SURVIVAL TANK '" + npc.getName() + "' pops Ultimate Defense at " + npc.getCurrentHpPercent() + "% HP");
		}
		npc.setTarget(npc);
		castManaged(state, state.survival);
		bark(state, "You're tanking, you just dropped to " + npc.getCurrentHpPercent() + "% HP and hit Ultimate Defense. Call it out in one very short line.", "popping ud");
		return true;
	}

	/**
	 * ARCHER skill discipline: below the park mark its offensive skills are pulled out of AutoUse (stashed on the
	 * member) so it plinks with plain soulshotted auto-shots - which cost only a small per-shot bow MP, far less
	 * than dumping every skill off cooldown - instead of emptying the bar; restored once MP recovers. Both marks
	 * are hysteresis so it doesn't flap. (True MP starvation, where even a bow shot can't be paid for, is handled
	 * separately by {@link #manageArcherMp}.)
	 */
	private static void manageArcherSkills(Member state)
	{
		final Player npc = state.npc;
		final int mp = npc.getCurrentMpPercent();
		if ((state.parkedAutoSkills == null) && (mp < ARCHER_SKILL_PARK_MP) && !npc.getAutoUseSettings().getAutoSkills().isEmpty())
		{
			state.parkedAutoSkills = new ArrayList<>(npc.getAutoUseSettings().getAutoSkills());
			npc.getAutoUseSettings().getAutoSkills().clear();
		}
		else if ((state.parkedAutoSkills != null) && (mp >= ARCHER_SKILL_RESUME_MP))
		{
			for (Integer id : state.parkedAutoSkills)
			{
				if (!npc.getAutoUseSettings().getAutoSkills().contains(id))
				{
					npc.getAutoUseSettings().getAutoSkills().add(id);
				}
			}
			state.parkedAutoSkills = null;
		}
	}

	/**
	 * ARCHER MP starvation fallback, independent of Recharge. A bow shot consumes MP and simply FAILS when the
	 * archer can't pay it ({@code Creature.doAttack}), so at that point it stops attacking and holds fire to let
	 * MP regenerate instead of spamming failed shots at a live target; it resumes once a few shots' worth is back
	 * (hysteresis). A support's Recharge, when present, refills faster and ends the rest sooner.
	 * @return {@code true} while holding fire - the caller skips acting this tick
	 */
	static boolean manageArcherMp(Member state)
	{
		final Player npc = state.npc;
		final Weapon bow = npc.getActiveWeaponItem();
		final int shotCost = (bow == null) ? 0 : bow.getMpConsume();
		if (shotCost <= 0) // not a bow, or a bow with no MP cost - nothing to starve on
		{
			state.bowResting = false;
			return false;
		}
		final int mp = (int) npc.getCurrentMp();
		if (state.bowResting)
		{
			if (mp >= (shotCost * BOW_REST_RESUME_SHOTS)) // enough for a short burst - resume firing
			{
				state.bowResting = false;
				return false;
			}
			return true; // still recovering
		}
		if (mp < shotCost) // can't afford even one shot: stop so MP regenerates rather than failing attacks
		{
			state.bowResting = true;
			npc.getAI().setIntention(Intention.IDLE);
			return true;
		}
		return false;
	}

	/**
	 * ARCHER human beat on target switches: when the leader's assist target CHANGES, the archer waits a short
	 * randomized moment before swinging onto the new one, instead of snapping the same game tick. The current
	 * target being re-confirmed costs nothing.
	 * @return {@code true} while the beat is still running - the caller skips acting this tick
	 */
	private static boolean assistSwitchPending(Member state, Monster focus)
	{
		if (focus.getObjectId() == state.lastAssistTargetId)
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		if (state.assistSwitchGate == 0)
		{
			state.assistSwitchGate = now + Rnd.get((int) ASSIST_SWITCH_MIN, (int) ASSIST_SWITCH_MAX);
			return true;
		}
		if (now < state.assistSwitchGate)
		{
			return true;
		}
		state.lastAssistTargetId = focus.getObjectId();
		state.assistSwitchGate = 0;
		return false;
	}

	/**
	 * DPS aggro-easing, raid-only: a DPS whose damage just ripped the boss off the tank stops generating hate for
	 * a few seconds so the taunt can land - instead of dragging the boss around the room by its face. Not applied
	 * to trash (the tank deliberately leaves melee DDs their own adds, so easing there would just stutter their
	 * DPS forever), and re-armed on a floor so a boss that stays glued to a member doesn't hold it hostage.
	 * @return {@code true} while holding fire - the caller skips attacking/casting this tick
	 */
	private boolean easeAggro(Member state, Monster focus)
	{
		final long now = System.currentTimeMillis();
		if (now < state.easeUntil)
		{
			return true; // still easing off
		}
		// Only the main BOSS is eased back to the tank. A minion that turned on this member is fought, not
		// dodged - standing still sheds no hate (Ruell: an archer eased off a Wind add and idled while it kept
		// swinging at it); the tank's loose-mob taunt still rescues squishies.
		if (!focus.isRaid() || focus.isRaidMinion() || focus.isDead() || (focus.getMostHated() != state.npc))
		{
			return false;
		}
		final Member tank = findTankState(state);
		final Player humanTank = ((tank == null) || tank.npc.isDead()) ? humanRaidTank(state) : null;
		if (((tank == null) || tank.npc.isDead()) && ((humanTank == null) || (FakePlayersConfig.FAKE_PLAYER_RAID_HUMAN_TANK_GRACE <= 0)))
		{
			return false; // no tank to hand it back to - keep fighting
		}
		// Easing off a human tank uses the leader's grace setting, so the player decides how long it takes to taunt back.
		final long easeMs = (humanTank != null) ? (FakePlayersConfig.FAKE_PLAYER_RAID_HUMAN_TANK_GRACE * 1000L) : AGGRO_EASE_MS;
		if ((now - state.lastEaseAt) < (easeMs + (AGGRO_EASE_REARM_MS - AGGRO_EASE_MS)))
		{
			return false; // just eased and the tank still hasn't taken it back - fighting beats standing there
		}
		state.easeUntil = now + easeMs;
		state.lastEaseAt = now;
		if (DEBUG)
		{
			dbg("EASE " + state.role + " '" + state.npc.getName() + "' ripped '" + focus.getName() + "' off the tank - holding fire");
		}
		final Player npc = state.npc;
		npc.abortAttack();
		npc.setTarget(null); // a mage's AutoUse stops nuking when it has no target
		npc.getAI().setIntention(Intention.IDLE);
		bark(state, "You just pulled the raid boss's aggro off your tank, so you're easing off for a few seconds to hand it back. Say it in one very short line.", "easing off, take it back");
		return true;
	}

	/** See {@link PhantomPartyMovement#positionRear}. */
	boolean positionRear(Member state, Monster target)
	{
		return phantomPartyMovement().positionRear(state, target);
	}

	/**
	 * NUKER crowd control: a loose add beating on a squishy party member (healer/caster/the leader) gets slept or
	 * rooted before the nuker resumes its normal DPS - CC is the nuker's party job. Never the kill target, never
	 * a raid (immune), never an add already controlled, and throttled so it doesn't chain-CC instead of nuking.
	 * The cast retargets the nuker briefly; the next tick's assist pass re-targets the focus.
	 * @return {@code true} if a CC cast fired - the caller skips positioning/nuking this tick
	 */
	private boolean maybeCrowdControl(Member state, Monster focus)
	{
		final Player npc = state.npc;
		final long now = System.currentTimeMillis();
		if ((now - state.lastCcAt) < CC_COOLDOWN_MS)
		{
			return false;
		}
		if (!state.ccLookedUp)
		{
			state.ccLookedUp = true;
			state.cc = npc.getKnownSkill(SLEEP_ID);
			if (state.cc == null)
			{
				state.cc = npc.getKnownSkill(DRYAD_ROOT_ID);
			}
		}
		if ((state.cc == null) || sleepOff(state) || !castable(npc, state.cc))
		{
			return false; // no sleep or root known, or the leader said "no sleep" (FPC-872)
		}
		for (Monster add : World.getInstance().getVisibleObjectsInRange(npc, Monster.class, CC_SCAN_RANGE))
		{
			if ((add == focus) || add.isDead() || add.isRaid() || add.isSleeping() || add.isRooted())
			{
				continue; // never the kill target or a raid; skip already-controlled adds
			}
			final Creature hated = add.getMostHated();
			if ((hated == null) || !needsRescueFrom(state, hated))
			{
				continue; // not loose on a squishy - the tank or its own DD handles it
			}
			if (npc.calculateDistance2D(add) > state.cc.getCastRange())
			{
				continue;
			}
			state.lastCcAt = now;
			if (DEBUG)
			{
				dbg("CC NUKER '" + npc.getName() + "' casts " + state.cc.getName() + " on loose add '" + add.getName() + "' (was on " + describe(hated) + ")");
			}
			standIfSitting(npc);
			npc.setTarget(add);
			castManaged(state, state.cc);
			return true;
		}
		return false;
	}

	// ===== Ranged self-preservation: peel, kite, escalate =====

	/**
	 * The live monster currently chewing on this member, or {@code null}. Only counts a mob that has actually
	 * settled its hate on us - a mob merely standing nearby, or one the tank is holding, is not our problem.
	 */
	Monster attackerOnMe(Member state, Monster focus)
	{
		return attackerOnMe(state, focus, true);
	}

	/** The party's current kill target - the leader's live monster target - so a support won't CC the mob being killed. */
	Monster leaderFocus(Member state)
	{
		final Player owner = state.owner;
		if (owner == null)
		{
			return null;
		}
		final WorldObject t = owner.getTarget();
		return ((t instanceof Monster) && !((Monster) t).isDead()) ? (Monster) t : null;
	}

	/**
	 * As {@link #attackerOnMe(Member, Monster)}, but {@code deferToTank} can be turned off. Deferring is right
	 * while the party is killing something (the tank taunts the add, everyone else keeps focus-firing), and wrong
	 * when there is no kill target at all - then everybody piling onto the loose mob is exactly what should happen.
	 */
	Monster attackerOnMe(Member state, Monster focus, boolean deferToTank)
	{
		final Player npc = state.npc;
		final Member tank = deferToTank ? findTankState(state) : null;
		for (Monster mob : World.getInstance().getVisibleObjectsInRange(npc, Monster.class, DANGER_RANGE))
		{
			if (mob.isDead() || (mob.getMostHated() != npc))
			{
				continue;
			}
			// A RAID on us is not a peel problem: it can't be slept/rooted, it outruns any kite, and turning on it
			// is the opposite of what we want. easeAggro already handles it - hold fire so the tank can taunt back.
			if (mob.isRaid())
			{
				continue;
			}
			// The mob we are already killing is not a problem to solve - we are handling it by shooting it. This
			// also stops a nuker sleeping its own kill target, which would throw away the party's damage.
			if (mob == focus)
			{
				continue;
			}
			// A live tank close enough to taunt it will pull it off us (maintainThreat scans THREAT_SCAN_RANGE for
			// exactly this) - give it the moment rather than both of us reacting.
			if ((tank != null) && (tank.npc.calculateDistance2D(mob) <= THREAT_SCAN_RANGE))
			{
				continue;
			}
			return mob;
		}
		return null;
	}

	/** Self-defense is local to the recruit, including the outer free-hunt leash; party defense stays near the leader. */
	private Monster freeHuntDefenseTarget(Member state)
	{
		final Monster onMe = attackerOnMe(state, null, false);
		return (onMe != null) ? onMe : partyAttacker(state, null);
	}

	/** @return {@code true} if this mob's current victim is the member itself or anyone in its party (or a party summon). */
	private boolean isHatingParty(Member state, Monster mob)
	{
		if (mob.isAlikeDead() || !mob.isSpawned() || (mob.getInstanceId() != state.npc.getInstanceId()))
		{
			return false;
		}
		// Physical attacks use native hate/AI targets; the selected target may be null or a self-buff.
		Creature target = mob.getMostHated();
		if ((target == null) && mob.hasAI() && (mob.getAI().getIntention() == Intention.ATTACK))
		{
			target = mob.getAI().getAttackTarget();
		}
		if ((target == null) || target.isAlikeDead() || !target.isSpawned() || (target.getInstanceId() != mob.getInstanceId()) || !mob.isInSurroundingRegion(target))
		{
			return false;
		}
		if (target.isSummon())
		{
			target = target.asSummon().getOwner();
		}
		return (target != null) && ((target == state.npc) || isPartyCreature(state.owner, target));
	}

	/**
	 * The nearest live mob that has latched onto the leader or any party member (summons count as their owner), or
	 * {@code null}. Raids are left to the raid logic, forbidden/peace-zone targets are never picked, and
	 * {@code exclude} (the mob already being fought) is skipped. Scanned around the leader, so a mob beating on the
	 * human is found even when this member is a screen away.
	 */
	private Monster partyAttacker(Member state, Monster exclude)
	{
		final Player npc = state.npc;
		final Player owner = state.owner;
		if ((owner == null) || (npc.getInstanceId() != owner.getInstanceId()) || npc.isInsideZone(ZoneId.PEACE))
		{
			return null;
		}
		final GeoEngine geo = GeoEngine.getInstance();
		Monster best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Monster mob : World.getInstance().getVisibleObjectsInRange(owner, Monster.class, PARTY_DEFENSE_RANGE))
		{
			if (mob.isDead() || (mob == exclude) || mob.isRaid() || PhantomManager.isPhantomForbiddenTarget(mob) || mob.isInsideZone(ZoneId.PEACE) || !isHatingParty(state, mob))
			{
				continue;
			}
			final double distance = npc.calculateDistance2D(mob);
			if ((distance <= ASSIST_MAX_RANGE) && (distance < bestDistance))
			{
				// Apply the normal free-hunt reachability rules before ranking a defense target.
				if ((Math.abs(npc.getZ() - mob.getZ()) >= 800) || !geo.canSeeTarget(npc, mob) || !geo.canMoveToTarget(npc.getX(), npc.getY(), npc.getZ(), mob.getX(), mob.getY(), mob.getZ(), npc.getInstanceId()))
				{
					continue;
				}
				best = mob;
				bestDistance = distance;
			}
		}
		return best;
	}

	/** {@code true} for the sleep and root skills the "no sleep" switch turns off (FPC-872). Archer stuns and slows are not among them. */
	static boolean isSleepOrRoot(Skill skill)
	{
		if (skill == null)
		{
			return false;
		}
		final int id = skill.getId();
		for (int control : SUPPORT_CONTROL_PRIORITY)
		{
			if (control == id)
			{
				return true;
			}
		}
		return false;
	}

	/** {@code true} when the member's leader said "no sleep" (FPC-872): it must not sleep or root mobs on its own. */
	boolean sleepOff(Member state)
	{
		return (state.owner != null) && _sleepOff.contains(state.owner.getObjectId());
	}

	/** The control skill a member may use right now: {@code control}, or null when it is a sleep or root the leader switched off (FPC-872). */
	Skill allowedControl(Member state, Skill control)
	{
		return (isSleepOrRoot(control) && sleepOff(state)) ? null : control;
	}

	/** The best control skill this member can peel with, resolved once (archers stun/slow, casters sleep/root). */
	Skill peelControl(Member state)
	{
		if (!state.peelControlLookedUp)
		{
			state.peelControlLookedUp = true;
			final Player npc = state.npc;
			final int[] candidates = (state.role == PartyRole.ARCHER) //
				? new int[]
				{
					STUNNING_SHOT_ID,
					HAMSTRING_SHOT_ID
				} //
				: new int[]
				{
					SLEEP_ID,
					DRYAD_ROOT_ID
				};
			for (int id : candidates)
			{
				final Skill known = npc.getKnownSkill(id);
				if (known != null)
				{
					state.peelControl = known;
					break;
				}
			}
		}
		return state.peelControl;
	}

	/**
	 * {@code true} if this member is one of the squishy ranged roles that should look after itself. Melee are built
	 * to eat hits, and peeling them off a kill target is bad play, so they are deliberately excluded.
	 */
	static boolean peels(Member state)
	{
		return (state.role == PartyRole.ARCHER) || (state.role == PartyRole.NUKER);
	}

	/**
	 * {@code true} when kiting is no longer the right answer and the member should just kill what is on it: it is
	 * losing the exchange (own HP under {@link #PEEL_SELF_HP_PERCENT}), or the attacker is nearly dead anyway
	 * ({@link #PEEL_EXECUTE_PERCENT}) so finishing it is quicker than fleeing it. Survival outranks focus fire.
	 */
	boolean shouldEscalatePeel(Member state, Monster attacker)
	{
		final boolean escalate = (state.npc.getCurrentHpPercent() < PEEL_SELF_HP_PERCENT) || (attacker.getCurrentHpPercent() <= PEEL_EXECUTE_PERCENT);
		if (escalate && DEBUG)
		{
			dbg("PEEL " + roleLabel(state.npc) + " '" + state.npc.getName() + "' turns on '" + attacker.getName() + "' (self " + state.npc.getCurrentHpPercent() + "% HP, it " + attacker.getCurrentHpPercent() + "%)");
		}
		return escalate;
	}

	/**
	 * Breaks contact with the mob on us WITHOUT giving up the party's kill target - a real ranged player controls
	 * and steps away rather than dropping focus fire every time something touches them. Control first (stun/slow
	 * for an archer, sleep/root for a caster, on a cooldown so it is a disengage and not a stun-lock), otherwise a
	 * step back out of its reach.
	 * @return {@code true} if it acted this tick - the caller must NOT then engage the assist target, because
	 *         re-issuing an ATTACK intention would cancel the disengage move it just ordered
	 */
	private boolean peelDefend(Member state, Monster attacker)
	{
		final Player npc = state.npc;
		final long now = System.currentTimeMillis();
		final Skill control = allowedControl(state, peelControl(state));
		if ((control != null) && ((now - state.lastPeelControlAt) >= PEEL_CONTROL_COOLDOWN_MS) && castable(npc, control) //
			&& !attacker.isSleeping() && !attacker.isRooted() && (npc.calculateDistance2D(attacker) <= control.getCastRange()))
		{
			if (!readyToCast(npc))
			{
				return true; // standing up first; retry next tick
			}
			state.lastPeelControlAt = now;
			if (DEBUG)
			{
				dbg("PEEL " + roleLabel(npc) + " '" + npc.getName() + "' casts " + control.getName() + " on '" + attacker.getName() + "' to break contact");
			}
			npc.setTarget(attacker);
			castManaged(state, control);
			return true;
		}
		return kiteAwayFrom(state, attacker);
	}

	/** See {@link PhantomPartyMovement#kiteAwayFrom}. */
	boolean kiteAwayFrom(Member state, Monster threat)
	{
		return phantomPartyMovement().kiteAwayFrom(state, threat);
	}

	/** See {@link PhantomPartyMovement#fallBackToProtector}. */
	boolean fallBackToProtector(Member state, Monster threat)
	{
		return phantomPartyMovement().fallBackToProtector(state, threat);
	}

	// ===== Class playstyle (data-driven per-class combat, PhantomPlaystyles.xml) =====

	/** See {@link PhantomPartySupport#mpReserve}. */
	static int mpReserve(PartyRole role)
	{
		return PhantomPartySupport.mpReserve(role);
	}

	/** See {@link PhantomPartySupport#healerReady}. */
	boolean healerReady(Member state)
	{
		return phantomPartySupport().healerReady(state);
	}

	/**
	 * One playstyle decision for this member against {@code focus}: asks the engine for the first listed skill
	 * whose moment has come and hand-casts it with the usual guards. A member whose class has no playstyle (or
	 * whose moment hasn't come) returns {@code false} and fights on with plain attacks.
	 * @return {@code true} if a cast launched - the caller skips the attack re-issue this tick; {@code false} when nothing
	 *         fitted or the server refused the cast
	 */
	boolean tryPlaystyle(Member state, Creature focus)
	{
		final Player npc = state.npc;
		if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER)
		{
			PhantomPlaystyleEngine.syncParkingIfReloaded(npc, state.play, state.role.name());
			final PhantomPlaystyleEngine.CastAction selected = PhantomPlaystyleEngine.choose(npc, focus, state.play, healerReady(state), underAttack(npc), mpReserve(state.role), state.role.name());
			final PhantomCombatController.Outcome outcome = PhantomCombatActions.execute(npc, focus, state.play, selected, false);
			if (DEBUG)
			{
				dbg("COMBAT '" + npc.getName() + "' " + state.play.combat.summary() + ((selected == null) ? "" : (" skill=" + selected.skill.getId() + " " + selected.skill.getName())));
			}
			if ((outcome == PhantomCombatController.Outcome.STARTED) && (selected != null) && selected.skill.isToggle() && !npc.isCastingNow() && !npc.isCastingSimultaneouslyNow())
			{
				npc.setTarget(focus); // the self toggle left the target on the member
				return false; // FPC-870: switching a stance on is instant and takes no swing, so the caller still attacks this tick
			}
			return (outcome == PhantomCombatController.Outcome.STARTED) || (outcome == PhantomCombatController.Outcome.BUSY) || (outcome == PhantomCombatController.Outcome.APPROACHING);
		}
		// A sitting member is resting on purpose - never stand it up just to skill (the engage paths already
		// stood up members that are actually fighting), and a mid-cast member finishes what it started.
		if (npc.isCastingNow() || npc.isSitting())
		{
			return false;
		}
		// A //phantom playstyle reload may have added or removed this member's playstyle since it was recruited;
		// reconcile AutoUse ownership before deciding, so legacy auto-skills don't compete (nor leave it bare).
		PhantomPlaystyleEngine.syncParkingIfReloaded(npc, state.play, state.role.name());
		PhantomPlaystyleEngine.CastAction action = PhantomPlaystyleEngine.pick(npc, focus, state.play, healerReady(state), underAttack(npc), mpReserve(state.role), state.role.name());
		if (action == null)
		{
			// Nothing listed fits: try the member's own unlisted attack skills before settling for a swing.
			action = PhantomPlaystyleEngine.pickFallback(npc, focus, state.play, mpReserve(state.role));
		}
		if (action == null)
		{
			return false;
		}
		if (DEBUG)
		{
			dbg("PLAYSTYLE '" + npc.getName() + "' (" + npc.getPlayerClass() + ") casts " + action.skill.getName() + (action.target == npc ? " on self" : " on '" + focus.getName() + "'") + " at " + npc.getCurrentHpPercent() + "% HP / " + npc.getCurrentMpPercent() + "% MP");
		}
		npc.setTarget(action.target);
		castManaged(state, action.skill);
		// Commit a once-per-target opener to the ledger ONLY now that the cast has actually launched. A doCast the
		// core rejected (out of range, interrupted, target gone) leaves the ledger clean, so the opener retries next
		// tick instead of being silently burned for the life of this target. A zero-time skill finishes inside doCast
		// and clears the casting flag before it returns; its reuse timer (the engine only picks skills that were ready)
		// still shows that it went off.
		if (npc.isCastingNow() || npc.isCastingSimultaneouslyNow() || npc.isSkillDisabled(action.skill) || (action.skill.isToggle() && npc.isAffectedBySkill(action.skill.getId())))
		{
			PhantomPlaystyleEngine.confirmCast(state.play, action);
			if (action.skill.isToggle() && !npc.isCastingNow() && !npc.isCastingSimultaneouslyNow())
			{
				npc.setTarget(focus); // a self toggle left the target on the member
				return false; // FPC-870: a stance switched on takes no swing, so the caller still attacks this tick
			}
			return true;
		}
		// Refused: rest the skill briefly instead of retrying every tick, put the target back on the mob (a refused
		// self-cast left it on the member itself) and report no cast, so the caller swings this tick instead of idling.
		PhantomPlaystyleEngine.markRejected(state.play, action);
		npc.setTarget(focus);
		return false;
	}

	/** See {@link PhantomPartySupport#castManaged}. */
	static boolean castManaged(Member state, Skill skill)
	{
		return PhantomPartySupport.castManaged(state, skill);
	}

	/** Living mobs near the tank whose most-hated is a squishy party member (aggro slipped onto a healer/caster/leader). */
	List<Monster> findLooseMobs(Member state)
	{
		final Player npc = state.npc;
		final List<Monster> loose = new ArrayList<>();
		for (Monster mob : World.getInstance().getVisibleObjectsInRange(npc, Monster.class, THREAT_SCAN_RANGE))
		{
			if (mob.isDead())
			{
				continue;
			}
			final Creature hated = mob.getMostHated();
			if ((hated != null) && (hated != npc) && needsRescueFrom(state, hated))
			{
				loose.add(mob);
			}
		}
		return loose;
	}

	/**
	 * {@code true} if a mob hating {@code who} should be taunted off it. The leader and the squishy bots (healers,
	 * buffers, nukers) need rescuing; a melee bruiser (WARRIOR/DAGGER) holds its own add - taunting it away would just
	 * steal the add the DD is killing and make the tank thrash between targets instead of holding the boss.
	 */
	private boolean needsRescueFrom(Member state, Creature who)
	{
		if (!isPartyMember(state, who))
		{
			return false;
		}
		final Member m = _members.get(((Player) who).getObjectId());
		if (m == null)
		{
			return true; // the real human leader - always protect the player
		}
		return (m.role != PartyRole.WARRIOR) && (m.role != PartyRole.DAGGER) && (m.role != PartyRole.MONK) && (m.role != PartyRole.TANK);
	}

	/** See {@link PhantomPartyMembership#isPartyMember}. */
	boolean isPartyMember(Member state, Creature who)
	{
		return phantomPartyMembership().isPartyMember(state, who);
	}

	/**
	 * Phase 2b party defense: peel a member onto a hostile that is attacking the owner or a party-mate (or the member
	 * itself). Gated on party defense being enabled and the member being out of a peace zone. A member currently on a
	 * raid boss defends only itself, never peeling to others, so a ganker cannot bait a raid party off its boss.
	 */
	private void maybeDefendParty(Member state, long now)
	{
		if (!PhantomPvpManager.partyDefenseEnabled())
		{
			return;
		}
		final Player npc = state.npc;
		if ((npc == null) || npc.isDead() || npc.isInsideZone(ZoneId.PEACE) || (state.owner == null))
		{
			return;
		}
		PhantomManager.getInstance().watchOwnerForPvp(state.owner); // ensure the owner is watched while defense is live
		if (state.isSupport())
		{
			// A healer or buffer defends the party by healing and buffing it (FPC-613): peeled onto the attacker it ran the PvP fighter
			// logic, cast its few attack spells or fled by level, and nobody healed the player under attack.
			return;
		}
		// Cheap first pass (map lookups + a few distance checks, no world scan): is anyone we protect being attacked?
		Player attacker = defendTarget(state, now, false);
		if (attacker == null)
		{
			return;
		}
		// A threat exists. Only now pay for the raid scan: if this member is on a raid boss it defends only itself,
		// never peeling to others, so a ganker cannot bait a raid party off its boss.
		if (engagedRaid(state) != null)
		{
			attacker = defendTarget(state, now, true);
			if (attacker == null)
			{
				return;
			}
		}
		PhantomManager.getInstance().startPvpDefense(npc, attacker);
	}

	/**
	 * @param state the defending member
	 * @param now the current time
	 * @param selfOnly when {@code true}, only the member itself is protected (used mid raid boss)
	 * @return the nearest hostile {@link Player} attacking a protected ally within {@code PhantomPvpDefendRadius}, that
	 *         the member may legally strike and that is not on the member's own side, or {@code null}
	 */
	private Player defendTarget(Member state, long now, boolean selfOnly)
	{
		final Player npc = state.npc;
		final List<Player> protectedList = new ArrayList<>();
		protectedList.add(npc); // self-defense always applies
		if (!selfOnly)
		{
			protectedList.add(state.owner);
			if (homeParty(state) != null)
			{
				for (Player member : homeParty(state).getMembers())
				{
					if ((member != npc) && (member != state.owner))
					{
						protectedList.add(member);
					}
				}
			}
			// Clan/alliance defense (Phase 2b-ii): also protect clanmates and allymates, not only the party. Iterate the
			// small set of players actually hit recently (no world scan, so the cheap-first-pass note above still holds);
			// a clanmate victim must be one the system observes (a phantom, or a watched owner) to appear here.
			if (PhantomPvpManager.clanDefenseEnabled())
			{
				final PhantomManager pm = PhantomManager.getInstance();
				for (int victimOid : pm.recentlyAttackedVictimOids())
				{
					final WorldObject victim = World.getInstance().findObject(victimOid);
					if (!(victim instanceof Player))
					{
						continue;
					}
					final Player mate = (Player) victim;
					if ((mate != npc) && !mate.isDead() && PhantomManager.sameClanOrAlly(npc, mate) && pm.withinDefendRange(npc, mate, now) && !protectedList.contains(mate))
					{
						protectedList.add(mate);
					}
				}
			}
		}
		Player best = null;
		double bestDistance = Double.MAX_VALUE;
		final PhantomManager manager = PhantomManager.getInstance();
		for (Player prot : protectedList)
		{
			if ((prot == null) || prot.isDead() || !manager.withinDefendRange(npc, prot, now))
			{
				continue;
			}
			final int attackerOid = manager.recentPvpAttackerOid(prot, now);
			if (attackerOid == 0)
			{
				continue;
			}
			final WorldObject object = World.getInstance().findObject(attackerOid);
			if (!(object instanceof Player))
			{
				continue;
			}
			final Player attacker = (Player) object;
			if ((attacker == npc) || attacker.isDead() || attacker.isInsideZone(ZoneId.PEACE))
			{
				continue;
			}
			if (isPartyMember(state, attacker) || (attacker == state.owner))
			{
				continue; // never turn on our own side
			}
			if (!manager.validPvpOpponent(npc, attacker))
			{
				continue; // phantom-versus-phantom gate: do not defend against a phantom when that is disabled
			}
			if (!attacker.isAutoAttackable(npc))
			{
				continue; // also excludes same clan/ally; the attacker must be legal to strike
			}
			final double distance = npc.calculateDistance2D(attacker);
			if (distance < bestDistance)
			{
				bestDistance = distance;
				best = attacker;
			}
		}
		return best;
	}

	/** The nearest of a list of mobs to a point of origin. */
	static Monster nearest(Player origin, List<Monster> mobs)
	{
		Monster best = null;
		double bestDist = Double.MAX_VALUE;
		for (Monster mob : mobs)
		{
			final double dist = origin.calculateDistance2D(mob);
			if (dist < bestDist)
			{
				bestDist = dist;
				best = mob;
			}
		}
		return best;
	}

	// ===== Support roles: heal the hurt, raise the dead, keep the party buffed =====

	/** See {@link PhantomPartySupport#supportTick}. */
	void supportTick(Member state, long now)
	{
		phantomPartySupport().supportTick(state, now);
	}

	/**
	 * FPC-773: a party bot with a ready healer, in a fight that needs it, lets its HP fall into its Frenzy, Guts or Zealot gate: its auto
	 * potion is off until the skill is up or the wait ends, and the party's healers leave it ({@link #lowHpWaiting}).
	 */
	private void lowHpSkillHold(Member state)
	{
		final Player npc = state.npc;
		final boolean waiting = state.partied && !npc.isDead() && (npc.getTarget() instanceof Monster focus) && healerReady(state) && (PhantomPlaystyleEngine.lowHpSkillToWaitFor(npc, focus, state.play, state.role.name()) != null);
		if (waiting)
		{
			if (!state.lowHpWait)
			{
				state.lowHpWait = true;
				state.potionPercentBefore = npc.getAutoPlaySettings().getAutoPotionPercent();
				dbg("LOW HP SKILL '" + npc.getName() + "' lets its HP fall for its limit skill at " + Math.round(npc.getCurrentHpPercent()) + "%");
			}
			npc.getAutoPlaySettings().setAutoPotionPercent(0); // every tick: a potion switch elsewhere must not put it back mid-wait
		}
		else if (state.lowHpWait)
		{
			state.lowHpWait = false;
			npc.getAutoPlaySettings().setAutoPotionPercent(state.potionPercentBefore);
		}
	}

	/**
	 * FPC-773: whether this party bot is letting its HP fall into a limit skill's gate, so healers leave it.
	 * @param member the party member
	 * @return whether it is waiting
	 */
	public boolean lowHpWaiting(Player member)
	{
		final Member state = (member == null) ? null : _members.get(member.getObjectId());
		return (state != null) && state.lowHpWait && !member.isDead();
	}

	/** See {@link PhantomPartySupport#healCovered}. */
	public boolean healCovered(Creature target)
	{
		return phantomPartySupport().healCovered(target);
	}

	/**
	 * The party role of a member as the support rules see it: a recruit's own role, otherwise the role of its class.
	 * @param player a party member
	 * @return its role
	 */
	public PartyRole roleOf(Player player)
	{
		final Member m = _members.get(player.getObjectId());
		return (m != null) ? m.role : PhantomManager.roleForClass(player.getPlayerClass());
	}

	/** See {@link PhantomPartySupport#recharge}. */
	Skill recharge(Member state)
	{
		return phantomPartySupport().recharge(state);
	}

	/** See {@link PhantomPartySupport#rechargePriority}. */
	static int rechargePriority(PartyRole role, int mp)
	{
		return PhantomPartySupport.rechargePriority(role, mp);
	}

	/** The recruited TANK in this healer's party (the one that should be kept topped under a raid), or {@code null}. */
	Player findTank(Member state)
	{
		final Member tank = findTankState(state);
		if (tank != null)
		{
			return tank.npc;
		}
		// FPC-826: the leader of a live raid party is a living bot the party AI does not drive, so the lookup above never found it: a tank class
		// leading the raid is the party's tank for its healers (anchor, tank-first heal priority).
		final Player owner = state.owner;
		return ((owner != null) && !owner.isDead() && (PhantomManager.roleForClass(owner.getPlayerClass()) == PartyRole.TANK) && PhantomManager.getInstance().isLivingRaidLeader(owner)) ? owner : null;
	}

	/**
	 * FPC-831: how many members of this live raid leader's party can heal it now: alive, driven by the party AI, knowing a heal it can cast on
	 * another (a heal effect with a cast range) with the MP for it, and, when a range is given, within that range of the leader with a line of sight.
	 * A buffer with no heal does not count, and neither does a dead or lost healer (the FPC-825 check counted both).
	 * @param range the most distance to the leader, 0 for anywhere
	 */
	public int livingRaidHealers(Player leader, int range)
	{
		if (leader == null)
		{
			return 0;
		}
		// FPC-851: only a support (healer, buffer) counts. A Dark Wizard or Wizard keeps the Heal and Battle Heal it learned as a base mystic, so two
		// nukers counted as healers ("3 healers in reach" with one Cleric healing at Ragraman 2026-12-22), though a nuker never heals in a fight.
		final PartyRole leaderRole = PhantomManager.roleForClass(leader.getPlayerClass());
		int count = (!leader.isDead() && (leaderRole != null) && leaderRole.isSupport() && knowsHeal(leader)) ? 1 : 0; // a healer leading counts for itself
		for (Member state : _members.values())
		{
			final Player npc = state.npc;
			if (!state.livingParty || (state.owner != leader) || npc.isDead() || !state.isSupport())
			{
				continue;
			}
			if ((range > 0) && ((npc.calculateDistance2D(leader) > range) || !org.l2jmobius.gameserver.geoengine.GeoEngine.getInstance().canSeeTarget(npc, leader)))
			{
				continue;
			}
			if (knowsHeal(npc))
			{
				count++;
			}
		}
		return count;
	}

	/** @return whether the character knows a heal it can cast on another (a heal effect with a cast range) and has the MP for it */
	private static boolean knowsHeal(Player npc)
	{
		for (org.l2jmobius.gameserver.model.skill.Skill skill : npc.getAllSkills())
		{
			if (!skill.isPassive() && (skill.getCastRange() > 0) && skill.hasEffectType(org.l2jmobius.gameserver.model.effects.EffectType.HEAL) && (npc.getCurrentMp() >= skill.getMpConsume()))
			{
				return true;
			}
		}
		return false;
	}

	Member findTankState(Member state)
	{
		// FPC-830: a tank class leading a live raid is the raid's one main tank: a tank among the members it drives is then an ordinary fighter (no
		// pull order, no boss taunts) instead of a second main tank the healers would follow. It takes over only if the leader dies.
		final Player owner = state.owner;
		if ((owner != null) && !owner.isDead() && (PhantomManager.roleForClass(owner.getPlayerClass()) == PartyRole.TANK) && PhantomManager.getInstance().isLivingRaidLeader(owner))
		{
			return null;
		}
		// One main tank for the owner's whole command channel (FPC-475): its own party's tank first, then the allied
		// parties' in their order; the next one in line takes over when it dies.
		Member best = null;
		for (Member m : _members.values())
		{
			if ((m.role == PartyRole.TANK) && (m.owner == state.owner) && !m.npc.isDead() && ((best == null) || (PhantomAlliedRules.compareTanks(tankRank(m), m.npc.getObjectId(), tankRank(best), best.npc.getObjectId()) < 0)))
			{
				best = m;
			}
		}
		return best;
	}

	/** @return a tank's place in the main tank line: 0 in the owner's own party, else its allied party's number */
	private static int tankRank(Member m)
	{
		return (m.allied == null) ? 0 : m.allied.number;
	}

	/**
	 * @return whether this member tanks: a tank that is its owner's main tank. With allied parties the channel has
	 *         several tanks; only the main one pulls and holds the boss, the others fight as melee until it falls.
	 */
	/**
	 * Hot raid parties (HotRaids): the leader of a party of living bots takes no orders in chat, so the raid runtime gives its "engage" here. The
	 * party's raid release is cleared (tank first) and its acting tank is ordered to pull the leader's target, as a player's "engage" does.
	 * @param leader the living leader (the party's owner)
	 * @return whether a member tank was ordered to pull
	 */
	public boolean livingRaidPull(Player leader)
	{
		if (leader == null)
		{
			return false;
		}
		clearRaidRelease(leader);
		boolean tank = false;
		for (Member state : _members.values())
		{
			if (!state.livingParty || (state.owner != leader) || state.npc.isDead())
			{
				continue;
			}
			state.rescueHold.clear();
			state.holding = false;
			if (actsAsTank(state))
			{
				state.pullOrdered = true;
				state.pullSince = System.currentTimeMillis();
				tank = true;
			}
		}
		return tank;
	}

	/**
	 * A live raid's pull to a quiet spot (FPC-803): while the leader drags the boss there, the members of its living party hold where they stand (they
	 * only fight what hits them); released, they follow and fight with the leader again.
	 * @param leader the living leader (the party's owner)
	 * @param hold whether they hold
	 */
	public void livingRaidHold(Player leader, boolean hold)
	{
		if (leader == null)
		{
			return;
		}
		for (Member state : _members.values())
		{
			if (!state.livingParty || (state.owner != leader) || state.npc.isDead())
			{
				continue;
			}
			// FPC-825: healers and buffers walk out with the leader on the drag (they heal only within SUPPORT_RANGE and only move up when following,
			// so held they left the leader unhealed 1400 to 2300 away); they never attack. The damage dealers wait at the quiet spot.
			final boolean escort = hold && state.isSupport();
			state.holding = hold && !escort;
			state.following = !hold || escort;
			if (escort)
			{
				continue;
			}
			if (hold && (state.npc.isAttackingNow() || state.npc.isMoving()))
			{
				state.npc.abortAttack();
				state.npc.getAI().setIntention(Intention.IDLE);
			}
		}
	}

	/**
	 * Before a live raid's pull (HotRaids): every support member (healer, buffer) of the living party led by {@code leader} is given the "rebuff" order,
	 * so each one casts its full kit on the whole party (supports first, then the leader, then the rest), as a player's "rebuff" does.
	 * @return how many members were ordered
	 */
	public int livingRaidRebuff(Player leader)
	{
		int ordered = 0;
		if (leader == null)
		{
			return 0;
		}
		for (Member state : _members.values())
		{
			// Only a support member (healer, buffer) works a rebuff order: a fighter's tick never serves it, so its order stayed open and the pull
			// waited the whole preparation time with "buffs not all cast" (FPC-793, Tiger Hornet 2026-12-22).
			if (!state.livingParty || (state.owner != leader) || state.npc.isDead() || !state.isSupport())
			{
				continue;
			}
			startRebuff(state, partyTargets(state));
			ordered++;
		}
		return ordered;
	}

	/**
	 * Before a live raid's pull (HotRaids, FPC-838): every member of the living party led by {@code leader} that is under the ready line sits down
	 * and rests until the pull, as a player party rests together before a boss. Members only sat when under 30% (or with the leader sitting), so a
	 * buffer at 50% MP after its rebuff stood regenerating and the raid timed out. With {@code on} false every rest order of the party ends and the
	 * members stand.
	 * @return how many members are sitting on the order
	 */
	public int livingRaidTopUp(Player leader, double hp, double mp, boolean on)
	{
		int sitting = 0;
		if (leader == null)
		{
			return 0;
		}
		for (Member state : _members.values())
		{
			if (!state.livingParty || (state.owner != leader) || state.npc.isDead())
			{
				continue;
			}
			final Player npc = state.npc;
			if (!on)
			{
				if (state.sitOrdered)
				{
					state.sitOrdered = false;
					state.restToFull = false;
					standIfSitting(npc);
				}
				continue;
			}
			if (!state.sitOrdered && !state.rebuffing && !underAttack(npc) && ((npc.getCurrentHpPercent() < hp) || ((npc.getMaxMp() > 0) && (npc.getCurrentMpPercent() < mp))))
			{
				state.sitOrdered = true; // restForMp sits it on its next tick and keeps it down until the order ends or something hits it
			}
			if (state.sitOrdered && npc.isSitting())
			{
				sitting++;
			}
		}
		return sitting;
	}

	/** @return whether a member of the living party led by {@code leader} is still casting a "rebuff" order */
	public boolean livingRaidBuffing(Player leader)
	{
		for (Member state : _members.values())
		{
			if (state.livingParty && (state.owner == leader) && !state.npc.isDead() && state.isSupport() && state.rebuffing)
			{
				return true;
			}
		}
		return false;
	}

	boolean actsAsTank(Member state)
	{
		return (state.role == PartyRole.TANK) && (findTankState(state) == state);
	}

	/** See {@link PhantomPartyRaidCoordinator#humanRaidTank}. */
	Player humanRaidTank(Member state)
	{
		return phantomPartyRaidCoordinator().humanRaidTank(state);
	}

	/** See {@link PhantomPartyRaidCoordinator#raidEngaged}. */
	boolean raidEngaged(Member state)
	{
		return phantomPartyRaidCoordinator().raidEngaged(state);
	}

	// ===== Raid tactics: kill order, AoE step-out, debuff cleanse =====

	/** A damage role (not the tank, not a support) - the roles that focus-fire and apply the raid kill order. */
	private static boolean isDps(PartyRole role)
	{
		return (role != PartyRole.TANK) && !role.isSupport();
	}

	/** A ranged damage role (archer or nuker) - the roles that can step out of a boss AoE without giving up their dps. */
	static boolean isRanged(PartyRole role)
	{
		return (role == PartyRole.ARCHER) || role.mage;
	}

	/** See {@link PhantomPartyRaidCoordinator#raidKillOrderTarget}. */
	Monster raidKillOrderTarget(Member state, Monster bossTarget)
	{
		return phantomPartyRaidCoordinator().raidKillOrderTarget(state, bossTarget);
	}

	/** See {@link PhantomPartyRaidCoordinator#raidFallbackTarget}. */
	Monster raidFallbackTarget(Member state)
	{
		return phantomPartyRaidCoordinator().raidFallbackTarget(state);
	}

	/** See {@link PhantomPartyRaidCoordinator#avoidAoe}. */
	boolean avoidAoe(Member state)
	{
		return phantomPartyRaidCoordinator().avoidAoe(state);
	}

	/** See {@link PhantomPartySupport#cleansableBy}. */
	static Set<AbnormalType> cleansableBy(int id)
	{
		return PhantomPartySupport.cleansableBy(id);
	}

	/** See {@link PhantomPartySupport#castableCleanses}. */
	static List<Skill> castableCleanses(Player npc)
	{
		return PhantomPartySupport.castableCleanses(npc);
	}

	/** See {@link PhantomPartySupport#carriesRemovable}. */
	static boolean carriesRemovable(Player who, Set<AbnormalType> removable)
	{
		return PhantomPartySupport.carriesRemovable(who, removable);
	}

	/** {@code true} if {@code who} is this party's recruited tank. */
	boolean isTankPlayer(Member state, Player who)
	{
		final Member tank = findTankState(state);
		return (tank != null) && (tank.npc == who);
	}

	/** See {@link PhantomPartySupport#maintainPartyBuffs}. */
	boolean maintainPartyBuffs(Member state)
	{
		return phantomPartySupport().maintainPartyBuffs(state);
	}

	/** See {@link PhantomPartySupport#partySummons}. */
	static List<Summon> partySummons(Player owner)
	{
		return PhantomPartySupport.partySummons(owner);
	}

	/** See {@link PhantomPartySupport#mostHurtSummon}. */
	static Summon mostHurtSummon(Player healer, Player owner, int threshold, int range)
	{
		return PhantomPartySupport.mostHurtSummon(healer, owner, threshold, range);
	}

	/** See {@link PhantomPartySupport#petCorpse}. */
	static Summon petCorpse(Player rezzer, Player owner, int range, long now)
	{
		return PhantomPartySupport.petCorpse(rezzer, owner, range, now);
	}

	/** See {@link PhantomPartyMembership#partyPlayers}. */
	static List<Player> partyPlayers(Player owner)
	{
		return PhantomPartyMembership.partyPlayers(owner);
	}

	/** True if this buff target is a TANK (recruited role or, for the human leader, its class role) - used to withhold Berserker Spirit. */
	static boolean isTankTarget(Creature target)
	{
		return target.isPlayer() && (PhantomManager.roleForClass(target.asPlayer().getPlayerClass()) == PartyRole.TANK);
	}

	/** See {@link PhantomPartySupport#startRebuff}. */
	void startRebuff(Member state, List<Creature> targets)
	{
		phantomPartySupport().startRebuff(state, targets);
	}

	/** See {@link PhantomPartySupport#partyTargets}. */
	List<Creature> partyTargets(Member state)
	{
		return phantomPartySupport().partyTargets(state);
	}

	/** See {@link PhantomPartyMembership#findPartyMemberByName}. */
	static Player findPartyMemberByName(Member state, String text)
	{
		return PhantomPartyMembership.findPartyMemberByName(state, text);
	}

	/** See {@link PhantomPartyMembership#inParty}. */
	static boolean inParty(Player owner, Player member)
	{
		return PhantomPartyMembership.inParty(owner, member);
	}

	/** See {@link PhantomPartyMovement#restForMp}. */
	boolean restForMp(Member state)
	{
		return phantomPartyMovement().restForMp(state);
	}

	// ===== Human touches: barks (proactive party chat), emotes, party mood =====

	// Canned downtime small talk, used only when the brain is offline.
	static final String[] SMALL_TALK =
	{
		"decent spot this",
		"xp is not bad here",
		"could do this all day",
		"going through shots fast today",
		"quiet out here",
		"we're doing alright"
	};

	/** A recruit matching the leader spawns near, not at, the leader's level - clamped to Interlude's 1..80. */
	static int spreadLevel(int level)
	{
		return Math.max(1, Math.min(80, level + Rnd.get(-RECRUIT_LEVEL_SPREAD, RECRUIT_LEVEL_SPREAD)));
	}

	/** See {@link PhantomPartyCommands#afterHumanDelay}. */
	void afterHumanDelay(Member state, Runnable action)
	{
		phantomPartyCommands().afterHumanDelay(state, action);
	}

	/** See {@link PhantomPartyCommands#bark}. */
	boolean bark(Member state, String situation, String fallback)
	{
		return phantomPartyCommands().bark(state, situation, fallback);
	}

	/** See {@link PhantomPartyCommands#emote}. */
	void emote(Member state, int actionId, long delay)
	{
		phantomPartyCommands().emote(state, actionId, delay);
	}

	/** See {@link PhantomPartyCommands#mood}. */
	PartyMood mood(Player owner)
	{
		return phantomPartyCommands().mood(owner);
	}

	/** See {@link PhantomPartyCommands#pickPartiedMember}. */
	Member pickPartiedMember(Player owner, Predicate<Member> filter)
	{
		return phantomPartyCommands().pickPartiedMember(owner, filter);
	}

	/** See {@link PhantomPartyCommands#partyMoodTick}. */
	void partyMoodTick(long now)
	{
		phantomPartyCommands().partyMoodTick(now);
	}

	// ===== Helpers =====

	/** See {@link PhantomPartySupport#buffs}. */
	List<Skill> buffs(Member state)
	{
		return phantomPartySupport().buffs(state);
	}

	/** See {@link PhantomPartySupport#isRequestSkill}. */
	public static boolean isRequestSkill(Player member, Skill skill)
	{
		return PhantomPartySupport.isRequestSkill(member, skill);
	}

	/** See {@link PhantomPartySupport#knownBuffs}. */
	List<Skill> knownBuffs(Member state)
	{
		return phantomPartySupport().knownBuffs(state);
	}

	/** See {@link PhantomPartySupport#fastHealKit}. */
	List<Skill> fastHealKit(Member state)
	{
		return phantomPartySupport().fastHealKit(state);
	}

	/** See {@link PhantomPartySupport#strongHealKit}. */
	List<Skill> strongHealKit(Member state)
	{
		return phantomPartySupport().strongHealKit(state);
	}

	/** See {@link PhantomPartySupport#skillSignature}. */
	static long skillSignature(Player player)
	{
		return PhantomPartySupport.skillSignature(player);
	}

	/** See {@link PhantomPartySupport#emergencyHeal}. */
	Skill emergencyHeal(Member state)
	{
		return phantomPartySupport().emergencyHeal(state);
	}

	/** See {@link PhantomPartySupport#lightHeal}. */
	Skill lightHeal(Member state)
	{
		return phantomPartySupport().lightHeal(state);
	}

	/** See {@link PhantomPartySupport#groupHealKit}. */
	List<Skill> groupHealKit(Member state)
	{
		return phantomPartySupport().groupHealKit(state);
	}

	/** See {@link PhantomPartySupport#res}. */
	Skill res(Member state)
	{
		return phantomPartySupport().res(state);
	}

	/** See {@link PhantomPartyMovement#ensureFollow}. */
	void ensureFollow(Member state)
	{
		phantomPartyMovement().ensureFollow(state);
	}

	/** See {@link PhantomPartyMovement#standIfSitting}. */
	static void standIfSitting(Player npc)
	{
		PhantomPartyMovement.standIfSitting(npc);
	}

	/** See {@link PhantomPartySupport#readyToCast}. */
	static boolean readyToCast(Player npc)
	{
		return PhantomPartySupport.readyToCast(npc);
	}

	/** See {@link PhantomPartyMembership#holdForOwnerMatch}. */
	boolean holdForOwnerMatch(Member state)
	{
		return phantomPartyMembership().holdForOwnerMatch(state);
	}

	/** See {@link PhantomPartyMembership#describeParty}. */
	static String describeParty(Player player)
	{
		return PhantomPartyMembership.describeParty(player);
	}

	/** See {@link PhantomPartyMembership#repairParty}. */
	boolean repairParty(Member state)
	{
		return phantomPartyMembership().repairParty(state);
	}

	/** See {@link PhantomPartyMembership#isPartiedWith}. */
	boolean isPartiedWith(Member state)
	{
		return phantomPartyMembership().isPartiedWith(state);
	}

	static boolean isMonsterNear(Player npc)
	{
		for (Monster monster : World.getInstance().getVisibleObjectsInRange(npc, Monster.class, DANGER_RANGE))
		{
			if (!monster.isDead())
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * @return {@code true} if a live monster is actually engaged on {@code npc} (targeting it), i.e. something is
	 *         coming at the support itself. Unlike {@link #isMonsterNear(Player)} (any mob in the area), this stays
	 *         {@code false} while the party simply farms nearby, so a caster can sit to recover MP between casts and
	 *         only stands when a mob turns on it.
	 */
	static boolean underAttack(Player npc)
	{
		for (Monster monster : World.getInstance().getVisibleObjectsInRange(npc, Monster.class, DANGER_RANGE))
		{
			if (!monster.isDead() && (monster.getTarget() == npc))
			{
				return true;
			}
		}
		return false;
	}

	/** See {@link PhantomPartyMembership#release}. */
	void release(Member state, boolean graceful)
	{
		phantomPartyMembership().release(state, graceful);
	}

	/**
	 * The playstyle state of a recruited member, for {@link PhantomManager}'s PvP tick, which drives the member while a
	 * party-defense engagement owns it. The member's offensive AutoUse is parked into this state, so that tick casts
	 * through it too.
	 * @return the member's playstyle state, or {@code null} when {@code npc} is not a recruited member
	 */
	public PhantomPlaystyleEngine.PlayState playStateOf(Player npc)
	{
		final Member state = _members.get(npc.getObjectId());
		return (state == null) ? null : state.play;
	}

	/**
	 * @return the MP reserve a recruited member's role keeps in party combat, or {@code fallback} when it is not one
	 */
	public int mpReserveOf(Player npc, int fallback)
	{
		final Member state = _members.get(npc.getObjectId());
		return (state == null) ? fallback : mpReserve(state.role);
	}

	/**
	 * @return whether a recruited member's party has a healer ready to rescue it (the HEALER_READY gate), {@code false}
	 *         when it is not a recruited member
	 */
	public boolean healerReadyOf(Player npc)
	{
		final Member state = _members.get(npc.getObjectId());
		return (state != null) && healerReady(state);
	}

	/**
	 * @return the party role name a recruited member's playstyle resolves with, or {@code null} when it is not one
	 */
	public String roleNameOf(Player npc)
	{
		final Member state = _members.get(npc.getObjectId());
		return (state == null) ? null : state.role.name();
	}

	public static PhantomPartyManager getInstance()
	{
		return SingletonHolder.INSTANCE;
	}

	private static class SingletonHolder
	{
		protected static final PhantomPartyManager INSTANCE = new PhantomPartyManager();
	}
}
