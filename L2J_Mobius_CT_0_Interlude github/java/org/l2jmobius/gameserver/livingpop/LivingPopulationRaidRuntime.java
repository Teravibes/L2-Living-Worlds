/*
 * Copyright (c) 2013 L2jMobius
 *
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
package org.l2jmobius.gameserver.livingpop;

import org.l2jmobius.gameserver.livingpop.LivingPopulationManager.ColdSide;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.IntToLongFunction;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.actor.npc.attackable.OnAttackableKill;
import org.l2jmobius.gameserver.model.events.listeners.AbstractEventListener;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.npc.DropGroupHolder;
import org.l2jmobius.gameserver.model.actor.holders.npc.DropHolder;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;

/** Native cold-body and raid measurement resource ownership on the existing dispatch paths. */
final class LivingPopulationRaidRuntime
{
	interface Host
	{
		ZoneCatalog catalog();
		int coldModel();
		LivingPopulationConfig config();
		ColdBotDao dao();
		HotColdHandoff handoff();
		RaidDirector.Config raidConfig();
		int raidLootPercent();

		/** @return whether special raid loot is sold to the town trader at once (RaidLootToTrader), not taken into the raider's bag */
		default boolean raidLootToTrader()
		{
			return false;
		}
		RaidDirector raids();
		Random random();
		ShotDemand shotDemand();
		boolean stockSaving();
		ColdLife.Storage storage();
		TownStock townStock();
		boolean townStockShops();
		TravelConfig travelConfig();
		WantedList wanted();
		List<org.l2jmobius.gameserver.model.skill.Skill> partyBuffsOn(ColdBot bot, List<ColdBot> party, Map<Long, List<org.l2jmobius.gameserver.model.skill.Skill>> gives);
		int shotOf(ColdBot bot, int tierStep);
		List<SkillPlanner.Entry> skillTree(int classId);
		boolean specialRaidLoot(ItemTemplate item);
		boolean usesBlessed(ColdBot bot);
	}
	private final Host _host;
	private static final Logger LOGGER = Logger.getLogger(LivingPopulationManager.class.getName());

	static
	{
		RaidDirector.curseLevelOf = LivingPopulationRaidRuntime::curseLevel;
	}

	/** The Orc Shaman class id: the first class of the Warcryer line. */
	private static final int ORC_SHAMAN = 50;

	/**
	 * A raid seat (0 tank, 1 damage, 2 buffer, 3 healer): the party seat, except that an Orc Shaman sits as the buffer (FPC-796). It casts the party chants
	 * from level 20 (Chant of Shielding, Fire, Life, then Flame Chant, Pa'agrian Gift, Blessings of Pa'agrio) and the live party AI already plays it as
	 * one, but the hunting model counts only 2nd class buffers, so a raid below level 40 never had a buffer seat filled.
	 */
	static int raidSeat(int classId)
	{
		return (classId == ORC_SHAMAN) ? 2 : ZoneCombat.seatOf(classId);
	}

	/** @return the lowest level among a world boss and the minions it brings (its "Privates"), whose raid curse a member must stay under (FPC-792) */
	static int curseLevel(RaidDirector.BossInfo boss)
	{
		int lowest = boss.level();
		if (boss.kind() != RaidDirector.Kind.WORLD)
		{
			return lowest;
		}
		final NpcTemplate template = NpcData.getInstance().getTemplate(boss.id());
		if ((template == null) || (template.getParameters() == null))
		{
			return lowest;
		}
		for (org.l2jmobius.gameserver.model.actor.holders.npc.MinionHolder minion : template.getParameters().getMinionList("Privates"))
		{
			final NpcTemplate minionTemplate = NpcData.getInstance().getTemplate(minion.getId());
			if ((minionTemplate != null) && (minion.getCount() > 0))
			{
				lowest = Math.min(lowest, minionTemplate.getLevel());
			}
		}
		return lowest;
	}
	LivingPopulationRaidRuntime(Host host) { _host = host; }
	Map<Long, RaidPlanner.Phase> raidShotRate() { return _raidShotRate; }
	Map<Long, double[]> raidPetUpkeep() { return _raidPetUpkeep; }
	int raidPendingCount() { return _raidPendingCount; }
	void raidBossesLoaded(boolean value) { _raidBossesLoaded = value; }
	void clearBeastRoll(long id) { _beastRolls.remove(id); }
	/**
	 * The last reason logged for each grand boss's lair, so a reason is logged when it changes and not at every look. Kept here and not in
	 * {@link RaidHost}: a new host is made for every survey, so a map in it started empty each time and every boss was logged every few minutes.
	 */
	private final Map<Integer, String> _lairNotes = new java.util.concurrent.ConcurrentHashMap<>();
	RaidHost raidHost(ZoneCombat model) { return new RaidHost(model); }
	SiegeBodies siegeBodies(ZoneCombat model) { return new SiegeBodies(model); }
	SiegeBodies siegeBodies(RaidHost host) { return new SiegeBodies(host._model); }

	private final Map<String, Map<Integer, ColdMatchup.Row>> _coldRows = new LinkedHashMap<>(256, 0.75f, true)
	{
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Map<Integer, ColdMatchup.Row>> eldest)
		{
			return size() > 4096;
		}
	};


	private boolean _raidBossesLoaded;


	RaidPlanner.Member duelist4(ColdBot bot, RaidDirector.BossInfo reference, ColdLife.Context life, RaidHost host, SiegeBodies bodies)
	{
		final RaidPlanner.Phase shotRate = _raidShotRate.get(bot.getId());
		final double[] petUpkeep = _raidPetUpkeep.get(bot.getId());
		final RaidPlanner.Member measured;
		try
		{
			measured = host.build(bot, reference, life, true, true);
		}
		finally
		{
			if (shotRate == null)
			{
				_raidShotRate.remove(bot.getId());
			}
			else
			{
				_raidShotRate.put(bot.getId(), shotRate);
			}
			if (petUpkeep == null)
			{
				_raidPetUpkeep.remove(bot.getId());
			}
			else
			{
				_raidPetUpkeep.put(bot.getId(), petUpkeep);
			}
		}
		if (measured == null)
		{
			return null;
		}
		final double[] potions = host.tankPotions(bot, true);
		final RaidPlanner.Member own = new RaidPlanner.Member(measured.id(), measured.seat(), measured.dps(), measured.hp(), measured.pDef(), measured.healPerSecond(), measured.buff(), measured.plainDps(), measured.shotSeconds(), potions[0], potions[1], measured.mDef(), measured.magicShare(), measured.shotPhase(), measured.plainPhase());
		return own.withMDef(bodies.mDef(bot, life)).withMagicShare(bodies.magicShare(bot));
	}

	ColdOlympiad.Duelist duelist(ColdBot bot, ColdBot foe, ColdLife.Context life, RaidHost host, SiegeBodies bodies)
	{
		final RaidDirector.BossInfo plain = new RaidDirector.BossInfo(0, foe.getName(), foe.getLevel(), 1.0, 1.0, 1.0, 1.0, 1.0, 300, null, 0L, 0L, List.of(), 0.0, 0.0, List.of());
		final RaidPlanner.Member foeSelf = host.build(foe, plain, life, true, false);
		if (foeSelf == null)
		{
			return null;
		}
		final ZoneCombat.Stats foeStats = ColdLife.statsOf(foe, life.gear(), host._model);
		final RaidDirector.BossInfo asBoss = new RaidDirector.BossInfo(0, foe.getName(), foe.getLevel(), foeSelf.hp(), foeSelf.pDef(), bodies.mDef(foe, life), foeStats.attack(), foeStats.attack(), 300, null, 0L, 0L, List.of(), 0.0, 0.0, List.of());
		final RaidPlanner.Member self = host.build(bot, asBoss, life, true, false);
		return (self == null) ? null : new ColdOlympiad.Duelist(self.dps(), self.hp(), self.healPerSecond() + self.potionHps());
	}

	private static final class RaidMeasures
	{
		/** Its plain 4.0 numbers ({@code FourRaid}) by boss and pet out or not: bounded by twice the raid bosses the server has, so no cap is needed. */
		final Map<String, Object> done = new HashMap<>();
		/**
		 * Its buff gains by boss and buff set (any party it is planned into can give a new set): an LRU of 128 a body, the bound the shared map had
		 * before plain and gain keys were split, so gains can no longer push its plain numbers out.
		 */
		final Map<String, Object> gains = new LinkedHashMap<>(16, 0.75f, true)
		{
			private static final long serialVersionUID = 1L;

			@Override
			protected boolean removeEldestEntry(Map.Entry<String, Object> eldest)
			{
				return size() > 128;
			}
		};
		/** Keys queued to the measurer. */
		final Set<String> pending = new HashSet<>();
	}

	private static final int RAID_MEASURE_QUEUE = 2048;


	private final Map<Player, RaidMeasures> _raidMeasures = new java.util.IdentityHashMap<>();

	/**
	 * The raid measures of hunting bodies that fell out of {@link #_coldBodies}, by the body's key (FPC-568). A bot whose body is built again in the
	 * same state (same level, gear, skills, shots and buffs: the same key) gets its measures back instead of being measured from the start. Before,
	 * with a few hundred bots the 512 bodies turned over all the time and every body that fell out took its measures with it, so the measurer
	 * never caught up. Bounded, eldest out; a changed bot has a new key and is measured again, as it must.
	 */
	private final Map<String, RaidMeasures> _retiredMeasures = new LinkedHashMap<>(64, 0.75f, true)
	{
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, RaidMeasures> eldest)
		{
			return size() > RETIRED_MEASURES;
		}
	};

	private static final int RETIRED_MEASURES = 1024;

	/** Bodies whose measures were kept when they fell out, and bodies that got them back, since the last read (FPC-568 log). Under ColdBody.class. */
	private int _measuresKept;
	private int _measuresBack;

	/**
	 * Why raid measures do not stick (FPC-575, log only): measure jobs that ran after their body had left the body cache (dropped, nothing
	 * stored), measures stored, hunting bodies built and bodies pushed out of the cache, since the last read. Under ColdBody.class.
	 */
	private int _jobsDropped;
	private int _jobsStored;
	private int _bodiesBuilt;
	private int _bodiesEvicted;

	/** @return "kept/back" since the last call, for the measuring log line, and starts the counts again */
	String takeMeasureReuse()
	{
		synchronized (ColdBody.class)
		{
			final String out = _measuresKept + " kept, " + _measuresBack + " reused; " + _jobsStored + " measures stored, " + _jobsDropped + " dropped because their body had left the cache; body cache " + _coldBodies.size() + " of " + COLD_BODY_CACHE + ", " + _bodiesBuilt + " built and " + _bodiesEvicted + " pushed out";
			_measuresKept = 0;
			_measuresBack = 0;
			_jobsDropped = 0;
			_jobsStored = 0;
			_bodiesBuilt = 0;
			_bodiesEvicted = 0;
			return out;
		}
	}

	/** How many hunting bodies the cache holds. */
	private static final int COLD_BODY_CACHE = 512;


	private final Map<Integer, org.l2jmobius.gameserver.model.actor.instance.Monster> _raidBossBodies = new HashMap<>();


	private final Map<String, long[]> _raidFails = new HashMap<>();


	private static final int RAID_FAIL_LIMIT = 3;


	private int _raidPendingCount;


	private int _raidGainsQueued;


	private int _raidGainBoss;


	private final Map<Integer, Long> _raidGainWaiting = new LinkedHashMap<>();


	private boolean _raidGainZeroLogged;


	private final Map<Long, RaidPlanner.Phase> _raidShotRate = new ConcurrentHashMap<>();

	/** Each bot's body at its last raid damage measure, for the raid check's dealers line (FPC-571). One short string a bot. */
	private final Map<Long, String> _raidNotes = new ConcurrentHashMap<>();

	/**
	 * Each bot's damage a second by the 2.0 formula at 85% against the boss it was last checked for, and whether that number stood in for a measure
	 * not done yet (FPC-573): the dealers line's cross-check. {formula, 1 when counted in place of the measure}.
	 */
	private final Map<Long, double[]> _raidFormula = new ConcurrentHashMap<>();

	/** A healer's heal on its MP terms against the boss it was last checked for (FPC-573): {@link RaidPlanner.Buffs#healMana}. */
	private final Map<Long, HealHeld> _raidHealMana = new ConcurrentHashMap<>();

	/** A healer's heal on its MP terms and the boss it was measured on. */
	private record HealHeld(int bossId, RaidPlanner.HealMana mana)
	{
	}

	/** The share of the 2.0 formula's damage the fallback counts (L2Solo's raid assessment counts its formula damage at 85%). */
	private static final double FORMULA_SHARE = 0.85;


	private final Map<Long, double[]> _raidPetUpkeep = new ConcurrentHashMap<>();


	private static java.util.concurrent.ExecutorService _raidMeasurer; // guarded by RAID_MEASURER_LOCK (its own lock: it is taken under ColdBody.class)


	private static final Object RAID_MEASURER_LOCK = new Object();


	static java.util.concurrent.ExecutorService raidMeasurer()
	{
		synchronized (RAID_MEASURER_LOCK)
		{
			if (_raidMeasurer == null)
			{
				_raidMeasurer = Executors.newSingleThreadExecutor(runnable ->
				{
					final Thread thread = new Thread(runnable, "LivingPopulation-RaidMeasure");
					thread.setDaemon(true);
					thread.setPriority(Thread.MIN_PRIORITY);
					return thread;
				});
			}
			return _raidMeasurer;
		}
	}

	static void stopRaidMeasurer()
	{
		synchronized (RAID_MEASURER_LOCK)
		{
			if (_raidMeasurer != null)
			{
				_raidMeasurer.shutdownNow();
				_raidMeasurer = null;
			}
		}
	}

	private final Map<String, Player> _raidBuffedBodies = new LinkedHashMap<>(16, 0.75f, true)
	{
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Player> eldest)
		{
			final RaidDirector.Config config = _host.raidConfig();
			if (size() > Math.max(1, (config == null) ? RaidPlanner.PARTY_SIZE : config.planner().maxSize()))
			{
				disposeColdBody(eldest.getValue());
				return true;
			}
			return false;
		}
	};


	private final Map<String, Player> _siegeRunBodies = new LinkedHashMap<>(16, 0.75f, true)
	{
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Player> eldest)
		{
			final RaidDirector.Config config = _host.raidConfig();
			if (size() > Math.max(1, (config == null) ? RaidPlanner.PARTY_SIZE : config.planner().maxSize()))
			{
				disposeColdBody(eldest.getValue());
				return true;
			}
			return false;
		}
	};


	/** Keeps a hunting body's finished raid measures under its key as it falls out of the cache (FPC-568). Hold ColdBody.class. */
	private void retireMeasures(String key, Player body)
	{
		final RaidMeasures holder = _raidMeasures.get(body);
		if ((holder == null) || (holder.done.isEmpty() && holder.gains.isEmpty()))
		{
			return;
		}
		// Its queued jobs stay counted: each takes its key off pending and the count when it runs, then drops itself (its body is gone).
		_retiredMeasures.put(key, holder);
		_measuresKept++;
	}

	void disposeColdBody(Player body)
	{
		_raidMeasures.remove(body);
		ColdBody.releasePet(body);
		body.disposeDetached();
	}

	void dropColdBody(Player body)
	{
		final boolean hunting = _coldBodies.values().removeIf(b -> b == body);
		final boolean raid = _raidBuffedBodies.values().removeIf(b -> b == body);
		if (hunting || raid)
		{
			disposeColdBody(body);
		}
	}

	boolean raidFailed(String failKey)
	{
		final long[] fail = _raidFails.get(failKey);
		if (fail == null)
		{
			return false;
		}
		if ((LivingClock.now() - fail[1]) >= raidFailBoundMs())
		{
			_raidFails.remove(failKey);
			return false;
		}
		return fail[0] >= RAID_FAIL_LIMIT;
	}

	long raidFailBoundMs()
	{
		final RaidDirector.Config config = _host.raidConfig();
		return (config == null) ? 0L : Math.max(config.cooldownMs(), RAID_FAIL_LIMIT * config.checkMs());
	}

	private final Map<String, Player> _coldBodies = new LinkedHashMap<>(64, 0.75f, true)
	{
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Player> eldest)
		{
			if (size() > COLD_BODY_CACHE)
			{
				_bodiesEvicted++;
				retireMeasures(eldest.getKey(), eldest.getValue());
				disposeColdBody(eldest.getValue());
				return true;
			}
			return false;
		}
	};


	static String coldKey(ColdBot bot, List<Integer> gear, ColdRotation.Shots shots, Map<Integer, Long> reagents, int[] newbie, int[] pet)
	{
		return bot.getClassId() + "/" + bot.getLevel() + "/" + bot.getSkills() + "/h" + java.util.Arrays.stream(bot.getHennas().split(",")).sorted().toList() + "/" + new java.util.TreeSet<>(gear) + ((bot.getAugId() == 0) ? "" : ("/aug" + bot.getAugWeapon() + ":" + bot.getAugId())) + "/" + shots + "/" + reagents.keySet() + "/p" + bot.getCarriedState().penalty() + "/n" + java.util.Arrays.toString(newbie) + ((pet == null) ? "" : ("/pet" + pet[0] + ":" + pet[1])) + (bot.getEnchants().isEmpty() ? "" : ("/e" + new java.util.TreeMap<>(bot.getEnchants())));
	}

	static int[] newbieBuffsOn(ColdBot bot)
	{
		return java.util.Arrays.stream(ColdLife.activeNewbieBuffs(bot, LivingClock.now())).filter(id -> id != 4338).sorted().toArray();
	}

	static int[] coldPet(ColdBot bot)
	{
		final int collar = ColdLife.petItemOf(bot);
		final org.l2jmobius.gameserver.data.holders.PetData data = (collar == 0) ? null : org.l2jmobius.gameserver.data.xml.PetDataTable.getInstance().getPetDataByItemId(collar);
		if ((data == null) || LivingSupplies.isSummoner(bot.getClassId()))
		{
			return null;
		}
		long[] state = petState(bot);
		if (state == null)
		{
			// Pet's own start (the Pet constructor): its template's level, never under the pet data's lowest.
			final org.l2jmobius.gameserver.model.actor.templates.NpcTemplate template = NpcData.getInstance().getTemplate(data.getNpcId());
			final int level = Math.max((template == null) ? 1 : template.getLevel(), data.getMinLevel());
			if (data.getPetLevelData(level) == null)
			{
				return null;
			}
			state = new long[] {level, data.getPetLevelData(level).getPetMaxExp()};
			bot.setPet(state[0] + ":" + state[1]);
		}
		final long[] food = org.l2jmobius.gameserver.managers.PhantomManager.petFood(collar, (int) state[0]);
		if ((food != null) && (bot.getItems().held().getOrDefault((int) food[0], 0L) <= 0))
		{
			return null; // no food: it leaves the pet in its collar rather than starve it
		}
		return new int[] {collar, (int) state[0]};
	}

	static long[] petState(ColdBot bot)
	{
		final String pet = bot.getPet();
		final int colon = (pet == null) ? -1 : pet.indexOf(':');
		try
		{
			return (colon < 0) ? null : new long[] {Long.parseLong(pet.substring(0, colon)), Long.parseLong(pet.substring(colon + 1))};
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}

	static Map<Integer, Long> coldReagents(ColdBot bot)
	{
		final Map<Integer, Long> out = new TreeMap<>();
		for (int reagent : org.l2jmobius.gameserver.managers.PhantomManager.reagentItems())
		{
			final long count = bot.getItems().carried().getOrDefault(reagent, 0L);
			if ((count > 0) && (count >= org.l2jmobius.gameserver.managers.PhantomManager.reagentNeed(reagent)))
			{
				out.put(reagent, count); // a stack that pays for every cast using it (fewer counts as none: bodies are shared by these ids)
			}
		}
		return out;
	}

	private static ColdRotation.Shots _shotsOverride;


	static <T> T unshot(java.util.function.Supplier<T> build)
	{
		final ColdRotation.Shots before = _shotsOverride;
		_shotsOverride = ColdRotation.Shots.NONE;
		try
		{
			return build.get();
		}
		finally
		{
			_shotsOverride = before;
		}
	}

	static ColdRotation.Shots coldShots(ColdBot bot)
	{
		if (_shotsOverride != null)
		{
			return _shotsOverride;
		}
		final boolean mystic = LivingSupplies.isMystic(bot.getClassId());
		final boolean hasShots = bot.getSoulshots() > 0;
		return new ColdRotation.Shots(hasShots && !mystic, hasShots && mystic, (bot.getShotItem() >= 3947) && (bot.getShotItem() <= 3952));
	}

	ColdMatchup coldTable(ColdBot bot)
	{
		return coldTable(bot, coldReagents(bot));
	}

	ColdMatchup coldHerbTable(ColdBot bot, ColdMatchup base, List<org.l2jmobius.gameserver.model.skill.Skill> herbs)
	{
		final boolean mystic = LivingSupplies.isMystic(bot.getClassId());
		final List<org.l2jmobius.gameserver.model.skill.Skill> matter = new ArrayList<>();
		for (org.l2jmobius.gameserver.model.skill.Skill herb : herbs)
		{
			switch (herb.getAbnormalType())
			{
				case SPEED_UP -> matter.add(herb);
				case PA_UP, PA_UP_HERB, ATTACK_TIME_DOWN, CRITICAL_PROB_UP ->
				{
					if (!mystic)
					{
						matter.add(herb);
					}
				}
				case MA_UP, MA_UP_HERB, CASTING_TIME_DOWN ->
				{
					if (mystic)
					{
						matter.add(herb);
					}
				}
				default ->
				{
				}
			}
		}
		if (matter.isEmpty())
		{
			return base;
		}
		final ColdMatchup herbed = coldTable(bot, coldReagents(bot), matter);
		return (herbed != null) ? herbed : base;
	}

	ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents)
	{
		return coldTable(bot, reagents, List.of());
	}

	ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> given)
	{
		return coldTable(bot, reagents, withBeastBuffs(bot, given, _host.catalog()), _coldBodies);
	}

	private final Map<Long, List<org.l2jmobius.gameserver.model.skill.Skill>> _beastRolls = new java.util.concurrent.ConcurrentHashMap<>();


	List<org.l2jmobius.gameserver.model.skill.Skill> withBeastBuffs(ColdBot bot, List<org.l2jmobius.gameserver.model.skill.Skill> given, ZoneCatalog catalog)
	{
		if (!ColdLife.beastFed(bot, catalog))
		{
			return given;
		}
		final Map<Object, org.l2jmobius.gameserver.model.skill.Skill> best = new HashMap<>();
		for (org.l2jmobius.gameserver.model.skill.Skill skill : given)
		{
			best.merge(skill.getAbnormalType(), skill, (a, b) -> (b.getAbnormalLevel() > a.getAbnormalLevel()) ? b : a);
		}
		for (org.l2jmobius.gameserver.model.skill.Skill skill : _beastRolls.computeIfAbsent(bot.getId(), id -> ColdBody.beastBuffs(LivingSupplies.isMystic(bot.getClassId()), _host.random())))
		{
			best.merge(skill.getAbnormalType(), skill, (a, b) -> (b.getAbnormalLevel() > a.getAbnormalLevel()) ? b : a);
		}
		return new ArrayList<>(best.values());
	}

	static String coldBodyKey(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> given)
	{
		return coldBodyKey(bot, reagents, withHall(bot, given), newbieBuffsOn(bot), coldPet(bot));
	}

	static List<org.l2jmobius.gameserver.model.skill.Skill> withHall(ColdBot bot, List<org.l2jmobius.gameserver.model.skill.Skill> given)
	{
		final List<org.l2jmobius.gameserver.model.skill.Skill> hall = ClanHallPass.buffs(bot, LivingClock.now());
		if (hall.isEmpty())
		{
			return given;
		}
		final List<org.l2jmobius.gameserver.model.skill.Skill> all = new java.util.ArrayList<>(given);
		for (org.l2jmobius.gameserver.model.skill.Skill skill : hall)
		{
			if (all.stream().noneMatch(s -> s.getId() == skill.getId()))
			{
				all.add(skill);
			}
		}
		return all;
	}

	static String coldBodyKey(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> given, int[] newbie, int[] pet)
	{
		final List<Integer> gear = (bot.getGear() != null) ? LivingGear.items(ColdLife.gearOf(bot)) : List.of();
		return coldKey(bot, gear, coldShots(bot), reagents, newbie, pet) + (given.isEmpty() ? "" : ("/buffs" + given.stream().map(b -> b.getId() + "-" + b.getLevel()).sorted().toList())) + BotBuffSuite.keySuffix(bot.getClassId()); // "" with FreeBuffSuite off: the key is main's
	}

	/**
	 * A raid member's body (FPC-571): as {@link #coldTable(ColdBot)}, but with the Newbie Helper's buffs on whenever its level gets them, as it fetches
	 * them before it sets off ({@link #raidNewbieBuffs}). Its raid measures then stay the same while its own buffs come and go.
	 */
	ColdMatchup raidTable(ColdBot bot)
	{
		return coldTable(bot, coldReagents(bot), withBeastBuffs(bot, List.of(), _host.catalog()), _coldBodies, raidNewbieBuffs(bot));
	}

	/** @return the Newbie Helper's buffs a raid member has: the ones on it now, or with none on, the set its level gets from the guide (none past level 24) */
	static int[] raidNewbieBuffs(ColdBot bot)
	{
		final int[] on = newbieBuffsOn(bot);
		if ((on.length > 0) || !ColdLife.newbieGuideOpen)
		{
			return on;
		}
		return java.util.Arrays.stream(ColdLifeQuests.newbieBuffs(bot.getClassId(), bot.getLevel())).filter(id -> id != 4338).sorted().toArray();
	}

	ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> partyGiven, Map<String, Player> bodies)
	{
		return coldTable(bot, reagents, partyGiven, bodies, newbieBuffsOn(bot));
	}

	/** @param newbie the Newbie Helper's buffs on the body (read once: the key and the body's buffs must be the same set) */
	ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> partyGiven, Map<String, Player> bodies, int[] newbie)
	{
		final List<org.l2jmobius.gameserver.model.skill.Skill> given = withHall(bot, partyGiven);
		final List<Integer> gear = (bot.getGear() != null) ? LivingGear.items(ColdLife.gearOf(bot)) : List.of();
		final ColdRotation.Shots shots = coldShots(bot);
		final int[] pet = coldPet(bot);
		final String key = coldBodyKey(bot, reagents, given, newbie, pet);
		Player body = bodies.get(key);
		if ((body != null) && body.isDead() && ColdBody.isAtLevel(body, bot.getLevel()))
		{
			// A measuring fight killed it. It takes no death penalty (Player.createDetached), so it is still the same body: it stands up again and keeps
			// its rows and measures. Its buffs went with the death and are put back below. Before, every death rebuilt it: 36,134 rebuilt bodies in
			// 8 hours of a 500 bot world, and almost no measures kept (FPC-666).
			body.setDead(false);
			body.setCurrentHpMp(body.getMaxHp(), body.getMaxMp());
		}
		if ((body != null) && (bodies == _coldBodies) && !ColdBody.isIntact(body, bot.getLevel()))
		{
			// A real debuff or damage put on the body in an earlier fight killed it, and the server's death penalty took its experience, its level and
			// most of its skills (Player.calculateDeathExpPenalty, checkPlayerSkills). Build it again, and measure its rows again (FPC-403).
			bodies.remove(key);
			_coldRows.remove(key);
			disposeColdBody(body);
			body = null;
		}
		if (body == null)
		{
			body = ColdBody.bot(bot.getClassId(), bot.getLevel(), (bot.getSkills() != null) ? SkillPlanner.decode(bot.getSkills()) : null, gear, BotHennas.decode(bot.getHennas(), HennaBook.INSTANCE).stream().map(BotHennas.Dye::id).toList(), ColdLife.augmenting() ? bot.getAugWeapon() : 0, ColdLife.augmenting() ? bot.getAugId() : 0, bot.getEnchants());
			if (body == null)
			{
				return null;
			}
			try
			{
				ColdBody.carry(body, reagents);
				if (pet != null)
				{
					ColdBody.attachPet(body, pet[0], pet[1]); // its wolf or hatchling fights beside it
				}
				if (bot.getCarriedState().penalty() > 0)
				{
					// Its death penalty weakens it as the server's debuff does (skill 5076 at its level, Player.increaseDeathPenaltyBuffLevel).
					final org.l2jmobius.gameserver.model.skill.Skill penalty = org.l2jmobius.gameserver.data.xml.SkillData.getInstance().getSkill(DEATH_PENALTY_SKILL, Math.min(DEATH_PENALTY_MAX, bot.getCarriedState().penalty()));
					if (penalty != null)
					{
						body.addSkill(penalty, false);
					}
				}
			}
			catch (RuntimeException e)
			{
				ColdBody.releasePet(body);
				body.disposeDetached(); // never cached: its object ids go back now, not at the next restart
				throw e;
			}
			bodies.put(key, body);
			if (bodies == _coldBodies)
			{
				_bodiesBuilt++;
				final RaidMeasures back = _retiredMeasures.remove(key);
				if (back != null)
				{
					_raidMeasures.put(body, back); // the same state as the body that fell out: its measures stand (FPC-568)
					_measuresBack++;
				}
			}
		}
		// The Newbie Helper's buffs it has now (the body is shared by bots with the same set, and kept on it for as long as they last).
		for (int skillId = 4322; skillId <= 4331; skillId++)
		{
			final int id = skillId;
			if (java.util.Arrays.stream(newbie).noneMatch(n -> n == id) && body.isAffectedBySkill(skillId))
			{
				body.stopSkillEffects(org.l2jmobius.gameserver.model.skill.enums.SkillFinishType.REMOVED, skillId); // none the key does not list (its wall-time buffs outlast sim time at speed)
			}
		}
		for (int skillId : newbie)
		{
			final org.l2jmobius.gameserver.model.skill.Skill buff = org.l2jmobius.gameserver.data.xml.SkillData.getInstance().getSkill(skillId, 1);
			if ((buff != null) && !body.isAffectedBySkill(skillId))
			{
				buff.applyEffects(body, body);
			}
		}
		if (BotBuffSuite.isOn())
		{
			BotBuffSuite.onBody(body, bot.getClassId()); // FreeBuffSuite: its class's template, kept on the body
		}
		for (org.l2jmobius.gameserver.model.skill.Skill buff : given)
		{
			if (!body.isAffectedBySkill(buff.getId()))
			{
				buff.applyEffects(body, body);
			}
		}
		body.setCurrentHpMp(body.getMaxHp(), body.getMaxMp());
		return new ColdMatchup(body, shots, (bodies == _coldBodies) ? _coldRows.computeIfAbsent(key, k -> new HashMap<>()) : new HashMap<>(), false);
	}

	static ColdSide coldSide(ColdBot bot, Player body)
	{
		int[] petOut = null; // the pet that hunts with it, and the share of the kills' experience the bot keeps
		double petOwnerShare = 1;
		if (ColdBody.petOf(body) != null)
		{
			petOut = coldPet(bot);
			petOwnerShare = ColdBody.ownerExpShare(ColdBody.petOf(body));
		}
		final ColdRotation.Summoned summon = ColdRotation.summoned(body);
		// The crystals its servitor takes, or a knight's cubics (D grade) when it calls no servitor.
		final boolean cubics = (summon == null) && (org.l2jmobius.gameserver.managers.PhantomServitorRules.livingCubics(id -> body.getKnownSkill(id) != null, 1).size() > 0);
		final int crystalItem = ((summon != null) && (summon.crystalItem() != 0)) ? summon.crystalItem() : (cubics ? org.l2jmobius.gameserver.managers.PhantomServitorRules.CUBIC_CRYSTAL_ID : 0);
		final long crystals = (crystalItem == 0) ? 0L : bot.getItems().carried().getOrDefault(crystalItem, 0L);
		return new ColdSide(petOut, petOwnerShare, (summon == null) ? 0 : summon.crystalItem(), (summon == null) ? 0 : (summon.crystalsPerMs() * 3_600_000.0), crystalItem, crystals);
	}

	void ensureRaidBosses()
	{
		if (_raidBossesLoaded)
		{
			bossCalendar(); // the speed crossing 1x is noticed every tick, whether or not a cold raid asks about a boss
			altarCalendar();
			return;
		}
		final RaidDirector.Config config = _host.raidConfig();
		final Map<Integer, org.l2jmobius.gameserver.model.spawns.Spawn> spawns = org.l2jmobius.gameserver.managers.RaidBossSpawnManager.getInstance().getSpawns();
		if ((spawns == null) || spawns.isEmpty())
		{
			return; // the world has not loaded its bosses yet; look again next tick
		}
		_raidBossesLoaded = true;
		_bossReleased = false; // loaded anew: the calendar may take the bosses over again
		final List<RaidDirector.BossInfo> bosses = new ArrayList<>();
		for (NpcTemplate template : NpcData.getInstance().getTemplates(t -> (t.isType("RaidBoss") || (config.sync() && config.botGrandBosses() && RaidDirector.GRAND_BOSSES.contains(t.getId()))) && (foughtLevel(t) >= config.minLevel()) && (foughtLevel(t) <= config.maxLevel()) && !config.excluded().contains(t.getId()) && (config.questBosses() || !RaidDirector.QUEST_BOSSES.contains(t.getId()))))
		{
			final boolean grand = RaidDirector.GRAND_BOSSES.contains(template.getId());
			final GrandBossEntry.Rule entry = GrandBossEntry.of(template.getId());
			if ((entry != null) && (NpcData.getInstance().getTemplate(entry.foughtAs()) == null))
			{
				continue; // the npc it is fought as is not in the game data
			}
			final org.l2jmobius.gameserver.model.spawns.Spawn spawn = grand ? null : spawns.get(template.getId());
			final org.l2jmobius.gameserver.model.StatSet grandInfo = grand ? org.l2jmobius.gameserver.managers.GrandBossManager.getInstance().getStatSet(template.getId()) : null;
			if ((spawn == null) && (grandInfo == null))
			{
				continue;
			}
			// A grand boss's respawn is its script's (world sync only); its place is the one the grand boss manager keeps.
			final long minMs = grand ? 0L : spawn.getRespawnMinDelay();
			final long maxMs = grand ? 0L : spawn.getRespawnMaxDelay();
			final ZoneCatalog.Point at = ((entry != null) && (entry.at() != null)) ? new ZoneCatalog.Point(entry.at()[0], entry.at()[1], entry.at()[2]) : grand ? new ZoneCatalog.Point(grandInfo.getInt("loc_x", 0), grandInfo.getInt("loc_y", 0), grandInfo.getInt("loc_z", 0)) : new ZoneCatalog.Point(spawn.getX(), spawn.getY(), spawn.getZ());
			bosses.add(bossInfo(template, at, (minMs + maxMs) / 2, Math.max(0L, (maxMs - minMs) / 2), RaidDirector.QUEST_BOSSES.contains(template.getId()) ? RaidDirector.Kind.QUEST : RaidDirector.Kind.WORLD, 0L, List.of(), 0.0, 0, config));
		}
		if (config.questBosses())
		{
			// The script's wait after a kill (Q604 L274-277, the same in Q610/Q616 L162-166, Q625 L312-315): getRandom(43200000 x RaidMinRespawnMultiplier, 129600000 x RaidMaxRespawnMultiplier).
			final long altarMin = (long) (43_200_000L * org.l2jmobius.gameserver.config.NpcConfig.RAID_MIN_RESPAWN_MULTIPLIER);
			final long altarMax = (long) (129_600_000L * org.l2jmobius.gameserver.config.NpcConfig.RAID_MAX_RESPAWN_MULTIPLIER);
			for (Altar altar : ALTARS.values())
			{
				final NpcTemplate template = NpcData.getInstance().getTemplate(altar.boss());
				if ((template != null) && !config.excluded().contains(altar.boss()))
				{
					bosses.add(bossInfo(template, new ZoneCatalog.Point(altar.at().getX(), altar.at().getY(), altar.at().getZ()), (altarMin + altarMax) / 2, (altarMax - altarMin) / 2, RaidDirector.Kind.ALTAR, ALTAR_DESPAWN_MS, List.of(), 0.0, 0, config));
				}
			}
			bosses.addAll(sepulcherBosses(config));
		}
		_host.raids().setBosses(bosses);
		_host.raids().setRifts(riftAreas(config));
		ColdLife.setRiftRules(RaidDirector.riftRules()); // bots go for rift fragments (Q634) when the rift can run
		LOGGER.info("LivingPopulation: " + bosses.size() + " raid bosses of level " + config.minLevel() + " to " + config.maxLevel() + " are open to cold raid parties.");
	}

	/** @return the template's drop lists as loot groups, the way a raid boss's are rolled */
	static List<RaidLoot.Group> lootGroups(NpcTemplate template)
	{
		final List<RaidLoot.Group> groups = new ArrayList<>();
		if (template.getDropGroups() != null)
		{
			for (DropGroupHolder group : template.getDropGroups())
			{
				final List<RaidLoot.Entry> entries = new ArrayList<>();
				for (DropHolder drop : group.getDropList())
				{
					if (drop.isDisplayOnly())
					{
						continue;
					}
					entries.add(new RaidLoot.Entry(drop.getItemId(), drop.getChance(), drop.getMin(), drop.getMax()));
				}
				groups.add(new RaidLoot.Group(group.getChance(), entries));
			}
		}
		if (template.getDropList() != null)
		{
			for (DropHolder drop : template.getDropList())
			{
				if (drop.isDisplayOnly())
				{
					continue;
				}
				groups.add(new RaidLoot.Group(drop.getChance(), List.of(new RaidLoot.Entry(drop.getItemId(), 100.0, drop.getMin(), drop.getMax()))));
			}
		}
		return groups;
	}

	RaidDirector.BossInfo bossInfo(NpcTemplate template, ZoneCatalog.Point at, long delayMs, long randomMs, RaidDirector.Kind kind, long limitMs, List<RaidPlanner.Boss> waves, double waveExp, int boxKills, RaidDirector.Config config)
	{
		// A lair boss may be fought as another npc (Frintezza as the strong Scarlet): its numbers, minions, drops and experience are that npc's.
		final GrandBossEntry.Rule rule = GrandBossEntry.of(template.getId());
		final NpcTemplate fought = ((rule == null) || (NpcData.getInstance().getTemplate(rule.foughtAs()) == null)) ? template : NpcData.getInstance().getTemplate(rule.foughtAs());
		final List<RaidLoot.Group> groups = lootGroups(fought);
		return new RaidDirector.BossInfo(template.getId(), template.getName(), fought.getLevel(), fought.getBaseHpMax(), pDef(fought, true), mDef(fought, true), pAtk(fought, true), mAtk(fought, true), fought.getBasePAtkSpd(), at, delayMs, randomMs, groups, fought.getExp(), fought.getSP(), strikes(fought, config.planner().skillSeconds()), kind, limitMs, waves, waveExp, boxKills);
	}

	static int foughtLevel(NpcTemplate template)
	{
		final GrandBossEntry.Rule entry = GrandBossEntry.of(template.getId());
		final NpcTemplate fought = (entry == null) ? template : NpcData.getInstance().getTemplate(entry.foughtAs());
		return (fought == null) ? template.getLevel() : fought.getLevel();
	}

	List<RaidPlanner.Strike> strikes(NpcTemplate template, double skillSeconds)
	{
		if (_host.coldModel() != 4)
		{
			return raidStrikes(template, skillSeconds, null);
		}
		return new java.util.AbstractList<>()
		{
			private List<RaidPlanner.Strike> _built;

			private List<RaidPlanner.Strike> built()
			{
				synchronized (ColdBody.class)
				{
					if (_built == null)
					{
						_built = raidStrikes(template, skillSeconds, _raidBossBodies.computeIfAbsent(template.getId(), RaidHost::bossBody));
					}
					return _built;
				}
			}

			@Override
			public RaidPlanner.Strike get(int index)
			{
				return built().get(index);
			}

			@Override
			public int size()
			{
				return built().size();
			}
		};
	}

	record Altar(int boss, int quest, Location at, int totem, Location totemAt, String respawnVar, String timer)
	{
	}

	private static final Map<Integer, Altar> ALTARS = Map.of( //
		25290, new Altar(25290, 604, new Location(186320, -43904, -3175), 0, null, "DAIMON_THE_WHITE_EYED_RESPAWN_TIME", "DESPAWN"), //
		25316, new Altar(25316, 610, new Location(104825, -36926, -1136), 31560, new Location(105452, -36775, -1050, 34000), "Q00610_respawn", null), //
		25306, new Altar(25306, 616, new Location(142528, -82528, -6496), 31558, new Location(142368, -82512, -6487, 58000), "Q00616_respawn", null), //
		25296, new Altar(25296, 625, new Location(158240, -121536, -2222), 0, null, "ICICLE_EMPEROR_BUMBALUMP_RESPAWN_TIME", "NPC_TALK"));


	private final Map<Integer, Npc> _summons = new java.util.concurrent.ConcurrentHashMap<>();

	private final Map<String, Long> _altarWaitSim = new HashMap<>(); // above speed 1: altar respawn variable -> the sim time its wait ends (the stock variable and timer are held)
	private boolean _altarsOnSim; // whether the altars' waits run on the sim calendar (speed above 1)

	/** The altar's stock wait variable: a real time the script wrote. */
	private static long altarStockUntil(Altar altar)
	{
		return org.l2jmobius.gameserver.managers.GlobalVariablesManager.getInstance().getLong(altar.respawnVar(), 0);
	}

	/**
	 * Switches the quest altars' respawn waits (12-36 hours after a kill, Q604/Q610/Q616/Q625) between the stock real clock and the sim calendar when the
	 * speed crosses 1x. Above 1x the cold layer owns them: the waits are kept here in sim time and the stock variable and the totem's timer are left alone
	 * (nothing is written twice); back at 1x what is left of each wait is written to the stock variable and timer once, in real time.
	 */
	private void altarCalendar()
	{
		altarCalendar(false);
	}

	private synchronized void altarCalendar(boolean released)
	{
		final boolean fast = !released && (LivingClock.speed() > 1);
		if (fast == _altarsOnSim)
		{
			return;
		}
		_altarsOnSim = fast;
		final long wall = System.currentTimeMillis();
		final long sim = LivingClock.now();
		for (Altar altar : ALTARS.values())
		{
			final org.l2jmobius.gameserver.model.script.Quest script = org.l2jmobius.gameserver.managers.ScriptManager.getInstance().getQuest(altar.quest());
			if (fast)
			{
				final long until = altarStockUntil(altar);
				if (until > wall)
				{
					_altarWaitSim.put(altar.respawnVar(), sim + (until - wall)); // what is left of a real wait is left in sim time
					if ((altar.totem() != 0) && (script != null))
					{
						script.cancelQuestTimer("spawn_npc", null, null); // the stock timer would bring the totem back in real time
					}
				}
			}
			else
			{
				final Long until = _altarWaitSim.remove(altar.respawnVar());
				if (until == null)
				{
					continue;
				}
				if (until > sim)
				{
					final long left = until - sim;
					if (altar.totem() == 0)
					{
						org.l2jmobius.gameserver.managers.GlobalVariablesManager.getInstance().set(altar.respawnVar(), wall + left);
					}
					else
					{
						org.l2jmobius.gameserver.managers.GlobalVariablesManager.getInstance().set(altar.respawnVar(), String.valueOf(wall + left)); // as the script writes it
					}
					if ((altar.totem() != 0) && (script != null))
					{
						script.startQuestTimer("spawn_npc", left, null, null);
					}
				}
				else
				{
					respawnTotem(altar);
				}
			}
		}
		_altarWaitSim.clear();
		LOGGER.info(fast ? ("LivingPopulation: the quest altars' respawn waits run on the sim calendar at " + LivingClock.speed() + "x (the stock real timers are held).") : "LivingPopulation: the quest altars' respawn waits are back on real time.");
	}

	/** The totem comes back after the wait, as the script's spawn_npc does (Q610/Q616); nothing for an altar with no totem or one that stands. */
	private static void respawnTotem(Altar altar)
	{
		if ((altar.totem() != 0) && !standing(altar.totem()))
		{
			org.l2jmobius.gameserver.model.script.Quest.addSpawn(altar.totem(), altar.totemAt().getX(), altar.totemAt().getY(), altar.totemAt().getZ(), altar.totemAt().getHeading(), false, 0, true);
		}
	}

	/** @return whether the altar's wait after its last kill is over: the stock variable on the real clock at 1x, the cold layer's wait on the sim calendar above it */
	private synchronized boolean altarWaitOver(Altar altar)
	{
		altarCalendar();
		if (!_altarsOnSim)
		{
			return System.currentTimeMillis() > altarStockUntil(altar);
		}
		final Long until = _altarWaitSim.get(altar.respawnVar());
		final boolean over = (until == null) || (LivingClock.now() > until);
		if (over && (until != null))
		{
			_altarWaitSim.remove(altar.respawnVar());
			respawnTotem(altar); // the script's timer would have brought it back
		}
		return over;
	}


	List<RaidDirector.BossInfo> sepulcherBosses(RaidDirector.Config config)
	{
		final Map<Integer, java.util.TreeMap<Integer, List<int[]>>> rooms = new HashMap<>(); // sepulcher -> wave -> spawns {npc, x, y, z}
		try
		{
			final org.w3c.dom.Document doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new java.io.File(org.l2jmobius.gameserver.config.ServerConfig.DATAPACK_ROOT, "data/scripts/ai/areas/ImperialTomb/FourSepulchers/FourSepulchers.xml"));
			final org.w3c.dom.NodeList list = doc.getElementsByTagName("spawn");
			for (int i = 0; i < list.getLength(); i++)
			{
				final org.w3c.dom.Element e = (org.w3c.dom.Element) list.item(i);
				rooms.computeIfAbsent(Integer.parseInt(e.getAttribute("sepulcherId")), k -> new java.util.TreeMap<>()).computeIfAbsent(Integer.parseInt(e.getAttribute("wave")), k -> new ArrayList<>()).add(new int[] { Integer.parseInt(e.getAttribute("npcId")), Integer.parseInt(e.getAttribute("x")), Integer.parseInt(e.getAttribute("y")), Integer.parseInt(e.getAttribute("z")) });
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read FourSepulchers.xml; no cold sepulcher runs: " + e.getMessage(), e);
			return List.of();
		}
		final List<RaidDirector.BossInfo> out = new ArrayList<>();
		for (int sepulcher = 1; sepulcher <= Sepulchers.BOSSES.size(); sepulcher++)
		{
			final int bossId = Sepulchers.BOSSES.get(sepulcher - 1);
			final java.util.TreeMap<Integer, List<int[]>> waves = rooms.get(sepulcher);
			final NpcTemplate template = NpcData.getInstance().getTemplate(bossId);
			if ((waves == null) || (template == null) || config.excluded().contains(bossId))
			{
				continue;
			}
			ZoneCatalog.Point at = null;
			final List<RaidPlanner.Boss> fought = new ArrayList<>();
			double waveExp = 0.0;
			int boxKills = 0;
			for (Map.Entry<Integer, List<int[]>> wave : waves.entrySet())
			{
				if (wave.getValue().stream().anyMatch(spawn -> spawn[0] == bossId))
				{
					final int[] spawn = wave.getValue().stream().filter(x -> x[0] == bossId).findFirst().get();
					at = new ZoneCatalog.Point(spawn[1], spawn[2], spawn[3]);
					break; // the shadow's wave: the rooms before it are fought, the after-fight chests not
				}
				final Map<Integer, Integer> counts = new java.util.TreeMap<>();
				wave.getValue().forEach(spawn -> counts.merge(spawn[0], 1, Integer::sum));
				final RaidPlanner.Boss room = roomWave(counts);
				if (room == null)
				{
					continue;
				}
				for (Map.Entry<Integer, Integer> c : counts.entrySet())
				{
					final NpcTemplate t = NpcData.getInstance().getTemplate(c.getKey());
					if (t != null)
					{
						waveExp += c.getValue() * (double) t.getExp();
					}
					boxKills += ((c.getKey() >= Sepulchers.BOX_MONSTER_MIN) && (c.getKey() <= Sepulchers.BOX_MONSTER_MAX)) ? c.getValue() : 0;
				}
				fought.add(room);
			}
			if (at != null)
			{
				// no respawn: a hall opens every hour; the wait at the stop beyond the director's checks is the pass hunt (ColdLife.sepulcherWaitMs)
				out.add(bossInfo(template, at, 0L, 0L, RaidDirector.Kind.SEPULCHER, 0L, fought, waveExp, boxKills, config));
			}
		}
		return out;
	}

	/**
	 * A room of monsters as one raid fight: its sturdiest monster the boss, the others as its minions (held by the tank, killed first), as RaidPlanner fights a boss with minions.
	 * @param counts the room's monsters by npc id, with how many of each
	 * @return the wave, or null when no monster of the room has a template
	 */
	static RaidPlanner.Boss roomWave(Map<Integer, Integer> counts)
	{
		NpcTemplate sturdiest = null;
		for (int npc : counts.keySet())
		{
			final NpcTemplate t = NpcData.getInstance().getTemplate(npc);
			if ((t != null) && ((sturdiest == null) || (t.getBaseHpMax() > sturdiest.getBaseHpMax())))
			{
				sturdiest = t;
			}
		}
		if (sturdiest == null)
		{
			return null;
		}
		final List<RaidPlanner.Strike> others = new ArrayList<>();
		for (Map.Entry<Integer, Integer> c : counts.entrySet())
		{
			final NpcTemplate t = NpcData.getInstance().getTemplate(c.getKey());
			final int n = c.getValue() - ((t == sturdiest) ? 1 : 0);
			if ((t != null) && (n > 0))
			{
				others.add(new RaidPlanner.Strike(pAtk(t, false), n * Math.max(0.1, t.getBasePAtkSpd() / 500.0), false, n * t.getBaseHpMax()));
			}
		}
		return new RaidPlanner.Boss(sturdiest.getId(), sturdiest.getBaseHpMax(), pAtk(sturdiest, false), Math.max(0.1, sturdiest.getBasePAtkSpd() / 500.0), others);
	}

	/**
	 * The six Dimensional Rift areas as RIFT bosses for the director: each is the area's Anakazel (the body a member's damage is measured against, as the
	 * Halisha shadow is for a sepulcher), with no waves yet; a run's rooms come from {@link #riftRunOf}.
	 */
	private List<RaidDirector.BossInfo> riftAreas(RaidDirector.Config config)
	{
		final List<RaidDirector.BossInfo> out = new ArrayList<>();
		for (int type = 1; type <= DimensionalRifts.TYPES; type++)
		{
			final NpcTemplate template = NpcData.getInstance().getTemplate(DimensionalRifts.BOSSES.get(type - 1));
			if (template != null)
			{
				out.add(bossInfo(template, new ZoneCatalog.Point(0, 0, 0), 0L, 0L, RaidDirector.Kind.RIFT, 0L, List.of(), 0.0, 0, config));
			}
		}
		return out;
	}

	/**
	 * A run of a rift area through these rooms: each room's monsters (the area's spawns of DimensionalRift.xml, as DimensionalRiftManager loaded them) a wave,
	 * their template experience as the run's wave experience, each monster's drop lists (rolled once per monster) as its loot, held for the run's jump timers.
	 * shortcut: a monster killed once per spawn (no respawns inside the window), the invaders' skills and the chests (rooms 5 and 7) are not modeled; the boss
	 * room's Anakazel drops at the monster rates.
	 * @return the run, or null when a room has no spawns (the rift data did not load)
	 */
	private RaidDirector.BossInfo riftRunOf(RaidDirector.BossInfo area, List<Integer> rooms)
	{
		final byte type = (byte) DimensionalRifts.typeOf(area.id());
		final List<RaidPlanner.Boss> waves = new ArrayList<>();
		final List<RaidLoot.Group> loot = new ArrayList<>();
		double exp = 0.0;
		for (int room : rooms)
		{
			final org.l2jmobius.gameserver.model.sevensigns.DimensionalRiftRoom riftRoom = org.l2jmobius.gameserver.managers.DimensionalRiftManager.getInstance().getRoom(type, (byte) room);
			final Map<Integer, Integer> counts = new java.util.TreeMap<>();
			if (riftRoom != null)
			{
				riftRoom.getSpawns().forEach(spawn -> counts.merge(spawn.getId(), 1, Integer::sum));
			}
			final RaidPlanner.Boss wave = roomWave(counts);
			if (wave == null)
			{
				return null;
			}
			waves.add(wave);
			for (Map.Entry<Integer, Integer> c : counts.entrySet())
			{
				final NpcTemplate t = NpcData.getInstance().getTemplate(c.getKey());
				if (t != null)
				{
					exp += c.getValue() * (double) t.getExp();
					for (int n = 0; n < c.getValue(); n++)
					{
						loot.addAll(lootGroups(t));
					}
				}
			}
		}
		final long hold = DimensionalRifts.holdMs(RaidDirector.riftRules(), rooms);
		return new RaidDirector.BossInfo(area.id(), "Dimensional Rift (" + DimensionalRifts.NAMES.get(type - 1) + ")", area.level(), area.hp(), area.pDef(), area.mDef(), area.pAtk(), area.mAtk(), area.atkSpeed(), area.at(), 0L, 0L, loot, 0.0, 0.0, area.strikes(), RaidDirector.Kind.RIFT, hold, waves, exp, 0);
	}

	private final Map<Integer, Long> _bossUntil = new java.util.concurrent.ConcurrentHashMap<>(); // above 1x: boss id -> the sim time it is back (the real boss was not killed)
	private final java.util.Set<Integer> _bossHeld = java.util.concurrent.ConcurrentHashMap.newKeySet(); // the ones taken over already dead from the stock server's own timers
	private boolean _bossesOnSim;

	/** @return the grand boss script's interval and random hours (GrandBossConfig) */
	private static int[] grandHours(int bossId)
	{
		return switch (bossId)
		{
			case 29001 -> new int[] { org.l2jmobius.gameserver.config.GrandBossConfig.QUEEN_ANT_SPAWN_INTERVAL, org.l2jmobius.gameserver.config.GrandBossConfig.QUEEN_ANT_SPAWN_RANDOM };
			case 29006 -> new int[] { org.l2jmobius.gameserver.config.GrandBossConfig.CORE_SPAWN_INTERVAL, org.l2jmobius.gameserver.config.GrandBossConfig.CORE_SPAWN_RANDOM };
			case 29014 -> new int[] { org.l2jmobius.gameserver.config.GrandBossConfig.ORFEN_SPAWN_INTERVAL, org.l2jmobius.gameserver.config.GrandBossConfig.ORFEN_SPAWN_RANDOM };
			case 29022 -> new int[] { org.l2jmobius.gameserver.config.GrandBossConfig.ZAKEN_SPAWN_INTERVAL, org.l2jmobius.gameserver.config.GrandBossConfig.ZAKEN_SPAWN_RANDOM };
			case 29019 -> new int[] { org.l2jmobius.gameserver.config.GrandBossConfig.ANTHARAS_SPAWN_INTERVAL, org.l2jmobius.gameserver.config.GrandBossConfig.ANTHARAS_SPAWN_RANDOM };
			case 29028 -> new int[] { org.l2jmobius.gameserver.config.GrandBossConfig.VALAKAS_SPAWN_INTERVAL, org.l2jmobius.gameserver.config.GrandBossConfig.VALAKAS_SPAWN_RANDOM };
			case 29020 -> new int[] { org.l2jmobius.gameserver.config.GrandBossConfig.BAIUM_SPAWN_INTERVAL, org.l2jmobius.gameserver.config.GrandBossConfig.BAIUM_SPAWN_RANDOM };
			default -> new int[] { org.l2jmobius.gameserver.config.GrandBossConfig.FRINTEZZA_SPAWN_INTERVAL, org.l2jmobius.gameserver.config.GrandBossConfig.FRINTEZZA_SPAWN_RANDOM };
		};
	}

	/**
	 * Hands the world bosses' respawns (the raid bosses' and, with BotGrandBosses, the grand bosses') between the stock server's real timers and the cold layer's
	 * sim-time ledger when the speed crosses 1x, with RaidWorldSync on (the director owns the kills then). Above 1x a cold kill does not touch the real boss: it is
	 * dead in {@link #_bossUntil} until the sim time the stock rules give, and the real timers are held (what was waiting is taken over with its time left). Back at
	 * 1x every boss the ledger holds dead is made dead in the real server with the time left, one that is back stays as it is; logged once each way.
	 * shortcut: Antharas's script keeps its own copy of the respawn time, which is not retimed at the hand-back (its unlock timer and the boss manager's respawn_time are); upgrade with a script hook.
	 */
	private void bossCalendar()
	{
		bossCalendar(false);
	}

	private boolean _bossReleased; // set by a release: no take-over again until the bosses are loaded anew

	/** One boss handed back at 1x: its ledger time left, and whether it was taken over already dead (then there is no real kill to make). */
	private record HandBack(int id, long left, boolean held)
	{
	}

	private void bossCalendar(boolean released)
	{
		final long wall = System.currentTimeMillis();
		final long sim = LivingClock.now();
		final List<HandBack> back = new ArrayList<>();
		synchronized (this)
		{
			if (released)
			{
				_bossReleased = true;
			}
			final RaidDirector.Config config = _host.raidConfig();
			final boolean fast = !_bossReleased && (config != null) && config.sync() && ColdWorld.fast();
			if ((fast == _bossesOnSim) || (fast && !_raidBossesLoaded)) // only taking over waits for the bosses to be loaded; handing back always runs
			{
				return;
			}
			if (fast)
			{
				takeOverBosses(config, sim, wall);
				_bossesOnSim = true;
				return;
			}
			for (Map.Entry<Integer, Long> entry : _bossUntil.entrySet())
			{
				back.add(new HandBack(entry.getKey(), entry.getValue() - sim, _bossHeld.contains(entry.getKey())));
			}
			_bossUntil.clear();
			_bossHeld.clear();
			_bossesOnSim = false;
		}
		// Outside the lock: the grand bosses' real kills wait for a game thread, whose work reads this runtime's state (bossReady) and must find the monitor free.
		int dead = 0;
		for (HandBack one : back)
		{
			try
			{
				dead += handBack(one, wall) ? 1 : 0;
			}
			catch (RuntimeException e)
			{
				LOGGER.log(java.util.logging.Level.WARNING, "LivingPopulation: could not hand boss " + one.id() + " back to the stock server: " + e.getMessage(), e);
			}
		}
		LOGGER.info("LivingPopulation: raid and grand boss respawns are back on the stock server (" + dead + " bosses made dead there with their time left).");
	}

	/** Above 1x: holds the stock respawn timers and takes over the bosses that were waiting on them, with their time left. */
	private void takeOverBosses(RaidDirector.Config config, long sim, long wall)
	{
		final org.l2jmobius.gameserver.managers.GrandBossManager grand = org.l2jmobius.gameserver.managers.GrandBossManager.getInstance();
		for (Map.Entry<Integer, Long> waiting : org.l2jmobius.gameserver.managers.RaidBossSpawnManager.getInstance().holdRespawns().entrySet())
		{
			_bossUntil.put(waiting.getKey(), sim + waiting.getValue());
			_bossHeld.add(waiting.getKey());
		}
		if (config.botGrandBosses())
		{
			for (int id : RaidDirector.GRAND_BOSSES)
			{
				final org.l2jmobius.gameserver.model.StatSet info = grand.getStatSet(id);
				final long until = (info == null) ? 0L : info.getLong("respawn_time", 0L);
				if ((ColdBosses.unlockEvent(id) != null) && (until > wall) && (grand.getStatus(id) != GrandBossEntry.IDLE))
				{
					_bossUntil.put(id, sim + (until - wall));
					_bossHeld.add(id);
					final org.l2jmobius.gameserver.model.script.Quest script = org.l2jmobius.gameserver.managers.ScriptManager.getInstance().getScript(ColdBosses.script(id));
					if (script != null)
					{
						script.cancelQuestTimers(ColdBosses.unlockEvent(id)); // the script's real timer would unlock it on the real clock
					}
				}
			}
		}
		LOGGER.info("LivingPopulation: raid and grand boss respawns run on the sim calendar at " + LivingClock.speed() + "x (" + _bossUntil.size() + " already dead, taken over with their time left; the real bosses are not killed above 1x).");
	}

	/** @return whether the boss was made dead in the real server with its time left */
	private boolean handBack(HandBack one, long wall)
	{
		final int id = one.id();
		final long left = one.left();
		final org.l2jmobius.gameserver.managers.RaidBossSpawnManager raids = org.l2jmobius.gameserver.managers.RaidBossSpawnManager.getInstance();
		if (!RaidDirector.GRAND_BOSSES.contains(id))
		{
			if (left > 0)
			{
				final org.l2jmobius.gameserver.model.actor.instance.RaidBoss boss = raids.getBosses().get(id);
				if (!one.held() && (boss != null) && !boss.isDead())
				{
					boss.doDie(null); // as a cold raid kills it at 1x: no drops, the stock respawn starts
				}
				raids.resumeRespawn(id, left); // with the time the ledger had left, in place of the stock random wait
				return true;
			}
			if (one.held())
			{
				raids.resumeRespawn(id, 0L);
			}
			return false;
		}
		final String script = ColdBosses.script(id);
		final org.l2jmobius.gameserver.model.script.Quest quest = (script == null) ? null : org.l2jmobius.gameserver.managers.ScriptManager.getInstance().getScript(script);
		if (left > 0)
		{
			if (!one.held())
			{
				handBackKill(id);
			}
			final org.l2jmobius.gameserver.managers.GrandBossManager grand = org.l2jmobius.gameserver.managers.GrandBossManager.getInstance();
			final org.l2jmobius.gameserver.model.StatSet info = grand.getStatSet(id);
			if (info != null)
			{
				info.set("respawn_time", wall + left);
				grand.setStatSet(id, info);
			}
			if (quest != null)
			{
				quest.cancelQuestTimers(ColdBosses.unlockEvent(id));
				quest.startQuestTimer(ColdBosses.unlockEvent(id), left, null, null);
			}
			return true;
		}
		if (one.held() && (quest != null))
		{
			quest.startQuestTimer(ColdBosses.unlockEvent(id), 1000L, null, null); // its time passed: the script unlocks it
		}
		return false;
	}

	/** Back at 1x: kills a grand boss the ledger held dead the way a cold raid does at 1x (the stock script then sets it DEAD and starts its own wait, which the caller retimes). */
	private void handBackKill(int id)
	{
		for (RaidDirector.BossInfo boss : _host.raids().bosses())
		{
			if (boss.id() == id)
			{
				final RaidHost host = new RaidHost(null);
				final GrandBossEntry.Rule entry = GrandBossEntry.of(id);
				if (entry != null)
				{
					RaidHost.onGameThread(() -> entry.inWorld() ? host.killInWorld(boss) : host.killLair(boss));
				}
				return;
			}
		}
	}

	/**
	 * @return whether the boss is back in the cold sim's world above 1x: not in the ledger, or its sim time has come (a boss taken over dead from the stock timers is then
	 *         respawned in the real server too, so the real boss stands again; the call that finds it due still answers false)
	 */
	private synchronized boolean bossReady(int bossId)
	{
		bossCalendar();
		final Long until = _bossUntil.get(bossId);
		if (until == null)
		{
			return true;
		}
		if (LivingClock.now() < until)
		{
			return false;
		}
		_bossUntil.remove(bossId);
		if (!_bossHeld.remove(bossId))
		{
			return true; // the real boss was never killed
		}
		if (RaidDirector.GRAND_BOSSES.contains(bossId))
		{
			final org.l2jmobius.gameserver.model.script.Quest quest = org.l2jmobius.gameserver.managers.ScriptManager.getInstance().getScript(ColdBosses.script(bossId));
			if (quest != null)
			{
				quest.startQuestTimer(ColdBosses.unlockEvent(bossId), 1000L, null, null);
			}
		}
		else
		{
			org.l2jmobius.gameserver.managers.RaidBossSpawnManager.getInstance().resumeRespawn(bossId, 0L);
		}
		return false;
	}

	/** At stop: the altars' waits and the world bosses' respawns go back to the stock server with their time left (see {@link #altarCalendar}, {@link #bossCalendar}). */
	void releaseCalendars()
	{
		altarCalendar(true);
		bossCalendar(true);
	}

	void removeSummons()
	{
		for (int boss : List.copyOf(_summons.keySet()))
		{
			unsummon(boss, false);
		}
	}

	static boolean standing(int npcId)
	{
		return World.getInstance().getVisibleObjects().stream().anyMatch(object -> (object.getId() == npcId) && (object instanceof Npc npc) && !npc.isDead());
	}

	boolean summonable(RaidDirector.BossInfo boss)
	{
		if (_summons.containsKey(boss.id()) || standing(boss.id()))
		{
			return false; // one summon at a time: a player's (or the director's own) is up
		}
		final Altar altar = ALTARS.get(boss.id());
		if (altar != null)
		{
			// the script's own test (Q604 L297-305, Q625 L329-337; Q610/Q616: the totem stands only while no boss is summoned or waiting to respawn)
			return altarWaitOver(altar) && ((altar.totem() == 0) || standing(altar.totem()));
		}
		final int sepulcher = Sepulchers.sepulcherOf(boss.id());
		if (sepulcher > 0)
		{
			final org.l2jmobius.gameserver.model.zone.ZoneType hall = org.l2jmobius.gameserver.managers.ZoneManager.getInstance().getZoneById(HALL_ZONES[sepulcher - 1]);
			return (hall != null) && hall.getPlayersInside().isEmpty(); // FourSepulchers.java L571-575: a hall with players in it is FULL
		}
		return false;
	}

	boolean summon(RaidDirector.BossInfo boss)
	{
		if (!summonable(boss))
		{
			return false;
		}
		final Altar altar = ALTARS.get(boss.id());
		Npc npc = null;
		try
		{
			// shortcut: the boss is spawned by the director, not by the script's altar dialogue (or a sepulcher's rooms); the same spawn call and template the scripts use
			npc = org.l2jmobius.gameserver.model.script.Quest.addSpawn(boss.id(), boss.at().x(), boss.at().y(), boss.at().z(), 0, false, 0);
			if (npc == null)
			{
				return false;
			}
			final Npc ours = npc;
			// A player who talked to the totem since summonable() summoned the boss too (or took the totem): undo ours, theirs stands.
			// shortcut: a player talking to the totem in the instant between this check and the delete below is not ruled out (the script holds no lock to share); upgrade by a hook in the altar scripts.
			final boolean taken = World.getInstance().getVisibleObjects().stream().anyMatch(object -> (object != ours) && (object.getId() == boss.id()) && (object instanceof Npc other) && !other.isDead()) || ((altar != null) && (altar.totem() != 0) && !standing(altar.totem()));
			if (taken)
			{
				dropSpawn(altar, npc);
				return false;
			}
			if ((altar != null) && (altar.totem() != 0))
			{
				World.getInstance().getVisibleObjects().stream().filter(object -> (object.getId() == altar.totem()) && (object instanceof Npc)).toList().forEach(object -> ((Npc) object).deleteMe()); // as spawnAshutar (Q610 L238)
			}
			_summons.put(boss.id(), npc);
			return true;
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not summon " + boss.name() + " (" + boss.id() + "): " + e.getMessage(), e);
			if (npc != null)
			{
				dropSpawn(altar, npc);
			}
			return false;
		}
	}

	static void dropSpawn(Altar altar, Npc npc)
	{
		final org.l2jmobius.gameserver.model.script.Quest script = (altar == null) ? null : org.l2jmobius.gameserver.managers.ScriptManager.getInstance().getQuest(altar.quest());
		if ((script != null) && (altar.timer() != null))
		{
			script.cancelQuestTimer(altar.timer(), npc, null);
		}
		npc.deleteMe();
	}

	void unsummon(int bossId, boolean killed)
	{
		final Npc npc = _summons.remove(bossId);
		if (npc == null)
		{
			return;
		}
		final Altar altar = ALTARS.get(bossId);
		final org.l2jmobius.gameserver.model.script.Quest script = (altar == null) ? null : org.l2jmobius.gameserver.managers.ScriptManager.getInstance().getQuest(altar.quest());
		if ((script != null) && (altar.timer() != null))
		{
			script.cancelQuestTimer(altar.timer(), npc, null);
		}
		final boolean dead = npc.isDead(); // killed in the world (a player): the script's onKill already set the wait and the totem's return
		if (!dead)
		{
			npc.deleteMe();
		}
		if ((altar == null) || dead)
		{
			return;
		}
		if (killed)
		{
			// what the script's onKill does (Q604 L274-277, Q610/Q616 L162-167, Q625 L312-315): the altar waits 12-36 hours (times the respawn multipliers)
			final long minDelay = (long) (43_200_000L * org.l2jmobius.gameserver.config.NpcConfig.RAID_MIN_RESPAWN_MULTIPLIER);
			final long maxDelay = (long) (129_600_000L * org.l2jmobius.gameserver.config.NpcConfig.RAID_MAX_RESPAWN_MULTIPLIER);
			final long delay = minDelay + (long) (_host.random().nextDouble() * (Math.max(minDelay, maxDelay) - minDelay + 1)); // the host's seeded dice
			altarCalendar();
			if (_altarsOnSim)
			{
				synchronized (this)
				{
					_altarWaitSim.put(altar.respawnVar(), LivingClock.now() + delay); // the cold layer owns the wait above 1x: no stock variable, no stock timer
				}
			}
			else if (altar.totem() == 0)
			{
				org.l2jmobius.gameserver.managers.GlobalVariablesManager.getInstance().set(altar.respawnVar(), System.currentTimeMillis() + delay);
			}
			else
			{
				org.l2jmobius.gameserver.managers.GlobalVariablesManager.getInstance().set(altar.respawnVar(), String.valueOf(System.currentTimeMillis() + delay));
				if (script != null)
				{
					script.startQuestTimer("spawn_npc", delay, null, null); // the totem comes back after the wait
				}
			}
		}
		else if ((altar.totem() != 0) && !standing(altar.totem()) && altarWaitOver(altar))
		{
			// the ritual failed (the boss taken out alive, no wait running): the totem stands again at once (Q610/Q616 despawn_*, L144-148)
			org.l2jmobius.gameserver.model.script.Quest.addSpawn(altar.totem(), altar.totemAt().getX(), altar.totemAt().getY(), altar.totemAt().getZ(), altar.totemAt().getHeading(), false, 0, true);
		}
	}

	static double scriptHealPerSecond(int bossId, int minionId)
	{
		if ((bossId != 29001) || (minionId != 29003))
		{
			return 0.0;
		}
		final org.l2jmobius.gameserver.model.skill.Skill heal = org.l2jmobius.gameserver.data.xml.SkillData.getInstance().getSkill(4020, 1);
		if (heal == null)
		{
			return 0.0;
		}
		return healPower(heal) / Math.max(1.0, heal.getHitTime() / 1000.0);
	}

	static double healPower(org.l2jmobius.gameserver.model.skill.Skill heal)
	{
		double power = 0.0;
		for (org.l2jmobius.gameserver.model.effects.AbstractEffect effect : ColdHits.general(heal))
		{
			if (!effect.getClass().getSimpleName().equals("Heal"))
			{
				continue;
			}
			try
			{
				final java.lang.reflect.Field field = effect.getClass().getDeclaredField("_power");
				field.setAccessible(true);
				power = Math.max(power, field.getDouble(effect));
			}
			catch (ReflectiveOperationException | RuntimeException e)
			{
				LOGGER.warning("LivingPopulation: could not read the power of heal skill " + heal.getId() + " (" + effect.getClass().getSimpleName() + "): " + e.getMessage());
			}
		}
		return power;
	}

	/**
	 * A raid boss's attack and defence as the server fights it: NPC.ini's Raid*Multiplier apply at run time (CreatureStat) on top of the template, to
	 * every NPC the server counts as raid, a raid boss or grand boss and the privates it brings (Monster.setIsRaidMinion). NpcStatMultipliers.ini is
	 * in the template already.
	 * <p>
	 * FPC-846: the template's numbers are base values. Every NPC's stat calculator multiplies them as for a player (Formulas NPC_STD_CALCULATOR):
	 * P.Atk by its STR bonus and level modifier, M.Atk by the square of both its INT bonus and level modifier, P.Def by the level modifier, M.Def by
	 * its MEN bonus and level modifier. The planner used the bare base values, so Ragraman (level 30, STR 60) planned at 312 P.Atk hit at about 900
	 * live (2026-12-22: 279 to 335 a hit on a 290 P.Def tank the plan expected to take 32 HP/s).
	 * @param raid the NPC counts as raid; null reads it from the template's type
	 */
	static double pAtk(NpcTemplate template, Boolean raid)
	{
		return template.getBasePAtk() * org.l2jmobius.gameserver.model.stats.BaseStat.strBonus(template.getBaseSTR()) * levelMod(template) * (isRaid(template, raid) ? org.l2jmobius.gameserver.config.NpcConfig.RAID_PATTACK_MULTIPLIER : 1.0);
	}

	static double mAtk(NpcTemplate template, Boolean raid)
	{
		final double intBonus = org.l2jmobius.gameserver.model.stats.BaseStat.intBonus(template.getBaseINT());
		final double level = levelMod(template);
		return template.getBaseMAtk() * intBonus * intBonus * level * level * (isRaid(template, raid) ? org.l2jmobius.gameserver.config.NpcConfig.RAID_MATTACK_MULTIPLIER : 1.0);
	}

	static double pDef(NpcTemplate template, Boolean raid)
	{
		return template.getBasePDef() * levelMod(template) * (isRaid(template, raid) ? org.l2jmobius.gameserver.config.NpcConfig.RAID_PDEFENCE_MULTIPLIER : 1.0);
	}

	static double mDef(NpcTemplate template, Boolean raid)
	{
		return template.getBaseMDef() * org.l2jmobius.gameserver.model.stats.BaseStat.menBonus(template.getBaseMEN()) * levelMod(template) * (isRaid(template, raid) ? org.l2jmobius.gameserver.config.NpcConfig.RAID_MDEFENCE_MULTIPLIER : 1.0);
	}

	/** @return the level modifier the server applies to an NPC's stats, (level + 89) / 100 (Creature.getLevelMod) */
	private static double levelMod(NpcTemplate template)
	{
		return (template.getLevel() + 89) / 100.0;
	}

	private static boolean isRaid(NpcTemplate template, Boolean raid)
	{
		return (raid != null) ? raid : (template.isType("RaidBoss") || template.isType("GrandBoss"));
	}

	static List<RaidPlanner.Strike> raidStrikes(NpcTemplate template, double skillSeconds, org.l2jmobius.gameserver.model.actor.instance.Monster body)
	{
		final List<RaidPlanner.Strike> strikes = new ArrayList<>();
		final boolean raid = template.isType("RaidBoss") || template.isType("GrandBoss");
		for (org.l2jmobius.gameserver.model.actor.holders.npc.MinionHolder minion : template.getParameters().getMinionList("Privates"))
		{
			final NpcTemplate minionTemplate = NpcData.getInstance().getTemplate(minion.getId());
			if ((minionTemplate != null) && (minion.getCount() > 0))
			{
				// A killed private comes back as the server brings it back (Attackable.doDie -> MinionList.onMinionDie): its NPC.ini CustomMinionsRespawnTime, else a
				// raid's RaidMinionRespawnTime; a boss script that respawns its own (Queen Ant's nurses and royals) overrides it.
				final double scripted = GRAND_BOSS_RESPAWN_SECONDS.getOrDefault(minion.getId(), -1.0);
				final double respawn = (scripted >= 0.0) ? scripted : org.l2jmobius.gameserver.config.NpcConfig.MINIONS_RESPAWN_TIME.containsKey(minion.getId()) ? org.l2jmobius.gameserver.config.NpcConfig.MINIONS_RESPAWN_TIME.get(minion.getId()) : (raid ? (org.l2jmobius.gameserver.config.NpcConfig.RAID_MINION_RESPAWN_TIMER / 1000.0) : 0.0);
				// A minion its boss's script keeps on healing (Queen Ant's nurses: disableCoreAI, heals only) does not hit.
				final double healEach = scriptHealPerSecond(template.getId(), minion.getId());
				strikes.add(minionStrike(minionTemplate, minion.getCount(), raid, respawn, healEach));
			}
		}
		// Minions a grand boss's script spawns on its own, beside the template's privates (ai/bosses Core, Orfen).
		for (int[] extra : GRAND_BOSS_SCRIPT_MINIONS.getOrDefault(template.getId(), List.of()))
		{
			final NpcTemplate minionTemplate = NpcData.getInstance().getTemplate(extra[0]);
			if (minionTemplate != null)
			{
				strikes.add(new RaidPlanner.Strike(pAtk(minionTemplate, raid), extra[1] * Math.max(0.1, minionTemplate.getBasePAtkSpd() / 500.0), false, extra[1] * minionTemplate.getBaseHpMax(), extra[2], 0.0));
			}
		}
		strikes.addAll(skillStrikes(template, pAtk(template, raid), mAtk(template, raid), skillSeconds, skill -> 1, false, (body == null) ? LivingPopulationManager::templateCycleSeconds : skill -> RaidPlanner.cycleMs(ColdRotation.reuseMs(body, skill), ColdRotation.castMs(body, skill)) / 1000.0));
		return strikes;
	}

	/**
	 * A group of minions as one strike (FPC-862): a melee group's plain hits fall on the tank that holds it; a ranged group shoots whom it picks, so its
	 * plain hits count on every member (the planner's area terms) while it stands. Its damage skills count too, each once per its cycle (reuse and cast
	 * time) per minion: a melee one's single target skills on the tank, a ranged one's, and any area skill, on every member. Before FPC-862 the
	 * minions' skills were left out and every minion was held by the tank.
	 */
	static RaidPlanner.Strike minionStrike(NpcTemplate minionTemplate, int count, Boolean raid, double respawn, double healEach)
	{
		final double hitsPerSecond = count * Math.max(0.1, minionTemplate.getBasePAtkSpd() / 500.0);
		final double pAtk = (healEach > 0.0) ? 0.0 : pAtk(minionTemplate, raid);
		final boolean ranged = HotRaidParties.rangedMinion(minionTemplate);
		double tankRate = ranged ? 0.0 : (pAtk * hitsPerSecond); // attack power a second on the tank
		double areaRate = ranged ? (pAtk * hitsPerSecond) : 0.0; // attack power a second on every member
		if (healEach <= 0.0)
		{
			final double mAtk = mAtk(minionTemplate, raid);
			for (org.l2jmobius.gameserver.model.skill.Skill skill : minionTemplate.getSkills().values())
			{
				if (skill.isPassive() || !skill.isDamage() || (skill.getPower() <= 0.0))
				{
					continue;
				}
				final double perSecond = count / Math.max(1.0, LivingPopulationManager.templateCycleSeconds(skill));
				final double power = skill.isMagic() ? ((91.0 / 70.0) * Math.sqrt(Math.max(1.0, mAtk)) * skill.getPower()) : (pAtk + skill.getPower());
				if (ranged || skill.isAOE() || (skill.getCastRange() > 300))
				{
					areaRate += power * perSecond;
				}
				else
				{
					tankRate += power * perSecond;
				}
			}
		}
		final double hp = count * minionTemplate.getBaseHpMax();
		return new RaidPlanner.Strike((hitsPerSecond > 0.0) ? (tankRate / hitsPerSecond) : 0.0, hitsPerSecond, false, hp, respawn, count * healEach, 0.0, areaRate, 0.0);
	}

	static List<RaidPlanner.Strike> skillStrikes(NpcTemplate template, double pAtk, double mAtk, double skillSeconds, java.util.function.ToIntFunction<org.l2jmobius.gameserver.model.skill.Skill> count, boolean againstMDef, java.util.function.ToDoubleFunction<org.l2jmobius.gameserver.model.skill.Skill> cycleSeconds)
	{
		final List<RaidPlanner.Strike> strikes = new ArrayList<>();
		for (org.l2jmobius.gameserver.model.skill.Skill skill : template.getSkills().values())
		{
			if (skill.isPassive() || !skill.isDamage() || (skill.getPower() <= 0.0))
			{
				continue;
			}
			final int users = count.applyAsInt(skill);
			if (users <= 0)
			{
				continue;
			}
			final double interval = Math.max(Math.max(1.0, skillSeconds), cycleSeconds.applyAsDouble(skill));
			if (skill.isMagic())
			{
				final double magic = (91.0 / 70.0) * Math.sqrt(Math.max(1.0, mAtk)) * skill.getPower();
				strikes.add(againstMDef ? new RaidPlanner.Strike(0.0, users / interval, skill.isAOE(), 0.0, 0.0, 0.0, magic) : new RaidPlanner.Strike(magic, users / interval, skill.isAOE()));
			}
			else
			{
				strikes.add(new RaidPlanner.Strike(pAtk + skill.getPower(), users / interval, skill.isAOE()));
			}
		}
		return strikes;
	}

	final class RaidHost implements RaidDirector.Host
	{
		private final ZoneCombat _model;

		RaidHost(ZoneCombat model)
		{
			_model = model;
		}

		/**
		 * The raid gets ready at the boss as the hot party does: each member casts its buffs (a buff for one member on each of the others in its party
		 * of 9, a party buff once), all at once, then they sit until the MP the round cost is back (the slowest member decides both).
		 */
		@Override
		public long prepMs(List<ColdBot> members, RaidPlanner.Team team)
		{
			if (_host.coldModel() != 4)
			{
				return 0; // shortcut: on 2.0 there are no bodies to read buffs from, so no preparation is counted
			}
			final int others = Math.max(0, Math.min(RaidPlanner.PARTY_SIZE, members.size()) - 1);
			long buffing = 0;
			double resting = 0;
			synchronized (ColdBody.class)
			{
				for (ColdBot bot : members)
				{
					final ColdMatchup table = raidTable(bot);
					if (table == null)
					{
						continue;
					}
					long ms = 0;
					double mp = 0;
					for (org.l2jmobius.gameserver.model.skill.Skill skill : ColdParty.buffsOf(table.body()))
					{
						final int casts = (skill.getTargetType() == org.l2jmobius.gameserver.model.skill.targets.TargetType.PARTY) ? 1 : others;
						ms += casts * ColdRotation.castMs(table.body(), skill);
						mp += casts * org.l2jmobius.gameserver.managers.PhantomCombatActions.mpCost(table.body(), skill);
					}
					buffing = Math.max(buffing, ms);
					final double regen = org.l2jmobius.gameserver.model.stats.Formulas.calcMpRegen(table.body()) / ColdLoop.REGEN_TICK_S * ColdLoop.SIT_OVER_STAND;
					if ((mp > 0) && (regen > 0))
					{
						resting = Math.max(resting, Math.min(mp, table.body().getMaxMp()) / regen);
					}
				}
			}
			return buffing + Math.round(resting * 1000);
		}

		/**
		 * On cold sim 4.0 the member's MP in a fight against this boss: its measured shot window's MP phases (the same measure member() reads, so no new
		 * window: the burst while its MP lasted, the steady pace after) and its max MP off its body. Null on 2.0, for a member that plays no window (healers,
		 * buffers) or spends no MP, or one not measured yet.
		 */
		@Override
		public RaidPlanner.Mana mana(ColdBot bot, RaidDirector.BossInfo boss)
		{
			if (_host.coldModel() != 4)
			{
				return null;
			}
			final FourRaid four = fourRaid(bot, boss, false); // sieges build their members with member() (everyoneFights false): the same measure
			if ((four == null) || (four == PENDING) || (four.mp().burstRate() <= 0.0))
			{
				return null;
			}
			synchronized (ColdBody.class)
			{
				final ColdMatchup table = raidTable(bot);
				if (table == null)
				{
					return null;
				}
				final Player body = table.body();
				return new RaidPlanner.Mana(four.mp(), body.getMaxMp(), ColdRotation.HUNTER_MP_RESERVE / 100.0);
			}
		}

		@Override
		public String raidNote(long botId)
		{
			final String note = _raidNotes.get(botId);
			final double[] formula = _raidFormula.get(botId);
			if (formula == null)
			{
				return note;
			}
			final String cross = "formula " + Math.round(formula[0]) + "/s" + ((formula[1] > 0.0) ? " (not measured yet: counted at the formula)" : "");
			return (note == null) ? cross : (note + ", " + cross);
		}

		@Override
		public RaidPlanner.Member member(ColdBot bot, RaidDirector.BossInfo boss, ColdLife.Context life)
		{
			if (!ColdLife.isHunting(bot.getActivity()) || (bot.getEscapes() < 1L) || ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()))
			{
				return null; // a raid is left from hunting, with a Scroll of Escape to come home with
			}
			return build(bot, boss, life, false, true);
		}

		/**
		 * @param everyoneFights also a healer's or buffer's own damage counts (a small fight with no one else to deal it)
		 * @param measured on cold sim 4.0, its measured numbers (false: 2.0's raid math, a clan quest fight that waited out its measurements)
		 * @return the bot as a fighter against this boss in the raid planner, or null when its class has no template (whatever it is doing)
		 */
		RaidPlanner.Member build(ColdBot bot, RaidDirector.BossInfo boss, ColdLife.Context life, boolean everyoneFights, boolean measured)
		{
			final PlayerTemplate template = PlayerTemplateData.getInstance().getTemplate(bot.getClassId());
			if (template == null)
			{
				return null;
			}
			final int level = bot.getLevel();
			final ZoneCombat.Stats stats = ColdLife.statsOf(bot, life.gear(), _model);
			final ZoneCombat.ZoneStats zone = new ZoneCombat.ZoneStats(boss.name(), boss.level(), boss.level(), boss.level(), boss.hp(), boss.pDef(), boss.mDef(), boss.pAtk(), boss.mAtk(), 0.0, 1, 0.0, 0.0, 0.0, boss.atkSpeed(), 0.0, 0.0);
			final double skills = ZoneCombat.skillFraction(_host.skillTree(bot.getClassId()), SkillPlanner.decode(bot.getSkills()), level);
			final int seat = raidSeat(bot.getClassId());
			final boolean fights = everyoneFights || (seat == 0) || (seat == 1);
			// On cold sim 4.0 the damage, shot use and heals come from the bot's own body (its damage window on the boss and its heal); else 2.0's raid math.
			FourRaid four = ((_host.coldModel() == 4) && measured) ? fourRaid(bot, boss, everyoneFights) : null;
			boolean estimated = false;
			if (four == PENDING)
			{
				// Not measured yet (queued). With RaidFormulaFallback (FPC-573) it counts at the 2.0 formula at 85% until its measure is in; else it waits.
				final RaidDirector.Config config = _host.raidConfig();
				if ((config == null) || !config.formulaFallback())
				{
					return null;
				}
				four = null;
				estimated = true;
			}
			if ((_host.coldModel() == 4) && measured && (four == null) && !estimated)
			{
				return null; // cannot be measured: not a candidate this pass
			}
			if (four != null)
			{
				_raidHealMana.put(bot.getId(), new HealHeld(boss.id(), four.healMana()));
			}
			else
			{
				_raidHealMana.remove(bot.getId());
			}
			if (four != null)
			{
				_raidShotRate.put(bot.getId(), four.shots()); // what supplies() takes after the fight (the last boss it was a candidate for is the one it was taken for)
			}
			// Shots and potions last as long as the stock does at the rate the fight uses them (as in hunting: part of the fight is shot, part is not).
			// On 4.0 the shots go at the window's burst rate while its MP lasts, then at its steady rate.
			final double shotRate = (four != null) ? four.shotsPerSecond() : _model.raidShotRate(bot.getClassId(), level);
			final double shotSeconds = (!bot.isRewardClaimed() || (shotRate <= 0.0)) ? Double.POSITIVE_INFINITY : (four != null) ? four.shots().timeTo(Math.max(0L, bot.getSoulshots())) : (Math.max(0L, bot.getSoulshots()) / shotRate);
			// Only a tank seat drinks (the team's healer keeps the others up), and the planner counts only the planned tank's (3.0: "in raids only the tank
			// drinks potions").
			final double[] potions = (seat == 0) ? tankPotions(bot, four != null) : new double[2];
			final double potionHps = potions[0];
			final double potionSeconds = potions[1];
			final double share = estimated ? FORMULA_SHARE : 1.0;
			final double plain = !fights ? 0.0 : (four != null) ? four.plainDps() : (_model.raidDps(zone, bot.getClassId(), level, stats, skills, 0.0, _host.usesBlessed(bot)) * share);
			final double formulaShot = !fights ? 0.0 : (_model.raidDps(zone, bot.getClassId(), level, stats, skills, 1.0, _host.usesBlessed(bot)) * FORMULA_SHARE);
			final double shot = (!fights || (shotSeconds <= 0.0)) ? plain : (four != null) ? four.shotDps() : estimated ? formulaShot : _model.raidDps(zone, bot.getClassId(), level, stats, skills, 1.0, _host.usesBlessed(bot));
			if (fights && (_host.coldModel() == 4))
			{
				_raidFormula.put(bot.getId(), new double[] { formulaShot, estimated ? 1.0 : 0.0 }); // the dealers line's cross-check (FPC-573)
			}
			final double heal = (seat != 3) ? 0.0 : (four != null) ? four.healPerSecond() : _model.raidHealPerSecond(bot.getClassId(), level, stats.attack());
			final RaidPlanner.Seat role = (seat == 0) ? RaidPlanner.Seat.TANK : (seat == 3) ? RaidPlanner.Seat.HEALER : (seat == 2) ? RaidPlanner.Seat.BUFFER : RaidPlanner.Seat.DAMAGE;
			// On 4.0 its HP and P.Def are its body's with the self buffs it keeps up; what its party's buffs add comes through buffs() once the planner knows the party.
			// shortcut: on 4.0 a buffer's Member.buff is still 2.0's raidBuff, used only to rank buffers in assemble (the fight takes the measured gain from buffs());
			// upgrade by ranking on a measured gain.
			// A bot counted at the formula (FPC-575) takes its HP and P.Def from its own body (its gear, CON and passives; no buffs), already built for the
			// queued measure: the class's base HP for its level left out all of that (a level 31 tank at 771 HP failed the 12 s tank check).
			final double[] own = estimated ? bodyDefence(bot) : null;
			final double hp = (four != null) ? four.hp() : (own != null) ? own[0] : template.getBaseHpMax(level);
			final double pDef = (four != null) ? four.pDef() : (own != null) ? own[1] : (stats.pDef() * _model.raidDefence(bot.getClassId(), level));
			final double buff = (seat == 2) ? _model.raidBuff(bot.getClassId(), level) : 1.0;
			if ((four != null) && fights)
			{
				// 4.0: its damage as the window's burst while its MP lasts and its steady pace after (RaidPlanner.Member.damageIn); dps/plain stay the window's averages.
				return new RaidPlanner.Member(bot.getId(), role, shot, hp, pDef, heal, buff, plain, shotSeconds, potionHps, potionSeconds, four.shotPhase(), four.plainPhase());
			}
			return new RaidPlanner.Member(bot.getId(), role, shot, hp, pDef, heal, buff, plain, shotSeconds, potionHps, potionSeconds);
		}

		/** @return its raid body's max HP and P.Def as it stands (no buffs), or null without a body (FPC-575) */
		private double[] bodyDefence(ColdBot bot)
		{
			synchronized (ColdBody.class)
			{
				final ColdMatchup table = raidTable(bot);
				if (table == null)
				{
					return null;
				}
				final Player body = table.body();
				return new double[] { body.getMaxHp(), body.getPDef(null) };
			}
		}

		/**
		 * @param fourMeasured on 4.0 with its measured numbers: the potions it carries, kind by kind, as the solo 4.0 hunter drinks them (ColdMatchup.potionHeal,
		 *            the item's reuse); else 2.0's flat rate
		 * @return a tank's potions in the plan: {heal a second, seconds they last}
		 */
		double[] tankPotions(ColdBot bot, boolean fourMeasured)
		{
			if (fourMeasured)
			{
				final double[][] kinds = potionKinds();
				return RaidPlanner.potions(potionCounts(bot), kinds[0], kinds[1], kinds[2]);
			}
			final double potionRate = (_host.travelConfig().potionsPerHour() * LivingSupplies.potionUseFactor(bot.getClassId())) / 3600.0;
			return new double[] { potionRate * ZoneCombat.raidPotionHeal(bot.getLevel()), (potionRate <= 0.0) ? 0.0 : (Math.max(0L, bot.getPotions()) / potionRate) };
		}

		/** @return how many of each healing potion it carries, in {@link LivingSupplies#POTION_IDS} order (the order the hot bot drinks them in) */
		private static long[] potionCounts(ColdBot bot)
		{
			final long[] counts = new long[LivingSupplies.POTION_IDS.length];
			for (int i = 0; i < counts.length; i++)
			{
				counts[i] = bot.getPotionCount(LivingSupplies.POTION_IDS[i]);
			}
			return counts;
		}

		/**
		 * @return per healing potion ({@link LivingSupplies#POTION_IDS} order): {heal a second, its abnormal seconds, its item reuse seconds}, read as the solo 4.0
		 *         hunter reads them (ColdMatchup.potionHeal: the item skill's HealOverTime power and abnormal time; the reuse is the item's reuse_delay); a kind
		 *         with no heal or no reuse gets 0 (not drunk)
		 */
		private static double[][] potionKinds()
		{
			final int n = LivingSupplies.POTION_IDS.length;
			final double[][] kinds = new double[3][n];
			for (int i = 0; i < n; i++)
			{
				final double[] heal = ColdMatchup.potionHeal(LivingSupplies.POTION_IDS[i]);
				final ItemTemplate item = ItemData.getInstance().getTemplate(LivingSupplies.POTION_IDS[i]);
				if ((heal != null) && (item != null))
				{
					kinds[0][i] = heal[0];
					kinds[1][i] = heal[1];
					kinds[2][i] = item.getReuseDelay() / 1000.0;
				}
			}
			return kinds;
		}

		/**
		 * A raid member's numbers on cold sim 4.0, measured on its body against the boss (kept in the body's {@link RaidMeasures}).
		 * @param shotDps damage a second with its shots ({@link ColdRotation#damageWindow})
		 * @param plainDps damage a second with none
		 * @param shotsPerSecond shots fired a second in the shot window
		 * @param healPerSecond the HP a second its heal for others gives over the window ({@link ColdParty#healPerSecond}), 0 without one
		 * @param hp its max HP with the self buffs it keeps up
		 * @param pDef its P.Def with them
		 * @param selfBuffs those self buffs and stances (from its shot window; from its playstyle for a member that plays no window, {@link ColdRotation#playstyleSelfBuffs})
		 * @param partBuffs the self buffs up only part of the time, with their share of it (counted by that share in hp and pDef)
		 * @param shotPhase its shot window's damage as burst and steady phases
		 * @param plainPhase its plain window's
		 * @param shots its shot window's shots a second as burst and steady phases
		 * @param mp its shot window's net MP spent a second as burst and steady phases ({@link ColdRotation.Window#mp}; flat 0 for a member that plays no window)
		 * @param healMana a healer's heal on its MP terms (FPC-573), null for the others
		 */
		private record FourRaid(double shotDps, double plainDps, double shotsPerSecond, double healPerSecond, double hp, double pDef, List<Integer> selfBuffs, Map<Integer, Double> partBuffs, RaidPlanner.Phase shotPhase, RaidPlanner.Phase plainPhase, RaidPlanner.Phase shots, RaidPlanner.Phase mp, RaidPlanner.HealMana healMana)
		{
		}

		/** What {@link #fourRaid} answers for a bot whose measure is queued and not done yet (FPC-573: the formula fallback may count it meanwhile). */
		private static final FourRaid PENDING = new FourRaid(0, 0, 0, 0, 0, 0, List.of(), Map.of(), RaidPlanner.Phase.flat(0), RaidPlanner.Phase.flat(0), RaidPlanner.Phase.flat(0), RaidPlanner.Phase.flat(0), null);

		/**
		 * @return whether its servitor, cubics or pet are out in the window, as ColdLoop has them in a fight: its own pet, or crystals for the servitor or
		 *         cubics; a servitor that eats crystals (Summon's consume item and interval, ColdRotation.summoned) needs its upkeep over the longest fight
		 *         the planner allows (RaidPlanner.Params.maxFightSeconds), else the raid is planned without it
		 */
		private boolean fourPet(ColdBot bot, Player body)
		{
			if (ColdBody.petOf(body) != null)
			{
				return true;
			}
			final ColdSide side = coldSide(bot, body);
			return side.crystals() >= raidCrystals(side);
		}

		/**
		 * @return the crystals its servitor needs for a raid: its upkeep over the planner's longest fight, at least the one crystal ColdLoop asks for
		 *         shortcut: sized on the planner's fight cap, not the planned kill time (a team is planned after its members' numbers); upgrade by planning
		 *         each member with and without its servitor and keeping the measure that its crystals cover for the team's kill time.
		 */
		private double raidCrystals(ColdSide side)
		{
			final RaidDirector.Config config = _host.raidConfig();
			final double fightMs = (config == null) ? 0.0 : (config.planner().maxFightSeconds() * 1000.0);
			return (side.summonUpkeepPerHour() <= 0.0) ? 1.0 : Math.max(1.0, Math.ceil((side.summonUpkeepPerHour() / 3_600_000.0) * fightMs));
		}

		/**
		 * @return the measure's key in its body's RaidMeasures: the boss, whether its pet is out (the shots are part of the body's own key), and whether every
		 *         seat's damage window is measured (a clan quest fight)
		 */
		private String fourKey(ColdBot bot, Player body, RaidDirector.BossInfo boss, boolean everyoneFights)
		{
			return boss.id() + "/" + fourPet(bot, body) + (everyoneFights ? "/all" : "");
		}

		/**
		 * Queues one measurement to the raid measurer, once per key. It runs under ColdBody.class, drops itself when the body fell out of _coldBodies
		 * meanwhile. On an error the body it played is dropped from its cache (never reused in the state the throw left), and the failure is counted
		 * for the (body key, boss) pair and logged; {@link #RAID_FAIL_LIMIT} failures within {@link #raidFailBoundMs} leave the pair out of raids.
		 * After each job the thread sleeps at least as long as the job held the lock (Java monitors are unfair: with a backlog it could otherwise take
		 * ColdBody.class again before the waiting resolver), so the resolver gets at least half the lock time.
		 * shortcut: the measuring holds ColdBody.class for a whole job; upgrade by measuring on private clones of the bodies outside the lock.
		 * @param into the holder's map the result goes in ({@link RaidMeasures#done} or {@link RaidMeasures#gains})
		 * @param played the body the job plays (the member's body, or its buffed copy)
		 * @param measure the measurement; null = nothing stored (measured again when wanted)
		 */
		private void enqueueRaid(RaidMeasures holder, Map<String, Object> into, Player body, Player played, String key, String failKey, java.util.function.Supplier<Object> measure)
		{
			if (holder.pending.contains(key) || (_raidPendingCount >= RAID_MEASURE_QUEUE))
			{
				return;
			}
			holder.pending.add(key);
			_raidPendingCount++;
			if (into == holder.gains)
			{
				_raidGainsQueued++;
			}
			if (LivingClock.speed() > 1)
			{
				// Above 1x the wait for a measure is not real time: the job runs here and then, so the bots that wait on it find it at their next check, as at 1x
				// where it is done within a tick's real seconds; a server too slow for the speed runs behind it (the clock steps per tick), never with longer waits.
				measureJob(holder, into, body, played, key, failKey, measure, false);
				return;
			}
			try
			{
				raidMeasurer().execute(() -> measureJob(holder, into, body, played, key, failKey, measure, true));
			}
			catch (java.util.concurrent.RejectedExecutionException e)
			{
				holder.pending.remove(key);
				_raidPendingCount = Math.max(0, _raidPendingCount - 1);
				if (into == holder.gains)
				{
					_raidGainsQueued = Math.max(0, _raidGainsQueued - 1);
				}
				LOGGER.warning("LivingPopulation: raid measure " + failKey + " skipped, the measuring thread is shut down.");
			}
		}

		private void measureJob(RaidMeasures holder, Map<String, Object> into, Player body, Player played, String key, String failKey, java.util.function.Supplier<Object> measure, boolean pace)
		{
			final long took;
			synchronized (ColdBody.class)
			{
				final long began = System.nanoTime();
				if (holder.pending.remove(key))
				{
					_raidPendingCount = Math.max(0, _raidPendingCount - 1); // (stop() zeroes the count)
					if (into == holder.gains)
					{
						_raidGainsQueued = Math.max(0, _raidGainsQueued - 1);
					}
				}
				if ((_raidMeasures.get(body) != holder) || raidFailed(failKey))
				{
					if (_raidMeasures.get(body) != holder)
					{
						_jobsDropped++; // its body left the cache before the job's turn: nothing is stored (FPC-575 log)
					}
					return;
				}
				try
				{
					final Object out = measure.get();
					if (out != null)
					{
						into.put(key, out);
						_jobsStored++;
					}
				}
				catch (Exception e)
				{
					dropColdBody(played);
					final long bound = raidFailBoundMs();
					final long at = LivingClock.now();
					_raidFails.values().removeIf(f -> (at - f[1]) >= bound); // expired records go on write too, so the map does not only shrink on read
					final long[] fail = _raidFails.computeIfAbsent(failKey, k -> new long[2]);
					fail[0]++;
					fail[1] = LivingClock.now();
					LOGGER.log(java.util.logging.Level.WARNING, "LivingPopulation: raid measure failed for body/boss " + failKey + " (" + fail[0] + " of " + RAID_FAIL_LIMIT + ((fail[0] >= RAID_FAIL_LIMIT) ? "; left out of raids for " + (raidFailBoundMs() / 60000L) + " min" : "; the body is rebuilt") + ").", e);
				}
				took = System.nanoTime() - began;
			}
			if (!pace)
			{
				return; // run inline on the resolver: nothing else waits for the lock
			}
			try
			{
				java.util.concurrent.TimeUnit.NANOSECONDS.sleep(Math.max(took, 1_000_000L));
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt(); // shut down: the executor drops the rest
			}
		}

		/**
		 * On cold sim 4.0 the buffs are measured as the 4.0 party measures them (resolveFourParty): the buffs each member of the party casts on the
		 * others ({@link ColdParty#buffsOf}: a buff for one member on the others, a party buff on everyone, its giver too; the best per abnormal type)
		 * go on the member's body ({@link #coldTable(ColdBot, Map, List)}), and the gain is its damage window, HP and P.Def with them over without.
		 * Every member's buffs count, not only the buffer seat's, as the hot party buffs and as prepMs charges the round. A gain not measured yet is
		 * queued to the measurer and counts as none, and the pass's team is not taken ({@link #settled}). On 2.0 none (null).
		 */
		@Override
		public RaidPlanner.Buffs buffs(RaidDirector.BossInfo boss, Map<Long, ColdBot> byId)
		{
			return buffs(boss, byId, false);
		}

		/** @param everyoneFights whether the members' own numbers were measured with every seat swinging (a clan quest fight: RaidHost.build's flag) */
		RaidPlanner.Buffs buffs(RaidDirector.BossInfo boss, Map<Long, ColdBot> byId, boolean everyoneFights)
		{
			return (_host.coldModel() != 4) ? null : new FourBuffs(boss, byId, everyoneFights);
		}

		/** On 4.0, queues the gains of the team assemble returned that are not measured yet (only that team's: trial teams queue nothing). */
		@Override
		public boolean settled(RaidPlanner.Buffs buffs, RaidPlanner.Team team)
		{
			if (!(buffs instanceof FourBuffs four))
			{
				return true;
			}
			final List<RaidPlanner.Member> members = team.members();
			boolean done = true;
			for (int i = 0; i < members.size(); i++)
			{
				final int start = (i / RaidPlanner.PARTY_SIZE) * RaidPlanner.PARTY_SIZE; // the same parties RaidPlanner.fight used
				if (four.lookup(members.subList(start, Math.min(members.size(), start + RaidPlanner.PARTY_SIZE)), members.get(i), true) == null)
				{
					done = false;
				}
			}
			// With RaidFormulaFallback (FPC-573) the team goes now: a gain still in the queue counts as none, as fight counted it (buffs only help).
			final RaidDirector.Config config = _host.raidConfig();
			final boolean goes = done || ((config != null) && config.formulaFallback());
			if (goes)
			{
				synchronized (ColdBody.class)
				{
					_raidGainWaiting.remove(four._boss.id()); // its team goes: it no longer waits on the queue
				}
			}
			return goes;
		}

		/** A healer's heal on its MP terms against this boss (FPC-573), or null when not measured on it (the healSeconds rule). */
		RaidPlanner.HealMana healManaOf(RaidPlanner.Member healer, int bossId)
		{
			final HealHeld held = _raidHealMana.get(healer.id());
			return ((held == null) || (held.bossId() != bossId)) ? null : held.mana();
		}

		/** One planning pass's 4.0 buff measure for one boss. */
		private final class FourBuffs implements RaidPlanner.Buffs
		{
			private final RaidDirector.BossInfo _boss;
			private final Map<Long, ColdBot> _byId;
			private final boolean _everyoneFights; // the members' own numbers were measured with every seat swinging (fourKey)
			private final Map<Long, List<org.l2jmobius.gameserver.model.skill.Skill>> _gives = new HashMap<>(); // a member's buffs for the others

			FourBuffs(RaidDirector.BossInfo boss, Map<Long, ColdBot> byId, boolean everyoneFights)
			{
				_boss = boss;
				_byId = byId;
				_everyoneFights = everyoneFights;
			}

			/** Puts this boss in line for the gains queue (or refreshes its place: a LinkedHashMap keeps the first insertion's order). Hold ColdBody.class. */
			private void waitForGains()
			{
				_raidGainWaiting.put(_boss.id(), LivingClock.now());
			}

			/** @return whether this boss may start the free gains queue: nobody waits longer (stale waiters dropped first); else it waits in line. Hold ColdBody.class. */
			private boolean gainTurn()
			{
				final RaidDirector.Config config = _host.raidConfig();
				final long stale = (config == null) ? 0L : (2L * config.checkMs());
				final long now = LivingClock.now();
				_raidGainWaiting.values().removeIf(asked -> (now - asked) > stale);
				// A boss a clan asked for goes before the open bosses (FPC-568): a clan raid waits on its own team's gains, and the open bosses
				// in line before it kept it waiting a turn each. Among clan bosses, and among the others, the one that waited longest goes first.
				final RaidDirector raids = _host.raids();
				final Set<Integer> clanBosses = (raids == null) ? Set.of() : raids.clanBossIds();
				Integer first = null;
				for (Integer waiting : _raidGainWaiting.keySet())
				{
					if (clanBosses.contains(waiting))
					{
						first = waiting;
						break;
					}
				}
				if ((first == null) && clanBosses.contains(_boss.id()))
				{
					return true; // no clan boss waits before it
				}
				if (first == null)
				{
					first = _raidGainWaiting.isEmpty() ? null : _raidGainWaiting.keySet().iterator().next();
				}
				if ((first == null) || (first == _boss.id()))
				{
					return true;
				}
				waitForGains();
				return false;
			}

			@Override
			public RaidPlanner.HealMana healMana(RaidPlanner.Member healer)
			{
				return healManaOf(healer, _boss.id());
			}

			/** A gain not measured yet counts as none while assemble tries teams; {@link #settled} queues the final team's. */
			@Override
			public RaidPlanner.BuffGain gain(List<RaidPlanner.Member> party, RaidPlanner.Member member)
			{
				final RaidPlanner.BuffGain gain = lookup(party, member, false);
				return (gain == null) ? RaidPlanner.BuffGain.NONE : gain;
			}

			/**
			 * @param enqueue whether to queue the measurement when it is missing
			 * @return the member's gain in this party, NONE when it has none to get, or null when it is not measured yet
			 */
			RaidPlanner.BuffGain lookup(List<RaidPlanner.Member> party, RaidPlanner.Member member, boolean enqueue)
			{
				final ColdBot bot = _byId.get(member.id());
				if (bot == null)
				{
					return RaidPlanner.BuffGain.NONE;
				}
				synchronized (ColdBody.class)
				{
					final List<ColdBot> givers = new ArrayList<>();
					for (RaidPlanner.Member other : party)
					{
						final ColdBot giver = _byId.get(other.id());
						if (giver != null)
						{
							givers.add(giver);
						}
					}
					final List<org.l2jmobius.gameserver.model.skill.Skill> list = _host.partyBuffsOn(bot, givers, _gives);
					if (list.isEmpty())
					{
						return RaidPlanner.BuffGain.NONE;
					}
					final ColdMatchup own = raidTable(bot);
					final Player body = (own == null) ? null : own.body();
					final RaidMeasures holder = (body == null) ? null : _raidMeasures.get(body);
					final String plainKey = (body == null) ? null : fourKey(bot, body, _boss, _everyoneFights);
					final Object measured = (holder == null) ? null : holder.done.get(plainKey);
					if (!(measured instanceof FourRaid plain))
					{
						return RaidPlanner.BuffGain.NONE; // not a candidate (member() measured it, so this is only a body that changed since)
					}
					final String key = "gain/" + plainKey + "/" + list.stream().map(b -> b.getId() + "-" + b.getLevel()).sorted().toList();
					if (holder.gains.get(key) instanceof RaidPlanner.BuffGain gain)
					{
						return gain;
					}
					// Its own failure record (not fourRaid's plain one): failed gain measures never take the member's plain numbers out of raids.
					final String failKey = coldBodyKey(bot, coldReagents(bot), List.of()) + "@" + _boss.id() + "/gain";
					if (raidFailed(failKey))
					{
						return RaidPlanner.BuffGain.NONE; // its plain numbers stand; the gain is not tried again until the failures expire
					}
					if ((_raidGainsQueued > 0) && (_raidGainBoss != _boss.id()))
					{
						if (enqueue)
						{
							waitForGains();
						}
						return null; // another boss's team is being measured: its buffed bodies are not pushed out before their turn (one boss at a time)
					}
					if (enqueue && (_raidGainsQueued == 0) && !gainTurn())
					{
						return null; // the queue is free but a boss that waited longer goes first
					}
					if (enqueue && !holder.pending.contains(key) && (_raidPendingCount < RAID_MEASURE_QUEUE))
					{
						_raidGainBoss = _boss.id();
						_raidGainWaiting.remove(_boss.id());
						// The buffed body is made here, on the resolver (it reads the bot's row), in the raid's own body cache; the measurer only plays it.
						final ColdMatchup table = coldTable(bot, coldReagents(bot), list, _raidBuffedBodies);
						final org.l2jmobius.gameserver.model.actor.instance.Monster mob = _raidBossBodies.computeIfAbsent(GrandBossEntry.foughtId(_boss.id()), RaidHost::bossBody);
						if ((table != null) && (mob != null))
						{
							final Player buffed = table.body();
							final boolean mystic = LivingSupplies.isMystic(bot.getClassId());
							final ColdRotation.Shots shots = new ColdRotation.Shots(!mystic, mystic, coldShots(bot).blessed());
							final boolean withPet = fourPet(bot, body);
							enqueueRaid(holder, holder.gains, body, buffed, key, failKey, () ->
							{
								if (!_raidBuffedBodies.containsValue(buffed))
								{
									return null; // the buffed body fell out before its turn: measured again when wanted
								}
								for (org.l2jmobius.gameserver.model.skill.Skill buff : list)
								{
									if (!buffed.isAffectedBySkill(buff.getId()))
									{
										buff.applyEffects(buffed, buffed); // as coldTable puts back a buff that ran out
									}
								}
								// The member's 4.0 numbers (fourRaid) are its own body's with no party buffs and no baseline buff (2.0's ZoneCombat.buff is not
								// used on 4.0), so this measured gain is the only buff on its damage: nothing is counted twice.
								double damage = 1.0; // not capped (owner decision: 4.0's gains are measured buffs)
								// A plain shot window that dealt less than one HP over the whole window dealt nothing: a ratio on it would blow up, so no gain.
								if ((plain.shotDps() * (ColdRotation.WINDOW_MS / 1000.0)) >= 1.0)
								{
									// shortcut: the gain on its shot window is used on its plain damage too; upgrade by measuring the plain window with the buffs as well.
									damage = ColdRotation.damageWindow(buffed, mob, shots, withPet).dps() / plain.shotDps();
								}
								else if ((plain.shotDps() > 0) && !_raidGainZeroLogged)
								{
									_raidGainZeroLogged = true;
									LOGGER.warning("LivingPopulation: raid buff gain for " + bot.getName() + " on " + _boss.name() + ": its plain window dealt ~0 damage, damage gain taken as 1 (logged once).");
								}
								final double[] defence = defence(buffed, plain.selfBuffs(), plain.partBuffs());
								final double hpGain = defence[0] / Math.max(1.0, plain.hp());
								final double pDefGain = defence[1] / Math.max(1.0, plain.pDef());
								return new RaidPlanner.BuffGain(Double.isFinite(damage) ? damage : 1.0, Double.isFinite(hpGain) ? hpGain : 1.0, Double.isFinite(pDefGain) ? pDefGain : 1.0);
							});
						}
					}
					return null;
				}
			}
		}

		/**
		 * @param body a raid member's body (with any buffs given it already on)
		 * @param selfBuffs the self buffs and stances it keeps up ({@link ColdRotation.Window#selfBuffs})
		 * @param partBuffs the self buffs up only part of the time, with their share ({@link ColdRotation.Window#partBuffs}): each adds its gain over the
		 *            kept ones times its share (shortcut: two partial buffs count as if each were the only one up, no overlap; upgrade by their joint uptime)
		 * @return its max HP and P.Def with them on; they are taken off again, as a fight timeline leaves the body. Hold ColdBody.class.
		 */
		private static double[] defence(Player body, List<Integer> selfBuffs, Map<Integer, Double> partBuffs)
		{
			final List<org.l2jmobius.gameserver.model.skill.Skill> put = new ArrayList<>();
			for (int id : selfBuffs)
			{
				final org.l2jmobius.gameserver.model.skill.Skill skill = body.getKnownSkill(id);
				if ((skill != null) && !body.isAffectedBySkill(id))
				{
					skill.applyEffects(body, body);
					put.add(skill);
				}
			}
			final double[] out = { body.getMaxHp(), body.getPDef(null) };
			final double baseHp = out[0];
			final double basePDef = out[1];
			for (Map.Entry<Integer, Double> entry : partBuffs.entrySet())
			{
				final org.l2jmobius.gameserver.model.skill.Skill skill = body.getKnownSkill(entry.getKey());
				if ((skill == null) || body.isAffectedBySkill(entry.getKey()))
				{
					continue; // already on (given by the party): nothing more to weigh
				}
				skill.applyEffects(body, body);
				out[0] += entry.getValue() * (body.getMaxHp() - baseHp);
				out[1] += entry.getValue() * (body.getPDef(null) - basePDef);
				body.stopSkillEffects(org.l2jmobius.gameserver.model.skill.enums.SkillFinishType.REMOVED, skill.getId());
			}
			for (org.l2jmobius.gameserver.model.skill.Skill skill : put)
			{
				body.stopSkillEffects(org.l2jmobius.gameserver.model.skill.enums.SkillFinishType.REMOVED, skill.getId());
			}
			return out;
		}

		/** @return a boss's unspawned body (a RaidBoss or GrandBoss as the server makes it: not lethalable, isRaid), or null for an unknown template */
		private static org.l2jmobius.gameserver.model.actor.instance.Monster bossBody(int npcId)
		{
			final org.l2jmobius.gameserver.model.actor.templates.NpcTemplate template = NpcData.getInstance().getTemplate(npcId);
			if (template == null)
			{
				return null;
			}
			// A castle guard (a siege's strongest guard, LivingSieges) is a Defender, not a Monster: its stats on a Monster body (ColdBody.guard).
			final org.l2jmobius.gameserver.model.actor.instance.Monster boss = template.isType("RaidBoss") ? new org.l2jmobius.gameserver.model.actor.instance.RaidBoss(template) : template.isType("GrandBoss") ? new org.l2jmobius.gameserver.model.actor.instance.GrandBoss(template) : template.isType("Defender") ? ColdBody.guard(npcId) : ColdBody.monster(npcId);
			if (boss != null)
			{
				boss.setCurrentHpMp(boss.getMaxHp(), boss.getMaxMp());
			}
			return boss;
		}

		/**
		 * @return the bot's 4.0 raid numbers against this boss, or null when it is not a candidate this pass: no body (its class has no template), the boss
		 *         no template, or the pair failed to measure; {@link #PENDING} when its numbers are not measured yet (queued to the measurer; the
		 *         director counts it at the formula only with RaidFormulaFallback, FPC-573)
		 */
		private FourRaid fourRaid(ColdBot bot, RaidDirector.BossInfo boss, boolean everyoneFights)
		{
			synchronized (ColdBody.class)
			{
				final ColdMatchup table = raidTable(bot);
				final String failKey = coldBodyKey(bot, coldReagents(bot), List.of()) + "@" + boss.id();
				final org.l2jmobius.gameserver.model.actor.instance.Monster mob = ((table == null) || raidFailed(failKey)) ? null : _raidBossBodies.computeIfAbsent(GrandBossEntry.foughtId(boss.id()), RaidHost::bossBody);
				if (mob == null)
				{
					return null;
				}
				final Player body = table.body();
				final RaidMeasures holder = _raidMeasures.computeIfAbsent(body, b -> new RaidMeasures());
				final boolean withPet = fourPet(bot, body);
				final ColdSide side = coldSide(bot, body);
				if (withPet && (ColdBody.petOf(body) == null) && (side.summonCrystal() != 0) && (side.summonUpkeepPerHour() > 0.0))
				{
					_raidPetUpkeep.put(bot.getId(), new double[] { side.summonCrystal(), side.summonUpkeepPerHour() / 3_600_000.0 }); // charged by supplies() for the fight's time
				}
				else
				{
					_raidPetUpkeep.remove(bot.getId());
				}
				final String key = boss.id() + "/" + withPet + (everyoneFights ? "/all" : ""); // as fourKey
				if (holder.done.get(key) instanceof FourRaid known)
				{
					return known;
				}
				final int seat = raidSeat(bot.getClassId());
				final boolean mystic = LivingSupplies.isMystic(bot.getClassId());
				final ColdRotation.Shots own = coldShots(bot);
				enqueueRaid(holder, holder.done, body, body, key, failKey, () ->
				{
					double shotDps = 0;
					double plainDps = 0;
					double shotsPerSecond = 0;
					double heal = 0;
					RaidPlanner.HealMana healMana = null;
					List<Integer> selfBuffs = List.of();
					Map<Integer, Double> partBuffs = Map.of();
					RaidPlanner.Phase shotPhase = RaidPlanner.Phase.flat(0);
					RaidPlanner.Phase plainPhase = RaidPlanner.Phase.flat(0);
					RaidPlanner.Phase shotsPhase = RaidPlanner.Phase.flat(0);
					RaidPlanner.Phase mpPhase = RaidPlanner.Phase.flat(0);
					if (everyoneFights || (seat == 0) || (seat == 1))
					{
						// Its shot kind as it buys them (blessed when its row does), fired whether it carries any now: the stock decides how long they last.
						final ColdRotation.Window shot = ColdRotation.damageWindow(body, mob, new ColdRotation.Shots(!mystic, mystic, own.blessed()), withPet);
						final ColdRotation.Window bare = ColdRotation.damageWindow(body, mob, ColdRotation.Shots.NONE, withPet);
						shotDps = shot.dps();
						plainDps = bare.dps();
						shotsPerSecond = shot.soulshotsPerSecond() + shot.spiritshotsPerSecond();
						selfBuffs = shot.selfBuffs();
						partBuffs = shot.partBuffs();
						shotPhase = shot.damage();
						plainPhase = bare.damage();
						shotsPhase = shot.shots();
						mpPhase = shot.mp();
						// What its body brought to the measure, for the raid check's dealers line (FPC-571): log only.
						_raidNotes.put(bot.getId(), "P.Atk " + Math.round(body.getPAtk(mob)) + ", attack speed " + Math.round(body.getPAtkSpd()) + ", accuracy " + body.getAccuracy() + ", shots " + String.format(java.util.Locale.US, "%.2f", shot.soulshotsPerSecond() + shot.spiritshotsPerSecond()) + "/s, boss P.Def " + Math.round(mob.getPDef(body)) + ", evasion " + mob.getEvasionRate(body));
					}
					else
					{
						// A healer or buffer plays no window: its self buffs are the ones its playstyle would keep on itself, by the window's rule (kept up: on; up part
						// of the time: by its share).
						final Map<Integer, Double> shares = ColdRotation.shares(body, ColdRotation.playstyleSelfBuffs(body));
						selfBuffs = shares.entrySet().stream().filter(entry -> entry.getValue() >= 1.0).map(Map.Entry::getKey).sorted().toList();
						final Map<Integer, Double> part = new java.util.TreeMap<>();
						shares.forEach((id, share) -> { if (share < 1.0) part.put(id, share); });
						partBuffs = part;
					}
					if (seat == 3)
					{
						// Its heal with the shots it has charged (play leaves the body's shots as its last window set them, so they are set here).
						body.setChargedShot(org.l2jmobius.gameserver.model.item.enums.ShotType.SOULSHOTS, own.soulshots());
						body.setChargedShot(org.l2jmobius.gameserver.model.item.enums.ShotType.SPIRITSHOTS, own.spiritshots() && !own.blessed());
						body.setChargedShot(org.l2jmobius.gameserver.model.item.enums.ShotType.BLESSED_SPIRITSHOTS, own.spiritshots() && own.blessed());
						// The patient starts near empty, so a heal is not cut at the half of the healer's own HP it lacks (a raid's patient is the tank).
						// shortcut: the patient is the healer's own body, so the received-heal stats are the healer's; upgrade by measuring per (healer, tank)
						// pair once the team is planned.
						heal = ColdParty.healPerSecond(body, body, ColdRotation.WINDOW_MS, 1.0 / Math.max(1, body.getMaxHp()));
						healMana = ColdParty.healMana(body, body, 1.0 / Math.max(1, body.getMaxHp())); // its heal on its MP terms for the raid checks (FPC-573)
					}
					final double[] defence = defence(body, selfBuffs, partBuffs);
					return new FourRaid(shotDps, plainDps, shotsPerSecond, heal, defence[0], defence[1], selfBuffs, partBuffs, shotPhase, plainPhase, shotsPhase, mpPhase, healMana);
				});
				return PENDING;
			}
		}

		@Override
		public boolean open(RaidDirector.BossInfo boss)
		{
			final GrandBossEntry.Rule entry = GrandBossEntry.of(boss.id());
			if (entry != null)
			{
				return lairWhy(boss, entry) == null;
			}
			if (ColdWorld.fast() && !bossReady(boss.id()))
			{
				return false; // killed by a cold raid above 1x: dead until its sim-time respawn
			}
			final org.l2jmobius.gameserver.model.actor.Attackable npc = bossInWorld(boss);
			if ((npc == null) || npc.isDead() || npc.isInCombat() || ((npc instanceof org.l2jmobius.gameserver.model.actor.instance.RaidBoss raid) && (raid.getRaidStatus() != org.l2jmobius.gameserver.model.actor.enums.npc.RaidBossStatus.ALIVE)))
			{
				return false;
			}
			for (Player player : World.getInstance().getPlayers())
			{
				if ((player != null) && player.isOnline() && (player.getClient() != null) && !player.isBuddyBot() && (player.calculateDistance2D(npc) < RAID_PLAYER_RANGE))
				{
					return false; // a player is there
				}
			}
			return true;
		}

		@Override
		public boolean upForLive(RaidDirector.BossInfo boss)
		{
			if (RaidDirector.GRAND_BOSSES.contains(boss.id()) || (GrandBossEntry.of(boss.id()) != null) || ColdWorld.fast())
			{
				return false;
			}
			final org.l2jmobius.gameserver.model.actor.Attackable npc = bossInWorld(boss);
			return (npc != null) && !npc.isDead() && npc.isSpawned() && !npc.isInCombat() && (!(npc instanceof org.l2jmobius.gameserver.model.actor.instance.RaidBoss raid) || (raid.getRaidStatus() == org.l2jmobius.gameserver.model.actor.enums.npc.RaidBossStatus.ALIVE));
		}

		@Override
		public boolean hotRaidsOn()
		{
			return _host.handoff().hotRaidsOn();
		}

		@Override
		public boolean hotRaidRoom()
		{
			return _host.handoff().hotRaidRoom();
		}

		@Override
		public boolean hotRaidCandidate(ColdBot bot)
		{
			return _host.handoff().hotRaidCandidate(bot);
		}

		@Override
		public String hotRaid(RaidDirector.BossInfo boss, long leaderId, List<ColdBot> members, String town)
		{
			if (RaidDirector.GRAND_BOSSES.contains(boss.id()))
			{
				return "grand bosses are not fought live";
			}
			final org.l2jmobius.gameserver.model.actor.Attackable npc = bossInWorld(boss);
			if ((npc == null) || npc.isDead() || !npc.isSpawned() || ((npc instanceof org.l2jmobius.gameserver.model.actor.instance.RaidBoss raid) && (raid.getRaidStatus() != org.l2jmobius.gameserver.model.actor.enums.npc.RaidBossStatus.ALIVE)))
			{
				return "the boss is not up in the world";
			}
			if (npc.isInCombat())
			{
				return "the boss is in a fight";
			}
			final ColdLife.Context life = _host.handoff().life();
			final ZoneCatalog.Town home = ((life == null) || (town == null)) ? null : life.catalog().town(town);
			return _host.handoff().beginHotRaid(boss.id(), boss.name(), npc, leaderId, members, home, LivingClock.now());
		}

		@Override
		public HotRaidParties.Outcome hotRaidResult(int bossId)
		{
			return _host.handoff().hotRaidResult(bossId);
		}

		@Override
		public java.util.Set<Long> hotRaidFought(int bossId)
		{
			return _host.handoff().hotRaidFought(bossId);
		}

		@Override
		public String hotRaidWhy(int bossId)
		{
			return _host.handoff().hotRaidWhy(bossId);
		}

		@Override
		public void hotRaidDone(int bossId)
		{
			_host.handoff().endHotRaid(bossId);
		}

		@Override
		public int minionDanger(RaidDirector.BossInfo boss)
		{
			final NpcTemplate template = NpcData.getInstance().getTemplate(boss.id());
			if (template == null)
			{
				return 0;
			}
			int danger = 0;
			for (org.l2jmobius.gameserver.model.actor.holders.npc.MinionHolder minion : template.getParameters().getMinionList("Privates"))
			{
				danger += Math.max(0, minion.getCount()) * HotRaidParties.minionDanger(NpcData.getInstance().getTemplate(minion.getId()));
			}
			return danger;
		}

		@Override
		public boolean raidShort(ColdBot bot)
		{
			return _host.handoff().raidShort(bot);
		}

		@Override
		public java.util.Map<Long, String> hotRaidMissing(int bossId)
		{
			return _host.handoff().hotRaidMissing(bossId);
		}

		@Override
		public String hotRaidReplace(RaidDirector.BossInfo boss, long oldId, ColdBot bot)
		{
			return _host.handoff().replaceHotRaidMember(boss.id(), boss.name(), oldId, bot, LivingClock.now());
		}

		@Override
		public void hotRaidUnreplaced(int bossId, long oldId, boolean keep, String fatal)
		{
			_host.handoff().hotRaidUnreplaced(bossId, oldId, keep, fatal);
		}

		@Override
		public boolean kill(RaidDirector.BossInfo boss)
		{
			final GrandBossEntry.Rule entry = GrandBossEntry.of(boss.id());
			if (ColdWorld.fast() && _host.raidConfig().sync())
			{
				return killOnLedger(boss, entry); // above 1x the cold layer owns the respawn: the real boss is not touched
			}
			if (entry != null)
			{
				// A grand boss's state is written on a game thread (where its script runs), never on the director's thread, and only while the switch is on.
				return _host.raidConfig().botGrandBosses() && onGameThread(() -> entry.inWorld() ? killInWorld(boss) : killLair(boss));
			}
			return killInWorld(boss);
		}

		/** Runs the work on a game thread (the pool the boss scripts' timers and the players' actions run on) and waits for its answer; false when it fails or does not run in time. */
		private static boolean onGameThread(java.util.concurrent.Callable<Boolean> work)
		{
			final java.util.concurrent.FutureTask<Boolean> task = new java.util.concurrent.FutureTask<>(work);
			ThreadPool.execute(task);
			try
			{
				return task.get(10, java.util.concurrent.TimeUnit.SECONDS);
			}
			catch (java.util.concurrent.TimeoutException e)
			{
				if (task.cancel(false))
				{
					return false; // it never ran, so nothing was written
				}
				try
				{
					return task.get(10, java.util.concurrent.TimeUnit.SECONDS); // it is running: its answer is the truth (not waited on forever)
				}
				catch (Exception running)
				{
					LOGGER.warning("LivingPopulation: a grand boss write failed: " + running);
					return false;
				}
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
				task.cancel(false);
				return false; // shortcut: an interrupted wait on a write that already started reports false, so the party turns back though the boss may be dead; upgrade by waiting it out
			}
			catch (Exception e)
			{
				LOGGER.warning("LivingPopulation: a grand boss write failed: " + e);
				return false;
			}
		}

		/**
		 * Above 1x: the boss is beaten on paper and dead in the sim-time ledger until the stock rules would bring it back (the raid boss manager's random wait from its spawn's
		 * delays, or the grand boss script's interval plus or minus its random hours), on the host's seeded random. No real death, no script event, no timer: nothing is
		 * written to the stock server twice (it gets the state back at 1x, {@link #bossCalendar}).
		 */
		private boolean killOnLedger(RaidDirector.BossInfo boss, GrandBossEntry.Rule entry)
		{
			final long delay;
			if (entry != null)
			{
				if (!_host.raidConfig().botGrandBosses() || (lairWhy(boss, entry) != null))
				{
					return false; // closed (a player, dead, switched off)
				}
				final int[] hours = grandHours(boss.id());
				final long wait = ColdBosses.grandDelay(hours[0], hours[1], _host.random());
				delay = entry.inWorld() ? wait : Math.max(60_000L, wait); // Baium's and Frintezza's scripts keep at least a minute
			}
			else
			{
				final org.l2jmobius.gameserver.model.actor.Attackable npc = bossInWorld(boss);
				if ((npc == null) || (npc.getSpawn() == null) || !open(boss))
				{
					return false;
				}
				delay = ColdBosses.raidDelay(npc.getSpawn().getRespawnMinDelay(), npc.getSpawn().getRespawnMaxDelay(), org.l2jmobius.gameserver.config.NpcConfig.RAID_MIN_RESPAWN_MULTIPLIER, org.l2jmobius.gameserver.config.NpcConfig.RAID_MAX_RESPAWN_MULTIPLIER, _host.random());
			}
			_bossUntil.put(boss.id(), LivingClock.now() + delay);
			LOGGER.info("LivingPopulation: " + boss.name() + " was beaten by a cold raid; it comes back in " + (delay / 3_600_000L) + " h (sim time).");
			return true;
		}

		private boolean killInWorld(RaidDirector.BossInfo boss)
		{
			final org.l2jmobius.gameserver.model.actor.Attackable npc = bossInWorld(boss);
			if ((npc == null) || !open(boss))
			{
				return false; // a player came, or it died: checked again right before the kill
			}
			// A command kill with no attacker: no drops fall in the world (the party's loot is in the town stock) and the boss manager starts its respawn.
			// Its hate and attacker lists are cleared first, so a phantom or bot that hit it earlier is not made its killer and given its drops.
			// NEEDS A LIVE TEST: that doDie(null) gives no rewards and starts the respawn timer has been read from the code but never run (see MODULE.md, "Needs a live test").
			npc.clearAggroList();
			npc.getAttackByList().clear();
			final boolean died = npc.doDie(null);
			if (!died)
			{
				LOGGER.warning("LivingPopulation: the command kill of raid boss " + boss.name() + " (" + boss.id() + ") did not kill it; the party gets nothing.");
			}
			else if (RaidDirector.GRAND_BOSSES.contains(boss.id()))
			{
				// A death with no killer reaches no script (Attackable.doDie notifies the kill only for a player), so the boss's own script is told here: it sets the boss DEAD,
				// saves its respawn time and starts the respawn (ai/bosses QueenAnt, Core, Orfen: their onKill does not use the killer). Other scripts that listen are not told.
				// NEEDS A LIVE TEST, like the raid boss command kill.
				final org.l2jmobius.gameserver.model.events.holders.actor.npc.attackable.OnAttackableKill event = new org.l2jmobius.gameserver.model.events.holders.actor.npc.attackable.OnAttackableKill(null, npc, false);
				for (org.l2jmobius.gameserver.model.events.listeners.AbstractEventListener listener : npc.getTemplate().getListeners(org.l2jmobius.gameserver.model.events.EventType.ON_ATTACKABLE_KILL))
				{
					if ((listener.getOwner() != null) && listener.getOwner().getClass().getName().startsWith("ai.bosses."))
					{
						listener.executeEvent(event, null);
					}
				}
			}
			return died;
		}

		@Override
		public ZoneCatalog.Point where(RaidDirector.BossInfo boss)
		{
			final GrandBossEntry.Rule entry = GrandBossEntry.of(boss.id());
			final org.l2jmobius.gameserver.model.actor.Attackable npc = ((entry != null) && !entry.inWorld()) ? null : bossInWorld(boss);
			return ((npc == null) || npc.isDead()) ? boss.at() : new ZoneCatalog.Point(npc.getX(), npc.getY(), npc.getZ());
		}

		/** @return whether it is game night: the stock game clock at 1x, the sim's game clock above it (Zaken's door) */
		private static boolean nightNow()
		{
			final org.l2jmobius.gameserver.taskmanagers.GameTimeTaskManager clock = org.l2jmobius.gameserver.taskmanagers.GameTimeTaskManager.getInstance();
			return ColdWorld.fast() ? SimGameClock.isNight(LivingClock.now(), clock.getReferenceTime()) : clock.isNight();
		}

		/** @return whether a real player (not a bot) is in or within {@link #RAID_PLAYER_RANGE} of the lair, or in its zones, or has the boss in its attack list */
		private boolean playerAtLair(RaidDirector.BossInfo boss, ZoneCatalog.Point at, org.l2jmobius.gameserver.model.actor.Attackable npc)
		{
			final org.l2jmobius.gameserver.managers.GrandBossManager manager = org.l2jmobius.gameserver.managers.GrandBossManager.getInstance();
			// The lair's boss zone, and for Baium, Antharas and Valakas (whose boss spot is not in a boss zone) the script's own zone.
			final org.l2jmobius.gameserver.model.zone.ZoneType zone = manager.getZone(at.x(), at.y(), at.z());
			final Integer extraId = GrandBossEntry.LAIR_ZONES.get(boss.id());
			final org.l2jmobius.gameserver.model.zone.ZoneType extra = (extraId == null) ? null : org.l2jmobius.gameserver.managers.ZoneManager.getInstance().getZoneById(extraId);
			for (Player candidate : World.getInstance().getPlayers())
			{
				// shortcut: the distance is flat (x and y only), so a player on another floor below or above a tower lair counts too; use 3D when that keeps bots out needlessly
				if ((candidate != null) && candidate.isOnline() && (candidate.getClient() != null) && !candidate.isBuddyBot() && ((Math.hypot(candidate.getX() - at.x(), candidate.getY() - at.y()) < RAID_PLAYER_RANGE) || ((zone != null) && zone.isCharacterInZone(candidate)) || ((extra != null) && extra.isCharacterInZone(candidate))))
				{
					return true;
				}
			}
			if (npc != null)
			{
				for (org.l2jmobius.gameserver.model.actor.Creature attacker : npc.getAttackByList())
				{
					if ((attacker instanceof Player player) && player.isOnline() && (player.getClient() != null) && !player.isBuddyBot())
					{
						return true; // a real player has hit it: it is engaged, whatever its combat flag says now
					}
				}
			}
			return false;
		}

		/**
		 * Why cold parties must stay away from a grand boss now (see {@link GrandBossEntry#why}), or null when it is open to them. Queen Ant, Core, Orfen and Zaken have only
		 * ALIVE (0) and DEAD (1), so for them status 0 does not mean nobody is fighting: the player check is the real guard there. A real player in the lair or within
		 * {@link #RAID_PLAYER_RANGE} of it, or a status that is not idle (players have started it), keeps the bots out, so a cold raid never runs behind a player group.
		 * With {@code BotGrandBosses} off every grand boss is closed.
		 */
		private String lairWhy(RaidDirector.BossInfo boss, GrandBossEntry.Rule entry)
		{
			final org.l2jmobius.gameserver.managers.GrandBossManager manager = org.l2jmobius.gameserver.managers.GrandBossManager.getInstance();
			String why;
			if (!_host.raidConfig().botGrandBosses())
			{
				why = GrandBossEntry.why(false, entry, manager.getStatus(boss.id()), false, false); // the switch is off
			}
			else if (manager.getStatSet(boss.id()) == null)
			{
				why = "has no grand boss row";
			}
			else if (ColdWorld.fast() && !bossReady(boss.id()))
			{
				why = "is dead until its sim-time respawn"; // beaten by a cold raid above 1x (or taken over dead from the stock timers)
			}
			else
			{
				final org.l2jmobius.gameserver.model.actor.Attackable npc = entry.inWorld() ? bossInWorld(boss) : null;
				if (entry.inWorld() && ((npc == null) || npc.isDead() || npc.isInCombat()))
				{
					why = "is not standing idle in the world";
				}
				else
				{
					// shortcut: night is checked when the party is picked and when it arrives, not against the modeled fight's length; a fight that runs past dawn still wins, compare the kill time with the game time to dawn when that matters
					why = GrandBossEntry.why(true, entry, manager.getStatus(boss.id()), nightNow(), playerAtLair(boss, where(boss), npc));
				}
			}
			final String text = (why == null) ? "is open to cold raids" : ("is left alone by cold raids: " + why);
			if (!text.equals(_lairNotes.put(boss.id(), text)))
			{
				LOGGER.info("LivingPopulation: grand boss " + boss.name() + " " + text);
			}
			return why;
		}

		/**
		 * A boss that is not in the world while it waits (Baium's statue, Frintezza before the entry scene) beaten on paper: what its script does when it dies, with nobody in the
		 * lair. Status DEAD, the respawn time saved in the boss manager (a restart picks it up in the script's own load) and the script's unlock timer started: Baium CLEAR_STATUS (it
		 * puts the statue back), Frintezza frintezza_unlock. Baium's statue is removed as its wake does. NEEDS A LIVE TEST.
		 * Runs on a game thread. The status goes from idle to DEAD in one step under the boss manager's lock (the one every script's status write takes), and the no-player check is
		 * asked again inside that step, so a player who woke the boss meanwhile, or is in the lair, stops the write.
		 */
		private boolean killLair(RaidDirector.BossInfo boss)
		{
			if (lairWhy(boss, GrandBossEntry.of(boss.id())) != null)
			{
				return false;
			}
			final boolean baium = boss.id() == 29020;
			final org.l2jmobius.gameserver.model.script.Quest script = org.l2jmobius.gameserver.managers.ScriptManager.getInstance().getScript(baium ? "Baium" : "Frintezza");
			if (script == null)
			{
				LOGGER.warning("LivingPopulation: no boss script for " + boss.name() + "; the party gets nothing.");
				return false;
			}
			final int hours = baium ? org.l2jmobius.gameserver.config.GrandBossConfig.BAIUM_SPAWN_INTERVAL : org.l2jmobius.gameserver.config.GrandBossConfig.FRINTEZZA_SPAWN_INTERVAL;
			final int random = baium ? org.l2jmobius.gameserver.config.GrandBossConfig.BAIUM_SPAWN_RANDOM : org.l2jmobius.gameserver.config.GrandBossConfig.FRINTEZZA_SPAWN_RANDOM;
			final long delay = Math.max(60_000L, (hours * 3_600_000L) + ((random > 0) ? org.l2jmobius.commons.util.Rnd.get(-random * 3_600_000L, random * 3_600_000L) : 0L));
			final org.l2jmobius.gameserver.managers.GrandBossManager manager = org.l2jmobius.gameserver.managers.GrandBossManager.getInstance();
			final ZoneCatalog.Point at = where(boss);
			// DEAD in both scripts is 3. The player check is asked again under the manager's lock, right before the write.
			if (!manager.setStatusIf(boss.id(), GrandBossEntry.IDLE, 3, () -> GrandBossEntry.why(_host.raidConfig().botGrandBosses(), GrandBossEntry.of(boss.id()), GrandBossEntry.IDLE, false, playerAtLair(boss, at, null)) == null))
			{
				return false;
			}
			final org.l2jmobius.gameserver.model.StatSet info = manager.getStatSet(boss.id());
			final long respawnTime = System.currentTimeMillis() + delay;
			info.set("respawn_time", respawnTime);
			manager.setStatSet(boss.id(), info);
			saveRespawnTime(boss, respawnTime);
			if (baium)
			{
				for (org.l2jmobius.gameserver.model.WorldObject object : World.getInstance().getVisibleObjects())
				{
					if ((object instanceof org.l2jmobius.gameserver.model.actor.Npc statue) && (statue.getId() == 29025))
					{
						statue.deleteMe();
					}
				}
			}
			script.startQuestTimer(baium ? "CLEAR_STATUS" : "frintezza_unlock", delay, null, null);
			LOGGER.info("LivingPopulation: " + boss.name() + " was beaten by a cold raid; it comes back in " + (delay / 3_600_000L) + " h.");
			return true;
		}

		/**
		 * Writes a paper kill's respawn time to the grand boss table (FPC-695). The boss manager saves the respawn time only for a boss standing in the
		 * world, and Baium (a statue) and Frintezza (before the entry scene) are not: without this the table kept the old time, and at the next start each
		 * script found its wait long over and brought the boss back.
		 */
		private void saveRespawnTime(RaidDirector.BossInfo boss, long respawnTime)
		{
			try (java.sql.Connection con = org.l2jmobius.commons.database.DatabaseFactory.getConnection();
				java.sql.PreparedStatement ps = con.prepareStatement("UPDATE grandboss_data SET respawn_time = ? WHERE boss_id = ?"))
			{
				ps.setLong(1, respawnTime);
				ps.setInt(2, boss.id());
				ps.executeUpdate();
			}
			catch (java.sql.SQLException e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not save " + boss.name() + "'s respawn time; it may come back at the next start.", e);
			}
		}

		/** @return the boss as it stands in the world: a raid boss from the raid boss manager, a grand boss from the grand boss manager */
		private org.l2jmobius.gameserver.model.actor.Attackable bossInWorld(RaidDirector.BossInfo boss)
		{
			return RaidDirector.GRAND_BOSSES.contains(boss.id()) ? org.l2jmobius.gameserver.managers.GrandBossManager.getInstance().getBoss(boss.id()) : org.l2jmobius.gameserver.managers.RaidBossSpawnManager.getInstance().getBosses().get(boss.id());
		}

		@Override
		public boolean summonable(RaidDirector.BossInfo boss)
		{
			return LivingPopulationRaidRuntime.this.summonable(boss);
		}

		@Override
		public boolean summon(RaidDirector.BossInfo boss)
		{
			return LivingPopulationRaidRuntime.this.summon(boss);
		}

		@Override
		public boolean summoned(RaidDirector.BossInfo boss)
		{
			final Npc npc = _summons.get(boss.id());
			return (npc != null) && !npc.isDead() && npc.isSpawned();
		}

		@Override
		public void unsummon(RaidDirector.BossInfo boss, boolean killed)
		{
			LivingPopulationRaidRuntime.this.unsummon(boss.id(), killed);
		}

		@Override
		public boolean riftOpen(RaidDirector.BossInfo area)
		{
			try
			{
				final byte type = (byte) DimensionalRifts.typeOf(area.id());
				final org.l2jmobius.gameserver.managers.DimensionalRiftManager rift = org.l2jmobius.gameserver.managers.DimensionalRiftManager.getInstance();
				return rift.isAllowedEnter(type) && !rift.hasPlayerInside(type); // a free room (the server's own limit) and no real player in the area
			}
			catch (RuntimeException e)
			{
				return false; // the rift's rooms did not load: no cold runs
			}
		}

		@Override
		public RaidDirector.BossInfo riftRun(RaidDirector.BossInfo area, List<Integer> rooms)
		{
			try
			{
				return riftRunOf(area, rooms);
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not build a Dimensional Rift run: " + e.getMessage(), e);
				return null;
			}
		}

		@Override
		public long value(int itemId)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			return (item == null) ? 0L : Math.max(0L, item.getReferencePrice());
		}

		@Override
		public boolean wanted(int itemId)
		{
			return _host.wanted().isWanted(itemId);
		}

		@Override
		public void stock(ColdBot bot, String town, int itemId, long count, List<DecisionLog.Event> events)
		{
			final ColdLife.Storage storage = _host.storage();
			if ((storage == null) || !_host.townStockShops())
			{
				_host.townStock().add(town, bot.getId(), itemId, count);
				EconomyLedger.get().move(EconomyLedger.Move.RAID_LOOT, town, itemId, count, 0L);
				return;
			}
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			final String name = (item == null) ? ("item " + itemId) : item.getName();
			if (!_host.raidLootToTrader() || !_host.specialRaidLoot(item))
			{
				// FPC-605: rare raid loot goes into the bag like any find: worn later (future gear), read (enchant scrolls), or listed at the market price on its town visit.
				bot.getItems().takeIn(itemId, count); // sold, stored or kept on its town visit like any loot
				events.add(new DecisionLog.Event(null, "Took " + ((count > 1) ? (DecisionLog.num(count) + " ") : "") + name + " from the raid into its bag"));
				return;
			}
			// Special loot: the town trader buys it at once, over any cap, at the raid loot price; paid once, saved with the bot's row.
			final long unit = (Math.max(0L, item.getReferencePrice()) * _host.raidLootPercent()) / 100L;
			final long adena = Math.min(ColdEconomy.MAX_ADENA, unit * count);
			if (_host.stockSaving())
			{
				_host.townStock().stageSale(bot.getId(), town, itemId, count);
			}
			else
			{
				_host.townStock().add(town, TownStock.TRADER, itemId, count);
			}
			bot.soldToTrader(town, itemId);
			bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + adena));
			EconomyLedger.get().money(EconomyLedger.Flow.TRADER_SALES, bot, town, adena);
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_TRADER, town, itemId, count, adena);
			events.add(new DecisionLog.Event(null, "Sold its raid share of " + ((count > 1) ? (DecisionLog.num(count) + " ") : "") + name + " to the trader in " + town + " for " + DecisionLog.num(adena) + " adena"));
		}

		@Override
		public void raidSouls(ColdBot bot, RaidDirector.BossInfo boss, boolean inKillerParty, boolean chosen, List<DecisionLog.Event> events)
		{
			if (inKillerParty)
			{
				ColdLife.levelCrystal(bot, 1.0, stage -> LivingPopulationManager.soulChance(boss.id(), stage, chosen ? 1.0 : 0.0, chosen ? 1.0 : 0.0), _host.random(), events); // (a raid's last hit is drawn as its random member)
			}
		}

		@Override
		public void raidPoints(ColdBot bot, RaidDirector.BossInfo boss)
		{
			if (bot.getCharId() > 0) // a bot with no character yet has no raid record (nor a clan)
			{
				final int charId = (int) bot.getCharId();
				final int points = (boss.level() / 2) + Rnd.get(-5, 5); // RaidBoss.java:83
				// The points row is written to the database: off the resolver and the bot's lock.
				ThreadPool.execute(() -> org.l2jmobius.gameserver.managers.RaidBossPointsManager.getInstance().addPoints(charId, boss.id(), points));
			}
		}

		@Override
		public void supplies(ColdBot bot, double fightSeconds, boolean tank, List<DecisionLog.Event> events)
		{
			bot.addShadowMs(Math.round(Math.max(0.0, fightSeconds) * 1000.0)); // its shadow weapon is worn for the fight (FPC-562)
			// Shots as in hunting (none before the newbie reward), recorded as demand of the shop the bot buys them in; potions at the bot's hunting rate.
			long fired = 0L;
			if (bot.isRewardClaimed())
			{
				// On 4.0 the shots its window fired a second (the rate the plan used), else 2.0's raid rate.
				final RaidPlanner.Phase fourRate = (_host.coldModel() == 4) ? _raidShotRate.get(bot.getId()) : null;
				final long wanted = Math.round((fourRate != null) ? fourRate.upTo(fightSeconds) : _model.raidShots(bot.getClassId(), bot.getLevel(), fightSeconds));
				fired = Math.min(wanted, Math.max(0L, bot.getSoulshots()));
				if (wanted > 0L)
				{
					bot.setSoulshots(Math.max(0L, bot.getSoulshots() - fired));
					final int shot = _host.shotOf(bot, _model.tierStep());
					final ShotCrafting.Recipe recipe = ShotCrafting.byShot(shot);
					if (recipe != null)
					{
						_host.shotDemand().record(recipe.saleTown(), shot, fired, wanted, LivingClock.now());
					}
				}
			}
			long drunk = 0L;
			if (_host.coldModel() == 4)
			{
				// 4.0: only the planned tank drank, one potion a reuse kind by kind (RaidPlanner.drunk), as the plan counted them.
				if (tank)
				{
					final long[] counts = potionCounts(bot);
					final long[] each = RaidPlanner.drunk(counts, potionKinds()[2], fightSeconds);
					for (int i = 0; i < each.length; i++)
					{
						if (each[i] > 0L)
						{
							bot.setPotionCount(LivingSupplies.POTION_IDS[i], counts[i] - each[i]);
							drunk += each[i];
						}
					}
				}
			}
			else
			{
				final double expected = (ZoneCombat.seatOf(bot.getClassId()) == 0) ? ((fightSeconds / 3600.0) * _host.travelConfig().potionsPerHour() * LivingSupplies.potionUseFactor(bot.getClassId())) : 0.0; // only the tank drinks in a raid; the healer keeps the others up
				drunk = (long) Math.floor(expected);
				if (_host.random().nextDouble() < (expected - drunk))
				{
					drunk++;
				}
				drunk = Math.min(drunk, Math.max(0L, bot.getPotions()));
				if (drunk > 0L)
				{
					bot.setPotions(bot.getPotions() - drunk);
				}
			}
			// Its servitor's crystals over the fight, as the solo hunter pays them (ColdLoop: crystalsPerMs x the fight's time); the plan had it out only
			// when its crystals covered the longest fight (fourPet).
			long crystals = 0L;
			final double[] upkeep = (_host.coldModel() == 4) ? _raidPetUpkeep.get(bot.getId()) : null;
			if (upkeep != null)
			{
				final int item = (int) upkeep[0];
				crystals = Math.min((long) Math.ceil(upkeep[1] * fightSeconds * 1000.0), bot.getItems().carried().getOrDefault(item, 0L));
				if (crystals > 0L)
				{
					bot.getItems().remove(item, crystals);
				}
			}
			if ((fired > 0L) || (drunk > 0L) || (crystals > 0L))
			{
				events.add(new DecisionLog.Event(null, "Used " + DecisionLog.num(fired) + " shots, " + DecisionLog.num(drunk) + " potions" + ((crystals > 0L) ? (" and " + DecisionLog.num(crystals) + " crystals for its servitor") : "") + " in the fight"));
			}
		}

		@Override
		public void save(ColdBot bot)
		{
			_host.dao().update(bot);
		}

		@Override
		public boolean refund(ColdBot bot, int itemId, long count)
		{
			if (count <= 0L)
			{
				return true;
			}
			final boolean adena = itemId == Inventory.ADENA_ID;
			if (_host.handoff().isHot(bot.getId()) || bot.isHotLock())
			{
				// Hot: its live bag (the row is the character's to write back, so a write to it here would be lost or paid twice).
				final int amount = (int) Math.min(Integer.MAX_VALUE, count);
				if (adena)
				{
					return _host.handoff().payHot(bot.getId(), amount);
				}
				final Player live = World.getInstance().getPlayer((int) bot.getCharId());
				if (live == null)
				{
					return false;
				}
				ThreadPool.execute(() -> live.addItem(ItemProcessType.REFUND, itemId, amount, null, false));
				return true;
			}
			synchronized (bot)
			{
				if (adena)
				{
					bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + count));
				}
				else
				{
					bot.getItems().takeIn(itemId, count);
				}
			}
			_host.dao().update(bot);
			return true;
		}

		@Override
		public void experience(ColdBot bot, long exp, long sp, List<DecisionLog.Event> events)
		{
			final ExperienceData experience = ExperienceData.getInstance();
			final IntToLongFunction toNext = level -> Math.max(1L, experience.getExpForLevel(level + 1) - experience.getExpForLevel(level));
			final int before = bot.getLevel();
			final ColdProgression.Progress progress = ColdProgression.resolve(before, bot.getExpIntoLevel(), 60_000L, Math.min(_host.config().maxLevel(), experience.getMaxLevel()), toNext, level -> exp);
			bot.setLevel(progress.level());
			bot.setExpIntoLevel(progress.expIntoLevel());
			bot.setSp(Math.min(ColdEconomy.MAX_ADENA, bot.getSp() + sp));
			if (progress.level() > before)
			{
				events.add(new DecisionLog.Event(null, "Reached level " + progress.level() + " from the raid"));
			}
		}
	}

	final class SiegeBodies implements LivingSieges.Bodies
	{
		private final ZoneCombat _model;
		private final Map<Long, List<org.l2jmobius.gameserver.model.skill.Skill>> _gives = new HashMap<>(); // each giver's buffs, for this pass

		SiegeBodies(ZoneCombat model)
		{
			_model = model;
		}

		@Override
		public RaidPlanner.Recovery recovery(ColdBot bot)
		{
			if (_host.coldModel() != 4)
			{
				return null; // shortcut: on 2.0 there are no bodies to read the regen from (as RaidHost.prepMs): the team starts each fight whole
			}
			synchronized (ColdBody.class)
			{
				final ColdMatchup table = coldTable(bot);
				if (table == null)
				{
					return null;
				}
				final Player body = table.body();
				// As ColdLoop's rests: the server's regen a tick (Formulas.calcHpRegen / calcMpRegen, standing) a second, x the sit factor.
				final double hp = (org.l2jmobius.gameserver.model.stats.Formulas.calcHpRegen(body) / ColdLoop.REGEN_TICK_S) * ColdLoop.SIT_OVER_STAND;
				final double mp = (org.l2jmobius.gameserver.model.stats.Formulas.calcMpRegen(body) / ColdLoop.REGEN_TICK_S) * ColdLoop.SIT_OVER_STAND;
				return new RaidPlanner.Recovery(hp, mp, body.getMaxHp(), body.getMaxMp());
			}
		}

		@Override
		public double mDef(ColdBot bot, ColdLife.Context life)
		{
			// The member's M.Def as RaidHost.member has its P.Def: its gear's (ColdLife.statsOf) x the baseline buffs.
			return ColdLife.statsOf(bot, life.gear(), _model).mDef() * _model.raidMagicDefence(bot.getClassId(), bot.getLevel());
		}

		/**
		 * On cold sim 4.0 its body's run speed (CreatureStat.getRunSpeed: armor, passives, Stat.RUN_SPEED) with the buffs its party gives it on (a body cache of
		 * the sieges' own, _siegeRunBodies, so the raid measurer's bodies are never pushed out or reset). On 2.0 the class's base run speed (PlayerTemplate RUN).
		 * shortcut: on 2.0 the walk is at the class's base run speed, without buffs or armor (no bodies to read); upgrade by running the cold model 4.0.
		 */
		@Override
		public double runSpeed(ColdBot bot, List<ColdBot> party)
		{
			if (_host.coldModel() == 4)
			{
				synchronized (ColdBody.class)
				{
					final ColdMatchup table = coldTable(bot, coldReagents(bot), _host.partyBuffsOn(bot, party, _gives), _siegeRunBodies);
					if (table != null)
					{
						return table.body().getRunSpeed();
					}
				}
			}
			final PlayerTemplate template = PlayerTemplateData.getInstance().getTemplate(bot.getClassId());
			return (template == null) ? 0.0 : template.getBaseMoveSpeed(org.l2jmobius.gameserver.model.stats.MoveType.RUN);
		}

		/**
		 * On cold sim 4.0 from its body: a mage class (Player.isMageClass) deals magic, against the guards' M.Def; on 2.0 by its class role: a mystic class
		 * (LivingSupplies.isMystic) deals magic. Others deal physical damage.
		 */
		@Override
		public double magicShare(ColdBot bot)
		{
			if (_host.coldModel() == 4)
			{
				synchronized (ColdBody.class)
				{
					final ColdMatchup table = coldTable(bot);
					if (table != null)
					{
						return table.body().isMageClass() ? 1.0 : 0.0;
					}
				}
			}
			return LivingSupplies.isMystic(bot.getClassId()) ? 1.0 : 0.0;
		}
	}
	void clearResources()
	{
	synchronized (ColdBody.class)
	{
		// Queued measurements were dropped with the thread: forget their keys so a restart measures them again.
		_raidMeasures.values().forEach(holder -> holder.pending.clear());
		_raidMeasures.clear();
		_retiredMeasures.clear();
		_raidNotes.clear();
		_raidFormula.clear();
		_raidHealMana.clear();
		final List<Player> buffed = new ArrayList<>(_raidBuffedBodies.values());
		_raidBuffedBodies.clear();
		buffed.addAll(_siegeRunBodies.values());
		_siegeRunBodies.clear();
		buffed.addAll(_coldBodies.values()); // the hunting bodies too: a restarted module builds them again (FPC-458)
		_coldBodies.clear();
		_coldRows.clear();
		buffed.forEach(this::disposeColdBody);
		_raidFails.clear();
		_raidPendingCount = 0;
		_raidGainsQueued = 0;
		_raidGainWaiting.clear();
	}
	}

	static final int DEATH_PENALTY_SKILL = 5076;
	static final int DEATH_PENALTY_MAX = 15;
	private static final long ALTAR_DESPAWN_MS = 1_200_000L;
	private static final int[] HALL_ZONES = { 200221, 200222, 200224, 200223 };
	private static final Map<Integer, Double> GRAND_BOSS_RESPAWN_SECONDS = Map.of(29003, 10.0, 29005, 295.0);
	private static final Map<Integer, List<int[]>> GRAND_BOSS_SCRIPT_MINIONS = Map.of(29006, List.of(new int[] {29007, 10, 60}, new int[] {29008, 5, 60}, new int[] {29011, 4, 60}), 29014, List.of(new int[] {29016, 4, 360}),
		// Zaken's waves up to the fifth (Zaken.java TIMER_MINION_WAVES cycles 1 to 5: captains 29026, doll bladers 29023, vale masters 29024, zombies 29027); the later waves and the respawns are not played.
		29022, List.of(new int[] {29026, 7, 0}, new int[] {29023, 8, 0}, new int[] {29024, 7, 0}, new int[] {29027, 15, 0}),
		// Antharas's behemoths: 2 every 5 minutes (Antharas.java EVENT_SPAWN_MINION), 10 for a fight of 25 minutes; the multiplier of a big attack and the bombers are not played.
		29019, List.of(new int[] {29069, 10, 0}),
		// Baium's 5 archangels (Baium.java ARCHANGEL_SPAWN_LOCATIONS).
		29020, List.of(new int[] {29021, 5, 0}),
		// Keyed by the npc it is fought as: Frintezza's 4 demons (29050 x2, 29051 x2), 4 portraits (29048 x2, 29049 x2) and the weak Scarlet (29046) of the first stage.
		29047, List.of(new int[] {29050, 2, 0}, new int[] {29051, 2, 0}, new int[] {29048, 2, 0}, new int[] {29049, 2, 0}, new int[] {29046, 1, 0}));
	private static final double RAID_PLAYER_RANGE = 3000.0;
	void prepareRaid(RaidHost host, ColdBot bot, RaidDirector.BossInfo boss, boolean everyone) { host.fourRaid(bot, boss, everyone); }
}
