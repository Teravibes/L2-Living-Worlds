package org.l2jmobius.gameserver.fermata.companion;

import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.l2jmobius.commons.util.IXmlReader;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.w3c.dom.Document;
import org.w3c.dom.NamedNodeMap;

/**
 * Region-born regions by L2 map tile, from {@code data/fermata/companions/regions.xml}: {@code <region id="1" name="Frost"/>} declarations, then
 * {@code <tile x="21" y="14" region="1"/>} entries. A tile of a world position is {@code tx = (x >> 15) + 20}, {@code ty = (y >> 15) + 18}, the numbering of
 * {@code data/xml/spawnlist/<tx>_<ty>.xml}. Unmapped tiles are region 0 (none). The lookup is one array read.
 */
public final class CompanionRegions implements IXmlReader
{
	private static final org.l2jmobius.gameserver.fermata.companion.CompanionLog LOGGER = new org.l2jmobius.gameserver.fermata.companion.CompanionLog(CompanionRegions.class.getName());
	
	public static final String DEFAULT_PATH = "./data/fermata/companions/regions.xml";

	public static final int NONE = 0;
	public static final int FROST = 1;
	public static final int MARSH = 2;
	public static final int DESERT = 3;
	public static final int FOREST = 4;
	public static final int UNDERGROUND = 5;
	public static final int PRIMEVAL = 6;
	public static final int HIGHLANDS = 7;
	public static final int COAST = 8;

	/** Tile coordinates cover 0..63 on both axes (far beyond the Interlude map's 11..26 by 10..26). */
	private static final int TILES = 64;

	/**
	 * Region-born resistances: +10% to the first element (multiplier 0.9 on its resistance stat, lower is stronger), -5% to the second (1.05).
	 * Indexed by region id; index 0 is unused.
	 */
	private static final Stat[][] ELEMENTS =
	{
		null,
		{ Stat.WATER_RES, Stat.FIRE_RES }, // Frost
		{ Stat.EARTH_RES, Stat.WIND_RES }, // Marsh
		{ Stat.FIRE_RES, Stat.WATER_RES }, // Desert
		{ Stat.WIND_RES, Stat.FIRE_RES }, // Forest
		{ Stat.DARK_RES, Stat.HOLY_RES }, // Underground
		{ Stat.EARTH_RES, Stat.WATER_RES }, // Primeval
		{ Stat.WIND_RES, Stat.EARTH_RES }, // Highlands
		{ Stat.WATER_RES, Stat.EARTH_RES } // Coast
	};

	private final byte[] _tiles = new byte[TILES * TILES];
	private final Map<Integer, String> _names = new HashMap<>();
	private int _mapped;

	public CompanionRegions()
	{
	}

	@Override
	public void load()
	{
		load(new File(DEFAULT_PATH));
		LOGGER.info("Loaded {} companion regions over {} map tiles.", _names.size(), _mapped);
	}

	/**
	 * Replace the table with one file's content.
	 * @param path : A regions.xml file.
	 */
	public void load(File path)
	{
		java.util.Arrays.fill(_tiles, (byte) 0);
		_names.clear();
		_mapped = 0;
		try
		{
			parseFile(path);
		}
		catch (RuntimeException e)
		{
			LOGGER.error("Couldn't load companion regions from {}.", e, path);
			java.util.Arrays.fill(_tiles, (byte) 0);
			_names.clear();
			_mapped = 0;
		}
	}

	@Override
	public void parseDocument(Document doc, File path)
	{
		forEach(doc, "list", listNode ->
		{
			forEach(listNode, "region", regionNode ->
			{
				final NamedNodeMap attrs = regionNode.getAttributes();
				final int id = parseInteger(attrs, "id");
				if (isValidRegion(id))
				{
					_names.put(id, parseString(attrs, "name", "Region " + id));
				}
			});
			forEach(listNode, "tile", tileNode ->
			{
				final NamedNodeMap attrs = tileNode.getAttributes();
				final int x = parseInteger(attrs, "x");
				final int y = parseInteger(attrs, "y");
				final int region = parseInteger(attrs, "region");
				if (x < 0 || y < 0 || x >= TILES || y >= TILES || !isValidRegion(region))
				{
					LOGGER.warn("Companion regions: ignoring tile {}_{} with region {}.", x, y, region);
					return;
				}
				if (_tiles[x * TILES + y] == 0)
				{
					_mapped++;
				}
				_tiles[x * TILES + y] = (byte) region;
			});
		});
	}

	/**
	 * @param region : A region id.
	 * @return True for 1 (Frost) to 8 (Coast).
	 */
	public static boolean isValidRegion(int region)
	{
		return region >= FROST && region <= COAST;
	}

	/**
	 * @param x : World X.
	 * @return The map tile column of that X.
	 */
	public static int tileX(int x)
	{
		return (x >> 15) + 20;
	}

	/**
	 * @param y : World Y.
	 * @return The map tile row of that Y.
	 */
	public static int tileY(int y)
	{
		return (y >> 15) + 18;
	}

	/**
	 * @param x : World X.
	 * @param y : World Y.
	 * @return The region of the tile holding that position, or {@link #NONE}.
	 */
	public int regionAt(int x, int y)
	{
		return regionOfTile(tileX(x), tileY(y));
	}

	/**
	 * @param tx : Tile column.
	 * @param ty : Tile row.
	 * @return The region of that tile, or {@link #NONE}.
	 */
	public int regionOfTile(int tx, int ty)
	{
		if (tx < 0 || ty < 0 || tx >= TILES || ty >= TILES)
		{
			return NONE;
		}

		return _tiles[tx * TILES + ty];
	}

	/**
	 * @return Region names by id.
	 */
	public Map<Integer, String> getNames()
	{
		return Collections.unmodifiableMap(_names);
	}

	/**
	 * @return The number of mapped tiles.
	 */
	public int mappedTiles()
	{
		return _mapped;
	}

	/**
	 * @param region : A region id.
	 * @return {resisted element stat, weakened element stat}, or null for none.
	 */
	public static Stat[] elements(int region)
	{
		return isValidRegion(region) ? ELEMENTS[region] : null;
	}
}
