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

import org.l2jmobius.gameserver.modules.Json;
import java.util.Set;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.data.xml.ItemData;
import java.util.Map;
import java.util.List;
import java.util.HashMap;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Existing state-file formats and failure policies; scheduling remains on the facade. */
final class LivingPopulationStateFiles
{
	interface Host
	{
		int populationTarget();
		void setPopulationTarget(int value);
		Set<Long> removals();
		boolean resetPending();
		void setResetPending(boolean value);
		/** @return whether the bot is a custom bot (a design's): the monitor's remove list never takes one, its design is switched off instead */
		boolean isCustomBot(long botId);
		/** A population reset: every custom bot design is switched off (kept). */
		void resetCustomBots();
		/** @param op one custom bot request from the control panel ({"op":"save"|"on"|"off"|"delete", "name", "design"}) */
		void customRequest(Map<?, ?> op);

		boolean stockSaving();
		TownStockDao townStockDao();
		Set<Long> resetBotIds();

		RaidDirector raids();
		LivingClans clans();
		LivingSieges sieges();
		StrifeContest strife();
		void strife(StrifeContest value);
		int strifeDays();
		StrifeContest.Scoring strifeScoring();

		LivingPopulationOrders orders();
		LivingPopulationTestGear testGear();
		void give(Map<?, ?> root);

		ShotDemand shotDemand();
		CrowdRules.Memory crowd();
		Object busyLock();
		boolean busyLoaded();
		void busyLoaded(boolean value);
		List<ColdBot> bots();
		/** @return the gear catalog, or null when gear is not kept per slot */
		GearCatalog gear();
		BuyOrders buyOrderBook();
		/** @return the market prices (FPC-538), saved with the buy orders */
		MarketPrices marketPrices();
		String buyOrdersJson();
		/** @return the market prices for the Market view (FPC-538) */
		String marketPricesJson();

		/** @return the bot stalls for the Market view (FPC-593) */
		String stallsJson();
		HotColdHandoff handoff();
		TownStock townStock();
		ColdLife.Storage storage();
		long traderCap(String town, int itemId, boolean stackable);

		LivingPopulationConfig config();
	}
	private final Host _host;
	private final Logger LOGGER;
	LivingPopulationStateFiles(Host host, Logger logger) { _host = host; LOGGER = logger; }
	Path clockFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-clock.txt");
	}

	void loadClock()
	{
		try
		{
			final Path file = clockFile();
			if (Files.exists(file))
			{
				final String text = Files.readString(file, StandardCharsets.UTF_8).trim();
				if (!text.isEmpty())
				{
					LivingClock.restore(Long.parseLong(text));
					LOGGER.info("LivingPopulation: sim clock restored, " + ((LivingClock.offset() / 60_000L)) + " minute(s) ahead of real time.");
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the sim clock file: " + e.getMessage(), e);
		}
	}

	void saveClock()
	{
		try
		{
			final Path file = clockFile();
			final long offset = LivingClock.offset();
			if ((offset == 0L) && (LivingClock.speed() == 1) && !Files.exists(file))
			{
				return;
			}
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			Files.write(file, Long.toString(offset).getBytes(StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the sim clock: " + e.getMessage(), e);
		}
	}
	private long _marketSavedAt;
	private static final long MARKET_INTERVAL_MS = 60_000L;
	Path shotDemandFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-shotdemand.txt");
	}

	void loadShotDemand()
	{
		try
		{
			final Path file = shotDemandFile();
			if (Files.exists(file))
			{
				final int read = _host.shotDemand().decode(Files.readString(file, StandardCharsets.UTF_8), LivingClock.now());
				LOGGER.info("LivingPopulation: restored " + read + " shot demand buckets.");
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the shot demand file: " + e.getMessage(), e);
		}
	}

	void saveShotDemand()
	{
		try
		{
			final Path file = shotDemandFile();
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			Files.write(file, _host.shotDemand().encode(LivingClock.now()).getBytes(StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the shot demand: " + e.getMessage(), e);
		}
	}

	Path busyHoursFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-busyhours.txt");
	}

	/** The shared record of what bots lately got out of each hunting zone (FPC-546), saved and read with the busy hours. */
	Path zoneYieldFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-zoneyield.txt");
	}

	private void writeAtomically(Path file, String text, String what)
	{
		try
		{
			if (text.isEmpty() && !Files.exists(file))
			{
				return;
			}
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.write(temp, text.getBytes(StandardCharsets.UTF_8));
			try
			{
				Files.move(temp, file, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
			catch (java.nio.file.AtomicMoveNotSupportedException e)
			{
				Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the " + what + ": " + e.getMessage(), e);
		}
	}

	void loadBusyHours()
	{
		synchronized (_host.busyLock())
		{
			try
			{
				final Path file = busyHoursFile();
				if (Files.exists(file))
				{
					LOGGER.info("LivingPopulation: restored " + _host.crowd().decode(Files.readString(file, StandardCharsets.UTF_8)) + " busy-hour records.");
				}
				final Path yield = zoneYieldFile();
				if (Files.exists(yield))
				{
					LOGGER.info("LivingPopulation: restored " + ColdLife.zoneYield().decode(Files.readString(yield, StandardCharsets.UTF_8)) + " zone yield records.");
				}
				_host.busyLoaded(true);
			}
			catch (Exception e)
			{
				_host.busyLoaded(false);
				LOGGER.log(Level.WARNING, "LivingPopulation: could not read the busy hours file, so it is left alone and not saved over: " + e.getMessage(), e);
			}
		}
	}

	void saveBusyHours()
	{
		synchronized (_host.busyLock())
		{
			if (!_host.busyLoaded())
			{
				return;
			}
			writeAtomically(zoneYieldFile(), ColdLife.zoneYield().encode(), "zone yields"); // FPC-546
			try
			{
				final String text = _host.crowd().encode();
				final Path file = busyHoursFile();
				if (text.isEmpty() && !Files.exists(file))
				{
					return;
				}
				if (file.getParent() != null)
				{
					Files.createDirectories(file.getParent());
				}
				final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
				Files.write(temp, text.getBytes(StandardCharsets.UTF_8));
				try
				{
					Files.move(temp, file, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				}
				catch (java.nio.file.AtomicMoveNotSupportedException e)
				{
					Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not save the busy hours: " + e.getMessage(), e);
			}
		}
	}

	Path ledgerFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-ledger.txt");
	}

	void loadLedger()
	{
		try
		{
			final Path file = ledgerFile();
			if (Files.exists(file))
			{
				final int read = EconomyLedger.get().decode(Files.readString(file, StandardCharsets.UTF_8), LivingClock.now());
				LOGGER.info("LivingPopulation: restored " + read + " money and market counters.");
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the money and market counters: " + e.getMessage(), e);
		}
	}

	void saveLedger()
	{
		try
		{
			final Path file = ledgerFile();
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.write(temp, EconomyLedger.get().encode().getBytes(StandardCharsets.UTF_8));
			Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING); // a crash mid-write leaves the last good file
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the money and market counters: " + e.getMessage(), e);
		}
	}

	/** @return whether a worn piece is below the grade a bot's level allows, or missing (shop economy baseline, FPC-536) */
	private static boolean behind(LivingGear.Items items, Integer itemId, int want)
	{
		final LivingGear.Piece piece = (itemId == null) ? null : items.piece(itemId);
		return (piece == null) || (piece.grade() < want);
	}

	void saveMarket() throws java.io.IOException
	{
		final long now = LivingClock.now();
		if ((now - _marketSavedAt) < MARKET_INTERVAL_MS)
		{
			return;
		}
		_marketSavedAt = now;
		final Map<Integer, EconomyLedger.Holding> holdings = new HashMap<>();
		final GearCatalog catalog = _host.gear();
		final LivingGear.Items items = (catalog == null) ? null : catalog.items();
		EconomyLedger.Holding all = new EconomyLedger.Holding(0, 0L);
		for (ColdBot bot : _host.bots())
		{
			final long hot = _host.handoff().hotAdena(bot.getId());
			final long adena = (hot >= 0L) ? hot : bot.getAdena();
			final int want = LivingGear.allowedGrade(bot.getLevel());
			final Map<LivingGear.Slot, Integer> worn = ((items == null) || (want <= 0)) ? Map.of() : ColdLife.gearOf(bot);
			final int weaponBehind = ((items != null) && (want > 0) && behind(items, worn.get(LivingGear.Slot.WEAPON), want)) ? 1 : 0;
			final int armorBehind = ((items != null) && (want > 0) && behind(items, worn.get(LivingGear.Slot.CHEST), want)) ? 1 : 0;
			final EconomyLedger.Holding one = new EconomyLedger.Holding(1, adena, weaponBehind, armorBehind);
			holdings.merge(EconomyLedger.band(bot.getLevel()), one, EconomyLedger.Holding::plus);
			all = all.plus(one);
		}
		EconomyLedger.get().trend(all.bots(), all.adena(), all.weaponBehind(), all.armorBehind(), holdings, now); // the shop economy baseline (FPC-536)
		final String json = EconomyLedger.get().render(_host.townStock().totals(), holdings, itemId ->
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			return (item == null) ? 0L : Math.max(0L, item.getReferencePrice() / 2L);
		}, itemId ->
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			return (item == null) ? String.valueOf(itemId) : item.getName();
		}, (_host.storage() == null) ? null : (town, itemId) ->
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			return (item == null) ? 0L : _host.traderCap(town, itemId, item.isStackable());
		}, now);
		final String market = json.endsWith("}") ? (json.substring(0, json.length() - 1) + ",\"buyOrders\":" + _host.buyOrdersJson() + ",\"marketPrices\":" + _host.marketPricesJson() + ",\"stalls\":" + _host.stallsJson() + "}") : json; // FPC-539
		Files.write(Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-market.json"), market.getBytes(StandardCharsets.UTF_8));
		saveLedger();
	}
	Path gearOrdersFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-gearorders.txt");
	}

	Path buyOrdersFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-buyorders.txt");
	}

	Path marketPricesFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-marketprices.txt");
	}

	/** Reads the market prices (FPC-538); a missing file is a market that never moved. */
	void loadMarketPrices()
	{
		try
		{
			final Path file = marketPricesFile();
			_host.marketPrices().clear();
			if (Files.exists(file))
			{
				_host.marketPrices().decode(Files.readString(file, StandardCharsets.UTF_8));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the market prices file: " + e.getMessage(), e);
		}
	}

	/** Writes the market prices through a temporary file. */
	void saveMarketPrices()
	{
		try
		{
			final Path file = marketPricesFile();
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.write(temp, _host.marketPrices().encode().getBytes(StandardCharsets.UTF_8));
			Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the market prices: " + e.getMessage(), e);
		}
	}

	/** Reads the bots' buy orders and refining plans (FPC-539); a missing file is an empty book. */
	void loadBuyOrders()
	{
		try
		{
			final Path file = buyOrdersFile();
			_host.buyOrderBook().clear();
			if (Files.exists(file))
			{
				_host.buyOrderBook().decode(Files.readString(file, StandardCharsets.UTF_8));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the buy orders file: " + e.getMessage(), e);
		}
	}

	/** Writes the buy orders through a temporary file, so a crash mid-write never leaves half a book (and its held adena) behind. */
	void saveBuyOrders()
	{
		try
		{
			final Path file = buyOrdersFile();
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.write(temp, _host.buyOrderBook().encode().getBytes(StandardCharsets.UTF_8));
			Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the buy orders: " + e.getMessage(), e);
		}
	}

	void loadGearOrders()
	{
		try
		{
			final Path file = gearOrdersFile();
			if (Files.exists(file))
			{
				_host.orders().gearOrders().decode(Files.readString(file, StandardCharsets.UTF_8));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the gear orders file: " + e.getMessage(), e);
		}
	}

	void saveGearOrders()
	{
		try
		{
			final Path file = gearOrdersFile();
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			Files.write(file, _host.orders().gearOrders().encode().getBytes(StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the gear orders: " + e.getMessage(), e);
		}
	}

	Path requestsFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-gearrequests.txt");
	}

	void loadRequests()
	{
		try
		{
			final Path file = requestsFile();
			if (Files.exists(file))
			{
				_host.orders().requests().decode(Files.readString(file, StandardCharsets.UTF_8));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the gear requests file: " + e.getMessage(), e);
		}
	}

	void saveRequests()
	{
		try
		{
			final Path file = requestsFile();
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			Files.write(file, _host.orders().requests().encode().getBytes(StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the gear requests: " + e.getMessage(), e);
		}
	}

	Path testGearFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-testgear.txt");
	}

	void loadTestGear()
	{
		try
		{
			final Path file = testGearFile();
			if (!Files.exists(file))
			{
				return;
			}
			for (String line : Files.readAllLines(file, StandardCharsets.UTF_8))
			{
				final int tab = line.indexOf('\t');
				try
				{
					if (tab > 0)
					{
						final long id = Long.parseLong(line.substring(0, tab).trim());
						String rest = line.substring(tab + 1);
						final int flag = rest.lastIndexOf("\treward=");
						if (flag >= 0)
						{
							_host.testGear().reward().put(id, rest.substring(flag + 8).trim().equals("1"));
							rest = rest.substring(0, flag);
						}
						_host.testGear().before().put(id, rest);
						ColdLife.holdGear(id, true);
					}
				}
				catch (NumberFormatException e)
				{
					LOGGER.warning("LivingPopulation: skipped a damaged line of the test gear file: " + line);
				}
			}
			LOGGER.info("LivingPopulation: " + _host.testGear().before().size() + " bot(s) still wear a held test set (.testgear release to end it).");
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the test gear file: " + e.getMessage(), e);
		}
	}

	void saveTestGear()
	{
		try
		{
			final Path file = testGearFile();
			if (_host.testGear().before().isEmpty())
			{
				Files.deleteIfExists(file);
				return;
			}
			final StringBuilder sb = new StringBuilder();
			for (Map.Entry<Long, String> entry : _host.testGear().before().entrySet())
			{
				final Boolean reward = _host.testGear().reward().get(entry.getKey());
				sb.append(entry.getKey()).append('\t').append(entry.getValue());
				if (reward != null)
				{
					sb.append('\t').append(reward ? "reward=1" : "reward=0");
				}
				sb.append('\n');
			}
			final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(temp, sb.toString(), StandardCharsets.UTF_8);
			try
			{
				Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
			}
			catch (java.nio.file.AtomicMoveNotSupportedException e)
			{
				Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not write the test gear file: " + e.getMessage(), e);
		}
	}
	Path raidTimersFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-raids.txt");
	}

	Path raidStatsFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-raidstats.txt");
	}

	void loadRaidStats()
	{
		try
		{
			if ((_host.raids() != null) && Files.exists(raidStatsFile()))
			{
				_host.raids().stats().decode(Files.readString(raidStatsFile(), StandardCharsets.UTF_8));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the raid stats: " + e.getMessage(), e);
		}
	}

	void saveRaidStats()
	{
		try
		{
			if (_host.raids() != null)
			{
				Files.write(raidStatsFile(), _host.raids().stats().encode().getBytes(StandardCharsets.UTF_8));
				Files.write(raidStatsFile().resolveSibling("LivingPopulation-raidstats.json"), _host.raids().stats().toJson().getBytes(StandardCharsets.UTF_8));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the raid stats: " + e.getMessage(), e);
		}
	}

	void loadRaidTimers()
	{
		try
		{
			if ((_host.raids() != null) && Files.exists(raidTimersFile()))
			{
				_host.raids().decode(Files.readString(raidTimersFile(), StandardCharsets.UTF_8));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the raid boss timers: " + e.getMessage(), e);
		}
	}

	void saveRaidTimers()
	{
		try
		{
			if (_host.raids() != null)
			{
				Files.write(raidTimersFile(), _host.raids().encode(LivingClock.now()).getBytes(StandardCharsets.UTF_8));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the raid boss timers: " + e.getMessage(), e);
		}
	}

	Path clansFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-clans.txt");
	}

	Path clanQuestsFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-clanquests.txt");
	}

	void saveClanQuests()
	{
		try
		{
			final LivingClans clans = _host.clans();
			if (clans != null)
			{
				writeAtomic(clanQuestsFile(), clans.encodeQuests()); // a crash mid-write leaves the last good file, never a torn one
				clans.questsSaved(); // only now: a failed write is tried again with the next save
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the clan quests: " + e.getMessage(), e);
		}
	}

	Path siegesFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-sieges.txt");
	}

	void saveSieges()
	{
		try
		{
			final LivingSieges sieges = _host.sieges();
			if (sieges != null)
			{
				writeAtomic(siegesFile(), ClanRules.encodeSieges(sieges.save()) + sieges.saveHalls());
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the sieges under way: " + e.getMessage(), e);
		}
	}

	void saveClans()
	{
		try
		{
			final LivingClans clans = _host.clans();
			if (clans != null)
			{
				final ClanRules.Book book = clans.book();
				synchronized (book) // no founding slips in between the text written and the book marked saved
				{
					writeAtomic(clansFile(), book.encode());
					book.saved(); // only now: a failed save stays dirty and the next snapshot tries again
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the clan book: " + e.getMessage(), e);
		}
	}

	static void writeAtomic(Path file, String text) throws java.io.IOException
	{
		// A temp file of its own per write (same directory, so the move stays atomic): two saves at once cannot write into each other's temp. Made by a plain
		// create (the default permissions any save gets; Files.createTempFile would make it owner-only, 0600), then given the target's permissions when it
		// has some, so the move keeps them.
		final Path dir = file.toAbsolutePath().getParent();
		final Path temp = dir.resolve(file.getFileName() + "." + java.util.UUID.randomUUID() + ".tmp");
		try
		{
			Files.writeString(temp, text, StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE);
			if (Files.exists(file) && Files.getFileStore(temp).supportsFileAttributeView(java.nio.file.attribute.PosixFileAttributeView.class))
			{
				Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(file));
			}
			Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
		}
		finally
		{
			Files.deleteIfExists(temp); // gone after the move; left only by a failed write
		}
	}

	Path strifeFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-strife.txt");
	}

	void loadStrife()
	{
		try
		{
			final Path file = strifeFile();
			_host.strife(StrifeContest.decode(Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : null, _host.strifeDays(), _host.strifeScoring()));
			ColdLife.setStrifeContest(_host.strife());
			LOGGER.info("LivingPopulation: " + _host.strife().summary(LivingClock.now()));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the Seal of Strife contest: " + e.getMessage(), e);
		}
	}

	void saveStrife()
	{
		try
		{
			final Path file = strifeFile();
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			writeAtomic(file, _host.strife().encode()); // a crash mid-write never leaves a broken file (a fresh contest would forget the holder)
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the Seal of Strife contest: " + e.getMessage(), e);
		}
	}
	void saveTownStock() throws java.io.IOException
	{
		if (!_host.townStock().dirty())
		{
			return;
		}
		final StringBuilder sb = new StringBuilder("{");
		boolean firstTown = true;
		for (Map.Entry<String, Map<Integer, Long>> town : _host.townStock().totals().entrySet())
		{
			sb.append(firstTown ? "" : ",").append('"').append(town.getKey()).append("\":[");
			firstTown = false;
			boolean first = true;
			for (Map.Entry<Integer, Long> item : town.getValue().entrySet())
			{
				final ItemTemplate template = ItemData.getInstance().getTemplate(item.getKey());
				final String name = (template == null) ? String.valueOf(item.getKey()) : template.getName().replace("\\", "").replace("\"", "");
				sb.append(first ? "" : ",").append("{\"id\":").append(item.getKey()).append(",\"name\":\"").append(name).append("\",\"count\":").append(item.getValue()).append('}');
				first = false;
			}
			sb.append(']');
		}
		sb.append('}');
		Files.write(Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-townstock.json"), sb.toString().getBytes(StandardCharsets.UTF_8));
		if (_host.stockSaving())
		{
			_host.townStockDao().save(_host.townStock()); // writes only the listings that changed, and deletes the emptied ones
		}
		else
		{
			_host.townStock().clean();
		}
	}

	Path resetFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-reset.txt");
	}

	void saveResetMarker()
	{
		final StringBuilder text = new StringBuilder();
		for (long id : _host.resetBotIds())
		{
			text.append(id).append('\n');
		}
		final Path file = resetFile();
		try
		{
			final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(temp, text.toString(), StandardCharsets.UTF_8);
			Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the reset marker " + file + " (a restart before the reset is done would skip the market wipe): " + e.getMessage(), e);
		}
	}

	Path requestFile()
	{
		return Path.of(_host.config().snapshotFile()).resolveSibling("LivingPopulation-requests.json");
	}

	void readRequests()
	{
		final Path file = requestFile();
		final Path taken = file.resolveSibling(file.getFileName() + ".processing");
		if (!Files.exists(taken)) // one left by a stop between taking and reading it is read first; the new file waits for the next tick
		{
			if (!Files.exists(file))
			{
				return;
			}
			try
			{
				Files.move(file, taken, java.nio.file.StandardCopyOption.ATOMIC_MOVE); // taken whole: the monitor writing a new file at the same time starts a new one
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not take " + file + " (tried again next tick): " + e.getMessage(), e);
				return;
			}
		}
		String text;
		try
		{
			text = Files.readString(taken, StandardCharsets.UTF_8);
			Files.delete(taken);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read " + taken + ": " + e.getMessage(), e);
			return;
		}
		try
		{
			if (!(Json.parse(text) instanceof Map<?, ?> root))
			{
				return;
			}
			if (root.get("populationSize") instanceof Number size)
			{
				_host.setPopulationTarget(Math.max(0, size.intValue()));
				LOGGER.info("LivingPopulation: population size set to " + _host.populationTarget() + " from the monitor.");
			}
			// Custom bot requests before a reset in the same file: the reset then switches every design off, as it always does.
			if (root.get("custom") instanceof List<?> ops)
			{
				for (Object op : ops)
				{
					if (op instanceof Map<?, ?> request)
					{
						_host.customRequest(request);
					}
				}
			}
			if (Boolean.TRUE.equals(root.get("resetPopulation")))
			{
				_host.resetCustomBots();
				for (ColdBot bot : _host.bots())
				{
					_host.resetBotIds().add(bot.getId());
					if (_host.removals().add(bot.getId()))
					{
						bot.getDecisions().add(LivingClock.now(), null, "Marked for removal: population reset from the monitor");
					}
				}
				_host.setResetPending(true);
				saveResetMarker();
				LOGGER.info("LivingPopulation: population reset requested from the monitor; " + _host.bots().size() + " bot(s) marked for removal, the market is wiped once they are gone.");
			}
			if (root.get("remove") instanceof List<?> list)
			{
				final Map<Long, ColdBot> byId = new HashMap<>();
				for (ColdBot bot : _host.bots())
				{
					byId.put(bot.getId(), bot);
				}
				int marked = 0;
				for (Object item : list)
				{
					if ((item instanceof Map<?, ?> request) && (request.get("id") instanceof Number id))
					{
						final ColdBot bot = byId.get(id.longValue());
						if ((bot != null) && _host.isCustomBot(bot.getId()))
						{
							LOGGER.info("LivingPopulation: " + bot.getName() + " is a custom bot and is not removed from the bot list: switch its design off in Custom bots instead.");
						}
						else if ((bot != null) && bot.getName().equals(request.get("name")) && _host.removals().add(bot.getId()))
						{
							bot.getDecisions().add(LivingClock.now(), null, "Marked for removal from the monitor");
							marked++;
						}
					}
				}
				if (marked > 0)
				{
					LOGGER.info("LivingPopulation: " + marked + " bot(s) marked for removal from the monitor.");
				}
			}
			try
			{
				_host.give(root); // the monitor's Give item tool, last: it can never stop a removal or reset in the same file
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: the Give item requests in " + file + " failed: " + e.getMessage(), e);
			}
		}
		catch (Json.JsonException e)
		{
			LOGGER.warning("LivingPopulation: ignored an unreadable request file from the monitor: " + e.getMessage());
		}
	}

	void resumeReset()
	{
		final Path file = resetFile();
		if (!Files.exists(file))
		{
			return;
		}
		try
		{
			for (String line : Files.readAllLines(file, StandardCharsets.UTF_8))
			{
				final String id = line.trim();
				if (!id.isEmpty())
				{
					_host.resetBotIds().add(Long.parseLong(id));
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the reset marker " + file + "; the reset carries on with the bots still here: " + e.getMessage(), e);
		}
		for (ColdBot bot : _host.bots())
		{
			_host.resetBotIds().add(bot.getId());
			_host.removals().add(bot.getId());
		}
		_host.setResetPending(true);
		saveResetMarker();
		LOGGER.info("LivingPopulation: a population reset was under way when the server stopped; it carries on with " + _host.bots().size() + " bot(s) left to remove.");
	}
}
