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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.xml.MapRegionData;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.livingpop.LivingClans;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.livingpop.WarBattleRules;
import org.l2jmobius.gameserver.managers.PhantomManager.PartyRole;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDamageReceived;
import org.l2jmobius.gameserver.model.events.listeners.AbstractEventListener;
import org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.targets.TargetType;
import org.l2jmobius.gameserver.model.stats.Formulas;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.livingpop.ColdHits;
import org.l2jmobius.gameserver.model.item.enums.ShotType;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;

/**
 * War battles: hot parties of two clans at mutual war fighting in the open field. This class is the battle runtime (start, sides, joining, clan call,
 * snapshot, commander, tactician, end); it writes one {@link Order} per fighter each PvP tick, and the war fighter loop in the phantom code reads it.
 * The rules themselves live in {@link WarBattleRules}. Everything runs on the phantom PvP tick ({@code PhantomPvpDriver.pvpCombat}); only the damage and
 * heal listeners run on game threads, and they touch nothing but the thread-safe windows of one fighter.
 */
public final class WarBattles
{
	private static final Logger LOGGER = Logger.getLogger(WarBattles.class.getName());

	/**
	 * What one fighter does this tick.
	 * @param battleId the battle it fights in
	 * @param targetOid what it attacks: the party's focus, or its own pick (a peel, an off-focus melee target); 0 = none
	 * @param focusOid the party's focus; 0 = none
	 * @param band its band
	 * @param stance its party's stance
	 * @param slotX where it stands (its band slot; the rally point while falling back or regrouping)
	 * @param slotY
	 * @param slotZ
	 * @param rallyX the party's rally point
	 * @param rallyY
	 * @param rallyZ
	 * @param ccTargetOid a target claimed for this fighter's crowd control; 0 = none
	 * @param ccSkillId the skill to use on it; 0 = none
	 * @param peel whether {@code targetOid} is a backline threat it peels
	 */
	public record Order(int battleId, int targetOid, int focusOid, WarBattleRules.Band band, WarBattleRules.Stance stance, int slotX, int slotY, int slotZ, int rallyX, int rallyY, int rallyZ, int ccTargetOid, int ccSkillId, boolean peel)
	{
	}

	/** How often the world is scanned for parties that start or join a battle. */
	private static final long SCAN_MILLIS = 2000;
	/** How long a crowd-control claim holds a target for its caster. */
	private static final long CC_HOLD_MILLIS = 6000;
	/** Distance in front of a party's hold point the front band is measured from when it holds. */
	private static final double HOLD_FRONT_REFERENCE = 150;
	/** How far past its own range a dealer still counts as able to take a focus (it walks up to it). */
	private static final double FOCUS_APPROACH = 1000;
	/** Ring the output windows keep. */
	private static final long KEEP_MILLIS = 10_000;
	/** Fallback enemy defence when nobody of the enemy stands. */
	private static final double DEFAULT_DEFENCE = 600;

	private enum Kind
	{
		/** A real player's character (or one on autopilot): counted, never driven. */
		REAL,
		/** A hot living-population bot: held from its life step and driven. */
		LIVING,
		/** A phantom recruited into a real player's party: driven, and made a runtime clan member by the war fighter loop. */
		RECRUIT
	}

	/** A party that may fight, as found by a scan; a real player with no party is a one-man candidate ({@code party} null, he is the leader). */
	private record Candidate(Party party, Player leader, boolean playerLed, Map<Integer, Player> clanReps)
	{
		List<Player> members()
		{
			return (party == null) ? List.of(leader) : party.getMembers();
		}
	}

	/** One fighter of a battle. */
	private static final class Member
	{
		final Player player;
		final int oid;
		final String name;
		final Kind kind;
		final WarBattleRules.Role role;
		final boolean magic;
		final long joinedAt;
		final WarBattleRules.Window dealt = new WarBattleRules.Window(KEEP_MILLIS);
		final WarBattleRules.Window healed = new WarBattleRules.Window(KEEP_MILLIS);
		final WarBattleRules.Window taken = new WarBattleRules.Window(KEEP_MILLIS);
		final ArrayDeque<double[]> hpHistory = new ArrayDeque<>();
		final EnumMap<WarBattleRules.CcKind, Integer> ccSkills = new EnumMap<>(WarBattleRules.CcKind.class);
		final boolean hasTaunt;
		final boolean hasAoe;
		final boolean hasRez;
		/** The main magic damage skill (null = none known), the reach the character fights from and the song/dance radius, all from its own skills. */
		final Skill nuke;
		final double reach;
		final double songRadius;
		final List<AbstractEventListener> listeners = new ArrayList<>();
		volatile Order order;
		volatile int side;
		volatile int party;
		boolean deadNoted;

		Member(Player player, Kind kind, int side, int party, long now)
		{
			this.player = player;
			oid = player.getObjectId();
			name = player.getName();
			this.kind = kind;
			this.side = side;
			this.party = party;
			joinedAt = now;
			role = roleFor(player.getPlayerClass());
			magic = player.getPlayerClass().isMage();
			boolean taunt = false;
			boolean aoe = false;
			boolean rez = false;
			Skill bestNuke = null;
			double bestNukeRate = 0;
			Skill bestHeal = null;
			int longestBuff = 0;
			int widestSong = 0;
			for (Skill skill : player.getAllSkills())
			{
				if ((skill == null) || skill.isPassive() || skill.isToggle())
				{
					continue;
				}
				if (skill.hasEffectType(EffectType.RESURRECTION, EffectType.RESURRECTION_SPECIAL))
				{
					rez = true;
				}
				if (skill.hasEffectType(EffectType.AGGRESSION))
				{
					taunt = true;
				}
				if (skill.hasEffectType(EffectType.MAGICAL_ATTACK) && (skill.isAOE() || (skill.getAffectRange() >= PhantomRaidDanger.AREA_MIN_RADIUS)))
				{
					aoe = true;
				}
				final WarBattleRules.CcKind cc = ccKindOf(skill);
				if (cc != null)
				{
					ccSkills.putIfAbsent(cc, skill.getId());
				}
				if (skill.isDance())
				{
					widestSong = Math.max(widestSong, skill.getAffectRange());
				}
				if (skill.isMagic() && skill.hasEffectType(EffectType.MAGICAL_ATTACK) && (skill.getPower() > 0))
				{
					final double rate = skill.getPower() / castCycleSeconds(player, skill);
					if (rate > bestNukeRate)
					{
						bestNukeRate = rate;
						bestNuke = skill;
					}
				}
				else if (skill.hasEffectType(EffectType.HEAL) && (skill.getCastRange() > 0) && ((bestHeal == null) || (skill.getPower() > bestHeal.getPower()) || ((skill.getPower() == bestHeal.getPower()) && (skill.getMpConsume() > bestHeal.getMpConsume()))))
				{
					bestHeal = skill;
				}
				else if (skill.isContinuous() && !skill.isDebuff() && (skill.getTargetType() != TargetType.SELF))
				{
					longestBuff = Math.max(longestBuff, skill.getCastRange());
				}
			}
			nuke = bestNuke;
			songRadius = widestSong;
			int castReach = 0;
			switch (role)
			{
				case NUKER:
				{
					castReach = (bestNuke == null) ? 0 : bestNuke.getCastRange();
					break;
				}
				case HEALER:
				{
					castReach = (bestHeal == null) ? 0 : bestHeal.getCastRange();
					break;
				}
				case BUFFER:
				{
					castReach = longestBuff;
					break;
				}
				default:
				{
					break;
				}
			}
			reach = (castReach > 0) ? castReach : player.getPhysicalAttackRange();
			hasTaunt = taunt;
			hasAoe = aoe;
			hasRez = rez;
		}

		boolean driven()
		{
			return kind != Kind.REAL;
		}
	}

	/** One party of a battle, with its tactician's memory. */
	private static final class PartyState
	{
		final int idx;
		final int side;
		final Party party; // null for a one-man player candidate
		final Player solo; // that player
		final boolean playerLed;
		final boolean called;
		volatile WarBattleRules.Stance playerOrder;
		WarBattleRules.Stance stance = WarBattleRules.Stance.HOLD;
		long stanceSince;
		double holdX;
		double holdY;
		double holdZ;
		int focusOid;
		long focusSince;
		int announcedFocus;
		int startingCount;
		final Map<Integer, Integer> peels = new HashMap<>(); // threat oid -> peeler oid

		PartyState(int idx, int side, Party party, Player solo, boolean playerLed, boolean called, long now)
		{
			this.idx = idx;
			this.side = side;
			this.party = party;
			this.solo = solo;
			this.playerLed = playerLed;
			this.called = called;
			stanceSince = now;
		}

		Player leader()
		{
			return (party == null) ? solo : party.getLeader();
		}
	}

	/** What the runtime has seen this tick, read by the war fighter loop. */
	private record Snapshot(Map<Integer, List<WarBattleRules.Fighter>> parties, List<List<WarBattleRules.Fighter>> sides)
	{
	}

	/** Per side numbers for the summary line. */
	private static final class SideStats
	{
		final List<Long> focusKillMillis = new ArrayList<>();
		int kills;
		int calledKills;
		int switches;
		int outHealedSwitches;
		int deaths;
		int supportDeaths;
		int waves;
		int rezzes;
		int partiesAtStart;
		int partiesJoined;
	}

	private static final class Battle
	{
		final int id;
		final long start;
		final int[] clan = new int[2];
		final Map<Integer, Member> members = new LinkedHashMap<>();
		final List<PartyState> parties = new java.util.concurrent.CopyOnWriteArrayList<>(); // the game thread reads it for a party-chat order
		final long[] emptySince =
		{
			WarBattleRules.NOT_EMPTY,
			WarBattleRules.NOT_EMPTY
		};
		final long[] lastCall =
		{
			0,
			0
		};
		final SideStats[] stats =
		{
			new SideStats(),
			new SideStats()
		};
		double cx;
		double cy;
		double cz;
		String town = "";
		volatile Snapshot snap = new Snapshot(Map.of(), List.of(List.of(), List.of()));

		Battle(int id, long start)
		{
			this.id = id;
			this.start = start;
		}
	}

	private final AtomicInteger _battleIds = new AtomicInteger();
	private final AtomicInteger _partyIds = new AtomicInteger();
	private final List<Battle> _battles = new java.util.concurrent.CopyOnWriteArrayList<>(); // written on the PvP tick, read by describe()
	private final Map<Integer, Member> _byOid = new ConcurrentHashMap<>();
	private final Map<Integer, Battle> _battleOf = new ConcurrentHashMap<>();
	private final WarBattleRules.CcClaims _claims = new WarBattleRules.CcClaims();
	private long _nextScan;

	private WarBattles()
	{
	}

	// ---------------------------------------------------------------- contract

	/** Called once per PvP tick by {@code PhantomPvpDriver.pvpCombat}. */
	public void tick(long now)
	{
		try
		{
			if (!LivingClans.warBattlesEnabled())
			{
				if (!_battles.isEmpty())
				{
					for (Battle b : new ArrayList<>(_battles))
					{
						end(b, now, "switched off");
					}
				}
				return;
			}
			List<Candidate> candidates = null;
			if (now >= _nextScan)
			{
				_nextScan = now + SCAN_MILLIS;
				candidates = collect();
			}
			for (Battle b : new ArrayList<>(_battles))
			{
				try
				{
					run(b, now, candidates);
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "WarBattles: battle " + b.id + " failed and was ended: " + e.getMessage(), e);
					end(b, now, "error");
				}
			}
			if (candidates != null)
			{
				startBattles(candidates, now);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "WarBattles: the tick failed: " + e.getMessage(), e);
		}
	}

	/** Ends every battle the normal way (release, logs, summary); used when PvP is switched off. PvP tick thread. */
	public void endAll(long now, String how)
	{
		for (Battle b : new ArrayList<>(_battles))
		{
			end(b, now, how);
		}
	}

	/**
	 * One line per battle in progress, for the GM test module ({@code .warbattle status}).
	 * @return id, clans, parties per side, fighters standing per side, stances, seconds running
	 */
	public List<String> describe()
	{
		final List<String> lines = new ArrayList<>();
		final long now = System.currentTimeMillis();
		for (Battle b : _battles)
		{
			final List<List<WarBattleRules.Fighter>> sides = b.snap.sides(); // the tick's immutable snapshot, safe to read off the tick
			final int[] standing = new int[2];
			for (int s = 0; s < 2; s++)
			{
				for (WarBattleRules.Fighter f : sides.get(s))
				{
					if (f.standing())
					{
						standing[s]++;
					}
				}
			}
			final int[] parties = new int[2];
			final StringBuilder stances = new StringBuilder();
			for (PartyState ps : b.parties)
			{
				parties[ps.side & 1]++;
				stances.append(ps.side == 0 ? " A:" : " B:").append(ps.stance);
			}
			lines.add("#" + b.id + " " + clanName(b.clan[0]) + " vs " + clanName(b.clan[1]) + ", parties " + parties[0] + "/" + parties[1] + ", standing " + standing[0] + "/" + standing[1] + ", stances" + stances + ", " + ((now - b.start) / 1000) + " s");
		}
		return lines;
	}

	/** @return the fighter's order for this tick, or null when it is in no battle (the battle released it) */
	public Order orderFor(int objectId)
	{
		final Member m = _byOid.get(objectId);
		return (m == null) ? null : m.order;
	}

	/** @return whether the character fights in a battle now */
	public boolean isInBattle(int objectId)
	{
		return _byOid.containsKey(objectId);
	}

	/** @return this tick's snapshot of the fighter's own party (itself included); empty when in no battle */
	public List<WarBattleRules.Fighter> partyOf(int objectId)
	{
		final Member m = _byOid.get(objectId);
		final Battle b = _battleOf.get(objectId);
		return ((m == null) || (b == null)) ? List.of() : b.snap.parties().getOrDefault(m.party, List.of());
	}

	/** @return this tick's snapshot of the fighter's whole side (its party included); empty when in no battle */
	public List<WarBattleRules.Fighter> sideOf(int objectId)
	{
		final Member m = _byOid.get(objectId);
		final Battle b = _battleOf.get(objectId);
		return ((m == null) || (b == null)) ? List.of() : b.snap.sides().get(m.side);
	}

	/** @return this tick's snapshot of the enemy side; empty when in no battle */
	public List<WarBattleRules.Fighter> enemiesOf(int objectId)
	{
		final Member m = _byOid.get(objectId);
		final Battle b = _battleOf.get(objectId);
		return ((m == null) || (b == null)) ? List.of() : b.snap.sides().get(1 - m.side);
	}

	/** A fighter died (the war fighter loop reports it; the snapshot notices a death too, so a missed call only loses the killer). */
	public void onDeath(int objectId, int killerOid)
	{
		final Member m = _byOid.get(objectId);
		final Battle b = _battleOf.get(objectId);
		if ((m != null) && (b != null))
		{
			noteDeath(b, m, System.currentTimeMillis());
		}
	}

	/** A dead fighter was resurrected (reported by the war fighter loop). */
	public void onRez(int objectId, int reviverOid)
	{
		final Member m = _byOid.get(objectId);
		final Battle b = _battleOf.get(objectId);
		if ((m != null) && (b != null))
		{
			m.deadNoted = false;
			b.stats[m.side].rezzes++;
		}
	}

	/**
	 * A party-chat line of a real player leading a party in a battle: "push", "hold" or "fall back" sets his party's stance until the next order or the
	 * battle's end. Game thread.
	 * @return whether the line was such an order (and so is not chat for the recruits)
	 */
	public boolean partyOrder(Player speaker, String line)
	{
		final WarBattleRules.Stance order = WarBattleRules.parseOrder(line);
		final Member m = (speaker == null) ? null : _byOid.get(speaker.getObjectId());
		final Battle b = (m == null) ? null : _battleOf.get(m.oid);
		if ((order == null) || (b == null))
		{
			return false;
		}
		for (PartyState ps : b.parties)
		{
			if ((ps.idx == m.party) && ps.playerLed && (ps.leader() == speaker))
			{
				ps.playerOrder = order;
				speaker.sendMessage("[War] Your party: " + order.name().toLowerCase().replace('_', ' ') + ".");
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- roles

	/** @return the battle role of a behaviour role (the war fighter loop uses this too) */
	public static WarBattleRules.Role roleFor(PartyRole role)
	{
		switch (role)
		{
			case TANK:
			{
				return WarBattleRules.Role.TANK;
			}
			case WARRIOR:
			case MONK:
			case BOUNTY_HUNTER:
			{
				return WarBattleRules.Role.MELEE;
			}
			case DAGGER:
			{
				return WarBattleRules.Role.DAGGER;
			}
			case SINGER:
			case DANCER:
			{
				return WarBattleRules.Role.SONG;
			}
			case ARCHER:
			{
				return WarBattleRules.Role.ARCHER;
			}
			case NUKER:
			{
				return WarBattleRules.Role.NUKER;
			}
			case HEALER:
			{
				return WarBattleRules.Role.HEALER;
			}
			default:
			{
				return WarBattleRules.Role.BUFFER;
			}
		}
	}

	/** @return the battle role of a class */
	public static WarBattleRules.Role roleFor(PlayerClass playerClass)
	{
		return roleFor(PhantomManager.roleForClass(playerClass));
	}

	private static WarBattleRules.CcKind ccKindOf(Skill skill)
	{
		if (!skill.isDebuff())
		{
			return null;
		}
		if (skill.hasEffectType(EffectType.SLEEP))
		{
			return WarBattleRules.CcKind.SLEEP;
		}
		if (skill.hasEffectType(EffectType.STUN, EffectType.PARALYZE))
		{
			return WarBattleRules.CcKind.STUN;
		}
		if (skill.hasEffectType(EffectType.ROOT))
		{
			return WarBattleRules.CcKind.ROOT;
		}
		if (skill.hasEffectType(EffectType.MUTE))
		{
			return WarBattleRules.CcKind.SILENCE;
		}
		return null;
	}

	// ---------------------------------------------------------------- scan, start, join

	private static Kind kindOf(Player p)
	{
		final PhantomManager.PhantomData d = PhantomManager.getInstance()._phantoms.get(p.getObjectId());
		if ((d == null) || d.autopilot)
		{
			return Kind.REAL; // a real player's character, on autopilot or not: counted, never moved
		}
		if (d.livingBotId > 0)
		{
			return Kind.LIVING;
		}
		return PhantomPartyManager.getInstance().isRecruit(p) ? Kind.RECRUIT : null;
	}

	/** @return the clan a character fights for: a recruit fights for its owner's clan, whatever the runtime clan state of the recruit itself */
	private static int clanOf(Player p, Kind kind, Player leader)
	{
		return (kind == Kind.RECRUIT) ? ((leader == null) ? 0 : leader.getClanId()) : p.getClanId();
	}

	private static boolean hasWars(int clanId)
	{
		final org.l2jmobius.gameserver.model.clan.Clan clan = (clanId <= 0) ? null : org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan(clanId);
		return (clan != null) && !clan.getWarList().isEmpty();
	}

	/** One cheap pass over the hot living bots' parties and the real players' parties; only parties with a member in a clan that has a war count. */
	private List<Candidate> collect()
	{
		final Map<Party, Boolean> parties = new IdentityHashMap<>();
		for (PhantomManager.PhantomData d : PhantomManager.getInstance()._phantoms.values())
		{
			final Player p = d.player;
			if ((p != null) && (d.livingBotId > 0) && (p.getParty() != null))
			{
				parties.put(p.getParty(), Boolean.TRUE);
			}
		}
		for (Player p : World.getInstance().getPlayers())
		{
			if (p.isInParty() && !PhantomManager.getInstance().isPhantom(p))
			{
				parties.put(p.getParty(), Boolean.TRUE);
			}
		}
		final List<Candidate> out = new ArrayList<>();
		if (LivingClans.warFightPlayers())
		{
			for (Player p : World.getInstance().getPlayers())
			{
				// A real player with no party is a one-man candidate: his side is his clan, nothing of his is moved, his target is his own focus.
				if (!p.isInParty() && !PhantomManager.getInstance().isPhantom(p) && !p.isDead() && (p.getClanId() > 0) && hasWars(p.getClanId()) && !PhantomPvpDriver.warBusy(p))
				{
					final Map<Integer, Player> reps = new LinkedHashMap<>();
					reps.put(p.getClanId(), p);
					out.add(new Candidate(null, p, true, reps));
				}
			}
		}
		for (Party party : parties.keySet())
		{
			final Player leader = party.getLeader();
			if (leader == null)
			{
				continue;
			}
			final Kind leaderKind = kindOf(leader);
			final boolean playerLed = leaderKind == Kind.REAL;
			if ((leaderKind == null) || (leaderKind == Kind.RECRUIT) || (playerLed && !LivingClans.warFightPlayers()) || PhantomPvpDriver.warBusy(leader))
			{
				continue;
			}
			final Map<Integer, Player> reps = new LinkedHashMap<>();
			boolean livingOfLivingClan = false;
			for (Player m : party.getMembers())
			{
				final Kind kind = kindOf(m);
				final int clan = (kind == null) ? 0 : clanOf(m, kind, leader);
				if ((clan <= 0) || !hasWars(clan))
				{
					continue;
				}
				reps.putIfAbsent(clan, (kind == Kind.RECRUIT) ? leader : m);
				livingOfLivingClan |= (kind == Kind.LIVING) && LivingClans.isLivingClanId(clan);
			}
			if (!reps.isEmpty() && (playerLed || livingOfLivingClan))
			{
				out.add(new Candidate(party, leader, playerLed, reps));
			}
		}
		return out;
	}

	private boolean inABattle(Candidate c)
	{
		for (Player m : c.members())
		{
			if (_byOid.containsKey(m.getObjectId()))
			{
				return true;
			}
		}
		return false;
	}

	/** Two parties in sight of each other within {@link WarBattleRules#START_RANGE}, with clans at mutual war, start a battle. */
	private void startBattles(List<Candidate> candidates, long now)
	{
		for (int i = 0; i < candidates.size(); i++)
		{
			final Candidate a = candidates.get(i);
			if (inABattle(a))
			{
				continue;
			}
			for (int j = i + 1; j < candidates.size(); j++)
			{
				final Candidate b = candidates.get(j);
				if (inABattle(a) || inABattle(b) || !inSight(a, b))
				{
					continue;
				}
				final int[] clans = mutualClans(a, b);
				if (clans != null)
				{
					begin(a, b, clans, now);
					break;
				}
			}
		}
	}

	/** @return whether any standing member of one candidate is within {@link WarBattleRules#START_RANGE} of, and sees, any standing member of the other (stops at the first pair) */
	private static boolean inSight(Candidate a, Candidate b)
	{
		for (Player pa : a.members())
		{
			if (pa.isDead())
			{
				continue;
			}
			for (Player pb : b.members())
			{
				if (!pb.isDead() && (pa.getInstanceId() == pb.getInstanceId()) && (pa.calculateDistance2D(pb) <= WarBattleRules.START_RANGE) && GeoEngine.getInstance().canSeeTarget(pa, pb))
				{
					return true;
				}
			}
		}
		return false;
	}

	private static int[] mutualClans(Candidate a, Candidate b)
	{
		for (Map.Entry<Integer, Player> ea : a.clanReps().entrySet())
		{
			for (Map.Entry<Integer, Player> eb : b.clanReps().entrySet())
			{
				if (PhantomPvpDriver.mutualWar(ea.getValue(), eb.getValue()))
				{
					return new int[]
					{
						ea.getKey(),
						eb.getKey()
					};
				}
			}
		}
		return null;
	}

	private void begin(Candidate a, Candidate b, int[] clans, long now)
	{
		final Battle battle = new Battle(_battleIds.incrementAndGet(), now);
		battle.clan[0] = clans[0];
		battle.clan[1] = clans[1];
		battle.town = MapRegionData.getInstance().getClosestTownName(a.leader());
		final boolean aIn = joinParty(battle, a, 0, now, false);
		final boolean bIn = joinParty(battle, b, 1, now, false);
		if (!aIn || !bIn)
		{
			quietAbort(battle, now); // a side had nobody who could be entered: no battle, nothing logged
			return;
		}
		battle.stats[0].partiesAtStart = 1;
		battle.stats[1].partiesAtStart = 1;
		recentre(battle);
		_battles.add(battle);
		LOGGER.info("WarBattles: battle " + battle.id + " began: " + clanName(clans[0]) + " (" + battle.stats[0].partiesAtStart + " party) against " + clanName(clans[1]) + " near " + battle.town + ".");
	}

	private boolean joinParty(Battle b, Candidate c, int side, long now, boolean called)
	{
		final PartyState ps = new PartyState(_partyIds.incrementAndGet(), side, c.party(), (c.party() == null) ? c.leader() : null, c.playerLed(), called, now);
		b.parties.add(ps);
		int added = 0;
		double sx = 0;
		double sy = 0;
		double sz = 0;
		for (Player p : c.members())
		{
			if (addMember(b, ps, p, c.leader(), now))
			{
				added++;
				sx += p.getX();
				sy += p.getY();
				sz += p.getZ();
			}
		}
		if (added == 0)
		{
			b.parties.remove(ps);
			return false;
		}
		ps.startingCount = added;
		ps.holdX = sx / added;
		ps.holdY = sy / added;
		ps.holdZ = sz / added;
		if (called)
		{
			// A called party walks to where its side stands: its hold point is the side's other parties' centre.
			double ox = 0;
			double oy = 0;
			double oz = 0;
			int n = 0;
			for (Member m : b.members.values())
			{
				if ((m.side == side) && (m.party != ps.idx) && !m.player.isDead())
				{
					ox += m.player.getX();
					oy += m.player.getY();
					oz += m.player.getZ();
					n++;
				}
			}
			if (n > 0)
			{
				ps.holdX = ox / n;
				ps.holdY = oy / n;
				ps.holdZ = oz / n;
			}
		}
		return true;
	}

	private boolean addMember(Battle b, PartyState ps, Player p, Player leader, long now)
	{
		final Kind kind = kindOf(p);
		if ((kind == null) || _byOid.containsKey(p.getObjectId()) || (clanOf(p, kind, leader) != b.clan[ps.side]) || PhantomPvpDriver.warBusy(p))
		{
			return false;
		}
		if ((kind == Kind.LIVING) && !LivingPopulationManager.getInstance().holdForWar(p))
		{
			return false; // not a hot living bot any more (or already held by an event)
		}
		final Member m = new Member(p, kind, ps.side, ps.idx, now);
		final ConsumerEventListener hit = new ConsumerEventListener(p, EventType.ON_CREATURE_DAMAGE_RECEIVED, (OnCreatureDamageReceived e) -> onDamage(m, e), this);
		p.addListener(hit);
		m.listeners.add(hit);
		b.members.put(m.oid, m);
		_byOid.put(m.oid, m);
		_battleOf.put(m.oid, b);
		if (m.driven())
		{
			PhantomManager.getInstance().enterWarBattle(p, b.id);
			if (!PhantomManager.getInstance().isWarFighter(p))
			{
				removeMember(b, m, null); // the war fighter loop refused it (a client, an olympian, a duelist...): nothing would drive it, so it is not in the battle
				return false;
			}
		}
		if (kind == Kind.LIVING)
		{
			LivingPopulationManager.getInstance().logBotDecision(PhantomManager.getInstance().livingBotIdOf(p), "Joined a war battle for clan " + clanName(b.clan[ps.side]) + " against clan " + clanName(b.clan[1 - ps.side]) + " near " + b.town);
		}
		return true;
	}

	private void removeMember(Battle b, Member m, String decisionText)
	{
		for (AbstractEventListener l : m.listeners)
		{
			m.player.removeListener(l);
		}
		m.listeners.clear();
		b.members.remove(m.oid);
		_byOid.remove(m.oid);
		_battleOf.remove(m.oid);
		m.order = null;
		if (m.driven())
		{
			PhantomManager.getInstance().leaveWarBattle(m.player);
		}
		if (m.kind == Kind.LIVING)
		{
			final long botId = PhantomManager.getInstance().livingBotIdOf(m.player);
			LivingPopulationManager.getInstance().releaseWar(m.player);
			if ((decisionText != null) && (botId > 0))
			{
				LivingPopulationManager.getInstance().logBotDecision(botId, decisionText);
			}
		}
	}

	// ---------------------------------------------------------------- history listeners (game threads)

	private static Player actingPlayer(Creature c)
	{
		if (c == null)
		{
			return null;
		}
		if (c.isPlayer())
		{
			return c.asPlayer();
		}
		return c.isSummon() ? ((Summon) c).getOwner() : null;
	}

	private void onDamage(Member victim, OnCreatureDamageReceived event)
	{
		final Player actor = actingPlayer(event.getAttacker());
		final Member attacker = (actor == null) ? null : _byOid.get(actor.getObjectId());
		final Battle battle = (attacker == null) ? null : _battleOf.get(attacker.oid);
		if ((attacker == null) || (battle == null) || (battle != _battleOf.get(victim.oid)) || (attacker.side == victim.side))
		{
			return; // monsters, duels outside the battle, another battle nearby and friendly fire are not the battle's output
		}
		final long now = System.currentTimeMillis();
		attacker.dealt.add(now, event.getDamage());
		victim.taken.add(now, event.getDamage());
	}

	/**
	 * Called by the heal effects ({@code Heal}, {@code HealPercent}, {@code HealOverTime}) right after they restore HP: credits the HP actually restored to
	 * the healer's output window when both stand in the same battle. Returns at once for a target in no battle.
	 * @param amount the HP the target really gained (overheal not counted)
	 */
	public static void onHealed(Creature healer, Creature target, double amount)
	{
		final WarBattles w = getInstance();
		if ((amount <= 0) || (target == null) || (healer == null) || w._battleOf.isEmpty())
		{
			return;
		}
		final Battle battle = w._battleOf.get(target.getObjectId());
		if (battle == null)
		{
			return;
		}
		final Player actor = actingPlayer(healer);
		final Member m = (actor == null) ? null : w._byOid.get(actor.getObjectId());
		if ((m != null) && (w._battleOf.get(m.oid) == battle))
		{
			m.healed.add(System.currentTimeMillis(), amount);
		}
	}

	// ---------------------------------------------------------------- one battle, one tick

	private void run(Battle b, long now, List<Candidate> candidates)
	{
		for (Member m : new ArrayList<>(b.members.values()))
		{
			final Player p = m.player;
			if ((World.getInstance().findObject(m.oid) != p) || !p.isOnline() || (!p.isDead() && PhantomPvpDriver.warBusy(p)) || ((m.kind == Kind.LIVING) && (PhantomManager.getInstance().livingBotIdOf(p) <= 0)))
			{
				removeMember(b, m, m.kind == Kind.LIVING ? ("Left a war battle for clan " + clanName(b.clan[m.side]) + " against clan " + clanName(b.clan[1 - m.side]) + " near " + b.town + ": fled") : null);
			}
		}
		if (candidates != null)
		{
			refreshAndJoin(b, now, candidates);
		}
		snapshot(b, now);
		recentre(b);
		final Snapshot snap = b.snap;
		for (int s = 0; s < 2; s++)
		{
			b.emptySince[s] = WarBattleRules.emptySince(b.emptySince[s], WarBattleRules.standingWithinRadius(snap.sides().get(s), b.cx, b.cy), now);
		}
		final long cap = LivingClans.warBattleMaxMillis();
		if (WarBattleRules.isOver(now, b.start, cap, b.emptySince[0], b.emptySince[1]))
		{
			final boolean capped = (now - b.start) >= cap;
			final boolean anyone = (standing(snap.sides().get(0)) > 0) && (standing(snap.sides().get(1)) > 0);
			end(b, now, capped ? "time cap" : (anyone ? "routed" : "wiped"));
			return;
		}
		command(b, now);
	}

	private static int standing(List<WarBattleRules.Fighter> side)
	{
		int n = 0;
		for (WarBattleRules.Fighter f : side)
		{
			if (f.standing())
			{
				n++;
			}
		}
		return n;
	}

	/** New members of the battle's parties join them; other qualifying parties near the centre join their side. */
	private void refreshAndJoin(Battle b, long now, List<Candidate> candidates)
	{
		for (Candidate c : candidates)
		{
			PartyState known = null;
			for (PartyState ps : b.parties)
			{
				if ((ps.party == c.party()) && ((c.party() != null) || (ps.solo == c.leader())))
				{
					known = ps;
					break;
				}
			}
			if (known != null)
			{
				for (Player p : c.members())
				{
					addMember(b, known, p, c.leader(), now);
				}
				continue;
			}
			final boolean a = c.clanReps().containsKey(b.clan[0]);
			final boolean bb = c.clanReps().containsKey(b.clan[1]);
			if ((a == bb) || inABattle(c) || (c.leader().getInstanceId() != 0) || (c.leader().calculateDistance2D((int) b.cx, (int) b.cy, (int) b.cz) > WarBattleRules.JOIN_RANGE))
			{
				continue;
			}
			final int side = a ? 0 : 1;
			if (joinParty(b, c, side, now, false))
			{
				b.stats[side].partiesJoined++;
				LOGGER.info("WarBattles: battle " + b.id + ": a party of " + clanName(b.clan[side]) + " joined.");
			}
		}
	}

	private void recentre(Battle b)
	{
		double x = 0;
		double y = 0;
		double z = 0;
		int n = 0;
		for (Member m : b.members.values())
		{
			if (!m.player.isDead())
			{
				x += m.player.getX();
				y += m.player.getY();
				z += m.player.getZ();
				n++;
			}
		}
		if (n > 0)
		{
			b.cx = x / n;
			b.cy = y / n;
			b.cz = z / n;
		}
	}

	private void noteDeath(Battle b, Member m, long now)
	{
		if (m.deadNoted)
		{
			return;
		}
		m.deadNoted = true;
		final SideStats own = b.stats[m.side];
		own.deaths++;
		if ((m.role == WarBattleRules.Role.HEALER) || (m.role == WarBattleRules.Role.BUFFER))
		{
			own.supportDeaths++;
		}
		final SideStats foe = b.stats[1 - m.side];
		foe.kills++;
		boolean called = false;
		for (PartyState ps : b.parties)
		{
			if ((ps.side != m.side) && (ps.focusOid == m.oid))
			{
				called = true;
				foe.focusKillMillis.add(now - ps.focusSince);
			}
		}
		if (called)
		{
			foe.calledKills++;
		}
	}

	/** @return how far a fighter reaches: a caster the cast range of its main nuke (healer: main heal, buffer: longest buff), the rest their weapon */
	private static double ownRange(Member m)
	{
		return m.reach;
	}

	/** Fills one {@link WarBattleRules.Fighter} per fighter, with the output windows and, for the first 10 s, the stat estimate. */
	private void snapshot(Battle b, long now)
	{
		final double[] pSum = new double[2];
		final double[] mSum = new double[2];
		final int[] n = new int[2];
		for (Member m : b.members.values())
		{
			if (m.player.isDead())
			{
				if (!m.deadNoted)
				{
					noteDeath(b, m, now);
				}
				continue;
			}
			m.deadNoted = false;
			pSum[m.side] += m.player.getPDef(null);
			mSum[m.side] += m.player.getMDef(null, null);
			n[m.side]++;
		}
		final Map<Integer, List<WarBattleRules.Fighter>> parties = new HashMap<>();
		final List<List<WarBattleRules.Fighter>> sides = List.of(new ArrayList<>(), new ArrayList<>());
		for (Member m : b.members.values())
		{
			final Player p = m.player;
			final int foe = 1 - m.side;
			final double avgP = (n[foe] > 0) ? (pSum[foe] / n[foe]) : DEFAULT_DEFENCE;
			final double avgM = (n[foe] > 0) ? (mSum[foe] / n[foe]) : DEFAULT_DEFENCE;
			final double hpCp = p.getCurrentHp() + p.getCurrentCp();
			m.hpHistory.addLast(new double[]
			{
				now,
				hpCp
			});
			// Keep the newest sample that is at least 3 s old (or the oldest there is) at the head: that is the HP + CP of 3 s ago.
			while (m.hpHistory.size() > 1)
			{
				final java.util.Iterator<double[]> it = m.hpHistory.iterator();
				it.next();
				if (it.next()[0] > (now - 3000))
				{
					break;
				}
				m.hpHistory.removeFirst();
			}
			double dealt = m.dealt.sum(now, KEEP_MILLIS);
			if ((now - m.joinedAt) < KEEP_MILLIS)
			{
				dealt = estimatedOutput(m, m.magic ? avgM : avgP);
			}
			final WorldObject target = p.getTarget();
			final WarBattleRules.Fighter f = new WarBattleRules.Fighter(m.oid, m.side, m.party, m.role, p.getX(), p.getY(), p.getCurrentHp(), p.getMaxHp(), p.getCurrentCp(), p.getMaxCp(), p.getCurrentMp(), p.getMaxMp(), p.getPDef(null), p.getMDef(null, null), m.magic, (target == null) ? 0 : target.getObjectId(), p.isCastingNow(), p.isDead(), p.isInvul(), dealt, m.healed.sum(now, KEEP_MILLIS), m.taken.sum(now, 3000), m.hpHistory.peekFirst()[1]);
			sides.get(m.side).add(f);
			parties.computeIfAbsent(m.party, k -> new ArrayList<>()).add(f);
		}
		final Map<Integer, List<WarBattleRules.Fighter>> frozen = new HashMap<>();
		for (Map.Entry<Integer, List<WarBattleRules.Fighter>> e : parties.entrySet())
		{
			frozen.put(e.getKey(), Collections.unmodifiableList(e.getValue()));
		}
		b.snap = new Snapshot(frozen, List.of(Collections.unmodifiableList(sides.get(0)), Collections.unmodifiableList(sides.get(1))));
	}

	/**
	 * Output over a full window against the enemy's average defence, from the server's own formulas. Physical: P.Atk and the weapon's real swing time
	 * ({@link ColdHits#swingMs}, the bow's reuse included). Magic: the main nuke's power with {@code Formulas.calcMagicDam}'s base, over its cast cycle
	 * (cast time at the fighter's M.Atk speed, or its reuse if longer). Healers and buffers deal none; a magic fighter with no attack spell gets none.
	 */
	private static double estimatedOutput(Member m, double enemyDefence)
	{
		if ((m.role == WarBattleRules.Role.HEALER) || (m.role == WarBattleRules.Role.BUFFER))
		{
			return 0;
		}
		final Player p = m.player;
		if (m.magic)
		{
			if (m.nuke == null)
			{
				return 0;
			}
			final double perCast = WarBattleRules.estimatedCastDamage(p.getMAtk(null, null), m.nuke.getPower(), enemyDefence);
			return (perCast / castCycleSeconds(p, m.nuke)) * WarBattleRules.OUTPUT_WINDOW_SECONDS;
		}
		return WarBattleRules.estimatedDps(p.getPAtk(null), 1000.0 / Math.max(1, ColdHits.swingMs(p)), enemyDefence) * WarBattleRules.OUTPUT_WINDOW_SECONDS;
	}

	/** @return seconds between two uses of a magic skill: its cast time (Creature.beginCast) or its reuse (Creature.beginCast's reuse), whichever is longer */
	private static double castCycleSeconds(Player p, Skill skill)
	{
		int castMs = skill.getHitTime() + skill.getCoolTime();
		if (!skill.isStatic())
		{
			castMs = Formulas.calcAtkSpd(p, skill, castMs);
		}
		if (p.isChargedShot(ShotType.SPIRITSHOTS) || p.isChargedShot(ShotType.BLESSED_SPIRITSHOTS))
		{
			castMs = (int) (0.7 * castMs);
		}
		castMs = Math.max(550, castMs);
		double reuseMs = skill.getReuseDelay();
		if (!skill.isStaticReuse() && !skill.isStatic())
		{
			reuseMs = (int) (reuseMs * p.calcStat(Stat.MAGIC_REUSE_RATE, 1, null, null));
			reuseMs *= 333f / p.getMAtkSpd();
		}
		return WarBattleRules.castCycleSeconds(castMs, reuseMs);
	}

	// ---------------------------------------------------------------- commander and tacticians

	private void command(Battle b, long now)
	{
		final Snapshot snap = b.snap;
		final double[] strength =
		{
			WarBattleRules.strength(snap.sides().get(0)),
			WarBattleRules.strength(snap.sides().get(1))
		};
		for (int side = 0; side < 2; side++)
		{
			final double ratio = WarBattleRules.ratio(strength[side], strength[1 - side]);
			final double shift = LivingClans.warBoldness(b.clan[side]);
			boolean fellBack = false;
			for (PartyState ps : new ArrayList<>(b.parties))
			{
				if (ps.side == side)
				{
					fellBack |= tactician(b, ps, snap, strength[side], strength[1 - side], shift, now);
				}
			}
			if ((ratio < WarBattleRules.FALL_BACK_LINE) || fellBack)
			{
				callClan(b, side, ratio, now);
			}
		}
	}

	/** @return whether the party went to FALL_BACK this tick */
	private boolean tactician(Battle b, PartyState ps, Snapshot snap, double ownStrength, double enemyStrength, double shift, long now)
	{
		final List<WarBattleRules.Fighter> party = snap.parties().getOrDefault(ps.idx, List.of());
		final List<WarBattleRules.Fighter> enemies = snap.sides().get(1 - ps.side);
		final List<WarBattleRules.Fighter> standing = new ArrayList<>();
		final Map<Integer, WarBattleRules.Fighter> byId = new HashMap<>();
		for (WarBattleRules.Fighter f : party)
		{
			byId.put(f.id(), f);
			if (f.standing())
			{
				standing.add(f);
			}
		}
		// Where the party and the enemy stand.
		double pcx = ps.holdX;
		double pcy = ps.holdY;
		double pcz = ps.holdZ;
		double hpShare = 0;
		if (!standing.isEmpty())
		{
			pcx = 0;
			pcy = 0;
			pcz = 0;
			for (WarBattleRules.Fighter f : standing)
			{
				pcx += f.x();
				pcy += f.y();
				pcz += b.members.get(f.id()).player.getZ();
				hpShare += f.hpShare();
			}
			pcx /= standing.size();
			pcy /= standing.size();
			pcz /= standing.size();
			hpShare /= standing.size();
		}
		double ex = 0;
		double ey = 0;
		int en = 0;
		double fx = 0;
		double fy = 0;
		int fn = 0;
		double meleeReach = WarBattleRules.DEFAULT_MELEE_REACH;
		int aoeCasters = 0;
		for (WarBattleRules.Fighter e : enemies)
		{
			if (!e.standing())
			{
				continue;
			}
			ex += e.x();
			ey += e.y();
			en++;
			if (e.role().band() == WarBattleRules.Band.FRONT)
			{
				fx += e.x();
				fy += e.y();
				fn++;
			}
			final Member em = _byOid.get(e.id());
			if (em != null)
			{
				if (e.role().isMelee())
				{
					meleeReach = Math.max(meleeReach, ownRange(em));
				}
				if (em.hasAoe)
				{
					aoeCasters++;
				}
			}
		}
		final double ecx = (en > 0) ? (ex / en) : b.cx;
		final double ecy = (en > 0) ? (ey / en) : b.cy;
		final double frontX = (fn > 0) ? (fx / fn) : ecx;
		final double frontY = (fn > 0) ? (fy / fn) : ecy;
		double faceX = ecx - pcx;
		double faceY = ecy - pcy;
		final double faceLen = Math.hypot(faceX, faceY);
		final double ux = (faceLen > 1e-9) ? (faceX / faceLen) : 1;
		final double uy = (faceLen > 1e-9) ? (faceY / faceLen) : 0;
		faceX = ux;
		faceY = uy;

		// Hold point (a player-led party stands where its leader stands) and the rally point behind it.
		final Player leader = ps.leader();
		if (ps.playerLed && (leader != null) && !leader.isDead() && b.members.containsKey(leader.getObjectId()))
		{
			ps.holdX = leader.getX();
			ps.holdY = leader.getY();
			ps.holdZ = leader.getZ();
		}
		final double rallyX = ps.holdX - (ux * WarBattleRules.RALLY_DISTANCE);
		final double rallyY = ps.holdY - (uy * WarBattleRules.RALLY_DISTANCE);
		final double rallyZ = GeoEngine.getInstance().getHeight((int) rallyX, (int) rallyY, (int) ps.holdZ);

		// Stance: the leader's order, else the commander's.
		final WarBattleRules.Stance before = ps.stance;
		final WarBattleRules.Stance order = ps.playerOrder;
		WarBattleRules.Stance next;
		if (order != null)
		{
			next = order;
		}
		else
		{
			final boolean atRally = Math.hypot(pcx - rallyX, pcy - rallyY) <= WarBattleRules.RALLY_SLACK;
			next = WarBattleRules.commanderStance(WarBattleRules.nextStance(new WarBattleRules.StanceInput(ps.stance, ownStrength, enemyStrength, shift, WarBattleRules.healersDownOrDry(party), atRally, hpShare, (ps.stance == WarBattleRules.Stance.REGROUP) ? (now - ps.stanceSince) : 0, standing.size(), ps.startingCount)), ps.playerLed);
		}
		if (next != before)
		{
			if (((before == WarBattleRules.Stance.REGROUP) || (before == WarBattleRules.Stance.FALL_BACK)) && (next == WarBattleRules.Stance.ENGAGE))
			{
				b.stats[ps.side].waves++;
			}
			ps.stance = next;
			ps.stanceSince = now;
		}
		final WarBattleRules.Stance stance = ps.stance;
		final boolean retreat = (stance == WarBattleRules.Stance.FALL_BACK) || (stance == WarBattleRules.Stance.REGROUP) || (stance == WarBattleRules.Stance.ROUT);

		// Focus.
		int focus = 0;
		if (!retreat)
		{
			final List<WarBattleRules.Fighter> dealers = new ArrayList<>();
			final Map<Integer, Double> reach = new HashMap<>();
			for (WarBattleRules.Fighter f : standing)
			{
				if (f.role().isDealer())
				{
					dealers.add(f);
					reach.put(f.id(), ownRange(b.members.get(f.id())) + FOCUS_APPROACH);
				}
			}
			WarBattleRules.Fighter previous = null;
			int leaderTarget = 0;
			for (WarBattleRules.Fighter e : enemies)
			{
				if (e.id() == ps.focusOid)
				{
					previous = e;
				}
				if (ps.playerLed && (leader != null) && e.standing() && !e.invulnerable() && (leader.getTarget() != null) && (leader.getTarget().getObjectId() == e.id()))
				{
					leaderTarget = e.id();
				}
			}
			final boolean outHealed = (previous != null) && previous.standing() && ((now - ps.focusSince) >= WarBattleRules.OUT_HEALED_MIN_FOCUS_MILLIS) && (previous.damageTaken3s() > 0) && (previous.hpCp() >= previous.hpCp3sAgo());
			focus = (leaderTarget != 0) ? leaderTarget : WarBattleRules.chooseFocus(dealers, reach, enemies, ps.focusOid, now - ps.focusSince);
			if (focus != ps.focusOid)
			{
				if ((ps.focusOid != 0) && (focus != 0) && (previous != null) && previous.standing())
				{
					b.stats[ps.side].switches++;
					if (outHealed)
					{
						b.stats[ps.side].outHealedSwitches++;
					}
				}
				ps.focusOid = focus;
				ps.focusSince = now;
			}
			announce(b, ps, leader, focus);
		}
		else
		{
			ps.focusOid = 0;
		}

		// Early release: the dead nobody can rez any more, and a routed party that has walked away.
		boolean sideRezzer = false;
		for (WarBattleRules.Fighter f : snap.sides().get(ps.side))
		{
			final Member sm = b.members.get(f.id());
			sideRezzer |= f.standing() && (sm != null) && sm.hasRez;
		}
		for (Member m : new ArrayList<>(b.members.values()))
		{
			if (m.party != ps.idx)
			{
				continue;
			}
			final String where = " near " + b.town + ": ";
			final String tail = "Fought for clan " + clanName(b.clan[m.side]) + " against clan " + clanName(b.clan[1 - m.side]) + where;
			if (m.player.isDead())
			{
				if (WarBattleRules.shouldReleaseDead(stance, Math.hypot(m.player.getX() - pcx, m.player.getY() - pcy), sideRezzer))
				{
					removeMember(b, m, tail + "fell"); // noteDeath already counted it
				}
			}
			else if ((stance == WarBattleRules.Stance.ROUT) && WarBattleRules.shouldReleaseRouted(now, ps.stanceSince, Math.hypot(m.player.getX() - b.cx, m.player.getY() - b.cy)))
			{
				removeMember(b, m, tail + "fled");
			}
		}
		// The fighters just released are out of b.members: the lists below must not hold them.
		standing.removeIf(f -> !b.members.containsKey(f.id()));
		byId.keySet().removeIf(id -> !b.members.containsKey(id));

		// Peels: a melee fighter takes an enemy that is on our back band.
		final List<WarBattleRules.Fighter> back = new ArrayList<>();
		final Set<Integer> backIds = new HashSet<>();
		final Set<Integer> tauntIds = new HashSet<>();
		for (WarBattleRules.Fighter f : standing)
		{
			if (f.role().band() == WarBattleRules.Band.BACK)
			{
				back.add(f);
				backIds.add(f.id());
			}
			if (b.members.get(f.id()).hasTaunt)
			{
				tauntIds.add(f.id());
			}
		}
		final Map<Integer, Integer> peelerThreat = new HashMap<>(); // peeler oid -> threat oid
		final Map<Integer, WarBattleRules.Fighter> enemyById = new HashMap<>();
		for (WarBattleRules.Fighter e : enemies)
		{
			enemyById.put(e.id(), e);
		}
		if (!retreat)
		{
			ps.peels.entrySet().removeIf(e -> WarBattleRules.shouldReleasePeel(enemyById.get(e.getKey()), back) || !byId.containsKey(e.getValue()) || !byId.get(e.getValue()).standing());
			final Set<Integer> busy = new HashSet<>(ps.peels.values());
			for (WarBattleRules.Fighter threat : WarBattleRules.threats(enemies, back))
			{
				if (!ps.peels.containsKey(threat.id()))
				{
					final int peeler = WarBattleRules.pickPeeler(threat, standing, busy, tauntIds);
					if (peeler != 0)
					{
						ps.peels.put(threat.id(), peeler);
						busy.add(peeler);
					}
				}
			}
			for (Map.Entry<Integer, Integer> e : ps.peels.entrySet())
			{
				peelerThreat.put(e.getValue(), e.getKey());
			}
		}
		else
		{
			ps.peels.clear();
		}

		// Slots: per band (one group while retreating), bots only; a real player stands where he likes.
		final Map<Integer, double[]> slots = new HashMap<>();
		final double spacing = WarBattleRules.spacing(aoeCasters);
		final double anchorX;
		final double anchorY;
		final double anchorZ;
		if (retreat)
		{
			anchorX = rallyX;
			anchorY = rallyY;
			anchorZ = rallyZ;
		}
		else if (!ps.playerLed && (stance == WarBattleRules.Stance.ENGAGE))
		{
			anchorX = frontX;
			anchorY = frontY;
			anchorZ = ps.holdZ;
		}
		else
		{
			anchorX = ps.holdX + (ux * HOLD_FRONT_REFERENCE);
			anchorY = ps.holdY + (uy * HOLD_FRONT_REFERENCE);
			anchorZ = ps.holdZ;
		}
		final Map<Object, List<Member>> groups = new LinkedHashMap<>();
		for (WarBattleRules.Fighter f : standing)
		{
			final Member m = b.members.get(f.id());
			if (m.driven())
			{
				groups.computeIfAbsent(retreat ? "all" : f.role().band(), k -> new ArrayList<>()).add(m);
			}
		}
		for (List<Member> group : groups.values())
		{
			group.sort((x, y) -> Integer.compare(x.oid, y.oid));
			for (int i = 0; i < group.size(); i++)
			{
				final Member m = group.get(i);
				final double distance = retreat ? 0 : WarBattleRules.desiredDistance(m.role, ownRange(m), meleeReach, m.songRadius);
				final double[] xy = WarBattleRules.slotPosition(anchorX, anchorY, faceX, faceY, distance, i, group.size(), spacing);
				slots.put(m.oid, new double[]
				{
					xy[0],
					xy[1],
					GeoEngine.getInstance().getHeight((int) xy[0], (int) xy[1], (int) anchorZ)
				});
			}
		}

		// Orders.
		for (Member m : b.members.values())
		{
			if ((m.party != ps.idx) || !m.driven())
			{
				continue;
			}
			final double[] slot = slots.getOrDefault(m.oid, new double[]
			{
				rallyX,
				rallyY,
				rallyZ
			});
			final int peelThreat = peelerThreat.getOrDefault(m.oid, 0);
			int ccTarget = 0;
			int ccSkill = 0;
			final WarBattleRules.Fighter self = byId.get(m.oid);
			if (!retreat && (self != null) && self.standing() && !m.ccSkills.isEmpty())
			{
				for (Map.Entry<WarBattleRules.CcKind, Integer> e : m.ccSkills.entrySet())
				{
					final Skill skill = m.player.getKnownSkill(e.getValue());
					if ((skill == null) || m.player.isSkillDisabled(skill) || (m.player.getCurrentMp() < skill.getMpConsume()))
					{
						continue;
					}
					final WarBattleRules.CcKind kind = e.getKey();
					final int target = WarBattleRules.pickCcTarget(enemies, focus, backIds, kind, id -> ccBlocked(ps.side, id, kind, now, m.oid));
					if ((target != 0) && _claims.claim(ps.side, target, kind, now, m.oid, CC_HOLD_MILLIS))
					{
						ccTarget = target;
						ccSkill = skill.getId();
						break;
					}
				}
			}
			int target = retreat ? 0 : ((peelThreat != 0) ? peelThreat : focus);
			if (!retreat && (peelThreat == 0) && (self != null) && self.standing() && m.role.isMelee() && (m.role.band() == WarBattleRules.Band.FRONT))
			{
				target = WarBattleRules.pickMeleeTarget(self, enemyById.get(focus), enemies, faceX, faceY); // in range of the focus it takes it, else the nearest enemy in front of it
			}
			m.order = new Order(b.id, target, focus, m.role.band(), stance, (int) slot[0], (int) slot[1], (int) slot[2], (int) rallyX, (int) rallyY, (int) rallyZ, ccTarget, ccSkill, !retreat && (peelThreat != 0));
		}
		return (before != WarBattleRules.Stance.FALL_BACK) && (stance == WarBattleRules.Stance.FALL_BACK);
	}

	/** A target another caster holds, or that already has this kind of control on it. */
	private boolean ccBlocked(int side, int targetId, WarBattleRules.CcKind kind, long now, int casterOid)
	{
		if (_claims.isHeldByOther(side, targetId, kind, now, casterOid))
		{
			return true;
		}
		final Member target = _byOid.get(targetId);
		if (target == null)
		{
			return true;
		}
		final Player p = target.player;
		switch (kind)
		{
			case SLEEP:
			{
				return p.isSleeping();
			}
			case STUN:
			{
				return p.isStunned() || p.isParalyzed();
			}
			case ROOT:
			{
				return p.isRooted();
			}
			default:
			{
				return p.isMuted();
			}
		}
	}

	/** A bot-led party's leader calls its focus in party chat, once per focus. */
	private void announce(Battle b, PartyState ps, Player leader, int focus)
	{
		if ((focus == 0) || (focus == ps.announcedFocus) || ps.playerLed || (leader == null) || leader.isDead())
		{
			return;
		}
		final Member lm = b.members.get(leader.getObjectId());
		final Member target = _byOid.get(focus);
		if ((lm == null) || !lm.driven() || (target == null))
		{
			return;
		}
		ps.announcedFocus = focus;
		ps.party.broadcastCreatureSay(new CreatureSay(leader, ChatType.PARTY, leader.getName(), "assist " + target.name), leader);
	}

	/** A losing side (or one with a party falling back) calls its clan's other hot parties within the call range; they join at once and walk to their slots. */
	private void callClan(Battle b, int side, double ratio, long now)
	{
		if ((now - b.lastCall[side]) < WarBattleRules.CALL_INTERVAL_MILLIS)
		{
			return;
		}
		b.lastCall[side] = now;
		int called = 0;
		for (Candidate c : collect())
		{
			if (!c.clanReps().containsKey(b.clan[side]) || c.clanReps().containsKey(b.clan[1 - side]) || inABattle(c) || (c.leader().getInstanceId() != 0) || (c.leader().calculateDistance2D((int) b.cx, (int) b.cy, (int) b.cz) > LivingClans.warBattleCallRange()))
			{
				continue;
			}
			if (joinParty(b, c, side, now, true))
			{
				b.stats[side].partiesJoined++;
				called++;
			}
		}
		LOGGER.info("WarBattles: battle " + b.id + ": " + clanName(b.clan[side]) + " called its clan (strength ratio " + String.format("%.2f", ratio) + "); " + called + " part" + ((called == 1) ? "y" : "ies") + " joined.");
	}

	// ---------------------------------------------------------------- end

	private void quietAbort(Battle b, long now)
	{
		for (Member m : new ArrayList<>(b.members.values()))
		{
			removeMember(b, m, null);
		}
	}

	private void end(Battle b, long now, String how)
	{
		final Snapshot snap = b.snap;
		final int[] left =
		{
			standing(snap.sides().get(0)),
			standing(snap.sides().get(1))
		};
		final String[] result = new String[2];
		for (int s = 0; s < 2; s++)
		{
			final boolean empty = b.emptySince[s] != WarBattleRules.NOT_EMPTY;
			final boolean foeEmpty = b.emptySince[1 - s] != WarBattleRules.NOT_EMPTY;
			if ("time cap".equals(how))
			{
				result[s] = (left[s] == left[1 - s]) ? "drew" : ((left[s] > left[1 - s]) ? "won" : "lost");
			}
			else if (empty || foeEmpty)
			{
				result[s] = (empty && !foeEmpty) ? "lost" : ((!empty && foeEmpty) ? "won" : "lost");
			}
			else
			{
				result[s] = "ended early";
			}
		}
		for (Member m : new ArrayList<>(b.members.values()))
		{
			String what = result[m.side];
			if ("lost".equals(what) && !m.player.isDead())
			{
				what = "fled";
			}
			removeMember(b, m, "Fought for clan " + clanName(b.clan[m.side]) + " against clan " + clanName(b.clan[1 - m.side]) + " near " + b.town + ": " + what);
		}
		_battles.remove(b);
		LOGGER.info("WarBattles: battle " + b.id + " ended (" + how + ") after " + ((now - b.start) / 1000) + " s: " + clanName(b.clan[0]) + " against " + clanName(b.clan[1]) + " near " + b.town + "; parties at start " + b.stats[0].partiesAtStart + " / " + b.stats[1].partiesAtStart + ", joined later " + b.stats[0].partiesJoined + " / " + b.stats[1].partiesJoined + "; " + sideSummary(b, 0, now) + "; " + sideSummary(b, 1, now));
	}

	private String sideSummary(Battle b, int side, long now)
	{
		final SideStats s = b.stats[side];
		final double minutes = Math.max(1.0 / 60, (now - b.start) / 60_000.0);
		return clanName(b.clan[side]) + ": median focus time to kill " + (WarBattleRules.median(s.focusKillMillis) / 1000) + " s, " + percent(s.calledKills, s.kills) + " of " + s.kills + " kills on called targets, " + String.format("%.1f", s.switches / minutes) + " focus switches/min (" + s.outHealedSwitches + " out-healed), healer+buffer deaths " + percent(s.supportDeaths, s.deaths) + " of " + s.deaths + ", waves " + s.waves + ", rezzes " + s.rezzes;
	}

	private static String percent(int part, int whole)
	{
		return (whole <= 0) ? "0%" : (Math.round((100.0 * part) / whole) + "%");
	}

	private static String clanName(int clanId)
	{
		final org.l2jmobius.gameserver.model.clan.Clan clan = org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan(clanId);
		return (clan == null) ? ("#" + clanId) : clan.getName();
	}

	public static WarBattles getInstance()
	{
		return SingletonHolder.INSTANCE;
	}

	private static class SingletonHolder
	{
		protected static final WarBattles INSTANCE = new WarBattles();
	}
}
