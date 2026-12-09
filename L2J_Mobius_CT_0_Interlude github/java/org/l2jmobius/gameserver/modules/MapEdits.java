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
package org.l2jmobius.gameserver.modules;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import javax.xml.parsers.SAXParserFactory;

import org.xml.sax.Attributes;
import org.xml.sax.Locator;
import org.xml.sax.helpers.DefaultHandler;

/**
 * The {@code mapedits} module resource: files that skip stock spawn lines or move/delete stock teleport destinations. Pure class, no server
 * classes: the spawn and teleporter loaders ask it, it records which entries matched. Lookups are read only after loading, the hit counters
 * are atomic because the spawn loader may parse on several threads.
 * <pre>
 * &lt;mapEdits&gt;
 *   &lt;skipSpawn npc="20015" x="-84123" y="243500" z="-3720"/&gt;
 *   &lt;skipSpawn npc="20015" zone="ti_15_23_01"/&gt;
 *   &lt;skipArea zone="ti_15_23_01"/&gt;
 *   &lt;teleport npc="30006" list="Other" x="1" y="2" z="3" toX="4" toY="5" toZ="6"/&gt;
 *   &lt;teleport npc="30006" list="Other" x="1" y="2" z="3" delete="true"/&gt;
 * &lt;/mapEdits&gt;
 * </pre>
 */
public final class MapEdits
{
	/** What a teleport entry does to its location: {@code delete}, or move to {@code toX/toY/toZ}. */
	public static final class TeleportPatch
	{
		public final boolean delete;
		public final int toX;
		public final int toY;
		public final int toZ;

		TeleportPatch(boolean delete, int toX, int toY, int toZ)
		{
			this.delete = delete;
			this.toX = toX;
			this.toY = toY;
			this.toZ = toZ;
		}
	}

	private enum Kind
	{
		SPAWN,
		AREA,
		TELEPORT
	}

	private static final class Entry
	{
		final Kind kind;
		final String module; // the module that declared it, null when not in a module
		final String where; // "file:line", for the unmatched report
		final int npc;
		final String zone; // null for a fixed skipSpawn
		final String list;
		final int x;
		final int y;
		final int z;
		final TeleportPatch patch;
		final AtomicInteger hits = new AtomicInteger();

		Entry(Kind kind, String module, String where, int npc, String zone, String list, int x, int y, int z, TeleportPatch patch)
		{
			this.kind = kind;
			this.module = module;
			this.where = where;
			this.npc = npc;
			this.zone = zone;
			this.list = list;
			this.x = x;
			this.y = y;
			this.z = z;
			this.patch = patch;
		}

		String describe()
		{
			switch (kind)
			{
				case AREA:
				{
					return "skipArea zone=" + zone;
				}
				case TELEPORT:
				{
					return "teleport npc=" + npc + " list=" + list + " at " + x + "," + y + "," + z;
				}
				default:
				{
					return "skipSpawn npc=" + npc + (zone != null ? " zone=" + zone : " at " + x + "," + y + "," + z);
				}
			}
		}
	}

	/** No edits: every question answers "no", so a server without mapedits behaves as stock. */
	public static final MapEdits NONE = new MapEdits(Collections.emptyList(), Collections.emptyList());

	private final List<Entry> _entries;
	private final List<String> _warnings;
	private final Map<String, List<Entry>> _fixed = new HashMap<>(); // npc:x:y:z
	private final Map<String, List<Entry>> _byNpcZone = new HashMap<>(); // npc:zone
	private final Map<String, List<Entry>> _byArea = new HashMap<>(); // zone
	private final Map<String, List<Entry>> _teleports = new HashMap<>(); // npc:list:x:y:z

	private MapEdits(List<Entry> entries, List<String> warnings)
	{
		_entries = entries;
		_warnings = warnings;
		for (Entry e : entries)
		{
			switch (e.kind)
			{
				case SPAWN:
				{
					if (e.zone == null)
					{
						_fixed.computeIfAbsent(e.npc + ":" + e.x + ":" + e.y + ":" + e.z, k -> new ArrayList<>()).add(e);
					}
					else
					{
						_byNpcZone.computeIfAbsent(e.npc + ":" + e.zone, k -> new ArrayList<>()).add(e);
					}
					break;
				}
				case AREA:
				{
					_byArea.computeIfAbsent(e.zone, k -> new ArrayList<>()).add(e);
					break;
				}
				default:
				{
					_teleports.computeIfAbsent(e.npc + ":" + e.list + ":" + e.x + ":" + e.y + ":" + e.z, k -> new ArrayList<>()).add(e);
					break;
				}
			}
		}
	}

	/**
	 * Reads every file. A file that cannot be read, an unknown element or a missing attribute is a warning (see {@link #warnings()}) and that
	 * element is ignored; this never throws.
	 * @param files the {@code .xml} files in the order to read them
	 * @param moduleOf the module a file belongs to, {@code null} for none
	 * @return the edits, {@link #NONE} when {@code files} is empty
	 */
	public static MapEdits read(List<File> files, Function<File, String> moduleOf)
	{
		if (files.isEmpty())
		{
			return NONE;
		}
		final List<Entry> entries = new ArrayList<>();
		final List<String> warnings = new ArrayList<>();
		for (File file : files)
		{
			final String module = moduleOf.apply(file);
			try
			{
				final SAXParserFactory factory = SAXParserFactory.newInstance();
				factory.newSAXParser().parse(file, new DefaultHandler()
				{
					private Locator _locator;

					@Override
					public void setDocumentLocator(Locator locator)
					{
						_locator = locator;
					}

					@Override
					public void startElement(String uri, String localName, String qName, Attributes a)
					{
						if (qName.equals("mapEdits"))
						{
							return;
						}
						final String where = file.getName() + ":" + (_locator == null ? 0 : _locator.getLineNumber());
						try
						{
							final Entry entry = entry(qName, a, module, where);
							if (entry == null)
							{
								warnings.add(where + ": unknown element <" + qName + ">, ignored");
							}
							else
							{
								entries.add(entry);
							}
						}
						catch (IllegalArgumentException e)
						{
							warnings.add(where + ": <" + qName + "> " + e.getMessage() + ", ignored");
						}
					}
				});
			}
			catch (Exception e)
			{
				warnings.add(file.getName() + ": cannot be read (" + e.getMessage() + "), ignored");
			}
		}
		return new MapEdits(entries, warnings);
	}

	/** @return the entry for an element, {@code null} for an unknown element; throws IllegalArgumentException for a missing or bad attribute */
	private static Entry entry(String name, Attributes a, String module, String where)
	{
		switch (name)
		{
			case "skipSpawn":
			{
				final int npc = number(a, "npc");
				final String zone = a.getValue("zone");
				if (zone != null)
				{
					return new Entry(Kind.SPAWN, module, where, npc, zone, null, 0, 0, 0, null);
				}
				return new Entry(Kind.SPAWN, module, where, npc, null, null, number(a, "x"), number(a, "y"), number(a, "z"), null);
			}
			case "skipArea":
			{
				return new Entry(Kind.AREA, module, where, 0, text(a, "zone"), null, 0, 0, 0, null);
			}
			case "teleport":
			{
				final TeleportPatch patch = "true".equalsIgnoreCase(a.getValue("delete")) ? new TeleportPatch(true, 0, 0, 0) : new TeleportPatch(false, number(a, "toX"), number(a, "toY"), number(a, "toZ"));
				return new Entry(Kind.TELEPORT, module, where, number(a, "npc"), null, text(a, "list"), number(a, "x"), number(a, "y"), number(a, "z"), patch);
			}
			default:
			{
				return null;
			}
		}
	}

	private static String text(Attributes a, String name)
	{
		final String value = a.getValue(name);
		if ((value == null) || value.isEmpty())
		{
			throw new IllegalArgumentException("is missing " + name);
		}
		return value;
	}

	private static int number(Attributes a, String name)
	{
		try
		{
			return Integer.parseInt(text(a, name).trim());
		}
		catch (NumberFormatException e)
		{
			throw new IllegalArgumentException("has a bad number in " + name);
		}
	}

	/** @return {@code true} when there is nothing to apply, so a loader can skip asking */
	public boolean isEmpty()
	{
		return _entries.isEmpty();
	}

	/** @return one line per problem found while reading, each naming file and line */
	public List<String> warnings()
	{
		return _warnings;
	}

	/**
	 * Asks whether a stock or foreign spawn line is skipped, and records the match.
	 * @param npc the line's npc id
	 * @param fixed {@code true} when the line was written with x, y and z (not inferred from zero): zone and area entries never skip such a line
	 * @param x the line's x
	 * @param y the line's y
	 * @param z the line's z
	 * @param zone the block's {@code zone} attribute, or the whole {@code zones} string of a group block, {@code null} for none
	 * @param ownerModule the module whose file holds the line, {@code null} for a stock file: a module never skips its own lines
	 * @return {@code true} if the line is skipped
	 */
	public boolean skipsSpawn(int npc, boolean fixed, int x, int y, int z, String zone, String ownerModule)
	{
		if (fixed)
		{
			return hit(_fixed.get(npc + ":" + x + ":" + y + ":" + z), ownerModule); // a fixed line is skipped only by an exact x, y, z entry
		}
		
		boolean skipped = false;
		if (zone != null)
		{
			skipped |= hit(_byNpcZone.get(npc + ":" + zone), ownerModule);
			skipped |= hit(_byArea.get(zone), ownerModule);
		}
		return skipped;
	}

	private static boolean hit(List<Entry> list, String ownerModule)
	{
		boolean any = false;
		if (list != null)
		{
			for (Entry e : list)
			{
				if ((ownerModule == null) || !ownerModule.equals(e.module))
				{
					e.hits.incrementAndGet();
					any = true;
				}
			}
		}
		return any;
	}

	/**
	 * Asks whether a teleport location is moved or deleted, and records the match.
	 * @return the patch, {@code null} for none
	 */
	public TeleportPatch teleportPatch(int npc, String list, int x, int y, int z)
	{
		final List<Entry> found = _teleports.get(npc + ":" + list + ":" + x + ":" + y + ":" + z);
		if (found == null)
		{
			return null;
		}
		found.get(0).hits.incrementAndGet();
		return found.get(0).patch; // two entries for one location: the first in file order wins, the later one reads as unmatched
	}

	/** @return one line per module with its counts of {@code spawns} (true) or teleports (false), for modules with any entry of that side */
	public List<String> summaries(boolean spawns)
	{
		final Map<String, int[]> counts = new LinkedHashMap<>(); // module -> lines, areas, teleports
		for (Entry e : _entries)
		{
			if ((e.kind == Kind.TELEPORT) == spawns)
			{
				continue;
			}
			final int[] c = counts.computeIfAbsent(String.valueOf(e.module), k -> new int[3]);
			if (e.kind == Kind.SPAWN)
			{
				c[0] += e.hits.get();
			}
			else if (e.kind == Kind.AREA)
			{
				c[1] += e.hits.get() > 0 ? 1 : 0;
			}
			else
			{
				c[2] += e.hits.get() > 0 ? 1 : 0;
			}
		}
		final List<String> lines = new ArrayList<>();
		for (Map.Entry<String, int[]> m : counts.entrySet())
		{
			final int[] c = m.getValue();
			lines.add("Module '" + m.getKey() + "' " + (spawns ? "skipped " + c[0] + " spawn lines, " + c[1] + " areas" : c[2] + " teleports moved or deleted"));
		}
		return lines;
	}

	/** @return one line per entry of the {@code spawns} (true) or teleport (false) side that matched nothing */
	public List<String> unmatched(boolean spawns)
	{
		final List<String> lines = new ArrayList<>();
		for (Entry e : _entries)
		{
			if (((e.kind == Kind.TELEPORT) != spawns) && (e.hits.get() == 0))
			{
				lines.add(e.where + ": " + e.describe() + " matched nothing (stock data changed, or the pack came from another server)");
			}
		}
		return lines;
	}
}
