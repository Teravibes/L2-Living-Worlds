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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.managers.PhantomManager.PartyRole;
import org.l2jmobius.gameserver.managers.PhantomPartyManager.*;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.actor.instance.Cubic;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.network.serverpackets.SocialAction;

/** What party phantoms hear and say: whispers, party chat, command parsing, brain calls and their tags, barks and moods. Bodies moved unchanged from {@link PhantomPartyManager}; state stays in the manager. */
final class PhantomPartyCommands
{
	private final PhantomPartyManager _mgr;

	PhantomPartyCommands(PhantomPartyManager owner)
	{
		_mgr = owner;
	}

	/**
	 * The player's orders about allied parties, typed in party chat (or sent by a panel button): "raid party" brings
	 * phantoms, "raid party living" living bots, "raid parties" lists them, "dismiss party N" and "dismiss raid parties"
	 * send them home.
	 * @return whether the line was one of these orders
	 */
	private boolean tryAlliedCommand(Player owner, String text)
	{
		final PhantomAlliedRules.Order order = PhantomAlliedRules.parse(text);
		if (order == null)
		{
			return false;
		}
		String reply;
		switch (order.kind())
		{
			case FORM_PHANTOMS:
			{
				reply = _mgr.formAlliedPhantoms(owner);
				if (reply == null)
				{
					final List<AlliedGroup> groups = _mgr.alliedOf(owner);
					reply = "Allied party " + groups.get(groups.size() - 1).number + " (phantoms) joined your command channel.";
				}
				break;
			}
			case FORM_LIVING:
			{
				reply = LivingPopulationManager.getInstance().formAlliedParty(owner);
				break;
			}
			case LIST:
			{
				final List<String> lines = _mgr.alliedStatus(owner);
				reply = lines.isEmpty() ? "You have no allied parties. Say \"raid party\" for phantoms or \"raid party living\" for living bots." : String.join(" / ", lines);
				break;
			}
			case DISMISS_ONE:
			{
				reply = _mgr.dismissAllied(owner, order.number());
				if (reply == null)
				{
					reply = "Allied party " + order.number() + " dismissed.";
				}
				break;
			}
			default:
			{
				reply = _mgr.dismissAllied(owner, 0);
				if (reply == null)
				{
					reply = "Allied parties dismissed.";
				}
				break;
			}
		}
		if ((reply != null) && !reply.isEmpty())
		{
			owner.sendMessage("[Raid] " + reply);
		}
		return true;
	}

	/**
	 * See {@link PhantomPartyManager#orderGroup}: each member of the chosen party runs the order as if the player had named it in party
	 * chat, so it answers and acts exactly as there.
	 */
	int orderGroup(Player owner, int number, String phrase)
	{
		if ((owner == null) || (phrase == null))
		{
			return 0;
		}
		int taken = 0;
		for (Member state : _mgr._members.values())
		{
			if ((state.owner != owner) || !state.partied || !_mgr.isPartiedWith(state))
			{
				continue;
			}
			final int group = (state.allied == null) ? 0 : state.allied.number;
			if (((number < 0) || (group == number)) && tryCommand(state, owner, phrase, true))
			{
				taken++;
			}
		}
		return taken;
	}

	/** Handles a whisper to a recruited member; a deterministic command, else a natural brain reply. */
	public String handleWhisper(Player owner, Player member, String message)
	{
		final Member state = _mgr._members.get(member.getObjectId());
		if ((state == null) || (owner == null) || (message == null) || state.livingParty)
		{
			return null; // a living party's member takes no orders: it is no player's recruit
		}
		if (!tryCommand(state, owner, message, true)) // a whisper is always addressed to this one member
		{
			askBrainAsync(state, owner, message); // free-form -> natural reply (brain), canned nudge if offline
		}
		return null;
	}

	/**
	 * A party-chat line drives the whole party: deterministic commands ("assist", "follow", "go to X") apply to
	 * every recruited member at once. Free-form chatter gets a reply from just ONE member, so a full party doesn't
	 * all answer the same line at once.
	 */
	public void handlePartyChat(Player speaker, String message)
	{
		if ((speaker == null) || (message == null) || !speaker.isInParty())
		{
			return;
		}
		final String lower = message.toLowerCase();
		if (tryAlliedCommand(speaker, lower.trim()))
		{
			return; // an allied party order (FPC-475), answered by the server
		}
		if (WarBattles.getInstance().partyOrder(speaker, lower)) // "push", "hold" or "fall back" from the leader of a party in a war battle
		{
			return;
		}
		final List<Member> mine = new ArrayList<>();
		final List<Member> named = new ArrayList<>();
		for (Player member : speaker.getParty().getMembers())
		{
			final Member state = _mgr._members.get(member.getObjectId());
			if ((state == null) || (state.owner != speaker))
			{
				continue;
			}
			mine.add(state);
			if (lower.contains(state.npc.getName().toLowerCase()))
			{
				named.add(state);
			}
		}
		for (Member state : _mgr._members.values())
		{
			// The allied parties in the speaker's command channel take its orders too (FPC-475).
			if ((state.allied != null) && (state.owner == speaker) && state.partied && _mgr.isPartiedWith(state))
			{
				mine.add(state);
				if (lower.contains(state.npc.getName().toLowerCase()))
				{
					named.add(state);
				}
			}
		}
		if (mine.isEmpty())
		{
			return;
		}
		// Address one member by name and only that member reacts; otherwise the line drives the whole party.
		final boolean addressed = !named.isEmpty();
		final List<Member> targets = addressed ? named : mine;
		boolean matched = false;
		if (tryPartyCommand(speaker, message))
		{
			matched = true;
		}
		if (!matched)
		{
			for (Member state : targets)
			{
				if (tryCommand(state, speaker, message, addressed))
				{
					matched = true;
				}
			}
		}
		if (matched)
		{
			return;
		}
		// A request for a class-EXCLUSIVE ability (songs -> SINGER, dances -> DANCER) must only draw a reaction from
		// the class that can actually do it: a buffer should never pipe up "i don't sing". So restrict the free-form
		// reply pool to that class, and if the party has nobody of it, stay silent (nobody reacts) rather than have a
		// wrong-class member answer. (When a capable member is present the deterministic song/dance path above usually
		// handled it already; this catches phrasings that miss that trigger.)
		final PartyRole onlyRole = classExclusiveRequestRole(lower);
		if (onlyRole != null)
		{
			final List<Member> capable = new ArrayList<>();
			for (Member state : (named.isEmpty() ? mine : named))
			{
				if (state.role == onlyRole)
				{
					capable.add(state);
				}
			}
			if (capable.isEmpty())
			{
				return; // nobody in the party can do it - no wrong-class member reacts
			}
			if (named.isEmpty())
			{
				askBrainAsync(capable.get(Rnd.get(capable.size())), speaker, message);
			}
			else
			{
				for (Member state : capable)
				{
					askBrainAsync(state, speaker, message);
				}
			}
			return;
		}
		// Free-form chatter: named members each answer; if nobody was named, one member replies so a full party
		// doesn't all talk over each other.
		if (!named.isEmpty())
		{
			for (Member state : named)
			{
				askBrainAsync(state, speaker, message);
			}
		}
		else
		{
			askBrainAsync(mine.get(Rnd.get(mine.size())), speaker, message);
		}
	}

	/**
	 * @return the role that ALONE should react to a class-exclusive ability request in {@code lower} (SINGER for a
	 *         song request, DANCER for a dance request), or {@code null} if the line asks for nothing class-exclusive.
	 *         Uses the same conservative tokens as the deterministic song/dance triggers so ordinary chat ("using",
	 *         "losing") isn't mistaken for a request.
	 */
	private static PartyRole classExclusiveRequestRole(String lower)
	{
		if (containsAny(lower, "song", "sing pls", "sing please"))
		{
			return PartyRole.SINGER;
		}
		if (containsAny(lower, "dance"))
		{
			return PartyRole.DANCER;
		}
		return null;
	}

	/**
	 * Deterministic parser of commands to the entire party
	 *
	 * @return {@code true} if the line matched a known command (and was acted on); {@code false} for free-form
	 *         text the caller should route the call to each party member
	 */
	private boolean tryPartyCommand(Player owner, String message)
	{
		if (!owner.isInParty())
		{
			return false;
		}

		final String text = message.toLowerCase().trim();

		if (containsAny(text, "party return loot", "party hand over loot"))
		{
			final List<Member> withLoot = _mgr._members.values().stream()
					.filter(member -> member.owner == owner && member.lootingSessionItems != null && !member.lootingSessionItems.isEmpty())
					.collect(Collectors.toList());
			if (withLoot.isEmpty()) {
				return false;
			}
			// first trade can and should be started eagerly
			_mgr._lootQueues.start(owner.getObjectId(), withLoot);
			_mgr.startNextTrade(owner);
			return true;
		}

		return false;
	}

	/**
	 * Deterministic group-command parser shared by whisper and party chat (works with the brain offline).
	 * @param addressed {@code true} if this member was specifically addressed (whispered to, or named in the party
	 *            line) - required for the "make you the puller" order so a bare party-wide "pull" doesn't hit everyone
	 * @return {@code true} if the line matched a known command (and was acted on); {@code false} for free-form
	 *         text the caller should route to the brain
	 */
	private boolean tryCommand(Member state, Player owner, String message, boolean addressed)
	{
		final String text = message.toLowerCase().trim();
		final PhantomPartyCommandRules.Order combatOrder = PhantomPartyCommandRules.classify(text);
		// Negative combat instructions must win before follow, camp, weapon changes or another mode can resume assist.
		if (combatOrder == PhantomPartyCommandRules.Order.STOP)
		{
			_mgr.stopCombat(state, owner, containsAny(text, "stay", "wait here", "hold", "halt"));
			return true;
		}

		// "no songs" / "stop dancing" / "music off" and "songs on" / "resume dances" (FPC-615): the party's singers and dancers
		// stop or go back to singing and dancing on their own in fights. A "sing" or "dance" order still sings once.
		final PhantomPartyCommandRules.MusicSwitch musicSwitch = PhantomPartyCommandRules.musicSwitch(text);
		if (musicSwitch != null)
		{
			final int ownerId = owner.getObjectId();
			if (musicSwitch.songs())
			{
				if (musicSwitch.on())
				{
					_mgr._songsOff.remove(ownerId);
				}
				else
				{
					_mgr._songsOff.add(ownerId);
				}
			}
			if (musicSwitch.dances())
			{
				if (musicSwitch.on())
				{
					_mgr._dancesOff.remove(ownerId);
				}
				else
				{
					_mgr._dancesOff.add(ownerId);
				}
			}
			final boolean mine = ((state.role == PartyRole.SINGER) && musicSwitch.songs()) || ((state.role == PartyRole.DANCER) && musicSwitch.dances());
			if (mine)
			{
				state.songQueue = null;
				if (!musicSwitch.on())
				{
					state.songsRequested = false;
				}
				final String what = (state.role == PartyRole.SINGER) ? "songs" : "dances";
				deliver(state, musicSwitch.on() ? "k, " + what + " back on in fights" : "k, no " + what + " in fights unless you ask");
			}
			return true;
		}

		// "no sleep" / "stop rooting" / "cc off" and "sleep on" / "resume cc" (FPC-872): the party's casters stop or go back to
		// sleeping and rooting mobs on their own. Archer stuns and slows are not affected.
		final Boolean sleepSwitch = PhantomPartyCommandRules.sleepSwitch(text);
		if (sleepSwitch != null)
		{
			final int ownerId = owner.getObjectId();
			if (sleepSwitch.booleanValue())
			{
				_mgr._sleepOff.remove(ownerId);
			}
			else
			{
				_mgr._sleepOff.add(ownerId);
			}
			if (knowsSleepOrRoot(state.npc))
			{
				deliver(state, sleepSwitch.booleanValue() ? "k, I'll sleep and root adds again" : "k, no sleep or root, I'll just fight");
			}
			return true;
		}

		// "move" / "make way" / "let me pass": a member standing in the leader's way steps off the leader's walking line
		// so the leader can get past, then follows from that side. Members far away (travelling, pulling) stay put.
		if (PhantomMoveAside.isRequest(text))
		{
			if (state.npc.calculateDistance2D(owner) <= PhantomMoveAside.RANGE)
			{
				afterHumanDelay(state, () -> _mgr.stepAside(state, owner));
				deliver(state, MOVE_ASIDE_REPLIES[Rnd.get(MOVE_ASIDE_REPLIES.length)]);
			}
			return true;
		}

		// On-demand Recharge ("recharge" / "recharge <name>"): only a member that actually knows Recharge (an Elder /
		// Shillien Elder) answers. It then keeps refilling the target's MP every tick until the target is full or the
		// leader says stop - an explicit order, so it ignores the role/threshold filter the automatic battery uses and
		// will even top a class the auto-scan skips (a warsmith, a not-yet-drained mage). Handled before the buff-by-name
		// path so "recharge" is never mistaken for a buff request.
		if (state.npc.getKnownSkill(RECHARGE_ID) != null)
		{
			if (containsAny(text, "stop recharge", "stop charging", "stop the recharge", "enough recharge", "stop mp"))
			{
				if (state.rechargeTarget != null)
				{
					state.rechargeTarget = null;
					deliver(state, "ok, stopping");
				}
				return true;
			}
			if (containsWord(text, "recharge"))
			{
				final Player named = findPartyMemberByName(state, text);
				final Player target = (named != null) ? named : owner;
				if (target.getKnownSkill(RECHARGE_ID) != null)
				{
					deliver(state, (target == owner) ? "you already have recharge yourself" : target.getName() + " has recharge already");
				}
				else
				{
					state.rechargeTarget = target;
					deliver(state, "recharging " + ((target == owner) ? "you" : target.getName()) + " till full - say stop recharge to end");
				}
				return true;
			}
		}

		// Knight cubics ("viper cubic", "swap life for storm cubic", "drop the viper cubic", "cubics?"): only a member
		// that knows a cubic summon answers. Checked early so "stop"/"dismiss" in a cubic order is never read as the
		// hold or disband command.
		if (text.contains("cubic") && PhantomServitorRules.knowsAnyCubic(id -> state.npc.getKnownSkill(id) != null))
		{
			handleCubicOrder(state, text, addressed);
			return true;
		}

		// Summon Friend ("summon me", "summon <name>"): only a member that knows it (Elemental Summoner / Master) answers.
		if ((state.npc.getKnownSkill(PhantomServitorRules.SUMMON_FRIEND) != null) && PhantomServitorRules.isSummonCancellation(text))
		{
			state.summonFor = null;
			if (state.npc.isCastingNow() && (state.npc.getLastSkillCast() != null) && (state.npc.getLastSkillCast().getId() == PhantomServitorRules.SUMMON_FRIEND))
			{
				state.npc.abortCast();
			}
			deliver(state, "ok, cancelling the summon");
			return true;
		}
		if ((state.npc.getKnownSkill(PhantomServitorRules.SUMMON_FRIEND) != null) && PhantomServitorRules.isSummonRequest(text))
		{
			handleSummonRequest(state, owner, text);
			return true;
		}

		// Weapon switching ("switch to polearm", "use your blunt", "switch back", "weapons?"): a member of a
		// multi-weapon line carries a spare (PhantomWeaponSets), e.g. a dwarf takes out its polearm to hit several adds.
		// Members with one weapon stay quiet unless named, so a party-wide order draws no refusals.
		final String weaponReply = PhantomWeaponSets.order(state.npc, text, addressed);
		if (weaponReply != null)
		{
			deliver(state, weaponReply);
			return true;
		}

		// A specific buff by name ("give me might", "ww pls") - checked first so "give me"/"gimme" aren't eaten by
		// the grace ("brb") matcher. Grant it if the buffer knows it, else say it doesn't have it.
		if (state.isSupport())
		{
			final String requested = PhantomBuffs.requestedBuff(text);
			if (requested != null)
			{
				final Skill known = PhantomBuffs.findKnown(_mgr.knownBuffs(state), requested);
				if (known != null)
				{
					// Long-reuse buffs (e.g. Chant of Victory, 20 min) would otherwise be dropped silently by the
					// cast tick while on cooldown. Acknowledge the remaining time instead of accepting the order.
					if (state.npc.isSkillDisabled(known))
					{
						final long remainingMs = state.npc.getSkillRemainingReuseTime(known.getReuseHashCode());
						if (remainingMs > 0)
						{
							final long remainingMin = (remainingMs + 59999) / 60000; // round up to whole minutes
							deliver(state, known.getName().toLowerCase() + " is on cooldown, ~" + remainingMin + " min left");
						}
						else
						{
							deliver(state, known.getName().toLowerCase() + " is on cooldown");
						}
						return true;
					}
					// Some chants (Chant of Victory eats 40 Spirit Ore) need a reagent; say so rather than failing silently.
					if (!PhantomBuffs.canAffordReagent(state.npc, known))
					{
						deliver(state, "i'm out of reagents for " + known.getName().toLowerCase());
						return true;
					}
					// "<buff> on me" / "<buff> on <member>": a named party member is the target, else the leader.
					final Player named = findPartyMemberByName(state, text);
					final Player target = (named != null) ? named : state.owner;
					state.pendingBuff = known;
					state.pendingBuffTarget = target;
					deliver(state, "sure, " + known.getName().toLowerCase() + ((target == state.owner) ? "" : " on " + target.getName()));
				}
				else
				{
					deliver(state, "i don't have " + requested);
				}
				return true;
			}
		}

		// "mage dance" / "fighter songs" / "normal dances" (FPC-609): the party's singers and dancers switch to that set and run
		// it now. Checked before the by-name request so "mage dance" is not read as one dance's name.
		final PhantomPartyCommandRules.MusicSet musicSet = PhantomPartyCommandRules.musicSet(text);
		if (musicSet != null)
		{
			if (musicSet == PhantomPartyCommandRules.MusicSet.AUTO)
			{
				_mgr._musicSets.remove(owner.getObjectId());
			}
			else
			{
				_mgr._musicSets.put(owner.getObjectId(), musicSet);
			}
			if ((state.role == PartyRole.SINGER) || (state.role == PartyRole.DANCER))
			{
				state.songsLookedUp = false; // rebuilt from the new set on the next tick
				state.songs = null;
				state.songQueue = null;
				state.songsRequested = true;
				final String kind = (musicSet == PhantomPartyCommandRules.MusicSet.MAGE) ? "mage" : (musicSet == PhantomPartyCommandRules.MusicSet.FIGHTER) ? "fighter" : "usual";
				deliver(state, "k, " + kind + ((state.role == PartyRole.SINGER) ? " songs" : " dances"));
			}
			return true;
		}

		// On-demand SPECIFIC song/dance by name ("sing song of wind", "dance of fire pls", "give me fury"): cast that
		// exact one next tick, even if it's outside the auto rotation (e.g. Dance of Medusa). Checked BEFORE the
		// generic "sing"/"dance" trigger below so a named request casts that one song, not the whole rotation. It
		// resolves against the member's own learned skills, so a singer only answers song names and a dancer dances.
		if ((state.role == PartyRole.SINGER) || (state.role == PartyRole.DANCER))
		{
			final Skill namedSong = requestedSong(state.npc, text);
			if (namedSong != null)
			{
				state.pendingSong = namedSong;
				if (PhantomOrderTrace.on())
				{
					PhantomOrderTrace.log(state.npc, "ORDER named song received: " + namedSong.getName() + ", " + PhantomOrderTrace.doing(state.npc));
				}
				deliver(state, ((state.role == PartyRole.SINGER) ? "singing " : "dancing ") + namedSong.getName().toLowerCase());
				return true;
			}
		}

		// On-demand songs/dances: out of combat a SINGER/DANCER only performs when asked (in a fight it runs the
		// rotation on its own). "songs pls" reaches the singer, "dance" the dancer, "songs and dances" both.
		// ("song" not "sing" for the singer - a bare "sing" substring also matches "using"/"losing" in casual chat.)
		if (((state.role == PartyRole.SINGER) && containsAny(text, "song", "sing pls", "sing please", "resing", "re-sing", "sing again")) //
			|| ((state.role == PartyRole.DANCER) && containsAny(text, "dance")))
		{
			// Sing the whole rotation again now, even mid-fight (FPC-614). A repeat while an ordered round is still being sung
			// finishes that round instead of starting it over from the first song again (FPC-626).
			final boolean roundOpen = state.songsRequested && (state.songQueue != null) && !state.songQueue.isEmpty();
			if (!roundOpen)
			{
				state.songQueue = null;
			}
			state.songsRequested = true;
			deliver(state, roundOpen ? "on it, " + state.songQueue.size() + " more to go" : (state.role == PartyRole.SINGER) ? "singing" : "dancing");
			if (PhantomOrderTrace.on())
			{
				PhantomOrderTrace.log(state.npc, "ORDER " + ((state.role == PartyRole.SINGER) ? "sing" : "dance") + " received: songs known=" + ((state.songs == null) ? "not looked up" : state.songs.size()) + ", " + PhantomOrderTrace.doing(state.npc));
			}
			return true;
		}

		if (((state.role == PartyRole.BOUNTY_HUNTER) && containsAny(text, "spoil on assist")))
        {
			_mgr.stopCamp(owner);
			setFree(state, false);
			state.following = true;
			deliver(state, "got you boss, spoiling your targets!");
			return true;
		}

		// Raid pull control. Against a raid the party HOLDS until the tank initiates (see combatTick); these orders
		// drive that. Only the tank acknowledges out loud so a full party doesn't chatter over each other.
		// "tank attack" - order the tank to pull the boss; the rest follow once it has aggro.
		if (combatOrder == PhantomPartyCommandRules.Order.TANK_ATTACK)
		{
			if (_mgr.actsAsTank(state))
			{
				state.pullOrdered = true;
				state.pullSince = System.currentTimeMillis();
				deliver(state, "pulling - hold dps till i have aggro");
				_mgr.dbg("ORDER 'tank attack' -> TANK '" + state.npc.getName() + "' pullOrdered (party of '" + owner.getName() + "')");
			}
			_mgr.resumeAttackOrder(state);
			return true;
		}
		// "all attack" - everyone engages the current raid right now (skip the tank-initiate).
		if (combatOrder == PhantomPartyCommandRules.Order.ALL_ATTACK)
		{
			_mgr._released.add(owner.getObjectId());
			_mgr._releasedRaidTargets.removeIf(key -> raidOwnerId(key) == owner.getObjectId());
			_mgr.dbg("ORDER 'all attack' -> party of '" + owner.getName() + "' released (all members may engage the raid)");
			_mgr.resumeAttackOrder(state);
			if (_mgr.actsAsTank(state))
			{
				state.pullOrdered = true;
				state.pullSince = System.currentTimeMillis();
				deliver(state, "all in!");
			}
			return true;
		}
		// "hold fire" - re-engage the hold (stop feeding the raid, wait for the tank).
		if (combatOrder == PhantomPartyCommandRules.Order.HOLD_FIRE)
		{
			_mgr.clearRaidRelease(owner);
			_mgr._focusBoss.remove(owner.getObjectId());
			_mgr._spreadAdds.remove(owner.getObjectId());
			state.pullOrdered = false;
			state.rescueHold.block(_mgr.engagedRaids(state).stream().map(Monster::getObjectId).toList());
			if (_mgr.actsAsTank(state))
			{
				deliver(state, "holding");
			}
			return true;
		}

		// "engage" - one order for "go on my target". On a raid boss or minion it is "tank attack": the tank pulls and
		// the rest join once it holds the target (the existing per-target release). With no tank the party is told so
		// instead of walking in; "all attack" stays the deliberate way to go in without one. On a normal mob it is assist.
		if (combatOrder == PhantomPartyCommandRules.Order.ENGAGE)
		{
			final boolean voice = addressed || (state == partyVoice(owner)); // one answer per order, not one per member
			final WorldObject t = owner.getTarget();
			if (!(t instanceof Monster mob) || mob.isDead() || PhantomManager.isPhantomForbiddenTarget(mob))
			{
				if (voice)
				{
					deliver(state, "engage what? target it first"); // nothing changes: stop, hold and camp stay as they were
				}
				return true;
			}
			_mgr.stopCamp(owner);
			state.following = true;
			setFree(state, false);
			if (!mob.isRaid() && !mob.isRaidMinion())
			{
				if (voice)
				{
					deliver(state, "on it");
				}
				return true;
			}
			// Tank-first again even after an earlier "all attack", and an earlier "hold fire" no longer blocks the tank.
			_mgr.clearRaidRelease(owner);
			state.rescueHold.clear();
			if (_mgr.actsAsTank(state))
			{
				state.pullOrdered = true;
				state.pullSince = System.currentTimeMillis();
				deliver(state, "pulling - dps once i have aggro");
				_mgr.dbg("ORDER 'engage' -> TANK '" + state.npc.getName() + "' pullOrdered (party of '" + owner.getName() + "')");
			}
			else if (voice)
			{
				deliver(state, (_mgr.humanRaidTank(state) != null) ? "your pull, we go in once you have it" : "no tank with us. say all attack to go in, or we go in on our own if it is already fighting");
			}
			return true;
		}

		// ===== Camp-and-pull =====
		// Break camp / stop pulling first - these phrases contain "camp"/"pull", so they must match before the
		// generic "camp"/"pull" starters below.
		if (containsAny(text, "break camp", "leave camp", "stop camp", "decamp", "no more camp", "stop camping", "move out"))
		{
			if (_mgr.stopCamp(owner))
			{
				deliver(state, "breaking camp");
			}
			return true;
		}
		if (containsAny(text, "stop pull", "stop pulling", "no more pull", "hold pull", "quit pull", "stop fetching"))
		{
			final Camp camp = _mgr._camps.get(owner.getObjectId());
			if (camp != null)
			{
				camp.pullerId = 0; // stay camped, just stop fetching (fight only what wanders in)
			}
			deliver(state, "ok, no more pulls");
			return true;
		}
		// "<name> pull [N]" - make this member the puller. Only when this member was specifically addressed (whisper or
		// named in the party line), so a bare party-wide "pull" doesn't turn all eight into pullers at once.
		if (addressed && containsWord(text, "pull") && !containsAny(text, "dont pull", "don't pull", "pull it", "pull the boss", "pull boss"))
		{
			_mgr.startCampPuller(state, parsePullSize(text));
			return true;
		}
		// "camp here" / "make camp" - plant a fixed camp at the leader's spot; the party holds and fights only what's
		// brought in. Matched on explicit phrases (not the bare word "camp"), so "go to abandoned camp" still travels.
		if (text.equals("camp") || containsAny(text, "camp here", "camp up", "set up camp", "make camp", "lets camp", "let's camp", "set up here", "hold this spot", "set camp"))
		{
			if (_mgr.startCamp(owner))
			{
				deliver(state, "camping here");
			}
			return true;
		}

		// Free-hunt vs assist toggle.
		if (combatOrder == PhantomPartyCommandRules.Order.FOCUS_BOSS)
		{
			// "focus boss" (FPC-608): the DPS stay on the raid boss and leave the adds until the fight ends or another
			// order. It does not release the pull: before the tank has the boss it waits for that as always.
			_mgr._focusBoss.add(owner.getObjectId());
			_mgr._spreadAdds.remove(owner.getObjectId());
			_mgr.stopCamp(owner);
			setFree(state, false);
			state.following = true;
			if (addressed || (state == partyVoice(owner)))
			{
				deliver(state, _mgr.raidEngaged(state) ? "k, all on the boss" : "k, boss first when we pull");
			}
			return true;
		}
		if ((combatOrder == PhantomPartyCommandRules.Order.FREE_HUNT) && _mgr.raidEngaged(state))
		{
			// "attack freely" in a raid fight (FPC-682): the party keeps its raid rules (tank, pull gate, AoE step-out) but each DPS
			// takes the nearest add nobody else is on, rather than all on the boss's healers first. Ends with the fight or another order.
			_mgr._spreadAdds.add(owner.getObjectId());
			_mgr._focusBoss.remove(owner.getObjectId());
			_mgr.stopCamp(owner);
			setFree(state, false);
			state.following = true;
			if (addressed || (state == partyVoice(owner)))
			{
				deliver(state, "k, spreading out on the adds");
			}
			return true;
		}
		if (combatOrder == PhantomPartyCommandRules.Order.FREE_HUNT)
		{
			_mgr._focusBoss.remove(owner.getObjectId());
			_mgr._spreadAdds.remove(owner.getObjectId());
			_mgr.stopCamp(owner); // a movement/targeting order breaks camp
			setFree(state, true);
			deliver(state, "k, hunting on my own");
			return true;
		}
		if (combatOrder == PhantomPartyCommandRules.Order.ASSIST)
		{
			_mgr._spreadAdds.remove(owner.getObjectId());
			_mgr.stopCamp(owner);
			setFree(state, false);
			state.following = true;
			deliver(state, "k, assisting you");
			return true;
		}

		// Sit on demand: "sit", "sit down", "take a seat". The member sits now and stays down (even at full HP/MP)
		// until "up"/"stand", "follow" or an attack order, or until something attacks it or the leader walks off.
		if ((SIT_ORDER.matcher(text).find() || containsAny(text, "take a seat", "rest up")) && !containsAny(text, "don't sit", "dont sit", "do not sit", "no sit", "stop sit"))
		{
			state.sitOrdered = true;
			state.restToFull = true;
			state.noSitUntil = 0;
			afterHumanDelay(state, () ->
			{
				final Player npc = state.npc;
				if (!npc.isSitting() && !underAttack(npc) && !_mgr.raidEngaged(state) && !npc.isCastingNow())
				{
					npc.abortAttack();
					npc.getAI().clientStopMoving(null);
					npc.getAI().setIntention(Intention.IDLE);
					npc.sitDown(false);
				}
			});
			deliver(state, "sitting");
			return true;
		}

		// Stand up on demand (interrupts an MP rest): "stand", "stand up", "get up", "up", "on your feet".
		if (containsAny(text, "stand up", "stand", "get up", "on your feet", "feet") || text.equals("up") || text.equals("up!"))
		{
			state.sitOrdered = false;
			state.restToFull = false;
			state.noSitUntil = System.currentTimeMillis() + STAND_SUPPRESS; // don't pop straight back down
			afterHumanDelay(state, () ->
			{
				if (state.npc.isSitting())
				{
					state.npc.standUp();
				}
			});
			deliver(state, "up");
			return true;
		}

		// Follow / hold.
		if (containsAny(text, "follow", "come with", "on me", "regroup", "gather", "stack", "stick with"))
		{
			_mgr.stopCamp(owner); // "follow" breaks camp - the party moves with the leader again
			state.following = true;
			setFree(state, false); // "follow" also leaves free-hunt - without this the member said "coming" but kept attacking
			// "follow" gets a resting member up at once, even if it is not full yet or the leader is still sitting.
			state.noSitUntil = System.currentTimeMillis() + STAND_SUPPRESS;
			afterHumanDelay(state, () ->
			{
				final Player npc = state.npc;
				standIfSitting(npc);
				if (npc.isAttackingNow() || npc.isInCombat())
				{
					npc.abortAttack();
					npc.setTarget(null); // drop the mob too, or AutoUse keeps casting at it mid-follow
				}
				_mgr.ensureFollow(state);
			});
			deliver(state, "coming");
			return true;
		}
		// "stop" - drop the fight and any raid go-in order but keep following the leader. A line that also says
		// hold/stay/wait here/halt goes to the hold below instead, so "stop and hold" still stands still. A stopped
		// member does not assist the leader's target again until a new order (assist, follow, engage, attack freely, camp).
		if (containsAny(text, "stop") && !containsAny(text, "stay", "wait here", "hold", "halt"))
		{
			_mgr.stopCombat(state, owner, false);
			return true;
		}
		if (containsAny(text, "stay", "wait here", "hold", "halt"))
		{
			_mgr.stopCombat(state, owner, true);
			return true;
		}

		// Grace.
		if (containsAny(text, "brb", "be right back", "give me", "gimme", "afk", "one sec", "1 sec", "moment"))
		{
			state.graceUntil = System.currentTimeMillis() + BRB_GRACE;
			deliver(state, "np");
			return true;
		}

		// Disband / dismiss.
		if (containsAny(text, "disband", "leave party", "leave the party", "dismiss", "you can go", "thanks bye", "thx bye", "bye", "gl hf"))
		{
			deliver(state, "gl hf o/");
			emote(state, SOCIAL_BOW, 400); // a parting bow before leaving
			ThreadPool.schedule(() -> _mgr.release(state, true), 1800);
			return true;
		}

		// Status.
		if (containsAny(text, "status", "hp?", "mp?", "you ok", "u ok"))
		{
			deliver(state, "hp " + state.npc.getCurrentHpPercent() + "% / mp " + state.npc.getCurrentMpPercent() + "%");
			return true;
		}

		if (containsAny(text, "return loot", "hand over loot", "hand over loot"))
		{
			Map<Integer, Integer> spoils = state.lootingSessionItems;
			if (spoils == null || spoils.isEmpty()) {
				deliver(state, "nothing to hand over yet, how about a few more mobs then?");
				return true;
			}
			if (addressed && state.tradingState == LootHandoverRules.State.NOT_TRADING)
			{
				_mgr._lootQueues.start(owner.getObjectId(), List.of(state));
				deliver(state, "here's your loot mate, have fun with it!");
				_mgr.startNextTrade(owner);
			}
			return true;
		}

		// Support on-demand orders actually do the thing now (not just acknowledge).
		if (state.isSupport())
		{
			// "buff all / everyone / the party": fully (re)buff every living party member, one buff per tick.
			if (containsAny(text, "buff all", "buff everyone", "buff every", "buff the party", "buff party", "buff us all", "buff whole party", "full buff all", "fully buff"))
			{
				_mgr.startRebuff(state, _mgr.partyTargets(state));
				deliver(state, "buffing everyone");
				return true;
			}
			// "buff <name>": fully buff one named party member (e.g. the tank by name).
			final Player named = findPartyMemberByName(state, text);
			if ((named != null) && text.contains("buff"))
			{
				_mgr.startRebuff(state, new ArrayList<>(List.of(named)));
				deliver(state, "buffing " + named.getName());
				return true;
			}
			// Group phrasings ("rebuff", "buff us") recast the WHOLE party's kits, not just the leader's - a real
			// buffer asked to "rebuff" tops up everyone. "buff me" stays leader-only (see below).
			if (!text.contains("buff me") && containsAny(text, "rebuff", "buff us", "rebuf"))
			{
				_mgr.startRebuff(state, _mgr.partyTargets(state));
				deliver(state, "rebuffing everyone");
				return true;
			}
			if (containsAny(text, "buff me", "buff", "rebuf"))
			{
				_mgr.startRebuff(state, new ArrayList<>(List.of(state.owner))); // recast the leader's whole kit over the next ticks
				deliver(state, "rebuffing");
				return true;
			}
			if (containsAny(text, "heal me", "heal us", "heal", "hp"))
			{
				state.healNow = true; // heal the leader once even if not hurt
				deliver(state, "healing you");
				return true;
			}
			if (containsAny(text, "res", "resurrect", "ress", "revive", "rez"))
			{
				// The res loop raises a fallen member automatically - but only a member that actually knows
				// Resurrection can, so don't promise a rez a pure buffer/DPS can't deliver.
				deliver(state, (_mgr.res(state) != null) ? "rezzing" : "i can't res, sorry");
				return true;
			}
		}

		// "go to / tp <place>": teleport this member to a named gatekeeper spot (reuses the buddy destination data,
		// so the whole party can regroup at the same place the leader's gatekeeper drops them).
		final Map.Entry<String, Location> dest = PhantomBuddyManager.getInstance().findDestination(text);
		if ((dest != null) && isTravelOrder(text))
		{
			_mgr.stopCamp(owner); // travelling somewhere ends the camp
			afterHumanDelay(state, () -> _mgr.teleportMember(state, dest.getValue()));
			deliver(state, "omw to " + dest.getKey());
			return true;
		}

		return false; // not a known command -> caller routes free-form text to the brain
	}

	/** {@code true} when the line is an explicit order to travel now, not just mentioning a place. */
	private static boolean isTravelOrder(String text)
	{
		return containsAny(text, "tp", "teleport", "port to", "port us", "go to", "lets go", "let's go", "take us", "head to", "lets head", "move to", "warp", "lets tp", "go there");
	}

	void setFree(Member state, boolean free)
	{
		if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER || (state.role != PartyRole.BOUNTY_HUNTER))
		{
			state.npc.getAutoUseSettings().getAutoSkills().removeIf(id -> (id == SPOIL_SKILL_ID) || (id == SWEEPER_SKILL_ID) || (id == 302));
		}
		state.downtime.resume();
		state.regrouping = false;
		state.lootClaimOid = 0;
		state.holding = false; // any assist/free-hunt order (assist, follow, attack freely, camp) ends a hold
		state.sitOrdered = false; // ...and a "sit" order (the member gets up when it is topped up or the fight needs it)
		state.assist = !free;
		final List<Skill> autoUseSkills = provideAutoUsedSkills(state);
		PhantomManager.getInstance().setRecruitHunting(state.npc, free, autoUseSkills);
		if (!free)
		{
			_mgr.ensureFollow(state);
		}
	}

	/**
	 * Skills a role should have seeded into its AutoUse list when it enters free-hunt. A BOUNTY_HUNTER hunts with
	 * Spoil then Sweeper so autoplay actually spoils and sweeps its own kills. Either skill may still be unknown
	 * (not yet looked up, or the member never learned it), so nulls are dropped - {@code List.of} would throw on a
	 * null element and crash the order that triggered the toggle.
	 */
	private List<Skill> provideAutoUsedSkills(Member state)
	{
		final List<Skill> skills = new ArrayList<>();
		if (FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER)
		{
			return skills; // authored Spoil and the corpse manager own the economic loop
		}
		if (state.role == PartyRole.BOUNTY_HUNTER)
		{
			if (state.spoil != null)
			{
				skills.add(state.spoil);
			}
			if (state.sweeper != null)
			{
				skills.add(state.sweeper);
			}
		}
		return skills;
	}

	/**
	 * Sends a free-form order to the LLM brain (PARTY mode) off the network thread for a natural reply that may
	 * carry an action tag (assist / free / follow / stay / tp / disband / grace), executed then stripped. Falls
	 * back to a canned nudge if the brain is offline, so the member always answers.
	 */
	private void askBrainAsync(Member state, Player owner, String message)
	{
		final int memberId = state.npc.getObjectId();
		final int ownerId = owner.getObjectId();
		// FPC-064: serialize this member's PARTY conversation turns per (owner, member) through the shared executor, so
		// two quick orders are not reordered against the shared conversation history. FPC-020: the brain call still
		// blocks (HttpClient.send, up to ~45s), so it runs on the shared bounded brain executor, never on the game
		// ThreadPool where it would starve combat AI, buff ticks and respawns. FPC-073: key by the member's NAME (the
		// X-FPC the brain keys its per-(player, bot) lock/history on), not its object id, so PARTY shares one lane with
		// any WHISPER/OFFER to the same bot from the same owner and cannot interleave against the shared Python history.
		final String key = BrainConversationExecutor.key(owner.getName(), state.npc.getName());
		BrainConversationExecutor.submit(key, onComplete -> BrainExecutor.runBrainWork(() ->
		{
			final Member s = _mgr._members.get(memberId);
			final Player o = (Player) World.getInstance().findObject(ownerId);
			if ((s == null) || (o == null) || s.npc.isDead())
			{
				return;
			}
			String reply = callBrain(s.npc, o.getName(), s.role, _mgr.isPartiedWith(s), "PARTY", message, partyLocationNote(s.npc, o));
			if ((reply == null) || reply.isEmpty())
			{
				// no brain answer: a custom reply (data/FakePlayerChatData.xml) when one matches, else the orders it knows
				reply = FakePlayerChatManager.customOr(s.npc.getName(), message, "say: assist, attack freely, follow, hold, a place to tp, brb or bye");
			}
			else
			{
				reply = applyTags(reply, s, o, message);
			}
			if (reply.isEmpty())
			{
				return;
			}
			final Player npc = s.npc;
			if (npc.isInParty())
			{
				npc.getParty().broadcastCreatureSay(new CreatureSay(npc, ChatType.PARTY, npc.getName(), reply), npc);
			}
			else if (o.isOnline())
			{
				o.sendPacket(new CreatureSay(npc, ChatType.WHISPER, npc.getName(), reply));
			}
		}, onComplete));
	}

	/**
	 * A short, natural current-location note for a recruited member, sent to the brain as {@code X-Location}
	 * (FPC-038). It always names the nearest town via the shared resolver in {@link FakePlayerChatManager}; when the
	 * owner is online and standing with the member it prefers a player-relative phrasing, so "where are you?" gets
	 * "right next to you" rather than a bare town label.
	 * @param member the recruited member
	 * @param owner the recruiting player, or {@code null}
	 * @return a location note suitable for the brain, or {@code ""} when nothing is known
	 */
	private static String partyLocationNote(Player member, Player owner)
	{
		final String town = FakePlayerChatManager.nearestLocation(member);
		if ((owner != null) && owner.isOnline() && (member.calculateDistance2D(owner) <= 350))
		{
			return "right next to " + owner.getName() + (town.isEmpty() ? "" : " (" + town + ")");
		}
		return town;
	}

	/**
	 * Calls the brain bridge in {@code mode} (PARTY orders, or PARTYEVENT lifecycle chatter); null if offline. The
	 * member's live current location travels along as {@code X-Location} so it answers "where are you?" truthfully
	 * (FPC-038) instead of inventing a spot or leaning on a level-derived farm location (FPC-039).
	 */
	private String callBrain(Player npc, String ownerName, PartyRole role, boolean partied, String mode, String message, String location)
	{
		try
		{
			// Send the member's real level/class so it answers "what lvl are you?" truthfully (an Interlude
			// character caps at 80) and stays consistent with the party it was recruited into, instead of guessing.
			final var playerClass = npc.getPlayerClass();
			final String botClass = playerClass == null ? "" : titleCaseEnum(playerClass.name());
			final HttpRequest request = HttpRequest.newBuilder() //
				.uri(URI.create(BRAIN_URL)) //
				.timeout(Duration.ofSeconds(BRAIN_TIMEOUT_SECONDS)) //
				.header("X-FPC", npc.getName()) //
				.header("X-Mode", mode) //
				.header("X-Player", ownerName) //
				.header("X-Role", role.name().toLowerCase()) //
				.header("X-Partied", Boolean.toString(partied)) //
				.header("X-Bot-Level", Integer.toString(npc.getLevel())) //
				.header("X-Bot-Class", botClass) //
				.header("X-Location", location == null ? "" : location) //
				.header("Content-Type", "text/plain; charset=utf-8") //
				.POST(HttpRequest.BodyPublishers.ofString(message)) //
				.build();
			final HttpResponse<String> response = BRAIN_HTTP.send(request, HttpResponse.BodyHandlers.ofString());
			if (response.statusCode() == 200)
			{
				final String reply = response.body().trim();
				if (!reply.isEmpty())
				{
					return reply;
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.fine(_mgr.getClass().getSimpleName() + ": Brain bridge unreachable: " + e.getMessage());
		}
		return null;
	}

	/** "ELVEN_KNIGHT" -&gt; "Elven Knight"; blank stays blank. */
	private static String titleCaseEnum(String enumName)
	{
		if ((enumName == null) || enumName.isEmpty())
		{
			return "";
		}
		final StringBuilder sb = new StringBuilder();
		for (String word : enumName.toLowerCase().split("_"))
		{
			if (word.isEmpty())
			{
				continue;
			}
			if (sb.length() > 0)
			{
				sb.append(' ');
			}
			sb.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
		}
		return sb.toString();
	}

	/** Executes any action tag in the brain's reply and returns the cleaned, speakable text. */
	private String applyTags(String reply, Member state, Player owner, String playerMessage)
	{
		final boolean partied = _mgr.isPartiedWith(state);
		if (partied && TAG_ASSIST.matcher(reply).find())
		{
			setFree(state, false);
			state.following = true;
		}
		if (partied && TAG_FREE.matcher(reply).find())
		{
			setFree(state, true);
		}
		// Reversible movement tags are allowed by default, but a model tag emitted against an explicit prohibition
		// ("don't follow me", "wait here" -> [[FOLLOW]]) is vetoed so a hallucination cannot flip movement state (FPC-046).
		if (partied && TAG_FOLLOW.matcher(reply).find() && !FakePlayerChatParsing.negatesFollow(playerMessage))
		{
			state.following = true;
			state.holding = false;
			_mgr.ensureFollow(state);
		}
		if (partied && TAG_STAY.matcher(reply).find() && !FakePlayerChatParsing.negatesStay(playerMessage))
		{
			state.following = false;
			setFree(state, false);
			state.holding = true;
			state.npc.getAI().setIntention(Intention.IDLE);
		}
		final Matcher grace = TAG_GRACE.matcher(reply);
		if (grace.find())
		{
			state.graceUntil = System.currentTimeMillis() + (Math.min(30, Integer.parseInt(grace.group(1))) * 60000L);
		}
		// A model tag proposes an action; Java authorizes it against the player's actual message before executing
		// (FPC-044). A hallucinated or negated tag ("don't teleport to cruma" -> [[TP:Cruma Tower]]) must not move or
		// release the member, so teleport needs a real travel order and disband needs a real dismiss order.
		final String order = (playerMessage == null) ? "" : playerMessage.toLowerCase();
		final Matcher tp = TAG_TP.matcher(reply);
		if (partied && tp.find() && isTravelOrder(order))
		{
			final Map.Entry<String, Location> dest = PhantomBuddyManager.getInstance().findDestination(tp.group(1));
			if (dest != null)
			{
				_mgr.teleportMember(state, dest.getValue());
			}
		}
		if (partied && TAG_DISBAND.matcher(reply).find() && FakePlayerChatParsing.isDismissOrder(playerMessage))
		{
			ThreadPool.schedule(() -> _mgr.release(state, true), 1000);
		}
		return ANY_TAG.matcher(reply).replaceAll("").trim();
	}

	/** Speaks a member reply after a short human-like pause, on party chat if partied else a whisper. */
	void deliver(Member state, String text)
	{
		if ((text == null) || text.isEmpty() || state.livingParty)
		{
			return;
		}
		final long delay = 800 + Rnd.get(1200);
		ThreadPool.schedule(() ->
		{
			final Player npc = state.npc;
			if (npc.isDead())
			{
				return;
			}
			if (npc.isInParty())
			{
				npc.getParty().broadcastCreatureSay(new CreatureSay(npc, ChatType.PARTY, npc.getName(), text), npc);
			}
			else if ((state.owner != null) && state.owner.isOnline())
			{
				state.owner.sendPacket(new CreatureSay(npc, ChatType.WHISPER, npc.getName(), text));
			}
		}, delay);
	}

	void shout(Player npc, String text)
	{
		final CreatureSay cs = new CreatureSay(npc, ChatType.SHOUT, npc.getName(), text);
		for (Player player : World.getInstance().getPlayers())
		{
			player.sendPacket(cs);
		}
	}

	/**
	 * Speaks a recruit lifecycle line (answering the LFM, arriving, joining) in the member's own voice: asks the
	 * brain (PARTYEVENT mode) for a natural line off the game thread, and falls back to the canned {@code fallback}
	 * when the brain is offline - so the recruit sounds like a person when the brain is up but never goes silent
	 * when it isn't. Delivered on global shout when {@code asShout}, otherwise via {@link #deliver} (party chat if
	 * partied, else a whisper to the owner).
	 * @param state the recruited member
	 * @param asShout {@code true} to answer on the global shout channel; {@code false} to whisper/party-chat
	 * @param situation a short description of what just happened, for the brain to react to
	 * @param fallback the canned line to use when the brain is offline
	 */
	void speakEvent(Member state, boolean asShout, String situation, String fallback)
	{
		if (state.livingParty)
		{
			return; // a party of living bots has no player to talk to: no brain call, no chat
		}
		final int memberId = state.npc.getObjectId();
		final String ownerName = (state.owner != null) ? state.owner.getName() : "";
		final PartyRole role = state.role;
		final boolean partied = _mgr.isPartiedWith(state);
		// FPC-020: the PARTYEVENT brain call below blocks (HttpClient.send); run it on the shared bounded brain
		// executor, never on the game ThreadPool.
		BrainExecutor.runBrainWork(() ->
		{
			// Re-resolve under the manager's view so we never speak for a member that despawned/released mid-call.
			final Member current = _mgr._members.get(memberId);
			if ((current == null) || current.npc.isDead())
			{
				return;
			}
			String line = callBrain(current.npc, ownerName, role, partied, "PARTYEVENT", situation, FakePlayerChatManager.nearestLocation(current.npc));
			if (line != null)
			{
				line = ANY_TAG.matcher(line).replaceAll("").trim(); // lifecycle chatter is speech only - drop any stray tag
			}
			if ((line == null) || line.isEmpty())
			{
				line = fallback;
			}
			if (asShout)
			{
				shout(current.npc, line);
			}
			else
			{
				deliver(current, line);
			}
		});
	}

	/** "summon me": remember who to bring; {@link #serveSummonFriend} carries it out when the cast can land. */
	private void handleSummonRequest(Member state, Player owner, String text)
	{
		state.summonFor = null;
		final Skill skill = state.npc.getKnownSkill(PhantomServitorRules.SUMMON_FRIEND);
		final String requested = PhantomServitorRules.summonTarget(text);
		Player target = requested.equalsIgnoreCase("me") ? owner : null;
		if ((target == null) && (state.npc.getParty() != null))
		{
			for (Player member : state.npc.getParty().getMembers())
			{
				if (member.getName().equalsIgnoreCase(requested))
				{
					target = member;
					break;
				}
			}
		}
		if ((target == null) || (target == state.npc) || (target.getParty() == null) || (target.getParty() != state.npc.getParty()) || _mgr.isPhantomMember(target))
		{
			deliver(state, "i can only summon a real player in my party");
			return;
		}
		if (state.npc.isSkillDisabled(skill))
		{
			deliver(state, "summon is on cooldown, " + PhantomServitorRules.secondsLeft(state.npc.getSkillRemainingReuseTime(skill.getReuseHashCode())) + "s left");
			return;
		}
		state.summonFor = target;
		state.summonAskedAt = System.currentTimeMillis();
		state.summonWaitSaid = false;
		deliver(state, (target == owner) ? "ok, summoning you" : "ok, summoning " + target.getName());
	}

	/**
	 * Carries out a Summon Friend order. The target (not the caster) must hold a Summoning Crystal and be out of
	 * combat; either problem is said once. The order is dropped after a minute.
	 * @return {@code true} while the member is busy with it this tick
	 */
	boolean serveSummonFriend(Member state)
	{
		final Player target = state.summonFor;
		if (target == null)
		{
			return false;
		}
		final Player npc = state.npc;
		final Skill skill = npc.getKnownSkill(PhantomServitorRules.SUMMON_FRIEND);
		if ((skill == null) || !target.isOnline() || target.isDead() || (target.getParty() == null) || (target.getParty() != npc.getParty()))
		{
			state.summonFor = null;
			return false;
		}
		if ((System.currentTimeMillis() - state.summonAskedAt) > SUMMON_ORDER_MS)
		{
			state.summonFor = null;
			deliver(state, "couldn't summon you, ask me again");
			return false;
		}
		if (npc.isSkillDisabled(skill))
		{
			state.summonFor = null;
			deliver(state, "summon is on cooldown, " + PhantomServitorRules.secondsLeft(npc.getSkillRemainingReuseTime(skill.getReuseHashCode())) + "s left");
			return false;
		}
		if (target.getInventory().getInventoryItemCount(PhantomServitorRules.SUMMONING_CRYSTAL, 0) < 1)
		{
			state.summonFor = null;
			deliver(state, "you need a summoning crystal for me to summon you");
			return false;
		}
		if (target.isInCombat() || target.isRooted())
		{
			if (!state.summonWaitSaid)
			{
				state.summonWaitSaid = true;
				deliver(state, "can't summon you mid-fight, tell me when you're clear");
			}
			return false;
		}
		if (!canSummonFriendTarget(npc, target))
		{
			if (!state.summonWaitSaid)
			{
				state.summonWaitSaid = true;
				deliver(state, "can't summon you in your current state or from here, ask when you're clear");
			}
			return false; // retain the order until its normal expiry without spending native reuse
		}
		if (npc.isCastingNow())
		{
			return true;
		}
		if (!canCastSupportSkill(npc, skill, target))
		{
			return false; // short of MP: it rests as usual and the order waits
		}
		if (!readyToCast(npc))
		{
			return true;
		}
		npc.setTarget(target);
		if (castManaged(state, skill))
		{
			state.summonFor = null;
			deliver(state, "summoning, hit accept");
			return true;
		}
		return false;
	}

	/** Extracts a requested pull size ("pull 3") from an order, clamped to [1, {@value #MAX_PULL_SIZE}]; default 1. */
	private static int parsePullSize(String text)
	{
		for (int n = MAX_PULL_SIZE; n >= 2; n--)
		{
			if (text.contains(Integer.toString(n)))
			{
				return n;
			}
		}
		return 1;
	}

	/** {@code true} if {@code word} appears in {@code text} as a whole word or word-prefix ("pull" matches "pulling"). */
	private static boolean containsWord(String text, String word)
	{
		return Pattern.compile("\\b" + Pattern.quote(word)).matcher(text).find();
	}

	/**
	 * Handles a cubic order from the leader. One cubic named: summon it (or, with a drop word, remove it). Two named
	 * ("swap life for storm"): the first goes, the second comes in. When the wanted list is full, a new cubic replaces
	 * the oldest non-core one, or the core itself when that is the only one out. No cubic named: report status.
	 */
	private void handleCubicOrder(Member state, String text, boolean addressed)
	{
		final Player npc = state.npc;
		final List<Integer> wanted = _mgr.wantedCubics(state);
		final List<Integer> named = namedCubics(npc, text);
		if (named.isEmpty())
		{
			deliver(state, cubicStatus(state));
			return;
		}
		for (int skillId : named)
		{
			if (npc.getKnownSkill(skillId) == null)
			{
				// A party-wide ask for a cubic another knight here has: let that knight answer instead of this one saying no.
				if (addressed || !_mgr.partyKnightKnows(state, skillId))
				{
					deliver(state, "i don't have " + cubicName(skillId) + " cubic");
				}
				return;
			}
		}
		final int incoming = named.get(named.size() - 1);
		if ((named.size() == 1) && DROP_CUBIC.matcher(text).find())
		{
			// "drop the storm cubic" while it has the mass one out (or the reverse): the same cubic, from the other summon.
			final int twin = (PhantomServitorRules.singleOfMass(incoming) != 0) ? PhantomServitorRules.singleOfMass(incoming) : PhantomServitorRules.massOfSingle(incoming);
			if (wanted.remove(Integer.valueOf(incoming)) || ((twin != 0) && wanted.remove(Integer.valueOf(twin))))
			{
				dismissCubic(npc, CUBIC_BY_SKILL.get(incoming));
				if (state.urgentCubic == incoming)
				{
					state.urgentCubic = 0;
				}
				deliver(state, "ok, " + cubicName(incoming) + " cubic is gone");
			}
			else
			{
				deliver(state, "i don't have " + cubicName(incoming) + " cubic out");
			}
			return;
		}
		String swapped = null;
		if (named.size() > 1)
		{
			final int outgoing = named.get(0);
			if (wanted.remove(Integer.valueOf(outgoing)))
			{
				dismissCubic(npc, CUBIC_BY_SKILL.get(outgoing));
				swapped = cubicName(outgoing);
			}
		}
		// "mass phantom" after "phantom" (or the reverse) is the same cubic from the other summon: drop the old entry so the asked one is cast.
		final int sibling = (PhantomServitorRules.singleOfMass(incoming) != 0) ? PhantomServitorRules.singleOfMass(incoming) : PhantomServitorRules.massOfSingle(incoming);
		if ((sibling != 0) && wanted.remove(Integer.valueOf(sibling)))
		{
			dismissCubic(npc, CUBIC_BY_SKILL.get(sibling));
		}
		if (wanted.contains(incoming))
		{
			if (npc.getCubicById(CUBIC_BY_SKILL.get(incoming)) == null)
			{
				state.urgentCubic = incoming; // wanted but expired or lost: summon it now rather than at the next lull
				deliver(state, "summoning " + cubicName(incoming) + " cubic");
			}
			else
			{
				deliver(state, ((swapped != null) ? "ok, " + swapped + " cubic is gone - " : "") + cubicName(incoming) + " cubic is already on");
			}
			return;
		}
		final int limit = cubicLimit(npc);
		final int core = coreOrFirstCubic(npc);
		while (!wanted.isEmpty() && (wanted.size() >= limit))
		{
			int outgoing = wanted.get(0);
			for (int id : wanted)
			{
				if (id != core)
				{
					outgoing = id; // the oldest non-core cubic goes first
					break;
				}
			}
			wanted.remove(Integer.valueOf(outgoing));
			dismissCubic(npc, CUBIC_BY_SKILL.get(outgoing));
			swapped = cubicName(outgoing);
		}
		wanted.add(incoming);
		state.urgentCubic = incoming;
		deliver(state, (swapped != null) ? "swapping " + swapped + " for " + cubicName(incoming) + " cubic" : "summoning " + cubicName(incoming) + " cubic");
	}

	/** "cubics up: life. can also do storm, attractive" - what is kept up and what else the knight could summon. */
	private String cubicStatus(Member state)
	{
		final List<Integer> wanted = _mgr.wantedCubics(state);
		final List<String> up = new ArrayList<>();
		final List<String> spare = new ArrayList<>();
		for (int skillId : CUBIC_BY_SKILL.keySet())
		{
			if (wanted.contains(skillId))
			{
				up.add(cubicName(skillId));
			}
			else if (state.npc.getKnownSkill(skillId) != null)
			{
				spare.add(cubicName(skillId));
			}
		}
		final String kept = up.isEmpty() ? "no cubics up" : "cubics up: " + String.join(", ", up);
		return spare.isEmpty() ? kept : kept + ". can also do " + String.join(", ", spare) + " - just ask";
	}

	/** Cubic summon skill ids named in {@code text}, in the order they appear ("swap life for storm" -> life, storm). */
	private static List<Integer> namedCubics(Player npc, String text)
	{
		final Map<Integer, Integer> at = new HashMap<>();
		for (int skillId : CUBIC_BY_SKILL.keySet())
		{
			if (PhantomServitorRules.singleOfMass(skillId) != 0)
			{
				continue; // a mass summon is found through its single's name below
			}
			int index = -1;
			for (String token : cubicTokens(skillId))
			{
				final int found = text.indexOf(token);
				if ((found >= 0) && ((index < 0) || (found < index)))
				{
					index = found;
				}
			}
			if (index >= 0)
			{
				// "mass phantom", "mass cubic storm": the mass summon; plain "phantom" from a member that only has the mass one means it too.
				final int mass = PhantomServitorRules.massOfSingle(skillId);
				final boolean massAsked = (mass != 0) && text.substring(0, index).matches("(?s).*\\bmass\\s+(cubic\\s+)?"); // "mass" right before the name, not one in an earlier phrase
				final boolean onlyMass = (mass != 0) && (npc.getKnownSkill(skillId) == null) && (npc.getKnownSkill(mass) != null);
				at.put((massAsked || onlyMass) ? mass : skillId, index);
			}
		}
		final List<Integer> named = new ArrayList<>(at.keySet());
		named.sort((a, b) -> Integer.compare(at.get(a), at.get(b)));
		return named;
	}

	private static String[] cubicTokens(int skillId)
	{
		switch (skillId)
		{
			case SUMMON_STORM_CUBIC:
			{
				return new String[]
				{
					"storm"
				};
			}
			case SUMMON_VAMPIRIC_CUBIC:
			{
				return new String[]
				{
					"vampiric",
					"vamp"
				};
			}
			case SUMMON_PHANTOM_CUBIC:
			{
				return new String[]
				{
					"phantom"
				};
			}
			case SUMMON_LIFE_CUBIC:
			{
				return new String[]
				{
					"life"
				};
			}
			case SUMMON_VIPER_CUBIC:
			{
				return new String[]
				{
					"viper"
				};
			}
			case SUMMON_BINDING_CUBIC:
			{
				return new String[]
				{
					"binding"
				};
			}
			case SUMMON_AQUA_CUBIC:
			{
				return new String[]
				{
					"aqua"
				};
			}
			case SUMMON_SPARK_CUBIC:
			{
				return new String[]
				{
					"spark"
				};
			}
			case SUMMON_MASS_STORM_CUBIC:
			{
				return new String[]
				{
					"mass storm"
				};
			}
			case SUMMON_MASS_AQUA_CUBIC:
			{
				return new String[]
				{
					"mass aqua"
				};
			}
			case SUMMON_MASS_PHANTOM_CUBIC:
			{
				return new String[]
				{
					"mass phantom"
				};
			}
			default:
			{
				return new String[]
				{
					"attractive",
					"attract"
				};
			}
		}
	}

	private static String cubicName(int skillId)
	{
		return cubicTokens(skillId)[0];
	}

	/**
	 * A specific song/dance the message asks for by name, resolved against what this member actually knows (so a
	 * singer only matches songs and a dancer only dances). Matches the full skill name ("dance of fire") or its
	 * distinctive word ("fire", "fury", "vampire", "hunter"), so "sing song of wind", "dance of the vampire" and
	 * "give me fury" all resolve. Longest match wins. Returns {@code null} if the line names no song/dance it knows.
	 */
	static Skill requestedSong(Player npc, String text)
	{
		final String message = normalizeWords(text);
		Skill best = null;
		int bestLength = 0;
		for (Skill skill : npc.getAllSkills())
		{
			if ((skill == null) || !skill.isDance()) // songs and dances both report isDance() == true
			{
				continue;
			}
			final String name = normalizeWords(skill.getName()); // e.g. " dance of fire "
			if (message.contains(name) && (name.length() > bestLength))
			{
				best = skill;
				bestLength = name.length();
				continue;
			}
			// Distinctive tail: drop a leading "song of (the) " / "dance of (the) " so "fire"/"vampire"/"hunter" match.
			final String tail = normalizeWords(skill.getName().toLowerCase().replaceFirst("^(song|dance) of (the )?", ""));
			if ((tail.trim().length() >= 4) && message.contains(tail) && (tail.length() > bestLength))
			{
				best = skill;
				bestLength = tail.length();
			}
		}
		return best;
	}

	/** Lowercases, strips punctuation and collapses whitespace, wrapped in single spaces for whole-word contains-checks. */
	private static String normalizeWords(String text)
	{
		return " " + text.toLowerCase().replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim() + " ";
	}

	/** The one member that answers a party-wide order: the living tank if there is one, else the first member. */
	private Member partyVoice(Player owner)
	{
		Member first = null;
		for (Member m : _mgr._members.values())
		{
			if ((m.owner != owner) || m.npc.isDead())
			{
				continue;
			}
			if (m.role == PartyRole.TANK)
			{
				return m;
			}
			if ((first == null) || (m.npc.getObjectId() < first.npc.getObjectId()))
			{
				first = m;
			}
		}
		return first;
	}

	/**
	 * Runs a visible order (follow / stay / stand / tp) after a short human-ish beat, so members don't all snap into
	 * motion the same instant a line is typed. Skipped if the member despawned or died while the beat elapsed.
	 */
	void afterHumanDelay(Member state, Runnable action)
	{
		ThreadPool.schedule(() ->
		{
			if (_mgr._members.containsKey(state.npc.getObjectId()) && !state.npc.isDead())
			{
				action.run();
			}
		}, ORDER_DELAY_MIN + Rnd.get((int) (ORDER_DELAY_MAX - ORDER_DELAY_MIN)));
	}

	/**
	 * A member speaks up on its own (state call, reaction, small talk) - throttled per member AND per party so
	 * eight bots can never turn party chat into a firehose. Phrased by the brain when it is up (PARTYEVENT mode),
	 * the canned {@code fallback} otherwise.
	 * @return {@code true} if the line was actually spoken (not eaten by a throttle)
	 */
	boolean bark(Member state, String situation, String fallback)
	{
		final long now = System.currentTimeMillis();
		final PartyMood mood = mood(state.owner);
		if (((now - state.lastBarkAt) < BARK_MEMBER_COOLDOWN) || ((mood != null) && ((now - mood.lastBarkAt) < BARK_PARTY_COOLDOWN)))
		{
			return false;
		}
		state.lastBarkAt = now;
		if (mood != null)
		{
			mood.lastBarkAt = now;
		}
		speakEvent(state, false, situation, fallback);
		return true;
	}

	/**
	 * An unthrottled bark for the rare celebration moments (leader level-up, raid kill) where two or three members
	 * reacting in quick succession is exactly the point. Still records the throttle stamps so ordinary barks back off.
	 */
	private void cheer(Member state, String situation, String fallback)
	{
		final long now = System.currentTimeMillis();
		state.lastBarkAt = now;
		final PartyMood mood = mood(state.owner);
		if (mood != null)
		{
			mood.lastBarkAt = now;
		}
		speakEvent(state, false, situation, fallback);
	}

	/** Broadcasts a social action (wave / victory / bow / applaud / dance) from a member after {@code delay} ms. */
	void emote(Member state, int actionId, long delay)
	{
		final int memberId = state.npc.getObjectId();
		ThreadPool.schedule(() ->
		{
			final Member current = _mgr._members.get(memberId);
			if ((current == null) || current.npc.isDead() || current.npc.isSitting())
			{
				return;
			}
			current.npc.broadcastPacket(new SocialAction(current.npc.getObjectId(), actionId));
		}, delay);
	}

	/** This owner's party mood, or {@code null} if the mood tick hasn't seen the party yet. */
	PartyMood mood(Player owner)
	{
		return (owner == null) ? null : _mgr._moods.get(owner.getObjectId());
	}

	/** A random living partied member of {@code owner}'s party matching {@code filter}, or {@code null}. */
	Member pickPartiedMember(Player owner, Predicate<Member> filter)
	{
		final List<Member> matches = new ArrayList<>();
		for (Member m : _mgr._members.values())
		{
			if (m.partied && (m.owner == owner) && filter.test(m))
			{
				matches.add(m);
			}
		}
		return matches.isEmpty() ? null : matches.get(Rnd.get(matches.size()));
	}

	/**
	 * Per-party social pass, run once per tick: congratulate a leader level-up, react to the leader going down,
	 * celebrate a raid kill (barks + victory emotes), and drop a line of downtime small talk on a slow cadence.
	 * All event detection is by state transition (level/death/raid-liveness deltas), so nothing here needs hooks
	 * in stock core code.
	 */
	void partyMoodTick(long now)
	{
		// Gather each owner's partied members once.
		final Map<Integer, List<Member>> parties = new HashMap<>();
		final Map<Integer, Player> owners = new HashMap<>();
		for (Member m : _mgr._members.values())
		{
			if (m.partied && (m.owner != null) && m.owner.isOnline() && _mgr.isPartiedWith(m))
			{
				parties.computeIfAbsent(m.owner.getObjectId(), k -> new ArrayList<>()).add(m);
				owners.putIfAbsent(m.owner.getObjectId(), m.owner);
			}
		}
		_mgr._moods.keySet().retainAll(parties.keySet()); // forget parties that no longer exist
		_mgr._camps.keySet().retainAll(parties.keySet()); // ...and their camps
		for (Map.Entry<Integer, List<Member>> entry : parties.entrySet())
		{
			final Player owner = owners.get(entry.getKey());
			final List<Member> members = entry.getValue();
			final PartyMood mood = _mgr._moods.computeIfAbsent(entry.getKey(), k ->
			{
				final PartyMood created = new PartyMood();
				created.leaderLevel = owner.getLevel();
				created.leaderDead = owner.isDead();
				created.nextSmallTalkAt = now + SMALLTALK_MIN_MS + Rnd.get((int) (SMALLTALK_MAX_MS - SMALLTALK_MIN_MS));
				return created;
			});

			// Leader levelled up: one or two members say gz, one applauds.
			final int level = owner.getLevel();
			if (level > mood.leaderLevel)
			{
				mood.leaderLevel = level;
				congratulate(owner, members, level);
			}
			else if (level < mood.leaderLevel)
			{
				mood.leaderLevel = level; // deleveled (death) - update silently, nobody congratulates that
			}

			// Leader went down: one member reacts once - a res-capable member if there is one ("rezzing you").
			if (owner.isDead() && !mood.leaderDead)
			{
				mood.leaderDead = true;
				final Member rezzer = pickFrom(members, m -> !m.npc.isDead() && (_mgr.res(m) != null));
				final Member reactor = (rezzer != null) ? rezzer : pickFrom(members, m -> !m.npc.isDead());
				if (reactor != null)
				{
					if (reactor == rezzer)
					{
						cheer(reactor, "The party leader " + owner.getName() + " just died in combat. You can resurrect - tell them in one very short line you'll res them.", "omg - got you, rezzing");
					}
					else
					{
						cheer(reactor, "The party leader " + owner.getName() + " just died in combat. React in one very short line.", "omg");
					}
				}
			}
			else if (!owner.isDead())
			{
				mood.leaderDead = false;
			}

			// Raid watch: remember the raid the party is fighting; when it dies, celebrate. If the fight just ends
			// (reset / party fled / boss despawned), forget it quietly.
			if (mood.engagedRaid == null)
			{
				mood.engagedRaid = _mgr.engagedRaid(members.get(0));
			}
			else if (mood.engagedRaid.isDead())
			{
				final Monster fallen = mood.engagedRaid;
				mood.engagedRaid = null;
				celebrate(members, fallen);
			}
			else if (!mood.engagedRaid.isInCombat() || (World.getInstance().findObject(mood.engagedRaid.getObjectId()) == null))
			{
				mood.engagedRaid = null;
			}

			// Wipe call: raid still up, tank down, bodies piling - a real party calls the wipe instead of feeding
			// corpses in silence. One call per fight; the actual retreat stays the player's decision (a "tp <town>"
			// order pulls the bots out). Auto-retreat is Bucket 4 material.
			if (mood.engagedRaid == null)
			{
				mood.wipeCalled = false;
			}
			else if (!mood.wipeCalled)
			{
				int down = owner.isDead() ? 1 : 0;
				for (Member m : members)
				{
					if (m.npc.isDead())
					{
						down++;
					}
				}
				final boolean tankDown = pickFrom(members, m -> (m.role == PartyRole.TANK) && !m.npc.isDead()) == null;
				if (tankDown && (down >= 3))
				{
					mood.wipeCalled = true;
					final Member caller = pickFrom(members, m -> !m.npc.isDead());
					if (caller != null)
					{
						cheer(caller, "Your raid attempt is collapsing - the tank is dead and " + down + " of the party are down. Call the wipe in one very short line: tell everyone to pull out.", "this is lost, pull out!");
					}
				}
			}

			// Downtime small talk: one random member, slow cadence, only when nothing is happening. The timer
			// always re-arms, so a busy party just skips the beat rather than queueing chatter for later.
			if (now >= mood.nextSmallTalkAt)
			{
				mood.nextSmallTalkAt = now + SMALLTALK_MIN_MS + Rnd.get((int) (SMALLTALK_MAX_MS - SMALLTALK_MIN_MS));
				if ((mood.engagedRaid == null) && !owner.isInCombat() && !owner.isDead())
				{
					final Member talker = pickFrom(members, m -> !m.npc.isDead() && !m.npc.isInCombat());
					if (talker != null)
					{
						bark(talker, "You're hunting with " + owner.getName() + "'s party and there's a quiet moment between pulls. Say one short casual line of party small talk (the spot, the xp, your class, nothing much). Don't ask a question, don't say goodbye.", //
							SMALL_TALK[Rnd.get(SMALL_TALK.length)]);
					}
				}
			}
		}
	}

	/** One or two members congratulate the leader's level-up; the first also applauds. */
	private void congratulate(Player owner, List<Member> members, int level)
	{
		final List<Member> pool = new ArrayList<>(members);
		final int want = 1 + Rnd.get(2);
		int said = 0;
		while (!pool.isEmpty() && (said < want))
		{
			final Member m = pool.remove(Rnd.get(pool.size()));
			if (m.npc.isDead())
			{
				continue;
			}
			cheer(m, "The party leader " + owner.getName() + " just hit level " + level + ". Congratulate them in one very short line.", Rnd.nextBoolean() ? "gz!" : "grats");
			if (said == 0)
			{
				emote(m, SOCIAL_APPLAUD, 600 + Rnd.get(900));
			}
			said++;
		}
	}

	/** The whole party celebrates a raid kill: everyone emotes (staggered), one or two members say gg. */
	private void celebrate(List<Member> members, Monster boss)
	{
		_mgr.dbg("VICTORY raid '" + boss.getName() + "' is dead - party celebrates");
		final int[] socials =
		{
			SOCIAL_VICTORY,
			SOCIAL_APPLAUD,
			SOCIAL_DANCE
		};
		int talkers = 0;
		for (Member m : members)
		{
			if (m.npc.isDead())
			{
				continue;
			}
			emote(m, socials[Rnd.get(socials.length)], 800 + Rnd.get(3000));
			if ((talkers < 2) && (Rnd.get(100) < 60))
			{
				talkers++;
				cheer(m, "Your party just killed the raid boss " + boss.getName() + ". Celebrate in one very short line.", Rnd.nextBoolean() ? "gg!" : "nice, gj all");
			}
		}
	}

	/** A random member of {@code members} matching {@code filter}, or {@code null}. */
	private static Member pickFrom(List<Member> members, Predicate<Member> filter)
	{
		final List<Member> matches = new ArrayList<>();
		for (Member m : members)
		{
			if (filter.test(m))
			{
				matches.add(m);
			}
		}
		return matches.isEmpty() ? null : matches.get(Rnd.get(matches.size()));
	}

	private static boolean containsAny(String text, String... needles)
	{
		for (String needle : needles)
		{
			if (text.contains(needle))
			{
				return true;
			}
		}
		return false;
	}

	/** {@code true} if this member knows a sleep or root skill the "no sleep" switch covers (FPC-872), so only those answer it. */
	private static boolean knowsSleepOrRoot(Player npc)
	{
		for (int id : PhantomPartyManager.SUPPORT_CONTROL_PRIORITY)
		{
			if (npc.getKnownSkill(id) != null)
			{
				return true;
			}
		}
		return false;
	}
}
