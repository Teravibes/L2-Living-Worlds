package org.l2jmobius.gameserver.fermata.atlas;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.logging.Logger;
import java.util.stream.Stream;
import java.util.zip.CRC32;

import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.data.SpawnTable;
import org.l2jmobius.gameserver.data.xml.BuyListData;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.data.xml.RecipeData;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.item.recipe.RecipeList;
import org.l2jmobius.gameserver.model.spawns.Spawn;
import org.l2jmobius.gameserver.fermata.drops.FermataDropTable;
import org.l2jmobius.gameserver.fermata.drops.FermataNpcTypes;
import org.l2jmobius.gameserver.managers.DayNightSpawnManager;
import org.l2jmobius.gameserver.managers.RaidBossSpawnManager;
import org.l2jmobius.gameserver.model.buylist.BuyListHolder;
import org.l2jmobius.gameserver.model.buylist.Product;

/**
 * Immutable data source of the Atlas packet family, rebuilt eagerly and swapped in only after a complete build. Holds nothing per player.
 */
public final class FermataAtlasCatalog
{
	private static final Logger LOGGER = Logger.getLogger(FermataAtlasCatalog.class.getName());
	
	public static final int PAGE_ROWS = 512;
	public static final int MAX_DROP_SOURCES = 128;
	public static final int MAX_SHOP_SOURCES = 32;
	public static final int MAX_RECIPE_SOURCES = 16;
	public static final int MAX_LOCATIONS = 32;
	
	public record CatalogRow(int npcId, int level, int flags, int spawnCount, int x, int y, int z, int respawnSeconds)
	{
	}
	
	/**
	 * One monster that drops an item.
	 * @param npcId the monster
	 * @param group the wire group
	 * @param categoryChance percent
	 * @param itemChance percent
	 * @param rolls the rolls per kill
	 * @param min at least 1
	 * @param max at least {@code min}
	 */
	public record DropSource(int npcId, int group, double categoryChance, double itemChance, int rolls, int min, int max)
	{
	}
	
	public record ShopSource(int npcId, int price)
	{
	}
	
	public record SpawnLocation(int x, int y, int z, int spawnCount, int respawnSeconds)
	{
	}
	
	public record EntryData(int level, int flags, int hp, int mp, int pAtk, int pDef, int mAtk, int mDef, int atkSpd, int exp, int sp, int aggroRange, int respawnSeconds, List<SpawnLocation> locations)
	{
	}
	
	private record Snapshot(int revision, List<CatalogRow> rows, Map<Integer, List<DropSource>> drops, Map<Integer, List<ShopSource>> shops, Map<Integer, List<Integer>> recipes, Map<Integer, EntryData> entries)
	{
	}
	
	private record Place(int x, int y, int z)
	{
	}
	
	private volatile Snapshot _snapshot = new Snapshot(1, List.of(), Map.of(), Map.of(), Map.of(), Map.of());
	
	private FermataAtlasCatalog()
	{
	}
	
	public synchronized void build()
	{
		final long started = System.nanoTime();
		final Map<Integer, NpcTemplate> monsters = new TreeMap<>();
		for (NpcTemplate template : NpcData.getInstance().getTemplates(candidate -> FermataNpcTypes.isMonsterType(candidate.getType())))
		{
			monsters.put(template.getId(), template);
		}
		
		final Map<Integer, List<SpawnLocation>> locations = collectLocations(monsters);
		final List<CatalogRow> rows = new ArrayList<>();
		final Map<Integer, EntryData> entries = new TreeMap<>();
		final Map<Integer, List<DropSource>> drops = new HashMap<>();
		for (NpcTemplate template : monsters.values())
		{
			final List<SpawnLocation> places = locations.get(template.getId());
			if ((places == null) || places.isEmpty())
			{
				continue;
			}
			
			places.sort(Comparator.comparingInt(SpawnLocation::spawnCount).reversed().thenComparingInt(SpawnLocation::x).thenComparingInt(SpawnLocation::y).thenComparingInt(SpawnLocation::z));
			final List<SpawnLocation> bounded = List.copyOf(places.subList(0, Math.min(MAX_LOCATIONS, places.size())));
			final int flags = flags(template);
			final SpawnLocation centre = bounded.getFirst();
			final int spawnCount = Math.min(0xffff, bounded.stream().mapToInt(SpawnLocation::spawnCount).sum());
			rows.add(new CatalogRow(template.getId(), Byte.toUnsignedInt(template.getLevel()), flags, spawnCount, centre.x(), centre.y(), centre.z(), centre.respawnSeconds()));
			entries.put(template.getId(), entry(template, flags, centre.respawnSeconds(), bounded));
			invertDrops(template, drops);
		}
		
		final Map<Integer, List<DropSource>> boundedDrops = boundDrops(drops);
		final Map<Integer, List<ShopSource>> shops = collectShops();
		final Map<Integer, List<Integer>> recipes = collectRecipes();
		final int revision = revision(rows, boundedDrops, shops, recipes, entries);
		_snapshot = new Snapshot(revision, List.copyOf(rows), Map.copyOf(boundedDrops), Map.copyOf(shops), Map.copyOf(recipes), Map.copyOf(entries));
		
		final long millis = (System.nanoTime() - started) / 1_000_000L;
		final long sourceItems = Stream.of(boundedDrops.keySet(), shops.keySet(), recipes.keySet()).flatMap(Collection::stream).distinct().count();
		LOGGER.info("Atlas catalogue: revision " + Integer.toUnsignedString(revision) + ", " + rows.size() + " monsters, " + sourceItems + " item sources, built in " + millis + " ms");
	}
	
	/**
	 * Authored, always-on spawns only: the datapack's spawn files and the raid boss spawn list. Rift, festival, olympiad, quest and GM spawns carry no spawn template id and never count, and neither do day/night gated spawns.
	 */
	// FERMATA-ADAPT: grand bosses spawned by scripts (GrandBossManager) are absent from SpawnTable, so they only appear here if a spawn file lists them. Add their spawn points if the Atlas should show them.
	private static Map<Integer, List<SpawnLocation>> collectLocations(Map<Integer, NpcTemplate> monsters)
	{
		final Set<Spawn> timed = DayNightSpawnManager.getInstance().getPeriodSpawns();
		final Set<Spawn> raids = Collections.newSetFromMap(new IdentityHashMap<>());
		raids.addAll(RaidBossSpawnManager.getInstance().getSpawns().values());
		
		final Map<Integer, List<SpawnLocation>> result = new HashMap<>();
		for (Map.Entry<Integer, Set<Spawn>> entry : SpawnTable.getInstance().getSpawnTable().entrySet())
		{
			if (!monsters.containsKey(entry.getKey()))
			{
				continue;
			}
			
			// One row per place: repeated single-point lines and a shared territory add up instead of crowding out the 32 listed locations.
			final Map<Place, SpawnLocation> places = new HashMap<>();
			for (Spawn spawn : entry.getValue())
			{
				if ((spawn.getAmount() <= 0) || timed.contains(spawn) || ((spawn.getNpcSpawnTemplateId() <= 0) && !raids.contains(spawn)))
				{
					continue;
				}
				
				final Place place = place(spawn);
				if (place != null)
				{
					final int respawn = Math.max(0, spawn.getRespawnDelay() / 1000);
					final SpawnLocation known = places.get(place);
					places.put(place, new SpawnLocation(place.x(), place.y(), place.z(), Math.min(0xffff, spawn.getAmount() + (known == null ? 0 : known.spawnCount())), known == null ? respawn : Math.max(respawn, known.respawnSeconds())));
				}
			}
			
			if (!places.isEmpty())
			{
				result.put(entry.getKey(), new ArrayList<>(places.values()));
			}
		}
		
		return result;
	}
	
	/** A single-point spawn uses its coordinates, a territory its centre. Banned sub-territories do not move the centre. */
	// FERMATA-ADAPT: ZoneForm.getCenterPoint is the form's own centre, not an area-weighted one. Spawn groups list every entry at its full amount even under random selection, check the counts if a pack relies on them.
	private static Place place(Spawn spawn)
	{
		if (spawn.getSpawnTerritory() != null)
		{
			final Location centre = spawn.getSpawnTerritory().getCenterPoint();
			return centre == null ? null : new Place(centre.getX(), centre.getY(), centre.getZ());
		}
		
		return (spawn.getX() == 0) && (spawn.getY() == 0) ? null : new Place(spawn.getX(), spawn.getY(), spawn.getZ());
	}
	
	private static int flags(NpcTemplate template)
	{
		int flags = 0;
		if (FermataNpcTypes.isRaidType(template.getType()))
		{
			flags |= 1;
		}
		
		if (FermataNpcTypes.isGrandBossType(template.getType()))
		{
			flags |= 2;
		}
		
		if (template.isAggressive() && (template.getAggroRange() > 0))
		{
			flags |= 4;
		}
		
		return flags;
	}
	
	private static EntryData entry(NpcTemplate template, int flags, int respawn, List<SpawnLocation> locations)
	{
		return new EntryData(Byte.toUnsignedInt(template.getLevel()), flags, whole(template.getBaseHpMax()), whole(template.getBaseMpMax()), whole(template.getBasePAtk()), whole(template.getBasePDef()), whole(template.getBaseMAtk()), whole(template.getBaseMDef()), whole(template.getBasePAtkSpd()), whole(template.getExp()), whole(template.getSP()), Math.max(0, template.getAggroRange()), respawn, locations);
	}
	
	private static int whole(double value)
	{
		if (!Double.isFinite(value) || (value <= 0))
		{
			return 0;
		}
		
		return (int) Math.min(Integer.MAX_VALUE, Math.round(value));
	}
	
	private static void invertDrops(NpcTemplate template, Map<Integer, List<DropSource>> result)
	{
		for (FermataDropTable.Category category : FermataDropTable.of(template))
		{
			for (FermataDropTable.Item item : category.items())
			{
				result.computeIfAbsent(item.itemId(), _ -> new ArrayList<>()).add(new DropSource(template.getId(), category.group(), category.chance(), item.chance(), category.rolls(), item.min(), item.max()));
			}
		}
	}
	
	private static Map<Integer, List<DropSource>> boundDrops(Map<Integer, List<DropSource>> input)
	{
		final Map<Integer, List<DropSource>> result = new TreeMap<>();
		for (Map.Entry<Integer, List<DropSource>> entry : input.entrySet())
		{
			entry.getValue().sort(Comparator.comparingDouble(FermataAtlasCatalog::perKill).reversed().thenComparingInt(DropSource::npcId));
			result.put(entry.getKey(), List.copyOf(entry.getValue().subList(0, Math.min(MAX_DROP_SOURCES, entry.getValue().size()))));
		}
		
		return result;
	}
	
	private static double perKill(DropSource source)
	{
		final double item = Math.clamp(source.itemChance() / 100, 0d, 1d);
		final double perRoll = source.group() == FermataDropTable.GROUP_SPOIL ? item : Math.clamp(source.categoryChance() / 100, 0d, 1d) * item;
		return 1 - Math.pow(1 - perRoll, source.rolls());
	}
	
	private static Map<Integer, List<ShopSource>> collectShops()
	{
		final Map<Integer, List<ShopSource>> result = new TreeMap<>();
		for (BuyListHolder list : BuyListData.getInstance().getBuyLists())
		{
			if (list.getNpcsAllowed() == null)
			{
				continue;
			}
			
			for (Product product : list.getProducts())
			{
				for (int npcId : list.getNpcsAllowed())
				{
					if ((product.getItemId() > 0) && (npcId > 0))
					{
						result.computeIfAbsent(product.getItemId(), _ -> new ArrayList<>()).add(new ShopSource(npcId, Math.max(0, product.getPrice())));
					}
				}
			}
		}
		
		for (Map.Entry<Integer, List<ShopSource>> entry : result.entrySet())
		{
			final List<ShopSource> sorted = entry.getValue().stream().distinct().sorted(Comparator.comparingInt(ShopSource::price).thenComparingInt(ShopSource::npcId)).toList();
			entry.setValue(List.copyOf(sorted.subList(0, Math.min(MAX_SHOP_SOURCES, sorted.size()))));
		}
		
		return result;
	}
	
	private static Map<Integer, List<Integer>> collectRecipes()
	{
		final Map<Integer, List<Integer>> result = new TreeMap<>();
		for (RecipeList recipe : RecipeData.getInstance().getRecipes())
		{
			if ((recipe != null) && (recipe.getItemId() > 0) && (recipe.getRecipeId() > 0))
			{
				result.computeIfAbsent(recipe.getItemId(), _ -> new ArrayList<>()).add(recipe.getRecipeId());
			}
		}
		
		for (Map.Entry<Integer, List<Integer>> entry : result.entrySet())
		{
			final List<Integer> sorted = entry.getValue().stream().distinct().sorted().toList();
			entry.setValue(List.copyOf(sorted.subList(0, Math.min(MAX_RECIPE_SOURCES, sorted.size()))));
		}
		
		return result;
	}
	
	private static int revision(List<CatalogRow> rows, Map<Integer, List<DropSource>> drops, Map<Integer, List<ShopSource>> shops, Map<Integer, List<Integer>> recipes, Map<Integer, EntryData> entries)
	{
		final CRC32 crc = new CRC32();
		for (CatalogRow row : rows)
		{
			for (int value : new int[]
			{
				row.npcId(),
				row.level(),
				row.flags(),
				row.spawnCount(),
				row.x(),
				row.y(),
				row.z(),
				row.respawnSeconds()
			})
			{
				update(crc, value);
			}
		}
		
		for (Map.Entry<Integer, List<DropSource>> item : drops.entrySet())
		{
			update(crc, item.getKey());
			for (DropSource source : item.getValue())
			{
				update(crc, source.npcId());
				update(crc, source.group());
				update(crc, Double.doubleToLongBits(source.categoryChance()));
				update(crc, Double.doubleToLongBits(source.itemChance()));
				update(crc, source.rolls());
				update(crc, source.min());
				update(crc, source.max());
			}
		}
		
		for (Map.Entry<Integer, List<ShopSource>> item : shops.entrySet())
		{
			for (ShopSource source : item.getValue())
			{
				update(crc, item.getKey());
				update(crc, source.npcId());
				update(crc, source.price());
			}
		}
		
		for (Map.Entry<Integer, List<Integer>> item : recipes.entrySet())
		{
			for (int recipe : item.getValue())
			{
				update(crc, item.getKey());
				update(crc, recipe);
			}
		}
		
		for (Map.Entry<Integer, EntryData> item : entries.entrySet())
		{
			update(crc, item.getKey());
			final EntryData e = item.getValue();
			for (int value : new int[]
			{
				e.level(),
				e.flags(),
				e.hp(),
				e.mp(),
				e.pAtk(),
				e.pDef(),
				e.mAtk(),
				e.mDef(),
				e.atkSpd(),
				e.exp(),
				e.sp(),
				e.aggroRange(),
				e.respawnSeconds()
			})
			{
				update(crc, value);
			}
			
			for (SpawnLocation location : e.locations())
			{
				update(crc, location.x());
				update(crc, location.y());
				update(crc, location.z());
				update(crc, location.spawnCount());
			}
		}
		
		for (float rate : new float[]
		{
			RatesConfig.RATE_DEATH_DROP_CHANCE_MULTIPLIER,
			RatesConfig.RATE_DEATH_DROP_AMOUNT_MULTIPLIER,
			RatesConfig.RATE_RAID_DROP_CHANCE_MULTIPLIER,
			RatesConfig.RATE_RAID_DROP_AMOUNT_MULTIPLIER,
			RatesConfig.RATE_SPOIL_DROP_CHANCE_MULTIPLIER,
			RatesConfig.RATE_SPOIL_DROP_AMOUNT_MULTIPLIER,
			RatesConfig.RATE_HERB_DROP_CHANCE_MULTIPLIER,
			RatesConfig.RATE_HERB_DROP_AMOUNT_MULTIPLIER
		})
		{
			update(crc, Float.floatToIntBits(rate));
		}
		
		final int value = (int) crc.getValue();
		return value == 0 ? 1 : value;
	}
	
	private static void update(CRC32 crc, int value)
	{
		for (int shift = 0; shift < Integer.SIZE; shift += Byte.SIZE)
		{
			crc.update(value >>> shift);
		}
	}
	
	private static void update(CRC32 crc, long value)
	{
		for (int shift = 0; shift < Long.SIZE; shift += Byte.SIZE)
		{
			crc.update((int) (value >>> shift));
		}
	}
	
	public int revision()
	{
		return _snapshot.revision();
	}
	
	public int monsterTotal()
	{
		return _snapshot.rows().size();
	}
	
	public int pageCount()
	{
		return Math.max(1, (_snapshot.rows().size() + PAGE_ROWS - 1) / PAGE_ROWS);
	}
	
	public List<CatalogRow> page(int page)
	{
		final List<CatalogRow> rows = _snapshot.rows();
		final int from = page * PAGE_ROWS;
		if ((page < 0) || (from < 0) || (from >= rows.size()))
		{
			return List.of();
		}
		
		return rows.subList(from, Math.min(rows.size(), from + PAGE_ROWS));
	}
	
	public List<DropSource> dropSources(int itemId)
	{
		return _snapshot.drops().getOrDefault(itemId, List.of());
	}
	
	public List<ShopSource> shopSources(int itemId)
	{
		return _snapshot.shops().getOrDefault(itemId, List.of());
	}
	
	public List<Integer> recipeSources(int itemId)
	{
		return _snapshot.recipes().getOrDefault(itemId, List.of());
	}
	
	public EntryData entry(int npcId)
	{
		return _snapshot.entries().get(npcId);
	}
	
	public static FermataAtlasCatalog getInstance()
	{
		return SingletonHolder.INSTANCE;
	}
	
	private static final class SingletonHolder
	{
		protected static final FermataAtlasCatalog INSTANCE = new FermataAtlasCatalog();
	}
}
