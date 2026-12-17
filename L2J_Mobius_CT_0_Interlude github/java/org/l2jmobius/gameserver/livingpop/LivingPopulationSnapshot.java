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
import java.util.logging.Level;
import java.util.logging.Logger;

/** Snapshot ordering and its original failure boundaries. Called on the existing resolver. */
final class LivingPopulationSnapshot
{
	interface Host
	{
		void saveClock();
		void sweepTownStock() throws Exception;
		void overflowTownStock() throws Exception;
		void checkRequests() throws Exception;
		void expireGearOrders() throws Exception;
		void timedWork() throws Exception;
		void syncShopkeepers() throws Exception;
		void saveTownStock() throws Exception;
		void saveMarket() throws Exception;
		void saveShotDemand() throws Exception;
		void saveBusyHours() throws Exception;
		String render() throws Exception;
		void writeStatus(String json) throws IOException;
		void saveWorldState() throws Exception;
	}
	private final Host _host;
	private final Logger LOGGER;
	LivingPopulationSnapshot(Host host, Logger logger) { _host = host; LOGGER = logger; }
	void writeSnapshot()
	{
		_host.saveClock();
		try
		{
			String json = _host.render();
			try { _host.writeStatus(json); }
			catch (IOException e) { LOGGER.warning("LivingPopulation: status file not written (another program may have it open): " + e.getMessage()); }
			if (LivingClock.speed() <= 1) // above 1 these run by sim time, once per resolver tick (Manager.simTickWork)
			{
				_host.sweepTownStock();
				_host.overflowTownStock();
				_host.checkRequests();
				_host.expireGearOrders();
				_host.timedWork(); // buy orders (expiry and refunds), the market review and the Seal of Strife: at 1x only from here (FPC-696)
			}
			_host.syncShopkeepers();
			_host.saveTownStock();
			_host.saveMarket();
			_host.saveShotDemand();
			_host.saveBusyHours();
			_host.saveWorldState();
		}
		catch (Exception e) { LOGGER.log(Level.WARNING, "LivingPopulation: snapshot write failed: " + e.getMessage(), e); }
	}
}
