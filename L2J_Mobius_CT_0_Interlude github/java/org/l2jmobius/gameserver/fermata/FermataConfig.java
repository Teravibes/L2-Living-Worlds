package org.l2jmobius.gameserver.fermata;

import org.l2jmobius.commons.util.ConfigReader;
import org.l2jmobius.gameserver.fermata.targetframe.TargetFramePolicy;

/**
 * Operator switches for the Fermata client extensions.
 */
public final class FermataConfig
{
	public static boolean ENABLE_ATLAS;
	public static boolean ENABLE_CRAFTING_PLANNER;
	public static boolean ENABLE_COORDINATION;
	public static boolean ENABLE_MONSTER_DEBUFFS;
	public static boolean ENABLE_PARTY_PINGS;
	public static int PARTY_PING_MAX_RANGE;
	public static int PARTY_PING_RELAY_RANGE;
	public static boolean ENABLE_PRIVATE_STORE_BROWSER;
	public static String PRIVATE_STORE_BROWSER_SCOPE;
	public static boolean ENABLE_WAREHOUSE_ORGANIZATION;
	public static boolean ENABLE_TARGET_FRAME;
	public static boolean ENABLE_RAID_STATUS;
	public static boolean ENABLE_NEARBY_NPC_HEALTH;
	public static boolean KEEP_OFFLINE_PARTY_MEMBERS;
	public static boolean COMPANIONS_ENABLED;
	public static int TAME_WEAKEN_PERCENT;
	public static int TAME_CHANNEL_MS;
	public static int TAME_LEVEL_GAP;
	public static int CAPTURE_COOLDOWN_SECONDS;
	public static int CALL_CAST_MS;
	public static int CALL_COOLDOWN_SECONDS;
	public static int OUT_OF_COMBAT_SECONDS;
	public static int WOUNDED_REST_MINUTES;
	public static int WOUNDED_TREAT_ADENA_PER_LEVEL;
	public static int STAT_ROLL_PERCENT;
	public static int HABITAT_GRACE_SECONDS;
	public static boolean ENABLE_COMBAT_METER;
	public static boolean ENABLE_COMBAT_REPORT_SHARING;
	public static String COMBAT_METER_SERVER_UUID;
	public static String COMBAT_REPORT_DIRECTORY;
	public static int EQUIPMENT_PREVIEW_TIME;
	
	private FermataConfig()
	{
	}
	
	public static void load(String baseConfigPath)
	{
		final ConfigReader config = new ConfigReader(String.format("./%s/Custom/Fermata.ini", baseConfigPath));
		ENABLE_ATLAS = config.getBoolean("EnableAtlas", true);
		ENABLE_CRAFTING_PLANNER = config.getBoolean("EnableCraftingPlanner", false);
		ENABLE_COORDINATION = config.getBoolean("EnableCoordination", true);
		ENABLE_MONSTER_DEBUFFS = config.getBoolean("EnableMonsterDebuffs", true);
		ENABLE_PARTY_PINGS = config.getBoolean("EnablePartyPings", true);
		PARTY_PING_MAX_RANGE = Math.max(0, config.getInt("PartyPingMaxRange", 12000));
		PARTY_PING_RELAY_RANGE = Math.max(0, config.getInt("PartyPingRelayRange", 12000));
		ENABLE_PRIVATE_STORE_BROWSER = config.getBoolean("EnablePrivateStoreBrowser", false);
		PRIVATE_STORE_BROWSER_SCOPE = config.getString("PrivateStoreBrowserScope", "server-wide");
		ENABLE_WAREHOUSE_ORGANIZATION = config.getBoolean("EnableWarehouseOrganization", false);
		ENABLE_TARGET_FRAME = config.getBoolean("EnableTargetFrame", false);
		ENABLE_RAID_STATUS = config.getBoolean("EnableRaidStatus", true);
		ENABLE_NEARBY_NPC_HEALTH = config.getBoolean("EnableNearbyNpcHealth", false);
		KEEP_OFFLINE_PARTY_MEMBERS = config.getBoolean("KeepOfflinePartyMembers", false);
		COMPANIONS_ENABLED = config.getBoolean("CompanionsEnabled", false);
		TAME_WEAKEN_PERCENT = Math.max(1, Math.min(100, config.getInt("TameWeakenPercent", 30)));
		TAME_CHANNEL_MS = Math.max(500, Math.min(60000, config.getInt("TameChannelMs", 8000)));
		TAME_LEVEL_GAP = Math.max(0, Math.min(80, config.getInt("TameLevelGap", 5)));
		CAPTURE_COOLDOWN_SECONDS = Math.max(0, Math.min(86400, config.getInt("CaptureCooldownSeconds", 300)));
		CALL_CAST_MS = Math.max(500, Math.min(60000, config.getInt("CallCastMs", 5000)));
		CALL_COOLDOWN_SECONDS = Math.max(0, Math.min(3600, config.getInt("CallCooldownSeconds", 60)));
		OUT_OF_COMBAT_SECONDS = Math.max(0, Math.min(300, config.getInt("OutOfCombatSeconds", 10)));
		WOUNDED_REST_MINUTES = Math.max(0, Math.min(10080, config.getInt("WoundedRestMinutes", 30)));
		WOUNDED_TREAT_ADENA_PER_LEVEL = Math.max(0, Math.min(10000000, config.getInt("WoundedTreatAdenaPerLevel", 2000)));
		STAT_ROLL_PERCENT = Math.max(0, Math.min(50, config.getInt("StatRollPercent", 10)));
		HABITAT_GRACE_SECONDS = Math.max(0, Math.min(300, config.getInt("HabitatGraceSeconds", 10)));
		ENABLE_COMBAT_METER = config.getBoolean("EnableCombatMeter", false);
		ENABLE_COMBAT_REPORT_SHARING = config.getBoolean("EnableCombatReportSharing", false);
		COMBAT_METER_SERVER_UUID = config.getString("CombatMeterServerUuid", "");
		COMBAT_REPORT_DIRECTORY = config.getString("CombatReportDirectory", "data/combat-reports");
		EQUIPMENT_PREVIEW_TIME = config.getInt("EquipmentPreviewTime", 100);
		TargetFramePolicy.load(config);
	}
}
