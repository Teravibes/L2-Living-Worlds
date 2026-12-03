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
package org.l2jmobius.gameserver.modules;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.managers.PhantomManager.PartyRole;
import org.l2jmobius.gameserver.managers.PhantomPvpManager;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.creature.Team;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;

/**
 * The team-event extension point, handed to a module through {@link ModuleContext#teams()}. It puts players and
 * phantoms on a blue or red team using the server's own event rules: team members cannot hurt each other, enemies
 * can, a team circle shows over every head, nobody pays a death penalty and parties cannot cross teams.
 * <p>
 * A team fighter is a geared phantom that hunts the nearest living enemy in sight and walks to a rally point when
 * none is. The platform owns that behavior; a module owns the rules: who plays, scoring, respawns and prizes.
 */
public class ModuleTeams
{
	/**
	 * Players held by {@link #lock}, with the immobilized and invulnerable state each had before, so unlocking restores
	 * exactly that state instead of clearing it (FPC-245, FPC-253).
	 */
	private static final java.util.Map<Integer, boolean[]> _locked = new java.util.concurrent.ConcurrentHashMap<>(); // shared: the flags are global

	/**
	 * FPC-259: the server's event flags (on event, solo, BLUE/RED) are global and carry no event identity, so one team
	 * event runs at a time. The module whose surface holds live participants owns it; another module's spawn and join
	 * calls are refused until every participant has left, been discarded or gone offline.
	 */
	private static ModuleTeams _owner;
	private final java.util.Set<Integer> _members = java.util.concurrent.ConcurrentHashMap.newKeySet();
	/** FPC-272: everyone any module put on a team, so stock events (TvT, CtF, Deathmatch) on the same flags stay apart. */
	private static final java.util.Set<Integer> PARTICIPANTS = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/** @return {@code true} if a module put this player (or fighter) on a team event, as opposed to a stock event */
	public static boolean isParticipant(Player player)
	{
		return (player != null) && PARTICIPANTS.contains(player.getObjectId());
	}

	ModuleTeams()
	{
	}

	/** @return {@code true} if team fighters can run on this server (fake players and phantom PvP are on) */
	public boolean available()
	{
		return FakePlayersConfig.FAKE_PLAYERS_ENABLED && PhantomPvpManager.pvpEnabled();
	}

	/**
	 * Puts a team fighter at a spot.
	 * @param blue {@code true} for the blue team, {@code false} for red
	 * @param where where it appears
	 * @param rally where it heads when no enemy is in sight, or {@code null} to stay put
	 * @param level its level
	 * @param role the archetype it is geared as
	 * @param enchant the +level on its weapon and armor
	 * @param name its name, or {@code null} for a random one
	 * @param classId the exact class, or 0 or less for any in the role
	 * @return the fighter, or {@code null} if it could not be made
	 */
	public Player spawn(boolean blue, Location where, Location rally, int level, PartyRole role, int enchant, String name, int classId)
	{
		if (!claim())
		{
			return null;
		}
		return track(PhantomManager.getInstance().spawnTeamFighter(blue ? Team.BLUE : Team.RED, where, rally, level, role, enchant, name, classId));
	}

	/**
	 * Takes the single team-event slot for this module, or confirms it already has it (FPC-259).
	 * @return {@code false} if another module's event still has live participants
	 */
	private boolean claim()
	{
		synchronized (ModuleTeams.class)
		{
			if ((_owner != null) && (_owner != this) && _owner.hasLiveMembers())
			{
				java.util.logging.Logger.getLogger("ModuleTeams").warning("ModuleTeams: another module's team event is still running; only one runs at a time.");
				return false;
			}
			// FPC-272: a stock event (TvT, CtF, Deathmatch) uses the same global flags, so wait for it to finish too.
			for (Player p : org.l2jmobius.gameserver.model.World.getInstance().getPlayers())
			{
				if (p.isOnEvent() && !isParticipant(p))
				{
					java.util.logging.Logger.getLogger("ModuleTeams").warning("ModuleTeams: a stock event is running; a team event waits until it ends.");
					return false;
				}
			}
			_owner = this;
			return true;
		}
	}

	/** @return {@code true} if any participant this surface added is still in the world and on the event */
	boolean hasLiveMembers()
	{
		_members.removeIf(id ->
		{
			final Player p = org.l2jmobius.gameserver.model.World.getInstance().getPlayer(id);
			final boolean gone = (p == null) || !p.isOnEvent();
			if (gone)
			{
				PARTICIPANTS.remove(id);
			}
			return gone;
		});
		return !_members.isEmpty();
	}

	private Player track(Player player)
	{
		if (player != null)
		{
			_members.add(player.getObjectId());
			PARTICIPANTS.add(player.getObjectId());
		}
		return player;
	}

	/** Puts a free-for-all fighter at a spot: on no team, an enemy of every other solo player. Same arguments as {@link #spawn}. */
	public Player spawnSolo(Location where, Location rally, int level, PartyRole role, int enchant, String name, int classId)
	{
		if (!claim())
		{
			return null;
		}
		return track(PhantomManager.getInstance().spawnTeamFighter(Team.NONE, true, where, rally, level, role, enchant, name, classId));
	}

	/**
	 * Borrows Living Population bots for an event, cold or hot, whatever they were doing: up to {@code count} bots whose level is within
	 * {@code spread} of {@code level} and whose class passes {@code classOk}, the nearest level first and random among equals. Never taken: a player's
	 * character on autopilot, a bot the platform keeps cold (busy, raiding, on a siege, logged off), one in a real Olympiad game or queue, one in a
	 * player's party or store trade, one already drafted, one dead or in a duel. Each bot is made live where it stands (the live bot limit does not
	 * apply) and held: nothing else moves, fights or cools it until {@link #release}. It keeps its own gear, shots and potions, and earns nothing
	 * from the event but what its row would earn.
	 * <p>
	 * {@code ready} is called once, on a game thread, with the live characters that arrived: after all of them did, or after 10 seconds (a bot that is
	 * late is let go at once). It gets an empty list when nobody could be drafted, so the event runs smaller or is skipped. Drafted bots are not on a
	 * team yet: {@link #enlist} or {@link #enlistSolo} each one, and {@link #release} every one when the event ends.
	 * @param level the level the event centres on
	 * @param spread how many levels either side count
	 * @param count how many bots at most
	 * @param classOk which classes the event takes
	 * @param ready told which bots came
	 */
	public void draft(int level, int spread, int count, Predicate<PlayerClass> classOk, Consumer<List<Player>> ready)
	{
		if (ready == null)
		{
			return;
		}
		if ((count <= 0) || (classOk == null) || !available() || !claim())
		{
			org.l2jmobius.commons.threads.ThreadPool.execute(() -> ready.accept(List.of()));
			return;
		}
		LivingPopulationManager.getInstance().draftBots(level, spread, count, classId ->
		{
			final PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
			try
			{
				return (playerClass != null) && classOk.test(playerClass);
			}
			catch (RuntimeException e)
			{
				java.util.logging.Logger.getLogger("ModuleTeams").warning("ModuleTeams.draft: the class filter failed: " + e);
				return false;
			}
		}, ready);
	}

	/**
	 * Puts a drafted bot on a team, as {@link #spawn} does a made fighter: held at its place, invulnerable and immobilized until
	 * {@link #hold} releases it, fully buffed, out of any party that crosses teams. It uses its own potions. {@link #revive}, {@link #hold},
	 * {@link #setRally}, {@link #isFighter} and {@link #teamOf} then work on it as on a made fighter.
	 * @param bot a bot {@link #draft} gave this module
	 * @param blue {@code true} for the blue team, {@code false} for red
	 * @return {@code false} if refused: not a drafted bot, another module's team event is running (FPC-259), or team fighters cannot run
	 */
	public boolean enlist(Player bot, boolean blue)
	{
		return enlist(bot, blue ? Team.BLUE : Team.RED, false);
	}

	/** Puts a drafted bot into a free-for-all, as {@link #spawnSolo} does a made fighter: on no team, an enemy of every other solo player. Same refusals as {@link #enlist}. */
	public boolean enlistSolo(Player bot)
	{
		return enlist(bot, Team.NONE, true);
	}

	private boolean enlist(Player bot, Team team, boolean solo)
	{
		if ((bot == null) || !PhantomManager.getInstance().isDrafted(bot) || !claim())
		{
			return false;
		}
		if (!PhantomManager.getInstance().enlistDrafted(bot, team, solo))
		{
			return false;
		}
		track(bot);
		return true;
	}

	/**
	 * Gives a drafted bot back: off its team, revived if it died, its row saved once (the shots and potions it spent are real), then put back where it
	 * was with the health it had, and let go. It cools by itself as usual once no player is near. Does nothing for a bot that is not drafted. Call it for
	 * every drafted bot when the event ends, enlisted or not.
	 */
	public void release(Player bot)
	{
		if (bot == null)
		{
			return;
		}
		_members.remove(bot.getObjectId());
		PARTICIPANTS.remove(bot.getObjectId());
		LivingPopulationManager.getInstance().releaseDrafted(bot);
	}

	/**
	 * Puts a real player into a free-for-all: on no team, an enemy of every other solo player.
	 * @return {@code false} if refused because another module's team event is running (FPC-259)
	 */
	public boolean joinSolo(Player player)
	{
		if ((player == null) || !claim())
		{
			return false;
		}
		track(player);
		if (player.isInParty())
		{
			player.leaveParty(); // FPC-271: a free-for-all has no parties, and a party blocks attacks between its members
		}
		player.setTeam(Team.NONE);
		player.setOnSoloEvent(true);
		player.setOnEvent(true);
		return true;
	}

	/** Strips a real player's buffs and gives the ones a spawned fighter arrives with (full buff set plus the class's own self-buffs). */
	public void buffLikeFighter(Player player)
	{
		PhantomManager.getInstance().buffLikeFighter(player);
	}

	/** Locks a real player in place and makes them untouchable (for a countdown), or frees them. */
	public void lock(Player player, boolean locked)
	{
		if (player == null)
		{
			return;
		}
		if (locked)
		{
			_locked.putIfAbsent(player.getObjectId(), new boolean[] { player.isImmobilized(), player.isInvulRaw() });
			player.setImmobilized(true);
			player.setInvul(true);
		}
		else
		{
			unlock(player);
		}
	}

	/** Restores what {@link #lock} changed; does nothing for a player it does not hold. */
	private void unlock(Player player)
	{
		final boolean[] before = _locked.remove(player.getObjectId());
		if (before != null)
		{
			player.setImmobilized(before[0]);
			player.setInvul(before[1]);
		}
	}

	/** Brings a player or fighter, and its servitor, to full HP, MP and CP. */
	public void fullHeal(Player player)
	{
		PhantomManager.getInstance().fullHeal(player);
	}

	/**
	 * Puts these players in one party, the first as leader. All of them must be on the same blue or red team (a
	 * free-for-all has no parties); otherwise nothing changes. Only once the whole list is valid does each member leave
	 * the party it was in (FPC-255). A party holds nine at most; extras are ignored.
	 * @return {@code true} if the party was formed
	 */
	public boolean formParty(java.util.List<Player> members)
	{
		if ((members == null) || (members.size() < 2))
		{
			return false;
		}
		final java.util.List<Player> chosen = new java.util.ArrayList<>();
		final Player leader = members.get(0);
		for (Player p : members)
		{
			if (chosen.size() >= 9)
			{
				break;
			}
			if ((p == null) || chosen.contains(p) || !p.isOnEvent() || p.isOnSoloEvent() || (p.getTeam() == Team.NONE) || (leader == null) || (p.getTeam() != leader.getTeam()))
			{
				java.util.logging.Logger.getLogger("ModuleTeams").warning("ModuleTeams.formParty refused: every member must be a distinct player on the leader's event team.");
				return false;
			}
			chosen.add(p);
		}
		try
		{
			for (Player p : chosen)
			{
				if (p.isInParty())
				{
					p.leaveParty();
				}
			}
			leader.setParty(new org.l2jmobius.gameserver.model.groups.Party(leader, org.l2jmobius.gameserver.model.groups.PartyDistributionType.FINDERS_KEEPERS));
			for (int i = 1; i < chosen.size(); i++)
			{
				chosen.get(i).joinParty(leader.getParty());
			}
			return true;
		}
		catch (Exception e)
		{
			java.util.logging.Logger.getLogger("ModuleTeams").warning("ModuleTeams.formParty failed: " + e);
			return false;
		}
	}

	/** Breaks up the party this player is in. */
	public void disbandParty(Player member)
	{
		if ((member != null) && member.isInParty())
		{
			member.getParty().disbandParty();
		}
	}

	/**
	 * Puts a real player on a team. They keep their own gear and skills.
	 * @return {@code false} if refused because another module's team event is running (FPC-259)
	 */
	public boolean join(Player player, boolean blue)
	{
		if ((player == null) || !claim())
		{
			return false;
		}
		track(player);
		player.setOnSoloEvent(false); // FPC-247: a stale solo flag would bypass the teammate protection
		player.setTeam(blue ? Team.BLUE : Team.RED);
		player.setOnEvent(true);
		leaveMixedParty(player);
		return true;
	}

	/**
	 * FPC-271: a party member cannot attack another member (the party check comes before the event one), so a player
	 * whose party holds anyone who is not on the same event team leaves it.
	 */
	public static void leaveMixedParty(Player player)
	{
		if (!player.isInParty())
		{
			return;
		}
		for (Player member : player.getParty().getMembers())
		{
			if ((member != player) && (!member.isOnEvent() || member.isOnSoloEvent() || (member.getTeam() != player.getTeam())))
			{
				player.leaveParty();
				return;
			}
		}
	}

	/** Takes a real player off their team, and frees them if {@link #lock} still holds them. */
	public void leave(Player player)
	{
		if (player != null)
		{
			_members.remove(player.getObjectId());
			PARTICIPANTS.remove(player.getObjectId());
			unlock(player);
			player.setOnEvent(false);
			player.setOnSoloEvent(false);
			player.setTeam(Team.NONE);
		}
	}

	/** @return {@code true} for blue, {@code false} for red, or {@code null} if the player is on no team */
	public Boolean teamOf(Player player)
	{
		if ((player == null) || (player.getTeam() == Team.NONE))
		{
			return null;
		}
		return player.getTeam() == Team.BLUE;
	}

	/** @return {@code true} if this player is a team fighter made through {@link #spawn} or a drafted bot put on a team by {@link #enlist} */
	public boolean isFighter(Player player)
	{
		return PhantomManager.getInstance().isTeamFighter(player);
	}

	/**
	 * Holds or releases a fighter. A held fighter buffs but does not move, fight or take damage. A new fighter starts
	 * held, so a module can set a whole event up and release everyone at once.
	 */
	public void hold(Player fighter, boolean hold)
	{
		PhantomManager.getInstance().holdTeamFighter(fighter, hold);
	}

	/** Changes where a fighter heads when no enemy is in sight. */
	public void setRally(Player fighter, Location rally)
	{
		PhantomManager.getInstance().setTeamRally(fighter, rally);
	}

	/** Brings a fighter back at full strength at a spot, on the same team. */
	public void revive(Player fighter, Location where)
	{
		PhantomManager.getInstance().reviveTeamFighter(fighter, where);
	}

	/** Takes a fighter off its team and removes it. A drafted bot is released instead ({@link #release}), never removed. */
	public void discard(Player fighter)
	{
		if (fighter != null)
		{
			_members.remove(fighter.getObjectId());
			PARTICIPANTS.remove(fighter.getObjectId());
		}
		PhantomManager.getInstance().discardTeamFighter(fighter);
	}

	/** @return {@code true} if the player is a fake player */
	public boolean isPhantom(Player player)
	{
		return PhantomManager.getInstance().isPhantom(player);
	}
}
