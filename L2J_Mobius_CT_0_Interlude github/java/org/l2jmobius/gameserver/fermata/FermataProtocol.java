package org.l2jmobius.gameserver.fermata;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.combatmeter.CombatService;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD} envelope constants and capability negotiation. Capability state belongs to the connection and grants no gameplay authority.
 */
public final class FermataProtocol
{
	public static final int ENVELOPE_OPCODE = 0xFD;
	public static final int PROTOCOL_REVISION = 1;
	
	public static final int LINKED_ITEM_CHAT = 1 << 0;
	public static final int SERVER_WEATHER = 1 << 1;
	public static final int NPC_DROPS = 1 << 3;
	public static final int HEALING = 1 << 4;
	public static final int SPECTATE = 1 << 5;
	public static final int ARMOR_SET_AURA = 1 << 6;
	public static final int ADVANCED_MACROS = 1 << 7;
	public static final int LINKED_CHAT = 1 << 8;
	public static final int ATLAS = 1 << 9;
	public static final int EQUIPMENT_PREVIEW = 1 << 10;
	public static final int COORDINATION = 1 << 11;
	public static final int COMBAT_METER = 1 << 13;
	public static final int COMBAT_REPORT_SHARING = 1 << 14;
	public static final int FIGHT_CHAT = 1 << 15;
	public static final int MONSTER_DEBUFFS = 1 << 16;
	public static final int PARTY_PING = 1 << 17;
	public static final int PRIVATE_STORE_BROWSER = 1 << 18;
	public static final int CRAFTING_PLANNER = 1 << 19;
	public static final int WAREHOUSE_ORGANIZATION = 1 << 20;
	public static final int PARTY_LOOT = 1 << 21;
	public static final int TARGET_FRAME = 1 << 22;
	public static final int SELF_POLYMORPH = 1 << 23;
	public static final int AUTO_USE = 1 << 24;
	public static final int CCTV = 1 << 25;
	public static final int RAID_STATUS = 1 << 27;
	public static final int NEARBY_NPC_HEALTH = 1 << 28;
	public static final int PARTY_PRESENCE = 1 << 29;
	public static final int COMPANIONS = 1 << 30;
	
	/** Every family this patch implements. Bit 31 (capability words) is masked away, so desktop clients get the plain 11-byte reply. */
	public static final int SUPPORTED_CAPABILITIES = LINKED_ITEM_CHAT | SERVER_WEATHER | NPC_DROPS | HEALING | SPECTATE | ARMOR_SET_AURA | ADVANCED_MACROS | LINKED_CHAT | ATLAS | EQUIPMENT_PREVIEW | COORDINATION | COMBAT_METER | COMBAT_REPORT_SHARING | FIGHT_CHAT | MONSTER_DEBUFFS | PARTY_PING | PRIVATE_STORE_BROWSER | CRAFTING_PLANNER | WAREHOUSE_ORGANIZATION | PARTY_LOOT | TARGET_FRAME | SELF_POLYMORPH | AUTO_USE | CCTV | RAID_STATUS | NEARBY_NPC_HEALTH | PARTY_PRESENCE | COMPANIONS;
	
	private FermataProtocol()
	{
	}
	
	/** @return the families the operator has enabled. */
	public static int enabledCapabilities()
	{
		int enabled = SUPPORTED_CAPABILITIES;
		enabled &= FermataConfig.ENABLE_ATLAS ? -1 : ~ATLAS;
		enabled &= FermataConfig.ENABLE_CRAFTING_PLANNER ? -1 : ~CRAFTING_PLANNER;
		enabled &= FermataConfig.ENABLE_COORDINATION ? -1 : ~COORDINATION;
		enabled &= FermataConfig.ENABLE_MONSTER_DEBUFFS ? -1 : ~MONSTER_DEBUFFS;
		enabled &= FermataConfig.ENABLE_PARTY_PINGS ? -1 : ~PARTY_PING;
		enabled &= FermataConfig.ENABLE_PRIVATE_STORE_BROWSER ? -1 : ~PRIVATE_STORE_BROWSER;
		enabled &= FermataConfig.ENABLE_WAREHOUSE_ORGANIZATION ? -1 : ~WAREHOUSE_ORGANIZATION;
		enabled &= FermataConfig.ENABLE_TARGET_FRAME ? -1 : ~TARGET_FRAME;
		enabled &= FermataConfig.ENABLE_RAID_STATUS ? -1 : ~RAID_STATUS;
		enabled &= FermataConfig.ENABLE_NEARBY_NPC_HEALTH ? -1 : ~NEARBY_NPC_HEALTH;
		enabled &= FermataConfig.KEEP_OFFLINE_PARTY_MEMBERS ? -1 : ~PARTY_PRESENCE;
		enabled &= FermataConfig.COMPANIONS_ENABLED ? -1 : ~COMPANIONS;
		final boolean combatMeter = CombatService.configured();
		enabled &= combatMeter ? -1 : ~COMBAT_METER;
		enabled &= (combatMeter && FermataConfig.ENABLE_COMBAT_REPORT_SHARING) ? -1 : ~(COMBAT_REPORT_SHARING | FIGHT_CHAT);
		return enabled;
	}
	
	/** @return the capabilities to confirm for one advertisement. An unknown revision negotiates nothing. */
	public static int negotiate(int protocolRevision, int advertised)
	{
		if (protocolRevision != PROTOCOL_REVISION)
		{
			return 0;
		}
		
		final int granted = advertised & enabledCapabilities();
		// The crafting planner only works together with the Atlas.
		return (granted & ATLAS) != 0 ? granted : granted & ~CRAFTING_PLANNER;
	}
	
	public static boolean supports(GameClient client, int capability)
	{
		return (client != null) && client.hasFermataCapability(capability);
	}
	
	public static boolean supports(Player player, int capability)
	{
		return (player != null) && supports(player.getClient(), capability);
	}
}
