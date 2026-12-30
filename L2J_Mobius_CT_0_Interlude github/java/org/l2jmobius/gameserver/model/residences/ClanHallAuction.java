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

import static org.l2jmobius.gameserver.model.itemcontainer.Inventory.ADENA_ID;
import static org.l2jmobius.gameserver.model.itemcontainer.Inventory.MAX_ADENA;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Calendar;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.sql.ClanHallTable;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.livingpop.HallClock;
import org.l2jmobius.gameserver.livingpop.LivingStockClock;
import org.l2jmobius.gameserver.managers.ClanHallAuctionManager;
import org.l2jmobius.gameserver.managers.GlobalVariablesManager;
import org.l2jmobius.gameserver.managers.IdManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.itemcontainer.ItemContainer;
import org.l2jmobius.gameserver.model.siege.Siege;
import org.l2jmobius.gameserver.network.SystemMessageId;

public class ClanHallAuction
{
	protected static final Logger LOGGER = Logger.getLogger(ClanHallAuction.class.getName());
	private static final String RELIST_KEY = "CLAN_HALL_AUCTION_CANCELLED_";
	private static final long RELIST_WAIT = 7 * 24 * 3600000L;
	private int _id = 0;
	private long _endDate;
	private long _duration;
	/** The scheduled end; kept so a cancelled or deleted auction does not end later. */
	private ScheduledFuture<?> _endTask;
	/** Set when the auction is deleted or ended: nothing may end, bid or cancel it any more. */
	private volatile boolean _closed = false;
	private int _highestBidderId = 0;
	private String _highestBidderName = "";
	private int _highestBidderMaxBid = 0;
	private int _itemId = 0;
	private String _itemName = "";
	private int _itemObjectId = 0;
	private final int _itemQuantity = 0;
	private String _itemType = "";
	private int _sellerId = 0;
	private String _sellerClanName = "";
	private String _sellerName = "";
	private int _currentBid = 0;
	private int _startingBid = 0;
	
	private final Map<Integer, Bidder> _bidders = new ConcurrentHashMap<>();
	
	private static final String[] ItemTypeName =
	{
		"ClanHall"
	};
	
	public static class Bidder
	{
		private final String _name; // TODO replace with objId
		private final String _clanName;
		private int _bid;
		private final Calendar _timeBid;
		
		public Bidder(String name, String clanName, int bid, long timeBid)
		{
			_name = name;
			_clanName = clanName;
			_bid = bid;
			_timeBid = Calendar.getInstance();
			_timeBid.setTimeInMillis(timeBid);
		}
		
		public String getName()
		{
			return _name;
		}
		
		public String getClanName()
		{
			return _clanName;
		}
		
		public int getBid()
		{
			return _bid;
		}
		
		public Calendar getTimeBid()
		{
			return _timeBid;
		}
		
		public void setTimeBid(long timeBid)
		{
			_timeBid.setTimeInMillis(timeBid);
		}
		
		public void setBid(int bid)
		{
			_bid = bid;
		}
	}
	
	/** Task Sheduler for endAuction */
	public class AutoEndTask implements Runnable
	{
		@Override
		public void run()
		{
			if (LivingStockClock.owns())
			{
				return; // above speed 1 the sim calendar ends the auction (simStep)
			}
			try
			{
				endAuction();
			}
			catch (Exception e)
			{
				LOGGER.log(Level.SEVERE, "", e);
			}
		}
	}
	
	/**
	 * Constructor
	 * @param auctionId
	 */
	public ClanHallAuction(int auctionId)
	{
		_id = auctionId;
		load(); // the end task is started by startEndTask() once the manager has listed the auction
	}
	
	public ClanHallAuction(int itemId, Clan clan, long delay, int bid, String name)
	{
		_id = itemId;
		_duration = delay;
		_endDate = Siege.stockNow() + delay;
		_itemId = itemId;
		_itemName = name;
		_itemType = "ClanHall";
		_sellerId = clan.getLeaderId();
		_sellerName = clan.getLeaderName();
		_sellerClanName = clan.getName();
		_startingBid = bid;
	}
	
	/** Load auctions */
	private void load()
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("Select * from auction where id = ?"))
		{
			ps.setInt(1, _id);
			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					_currentBid = rs.getInt("currentBid");
					_endDate = rs.getLong("endDate");
					_itemId = rs.getInt("itemId");
					_itemName = rs.getString("itemName");
					_itemObjectId = rs.getInt("itemObjectId");
					_itemType = rs.getString("itemType");
					_sellerId = rs.getInt("sellerId");
					_sellerClanName = rs.getString("sellerClanName");
					_sellerName = rs.getString("sellerName");
					_startingBid = rs.getInt("startingBid");
				}
			}
			
			loadBid();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "Exception: Auction.load(): " + e.getMessage(), e);
		}
	}
	
	/** Load bidders **/
	private void loadBid()
	{
		_highestBidderId = 0;
		_highestBidderName = "";
		_highestBidderMaxBid = 0;
		
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT bidderId, bidderName, maxBid, clan_name, time_bid FROM auction_bid WHERE auctionId = ? ORDER BY maxBid DESC"))
		{
			ps.setInt(1, _id);
			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					if (rs.isFirst())
					{
						_highestBidderId = rs.getInt("bidderId");
						_highestBidderName = rs.getString("bidderName");
						_highestBidderMaxBid = rs.getInt("maxBid");
					}
					
					_bidders.put(rs.getInt("bidderId"), new Bidder(rs.getString("bidderName"), rs.getString("clan_name"), rs.getInt("maxBid"), rs.getLong("time_bid")));
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "Exception: Auction.loadBid(): " + e.getMessage(), e);
		}
	}
	
	/** Task Manage */
	public synchronized void startEndTask()
	{
		if (_endTask != null)
		{
			_endTask.cancel(false);
		}
		
		final long currentTime = Siege.stockNow();
		long taskDelay = 0;
		if (_endDate <= currentTime)
		{
			if ((_sellerId == 0) && (_highestBidderId == 0)) // an overdue NPC auction without bids gets a new week; any other that ran out keeps its date and ends at once
			{
				_endDate = currentTime + (7 * 24 * 3600000);
				saveAuctionDate();
			}
		}
		else
		{
			taskDelay = _endDate - currentTime;
		}
		
		if (LivingStockClock.owns())
		{
			return; // the sim calendar ends the auction at its end date (simStep)
		}
		_endTask = ThreadPool.schedule(new AutoEndTask(), taskDelay);
	}
	
	/** Living Population, above speed 1: ends the auction when its end date has come on the sim clock, as the stock timer does on the real one. */
	public void simStep(long now)
	{
		if (now >= _endDate)
		{
			endAuction();
		}
	}
	
	/**
	 * Living Population, a speed change: the end date moves to the other clock keeping the time left, and the stock timer is stopped or set again.
	 * @param toSim whether the sim clock takes over
	 * @param shift the sim clock minus real time at the switch
	 */
	public void switchClock(boolean toSim, long shift)
	{
		_endDate = HallClock.shift(_endDate, toSim ? shift : -shift);
		if (toSim)
		{
			if (_endTask != null)
			{
				_endTask.cancel(false);
			}
		}
		else if (!_closed) // a closed auction ends no more (close)
		{
			_endTask = ThreadPool.schedule(new AutoEndTask(), Math.max(0L, _endDate - System.currentTimeMillis()));
		}
		saveAuctionDate();
	}
	
	/** Stops the auction for good: its end task is cancelled and no end, bid or cancel runs on it afterwards. */
	public synchronized void close()
	{
		_closed = true;
		if (_endTask != null)
		{
			_endTask.cancel(false);
		}
	}
	
	public static String getItemTypeName(AuctionItemType value)
	{
		return ItemTypeName[value.ordinal()];
	}
	
	/** Save Auction Data End */
	private void saveAuctionDate()
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("Update auction set endDate = ? where id = ?"))
		{
			ps.setLong(1, _endDate);
			ps.setInt(2, _id);
			ps.execute();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.SEVERE, "Exception: saveAuctionDate(): " + e.getMessage(), e);
		}
	}
	
	/**
	 * Set a bid
	 * @param bidder
	 * @param bid
	 */
	public synchronized void setBid(Player bidder, int bid)
	{
		if (_closed)
		{
			bidder.sendMessage("Invalid auction");
			return;
		}
		
		final int requiredAdena = bid - ownBid(bidder.getClan());
		if ((((_highestBidderId > 0) && (bid > _highestBidderMaxBid)) || ((_highestBidderId == 0) && (bid >= _startingBid))) && takeItem(bidder, requiredAdena))
		{
			if (updateInDB(bidder.getClan(), bidder.getName(), bid))
			{
				bidder.sendPacket(SystemMessageId.YOU_HAVE_BID_IN_A_CLAN_HALL_AUCTION);
				bidder.getClan().setAuctionBiddedAt(_id, true);
			}
			else
			{
				returnItem(bidder.getClan().getName(), requiredAdena, false); // the bid was not written: the adena taken goes back
				bidder.sendMessage("Invalid bid!");
			}
			return;
		}
		
		if ((bid < _startingBid) || (bid <= _highestBidderMaxBid))
		{
			bidder.sendPacket(SystemMessageId.YOUR_BID_PRICE_MUST_BE_HIGHER_THAN_THE_MINIMUM_PRICE_THAT_CAN_BE_BID);
		}
	}
	
	/**
	 * @param clan a clan
	 * @return what this clan has already paid into this auction (its row's bid, 0 for none): a new bid only costs the difference
	 */
	private int ownBid(Clan clan)
	{
		final Bidder own = _bidders.get(clan.getId());
		return (own == null) ? 0 : own.getBid();
	}
	
	/**
	 * Set a bid for a clan that has no player at hand (a cold bot clan): the same bid rules, the same adena taken from the clan warehouse and
	 * the same rows as {@link #setBid(Player, int)}, without the packets. The clan's own level and leader checks are the caller's (the Auctioneer's).
	 * @param clan the bidding clan
	 * @param bid the bid
	 * @return whether the bid was taken
	 */
	public synchronized boolean setBid(Clan clan, int bid)
	{
		if (_closed)
		{
			return false;
		}
		
		final int requiredAdena = bid - ownBid(clan);
		if ((!((_highestBidderId > 0) && (bid > _highestBidderMaxBid)) && !((_highestBidderId == 0) && (bid >= _startingBid))) || (clan.getWarehouse().getAdena() < requiredAdena))
		{
			return false;
		}
		
		if (clan.getWarehouse().destroyItemByItemId(ItemProcessType.BUY, ADENA_ID, requiredAdena, null, null) == null)
		{
			return false; // the adena left the warehouse meanwhile (a member withdrew it): no bid without the payment
		}
		
		if (!updateInDB(clan, clan.getLeaderName(), bid))
		{
			returnItem(clan.getName(), requiredAdena, false); // the bid was not written: the adena taken goes back
			return false;
		}
		
		clan.setAuctionBiddedAt(_id, true);
		return true;
	}
	
	/**
	 * Returns the item to the clan warehouse.
	 * @param clanName the clan name
	 * @param quantity the Adena value
	 * @param penalty if {@code true} fees are applied
	 */
	private void returnItem(String clanName, int quantity, boolean penalty)
	{
		int amount = quantity;
		if (penalty)
		{
			amount *= 0.9; // take 10% tax fee if needed
		}
		
		final Clan clan = ClanTable.getInstance().getClanByName(clanName);
		if (clan == null)
		{
			LOGGER.warning("Clan " + clanName + " doesn't exist!");
			return;
		}
		
		final ItemContainer cwh = clan.getWarehouse();
		if (cwh == null)
		{
			LOGGER.warning("There has been a problem with " + clanName + "'s clan warehouse!");
			return;
		}
		
		// avoid overflow on return
		final int limit = MAX_ADENA - cwh.getAdena();
		amount = Math.min(amount, limit);
		cwh.addItem(ItemProcessType.REFUND, ADENA_ID, amount, null, null);
	}
	
	/**
	 * Take Item in WHC
	 * @param bidder
	 * @param quantity
	 * @return
	 */
	private boolean takeItem(Player bidder, int quantity)
	{
		if ((bidder.getClan() != null) && (bidder.getClan().getWarehouse().getAdena() >= quantity) && (bidder.getClan().getWarehouse().destroyItemByItemId(ItemProcessType.BUY, ADENA_ID, quantity, bidder, bidder) != null))
		{
			return true;
		}
		
		bidder.sendPacket(SystemMessageId.THERE_IS_NOT_ENOUGH_ADENA_IN_THE_CLAN_HALL_WAREHOUSE);
		return false;
	}
	
	/**
	 * Update auction in DB
	 * @param clan the bidding clan
	 * @param bidderName the name stored for a new bid row
	 * @param bid
	 * @return whether the bid was written
	 */
	private boolean updateInDB(Clan clan, String bidderName, int bid)
	{
		try (Connection con = DatabaseFactory.getConnection())
		{
			if (_bidders.get(clan.getId()) != null)
			{
				try (PreparedStatement ps = con.prepareStatement("UPDATE auction_bid SET bidderId=?, bidderName=?, maxBid=?, time_bid=? WHERE auctionId=? AND bidderId=?"))
				{
					ps.setInt(1, clan.getId());
					ps.setString(2, clan.getLeaderName());
					ps.setInt(3, bid);
					ps.setLong(4, Siege.stockNow());
					ps.setInt(5, _id);
					ps.setInt(6, clan.getId());
					ps.execute();
				}
			}
			else
			{
				try (PreparedStatement ps = con.prepareStatement("INSERT INTO auction_bid (id, auctionId, bidderId, bidderName, maxBid, clan_name, time_bid) VALUES (?, ?, ?, ?, ?, ?, ?)"))
				{
					ps.setInt(1, IdManager.getInstance().getNextId());
					ps.setInt(2, _id);
					ps.setInt(3, clan.getId());
					ps.setString(4, bidderName);
					ps.setInt(5, bid);
					ps.setString(6, clan.getName());
					ps.setLong(7, Siege.stockNow());
					ps.execute();
				}
				
				if (World.getInstance().getPlayer(_highestBidderName) != null)
				{
					World.getInstance().getPlayer(_highestBidderName).sendMessage("You have been out bidded");
				}
			}
			
			final long currentTime = Siege.stockNow();
			_highestBidderId = clan.getId();
			_highestBidderMaxBid = bid;
			_highestBidderName = clan.getLeaderName();
			if (_bidders.get(_highestBidderId) == null)
			{
				_bidders.put(_highestBidderId, new Bidder(_highestBidderName, clan.getName(), bid, currentTime));
			}
			else
			{
				_bidders.get(_highestBidderId).setBid(bid);
				_bidders.get(_highestBidderId).setTimeBid(currentTime);
			}
			
			return true;
		}
		catch (Exception e)
		{
			LOGGER.log(Level.SEVERE, "Exception: Auction.updateInDB(Player bidder, int bid): " + e.getMessage(), e);
			return false;
		}
	}
	
	/** Remove bids */
	private void removeBids()
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("DELETE FROM auction_bid WHERE auctionId=?"))
		{
			ps.setInt(1, _id);
			ps.execute();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.SEVERE, "Exception: Auction.deleteFromDB(): " + e.getMessage(), e);
		}
		
		for (Bidder b : _bidders.values())
		{
			if (ClanTable.getInstance().getClanByName(b.getClanName()).getHideoutId() == 0)
			{
				returnItem(b.getClanName(), b.getBid(), true); // 10 % tax
			}
			else if (World.getInstance().getPlayer(b.getName()) != null)
			{
				World.getInstance().getPlayer(b.getName()).sendMessage("Congratulation you have won ClanHall!");
			}
			
			ClanTable.getInstance().getClanByName(b.getClanName()).setAuctionBiddedAt(0, true);
		}
		
		_bidders.clear();
	}
	
	/** Remove auctions */
	public void deleteAuctionFromDB()
	{
		close();
		ClanHallAuctionManager.getInstance().getAuctions().remove(this);
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("DELETE FROM auction WHERE itemId=?"))
		{
			ps.setInt(1, _itemId);
			ps.execute();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.SEVERE, "Exception: Auction.deleteFromDB(): " + e.getMessage(), e);
		}
	}
	
	/** End of auction */
	public synchronized void endAuction()
	{
		if (_closed)
		{
			return; // cancelled, deleted or already ended
		}
		
		if (ClanHallTable.getInstance().loaded())
		{
			dropGoneBidders();
			if ((_highestBidderId == 0) && (_sellerId == 0))
			{
				startEndTask();
				return;
			}
			
			if ((_highestBidderId == 0) && (_sellerId > 0))
			{
				/**
				 * If seller haven't sell ClanHall, auction removed, THIS MUST BE CONFIRMED
				 */
				deleteAuctionFromDB(); // the row goes too, or it reloads at every restart and blocks a new listing
				if (ClanHallTable.getInstance().isFree(_itemId))
				{
					ClanHallAuctionManager.getInstance().initNPC(_itemId); // the hall was freed while listed (rent default): the NPC auction takes it over
				}
				
				return;
			}
			
			if (_sellerId > 0)
			{
				returnItem(_sellerClanName, _highestBidderMaxBid, true);
				returnItem(_sellerClanName, ClanHallTable.getInstance().getAuctionableHallById(_itemId).getLease(), false);
			}
			
			deleteAuctionFromDB();
			final Clan clan = ClanTable.getInstance().getClanByName(_bidders.get(_highestBidderId).getClanName());
			_bidders.remove(_highestBidderId);
			clan.setAuctionBiddedAt(0, true);
			removeBids();
			ClanHallTable.getInstance().setOwner(_itemId, clan);
		}
		else
		{
			/** Task waiting ClanHallManager is loaded every 3s */
			_endTask = ThreadPool.schedule(new AutoEndTask(), 3000);
		}
	}
	
	/**
	 * A bid of a clan that no longer exists (disbanded, or a living clan removed with the population) is dropped before the auction ends,
	 * and the highest bid is taken again from the bids left. Without this the end of the auction stopped on the missing clan.
	 */
	private void dropGoneBidders()
	{
		boolean dropped = false;
		for (Map.Entry<Integer, Bidder> e : _bidders.entrySet())
		{
			if (ClanTable.getInstance().getClanByName(e.getValue().getClanName()) != null)
			{
				continue;
			}
			LOGGER.warning("Auction " + _id + " (" + _itemName + "): bid of clan " + e.getValue().getClanName() + " dropped, the clan no longer exists.");
			try (Connection con = DatabaseFactory.getConnection();
				PreparedStatement ps = con.prepareStatement("DELETE FROM auction_bid WHERE auctionId=? AND bidderId=?"))
			{
				ps.setInt(1, _id);
				ps.setInt(2, e.getKey());
				ps.execute();
			}
			catch (Exception ex)
			{
				LOGGER.log(Level.WARNING, "Exception: Auction.dropGoneBidders(): " + ex.getMessage(), ex);
			}
			_bidders.remove(e.getKey());
			dropped = true;
		}
		if (!dropped)
		{
			return;
		}
		_highestBidderId = 0;
		_highestBidderName = "";
		_highestBidderMaxBid = 0;
		for (Map.Entry<Integer, Bidder> e : _bidders.entrySet())
		{
			final Bidder b = e.getValue();
			if ((_highestBidderId == 0) || (b.getBid() > _highestBidderMaxBid) || ((b.getBid() == _highestBidderMaxBid) && b.getTimeBid().before(_bidders.get(_highestBidderId).getTimeBid())))
			{
				_highestBidderId = e.getKey();
				_highestBidderName = b.getName();
				_highestBidderMaxBid = b.getBid();
			}
		}
	}
	
	/**
	 * Cancel bid
	 * @param bidder
	 */
	public synchronized void cancelBid(int bidder)
	{
		if (_closed || (_bidders.get(bidder) == null))
		{
			return;
		}
		
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("DELETE FROM auction_bid WHERE auctionId=? AND bidderId=?"))
		{
			ps.setInt(1, _id);
			ps.setInt(2, bidder);
			ps.execute();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.SEVERE, "Exception: Auction.cancelBid(String bidder): " + e.getMessage(), e);
		}
		
		returnItem(_bidders.get(bidder).getClanName(), _bidders.get(bidder).getBid(), true);
		ClanTable.getInstance().getClanByName(_bidders.get(bidder).getClanName()).setAuctionBiddedAt(0, true);
		_bidders.clear();
		loadBid();
	}
	
	/** Cancel auction */
	public synchronized void cancelAuction()
	{
		if (_closed)
		{
			return;
		}
		
		final Clan seller = ClanTable.getInstance().getClanByName(_sellerClanName);
		if (seller != null)
		{
			// AgitSale1.htm: no new listing for seven days. Kept in the global variables and written at once (this row only), so a crash keeps it too.
			final long until = System.currentTimeMillis() + RELIST_WAIT;
			GlobalVariablesManager.getInstance().set(RELIST_KEY + seller.getId(), until);
			try (Connection con = DatabaseFactory.getConnection();
				PreparedStatement ps = con.prepareStatement("REPLACE INTO global_variables (var, value) VALUES (?, ?)"))
			{
				ps.setString(1, RELIST_KEY + seller.getId());
				ps.setString(2, String.valueOf(until));
				ps.execute();
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "Exception: Auction.cancelAuction(): " + e.getMessage(), e);
			}
		}
		
		removeAuction();
	}
	
	/** Removes the auction and refunds its bidders (90%), with no wait for the seller: a cancel by the seller adds the wait first. */
	public synchronized void removeAuction()
	{
		if (_closed)
		{
			return;
		}
		
		deleteAuctionFromDB();
		removeBids();
	}
	
	/**
	 * @param clan the clan
	 * @return the milliseconds left before the clan may list a hall again (0 when it may)
	 */
	public static long relistWait(Clan clan)
	{
		return Math.max(0, GlobalVariablesManager.getInstance().getLong(RELIST_KEY + clan.getId(), 0) - System.currentTimeMillis());
	}
	
	/**
	 * Confirm an auction: the hall's lease is taken from the seller clan's warehouse as the deposit (AgitSale1.htm), and returned in endAuction when the
	 * auction is completed with a bid; a cancelled auction or one without bids keeps it.
	 * @param player the player who confirms (told why when the auction is not listed)
	 * @return whether the auction was listed
	 */
	public synchronized boolean confirmAuction(Player player)
	{
		final Clan seller = ClanTable.getInstance().getClanByName(_sellerClanName);
		final AuctionableHall hall = ClanHallTable.getInstance().getAuctionableHallById(_itemId);
		if ((seller == null) || (hall == null))
		{
			player.sendMessage("Invalid auction");
			return false;
		}
		
		final int deposit = hall.getLease();
		if ((seller.getWarehouse().getAdena() < deposit) || (seller.getWarehouse().destroyItemByItemId(ItemProcessType.FEE, ADENA_ID, deposit, null, null) == null))
		{
			player.sendPacket(SystemMessageId.THERE_IS_NOT_ENOUGH_ADENA_IN_THE_CLAN_HALL_WAREHOUSE);
			return false;
		}
		
		_endDate = Siege.stockNow() + _duration; // the days count from the confirmation, not from the "auction" page
		
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("INSERT INTO auction (id, sellerId, sellerName, sellerClanName, itemType, itemId, itemObjectId, itemName, itemQuantity, startingBid, currentBid, endDate) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)"))
		{
			ps.setInt(1, _id);
			ps.setInt(2, _sellerId);
			ps.setString(3, _sellerName);
			ps.setString(4, _sellerClanName);
			ps.setString(5, _itemType);
			ps.setInt(6, _itemId);
			ps.setInt(7, _itemObjectId);
			ps.setString(8, _itemName);
			ps.setInt(9, _itemQuantity);
			ps.setInt(10, _startingBid);
			ps.setInt(11, _currentBid);
			ps.setLong(12, _endDate);
			ps.execute();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.SEVERE, "Exception: Auction.confirmAuction(): " + e.getMessage(), e);
			returnItem(_sellerClanName, deposit, false); // the auction was not written: the deposit goes back
			player.sendMessage("Invalid auction");
			return false;
		}
		
		ClanHallAuctionManager.getInstance().getAuctions().add(this);
		startEndTask(); // the end is scheduled like a loaded auction's
		return true;
	}
	
	/**
	 * Get var auction
	 * @return
	 */
	public int getId()
	{
		return _id;
	}
	
	public long getCurrentBid()
	{
		return _currentBid;
	}
	
	public long getEndDate()
	{
		return _endDate;
	}
	
	public int getHighestBidderId()
	{
		return _highestBidderId;
	}
	
	public String getHighestBidderName()
	{
		return _highestBidderName;
	}
	
	public long getHighestBidderMaxBid()
	{
		return _highestBidderMaxBid;
	}
	
	public int getItemId()
	{
		return _itemId;
	}
	
	public String getItemName()
	{
		return _itemName;
	}
	
	public int getItemObjectId()
	{
		return _itemObjectId;
	}
	
	public long getItemQuantity()
	{
		return _itemQuantity;
	}
	
	public String getItemType()
	{
		return _itemType;
	}
	
	public int getSellerId()
	{
		return _sellerId;
	}
	
	public String getSellerName()
	{
		return _sellerName;
	}
	
	public String getSellerClanName()
	{
		return _sellerClanName;
	}
	
	public long getStartingBid()
	{
		return _startingBid;
	}
	
	public Map<Integer, Bidder> getBidders()
	{
		return _bidders;
	}
}
