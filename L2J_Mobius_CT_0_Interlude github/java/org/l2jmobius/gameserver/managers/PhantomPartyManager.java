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
	private static final Logger LOGGER = Logger.getLogger(PhantomPartyManager.class.getName());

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
	private static final int MAX_PER_REQUEST = 8; // a full party (minus the leader) from one shout, slots permitting
	private static final int APPROACH_MIN = 700; // how far out a recruit spawns before walking in (close, so a raid party assembles fast)
	private static final int APPROACH_MAX = 1300;
	// Outside a peace zone (open field, dungeon) the long walk-in is fragile: a random far anchor can land in a wall,
	// off a ledge, or in another room, and a recruit jogging hundreds of units through mob packs aggros them or gets
	// stuck. There a recruit instead spawns right beside the leader (this offset band), on a geo-validated reachable
	// tile, and reports in on the spot. The charming walk-in is kept only in peace zones (towns), where it is safe and
	// other players can see it.
	private static final int ADJACENT_MIN = 60;
	private static final int ADJACENT_MAX = 130;
	private static final long ARRIVE_RANGE = 220; // close enough to the leader to say "here, inv me"
	private static final long RECRUIT_TIMEOUT = 150000; // give up + despawn if never invited within this window
	private static final long SPAWN_STAGGER = 500; // small gap so arrivals don't pop on one tile, but a full comp still assembles in a few seconds
	private static final int FOLLOW_RANGE = 250;
	// Formation follow: each member keeps a STABLE personal slot (own compass direction + distance) around the
	// leader and moves to that slot, instead of the engine FOLLOW intention aimed at the leader itself - which
	// walked every member to within 50-100 of the same point on the same 1s heartbeat, so they stacked on one tile
	// and lurched in perfect sync. The slot band tops out so a settled member still counts as "arrived" for the
	// invite check (max slot 110 + tolerance 60 <= ARRIVE_RANGE 220).
	private static final int FORMATION_MIN_DIST = 50;
	private static final int FORMATION_MAX_DIST = 110;
	private static final int FORMATION_TOLERANCE = 60; // settled when this close to the slot - don't micro-adjust
	private static final int FORMATION_REISSUE_DELTA = 50; // re-path only when the slot moved this far (leader ran on)
	private static final int MOVE_JITTER_MAX = 700; // per-member idle->move delay so the party doesn't lurch as one
	private static final int CATCHUP_TP_RANGE = 2000; // fallen this far behind the follow target: teleport to catch up
	private static final int LEASH_RANGE = 1400; // free-hunting member is pulled back if it strays this far
	private static final long TRAVEL_GRACE = 180000; // after a "go to X" order, wait at the spot this long for the leader
	private static final int REGROUP_RANGE = 1500; // ...resuming normal follow once the leader arrives within this
	private static final int SUPPORT_RANGE = 900; // heal/buff/res only when the target is this close
	private static final int REBUFF_MAX_REFUSALS = 3; // a forced rebuff skips a buff the server refused this many times in a row
	private static final int ASSIST_MAX_RANGE = 2200; // don't assist a mob the leader targeted across the map
	private static final int DANGER_RANGE = 700;
	private static final int PARTY_DEFENSE_RANGE = 900; // how far around the leader a mob on the party is noticed and answered
	// FakePlayerPartyPickup: after a fight a member collects ground drops this close to it...
	private static final int PARTY_LOOT_SCAN_RANGE = SUPPORT_RANGE;
	private static final int PARTY_LOOT_PICKUP_RANGE = 40; // ...picking each one up once this close...
	private static final long PARTY_LOOT_CLAIM_MAX = 6000; // ...and giving up on a drop it could not reach in this long
	private static final int RAID_TANK_DANGER_PERCENT = 75; // under a raid a tank this low is healed before a res or recharge starts
	private static final int BUFF_REFRESH_SECONDS = 20;
	private static final int CASTER_CAST_RANGE = 650; // a nuker walks IN to within this of the assist target so it nukes from range, never melees
	private static final int[] SUPPORT_MELEE_SKILLS = // Warcryer-line melee openers: Hammer Crush (stun), Steal Essence (drain)
	{
		260,
		1245
	};
	private static final int SUPPORT_MELEE_SKILL_MP = 60; // a Warcryer only spends MP on these above this percent, so its buffs never run dry
	private static final int CASTER_NUKE_MIN_RANGE = 400; // a spell reaching at least this counts as a ranged nuke when working out where a caster stands
	private static final int CASTER_REACH_SLACK = 40; // a caster holds within its spell reach plus this (the playstyle's own reach check allows 60 plus collision)
	private static final int CASTER_RANGE_TOLERANCE = 150; // ...and stands and casts anywhere inside CAST_RANGE + this, never backing off as the mob closes
	private static final int CASTER_MIN_MP = 20; // below this percent a nuker stops casting and rests instead of meleeing
	private static final int CASTER_SPREAD_STEP = 110; // lateral spacing between casters so several don't stack and eat one AoE
	private static final int RAID_BACKLINE_RANGE = 720; // raid ranged/support lane: far enough to avoid melee AoE, close enough for heals
	private static final int RAID_BACKLINE_TOLERANCE = 140;
	private static final int RAID_SPREAD_STEP = 140;
	// Raid ring (FPC-474): ranged members hold fixed slots on a circle around a raid boss (PhantomRaidRing).
	private static final int RING_SLOT_SLACK = 40; // degrees off its slot a member may stand before it moves
	private static final int RING_DANGER_MARGIN = 120; // stand this far past the boss's round area attack when reach allows
	private static final int RING_REACH_INSET = 60; // a new stand point sits this far inside the member's reach
	private static final int RING_ARRIVED = 60; // this close to its stand point it has arrived
	private static final int RING_STALL_TICKS = 5; // ticks spent chasing a slot before it fights from where it is
	// Allied parties (FPC-475): whole bot parties in the player's command channel, under the player's orders.
	private static final int MAX_ALLIED_PARTIES = PhantomAlliedRules.MAX_ALLIED_PARTIES;
	private static final int STRATEGY_GUIDE_ID = 8871; // with FakePlayerAlliedRetailChannel, lets a player form a command channel
	private static final int CLAN_IMPERIUM_ID = 391;
	private static final int ALLIED_LEVEL_SPREAD = 2; // allied phantoms roll their level this far around the player's
	private static final int RING_SUPPORT_HEAL_RANGE = 600; // a healer's slot stays this close to the tank (most heals reach 600)
	private static final int[] RING_ANGLE_TRIES = { 0, 15, -15, 30, -30 }; // angles tried beside a blind or blocked slot
	private static final int LOS_STEP = 150; // when a backline stand point can't see the boss, pull it this much closer and retry
	private static final int LOS_STEP_MIN = 200; // closest a ranged member is pulled in to regain line of sight (still outside melee)
	// Archers must hold INSIDE bow reach (the generic 720 backline is past a bow's ~500 range, so they could never fire
	// from it - the big ranged DPS bug). Hold range is derived from the bow's actual reach; the spread is tighter than
	// the caster lane so the outer lanes (radial + lateral) still land within reach.
	private static final int ARCHER_RANGE_MARGIN = 80; // hold this far inside the bow's reach so it actually shoots
	private static final int ARCHER_BACKLINE_TOLERANCE = 110;
	private static final int ARCHER_SPREAD_STEP = 70;
	private static final int MP_REST_SIT = PhantomPartyDowntime.MP_SIT; // a caster may still finish a fight below this when a skill is available
	private static final Pattern SIT_ORDER = Pattern.compile("\\bsit(?:\\s+down)?\\b"); // "sit" / "sit down" as a whole word, not "sitting" or "situation"
	private static final long MOVE_ASIDE_STAND_DELAY = 2600; // a sitting member told to "move" steps aside once it is up
	private static final String[] MOVE_ASIDE_REPLIES =
	{
		"oops, moving",
		"sry",
		"my bad",
		"moving"
	};
	private static final long STAND_SUPPRESS = 30000; // a "stand" order keeps it on its feet this long before auto-rest resumes
	private static final long OFFLINE_GRACE = 120000;
	// A member found outside its owner's party is put back into it for this long before it is let go (a stale or lost party flag
	// must not make a recruit vanish a second after it joined).
	private static final long PARTY_LOST_GRACE = 5000;
	private static final long BRB_GRACE = 360000;
	private static final long CORPSE_GRACE = 60000; // keep a fallen member as a raisable corpse this long before despawning it
	private static final long SIEGE_RESPAWN_MS = 15000; // in a running siege, how long a fallen member waits for a res before going back to its HQ flag
	private static final int RES_CLAIM_MS = 4500; // one rezzer claims a corpse long enough for the cast/request to land
	private static final long POST_RES_HOLD_MS = 6500; // after a tank battle-res, hold DPS while it is healed and regains hate
	private static final int POST_RES_TANK_READY_PERCENT = 85;
	private static final int RES_SKILL_ID = 1016; // Resurrection (granted to healers on spawn)
	private static final int RES_SCROLL_ID = 737; // Scroll of Resurrection: the item a recruit carries as a fallback rez
	private static final int RES_SCROLL_CAST_RANGE = 400; // skill 2014's cast range - a scroll-rezzer closes to this first
	private static final int RES_SCROLL_CLAIM_MS = 16000; // hold the corpse claim across the scroll's long (~15s) cast so no second scroll is burned on it
	// Knight cubics (Temple Knight / Shillien Knight trees). A knight keeps its core cubic (Life / Vampiric) up on its own
	// and summons the others only when the leader asks. The summoner classes' mass cubics are out of scope.
	private static final int SUMMON_STORM_CUBIC = 10;
	private static final int SUMMON_VAMPIRIC_CUBIC = 22;
	private static final int SUMMON_PHANTOM_CUBIC = 33;
	private static final int SUMMON_LIFE_CUBIC = 67;
	private static final int SUMMON_VIPER_CUBIC = 278;
	private static final int SUMMON_ATTRACTIVE_CUBIC = 449;
	private static final int SUMMON_BINDING_CUBIC = 1279;
	private static final int SUMMON_AQUA_CUBIC = 1280;
	private static final int SUMMON_SPARK_CUBIC = 1281;
	private static final Map<Integer, Integer> CUBIC_BY_SKILL = Map.of( //
		SUMMON_STORM_CUBIC, Cubic.STORM_CUBIC, //
		SUMMON_VAMPIRIC_CUBIC, Cubic.VAMPIRIC_CUBIC, //
		SUMMON_PHANTOM_CUBIC, Cubic.POLTERGEIST_CUBIC, // Phantom Cubic's stock id is POLTERGEIST_CUBIC
		SUMMON_LIFE_CUBIC, Cubic.LIFE_CUBIC, //
		SUMMON_VIPER_CUBIC, Cubic.VIPER_CUBIC, //
		SUMMON_ATTRACTIVE_CUBIC, Cubic.ATTRACT_CUBIC, //
		SUMMON_BINDING_CUBIC, Cubic.BINDING_CUBIC, //
		SUMMON_AQUA_CUBIC, Cubic.AQUA_CUBIC, //
		SUMMON_SPARK_CUBIC, Cubic.SPARK_CUBIC);
	private static final int CUBIC_CRYSTAL_ID = PhantomServitorRules.CUBIC_CRYSTAL_ID; // Crystal: D-Grade, consumed by every cubic summon (3-20 each)
	private static final int CUBIC_CRYSTAL_STOCK = 1000; // top-up when a knight runs short, like the buffers' reagent stock
	// "drop / no / stop / dismiss the viper cubic": remove a cubic instead of summoning it.
	private static final Pattern DROP_CUBIC = Pattern.compile("\\b(no|drop|remove|unsummon|dismiss|lose|stop|cancel|without)\\b|don'?t");
	private static final long SUMMON_ORDER_MS = 60000; // a Summon Friend order that cannot be carried out is dropped after this
	private static final int SERVITOR_CRYSTAL_STOCK = 300; // top-up per crystal grade for a summoner, like the knights' cubic crystals
	private static final int SERVITOR_CRYSTAL_LOW = 60;
	private static final int AGGRESSION_ID = 28; // single-target taunt (knight tree) - "provokes a target to attack"
	private static final int AURA_OF_HATE_ID = 18; // AoE taunt (knight tree) - "provokes nearby enemies to attack"
	private static final int THREAT_SCAN_RANGE = 1000; // how far a tank looks for a mob loose on a squishy party member
	private static final long TAUNT_REFRESH_MS = 6000; // while already top of aggro, only re-taunt this often (its auto-attacks hold hate; spamming taunt just drains MP)
	private static final long TAUNT_MIN_INTERVAL = 1500; // floor between ANY two taunts, so the tank auto-attacks in between instead of taunt-spamming and standing idle (the post-res behaviour)
	private static final int RECHARGE_ID = 1013; // Recharge - an Elder/Shillien Elder refills a party caster's MP
	static final int RECHARGE_MP_PERCENT = 45; // recharge a mana-user below this MP%
	private static final int RECHARGE_RAID_MP_PERCENT = 65; // raid support starts battery work before healers are already dry
	private static final long CAST_WATCHDOG_FLOOR_MS = 6000; // never abort a cast sooner than this (covers every fast cast)
	private static final long CAST_WATCHDOG_MARGIN_MS = 2000; // slack over a slow cast's own duration before it counts as wedged
	// Raid tactics: kill-order, AoE step-out and debuff cleanse (all raid-gated, so normal farming is unaffected).
	private static final int AOE_MIN_RADIUS = 150; // treat a raid cast as "AoE" if its affect radius is at least this (also catches splash on single-target skills)
	private static final int AOE_STEP_MARGIN = 250; // ...and step this far PAST the blast radius when getting clear
	private static final int PURIFY_ID = 1018; // dispels poison / bleed / paralyze / petrify
	private static final int CURE_POISON_ID = 1012;
	private static final int CURE_BLEEDING_ID = 61;
	private static final int[] CLEANSE_PRIORITY = { PURIFY_ID, CURE_POISON_ID, CURE_BLEEDING_ID };
	private static final Set<AbnormalType> CLEANSE_PURIFY = Collections.unmodifiableSet(EnumSet.of(AbnormalType.POISON, AbnormalType.BLEEDING, AbnormalType.PARALYZE, AbnormalType.TURN_STONE));
	private static final Set<AbnormalType> CLEANSE_POISON = Collections.unmodifiableSet(EnumSet.of(AbnormalType.POISON));
	private static final Set<AbnormalType> CLEANSE_BLEEDING = Collections.unmodifiableSet(EnumSet.of(AbnormalType.BLEEDING));
	// If a raid's tank corpse expires unraised (or the party simply has none), mayAttackRaid held every non-tank
	// member forever with no visible way out but the player guessing "all attack". Fail open after this long instead.
	private static final long NO_TANK_FAILOPEN_MS = 20000;
	// FakePlayerRaidTankHate: the phantom tank only tops up its hate on a raid it is actually fighting, close by.
	private static final int RAID_TANK_HATE_RANGE = 1200;
	// Execute rule: a raid minion in its last sliver may be finished by ANYONE - killing it removes a raid mob
	// from the fight, which outweighs any hate-discipline argument at that HP. (Second Ruell attempt: a Wind add
	// sat at 0-1% HP for two minutes, still swinging, while the gated DPS line watched it.)
	private static final int MINION_EXECUTE_PERCENT = 10;

	// Class competence (party plan Bucket 2): songs/dances, archer discipline, tank panic button, dagger
	// positioning, DPS aggro-easing, nuker crowd control.
	// SWS/BD keep their FULL learned song/dance kit running (the whole point of bringing one - and legitimate to
	// maintain mid-raid, unlike 20-minute buffs). Unlike the 20-minute buffs (which the buffer tops up a little
	// before they lapse), a music class re-sings ONLY once its own copy of the effect has fully expired - it lets
	// the cycle die and then rebuilds it, so it is not paying to refresh a song that still has value. The rotation
	// is no longer pinned to a fixed 3: songs and dances share the target's 12-slot music pool (MaxDanceAmount), so
	// resolveSongs caps a member to its SHARE of that pool (see songRotationCap) - a SwS and a BD in the same party
	// split it instead of evicting each other's music in an endless re-cast loop.
	private static final int MUSIC_POOL_SLOTS = 12; // MaxDanceAmount: songs + dances share one 12-slot pool per target
	// All Interlude songs are party buffs, so the singer auto-maintains every one it has learned (best-value first;
	// resolveSongs filters to what it actually knows). A specific song can also be asked for by name (requestedSong).
	private static final int[] SINGER_SONGS =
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
	private static final int[] DANCER_DANCES =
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
	private static final int[] DANCER_DANCES_MAGE = // mage-heavy comp: feed the casters first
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
	private static final int ARCHER_SKILL_PARK_MP = 30;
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
	private static final int REAR_ATTACK_DISTANCE = 45;
	private static final int REAR_TOLERANCE = 60;
	private static final long REAR_MOVE_GRACE = 1200; // let a rear reposition walk before re-evaluating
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
	private static final int PEEL_CONTROL_COOLDOWN_MS = 9000; // floor between peel control casts, so it isn't a stun-lock
	private static final int PEEL_STEP_BACK = 250; // how far to disengage past the attacker's reach when kiting
	private static final int PEEL_MOVE_GRACE = 1500; // let a kite step finish before issuing another
	private static final int KITE_STEP_MAX = 250; // a peel step opens the gap by at most this from the CURRENT spot (re-evaluated next tick), so it never snaps onto a distant 650/900 ring
	private static final int KITE_MAX_FROM_PARTY = 1100; // ...and never kites past this from the leader - staying inside the group's cleared bubble instead of backing into fresh spawns
	private static final int PROTECTOR_REACHED_RANGE = 150; // a support that is this close to its protector has arrived
	// The disable a SUPPORT peels with, best first. Sleep is the cleanest (the mob stops entirely), Dryad Root and
	// Trance are the elf/human alternatives, Dreaming Spirit is the Orc-shaman-line sleep.
	private static final int[] SUPPORT_CONTROL_PRIORITY =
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
	private static final int CAMP_ENGAGE_RANGE = 700; // a mob this close to the anchor is "at the camp" - fought here
	private static final int PULL_SEARCH_RANGE = 1400; // how far the puller ranges from the anchor to find a mob
	public static final int PULL_GRAB_RANGE = 250; // a multi-pull only chains an extra mob this close to the puller
	private static final long PULL_TIMEOUT = 12000; // abort a pull run that can't deliver in this long (mob stuck/unreachable)
	private static final long PULL_INTERVAL = 4000; // rest beat between one pull dying/arriving and the next fetch
	private static final long PULL_TAG_CONFIRM = 2500; // a tag that put no hate on the puller this long after it fired missed (FPC-315)
	private static final long PULL_SKIP_MS = 30000; // a mob a run failed to bring home is not pulled again for this long
	private static final int PULL_RETREAT_HP = 40; // a puller this hurt recovers at camp before heading out again
	public static final int MAX_PULL_SIZE = 3; // "pull 3" cap - a puller drags at most this many at once

	// "Human touches": level spread, order latency, event barks (proactive party chat), emotes and small talk.
	// A recruit matching the leader spawns at the leader's level +/- this (a real pickup group is never 8 identical
	// levels). An explicit "lfm buffer lvl 57" request stays exact. The level spread is why the raid-curse guard
	// (see RAID_CURSE_LEVEL_GAP / mayAttackRaid) must check EACH member's level against the boss, not the leader's.
	private static final int RECRUIT_LEVEL_SPREAD = 3;
	// Raid-curse guard: the boss curses (paralyses + heavy DoT) any attacker whose level exceeds the boss's by MORE
	// than this. The core check is per attacker (Creature: getLevel() > raid.getLevel() + 8), so a level-spread party
	// can carry one member high enough to be cursed while the leader is fine - that member must never touch the boss.
	private static final int RAID_CURSE_LEVEL_GAP = 8;
	// A visible order (follow / stay / stand / tp) lands after a human-ish beat instead of the same instant it was
	// typed. State-flag orders (assist/free, pull, brb...) already take effect on the next 1s tick, so they aren't delayed.
	private static final long ORDER_DELAY_MIN = 400;
	private static final long ORDER_DELAY_MAX = 1100;
	// Bark throttles: a member speaks up on its own at most this often, and the whole party keeps a floor between
	// ANY two barks - eight bots must never turn party chat into a firehose. Life-cycle replies (answering the
	// player) are not barks and bypass these.
	private static final long BARK_MEMBER_COOLDOWN = 45000;
	private static final long BARK_PARTY_COOLDOWN = 10000;
	private static final int LOW_HP_BARK_PERCENT = 30; // "getting low here" - once per drop below this...
	private static final int LOW_HP_BARK_CLEAR = 60; // ...re-armed only after recovering above this
	private static final long OVERWHELMED_BARK_COOLDOWN = 30000; // tank "can't hold them all" at most this often
	private static final long SMALLTALK_MIN_MS = 7 * 60000; // downtime-only spontaneous party chat, one random member,
	private static final long SMALLTALK_MAX_MS = 18 * 60000; // same cadence the personal buddies use
	// Player social-action ids (see RequestActionUse): the visible emotes a clientless member can broadcast.
	private static final int SOCIAL_GREETING = 2;
	private static final int SOCIAL_VICTORY = 3;
	private static final int SOCIAL_BOW = 7;
	private static final int SOCIAL_APPLAUD = 11;
	private static final int SOCIAL_DANCE = 12;

	// LLM brain bridge (optional): a free-form whisper/party-chat line that isn't a recognised command is sent
	// here for a natural reply that may carry an action tag, executed and stripped before the member speaks.
	private static final HttpClient BRAIN_HTTP = HttpClient.newHttpClient();
	private static final String BRAIN_URL = "http://127.0.0.1:5000/chat";
	// Outlast a slow local Ollama model (~30s); the old 20s cap silently dropped every reply. See the same
	// constant in FakePlayerChatManager.
	private static final int BRAIN_TIMEOUT_SECONDS = 45;
	// Closing bracket is tolerant ([\]\)]{1,2}) because local Ollama models sometimes emit a malformed close
	// (e.g. "[[TP:roa)"); a strict "\]\]" would neither act on the tag nor strip it, leaking it into player chat.
	private static final Pattern TAG_ASSIST = Pattern.compile("\\[\\[\\s*ASSIST\\s*[\\]\\)]{1,2}", Pattern.CASE_INSENSITIVE);
	private static final Pattern TAG_FREE = Pattern.compile("\\[\\[\\s*FREE\\s*[\\]\\)]{1,2}", Pattern.CASE_INSENSITIVE);
	private static final Pattern TAG_FOLLOW = Pattern.compile("\\[\\[\\s*(FOLLOW|GATHER)\\s*[\\]\\)]{1,2}", Pattern.CASE_INSENSITIVE);
	private static final Pattern TAG_STAY = Pattern.compile("\\[\\[\\s*(STAY|HOLD)\\s*[\\]\\)]{1,2}", Pattern.CASE_INSENSITIVE);
	private static final Pattern TAG_DISBAND = Pattern.compile("\\[\\[\\s*DISBAND\\s*[\\]\\)]{1,2}", Pattern.CASE_INSENSITIVE);
	private static final Pattern TAG_TP = Pattern.compile("\\[\\[\\s*TP\\s*:\\s*([^\\]]+?)\\s*[\\]\\)]{1,2}", Pattern.CASE_INSENSITIVE);
	private static final Pattern TAG_GRACE = Pattern.compile("\\[\\[\\s*GRACE\\s*:\\s*(\\d{1,3})\\s*[\\]\\)]{1,2}", Pattern.CASE_INSENSITIVE);
	private static final Pattern ANY_TAG = Pattern.compile("\\[\\[[^\\]]*[\\]\\)]{1,2}");

	// FAST heals (2s cast) - the reactive workhorse for emergencies and combat spikes, where cast SPEED beats raw
	// power (a slow heal can land after the target is already dead). Greater Battle Heal is exactly what defines a
	// Bishop as a healer - fast spam healing - so it's the primary here, with base Battle Heal behind it. The slow
	// (5s) big heals are deliberately kept OFF this path.
	private static final int[] FAST_HEAL_PRIORITY =
	{
		1218, // Greater Battle Heal (2s cast) - the primary reactive heal
		1015 // Battle Heal (2s cast)
	};

	// STRONG heals for a big but non-critical gap, where there's time to cast (5s). Greater Battle Heal still leads
	// (a Bishop's fast casting makes it the default even here); Major Heal follows as the MP-smart option - it heals
	// as much as Greater Battle Heal for less than half the MP (~48 vs ~108) at the cost of cast time + 1 Spirit Ore,
	// so it doubles as the graceful fallback when the healer is low on MP; Vitalize (no reagent) covers an empty Spirit Ore stock;
	// Greater Heal (5s, +HP-regen HoT) is last.
	private static final int[] STRONG_HEAL_PRIORITY =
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
	private static final int[] LIGHT_HEAL_PRIORITY =
	{
		1011, // Heal
		1015 // Battle Heal
	};
	private static final int BIG_HEAL_DEFICIT = 35; // missing HP% at/above which the strong heal is worth its MP
    /** AOE radius for phantoms to check for mobs with their respective spoiledByObjectId */
    private static final int DEFAULT_AOE_SWEEP_RADIUS = 600;
	private static final int SPOILED_CORPSE_RANGE = 1500; // how far a remembered spoiled corpse is still worth walking back to
    private static final int SPOIL_SKILL_ID = 254;
    private static final int SWEEPER_SKILL_ID = 42;

	/** Per-member state. */
	private static class Member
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
		long travelUntil; // sent ahead to a destination; wait there (don't follow-yank back) until the leader arrives
		long partyLostAt; // when the member and its owner were first seen in different parties (0 = in the same one); see PARTY_LOST_GRACE
		boolean expelled; // the leader kicked it from the party window: let it go, never put it back
		boolean rebuffing; // "rebuff" order: recast the full kit regardless of time left
		int rebuffIdx; // which buff in the list is next for the current target
		int rebuffRefusals; // consecutive native refusals of the current rebuff buff (skipped at REBUFF_MAX_REFUSALS)
		List<Creature> rebuffQueue; // targets still owed a full kit (leader only, a named member, or the whole party with its pets)
		Set<Integer> rebuffPartyCast; // party-wide buffs (chants, songs, dances) this order already cast (FPC-364)
		boolean healNow; // "heal me" order: heal the leader once even at full HP
		Skill pendingBuff; // "give me X" / "X on <name>" order: a specific buff to cast next tick
		Player pendingBuffTarget; // who that on-demand buff goes on (the leader, or a named party member)
		Player rechargeTarget; // "recharge" / "recharge <name>" order: keep refilling this member's MP until it is full or the leader says stop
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
	private static class PartyMood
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
	private static class Camp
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

	private final ConcurrentHashMap<Integer, Member> _members = new ConcurrentHashMap<>();
	// ownerId -> that player's allied parties, numbered 1 to MAX_ALLIED_PARTIES (FPC-475)
	private final ConcurrentHashMap<Integer, List<AlliedGroup>> _allied = new ConcurrentHashMap<>();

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
	}
	/** Loot handover queues, one per owner: one owner's "return loot" never touches another's. */
	private final LootHandoverRules.Queues<Member> _lootQueues = new LootHandoverRules.Queues<>();
	private final ConcurrentHashMap<Integer, PartyMood> _moods = new ConcurrentHashMap<>();
	private final ConcurrentHashMap<Integer, Camp> _camps = new ConcurrentHashMap<>();
	// Raid pull control: "all attack" force-releases an owner's party, but normal tank release is per raid mob/add.
	// The old whole-fight release let archers swap from a tank-owned boss to an untanked Bat/Inferior and pull hate.
	private final Set<Integer> _released = ConcurrentHashMap.newKeySet();
	private final Set<Long> _releasedRaidTargets = ConcurrentHashMap.newKeySet();
	/** Raid ring: each boss template's danger profile, read once from its skills (FPC-474). */
	private final Map<Integer, PhantomRaidRing.Danger> _raidDanger = new ConcurrentHashMap<>();
	// ownerId -> first tick a raid check found no living tank. Cleared once a tank exists again or the raid
	// gate resets (clearRaidRelease); see NO_TANK_FAILOPEN_MS.
	private final ConcurrentHashMap<Integer, Long> _noTankSince = new ConcurrentHashMap<>();
	// Human tank: when the leader lost a raid mob it had already pulled (raidKey -> when), so DPS hold only briefly.
	private final ConcurrentHashMap<Long, Long> _humanTankLostAt = new ConcurrentHashMap<>();
	// DEBUG only: ownerIds whose current raid engagement has already printed its one-time "ENGAGE START" banner, so a
	// fresh pull banners once instead of every snapshot. Pruned when the party is no longer engaged with a raid.
	private final Set<Integer> _raidTraceBannered = ConcurrentHashMap.newKeySet();
	// Targets a support has already committed a heal to THIS tick. Cleared each tick. Stops two healers (processed in
	// the same tick pass) both landing a big heal on the same target before either is flagged "casting" - the in-game
	// double/triple overheal that burned the healers' MP twice as fast and ended raids in a mass-OOM wipe.
	private final Set<Integer> _healedThisTick = ConcurrentHashMap.newKeySet();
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

	/**
	 * Spawns and walks in one level-matched member per wanted role, up to the party's free slots. Staggered so a
	 * multi-role request trickles in like separate people answering the shout.
	 */
	public void recruitFromShout(Player leader, List<PhantomManager.Recruit> recruits, int level)
	{
		if ((leader == null) || (recruits == null) || recruits.isEmpty())
		{
			return;
		}
		int slots = freeSlots(leader);
		if (slots <= 0)
		{
			leader.sendPacket(new CreatureSay(leader, ChatType.WHISPER, "Party", "your party is full"));
			return;
		}
		// Optional requested level (e.g. "lfm buffer lvl 57"), clamped and honoured exactly; otherwise each member
		// rolls its own level near the recruiter's (a real pickup group is never eight identical levels).
		final boolean explicitLevel = level > 0;
		final int requestedLevel = explicitLevel ? Math.max(1, Math.min(80, level)) : leader.getLevel();
		// A solo player who shouts for support while lying dead can't complete the normal "invite me" handshake (a
		// corpse has nobody to target and /invite). Capture that here so the arriving recruit self-invites and rezzes
		// on the spot. Only the summon-time state counts; a normal live call keeps today's flow.
		final boolean summonedWhileDead = leader.isDead();
		int spawned = 0;
		for (PhantomManager.Recruit recruit : recruits)
		{
			if ((spawned >= slots) || (spawned >= MAX_PER_REQUEST))
			{
				break;
			}
			final PhantomManager.Recruit wanted = recruit;
			final int order = spawned;
			final int memberLevel = explicitLevel ? requestedLevel : spreadLevel(requestedLevel);
			ThreadPool.schedule(() -> spawnAndApproach(leader, wanted, memberLevel, summonedWhileDead), 400L + (order * SPAWN_STAGGER) + Rnd.get(300));
			spawned++;
		}
	}

	/** Open party slots a recruiter can still fill, minus members already on the way to them. */
	private int freeSlots(Player leader)
	{
		final int cap = leader.isInParty() ? (9 - leader.getParty().getMemberCount()) : 8;
		int incoming = 0;
		for (Member m : _members.values())
		{
			if ((m.owner == leader) && !m.partied && !m.npc.isDead() && (World.getInstance().findObject(m.npc.getObjectId()) != null))
			{
				incoming++;
			}
		}
		if ((cap - incoming) <= 0)
		{
			LOGGER.info("Recruit shout from " + leader.getName() + " answered 'party is full': " + (leader.isInParty() ? ("party of " + leader.getParty().getMemberCount()) : "no party") + ", " + incoming + " recruits already on their way");
		}
		return cap - incoming;
	}

	private void onPlayerItemAdd(OnPlayerItemAdd event)
	{
		Member npc = _members.get(event.getPlayer().getObjectId());
		if (npc != null) {
			npc.addItemsToLootingSession(event.getItem());
		}
	}

	private void onPlayerItemTransfer(OnPlayerItemTransfer event)
	{
		Member npc = _members.get(event.getPlayer().getObjectId());
		if (npc != null) {
			npc.removeItemsFromLootingSession(event.getItem());
		}
	}

	private void onPlayerTradeStart(OnPlayerTradeStart event)
	{
		final Member npc = memberOf(event.getSender(), event.getReceiver());
		if (npc != null) {
			npc.tradingState = LootHandoverRules.State.IS_TRADING;
			npc.tradingSince = System.currentTimeMillis();
		}
	}

	private void onPlayerTradeFinish(OnPlayerTradeFinish event)
	{
		final Member npc = memberOf(event.getSender(), event.getReceiver());
		if (npc != null) {
			npc.tradingState = LootHandoverRules.State.FINISHED;
		}
	}

	private void onPlayerTradeCancel(OnPlayerTradeCancel event)
	{
		// Either side can cancel (a party duel starting cancels the recruit's own trade), so look at both players.
		final Member npc = memberOf(event.getSender(), event.getReceiver());
		if (npc != null) {
			npc.tradingState = LootHandoverRules.State.CANCELLED;
		}
	}

	/** The recruit among the two players of a trade, or null when neither is one. */
	private Member memberOf(Player a, Player b)
	{
		final Member first = (a == null) ? null : _members.get(a.getObjectId());
		return (first != null) ? first : ((b == null) ? null : _members.get(b.getObjectId()));
	}

	/** Starts the trade of the member whose turn it is in this owner's queue, if it is not already trading. */
	private void startNextTrade(Player owner)
	{
		final Member head = _lootQueues.head(owner.getObjectId());
		if ((head != null) && (head.tradingState == LootHandoverRules.State.NOT_TRADING) && (head.lootingSessionItems != null))
		{
			PhantomExchangeManager.newInstance().runTrade(head.npc, owner, head.lootingSessionItems);
		}
	}

	/**
	 * The spot a recruit spawns at. In a peace zone (town) it is a far anchor so the recruit walks in for effect;
	 * anywhere else it is a short, geo-validated offset right beside the leader, so it never spawns in a wall or a
	 * neighbouring room and never has to jog through mob packs to reach the party. {@code getValidLocation} clamps the
	 * offset back onto the leader's own reachable mesh, so the landing tile is always on the same side of any wall.
	 */
	private Location recruitSpawnAnchor(Player leader)
	{
		final double angle = Rnd.nextDouble() * 2 * Math.PI;
		if (leader.isInsideZone(ZoneId.PEACE))
		{
			final int distance = Rnd.get(APPROACH_MIN, APPROACH_MAX);
			return new Location(leader.getX() + (int) (Math.cos(angle) * distance), leader.getY() + (int) (Math.sin(angle) * distance), leader.getZ());
		}
		final int distance = Rnd.get(ADJACENT_MIN, ADJACENT_MAX);
		final Location beside = new Location(leader.getX() + (int) (Math.cos(angle) * distance), leader.getY() + (int) (Math.sin(angle) * distance), leader.getZ());
		return GeoEngine.getInstance().getValidLocation(leader, beside);
	}

	/** Spawns a member near the leader (walk-in distance in town, right beside them in the field) and starts it moving to its slot. */
	private void spawnAndApproach(Player leader, PhantomManager.Recruit recruit, int level, boolean rezOnArrival)
	{
		if ((leader == null) || !leader.isOnline())
		{
			return;
		}
		final Location anchor = recruitSpawnAnchor(leader);
		final Player npc = PhantomManager.getInstance().spawnPartyMember(anchor, level, recruit.role, recruit.classId, recruit.race);
		if (npc == null)
		{
			return;
		}
		final Member member = new Member(npc, recruit.role);
		member.owner = leader;
		member.rezOnArrival = rezOnArrival;
		member.pendingSince = System.currentTimeMillis();
		parkPanicButtons(member);
		PhantomPlaystyleEngine.parkAutoSkills(npc, member.play, recruit.role.name()); // the playstyle engine owns offensive casting + listed panic/limit self-buffs
		_members.put(npc.getObjectId(), member);
		startTicking();
		npc.setRunning();
		npc.getAI().setIntention(Intention.MOVE_TO, formationSpot(member, leader)); // head for its own slot, not the leader's tile
		// Answer the shout so it feels like a person reacting to the LFM, then it jogs over. The brain phrases it
		// naturally when up; otherwise the canned omw line keeps it from going silent.
		speakEvent(member, true, //
			"You just saw " + leader.getName() + " shout that they want a " + recruit.role.name().toLowerCase() + " around level " + level //
				+ " for a hunting party. Answer the shout out loud in one line: you're up for it, tell them to invite you.", //
			omwLine(recruit.role));
	}

	private static String omwLine(PartyRole role)
	{
		switch (role)
		{
			case HEALER:
			{
				return Rnd.nextBoolean() ? "i can heal, omw" : "healer here, coming";
			}
			case BUFFER:
			{
				return Rnd.nextBoolean() ? "can buff, otw" : "i'll buff, omw";
			}
			case TANK:
			{
				return Rnd.nextBoolean() ? "tank here, omw" : "i can tank, coming";
			}
			case NUKER:
			{
				return Rnd.nextBoolean() ? "nuker, omw" : "mage here, coming";
			}
			case SINGER:
			{
				return Rnd.nextBoolean() ? "sws here, omw" : "got songs, coming";
			}
			case DANCER:
			{
				return Rnd.nextBoolean() ? "bd here, omw" : "got dances, coming";
			}
			default:
			{
				return Rnd.nextBoolean() ? "omw" : "coming, inv me";
			}
		}
	}

	// ===== Allied parties (FPC-475) =====

	/** @return the owner's allied parties, empty when it has none */
	private List<AlliedGroup> alliedOf(Player owner)
	{
		final List<AlliedGroup> groups = (owner == null) ? null : _allied.get(owner.getObjectId());
		return (groups == null) ? List.of() : groups;
	}

	/**
	 * Why the player cannot bring another allied party now, or {@code null} when it can. A command channel is made of
	 * parties and its leader leads one, so the player must lead a party of its own (its recruits are enough).
	 * @param owner the player
	 * @return the reason to tell the player ("" for nothing to say), or {@code null}
	 */
	public String alliedRefusal(Player owner)
	{
		if ((owner == null) || !owner.isOnline())
		{
			return "";
		}
		if (!owner.isInParty() || (owner.getParty().getMemberCount() < 2))
		{
			return "Lead a party of your own first: allied parties join your command channel.";
		}
		if (!owner.getParty().isLeader(owner))
		{
			return "Only your party's leader can bring allied parties.";
		}
		final CommandChannel channel = owner.getParty().getCommandChannel();
		if ((channel != null) && (channel.getLeader() != owner))
		{
			return "Your party is in someone else's command channel.";
		}
		if (owner.isInOlympiadMode() || owner.isInDuel())
		{
			return "Not during a duel or an Olympiad match.";
		}
		if (!mayStartChannel(owner))
		{
			return "Command channels can only be formed by the leader of a level 5 clan, a Baron with Clan Imperium, or a player carrying a Strategy Guide (FakePlayerAlliedRetailChannel is on).";
		}
		if (alliedOf(owner).size() >= MAX_ALLIED_PARTIES)
		{
			return "You already lead " + MAX_ALLIED_PARTIES + " allied parties (" + (MAX_ALLIED_PARTIES + 1) + " parties in all, the most a command channel takes here).";
		}
		return null;
	}

	/** @return whether the player may start (or already leads) the command channel its allied parties join */
	private static boolean mayStartChannel(Player owner)
	{
		final boolean leadsChannel = owner.isInParty() && owner.getParty().isInCommandChannel() && (owner.getParty().getCommandChannel().getLeader() == owner);
		final boolean leadsLevel5Clan = owner.isClanLeader() && (owner.getClan() != null) && (owner.getClan().getLevel() >= 5);
		final boolean strategyGuide = owner.getInventory().getItemByItemId(STRATEGY_GUIDE_ID) != null;
		final boolean imperium = (owner.getPledgeClass() >= 5) && (owner.getKnownSkill(CLAN_IMPERIUM_ID) != null);
		return PhantomAlliedRules.mayFormChannel(FakePlayersConfig.FAKE_PLAYER_ALLIED_RETAIL_CHANNEL, leadsChannel, leadsLevel5Clan, strategyGuide, imperium);
	}

	/**
	 * Opens a new allied party for the player, numbered with the lowest free number. Its members are added with
	 * {@link #joinAlliedLiving} (living bots) or come with {@link #formAlliedPhantoms} (phantoms).
	 * @param owner the player
	 * @param living living bots (true) or phantoms (false)
	 * @return the new allied party, or {@code null} when the player may not have one now ({@link #alliedRefusal})
	 */
	public AlliedGroup openAlliedGroup(Player owner, boolean living)
	{
		synchronized (_allied)
		{
			if (alliedRefusal(owner) != null)
			{
				return null;
			}
			final List<AlliedGroup> groups = _allied.computeIfAbsent(owner.getObjectId(), id -> new CopyOnWriteArrayList<>());
			final List<Integer> taken = new ArrayList<>();
			for (AlliedGroup existing : groups)
			{
				taken.add(existing.number);
			}
			final AlliedGroup group = new AlliedGroup(PhantomAlliedRules.nextNumber(taken), living);
			groups.add(group);
			return group;
		}
	}

	/**
	 * Drops an allied party from the player's list (its members are released separately). Called once its last member is
	 * gone, on a dismiss, or by the living population when no bot came.
	 */
	public void closeAlliedGroup(Player owner, AlliedGroup group)
	{
		if ((owner == null) || (group == null))
		{
			return;
		}
		synchronized (_allied)
		{
			final List<AlliedGroup> groups = _allied.get(owner.getObjectId());
			if (groups != null)
			{
				groups.remove(group);
				if (groups.isEmpty())
				{
					_allied.remove(owner.getObjectId());
				}
			}
		}
	}

	/** Drops an allied party that no member reached (its living bots all failed to go live). */
	public void closeAlliedIfEmpty(Player owner, AlliedGroup group)
	{
		if ((group != null) && _members.values().stream().noneMatch(m -> m.allied == group))
		{
			closeAlliedGroup(owner, group);
		}
	}

	/** @return whether the allied party is still one of the player's (not dismissed or emptied) */
	public boolean alliedOpen(Player owner, AlliedGroup group)
	{
		return alliedOf(owner).contains(group);
	}

	/**
	 * Brings a full allied party of phantoms (a tank, a healer, a buffer and six damage dealers near the player's level)
	 * into the player's command channel. They spawn near the player like recruits answering a shout and are in their
	 * party at once (a clientless party has no invite to answer).
	 * @param owner the player
	 * @return what to tell the player when it failed, or {@code null} when the party came
	 */
	public String formAlliedPhantoms(Player owner)
	{
		final String refusal = alliedRefusal(owner);
		if (refusal != null)
		{
			return refusal;
		}
		final AlliedGroup group = openAlliedGroup(owner, false);
		if (group == null)
		{
			return "";
		}
		final List<PhantomManager.Recruit> roster = new ArrayList<>();
		roster.add(new PhantomManager.Recruit(PartyRole.TANK, 0));
		roster.add(new PhantomManager.Recruit(PartyRole.HEALER, 0));
		roster.add(new PhantomManager.Recruit(PartyRole.BUFFER, 0));
		while (roster.size() < 9)
		{
			roster.add(PhantomManager.rollDpsRecruit(null));
		}
		final List<Member> joined = new ArrayList<>();
		for (PhantomManager.Recruit recruit : roster)
		{
			final int level = Math.max(1, Math.min(80, owner.getLevel() + Rnd.get(-ALLIED_LEVEL_SPREAD, ALLIED_LEVEL_SPREAD)));
			final Player npc = PhantomManager.getInstance().spawnPartyMember(recruitSpawnAnchor(owner), level, recruit.role, recruit.classId, recruit.race);
			if (npc == null)
			{
				continue; // the phantom limit (PhantomMaxCount) is reached
			}
			final Member member = new Member(npc, recruit.role);
			member.owner = owner;
			member.allied = group;
			member.pendingSince = System.currentTimeMillis();
			parkPanicButtons(member);
			PhantomPlaystyleEngine.parkAutoSkills(npc, member.play, recruit.role.name()); // the playstyle engine owns offensive casting, like any recruit
			_members.put(npc.getObjectId(), member);
			if (joinAlliedParty(member))
			{
				npc.setRunning();
				joined.add(member);
			}
			else
			{
				release(member, false);
			}
		}
		if (joined.size() < 2)
		{
			for (Member member : joined)
			{
				release(member, false);
			}
			closeAlliedGroup(owner, group);
			return "No allied party could be formed: the phantom limit (PhantomMaxCount) is reached.";
		}
		startTicking();
		LOGGER.info("Allied party " + group.number + " of " + joined.size() + " phantoms joined " + owner.getName() + "'s command channel");
		return null;
	}

	/**
	 * Puts a live living bot into an allied party of the player's, with the full recruited-member AI. Like
	 * {@link #joinFromTownFake(Player, Player, Consumer, BiPredicate)}, but into the allied party instead of the player's
	 * own one. When the member is released for any reason, {@code afterRelease} runs with where it was last seen.
	 * @return whether it joined; when not, it has already been released
	 */
	public boolean joinAlliedLiving(Player owner, Player member, AlliedGroup group, Consumer<Location> afterRelease, BiPredicate<Player, Player> travel)
	{
		if ((owner == null) || (member == null) || (group == null) || _members.containsKey(member.getObjectId()))
		{
			return false;
		}
		final PartyRole role = PhantomManager.roleForClass(member.getPlayerClass());
		final Member state = new Member(member, role);
		state.owner = owner;
		state.allied = group;
		state.pendingSince = System.currentTimeMillis();
		state.afterRelease = afterRelease;
		state.travel = travel;
		parkPanicButtons(state);
		PhantomPlaystyleEngine.parkAutoSkills(member, state.play, role.name());
		_members.put(member.getObjectId(), state);
		startTicking();
		if (joinAlliedParty(state))
		{
			return true;
		}
		release(state, false);
		return false;
	}

	/**
	 * Puts an allied member into its allied party and that party into the owner's command channel: the first member
	 * founds the party, the owner's party founds the channel when there is none. Also mends a member that fell out.
	 * @return whether the member is in its allied party, in the owner's channel
	 */
	private boolean joinAlliedParty(Member state)
	{
		final Player owner = state.owner;
		final Player npc = state.npc;
		final AlliedGroup group = state.allied;
		if ((owner == null) || (group == null) || !owner.isOnline() || !owner.isInParty() || !owner.getParty().isLeader(owner) || npc.isDead() || !alliedOpen(owner, group))
		{
			return false;
		}
		try
		{
			synchronized (group)
			{
				if (npc.isInParty() && (npc.getParty() != group.party))
				{
					leaveParty(npc);
				}
				if (!npc.isInParty())
				{
					final Party party = group.party;
					if ((party != null) && (party.getMemberCount() > 0) && (party.getLeader() != null) && (party.getLeader().getParty() == party))
					{
						if (party.getMemberCount() >= 9)
						{
							return false;
						}
						npc.joinParty(party);
					}
					else
					{
						npc.setParty(new Party(npc, PartyDistributionType.RANDOM)); // the party's first member (again) leads it
						group.party = npc.getParty();
					}
				}
				final Party ownerParty = owner.getParty();
				if (!ownerParty.isInCommandChannel())
				{
					if (!mayStartChannel(owner))
					{
						return false; // the retail rule is on and the player lost what let it form the channel
					}
					new CommandChannel(owner);
				}
				final CommandChannel channel = ownerParty.getCommandChannel();
				final Party party = group.party;
				if ((channel != null) && (party != null) && (party.getCommandChannel() != channel))
				{
					if (party.getCommandChannel() != null)
					{
						party.getCommandChannel().removeParty(party);
					}
					channel.addParty(party);
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(getClass().getSimpleName() + ": Failed to put " + npc.getName() + " into allied party " + group.number + ": " + e.getMessage());
			return false;
		}
		state.partied = true;
		state.following = true;
		state.assist = true;
		state.graceUntil = 0;
		ensureFollow(state);
		return isPartiedWith(state);
	}

	/**
	 * Sends allied parties home: their phantoms leave, their living bots go back to their own lives.
	 * @param owner the player
	 * @param number the allied party's number, or 0 for all of them
	 * @return what to tell the player when there was none, or {@code null}
	 */
	public String dismissAllied(Player owner, int number)
	{
		int dismissed = 0;
		for (AlliedGroup group : new ArrayList<>(alliedOf(owner)))
		{
			if ((number != 0) && (group.number != number))
			{
				continue;
			}
			for (Member member : new ArrayList<>(_members.values()))
			{
				if (member.allied == group)
				{
					release(member, false);
				}
			}
			closeAlliedGroup(owner, group);
			dismissed++;
		}
		if (dismissed > 0)
		{
			return null;
		}
		return (number == 0) ? "You have no allied parties." : ("You have no allied party " + number + ".");
	}

	/** @return one line per allied party of the player: its number, kind, size and leader */
	public List<String> alliedStatus(Player owner)
	{
		final List<String> lines = new ArrayList<>();
		for (AlliedGroup group : alliedOf(owner))
		{
			int count = 0;
			int dead = 0;
			for (Member member : _members.values())
			{
				if (member.allied == group)
				{
					count++;
					if (member.npc.isDead())
					{
						dead++;
					}
				}
			}
			final Party party = group.party;
			final Player leader = (party == null) ? null : party.getLeader();
			lines.add("Party " + group.number + " (" + (group.living ? "living bots" : "phantoms") + "): " + count + " members" + ((dead > 0) ? (", " + dead + " dead") : "") + ((leader == null) ? ", on their way" : (", led by " + leader.getName())));
		}
		return lines;
	}

	/**
	 * The player's orders about allied parties, typed in party chat (or sent by a panel button): "raid party" brings
	 * phantoms, "raid party living" living bots, "raid parties" lists them, "dismiss party N" and "dismiss raid parties"
	 * send them home.
	 * @return whether the line was one of these orders
	 */
	private boolean tryAlliedCommand(Player owner, String text)
	{
		final PhantomAlliedRules.Order order = PhantomAlliedRules.parse(text);
		if (order == null)
		{
			return false;
		}
		String reply;
		switch (order.kind())
		{
			case FORM_PHANTOMS:
			{
				reply = formAlliedPhantoms(owner);
				if (reply == null)
				{
					final List<AlliedGroup> groups = alliedOf(owner);
					reply = "Allied party " + groups.get(groups.size() - 1).number + " (phantoms) joined your command channel.";
				}
				break;
			}
			case FORM_LIVING:
			{
				reply = LivingPopulationManager.getInstance().formAlliedParty(owner);
				break;
			}
			case LIST:
			{
				final List<String> lines = alliedStatus(owner);
				reply = lines.isEmpty() ? "You have no allied parties. Say \"raid party\" for phantoms or \"raid party living\" for living bots." : String.join(" / ", lines);
				break;
			}
			case DISMISS_ONE:
			{
				reply = dismissAllied(owner, order.number());
				if (reply == null)
				{
					reply = "Allied party " + order.number() + " dismissed.";
				}
				break;
			}
			default:
			{
				reply = dismissAllied(owner, 0);
				if (reply == null)
				{
					reply = "Allied parties dismissed.";
				}
				break;
			}
		}
		if ((reply != null) && !reply.isEmpty())
		{
			owner.sendMessage("[Raid] " + reply);
		}
		return true;
	}

	/** @return the party whose heals, party buffs and resurrection this member serves: its allied party, else its owner's */
	private static Party homeParty(Member state)
	{
		if (state.allied != null)
		{
			return state.npc.getParty();
		}
		return (state.owner == null) ? null : state.owner.getParty();
	}

	/** @return the player whose party this member's party-wide support covers: itself in an allied party, else its owner */
	private static Player partyAnchor(Member state)
	{
		return (state.allied != null) ? state.npc : state.owner;
	}

	/** @return every player of the owner's command channel, else of its party, else the owner alone */
	private static List<Player> channelPlayers(Player owner)
	{
		if ((owner == null) || !owner.isInParty())
		{
			return (owner == null) ? List.of() : List.of(owner);
		}
		final CommandChannel channel = owner.getParty().getCommandChannel();
		return (channel != null) ? channel.getMembers() : owner.getParty().getMembers();
	}

	// ===== Invite (called by RequestJoinParty) =====

	/** @return {@code true} if the player is a recruited member waiting on / serving an invite from this manager. */
	public boolean isRecruit(Player player)
	{
		return (player != null) && _members.containsKey(player.getObjectId());
	}

	/**
	 * Called by RequestOustPartyMember just before a leader kicks someone from the party window. A recruit kicked this way is
	 * let go on its next tick instead of being put back into the party.
	 * @param leader the party leader who kicked (the recruit's owner, or the leader of the party it is in)
	 * @param name the name of the kicked member
	 */
	public void onExpelled(Player leader, String name)
	{
		if ((leader == null) || (name == null))
		{
			return;
		}
		for (Member m : _members.values())
		{
			if (name.equalsIgnoreCase(m.npc.getName()) && ((m.owner == leader) || (leader.isInParty() && (m.npc.getParty() == leader.getParty()))))
			{
				m.expelled = true;
				LOGGER.info("Recruit " + m.npc.getName() + " was kicked from " + leader.getName() + "'s party");
			}
		}
	}

	/**
	 * Recruit-only AutoPlay handoff: let the party tick handle downtime before another mob is selected, and keep the
	 * scanner off a member the PvP tick is driving. A free-hunting member keeps AutoPlay running (monster target mode),
	 * so without this the scanner dropped the player target for the nearest monster every pass while the PvP tick put
	 * the player back, and the member ran back and forth between the two (FPC-279).
	 */
	public boolean deferFreeHuntScan(Player player)
	{
		final Member state = _members.get(player.getObjectId());
		if (state == null)
		{
			return false;
		}
		if (PhantomManager.getInstance().isPvpEngaged(player))
		{
			return true; // the PvP engagement owns its target until it ends
		}
		if (state.assist || state.holding || !state.partied || (state.owner == null) || _camps.containsKey(state.owner.getObjectId()))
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

	/**
	 * @param member a recruited phantom
	 * @return the human that recruited {@code member} and is currently partied with it, or {@code null} if the
	 *         phantom isn't a recruit or hasn't been bound into an owner's party yet. Used to re-attribute a
	 *         phantom's quest kill credit to its owner, so partied AI don't have to be denied the last hit.
	 */
	public Player getRecruitOwner(Player member)
	{
		final Member state = (member != null) ? _members.get(member.getObjectId()) : null;
		return ((state != null) && state.partied && !state.livingParty) ? state.owner : null; // a living leader is no player to credit
	}

	/**
	 * Binds a recruited member into the inviting player's party (a clientless phantom can't answer the invite
	 * dialog, so accept it server-side). Called by {@code RequestJoinParty}.
	 * @return {@code true} if the member joined
	 */
	public boolean onInvited(Player owner, Player member)
	{
		final Member state = _members.get(member.getObjectId());
		if ((state == null) || (owner == null) || member.isDead())
		{
			LOGGER.info("Recruit invite refused: " + (member == null ? "?" : member.getName()) + (state == null ? " is not a recruit any more" : (owner == null ? " has no inviter" : " is dead")));
			return false;
		}
		if (member.isInParty())
		{
			if (state.partied && isPartiedWith(state))
			{
				LOGGER.info("Recruit invite ignored: " + member.getName() + " is already in " + owner.getName() + "'s party");
				return false;
			}
			// A recruit that is still waiting for its invite is in no party. A party flag on it is left over from something else, so clear it.
			LOGGER.info("Recruit " + member.getName() + " had a stale party flag (not partied yet); clearing it before the invite from " + owner.getName());
			leaveParty(member);
		}
		try
		{
			// A party the inviter is in that has only the inviter left is a leftover (a party ends at one member): drop it and start fresh.
			if (owner.isInParty() && (owner.getParty().getMemberCount() <= 1))
			{
				LOGGER.info("Inviter " + owner.getName() + " had a stale one-member party; clearing it before the recruit joins");
				leaveParty(owner);
			}
			// Only a solo player or the party leader can add someone, never past the size cap (FPC-110). The invite
			// packet checks this for real players; a clientless member is joined here, so it is checked again.
			if (owner.isInParty() && !TownFakeInviteRules.mayAddMember(true, owner.getParty().isLeader(owner), owner.getParty().getMemberCount()))
			{
				LOGGER.info("Recruit invite refused: " + owner.getName() + " is in a party " + (owner.getParty().isLeader(owner) ? "that is full" : "he does not lead") + " (" + owner.getParty().getMemberCount() + " members)");
				return false;
			}
			if (!owner.isInParty())
			{
				final PartyDistributionType type = (owner.getPartyDistributionType() != null) ? owner.getPartyDistributionType() : PartyDistributionType.FINDERS_KEEPERS;
				owner.setParty(new Party(owner, type));
			}
			member.joinParty(owner.getParty());
		}
		catch (Exception e)
		{
			LOGGER.warning(getClass().getSimpleName() + ": Failed to party recruit " + member.getName() + ": " + e.getMessage());
			return false;
		}
		state.owner = owner;
		state.partied = true;
		state.following = true;
		state.assist = true;
		state.graceUntil = 0;
		ensureFollow(state);
		speakEvent(state, false, //
			owner.getName() + " just invited you and you're now in their party as the " + state.role.name().toLowerCase() //
				+ ". React in one line: you're ready to hunt" //
				+ (state.isSupport() ? ", you'll keep everyone healed and buffed." : "; mention they can tell you to 'attack freely' to let you hunt on your own."), //
			"in, " + (state.isSupport() ? "i'll keep us up" : "i'll assist you - say 'attack freely' to let me hunt"));
		emote(state, SOCIAL_GREETING, 600 + Rnd.get(900)); // a little hello wave on joining
		startTicking();
		return true;
	}

	/**
	 * Adopts a live befriended regular into the inviter's party with the full recruited-member AI (follow,
	 * assist, heals/buffs/res for supports, raid logic, chat commands). Called by {@code RequestJoinParty}
	 * when a player party-invites one of their phantom friends. When the party ends the normal release path
	 * stores the friend's row and PhantomManager's ensure pass respawns it idle next to its owner.
	 * @return {@code true} if the friend joined
	 */
	public boolean onInvitedFriend(Player owner, Player friend)
	{
		if ((owner == null) || (friend == null) || friend.isDead() || friend.isInParty())
		{
			return false;
		}
		if (!_members.containsKey(friend.getObjectId()))
		{
			final PartyRole role = PhantomManager.getInstance().adoptFriendForParty(friend);
			if (role == null)
			{
				return false;
			}
			final Member member = new Member(friend, role);
			member.owner = owner;
			member.pendingSince = System.currentTimeMillis();
			parkPanicButtons(member);
			PhantomPlaystyleEngine.parkAutoSkills(friend, member.play, role.name()); // restored by restoreAutoSkills when the friend is released
			_members.put(friend.getObjectId(), member);
		}
		return onInvited(owner, friend);
	}

	/**
	 * Binds a town fake that agreed to party (and was just spawned as a phantom with its identity) into the inviting
	 * player's party, with the full recruited-member AI. Called when the player's invite reaches a town fake. When the
	 * member is released for any reason, {@code afterRelease} runs with where it was last seen, so the town fake comes
	 * back; if joining fails it is released at once, which brings the fake back too.
	 * @return {@code true} if the member joined
	 */
	public boolean joinFromTownFake(Player owner, Player member, Consumer<Location> afterRelease)
	{
		return joinFromTownFake(owner, member, afterRelease, null);
	}

	/**
	 * Like {@link #joinFromTownFake(Player, Player, Consumer)}, for a member that travels to its owner its own way while
	 * far (see {@code Member.travel}): a Living Population bot that joined from across the map.
	 * @param travel true while the member is still on its way; the party behavior stands aside meanwhile
	 * @return {@code true} if the member joined
	 */
	public boolean joinFromTownFake(Player owner, Player member, Consumer<Location> afterRelease, BiPredicate<Player, Player> travel)
	{
		if ((owner == null) || (member == null))
		{
			return false;
		}
		final PartyRole role = PhantomManager.roleForClass(member.getPlayerClass());
		final Member state = new Member(member, role);
		state.owner = owner;
		state.pendingSince = System.currentTimeMillis();
		state.afterRelease = afterRelease;
		state.travel = travel;
		parkPanicButtons(state);
		PhantomPlaystyleEngine.parkAutoSkills(member, state.play, role.name()); // the playstyle engine owns offensive casting, like any recruit
		_members.put(member.getObjectId(), state);
		startTicking();
		if (onInvited(owner, member))
		{
			return true;
		}
		release(state, false);
		return false;
	}

	/**
	 * Runs this party AI for a hot Living Population bot in a party of living bots, the living leader as its owner (it is
	 * already in the leader's game party; see {@link PhantomManager#livingPartyAi}). The leader keeps its own hunter logic
	 * and waits for its members like an autopilot leader. Nothing is said in chat (no player hears it). On release the bot
	 * goes back to its own life and {@code afterRelease} runs. Calling it again with a new leader moves the bot over.
	 * @return whether the party AI drives the bot now
	 */
	public boolean joinLivingBotParty(Player leader, Player member, Runnable afterRelease)
	{
		synchronized (member)
		{
			return joinLivingBotPartyLocked(leader, member, afterRelease);
		}
	}

	private boolean joinLivingBotPartyLocked(Player leader, Player member, Runnable afterRelease)
	{
		final Member existing = _members.get(member.getObjectId());
		if (existing != null)
		{
			if (existing.livingParty)
			{
				existing.owner = leader; // the party's leader changed
			}
			return existing.livingParty;
		}
		if (!member.isInParty() || (member.getParty() != leader.getParty()) || PhantomManager.getInstance().isRecruited(member))
		{
			return false; // a player's recruit (taken between the sync's look and now) stays the player's
		}
		if (member.calculateDistance2D(leader) > CATCHUP_TP_RANGE)
		{
			return false; // not on the leader yet: the follow would teleport it there for free; it walks in on its own first
		}
		Member state = null;
		try
		{
			final PartyRole role = PhantomManager.getInstance().adoptFriendForParty(member);
			if (role == null)
			{
				return false;
			}
			state = new Member(member, role);
			state.owner = leader;
			state.partied = true;
			state.livingParty = true;
			state.afterRelease = lastSeen -> afterRelease.run();
			parkPanicButtons(state);
			PhantomPlaystyleEngine.parkAutoSkills(member, state.play, role.name()); // the playstyle engine owns offensive casting, like any recruit
			_members.put(member.getObjectId(), state);
		}
		catch (Exception e)
		{
			// Half adopted: undo it the way a release does, so the bot goes back to its own hunt instead of standing idle.
			LOGGER.log(Level.WARNING, "PhantomPartyManager: could not hand " + member.getName() + " to its living party's AI", e);
			if (state != null)
			{
				restoreAutoSkills(state);
			}
			PhantomManager.getInstance().despawnRecruit(member);
			afterRelease.run();
			return false;
		}
		ensureFollow(state);
		startTicking();
		return true;
	}

	/** Lets a living bot out of its living party's AI at once (it is cooling, or a player's invite takes it). */
	public void leaveLivingBotParty(Player member)
	{
		final Member state = _members.get(member.getObjectId());
		if ((state != null) && state.livingParty)
		{
			release(state, false);
		}
	}

	/**
	 * Binds a party companion (a real player's own character that {@link PhantomManager#addCompanion} just brought into
	 * the world) into the owner's party with the full recruited-member AI. Same path as a town fake, with nothing to
	 * restore afterwards: the release despawns it, and PhantomManager saves it instead of deleting it.
	 * @return {@code true} if the companion joined; if not, it has already been released
	 */
	public boolean joinCompanion(Player owner, Player companion)
	{
		return joinFromTownFake(owner, companion, null);
	}

	// ===== Commands (whisper + party chat, called from chat handlers) =====

	/** Handles a whisper to a recruited member; a deterministic command, else a natural brain reply. */
	public String handleWhisper(Player owner, Player member, String message)
	{
		final Member state = _members.get(member.getObjectId());
		if ((state == null) || (owner == null) || (message == null) || state.livingParty)
		{
			return null; // a living party's member takes no orders: it is no player's recruit
		}
		if (!tryCommand(state, owner, message, true)) // a whisper is always addressed to this one member
		{
			askBrainAsync(state, owner, message); // free-form -> natural reply (brain), canned nudge if offline
		}
		return null;
	}

	/**
	 * A party-chat line drives the whole party: deterministic commands ("assist", "follow", "go to X") apply to
	 * every recruited member at once. Free-form chatter gets a reply from just ONE member, so a full party doesn't
	 * all answer the same line at once.
	 */
	public void handlePartyChat(Player speaker, String message)
	{
		if ((speaker == null) || (message == null) || !speaker.isInParty())
		{
			return;
		}
		final String lower = message.toLowerCase();
		if (tryAlliedCommand(speaker, lower.trim()))
		{
			return; // an allied party order (FPC-475), answered by the server
		}
		final List<Member> mine = new ArrayList<>();
		final List<Member> named = new ArrayList<>();
		for (Player member : speaker.getParty().getMembers())
		{
			final Member state = _members.get(member.getObjectId());
			if ((state == null) || (state.owner != speaker))
			{
				continue;
			}
			mine.add(state);
			if (lower.contains(state.npc.getName().toLowerCase()))
			{
				named.add(state);
			}
		}
		for (Member state : _members.values())
		{
			// The allied parties in the speaker's command channel take its orders too (FPC-475).
			if ((state.allied != null) && (state.owner == speaker) && state.partied && isPartiedWith(state))
			{
				mine.add(state);
				if (lower.contains(state.npc.getName().toLowerCase()))
				{
					named.add(state);
				}
			}
		}
		if (mine.isEmpty())
		{
			return;
		}
		// Address one member by name and only that member reacts; otherwise the line drives the whole party.
		final boolean addressed = !named.isEmpty();
		final List<Member> targets = addressed ? named : mine;
		boolean matched = false;
		if (tryPartyCommand(speaker, message))
		{
			matched = true;
		}
		if (!matched)
		{
			for (Member state : targets)
			{
				if (tryCommand(state, speaker, message, addressed))
				{
					matched = true;
				}
			}
		}
		if (matched)
		{
			return;
		}
		// A request for a class-EXCLUSIVE ability (songs -> SINGER, dances -> DANCER) must only draw a reaction from
		// the class that can actually do it: a buffer should never pipe up "i don't sing". So restrict the free-form
		// reply pool to that class, and if the party has nobody of it, stay silent (nobody reacts) rather than have a
		// wrong-class member answer. (When a capable member is present the deterministic song/dance path above usually
		// handled it already; this catches phrasings that miss that trigger.)
		final PartyRole onlyRole = classExclusiveRequestRole(lower);
		if (onlyRole != null)
		{
			final List<Member> capable = new ArrayList<>();
			for (Member state : (named.isEmpty() ? mine : named))
			{
				if (state.role == onlyRole)
				{
					capable.add(state);
				}
			}
			if (capable.isEmpty())
			{
				return; // nobody in the party can do it - no wrong-class member reacts
			}
			if (named.isEmpty())
			{
				askBrainAsync(capable.get(Rnd.get(capable.size())), speaker, message);
			}
			else
			{
				for (Member state : capable)
				{
					askBrainAsync(state, speaker, message);
				}
			}
			return;
		}
		// Free-form chatter: named members each answer; if nobody was named, one member replies so a full party
		// doesn't all talk over each other.
		if (!named.isEmpty())
		{
			for (Member state : named)
			{
				askBrainAsync(state, speaker, message);
			}
		}
		else
		{
			askBrainAsync(mine.get(Rnd.get(mine.size())), speaker, message);
		}
	}

	/**
	 * @return the role that ALONE should react to a class-exclusive ability request in {@code lower} (SINGER for a
	 *         song request, DANCER for a dance request), or {@code null} if the line asks for nothing class-exclusive.
	 *         Uses the same conservative tokens as the deterministic song/dance triggers so ordinary chat ("using",
	 *         "losing") isn't mistaken for a request.
	 */
	private static PartyRole classExclusiveRequestRole(String lower)
	{
		if (containsAny(lower, "song", "sing pls", "sing please"))
		{
			return PartyRole.SINGER;
		}
		if (containsAny(lower, "dance"))
		{
			return PartyRole.DANCER;
		}
		return null;
	}

	/**
	 * Deterministic parser of commands to the entire party
	 *
	 * @return {@code true} if the line matched a known command (and was acted on); {@code false} for free-form
	 *         text the caller should route the call to each party member
	 */
	private boolean tryPartyCommand(Player owner, String message)
	{
		if (!owner.isInParty())
		{
			return false;
		}

		final String text = message.toLowerCase().trim();

		if (containsAny(text, "party return loot", "party hand over loot"))
		{
			final List<Member> withLoot = _members.values().stream()
					.filter(member -> member.owner == owner && member.lootingSessionItems != null && !member.lootingSessionItems.isEmpty())
					.collect(Collectors.toList());
			if (withLoot.isEmpty()) {
				return false;
			}
			// first trade can and should be started eagerly
			_lootQueues.start(owner.getObjectId(), withLoot);
			startNextTrade(owner);
			return true;
		}

		return false;
	}

	/**
	 * Deterministic group-command parser shared by whisper and party chat (works with the brain offline).
	 * @param addressed {@code true} if this member was specifically addressed (whispered to, or named in the party
	 *            line) - required for the "make you the puller" order so a bare party-wide "pull" doesn't hit everyone
	 * @return {@code true} if the line matched a known command (and was acted on); {@code false} for free-form
	 *         text the caller should route to the brain
	 */
	private boolean tryCommand(Member state, Player owner, String message, boolean addressed)
	{
		final String text = message.toLowerCase().trim();
		final PhantomPartyCommandRules.Order combatOrder = PhantomPartyCommandRules.classify(text);
		// Negative combat instructions must win before follow, camp, weapon changes or another mode can resume assist.
		if (combatOrder == PhantomPartyCommandRules.Order.STOP)
		{
			stopCombat(state, owner, containsAny(text, "stay", "wait here", "hold", "halt"));
			return true;
		}

		// "move" / "make way" / "let me pass": a member standing in the leader's way steps off the leader's walking line
		// so the leader can get past, then follows from that side. Members far away (travelling, pulling) stay put.
		if (PhantomMoveAside.isRequest(text))
		{
			if (state.npc.calculateDistance2D(owner) <= PhantomMoveAside.RANGE)
			{
				afterHumanDelay(state, () -> stepAside(state, owner));
				deliver(state, MOVE_ASIDE_REPLIES[Rnd.get(MOVE_ASIDE_REPLIES.length)]);
			}
			return true;
		}

		// On-demand Recharge ("recharge" / "recharge <name>"): only a member that actually knows Recharge (an Elder /
		// Shillien Elder) answers. It then keeps refilling the target's MP every tick until the target is full or the
		// leader says stop - an explicit order, so it ignores the role/threshold filter the automatic battery uses and
		// will even top a class the auto-scan skips (a warsmith, a not-yet-drained mage). Handled before the buff-by-name
		// path so "recharge" is never mistaken for a buff request.
		if (state.npc.getKnownSkill(RECHARGE_ID) != null)
		{
			if (containsAny(text, "stop recharge", "stop charging", "stop the recharge", "enough recharge", "stop mp"))
			{
				if (state.rechargeTarget != null)
				{
					state.rechargeTarget = null;
					deliver(state, "ok, stopping");
				}
				return true;
			}
			if (containsWord(text, "recharge"))
			{
				final Player named = findPartyMemberByName(state, text);
				final Player target = (named != null) ? named : owner;
				if (target.getKnownSkill(RECHARGE_ID) != null)
				{
					deliver(state, (target == owner) ? "you already have recharge yourself" : target.getName() + " has recharge already");
				}
				else
				{
					state.rechargeTarget = target;
					deliver(state, "recharging " + ((target == owner) ? "you" : target.getName()) + " till full - say stop recharge to end");
				}
				return true;
			}
		}

		// Knight cubics ("viper cubic", "swap life for storm cubic", "drop the viper cubic", "cubics?"): only a member
		// that knows a cubic summon answers. Checked early so "stop"/"dismiss" in a cubic order is never read as the
		// hold or disband command.
		if (text.contains("cubic") && (coreOrFirstCubic(state.npc) != 0))
		{
			handleCubicOrder(state, text, addressed);
			return true;
		}

		// Summon Friend ("summon me", "summon <name>"): only a member that knows it (Elemental Summoner / Master) answers.
		if ((state.npc.getKnownSkill(PhantomServitorRules.SUMMON_FRIEND) != null) && PhantomServitorRules.isSummonCancellation(text))
		{
			state.summonFor = null;
			if (state.npc.isCastingNow() && (state.npc.getLastSkillCast() != null) && (state.npc.getLastSkillCast().getId() == PhantomServitorRules.SUMMON_FRIEND))
			{
				state.npc.abortCast();
			}
			deliver(state, "ok, cancelling the summon");
			return true;
		}
		if ((state.npc.getKnownSkill(PhantomServitorRules.SUMMON_FRIEND) != null) && PhantomServitorRules.isSummonRequest(text))
		{
			handleSummonRequest(state, owner, text);
			return true;
		}

		// Weapon switching ("switch to polearm", "use your blunt", "switch back", "weapons?"): a member of a
		// multi-weapon line carries a spare (PhantomWeaponSets), e.g. a dwarf takes out its polearm to hit several adds.
		// Members with one weapon stay quiet unless named, so a party-wide order draws no refusals.
		final String weaponReply = PhantomWeaponSets.order(state.npc, text, addressed);
		if (weaponReply != null)
		{
			deliver(state, weaponReply);
			return true;
		}

		// A specific buff by name ("give me might", "ww pls") - checked first so "give me"/"gimme" aren't eaten by
		// the grace ("brb") matcher. Grant it if the buffer knows it, else say it doesn't have it.
		if (state.isSupport())
		{
			final String requested = PhantomBuffs.requestedBuff(text);
			if (requested != null)
			{
				final Skill known = PhantomBuffs.findKnown(knownBuffs(state), requested);
				if (known != null)
				{
					// Long-reuse buffs (e.g. Chant of Victory, 20 min) would otherwise be dropped silently by the
					// cast tick while on cooldown. Acknowledge the remaining time instead of accepting the order.
					if (state.npc.isSkillDisabled(known))
					{
						final long remainingMs = state.npc.getSkillRemainingReuseTime(known.getReuseHashCode());
						if (remainingMs > 0)
						{
							final long remainingMin = (remainingMs + 59999) / 60000; // round up to whole minutes
							deliver(state, known.getName().toLowerCase() + " is on cooldown, ~" + remainingMin + " min left");
						}
						else
						{
							deliver(state, known.getName().toLowerCase() + " is on cooldown");
						}
						return true;
					}
					// Some chants (Chant of Victory eats 40 Spirit Ore) need a reagent; say so rather than failing silently.
					if (!PhantomBuffs.canAffordReagent(state.npc, known))
					{
						deliver(state, "i'm out of reagents for " + known.getName().toLowerCase());
						return true;
					}
					// "<buff> on me" / "<buff> on <member>": a named party member is the target, else the leader.
					final Player named = findPartyMemberByName(state, text);
					final Player target = (named != null) ? named : state.owner;
					state.pendingBuff = known;
					state.pendingBuffTarget = target;
					deliver(state, "sure, " + known.getName().toLowerCase() + ((target == state.owner) ? "" : " on " + target.getName()));
				}
				else
				{
					deliver(state, "i don't have " + requested);
				}
				return true;
			}
		}

		// On-demand SPECIFIC song/dance by name ("sing song of wind", "dance of fire pls", "give me fury"): cast that
		// exact one next tick, even if it's outside the auto rotation (e.g. Dance of Medusa). Checked BEFORE the
		// generic "sing"/"dance" trigger below so a named request casts that one song, not the whole rotation. It
		// resolves against the member's own learned skills, so a singer only answers song names and a dancer dances.
		if ((state.role == PartyRole.SINGER) || (state.role == PartyRole.DANCER))
		{
			final Skill namedSong = requestedSong(state.npc, text);
			if (namedSong != null)
			{
				state.pendingSong = namedSong;
				deliver(state, ((state.role == PartyRole.SINGER) ? "singing " : "dancing ") + namedSong.getName().toLowerCase());
				return true;
			}
		}

		// On-demand songs/dances: out of combat a SINGER/DANCER only performs when asked (in a fight it runs the
		// rotation on its own). "songs pls" reaches the singer, "dance" the dancer, "songs and dances" both.
		// ("song" not "sing" for the singer - a bare "sing" substring also matches "using"/"losing" in casual chat.)
		if (((state.role == PartyRole.SINGER) && containsAny(text, "song", "sing pls", "sing please")) //
			|| ((state.role == PartyRole.DANCER) && containsAny(text, "dance")))
		{
			state.songsRequested = true;
			deliver(state, (state.role == PartyRole.SINGER) ? "singing" : "dancing");
			return true;
		}

		if (((state.role == PartyRole.BOUNTY_HUNTER) && containsAny(text, "spoil on assist")))
        {
			stopCamp(owner);
			setFree(state, false);
			state.following = true;
			deliver(state, "got you boss, spoiling your targets!");
			return true;
		}

		// Raid pull control. Against a raid the party HOLDS until the tank initiates (see combatTick); these orders
		// drive that. Only the tank acknowledges out loud so a full party doesn't chatter over each other.
		// "tank attack" - order the tank to pull the boss; the rest follow once it has aggro.
		if (combatOrder == PhantomPartyCommandRules.Order.TANK_ATTACK)
		{
			if (actsAsTank(state))
			{
				state.pullOrdered = true;
				state.pullSince = System.currentTimeMillis();
				deliver(state, "pulling - hold dps till i have aggro");
				dbg("ORDER 'tank attack' -> TANK '" + state.npc.getName() + "' pullOrdered (party of '" + owner.getName() + "')");
			}
			resumeAttackOrder(state);
			return true;
		}
		// "all attack" - everyone engages the current raid right now (skip the tank-initiate).
		if (combatOrder == PhantomPartyCommandRules.Order.ALL_ATTACK)
		{
			_released.add(owner.getObjectId());
			_releasedRaidTargets.removeIf(key -> raidOwnerId(key) == owner.getObjectId());
			dbg("ORDER 'all attack' -> party of '" + owner.getName() + "' released (all members may engage the raid)");
			resumeAttackOrder(state);
			if (actsAsTank(state))
			{
				state.pullOrdered = true;
				state.pullSince = System.currentTimeMillis();
				deliver(state, "all in!");
			}
			return true;
		}
		// "hold fire" - re-engage the hold (stop feeding the raid, wait for the tank).
		if (combatOrder == PhantomPartyCommandRules.Order.HOLD_FIRE)
		{
			clearRaidRelease(owner);
			state.pullOrdered = false;
			state.rescueHold.block(engagedRaids(state).stream().map(Monster::getObjectId).toList());
			if (actsAsTank(state))
			{
				deliver(state, "holding");
			}
			return true;
		}

		// "engage" - one order for "go on my target". On a raid boss or minion it is "tank attack": the tank pulls and
		// the rest join once it holds the target (the existing per-target release). With no tank the party is told so
		// instead of walking in; "all attack" stays the deliberate way to go in without one. On a normal mob it is assist.
		if (combatOrder == PhantomPartyCommandRules.Order.ENGAGE)
		{
			final boolean voice = addressed || (state == partyVoice(owner)); // one answer per order, not one per member
			final WorldObject t = owner.getTarget();
			if (!(t instanceof Monster mob) || mob.isDead() || PhantomManager.isPhantomForbiddenTarget(mob))
			{
				if (voice)
				{
					deliver(state, "engage what? target it first"); // nothing changes: stop, hold and camp stay as they were
				}
				return true;
			}
			stopCamp(owner);
			state.following = true;
			setFree(state, false);
			if (!mob.isRaid() && !mob.isRaidMinion())
			{
				if (voice)
				{
					deliver(state, "on it");
				}
				return true;
			}
			// Tank-first again even after an earlier "all attack", and an earlier "hold fire" no longer blocks the tank.
			clearRaidRelease(owner);
			state.rescueHold.clear();
			if (actsAsTank(state))
			{
				state.pullOrdered = true;
				state.pullSince = System.currentTimeMillis();
				deliver(state, "pulling - dps once i have aggro");
				dbg("ORDER 'engage' -> TANK '" + state.npc.getName() + "' pullOrdered (party of '" + owner.getName() + "')");
			}
			else if (voice)
			{
				deliver(state, (humanRaidTank(state) != null) ? "your pull, we go in once you have it" : "no tank with us. say all attack to go in, or we go in on our own if it is already fighting");
			}
			return true;
		}

		// ===== Camp-and-pull =====
		// Break camp / stop pulling first - these phrases contain "camp"/"pull", so they must match before the
		// generic "camp"/"pull" starters below.
		if (containsAny(text, "break camp", "leave camp", "stop camp", "decamp", "no more camp", "stop camping", "move out"))
		{
			if (stopCamp(owner))
			{
				deliver(state, "breaking camp");
			}
			return true;
		}
		if (containsAny(text, "stop pull", "stop pulling", "no more pull", "hold pull", "quit pull", "stop fetching"))
		{
			final Camp camp = _camps.get(owner.getObjectId());
			if (camp != null)
			{
				camp.pullerId = 0; // stay camped, just stop fetching (fight only what wanders in)
			}
			deliver(state, "ok, no more pulls");
			return true;
		}
		// "<name> pull [N]" - make this member the puller. Only when this member was specifically addressed (whisper or
		// named in the party line), so a bare party-wide "pull" doesn't turn all eight into pullers at once.
		if (addressed && containsWord(text, "pull") && !containsAny(text, "dont pull", "don't pull", "pull it", "pull the boss", "pull boss"))
		{
			startCampPuller(state, parsePullSize(text));
			return true;
		}
		// "camp here" / "make camp" - plant a fixed camp at the leader's spot; the party holds and fights only what's
		// brought in. Matched on explicit phrases (not the bare word "camp"), so "go to abandoned camp" still travels.
		if (text.equals("camp") || containsAny(text, "camp here", "camp up", "set up camp", "make camp", "lets camp", "let's camp", "set up here", "hold this spot", "set camp"))
		{
			if (startCamp(owner))
			{
				deliver(state, "camping here");
			}
			return true;
		}

		// Free-hunt vs assist toggle.
		if (combatOrder == PhantomPartyCommandRules.Order.FREE_HUNT)
		{
			stopCamp(owner); // a movement/targeting order breaks camp
			setFree(state, true);
			deliver(state, "k, hunting on my own");
			return true;
		}
		if (combatOrder == PhantomPartyCommandRules.Order.ASSIST)
		{
			stopCamp(owner);
			setFree(state, false);
			state.following = true;
			deliver(state, "k, assisting you");
			return true;
		}

		// Sit on demand: "sit", "sit down", "take a seat". The member sits now and stays down (even at full HP/MP)
		// until "up"/"stand", "follow" or an attack order, or until something attacks it or the leader walks off.
		if ((SIT_ORDER.matcher(text).find() || containsAny(text, "take a seat", "rest up")) && !containsAny(text, "don't sit", "dont sit", "do not sit", "no sit", "stop sit"))
		{
			state.sitOrdered = true;
			state.restToFull = true;
			state.noSitUntil = 0;
			afterHumanDelay(state, () ->
			{
				final Player npc = state.npc;
				if (!npc.isSitting() && !underAttack(npc) && !raidEngaged(state) && !npc.isCastingNow())
				{
					npc.abortAttack();
					npc.getAI().clientStopMoving(null);
					npc.getAI().setIntention(Intention.IDLE);
					npc.sitDown(false);
				}
			});
			deliver(state, "sitting");
			return true;
		}

		// Stand up on demand (interrupts an MP rest): "stand", "stand up", "get up", "up", "on your feet".
		if (containsAny(text, "stand up", "stand", "get up", "on your feet", "feet") || text.equals("up") || text.equals("up!"))
		{
			state.sitOrdered = false;
			state.restToFull = false;
			state.noSitUntil = System.currentTimeMillis() + STAND_SUPPRESS; // don't pop straight back down
			afterHumanDelay(state, () ->
			{
				if (state.npc.isSitting())
				{
					state.npc.standUp();
				}
			});
			deliver(state, "up");
			return true;
		}

		// Follow / hold.
		if (containsAny(text, "follow", "come with", "on me", "regroup", "gather", "stack", "stick with"))
		{
			stopCamp(owner); // "follow" breaks camp - the party moves with the leader again
			state.following = true;
			setFree(state, false); // "follow" also leaves free-hunt - without this the member said "coming" but kept attacking
			// "follow" gets a resting member up at once, even if it is not full yet or the leader is still sitting.
			state.noSitUntil = System.currentTimeMillis() + STAND_SUPPRESS;
			afterHumanDelay(state, () ->
			{
				final Player npc = state.npc;
				standIfSitting(npc);
				if (npc.isAttackingNow() || npc.isInCombat())
				{
					npc.abortAttack();
					npc.setTarget(null); // drop the mob too, or AutoUse keeps casting at it mid-follow
				}
				ensureFollow(state);
			});
			deliver(state, "coming");
			return true;
		}
		// "stop" - drop the fight and any raid go-in order but keep following the leader. A line that also says
		// hold/stay/wait here/halt goes to the hold below instead, so "stop and hold" still stands still. A stopped
		// member does not assist the leader's target again until a new order (assist, follow, engage, attack freely, camp).
		if (containsAny(text, "stop") && !containsAny(text, "stay", "wait here", "hold", "halt"))
		{
			stopCombat(state, owner, false);
			return true;
		}
		if (containsAny(text, "stay", "wait here", "hold", "halt"))
		{
			stopCombat(state, owner, true);
			return true;
		}

		// Grace.
		if (containsAny(text, "brb", "be right back", "give me", "gimme", "afk", "one sec", "1 sec", "moment"))
		{
			state.graceUntil = System.currentTimeMillis() + BRB_GRACE;
			deliver(state, "np");
			return true;
		}

		// Disband / dismiss.
		if (containsAny(text, "disband", "leave party", "leave the party", "dismiss", "you can go", "thanks bye", "thx bye", "bye", "gl hf"))
		{
			deliver(state, "gl hf o/");
			emote(state, SOCIAL_BOW, 400); // a parting bow before leaving
			ThreadPool.schedule(() -> release(state, true), 1800);
			return true;
		}

		// Status.
		if (containsAny(text, "status", "hp?", "mp?", "you ok", "u ok"))
		{
			deliver(state, "hp " + state.npc.getCurrentHpPercent() + "% / mp " + state.npc.getCurrentMpPercent() + "%");
			return true;
		}

		if (containsAny(text, "return loot", "hand over loot", "hand over loot"))
		{
			Map<Integer, Integer> spoils = state.lootingSessionItems;
			if (spoils == null || spoils.isEmpty()) {
				deliver(state, "nothing to hand over yet, how about a few more mobs then?");
				return true;
			}
			if (addressed && state.tradingState == LootHandoverRules.State.NOT_TRADING)
			{
				_lootQueues.start(owner.getObjectId(), List.of(state));
				deliver(state, "here's your loot mate, have fun with it!");
				startNextTrade(owner);
			}
			return true;
		}

		// Support on-demand orders actually do the thing now (not just acknowledge).
		if (state.isSupport())
		{
			// "buff all / everyone / the party": fully (re)buff every living party member, one buff per tick.
			if (containsAny(text, "buff all", "buff everyone", "buff every", "buff the party", "buff party", "buff us all", "buff whole party", "full buff all", "fully buff"))
			{
				startRebuff(state, partyTargets(state));
				deliver(state, "buffing everyone");
				return true;
			}
			// "buff <name>": fully buff one named party member (e.g. the tank by name).
			final Player named = findPartyMemberByName(state, text);
			if ((named != null) && text.contains("buff"))
			{
				startRebuff(state, new ArrayList<>(List.of(named)));
				deliver(state, "buffing " + named.getName());
				return true;
			}
			// Group phrasings ("rebuff", "buff us") recast the WHOLE party's kits, not just the leader's - a real
			// buffer asked to "rebuff" tops up everyone. "buff me" stays leader-only (see below).
			if (!text.contains("buff me") && containsAny(text, "rebuff", "buff us", "rebuf"))
			{
				startRebuff(state, partyTargets(state));
				deliver(state, "rebuffing everyone");
				return true;
			}
			if (containsAny(text, "buff me", "buff", "rebuf"))
			{
				startRebuff(state, new ArrayList<>(List.of(state.owner))); // recast the leader's whole kit over the next ticks
				deliver(state, "rebuffing");
				return true;
			}
			if (containsAny(text, "heal me", "heal us", "heal", "hp"))
			{
				state.healNow = true; // heal the leader once even if not hurt
				deliver(state, "healing you");
				return true;
			}
			if (containsAny(text, "res", "resurrect", "ress", "revive", "rez"))
			{
				// The res loop raises a fallen member automatically - but only a member that actually knows
				// Resurrection can, so don't promise a rez a pure buffer/DPS can't deliver.
				deliver(state, (res(state) != null) ? "rezzing" : "i can't res, sorry");
				return true;
			}
		}

		// "go to / tp <place>": teleport this member to a named gatekeeper spot (reuses the buddy destination data,
		// so the whole party can regroup at the same place the leader's gatekeeper drops them).
		final Map.Entry<String, Location> dest = PhantomBuddyManager.getInstance().findDestination(text);
		if ((dest != null) && isTravelOrder(text))
		{
			stopCamp(owner); // travelling somewhere ends the camp
			afterHumanDelay(state, () -> teleportMember(state, dest.getValue()));
			deliver(state, "omw to " + dest.getKey());
			return true;
		}

		return false; // not a known command -> caller routes free-form text to the brain
	}

	/** {@code true} when the line is an explicit order to travel now, not just mentioning a place. */
	private static boolean isTravelOrder(String text)
	{
		return containsAny(text, "tp", "teleport", "port to", "port us", "go to", "lets go", "let's go", "take us", "head to", "lets head", "move to", "warp", "lets tp", "go there");
	}

	private void setFree(Member state, boolean free)
	{
		if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER || (state.role != PartyRole.BOUNTY_HUNTER))
		{
			state.npc.getAutoUseSettings().getAutoSkills().removeIf(id -> (id == SPOIL_SKILL_ID) || (id == SWEEPER_SKILL_ID) || (id == 302));
		}
		state.downtime.resume();
		state.regrouping = false;
		state.lootClaimOid = 0;
		state.holding = false; // any assist/free-hunt order (assist, follow, attack freely, camp) ends a hold
		state.sitOrdered = false; // ...and a "sit" order (the member gets up when it is topped up or the fight needs it)
		state.assist = !free;
		final List<Skill> autoUseSkills = provideAutoUsedSkills(state);
		PhantomManager.getInstance().setRecruitHunting(state.npc, free, autoUseSkills);
		if (!free)
		{
			ensureFollow(state);
		}
	}

	/**
	 * Skills a role should have seeded into its AutoUse list when it enters free-hunt. A BOUNTY_HUNTER hunts with
	 * Spoil then Sweeper so autoplay actually spoils and sweeps its own kills. Either skill may still be unknown
	 * (not yet looked up, or the member never learned it), so nulls are dropped - {@code List.of} would throw on a
	 * null element and crash the order that triggered the toggle.
	 */
	private List<Skill> provideAutoUsedSkills(Member state)
	{
		final List<Skill> skills = new ArrayList<>();
		if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER)
		{
			return skills; // authored Spoil and the corpse manager own the economic loop
		}
		if (state.role == PartyRole.BOUNTY_HUNTER)
		{
			if (state.spoil != null)
			{
				skills.add(state.spoil);
			}
			if (state.sweeper != null)
			{
				skills.add(state.sweeper);
			}
		}
		return skills;
	}

	/**
	 * Sends a free-form order to the LLM brain (PARTY mode) off the network thread for a natural reply that may
	 * carry an action tag (assist / free / follow / stay / tp / disband / grace), executed then stripped. Falls
	 * back to a canned nudge if the brain is offline, so the member always answers.
	 */
	private void askBrainAsync(Member state, Player owner, String message)
	{
		final int memberId = state.npc.getObjectId();
		final int ownerId = owner.getObjectId();
		// FPC-064: serialize this member's PARTY conversation turns per (owner, member) through the shared executor, so
		// two quick orders are not reordered against the shared conversation history. FPC-020: the brain call still
		// blocks (HttpClient.send, up to ~45s), so it runs on the shared bounded brain executor, never on the game
		// ThreadPool where it would starve combat AI, buff ticks and respawns. FPC-073: key by the member's NAME (the
		// X-FPC the brain keys its per-(player, bot) lock/history on), not its object id, so PARTY shares one lane with
		// any WHISPER/OFFER to the same bot from the same owner and cannot interleave against the shared Python history.
		final String key = BrainConversationExecutor.key(owner.getName(), state.npc.getName());
		BrainConversationExecutor.submit(key, onComplete -> BrainExecutor.runBrainWork(() ->
		{
			final Member s = _members.get(memberId);
			final Player o = (Player) World.getInstance().findObject(ownerId);
			if ((s == null) || (o == null) || s.npc.isDead())
			{
				return;
			}
			String reply = callBrain(s.npc, o.getName(), s.role, isPartiedWith(s), "PARTY", message, partyLocationNote(s.npc, o));
			if ((reply == null) || reply.isEmpty())
			{
				reply = "say: assist, attack freely, follow, hold, a place to tp, brb or bye";
			}
			else
			{
				reply = applyTags(reply, s, o, message);
			}
			if (reply.isEmpty())
			{
				return;
			}
			final Player npc = s.npc;
			if (npc.isInParty())
			{
				npc.getParty().broadcastCreatureSay(new CreatureSay(npc, ChatType.PARTY, npc.getName(), reply), npc);
			}
			else if (o.isOnline())
			{
				o.sendPacket(new CreatureSay(npc, ChatType.WHISPER, npc.getName(), reply));
			}
		}, onComplete));
	}

	/**
	 * A short, natural current-location note for a recruited member, sent to the brain as {@code X-Location}
	 * (FPC-038). It always names the nearest town via the shared resolver in {@link FakePlayerChatManager}; when the
	 * owner is online and standing with the member it prefers a player-relative phrasing, so "where are you?" gets
	 * "right next to you" rather than a bare town label.
	 * @param member the recruited member
	 * @param owner the recruiting player, or {@code null}
	 * @return a location note suitable for the brain, or {@code ""} when nothing is known
	 */
	private static String partyLocationNote(Player member, Player owner)
	{
		final String town = FakePlayerChatManager.nearestLocation(member);
		if ((owner != null) && owner.isOnline() && (member.calculateDistance2D(owner) <= 350))
		{
			return "right next to " + owner.getName() + (town.isEmpty() ? "" : " (" + town + ")");
		}
		return town;
	}

	/**
	 * Calls the brain bridge in {@code mode} (PARTY orders, or PARTYEVENT lifecycle chatter); null if offline. The
	 * member's live current location travels along as {@code X-Location} so it answers "where are you?" truthfully
	 * (FPC-038) instead of inventing a spot or leaning on a level-derived farm location (FPC-039).
	 */
	private String callBrain(Player npc, String ownerName, PartyRole role, boolean partied, String mode, String message, String location)
	{
		try
		{
			// Send the member's real level/class so it answers "what lvl are you?" truthfully (an Interlude
			// character caps at 80) and stays consistent with the party it was recruited into, instead of guessing.
			final var playerClass = npc.getPlayerClass();
			final String botClass = playerClass == null ? "" : titleCaseEnum(playerClass.name());
			final HttpRequest request = HttpRequest.newBuilder() //
				.uri(URI.create(BRAIN_URL)) //
				.timeout(Duration.ofSeconds(BRAIN_TIMEOUT_SECONDS)) //
				.header("X-FPC", npc.getName()) //
				.header("X-Mode", mode) //
				.header("X-Player", ownerName) //
				.header("X-Role", role.name().toLowerCase()) //
				.header("X-Partied", Boolean.toString(partied)) //
				.header("X-Bot-Level", Integer.toString(npc.getLevel())) //
				.header("X-Bot-Class", botClass) //
				.header("X-Location", location == null ? "" : location) //
				.header("Content-Type", "text/plain; charset=utf-8") //
				.POST(HttpRequest.BodyPublishers.ofString(message)) //
				.build();
			final HttpResponse<String> response = BRAIN_HTTP.send(request, HttpResponse.BodyHandlers.ofString());
			if (response.statusCode() == 200)
			{
				final String reply = response.body().trim();
				if (!reply.isEmpty())
				{
					return reply;
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.fine(getClass().getSimpleName() + ": Brain bridge unreachable: " + e.getMessage());
		}
		return null;
	}

	/** "ELVEN_KNIGHT" -&gt; "Elven Knight"; blank stays blank. */
	private static String titleCaseEnum(String enumName)
	{
		if ((enumName == null) || enumName.isEmpty())
		{
			return "";
		}
		final StringBuilder sb = new StringBuilder();
		for (String word : enumName.toLowerCase().split("_"))
		{
			if (word.isEmpty())
			{
				continue;
			}
			if (sb.length() > 0)
			{
				sb.append(' ');
			}
			sb.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
		}
		return sb.toString();
	}

	/** Executes any action tag in the brain's reply and returns the cleaned, speakable text. */
	private String applyTags(String reply, Member state, Player owner, String playerMessage)
	{
		final boolean partied = isPartiedWith(state);
		if (partied && TAG_ASSIST.matcher(reply).find())
		{
			setFree(state, false);
			state.following = true;
		}
		if (partied && TAG_FREE.matcher(reply).find())
		{
			setFree(state, true);
		}
		// Reversible movement tags are allowed by default, but a model tag emitted against an explicit prohibition
		// ("don't follow me", "wait here" -> [[FOLLOW]]) is vetoed so a hallucination cannot flip movement state (FPC-046).
		if (partied && TAG_FOLLOW.matcher(reply).find() && !FakePlayerChatParsing.negatesFollow(playerMessage))
		{
			state.following = true;
			state.holding = false;
			ensureFollow(state);
		}
		if (partied && TAG_STAY.matcher(reply).find() && !FakePlayerChatParsing.negatesStay(playerMessage))
		{
			state.following = false;
			setFree(state, false);
			state.holding = true;
			state.npc.getAI().setIntention(Intention.IDLE);
		}
		final Matcher grace = TAG_GRACE.matcher(reply);
		if (grace.find())
		{
			state.graceUntil = System.currentTimeMillis() + (Math.min(30, Integer.parseInt(grace.group(1))) * 60000L);
		}
		// A model tag proposes an action; Java authorizes it against the player's actual message before executing
		// (FPC-044). A hallucinated or negated tag ("don't teleport to cruma" -> [[TP:Cruma Tower]]) must not move or
		// release the member, so teleport needs a real travel order and disband needs a real dismiss order.
		final String order = (playerMessage == null) ? "" : playerMessage.toLowerCase();
		final Matcher tp = TAG_TP.matcher(reply);
		if (partied && tp.find() && isTravelOrder(order))
		{
			final Map.Entry<String, Location> dest = PhantomBuddyManager.getInstance().findDestination(tp.group(1));
			if (dest != null)
			{
				teleportMember(state, dest.getValue());
			}
		}
		if (partied && TAG_DISBAND.matcher(reply).find() && FakePlayerChatParsing.isDismissOrder(playerMessage))
		{
			ThreadPool.schedule(() -> release(state, true), 1000);
		}
		return ANY_TAG.matcher(reply).replaceAll("").trim();
	}

	/**
	 * Teleports a recruited member and finalizes it for a clientless player ({@code onTeleported} re-spawns +
	 * broadcasts; without it the member shows on radar but renders for nobody), then re-grabs follow on arrival.
	 */
	private void teleportMember(Member state, Location destination)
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
	private Location formationSpot(Member state, Creature target)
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
	private void stepAside(Member state, Player owner)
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
				if (_members.containsKey(npc.getObjectId()) && !npc.isDead() && !npc.isSitting())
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
	private void driveFollow(Member state, Player target)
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

	/** Speaks a member reply after a short human-like pause, on party chat if partied else a whisper. */
	private void deliver(Member state, String text)
	{
		if ((text == null) || text.isEmpty() || state.livingParty)
		{
			return;
		}
		final long delay = 800 + Rnd.get(1200);
		ThreadPool.schedule(() ->
		{
			final Player npc = state.npc;
			if (npc.isDead())
			{
				return;
			}
			if (npc.isInParty())
			{
				npc.getParty().broadcastCreatureSay(new CreatureSay(npc, ChatType.PARTY, npc.getName(), text), npc);
			}
			else if ((state.owner != null) && state.owner.isOnline())
			{
				state.owner.sendPacket(new CreatureSay(npc, ChatType.WHISPER, npc.getName(), text));
			}
		}, delay);
	}

	private void shout(Player npc, String text)
	{
		final CreatureSay cs = new CreatureSay(npc, ChatType.SHOUT, npc.getName(), text);
		for (Player player : World.getInstance().getPlayers())
		{
			player.sendPacket(cs);
		}
	}

	/**
	 * Speaks a recruit lifecycle line (answering the LFM, arriving, joining) in the member's own voice: asks the
	 * brain (PARTYEVENT mode) for a natural line off the game thread, and falls back to the canned {@code fallback}
	 * when the brain is offline - so the recruit sounds like a person when the brain is up but never goes silent
	 * when it isn't. Delivered on global shout when {@code asShout}, otherwise via {@link #deliver} (party chat if
	 * partied, else a whisper to the owner).
	 * @param state the recruited member
	 * @param asShout {@code true} to answer on the global shout channel; {@code false} to whisper/party-chat
	 * @param situation a short description of what just happened, for the brain to react to
	 * @param fallback the canned line to use when the brain is offline
	 */
	private void speakEvent(Member state, boolean asShout, String situation, String fallback)
	{
		if (state.livingParty)
		{
			return; // a party of living bots has no player to talk to: no brain call, no chat
		}
		final int memberId = state.npc.getObjectId();
		final String ownerName = (state.owner != null) ? state.owner.getName() : "";
		final PartyRole role = state.role;
		final boolean partied = isPartiedWith(state);
		// FPC-020: the PARTYEVENT brain call below blocks (HttpClient.send); run it on the shared bounded brain
		// executor, never on the game ThreadPool.
		BrainExecutor.runBrainWork(() ->
		{
			// Re-resolve under the manager's view so we never speak for a member that despawned/released mid-call.
			final Member current = _members.get(memberId);
			if ((current == null) || current.npc.isDead())
			{
				return;
			}
			String line = callBrain(current.npc, ownerName, role, partied, "PARTYEVENT", situation, FakePlayerChatManager.nearestLocation(current.npc));
			if (line != null)
			{
				line = ANY_TAG.matcher(line).replaceAll("").trim(); // lifecycle chatter is speech only - drop any stray tag
			}
			if ((line == null) || line.isEmpty())
			{
				line = fallback;
			}
			if (asShout)
			{
				shout(current.npc, line);
			}
			else
			{
				deliver(current, line);
			}
		});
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

	private synchronized void startTicking()
	{
		if (_ticking)
		{
			return;
		}
		_ticking = true;
		ThreadPool.scheduleAtFixedRate(this::tick, TICK_INTERVAL, TICK_INTERVAL);
	}

	private void tick()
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

	private void dbg(String line)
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
	private void dbgBuff(Player npc, Creature target, Skill buff, String via)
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

	/**
	 * One snapshot per engaged party: the boss (HP + who it's hating) and every member's role/HP/MP/action, now with
	 * the engage-gate reason so a member reported as {@code idle} also says WHY (e.g. {@code HOLD/TANK_NOT_ORDERED} or
	 * {@code HOLD/NO_TANK_WAIT(6/20s)}). The first snapshot of a fresh engagement also prints a one-time ENGAGE START
	 * banner dumping the initial roster + pull state, so "phantoms standing around" has a full trace from the pull.
	 */
	private void logRaidSnapshot()
	{
		final Set<Integer> seenParties = new HashSet<>();
		final Set<Integer> engagedNow = new HashSet<>();
		for (Member state : _members.values())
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
				bosses.append("'").append(boss.getName()).append("' lvl=").append(boss.getLevel()).append(" hp=").append(boss.getCurrentHpPercent()).append("% hating=").append(describe(boss.getMostHated()));
			}
			// One-time ENGAGE START banner for a fresh pull: the roster, whether a tank is present/pulling, and the
			// party-wide release flags - the state that decides whether anyone is allowed to swing.
			if (_raidTraceBannered.add(owner.getObjectId()))
			{
				final Member tank = findTankState(state);
				final Player humanTank = humanRaidTank(state);
				dbg("##### ENGAGE START party of '" + owner.getName() + "' vs " + bosses + " #####");
				dbg("  pull-state: released=" + _released.contains(owner.getObjectId()) //
					+ " phantomTank=" + ((tank == null) ? "none" : ("'" + tank.npc.getName() + "' pullOrdered=" + tank.pullOrdered + " dead=" + tank.npc.isDead())) //
					+ " humanTank=" + ((humanTank == null) ? "none" : ("'" + humanTank.getName() + "'")));
				for (Player member : owner.getParty().getMembers())
				{
					dbg("  roster: " + roleLabel(member) + " '" + member.getName() + "' lvl=" + member.getLevel());
				}
			}
			dbg("=== raid " + bosses + " ===");
			for (Player member : owner.getParty().getMembers())
			{
				final Member ms = _members.get(member.getObjectId());
				final String reason = (ms == null) ? "" : (" gate=" + (ms.raidGateReason == null ? "?" : ms.raidGateReason));
				dbg("  " + roleLabel(member) + " '" + member.getName() + "' hp=" + member.getCurrentHpPercent() + "% mp=" + member.getCurrentMpPercent() + "% " + action(member) + reason);
			}
		}
		// Prune banner flags for parties no longer engaged, so the next pull re-banners from scratch.
		_raidTraceBannered.retainAll(engagedNow);
	}

	/** A live raid boss in combat near this member, or {@code null} - the boss to report on / the trigger for the trace. */
	private Monster engagedRaid(Member state)
	{
		final List<Monster> raids = engagedRaids(state);
		return raids.isEmpty() ? null : raids.get(0);
	}

	/**
	 * Radial hold distance for an archer fighting a raid: just inside its bow's actual reach (so it can fire), still
	 * outside melee-AoE, and never past the normal backline. Derived from the equipped bow so it adapts to grade.
	 */
	private int archerHoldRange(Member state)
	{
		final int reach = state.npc.getPhysicalAttackRange();
		return Math.max(350, Math.min(RAID_BACKLINE_RANGE, reach - ARCHER_RANGE_MARGIN));
	}

	/** The engaged main raid boss (a raid that is NOT a minion/add), or {@code null} - the target the tank should hold. */
	private Monster engagedBoss(Member state)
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
	private List<Monster> engagedRaids(Member state)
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
				if ((hated != null) && ((hated == state.owner) || isPartyMember(state, hated)))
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

	/** Role tag for a party member: its recruited role, or PLAYER for a real human (the leader). */
	private String roleLabel(Player member)
	{
		final Member m = _members.get(member.getObjectId());
		return (m != null) ? m.role.name() : "PLAYER";
	}

	/** Short label for who a creature is (name + role), used for the boss's most-hated target. */
	private String describe(Creature who)
	{
		if (who == null)
		{
			return "none";
		}
		return who.isPlayer() ? (roleLabel((Player) who) + " '" + who.getName() + "'") : who.getName();
	}

	private static String action(Player npc)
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
			return true;
		}

		// PvP owns this member: a party/clan/self defense engagement is driving it via PhantomManager's PvP tick.
		// Defer all party behavior (assist, camp, raid, follow) until that engagement ends and hands control back.
		if (PhantomManager.getInstance().isPvpEngaged(npc))
		{
			return true;
		}
		// Party/clan defense: peel this member onto a hostile attacking the owner or a party-mate (or itself), unless
		// it is tied up on a raid boss (then it only defends itself). Starts an engagement it defers to next tick.
		maybeDefendParty(state, now);
		if (PhantomManager.getInstance().isPvpEngaged(npc))
		{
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
		if (npc.isCastingNow())
		{
			if (state.castSince == 0)
			{
				state.castSince = now;
			}
			else
			{
				final Skill casting = npc.getLastSkillCast();
				final long limit = (casting == null) ? CAST_WATCHDOG_FLOOR_MS : Math.max(CAST_WATCHDOG_FLOOR_MS, castDuration(npc, casting) + CAST_WATCHDOG_MARGIN_MS);
				if ((now - state.castSince) > limit)
				{
					npc.abortCast();
					state.castSince = 0;
				}
			}
			return true;
		}
		state.castSince = 0;

		// Sent ahead to a destination by a "go to X" order: wait there for the leader instead of being pulled
		// back by the follow watchdog. Resume normal behaviour once the leader arrives near us (or grace elapses).
		if (state.travelUntil > now)
		{
			if (npc.calculateDistance2D(owner) > REGROUP_RANGE)
			{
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

		if (state.isSupport())
		{
			supportTick(state, now);
		}
		else
		{
			combatTick(state);
		}
		return true;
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

	/**
	 * True if {@code party} still has a living member that can cast Resurrection (skill {@link #RES_SKILL_ID}) itself -
	 * the natural rezzer, human or phantom. A scroll-carrier only steps in when this is {@code false}, so the scroll
	 * stays a genuine last resort and the healer keeps doing the rezzing whenever one is up.
	 */
	private boolean partyHasLiveSkillRezzer(Party party)
	{
		if (party == null)
		{
			return false;
		}
		for (Player member : party.getMembers())
		{
			if (!member.isDead() && (member.getKnownSkill(RES_SKILL_ID) != null))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Fallback rez with a Scroll of Resurrection (item {@link #RES_SCROLL_ID} -> skill 2014), for a party that has no
	 * living natural rezzer. Every recruit carries a small stack (see {@code PhantomManager} gear-up). Prefers a real
	 * Resurrection whenever the party still has one alive; only an all-DPS group, or one whose healer is also down,
	 * ever burns a scroll. Reuses {@link #findResTarget} and the shared {@link PhantomBuffs} claim so exactly one
	 * phantom raises a given corpse. The claim is held across the scroll's long cast so a second scroll is never spent
	 * on the same body.
	 * @return {@code true} if the phantom committed this tick to closing on, or scroll-rezzing, a corpse
	 */
	private boolean tryScrollRez(Member state, long now)
	{
		final Player npc = state.npc;
		final Player owner = state.owner;
		if ((owner == null) || npc.isDead() || npc.isCastingNow())
		{
			return false;
		}
		final Party party = homeParty(state);
		if ((party == null) || partyHasLiveSkillRezzer(party))
		{
			return false; // a natural rezzer is up (or will be, once raised) - leave the scrolls in the bag
		}
		final Item scroll = npc.getInventory().getItemByItemId(RES_SCROLL_ID);
		if (scroll == null)
		{
			return false; // out of scrolls
		}
		final Player corpse = findResTarget(state, now); // a fallen human first, then a bot member; honours the claim
		if (corpse == null)
		{
			return false;
		}
		if (npc.calculateDistance2D(corpse) > RES_SCROLL_CAST_RANGE)
		{
			// Close to scroll range first (skill 2014 reaches 400); the cast lands on a later tick once in range.
			if (!npc.isMoving())
			{
				npc.setRunning();
				npc.getAI().setIntention(Intention.MOVE_TO, new Location(corpse.getX(), corpse.getY(), corpse.getZ()));
			}
			return true;
		}
		if (!readyToCast(npc))
		{
			return true; // getting up first; the scroll cast lands on the next tick
		}
		if (!PhantomBuffs.claimRes(corpse.getObjectId(), npc.getObjectId(), RES_SCROLL_CLAIM_MS))
		{
			return false; // a different rezzer already has this corpse
		}
		final IItemHandler handler = ItemHandler.getInstance().getHandler(scroll.getEtcItem());
		if (handler == null)
		{
			return false;
		}
		dbg("SCROLL-RES " + npc.getName() + " rezzing " + roleLabel(corpse) + " '" + corpse.getName() + "'");
		npc.setTarget(corpse); // skill 2014 targets PC_BODY, and the item handler checks the skill condition against the current target
		handler.onItemUse(npc, scroll, false);
		return true;
	}

	// ===== Combat roles: assist the leader's target, or free-hunt =====

	private void combatTick(Member state)
	{
		final Player npc = state.npc;
		final Player owner = state.owner;
		if (PhantomClassRecovery.tick(npc, state.play,
			FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER && !partyUnderAttack(state) && !raidEngaged(state) && !npc.isInCombat() && !owner.isInCombat()
			&& (npc.calculateDistance2D(owner) <= SUPPORT_RANGE) && (System.currentTimeMillis() >= state.noSitUntil)
			&& !((owner.getTarget() instanceof Monster leaderTarget) && !leaderTarget.isDead())
			&& !((npc.getTarget() instanceof Monster active) && !active.isDead())))
		{
			state.downtime.pause(System.currentTimeMillis());
			return;
		}
		if (!state.assist && !state.holding && !_camps.containsKey(owner.getObjectId()) && freeHuntDowntime(state))
		{
			return;
		}

		// Summoner lineages: a leader's "summon me" (Summon Friend), then servitor upkeep (call it, heal it, buff it).
		if (serveSummonFriend(state) || maintainServitor(state))
		{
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

		// Out of the fight a stance that drains MP (Vicious Stance) goes off; the next fight turns it back on.
		if (!npc.isInCombat())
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
				final Monster add = raidKillOrderTarget(state, (Monster) t);
				if (add != null)
				{
					focus = add;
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

	/** Runs before upkeep and the archer starvation gate, while AutoPlay yields through deferFreeHuntScan. */
	private boolean freeHuntDowntime(Member state)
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
		final boolean starved = castsSpells(state) ? ((target == null) || (PhantomPlaystyleEngine.combatAvailability(npc, target, state.play, healerReady(state), underAttack(npc), mpReserve(state.role), state.role.name()) == PhantomCombatPolicy.Availability.UNAVAILABLE)) : ((state.role == PartyRole.ARCHER) && (weapon != null) && (npc.getCurrentMp() < weapon.getMpConsume()));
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
		if ((state.role == PartyRole.BOUNTY_HUNTER) && (state.fieldSweepingInProcess || checkForSweepableMobs(state)))
		{
			runSweepOnSelectedCorpses(state);
			return true; // keep AutoPlay paused until sweep acceptance, before loot or a new pull
		}
		if (collectLoot(state) || restForMp(state))
		{
			return true;
		}
		state.downtime.resume();
		return false;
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
	private boolean collectLoot(Member state)
	{
		final Player npc = state.npc;
		if (!FakePlayersConfig.FAKE_PLAYER_PARTY_PICKUP || npc.isDead() || (state.tradingState != LootHandoverRules.State.NOT_TRADING) || partyUnderAttack(state))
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
		npc.doPickupItem(best);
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
		for (Member other : _members.values())
		{
			if ((other != state) && (other.owner == state.owner) && (other.lootClaimOid == item.getObjectId()))
			{
				return false; // a partymate is already going for it
			}
		}
		return GeoEngine.getInstance().canMoveToTarget(npc.getX(), npc.getY(), npc.getZ(), item.getX(), item.getY(), item.getZ(), npc.getInstanceId());
	}

	/** @return {@code true} if a live mob near this member is on anyone in its party (or on a party member's summon). */
	private boolean partyUnderAttack(Member state)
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

	/** @return {@code true} if a corpse this spoiler spoiled is sweepable from where it stands, with no walking */
	private boolean spoiledCorpseInReach(Member state)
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
	private void rememberSpoiled(Member state)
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

	private boolean checkForSweepableMobs(Member state)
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

	private void runSweepOnSelectedCorpses(Member state)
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

	/**
	 * Drives a member to fight one chosen {@code focus} mob: the shared engage logic used by both assist mode and
	 * camp mode. Handles raid aggro-easing (a no-op on trash), nuker CC + cast-range hold, the archer target-switch
	 * beat and raid backline, tank threat, dagger rear positioning, and keeping a live auto-attack on the focus.
	 * @return {@code true} if the member is now acting on the focus (caller should return this tick); {@code false}
	 *         only when a mage just ran dry of MP (its target was dropped) so the caller falls through to resting.
	 */
	private boolean engageFocus(Member state, Monster focus)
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

	/**
	 * Siege test support: fights a castle guard or door the leader targeted. Casters stand at cast range and fire their
	 * playstyle; everyone else closes in and keeps a swing going. No raid, pull or threat tactics - a siege target is
	 * just something to bring down.
	 */
	private boolean engageSiegeTarget(Member state, Creature target)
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
			if (tryPlaystyle(state, target))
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
		keepSwinging(state, target);
		return true;
	}

	/**
	 * Keeps a live auto-attack on {@code focus}: engages or retargets through the AI, and relaunches a swing loop that a
	 * skill cast stopped. Phantoms cast by calling {@code doCast} directly, so the AI is never told to go back to
	 * attacking, and a swing that comes due mid-cast is dropped (AbstractAI ignores READY_TO_ACT while casting). Used by
	 * assist, camp and free hunt, and by a Warcryer-line support meleeing between buffs.
	 */
	private void keepSwinging(Member state, Creature focus)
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

	/** Keeps a crystal stock for the summon skills. No actor, so the loot tracker never sees it (as with knight cubics). */
	/**
	 * Whether a servitor buff would land: the pet does not have it, and no buff in its slot holds an abnormal level it would not beat
	 * (EffectList: a buff only replaces one of greater or equal abnormal level). Without the slot check a summoner whose pet holds a stronger
	 * buff of the same kind recasts the weaker one forever.
	 * @param pet the servitor
	 * @param buff the owner's servitor buff
	 * @return whether casting it changes anything
	 */
	static boolean servitorBuffLands(Summon pet, Skill buff)
	{
		if (pet.isAffectedBySkill(buff.getId()))
		{
			return false;
		}
		final org.l2jmobius.gameserver.model.skill.BuffInfo held = buff.getAbnormalType().isNone() ? null : pet.getEffectList().getBuffInfoByAbnormalType(buff.getAbnormalType());
		return (held == null) || (buff.getAbnormalLevel() >= held.getSkill().getAbnormalLevel());
	}

	static void stockServitorCrystals(Player npc)
	{
		if (PhantomManager.livingBuysCrystals() && PhantomManager.getInstance().isLivingPopulation(npc))
		{
			return; // a Living Population summoner carries the crystals it bought (cold sim 4.0); nobody tops it up
		}
		if (PhantomManager.getInstance().isCompanion(npc))
		{
			return; // FPC-409: a companion is a real saved character; it summons only with the crystals it carries
		}
		for (int itemId : PhantomServitorRules.CRYSTAL_ITEMS)
		{
			if (npc.getInventory().getInventoryItemCount(itemId, -1) < SERVITOR_CRYSTAL_LOW)
			{
				npc.getInventory().addItem(ItemProcessType.REWARD, itemId, SERVITOR_CRYSTAL_STOCK, null, null);
			}
		}
	}

	/**
	 * Summoner upkeep. With no servitor out and nothing hitting the member, calls the strongest servitor it can afford.
	 * With one out, heals it when hurt, and (out of a fight) recharges it and keeps its shields and haste up.
	 * @return {@code true} if the member is busy with a cast this tick
	 */
	private boolean maintainServitor(Member state)
	{
		final Player npc = state.npc;
		if (!npc.getPlayerClass().isSummoner() || npc.isDead())
		{
			return false;
		}
		final Summon pet = npc.getSummon();
		if ((pet != null) && pet.isServitor() && !pet.isDead() && pet.isCastingNow() && (pet.getLastSkillCast() != null) && !pet.getLastSkillCast().hasNegativeEffect())
		{
			return true; // passive hold/pull ticks must let beneficial pet casts finish; explicit Stop still cancels them
		}
		if (npc.isCastingNow())
		{
			return false;
		}
		final boolean busy = npc.isAttackingNow() || underAttack(npc);
		if (pet == null)
		{
			if (busy)
			{
				return false;
			}
			stockServitorCrystals(npc);
			final int summonId = PhantomServitorRules.pickSummon(id -> canCastSupportSkill(npc, npc.getKnownSkill(id), npc));
			if (summonId == 0)
			{
				return false; // none learned yet, on reuse, or short of MP: retried on a later tick
			}
			if (!readyToCast(npc))
			{
				return true;
			}
			npc.setTarget(npc);
			return castManaged(state, npc.getKnownSkill(summonId));
		}
		if (!pet.isServitor() || pet.isDead())
		{
			return false;
		}
		if ((state.buffedPetOid != pet.getObjectId()) && !PhantomManager.getInstance().isLivingPopulation(npc) && !PhantomManager.getInstance().isCompanion(npc))
		{
			// A Living Population bot's or an .alt companion's servitor gets only the buffs that are cast on it (no free kit, FPC-411).
			state.buffedPetOid = pet.getObjectId();
			PhantomBuffs.applyFullBuffsToServitor(pet); // same kit a spawned phantom gets, for every new servitor
		}
		final long now = System.currentTimeMillis();
		if (((now - state.lastServitorSkillAt) >= PhantomServitorRules.SERVITOR_SKILL_GAP_MS) && tryServitorUtility(pet, null, false))
		{
			state.lastServitorSkillAt = now;
			return true;
		}
		final Skill heal = npc.getKnownSkill(PhantomServitorRules.SERVITOR_HEAL);
		if (PhantomServitorRules.servitorNeedsHeal(pet.getCurrentHpPercent()) && canCastSupportSkill(npc, heal, pet) && readyToCast(npc))
		{
			npc.setTarget(pet);
			return castManaged(state, heal);
		}
		if (busy)
		{
			return false;
		}
		final Skill recharge = npc.getKnownSkill(PhantomServitorRules.SERVITOR_RECHARGE);
		if (PhantomServitorRules.servitorNeedsRecharge(pet.getCurrentMpPercent()) && canCastSupportSkill(npc, recharge, pet) && readyToCast(npc))
		{
			npc.setTarget(pet);
			return castManaged(state, recharge);
		}
		for (int buffId : PhantomServitorRules.SERVITOR_BUFFS)
		{
			final Skill buff = npc.getKnownSkill(buffId);
			if ((buff != null) && servitorBuffLands(pet, buff) && canCastSupportSkill(npc, buff, pet) && readyToCast(npc))
			{
				npc.setTarget(pet);
				return castManaged(state, buff);
			}
		}
		return false;
	}

	/** Summons that never attack on command (Summon.PASSIVE_SUMMONS, private there). */
	private static final java.util.Set<Integer> PASSIVE_SUMMONS = java.util.Set.of(12564, 12621, 14702, 14703, 14704, 14705, 14706, 14707, 14708, 14709, 14710, 14711, 14712, 14713, 14714, 14715, 14716, 14717, 14718, 14719, 14720, 14721, 14722, 14723, 14724, 14725, 14726, 14727, 14728, 14729, 14730, 14731, 14732, 14733, 14734, 14735, 14736);

	/**
	 * The checks a player's own attack order goes through (Summon.canAttack), without the owner's target: a passive summon,
	 * a hungry pet that no longer obeys, or a pet more than 20 levels above its owner is not sent in.
	 */
	private static boolean mayAttack(Summon pet, Player owner)
	{
		return !PASSIVE_SUMMONS.contains(pet.getId()) && !pet.isBetrayed() && !(pet.isPet() && ((pet.getLevel() - owner.getLevel()) > 20));
	}

	/**
	 * Sends the member's servitor or pet at its focus. A servitor also uses one of its own damage skills now and then.
	 * A pet (an .alt's wolf, hatchling or strider) used to be left out, so it only followed in assist and camp mode
	 * while free hunt (AutoPlay) sent it in.
	 */
	private void commandServitor(Member state, Monster focus)
	{
		final Summon pet = state.npc.getSummon();
		if ((pet == null) || pet.isDead() || (focus == null) || focus.isDead() || pet.isCastingNow())
		{
			return;
		}
		if (!mayAttack(pet, state.npc))
		{
			return;
		}
		if ((pet.getAI().getIntention() != Intention.ATTACK) || (pet.getAI().getAttackTarget() != focus))
		{
			pet.doSummonAttack(focus);
		}
		if (!pet.isServitor())
		{
			return; // a pet fights with its normal attack only
		}
		final long now = System.currentTimeMillis();
		if ((now - state.lastServitorSkillAt) < PhantomServitorRules.SERVITOR_SKILL_GAP_MS)
		{
			return;
		}
		if (tryServitorUtility(pet, focus, false))
		{
			state.lastServitorSkillAt = now;
			return;
		}
		for (Skill skill : PetSkillData.getInstance().getKnownSkills(pet))
		{
			if (!skill.isPassive() && skill.isDamage() && !pet.isSkillDisabled(skill) && (pet.getCurrentMp() >= skill.getMpConsume()))
			{
				pet.setTarget(focus);
				if (pet.useMagic(skill, false, false))
				{
					state.lastServitorSkillAt = now;
					return;
				}
			}
		}
	}

	/**
	 * Drinks the attack speed or casting speed potions the member carries, when one beats what holds that slot (Haste,
	 * Chant of Fury, Acumen, a potion drunk earlier). See {@link PhantomCombatPotions}.
	 */
	private void drinkCombatPotions(Member state)
	{
		final Player npc = state.npc;
		// The same state checks UseItem makes for a player: potions are a simultaneous cast, which skips Player.useMagic's own.
		if (npc.isDead() || npc.isAlikeDead() || npc.isInsideZone(ZoneId.PEACE) || npc.isStunned() || npc.isParalyzed() || npc.isSleeping() || npc.isAfraid())
		{
			return;
		}
		final boolean physical = PhantomManager.usesPhysicalAttacks(npc, state.role.mage);
		final boolean caster = state.role.mage;
		final List<Integer> ids = PhantomCombatPotions.pick(physical, caster, heldLevel(npc, AbnormalType.ATTACK_TIME_DOWN), heldLevel(npc, AbnormalType.CASTING_TIME_DOWN), id ->
		{
			final Item potion = npc.getInventory().getItemByItemId(id);
			return (potion != null) && (potion.getCount() > 0) && (potion.getEtcItem() != null) && (npc.getItemRemainingReuseTime(potion.getObjectId()) <= 0);
		});
		for (int id : ids)
		{
			final Item potion = npc.getInventory().getItemByItemId(id);
			final IItemHandler handler = ((potion == null) || !npc.getInventory().canManipulateWithItemId(id) || !potion.getTemplate().checkCondition(npc, npc, false)) ? null : ItemHandler.getInstance().getHandler(potion.getEtcItem());
			if (handler != null)
			{
				dbg("POTION " + npc.getName() + " drinks " + potion.getName());
				if (handler.onItemUse(npc, potion, false) && (potion.getReuseDelay() > 0))
				{
					npc.addTimeStampItem(potion, potion.getReuseDelay()); // the item's own reuse, as UseItem records it for a player
				}
			}
		}
	}

	/** @return the abnormal level of the effect holding {@code type} on {@code npc}, 0 when none does */
	private static int heldLevel(Player npc, AbnormalType type)
	{
		final BuffInfo info = npc.getEffectList().getBuffInfoByAbnormalType(type);
		return (info == null) ? 0 : info.getSkill().getAbnormalLevel();
	}

	/** "summon me": remember who to bring; {@link #serveSummonFriend} carries it out when the cast can land. */
	private void handleSummonRequest(Member state, Player owner, String text)
	{
		state.summonFor = null;
		final Skill skill = state.npc.getKnownSkill(PhantomServitorRules.SUMMON_FRIEND);
		final String requested = PhantomServitorRules.summonTarget(text);
		Player target = requested.equalsIgnoreCase("me") ? owner : null;
		if ((target == null) && (state.npc.getParty() != null))
		{
			for (Player member : state.npc.getParty().getMembers())
			{
				if (member.getName().equalsIgnoreCase(requested))
				{
					target = member;
					break;
				}
			}
		}
		if ((target == null) || (target == state.npc) || (target.getParty() == null) || (target.getParty() != state.npc.getParty()) || isPhantomMember(target))
		{
			deliver(state, "i can only summon a real player in my party");
			return;
		}
		if (state.npc.isSkillDisabled(skill))
		{
			deliver(state, "summon is on cooldown, " + PhantomServitorRules.secondsLeft(state.npc.getSkillRemainingReuseTime(skill.getReuseHashCode())) + "s left");
			return;
		}
		state.summonFor = target;
		state.summonAskedAt = System.currentTimeMillis();
		state.summonWaitSaid = false;
		deliver(state, (target == owner) ? "ok, summoning you" : "ok, summoning " + target.getName());
	}

	private boolean isPhantomMember(Player player)
	{
		return _members.containsKey(player.getObjectId()) || (PhantomManager.getInstance().isPhantom(player) && !PhantomManager.getInstance().isAutopilot(player));
	}

	/**
	 * Carries out a Summon Friend order. The target (not the caster) must hold a Summoning Crystal and be out of
	 * combat; either problem is said once. The order is dropped after a minute.
	 * @return {@code true} while the member is busy with it this tick
	 */
	private boolean serveSummonFriend(Member state)
	{
		final Player target = state.summonFor;
		if (target == null)
		{
			return false;
		}
		final Player npc = state.npc;
		final Skill skill = npc.getKnownSkill(PhantomServitorRules.SUMMON_FRIEND);
		if ((skill == null) || !target.isOnline() || target.isDead() || (target.getParty() == null) || (target.getParty() != npc.getParty()))
		{
			state.summonFor = null;
			return false;
		}
		if ((System.currentTimeMillis() - state.summonAskedAt) > SUMMON_ORDER_MS)
		{
			state.summonFor = null;
			deliver(state, "couldn't summon you, ask me again");
			return false;
		}
		if (npc.isSkillDisabled(skill))
		{
			state.summonFor = null;
			deliver(state, "summon is on cooldown, " + PhantomServitorRules.secondsLeft(npc.getSkillRemainingReuseTime(skill.getReuseHashCode())) + "s left");
			return false;
		}
		if (target.getInventory().getInventoryItemCount(PhantomServitorRules.SUMMONING_CRYSTAL, 0) < 1)
		{
			state.summonFor = null;
			deliver(state, "you need a summoning crystal for me to summon you");
			return false;
		}
		if (target.isInCombat() || target.isRooted())
		{
			if (!state.summonWaitSaid)
			{
				state.summonWaitSaid = true;
				deliver(state, "can't summon you mid-fight, tell me when you're clear");
			}
			return false;
		}
		if (!canSummonFriendTarget(npc, target))
		{
			if (!state.summonWaitSaid)
			{
				state.summonWaitSaid = true;
				deliver(state, "can't summon you in your current state or from here, ask when you're clear");
			}
			return false; // retain the order until its normal expiry without spending native reuse
		}
		if (npc.isCastingNow())
		{
			return true;
		}
		if (!canCastSupportSkill(npc, skill, target))
		{
			return false; // short of MP: it rests as usual and the order waits
		}
		if (!readyToCast(npc))
		{
			return true;
		}
		npc.setTarget(target);
		if (castManaged(state, skill))
		{
			state.summonFor = null;
			deliver(state, "summoning, hit accept");
			return true;
		}
		return false;
	}

	// ===== Camp-and-pull (Bucket 3): hold a fixed camp; a named puller drags mobs back to be killed there =====

	/**
	 * One camp-mode tick for a combat member. The party holds at the anchor and fights only what is at the camp; the
	 * designated puller runs out to fetch the next mob when the camp is clear and drags it home.
	 */
	private void campTick(Member state, Camp camp)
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
			if (engageFocus(state, focus))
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
		if ((focus == null) && collectLoot(state))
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

	/** The nearest live, non-raid mob within {@link #CAMP_ENGAGE_RANGE} of the camp anchor - what the camp fights. */
	private Monster campFocus(Member state, Camp camp)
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
		bark(state, "You're the camp's puller and you're running out to grab " + prey.getName() + " to bring back to the party. Say it in one very short line.", "pulling, get ready");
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
			resolveTaunts(state);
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
	private void holdAtCamp(Member state, Location anchor)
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
	private static boolean isPartyCreature(Player owner, Creature who)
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
	private boolean startCamp(Player owner)
	{
		return (owner != null) && startCamp(owner, new Location(owner.getX(), owner.getY(), owner.getZ()));
	}

	/** Plants a camp at {@code anchor} and drops every member out of free-hunt into it. @return {@code true} if a new camp was created. */
	private boolean startCamp(Player owner, Location anchor)
	{
		if ((owner == null) || (anchor == null))
		{
			return false;
		}
		final int id = owner.getObjectId();
		if (_camps.containsKey(id))
		{
			return false; // already camping - idempotent, so a party-wide "camp" doesn't get eight confirmations
		}
		_camps.put(id, new Camp(anchor));
		for (Member m : _members.values())
		{
			if ((m.owner == owner) && m.partied)
			{
				setFree(m, false); // out of free-hunt; campTick drives movement/targeting from here
				m.following = true;
			}
		}
		return true;
	}

	/** Makes the addressed member the camp's puller (planting a camp first if there isn't one), sized by "pull N". */
	private void startCampPuller(Member state, int size)
	{
		final Player owner = state.owner;
		// A support runs through supportTick, which has no fetch logic - it would just stand at camp and never pull.
		// Refuse instead of silently doing nothing, so the player picks a damage dealer.
		if (state.isSupport())
		{
			deliver(state, "i'm support, better to have a dd pull");
			return;
		}
		startCamp(owner); // "<name> pull" with no camp yet plants one at the leader's feet so the order just works
		final Camp camp = _camps.get(owner.getObjectId());
		if (camp == null)
		{
			return;
		}
		camp.pullerId = state.npc.getObjectId();
		camp.pullSize = Math.max(1, Math.min(MAX_PULL_SIZE, size));
		camp.nextPullAt = 0; // go now
		deliver(state, (camp.pullSize > 1) ? ("on it, pulling " + camp.pullSize + " at a time") : "on it, i'll pull");
	}

	/** Ends the owner's camp. @return {@code true} if a camp was actually cleared. */
	private boolean stopCamp(Player owner)
	{
		return (owner != null) && (_camps.remove(owner.getObjectId()) != null);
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
		_camps.remove(leader.getObjectId()); // replace whatever camp was set, in one step with the new one below
		_camps.put(leader.getObjectId(), new Camp(anchor));
		for (Member m : _members.values())
		{
			if ((m.owner == leader) && m.partied && !m.olympiadHeld)
			{
				setFree(m, false); // out of free-hunt; campTick drives movement and targeting from here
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

	/** Extracts a requested pull size ("pull 3") from an order, clamped to [1, {@value #MAX_PULL_SIZE}]; default 1. */
	private static int parsePullSize(String text)
	{
		for (int n = MAX_PULL_SIZE; n >= 2; n--)
		{
			if (text.contains(Integer.toString(n)))
			{
				return n;
			}
		}
		return 1;
	}

	/** Stop remains passive while following; Hold also stops movement. Both revoke earlier attack permission. */
	private void stopCombat(Member state, Player owner, boolean holdPosition)
	{
		state.summonFor = null;
		stopServitorCombat(state.npc);
		if (state.npc.isCastingNow() && (state.npc.getLastSkillCast() != null) && (state.npc.getLastSkillCast().getId() == PhantomServitorRules.SUMMON_FRIEND))
		{
			state.npc.abortCast();
		}
		stopCamp(owner);
		clearRaidRelease(owner);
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

	private static boolean raidEncounterActive(int objectId)
	{
		return (World.getInstance().findObject(objectId) instanceof Monster raid) && !raid.isDead() && raid.isRaid() && raid.isInCombat();
	}

	/** An attack order ("tank attack", "all attack") ends an earlier "stop"/"hold" so the member actually fights again. */
	private void resumeAttackOrder(Member state)
	{
		state.rescueHold.clear();
		state.sitOrdered = false;
		if (state.holding)
		{
			state.following = true;
			setFree(state, false); // clears holding and moves the member back with the leader
		}
	}

	/** {@code true} if {@code word} appears in {@code text} as a whole word or word-prefix ("pull" matches "pulling"). */
	private static boolean containsWord(String text, String word)
	{
		return Pattern.compile("\\b" + Pattern.quote(word)).matcher(text).find();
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
	 * already ran before the return are untouched, and when {@link #DEBUG} is off this is a plain pass-through.
	 */
	private boolean gate(Member state, boolean allowed, String reason)
	{
		if (DEBUG)
		{
			state.raidGateReason = (allowed ? "GO/" : "HOLD/") + reason;
		}
		return allowed;
	}

	private boolean mayAttackRaid(Member state, Monster raid)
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
		if (_released.contains(ownerId))
		{
			return gate(state, true, "ALL_ATTACK_ORDER"); // explicit "all attack" order - the player accepted the risk
		}
		if (actsAsTank(state))
		{
			if (!state.pullOrdered)
			{
				// The boss is already on the party (the leader or a member body-pulled it): waiting for an order only
				// lets it chew on someone, so the tank goes in as if told "tank attack". A boss fighting strangers does
				// not count, and "hold"/"stop" still win because a holding member never reaches this gate.
				final Creature onParty = raid.getMostHated();
				if (!state.rescueHold.blocked(PhantomPartyManager::raidEncounterActive) && (onParty != null) && (onParty != state.npc) && isPartyMember(state, onParty))
				{
					state.pullOrdered = true;
					state.pullSince = System.currentTimeMillis();
					deliver(state, "it's on us, grabbing it");
					return gate(state, true, "TANK_RESCUE");
				}
				return gate(state, false, "TANK_NOT_ORDERED"); // tank waits for the "tank attack" order before pulling
			}
			if (raid.getMostHated() == state.npc)
			{
				_releasedRaidTargets.add(raidKey(ownerId, raid.getObjectId()));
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
		// Defend the leader: a minion whose most-hated is the PLAYER is attackable by everyone - the party helps
		// the human kill the thing that is chasing them (second Ruell attempt: the party watched, gated, while the
		// leader soloed a Wind add from 19% down and eventually died to it).
		if (raid.isRaidMinion() && (raid.getMostHated() == owner))
		{
			return gate(state, true, "DEFEND_LEADER");
		}
		final Member tank = findTankState(state);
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
					_releasedRaidTargets.add(humanKey);
					_humanTankLostAt.remove(humanKey);
					_noTankSince.remove(ownerId);
					return gate(state, true, "HUMAN_TANK_AGGRO");
				}
				// The human already pulled this mob and lost it: hold briefly so the leader can taunt it back, then
				// resume instead of waiting out the long no-tank countdown (FakePlayerRaidHumanTankGraceSeconds).
				if (_releasedRaidTargets.contains(humanKey))
				{
					final long lostNow = System.currentTimeMillis();
					final long lostAt = _humanTankLostAt.computeIfAbsent(humanKey, k -> lostNow);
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
				_noTankSince.remove(ownerId);
				return gate(state, false, "NO_TANK_IDLE_RAID");
			}
			final long noTankNow = System.currentTimeMillis();
			final Long since = _noTankSince.putIfAbsent(ownerId, noTankNow);
			if ((since != null) && ((noTankNow - since) >= NO_TANK_FAILOPEN_MS))
			{
				// No living tank for a while now - the corpse grace window expired unraised, or the party never
				// had one. Fail open instead of holding every non-tank member forever with no visible way out.
				if (_released.add(ownerId))
				{
					deliver(state, "no tank up, going in - say 'hold' to stop");
				}
				return gate(state, true, "NO_TANK_FAILOPEN");
			}
			final long waited = (since == null) ? 0 : (noTankNow - since);
			return gate(state, false, "NO_TANK_WAIT(" + (waited / 1000) + "/" + (NO_TANK_FAILOPEN_MS / 1000) + "s)");
		}
		_noTankSince.remove(ownerId);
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
			_releasedRaidTargets.add(key);
			return gate(state, true, "TANK_HAS_AGGRO");
		}
		// An ADD (raid minion), once opened, stays free for EVERY dps regardless of who currently holds it. The old
		// rule re-locked the add the moment a party member was most-hated on it - but a melee DD out-aggros the tank
		// on an add almost instantly, which (a) locked every OTHER DD out of that add (they all target the same
		// lowest-HP add, so only one ever fought and the rest stood idle) and (b) bounced the holder in and out as the
		// tank re-taunted (the "run to the add, run back, repeat" behaviour). The main BOSS keeps the strict rule so
		// dps still hold off it while it is loose on a squishy and the tank reclaims it.
		if (_releasedRaidTargets.contains(key) && (raid.isRaidMinion() || (hated == null) || !isPartyMember(state, hated)))
		{
			return gate(state, true, "TARGET_RELEASED");
		}
		// non-tank waits for the tank to own this exact raid mob/add - name who currently holds it, the usual culprit
		return gate(state, false, "BOSS_LOCKED(hate=" + describe(hated) + ")");
	}

	private boolean hasRaidRelease(Player owner)
	{
		if (owner == null)
		{
			return false;
		}
		final int ownerId = owner.getObjectId();
		if (_released.contains(ownerId))
		{
			return true;
		}
		for (Long key : _releasedRaidTargets)
		{
			if (raidOwnerId(key) == ownerId)
			{
				return true;
			}
		}
		return false;
	}

	private void clearRaidRelease(Player owner)
	{
		if (owner == null)
		{
			return;
		}
		final int ownerId = owner.getObjectId();
		_released.remove(ownerId);
		_releasedRaidTargets.removeIf(key -> raidOwnerId(key) == ownerId);
		_noTankSince.remove(ownerId); // fresh countdown for the next pull, not whatever was left over from the last one
		_humanTankLostAt.keySet().removeIf(key -> raidOwnerId(key) == ownerId);
	}

	/**
	 * Tank-death re-lock: pull the BOSS back behind the gate but keep already-released minions attackable. The old
	 * full {@link #clearRaidRelease} here starved the party to death in the Ruell wipe - every tank death (it died
	 * three times) re-locked every add, so DPS stood idle waiting for a tank that lived seconds at a time, and the
	 * fight produced almost no damage while the adds farmed the party. The adds are already ON the party; locking
	 * DPS out of them protects nothing.
	 */
	private void relockBoss(Player owner)
	{
		if (owner == null)
		{
			return;
		}
		final int ownerId = owner.getObjectId();
		_released.remove(ownerId);
		_releasedRaidTargets.removeIf(key ->
		{
			if (raidOwnerId(key) != ownerId)
			{
				return false;
			}
			final WorldObject obj = World.getInstance().findObject((int) (key & 0xffffffffL));
			return !(obj instanceof Monster) || !((Monster) obj).isRaidMinion(); // re-lock the boss (and anything gone); keep live adds open
		});
		_noTankSince.remove(ownerId);
		_humanTankLostAt.keySet().removeIf(key -> raidOwnerId(key) == ownerId);
	}

	private static long raidKey(int ownerId, int raidObjectId)
	{
		return (((long) ownerId) << 32) ^ (raidObjectId & 0xffffffffL);
	}

	private static int raidOwnerId(long key)
	{
		return (int) (key >> 32);
	}

	/** A member waiting on the tank's pull: stop attacking and stay near the leader (no target, so AutoUse stays quiet). */
	private void holdForPull(Member state)
	{
		stopServitorCombat(state.npc);
		final Player npc = state.npc;
		standIfSitting(npc);
		npc.setTarget(null);
		final WorldObject target = state.owner.getTarget();
		final Monster raid = ((target instanceof Monster) && ((Monster) target).isRaid()) ? (Monster) target : engagedRaid(state);
		// Only RANGED roles wait in the spread backline; a melee DD holding for the pull stays near the leader instead
		// of running 720 out to a ranged lane and back (it has nothing to do at range anyway).
		if (isRanged(state.role) && (raid != null) && positionRaidBackline(state, raid, RAID_BACKLINE_RANGE, RAID_BACKLINE_TOLERANCE))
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
	 * Against a raid boss it holds its slot on the ring around the boss instead ({@link #raidRing}).
	 * @return whether it is walking to its raid ring slot (the caller holds the cast this tick so it does not stop the walk)
	 */
	private boolean positionCaster(Member state, Monster target)
	{
		// A raid boss: the nuker holds its slot on the ring around it, at its spell reach (FPC-474).
		if (target.isRaid() && !target.isRaidMinion())
		{
			final RingMove ring = raidRing(state, target, casterReach(state), null, 0);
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
		if (target.isRaid() && positionRaidBackline(state, target, CASTER_CAST_RANGE, CASTER_RANGE_TOLERANCE))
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
	 * nuke (cast range {@link #CASTER_NUKE_MIN_RANGE} or more). Either way it is capped at {@link #CASTER_CAST_RANGE}.
	 * Close-range spells such as Aura Burn (150) only set the reach when the member has no ranged nuke at all, so one
	 * short spell never drags a whole caster into melee. A member with no attack spell falls back to the cap.
	 */
	private static int casterReach(Member state)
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
	private static boolean castsSpells(Member state)
	{
		return state.role.mage && PhantomManager.knowsAttackSpell(state.npc);
	}

	/**
	 * Holds ranged DPS/support in a spread raid backline instead of FOLLOWing the leader/tank into melee. The lane is
	 * based on the owner-side of the raid so the party stands in a familiar player-side arc, with stable per-member
	 * lateral offsets to reduce shared AoE hits and cast interruption from body-stacking.
	 * @return {@code true} if a move was issued and the caller should skip attacking/casting this tick
	 */
	private boolean positionRaidBackline(Member state, Monster raid, int desiredRange, int tolerance)
	{
		return positionRaidBackline(state, raid, desiredRange, tolerance, RAID_SPREAD_STEP);
	}

	private boolean positionRaidBackline(Member state, Monster raid, int desiredRange, int tolerance, int spreadStep)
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
		final Location destination = losStandPoint(npc, raid, nx, ny, perpX, perpY, desiredRange, lane);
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

	/** What {@link #raidRing} did this tick. */
	private enum RingMove
	{
		/** It is in its slot (or close enough): fight from here. */
		PLACED,
		/** It was sent towards its slot: skip this tick's action. */
		MOVED,
		/** No usable slot (a cramped room, the ring does not reach the anchor): the caller keeps its old placement. */
		FAILED
	}

	/** A boss's danger profile, read once from its skill list per template. */
	private PhantomRaidRing.Danger raidDanger(Monster boss)
	{
		return _raidDanger.computeIfAbsent(boss.getId(), id -> PhantomRaidDanger.danger(boss.getTemplate().getSkills().values()));
	}

	/** This member's slot on the ring and the ring's size: the owner's living ranged members, by object id. */
	private int[] ringSlot(Member state)
	{
		final List<Integer> ids = new ArrayList<>();
		for (Member other : _members.values())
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
	private RingMove raidRing(Member state, Monster boss, int reach, Creature keepNear, int keepRange)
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
	private boolean supportRaidPosition(Member state, Player tank)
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
	 * A ranged stand point at {@code desiredRange} from {@code target} on the {@code (nx,ny)} bearing with a lateral
	 * {@code lane} offset, but pulled inward toward the target until it has line of sight. A cramped raid room clips a
	 * far, fanned-out backline point behind a wall or the boss's own bulk, and the core silently rejects an offensive
	 * cast with no LOS, so a member parked there never lands a spell. Steps in along the bearing first (keeping the
	 * anti-stack fan when it can), then straight in without the fan, and finally falls back to a close point on the
	 * target line - being in melee AoE and casting beats standing far back doing nothing.
	 */
	private Location losStandPoint(Player npc, Creature target, double nx, double ny, double perpX, double perpY, int desiredRange, int lane)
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
	private void holdRaidHate(Member state, Monster focus)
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

	private boolean maintainThreat(Member state, Monster assistTarget)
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
		final List<Monster> loose = findLooseMobs(state);
		// Several mobs loose at once: the tank calls it (throttled) so the party hears the fight going sideways.
		if (loose.size() >= 3)
		{
			final PartyMood mood = mood(state.owner);
			final long barkNow = System.currentTimeMillis();
			if ((mood != null) && ((barkNow - mood.overwhelmedBarkAt) >= OVERWHELMED_BARK_COOLDOWN))
			{
				mood.overwhelmedBarkAt = barkNow;
				bark(state, "You're the tank and " + loose.size() + " mobs just slipped off you onto your party. Call it out in one very short line.", "can't hold them all, watch aggro");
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
				dbg("TAUNT " + npc.getName() + " casts Aggression on '" + victim.getName() + "' (was hating " + describe(victim.getMostHated()) + ")");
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
				dbg("TAUNT " + npc.getName() + " casts Aura of Hate near '" + victim.getName() + "' (was hating " + describe(victim.getMostHated()) + ")");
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

	/** {@code true} if the member knows the skill and can cast it right now (not on cooldown, enough MP). */
	static boolean castable(Player npc, Skill skill)
	{
		return (skill != null) && !npc.isSkillDisabled(skill) && (npc.getCurrentMp() >= skill.getMpConsume());
	}

	/** Use support servitors' native abilities, with hostile focus already authorized by the caller. */
	static boolean tryServitorUtility(Summon pet, Creature focus, boolean forceUse)
	{
		if ((pet == null) || !pet.isServitor() || pet.isDead() || pet.isCastingNow() || (pet.getOwner() == null) || pet.getOwner().isAlikeDead())
		{
			return false;
		}
		final List<Skill> skills = PetSkillData.getInstance().getKnownSkills(pet);
		// Heal and matching cures take priority over buffs, then the targeted Nightshade curse.
		for (int id : new int[] { 4707, 4701, 4704, 4699, 4700, 4702, 4703, 4705 })
		{
			for (Skill skill : skills)
			{
				if ((skill.getId() != id) || skill.isPassive() || pet.isSkillDisabled(skill))
				{
					continue;
				}
				final WorldObject target = servitorUtilityTarget(pet, skill, focus);
				if ((target != null) && skill.checkCondition(pet, target, false) && pet.checkDoCastConditions(skill))
				{
					pet.setTarget(target);
					if (pet.useMagic(skill, (id == 4705) && forceUse, false))
					{
						return true;
					}
				}
			}
		}
		return false;
	}

	private static WorldObject servitorUtilityTarget(Summon pet, Skill skill, Creature focus)
	{
		final int id = skill.getId();
		if (id == 4705)
		{
			return ((focus != null) && !focus.isAlikeDead() && (focus.getInstanceId() == pet.getInstanceId()) && !hasServitorSlot(focus, AbnormalType.DEBUFF_NIGHTSHADE)) ? focus : null;
		}
		final Player owner = pet.getOwner();
		final List<Player> friends = new ArrayList<>();
		friends.add(owner);
		if (owner.getParty() != null)
		{
			for (Player member : owner.getParty().getMembers())
			{
				if (member != owner)
				{
					friends.add(member);
				}
			}
		}
		final int range = (id == 4707) ? skill.getCastRange() : skill.getAffectRange();
		friends.removeIf(friend -> friend.isAlikeDead() || (friend.getInstanceId() != pet.getInstanceId()) || !Skill.addCharacter(pet, friend, range, false));
		if (id == 4707)
		{
			return friends.stream().filter(friend -> friend.getCurrentHpPercent() < 60).min(java.util.Comparator.comparingDouble(Player::getCurrentHpPercent)).orElse(null);
		}
		if ((id == 4701) || (id == 4704))
		{
			final Set<AbnormalType> slots = (id == 4701)
				? EnumSet.of(AbnormalType.ATTACK_TIME_UP, AbnormalType.HIT_DOWN, AbnormalType.PA_DOWN)
				: EnumSet.of(AbnormalType.SLEEP, AbnormalType.ROOT_MAGICALLY, AbnormalType.STUN, AbnormalType.PARALYZE, AbnormalType.SILENCE);
			return friends.stream().anyMatch(friend -> friend.getEffectList().getDebuffs().stream().anyMatch(info -> slots.contains(info.getSkill().getAbnormalType()))) ? pet : null;
		}
		final AbnormalType slot = ((id == 4699) || (id == 4700)) ? AbnormalType.BUFF_QUEEN_OF_CAT : AbnormalType.BUFF_UNICORN_SERAPHIM;
		if (friends.isEmpty() || friends.stream().allMatch(friend -> hasServitorSlot(friend, slot)))
		{
			return null; // these alternatives share a native slot; never alternate them on a buffed party
		}
		int preferred = (slot == AbnormalType.BUFF_QUEEN_OF_CAT) ? 4699 : (friends.stream().anyMatch(friend -> friend.getCurrentMpPercent() < 70) ? 4702 : 4703);
		for (Player friend : friends)
		{
			for (BuffInfo info : friend.getEffectList().getBuffs())
			{
				if (info.getSkill().getAbnormalType() == slot)
				{
					preferred = info.getSkill().getId(); // preserve the current party variant when filling missing buffs
				}
			}
		}
		final int chosen = preferred;
		return ((id == chosen) || PetSkillData.getInstance().getKnownSkills(pet).stream().noneMatch(known -> known.getId() == chosen)) ? pet : null;
	}

	private static boolean hasServitorSlot(Creature creature, AbnormalType slot)
	{
		return creature.getEffectList().getEffects().stream().anyMatch(info -> info.getSkill().getAbnormalType() == slot);
	}

	/** New preparation/upkeep paths must obey native resources and XML conditions, including initial MP. */
	static boolean canCastSupportSkill(Player npc, Skill skill, WorldObject target)
	{
		return (skill != null) && !npc.isDead() && !npc.isSkillDisabled(skill)
			&& ((skill.getId() != PhantomServitorRules.SUMMON_FRIEND) || ((target instanceof Player) && canSummonFriendTarget(npc, (Player) target)))
			&& skill.checkCondition(npc, target, false) && npc.checkDoCastConditions(skill);
	}

	/** Preflight the native CallPc effect's completion gates before spending its 450-second reuse. */
	static boolean canSummonFriendTarget(Player caster, Player target)
	{
		if ((target == caster) || target.isAlikeDead() || target.isInStoreMode() || target.isRooted() || target.isInCombat()
			|| target.isInOlympiadMode() || Olympiad.getInstance().isRegisteredInComp(target) || target.isFestivalParticipant()
			|| target.isOnEvent() || target.inObserverMode() || target.isInsideZone(ZoneId.NO_SUMMON_FRIEND) || target.isInsideZone(ZoneId.JAIL))
		{
			return false;
		}
		if (caster.getInstanceId() > 0)
		{
			final Instance instance = InstanceManager.getInstance().getInstance(caster.getInstanceId());
			if (!GeneralConfig.ALLOW_SUMMON_IN_INSTANCE || (instance == null) || !instance.isSummonAllowed())
			{
				return false;
			}
		}
		if (caster.isIn7sDungeon())
		{
			final SevenSigns signs = SevenSigns.getInstance();
			final int cabal = signs.getPlayerCabal(target.getObjectId());
			return signs.isSealValidationPeriod() ? (cabal == signs.getCabalHighestScore()) : (cabal != SevenSigns.CABAL_NULL);
		}
		return true;
	}

	/** Owner standdown must also stop the independently driven servitor. */
	static void stopServitorCombat(Player npc)
	{
		final Summon pet = npc.getSummon();
		if (pet != null)
		{
			pet.abortAttack();
			pet.abortCast();
			pet.setTarget(null);
			pet.getAI().setIntention(Intention.IDLE);
		}
	}

	/** Lazily resolves the tank's two taunt skills from its known list (it may know one, both, or neither). */
	private void resolveTaunts(Member state)
	{
		if (state.tauntLookedUp)
		{
			return;
		}
		state.tauntLookedUp = true;
		state.aggression = state.npc.getKnownSkill(AGGRESSION_ID);
		state.auraOfHate = state.npc.getKnownSkill(AURA_OF_HATE_ID);
	}

	// ===== Class competence (Bucket 2): songs/dances, panic buttons, discipline, positioning, CC =====

	/**
	 * Knight cubic upkeep. Walks the member's wanted list (at most its Cubic Mastery limit) and summons the first cubic
	 * that is not out. Plain upkeep waits until nothing is hitting the knight, since the 6s cast mid-pull would leave
	 * the party untanked; a cubic the leader just asked for is summoned at once. Cubics act on their own once out
	 * (stock {@link Cubic} tasks), so nothing else is needed here.
	 * @return {@code true} if the member is busy with a summon this tick
	 */
	private boolean maintainCubics(Member state)
	{
		final Player npc = state.npc;
		final List<Integer> wanted = wantedCubics(state);
		if (wanted.isEmpty())
		{
			return false;
		}
		// A recruited phantom's D crystals are topped up; a Living Population knight carries what it bought (cold sim 4.0).
		// FPC-409: a companion is a real saved character, so it never gets free crystals either.
		final boolean freeCrystals = !(PhantomManager.livingBuysCrystals() && PhantomManager.getInstance().isLivingPopulation(npc)) && !PhantomManager.getInstance().isCompanion(npc);
		return summonMissingCubic(npc, wanted, state.urgentCubic, npc.isAttackingNow() || underAttack(npc), freeCrystals, skillId ->
		{
			if (state.urgentCubic == skillId)
			{
				state.urgentCubic = 0;
			}
		}, skill -> castManaged(state, skill));
	}

	/**
	 * Summons the first wanted cubic that is not out (the body of {@link #maintainCubics}, shared with the Living Population hunters, PhantomManager.tendHunterCubics).
	 * @param npc the caster
	 * @param wanted its wanted cubic summon skills, in order (at most {@link #cubicLimit} of them count)
	 * @param urgent the summon the leader just asked for, 0 for none: it is cast even while something is hitting the caster
	 * @param busy something is hitting the caster or it is attacking: plain upkeep waits
	 * @param freeCrystals a recruited member's D crystals are topped up for free when it runs short; a Living Population hunter or an .alt companion carries what it has, and waits without them
	 * @param present called with each wanted cubic found already out
	 * @param cast casts the summon (the target is set to the caster first); its result is not read, as before
	 * @return {@code true} if the caster is busy with a summon this tick
	 */
	static boolean summonMissingCubic(Player npc, List<Integer> wanted, int urgent, boolean busy, boolean freeCrystals, IntConsumer present, Predicate<Skill> cast)
	{
		final int limit = cubicLimit(npc);
		int slot = 0;
		for (int skillId : wanted)
		{
			if (slot++ >= limit)
			{
				break;
			}
			if (npc.getCubicById(CUBIC_BY_SKILL.get(skillId)) != null)
			{
				present.accept(skillId);
				continue;
			}
			if (busy && (urgent != skillId))
			{
				continue;
			}
			final Skill skill = npc.getKnownSkill(skillId);
			if (!castable(npc, skill))
			{
				continue; // on reuse or short of MP - retried on a later tick
			}
			final boolean lacksCrystals = npc.getInventory().getInventoryItemCount(CUBIC_CRYSTAL_ID, -1) < skill.getItemConsumeCount();
			if (lacksCrystals && !freeCrystals)
			{
				continue; // out of crystals: it buys more in town (ColdLife.buyCrystals)
			}
			if (!readyToCast(npc))
			{
				return true; // stand up first; the summon lands next tick
			}
			// Free a slot held by a cubic the leader swapped out, so the stock summon doesn't evict a random wanted one.
			if (npc.getCubics().size() >= limit)
			{
				for (Integer held : new ArrayList<>(npc.getCubics().keySet()))
				{
					if (!isWantedCubic(wanted, held))
					{
						dismissCubic(npc, held);
						break;
					}
				}
			}
			if (lacksCrystals)
			{
				// No actor: an actor fires ON_PLAYER_ITEM_ADD, which the loot tracker would record, so "return loot"
				// would hand the leader the knight's summoning crystals.
				npc.getInventory().addItem(ItemProcessType.REWARD, CUBIC_CRYSTAL_ID, CUBIC_CRYSTAL_STOCK, null, null);
			}
			npc.setTarget(npc);
			cast.test(skill);
			return true;
		}
		return false;
	}

	/**
	 * Handles a cubic order from the leader. One cubic named: summon it (or, with a drop word, remove it). Two named
	 * ("swap life for storm"): the first goes, the second comes in. When the wanted list is full, a new cubic replaces
	 * the oldest non-core one, or the core itself when that is the only one out. No cubic named: report status.
	 */
	private void handleCubicOrder(Member state, String text, boolean addressed)
	{
		final Player npc = state.npc;
		final List<Integer> wanted = wantedCubics(state);
		final List<Integer> named = namedCubics(text);
		if (named.isEmpty())
		{
			deliver(state, cubicStatus(state));
			return;
		}
		for (int skillId : named)
		{
			if (npc.getKnownSkill(skillId) == null)
			{
				// A party-wide ask for a cubic another knight here has: let that knight answer instead of this one saying no.
				if (addressed || !partyKnightKnows(state, skillId))
				{
					deliver(state, "i don't have " + cubicName(skillId) + " cubic");
				}
				return;
			}
		}
		final int incoming = named.get(named.size() - 1);
		if ((named.size() == 1) && DROP_CUBIC.matcher(text).find())
		{
			if (wanted.remove(Integer.valueOf(incoming)))
			{
				dismissCubic(npc, CUBIC_BY_SKILL.get(incoming));
				if (state.urgentCubic == incoming)
				{
					state.urgentCubic = 0;
				}
				deliver(state, "ok, " + cubicName(incoming) + " cubic is gone");
			}
			else
			{
				deliver(state, "i don't have " + cubicName(incoming) + " cubic out");
			}
			return;
		}
		String swapped = null;
		if (named.size() > 1)
		{
			final int outgoing = named.get(0);
			if (wanted.remove(Integer.valueOf(outgoing)))
			{
				dismissCubic(npc, CUBIC_BY_SKILL.get(outgoing));
				swapped = cubicName(outgoing);
			}
		}
		if (wanted.contains(incoming))
		{
			if (npc.getCubicById(CUBIC_BY_SKILL.get(incoming)) == null)
			{
				state.urgentCubic = incoming; // wanted but expired or lost: summon it now rather than at the next lull
				deliver(state, "summoning " + cubicName(incoming) + " cubic");
			}
			else
			{
				deliver(state, ((swapped != null) ? "ok, " + swapped + " cubic is gone - " : "") + cubicName(incoming) + " cubic is already on");
			}
			return;
		}
		final int limit = cubicLimit(npc);
		final int core = coreOrFirstCubic(npc);
		while (!wanted.isEmpty() && (wanted.size() >= limit))
		{
			int outgoing = wanted.get(0);
			for (int id : wanted)
			{
				if (id != core)
				{
					outgoing = id; // the oldest non-core cubic goes first
					break;
				}
			}
			wanted.remove(Integer.valueOf(outgoing));
			dismissCubic(npc, CUBIC_BY_SKILL.get(outgoing));
			swapped = cubicName(outgoing);
		}
		wanted.add(incoming);
		state.urgentCubic = incoming;
		deliver(state, (swapped != null) ? "swapping " + swapped + " for " + cubicName(incoming) + " cubic" : "summoning " + cubicName(incoming) + " cubic");
	}

	/** The member's wanted cubic list, created on first use with just its core cubic (or its level 40 one before 43). */
	private List<Integer> wantedCubics(Member state)
	{
		synchronized (state)
		{
			if (state.cubics == null)
			{
				state.cubics = new CopyOnWriteArrayList<>();
				final int first = coreOrFirstCubic(state.npc);
				if (first != 0)
				{
					state.cubics.add(first);
				}
			}
			return state.cubics;
		}
	}

	/** The knight's core cubic (Life / Vampiric), else its level 40 cubic (Storm / Phantom), else 0 for a non-knight. */
	private static int coreOrFirstCubic(Player npc)
	{
		return PhantomServitorRules.coreCubic(skillId -> npc.getKnownSkill(skillId) != null);
	}

	/** How many cubics the member may have out at once (Cubic Mastery: 1, then 2 at 43, then 3 at 55). */
	static int cubicLimit(Player npc)
	{
		return Math.max(1, npc.getStat().getMaxCubicCount());
	}

	private static boolean isWantedCubic(List<Integer> wanted, int cubicId)
	{
		for (int skillId : wanted)
		{
			if (CUBIC_BY_SKILL.get(skillId) == cubicId)
			{
				return true;
			}
		}
		return false;
	}

	/** Removes a cubic the same way the stock summon does when it replaces one. */
	private static void dismissCubic(Player npc, int cubicId)
	{
		final Cubic cubic = npc.getCubicById(cubicId);
		if (cubic != null)
		{
			cubic.stopAction();
			cubic.cancelDisappear();
			npc.getCubics().remove(cubicId);
			npc.broadcastUserInfo();
		}
	}

	/** {@code true} if another partied member of the same leader knows this cubic summon. */
	private boolean partyKnightKnows(Member state, int skillId)
	{
		for (Member other : _members.values())
		{
			if ((other != state) && (other.owner == state.owner) && other.partied && (other.npc.getKnownSkill(skillId) != null))
			{
				return true;
			}
		}
		return false;
	}

	/** "cubics up: life. can also do storm, attractive" - what is kept up and what else the knight could summon. */
	private String cubicStatus(Member state)
	{
		final List<Integer> wanted = wantedCubics(state);
		final List<String> up = new ArrayList<>();
		final List<String> spare = new ArrayList<>();
		for (int skillId : CUBIC_BY_SKILL.keySet())
		{
			if (wanted.contains(skillId))
			{
				up.add(cubicName(skillId));
			}
			else if (state.npc.getKnownSkill(skillId) != null)
			{
				spare.add(cubicName(skillId));
			}
		}
		final String kept = up.isEmpty() ? "no cubics up" : "cubics up: " + String.join(", ", up);
		return spare.isEmpty() ? kept : kept + ". can also do " + String.join(", ", spare) + " - just ask";
	}

	/** Cubic summon skill ids named in {@code text}, in the order they appear ("swap life for storm" -> life, storm). */
	private static List<Integer> namedCubics(String text)
	{
		final Map<Integer, Integer> at = new HashMap<>();
		for (int skillId : CUBIC_BY_SKILL.keySet())
		{
			int index = -1;
			for (String token : cubicTokens(skillId))
			{
				final int found = text.indexOf(token);
				if ((found >= 0) && ((index < 0) || (found < index)))
				{
					index = found;
				}
			}
			if (index >= 0)
			{
				at.put(skillId, index);
			}
		}
		final List<Integer> named = new ArrayList<>(at.keySet());
		named.sort((a, b) -> Integer.compare(at.get(a), at.get(b)));
		return named;
	}

	private static String[] cubicTokens(int skillId)
	{
		switch (skillId)
		{
			case SUMMON_STORM_CUBIC:
			{
				return new String[]
				{
					"storm"
				};
			}
			case SUMMON_VAMPIRIC_CUBIC:
			{
				return new String[]
				{
					"vampiric",
					"vamp"
				};
			}
			case SUMMON_PHANTOM_CUBIC:
			{
				return new String[]
				{
					"phantom"
				};
			}
			case SUMMON_LIFE_CUBIC:
			{
				return new String[]
				{
					"life"
				};
			}
			case SUMMON_VIPER_CUBIC:
			{
				return new String[]
				{
					"viper"
				};
			}
			case SUMMON_BINDING_CUBIC:
			{
				return new String[]
				{
					"binding"
				};
			}
			case SUMMON_AQUA_CUBIC:
			{
				return new String[]
				{
					"aqua"
				};
			}
			case SUMMON_SPARK_CUBIC:
			{
				return new String[]
				{
					"spark"
				};
			}
			default:
			{
				return new String[]
				{
					"attractive",
					"attract"
				};
			}
		}
	}

	private static String cubicName(int skillId)
	{
		return cubicTokens(skillId)[0];
	}

	/**
	 * SWS/BD song/dance upkeep. First honours any explicit by-name request ({@link Member#pendingSong}); otherwise
	 * resolves the member's rotation once (the role's priority list filtered to what it actually knows, capped at its
	 * music-pool share by {@link #songRotationCap}); then each tick the first song that has fully lapsed on the member
	 * itself is recast on the party (it waits for the cycle to die rather than refreshing early, to save mana). Below
	 * 2nd class (no songs known yet) this costs nothing after the first lookup.
	 * @return {@code true} if a song is mid-cast or was just fired - the caller skips fighting this tick
	 */
	private boolean maintainSongs(Member state)
	{
		if ((state.role != PartyRole.SINGER) && (state.role != PartyRole.DANCER))
		{
			return false;
		}
		final Player npc = state.npc;
		if (npc.isCastingNow())
		{
			return true; // a song is mid-cast - don't clobber it with an attack intention
		}
		// On-demand SPECIFIC song/dance ("dance of fire pls"): cast it now, in or out of combat, even if it's outside
		// the auto rotation. Handled before the fight-time gate so a named request lands while resting too.
		if (state.pendingSong != null)
		{
			final Skill song = state.pendingSong;
			if (castable(npc, song))
			{
				if (!readyToCast(npc))
				{
					return true; // stand up first; cast next tick (pendingSong kept so the order isn't lost)
				}
				npc.setTarget(npc);
				if (castManaged(state, song))
				{
					state.pendingSong = null;
				}
				return true;
			}
			state.pendingSong = null; // can't cast it right now (out of MP / disabled / dancer without duals) - drop it
		}
		if (!state.songsLookedUp)
		{
			state.songsLookedUp = true;
			state.songs = resolveSongs(state);
		}
		if ((state.songs == null) || state.songs.isEmpty())
		{
			return false;
		}
		// Songs/dances are FIGHT-time only: 2-minute effects kept up outside combat just drain the singer's MP
		// for nothing (the Ruell run's SWS walked to the boss singing and arrived at 0% MP, then never sang in
		// the fight). Out of combat the rotation runs only on an explicit "sing"/"dance" order from the player.
		if (!state.songsRequested && !npc.isInCombat() && !((state.owner != null) && state.owner.isInCombat()) && !raidEngaged(state))
		{
			return false;
		}
		for (Skill song : state.songs)
		{
			final BuffInfo info = npc.getEffectList().getBuffInfoBySkillId(song.getId());
			// Wait for the song/dance to fully lapse before rebuilding it (info == null), rather than topping it up
			// a few seconds early like the long buffs do - letting the cycle die first is what keeps a music class's
			// mana drain low over a long fight.
			if ((info == null) && castable(npc, song))
			{
				if (!readyToCast(npc))
				{
					return true; // getting up first; cast on the next tick
				}
				npc.setTarget(npc);
				castManaged(state, song);
				return true;
			}
		}
		state.songsRequested = false; // rotation is fresh - an on-demand request is fulfilled
		return false;
	}

	/**
	 * The songs/dances this member will keep running: its role's priority list (dancers feed the casters first in
	 * a mage-heavy comp), filtered to what it actually knows, capped at its share of the music pool (see
	 * {@link #songRotationCap}). A dancer holding anything but dual swords gets no rotation at all - every dance
	 * hard-requires equipped duals ({@code <using kind="DUAL"/>}), so trying would just wedge it in a rejected-cast
	 * loop instead of fighting.
	 */
	private List<Skill> resolveSongs(Member state)
	{
		final Player npc = state.npc;
		final int[] priority;
		if (state.role == PartyRole.DANCER)
		{
			final Weapon weapon = npc.getActiveWeaponItem();
			if ((weapon == null) || (weapon.getItemType() != WeaponType.DUAL))
			{
				return null;
			}
			priority = (partyCasterCount(state) >= 2) ? DANCER_DANCES_MAGE : DANCER_DANCES;
		}
		else
		{
			priority = SINGER_SONGS;
		}
		final int cap = songRotationCap(state);
		final List<Skill> songs = new ArrayList<>();
		for (int id : priority)
		{
			final Skill known = npc.getKnownSkill(id);
			if (known != null)
			{
				songs.add(known);
				if (songs.size() >= cap)
				{
					break;
				}
			}
		}
		return songs;
	}

	/**
	 * How many songs/dances this member keeps up automatically: its share of the target's
	 * {@value #MUSIC_POOL_SLOTS}-slot music pool (MaxDanceAmount). Songs and dances share that one pool and evict
	 * oldest-first when it overflows, so when the party fields more than one music class (a SwS AND a BD) the pool
	 * is split between them - otherwise their full rotations would keep evicting each other on shared targets in an
	 * endless re-cast loop. Solo music class: the whole pool (still bounded by what the member has actually learned,
	 * which resolveSongs applies). Members are all recruited before the first fight, so this count is stable by the
	 * time the rotation is resolved.
	 */
	private int songRotationCap(Member state)
	{
		int musicClasses = 0;
		for (Member m : _members.values())
		{
			if ((m.owner == state.owner) && ((m.role == PartyRole.SINGER) || (m.role == PartyRole.DANCER)))
			{
				musicClasses++;
			}
		}
		return Math.max(1, MUSIC_POOL_SLOTS / Math.max(1, musicClasses));
	}

	/**
	 * A specific song/dance the message asks for by name, resolved against what this member actually knows (so a
	 * singer only matches songs and a dancer only dances). Matches the full skill name ("dance of fire") or its
	 * distinctive word ("fire", "fury", "vampire", "hunter"), so "sing song of wind", "dance of the vampire" and
	 * "give me fury" all resolve. Longest match wins. Returns {@code null} if the line names no song/dance it knows.
	 */
	private static Skill requestedSong(Player npc, String text)
	{
		final String message = normalizeWords(text);
		Skill best = null;
		int bestLength = 0;
		for (Skill skill : npc.getAllSkills())
		{
			if ((skill == null) || !skill.isDance()) // songs and dances both report isDance() == true
			{
				continue;
			}
			final String name = normalizeWords(skill.getName()); // e.g. " dance of fire "
			if (message.contains(name) && (name.length() > bestLength))
			{
				best = skill;
				bestLength = name.length();
				continue;
			}
			// Distinctive tail: drop a leading "song of (the) " / "dance of (the) " so "fire"/"vampire"/"hunter" match.
			final String tail = normalizeWords(skill.getName().toLowerCase().replaceFirst("^(song|dance) of (the )?", ""));
			if ((tail.trim().length() >= 4) && message.contains(tail) && (tail.length() > bestLength))
			{
				best = skill;
				bestLength = tail.length();
			}
		}
		return best;
	}

	/** Lowercases, strips punctuation and collapses whitespace, wrapped in single spaces for whole-word contains-checks. */
	private static String normalizeWords(String text)
	{
		return " " + text.toLowerCase().replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim() + " ";
	}

	/** How caster-heavy this party is: a mage leader plus its nuker members (drives the dancer's rotation choice). */
	private int partyCasterCount(Member state)
	{
		int count = ((state.owner != null) && state.owner.isMageClass()) ? 1 : 0;
		for (Member m : _members.values())
		{
			if ((m.owner == state.owner) && m.role.mage && !m.isSupport())
			{
				count++;
			}
		}
		return count;
	}

	/**
	 * Parks skills the manager casts by hand out of the AutoUse lists at recruit time. Ultimate Defense is a
	 * SELF-target continuous buff, so {@code registerAutoSkills} queued it as an auto-buff - and AutoUse re-cast
	 * it the moment it was off cooldown, burning the tank's panic button on trash at full HP. The party manager
	 * pops it itself at low HP instead (see {@link #maybeSurvival}).
	 */
	private static void parkPanicButtons(Member member)
	{
		if (member.role == PartyRole.TANK)
		{
			member.npc.getAutoUseSettings().getAutoBuffs().remove(Integer.valueOf(UD_SKILL_ID));
		}
	}

	/** Returns hand-managed skills to the AutoUse lists when a member leaves party service (a released friend resumes its ambient life). */
	private static void restoreAutoSkills(Member state)
	{
		final Player npc = state.npc;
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
	private static boolean manageArcherMp(Member state)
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

	/**
	 * DAGGER rear positioning: slide to the target's back arc while it's busy with someone else (backstab-style
	 * crits land from behind; face-tanking is how daggers die), face-fight only when the mob turns on the dagger
	 * itself. Gives up after a few blocked attempts (mob backed into a wall) rather than circling forever.
	 * @return {@code true} while repositioning - the caller skips re-issuing the attack this tick
	 */
	private boolean positionRear(Member state, Monster target)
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
		if ((state.cc == null) || !castable(npc, state.cc))
		{
			return false;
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
	private Monster attackerOnMe(Member state, Monster focus)
	{
		return attackerOnMe(state, focus, true);
	}

	/** The party's current kill target - the leader's live monster target - so a support won't CC the mob being killed. */
	private Monster leaderFocus(Member state)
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
	private Monster attackerOnMe(Member state, Monster focus, boolean deferToTank)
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

	/** The best control skill this member can peel with, resolved once (archers stun/slow, casters sleep/root). */
	private Skill peelControl(Member state)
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
	private static boolean peels(Member state)
	{
		return (state.role == PartyRole.ARCHER) || (state.role == PartyRole.NUKER);
	}

	/**
	 * {@code true} when kiting is no longer the right answer and the member should just kill what is on it: it is
	 * losing the exchange (own HP under {@link #PEEL_SELF_HP_PERCENT}), or the attacker is nearly dead anyway
	 * ({@link #PEEL_EXECUTE_PERCENT}) so finishing it is quicker than fleeing it. Survival outranks focus fire.
	 */
	private boolean shouldEscalatePeel(Member state, Monster attacker)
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
		final Skill control = peelControl(state);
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

	/**
	 * Steps a ranged member directly away from {@code threat}, throttled so it doesn't re-path every tick.
	 * @return {@code true} if a disengage move was issued (or one is still running) - the caller must skip
	 *         engaging, since an ATTACK intention would cancel it
	 */
	private boolean kiteAwayFrom(Member state, Monster threat)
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
		final int desired = (state.role == PartyRole.ARCHER) ? archerHoldRange(state) : CASTER_CAST_RANGE;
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
			dbg("PEEL " + roleLabel(npc) + " '" + npc.getName() + "' steps back from '" + threat.getName() + "' (was " + (int) distance + " away, capped step " + step + ")");
		}
		npc.setRunning();
		npc.getAI().setIntention(Intention.MOVE_TO, GeoEngine.getInstance().getValidLocation(npc, new Location(standX, standY, npc.getZ())));
		return true;
	}

	/**
	 * Self-preservation for a SUPPORT (healer/buffer). The support's answer to being attacked is the opposite of
	 * the ranged DD's: it never fights back (its damage is irrelevant and hitting things makes more hate), and it
	 * retreats <b>towards</b> its protector rather than away - running off alone would drag it out of heal range,
	 * whereas dragging the mob to the tank/melee is exactly how a human support survives without a tank holding it.
	 * <ol>
	 * <li><b>Disable</b> it - sleep/root/trance, whatever this class actually knows.</li>
	 * <li><b>Fall back</b> to the tank (or the nearest melee, or the leader), so someone who can take the hit does.</li>
	 * </ol>
	 * @return {@code true} if it acted this tick - the caller returns, since re-issuing routine upkeep would cancel
	 *         the retreat move
	 */
	private boolean supportDefend(Member state)
	{
		final Player npc = state.npc;
		// Resolve the party's current kill target (the leader's monster target) and pass it in, so the "don't control
		// the mob we're killing" exclusion in attackerOnMe actually applies - otherwise a healer that pulled hate off
		// the focus could Sleep/Root it and throw away the party's focus damage (or wake a sleeper it just controlled).
		final Monster attacker = attackerOnMe(state, leaderFocus(state));
		if (attacker == null)
		{
			return false;
		}
		// (1) Shut it down if this class knows how. Never the party's kill target (that would throw away the
		// party's damage) - attackerOnMe already excludes a focus, and a slept mob is skipped below.
		final long now = System.currentTimeMillis();
		final Skill control = supportControl(state);
		if ((control != null) && ((now - state.lastPeelControlAt) >= PEEL_CONTROL_COOLDOWN_MS) && castable(npc, control) //
			&& !attacker.isSleeping() && !attacker.isRooted() && (npc.calculateDistance2D(attacker) <= control.getCastRange()) && PhantomBuffs.canAffordReagent(npc, control))
		{
			if (!readyToCast(npc))
			{
				return true; // getting up first
			}
			state.lastPeelControlAt = now;
			if (DEBUG)
			{
				dbg("PEEL " + roleLabel(npc) + " '" + npc.getName() + "' casts " + control.getName() + " on '" + attacker.getName() + "' that is attacking it");
			}
			npc.setTarget(attacker);
			castManaged(state, control);
			return true;
		}
		// (2) Retreat to whoever can take it off us. Not away into open ground - a support that runs off is a
		// support out of range, and the mob follows it anyway.
		return fallBackToProtector(state, attacker);
	}

	/** The disable a support peels with, resolved once: Sleep, Dryad Root, Trance or the Orc Dreaming Spirit. */
	private Skill supportControl(Member state)
	{
		if (!state.peelControlLookedUp)
		{
			state.peelControlLookedUp = true;
			for (int id : SUPPORT_CONTROL_PRIORITY)
			{
				final Skill known = state.npc.getKnownSkill(id);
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
	 * Walks a support back to the party member best able to take the mob off it - the tank first, then any melee,
	 * then the leader. Throttled like the ranged kite so it doesn't re-path every tick.
	 * @return {@code true} if a retreat move was issued or is still running
	 */
	private boolean fallBackToProtector(Member state, Monster threat)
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
		for (Member m : _members.values())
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
			dbg("PEEL " + roleLabel(npc) + " '" + npc.getName() + "' falls back to " + describe(protector) + " with '" + threat.getName() + "' on it");
		}
		npc.setRunning();
		npc.getAI().setIntention(Intention.MOVE_TO, GeoEngine.getInstance().getValidLocation(npc, new Location(protector.getX(), protector.getY(), protector.getZ())));
		return true;
	}

	// ===== Class playstyle (data-driven per-class combat, PhantomPlaystyles.xml) =====

	/**
	 * MP floor below which a member stops spending on playstyle skills (PANIC/LIMIT are exempt - a panic
	 * button is exactly what a nearly-dry member should still be able to press).
	 * <p>
	 * What a member does BELOW its floor differs by role, and the floors are picked to match: a melee or
	 * archer keeps auto-attacking (much cheaper than skills, so it still contributes and its MP regenerates back
	 * over the floor on its own - a bow's small per-shot MP is handled at the true-starvation end by
	 * {@link #manageArcherMp}), while a caster stops entirely and sits to recharge. So a caster's floor is
	 * pinned to {@link #CASTER_MIN_MP} - the same mark at which {@code engageFocus} drops its target and
	 * hands it to {@code restForMp} - otherwise it would spend the gap between the two standing at cast
	 * range doing nothing at all.
	 */
	private static int mpReserve(PartyRole role)
	{
		if (role == PartyRole.ARCHER)
		{
			return ARCHER_SKILL_PARK_MP; // 30%: back to plain soulshotted bow fire (cheap per-shot MP; manageArcherMp guards true starvation)
		}
		return role.mage ? CASTER_MIN_MP : 10; // a caster casts right down to the mark where it sits to rest
	}

	/**
	 * Whether SOMEONE in this member's party could actually rescue it from a self-endangering LIMIT - the gate for
	 * those skills. Scans the whole roster, not just recruited HEALER members: the human leader counts (on an offline
	 * server they are often a healer class standing in range), and so does any secondary healer (a support with a
	 * usable heal). "Ready" still means the candidate is alive, within {@link #SUPPORT_RANGE}, has meaningful MP, can
	 * act, and holds a usable targeted heal - the same range / MP / disabled-state bar as before, now roster-wide.
	 */
	private boolean healerReady(Member state)
	{
		// The human leader first - the cheapest check and the one the old role-only scan missed entirely.
		if (isReadyHealer(state.npc, state.owner))
		{
			return true;
		}
		for (Member m : _members.values())
		{
			if ((m.owner != state.owner) || !m.partied || (m.npc == state.npc))
			{
				continue; // other party's member, not yet partied, or this member itself (it can't heal its own limit)
			}
			if (isReadyHealer(state.npc, m.npc))
			{
				return true;
			}
		}
		return false;
	}

	/** A candidate that could answer a LIMIT endangering {@code endangered}: alive, close, MP left, able to act, and holding a usable party heal. */
	private boolean isReadyHealer(Player endangered, Player candidate)
	{
		if ((candidate == null) || candidate.isDead() || (candidate.getCurrentMpPercent() <= 25))
		{
			return false;
		}
		if (endangered.calculateDistance2D(candidate) > SUPPORT_RANGE)
		{
			return false;
		}
		// Can't act (stunned/rooted-out/paralyzed/all skills disabled) - can't answer a limit in time.
		if (candidate.isAllSkillsDisabled() || candidate.isStunned() || candidate.isSleeping() || candidate.isParalyzed())
		{
			return false;
		}
		return hasUsablePartyHeal(candidate);
	}

	/** True if {@code p} knows a learned heal it could throw on a partner right now - targeted (not self-only), affordable, and off cooldown. */
	private boolean hasUsablePartyHeal(Player p)
	{
		for (Skill skill : p.getAllSkills())
		{
			if ((skill == null) || !skill.hasEffectType(EffectType.HEAL, EffectType.CPHEAL))
			{
				continue;
			}
			final TargetType tt = skill.getTargetType();
			if ((tt == TargetType.SELF) || (tt == TargetType.NONE))
			{
				continue; // a self-only heal can't rescue the endangered member
			}
			if (p.isSkillDisabled(skill) || (p.getCurrentMp() < skill.getMpConsume()))
			{
				continue;
			}
			return true;
		}
		return false;
	}

	/**
	 * One playstyle decision for this member against {@code focus}: asks the engine for the first listed skill
	 * whose moment has come and hand-casts it with the usual guards. A member whose class has no playstyle (or
	 * whose moment hasn't come) returns {@code false} and fights on with plain attacks.
	 * @return {@code true} if a cast launched - the caller skips the attack re-issue this tick; {@code false} when nothing
	 *         fitted or the server refused the cast
	 */
	private boolean tryPlaystyle(Member state, Creature focus)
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
			return true;
		}
		// Refused: rest the skill briefly instead of retrying every tick, put the target back on the mob (a refused
		// self-cast left it on the member itself) and report no cast, so the caller swings this tick instead of idling.
		PhantomPlaystyleEngine.markRejected(state.play, action);
		npc.setTarget(focus);
		return false;
	}

	/** Support and manager-owned tactics use the same execution lifecycle as offensive playstyle actions. */
	private static boolean castManaged(Member state, Skill skill)
	{
		final Player npc = state.npc;
		if (!FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER)
		{
			npc.doCast(skill);
			return true;
		}
		final Creature selected = (npc.getTarget() instanceof Creature creature) ? creature : npc;
		final Creature target = ((skill.getTargetType() == TargetType.SELF) || (skill.getTargetType() == TargetType.PARTY)) ? npc : selected;
		final PhantomPlaystyleEngine.CastAction action = new PhantomPlaystyleEngine.CastAction(skill, target, false, 0, skill.getId(), 0, 1000, 0);
		return PhantomCombatActions.execute(npc, null, state.play, action, false) == PhantomCombatController.Outcome.STARTED;
	}

	private static boolean castClaimedBuff(Member state, Creature target, Skill buff)
	{
		if (castManaged(state, buff))
		{
			return true;
		}
		PhantomBuffs.releaseBuff(target.getObjectId(), buff, state.npc.getObjectId());
		return false;
	}

	/** Living mobs near the tank whose most-hated is a squishy party member (aggro slipped onto a healer/caster/leader). */
	private List<Monster> findLooseMobs(Member state)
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

	/** {@code true} if {@code who} is a member of this tank's party (so a mob on it is a threat to protect against). */
	private boolean isPartyMember(Member state, Creature who)
	{
		if (!who.isPlayer() || (state.owner == null) || !state.owner.isInParty())
		{
			return false;
		}
		for (Player member : channelPlayers(state.owner)) // the allied parties of its command channel too (FPC-475)
		{
			if (member == who)
			{
				return true;
			}
		}
		return false;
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
		final int radius = FakePlayersConfig.PHANTOM_PVP_DEFEND_RADIUS;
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
					if ((mate != npc) && !mate.isDead() && (npc.calculateDistance2D(mate) <= radius) && PhantomManager.sameClanOrAlly(npc, mate) && !protectedList.contains(mate))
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
			if ((prot == null) || prot.isDead() || (npc.calculateDistance2D(prot) > radius))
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
	private static Monster nearest(Player origin, List<Monster> mobs)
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

	private void supportTick(Member state, long now)
	{
		final Player npc = state.npc;
		final Player owner = state.owner;
		refreshSupportKits(state);

		// During a raid a healer must keep the TANK in range - the tank fights the boss in melee while the leader
		// (often a caster) hangs back, so anchoring on the leader left the tank OUT of heal range and it died
		// un-healed (the wipe in the trace). Follow/range-gate on the tank in a raid, otherwise on the leader.
		final Monster raidBoss = engagedRaid(state);
		final boolean raid = raidBoss != null;
		// "stop" (passive but following): the support follows the leader even in a raid, so it leaves with them
		// instead of drifting back to the tank or the boss backline. It still heals whoever is in range.
		final boolean stopped = state.holding && state.following;
		final Player anchor = stopped ? owner : healAnchor(state, raid);
		// In camp mode (never during a raid - you don't camp-pull a boss) a support holds at the camp and heals the
		// fighters there, instead of chasing the leader if they wander off. Its heal/buff/res targeting is unchanged
		// (it scans party members in range), so the tank/DPS killing at the camp stay covered.
		final Camp camp = raid ? null : _camps.get(owner.getObjectId());

		// 0) If the anchor is out of support range, catching up beats trying to cast at nothing. This also keeps a
		// buffer from getting starved on an out-of-range cast and "stopping" - it always moves into range first.
		if (camp != null)
		{
			if (npc.calculateDistance2D(camp.anchor) > SUPPORT_RANGE)
			{
				holdAtCamp(state, camp.anchor); // drifted from camp - get back before casting
				return;
			}
			// in range of the camp: fall through to normal heal/buff/res on whoever's fighting here
		}
		else if (npc.calculateDistance2D(anchor) > SUPPORT_RANGE)
		{
			if (state.following)
			{
				if (!raid || stopped || (raidBoss == null) || !supportRaidPosition(state, anchor))
				{
					driveFollow(state, anchor);
				}
			}
			return;
		}

		// 1) Emergency heal first. A human healer does not start a res while the live tank is at 35%. A FAST heal is
		// preferred - a critically low member can die during a slow (5s) cast, so speed wins over a bigger heal - but
		// if no fast heal is affordable the healer uses whatever heal it can still pay for: a slow or cheap heal beats
		// letting the member die (the low-MP "healing stops completely" gap).
		final Player urgent = mostHurtBelow(state, FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP);
		if (urgent != null)
		{
			Skill emg = emergencyHeal(state);
			if ((emg == null) || npc.isSkillDisabled(emg) || (npc.getCurrentMp() < emg.getMpConsume()))
			{
				emg = anyAffordableHeal(state);
			}
			emg = supportChoice(state, urgent, ModuleSupport.Category.HEAL, emg);
			if ((emg != null) && !npc.isSkillDisabled(emg) && (npc.getCurrentMp() >= emg.getMpConsume()))
			{
				if (!readyToCast(npc))
				{
					return;
				}
				if (DEBUG && raid)
				{
					dbg("HEAL " + npc.getName() + " -> " + roleLabel(urgent) + " '" + urgent.getName() + "' (hp " + urgent.getCurrentHpPercent() + "%) with " + emg.getName());
				}
				npc.setTarget(urgent);
				if (castManaged(state, emg))
				{
					_healedThisTick.add(urgent.getObjectId());
				}
				return;
			}
		}

		// On-demand specific buff ("give me X" / "greater might on <name>"): cast it on the requested target (the
		// leader, or a named party member), honoured even if that target's archetype would normally skip it.
		if (state.pendingBuff != null)
		{
			final Skill buff = state.pendingBuff;
			final Player target = (state.pendingBuffTarget != null) ? state.pendingBuffTarget : owner;
			final boolean targetOk = (target != null) && !target.isDead() && (npc.calculateDistance2D(target) <= SUPPORT_RANGE);
			if (targetOk && !npc.isSkillDisabled(buff) && (npc.getCurrentMp() >= buff.getMpConsume()))
			{
				if (!readyToCast(npc))
				{
					return; // getting up first; cast on the next tick (pendingBuff kept so the order isn't lost)
				}
				if (!PhantomBuffs.reserveBuff(target.getObjectId(), buff, npc.getObjectId(), PhantomBuffs.buffHoldMillis(buff)))
				{
					return; // another support (or the buddy) is already landing a buff in this slot on the target
				}
				dbgBuff(npc, target, buff, "on-demand");
				npc.setTarget(target);
				if (castClaimedBuff(state, target, buff))
				{
					state.pendingBuff = null;
					state.pendingBuffTarget = null;
				}
				return;
			}
			state.pendingBuff = null; // can't satisfy it right now (dead / oom / disabled / out of range) - drop it
			state.pendingBuffTarget = null;
		}

		// On-demand "heal me": one heal on the leader even at full HP.
		if (state.healNow)
		{
			Skill onDemandHeal = emergencyHeal(state);
			if ((onDemandHeal == null) || npc.isSkillDisabled(onDemandHeal) || (npc.getCurrentMp() < onDemandHeal.getMpConsume()))
			{
				onDemandHeal = anyAffordableHeal(state); // low on MP - use whatever heal we can still cast
			}
			onDemandHeal = supportChoice(state, owner, ModuleSupport.Category.HEAL, onDemandHeal);
			if ((onDemandHeal != null) && !owner.isDead() && !npc.isSkillDisabled(onDemandHeal) && (npc.getCurrentMp() >= onDemandHeal.getMpConsume()))
			{
				if (!readyToCast(npc))
				{
					return; // getting up first; heal on the next tick (healNow kept so the order isn't lost)
				}
				npc.setTarget(owner);
				if (castManaged(state, onDemandHeal))
				{
					state.healNow = false;
					_healedThisTick.add(owner.getObjectId());
				}
				return;
			}
			state.healNow = false; // can't satisfy it right now
		}

		// 1b) Cleanse: strip a removable debuff (poison / bleed / paralyze / petrify) off a party member, the tank
		// first - a paralyzed or held tank loses the boss and the party wipes. Only fires when the support knows a
		// cleanse that can actually remove the debuff carried, so it isn't wasted. Sits above res so a held tank is
		// freed before it dies and needs raising.
		final List<Skill> cleanses = castableCleanses(npc);
		if (!cleanses.isEmpty())
		{
			final Set<AbnormalType> removable = EnumSet.noneOf(AbnormalType.class);
			for (Skill known : cleanses)
			{
				removable.addAll(cleansableBy(known.getId()));
			}
			final Player cursed = pickCleanseTarget(state, removable);
			if (cursed != null)
			{
				// Only a cleanse that removes what this member actually carries: Cure Poison never stands in for Purify on a paralysis.
				final List<Skill> fitting = new ArrayList<>(cleanses.size());
				for (Skill known : cleanses)
				{
					if (carriesRemovable(cursed, cleansableBy(known.getId())))
					{
						fitting.add(known);
					}
				}
				final Skill cleanse = ModuleSupport.choose(npc, cursed, ModuleSupport.Category.CLEANSE, fitting.get(0), fitting);
				if (!readyToCast(npc))
				{
					return; // getting up first; cleanse on the next tick
				}
				if (DEBUG && raid)
				{
					dbg("CLEANSE " + npc.getName() + " -> " + roleLabel(cursed) + " '" + cursed.getName() + "' with " + cleanse.getName());
				}
				npc.setTarget(cursed);
				castManaged(state, cleanse);
				return;
			}
		}

		// 1c) Stabilize the raid tank. A res or a recharge is a long cast, and a tank in the 50-75% band can take
		// several boss hits during it, so a hurt raid tank is healed first. Below 50% the emergency heal above
		// already covers it; another healer already on the tank leaves this support free for the res.
		if (raid)
		{
			Player tank = findTank(state);
			if (tank == null)
			{
				tank = humanRaidTank(state);
			}
			if ((tank != null) && !tank.isDead() && (tank.getCurrentHpPercent() < RAID_TANK_DANGER_PERCENT) && (npc.calculateDistance2D(tank) <= SUPPORT_RANGE) && !beingHealedByAnother(state, tank))
			{
				Skill h = chooseHeal(state, tank);
				if ((h == null) || npc.isSkillDisabled(h) || (npc.getCurrentMp() < h.getMpConsume()))
				{
					h = anyAffordableHeal(state);
				}
				h = supportChoice(state, tank, ModuleSupport.Category.HEAL, h);
				if ((h != null) && !npc.isSkillDisabled(h) && (npc.getCurrentMp() >= h.getMpConsume()))
				{
					if (!readyToCast(npc))
					{
						return; // getting up first; heal the tank on the next tick
					}
					if (DEBUG)
					{
						dbg("HEAL " + npc.getName() + " -> TANK '" + tank.getName() + "' (hp " + tank.getCurrentHpPercent() + "%) before res/recharge with " + h.getName());
					}
					npc.setTarget(tank);
					if (castManaged(state, h))
					{
						_healedThisTick.add(tank.getObjectId());
					}
					return;
				}
			}
		}

		// 2) Raise the fallen: a dead real player first, then a recruited bot member kept as a corpse (battle-res).
		final Skill res = res(state);
		if ((res != null) && !npc.isSkillDisabled(res) && (npc.getCurrentMp() >= res.getMpConsume()))
		{
			final Player corpse = findResTarget(state, now);
			if (corpse != null)
			{
				if (!readyToCast(npc))
				{
					return; // getting up first; res on the next tick
				}
				if (!PhantomBuffs.claimRes(corpse.getObjectId(), npc.getObjectId(), RES_CLAIM_MS))
				{
					return; // a different rezzer (party healer/buffer or the personal buddy) is already raising it
				}
				dbg("RES " + npc.getName() + " rezzing " + roleLabel(corpse) + " '" + corpse.getName() + "'");
				npc.setTarget(corpse);
				castManaged(state, res);
				return;
			}
			// Then a dead pet, once no player is waiting (FPC-401).
			final Summon pet = petCorpse(npc, partyAnchor(state), SUPPORT_RANGE, now);
			if (pet != null)
			{
				if (!readyToCast(npc))
				{
					return;
				}
				if (!PhantomBuffs.claimRes(pet.getObjectId(), npc.getObjectId(), RES_CLAIM_MS))
				{
					return;
				}
				dbg("RES " + npc.getName() + " rezzing pet '" + pet.getName() + "'");
				npc.setTarget(pet);
				castManaged(state, res);
				return;
			}
		}

		// 2b) Step out of a telegraphed raid AoE - but only now that nobody is dying (emergency heal), debuffed (cleanse)
		// or awaiting a res. A dead support heals nothing, yet abandoning a critical heal to dodge is worse, so the
		// life-saving actions above always win and the support only repositions when the party is otherwise stable.
		if (raid && avoidAoe(state))
		{
			return;
		}

		// 2c) Save yourself. A support that dies takes the party with it, and healing generates hate, so a healer
		// pulls mobs onto itself just by doing its job. Placed here deliberately: a dying ally (emergency heal), a
		// disabling debuff and a res all still outrank it, but the routine upkeep below does not.
		if (supportDefend(state))
		{
			return;
		}

		// 3) Recharge: an Elder/Shillien Elder refills a party caster's MP (healers first, then the tank, then other
		// casters). During raids this runs before non-critical top-offs so the Bishop/Prophet don't hit empty before
		// the next spike. Emergency heals above still win.
		final Skill rech = recharge(state);
		if ((rech != null) && castable(npc, rech))
		{
			final Player drained = pickRechargeTarget(state, raid);
			if (drained != null)
			{
				if (!readyToCast(npc))
				{
					return; // getting up first; recharge on the next tick
				}
				if (DEBUG && raid)
				{
					dbg("RECHARGE " + npc.getName() + " -> " + roleLabel(drained) + " '" + drained.getName() + "' (mp " + drained.getCurrentMpPercent() + "%)");
				}
				npc.setTarget(drained);
				castManaged(state, rech);
				return;
			}
		}

		// 3b) Group heal: when several party members in range are hurt at once, a single party heal (Group Heal /
		// Greater Group Heal / Major Group Heal) tops them all far more cheaply than pecking them one at a time - the
		// Bishop/Cardinal's signature party healing, which the support never did before. Near-death members are already
		// covered by the emergency single heal above; this fires only at GROUP_HEAL_MIN_TARGETS+ hurt so it isn't wasted
		// on one dip. A PARTY-target heal resolves the whole party from the caster, so it targets itself.
		final Skill groupHeal = supportChoice(state, npc, ModuleSupport.Category.GROUP_HEAL, groupHeal(state));
		if ((groupHeal != null) && (countHurtBelow(state, FakePlayersConfig.PHANTOM_HEALER_GROUP_HEAL_HP) >= GROUP_HEAL_MIN_TARGETS))
		{
			if (!readyToCast(npc))
			{
				return; // getting up first; group heal on the next tick
			}
			if (DEBUG && raid)
			{
				dbg("GROUPHEAL " + npc.getName() + " '" + groupHeal.getName() + "' (" + countHurtBelow(state, FakePlayersConfig.PHANTOM_HEALER_GROUP_HEAL_HP) + " hurt)");
			}
			npc.setTarget(npc);
			castManaged(state, groupHeal);
			return;
		}

		// 4) Heal. Under a raid this is pre-emptive and tank-first (a boss spike outruns reactive 60%-only healing):
		// a critically low member is an emergency, otherwise the tank is kept topped, then the most-hurt member.
		// Outside a raid it's the old behaviour - the most-hurt member below the normal threshold, then self.
		Player worst = pickHealTarget(state, raid);
		if ((worst == null) && (npc.getCurrentHpPercent() < FakePlayersConfig.PHANTOM_HEALER_SELF_HP))
		{
			worst = npc;
		}
		if (worst != null)
		{
			// Use a cheap heal for a small top-off and save the big (Greater) heal for a real gap. Keeping the tank
			// topped to 90% with Greater Battle Heal every tick was the other half of the MP drain - a 15% top-off
			// does not need the most expensive heal in the book. If that ideal heal isn't affordable right now, drop
			// to any heal we can still pay for - normal healing must not stop just because the big/fast heal is out.
			Skill h = chooseHeal(state, worst);
			if ((h == null) || npc.isSkillDisabled(h) || (npc.getCurrentMp() < h.getMpConsume()))
			{
				h = anyAffordableHeal(state);
			}
			h = supportChoice(state, worst, ModuleSupport.Category.HEAL, h);
			if ((h != null) && !npc.isSkillDisabled(h) && (npc.getCurrentMp() >= h.getMpConsume()))
			{
				if (!readyToCast(npc))
				{
					return; // getting up first; heal on the next tick
				}
				if (DEBUG && raid)
				{
					dbg("HEAL " + npc.getName() + " -> " + roleLabel(worst) + " '" + worst.getName() + "' (hp " + worst.getCurrentHpPercent() + "%) with " + h.getName());
				}
				npc.setTarget(worst);
				if (castManaged(state, h))
				{
					_healedThisTick.add(worst.getObjectId());
				}
				return;
			}
		}

		// 4a) Pets and servitors: heal the most hurt one below the party threshold once no player needs a heal (FPC-401).
		final Summon hurtPet = mostHurtSummon(npc, partyAnchor(state), raid ? FakePlayersConfig.PHANTOM_HEALER_RAID_HP : FakePlayersConfig.PHANTOM_HEALER_PARTY_HP, SUPPORT_RANGE);
		if (hurtPet != null)
		{
			final Skill h = supportChoice(state, hurtPet, ModuleSupport.Category.HEAL, anyAffordableHeal(state));
			if ((h != null) && !npc.isSkillDisabled(h) && (npc.getCurrentMp() >= h.getMpConsume()))
			{
				if (!readyToCast(npc))
				{
					return;
				}
				npc.setTarget(hurtPet);
				if (castManaged(state, h))
				{
					_healedThisTick.add(hurtPet.getObjectId());
				}
				return;
			}
		}

		// 4b) On-demand Recharge order ("recharge" / "recharge <name>"): keep refilling the requested member's MP every
		// tick until it is full or the leader says stop. Placed below res/heal so a dying member or a corpse still wins
		// this tick (recharge resumes once nobody needs saving), but above routine buff upkeep and MP-sitting. Unlike the
		// automatic battery it ignores the role/threshold filter, so it tops even a class the auto-scan skips.
		if (state.rechargeTarget != null)
		{
			final Skill rechOrder = recharge(state);
			final Player target = state.rechargeTarget;
			if ((rechOrder == null) || (target == null) || target.isDead() || !inParty(owner, target) || (target.getKnownSkill(RECHARGE_ID) != null))
			{
				state.rechargeTarget = null; // order can no longer be served (target gone / dead / left party) - drop it silently
			}
			else if (target.getCurrentMpPercent() >= 100)
			{
				deliver(state, ((target == owner) ? "you're" : target.getName() + " is") + " topped up");
				state.rechargeTarget = null;
			}
			else if ((npc.calculateDistance2D(target) <= SUPPORT_RANGE) && castable(npc, rechOrder))
			{
				if (!readyToCast(npc))
				{
					return; // getting up first; recharge on the next tick (order kept so it isn't lost)
				}
				npc.setTarget(target);
				castManaged(state, rechOrder);
				return;
			}
			// else: out of range or momentarily out of MP / on cooldown - keep the order and retry next tick
		}

		// 5) On-demand "(re)buff <who>": recast a full kit on each queued target, one buff per tick, regardless of
		// time left. Sits below res/heal so a long "buff all" can't get someone killed while it grinds through buffs.
		if (state.rebuffing && forceRebuff(state))
		{
			return;
		}

		// 6) Keep the whole party (and self) buffed; one buff per tick so it works through its list. Also during a raid
		// (user 2026-10-19): buffs that lapse mid-boss are recast; heals and recharge above still come first each tick.
		if (maintainPartyBuffs(state))
		{
			return;
		}

		// 7) MP sustain: sit to recover when safe, stand on threat / recovery.
		if (restForMp(state))
		{
			return;
		}

		// 7b) A Warcryer-line buffer melees the party's target once no heal, buff or rest is due, the way the class is
		// played in Interlude. Never during a raid: there it stays on healing and battery duty.
		if (!raid && supportMelee(state, camp))
		{
			return;
		}

		// 8) Default: hold at the camp if camping, else stay near the anchor (the tank in a raid, else the leader).
		if (camp != null)
		{
			holdAtCamp(state, camp.anchor);
		}
		else if (state.following)
		{
			if (!raid || stopped || (raidBoss == null) || !supportRaidPosition(state, anchor))
			{
				driveFollow(state, anchor);
			}
		}
	}

	/**
	 * Melee for a Warcryer-line buffer (Orc Shaman, Warcryer, Doomcryer) between its buffs and heals, with its weapon,
	 * opening with Hammer Crush or Steal Essence while it has MP to spare (the buffs come first). What it hits follows
	 * the party's mode: the mob at the camp while camping, the mob AutoPlay picked for it while hunting freely, the
	 * leader's target while assisting, and in every mode a mob that is hitting it. Other supports keep out of melee.
	 * @param camp the owner's camp, or {@code null} when not camping
	 * @return {@code true} if it is fighting this tick (the caller skips following or holding at the camp)
	 */
	private boolean supportMelee(Member state, Camp camp)
	{
		final Player npc = state.npc;
		if (!PhantomManager.isWarcryerLine(npc.getPlayerClass()) || state.holding || npc.isCastingNow())
		{
			return false;
		}
		Monster focus;
		if (camp != null)
		{
			focus = campFocus(state, camp);
		}
		else if (!state.assist)
		{
			focus = (npc.getTarget() instanceof Monster) ? (Monster) npc.getTarget() : null;
		}
		else
		{
			focus = leaderFocus(state);
		}
		if ((focus != null) && (focus.isDead() || focus.isRaid() || PhantomManager.isPhantomForbiddenTarget(focus) || ((camp == null) && (state.owner.calculateDistance2D(focus) > ASSIST_MAX_RANGE))))
		{
			focus = null; // a camp mob is judged by the camp, anything else must stay near the leader
		}
		if (focus == null)
		{
			focus = attackerOnMe(state, null, false);
		}
		if ((focus == null) || npc.isInsideZone(ZoneId.PEACE) || focus.isInsideZone(ZoneId.PEACE))
		{
			return false;
		}
		standIfSitting(npc);
		if (npc.getCurrentMpPercent() >= SUPPORT_MELEE_SKILL_MP)
		{
			for (int skillId : SUPPORT_MELEE_SKILLS)
			{
				final Skill skill = npc.getKnownSkill(skillId);
				if (castable(npc, skill) && (npc.calculateDistance2D(focus) <= (skill.getCastRange() + npc.getTemplate().getCollisionRadius() + focus.getTemplate().getCollisionRadius())) && skill.checkCondition(npc, focus, false))
				{
					npc.setTarget(focus);
					castManaged(state, skill);
					if (npc.isCastingNow())
					{
						return true;
					}
				}
			}
		}
		keepSwinging(state, focus);
		return true;
	}

	/** Who a support should keep itself in range of: support sticks to the live tank during a raid (so it can heal it), else the leader. */
	private Player healAnchor(Member state, boolean raid)
	{
		if (raid && state.isSupport())
		{
			final Player tank = findTank(state);
			if ((tank != null) && !tank.isDead())
			{
				return tank;
			}
		}
		return state.owner;
	}

	/**
	 * A fallen party member within range this healer should raise: a dead real player takes priority (a human is
	 * waiting to get back up), then a dead recruited bot member kept as a corpse. Skips itself and any corpse whose
	 * revive is already pending (it's about to stand), so multiple healers don't double-cast on the same target.
	 */
	private Player findResTarget(Member state, long now)
	{
		final Player npc = state.npc;
		final Party party = homeParty(state);
		if (party == null)
		{
			return null;
		}
		Player botCorpse = null;
		for (Player member : party.getMembers())
		{
			if ((member == npc) || !member.isDead() || member.isReviveRequested() || PhantomBuffs.isResClaimed(member.getObjectId(), npc.getObjectId(), now) || (npc.calculateDistance2D(member) > SUPPORT_RANGE))
			{
				continue;
			}
			if (member.getClient() != null)
			{
				return member; // a fallen human - top priority
			}
			if ((botCorpse == null) && (_members.containsKey(member.getObjectId()) || (state.livingParty && (member == state.owner))))
			{
				botCorpse = member; // a fallen recruited member - raise once no human needs it
			}
		}
		return botCorpse;
	}

	/**
	 * Chooses who this healer should heal this tick. Under a raid it is pre-emptive and tank-first: an emergency
	 * (any member below {@link FakePlayersConfig#PHANTOM_HEALER_CRITICAL_HP}) is treated as the most-hurt member, otherwise the tank is
	 * kept topped to {@link FakePlayersConfig#PHANTOM_HEALER_RAID_TANK_HP} (it eats the boss), then the most-hurt member below
	 * {@link FakePlayersConfig#PHANTOM_HEALER_RAID_HP}. Outside a raid it's just the most-hurt member below {@link FakePlayersConfig#PHANTOM_HEALER_PARTY_HP}.
	 */
	private Player pickHealTarget(Member state, boolean raid)
	{
		if (!raid)
		{
			return mostHurtBelow(state, FakePlayersConfig.PHANTOM_HEALER_PARTY_HP);
		}
		// Emergency first: whoever is critically low, even if it's not the tank, gets the heal now.
		final Player critical = mostHurtBelow(state, FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP);
		if (critical != null)
		{
			return critical;
		}
		// Then keep the tank topped so the next boss spike doesn't drop it from comfortable to dead - unless another
		// healer is already healing it (coordination: don't all stack on the tank and waste heals on overheal).
		final Player tank = findTank(state);
		if ((tank != null) && !tank.isDead() && (state.npc.calculateDistance2D(tank) <= SUPPORT_RANGE) && (tank.getCurrentHpPercent() < FakePlayersConfig.PHANTOM_HEALER_RAID_TANK_HP) //
			&& !((tank.getCurrentHpPercent() >= FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP) && beingHealedByAnother(state, tank)))
		{
			return tank;
		}
		// Then the most-hurt of everyone else, pre-emptively (higher threshold than normal farming).
		return mostHurtBelow(state, FakePlayersConfig.PHANTOM_HEALER_RAID_HP);
	}

	/**
	 * The most-hurt living party member in support range whose HP% is under {@code threshold}, or {@code null}.
	 * A member already being healed by another healer is skipped (so multiple healers spread out instead of all
	 * piling onto one target) UNLESS it is critically low, where stacking heals to save it is the right call.
	 */
	private Player mostHurtBelow(Member state, int threshold)
	{
		final Player npc = state.npc;
		final Party party = homeParty(state);
		if (party == null)
		{
			return (!state.owner.isDead() && (state.owner.getCurrentHpPercent() < threshold)) ? state.owner : null;
		}
		Player worst = null;
		int worstPct = threshold;
		for (Player member : party.getMembers())
		{
			if (member.isDead() || (npc.calculateDistance2D(member) > SUPPORT_RANGE) || (member.getCurrentHpPercent() >= worstPct))
			{
				continue;
			}
			if ((member.getCurrentHpPercent() >= FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP) && beingHealedByAnother(state, member))
			{
				continue; // another healer has this one covered - look for someone else
			}
			worst = member;
			worstPct = member.getCurrentHpPercent();
		}
		return worst;
	}

	/**
	 * {@code true} if {@code target} is already covered by another support this tick - either one committed a heal to
	 * it earlier in this same tick pass ({@link #_healedThisTick}, which catches same-tick simultaneity the casting
	 * check misses), or another healer is mid-cast on it. Lets the others spread to the next-most-hurt instead of
	 * stacking heals and wasting MP on overheal.
	 */
	private boolean beingHealedByAnother(Member state, Player target)
	{
		if (_healedThisTick.contains(target.getObjectId()) || PhantomBuddyManager.getInstance().isHealing(target))
		{
			return true;
		}
		for (Member m : _members.values())
		{
			if ((m != state) && m.isSupport() && (m.owner == state.owner) && !m.npc.isDead() && m.npc.isCastingNow() && (m.npc.getTarget() == target) && isHpHeal(m.npc.getLastSkillCast()))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * {@code true} if a recruited party support already covers a heal on {@code target}: it claimed a heal on it this
	 * tick, or it is casting a heal on it right now. The support buddy asks this so it does not stack heals with them.
	 * @param target the member the buddy wants to heal
	 * @return whether a party support is already healing it
	 */
	public boolean healCovered(Creature target)
	{
		if (_healedThisTick.contains(target.getObjectId()))
		{
			return true;
		}
		for (Member m : _members.values())
		{
			if (m.isSupport() && !m.npc.isDead() && m.npc.isCastingNow() && (m.npc.getTarget() == target) && isHpHeal(m.npc.getLastSkillCast()))
			{
				return true;
			}
		}
		return false;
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

	/**
	 * {@code true} if another support in the party is right now casting the same buff on the same target. With a
	 * buffer (Prophet) and one or more healers (Elder) all maintaining their own kits, the kits overlap on the common
	 * buffs (Wind Walk etc.); without this guard two supports both see it "missing" on the same tick and both cast it,
	 * wasting MP and reading as several supports piling buffs on one person. The complementary buffs (a Prophet's
	 * fighter kit, an Elder's caster kit) are unaffected - only a genuine same-buff/same-target collision is skipped.
	 */
	private boolean beingBuffedByAnother(Member state, Creature target, Skill buff)
	{
		for (Member m : _members.values())
		{
			if ((m != state) && m.isSupport() && (m.owner == state.owner) && !m.npc.isDead() && m.npc.isCastingNow() //
				&& (m.npc.getTarget() == target) && (m.npc.getLastSkillCast() != null) && sameBuffSlot(m.npc.getLastSkillCast(), buff))
			{
				return true;
			}
		}
		return false;
	}

	/** Same skill, or two skills filling one abnormal slot (Haste and Chant of Fury), so casting both would overlap (FPC-273). */
	private static boolean sameBuffSlot(Skill a, Skill b)
	{
		if (a.getId() == b.getId())
		{
			return true;
		}
		final AbnormalType slot = b.getAbnormalType();
		return (slot != null) && !slot.isNone() && (a.getAbnormalType() == slot);
	}

	/** The Recharge skill this support knows (Elder/Shillien Elder have it; Bishops don't), or {@code null}. */
	private Skill recharge(Member state)
	{
		if (!state.rechargeLookedUp)
		{
			state.rechargeLookedUp = true;
			state.recharge = state.npc.getKnownSkill(RECHARGE_ID);
		}
		return state.recharge;
	}

	/**
	 * The party mana-user this support should Recharge: a HEALER first (so it can keep healing), then the TANK (so it
	 * can keep taunting), then another caster (BUFFER/NUKER) - whichever is most starved below {@link #RECHARGE_MP_PERCENT}
	 * and in range. Melee are skipped (MP isn't their bottleneck), but a bow ARCHER that has bottomed out IS topped
	 * up: bow shots consume MP and simply fail at empty, so a starved archer would otherwise stall on a live target.
	 */
	private Player pickRechargeTarget(Member state, boolean raid)
	{
		final Player npc = state.npc;
		final int threshold = raid ? RECHARGE_RAID_MP_PERCENT : RECHARGE_MP_PERCENT;
		Player best = null;
		int bestScore = Integer.MAX_VALUE;
		for (Member m : _members.values())
		{
			if ((m.owner != state.owner) || (m.npc == npc) || m.npc.isDead() || (npc.calculateDistance2D(m.npc) > SUPPORT_RANGE))
			{
				continue;
			}
			final int mp = m.npc.getCurrentMpPercent();
			if (mp >= threshold)
			{
				continue;
			}
			if (m.npc.getKnownSkill(RECHARGE_ID) != null)
			{
				continue; // Interlude Recharge cannot be used on a class that has Recharge
			}
			final int prio = rechargePriority(m.role, mp);
			if (prio < 0)
			{
				continue; // plain melee (and a not-yet-starved archer) don't need recharge
			}
			final int score = (prio * 1000) + mp; // higher priority first, then the most drained
			if (score < bestScore)
			{
				bestScore = score;
				best = m.npc;
			}
		}
		// The human leader was never a Recharge candidate (this loop only walks recruited members). On an offline
		// server the human is the party's most important member, so a mana-using leader must get battery too - and by
		// the SAME role rules as a recruited member, so it also covers a human Sword Singer / Dancer (song/dance MP)
		// and a genuinely bow-starved human archer, not just mage classes. Recharge can't target a class that itself
		// knows Recharge (Elder / SE), so those are excluded.
		final Player owner = state.owner;
		if ((owner != npc) && !owner.isDead() && (npc.calculateDistance2D(owner) <= SUPPORT_RANGE) //
			&& (owner.getCurrentMpPercent() < threshold) && (owner.getKnownSkill(RECHARGE_ID) == null))
		{
			final int mp = owner.getCurrentMpPercent();
			final int prio = rechargePriority(PhantomManager.roleForClass(owner.getPlayerClass()), mp);
			if (prio >= 0)
			{
				final int score = (prio * 1000) + mp;
				if (score < bestScore)
				{
					bestScore = score;
					best = owner;
				}
			}
		}
		return best;
	}

	/**
	 * Recharge priority for a party role given its current MP% (lower number = topped up first), or {@code -1} if
	 * this role/state does not need battery at all. Healers first (they keep everyone alive), then the tank, then the
	 * other mana users - caster DPS, singers and dancers (their songs/dances ARE the party's damage and they know no
	 * Recharge), and support buffers - and finally a genuinely bow-starved archer (its MP funds plain shots, not the
	 * party's spells, so it is last). Plain melee and a not-yet-starved archer return -1. Shared by the recruited-member
	 * scan and the human-leader check so both are judged by the same rules.
	 */
	static int rechargePriority(PartyRole role, int mp)
	{
		if (role == PartyRole.HEALER)
		{
			return 0;
		}
		if (role == PartyRole.TANK)
		{
			return 1;
		}
		if (role.isSupport() || (role == PartyRole.NUKER) || (role == PartyRole.SINGER) || (role == PartyRole.DANCER))
		{
			return 2;
		}
		if ((role == PartyRole.ARCHER) && (mp < ARCHER_SKILL_PARK_MP))
		{
			return 3;
		}
		return -1;
	}

	/** The recruited TANK in this healer's party (the one that should be kept topped under a raid), or {@code null}. */
	private Player findTank(Member state)
	{
		final Member tank = findTankState(state);
		return (tank == null) ? null : tank.npc;
	}

	/** The one member that answers a party-wide order: the living tank if there is one, else the first member. */
	private Member partyVoice(Player owner)
	{
		Member first = null;
		for (Member m : _members.values())
		{
			if ((m.owner != owner) || m.npc.isDead())
			{
				continue;
			}
			if (m.role == PartyRole.TANK)
			{
				return m;
			}
			if ((first == null) || (m.npc.getObjectId() < first.npc.getObjectId()))
			{
				first = m;
			}
		}
		return first;
	}

	private Member findTankState(Member state)
	{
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
	private boolean actsAsTank(Member state)
	{
		return (state.role == PartyRole.TANK) && (findTankState(state) == state);
	}

	/**
	 * The human party leader when they are personally acting as the raid tank: a living tank-class player. Returned only
	 * for the human, never a phantom - the recruited tank keeps its own {@link Member} path (recovery, reclaim, taunt
	 * upkeep) which a human does not have. Used to release DPS immediately once the human genuinely holds the boss,
	 * instead of leaning on the no-tank fail-open timeout. It deliberately does NOT stand in for the phantom tank in the
	 * squishy self-defense / reclaim logic: a human is not guaranteed to re-taunt, so those paths stay fail-open.
	 */
	private Player humanRaidTank(Member state)
	{
		final Player owner = state.owner;
		if ((owner == null) || owner.isDead())
		{
			return null;
		}
		return (PhantomManager.roleForClass(owner.getPlayerClass()) == PartyRole.TANK) ? owner : null;
	}

	/** {@code true} if a live raid boss is in combat near the party - drives pre-emptive healing and no MP-sitting. */
	private boolean raidEngaged(Member state)
	{
		return engagedRaid(state) != null;
	}

	// ===== Raid tactics: kill order, AoE step-out, debuff cleanse =====

	/** A damage role (not the tank, not a support) - the roles that focus-fire and apply the raid kill order. */
	private static boolean isDps(PartyRole role)
	{
		return (role != PartyRole.TANK) && !role.isSupport();
	}

	/** A ranged damage role (archer or nuker) - the roles that can step out of a boss AoE without giving up their dps. */
	private static boolean isRanged(PartyRole role)
	{
		return (role == PartyRole.ARCHER) || role.mage;
	}

	/**
	 * Raid kill order for a DPS member: when the boss has live minions/adds up, clear the adds before the boss. Returns
	 * the add this member should switch to (the lowest-HP one, to finish kills fastest), or {@code null} to stay on the
	 * boss. Only adds the member may legally attack (tank-held or released, per {@link #mayAttackRaid}) are considered,
	 * so this never makes DPS pull an untanked add - it just re-prioritises among targets already in play.
	 */
	private Monster raidKillOrderTarget(Member state, Monster bossTarget)
	{
		final Monster healer = healerAddTarget(state);
		if ((healer != null) && (healer != bossTarget) && mayAttackRaid(state, healer))
		{
			return healer; // the boss's healers die first: every heal they land undoes the party's damage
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
	private Monster raidFallbackTarget(Member state)
	{
		final Monster healer = healerAddTarget(state);
		if ((healer != null) && mayAttackRaid(state, healer))
		{
			return healer;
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
	private boolean avoidAoe(Member state)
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
			dbg("AOE " + npc.getName() + " (" + state.role + ") steps out of '" + danger.getName() + "' cast by '" + src.getName() + "'");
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

	/** The debuffs one cleanse skill can remove, or {@code null} when {@code id} is not a cleanse. */
	static Set<AbnormalType> cleansableBy(int id)
	{
		switch (id)
		{
			case PURIFY_ID:
				return CLEANSE_PURIFY;
			case CURE_POISON_ID:
				return CLEANSE_POISON;
			case CURE_BLEEDING_ID:
				return CLEANSE_BLEEDING;
			default:
				return null;
		}
	}

	/**
	 * Every cleanse this support can cast right now, broadest first (Purify, Cure Poison, Cure Bleeding). Checked each tick,
	 * so a cleanse on reuse or short of MP gives way to another one that still fits, and a newly learned one is used at once.
	 */
	static List<Skill> castableCleanses(Player npc)
	{
		List<Skill> list = null;
		for (int id : CLEANSE_PRIORITY)
		{
			final Skill known = npc.getKnownSkill(id);
			if ((known != null) && castable(npc, known))
			{
				if (list == null)
				{
					list = new ArrayList<>(CLEANSE_PRIORITY.length);
				}
				list.add(known);
			}
		}
		return (list == null) ? List.of() : list;
	}

	/**
	 * A party member in range carrying a debuff this support's cleanse can actually remove (the tank first, since a
	 * paralyzed/held tank drops the boss), or {@code null}. Matching the carried debuff against the cleanse's removable
	 * set keeps it from casting on an uncurable debuff.
	 */
	private Player pickCleanseTarget(Member state, Set<AbnormalType> removable)
	{
		if (removable.isEmpty())
		{
			return null;
		}
		if (homeParty(state) == null)
		{
			return ((state.allied == null) && inSupportRange(state, state.owner) && carriesRemovable(state.owner, removable)) ? state.owner : null;
		}
		Player found = null;
		for (Player member : homeParty(state).getMembers())
		{
			if (member.isDead() || !inSupportRange(state, member) || !carriesRemovable(member, removable))
			{
				continue;
			}
			if (isTankPlayer(state, member))
			{
				return member; // a debuffed tank is the priority
			}
			if (found == null)
			{
				found = member;
			}
		}
		return found;
	}

	private boolean inSupportRange(Member state, Player who)
	{
		return (who != null) && (state.npc.calculateDistance2D(who) <= SUPPORT_RANGE);
	}

	/** {@code true} if {@code who} carries any debuff whose abnormal type is in this cleanse's removable set. */
	static boolean carriesRemovable(Player who, Set<AbnormalType> removable)
	{
		if (who == null)
		{
			return false;
		}
		for (BuffInfo info : who.getEffectList().getDebuffs())
		{
			if (removable.contains(info.getSkill().getAbnormalType()))
			{
				return true;
			}
		}
		return false;
	}

	/** {@code true} if {@code who} is this party's recruited tank. */
	private boolean isTankPlayer(Member state, Player who)
	{
		final Member tank = findTankState(state);
		return (tank != null) && (tank.npc == who);
	}

	private boolean maintainPartyBuffs(Member state)
	{
		if (buffs(state).isEmpty())
		{
			return false;
		}
		final Player owner = state.owner;
		// Upkeep order, one buff per tick: SELF first (so e.g. Acumen lands and the buffer casts the rest faster),
		// then any OTHER support classes (get them ready so they help buff too), then the human leader, then everyone
		// else (recruited DPS/tank and any human members). Recruited members ARE maintained now - they spawn with the
		// full kit (PhantomBuffs.applyFullBuffs mirrors the maintained kit), so upkeep finds their slots filled and
		// casts nothing until a 20-minute buff actually lapses. That keeps "buff everyone" cheap: no full re-cast
		// before a pull (the old MP-drain), just gap-filling as buffs expire. needsBuff/reserve still gate each cast.
		if (castFirstMissing(state, state.npc, PhantomBuffs.Tier.SELF))
		{
			return true;
		}
		// Other support members before the rest, so the party's buffers come up first and can share the work.
		for (Player member : partyPlayers(partyAnchor(state)))
		{
			if (member == state.npc)
			{
				continue;
			}
			final Member m = _members.get(member.getObjectId());
			if ((m != null) && m.isSupport() && castFirstMissing(state, member, PhantomBuffs.Tier.MEMBER))
			{
				return true;
			}
		}
		if ((state.allied == null) && castFirstMissing(state, owner, PhantomBuffs.Tier.LEADER)) // an allied party's player is buffed by its own party
		{
			return true;
		}
		for (Player member : partyPlayers(partyAnchor(state)))
		{
			if ((member == state.npc) || (member == owner))
			{
				continue;
			}
			final Member m = _members.get(member.getObjectId());
			if ((m != null) && m.isSupport())
			{
				continue; // other supports handled in the pass above
			}
			if (castFirstMissing(state, member, PhantomBuffs.Tier.MEMBER))
			{
				return true;
			}
		}
		// Pets and servitors last, with the fighter kit, once every player is covered (FPC-401).
		for (Summon summon : partySummons(partyAnchor(state)))
		{
			if (castFirstMissing(state, summon, PhantomBuffs.Tier.MEMBER))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * The pets and servitors of the party's players (or of the solo leader), dead ones included so a pet corpse can be
	 * raised. {@code Party.getMembers()} holds players only, so the support scans add these on their own (FPC-401).
	 * @param owner the party leader
	 * @return every summon out in the party
	 */
	static List<Summon> partySummons(Player owner)
	{
		List<Summon> out = null;
		for (Player member : owner.isInParty() ? owner.getParty().getMembers() : List.of(owner))
		{
			final Summon summon = member.getSummon();
			if (summon != null)
			{
				if (out == null)
				{
					out = new ArrayList<>(4);
				}
				out.add(summon);
			}
		}
		return (out == null) ? List.of() : out;
	}

	/**
	 * The most hurt living pet or servitor in range under {@code threshold}, for {@code healer}, that nobody is already
	 * healing (critically low ones even then), or {@code null}.
	 */
	static Summon mostHurtSummon(Player healer, Player owner, int threshold, int range)
	{
		Summon worst = null;
		int worstPct = threshold;
		for (Summon summon : partySummons(owner))
		{
			final int pct = (int) ((summon.getCurrentHp() * 100) / Math.max(1, summon.getMaxHp()));
			if (summon.isDead() || (healer.calculateDistance2D(summon) > range) || (pct >= worstPct))
			{
				continue;
			}
			if ((pct >= FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP) && (getInstance().healCovered(summon) || PhantomBuddyManager.getInstance().isHealing(summon)))
			{
				continue;
			}
			worst = summon;
			worstPct = pct;
		}
		return worst;
	}

	/**
	 * A dead pet in range that Resurrection can raise (servitors vanish on death) and that nobody is raising yet, or
	 * {@code null}. A pet whose owner already has a revive offer pending is skipped.
	 */
	static Summon petCorpse(Player rezzer, Player owner, int range, long now)
	{
		for (Summon summon : partySummons(owner))
		{
			if (!summon.isPet() || !summon.isDead() || (rezzer.calculateDistance2D(summon) > range))
			{
				continue;
			}
			final Player master = summon.getOwner();
			if ((master != null) && master.isReviveRequested() && master.isRevivingPet())
			{
				continue;
			}
			if (PhantomBuffs.isResClaimed(summon.getObjectId(), rezzer.getObjectId(), now))
			{
				continue;
			}
			return summon;
		}
		return null;
	}

	/** The players the support keeps buffed: the leader's party if grouped, otherwise just the leader (solo). */
	private static List<Player> partyPlayers(Player owner)
	{
		return owner.isInParty() ? owner.getParty().getMembers() : List.of(owner);
	}

	/** True if this buff target is a TANK (recruited role or, for the human leader, its class role) - used to withhold Berserker Spirit. */
	private static boolean isTankTarget(Creature target)
	{
		return target.isPlayer() && (PhantomManager.roleForClass(target.asPlayer().getPlayerClass()) == PartyRole.TANK);
	}

	/** Begins a forced (re)buff: every {@code targets} entry is owed a full archetype kit, served one cast per tick. */
	private void startRebuff(Member state, List<Creature> targets)
	{
		state.rebuffQueue = targets;
		state.rebuffIdx = 0;
		state.rebuffRefusals = 0;
		state.rebuffPartyCast = new HashSet<>();
		state.rebuffing = !targets.isEmpty();
	}

	/**
	 * The "buff all" / "rebuff" target queue, ordered to match the automatic upkeep priority: the acting support
	 * itself first, then any OTHER support members, then the human leader, then everyone else. A plain copy of
	 * {@code getMembers()} would follow the party-list order and could buff a DD before the party's own healers/
	 * buffers - this guarantees the intended self -> support -> user -> members order for the explicit order too.
	 */
	private List<Creature> partyTargets(Member state)
	{
		final Player owner = state.owner;
		final Player self = state.npc;
		final List<Player> source = partyPlayers(partyAnchor(state));
		final Set<Player> ordered = new LinkedHashSet<>(); // preserves insertion order and de-duplicates
		ordered.add(self); // self first, so its own kit is up and it buffs the rest at full speed
		for (Player p : source) // then the other support classes, so the party's buffers come online early
		{
			final Member m = _members.get(p.getObjectId());
			if ((m != null) && m.isSupport())
			{
				ordered.add(p);
			}
		}
		if ((owner != self) && (state.allied == null))
		{
			ordered.add(owner); // the human leader
		}
		ordered.addAll(source); // everyone else, in party order (already-queued targets are skipped by the set)
		final List<Creature> out = new ArrayList<>(ordered);
		for (Summon summon : partySummons(partyAnchor(state)))
		{
			if (!summon.isDead())
			{
				out.add(summon); // pets and servitors last, after every player (FPC-401)
			}
		}
		return out;
	}

	/**
	 * The party member whose name appears in the order text ("buff Trevor"), or {@code null} if none is named. The
	 * acting member's OWN name is skipped, so "Ulondras buff Rhael" (which names both the healer being addressed and
	 * the target) resolves to the target Rhael, not the healer itself.
	 */
	private static Player findPartyMemberByName(Member state, String text)
	{
		final Player owner = state.owner;
		if (!owner.isInParty())
		{
			return null;
		}
		for (Player member : channelPlayers(owner)) // a single target buff or recharge reaches the allied parties too (FPC-475)
		{
			if (member == state.npc)
			{
				continue; // don't match the addressed member's own name - we want the target it should buff
			}
			final String name = member.getName().toLowerCase();
			if (!name.isEmpty() && text.contains(name))
			{
				return member;
			}
		}
		return null;
	}

	/** {@code true} if {@code member} is still the leader themselves or in the leader's party (used to drop a recharge order once its target leaves). */
	private static boolean inParty(Player owner, Player member)
	{
		if ((owner == null) || (member == null))
		{
			return false;
		}
		return (member == owner) || (owner.isInParty() && channelPlayers(owner).contains(member)); // allied parties too (FPC-475)
	}

	/**
	 * "(re)buff" order: recast a full archetype kit on each queued target one buff per tick, ignoring how long the
	 * current one has left. Walks an index across the buff list per target; when a target's kit is done (or it is
	 * dead / out of range) it advances to the next, clearing the flag once the queue empties.
	 * @return {@code true} while still rebuffing (a cast was issued or the member is standing up to cast)
	 */
	private boolean forceRebuff(Member state)
	{
		final Player npc = state.npc;
		final List<Skill> all = buffs(state);
		while ((state.rebuffQueue != null) && !state.rebuffQueue.isEmpty())
		{
			final Creature target = state.rebuffQueue.get(0);
			if ((target == null) || target.isDead() || (npc.calculateDistance2D(target) > SUPPORT_RANGE))
			{
				state.rebuffQueue.remove(0); // can't reach/buff this one now - skip to the next target
				state.rebuffIdx = 0;
				state.rebuffRefusals = 0;
				continue;
			}
			final boolean caster = PhantomBuffs.isCaster(target);
			final boolean tank = isTankTarget(target);
			while (state.rebuffIdx < all.size())
			{
				final Skill buff = all.get(state.rebuffIdx);
				// PERMANENT skip: not part of this target's kit (wrong archetype / Berserker on a tank), or out of a
				// reagent that won't refill on its own. Move past it so the rest of the kit still gets cast.
				if (!PhantomBuffs.wanted(buff.getId(), caster, PhantomBuffs.Tier.LEADER) || (tank && PhantomBuffs.tankAvoids(buff.getId())) || !PhantomBuffs.canAffordReagent(npc, buff))
				{
					state.rebuffIdx++;
					continue;
				}
				// TEMPORARY: on cooldown or not enough MP right now. A real buffer waits and completes the requested
				// kit rather than dropping the buff - hold on this same buff (index NOT advanced) and retry next tick.
				if (PhantomBuffs.coveredByOtherBuffer(target, buff))
				{
					state.rebuffIdx++; // another buffer's skill already fills this slot (FPC-273) - don't overwrite it
					continue;
				}
				if (PhantomBuffs.landedThisOrder(target, buff, state.rebuffPartyCast))
				{
					state.rebuffIdx++; // a party-wide chant this order already cast reached this member too (FPC-364)
					continue;
				}
				if (npc.isSkillDisabled(buff))
				{
					return true;
				}
				if (npc.getCurrentMp() < buff.getMpConsume())
				{
					return false; // out of MP: keep the order, but let the MP rest below run instead of standing dry (FPC-364)
				}
				if (!readyToCast(npc))
				{
					return true; // getting up first; cast this same buff next tick (index NOT advanced, so it isn't skipped)
				}
				if (!PhantomBuffs.reserveBuff(target.getObjectId(), buff, npc.getObjectId(), PhantomBuffs.buffHoldMillis(buff)))
				{
					state.rebuffIdx++; // another support (or the buddy) is already (re)casting a buff in this slot - skip so it isn't doubled
					continue;
				}
				dbgBuff(npc, target, buff, "rebuff");
				npc.setTarget(target);
				if (castClaimedBuff(state, target, buff))
				{
					if (buff.getTargetType() == TargetType.PARTY)
					{
						state.rebuffPartyCast.add(buff.getId());
					}
					state.rebuffIdx++;
					state.rebuffRefusals = 0;
				}
				else if ((state.play.combat.lastOutcome() == PhantomCombatController.Outcome.REJECTED) && (++state.rebuffRefusals >= REBUFF_MAX_REFUSALS))
				{
					// The server keeps refusing this buff (a native condition it can't meet right now). Skip it so the
					// rest of the kit and the remaining targets still get cast. Cooldown, MP and approach waits above
					// are not refusals and keep holding on the same buff.
					state.rebuffIdx++;
					state.rebuffRefusals = 0;
				}
				return true;
			}
			state.rebuffQueue.remove(0); // finished this target's full kit - on to the next
			state.rebuffIdx = 0;
			state.rebuffRefusals = 0;
		}
		state.rebuffing = false;
		state.rebuffQueue = null;
		state.rebuffPartyCast = null;
		return false;
	}

	/** Casts the first buff this target is missing/about-to-lose that its archetype + tier actually wants. */
	private boolean castFirstMissing(Member state, Creature target, PhantomBuffs.Tier tier)
	{
		final Player npc = state.npc;
		if (target.isDead() || (npc.calculateDistance2D(target) > SUPPORT_RANGE))
		{
			return false;
		}
		final boolean caster = PhantomBuffs.isCaster(target);
		final boolean tank = isTankTarget(target);
		for (Skill buff : buffs(state))
		{
			if (!PhantomBuffs.wanted(buff.getId(), caster, tier) || (tank && PhantomBuffs.tankAvoids(buff.getId())) || (npc.getCurrentMp() < buff.getMpConsume()) || !PhantomBuffs.canAffordReagent(npc, buff))
			{
				continue; // wrong archetype, role-inappropriate (Berserker on a tank), out of MP, or out of reagent
			}
			// Presence keys on the abnormal SLOT + LEVEL, not the skill id - see PhantomBuffs.needsBuff. Different
			// buffer classes fill one slot with different skills (PD_UP is Shield 1040 / Chant of Shielding 1009 /
			// Blessings of Pa'agrio 1005), so keying on id looped a mixed-buffer party forever; and a STRONGER effect
			// already in the slot (a P.Atk herb over a low-level Might) would make an id/any-occupant check re-cast a
			// buff the engine keeps rejecting. needsBuff skips an equal-or-stronger slot, upgrades a weaker one, and
			// refreshes near expiry - so no loop, whatever is holding the slot.
			if (PhantomBuffs.needsBuff(target, buff, BUFF_REFRESH_SECONDS))
			{
				if (beingBuffedByAnother(state, target, buff))
				{
					continue; // another support is already landing a buff in this slot on this target - don't double-cast it
				}
				if (!readyToCast(npc))
				{
					return true; // getting up first; cast on the next tick
				}
				if (!PhantomBuffs.reserveBuff(target.getObjectId(), buff, npc.getObjectId(), PhantomBuffs.buffHoldMillis(buff)))
				{
					continue; // another bot buffer (party support or the personal buddy) is already landing a buff in this slot
				}
				dbgBuff(npc, target, buff, "upkeep");
				npc.setTarget(target);
				castClaimedBuff(state, target, buff);
				return true;
			}
		}
		return false;
	}

	/** MP-dependent roles rest for MP or HP; everyone else rests only for HP. */
	private static boolean usesMp(Member state)
	{
		return state.isSupport() || (state.role == PartyRole.NUKER) || (state.role == PartyRole.SINGER) || (state.role == PartyRole.DANCER) || (state.role == PartyRole.ARCHER);
	}

	private static int restNeed(Member state)
	{
		return PhantomPartyDowntime.need(usesMp(state), state.npc.getCurrentMpPercent(), state.npc.getCurrentHpPercent());
	}

	private PhantomPartyDowntime.Recovery mpRecovery(Member state, boolean fighting, boolean starved)
	{
		final Player npc = state.npc;
		final Player owner = state.owner;
		return PhantomPartyDowntime.recovery(npc.isSitting(), restNeed(state), underAttack(npc) || raidEngaged(state), npc.calculateDistance2D(owner) > SUPPORT_RANGE, fighting, starved, System.currentTimeMillis() < state.noSitUntil, owner.isSitting(), state.restToFull, state.sitOrdered);
	}

	/**
	 * MP sustain for casters (support roles + nuker): sit to recharge WHILE the party fights, standing instantly
	 * if a monster comes at the member itself or the leader runs off. Using the leader's combat state here would
	 * mean a caster farming with you is "in danger" almost always and never actually sits.
	 * @return {@code true} if the member is resting (caller should not also follow)
	 */
	private boolean restForMp(Member state)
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
		final boolean threat = underAttack(npc) || raidEngaged(state);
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
					bark(state, "You just ran out of mana and sat down to recover before you can heal or buff again. Tell your party in one very short line.", "oom, sec");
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

	// ===== Human touches: barks (proactive party chat), emotes, party mood =====

	// Canned downtime small talk, used only when the brain is offline.
	private static final String[] SMALL_TALK =
	{
		"decent spot this",
		"xp is not bad here",
		"could do this all day",
		"going through shots fast today",
		"quiet out here",
		"we're doing alright"
	};

	/** A recruit matching the leader spawns near, not at, the leader's level - clamped to Interlude's 1..80. */
	private static int spreadLevel(int level)
	{
		return Math.max(1, Math.min(80, level + Rnd.get(-RECRUIT_LEVEL_SPREAD, RECRUIT_LEVEL_SPREAD)));
	}

	/**
	 * Runs a visible order (follow / stay / stand / tp) after a short human-ish beat, so members don't all snap into
	 * motion the same instant a line is typed. Skipped if the member despawned or died while the beat elapsed.
	 */
	private void afterHumanDelay(Member state, Runnable action)
	{
		ThreadPool.schedule(() ->
		{
			if (_members.containsKey(state.npc.getObjectId()) && !state.npc.isDead())
			{
				action.run();
			}
		}, ORDER_DELAY_MIN + Rnd.get((int) (ORDER_DELAY_MAX - ORDER_DELAY_MIN)));
	}

	/**
	 * A member speaks up on its own (state call, reaction, small talk) - throttled per member AND per party so
	 * eight bots can never turn party chat into a firehose. Phrased by the brain when it is up (PARTYEVENT mode),
	 * the canned {@code fallback} otherwise.
	 * @return {@code true} if the line was actually spoken (not eaten by a throttle)
	 */
	private boolean bark(Member state, String situation, String fallback)
	{
		final long now = System.currentTimeMillis();
		final PartyMood mood = mood(state.owner);
		if (((now - state.lastBarkAt) < BARK_MEMBER_COOLDOWN) || ((mood != null) && ((now - mood.lastBarkAt) < BARK_PARTY_COOLDOWN)))
		{
			return false;
		}
		state.lastBarkAt = now;
		if (mood != null)
		{
			mood.lastBarkAt = now;
		}
		speakEvent(state, false, situation, fallback);
		return true;
	}

	/**
	 * An unthrottled bark for the rare celebration moments (leader level-up, raid kill) where two or three members
	 * reacting in quick succession is exactly the point. Still records the throttle stamps so ordinary barks back off.
	 */
	private void cheer(Member state, String situation, String fallback)
	{
		final long now = System.currentTimeMillis();
		state.lastBarkAt = now;
		final PartyMood mood = mood(state.owner);
		if (mood != null)
		{
			mood.lastBarkAt = now;
		}
		speakEvent(state, false, situation, fallback);
	}

	/** Broadcasts a social action (wave / victory / bow / applaud / dance) from a member after {@code delay} ms. */
	private void emote(Member state, int actionId, long delay)
	{
		final int memberId = state.npc.getObjectId();
		ThreadPool.schedule(() ->
		{
			final Member current = _members.get(memberId);
			if ((current == null) || current.npc.isDead() || current.npc.isSitting())
			{
				return;
			}
			current.npc.broadcastPacket(new SocialAction(current.npc.getObjectId(), actionId));
		}, delay);
	}

	/** This owner's party mood, or {@code null} if the mood tick hasn't seen the party yet. */
	private PartyMood mood(Player owner)
	{
		return (owner == null) ? null : _moods.get(owner.getObjectId());
	}

	/** A random living partied member of {@code owner}'s party matching {@code filter}, or {@code null}. */
	private Member pickPartiedMember(Player owner, Predicate<Member> filter)
	{
		final List<Member> matches = new ArrayList<>();
		for (Member m : _members.values())
		{
			if (m.partied && (m.owner == owner) && filter.test(m))
			{
				matches.add(m);
			}
		}
		return matches.isEmpty() ? null : matches.get(Rnd.get(matches.size()));
	}

	/**
	 * Per-party social pass, run once per tick: congratulate a leader level-up, react to the leader going down,
	 * celebrate a raid kill (barks + victory emotes), and drop a line of downtime small talk on a slow cadence.
	 * All event detection is by state transition (level/death/raid-liveness deltas), so nothing here needs hooks
	 * in stock core code.
	 */
	private void partyMoodTick(long now)
	{
		// Gather each owner's partied members once.
		final Map<Integer, List<Member>> parties = new HashMap<>();
		final Map<Integer, Player> owners = new HashMap<>();
		for (Member m : _members.values())
		{
			if (m.partied && (m.owner != null) && m.owner.isOnline() && isPartiedWith(m))
			{
				parties.computeIfAbsent(m.owner.getObjectId(), k -> new ArrayList<>()).add(m);
				owners.putIfAbsent(m.owner.getObjectId(), m.owner);
			}
		}
		_moods.keySet().retainAll(parties.keySet()); // forget parties that no longer exist
		_camps.keySet().retainAll(parties.keySet()); // ...and their camps
		for (Map.Entry<Integer, List<Member>> entry : parties.entrySet())
		{
			final Player owner = owners.get(entry.getKey());
			final List<Member> members = entry.getValue();
			final PartyMood mood = _moods.computeIfAbsent(entry.getKey(), k ->
			{
				final PartyMood created = new PartyMood();
				created.leaderLevel = owner.getLevel();
				created.leaderDead = owner.isDead();
				created.nextSmallTalkAt = now + SMALLTALK_MIN_MS + Rnd.get((int) (SMALLTALK_MAX_MS - SMALLTALK_MIN_MS));
				return created;
			});

			// Leader levelled up: one or two members say gz, one applauds.
			final int level = owner.getLevel();
			if (level > mood.leaderLevel)
			{
				mood.leaderLevel = level;
				congratulate(owner, members, level);
			}
			else if (level < mood.leaderLevel)
			{
				mood.leaderLevel = level; // deleveled (death) - update silently, nobody congratulates that
			}

			// Leader went down: one member reacts once - a res-capable member if there is one ("rezzing you").
			if (owner.isDead() && !mood.leaderDead)
			{
				mood.leaderDead = true;
				final Member rezzer = pickFrom(members, m -> !m.npc.isDead() && (res(m) != null));
				final Member reactor = (rezzer != null) ? rezzer : pickFrom(members, m -> !m.npc.isDead());
				if (reactor != null)
				{
					if (reactor == rezzer)
					{
						cheer(reactor, "The party leader " + owner.getName() + " just died in combat. You can resurrect - tell them in one very short line you'll res them.", "omg - got you, rezzing");
					}
					else
					{
						cheer(reactor, "The party leader " + owner.getName() + " just died in combat. React in one very short line.", "omg");
					}
				}
			}
			else if (!owner.isDead())
			{
				mood.leaderDead = false;
			}

			// Raid watch: remember the raid the party is fighting; when it dies, celebrate. If the fight just ends
			// (reset / party fled / boss despawned), forget it quietly.
			if (mood.engagedRaid == null)
			{
				mood.engagedRaid = engagedRaid(members.get(0));
			}
			else if (mood.engagedRaid.isDead())
			{
				final Monster fallen = mood.engagedRaid;
				mood.engagedRaid = null;
				celebrate(members, fallen);
			}
			else if (!mood.engagedRaid.isInCombat() || (World.getInstance().findObject(mood.engagedRaid.getObjectId()) == null))
			{
				mood.engagedRaid = null;
			}

			// Wipe call: raid still up, tank down, bodies piling - a real party calls the wipe instead of feeding
			// corpses in silence. One call per fight; the actual retreat stays the player's decision (a "tp <town>"
			// order pulls the bots out). Auto-retreat is Bucket 4 material.
			if (mood.engagedRaid == null)
			{
				mood.wipeCalled = false;
			}
			else if (!mood.wipeCalled)
			{
				int down = owner.isDead() ? 1 : 0;
				for (Member m : members)
				{
					if (m.npc.isDead())
					{
						down++;
					}
				}
				final boolean tankDown = pickFrom(members, m -> (m.role == PartyRole.TANK) && !m.npc.isDead()) == null;
				if (tankDown && (down >= 3))
				{
					mood.wipeCalled = true;
					final Member caller = pickFrom(members, m -> !m.npc.isDead());
					if (caller != null)
					{
						cheer(caller, "Your raid attempt is collapsing - the tank is dead and " + down + " of the party are down. Call the wipe in one very short line: tell everyone to pull out.", "this is lost, pull out!");
					}
				}
			}

			// Downtime small talk: one random member, slow cadence, only when nothing is happening. The timer
			// always re-arms, so a busy party just skips the beat rather than queueing chatter for later.
			if (now >= mood.nextSmallTalkAt)
			{
				mood.nextSmallTalkAt = now + SMALLTALK_MIN_MS + Rnd.get((int) (SMALLTALK_MAX_MS - SMALLTALK_MIN_MS));
				if ((mood.engagedRaid == null) && !owner.isInCombat() && !owner.isDead())
				{
					final Member talker = pickFrom(members, m -> !m.npc.isDead() && !m.npc.isInCombat());
					if (talker != null)
					{
						bark(talker, "You're hunting with " + owner.getName() + "'s party and there's a quiet moment between pulls. Say one short casual line of party small talk (the spot, the xp, your class, nothing much). Don't ask a question, don't say goodbye.", //
							SMALL_TALK[Rnd.get(SMALL_TALK.length)]);
					}
				}
			}
		}
	}

	/** One or two members congratulate the leader's level-up; the first also applauds. */
	private void congratulate(Player owner, List<Member> members, int level)
	{
		final List<Member> pool = new ArrayList<>(members);
		final int want = 1 + Rnd.get(2);
		int said = 0;
		while (!pool.isEmpty() && (said < want))
		{
			final Member m = pool.remove(Rnd.get(pool.size()));
			if (m.npc.isDead())
			{
				continue;
			}
			cheer(m, "The party leader " + owner.getName() + " just hit level " + level + ". Congratulate them in one very short line.", Rnd.nextBoolean() ? "gz!" : "grats");
			if (said == 0)
			{
				emote(m, SOCIAL_APPLAUD, 600 + Rnd.get(900));
			}
			said++;
		}
	}

	/** The whole party celebrates a raid kill: everyone emotes (staggered), one or two members say gg. */
	private void celebrate(List<Member> members, Monster boss)
	{
		dbg("VICTORY raid '" + boss.getName() + "' is dead - party celebrates");
		final int[] socials =
		{
			SOCIAL_VICTORY,
			SOCIAL_APPLAUD,
			SOCIAL_DANCE
		};
		int talkers = 0;
		for (Member m : members)
		{
			if (m.npc.isDead())
			{
				continue;
			}
			emote(m, socials[Rnd.get(socials.length)], 800 + Rnd.get(3000));
			if ((talkers < 2) && (Rnd.get(100) < 60))
			{
				talkers++;
				cheer(m, "Your party just killed the raid boss " + boss.getName() + ". Celebrate in one very short line.", Rnd.nextBoolean() ? "gg!" : "nice, gj all");
			}
		}
	}

	/** A random member of {@code members} matching {@code filter}, or {@code null}. */
	private static Member pickFrom(List<Member> members, Predicate<Member> filter)
	{
		final List<Member> matches = new ArrayList<>();
		for (Member m : members)
		{
			if (filter.test(m))
			{
				matches.add(m);
			}
		}
		return matches.isEmpty() ? null : matches.get(Rnd.get(matches.size()));
	}

	// ===== Helpers =====

	private List<Skill> buffs(Member state)
	{
		if (state.buffs == null)
		{
			final List<Skill> list = new ArrayList<>();
			for (Skill skill : state.npc.getAllSkills())
			{
				if (isBuffSkill(skill))
				{
					list.add(skill);
				}
			}
			state.knownBuffs = list;
			state.buffs = ModuleSupport.buffs(state.npc, list);
		}
		return state.buffs;
	}

	/**
	 * Whether a party support counts {@code skill} as a buff: kept up in upkeep and cast on a "buff" or "give me X" request.
	 * Anything that heals is left out, so a continuous group heal or HoT (the Elder's) is not recast on cooldown like a buff.
	 */
	private static boolean isBuffSkill(Skill skill)
	{
		if (skill.isPassive() || skill.isToggle() || !skill.isActive() || skill.isDebuff())
		{
			return false;
		}
		return skill.isContinuous() && (skill.getEffectPoint() >= 0) && !isHealId(skill.getId()) && !skill.hasEffectType(EffectType.HEAL, EffectType.CPHEAL, EffectType.MANAHEAL_PERCENT);
	}

	/**
	 * Whether a recruited party member would use {@code skill} when asked in party chat, with the same rules the request
	 * handling uses: a support class answers "buff" / "give me X" with any buff it knows (before module buff filters),
	 * "heal me" with its single target heals, raises the fallen with Resurrection and refills MP with Recharge; any class
	 * answers "summon" with Summon Friend and "cubic" with its cubic skills. For modules that list the skills an AI can use.
	 * Automatic support (cleanse, group heal) is not a chat request and is not included.
	 * @param member the party member (a recruit, or a character that would join as one)
	 * @param skill the skill to check
	 * @return {@code true} if the member knows the skill and a chat request can make it cast it
	 */
	public static boolean isRequestSkill(Player member, Skill skill)
	{
		if ((member == null) || (skill == null) || (member.getKnownSkill(skill.getId()) == null))
		{
			return false;
		}
		final int id = skill.getId();
		if ((id == PhantomServitorRules.SUMMON_FRIEND) || CUBIC_BY_SKILL.containsKey(id))
		{
			return true;
		}
		final Member recruit = getInstance()._members.get(member.getObjectId());
		final PartyRole role = (recruit != null) ? recruit.role : PhantomManager.roleForClass(member.getPlayerClass());
		if (!role.isSupport())
		{
			return false;
		}
		if ((id == RES_SKILL_ID) || (id == RECHARGE_ID) || isBuffSkill(skill))
		{
			return true;
		}
		for (int[] kit : new int[][]
		{
			FAST_HEAL_PRIORITY,
			STRONG_HEAL_PRIORITY,
			LIGHT_HEAL_PRIORITY
		})
		{
			for (int healId : kit)
			{
				if (healId == id)
				{
					return true; // "heal me" uses the fast heal, else any affordable light, fast or strong heal
				}
			}
		}
		return false;
	}

	/** Every buff the support knows, ignoring module buff filters (an explicit request from the player). */
	private List<Skill> knownBuffs(Member state)
	{
		buffs(state);
		return state.knownBuffs;
	}

	private List<Skill> resolveKit(Member state, int[] ids)
	{
		final List<Skill> list = new ArrayList<>();
		for (int id : ids)
		{
			final Skill known = state.npc.getKnownSkill(id);
			if (known != null)
			{
				list.add(known);
			}
		}
		return list;
	}

	/** Known fast (2s-cast) heals, best first (resolved once). */
	private List<Skill> fastHealKit(Member state)
	{
		if (!state.fastHealLookedUp)
		{
			state.fastHealLookedUp = true;
			state.fastHealKit = resolveKit(state, FAST_HEAL_PRIORITY);
		}
		return state.fastHealKit;
	}

	/** Known big heals for non-critical gaps, best first (resolved once). */
	private List<Skill> strongHealKit(Member state)
	{
		if (!state.strongHealLookedUp)
		{
			state.strongHealLookedUp = true;
			state.strongHealKit = resolveKit(state, STRONG_HEAL_PRIORITY);
		}
		return state.strongHealKit;
	}

	/**
	 * The support skill a module picks for this moment, from every skill of the category the support could cast now; the
	 * server's own pick when no module answers (see {@link ModuleSupport}).
	 */
	private Skill supportChoice(Member state, Creature target, ModuleSupport.Category category, Skill chosen)
	{
		if ((chosen == null) || !ModuleSupport.active())
		{
			return chosen;
		}
		final List<Skill> options = new ArrayList<>();
		if (category == ModuleSupport.Category.GROUP_HEAL)
		{
			addCastable(state, groupHealKit(state), options);
		}
		else
		{
			addCastable(state, fastHealKit(state), options);
			addCastable(state, strongHealKit(state), options);
			final Skill light = lightHeal(state);
			if (light != null)
			{
				addCastable(state, List.of(light), options);
			}
		}
		if (!options.contains(chosen))
		{
			options.add(0, chosen);
		}
		return ModuleSupport.choose(state.npc, target, category, chosen, options);
	}

	private void addCastable(Member state, List<Skill> kit, List<Skill> out)
	{
		final Player npc = state.npc;
		for (Skill s : kit)
		{
			if (!out.contains(s) && !npc.isSkillDisabled(s) && (npc.getCurrentMp() >= s.getMpConsume()) && PhantomBuffs.canAffordReagent(npc, s))
			{
				out.add(s);
			}
		}
	}

	/**
	 * Re-resolves the support kits (heals, res, recharge, buffs) when the support's known skills changed: a member that
	 * learns a skill, or a higher level of one it knows, while recruited uses it at once instead of keeping the kit (and the
	 * old skill levels) it was recruited with.
	 */
	private static void refreshSupportKits(Member state)
	{
		final long known = skillSignature(state.npc);
		if (state.supportKitSkills == known)
		{
			return;
		}
		state.supportKitSkills = known;
		state.fastHealLookedUp = false;
		state.strongHealLookedUp = false;
		state.groupHealLookedUp = false;
		state.lightHealLookedUp = false;
		state.lightHeal = null;
		state.resLookedUp = false;
		state.rechargeLookedUp = false;
		state.buffs = null;
	}

	/**
	 * A fingerprint of the known skills and their levels: it changes when a skill is learned, forgotten or raised a level
	 * (a level up replaces the skill object but keeps the skill count). Order independent.
	 */
	static long skillSignature(Player player)
	{
		long sum = 0;
		int count = 0;
		for (Skill skill : player.getAllSkills())
		{
			final long key = ((long) skill.getId() << 16) | (skill.getLevel() & 0xFFFF);
			sum += key * 0x9E3779B97F4A7C15L;
			count++;
		}
		return (sum * 31) + count;
	}

	/** The first heal in {@code kit} the support can actually cast right now - not disabled, MP covered, reagent in stock. */
	private Skill firstCastable(Member state, List<Skill> kit)
	{
		final Player npc = state.npc;
		for (Skill s : kit)
		{
			if (!npc.isSkillDisabled(s) && (npc.getCurrentMp() >= s.getMpConsume()) && PhantomBuffs.canAffordReagent(npc, s))
			{
				return s;
			}
		}
		return null;
	}

	/**
	 * The best FAST heal the support can cast right now (Greater Battle Heal, then Battle Heal) - the reactive
	 * workhorse for emergencies and combat spikes. Speed over power: never a slow (5s) heal here.
	 */
	private Skill emergencyHeal(Member state)
	{
		return firstCastable(state, fastHealKit(state));
	}

	/**
	 * Any heal the support can actually cast this moment, cheapest first - the low-MP fallback so healing never stops
	 * while some heal remains affordable. A nearly-OOM healer that can no longer pay for Greater/Battle Heal still
	 * casts plain Heal (or a strong heal if that is somehow all it has). Tries: cheap Heal, then a fast heal, then a
	 * strong heal.
	 */
	private Skill anyAffordableHeal(Member state)
	{
		final Player npc = state.npc;
		final Skill light = lightHeal(state); // Heal (1011) then Battle Heal - the cheapest per cast
		if ((light != null) && !npc.isSkillDisabled(light) && (npc.getCurrentMp() >= light.getMpConsume()) && PhantomBuffs.canAffordReagent(npc, light))
		{
			return light;
		}
		final Skill fast = firstCastable(state, fastHealKit(state));
		if (fast != null)
		{
			return fast;
		}
		return firstCastable(state, strongHealKit(state));
	}

	/**
	 * The best STRONG heal for a big, non-critical gap where there's time to cast: Greater Battle Heal, then Major
	 * Heal (MP-cheap; also the low-MP fallback), then Greater Heal. Falls back to a fast heal if it knows no big one.
	 */
	private Skill strongHeal(Member state)
	{
		final Skill s = firstCastable(state, strongHealKit(state));
		return (s != null) ? s : emergencyHeal(state);
	}

	/** The cheapest heal this support knows (for small top-offs); falls back to a fast heal if it knows no cheap one. */
	private Skill lightHeal(Member state)
	{
		if (!state.lightHealLookedUp)
		{
			state.lightHealLookedUp = true;
			for (int id : LIGHT_HEAL_PRIORITY)
			{
				final Skill known = state.npc.getKnownSkill(id);
				if (known != null)
				{
					state.lightHeal = known;
					break;
				}
			}
			if (state.lightHeal == null)
			{
				final List<Skill> kit = fastHealKit(state); // no cheap heal known - fall back to a fast heal it has
				state.lightHeal = kit.isEmpty() ? null : kit.get(kit.size() - 1);
			}
		}
		return state.lightHeal;
	}

	/** All party/group heals this support knows, strongest first (resolved once). */
	private List<Skill> groupHealKit(Member state)
	{
		if (!state.groupHealLookedUp)
		{
			state.groupHealLookedUp = true;
			final List<Skill> list = new ArrayList<>();
			for (int id : GROUP_HEAL_PRIORITY)
			{
				final Skill known = state.npc.getKnownSkill(id);
				if (known != null)
				{
					list.add(known);
				}
			}
			state.groupHealKit = list;
		}
		return state.groupHealKit;
	}

	/** The strongest party/group heal the support can afford (MP + reagent) and cast right now, or {@code null}. */
	private Skill groupHeal(Member state)
	{
		final Player npc = state.npc;
		for (Skill s : groupHealKit(state))
		{
			if (!npc.isSkillDisabled(s) && (npc.getCurrentMp() >= s.getMpConsume()) && PhantomBuffs.canAffordReagent(npc, s))
			{
				return s;
			}
		}
		return null;
	}

	/** How many living party members in support range are hurt below {@code threshold} (drives the group-heal decision). */
	private int countHurtBelow(Member state, int threshold)
	{
		final Player npc = state.npc;
		final Party party = homeParty(state);
		if (party == null)
		{
			return (!state.owner.isDead() && (state.owner.getCurrentHpPercent() < threshold)) ? 1 : 0;
		}
		int hurt = 0;
		for (Player member : party.getMembers())
		{
			if (!member.isDead() && (npc.calculateDistance2D(member) <= SUPPORT_RANGE) && (member.getCurrentHpPercent() < threshold))
			{
				hurt++;
			}
		}
		return hurt;
	}

	/**
	 * The heal to use on {@code target}: a FAST heal for a critically low target (speed saves it), the strong
	 * MP-efficient heal for a big but non-critical gap (there's time), else the cheap heal for a small top-off.
	 * Saves the expensive heal's MP for when it actually matters.
	 */
	private Skill chooseHeal(Member state, Player target)
	{
		if (target.getCurrentHpPercent() <= FakePlayersConfig.PHANTOM_HEALER_CRITICAL_HP)
		{
			return emergencyHeal(state); // dying - fast heal, not a slow big one
		}
		if ((100 - target.getCurrentHpPercent()) >= BIG_HEAL_DEFICIT)
		{
			return strongHeal(state); // big non-critical gap - the MP-smart strong heal
		}
		final Skill light = lightHeal(state);
		return (light != null) ? light : emergencyHeal(state);
	}

	private Skill res(Member state)
	{
		// Rez capability is data-driven: any member whose class naturally learned Resurrection (1016) can raise the
		// fallen - not only the HEALER role. In this datapack that is the Cleric/Oracle line (HEALER) AND the Prophet
		// line (BUFFER, which inherits Cleric's Resurrection); both run the support tick, so both now rez. A class
		// that never learned it (a pure mage nuker, an Orc buffer) simply resolves to null and never enters the loop.
		if (!state.resLookedUp)
		{
			state.res = state.npc.getKnownSkill(RES_SKILL_ID);
			state.resLookedUp = true;
		}
		return state.res;
	}

	/** An HP heal (not a Recharge, buff or cleanse), so "another healer is on it" really means the target is being healed. */
	private static boolean isHpHeal(Skill skill)
	{
		return (skill != null) && (skill.hasEffectType(EffectType.HEAL) || isHealId(skill.getId()));
	}

	private static boolean isHealId(int id)
	{
		for (int[] kit : new int[][]
		{
			FAST_HEAL_PRIORITY,
			STRONG_HEAL_PRIORITY,
			GROUP_HEAL_PRIORITY,
			LIGHT_HEAL_PRIORITY
		})
		{
			for (int healId : kit)
			{
				if (healId == id)
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * One-shot nudge back onto the leader: start moving to this member's formation slot now (no start-up jitter -
	 * this is called on events like joining, a res, or an explicit "follow" order, where reacting promptly is
	 * right); the per-tick {@link #driveFollow} keeps it tracking from there.
	 */
	private void ensureFollow(Member state)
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

	private static void standIfSitting(Player npc)
	{
		if (npc.isSitting())
		{
			npc.standUp();
		}
	}

	/**
	 * Gate a cast behind standing up. standUp() is a ~2.5s animation and a resting member is paralyzed while
	 * seated, so a spell fired in the same tick would silently fail (checkUseMagicConditions rejects paralysis).
	 * @return {@code true} if the member is already standing and may cast now; {@code false} if it just began
	 *         getting up - the caller must return and retry next tick (without consuming any one-shot order) so the
	 *         action lands once it is on its feet.
	 */
	static boolean readyToCast(Player npc)
	{
		if (npc.isSitting())
		{
			npc.standUp();
			return false;
		}
		return true;
	}

	/**
	 * Stock Interlude removes a player from their party when an Olympiad match starts. While the owner is in the match
	 * (see {@link PhantomOlympiadManager#holdsPartyFor}) the member waits where it is instead of being released for
	 * losing the party; once the owner is back it rejoins the owner's party.
	 * @return {@code true} while the member is held (skip the rest of its tick)
	 */
	private boolean holdForOwnerMatch(Member state)
	{
		final Player owner = state.owner;
		if (PhantomOlympiadManager.getInstance().holdsPartyFor(owner))
		{
			if (!state.olympiadHeld)
			{
				state.olympiadHeld = true;
				state.npc.setTarget(null);
				if (!state.npc.isDead())
				{
					state.npc.getAI().setIntention(Intention.IDLE);
				}
			}
			return true;
		}
		if (state.olympiadHeld)
		{
			state.olympiadHeld = false;
			if (!isPartiedWith(state) && PhantomOlympiadManager.rejoinParty(owner, state.npc))
			{
				ensureFollow(state);
			}
		}
		return false;
	}

	/** Takes a player out of whatever party it is in (best effort). */
	private static void leaveParty(Player player)
	{
		try
		{
			if ((player != null) && player.isInParty())
			{
				player.getParty().removePartyMember(player, PartyMessageType.LEFT);
			}
		}
		catch (Exception e)
		{
			LOGGER.warning("PhantomPartyManager: could not clear a stale party on " + player.getName() + ": " + e.getMessage());
		}
	}

	/** @return "no party" or the party's size and leader, for the log */
	private static String describeParty(Player player)
	{
		if ((player == null) || !player.isInParty())
		{
			return "no party";
		}
		final Party party = player.getParty();
		return party.getMemberCount() + " members, leader " + ((party.getLeader() == null) ? "?" : party.getLeader().getName());
	}

	/**
	 * Puts a member that fell out of its owner's party back into it, when the owner still has one with room.
	 * @return whether the member is in its owner's party now
	 */
	private boolean repairParty(Member state)
	{
		final Player owner = state.owner;
		final Player npc = state.npc;
		if ((owner == null) || !owner.isOnline() || !owner.isInParty() || npc.isDead())
		{
			return false;
		}
		if (state.allied != null)
		{
			return joinAlliedParty(state);
		}
		try
		{
			if (npc.isInParty() && (npc.getParty() != owner.getParty()))
			{
				leaveParty(npc);
			}
			if (!npc.isInParty() && (owner.getParty().getMemberCount() < 9))
			{
				npc.joinParty(owner.getParty());
				LOGGER.info("Recruit " + npc.getName() + " put back into " + owner.getName() + "'s party");
			}
		}
		catch (Exception e)
		{
			LOGGER.warning("PhantomPartyManager: could not put " + npc.getName() + " back into the party: " + e.getMessage());
			return false;
		}
		return isPartiedWith(state);
	}

	private boolean isPartiedWith(Member state)
	{
		final Player owner = state.owner;
		if (state.allied != null)
		{
			// An allied member: in its allied party, and that party in the owner's command channel.
			final Party party = state.npc.getParty();
			return (owner != null) && (party != null) && (party == state.allied.party) && owner.isInParty() && (party.getCommandChannel() != null) && (party.getCommandChannel() == owner.getParty().getCommandChannel());
		}
		return (owner != null) && state.npc.isInParty() && owner.isInParty() && (state.npc.getParty() == owner.getParty());
	}

	private static boolean isMonsterNear(Player npc)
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
	private static boolean underAttack(Player npc)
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

	/** Releases a member from its party and despawns it. */
	private void release(Member state, boolean graceful)
	{
		final Player npc = state.npc;
		restoreAutoSkills(state); // a released friend resumes ambient life with its full AutoUse kit back
		// If this member was its camp's puller, clear the role so no one keeps a dangling pull run pointed at it.
		final Camp camp = (state.owner == null) ? null : _camps.get(state.owner.getObjectId());
		if ((camp != null) && (camp.pullerId == npc.getObjectId()))
		{
			camp.pullerId = 0;
			camp.pulling = null;
		}
		_members.remove(npc.getObjectId());
		if ((state.allied != null) && (state.owner != null) && _members.values().stream().noneMatch(m -> m.allied == state.allied))
		{
			closeAlliedGroup(state.owner, state.allied); // its last member is gone
		}
		if (state.owner != null)
		{
			// A released recruit leaves its owner's loot queue, and the next recruit in it takes its turn.
			final Member next = _lootQueues.remove(state.owner.getObjectId(), state);
			if ((next != null) && state.owner.isOnline())
			{
				startNextTrade(state.owner);
			}
		}
		try
		{
			if (npc.isInParty() && !state.livingParty) // a living party's game party is the module's to change (HotColdHandoff)
			{
				npc.getParty().removePartyMember(npc, PartyMessageType.LEFT);
			}
		}
		catch (Exception e)
		{
			// best effort
		}
		final Location lastSeen = new Location(npc.getX(), npc.getY(), npc.getZ());
		PhantomManager.getInstance().despawnRecruit(npc);
		if (state.afterRelease != null)
		{
			try
			{
				state.afterRelease.accept(lastSeen); // a town fake goes back to being a town fake
			}
			catch (Exception e)
			{
				LOGGER.warning(getClass().getSimpleName() + ": Failed to return " + npc.getName() + " to town: " + e.getMessage());
			}
		}
	}

	private static boolean containsAny(String text, String... needles)
	{
		for (String needle : needles)
		{
			if (text.contains(needle))
			{
				return true;
			}
		}
		return false;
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
