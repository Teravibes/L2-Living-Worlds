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
package org.l2jmobius.gameserver.managers;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.RecipeData;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerCraftItem;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerStoreItem;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.recipe.RecipeList;
import org.l2jmobius.gameserver.model.item.type.CrystalType;
import org.l2jmobius.gameserver.model.item.type.EtcItemType;
import org.l2jmobius.gameserver.model.item.type.ItemType;

/**
 * Procedurally fills a fake player's private store with believable, obtainable stock.
 * <p>
 * Everything is driven by the datapack item table, so prices and grades are the game's own:
 * <ul>
 * <li><b>Realistic pricing</b> - each line is {@link ItemTemplate#getReferencePrice()} times a small
 * markup (sellers ask above, buyers offer below). No hand-tuned price list to maintain. The whole scale is
 * shifted by the live {@code FakePlayerStorePriceMultiplier} rate ({@link #effRef(int)}), so a server on an
 * inflated adena rate can raise store prices to match with one knob without changing the relative prices.
 * Recipes, crafting materials and parts, and blessed enchant scrolls get an extra multiplier on top
 * ({@link #effRef(ItemTemplate)}, FPC-397), since their reference prices are far below what players pay for them.</li>
 * <li><b>Grade scarcity</b> - equipment is picked by a weighted grade roll (no-grade/D common, S
 * extremely rare) and additionally capped by the vendor's level, so a low-level town never floods with
 * S-grade and high grades stay scarce everywhere.</li>
 * <li><b>Sensible amounts</b> - stackable goods (shots, mats, scrolls) come in bulk sized by their
 * value (cheap shots in the thousands, costly mats in single digits); equipment comes one at a time.</li>
 * <li><b>Matching titles</b> - {@link #title(String, List)} builds the sign ("SSD 100a, Iron Ore 5k")
 * straight from the generated stock, so what is advertised is what is actually inside.</li>
 * </ul>
 */
public class FakePlayerStoreFactory
{
	// Synthetic, store-local object ids for SELL lines so the client can round-trip a purchase request.
	// They never address a real world object; the buy handler matches them only within one vendor.
	private static final AtomicInteger STORE_ITEM_OID = new AtomicInteger(0x60000000);

	// Relative scarcity per grade, indexed by CrystalType ordinal (NONE, D, C, B, A, S).
	private static final int[] GRADE_WEIGHT =
	{
		26, // NONE
		30, // D
		22, // C
		12, // B
		7, // A
		3 // S
	};

	// Currencies never belong in a *generic* store (a vendor "WTB Adena" makes no sense). Ancient Adena is
	// the deliberate exception: dedicated AA vendors (store="AASELL"/"AABUY") trade it for regular adena so a
	// solo player can turn seal-stone winnings into money or buy some to spend at the Mammon merchants.
	private static final int ADENA_ID = 57;
	private static final int ANCIENT_ADENA_ID = 5575;

	// Adena paid per unit of Ancient Adena at the dedicated AA vendors. Set well above the Seven Signs priest's
	// 1:1 black market so cashing seal-stone winnings out for real adena is actually worthwhile. Keep SELL > BUY
	// so nobody can buy AA cheap from one vendor and sell it dear to another for free adena.
	private static final int ANCIENT_ADENA_SELL_UNIT = 18; // vendor sells AA to the player (player buys AA with adena)
	private static final int ANCIENT_ADENA_BUY_UNIT = 12; // vendor buys AA from the player (player sells AA for adena)
	// How much AA a single vendor offers / wants, so restocked market has believable, finite depth.
	private static final int ANCIENT_ADENA_SELL_STOCK_MIN = 2000;
	private static final int ANCIENT_ADENA_SELL_STOCK_MAX = 20000;
	private static final int ANCIENT_ADENA_BUY_STOCK_MIN = 500_000; // a ton: a player or bot with a big pile of seal stone winnings can sell it all
	private static final int ANCIENT_ADENA_BUY_STOCK_MAX = 2_000_000;
	// An AA vendor whose line falls below this share of its minimum is filled again with a fresh roll (it stays open
	// instead of closing until the next restart).
	private static final double ANCIENT_ADENA_REFILL_SHARE = 0.25;

	// Small towns keep shots readily available, while full-stock market hubs devote far fewer stalls to them.
	// Hubs instead reserve a large share for dedicated material sellers, so their much larger populations expose
	// a broad crafting market rather than repeating the same two shot lines.
	private static final int SHOT_SELLER_CHANCE = 30;
	private static final int HUB_SHOT_SELLER_CHANCE = 12;
	private static final int HUB_MATERIAL_SELLER_CHANCE = 45;
	private static final int SHOT_STACK_MIN = 5000;
	private static final int SHOT_STACK_MAX = 25000;

	// Variant prefixes that should lose to the plain item when the rest matches (e.g. prefer "Soulshot: D-grade" over "Beast Soulshot").
	private static final String[] MATCH_NOISE =
	{
		"beast", "compressed", "package", "greater", "box", "event", "blessed"
	};

	private static volatile boolean _built = false;
	private static volatile FakePlayerStoreSupply _supply; // the goods SELL stores are made from, or null
	private static final int SUPPLIED_MAX_LINES = 5; // a supplied SELL store holds at most this many different items
	private static final int MIN_SUPPLY_LINES = 2; // a supplied SELL store needs at least this many different items
	private static final EnumMap<CrystalType, List<ItemTemplate>> EQUIP = new EnumMap<>(CrystalType.class);
	private static final EnumMap<CrystalType, List<ItemTemplate>> BULK = new EnumMap<>(CrystalType.class);
	private static final EnumMap<CrystalType, List<ItemTemplate>> MATERIALS = new EnumMap<>(CrystalType.class);
	private static volatile Map<CrystalType, List<RecipeList>> _recipes; // see recipes()
	private static volatile int _recipesVersion;

	private FakePlayerStoreFactory()
	{
	}

	/**
	 * Builds the item catalog once: equipment bucketed by grade, plus a bulk pool of stackable
	 * consumables/materials. Only tradeable, sellable, sanely priced items are kept.
	 */
	private static void build()
	{
		if (_built)
		{
			return;
		}
		synchronized (FakePlayerStoreFactory.class)
		{
			if (_built)
			{
				return;
			}
			for (CrystalType grade : CrystalType.values())
			{
				EQUIP.put(grade, new ArrayList<>());
				BULK.put(grade, new ArrayList<>());
				MATERIALS.put(grade, new ArrayList<>());
			}
			for (ItemTemplate item : ItemData.getInstance().getAllItems())
			{
				if (item == null)
				{
					continue;
				}
				if ((item.getId() == ADENA_ID) || (item.getId() == ANCIENT_ADENA_ID))
				{
					continue;
				}
				if (!FakePlayerStoreEligibility.isAllowed(item.getId()))
				{
					continue;
				}
				final String name = item.getName();
				if ((name == null) || name.isEmpty() || name.equalsIgnoreCase("NULL"))
				{
					continue;
				}
				final int price = item.getReferencePrice();
				if ((price <= 0) || (price > 200_000_000))
				{
					continue;
				}
				if (!item.isTradeable() || !item.isSellable() || item.isQuestItem())
				{
					continue;
				}
				if (item.isEquipable())
				{
					EQUIP.get(item.getCrystalType()).add(item);
				}
				else if (item.isStackable() && isBulkType(item))
				{
					// Shots are handled exclusively by the dedicated shot-seller pass (see maybeAddShotStock, a
					// controlled percentage of shops). Keep them OUT of the incidental bulk pool: otherwise ordinary
					// vendors would also randomly stock a shot line and - because the sign now headlines shots - far
					// more than the intended share of shops would advertise as shot sellers.
					if (FakePlayerStorePricing.shotAbbrev(item.getName()) != null)
					{
						continue;
					}
					// Bucket the remaining consumables/mats by their crystal grade (gradeless mats fall into NONE and
					// stay available to every town). Keep a material-only index as well so market hubs can create
					// recognizable crafting-supply stalls instead of hoping the broad bulk lottery finds materials.
					BULK.get(item.getCrystalType()).add(item);
					if (item.getItemType() == EtcItemType.MATERIAL)
					{
						MATERIALS.get(item.getCrystalType()).add(item);
					}
				}
			}
			_built = true;
		}
	}

	/**
	 * Recipes bucketed by the grade of the item they produce, so crafters honour the same level-gating and scarcity as
	 * sellers. Rebuilt when {@link RecipeData#getVersion()} moved (a module added recipes, or one was kept from the bots).
	 */
	private static Map<CrystalType, List<RecipeList>> recipes()
	{
		final int version = RecipeData.getInstance().getVersion();
		Map<CrystalType, List<RecipeList>> buckets = _recipes;
		if ((buckets != null) && (_recipesVersion == version))
		{
			return buckets;
		}
		buckets = new EnumMap<>(CrystalType.class);
		for (CrystalType grade : CrystalType.values())
		{
			buckets.put(grade, new ArrayList<>());
		}
		for (RecipeList recipe : RecipeData.getInstance().getAllRecipes())
		{
			if ((recipe == null) || RecipeData.getInstance().isBotExcluded(recipe.getId()))
			{
				continue;
			}
			final ItemTemplate product = ItemData.getInstance().getTemplate(recipe.getItemId());
			if ((product == null) || (product.getReferencePrice() <= 0) || !product.isTradeable())
			{
				continue;
			}
			final String name = product.getName();
			if ((name == null) || name.isEmpty() || name.equalsIgnoreCase("NULL"))
			{
				continue;
			}
			buckets.get(product.getCrystalType()).add(recipe);
		}
		_recipesVersion = version;
		_recipes = buckets;
		return buckets;
	}

	/** Keeps the bulk pool to consumables/materials players actually stock up on. */
	private static boolean isBulkType(ItemTemplate item)
	{
		final ItemType type = item.getItemType();
		if (!(type instanceof EtcItemType))
		{
			return false;
		}
		switch ((EtcItemType) type)
		{
			case NONE: // soulshots / spiritshots and misc tradeable goods
			case ARROW:
			case POTION:
			case ELIXIR:
			case SCROLL:
			case SCRL_ENCHANT_WP:
			case SCRL_ENCHANT_AM:
			case BLESS_SCRL_ENCHANT_WP:
			case BLESS_SCRL_ENCHANT_AM:
			case MATERIAL:
			{
				return true;
			}
			default:
			{
				return false;
			}
		}
	}

	/** Highest grade a vendor of this level is allowed to surface. */
	private static CrystalType maxGrade(int level)
	{
		if (level < 20)
		{
			return CrystalType.D;
		}
		if (level < 40)
		{
			return CrystalType.C;
		}
		if (level < 52)
		{
			return CrystalType.B;
		}
		if (level < 61)
		{
			return CrystalType.A;
		}
		return CrystalType.S;
	}

	/**
	 * Picks one equipment item: a weighted grade roll (capped by level) then a random item of that
	 * grade, stepping down to a lower grade if the rolled bucket happens to be empty.
	 */
	/**
	 * Picks one item from grade-bucketed pools: a weighted grade roll capped at {@code maxOrdinal}, then a
	 * random item of that grade, stepping down to a lower grade if the rolled bucket happens to be empty.
	 * @param buckets the grade-keyed pool (equipment or consumables)
	 * @param maxOrdinal the highest {@link CrystalType} ordinal allowed (the vendor's grade cap)
	 */
	private static ItemTemplate pickGraded(EnumMap<CrystalType, List<ItemTemplate>> buckets, int maxOrdinal)
	{
		int total = 0;
		for (int i = 0; i <= maxOrdinal; i++)
		{
			total += GRADE_WEIGHT[i];
		}
		if (total <= 0)
		{
			return null;
		}
		for (int attempt = 0; attempt < 6; attempt++)
		{
			int roll = Rnd.get(total);
			int chosen = 0;
			for (int i = 0; i <= maxOrdinal; i++)
			{
				roll -= GRADE_WEIGHT[i];
				if (roll < 0)
				{
					chosen = i;
					break;
				}
			}
			for (int i = chosen; i >= 0; i--)
			{
				final List<ItemTemplate> bucket = buckets.get(CrystalType.values()[i]);
				if (!bucket.isEmpty())
				{
					return bucket.get(Rnd.get(bucket.size()));
				}
			}
		}
		return null;
	}

	private static ItemTemplate pickEquip(int maxOrdinal)
	{
		return pickGraded(EQUIP, maxOrdinal);
	}

	/** Consumables are now grade-gated like equipment, so a low-level town surfaces its own tier of shots. */
	private static ItemTemplate pickBulk(int maxOrdinal)
	{
		return pickGraded(BULK, maxOrdinal);
	}

	private static ItemTemplate pickMaterial(int maxOrdinal)
	{
		return pickGraded(MATERIALS, maxOrdinal);
	}

	/**
	 * Adds a reliable shot pair to a SELL store selected as a shot stall.
	 * Regular towns use the vendor's grade cap; full-stock hubs randomize D/C/B/A/S.
	 */
	private static void addShotStock(List<FakePlayerStoreItem> stock, Set<Integer> seen, int cap, boolean fullStock)
	{
		final CrystalType grade = fullStock ? randomShotGrade(cap) : shotGradeForCap(cap);
		addShotLine(stock, seen, "Soulshot " + shotGradeLetter(grade));
		addShotLine(stock, seen, "Blessed Spiritshot " + shotGradeLetter(grade));
	}

	/**
	 * For normal towns, use the highest appropriate D/C/B/A/S grade.
	 */
	private static CrystalType shotGradeForCap(int cap)
	{
		final int min = CrystalType.D.ordinal();
		final int max = Math.min(cap, CrystalType.S.ordinal());
		return CrystalType.values()[Math.max(min, max)];
	}

	/**
	 * For market hubs, spread selected shot sellers across D/C/B/A/S.
	 */
	private static CrystalType randomShotGrade(int cap)
	{
		final int min = CrystalType.D.ordinal();
		final int max = Math.min(cap, CrystalType.S.ordinal());
		return CrystalType.values()[Rnd.get(min, Math.max(min, max))];
	}

	private static String shotGradeLetter(CrystalType grade)
	{
		switch (grade)
		{
			case D:
			{
				return "D";
			}
			case C:
			{
				return "C";
			}
			case B:
			{
				return "B";
			}
			case A:
			{
				return "A";
			}
			case S:
			{
				return "S";
			}
			default:
			{
				return "D";
			}
		}
	}

	private static void addShotLine(List<FakePlayerStoreItem> stock, Set<Integer> seen, String phrase)
	{
		final ItemTemplate item = findItemByName(phrase);
		if ((item == null) || !seen.add(item.getId()))
		{
			return;
		}

		final int count = Rnd.get(SHOT_STACK_MIN, SHOT_STACK_MAX);
		final int price = priced(effRef(item), 1.0, 1.25);
		stock.add(line(item, 0, count, price));
	}

	/** The grade cap a vendor surfaces: full range for a market hub, else gated by its level. */
	private static int gradeCap(int level, boolean fullStock)
	{
		return fullStock ? (CrystalType.values().length - 1) : maxGrade(level).ordinal();
	}

	/**
	 * Best-effort resolve of a free-text item phrase from a trade-chat ad (e.g. "soulshots d grade",
	 * "iron ore") to a real tradeable item. Token-based: punctuation is ignored, plurals are folded and
	 * filler words ("grade", "cheap"…) dropped, so messy phrasing still finds "Soulshot: D-grade".
	 * @param phrase the words after WTS/WTB
	 * @return the closest matching item, or {@code null} if nothing reasonable matched
	 */
	public static ItemTemplate findItemByName(String phrase)
	{
		return findItemByName(phrase, true);
	}

	/**
	 * Like {@link #findItemByName(String)} but ignoring the trade allow-list, so it resolves any real, normally-named
	 * tradeable item a player might mean - including ones bots do not actually trade. Used to tell a real item the
	 * bots simply do not deal ("nobody here buys that") apart from an unrecognisable phrase (FPC-052 follow-up).
	 * @param phrase the words after WTS/WTB
	 * @return the closest matching real tradeable item, or {@code null} if the phrase names no such item
	 */
	public static ItemTemplate findKnownItemByName(String phrase)
	{
		return findItemByName(phrase, false);
	}

	private static ItemTemplate findItemByName(String phrase, boolean allowedOnly)
	{
		final List<ItemTemplate> ranked = rankItems(phrase, allowedOnly, 1);
		return ranked.isEmpty() ? null : ranked.get(0);
	}

	/**
	 * The tradeable item whose whole name is exactly the phrase, ignoring case, punctuation and spacing ("blue wolf
	 * breastplate" is Blue Wolf Breastplate, never Blue Wolf Breastplate Part). Used before the brain's reading, which can
	 * turn a correctly typed name into a different item.
	 * @param phrase the words naming the item
	 * @return the item, or {@code null} when no allowed item has exactly that name
	 */
	public static ItemTemplate findExactItemByName(String phrase)
	{
		final String wanted = plainName(phrase);
		if (wanted.isEmpty())
		{
			return null;
		}
		for (ItemTemplate item : ItemData.getInstance().getAllItems())
		{
			if ((item == null) || (item.getId() == ADENA_ID) || (item.getId() == ANCIENT_ADENA_ID) || !FakePlayerStoreEligibility.isAllowed(item.getId()))
			{
				continue;
			}
			final int price = item.getReferencePrice();
			if ((price <= 0) || (price > 200_000_000) || !item.isTradeable() || !item.isSellable() || item.isQuestItem())
			{
				continue;
			}
			if (wanted.equals(plainName(item.getName())))
			{
				return item;
			}
		}
		return null;
	}

	/** A name in lower case letters with single spaces between words, digits and punctuation dropped. */
	static String plainName(String name)
	{
		return (name == null) ? "" : name.toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", " ").trim();
	}

	/**
	 * Items that match a phrase equally well as the best match, best first (at most {@code limit}). More than one
	 * entry means the phrase is ambiguous and the bot should ask which one was meant.
	 * @param phrase the words naming the item
	 * @param limit the most candidates to return
	 * @return the tied-best matches, or an empty list when nothing matched
	 */
	public static List<ItemTemplate> findCloseMatches(String phrase, int limit)
	{
		return rankItems(phrase, true, Math.max(1, limit));
	}

	private static List<ItemTemplate> rankItems(String phrase, boolean allowedOnly, int limit)
	{
		// FPC-198: exact words first; only when nothing matches is a small typo per word allowed, so a misspelt name
		// (the brain's "Homunculus Sword" for "Homunkulus's Sword") still resolves, and an exact match always wins.
		final List<ItemTemplate> exact = rankItems(phrase, allowedOnly, limit, false);
		return exact.isEmpty() ? rankItems(phrase, allowedOnly, limit, true) : exact;
	}

	private static List<ItemTemplate> rankItems(String phrase, boolean allowedOnly, int limit, boolean fuzzy)
	{
		final List<String> wanted = matchTokens(phrase);
		final List<ItemTemplate> result = new ArrayList<>();
		if (wanted.isEmpty())
		{
			return result;
		}
		final List<ItemTemplate> items = new ArrayList<>();
		final List<Integer> scores = new ArrayList<>();
		int bestScore = Integer.MAX_VALUE;
		for (ItemTemplate item : ItemData.getInstance().getAllItems())
		{
			if ((item == null) || (item.getId() == ADENA_ID) || (item.getId() == ANCIENT_ADENA_ID))
			{
				continue;
			}
			if (allowedOnly && !FakePlayerStoreEligibility.isAllowed(item.getId()))
			{
				continue;
			}
			final int price = item.getReferencePrice();
			if ((price <= 0) || (price > 200_000_000) || !item.isTradeable() || !item.isSellable() || item.isQuestItem())
			{
				continue;
			}
			final String name = item.getName();
			if ((name == null) || name.isEmpty())
			{
				continue;
			}
			// Skip "Common Item" weapon variants (e.g. "Saber*Artisan's Sword"), whose stock name carries a '*'.
			// Their base-weapon tokens ("artisan", "sword") match a plain phrase, so without this a WTS/WTB for a
			// normal item resolves to the '*' variant and the whole deal is set up for the wrong item (FPC-052).
			if (name.indexOf('*') >= 0)
			{
				continue;
			}
			final List<String> have = matchTokens(name);
			final int typos = FakePlayerStorePricing.tokenMatchCost(have, wanted, fuzzy);
			if (typos < 0)
			{
				continue; // every meaningful word the player typed must be in the item name
			}
			int score = (have.size() - wanted.size()) + (typos * 3); // fewer extra words and fewer typos = closer match
			for (String noise : MATCH_NOISE)
			{
				if (have.contains(noise))
				{
					score += 5; // a plain item beats a Beast/Compressed/... variant
				}
			}
			items.add(item);
			scores.add(score);
			bestScore = Math.min(bestScore, score);
		}
		for (int i = 0; (i < items.size()) && (result.size() < limit); i++)
		{
			if (scores.get(i) == bestScore)
			{
				result.add(items.get(i));
			}
		}
		return result;
	}

	/** Normalises a name/phrase to lowercase word tokens: strips punctuation, drops filler, folds plurals. */
	private static List<String> matchTokens(String text)
	{
		return FakePlayerStorePricing.matchTokens(text);
	}

	/**
	 * One-line stock for a bot that is SELLING a specific item to the player (a WTB responder).
	 * @param itemId the item to sell
	 * @return a one-entry sell stock, or empty if the item is unknown
	 */
	public static List<FakePlayerStoreItem> dealSellStock(int itemId)
	{
		return dealSellStock(itemId, 0, 0);
	}

	/**
	 * Sell stock at an optional explicit agreed price per unit and optional requested quantity.
	 * @param itemId the item to sell
	 * @param unitPrice the agreed adena per unit, or 0 to auto-price
	 * @param requestedCount requested stack count, or 0 to auto-size
	 * @return a one-entry sell stock
	 */
	public static List<FakePlayerStoreItem> dealSellStock(int itemId, int unitPrice, int requestedCount)
	{
		return dealSellStock(itemId, unitPrice, requestedCount, 0);
	}

	/**
	 * Sell stock for an enchanted item: the reference price is lifted by the enchant multiplier (when enabled).
	 * @param enchant the enchant level of the piece the bot sells (0 for none)
	 */
	public static List<FakePlayerStoreItem> dealSellStock(int itemId, int unitPrice, int requestedCount, int enchant)
	{
		final List<FakePlayerStoreItem> stock = new ArrayList<>();
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		if ((item != null) && FakePlayerStoreEligibility.isAllowed(itemId))
		{
			final int fallbackCount = item.isStackable() ? bulkAmount(item.getReferencePrice()) : 1;
			final int count = normalizedDealCount(item, requestedCount, fallbackCount);
			final int ref = enchantedRef(item, enchant);
			final int price = unitPrice > 0 ? clampDealPrice(unitPrice, ref, true) : FakePlayerStorePricing.naturalizePrice(priced(ref, 1.0, 1.6));
			stock.add(line(item, usableEnchant(item, enchant), count, price));
		}
		return stock;
	}

	/** Effective reference price including the enchant multiplier (a no-op at +0 or with enchant pricing off). */
	private static int enchantedRef(ItemTemplate item, int enchant)
	{
		final int ref = effRef(item);
		if (!FakePlayersConfig.TRADE_AD_ENCHANT_PRICING || (enchant <= 0) || !item.isEnchantable())
		{
			return ref;
		}
		return (int) Math.min(Integer.MAX_VALUE, Math.round(ref * FakePlayerStorePricing.enchantMultiplier(item.getCrystalType().getLevel(), enchant)));
	}

	private static int usableEnchant(ItemTemplate item, int enchant)
	{
		return ((enchant > 0) && item.isEnchantable()) ? Math.min(enchant, 16) : 0;
	}

	/** {@link #dealPriceWithinBand(int, int, boolean)} for an enchanted piece. */
	public static boolean dealPriceWithinBand(int itemId, int unitPrice, boolean selling, int enchant)
	{
		if (unitPrice <= 0)
		{
			return false;
		}
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return (item == null) || (clampDealPrice(unitPrice, enchantedRef(item, enchant), selling) == unitPrice);
	}

	/** The lowest and highest unit price a deal for this item may settle at (for the "floor/ask" given to the brain). */
	public static int[] dealPriceBand(int itemId, boolean selling, int enchant)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		if (item == null)
		{
			return new int[] { 1, Integer.MAX_VALUE };
		}
		final int ref = enchantedRef(item, enchant);
		return new int[] { clampDealPrice(1, ref, selling), clampDealPrice(Integer.MAX_VALUE, ref, selling) };
	}

	/**
	 * Sell stock at an explicit agreed price per unit (from a whisper-negotiated deal).
	 * @param itemId the item to sell
	 * @param unitPrice the agreed adena per unit
	 * @return a one-entry sell stock
	 */
	public static List<FakePlayerStoreItem> dealSellStock(int itemId, int unitPrice)
	{
		return dealSellStock(itemId, unitPrice, 0);
	}

	/**
	 * One-line stock for a bot that is BUYING a specific item from the player (a WTS responder).
	 * @param itemId the item to buy
	 * @return a one-entry buy stock, or empty if the item is unknown
	 */
	public static List<FakePlayerStoreItem> dealBuyStock(int itemId)
	{
		return dealBuyStock(itemId, 0, 0);
	}

	/**
	 * Buy stock at an optional explicit agreed price per unit and optional requested quantity.
	 * @param itemId the item to buy
	 * @param unitPrice the agreed adena per unit, or 0 to auto-price
	 * @param requestedCount requested stack count, or 0 to auto-size
	 * @return a one-entry buy stock
	 */
	public static List<FakePlayerStoreItem> dealBuyStock(int itemId, int unitPrice, int requestedCount)
	{
		return dealBuyStock(itemId, unitPrice, requestedCount, 0);
	}

	/**
	 * Buy stock for an enchanted item the player is selling.
	 * @param enchant the enchant level the bot will look for (0 for none)
	 */
	public static List<FakePlayerStoreItem> dealBuyStock(int itemId, int unitPrice, int requestedCount, int enchant)
	{
		final List<FakePlayerStoreItem> stock = new ArrayList<>();
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		if ((item != null) && FakePlayerStoreEligibility.isAllowed(itemId))
		{
			final int fallbackCount = item.isStackable() ? bulkAmount(item.getReferencePrice()) : Rnd.get(1, 3);
			final int count = normalizedDealCount(item, requestedCount, fallbackCount);
			final int ref = enchantedRef(item, enchant);
			final double[] bid = item.isEquipable() ? gearBid() : new double[] { 0.5, 0.85 };
			final int price = unitPrice > 0 ? clampDealPrice(unitPrice, ref, false) : FakePlayerStorePricing.naturalizePrice(priced(ref, bid[0], bid[1]));
			stock.add(line(item, usableEnchant(item, enchant), count, price));
		}
		return stock;
	}

	/** @return the share of its store reference a bot bids for gear (FPC-398), always under the 1.0 a bot asks */
	private static double[] gearBid()
	{
		return FakePlayerStorePricing.gearBidRange(RatesConfig.FAKE_PLAYER_STORE_GEAR_BUY_MIN, RatesConfig.FAKE_PLAYER_STORE_GEAR_BUY_MAX);
	}

	/** A believable stack size for a stackable good, scaled inversely to its unit value. */
	private static int bulkAmount(int referencePrice)
	{
		final int[] range = FakePlayerStorePricing.bulkAmountRange(referencePrice);
		return Rnd.get(range[0], range[1]);
	}

	/**
	 * Clamp a whisper-negotiated unit price into a sane band around the item reference price. The agreed
	 * price is trust-based on the LLM, so without this a player (or a trade-chat prompt injection) could talk
	 * a bot into selling a rare item for 1 adena or buying junk for billions. Haggling still works within the
	 * band; only absurd values get pinned. When the bot is selling, the floor matters most (don't sell cheap);
	 * when buying, the ceiling matters most (don't overpay).
	 * @param unitPrice the agreed adena per unit (already {@code > 0})
	 * @param referencePrice the item reference price
	 * @param selling {@code true} if the bot sells to the player, {@code false} if it buys from the player
	 * @return the clamped unit price, at least 1
	 */
	private static int clampDealPrice(int unitPrice, int referencePrice, boolean selling)
	{
		return FakePlayerStorePricing.clampDealPrice(unitPrice, referencePrice, selling);
	}

	/**
	 * Whether a negotiated unit price already sits inside the deal clamp band for this item, i.e. the
	 * anti-injection clamp ({@link #clampDealPrice}) would leave it unchanged. This lets the chat manager
	 * reject an out-of-band counteroffer outright instead of classifying it as accepted and then silently
	 * storing a different, clamped price (FPC-041). An unknown item has no band, so its price
	 * is treated as in-band.
	 * @param itemId the deal item id
	 * @param unitPrice the proposed unit price; {@code <= 0} is never in band
	 * @param selling {@code true} if the bot sells to the player, {@code false} if it buys from the player
	 * @return {@code true} when the clamp would return exactly {@code unitPrice}
	 */
	public static boolean dealPriceWithinBand(int itemId, int unitPrice, boolean selling)
	{
		if (unitPrice <= 0)
		{
			return false;
		}
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		if (item == null)
		{
			return true; // unknown item - no reference band to enforce
		}
		return clampDealPrice(unitPrice, effRef(item), selling) == unitPrice;
	}

	/**
	 * The item reference price scaled by the live store-price multiplier ({@link RatesConfig#RATE_FAKE_PLAYER_STORE_PRICE}).
	 * All store pricing derives from this so generated stores, negotiated deals and the anti-injection clamp band scale
	 * together; stack sizes are unaffected (they use the raw reference). Read live so {@code //setrate storeprice} takes
	 * effect on the next generated/restocked store without a restart.
	 */
	private static int effRef(int referencePrice)
	{
		return FakePlayerStorePricing.effectiveReference(referencePrice, RatesConfig.RATE_FAKE_PLAYER_STORE_PRICE);
	}

	/**
	 * {@link #effRef(int)} for an item, with the extra multiplier of its kind (FPC-397): recipes, crafting materials and
	 * parts, and blessed enchant scrolls are priced above their reference, since the reference undervalues them. No NPC
	 * shop that stands in the world sells any of these, so a bot BUY store at this price never bids above a shop's ask.
	 * Items in {@code FakePlayerStoreCategoryPriceExcludedItems} (cheap to come by) keep the plain reference.
	 */
	private static int effRef(ItemTemplate item)
	{
		final boolean excluded = Arrays.binarySearch(RatesConfig.FAKE_PLAYER_STORE_CATEGORY_PRICE_EXCLUDED, item.getId()) >= 0;
		final String kind = (!excluded && (item.getItemType() instanceof EtcItemType type)) ? type.name() : null;
		final double extra = FakePlayerStorePricing.categoryMultiplier(kind, RatesConfig.RATE_FAKE_PLAYER_STORE_RECIPE_PRICE, RatesConfig.RATE_FAKE_PLAYER_STORE_MATERIAL_PRICE, RatesConfig.RATE_FAKE_PLAYER_STORE_BLESSED_SCROLL_PRICE);
		final double base = (RatesConfig.RATE_FAKE_PLAYER_STORE_PRICE > 0) ? RatesConfig.RATE_FAKE_PLAYER_STORE_PRICE : 1.0;
		return FakePlayerStorePricing.effectiveReference(item.getReferencePrice(), base * extra);
	}

	/** @return the unit price a supply offer asks for itself, never below its lowest price, clamped to a valid positive int */
	private static int supplyPrice(FakePlayerStoreSupply.Offer offer)
	{
		return (int) Math.max(1L, Math.min(Integer.MAX_VALUE, Math.max(offer.minPrice(), offer.price())));
	}

	/** @return the store's own price moved by the supply's market factor (Living Population market prices), clamped to a valid positive int */
	private static int marketPriced(FakePlayerStoreSupply.Offer offer, int price)
	{
		return (offer.factor() == 1.0) ? price : (int) Math.max(1L, Math.min(Integer.MAX_VALUE, Math.round(price * offer.factor())));
	}

	/** referencePrice * random factor in [lo, hi], clamped to a valid positive int. */
	private static int priced(int referencePrice, double lo, double hi)
	{
		final double factor = lo + (Rnd.nextDouble() * (hi - lo));
		final long value = Math.round(referencePrice * factor);
		return (int) Math.max(1L, Math.min(value, Integer.MAX_VALUE));
	}

	private static int normalizedDealCount(ItemTemplate item, int requestedCount, int fallbackCount)
	{
		return FakePlayerStorePricing.normalizedDealCount((item != null) && item.isStackable(), requestedCount, fallbackCount);
	}

	private static FakePlayerStoreItem line(ItemTemplate item, int enchant, int count, int price)
	{
		return new FakePlayerStoreItem(STORE_ITEM_OID.getAndIncrement(), item.getId(), enchant, count, price);
	}

	/**
	 * Sets where SELL stores get their goods from.
	 * @param supply the supply, or null for rolled SELL stores
	 */
	public static void setSupply(FakePlayerStoreSupply supply)
	{
		_supply = supply;
	}

	/** @return the supply set by {@link #setSupply}, or null */
	public static FakePlayerStoreSupply supply()
	{
		return _supply;
	}

	/**
	 * Builds a SELL store. With a supply set (the Living Population town stock), it holds only the supply's goods for
	 * the spot: a few of the items offered there, priced a little above reference, and no store when the supply offers
	 * too little. Without a supply, the store is rolled as before.
	 * @param where where the store stands
	 * @param level the vendor's level (gates equipment grade of a rolled store)
	 * @param fullStock whether the vendor stands in a market hub (rolled store only)
	 * @return the stock, empty when a supply has fewer than {@link #MIN_SUPPLY_LINES} items for the spot
	 */
	public static List<FakePlayerStoreItem> generateSell(Location where, int level, boolean fullStock)
	{
		return generateSell(where, level, fullStock, _shopkeeperItems);
	}

	private static volatile Set<Integer> _shopkeeperItems = Set.of(); // items only a named shopkeeper sells

	/** @param items item ids that crowd vendors do not sell with the supply's goods (a named shopkeeper sells them) */
	public static void setShopkeeperItems(Set<Integer> items)
	{
		_shopkeeperItems = (items == null) ? Set.of() : Set.copyOf(items);
	}

	/**
	 * The lines a named shopkeeper sells: the supply's goods at a spot, limited to some items.
	 * @param where where the shop stands
	 * @param items the item ids it sells
	 * @return its lines, empty when the supply holds none of them
	 */
	public static List<FakePlayerStoreItem> generateShopkeeper(Location where, Set<Integer> items)
	{
		final FakePlayerStoreSupply supply = _supply;
		final List<FakePlayerStoreItem> stock = new ArrayList<>();
		if (supply == null)
		{
			return stock;
		}
		for (FakePlayerStoreSupply.Offer offer : supply.offers(where))
		{
			final ItemTemplate item = items.contains(offer.itemId()) ? ItemData.getInstance().getTemplate(offer.itemId()) : null;
			if ((item != null) && (offer.count() > 0))
			{
				stock.add(new FakePlayerStoreItem(STORE_ITEM_OID.getAndIncrement(), item.getId(), 0, offer.count(), (offer.price() > 0) ? supplyPrice(offer) : (int) Math.min(Integer.MAX_VALUE, (offer.minPrice() > 0) ? offer.minPrice() : marketPriced(offer, priced(effRef(item), 1.0, 1.4))), offer.source()));
			}
		}
		return stock;
	}

	/**
	 * A bot stall's SELL lines (FPC-593): the supply's offers for one stall, priced as the vendors price the town's goods.
	 * @param offers the stall's offers, the ones to show first first
	 * @param maxLines the most lines it shows
	 * @return its lines
	 */
	public static List<FakePlayerStoreItem> stallStock(List<FakePlayerStoreSupply.Offer> offers, int maxLines)
	{
		final List<FakePlayerStoreItem> stock = new ArrayList<>();
		for (FakePlayerStoreSupply.Offer offer : offers)
		{
			if (stock.size() >= maxLines)
			{
				break;
			}
			final ItemTemplate item = ItemData.getInstance().getTemplate(offer.itemId());
			if ((item != null) && (offer.count() > 0))
			{
				// Its own pricing is fixed per stall and item (1.0 to 1.4 of reference), so a restock keeps the line and its price.
				final double markup = 1.0 + (0.4 * (Math.floorMod(java.util.Objects.hash(offer.source(), item.getId()), 1000) / 1000.0));
				final int own = (int) Math.max(1L, Math.min(Integer.MAX_VALUE, Math.round(effRef(item) * markup)));
				stock.add(new FakePlayerStoreItem(STORE_ITEM_OID.getAndIncrement(), item.getId(), 0, offer.count(), (offer.price() > 0) ? supplyPrice(offer) : (int) Math.min(Integer.MAX_VALUE, Math.max(offer.minPrice(), marketPriced(offer, own))), offer.source()));
			}
		}
		return stock;
	}

	/**
	 * A bot stall's BUY line (FPC-593).
	 * @param itemId the item
	 * @param count how many it wants
	 * @param price what it pays for one
	 * @param source the demand behind it (a buy order)
	 * @return the line
	 */
	public static FakePlayerStoreItem demandLine(int itemId, int count, int price, Object source)
	{
		return new FakePlayerStoreItem(STORE_ITEM_OID.getAndIncrement(), itemId, 0, count, Math.max(1, price), source);
	}

	/**
	 * Carries a store's open lines over into its new stock: a new line for the same item, enchant, price and source takes
	 * the open line's place with the new count, so it keeps its object id and a buyer who has the store window open can
	 * still buy it (FPC-344). Other new lines are used as they are, and open lines no longer sold are dropped.
	 * @param open the store's lines now
	 * @param fresh the new stock
	 * @return the store's new lines, in the order of the new stock
	 */
	public static List<FakePlayerStoreItem> carryOver(List<FakePlayerStoreItem> open, List<FakePlayerStoreItem> fresh)
	{
		final List<FakePlayerStoreItem> lines = new ArrayList<>(fresh.size());
		for (FakePlayerStoreItem line : fresh)
		{
			FakePlayerStoreItem kept = null;
			for (FakePlayerStoreItem old : open)
			{
				if ((old.getItemId() == line.getItemId()) && (old.getEnchant() == line.getEnchant()) && (old.getPrice() == line.getPrice()) && Objects.equals(old.getSource(), line.getSource()) && !lines.contains(old))
				{
					kept = old;
					break;
				}
			}
			if (kept != null)
			{
				kept.restock(line.getCount());
				lines.add(kept);
			}
			else
			{
				lines.add(line);
			}
		}
		return lines;
	}

	/** The stocks of the vendors that sell the supply's goods; weak, so a vendor that goes takes its claim with it. */
	private static final ConcurrentLinkedQueue<WeakReference<List<FakePlayerStoreItem>>> SUPPLIED_STOCKS = new ConcurrentLinkedQueue<>();

	/** @param stock a store's lines, now replaced by a new list (a vendor's sold-out lines dropped): keeps its goods claimed */
	public static void track(List<FakePlayerStoreItem> stock)
	{
		SUPPLIED_STOCKS.add(new WeakReference<>(stock));
	}

	/**
	 * Adds one line to a supplied store that has room, from goods the supply holds that no other vendor sells.
	 * @param where where the store stands
	 * @param stock the store's lines (changed in place)
	 * @return {@code true} if a line was added
	 */
	public static boolean topUp(Location where, List<FakePlayerStoreItem> stock)
	{
		final FakePlayerStoreSupply supply = _supply;
		if ((supply == null) || (stock.size() >= SUPPLIED_MAX_LINES))
		{
			return false;
		}
		final Set<List<Object>> claimed = claimedGoods();
		final List<FakePlayerStoreSupply.Offer> offers = new ArrayList<>(supply.offers(where));
		offers.removeIf(offer -> _shopkeeperItems.contains(offer.itemId()) || (offer.count() <= 0) || ((offer.source() != null) && claimed.contains(List.of(offer.source(), offer.itemId()))));
		while (!offers.isEmpty())
		{
			final FakePlayerStoreSupply.Offer offer = offers.remove(Rnd.get(offers.size()));
			final ItemTemplate item = ItemData.getInstance().getTemplate(offer.itemId());
			if (item != null)
			{
				stock.add(new FakePlayerStoreItem(STORE_ITEM_OID.getAndIncrement(), item.getId(), 0, offer.count(), (offer.price() > 0) ? supplyPrice(offer) : (int) Math.min(Integer.MAX_VALUE, Math.max(offer.minPrice(), marketPriced(offer, priced(effRef(item), 1.0, 1.4)))), offer.source()));
				return true;
			}
		}
		return false;
	}

	/** @return the (source, item) pairs another vendor already has on sale, so two shops never show the same goods */
	private static Set<List<Object>> claimedGoods()
	{
		final Set<List<Object>> claimed = new HashSet<>();
		SUPPLIED_STOCKS.removeIf(ref -> ref.get() == null);
		for (WeakReference<List<FakePlayerStoreItem>> ref : SUPPLIED_STOCKS)
		{
			final List<FakePlayerStoreItem> stock = ref.get();
			if (stock == null)
			{
				continue;
			}
			for (FakePlayerStoreItem line : new ArrayList<>(stock))
			{
				if ((line.getSource() != null) && (line.getCount() > 0))
				{
					claimed.add(List.of(line.getSource(), line.getItemId()));
				}
			}
		}
		return claimed;
	}

	private static List<FakePlayerStoreItem> generateSell(Location where, int level, boolean fullStock, Set<Integer> excluded)
	{
		final FakePlayerStoreSupply supply = _supply;
		if (supply == null)
		{
			return generateRolledSell(level, fullStock);
		}
		final List<FakePlayerStoreSupply.Offer> offers = new ArrayList<>(supply.offers(where));
		offers.removeIf(offer -> excluded.contains(offer.itemId()));
		final Set<List<Object>> claimed = claimedGoods();
		offers.removeIf(offer -> (offer.source() != null) && claimed.contains(List.of(offer.source(), offer.itemId()))); // another vendor already sells it
		final List<FakePlayerStoreItem> stock = new ArrayList<>();
		if (offers.size() < MIN_SUPPLY_LINES)
		{
			return stock;
		}
		final int lines = Rnd.get(MIN_SUPPLY_LINES, SUPPLIED_MAX_LINES);
		while (!offers.isEmpty() && (stock.size() < lines))
		{
			final FakePlayerStoreSupply.Offer offer = offers.remove(Rnd.get(offers.size()));
			final ItemTemplate item = ItemData.getInstance().getTemplate(offer.itemId());
			if ((item != null) && (offer.count() > 0))
			{
				stock.add(new FakePlayerStoreItem(STORE_ITEM_OID.getAndIncrement(), item.getId(), 0, offer.count(), (offer.price() > 0) ? supplyPrice(offer) : (int) Math.min(Integer.MAX_VALUE, Math.max(offer.minPrice(), marketPriced(offer, priced(effRef(item), 1.0, 1.4)))), offer.source()));
			}
		}
		if (stock.size() < MIN_SUPPLY_LINES)
		{
			return new ArrayList<>();
		}
		SUPPLIED_STOCKS.add(new WeakReference<>(stock));
		return stock;
	}

	/**
	 * Builds a rolled SELL store, used when no supply is set (the Living Population module is off): a few distinct
	 * lines, mostly bulk consumables with some equipment, priced a little above reference.
	 * @param level the vendor's level (gates equipment grade)
	 * @param fullStock whether the vendor stands in a market hub
	 * @return the generated stock (may be empty if the catalog is unavailable)
	 */
	private static List<FakePlayerStoreItem> generateRolledSell(int level, boolean fullStock)
	{
		build();
		final int cap = gradeCap(level, fullStock);
		final List<FakePlayerStoreItem> stock = new ArrayList<>();
		final Set<Integer> seen = new HashSet<>();

		// Full-stock hubs use recognizable stall archetypes. Shot stalls are deliberately scarce; material
		// stalls carry several distinct crafting supplies and advertise them naturally because they contain no
		// unrelated equipment. Smaller towns retain the higher shot chance that keeps leveling supplies handy.
		final int sellerRoll = Rnd.get(100);
		final boolean shotSeller = sellerRoll < (fullStock ? HUB_SHOT_SELLER_CHANCE : SHOT_SELLER_CHANCE);
		final boolean materialSeller = fullStock && !shotSeller && (sellerRoll < (HUB_SHOT_SELLER_CHANCE + HUB_MATERIAL_SELLER_CHANCE));
		if (shotSeller)
		{
			addShotStock(stock, seen, cap, fullStock);
		}

		final int lines = Rnd.get(2, 5);
		for (int i = 0; i < lines; i++)
		{
			final boolean bulk = materialSeller || (Rnd.get(100) < 55);
			final ItemTemplate item = materialSeller ? pickMaterial(cap) : (bulk ? pickBulk(cap) : pickEquip(cap));
			if ((item == null) || !seen.add(item.getId()))
			{
				continue;
			}
			final int count = bulk ? bulkAmount(item.getReferencePrice()) : 1;
			final int enchant = (!bulk && (item.getCrystalType().ordinal() >= 1) && (Rnd.get(100) < 15)) ? Rnd.get(1, 4) : 0;
			final int price = priced(effRef(item), bulk ? 1.0 : 1.0, bulk ? 1.4 : 1.7);
			stock.add(line(item, enchant, count, price));
		}
		return stock;
	}

	/**
	 * Builds a BUY store: a few wanted items the bot will pay below reference for.
	 * @param level the vendor's level (gates equipment grade)
	 * @return the generated demand list
	 */
	public static List<FakePlayerStoreItem> generateBuy(int level, boolean fullStock)
	{
		build();
		final int cap = gradeCap(level, fullStock);
		final List<FakePlayerStoreItem> stock = new ArrayList<>();
		final Set<Integer> seen = new HashSet<>();
		final int lines = Rnd.get(1, 3);
		for (int i = 0; i < lines; i++)
		{
			// Buy stores lean toward bulk goods (mats/shots) with a minority wanting a piece of gear.
			final boolean bulk = Rnd.get(100) < 70;
			final ItemTemplate item = bulk ? pickBulk(cap) : pickEquip(cap);
			if ((item == null) || !seen.add(item.getId()))
			{
				continue;
			}
			final int count = bulk ? bulkAmount(item.getReferencePrice()) : Rnd.get(1, 3);
			final double[] bid = bulk ? null : gearBid();
			final int price = bulk ? priced(effRef(item), 0.45, 0.8) : priced(effRef(item), bid[0], bid[1]);
			stock.add(line(item, 0, count, price));
		}
		return stock;
	}

	/**
	 * Builds a dedicated Ancient Adena SELL store: a single line offering Ancient Adena for regular adena, so
	 * a player can buy some to spend at the Mammon merchants. Priced by the flat {@link #ANCIENT_ADENA_SELL_UNIT}
	 * (kept flat on purpose, apart from the {@code AncientAdenaPrice} reference price), not the level-gated grade roll.
	 * @return a one-entry sell stock, or empty if the Ancient Adena template is unavailable
	 */
	public static List<FakePlayerStoreItem> generateAncientAdenaSell()
	{
		final List<FakePlayerStoreItem> stock = new ArrayList<>();
		final ItemTemplate item = ItemData.getInstance().getTemplate(ANCIENT_ADENA_ID);
		if (item != null)
		{
			final int count = Rnd.get(ANCIENT_ADENA_SELL_STOCK_MIN, ANCIENT_ADENA_SELL_STOCK_MAX);
			stock.add(line(item, 0, count, effRef(ANCIENT_ADENA_SELL_UNIT)));
		}
		return stock;
	}

	/**
	 * Builds a dedicated Ancient Adena BUY store: a single line wanting Ancient Adena for regular adena, so a
	 * player can turn seal-stone winnings into money. Priced by the flat {@link #ANCIENT_ADENA_BUY_UNIT}.
	 * @return a one-entry buy stock, or empty if the Ancient Adena template is unavailable
	 */
	public static List<FakePlayerStoreItem> generateAncientAdenaBuy()
	{
		final List<FakePlayerStoreItem> stock = new ArrayList<>();
		final ItemTemplate item = ItemData.getInstance().getTemplate(ANCIENT_ADENA_ID);
		if (item != null)
		{
			final int count = Rnd.get(ANCIENT_ADENA_BUY_STOCK_MIN, ANCIENT_ADENA_BUY_STOCK_MAX);
			stock.add(line(item, 0, count, effRef(ANCIENT_ADENA_BUY_UNIT)));
		}
		return stock;
	}

	/**
	 * @param buying an AA buy vendor (AABUY) rather than a seller (AASELL)
	 * @return how low its Ancient Adena line may fall before the vendor is filled again
	 */
	public static long ancientAdenaRefillBelow(boolean buying)
	{
		return (long) ((buying ? ANCIENT_ADENA_BUY_STOCK_MIN : ANCIENT_ADENA_SELL_STOCK_MIN) * ANCIENT_ADENA_REFILL_SHARE);
	}

	/** Picks one recipe by the same weighted grade roll (capped at {@code maxOrdinal}) used for equipment. */
	private static RecipeList pickRecipe(int maxOrdinal)
	{
		int total = 0;
		for (int i = 0; i <= maxOrdinal; i++)
		{
			total += GRADE_WEIGHT[i];
		}
		if (total <= 0)
		{
			return null;
		}
		for (int attempt = 0; attempt < 6; attempt++)
		{
			int roll = Rnd.get(total);
			int chosen = 0;
			for (int i = 0; i <= maxOrdinal; i++)
			{
				roll -= GRADE_WEIGHT[i];
				if (roll < 0)
				{
					chosen = i;
					break;
				}
			}
			for (int i = chosen; i >= 0; i--)
			{
				final List<RecipeList> bucket = recipes().get(CrystalType.values()[i]);
				if (!bucket.isEmpty())
				{
					return bucket.get(Rnd.get(bucket.size()));
				}
			}
		}
		return null;
	}

	/**
	 * Builds a crafter's recipe board: a few recipes the bot will make, each with an adena fee. The
	 * customer supplies the materials.
	 * @param level the crafter's level (gates the grade of what it can make)
	 * @return the offered recipes (may be empty if no recipe data is available)
	 */
	public static List<FakePlayerCraftItem> generateCraftRecipes(int level, boolean fullStock)
	{
		build();
		final int cap = gradeCap(level, fullStock);
		final List<FakePlayerCraftItem> recipes = new ArrayList<>();
		final Set<Integer> seen = new HashSet<>();
		final int lines = Rnd.get(2, 5);
		for (int i = 0; i < lines; i++)
		{
			final RecipeList recipe = pickRecipe(cap);
			if ((recipe == null) || !seen.add(recipe.getId()))
			{
				continue;
			}
			final ItemTemplate product = ItemData.getInstance().getTemplate(recipe.getItemId());
			final int productValue = effRef(product == null ? 1000 : product.getReferencePrice());
			final int fee = (int) Math.max(100L, Math.min((long) (productValue * (0.08 + (Rnd.nextDouble() * 0.17))), Integer.MAX_VALUE));
			recipes.add(new FakePlayerCraftItem(recipe.getId(), fee));
		}
		return recipes;
	}

	/**
	 * @param recipes a crafter's offered recipes
	 * @return a sign such as "crafting Mithril Gaiters"
	 */
	public static String craftTitle(List<FakePlayerCraftItem> recipes)
	{
		if ((recipes == null) || recipes.isEmpty())
		{
			return FakePlayerAppearanceFactory.storeTitle("CRAFT");
		}
		ItemTemplate head = null;
		for (FakePlayerCraftItem entry : recipes)
		{
			final RecipeList recipe = RecipeData.getInstance().getRecipeList(entry.getRecipeListId());
			final ItemTemplate product = recipe == null ? null : ItemData.getInstance().getTemplate(recipe.getItemId());
			if ((product != null) && ((head == null) || (product.getReferencePrice() > head.getReferencePrice())))
			{
				head = product;
			}
		}
		String name = head == null ? "items" : head.getName();
		if (name.length() > 18)
		{
			name = name.substring(0, 18);
		}
		String result = "crafting " + name;
		if (result.length() > 28)
		{
			result = result.substring(0, 28);
		}
		return result;
	}

	// L2 caps a private-store custom message at a short length; keep signs comfortably within it.
	private static final int TITLE_MAX = 28;

	/**
	 * Derives the store sign from the actual stock so the advertised headline matches the contents.
	 * <p>
	 * The private-store type icon already tells players whether the vendor is buying or selling, so the sign
	 * carries no "WTS"/"WTB" noise - just the goods. Shots are the recognizable draw, so a shop that stocks them
	 * leads with its shots in the classic "SSD 100a" (abbreviation + grade + per-unit adena) form; everything
	 * else leads with its most valuable line. Up to two lines are shown, comma-separated, within the sign's
	 * length budget.
	 * @param kind SELL / BUY / PACKAGE
	 * @param stock the generated lines
	 * @return a short title such as "SSD 100a, BSpSD 250a" or "Iron Ore 5k, Cord"
	 */
	public static String title(String kind, List<FakePlayerStoreItem> stock)
	{
		if ((stock == null) || stock.isEmpty())
		{
			return FakePlayerAppearanceFactory.storeTitle(kind);
		}
		final boolean sell = !"BUY".equalsIgnoreCase(kind);
		final StringBuilder sb = new StringBuilder();
		int shown = 0;
		for (FakePlayerStoreItem entry : orderedForSign(stock))
		{
			final String desc = describe(entry, sell);
			if (desc.isEmpty())
			{
				continue;
			}
			// A second line only earns its place if it still fits the sign's budget.
			if ((sb.length() > 0) && ((sb.length() + 2 + desc.length()) > TITLE_MAX))
			{
				break;
			}
			if (sb.length() > 0)
			{
				sb.append(", ");
			}
			sb.append(desc);
			if (++shown >= 2)
			{
				break;
			}
		}
		if (sb.length() == 0)
		{
			return FakePlayerAppearanceFactory.storeTitle(kind);
		}
		return sb.length() > TITLE_MAX ? sb.substring(0, TITLE_MAX) : sb.toString();
	}

	/** Orders lines for the sign: shots first (the recognizable draw), then the most valuable remaining lines. */
	private static List<FakePlayerStoreItem> orderedForSign(List<FakePlayerStoreItem> stock)
	{
		final List<FakePlayerStoreItem> shots = new ArrayList<>();
		final List<FakePlayerStoreItem> rest = new ArrayList<>();
		for (FakePlayerStoreItem entry : stock)
		{
			(isShot(entry) ? shots : rest).add(entry);
		}
		rest.sort((a, b) -> Integer.compare(b.getPrice(), a.getPrice()));
		final List<FakePlayerStoreItem> ordered = new ArrayList<>(shots);
		ordered.addAll(rest);
		return ordered;
	}

	private static boolean isShot(FakePlayerStoreItem entry)
	{
		final ItemTemplate item = entry.getItem();
		return (item != null) && (FakePlayerStorePricing.shotAbbrev(item.getName()) != null);
	}

	/**
	 * One line's text for the sign. Shots use the compact "SSD 100a" form (the per-unit price is shown only when
	 * the bot is selling); everything else shows the item name with any enchant and, for stacks, the amount.
	 */
	private static String describe(FakePlayerStoreItem entry, boolean sell)
	{
		final ItemTemplate item = entry.getItem();
		if (item == null)
		{
			return "";
		}
		final String shot = FakePlayerStorePricing.shotSign(item.getName(), entry.getPrice(), sell);
		if (shot != null)
		{
			return shot;
		}
		String name = item.getName();
		if (name.length() > 16)
		{
			name = name.substring(0, 16).trim();
		}
		final StringBuilder sb = new StringBuilder(name);
		if (entry.getEnchant() > 0)
		{
			sb.append(" +").append(entry.getEnchant());
		}
		if (entry.getCount() > 1)
		{
			sb.append(' ').append(amount(entry.getCount()));
		}
		return sb.toString();
	}

	/** 15000 -> "15k", 1500 -> "1.5k", 800 -> "800". */
	private static String amount(int count)
	{
		return FakePlayerStorePricing.amount(count);
	}
}
