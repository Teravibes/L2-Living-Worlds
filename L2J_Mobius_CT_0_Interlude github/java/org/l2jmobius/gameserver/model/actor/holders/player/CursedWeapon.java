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
package org.l2jmobius.gameserver.model.actor.holders.player;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.concurrent.ScheduledFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.livingpop.LivingStockClock;
import org.l2jmobius.gameserver.managers.CursedWeaponsManager;
import org.l2jmobius.gameserver.managers.IdManager;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Attackable;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.PartyMessageType;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.skill.CommonSkill;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.Earthquake;
import org.l2jmobius.gameserver.network.serverpackets.ExRedSky;
import org.l2jmobius.gameserver.network.serverpackets.SocialAction;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2jmobius.gameserver.util.Broadcast;

public class CursedWeapon
{
	private static final Logger LOGGER = Logger.getLogger(CursedWeapon.class.getName());
	
	// _name is the name of the cursed weapon associated with its ID.
	private final String _name;
	// _itemId is the Item ID of the cursed weapon.
	private final int _itemId;
	// _skillId is the skills ID.
	private final int _skillId;
	private final int _skillMaxLevel;
	private int _dropRate;
	private int _duration;
	private int _durationLost;
	private int _disapearChance;
	private int _stageKills;
	
	// this should be false unless if the cursed weapon is dropped, in that case it would be true.
	private boolean _isDropped = false;
	
	// this sets the cursed weapon status to true only if a player has the cursed weapon, otherwise this should be false.
	private boolean _isActivated = false;
	private ScheduledFuture<?> _removeTask;
	
	private int _nbKills = 0;
	long _endTime = 0;
	
	private int _playerId = 0;
	protected Player _player = null;
	private Item _item = null;
	private int _playerKarma = 0;
	private int _playerPkKills = 0;
	
	public CursedWeapon(int itemId, int skillId, String name)
	{
		_name = name;
		_itemId = itemId;
		_skillId = skillId;
		_skillMaxLevel = SkillData.getInstance().getMaxLevel(_skillId);
	}
	
	/**
	 * @return the clock the weapon's end time is on: real time, which for a real player's weapon at speed 1 is stock; above speed 1 the Living Population's sim
	 *         clock, so a cold bearer's weapon lasts its duration in sim time (there are no real players then)
	 */
	public static long clock()
	{
		return LivingStockClock.now();
	}
	
	/**
	 * Living Population, on a speed change: moves an active weapon's end time to the other clock, keeping its time left.
	 * @param shiftMs the sim clock minus real time at the switch, added going above speed 1 and taken off coming back
	 * @param toSim whether the sim clock takes over
	 */
	public synchronized void switchClock(long shiftMs, boolean toSim)
	{
		if (_isActivated || _isDropped)
		{
			_endTime += toSim ? shiftMs : -shiftMs;
			saveData();
		}
	}
	
	/** Living Population, above speed 1: ends the weapon when its time is out on the sim clock (the stock check runs a few real minutes apart, too slow there). */
	public synchronized void endIfDue()
	{
		if (_isActivated && (clock() >= _endTime))
		{
			endOfLife();
		}
	}
	
	public void endOfLife()
	{
		if (_isActivated)
		{
			if ((_player != null) && _player.isOnline())
			{
				// Remove from player
				LOGGER.info(_name + " being removed online.");
				_player.abortAttack();
				
				_player.setKarma(_playerKarma);
				_player.setPkKills(_playerPkKills);
				_player.setCursedWeaponEquippedId(0);
				removeSkill();
				
				// Remove
				_player.getInventory().unEquipItemInBodySlot(BodyPart.LR_HAND);
				_player.storeMe();
				
				// Destroy
				_player.getInventory().destroyItemByItemId(ItemProcessType.NONE, _itemId, 1, _player, null);
				_player.sendItemList(true);
				_player.broadcastUserInfo();
			}
			else
			{
				// Remove from Db
				LOGGER.info(_name + " being removed offline.");
				
				try (Connection con = DatabaseFactory.getConnection();
					PreparedStatement del = con.prepareStatement("DELETE FROM items WHERE owner_id=? AND item_id=?");
					PreparedStatement ps = con.prepareStatement("UPDATE characters SET karma=?, pkkills=? WHERE charId=?"))
				{
					// Delete the item
					del.setInt(1, _playerId);
					del.setInt(2, _itemId);
					if (del.executeUpdate() != 1)
					{
						LOGGER.warning("Error while deleting itemId " + _itemId + " from userId " + _playerId);
					}
					
					// Restore the karma
					ps.setInt(1, _playerKarma);
					ps.setInt(2, _playerPkKills);
					ps.setInt(3, _playerId);
					if (ps.executeUpdate() != 1)
					{
						LOGGER.warning("Error while updating karma & pkkills for userId " + _playerId);
					}
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "Could not delete : " + e.getMessage(), e);
				}
			}
		}
		
		// either this cursed weapon is in the inventory of someone who has another cursed weapon equipped,
		// OR this cursed weapon is on the ground.
		else if ((_player != null) && (_player.getInventory().getItemByItemId(_itemId) != null))
		{
			// Destroy
			_player.getInventory().destroyItemByItemId(ItemProcessType.NONE, _itemId, 1, _player, null);
			_player.sendItemList(true);
			_player.broadcastUserInfo();
		}
		// is dropped on the ground
		else if (_item != null)
		{
			_item.decayMe();
			World.getInstance().removeObject(_item);
			LOGGER.info(_name + " item has been removed from World.");
		}
		
		// Delete infos from table if any
		CursedWeaponsManager.removeFromDb(_itemId);
		
		final SystemMessage sm = new SystemMessage(SystemMessageId.S1_HAS_DISAPPEARED);
		sm.addItemName(_itemId);
		CursedWeaponsManager.announce(sm);
		
		// Reset state
		cancelTask();
		_isActivated = false;
		_isDropped = false;
		_endTime = 0;
		_player = null;
		_playerId = 0;
		_playerKarma = 0;
		_playerPkKills = 0;
		_item = null;
		_nbKills = 0;
	}
	
	private void cancelTask()
	{
		if (_removeTask != null)
		{
			_removeTask.cancel(true);
			_removeTask = null;
		}
	}
	
	private class RemoveTask implements Runnable
	{
		protected RemoveTask()
		{
		}
		
		@Override
		public void run()
		{
			if (clock() >= _endTime)
			{
				endOfLife();
			}
		}
	}
	
	private void dropIt(Attackable attackable, Player player)
	{
		dropIt(attackable, player, null, true);
	}
	
	private void dropIt(Attackable attackable, Player player, Creature killer, boolean fromMonster)
	{
		_isActivated = false;
		if (fromMonster)
		{
			_item = attackable.dropItem(player, _itemId, 1);
			_item.setDropTime(0); // Prevent item from being removed by ItemsAutoDestroy
			
			// RedSky and Earthquake
			final ExRedSky rs = new ExRedSky(10);
			final Earthquake eq = new Earthquake(player.getX(), player.getY(), player.getZ(), 14, 3);
			Broadcast.toAllOnlinePlayers(rs);
			Broadcast.toAllOnlinePlayers(eq);
		}
		else
		{
			_item = _player.getInventory().getItemByItemId(_itemId);
			// Make sure the weapon leaves the paperdoll before it is dropped, so the client does not keep
			// showing it equipped. dropItem already unequips on removal, but we clear the slot explicitly and
			// then refresh the client below to avoid a stale "still equipped" state until relog.
			_player.getInventory().unEquipItemInBodySlot(BodyPart.LR_HAND);
			_player.dropItem(ItemProcessType.DEATH, _item, killer, true);
			_player.setKarma(_playerKarma);
			_player.setPkKills(_playerPkKills);
			_player.setCursedWeaponEquippedId(0);
			removeSkill();
			_player.abortAttack();

			// Refresh inventory and character info so the dropped weapon stops showing as equipped client-side.
			_player.sendItemList(true);
			_player.broadcastUserInfo();
		}
		
		_isDropped = true;
		final SystemMessage sm = new SystemMessage(SystemMessageId.S2_WAS_DROPPED_IN_THE_S1_REGION);
		if (player != null)
		{
			sm.addZoneName(player.getX(), player.getY(), player.getZ()); // Region Name
		}
		else if (_player != null)
		{
			sm.addZoneName(_player.getX(), _player.getY(), _player.getZ()); // Region Name
		}
		else
		{
			sm.addZoneName(killer.getX(), killer.getY(), killer.getZ()); // Region Name
		}
		
		sm.addItemName(_itemId);
		CursedWeaponsManager.announce(sm); // in the Hot Spring region
	}
	
	public void cursedOnLogin()
	{
		giveSkill();
		
		final SystemMessage msg = new SystemMessage(SystemMessageId.S2_S_OWNER_HAS_LOGGED_INTO_THE_S1_REGION);
		msg.addZoneName(_player.getX(), _player.getY(), _player.getZ());
		msg.addItemName(_player.getCursedWeaponEquippedId());
		CursedWeaponsManager.announce(msg);
		
		final CursedWeapon cw = CursedWeaponsManager.getInstance().getCursedWeapon(_player.getCursedWeaponEquippedId());
		final SystemMessage msg2 = new SystemMessage(SystemMessageId.S1_HAS_S2_MINUTE_S_OF_USAGE_TIME_REMAINING);
		final int timeLeft = (int) (cw.getTimeLeft() / 60000);
		msg2.addItemName(_player.getCursedWeaponEquippedId());
		msg2.addInt(timeLeft);
		_player.sendPacket(msg2);
	}
	
	/**
	 * Yesod:<br>
	 * Rebind the passive skill belonging to the CursedWeapon. Invoke this method if the weapon owner switches to a subclass.
	 */
	public void giveSkill()
	{
		int level = 1 + (_nbKills / _stageKills);
		if (level > _skillMaxLevel)
		{
			level = _skillMaxLevel;
		}
		
		final Skill skill = SkillData.getInstance().getSkill(_skillId, level);
		_player.addSkill(skill, false);
		
		// Void Burst, Void Flow
		_player.addSkill(CommonSkill.VOID_BURST.getSkill(), false);
		_player.addSkill(CommonSkill.VOID_FLOW.getSkill(), false);
		_player.sendSkillList();
	}
	
	public void removeSkill()
	{
		_player.removeSkill(_skillId);
		_player.removeSkill(CommonSkill.VOID_BURST.getSkill().getId());
		_player.removeSkill(CommonSkill.VOID_FLOW.getSkill().getId());
		_player.sendSkillList();
	}
	
	public void reActivate()
	{
		_isActivated = true;
		if ((_endTime - clock()) <= 0)
		{
			endOfLife();
		}
		else
		{
			_removeTask = ThreadPool.scheduleAtFixedRate(new RemoveTask(), _durationLost * 12000, _durationLost * 12000);
		}
	}
	
	public boolean checkDrop(Attackable attackable, Player player)
	{
		if (Rnd.get(100000) < dropRate())
		{
			// Drop the item
			dropIt(attackable, player);
			
			// Start the Life Task
			_endTime = clock() + (_duration * 60000);
			_removeTask = ThreadPool.scheduleAtFixedRate(new RemoveTask(), _durationLost * 12000, _durationLost * 12000);
			return true;
		}
		
		return false;
	}
	
	public void activate(Player player, Item item)
	{
		// If the player is mounted, attempt to unmount first.
		// Only allow picking up the cursed weapon if unmounting is successful.
		if (player.isMounted() && !player.dismount())
		{
			// TODO: Verify the following system message, may still be custom.
			player.sendPacket(SystemMessageId.YOU_HAVE_FAILED_TO_PICK_UP_S1);
			player.dropItem(ItemProcessType.DROP, item, null, true);
			return;
		}
		
		_isActivated = true;
		
		// Player holding it data
		_player = player;
		_playerId = _player.getObjectId();
		_playerKarma = _player.getKarma();
		_playerPkKills = _player.getPkKills();
		saveData();
		
		// Change player stats
		_player.setCursedWeaponEquippedId(_itemId);
		_player.setKarma(9999999);
		_player.setPkKills(0);
		if (_player.isInParty())
		{
			_player.getParty().removePartyMember(_player, PartyMessageType.EXPELLED);
		}
		
		// Add skill
		giveSkill();
		
		// Equip with the weapon
		_item = item;
		_player.getInventory().equipItem(_item);
		SystemMessage sm = new SystemMessage(SystemMessageId.YOU_HAVE_EQUIPPED_YOUR_S1);
		sm.addItemName(_item);
		_player.sendPacket(sm);
		
		// Fully heal player
		_player.setCurrentHpMp(_player.getMaxHp(), _player.getMaxMp());
		_player.setCurrentCp(_player.getMaxCp());
		
		// Refresh inventory
		_player.sendItemList(false);
		
		// Refresh player stats
		_player.broadcastUserInfo();
		
		ThreadPool.schedule(() -> _player.broadcastPacket(new SocialAction(_player.getObjectId(), 17)), 300);
		
		sm = new SystemMessage(SystemMessageId.THE_OWNER_OF_S2_HAS_APPEARED_IN_THE_S1_REGION);
		sm.addZoneName(_player.getX(), _player.getY(), _player.getZ()); // Region Name
		sm.addItemName(_item);
		CursedWeaponsManager.announce(sm);
	}
	
	/**
	 * Gives this weapon to a character that is not in the world (a cold Living Population bot): the item goes into its
	 * inventory row, its karma and PK count are stored for later and replaced like a pick-up does, and the life timer
	 * starts. The weapon is equipped when the character loads ({@link CursedWeaponsManager#equipHeld}). The rows change in
	 * one transaction, and only while the character is out of the world (a live one would save over them).
	 * @param charId the holder
	 * @param x where it happened, for the announcement
	 * @param y where it happened
	 * @param z where it happened
	 * @return false when the weapon is already out, the character is in the world or the database refused
	 */
	public synchronized boolean activateOffline(int charId, int x, int y, int z)
	{
		if (_isActivated || _isDropped || (World.getInstance().getPlayer(charId) != null))
		{
			return false;
		}
		final int[] taken;
		try (Connection con = DatabaseFactory.getConnection())
		{
			con.setAutoCommit(false);
			try
			{
				taken = takeOffline(con, charId);
				if (taken == null)
				{
					con.rollback();
					return false;
				}
				try (PreparedStatement ps = con.prepareStatement("INSERT INTO items (owner_id,item_id,count,loc,loc_data,enchant_level,object_id,custom_type1,custom_type2,mana_left,time) VALUES (?,?,1,'INVENTORY',0,0,?,0,0,-1,-1)"))
				{
					ps.setInt(1, charId);
					ps.setInt(2, _itemId);
					ps.setInt(3, IdManager.getInstance().getNextId());
					ps.executeUpdate();
				}
				con.commit();
			}
			catch (SQLException e)
			{
				con.rollback();
				throw e;
			}
			finally
			{
				con.setAutoCommit(true);
			}
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "CursedWeapon: offline activation failed.", e);
			return false;
		}
		_playerId = charId;
		_playerKarma = taken[0];
		_playerPkKills = taken[1];
		_player = null;
		_isActivated = true;
		_nbKills = 0;
		_endTime = clock() + (_duration * 60000L);
		saveData();
		_removeTask = ThreadPool.scheduleAtFixedRate(new RemoveTask(), _durationLost * 12000, _durationLost * 12000);
		final SystemMessage sm = new SystemMessage(SystemMessageId.THE_OWNER_OF_S2_HAS_APPEARED_IN_THE_S1_REGION);
		sm.addZoneName(x, y, z);
		sm.addItemName(_itemId);
		CursedWeaponsManager.announce(sm);
		return true;
	}
	
	/**
	 * Passes the weapon from its offline holder to another offline character, the way a death drop and a pick-up would:
	 * the old holder gets its karma and PK count back, the item row changes owner, kills and the timer carry on. The rows
	 * change in one transaction, and only while neither character is in the world.
	 * @param charId the new holder
	 * @return false when either character is in the world or the database refused
	 */
	public synchronized boolean passOffline(int charId)
	{
		if (!_isActivated || (charId == _playerId) || (World.getInstance().getPlayer(_playerId) != null) || (World.getInstance().getPlayer(charId) != null))
		{
			return false;
		}
		final int[] taken;
		try (Connection con = DatabaseFactory.getConnection())
		{
			con.setAutoCommit(false);
			try
			{
				try (PreparedStatement ps = con.prepareStatement("UPDATE characters SET karma=?, pkkills=? WHERE charId=?"))
				{
					ps.setInt(1, _playerKarma);
					ps.setInt(2, _playerPkKills);
					ps.setInt(3, _playerId);
					ps.executeUpdate();
				}
				taken = takeOffline(con, charId);
				if (taken == null)
				{
					con.rollback();
					return false;
				}
				try (PreparedStatement ps = con.prepareStatement("UPDATE items SET owner_id=?, loc='INVENTORY', loc_data=0 WHERE owner_id=? AND item_id=?"))
				{
					ps.setInt(1, charId);
					ps.setInt(2, _playerId);
					ps.setInt(3, _itemId);
					if (ps.executeUpdate() != 1)
					{
						con.rollback(); // the old holder's row has no weapon (or more than one): leave everything as it was
						return false;
					}
				}
				con.commit();
			}
			catch (SQLException e)
			{
				con.rollback();
				throw e;
			}
			finally
			{
				con.setAutoCommit(true);
			}
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "CursedWeapon: offline pass failed.", e);
			return false;
		}
		_playerId = charId;
		_playerKarma = taken[0];
		_playerPkKills = taken[1];
		_player = null;
		_item = null;
		saveData();
		return true;
	}
	
	/**
	 * Reads the new holder's karma and PK count, then marks it as the bearer in the database (inside the caller's transaction; the
	 * weapon's own fields change only once that commits).
	 * @return {karma, pkkills} it had, or null when there is no such character
	 */
	private int[] takeOffline(Connection con, int charId) throws SQLException
	{
		final int[] taken = new int[2];
		try (PreparedStatement ps = con.prepareStatement("SELECT karma, pkkills FROM characters WHERE charId=?"))
		{
			ps.setInt(1, charId);
			try (java.sql.ResultSet rs = ps.executeQuery())
			{
				if (!rs.next())
				{
					return null;
				}
				taken[0] = rs.getInt(1);
				taken[1] = rs.getInt(2);
			}
		}
		try (PreparedStatement ps = con.prepareStatement("UPDATE characters SET karma=9999999, pkkills=0 WHERE charId=?"))
		{
			ps.setInt(1, charId);
			ps.executeUpdate();
		}
		return taken;
	}
	
	/** @return the drop chance out of 100000 per kill: CursedWeaponDropRate when set, else the xml rate */
	public int dropRate()
	{
		return (GeneralConfig.CURSED_WEAPON_DROP_RATE >= 0) ? GeneralConfig.CURSED_WEAPON_DROP_RATE : _dropRate;
	}
	
	public Item getItem()
	{
		return _item;
	}
	
	public void saveData()
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement del = con.prepareStatement("DELETE FROM cursed_weapons WHERE itemId = ?");
			PreparedStatement ps = con.prepareStatement("INSERT INTO cursed_weapons (itemId, charId, playerKarma, playerPkKills, nbKills, endTime) VALUES (?, ?, ?, ?, ?, ?)"))
		{
			// Delete previous datas
			del.setInt(1, _itemId);
			del.executeUpdate();
			
			if (_isActivated)
			{
				ps.setInt(1, _itemId);
				ps.setInt(2, _playerId);
				ps.setInt(3, _playerKarma);
				ps.setInt(4, _playerPkKills);
				ps.setInt(5, _nbKills);
				ps.setLong(6, _endTime);
				ps.executeUpdate();
			}
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.SEVERE, "CursedWeapon: Failed to save data.", e);
		}
	}
	
	public void dropIt(Creature killer)
	{
		if (Rnd.get(100) <= _disapearChance)
		{
			// Remove it
			endOfLife();
		}
		else
		{
			// Unequip & Drop
			dropIt(null, null, killer, false);
			
			// Reset player stats
			_player.setKarma(_playerKarma);
			_player.setPkKills(_playerPkKills);
			_player.setCursedWeaponEquippedId(0);
			removeSkill();
			
			_player.abortAttack();
			
			_player.broadcastUserInfo();
		}
	}
	
	public void increaseKills()
	{
		_nbKills++;
		
		if ((_player != null) && _player.isOnline())
		{
			_player.setPkKills(_nbKills);
			_player.updateUserInfo();
			if (((_nbKills % _stageKills) == 0) && (_nbKills <= (_stageKills * (_skillMaxLevel - 1))))
			{
				giveSkill();
			}
		}
		
		// Reduce time-to-live
		_endTime -= _durationLost * 60000;
		saveData();
	}
	
	public int getDisapearChance()
	{
		return _disapearChance;
	}
	
	public void setDisapearChance(int disapearChance)
	{
		_disapearChance = disapearChance;
	}
	
	public void setDropRate(int dropRate)
	{
		_dropRate = dropRate;
	}
	
	public void setDuration(int duration)
	{
		_duration = duration;
	}
	
	public void setDurationLost(int durationLost)
	{
		_durationLost = durationLost;
	}
	
	public void setStageKills(int stageKills)
	{
		_stageKills = stageKills;
	}
	
	public void setNbKills(int nbKills)
	{
		_nbKills = nbKills;
	}
	
	public void setPlayerId(int playerId)
	{
		_playerId = playerId;
	}
	
	public void setPlayerKarma(int playerKarma)
	{
		_playerKarma = playerKarma;
	}
	
	public void setPlayerPkKills(int playerPkKills)
	{
		_playerPkKills = playerPkKills;
	}
	
	public void setActivated(boolean isActivated)
	{
		_isActivated = isActivated;
	}
	
	public void setDropped(boolean isDropped)
	{
		_isDropped = isDropped;
	}
	
	public void setEndTime(long endTime)
	{
		_endTime = endTime;
	}
	
	public void setPlayer(Player player)
	{
		_player = player;
	}
	
	public void setItem(Item item)
	{
		_item = item;
	}
	
	public boolean isActivated()
	{
		return _isActivated;
	}
	
	public boolean isDropped()
	{
		return _isDropped;
	}
	
	public long getEndTime()
	{
		return _endTime;
	}
	
	public String getName()
	{
		return _name;
	}
	
	public int getItemId()
	{
		return _itemId;
	}
	
	public int getSkillId()
	{
		return _skillId;
	}
	
	public int getPlayerId()
	{
		return _playerId;
	}
	
	public Player getPlayer()
	{
		return _player;
	}
	
	public int getPlayerKarma()
	{
		return _playerKarma;
	}
	
	public int getPlayerPkKills()
	{
		return _playerPkKills;
	}
	
	public int getNbKills()
	{
		return _nbKills;
	}
	
	public int getStageKills()
	{
		return _stageKills;
	}
	
	public boolean isActive()
	{
		return _isActivated || _isDropped;
	}
	
	public int getLevel()
	{
		if (_nbKills > (_stageKills * _skillMaxLevel))
		{
			return _skillMaxLevel;
		}
		
		return (_nbKills / _stageKills);
	}
	
	public long getTimeLeft()
	{
		return _endTime - clock();
	}
	
	public void goTo(Player player)
	{
		if (player == null)
		{
			return;
		}
		
		if (_isActivated && (_player != null))
		{
			// Go to player holding the weapon
			player.teleToLocation(_player.getLocation(), true);
		}
		else if (_isDropped && (_item != null))
		{
			// Go to item on the ground
			player.teleToLocation(_item.getLocation(), true);
		}
		else
		{
			player.sendMessage(_name + " isn't in the World.");
		}
	}
	
	public Location getWorldPosition()
	{
		if (_isActivated && (_player != null))
		{
			return _player.getLocation();
		}
		
		if (_isActivated && (_playerId > 0))
		{
			// A living bot that took the sword up while cold has no live character (activateOffline): its character in the
			// world when it went hot since, else the bot's last known spot.
			final Player holder = World.getInstance().getPlayer(_playerId);
			if (holder != null)
			{
				return holder.getLocation();
			}
			final Location cold = LivingPopulationManager.getInstance().coldPosition(_playerId);
			if (cold != null)
			{
				return cold;
			}
		}
		
		if (_isDropped && (_item != null))
		{
			return _item.getLocation();
		}
		
		return null;
	}
	
	public long getDuration()
	{
		return _duration;
	}
}
