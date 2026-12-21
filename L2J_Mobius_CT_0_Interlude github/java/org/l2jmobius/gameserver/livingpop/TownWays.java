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
package org.l2jmobius.gameserver.livingpop;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;

/**
 * Hot hunting 2.0 phase 3 (FPC-734): the walking ways between the towns and gatekeeper landings and the hunting zones, worked out
 * ahead on the geodata by {@link TownWaysBuilder} and shipped in {@code town_ways.xml} next to the zone catalog. A hot bot on a long
 * walk follows a way's points (a real path round hills, cliffs and lakes) instead of planning the whole walk on the coarse route
 * grid in pieces, which left bots stuck on the hill below a landing. A way is walked in either direction. Pure: no game state.
 */
public final class TownWays
{
	/** A way ends this close to the walk's target, or it is not the target's way. */
	public static final double END_RANGE = 3000.0;
	/** The bot joins a way at a point this close to it. */
	public static final double JOIN_RANGE = 2000.0;
	/** A join point further above or below the bot than this is on another floor. */
	public static final int LEVEL_RANGE = 600;
	/** Less of the way than this left after the join: not worth following, the route planner walks it. */
	public static final double MIN_LEFT = 1500.0;
	/** The way's end must bring the bot at least this much closer to its target than it is now. */
	public static final double MIN_GAIN = 1000.0;

	/** One way: its points in walking order from the town or landing to the zone. */
	public record Way(String zone, String from, List<Point> points)
	{
	}

	private static final TownWays NONE = new TownWays(List.of());

	private final List<Way> _ways;

	private TownWays(List<Way> ways)
	{
		_ways = ways;
	}

	/** @return no ways at all (every bot walks as before) */
	public static TownWays none()
	{
		return NONE;
	}

	/** @return how many ways are known */
	public int size()
	{
		return _ways.size();
	}

	/** @return the ways */
	public List<Way> ways()
	{
		return _ways;
	}

	/**
	 * The rest of the best way from where the bot stands toward its target: a way with an end near the target and a point near the bot,
	 * walked from that point on (backward when the target is at its start). Null when no way fits: the bot plans its walk as before.
	 * @param here where the bot stands
	 * @param target where it walks to
	 * @return the points to walk in order, the first the join point, or null
	 */
	public List<Point> wayFor(Point here, Point target)
	{
		final double straight = planar(here, target);
		List<Point> best = null;
		double bestScore = Double.MAX_VALUE;
		for (Way way : _ways)
		{
			final List<Point> points = way.points();
			if (points.size() < 2)
			{
				continue;
			}
			for (int direction = 0; direction < 2; direction++)
			{
				final List<Point> walk = (direction == 0) ? points : reversed(points);
				final Point end = walk.getLast();
				final double endToTarget = planar(end, target);
				if ((endToTarget > END_RANGE) || (endToTarget > (straight - MIN_GAIN)))
				{
					continue;
				}
				int join = -1;
				double joinDistance = JOIN_RANGE;
				for (int i = 0; i < (walk.size() - 1); i++)
				{
					final Point point = walk.get(i);
					final double d = planar(here, point);
					if ((d <= joinDistance) && (Math.abs(point.z() - here.z()) <= LEVEL_RANGE))
					{
						join = i;
						joinDistance = d;
					}
				}
				if (join < 0)
				{
					continue;
				}
				// Already more than halfway from the join point to the next one: start from the next one, not back.
				if ((join < (walk.size() - 2)) && (along(walk.get(join), walk.get(join + 1), here) > 0.5))
				{
					join++;
				}
				final double left = length(walk, join);
				if (left < MIN_LEFT)
				{
					continue;
				}
				final double score = planar(here, walk.get(join)) + left + endToTarget;
				if (score < bestScore)
				{
					bestScore = score;
					best = new ArrayList<>(walk.subList(join, walk.size()));
				}
			}
		}
		return best;
	}

	private static List<Point> reversed(List<Point> points)
	{
		final List<Point> out = new ArrayList<>(points);
		Collections.reverse(out);
		return out;
	}

	/** @return the walking length of the way from the point at {@code from} to its end */
	static double length(List<Point> walk, int from)
	{
		double total = 0.0;
		for (int i = from; i < (walk.size() - 1); i++)
		{
			total += planar(walk.get(i), walk.get(i + 1));
		}
		return total;
	}

	/** @return how far along the stretch from a to b the point lies, as a share of the stretch (0 at a, 1 at b) */
	private static double along(Point a, Point b, Point point)
	{
		final double dx = b.x() - a.x();
		final double dy = b.y() - a.y();
		final double square = (dx * dx) + (dy * dy);
		return (square < 1.0) ? 0.0 : ((((point.x() - a.x()) * dx) + ((point.y() - a.y()) * dy)) / square);
	}

	private static double planar(Point a, Point b)
	{
		return Math.hypot(a.x() - b.x(), a.y() - b.y());
	}

	/**
	 * Reads the ways file.
	 * @param file the file
	 * @return its ways, or none when there is no file
	 * @throws Exception when it cannot be read
	 */
	public static TownWays load(Path file) throws Exception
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
	 * Parses ways XML text (used by tests).
	 * @param xml the XML
	 * @return the ways
	 * @throws Exception when the XML cannot be parsed
	 */
	public static TownWays parse(String xml) throws Exception
	{
		return parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
	}

	private static TownWays parse(InputStream in) throws Exception
	{
		final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		final DocumentBuilder builder = factory.newDocumentBuilder();
		final Document document = builder.parse(in);
		final List<Way> ways = new ArrayList<>();
		final NodeList nodes = document.getDocumentElement().getChildNodes();
		for (int i = 0; i < nodes.getLength(); i++)
		{
			final Node node = nodes.item(i);
			if ((node.getNodeType() != Node.ELEMENT_NODE) || !"way".equals(node.getNodeName()))
			{
				continue;
			}
			final Element way = (Element) node;
			final List<Point> points = new ArrayList<>();
			for (String each : way.getAttribute("points").trim().split("\\s+"))
			{
				if (each.isEmpty())
				{
					continue;
				}
				final String[] xyz = each.split(",");
				points.add(new Point(Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2])));
			}
			if (points.size() >= 2)
			{
				ways.add(new Way(way.getAttribute("zone"), way.getAttribute("from"), List.copyOf(points)));
			}
		}
		return new TownWays(List.copyOf(ways));
	}

	/**
	 * Writes ways as the XML {@link #parse(String)} reads.
	 * @param ways the ways
	 * @param header a comment for the top of the file
	 * @return the XML text
	 */
	public static String write(List<Way> ways, String header)
	{
		final StringBuilder out = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
		if (header != null)
		{
			out.append("<!-- ").append(header.replace("--", "-")).append(" -->\n");
		}
		out.append("<ways>\n");
		for (Way way : ways)
		{
			out.append("\t<way zone=\"").append(escape(way.zone())).append("\" from=\"").append(escape(way.from())).append("\" points=\"");
			for (int i = 0; i < way.points().size(); i++)
			{
				final Point p = way.points().get(i);
				out.append((i == 0) ? "" : " ").append(p.x()).append(',').append(p.y()).append(',').append(p.z());
			}
			out.append("\"/>\n");
		}
		out.append("</ways>\n");
		return out.toString();
	}

	private static String escape(String text)
	{
		return (text == null) ? "" : text.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
	}
}
