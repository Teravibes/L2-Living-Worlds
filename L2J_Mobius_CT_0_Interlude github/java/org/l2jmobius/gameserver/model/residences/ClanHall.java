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
package org.l2jmobius.gameserver.model.residences;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.livingpop.HallClock;
import org.l2jmobius.gameserver.livingpop.LivingStockClock;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Door;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.siege.Siege;
import org.l2jmobius.gameserver.model.zone.type.ClanHallZone;
import org.l2jmobius.gameserver.network.serverpackets.PledgeShowInfoUpdate;

public abstract class ClanHall
{
	protected static final Logger LOGGER = Logger.getLogger(ClanHall.class.getName());
	
	final int _clanHallId;
	private List<Door> _doors;
	private final String _name;
	private int _ownerId;
	private final String _desc;
	private final String _location;
	private ClanHallZone _zone;
	protected boolean _isFree = true;
	private final Map<Integer, ClanHallFunction> _functions;
	
	/** Clan Hall Functions */
	public static final int FUNC_TELEPORT = 1;
	public static final int FUNC_ITEM_CREATE = 2;
	public static final int FUNC_RESTORE_HP = 3;
	public static final int FUNC_RESTORE_MP = 4;
	public static final int FUNC_RESTORE_EXP = 5;
	public static final int FUNC_SUPPORT = 6;
	public static final int FUNC_DECO_FRONTPLATEFORM = 7; // Only Auctionable Halls
	public static final int FUNC_DECO_CURTAINS = 8; // Only Auctionable Halls
	
	public class ClanHallFunction
	{
		final int _type;
		private int _level;
		protected int _fee;
		protected int _tempFee;
		final long _rate;
		long _endDate;
		protected boolean _inDebt;
		private volatile ScheduledFuture<?> _task;
		private volatile boolean _cancelled;
		public boolean _cwh; // first activating clanhall function is payed from player inventory, any others from clan warehouse
		private long _simAt = HallClock.NONE; // above speed 1: the sim time the fee is due (the Living Population runs the calendar then, see simStep)
		
		public ClanHallFunction(int type, int lvl, int lease, int tempLease, long rate, long time, boolean cwh)
		{
			_type = type;
			_level = lvl;
			_fee = lease;
			_tempFee = tempLease;
			_rate = rate;
			_endDate = time;
			initializeTask(cwh);
		}
		
		/** Cancels the pending fee task, so a replaced or removed function stops being charged. */
		public void cancelTask()
		{
			_cancelled = true;
			final ScheduledFuture<?> task = _task;
			if (task != null)
			{
				task.cancel(false);
			}
		}
		
		public int getType()
		{
			return _type;
		}
		
		public int getLevel()
		{
			return _level;
		}
		
		public int getLease()
		{
			return _fee;
		}
		
		public long getRate()
		{
			return _rate;
		}
		
		public long getEndTime()
		{
			return _endDate;
		}
		
		public void setLevel(int level)
		{
			_level = level;
		}
		
		public void setLease(int lease)
		{
			_fee = lease;
		}
		
		public void setEndTime(long time)
		{
			_endDate = time;
		}
		
		private void initializeTask(boolean cwh)
		{
			if (_isFree)
			{
				return;
			}
			
			final long currentTime = Siege.stockNow();
			if (_endDate > currentTime)
			{
				arm(cwh, _endDate - currentTime);
			}
			else
			{
				arm(cwh, 0);
			}
		}
		
		/** Sets the fee timer: a real task at speed 1 (as stock), the sim calendar's due time above it. */
		private void arm(boolean cwh, long delay)
		{
			if (_cancelled)
			{
				return; // replaced or removed: never charged again
			}
			if (LivingStockClock.owns())
			{
				_cwh = cwh; // as the task's constructor sets it
				_simAt = Siege.stockNow() + delay;
			}
			else
			{
				_task = ThreadPool.schedule(new FunctionTask(cwh), delay);
			}
		}
		
		/** Living Population, above speed 1: runs the fee when its sim time has come. */
		void simStep(long now)
		{
			if ((_simAt != HallClock.NONE) && (now >= _simAt) && !_cancelled)
			{
				_simAt = HallClock.NONE;
				step();
			}
		}
		
		/**
		 * Living Population, a speed change: the end time and the pending fee move to the other clock, keeping the time left.
		 * @param toSim whether the sim clock takes over
		 * @param shift the sim clock minus real time at the switch
		 * @param simNow the sim clock
		 */
		void switchClock(boolean toSim, long shift, long simNow)
		{
			_endDate = HallClock.shift(_endDate, toSim ? shift : -shift);
			if (toSim)
			{
				if ((_task != null) && !_task.isDone())
				{
					_simAt = simNow + Math.max(0L, _task.getDelay(TimeUnit.MILLISECONDS));
					_task.cancel(false);
				}
			}
			else if (_simAt != HallClock.NONE)
			{
				if (!_cancelled)
				{
					_task = ThreadPool.schedule(new FunctionTask(_cwh), Math.max(0L, _simAt - simNow));
				}
				_simAt = HallClock.NONE;
			}
			if (!_cancelled) // a replaced or removed function is never saved back
			{
				dbSave(); // the database follows the clock the date is on (LivingStockClock.recoverAfterCrash)
			}
		}
		
		private class FunctionTask implements Runnable
		{
			public FunctionTask(boolean cwh)
			{
				_cwh = cwh;
			}
			
			@Override
			public void run()
			{
				if (LivingStockClock.owns())
				{
					return; // above speed 1 the sim calendar runs the fee (simStep)
				}
				step();
			}
		}
		
		private void step()
		{
			try
			{
				if (_isFree || _cancelled)
				{
					return;
				}
				
				if ((ClanTable.getInstance().getClan(getOwnerId()).getWarehouse().getAdena() >= _fee) || !_cwh)
				{
					final int fee = _endDate == -1 ? _tempFee : _fee;
					if (_cancelled) // replaced or removed while this run was waiting: never save it back
					{
						return;
					}
					
					setEndTime(Siege.stockNow() + _rate);
					dbSave();
					if (_cwh)
					{
						ClanTable.getInstance().getClan(getOwnerId()).getWarehouse().destroyItemByItemId(ItemProcessType.FEE, Inventory.ADENA_ID, fee, null, null);
					}
					
					if (!_cancelled)
					{
						arm(true, _rate);
					}
				}
				else if (_functions.get(_type) == ClanHallFunction.this) // never the function that replaced this one
				{
					removeFunction(_type);
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.SEVERE, "", e);
			}
		}
		
		public void dbSave()
		{
			try (Connection con = DatabaseFactory.getConnection();
				PreparedStatement ps = con.prepareStatement("REPLACE INTO clanhall_functions (hall_id, type, lvl, lease, rate, endTime) VALUES (?,?,?,?,?,?)"))
			{
				ps.setInt(1, _clanHallId);
				ps.setInt(2, _type);
				ps.setInt(3, _level);
				ps.setInt(4, _fee);
				ps.setLong(5, _rate);
				ps.setLong(6, _endDate);
				ps.execute();
			}
			catch (Exception e)
			{
				LOGGER.log(Level.SEVERE, "Exception: ClanHall.updateFunctions(int type, int lvl, int lease, long rate, long time, boolean addNew): " + e.getMessage(), e);
			}
		}
	}
	
	public ClanHall(StatSet set)
	{
		_clanHallId = set.getInt("id");
		_name = set.getString("name");
		_ownerId = set.getInt("ownerId");
		_desc = set.getString("desc");
		_location = set.getString("location");
		_functions = new ConcurrentHashMap<>();
		if (_ownerId <= 0)
		{
			return;
		}
		
		final Clan clan = ClanTable.getInstance().getClan(_ownerId);
		if (clan != null)
		{
			clan.setHideoutId(_clanHallId);
		}
		else
		{
			free();
		}
	}
	
	/**
	 * @return Id Of Clan hall
	 */
	public int getId()
	{
		return _clanHallId;
	}
	
	/**
	 * @return the Clan Hall name.
	 */
	public String getName()
	{
		return _name;
	}
	
	/**
	 * @return OwnerId
	 */
	public int getOwnerId()
	{
		return _ownerId;
	}
	
	/**
	 * @return Desc
	 */
	public String getDesc()
	{
		return _desc;
	}
	
	/**
	 * @return Location
	 */
	public String getLocation()
	{
		return _location;
	}
	
	/**
	 * @return all Door
	 */
	public List<Door> getDoors()
	{
		if (_doors == null)
		{
			_doors = new ArrayList<>();
		}
		
		return _doors;
	}
	
	/**
	 * @param doorId
	 * @return Door
	 */
	public Door getDoor(int doorId)
	{
		if (doorId <= 0)
		{
			return null;
		}
		
		for (Door door : getDoors())
		{
			if (door.getId() == doorId)
			{
				return door;
			}
		}
		
		return null;
	}
	
	/**
	 * @param type
	 * @return function with id
	 */
	public ClanHallFunction getFunction(int type)
	{
		return _functions.get(type);
	}
	
	/**
	 * Sets this clan halls zone
	 * @param zone
	 */
	public void setZone(ClanHallZone zone)
	{
		_zone = zone;
	}
	
	/**
	 * @param x
	 * @param y
	 * @param z
	 * @return true if object is inside the zone
	 */
	public boolean checkIfInZone(int x, int y, int z)
	{
		return _zone.isInsideZone(x, y, z);
	}
	
	/**
	 * @return the zone of this clan hall
	 */
	public ClanHallZone getZone()
	{
		return _zone;
	}
	
	/** Living Population, above speed 1: runs the functions' fees whose sim time has come. */
	public void simStep(long now)
	{
		for (ClanHallFunction function : _functions.values())
		{
			function.simStep(now);
		}
	}
	
	/** Living Population, a speed change: the functions' dates and timers move to the other clock (see ClanHallFunction.switchClock). */
	public void switchClock(boolean toSim, long shift, long simNow)
	{
		for (ClanHallFunction function : _functions.values())
		{
			function.switchClock(toSim, shift, simNow);
		}
	}
	
	/** Free this clan hall */
	public void free()
	{
		_ownerId = 0;
		_isFree = true;
		for (Integer fc : _functions.keySet())
		{
			removeFunction(fc);
		}
		
		_functions.clear();
		updateDb();
	}
	
	/**
	 * Set owner if clan hall is free
	 * @param clan
	 */
	public void setOwner(Clan clan)
	{
		// Verify that this ClanHall is Free and Clan isn't null
		if ((_ownerId > 0) || (clan == null))
		{
			return;
		}
		
		_ownerId = clan.getId();
		_isFree = false;
		clan.setHideoutId(_clanHallId);
		
		// Announce to Online member new ClanHall
		clan.broadcastToOnlineMembers(new PledgeShowInfoUpdate(clan));
		updateDb();
	}
	
	/**
	 * Open or Close Door
	 * @param player
	 * @param doorId
	 * @param open
	 */
	public void openCloseDoor(Player player, int doorId, boolean open)
	{
		if ((player != null) && (player.getClanId() == _ownerId))
		{
			openCloseDoor(doorId, open);
		}
	}
	
	public void openCloseDoor(int doorId, boolean open)
	{
		openCloseDoor(getDoor(doorId), open);
	}
	
	public void openCloseDoor(Door door, boolean open)
	{
		if (door != null)
		{
			if (open)
			{
				door.openMe();
			}
			else
			{
				door.closeMe();
			}
		}
	}
	
	public void openCloseDoors(Player player, boolean open)
	{
		if ((player != null) && (player.getClanId() == _ownerId))
		{
			openCloseDoors(open);
		}
	}
	
	public void openCloseDoors(boolean open)
	{
		for (Door door : getDoors())
		{
			if (door != null)
			{
				if (open)
				{
					door.openMe();
				}
				else
				{
					door.closeMe();
				}
			}
		}
	}
	
	/** Banish Foreigner */
	public void banishForeigners()
	{
		if (_zone != null)
		{
			_zone.banishForeigners(_ownerId);
		}
		else
		{
			LOGGER.log(Level.WARNING, getClass().getSimpleName() + ": Zone is null for clan hall: " + _clanHallId + " " + _name);
		}
	}
	
	/** Load All Functions */
	protected void loadFunctions()
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT * FROM clanhall_functions WHERE hall_id = ?"))
		{
			ps.setInt(1, _clanHallId);
			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					_functions.put(rs.getInt("type"), new ClanHallFunction(rs.getInt("type"), rs.getInt("lvl"), rs.getInt("lease"), 0, rs.getLong("rate"), rs.getLong("endTime"), true));
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.SEVERE, "Exception: ClanHall.loadFunctions(): " + e.getMessage(), e);
		}
	}
	
	/**
	 * Remove function In List and in DB
	 * @param functionType
	 */
	public void removeFunction(int functionType)
	{
		final ClanHallFunction removed = _functions.remove(functionType);
		if (removed != null)
		{
			removed.cancelTask();
		}
		
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("DELETE FROM clanhall_functions WHERE hall_id=? AND type=?"))
		{
			ps.setInt(1, _clanHallId);
			ps.setInt(2, functionType);
			ps.execute();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.SEVERE, "Exception: ClanHall.removeFunctions(int functionType): " + e.getMessage(), e);
		}
	}
	
	public boolean updateFunctions(Player player, int type, int level, int lease, long rate, boolean addNew)
	{
		if ((player == null) || ((lease > 0) && !player.destroyItemByItemId(null, Inventory.ADENA_ID, lease, null, true)))
		{
			return false;
		}
		
		applyFunction(type, level, lease, rate, addNew);
		return true;
	}
	
	/**
	 * The same as {@link #updateFunctions(Player, int, int, int, long, boolean)} for a clan with no player at hand (a cold bot clan): the lease comes
	 * from the clan warehouse instead of the player's bag.
	 * @param clan the owning clan
	 * @return whether the clan could pay
	 */
	public boolean updateFunctions(Clan clan, int type, int level, int lease, long rate, boolean addNew)
	{
		if ((clan == null) || (clan.getId() != _ownerId) || ((lease > 0) && ((clan.getWarehouse().getAdena() < lease) || (clan.getWarehouse().destroyItemByItemId(ItemProcessType.FEE, Inventory.ADENA_ID, lease, null, null) == null))))
		{
			return false;
		}
		
		applyFunction(type, level, lease, rate, addNew);
		return true;
	}
	
	private void applyFunction(int type, int level, int lease, long rate, boolean addNew)
	{
		final ClanHallFunction function = _functions.get(type); // may be gone meanwhile (the fee task removed it): then it is added anew
		if (addNew || ((function == null) && ((level != 0) || (lease != 0))))
		{
			final ClanHallFunction replaced = _functions.put(type, new ClanHallFunction(type, level, lease, 0, rate, 0, false));
			if (replaced != null)
			{
				replaced.cancelTask();
			}
		}
		else if ((level == 0) && (lease == 0))
		{
			removeFunction(type);
		}
		else if ((lease - function.getLease()) > 0)
		{
			final ClanHallFunction replaced = _functions.put(type, new ClanHallFunction(type, level, lease, 0, rate, -1, false));
			if (replaced != null)
			{
				replaced.cancelTask();
			}
		}
		else
		{
			function.setLease(lease);
			function.setLevel(level);
			function.dbSave();
		}
	}
	
	public int getGrade()
	{
		return 0;
	}
	
	public long getPaidUntil()
	{
		return 0;
	}
	
	public int getLease()
	{
		return 0;
	}
	
	public boolean isSiegableHall()
	{
		return false;
	}
	
	public boolean isFree()
	{
		return _isFree;
	}
	
	public abstract void updateDb();
}
