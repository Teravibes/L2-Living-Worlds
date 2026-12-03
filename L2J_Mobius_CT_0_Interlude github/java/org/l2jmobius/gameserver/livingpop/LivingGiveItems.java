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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.xml.EnchantItemData;
import org.l2jmobius.gameserver.data.xml.EnchantItemGroupsData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.RecipeData;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.managers.CursedWeaponsManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.Armor;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.enchant.EnchantItemGroup;
import org.l2jmobius.gameserver.model.item.enchant.EnchantScroll;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.recipe.RecipeList;

/**
 * The server half of the l2admin "Give item" action. The monitor adds a "give" list to {@code LivingPopulation-requests.json}
 * (read by the resolver tick like the remove requests); each entry is applied here, cold bots on the resolver thread through
 * the model's own setters, live bots on the handoff's game-thread executor (where the bot's own gear changes run, counted so a
 * shutdown waits for them) through the character's real inventory and recipe book, and the answer goes to
 * {@code LivingPopulation-give-results.json} next to the snapshot. The snapshot carries what the picker needs (a "give" object
 * with the server's own legal lists) only for the bots the monitor asked about (its "describe" list) or gave something; the item
 * catalog is written once at start. Every gift is booked in the EconomyLedger (ADMIN_GRANTS, ADMIN_ITEMS). Behind the module's
 * {@code GiveItems} setting.
 */
final class LivingGiveItems
{
	interface Host
	{
		List<ColdBot> bots();
		GearCatalog gear();
		ColdBotDao dao();
		HotColdHandoff handoff();
		ScheduledExecutorService executor();
		Crafters.Trade tradeOf(ColdBot bot);
		List<GearCrafting.Recipe> gearRecipeList();
		LivingPopulationConfig config();

		/** @return the simulated bots' item storage (BotItems), or null when they keep no items */
		ColdLife.Storage storage();
	}

	private static final Logger LOGGER = Logger.getLogger(LivingGiveItems.class.getName());
	private static final int ADENA_ITEM = 57;
	/** How many seconds a gift waits for a bot switching between live and simulated before it is refused. */
	private static final int SETTLE_TRIES = 30;

	private final Host _host;
	private volatile boolean _enabled = true;
	private volatile GearCatalog _kit; // item data only, when bots keep no gear per slot
	private volatile List<LivingGear.Piece> _pieces; // every gear piece of the item data, for the legal lists; built once
	private final GiveItems.Described _described = new GiveItems.Described();
	// The answers, oldest first (id, result json), and the request ids of this run: answered, or still open on a game thread. All under _results.
	private final ArrayDeque<String[]> _results = new ArrayDeque<>();
	private final Set<String> _seen = new HashSet<>();
	private final Set<String> _open = new HashSet<>();
	private int _holdWrites; // > 0 while a request file is read: its answers are written once at the end
	private boolean _unwritten;

	LivingGiveItems(Host host)
	{
		_host = host;
	}

	void setEnabled(boolean enabled)
	{
		_enabled = enabled;
	}

	boolean enabled()
	{
		return _enabled;
	}

	/**
	 * @param bot a bot
	 * @return whether the snapshot carries its "give" object now (the monitor asked about it, or gave it something, lately)
	 */
	boolean described(ColdBot bot)
	{
		return _enabled && _described.wanted(bot.getId(), System.currentTimeMillis());
	}

	private Path sibling(String name)
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling(name);
	}

	private GearCatalog shop()
	{
		final GearCatalog gear = _host.gear();
		if (gear != null)
		{
			return gear;
		}
		GearCatalog kit = _kit;
		if (kit == null)
		{
			kit = new GearCatalog(false, 0);
			_kit = kit;
		}
		return kit;
	}

	// ----- requests -----

	/**
	 * Reads the monitor's part of a request file: "describe" (the bots it wants give data for) and "give" (the gifts). Resolver thread.
	 * @param root the request file as the JSON parser gave it
	 */
	void accept(Map<?, ?> root)
	{
		if (root.get("describe") instanceof List<?> asked)
		{
			for (Object entry : asked)
			{
				if ((entry instanceof Map<?, ?> map) && (map.get("id") instanceof Long id) && (map.get("name") instanceof String name))
				{
					final ColdBot bot = botById(id);
					if ((bot != null) && bot.getName().equals(name))
					{
						_described.ask(id, System.currentTimeMillis());
					}
				}
			}
		}
		if (!(root.get("give") instanceof List<?> entries))
		{
			return;
		}
		synchronized (_results)
		{
			_holdWrites++;
		}
		try
		{
			give(entries);
		}
		finally
		{
			synchronized (_results)
			{
				if ((--_holdWrites == 0) && _unwritten)
				{
					writeResults();
				}
			}
		}
	}

	private void give(List<?> entries)
	{
		if (!_enabled)
		{
			for (Object entry : entries)
			{
				final GiveItems.Parsed parsed = GiveItems.parse(entry);
				if (parsed.id() != null)
				{
					answer(parsed.id(), GiveItems.Verdict.no("giving items is switched off (GiveItems in the module settings)"));
				}
			}
			return;
		}
		int count = 0;
		for (Object entry : entries)
		{
			final GiveItems.Parsed parsed = GiveItems.parse(entry);
			if (count++ >= GiveItems.MAX_PER_FILE)
			{
				if (parsed.id() != null)
				{
					answer(parsed.id(), GiveItems.Verdict.no("too many requests in one file"));
				}
				continue;
			}
			if (parsed.request() == null)
			{
				LOGGER.warning("LivingPopulation: ignored a malformed give request: " + parsed.error());
				if (parsed.id() != null)
				{
					answer(parsed.id(), GiveItems.Verdict.no("malformed request: " + parsed.error()));
				}
				continue;
			}
			if (!firstTime(parsed.id()))
			{
				continue; // read before (the request file was written back with it): applied once, answered again by firstTime
			}
			_described.ask(parsed.request().botId(), System.currentTimeMillis()); // its picker shows what the gift changed
			try
			{
				dispatch(parsed.request(), 0);
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: giving an item failed: " + e.getMessage(), e);
				answer(parsed.id(), GiveItems.Verdict.no("failed on the server: " + e));
			}
		}
	}

	/**
	 * Notes a request id. A duplicate is never applied again, but it is answered: with its first answer while that is kept, nothing while
	 * that answer is still to come (a gift on a game thread), else a plain note.
	 * @return true the first time this run sees the id
	 */
	private boolean firstTime(String id)
	{
		synchronized (_results)
		{
			if (_seen.size() > 10_000)
			{
				_seen.retainAll(_open); // the oldest answers are long read; requests still being applied stay known
			}
			if (_seen.add(id))
			{
				_open.add(id);
				return true;
			}
			if (_open.contains(id))
			{
				return false;
			}
			for (Iterator<String[]> it = _results.iterator(); it.hasNext();)
			{
				final String[] kept = it.next();
				if (kept[0].equals(id))
				{
					it.remove();
					_results.addLast(kept); // answered again: newest, so it is not the next to go
					results();
					return false;
				}
			}
		}
		answer(id, GiveItems.Verdict.no("already handled earlier in this run (it came twice; its first answer is no longer kept); check the bot before giving again"));
		return false;
	}

	private ColdBot botById(long id)
	{
		for (ColdBot candidate : _host.bots())
		{
			if (candidate.getId() == id)
			{
				return candidate;
			}
		}
		return null;
	}

	/**
	 * Applies a gift where the bot's truth is: the row of a simulated bot (resolver thread), the character of a live one (a game thread). A bot
	 * switching between the two (hot-locked but not yet, or no longer, tracked as a live character) gets the gift once it has settled: the
	 * row is written over by the character while it is live, and the character is gone once it has cooled, so neither may take it meanwhile.
	 * @param request the gift
	 * @param waited how many times it has waited for the bot to settle
	 */
	private void dispatch(GiveItems.Request request, int waited)
	{
		final ColdBot bot = botById(request.botId());
		if ((bot == null) || !bot.getName().equals(request.botName()))
		{
			answer(request.id(), GiveItems.Verdict.no("no bot " + request.botName() + " with that id (removed, or the list is out of date)"));
			return;
		}
		final Player player = livePlayer(bot);
		if (player == null)
		{
			synchronized (bot)
			{
				if (!bot.isHotLock())
				{
					answer(request.id(), applyCold(bot, request));
					return;
				}
			}
			later(bot, request, waited); // going live, or cooling: its character is not the one to give to
			return;
		}
		// The live character's inventory changes on the handoff's game-thread executor, where the bot's own gear changes run under the same
		// lock (refreshHotRows), and counted in its in-flight work, so a shutdown waits for the gift before its last capture.
		_host.handoff().dispatch(() ->
		{
			try
			{
				synchronized (bot)
				{
					if (bot.isHotLock() && _host.handoff().tracks(bot.getId(), player) && (World.getInstance().getPlayer(player.getObjectId()) == player))
					{
						answer(request.id(), applyHot(bot, player, request)); // a cool that starts now captures it: its capture waits for this lock
						return;
					}
				}
				later(bot, request, waited); // it began to cool meanwhile
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: giving an item to " + bot.getName() + " failed: " + e.getMessage(), e);
				answer(request.id(), GiveItems.Verdict.no("failed on the server: " + e));
			}
		});
	}

	/** Tries a gift again a second later on the resolver thread, while the bot switches between live and simulated (at most {@link #SETTLE_TRIES} times). */
	private void later(ColdBot bot, GiveItems.Request request, int waited)
	{
		final ScheduledExecutorService executor = _host.executor();
		if ((waited >= SETTLE_TRIES) || (executor == null) || executor.isShutdown())
		{
			answer(request.id(), GiveItems.Verdict.no(bot.getName() + " is still switching between live and simulated; give again in a moment"));
			return;
		}
		try
		{
			executor.schedule(() ->
			{
				try
				{
					dispatch(request, waited + 1);
				}
				catch (RuntimeException e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: giving an item to " + bot.getName() + " failed: " + e.getMessage(), e);
					answer(request.id(), GiveItems.Verdict.no("failed on the server: " + e));
				}
			}, 1L, TimeUnit.SECONDS);
		}
		catch (RejectedExecutionException e)
		{
			answer(request.id(), GiveItems.Verdict.no(bot.getName() + " is switching between live and simulated and the server is stopping; give again after the start"));
		}
	}

	private Player livePlayer(ColdBot bot)
	{
		if (!bot.isHotLock() || !_host.handoff().isHot(bot.getId()))
		{
			return null;
		}
		return World.getInstance().getPlayer((int) bot.getCharId());
	}

	private static String itemName(int itemId)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return (item == null) ? ("item " + itemId) : item.getName();
	}

	/** @return the Market view's value of one (half the reference price, what an NPC vendor pays: LivingPopulationStateFiles' market render) */
	private static long valueOf(int itemId)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return (item == null) ? 0L : Math.max(0L, item.getReferencePrice() / 2L);
	}

	/** Books given items in the Market view (EconomyLedger ADMIN_ITEMS), at their value; an enchanted gift at half the cheaper of its two worths (EnchantValue). */
	private static void bookItems(ColdBot bot, int itemId, long count, int enchant)
	{
		final Worth worth = worthOf(itemId, enchant);
		EconomyLedger.get().move(EconomyLedger.Move.ADMIN_ITEMS, bot.getTown(), itemId, count, (worth == null) ? (valueOf(itemId) * count) : (worth.book() * count));
	}

	/**
	 * @param book what the ledger books for one (half the cheaper worth, the half rule the gifts use)
	 * @param text the answer's words: "worth about 15.8M with normal scrolls, 9.1M with blessed from +4"
	 */
	private record Worth(long book, String text)
	{
	}

	/**
	 * What an enchanted gift is worth: its reference price plus the expected cost to enchant it from +0, by normal and by blessed scrolls, from the
	 * server's own data (EnchantItemData scrolls and their prices, EnchantItemGroups chances, the crystals a failure gives back: RequestEnchantItem).
	 * @return null for +0 (or no item), else the worth; an enchant that cannot be priced is worth its base value, and the text says so
	 */
	private static Worth worthOf(int itemId, int enchant)
	{
		final ItemTemplate template = ItemData.getInstance().getTemplate(itemId);
		if ((enchant <= 0) || (template == null))
		{
			return null;
		}
		final double base = template.getReferencePrice();
		final boolean weapon = template instanceof Weapon;
		EnchantScroll normal = null;
		EnchantScroll blessed = null;
		for (EnchantScroll scroll : EnchantItemData.getInstance().getScrolls()) // one that names this item beats a general one
		{
			if (scroll.isSafe() || (scroll.isWeapon() != weapon) || (scroll.getGrade() != template.getCrystalTypePlus()) || (!scroll.getItems().isEmpty() && !scroll.getItems().contains(itemId)))
			{
				continue;
			}
			if (scroll.isBlessed())
			{
				blessed = ((blessed == null) || (!scroll.getItems().isEmpty() && blessed.getItems().isEmpty())) ? scroll : blessed;
			}
			else
			{
				normal = ((normal == null) || (!scroll.getItems().isEmpty() && normal.getItems().isEmpty())) ? scroll : normal;
			}
		}
		final double[] refund = new double[enchant];
		final ItemTemplate crystal = (template.isCrystallizable() && (template.getCrystalItemId() != 0)) ? ItemData.getInstance().getTemplate(template.getCrystalItemId()) : null;
		for (int k = 0; (k < enchant) && (crystal != null); k++)
		{
			refund[k] = Math.max(0, template.getCrystalCount(k) - ((template.getCrystalCount() + 1) / 2)) * (double) crystal.getReferencePrice();
		}
		final double normalValue = (normal == null) ? Double.NaN : EnchantValue.normal(base, normal.getItem().getReferencePrice(), chances(normal, template, itemId, enchant), refund);
		final double blessedValue = ((normal == null) || (blessed == null)) ? Double.NaN : EnchantValue.blessed(base, normal.getItem().getReferencePrice(), blessed.getItem().getReferencePrice(), chances(blessed, template, itemId, enchant));
		return new Worth((long) Math.max(0L, EnchantValue.cheaper(base, normalValue, blessedValue) / 2.0), EnchantValue.describe(base, normalValue, blessedValue));
	}

	/** @return the chance (0 to 1) of each step from +0 to +N with that scroll, 0 where the data has none */
	private static double[] chances(EnchantScroll scroll, ItemTemplate template, int itemId, int enchant)
	{
		final double[] p = new double[enchant];
		final int groupId = scroll.getScrollGroupId(itemId);
		final EnchantItemGroup group = (EnchantItemGroupsData.getInstance().getScrollGroup(groupId) == null) ? null : EnchantItemGroupsData.getInstance().getItemGroup(template, groupId);
		for (int k = 0; (k < enchant) && (group != null); k++)
		{
			p[k] = Math.max(0.0, Math.min(100.0, group.getChance(k))) / 100.0;
		}
		return p;
	}

	/** @return the " (worth about ...)" tail of an enchanted gift's answer and log line, or "" */
	private static String worthText(int itemId, int enchant)
	{
		final Worth worth = worthOf(itemId, enchant);
		return (worth == null) ? "" : (" (" + worth.text() + ")");
	}

	/** @return the highest enchant a gift may carry: the highest maxEnchant of the enchant scrolls (EnchantItemData.xml), held under the over-enchant protection's limits when that is on, which would delete a piece above them */
	static int maxEnchant()
	{
		int max = 0;
		for (EnchantScroll scroll : EnchantItemData.getInstance().getScrolls())
		{
			max = Math.max(max, scroll.getMaxEnchantLevel());
		}
		if (PlayerConfig.OVER_ENCHANT_PROTECTION)
		{
			final EnchantItemGroupsData groups = EnchantItemGroupsData.getInstance();
			for (int cap : new int[] {groups.getMaxWeaponEnchant(), groups.getMaxArmorEnchant(), groups.getMaxAccessoryEnchant()})
			{
				if (cap > 0)
				{
					max = Math.min(max, cap);
				}
			}
		}
		return max;
	}

	/** @return why the request's enchant is refused, or null (no enchant, or fine) */
	private static String enchantRefusal(GiveItems.Request request)
	{
		final ItemTemplate template = ItemData.getInstance().getTemplate(request.itemId());
		final boolean gear = (template instanceof Weapon) || (template instanceof Armor);
		return GiveItems.enchantRefusal(request.enchant(), maxEnchant(), gear && template.isEnchantable(), (template == null) ? ("item " + request.itemId()) : template.getName());
	}

	private static GiveItems.Facts facts(GearCatalog gear, int itemId, boolean bearsCursed)
	{
		return new GiveItems.Facts(gear.wearable(itemId), CursedWeaponsManager.getInstance().isCursed(itemId), bearsCursed);
	}

	// ----- cold bots: only what the cold model holds -----

	private GiveItems.Verdict applyCold(ColdBot bot, GiveItems.Request request)
	{
		final long now = LivingClock.now();
		final String who = bot.getName();
		final String badEnchant = (request.kind() == GiveItems.Kind.BAG) ? enchantRefusal(request) : null; // a potion through Bag is a supply: no enchant
		if (badEnchant != null)
		{
			return GiveItems.Verdict.no(badEnchant);
		}
		switch (GiveItems.coldKind(request.kind(), request.itemId())) // a supply given through the Bag slot goes to its supply counts, as the supply slots do
		{
			case EQUIP:
			{
				final GearCatalog gear = _host.gear();
				final Map<LivingGear.Slot, Integer> worn = (gear == null) ? null : LivingGear.decode(bot.getGear());
				if ((gear == null) || (worn == null))
				{
					return GiveItems.Verdict.no("the simulated bots keep no gear per slot here (travel and gear slots are off, or it has not been converted yet)");
				}
				final GiveItems.Equip equip = GiveItems.equipCold(gear.piece(request.itemId()), request.slot(), ColdLife.fitOf(bot, gear), bot.getLevel(), request.force(), worn, gear.items(), facts(gear, request.itemId(), ColdLife._cursedBearer.test(bot)));
				if (equip.refusal() != null)
				{
					return GiveItems.Verdict.no(equip.refusal());
				}
				final String refusedEnchant = enchantRefusal(request);
				if (refusedEnchant != null)
				{
					return GiveItems.Verdict.no(refusedEnchant);
				}
				final String otherCopy = GiveItems.otherCopyRefusal(equip, request.itemId(), request.enchant(), bot.getEnchant(request.itemId()), who, itemName(request.itemId()));
				if (otherCopy != null)
				{
					return GiveItems.Verdict.no(otherCopy);
				}
				GiveItems.wearCold(bot, equip, gear, request.itemId(), request.enchant()); // what it replaces goes to its bag with its enchant and augmentation; the gear tier follows the weapon
				final String given = GiveItems.enchanted(request.enchant(), itemName(request.itemId()));
				final String text = "Equips " + given + " on " + who + toBag(equip.replaced()) + worthText(request.itemId(), request.enchant());
				afterGift(bot, () ->
				{
					bot.getDecisions().add(now, null, "Given " + given + " by a GM (" + text + ")");
					bookItems(bot, request.itemId(), 1L, request.enchant());
					_host.dao().update(bot);
				});
				return GiveItems.Verdict.yes(text);
			}
			case SUPPLY:
			{
				final GearCatalog gear = shop();
				final Map<LivingGear.Slot, Integer> worn = LivingGear.decode(bot.getGear());
				final LivingGear.Piece weapon = ((worn == null) || (worn.get(LivingGear.Slot.WEAPON) == null)) ? null : gear.piece(worn.get(LivingGear.Slot.WEAPON));
				final GiveItems.SupplyPlan plan = GiveItems.coldSupply(request.itemId(), bot.getClassId(), bot.getLevel(), request.force(), bot.getShotItem(), bot.getSoulshots(), bot.getArrowItem(), bot.getArrows(), (weapon == null) ? 0 : weapon.grade(), (weapon != null) && "BOW".equals(weapon.type()));
				if (plan.refusal() != null)
				{
					return GiveItems.Verdict.no(plan.refusal());
				}
				final int id = request.itemId();
				final long count = GiveItems.supplyCold(bot, id, plan.kind(), request.count());
				if (count <= 0L)
				{
					return GiveItems.Verdict.no(who + " carries as many " + itemName(id) + " as one stack holds (" + DecisionLog.num(Integer.MAX_VALUE) + ")");
				}
				final String text = "Gives " + who + " " + DecisionLog.num(count) + " " + itemName(id) + ((count < request.count()) ? " (as many as one stack holds now)" : "");
				afterGift(bot, () ->
				{
					bot.getDecisions().add(now, null, "Given " + DecisionLog.num(count) + " " + itemName(request.itemId()) + " by a GM");
					bookItems(bot, request.itemId(), count, 0);
					_host.dao().update(bot);
				});
				return GiveItems.Verdict.yes(text);
			}
			case ADENA:
			{
				final long before = bot.getAdena();
				final long added = Math.min(ColdEconomy.MAX_ADENA, before + request.count()) - before; // the purse holds what a character's does
				if (added <= 0L)
				{
					return GiveItems.Verdict.no(who + "'s purse is full (" + DecisionLog.num(ColdEconomy.MAX_ADENA) + " adena)");
				}
				bot.setAdena(before + added);
				afterGift(bot, () ->
				{
					EconomyLedger.get().money(EconomyLedger.Flow.ADMIN_GRANTS, bot, null, added);
					bot.getDecisions().add(now, null, "Given " + DecisionLog.num(added) + " adena by a GM");
					_host.dao().update(bot);
				});
				return GiveItems.Verdict.yes("Gives " + who + " " + DecisionLog.num(added) + " adena" + ((added < request.count()) ? " (its purse is full now)" : ""));
			}
			case RECIPE:
			{
				final GiveItems.RecipePlan plan = GiveItems.coldRecipe(request.itemId(), _host.gearRecipeList(), bot.getLevel(), _host.tradeOf(bot), bot.getRecipes(), bot.getGearRecipes(), request.force());
				if (plan.refusal() != null)
				{
					return GiveItems.Verdict.no(plan.refusal());
				}
				learnCold(bot, plan);
				final String text = "Teaches " + who + " " + itemName(request.itemId()) + ((plan.note() == null) ? "" : (" (" + plan.note() + ")"));
				afterGift(bot, () ->
				{
					bot.getDecisions().add(now, null, "Taught " + itemName(request.itemId()) + " by a GM");
					bookItems(bot, request.itemId(), 1L, 0);
					_host.dao().update(bot);
				});
				return GiveItems.Verdict.yes(text);
			}
			case BAG:
			{
				final ItemTemplate template = ItemData.getInstance().getTemplate(request.itemId());
				if (template == null)
				{
					return GiveItems.Verdict.no("no item " + request.itemId());
				}
				if (request.itemId() == ADENA_ITEM)
				{
					return GiveItems.Verdict.no("use the Adena slot");
				}
				if (_host.storage() == null)
				{
					return GiveItems.Verdict.no("the simulated bots keep no items here (BotItems is off); make it live (.livingpop hot " + who + ") to fill its bag");
				}
				final boolean hero = org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.heroState((int) bot.getCharId()) == ColdHeroes.HERO;
				final String refused = GiveItems.bagRefusal(template.getName(), CursedWeaponsManager.getInstance().isCursed(request.itemId()), ColdHeroes.isWeapon(request.itemId()), hero, request.force());
				final String tooMany = GiveItems.bagCount(request.count(), template.isStackable(), true, 0L); // at most 20 of an item that does not stack; a stack stops at one stack below
				if ((refused != null) || (tooMany != null))
				{
					return GiveItems.Verdict.no((refused != null) ? refused : tooMany);
				}
				final List<DecisionLog.Event> worn = new ArrayList<>();
				final long count = GiveItems.bagCold(bot, request.itemId(), request.count(), template.isStackable(), shop().piece(request.itemId()) != null, _host.handoff().life(), worn, request.enchant()); // gear: its town visit's gear check runs now
				final StringBuilder wore = new StringBuilder();
				worn.forEach(event -> wore.append("; ").append(event.text()));
				if (count <= 0L)
				{
					return GiveItems.Verdict.no(who + " carries as many " + template.getName() + " as one stack holds (" + DecisionLog.num(Integer.MAX_VALUE) + ")");
				}
				afterGift(bot, () ->
				{
					bot.getDecisions().add(now, null, "Given " + ((request.enchant() > 0) ? GiveItems.enchanted(request.enchant(), template.getName()) : (DecisionLog.num(count) + " " + template.getName())) + " by a GM" + worthText(request.itemId(), request.enchant()));
					worn.forEach(event -> bot.getDecisions().add(now, event.key(), event.text()));
					bookItems(bot, request.itemId(), count, request.enchant());
					_host.dao().update(bot);
				});
				return GiveItems.Verdict.yes("Puts " + DecisionLog.num(count) + " " + GiveItems.enchanted(request.enchant(), template.getName()) + " in " + who + "'s bag" + ((count < request.count()) ? " (as many as one stack holds now)" : "") + wore + worthText(request.itemId(), request.enchant()));
			}
			default:
			{
				return GiveItems.Verdict.no("unknown request");
			}
		}
	}

	private static void learnCold(ColdBot bot, GiveItems.RecipePlan plan)
	{
		if (plan.shot() != null)
		{
			bot.setRecipes(bot.getRecipes() | ShotCrafting.bit(plan.shot()));
		}
		if (plan.gear() != null)
		{
			bot.addGearRecipe(plan.gear().recipeItemId());
		}
	}

	/** @return the answer's tail for the pieces a gift replaced: "; X goes to its bag", or "" */
	private static String toBag(List<Integer> replaced)
	{
		if (replaced.isEmpty())
		{
			return "";
		}
		final List<String> names = new ArrayList<>();
		for (int id : replaced)
		{
			names.add(itemName(id));
		}
		return "; " + String.join(", ", names) + ((names.size() > 1) ? " go" : " goes") + " to its bag";
	}

	// ----- live bots: the real inventory and recipe book, on a game thread, under the bot's monitor -----

	private GiveItems.Verdict applyHot(ColdBot bot, Player player, GiveItems.Request request)
	{
		final String who = bot.getName();
		final ItemTemplate template = ItemData.getInstance().getTemplate(request.itemId());
		if ((request.kind() != GiveItems.Kind.ADENA) && (template == null))
		{
			return GiveItems.Verdict.no("no item " + request.itemId());
		}
		switch (request.kind())
		{
			case EQUIP:
			{
				final GearCatalog gear = shop();
				final Map<LivingGear.Slot, Integer> worn = PhantomManager.getInstance().livingGearOf(player);
				final GiveItems.Equip equip = GiveItems.equipCold(gear.piece(request.itemId()), request.slot(), ColdLife.fitOf(bot, gear), bot.getLevel(), request.force(), worn, gear.items(), facts(gear, request.itemId(), player.isCursedWeaponEquipped()));
				if (equip.refusal() != null)
				{
					return GiveItems.Verdict.no(equip.refusal());
				}
				final String refusedEnchant = enchantRefusal(request);
				if (refusedEnchant != null)
				{
					return GiveItems.Verdict.no(refusedEnchant);
				}
				final String refused = PhantomManager.getInstance().livingGiveGear(player, request.itemId(), request.slot(), request.enchant()); // checks the game's rules before anything is taken off
				if (refused != null)
				{
					return GiveItems.Verdict.no(who + ": " + refused + "; nothing was changed");
				}
				final String given = GiveItems.enchanted(request.enchant(), template.getName());
				afterGift(bot, () ->
				{
					mirrorGear(bot, PhantomManager.getInstance().livingGearOf(player)); // as worn: an earring or ring may sit in the other slot of its pair; what it took off stays in the character's bag and reaches the row's bag (with its enchant and augmentation) at the next look at its bag, as its own swaps do
					bot.getDecisions().add(LivingClock.now(), null, "Given " + given + " by a GM (Equips " + given + " on " + who + toBag(equip.replaced()) + ")" + worthText(request.itemId(), request.enchant()));
					bookItems(bot, request.itemId(), 1L, request.enchant());
				});
				return GiveItems.Verdict.yes("Equips " + given + " on " + who + toBag(equip.replaced()) + worthText(request.itemId(), request.enchant()));
			}
			case SUPPLY:
			{
				final GearCatalog gear = shop();
				final Map<LivingGear.Slot, Integer> worn = PhantomManager.getInstance().livingGearOf(player);
				final LivingGear.Piece weapon = (worn.get(LivingGear.Slot.WEAPON) == null) ? null : gear.piece(worn.get(LivingGear.Slot.WEAPON));
				if (GiveItems.supplyOf(request.itemId()) == GiveItems.Supply.NONE)
				{
					return GiveItems.Verdict.no(template.getName() + " is not a supply; use the Bag slot");
				}
				if (!request.force() && !GiveItems.legalSupplies(bot.getClassId(), bot.getLevel(), (weapon == null) ? 0 : weapon.grade(), (weapon != null) && "BOW".equals(weapon.type())).contains(request.itemId()))
				{
					return GiveItems.Verdict.no(who + " does not use " + template.getName() + " (class, level or bow grade; show everything lifts this)");
				}
				return addToBag(bot, player, request, template, "Gives " + who + " " + DecisionLog.num(request.count()) + " " + template.getName());
			}
			case BAG:
			{
				if (request.itemId() == ADENA_ITEM)
				{
					return GiveItems.Verdict.no("use the Adena slot");
				}
				final String refused = GiveItems.bagRefusal(template.getName(), CursedWeaponsManager.getInstance().isCursed(request.itemId()), ColdHeroes.isWeapon(request.itemId()), player.isHero(), request.force());
				if (refused != null)
				{
					return GiveItems.Verdict.no(refused);
				}
				final String refusedEnchant = enchantRefusal(request);
				if (refusedEnchant != null)
				{
					return GiveItems.Verdict.no(refusedEnchant);
				}
				return addToBag(bot, player, request, template, "Puts " + DecisionLog.num(request.count()) + " " + GiveItems.enchanted(request.enchant(), template.getName()) + " in " + who + "'s bag" + worthText(request.itemId(), request.enchant()));
			}
			case ADENA:
			{
				final long before = player.getAdena();
				player.addAdena(ItemProcessType.REWARD, (int) Math.min(Integer.MAX_VALUE, request.count()), null, false); // the game clamps at its MaxAdena
				final long added = player.getAdena() - before;
				if (added <= 0L)
				{
					return GiveItems.Verdict.no(who + "'s purse is full (" + DecisionLog.num(PlayerConfig.MAX_ADENA) + " adena, the server's MaxAdena)");
				}
				afterGift(bot, () ->
				{
					GiveItems.hotAdena(bot, added, EconomyLedger.get(), LivingClock.now()); // the row's purse too (raised first): no clan tithe or live play on it at the next capture
					bot.getDecisions().add(LivingClock.now(), null, "Given " + DecisionLog.num(added) + " adena by a GM");
				});
				return GiveItems.Verdict.yes("Gives " + who + " " + DecisionLog.num(added) + " adena" + ((added < request.count()) ? " (its purse is full now)" : ""));
			}
			case RECIPE:
			{
				return teachHot(bot, player, request, template);
			}
			default:
			{
				return GiveItems.Verdict.no("unknown request");
			}
		}
	}

	private GiveItems.Verdict addToBag(ColdBot bot, Player player, GiveItems.Request request, ItemTemplate template, String text)
	{
		final long held = template.isStackable() ? player.getInventory().getInventoryItemCount(request.itemId(), -1) : 0L;
		final String tooMany = GiveItems.bagCount(request.count(), template.isStackable(), GeneralConfig.MULTIPLE_ITEM_DROP, held);
		if (tooMany != null)
		{
			return GiveItems.Verdict.no(tooMany);
		}
		final Item added = player.getInventory().addItem(ItemProcessType.REWARD, request.itemId(), (int) request.count(), player, null);
		if (added == null)
		{
			return GiveItems.Verdict.no("the character could not take it");
		}
		if (request.enchant() > 0)
		{
			added.setEnchantLevel(request.enchant()); // before the bag look can wear it, so the bonuses apply on equip
		}
		afterGift(bot, () ->
		{
			bot.getDecisions().add(LivingClock.now(), null, "Given " + ((request.enchant() > 0) ? GiveItems.enchanted(request.enchant(), template.getName()) : (DecisionLog.num(request.count()) + " " + template.getName())) + " by a GM" + worthText(request.itemId(), request.enchant()));
			bookItems(bot, request.itemId(), request.count(), request.enchant());
			if ((request.kind() == GiveItems.Kind.BAG) && (shop().piece(request.itemId()) != null) && !player.isDead() && !PhantomManager.getInstance().isLivingEngaged(player))
			{
				_host.handoff().wearPickedUp(bot, player, LivingClock.now()); // its own periodic bag look, now (same guards); in a fight the next one weighs it
			}
		});
		return GiveItems.Verdict.yes(text);
	}

	/** Teaches a live bot a recipe through the stock recipe item's own handler (the server's usual checks and message), then keeps the cold crafting model in step. */
	private GiveItems.Verdict teachHot(ColdBot bot, Player player, GiveItems.Request request, ItemTemplate template)
	{
		final RecipeList recipe = RecipeData.getInstance().getRecipeByItemId(request.itemId());
		if (recipe == null)
		{
			return GiveItems.Verdict.no(template.getName() + " is not a recipe");
		}
		final String refusal = hotRecipeRefusal(player, recipe);
		if (refusal != null)
		{
			return GiveItems.Verdict.no(bot.getName() + ": " + refusal + " (a live bot learns by the game's own rules; show everything does not lift them)");
		}
		final Item item = player.getInventory().addItem(ItemProcessType.REWARD, request.itemId(), 1, player, null);
		final IItemHandler handler = (item == null) ? null : ItemHandler.getInstance().getHandler(item.getEtcItem());
		if ((handler == null) || !handler.onItemUse(player, item, false))
		{
			if (item != null)
			{
				player.destroyItem(ItemProcessType.NONE, item.getObjectId(), 1, null, false);
			}
			return GiveItems.Verdict.no("the game's recipe handler refused it for " + bot.getName());
		}
		afterGift(bot, () ->
		{
			final GiveItems.RecipePlan plan = GiveItems.coldRecipe(request.itemId(), _host.gearRecipeList(), bot.getLevel(), _host.tradeOf(bot), bot.getRecipes(), bot.getGearRecipes(), true);
			if (plan.refusal() == null)
			{
				learnCold(bot, plan); // a crafter that cools afterwards makes it too
			}
			bot.getDecisions().add(LivingClock.now(), null, "Taught " + template.getName() + " by a GM");
			bookItems(bot, request.itemId(), 1L, 0);
		});
		return GiveItems.Verdict.yes("Teaches " + bot.getName() + " " + template.getName() + " (" + (recipe.isDwarvenRecipe() ? "dwarven" : "common") + " recipe book)");
	}

	private static String hotRecipeRefusal(Player player, RecipeList recipe)
	{
		final boolean dwarven = recipe.isDwarvenRecipe();
		return GiveItems.hotRecipeRefusal(player.hasRecipeList(recipe.getId()), dwarven, dwarven ? player.getDwarvenCraft() : player.getCommonCraft(), recipe.getLevel(), dwarven ? player.getDwarvenRecipeBook().size() : player.getCommonRecipeBook().size(), dwarven ? player.getDwarfRecipeLimit() : player.getCommonRecipeLimit(), PlayerConfig.IS_CRAFTING_ENABLED);
	}

	/**
	 * Runs what follows a gift that is applied already (decision log, ledger, the row's mirror of a live character, the row's save). A
	 * failure there is logged and the gift is still answered done: answered "failed", the GM would give it again and the bot get it twice.
	 */
	private static void afterGift(ColdBot bot, Runnable bookkeeping)
	{
		try
		{
			bookkeeping.run();
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: a gift to " + bot.getName() + " was applied, but its bookkeeping failed: " + e.getMessage(), e);
		}
	}

	private void mirrorGear(ColdBot bot, Map<LivingGear.Slot, Integer> on)
	{
		final GearCatalog gear = _host.gear();
		if (gear != null)
		{
			ColdLife.setLiveGear(bot, on, gear); // a live character's gear read back: its pieces carry their own enchant, no spare is moved (as the captures do)
		}
	}

	// ----- answers -----

	private void answer(String id, GiveItems.Verdict verdict)
	{
		final String json = GiveItems.resultJson(id, verdict, System.currentTimeMillis());
		synchronized (_results)
		{
			_open.remove(id);
			_results.removeIf(kept -> kept[0].equals(id));
			_results.addLast(new String[]
			{
				id,
				json
			});
			while (_results.size() > GiveItems.RESULTS_KEPT)
			{
				_results.removeFirst();
			}
			results();
		}
		LOGGER.info("LivingPopulation: give " + id + ": " + verdict.message());
	}

	/** Writes the answers now, or once the request file being read is done. Caller holds {@code _results}. */
	private void results()
	{
		if (_holdWrites > 0)
		{
			_unwritten = true;
			return;
		}
		writeResults();
	}

	/** Caller holds {@code _results}. */
	private void writeResults()
	{
		_unwritten = false;
		final StringBuilder sb = new StringBuilder("{\"results\":[");
		boolean first = true;
		for (String[] result : _results)
		{
			sb.append(first ? "" : ",").append(result[1]);
			first = false;
		}
		write(sibling("LivingPopulation-give-results.json"), sb.append("]}").toString());
	}

	private static void write(Path file, String text)
	{
		try
		{
			final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(temp, text, StandardCharsets.UTF_8);
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not write " + file + ": " + e.getMessage(), e);
		}
	}

	// ----- what the picker reads -----

	/** @return every gear piece of the server's item data (built once) */
	private List<LivingGear.Piece> pieces(GearCatalog gear)
	{
		List<LivingGear.Piece> pieces = _pieces;
		if (pieces == null)
		{
			pieces = new ArrayList<>();
			for (ItemTemplate item : ItemData.getInstance().getAllItems())
			{
				final LivingGear.Piece piece = (item == null) ? null : gear.piece(item.getId());
				if (piece != null)
				{
					pieces.add(piece);
				}
			}
			pieces = Collections.unmodifiableList(pieces);
			_pieces = pieces;
		}
		return pieces;
	}

	/**
	 * The snapshot's "give" object for a bot: what it wears, its known recipes and shot stock, and the server's own verdict on what it may
	 * be given by default ("legal": gear ids per kind; "supplies"; "recipeLegal"), so the picker keeps no rules of its own. Only for the
	 * bots {@link #described} names.
	 * @param bot the bot
	 * @return the JSON object text, or null when it could not be built
	 */
	String describe(ColdBot bot)
	{
		try
		{
			final GearCatalog gear = shop();
			final Player player = livePlayer(bot);
			final Map<LivingGear.Slot, Integer> worn = (player != null) ? PhantomManager.getInstance().livingGearOf(player) : LivingGear.decode(bot.getGear());
			final StringBuilder sb = new StringBuilder("{\"gear\":{");
			boolean first = true;
			if (worn != null)
			{
				for (Map.Entry<LivingGear.Slot, Integer> entry : worn.entrySet())
				{
					sb.append(first ? "" : ",").append(GiveItems.quote(entry.getKey().name())).append(':').append(entry.getValue());
					first = false;
				}
			}
			sb.append("},\"legal\":{");
			if ((worn != null) && ((player != null) || (_host.gear() != null))) // a simulated bot without gear slots takes no gear
			{
				final boolean bearsCursed = (player != null) ? player.isCursedWeaponEquipped() : ColdLife._cursedBearer.test(bot);
				final Map<LivingGear.Kind, List<Integer>> legal = GiveItems.legalGear(pieces(gear), ColdLife.fitOf(bot, gear), bot.getLevel(), worn, gear.items(), piece -> facts(gear, piece.itemId(), bearsCursed));
				first = true;
				for (Map.Entry<LivingGear.Kind, List<Integer>> entry : legal.entrySet())
				{
					sb.append(first ? "" : ",").append(GiveItems.quote(entry.getKey().name())).append(':');
					ids(sb, entry.getValue());
					first = false;
				}
			}
			final LivingGear.Piece weapon = ((worn == null) || (worn.get(LivingGear.Slot.WEAPON) == null)) ? null : gear.piece(worn.get(LivingGear.Slot.WEAPON));
			final int weaponGrade = (weapon == null) ? 0 : weapon.grade();
			final boolean bow = (weapon != null) && "BOW".equals(weapon.type());
			sb.append("},\"supplies\":");
			ids(sb, (player != null) ? GiveItems.legalSupplies(bot.getClassId(), bot.getLevel(), weaponGrade, bow) : GiveItems.legalColdSupplies(bot.getClassId(), bot.getLevel(), bot.getShotItem(), bot.getSoulshots(), bot.getArrowItem(), bot.getArrows(), weaponGrade, bow));
			sb.append(((player != null) || (_host.storage() != null)) ? ",\"bag\":1" : ""); // the Bag slot: a live bot's inventory, a simulated bot's BotItems
			sb.append(",\"maxEnchant\":").append(maxEnchant());
			sb.append(",\"shotItem\":").append(bot.getShotItem()).append(",\"shots\":").append(bot.getSoulshots());
			final Set<Integer> known = new java.util.TreeSet<>();
			final List<Integer> recipeLegal = new ArrayList<>();
			if (player != null)
			{
				player.getDwarvenRecipeBook().forEach(recipe -> known.add(recipe.getRecipeId()));
				player.getCommonRecipeBook().forEach(recipe -> known.add(recipe.getRecipeId()));
				for (RecipeList recipe : RecipeData.getInstance().getAllRecipes())
				{
					if (hotRecipeRefusal(player, recipe) == null)
					{
						recipeLegal.add(recipe.getRecipeId());
					}
				}
				recipeLegal.sort(null);
			}
			else
			{
				known.addAll(bot.getGearRecipes());
				for (ShotCrafting.Recipe recipe : ShotCrafting.RECIPES)
				{
					if ((bot.getRecipes() & ShotCrafting.bit(recipe)) != 0)
					{
						known.add(recipe.recipeItemId());
					}
				}
				recipeLegal.addAll(GiveItems.legalColdRecipes(_host.gearRecipeList(), bot.getLevel(), _host.tradeOf(bot), bot.getRecipes(), bot.getGearRecipes()));
			}
			sb.append(",\"recipes\":");
			ids(sb, known);
			sb.append(",\"recipeLegal\":");
			ids(sb, recipeLegal);
			return sb.append('}').toString();
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.FINE, "LivingPopulation: no give data for " + bot.getName() + ": " + e.getMessage(), e);
			return null;
		}
	}

	private static void ids(StringBuilder sb, Iterable<Integer> ids)
	{
		sb.append('[');
		boolean first = true;
		for (int id : ids)
		{
			sb.append(first ? "" : ",").append(id);
			first = false;
		}
		sb.append(']');
	}

	/** Writes the item catalog the picker reads, on a pool thread (it reads every item), once at start. */
	void writeCatalogAsync()
	{
		if (!_enabled)
		{
			return;
		}
		ThreadPool.execute(() ->
		{
			try
			{
				write(sibling("LivingPopulation-itemcatalog.json"), catalog());
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not build the item catalog for the Give item tool: " + e.getMessage(), e);
			}
		});
	}

	/**
	 * Every item of the server's own item data, custom ones included: {"maxEnchant":the server's enchant limit for a gift,"items":[{"i":id,"n":name,"g":grade,"s":1 if it stacks,
	 * "c":"g" gear | "r" recipe | "s" supply | "o" other, ...}]}. Gear adds "k" (slot kind), "t" (weapon or armor type; helmets,
	 * gloves and boots list the set types joined by |), "m" magic weapon, "h" two-handed, "f" full body; a recipe adds "p"
	 * (product id), "pn" (product name), "pg" (product grade), "d" dwarven, "l" level, "r" success rate, "u" 1 when the simulated
	 * crafters can use it; a supply adds "y" (potion, escape, shot, arrow).
	 */
	String catalog()
	{
		final GearCatalog gear = shop();
		final Set<Integer> coldRecipes = new HashSet<>();
		for (ShotCrafting.Recipe recipe : ShotCrafting.RECIPES)
		{
			coldRecipes.add(recipe.recipeItemId());
		}
		for (GearCrafting.Recipe recipe : _host.gearRecipeList())
		{
			coldRecipes.add(recipe.recipeItemId());
		}
		final StringBuilder sb = new StringBuilder(1 << 20).append("{\"generatedAt\":").append(System.currentTimeMillis()).append(",\"maxEnchant\":").append(maxEnchant()).append(",\"items\":[");
		boolean first = true;
		for (ItemTemplate item : ItemData.getInstance().getAllItems())
		{
			if ((item == null) || (item.getName() == null) || item.getName().isBlank() || (item.getId() == ADENA_ITEM))
			{
				continue;
			}
			final int id = item.getId();
			final int grade = Math.max(0, Math.min(5, item.getCrystalType().ordinal()));
			final StringBuilder one = new StringBuilder("{\"i\":").append(id).append(",\"n\":").append(GiveItems.quote(item.getName())).append(",\"g\":").append(grade);
			if (item.isStackable())
			{
				one.append(",\"s\":1");
			}
			final LivingGear.Piece piece = gear.piece(id);
			final RecipeList recipe = RecipeData.getInstance().getRecipeByItemId(id);
			final GiveItems.Supply supply = GiveItems.supplyOf(id);
			if ((piece != null) && (recipe == null))
			{
				one.append(",\"c\":\"g\",\"k\":").append(GiveItems.quote(piece.kind().name())).append(",\"t\":").append(GiveItems.quote(piece.type()));
				one.append(piece.magic() ? ",\"m\":1" : "").append(piece.twoHanded() ? ",\"h\":1" : "").append(piece.fullBody() ? ",\"f\":1" : "");
			}
			else if (recipe != null)
			{
				final ItemTemplate product = ItemData.getInstance().getTemplate(recipe.getItemId());
				one.append(",\"c\":\"r\",\"p\":").append(recipe.getItemId()).append(",\"pn\":").append(GiveItems.quote((product == null) ? ("item " + recipe.getItemId()) : product.getName()));
				one.append(",\"pg\":").append((product == null) ? 0 : Math.max(0, Math.min(5, product.getCrystalType().ordinal())));
				one.append(",\"d\":").append(recipe.isDwarvenRecipe() ? 1 : 0).append(",\"l\":").append(recipe.getLevel()).append(",\"r\":").append(recipe.getSuccessRate());
				one.append(coldRecipes.contains(id) ? ",\"u\":1" : "");
			}
			else if (supply != GiveItems.Supply.NONE)
			{
				one.append(",\"c\":\"s\",\"y\":\"").append(supply.name().toLowerCase()).append('"');
			}
			else
			{
				one.append(",\"c\":\"o\"");
			}
			sb.append(first ? "" : ",").append(one).append('}');
			first = false;
		}
		return sb.append("]}").toString();
	}
}
