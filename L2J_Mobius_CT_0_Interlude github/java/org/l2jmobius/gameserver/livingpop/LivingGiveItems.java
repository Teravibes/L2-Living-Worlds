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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.RecipeData;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.recipe.RecipeList;

/**
 * The server half of the l2admin "Give item" action. The monitor adds a "give" list to {@code LivingPopulation-requests.json}
 * (read by the resolver tick like the remove requests); each entry is applied here, cold bots on the resolver thread through
 * the model's own setters, live bots on a game thread through the character's real inventory and recipe book, and the answer
 * goes to {@code LivingPopulation-give-results.json} next to the snapshot. The snapshot carries what the picker needs for each
 * bot (its "give" object) and the item catalog is written once at start. Behind the module's {@code GiveItems} setting.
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
	}

	private static final Logger LOGGER = Logger.getLogger(LivingGiveItems.class.getName());
	private static final int RESULTS_KEPT = 100;
	private static final int ADENA_ITEM = 57;

	private final Host _host;
	private volatile boolean _enabled = true;
	private volatile GearCatalog _kit; // item data only, when bots keep no gear per slot
	private final ArrayDeque<String[]> _results = new ArrayDeque<>(); // id, result json; oldest first
	private final Set<String> _seen = new HashSet<>(); // request ids answered this run: a request file read twice is applied once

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
	 * Applies the give list of a request file. Resolver thread.
	 * @param entries the list as the JSON parser gave it
	 */
	void accept(List<?> entries)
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
			synchronized (_seen)
			{
				if (_seen.size() > 10_000)
				{
					_seen.clear();
				}
				if (!_seen.add(parsed.id()))
				{
					continue;
				}
			}
			try
			{
				dispatch(parsed.request(), true);
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: giving an item failed: " + e.getMessage(), e);
				answer(parsed.id(), GiveItems.Verdict.no("failed on the server: " + e));
			}
		}
	}

	private void dispatch(GiveItems.Request request, boolean mayRetry)
	{
		ColdBot bot = null;
		for (ColdBot candidate : _host.bots())
		{
			if (candidate.getId() == request.botId())
			{
				bot = candidate;
				break;
			}
		}
		if ((bot == null) || !bot.getName().equals(request.botName()))
		{
			answer(request.id(), GiveItems.Verdict.no("no bot " + request.botName() + " with that id (removed, or the list is out of date)"));
			return;
		}
		final Player player = livePlayer(bot);
		if (bot.isHotLock() && (player == null))
		{
			answer(request.id(), GiveItems.Verdict.no(bot.getName() + " is switching between live and simulated; give again in a moment"));
			return;
		}
		if (player == null)
		{
			final ColdBot cold = bot;
			synchronized (cold)
			{
				answer(request.id(), applyCold(cold, request));
			}
			return;
		}
		final ColdBot hot = bot;
		ThreadPool.execute(() ->
		{
			try
			{
				synchronized (hot)
				{
					if (!hot.isHotLock() || (livePlayer(hot) != player))
					{
						final ScheduledExecutorService executor = _host.executor();
						if (mayRetry && (executor != null))
						{
							executor.execute(() -> dispatch(request, false)); // it cooled meanwhile: the resolver thread applies it to the row
						}
						else
						{
							answer(request.id(), GiveItems.Verdict.no(hot.getName() + " changed between live and simulated; give again"));
						}
						return;
					}
					answer(request.id(), applyHot(hot, player, request));
				}
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: giving an item to " + hot.getName() + " failed: " + e.getMessage(), e);
				answer(request.id(), GiveItems.Verdict.no("failed on the server: " + e));
			}
		});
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

	// ----- cold bots: only what the cold model holds -----

	private GiveItems.Verdict applyCold(ColdBot bot, GiveItems.Request request)
	{
		final long now = LivingClock.now();
		final String who = bot.getName();
		switch (request.kind())
		{
			case EQUIP:
			{
				final GearCatalog gear = _host.gear();
				final Map<LivingGear.Slot, Integer> worn = (gear == null) ? null : LivingGear.decode(bot.getGear());
				if ((gear == null) || (worn == null))
				{
					return GiveItems.Verdict.no("the simulated bots keep no gear per slot here (travel and gear slots are off, or it has not been converted yet)");
				}
				final LivingGear.Fit fit = ColdLife.classFit(gear, bot.getClassId(), bot.getId(), bot.getLevel());
				final GiveItems.Equip equip = GiveItems.equipCold(gear.piece(request.itemId()), request.slot(), fit, bot.getLevel(), request.force(), worn, gear.items());
				if (equip.refusal() != null)
				{
					return GiveItems.Verdict.no(equip.refusal());
				}
				ColdLife.setGear(bot, equip.after(), gear); // the gear tier follows the weapon, as for any gear the bot buys
				final String text = "Equips " + itemName(request.itemId()) + " on " + who + replaces(equip.replaced());
				bot.getDecisions().add(now, null, "Given " + itemName(request.itemId()) + " by a GM (" + text + ")");
				_host.dao().update(bot);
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
				final long count = request.count();
				switch (plan.kind())
				{
					case POTION:
					{
						bot.addPotions(request.itemId(), count);
						break;
					}
					case ESCAPE:
					{
						bot.setEscapes(bot.getEscapes() + count);
						break;
					}
					case SHOT:
					{
						final long held = (bot.getShotItem() == request.itemId()) ? bot.getSoulshots() : 0L; // another shot item is only here when it held none, or the GM chose to replace it
						bot.setShotItem(request.itemId());
						bot.setSoulshots(held + count);
						break;
					}
					default:
					{
						bot.setArrows(request.itemId(), ((bot.getArrowItem() == request.itemId()) ? bot.getArrows() : 0L) + count);
						break;
					}
				}
				final String text = "Gives " + who + " " + DecisionLog.num(count) + " " + itemName(request.itemId());
				bot.getDecisions().add(now, null, "Given " + DecisionLog.num(count) + " " + itemName(request.itemId()) + " by a GM");
				_host.dao().update(bot);
				return GiveItems.Verdict.yes(text);
			}
			case ADENA:
			{
				bot.setAdena(bot.getAdena() + request.count()); // shortcut: not booked in the EconomyLedger (it has no GM or gift flow; a flow would show up as income in its reports), when a flow is wanted add one there
				bot.getDecisions().add(now, null, "Given " + DecisionLog.num(request.count()) + " adena by a GM");
				_host.dao().update(bot);
				return GiveItems.Verdict.yes("Gives " + who + " " + DecisionLog.num(request.count()) + " adena");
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
				bot.getDecisions().add(now, null, "Taught " + itemName(request.itemId()) + " by a GM");
				_host.dao().update(bot);
				return GiveItems.Verdict.yes(text);
			}
			default:
			{
				return GiveItems.Verdict.no("a simulated bot holds only gear, potions, shots, Scrolls of Escape, arrows, adena and recipes (a live bot takes anything in its bag)");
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

	private static String replaces(List<Integer> replaced)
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
		return " (replaces " + String.join(", ", names) + ")";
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
				final LivingGear.Fit fit = ColdLife.classFit(gear, bot.getClassId(), bot.getId(), bot.getLevel());
				final GiveItems.Equip equip = GiveItems.equipCold(gear.piece(request.itemId()), request.slot(), fit, bot.getLevel(), request.force(), worn, gear.items());
				if (equip.refusal() != null)
				{
					return GiveItems.Verdict.no(equip.refusal());
				}
				PhantomManager.getInstance().livingWearGear(player, LivingGear.items(equip.after())); // the replaced pieces are taken off and destroyed, as for the bot's own gear changes
				final Map<LivingGear.Slot, Integer> on = PhantomManager.getInstance().livingGearOf(player);
				if (java.util.Objects.equals(on.get(request.slot()), request.itemId()))
				{
					mirrorGear(bot, on);
					bot.getDecisions().add(LivingClock.now(), null, "Given " + template.getName() + " by a GM (equipped)");
					return GiveItems.Verdict.yes("Equips " + template.getName() + " on " + who + replaces(equip.replaced()));
				}
				PhantomManager.getInstance().livingWearGear(player, LivingGear.items(worn)); // the character refused it: its old pieces come back
				player.getInventory().addItem(ItemProcessType.REWARD, request.itemId(), 1, player, null);
				mirrorGear(bot, PhantomManager.getInstance().livingGearOf(player));
				bot.getDecisions().add(LivingClock.now(), null, "Given " + template.getName() + " by a GM (the character could not wear it: in its bag)");
				return GiveItems.Verdict.yes(who + " could not wear " + template.getName() + " (the game's own equip rules); it is in its bag and nothing was replaced");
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
				final String tooMany = GiveItems.bagCount(request.count(), template.isStackable());
				if (tooMany != null)
				{
					return GiveItems.Verdict.no(tooMany);
				}
				return addToBag(bot, player, request, template, "Puts " + DecisionLog.num(request.count()) + " " + template.getName() + " in " + who + "'s bag");
			}
			case ADENA:
			{
				if (!_host.handoff().payHot(bot.getId(), request.count())) // also notes it so the purse capture does not count it as live play
				{
					return GiveItems.Verdict.no(who + "'s character is not in the world any more; give again");
				}
				bot.getDecisions().add(LivingClock.now(), null, "Given " + DecisionLog.num(request.count()) + " adena by a GM");
				return GiveItems.Verdict.yes("Gives " + who + " " + DecisionLog.num(Math.min(request.count(), Integer.MAX_VALUE)) + " adena");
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
		final String tooMany = GiveItems.bagCount(request.count(), template.isStackable());
		if (tooMany != null)
		{
			return GiveItems.Verdict.no(tooMany);
		}
		if (player.getInventory().addItem(ItemProcessType.REWARD, request.itemId(), (int) request.count(), player, null) == null)
		{
			return GiveItems.Verdict.no("the character could not take it");
		}
		bot.getDecisions().add(LivingClock.now(), null, "Given " + DecisionLog.num(request.count()) + " " + template.getName() + " by a GM");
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
		final boolean dwarven = recipe.isDwarvenRecipe();
		final String refusal = GiveItems.hotRecipeRefusal(player.hasRecipeList(recipe.getId()), dwarven, dwarven ? player.getDwarvenCraft() : player.getCommonCraft(), recipe.getLevel(), dwarven ? player.getDwarvenRecipeBook().size() : player.getCommonRecipeBook().size(), dwarven ? player.getDwarfRecipeLimit() : player.getCommonRecipeLimit(), PlayerConfig.IS_CRAFTING_ENABLED);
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
		final GiveItems.RecipePlan plan = GiveItems.coldRecipe(request.itemId(), _host.gearRecipeList(), bot.getLevel(), _host.tradeOf(bot), bot.getRecipes(), bot.getGearRecipes(), true);
		if (plan.refusal() == null)
		{
			learnCold(bot, plan); // a crafter that cools afterwards makes it too
		}
		bot.getDecisions().add(LivingClock.now(), null, "Taught " + template.getName() + " by a GM");
		return GiveItems.Verdict.yes("Teaches " + bot.getName() + " " + template.getName() + " (" + (dwarven ? "dwarven" : "common") + " recipe book)");
	}

	private void mirrorGear(ColdBot bot, Map<LivingGear.Slot, Integer> on)
	{
		final GearCatalog gear = _host.gear();
		if (gear != null)
		{
			ColdLife.setGear(bot, on, gear);
		}
	}

	// ----- answers -----

	private void answer(String id, GiveItems.Verdict verdict)
	{
		final String json = GiveItems.resultJson(id, verdict, System.currentTimeMillis());
		synchronized (_results)
		{
			_results.addLast(new String[]
			{
				id,
				json
			});
			while (_results.size() > RESULTS_KEPT)
			{
				_results.removeFirst();
			}
			final StringBuilder sb = new StringBuilder("{\"results\":[");
			boolean first = true;
			for (String[] result : _results)
			{
				sb.append(first ? "" : ",").append(result[1]);
				first = false;
			}
			write(sibling("LivingPopulation-give-results.json"), sb.append("]}").toString());
		}
		LOGGER.info("LivingPopulation: give " + id + ": " + verdict.message());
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

	/**
	 * The snapshot's "give" object for a bot: what it wears, what it may be given by default, its crafting and recipes.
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
			final LivingGear.Fit fit = ColdLife.classFit(gear, bot.getClassId(), bot.getId(), bot.getLevel());
			final StringBuilder sb = new StringBuilder("{\"maxGrade\":").append(LivingGear.allowedGrade(bot.getLevel()));
			sb.append(",\"armor\":").append(GiveItems.quote(fit.armor()));
			sb.append(",\"weapons\":[");
			boolean first = true;
			for (String type : new java.util.TreeSet<>(fit.weapons()))
			{
				sb.append(first ? "" : ",").append(GiveItems.quote(type));
				first = false;
			}
			sb.append("],\"mage\":").append(fit.mage()).append(",\"shield\":").append(fit.shield()).append(",\"hands\":").append(fit.hands());
			sb.append(",\"gear\":{");
			first = true;
			if (worn != null)
			{
				for (Map.Entry<LivingGear.Slot, Integer> entry : worn.entrySet())
				{
					sb.append(first ? "" : ",").append(GiveItems.quote(entry.getKey().name())).append(':').append(entry.getValue());
					first = false;
				}
			}
			final LivingGear.Piece weapon = ((worn == null) || (worn.get(LivingGear.Slot.WEAPON) == null)) ? null : gear.piece(worn.get(LivingGear.Slot.WEAPON));
			sb.append("},\"supplies\":[");
			first = true;
			for (int id : GiveItems.legalSupplies(bot.getClassId(), bot.getLevel(), (weapon == null) ? 0 : weapon.grade(), (weapon != null) && "BOW".equals(weapon.type())))
			{
				sb.append(first ? "" : ",").append(id);
				first = false;
			}
			sb.append("],\"shotItem\":").append(bot.getShotItem()).append(",\"shots\":").append(bot.getSoulshots());
			final Crafters.Trade trade = _host.tradeOf(bot);
			final int dwarven = (player != null) ? player.getDwarvenCraft() : ((trade != null) ? GearCrafting.craftLevelFor(bot.getLevel()) : 0);
			final int common = (player != null) ? player.getCommonCraft() : 0;
			sb.append(",\"craft\":{\"dwarven\":").append(dwarven).append(",\"common\":").append(common).append(",\"trade\":").append(GiveItems.quote((trade == null) ? "" : trade.name().toLowerCase())).append("},\"recipes\":[");
			final Set<Integer> known = new java.util.TreeSet<>();
			if (player != null)
			{
				player.getDwarvenRecipeBook().forEach(recipe -> known.add(recipe.getRecipeId()));
				player.getCommonRecipeBook().forEach(recipe -> known.add(recipe.getRecipeId()));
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
			}
			first = true;
			for (int id : known)
			{
				sb.append(first ? "" : ",").append(id);
				first = false;
			}
			return sb.append("]}").toString();
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.FINE, "LivingPopulation: no give data for " + bot.getName() + ": " + e.getMessage(), e);
			return null;
		}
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
	 * Every item of the server's own item data, custom ones included: {"items":[{"i":id,"n":name,"g":grade,"s":1 if it stacks,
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
		final StringBuilder sb = new StringBuilder(1 << 20).append("{\"generatedAt\":").append(System.currentTimeMillis()).append(",\"items\":[");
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
