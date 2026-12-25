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
package org.l2jmobius.gameserver.network;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.network.Buffer;
import org.l2jmobius.commons.network.Client;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.TraceUtil;
import org.l2jmobius.gameserver.LoginServerThread;
import org.l2jmobius.gameserver.LoginServerThread.SessionKey;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.config.custom.WeddingConfig;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.network.holders.CharacterInfoHolder;
import org.l2jmobius.gameserver.network.holders.ClientHardwareInfoHolder;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.serverpackets.LeaveWorld;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2jmobius.gameserver.util.FloodProtectors;
import org.l2jmobius.gameserver.fermata.FermataClientPacing;
import org.l2jmobius.gameserver.fermata.FermataCompanions;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.fermata.combatmeter.CombatService;
import org.l2jmobius.gameserver.fermata.combatmeter.SharedReportService;
import org.l2jmobius.gameserver.fermata.coordination.CoordinationView;
import org.l2jmobius.gameserver.fermata.macro.MacroSharing;
import org.l2jmobius.gameserver.fermata.partyloot.LootService;
import org.l2jmobius.gameserver.fermata.partyloot.RateBudget;
import org.l2jmobius.gameserver.fermata.partyping.PartyPingView;
import org.l2jmobius.gameserver.fermata.partypresence.PartyRetention;
import org.l2jmobius.gameserver.fermata.raidstatus.RaidBudget;
import org.l2jmobius.gameserver.fermata.raidstatus.RaidService;
import org.l2jmobius.gameserver.fermata.nearbyhealth.NearbyHealthService;

/**
 * Represents a client connected on GameServer.
 * @author KenM
 */
public class GameClient extends Client<org.l2jmobius.commons.network.Connection<GameClient>>
{
	private static final Logger LOGGER = Logger.getLogger(GameClient.class.getName());
	private static final Logger LOGGER_ACCOUNTING = Logger.getLogger("accounting");
	
	private final FloodProtectors _floodProtectors = new FloodProtectors(this);
	private final ReentrantLock _playerLock = new ReentrantLock();
	private final FermataClientPacing _fermataPacing = new FermataClientPacing();
	private volatile int _fermataCapabilities;
	private volatile boolean _fermataCapabilitiesNegotiated;
	private volatile CombatService.State _combatMeterState;
	private volatile SharedReportService.State _sharedReportState;
	private final CoordinationView _coordinationView = new CoordinationView();
	private final PartyPingView _partyPingView = new PartyPingView();
	private final RateBudget _partyLootBudget = new RateBudget();
	private volatile LootService.Subscription _partyLoot;
	private final RaidBudget _raidStatusBudget = new RaidBudget(2, 4);
	private volatile long _lastFermataEquipmentPreview;
	private volatile Object _macroSharingSession;
	private ConnectionState _connectionState = ConnectionState.CONNECTED;
	private volatile ProtocolProfile _protocolProfile = ProtocolProfile.INTERLUDE_746;
	private volatile boolean _protocolProfileSelected;
	private volatile boolean _classicProtocolRejected;
	private volatile boolean _classicCryptReady;
	private boolean _p110BasicActionsSent;

	public boolean isClassicCryptReady()
	{
		return _classicCryptReady;
	}

	public ProtocolProfile getProtocolProfile()
	{
		return _protocolProfile == null ? ProtocolProfile.INTERLUDE_746 : _protocolProfile;
	}

	public boolean isProtocolProfileSelected()
	{
		return _protocolProfileSelected;
	}

	public synchronized boolean selectProtocolProfile(ProtocolProfile profile)
	{
		if ((profile == null) || _protocolProfileSelected || (_connectionState != ConnectionState.CONNECTED))
		{
			return false;
		}
		_protocolProfile = profile;
		_protocolProfileSelected = true;
		return true;
	}

	public boolean isClassicProtocolRejected()
	{
		return _classicProtocolRejected;
	}

	public void rejectClassicProtocol(String reason)
	{
		_classicProtocolRejected = true;
		setProtocolOk(false);
		LOGGER.fine("Classic session rejected: " + reason);
		if (getProtocolProfile() == ProtocolProfile.CLASSIC_110)
			LOGGER.warning("P110 session rejected: " + reason);
		closeNow();
	}

	private boolean isPacketEncryptionEnabled()
	{
		return getProtocolProfile().requiresEncryption() || ServerConfig.PACKET_ENCRYPTION;
	}

	private Encryption _encryption = null;
	private String _ip = "N/A";
	private String _accountName;
	private SessionKey _sessionKey;
	private Player _player;
	private ClientHardwareInfoHolder _hardwareInfo;
	private List<CharacterInfoHolder> _charSlotMapping = null;
	private volatile boolean _isDetached = false;
	private boolean _isAuthedGG;
	private boolean _protocolOk;
	private int _protocolVersion;
	private int[][] _trace;
	
	public GameClient(org.l2jmobius.commons.network.Connection<GameClient> connection)
	{
		super(connection);
		_ip = connection.getRemoteAddress();
	}
	
	@Override
	public void onConnected()
	{
		LOGGER_ACCOUNTING.finer("Client connected: " + _ip);
	}
	
	@Override
	public void onDisconnection()
	{
		org.l2jmobius.gameserver.network.protocol.classic110.P110StoreSelection.clear(this);
		LOGGER_ACCOUNTING.finer("Client disconnected: " + this);
		CombatService.connectionEnded(this);
		if (hasFermataCapability(FermataProtocol.NEARBY_NPC_HEALTH))
		{
			NearbyHealthService.disconnected(this);
		}
		
		if (getProtocolProfile() == ProtocolProfile.CLASSIC_110)
			org.l2jmobius.gameserver.network.protocol.classic110.P110Authentication.disconnected(this);
		else
			LoginServerThread.getInstance().sendLogout(_accountName);
		MacroSharing.disconnect(this);
		closeFermataPartyViews();
		if ((_player == null) || !_player.isInOfflineMode())
		{
			Disconnection.of(this).onDisconnection();
		}
		
		_connectionState = ConnectionState.DISCONNECTED;
	}
	
	@Override
	public boolean encrypt(Buffer data, int offset, int size)
	{
		if (isPacketEncryptionEnabled() && (_encryption != null))
		{
			_encryption.encrypt(data, offset, size);
			if (getProtocolProfile().requiresEncryption())
				_classicCryptReady = true;
		}
		
		return true;
	}
	
	@Override
	public boolean decrypt(Buffer data, int offset, int size)
	{
		// Acquire cipher activation before reading the cipher state on the transport thread.
		if (getProtocolProfile().requiresEncryption() && !_classicCryptReady)
		{
			rejectClassicProtocol("Encrypted input before key activation");
			return false;
		}

		if (isPacketEncryptionEnabled() && (_encryption != null))
		{
			_encryption.decrypt(data, offset, size);
		}
		
		return true;
	}
	
	public void closeNow()
	{
		disconnect();
	}
	
	public void close(ServerPacket packet)
	{
		if (packet == null)
		{
			closeNow();
		}
		else
		{
			// Send the close packet.
			sendPacket(packet);
			
			// Wait for packet to be sent.
			ThreadPool.schedule(this::closeNow, 1000);
		}
	}
	
	public byte[] enableCrypt()
	{
		final byte[] key = BlowFishKeygen.getRandomKey();
		if (isPacketEncryptionEnabled())
		{
			_encryption = new Encryption();
			_encryption.setKey(key);
		}
		
		return key;
	}
	
	public Player getPlayer()
	{
		return _player;
	}
	
	public void setPlayer(Player player)
	{
		if (_player != player)
		{
			org.l2jmobius.gameserver.network.protocol.classic110.P110StoreSelection.clear(this);
			CombatService.connectionEnded(this);
			MacroSharing.disconnect(this);
			closeFermataPartyViews();
			_coordinationView.reset();
			_partyPingView.reset();
		}
		
		_player = player;
	}
	
	public ReentrantLock getPlayerLock()
	{
		return _playerLock;
	}
	
	public FloodProtectors getFloodProtectors()
	{
		return _floodProtectors;
	}
	
	public void setGameGuardOk(boolean value)
	{
		_isAuthedGG = value;
	}
	
	public boolean isAuthedGG()
	{
		return _isAuthedGG;
	}
	
	public String getIp()
	{
		return _ip;
	}
	
	public void setAccountName(String accountName)
	{
		_accountName = accountName;
	}
	
	public String getAccountName()
	{
		return _accountName;
	}
	
	public void setSessionId(SessionKey sessionKey)
	{
		_sessionKey = sessionKey;
	}
	
	public SessionKey getSessionId()
	{
		return _sessionKey;
	}
	
	private java.util.concurrent.ScheduledFuture<?> _p110AdenaTask;
	
	public void sendPacket(ServerPacket packet)
	{
		// Packet should never be null.
		if (packet == null)
		{
			LOGGER.warning(TraceUtil.getStackTrace(new Exception()));
			return;
		}
		
		// Native UseItem validates replacement scrolls; the Classic dialog receives its slot acknowledgement separately.
		if ((getProtocolProfile() == ProtocolProfile.CLASSIC_110) && (packet instanceof org.l2jmobius.gameserver.network.serverpackets.ChooseInventoryItem)
			&& org.l2jmobius.gameserver.network.protocol.classic110.P110EnchantPackets.replacing(this))
		{
			org.l2jmobius.gameserver.network.protocol.classic110.P110EnchantPackets.remember(this);
			return;
		}

		// Classic has no Interlude fishing-minigame packets; skip them before the writer (no disconnect, no log).
		// shortcut: Classic fisher gets no minigame and the fish escapes on the native timer, upgrade when the owner picks refuse/auto-resolve/port
		if ((getProtocolProfile() == ProtocolProfile.CLASSIC_110) && ((packet instanceof org.l2jmobius.gameserver.network.serverpackets.ExFishingStartCombat)
			|| (packet instanceof org.l2jmobius.gameserver.network.serverpackets.ExFishingHpRegen)))
		{
			return;
		}

		// Only a negotiated session pays for the Fermata nearby health publication checks.
		final boolean nearbyHealth = hasFermataCapability(FermataProtocol.NEARBY_NPC_HEALTH);
		if (nearbyHealth)
		{
			NearbyHealthService.beforePublication(this, packet);
		}
		
		// Owner decision: these windows are not supported on Classic, so the player simply never receives them.
		if ((getProtocolProfile() == ProtocolProfile.CLASSIC_110) && org.l2jmobius.gameserver.network.protocol.classic110.P110SmallWindowPackets.UNSUPPORTED.contains(packet.getClass()))
		{
			return;
		}

		// Classic SellList must first open the combined merchant window.
		if ((getProtocolProfile() == ProtocolProfile.CLASSIC_110) && (packet instanceof org.l2jmobius.gameserver.network.serverpackets.SellList sell))
		{
			writePacket(org.l2jmobius.gameserver.network.protocol.classic110.P110MerchantPackets.openSell(sell));
		}

		// P110 receives a separate complete roster for every native clan subpledge.
		if ((getProtocolProfile() == ProtocolProfile.CLASSIC_110) && (packet instanceof org.l2jmobius.gameserver.network.serverpackets.PledgeShowMemberListAll clan))
		{
			for (var roster : org.l2jmobius.gameserver.network.protocol.classic110.P110ClanPackets.rosters(clan)) writePacket(roster);
			writePacket(org.l2jmobius.gameserver.network.protocol.classic110.P110ClanPackets.onlineCount((org.l2jmobius.gameserver.model.clan.Clan) org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.value(clan, "_clan"))); // bottom bar clan online number (FPC-875)
			// Clearing the roster also clears Classic's local clan-authority flags.
			if (_player != null) sendPacket(new org.l2jmobius.gameserver.network.serverpackets.UserInfo(_player));
		}
		else if ((getProtocolProfile() == ProtocolProfile.CLASSIC_110) && (packet instanceof org.l2jmobius.gameserver.network.serverpackets.ExOlympiadUserInfo))
		{
			// Freeze actual sides before queued serialization; Classic also needs the participant's own row.
			writePacket(org.l2jmobius.gameserver.network.protocol.classic110.P110OlympiadPackets.status(packet));
			var self = org.l2jmobius.gameserver.network.protocol.classic110.P110OlympiadPackets.selfStatus(packet, _player);
			if (self != null) writePacket(self);
		}
		else
		{
			if (getProtocolProfile() == ProtocolProfile.CLASSIC_110 && org.l2jmobius.gameserver.network.protocol.classic110.P110StoreSelection.isWindow(packet))
			{
				synchronized (this)
				{
					org.l2jmobius.gameserver.network.protocol.classic110.P110StoreSelection.remember(this, packet);
					writePacket(packet);
				}
			}
			else writePacket(packet);
		}

		// A clan member came online, went offline, joined or left: refresh Classic's bottom bar clan online number (FPC-875).
		if ((getProtocolProfile() == ProtocolProfile.CLASSIC_110) && ((packet instanceof org.l2jmobius.gameserver.network.serverpackets.PledgeShowMemberListUpdate) || (packet instanceof org.l2jmobius.gameserver.network.serverpackets.PledgeShowMemberListAdd) || (packet instanceof org.l2jmobius.gameserver.network.serverpackets.PledgeShowMemberListDelete)) && (_player != null) && (_player.getClan() != null))
		{
			writePacket(org.l2jmobius.gameserver.network.protocol.classic110.P110ClanPackets.onlineCount(_player.getClan()));
		}

		// Stock opens/clears the Classic window, so publish the sell pane after it.
		if ((getProtocolProfile() == ProtocolProfile.CLASSIC_110) && (packet instanceof org.l2jmobius.gameserver.network.serverpackets.BuyList) && (_player != null))
		{
			writePacket(org.l2jmobius.gameserver.network.protocol.classic110.P110MerchantPackets.sellPane(new org.l2jmobius.gameserver.network.serverpackets.SellList(_player), false));
		}
		
		if (nearbyHealth)
		{
			NearbyHealthService.afterPublication(this, packet);
		}
		
		if ((getProtocolProfile() == ProtocolProfile.CLASSIC_110) && (packet instanceof org.l2jmobius.gameserver.network.serverpackets.ItemList items))
		{
			writePacket(org.l2jmobius.gameserver.network.protocol.classic110.P110GameplayPackets.questInventory(items));
			org.l2jmobius.gameserver.network.protocol.classic110.P110AutoShots.synchronize(this);
		}

		// Classic inventory weight/capacity has its own immutable companion packet.
		if (getProtocolProfile() == ProtocolProfile.CLASSIC_110)
		{
			var weight = org.l2jmobius.gameserver.network.protocol.classic110.P110InventoryWeight.companion(this, packet);
			if (weight != null) writePacket(weight);
			if ((packet instanceof org.l2jmobius.gameserver.network.serverpackets.ItemList) || (packet instanceof org.l2jmobius.gameserver.network.serverpackets.InventoryUpdate)) scheduleP110Adena();
			var friends = org.l2jmobius.gameserver.network.protocol.classic110.P110FriendPackets.companion(this, packet);
			if (friends != null) writePacket(friends);
			if (packet instanceof org.l2jmobius.gameserver.network.serverpackets.ChooseInventoryItem)
				org.l2jmobius.gameserver.network.protocol.classic110.P110EnchantPackets.remember(this);
		}

		// Run packet implementation.
		packet.runImpl(_player);
		
		// Fermata companions follow their appearance packet. Clients without capabilities pay one field read.
		if (_fermataCapabilities != 0)
		{
			FermataCompanions.afterSend(this, packet);
		}
		if ((getProtocolProfile() == ProtocolProfile.CLASSIC_110) && (packet instanceof org.l2jmobius.gameserver.network.serverpackets.UserInfo))
		{
			Player subject = (Player) org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.value(packet, "_player");
			if (subject != null)
			{
				writePacket(org.l2jmobius.gameserver.network.protocol.classic110.P110ActorPackets.equipment(subject));
				writePacket(org.l2jmobius.gameserver.network.protocol.classic110.P110ActorPackets.abnormal(subject));
				writePacket(org.l2jmobius.gameserver.network.protocol.classic110.P110ActorPackets.cubics(subject));
				if (!_p110BasicActionsSent)
				{
					_p110BasicActionsSent = true;
					writePacket(new org.l2jmobius.gameserver.network.protocol.classic110.P110BasicActions());
				}
			}
		}
	}
	
	/** Classic adena counter: 800 ms debounce like Zaken's updateAdenaAndWeight, snapshot taken when it fires. */
	private synchronized void scheduleP110Adena()
	{
		if (_p110AdenaTask != null)
		{
			_p110AdenaTask.cancel(false);
		}
		_p110AdenaTask = ThreadPool.schedule(this::sendP110Adena, 800);
	}
	
	void sendP110Adena()
	{
		final Player player = _player;
		if ((player != null) && (getProtocolProfile() == ProtocolProfile.CLASSIC_110))
		{
			writePacket(new org.l2jmobius.gameserver.network.protocol.classic110.P110AdenaCount(player));
		}
	}
	
	public void sendPacket(SystemMessageId systemMessageId)
	{
		sendPacket(new SystemMessage(systemMessageId));
	}
	
	public boolean isDetached()
	{
		return _isDetached;
	}
	
	public void setDetached(boolean value)
	{
		if (value)
		{
			CombatService.connectionEnded(this);
			closeFermataPartyViews();
		}
		
		_isDetached = value;
		if (value)
		{
			MacroSharing.disconnect(this);
		}
	}
	
	/**
	 * Method to handle character deletion
	 * @param characterSlot
	 * @return a byte:
	 *         <li>-1: Error: No char was found for such charslot, caught exception, etc...
	 *         <li>0: character is not member of any clan, proceed with deletion
	 *         <li>1: character is member of a clan, but not clan leader
	 *         <li>2: character is clan leader
	 */
	public byte markToDeleteChar(int characterSlot)
	{
		final int objectId = getObjectIdForSlot(characterSlot);
		if (objectId < 0)
		{
			return -1;
		}
		
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement statement = con.prepareStatement("SELECT clanId FROM characters WHERE charId=?"))
		{
			statement.setInt(1, objectId);
			byte answer = 0;
			try (ResultSet rs = statement.executeQuery())
			{
				final int clanId = rs.next() ? rs.getInt(1) : 0;
				if (clanId != 0)
				{
					final Clan clan = ClanTable.getInstance().getClan(clanId);
					if (clan == null)
					{
						answer = 0; // jeezes!
					}
					else if (clan.getLeaderId() == objectId)
					{
						answer = 2;
					}
					else
					{
						answer = 1;
					}
				}
				
				// Setting delete time
				if (answer == 0)
				{
					if (PlayerConfig.DELETE_DAYS == 0)
					{
						deleteCharByObjId(objectId);
					}
					else
					{
						try (PreparedStatement ps2 = con.prepareStatement("UPDATE characters SET deletetime=? WHERE charId=?"))
						{
							ps2.setLong(1, System.currentTimeMillis() + (PlayerConfig.DELETE_DAYS * 86400000L)); // 24*60*60*1000 = 86400000
							ps2.setInt(2, objectId);
							ps2.execute();
						}
					}
					
					// Fermata: deleting a character, immediately or by setting its delete time, releases its retained party slot.
					PartyRetention.deleted(objectId);
					LOGGER_ACCOUNTING.info("Delete, " + objectId + ", " + this);
				}
			}
			
			return answer;
		}
		catch (Exception e)
		{
			LOGGER.log(Level.SEVERE, "Error updating delete time of character.", e);
			return -1;
		}
	}
	
	public void restore(int characterSlot)
	{
		final int objectId = getObjectIdForSlot(characterSlot);
		if (objectId < 0)
		{
			return;
		}
		
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement statement = con.prepareStatement("UPDATE characters SET deletetime=0 WHERE charId=?"))
		{
			statement.setInt(1, objectId);
			statement.execute();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.SEVERE, "Error restoring character.", e);
		}
		
		LOGGER_ACCOUNTING.info("Restore, " + objectId + ", " + this);
	}
	
	public static void deleteCharByObjId(int objectId)
	{
		if (objectId < 0)
		{
			return;
		}
		
		CharInfoTable.getInstance().removeName(objectId);
		
		try (Connection con = DatabaseFactory.getConnection())
		{
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM character_contacts WHERE charId=? OR contactId=?"))
			{
				ps.setInt(1, objectId);
				ps.setInt(2, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM character_friends WHERE charId=? OR friendId=?"))
			{
				ps.setInt(1, objectId);
				ps.setInt(2, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM character_hennas WHERE charId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM character_macroses WHERE charId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM character_quests WHERE charId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM character_recipebook WHERE charId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM character_shortcuts WHERE charId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM character_skills WHERE charId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM character_skills_save WHERE charId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM character_subclasses WHERE charId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM character_summons WHERE ownerId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM heroes WHERE charId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM olympiad_nobles WHERE charId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM seven_signs WHERE charId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM pets WHERE item_obj_id IN (SELECT object_id FROM items WHERE items.owner_id=?)"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM item_attributes WHERE itemId IN (SELECT object_id FROM items WHERE items.owner_id=?)"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM items WHERE owner_id=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM merchant_lease WHERE player_id=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM character_raid_points WHERE charId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM character_recommends WHERE charId=? OR target_id=?"))
			{
				ps.setInt(1, objectId);
				ps.setInt(2, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM character_instance_time WHERE charId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM character_variables WHERE charId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM characters WHERE charId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			if (WeddingConfig.ALLOW_WEDDING)
			{
				try (PreparedStatement ps = con.prepareStatement("DELETE FROM mods_wedding WHERE player1Id = ? OR player2Id = ?"))
				{
					ps.setInt(1, objectId);
					ps.setInt(2, objectId);
					ps.execute();
				}
			}
			
			// Fermata tables, last so that an uninstalled table cannot stop the deletion above.
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM fermata_auto_use WHERE charId=?"))
			{
				ps.setInt(1, objectId);
				ps.execute();
			}
			
			org.l2jmobius.gameserver.fermata.warehouse.WarehouseOrganization.deleteOwner(org.l2jmobius.gameserver.fermata.warehouse.WarehouseOrganization.KIND_PERSONAL, objectId);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.SEVERE, "Error deleting character.", e);
		}
	}
	
	public Player load(int characterSlot)
	{
		final int objectId = getObjectIdForSlot(characterSlot);
		if (objectId < 0)
		{
			return null;
		}
		
		Player player = World.getInstance().getPlayer(objectId);
		if (player != null)
		{
			// exploit prevention, should not happens in normal way
			if (player.isOnlineInt() == 1)
			{
				LOGGER.severe("Attempt of double login: " + player.getName() + "(" + objectId + ") " + _accountName);
			}
			
			if (player.getClient() != null)
			{
				Disconnection.of(player).storeAndDeleteWith(LeaveWorld.STATIC_PACKET);
			}
			else
			{
				player.storeMe();
				player.deleteMe();
			}
			
			return null;
		}
		
		player = Player.load(objectId);
		if (player != null)
		{
			player.getVariables(); // Loads the Classic look before anyone sees the character.
			
			// prevent some values for each login
			player.setRunning(); // running is default
			player.standUp(); // standing is default
			player.refreshOverloaded();
			player.refreshExpertisePenalty();
		}
		else
		{
			LOGGER.severe("Could not restore in slot: " + characterSlot);
		}
		
		return player;
	}
	
	public void setCharSelection(List<CharacterInfoHolder> characters)
	{
		_charSlotMapping = characters;
	}
	
	public CharacterInfoHolder getCharSelection(int charslot)
	{
		if ((_charSlotMapping == null) || (charslot < 0) || (charslot >= _charSlotMapping.size()))
		{
			return null;
		}
		
		return _charSlotMapping.get(charslot);
	}
	
	/**
	 * @param characterSlot
	 * @return
	 */
	private int getObjectIdForSlot(int characterSlot)
	{
		final CharacterInfoHolder info = getCharSelection(characterSlot);
		if (info == null)
		{
			LOGGER.warning(toString() + " tried to delete Character in slot " + characterSlot + " but no characters exits at that slot.");
			return -1;
		}
		
		return info.getObjectId();
	}
	
	public FermataClientPacing getFermataPacing()
	{
		return _fermataPacing;
	}
	
	public void setConnectionState(ConnectionState connectionState)
	{
		if ((_connectionState == ConnectionState.IN_GAME) && (connectionState != ConnectionState.IN_GAME))
		{
			closeFermataPartyViews();
		}
		
		if (connectionState == ConnectionState.AUTHENTICATED) _p110BasicActionsSent = false;
		_connectionState = connectionState;
		
		// Leaving the world ends the Fermata nearby health subscription.
		if ((connectionState != ConnectionState.IN_GAME) && hasFermataCapability(FermataProtocol.NEARBY_NPC_HEALTH))
		{
			NearbyHealthService.close(this);
		}
		
		// The next character on this connection starts with full Shop Browser buckets.
		if (connectionState == ConnectionState.ENTERING)
		{
			_fermataPacing.resetMarket();
		}
		
		if (connectionState != ConnectionState.IN_GAME)
		{
			MacroSharing.disconnect(this);
		}
		
		// Every world entry negotiates the Fermata capabilities again from nothing.
		if ((connectionState == ConnectionState.ENTERING) || (connectionState == ConnectionState.AUTHENTICATED))
		{
			_fermataCapabilities = 0;
			_fermataCapabilitiesNegotiated = false;
		}
	}
	
	/**
	 * Records the one capability selection of the current entering cycle.
	 * @param capabilities the confirmed families
	 * @return {@code false} if this cycle has already negotiated
	 */
	public boolean negotiateFermataCapabilities(int capabilities)
	{
		if (_fermataCapabilitiesNegotiated)
		{
			return false;
		}
		
		_fermataCapabilities = capabilities;
		_fermataCapabilitiesNegotiated = true;
		return true;
	}
	
	public Object getMacroSharingSession()
	{
		return _macroSharingSession;
	}
	
	public void setMacroSharingSession(Object session)
	{
		_macroSharingSession = session;
	}
	
	public CoordinationView coordinationView()
	{
		return _coordinationView;
	}
	
	public PartyPingView partyPingView()
	{
		return _partyPingView;
	}
	
	public RateBudget partyLootBudget()
	{
		return _partyLootBudget;
	}
	
	public LootService.Subscription getPartyLoot()
	{
		return _partyLoot;
	}
	
	public void setPartyLoot(LootService.Subscription subscription)
	{
		_partyLoot = subscription;
	}
	
	public RaidBudget raidStatusBudget()
	{
		return _raidStatusBudget;
	}
	
	/**
	 * Loot and raid subscriptions belong to the connection's stay in the world.
	 */
	private void closeFermataPartyViews()
	{
		LootService.disconnect(this);
		RaidService.disconnect(this);
	}
	
	public boolean hasFermataCapability(int capability)
	{
		return (_fermataCapabilities & capability) == capability;
	}
	
	/**
	 * Limits Fermata equipment previews for this connection.
	 * @param intervalMillis the shortest time between two previews
	 * @return {@code true} if a preview may run now
	 */
	public boolean allowFermataEquipmentPreview(int intervalMillis)
	{
		final long now = System.nanoTime();
		if ((_lastFermataEquipmentPreview != 0) && ((now - _lastFermataEquipmentPreview) < (intervalMillis * 1_000_000L)))
		{
			return false;
		}
		
		_lastFermataEquipmentPreview = now;
		return true;
	}
	
	public CombatService.State getCombatMeterState()
	{
		return _combatMeterState;
	}
	
	public void setCombatMeterState(CombatService.State state)
	{
		_combatMeterState = state;
	}
	
	public SharedReportService.State getSharedReportState()
	{
		return _sharedReportState;
	}
	
	public void setSharedReportState(SharedReportService.State state)
	{
		_sharedReportState = state;
	}
	
	public ConnectionState getConnectionState()
	{
		return _connectionState;
	}
	
	public void setProtocolVersion(int version)
	{
		_protocolVersion = version;
	}
	
	public int getProtocolVersion()
	{
		return _protocolVersion;
	}
	
	public boolean isProtocolOk()
	{
		return _protocolOk;
	}
	
	public void setProtocolOk(boolean value)
	{
		_protocolOk = value;
	}
	
	public void setClientTracert(int[][] tracert)
	{
		_trace = tracert;
	}
	
	public int[][] getTrace()
	{
		return _trace;
	}
	
	public Encryption getEncryption()
	{
		return _encryption;
	}
	
	/**
	 * @return the hardwareInfo
	 */
	public ClientHardwareInfoHolder getHardwareInfo()
	{
		return _hardwareInfo;
	}
	
	/**
	 * @param hardwareInfo
	 */
	public void setHardwareInfo(ClientHardwareInfoHolder hardwareInfo)
	{
		_hardwareInfo = hardwareInfo;
	}
	
	/**
	 * Produces the best possible string representation of this client.
	 */
	@Override
	public String toString()
	{
		try
		{
			final String ip = getIp();
			final ConnectionState state = getConnectionState();
			switch (state)
			{
				case DISCONNECTED:
				{
					if (_accountName != null)
					{
						return "[Account: " + _accountName + " - IP: " + (ip == null ? "disconnected" : ip) + "]";
					}
					
					return "[IP: " + (ip == null ? "disconnected" : ip) + "]";
				}
				case CONNECTED:
				{
					return "[IP: " + (ip == null ? "disconnected" : ip) + "]";
				}
				case AUTHENTICATED:
				{
					return "[Account: " + _accountName + " - IP: " + (ip == null ? "disconnected" : ip) + "]";
				}
				case ENTERING:
				case IN_GAME:
				{
					return "[Character: " + (_player == null ? "disconnected" : _player.getName() + "[" + _player.getObjectId() + "]") + " - Account: " + _accountName + " - IP: " + (ip == null ? "disconnected" : ip) + "]";
				}
				default:
				{
					throw new IllegalStateException("Missing state on switch.");
				}
			}
		}
		catch (NullPointerException e)
		{
			return "[Character read failed due to disconnect]";
		}
	}
}
