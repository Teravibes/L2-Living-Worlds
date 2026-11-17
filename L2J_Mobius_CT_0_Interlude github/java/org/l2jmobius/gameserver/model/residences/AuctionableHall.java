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
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.sql.ClanHallTable;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.livingpop.HallClock;
import org.l2jmobius.gameserver.livingpop.LivingStockClock;
import org.l2jmobius.gameserver.managers.ClanHallAuctionManager;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.siege.Siege;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;

public class AuctionableHall extends ClanHall
{
	private static final int CH_RATE = 604800000;
	
	protected long _paidUntil;
	private ScheduledFuture<?> _feeTask; // the latest stock timer (real time, speed 1)
	private long _simFeeAt = HallClock.NONE; // above speed 1: the sim time the rent is next looked at (the Living Population runs the calendar, see simStep)
	private final int _grade;
	protected boolean _paid;
	final int _lease;
	/** The FeeTask that may run: an older one (the previous owner's chain) stops. */
	private volatile FeeTask _currentFee;
	
	public AuctionableHall(StatSet set)
	{
		super(set);
		_paidUntil = set.getLong("paidUntil");
		_grade = set.getInt("grade");
		_paid = set.getBoolean("paid");
		_lease = set.getInt("lease");
		if (getOwnerId() != 0)
		{
			_isFree = false;
			initialyzeTask(false);
			loadFunctions();
		}
	}
	
	/**
	 * @return if clanHall is paid or not
	 */
	public boolean getPaid()
	{
		return _paid;
	}
	
	/** Return lease */
	@Override
	public int getLease()
	{
		return _lease;
	}
	
	/** Return PaidUntil */
	@Override
	public long getPaidUntil()
	{
		return _paidUntil;
	}
	
	/** Return Grade */
	@Override
	public int getGrade()
	{
		return _grade;
	}
	
	@Override
	public void free()
	{
		super.free();
		_paidUntil = 0;
		_paid = false;
	}
	
	@Override
	public void setOwner(Clan clan)
	{
		super.setOwner(clan);
		_paidUntil = Siege.stockNow();
		initialyzeTask(true);
	}
	
	/** One rent chain per hall: the next FeeTask replaces the one waiting (a change of owner would otherwise leave two chains charging). */
	/** Stops the stock timer and its chain (the sim calendar takes the rent over). */
	private synchronized void stopFeeTask()
	{
		if (_feeTask != null)
		{
			_feeTask.cancel(false);
		}
		_currentFee = null; // a run already started stops at its chain check
	}
	
	private synchronized void scheduleFee(long delay)
	{
		if (_feeTask != null)
		{
			_feeTask.cancel(false);
		}
		
		final FeeTask task = new FeeTask();
		_currentFee = task; // set before it can run
		_feeTask = ThreadPool.schedule(task, delay);
	}
	
	/**
	 * Initialize Fee Task
	 * @param forced
	 */
	private void initialyzeTask(boolean forced)
	{
		final long currentTime = Siege.stockNow();
		if (_paidUntil > currentTime)
		{
			arm(_paidUntil - currentTime);
		}
		else if (!_paid && !forced)
		{
			if ((Siege.stockNow() + (3600000 * 24)) <= (_paidUntil + CH_RATE))
			{
				arm(3600000 * 24);
			}
			else
			{
				arm((_paidUntil + CH_RATE) - Siege.stockNow());
			}
		}
		else
		{
			arm(0);
		}
	}
	
	/** Sets the rent timer: a real task at speed 1 (as stock), the sim calendar's due time above it. */
	private void arm(long delay)
	{
		if (LivingStockClock.owns())
		{
			stopFeeTask(); // a stock timer still waiting must not charge too
			_simFeeAt = Siege.stockNow() + delay;
		}
		else
		{
			scheduleFee(delay);
		}
	}
	
	/** Living Population, above speed 1: looks at the rent when its sim time has come, and runs the functions' fees. */
	@Override
	public void simStep(long now)
	{
		super.simStep(now);
		if ((_simFeeAt != HallClock.NONE) && (now >= _simFeeAt))
		{
			_simFeeAt = HallClock.NONE;
			feeStep();
		}
	}
	
	/** Living Population, a speed change: the paid-until, the functions' dates and the pending timers move to the other clock, keeping the time left. */
	@Override
	public void switchClock(boolean toSim, long shift, long simNow)
	{
		super.switchClock(toSim, shift, simNow);
		_paidUntil = HallClock.shift(_paidUntil, toSim ? shift : -shift);
		if (toSim)
		{
			if ((_feeTask != null) && !_feeTask.isDone())
			{
				_simFeeAt = simNow + Math.max(0L, _feeTask.getDelay(TimeUnit.MILLISECONDS));
				stopFeeTask();
			}
		}
		else if (_simFeeAt != HallClock.NONE)
		{
			scheduleFee(Math.max(0L, _simFeeAt - simNow));
			_simFeeAt = HallClock.NONE;
		}
		if (getOwnerId() > 0)
		{
			updateDb(); // the database follows the clock the paid-until is on (LivingStockClock.recoverAfterCrash)
		}
	}
	
	/** Fee Task */
	protected class FeeTask implements Runnable
	{
		private final Logger LOGGER = Logger.getLogger(FeeTask.class.getName());
		
		@Override
		public void run()
		{
			if (_currentFee != this)
			{
				return; // replaced by a newer chain (new owner), or the sim calendar took the rent over: no charge, no new schedule
			}
			if (LivingStockClock.owns())
			{
				return; // above speed 1 the sim calendar runs the rent (simStep)
			}
			feeStep();
		}
	}
	
	/** The rent: what the fee task does at its time (stock), on the siege clock ({@link Siege#stockNow}). */
	private void feeStep()
	{
		final Logger logger = Logger.getLogger(FeeTask.class.getName());
		try
		{
			final long _time = Siege.stockNow();
			if (isFree())
			{
				return;
			}
			
			if (_paidUntil > _time)
			{
				arm(_paidUntil - _time);
				return;
			}
			
			final Clan clan = ClanTable.getInstance().getClan(getOwnerId());
			if (ClanTable.getInstance().getClan(getOwnerId()).getWarehouse().getAdena() >= getLease())
			{
				_paidUntil = HallClock.paidUntilAfterFee(_paidUntil, _time, CH_RATE);
				
				ClanTable.getInstance().getClan(getOwnerId()).getWarehouse().destroyItemByItemId(ItemProcessType.FEE, Inventory.ADENA_ID, getLease(), null, null);
				arm(_paidUntil - _time);
				_paid = true;
				updateDb();
			}
			else
			{
				_paid = false;
				if (_time > (_paidUntil + CH_RATE))
				{
					if (ClanHallTable.getInstance().loaded())
					{
						ClanHallAuctionManager.getInstance().initNPC(getId());
						ClanHallTable.getInstance().setFree(getId());
						clan.broadcastToOnlineMembers(new SystemMessage(SystemMessageId.THE_CLAN_HALL_FEE_IS_ONE_WEEK_OVERDUE_THEREFORE_THE_CLAN_HALL_OWNERSHIP_HAS_BEEN_REVOKED));
					}
					else
					{
						arm(3000);
					}
				}
				else
				{
					updateDb();
					final SystemMessage sm = new SystemMessage(SystemMessageId.PAYMENT_FOR_YOUR_CLAN_HALL_HAS_NOT_BEEN_MADE_PLEASE_MAKE_PAYMENT_TO_YOUR_CLAN_WAREHOUSE_BY_S1_TOMORROW);
					sm.addInt(_lease);
					clan.broadcastToOnlineMembers(sm);
					if ((_time + (3600000 * 24)) <= (_paidUntil + CH_RATE))
					{
						arm(3600000 * 24);
					}
					else
					{
						arm((_paidUntil + CH_RATE) - _time);
					}
				}
			}
		}
		catch (Exception e)
		{
			logger.log(Level.SEVERE, "", e);
		}
	}
	
	@Override
	public void updateDb()
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("UPDATE clanhall SET ownerId=?, paidUntil=?, paid=? WHERE id=?"))
		{
			ps.setInt(1, getOwnerId());
			ps.setLong(2, _paidUntil);
			ps.setInt(3, _paid ? 1 : 0);
			ps.setInt(4, getId());
			ps.execute();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "Exception: updateOwnerInDB(Pledge clan): " + e.getMessage(), e);
		}
	}
}
