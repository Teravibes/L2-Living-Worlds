package org.l2jmobius.gameserver.fermata.crafting;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import java.util.zip.CRC32;

import org.l2jmobius.gameserver.data.enums.StatType;
import org.l2jmobius.gameserver.data.holders.RecipeHolder;
import org.l2jmobius.gameserver.data.holders.RecipeStatHolder;
import org.l2jmobius.gameserver.data.xml.RecipeData;
import org.l2jmobius.gameserver.model.item.recipe.RecipeList;

/**
 * Immutable recipe catalogue of the optional crafting planner. Holds no player state. Unavailable until the first build; a request never builds it.
 */
public final class FermataCraftingCatalog
{
	private static final Logger LOGGER = Logger.getLogger(FermataCraftingCatalog.class.getName());
	
	public static final int MAX_RECIPES = 8192;
	public static final int MAX_PAGE_RECIPES = 128;
	/** Body bytes of one page, including its header. */
	public static final int MAX_PAGE_BODY = 16384;
	public static final int MAX_MATERIALS = 32;
	public static final int HEADER_LENGTH = 18;
	public static final int ROW_LENGTH = 28;
	public static final int MATERIAL_LENGTH = 12;
	public static final int FLAG_DWARVEN = 1;
	/** The recipe exists but cannot be represented; it carries no ingredients. */
	public static final int FLAG_UNAVAILABLE = 2;
	
	private static final Snapshot UNAVAILABLE = new Snapshot(false, 0, 0, List.of());
	
	public record Material(int itemId, long count)
	{
	}
	
	public record Row(int recipeId, int scrollItemId, int productItemId, long productCount, int successRate, int level, int flags, int mpCost, List<Material> materials)
	{
		public int bodyLength()
		{
			return ROW_LENGTH + (MATERIAL_LENGTH * materials.size());
		}
	}
	
	/**
	 * One complete catalogue. An unavailable one has no revision, rows or pages.
	 */
	public record Snapshot(boolean available, int revision, int recipeTotal, List<List<Row>> pages)
	{
		public int pageCount()
		{
			return pages.size();
		}
		
		public List<Row> page(int page)
		{
			return (page < 0) || (page >= pages.size()) ? List.of() : pages.get(page);
		}
	}
	
	private volatile Snapshot _snapshot = UNAVAILABLE;
	
	private FermataCraftingCatalog()
	{
	}
	
	/**
	 * Rebuilds the snapshot from the loaded recipes and swaps it in only after the build succeeds.
	 */
	public synchronized void build()
	{
		final long started = System.nanoTime();
		final Collection<RecipeList> recipes = RecipeData.getInstance().getRecipes();
		final Snapshot snapshot = snapshot(recipes);
		_snapshot = snapshot;
		final long millis = (System.nanoTime() - started) / 1_000_000L;
		if (snapshot.available())
		{
			LOGGER.info("Crafting catalogue: revision " + snapshot.revision() + ", " + snapshot.recipeTotal() + " recipes, " + snapshot.pageCount() + " pages, built in " + millis + " ms");
		}
		else
		{
			LOGGER.warning("Crafting catalogue unavailable: " + recipes.size() + " recipes exceed the limit of " + MAX_RECIPES + " or repeat a recipe id.");
		}
	}
	
	public Snapshot snapshot()
	{
		return _snapshot;
	}
	
	private static Snapshot snapshot(Collection<RecipeList> recipes)
	{
		final List<Row> rows = new ArrayList<>(recipes.size());
		for (RecipeList recipe : recipes)
		{
			if ((recipe != null) && (recipe.getId() > 0) && (recipe.getRecipeId() > 0) && (recipe.getItemId() > 0) && (recipe.getCount() > 0))
			{
				rows.add(row(recipe));
			}
		}
		
		if (rows.size() > MAX_RECIPES)
		{
			return UNAVAILABLE;
		}
		
		rows.sort(Comparator.comparingInt(Row::recipeId));
		for (int index = 1; index < rows.size(); index++)
		{
			if (rows.get(index - 1).recipeId() == rows.get(index).recipeId())
			{
				return UNAVAILABLE;
			}
		}
		
		return new Snapshot(true, revision(rows), rows.size(), pages(rows));
	}
	
	/**
	 * A recipe outside the published ranges keeps its identity and is never truncated to fit.
	 */
	private static Row row(RecipeList recipe)
	{
		final int flags = recipe.isDwarvenRecipe() ? FLAG_DWARVEN : 0;
		// The client rejects a repeated ingredient; the recipe needs the sum of its lines either way.
		final Map<Integer, Long> materials = new LinkedHashMap<>();
		boolean representable = (recipe.getLevel() >= 0) && (recipe.getLevel() <= 255) && (recipe.getSuccessRate() >= 0) && (recipe.getSuccessRate() <= 100);
		for (RecipeHolder material : recipe.getRecipes())
		{
			representable &= (material.getItemId() > 0) && (material.getQuantity() > 0);
			materials.merge(material.getItemId(), (long) material.getQuantity(), Long::sum);
		}
		
		if (!representable || (materials.size() > MAX_MATERIALS))
		{
			return new Row(recipe.getId(), recipe.getRecipeId(), recipe.getItemId(), recipe.getCount(), 0, 0, flags | FLAG_UNAVAILABLE, 0, List.of());
		}
		
		final List<Material> rows = new ArrayList<>(materials.size());
		for (Map.Entry<Integer, Long> material : materials.entrySet())
		{
			rows.add(new Material(material.getKey(), material.getValue()));
		}
		
		int mpCost = 0;
		for (RecipeStatHolder use : recipe.getStatUse())
		{
			if (use.getType() == StatType.MP)
			{
				mpCost += Math.max(0, use.getValue());
			}
		}
		
		return new Row(recipe.getId(), recipe.getRecipeId(), recipe.getItemId(), recipe.getCount(), recipe.getSuccessRate(), recipe.getLevel(), flags, mpCost, List.copyOf(rows));
	}
	
	/**
	 * Greedy pages under both the row and the body limit; an empty set is one empty page.
	 */
	private static List<List<Row>> pages(List<Row> rows)
	{
		final List<List<Row>> pages = new ArrayList<>();
		List<Row> page = new ArrayList<>();
		int bytes = HEADER_LENGTH;
		for (Row row : rows)
		{
			if (!page.isEmpty() && ((page.size() == MAX_PAGE_RECIPES) || ((bytes + row.bodyLength()) > MAX_PAGE_BODY)))
			{
				pages.add(List.copyOf(page));
				page = new ArrayList<>();
				bytes = HEADER_LENGTH;
			}
			
			page.add(row);
			bytes += row.bodyLength();
		}
		
		pages.add(List.copyOf(page));
		return List.copyOf(pages);
	}
	
	/**
	 * A 31-bit digest of every row in order, so unchanged data keeps its revision across restarts.
	 */
	private static int revision(List<Row> rows)
	{
		final CRC32 crc = new CRC32();
		for (Row row : rows)
		{
			update(crc, row.recipeId());
			update(crc, row.scrollItemId());
			update(crc, row.productItemId());
			update(crc, row.productCount());
			update(crc, row.successRate());
			update(crc, row.level());
			update(crc, row.flags());
			update(crc, row.mpCost());
			update(crc, row.materials().size());
			for (Material material : row.materials())
			{
				update(crc, material.itemId());
				update(crc, material.count());
			}
		}
		
		final int value = (int) (crc.getValue() & Integer.MAX_VALUE);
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
	
	public static FermataCraftingCatalog getInstance()
	{
		return SingletonHolder.INSTANCE;
	}
	
	private static final class SingletonHolder
	{
		protected static final FermataCraftingCatalog INSTANCE = new FermataCraftingCatalog();
	}
}
