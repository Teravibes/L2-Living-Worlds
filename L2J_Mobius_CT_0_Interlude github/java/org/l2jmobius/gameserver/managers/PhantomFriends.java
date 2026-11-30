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
package org.l2jmobius.gameserver.managers;

import static org.l2jmobius.gameserver.managers.PhantomManager.*;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.managers.PhantomManager.*;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.appearance.PlayerAppearance;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.holders.player.AutoUseSettingsHolder;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.network.Disconnection;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.L2Friend;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2jmobius.gameserver.taskmanagers.AutoPlayTaskManager;
import org.l2jmobius.gameserver.taskmanagers.AutoUseTaskManager;

/** Friend phantoms, buddies, companions and autopilot characters. Bodies moved unchanged from {@link PhantomManager}; state stays in the manager. */
final class PhantomFriends
{
	private final PhantomManager _mgr;

	PhantomFriends(PhantomManager owner)
	{
		_mgr = owner;
	}

	/**
	 * Completes a friendship between a real player and ANY live phantom server-side, promoting the phantom to a
	 * persistent regular in the process. A phantom is clientless, so it can never answer the
	 * {@code FriendAddRequest} dialog the stock invite flow sends - instead, when a player friend-invites one we
	 * accept immediately: promote it to the {@link PhantomManager#ACCOUNT_NAME_REGULAR} account (so its row, name, look and
	 * class become permanent - "you liked this one, it's a character now"), persist the pair in
	 * {@code character_friends} both directions (mirroring {@code RequestAnswerFriendInvite}) and update both
	 * in-memory lists, so it shows in the player's friends window right away. No XML authoring is needed;
	 * befriending IS what makes a phantom a regular. Buddies work too: their persisted support class maps back
	 * to a {@link BuddyRole} at friend-spawn time, so a befriended buffer comes back as a proper idle buddy
	 * (whisperable for buffs/party), not a hunter.
	 * @param player the inviting real player
	 * @param phantom the target phantom (assumed {@link PhantomManager#isPhantom(Player)})
	 */
	public void befriendPhantom(Player player, Player phantom)
	{
		if ((player == null) || (phantom == null))
		{
			return;
		}
		if (player.getFriendList().contains(phantom.getObjectId()))
		{
			player.sendPacket(SystemMessageId.THIS_PLAYER_IS_ALREADY_REGISTERED_IN_YOUR_FRIENDS_LIST);
			return;
		}
		// An Olympiad roster noble stays on its own account (its record is keyed to it); promoting it to a regular would
		// pull it out of the roster, so it declines.
		final PhantomData target = _mgr._phantoms.get(phantom.getObjectId());
		if ((target != null) && target.olympian)
		{
			player.sendMessage(phantom.getName() + " declined your friend request.");
			return;
		}
		// A party companion is a real character on its own account; promoting it would move it to the bot account.
		if ((target != null) && target.companion)
		{
			player.sendMessage(phantom.getName() + " is a summoned character. Log in to it to add it as a friend.");
			return;
		}

		// Promote an ephemeral phantom to a persistent regular: flip its DB row to the regular account so the
		// boot sweep skips it, despawn keeps it, and the friend login-spawn can find it. The in-memory account
		// can't change (final), so _promoted covers the live instance until it is next reloaded from DB. The
		// UPDATE is durable: Player.storeMe() never writes account_name, so nothing can revert it.
		// The promotion and the friendship are written in one transaction, so a failed insert cannot leave a promoted
		// phantom with no friend row.
		// A Living Population bot belongs to the living world: its character stays on the living account and the friends
		// system never spawns it as a regular, or it comes back as a plain phantom that no longer lives its life, takes
		// gifts or answers in its own voice (FPC-629). The friendship itself is kept as with any other character.
		final boolean living = (target != null) && (target.livingBotId != 0);
		final boolean promote = !living && !_mgr.isRegular(phantom);
		try (Connection con = DatabaseFactory.getConnection())
		{
			con.setAutoCommit(false);
			try
			{
				if (promote)
				{
					try (PreparedStatement ps = con.prepareStatement("UPDATE characters SET account_name=? WHERE charId=?"))
					{
						ps.setString(1, ACCOUNT_NAME_REGULAR);
						ps.setInt(2, phantom.getObjectId());
						ps.executeUpdate();
					}
				}
				try (PreparedStatement ps = con.prepareStatement("INSERT INTO character_friends (charId, friendId) VALUES (?, ?), (?, ?)"))
				{
					ps.setInt(1, player.getObjectId());
					ps.setInt(2, phantom.getObjectId());
					ps.setInt(3, phantom.getObjectId());
					ps.setInt(4, player.getObjectId());
					ps.execute();
				}
				con.commit();
			}
			catch (Exception e)
			{
				con.rollback();
				throw e;
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to befriend regular " + phantom.getName() + " for " + player.getName() + ": " + e.getMessage());
			return;
		}
		if (promote)
		{
			_mgr._promoted.add(phantom.getObjectId());
			LOGGER.info(_mgr.getClass().getSimpleName() + ": Promoted phantom '" + phantom.getName() + "' (charId=" + phantom.getObjectId() + ") to a persistent regular (befriended by " + player.getName() + ").");
		}
		player.getFriendList().add(phantom.getObjectId());
		phantom.getFriendList().add(player.getObjectId());
		// Track it for the supervisor's ensure pass, so from this moment it is kept online with its owner. A living bot is
		// not: the living world decides when it is in the world.
		if (!living)
		{
			_mgr._friendRegularsByOwner.computeIfAbsent(player.getObjectId(), k -> ConcurrentHashMap.newKeySet()).add(phantom.getObjectId());
		}
		final SystemMessage msg = new SystemMessage(SystemMessageId.S1_HAS_BEEN_ADDED_TO_YOUR_FRIENDS_LIST);
		msg.addString(phantom.getName());
		player.sendPacket(msg);
		player.sendPacket(new L2Friend(phantom, 1)); // show it online in the friends window right away
	}

	/**
	 * "Always online" friend behaviour (Phase 3b): shortly after a player logs in, spawn each of their
	 * befriended regulars at its own stored location and announce it online, so a friend shows up in the
	 * friends list even when the player is nowhere near that regular's home zone. Also primes the
	 * {@link PhantomManager#_friendRegularsByOwner} cache the supervisor uses to KEEP them online (respawn after death,
	 * zone deactivation, etc.) for as long as the owner is. Runs off the login thread.
	 * @param owner the player who just entered the world
	 */
	public void onOwnerLogin(Player owner)
	{
		if ((owner == null) || owner.getFriendList().isEmpty())
		{
			return;
		}
		final int ownerId = owner.getObjectId();
		ThreadPool.schedule(() ->
		{
			final Player online = World.getInstance().getPlayer(ownerId);
			if (online == null)
			{
				return; // logged back out before the delay elapsed
			}
			final Set<Integer> ids = ConcurrentHashMap.newKeySet();
			ids.addAll(findFriendRegulars(ownerId));
			_mgr._friendRegularsByOwner.put(ownerId, ids);
			ensureFriendRegulars(ownerId, online);
		}, FRIEND_SPAWN_DELAY);
	}

	/**
	 * Spawns any of this owner's friend-regulars that are not currently live, announcing each to the owner.
	 * Called at login and periodically from the supervisor, so a friend that died, was despawned with a
	 * deactivating population, or failed to spawn earlier comes back on its own while the owner is online.
	 */
	void ensureFriendRegulars(int ownerId, Player owner)
	{
		final Set<Integer> ids = _mgr._friendRegularsByOwner.get(ownerId);
		if ((ids == null) || ids.isEmpty())
		{
			return;
		}
		for (int regularId : ids)
		{
			// The player may have friend-deleted it since the cache was primed (stock RequestFriendDel updates
			// the owner's in-memory list) - prune instead of resurrecting an ex-friend.
			if (!owner.getFriendList().contains(regularId))
			{
				ids.remove(regularId);
				continue;
			}
			if (_mgr._phantoms.containsKey(regularId))
			{
				continue; // already live (population spawn, a prior ensure, or promoted while spawned)
			}
			final Player regular = spawnFriendRegular(regularId, ownerId);
			if (regular != null)
			{
				owner.sendPacket(new L2Friend(regular, 1)); // flip it online in the friends window
			}
		}
	}

	/**
	 * Despawns the friend-regulars that were login-spawned for a player who is logging out, so they do not
	 * linger with nobody around. A regular that another still-online player is also friends with is handed over
	 * to that player rather than despawned. The player's party companions are saved and removed too.
	 * @param owner the player logging out
	 */
	public void onOwnerLogout(Player owner)
	{
		if (owner == null)
		{
			return;
		}
		final int ownerId = owner.getObjectId();
		_mgr._friendRegularsByOwner.remove(ownerId); // stop the supervisor keeping them online
		for (PhantomData data : new ArrayList<>(_mgr._phantoms.values()))
		{
			// The owner's companions are saved and removed right now, before the logout or restart finishes, so the
			// character selection screen that follows already reads what they earned.
			if (data.companion && (data.companionOwnerId == ownerId))
			{
				_mgr.despawn(data);
				continue;
			}
			if (data.friendOwnerId != ownerId)
			{
				continue;
			}
			final int newOwner = otherOnlineFriendOf(data.player.getObjectId(), ownerId);
			if (newOwner != 0)
			{
				data.friendOwnerId = newOwner; // still wanted by another online friend - keep it, hand it over
			}
			else
			{
				_mgr.despawn(data);
			}
		}
	}

	/**
	 * Spawns a specific persisted regular by charId at its own stored location because a friend (its owner) is
	 * now online. No-op if it is already live (a population may have spawned it, or a prior login), the phantom
	 * cap is reached, or the row cannot be loaded.
	 * @param charId the regular's stable charId
	 * @param ownerId the real player it accompanies (tagged on the phantom for logout despawn)
	 * @return the spawned phantom, or {@code null} if nothing was spawned
	 */
	Player spawnFriendRegular(int charId, int ownerId)
	{
		if (_mgr._phantoms.containsKey(charId) || (_mgr._phantoms.size() >= FakePlayersConfig.PHANTOM_MAX_COUNT))
		{
			return null;
		}
		Player phantom = null;
		try
		{
			phantom = Player.load(charId);
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to load friend-regular " + charId + ": " + e.getMessage());
		}
		if (phantom == null)
		{
			return null;
		}
		final int groundZ = GeoEngine.getInstance().getHeight(phantom.getX(), phantom.getY(), phantom.getZ());
		final Location spawnLocation = new Location(phantom.getX(), phantom.getY(), groundZ);
		// A befriended buddy's support class maps back to its BuddyRole, so it comes back as a proper idle
		// buddy (buddy gear/reagents, registered with PhantomBuddyManager, whisperable for buffs/party)
		// instead of a sword-swinging hunter. The buddy class ids (17/30/52) are never in the hunter pools,
		// so an ordinary promoted hunter can't be misread as one. For everything else the caster flag comes
		// from the class itself (isMage), not the DD pool - so a promoted support-class recruit (Bishop etc.)
		// re-gears as a robe caster rather than a melee fighter.
		final BuddyRole role = buddyRoleForClass(phantom.getPlayerClass().getId());
		final boolean mage = role.isBuddy() || phantom.getPlayerClass().isMage();
		return _mgr.finishSpawn(phantom, spawnLocation, phantom.getLevel(), mage, role, null, true, ownerId);
	}

	/** @return the {@link BuddyRole} whose support class the given classId is, or {@link BuddyRole#NONE}. */
	static BuddyRole buddyRoleForClass(int classId)
	{
		for (BuddyRole role : BuddyRole.values())
		{
			if (role.isBuddy() && (role.classId == classId))
			{
				return role;
			}
		}
		return BuddyRole.NONE;
	}

	/**
	 * Creates a brand-new persistent regular to the player's own spec - name, class, level, sex, looks - spawns
	 * it next to them, and befriends it on the spot ("recreate an old friend to play together"). It is created
	 * straight onto the {@link PhantomManager#ACCOUNT_NAME_REGULAR} account, so it is permanent from birth and flows into the
	 * whole friend tier (always-online, friend chat, stable brain persona keyed to the chosen name).
	 * @param owner the real player crafting the friend (also its friend + spawn anchor)
	 * @param name the character name (1-16 letters/digits, must be free)
	 * @param classSpec {@code fighter}/{@code mage}/{@code elder}/{@code prophet}/{@code warcryer}, a raw class
	 *            id, or empty for a random fighter
	 * @param level target level, or 0 to match the owner's level (clamped 1-80)
	 * @param sex 0 = male, 1 = female, -1 = random
	 * @param face 0-2 or -1 = random
	 * @param hairStyle 0-2 or -1 = random
	 * @param hairColor 0-3 or -1 = random
	 * @return a human-readable result message for the invoking tooling
	 */
	public String craftFriend(Player owner, String name, String classSpec, int level, int sex, int face, int hairStyle, int hairColor)
	{
		if ((owner == null) || (name == null) || name.isEmpty())
		{
			return "No name given.";
		}
		if (!name.matches("[A-Za-z0-9]{1,16}"))
		{
			return "Invalid name '" + name + "' (1-16 letters/digits).";
		}
		if (nameTaken(name))
		{
			return "The name '" + name + "' is already taken.";
		}
		if (_mgr._phantoms.size() >= FakePlayersConfig.PHANTOM_MAX_COUNT)
		{
			return "Phantom cap reached (" + FakePlayersConfig.PHANTOM_MAX_COUNT + ").";
		}

		// Resolve the class: an archetype keyword, a buddy role, or a raw class id.
		final int classId;
		final String spec = (classSpec == null) ? "" : classSpec.trim().toLowerCase();
		switch (spec)
		{
			case "":
			case "fighter":
			{
				classId = FIGHTER_CLASS_POOL[Rnd.get(FIGHTER_CLASS_POOL.length)];
				break;
			}
			case "mage":
			{
				classId = MAGE_CLASS_POOL[Rnd.get(MAGE_CLASS_POOL.length)];
				break;
			}
			case "elder":
			case "healer":
			{
				classId = BuddyRole.ELDER.classId;
				break;
			}
			case "prophet":
			case "buffer":
			{
				classId = BuddyRole.PROPHET.classId;
				break;
			}
			case "warcryer":
			{
				classId = BuddyRole.WARCRYER.classId;
				break;
			}
			default:
			{
				int parsed;
				try
				{
					parsed = Integer.parseInt(spec);
				}
				catch (NumberFormatException e)
				{
					return "Unknown class '" + classSpec + "' (use fighter/mage/elder/prophet/warcryer or a class id).";
				}
				classId = parsed;
				break;
			}
		}
		final PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
		final PlayerTemplate template = (playerClass == null) ? null : PlayerTemplateData.getInstance().getTemplate(playerClass);
		if (template == null)
		{
			return "No player template for class id " + classId + ".";
		}

		final boolean female = (sex == 1) || ((sex < 0) && Rnd.nextBoolean());
		final PlayerAppearance appearance = new PlayerAppearance( //
			(byte) ((face >= 0) ? Math.min(face, 2) : Rnd.get(0, 2)), //
			(byte) ((hairColor >= 0) ? Math.min(hairColor, 3) : Rnd.get(0, 3)), //
			(byte) ((hairStyle >= 0) ? Math.min(hairStyle, 2) : Rnd.get(0, 2)), female);

		// Persistent from birth: created straight onto the regular account (no promotion step needed).
		final Player phantom = Player.create(template, ACCOUNT_NAME_REGULAR, name, appearance, true);
		if (phantom == null)
		{
			return "Creation failed (duplicate name / db error?).";
		}

		final int targetLevel = Math.max(1, Math.min(80, (level > 0) ? level : owner.getLevel()));
		final int groundZ = GeoEngine.getInstance().getHeight(owner.getX() + 50, owner.getY() + 50, owner.getZ());
		final Location spawnLocation = new Location(owner.getX() + 50, owner.getY() + 50, groundZ);
		final BuddyRole role = buddyRoleForClass(classId);
		final boolean mage = role.isBuddy() || playerClass.isMage();
		try
		{
			if (_mgr.finishSpawn(phantom, spawnLocation, targetLevel, mage, role, null, false, owner.getObjectId()) == null)
			{
				return "Spawn failed - check the gameserver log.";
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to craft friend '" + name + "': " + e.getMessage());
			GameClient.deleteCharByObjId(phantom.getObjectId()); // don't leave a half-made row behind
			return "Spawn failed: " + e.getMessage();
		}
		befriendPhantom(owner, phantom);
		return "Created your friend '" + name + "' (" + playerClass + ", level " + targetLevel + (role.isBuddy() ? (", " + role + " buddy") : "") + ") - added to your friends list.";
	}

	/**
	 * Attempts every pending editor-authored {@code <friend>} order belonging to this (online, real) player:
	 * an order whose name already exists is inert (created on an earlier pass / an earlier boot - never
	 * duplicated, never re-befriended after a friend-delete), anything else is crafted via
	 * {@link #craftFriend}. Each order is attempted at most once per load - success or failure it is removed,
	 * so a bad entry (invalid name/class) logs once instead of spamming every pass; a reload re-arms it.
	 * The one transient exception is the phantom cap: a cap-blocked order is kept and retried later.
	 */
	void materializeCraftedFriends(Player owner)
	{
		if ((owner == null) || _mgr.isPhantom(owner))
		{
			return;
		}
		synchronized (_mgr._craftedFriends)
		{
			for (Iterator<CraftedFriend> it = _mgr._craftedFriends.iterator(); it.hasNext();)
			{
				final CraftedFriend friend = it.next();
				if (!friend.owner.equalsIgnoreCase(owner.getName()))
				{
					continue;
				}
				if (_mgr._phantoms.size() >= FakePlayersConfig.PHANTOM_MAX_COUNT)
				{
					return; // transient (phantom cap): keep the order and retry on a later pass
				}
				it.remove();
				if (nameTaken(friend.name))
				{
					// Already created on an earlier boot (or the name is simply taken) - the order is permanently
					// inert. Logged so "nothing happened" is diagnosable from the gameserver log.
					LOGGER.info(_mgr.getClass().getSimpleName() + ": <friend> order '" + friend.name + "' for " + owner.getName() + ": name already exists - order is inert (created earlier, or the name is taken).");
					continue;
				}
				final String result = craftFriend(owner, friend.name, friend.classSpec, friend.level, friend.sex, friend.face, friend.hairStyle, friend.hairColor);
				LOGGER.info(_mgr.getClass().getSimpleName() + ": <friend> order '" + friend.name + "' for " + owner.getName() + ": " + result);
			}
		}
	}

	/** @return the charIds of the given player's befriended regulars (friends on the {@code phantom_regular} account). */
	private List<Integer> findFriendRegulars(int ownerId)
	{
		final List<Integer> ids = new ArrayList<>();
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT c.charId FROM characters c JOIN character_friends f ON c.charId=f.friendId WHERE f.charId=? AND c.account_name=?"))
		{
			ps.setInt(1, ownerId);
			ps.setString(2, ACCOUNT_NAME_REGULAR);
			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					ids.add(rs.getInt("charId"));
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to list friend-regulars for " + ownerId + ": " + e.getMessage());
		}
		return ids;
	}

	/** @return the objectId of an online real player (other than {@code excludeOwnerId}) friends with this regular, or 0. */
	private int otherOnlineFriendOf(int regularId, int excludeOwnerId)
	{
		for (Player p : World.getInstance().getPlayers())
		{
			if ((p.getObjectId() != excludeOwnerId) && !_mgr.isRegular(p) && p.getFriendList().contains(regularId))
			{
				return p.getObjectId();
			}
		}
		return 0;
	}

	/**
	 * Marks/unmarks a buddy as engaged (partied or claimed by a player). An engaged buddy is exempt from the
	 * proximity despawn so it can follow its owner out of the town it spawned in (see {@link PhantomManager#deactivate}).
	 * @return {@code true} if the player is a live buddy phantom and the flag was set
	 */
	public boolean setBuddyEngaged(Player buddy, boolean engaged)
	{
		final PhantomData data = (buddy == null) ? null : _mgr._phantoms.get(buddy.getObjectId());
		if ((data == null) || !data.role.isBuddy())
		{
			return false;
		}
		data.buddyEngaged = engaged;
		return true;
	}

	/** @return {@code true} if the player is a live buddy phantom managed by this manager. */
	public boolean isBuddy(Player player)
	{
		final PhantomData data = (player == null) ? null : _mgr._phantoms.get(player.getObjectId());
		return (data != null) && data.role.isBuddy();
	}

	/** Despawns a single buddy (used by PhantomBuddyManager when a party ends / owner logs off / grace runs out). */
	public void despawnBuddy(Player buddy)
	{
		final PhantomData data = (buddy == null) ? null : _mgr._phantoms.get(buddy.getObjectId());
		if ((data != null) && data.role.isBuddy())
		{
			_mgr.despawn(data);
		}
	}

	/**
	 * Hands a live befriended regular to {@link PhantomPartyManager} so a party invite can adopt it: stops its
	 * self-directed hunt and mirrors the {@link PhantomManager#spawnPartyMember} runtime state (assist-mode AutoUse for combat
	 * roles, hand-driven casting for supports; {@code recruited} so the supervisor skips every hunter path).
	 * Level and gear are untouched - a friend already spawns with the full party kit. When the party ends the
	 * normal recruit release stores its row and the friend ensure pass respawns it idle within ~15s.
	 * @return the party role derived from its class, or {@code null} if it is not a live phantom
	 */
	public PartyRole adoptFriendForParty(Player friend)
	{
		final PhantomData data = (friend == null) ? null : _mgr._phantoms.get(friend.getObjectId());
		if ((data == null) || data.autopilot)
		{
			return null; // an autopilot character is a real player: it is invited like one, never adopted as a bot
		}
		final PartyRole role = roleForClass(friend.getPlayerClass());
		if (data.recruited)
		{
			return role; // already adopted (re-invite within the same party session)
		}
		// This friend-regular may have been running as a field hunter with its offensive AutoUse parked to the
		// playstyle engine. Restore it BEFORE the party takes over, so PhantomPartyManager's own parkAutoSkills
		// captures the full AutoUse list instead of an already emptied one (otherwise release would not restore it).
		_mgr.unparkHunterPlaystyle(friend, data);
		AutoPlayTaskManager.getInstance().stopAutoPlay(friend);
		if (friend.isSitting())
		{
			friend.standUp();
		}
		data.dormant = false;
		data.resting = false;
		data.dispersing = false;
		if (role.isSupport())
		{
			// Supports are cast by hand from the party tick (heal/buff/res), exactly like recruited healers.
			AutoUseTaskManager.getInstance().stopAutoUseTask(friend);
		}
		// Its field kit carries only the shots its field role fired; a party Warcryer also melees, so top up the shot
		// families its party role needs for the weapon it already holds (its gear itself is kept).
		final Weapon heldWeapon = friend.getActiveWeaponItem();
		if (heldWeapon != null)
		{
			armShots(friend, heldWeapon.getCrystalType(), role.mage, null);
		}
		else
		{
			if (!data.mage && !friend.getAutoUseSettings().getAutoActions().contains(AUTO_ATTACK_ACTION))
			{
				friend.getAutoUseSettings().getAutoActions().add(AUTO_ATTACK_ACTION);
			}
			// Assist mode: the party manager picks the target; AutoUse casts skills/shots on it (no scanner).
			friend.setAutoPlaying(true);
			AutoUseTaskManager.getInstance().startAutoUseTask(friend);
		}
		data.recruited = true;
		LOGGER.info(_mgr.getClass().getSimpleName() + ": Friend-regular '" + friend.getName() + "' adopted into a party as " + role + ".");
		return role;
	}

	/**
	 * Brings a real player's own character, already loaded from its row with {@link Player#load}, into the owner's
	 * party as a clientless member driven by the party AI (follow, assist, playstyle, heals and buffs by class). It keeps
	 * its own level, skills, gear and consumables: nothing is added, removed or re-geared. Its soulshots and healing
	 * potions are switched to auto-use when it carries them. When it leaves the party for any reason (dismissed, owner
	 * logged out, dead past the res window, its own account logged in) it is saved and removed from the world, and then
	 * {@code onLeave} runs. Its row is never deleted.
	 * @param owner the player whose party it joins (solo, or the party leader)
	 * @param companion the loaded, not yet spawned character
	 * @param location where it appears
	 * @param onLeave run once after it has been saved and removed (may be {@code null})
	 * @return {@code true} if it joined; on {@code false} it has already been saved and removed again
	 */
	public boolean addCompanion(Player owner, Player companion, Location location, Runnable onLeave)
	{
		if ((owner == null) || (companion == null) || (location == null) || _mgr._phantoms.containsKey(companion.getObjectId()))
		{
			return false;
		}
		final PartyRole role = roleForClass(companion.getPlayerClass());
		final boolean mage = role.mage;
		armCompanionSupplies(companion, mage);
		_mgr.registerAutoSkills(companion);
		companion.refreshOverloaded();
		companion.spawnMe(location.getX(), location.getY(), location.getZ());
		companion.setOfflinePlay(true); // keeps the AutoUse loop running without a client (see enterWorld)
		companion.setOnlineStatus(true, true);
		companion.setRunning();
		companion.broadcastUserInfo();

		final PhantomData data = new PhantomData(companion, location, null, mage, BuddyRole.NONE);
		data.recruited = true;
		data.companion = true;
		data.onCompanionLeave = onLeave;
		data.companionOwnerId = owner.getObjectId();
		_mgr._phantoms.put(companion.getObjectId(), data);
		_mgr.attachPvpDamageListener(companion, data);
		// Same runtime state as a recruited party member (see createPartyMember): combat roles cast through AutoUse on
		// the target the party manager assigns, supports are cast by hand from the party tick.
		if (!role.isSupport())
		{
			if (!mage && !companion.getAutoUseSettings().getAutoActions().contains(AUTO_ATTACK_ACTION))
			{
				companion.getAutoUseSettings().getAutoActions().add(AUTO_ATTACK_ACTION);
			}
			companion.setAutoPlaying(true);
			AutoUseTaskManager.getInstance().startAutoUseTask(companion);
		}
		_mgr.startSupervising();
		LOGGER.info(_mgr.getClass().getSimpleName() + ": Companion '" + companion.getName() + "' (objId=" + companion.getObjectId() + ", " + companion.getPlayerClass() + ", level " + companion.getLevel() + ") joined " + owner.getName() + " as " + role + ".");
		// On failure the party manager releases it at once, which comes back through despawnCompanion.
		return PhantomPartyManager.getInstance().joinCompanion(owner, companion);
	}

	/** @return {@code true} if the player is a live party companion (a real player's own character run by the AI). */
	public boolean isCompanion(Player player)
	{
		final PhantomData data = (player == null) ? null : _mgr._phantoms.get(player.getObjectId());
		return (data != null) && data.companion;
	}

	/**
	 * Autopilot (testing tool): hands a real, online player's own character to the field-hunter logic, so it hunts exactly
	 * like a hot field phantom around where it stands: the AutoPlay scanner, target deconfliction and post-kill breathers,
	 * the mage casting/kiting tick, rest and roam, class recovery and the class playstyle engine. Nothing is added to its
	 * inventory; its shots and best healing potion are switched to auto-use when it carries them. It never starts PvP and
	 * is released (not revived) when it dies. While on autopilot it counts as a phantom ({@link PhantomManager#isPhantom}).
	 * @param player the player's character, online
	 * @return {@code false} if it cannot start (dead, Olympiad, private store) or this manager already drives it
	 */
	public boolean startAutopilot(Player player)
	{
		if ((player == null) || player.isDead() || player.isInOlympiadMode() || player.isInStoreMode() || _mgr._phantoms.containsKey(player.getObjectId()))
		{
			return false;
		}
		final boolean mage = roleForClass(player.getPlayerClass()).mage;
		armCompanionSupplies(player, mage);
		_mgr.registerAutoSkills(player);
		final PhantomData data = new PhantomData(player, player.getLocation(), null, mage, BuddyRole.NONE);
		data.autopilot = true;
		_mgr._phantoms.put(player.getObjectId(), data);
		if (player.isSitting())
		{
			player.standUp();
		}
		player.setRunning();
		_mgr.enableAutoHunt(player, mage, data);
		_mgr.startSupervising();
		LOGGER.info(_mgr.getClass().getSimpleName() + ": Autopilot on for '" + player.getName() + "' (" + player.getPlayerClass() + ", level " + player.getLevel() + (mage ? ", mage" : "") + ").");
		return true;
	}

	/**
	 * Hands an autopilot character back to its player: the hunter logic lets go, AutoPlay and AutoUse stop and the auto
	 * skills, buffs and auto-attack it was given are cleared (its shot and potion auto-use stay on).
	 * @return {@code false} if the player was not on autopilot
	 */
	public boolean stopAutopilot(Player player)
	{
		final PhantomData data = (player == null) ? null : _mgr._phantoms.get(player.getObjectId());
		if ((data == null) || !data.autopilot)
		{
			return false;
		}
		if (data.livingBotId != 0)
		{
			LivingPopulationManager.getInstance().unpilot(player); // gives back what its bot bag holds
		}
		_mgr._phantoms.remove(player.getObjectId());
		_mgr.unparkHunterPlaystyle(player, data);
		setClaimedMob(data, 0);
		AutoPlayTaskManager.getInstance().stopAutoPlay(player);
		player.getAutoPlaySettings().setOwnTargetScan(true); // its own AutoPlay picks targets again (living as a bot turned it off)
		AutoUseTaskManager.getInstance().stopAutoUseTask(player);
		final AutoUseSettingsHolder autoUse = player.getAutoUseSettings();
		autoUse.getAutoSkills().clear();
		autoUse.getAutoBuffs().clear();
		autoUse.getAutoActions().remove(Integer.valueOf(AUTO_ATTACK_ACTION));
		if (!player.isDead())
		{
			if (player.isSitting())
			{
				player.standUp();
			}
			player.getAI().setIntention(Intention.ACTIVE);
		}
		LOGGER.info(_mgr.getClass().getSimpleName() + ": Autopilot off for '" + player.getName() + "'.");
		return true;
	}

	/**
	 * Tags an autopilot character as living as a Living Population bot (the hot life step drives it), or clears the tag.
	 * @param player the character
	 * @param botId its in-memory row id (negative), or 0 to clear
	 * @return {@code false} if the player is not on autopilot
	 */
	public boolean setAutopilotLiving(Player player, long botId)
	{
		final PhantomData data = (player == null) ? null : _mgr._phantoms.get(player.getObjectId());
		if ((data == null) || !data.autopilot)
		{
			return false;
		}
		data.livingBotId = botId;
		if ((botId == 0) && data.livingIdle)
		{
			data.livingIdle = false;
		}
		return true;
	}

	/** @return {@code true} if the player's own character is on autopilot */
	public boolean isAutopilot(Player player)
	{
		final PhantomData data = (player == null) ? null : _mgr._phantoms.get(player.getObjectId());
		return (data != null) && data.autopilot;
	}

	/**
	 * Why an autopilot leader, or a living bot leading a party of living bots, should hold before its next pull, or null
	 * when it may go: a party member (alive, not teleported far away) that is out of range or low on HP or MP. Always
	 * null for anything else.
	 */
	String autopilotPartyWait(PhantomData data)
	{
		final Player leader = data.player;
		final Party party = (data.autopilot || _mgr.leadsLivingParty(data)) ? leader.getParty() : null;
		if (party == null)
		{
			return null;
		}
		final int recovering = data.partyRecoverOid;
		if ((recovering != 0) && ((System.currentTimeMillis() - data.partyRecoverSince) < AUTOPILOT_PARTY_MAX_RECOVER_MS))
		{
			for (Player member : party.getMembers())
			{
				if ((member.getObjectId() == recovering) && !member.isDead() && (member.calculateDistance2D(leader) <= AUTOPILOT_PARTY_IGNORE_RANGE) && ((member.getCurrentHpPercent() < REST_STAND_PERCENT) || (member.getCurrentMpPercent() < REST_MP_STAND_PERCENT)))
				{
					return member.getName() + " recovering (HP " + (int) member.getCurrentHpPercent() + "%, MP " + (int) member.getCurrentMpPercent() + "%)";
				}
			}
			data.partyRecoverOid = 0; // recovered, dead, gone far or left the party
		}
		else if (recovering != 0)
		{
			data.partyRecoverOid = 0; // waited long enough; a member that dips low again starts a new wait
		}
		for (Player member : party.getMembers())
		{
			if ((member == leader) || member.isDead())
			{
				continue;
			}
			final double distance = member.calculateDistance2D(leader);
			if (distance > AUTOPILOT_PARTY_IGNORE_RANGE)
			{
				continue;
			}
			if (distance > AUTOPILOT_PARTY_WAIT_RANGE)
			{
				return member.getName() + " catching up";
			}
			if ((member.getCurrentHpPercent() < AUTOPILOT_PARTY_HP_PERCENT) || (member.getCurrentMpPercent() < AUTOPILOT_PARTY_MP_PERCENT))
			{
				data.partyRecoverSince = System.currentTimeMillis();
				data.partyRecoverOid = member.getObjectId();
				return member.getName() + " recovering (HP " + (int) member.getCurrentHpPercent() + "%, MP " + (int) member.getCurrentMpPercent() + "%)";
			}
		}
		return null;
	}

	/**
	 * One line on what the field-hunter logic is doing with an autopilot character right now, read from the same state
	 * its ticks decide on (rest, breather, kiting, class recovery, loot, target, roam), plus the last skill it used and
	 * whether the class playstyle or plain AutoUse picks its skills. For the on-screen autopilot status.
	 * @return the status line, or {@code null} if the player is not on autopilot
	 */
	public String autopilotStatus(Player player)
	{
		final PhantomData data = (player == null) ? null : _mgr._phantoms.get(player.getObjectId());
		if ((data == null) || !data.autopilot)
		{
			return null;
		}
		final long now = System.currentTimeMillis();
		final int hp = (int) player.getCurrentHpPercent();
		final int mp = (int) player.getCurrentMpPercent();
		final WorldObject target = player.getTarget();
		final Monster mob = ((target instanceof Monster) && !((Monster) target).isDead()) ? (Monster) target : null;
		final String living = (data.livingBotId != 0) ? LivingPopulationManager.getInstance().pilotStatus(player) : null;
		final String doing;
		if (data.livingIdle && (living != null))
		{
			doing = "Living bot: " + living; // the life step drives it (travel, town, trainer); the hunter logic waits
		}
		else if (data.classRecovering)
		{
			doing = "Class recovery (safe sustain)";
		}
		else if (data.resting)
		{
			doing = "Resting until HP " + REST_STAND_PERCENT + "% and MP " + REST_MP_STAND_PERCENT + "%";
		}
		else if (data.dispersing)
		{
			doing = "Spreading out before hunting";
		}
		else if (data.kiteUntil > now)
		{
			doing = "Kiting back" + ((mob != null) ? " from " + mob.getName() : "");
		}
		else if ((data.huntPauseUntil > 0) && (autopilotPartyWait(data) != null))
		{
			doing = "Waiting for the party: " + autopilotPartyWait(data);
		}
		else if (data.huntPauseUntil > now)
		{
			doing = "Post-kill breather, collecting loot";
		}
		else if (player.getAI().getIntention() == Intention.PICK_UP)
		{
			doing = "Picking up loot";
		}
		else if (mob != null)
		{
			doing = (player.isInCombat() ? "Fighting " : "Going for ") + mob.getName() + " (Lv " + mob.getLevel() + ", " + (int) mob.getCurrentHpPercent() + "% HP)";
		}
		else if (autopilotPartyWait(data) != null)
		{
			doing = "Waiting for the party: " + autopilotPartyWait(data);
		}
		else if (player.isMoving())
		{
			doing = "Roaming: nothing in reach";
		}
		else
		{
			doing = "Looking for a target";
		}
		final Skill last = player.getLastSkillCast();
		return ((living != null) && !data.livingIdle ? ("[Living: " + living + "]  ") : "") + doing + "  |  HP " + hp + "% MP " + mp + "%" + ((last != null) ? "  |  last skill: " + last.getName() : "") + "  |  " + (data.playstyleParked ? "class playstyle" : "AutoUse") + (data.mage ? ", caster" : "");
	}

	/**
	 * Tears a companion down: saves and logs it out the way a real player leaves, then runs its leave callback. If its
	 * own account has logged in meanwhile, stock character select already saved and removed this copy, and a new
	 * instance may be in the world under the same objectId, so this stale copy is neither saved nor deleted again.
	 */
	void despawnCompanion(PhantomData data)
	{
		final Player companion = data.player;
		final int objectId = companion.getObjectId();
		try
		{
			AutoPlayTaskManager.getInstance().stopAutoPlay(companion);
			AutoUseTaskManager.getInstance().stopAutoUseTask(companion);
			if (World.getInstance().getPlayer(objectId) == companion)
			{
				Disconnection.of(companion).storeAndDelete();
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to save companion " + companion.getName() + ": " + e.getMessage());
		}
		_mgr._phantoms.remove(objectId);
		LOGGER.info(_mgr.getClass().getSimpleName() + ": Companion '" + companion.getName() + "' left and was saved.");
		if (data.onCompanionLeave != null)
		{
			try
			{
				data.onCompanionLeave.run();
			}
			catch (Exception e)
			{
				LOGGER.warning(_mgr.getClass().getSimpleName() + ": Companion leave callback failed for " + companion.getName() + ": " + e.getMessage());
			}
		}
	}
}
