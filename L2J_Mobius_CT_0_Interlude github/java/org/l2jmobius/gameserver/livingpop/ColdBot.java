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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.modules.Json;

/**
 * The durable state of one cold bot: a plain, dependency-free data row that is the single source of truth for that bot
 * across the cold/hot boundary and across server restarts. The database persists exactly these fields; the resolver
 * mutates the progression fields; the monitoring snapshot reads them.
 *
 * <p>It carries no game types on purpose, so it can be built and asserted in the standalone test lane. In Phase 3 the
 * hot/cold handoff materializes a bot as a real persistent character: {@link #getCharId()} binds the row to that
 * character (0 until one exists), and {@link #isHotLock()} guards a bot that is currently hot from also being advanced by
 * the resolver.
 *
 * <p>The fields the handoff touches from the game thread while the resolver runs on its own thread ({@code level},
 * {@code expIntoLevel}, position, {@code phase}, {@code charId}, {@code hotLock} and the resolve stamps) are
 * {@code volatile}. The hot lock is the ordering guard: the resolver skips a locked bot, and only the resolver thread
 * clears it (the handoff queues that step back to it), so a cooled bot's captured state is written and visible before the
 * resolver picks it up again.
 */
public class ColdBot
{
	private long _id;
	private String _name;
	private String _race;
	private int _classId;
	private volatile int _level;
	private volatile long _expIntoLevel;
	private long _sp;
	private long _adena;
	private volatile String _region;
	private volatile int _x;
	private volatile int _y;
	private volatile int _z;
	private volatile String _activity;
	private volatile String _phase;
	private long _createdAt;
	private volatile long _updatedAt;
	private volatile long _lastResolvedAt;
	private volatile long _nextResolveAt;
	private volatile boolean _hotLock;
	private volatile long _trainedMs; // danger towed onto this cold bot by another bot's flight, rolled at its next step; not saved
	private volatile boolean _holdTrip; // a flagged hot bot: this step plans everything but a trip to town; not saved
	private volatile boolean _olympiadTrip; // a hot noble picked for the Olympiad: its next plan out of a fight is a town visit (to the manager); not saved
	private volatile boolean _unstuckTrip; // the stuck watchdog sends it to town: with no scroll it still goes (the server's own /unstuck return); not saved
	private volatile boolean _emergencyTrip; // a trained hot bot wants town now (it ran out of fight); the next plan takes it; not saved
	private long _questExp; // quest reward waiting for the live character of a hot bot (holdQuestReward); not saved
	private long _questSp;
	private volatile long _charId;
	private volatile long _flightEnd; // when the wyvern flight it paid for ends, 0 for none (not saved)
	private volatile long _clanId; // its real clan, 0 for none (not saved: LivingClans reads it from the server's clan membership at start)
	private volatile BotTraits _traits; // its personality, saved in stats_json; rolled from its id the first time it is asked for
	private final PartyHistory _partners = new PartyHistory(); // who it partied with, saved in stats_json
	private final ClanLife _clanLife = new ClanLife(); // its time in clans (joined, left, mood), saved in stats_json
	private volatile long _raceTripAt; // when its last Monster Race trip began (sim time), saved in stats_json with whether the trip did anything
	private volatile boolean _raceTripDone;
	private volatile boolean _raceBack; // it has just ridden back from the track (not saved): its town visit skips the gambling rolls once
	private volatile String _raceTicket; // its Monster Race ticket ("race:lane:priceIndex:boughtAt:itemObjectId") until paid, saved in stats_json
	private volatile String _lottoTicket; // its lottery ticket ("draw:enchant:type2:boughtAt:itemObjectId") until the draw is over, saved in stats_json
	private final ShoutLog _shouts = new ShoutLog(); // what it last shouted about and its shout cooldowns, saved in stats_json
	private final Revenge _revenge = new Revenge(); // who killed it and whom it waits for, saved in stats_json (here, not in a map, so the handoff and a restart carry it)
	private final Relationships _relationships = new Relationships(); // what it remembers about real players, saved in its own column (relationships)
	private volatile long _soulshots;
	private volatile int _arrowItem; // the arrows it carries for its bow (0 = none)
	private volatile long _arrows;
	private final long[] _potionKinds = new long[LivingSupplies.POTION_IDS.length]; // Lesser, Healing and Greater Healing Potions held
	private volatile int _gearTier;
	private volatile String _goal;
	private volatile boolean _rewardClaimed;
	private volatile String _zone;
	private volatile String _town;
	private volatile long _escapes;
	private volatile TravelLeg _leg;
	private volatile long _loot; // the old loot value (before items were kept by id): paid out on its next town visit
	private volatile BotItems _items = new BotItems(); // what it carries and what its warehouse keeps, by item id
	private volatile long _itemsWorth; // what its unprotected items fetch at the vendor (worked out when they change); not saved
	private final Set<String> _soldToTrader = new LinkedHashSet<>(); // town and item of trader stock it added since its row was saved; not saved
	private volatile int _deaths;
	private volatile int _hotRuns;
	private volatile int _karma; // its karma (a red name when above 0), saved in the counters; a hot bot's live character holds the real value and capture reads it back
	private volatile int _pkKills; // its PK count, saved in the counters
	private volatile int _pkRelief; // PKs a quest took off a hot bot, waiting for the live character (holdPkRelief); not saved
	private volatile ColdRisk.State _risk = ColdRisk.State.EMPTY;
	private volatile ClassPath.Quest _quest;
	private volatile QuestBook.State _quests = new QuestBook.State();
	private volatile String _skills;
	private volatile String _hennas = ""; // the dye ids of its hennas, as BotHennas.encode text (column hennas)
	private volatile String _gear;
	private int _subClass; // the subclass it took (0: none)
	private boolean _onSub; // whether the subclass is its active class
	private boolean _noble;
	private String _otherClass; // the class not active now, ClassRecord text (null without a subclass)
	private volatile String _enchants = ""; // the enchant of the gear it owns, "itemId:level;..." (Enchanting)
	private final BotSpares _spares = new BotSpares(); // the enchant and augmentation of the pieces it owns but does not wear (FPC-484), kept with the counters
	private volatile long _classSince; // when it last took or switched class (LivingClock, 0 = not known), for the time share between its classes
	private final DecisionLog _decisions = new DecisionLog(this); // its own: decisions reach the analysis export with the bot
	// Lifetime hunting counters for the monitor, persisted next to the decision log in stats_json (no schema change).
	private volatile double _partyDeathFactor; // zone model: the death factor while hunting in the virtual party (0 = hunting alone); not saved
	private volatile double _partyDeaths = -1.0; // zone model: deaths an hour in the virtual party from the HP model (-1 = none); not saved
	private volatile double _killRate; // zone model: kills a minute last given (0 = none yet); not saved
	private volatile String _walkedFrom; // the town its current trip to a zone left on foot (null = by gatekeeper, or not known since a restart); not saved
	private volatile double _manorShare = 1.0; // the share of its hunting time it keeps while it sows and harvests (1 = none); its kill rate is this much lower than without; not saved
	private volatile double _incomeRate; // adena an hour its hunting last earned, kills and loot together (0 = none yet); saved, so hot spells and restarts keep the last cold figure
	private volatile double _potionCap = -1.0; // potions an hour it can afford to drink (-1 = not worked out yet, use the flat habit); not saved
	private volatile double _potionRate = -1.0; // potions an hour it last needed in its zone (-1 = none yet); not saved
	private volatile double _potionUse = -1.0; // potions an hour it chose to drink after weighing them against resting (-1 = not worked out yet); not saved
	private volatile long _potionPrice; // adena one unit of potion costs it now (0 = unknown); not saved
	private volatile int _gearCheckedVersion = Integer.MIN_VALUE; // the gear allow-list version its worn gear was last checked against (none yet); not saved
	private volatile String _rateZone; // the zone the averaged supply rates came from; not saved
	private volatile double _shotsPerKill; // zone model: shots a kill takes it with its real skills and shot kind (0 = none yet); not saved
	private volatile double _kills;
	private volatile long _adenaEarned;
	private volatile long _shoppedAt; // when it last finished its errands in town (0 = never), kept with the counters
	private volatile long _shadowMs; // hunting time its shadow weapon was used since its last wear check (FPC-562), kept with the counters
	private volatile int _augWeapon; // the weapon (item id) it augmented (0 = none), kept with the counters: the augmentation belongs to that weapon and goes when it takes another
	private volatile int _augId; // the augmentation id the server rolled for it (stat12 + (stat34 << 16)), kept with the counters
	private int _otherAugWeapon; // the class not active now (main or subclass): its augmented weapon and augmentation, kept with the counters
	private int _otherAugId;
	private String _otherHennas = ""; // the class not active now: its hennas (each class wears its own, as on retail), kept with the counters
	private volatile int _shotItem; // the shot item its soulshot stock is of (0 = not noted yet), kept with the counters
	private volatile long _newbieBuffUntil; // when the Newbie Helper's buffs end (0 = none), kept with the counters
	private volatile int _newbieBuffLevel; // the level it had when it was buffed (the buff set depends on it), kept with the counters
	private volatile long _hallBuffUntil; // when the buffs it took in its clan's hall end (0 = none), kept with the counters
	private volatile int _hallBuffLevel; // the hall's support function level it took them at (the page of skills depends on it)
	private volatile int _gearStreak; // orders done in the current streak
	private volatile int _gearCap; // orders allowed in the current streak (rolled when it starts, 0 until then)
	private volatile long _party; // the real party of living bots it hunts in, 0 for none
	private volatile long _partyLeaveAt; // when it leaves that party by its rolled time
	private volatile int _partyDeathsAtJoin; // its deaths when it joined
	private volatile String _giveJson; // the monitor's Give item data for this bot, built at each snapshot, not saved
	private volatile String _craftTrade; // what it crafts (shots, gear, both), null when it does not; set by the manager for the monitor, not saved
	private volatile String _saving; // what it saves up for (a piece of gear, its next grade), null for nothing; worked out again on each look, not saved
	private volatile long _savingGap; // the adena it still lacks for it
	private volatile String _moveTarget; // the zone its plan decided to move to, kept for the trip through town; not saved
	// shortcut: planned move is not saved, a restart re-picks the zone in town; save it if restarts mid-trip turn out to matter
	private volatile String _farming; // the zone it farms adena in for its goal instead of leveling, null while it levels; not saved
	private volatile long _gradeReserve; // adena it holds back from gear for its next grade's piece, a few levels before it; not saved
	private volatile long _areaWalkAt = Long.MIN_VALUE / 2; // when it last walked on to another area of its ground (not saved; shortcut: a restart clears the cooldown)
	private volatile Map<String, Integer> _wishedDuals = Map.of(); // the town blacksmith's dual each kind of its wishes names (ColdLife.noteDualWish): stays wished while its crystals are out of stock, up to its gear horizon; saved with the counters
	private volatile Map<Integer, DualWait> _dualWaits = Map.of(); // how long each wished dual has waited out of stock (ColdLife.smithPlans), gone once it is back in stock or no wish; saved with the counters
	private volatile boolean _wantsParty; // it last wanted a group (not saved)
	private volatile double _soloKillRate = -1.0; // its own kills a minute alone (not saved)
	private volatile int _coldModel = 2; // the cold model its last hunting span was settled with (2.0 or 4.0); not saved
	private volatile double _simHp = -1; // cold sim 4.0: the HP it carries between spans and across hot and cold (-1 = full); saved in carried_state
	private volatile double _simMp = -1; // cold sim 4.0: MP likewise
	private final Map<Integer, Long> _coldKillTypes = new java.util.TreeMap<>(); // cold sim 4.0 kills by monster type since the server started (measuring run); not saved
	private final long[] _coldTally = new long[5]; // cold sim 4.0 since the server started: kills, fight, rest, walk and search ms (for the measuring run and status); not saved
	private volatile int _packSize = 1; // cold sim 4.0: its pack verdict at its spot (the monsters its pull gathers, 1 = single target); not saved, judged each span
	private volatile CarriedState _carriedState = CarriedState.NONE; // cold sim 4.0: charges, self buffs and servitor across hot and cold; saved
	private volatile long _coldDebtMs; // cold sim 4.0: how far its last fight ran past its span (paid from the next span), negative for time a party span left it (credit); not saved
	private volatile Map<Integer, Double> _crystalNeeds = Map.of(); // crystals an hour it restocks for, by item id (its servitor's upkeep and summons, 3.0); not saved
	private volatile double _partyPotionShare; // in a party with no healer: its share of the potions it drinks alone (not saved)
	private volatile long _fragmentRestUntil; // it gave up Q634: it is not drawn to it again before this time (sim time), kept with the counters
	private volatile long _shopFor; // the player a crafter opens a craft shop for on request (FPC-660; 0 = none), kept with the counters
	private volatile String _shopTown; // the town that shop is in
	private volatile long _shopUntil; // on its way: when it gives up getting there; open: when the shop closes
	private volatile boolean _shopOpen; // whether it sits in that shop now
	private volatile long _gearRestUntil; // a Merchant: she takes no gear order before this time (the rest after a craft keeps her hunting)
	private volatile Set<Integer> _gearRecipes = Set.of(); // a Merchant: the recipe items of the gear she has learned to craft
	private volatile List<Integer> _gifts = List.of(); // item ids of gear real players gave it (LivingGifts): never sold, kept in its bag when not worn, oldest first
	private volatile int _signsCabal; // the side it joined (SevenSignsRules.CABAL_*); 0 with a seal means Dusk (rows from before bots could take Dawn)
	private volatile int _signsRound; // the Strife contest round it joined or last changed sides in (StrifeContest.round)
	private volatile int _signsSeal; // the seal it chose when it joined the Dusk side of the Seven Signs (0 = not a member), kept with the counters
	private volatile int _signsCycle; // the Seven Signs cycle it joined in: the server forgets members when the cycle ends, kept with the counters
	private volatile int _signsScore; // the seal stone score it has contributed this cycle (SignsPriest case 6), saved with the counters
	private volatile int _festivalPaid; // the Seven Signs cycle whose Festival of Darkness bonus it has collected (0 = none), saved with the counters
	private volatile long _signsOwed; // the Ancient Adena its contributions are worth that it has not collected yet (SevenSigns ancient_adena_amount)
	private volatile int _recipes; // a Merchant: bits of the shot recipes it has learned (ShotCrafting.bit), kept with the counters
	private volatile int _carryItem; // a Merchant: the shots it crafted and has yet to put on sale
	private volatile long _carryCount;
	private volatile String _carryTown; // where it puts them on sale
	private volatile String _questRun; // its class quests as ColdQuest.State text (null: none under way), kept with the counters
	private volatile String _pet; // its pet's level and total experience ("level:exp"), null before it has one; the server's pets row follows it (HotColdHandoff)
	private volatile String _petRun; // its pet quest as ColdQuest.State text ("done" once it has its pet, null before), kept with the counters
	private volatile String _sideRun; // a quest it took for its own reward (not a class change or its pet) as ColdQuest.State text, or null; kept with the counters
	private volatile String _questsDone = ""; // the one-time side quests it has finished, "q;q;q", kept with the counters
	private volatile String _questStall; // the walked quest step whose hunt it is timing (kind and ColdQuest.State text), or null (FPC-434); kept with the counters
	private volatile long _questStallMs; // hunting time spent on that step without it moving
	private volatile long _questSkipAt; // a stalled quest it no longer walks: when it finishes on the timer (sim time), 0 for none
	private volatile String _dryZone; // the zone it has hunted without a kill (FPC-438), or null; kept with the counters
	private volatile long _dryMs; // its hunting time there since its last kill
	private final Map<Integer, Long> _questItems = new LinkedHashMap<>(); // quest reward items (id -> count) waiting for the live character of a hot bot (holdQuestItem); not saved

	/** @return the death factor of the virtual party the bot hunts in, 0 when it hunts alone (not saved) */
	public double getPartyDeathFactor()
	{
		return _partyDeathFactor;
	}

	/** @return deaths an hour in the virtual party from the HP model, -1 when it has none (hunting alone, or the zone has no rest data) */
	public double getPartyDeathsPerHour()
	{
		return _partyDeaths;
	}

	/** @return the kills a minute the zone model last gave this bot, or 0 before it has one (the ColdKillsPerMinuteOverride rate when that test tool is on) */
	public double getKillRate()
	{
		return ColdKillOverride.or(_killRate);
	}

	/** @return the shots a kill last took this bot, with its learned skills and the shot kind it fires, or 0 before it has one */
	public double getShotsPerKill()
	{
		return _shotsPerKill;
	}

	public void setShotsPerKill(double perKill)
	{
		_shotsPerKill = Math.max(0.0, perKill);
	}

	// shortcut: a hot bot's real fights do not feed these rates (as on main), so a long hot stay keeps the last cold average; upgrade by mixing the hot fights' kills, potions and shots in.
	/** The hunting time the supply rates (kills a minute, potions an hour wanted and drunk, shots a kill) average over: a span of this many hours moves a rate about two thirds of the way. */
	public static final double RATE_AVERAGE_HOURS = 1.0; // 60 minutes

	private static volatile boolean _smoothRates = true; // SmoothSupplyRates

	/** @param on SmoothSupplyRates: the supply and income rates are running averages of the hunting spans; off = each span replaces them, as before */
	public static void setSmoothRates(boolean on)
	{
		_smoothRates = on;
	}

	/** @return whether {@link ColdLife#dropUnwearable} has checked this row's worn gear (against any allow-list version) */
	public boolean isGearChecked()
	{
		return _gearCheckedVersion != Integer.MIN_VALUE;
	}

	/** @return the gear allow-list version {@link ColdLife#dropUnwearable} last checked this row's worn gear against */
	public int getGearCheckedVersion()
	{
		return _gearCheckedVersion;
	}

	/** @param version see {@link #getGearCheckedVersion} */
	public void setGearCheckedVersion(int version)
	{
		_gearCheckedVersion = version;
	}

	/** @return whether the supply and income rates are running averages ({@code SmoothSupplyRates}) */
	public static boolean smoothRates()
	{
		return _smoothRates;
	}

	// shortcut: 0 (or below) reads as unset, so a true average of 0 is re-seeded by the next span; and a tiny first span seeds the average and is only diluted by later ones. Upgrade with an explicit 'seeded' flag if either matters.
	/** @return the running average after a span: the old value moved toward the span's by the span's hours against {@link #RATE_AVERAGE_HOURS}; the span's own when there is no old value */
	static double mixed(double old, double span, double spanHours, boolean unset)
	{
		return (unset || !_smoothRates) ? span : (old + ((span - old) * (1.0 - Math.exp(-Math.max(0.0, spanHours) / RATE_AVERAGE_HOURS))));
	}

	/**
	 * Called before a hunting span's rates are mixed: a bot that hunts another zone than its averages came from starts them fresh (as the setters' reset values).
	 * // shortcut: only a zone change reseeds, not a level-up inside the zone; upgrade if the stock lags a big level jump.
	 */
	public void reseedRatesFor(String zone)
	{
		if (_smoothRates && (_rateZone == null) && (zone != null))
		{
			_rateZone = zone; // after a restart the zone is not known: adopt it and blend into the rates it already holds
		}
		else if (_smoothRates && (zone != null) && !zone.equals(_rateZone))
		{
			_rateZone = zone;
			setKillRate(0.0);
			setShotsPerKill(0.0);
			setPotionRate(0.0);
			setPotionUse(-1.0);
			setIncomeRate(0.0);
		}
	}

	/** As {@link #setIncomeRate}, but a hunting span moves the average (0, as after a reset, takes the span's value); the same average as the kill rate so adena a kill stays consistent. */
	public void mixIncomeRate(double adenaPerHour, double spanHours)
	{
		_incomeRate = Math.max(0.0, mixed(_incomeRate, adenaPerHour, spanHours, _incomeRate <= 0.0));
	}

	/** As {@link #setShotsPerKill}, but a hunting span moves the average (0, as after a reset, takes the span's value). */
	public void mixShotsPerKill(double perKill, double spanHours)
	{
		_shotsPerKill = Math.max(0.0, mixed(_shotsPerKill, perKill, spanHours, _shotsPerKill <= 0.0));
	}

	/** As {@link #setPotionUse}, but a hunting span moves the average (below 0, as before the first span, takes the span's value). */
	public void mixPotionUse(double perHour, double spanHours)
	{
		_potionUse = Math.max(0.0, mixed(_potionUse, perHour, spanHours, _potionUse < 0.0));
	}

	/** As {@link #setPotionRate}, but a hunting span moves the average (0 or below, as after a reset, takes the span's value). */
	public void mixPotionRate(double perHour, double spanHours)
	{
		_potionRate = Math.max(0.0, mixed(_potionRate, perHour, spanHours, _potionRate <= 0.0));
	}

	/** As {@link #setKillRate}, but a hunting span moves the average (0, as after a reset, takes the span's value). */
	public void mixKillRate(double killsPerMinute, double spanHours)
	{
		_killRate = Math.max(0.0, mixed(_killRate, killsPerMinute, spanHours, _killRate <= 0.0));
	}

	/** @return the share of its hunting time it keeps while it sows and harvests, 1 when it does no manor work */
	public double getManorShare()
	{
		return _manorShare;
	}

	public void setManorShare(double share)
	{
		_manorShare = (share > 0.0) ? Math.min(1.0, share) : 1.0;
	}

	/** @return adena an hour the last stretch of hunting earned (kills and loot), or 0 before it has one */
	public double getIncomeRate()
	{
		return _incomeRate;
	}

	public void setIncomeRate(double adenaPerHour)
	{
		_incomeRate = Math.max(0.0, adenaPerHour);
	}

	/** @return potions an hour the bot can afford to drink, or -1 when that has not been worked out (the flat habit applies) */
	/** @return the crystals an hour it restocks for, by item id (empty: none) */
	public Map<Integer, Double> getCrystalNeeds()
	{
		return _crystalNeeds;
	}

	/** @param needs the crystals an hour it restocks for, by item id (its servitor's upkeep and summons) */
	public void setCrystalNeeds(Map<Integer, Double> needs)
	{
		_crystalNeeds = Map.copyOf(needs);
	}

	/** @return the cold model its last hunting span was settled with (2 or 4) */
	public int getColdModel()
	{
		return _coldModel;
	}

	/** @param model the cold model its hunting span is settled with (2 or 4) */
	public void setColdModel(int model)
	{
		_coldModel = model;
	}

	/** @return the HP it carries (cold sim 4.0), -1 for full */
	public double getSimHp()
	{
		return _simHp;
	}

	/** @param hp the HP it carries, -1 for full */
	public void setSimHp(double hp)
	{
		_simHp = hp;
	}

	/** @return the MP it carries (cold sim 4.0), -1 for full */
	public double getSimMp()
	{
		return _simMp;
	}

	/** @param mp the MP it carries, -1 for full */
	public void setSimMp(double mp)
	{
		_simMp = mp;
	}

	/** @return cold sim 4.0 since the server started: [kills, fight ms, rest ms, walk ms, search ms] */
	public synchronized long[] getColdTally()
	{
		return _coldTally.clone();
	}

	/** @return cold sim 4.0 kills by monster type since the server started */
	public synchronized Map<Integer, Long> getColdKillTypes()
	{
		return new java.util.TreeMap<>(_coldKillTypes);
	}

	/** Adds a hunting span's kills by type to {@link #getColdKillTypes}. */
	public synchronized void tallyColdKills(Map<Integer, Integer> kills)
	{
		kills.forEach((id, n) -> _coldKillTypes.merge(id, (long) n, Long::sum));
	}

	/** Adds a hunting span's kills and time to {@link #getColdTally}. */
	public synchronized void tallyCold(long kills, long fightMs, long restMs, long walkMs, long searchMs)
	{
		_coldTally[0] += kills;
		_coldTally[1] += fightMs;
		_coldTally[2] += restMs;
		_coldTally[3] += walkMs;
		_coldTally[4] += searchMs;
	}

	/** @return its pack verdict at its spot (cold sim 4.0): the monsters its pull gathers, 1 for single target */
	public int getPackSize()
	{
		return _packSize;
	}

	/** @param size see {@link #getPackSize} */
	public void setPackSize(int size)
	{
		_packSize = Math.max(1, size);
	}

	/** @return the charges, self buffs and servitor it carries (cold sim 4.0) */
	public CarriedState getCarriedState()
	{
		return _carriedState;
	}

	/** @param state the charges, self buffs and servitor it carries */
	public void setCarriedState(CarriedState state)
	{
		_carriedState = (state == null) ? CarriedState.NONE : state;
	}

	/** @return its HP, MP, charges, self buffs and servitor as saved text */
	public String encodeCarriedState()
	{
		return CarriedState.format(_simHp, _simMp, _carriedState);
	}

	/** @param text saved text from {@link #encodeCarriedState}, or null */
	public void decodeCarriedState(String text)
	{
		final double[] hpMp = new double[2];
		_carriedState = CarriedState.parse(text, hpMp);
		_simHp = hpMp[0];
		_simMp = hpMp[1];
	}

	/** @return how far its last fight ran past its span, in ms (negative: time it is owed, a party span on another member's clock left it short) */
	public long getColdDebtMs()
	{
		return _coldDebtMs;
	}

	/** @param ms how far its last fight ran past its span (negative: time it is owed) */
	public void setColdDebtMs(long ms)
	{
		_coldDebtMs = ms;
	}

	public double getPotionCap()
	{
		return _potionCap;
	}

	public void setPotionCap(double perHour)
	{
		_potionCap = (perHour < 0.0) ? -1.0 : perHour;
	}

	/** @return potions an hour the bot chose to drink after weighing them against resting, or -1 before that has been worked out */
	public double getPotionUse()
	{
		return _potionUse;
	}

	public void setPotionUse(double perHour)
	{
		_potionUse = (perHour < 0.0) ? -1.0 : perHour;
	}

	/** @return adena one unit of potion costs the bot, or 0 when not known */
	public long getPotionPrice()
	{
		return _potionPrice;
	}

	public void setPotionPrice(long price)
	{
		_potionPrice = Math.max(0L, price);
	}

	/** @return potions an hour the bot last needed in its zone, or -1 before it has one */
	public double getPotionRate()
	{
		return _potionRate;
	}

	public void setPotionRate(double perHour)
	{
		_potionRate = (perHour < 0.0) ? -1.0 : perHour;
	}

	/** @return the town its current trip to a zone set off from on foot, or null when it took a gatekeeper (or the trip predates a restart) */
	public String getWalkedFrom()
	{
		return _walkedFrom;
	}

	public void setWalkedFrom(String town)
	{
		_walkedFrom = town;
	}

	/** @return when the wyvern flight it paid for ends (the leg's end on the sim clock), 0 for none; not saved */
	public long getFlightEnd()
	{
		return _flightEnd;
	}

	public void setFlightEnd(long end)
	{
		_flightEnd = end;
	}

	public void setKillRate(double killsPerMinute)
	{
		_killRate = Math.max(0.0, killsPerMinute);
	}

	public void setPartyDeaths(double factor, double deathsPerHour)
	{
		_partyDeathFactor = factor;
		_partyDeaths = deathsPerHour;
	}

	public long getId()
	{
		return _id;
	}

	public void setId(long id)
	{
		_id = id;
	}

	public String getName()
	{
		return _name;
	}

	public void setName(String name)
	{
		_name = name;
	}

	public String getRace()
	{
		return _race;
	}

	public void setRace(String race)
	{
		_race = race;
	}

	public int getClassId()
	{
		return _classId;
	}

	public void setClassId(int classId)
	{
		_classId = classId;
	}

	public int getLevel()
	{
		return _level;
	}

	public void setLevel(int level)
	{
		_level = level;
	}

	public long getExpIntoLevel()
	{
		return _expIntoLevel;
	}

	public void setExpIntoLevel(long expIntoLevel)
	{
		_expIntoLevel = expIntoLevel;
	}

	public long getSp()
	{
		return _sp;
	}

	public void setSp(long sp)
	{
		_sp = sp;
	}

	public long getAdena()
	{
		return _adena;
	}

	public void setAdena(long adena)
	{
		_adena = adena;
	}

	public String getRegion()
	{
		return _region;
	}

	public void setRegion(String region)
	{
		_region = region;
	}

	public int getX()
	{
		return _x;
	}

	public void setX(int x)
	{
		_x = x;
	}

	public int getY()
	{
		return _y;
	}

	public void setY(int y)
	{
		_y = y;
	}

	public int getZ()
	{
		return _z;
	}

	public void setZ(int z)
	{
		_z = z;
	}

	public String getActivity()
	{
		return _activity;
	}

	public void setActivity(String activity)
	{
		_activity = activity;
	}

	public String getPhase()
	{
		return _phase;
	}

	public void setPhase(String phase)
	{
		_phase = phase;
	}

	public long getCreatedAt()
	{
		return _createdAt;
	}

	public void setCreatedAt(long createdAt)
	{
		_createdAt = createdAt;
	}

	public long getUpdatedAt()
	{
		return _updatedAt;
	}

	public void setUpdatedAt(long updatedAt)
	{
		_updatedAt = updatedAt;
	}

	public long getLastResolvedAt()
	{
		return _lastResolvedAt;
	}

	public void setLastResolvedAt(long lastResolvedAt)
	{
		_lastResolvedAt = lastResolvedAt;
	}

	public long getNextResolveAt()
	{
		return _nextResolveAt;
	}

	public void setNextResolveAt(long nextResolveAt)
	{
		_nextResolveAt = nextResolveAt;
	}

	public boolean isHotLock()
	{
		return _hotLock;
	}

	/** Holds the experience and SP a quest gave a hot bot, for the live character to take (the row is read back from it at the next capture); not saved. */
	public synchronized void holdQuestReward(long exp, long sp)
	{
		_questExp += exp;
		_questSp += sp;
	}

	/** @return the held quest reward {exp, sp} and forgets it, or null when there is none */
	public synchronized long[] takeQuestReward()
	{
		if ((_questExp == 0L) && (_questSp == 0L))
		{
			return null;
		}
		final long[] reward = {_questExp, _questSp};
		_questExp = 0L;
		_questSp = 0L;
		return reward;
	}

	/** Adds danger a train towed onto this cold bot, for its next step to roll with its own death odds. */
	public synchronized void addTrained(long ms)
	{
		_trainedMs += ms;
	}

	/** @return the danger towed onto it since its last step, and forgets it */
	public synchronized long takeTrained()
	{
		final long ms = _trainedMs;
		_trainedMs = 0L;
		return ms;
	}

	public boolean isHoldTrip()
	{
		return _holdTrip;
	}

	public void setHoldTrip(boolean holdTrip)
	{
		_holdTrip = holdTrip;
	}

	public boolean isEmergencyTrip()
	{
		return _emergencyTrip;
	}

	public void setEmergencyTrip(boolean emergencyTrip)
	{
		_emergencyTrip = emergencyTrip;
	}

	public boolean isOlympiadTrip()
	{
		return _olympiadTrip;
	}

	public void setOlympiadTrip(boolean olympiadTrip)
	{
		_olympiadTrip = olympiadTrip;
	}

	public boolean isUnstuckTrip()
	{
		return _unstuckTrip;
	}

	public void setUnstuckTrip(boolean unstuckTrip)
	{
		_unstuckTrip = unstuckTrip;
	}

	public void setHotLock(boolean hotLock)
	{
		if (hotLock && !_hotLock)
		{
			_hotRuns++;
		}
		_hotLock = hotLock;
	}

	/** @return how many times the bot has turned hot since the server started (not saved): LivingPk skips the experience and deaths of a pass that spanned one */
	public int getHotRuns()
	{
		return _hotRuns;
	}

	/**
	 * @return the object id of the persistent character this bot is bound to, or 0 when it has never been materialized
	 */
	public long getCharId()
	{
		return _charId;
	}

	public void setCharId(long charId)
	{
		_charId = charId;
	}

	/** @return the abstract soulshot count the bot holds (Phase 4 economy; a hot phantom uses its own working stack) */
	public long getSoulshots()
	{
		return _soulshots;
	}

	public void setSoulshots(long soulshots)
	{
		_soulshots = soulshots;
	}

	/**
	 * @return the potions it holds in units of the potion its level counts in ({@link LivingSupplies#unitHeal}): the HP of
	 *         every kind it holds over that potion's, rounded up so a last small potion still counts. Reaching level 20
	 *         changes the unit, not what it holds: 30 Lesser potions count as 10 then.
	 */
	public synchronized long getPotions()
	{
		double hp = 0.0;
		for (int i = 0; i < _potionKinds.length; i++)
		{
			hp += _potionKinds[i] * LivingSupplies.healOf(LivingSupplies.POTION_IDS[i]);
		}
		return (long) Math.ceil((hp / LivingSupplies.unitHeal(_level)) - 1e-9);
	}

	/**
	 * Sets its potions in units ({@link #getPotions}): more adds potions of the kind its level buys, fewer drinks the
	 * difference, its smallest potions first.
	 * @param units the units it should hold
	 */
	public synchronized void setPotions(long units)
	{
		final long have = getPotions();
		if (units > have)
		{
			addPotions(LivingSupplies.potionIdFor(_level), units - have);
		}
		else if (units < have)
		{
			drinkPotions(have - units);
		}
	}

	/**
	 * Adds potions of one kind (bought, or carried back from a live character).
	 * @param itemId the potion ({@link LivingSupplies#POTION_IDS}); anything else is ignored
	 * @param count how many
	 */
	public synchronized void addPotions(int itemId, long count)
	{
		final int index = potionIndex(itemId);
		if ((index >= 0) && (count > 0))
		{
			_potionKinds[index] = Math.min(Long.MAX_VALUE / 4, _potionKinds[index] + count);
		}
	}

	/**
	 * Drinks potions worth some units of HP, its smallest potions first (a bot that grew past level 20 drinks up its
	 * Lesser potions before its bigger ones), whole potions only.
	 * @param units the units of HP to drink
	 */
	public synchronized void drinkPotions(long units)
	{
		double left = units * LivingSupplies.unitHeal(_level);
		for (int i = 0; (i < _potionKinds.length) && (left > 1e-9); i++)
		{
			final double heal = LivingSupplies.healOf(LivingSupplies.POTION_IDS[i]);
			final long drunk = Math.min(_potionKinds[i], (long) Math.ceil((left / heal) - 1e-9));
			_potionKinds[i] -= drunk;
			left -= drunk * heal;
		}
	}

	/** @return how many of each healing potion it holds, in {@link LivingSupplies#POTION_IDS} order (a copy) */
	public synchronized long[] getPotionKinds()
	{
		return _potionKinds.clone();
	}

	/**
	 * @param itemId a potion
	 * @return how many of that kind it holds
	 */
	public synchronized long getPotionCount(int itemId)
	{
		final int index = potionIndex(itemId);
		return (index < 0) ? 0L : _potionKinds[index];
	}

	/**
	 * Replaces what it holds of one kind (a live character's count read back as it cools).
	 * @param itemId the potion
	 * @param count how many
	 */
	public synchronized void setPotionCount(int itemId, long count)
	{
		final int index = potionIndex(itemId);
		if (index >= 0)
		{
			_potionKinds[index] = Math.max(0L, count);
		}
	}

	/** @return its potions per kind as "itemId:count,itemId:count" (kinds it has none of are left out), for the row */
	public synchronized String encodePotions()
	{
		final StringBuilder sb = new StringBuilder();
		for (int i = 0; i < _potionKinds.length; i++)
		{
			if (_potionKinds[i] > 0)
			{
				sb.append((sb.length() == 0) ? "" : ",").append(LivingSupplies.POTION_IDS[i]).append(':').append(_potionKinds[i]);
			}
		}
		return sb.toString();
	}

	/**
	 * Reads its potions per kind back from {@link #encodePotions}. A row from before potions were kept per kind has only
	 * a unit count: those are the kind its level bought, which is what the count meant then.
	 * @param text the kinds, or null or blank for none
	 * @param legacyUnits the old unit count, used only when the text is null
	 */
	public synchronized void decodePotions(String text, long legacyUnits)
	{
		java.util.Arrays.fill(_potionKinds, 0L);
		if (text == null)
		{
			addPotions(LivingSupplies.potionIdFor(_level), Math.max(0L, legacyUnits));
			return;
		}
		for (String part : text.split(","))
		{
			final String[] pair = part.trim().split(":");
			if (pair.length == 2)
			{
				try
				{
					addPotions(Integer.parseInt(pair[0].trim()), Long.parseLong(pair[1].trim()));
				}
				catch (NumberFormatException e)
				{
					// an unreadable entry is skipped
				}
			}
		}
	}

	/** @return the arrows it carries for its bow, by item id (0 when it carries none) */
	public int getArrowItem()
	{
		return _arrowItem;
	}

	/** @return how many arrows it carries */
	public long getArrows()
	{
		return _arrows;
	}

	/**
	 * @param itemId the arrows it carries (0 for none)
	 * @param count how many
	 */
	public synchronized void setArrows(int itemId, long count)
	{
		_arrowItem = (count > 0) ? itemId : 0;
		_arrows = (itemId > 0) ? Math.max(0L, count) : 0L;
	}

	/** @return its arrows as "itemId:count", or null when it carries none, for the row */
	public synchronized String encodeArrows()
	{
		return ((_arrowItem > 0) && (_arrows > 0)) ? (_arrowItem + ":" + _arrows) : null;
	}

	/** @param text arrows from {@link #encodeArrows}, or null for none */
	public synchronized void decodeArrows(String text)
	{
		setArrows(0, 0L);
		final String[] pair = (text == null) ? new String[0] : text.trim().split(":");
		if (pair.length == 2)
		{
			try
			{
				setArrows(Integer.parseInt(pair[0].trim()), Long.parseLong(pair[1].trim()));
			}
			catch (NumberFormatException e)
			{
				// unreadable: no arrows
			}
		}
	}

	/** @return what it crafts (shots, gear, both), or null when it does not craft */
	public String getCraftTrade()
	{
		return _craftTrade;
	}

	/** @param trade what it crafts, or null */
	public void setCraftTrade(String trade)
	{
		_craftTrade = trade;
	}

	/** @return the "give" object the monitor's Give item picker reads (see LivingGiveItems), or null; set by the manager at each snapshot, not saved */
	public String getGiveJson()
	{
		return _giveJson;
	}

	/** @param json the monitor's "give" object for this bot, or null */
	public void setGiveJson(String json)
	{
		_giveJson = json;
	}

	/** @return what it saves up for, or null */
	public String getSaving()
	{
		return _saving;
	}

	/** @return the adena it still lacks for what it saves up for (0 when nothing) */
	public long getSavingGap()
	{
		return (_saving == null) ? 0L : _savingGap;
	}

	/**
	 * @param what what it saves up for, or null for nothing
	 * @param gap the adena it still lacks
	 */
	public void setSaving(String what, long gap)
	{
		_saving = ((what == null) || (gap <= 0L)) ? null : what;
		_savingGap = Math.max(0L, gap);
	}

	/** @return the adena it holds back from gear for the piece of its next grade (0 when it is not that close yet) */
	public long getGradeReserve()
	{
		return _gradeReserve;
	}

	/** @param adena the adena it holds back from gear for the piece of its next grade */
	public void setGradeReserve(long adena)
	{
		_gradeReserve = Math.max(0L, adena);
	}

	/** @return the zone its plan decided to move to, which it goes to from town if that still makes sense, or null */
	public String getMoveTarget()
	{
		return _moveTarget;
	}

	/** @param zone the zone its plan decided to move to, or null for none */
	public void setMoveTarget(String zone)
	{
		_moveTarget = zone;
	}

	/** @return whether one of its wishes names this town blacksmith's dual */
	public boolean isWishedDual(int itemId)
	{
		return (itemId > 0) && _wishedDuals.containsValue(itemId);
	}

	/** @return the town blacksmith's dual its wish of this kind names, 0 for none */
	public int getWishedDual(String kind)
	{
		return _wishedDuals.getOrDefault(kind, 0);
	}

	/**
	 * @param kind the kind of wish (what it saves for, what it orders, its next grade's piece)
	 * @param itemId the town blacksmith's dual that wish names, 0 when it names anything else or nothing
	 */
	public synchronized void setWishedDual(String kind, int itemId)
	{
		if (getWishedDual(kind) == Math.max(0, itemId))
		{
			return;
		}
		final Map<String, Integer> duals = new LinkedHashMap<>(_wishedDuals);
		if (itemId > 0)
		{
			duals.put(kind, itemId);
		}
		else
		{
			duals.remove(kind);
		}
		setWishedDuals(duals);
	}

	/** Drops this dual from every kind of its wishes (out of stock past its gear horizon: {@code ColdLife.smithPlans}), with its out-of-stock time. */
	public synchronized void dropWishedDual(int itemId)
	{
		final Map<String, Integer> duals = new LinkedHashMap<>(_wishedDuals);
		if (duals.values().removeIf(dual -> dual == itemId))
		{
			setWishedDuals(duals);
		}
	}

	/** Holds the lock: the wished duals, and only their out-of-stock times. */
	private void setWishedDuals(Map<String, Integer> duals)
	{
		_wishedDuals = Map.copyOf(duals);
		if (!_dualWaits.isEmpty() && !duals.values().containsAll(_dualWaits.keySet()))
		{
			final Map<Integer, DualWait> waits = new LinkedHashMap<>(_dualWaits);
			waits.keySet().retainAll(duals.values());
			_dualWaits = Map.copyOf(waits);
		}
	}

	/**
	 * How long a wished dual has waited out of stock, in the hunting time its cold looks saw ({@code ColdLife.smithPlans}), not wall time.
	 * @param town the town of the latest look that found it out of stock: only a look there ends the wait
	 * @param waitedMs the time out of stock so far
	 * @param lastLookMs when (LivingClock.now) that latest look was
	 */
	public record DualWait(String town, long waitedMs, long lastLookMs)
	{
	}

	/** @return how long this wished dual has waited out of stock, or null while it is in stock or no wish */
	public DualWait getDualWait(int itemId)
	{
		return _dualWaits.get(itemId);
	}

	/**
	 * A cold look found this wished dual out of stock in this town: its wait grows by the time since the last such look, at most {@code capMs},
	 * so a server restart or a hot spell (where no cold look runs) adds two refresh gaps at most (40 minutes, the {@code capMs} of
	 * 2 x {@code ColdLife.GEAR_WISH_REFRESH_MS}). The town becomes the wait's.
	 * @return the time it has waited out of stock now, 0 for a dual it does not wish for
	 */
	public synchronized long waitOutOfStock(int itemId, String town, long now, long capMs)
	{
		if (!isWishedDual(itemId))
		{
			return 0L;
		}
		final DualWait held = _dualWaits.get(itemId);
		final long waited = (held == null) ? 0L : (held.waitedMs() + Math.min(capMs, Math.max(0L, now - held.lastLookMs())));
		setDualWait(itemId, new DualWait(town, waited, now));
		return waited;
	}

	/**
	 * A cold look in this town did not find these wished duals out of stock (made there, or no upgrade): their waits end, but only the
	 * waits that belong to this town, so looks at another town's stock never reset a dual waiting on its own town's.
	 * @param out the duals whose waits stand: found out of stock, or with no plan on this look (that says nothing of the stock)
	 */
	public synchronized void endDualWaits(String town, Set<Integer> out)
	{
		if (_dualWaits.isEmpty())
		{
			return;
		}
		final Map<Integer, DualWait> waits = new LinkedHashMap<>(_dualWaits);
		if (waits.entrySet().removeIf(entry -> !out.contains(entry.getKey()) && entry.getValue().town().equals(town)))
		{
			_dualWaits = Map.copyOf(waits);
		}
	}

	/** @param wait the dual's wait, null to end it; ignored for a dual it does not wish for */
	public synchronized void setDualWait(int itemId, DualWait wait)
	{
		if ((wait != null) && !isWishedDual(itemId))
		{
			return;
		}
		final Map<Integer, DualWait> waits = new LinkedHashMap<>(_dualWaits);
		if (wait != null)
		{
			waits.put(itemId, wait);
		}
		else if (waits.remove(itemId) == null)
		{
			return;
		}
		_dualWaits = Map.copyOf(waits);
	}

	/** @return the zone it farms adena in for its goal, or null while it levels */
	public String getFarming()
	{
		return _farming;
	}

	/** @param zone the zone it farms adena in for its goal, or null */
	public void setFarming(String zone)
	{
		_farming = zone;
	}

	/** @return the real party of living bots it hunts in, 0 for none */
	public long getParty()
	{
		return _party;
	}

	/** @return when it leaves its party by its rolled time (epoch ms), 0 for none */
	public long getPartyLeaveAt()
	{
		return _partyLeaveAt;
	}

	/** @return its deaths when it joined its party: its deaths since are {@link #getDeaths()} less this */
	public int getPartyDeathsAtJoin()
	{
		return _partyDeathsAtJoin;
	}

	/**
	 * Puts it in a real party of living bots, or takes it out (party 0).
	 * @param party the party
	 * @param leaveAt when it leaves by its rolled time
	 */
	public synchronized void setParty(long party, long leaveAt)
	{
		_party = Math.max(0L, party);
		_partyLeaveAt = (_party == 0L) ? 0L : leaveAt;
		_partyDeathsAtJoin = (_party == 0L) ? 0 : getDeaths();
	}

	/** @return its party as "party:leaveAt:deathsAtJoin", or null for none, for the row */
	public synchronized String encodeParty()
	{
		return (_party == 0L) ? null : (_party + ":" + _partyLeaveAt + ":" + _partyDeathsAtJoin);
	}

	/** @param text a party from {@link #encodeParty}, or null for none */
	public synchronized void decodeParty(String text)
	{
		_party = 0L;
		_partyLeaveAt = 0L;
		_partyDeathsAtJoin = 0;
		final String[] parts = (text == null) ? new String[0] : text.trim().split(":");
		if (parts.length == 3)
		{
			try
			{
				_party = Math.max(0L, Long.parseLong(parts[0]));
				_partyLeaveAt = Long.parseLong(parts[1]);
				_partyDeathsAtJoin = Integer.parseInt(parts[2]);
			}
			catch (NumberFormatException e)
			{
				_party = 0L; // unreadable: no party
			}
		}
	}

	/** @return whether it last wanted a group (its roll or its losses alone), set by the resolver (not saved) */
	/** @return when it last walked on to another area of its ground (sim time) */
	public long getAreaWalkAt()
	{
		return _areaWalkAt;
	}

	/** @param at when it last walked on to another area of its ground */
	public void setAreaWalkAt(long at)
	{
		_areaWalkAt = at;
	}

	public boolean wantsParty()
	{
		return _wantsParty;
	}

	public void setWantsParty(boolean wants)
	{
		_wantsParty = wants;
	}

	/** @return its own kills a minute alone, last worked out by the resolver, for its party's kill rate (not saved) */
	public double getSoloKillRate()
	{
		return _soloKillRate;
	}

	public void setSoloKillRate(double killsPerMinute)
	{
		_soloKillRate = Math.max(0.0, killsPerMinute);
	}

	/** @return its share of the potions it would drink alone, while in a party of living bots with no healer (1 alone; not saved) */
	public double getPartyPotionShare()
	{
		return _partyPotionShare;
	}

	public void setPartyPotionShare(double share)
	{
		_partyPotionShare = Math.max(0.0, share);
	}

	private static int potionIndex(int itemId)
	{
		for (int i = 0; i < LivingSupplies.POTION_IDS.length; i++)
		{
			if (LivingSupplies.POTION_IDS[i] == itemId)
			{
				return i;
			}
		}
		return -1;
	}

	/** @return the bot's abstract gear tier (Phase 4 economy; 0 = starting gear) */
	public int getGearTier()
	{
		return _gearTier;
	}

	public void setGearTier(int gearTier)
	{
		_gearTier = gearTier;
	}

	/** @return the bot's current high-level goal (Phase 4): {@code hunting}, {@code restock}, or {@code upgrade} */
	public String getGoal()
	{
		return _goal;
	}

	public void setGoal(String goal)
	{
		_goal = goal;
	}

	/** @return whether the one-time newbie soulshot reward has been granted (Phase 4 milestone) */
	public boolean isRewardClaimed()
	{
		return _rewardClaimed;
	}

	public void setRewardClaimed(boolean rewardClaimed)
	{
		_rewardClaimed = rewardClaimed;
	}

	/** @return the hunting zone the bot is in or heading to (Phase 5), or null */
	public String getZone()
	{
		return _zone;
	}

	public void setZone(String zone)
	{
		_zone = zone;
		_moveTarget = null; // any move to another zone makes the plan stale
	}

	/** @return the town the bot is in or heading to (Phase 5), or null while in the field */
	public String getTown()
	{
		return _town;
	}

	public void setTown(String town)
	{
		_town = town;
	}

	/** @return how many Scrolls of Escape the bot carries (Phase 5) */
	public long getEscapes()
	{
		return _escapes;
	}

	public void setEscapes(long escapes)
	{
		_escapes = escapes;
	}

	/** @return what the loot it carries would sell for at a shop, in adena (sold on its next town visit) */
	public long getLoot()
	{
		return _loot;
	}

	public void setLoot(long loot)
	{
		_loot = loot;
	}

	/** @return what it carries and what its warehouse keeps, by item id */
	public BotItems getItems()
	{
		return _items;
	}

	public void setItems(BotItems items)
	{
		_items = (items == null) ? new BotItems() : items;
	}

	/** @return what its unprotected items fetch at the vendor, as last worked out (0 before then) */
	public long getItemsWorth()
	{
		return _itemsWorth;
	}

	public void setItemsWorth(long worth)
	{
		_itemsWorth = Math.max(0L, worth);
	}

	/**
	 * Notes that it sold an item to a town trader, so the next save of its row writes that stock listing in the same step.
	 * @param town the town
	 * @param itemId the item
	 */
	public void soldToTrader(String town, int itemId)
	{
		synchronized (_soldToTrader)
		{
			_soldToTrader.add(itemId + ":" + town);
		}
	}

	/** @return the trader listings (item id, then town, as "id:town") to save with its row, now cleared */
	public List<String> takeSoldToTrader()
	{
		synchronized (_soldToTrader)
		{
			final List<String> sold = new ArrayList<>(_soldToTrader);
			_soldToTrader.clear();
			return sold;
		}
	}

	/** @return how many times it has died while cold */
	public int getDeaths()
	{
		return _deaths;
	}

	public void setDeaths(int deaths)
	{
		_deaths = deaths;
	}

	/** @return its karma: above 0 it is a red name */
	public int getKarma()
	{
		return _karma;
	}

	public void setKarma(int karma)
	{
		_karma = Math.max(0, karma);
	}

	/** @return how many players it has killed unflagged (the PK count) */
	public int getPkKills()
	{
		return _pkKills;
	}

	public void setPkKills(int pkKills)
	{
		_pkKills = Math.max(0, pkKills);
	}

	/** Holds the PKs a quest took off a hot bot, for the live character to lose (the row is read back from it at the next capture); not saved. */
	public synchronized void holdPkRelief(int removed)
	{
		_pkRelief += removed;
	}

	/** @return the held PK relief and forgets it */
	public synchronized int takePkRelief()
	{
		final int removed = _pkRelief;
		_pkRelief = 0;
		return removed;
	}

	/** @return its rest timing, recent deaths and any zone it is avoiding (never null) */
	public ColdRisk.State getRisk()
	{
		return _risk;
	}

	public void setRisk(ColdRisk.State risk)
	{
		_risk = (risk == null) ? ColdRisk.State.EMPTY : risk;
	}

	/** @return its class quests under the quest runner as {@link ColdQuest.State} text, or null */
	/** @return its pet quest as ColdQuest.State text, "done" once it has earned its pet, or null before it started */
	public String getPetRun()
	{
		return _petRun;
	}

	/** @return its pet's level and total experience as "level:exp", or null before it has one */
	public String getPet()
	{
		return _pet;
	}

	/** @return its pet's level, 0 before it has one */
	public int getPetLevel()
	{
		final String pet = _pet;
		final int colon = (pet == null) ? -1 : pet.indexOf(':');
		try
		{
			return (colon < 0) ? 0 : Integer.parseInt(pet.substring(0, colon));
		}
		catch (NumberFormatException e)
		{
			return 0;
		}
	}

	/** @param pet its pet's "level:exp", or null */
	public void setPet(String pet)
	{
		_pet = pet;
	}

	/** @param petRun its pet quest's place, "done", or null */
	public void setPetRun(String petRun)
	{
		_petRun = petRun;
	}

	/** @return the side quest it walks (a quest taken for its own reward) as ColdQuest.State text, or null */
	public String getSideRun()
	{
		return _sideRun;
	}

	/** @param sideRun its side quest's place, or null */
	public void setSideRun(String sideRun)
	{
		_sideRun = sideRun;
	}

	/** @return whether it has finished this one-time side quest (on the quest runner, or handed in from the starter quest book before the runner took it over) */
	public boolean questDone(int quest)
	{
		return (";" + _questsDone + ";").contains(";" + quest + ";") || _quests.done(quest);
	}

	/** @param quest a one-time side quest it finished */
	public void addQuestDone(int quest)
	{
		if (!questDone(quest))
		{
			_questsDone = _questsDone.isEmpty() ? String.valueOf(quest) : (_questsDone + ";" + quest);
		}
	}

	/** @param itemId a quest reward item the live character is to be given (one) */
	public synchronized void holdQuestItem(int itemId)
	{
		holdQuestItem(itemId, 1L);
	}

	/**
	 * @param itemId a quest reward item the live character is to be given (adena included)
	 * @param count how many
	 */
	public synchronized void holdQuestItem(int itemId, long count)
	{
		_questItems.merge(itemId, count, Long::sum);
	}

	/** @return the held quest reward items (id -> count) and forgets them (empty when none) */
	public synchronized Map<Integer, Long> takeQuestItems()
	{
		final Map<Integer, Long> out = Map.copyOf(_questItems);
		_questItems.clear();
		return out;
	}

	public String getQuestRun()
	{
		return _questRun;
	}

	public void setQuestRun(String questRun)
	{
		_questRun = questRun;
	}

	/** @return the walked quest step whose hunt it is timing (FPC-434), or null */
	public String getQuestStall()
	{
		return _questStall;
	}

	/** @return the hunting time spent on that step without it moving */
	public long getQuestStallMs()
	{
		return _questStallMs;
	}

	/**
	 * @param step the step it is timing, or null
	 * @param ms the hunting time on it so far
	 */
	public void setQuestStall(String step, long ms)
	{
		_questStall = step;
		_questStallMs = Math.max(0L, ms);
	}

	/** @return when a stalled quest it no longer walks finishes on the timer (sim time), 0 for none */
	public long getQuestSkipAt()
	{
		return _questSkipAt;
	}

	public void setQuestSkipAt(long at)
	{
		_questSkipAt = Math.max(0L, at);
	}

	/** @return the zone it has hunted without a kill (FPC-438), or null */
	public String getDryZone()
	{
		return _dryZone;
	}

	/** @return its hunting time in that zone since its last kill */
	public long getDryMs()
	{
		return _dryMs;
	}

	/**
	 * @param zone the zone it hunts without a kill, or null
	 * @param ms its hunting time there since its last kill
	 */
	public void setDry(String zone, long ms)
	{
		_dryZone = zone;
		_dryMs = Math.max(0L, ms);
	}

	/** @return its class-change quest in progress, or null */
	public ClassPath.Quest getQuest()
	{
		return _quest;
	}

	public void setQuest(ClassPath.Quest quest)
	{
		_quest = quest;
	}

	/** @return its quests: the ones under way, the ones it has done and its newbie shot payouts (never null) */
	public QuestBook.State getQuests()
	{
		return _quests;
	}

	public void setQuests(QuestBook.State quests)
	{
		_quests = (quests == null) ? new QuestBook.State() : quests;
	}

	/** @return the skills it has learned, as {@link SkillPlanner#encode} text, or null when not tracked yet */
	public String getSkills()
	{
		return _skills;
	}

	public void setSkills(String skills)
	{
		_skills = skills;
	}

	/** @return the dye ids of the hennas it wears, as {@link BotHennas#encode} text ("" for none) */
	public String getHennas()
	{
		return _hennas;
	}

	public void setHennas(String hennas)
	{
		_hennas = (hennas == null) ? "" : hennas;
	}

	/** @return the gear it wears, as {@link LivingGear#encode} text, or null when not kept per slot yet */
	/** @return the subclass it took, 0 for none */
	public synchronized int getSubClass()
	{
		return _subClass;
	}

	/** @return whether its subclass is the active class */
	public synchronized boolean isOnSub()
	{
		return _onSub;
	}

	/** @return whether it is a noble */
	public synchronized boolean isNoble()
	{
		return _noble;
	}

	/** @param noble whether it is a noble */
	public synchronized void setNoble(boolean noble)
	{
		_noble = noble;
	}

	/** @return its main class, wherever it is now */
	public synchronized int getMainClass()
	{
		final ClassRecord other = _onSub ? ClassRecord.decode(_otherClass) : null;
		return (other == null) ? _classId : other.classId();
	}

	/** @return the class it is not playing now (its main class while on its subclass, and the other way round), or null without a subclass */
	public synchronized ClassRecord otherClass()
	{
		return ClassRecord.decode(_otherClass);
	}

	/** @return the level of its main class, wherever it is now */
	public synchronized int getMainLevel()
	{
		final ClassRecord other = _onSub ? ClassRecord.decode(_otherClass) : null;
		return (other == null) ? _level : other.level();
	}

	/** @return the level of its subclass, 0 without one */
	public synchronized int getSubLevel()
	{
		if (_subClass == 0)
		{
			return 0;
		}
		final ClassRecord other = _onSub ? null : ClassRecord.decode(_otherClass);
		return _onSub ? _level : ((other == null) ? 0 : other.level());
	}

	/**
	 * A class not in use: its class, level, experience into the level, SP, learned skills, gear, and the shots and arrows it fires.
	 * @param classId the class
	 * @param level its level
	 * @param expIntoLevel experience into that level
	 * @param sp its SP
	 * @param skills its learned skills (SkillPlanner text), may be null
	 * @param gear its gear (LivingGear text), may be null
	 * @param gearTier its gear tier
	 * @param shotItem the shot item its shot stock is of (0 = none)
	 * @param shots its shot stock
	 * @param arrowItem the arrows it carries (0 = none)
	 * @param arrows how many
	 * @param enchants the enchants of the gear it wears ("itemId:level;..."), empty for none
	 */
	public record ClassRecord(int classId, int level, long expIntoLevel, long sp, String skills, String gear, int gearTier, int shotItem, long shots, int arrowItem, long arrows, String enchants)
	{
		/** @return the record as text: fields joined by "/" ("-" for an absent one) */
		public String encode()
		{
			return classId + "/" + level + "/" + expIntoLevel + "/" + sp + "/" + ((skills == null) ? "-" : skills) + "/" + ((gear == null) ? "-" : gear) + "/" + gearTier + "/" + shotItem + "/" + shots + "/" + arrowItem + "/" + arrows + "/" + (((enchants == null) || enchants.isEmpty()) ? "-" : enchants);
		}

		/** @return the record, or null when the text does not read */
		public static ClassRecord decode(String text)
		{
			if (text == null)
			{
				return null;
			}
			final String[] part = text.split("/", -1);
			if ((part.length != 6) && (part.length != 7) && (part.length != 11) && (part.length != 12))
			{
				return null; // (6 or 7 fields: saved before the gear tier, then its shots and arrows, were kept per class; they read as none)
			}
			try
			{
				return new ClassRecord(Integer.parseInt(part[0]), Integer.parseInt(part[1]), Long.parseLong(part[2]), Long.parseLong(part[3]), "-".equals(part[4]) ? null : part[4], "-".equals(part[5]) ? null : part[5], (part.length >= 7) ? Integer.parseInt(part[6]) : 0, (part.length >= 11) ? Integer.parseInt(part[7]) : 0, (part.length >= 11) ? Long.parseLong(part[8]) : 0L, (part.length >= 11) ? Integer.parseInt(part[9]) : 0, (part.length >= 11) ? Long.parseLong(part[10]) : 0L, ((part.length == 12) && !"-".equals(part[11])) ? part[11] : "");
			}
			catch (NumberFormatException e)
			{
				return null;
			}
		}
	}

	/**
	 * Takes a subclass and makes it active: the main class is put aside as it is, and the bot is the new class at
	 * {@link Subclasses#startLevel} with no SP, no skills learned yet and no gear (its main class's gear stays with that class).
	 * @param subClass the subclass
	 * @return false when it already has one
	 */
	public synchronized boolean addSubClass(int subClass)
	{
		if ((_subClass != 0) || (subClass <= 0))
		{
			return false;
		}
		_otherClass = new ClassRecord(_classId, _level, _expIntoLevel, _sp, _skills, _gear, _gearTier, _shotItem, _soulshots, _arrowItem, _arrows, _enchants).encode();
		_subClass = subClass;
		_onSub = true;
		swapClassExtras(); // its augmentation and hennas stay with its main class; the subclass starts with none
		_augWeapon = 0;
		_augId = 0;
		_hennas = "";
		_classId = subClass;
		_level = Subclasses.startLevel();
		_expIntoLevel = 0L;
		_sp = 0L;
		_skills = ""; // learns its skills at the trainer like any class
		_gear = "";
		_gearTier = 0;
		_shotItem = 0; // its shots and arrows stay with its main class (a class fires its own grade)
		_soulshots = 0L;
		_arrowItem = 0;
		_arrows = 0L;
		_enchants = ""; // its main class's enchanted gear stays with that class
		return true;
	}

	/**
	 * Switches between its main class and its subclass: each keeps its own class, level, experience, SP, skills and gear.
	 * @return false without a subclass
	 */
	public synchronized boolean switchClass()
	{
		final ClassRecord other = ClassRecord.decode(_otherClass);
		if ((_subClass == 0) || (other == null))
		{
			return false;
		}
		_otherClass = new ClassRecord(_classId, _level, _expIntoLevel, _sp, _skills, _gear, _gearTier, _shotItem, _soulshots, _arrowItem, _arrows, _enchants).encode();
		_classId = other.classId();
		_level = other.level();
		_expIntoLevel = other.expIntoLevel();
		_sp = other.sp();
		_skills = other.skills();
		_gear = other.gear();
		_gearTier = other.gearTier();
		_shotItem = other.shotItem();
		_soulshots = other.shots();
		_arrowItem = other.arrowItem();
		_arrows = other.arrows();
		_enchants = other.enchants();
		_onSub = !_onSub;
		swapClassExtras();
		return true;
	}

	/** Swaps the augmentation and the hennas of the active class with those of the other class (they belong to a class, not the character). */
	private void swapClassExtras()
	{
		final int augWeapon = _augWeapon;
		final int augId = _augId;
		final String hennas = _hennas;
		_augWeapon = _otherAugWeapon;
		_augId = _otherAugId;
		_hennas = _otherHennas;
		_otherAugWeapon = augWeapon;
		_otherAugId = augId;
		_otherHennas = (hennas == null) ? "" : hennas;
	}

	/** @return when it last took its subclass or switched class (LivingClock), 0 when not known */
	public long getClassSince()
	{
		return _classSince;
	}

	public void setClassSince(long classSince)
	{
		_classSince = Math.max(0L, classSince);
	}

	public String getGear()
	{
		return _gear;
	}

	public void setGear(String gear)
	{
		setGear(gear, true);
	}

	/**
	 * @param gear the gear it wears now
	 * @param spares whether a piece it takes off keeps its enchant and augmentation as a spare and a piece it puts on takes a spare's
	 *            (FPC-484); false for a live character's gear read back, whose pieces carry their own (the live bag reports them:
	 *            {@link #takeSpares})
	 */
	public void setGear(String gear, boolean spares)
	{
		final String before = _gear;
		_gear = gear;
		if (spares && (before != null) && (gear != null) && !before.equals(gear))
		{
			moveSpares(before, gear);
		}
		if (!_wishedDuals.isEmpty() && (gear != null))
		{
			synchronized (this) // the hot gear sync and a raid's undo write here too, beside the cold planner's setWishedDual
			{
				final Map<String, Integer> duals = new LinkedHashMap<>(_wishedDuals);
				if (duals.values().removeAll(LivingGear.decode(gear).values()))
				{
					setWishedDuals(duals); // a wished dual it wears (made, bought or worn hot) is no wish any more
				}
			}
		}
		if (_augWeapon != 0)
		{
			final Map<LivingGear.Slot, Integer> worn = LivingGear.decode(gear);
			if ((worn == null) || !Integer.valueOf(_augWeapon).equals(worn.get(LivingGear.Slot.WEAPON)))
			{
				setAugment(0, 0); // the augmented weapon is gone: the augmentation went with it (shortcut: wearing it again later does not bring it back, as the cold bag holds item ids, not item objects; upgrade with per-item state)
			}
		}
		keepEnchants();
	}

	/** @return the weapon (item id) its augmentation is on, or 0 */
	public int getAugWeapon()
	{
		return _augWeapon;
	}

	/** @return the augmentation id on that weapon (stat12 + (stat34 shifted 16)), or 0 */
	public int getAugId()
	{
		return _augId;
	}

	/**
	 * @param weapon the weapon (item id) that is augmented now, or 0 for none
	 * @param augmentId the augmentation id the server rolled
	 */
	public void setAugment(int weapon, int augmentId)
	{
		_augWeapon = (augmentId != 0) ? Math.max(0, weapon) : 0;
		_augId = (_augWeapon != 0) ? augmentId : 0;
	}

	/**
	 * A piece it took off keeps its enchant and its augmentation as a spare, and a piece it put on takes the best spare of its item id,
	 * unless it was given an enchant already (the blacksmith keeps the old weapon's: ColdLife). Then the spares it no longer holds are
	 * dropped: a piece taken off that was sold, crystallized, handed over or lost goes with its enchant (FPC-484). Of an item id worn
	 * twice one copy carries the enchant, as before (keepEnchants), so only an item id it no longer wears at all leaves a spare.
	 */
	private synchronized void moveSpares(String before, String after)
	{
		final Map<LivingGear.Slot, Integer> was = LivingGear.decode(before);
		final Map<LivingGear.Slot, Integer> now = LivingGear.decode(after);
		if ((was == null) || (now == null))
		{
			return;
		}
		final Set<Integer> wasIds = new java.util.HashSet<>(was.values());
		final Set<Integer> nowIds = new java.util.HashSet<>(now.values());
		final Map<Integer, Integer> enchants = getEnchants();
		for (int itemId : wasIds)
		{
			if (!nowIds.contains(itemId))
			{
				final int augment = ((_augWeapon != 0) && (_augWeapon == itemId)) ? _augId : 0;
				_spares.add(new BotSpares.Spare(itemId, enchants.getOrDefault(itemId, 0), augment));
				if (augment != 0)
				{
					setAugment(0, 0); // it went with the weapon, into the spare
				}
			}
		}
		final Integer weapon = now.get(LivingGear.Slot.WEAPON);
		for (int itemId : nowIds)
		{
			if (wasIds.contains(itemId) || enchants.containsKey(itemId))
			{
				continue;
			}
			final BotSpares.Spare spare = _spares.take(itemId);
			if (spare == null)
			{
				continue;
			}
			if (spare.enchant() > 0)
			{
				setEnchant(itemId, spare.enchant());
			}
			if (spare.augmentId() != 0)
			{
				if ((weapon != null) && (weapon == itemId) && (_augWeapon == 0))
				{
					setAugment(itemId, spare.augmentId());
				}
				else
				{
					_spares.add(new BotSpares.Spare(itemId, 0, spare.augmentId())); // not in its hand: the augmentation stays on the spare copy
				}
			}
		}
		_spares.prune(_items.held());
	}

	/** @return the enchant and augmentation of the pieces it owns but does not wear (FPC-484) */
	public BotSpares getSpares()
	{
		return _spares;
	}

	/**
	 * Pieces of a live character that went into the row's bag (picked up, given, or taken off) keep their enchant and augmentation; the
	 * ones the bag had no room for are dropped (FPC-484).
	 * @param pieces the special pieces that went into the bag
	 */
	public void takeSpares(java.util.Collection<BotSpares.Spare> pieces)
	{
		if ((pieces == null) || pieces.isEmpty())
		{
			return;
		}
		pieces.forEach(_spares::add);
		_spares.prune(_items.held());
	}

	/**
	 * @return the enchant of each piece the class it plays wears, by item id (each class keeps its own: ClassRecord); of an item id worn twice (two
	 *         of one ring) one copy has it and the other is +0 (LivingGear.secondCopy)
	 */
	public Map<Integer, Integer> getEnchants()
	{
		final Map<Integer, Integer> out = new HashMap<>();
		for (String part : _enchants.split(";"))
		{
			final int colon = part.indexOf(':');
			if (colon > 0)
			{
				try
				{
					out.put(Integer.parseInt(part.substring(0, colon)), Integer.parseInt(part.substring(colon + 1)));
				}
				catch (NumberFormatException e)
				{
					// a damaged entry is dropped
				}
			}
		}
		return out;
	}

	/** @return the enchant of an item it owns (0 when not enchanted) */
	public int getEnchant(int itemId)
	{
		return getEnchants().getOrDefault(itemId, 0);
	}

	/** Sets an item's enchant (0 clears it). */
	public void setEnchant(int itemId, int level)
	{
		final Map<Integer, Integer> enchants = getEnchants();
		if (level > 0)
		{
			enchants.put(itemId, level);
		}
		else
		{
			enchants.remove(itemId);
		}
		_enchants = encodeEnchants(enchants);
	}

	/** @param enchants every worn item's enchant on the class it plays (what a live character wore) */
	public void setEnchants(Map<Integer, Integer> enchants)
	{
		_enchants = encodeEnchants(enchants);
		keepEnchants();
	}

	private static String encodeEnchants(Map<Integer, Integer> enchants)
	{
		final StringBuilder sb = new StringBuilder();
		for (Map.Entry<Integer, Integer> entry : new java.util.TreeMap<>(enchants).entrySet())
		{
			if (entry.getValue() > 0)
			{
				sb.append((sb.length() == 0) ? "" : ";").append(entry.getKey()).append(':').append(entry.getValue());
			}
		}
		return sb.toString();
	}

	/**
	 * Forgets the enchant of items it no longer wears (sold, replaced, broken). The record is per item id and stands for one copy: a second copy
	 * (bought, or a pair of rings) is +0 beside it, and when one of two copies goes the +0 one goes (the gear planner weighs the second copy at
	 * +0: LivingGear.secondCopy); a copy that breaks takes the enchant with it (ColdLife.enchantGear).
	 */
	private void keepEnchants()
	{
		if (_enchants.isEmpty())
		{
			return;
		}
		final Set<Integer> owned = new java.util.HashSet<>();
		final Map<LivingGear.Slot, Integer> worn = LivingGear.decode(_gear);
		if (worn != null)
		{
			owned.addAll(worn.values());
		}
		final Map<Integer, Integer> enchants = getEnchants();
		if (enchants.keySet().retainAll(owned))
		{
			_enchants = encodeEnchants(enchants);
		}
	}

	/** @return the travel or town step in progress (Phase 5), or null while hunting */
	public TravelLeg getLeg()
	{
		return _leg;
	}

	public void setLeg(TravelLeg leg)
	{
		_leg = leg;
	}

	/** @return the bot's recent decisions, in plain words (persisted in {@code stats_json}) */
	public DecisionLog getDecisions()
	{
		return _decisions;
	}

	/** @return how many mobs the bot has killed while simulated (fractional: kills accrue per resolve) */
	public double getKills()
	{
		return _kills;
	}

	/** @return adena earned from hunting while simulated: adena drops plus the sale value of loot */
	public long getAdenaEarned()
	{
		return _adenaEarned;
	}

	/**
	 * Adds one resolve's hunting gains to the lifetime counters. Negative values are ignored.
	 * @param kills mobs killed
	 * @param adena adena earned (drops plus loot value)
	 */
	public void addHunting(double kills, long adena)
	{
		_kills += Math.max(0.0, kills);
		_adenaEarned = Math.min(Long.MAX_VALUE / 2, _adenaEarned + Math.max(0L, adena));
	}

	/** @return when the Newbie Helper's buffs end, or 0 when it has none */
	public long getNewbieBuffUntil()
	{
		return _newbieBuffUntil;
	}

	/** @return the level it had when the Newbie Helper buffed it */
	public int getNewbieBuffLevel()
	{
		return _newbieBuffLevel;
	}

	/**
	 * @param until when the Newbie Helper's buffs end (0 = none)
	 * @param level the level it had when it was buffed
	 */
	public void setNewbieBuff(long until, int level)
	{
		_newbieBuffUntil = Math.max(0L, until);
		_newbieBuffLevel = (_newbieBuffUntil > 0L) ? Math.max(0, level) : 0;
	}

	/** @return when the buffs it took in its clan's hall end, or 0 when it has none */
	public long getHallBuffUntil()
	{
		return _hallBuffUntil;
	}

	/** @return the hall support function level it took them at */
	public int getHallBuffLevel()
	{
		return _hallBuffLevel;
	}

	/**
	 * @param until when the buffs from its clan's hall end (0 = none)
	 * @param level the hall's support function level they were taken at
	 */
	public void setHallBuff(long until, int level)
	{
		_hallBuffUntil = Math.max(0L, until);
		_hallBuffLevel = (_hallBuffUntil > 0L) ? Math.max(0, level) : 0;
	}

	/** @return the shot item its stock is of, or 0 */
	public int getShotItem()
	{
		return _shotItem;
	}

	public void setShotItem(int shotItem)
	{
		_shotItem = Math.max(0, shotItem);
	}

	/** @return the seal it chose when it joined the Dusk side (SevenSignsRules.SEAL_*), 0 when it is not a member */
	public int getSignsSeal()
	{
		return _signsSeal;
	}

	/** @return the side it is a member of ({@link SevenSignsRules#CABAL_DUSK} for a member with no side saved), {@link SevenSignsRules#CABAL_NULL} when none */
	public int getSignsCabal()
	{
		return (_signsSeal <= 0) ? SevenSignsRules.CABAL_NULL : ((_signsCabal == SevenSignsRules.CABAL_DAWN) ? SevenSignsRules.CABAL_DAWN : SevenSignsRules.CABAL_DUSK);
	}

	/** @return the Strife contest round it joined or last changed sides in */
	public int getSignsRound()
	{
		return _signsRound;
	}

	/**
	 * @param cabal the side it joins ({@link SevenSignsRules#CABAL_DAWN} or {@link SevenSignsRules#CABAL_DUSK})
	 * @param round the Strife contest round it joins in
	 */
	public void setSignsSide(int cabal, int round)
	{
		_signsCabal = cabal;
		_signsRound = Math.max(0, round);
	}

	/** @return the Seven Signs cycle it joined in */
	public int getSignsCycle()
	{
		return _signsCycle;
	}

	/** @return the seal stone score it has contributed this cycle */
	public int getSignsScore()
	{
		return _signsScore;
	}

	/** @return the Seven Signs cycle whose festival bonus it collected, 0 for none */
	public int getFestivalPaid()
	{
		return _festivalPaid;
	}

	/** @param cycle the Seven Signs cycle whose festival bonus it collected */
	public void setFestivalPaid(int cycle)
	{
		_festivalPaid = Math.max(1, cycle); // the server's cycles start at 1
	}

	/** @return the Ancient Adena its contributions are worth that it has not collected yet */
	public long getSignsOwed()
	{
		return _signsOwed;
	}

	/**
	 * @param score the score contributed this cycle
	 * @param owed the Ancient Adena not collected yet
	 */
	public void setSignsAccount(int score, long owed)
	{
		_signsScore = Math.max(0, score);
		_signsOwed = Math.max(0L, owed);
	}

	/**
	 * @param seal the seal it chose when it joined the Dusk side, 0 for none
	 * @param cycle the Seven Signs cycle it joined in
	 */
	public void setSigns(int seal, int cycle)
	{
		_signsSeal = Math.max(0, seal);
		_signsCycle = (_signsSeal > 0) ? Math.max(0, cycle) : 0;
	}

	/** @return bits of the shot recipes this bot has learned */
	public int getRecipes()
	{
		return _recipes;
	}

	public void setRecipes(int recipes)
	{
		_recipes = Math.max(0, recipes);
	}

	/** @return the recipe items of the gear this bot has learned to craft */
	public int getGearStreak()
	{
		return _gearStreak;
	}

	public int getGearCap()
	{
		return _gearCap;
	}

	public void setGearStreak(int streak, int cap)
	{
		_gearStreak = Math.max(0, streak);
		_gearCap = Math.max(0, cap);
	}

	public long getFragmentRestUntil()
	{
		return _fragmentRestUntil;
	}

	public void setFragmentRestUntil(long until)
	{
		_fragmentRestUntil = Math.max(0L, until);
	}

	public long getGearRestUntil()
	{
		return _gearRestUntil;
	}

	/** @return the player this crafter opens (or keeps) a craft shop for on request (FPC-660), 0 for none */
	public long getShopFor()
	{
		return _shopFor;
	}

	/** @return the town of that craft shop, or null */
	public String getShopTown()
	{
		return _shopTown;
	}

	/** @return on its way, when it gives up getting there; open, when the shop closes */
	public long getShopUntil()
	{
		return _shopUntil;
	}

	/** @return whether it sits in the requested craft shop now */
	public boolean isShopOpen()
	{
		return _shopOpen;
	}

	/**
	 * A player's craft shop request (FPC-660).
	 * @param playerId the player (0 clears it)
	 * @param town the shop's town
	 * @param until on its way: when it gives up; open: when the shop closes
	 * @param open whether it sits in the shop now
	 */
	public void setShop(long playerId, String town, long until, boolean open)
	{
		final boolean none = (playerId == 0L) || (town == null);
		_shopFor = none ? 0L : playerId;
		_shopTown = none ? null : town;
		_shopUntil = none ? 0L : Math.max(0L, until);
		_shopOpen = !none && open;
	}

	public void setGearRestUntil(long gearRestUntil)
	{
		_gearRestUntil = Math.max(0L, gearRestUntil);
	}

	public Set<Integer> getGearRecipes()
	{
		return _gearRecipes;
	}

	/** @param recipeItemId a gear recipe item this bot has learned */
	public synchronized void addGearRecipe(int recipeItemId)
	{
		final Set<Integer> next = new java.util.TreeSet<>(_gearRecipes);
		next.add(recipeItemId);
		_gearRecipes = Set.copyOf(next);
	}

	/** The most gift item ids a bot remembers: past this the oldest is forgotten (and sells like any other piece again). */
	public static final int MAX_GIFTS = 16;

	/** @return the item ids of the gear real players gave it, oldest first (LivingGifts) */
	public List<Integer> getGifts()
	{
		return _gifts;
	}

	/** @return whether a real player gave it this item: it never sells it */
	public boolean isGift(int itemId)
	{
		return _gifts.contains(itemId);
	}

	/** @param itemId gear a real player gave it (LivingGifts): kept, never sold */
	public synchronized void addGift(int itemId)
	{
		final List<Integer> next = new ArrayList<>(_gifts);
		next.remove(Integer.valueOf(itemId));
		next.add(itemId);
		while (next.size() > MAX_GIFTS)
		{
			next.remove(0);
		}
		_gifts = List.copyOf(next);
	}

	/** @return the shot item a Merchant carries to its shop, or 0 */
	public int getCarryItem()
	{
		return _carryItem;
	}

	/** @return how many shots it carries */
	public long getCarryCount()
	{
		return _carryCount;
	}

	/** @return the town it puts them on sale in */
	public String getCarryTown()
	{
		return _carryTown;
	}

	/**
	 * @param item the shot item
	 * @param count how many (0 for nothing)
	 * @param town where they go on sale
	 */
	public void setCarry(int item, long count, String town)
	{
		_carryItem = (count > 0L) ? item : 0;
		_carryCount = Math.max(0L, count);
		_carryTown = (count > 0L) ? town : null;
	}

	/** @return when it last finished its errands in town, or 0 */
	public long getShoppedAt()
	{
		return _shoppedAt;
	}

	public void setShoppedAt(long shoppedAt)
	{
		_shoppedAt = Math.max(0L, shoppedAt);
	}

	/** @return the hunting and fighting time its shadow weapon was worn since its last wear check (FPC-562) */
	public long getShadowMs()
	{
		return _shadowMs;
	}

	public void setShadowMs(long ms)
	{
		_shadowMs = Math.max(0L, ms);
	}

	/** Counts time it hunted or fought: a shadow weapon is put on for that only, as a player takes it off between hunts (its mana runs while it is worn). */
	public synchronized void addShadowMs(long ms)
	{
		if (ms > 0L)
		{
			_shadowMs = Math.min(Long.MAX_VALUE / 2, _shadowMs + ms);
		}
	}

	/**
	 * @return the {@code stats_json} column value: the bot's decision log, its traits and party history, plus its hunting counters once it
	 *         has any ({@code {"decisions":[...],"traits":{..},"partners":[..],"counters":{"kills":..,"adena":..}}})
	 */
	public synchronized String getStatsJson()
	{
		final Map<String, Integer> wishedDuals;
		final Map<Integer, DualWait> dualWaits;
		synchronized (this) // its writers hold the lock: the two are taken together
		{
			wishedDuals = _wishedDuals;
			dualWaits = _dualWaits;
		}
		final String decisions = _decisions.toJson();
		final StringBuilder extra = new StringBuilder();
		if (getId() > 0L)
		{
			extra.append(",\"traits\":").append(getTraits().toJson());
		}
		if (!_partners.isEmpty())
		{
			extra.append(",\"partners\":").append(_partners.toJson());
		}
		if (!_clanLife.isEmpty())
		{
			extra.append(",\"clan\":").append(_clanLife.toJson());
		}
		if (_lottoTicket != null)
		{
			extra.append(",\"lotto\":\"").append(_lottoTicket).append('"');
		}
		if (_raceTicket != null)
		{
			extra.append(",\"race\":\"").append(_raceTicket).append('"');
		}
		if (_raceTripAt > 0L)
		{
			extra.append(",\"raceTrip\":\"").append(_raceTripAt).append(_raceTripDone ? ":1" : ":0").append('"');
		}
		if (_shouts.isSeen())
		{
			extra.append(",\"shouts\":").append(_shouts.toJson());
		}
		if (!_revenge.entries(0L, Long.MAX_VALUE).isEmpty())
		{
			extra.append(",\"revenge\":").append(_revenge.toJson());
		}
		final String spareText = _spares.isEmpty() ? "" : _spares.encode(_items.held()); // only the spares it holds are saved; the list itself is not trimmed here (FPC-484)
		final String spares = spareText.isEmpty() ? "" : (",\"spares\":\"" + spareText + "\"");
		if ((_subClass != 0) || _noble || !_enchants.isEmpty() || !spares.isEmpty() || (_kills > 0.0) || (_questRun != null) || (_petRun != null) || (_sideRun != null) || (_questStall != null) || (_questSkipAt > 0L) || (_dryZone != null) || !_questsDone.isEmpty() || (_pet != null) || (_newbieBuffUntil > 0L) || (_hallBuffUntil > 0L) || (_adenaEarned > 0L) || (_shoppedAt > 0L) || (_shadowMs > 0L) || (_recipes != 0) || !_gearRecipes.isEmpty() || !_gifts.isEmpty() || (_gearRestUntil > 0L) || (_shopFor != 0L) || (_fragmentRestUntil > 0L) || (_gearStreak > 0) || (_carryCount > 0L) || (_shotItem != 0) || (_karma > 0) || (_pkKills > 0) || (_augWeapon != 0) || (_signsSeal != 0) || (_signsScore > 0) || (_signsOwed > 0L) || (_festivalPaid > 0) || (_incomeRate > 0.0) || !wishedDuals.isEmpty())
		{
			extra.append(",\"counters\":{\"kills\":" + String.format(Locale.US, "%.1f", _kills) + ",\"adena\":" + _adenaEarned + ((_karma > 0) ? (",\"karma\":" + _karma) : "") + ((_pkKills > 0) ? (",\"pk\":" + _pkKills) : "") + ((_shoppedAt > 0L) ? (",\"shoppedAt\":" + _shoppedAt) : "") + ((_shadowMs > 0L) ? (",\"shadowMs\":" + _shadowMs) : "") + ((_recipes != 0) ? (",\"recipes\":" + _recipes) : "") + (_gearRecipes.isEmpty() ? "" : (",\"gearRecipes\":" + new java.util.TreeSet<>(_gearRecipes))) + (_gifts.isEmpty() ? "" : (",\"gifts\":" + _gifts)) + ((_gearRestUntil > 0L) ? (",\"gearRest\":" + _gearRestUntil) : "") + ((_shopFor != 0L) ? (",\"shopFor\":" + _shopFor + ",\"shopTown\":\"" + _shopTown + "\",\"shopUntil\":" + _shopUntil + ",\"shopOpen\":" + _shopOpen) : "") + ((_fragmentRestUntil > 0L) ? (",\"fragmentRest\":" + _fragmentRestUntil) : "") + ((_gearStreak > 0) ? (",\"gearStreak\":" + _gearStreak + ",\"gearCap\":" + _gearCap) : "") + ((_shotItem != 0) ? (",\"shotItem\":" + _shotItem) : "") + ((_augWeapon != 0) ? (",\"augWeapon\":" + _augWeapon + ",\"augId\":" + _augId) : "") + ((_newbieBuffUntil > 0L) ? (",\"newbieUntil\":" + _newbieBuffUntil + ",\"newbieLevel\":" + _newbieBuffLevel) : "") + ((_hallBuffUntil > 0L) ? (",\"hallUntil\":" + _hallBuffUntil + ",\"hallLevel\":" + _hallBuffLevel) : "") + ((_carryCount > 0L) ? (",\"carryItem\":" + _carryItem + ",\"carryCount\":" + _carryCount + ",\"carryTown\":\"" + _carryTown + "\"") : "") + ((_questRun != null) ? (",\"questRun\":\"" + _questRun + "\"") : "") + ((_petRun != null) ? (",\"petRun\":\"" + _petRun + "\"") : "") + ((_sideRun != null) ? (",\"sideRun\":\"" + _sideRun + "\"") : "") + ((_questStall != null) ? (",\"questStall\":\"" + _questStall + "\",\"questStallMs\":" + _questStallMs) : "") + ((_questSkipAt > 0L) ? (",\"questSkipAt\":" + _questSkipAt) : "") + ((_dryZone != null) ? (",\"dryZone\":\"" + _dryZone + "\",\"dryMs\":" + _dryMs) : "") + (_questsDone.isEmpty() ? "" : (",\"questsDone\":\"" + _questsDone + "\"")) + ((_pet != null) ? (",\"pet\":\"" + _pet + "\"") : "") + ((_signsSeal != 0) ? (",\"signsSeal\":" + _signsSeal + ",\"signsCycle\":" + _signsCycle + ",\"signsCabal\":" + getSignsCabal() + ",\"signsRound\":" + _signsRound) : "") + (((_signsScore > 0) || (_signsOwed > 0L)) ? (",\"signsScore\":" + _signsScore + ",\"signsOwed\":" + _signsOwed) : "") + ((_festivalPaid > 0) ? (",\"festivalPaid\":" + _festivalPaid) : "") + ((_incomeRate > 0.0) ? (",\"incomeRate\":" + String.format(Locale.US, "%.1f", _incomeRate)) : "") + wishedDualsJson(wishedDuals, dualWaits)+ ((_subClass != 0) ? (",\"subClass\":" + _subClass + ",\"onSub\":" + _onSub + ",\"otherClass\":\"" + _otherClass + "\"" + ((_classSince > 0L) ? (",\"classSince\":" + _classSince) : "") + ((_otherAugWeapon != 0) ? (",\"otherAugWeapon\":" + _otherAugWeapon + ",\"otherAugId\":" + _otherAugId) : "") + (_otherHennas.isEmpty() ? "" : (",\"otherHennas\":\"" + _otherHennas + "\""))) : "") + (_noble ? ",\"noble\":true" : "") + (_enchants.isEmpty() ? "" : (",\"enchants\":\"" + _enchants + "\"")) + spares + "}");
		}
		return (extra.length() == 0) ? decisions : (decisions.substring(0, decisions.length() - 1) + extra + "}");
	}

	/** @return the wished duals and their waits out of stock as counters fields ({@code ,"wishedDuals":{"order":61},"dualWaits":{"61":{..}}}), empty for none */
	private static String wishedDualsJson(Map<String, Integer> wishedDuals, Map<Integer, DualWait> dualWaits)
	{
		if (wishedDuals.isEmpty())
		{
			return "";
		}
		final StringBuilder json = new StringBuilder(",\"wishedDuals\":{");
		for (Map.Entry<String, Integer> entry : new java.util.TreeMap<>(wishedDuals).entrySet())
		{
			json.append((json.charAt(json.length() - 1) == '{') ? "" : ",").append('"').append(entry.getKey()).append("\":").append(entry.getValue());
		}
		json.append('}');
		if (!dualWaits.isEmpty())
		{
			json.append(",\"dualWaits\":{");
			for (Map.Entry<Integer, DualWait> entry : new java.util.TreeMap<>(dualWaits).entrySet())
			{
				final DualWait wait = entry.getValue();
				json.append((json.charAt(json.length() - 1) == '{') ? "" : ",").append('"').append(entry.getKey()).append("\":{\"town\":\"").append(wait.town()).append("\",\"waited\":").append(wait.waitedMs()).append(",\"at\":").append(wait.lastLookMs()).append('}');
			}
			json.append('}');
		}
		return json.toString();
	}

	/**
	 * Loads the {@code stats_json} column value. Unreadable content is ignored so it never blocks loading the bot.
	 * @param statsJson the stored value
	 */
	public void setStatsJson(String statsJson)
	{
		_decisions.loadJson(statsJson);
		_kills = 0.0;
		_adenaEarned = 0L;
		_shoppedAt = 0L;
		_shadowMs = 0L;
		_recipes = 0;
		_gearRecipes = Set.of();
		_gifts = List.of();
		_gearRestUntil = 0L;
		_shopFor = 0L;
		_shopTown = null;
		_shopUntil = 0L;
		_shopOpen = false;
		_fragmentRestUntil = 0L;
		_gearStreak = 0;
		_gearCap = 0;
		_shotItem = 0;
		_karma = 0;
		_pkKills = 0;
		_augWeapon = 0;
		_augId = 0;
		_otherAugWeapon = 0;
		_otherAugId = 0;
		_otherHennas = "";
		_newbieBuffUntil = 0L;
		_newbieBuffLevel = 0;
		_hallBuffUntil = 0L;
		_hallBuffLevel = 0;
		_petRun = null;
		_sideRun = null;
		_questsDone = "";
		_pet = null;
		setSigns(0, 0);
		setSignsSide(0, 0);
		setSignsAccount(0, 0L);
		_festivalPaid = 0;
		_incomeRate = 0.0;
		_wishedDuals = Map.of();
		_dualWaits = Map.of();
		_subClass = 0;
		_onSub = false;
		_noble = false;
		_otherClass = null;
		_enchants = "";
		_spares.clear();
		_classSince = 0L;
		setCarry(0, 0L, null);
		_traits = null;
		_partners.clear();
		_clanLife.clear();
		_shouts.loadJson(null);
		_revenge.clear();
		_lottoTicket = null;
		_raceTicket = null;
		_raceTripAt = 0L;
		_raceTripDone = false;
		if ((statsJson == null) || statsJson.isBlank())
		{
			return;
		}
		try
		{
			final Object parsed = Json.parse(statsJson);
			if (parsed instanceof Map<?, ?> root)
			{
				_traits = BotTraits.fromJson(root.get("traits"), getId()); // null when missing: rolled again from the id, the same traits
				_partners.loadJson(root.get("partners"));
				_clanLife.loadJson(root.get("clan"));
				_shouts.loadJson(root.get("shouts"));
				_revenge.loadJson(root.get("revenge"));
				_lottoTicket = (root.get("lotto") instanceof String lotto) && (BotLottery.parse(lotto) != null) ? lotto : null;
				_raceTicket = (root.get("race") instanceof String race) && (BotRace.parse(race) != null) ? race : null;
				if (root.get("raceTrip") instanceof String trip)
				{
					final String[] f = trip.split(":");
					try
					{
						_raceTripAt = (f.length == 2) ? Long.parseLong(f[0]) : 0L;
						_raceTripDone = (f.length == 2) && "1".equals(f[1]);
					}
					catch (NumberFormatException e)
					{
						_raceTripAt = 0L; // damaged: no cooldown
					}
				}
			}
			if ((parsed instanceof Map<?, ?> root) && (root.get("counters") instanceof Map<?, ?> counters))
			{
				if (counters.get("kills") instanceof Number kills)
				{
					_kills = Math.max(0.0, kills.doubleValue());
				}
				// An older row may still carry an "exp" counter; it is no longer kept and drops on the next write.
				if (counters.get("adena") instanceof Number adena)
				{
					_adenaEarned = Math.max(0L, adena.longValue());
				}
				if (counters.get("shoppedAt") instanceof Number shoppedAt)
				{
					_shoppedAt = Math.max(0L, shoppedAt.longValue());
				}
				if (counters.get("shadowMs") instanceof Number shadowMs)
				{
					_shadowMs = Math.max(0L, shadowMs.longValue());
				}
				if (counters.get("karma") instanceof Number karma)
				{
					_karma = Math.max(0, karma.intValue());
				}
				if (counters.get("pk") instanceof Number pk)
				{
					_pkKills = Math.max(0, pk.intValue());
				}
				if (counters.get("shotItem") instanceof Number shotItem)
				{
					_shotItem = Math.max(0, shotItem.intValue());
				}
				if ((counters.get("augWeapon") instanceof Number augWeapon) && (counters.get("augId") instanceof Number augId))
				{
					setAugment(augWeapon.intValue(), augId.intValue());
				}
				if ((counters.get("newbieUntil") instanceof Number until) && (counters.get("newbieLevel") instanceof Number level))
				{
					setNewbieBuff(until.longValue(), level.intValue());
				}
				if ((counters.get("signsSeal") instanceof Number seal) && (counters.get("signsCycle") instanceof Number cycle))
				{
					setSigns(seal.intValue(), cycle.intValue());
					setSignsSide((counters.get("signsCabal") instanceof Number cabal) ? cabal.intValue() : 0, (counters.get("signsRound") instanceof Number round) ? round.intValue() : 0);
				}
				setSignsAccount((counters.get("signsScore") instanceof Number score) ? score.intValue() : 0, (counters.get("signsOwed") instanceof Number owed) ? owed.longValue() : 0L);
				_festivalPaid = (counters.get("festivalPaid") instanceof Number paid) ? Math.max(0, paid.intValue()) : 0;
				setIncomeRate((counters.get("incomeRate") instanceof Number income) ? income.doubleValue() : 0.0); // none on an older row: it falls back until it hunts cold
				if (counters.get("wishedDuals") instanceof Map<?, ?> duals) // none on an older row: its wishes are worked out again on the next look
				{
					for (Map.Entry<?, ?> entry : duals.entrySet())
					{
						if ((entry.getKey() instanceof String kind) && (entry.getValue() instanceof Number dual))
						{
							setWishedDual(kind, dual.intValue());
						}
					}
				}
				if (counters.get("dualWaits") instanceof Map<?, ?> waits) // none on an older row (one with the old dualOutSince start time too): the wait starts again on the next look
				{
					for (Map.Entry<?, ?> entry : waits.entrySet())
					{
						if ((entry.getKey() instanceof String dual) && dual.matches("\\d{1,9}") && (entry.getValue() instanceof Map<?, ?> wait) && (wait.get("town") instanceof String town) && (wait.get("waited") instanceof Number waited) && (wait.get("at") instanceof Number at))
						{
							setDualWait(Integer.parseInt(dual), new DualWait(town, Math.max(0L, waited.longValue()), at.longValue()));
						}
					}
				}
				if ((counters.get("hallUntil") instanceof Number until) && (counters.get("hallLevel") instanceof Number level))
				{
					setHallBuff(until.longValue(), level.intValue());
				}
				if (counters.get("recipes") instanceof Number recipes)
				{
					_recipes = Math.max(0, recipes.intValue());
				}
				if ((counters.get("gearStreak") instanceof Number streak) && (counters.get("gearCap") instanceof Number cap))
				{
					setGearStreak(streak.intValue(), cap.intValue());
				}
				if (counters.get("gearRest") instanceof Number rest)
				{
					_gearRestUntil = Math.max(0L, rest.longValue());
				}
				if ((counters.get("shopFor") instanceof Number shopFor) && (counters.get("shopTown") instanceof String shopTown) && (counters.get("shopUntil") instanceof Number shopUntil))
				{
					setShop(shopFor.longValue(), shopTown, shopUntil.longValue(), Boolean.TRUE.equals(counters.get("shopOpen")));
				}
				if (counters.get("fragmentRest") instanceof Number fragmentRest)
				{
					_fragmentRestUntil = Math.max(0L, fragmentRest.longValue());
				}
				if (counters.get("gearRecipes") instanceof java.util.List<?> list)
				{
					final Set<Integer> learned = new java.util.TreeSet<>();
					for (Object entry : list)
					{
						if (entry instanceof Number number)
						{
							learned.add(number.intValue());
						}
					}
					_gearRecipes = Set.copyOf(learned);
				}
				if (counters.get("gifts") instanceof java.util.List<?> list)
				{
					final List<Integer> gifts = new ArrayList<>();
					for (Object entry : list)
					{
						if ((entry instanceof Number number) && !gifts.contains(number.intValue()))
						{
							gifts.add(number.intValue());
						}
					}
					_gifts = List.copyOf(gifts.subList(Math.max(0, gifts.size() - MAX_GIFTS), gifts.size()));
				}
				if (counters.get("questRun") instanceof String run)
				{
					_questRun = run;
				}
				if ((counters.get("subClass") instanceof Number sub) && (counters.get("otherClass") instanceof String other) && (ClassRecord.decode(other) != null))
				{
					_subClass = sub.intValue();
					_onSub = Boolean.TRUE.equals(counters.get("onSub"));
					_otherClass = other;
					_classSince = (counters.get("classSince") instanceof Number since) ? Math.max(0L, since.longValue()) : 0L;
					if ((counters.get("otherAugWeapon") instanceof Number otherWeapon) && (counters.get("otherAugId") instanceof Number otherId) && (otherId.intValue() != 0))
					{
						_otherAugWeapon = Math.max(0, otherWeapon.intValue());
						_otherAugId = (_otherAugWeapon != 0) ? otherId.intValue() : 0;
					}
					_otherHennas = (counters.get("otherHennas") instanceof String otherHennas) ? otherHennas : "";
				}
				_noble = Boolean.TRUE.equals(counters.get("noble"));
				if (counters.get("enchants") instanceof String enchants)
				{
					_enchants = enchants;
				}
				if (counters.get("spares") instanceof String spares)
				{
					_spares.decode(spares);
				}
				if (counters.get("petRun") instanceof String petRun)
				{
					_petRun = petRun;
				}
				if (counters.get("sideRun") instanceof String sideRun)
				{
					_sideRun = sideRun;
				}
				if (counters.get("questStall") instanceof String stall)
				{
					_questStall = stall;
					_questStallMs = (counters.get("questStallMs") instanceof Number stallMs) ? Math.max(0L, stallMs.longValue()) : 0L;
				}
				if (counters.get("questSkipAt") instanceof Number skipAt)
				{
					_questSkipAt = Math.max(0L, skipAt.longValue());
				}
				if (counters.get("dryZone") instanceof String dry)
				{
					_dryZone = dry;
					_dryMs = (counters.get("dryMs") instanceof Number dryMs) ? Math.max(0L, dryMs.longValue()) : 0L;
				}
				if (counters.get("questsDone") instanceof String done)
				{
					_questsDone = done;
				}
				if (counters.get("pet") instanceof String pet)
				{
					_pet = pet;
				}
				if ((counters.get("carryItem") instanceof Number item) && (counters.get("carryCount") instanceof Number count) && (counters.get("carryTown") instanceof String town))
				{
					setCarry(item.intValue(), count.longValue(), town);
				}
			}
		}
		catch (Json.JsonException e)
		{
			// unreadable counters start again from zero; the bot itself still loads
		}
	}

	/** @return its personality, rolled from its id the first time (and then saved with it) */
	public BotTraits getTraits()
	{
		BotTraits traits = _traits;
		if (traits == null)
		{
			traits = BotTraits.roll(getId());
			if (getId() > 0L)
			{
				_traits = traits; // a bot without a row id yet is rolled again once it has one
			}
		}
		return traits;
	}

	/** @param traits its personality (null to roll it again from its id) */
	public void setTraits(BotTraits traits)
	{
		_traits = traits;
	}

	/** @return who it partied with */
	/** @return its life in clans (when it joined, what it left, its mood), saved with it */
	public ClanLife getClanLife()
	{
		return _clanLife;
	}

	public PartyHistory getPartners()
	{
		return _partners;
	}

	/** @return its lottery ticket (see BotLottery.parse), or null when it holds none */
	public String getLottoTicket()
	{
		return _lottoTicket;
	}

	/** @param ticket its lottery ticket, or null once claimed */
	public void setLottoTicket(String ticket)
	{
		_lottoTicket = ticket;
	}

	/** @return its Monster Race ticket (see BotRace.parse), or null when it holds none */
	public String getRaceTicket()
	{
		return _raceTicket;
	}

	/** @param ticket its Monster Race ticket, or null once paid */
	public void setRaceTicket(String ticket)
	{
		_raceTicket = ticket;
	}

	/** @return when its last Monster Race trip began (sim time), 0 when it never went */
	public long getRaceTripAt()
	{
		return _raceTripAt;
	}

	/** @return whether that trip paid a ticket or bought one */
	public boolean isRaceTripDone()
	{
		return _raceTripDone;
	}

	/** @param at when the trip began @param done whether it paid or bought something */
	public void setRaceTrip(long at, boolean done)
	{
		_raceTripAt = at;
		_raceTripDone = done;
	}

	/** @param back whether it has just ridden back from the track */
	public void setRaceBack(boolean back)
	{
		_raceBack = back;
	}

	/** @return whether it has just ridden back from the track; reading clears it, so one town visit skips the gambling */
	public boolean takeRaceBack()
	{
		final boolean back = _raceBack;
		_raceBack = false;
		return back;
	}

	/** @return what it last shouted about and its shout cooldowns, saved with it */
	public ShoutLog getShouts()
	{
		return _shouts;
	}

	/** @return who killed it and whom it waits for */
	public Revenge getRevenge()
	{
		return _revenge;
	}

	/** @return what it remembers about the real players it dealt with (FPC-407), saved in its row */
	public Relationships getRelationships()
	{
		return _relationships;
	}

	/**
	 * Loads the {@code relationships} column value. Unreadable content is ignored (the bot starts remembering nobody) so it
	 * never blocks loading the bot.
	 * @param json the stored value, or null
	 */
	public void loadRelationships(String json)
	{
		Object parsed = null;
		if ((json != null) && !json.isBlank())
		{
			try
			{
				parsed = Json.parse(json);
			}
			catch (Exception e)
			{
				parsed = null;
			}
		}
		_relationships.loadJson(parsed);
	}

	/** @return its real clan's id, 0 for none */
	public long getClanId()
	{
		return _clanId;
	}

	/** @param clanId its real clan's id, 0 for none */
	public void setClanId(long clanId)
	{
		_clanId = clanId;
	}
}
