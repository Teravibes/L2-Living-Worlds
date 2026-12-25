package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.commons.network.ReadablePacket;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.Action;
import org.l2jmobius.gameserver.network.clientpackets.SetPrivateStoreListSell;
import org.l2jmobius.gameserver.network.clientpackets.SetPrivateStoreListBuy;
import org.l2jmobius.gameserver.network.clientpackets.SetPrivateStoreMsgSell;
import org.l2jmobius.gameserver.network.clientpackets.SetPrivateStoreMsgBuy;
import org.l2jmobius.gameserver.network.clientpackets.RequestPrivateStoreQuitSell;
import org.l2jmobius.gameserver.network.clientpackets.RequestPrivateStoreQuitBuy;
import org.l2jmobius.gameserver.network.clientpackets.RequestJoinParty;
import org.l2jmobius.gameserver.network.clientpackets.RequestAnswerJoinParty;
import org.l2jmobius.gameserver.network.clientpackets.RequestWithDrawalParty;
import org.l2jmobius.gameserver.network.clientpackets.RequestOustPartyMember;
import org.l2jmobius.gameserver.network.clientpackets.Appearing;
import org.l2jmobius.gameserver.network.clientpackets.AttackRequest;
import org.l2jmobius.gameserver.network.clientpackets.CannotMoveAnymore;
import org.l2jmobius.gameserver.network.clientpackets.CharacterCreate;
import org.l2jmobius.gameserver.network.clientpackets.CharacterDelete;
import org.l2jmobius.gameserver.network.clientpackets.CharacterRestore;
import org.l2jmobius.gameserver.network.clientpackets.CharacterSelect;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.EnterWorld;
import org.l2jmobius.gameserver.network.clientpackets.FinishRotating;
import org.l2jmobius.gameserver.network.clientpackets.Logout;
import org.l2jmobius.gameserver.network.clientpackets.MoveToLocation;
import org.l2jmobius.gameserver.network.clientpackets.NewCharacter;
import org.l2jmobius.gameserver.network.clientpackets.RequestActionUse;
import org.l2jmobius.gameserver.network.clientpackets.RequestBypassToServer;
import org.l2jmobius.gameserver.network.clientpackets.RequestItemList;
import org.l2jmobius.gameserver.network.clientpackets.RequestLinkHtml;
import org.l2jmobius.gameserver.network.clientpackets.RequestMagicSkillUse;
import org.l2jmobius.gameserver.network.clientpackets.RequestNetPing;
import org.l2jmobius.gameserver.network.clientpackets.RequestQuestList;
import org.l2jmobius.gameserver.network.clientpackets.RequestRestart;
import org.l2jmobius.gameserver.network.clientpackets.RequestRestartPoint;
import org.l2jmobius.gameserver.network.clientpackets.RequestSkillList;
import org.l2jmobius.gameserver.network.clientpackets.RequestShowMiniMap;
import org.l2jmobius.gameserver.network.clientpackets.RequestTargetCanceld;
import org.l2jmobius.gameserver.network.clientpackets.RequestTutorialClientEvent;
import org.l2jmobius.gameserver.network.clientpackets.RequestTutorialPassCmdToServer;
import org.l2jmobius.gameserver.network.clientpackets.Say2;
import org.l2jmobius.gameserver.network.clientpackets.StartRotating;
import org.l2jmobius.gameserver.network.clientpackets.UseItem;
import org.l2jmobius.gameserver.network.clientpackets.ValidatePosition;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;

/** Matches the P110 donor opcodes and gates native Living World operations by connection state. */
public final class P110ClientPackets
{
	private static final java.util.Set<Integer> UNMAPPED = java.util.concurrent.ConcurrentHashMap.newKeySet();
	/**
	 * Classic requests with no Interlude counterpart, ignored on purpose (the Classic 2.5 server ignores the first two too):
	 * user ban info, client ini upload, quest zone picker, key mapping and manor seed phase. Skill cool time (A6) and
	 * manor list (D0:01) run in game; before EnterWorld they are dropped as on the Classic server (EnterWorld sends the
	 * cool times itself). Clan recruitment info/applied/application-info queries also have no native service.
	 * Logged at FINE only.
	 */
	private static final java.util.Set<Integer> KNOWN_IGNORED = java.util.Set.of(0x10138, 0x10104, 0x100FF, 0x10021, 0x10060, 0xA6, 0x10001, 0x100D3, 0x100D8, 0x100DE);
	private static void recordUnsupported(int opcode,int bytes)
	{
		if(UNMAPPED.add(opcode))
		{
			final java.util.logging.Logger logger=java.util.logging.Logger.getLogger(P110ClientPackets.class.getName());
			final String message="P110 input not adapted: opcode="+Integer.toHexString(opcode)+" bytes="+bytes;
			if(KNOWN_IGNORED.contains(opcode))logger.fine(message);
			else logger.warning(message);
		}
	}
	private static final int PROTOCOL_VERSION = 0x0E;
	private static final int AUTH_LOGIN = 0x2B;
	private static final int EXTENDED = 0xD0;

	private P110ClientPackets()
	{
	}

	public static ReadablePacket<GameClient> handle(ReadableBuffer buffer, GameClient client)
	{
		if ((client.getProtocolProfile() != ProtocolProfile.CLASSIC_110) || client.isClassicProtocolRejected())
		{
			return null;
		}
		int wireOpcode = -1;
		final int packetBytes = buffer.remaining();
		byte[] shortcutBody = null; // a hotbar request's body, for the refusal log
		try
		{
			final int opcode = Byte.toUnsignedInt(buffer.readByte());
			wireOpcode = opcode;
			final ConnectionState state = client.getConnectionState();
			if (opcode == PROTOCOL_VERSION)
			{
				if ((state != ConnectionState.CONNECTED) || client.isProtocolOk() || ((buffer.remaining() != Integer.BYTES) && (buffer.remaining() != 268)) || (buffer.readInt() != 110))
				{
					throw new IllegalArgumentException("Invalid P110 protocol bootstrap");
				}
				// The matched client sends 264 trailing negotiation bytes. As in the donor,
				// these are ignored metadata, not session keys or authentication proof.
				buffer.readBytes(buffer.remaining());
				return new Dispatch(state, () -> bootstrap(client), true);
			}
			if (!client.isProtocolOk() || !client.isClassicCryptReady())
			{
				throw new IllegalArgumentException("P110 input before encryption startup");
			}
			if (opcode == AUTH_LOGIN)
			{
				if ((state != ConnectionState.CONNECTED) || (client.getAccountName() != null))
				{
					throw new IllegalArgumentException("Invalid P110 authentication state");
				}
				final P110LobbyInput.Auth auth = P110LobbyInput.auth(buffer);
				return new Dispatch(state, () -> P110Authentication.request(client, auth), false);
			}
			if (state == ConnectionState.CONNECTED)
			{
				throw new IllegalArgumentException("P110 input before authentication");
			}
			if (opcode == EXTENDED)
			{
				final int extendedOpcode = Short.toUnsignedInt(buffer.readShort());
				wireOpcode = 0x10000 | extendedOpcode;
				return extended(client, state, buffer, extendedOpcode);
			}
			if ((state == ConnectionState.ENTERING) && (opcode == 0x11))
			{
				return new Dispatch(state, new EnterWorld(), P110LobbyInput.enterWorld(buffer));
			}
			final ClientPacket nativePacket = switch (state)
			{
				case AUTHENTICATED -> lobby(opcode);
				case IN_GAME -> world(opcode);
				default -> null;
			};
			byte[] rawBody = buffer.readBytes(buffer.remaining());
			if (P110ShortcutDiagnostics.isRequest(opcode))
			{
				shortcutBody = rawBody;
			}
			if ((state == ConnectionState.IN_GAME) && (opcode == 0xB8))
			{
				rawBody = P110RecipeInput.self(rawBody);
				if (rawBody == null)
				{
					return new Dispatch(state, () -> client.sendPacket(org.l2jmobius.gameserver.network.serverpackets.ActionFailed.STATIC_PACKET), false); // a craft with offerings: refused, not disconnected
				}
			}
			if ((state == ConnectionState.IN_GAME) && (opcode == 0x2F))
			{
				rawBody = P110CrystallizePackets.confirmBody(rawBody); // Classic count is 64-bit, native reads 32-bit.
			}
			if ((state == ConnectionState.IN_GAME) && (opcode == 0x7D))
			{
				rawBody = P110RestartInput.request(rawBody);
				if (rawBody == null)
				{
					return new Dispatch(state, () -> client.sendPacket(org.l2jmobius.gameserver.network.serverpackets.ActionFailed.STATIC_PACKET), false);
				}
			}
			if (state == ConnectionState.IN_GAME) rawBody = P110CastlePackets.normalize(opcode, rawBody);
			if (state == ConnectionState.IN_GAME) rawBody = P110LearnSkillPackets.normalize(opcode, rawBody);
			if (state == ConnectionState.IN_GAME) rawBody = P110ManorPackets.normalize(opcode, false, rawBody);
			if (state == ConnectionState.IN_GAME && opcode == 0x16 && (rawBody.length == 4 || rawBody.length == 8)
				&& P110TransactionInput.unequipSlot(rawBody) < 0)
				return new Dispatch(state, () -> client.sendPacket(org.l2jmobius.gameserver.network.serverpackets.ActionFailed.STATIC_PACKET), false);
			if (state == ConnectionState.IN_GAME) rawBody = P110FriendInput.normalize(opcode,rawBody);
			if (state == ConnectionState.IN_GAME && opcode == 0x7E) rawBody = P110GmPackets.request(rawBody);
			if (state == ConnectionState.IN_GAME) rawBody = P110PetPackets.normalize(opcode, rawBody);
			if ((state == ConnectionState.IN_GAME) && (opcode == 0xCD)) rawBody = P110MacroInput.normalize(rawBody);
			if ((state == ConnectionState.IN_GAME) && (opcode == 0xC8)) P110SmallWindowPackets.ssqRequest(rawBody);
			final byte[] normalizedBody = ((state == ConnectionState.IN_GAME) && (opcode == 0xB0)) ? P110MultisellPackets.choice(rawBody) : rawBody;
			final byte[] framedBody = normalizeCrest(opcode, state, normalizeTutorial(opcode, normalizeAdmin(opcode, P110PartyInput.normalize(opcode, P110TransactionInput.normalize(opcode, P110ShortcutInput.normalize(opcode, P110StoreInput.normalize(opcode, normalizedBody))), client))));
			byte[] body = state == ConnectionState.IN_GAME ? P110ClanInput.normalize(opcode, framedBody) : framedBody;
			if ((state == ConnectionState.IN_GAME) && (opcode == 0xC6)) body = P110DialogPackets.answer(body);
			if (nativePacket == null)
			{
				recordUnsupported(opcode, body.length);
				return null;
			}
			if (state == ConnectionState.IN_GAME)
			{
				if (opcode == 0x9F)
				{
					body = P110StoreSelection.resolve(client, body);
					if (body == null) return new Dispatch(state, () -> client.sendPacket(org.l2jmobius.gameserver.network.serverpackets.ActionFailed.STATIC_PACKET), false);
				}
				else if ((opcode == 0x83 && ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).getInt(4) == 0)
					|| (opcode == 0x9A && ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).getInt() == 0)
					|| (opcode == 0x31 && ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).getInt(4) == 0)) P110StoreSelection.clear(client);
			}
			validateStrings(opcode, state, body);
			return new Dispatch(state, nativePacket, body);
		}
		catch (RuntimeException e)
		{
			if ((client.getConnectionState() == ConnectionState.IN_GAME) && client.isProtocolOk() && client.isClassicCryptReady() && (shortcutBody != null) && P110ShortcutDiagnostics.isRequest(wireOpcode))
			{
				// A hotbar request the server cannot store: refused and logged with its fields, the player stays connected.
				P110ShortcutDiagnostics.refused(client, wireOpcode, shortcutBody, e);
				return new Dispatch(ConnectionState.IN_GAME, () -> client.sendPacket(org.l2jmobius.gameserver.network.serverpackets.ActionFailed.STATIC_PACKET), false);
			}
			if ((client.getConnectionState() == ConnectionState.IN_GAME) && client.isProtocolOk() && client.isClassicCryptReady() && P110PartyInput.isRequest(wireOpcode))
			{
				java.util.logging.Logger.getLogger(P110ClientPackets.class.getName()).warning("P110 Party Matching action refused: opcode=" + Integer.toHexString(wireOpcode) + " bytes=" + packetBytes + " reason=" + e.getClass().getSimpleName());
				return new Dispatch(ConnectionState.IN_GAME, () -> client.sendPacket(org.l2jmobius.gameserver.network.serverpackets.ActionFailed.STATIC_PACKET), false);
			}
			client.rejectClassicProtocol("Malformed or out-of-state P110 input: opcode=" + Integer.toHexString(wireOpcode) + " bytes=" + packetBytes);
			return null;
		}
	}

	private static void bootstrap(GameClient client)
	{
		if (client.isProtocolOk() || client.isClassicCryptReady())
		{
			client.rejectClassicProtocol("Repeated P110 bootstrap");
			return;
		}
		final byte[] key = client.enableCrypt();
		client.setProtocolVersion(110);
		client.setProtocolOk(true);
		client.sendPacket(new P110KeyPacket(key));
	}

	private static ClientPacket lobby(int opcode)
	{
		return switch (opcode)
		{
			case 0x00 -> new Logout();
			case 0x0C -> new CharacterCreate();
			case 0x0D -> new CharacterDelete();
			case 0x12 -> new CharacterSelect();
			case 0x13 -> new NewCharacter();
			case 0x7B -> new CharacterRestore();
			default -> null;
		};
	}

	private static ClientPacket world(int opcode)
	{
		return switch (opcode)
		{
			case 0x00 -> new Logout();
			case 0x01, 0x32 -> new AttackRequest();
			case 0x0F -> new MoveToLocation();
			case 0x94 -> new org.l2jmobius.gameserver.network.clientpackets.RequestPetUseItem();
			case 0x95 -> new org.l2jmobius.gameserver.network.clientpackets.RequestGiveItemToPet();
			case 0x2C -> new org.l2jmobius.gameserver.network.clientpackets.RequestGetItemFromPet();
			case 0x93 -> new org.l2jmobius.gameserver.network.clientpackets.RequestChangePetName();
			case 0x98 -> new org.l2jmobius.gameserver.network.clientpackets.RequestPetGetItem();
			case 0x14 -> new RequestItemList();
			case 0x2F -> new org.l2jmobius.gameserver.network.clientpackets.RequestCrystallizeItem(); // body narrowed by P110CrystallizePackets
			case 0xB0 -> new org.l2jmobius.gameserver.network.clientpackets.MultiSellChoose();
			case 0x40 -> new org.l2jmobius.gameserver.network.clientpackets.RequestBuyItem();
			case 0x37 -> new org.l2jmobius.gameserver.network.clientpackets.RequestSellItem();
			case 0x16 -> new org.l2jmobius.gameserver.network.clientpackets.RequestUnEquipItem();
			case 0x17 -> new org.l2jmobius.gameserver.network.clientpackets.RequestDropItem();
			case 0x60 -> new org.l2jmobius.gameserver.network.clientpackets.RequestDestroyItem();
			case 0x83 -> new org.l2jmobius.gameserver.network.clientpackets.RequestPrivateStoreBuy();
			case 0x9F -> new org.l2jmobius.gameserver.network.clientpackets.RequestPrivateStoreSell();
			case 0x19 -> P110EnchantPackets.use();
			case 0x5F -> P110EnchantPackets.confirm();
			case 0x73 -> P110LearnSkillPackets.acquireInfoRequest();
			case 0xAA -> new org.l2jmobius.gameserver.network.clientpackets.RequestSiegeInfo();
			case 0xAB -> new org.l2jmobius.gameserver.network.clientpackets.RequestSiegeAttackerList();
			case 0xAC -> new org.l2jmobius.gameserver.network.clientpackets.RequestSiegeDefenderList();
			case 0xAD -> new org.l2jmobius.gameserver.network.clientpackets.RequestJoinSiege();
			case 0xAE -> new org.l2jmobius.gameserver.network.clientpackets.RequestConfirmSiegeWaitingList();
			case 0xAF -> new org.l2jmobius.gameserver.network.clientpackets.RequestSetCastleSiegeTime();
			case 0xC1 -> new org.l2jmobius.gameserver.network.clientpackets.ObserverReturn();
			case 0x7C -> P110LearnSkillPackets.acquireRequest();
			case 0x1A -> new org.l2jmobius.gameserver.network.clientpackets.TradeRequest();
			case 0x1B -> new org.l2jmobius.gameserver.network.clientpackets.AddTradeItem();
			case 0x1C -> new org.l2jmobius.gameserver.network.clientpackets.TradeDone();
			case 0x55 -> new org.l2jmobius.gameserver.network.clientpackets.AnswerTradeRequest();
			case 0x1F -> new Action();
			case 0x22 -> new RequestLinkHtml();
			case 0x23 -> new RequestBypassToServer();
			case 0x24 -> new org.l2jmobius.gameserver.network.clientpackets.RequestBBSwrite();
			case 0x5E -> new org.l2jmobius.gameserver.network.clientpackets.RequestShowBoard();
			case 0x53 -> new org.l2jmobius.gameserver.network.clientpackets.RequestGetOnVehicle();
			case 0x54 -> new org.l2jmobius.gameserver.network.clientpackets.RequestGetOffVehicle();
			case 0x75 -> new org.l2jmobius.gameserver.network.clientpackets.RequestMoveToLocationInVehicle();
			case 0x76 -> new org.l2jmobius.gameserver.network.clientpackets.CannotMoveAnymoreInVehicle();
			case 0x31 -> new SetPrivateStoreListSell();
			case 0x42 -> new RequestJoinParty();
			case 0x43 -> new RequestAnswerJoinParty();
			case 0x44 -> new RequestWithDrawalParty();
			case 0x45 -> new RequestOustPartyMember();
			case 0x96 -> new RequestPrivateStoreQuitSell();
			case 0x97 -> new SetPrivateStoreMsgSell();
			case 0x9A -> new SetPrivateStoreListBuy();
			case 0x9C -> new RequestPrivateStoreQuitBuy();
			case 0x9D -> new SetPrivateStoreMsgBuy();
			case 0x3D -> new org.l2jmobius.gameserver.network.clientpackets.RequestShortcutReg();
			case 0x3B -> new org.l2jmobius.gameserver.network.clientpackets.SendWareHouseDepositList();
			case 0x3C -> new org.l2jmobius.gameserver.network.clientpackets.SendWareHouseWithDrawList();
			case 0x3F -> new org.l2jmobius.gameserver.network.clientpackets.RequestShortcutDel();
			case 0x39 -> new RequestMagicSkillUse();
			case 0x3A -> new Appearing();
			case 0x47 -> new CannotMoveAnymore();
			case 0x48 -> new RequestTargetCanceld();
			case 0x49 -> new Say2();
			case 0xC6 -> new org.l2jmobius.gameserver.network.clientpackets.DlgAnswer();
			case 0x50 -> new RequestSkillList();
			case 0x56 -> new P110ActionUse();
			case 0x57 -> new RequestRestart();
			case 0x59 -> new ValidatePosition();
			case 0x5B -> new StartRotating();
			case 0x5C -> new FinishRotating();
			case 0x62 -> new RequestQuestList();
			case 0x63 -> new org.l2jmobius.gameserver.network.clientpackets.RequestQuestAbort();
			case 0x6C -> new RequestShowMiniMap();
			case 0x74 -> new org.l2jmobius.gameserver.network.clientpackets.SendBypassBuildCmd();
			case 0x7F -> new org.l2jmobius.gameserver.network.clientpackets.RequestPartyMatchConfig();
			case 0xC8 -> new org.l2jmobius.gameserver.network.clientpackets.RequestSSQStatus();
			case 0x80 -> new org.l2jmobius.gameserver.network.clientpackets.RequestPartyMatchList();
			case 0x81 -> new org.l2jmobius.gameserver.network.clientpackets.RequestPartyMatchDetail();
			case 0x7D -> new RequestRestartPoint();
			case 0x86 -> new RequestTutorialPassCmdToServer();
			case 0x85 -> new org.l2jmobius.gameserver.network.clientpackets.RequestTutorialLinkHtml();
			case 0x87 -> new org.l2jmobius.gameserver.network.clientpackets.RequestTutorialQuestionMark();
			case 0x88 -> new RequestTutorialClientEvent();
			case 0xB5 -> new org.l2jmobius.gameserver.network.clientpackets.RequestRecipeBookOpen();
			case 0xB6 -> new org.l2jmobius.gameserver.network.clientpackets.RequestRecipeBookDestroy();
			case 0xB7 -> new org.l2jmobius.gameserver.network.clientpackets.RequestRecipeItemMakeInfo();
			case 0xB8 -> new org.l2jmobius.gameserver.network.clientpackets.RequestRecipeItemMakeSelf();
			case 0xB9 -> new org.l2jmobius.gameserver.network.clientpackets.RequestRecipeShopManageList();
			case 0xBA -> new org.l2jmobius.gameserver.network.clientpackets.RequestRecipeShopMessageSet();
			case 0xBB -> new org.l2jmobius.gameserver.network.clientpackets.RequestRecipeShopListSet();
			case 0xBC -> new org.l2jmobius.gameserver.network.clientpackets.RequestRecipeShopManageQuit();
			case 0xC5 -> new org.l2jmobius.gameserver.network.clientpackets.RequestBuySeed();
			case 0xBE -> new org.l2jmobius.gameserver.network.clientpackets.RequestRecipeShopMakeInfo();
			case 0xBF -> new org.l2jmobius.gameserver.network.clientpackets.RequestRecipeShopMakeItem();
			case 0xC0 -> new org.l2jmobius.gameserver.network.clientpackets.RequestRecipeShopManagePrev();
			case 0xB1 -> new RequestNetPing();
			case 0xB3 -> new org.l2jmobius.gameserver.network.clientpackets.BypassUserCmd(); // slash commands such as /loc, /time and /partyinfo (Interlude 0xAA, same int command id)
			case 0xA6 -> new org.l2jmobius.gameserver.network.clientpackets.RequestSkillCoolTime();
			case 0x67 -> new org.l2jmobius.gameserver.network.clientpackets.RequestPledgeCrest();
			case 0x92 -> new org.l2jmobius.gameserver.network.clientpackets.RequestAllyCrest();
			case 0x77 -> P110FriendInput.invite();
			case 0x78 -> P110FriendInput.answer();
			case 0x79 -> new org.l2jmobius.gameserver.network.clientpackets.RequestFriendList();
			case 0x6A -> P110FriendInput.list();
			case 0xA9 -> P110ConnectionsPackets.block();
			case 0x7A -> P110FriendInput.remove();
			case 0x6B -> new org.l2jmobius.gameserver.network.clientpackets.RequestSendFriendMsg();
			case 0x7E -> new org.l2jmobius.gameserver.network.clientpackets.RequestGMCommand();
			case 0x0B -> new org.l2jmobius.gameserver.network.clientpackets.RequestGiveNickName();
			case 0xC2 -> new P110Recommendation();
			case 0x6F -> new org.l2jmobius.gameserver.network.clientpackets.RequestHennaEquip();
			case 0x70 -> new org.l2jmobius.gameserver.network.clientpackets.RequestHennaRemoveList();
			case 0x71 -> new org.l2jmobius.gameserver.network.clientpackets.RequestHennaItemRemoveInfo();
			case 0x72 -> new org.l2jmobius.gameserver.network.clientpackets.RequestHennaRemove();
			case 0xC3 -> new org.l2jmobius.gameserver.network.clientpackets.RequestHennaItemList();
			case 0xC4 -> new org.l2jmobius.gameserver.network.clientpackets.RequestHennaItemInfo();
			case 0xCD -> new P110MacroInput();
			case 0xCE -> new P110DeleteMacro();
			default -> P110ClanInput.world(opcode);
		};
	}

	private static ReadablePacket<GameClient> extended(GameClient client, ConnectionState state, ReadableBuffer buffer, int opcode)
	{
		if (state == ConnectionState.AUTHENTICATED)
		{
			switch (opcode)
			{
				case 0x33:
					requireEmpty(buffer);
					return new Dispatch(state, () -> P110Lobby.refresh(client), false);
				case 0xA6:
					requireEmpty(buffer);
					return new Dispatch(state, () -> P110Lobby.secondaryAuthStatus(client), false);
				case 0xA9:
					final String name = P110LobbyInput.readString(buffer);
					requireEmpty(buffer);
					return new Dispatch(state, () -> P110Lobby.checkName(client, name), false);
			}
		}
		if (state == ConnectionState.IN_GAME)
		{
			if (opcode == 0x129)
			{
				final java.util.List<Integer> requested;
				try
				{
					requested = P110RaidPackets.request(buffer.readBytes(buffer.remaining()));
				}
				catch (IllegalArgumentException e)
				{
					return new Dispatch(state, () -> client.sendPacket(org.l2jmobius.gameserver.network.serverpackets.ActionFailed.STATIC_PACKET), false);
				}
				return new Dispatch(state, () -> P110RaidPackets.reply(client, requested), false);
			}
			if(opcode==0x3A){requireEmpty(buffer);return new Dispatch(state,()->client.sendPacket(P110MapPackets.emptyFortresses()),false);}
			if (opcode == 0x5A)
			{
				buffer.readInt(); // Page, location and level filters; native CT0 has no CC rooms.
				buffer.readInt();
				buffer.readInt();
				requireEmpty(buffer);
				return new Dispatch(state, () -> client.sendPacket(P110PartyPackets.emptyCommandChannelRooms()), false);
			}
			if (opcode == 0x31)
			{
				int page=buffer.readInt(),min=buffer.readInt(),max=buffer.readInt(),count=buffer.readInt();
				if(page<0 || min<0 || max<min || count>=128)throw new IllegalArgumentException("Invalid waiting-list filters");
				java.util.Set<Integer> classes=new java.util.HashSet<>();
				for(int i=0;i<count;i++)classes.add(buffer.readInt());
				String query=buffer.remaining()>0?P110LobbyInput.readString(buffer):"";requireEmpty(buffer);
				return new Dispatch(state,()->{if(client.getPlayer()!=null)client.sendPacket(P110PartyPackets.waiting(client.getPlayer(),page,min,max,java.util.Set.copyOf(classes),query));},false);
			}
			ClientPacket packet=switch(opcode)
			{
				case 0x0D -> P110AutoShots.request();
				case 0xED -> new P110StopMove();
				case 0x84 -> P110FriendInput.list();
				case 0xB6 -> P110ConnectionsPackets.mentors();
				case 0x7A -> P110PCCafePackets.questAlarm();
				case 0x29 -> new org.l2jmobius.gameserver.network.clientpackets.RequestOlympiadObserverEnd();
				case 0x2E -> new org.l2jmobius.gameserver.network.clientpackets.RequestOlympiadMatchList();
				case 0x85 -> P110OlympiadPackets.refreshRequest();
				case 0x49 -> P110EnchantPackets.target();
				case 0x4B -> P110EnchantPackets.cancel();
				case 0x4A -> P110EnchantPackets.support();
				case 0xE3 -> P110EnchantPackets.replaceScroll();
				case 0xE4 -> P110EnchantPackets.removeSupport();
				case 0x73 -> P110MerchantPackets.closeRequest();
				case 0x7B -> new P110Recommendation(); // RequestVoteNew, current-target native rules.
				case 0x1 -> new org.l2jmobius.gameserver.network.clientpackets.RequestManorList();
				case 0x6 -> new org.l2jmobius.gameserver.network.clientpackets.RequestExAskJoinMPCC();
				case 0x7 -> new org.l2jmobius.gameserver.network.clientpackets.RequestExAcceptJoinMPCC();
				case 0xE -> P110SkillEnchantPackets.infoRequest();
				case 0xF -> P110SkillEnchantPackets.enchantRequest();
				case 0x43 -> P110SkillEnchantPackets.detailRequest();
				case 0x8 -> new org.l2jmobius.gameserver.network.clientpackets.RequestExOustFromMPCC();
				case 0x9 -> new org.l2jmobius.gameserver.network.clientpackets.RequestOustFromPartyRoom();
				case 0xA -> new org.l2jmobius.gameserver.network.clientpackets.RequestDismissPartyRoom();
				case 0xB -> new org.l2jmobius.gameserver.network.clientpackets.RequestWithdrawPartyRoom();
				case 0xC -> new org.l2jmobius.gameserver.network.clientpackets.RequestChangePartyLeader();
				case 0x1B -> new org.l2jmobius.gameserver.network.clientpackets.RequestDuelStart();
				case 0x2 -> new org.l2jmobius.gameserver.network.clientpackets.RequestProcureCropList();
				case 0x3 -> new org.l2jmobius.gameserver.network.clientpackets.RequestSetSeed();
				case 0x4 -> new org.l2jmobius.gameserver.network.clientpackets.RequestSetCrop();
				case 0x1C -> new org.l2jmobius.gameserver.network.clientpackets.RequestDuelAnswerStart();
				case 0x1E -> new P110ItemLink(); // RequestExRqItemLink: chat item link clicked.
				case 0x24 -> new org.l2jmobius.gameserver.network.clientpackets.RequestSaveInventoryOrder();
				case 0x25 -> new org.l2jmobius.gameserver.network.clientpackets.RequestExitPartyMatchingWaitingRoom();
				case 0x2D -> new org.l2jmobius.gameserver.network.clientpackets.RequestExMPCCShowPartyMembersInfo();
				case 0x2A -> new org.l2jmobius.gameserver.network.clientpackets.RequestCursedWeaponList();
				case 0x2B -> new org.l2jmobius.gameserver.network.clientpackets.RequestCursedWeaponLocation();
				case 0x3B -> new org.l2jmobius.gameserver.network.clientpackets.RequestAllAgitInfo();
				case 0x3D -> new org.l2jmobius.gameserver.network.clientpackets.RequestGetBossRecord();
				case 0x2F -> new org.l2jmobius.gameserver.network.clientpackets.RequestAskJoinPartyRoom();
				case 0x30 -> new org.l2jmobius.gameserver.network.clientpackets.AnswerJoinPartyRoom();
				case 0x39 -> new org.l2jmobius.gameserver.network.clientpackets.RequestAllCastleInfo();
				case 0x42 -> new org.l2jmobius.gameserver.network.clientpackets.RequestDuelSurrender();
				case 0x26, 0x27, 0x28, 0x3E, 0x3F, 0x40 -> P110AugmentationPackets.request(opcode);
				case 0x8E -> P110CrystallizePackets.estimate(); // RequestCrystallizeEstimate: preview window before 0x2F.
				case 0x8F -> P110CrystallizePackets.cancel(); // RequestCrystallizeItemCancel: preview closed.
				case 0xF4, 0xF5, 0xF6, 0xF7, 0xF8, 0xF9, 0xFA -> P110CombinePackets.request(opcode); // Combine window.
				case 0x108, 0x128 -> P110EnsoulPackets.request(opcode); // Rune windows: put in, take out.
				default -> P110ClanInput.extended(opcode);
			};
			if(packet!=null)
			{
				byte[] body=buffer.readBytes(buffer.remaining());
				body=P110AugmentationPackets.normalize(opcode, P110ClanInput.normalizeExtended(opcode,body));
				if (opcode==0x85) body=P110OlympiadPackets.refreshBody(body);
				if (opcode == 0x24)
				{
					if (body.length < Integer.BYTES) throw new IllegalArgumentException("Missing inventory order count");
					final int count = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).getInt();
					if (count < 0 || count > 125 || body.length != Integer.BYTES + count * 2 * Integer.BYTES)
						throw new IllegalArgumentException("Invalid inventory order count/length");
				}
				body = P110SkillEnchantPackets.normalize(opcode, body);
				if(opcode==0x0D)
				{
					try { body=P110AutoShots.normalize(body); }
					catch (IllegalArgumentException error)
					{
						client.rejectClassicProtocol("Malformed P110 autoshot: " + error.getMessage());
						return null;
					}
				}
				body = P110SmallWindowPackets.normalize(opcode, body);
				body = P110PartyInput.extended(opcode, body);
				body = P110ManorPackets.normalize(opcode, true, body);
				if(opcode==0x06 || opcode==0x08 || opcode==0x0C || opcode==0x1B || opcode==0x2F)P110LobbyInput.readString(readable(body));
				return new Dispatch(state,packet,body);
			}
		}
		recordUnsupported(0x10000 | opcode, buffer.remaining());
		buffer.readBytes(buffer.remaining());
		return null;
	}

	/** The donor accepts both command and admin_command; native dispatch adds its own prefix. */
	private static byte[] normalizeAdmin(int opcode, byte[] body)
	{
		if (opcode != 0x74) return body;
		final ReadableBuffer input = readable(body);
		String command = P110LobbyInput.readString(input).trim();
		requireEmpty(input);
		if (command.startsWith("admin_")) command = command.substring(6);
		return (command + '\0').getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
	}

	/** P110 crest requests add the owner id (and for alliances the server id) after the crest id. */
	private static byte[] normalizeCrest(int opcode, ConnectionState state, byte[] body)
	{
		if (state != ConnectionState.IN_GAME) return body;
		if (opcode == 0x67)
		{
			if (body.length != 8) throw new IllegalArgumentException("Invalid pledge crest request");
			return java.util.Arrays.copyOf(body, 4); // Clan id is client metadata; the crest id selects the data.
		}
		if (opcode == 0x92)
		{
			if (body.length != 12) throw new IllegalArgumentException("Invalid alliance crest request");
			return java.util.Arrays.copyOf(body, 4); // Alliance and server ids are client metadata.
		}
		return body;
	}

	/** P110 adds a tutorial window DWORD to links and an index BYTE to question-mark clicks. */
	private static byte[] normalizeTutorial(int opcode, byte[] body)
	{
		if (opcode == 0x85)
		{
			if (body.length < 6) throw new IllegalArgumentException("Incomplete tutorial link");
			final ReadableBuffer input = readable(body);
			input.readInt(); // Window selector is client metadata, not a command or authority.
			final String link = P110LobbyInput.readString(input);
			requireEmpty(input);
			return (link + '\0').getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
		}
		if (opcode == 0x87)
		{
			if (body.length != 5) throw new IllegalArgumentException("Invalid tutorial mark");
			return java.util.Arrays.copyOfRange(body, 1, 5);
		}
		return body;
	}

	private static void validateStrings(int opcode, ConnectionState state, byte[] body)
	{
		if ((state == ConnectionState.IN_GAME) && (opcode == 0x24))
		{
			final ReadableBuffer input = readable(body);
			for (int i = 0; i < 6; i++)
			{
				P110LobbyInput.readString(input);
			}
			requireEmpty(input);
			return;
		}
		if (((state == ConnectionState.AUTHENTICATED) && (opcode == 0x0C)) || ((state == ConnectionState.IN_GAME) && ((opcode == 0x22) || (opcode == 0x23) || (opcode == 0x49) || (opcode == 0x74) || (opcode == 0x85) || (opcode == 0x86) || (opcode == 0x42) || (opcode == 0x45) || (opcode == 0x97) || (opcode == 0x9D) || (opcode == 0xBA))))
		{
			final ReadableBuffer buffer = readable(body);
			P110LobbyInput.readString(buffer);
			if ((opcode == 0x49) && (buffer.readInt() == ChatType.WHISPER.getClientId()))
			{
				P110LobbyInput.readString(buffer);
			}
		}
	}

	private static void requireEmpty(ReadableBuffer buffer)
	{
		if (buffer.remaining() != 0)
		{
			throw new IllegalArgumentException("Unexpected P110 fields");
		}
	}

	private static ReadableBuffer readable(byte[] body)
	{
		return ReadableBuffer.of(ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN));
	}

	private static final class Dispatch extends ClientPacket
	{
		private final ConnectionState _state;
		private final Runnable _run;
		private final ClientPacket _nativePacket;
		private final byte[] _body;
		private final boolean _bootstrap;
		private final long _queuedAt = System.nanoTime();

		private Dispatch(ConnectionState state, Runnable run, boolean bootstrap)
		{
			_state = state;
			_run = run;
			_nativePacket = null;
			_body = null;
			_bootstrap = bootstrap;
		}

		private Dispatch(ConnectionState state, ClientPacket packet, byte[] body)
		{
			_state = state;
			_run = packet;
			_nativePacket = packet;
			_body = body;
			_bootstrap = false;
		}

		@Override
		public boolean read()
		{
			if (_nativePacket == null)
			{
				return true;
			}
			final ReadableBuffer body = readable(_body);
			_nativePacket.init(getClient(), body);
			final boolean decoded = _nativePacket.read();
			if (decoded && (_nativePacket instanceof ValidatePosition) && (body.remaining() > 0))
			{
				// The matched donor reads XYZ, heading and vehicle and ignores any remaining
				// client position metadata. Keep native movement validation on those fields.
				java.util.logging.Logger.getLogger(P110ClientPackets.class.getName()).fine("P110 ValidatePosition trailing metadata bytes="+body.remaining());
				body.readBytes(body.remaining());
			}
			if (decoded && (body.remaining() == 0))
			{
				return true;
			}
			getClient().rejectClassicProtocol("Malformed P110 " + _nativePacket.getClass().getSimpleName());
			return false;
		}

		@Override
		protected void readImpl()
		{
		}

		@Override
		protected void runImpl()
		{
			final GameClient client = getClient();
			if (_state == ConnectionState.IN_GAME)
			{
				runInState(client);
			}
			else
			{
				synchronized (client)
				{
					runInState(client);
				}
			}
		}

		private void runInState(GameClient client)
		{
			if ((client.getConnectionState() == _state) && client.isConnected() && !client.isDetached() && !client.isClassicProtocolRejected() && (_bootstrap || client.isProtocolOk()))
			{
				long start=System.nanoTime();long queuedMs=(start-_queuedAt)/1000000;
				try {
                    if (_nativePacket instanceof org.l2jmobius.gameserver.network.clientpackets.RequestPrivateStoreSell
                        && !P110StoreSelection.live(client, _body))
                    {
                        client.sendPacket(org.l2jmobius.gameserver.network.serverpackets.ActionFailed.STATIC_PACKET);
                        return;
                    }
                    _run.run();
                    if ((_nativePacket instanceof Appearing) && (client.getPlayer() != null)) {
                        var player=client.getPlayer();
                        java.util.logging.Logger.getLogger(P110ClientPackets.class.getName()).info("P110 teleport acknowledgement: object="+player.getObjectId()+" teleporting="+player.isTeleporting()+" location="+player.getX()+","+player.getY()+","+player.getZ());
                    }
                }
				finally {long elapsed=(System.nanoTime()-start)/1000000;if(elapsed>=100 || queuedMs>=100)java.util.logging.Logger.getLogger(P110ClientPackets.class.getName()).warning("P110 handler timing: "+(_nativePacket==null?"bootstrap/lobby":_nativePacket.getClass().getSimpleName())+" queue="+queuedMs+"ms run="+elapsed+"ms");}
			}
		}
	}
}
