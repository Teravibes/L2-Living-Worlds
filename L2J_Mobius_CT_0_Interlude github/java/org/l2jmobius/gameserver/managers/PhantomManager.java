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

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.w3c.dom.Document;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.IXmlReader;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.ai.Action;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.custom.AutoPlayConfig;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.HennaData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.skill.holders.SkillHolder;
import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.data.holders.PetLevelData;
import org.l2jmobius.gameserver.data.holders.PetData;
import org.l2jmobius.gameserver.data.xml.PetDataTable;
import org.l2jmobius.gameserver.data.xml.PetSkillData;
import org.l2jmobius.gameserver.data.xml.PhantomPlaystyleData;
import org.l2jmobius.gameserver.data.xml.InitialEquipmentData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.data.xml.RecipeData;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.data.xml.SkillTreeData;
import org.l2jmobius.gameserver.managers.PhantomWeaponSets.GearContext;
import org.l2jmobius.gameserver.managers.PhantomWeaponSets.WeaponKind;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.pathfinding.GeoLocation;
import org.l2jmobius.gameserver.geoengine.pathfinding.PathFinding;
import org.l2jmobius.gameserver.livingpop.HotDecisionLog;
import org.l2jmobius.gameserver.livingpop.BotMounts;
import org.l2jmobius.gameserver.livingpop.BotSpares;
import org.l2jmobius.gameserver.livingpop.BotStores;
import org.l2jmobius.gameserver.livingpop.BeastFeeding;
import org.l2jmobius.gameserver.livingpop.ChestRules;
import org.l2jmobius.gameserver.livingpop.DimensionalRifts;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.ColdHeroes;
import org.l2jmobius.gameserver.livingpop.Enchanting;
import org.l2jmobius.gameserver.livingpop.WarBattleRules;
import org.l2jmobius.gameserver.livingpop.LivingGear;
import org.l2jmobius.gameserver.livingpop.LivingGifts;
import org.l2jmobius.gameserver.livingpop.LivingManor;
import org.l2jmobius.gameserver.livingpop.ManorPlanner;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.model.olympiad.PhantomOlympiadBridge;
import org.l2jmobius.gameserver.livingpop.SupplyPlanner;
import org.l2jmobius.gameserver.model.actor.enums.player.MountType;
import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.BypassHandler;
import org.l2jmobius.gameserver.handler.IBypassHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.player.CursedWeapon;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.actor.appearance.PlayerAppearance;
import org.l2jmobius.gameserver.model.actor.enums.creature.Race;
import org.l2jmobius.gameserver.model.actor.enums.creature.Team;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.holders.player.AutoPlaySettingsHolder;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.actor.holders.player.AutoUseSettingsHolder;
import org.l2jmobius.gameserver.model.actor.holders.player.ClassType;
import org.l2jmobius.gameserver.model.actor.holders.player.Duel;
import org.l2jmobius.gameserver.model.actor.holders.npc.AggroInfo;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerAppearance;
import org.l2jmobius.gameserver.model.actor.instance.Chest;
import org.l2jmobius.gameserver.model.actor.instance.FeedableBeast;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.actor.instance.TamedBeast;
import org.l2jmobius.gameserver.model.actor.instance.Pet;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.events.Containers;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDamageReceived;
import org.l2jmobius.gameserver.model.events.holders.actor.player.OnPlayerLogout;
import org.l2jmobius.gameserver.model.events.listeners.AbstractEventListener;
import org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.groups.PartyDistributionType;
import org.l2jmobius.gameserver.model.groups.PartyMessageType;
import org.l2jmobius.gameserver.model.item.Armor;
import org.l2jmobius.gameserver.model.item.Henna;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.holders.InitialEquipment;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.options.Augmentation;
import org.l2jmobius.gameserver.util.LocationUtil;
import org.l2jmobius.gameserver.network.serverpackets.ExFishingStart;
import org.l2jmobius.gameserver.network.serverpackets.ExFishingEnd;
import org.l2jmobius.gameserver.model.item.type.ArmorType;
import org.l2jmobius.gameserver.model.item.type.CrystalType;
import org.l2jmobius.gameserver.model.item.type.ActionType;
import org.l2jmobius.gameserver.model.item.type.EtcItemType;
import org.l2jmobius.gameserver.model.item.type.WeaponType;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType;
import org.l2jmobius.gameserver.network.holders.TradeItem;
import org.l2jmobius.gameserver.network.holders.TradeList;
import org.l2jmobius.gameserver.model.skill.AbnormalType;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.holders.SkillLearn;
import org.l2jmobius.gameserver.model.skill.targets.TargetType;
import org.l2jmobius.gameserver.model.item.recipe.ManufactureItem;
import org.l2jmobius.gameserver.model.item.recipe.RecipeList;
import org.l2jmobius.gameserver.model.skill.CommonSkill;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.modules.ModuleTeams;
import org.l2jmobius.gameserver.network.Disconnection;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.network.serverpackets.ExDuelAskStart;
import org.l2jmobius.gameserver.network.serverpackets.L2Friend;
import org.l2jmobius.gameserver.network.serverpackets.MagicSkillUse;
import org.l2jmobius.gameserver.network.serverpackets.PrivateStoreMsgBuy;
import org.l2jmobius.gameserver.network.serverpackets.PrivateStoreMsgSell;
import org.l2jmobius.gameserver.network.serverpackets.RecipeShopMsg;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2jmobius.gameserver.taskmanagers.AttackStanceTaskManager;
import org.l2jmobius.gameserver.taskmanagers.AutoPlayTaskManager;
import org.l2jmobius.gameserver.taskmanagers.AutoUseTaskManager;

/**
 * Real-Player phantom system.
 * <p>
 * A phantom is a genuine {@link Player} database object with no client attached - the same
 * clientless-Player pattern Mobius ships for offline traders / offline-play
 * ({@code OfflineTraderTable}, {@code OfflinePlayTable}). That gives it real skills, inventory, stats,
 * leveling and PvP eligibility an NPC cannot have.
 * <p>
 * <b>Combat is delegated to the engine's native auto-hunt</b> ({@link AutoPlayTaskManager} +
 * {@link AutoUseTaskManager}) - the exact systems {@code OfflinePlayTable.restoreOfflinePlayers}
 * uses to make a clientless player farm. They handle target selection, movement (geodata
 * pathfinding), attacking, skills, buffs, soulshots and potions. This manager owns the <b>macro</b>
 * layer: data-driven deployment from {@code data/PhantomPopulations.xml}, gearing, supervision and
 * death-respawn.
 */
public class PhantomManager implements IXmlReader
{
	private PhantomPopulationLoader _phantomPopulationLoader; // made on first use: holds only this manager, so a second copy made by a racing thread is harmless

	PhantomPopulationLoader phantomPopulationLoader()
	{
		PhantomPopulationLoader helper = _phantomPopulationLoader;
		if (helper == null)
		{
			helper = new PhantomPopulationLoader(this);
			_phantomPopulationLoader = helper;
		}
		return helper;
	}

	private PhantomCharacterFactory _phantomCharacterFactory; // made on first use: holds only this manager, so a second copy made by a racing thread is harmless

	PhantomCharacterFactory phantomCharacterFactory()
	{
		PhantomCharacterFactory helper = _phantomCharacterFactory;
		if (helper == null)
		{
			helper = new PhantomCharacterFactory(this);
			_phantomCharacterFactory = helper;
		}
		return helper;
	}

	private PhantomLivingAdapter _phantomLivingAdapter; // made on first use: holds only this manager, so a second copy made by a racing thread is harmless

	PhantomLivingAdapter phantomLivingAdapter()
	{
		PhantomLivingAdapter helper = _phantomLivingAdapter;
		if (helper == null)
		{
			helper = new PhantomLivingAdapter(this);
			_phantomLivingAdapter = helper;
		}
		return helper;
	}

	private PhantomFriends _phantomFriends; // made on first use: holds only this manager, so a second copy made by a racing thread is harmless

	PhantomFriends phantomFriends()
	{
		PhantomFriends helper = _phantomFriends;
		if (helper == null)
		{
			helper = new PhantomFriends(this);
			_phantomFriends = helper;
		}
		return helper;
	}

	private PhantomHunterDriver _phantomHunterDriver; // made on first use: holds only this manager, so a second copy made by a racing thread is harmless

	PhantomHunterDriver phantomHunterDriver()
	{
		PhantomHunterDriver helper = _phantomHunterDriver;
		if (helper == null)
		{
			helper = new PhantomHunterDriver(this);
			_phantomHunterDriver = helper;
		}
		return helper;
	}

	private final PhantomHunterV2 _phantomHunterV2 = new PhantomHunterV2(this); // hot hunting 2.0 (HotHunting = V2); holds only this manager

	PhantomHunterV2 phantomHunterV2()
	{
		return _phantomHunterV2;
	}

	private final PhantomPvpDriver _phantomPvpDriver = new PhantomPvpDriver(this); // made once: it holds the help calls, war-fight asks and strike asks

	PhantomPvpDriver phantomPvpDriver()
	{
		return _phantomPvpDriver;
	}

	private PhantomEventDriver _phantomEventDriver; // made on first use: holds only this manager, so a second copy made by a racing thread is harmless

	PhantomEventDriver phantomEventDriver()
	{
		PhantomEventDriver helper = _phantomEventDriver;
		if (helper == null)
		{
			helper = new PhantomEventDriver(this);
			_phantomEventDriver = helper;
		}
		return helper;
	}

	static final Logger LOGGER = Logger.getLogger(PhantomManager.class.getName());

	static final String ACCOUNT_NAME = "phantom";
	// Regulars persist across restarts (stable charId) so a future friend tier can reference them by id; they
	// live under this distinct account so the boot sweep (which only targets ACCOUNT_NAME) never touches them
	// and despawn() knows to keep their row instead of deleting it.
	static final String ACCOUNT_NAME_REGULAR = "phantom_regular";
	// Living Population (opt-in module) hot characters. Persistent like regulars (their row is kept across the
	// hot/cold handoff and restarts) but on their own account so they are never swept, never friend-managed, and
	// never counted as human observers by the module. See spawnLivingPopulationPhantom / coolLivingPopulationPhantom.
	static final String ACCOUNT_NAME_LIVINGPOP = "living_population";
	// Olympiad roster nobles (PhantomOlympiadManager) live on their own account: persistent like regulars, since their
	// Olympiad record and Hero status are keyed to the charId, but never part of the friend tier. The boot sweep only
	// targets ACCOUNT_NAME, so it never touches them either.
	public static final String ACCOUNT_NAME_NOBLE = "phantom_noble";
	// An idle roster noble takes a short stroll near its Olympiad Manager every so often, so the crowd is not frozen.
	static final long OLYMPIAN_WANDER_MIN_MS = 20000;
	static final long OLYMPIAN_WANDER_MAX_MS = 60000;
	static final int OLYMPIAN_WANDER_RADIUS = 250;
	// A roster noble still down this long after its match (the stock return teleport normally revives it) stands up.
	static final long OLYMPIAN_REVIVE_DELAY_MS = 10000;
	// Both sides of a match stand 1800 apart at the start; the opponent search covers the whole stadium.
	static final int OLYMPIAD_OPPONENT_RANGE = 4000;
	// Archer kiting: how long a kite run may take before the archer re-engages, the shortest step worth taking, and how
	// far from its party leader a member may kite.
	static final long KITE_RUN_MS = 1500;
	static final int KITE_MIN_STEP = 100;
	static final int KITE_LEADER_LEASH = 900;
	// Short grace after a player's EnterWorld before we login-spawn their befriended regulars, so login itself
	// finishes first and the spawn work runs off the login (packet) thread.
	static final long FRIEND_SPAWN_DELAY = 3000;
	// Supervisor cadence: cleanup gone phantoms and revive/respawn dead ones. Combat runs on AutoPlay's
	// own 700ms loop, so this can be lazy.
	private static final long SUPERVISE_INTERVAL = 5000;
	// How often phantoms drop a monster another phantom or a real player is already fighting, so they
	// spread over the mobs instead of ganging one. Fast tick - this should feel responsive.
	static final long DECONFLICT_INTERVAL = 1000;
	// How long a dead phantom stays down before it is replaced (population) or revived (ad-hoc).
	private static final long RESPAWN_DELAY = 15000;
	// On-demand activation: a population's phantoms exist only while a real player is near its anchor, and
	// despawn a short while after the last one leaves. Keeps memory/DB free for empty zones and rolls a
	// fresh crowd on every visit. ACTIVATION_MARGIN is added to the group radius to decide "near"; the
	// grace delay avoids spawn/despawn thrash when a player skirts the edge; the stagger spreads the spawn
	// cost (DB insert + level + gear per phantom) over a few ticks so entering a zone does not hitch.
	static final int ACTIVATION_MARGIN = 2000;
	static final long DEACTIVATE_DELAY = 30000;
	static final long SPAWN_STAGGER = 250;
	// AutoPlay "next target" modes (mirrors the client toggle): 1 = monsters only.
	static final int TARGET_MODE_MONSTER = 1;
	// AutoPlay auto-action id for the basic melee attack. Without it, AutoPlay treats the character as a
	// mage caster that never auto-hits (see AutoPlayTaskManager.isMageCaster).
	static final int AUTO_ATTACK_ACTION = 2;
	// Emergency / panic self-buffs a phantom must NOT auto-maintain as ordinary buff upkeep. These are
	// situational, long-cooldown "panic buttons": several root or immobilize the caster (Ultimate Defense and
	// the barriers apply an ImmobileBuff), some can only be cast at low HP (Guts/Frenzy = PINCH), and all waste a
	// multi-minute reuse if popped on trash at full HP - which is how a tank ended up standing frozen out of
	// combat with Ultimate Defense running. They belong to the manager survival layer and the playstyle PANIC
	// entries, which fire them only when actually needed. Matched by abnormal type so no per-skill id list is
	// needed; offensive damage steroids (Snipe/Rapid Fire/Dead Eye, War Cry, Rage, ...) are deliberately kept.
	static final Set<AbnormalType> PANIC_SELF_BUFFS = EnumSet.of(AbnormalType.PD_UP_SPECIAL, AbnormalType.AVOID_UP_SPECIAL, AbnormalType.INVINCIBILITY, AbnormalType.ULTIMATE_BUFF, AbnormalType.HERO_BUFF, AbnormalType.PINCH, AbnormalType.RESURRECTION_SPECIAL, AbnormalType.MIRAGE, AbnormalType.AVOID_SKILL, AbnormalType.COUNTER_SKILL, AbnormalType.FORCE_MEDITATION);
	// Own-MP floor for a field hunter driving its class playstyle: below this percent the engine skips
	// spending skills (PANIC/LIMIT survival casts are exempt) so a hunter keeps enough MP to auto-attack
	// instead of going fully OOM. Recruited members use their own per-role reserve in PhantomPartyManager.
	static final int HUNTER_MP_RESERVE = 15;
	// Dagger rear positioning (FPC-144): only once within this range of the target, a step's walk window, blocked steps
	// allowed per target, and how far behind the target's body edge the dagger stands.
	static final int HUNTER_REAR_RANGE = 300;
	static final long HUNTER_REAR_GRACE_MS = 1500;
	static final int HUNTER_REAR_MAX_TRIES = 3;
	static final int HUNTER_REAR_GAP = 25;
	// Retaliation anti-thrash: a hunter waits at least this long between target switches to an attacker, and
	// never abandons a current target already at/below the near-kill HP percent (finish the kill first).
	static final long RETARGET_COOLDOWN = 4000;
	static final int RETALIATE_NEAR_KILL_PERCENT = 15;
	// How many soulshots to hand a freshly geared phantom (no runtime restock yet).
	static final int SHOT_COUNT = 5000;
	// Arrows handed to an archer so its bow can actually fire (a bow with no ammunition does nothing). Big stack
	// so a farm session doesn't run dry; the engine auto-equips them into the left hand on the first shot.
	static final int ARROW_COUNT = 20000;
	// Recruited party members gear up for real content (unlike the cheap, intentionally-patchy ambient loadout):
	// a chance the member is an enchanted player, and if so a modest uniform enchant on its weapon + armor.
	// The chance and +min..+max range are configurable via FakePlayerRecruitEnchant* in FakePlayers.ini.
	// Healing potions for in-combat HP sustain while farming. Generous stack since phantoms fight a lot;
	// refreshed on every (re)spawn. Native auto-potion drinks one when HP falls below the percent.
	static final int HP_POTION_ID = 1539; // Greater Healing Potion
	static final int HP_POTION_COUNT = 20000;
	static final int HP_POTION_PERCENT = 60;
	// Living Population travel: the healing potions a living bot may carry (Lesser, normal, Greater), its Scroll of Escape
	// and the escape cast shown when it uses one.
	static final int[] LIVING_POTION_IDS =
	{
		1060,
		1061,
		1539
	};
	static final int LIVING_ESCAPE_ID = 736;
	// The paperdoll slots a Living Population bot wears its gear in (weapon, shield, armor and jewelry).
	static final int[] LIVING_GEAR_SLOTS =
	{
		Inventory.PAPERDOLL_RHAND,
		Inventory.PAPERDOLL_LHAND,
		Inventory.PAPERDOLL_CHEST,
		Inventory.PAPERDOLL_LEGS,
		Inventory.PAPERDOLL_HEAD,
		Inventory.PAPERDOLL_GLOVES,
		Inventory.PAPERDOLL_FEET,
		Inventory.PAPERDOLL_NECK,
		Inventory.PAPERDOLL_REAR,
		Inventory.PAPERDOLL_LEAR,
		Inventory.PAPERDOLL_RFINGER,
		Inventory.PAPERDOLL_LFINGER
	};
	static final int LIVING_ESCAPE_SKILL_ID = 2013;
	// Encounter actors fight once, so they carry a modest stack of the best potions and drink them from the fight tick.
	static final int ENC_ESCAPE_SCROLL_ID = 1538; // Blessed Scroll of Escape
	static final int ENC_ESCAPE_SKILL_ID = 2036;
	static final int ENC_ESCAPE_BELOW_PERCENT = 10;
	static final String[] ENC_ESCAPE_LINES =
	{
		"Nope. Not dying for this. Later, clown.",
		"You got lucky. Don't get comfortable.",
		"Whatever, I'm out. You're not worth my scroll.",
		"This isn't over. I'll be back with friends.",
		"Cheap. Real cheap. I'm leaving."
	};
	static final long ENC_PREP_MS = 10_000L;
	static final long ENC_PET_SKILL_GAP_MS = 4_000L;
	static final int ENC_POTION_COUNT = 300;
	static final int ENC_CP_POTION_ID = 5592; // Greater CP Potion (0.5 s reuse)
	static final int ENC_MP_POTION_ID = 728; // Mana Potion (0.5 s reuse)
	static final int ENC_CP_BELOW_PERCENT = 100;
	static final int ENC_HP_BELOW_PERCENT = 100;
	static final int ENC_MP_BELOW_PERCENT = 90;
	// Healing potions a party companion may carry, best first: Greater, normal, Lesser Healing Potion.
	static final int[] COMPANION_HP_POTIONS =
	{
		1539,
		1061,
		1060
	};
	// Emergency rez scroll: every recruited party member carries a small stack of Scroll of Resurrection (skill 2014)
	// so a party with no natural rezzer - an all-DPS group, or one whose only healer is also down - can still put a
	// fallen member or the leader back up. The party brain (PhantomPartyManager) only reaches for a scroll when nobody
	// alive can cast Resurrection itself, so a healer-led party keeps behaving exactly as before. Scrolls leave with
	// the phantom on despawn, so nothing leaks into the economy.
	static final int REZ_SCROLL_ID = 737;
	static final int REZ_SCROLL_COUNT = 3;
	// Dimensional Fragment: every phantom carries one, and topUpRiftFragments() raises a party phantom to the full
	// entry cost (General.ini RecruitCost to HeroCost, 18 to 33 by default) right before the party enters the rift.
	static final int DIMENSION_FRAGMENT_ID = 7079;
	// Buff reagents: a few support buffs consume an item per cast (the prophet's Greater Might / Greater Shield
	// and the caster's Clarity all eat Spirit Ore, id 3031). A clientless buffer that has none silently fails the
	// cast - the engine rejects it in checkDoCastConditions - and, since the buff never lands, re-tries it every
	// tick forever (the "high-level buffer stuck buffing in a loop"; a low-level one doesn't know those buffs, so
	// it never hit it). We hand every support phantom a large stack of whatever reagents its known buffs require,
	// so the greater buffs actually land and upkeep completes. Weight is a non-issue: diet mode zeroes it.
	static final int BUFF_REAGENT_COUNT = 20000;
	// Heal (1011). A support that does not learn it in its own class tree (the Warcryer line) must not cast it (FPC-408).
	static final int HEAL_SKILL_ID = 1011;
	// Minimum spacing between phantoms at spawn, so a group does not stack on one tile.
	static final int MIN_SEPARATION = 250;
	// First-occupation FIGHTER class ids per race (verified in FakePlayerAppearanceFactory), weighted by
	// repetition so phantoms vary in race/body type. All are melee, so the sword + soulshot path is shared.
	static final int[] FIGHTER_CLASS_POOL =
	{
		0, 0, 0, // Human Fighter
		18, 18, // Elven Fighter
		31, 31, // Dark Fighter
		44, // Orc Fighter
		53 // Dwarven Fighter
	};
	// First-occupation MYSTIC (DD) base classes; orcs/dwarves excluded (no nuker line).
	static final int[] MAGE_CLASS_POOL =
	{
		10, 10, // Human Mage
		25, // Elven Mystic
		38 // Dark Mystic
	};
	// How many (cheapest) candidate items to keep per slot/grade, so phantoms vary their look without
	// pulling in rare/expensive drops.
	static final int CANDIDATES_PER_SLOT = 6;
	// Recruited members should still use strong, role-correct weapons, but choosing the single most expensive
	// template made every member of a role/grade look identical. Roll among the strongest few compatible items.
	static final int PARTY_WEAPON_CANDIDATES = 6;
	/** A caster weapon counts among the strongest of its grade at this share of the best reference price or more. */
	static final double CASTER_TOP_TIER = 0.9;
	// Proximity dormancy: a phantom only runs the (costly) auto-hunt while a real, client-connected player
	// is near. Hysteresis (wake closer than sleep) stops it flapping at the boundary. Ideal for solo play:
	// only the handful of phantoms around you actually compute.
	private static final int WAKE_RANGE = 3500;
	private static final int SLEEP_RANGE = 4500;
	// Resting: when safe (no mob near, not in combat) and low on HP/MP, a phantom sits to regen, then
	// stands when recovered or threatened. This is what sustains mages (MP) and wounded fighters (HP).
	// HP uses a moderate band; MP (a caster's lifeblood) sits later but recovers all the way to full so a
	// nuker gets a proper refill instead of standing back up half-charged.
	private static final int REST_SIT_PERCENT = 35;
	static final int REST_STAND_PERCENT = 85;
	private static final int REST_MP_SIT_PERCENT = 30; // sit once MP drops to ~this
	static final int REST_MP_STAND_PERCENT = 100; // and stay seated until MP is fully restored
	static final int AGGRO_CANDIDATES = 8; // how many of the nearest monsters a hunter weighs by how many aggressive ones they would pull
	static final int KITE_TRIGGER_RANGE = 160; // a monster on the mage this close makes it step back
	static final int KITE_STEP = 300; // how far one step back goes
	static final int ARCHER_MELEE_REACH = 150; // a monster that reaches no further than this fights in melee: a solo V2 bow user steps back from it
	static final int KITE_MAX_STEPS = 3; // steps back per monster
	static final int KITE_CLEARANCE = 450; // it never steps back to within this of another monster
	static final long KITE_PAUSE = 4000; // between steps, so it can cast while the monster closes in
	static final long KITE_MOVE_MS = 1500; // how long it runs before casting again
	static final int REST_DANGER_RANGE = 700;
	// A Living Population bot plays like a player: it rests sooner (half HP or MP) whenever nothing is fighting it, even
	// with passive monsters around, and heals itself with its own heal before it reaches for a potion.
	private static final int LIVING_REST_SIT_PERCENT = 50;
	// A living bot in a party of living bots walks back to its leader beyond this, and helps with a fight within this.
	private static final double LIVING_PARTY_FOLLOW_RANGE = 900.0;
	// Autopilot leader with a party: it starts no new pull while a member is farther than this (but nearer than the
	// ignore range: a member that teleported away is not waited for) or is below these HP / MP percents.
	static final double AUTOPILOT_PARTY_WAIT_RANGE = 900.0;
	static final double AUTOPILOT_PARTY_IGNORE_RANGE = 4000.0;
	static final int AUTOPILOT_PARTY_HP_PERCENT = 60;
	static final int AUTOPILOT_PARTY_MP_PERCENT = 30;
	static final long AUTOPILOT_PARTY_MAX_WAIT_MS = 60000; // never waits longer than this for an AFK or stuck member to catch up
	// Once a member dips below those percents, the leader keeps waiting until it is back to REST_STAND_PERCENT HP and
	// REST_MP_STAND_PERCENT MP (a hunter's own stand-up levels), so a mage gets a real refill, not a release at 30%,
	// but never longer than this (a member taking damage or with an MP-draining toggle may never get there).
	static final long AUTOPILOT_PARTY_MAX_RECOVER_MS = 300000;
	private static final double LIVING_PARTY_ASSIST_RANGE = 1200.0;
	private static final int LIVING_REST_MP_SIT_PERCENT = 50;
	static final int LIVING_SELF_HEAL_PERCENT = 60;
	static final int LIVING_HEALER_POTION_PERCENT = 40; // potions are the backup once it has a heal of its own
	private static final long LIVING_SELF_HEAL_INTERVAL = 1000;
	static final int LIVING_ATTACKER_RANGE = 1500;
	// How far a hunter looks for a mob that is on it, to fight back: past an archer mob's bow range (Akaste Bone Archer
	// shoots from 1,100), so a mob shooting from afar is answered too (FPC-405).
	static final int RETALIATE_RANGE = 1500;
	// Share of phantoms that roll a (DD) mage instead of a fighter.
	static final int MAGE_CHANCE = 30;
	// Default chance a spawn uses one of a population's fixed "regular" identities (name/appearance) instead
	// of a fresh random one, giving that zone a few recognizable recurring faces. Only applies when the
	// population actually defines <regular> entries; overridable per-population via the regularChance attribute.
	private static final int REGULAR_CHANCE_DEFAULT = 25;
	// Safety ceiling on auto-generated regulars per population (regularCount), so a stray config can't flood one.
	static final int MAX_AUTO_REGULARS = 30;
	// Mage combat: casters don't move under AutoPlay, so a faster tick positions them. They walk IN to within
	// CAST_RANGE to nuke and then stand and cast (never backing off as the mob closes - that kites indefinitely);
	// when MP drops below CAST_MP_PERCENT they break off to rest (a pure caster is otherwise passive with no MP).
	// TOLERANCE is the casting-range slack that stops constant micro-repositioning.
	private static final long MAGE_TICK_INTERVAL = 1000;
	// Phantom PvP (self-defense) tick. Runs at the same cadence as the hunt deconflict pass; the pvpCombat tick
	// early-returns when the master switch is off, so it costs nothing on a server with PvP disabled.
	private static final long PVP_TICK_INTERVAL = 1000;
	// How close a hostile player must be for a phantom to notice it is under attack (mirrors REST_DANGER_RANGE).
	static final int PVP_DANGER_RANGE = 700;
	// A PvP opponent that leaves this range (or dies) ends the engagement; wider than PVP_DANGER_RANGE so a phantom
	// does not disengage the instant the opponent steps back a pace mid-fight.
	static final int PVP_LEASH_RANGE = 1200;
	// Hard cap on a single PvP engagement, so a phantom never stays locked on a vanished or unreachable opponent.
	static final long PVP_ENGAGE_MAX_MS = 60000;
	// Anti-thrash: once a stand-or-flee decision is made it holds at least this long before it may flip again.
	static final long PVP_DECISION_HOLD_MS = 3000;
	// One retreat step for a fleeing phantom. Kept short and re-issued each time the phantom finishes the previous
	// step (rather than one long lurch), so the client animates a continuous run away instead of a snap, and so the
	// direction re-aims at the attacker as it chases.
	static final int PVP_FLEE_STEP = 300;
	// A fleeing phantom still this close to its attacker at decision time is cornered: it turns and fights back.
	static final int PVP_CORNERED_RANGE = 200;
	// How long a recorded "a Player hit me" record stays valid. A hit inside this window means the attacker is still
	// actively engaging; once the last hit is older than this the record is stale and self-defense will not fire on it.
	static final long PVP_ATTACKER_MEMORY_MS = 8000;
	// How often an idle aggressor phantom scans for a flagged/PK target to react to. Coarser than the 1s tick so the
	// scan and the react roll stay cheap; a phantom that finds no target waits this long before scanning again.
	static final long PVP_REACT_SCAN_INTERVAL_MS = 4000;
	// A caster/healer phantom below this MP percent is treated as out of mana for the stand-or-flee sizing (flee sooner).
	static final int PVP_CASTER_LOW_MP_PERCENT = 20;
	// Phase 3 duels. A duel reuses the PvP engagement (pvpTargetOid holds the opponent, so every hunt and party tick
	// defers to it); PhantomData.duelPhase says which duel step the engagement is in.
	static final int DUEL_NONE = 0; // an ordinary PvP engagement, or none
	static final int DUEL_APPROACH = 1; // a challenging phantom is walking up to its opponent before asking
	static final int DUEL_ASKED = 2; // a challenging phantom is waiting for a real player's answer
	static final int DUEL_COUNTDOWN = 3; // accepted: waiting through the stock countdown for the duel to start
	static final int DUEL_FIGHTING = 4; // the stock duel is running
	// Outcome of a finished duel, for the phantom's closing line.
	static final int DUEL_OUTCOME_NONE = 0;
	static final int DUEL_OUTCOME_WON = 1;
	static final int DUEL_OUTCOME_LOST = 2;
	static final int DUEL_OUTCOME_SURRENDERED = 3;
	// A challenged phantom "thinks" for a random moment in this range before answering, so it reads like a person.
	static final int DUEL_ANSWER_DELAY_MIN_MS = 1500;
	static final int DUEL_ANSWER_DELAY_MAX_MS = 3500;
	// A challenging phantom asks from inside this range (stock RequestDuelStart requires 250 for a player).
	static final int DUEL_ASK_RANGE = 200;
	// A challenging phantom gives up walking to its opponent after this long.
	static final long DUEL_APPROACH_MAX_MS = 15000;
	static final long ARENA_REVIVE_MS = 10000; // FPC-268: an arena duelist killed outside a duel gets back up at its post after this
	static final int ARENA_POST_RADIUS = 100; // FPC-268: an idle arena duelist further than this from its post walks back
	// Stock start: the duel is scheduled 3s after acceptance, then counts down 5s. This covers it with slack.
	static final long DUEL_COUNTDOWN_MAX_MS = 12000;
	// Stock 1v1 duels last 120s; a safety cap a little past that in case the end is never observed.
	static final long DUEL_FIGHT_MAX_MS = 130000;
	// How often an idle, honorable phantom considers issuing a challenge (then PhantomPvpDuelChancePercent rolls).
	static final long DUEL_CONSIDER_INTERVAL_MS = 30000;
	// After issuing a challenge (accepted or not) a phantom waits this long before it may issue another.
	static final long DUEL_CHALLENGE_COOLDOWN_MS = 600000;
	// Per opponent: once challenged, no phantom challenges the same player (or phantom) again for this long.
	static final long DUEL_TARGET_COOLDOWN_MS = 300000;
	// How close a prospective opponent must be for an idle phantom to consider challenging it.
	static final int DUEL_NOTICE_RANGE = 600;
	// Phantom-versus-phantom duels only start while a real player is this close to watch.
	static final int DUEL_AUDIENCE_RANGE = 1500;
	static final String[] DUEL_CHALLENGE_LINES =
	{
		"Hey, duel?",
		"Fancy a quick duel?",
		"Want to spar?",
		"One duel, you and me?"
	};
	static final String[] DUEL_ACCEPT_LINES =
	{
		"You're on.",
		"Alright, let's go.",
		"Sure, show me what you've got.",
		"Ok, one round."
	};
	static final String[] DUEL_DECLINE_LINES =
	{
		"Not now, I'm busy.",
		"Maybe later.",
		"No thanks.",
		"Pass."
	};
	static final String[] DUEL_WIN_LINES =
	{
		"gg",
		"Good fight.",
		"gg, close one."
	};
	static final String[] DUEL_LOSE_LINES =
	{
		"gg, you got me.",
		"Nice one.",
		"gg wp"
	};
	static final String[] DUEL_SURRENDER_LINES =
	{
		"Ok ok, I yield.",
		"I give up, you win.",
		"Enough, you win."
	};
	static final int MAGE_CAST_RANGE = 650;
	static final int MAGE_RANGE_TOLERANCE = 150;
	static final int MAGE_CAST_MP_PERCENT = 20;
	static final int OOM_RETREAT_STEPS = 3; // an out of mana living caster backs off this many steps under attack, then fights back (FPC-710)
	// Idle roaming: the native AutoPlay never moves a phantom past its search radius, so once no monster is
	// in range it stands still forever. When an awake phantom has nothing to fight, the supervisor walks it
	// to a fresh spot inside its home area so the next AutoPlay scan finds new mobs - this is what keeps a
	// spread-out zone active instead of phantoms freezing wherever the local mobs ran out.
	static final int ROAM_RADIUS = 1200;
	static final int ROAM_MIN_DISTANCE = 400;
	static final int ROAM_ATTEMPTS = 10;
	private static final int IDLE_TARGET_CLEAR_TICKS = 3;
	// Post-kill breather: after a phantom kills its mob it stands a beat before pulling the next one, instead
	// of machine-gunning straight through the spawn. (Lost targets without a kill re-acquire immediately.)
	static final long POST_KILL_DELAY_MIN = 1200;
	static final long POST_KILL_DELAY_MAX = 3200;
	// Initial dispersal: when a population activates (a real player approaches), phantoms first fan out toward
	// the perimeter of their area for this long before hunting, so they spread instead of all piling onto the
	// nearest mobs the instant they spawn. DISPERSE_MIN_RADIUS_PCT is the closest-to-edge they aim for.
	static final long DISPERSE_DURATION = 4500;
	static final double DISPERSE_MIN_RADIUS_PCT = 0.55;
	// Caster looting: after a kill a mage walks to the corpse so it can reach the drop (it can't from cast range);
	// the walk ends on arrival or after the cap. The cap bounds the whole post-kill phase (sweep, walk, pickup): looting
	// ends as soon as nothing reachable is left, so the cap is only a safety stop for drops it can never get.
	static final int LOOT_WALK_RANGE = 180;
	static final long LOOT_WALK_MAX = 20000;
	static final int SOWING_SKILL_ID = 2097; // the skill every seed uses
	static final int SOW_MIN_HP_PERCENT = 60; // a hunter hurt worse than this fights without sowing
	static final int SOWN_REMEMBERED = 4; // monsters it keeps in mind to harvest
	static final long HARVEST_CAST_MS = 1500; // the Harvesting cast (half a second) and the walk to the corpse
	// Post-kill looting: the hunt loop collects drops itself (the native AutoPlay pickup only fires when a phantom
	// has no target, which the hunt loop almost never lets happen). Scan radius for reachable drops around the
	// phantom and around the last kill (a caster loots from cast range), and the distance within which it stops moving and
	// picks one up.
	static final int LOOT_SCAN_RANGE = 250;
	static final int LOOT_PICKUP_RANGE = 40;
	/** How far a field hunter goes for a dropped Zariche/Akamanah. */
	static final int CURSED_SEEK_RANGE = 1500;
	static final int FIELD_SWEEP_SKILL_ID = 42;
	// How far a phantom looks for its own spoiled corpse to sweep, and how close one must be while a monster is on it (FPC-295).
	static final int FIELD_SWEEP_RANGE = 600;
	static final int FIELD_SWEEP_THREAT_RANGE = 150;

	// Body slots a phantom is geared in. R_HAND = sword; the rest are LIGHT/HEAVY armor pieces.
	static final BodyPart[] GEAR_SLOTS =
	{
		BodyPart.R_HAND,
		BodyPart.CHEST,
		BodyPart.LEGS,
		BodyPart.GLOVES,
		BodyPart.FEET,
		BodyPart.HEAD
	};
	// The cheapest few tradeable items per grade for each slot, resolved once from the datapack, so each
	// phantom can roll a varied but level-appropriate look (data-driven - no hard-coded item ids). Two
	// loadouts: fighters (sword + light/heavy armor) and mages (magic weapon + robe).
	static final Map<BodyPart, EnumMap<CrystalType, List<ItemTemplate>>> FIGHTER_GEAR = new EnumMap<>(BodyPart.class);
	static final Map<BodyPart, EnumMap<CrystalType, List<ItemTemplate>>> MAGE_GEAR = new EnumMap<>(BodyPart.class);
	// DISABLED (kept for reference). Caster armor item ids that have NO Orc-Mystic model in the client and so
	// render invisibly on an Orc (Warcryer) - chest/legs vanish. There is no server-side attribute to detect this
	// (identical items render differently), so it was a tested deny-list: an Orc caster was geared from everything
	// EXCEPT these (445 Paradia Tunic chest, 474 Stockings of Mana legs). Turned OFF for now so orc casters draw
	// ordinary robe and we can re-check whether the invisible-torso bug still reproduces on the live client. If it
	// does, re-enable this and pass it as the `skip` set in gear()/gearParty() again.
	// private static final Set<Integer> ORC_CASTER_ARMOR_SKIP = Set.of(445, 474);
	static volatile boolean _gearBuilt = false;
	static volatile int _gearVersion = -1;

	/**
	 * A buddy is a support-class phantom that idles in a town (no auto-hunt) until a real player whispers it,
	 * parties it, and uses it as a personal buffer/healer. Each role fixes the exact support class to spawn.
	 * All three cast (mage gear loadout) and heal only with their class's own heals: the Elder and the Prophet (Cleric
	 * heals) heal, the Warcryer keeps the party alive with Chant of Life and Chant of Vampire (FPC-408).
	 */
	enum BuddyRole
	{
		NONE(0),
		ELDER(30), // Elven Elder - mage buffs, heals, recharge
		PROPHET(17), // Prophet - fighter buffs, Cleric heals
		WARCRYER(52); // Warcryer - Orc buffs and chants, no heal
		// No Bounty Hunter here: it is a physical spoiler run by PhantomPartyManager (PartyRole.BOUNTY_HUNTER). As a
		// buddy it got the caster loadout, and a befriended class 55 came back as a support buddy (FPC-206).

		final int classId;

		BuddyRole(int classId)
		{
			this.classId = classId;
		}

		boolean isBuddy()
		{
			return this != NONE;
		}

		static BuddyRole fromString(String value)
		{
			if ((value == null) || value.isEmpty())
			{
				return NONE;
			}
			switch (value.trim().toUpperCase())
			{
				case "BUDDY_ELDER":
				case "ELDER":
				{
					return ELDER;
				}
				case "BUDDY_PROPHET":
				case "PROPHET":
				{
					return PROPHET;
				}
				case "BUDDY_WARCRYER":
				case "WARCRYER":
				{
					return WARCRYER;
				}
				default:
				{
					return NONE;
				}
			}
		}
	}

	/**
	 * A recruited combat party member. Unlike a {@link BuddyRole} buddy (which idles in a town until partied),
	 * a party member is spawned on demand off-screen when a real player shouts an LFM/LFP, walks to the player,
	 * and is then invited into the party. {@link PhantomPartyManager} owns its behaviour from spawn.
	 * <ul>
	 * <li>{@code mage} - caster gear loadout (magic weapon + robe + spiritshots).</li>
	 * <li>{@code supportAs} - non-NONE roles reuse the proven {@link #outfitBuddy} support outfit (no auto-hunt;
	 * the manager casts heals/buffs by hand). Combat roles use {@link #outfitCombat} (a fixed class + auto-skills).</li>
	 * </ul>
	 * Combat class ids are standard Interlude occupations resolved per level tier; if a template is missing the
	 * spawner falls back to a plain fighter/mage, so a bad id degrades instead of crashing.
	 */
	public enum PartyRole
	{
		// The armor field is the class's practical armor family (from its datapack armor-mastery skill, cross-checked
		// against community Interlude builds): Heavy for tanks/warriors/singer/dancer, Light for archers/daggers,
		// MAGIC (=robe) for casters. It drives gearParty's armor pick so an archer no longer rolls heavy plate, etc.
		TANK(false, BuddyRole.NONE, ArmorType.HEAVY),
		WARRIOR(false, BuddyRole.NONE, ArmorType.HEAVY),
		ARCHER(false, BuddyRole.NONE, ArmorType.LIGHT),
		DAGGER(false, BuddyRole.NONE, ArmorType.LIGHT),
		MONK(false, BuddyRole.NONE, ArmorType.LIGHT), // Orc Monk / Tyrant / Grand Khavatari: unarmed (fist) light-armor melee bruiser
		SINGER(false, BuddyRole.NONE, ArmorType.HEAVY), // Swordsinger: melee that keeps the party's songs running (2-min recast loop)
		DANCER(false, BuddyRole.NONE, ArmorType.HEAVY), // Bladedancer: dual-wield melee that keeps the dances running (Heavy + dual swords is the retail standard)
		NUKER(true, BuddyRole.NONE, ArmorType.MAGIC),
		HEALER(true, BuddyRole.ELDER, ArmorType.MAGIC), // Elven Elder kit (heals + recharge + Resurrection, learned naturally from its class tree)
		BUFFER(true, BuddyRole.PROPHET, ArmorType.MAGIC), // Prophet fighter-buff kit
        BOUNTY_HUNTER(false, BuddyRole.NONE, ArmorType.HEAVY); // Bounty Hunter: spoils stuff, shares loot

        final boolean mage;
		final BuddyRole supportAs;
		final ArmorType armor;

		PartyRole(boolean mage, BuddyRole supportAs, ArmorType armor)
		{
			this.mage = mage;
			this.supportAs = supportAs;
			this.armor = armor;
		}

		/** @return {@code true} for HEALER/BUFFER: outfit via the support path, behaviour driven by hand. */
		public boolean isSupport()
		{
			return supportAs.isBuddy();
		}

		/**
		 * Resolves the loose tokens a player shouts ("healer", "dd", "box", "tank", "ee") to a role.
		 * @return the matched role, or {@code null} if the word names no role
		 */
		public static PartyRole fromToken(String token)
		{
			switch (token)
			{
				case "tank":
				case "tanker":
				case "knight":
				case "pally":
				case "paladin":
				{
					return TANK;
				}
				case "dd":
				case "dps":
				case "damage":
				case "dealer":
				{
					return randomDps(); // "dd" = any damage dealer, so a party comes out varied
				}
				case "fighter":
				case "warrior":
				case "melee":
				case "glad":
				case "gladiator":
				case "wl":
				case "warlord":
				{
					return WARRIOR;
				}
				case "archer":
				case "bow":
				case "hawkeye":
				case "ranger":
				{
					return ARCHER;
				}
				case "dagger":
				case "rogue":
				case "th":
				case "assassin":
				{
					return DAGGER;
				}
				case "nuker":
				case "mage":
				case "nuke":
				case "sorc":
				case "sorcerer":
				case "wizard":
				case "ss":
				{
					return NUKER;
				}
				case "healer":
				case "heal":
				case "ee":
				case "elder":
				case "bishop":
				case "se":
				case "shillien":
				case "cleric":
				{
					return HEALER;
				}
				case "buffer":
				case "buff":
				case "pp":
				case "prophet":
				case "wc":
				case "warcryer":
				{
					return BUFFER;
				}
				case "sws":
				case "singer":
				case "swordsinger":
				{
					return SINGER;
				}
				case "bd":
				case "dancer":
				case "bladedancer":
				{
					return DANCER;
				}
				case "monk":
				case "tyrant":
				case "fist":
				case "gk":
				case "khavatari":
				{
					return MONK;
				}
				case "spoiler":
				case "spoil":
				case "scavenger":
				case "scav":
				case "bh":
				case "bounty hunter":
				{
					return BOUNTY_HUNTER;
				}
				default:
				{
					return null;
				}
			}
		}

		/** A random damage-dealer role, so a bare "dd"/"dps" request yields a varied party. */
		private static PartyRole randomDps()
		{
			return DPS_ROLES[Rnd.get(DPS_ROLES.length)];
		}

		// A generic "dd"/"dps" rolls only PHYSICAL damage dealers. NUKER is deliberately excluded: a caster brings its
		// own positioning/MP needs and is not what most players expect from a plain "dd", so it comes only from an
		// explicit "nuker"/"mage" request (PartyRole.fromToken), never from the generic roll.
		static final PartyRole[] DPS_ROLES =
		{
			WARRIOR,
			ARCHER,
			DAGGER,
			MONK
		};
	}

	/** See {@link PhantomCharacterFactory#randomDpsForRace}. */
	public static PartyRole randomDpsForRace(Race race)
	{
		return PhantomCharacterFactory.randomDpsForRace(race);
	}

	/**
	 * The playable races a generic damage-dealer can be rolled from, so a bulk "N dd" call spreads across races.
	 * Dwarves are deliberately EXCLUDED: their only damage archetype is a blunt/heavy melee that most players do not
	 * want filling a generic DD slot - they are wanted as a spoiler, not a nuker/archer stand-in. A dwarf is still
	 * recruited when asked for explicitly ("dwarf dd", or the "spoiler" token -> the Bounty Hunter line).
	 */
	static final Race[] DPS_RACES =
	{
		Race.HUMAN,
		Race.ELF,
		Race.DARK_ELF,
		Race.ORC
	};

	/** See {@link PhantomCharacterFactory#rollDpsRecruit}. */
	public static Recruit rollDpsRecruit(Race race)
	{
		return PhantomCharacterFactory.rollDpsRecruit(race);
	}

	/**
	 * A requested recruit: the behaviour role, an optional exact class id (0 = the role's default class), and an
	 * optional requested race ({@code null} = the role's default race). Race only applies to a generic-role recruit
	 * (classId 0); a specifically named class carries its own race.
	 */
	public static class Recruit
	{
		public final PartyRole role;
		public final int classId;
		public final Race race;

		public Recruit(PartyRole role, int classId)
		{
			this(role, classId, null);
		}

		public Recruit(PartyRole role, int classId, Race race)
		{
			this.role = role;
			this.classId = classId;
			this.race = race;
		}
	}

	/** See {@link PhantomCharacterFactory#isSelectableClass}. */
	public static boolean isSelectableClass(PlayerClass playerClass)
	{
		return PhantomCharacterFactory.isSelectableClass(playerClass);
	}

	/** Maps a specific class to the behaviour role used for its gear/weapon/support handling. */
	public static PartyRole roleForClass(PlayerClass playerClass)
	{
		final String name = playerClass.getMirror().name().toLowerCase(); // a custom class plays the role of the stock class it mirrors
		if (nameHas(name, "paladin", "dark_avenger", "darkavenger", "temple_knight", "templeknight", "shillien_knight", "shillienknight", "hell_knight", "hellknight", "phoenix_knight", "phoenixknight", "evas_templar", "eva_templar", "shillien_templar", "knight"))
		{
			return PartyRole.TANK;
		}
		if (nameHas(name, "cleric", "bishop", "oracle", "elder", "cardinal", "saint"))
		{
			return PartyRole.HEALER;
		}
		if (nameHas(name, "prophet", "warcryer", "doomcryer", "overlord", "dominator", "shaman", "hierophant"))
		{
			return PartyRole.BUFFER;
		}
		// Mage check goes BEFORE the singer/dancer name match: mystic classes carry "singer"/"muse"/"dancer" in
		// their names (Spellsinger, Mystic Muse) but are nukers, not party bards - only the FIGHTER bards below are.
		if (playerClass.isMage())
		{
			return PartyRole.NUKER;
		}
		if (nameHas(name, "singer", "muse")) // Sword Singer / Sword Muse (fighter bards)
		{
			return PartyRole.SINGER;
		}
		if (nameHas(name, "dancer")) // Bladedancer / Spectral Dancer (fighter bards)
		{
			return PartyRole.DANCER;
		}
		if (nameHas(name, "monk", "tyrant", "khavatari")) // Orc fist-fighters: light armor + fist weapon
		{
			return PartyRole.MONK;
		}
		// Dwarves: blunt/heavy melee, spoil targets, collect with sweep. A base Dwarven Fighter learns Spoil and Sweeper at 10,
		// so it spoils before its first class too.
		if (nameHas(name, "dwarven_fighter", "scavenger", "bounty", "seeker"))
		{
			return PartyRole.BOUNTY_HUNTER;
		}
		if (nameHas(name, "artisan", "warsmith", "maestro")) // Dwarves: blunt/heavy melee, assist with golems
		{
			return PartyRole.WARRIOR;
		}
		if (nameHas(name, "ranger", "hawkeye", "sentinel", "sagittarius", "scout", "archer"))
		{
			return PartyRole.ARCHER;
		}
		if (nameHas(name, "hunter", "walker", "adventurer", "rider", "assassin", "rogue"))
		{
			return PartyRole.DAGGER;
		}
		return PartyRole.WARRIOR;
	}

	static boolean nameHas(String name, String... keys)
	{
		for (String key : keys)
		{
			if (name.contains(key))
			{
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Level- and race-aware recruit class resolution.
	//
	// Every recruited phantom's occupation is resolved from four inputs, in priority order: an explicitly named class,
	// the requested race, the behaviour role, and - always - the requested level. The level fixes the occupation TIER
	// (base < 20, 1st 20-39, 2nd 40-75, 3rd 76+); a named class or a race+role anchor is then walked along the class
	// tree (up via getParent, down via getNextClasses) to the class that sits at that tier. So "buffer lvl 80" and
	// "prophet lvl 80" both land a Hierophant (never a level-80 Prophet), "elf archer" a Silver Ranger line rather
	// than a Human Rogue, and a low-level request demotes to the honest early class instead of an over-ranked one.
	// The valid race x archetype matrix is derived from the game's own class table (below), so it can't drift from it.
	// ---------------------------------------------------------------------------------------------------------------

	/** 2nd-class (depth-2) representative(s) of each archetype, per race, summoners included - the anchor a generic role walks from. */
	static final Map<Race, Map<PartyRole, List<PlayerClass>>> RACE_ROLE_ANCHORS = buildRaceRoleAnchors();

	/** See {@link PhantomCharacterFactory#buildRaceRoleAnchors}. */
	static Map<Race, Map<PartyRole, List<PlayerClass>>> buildRaceRoleAnchors()
	{
		return PhantomCharacterFactory.buildRaceRoleAnchors();
	}

	/** See {@link PhantomCharacterFactory#resolveClassForLevel}. */
	public static PlayerClass resolveClassForLevel(PlayerClass anchor, int level, PartyRole roleBias)
	{
		return PhantomCharacterFactory.resolveClassForLevel(anchor, level, roleBias);
	}

	/** See {@link PhantomCharacterFactory#comboExists}. */
	public static boolean comboExists(Race race, PartyRole role)
	{
		return PhantomCharacterFactory.comboExists(race, role);
	}

	/** See {@link PhantomCharacterFactory#isRequestableByName}. */
	public static boolean isRequestableByName(PlayerClass pc)
	{
		return PhantomCharacterFactory.isRequestableByName(pc);
	}

	/** See {@link PhantomCharacterFactory#resolveRecruitClassId}. */
	public static int resolveRecruitClassId(PartyRole role, Race requestedRace, int level, int overrideClassId)
	{
		return PhantomCharacterFactory.resolveRecruitClassId(role, requestedRace, level, overrideClassId);
	}

	/**
	 * A fixed "regular" identity for a population: a recurring, recognizable face rather than a fresh random
	 * one each spawn. Name + appearance are stable, so the LLM brain (which hashes the name into a persistent
	 * voice) gives the same personality every time and the player recognizes the character across sessions.
	 * {@code classId <= 0} means "roll a class as usual" (only name/appearance are pinned).
	 */
	static class Regular
	{
		String name;
		boolean female;
		byte face;
		byte hairColor;
		byte hairStyle;
		int classId; // 0 = use the population's normal class roll; buddies always keep their role class
	}

	/** A deployment group: where/how many phantoms spawn, their level range, and whether to respawn. */
	static class Population
	{
		String name = "unnamed";
		Location center;
		int radius = 800;
		int count;
		int minLevel = 1;
		int maxLevel = 1;
		boolean respawn = true;
		BuddyRole role = BuddyRole.NONE; // NONE = ordinary field hunter; otherwise an idle support buddy
		final List<Location> polygon = new ArrayList<>(); // optional area; spawn inside it instead of a circle
		final List<Regular> regulars = new ArrayList<>(); // fixed identities that recur in this area (authored + auto)
		int regularCount; // how many stable regulars to auto-generate for this area (0 = none / authored only)
		int regularChance = REGULAR_CHANCE_DEFAULT; // % chance a spawn uses a regular (only if regulars exist)
		String botClan = ""; // "" = none, "random" = a random bot clan, else a bot clan key (BotClans.xml)
		int botClanChance = 100; // % chance a spawned field hunter here wears botClan (only when botClan is set)
		boolean active; // phantoms currently spawned (a real player is in range)
		long emptySince; // when the last observer left this area (0 while a player is near)
	}

	// Phantom encounters (engine only; a module decides when and what, see ModuleEncounters).
	static final int ENC_APPROACH = 1;
	static final int ENC_WARN = 2;
	static final int ENC_FIGHT = 3;
	static final int ENC_CLOSE_RANGE = 180; // a Wimp stops and speaks this close
	static final int ENC_STRIKE_RANGE = 350; // a Normie waits this close for its moment
	static final int ENC_LEASH = 2500; // victim farther than this (recall, escape): the encounter is over
	static final long ENC_CORPSE_MS = 15000;
	static final long ENC_LEAVE_MS = 6000;
	// Enchant for the actor being built right now. Set only around spawnEncounterActor.
	static final ThreadLocal<Integer> ENCOUNTER_ENCHANT = new ThreadLocal<>();
	// Fixed name for the actor being built right now (the lone PKer); null = a normal random name.
	static final ThreadLocal<String> ENCOUNTER_NAME = new ThreadLocal<>();

	static class PhantomData
	{
		final Player player;
		// Where it roams around and revives. Fixed for field phantoms; a traveling Living Population bot moves it to each
		// new hunting spot (see setLivingIdle).
		volatile Location home;
		final Population population; // null for ad-hoc (admin) spawns
		volatile boolean mage; // pure caster: needs the mage combat tick to position/kite it (a Living Population bot's live class switch changes it)
		final BuddyRole role; // NONE for hunters; otherwise this is an idle support buddy (see PhantomBuddyManager)
		long deadSince; // 0 while alive
		volatile boolean dormant; // auto-hunt paused because no real player is near (read by the living sim's watchdog)
		boolean resting; // sitting to regenerate HP/MP
		long restWalkUntil; // a living bot walking to its spot's rest point to sit: when it gives up and sits where it stands (0 when not walking)
		long restAwaySince; // FPC-791: since when it has wanted to sit but an aggressive monster was near (0 when not waiting)
		long restAwayNoteAt; // FPC-791: when its last "no safe place to sit" line was logged
		int idleTargetTicks; // stuck with a target but no movement/attack/cast
		boolean dispersing; // initial fan-out before hunting begins
		long disperseUntil; // when dispersal ends and the auto-hunt starts
		long huntPauseUntil; // post-kill breather: minimum pause (also the loot-collect window) until this time (0 = hunting)
		long lootCapAt; // hard cap on the post-kill loot phase, so a phantom never chases unreachable loot forever
		volatile int partyRecoverOid; // autopilot leader: the party member it waits on to recover HP/MP (0 = none)
		volatile long partyRecoverSince; // when that wait began
		int claimedOid; // object id of the monster this phantom currently owns (0 = none)
		int lastMobX; // last known position of the engaged mob, so a caster can walk to the loot after a kill
		int lastMobY;
		volatile boolean buddyEngaged; // buddy is partied/claimed by a player: skip the proximity despawn (grace)
		volatile boolean recruited; // recruited combat party member: PhantomPartyManager owns it; skip ALL hunter logic
		long nextChestAt; // a living bot: earliest time it looks for a treasure box again
		long chestUntil; // a living bot walking to a box and opening it: until when the hunt leaves it alone
		int chestOid; // the box it is walking to open (0 for none)
		final java.util.Set<Integer> chestsTried = new java.util.HashSet<>(); // the boxes it started opening (one attempt per box), emptied when long
		volatile boolean autopilot; // a real player's own character on autopilot: hunts like a field phantom, never revived, never starts PvP
		int friendOwnerId; // objectId of the real player this regular was login-spawned to accompany (0 = not a friend spawn)
		volatile long livingBotId; // id of the Living Population cold row this phantom materializes (0 = not a living-population bot)
		int beastOid; // the Beast Farm beast it is feeding (tendBeastFeed), and how many spices it gave that one
		int beastFeeds;
		int beastX; // where the beast it fed stood, so a grown one that turns on it is told from another
		int beastY;
		long beastFedAt; // when it last fed one: a grown beast that turns on it a moment later is the one it raised
		// Monster train (FlagTrainRules): monsters it did not pull came for this living bot. It runs until trainFleeUntil; trainEscape asks the
		// module to read a Scroll of Escape once nothing is hitting it (until trainEscapeUntil); livingNote is the line for its decision log.
		volatile long trainFleeUntil; // non-zero while it runs from a train: the mage and supervise ticks leave it alone
		long trainFightNoteAt; // the fight line is logged once a minute, not every tick of a long fight
		final AtomicBoolean trainEscape = new AtomicBoolean();
		volatile long trainEscapeUntil;
		final AtomicReference<String> livingNote = new AtomicReference<>();
		volatile boolean livingBlessed; // its row buys blessed spiritshots: hot stocks, fires and reads back blessed ones (livingUseShot)
		// Living Population travel or town visit (walking, casting a Scroll of Escape, shopping, AFK): the module drives the
		// character through the living* methods, so every hunter tick (supervise, assignTargets, mageCombat) stands aside.
		volatile boolean livingIdle;
		// The module revives this dead Living Population bot in a town like a player (the ad-hoc revive in place stands aside).
		volatile boolean livingDeathClaimed;
		// Hot raid parties (HotRaids): this living bot leads a live raid party. Phase 1 holds at the staging point (no hunt, no roam, rests),
		// phase 2 fights the boss; the hunter ticks leave the rest of the hunt alone while either is set (PhantomHunterDriver.raidLead).
		volatile int livingRaidBossOid;
		volatile int livingRaidPhase;
		volatile Location livingRaidPullTo; // FPC-803: the quiet spot a raid leader drags the boss to (PHASE_PULL)
		long livingRaidTauntAt; // FPC-826: the raid leader's last taunt (tank class)
		volatile long livingRaidSince;
		PhantomPlaystyleEngine.PlayState play; // hunter-owned playstyle runtime (null until this fighter is parked; see parkHunterPlaystyle)
		PhantomPlaystyleEngine.PlayState sweepPlay; // cast state for Sweeper when the controller does not own the playstyle (it spoils through AutoUse)
		boolean playstyleParked; // this fighter's offensive AutoUse was handed to the playstyle engine (restored on teardown/adopt)
		long nextRetargetAt; // earliest time this hunter may switch target to a fresh attacker again (retaliation hysteresis)
		long nextKiteAt; // earliest time a hunter mage may step back from its target again
		long kiteUntil; // while moving back, it casts nothing (a cast would stop the move)
		// Hot hunting 2.0 (HotHunting = V2): when its last pick found only fights it may start once rested, whether it forced its potion on in a
		// fight going badly, and when it last logged a refused pick (the log keeps one a minute).
		volatile long v2RestWantedAt;
		boolean v2Drinking;
		long v2RefuseNoteAt;
		// Phase 2: when it last had a fight (its held spot searches after HotSearchSeconds without one), and the spot it is tallying: fights it
		// ran from and scans that found only fights it would lose, in a row, toward leaving the spot.
		volatile long v2LastFightAt;
		// FPC-714: the HP and MP shares the easiest fight a rest opens needs (a resting V2 hunter stands at no less), and whether its run checks
		// its route for other monsters.
		volatile double v2NeedHp;
		volatile double v2NeedMp;
		boolean v2Run;
		long v2PotionsCarried = -1;
		final long[] v2PotionCounts = new long[3]; // each of LIVING_POTION_IDS at the last second, and the last one drunk and when (FPC-716)
		int v2PotionDrunkId;
		long v2PotionDrunkAt;
		volatile long v2PricedAt; // FPC-716: when V2 last decided its heals (the Classic self heal stays off only within a second or so of it)
		long hotExpSeen; // its experience at its last kill, for the hot hunting log's exp per kill (both hunts)
		long hotAdenaSeen = -1; // FPC-740: its adena at its last kill, for the adena it earned live (-1 = not read yet)
		boolean v2Dry; // FPC-766: a V2 caster that fell under its cast line stays out of fights until it has rested back to DRY_UNTIL_MP_PERCENT
		long v2RunAt; // FPC-765: when its last V2 run from a losing fight began (wall clock), and from which monster
		int v2RunTarget;
		int v2FinishTarget; // FPC-739: the monster it last finished whatever the odds, and since when (wall clock)
		long v2FinishSince;
		Location v2Spot;
		int v2SpotRuns;
		// FPC-720: the solo V2 fight it measures against its raw book: the monster, its type (0 with other monsters in it), the HP the raw book
		// expected it to cost, the HP it lost so far, its HP at the last second, and when it began.
		int v2LearnOid;
		int v2LearnNpc;
		double v2LearnBooked;
		double v2LearnReal;
		double v2LearnLastHp;
		long v2LearnAt;
		// FPC-721: its HP each of the last seconds (a ring), for the drain V2 prices its fights with.
		final double[] v2HpWindow = new double[10];
		int v2HpIndex;
		int v2HpFilled;
		long v2HpAt;
		int v2RefusedScans;
		long v2RefusedScanAt;
		int v2EmptySearches; // FPC-730: searches in a row at its spot that found nothing to fight at all
		int oomRetreatSteps; // steps an out of mana living caster has backed off under attack; after OOM_RETREAT_STEPS it fights back (FPC-710)
		int kiteOid; // the monster the steps below were taken against
		int kiteSteps; // steps back taken from that monster
		long nextDbgAt; // throttle for the per-tick hunter debug trace (only used while PhantomPartyManager.DEBUG is on)
		int rearTargetId; // the target a dagger is stepping behind (positionHunterRear); a new target resets rearTries
		int rearTries; // blocked steps behind rearTargetId so far (gives up at HUNTER_REAR_MAX_TRIES)
		long rearMoveAt; // when the last step behind was issued
		volatile boolean classRecovering; // safe class sustain owns the scanner until its cast/effect ends
		volatile boolean livingNoPet; // a Living Population summoner whose cold verdict says its servitor does not pay at its spot
		volatile ManorPlanner.Plan livingSow; // a Living Population bot's cold verdict on the castle manor: the seed it sows on its target (null: no manor work)
		final java.util.LinkedHashSet<Integer> sown = new java.util.LinkedHashSet<>(); // the last few monsters it sowed on (whether or not it took), harvested once dead
		long harvestUntil; // while its Harvester cast is under way
		volatile Set<Integer> livingSkippedSetups = Set.of(); // a Living Population bot's cold verdict: debuff and control skills that do not pay at its spot
		volatile int livingPack = 1; // a Living Population bot's cold verdict on AoE farming: the monsters its pull gathers for a fight at its spot, 1 = it fights what comes
		int packFocus; // the monster the pack was last gathered for (once per target)
		// PvP personality, rolled once at construction (see PhantomPvpManager). 0-100 each.
		final boolean aggressor; // an aggressor may initiate PvP (react to a flag/PK, gank); a non-aggressor only ever defends
		final int bravery; // higher = tolerates being more outmatched before it flees (shifts the flee HP threshold)
		final int honor; // higher = more willing to accept a duel; only an honorable phantom issues one (Phase 3)
		// PvP engagement state (Phase 1: self-defense). Written by the pvpCombat tick and read by the separate
		// hunt/deconflict ticks (assignTargets, mageCombat, supervise) to defer to PvP, so these are volatile: the
		// tasks run on different pool threads and a stale read of pvpTargetOid would let the hunt yank the phantom
		// off its PvP target.
		volatile int warClanId; // clan war fight: this phantom's clan (0 = not a war fight)
		volatile int warEnemyClanId; // clan war fight: the enemy's clan
		volatile int pvpTargetOid; // objectId of the Player this phantom is currently fighting in PvP (0 = not engaged)
		volatile boolean freshEngagement; // set when a PvP engagement is claimed; the first playstyle tick clears the PvE pacing so the opener fires at once
		volatile long pvpUntil; // hard cap on the current PvP engagement, so a phantom never stays locked on a vanished target
		volatile boolean pvpFleeing; // currently retreating from the PvP opponent rather than trading blows
		volatile long nextPvpDecisionAt; // anti-thrash: earliest time the stand-or-flee decision may flip again
		// Most recent Player (real player or another phantom) that dealt damage to this phantom, recorded by the
		// ON_CREATURE_DAMAGE_RECEIVED listener (attachPvpDamageListener). This is how self-defense detects its
		// attacker: a Player's stock attack-by list is never populated (that is Attackable/NPC-only), so the old
		// getAttackByList() check could never fire. Written by the async damage event, read by the pvpCombat tick.
		// (Phase 1 self-defense records the last attacker in the manager-level _recentPvpVictims map, keyed by this
		// phantom's objectId, not on PhantomData - the same map that carries watched owners, so defense reads uniformly.)
		// Phase 2 (react to flagged/PK): earliest time this aggressor phantom next CONSIDERS initiating on a flagged
		// target. Set after each consideration so reacting is occasional, not a per-tick scan. Non-aggressors never set it.
		volatile long nextInitiateAt;
		volatile long nextGankAt; // Phase 4: earliest time this aggressor field phantom next considers ganking a white target
		volatile long nextRevengeAt; // living bot: earliest next scan for a killer it holds a grudge against
		volatile long lastHelpCallAt; // living bot: when it last shouted for help (0 = never)
		// Phase 3 duel state (see DUEL_* constants). Armed from the duel answer task and driven by the pvpCombat tick.
		volatile int duelPhase; // DUEL_NONE unless the current engagement is a formal duel
		volatile long duelAnsweredAt; // challenger side: when its pending request was first seen answered or expired
		volatile int duelOutcome; // DUEL_OUTCOME_*, for the closing line once the duel ends
		volatile long nextDuelConsiderAt; // earliest time this idle phantom next considers issuing a challenge
		// Olympiad roster noble (PhantomOlympiadManager): no hunt, PvP, rest, roam or respawn; serviceOlympian drives it.
		boolean olympian;
		boolean olyInMatch; // seen in Olympiad mode (moved to a stadium); the fight kit is on until the match ends
		long olyNextWanderAt; // next short stroll while idle near the Olympiad Manager
		long lastKiteAt; // when this archer last stepped back from a melee PvP opponent (0 = never)
		long olyTeleportSeenAt; // when a pending (decayed) teleport was first seen; finished on a later tick (FPC-124)
		// Party companion (addCompanion): a real player's own character, loaded from its row and driven by the party AI.
		// Its row belongs to that player, so despawn saves it and never deletes it, and it is never promoted or re-geared.
		boolean companion;
		Runnable onCompanionLeave; // run once after the companion is saved and removed from the world (may be null)
		int companionOwnerId; // objectId of the player who summoned this companion
		// Spot defense (see PhantomSpotRules): how annoyed this hunter is at each real player, and where it stands in the warning ladder.
		PhantomSpotRules.Temper spotTemper; // rolled on first use
		final Map<Integer, Double> spotScores = new HashMap<>();
		long spotScoreAt; // when the scores were last brought up to date
		long spotNextAt; // earliest next spot check
		long spotWarnNextAt; // earliest next complaint
		long spotAttackAt; // when the hunter follows through (0 = no ultimatum given)
		long spotCooldownUntil;
		int spotStealOid; // the mob whose theft was last counted, so one mob is one theft
		Monster spotEngagedMonster; // native hunter damage observed before a real player's damage
		AggroInfo spotEngagedDamage; // identity changes when the native aggro entry is cleared on respawn
		long spotEngagedAt;
		int spotWarnedOid; // offender who received the pending ultimatum
		final Set<Integer> spotCrowding = new HashSet<>(); // previous observed crowd, guarded with spotScores by data
		// Encounter actor (see ModuleEncounters): exists only to fight one player once, then leaves.
		volatile boolean encounterActor;
		volatile boolean arenaDuelist; // stands where it was put, takes duels from anyone and challenges on a module's say-so (ModuleDuels)
		volatile boolean teamFighter; // fights the other team of a module's team event until a module says stop (ModuleTeams)
		volatile boolean teamHold; // buffs but does not fight or move until released
		volatile boolean eventHeld; // a living bot drafted into a module's PvP event (ModuleTeams.draft): only the PvP tick drives it, from the draft until its release
		volatile Location teamRally; // where it heads when no enemy is in sight
		long teamRetargetAt; // when it may pick a different enemy
		volatile int warBattleId; // the war battle ({@link WarBattles}) it fights in; 0 = none. The PvP tick runs the war fighter loop while it is set (PhantomWarFighter)
		long warReactionMs; // how long it waits before acting on a new target of its order (0 = at once)
		int warSeenTargetOid; // the order's target as of the last tick
		int warActiveTargetOid; // the target it acts on (the order's, once the reaction delay has passed)
		int warLoggedFocus; // the focus it last logged "Took the call" for
		long warActAt; // when it may act on warSeenTargetOid
		long warHitAt; // when something last hit it in the battle (wall clock)
		int warKillerOid; // who last killed it in the battle
		boolean warWasDead; // died in the battle and not yet rezzed: onDeath was told
		WarBattleRules.Stance warStance; // its stance as of the last tick, to log a change once
		AbstractEventListener warHitListener; // damage taken in the battle
		AbstractEventListener warDeathListener; // who killed it in the battle
		int encounterEscapeChance; // percent chance to read a Blessed Scroll of Escape at low HP (0 = carries none)
		boolean encounterCpPotions; // carries and drinks CP potions (the strong encounters); the others use only HP and MP potions
		long encounterPrepUntil; // until then it may cast its self-buffs and summon its servitor before the fight
		boolean encounterPreparing; // approach time starts only after the initial preparation finishes
		final Set<Integer> encounterPrepDone = new HashSet<>(); // skills already tried in the preparation (a refused cast is not retried)
		int encounterPetBuffedOid; // object id of the servitor that already got the spawn kit (a re-summoned one gets it again; also used by summoner hunters)
		long encounterPetSkillAt;
		boolean encounterEscapeOnRout; // a lost fight (3/4 of the group down, outnumbered) is a reason to read it too
		boolean encounterEscapeRolled;
		volatile int encounterVictimOid; // the real player this actor came for
		volatile int encounterPhase; // ENC_APPROACH / ENC_WARN / ENC_FIGHT
		volatile long encounterDeadline; // when this phase gives up (approach timeout, then fight cap)
		PhantomEncounterRules.EncounterGroup encounterGroup; // shared by every actor of one encounter
		volatile long encounterEndAt; // > 0 once over: when to despawn
		long encounterLastMoveAt; // last time the victim was seen moving (Normie waits for them to stand still)
		int encounterLastX; // victim position at that sample
		int encounterLastY;

		PhantomData(Player player, Location home, Population population, boolean mage, BuddyRole role)
		{
			this.player = player;
			this.home = home;
			this.population = population;
			this.mage = mage;
			this.role = role;
			this.aggressor = PhantomPvpManager.rollAggressor();
			this.bravery = PhantomPvpManager.rollBravery();
			this.honor = PhantomPvpManager.rollHonor();
		}
	}

	final ConcurrentHashMap<Integer, PhantomData> _phantoms = new ConcurrentHashMap<>();
	// Phase 3 (duels): objectId of an opponent -> time until which no phantom challenges it again.
	final ConcurrentHashMap<Integer, Long> _duelTargetCooldownUntil = new ConcurrentHashMap<>();
	// Whether the PvP master switch was on at the last pvpCombat tick, so turning it off releases engagements once.
	boolean _pvpWasEnabled = true;
	// FPC-115: phantoms whose accepted duel was still counting down when PvP was switched off -> when to stop watching.
	// Each is canceled as soon as its duel starts. Only touched by the pvpCombat tick.
	final Map<Integer, Long> _duelsToCancel = new ConcurrentHashMap<>();
	// Phase 2 (react to flagged/PK): objectId of a target -> time until which no aggressor may newly INITIATE on it,
	// so several phantoms do not dogpile the same flagged player. Stamped when a phantom starts a reaction; entries
	// are short-lived (PhantomPvpEngageCooldownSeconds) and pruned lazily on read.
	final ConcurrentHashMap<Integer, Long> _pvpVictimCooldownUntil = new ConcurrentHashMap<>();
	// Phase 4: target objectId -> until when no phantom gank it again (so one player is never hounded by a string of gankers).
	final ConcurrentHashMap<Integer, Long> _gankTargetCooldownUntil = new ConcurrentHashMap<>();
	// One record of "who last hit victim V, and when", keyed by victim objectId, for every watched player: each phantom
	// (its own ON_CREATURE_DAMAGE_RECEIVED listener) and each watched real owner. Self-defense reads a phantom's own
	// entry; party/clan defense reads an owner's or a party-mate's; clan defense iterates the (small) live entries to
	// find a clanmate victim without a world scan. Entries are short-lived (PVP_ATTACKER_MEMORY_MS) and pruned on read.
	final ConcurrentHashMap<Integer, long[]> _recentPvpVictims = new ConcurrentHashMap<>();
	// The damage listener attached to each watched owner, so it can be detached on logout (see the ON_PLAYER_LOGOUT hook).
	final ConcurrentHashMap<Integer, AbstractEventListener> _pvpWatchedOwners = new ConcurrentHashMap<>();
	// CopyOnWriteArrayList: //phantom reload rewrites this from the admin's packet thread while the
	// supervisor iterates it every tick - a plain ArrayList would risk a ConcurrentModificationException.
	// Writes are rare (boot + reload) and the list is tiny, so copy-on-write is the cheap safe choice.
	final List<Population> _populations = new CopyOnWriteArrayList<>();
	private boolean _supervising = false;
	// Live phantoms promoted to regular THIS session (befriended while spawned under the ephemeral 'phantom'
	// account). Player._accountName is final, so the in-memory instance keeps the old account until it is next
	// reloaded from DB (where the promotion is already written) - this set bridges that gap for isRegular().
	final Set<Integer> _promoted = ConcurrentHashMap.newKeySet();
	// Cached friend-regular charIds per online real player (ownerObjectId -> regular charIds), so the supervisor
	// can keep them spawned without re-querying the DB every tick. Loaded at login, extended on befriend,
	// dropped at logout.
	final ConcurrentHashMap<Integer, Set<Integer>> _friendRegularsByOwner = new ConcurrentHashMap<>();
	// Last time the supervisor ran the friend-regular ensure pass (throttled; it self-heals, no need every tick).
	private long _lastFriendEnsure = 0;
	// <friend> creation orders authored in the fpc-editor (PhantomPopulations.xml): materialized once when the
	// owner is online (create + befriend + spawn), then inert - an entry whose name already exists is skipped,
	// so the file can stay in place and never duplicates or resurrects a friend the player later deleted.
	final List<CraftedFriend> _craftedFriends = new ArrayList<>();

	/** A `<friend>` node from PhantomPopulations.xml: a friend to craft for a player, authored in the fpc-editor. */
	static class CraftedFriend
	{
		String owner; // the real player's character name
		String name; // the friend's character name (also the "already created" marker)
		String classSpec = ""; // fighter/mage/elder/prophet/warcryer or a class id; empty = random fighter
		int level; // 0 = match the owner's level at creation
		int sex = -1; // 0 male, 1 female, -1 random
		int face = -1; // 0-2, -1 random
		int hairStyle = -1; // 0-2, -1 random
		int hairColor = -1; // 0-3, -1 random
	}

	protected PhantomManager()
	{
		load();
	}

	/** PhantomPopulations.xml has no schema: without this the parser logs "Cannot find the declaration of element 'list'" at every start. */
	@Override
	public boolean isValidating()
	{
		return false;
	}

	@Override
	public void load()
	{
		// Phantoms/buddies/party members are real `characters` rows (account_name='phantom') that are only
		// deleted when despawn() runs deliberately (zone-empty timeout, //phantom clear, reload). An unclean
		// shutdown (the usual "just kill the PC" case) never runs despawn(), so every such session leaves its
		// active phantom rows orphaned forever - they bloat the DB, become permanent CharInfoTable RAM residents
		// (the whole characters table is loaded at boot), and make name generation collide more. Sweep them here,
		// once at boot, before anything spawns. load() runs exactly once per JVM (lazy singleton, not touched by
		// //reloadfakeplayers), so this can never delete a live phantom's row.
		sweepOrphanedPhantoms();

		_populations.clear();
		synchronized (_craftedFriends)
		{
			_craftedFriends.clear();
		}
		parseDatapackFile("data/PhantomPopulations.xml");
		parseGeneratedHuntingZones();
		LOGGER.info(getClass().getSimpleName() + ": Loaded " + _populations.size() + " phantom population(s), " + _craftedFriends.size() + " crafted-friend order(s).");
		// The Olympiad roster runs on its own tick; it idles whenever the feature or the competition is off.
		PhantomOlympiadManager.getInstance().start();
		if (!_populations.isEmpty() || !_craftedFriends.isEmpty())
		{
			// Populations are spawned on demand (when a real player approaches), not at boot - the supervisor
			// drives activation/deactivation, so nothing is created until someone is near. Crafted-friend
			// orders also materialize from the supervisor (when their owner is online).
			startSupervising();
		}
	}

	/** See {@link PhantomPopulationLoader#reloadPopulations}. */
	public String reloadPopulations()
	{
		return phantomPopulationLoader().reloadPopulations();
	}

	/** See {@link PhantomPopulationLoader#parseGeneratedHuntingZones}. */
	void parseGeneratedHuntingZones()
	{
		phantomPopulationLoader().parseGeneratedHuntingZones();
	}

	@Override
	public void parseDocument(Document document, File file)
	{
		forEach(document, "list", listNode -> forEach(listNode, "population", populationNode ->
		{
			final StatSet set = new StatSet(parseAttributes(populationNode));
			final Population population = new Population();
			population.name = set.getString("name", "unnamed");
			population.center = new Location(set.getInt("x"), set.getInt("y"), set.getInt("z"));
			population.radius = set.getInt("radius", 800);
			population.count = set.getInt("count", 0);
			population.minLevel = set.getInt("minLevel", 1);
			population.maxLevel = set.getInt("maxLevel", population.minLevel);
			population.respawn = set.getBoolean("respawn", true);
			population.role = BuddyRole.fromString(set.getString("role", ""));
			population.regularChance = set.getInt("regularChance", REGULAR_CHANCE_DEFAULT);
			population.regularCount = set.getInt("regularCount", 0);
			population.botClan = set.getString("botClan", "").trim();
			population.botClanChance = Math.max(0, Math.min(100, set.getInt("botClanChance", 100)));
			forEach(populationNode, "point", pointNode ->
			{
				final StatSet p = new StatSet(parseAttributes(pointNode));
				population.polygon.add(new Location(p.getInt("x"), p.getInt("y"), p.getInt("z", population.center.getZ())));
			});
			forEach(populationNode, "regular", regularNode ->
			{
				final StatSet r = new StatSet(parseAttributes(regularNode));
				final Regular regular = new Regular();
				regular.name = r.getString("name", "").trim();
				if (regular.name.isEmpty())
				{
					LOGGER.warning(getClass().getSimpleName() + ": Skipping a <regular> with no name in population '" + population.name + "'.");
					return;
				}
				regular.female = r.getBoolean("female", false);
				regular.face = (byte) r.getInt("face", 0);
				regular.hairColor = (byte) r.getInt("hairColor", 0);
				regular.hairStyle = (byte) r.getInt("hairStyle", 0);
				regular.classId = r.getInt("classId", 0);
				population.regulars.add(regular);
			});
			if ((population.role == BuddyRole.NONE) && !FakePlayersConfig.PHANTOM_FIELD_HUNTERS)
			{
				return; // field hunters are switched off (PhantomFieldHunters); support buddy areas still load
			}
			generateAutoRegulars(population);
			_populations.add(population);
		}));

		// <friend> creation orders (authored in the fpc-editor's Phantoms > Friends panel): craft a persistent
		// regular to the given spec for the given player, once, the next time that player is online.
		forEach(document, "list", listNode -> forEach(listNode, "friend", friendNode ->
		{
			final StatSet set = new StatSet(parseAttributes(friendNode));
			final CraftedFriend friend = new CraftedFriend();
			friend.owner = set.getString("owner", "").trim();
			friend.name = set.getString("name", "").trim();
			if (friend.owner.isEmpty() || friend.name.isEmpty())
			{
				LOGGER.warning(getClass().getSimpleName() + ": Skipping a <friend> without both owner and name.");
				return;
			}
			friend.classSpec = set.getString("class", "");
			friend.level = set.getInt("level", 0);
			final String sex = set.getString("sex", "").trim().toLowerCase();
			friend.sex = sex.startsWith("f") ? 1 : sex.startsWith("m") ? 0 : -1;
			friend.face = set.getInt("face", -1);
			friend.hairStyle = set.getInt("hairStyle", -1);
			friend.hairColor = set.getInt("hairColor", -1);
			synchronized (_craftedFriends)
			{
				_craftedFriends.add(friend);
			}
			// Logged per order so a typo'd owner (which would otherwise wait forever, silently) is visible.
			LOGGER.info(getClass().getSimpleName() + ": <friend> order queued: '" + friend.name + "' for owner '" + friend.owner + "' (materializes when that character is online).");
		}));
	}

	/** See {@link PhantomPopulationLoader#updatePopulations}. */
	void updatePopulations(List<Player> observers, long now)
	{
		phantomPopulationLoader().updatePopulations(observers, now);
	}

	/** See {@link PhantomPopulationLoader#deactivate}. */
	void deactivate(Population population)
	{
		phantomPopulationLoader().deactivate(population);
	}

	/** See {@link PhantomPopulationLoader#deployOne}. */
	boolean deployOne(Population population)
	{
		return phantomPopulationLoader().deployOne(population);
	}

	/** See {@link PhantomPopulationLoader#rollLocation}. */
	Location rollLocation(Population population)
	{
		return phantomPopulationLoader().rollLocation(population);
	}

	/** See {@link PhantomPopulationLoader#generateAutoRegulars}. */
	void generateAutoRegulars(Population population)
	{
		phantomPopulationLoader().generateAutoRegulars(population);
	}

	/** See {@link PhantomPopulationLoader#pickRegular}. */
	Regular pickRegular(Population population)
	{
		return phantomPopulationLoader().pickRegular(population);
	}

	/** See {@link PhantomPopulationLoader#findRegularCharId}. */
	int findRegularCharId(String name)
	{
		return phantomPopulationLoader().findRegularCharId(name);
	}

	/**
	 * @return {@code true} if the given player is a persistent "regular" phantom - either loaded from the
	 *         {@link #ACCOUNT_NAME_REGULAR} account, or promoted to it this session by being befriended
	 *         ({@link #_promoted}; the final in-memory account name lags the DB until the next reload). Real
	 *         players and ordinary ephemeral phantoms return {@code false}.
	 */
	public boolean isRegular(Player player)
	{
		return (player != null) && (ACCOUNT_NAME_REGULAR.equals(player.getAccountName()) || _promoted.contains(player.getObjectId()));
	}

	/** @return {@code true} if the given player is any live phantom this manager owns (regular or ephemeral). */
	public boolean isPhantom(Player player)
	{
		return (player != null) && _phantoms.containsKey(player.getObjectId());
	}

	/**
	 * Tops a party phantom up to the Dimensional Rift entry cost. A phantom cannot hunt or buy fragments the way a
	 * player does, so without this a party with a phantom in it could never enter the rift at the default costs.
	 * Called by {@link DimensionalRiftManager} right before it checks and takes the fragments; real players and
	 * phantoms that already hold enough are left untouched.
	 * @param player the party member
	 * @param fragmentId the Dimensional Fragment item id
	 * @param count the fragments the chosen rift takes from each member
	 */
	public void topUpRiftFragments(Player player, int fragmentId, int count)
	{
		if ((count <= 0) || !isPhantom(player))
		{
			return;
		}

		final Item held = player.getInventory().getItemByItemId(fragmentId);
		final int have = (held == null) ? 0 : (int) Math.min(count, held.getCount());
		if (have < count)
		{
			player.getInventory().addItem(ItemProcessType.REWARD, fragmentId, count - have, player, null);
		}
	}

	/** See {@link PhantomFriends#befriendPhantom}. */
	public void befriendPhantom(Player player, Player phantom)
	{
		phantomFriends().befriendPhantom(player, phantom);
	}

	/** See {@link PhantomFriends#onOwnerLogin}. */
	public void onOwnerLogin(Player owner)
	{
		phantomFriends().onOwnerLogin(owner);
	}

	/** See {@link PhantomFriends#ensureFriendRegulars}. */
	void ensureFriendRegulars(int ownerId, Player owner)
	{
		phantomFriends().ensureFriendRegulars(ownerId, owner);
	}

	/** See {@link PhantomFriends#onOwnerLogout}. */
	public void onOwnerLogout(Player owner)
	{
		phantomFriends().onOwnerLogout(owner);
	}

	/** See {@link PhantomFriends#spawnFriendRegular}. */
	Player spawnFriendRegular(int charId, int ownerId)
	{
		return phantomFriends().spawnFriendRegular(charId, ownerId);
	}

	/** See {@link PhantomFriends#buddyRoleForClass}. */
	static BuddyRole buddyRoleForClass(int classId)
	{
		return PhantomFriends.buddyRoleForClass(classId);
	}

	/** See {@link PhantomFriends#craftFriend}. */
	public String craftFriend(Player owner, String name, String classSpec, int level, int sex, int face, int hairStyle, int hairColor)
	{
		return phantomFriends().craftFriend(owner, name, classSpec, level, sex, face, hairStyle, hairColor);
	}

	/** See {@link PhantomFriends#materializeCraftedFriends}. */
	void materializeCraftedFriends(Player owner)
	{
		phantomFriends().materializeCraftedFriends(owner);
	}

	/** See {@link PhantomCharacterFactory#createAndSpawn}. */
	Player createAndSpawn(Location location, int level, Population population)
	{
		return phantomCharacterFactory().createAndSpawn(location, level, population);
	}

	/** See {@link PhantomCharacterFactory#createAndSpawn}. */
	Player createAndSpawn(Location location, int level, Population population, int forcedClassId)
	{
		return phantomCharacterFactory().createAndSpawn(location, level, population, forcedClassId);
	}

	/** See {@link PhantomCharacterFactory#finishSpawn}. */
	Player finishSpawn(Player phantom, Location spawnLocation, int level, boolean mage, BuddyRole role, Population population, boolean loadedRegular, int friendOwnerId)
	{
		return phantomCharacterFactory().finishSpawn(phantom, spawnLocation, level, mage, role, population, loadedRegular, friendOwnerId);
	}

	/** See {@link PhantomCharacterFactory#finishSpawn}. */
	Player finishSpawn(Player phantom, Location spawnLocation, int level, boolean mage, BuddyRole role, Population population, boolean loadedRegular, int friendOwnerId, LivingLoadout living)
	{
		return phantomCharacterFactory().finishSpawn(phantom, spawnLocation, level, mage, role, population, loadedRegular, friendOwnerId, living);
	}

	/** See {@link PhantomLivingAdapter#spawnLivingPopulationPhantom}. */
	public Player spawnLivingPopulationPhantom(long livingBotId, int existingCharId, String name, int classId, int level, long expIntoLevel, long adena, int gearLevel, List<Integer> gear, Map<Integer, Integer> enchants, long soulshots, long[] potions, int arrowId, long arrows, long escapes, boolean idle, long sp, Map<Integer, Integer> skills, Location location)
	{
		return phantomLivingAdapter().spawnLivingPopulationPhantom(livingBotId, existingCharId, name, classId, level, expIntoLevel, adena, gearLevel, gear, enchants, soulshots, potions, arrowId, arrows, escapes, idle, sp, skills, location);
	}

	/** See {@link PhantomLivingAdapter#spawnLivingPopulationPhantom(long, int, String, int, int, long, long, int, List, Map, long, long[], int, long, long, boolean, long, Map, Location, int, int, boolean)}. */
	public Player spawnLivingPopulationPhantom(long livingBotId, int existingCharId, String name, int classId, int level, long expIntoLevel, long adena, int gearLevel, List<Integer> gear, Map<Integer, Integer> enchants, long soulshots, long[] potions, int arrowId, long arrows, long escapes, boolean idle, long sp, Map<Integer, Integer> skills, Location location, int mainClassId, int subClassId, boolean onSub)
	{
		return phantomLivingAdapter().spawnLivingPopulationPhantom(livingBotId, existingCharId, name, classId, level, expIntoLevel, adena, gearLevel, gear, enchants, soulshots, potions, arrowId, arrows, escapes, idle, sp, skills, location, mainClassId, subClassId, onSub);
	}

	/** See {@link PhantomLivingAdapter#livingEnchantsOf}. */
	public Map<Integer, Integer> livingEnchantsOf(Player phantom)
	{
		return phantomLivingAdapter().livingEnchantsOf(phantom);
	}

	/** See {@link PhantomLivingAdapter#livingSwitchClass}. */
	public boolean livingSwitchClass(Player phantom, int mainClassId, int subClassId, boolean onSub, int level, long expIntoLevel, long sp, Map<Integer, Integer> skills, List<Integer> gear, Map<Integer, Integer> enchants)
	{
		return phantomLivingAdapter().livingSwitchClass(phantom, mainClassId, subClassId, onSub, level, expIntoLevel, sp, skills, gear, enchants);
	}

	/** See {@link PhantomLivingAdapter#coolLivingPopulationPhantom}. */
	public boolean coolLivingPopulationPhantom(Player phantom)
	{
		return phantomLivingAdapter().coolLivingPopulationPhantom(phantom);
	}

	/** See {@link PhantomLivingAdapter#livingPopulationPhantoms}. */
	public Map<Long, Player> livingPopulationPhantoms()
	{
		return phantomLivingAdapter().livingPopulationPhantoms();
	}

	/** See {@link PhantomLivingAdapter#discardLivingPopulationPhantom}. */
	public void discardLivingPopulationPhantom(Player phantom)
	{
		phantomLivingAdapter().discardLivingPopulationPhantom(phantom);
	}

	/** See {@link PhantomLivingAdapter#livingCharacterId}. */
	public synchronized int livingCharacterId(String name, int classId)
	{
		return phantomLivingAdapter().livingCharacterId(name, classId);
	}

	/**
	 * The row-driven loadout for a materialized Living Population bot: unlike the fabricated field-phantom kit, it renders
	 * only what the bot has actually earned.
	 * @param classId its class from the row (changed at a class master, never at random)
	 * @param gearLevel the level whose gear to equip, gated to the bot's owned gear tier; 0 or less means the real newbie
	 *            starter loadout (a brand-new bot that has bought nothing)
	 * @param gear the exact items it wears, or null to equip by {@code gearLevel}
	 * @param enchants each worn item's enchant (item id to level), or null
	 * @param soulshots how many soulshots (or spiritshots) the bot owns
	 * @param potionId the healing potion it carries (the one a player of its level buys)
	 * @param potions how many healing potions the bot owns
	 * @param escapes how many Scrolls of Escape the bot owns
	 * @param idle whether it arrives traveling or in town rather than hunting
	 * @param sp its SP (used only when {@code skills} is tracked)
	 * @param skills the skills it has learned (skill id to level), or null to give it every skill of its level
	 */
	public record LivingLoadout(int classId, int gearLevel, List<Integer> gear, Map<Integer, Integer> enchants, long soulshots, long[] potions, int arrowId, long arrows, long escapes, boolean idle, long sp, Map<Integer, Integer> skills)
	{
	}

	/** See {@link PhantomLivingAdapter#outfitLivingBot}. */
	void outfitLivingBot(Player phantom, int level, boolean mage, LivingLoadout loadout)
	{
		phantomLivingAdapter().outfitLivingBot(phantom, level, mage, loadout);
	}

	/** See {@link PhantomLivingAdapter#livingSetClass}. */
	public void livingSetClass(Player phantom, int classId, Map<Integer, Integer> skills)
	{
		phantomLivingAdapter().livingSetClass(phantom, classId, skills);
	}

	/** See {@link PhantomLivingAdapter#livingSyncSkills}. */
	public void livingSyncSkills(Player phantom, Map<Integer, Integer> skills, long sp)
	{
		phantomLivingAdapter().livingSyncSkills(phantom, skills, sp);
	}

	/** See {@link PhantomLivingAdapter#livingSyncHennas}. */
	public void livingSyncHennas(Player phantom, List<Integer> dyeIds)
	{
		phantomLivingAdapter().livingSyncHennas(phantom, dyeIds);
	}

	/** See {@link PhantomLivingAdapter#livingHennasOf}. */
	public List<Integer> livingHennasOf(Player phantom)
	{
		return phantomLivingAdapter().livingHennasOf(phantom);
	}

	/** See {@link PhantomLivingAdapter#equipNewbieStarter}. */
	void equipNewbieStarter(Player phantom)
	{
		phantomLivingAdapter().equipNewbieStarter(phantom);
	}

	/** See {@link PhantomLivingAdapter#captureLivingConsumables}. */
	public long[] captureLivingConsumables(Player phantom)
	{
		return phantomLivingAdapter().captureLivingConsumables(phantom);
	}

	/** See {@link PhantomLivingAdapter#setLivingIdle}. */
	public boolean setLivingIdle(Player phantom, boolean idle)
	{
		return phantomLivingAdapter().setLivingIdle(phantom, idle);
	}

	/** See {@link PhantomLivingAdapter#isLivingEngaged}. */
	public boolean isLivingEngaged(Player phantom)
	{
		return phantomLivingAdapter().isLivingEngaged(phantom);
	}

	/** See {@link PhantomLivingAdapter#isLivingOutOfArrows}. */
	public static boolean isLivingOutOfArrows(Player phantom)
	{
		return PhantomLivingAdapter.isLivingOutOfArrows(phantom);
	}

	/** See {@link PhantomLivingAdapter#isLivingUnderAttack}. */
	public static boolean isLivingUnderAttack(Player phantom)
	{
		return PhantomLivingAdapter.isLivingUnderAttack(phantom);
	}

	/** See {@link PhantomLivingAdapter#claimLivingDeath}. */
	public void claimLivingDeath(Player phantom)
	{
		phantomLivingAdapter().claimLivingDeath(phantom);
	}

	/** See {@link PhantomLivingAdapter#livingRevive}. */
	public void livingRevive(Player phantom, int x, int y, int z)
	{
		phantomLivingAdapter().livingRevive(phantom, x, y, z);
	}

	/** See {@link PhantomLivingAdapter#livingSelfHeal}. */
	void livingSelfHeal()
	{
		_phantomHunterV2.tick(); // hot hunting 2.0's danger order and rest first, so the Classic heal knows whether V2 decided this second
		phantomLivingAdapter().livingSelfHeal();
	}

	/** See {@link PhantomLivingAdapter#livingMoveTo}. */
	public boolean livingMoveTo(Player phantom, int x, int y, int z)
	{
		return phantomLivingAdapter().livingMoveTo(phantom, x, y, z);
	}

	/** See {@link PhantomLivingAdapter#livingSit}. */
	public void livingSit(Player phantom, boolean sit)
	{
		phantomLivingAdapter().livingSit(phantom, sit);
	}

	/**
	 * Hot raid parties (HotRaids): puts a living party leader in raid mode or takes it out. Game thread.
	 * @param leader the hot leader
	 * @param bossOid the raid boss's object id (0 with phase 0)
	 * @param phase {@link org.l2jmobius.gameserver.livingpop.HotRaidParties#PHASE_HOLD}, {@code PHASE_FIGHT}, {@code PHASE_CLEAR} (bossOid names the monster to clear) or {@code PHASE_NONE}
	 */
	public void livingRaidLead(Player leader, int bossOid, int phase)
	{
		final PhantomData data = (leader == null) ? null : _phantoms.get(leader.getObjectId());
		if (data == null)
		{
			return;
		}
		final boolean was = data.livingRaidPhase != 0;
		data.livingRaidBossOid = (phase == 0) ? 0 : bossOid;
		data.livingRaidPhase = phase;
		data.livingRaidSince = System.currentTimeMillis();
		data.claimedOid = 0;
		data.huntPauseUntil = 0;
		data.dormant = false; // a raid party fights wherever the players are
		data.dispersing = false;
		if (phase == 0)
		{
			if (was && data.resting)
			{
				phantomHunterDriver().endRest(leader);
				data.resting = false;
			}
			data.home = new org.l2jmobius.gameserver.model.Location(leader.getX(), leader.getY(), leader.getZ()); // its hunt goes on from here until it is sent home
		}
		else if (phase == 1)
		{
			leader.setTarget(null);
			leader.abortAttack();
			leader.getAI().setIntention(org.l2jmobius.gameserver.ai.Intention.IDLE);
		}
	}

	/** @return whether this live bot leads a live raid party (FPC-818: such a party takes no player) */
	public boolean isLivingRaidLeader(Player phantom)
	{
		final PhantomData data = (phantom == null) ? null : _phantoms.get(phantom.getObjectId());
		return (data != null) && (data.livingRaidPhase != 0);
	}

	/** FPC-803: the quiet spot the raid leader drags the boss to in {@code PHASE_PULL}. */
	public void livingRaidPullTo(Player leader, int x, int y, int z)
	{
		final PhantomData data = (leader == null) ? null : _phantoms.get(leader.getObjectId());
		if (data != null)
		{
			data.livingRaidPullTo = new org.l2jmobius.gameserver.model.Location(x, y, z);
		}
	}

	/** See {@link PhantomPartyManager#livingRaidHold}. */
	public void livingRaidHold(Player leader, boolean hold)
	{
		PhantomPartyManager.getInstance().livingRaidHold(leader, hold);
	}

	/** FPC-831: how many members of the live raid leader's party can heal it now (within range of it with a line of sight, range 0 for anywhere). */
	public int livingRaidHealers(Player leader, int range)
	{
		return PhantomPartyManager.getInstance().livingRaidHealers(leader, range);
	}

	/**
	 * Hot raid parties: the leader of a party of living bots starts the pull on the boss. Its target becomes the boss (the party AI's raid target) and
	 * the party's acting tank, if one is in the party, is ordered to pull it as on a player's "engage". Game thread.
	 * @return whether a tank member pulls (false: the leader pulls itself)
	 */
	public boolean livingRaidPull(Player leader, org.l2jmobius.gameserver.model.actor.Creature boss)
	{
		if ((leader == null) || (boss == null))
		{
			return false;
		}
		leader.setTarget(boss);
		return PhantomPartyManager.getInstance().livingRaidPull(leader);
	}

	/** See {@link PhantomPartyManager#livingRaidRebuff}. */
	public int livingRaidRebuff(Player leader)
	{
		return PhantomPartyManager.getInstance().livingRaidRebuff(leader);
	}

	/** See {@link PhantomPartyManager#livingRaidTopUp}. */
	public int livingRaidTopUp(Player leader, double hp, double mp, boolean on)
	{
		return PhantomPartyManager.getInstance().livingRaidTopUp(leader, hp, mp, on);
	}

	/** See {@link PhantomPartyManager#livingRaidBuffing}. */
	public boolean livingRaidBuffing(Player leader)
	{
		return PhantomPartyManager.getInstance().livingRaidBuffing(leader);
	}

	/** See {@link PhantomLivingAdapter#livingCastEscape}. */
	public void livingCastEscape(Player phantom, int castMs)
	{
		phantomLivingAdapter().livingCastEscape(phantom, castMs);
	}

	/** See {@link PhantomLivingAdapter#livingNewbieBuffs}. */
	public boolean livingNewbieBuffs(Player phantom, int guideX, int guideY)
	{
		return phantomLivingAdapter().livingNewbieBuffs(phantom, guideX, guideY);
	}

	/** See {@link PhantomLivingAdapter#livingApplyNewbieBuffs}. */
	public void livingApplyNewbieBuffs(Player phantom, int[] skillIds, long leftMs)
	{
		phantomLivingAdapter().livingApplyNewbieBuffs(phantom, skillIds, leftMs);
	}

	/** See {@link PhantomLivingAdapter#livingNewbieBuffLeft}. */
	public long livingNewbieBuffLeft(Player phantom)
	{
		return phantomLivingAdapter().livingNewbieBuffLeft(phantom);
	}

	/** See {@link PhantomLivingAdapter#livingTeleport}. */
	public void livingTeleport(Player phantom, int x, int y, int z)
	{
		phantomLivingAdapter().livingTeleport(phantom, x, y, z);
	}

	/** See {@link PhantomLivingAdapter#livingSyncSupplies}. */
	public void livingSyncSupplies(Player phantom, long adena, int gearLevel, boolean regear, long soulshots, long[] potions, int arrowId, long arrows, long escapes)
	{
		phantomLivingAdapter().livingSyncSupplies(phantom, adena, gearLevel, regear, soulshots, potions, arrowId, arrows, escapes);
	}

	/** See {@link PhantomLivingAdapter#livingFit}. */
	public static LivingGear.Fit livingFit(PlayerClass playerClass)
	{
		return PhantomLivingAdapter.livingFit(playerClass);
	}

	/** See {@link PhantomLivingAdapter#livingWearGear}. */
	public void livingWearGear(Player phantom, List<Integer> gear)
	{
		phantomLivingAdapter().livingWearGear(phantom, gear);
	}

	/** See {@link PhantomLivingAdapter#livingGiveGear}. */
	public String livingGiveGear(Player phantom, int itemId, LivingGear.Slot slot, int enchant)
	{
		return phantomLivingAdapter().livingGiveGear(phantom, itemId, slot, enchant);
	}

	/** See {@link PhantomLivingAdapter#livingWearGear(Player, List, Map)}. */
	public void livingWearGear(Player phantom, List<Integer> gear, Map<Integer, Integer> enchants)
	{
		phantomLivingAdapter().livingWearGear(phantom, gear, enchants);
	}

	/** See {@link PhantomLivingAdapter#livingAugment}. */
	public boolean livingAugment(Player phantom, int weaponId, int augmentId)
	{
		return phantomLivingAdapter().livingAugment(phantom, weaponId, augmentId);
	}

	/** See {@link PhantomLivingAdapter#livingAugmentOf}. */
	public int livingAugmentOf(Player phantom)
	{
		return phantomLivingAdapter().livingAugmentOf(phantom);
	}

	/**
	 * Refreshes a live Living Population bot for itself and for every player who can see it. The bot has no client, so
	 * the stock broadcastUserInfo (and the broadcastCharInfo inside an equip) returns early for it and nearby players kept
	 * seeing its old gear, class and weapon until it walked out of view and back (FPC-294, the FPC-151 case for living
	 * bots). Does nothing before the bot is spawned.
	 * @param phantom the bot
	 */
	/** The rod a fishing Living Population bot holds while someone watches it fish. */
	static final int LIVING_FISHING_ROD_ID = 6529;
	/** A watched fishing bot reels in and casts again this often. */
	static final long LIVING_FISH_CAST_MS = 45_000L;
	/** Fishing bot object id to {the weapon it put away, when it last cast}. */
	final Map<Integer, long[]> _livingFishing = new ConcurrentHashMap<>();
	/** A Living Population bot riding or trying to ride its strider: {weapon object id, bugle used at (0 = not yet), shield object id, attempt started at}, so the hands are given back on dismount. */
	final Map<Integer, long[]> _livingMounts = new ConcurrentHashMap<>();
	/** Until when a bot that failed to mount (or was attacked riding) walks instead. */
	final Map<Integer, Long> _livingMountBlocked = new ConcurrentHashMap<>();
	/** livingMount: the character is on its strider. */
	public static final int LIVING_MOUNTED = 0;
	/** livingMount: the strider is being called, try again next tick. */
	public static final int LIVING_MOUNT_BUSY = 1;
	/** livingMount: it cannot or will not ride now, walk. */
	public static final int LIVING_MOUNT_NO = 2;
	static final long LIVING_MOUNT_TRY_MS = 30_000L;
	static final long LIVING_MOUNT_BLOCK_MS = 300_000L;
	
	/** See {@link PhantomLivingAdapter#livingFish}. */
	public void livingFish(Player phantom, int baitX, int baitY, int baitZ, long now)
	{
		phantomLivingAdapter().livingFish(phantom, baitX, baitY, baitZ, now);
	}
	
	/** See {@link PhantomLivingAdapter#livingMount}. */
	public int livingMount(Player phantom, long now)
	{
		return phantomLivingAdapter().livingMount(phantom, now);
	}

	/** See {@link PhantomLivingAdapter#isLivingMounted}. */
	public boolean isLivingMounted(Player phantom)
	{
		return phantomLivingAdapter().isLivingMounted(phantom);
	}

	/** See {@link PhantomLivingAdapter#livingDismount}. */
	public void livingDismount(Player phantom, long now)
	{
		phantomLivingAdapter().livingDismount(phantom, now);
	}

	/** See {@link PhantomLivingAdapter#livingDismount}. */
	public void livingDismount(Player phantom, long now, boolean force)
	{
		phantomLivingAdapter().livingDismount(phantom, now, force);
	}

	/** The Wyvern Managers of the castles (WyvernManager's MANAGERS, castle type). shortcut: copied from the script's private table, upgrade by reading it. */
	static final Set<Integer> WYVERN_MANAGERS = Set.of(35101, 35143, 35185, 35227, 35275, 35317, 35364, 35510, 35536, 35556);
	/** How far around a lord it looks for the Wyvern Manager of its castle. */
	static final int WYVERN_MANAGER_RANGE = 4000;

	/** See {@link PhantomLivingAdapter#livingWyvernManager}. */
	public Npc livingWyvernManager(Player phantom)
	{
		return phantomLivingAdapter().livingWyvernManager(phantom);
	}

	/** See {@link PhantomLivingAdapter#livingRentWyvern}. */
	public boolean livingRentWyvern(Player phantom, Npc manager)
	{
		return phantomLivingAdapter().livingRentWyvern(phantom, manager);
	}

	/** See {@link PhantomLivingAdapter#livingFlyTo}. */
	public void livingFlyTo(Player phantom, int x, int y, int z)
	{
		phantomLivingAdapter().livingFlyTo(phantom, x, y, z);
	}

	/** See {@link PhantomLivingAdapter#isLivingFishing}. */
	public boolean isLivingFishing(Player phantom)
	{
		return phantomLivingAdapter().isLivingFishing(phantom);
	}
	
	/** See {@link PhantomLivingAdapter#livingStopFishing}. */
	public void livingStopFishing(Player phantom)
	{
		phantomLivingAdapter().livingStopFishing(phantom);
	}
	
	/** See {@link PhantomLivingAdapter#livingSetHero}. */
	public void livingSetHero(Player phantom, boolean hero)
	{
		phantomLivingAdapter().livingSetHero(phantom, hero);
	}

	/** See {@link PhantomLivingAdapter#livingHeroShout}. */
	public void livingHeroShout(Player phantom, String text)
	{
		phantomLivingAdapter().livingHeroShout(phantom, text);
	}

	/** See {@link PhantomLivingAdapter#livingHeroShout}. */
	public void livingHeroShout(String name, String text)
	{
		phantomLivingAdapter().livingHeroShout(name, text);
	}

	/** See {@link PhantomLivingAdapter#livingGearOf}. */
	public Map<LivingGear.Slot, Integer> livingGearOf(Player phantom)
	{
		return phantomLivingAdapter().livingGearOf(phantom);
	}

	/**
	 * What a Living Population bot did with the items in its bag.
	 * @param worn the pieces it put on (the pieces they replaced are among the sold items)
	 * @param loot what the rest sells for at a shop
	 * @param sold how many items went to the loot
	 * @param items the items that went to the loot, with how many of each
	 * @param spares of those, the pieces with an enchant or an augmentation, so the row's bag keeps them (FPC-484)
	 */
	public record LivingBag(List<LivingGear.Change> worn, long loot, int sold, Map<Integer, Long> items, List<BotSpares.Spare> spares)
	{
	}

	/**
	 * Gear a real player gave a hot Living Population bot, and what it did with it (FPC-520).
	 * @param itemId the item
	 * @param name its name
	 * @param giver the drop that made it a gift
	 * @param fit where it went on, or why it stays in the bag
	 * @param worn whether it is on the bot now
	 */
	public record LivingGift(int itemId, String name, LivingGifts.Drop giver, LivingGear.GiftFit fit, boolean worn)
	{
	}

	/** Weighs one gift for a hot living bot: see LivingGear.giftTarget. */
	@FunctionalInterface
	public interface LivingGiftJudge
	{
		LivingGear.GiftFit judge(Map<LivingGear.Slot, Integer> gear, LivingGear.Piece piece, LivingGear.Items items);
	}

	/** See {@link PhantomLivingAdapter#livingWearAsked}. */
	public org.l2jmobius.gameserver.livingpop.LivingGifts.WearResult livingWearAsked(Player phantom, List<Integer> gifts, LivingGear.Items raw, String what)
	{
		return phantomLivingAdapter().livingWearAsked(phantom, gifts, raw, what);
	}

	/** See {@link PhantomLivingAdapter#livingWearGifts}. */
	public List<LivingGift> livingWearGifts(Player phantom, LivingGear.Items raw, IntPredicate wearable, LivingGiftJudge judge)
	{
		return phantomLivingAdapter().livingWearGifts(phantom, raw, wearable, judge);
	}

	/** See {@link PhantomLivingAdapter#livingOpenStore}. */
	public List<BotStores.Line> livingOpenStore(Player phantom, List<BotStores.Line> sell, List<BotStores.Line> buy)
	{
		return phantomLivingAdapter().livingOpenStore(phantom, sell, buy);
	}

	final Map<Integer, Set<Integer>> _livingAddedRecipes = new java.util.concurrent.ConcurrentHashMap<>(); // recipes a manufacture store put in a character's book in memory, to take out again on close

	/** See {@link PhantomLivingAdapter#livingOpenWorkshop}. */
	public List<BotStores.Line> livingOpenWorkshop(Player phantom, List<BotStores.Line> craft)
	{
		return phantomLivingAdapter().livingOpenWorkshop(phantom, craft);
	}

	/** See {@link PhantomLivingAdapter#livingCloseStore}. */
	public Map<Integer, Long> livingCloseStore(Player phantom)
	{
		return phantomLivingAdapter().livingCloseStore(phantom);
	}

	/** See {@link PhantomLivingAdapter#livingReviewBag}. */
	public LivingBag livingReviewBag(Player phantom, LivingGear.Items raw, IntPredicate wearable, LivingPicker picker, boolean sell, boolean liveEnchants)
	{
		return phantomLivingAdapter().livingReviewBag(phantom, raw, wearable, picker, sell, liveEnchants);
	}

	/** See {@link PhantomLivingAdapter#setLivingNoPet}. */
	public void setLivingNoPet(Player phantom, boolean noPet)
	{
		phantomLivingAdapter().setLivingNoPet(phantom, noPet);
	}

	/** See {@link PhantomLivingAdapter#setLivingSkippedSetups}. */
	public void setLivingSkippedSetups(Player phantom, Set<Integer> skipped)
	{
		phantomLivingAdapter().setLivingSkippedSetups(phantom, skipped);
	}

	/** See {@link PhantomLivingAdapter#setLivingPack}. */
	public void setLivingPack(Player phantom, int size)
	{
		phantomLivingAdapter().setLivingPack(phantom, size);
	}

	/** See {@link PhantomLivingAdapter#gatherPack}. */
	void gatherPack(Player phantom, Monster focus, PhantomData data)
	{
		phantomLivingAdapter().gatherPack(phantom, focus, data);
	}

	/** See {@link PhantomHunterDriver#tendBeastFeed}. */
	boolean tendBeastFeed(Player phantom, PhantomData data)
	{
		return phantomHunterDriver().tendBeastFeed(phantom, data);
	}

	/** See {@link PhantomHunterDriver#hasPetItem}. */
	static boolean hasPetItem(Player phantom)
	{
		return PhantomHunterDriver.hasPetItem(phantom);
	}

	/** Whether an item is one of the supplies a living bot keeps: shots, potions, Scrolls of Escape and Recovery, arrows, and its pet's collar, food and revive scrolls. */
	static boolean isLivingSupply(Player phantom, Item item)
	{
		final int id = item.getId();
		if (BeastFeeding.SPICES.contains(id))
		{
			return true; // never sold: the Beast Farm spices it feeds beasts and its tamed beast with (tendBeastFeed)
		}
		if (ColdLife.PET_KEPT.contains(id) || ((LIVING_PET_FOODS.contains(id) || LIVING_PET_REVIVE_ITEMS.contains(id)) && hasPetItem(phantom)))
		{
			return true; // never sold: a pet lives on its collar (its pets row is keyed by the collar); its food and revive scrolls only with one
		}
		if (id == 7609)
		{
			return true; // Proof of Catching a Fish: never sold, the row holds it for the Fishing Guild's skills (mirrored back by the handoff)
		}
		if (id == DimensionalRifts.FRAGMENT)
		{
			return true; // never sold: Dimensional Fragments pay the rift entry, as the cold keep rule (the row holds them, mirrored back by the handoff)
		}
		if (ChestRules.CARRIED.contains(id) && ChestRules.keeps(id, phantom.getLevel(), phantom.getSkillLevel(ChestRules.UNLOCK_SKILL)))
		{
			return true; // never sold while it uses them: the keys that fit the chests of its level, and Thief Keys for Unlock
		}
		if ((id == LIVING_ESCAPE_ID) || ((id >= 8594) && (id <= 8599)))
		{
			return true; // Scrolls of Escape, and Scrolls: Recovery for a death penalty (FPC-338)
		}
		if (GeneralConfig.ALLOW_MANOR && ((id == ManorPlanner.HARVESTER) || (CastleManorManager.getInstance().getSeed(id) != null)))
		{
			return true; // its Harvester and seeds (bought in town, carried over from its row); the crops it harvests are loot and go to the row's bag
		}
		if (id == 4442)
		{
			return true; // a gambler bot's lottery ticket (BotLottery): the bag sweep must not sell it for its reference price
		}
		if (_livingBuysCrystals)
		{
			if (PhantomServitorRules.isCrystal(id) || reagentItems().contains(id))
			{
				return true; // its summoning crystals and skill reagents (bought in town, carried over from its row)
			}
		}
		for (int potion : LIVING_POTION_IDS)
		{
			if (id == potion)
			{
				return true;
			}
		}
		final Weapon weapon = phantom.getActiveWeaponItem();
		if (weapon == null)
		{
			return false;
		}
		final int shotId = livingShotIdFor(phantom, weapon.getCrystalType(), weapon.isMagicWeapon());
		final ItemTemplate arrow = (weapon.getItemType() == WeaponType.BOW) ? findArrow(weapon.getCrystalType()) : null;
		return (id == shotId) || ((arrow != null) && (id == arrow.getId()));
	}

	/** What a live bot puts on of the pieces in its bag (livingReviewBag): each change keeps the very piece object it was given. */
	@FunctionalInterface
	public interface LivingPicker
	{
		List<LivingGear.Change> pick(Map<LivingGear.Slot, Integer> gear, List<LivingGear.Piece> found, LivingGear.Items items);
	}

	/** Keeps supply item IDs after a weapon change; old grades are sold on the next town trip. */
	void livingWeaponChanged(Player phantom, Weapon before)
	{
		final Weapon weapon = phantom.getActiveWeaponItem();
		if ((weapon == null) || (weapon == before))
		{
			return;
		}
		final int shotId = livingShotIdFor(phantom, weapon.getCrystalType(), weapon.isMagicWeapon());
		for (CrystalType grade : CrystalType.values())
		{
			for (int id : new int[]
			{
				soulshotIdFor(grade),
				spiritshotIdFor(grade),
				blessedSpiritshotIdFor(grade)
			})
			{
				if ((id > 0) && (id != shotId))
				{
					phantom.removeAutoSoulShot(id);
				}
			}
		}
		if ((shotId > 0) && (phantom.getInventory().getInventoryItemCount(shotId, -1) > 0))
		{
			phantom.addAutoSoulShot(shotId);
		}
		for (Item item : new ArrayList<>(phantom.getInventory().getItems()))
		{
			if (item.isEquipped() && (item.getItemType() == EtcItemType.ARROW) && !isLivingSupply(phantom, item))
			{
				phantom.getInventory().unEquipItemInSlot(item.getLocationSlot());
			}
		}
	}

	/** See {@link PhantomLivingAdapter#livingPickPotion}. */
	static void livingPickPotion(Player phantom)
	{
		PhantomLivingAdapter.livingPickPotion(phantom);
	}

	/** See {@link PhantomCharacterFactory#spawnPhantom}. */
	public Player spawnPhantom(Location location, int level)
	{
		return phantomCharacterFactory().spawnPhantom(location, level);
	}

	/** See {@link PhantomCharacterFactory#spawnPhantom}. */
	public Player spawnPhantom(Location location, int level, int classId)
	{
		return phantomCharacterFactory().spawnPhantom(location, level, classId);
	}

	/** See {@link PhantomCharacterFactory#enterWorld}. */
	void enterWorld(Player phantom, Location location)
	{
		phantomCharacterFactory().enterWorld(phantom, location);
	}

	/** See {@link PhantomCharacterFactory#outfit}. */
	void outfit(Player phantom, int level, boolean mage)
	{
		phantomCharacterFactory().outfit(phantom, level, mage);
	}

	/** See {@link PhantomCharacterFactory#outfitFriend}. */
	void outfitFriend(Player phantom, int level, boolean mage, GearContext context)
	{
		phantomCharacterFactory().outfitFriend(phantom, level, mage, context);
	}

	/** See {@link PhantomCharacterFactory#outfitBuddy}. */
	void outfitBuddy(Player phantom, int level, BuddyRole role)
	{
		phantomCharacterFactory().outfitBuddy(phantom, level, role);
	}

	/** See {@link PhantomCharacterFactory#giveCombatReagents}. */
	void giveCombatReagents(Player phantom)
	{
		phantomCharacterFactory().giveCombatReagents(phantom);
	}

	/** See {@link PhantomCharacterFactory#transferClass}. */
	void transferClass(Player phantom, int level, boolean mage)
	{
		phantomCharacterFactory().transferClass(phantom, level, mage);
	}

	/** See {@link PhantomCharacterFactory#learnAllSkills}. */
	void learnAllSkills(Player phantom)
	{
		phantomCharacterFactory().learnAllSkills(phantom);
	}

	/** See {@link PhantomCharacterFactory#gear}. */
	void gear(Player phantom, int level, boolean mage)
	{
		phantomCharacterFactory().gear(phantom, level, mage);
	}

	/** See {@link PhantomCharacterFactory#equipArmorSet}. */
	void equipArmorSet(Player phantom, ArmorType family, CrystalType grade, int enchant, boolean wantShield)
	{
		phantomCharacterFactory().equipArmorSet(phantom, family, grade, enchant, wantShield);
	}

	/** See {@link PhantomCharacterFactory#gearParty}. */
	void gearParty(Player phantom, int level, boolean mage, PartyRole role, GearContext context)
	{
		phantomCharacterFactory().gearParty(phantom, level, mage, role, context);
	}

	/** See {@link PhantomCharacterFactory#equipGear}. */
	ItemTemplate equipGear(Player phantom, int level, boolean mage, PartyRole role, int enchant)
	{
		return phantomCharacterFactory().equipGear(phantom, level, mage, role, enchant);
	}

	/**
	 * Shields are useful only when the rolled weapon leaves the left hand free and the class normally uses one.
	 * Dagger damage dealers intentionally remain shieldless: their practical Interlude loadout prioritizes
	 * light-armor evasion. WARRIOR is safe here because its dual, polearm, fist, and two-handed specialists
	 * fail the R_HAND guard; this admits only Dwarven one-handed blunts and one-handed fallback swords.
	 */
	static boolean shouldEquipShield(PartyRole role, boolean mage, ItemTemplate weapon)
	{
		if ((weapon == null) || (weapon.getBodyPart() != BodyPart.R_HAND))
		{
			return false;
		}
		return mage || (role == PartyRole.TANK) || (role == PartyRole.SINGER) || (role == PartyRole.WARRIOR);
	}

	/**
	 * Strong, varied weapon for a recruited member. Broad roles keep strict weapon families, while WARRIOR is
	 * refined by the resolved occupation so its specialists do not all collapse to swords.
	 */
	static ItemTemplate partyWeapon(PlayerClass playerClass, PartyRole role, boolean mage, CrystalType grade, GearContext context)
	{
		final ItemTemplate weapon = partyWeaponInGrade(playerClass, role, mage, grade, context);
		if (weapon != null)
		{
			return weapon;
		}
		// Only when the phantom's grade has no weapon at all for its class and role (the gear audit finds no such
		// case with the shipped data): the same choice one grade lower beats an unarmed party member.
		LOGGER.warning(PhantomManager.class.getSimpleName() + ": no " + grade + "-grade weapon for " + playerClass + " (" + role + "), using a lower grade.");
		for (int ordinal = grade.ordinal() - 1; ordinal >= 0; ordinal--)
		{
			final ItemTemplate lower = partyWeaponInGrade(playerClass, role, mage, CrystalType.values()[ordinal], context);
			if (lower != null)
			{
				return lower;
			}
		}
		return null;
	}

	/**
	 * {@link #partyWeapon} without leaving the grade: every pick below is made only among weapons of {@code grade}
	 * (FPC-202). A role or class weapon the grade lacks falls to the next option in the same grade, and {@code null}
	 * means the grade has nothing that fits at all.
	 */
	private static ItemTemplate partyWeaponInGrade(PlayerClass playerClass, PartyRole role, boolean mage, CrystalType grade, GearContext context)
	{
		if (mage && isWarcryerLine(playerClass))
		{
			// Orc Shaman, Warcryer and Doomcryer buff first and melee between buffs, so a party one carries a one-handed
			// magic blunt (the usual party Warcryer weapon: casting stats for the buffs, and a real weapon to hit with)
			// instead of a staff or a book. Picked from the current class, so it follows the class at every spawn.
			final ItemTemplate mace = casterWeapon(role, grade, item -> (item instanceof Weapon) && item.isMagicWeapon() && (((Weapon) item).getItemType() == WeaponType.BLUNT) && (item.getBodyPart() == BodyPart.R_HAND));
			if (mace != null)
			{
				return mace;
			}
		}
		if (mage)
		{
			// Magic melee weapons are valid caster weapons too. Keep both one-handed (R_HAND) and two-handed
			// (LR_HAND) templates; gearParty adds a shield only for the former.
			return casterWeapon(role, grade, item -> item.isMagicWeapon() && ((item.getBodyPart() == BodyPart.R_HAND) || (item.getBodyPart() == BodyPart.LR_HAND)));
		}
		if (role == PartyRole.ARCHER)
		{
			final ItemTemplate bow = randomInGrade(grade, item -> isPhysicalWeapon(item, WeaponType.BOW));
			if (bow != null)
			{
				return bow;
			}
		}
		else if (role == PartyRole.DAGGER)
		{
			final ItemTemplate dagger = randomInGrade(grade, item -> isPhysicalWeapon(item, WeaponType.DAGGER));
			if (dagger != null)
			{
				return dagger;
			}
		}
		else if (role == PartyRole.DANCER)
		{
			// Dances hard-require equipped dual swords (<using kind="DUAL"/> in the skill data).
			final ItemTemplate dual = randomInGrade(grade, item -> isPhysicalWeapon(item, WeaponType.DUAL));
			if (dual != null)
			{
				return dual;
			}
		}
		else if (role == PartyRole.MONK)
		{
			// Tyrant / Grand Khavatari force skills require hand-to-hand weapons.
			final ItemTemplate fist = randomInGrade(grade, item -> isPhysicalWeapon(item, WeaponType.DUALFIST) || isPhysicalWeapon(item, WeaponType.FIST));
			if (fist != null)
			{
				return fist;
			}
		}
		else if (role == PartyRole.WARRIOR)
		{
			final ItemTemplate specialist = warriorWeapon(playerClass, grade, context);
			if (specialist != null)
			{
				return specialist;
			}
		}
		// Default fighter weapon. A TANK or SINGER needs a one-handed sword so its shield remains equipped.
		else if (role == PartyRole.BOUNTY_HUNTER)
		{
			// A physical one-handed blunt: a staff is a blunt too, and so are the two-handed hammers (FPC-202).
			final ItemTemplate blunt = bestInGrade(grade, item -> isPhysicalWeapon(item, WeaponType.BLUNT) && (item.getBodyPart() == BodyPart.R_HAND));
			if (blunt != null) {
				return blunt;
			}
		}
		// Sword fallback (and the default melee weapon). A TANK or SINGER needs a ONE-handed sword so its shield fits
		// the left hand; a two-handed sword would otherwise be unequipped when the shield goes on.
		final boolean oneHandOnly = (role == PartyRole.TANK) || (role == PartyRole.SINGER);
		return randomInGrade(grade, item -> isPhysicalWeapon(item, WeaponType.SWORD) && (!oneHandOnly || (item.getBodyPart() == BodyPart.R_HAND)));
	}

	/** See {@link PhantomCharacterFactory#warriorWeapon}. */
	static ItemTemplate warriorWeapon(PlayerClass playerClass, CrystalType grade, GearContext context)
	{
		return PhantomCharacterFactory.warriorWeapon(playerClass, grade, context);
	}

	/** See {@link PhantomCharacterFactory#armShots}. */
	static void armShots(Player phantom, CrystalType grade, boolean mage, CrystalType replacedGrade)
	{
		PhantomCharacterFactory.armShots(phantom, grade, mage, replacedGrade);
	}

	/** A known skill a caster fights with: an active damage skill that is not one the party manager owns. */
	public static boolean isAttackSpell(Skill skill)
	{
		return !skill.isPassive() && !skill.isToggle() && skill.hasNegativeEffect() && (skill.getPower() > 0) && !skill.hasEffectType(EffectType.HATE) && !PhantomSkillFallbackRules.neverCast(skill.getId());
	}

	/** @return {@code true} if {@code player} knows at least one {@link #isAttackSpell attack spell} */
	public static boolean knowsAttackSpell(Player player)
	{
		for (Skill skill : player.getAllSkills())
		{
			if (isAttackSpell(skill))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * @return {@code true} if this character hits with its weapon: every non-caster, the Warcryer line (melee between
	 *         buffs), and a mystic that knows no attack spell yet (it melees until it learns one)
	 */
	public static boolean usesPhysicalAttacks(Player player, boolean mage)
	{
		return !mage || isWarcryerLine(player.getPlayerClass()) || !knowsAttackSpell(player);
	}

	/** @return {@code true} for the Orc Shaman line that buffs and melees: Orc Shaman, Warcryer, Doomcryer, Overlord and Dominator */
	public static boolean isWarcryerLine(PlayerClass playerClass)
	{
		// Living World (FPC-845): Overlord and Dominator too. A party Overlord stood aside with nothing to do between its buffs.
		return (playerClass == PlayerClass.ORC_SHAMAN) || (playerClass == PlayerClass.WARCRYER) || (playerClass == PlayerClass.DOOMCRYER) || (playerClass == PlayerClass.OVERLORD) || (playerClass == PlayerClass.DOMINATOR);
	}

	private static boolean isPhysicalWeapon(ItemTemplate item, WeaponType type)
	{
		return (item instanceof Weapon) && !item.isMagicWeapon() && (((Weapon) item).getItemType() == type);
	}

	/**
	 * Best-in-grade armor piece for a slot in the class's practical armor {@code family} (MAGIC=robe / LIGHT / HEAVY).
	 * Falls back to any armor family if the desired one has no piece in that slot/grade, so a slot is never left bare
	 * (e.g. a family that lacks a helmet at some grade still gets one rather than a hole in the set).
	 */
	static ItemTemplate bestArmor(BodyPart slot, CrystalType grade, ArmorType family, Set<Integer> skip)
	{
		// Gloves / boots / helmet are family-agnostic (ArmorType.NONE) - any class wears any of them, so pick the
		// best regardless of family (a family filter would match nothing and leave the slot bare).
		if ((slot == BodyPart.GLOVES) || (slot == BodyPart.FEET) || (slot == BodyPart.HEAD))
		{
			return bestArmorOfTypes(slot, grade, skip, EnumSet.of(ArmorType.NONE, ArmorType.LIGHT, ArmorType.HEAVY, ArmorType.MAGIC));
		}
		final ItemTemplate exact = bestArmorOfTypes(slot, grade, skip, EnumSet.of(family));
		if (exact != null)
		{
			return exact;
		}
		return bestArmorOfTypes(slot, grade, skip, EnumSet.of(ArmorType.LIGHT, ArmorType.HEAVY, ArmorType.MAGIC));
	}

	/** See {@link PhantomCharacterFactory#bestArmorOfTypes}. */
	static ItemTemplate bestArmorOfTypes(BodyPart slot, CrystalType grade, Set<Integer> skip, Set<ArmorType> allowed)
	{
		return PhantomCharacterFactory.bestArmorOfTypes(slot, grade, skip, allowed);
	}

	/** See {@link PhantomCharacterFactory#equipJewelry}. */
	void equipJewelry(Player phantom, BodyPart part, CrystalType grade, int count)
	{
		phantomCharacterFactory().equipJewelry(phantom, part, grade, count);
	}

	/** See {@link PhantomCharacterFactory#casterWeapon}. */
	static ItemTemplate casterWeapon(PartyRole role, CrystalType grade, Predicate<ItemTemplate> filter)
	{
		return PhantomCharacterFactory.casterWeapon(role, grade, filter);
	}

	/** See {@link PhantomCharacterFactory#casterSaScore}. */
	static int casterSaScore(PartyRole role, ItemTemplate item)
	{
		return PhantomCharacterFactory.casterSaScore(role, item);
	}

	/** See {@link PhantomCharacterFactory#randomInGrade}. */
	static ItemTemplate randomInGrade(CrystalType grade, Predicate<ItemTemplate> filter)
	{
		return PhantomCharacterFactory.randomInGrade(grade, filter);
	}

	/** See {@link PhantomCharacterFactory#bestInGrade}. */
	static ItemTemplate bestInGrade(CrystalType grade, Predicate<ItemTemplate> filter)
	{
		return PhantomCharacterFactory.bestInGrade(grade, filter);
	}

	/**
	 * The best (most valuable, a good proxy for "best stats") tradeable equipable item of {@code grade} that matches
	 * {@code filter}, stepping down a grade if none exists at the desired one. Scans the item table directly (not the
	 * trimmed-to-cheapest ambient gear map) since party members want the strongest in grade, not the budget option.
	 */
	static ItemTemplate bestEquip(CrystalType desired, Predicate<ItemTemplate> filter)
	{
		CrystalType grade = desired;
		while (grade != null)
		{
			ItemTemplate best = null;
			for (ItemTemplate item : ItemData.getInstance().getAllItems())
			{
				if ((item == null) || !item.isEquipable() || !item.isTradeable() || (item.getReferencePrice() <= 0) || (item.getCrystalType() != grade) || !FakePlayerGearFilter.isPlayerGear(item))
				{
					continue; // skip pet/summon/monster gear that renders as a sack / invisible slot
				}
				if (filter.test(item) && ((best == null) || (item.getReferencePrice() > best.getReferencePrice())))
				{
					best = item;
				}
			}
			if (best != null)
			{
				return best;
			}
			grade = (grade.ordinal() > 0) ? CrystalType.values()[grade.ordinal() - 1] : null;
		}
		return null;
	}

	/** See {@link PhantomCharacterFactory#canEquip}. */
	static boolean canEquip(Player phantom, ItemTemplate t)
	{
		return PhantomCharacterFactory.canEquip(phantom, t);
	}

	/** See {@link PhantomCharacterFactory#equip}. */
	void equip(Player phantom, ItemTemplate template)
	{
		phantomCharacterFactory().equip(phantom, template);
	}

	/** See {@link PhantomCharacterFactory#equip}. */
	Item equip(Player phantom, ItemTemplate template, int enchant)
	{
		return phantomCharacterFactory().equip(phantom, template, enchant);
	}

	/** Highest weapon grade a phantom of this level may wield (aligned with when Expertise is learned). */
	static CrystalType gradeForLevel(int level)
	{
		if (level < 20)
		{
			return CrystalType.NONE;
		}
		if (level < 40)
		{
			return CrystalType.D;
		}
		if (level < 52)
		{
			return CrystalType.C;
		}
		if (level < 61)
		{
			return CrystalType.B;
		}
		if (level < 76)
		{
			return CrystalType.A;
		}
		return CrystalType.S;
	}

	/** See {@link PhantomCharacterFactory#soulshotIdFor}. */
	static int soulshotIdFor(CrystalType grade)
	{
		return PhantomCharacterFactory.soulshotIdFor(grade);
	}

	/** See {@link PhantomCharacterFactory#spiritshotIdFor}. */
	static int spiritshotIdFor(CrystalType grade)
	{
		return PhantomCharacterFactory.spiritshotIdFor(grade);
	}

	/** See {@link PhantomCharacterFactory#blessedSpiritshotIdFor}. */
	static int blessedSpiritshotIdFor(CrystalType grade)
	{
		return PhantomCharacterFactory.blessedSpiritshotIdFor(grade);
	}

	/** See {@link PhantomLivingAdapter#livingShotIdFor}. */
	static int livingShotIdFor(Player phantom, CrystalType grade, boolean magic)
	{
		return PhantomLivingAdapter.livingShotIdFor(phantom, grade, magic);
	}

	/** See {@link PhantomLivingAdapter#livingUseShot}. */
	public void livingUseShot(Player phantom, int rowShotItem)
	{
		phantomLivingAdapter().livingUseShot(phantom, rowShotItem);
	}

	/** See {@link PhantomCharacterFactory#buildGear}. */
	static void buildGear()
	{
		PhantomCharacterFactory.buildGear();
	}

	/** Whether this phantom can make use of Spoil at its level and in its current service. */
	public static boolean canUseSpoil(Player phantom)
	{
		return PhantomSkillFallbackRules.spoilAllowed(phantom.getPlayerClass().getId(), phantom.getLevel(), PhantomPartyManager.getInstance().isRecruit(phantom), roleForClass(phantom.getPlayerClass()) == PartyRole.BOUNTY_HUNTER);
	}

	/** See {@link PhantomCharacterFactory#pruneSpoilAutoUse}. */
	static void pruneSpoilAutoUse(Player phantom)
	{
		PhantomCharacterFactory.pruneSpoilAutoUse(phantom);
	}

	/** See {@link PhantomCharacterFactory#registerAutoSkills}. */
	void registerAutoSkills(Player phantom)
	{
		phantomCharacterFactory().registerAutoSkills(phantom);
	}

	/** See {@link PhantomHunterDriver#enableAutoHunt}. */
	void enableAutoHunt(Player phantom, boolean mage, PhantomData data)
	{
		phantomHunterDriver().enableAutoHunt(phantom, mage, data);
	}

	/** See {@link PhantomHunterDriver#parkHunterPlaystyle}. */
	void parkHunterPlaystyle(Player phantom, PhantomData data)
	{
		phantomHunterDriver().parkHunterPlaystyle(phantom, data);
	}

	/** See {@link PhantomHunterDriver#unparkHunterPlaystyle}. */
	void unparkHunterPlaystyle(Player phantom, PhantomData data)
	{
		phantomHunterDriver().unparkHunterPlaystyle(phantom, data);
	}

	/** See {@link PhantomHunterDriver#playStateFor}. */
	static PhantomPlaystyleEngine.PlayState playStateFor(Player phantom, PhantomData data)
	{
		return PhantomHunterDriver.playStateFor(phantom, data);
	}

	/** See {@link PhantomHunterDriver#tryHunterPlaystyle}. */
	void tryHunterPlaystyle(Player phantom, Creature focus, PhantomData data)
	{
		phantomHunterDriver().tryHunterPlaystyle(phantom, focus, data);
	}

	/** See {@link PhantomHunterDriver#positionHunterRear}. */
	boolean positionHunterRear(Player phantom, PhantomData data, Creature target)
	{
		return phantomHunterDriver().positionHunterRear(phantom, data, target);
	}

	/** See {@link PhantomHunterDriver#keepMeleeAttacking}. */
	void keepMeleeAttacking(Player phantom, Creature focus)
	{
		phantomHunterDriver().keepMeleeAttacking(phantom, focus);
	}

	/** See {@link PhantomHunterDriver#hunterDbg}. */
	void hunterDbg(Player phantom, Creature focus, PhantomData data, String note)
	{
		phantomHunterDriver().hunterDbg(phantom, focus, data, note);
	}

	/** See {@link PhantomHunterDriver#underAttack}. */
	static boolean underAttack(Player phantom)
	{
		return PhantomHunterDriver.underAttack(phantom);
	}

	/** Despawns and forgets every phantom (also deletes their DB rows). */
	public int clear()
	{
		int removed = 0;
		for (PhantomData data : new ArrayList<>(_phantoms.values()))
		{
			despawn(data);
			removed++;
		}
		_phantoms.clear();
		for (Population population : _populations)
		{
			population.active = false;
			population.emptySince = 0;
		}
		return removed;
	}

	/**
	 * Stops the auto-hunt, removes the phantom from the world, forgets it, and - for an ordinary (ephemeral)
	 * phantom - deletes its character row. The row must go for those because phantoms are spawned/despawned on
	 * demand - without deleting it every zone visit would leak an orphan {@code phantom}-account character.
	 * <p>
	 * A persisted regular ({@code account_name='phantom_regular'}) is the opposite: its row is the whole point
	 * (stable charId across reboots for the future friend tier), so it is stored and kept instead - only its
	 * live world/AutoPlay state is torn down.
	 */
	void despawn(PhantomData data)
	{
		final int objectId = data.player.getObjectId();
		PhantomEncounterRules.clearHostile(objectId);
		// FPC-113: a phantom leaving the world must not leave its duel challenge open for the player to accept late.
		// (A duel already running cancels itself on the stock side once this phantom is offline.)
		if (data.duelPhase == DUEL_ASKED)
		{
			releaseDuelRequest(data.player, resolvePvpTarget(data));
		}
		if (data.companion)
		{
			despawnCompanion(data); // a real player's own character: saved, never deleted
			return;
		}
		if (data.autopilot)
		{
			stopAutopilot(data.player); // a real player's own character on autopilot: handed back, never removed or deleted
			return;
		}
		// isRegular (not a raw account check) so a phantom promoted THIS session - whose final in-memory
		// account still reads 'phantom' - is recognized and its row kept too.
		final boolean persistent = isRegular(data.player) || data.olympian;
		// Return any engine-parked offensive skills to AutoUse before the phantom leaves, so a persistent regular
		// that respawns (or is reused) does not come back with an emptied AutoUse. No-op for an unparked phantom.
		unparkHunterPlaystyle(data.player, data);
		// Drop any bot-clan membership BEFORE storeMe() so a persistent regular's saved character row keeps clanid 0
		// (bot-clan membership is runtime-only and rebuilt each spawn, never written to the characters table).
		BotClanManager.getInstance().detach(data.player);
		try
		{
			AutoPlayTaskManager.getInstance().stopAutoPlay(data.player);
			AutoUseTaskManager.getInstance().stopAutoUseTask(data.player);
			if (persistent)
			{
				data.player.storeMe();
			}
			data.player.deleteMe();
		}
		catch (Exception e)
		{
			LOGGER.warning(getClass().getSimpleName() + ": Failed to despawn phantom " + objectId + ": " + e.getMessage());
			if (PhantomEncounterRules.isEncounterActor(objectId))
			{
				return; // Keep protection and tracking so an encounter tick can retry world removal.
			}
		}
		_phantoms.remove(objectId);
		PhantomEncounterRules.unregisterActor(objectId);
		_promoted.remove(objectId); // the DB row now carries the regular account; the live-instance bridge is done
		if (persistent)
		{
			return; // keep the row - this regular respawns into the same character next time
		}
		try
		{
			GameClient.deleteCharByObjId(objectId);
		}
		catch (Exception e)
		{
			LOGGER.warning(getClass().getSimpleName() + ": Failed to delete phantom row " + objectId + ": " + e.getMessage());
		}
	}

	/** See {@link PhantomPopulationLoader#sweepOrphanedPhantoms}. */
	void sweepOrphanedPhantoms()
	{
		phantomPopulationLoader().sweepOrphanedPhantoms();
	}

	public int getCount()
	{
		return _phantoms.size();
	}

	// ===== Buddy support API (called by PhantomBuddyManager) =====

	/** See {@link PhantomFriends#setBuddyEngaged}. */
	public boolean setBuddyEngaged(Player buddy, boolean engaged)
	{
		return phantomFriends().setBuddyEngaged(buddy, engaged);
	}

	/** See {@link PhantomFriends#isBuddy}. */
	public boolean isBuddy(Player player)
	{
		return phantomFriends().isBuddy(player);
	}

	/** See {@link PhantomFriends#despawnBuddy}. */
	public void despawnBuddy(Player buddy)
	{
		phantomFriends().despawnBuddy(buddy);
	}

	// ===== Recruited party-member API (called by PhantomPartyManager / RequestJoinParty) =====

	/** See {@link PhantomCharacterFactory#spawnPartyMember}. */
	public Player spawnPartyMember(Location location, int level, PartyRole role, int overrideClassId)
	{
		return phantomCharacterFactory().spawnPartyMember(location, level, role, overrideClassId);
	}

	/** See {@link PhantomCharacterFactory#spawnPartyMember}. */
	public Player spawnPartyMember(Location location, int level, PartyRole role, int overrideClassId, Race requestedRace)
	{
		return phantomCharacterFactory().spawnPartyMember(location, level, role, overrideClassId, requestedRace);
	}

	/** See {@link PhantomCharacterFactory#createPartyMember}. */
	Player createPartyMember(PlayerTemplate template, String name, PlayerAppearance appearance, Location spawnLocation, int level, PartyRole role, FakePlayerAppearance look)
	{
		return phantomCharacterFactory().createPartyMember(template, name, appearance, spawnLocation, level, role, look);
	}

	/** See {@link PhantomCharacterFactory#spawnPartyMemberAs}. */
	public Player spawnPartyMemberAs(FakePlayerAppearance look, Location location, int heading)
	{
		return phantomCharacterFactory().spawnPartyMemberAs(look, location, heading);
	}

	/** @return {@code true} if the player is a live recruited party member managed by PhantomPartyManager. */
	public boolean isRecruit(Player player)
	{
		final PhantomData data = (player == null) ? null : _phantoms.get(player.getObjectId());
		return (data != null) && data.recruited;
	}

	public void setRecruitHunting(Player member, boolean hunting)
	{
		setRecruitHunting(member, hunting, Collections.emptyList());
	}

	/**
	 * Toggles a recruited member's "free hunt" mode. ON starts the native AutoPlay scanner (the member grabs
	 * its own nearby mobs); OFF stops it so the party manager's assist (focus the leader's target) takes over.
	 */
	public void setRecruitHunting(Player member, boolean hunting, List<Skill> autoUseSkills)
	{
		final PhantomData data = (member == null) ? null : _phantoms.get(member.getObjectId());
		if ((data == null) || !data.recruited)
		{
			return;
		}
		if (hunting)
		{
			final AutoPlaySettingsHolder settings = member.getAutoPlaySettings();
			settings.setNextTargetMode(TARGET_MODE_MONSTER);
			settings.setShortRange(false);
			settings.setRespectfulHunting(true);
			settings.setPickup(false); // no native AutoPlay pickup: PhantomPartyManager collects drops itself (FakePlayerPartyPickup)
			settings.setOwnTargetScan(true); // a recruit in free-hunt mode picks its own targets (a living bot's hunter pick does not run for recruits)
			final AutoUseSettingsHolder autoUseSettings = member.getAutoUseSettings();
			autoUseSkills.forEach(skill ->
			{
				final List<Integer> autoSkills = autoUseSettings.getAutoSkills();
				if (!autoSkills.contains(skill.getId()))
				{
					autoSkills.add(skill.getId());
				}
			});
			AutoPlayTaskManager.getInstance().startAutoPlay(member); // also sets isAutoPlaying(true)
		}
		else
		{
			// Back to assist: stop the scanner but KEEP the auto-playing flag so AutoUse still casts the member's
			// skills on the target PhantomPartyManager assigns (stopAutoPlay clears the flag, so re-set it).
			AutoPlayTaskManager.getInstance().stopAutoPlay(member);
			member.setAutoPlaying(true);
		}
	}

	/** See {@link PhantomFriends#adoptFriendForParty}. */
	public PartyRole adoptFriendForParty(Player friend)
	{
		return phantomFriends().adoptFriendForParty(friend);
	}

	/** See {@link PhantomLivingAdapter#adoptLivingForParty}. */
	public PartyRole adoptLivingForParty(Player bot)
	{
		return phantomLivingAdapter().adoptLivingForParty(bot);
	}

	/** See {@link PhantomLivingAdapter#isLivingRecruit}. */
	public boolean isLivingRecruit(Player player)
	{
		return phantomLivingAdapter().isLivingRecruit(player);
	}

	/** See {@link PhantomFriends#addCompanion}. */
	public boolean addCompanion(Player owner, Player companion, Location location, Runnable onLeave)
	{
		return phantomFriends().addCompanion(owner, companion, location, onLeave);
	}

	/**
	 * @param accountName a character's account name
	 * @return {@code true} if the account is one of the bot accounts (ephemeral phantoms, persistent regulars, Olympiad
	 *         nobles), whose characters belong to this manager and must never be summoned as a companion
	 */
	public static boolean isBotAccount(String accountName)
	{
		return ACCOUNT_NAME.equals(accountName) || ACCOUNT_NAME_REGULAR.equals(accountName) || ACCOUNT_NAME_NOBLE.equals(accountName);
	}

	/** @return {@code true} if the phantom's auto-hunt is paused because no real player is near */
	public boolean isDormant(Player player)
	{
		final PhantomData data = (player == null) ? null : _phantoms.get(player.getObjectId());
		return (data != null) && data.dormant;
	}

	/** Cold sim 4.0 (ColdModel 4): living bots buy their summoning crystals in town, so nobody tops them up and their stock goes with them hot and cold. */
	private static volatile boolean _livingBuysCrystals;
	/** Cold sim 4.0: where a living bot rests (its spot's rest point), or null to rest where it stands; set by the Living Population module. */
	private static volatile java.util.function.Function<Player, Location> _livingRestPoint;
	/** The monster types a living bot hunts first (its class quest's hunt), set by Living Population; null or empty for none. */
	static volatile java.util.function.Function<Player, java.util.Set<Integer>> _livingPrefer;

	/**
	 * @param lookup the monster types a living bot hunts first, or null for none
	 */
	public static void setLivingPrefer(java.util.function.Function<Player, java.util.Set<Integer>> lookup)
	{
		_livingPrefer = lookup;
	}
	/** A bot this close to its rest point has arrived. */
	private static final int REST_POINT_ARRIVE = 150;
	/** A bot that cannot reach its rest point in this long sits where it stands (the handoff's stuck watchdog, HotColdHandoff.STUCK_MS). */
	private static final long REST_WALK_GIVE_UP_MS = 30_000L;

	static volatile java.util.Map<Integer, Integer> _reagents; // reagent item -> the most one cast consumes

	/**
	 * @return the reagents player skills consume (each class tree's active skills' itemConsumeId: Spirit Ore, Cursed Bone,
	 *         Soul Ore and the like), not the summoning crystals ({@link PhantomServitorRules#CRYSTAL_ITEMS}); read once from the skill trees
	 */
	public static java.util.Set<Integer> reagentItems()
	{
		return reagentNeeds().keySet();
	}

	/**
	 * @param itemId a reagent
	 * @return the most of it one cast of any player skill consumes (a stack below this cannot pay for every skill using it), 0 for no reagent
	 */
	public static int reagentNeed(int itemId)
	{
		return reagentNeeds().getOrDefault(itemId, 0);
	}

	/** See {@link PhantomCharacterFactory#reagentNeeds}. */
	static java.util.Map<Integer, Integer> reagentNeeds()
	{
		return PhantomCharacterFactory.reagentNeeds();
	}

	/** @param lookup where a living bot rests, or null to turn rest points off */
	public static void setLivingRestPoint(java.util.function.Function<Player, Location> lookup)
	{
		_livingRestPoint = lookup;
	}

	/** @param on whether living bots buy their summoning crystals (cold sim 4.0), so no free crystals are given to them */
	public static void setLivingBuysCrystals(boolean on)
	{
		_livingBuysCrystals = on;
	}

	/** @return whether living bots buy their summoning crystals (cold sim 4.0) */
	public static boolean livingBuysCrystals()
	{
		return _livingBuysCrystals;
	}

	/** See {@link PhantomLivingAdapter#giveLivingCrystals}. */
	public void giveLivingCrystals(Player phantom, Map<Integer, Long> crystals)
	{
		phantomLivingAdapter().giveLivingCrystals(phantom, crystals);
	}

	/** See {@link PhantomLivingAdapter#captureLivingCrystals}. */
	public Map<Integer, Long> captureLivingCrystals(Player phantom)
	{
		return phantomLivingAdapter().captureLivingCrystals(phantom);
	}

	/** See {@link PhantomLivingAdapter#livingBotIdOf}. */
	public long livingBotIdOf(Player player)
	{
		return phantomLivingAdapter().livingBotIdOf(player);
	}

	/** See {@link PhantomLivingAdapter#isLivingPopulation}. */
	public boolean isLivingPopulation(Player player)
	{
		return phantomLivingAdapter().isLivingPopulation(player);
	}

	/** See {@link PhantomFriends#isCompanion}. */
	public boolean isCompanion(Player player)
	{
		return phantomFriends().isCompanion(player);
	}

	/** See {@link PhantomFriends#startAutopilot}. */
	public boolean startAutopilot(Player player)
	{
		return phantomFriends().startAutopilot(player);
	}

	/** See {@link PhantomFriends#stopAutopilot}. */
	public boolean stopAutopilot(Player player)
	{
		return phantomFriends().stopAutopilot(player);
	}

	/** See {@link PhantomFriends#setAutopilotLiving}. */
	public boolean setAutopilotLiving(Player player, long botId)
	{
		return phantomFriends().setAutopilotLiving(player, botId);
	}

	/** See {@link PhantomFriends#isAutopilot}. */
	public boolean isAutopilot(Player player)
	{
		return phantomFriends().isAutopilot(player);
	}

	/** See {@link PhantomFriends#autopilotPartyWait}. */
	String autopilotPartyWait(PhantomData data)
	{
		return phantomFriends().autopilotPartyWait(data);
	}

	/** See {@link PhantomFriends#autopilotStatus}. */
	public String autopilotStatus(Player player)
	{
		return phantomFriends().autopilotStatus(player);
	}

	/** See {@link PhantomCharacterFactory#armCompanionSupplies}. */
	static void armCompanionSupplies(Player companion, boolean mage)
	{
		PhantomCharacterFactory.armCompanionSupplies(companion, mage);
	}

	/** See {@link PhantomFriends#despawnCompanion}. */
	void despawnCompanion(PhantomData data)
	{
		phantomFriends().despawnCompanion(data);
	}

	/** Despawns a recruited member (party disbanded / owner gone / grace elapsed / member dead). */
	public void despawnRecruit(Player member)
	{
		final PhantomData data = (member == null) ? null : _phantoms.get(member.getObjectId());
		if ((data != null) && data.recruited && (data.livingBotId != 0))
		{
			// A Living Population bot is never despawned or deleted here: it goes back to its own life, which the module
			// picks up on its next step (idle until then, so no hunter tick grabs it first).
			data.recruited = false;
			AutoPlayTaskManager.getInstance().stopAutoPlay(member);
			AutoUseTaskManager.getInstance().stopAutoUseTask(member);
			data.livingIdle = false;
			setLivingIdle(member, true);
			return;
		}
		if ((data != null) && data.recruited)
		{
			AutoPlayTaskManager.getInstance().stopAutoPlay(member);
			AutoUseTaskManager.getInstance().stopAutoUseTask(member);
			despawn(data);
		}
	}

	/** See {@link PhantomCharacterFactory#outfitSupport}. */
	void outfitSupport(Player phantom, int level, PartyRole role)
	{
		phantomCharacterFactory().outfitSupport(phantom, level, role);
	}

	/** See {@link PhantomCharacterFactory#outfitCombat}. */
	void outfitCombat(Player phantom, int level, PartyRole role)
	{
		phantomCharacterFactory().outfitCombat(phantom, level, role);
	}

	/** See {@link PhantomCharacterFactory#findArrow}. */
	static ItemTemplate findArrow(CrystalType desired)
	{
		return PhantomCharacterFactory.findArrow(desired);
	}

	synchronized void startSupervising()
	{
		if (_supervising)
		{
			return;
		}
		_supervising = true;
		ThreadPool.scheduleAtFixedRate(this::supervise, SUPERVISE_INTERVAL, SUPERVISE_INTERVAL);
		ThreadPool.scheduleAtFixedRate(this::mageCombat, MAGE_TICK_INTERVAL, MAGE_TICK_INTERVAL);
		ThreadPool.scheduleAtFixedRate(this::assignTargets, DECONFLICT_INTERVAL, DECONFLICT_INTERVAL);
		ThreadPool.scheduleAtFixedRate(this::pvpCombat, PVP_TICK_INTERVAL, PVP_TICK_INTERVAL);
		ThreadPool.scheduleAtFixedRate(this::livingSelfHeal, LIVING_SELF_HEAL_INTERVAL, LIVING_SELF_HEAL_INTERVAL);
		// Phase 2b: detach a watched owner's defense listener when it logs out, so a re-login re-attaches cleanly and
		// nothing leaks. Registered only when PvP is enabled, so a PvP-disabled server adds no logout-path work.
		if (PhantomPvpManager.pvpEnabled())
		{
			Containers.Players().addListener(new ConsumerEventListener(Containers.Players(), EventType.ON_PLAYER_LOGOUT, (OnPlayerLogout event) -> unwatchOwnerForPvp(event.getPlayer().getObjectId()), this));
		}
		LOGGER.info(getClass().getSimpleName() + ": Phantom supervisor started.");
	}

	/** See {@link PhantomHunterDriver#mageCombat}. */
	void mageCombat()
	{
		phantomHunterDriver().mageCombat();
	}

	/** The pet items (ColdLife's, where the cold row keeps them too): what calls a pet, revives it (first found first used) and feeds it. */
	static final List<Integer> LIVING_PET_ITEMS = ColdLife.PET_ITEMS;
	static final List<Integer> LIVING_PET_REVIVE_ITEMS = ColdLife.PET_REVIVE_ITEMS;
	private static final List<Integer> LIVING_PET_FOODS = ColdLife.PET_FOODS;

	/** See {@link PhantomLivingAdapter#livingTendPet}. */
	boolean livingTendPet(Player phantom, PhantomData data, boolean danger)
	{
		return phantomLivingAdapter().livingTendPet(phantom, data, danger);
	}

	/** See {@link PhantomHunterDriver#tendHunterServitor}. */
	boolean tendHunterServitor(Player phantom, PhantomData data, Creature focus)
	{
		return phantomHunterDriver().tendHunterServitor(phantom, data, focus);
	}

	/** See {@link PhantomHunterDriver#positionMage}. */
	void positionMage(Player mage, Creature target)
	{
		phantomHunterDriver().positionMage(mage, target);
	}

	/** See {@link PhantomPvpDriver#pvpCombat}. */
	void pvpCombat()
	{
		phantomPvpDriver().pvpCombat();
	}

	/**
	 * Makes a bot a war fighter of a battle ({@link WarBattles}): the PvP tick drives it from its order until {@link #leaveWarBattle}. A real player's
	 * character never enters. (Builder F.)
	 * @param bot the bot's live character
	 * @param battleId the battle
	 */
	public void enterWarBattle(Player bot, int battleId)
	{
		phantomWarFighter().enter(bot, battleId);
	}

	/** @return whether the character is a war fighter of a battle now (an entry the war fighter loop refused leaves it false) */
	public boolean isWarFighter(Player bot)
	{
		final PhantomData data = (bot == null) ? null : _phantoms.get(bot.getObjectId());
		return (data != null) && (data.warBattleId != 0);
	}

	/** Takes a bot out of its war battle: its party, hunt and life step carry on from where it stands. (Builder F.) */
	public void leaveWarBattle(Player bot)
	{
		phantomWarFighter().leave(bot);
	}

	private final PhantomWarFighter _phantomWarFighter = new PhantomWarFighter(this);

	PhantomWarFighter phantomWarFighter()
	{
		return _phantomWarFighter;
	}

	/** See {@link PhantomPvpDriver#hostilePvpAttacker}. */
	Player hostilePvpAttacker(Player phantom, PhantomData data, long now)
	{
		return phantomPvpDriver().hostilePvpAttacker(phantom, data, now);
	}

	/** See {@link PhantomPvpDriver#attachPvpDamageListener}. */
	void attachPvpDamageListener(Player phantom, PhantomData data)
	{
		phantomPvpDriver().attachPvpDamageListener(phantom, data);
	}

	/** See {@link PhantomPvpDriver#bearerMayAttack}. */
	static boolean bearerMayAttack(Player bearer, Player target)
	{
		return PhantomPvpDriver.bearerMayAttack(bearer, target);
	}

	static final String[] SPOT_WARN_LINES =
	{
		"hey, this is my spot",
		"you could hunt somewhere else, you know",
		"mind giving me some room?",
		"that was my mob",
		"seriously, find your own mobs",
		"you're crowding me"
	};
	static final String[] SPOT_ULTIMATUM_LINES =
	{
		"that's it, get out of my spot or fight me",
		"last warning. leave, or we settle it",
		"i'm done asking. move it",
		"you want this spot? come and take it"
	};

	/** See {@link PhantomHunterDriver#resetSpotEngagement}. */
	static void resetSpotEngagement(PhantomData data)
	{
		PhantomHunterDriver.resetSpotEngagement(data);
	}

	/** See {@link PhantomHunterDriver#setClaimedMob}. */
	static void setClaimedMob(PhantomData data, int objectId)
	{
		PhantomHunterDriver.setClaimedMob(data, objectId);
	}

	/** Remember a real hunter hit only while the monster is still uncontested. Native totals have no hit order. */
	void observeSpotEngagement(PhantomData data, Monster monster, long now)
	{
		synchronized (data)
		{
			resetSpotEngagement(data);
			if (!PhantomPvpManager.pvpEnabled() || !FakePlayersConfig.PHANTOM_PVP_SPOT_DEFENSE || (data.claimedOid != monster.getObjectId()))
			{
				return;
			}
			final AggroInfo hunterDamage = monster.getAggroList().get(data.player);
			if ((hunterDamage == null) || (hunterDamage.getDamage() <= 0))
			{
				return;
			}
			for (Map.Entry<Creature, AggroInfo> entry : monster.getAggroList().entrySet())
			{
				if ((entry.getKey() != data.player) && entry.getKey().isPlayer() && !_phantoms.containsKey(entry.getKey().getObjectId()) && (entry.getValue().getDamage() > 0))
				{
					return; // a player hit first, or both first appeared together: do not infer theft
				}
			}
			data.spotEngagedMonster = monster;
			data.spotEngagedDamage = hunterDamage;
			data.spotEngagedAt = now;
		}
	}

	/** See {@link PhantomHunterDriver#resetSpotObservation}. */
	static void resetSpotObservation(PhantomData data)
	{
		PhantomHunterDriver.resetSpotObservation(data);
	}

	/** See {@link PhantomHunterDriver#clearSpotDefenseState}. */
	static void clearSpotDefenseState(PhantomData data)
	{
		PhantomHunterDriver.clearSpotDefenseState(data);
	}

	/** A player took a mob this hunter had claimed: that adds to the hunter's annoyance with them. */
	void noteKillSteal(PhantomData data, Monster monster, long now)
	{
		synchronized (data)
		{
			noteKillStealLocked(data, monster, now);
		}
	}

	/** See {@link PhantomHunterDriver#noteKillStealLocked}. */
	void noteKillStealLocked(PhantomData data, Monster monster, long now)
	{
		phantomHunterDriver().noteKillStealLocked(data, monster, now);
	}

	/**
	 * @return whether this is a bot-vs-bot spot dispute (SpotDisputes in the module.ini): both are living population bots, not a real player's autopilot or
	 *         companion (those have no positive bot id), and the other bot is not in a party with a real player
	 */
	private boolean botOnBotSpot(Player phantom, Player p)
	{
		return LivingPopulationManager.getInstance().spotDisputesOn() && (livingBotIdOf(phantom) > 0) && (livingBotIdOf(p) > 0) && (!phantom.isInParty() || phantom.getParty().getMembers().stream().allMatch(m -> livingBotIdOf(m) > 0)) && (!p.isInParty() || p.getParty().getMembers().stream().allMatch(m -> livingBotIdOf(m) > 0));
	}

	/** @return whether this real player is out hunting where the hunter could be annoyed by it. */
	boolean spotOffender(Player phantom, Player p, long now)
	{
		if ((_phantoms.containsKey(p.getObjectId()) && !botOnBotSpot(phantom, p)) || p.isInOfflineMode() || p.isDead() || phantom.isInsideZone(ZoneId.PEACE) || phantom.isInsideZone(ZoneId.NO_PVP) || p.isInsideZone(ZoneId.PEACE) || p.isInsideZone(ZoneId.NO_PVP))
		{
			return false;
		}
		if (!validPvpOpponent(phantom, p) || sameClanOrAlly(phantom, p) || p.isNewbie() || (phantom.isInParty() && (phantom.getParty() == p.getParty())) || phantom.isInDuel() || p.isInDuel() || phantom.isInOlympiadMode() || p.isInOlympiadMode() || phantom.isOnEvent() || p.isOnEvent() || p.inObserverMode() || p.isGM() || (phantom.getInstanceId() != 0) || (p.getInstanceId() != 0))
		{
			return false;
		}
		if (!PhantomPvpManager.mayInitiateByLevel(phantom.getLevel(), p.getLevel(), FakePlayersConfig.PHANTOM_PVP_MAX_LEVEL_GAP_ABOVE_PLAYER))
		{
			return false;
		}
		final Long until = _pvpVictimCooldownUntil.get(p.getObjectId());
		return (until == null) || (now >= until);
	}

	/** See {@link PhantomHunterDriver#spotDefense}. */
	void spotDefense(Player phantom, PhantomData data, long now)
	{
		phantomHunterDriver().spotDefense(phantom, data, now);
	}

	/** See {@link PhantomPvpDriver#requestLivingWarFight}. */
	public void requestLivingWarFight(Player phantom, boolean playersAllowed, java.util.function.Consumer<Player> fights)
	{
		phantomPvpDriver().requestLivingWarFight(phantom, playersAllowed, fights);
	}

	/** See {@link PhantomPvpDriver#requestLivingStrike}. */
	public void requestLivingStrike(Player phantom, boolean againstPlayers, java.util.function.Consumer<Player> attacked)
	{
		phantomPvpDriver().requestLivingStrike(phantom, againstPlayers, attacked);
	}

	/** See {@link PhantomPvpDriver#livingTrainReaction}. */
	boolean livingTrainReaction(Player phantom, PhantomData data, long now)
	{
		return phantomPvpDriver().livingTrainReaction(phantom, data, now);
	}

	/** See {@link PhantomPvpDriver#livingRetreat}. */
	boolean livingRetreat(Player phantom, PhantomData data, long now)
	{
		return phantomPvpDriver().livingRetreat(phantom, data, now);
	}

	/** See {@link PhantomPvpDriver#livingRestAway}. */
	boolean livingRestAway(Player phantom, PhantomData data, long now)
	{
		return phantomPvpDriver().livingRestAway(phantom, data, now);
	}

	/** See {@link PhantomPvpDriver#livingMayRun}. */
	boolean livingMayRun(Player phantom)
	{
		return phantomPvpDriver().livingMayRun(phantom);
	}

	/** See {@link PhantomPvpDriver#takeLivingNote}. */
	public String takeLivingNote(Player phantom)
	{
		return phantomPvpDriver().takeLivingNote(phantom);
	}

	/** See {@link PhantomPvpDriver#takeLivingTrainEscape}. */
	public boolean takeLivingTrainEscape(Player phantom)
	{
		return phantomPvpDriver().takeLivingTrainEscape(phantom);
	}

	/** See {@link PhantomPvpDriver#withinDefendRange}. */
	public boolean withinDefendRange(Player defender, Player victim, long now)
	{
		return phantomPvpDriver().withinDefendRange(defender, victim, now);
	}

	/** See {@link PhantomPvpDriver#isRealPlayer}. */
	public boolean isRealPlayer(Player p)
	{
		return phantomPvpDriver().isRealPlayer(p);
	}

	/** See {@link PhantomPvpDriver#validPvpOpponent}. */
	public boolean validPvpOpponent(Player phantom, Player target)
	{
		return phantomPvpDriver().validPvpOpponent(phantom, target);
	}

	/** See {@link PhantomPvpDriver#sameClanOrAlly}. */
	public static boolean sameClanOrAlly(Player phantom, Player other)
	{
		return PhantomPvpDriver.sameClanOrAlly(phantom, other);
	}

	// ---------------------------------------------------------------------
	// Phase 2b support: party / clan defense. PhantomPartyManager owns the "who defends whom" decision (it knows the
	// party, owner, and raid state); these entry points expose the shared PvP mechanics it drives.
	// ---------------------------------------------------------------------

	/** See {@link PhantomPvpDriver#watchOwnerForPvp}. */
	public void watchOwnerForPvp(Player owner)
	{
		phantomPvpDriver().watchOwnerForPvp(owner);
	}

	/** See {@link PhantomPvpDriver#unwatchOwnerForPvp}. */
	void unwatchOwnerForPvp(int ownerObjectId)
	{
		phantomPvpDriver().unwatchOwnerForPvp(ownerObjectId);
	}

	/** See {@link PhantomPvpDriver#recentPvpAttackerOid}. */
	public int recentPvpAttackerOid(Player victim, long now)
	{
		return phantomPvpDriver().recentPvpAttackerOid(victim, now);
	}

	/** See {@link PhantomPvpDriver#recentlyAttackedVictimOids}. */
	public Set<Integer> recentlyAttackedVictimOids()
	{
		return phantomPvpDriver().recentlyAttackedVictimOids();
	}

	/** See {@link PhantomPvpDriver#isPvpEngaged}. */
	public boolean isPvpEngaged(Player phantom)
	{
		return phantomPvpDriver().isPvpEngaged(phantom);
	}

	/** See {@link PhantomPvpDriver#startPvpDefense}. */
	public void startPvpDefense(Player memberPhantom, Player attacker)
	{
		phantomPvpDriver().startPvpDefense(memberPhantom, attacker);
	}

	/** See {@link PhantomPvpDriver#claimEngagement}. */
	static boolean claimEngagement(PhantomData data, int opponentOid, long until, int duelPhase)
	{
		return PhantomPvpDriver.claimEngagement(data, opponentOid, until, duelPhase);
	}

	// ---------------------------------------------------------------------
	// Encounter engine: an actor exists only to fight one player once. Generic: a module (through ModuleEncounters)
	// decides when to send one, how strong it is, and what a win is worth.
	// ---------------------------------------------------------------------

	/**
	 * Spawns one encounter actor: a fully geared recruit-style phantom outside any party, already pointed at {@code victim}.
	 * @param group the encounter this actor belongs to (shared by all its actors; carries the style and the listener)
	 * @param enchant the enchant on its weapon and armor
	 * @param fixedName the actor's name, or {@code null} for a random one
	 * @return the actor, or {@code null} if it could not be spawned
	 */
	public Player spawnEncounterActor(Player victim, Location where, int level, PartyRole role, int enchant, PhantomEncounterRules.EncounterGroup group, String fixedName)
	{
		return spawnEncounterActor(victim, where, level, role, enchant, group, fixedName, 0, 0, false, false);
	}

	public Player spawnEncounterActor(Player victim, Location where, int level, PartyRole role, int enchant, PhantomEncounterRules.EncounterGroup group, String fixedName, int classId)
	{
		return spawnEncounterActor(victim, where, level, role, enchant, group, fixedName, classId, 0, false, false);
	}

	/**
	 * As above, but pinned to one class. {@code classId} is resolved for the actor's level like any named recruit
	 * (a Titan below the third-class level comes as the Destroyer or earlier); 0 or less keeps the role's random class.
	 */
	public synchronized Player spawnEncounterActor(Player victim, Location where, int level, PartyRole role, int enchant, PhantomEncounterRules.EncounterGroup group, String fixedName, int classId, int escapeChance, boolean escapeOnRout, boolean cpPotions)
	{
		if (!PhantomPvpManager.pvpEnabled() || (victim == null) || (where == null) || (group == null))
		{
			return null;
		}
		final Player actor;
		ENCOUNTER_ENCHANT.set(enchant);
		ENCOUNTER_NAME.set(fixedName);
		try
		{
			actor = spawnPartyMember(where, level, role, Math.max(0, classId), null);
		}
		finally
		{
			ENCOUNTER_ENCHANT.remove();
			ENCOUNTER_NAME.remove();
		}
		if (actor == null)
		{
			return null;
		}
		final PhantomData data = _phantoms.get(actor.getObjectId());
		if (data == null)
		{
			return actor;
		}
		final long now = System.currentTimeMillis();
		data.encounterGroup = group;
		data.encounterVictimOid = victim.getObjectId();
		data.encounterPhase = ENC_APPROACH;
		data.encounterDeadline = 0;
		data.encounterPreparing = true;
		data.encounterLastMoveAt = now;
		data.encounterLastX = victim.getX();
		data.encounterLastY = victim.getY();
		data.encounterPrepUntil = now + ENC_PREP_MS;
		data.encounterCpPotions = cpPotions;
		stockEncounterPotions(actor, cpPotions);
		if (escapeChance > 0)
		{
			actor.getInventory().addItem(ItemProcessType.REWARD, ENC_ESCAPE_SCROLL_ID, 1, actor, null);
			data.encounterEscapeChance = Math.min(100, escapeChance);
			data.encounterEscapeOnRout = escapeOnRout;
		}
		group.actorSpawned();
		data.encounterActor = true; // last: the pvp tick treats it as an encounter actor from here on
		return actor;
	}

	// Runs on every disabled tick, including actors finishing a spawn during the config reload.
	// Share the spawn lock so cleanup never tears down a partially configured actor.
	synchronized void removeDisabledEncounters()
	{
		for (PhantomData data : _phantoms.values())
		{
			if (!data.encounterActor && !PhantomEncounterRules.isEncounterActor(data.player.getObjectId()))
			{
				continue;
			}
			PhantomEncounterRules.clearHostile(data.player.getObjectId());
			try
			{
				despawnRecruit(data.player);
			}
			catch (Exception e)
			{
				LOGGER.warning(getClass().getSimpleName() + ": Failed to remove disabled encounter actor " + data.player.getObjectId() + ": " + e.getMessage());
			}
		}
	}

	/** See {@link PhantomEventDriver#stockEncounterPotions}. */
	static void stockEncounterPotions(Player actor, boolean cpPotions)
	{
		PhantomEventDriver.stockEncounterPotions(actor, cpPotions);
	}

	/**
	 * Before the fight: a summoner calls its servitor (and gives it the same buffs a spawned phantom gets, plus its
	 * shields), then everyone casts its class self-buffs. One new cast per tick, each skill tried once, for at most
	 * {@link #ENC_PREP_MS} from the spawn. A cast already in progress can finish after that budget.
	 * @return {@code true} while it is busy with this
	 */
	boolean prepareEncounterActor(Player phantom, PhantomData data, long now)
	{
		if (phantom.isDead())
		{
			return false;
		}
		if (phantom.isCastingNow())
		{
			return true;
		}
		prepareEncounterPet(phantom, data);
		if (now >= data.encounterPrepUntil)
		{
			return false;
		}
		if (!PhantomPartyManager.readyToCast(phantom))
		{
			return true; // standing up
		}
		if (phantom.getPlayerClass().isSummoner())
		{
			final Summon pet = phantom.getSummon();
			if (pet == null)
			{
				PhantomPartyManager.stockServitorCrystals(phantom);
				final int summonId = PhantomServitorRules.pickSummon(id -> PhantomPartyManager.canCastSupportSkill(phantom, phantom.getKnownSkill(id), phantom));
				if ((summonId != 0) && data.encounterPrepDone.add(-summonId))
				{
					phantom.setTarget(phantom);
					phantom.doCast(phantom.getKnownSkill(summonId));
					return true;
				}
			}
			else if (pet.isServitor() && !pet.isDead())
			{
				for (int buffId : PhantomServitorRules.SERVITOR_BUFFS)
				{
					final Skill buff = phantom.getKnownSkill(buffId);
					if ((buff != null) && PhantomPartyManager.servitorBuffLands(pet, buff) && PhantomPartyManager.canCastSupportSkill(phantom, buff, pet) && data.encounterPrepDone.add(buffId))
					{
						phantom.setTarget(pet);
						phantom.doCast(buff);
						return true;
					}
				}
			}
		}
		for (int id : PhantomEncounterBuffs.forClass(phantom.getPlayerClass().getId()))
		{
			final Skill skill = phantom.getKnownSkill(id);
			if ((skill != null) && !phantom.isAffectedBySkill(id) && PhantomPartyManager.canCastSupportSkill(phantom, skill, phantom) && data.encounterPrepDone.add(id))
			{
				phantom.setTarget(phantom);
				phantom.doCast(skill);
				return true;
			}
		}
		return false;
	}

	/** See {@link PhantomEventDriver#prepareEncounterPet}. */
	static void prepareEncounterPet(Player phantom, PhantomData data)
	{
		PhantomEventDriver.prepareEncounterPet(phantom, data);
	}

	/** See {@link PhantomEventDriver#stopEncounterCombat}. */
	static void stopEncounterCombat(Player phantom)
	{
		PhantomEventDriver.stopEncounterCombat(phantom);
	}

	/** Recheck the exact encounter pair and native owner target gate before forcing a pet skill. */
	static boolean encounterPetAttackAllowed(Player phantom, PhantomData data, Player target)
	{
		return (target != null) && !phantom.isDead() && !target.isDead() && data.encounterActor && FakePlayersConfig.PHANTOM_PVP_ENABLED //
			&& (data.encounterPhase == ENC_FIGHT) && (data.encounterEndAt == 0) //
			&& PhantomEncounterRules.isHostile(phantom.getObjectId(), target.getObjectId()) //
			&& (phantom.getInstanceId() == 0) && (target.getInstanceId() == 0) //
			&& !phantom.isInDuel() && !target.isInDuel() && !phantom.isInOlympiadMode() && !target.isInOlympiadMode() //
			&& !phantom.isOnEvent() && !target.isOnEvent() && !target.inObserverMode() //
			&& !phantom.isInsideZone(ZoneId.PEACE) && !phantom.isInsideZone(ZoneId.NO_PVP) //
			&& !target.isInsideZone(ZoneId.PEACE) && !target.isInsideZone(ZoneId.NO_PVP) && target.isAutoAttackable(phantom);
	}

	/** See {@link PhantomEventDriver#commandEncounterPet}. */
	static void commandEncounterPet(Player phantom, PhantomData data, Player target)
	{
		PhantomEventDriver.commandEncounterPet(phantom, data, target);
	}

	/** See {@link PhantomEventDriver#commandPetAttack}. */
	static void commandPetAttack(Player phantom, PhantomData data, Creature target, boolean forceUse)
	{
		PhantomEventDriver.commandPetAttack(phantom, data, target, forceUse);
	}

	// ---------------------------------------------------------------------
	// Team fighters (ModuleTeams): geared phantoms that fight the other team of a module's event.
	// ---------------------------------------------------------------------

	static final int TEAM_SIGHT_RANGE = 2500;
	static final int TEAM_LOSE_RANGE = 3000;
	static final long TEAM_RETARGET_MS = 2_000L;
	static final int TEAM_RALLY_RADIUS = 350;

	/**
	 * Makes a geared phantom on a team of a module's event. It buffs, then hunts the nearest living enemy of the other
	 * team using the same class combat as every phantom, and walks to {@code rally} when none is in sight. It never
	 * flees, and the server's own event rules make it and its enemies strikeable by each other and not by its team.
	 * @param team the side it fights for
	 * @param where where it appears
	 * @param rally where it heads when no enemy is in sight, or {@code null} to stay put
	 * @param enchant the +level on its weapon and armor
	 * @param fixedName its name, or {@code null} for a random one
	 * @param classId a class to pin it to, or 0 or less for any class of the role
	 * @return the fighter, or {@code null} if it could not be spawned
	 */
	public Player spawnTeamFighter(Team team, Location where, Location rally, int level, PartyRole role, int enchant, String fixedName, int classId)
	{
		return spawnTeamFighter(team, false, where, rally, level, role, enchant, fixedName, classId);
	}

	/**
	 * Like {@link #spawnTeamFighter(Team, Location, Location, int, PartyRole, int, String, int)}, but with {@code solo}
	 * the fighter is on no team and fights every other solo event player (a free-for-all).
	 */
	public synchronized Player spawnTeamFighter(Team team, boolean solo, Location where, Location rally, int level, PartyRole role, int enchant, String fixedName, int classId)
	{
		if (!FakePlayersConfig.FAKE_PLAYERS_ENABLED || !PhantomPvpManager.pvpEnabled() || (team == null) || (!solo && (team == Team.NONE)) || (where == null) || (role == null)) // FPC-258
		{
			return null;
		}
		final Player fighter;
		ENCOUNTER_ENCHANT.set(enchant);
		ENCOUNTER_NAME.set(fixedName);
		try
		{
			fighter = spawnPartyMember(where, level, role, Math.max(0, classId), null);
		}
		finally
		{
			ENCOUNTER_ENCHANT.remove();
			ENCOUNTER_NAME.remove();
		}
		if (fighter == null)
		{
			return null;
		}
		final PhantomData data = _phantoms.get(fighter.getObjectId());
		if (data == null)
		{
			return fighter;
		}
		data.teamRally = rally;
		data.teamHold = true; // a module releases it when its event starts
		data.encounterCpPotions = true;
		data.encounterPrepUntil = System.currentTimeMillis() + ENC_PREP_MS;
		stockEncounterPotions(fighter, true);
		fighter.setTeam(solo ? Team.NONE : team);
		fighter.setOnEvent(true);
		fighter.setOnSoloEvent(solo);
		fighter.setInvul(true);
		fighter.setImmobilized(true);
		data.teamFighter = true; // last: the pvp tick treats it as a team fighter from here on
		return fighter;
	}

	/** See {@link PhantomEventDriver#isTeamFighter}. */
	public boolean isTeamFighter(Player player)
	{
		return phantomEventDriver().isTeamFighter(player);
	}

	/** See {@link PhantomEventDriver#holdTeamFighter}. */
	public void holdTeamFighter(Player fighter, boolean hold)
	{
		phantomEventDriver().holdTeamFighter(fighter, hold);
	}

	/** See {@link PhantomEventDriver#setTeamRally}. */
	public void setTeamRally(Player fighter, Location rally)
	{
		phantomEventDriver().setTeamRally(fighter, rally);
	}

	/** See {@link PhantomEventDriver#reviveTeamFighter}. */
	public void reviveTeamFighter(Player fighter, Location where)
	{
		phantomEventDriver().reviveTeamFighter(fighter, where);
	}

	/** See {@link PhantomEventDriver#discardTeamFighter}. */
	public void discardTeamFighter(Player fighter)
	{
		phantomEventDriver().discardTeamFighter(fighter);
	}

	/** See {@link PhantomEventDriver#holdDrafted}. */
	public boolean holdDrafted(Player bot)
	{
		return phantomEventDriver().holdDrafted(bot);
	}

	/** See {@link PhantomEventDriver#enlistDrafted}. */
	public boolean enlistDrafted(Player bot, Team team, boolean solo)
	{
		return phantomEventDriver().enlistDrafted(bot, team, solo);
	}

	/** See {@link PhantomEventDriver#isDrafted}. */
	public boolean isDrafted(Player bot)
	{
		return phantomEventDriver().isDrafted(bot);
	}

	/** See {@link PhantomEventDriver#endDraftEvent}. */
	public boolean endDraftEvent(Player bot)
	{
		return phantomEventDriver().endDraftEvent(bot);
	}

	/** See {@link PhantomEventDriver#endDraftHold}. */
	public void endDraftHold(Player bot)
	{
		phantomEventDriver().endDraftHold(bot);
	}

	/**
	 * FPC-245: with Phantom PvP switched off (a config reload) the PvP tick no longer drives team fighters, so they are
	 * taken off their teams and removed instead of standing frozen. Shares the spawn lock like the encounter cleanup.
	 */
	synchronized void removeDisabledTeamFighters()
	{
		for (PhantomData data : _phantoms.values())
		{
			if (!data.teamFighter && !data.eventHeld) // a drafted living bot is released, not removed (discardTeamFighter)
			{
				continue;
			}
			try
			{
				discardTeamFighter(data.player);
			}
			catch (Exception e)
			{
				LOGGER.warning(getClass().getSimpleName() + ": Failed to remove team fighter " + data.player.getObjectId() + ": " + e.getMessage());
			}
		}
	}

	/** FPC-254: arena duelists are removed while duels are off; one still in a duel goes once that duel is over. */
	synchronized void removeDisabledDuelists()
	{
		for (PhantomData data : _phantoms.values())
		{
			if (!data.arenaDuelist || data.player.isInDuel())
			{
				continue;
			}
			try
			{
				despawnRecruit(data.player);
			}
			catch (Exception e)
			{
				LOGGER.warning(getClass().getSimpleName() + ": Failed to remove arena duelist " + data.player.getObjectId() + ": " + e.getMessage());
			}
		}
	}

	/** See {@link PhantomEventDriver#fullHeal}. */
	public void fullHeal(Player player)
	{
		phantomEventDriver().fullHeal(player);
	}

	/** See {@link PhantomEventDriver#buffLikeFighter}. */
	public void buffLikeFighter(Player player)
	{
		phantomEventDriver().buffLikeFighter(player);
	}

	/** See {@link PhantomEventDriver#serviceTeamFighter}. */
	void serviceTeamFighter(Player phantom, PhantomData data, long now)
	{
		phantomEventDriver().serviceTeamFighter(phantom, data, now);
	}

	static final int[] TEAM_HEAL_SKILLS =
	{
		1218, // Greater Battle Heal
		1015, // Battle Heal
		1217, // Greater Heal
		1011 // Heal
	};

	static final int TEAM_HEAL_BELOW_PERCENT = 90;

	static final int HEALER_BACK_DISTANCE = 300;
	static final int HEALER_RANGE_TO_TEAM = 1500;

	/** See {@link PhantomEventDriver#commandTeamPet}. */
	static void commandTeamPet(Player phantom, PhantomData data, Player target)
	{
		PhantomEventDriver.commandTeamPet(phantom, data, target);
	}

	// ---------------------------------------------------------------------
	// Arena duelists (ModuleDuels): geared phantoms that stand where a module puts them.
	// ---------------------------------------------------------------------

	/** Makes a geared phantom that stays put, takes duels from anyone, and challenges only when {@link #challengeToDuel} says so. */
	public synchronized Player spawnArenaDuelist(Location where, int level, PartyRole role, int enchant, String fixedName, int classId)
	{
		if (!FakePlayersConfig.FAKE_PLAYERS_ENABLED || !PhantomPvpManager.duelsEnabled() || (where == null) || (role == null)) // FPC-254/258: none while off
		{
			return null;
		}
		final Player duelist;
		ENCOUNTER_ENCHANT.set(enchant);
		ENCOUNTER_NAME.set(fixedName);
		try
		{
			duelist = spawnPartyMember(where, level, role, Math.max(0, classId), null);
		}
		finally
		{
			ENCOUNTER_ENCHANT.remove();
			ENCOUNTER_NAME.remove();
		}
		if (duelist == null)
		{
			return null;
		}
		final PhantomData data = _phantoms.get(duelist.getObjectId());
		if (data == null)
		{
			return duelist;
		}
		data.arenaDuelist = true;
		return duelist;
	}

	/** See {@link PhantomEventDriver#tendArenaDuelist}. */
	static void tendArenaDuelist(Player duelist, PhantomData data, long now)
	{
		PhantomEventDriver.tendArenaDuelist(duelist, data, now);
	}

	/** See {@link PhantomEventDriver#isArenaDuelist}. */
	public boolean isArenaDuelist(Player player)
	{
		return phantomEventDriver().isArenaDuelist(player);
	}

	/** See {@link PhantomEventDriver#isArenaDuelistFree}. */
	public boolean isArenaDuelistFree(Player duelist)
	{
		return phantomEventDriver().isArenaDuelistFree(duelist);
	}

	/** See {@link PhantomEventDriver#challengeToDuel}. */
	public boolean challengeToDuel(Player duelist, Player target)
	{
		return phantomEventDriver().challengeToDuel(duelist, target);
	}

	/** See {@link PhantomEventDriver#activeEncounterCount}. */
	public int activeEncounterCount()
	{
		return phantomEventDriver().activeEncounterCount();
	}

	/** See {@link PhantomEventDriver#hasEncounterFor}. */
	public boolean hasEncounterFor(Player victim)
	{
		return phantomEventDriver().hasEncounterFor(victim);
	}

	/** See {@link PhantomEventDriver#serviceEncounter}. */
	void serviceEncounter(Player phantom, PhantomData data, long now)
	{
		phantomEventDriver().serviceEncounter(phantom, data, now);
	}

	void endEncounter(Player phantom, PhantomData data, Player victim, long now, long leaveMs, boolean won)
	{
		PhantomEncounterRules.clearHostile(phantom.getObjectId());
		stopEncounterCombat(phantom);
		if (data.pvpTargetOid != 0)
		{
			endPvp(phantom, data, victim);
		}
		phantom.setTarget(null);
		phantom.getAI().setIntention(Intention.IDLE);
		final String[] winLines = data.encounterGroup.style().winLines;
		if (won && (winLines.length > 0) && data.encounterGroup.claimWinLine())
		{
			sayNearby(phantom, winLines);
		}
		LOGGER.info(getClass().getSimpleName() + ": Encounter over: " + phantom.getName() + (won ? " won" : " left") + ".");
		data.encounterEndAt = now + leaveMs;
	}

	/** See {@link PhantomPvpDriver#beginPvp}. */
	void beginPvp(Player phantom, PhantomData data, Player attacker, long now)
	{
		phantomPvpDriver().beginPvp(phantom, data, attacker, now);
	}

	/** See {@link PhantomPvpDriver#continuePvp}. */
	void continuePvp(Player phantom, PhantomData data, long now)
	{
		phantomPvpDriver().continuePvp(phantom, data, now);
	}

	/** See {@link PhantomPvpDriver#drivePvp}. */
	void drivePvp(Player phantom, PhantomData data, Player target, long now)
	{
		phantomPvpDriver().drivePvp(phantom, data, target, now);
	}

	/** See {@link PhantomPvpDriver#pvpStandCombat}. */
	void pvpStandCombat(Player phantom, PhantomData data, Player target)
	{
		phantomPvpDriver().pvpStandCombat(phantom, data, target);
	}

	/** See {@link PhantomPvpDriver#engageTarget}. */
	void engageTarget(Player phantom, Player target)
	{
		phantomPvpDriver().engageTarget(phantom, target);
	}

	/** See {@link PhantomPvpDriver#endPvp}. */
	void endPvp(Player phantom, PhantomData data, Player target)
	{
		phantomPvpDriver().endPvp(phantom, data, target);
	}

	// ---------------------------------------------------------------------
	// Phase 3: duels. The stock duel system runs the duel itself (countdown, no death, no karma, HP restore); this
	// code answers challenges a phantom cannot answer without a client, issues the occasional challenge, and drives
	// the phantom's fight through the same PvP driver every other engagement uses.
	// ---------------------------------------------------------------------

	/** See {@link PhantomPvpDriver#answerDuelChallenge}. */
	public boolean answerDuelChallenge(Player challenger, Player target)
	{
		return phantomPvpDriver().answerDuelChallenge(challenger, target);
	}

	/** See {@link PhantomPvpDriver#declinePartyDuelChallenge}. */
	public boolean declinePartyDuelChallenge(Player challenger, Player partyLeader)
	{
		return phantomPvpDriver().declinePartyDuelChallenge(challenger, partyLeader);
	}

	/** See {@link PhantomPvpDriver#armDuel}. */
	static boolean armDuel(PhantomData data, Player opponent, int phase)
	{
		return PhantomPvpDriver.armDuel(data, opponent, phase);
	}

	/** See {@link PhantomPvpDriver#releaseDuelRequest}. */
	static void releaseDuelRequest(Player phantom, Player opponent)
	{
		PhantomPvpDriver.releaseDuelRequest(phantom, opponent);
	}

	/** See {@link PhantomPvpDriver#isDuelEngaged}. */
	public boolean isDuelEngaged(Player phantom)
	{
		return phantomPvpDriver().isDuelEngaged(phantom);
	}

	/** See {@link PhantomPvpDriver#applyDuelWaitStep}. */
	void applyDuelWaitStep(Player phantom, PhantomData data, Player opponent, long now, int step)
	{
		phantomPvpDriver().applyDuelWaitStep(phantom, data, opponent, now, step);
	}

	/** See {@link PhantomPvpDriver#sayNearby}. */
	static void sayNearby(Player phantom, String[] lines)
	{
		PhantomPvpDriver.sayNearby(phantom, lines);
	}

	/** See {@link PhantomPvpDriver#resolvePvpTarget}. */
	Player resolvePvpTarget(PhantomData data)
	{
		return phantomPvpDriver().resolvePvpTarget(data);
	}

	/** See {@link PhantomHunterDriver#assignTargets}. */
	void assignTargets()
	{
		phantomHunterDriver().assignTargets();
	}

	/** See {@link PhantomHunterDriver#isPhantomForbiddenTarget}. */
	public static boolean isPhantomForbiddenTarget(Monster monster)
	{
		return PhantomHunterDriver.isPhantomForbiddenTarget(monster);
	}

	/** See {@link PhantomHunterDriver#aggroPulled}. */
	public static List<Monster> aggroPulled(Monster target, List<Monster> nearby)
	{
		return PhantomHunterDriver.aggroPulled(target, nearby);
	}

	/** See {@link PhantomHunterDriver#outmatchedBy}. */
	public static boolean outmatchedBy(Player hunter, Monster target, List<Monster> joined)
	{
		return PhantomHunterDriver.outmatchedBy(hunter, target, joined);
	}

	/** See {@link PhantomLivingAdapter#setLivingSow}. */
	public void setLivingSow(Player phantom, ManorPlanner.Plan plan)
	{
		phantomLivingAdapter().setLivingSow(phantom, plan);
	}

	/** See {@link PhantomHunterDriver#beginDisperse}. */
	void beginDisperse(Player phantom, PhantomData data)
	{
		phantomHunterDriver().beginDisperse(phantom, data);
	}

	/** See {@link PhantomHunterDriver#yieldTarget}. */
	void yieldTarget(Player phantom)
	{
		phantomHunterDriver().yieldTarget(phantom);
	}

	/** See {@link PhantomLivingAdapter#livingRecoverDeathPenalty}. */
	boolean livingRecoverDeathPenalty(Player phantom)
	{
		return phantomLivingAdapter().livingRecoverDeathPenalty(phantom);
	}

	/** See {@link PhantomLivingAdapter#livingBuyRecoveryScroll}. */
	public boolean livingBuyRecoveryScroll(Player phantom)
	{
		return phantomLivingAdapter().livingBuyRecoveryScroll(phantom);
	}

	/** See {@link PhantomLivingAdapter#livingBuyPetFood}. */
	public long livingBuyPetFood(Player phantom)
	{
		return phantomLivingAdapter().livingBuyPetFood(phantom);
	}

	/** See {@link PhantomLivingAdapter#livingBuyChestKeys}. */
	public long livingBuyChestKeys(Player phantom, long wanted)
	{
		return phantomLivingAdapter().livingBuyChestKeys(phantom, wanted);
	}

	/** See {@link PhantomLivingAdapter#spicePrice}. */
	public long spicePrice()
	{
		return phantomLivingAdapter().spicePrice();
	}

	/** See {@link PhantomLivingAdapter#livingBuySpices}. */
	public long livingBuySpices(Player phantom, long wanted)
	{
		return phantomLivingAdapter().livingBuySpices(phantom, wanted);
	}

	/** See {@link PhantomLivingAdapter#petFood}. */
	public static long[] petFood(int collarId, int level)
	{
		return PhantomLivingAdapter.petFood(collarId, level);
	}

	/** See {@link PhantomLivingAdapter#striderFoodPrice}. */
	public static long striderFoodPrice()
	{
		return PhantomLivingAdapter.striderFoodPrice();
	}

	/** See {@link PhantomLivingAdapter#recoveryScrollFor}. */
	public static int recoveryScrollFor(int level)
	{
		return PhantomLivingAdapter.recoveryScrollFor(level);
	}

	void supervise()
	{
		final long now = System.currentTimeMillis();
		final List<Player> observers = onlineObservers();
		// Spawn populations a player has approached; despawn ones everyone has left (after a grace delay).
		updatePopulations(observers, now);

		// Keep befriended regulars online with their owners (self-healing: respawns one that died, was
		// despawned with a deactivating population, or failed an earlier spawn). Throttled - it's a cheap
		// in-memory check, but there is no need to run it every tick.
		if ((now - _lastFriendEnsure) >= 15000)
		{
			_lastFriendEnsure = now;
			for (Map.Entry<Integer, Set<Integer>> entry : _friendRegularsByOwner.entrySet())
			{
				final Player owner = World.getInstance().getPlayer(entry.getKey());
				if (owner != null)
				{
					ensureFriendRegulars(entry.getKey(), owner);
				}
			}
			// Materialize any editor-authored <friend> orders whose owner is online.
			if (!_craftedFriends.isEmpty())
			{
				for (Player observer : observers)
				{
					materializeCraftedFriends(observer);
				}
			}
		}
		for (PhantomData data : new ArrayList<>(_phantoms.values()))
		{
			final Player phantom = data.player;
			try
			{
				// Forget phantoms that left the world for good. A teleport decays the player out of the object list but
				// keeps it in the player list, so a phantom mid-teleport (an Olympiad noble moved to or from a stadium)
				// is not gone: dropping it here left the noble invisible in its match (FPC-124).
				if ((World.getInstance().findObject(phantom.getObjectId()) == null) && (World.getInstance().getPlayer(phantom.getObjectId()) == null))
				{
					if (data.duelPhase == DUEL_ASKED)
					{
						releaseDuelRequest(phantom, resolvePvpTarget(data)); // FPC-113: no open challenge from a phantom that is gone
					}
					if (data.autopilot)
					{
						stopAutopilot(phantom); // a real player who logged out: let go of it the normal way (and of its living-bot entry)
					}
					_phantoms.remove(phantom.getObjectId());
					continue;
				}

				pruneSpoilAutoUse(phantom);

				// Olympiad roster nobles are driven by PhantomOlympiadManager's tick (serviceOlympian): no hunt, rest,
				// roam, dormancy or respawn here.
				if (data.olympian)
				{
					continue;
				}
				// A live bot in a real Olympiad game is driven by PhantomOlympiadManager's tick (serviceLivingOlympian), not by the hunter logic.
				if ((data.livingBotId != 0) && !data.autopilot && (data.olyInMatch || phantom.isInOlympiadMode()))
				{
					continue;
				}

				// A living bot drafted into a PvP event is driven only by the PvP tick (serviceTeamFighter) once enlisted: no hunt, rest, roam,
				// dormancy, revival in place or party AI here, and it is never moved off its place.
				if (data.eventHeld)
				{
					if (phantom.getAutoUseSettings().getAutoPotionItem() == 0)
					{
						livingPickPotion(phantom); // its own potions: when a kind runs out it moves on to the next it carries
					}
					continue;
				}

				// Recruited combat party members are driven entirely by PhantomPartyManager (follow / assist /
				// support / sustain). They never hunt, rest, roam or proximity-despawn on their own.
				if (data.recruited)
				{
					if (data.livingBotId != 0)
					{
						livingPickPotion(phantom); // Mobius clears the auto potion when a kind runs out: move on to the next one it carries
					}
					PhantomPartyManager.getInstance().supervise(phantom);
					continue;
				}

				// Buddies do not hunt/rest/roam: the PhantomBuddyManager owns their behaviour (idle self-buff,
				// and - once partied - buffing/healing/following the owner). Skip all the hunter logic below.
				if (data.role.isBuddy())
				{
					PhantomBuddyManager.getInstance().supervise(phantom);
					continue;
				}

				if (phantom.isDead() && data.autopilot && (data.livingBotId == 0))
				{
					stopAutopilot(phantom);
					phantom.sendMessage("Autopilot off: you died.");
					continue;
				}
				if (phantom.isDead())
				{
					if (data.deadSince == 0)
					{
						data.deadSince = now;
						// Population phantoms: despawn the corpse now and replace it with a fresh identity
						// shortly after, so the zone stays populated and gear/name rotate on each death.
						if ((data.population != null) && data.population.respawn)
						{
							final Population population = data.population;
							despawn(data);
							// Only replace it if the zone is still active when the delay elapses (a player could
							// have left and the population deactivated in the meantime).
							ThreadPool.schedule(() ->
							{
								if (population.active)
								{
									deployOne(population);
								}
							}, RESPAWN_DELAY);
						}
						else if (data.population != null)
						{
							// Population explicitly configured respawn="false": the death is permanent - despawn
							// and do not replace or revive it (previously fell through to the ad-hoc revive branch
							// below and stood back up anyway, ignoring respawn="false").
							despawn(data);
						}
					}
					else if ((data.population == null) && !data.livingDeathClaimed && ((now - data.deadSince) >= RESPAWN_DELAY))
					{
						// Ad-hoc (admin test) phantom only: revive it in place so the test count stays stable.
						revive(data);
					}
					continue;
				}

				// Alive again / still alive: clear the death stamp.
				data.deadSince = 0;

				// A living bot that drank its last potion of one kind moves on to the next it carries.
				if ((data.livingBotId != 0) && (phantom.getAutoUseSettings().getAutoPotionItem() == 0))
				{
					livingPickPotion(phantom);
				}

				// The leader of a live raid party (HotRaids): no dormancy, roam, home or spot logic; it only rests at the staging point.
				if ((data.livingRaidPhase != 0) && !data.livingIdle)
				{
					phantomHunterDriver().raidRest(phantom, data);
					continue;
				}

				// A Living Population bot that is traveling or in town is driven by the module, not by the hunter logic
				// below (dormancy would restart its auto-hunt, roam would walk it off its route).
				if (data.livingIdle)
				{
					if ((data.livingBotId != 0) && !data.autopilot)
					{
						livingTendPet(phantom, data, false); // its pet goes back in its collar (a dead one is revived first)
					}
					continue;
				}

				// Proximity dormancy: only compute the auto-hunt while a real player is near (hysteresis). A living bot a GM
				// keeps live (".livingpop hot") stays awake wherever players are: it is live to be watched or tested. So does every living bot
				// while HandoffAllHot is on: it went hot with no player near on purpose (FPC-724).
				final double nearest = ((data.livingBotId != 0) && LivingPopulationManager.getInstance().staysAwake(data.livingBotId)) ? 0 : nearestObserverDistance(phantom, observers);
				if (data.dormant)
				{
					if (nearest <= WAKE_RANGE)
					{
						data.dormant = false;
						data.resting = false;
						data.huntPauseUntil = 0;
						// Re-spread on re-approach too, then hunt - same reason as the initial spawn.
						beginDisperse(phantom, data);
					}
					continue; // stay parked while no one is near
				}
				if (nearest > SLEEP_RANGE)
				{
					sleep(phantom);
					data.dormant = true;
					data.resting = false;
					continue;
				}

				// Initial dispersal: fan out, then switch the auto-hunt on once the timer elapses.
				if (data.dispersing)
				{
					if (now >= data.disperseUntil)
					{
						data.dispersing = false;
						enableAutoHunt(phantom, data.mage, data);
					}
					continue; // don't hunt/rest/roam while still spreading out
				}

				// Post-kill breather is managed by assignTargets (1s): leave it standing, don't roam it here.
				if (data.huntPauseUntil > 0)
				{
					continue;
				}

				// PvP-engaged: the pvpCombat tick owns this phantom's target and movement while it fights or flees a
				// player. Don't let the rest/roam/idle-clear logic below (whose danger check only sees monsters) sit it
				// down, clear its target, or wander it off mid-fight.
				if ((data.pvpTargetOid != 0) || (data.trainFleeUntil != 0))
				{
					continue; // (a train's run is driven by livingTrainReaction)
				}

				// Resting: when safe and low on HP/MP, sit to regen; stand when recovered or threatened.
				if (data.classRecovering)
				{
					continue; // assignTargets owns safe class recovery and cancels it on danger
				}
				final boolean living = data.livingBotId != 0;
				final boolean danger = phantom.isInCombat() || hasLiveMonsterTarget(phantom) || (living ? isLivingUnderAttack(phantom) : isMonsterNear(phantom));
				final boolean active = phantom.isMoving() || phantom.isCastingNow() || phantom.isAttackingNow();
				// Out of the fight: turn off a stance that drains MP (Vicious Stance); the next fight turns it back on.
				if (!phantom.isInCombat())
				{
					PhantomPlaystyleEngine.dropStances(phantom, data.play);
				}
				// A living bot lifts its death penalty with a Scroll: Recovery it carries, once it is out of danger.
				if (living && !danger && !data.resting && livingRecoverDeathPenalty(phantom))
				{
					continue;
				}
				// A living bot with a pet collar or dragonflute calls its pet, feeds it, sends it at its target and revives it (bot pets, hot first).
				if (living && !data.autopilot && livingTendPet(phantom, data, danger))
				{
					continue;
				}
				// A living bot in a party of living bots keeps to its leader and joins the leader's fight, as party members do.
				final Player partyLeader = living ? livingPartyLeader(phantom) : null;
				if (partyLeader != null)
				{
					data.home = partyLeader.getLocation(); // its roaming stays around the leader
					final WorldObject leaderTarget = partyLeader.getTarget();
					if (!data.resting && !danger && (phantom.calculateDistance2D(partyLeader) > LIVING_PARTY_FOLLOW_RANGE))
					{
						phantom.setRunning();
						phantom.getAI().setIntention(Intention.MOVE_TO, partyLeader.getLocation());
						continue;
					}
					if (!data.resting && (phantom.getTarget() == null) && (leaderTarget instanceof Monster) && !((Monster) leaderTarget).isDead() && (phantom.calculateDistance2D(leaderTarget) <= LIVING_PARTY_ASSIST_RANGE))
					{
						if (data.mage)
						{
							phantom.setTarget(leaderTarget); // its auto-hunt casts on the target it is given
						}
						else
						{
							keepMeleeAttacking(phantom, (Monster) leaderTarget);
						}
					}
				}
				// Hot hunting 2.0: a solo V2 hunter's rest is decided every second by PhantomHunterV2 (its rest line, MP only when its skills
				// need it); this tick neither sits it down nor stands it up, and does not roam it off while it wants a rest.
				final boolean v2Rest = living && (partyLeader == null) && (PhantomHunterV2.on(data) || PhantomHunterV2.partyOn(data));
				if (danger && (data.restWalkUntil != 0))
				{
					data.restWalkUntil = 0; // attacked on the way to its rest point: it fights first
					wake(phantom);
				}
				if (v2Rest && data.resting)
				{
					// PhantomHunterV2 stands it up
				}
				else if (data.resting)
				{
					if (danger || ((phantom.getCurrentHpPercent() >= REST_STAND_PERCENT) && (phantom.getCurrentMpPercent() >= REST_MP_STAND_PERCENT)))
					{
						endRest(phantom);
						data.resting = false;
						if (living && !danger && !data.autopilot)
						{
							HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.STAND, "rested to " + Math.round(phantom.getCurrentHpPercent()) + "% HP, " + Math.round(phantom.getCurrentMpPercent()) + "% MP");
						}
					}
				}
				else if (!v2Rest && !danger && ((data.restWalkUntil != 0) || (phantom.getCurrentHpPercent() < (living ? LIVING_REST_SIT_PERCENT : REST_SIT_PERCENT)) || (phantom.getCurrentMpPercent() < (living ? LIVING_REST_MP_SIT_PERCENT : REST_MP_SIT_PERCENT))))
				{
					// A solo living bot walks to its spot's rest point first (cold sim 4.0 step 1; the cold loop walks there too).
					if (living && (partyLeader == null) && walkToRestPoint(phantom, data, now))
					{
						continue;
					}
					data.restWalkUntil = 0;
					startRest(phantom);
					data.resting = true;
					if (living && !data.autopilot)
					{
						HotDecisionLog.note(phantom.getName(), phantom.getLevel(), HotDecisionLog.Event.REST, "HP " + Math.round(phantom.getCurrentHpPercent()) + "%, MP " + Math.round(phantom.getCurrentMpPercent()) + "%");
					}
				}
				else if (active)
				{
					data.idleTargetTicks = 0;
				}
				else if (hasLiveMonsterTarget(phantom))
				{
					data.idleTargetTicks++;
					if (data.idleTargetTicks >= IDLE_TARGET_CLEAR_TICKS)
					{
						phantom.setTarget(null);
						data.idleTargetTicks = 0;
						if (!v2Rest && data.mage && (phantom.getCurrentMpPercent() < MAGE_CAST_MP_PERCENT) && !phantom.isInCombat() && !isMonsterNear(phantom))
						{
							startRest(phantom);
							data.resting = true;
						}
						else
						{
							roam(phantom, data);
						}
					}
				}
				// Roam when idle: nothing to fight, not already walking and not resting. Relocating it lets the
				// next AutoPlay scan pick up monsters it could not previously reach, so it stops standing still.
				else if (!data.resting && !danger && (phantom.getTarget() == null))
				{
					data.idleTargetTicks = 0;
					if (v2Rest && (((now - data.v2RestWantedAt) < 5_000L) || (data.restWalkUntil != 0)))
					{
						continue; // nothing near is safe to fight until it has rested: PhantomHunterV2 sits it down, no roaming off
					}
					if (v2Rest && _phantomHunterV2.hold(phantom, data, now))
					{
						continue; // it holds its spot and waits for a respawn; after HotSearchSeconds it searches once (the roam below)
					}
					if (autopilotPartyWait(data) == null)
					{
						roam(phantom, data); // an autopilot leader stays put while its party catches up or recovers
					}
				}
			}
			catch (Exception e)
			{
				LOGGER.warning(getClass().getSimpleName() + ": Supervise error for " + phantom.getName() + ": " + e.getMessage());
			}
		}
	}

	/**
	 * A solo living bot about to rest walks to its spot's rest point first (cold sim 4.0 step 1), giving up after REST_WALK_GIVE_UP_MS.
	 * @return {@code true} while it walks there (it sits once it arrives or gives up)
	 */
	boolean walkToRestPoint(Player phantom, PhantomData data, long now)
	{
		final Location restPoint = (_livingRestPoint != null) ? _livingRestPoint.apply(phantom) : null;
		if ((restPoint != null) && (phantom.calculateDistance2D(restPoint) > REST_POINT_ARRIVE) && ((data.restWalkUntil == 0) || (now < data.restWalkUntil)))
		{
			if (data.restWalkUntil == 0)
			{
				data.restWalkUntil = now + REST_WALK_GIVE_UP_MS;
				if (phantom.isAutoPlaying())
				{
					AutoPlayTaskManager.getInstance().stopAutoPlay(phantom);
				}
				phantom.setTarget(null);
			}
			if (!phantom.isMoving())
			{
				phantom.setRunning();
				phantom.getAI().setIntention(Intention.MOVE_TO, restPoint);
			}
			return true;
		}
		data.restWalkUntil = 0;
		return false;
	}

	/** See {@link PhantomLivingAdapter#livingPartyLeader}. */
	Player livingPartyLeader(Player phantom)
	{
		return phantomLivingAdapter().livingPartyLeader(phantom);
	}

	/** See {@link PhantomLivingAdapter#leadsLivingParty}. */
	boolean leadsLivingParty(PhantomData data)
	{
		return phantomLivingAdapter().leadsLivingParty(data);
	}

	/** See {@link PhantomLivingAdapter#livingPartyAi}. */
	public boolean livingPartyAi(Player member, Runnable onRelease)
	{
		return phantomLivingAdapter().livingPartyAi(member, onRelease);
	}

	/** See {@link PhantomLivingAdapter#livingPartyHolds}. */
	public boolean livingPartyHolds(Player member, Player leader)
	{
		return phantomLivingAdapter().livingPartyHolds(member, leader);
	}

	/** @return whether the phantom is a recruited party member already (a player's, or a living party's) */
	boolean isRecruited(Player bot)
	{
		final PhantomData data = _phantoms.get(bot.getObjectId());
		return (data != null) && data.recruited;
	}

	/** See {@link PhantomLivingAdapter#livingFormParty}. */
	public int livingFormParty(List<Player> members)
	{
		return phantomLivingAdapter().livingFormParty(members);
	}

	/** See {@link PhantomLivingAdapter#livingLeaveParty}. */
	public void livingLeaveParty(Player phantom)
	{
		phantomLivingAdapter().livingLeaveParty(phantom);
	}

	/** See {@link PhantomHunterDriver#hasLiveMonsterTarget}. */
	static boolean hasLiveMonsterTarget(Player phantom)
	{
		return PhantomHunterDriver.hasLiveMonsterTarget(phantom);
	}

	/** See {@link PhantomHunterDriver#roam}. */
	void roam(Player phantom, PhantomData data)
	{
		phantomHunterDriver().roam(phantom, data);
	}

	/** See {@link PhantomHunterDriver#isMonsterNear}. */
	static boolean isMonsterNear(Player phantom)
	{
		return PhantomHunterDriver.isMonsterNear(phantom);
	}

	/** See {@link PhantomHunterDriver#startRest}. */
	void startRest(Player phantom)
	{
		phantomHunterDriver().startRest(phantom);
	}

	/** See {@link PhantomHunterDriver#endRest}. */
	void endRest(Player phantom)
	{
		phantomHunterDriver().endRest(phantom);
	}

	/** See {@link PhantomHunterDriver#onlineObservers}. */
	static List<Player> onlineObservers()
	{
		return PhantomHunterDriver.onlineObservers();
	}

	/** See {@link PhantomHunterDriver#nearestObserverDistance}. */
	static double nearestObserverDistance(Player phantom, List<Player> observers)
	{
		return PhantomHunterDriver.nearestObserverDistance(phantom, observers);
	}

	/** See {@link PhantomHunterDriver#wake}. */
	void wake(Player phantom)
	{
		phantomHunterDriver().wake(phantom);
	}

	/** See {@link PhantomHunterDriver#sleep}. */
	void sleep(Player phantom)
	{
		phantomHunterDriver().sleep(phantom);
	}

	/** See {@link PhantomHunterDriver#revive}. */
	void revive(PhantomData data)
	{
		phantomHunterDriver().revive(data);
	}

	// ---------------------------------------------------------------------
	// Olympiad roster nobles. PhantomOlympiadManager owns the roster and the sign-ups; this creates, logs in and logs
	// out each noble, and drives its body: the stock match teleports, the fight, and idling near the Olympiad Manager.
	// ---------------------------------------------------------------------

	/** See {@link PhantomEventDriver#loadOlympiadRoster}. */
	public Map<Integer, Integer> loadOlympiadRoster()
	{
		return phantomEventDriver().loadOlympiadRoster();
	}

	/** See {@link PhantomEventDriver#olympiadNobleExists}. */
	public boolean olympiadNobleExists(int charId)
	{
		return phantomEventDriver().olympiadNobleExists(charId);
	}

	/** See {@link PhantomEventDriver#createOlympiadNoble}. */
	public Player createOlympiadNoble(int classId, int level, Location location)
	{
		return phantomEventDriver().createOlympiadNoble(classId, level, location);
	}

	/** See {@link PhantomEventDriver#spawnOlympiadNoble}. */
	public Player spawnOlympiadNoble(int charId, Location location)
	{
		return phantomEventDriver().spawnOlympiadNoble(charId, location);
	}

	/** See {@link PhantomEventDriver#isOlympian}. */
	public boolean isOlympian(Player player)
	{
		return phantomEventDriver().isOlympian(player);
	}

	/** See {@link PhantomEventDriver#isOlympianLoggedIn}. */
	public boolean isOlympianLoggedIn(int charId)
	{
		return phantomEventDriver().isOlympianLoggedIn(charId);
	}

	/** See {@link PhantomEventDriver#onlineOlympians}. */
	public List<Player> onlineOlympians()
	{
		return phantomEventDriver().onlineOlympians();
	}

	/** See {@link PhantomEventDriver#despawnOlympian}. */
	public void despawnOlympian(Player noble)
	{
		phantomEventDriver().despawnOlympian(noble);
	}

	/** See {@link PhantomEventDriver#serviceOlympian}. */
	public void serviceOlympian(Player noble, long now)
	{
		phantomEventDriver().serviceOlympian(noble, now);
	}

	/** See {@link PhantomEventDriver#olympiadMatchTick}. */
	boolean olympiadMatchTick(Player noble, PhantomData data, long now)
	{
		return phantomEventDriver().olympiadMatchTick(noble, data, now);
	}

	/** See {@link PhantomLivingAdapter#livingInOlympiad}. */
	public List<Player> livingInOlympiad()
	{
		return phantomLivingAdapter().livingInOlympiad();
	}

	/** See {@link PhantomLivingAdapter#serviceLivingOlympian}. */
	public void serviceLivingOlympian(Player bot, long now)
	{
		phantomLivingAdapter().serviceLivingOlympian(bot, now);
	}

	/** See {@link PhantomPopulationLoader#discardHalfMade}. */
	void discardHalfMade(Player phantom)
	{
		phantomPopulationLoader().discardHalfMade(phantom);
	}

	/** See {@link PhantomPopulationLoader#nextName}. */
	String nextName()
	{
		return phantomPopulationLoader().nextName();
	}

	/** See {@link PhantomPopulationLoader#nameTaken}. */
	static boolean nameTaken(String name)
	{
		return PhantomPopulationLoader.nameTaken(name);
	}

	public static PhantomManager getInstance()
	{
		return SingletonHolder.INSTANCE;
	}

	private static class SingletonHolder
	{
		protected static final PhantomManager INSTANCE = new PhantomManager();
	}
}
