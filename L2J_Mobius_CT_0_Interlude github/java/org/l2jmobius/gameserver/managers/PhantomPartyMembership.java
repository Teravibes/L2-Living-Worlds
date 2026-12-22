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

import static org.l2jmobius.gameserver.managers.PhantomPartyManager.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.logging.Level;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.managers.PhantomManager.PartyRole;
import org.l2jmobius.gameserver.managers.PhantomPartyManager.*;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.CommandChannel;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.groups.PartyDistributionType;
import org.l2jmobius.gameserver.model.groups.PartyMessageType;
import org.l2jmobius.gameserver.model.olympiad.Olympiad;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;

/** Who is in a phantom party: recruiting, invites, allied groups, living bot parties, leaving and repair. Bodies moved unchanged from {@link PhantomPartyManager}; state stays in the manager. */
final class PhantomPartyMembership
{
	private final PhantomPartyManager _mgr;

	PhantomPartyMembership(PhantomPartyManager owner)
	{
		_mgr = owner;
	}

	/**
	 * Spawns and walks in one level-matched member per wanted role, up to the party's free slots. Staggered so a
	 * multi-role request trickles in like separate people answering the shout.
	 */
	public void recruitFromShout(Player leader, List<PhantomManager.Recruit> recruits, int level)
	{
		if ((leader == null) || (recruits == null) || recruits.isEmpty())
		{
			return;
		}
		if (!recruitPlaceAllowed(leader))
		{
			leader.sendPacket(new CreatureSay(leader, ChatType.WHISPER, "Party", TOWN_ONLY_REFUSAL));
			return;
		}
		int slots = freeSlots(leader);
		if (slots <= 0)
		{
			leader.sendPacket(new CreatureSay(leader, ChatType.WHISPER, "Party", "your party is full"));
			return;
		}
		// Optional requested level (e.g. "lfm buffer lvl 57"), clamped and honoured exactly; otherwise each member
		// rolls its own level near the recruiter's (a real pickup group is never eight identical levels).
		final boolean explicitLevel = level > 0;
		final int requestedLevel = explicitLevel ? Math.max(1, Math.min(80, level)) : leader.getLevel();
		// A solo player who shouts for support while lying dead can't complete the normal "invite me" handshake (a
		// corpse has nobody to target and /invite). Capture that here so the arriving recruit self-invites and rezzes
		// on the spot. Only the summon-time state counts; a normal live call keeps today's flow.
		final boolean summonedWhileDead = leader.isDead();
		int spawned = 0;
		for (PhantomManager.Recruit recruit : recruits)
		{
			if ((spawned >= slots) || (spawned >= MAX_PER_REQUEST))
			{
				break;
			}
			final PhantomManager.Recruit wanted = recruit;
			final int order = spawned;
			final int memberLevel = explicitLevel ? requestedLevel : spreadLevel(requestedLevel);
			ThreadPool.schedule(() -> spawnAndApproach(leader, wanted, memberLevel, summonedWhileDead), 400L + (order * SPAWN_STAGGER) + Rnd.get(300));
			spawned++;
		}
	}

	/** What a player hears when FakePlayerRecruitTownOnly turns down a party call made outside a town. */
	static final String TOWN_ONLY_REFUSAL = "Nobody answers out here. Look for a party in a town.";

	/**
	 * Whether the player may call phantoms to their party where they stand. With FakePlayerRecruitTownOnly on, only
	 * inside a town or village (FPC-521), so a party is gathered in town and walks out to hunt, as in retail.
	 */
	static boolean recruitPlaceAllowed(Player player)
	{
		return !FakePlayersConfig.FAKE_PLAYER_RECRUIT_TOWN_ONLY || player.isInsideZone(ZoneId.TOWN);
	}

	/** Open party slots a recruiter can still fill, minus members already on the way to them. */
	private int freeSlots(Player leader)
	{
		final int cap = leader.isInParty() ? (9 - leader.getParty().getMemberCount()) : 8;
		int incoming = 0;
		for (Member m : _mgr._members.values())
		{
			if ((m.owner == leader) && !m.partied && !m.npc.isDead() && (World.getInstance().findObject(m.npc.getObjectId()) != null))
			{
				incoming++;
			}
		}
		if ((cap - incoming) <= 0)
		{
			LOGGER.info("Recruit shout from " + leader.getName() + " answered 'party is full': " + (leader.isInParty() ? ("party of " + leader.getParty().getMemberCount()) : "no party") + ", " + incoming + " recruits already on their way");
		}
		return cap - incoming;
	}

	/** The recruit among the two players of a trade, or null when neither is one. */
	Member memberOf(Player a, Player b)
	{
		final Member first = (a == null) ? null : _mgr._members.get(a.getObjectId());
		return (first != null) ? first : ((b == null) ? null : _mgr._members.get(b.getObjectId()));
	}

	/**
	 * The spot a recruit spawns at. In a peace zone (town) it is a far anchor so the recruit walks in for effect;
	 * anywhere else it is a short, geo-validated offset right beside the leader, so it never spawns in a wall or a
	 * neighbouring room and never has to jog through mob packs to reach the party. {@code getValidLocation} clamps the
	 * offset back onto the leader's own reachable mesh, so the landing tile is always on the same side of any wall.
	 */
	private Location recruitSpawnAnchor(Player leader)
	{
		final double angle = Rnd.nextDouble() * 2 * Math.PI;
		if (leader.isInsideZone(ZoneId.PEACE))
		{
			final int distance = Rnd.get(APPROACH_MIN, APPROACH_MAX);
			return new Location(leader.getX() + (int) (Math.cos(angle) * distance), leader.getY() + (int) (Math.sin(angle) * distance), leader.getZ());
		}
		final int distance = Rnd.get(ADJACENT_MIN, ADJACENT_MAX);
		final Location beside = new Location(leader.getX() + (int) (Math.cos(angle) * distance), leader.getY() + (int) (Math.sin(angle) * distance), leader.getZ());
		return GeoEngine.getInstance().getValidLocation(leader, beside);
	}

	/** Spawns a member near the leader (walk-in distance in town, right beside them in the field) and starts it moving to its slot. */
	private void spawnAndApproach(Player leader, PhantomManager.Recruit recruit, int level, boolean rezOnArrival)
	{
		if ((leader == null) || !leader.isOnline())
		{
			return;
		}
		final Location anchor = recruitSpawnAnchor(leader);
		final Player npc = PhantomManager.getInstance().spawnPartyMember(anchor, level, recruit.role, recruit.classId, recruit.race);
		if (npc == null)
		{
			return;
		}
		final Member member = new Member(npc, recruit.role);
		member.owner = leader;
		member.rezOnArrival = rezOnArrival;
		member.pendingSince = System.currentTimeMillis();
		parkPanicButtons(member);
		PhantomPlaystyleEngine.parkAutoSkills(npc, member.play, recruit.role.name()); // the playstyle engine owns offensive casting + listed panic/limit self-buffs
		_mgr._members.put(npc.getObjectId(), member);
		_mgr.startTicking();
		npc.setRunning();
		npc.getAI().setIntention(Intention.MOVE_TO, _mgr.formationSpot(member, leader)); // head for its own slot, not the leader's tile
		// Answer the shout so it feels like a person reacting to the LFM, then it jogs over. The brain phrases it
		// naturally when up; otherwise the canned omw line keeps it from going silent.
		_mgr.speakEvent(member, true, //
			"You just saw " + leader.getName() + " shout that they want a " + recruit.role.name().toLowerCase() + " around level " + level //
				+ " for a hunting party. Answer the shout out loud in one line: you're up for it, tell them to invite you.", //
			omwLine(recruit.role));
	}

	private static String omwLine(PartyRole role)
	{
		switch (role)
		{
			case HEALER:
			{
				return Rnd.nextBoolean() ? "i can heal, omw" : "healer here, coming";
			}
			case BUFFER:
			{
				return Rnd.nextBoolean() ? "can buff, otw" : "i'll buff, omw";
			}
			case TANK:
			{
				return Rnd.nextBoolean() ? "tank here, omw" : "i can tank, coming";
			}
			case NUKER:
			{
				return Rnd.nextBoolean() ? "nuker, omw" : "mage here, coming";
			}
			case SINGER:
			{
				return Rnd.nextBoolean() ? "sws here, omw" : "got songs, coming";
			}
			case DANCER:
			{
				return Rnd.nextBoolean() ? "bd here, omw" : "got dances, coming";
			}
			default:
			{
				return Rnd.nextBoolean() ? "omw" : "coming, inv me";
			}
		}
	}

	/** @return the owner's allied parties, empty when it has none */
	List<AlliedGroup> alliedOf(Player owner)
	{
		final List<AlliedGroup> groups = (owner == null) ? null : _mgr._allied.get(owner.getObjectId());
		return (groups == null) ? List.of() : groups;
	}

	/**
	 * Why the player cannot bring another allied party now, or {@code null} when it can. A command channel is made of
	 * parties and its leader leads one, so the player must lead a party of its own (its recruits are enough).
	 * @param owner the player
	 * @return the reason to tell the player ("" for nothing to say), or {@code null}
	 */
	public String alliedRefusal(Player owner)
	{
		if ((owner == null) || !owner.isOnline())
		{
			return "";
		}
		if (!owner.isInParty() || (owner.getParty().getMemberCount() < 2))
		{
			return "Lead a party of your own first: allied parties join your command channel.";
		}
		if (!owner.getParty().isLeader(owner))
		{
			return "Only your party's leader can bring allied parties.";
		}
		final CommandChannel channel = owner.getParty().getCommandChannel();
		if ((channel != null) && (channel.getLeader() != owner))
		{
			return "Your party is in someone else's command channel.";
		}
		if (owner.isInOlympiadMode() || owner.isInDuel())
		{
			return "Not during a duel or an Olympiad match.";
		}
		if (!mayStartChannel(owner))
		{
			return "Command channels can only be formed by the leader of a level 5 clan, a Baron with Clan Imperium, or a player carrying a Strategy Guide (FakePlayerAlliedRetailChannel is on).";
		}
		if (alliedOf(owner).size() >= MAX_ALLIED_PARTIES)
		{
			return "You already lead " + MAX_ALLIED_PARTIES + " allied parties (" + (MAX_ALLIED_PARTIES + 1) + " parties in all, the most a command channel takes here).";
		}
		return null;
	}

	/** @return whether the player may start (or already leads) the command channel its allied parties join */
	private static boolean mayStartChannel(Player owner)
	{
		final boolean leadsChannel = owner.isInParty() && owner.getParty().isInCommandChannel() && (owner.getParty().getCommandChannel().getLeader() == owner);
		final boolean leadsLevel5Clan = owner.isClanLeader() && (owner.getClan() != null) && (owner.getClan().getLevel() >= 5);
		final boolean strategyGuide = owner.getInventory().getItemByItemId(STRATEGY_GUIDE_ID) != null;
		final boolean imperium = (owner.getPledgeClass() >= 5) && (owner.getKnownSkill(CLAN_IMPERIUM_ID) != null);
		return PhantomAlliedRules.mayFormChannel(FakePlayersConfig.FAKE_PLAYER_ALLIED_RETAIL_CHANNEL, leadsChannel, leadsLevel5Clan, strategyGuide, imperium);
	}

	/**
	 * Opens a new allied party for the player, numbered with the lowest free number. Its members are added with
	 * {@link #joinAlliedLiving} (living bots) or come with {@link #formAlliedPhantoms} (phantoms).
	 * @param owner the player
	 * @param living living bots (true) or phantoms (false)
	 * @return the new allied party, or {@code null} when the player may not have one now ({@link #alliedRefusal})
	 */
	public AlliedGroup openAlliedGroup(Player owner, boolean living)
	{
		synchronized (_mgr._allied)
		{
			if (alliedRefusal(owner) != null)
			{
				return null;
			}
			final List<AlliedGroup> groups = _mgr._allied.computeIfAbsent(owner.getObjectId(), id -> new CopyOnWriteArrayList<>());
			final List<Integer> taken = new ArrayList<>();
			for (AlliedGroup existing : groups)
			{
				taken.add(existing.number);
			}
			final AlliedGroup group = new AlliedGroup(PhantomAlliedRules.nextNumber(taken), living);
			groups.add(group);
			return group;
		}
	}

	/**
	 * Drops an allied party from the player's list (its members are released separately). Called once its last member is
	 * gone, on a dismiss, or by the living population when no bot came.
	 */
	public void closeAlliedGroup(Player owner, AlliedGroup group)
	{
		if ((owner == null) || (group == null))
		{
			return;
		}
		synchronized (_mgr._allied)
		{
			final List<AlliedGroup> groups = _mgr._allied.get(owner.getObjectId());
			if (groups != null)
			{
				groups.remove(group);
				if (groups.isEmpty())
				{
					_mgr._allied.remove(owner.getObjectId());
				}
			}
		}
	}

	/** Drops an allied party that no member reached (its living bots all failed to go live). */
	public void closeAlliedIfEmpty(Player owner, AlliedGroup group)
	{
		if ((group != null) && _mgr._members.values().stream().noneMatch(m -> m.allied == group))
		{
			closeAlliedGroup(owner, group);
		}
	}

	/** @return whether the allied party is still one of the player's (not dismissed or emptied) */
	public boolean alliedOpen(Player owner, AlliedGroup group)
	{
		return alliedOf(owner).contains(group);
	}

	/**
	 * Brings a full allied party of phantoms (a tank, a healer, a buffer and six damage dealers near the player's level)
	 * into the player's command channel. They spawn near the player like recruits answering a shout and are in their
	 * party at once (a clientless party has no invite to answer).
	 * @param owner the player
	 * @return what to tell the player when it failed, or {@code null} when the party came
	 */
	public String formAlliedPhantoms(Player owner)
	{
		final String refusal = alliedRefusal(owner);
		if (refusal != null)
		{
			return refusal;
		}
		if (!recruitPlaceAllowed(owner))
		{
			return TOWN_ONLY_REFUSAL;
		}
		final AlliedGroup group = openAlliedGroup(owner, false);
		if (group == null)
		{
			return "";
		}
		final List<PhantomManager.Recruit> roster = new ArrayList<>();
		roster.add(new PhantomManager.Recruit(PartyRole.TANK, 0));
		roster.add(new PhantomManager.Recruit(PartyRole.HEALER, 0));
		roster.add(new PhantomManager.Recruit(PartyRole.BUFFER, 0));
		while (roster.size() < 9)
		{
			roster.add(PhantomManager.rollDpsRecruit(null));
		}
		final List<Member> joined = new ArrayList<>();
		for (PhantomManager.Recruit recruit : roster)
		{
			final int level = Math.max(1, Math.min(80, owner.getLevel() + Rnd.get(-ALLIED_LEVEL_SPREAD, ALLIED_LEVEL_SPREAD)));
			final Player npc = PhantomManager.getInstance().spawnPartyMember(recruitSpawnAnchor(owner), level, recruit.role, recruit.classId, recruit.race);
			if (npc == null)
			{
				continue; // the phantom limit (PhantomMaxCount) is reached
			}
			final Member member = new Member(npc, recruit.role);
			member.owner = owner;
			member.allied = group;
			member.pendingSince = System.currentTimeMillis();
			parkPanicButtons(member);
			PhantomPlaystyleEngine.parkAutoSkills(npc, member.play, recruit.role.name()); // the playstyle engine owns offensive casting, like any recruit
			_mgr._members.put(npc.getObjectId(), member);
			if (joinAlliedParty(member))
			{
				npc.setRunning();
				joined.add(member);
			}
			else
			{
				release(member, false);
			}
		}
		if (joined.size() < 2)
		{
			for (Member member : joined)
			{
				release(member, false);
			}
			closeAlliedGroup(owner, group);
			return "No allied party could be formed: the phantom limit (PhantomMaxCount) is reached.";
		}
		_mgr.startTicking();
		LOGGER.info("Allied party " + group.number + " of " + joined.size() + " phantoms joined " + owner.getName() + "'s command channel");
		return null;
	}

	/**
	 * Puts a live living bot into an allied party of the player's, with the full recruited-member AI. Like
	 * {@link #joinFromTownFake(Player, Player, Consumer, BiPredicate)}, but into the allied party instead of the player's
	 * own one. When the member is released for any reason, {@code afterRelease} runs with where it was last seen.
	 * @return whether it joined; when not, it has already been released
	 */
	public boolean joinAlliedLiving(Player owner, Player member, AlliedGroup group, Consumer<Location> afterRelease, BiPredicate<Player, Player> travel)
	{
		if ((owner == null) || (member == null) || (group == null) || _mgr._members.containsKey(member.getObjectId()))
		{
			return false;
		}
		final PartyRole role = PhantomManager.roleForClass(member.getPlayerClass());
		final Member state = new Member(member, role);
		state.owner = owner;
		state.allied = group;
		state.pendingSince = System.currentTimeMillis();
		state.afterRelease = afterRelease;
		state.travel = travel;
		parkPanicButtons(state);
		PhantomPlaystyleEngine.parkAutoSkills(member, state.play, role.name());
		_mgr._members.put(member.getObjectId(), state);
		_mgr.startTicking();
		if (joinAlliedParty(state))
		{
			return true;
		}
		release(state, false);
		return false;
	}

	/**
	 * Puts an allied member into its allied party and that party into the owner's command channel: the first member
	 * founds the party, the owner's party founds the channel when there is none. Also mends a member that fell out.
	 * @return whether the member is in its allied party, in the owner's channel
	 */
	private boolean joinAlliedParty(Member state)
	{
		final Player owner = state.owner;
		final Player npc = state.npc;
		final AlliedGroup group = state.allied;
		if ((owner == null) || (group == null) || !owner.isOnline() || !owner.isInParty() || !owner.getParty().isLeader(owner) || npc.isDead() || !alliedOpen(owner, group))
		{
			return false;
		}
		try
		{
			synchronized (group)
			{
				if (npc.isInParty() && (npc.getParty() != group.party))
				{
					leaveParty(npc);
				}
				if (!npc.isInParty())
				{
					final Party party = group.party;
					if ((party != null) && (party.getMemberCount() > 0) && (party.getLeader() != null) && (party.getLeader().getParty() == party))
					{
						if (party.getMemberCount() >= 9)
						{
							return false;
						}
						npc.joinParty(party);
					}
					else
					{
						npc.setParty(new Party(npc, PartyDistributionType.RANDOM)); // the party's first member (again) leads it
						group.party = npc.getParty();
					}
				}
				final Party ownerParty = owner.getParty();
				if (!ownerParty.isInCommandChannel())
				{
					if (!mayStartChannel(owner))
					{
						return false; // the retail rule is on and the player lost what let it form the channel
					}
					new CommandChannel(owner);
				}
				final CommandChannel channel = ownerParty.getCommandChannel();
				final Party party = group.party;
				if ((channel != null) && (party != null) && (party.getCommandChannel() != channel))
				{
					if (party.getCommandChannel() != null)
					{
						party.getCommandChannel().removeParty(party);
					}
					channel.addParty(party);
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to put " + npc.getName() + " into allied party " + group.number + ": " + e.getMessage());
			return false;
		}
		state.partied = true;
		state.following = true;
		state.assist = true;
		state.graceUntil = 0;
		_mgr.ensureFollow(state);
		return isPartiedWith(state);
	}

	/**
	 * Sends allied parties home: their phantoms leave, their living bots go back to their own lives.
	 * @param owner the player
	 * @param number the allied party's number, or 0 for all of them
	 * @return what to tell the player when there was none, or {@code null}
	 */
	public String dismissAllied(Player owner, int number)
	{
		int dismissed = 0;
		for (AlliedGroup group : new ArrayList<>(alliedOf(owner)))
		{
			if ((number != 0) && (group.number != number))
			{
				continue;
			}
			for (Member member : new ArrayList<>(_mgr._members.values()))
			{
				if (member.allied == group)
				{
					release(member, false);
				}
			}
			closeAlliedGroup(owner, group);
			dismissed++;
		}
		if (dismissed > 0)
		{
			return null;
		}
		return (number == 0) ? "You have no allied parties." : ("You have no allied party " + number + ".");
	}

	/** @return one line per allied party of the player: its number, kind, size and leader */
	public List<String> alliedStatus(Player owner)
	{
		final List<String> lines = new ArrayList<>();
		for (AlliedGroup group : alliedOf(owner))
		{
			int count = 0;
			int dead = 0;
			for (Member member : _mgr._members.values())
			{
				if (member.allied == group)
				{
					count++;
					if (member.npc.isDead())
					{
						dead++;
					}
				}
			}
			final Party party = group.party;
			final Player leader = (party == null) ? null : party.getLeader();
			lines.add("Party " + group.number + " (" + (group.living ? "living bots" : "phantoms") + "): " + count + " members" + ((dead > 0) ? (", " + dead + " dead") : "") + ((leader == null) ? ", on their way" : (", led by " + leader.getName())));
		}
		return lines;
	}

	/** @return the party whose heals, party buffs and resurrection this member serves: its allied party, else its owner's */
	static Party homeParty(Member state)
	{
		if (state.allied != null)
		{
			return state.npc.getParty();
		}
		return (state.owner == null) ? null : state.owner.getParty();
	}

	/** @return the player whose party this member's party-wide support covers: itself in an allied party, else its owner */
	static Player partyAnchor(Member state)
	{
		return (state.allied != null) ? state.npc : state.owner;
	}

	/** @return every player of the owner's command channel, else of its party, else the owner alone */
	static List<Player> channelPlayers(Player owner)
	{
		if ((owner == null) || !owner.isInParty())
		{
			return (owner == null) ? List.of() : List.of(owner);
		}
		final CommandChannel channel = owner.getParty().getCommandChannel();
		return (channel != null) ? channel.getMembers() : owner.getParty().getMembers();
	}

	/** @return {@code true} if the player is a recruited member waiting on / serving an invite from this manager. */
	public boolean isRecruit(Player player)
	{
		return (player != null) && _mgr._members.containsKey(player.getObjectId());
	}

	/**
	 * Called by RequestOustPartyMember just before a leader kicks someone from the party window. A recruit kicked this way is
	 * let go on its next tick instead of being put back into the party.
	 * @param leader the party leader who kicked (the recruit's owner, or the leader of the party it is in)
	 * @param name the name of the kicked member
	 */
	public void onExpelled(Player leader, String name)
	{
		if ((leader == null) || (name == null))
		{
			return;
		}
		for (Member m : _mgr._members.values())
		{
			if (name.equalsIgnoreCase(m.npc.getName()) && ((m.owner == leader) || (leader.isInParty() && (m.npc.getParty() == leader.getParty()))))
			{
				m.expelled = true;
				LOGGER.info("Recruit " + m.npc.getName() + " was kicked from " + leader.getName() + "'s party");
			}
		}
	}

	/**
	 * @param member a recruited phantom
	 * @return the human that recruited {@code member} and is currently partied with it, or {@code null} if the
	 *         phantom isn't a recruit or hasn't been bound into an owner's party yet. Used to re-attribute a
	 *         phantom's quest kill credit to its owner, so partied AI don't have to be denied the last hit.
	 */
	public Player getRecruitOwner(Player member)
	{
		final Member state = (member != null) ? _mgr._members.get(member.getObjectId()) : null;
		return ((state != null) && state.partied && !state.livingParty) ? state.owner : null; // a living leader is no player to credit
	}

	/**
	 * Binds a recruited member into the inviting player's party (a clientless phantom can't answer the invite
	 * dialog, so accept it server-side). Called by {@code RequestJoinParty}.
	 * @return {@code true} if the member joined
	 */
	public boolean onInvited(Player owner, Player member)
	{
		final Member state = _mgr._members.get(member.getObjectId());
		if ((state == null) || (owner == null) || member.isDead())
		{
			LOGGER.info("Recruit invite refused: " + (member == null ? "?" : member.getName()) + (state == null ? " is not a recruit any more" : (owner == null ? " has no inviter" : " is dead")));
			return false;
		}
		if (member.isInParty())
		{
			if (state.partied && isPartiedWith(state))
			{
				LOGGER.info("Recruit invite ignored: " + member.getName() + " is already in " + owner.getName() + "'s party");
				return false;
			}
			// A recruit that is still waiting for its invite is in no party. A party flag on it is left over from something else, so clear it.
			LOGGER.info("Recruit " + member.getName() + " had a stale party flag (not partied yet); clearing it before the invite from " + owner.getName());
			leaveParty(member);
		}
		try
		{
			// A party the inviter is in that has only the inviter left is a leftover (a party ends at one member): drop it and start fresh.
			if (owner.isInParty() && (owner.getParty().getMemberCount() <= 1))
			{
				LOGGER.info("Inviter " + owner.getName() + " had a stale one-member party; clearing it before the recruit joins");
				leaveParty(owner);
			}
			// Only a solo player or the party leader can add someone, never past the size cap (FPC-110). The invite
			// packet checks this for real players; a clientless member is joined here, so it is checked again.
			if (owner.isInParty() && !TownFakeInviteRules.mayAddMember(true, owner.getParty().isLeader(owner), owner.getParty().getMemberCount()))
			{
				LOGGER.info("Recruit invite refused: " + owner.getName() + " is in a party " + (owner.getParty().isLeader(owner) ? "that is full" : "he does not lead") + " (" + owner.getParty().getMemberCount() + " members)");
				return false;
			}
			if (!owner.isInParty())
			{
				final PartyDistributionType type = (owner.getPartyDistributionType() != null) ? owner.getPartyDistributionType() : PartyDistributionType.FINDERS_KEEPERS;
				owner.setParty(new Party(owner, type));
			}
			member.joinParty(owner.getParty());
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to party recruit " + member.getName() + ": " + e.getMessage());
			return false;
		}
		state.owner = owner;
		state.partied = true;
		state.following = true;
		state.assist = true;
		state.graceUntil = 0;
		_mgr.ensureFollow(state);
		_mgr.speakEvent(state, false, //
			owner.getName() + " just invited you and you're now in their party as the " + state.role.name().toLowerCase() //
				+ ". React in one line: you're ready to hunt" //
				+ (state.isSupport() ? ", you'll keep everyone healed and buffed." : "; mention they can tell you to 'attack freely' to let you hunt on your own."), //
			"in, " + (state.isSupport() ? "i'll keep us up" : "i'll assist you - say 'attack freely' to let me hunt"));
		_mgr.emote(state, SOCIAL_GREETING, 600 + Rnd.get(900)); // a little hello wave on joining
		_mgr.startTicking();
		return true;
	}

	/**
	 * Adopts a live befriended regular into the inviter's party with the full recruited-member AI (follow,
	 * assist, heals/buffs/res for supports, raid logic, chat commands). Called by {@code RequestJoinParty}
	 * when a player party-invites one of their phantom friends. When the party ends the normal release path
	 * stores the friend's row and PhantomManager's ensure pass respawns it idle next to its owner.
	 * @return {@code true} if the friend joined
	 */
	public boolean onInvitedFriend(Player owner, Player friend)
	{
		if ((owner == null) || (friend == null) || friend.isDead() || friend.isInParty())
		{
			return false;
		}
		if (!_mgr._members.containsKey(friend.getObjectId()))
		{
			final PartyRole role = PhantomManager.getInstance().adoptFriendForParty(friend);
			if (role == null)
			{
				return false;
			}
			final Member member = new Member(friend, role);
			member.owner = owner;
			member.pendingSince = System.currentTimeMillis();
			parkPanicButtons(member);
			PhantomPlaystyleEngine.parkAutoSkills(friend, member.play, role.name()); // restored by restoreAutoSkills when the friend is released
			_mgr._members.put(friend.getObjectId(), member);
		}
		return onInvited(owner, friend);
	}

	/**
	 * Binds a town fake that agreed to party (and was just spawned as a phantom with its identity) into the inviting
	 * player's party, with the full recruited-member AI. Called when the player's invite reaches a town fake. When the
	 * member is released for any reason, {@code afterRelease} runs with where it was last seen, so the town fake comes
	 * back; if joining fails it is released at once, which brings the fake back too.
	 * @return {@code true} if the member joined
	 */
	public boolean joinFromTownFake(Player owner, Player member, Consumer<Location> afterRelease)
	{
		return joinFromTownFake(owner, member, afterRelease, null);
	}

	/**
	 * Like {@link #joinFromTownFake(Player, Player, Consumer)}, for a member that travels to its owner its own way while
	 * far (see {@code Member.travel}): a Living Population bot that joined from across the map.
	 * @param travel true while the member is still on its way; the party behavior stands aside meanwhile
	 * @return {@code true} if the member joined
	 */
	public boolean joinFromTownFake(Player owner, Player member, Consumer<Location> afterRelease, BiPredicate<Player, Player> travel)
	{
		if ((owner == null) || (member == null))
		{
			return false;
		}
		final PartyRole role = PhantomManager.roleForClass(member.getPlayerClass());
		final Member state = new Member(member, role);
		state.owner = owner;
		state.pendingSince = System.currentTimeMillis();
		state.afterRelease = afterRelease;
		state.travel = travel;
		parkPanicButtons(state);
		PhantomPlaystyleEngine.parkAutoSkills(member, state.play, role.name()); // the playstyle engine owns offensive casting, like any recruit
		_mgr._members.put(member.getObjectId(), state);
		_mgr.startTicking();
		if (onInvited(owner, member))
		{
			return true;
		}
		release(state, false);
		return false;
	}

	/**
	 * Runs this party AI for a hot Living Population bot in a party of living bots, the living leader as its owner (it is
	 * already in the leader's game party; see {@link PhantomManager#livingPartyAi}). The leader keeps its own hunter logic
	 * and waits for its members like an autopilot leader. Nothing is said in chat (no player hears it). On release the bot
	 * goes back to its own life and {@code afterRelease} runs. Calling it again with a new leader moves the bot over.
	 * @return whether the party AI drives the bot now
	 */
	public boolean joinLivingBotParty(Player leader, Player member, Runnable afterRelease)
	{
		synchronized (member)
		{
			return joinLivingBotPartyLocked(leader, member, afterRelease);
		}
	}

	private boolean joinLivingBotPartyLocked(Player leader, Player member, Runnable afterRelease)
	{
		final Member existing = _mgr._members.get(member.getObjectId());
		if (existing != null)
		{
			if (existing.livingParty)
			{
				existing.owner = leader; // the party's leader changed
			}
			return existing.livingParty;
		}
		if (!member.isInParty() || (member.getParty() != leader.getParty()) || PhantomManager.getInstance().isRecruited(member))
		{
			return false; // a player's recruit (taken between the sync's look and now) stays the player's
		}
		if (member.calculateDistance2D(leader) > CATCHUP_TP_RANGE)
		{
			return false; // not on the leader yet: the follow would teleport it there for free; it walks in on its own first
		}
		Member state = null;
		try
		{
			final PartyRole role = PhantomManager.getInstance().adoptFriendForParty(member);
			if (role == null)
			{
				return false;
			}
			state = new Member(member, role);
			state.owner = leader;
			state.partied = true;
			state.livingParty = true;
			state.afterRelease = lastSeen -> afterRelease.run();
			parkPanicButtons(state);
			PhantomPlaystyleEngine.parkAutoSkills(member, state.play, role.name()); // the playstyle engine owns offensive casting, like any recruit
			_mgr._members.put(member.getObjectId(), state);
		}
		catch (Exception e)
		{
			// Half adopted: undo it the way a release does, so the bot goes back to its own hunt instead of standing idle.
			LOGGER.log(Level.WARNING, "PhantomPartyManager: could not hand " + member.getName() + " to its living party's AI", e);
			if (state != null)
			{
				restoreAutoSkills(state);
			}
			PhantomManager.getInstance().despawnRecruit(member);
			afterRelease.run();
			return false;
		}
		_mgr.ensureFollow(state);
		_mgr.startTicking();
		return true;
	}

	/** Lets a living bot out of its living party's AI at once (it is cooling, or a player's invite takes it). */
	public void leaveLivingBotParty(Player member)
	{
		final Member state = _mgr._members.get(member.getObjectId());
		if ((state != null) && state.livingParty)
		{
			release(state, false);
		}
	}

	/**
	 * Binds a party companion (a real player's own character that {@link PhantomManager#addCompanion} just brought into
	 * the world) into the owner's party with the full recruited-member AI. Same path as a town fake, with nothing to
	 * restore afterwards: the release despawns it, and PhantomManager saves it instead of deleting it.
	 * @return {@code true} if the companion joined; if not, it has already been released
	 */
	public boolean joinCompanion(Player owner, Player companion)
	{
		return joinFromTownFake(owner, companion, null);
	}

	boolean isPhantomMember(Player player)
	{
		return _mgr._members.containsKey(player.getObjectId()) || (PhantomManager.getInstance().isPhantom(player) && !PhantomManager.getInstance().isAutopilot(player));
	}

	/** {@code true} if {@code who} is a member of this tank's party (so a mob on it is a threat to protect against). */
	boolean isPartyMember(Member state, Creature who)
	{
		if (!who.isPlayer() || (state.owner == null) || !state.owner.isInParty())
		{
			return false;
		}
		for (Player member : channelPlayers(state.owner)) // the allied parties of its command channel too (FPC-475)
		{
			if (member == who)
			{
				return true;
			}
		}
		return false;
	}

	/** The players the support keeps buffed: the leader's party if grouped, otherwise just the leader (solo). */
	static List<Player> partyPlayers(Player owner)
	{
		return owner.isInParty() ? owner.getParty().getMembers() : List.of(owner);
	}

	/**
	 * The party member whose name appears in the order text ("buff Trevor"), or {@code null} if none is named. The
	 * acting member's OWN name is skipped, so "Ulondras buff Rhael" (which names both the healer being addressed and
	 * the target) resolves to the target Rhael, not the healer itself.
	 */
	static Player findPartyMemberByName(Member state, String text)
	{
		final Player owner = state.owner;
		if (!owner.isInParty())
		{
			return null;
		}
		for (Player member : channelPlayers(owner)) // a single target buff or recharge reaches the allied parties too (FPC-475)
		{
			if (member == state.npc)
			{
				continue; // don't match the addressed member's own name - we want the target it should buff
			}
			final String name = member.getName().toLowerCase();
			if (!name.isEmpty() && text.contains(name))
			{
				return member;
			}
		}
		return null;
	}

	/** {@code true} if {@code member} is still the leader themselves or in the leader's party (used to drop a recharge order once its target leaves). */
	static boolean inParty(Player owner, Player member)
	{
		if ((owner == null) || (member == null))
		{
			return false;
		}
		return (member == owner) || (owner.isInParty() && channelPlayers(owner).contains(member)); // allied parties too (FPC-475)
	}

	/**
	 * Stock Interlude removes a player from their party when an Olympiad match starts. While the owner is in the match
	 * (see {@link PhantomOlympiadManager#holdsPartyFor}) the member waits where it is instead of being released for
	 * losing the party; once the owner is back it rejoins the owner's party.
	 * @return {@code true} while the member is held (skip the rest of its tick)
	 */
	boolean holdForOwnerMatch(Member state)
	{
		final Player owner = state.owner;
		if (PhantomOlympiadManager.getInstance().holdsPartyFor(owner))
		{
			if (!state.olympiadHeld)
			{
				state.olympiadHeld = true;
				state.npc.setTarget(null);
				if (!state.npc.isDead())
				{
					state.npc.getAI().setIntention(Intention.IDLE);
				}
			}
			return true;
		}
		if (state.olympiadHeld)
		{
			state.olympiadHeld = false;
			if (!isPartiedWith(state) && PhantomOlympiadManager.rejoinParty(owner, state.npc))
			{
				_mgr.ensureFollow(state);
			}
		}
		return false;
	}

	/** Takes a player out of whatever party it is in (best effort). */
	private static void leaveParty(Player player)
	{
		try
		{
			if ((player != null) && player.isInParty())
			{
				player.getParty().removePartyMember(player, PartyMessageType.LEFT);
			}
		}
		catch (Exception e)
		{
			LOGGER.warning("PhantomPartyManager: could not clear a stale party on " + player.getName() + ": " + e.getMessage());
		}
	}

	/** @return "no party" or the party's size and leader, for the log */
	static String describeParty(Player player)
	{
		if ((player == null) || !player.isInParty())
		{
			return "no party";
		}
		final Party party = player.getParty();
		return party.getMemberCount() + " members, leader " + ((party.getLeader() == null) ? "?" : party.getLeader().getName());
	}

	/**
	 * Puts a member that fell out of its owner's party back into it, when the owner still has one with room.
	 * @return whether the member is in its owner's party now
	 */
	boolean repairParty(Member state)
	{
		final Player owner = state.owner;
		final Player npc = state.npc;
		if ((owner == null) || !owner.isOnline() || !owner.isInParty() || npc.isDead())
		{
			return false;
		}
		if (state.allied != null)
		{
			return joinAlliedParty(state);
		}
		try
		{
			if (npc.isInParty() && (npc.getParty() != owner.getParty()))
			{
				leaveParty(npc);
			}
			if (!npc.isInParty() && (owner.getParty().getMemberCount() < 9))
			{
				npc.joinParty(owner.getParty());
				LOGGER.info("Recruit " + npc.getName() + " put back into " + owner.getName() + "'s party");
			}
		}
		catch (Exception e)
		{
			LOGGER.warning("PhantomPartyManager: could not put " + npc.getName() + " back into the party: " + e.getMessage());
			return false;
		}
		return isPartiedWith(state);
	}

	boolean isPartiedWith(Member state)
	{
		final Player owner = state.owner;
		if (state.allied != null)
		{
			// An allied member: in its allied party, and that party in the owner's command channel.
			final Party party = state.npc.getParty();
			return (owner != null) && (party != null) && (party == state.allied.party) && owner.isInParty() && (party.getCommandChannel() != null) && (party.getCommandChannel() == owner.getParty().getCommandChannel());
		}
		return (owner != null) && state.npc.isInParty() && owner.isInParty() && (state.npc.getParty() == owner.getParty());
	}

	/** Releases a member from its party and despawns it. */
	void release(Member state, boolean graceful)
	{
		final Player npc = state.npc;
		restoreAutoSkills(state); // a released friend resumes ambient life with its full AutoUse kit back
		if (state.lowHpWait)
		{
			state.lowHpWait = false;
			npc.getAutoPlaySettings().setAutoPotionPercent(state.potionPercentBefore); // FPC-773: its potions back
		}
		// If this member was its camp's puller, clear the role so no one keeps a dangling pull run pointed at it.
		final Camp camp = (state.owner == null) ? null : _mgr._camps.get(state.owner.getObjectId());
		if ((camp != null) && (camp.pullerId == npc.getObjectId()))
		{
			camp.pullerId = 0;
			camp.pulling = null;
		}
		_mgr._members.remove(npc.getObjectId());
		if ((state.allied != null) && (state.owner != null) && _mgr._members.values().stream().noneMatch(m -> m.allied == state.allied))
		{
			closeAlliedGroup(state.owner, state.allied); // its last member is gone
		}
		if (state.owner != null)
		{
			// A released recruit leaves its owner's loot queue, and the next recruit in it takes its turn.
			final Member next = _mgr._lootQueues.remove(state.owner.getObjectId(), state);
			if ((next != null) && state.owner.isOnline())
			{
				_mgr.startNextTrade(state.owner);
			}
		}
		try
		{
			if (npc.isInParty() && !state.livingParty) // a living party's game party is the module's to change (HotColdHandoff)
			{
				npc.getParty().removePartyMember(npc, PartyMessageType.LEFT);
			}
		}
		catch (Exception e)
		{
			// best effort
		}
		final Location lastSeen = new Location(npc.getX(), npc.getY(), npc.getZ());
		PhantomManager.getInstance().despawnRecruit(npc);
		if (state.afterRelease != null)
		{
			try
			{
				state.afterRelease.accept(lastSeen); // a town fake goes back to being a town fake
			}
			catch (Exception e)
			{
				LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to return " + npc.getName() + " to town: " + e.getMessage());
			}
		}
	}
}
