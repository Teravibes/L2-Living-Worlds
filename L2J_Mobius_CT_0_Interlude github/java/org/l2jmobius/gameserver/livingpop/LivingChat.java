/*
 * Copyright (c) 2013 L2jMobius
 *
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

/**
 * Plain words for what a Living Population bot is doing, for the brain when a player whispers it, so it answers "where
 * are you?" and "what are you doing?" truthfully whether it is a live character or only a row. Pure, for tests.
 */
public final class LivingChat
{
	private LivingChat()
	{
	}

	/** A whisper that asks the bot's clan to take the player in: a join or invite word and the word clan (or guild, pledge), so party talk is left alone. */
	private static final java.util.regex.Pattern JOIN_WORD = java.util.regex.Pattern.compile("\\b(join|invite me|take me|accept me|recruit me|let me in)\\b", java.util.regex.Pattern.CASE_INSENSITIVE);
	private static final java.util.regex.Pattern CLAN_WORD = java.util.regex.Pattern.compile("\\b(clan|guild|pledge)\\b", java.util.regex.Pattern.CASE_INSENSITIVE);

	/**
	 * @param text a whisper to a bot
	 * @return whether it asks to join the bot's clan
	 */
	public static boolean asksToJoinClan(String text)
	{
		return (text != null) && JOIN_WORD.matcher(text).find() && CLAN_WORD.matcher(text).find();
	}

	private static final java.util.regex.Pattern PARTY_WORD = java.util.regex.Pattern.compile("\\b(party|pt|group|grp|xp|exp|farm|hunt|lfp|lfg)\\b", java.util.regex.Pattern.CASE_INSENSITIVE);

	/**
	 * A whisper to a clan leader or officer who just shouted that the clan recruits (FPC-412): "can I join" or "invite me"
	 * answers the shout, so a join or invite word is enough, as long as it does not talk about a party.
	 * @param text a whisper to a bot
	 * @return whether it asks to join, without party talk
	 */
	public static boolean asksToJoin(String text)
	{
		return (text != null) && JOIN_WORD.matcher(text).find() && !PARTY_WORD.matcher(text).find();
	}

	/**
	 * @param activity the row's activity ({@link ColdLife#HUNTING} and so on; null counts as hunting)
	 * @param zone the hunting zone it is in or heading to, or null
	 * @param town the town of its current errand, or null
	 * @return what it is doing, as the end of "you are ..." (for example "hunting in Ruins of Agony")
	 */
	public static String activity(String activity, String zone, String town)
	{
		final String inZone = blank(zone) ? "" : (" in " + zone);
		final String toTown = blank(town) ? " to town" : (" to " + town);
		final String inTown = blank(town) ? " in town" : (" in " + town);
		switch ((activity == null) ? ColdLife.HUNTING : activity)
		{
			case ColdLife.ESCAPING:
				return "reading a Scroll of Escape" + toTown + " to sell loot and restock";
			case ColdLife.WALKING_TO_TOWN:
			case ColdLife.TO_TOWN:
				return "on the way" + toTown + " to sell loot and restock";
			case ColdLife.IN_TOWN:
				return "shopping and restocking" + inTown;
			case ColdLife.AFK:
				return "afk" + inTown + " for a bit";
			case ColdLife.TO_ZONE:
				return blank(zone) ? "on the way to your next hunting spot" : ("on the way to " + zone + " to hunt");
			case ColdLife.TO_ENTRANCE:
				return blank(zone) ? "on the way to a dungeon gatekeeper" : ("walking to the gatekeeper of " + zone);
			case ColdLife.SIGNS_PRIEST:
				return "handing my seal stones in at the priest" + inTown;
			case ColdLife.MAMMON:
				return blank(zone) ? "walking to the Blacksmith of Mammon to unseal some gear" : ("walking to the Blacksmith of Mammon in " + zone + " to unseal some gear");
			case ColdLife.RESTING:
				return "sitting down to regen between pulls" + inZone;
			case ColdLife.DEAD:
				return "back" + inTown + " after dying, recovering before heading out again";
			case ColdLife.CLASS_MASTER:
				return "doing your class change" + inTown;
			case ColdLife.VILLAGE_MASTER:
				return "switching my class at the village master" + inTown;
			case ColdLife.TRAINER:
				return "learning new skills at the trainer" + inTown;
			case ColdLife.NEWBIE_GUIDE:
				return "getting the Newbie Helper's buffs" + inTown;
			case ColdLife.RACE_TRACK:
				return "at the Monster Race Track";
			case ColdLife.CRAFTING:
				return "sitting on Devil's Isle crafting shots";
			case ColdLife.CRAFT_RETURN:
			case ColdLife.DELIVERING:
				return "taking the shots I crafted to my shop";
			default:
				return "hunting" + inZone;
		}
	}

	private static boolean blank(String text)
	{
		return (text == null) || text.isBlank();
	}
}
