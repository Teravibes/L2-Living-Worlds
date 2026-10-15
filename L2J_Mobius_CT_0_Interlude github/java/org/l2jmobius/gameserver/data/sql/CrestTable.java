/*
 * This file is part of the L2J Mobius project.
 * 
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.data.sql;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.clan.Crest;
import org.l2jmobius.gameserver.model.clan.enums.CrestType;

/**
 * Loads and saves crests from database.
 * @author NosBit
 */
public class CrestTable
{
	private static final Logger LOGGER = Logger.getLogger(CrestTable.class.getName());
	
	private final Map<Integer, Crest> _crests = new ConcurrentHashMap<>();
	private final AtomicInteger _nextId = new AtomicInteger(1);
	
	/** Project hook (bot clans): fixed crest ids live in [FIXED_CREST_BASE, FIXED_CREST_BASE + FIXED_CREST_SPAN), far above any real crest id and below 65536. */
	public static final int FIXED_CREST_BASE = 40000;
	public static final int FIXED_CREST_SPAN = 20000;
	private final Map<Integer, String> _fixedCrestKeys = new ConcurrentHashMap<>();
	private final Map<Integer, Crest> _fixedCrests = new ConcurrentHashMap<>();
	
	protected CrestTable()
	{
		load();
	}
	
	public synchronized void load()
	{
		_crests.clear();
		// Project hook (bot clans): fixed crests live only in memory, so put them back after the clear. Otherwise a
		// crest reload would drop them and the check below would strip the crest from every bot clan.
		_crests.putAll(_fixedCrests);
		final Set<Integer> crestsInUse = new HashSet<>();
		for (Clan clan : ClanTable.getInstance().getClans())
		{
			if (clan.getCrestId() != 0)
			{
				crestsInUse.add(clan.getCrestId());
			}
			
			if (clan.getCrestLargeId() != 0)
			{
				crestsInUse.add(clan.getCrestLargeId());
			}
			
			if (clan.getAllyCrestId() != 0)
			{
				crestsInUse.add(clan.getAllyCrestId());
			}
		}
		
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement statement = con.prepareStatement("SELECT `crest_id`, `data`, `type` FROM `crests` ORDER BY `crest_id` DESC");
			ResultSet rs = statement.executeQuery())
		{
			while (rs.next())
			{
				final int id = rs.getInt("crest_id");
				if (_nextId.get() <= id)
				{
					_nextId.set(id + 1);
				}
				
				// delete all unused crests except the last one we do not want to reuse
				// a crest id because client will display wrong crest if it is reused
				if (!crestsInUse.contains(id) && (id != (_nextId.get() - 1)))
				{
					removeCrest(id);
					continue;
				}
				
				final byte[] data = rs.getBytes("data");
				final CrestType crestType = CrestType.getById(rs.getInt("type"));
				if (crestType != null)
				{
					_crests.put(id, new Crest(id, data, crestType));
				}
				else
				{
					LOGGER.warning("Unknown crest type found in database. Type:" + rs.getInt("type"));
				}
			}
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "There was an error while loading crests from database:", e);
		}
		
		LOGGER.info(getClass().getSimpleName() + ": Loaded " + _crests.size() + " Crests.");
		
		for (Clan clan : ClanTable.getInstance().getClans())
		{
			if ((clan.getCrestId() != 0) && (getCrest(clan.getCrestId()) == null))
			{
				LOGGER.info("Removing non-existent crest for clan " + clan.getName() + " [" + clan.getId() + "], crestId:" + clan.getCrestId());
				clan.setCrestId(0);
				clan.changeClanCrest(0);
			}
			
			if ((clan.getCrestLargeId() != 0) && (getCrest(clan.getCrestLargeId()) == null))
			{
				LOGGER.info("Removing non-existent large crest for clan " + clan.getName() + " [" + clan.getId() + "], crestLargeId:" + clan.getCrestLargeId());
				clan.setCrestLargeId(0);
				clan.changeLargeCrest(0);
			}
			
			if ((clan.getAllyCrestId() != 0) && (getCrest(clan.getAllyCrestId()) == null))
			{
				LOGGER.info("Removing non-existent ally crest for clan " + clan.getName() + " [" + clan.getId() + "], allyCrestId:" + clan.getAllyCrestId());
				clan.setAllyCrestId(0);
				clan.changeAllyCrest(0, true);
			}
		}
	}
	
	/**
	 * @param crestId The crest id
	 * @return {@code Crest} if crest is found, {@code null} if crest was not found.
	 */
	public Crest getCrest(int crestId)
	{
		return _crests.get(crestId);
	}
	
	/**
	 * Project hook (bot clans): registers an in-memory-only crest under a STABLE id derived from {@code key}, so a bot
	 * clan's crest has the same id on every boot (nothing is written to the database, nothing accumulates, and the
	 * client never sees an id change meaning something new). Collisions between different keys probe to the next id.
	 * @param key a stable name such as {@code PLEDGE:Azure_Dragon}
	 * @param data the crest bytes
	 * @param crestType the crest type
	 * @return the registered crest
	 */
	public synchronized Crest registerFixedCrest(String key, byte[] data, CrestType crestType)
	{
		int offset = Math.floorMod(key.hashCode(), FIXED_CREST_SPAN);
		while (true)
		{
			final String owner = _fixedCrestKeys.get(FIXED_CREST_BASE + offset);
			if ((owner == null) || owner.equals(key))
			{
				break;
			}
			offset = (offset + 1) % FIXED_CREST_SPAN;
		}
		final int id = FIXED_CREST_BASE + offset;
		_fixedCrestKeys.put(id, key);
		final Crest crest = new Crest(id, data, crestType);
		_crests.put(id, crest);
		_fixedCrests.put(id, crest);
		return crest;
	}
	
	/** @return {@code true} if this id is a fixed (bot clan) crest id. */
	public boolean isFixedCrest(int crestId)
	{
		return _fixedCrestKeys.containsKey(crestId);
	}
	
	/**
	 * Project hook (bot clans): finds an already-stored crest whose bytes and type match, so a synthetic bot clan
	 * reuses its crest across reboots instead of inserting a duplicate row every boot. The crest set is tiny (a
	 * handful per clan), so the linear scan is negligible.
	 * @param data the crest bytes to match
	 * @param crestType the crest type to match
	 * @return the matching {@code Crest}, or {@code null} if none is stored yet
	 */
	public Crest findByData(byte[] data, CrestType crestType)
	{
		if (data == null)
		{
			return null;
		}
		for (Crest crest : _crests.values())
		{
			if ((crest.getType() == crestType) && java.util.Arrays.equals(crest.getData(), data))
			{
				return crest;
			}
		}
		return null;
	}

	/**
	 * Creates a {@code Crest} object and inserts it in database and cache.
	 * @param data
	 * @param crestType
	 * @return {@code Crest} on success, {@code null} on failure.
	 */
	public Crest createCrest(byte[] data, CrestType crestType)
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement statement = con.prepareStatement("INSERT INTO `crests`(`crest_id`, `data`, `type`) VALUES(?, ?, ?)"))
		{
			final Crest crest = new Crest(_nextId.getAndIncrement(), data, crestType);
			statement.setInt(1, crest.getId());
			statement.setBytes(2, crest.getData());
			statement.setInt(3, crest.getType().getId());
			statement.executeUpdate();
			_crests.put(crest.getId(), crest);
			return crest;
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "There was an error while saving crest in database:", e);
		}
		
		return null;
	}
	
	/**
	 * Removes crest from database and cache.
	 * @param crestId the id of crest to be removed.
	 */
	public void removeCrest(int crestId)
	{
		_crests.remove(crestId);
		
		// avoid removing last crest id we do not want to lose index...
		// because client will display wrong crest if it is reused
		if (crestId == (_nextId.get() - 1))
		{
			return;
		}
		
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement statement = con.prepareStatement("DELETE FROM `crests` WHERE `crest_id`=?"))
		{
			statement.setInt(1, crestId);
			statement.executeUpdate();
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "There was an error while deleting crest from database:", e);
		}
	}
	
	/**
	 * @return The next crest id.
	 */
	public int getNextId()
	{
		return _nextId.getAndIncrement();
	}
	
	public static CrestTable getInstance()
	{
		return SingletonHolder.INSTANCE;
	}
	
	private static class SingletonHolder
	{
		protected static final CrestTable INSTANCE = new CrestTable();
	}
}
