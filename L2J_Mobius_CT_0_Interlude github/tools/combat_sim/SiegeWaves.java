import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import org.l2jmobius.gameserver.config.GeoEngineConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.xml.DoorData;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.pathfinding.GeoLocation;
import org.l2jmobius.gameserver.geoengine.pathfinding.PathFinding;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Siege wave profiles (siege_waves.tsv, LivingSieges): the guards a clan meets on its way into each castle, wave by wave, by the guards' own AI.
 * <ul>
 * <li>The way in: from outside the outer gate, through it, across the courtyard, through the inner gate, to the artifact (Doors.xml gates nearest the
 * artifact, the first Artefact in spawns/Castles), each leg walked by the server's pathfinding on the geodata.</li>
 * <li>Every other door of the castle the way crosses (the keep's doors; DoorData.checkIfDoorsBetween on each step, single face as movement checks it) is a gate too, broken where it is met.</li>
 * <li>The attackers advance a step at a time, as players pull: at each step, a guard takes on an attacker within its reach that it can see. Its reach is the
 * longer of two live rules, read off a body of the guard ({@link #reach}): SiegeGuardAI.thinkActive (forEachVisibleObjectInRange(_attackRange), _attackRange =
 * getPhysicalAttackRange(), taken with the server fix the model assumes, fix/server-and-hot-bot-fixes: an armed npc uses its template attack range, where
 * CreatureStat.getPhysicalAttackRange's weapon branch gave it 0; {@link #attackRange}) and the ai.others.SiegeGuards script's AggroCheckTask (every 3 s, an
 * idle guard hates the first Playable within getAggroRange(), the template's ai aggroRange, that it can see: GeoEngine.canSeeTarget, doors included).</li>
 * <li>A guard SiegeGuards.onSpawn roots (not SWORD or POLE: BOW and BLUNT) still joins its wave, but lands plain hits only when the route passes within its hit
 * range (in_reach).</li>
 * <li>The way out is scanned only as far as the guards inside the castle's siege zone reach (Castle.getZone, castle_siege.xml).</li>
 * <li>A fighting guard calls in an idle guard of its clan within 1000 of it, when the attacker is within 1500 of that guard, less than 600 above or below it,
 * and in its sight (SiegeGuardAI's call); the guards it calls call in turn. Each round of calls arrives as its own wave, after the first takers.</li>
 * <li>Sight is the server's: the geodata (GeoEngine.canSeeTarget) and the closed doors between (DoorData.checkIfDoorsBetween): the castle's walls always,
 * the outer gate until it is broken, the inner gate until it is broken.</li>
 * <li>The route is sampled about every 100 units: the first leg every 100 units of the way out from the outer gate, the others evenly from the gate they
 * start at, so moving the flag moves no sample point (FLAG_OUT=n fixes the flag n out, a check that only the flag and walk columns move).</li>
 * <li>A gate is a wave of its own: the team breaks it (its HP and defences from Doors.xml), it does not fight back.</li>
 * <li>Last, the keep's guards that respawn within the 3 minutes of the Seal of Ruler (castle_siege_guards respawnDelay) come back while the leader engraves.</li>
 * </ul>
 * <li>The clan's flag (where the way in starts, and where its fallen members come back): the first sample point on the way, coming from outside along
 * the way out from the outer gate (pathfound toward the line from the inner gate out through it), that no guard reaches: none takes on an attacker there (its attack range, in its sight, with every door
 * shut: SiegeGuardAI.thinkActive's aggro), so none calls for help there either (SiegeGuardAI calls only from thinkAttack, for the target it fights).</li>
 * Output: siege_waves.tsv  castle_id, castle, artifact_x, artifact_y, artifact_z, wave (1 = first met), npc_id (a door id for a gate), count, door_hp, door_pdef,
 * door_mdef, walk (the way from the clan's flag to where the wave is met, along the route, measured flat), flag_x, flag_y, flag_z, flag_out (the flag's
 * distance out from the middle of the outer gate), in_reach (of the row's guards, how many land plain hits: a rooted guard only when the route up to where
 * its wave is met passes within its standing hit range; 0 for a gate), skill_reach (of the row's guards, how many cast each of its active skills out of
 * melee, every cast cycle, skill:count comma separated: a rooted guard out of its hit range when that part of the route passes within the skill's cast
 * range; "-" for a gate or a guard with no active skill), skill_melee (the same for the guards in melee, which cast at SiegeGuardAI's in-melee chance: every
 * guard that walks to its target, and a rooted guard within its hit range, when the skill's cast range covers that distance)
 * The guards' reach comes from their bodies (NpcData, the configs) and their clans from the npc templates (data/stats/npcs: ai clanList).
 * Run from dist/game with the compiled core on the classpath: java -cp CLASSES:LIBS:. SiegeWaves ../../tools/combat_sim/siege_waves.tsv
 */
public class SiegeWaves
{
	static final double HELP_RANGE = 1000; // SiegeGuardAI: getVisibleObjectsInRange(_actor, Creature.class, 1000)
	static final double HELP_TARGET_RANGE = 1500; // target.isInsideRadius3D(npc, 1500)
	static final int HELP_HEIGHT = 600; // Math.abs(target.getZ() - npc.getZ()) < 600
	static final int ENGRAVE_S = 180; // Seal of Ruler hitTime 180000
	static final int STEP = 100; // the route is sampled every 100 units

	record Door(int id, String name, int[] xs, int[] ys, int z, int zMin, int zMax, double hp, double pDef, double mDef, boolean wall)
	{
		int cx()
		{
			return (xs[0] + xs[1] + xs[2] + xs[3]) / 4;
		}

		int cy()
		{
			return (ys[0] + ys[1] + ys[2] + ys[3]) / 4;
		}
	}

	/**
	 * A castle guard.
	 * @param range its reach (who it takes on, {@link #reach})
	 * @param rooted whether ai/others/SiegeGuards.onSpawn roots it (its template's base attack type is not SWORD or POLE: the BOW and BLUNT guards)
	 * @param hitRange how far from its spot it lands a plain hit on an attacker standing to fight its wave (SiegeGuardAI.attackPrepare: its attack range +
	 *            its collision radius + the attacker's; its + 50 on a target that isMoving() is left out: the attackers walk only while they pull, and fight
	 *            each wave standing where it is met)
	 * @param skills its active skills, skill id to cast range (every one: the effect handlers that tell a damage skill are scripts this tool does not load, so
	 *            LivingSieges keeps only the damage ones, as LivingPopulationManager.skillStrikes takes them):
	 *            SiegeGuardAI.attackPrepare casts one only when its flat distance to the attacker (calculateDistance2D) is at most the skill's cast range (no
	 *            collision radii, no moving bonus: both its checks, distance <= castRange and castRange >= distance); out of melee (distance > its hit range)
	 *            only a skill of cast range over 70, every think; in melee only on a 6 in 100 roll a think
	 */
	record Guard(int npc, int x, int y, int z, int respawn, double range, Set<String> clans, boolean rooted, double hitRange, Map<Integer, Integer> skills)
	{
	}

	static final String[][] CASTLES = { { "1", "Gludio", "gludio" }, { "2", "Dion", "dion" }, { "3", "Giran", "giran" }, { "4", "Oren", "oren" }, { "5", "Aden", "aden" }, { "6", "Innadril", "innadrile" }, { "7", "Goddard", "godad" }, { "8", "Rune", "rune" }, { "9", "Schuttgart", "schutt" } };

	public static void main(String[] args) throws Exception
	{
		org.l2jmobius.gameserver.config.ConfigLoader.init("config");
		ServerConfig.DATAPACK_ROOT = new File(".");
		org.l2jmobius.gameserver.config.custom.FakePlayersConfig.FAKE_PLAYERS_ENABLED = false; // fake player templates look their names up in the database; none are guards
		org.l2jmobius.gameserver.data.xml.SkillData.getInstance();
		org.l2jmobius.gameserver.data.xml.ItemData.getInstance();
		org.l2jmobius.gameserver.data.xml.NpcData.getInstance();
		final GeoEngine geo = GeoEngine.getInstance();
		final List<Door> doors = doors();
		final Map<Integer, double[]> rows = monsters(); // npc -> {template attack range}, clans kept apart
		final String flagOverride = System.getenv("FLAG_OUT"); // a check: a fixed flag distance, to see that only the flag and walk columns move
		final Map<Integer, Set<String>> clans = MONSTER_CLANS;
		final Map<String, int[]> artifacts = artifacts();
		final String sql = Files.readString(Path.of("../db_installer/sql/game/castle_siege_guards.sql"));
		final Map<Integer, org.l2jmobius.gameserver.model.zone.form.ZoneNPoly> zones = siegeZones();
		// The widest attacker (SiegeGuardAI.attackPrepare adds the target's collision radius): the largest of the player templates'.
		double attackerRadius = 0;
		for (org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass pc : org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass.values())
		{
			final org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate t = org.l2jmobius.gameserver.data.xml.PlayerTemplateData.getInstance().getTemplate(pc);
			if (t != null)
			{
				attackerRadius = Math.max(attackerRadius, t.getCollisionRadius());
			}
		}
		System.out.println("attacker collision radius (largest player template): " + attackerRadius);
		final List<String> out = new ArrayList<>();
		out.add("castle_id\tcastle\tartifact_x\tartifact_y\tartifact_z\twave\tnpc_id\tcount\tdoor_hp\tdoor_pdef\tdoor_mdef\twalk\tflag_x\tflag_y\tflag_z\tflag_out\tin_reach\tskill_reach\tskill_melee");
		for (String[] castle : CASTLES)
		{
			final int castleId = Integer.parseInt(castle[0]);
			final int[] art = artifacts.get(castle[1]);
			final List<Guard> guards = new ArrayList<>();
			final Matcher m = Pattern.compile("\\((\\d+),\\s*(\\d+),\\s*(\\d+),\\s*(-?\\d+),\\s*(-?\\d+),\\s*(-?\\d+),\\s*(-?\\d+),\\s*(\\d+),\\s*(\\d+)\\)").matcher(sql);
			while (m.find())
			{
				if ((Integer.parseInt(m.group(1)) == castleId) && m.group(9).equals("0"))
				{
					final int npc = Integer.parseInt(m.group(3));
					final org.l2jmobius.gameserver.model.actor.templates.NpcTemplate template = org.l2jmobius.gameserver.data.xml.NpcData.getInstance().getTemplate(npc);
					final org.l2jmobius.gameserver.model.item.type.WeaponType type = template.getBaseAttackType();
					final boolean rooted = (type != org.l2jmobius.gameserver.model.item.type.WeaponType.SWORD) && (type != org.l2jmobius.gameserver.model.item.type.WeaponType.POLE);
					final Map<Integer, Integer> skills = new java.util.TreeMap<>();
					for (org.l2jmobius.gameserver.model.skill.Skill skill : template.getSkills().values())
					{
						if (!skill.isPassive())
						{
							skills.put(skill.getId(), skill.getCastRange());
						}
					}
					guards.add(new Guard(npc, Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5)), Integer.parseInt(m.group(6)), Integer.parseInt(m.group(8)), reach(npc, rows.get(npc)[0]), clans.get(npc), rooted, attackRange(npc) + template.getCollisionRadius() + attackerRadius, skills));
				}
			}
			final List<Door> own = new ArrayList<>();
			for (Door d : doors)
			{
				if (d.name().startsWith(castle[2] + "_castle_"))
				{
					own.add(d);
				}
			}
			// The route is walked with the castle's doors open (the attackers break what stands in their way; the walls stay): the pathfinding stops at closed
			// doors (DoorData.checkIfDoorsBetween). Every door the route then crosses is a gate on the way.
			for (Door d : own)
			{
				final org.l2jmobius.gameserver.model.actor.instance.Door live = DoorData.getInstance().getDoor(d.id());
				if ((live != null) && !d.wall())
				{
					live.setOpen(true);
				}
			}
			// The inner gate: the inner door nearest the artifact, with its other halves (the inner doors next to it); the outer gate likewise from the inner gate.
			final List<Door> inner = gate(own, "_inner_", art[0], art[1]);
			final Door innerFirst = inner.get(0);
			final List<Door> outer = gate(own, "_outter_", innerFirst.cx(), innerFirst.cy());
			final int[] innerAt = { mid(inner, true), mid(inner, false), geo.getHeight(mid(inner, true), mid(inner, false), innerFirst.z()) };
			final int[] outerAt = { mid(outer, true), mid(outer, false), geo.getHeight(mid(outer, true), mid(outer, false), outer.get(0).z()) };
			final double dx = outerAt[0] - innerAt[0];
			final double dy = outerAt[1] - innerAt[1];
			final double len = Math.max(1, Math.hypot(dx, dy));
			final Set<Door> shut = new HashSet<>(own); // before the siege every door and wall of the castle stands shut
			// The farthest out any guard could reach: a guard's distance from the gate plus its reach, over the guards inside the castle's siege zone (rows
			// of the castle's that stand outside it, such as Dion's ~134 km and Gludio's ~5 km out, would stretch the way out past where pathfinding finds a way).
			final org.l2jmobius.gameserver.model.zone.form.ZoneNPoly zone = zones.get(castleId);
			double farthest = 0;
			int outside = 0;
			for (Guard g : guards)
			{
				if ((zone != null) && !zone.isInsideZone(g.x(), g.y(), g.z()))
				{
					outside++;
					continue;
				}
				farthest = Math.max(farthest, Math.hypot(Math.hypot(g.x() - outerAt[0], g.y() - outerAt[1]), g.z() - outerAt[2]) + g.range());
			}
			System.out.println(castle[1] + ": siege zone " + ((zone == null) ? "NOT FOUND" : "found") + ", " + outside + " of " + guards.size() + " guards outside it left out of the way-out scan, farthest reach " + Math.round(farthest));
			// The way out from the outer gate to past the farthest reach (sampled from the gate, so its sample points are the gate's alone), searched from the far
			// end in; the flag is one sample out from the first point a guard reaches. The first leg is this way from the flag in.
			// shortcut: even capped to the siege zone the way out is 6.2-11.5 km (a guard at the castle's far side, its distance from the gate plus its 1000
			//            aggro range), longer than the server's pathfinding reaches (GeoEngine.ini PathFindBuffers, largest 500 cells: PathFinding.alloc needs
			//            64 + 2 x the cells across, so about 3.5 km), so it is the straight line from the gate (logged "NOT pathfound"); upgrade by scanning
			//            each guard's reach outward along the way out (its offset projected on it plus its reach) or by pathing the way out in pieces.
			final int farOut = ((int) Math.ceil(farthest / STEP) + 1) * STEP;
			final int fx = (int) (outerAt[0] + ((dx / len) * farOut));
			final int fy = (int) (outerAt[1] + ((dy / len) * farOut));
			final List<int[]> way = sampleFrom(geo, outerAt, new int[] { fx, fy, geo.getHeight(fx, fy, outerAt[2]) });
			int flagAt = 1;
			for (int k = way.size() - 1; k >= 1; k--)
			{
				if (!engage(geo, guards, new HashSet<>(), List.of(way.get(k)), shut).isEmpty())
				{
					flagAt = Math.min(way.size() - 1, k + 1);
					break;
				}
			}
			if (flagOverride != null)
			{
				flagAt = Math.min(way.size() - 1, Math.max(1, Integer.parseInt(flagOverride) / STEP));
			}
			final int[] start = way.get(flagAt);
			final int flagOut = (int) Math.round(Math.hypot(start[0] - outerAt[0], start[1] - outerAt[1]));
			final List<int[]> firstLeg = reversed(way.subList(0, flagAt + 1));
			final int[] foot = engraveSpot(geo, innerAt, art);
			final int[][] legs = { start, outerAt, innerAt, foot };
			final Set<Door> closed = new java.util.LinkedHashSet<>(own); // in Doors.xml order: the door met first on a step is the same every run
			final Set<Guard> gone = new HashSet<>();
			final String head = castleId + "\t" + castle[1] + "\t" + art[0] + "\t" + art[1] + "\t" + art[2] + "\t";
			final String flag = "\t" + start[0] + "\t" + start[1] + "\t" + start[2] + "\t" + flagOut;
			int wave = 0;
			double walked = 0; // along the route from the start (the flag)
			int[] prev = start;
			int doorsOnWay = 0;
			List<Guard> last = List.of();
			final boolean wayFound = PathFinding.getInstance().findPath(outerAt[0], outerAt[1], outerAt[2], fx, fy, geo.getHeight(fx, fy, outerAt[2]), 0, true) != null;
			final StringBuilder summary = new StringBuilder(castle[1] + ": way out " + farOut + " " + (wayFound ? "pathfound" : "NOT pathfound (straight line)") + "; flag " + flagOut + " out;");
			final List<int[]> route = new ArrayList<>(); // every point the way in passes, for the rooted guards' reach
			route.add(start);
			final List<Object[]> pending = new ArrayList<>(); // a guard row's line, the guards of its wave and where on the route it is met: its reach columns are filled once the route is known
			for (int leg = 0; leg < 3; leg++)
			{
				final List<int[]> path = (leg == 0) ? new ArrayList<>(firstLeg) : sample(geo, legs[leg], legs[leg + 1]);
				if (leg == 2)
				{
					path.add(art); // the last steps up to the artifact
				}
				final List<Door> gateDoors = (leg == 0) ? outer : (leg == 1) ? inner : List.of();
				final List<Guard> all = new ArrayList<>();
				int rounds = 0;
				// The leg in pieces, cut at each closed door it crosses (not its own gate): the guards met before the door, then the door to break.
				List<int[]> piece = new ArrayList<>();
				final List<Double> pieceWalk = new ArrayList<>();
				final List<Integer> pieceRoute = new ArrayList<>(); // each piece point's index on the route
				for (int[] q : path)
				{
					// Measured flat, as Creature.moveToLocation times a walk (distance = Math.hypot(dx, dy)): a sample on another geodata layer (Goddard's and
					// Schuttgart's flag, a few hundred below the route) adds no walk.
					walked += Math.hypot(q[0] - prev[0], q[1] - prev[1]);
					route.add(q);
					Door crossed = null;
					for (Door d : closed)
					{
						if (!d.wall() && !gateDoors.contains(d) && crosses(d, prev[0], prev[1], prev[2], q[0], q[1], q[2], false))
						{
							crossed = d;
							break;
						}
					}
					prev = q;
					if (crossed == null)
					{
						piece.add(q);
						pieceWalk.add(walked);
						pieceRoute.add(route.size() - 1);
						continue;
					}
					for (Round round : engage(geo, guards, gone, piece, closed))
					{
						wave++;
						rounds++;
						for (Map.Entry<Integer, Integer> e : counts(round.guards()).entrySet())
						{
							out.add(head + wave + "\t" + e.getKey() + "\t" + e.getValue() + "\t0\t0\t0\t" + Math.round(pieceWalk.get(round.at())) + flag);
							pending.add(new Object[] { out.size() - 1, e.getKey(), round.guards(), pieceRoute.get(round.at()) });
						}
						all.addAll(round.guards());
						gone.addAll(round.guards());
					}
					wave++;
					doorsOnWay++;
					out.add(head + wave + "\t" + crossed.id() + "\t1\t" + crossed.hp() + "\t" + crossed.pDef() + "\t" + crossed.mDef() + "\t" + Math.round(walked) + flag + "\t0\t-\t-");
					closed.remove(crossed);
					piece = new ArrayList<>();
					pieceWalk.clear();
					pieceRoute.clear();
					piece.add(q);
					pieceWalk.add(walked);
					pieceRoute.add(route.size() - 1);
				}
				for (Round round : engage(geo, guards, gone, piece, closed))
				{
					wave++;
					rounds++;
					for (Map.Entry<Integer, Integer> e : counts(round.guards()).entrySet())
					{
						out.add(head + wave + "\t" + e.getKey() + "\t" + e.getValue() + "\t0\t0\t0\t" + Math.round(pieceWalk.get(round.at())) + flag);
						pending.add(new Object[] { out.size() - 1, e.getKey(), round.guards(), pieceRoute.get(round.at()) });
					}
					all.addAll(round.guards());
					gone.addAll(round.guards());
				}
				summary.append(" leg ").append(leg + 1).append(" ").append(all.size()).append(" in ").append(rounds).append(" rounds;");
				last = all;
				if (leg < 2)
				{
					// The gate at the end of the leg: broken, it is open from now on.
					final Door broken = gateDoors.get(0);
					wave++;
					out.add(head + wave + "\t" + broken.id() + "\t1\t" + broken.hp() + "\t" + broken.pDef() + "\t" + broken.mDef() + "\t" + Math.round(walked) + flag + "\t0\t-\t-");
					closed.removeAll(gateDoors);
				}
			}
			final List<Guard> back = new ArrayList<>();
			for (Guard g : last)
			{
				if (g.respawn() <= ENGRAVE_S)
				{
					back.add(g);
				}
			}
			if (!back.isEmpty())
			{
				wave++;
				for (Map.Entry<Integer, Integer> e : counts(back).entrySet())
				{
					out.add(head + wave + "\t" + e.getKey() + "\t" + e.getValue() + "\t0\t0\t0\t" + Math.round(walked) + flag);
					pending.add(new Object[] { out.size() - 1, e.getKey(), back, route.size() - 1 }); // met while the leader engraves, at the route's end
				}
			}
			// in_reach: of a row's guards, those that land plain hits: every guard that walks to its target, a rooted one only when the route up to where its
			// wave is met passes within its hitRange of its spot (flat, as attackPrepare measures: calculateDistance2D). The wave is fought where it is met
			// (the attackers walk on only once it is down), so later legs of the route do not count; a rooted guard the route passed within reach of before
			// that point had them in reach on the way. Its reach is the standing one (no + 50 for a moving target: the fight is fought standing). skill_reach and
			// skill_melee: of a row's guards, those that cast each skill out of melee and in melee (SiegeGuardAI.attackPrepare): a guard that walks to its
			// target fights in melee; a rooted guard is in melee when it lands plain hits (in_reach), and casts in melee when the skill's cast range covers the
			// nearest the route came (castRange >= distance), out of melee when the route came within the cast range and the range is over 70.
			int rootedOut = 0;
			for (Object[] row : pending)
			{
				final List<int[]> upTo = route.subList(0, (Integer) row[3] + 1);
				int inReach = 0;
				final Map<Integer, Integer> casting = new java.util.TreeMap<>();
				final Map<Integer, Integer> melee = new java.util.TreeMap<>();
				for (Guard g : (List<Guard>) row[2])
				{
					if (g.npc() != (Integer) row[1])
					{
						continue;
					}
					final double near = g.rooted() ? nearest(upTo, g) : 0.0;
					final boolean inMelee = !g.rooted() || (near <= g.hitRange());
					if (inMelee)
					{
						inReach++;
					}
					else
					{
						rootedOut++;
					}
					for (Map.Entry<Integer, Integer> skill : g.skills().entrySet())
					{
						// A cast range of 0 or less (a self-centred skill) never passes SiegeGuardAI's distance <= castRange: counted for nobody. A guard that walks
						// to its target stands within its hit range, which every castle guard skill's cast range covers (SWORD and POLE guards hit from
						// 120 or less, the guards' active skills reach 600 and more: the run prints both).
						final int range = skill.getValue();
						final boolean castsInMelee = inMelee && (range > 0) && (near <= range);
						final boolean castsOut = !inMelee && (range > 70) && (near <= range);
						casting.merge(skill.getKey(), castsOut ? 1 : 0, Integer::sum);
						melee.merge(skill.getKey(), castsInMelee ? 1 : 0, Integer::sum);
					}
				}
				out.set((Integer) row[0], out.get((Integer) row[0]) + "\t" + inReach + "\t" + skillCounts(casting) + "\t" + skillCounts(melee));
			}
			summary.append(" rooted out of reach ").append(rootedOut).append(";");
			summary.append(" respawn ").append(back.size()).append("; doors on the way ").append(doorsOnWay).append("; route ").append(Math.round(walked)).append("; never met ").append(guards.size() - gone.size()).append(" of ").append(guards.size());
			System.out.println(summary);
		}
		Files.write(Path.of(args[0]), out);
		// The castle guards' active skills and cast ranges, as the skill_reach column judges them.
		final Map<Integer, Map<Integer, Integer>> kinds = new java.util.TreeMap<>();
		for (String line : out.subList(1, out.size()))
		{
			final int npc = Integer.parseInt(line.split("\t")[6]);
			final org.l2jmobius.gameserver.model.actor.templates.NpcTemplate t = org.l2jmobius.gameserver.data.xml.NpcData.getInstance().getTemplate(npc);
			if ((t != null) && !kinds.containsKey(npc))
			{
				final Map<Integer, Integer> skills = new java.util.TreeMap<>();
				for (org.l2jmobius.gameserver.model.skill.Skill skill : t.getSkills().values())
				{
					if (!skill.isPassive())
					{
						skills.put(skill.getId(), skill.getCastRange());
					}
				}
				kinds.put(npc, skills);
			}
		}
		System.out.println("guard active skills (id=cast range): " + kinds);
	}

	/**
	 * The leg pulled the way players pull: step by step along the way in; at each step the guards that newly take on the attackers there (attack range, in sight),
	 * then each round of the calls they make, with the attackers at that step. Each pull's takers and each of its call rounds are waves, in the order met, with
	 * the step they were met at.
	 */
	record Round(List<Guard> guards, int at)
	{
	}

	static List<Round> engage(GeoEngine geo, List<Guard> guards, Set<Guard> gone, List<int[]> path, Set<Door> closed)
	{
		final List<Round> rounds = new ArrayList<>();
		final Set<Guard> fighting = new HashSet<>(gone);
		for (int at = 0; at < path.size(); at++)
		{
			final int[] q = path.get(at);
			List<Guard> round = new ArrayList<>();
			for (Guard g : guards)
			{
				if (!fighting.contains(g) && (dist(g, q) <= g.range()) && sees(geo, g, q, closed))
				{
					round.add(g);
				}
			}
			fighting.addAll(round);
			while (!round.isEmpty())
			{
				rounds.add(new Round(round, at));
				final List<Guard> next = new ArrayList<>();
				for (Guard caller : round)
				{
					for (Guard h : guards)
					{
						if (fighting.contains(h) || next.contains(h))
						{
							continue;
						}
						if ((Math.hypot(Math.hypot(h.x() - caller.x(), h.y() - caller.y()), h.z() - caller.z()) <= HELP_RANGE) && sameClan(caller, h) && (Math.abs(q[2] - h.z()) < HELP_HEIGHT) && (dist(h, q) <= HELP_TARGET_RANGE) && sees(geo, h, q, closed))
						{
							next.add(h);
						}
					}
				}
				fighting.addAll(next);
				round = next;
			}
		}
		return rounds;
	}


	/**
	 * Where the route into the keep ends: the floor point nearest the artifact that the pathfinding reaches from the inner gate (the artifact stands on a dais
	 * the pathfinding does not climb; the last steps up to it are walked straight). The artifact itself if none is found within 400.
	 */
	static int[] engraveSpot(GeoEngine geo, int[] from, int[] art)
	{
		for (int r = 0; r <= 400; r += 50)
		{
			for (int k = 0; k < ((r == 0) ? 1 : 16); k++)
			{
				final int x = (int) (art[0] + (r * Math.cos((Math.PI * k) / 8)));
				final int y = (int) (art[1] + (r * Math.sin((Math.PI * k) / 8)));
				for (int dz : new int[] { 0, -100, -200 })
				{
					final int z = geo.getHeight(x, y, art[2] + dz);
					if (PathFinding.getInstance().findPath(from[0], from[1], from[2], x, y, z, 0, true) != null)
					{
						return new int[] { x, y, z };
					}
				}
			}
		}
		System.out.println("  no reachable floor by the artifact at " + java.util.Arrays.toString(art));
		return art;
	}

	/** Npc.isInMyClan asked of the helper: it is of every clan, or shares one with the caller. */
	static boolean sameClan(Guard caller, Guard helper)
	{
		if (helper.clans().contains("ALL"))
		{
			return true;
		}
		for (String c : helper.clans())
		{
			if (caller.clans().contains(c))
			{
				return true;
			}
		}
		return false;
	}

	/** GeoEngine.canSeeTarget(x, y, z, tx, ty, tz, instance): no closed door between (DoorData.checkIfDoorsBetween with its double face check), then the geodata. */
	static boolean sees(GeoEngine geo, Guard g, int[] q, Set<Door> closed)
	{
		for (Door d : closed)
		{
			if (crosses(d, g.x(), g.y(), g.z(), q[0], q[1], q[2], true))
			{
				return false;
			}
		}
		return geo.canSeeTarget(g.x(), g.y(), g.z(), q[0], q[1], q[2]);
	}

	/**
	 * DoorData.checkIfDoorsBetween for one door: the line crosses one of its faces (doubleFaceCheck false, as movement checks it: Creature.moveToLocation,
	 * GeoEngine.canMoveToTarget and getValidLocation) or two of them (true, as sight checks it: GeoEngine.canSeeTarget) between its lowest and highest z.
	 */
	static boolean crosses(Door d, int x, int y, int z, int tx, int ty, int tz, boolean doubleFace)
	{
		boolean face = false;
		for (int i = 0; i < 4; i++)
		{
			final int j = ((i + 1) < 4) ? i + 1 : 0;
			final int den = ((ty - y) * (d.xs()[i] - d.xs()[j])) - ((tx - x) * (d.ys()[i] - d.ys()[j]));
			if (den == 0)
			{
				continue;
			}
			final float m1 = (float) (((d.xs()[j] - d.xs()[i]) * (y - d.ys()[i])) - ((d.ys()[j] - d.ys()[i]) * (x - d.xs()[i]))) / den;
			final float m2 = (float) (((tx - x) * (y - d.ys()[i])) - ((ty - y) * (x - d.xs()[i]))) / den;
			if ((m1 >= 0) && (m1 <= 1) && (m2 >= 0) && (m2 <= 1))
			{
				final int iz = Math.round(z + (m1 * (tz - z)));
				if ((iz > d.zMin()) && (iz < d.zMax()))
				{
					if (!doubleFace || face)
					{
						return true;
					}
					face = true;
				}
			}
		}
		return false;
	}

	/** @return skill:count comma separated, "-" for none */
	static String skillCounts(Map<Integer, Integer> counts)
	{
		final StringBuilder out = new StringBuilder();
		for (Map.Entry<Integer, Integer> e : counts.entrySet())
		{
			out.append((out.length() == 0) ? "" : ",").append(e.getKey()).append(':').append(e.getValue());
		}
		return (out.length() == 0) ? "-" : out.toString();
	}

	/** @return the guard's flat distance to the nearest point of the route (each piece between two route points, not only the points) */
	static double nearest(List<int[]> route, Guard g)
	{
		double best = Double.MAX_VALUE;
		for (int i = 1; i < route.size(); i++)
		{
			final int[] a = route.get(i - 1);
			final int[] b = route.get(i);
			final double dx = b[0] - a[0];
			final double dy = b[1] - a[1];
			final double len2 = (dx * dx) + (dy * dy);
			final double t = (len2 <= 0) ? 0 : Math.max(0, Math.min(1, (((g.x() - a[0]) * dx) + ((g.y() - a[1]) * dy)) / len2));
			best = Math.min(best, Math.hypot(g.x() - (a[0] + (t * dx)), g.y() - (a[1] + (t * dy))));
		}
		return best;
	}

	static double dist(Guard g, int[] q)
	{
		return Math.sqrt(Math.pow(g.x() - q[0], 2) + Math.pow(g.y() - q[1], 2) + Math.pow(g.z() - q[2], 2));
	}

	static final Map<Integer, Double> REACH = new HashMap<>();

	/**
	 * A guard's reach, live: the longer of its physical attack range (SiegeGuardAI.thinkActive's aggro) and its aggro range (the SiegeGuards script's
	 * AggroCheckTask), read off a Defender body of its template as the server builds it. Printed once per kind next to the template's attack range.
	 */
	static double reach(int npcId, double templateRange)
	{
		return REACH.computeIfAbsent(npcId, id ->
		{
			final org.l2jmobius.gameserver.model.actor.instance.Defender body = new org.l2jmobius.gameserver.model.actor.instance.Defender(org.l2jmobius.gameserver.data.xml.NpcData.getInstance().getTemplate(id));
			final int physical = attackRange(id);
			final int aggro = body.getAggroRange();
			System.out.println("  guard " + id + " (" + body.getTemplate().getBaseAttackType() + ", rhand " + body.getTemplate().getRHandId() + "): template attack range " + Math.round(templateRange) + ", unfixed live getPhysicalAttackRange " + body.getPhysicalAttackRange() + ", fixed attack range " + physical + ", live getAggroRange " + aggro);
			return "template".equals(System.getenv("REACH")) ? templateRange : (double) Math.max(physical, aggro); // REACH=template: a check against the old rule
		});
	}

	/**
	 * A guard's physical attack range with the server fix the model assumes (fix/server-and-hot-bot-fixes: armed NPCs use the template attack range, where
	 * CreatureStat.getPhysicalAttackRange gave an npc holding a weapon a base of 0): the template's base attack range through Stat.POWER_ATTACK_RANGE.
	 */
	static int attackRange(int npcId)
	{
		final org.l2jmobius.gameserver.model.actor.instance.Defender body = new org.l2jmobius.gameserver.model.actor.instance.Defender(org.l2jmobius.gameserver.data.xml.NpcData.getInstance().getTemplate(npcId));
		return (int) body.getStat().calcStat(org.l2jmobius.gameserver.model.stats.Stat.POWER_ATTACK_RANGE, body.getTemplate().getBaseAttackRange(), null, null);
	}

	static List<int[]> reversed(List<int[]> path)
	{
		final List<int[]> out = new ArrayList<>(path);
		java.util.Collections.reverse(out);
		return out;
	}

	/** The server's pathfinding way from a to b (PathFinding.findPath, the gates counted open), its corners; a straight line when it finds none. */
	static List<int[]> corners(int[] a, int[] b)
	{
		final List<int[]> corners = new ArrayList<>();
		corners.add(a);
		final List<GeoLocation> way = PathFinding.getInstance().findPath(a[0], a[1], a[2], b[0], b[1], b[2], 0, true);
		if (way != null)
		{
			for (GeoLocation p : way)
			{
				corners.add(new int[] { p.getX(), p.getY(), p.getZ() });
			}
		}
		corners.add(b);
		return corners;
	}

	/**
	 * The leg as a player walks it (the gates' legs, which start at a gate): the pathfinding way, each corner-to-corner piece cut in even samples about STEP
	 * apart, each point on the geodata's ground.
	 */
	static List<int[]> sample(GeoEngine geo, int[] a, int[] b)
	{
		final List<int[]> corners = corners(a, b);
		final List<int[]> out = new ArrayList<>();
		for (int c = 1; c < corners.size(); c++)
		{
			final int[] from = corners.get(c - 1);
			final int[] to = corners.get(c);
			final int n = Math.max(1, (int) (Math.hypot(to[0] - from[0], to[1] - from[1]) / STEP));
			for (int k = (c == 1) ? 0 : 1; k <= n; k++)
			{
				final int x = from[0] + (((to[0] - from[0]) * k) / n);
				final int y = from[1] + (((to[1] - from[1]) * k) / n);
				final int z = from[2] + (((to[2] - from[2]) * k) / n);
				out.add(new int[] { x, y, geo.getHeight(x, y, z) });
			}
		}
		return out;
	}

	/**
	 * The way out from the outer gate (a) toward b: the pathfinding way, sampled every STEP units of the way from a (the last point is b), so the k-th sample
	 * is fixed by a and the direction alone, wherever the flag ends up on it.
	 */
	static List<int[]> sampleFrom(GeoEngine geo, int[] a, int[] b)
	{
		final List<int[]> corners = corners(a, b);
		final List<int[]> out = new ArrayList<>();
		out.add(new int[] { a[0], a[1], geo.getHeight(a[0], a[1], a[2]) });
		double next = STEP; // the way from a at which the next sample falls
		double done = 0; // the way from a to the start of this corner
		for (int c = 1; c < corners.size(); c++)
		{
			final int[] from = corners.get(c - 1);
			final int[] to = corners.get(c);
			final double piece = Math.hypot(to[0] - from[0], to[1] - from[1]);
			while (next <= (done + piece))
			{
				final double f = (next - done) / piece;
				final int x = (int) Math.round(from[0] + ((to[0] - from[0]) * f));
				final int y = (int) Math.round(from[1] + ((to[1] - from[1]) * f));
				final int z = (int) Math.round(from[2] + ((to[2] - from[2]) * f));
				out.add(new int[] { x, y, geo.getHeight(x, y, z) });
				next += STEP;
			}
			done += piece;
		}
		final int[] last = out.get(out.size() - 1);
		if ((last[0] != b[0]) || (last[1] != b[1]))
		{
			out.add(new int[] { b[0], b[1], geo.getHeight(b[0], b[1], b[2]) });
		}
		return out;
	}

	static List<Door> gate(List<Door> own, String kind, int x, int y)
	{
		Door best = null;
		for (Door d : own)
		{
			if (d.name().contains(kind) && ((best == null) || (Math.hypot(d.cx() - x, d.cy() - y) < Math.hypot(best.cx() - x, best.cy() - y))))
			{
				best = d;
			}
		}
		final List<Door> gate = new ArrayList<>();
		gate.add(best);
		for (Door d : own)
		{
			if ((d != best) && d.name().contains(kind) && (Math.hypot(d.cx() - best.cx(), d.cy() - best.cy()) < 400)) // the other leaf of the same gate stands next to it
			{
				gate.add(d);
			}
		}
		return gate;
	}

	static int mid(List<Door> gate, boolean x)
	{
		int sum = 0;
		for (Door d : gate)
		{
			sum += x ? d.cx() : d.cy();
		}
		return sum / gate.size();
	}

	static Map<Integer, Integer> counts(List<Guard> guards)
	{
		final Map<Integer, Integer> c = new TreeMap<>();
		for (Guard g : guards)
		{
			c.merge(g.npc(), 1, Integer::sum);
		}
		return c;
	}

	static List<Door> doors() throws Exception
	{
		final List<Door> out = new ArrayList<>();
		final NodeList list = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new File("data/Doors.xml")).getElementsByTagName("door");
		for (int i = 0; i < list.getLength(); i++)
		{
			final Element e = (Element) list.item(i);
			final int[] xs = new int[4];
			final int[] ys = new int[4];
			for (int k = 0; k < 4; k++)
			{
				final String[] p = e.getAttribute("node" + (k + 1)).split(",");
				xs[k] = Integer.parseInt(p[0]);
				ys[k] = Integer.parseInt(p[1]);
			}
			final int nodeZ = Integer.parseInt(e.getAttribute("nodeZ"));
			out.add(new Door(Integer.parseInt(e.getAttribute("id")), e.getAttribute("name"), xs, ys, Integer.parseInt(e.getAttribute("pos").split(",")[2]), nodeZ, nodeZ + Integer.parseInt(e.getAttribute("height")), Double.parseDouble(e.getAttribute("baseHpMax")), Double.parseDouble(e.getAttribute("basePDef")), Double.parseDouble(e.getAttribute("baseMDef")), "true".equals(e.getAttribute("is_wall"))));
		}
		return out;
	}

	static final Map<Integer, Set<String>> MONSTER_CLANS = new HashMap<>();

	/** Each npc's physical attack range (stats/attack range, NpcData baseAtkRange: SiegeGuardAI's getPhysicalAttackRange) and its ai clanList. */
	static Map<Integer, double[]> monsters() throws Exception
	{
		final Map<Integer, double[]> out = new HashMap<>();
		try (var files = Files.list(Path.of("data/stats/npcs")))
		{
			for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".xml"))::iterator)
			{
				final NodeList npcs = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(p.toFile()).getElementsByTagName("npc");
				for (int i = 0; i < npcs.getLength(); i++)
				{
					final Element npc = (Element) npcs.item(i);
					final int id = Integer.parseInt(npc.getAttribute("id"));
					final NodeList attack = npc.getElementsByTagName("attack");
					final String range = (attack.getLength() > 0) ? ((Element) attack.item(0)).getAttribute("range") : "";
					out.put(id, new double[] { range.isEmpty() ? 0 : Double.parseDouble(range) });
					final Set<String> c = new HashSet<>();
					final NodeList clans = npc.getElementsByTagName("clan");
					for (int k = 0; k < clans.getLength(); k++)
					{
						c.add(clans.item(k).getTextContent().trim());
					}
					MONSTER_CLANS.put(id, c);
				}
			}
		}
		return out;
	}

	/**
	 * The castles' siege zones as the server has them (Castle.getZone: the SiegeZone whose castleId stat is the castle's, data/zones/castle_siege.xml), each
	 * on the server's own shape (ZoneNPoly with the zone's minZ/maxZ, as ZoneManager.parseDocument builds an NPoly). Read from the file: ZoneManager itself
	 * also loads the clan hall siege zones, which need the database (CHSiegeManager).
	 */
	static Map<Integer, org.l2jmobius.gameserver.model.zone.form.ZoneNPoly> siegeZones() throws Exception
	{
		final Map<Integer, org.l2jmobius.gameserver.model.zone.form.ZoneNPoly> out = new HashMap<>();
		final NodeList list = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new File("data/zones/castle_siege.xml")).getElementsByTagName("zone");
		for (int i = 0; i < list.getLength(); i++)
		{
			final Element zone = (Element) list.item(i);
			if (!"SiegeZone".equals(zone.getAttribute("type")) || !"NPoly".equals(zone.getAttribute("shape")))
			{
				continue;
			}
			int castleId = 0;
			final NodeList stats = zone.getElementsByTagName("stat");
			for (int k = 0; k < stats.getLength(); k++)
			{
				final Element stat = (Element) stats.item(k);
				if ("castleId".equals(stat.getAttribute("name")))
				{
					castleId = Integer.parseInt(stat.getAttribute("val"));
				}
			}
			final NodeList nodes = zone.getElementsByTagName("node");
			final int[] xs = new int[nodes.getLength()];
			final int[] ys = new int[nodes.getLength()];
			for (int k = 0; k < nodes.getLength(); k++)
			{
				xs[k] = Integer.parseInt(((Element) nodes.item(k)).getAttribute("X"));
				ys[k] = Integer.parseInt(((Element) nodes.item(k)).getAttribute("Y"));
			}
			if (castleId > 0)
			{
				out.put(castleId, new org.l2jmobius.gameserver.model.zone.form.ZoneNPoly(xs, ys, Integer.parseInt(zone.getAttribute("minZ")), Integer.parseInt(zone.getAttribute("maxZ"))));
			}
		}
		return out;
	}

	/** The first Artefact npc of each castle's spawn file. */
	static Map<String, int[]> artifacts() throws Exception
	{
		final Set<Integer> artefacts = new HashSet<>();
		try (var files = Files.list(Path.of("data/stats/npcs")))
		{
			for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".xml"))::iterator)
			{
				final Matcher m = Pattern.compile("<npc id=\"(\\d+)\"[^>]*type=\"Artefact\"").matcher(Files.readString(p));
				while (m.find())
				{
					artefacts.add(Integer.parseInt(m.group(1)));
				}
			}
		}
		final Map<String, int[]> out = new LinkedHashMap<>();
		for (String[] castle : CASTLES)
		{
			final Matcher m = Pattern.compile("<npc id=\"(\\d+)\" x=\"(-?\\d+)\" y=\"(-?\\d+)\" z=\"(-?\\d+)\"").matcher(Files.readString(Path.of("data/spawns/Castles/" + castle[1] + ".xml")));
			while (m.find())
			{
				if (artefacts.contains(Integer.parseInt(m.group(1))))
				{
					out.put(castle[1], new int[] { Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)) });
					break;
				}
			}
		}
		return out;
	}
}
