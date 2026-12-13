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
package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.custom.AutoPlayConfig;
import org.l2jmobius.gameserver.managers.PhantomFightRules;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.WorldRegion;
import org.l2jmobius.gameserver.managers.PhantomServitorRules;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.listeners.AbstractEventListener;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.gameserver.model.skill.AbnormalType;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.holders.SkillHolder;
import org.l2jmobius.gameserver.model.stats.Formulas;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.model.actor.enums.npc.DropType;

/**
 * Cold bot sim 4.0, step 3: the fight loop. A cold bot spends its span's time fight by fight, each fight a real free
 * monster near it, picked the way the hot hunter picks (PhantomManager.nearestFreeMonster: the level window and home
 * radius of PhantomFightRules.livingFit, of the 8 nearest the one that drags in the fewest aggressive joiners, never one
 * whose fight would cost more than its current HP allows, PhantomManager.outmatchedBy), plus what a cold bot cannot see
 * (3.0's LiveGround: a monster in combat, with a target or an attack intent, a raid or minion group, one a script reacts
 * to, or one within 3,000 of a real player is left alone). The fight is settled from the bot's matchup table with the
 * live monster's own numbers: its joiners (clan help in range, aggressive ones in aggro range) are fought in turn while the
 * rest keep hitting, the death roll reads the fight's spread against the HP the bot starts with, and a survived fight kills
 * every monster in it for real (no reward from the server, its own respawn starts; above speed 1 the kill is kept in ColdWorld's sim-time ledger instead and the monster is back when the stock server would respawn it) and rolls their real drops and the
 * server's exp. Then the hot bot's after-kill pause, and a rest when it is low. Nothing is played out hit by hit.
 * A rest walks to the spot's rest point first (ColdGround); a pack verdict pulls the free monsters within grab range of the
 * prey and fights them together (ColdMatchup.pack).
 * shortcut: the walk is to where the monster stands from where the bot last fought (no path, as the step 1 reachability
 * check stands in for it); a pulled pack is fought as the prey's own type, whatever its members are; a span's reagent use
 * is not cut short when the bag runs out mid-span (what it used is taken out, as much as it has, at the span's end).
 */
public final class ColdLoop
{
	private static final Logger LOGGER = Logger.getLogger(ColdLoop.class.getName());

	/**
	 * Why a span's searches found nothing to fight (FPC-481): for each pick that came back empty, the live monsters near the
	 * bot and why each was passed over. Kept per thread while a caller has it started ({@link #startTally}), so the
	 * decision log can say why a hunt in a zone killed nothing.
	 */
	public static final class PickTally
	{
		static final int TAKEN = 1;
		static final int RAID_OR_GROUP = 2;
		static final int BUSY = 3;
		static final int SCRIPTED = 4;
		static final int PLAYER_NEAR = 5;
		static final int FAR = 6;
		static final int HEIGHT = 7;
		static final int FORBIDDEN = 8;
		static final int OUT_OF_LEVEL = 9;
		static final int OUTMATCHED = 10;
		static final int SEEN = 11;
		static final int REASONS = 12;
		private static final String[] WORDS =
		{
			null,
			"already fought or given up on by it",
			"raid or group monsters",
			"already fighting",
			"scripted on death",
			"near a real player",
			"beyond its search radius", // only seen in the wider ring the search looks over: not a pathing failure (FPC-513)
			"too far above or below",
			"not a target for bots",
			"more than 5 levels above it",
			"too strong for it"
		};

		private final long[] _counts = new long[REASONS];
		private int _empty;

		void empty(int[] seen)
		{
			_empty++;
			for (int i = 0; i < REASONS; i++)
			{
				_counts[i] += seen[i];
			}
		}

		/** @return how many searches came back empty */
		public int emptySearches()
		{
			return _empty;
		}

		/**
		 * @return whether its empty searches were mostly about other bots (FPC-518): of the monsters in its reach, the commonest reason it
		 *         passed one over was that another bot had it (taken or already fighting)
		 */
		public boolean mostlyTaken()
		{
			if (_empty <= 0)
			{
				return false;
			}
			final long others = _counts[TAKEN] + _counts[BUSY];
			for (int i = 1; i < SEEN; i++)
			{
				if ((i != TAKEN) && (i != BUSY) && (i != FAR) && (i != HEIGHT) && (_counts[i] > others))
				{
					return false;
				}
			}
			return others > 0;
		}

		/** @return the empty searches in plain words: the monsters it saw on average and why it passed them over, the commonest reasons first */
		public String describe()
		{
			if (_empty <= 0)
			{
				return "";
			}
			final StringBuilder sb = new StringBuilder();
			sb.append(_empty).append((_empty == 1) ? " search" : " searches").append(" found nothing to fight: ");
			final long seenEach = Math.round(_counts[SEEN] / (double) _empty);
			if (seenEach <= 0)
			{
				return sb.append("no live monster near it").toString();
			}
			sb.append("about ").append(seenEach).append(" live monsters near it each time");
			final List<Integer> order = new ArrayList<>();
			for (int i = 1; i < SEEN; i++)
			{
				if (_counts[i] > 0)
				{
					order.add(i);
				}
			}
			order.sort((a, b) -> Long.compare(_counts[b], _counts[a]));
			final List<String> parts = new ArrayList<>();
			for (int i : order)
			{
				parts.add(Math.max(1, Math.round(_counts[i] / (double) _empty)) + " " + WORDS[i]);
			}
			if (!parts.isEmpty())
			{
				sb.append(", passed over as ").append(String.join(", ", parts));
			}
			return sb.toString();
		}
	}

	private static final ThreadLocal<PickTally> TALLY = new ThreadLocal<>();

	/** Starts counting this thread's empty searches (FPC-481) until {@link #endTally}. */
	public static void startTally()
	{
		TALLY.set(new PickTally());
	}

	/** @return this thread's count since {@link #startTally}, or null when none was started; counting stops */
	public static PickTally endTally()
	{
		final PickTally tally = TALLY.get();
		TALLY.remove();
		return tally;
	}

	/** PhantomManager.AGGRO_CANDIDATES: of the nearest this many are weighed by the joiners they pull. */
	private static final int CANDIDATES = 8;
	/** The height a hunter does not climb for a monster (PhantomManager.nearestFreeMonster). */
	private static final int HEIGHT_LIMIT = 800;
	/** 3.0's LiveGround: a cold bot leaves alone a monster this close to a real player. */
	private static final int PLAYER_RANGE = 3000;
	/** PhantomManager.POST_KILL_DELAY_MIN/MAX, LOOT_WALK_MAX. */
	static final long PAUSE_MIN = 1200;
	static final long PAUSE_MAX = 3200;
	private static final long LOOT_MAX = 20000;
	/** PhantomManager.ROAM_MIN_DISTANCE / ROAM_RADIUS: with nothing in reach the hunter roams around its spot. */
	static final int ROAM_MIN = 400;
	static final int ROAM_MAX = 1200;
	/** PhantomManager.LIVING_REST_SIT_PERCENT / LIVING_REST_MP_SIT_PERCENT / REST_STAND_PERCENT / REST_MP_STAND_PERCENT. */
	static final int SIT_HP = 50;
	/** PhantomManager.REST_POINT_ARRIVE: this close to its rest point it has arrived. */
	static final int REST_POINT_ARRIVE = 150;
	static final int SIT_MP = 50;
	static final int STAND_HP = 85;
	static final int STAND_MP = 100;
	/** The server's regen multipliers (Formulas.calcHpRegen): x1.1 standing, x1.5 sitting, x0.7 running, per 3 s. */
	static final double SIT_OVER_STAND = 1.5 / 1.1;
	static final double RUN_OVER_STAND = 0.7 / 1.1;
	static final double REGEN_TICK_S = 3;

	/**
	 * Where and how the bot starts the span.
	 * @param level its level
	 * @param x where it stands
	 * @param y where it stands
	 * @param z where it stands
	 * @param homeX its spot
	 * @param homeY its spot
	 * @param homeZ its spot
	 * @param hp the HP it carries
	 * @param mp the MP it carries
	 * @param potionItem the potion it drinks (the first kind it carries, in id order; 0 for none)
	 * @param potions how many of that kind
	 * @param shots the shots it carries (soulshots or spiritshots, whichever it fires)
	 * @param spoiler whether it spoils (its class does)
	 * @param crystals the crystals its servitor's upkeep and summons take, that it carries (a summoner without them fights alone)
	 * @param noPet its verdict says its servitor does not pay at this spot
	 * @param rest its spot's rest point (ColdGround), or null to rest where it stands
	 * @param pack its pack verdict at this spot: the monsters its pull gathers (1: it fights what comes)
	 * @param prefer the monster types it hunts first when any is in reach (a class quest's hunt), empty for none
	 */
	public record Start(int level, int x, int y, int z, int homeX, int homeY, int homeZ, double hp, double mp, int potionItem, long potions, long shots, boolean spoiler, long crystals, boolean noPet, ZoneCatalog.Point rest, int pack, Set<Integer> prefer)
	{
		/** A start with no preferred monsters. */
		public Start(int level, int x, int y, int z, int homeX, int homeY, int homeZ, double hp, double mp, int potionItem, long potions, long shots, boolean spoiler, long crystals, boolean noPet, ZoneCatalog.Point rest, int pack)
		{
			this(level, x, y, z, homeX, homeY, homeZ, hp, mp, potionItem, potions, shots, spoiler, crystals, noPet, rest, pack, Set.of());
		}

		/** A start that fights what comes (no pack pulled). */
		public Start(int level, int x, int y, int z, int homeX, int homeY, int homeZ, double hp, double mp, int potionItem, long potions, long shots, boolean spoiler, long crystals, boolean noPet, ZoneCatalog.Point rest)
		{
			this(level, x, y, z, homeX, homeY, homeZ, hp, mp, potionItem, potions, shots, spoiler, crystals, noPet, rest, 1);
		}

		/** A start with no rest point: it rests where it stands. */
		public Start(int level, int x, int y, int z, int homeX, int homeY, int homeZ, double hp, double mp, int potionItem, long potions, long shots, boolean spoiler, long crystals, boolean noPet)
		{
			this(level, x, y, z, homeX, homeY, homeZ, hp, mp, potionItem, potions, shots, spoiler, crystals, noPet, null, 1);
		}
	}

	/**
	 * What the span did.
	 * @param kills monsters killed, by type
	 * @param exp experience earned (the server's level gap rules and the bot's own rate stats)
	 * @param sp SP earned
	 * @param drops items rolled from the kills' real drop lists (adena included, item 57)
	 * @param died whether a fight killed it (the span ends there)
	 * @param potions potions drunk
	 * @param shots shots fired
	 * @param hp the HP it ends with
	 * @param mp the MP it ends with
	 * @param x where it ends
	 * @param y where it ends
	 * @param z where it ends
	 * @param fightMs time spent fighting
	 * @param restMs time spent sitting
	 * @param walkMs time spent walking to monsters and loot, and pausing after kills
	 * @param searchMs time spent roaming with nothing in reach
	 * @param dry whether most of the span went on searching (the spot ran dry)
	 * @param crystalItem the crystal its servitor took (0 for none)
	 * @param crystals how many of them it used (upkeep and summons)
	 * @param potionsWanted times its fights reached for a potion, with or without one in the bag (its stock follows it, 3.0)
	 * @param items the items its skills consumed (reagents per cast; crystals and reagents of the self buffs and cubics it kept up), by item id
	 * @param state the charges, self buffs and servitor it carries at the end (ColdRotation.steadyState of its last fight; NONE when it fought none)
	 * @param revives in a party: each time a member raised it, the experience percent the raise gave back
	 */
	public record Result(Map<Integer, Integer> kills, double exp, double sp, Map<Integer, Long> drops, boolean died, long potions, long shots, double hp, double mp, int x, int y, int z, long fightMs, long restMs, long walkMs, long searchMs, boolean dry, int crystalItem, long crystals, long potionsWanted, Map<Integer, Double> items, CarriedState state, List<Double> revives)
	{
		/** A span with no raise (solo). */
		public Result(Map<Integer, Integer> kills, double exp, double sp, Map<Integer, Long> drops, boolean died, long potions, long shots, double hp, double mp, int x, int y, int z, long fightMs, long restMs, long walkMs, long searchMs, boolean dry, int crystalItem, long crystals, long potionsWanted, Map<Integer, Double> items, CarriedState state)
		{
			this(kills, exp, sp, drops, died, potions, shots, hp, mp, x, y, z, fightMs, restMs, walkMs, searchMs, dry, crystalItem, crystals, potionsWanted, items, state, List.of());
		}

		/** @return how many monsters it killed */
		public int killCount()
		{
			return kills.values().stream().mapToInt(Integer::intValue).sum();
		}
	}

	private ColdLoop()
	{
	}

	/**
	 * Spends a span's time fight by fight. Resolver thread; it reads the live world and kills real monsters.
	 * @param table the bot's matchup table (its body)
	 * @param start where and how it starts
	 * @param budgetMs the span's time
	 * @param realKills whether its zone kills real monsters (the per-zone setting); without, nothing is killed or picked
	 * @param rng the random source
	 * @return what it did
	 */
	public static Result hunt(ColdMatchup table, Start start, long budgetMs, boolean realKills, Random rng)
	{
		return hunt(table, start, budgetMs, realKills, rng, null, null);
	}

	/**
	 * The tables a hunter fights from once the shots it started with are spent mid-span: its body with no shots charged.
	 * @param base its table with no shots
	 * @param herbed that table with buff herbs on (null to leave buff herbs unused once out of shots)
	 */
	public record Unshot(java.util.function.Supplier<ColdMatchup> base, Function<List<Skill>, ColdMatchup> herbed)
	{
	}

	/** As {@link #hunt(ColdMatchup, Start, long, boolean, Random, Function, Unshot)}, its shots lasting the whole span. */
	public static Result hunt(ColdMatchup base, Start start, long budgetMs, boolean realKills, Random rng, Function<List<Skill>, ColdMatchup> herbed)
	{
		return hunt(base, start, budgetMs, realKills, rng, herbed, null);
	}

	/**
	 * As {@link #hunt(ColdMatchup, Start, long, boolean, Random)}, with the buff herbs its kills drop: each lasts its
	 * abnormal time of hunt time, and while any is on, fights are settled from the table of its body with them on.
	 * @param base the bot's matchup table (its body)
	 * @param start where and how it starts
	 * @param budgetMs the span's time
	 * @param realKills whether its zone kills real monsters
	 * @param rng the random source
	 * @param herbed its table with these herb buffs on its body (the base table when none of them matter to it); null to leave buff herbs unused
	 * @param unshot its tables with no shots charged, fought from once the shots it started with are spent (at a fight's end); null to keep the start's
	 * @return what it did
	 */
	public static Result hunt(ColdMatchup base, Start start, long budgetMs, boolean realKills, Random rng, Function<List<Skill>, ColdMatchup> herbed, Unshot unshot)
	{
		ColdWorld.sweep(rng); // above speed 1: the monsters whose respawn time has come are back before this bot looks
		DRY_WHY.remove(); // FPC-470: a reason left by a span nobody read (a clan quest's) never reaches another bot
		boolean charged = (unshot != null) && (start.shots() > 0); // fighting from a table with shots it may run out of
		ColdMatchup table = base;
		Player body = table.body();
		double maxHp = body.getMaxHp();
		double maxMp = body.getMaxMp();
		double runSpeed = Math.max(1, body.getRunSpeed());
		double hpRegen = Formulas.calcHpRegen(body) / REGEN_TICK_S; // a second, standing
		double mpRegen = Formulas.calcMpRegen(body) / REGEN_TICK_S;
		double lifeHp = ColdCubics.lifeRegen(body); // HP a second its Life Cubic gives (0 for none)
		final Map<AbnormalType, Skill> herbOn = new HashMap<>(); // the buff herbs on it, one per abnormal type as the server keeps them
		final Map<AbnormalType, Long> herbUntil = new HashMap<>(); // when each runs out, in hunt time
		// shortcut: herbs still on when the span ends lapse (not carried to the next span or a hot handoff); carry them in CarriedState if spans get short.
		List<Skill> herbSet = List.of(); // the herbs its current table has on
		final boolean mage = body.isMageClass();
		final boolean ownPet = ColdBody.petOf(body) != null; // a bot's wolf or hatchling, out in every fight (it needs no crystals)
		final Map<Integer, Integer> kills = new HashMap<>();
		final Map<Integer, Long> drops = new HashMap<>();
		double hp = Math.min(maxHp, start.hp());
		double mp = Math.min(maxMp, start.mp());
		double exp = 0;
		double sp = 0;
		long potions = start.potions();
		long shots = start.shots();
		double x = start.x();
		double y = start.y();
		final int z = start.z();
		long spent = 0;
		long fightMs = 0;
		long restMs = 0;
		long walkMs = 0;
		long searchMs = 0;
		boolean died = false;
		final Set<Integer> taken = new HashSet<>();
		double crystals = start.crystals();
		int crystalItem = 0;
		double upkeepMp = 0; // self buffs kept up across fights: their recast MP a millisecond and share of the time (ColdRotation.fight)
		double upkeepShare = 0;
		Map<Integer, Double> upkeepItems = Map.of();
		final Map<Integer, Double> items = new HashMap<>();
		double cubicDrawn = 0;
		ColdRotation.Fight last = null;
		long upkept = 0;
		long wanted = 0;
		boolean restForMp = false; // a known fight it can win only on more MP: it sits for it first
		while (!died && (spent < budgetMs) && realKills)
		{
			final double life = (!start.noPet() && (crystals >= 1)) ? lifeHp : 0; // its Life Cubic heals out of a fight too, while it has the crystals to keep it
			// The self buffs' recasts over the time since the last charge, fighting or not.
			if (spent > upkept)
			{
				final long since = spent - upkept;
				mp = Math.max(0, mp - (upkeepMp * since));
				for (Map.Entry<Integer, Double> item : upkeepItems.entrySet())
				{
					items.merge(item.getKey(), item.getValue() * since, Double::sum);
					if (PhantomServitorRules.isCrystal(item.getKey()))
					{
						final double drawn = Math.min(crystals, item.getValue() * since); // its cubics' crystals come from the same bag
						crystals -= drawn;
						cubicDrawn += drawn; // reported with the items, not with the servitor's crystals
					}
				}
				final long recast = Math.round(since * upkeepShare);
				walkMs += recast;
				spent += recast;
				upkept = spent;
				if (spent >= budgetMs)
				{
					break; // the recasts used up the span: no rest or fight past its end
				}
			}

			// Rest the way hot bots rest: low HP or MP at a quiet moment, until 85% HP and full MP.
			if (restForMp || ((hp * 100) < (SIT_HP * maxHp)) || ((mp * 100) < (SIT_MP * maxMp)))
			{
				restForMp = false;
				// It walks to its spot's rest point first (the walk back is the next pick's walk from there).
				if ((start.rest() != null) && (Math.hypot(start.rest().x() - x, start.rest().y() - y) > REST_POINT_ARRIVE))
				{
					final long fullWalk = Math.round((Math.hypot(start.rest().x() - x, start.rest().y() - y) / runSpeed) * 1000);
					final long toRest = Math.max(0L, Math.min(budgetMs - spent, fullWalk));
					hp = Math.min(maxHp, hp + (((hpRegen * RUN_OVER_STAND) + life) * (toRest / 1000.0)));
					mp = Math.min(maxMp, mp + (mpRegen * RUN_OVER_STAND * (toRest / 1000.0)));
					if (toRest < fullWalk)
					{
						// The span ends on the way: it stops where the time ran out, not at the rest point.
						final double part = (fullWalk > 0) ? ((double) toRest / fullWalk) : 1.0;
						x += (start.rest().x() - x) * part;
						y += (start.rest().y() - y) * part;
					}
					else
					{
						x = start.rest().x();
						y = start.rest().y();
					}
					walkMs += toRest;
					spent += toRest; // then it sits there, as the hot bot does once it set off
				}
				final double hpS = (hpRegen > 0) ? Math.max(0, ((STAND_HP / 100.0) * maxHp) - hp) / (((hpRegen * SIT_OVER_STAND) + life)) : 0;
				final double net = (mpRegen * SIT_OVER_STAND) - (upkeepMp * 1000); // its kept buffs' recasts drain it while it sits too
				final double sitMpRegen = (net > 0) ? net : (mpRegen * SIT_OVER_STAND); // recasts it cannot pay sitting are left to lapse
				final double mpS = (sitMpRegen > 0) ? Math.max(0, ((STAND_MP / 100.0) * maxMp) - mp) / sitMpRegen : 0;
				final long sit = Math.max(0L, Math.min(budgetMs - spent, Math.round(Math.max(hpS, mpS) * 1000)));
				hp = Math.min(maxHp, hp + (((hpRegen * SIT_OVER_STAND) + life) * (sit / 1000.0)));
				mp = Math.min(maxMp, mp + (mpRegen * SIT_OVER_STAND * (sit / 1000.0)));
				restMs += sit;
				spent += sit;
				continue;
			}

			// Out of shots: from here on it fights uncharged, as the hot hunter does with an empty shot stack.
			if (charged && (shots <= 0))
			{
				charged = false;
				final ColdMatchup dry = unshot.base().get();
				if (dry != null)
				{
					base = dry;
					herbed = unshot.herbed();
					final ColdMatchup now = ((herbed == null) || herbSet.isEmpty()) ? base : herbed.apply(herbSet);
					table = (now != null) ? now : base;
					if (herbed == null)
					{
						herbSet = List.of();
						herbOn.clear();
						herbUntil.clear();
					}
					body = table.body();
					maxHp = body.getMaxHp();
					maxMp = body.getMaxMp();
					runSpeed = Math.max(1, body.getRunSpeed());
					hpRegen = Formulas.calcHpRegen(body) / REGEN_TICK_S;
					mpRegen = Formulas.calcMpRegen(body) / REGEN_TICK_S;
					lifeHp = ColdCubics.lifeRegen(body);
					hp = Math.min(maxHp, hp);
					mp = Math.min(maxMp, mp);
				}
			}

			// The buff herbs on it now: fights are settled from its body with them on.
			if (herbed != null)
			{
				for (java.util.Iterator<Map.Entry<AbnormalType, Long>> it = herbUntil.entrySet().iterator(); it.hasNext();)
				{
					final Map.Entry<AbnormalType, Long> until = it.next();
					if (until.getValue() <= spent)
					{
						herbOn.remove(until.getKey());
						it.remove();
					}
				}
				final List<Skill> on = new ArrayList<>(herbOn.values());
				on.sort(Comparator.comparingInt(Skill::getId));
				if (!on.equals(herbSet))
				{
					herbSet = on;
					final ColdMatchup now = on.isEmpty() ? base : herbed.apply(on);
					table = (now != null) ? now : base;
					body = table.body();
					maxHp = body.getMaxHp();
					maxMp = body.getMaxMp();
					runSpeed = Math.max(1, body.getRunSpeed()); // Herb of Speed
					hpRegen = Formulas.calcHpRegen(body) / REGEN_TICK_S;
					mpRegen = Formulas.calcMpRegen(body) / REGEN_TICK_S;
					lifeHp = ColdCubics.lifeRegen(body);
					hp = Math.min(maxHp, hp);
					mp = Math.min(maxMp, mp);
				}
			}

			// Pick a real monster the way the hot hunter picks.
			bodyHp(body, hp);
			final List<Monster> around = monsters((int) x, (int) y, z, searchRange() + 1500);
			final Judge judge = new Judge(table, mp, !start.noPet() && (ownPet || (crystals >= 1)));
			final Monster target = pick(body, start, around, x, y, z, taken, judge);
			if ((target == null) && (mp < maxMp) && (mpRegen > 0) && ((maxMp - mp) > (mpRegen * SIT_OVER_STAND)) && (pick(body, start, around, x, y, z, taken, new Judge(table, maxMp, judge.pet())) != null))
			{
				// FPC-602: every fight in reach is lost only on the MP it has now (a caster's fight from its reserve is a staff fight it cannot
				// finish), but one on full MP is won: it sits for MP first, as FPC-418 does for a picked fight. Without this, a mystic whose MP
				// sat between the rest mark and its fight's cost (kept buffs' recasts eat the running regen) roamed Kirunak's Hill for hours.
				restForMp = true;
				continue;
			}
			if ((target == null) && (kills.isEmpty()) && (DRY_WHY.get() == null))
			{
				DRY_WHY.set(whyNothing(body, start, around, x, y, z, taken, judge)); // the first empty look of a span with no kill yet (FPC-470)
			}
			if (target == null)
			{
				// Nothing free in reach: walk toward the nearest monster just beyond its search range that it could take (FPC-518), so
				// a hunter on a crowded spot reaches the free monsters a little farther off; with none, roam 400 to 1,200 around the
				// spot, as hot bots do.
				final Monster beyond = nearestBeyond(start, around, x, y, z, taken);
				final double nx;
				final double ny;
				if (beyond != null)
				{
					final double far = Math.hypot(beyond.getX() - x, beyond.getY() - y);
					final double part = (far - (searchRange() / 2.0)) / far; // it stops with the monster well inside its search range
					nx = x + ((beyond.getX() - x) * part);
					ny = y + ((beyond.getY() - y) * part);
				}
				else
				{
					final double angle = rng.nextDouble() * Math.PI * 2;
					final double radius = ROAM_MIN + (rng.nextDouble() * (ROAM_MAX - ROAM_MIN));
					nx = start.homeX() + (Math.cos(angle) * radius);
					ny = start.homeY() + (Math.sin(angle) * radius);
				}
				final long walk = Math.min(budgetMs - spent, Math.max(1000, Math.round((Math.hypot(nx - x, ny - y) / runSpeed) * 1000)));
				hp = Math.min(maxHp, hp + (((hpRegen * RUN_OVER_STAND) + life) * (walk / 1000.0)));
				mp = Math.min(maxMp, mp + (mpRegen * RUN_OVER_STAND * (walk / 1000.0)));
				x = nx;
				y = ny;
				searchMs += walk;
				spent += walk;
				continue;
			}

			// A fight it already knows it cannot finish is never started (FPC-418): a stalemate costs the whole STALEMATE_MS and a death
			// roll for no kill. Short of MP for it, it sits for MP first when a fight on full MP would win; one it cannot win at all is left.
			final ColdMatchup.Row known = table.row(target.getId());
			if (known != null)
			{
				final boolean withPet = !start.noPet() && (ownPet || (crystals >= 1));
				if (known.at(mp, withPet).stalemate())
				{
					if (!known.at(maxMp, withPet).stalemate() && (mpRegen > 0) && ((maxMp - mp) > (mpRegen * SIT_OVER_STAND))) // at least a second of sitting
					{
						restForMp = true;
					}
					else
					{
						taken.add(target.getObjectId());
					}
					continue;
				}
			}

			// Walk to it (a caster stops at its casting range).
			final double distance = Math.max(0, Math.hypot(target.getX() - x, target.getY() - y) - (mage ? 650 : body.getPhysicalAttackRange()));
			final long walk = Math.round((distance / runSpeed) * 1000);
			hp = Math.min(maxHp, hp + (((hpRegen * RUN_OVER_STAND) + life) * (walk / 1000.0)));
			mp = Math.min(maxMp, mp + (mpRegen * RUN_OVER_STAND * (walk / 1000.0)));
			walkMs += walk;
			spent += walk;

			// The fight: the target and its joiners, fought in turn, the ones still standing hitting all along.
			// A pack: the free monsters standing within grab range of the prey are pulled to it, as the hot gatherPack tags them,
			// up to its verdict's size, and fought together (its area skills hit them all) while it has the MP for that fight.
			List<Monster> pulled = (start.pack() > 1) ? pull(target, around, taken, start.pack() - 1) : List.of();
			ColdRotation.Fight packFight = pulled.isEmpty() ? null : table.pack(target.getId(), 1 + pulled.size(), !start.noPet() && (ownPet || (crystals >= 1)));
			if ((packFight == null) || packFight.stalemate() || (mp < packFight.mpUsed())) // a pack it cannot finish: it fights the prey alone
			{
				packFight = null;
				pulled = List.of();
			}
			final List<Monster> foes = new ArrayList<>(joiners(target, around, taken));
			foes.removeAll(pulled);
			foes.add(target);
			double fightTime = 0;
			double taken2 = 0;
			double variance = 0;
			double healed = 0;
			double mpUsed = 0;
			double shotsUsed = 0;
			ColdRotation.Fight first = null;
			for (int i = 0; i < foes.size(); i++)
			{
				final ColdMatchup.Row row = table.row(foes.get(i).getId());
				if (row == null)
				{
					continue;
				}
				final ColdRotation.Fight fight = ((packFight != null) && (foes.get(i) == target)) ? packFight : row.at(mp - mpUsed, !start.noPet() && (ownPet || (crystals >= 1)));
				first = (first == null) ? fight : first;
				last = fight;
				upkeepMp = fight.upkeepMpPerMs();
				upkeepShare = fight.upkeepCastShare();
				upkeepItems = fight.upkeepItemsPerMs();
				// The live monster's own HP (a champion, a hurt one) scales its fight.
				final double scale = Math.max(0.05, foes.get(i).getCurrentHp() / Math.max(1, ColdBody.monster(foes.get(i).getId()).getMaxHp()));
				final double ms = fight.ms() * scale;
				fightTime += ms;
				taken2 += fight.hpTaken() * scale;
				variance += fight.hpVariance() * scale;
				healed += fight.hpHealed() * scale;
				mpUsed += Math.max(0, fight.mpUsed() * scale);
				shotsUsed += (fight.soulshots() + fight.spiritshots()) * scale;
				// The reagents its casts consumed (Spirit Ore, Cursed Bone ...), read from the skills it cast.
				for (Map.Entry<Integer, Integer> cast : fight.casts().entrySet())
				{
					final org.l2jmobius.gameserver.model.skill.Skill skill = body.getKnownSkill(cast.getKey());
					if ((skill != null) && (skill.getItemConsumeId() > 0) && (skill.getItemConsumeCount() > 0))
					{
						items.merge(skill.getItemConsumeId(), cast.getValue() * skill.getItemConsumeCount() * scale, Double::sum);
					}
				}
				// The others still on their feet hit it meanwhile, at their own rate against it.
				for (int j = i + 1; j < foes.size(); j++)
				{
					final ColdMatchup.Row other = table.row(foes.get(j).getId());
					if ((other != null) && (other.full().ms() > 0))
					{
						taken2 += other.full().hpTaken() * (ms / other.full().ms());
						variance += other.full().hpVariance() * (ms / other.full().ms());
					}
				}
				if (fight.stalemate())
				{
					fightTime = ColdRotation.STALEMATE_MS;
					break;
				}
			}
			if (first == null)
			{
				taken.add(target.getObjectId());
				continue;
			}
			final ColdRotation.Fight whole = new ColdRotation.Fight(Math.round(fightTime), fightTime >= ColdRotation.STALEMATE_MS, mpUsed, taken2, variance, healed, shotsUsed, 0, Map.of(), 0, first.spoiled(), first.pet());
			final double[] drank = table.potions(start.potionItem(), potions, hp, maxHp, whole);
			wanted += (long) table.potions((start.potionItem() != 0) ? start.potionItem() : LivingSupplies.POTION_IDS[0], Long.MAX_VALUE, hp, maxHp, whole)[0]; // reached for, with or without one in the bag (3.0)
			final double death = ColdMatchup.deathChance(hp, whole, drank[1]);
			final long ms = Math.round(fightTime); // a fight it started runs to its end, past the span if it must (the caller carries the overrun)
			fightMs += ms;
			spent += ms;
			potions -= (long) drank[0];
			shots = Math.max(0, shots - Math.round(Math.min(shots, shotsUsed)));
			mp = Math.max(0, mp - mpUsed);
			final ColdRotation.Pet pet = first.pet();
			if (pet != null)
			{
				// The servitor's upkeep while it fought, and a new one called after the fight if the monster killed it (cast time, MP, crystals).
				crystalItem = pet.crystalItem();
				crystals -= pet.crystalsPerMs() * ms;
				if (pet.died())
				{
					final org.l2jmobius.gameserver.model.skill.Skill summon = body.getKnownSkill(pet.summonSkill());
					if (summon != null)
					{
						final long cast = ColdRotation.castMs(body, summon);
						spent += cast;
						walkMs += cast;
						mp = Math.max(0, mp - summon.getMpConsume());
						crystals -= Math.max(0, summon.getItemConsumeCount());
					}
				}
				crystals = Math.max(0, crystals);
			}
			if (rng.nextDouble() < death)
			{
				died = true;
				hp = 0;
				break;
			}
			hp = Math.max(1, Math.min(maxHp, (hp + healed + drank[1]) - taken2));
			if (whole.stalemate())
			{
				taken.add(target.getObjectId()); // it gave up on a fight it could not win
				continue;
			}

			// Every monster in it dies for real, and pays out by the server's rules.
			foes.addAll(pulled); // the pack died with its prey
			for (Monster foe : foes)
			{
				taken.add(foe.getObjectId());
				if (!kill(foe, rng))
				{
					continue; // a player took it first: no credit for a death the bot did not cause
				}
				final double[] expSp = foe.soloExpSp(start.level());
				exp += body.calcStat(Stat.EXPSP_RATE, expSp[0], null, null) * ((pet == null) ? 1 : pet.expShare()); // a servitor out takes its share
				sp += body.calcStat(Stat.EXPSP_RATE, expSp[1], null, null);
				// A spoiler's spoil on the target, with the chance it landed in the fight; its sweep takes the spoil list's real roll.
				if ((foe == target) && (whole.spoiled() > 0) && (rng.nextDouble() < whole.spoiled()))
				{
					final List<ItemHolder> swept = foe.getTemplate().calculateDrops(DropType.SPOIL, foe, body);
					if (swept != null)
					{
						for (ItemHolder item : swept)
						{
							drops.merge(item.getId(), (long) item.getCount(), Long::sum);
						}
					}
				}
				final List<ItemHolder> rolled = foe.getTemplate().calculateDrops(DropType.DROP, foe, body);
				if (rolled != null) // null when nothing dropped
				{
					for (ItemHolder drop : rolled)
					{
						final ItemTemplate item = ItemData.getInstance().getTemplate(drop.getId());
						if ((item != null) && item.hasExImmediateEffect())
						{
							// A herb is used where it drops, as the hot bot's pickup uses it, never carried.
							final double[] after = useHerb(body, item, hp, mp);
							hp = after[0];
							mp = after[1];
							if ((herbed != null) && (item.getSkills() != null))
							{
								for (SkillHolder holder : item.getSkills())
								{
									final Skill buff = holder.getSkill();
									if ((buff == null) || !buff.isContinuous())
									{
										continue;
									}
									// As the server: one per abnormal type, an equal or higher level takes the slot and its time starts over.
									final Skill held = herbOn.get(buff.getAbnormalType());
									if ((held == null) || (buff.getAbnormalLevel() >= held.getAbnormalLevel()))
									{
										herbOn.put(buff.getAbnormalType(), buff);
										herbUntil.put(buff.getAbnormalType(), spent + (buff.getAbnormalTime() * 1000L));
									}
								}
							}
							continue;
						}
						drops.merge(drop.getId(), (long) drop.getCount(), Long::sum);
					}
				}
				kills.merge(foe.getId(), 1, Integer::sum);
			}
			x = target.getX();
			y = target.getY();

			// The hot after-kill pause, and the walk to the loot (a mage walks over to the corpse).
			final long pause = PAUSE_MIN + (long) (rng.nextDouble() * (PAUSE_MAX - PAUSE_MIN));
			final long loot = mage ? Math.min(LOOT_MAX, Math.round((650 / runSpeed) * 1000)) : 0;
			hp = Math.min(maxHp, hp + ((hpRegen + life) * ((pause + loot) / 1000.0)));
			mp = Math.min(maxMp, mp + (mpRegen * ((pause + loot) / 1000.0)));
			walkMs += pause + loot;
			spent += pause + loot;
		}
		final boolean dry = (budgetMs > 0) && (searchMs > (budgetMs / 2));
		return new Result(kills, exp, sp, drops, died, start.potions() - potions, start.shots() - shots, hp, mp, (int) x, (int) y, z, fightMs, restMs, walkMs, searchMs, dry, crystalItem, Math.round(start.crystals() - crystals - cubicDrawn), wanted, items, (last == null) ? CarriedState.NONE : ColdRotation.steadyState(body, last));
	}

	/**
	 * Uses a herb on the body: its instant skills (Herb of Life/Mana/Recovery) refill HP and MP by the server's own heal
	 * effects, read back off the body. The buff herbs' timed skills are left to the hunt (its herbed table).
	 * @param body the bot's body
	 * @param herb the herb that dropped
	 * @param hp the bot's HP now
	 * @param mp the bot's MP now
	 * @return {HP, MP} after the herb
	 */
	static double[] useHerb(Player body, ItemTemplate herb, double hp, double mp)
	{
		if (herb.getSkills() == null)
		{
			return new double[]
			{
				hp,
				mp
			};
		}
		bodyHp(body, hp);
		body.setCurrentMp(mp);
		for (SkillHolder holder : herb.getSkills())
		{
			final Skill skill = holder.getSkill();
			if ((skill != null) && !skill.isContinuous())
			{
				skill.applyEffects(body, body);
			}
		}
		return new double[]
		{
			body.getCurrentHp(),
			body.getCurrentMp()
		};
	}

	/**
	 * FPC-584: sets the body's HP for the pick's fight check. A body a fight's real hit took to 0 is marked dead (the monster's skills in ColdRotation),
	 * and a dead body ignores every HP write, so the pick saw 0 HP and judged every fight lost: Aelnor and Quorwen found nothing to fight for whole
	 * spans. It is set alive first, as each ColdRotation fight does (FPC-417).
	 */
	static void bodyHp(Player body, double hp)
	{
		if (body.isDead())
		{
			body.setDead(false);
		}
		body.setCurrentHp(hp);
	}

	/** @return how far from where it stands the hunter looks for a monster (AutoPlay's long range, as the hot pick) */
	static int searchRange()
	{
		return AutoPlayConfig.AUTO_PLAY_LONG_RANGE;
	}

	/**
	 * A monster titled "Quest Monster" is left alone by every hunter, except by a bot whose class quest hunts it (FPC-443): Path to a Rogue's
	 * Cat's Eye Bandit has spawns in Abandoned Camp, and a Rogue that skipped it there could never finish the quest.
	 * @return whether the monster is one its quest's hunt asks for
	 */
	static boolean questTarget(Monster m, Start start)
	{
		return start.prefer().contains(m.getId());
	}

	/**
	 * The hot pick (PhantomManager.nearestFreeMonster), on what a cold bot may take: in its level window and home radius,
	 * of the 8 nearest the one that pulls the fewest aggressive joiners, never one it would lose to.
	 */
	static Monster pick(Player body, Start start, List<Monster> around, double x, double y, int z, Set<Integer> taken)
	{
		return pick(body, start, around, x, y, z, taken, null);
	}

	/**
	 * FPC-584: what a solo hunter's pick judges a fight by. The hot hunter's quick check (PhantomHunterDriver.outmatchedBy) counts plain hits only, no
	 * skills, no shots and no heals, so a level 36 Elven Wizard on spiritshots judged a Leto Lizardman Warrior (level 38) lost and a level 39 Elven Scout
	 * every Turak Bugbear Warrior (level 33), and their class quests stalled for hours beside the monsters. The cold fight is settled on the bot's
	 * matchup table, which has them: the pick judges by it too.
	 * @param table the bot's matchup table
	 * @param mp the MP it has
	 * @param pet whether its servitor fights with it
	 */
	record Judge(ColdMatchup table, double mp, boolean pet)
	{
		/**
		 * The fight as the loop settles it: the joiners first, then the target, the ones still standing hitting meanwhile.
		 * @return the HP it would lose (Double.MAX_VALUE for a fight it cannot finish), or NaN when a monster has no row (the quick check judges then)
		 */
		double hpTaken(Monster target, List<Monster> joined)
		{
			final List<Monster> foes = new ArrayList<>(joined);
			foes.add(target);
			double taken = 0;
			double mpLeft = mp;
			for (int i = 0; i < foes.size(); i++)
			{
				final ColdMatchup.Row row = table.row(foes.get(i).getId());
				if (row == null)
				{
					return Double.NaN;
				}
				final ColdRotation.Fight fight = row.at(mpLeft, pet);
				if (fight.stalemate())
				{
					return Double.MAX_VALUE;
				}
				final Monster template = ColdBody.monster(foes.get(i).getId());
				final double scale = Math.max(0.05, foes.get(i).getCurrentHp() / Math.max(1, (template == null) ? foes.get(i).getMaxHp() : template.getMaxHp()));
				final double ms = fight.ms() * scale;
				taken += fight.hpTaken() * scale;
				mpLeft = Math.max(0, mpLeft - (fight.mpUsed() * scale));
				for (int j = i + 1; j < foes.size(); j++)
				{
					final ColdMatchup.Row other = table.row(foes.get(j).getId());
					if ((other != null) && (other.full().ms() > 0))
					{
						taken += other.full().hpTaken() * (ms / other.full().ms());
					}
				}
			}
			return taken;
		}
	}

	/** @return whether the hunter would lose the fight: by its matchup table when it has one for every monster in it, else by the quick check */
	static boolean loses(Player body, Monster target, List<Monster> joined, Judge judge)
	{
		// FPC-623: its HP is read before the table judges the fight: a row made now plays its fights on this same body and leaves it at their end
		// HP, so read after, every fight of a look past a new monster type was judged against the 1 HP a measuring fight left.
		final double hp = body.getCurrentHp();
		final double taken = (judge == null) ? Double.NaN : judge.hpTaken(target, joined);
		if (Double.isNaN(taken))
		{
			return PhantomManager.outmatchedBy(body, target, joined);
		}
		return taken > (hp * PhantomFightRules.HP_BUDGET);
	}

	/**
	 * As {@link #pick(Player, Start, List, double, double, int, Set)}, judging each fight by the bot's matchup table when it has one (FPC-584).
	 */
	static Monster pick(Player body, Start start, List<Monster> around, double x, double y, int z, Set<Integer> taken, Judge judge)
	{
		final List<Monster> nearby = new ArrayList<>();
		final List<Monster> fits = new ArrayList<>();
		final List<Monster> low = new ArrayList<>();
		final PickTally tally = TALLY.get();
		final int[] seen = (tally == null) ? null : new int[PickTally.REASONS];
		for (Monster m : around)
		{
			if (ColdWorld.dead(m) || m.isAlikeDead())
			{
				continue;
			}
			nearby.add(m);
			if (seen != null)
			{
				seen[PickTally.SEEN]++;
			}
			if ((Math.hypot(m.getX() - x, m.getY() - y) > searchRange()) || (Math.abs(m.getZ() - z) >= HEIGHT_LIMIT))
			{
				if (seen != null)
				{
					seen[(Math.abs(m.getZ() - z) >= HEIGHT_LIMIT) ? PickTally.HEIGHT : PickTally.FAR]++;
				}
				continue;
			}
			final int blocked = blockReason(m, taken, start);
			if (blocked != 0)
			{
				if (seen != null)
				{
					seen[blocked]++;
				}
				continue;
			}
			if (PhantomManager.isPhantomForbiddenTarget(m) && !questTarget(m, start))
			{
				if (seen != null)
				{
					seen[PickTally.FORBIDDEN]++;
				}
				continue;
			}
			final PhantomFightRules.LivingFit fit = PhantomFightRules.livingFit(start.level(), m.getLevel(), Math.hypot(m.getX() - start.homeX(), m.getY() - start.homeY()));
			if (fit == PhantomFightRules.LivingFit.FITS)
			{
				fits.add(m);
			}
			else if (fit == PhantomFightRules.LivingFit.LOW)
			{
				low.add(m);
			}
			else if (seen != null)
			{
				seen[PickTally.OUT_OF_LEVEL]++;
			}
		}
		List<Monster> candidates = fits.isEmpty() ? low : fits;
		if (!start.prefer().isEmpty())
		{
			// A class quest's hunt: its monsters first, as the hot hunter takes them (PhantomManager.nearestFreeMonster), the others when none is in reach.
			final List<Monster> wanted = new ArrayList<>();
			for (Monster m : fits.isEmpty() ? low : fits)
			{
				if (start.prefer().contains(m.getId()))
				{
					wanted.add(m);
				}
			}
			if (wanted.isEmpty())
			{
				for (Monster m : low)
				{
					if (start.prefer().contains(m.getId()))
					{
						wanted.add(m);
					}
				}
			}
			if (!wanted.isEmpty())
			{
				candidates = wanted;
			}
		}
		candidates.sort(Comparator.comparingDouble(m -> Math.hypot(m.getX() - x, m.getY() - y)));
		Monster best = null;
		int bestPulled = Integer.MAX_VALUE;
		for (int i = 0; (i < candidates.size()) && (i < CANDIDATES); i++)
		{
			final Monster candidate = candidates.get(i);
			final List<Monster> pulled = withEscorts(candidate, PhantomManager.aggroPulled(candidate, nearby));
			body.setXYZInvisible((int) x, (int) y, z); // outmatchedBy reads the body's stats against the live monster
			if (loses(body, candidate, pulled, judge))
			{
				if (seen != null)
				{
					seen[PickTally.OUTMATCHED]++;
				}
				continue;
			}
			if (pulled.size() < bestPulled)
			{
				bestPulled = pulled.size();
				best = candidate;
			}
		}
		if ((best == null) && (tally != null))
		{
			tally.empty(seen);
		}
		return best;
	}

	/**
	 * The monsters that join a fight with the target, as the server calls them (AttackableAI): its clan within its help
	 * range plus its collision radius, and the aggressive ones whose aggro range covers it.
	 */
	static List<Monster> joiners(Monster target, List<Monster> around, Set<Integer> taken)
	{
		final List<Monster> joined = new ArrayList<>();
		final Set<Integer> clans = new HashSet<>();
		if (target.getTemplate().getClans() != null)
		{
			clans.addAll(target.getTemplate().getClans());
		}
		final double help = target.getTemplate().getClanHelpRange() + target.getTemplate().getCollisionRadius();
		for (Monster m : around)
		{
			if ((m == target) || ColdWorld.dead(m) || !free(m, taken) || otherFloor(m, target))
			{
				continue; // a monster on the floor above or below (a catacomb under the field) cannot reach the fight (FPC-547)
			}
			final double d = m.calculateDistance2D(target);
			boolean called = false;
			if ((d <= help) && (m.getTemplate().getClans() != null))
			{
				for (Integer clan : m.getTemplate().getClans())
				{
					called |= clans.contains(clan);
				}
			}
			if (called || (m.isAggressive() && (m.getAggroRange() > 0) && (d <= m.getAggroRange())))
			{
				joined.add(m);
			}
		}
		for (Monster escort : escorts(target))
		{
			if (!joined.contains(escort) && !taken.contains(escort.getObjectId()))
			{
				joined.add(escort); // its escorts fight beside it (FPC-622: only a quest monster with escorts is ever taken)
			}
		}
		joined.sort(Comparator.comparingDouble(m -> m.calculateDistance2D(target)));
		return joined;
	}

	/** @return the free monsters within grab range of the prey (PhantomPartyManager.PULL_GRAB_RANGE), nearest first, at most {@code most} of them */
	static List<Monster> pull(Monster prey, List<Monster> around, Set<Integer> taken, int most)
	{
		final List<Monster> free = new ArrayList<>();
		for (Monster m : around)
		{
			if ((m != prey) && free(m, taken) && !otherFloor(m, prey) && !PhantomManager.isPhantomForbiddenTarget(m) && (m.calculateDistance2D(prey) <= org.l2jmobius.gameserver.managers.PhantomPartyManager.PULL_GRAB_RANGE)) // the hot gatherPack's own filters (no level window there either)
			{
				free.add(m);
			}
		}
		free.sort(Comparator.comparingDouble(m -> m.calculateDistance2D(prey)));
		return (free.size() > most) ? new ArrayList<>(free.subList(0, most)) : free;
	}

	/** @return whether the two monsters stand on different floors ({@link #HEIGHT_LIMIT} or more apart in height), as the target pick counts it */
	static boolean otherFloor(Monster m, Monster other)
	{
		return Math.abs(m.getZ() - other.getZ()) >= HEIGHT_LIMIT;
	}

	/** 3.0's LiveGround: alive, idle, not a raid or minion group, no script watching its death, no real player near. */
	private static boolean free(Monster m, Set<Integer> taken)
	{
		return blockReason(m, taken) == 0;
	}

	/**
	 * FPC-518: the nearest monster beyond its search range, on its floor, that it could take (free, not left alone, in its levels and
	 * hunting radius), so a hunter whose spot is taken by other bots walks to the free monsters farther off instead of roaming at random.
	 * @return that monster, or {@code null} for none
	 */
	static Monster nearestBeyond(Start start, List<Monster> around, double x, double y, int z, Set<Integer> taken)
	{
		Monster best = null;
		double bestFar = Double.MAX_VALUE;
		for (Monster m : around)
		{
			if (ColdWorld.dead(m) || m.isAlikeDead() || (Math.abs(m.getZ() - z) >= HEIGHT_LIMIT))
			{
				continue;
			}
			final double far = Math.hypot(m.getX() - x, m.getY() - y);
			if ((far <= searchRange()) || (far >= bestFar) || (blockReason(m, taken, start) != 0))
			{
				continue;
			}
			if (PhantomManager.isPhantomForbiddenTarget(m) && !questTarget(m, start))
			{
				continue;
			}
			if (PhantomFightRules.livingFit(start.level(), m.getLevel(), Math.hypot(m.getX() - start.homeX(), m.getY() - start.homeY())) == PhantomFightRules.LivingFit.NEVER)
			{
				continue;
			}
			best = m;
			bestFar = far;
		}
		return best;
	}

	/**
	 * FPC-622: as {@link #blockReason(Monster, Set)}, but a quest monster that comes with escorts (Trial of the Challenger's Shyslassys, Gorr, Baraham and
	 * Succubus Queen) is open to the bot whose class quest hunts it. It was passed over as a group monster, so every such quest waited out its stall timer.
	 * @param start the hunter's span (its quest's monsters), or null
	 * @return why a cold bot may not take the monster, or 0 when it may
	 */
	static int blockReason(Monster m, Set<Integer> taken, Start start)
	{
		final int reason = blockReason(m, taken);
		return ((reason == PickTally.RAID_OR_GROUP) && escortedQuestTarget(m, start)) ? 0 : reason;
	}

	/** @return whether the monster leads escorts and is one its quest's hunt asks for (FPC-622): never a raid, a raid's minion, a minion or one in an instance */
	static boolean escortedQuestTarget(Monster m, Start start)
	{
		return (start != null) && questTarget(m, start) && !m.isRaid() && !m.isRaidMinion() && (m.getLeader() == null) && (m.getInstanceId() == 0);
	}

	/** @return the living escorts of a monster that leads them, on its floor (FPC-622): they fight beside it, so they join every fight with it */
	static List<Monster> escorts(Monster leader)
	{
		final List<Monster> out = new ArrayList<>();
		if (!leader.hasMinions())
		{
			return out;
		}
		for (Monster minion : leader.getMinionList().getSpawnedMinions())
		{
			if ((minion != null) && !ColdWorld.dead(minion) && !minion.isAlikeDead() && !otherFloor(minion, leader))
			{
				out.add(minion);
			}
		}
		return out;
	}

	/** @return the monsters pulled with the target, its escorts added (FPC-622) */
	private static List<Monster> withEscorts(Monster target, List<Monster> pulled)
	{
		final List<Monster> escorts = escorts(target);
		if (escorts.isEmpty())
		{
			return pulled;
		}
		final List<Monster> out = new ArrayList<>(pulled);
		for (Monster escort : escorts)
		{
			if (!out.contains(escort))
			{
				out.add(escort);
			}
		}
		return out;
	}

	/**
	 * @return whether the monster or its template holds a listener of this type; listeners in the global containers (a module that
	 *         hears every monster) are not about this monster and do not count (FPC-690)
	 */
	static boolean ownScript(Monster m, EventType type)
	{
		for (AbstractEventListener listener : m.getListeners(type))
		{
			if ((listener.getContainer() == m) || (listener.getContainer() == m.getTemplate()))
			{
				return true;
			}
		}
		return false;
	}

	/** @return why a cold bot may not take the monster (a {@link PickTally} reason), or 0 when it may */
	private static int blockReason(Monster m, Set<Integer> taken)
	{
		if (ColdWorld.dead(m) || taken.contains(m.getObjectId()))
		{
			return PickTally.TAKEN;
		}
		if (m.isRaid() || m.isRaidMinion() || m.hasMinions() || (m.getLeader() != null) || (m.getInstanceId() != 0))
		{
			return PickTally.RAID_OR_GROUP;
		}
		if (m.isInCombat() || (m.getTarget() != null) || !m.getAggroList().isEmpty() || (m.hasAI() && (m.getAI().getIntention() == Intention.ATTACK)))
		{
			return PickTally.BUSY;
		}
		// A script that reacts to this monster's death (its own death listeners or its template's, where AI scripts register):
		// left to real fights. A kill listener (ON_ATTACKABLE_KILL, the quest drop scripts) fires only for a player killer
		// (Attackable.doDie), so a cold kill, which has none, never reaches it; a global listener is not about this monster.
		// Only a listener held by the monster itself or by its template counts. Creature.getListeners also returns the global
		// monsters container, so one module listening on every monster (the taming module's kill share) made every monster look
		// scripted and cold bots fought nothing (FPC-630, which still read getListeners; FPC-690 checks the holder).
		for (EventType type : new EventType[]
		{
			EventType.ON_CREATURE_DEATH,
			EventType.ON_CREATURE_KILLED
		})
		{
			if (ownScript(m, type))
			{
				return PickTally.SCRIPTED;
			}
		}
		final int[] players = realPlayers();
		for (int i = 0; i < players.length; i += 2)
		{
			if (Math.hypot(players[i] - m.getX(), players[i + 1] - m.getY()) < PLAYER_RANGE)
			{
				return PickTally.PLAYER_NEAR;
			}
		}
		return 0;
	}

	/** Where the real players stood when last read, and when (System.nanoTime). */
	private record Seen(long at, int[] xy)
	{
	}

	private static volatile Seen SEEN = new Seen(Long.MIN_VALUE, new int[0]);
	/** How long one read of the real players' positions serves: every monster a span weighs within it checks the same list. */
	private static final long SEEN_NS = 1_000_000_000L;

	/**
	 * @return the x, y of every real player in the world (a game client attached, not a buddy bot), read once a second at most instead of walking every
	 *         character in the world for each monster weighed (living bots and town fakes are characters too)
	 */
	static int[] realPlayers()
	{
		final long now = System.nanoTime();
		final Seen seen = SEEN;
		if ((now - seen.at()) < SEEN_NS)
		{
			return seen.xy();
		}
		final List<Integer> xy = new ArrayList<>();
		for (Player player : World.getInstance().getPlayers())
		{
			if ((player != null) && player.isOnline() && (player.getClient() != null) && !player.getClient().isDetached() && !player.isBuddyBot())
			{
				xy.add(player.getX());
				xy.add(player.getY());
			}
		}
		final int[] out = xy.stream().mapToInt(Integer::intValue).toArray();
		SEEN = new Seen(now, out);
		return out;
	}

	/**
	 * A death with no reward from the server; its own respawn starts. Above speed 1 it is an entry in the sim-time monster ledger ({@link ColdWorld}), not a real death.
	 * @param monster the monster
	 * @param rng the host's random
	 * @return true only when this call killed it: a monster a player killed first (or one whose death failed) pays the bot nothing
	 */
	static boolean kill(Monster monster, Random rng)
	{
		return ColdWorld.kill(monster, rng);
	}

	/** FPC-470: why the first look of a span found nothing to fight, while no kill came yet; read and cleared by {@link #takeDryWhy}. */
	private static final ThreadLocal<String> DRY_WHY = new ThreadLocal<>();

	/**
	 * FPC-470: why the span's first look found nothing, when the span ended with no kill (null otherwise). Clears it, so call it after
	 * every {@link #hunt}.
	 * @param result the span's result
	 * @return the reason counts, or null
	 */
	public static String takeDryWhy(Result result)
	{
		final String why = DRY_WHY.get();
		DRY_WHY.remove();
		return ((result == null) || !result.kills().isEmpty()) ? null : why;
	}

	/**
	 * FPC-470: counts, for the monsters around a hunter that found nothing, the first rule that kept each from it, so a zone where
	 * hunters find nothing tells why in their decision log: dead, out of reach, another floor, not free (in a fight, a leader or
	 * minion, a death script, a player near), left alone (quest monster, box), out of its levels or hunting radius, or a fight it
	 * would lose.
	 */
	static String whyNothing(Player body, Start start, List<Monster> around, double x, double y, int z, Set<Integer> taken, Judge judge)
	{
		int dead = 0;
		int far = 0;
		int floor = 0;
		int busy = 0;
		int forbidden = 0;
		int unfit = 0;
		int lose = 0;
		int ok = 0;
		int farTaken = 0; // FPC-584: of the monsters beyond its search radius, why the walk out to the nearest (nearestBeyond) passes each over
		int farLeft = 0;
		int farUnfit = 0;
		int farOpen = 0;
		String firstLoss = null;
		final List<Monster> nearby = new ArrayList<>();
		for (Monster m : around)
		{
			if (!ColdWorld.dead(m) && !m.isAlikeDead())
			{
				nearby.add(m);
			}
		}
		for (Monster m : around)
		{
			if (ColdWorld.dead(m) || m.isAlikeDead())
			{
				dead++;
			}
			else if (Math.abs(m.getZ() - z) >= HEIGHT_LIMIT) // the floor first, as the pick counts it: a monster above or below is not "far" (FPC-513)
			{
				floor++;
			}
			else if (Math.hypot(m.getX() - x, m.getY() - y) > searchRange())
			{
				far++;
				if (blockReason(m, taken, start) != 0)
				{
					farTaken++;
				}
				else if (PhantomManager.isPhantomForbiddenTarget(m) && !questTarget(m, start))
				{
					farLeft++;
				}
				else if (PhantomFightRules.livingFit(start.level(), m.getLevel(), Math.hypot(m.getX() - start.homeX(), m.getY() - start.homeY())) == PhantomFightRules.LivingFit.NEVER)
				{
					farUnfit++;
				}
				else
				{
					farOpen++;
				}
			}
			else if (blockReason(m, taken, start) != 0)
			{
				busy++;
			}
			else if (PhantomManager.isPhantomForbiddenTarget(m) && !questTarget(m, start))
			{
				forbidden++;
			}
			else if (PhantomFightRules.livingFit(start.level(), m.getLevel(), Math.hypot(m.getX() - start.homeX(), m.getY() - start.homeY())) == PhantomFightRules.LivingFit.NEVER)
			{
				unfit++;
			}
			else
			{
				body.setXYZInvisible((int) x, (int) y, z);
				final List<Monster> pulled = withEscorts(m, PhantomManager.aggroPulled(m, nearby));
				if (loses(body, m, pulled, judge))
				{
					lose++;
					if ((firstLoss == null) || (questTarget(m, start) && !firstLoss.startsWith("quest ")))
					{
						try
						{
							final double table = (judge == null) ? Double.NaN : judge.hpTaken(m, pulled);
							firstLoss = lossDetail(body, m, pulled, questTarget(m, start)) + (Double.isNaN(table) ? "" : ("; by its matchup table it takes " + ((table == Double.MAX_VALUE) ? "a fight it cannot finish" : Math.round(table))));
						}
						catch (RuntimeException e)
						{
							firstLoss = m.getName() + " (its numbers could not be read: " + e + ")";
						}
					}
				}
				else
				{
					ok++;
				}
			}
		}
		return "Found nothing to fight at " + (int) x + ", " + (int) y + ", " + z + ": " + around.size() + " monsters within " + (searchRange() + 1500) + " (" + dead + " dead, " + far + " beyond its search radius, " + floor + " on another floor, " + busy + " busy or near a player, " + forbidden + " left alone, " + unfit + " out of its levels or radius, " + lose + " fights it would lose, " + ok + " fit)"
			+ ((far > 0) ? (". Beyond: " + farOpen + " it could walk to, " + farTaken + " not free, " + farLeft + " left alone, " + farUnfit + " out of its levels or radius") : "")
			+ ((firstLoss == null) ? "" : (". Lost fight: " + firstLoss));
	}

	/**
	 * FPC-584: the numbers behind a fight the pick judges lost, so a log shows whether the monster is too strong or the hunter's body is off.
	 * @return the monster, its joiners, the time the hunter needs and the damage it takes against its HP by the quick check (plain hits), and the body's stats
	 */
	static String lossDetail(Player body, Monster target, List<Monster> joined, boolean quest)
	{
		final List<Monster> group = new ArrayList<>(joined);
		group.add(target);
		final boolean caster = body.getPlayerClass().isMage();
		double seconds = 0;
		double taken = 0;
		final double[] dps = new double[group.size()];
		final double[] kill = new double[group.size()];
		for (int i = 0; i < group.size(); i++)
		{
			final Monster monster = group.get(i);
			final double physical = (70 * body.getPAtk(monster) * (body.getPAtkSpd() / 500)) / Math.max(1, monster.getPDef(body));
			final double magical = caster ? ((91 * Math.sqrt(body.getMAtk(monster, null)) * 50 / 3) / Math.max(1, monster.getMDef(body, null))) : 0;
			kill[i] = monster.getCurrentHp() / Math.max(0.01, Math.max(physical, magical));
			dps[i] = (70 * monster.getPAtk(body) * (monster.getPAtkSpd() / 500)) / Math.max(1, body.getPDef(monster));
		}
		for (int i = 0; i < group.size(); i++)
		{
			for (int j = i; j < group.size(); j++)
			{
				taken += dps[j] * kill[i];
			}
			seconds += kill[i];
		}
		return (quest ? "quest monster " : "") + target.getName() + " (level " + target.getLevel() + ") with " + joined.size() + " joining: " + Math.round(seconds) + " s to kill them all, takes "
			+ Math.round(taken) + " damage against " + Math.round(body.getCurrentHp()) + " HP (lost above " + Math.round(body.getCurrentHp() * PhantomFightRules.HP_BUDGET) + "); its body: level " + body.getLevel()
			+ ", max HP " + body.getMaxHp() + ", P.Atk " + body.getPAtk(null) + ", Atk.Spd " + body.getPAtkSpd() + ", M.Atk " + body.getMAtk(null, null) + ", P.Def " + body.getPDef(null) + ", weapon "
			+ ((body.getActiveWeaponItem() == null) ? "none" : body.getActiveWeaponItem().getName());
	}

	/** The monsters within range of a point, from the world regions around it (above speed 1 from the tick's cached list of each region, without those the sim's world does not list). */
	static List<Monster> monsters(int x, int y, int z, int range)
	{
		final List<Monster> out = new ArrayList<>();
		final WorldRegion region = World.getInstance().getRegion(x, y, z);
		if (region == null)
		{
			return out;
		}
		final boolean fast = ColdWorld.fast();
		final long now = fast ? LivingClock.now() : 0L;
		for (WorldRegion near : region.getSurroundingRegions())
		{
			if (fast)
			{
				for (Monster m : ColdWorld.monstersIn(near, now))
				{
					if ((m.getInstanceId() == 0) && ((((long) (m.getX() - x) * (m.getX() - x)) + ((long) (m.getY() - y) * (m.getY() - y))) <= ((long) range * range)) && ColdWorld.listed(m, now)) // squared distance: the same test as hypot <= range for whole numbers
					{
						out.add(m);
					}
				}
				continue;
			}
			for (WorldObject o : near.getVisibleObjects())
			{
				if ((o instanceof Monster m) && (m.getInstanceId() == 0) && (Math.hypot(m.getX() - x, m.getY() - y) <= range))
				{
					out.add(m);
				}
			}
		}
		return out;
	}
}
