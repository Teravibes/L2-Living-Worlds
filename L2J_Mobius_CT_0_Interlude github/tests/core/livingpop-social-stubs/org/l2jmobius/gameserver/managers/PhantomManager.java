package org.l2jmobius.gameserver.managers;

import java.util.HashMap;
import java.util.Map;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;

/** Controlled actor lookup for this fixture; no phantom singleton startup or player database. */
public class PhantomManager
{
	private static final PhantomManager INSTANCE = new PhantomManager();
	public static final Map<Long, Player> actors = new HashMap<>();
	public static PhantomManager getInstance() { return INSTANCE; }
	public Map<Long, Player> livingPopulationPhantoms() { return new HashMap<>(actors); }
	public long livingBotIdOf(Player player) { return actors.entrySet().stream().filter(e -> e.getValue() == player).mapToLong(Map.Entry::getKey).findFirst().orElse(0L); }
	public boolean isPhantom(Player player) { return actors.containsValue(player); }

	public enum PartyRole { TANK, WARRIOR, ARCHER, DAGGER, MONK, SINGER, DANCER, NUKER, HEALER, BUFFER, BOUNTY_HUNTER; public boolean isSupport() { return this == HEALER || this == BUFFER; } }
	public PartyRole adoptLivingForParty(Player player) { return roleForClass(player.getPlayerClass()); }
	public static PartyRole roleForClass(PlayerClass playerClass)
	{
		final String name = playerClass.name().toLowerCase();
		if (nameHas(name, "paladin", "dark_avenger", "darkavenger", "temple_knight", "templeknight", "shillien_knight", "shillienknight", "hell_knight", "hellknight", "phoenix_knight", "phoenixknight", "evas_templar", "eva_templar", "shillien_templar", "knight"))
		{
			return PartyRole.TANK;
		}
		if (nameHas(name, "cleric", "bishop", "oracle", "elder", "cardinal", "saint"))
		{
			return PartyRole.HEALER;
		}
		if (nameHas(name, "prophet", "warcryer", "doomcryer", "overlord", "dominator", "shaman", "hierophant"))
		{
			return PartyRole.BUFFER;
		}
		// Mage check goes BEFORE the singer/dancer name match: mystic classes carry "singer"/"muse"/"dancer" in
		// their names (Spellsinger, Mystic Muse) but are nukers, not party bards - only the FIGHTER bards below are.
		if (playerClass.isMage())
		{
			return PartyRole.NUKER;
		}
		if (nameHas(name, "singer", "muse")) // Sword Singer / Sword Muse (fighter bards)
		{
			return PartyRole.SINGER;
		}
		if (nameHas(name, "dancer")) // Bladedancer / Spectral Dancer (fighter bards)
		{
			return PartyRole.DANCER;
		}
		if (nameHas(name, "monk", "tyrant", "khavatari")) // Orc fist-fighters: light armor + fist weapon
		{
			return PartyRole.MONK;
		}
		// Dwarves: blunt/heavy melee, spoil targets, collect with sweep. A base Dwarven Fighter learns Spoil and Sweeper at 10,
		// so it spoils before its first class too.
		if (nameHas(name, "dwarven_fighter", "scavenger", "bounty", "seeker"))
		{
			return PartyRole.BOUNTY_HUNTER;
		}
		if (nameHas(name, "artisan", "warsmith", "maestro")) // Dwarves: blunt/heavy melee, assist with golems
		{
			return PartyRole.WARRIOR;
		}
		if (nameHas(name, "ranger", "hawkeye", "sentinel", "sagittarius", "scout", "archer"))
		{
			return PartyRole.ARCHER;
		}
		if (nameHas(name, "hunter", "walker", "adventurer", "rider", "assassin", "rogue"))
		{
			return PartyRole.DAGGER;
		}
		return PartyRole.WARRIOR;
	}

	private static boolean nameHas(String name, String... keys)
	{
		for (String key : keys)
		{
			if (name.contains(key))
			{
				return true;
			}
		}
		return false;
	}
}
