package org.l2jmobius.gameserver.fermata.market;

/**
 * The browser's town identities. A town is the world rectangle its authored client town map covers, so "in this town" always means "shown on this town's map". Ids are the client's {@code zonename} row ids; rectangles are {@code TownMapX/Y} plus
 * {@code TownMapWidth/Height / TownMapScale} (1024 / 0.05 = 20480 units). The minimum edge is inclusive and the maximum edge exclusive. Dungeon maps are not towns. The rectangles do not overlap.
 */
public final class MarketTowns
{
	public static final int NONE = 0;
	/** Query filter value selecting shops outside every town. Never a shop's own town. */
	public static final int OUTSIDE = 0xffff;
	public static final int SPAN = 20480;
	
	private record Town(int id, int minX, int minY)
	{
		boolean contains(int x, int y)
		{
			return (x >= minX) && (x < (minX + SPAN)) && (y >= minY) && (y < (minY + SPAN));
		}
	}
	
	private static final Town[] TOWNS =
	{
		new Town(20, -19968, 117504), // Town of Gludio
		new Town(21, -89344, 145792), // Gludin Village
		new Town(35, -90624, 236416), // Talking Island Village
		new Town(43, 73536, 140032), // Giran Castle Town
		new Town(48, 11840, 138432), // Town of Dion
		new Town(58, 11840, 165120), // Floran Village
		new Town(62, -52736, -120832), // Orc Village
		new Town(64, 110144, -187968), // Dwarven Village
		new Town(74, 111104, 70016), // Hunters Village
		new Town(77, 139264, 16384), // Town of Aden
		new Town(101, 75136, 48768), // Town of Oren
		new Town(107, 768, 9344), // Dark Elf Village
		new Town(113, 39168, 42688), // Elven Village
		new Town(118, 101504, 212608), // Heine
		new Town(269, 140256, -64320), // Town of Goddard
		new Town(291, 29760, -55808), // Rune Township
		new Town(326, 77344, -147392), // Town of Schuttgart
	};
	
	private MarketTowns()
	{
	}
	
	/**
	 * @param x world x
	 * @param y world y
	 * @return the town whose map covers the point, or {@link #NONE}
	 */
	public static int at(int x, int y)
	{
		for (Town town : TOWNS)
		{
			if (town.contains(x, y))
			{
				return town.id();
			}
		}
		
		return NONE;
	}
	
	public static boolean known(int id)
	{
		for (Town town : TOWNS)
		{
			if (town.id() == id)
			{
				return true;
			}
		}
		
		return false;
	}
}
