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
package org.l2jmobius.gameserver.model.groups;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Future;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.config.custom.ClassBalanceConfig;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.config.custom.PremiumSystemConfig;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.managers.DuelManager;
import org.l2jmobius.gameserver.managers.ItemManager;
import org.l2jmobius.gameserver.managers.PcCafePointsManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.actor.Attackable;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchRoomList;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.sevensigns.DimensionalRift;
import org.l2jmobius.gameserver.model.sevensigns.SevenSignsFestival;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.modules.ModuleLoot;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.ExCloseMPCC;
import org.l2jmobius.gameserver.network.serverpackets.ExOpenMPCC;
import org.l2jmobius.gameserver.network.serverpackets.PartyMemberPosition;
import org.l2jmobius.gameserver.network.serverpackets.PartySmallWindowAdd;
import org.l2jmobius.gameserver.network.serverpackets.PartySmallWindowAll;
import org.l2jmobius.gameserver.network.serverpackets.PartySmallWindowDelete;
import org.l2jmobius.gameserver.network.serverpackets.PartySmallWindowDeleteAll;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2jmobius.gameserver.taskmanagers.GameTimeTaskManager;
import org.l2jmobius.gameserver.util.LocationUtil;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.fermata.combatmeter.CombatScope;
import org.l2jmobius.gameserver.fermata.coordination.CoordinationScope;
import org.l2jmobius.gameserver.fermata.coordination.CoordinationService;
import org.l2jmobius.gameserver.fermata.partyloot.Ledger;
import org.l2jmobius.gameserver.fermata.partyloot.PartyLootLedger;
import org.l2jmobius.gameserver.fermata.partypresence.PartyPresence;
import org.l2jmobius.gameserver.fermata.partypresence.PartyRetention;
import org.l2jmobius.gameserver.fermata.partypresence.PartyRoster;
import org.l2jmobius.gameserver.fermata.raidstatus.RaidService;

/**
 * This class serves as a container for player parties.
 * @author nuocnam
 */
public class Party extends AbstractPlayerGroup
{
	private static final Logger LOGGER = Logger.getLogger(Party.class.getName());
	
	// @formatter:off
	private static final double[] BONUS_EXP_SP =
	{
		1.0, 1.30, 1.39, 1.50, 1.54, 1.58, 1.63, 1.67, 1.72
	};
	// @formatter:on
	
	private static final Duration PARTY_POSITION_BROADCAST_INTERVAL = Duration.ofSeconds(12);
	
	private final List<Player> _members = new CopyOnWriteArrayList<>();
	private boolean _pendingInvitation = false;
	private long _pendingInviteTimeout;
	private int _partyLvl = 0;
	private PartyDistributionType _distributionType = PartyDistributionType.FINDERS_KEEPERS;
	private int _itemLastLoot = 0;
	private CommandChannel _commandChannel = null;
	private DimensionalRift _dr;
	private Future<?> _positionBroadcastTask = null;
	protected PartyMemberPosition _positionPacket;
	private boolean _disbanding = false;
	
	// Fermata: retained party presence (null roster: Mobius's normal party rules), loot history and coordination.
	private static final AtomicInteger FERMATA_ID_SEQUENCE = new AtomicInteger();
	private final int _fermataId = FERMATA_ID_SEQUENCE.incrementAndGet();
	private final PartyRoster<Player> _roster = FermataConfig.KEEP_OFFLINE_PARTY_MEMBERS ? new PartyRoster<>() : null;
	private volatile List<Player> _onlineMembers = List.of();
	private volatile int _retainedLeaderId;
	private volatile String _retainedLeaderName;
	private AtomicBoolean _presenceLease = new AtomicBoolean();
	private volatile PartyLootLedger _lootLedger;
	private volatile CoordinationScope _coordination;
	
	/**
	 * Construct a new Party object with a single member - the leader.
	 * @param leader the leader of this party
	 * @param partyDistributionType the item distribution rule of this party
	 */
	public Party(Player leader, PartyDistributionType partyDistributionType)
	{
		_members.add(leader);
		_partyLvl = leader.getLevel();
		_distributionType = partyDistributionType;
		refreshOnlineMembers();
	}
	
	/**
	 * Check if another player can start invitation process.
	 * @return {@code true} if this party waits for a response on an invitation, {@code false} otherwise
	 */
	public boolean getPendingInvitation()
	{
		return _pendingInvitation;
	}
	
	/**
	 * Set invitation process flag and store time for expiration.<br>
	 * Happens when a player joins party or declines to join.
	 * @param value the pending invitation state to set
	 */
	public void setPendingInvitation(boolean value)
	{
		_pendingInvitation = value;
		_pendingInviteTimeout = GameTimeTaskManager.getInstance().getGameTicks() + (Player.REQUEST_TIMEOUT * GameTimeTaskManager.TICKS_PER_SECOND);
	}
	
	/**
	 * Check if a player invitation request is expired.
	 * @return {@code true} if time is expired, {@code false} otherwise
	 * @see org.l2jmobius.gameserver.model.actor.Player#isRequestExpired()
	 */
	public boolean isInvitationRequestExpired()
	{
		return _pendingInviteTimeout <= GameTimeTaskManager.getInstance().getGameTicks();
	}
	
	/**
	 * Whether a party member may take a share of loot / adena. AI members (recruited phantoms and support
	 * buddies) are excluded by default so drops and adena stay with the real player(s); opt them in with
	 * FakePlayerPartyLootShare. A real player on autopilot and a Living Population bot (which lives on its own loot)
	 * always take their share.
	 * Modules can overrule this through ModuleLoot.
	 * @param member the party member to test
	 * @param itemId the item being shared (Inventory.ADENA_ID for the adena split)
	 * @return {@code true} if the member is loot-eligible
	 */
	private boolean isLootEligible(Player member, int itemId)
	{
		final PhantomManager phantoms = PhantomManager.getInstance();
		return ModuleLoot.mayShare(member, this, itemId, FakePlayersConfig.FAKE_PLAYER_PARTY_LOOT_SHARE || !phantoms.isPhantom(member) || phantoms.isAutopilot(member) || phantoms.isLivingPopulation(member));
	}

	/**
	 * Get a random member from this party.
	 * @param itemId the ID of the item for which the member must have inventory space
	 * @param target the object of which the member must be within a certain range (must not be null)
	 * @return a random member from this party or {@code null} if none of the members have inventory space for the specified item
	 */
	private Player getCheckedRandomMember(int itemId, Creature target)
	{
		final List<Player> availableMembers = new ArrayList<>();
		for (Player member : getMembers())
		{
			if (isLootEligible(member, itemId) && member.getInventory().validateCapacityByItemId(itemId) && LocationUtil.checkIfInRange(PlayerConfig.ALT_PARTY_RANGE, target, member, true))
			{
				availableMembers.add(member);
			}
		}
		
		return !availableMembers.isEmpty() ? availableMembers.get(Rnd.get(availableMembers.size())) : null;
	}
	
	/**
	 * get next item looter
	 * @param itemId
	 * @param target
	 * @return
	 */
	private Player getCheckedNextLooter(int itemId, Creature target)
	{
		for (int i = 0; i < getMemberCount(); i++)
		{
			if (++_itemLastLoot >= getMemberCount())
			{
				_itemLastLoot = 0;
			}
			
			Player member;
			try
			{
				member = getMembers().get(_itemLastLoot);
				if (isLootEligible(member, itemId) && member.getInventory().validateCapacityByItemId(itemId) && LocationUtil.checkIfInRange(PlayerConfig.ALT_PARTY_RANGE, target, member, true))
				{
					return member;
				}
			}
			catch (Exception e)
			{
				// continue, take another member if this just logged off
			}
		}
		
		return null;
	}
	
	/**
	 * get next item looter
	 * @param player
	 * @param itemId
	 * @param spoil
	 * @param target
	 * @return
	 */
	private Player getActualLooter(Player player, int itemId, boolean spoil, Creature target)
	{
		Player looter = null;
		
		switch (_distributionType)
		{
			case RANDOM:
			{
				if (!spoil)
				{
					looter = getCheckedRandomMember(itemId, target);
				}
				break;
			}
			case RANDOM_INCLUDING_SPOIL:
			{
				looter = getCheckedRandomMember(itemId, target);
				break;
			}
			case BY_TURN:
			{
				if (!spoil)
				{
					looter = getCheckedNextLooter(itemId, target);
				}
				break;
			}
			case BY_TURN_INCLUDING_SPOIL:
			{
				looter = getCheckedNextLooter(itemId, target);
				break;
			}
		}
		
		return looter != null ? looter : player;
	}
	
	/**
	 * Broadcasts UI update and User Info for new party leader.
	 */
	public void broadcastToPartyMembersNewLeader()
	{
		for (Player member : _members)
		{
			if (member != null)
			{
				member.sendPacket(PartySmallWindowDeleteAll.STATIC_PACKET);
				member.sendPacket(new PartySmallWindowAll(member, this));
				member.broadcastUserInfo();
			}
		}
		
		refreshPartyEffectIcons();
	}
	
	/**
	 * Resends the party buff icons of all members and their summons, cleared on the client by PartySmallWindowDeleteAll.
	 */
	public void refreshPartyEffectIcons()
	{
		for (Player member : _members)
		{
			if (member != null)
			{
				member.updateEffectIcons(true);
				final Summon summon = member.getSummon();
				if (summon != null)
				{
					summon.updateEffectIcons();
				}
			}
		}
	}
	
	/**
	 * Send a Server->Client packet to all other Player of the Party.
	 * @param player
	 * @param packet
	 */
	public void broadcastToPartyMembers(Player player, ServerPacket packet)
	{
		for (Player member : _members)
		{
			if ((member != null) && (member.getObjectId() != player.getObjectId()))
			{
				member.sendPacket(packet);
			}
		}
	}
	
	/**
	 * adds new member to party
	 * @param player
	 */
	public void addPartyMember(Player player)
	{
		mutate(() -> addPartyMemberImpl(player));
	}
	
	private void addPartyMemberImpl(Player player)
	{
		if (_members.contains(player))
		{
			return;
		}
		
		// Fermata: a retained slot is reserved before the member joins.
		if ((_roster != null) && !reserveMember(player))
		{
			if (player.getParty() == this)
			{
				player.setParty(null);
			}
			
			return;
		}
		
		// add player to party
		CombatScope.partyChanging(this);
		CombatScope.membershipChanging(player);
		_members.add(player);
		memberJoined(player);
		
		// sends new member party window for all members
		// we do all actions before adding member to a list, this speeds things up a little
		player.sendPacket(new PartySmallWindowAll(player, this));
		
		// sends pets/summons of party members
		// for (Player pMember : _members)
		// {
		// if ((pMember != null) && pMember.hasSummon())
		// {
		// player.sendPacket(new ExPartyPetWindowAdd(pMember.getSummon()));
		// }
		// }
		
		SystemMessage msg = new SystemMessage(SystemMessageId.YOU_HAVE_JOINED_S1_S_PARTY);
		msg.addString(getLeader().getName());
		player.sendPacket(msg);
		
		msg = new SystemMessage(SystemMessageId.S1_HAS_JOINED_THE_PARTY);
		msg.addString(player.getName());
		broadcastToPartyMembers(player, msg);
		
		for (Player member : _members)
		{
			if (member != player)
			{
				member.sendPacket(new PartySmallWindowAdd(player, this));
			}
		}
		
		// send the position of all party members to the new party member
		// player.sendPacket(new PartyMemberPosition(this));
		// send the position of the new party member to all party members (except the new one - he knows his own position)
		// broadcastToPartyMembers(player, new PartyMemberPosition(this));
		
		// if member has pet/summon add it to other as well
		// if (player.hasSummon())
		// {
		// broadcastPacket(new ExPartyPetWindowAdd(player.getSummon()));
		// }
		
		// adjust party level
		if (player.getLevel() > _partyLvl)
		{
			_partyLvl = player.getLevel();
		}
		
		// update partySpelled
		Summon summon;
		for (Player member : _members)
		{
			if (member != null)
			{
				member.updateEffectIcons(true); // update party icons only
				summon = member.getSummon();
				member.broadcastUserInfo();
				if (summon != null)
				{
					summon.updateEffectIcons();
				}
			}
		}
		
		if (isInDimensionalRift())
		{
			_dr.partyMemberInvited();
		}
		
		// open the CCInformationwindow
		if (isInCommandChannel())
		{
			player.sendPacket(ExOpenMPCC.STATIC_PACKET);
		}
		
		startPositionBroadcast();
		publishPresence();
		CoordinationService.partyChanged(this);
	}
	
	private void startPositionBroadcast()
	{
		if (_positionBroadcastTask == null)
		{
			_positionBroadcastTask = ThreadPool.scheduleAtFixedRate(() ->
			{
				if (_positionPacket == null)
				{
					_positionPacket = new PartyMemberPosition(this);
				}
				else
				{
					_positionPacket.reuse(this);
				}
				
				broadcastPacket(_positionPacket);
			}, PARTY_POSITION_BROADCAST_INTERVAL.toMillis() / 2, PARTY_POSITION_BROADCAST_INTERVAL.toMillis());
		}
	}
	
	/**
	 * Removes a party member using its name.
	 * @param name player the player to be removed from the party.
	 * @param type the message type {@link PartyMessageType}.
	 */
	public void removePartyMember(String name, PartyMessageType type)
	{
		// Fermata: the leader can oust an offline member by name.
		if (_roster != null)
		{
			for (PartyRoster.Member<Player> member : _roster.members())
			{
				if ((member.binding() == null) && member.identity().name().equalsIgnoreCase(name))
				{
					removeRetainedMember(member.identity().id());
					return;
				}
			}
		}
		
		removePartyMember(getPlayerByName(name), type);
	}
	
	/**
	 * Removes a party member instance.
	 * Living World: serialize departures so concurrent bot goodbyes keep their packet recipients.
	 * @param player the player to be removed from the party.
	 * @param type the message type {@link PartyMessageType}.
	 */
	public synchronized void removePartyMember(Player player, PartyMessageType type)
	{
		mutate(() -> removePartyMemberImpl(player, type));
	}
	
	private void removePartyMemberImpl(Player player, PartyMessageType type)
	{
		if (_members.contains(player))
		{
			// Fermata: leaving the world keeps the party slot. Ordinary world cleanup calls this with DISCONNECTED.
			if ((_roster != null) && !_disbanding && (type == PartyMessageType.DISCONNECTED) && !isServerDriven(player))
			{
				retireMember(player);
				return;
			}
			
			final boolean isLeader = isLeader(player);
			if (!_disbanding && ((getRetainedMemberCount() == 2) || (isLeader && !PlayerConfig.ALT_LEAVE_PARTY_LEADER && (type != PartyMessageType.DISCONNECTED))))
			{
				disbandParty();
				return;
			}
			
			CombatScope.partyChanging(this);
			_members.remove(player);
			memberRemoved(player);
			recalculatePartyLevel();
			
			if (player.isFestivalParticipant())
			{
				SevenSignsFestival.getInstance().updateParticipants(player, this);
			}
			
			if (player.isInDuel())
			{
				DuelManager.getInstance().onRemoveFromParty(player);
			}
			
			try
			{
				// Channeling a player!
				if (player.isChanneling() && (player.getSkillChannelizer().hasChannelized()))
				{
					player.abortCast();
				}
				else if (player.isChannelized())
				{
					player.getSkillChannelized().abortChannelization();
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "", e);
			}
			
			SystemMessage msg;
			if (type == PartyMessageType.EXPELLED)
			{
				player.sendPacket(SystemMessageId.YOU_HAVE_BEEN_EXPELLED_FROM_THE_PARTY);
				msg = new SystemMessage(SystemMessageId.S1_WAS_EXPELLED_FROM_THE_PARTY);
				msg.addString(player.getName());
				broadcastPacket(msg);
			}
			else if ((type == PartyMessageType.LEFT) || (type == PartyMessageType.DISCONNECTED))
			{
				player.sendPacket(SystemMessageId.YOU_HAVE_WITHDRAWN_FROM_THE_PARTY);
				msg = new SystemMessage(SystemMessageId.S1_HAS_LEFT_THE_PARTY);
				msg.addString(player.getName());
				broadcastPacket(msg);
			}
			
			// UI update.
			player.sendPacket(PartySmallWindowDeleteAll.STATIC_PACKET);
			player.setParty(null);
			broadcastPacket(new PartySmallWindowDelete(player));
			
			// if (player.hasSummon())
			// {
			// broadcastPacket(new ExPartyPetWindowDelete(player.getSummon()));
			// }
			
			if (isInDimensionalRift())
			{
				_dr.partyMemberExited(player);
			}
			
			// Close the CCInfoWindow
			if (isInCommandChannel())
			{
				player.sendPacket(new ExCloseMPCC());
			}
			
			if (isLeader && (_members.size() > (_roster == null ? 1 : 0)) && (PlayerConfig.ALT_LEAVE_PARTY_LEADER || (type == PartyMessageType.DISCONNECTED)))
			{
				msg = new SystemMessage(SystemMessageId.S1_HAS_BECOME_THE_PARTY_LEADER);
				msg.addString(getLeader().getName());
				broadcastPacket(msg);
				broadcastToPartyMembersNewLeader();
			}
			else if (isDissolved())
			{
				if (isInCommandChannel())
				{
					// delete the whole command channel when the party who opened the channel is disbanded
					if (_commandChannel.getLeader().getObjectId() == getLeader().getObjectId())
					{
						_commandChannel.disbandChannel();
					}
					else
					{
						_commandChannel.removeParty(this);
					}
				}
				
				final Player leader = getLeader();
				if (leader != null)
				{
					leader.sendPacket(PartySmallWindowDeleteAll.STATIC_PACKET);
					leader.setParty(null);
					if (leader.isInDuel())
					{
						DuelManager.getInstance().onRemoveFromParty(leader);
					}
					
					CoordinationService.synchronize(leader);
				}
				
				if (_positionBroadcastTask != null)
				{
					_positionBroadcastTask.cancel(false);
					_positionBroadcastTask = null;
				}
				
				_members.clear();
				refreshOnlineMembers();
			}
			
			// Fermata: the remaining members hear about the change, and the leaver goes back to a solo coordination scope.
			if ((_roster != null) && !_disbanding)
			{
				electConnectedLeader();
				if (_commandChannel != null)
				{
					_commandChannel.electConnectedLeader();
				}
				
				refreshPositionBroadcast();
			}
			
			if (isLeader && !_disbanding)
			{
				CoordinationService.leadershipChanged(this);
			}
			
			if (!_disbanding)
			{
				publishPresence();
				CoordinationService.partyChanged(this);
			}
			
			CoordinationService.synchronize(player);
		}
	}
	
	/**
	 * Disperse a party and send a message to all its members.
	 */
	public synchronized void disbandParty()
	{
		mutate(this::disbandPartyImpl);
	}
	
	private void disbandPartyImpl()
	{
		_disbanding = true;
		
		// Fermata: disband releases every reservation, and every connected member gets the empty presence snapshot.
		if (_roster != null)
		{
			for (PartyRoster.Member<Player> member : _roster.members())
			{
				PartyRetention.release(member.identity().id(), this);
			}
			
			_roster.clear();
			PartyPresence.clearAll(this);
			
			// Dormant members never reach the channel cleanup further down, so the channel is settled first.
			if (_commandChannel != null)
			{
				if (_commandChannel.isLeader(getLeader()))
				{
					_commandChannel.disbandChannel();
				}
				else
				{
					_commandChannel.removeParty(this);
				}
			}
		}
		
		if (_lootLedger != null)
		{
			_lootLedger.close();
		}
		
		CoordinationService.disband(this);
		broadcastPacket(new SystemMessage(SystemMessageId.THE_PARTY_HAS_DISPERSED));
		for (Player member : _members)
		{
			if (member != null)
			{
				removePartyMember(member, PartyMessageType.NONE);
			}
		}
	}
	
	/**
	 * Change party leader (used for string arguments)
	 * @param name the name of the player to set as the new party leader
	 */
	public void changePartyLeader(String name)
	{
		setLeader(getPlayerByName(name));
	}
	
	@Override
	public void setLeader(Player player)
	{
		mutate(() -> setLeaderImpl(player));
	}
	
	private void setLeaderImpl(Player player)
	{
		// Fermata: an offline member cannot lead.
		if ((_roster != null) && !isConnected(player))
		{
			return;
		}
		
		if ((player != null) && !player.isInDuel())
		{
			if (_members.contains(player))
			{
				if (isLeader(player))
				{
					player.sendPacket(SystemMessageId.SLOW_DOWN_YOU_ARE_ALREADY_THE_PARTY_LEADER);
				}
				else
				{
					// Swap party members
					final Player temp = getLeader();
					final int p1 = _members.indexOf(player);
					_members.set(0, player);
					_members.set(p1, temp);
					SystemMessage msg = new SystemMessage(SystemMessageId.S1_HAS_BECOME_THE_PARTY_LEADER);
					msg.addString(getLeader().getName());
					broadcastPacket(msg);
					broadcastToPartyMembersNewLeader();
					if (isInCommandChannel() && _commandChannel.isLeader(temp))
					{
						_commandChannel.setLeader(getLeader());
						msg = new SystemMessage(SystemMessageId.COMMAND_CHANNEL_AUTHORITY_HAS_BEEN_TRANSFERRED_TO_S1);
						msg.addString(_commandChannel.getLeader().getName());
						_commandChannel.broadcastPacket(msg);
					}
					
					if (player.isInPartyMatchRoom())
					{
						PartyMatchRoomList.getInstance().getPlayerRoom(player).changeLeader(player);
					}
					
					CoordinationService.leadershipChanged(this);
					publishPresence();
					CoordinationService.partyChanged(this);
				}
			}
			else
			{
				player.sendPacket(SystemMessageId.YOU_MAY_ONLY_TRANSFER_PARTY_LEADERSHIP_TO_ANOTHER_MEMBER_OF_THE_PARTY);
			}
		}
	}
	
	/**
	 * Finds a player in the party by their name.
	 * @param name The name of the player to find.
	 * @return The player with the matching name, or {@code null} if no player with that name is in the party.
	 */
	public Player getPlayerByName(String name)
	{
		for (Player member : _members)
		{
			if (member.getName().equalsIgnoreCase(name))
			{
				return member;
			}
		}
		
		return null;
	}
	
	/**
	 * Distributes an item to party members.
	 * @param player The player initiating the distribution.
	 * @param item The item to be distributed.
	 */
	public void distributeItem(Player player, Item item)
	{
		if (item.getId() == Inventory.ADENA_ID)
		{
			distributeAdena(player, item.getCount(), player, Ledger.Source.PICKUP, 0);
			ItemManager.destroyItem(ItemProcessType.LOOT, item, player, null);
			return;
		}
		
		final Player target = getActualLooter(player, item.getId(), false, player);
		final PartyLootLedger.Credit credit = PartyLootLedger.capture(item);
		target.addItem(ItemProcessType.LOOT, item, player, true);
		recordLoot(target, credit, Ledger.Destination.PLAYER);
		
		// Send messages to other party members about reward
		if (item.getCount() > 1)
		{
			final SystemMessage msg = new SystemMessage(SystemMessageId.S1_HAS_OBTAINED_S3_S2);
			msg.addString(target.getName());
			msg.addItemName(item);
			msg.addInt(item.getCount());
			broadcastToPartyMembers(target, msg);
		}
		else
		{
			final SystemMessage msg = new SystemMessage(SystemMessageId.S1_HAS_OBTAINED_S2);
			msg.addString(target.getName());
			msg.addItemName(item);
			broadcastToPartyMembers(target, msg);
		}
	}
	
	/**
	 * Distributes item loot between party members.
	 * @param player the reference player
	 * @param itemId the item ID
	 * @param itemCount the item count
	 * @param spoil {@code true} if it's spoil loot
	 * @param target the NPC target
	 */
	public void distributeItem(Player player, int itemId, int itemCount, boolean spoil, Attackable target)
	{
		if (itemId == Inventory.ADENA_ID)
		{
			distributeAdena(player, itemCount, target, spoil ? Ledger.Source.SPOIL : Ledger.Source.DROP, target.getId());
			return;
		}
		
		final Player looter = getActualLooter(player, itemId, spoil, target);
		if (looter.addItem(spoil ? ItemProcessType.SWEEP : ItemProcessType.LOOT, itemId, itemCount, target, true) != null)
		{
			final PartyLootLedger ledger = _lootLedger;
			if (ledger != null)
			{
				ledger.received(looter, itemId, itemCount, spoil ? Ledger.Source.SPOIL : Ledger.Source.DROP, target.getId());
			}
		}
		
		// Send messages to other party members about reward
		if (itemCount > 1)
		{
			final SystemMessage msg = spoil ? new SystemMessage(SystemMessageId.S1_HAS_OBTAINED_S3_S2_BY_USING_SWEEPER) : new SystemMessage(SystemMessageId.S1_HAS_OBTAINED_S3_S2);
			msg.addString(looter.getName());
			msg.addItemName(itemId);
			msg.addInt(itemCount);
			broadcastToPartyMembers(looter, msg);
		}
		else
		{
			final SystemMessage msg = spoil ? new SystemMessage(SystemMessageId.S1_HAS_OBTAINED_S2_BY_USING_SWEEPER) : new SystemMessage(SystemMessageId.S1_HAS_OBTAINED_S2);
			msg.addString(looter.getName());
			msg.addItemName(itemId);
			broadcastToPartyMembers(looter, msg);
		}
	}
	
	/**
	 * Method overload for {@link Party#distributeItem(Player, int, int, boolean, Attackable)}
	 * @param player the reference player
	 * @param item the item holder
	 * @param spoil {@code true} if it's spoil loot
	 * @param target the NPC target
	 */
	public void distributeItem(Player player, ItemHolder item, boolean spoil, Attackable target)
	{
		// FERMATA-ADAPT: the spoil receipt relies on the Sweeper script (not in this Java tree) calling this overload for a party. Check dist's Sweeper handler.
		distributeItem(player, item.getId(), item.getCount(), spoil, target);
	}
	
	/**
	 * Distribute adena to party members who are in range of the target.
	 * @param player The player responsible for the kill or loot (used as reference).
	 * @param adena Total amount of adena to distribute.
	 * @param target The target creature (used for range checking).
	 */
	public void distributeAdena(Player player, int adena, Creature target)
	{
		final boolean npc = target instanceof Attackable;
		distributeAdena(player, adena, target, npc ? Ledger.Source.DROP : Ledger.Source.PICKUP, npc ? target.getId() : 0);
	}
	
	private void distributeAdena(Player player, int adena, Creature target, Ledger.Source source, int npcTemplate)
	{
		// List to collect party members eligible to receive adena.
		final List<Player> toReward = new LinkedList<>();
		
		// Iterate over all party members to find those within the allowed party range of the target.
		for (Player member : getMembers())
		{
			if (isLootEligible(member, Inventory.ADENA_ID) && LocationUtil.checkIfInRange(PlayerConfig.ALT_PARTY_RANGE, target, member, true))
			{
				toReward.add(member); // Add eligible member to the reward list.
			}
		}
		
		if (adena <= 0)
		{
			return;
		}
		// Nobody eligible (module loot rules can exclude every member): the looter keeps it, as the item picks do, rather than it vanishing.
		if (toReward.isEmpty())
		{
			toReward.add(player);
		}
		
		final int baseShare = adena / toReward.size(); // Calculate the base share of adena each eligible member will receive.
		final int remainder = adena % toReward.size(); // Calculate the leftover adena that can't be evenly split (remainder).
		final Map<Player, Integer> adenaDistribution = new HashMap<>(); // Map to track how much adena each member will receive.
		
		// Assign the base share to every eligible member initially.
		for (Player member : toReward)
		{
			adenaDistribution.put(member, baseShare);
		}
		
		// Distribute the leftover adena (1 adena each) to some members starting from a random index.
		if (remainder > 0)
		{
			final int randomIndex = Rnd.get(toReward.size());
			for (int i = 0; i < remainder; i++)
			{
				final Player member = toReward.get((randomIndex + i) % toReward.size());
				adenaDistribution.put(member, adenaDistribution.get(member) + 1); // Increase the member's share by 1 to include remainder.
			}
		}
		
		// Finally, give each member their total calculated adena amount.
		for (Entry<Player, Integer> entry : adenaDistribution.entrySet())
		{
			final int amount = entry.getValue();
			if (amount > 0)
			{
				// Add adena to the player's inventory and send message.
				final Player member = entry.getKey();
				final int before = member.getAdena();
				member.addAdena(ItemProcessType.LOOT, amount, player, true);
				
				// Fermata: record the amount actually credited, which the adena cap can reduce.
				final PartyLootLedger ledger = _lootLedger;
				final int credited = member.getAdena() - before;
				if ((ledger != null) && (credited > 0))
				{
					ledger.received(member, Inventory.ADENA_ID, credited, source, npcTemplate);
				}
			}
		}
	}
	
	/**
	 * Distribute Experience and SP rewards to Player Party members in the known area of the last attacker.<br>
	 * <br>
	 * <b><u>Actions</u>:</b>
	 * <li>Get the Player owner of the Servitor (if necessary)</li>
	 * <li>Calculate the Experience and SP reward distribution rate</li>
	 * <li>Add Experience and SP to the Player</li><br>
	 * @param xpRewardValue The Experience reward to distribute
	 * @param spRewardValue The SP reward to distribute
	 * @param rewardedMembers The list of Player to reward
	 * @param topLvl
	 * @param partyDmg
	 * @param target
	 */
	public void distributeXpAndSp(double xpRewardValue, double spRewardValue, List<Player> rewardedMembers, int topLvl, long partyDmg, Attackable target)
	{
		final List<Player> validMembers = getValidMembers(rewardedMembers, topLvl, target);
		double xpReward = xpRewardValue * getExpBonus(validMembers.size());
		double spReward = spRewardValue * getSpBonus(validMembers.size());
		int sqLevelSum = 0;
		int averagePartyMemberLevel = 0;
		for (Player member : validMembers)
		{
			sqLevelSum += member.getLevel() * member.getLevel();
			averagePartyMemberLevel += member.getLevel();
		}
		
		averagePartyMemberLevel /= Math.max(1, validMembers.size());
		
		final float vitalityPoints = (target.getVitalityPoints(averagePartyMemberLevel, partyDmg) * RatesConfig.RATE_PARTY_XP) / validMembers.size();
		final boolean useVitalityRate = target.useVitalityRate();
		for (Player member : rewardedMembers)
		{
			if (member.isDead())
			{
				continue;
			}
			
			// Calculate and add the EXP and SP reward to the member
			if (validMembers.contains(member))
			{
				// The servitor penalty
				final float penalty = member.hasServitor() ? member.getSummon().asServitor().getExpMultiplier() : 1;
				final double sqLevel = member.getLevel() * member.getLevel();
				final double preCalculation = (sqLevel / sqLevelSum) * penalty;
				
				// Add the XP/SP points to the requested party member
				double addexp = Math.round(member.calcStat(Stat.EXPSP_RATE, xpReward * preCalculation, target, null));
				final double addsp = member.calcStat(Stat.EXPSP_RATE, spReward * preCalculation, target, null);
				addexp = calculateExpSpPartyCutoff(member.asPlayer(), topLvl, addexp, addsp, useVitalityRate);
				if (addexp > 0)
				{
					member.updateVitalityPoints(vitalityPoints, true, false);
					PcCafePointsManager.getInstance().givePcCafePoint(member, addexp);
				}
			}
			else
			{
				member.addExpAndSp(0, 0);
			}
		}
	}
	
	private double calculateExpSpPartyCutoff(Player player, int topLvl, double addExpValue, double addSpValue, boolean vit)
	{
		double addExp = addExpValue * ClassBalanceConfig.EXP_AMOUNT_MULTIPLIERS[player.getPlayerClass().getId()];
		addExp *= LivingPopulationManager.getInstance().hotExpMultiplier(player); // Living World: a live bot's share as its cold hunting earns it
		double addSp = addSpValue * ClassBalanceConfig.SP_AMOUNT_MULTIPLIERS[player.getPlayerClass().getId()];
		
		// Premium rates
		if (player.hasPremiumStatus())
		{
			addExp *= PremiumSystemConfig.PREMIUM_RATE_XP;
			addSp *= PremiumSystemConfig.PREMIUM_RATE_SP;
		}
		
		double xp = addExp;
		double sp = addSp;
		if (PlayerConfig.PARTY_XP_CUTOFF_METHOD == PartyExpType.HIGHFIVE)
		{
			int i = 0;
			final int levelDiff = topLvl - player.getLevel();
			for (int[] gap : PlayerConfig.PARTY_XP_CUTOFF_GAPS)
			{
				if ((levelDiff >= gap[0]) && (levelDiff <= gap[1]))
				{
					xp = (addExp * PlayerConfig.PARTY_XP_CUTOFF_GAP_PERCENTS[i]) / 100;
					sp = (addSp * PlayerConfig.PARTY_XP_CUTOFF_GAP_PERCENTS[i]) / 100;
					player.addExpAndSp(xp, sp, vit);
					break;
				}
				
				i++;
			}
		}
		else
		{
			player.addExpAndSp(addExp, addSp, vit);
		}
		
		return xp;
	}
	
	/**
	 * refresh party level
	 */
	public void recalculatePartyLevel()
	{
		int newLevel = 0;
		for (Player member : getMembers())
		{
			if (member == null)
			{
				_members.remove(member);
				continue;
			}
			
			if (member.getLevel() > newLevel)
			{
				newLevel = member.getLevel();
			}
		}
		
		_partyLvl = newLevel;
	}
	
	private List<Player> getValidMembers(List<Player> members, int topLvl, Attackable target)
	{
		// Phantom party members (buddies / recruited fake players) are clientless and by default must not take a
		// share of XP/SP - otherwise they'd both steal a cut and shrink the real player's by inflating the
		// level-sum split. Exclude them whenever at least one real (client-connected) player remains to be
		// rewarded. Opt in to a "realistic" split (AI counts toward the XP share) via FakePlayerPartyExpShare.
		// Party companions (PhantomManager.addCompanion) always get their share.
		if (!FakePlayersConfig.FAKE_PLAYER_PARTY_EXP_SHARE)
		{
			boolean hasRealMember = false;
			for (Player member : members)
			{
				if (member.getClient() != null)
				{
					hasRealMember = true;
					break;
				}
			}
			if (hasRealMember)
			{
				final List<Player> realMembers = new ArrayList<>(members.size());
				for (Player member : members)
				{
					// A party companion is a real player's own character run clientless, and a simulation (livingpop) bot is a persistent
					// character: both share XP like a person. Only the ambient phantoms stay out of the split.
					if ((member.getClient() != null) || PhantomManager.getInstance().isCompanion(member) || PhantomManager.getInstance().isLivingPopulation(member))
					{
						realMembers.add(member);
					}
				}
				members = realMembers;
			}
		}

		final List<Player> validMembers = new ArrayList<>();
		switch (PlayerConfig.PARTY_XP_CUTOFF_METHOD)
		{
			case LEVEL:
			{
				for (Player member : members)
				{
					if ((target.getInstanceId() == member.getInstanceId()) && ((topLvl - member.getLevel()) <= PlayerConfig.PARTY_XP_CUTOFF_LEVEL))
					{
						validMembers.add(member);
					}
				}
				break;
			}
			case PERCENTAGE:
			{
				int sqLevelSum = 0;
				for (Player member : members)
				{
					if (target.getInstanceId() == member.getInstanceId())
					{
						sqLevelSum += (member.getLevel() * member.getLevel());
					}
				}
				
				for (Player member : members)
				{
					final int sqLevel = member.getLevel() * member.getLevel();
					if ((target.getInstanceId() == member.getInstanceId()) && ((sqLevel * 100) >= (sqLevelSum * PlayerConfig.PARTY_XP_CUTOFF_PERCENT)))
					{
						validMembers.add(member);
					}
				}
				break;
			}
			case AUTO:
			{
				int sqLevelSum = 0;
				for (Player member : members)
				{
					sqLevelSum += (member.getLevel() * member.getLevel());
				}
				
				if (members.size() < 2)
				{
					return members;
				}
				
				for (Player member : members)
				{
					final int sqLevel = member.getLevel() * member.getLevel();
					if ((target.getInstanceId() == member.getInstanceId()) && (sqLevel >= (sqLevelSum / (members.size() * members.size()))))
					{
						validMembers.add(member);
					}
				}
				break;
			}
			case HIGHFIVE:
			{
				for (Player member : members)
				{
					if (target.getInstanceId() == member.getInstanceId())
					{
						validMembers.add(member);
					}
				}
				break;
			}
			case NONE:
			{
				for (Player member : members)
				{
					if (target.getInstanceId() == member.getInstanceId())
					{
						validMembers.add(member);
					}
				}
				break;
			}
		}
		
		return validMembers;
	}
	
	private double getBaseExpSpBonus(int membersCount)
	{
		int i = membersCount - 1;
		if (i < 1)
		{
			return 1;
		}
		
		if (i >= BONUS_EXP_SP.length)
		{
			i = BONUS_EXP_SP.length - 1;
		}
		
		return BONUS_EXP_SP[i];
	}
	
	private double getExpBonus(int membersCount)
	{
		return (membersCount < 2) ? getBaseExpSpBonus(membersCount) : (getBaseExpSpBonus(membersCount) * RatesConfig.RATE_PARTY_XP);
	}
	
	private double getSpBonus(int membersCount)
	{
		return (membersCount < 2) ? getBaseExpSpBonus(membersCount) : (getBaseExpSpBonus(membersCount) * RatesConfig.RATE_PARTY_SP);
	}
	
	@Override
	public int getLevel()
	{
		return _partyLvl;
	}
	
	public PartyDistributionType getDistributionType()
	{
		return _distributionType;
	}
	
	public boolean isInCommandChannel()
	{
		return _commandChannel != null;
	}
	
	public CommandChannel getCommandChannel()
	{
		return _commandChannel;
	}
	
	public void setCommandChannel(CommandChannel channel)
	{
		final CommandChannel previous = _commandChannel;
		RaidService.beginChange(previous);
		try
		{
			_commandChannel = channel;
		}
		finally
		{
			RaidService.endChange(previous);
		}
	}
	
	public boolean isInDimensionalRift()
	{
		return _dr != null;
	}
	
	public void setDimensionalRift(DimensionalRift dr)
	{
		_dr = dr;
	}
	
	public DimensionalRift getDimensionalRift()
	{
		return _dr;
	}
	
	/**
	 * @return the leader of this party
	 */
	@Override
	public Player getLeader()
	{
		if (_members.isEmpty())
		{
			return null;
		}
		
		final Player leader;
		try
		{
			leader = _members.get(0);
		}
		catch (Exception e)
		{
			return null;
		}
		
		return leader;
	}
	
	/**
	 * @return a list of all members of this party
	 */
	@Override
	public List<Player> getMembers()
	{
		return _roster == null ? _members : _onlineMembers;
	}
	
	/**
	 * The leader's id, including the retained display leader of a party with no connected member.
	 */
	@Override
	public int getLeaderObjectId()
	{
		final Player leader = getLeader();
		return leader != null ? leader.getObjectId() : _retainedLeaderId;
	}
	
	public String getLeaderName()
	{
		final Player leader = getLeader();
		return leader != null ? leader.getName() : _retainedLeaderName;
	}
	
	/**
	 * @return a process-unique party id for Fermata packets
	 */
	public int getFermataId()
	{
		return _fermataId;
	}
	
	public PartyLootLedger lootLedger()
	{
		return _lootLedger;
	}
	
	/**
	 * Records a credit the caller made outside {@link #distributeItem}, such as a cursed weapon or a pet's own pickup.
	 * @param recipient the player credited, or the pet's owner
	 * @param credit the variant frozen before the credit
	 * @param destination where the item went
	 */
	public void recordLoot(Player recipient, PartyLootLedger.Credit credit, Ledger.Destination destination)
	{
		final PartyLootLedger ledger = _lootLedger;
		if (ledger != null)
		{
			ledger.received(recipient, credit, Ledger.Source.PICKUP, 0, destination);
		}
	}
	
	public CoordinationScope existingCoordination()
	{
		return _coordination;
	}
	
	public synchronized CoordinationScope coordination()
	{
		if (_coordination == null)
		{
			_coordination = new CoordinationScope(this);
		}
		
		return _coordination;
	}
	
	/**
	 * Runs one membership mutation: raid status is told first, and the mutation is serialized while retention is on.
	 */
	private void mutate(Runnable change)
	{
		final CommandChannel channel = _commandChannel;
		RaidService.beginChange(channel);
		try
		{
			if (_roster == null)
			{
				change.run();
			}
			else
			{
				synchronized (this)
				{
					change.run();
				}
			}
		}
		finally
		{
			RaidService.endChange(channel);
		}
	}
	
	// FERMATA-ADAPT: offline-play and offline-trade players have detached clients, so under retention they count as offline members. Check OfflinePlayTable's restored parties if the pack uses them.
	// Living Worlds: phantoms, living bots, .alt companions and buddy bots are clientless by design. They are always
	// connected while in the world, otherwise retention would drop them from getMembers() and from party exp and loot.
	public static boolean isConnected(Player player)
	{
		if (player == null)
		{
			return false;
		}
		
		if (isServerDriven(player))
		{
			return player.isOnline();
		}
		
		return (player.getClient() != null) && !player.getClient().isDetached();
	}
	
	/**
	 * @param player the member
	 * @return {@code true} for a member the server plays (phantom, living bot, .alt companion or buddy bot), which never keeps an offline slot
	 */
	public static boolean isServerDriven(Player player)
	{
		return PhantomManager.getInstance().isPhantom(player) || player.isBuddyBot();
	}
	
	private void refreshOnlineMembers()
	{
		// The combat roster is the connected members: any change of them ends the current recording scope.
		CombatScope.partyChanging(this);
		if (_roster != null)
		{
			_onlineMembers = _members.stream().filter(Party::isConnected).toList();
		}
	}
	
	/**
	 * Mobius creates a party with its leader alone, so the roster starts on the first join.
	 */
	private boolean reserveMember(Player player)
	{
		if (_roster.size() == 0)
		{
			final Player leader = getLeader();
			if (!PartyRetention.reserve(leader.getObjectId(), this))
			{
				return false;
			}
			
			_roster.join(PartyRetention.identity(leader), leader);
		}
		
		if ((_roster.size() >= 9) || !PartyRetention.reserve(player.getObjectId(), this))
		{
			return false;
		}
		
		_roster.join(PartyRetention.identity(player), player);
		return true;
	}
	
	private void memberJoined(Player player)
	{
		refreshOnlineMembers();
		if (_lootLedger == null)
		{
			_lootLedger = new PartyLootLedger();
			_lootLedger.member(getLeader(), true);
		}
		
		_lootLedger.member(player, true);
	}
	
	private void memberRemoved(Player player)
	{
		if (_lootLedger != null)
		{
			_lootLedger.member(player, false);
		}
		
		if (_roster != null)
		{
			refreshOnlineMembers();
			if (!_disbanding)
			{
				_roster.remove(player.getObjectId());
				PartyRetention.release(player.getObjectId(), this);
				PartyPresence.clear(player, this);
			}
		}
	}
	
	private boolean isDissolved()
	{
		if (_roster == null)
		{
			return _members.size() == 1;
		}
		
		return _disbanding ? _members.size() <= 1 : _roster.size() <= 1;
	}
	
	/**
	 * @return the members counted against the nine-member limit, offline members included
	 */
	public int getRetainedMemberCount()
	{
		return (_roster == null) || (_roster.size() == 0) ? _members.size() : _roster.size();
	}
	
	public List<PartyRoster.Member<Player>> rosterMembers()
	{
		if ((_roster != null) && (_roster.size() > 0))
		{
			return _roster.members();
		}
		
		final List<PartyRoster.Member<Player>> members = new ArrayList<>(_members.size());
		for (Player member : _members)
		{
			members.add(new PartyRoster.Member<>(PartyRetention.identity(member), 1L, member, isConnected(member)));
		}
		
		return members;
	}
	
	public long rosterRevision()
	{
		return _roster == null ? 0 : _roster.revision();
	}
	
	public synchronized AtomicBoolean replacePresenceLease()
	{
		_presenceLease.set(false);
		_presenceLease = new AtomicBoolean(true);
		return _presenceLease;
	}
	
	private void publishPresence()
	{
		if (_roster != null)
		{
			PartyPresence.publish(this);
		}
	}
	
	/**
	 * A dormant party keeps no position task and no position packet.
	 */
	private void refreshPositionBroadcast()
	{
		if (getMembers().isEmpty())
		{
			if (_positionBroadcastTask != null)
			{
				_positionBroadcastTask.cancel(false);
				_positionBroadcastTask = null;
			}
			
			_positionPacket = null;
		}
	}
	
	/**
	 * The connection is gone. This changes presence but never shortens ordinary combat-world cleanup, which later retires the member.
	 * @param player the disconnected player
	 */
	public void memberDisconnected(Player player)
	{
		if ((_roster == null) || !_members.contains(player))
		{
			return;
		}
		
		mutate(() ->
		{
			if (_roster.disconnect(player.getObjectId(), player, PartyRetention.identity(player), false))
			{
				refreshOnlineMembers();
				electConnectedLeader();
				recalculatePartyLevel();
				refreshPositionBroadcast();
				publishPresence();
				CoordinationService.partyChanged(this);
			}
		});
	}
	
	/**
	 * The first connected member in roster order leads. With nobody connected the party keeps a display leader from its roster.
	 */
	private void electConnectedLeader()
	{
		final Player current = getLeader();
		if (isConnected(current))
		{
			return;
		}
		
		final int previousId = getLeaderObjectId();
		final boolean channelOwner = (_commandChannel != null) && (_commandChannel.getLeaderObjectId() == previousId);
		final Player next = _roster.firstConnected(Party::isConnected);
		if (next != null)
		{
			final int index = _members.indexOf(next);
			if (index > 0)
			{
				final Player first = _members.get(0);
				_members.set(0, next);
				_members.set(index, first);
				refreshOnlineMembers();
			}
		}
		else
		{
			PartyRoster.Member<Player> retained = _roster.member(previousId);
			if ((retained == null) && (_roster.size() > 0))
			{
				retained = _roster.members().get(0);
			}
			
			if (retained != null)
			{
				_retainedLeaderId = retained.identity().id();
				_retainedLeaderName = retained.identity().name();
			}
		}
		
		CoordinationService.leadershipChanged(this);
		if (_commandChannel != null)
		{
			if (channelOwner && (next != null))
			{
				_commandChannel.setLeader(next);
			}
			else
			{
				_commandChannel.electConnectedLeader();
			}
		}
		
		if (next != null)
		{
			final SystemMessage msg = new SystemMessage(SystemMessageId.S1_HAS_BECOME_THE_PARTY_LEADER);
			msg.addString(next.getName());
			broadcastPacket(msg);
			broadcastToPartyMembersNewLeader();
		}
	}
	
	/**
	 * Ordinary world cleanup of a member who left the game: the party link and the binding end, and the slot stays.
	 */
	private void retireMember(Player player)
	{
		if (isLeader(player))
		{
			_retainedLeaderId = player.getObjectId();
			_retainedLeaderName = player.getName();
		}
		
		if (!_roster.disconnect(player.getObjectId(), player, PartyRetention.identity(player), true))
		{
			return;
		}
		
		CombatScope.partyChanging(this);
		_members.remove(player);
		refreshOnlineMembers();
		if (_lootLedger != null)
		{
			_lootLedger.member(player, false);
		}
		
		if (player.isFestivalParticipant())
		{
			SevenSignsFestival.getInstance().updateParticipants(player, this);
		}
		
		if (player.isInDuel())
		{
			DuelManager.getInstance().onRemoveFromParty(player);
		}
		
		try
		{
			if (player.isChanneling() && (player.getSkillChannelizer().hasChannelized()))
			{
				player.abortCast();
			}
			else if (player.isChannelized())
			{
				player.getSkillChannelized().abortChannelization();
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "retireMember: ", e);
		}
		
		player.sendPacket(PartySmallWindowDeleteAll.STATIC_PACKET);
		PartyPresence.clear(player, this);
		player.setParty(null);
		broadcastPacket(new PartySmallWindowDelete(player));
		if (isInDimensionalRift())
		{
			_dr.partyMemberExited(player);
		}
		
		electConnectedLeader();
		recalculatePartyLevel();
		refreshPositionBroadcast();
		publishPresence();
		CoordinationService.partyChanged(this);
	}
	
	/**
	 * A newly entered player binds only the exact reserved identity. A returning former leader comes back as a member; the first member to return to a fully offline party leads it.
	 * @param player the entering player
	 * @return {@code true} if the player rejoined this party
	 */
	public boolean restoreMember(Player player)
	{
		if ((_roster == null) || (player.getParty() != null) || (PartyRetention.find(player.getObjectId()) != this))
		{
			return false;
		}
		
		final boolean[] restored = new boolean[1];
		mutate(() ->
		{
			if (!_roster.reconnect(PartyRetention.identity(player), player))
			{
				return;
			}
			
			_members.add(player);
			player.setParty(this);
			memberJoined(player);
			electConnectedLeader();
			if (_commandChannel != null)
			{
				_commandChannel.electConnectedLeader();
			}
			
			recalculatePartyLevel();
			startPositionBroadcast();
			player.sendPacket(new PartySmallWindowAll(player, this));
			broadcastToPartyMembers(player, new PartySmallWindowAdd(player, this));
			for (Player member : getMembers())
			{
				member.updateEffectIcons(true);
			}
			
			if (isInCommandChannel())
			{
				player.sendPacket(ExOpenMPCC.STATIC_PACKET);
			}
			
			publishPresence();
			CoordinationService.partyChanged(this);
			restored[0] = true;
		});
		return restored[0];
	}
	
	/**
	 * Removes a member by character id, for an offline oust or a deleted character. Fewer than two retained members disband the party.
	 * @param id the character object id
	 */
	public void removeRetainedMember(int id)
	{
		if (_roster == null)
		{
			return;
		}
		
		final PartyRoster.Member<Player> member = _roster.member(id);
		if (member == null)
		{
			return;
		}
		
		if (member.binding() != null)
		{
			removePartyMember(member.binding(), PartyMessageType.EXPELLED);
			return;
		}
		
		mutate(() ->
		{
			_roster.remove(id);
			PartyRetention.release(id, this);
			if (_roster.size() < 2)
			{
				disbandParty();
			}
			else
			{
				broadcastString(member.identity().name() + " was removed from the party.");
				electConnectedLeader();
				publishPresence();
				CoordinationService.partyChanged(this);
			}
		});
	}
	
	/**
	 * Check whether the leader of this party is the same as the leader of the specified party (which essentially means they're the same group).
	 * @param party the other party to check against
	 * @return {@code true} if this party equals the specified party, {@code false} otherwise
	 */
	public boolean equals(Party party)
	{
		return (party != null) && (getLeaderObjectId() == party.getLeaderObjectId());
	}
}
