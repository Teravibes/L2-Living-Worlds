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
package org.l2jmobius.gameserver.model.siege.clanhalls;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.ConquerableHallSiegeConfig;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.data.xml.MapRegionData;
import org.l2jmobius.gameserver.livingpop.LivingStockClock;
import org.l2jmobius.gameserver.managers.CHSiegeManager;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.script.Script;
import org.l2jmobius.gameserver.model.siege.Siegable;
import org.l2jmobius.gameserver.model.siege.SiegeClan;
import org.l2jmobius.gameserver.model.siege.SiegeClanType;
import org.l2jmobius.gameserver.model.spawns.Spawn;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.NpcSay;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2jmobius.gameserver.util.Broadcast;

/**
 * @author BiggBoss
 */
public abstract class ClanHallSiegeEngine extends Script implements Siegable
{
	private static final String SQL_LOAD_ATTACKERS = "SELECT attacker_id FROM clanhall_siege_attackers WHERE clanhall_id = ?";
	private static final String SQL_SAVE_ATTACKERS = "INSERT INTO clanhall_siege_attackers VALUES (?,?)";
	private static final String SQL_LOAD_GUARDS = "SELECT * FROM clanhall_siege_guards WHERE clanHallId = ?";
	
	public static final int FORTRESS_RESSISTANCE = 21;
	public static final int DEVASTATED_CASTLE = 34;
	public static final int BANDIT_STRONGHOLD = 35;
	public static final int RAINBOW_SPRINGS = 62;
	public static final int BEAST_FARM = 63;
	public static final int FORTRESS_OF_DEAD = 64;
	
	protected final Logger LOGGER;
	
	private final Map<Integer, SiegeClan> _attackers = new ConcurrentHashMap<>();
	private Collection<Spawn> _guards;
	
	public SiegableHall _hall;
	public ScheduledFuture<?> _siegeTask;
	public boolean _missionAccomplished = false;
	private Clan _decided; // the winner a paper siege of living clans decided (endSiegeBy)
	
	public ClanHallSiegeEngine(int hallId)
	{
		LOGGER = Logger.getLogger(getClass().getName());
		_hall = CHSiegeManager.getInstance().getSiegableHall(hallId);
		_hall.setSiege(this);
		
		_siegeTask = ThreadPool.schedule(new PrepareOwner(), _hall.getNextSiegeTime() - System.currentTimeMillis() - 3600000);
		LOGGER.config(_hall.getName() + " siege scheduled for " + _hall.getSiegeDate().getTime() + ".");
		loadAttackers();
	}
	
	public void loadAttackers()
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement(SQL_LOAD_ATTACKERS))
		{
			ps.setInt(1, _hall.getId());
			try (ResultSet rset = ps.executeQuery())
			{
				while (rset.next())
				{
					final int id = rset.getInt("attacker_id");
					_attackers.put(id, new SiegeClan(id, SiegeClanType.ATTACKER));
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(getName() + ": Could not load siege attackers!");
		}
	}
	
	public void saveAttackers()
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("DELETE FROM clanhall_siege_attackers WHERE clanhall_id = ?"))
		{
			ps.setInt(1, _hall.getId());
			ps.execute();
			
			if (!_attackers.isEmpty())
			{
				try (PreparedStatement insert = con.prepareStatement(SQL_SAVE_ATTACKERS))
				{
					for (SiegeClan clan : _attackers.values())
					{
						insert.setInt(1, _hall.getId());
						insert.setInt(2, clan.getClanId());
						insert.execute();
						insert.clearParameters();
					}
				}
			}
			
			LOGGER.config(getName() + ": Successfully saved attackers to database.");
		}
		catch (Exception e)
		{
			LOGGER.warning(getName() + ": Couldn't save attacker list!");
		}
	}
	
	public void loadGuards()
	{
		if (_guards != null)
		{
			_guards.forEach(Spawn::startRespawn);
			return;
		}
		
		_guards = new ArrayList<>();
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement(SQL_LOAD_GUARDS))
		{
			ps.setInt(1, _hall.getId());
			final ResultSet rset = ps.executeQuery();
			while (rset.next())
			{
				final Spawn spawn = new Spawn(rset.getInt("npcId"));
				spawn.setXYZ(rset.getInt("x"), rset.getInt("y"), rset.getInt("z"));
				spawn.setHeading(rset.getInt("heading"));
				spawn.setRespawnDelay(rset.getInt("respawnDelay"));
				spawn.setAmount(1);
				_guards.add(spawn);
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(getName() + ": Could not load siege guards!");
		}
	}
	
	private void spawnSiegeGuards()
	{
		if (_guards == null)
		{
			return; // a hall that spawns its own (Rainbow Springs) loads none
		}
		
		for (Spawn guard : _guards)
		{
			guard.init();
			if (guard.getRespawnDelay() == 0)
			{
				guard.stopRespawn();
			}
		}
	}
	
	private void unSpawnSiegeGuards()
	{
		if (_guards != null)
		{
			for (Spawn guard : _guards)
			{
				guard.stopRespawn();
				if (guard.getLastSpawn() != null)
				{
					guard.getLastSpawn().deleteMe();
				}
			}
		}
	}
	
	@Override
	public Set<Npc> getFlag(Clan clan)
	{
		Set<Npc> result = null;
		final SiegeClan sClan = getAttackerClan(clan);
		if (sClan != null)
		{
			result = sClan.getFlag();
		}
		
		return result;
	}
	
	public Map<Integer, SiegeClan> getAttackers()
	{
		return _attackers;
	}
	
	@Override
	public boolean checkIsAttacker(Clan clan)
	{
		if (clan == null)
		{
			return false;
		}
		
		return _attackers.containsKey(clan.getId());
	}
	
	@Override
	public boolean checkIsDefender(Clan clan)
	{
		return false;
	}
	
	@Override
	public SiegeClan getAttackerClan(int clanId)
	{
		return _attackers.get(clanId);
	}
	
	@Override
	public SiegeClan getAttackerClan(Clan clan)
	{
		return getAttackerClan(clan.getId());
	}
	
	@Override
	public Collection<SiegeClan> getAttackerClans()
	{
		return Collections.unmodifiableCollection(_attackers.values());
	}
	
	@Override
	public List<Player> getAttackersInZone()
	{
		final List<Player> attackers = new ArrayList<>();
		for (Player pc : _hall.getSiegeZone().getPlayersInside())
		{
			final Clan clan = pc.getClan();
			if ((clan != null) && _attackers.containsKey(clan.getId()))
			{
				attackers.add(pc);
			}
		}
		
		return attackers;
	}
	
	@Override
	public SiegeClan getDefenderClan(int clanId)
	{
		return null;
	}
	
	@Override
	public SiegeClan getDefenderClan(Clan clan)
	{
		return null;
	}
	
	@Override
	public List<SiegeClan> getDefenderClans()
	{
		return null;
	}
	
	public void prepareOwner()
	{
		if (_hall.getOwnerId() > 0)
		{
			final SiegeClan clan = new SiegeClan(_hall.getOwnerId(), SiegeClanType.ATTACKER);
			_attackers.put(clan.getClanId(), new SiegeClan(clan.getClanId(), SiegeClanType.ATTACKER));
		}
		
		_hall.free();
		_hall.banishForeigners();
		final SystemMessage msg = new SystemMessage(SystemMessageId.THE_REGISTRATION_TERM_FOR_S1_HAS_ENDED);
		msg.addString(getName());
		Broadcast.toAllOnlinePlayers(msg);
		_hall.updateSiegeStatus(SiegeStatus.WAITING_BATTLE);
		
		_siegeTask = ThreadPool.schedule(new SiegeStarts(), 3600000);
	}
	
	@Override
	public void startSiege()
	{
		if ((_attackers.size() < 1) && (_hall.getId() != 21)) // Fortress of resistance don't have attacker list
		{
			onSiegeEnds();
			_attackers.clear();
			_hall.updateNextSiege();
			reopenRegistration();
			final SystemMessage sm = new SystemMessage(SystemMessageId.THE_SIEGE_OF_S1_HAS_BEEN_CANCELED_DUE_TO_LACK_OF_INTEREST);
			sm.addString(_hall.getName());
			Broadcast.toAllOnlinePlayers(sm);
			return;
		}
		
		_hall.spawnDoor();
		loadGuards();
		spawnSiegeGuards();
		_hall.updateSiegeZone(true);
		
		final byte state = 1;
		for (SiegeClan sClan : _attackers.values())
		{
			final Clan clan = ClanTable.getInstance().getClan(sClan.getClanId());
			if (clan == null)
			{
				continue;
			}
			
			for (Player pc : clan.getOnlineMembers(0))
			{
				pc.setSiegeState(state);
				pc.broadcastUserInfo();
				pc.setInHideoutSiege(true);
			}
		}
		
		_hall.updateSiegeStatus(SiegeStatus.RUNNING);
		onSiegeStarts();
		_siegeTask = ThreadPool.schedule(new SiegeEnds(), _hall.getSiegeLength());
	}
	
	@Override
	public void endSiege()
	{
		final SystemMessage end = new SystemMessage(SystemMessageId.THE_SIEGE_OF_S1_HAS_FINISHED);
		end.addString(_hall.getName());
		Broadcast.toAllOnlinePlayers(end);
		
		final Clan winner = (_decided != null) ? _decided : getWinner();
		SystemMessage finalMsg = null;
		if (_missionAccomplished && (winner != null))
		{
			_hall.setOwner(winner);
			winner.setHideoutId(_hall.getId());
			finalMsg = new SystemMessage(SystemMessageId.CLAN_S1_IS_VICTORIOUS_OVER_S2_S_CASTLE_SIEGE);
			finalMsg.addString(winner.getName());
		}
		else
		{
			finalMsg = new SystemMessage(SystemMessageId.THE_SIEGE_OF_S1_HAS_ENDED_IN_A_DRAW);
		}
		
		finalMsg.addString(_hall.getName());
		Broadcast.toAllOnlinePlayers(finalMsg);
		_missionAccomplished = false;
		_hall.updateSiegeZone(false);
		_hall.updateNextSiege();
		_hall.spawnDoor(false);
		_hall.banishForeigners();
		
		final byte state = 0;
		for (SiegeClan sClan : _attackers.values())
		{
			final Clan clan = ClanTable.getInstance().getClan(sClan.getClanId());
			if (clan == null)
			{
				continue;
			}
			
			for (Player player : clan.getOnlineMembers(0))
			{
				player.setSiegeState(state);
				player.broadcastUserInfo();
				player.setInHideoutSiege(false);
			}
		}
		
		// Update pvp flag for winners when siege zone becomes inactive
		for (Creature chr : _hall.getSiegeZone().getCharactersInside())
		{
			if ((chr != null) && chr.isPlayer())
			{
				chr.asPlayer().startPvPFlag();
			}
		}
		
		_attackers.clear();
		
		onSiegeEnds();
		
		reopenRegistration();
		LOGGER.config("Siege of " + _hall.getName() + " scheduled for " + _hall.getSiegeDate().getTime() + ".");
		unSpawnSiegeGuards();
	}
	
	/**
	 * After a siege called off for lack of interest: the next registration opens as it does after a siege (stock left the hall waiting for a battle for
	 * good, with the next preparation set a whole epoch away, so no clan could ever register again until a restart).
	 */
	public void reopenRegistration()
	{
		_hall.updateSiegeStatus(SiegeStatus.REGISTERING);
		_siegeTask = ThreadPool.schedule(new PrepareOwner(), Math.max(0L, _hall.getNextSiegeTime() - System.currentTimeMillis() - 3600000));
	}
	
	/**
	 * Flag-war halls only (the clan's own warrior stands for it): the five allies a clan picks from.
	 * @return the ally npc ids, none for a hall that is no flag war
	 */
	public int[] allyChoices()
	{
		return new int[0];
	}
	
	/**
	 * @param clanId a registered clan
	 * @return its chosen ally warrior in a flag war, 0 for none (or another kind of hall)
	 */
	public int allyOf(int clanId)
	{
		return 0;
	}
	
	/**
	 * @param clanId a registered clan
	 * @return what the hall's list keeps of the clan's payment (Rainbow Springs: the war decrees it handed in), 0 for none
	 */
	public long bidOf(int clanId)
	{
		return 0L;
	}
	
	/**
	 * Registers a living clan the way the hall's own messenger does (fee and level are the caller's): on the plain attacker list, and in a flag war with its flag,
	 * its leader and its chosen ally as well.
	 * @param clan the clan
	 * @param ally the flag-war ally the clan picks (ignored by the other halls)
	 * @return whether the clan is registered now
	 */
	public boolean registerLiving(Clan clan, int ally)
	{
		_hall.addAttacker(clan);
		return checkIsAttacker(clan);
	}
	
	/**
	 * Takes a living clan off the hall's list again (a real clan registered after it), with whatever the hall's own registration saved for it.
	 * @param clanId the clan
	 * @return whether the clan was registered and is not now
	 */
	public boolean unregisterLiving(int clanId)
	{
		return getAttackers().remove(clanId) != null;
	}
	
	/**
	 * Flag-war halls only: gives a registered clan that has none an ally (the owner, whom the siege registers itself).
	 * @param clanId the clan
	 * @param ally the ally npc id
	 * @return whether the clan has this ally now
	 */
	public boolean chooseAlly(int clanId, int ally)
	{
		return false;
	}
	
	/**
	 * Ends a running siege through the server's own end ({@link #endSiege}: owner, announcements, zone, next date) with a winner decided elsewhere: a paper
	 * siege of living clans (LivingHallSieges), where nobody hits the boss.
	 * @param winner the clan that takes the hall, or null for a draw
	 */
	public synchronized void endSiegeBy(Clan winner)
	{
		if (!_hall.isInSiege())
		{
			return;
		}
		
		_decided = winner;
		_missionAccomplished = winner != null;
		cancelSiegeTask();
		try
		{
			endSiege();
			// The stock free() leaves the old owner's hideout id set, which registerBlock rejects for every hall: cleared for the clans that did not win.
			for (Clan clan : ClanTable.getInstance().getClans())
			{
				if ((clan.getHideoutId() == _hall.getId()) && (clan != winner))
				{
					clan.setHideoutId(0);
				}
			}
		}
		finally
		{
			_decided = null;
			_missionAccomplished = false;
		}
	}
	
	/**
	 * @return the siege guards of this hall as {npc id, x, y} rows (clanhall_siege_guards), read from the database
	 */
	public List<int[]> guardRows()
	{
		final List<int[]> rows = new ArrayList<>();
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement(SQL_LOAD_GUARDS))
		{
			ps.setInt(1, _hall.getId());
			try (ResultSet rset = ps.executeQuery())
			{
				while (rset.next())
				{
					rows.add(new int[]
					{
						rset.getInt("npcId"),
						rset.getInt("x"),
						rset.getInt("y")
					});
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(getName() + ": Could not read siege guards!");
		}
		return rows;
	}
	
	@Override
	public void updateSiege()
	{
		cancelSiegeTask();
		_siegeTask = ThreadPool.schedule(new PrepareOwner(), _hall.getNextSiegeTime() - 3600000);
		LOGGER.config(_hall.getName() + " siege scheduled for " + _hall.getSiegeDate().getTime() + ".");
	}
	
	public void cancelSiegeTask()
	{
		if (_siegeTask != null)
		{
			_siegeTask.cancel(false);
		}
	}
	
	@Override
	public Calendar getSiegeDate()
	{
		return _hall.getSiegeDate();
	}
	
	@Override
	public boolean giveFame()
	{
		return ConquerableHallSiegeConfig.CHS_ENABLE_FAME;
	}
	
	@Override
	public int getFameAmount()
	{
		return ConquerableHallSiegeConfig.CHS_FAME_AMOUNT;
	}
	
	@Override
	public int getFameFrequency()
	{
		return ConquerableHallSiegeConfig.CHS_FAME_FREQUENCY;
	}
	
	public void broadcastNpcSay(Npc npc, ChatType type, String message)
	{
		final NpcSay npcSay = new NpcSay(npc.getObjectId(), type, npc.getId(), message);
		final int sourceRegion = MapRegionData.getInstance().getMapRegionLocId(npc);
		for (Player pc : World.getInstance().getPlayers())
		{
			if ((pc != null) && (MapRegionData.getInstance().getMapRegionLocId(pc) == sourceRegion))
			{
				pc.sendPacket(npcSay);
			}
		}
	}
	
	public Location getInnerSpawnLoc(Player player)
	{
		return null;
	}
	
	public boolean canPlantFlag()
	{
		return true;
	}
	
	public boolean doorIsAutoAttackable()
	{
		return true;
	}
	
	public void onSiegeStarts()
	{
	}
	
	public void onSiegeEnds()
	{
	}
	
	public abstract Clan getWinner();
	
	/** The siege's time is out (the stock end task, or the Living Population's sim calendar above speed 1): ends it unless it already ended. */
	public void endByTime()
	{
		synchronized (this) // endSiegeBy holds it: the two ends do not interleave
		{
			if (_hall.isInSiege()) // a siege already ended (a kill, a paper decision) is not ended twice
			{
				endSiege();
			}
		}
	}
	
	/**
	 * Living Population, a speed change: the stock timer is set again for the state the hall is in, after the sim calendar held it (or took it over).
	 * @param delayMs the time left to the start of a waiting siege or the end of a running one (the other states take their delay from the hall's date)
	 */
	public void rearm(long delayMs)
	{
		cancelSiegeTask();
		if (_hall.isInSiege())
		{
			_siegeTask = ThreadPool.schedule(new SiegeEnds(), Math.max(0L, delayMs));
		}
		else if (_hall.isWaitingBattle())
		{
			_siegeTask = ThreadPool.schedule(new SiegeStarts(), Math.max(0L, delayMs));
		}
		else
		{
			_hall.updateNextSiege(); // a hall waiting for its date gets the next one by the stock rule from real time, as a server that was down does
			reopenRegistration();
		}
	}
	
	public class PrepareOwner implements Runnable
	{
		@Override
		public void run()
		{
			if (LivingStockClock.owns())
			{
				return; // above speed 1 the sim calendar (LivingHallSieges) prepares the siege
			}
			prepareOwner();
		}
	}
	
	public class SiegeStarts implements Runnable
	{
		@Override
		public void run()
		{
			if (LivingStockClock.owns())
			{
				return; // above speed 1 the sim calendar starts the siege
			}
			startSiege();
		}
	}
	
	public class SiegeEnds implements Runnable
	{
		@Override
		public void run()
		{
			if (LivingStockClock.owns())
			{
				return; // above speed 1 the sim calendar ends the siege
			}
			endByTime();
		}
	}
}
