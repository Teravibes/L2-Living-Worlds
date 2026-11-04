package org.l2jmobius.gameserver.fermata;

import java.util.function.Supplier;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.commons.network.ReadablePacket;
import org.l2jmobius.gameserver.fermata.autouse.AutoUseWire;
import org.l2jmobius.gameserver.fermata.autouse.RequestAutoUse;
import org.l2jmobius.gameserver.fermata.combatmeter.RequestCombatMeter;
import org.l2jmobius.gameserver.fermata.combatmeter.RequestFightChat;
import org.l2jmobius.gameserver.fermata.combatmeter.RequestSharedReport;
import org.l2jmobius.gameserver.fermata.companion.wire.CompanionWire;
import org.l2jmobius.gameserver.fermata.companion.wire.RequestCompanion;
import org.l2jmobius.gameserver.fermata.warehouse.RequestWarehouseBank;
import org.l2jmobius.gameserver.fermata.warehouse.WarehouseWire;
import org.l2jmobius.gameserver.fermata.cctv.CctvWire;
import org.l2jmobius.gameserver.fermata.cctv.RequestCctv;
import org.l2jmobius.gameserver.fermata.equipmentpreview.RequestEquipmentPreview;
import org.l2jmobius.gameserver.fermata.nearbyhealth.RequestNearbyHealth;
import org.l2jmobius.gameserver.fermata.spectate.RequestStopSpectating;
import org.l2jmobius.gameserver.fermata.chat.LinkedChatRequest;
import org.l2jmobius.gameserver.fermata.chat.RequestItemLinkChat;
import org.l2jmobius.gameserver.fermata.chat.RequestLinkedChat;
import org.l2jmobius.gameserver.fermata.macro.MacroShareWire;
import org.l2jmobius.gameserver.fermata.macro.RequestMacroShare;
import org.l2jmobius.gameserver.fermata.atlas.RequestAtlasCatalog;
import org.l2jmobius.gameserver.fermata.atlas.RequestItemSources;
import org.l2jmobius.gameserver.fermata.atlas.RequestNpcAtlasEntry;
import org.l2jmobius.gameserver.fermata.crafting.RequestCraftingCatalog;
import org.l2jmobius.gameserver.fermata.crafting.RequestCraftingStatus;
import org.l2jmobius.gameserver.fermata.drops.RequestNpcDrops;
import org.l2jmobius.gameserver.fermata.market.MarketWire;
import org.l2jmobius.gameserver.fermata.market.RequestPrivateStoreBrowser;
import org.l2jmobius.gameserver.fermata.targetframe.RequestTargetFollow;
import org.l2jmobius.gameserver.fermata.targetframe.RequestTargetInspect;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.fermata.coordination.CoordinationWire;
import org.l2jmobius.gameserver.fermata.coordination.RequestCoordination;
import org.l2jmobius.gameserver.fermata.partyloot.LootWire;
import org.l2jmobius.gameserver.fermata.partyloot.RequestPartyLoot;
import org.l2jmobius.gameserver.fermata.partyping.PartyPingWire;
import org.l2jmobius.gameserver.fermata.partyping.RequestPartyPing;
import org.l2jmobius.gameserver.fermata.raidstatus.RaidWire;
import org.l2jmobius.gameserver.fermata.raidstatus.RequestRaidStatus;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Dispatches the client-to-server {@code 0xFD} envelope. An unknown sub-opcode is ignored in every state, so a client's newer packets (FD:001C
 * capability words, for example) never hurt it. A known sub-opcode in the wrong state or with the wrong shape closes the connection. Each family checks
 * its own capability bit in its packet or service.
 */
public final class FermataPacketHandler
{
	private FermataPacketHandler()
	{
	}
	
	public static ReadablePacket<GameClient> handle(ReadableBuffer buffer, GameClient client)
	{
		if (buffer.remaining() < 2)
		{
			client.closeNow();
			return null;
		}
		
		final int opcode = Short.toUnsignedInt(buffer.readShort());
		final int length = buffer.remaining();
		final ConnectionState state = client.getConnectionState();
		final boolean inGame = state == ConnectionState.IN_GAME;
		switch (opcode)
		{
			case 0x0000:
			{
				return admit(client, (state == ConnectionState.ENTERING) && (length == RequestFermataClientCapabilities.PAYLOAD_LENGTH), RequestFermataClientCapabilities::new);
			}
			case 0x0001:
			{
				return admit(client, inGame && (length == RequestRemoveBuff.PAYLOAD_LENGTH), RequestRemoveBuff::new);
			}
			case 0x0008:
			{
				return admit(client, inGame && (length == RequestStopSpectating.PAYLOAD_LENGTH), RequestStopSpectating::new);
			}
			case CctvWire.REQUEST_OPCODE:
			{
				return admit(client, inGame && (length >= CctvWire.MIN_PAYLOAD) && (length <= CctvWire.MAX_PAYLOAD), RequestCctv::new);
			}
			case 0x0002:
			{
				return admit(client, inGame && (length >= LinkedChatRequest.ITEM_MIN_PAYLOAD_LENGTH) && (length <= LinkedChatRequest.MAX_PAYLOAD_LENGTH), RequestItemLinkChat::new);
			}
			case 0x0009:
			{
				return admit(client, inGame && (length >= MacroShareWire.MIN_PAYLOAD_LENGTH) && (length <= MacroShareWire.MAX_PAYLOAD_LENGTH), RequestMacroShare::new);
			}
			case 0x000A:
			{
				return admit(client, inGame && (length >= LinkedChatRequest.LINKED_MIN_PAYLOAD_LENGTH) && (length <= LinkedChatRequest.MAX_PAYLOAD_LENGTH), RequestLinkedChat::new);
			}
			case 0x0004:
			{
				return admit(client, inGame && (length == RequestNpcDrops.PAYLOAD_LENGTH), RequestNpcDrops::new);
			}
			case 0x000B:
			{
				return admit(client, inGame && (length == RequestAtlasCatalog.PAYLOAD_LENGTH), RequestAtlasCatalog::new);
			}
			case 0x000C:
			{
				return admit(client, inGame && (length == RequestItemSources.PAYLOAD_LENGTH), RequestItemSources::new);
			}
			case 0x000D:
			{
				return admit(client, inGame && (length == RequestNpcAtlasEntry.PAYLOAD_LENGTH), RequestNpcAtlasEntry::new);
			}
			case 0x0011:
			{
				// The packet's strict decoder closes the connection on anything else malformed.
				return admit(client, inGame && (length >= MarketWire.MIN_REQUEST) && (length <= MarketWire.MAX_REQUEST), RequestPrivateStoreBrowser::new);
			}
			case 0x0014:
			{
				return admit(client, inGame && (length == RequestCraftingCatalog.PAYLOAD_LENGTH), RequestCraftingCatalog::new);
			}
			case 0x0015:
			{
				return admit(client, inGame && (length == RequestCraftingStatus.PAYLOAD_LENGTH), RequestCraftingStatus::new);
			}
			case 0x000E:
			{
				return admit(client, inGame && (length == RequestEquipmentPreview.PAYLOAD_LENGTH), RequestEquipmentPreview::new);
			}
			case 0x0018:
			{
				return admit(client, inGame && (length == RequestTargetInspect.PAYLOAD_LENGTH), RequestTargetInspect::new);
			}
			case 0x0019:
			{
				return admit(client, inGame && (length == RequestTargetFollow.PAYLOAD_LENGTH), RequestTargetFollow::new);
			}
			case 0x0050:
			{
				return admit(client, inGame && RequestNearbyHealth.validLength(length), RequestNearbyHealth::new);
			}
			case 0x0016:
			{
				return admit(client, inGame && (length >= WarehouseWire.MIN_REQUEST) && (length <= WarehouseWire.MAX_REQUEST), RequestWarehouseBank::new);
			}
			case 0x001A:
			{
				return admit(client, inGame && (length == AutoUseWire.REQUEST_BYTES), RequestAutoUse::new);
			}
			case CoordinationWire.REQUEST_OPCODE:
			{
				return admit(client, inGame && (length == CoordinationWire.REQUEST_PAYLOAD), RequestCoordination::new);
			}
			case PartyPingWire.REQUEST_OPCODE:
			{
				return admit(client, inGame && (length == PartyPingWire.REQUEST_PAYLOAD), RequestPartyPing::new);
			}
			case LootWire.REQUEST_OPCODE:
			{
				return admit(client, inGame && (length <= LootWire.MAX_REQUEST), () -> new RequestPartyLoot(length));
			}
			case RaidWire.BASE_OPCODE:
			case RaidWire.BASE_OPCODE + 1:
			case RaidWire.BASE_OPCODE + 2:
			case RaidWire.BASE_OPCODE + 3:
			case RaidWire.BASE_OPCODE + 4:
			{
				return admit(client, inGame && (length <= RaidWire.MAX_REQUEST), () -> new RequestRaidStatus(opcode, length));
			}
			case 0x0060:
			{
				return admit(client, inGame && (length >= CompanionWire.REQUEST_HEADER) && (length <= CompanionWire.MAX_REQUEST), () -> new RequestCompanion(length));
			}
			// Optional combat telemetry: outside IN_GAME or without the negotiated bit it is dropped, and it never disconnects anyone.
			case 0x0101:
			{
				return inGame && client.hasFermataCapability(FermataProtocol.COMBAT_METER) ? new RequestCombatMeter(length) : null;
			}
			case 0x0102:
			{
				return inGame && client.hasFermataCapability(FermataProtocol.COMBAT_REPORT_SHARING) ? new RequestSharedReport(length) : null;
			}
			case 0x0103:
			{
				return inGame && client.hasFermataCapability(FermataProtocol.FIGHT_CHAT) ? new RequestFightChat(length) : null;
			}
			// Feature sub-opcodes.
			default:
			{
				return null;
			}
		}
	}
	
	private static ReadablePacket<GameClient> admit(GameClient client, boolean valid, Supplier<ReadablePacket<GameClient>> packet)
	{
		if (!valid)
		{
			client.closeNow();
			return null;
		}
		
		return packet.get();
	}
}
