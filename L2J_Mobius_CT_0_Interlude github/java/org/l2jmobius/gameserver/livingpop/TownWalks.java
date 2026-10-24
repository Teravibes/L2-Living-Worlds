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

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.function.Predicate;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;

/**
 * The street walks of each town, read from the module's {@code data/town_walks.xml}: lines of points along the streets,
 * placed by hand, that lead from the town centre to its shops. A live bot going to a grocer, a gatekeeper or a class
 * master joins the walk nearest it and follows the streets to the walk point nearest the NPC, so it never cuts across
 * roofs, behind buildings or outside the walls; the engine's pathfinding only solves the short stretch between two
 * points. The walks of a town form one network: points of different walks that stand close together are joined, so a
 * bot can change from one walk to another where they meet. Pure apart from reading the file.
 * <p>
 * FPC-333.
 */
public final class TownWalks
{
	/** Points of different walks this close together (and on the same level) are one crossing. */
	public static final double JOIN_RANGE = 200.0;
	/** Points further apart in height than this are on different levels and never joined. */
	public static final int LEVEL_RANGE = 64;
	/** A bot further than this from every walk point of its town walks to its target as before. */
	public static final double ENTER_RANGE = 3000.0;
	/** A target further than this from every walk point of its town is reached as before. */
	public static final double TARGET_RANGE = 1500.0;
	/** How many of the walk points nearest a target are tried for a clear way to it. */
	public static final int GOAL_CANDIDATES = 12;
	/** With a seed, each street link counts as up to this much longer (0.4 = 40%), the same both ways. */
	public static final double STREET_NOISE = 0.4;

	private static final TownWalks NONE = new TownWalks(Map.of());

	private final Map<String, Network> _towns;

	private TownWalks(Map<String, Network> towns)
	{
		_towns = towns;
	}

	/** @return no walks at all (every bot walks as before) */
	public static TownWalks none()
	{
		return NONE;
	}

	/** @return how many towns have walks */
	public int towns()
	{
		return _towns.size();
	}

	/** @return how many walk points a town has (0 for a town without walks) */
	public int points(String town)
	{
		final Network network = (town == null) ? null : _towns.get(town);
		return (network == null) ? 0 : network.points.length;
	}

	/**
	 * @param town the town name, as in {@code zones.xml}
	 * @param at a point in the town
	 * @param range how far from it
	 * @return the town's walk points within range of the point (street points a bot can wait on), in file order
	 */
	public List<Point> pointsNear(String town, Point at, double range)
	{
		final Network network = (town == null) ? null : _towns.get(town);
		if ((network == null) || (at == null))
		{
			return List.of();
		}
		final List<Point> near = new ArrayList<>();
		for (Point point : network.points)
		{
			if (planar(point, at) <= range)
			{
				near.add(point);
			}
		}
		return near;
	}

	/**
	 * Plans a walk through a town's streets.
	 * @param town the town name, as in {@code zones.xml}
	 * @param from where the bot stands
	 * @param target where it goes (its spot at an NPC)
	 * @return the street points to walk in order before heading for the target itself; empty when the town has no walks,
	 *         the bot or the target is too far from them, or the bot is already nearer the target than the walks would
	 *         take it
	 */
	public List<Point> route(String town, Point from, Point target)
	{
		return route(town, from, target, point -> true);
	}

	/**
	 * Plans a walk through a town's streets, ending at a walk point with a clear way to the target: the nearest walk point
	 * can stand on the other side of the shop's wall, and a bot ending there would walk round the building or stop
	 * behind the wall.
	 * @param town the town name, as in {@code zones.xml}
	 * @param from where the bot stands
	 * @param target where it goes (its spot at an NPC)
	 * @param reaches whether a point has a clear straight way to the target (the geodata on the server)
	 * @return as {@link #route(String, Point, Point)}
	 */
	public List<Point> route(String town, Point from, Point target, Predicate<Point> reaches)
	{
		return route(town, from, target, reaches, 0L);
	}

	/**
	 * As {@link #route(String, Point, Point, Predicate)}, with each street link made up to {@link #STREET_NOISE} longer by
	 * a seed of the bot's visit, so bots going to the same NPC take different streets where the town has more than one way.
	 * @param town the town name, as in {@code zones.xml}
	 * @param from where the bot stands
	 * @param target where it goes (its spot at an NPC)
	 * @param reaches whether a point has a clear straight way to the target (the geodata on the server)
	 * @param seed the visit's seed (0 for the plain shortest way)
	 * @return as {@link #route(String, Point, Point)}
	 */
	public List<Point> route(String town, Point from, Point target, Predicate<Point> reaches, long seed)
	{
		final Network network = (town == null) ? null : _towns.get(town);
		if ((network == null) || (from == null) || (target == null))
		{
			return List.of();
		}
		// Far from every walk (still on its way into town): nothing to plan yet, and the goal search is not worth its cost.
		if (network.nearest(from, ENTER_RANGE, null) < 0)
		{
			return List.of();
		}
		final int goal = network.goal(target, reaches);
		// The bot joins the walks that lead to the goal: walks that never meet another are joined from wherever it stands.
		final int start = (goal < 0) ? -1 : network.nearest(from, ENTER_RANGE, network.reach(goal));
		if ((goal < 0) || (start < 0))
		{
			return List.of();
		}
		final Point last = network.points[goal];
		// Already as close as the walks would bring it, with a clear way (it stands by the shop): straight to the target.
		if ((planar(from, target) <= planar(last, target)) && reaches.test(from))
		{
			return List.of();
		}
		final List<Integer> path = network.path(start, goal, seed);
		if (path.isEmpty())
		{
			return List.of();
		}
		final List<Point> walk = new ArrayList<>(path.size());
		for (int index : path)
		{
			walk.add(network.points[index]);
		}
		// Joined the walk ahead of its first point: skip the points behind it instead of walking back to them.
		while ((walk.size() >= 2) && (planar(from, walk.get(1)) < planar(walk.get(0), walk.get(1))))
		{
			walk.removeFirst();
		}
		return Collections.unmodifiableList(walk);
	}

	static double planar(Point a, Point b)
	{
		return Math.hypot(a.x() - b.x(), a.y() - b.y());
	}

	/** @return the planar distance, doubled for a point on another level (an upper street in Rune), so its own level wins */
	static double weighted(Point point, Point to)
	{
		return planar(point, to) * ((Math.abs(point.z() - to.z()) > (LEVEL_RANGE * 3)) ? 2 : 1);
	}

	/** The walk points of one town and the street links between them. */
	private static final class Network
	{
		final Point[] points;
		final int[][] links;

		Network(List<List<Point>> walks)
		{
			final List<Point> all = new ArrayList<>();
			final List<List<Integer>> next = new ArrayList<>();
			for (List<Point> walk : walks)
			{
				int previous = -1;
				for (Point point : walk)
				{
					final int index = all.size();
					all.add(point);
					next.add(new ArrayList<>());
					if (previous >= 0)
					{
						next.get(previous).add(index);
						next.get(index).add(previous);
					}
					previous = index;
				}
			}
			// Crossings: points of different walks (or of one walk passing itself) that stand together.
			for (int a = 0; a < all.size(); a++)
			{
				for (int b = a + 1; b < all.size(); b++)
				{
					if ((planar(all.get(a), all.get(b)) <= JOIN_RANGE) && (Math.abs(all.get(a).z() - all.get(b).z()) <= LEVEL_RANGE) && !next.get(a).contains(b))
					{
						next.get(a).add(b);
						next.get(b).add(a);
					}
				}
			}
			points = all.toArray(new Point[0]);
			links = new int[points.length][];
			for (int i = 0; i < points.length; i++)
			{
				links[i] = next.get(i).stream().mapToInt(Integer::intValue).toArray();
			}
		}

		/**
		 * @param among the points to choose from (null for all)
		 * @return the point nearest {@code to} within {@code range} (on its level when one is that close), or -1
		 */
		int nearest(Point to, double range, boolean[] among)
		{
			int best = -1;
			double bestDistance = Double.MAX_VALUE;
			for (int i = 0; i < points.length; i++)
			{
				if ((among != null) && !among[i])
				{
					continue;
				}
				final double distance = weighted(points[i], to);
				if ((distance <= range) && (distance < bestDistance))
				{
					best = i;
					bestDistance = distance;
				}
			}
			return best;
		}

		/**
		 * @return the walk point to end at for a target: the nearest of the closest {@link #GOAL_CANDIDATES} within
		 *         {@link #TARGET_RANGE} with a clear way to it; -1 when none is
		 */
		int goal(Point target, Predicate<Point> reaches)
		{
			final List<Integer> near = new ArrayList<>();
			for (int i = 0; i < points.length; i++)
			{
				if (weighted(points[i], target) <= TARGET_RANGE)
				{
					near.add(i);
				}
			}
			if (near.isEmpty())
			{
				return -1;
			}
			near.sort((a, b) -> Double.compare(weighted(points[a], target), weighted(points[b], target)));
			for (int k = 0; k < Math.min(GOAL_CANDIDATES, near.size()); k++)
			{
				if (reaches.test(points[near.get(k)]))
				{
					return near.get(k);
				}
			}
			// No walk point near the target has a clear way to it (its door faces away from every walk): no walk, so the bot
			// is not led round to the back of the building first; the pathfinding takes it the whole way.
			return -1;
		}

		/** @return which points can be walked to from this one along the links */
		boolean[] reach(int from)
		{
			final boolean[] seen = new boolean[points.length];
			final List<Integer> open = new ArrayList<>();
			seen[from] = true;
			open.add(from);
			while (!open.isEmpty())
			{
				final int node = open.removeLast();
				for (int link : links[node])
				{
					if (!seen[link])
					{
						seen[link] = true;
						open.add(link);
					}
				}
			}
			return seen;
		}

		/**
		 * @param seed 0 for the shortest chain, otherwise the seed that makes each link up to {@link #STREET_NOISE} longer
		 * @return the shortest chain of points from one to the other along the links, both included, or empty
		 */
		List<Integer> path(int from, int to, long seed)
		{
			final double[] cost = new double[points.length];
			final int[] parent = new int[points.length];
			Arrays.fill(cost, Double.MAX_VALUE);
			Arrays.fill(parent, -1);
			cost[from] = 0;
			final PriorityQueue<double[]> open = new PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
			open.add(new double[]
			{
				0,
				from
			});
			while (!open.isEmpty())
			{
				final double[] head = open.poll();
				final int node = (int) head[1];
				if (head[0] > cost[node])
				{
					continue;
				}
				if (node == to)
				{
					break;
				}
				for (int link : links[node])
				{
					final double next = cost[node] + (points[node].distance(points[link]) * noise(seed, node, link));
					if (next < cost[link])
					{
						cost[link] = next;
						parent[link] = node;
						open.add(new double[]
						{
							next,
							link
						});
					}
				}
			}
			if (cost[to] == Double.MAX_VALUE)
			{
				return List.of();
			}
			final List<Integer> path = new ArrayList<>();
			for (int node = to; node >= 0; node = parent[node])
			{
				path.addFirst(node);
			}
			return path;
		}
	}

	/** @return how much longer a link counts for this seed: 1 without a seed, else 1 to 1 + {@link #STREET_NOISE}, the same both ways */
	static double noise(long seed, int a, int b)
	{
		if (seed == 0L)
		{
			return 1.0;
		}
		long mixed = (seed * 0x9E3779B97F4A7C15L) ^ (((long) Math.min(a, b) << 32) | Math.max(a, b));
		mixed ^= mixed >>> 31;
		mixed *= 0xBF58476D1CE4E5B9L;
		mixed ^= mixed >>> 29;
		return 1.0 + (STREET_NOISE * ((mixed >>> 11) * 0x1.0p-53));
	}

	/**
	 * Reads the walks file.
	 * @param file the file
	 * @return the walks, or none when the file does not exist
	 * @throws Exception when the file exists but cannot be parsed
	 */
	public static TownWalks load(Path file) throws Exception
	{
		if ((file == null) || !Files.isRegularFile(file))
		{
			return NONE;
		}
		try (InputStream in = Files.newInputStream(file))
		{
			return parse(in);
		}
	}

	/**
	 * Parses walks XML text (used by tests).
	 * @param xml the XML
	 * @return the walks
	 * @throws Exception when the XML cannot be parsed
	 */
	public static TownWalks parse(String xml) throws Exception
	{
		return parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
	}

	private static TownWalks parse(InputStream in) throws Exception
	{
		final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		final DocumentBuilder builder = factory.newDocumentBuilder();
		final Document document = builder.parse(in);
		final Map<String, List<List<Point>>> walks = new HashMap<>();
		for (Element town : elements(document.getDocumentElement(), "town"))
		{
			final String name = town.getAttribute("name");
			for (Element walk : elements(town, "walk"))
			{
				final List<Point> points = new ArrayList<>();
				for (Element point : elements(walk, "point"))
				{
					points.add(new Point(Integer.parseInt(point.getAttribute("x")), Integer.parseInt(point.getAttribute("y")), Integer.parseInt(point.getAttribute("z"))));
				}
				if (!points.isEmpty())
				{
					walks.computeIfAbsent(name, key -> new ArrayList<>()).add(points);
				}
			}
		}
		final Map<String, Network> towns = new HashMap<>();
		for (Map.Entry<String, List<List<Point>>> entry : walks.entrySet())
		{
			towns.put(entry.getKey(), new Network(entry.getValue()));
		}
		return new TownWalks(Map.copyOf(towns));
	}

	private static List<Element> elements(Element parent, String tag)
	{
		final List<Element> out = new ArrayList<>();
		final NodeList children = parent.getChildNodes();
		for (int i = 0; i < children.getLength(); i++)
		{
			final Node node = children.item(i);
			if ((node instanceof Element element) && tag.equals(element.getTagName()))
			{
				out.add(element);
			}
		}
		return out;
	}
}
