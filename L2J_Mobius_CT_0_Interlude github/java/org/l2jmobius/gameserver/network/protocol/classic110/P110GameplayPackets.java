package org.l2jmobius.gameserver.network.protocol.classic110;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.creature.Hit;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Recipient codecs for native Living World outgoing packets. */
public final class P110GameplayPackets
{
	private P110GameplayPackets()
	{
	}

	/** P110 carries quest items in a separate inventory frame. */
	public static P110ServerPacket questInventory(ItemList packet)
	{
		return P110ItemPackets.questList(packet);
	}

	private static void crest(WritableBuffer buffer, int opcode, int crestId, byte[] data)
	{
		buffer.writeByte(opcode);
		buffer.writeInt(org.l2jmobius.gameserver.config.ServerConfig.SERVER_ID);
		buffer.writeInt(crestId);
		if (data != null)
		{
			buffer.writeInt(data.length);
			buffer.writeBytes(data);
		}
		else
		{
			buffer.writeInt(0);
		}
	}

	public static boolean write(ServerPacket packet, GameClient client, WritableBuffer buffer) throws Exception
	{
		if (P110AugmentationPackets.write(packet, client, buffer)) return true;
		if (P110ClanPackets.write(packet, client, buffer)) return true;
		if (P110PetPackets.write(packet, client, buffer)) return true;
		if (P110PCCafePackets.write(packet, client, buffer)) return true;
		if (P110LearnSkillPackets.write(packet, client, buffer)) return true;
		switch (packet)
		{
			case CharSelectionInfo selection -> P110LobbyPackets.selection(selection, buffer);
			case CharSelected selected -> P110LobbyPackets.selected(selected, buffer);
			case SSQStatus status -> P110SmallWindowPackets.ssqStatus(status, client, buffer);
			case MonRaceInfo race -> P110SmallWindowPackets.monRace(race, buffer);
			case NetPing ping -> P110SmallWindowPackets.netPing(ping, buffer);
			case ExGetBossRecord record -> P110SmallWindowPackets.bossRecord(record, buffer);
			case ShowTownMap map -> P110SmallWindowPackets.townMap(map, buffer);
			case Dice dice -> P110SmallWindowPackets.dice(dice, buffer);
			case ShowCalculator calculator -> P110SmallWindowPackets.calculator(calculator, buffer);
			case ExMailArrived ignored -> P110SmallWindowPackets.mailArrived(buffer);
			case ExCursedWeaponList list -> P110SmallWindowPackets.cursedList(list, buffer);
			case ExCursedWeaponLocation location -> P110SmallWindowPackets.cursedLocation(location, buffer);
			case ExShowAgitInfo agit -> P110SmallWindowPackets.agitInfo(agit, buffer);
			case NewCharacterSuccess templates -> P110LobbyPackets.newCharacter(templates, buffer);
			case LoginFail fail ->
			{
				buffer.writeByte(0x0A);
				buffer.writeInt(0);
				buffer.writeInt(intValue(fail, "_reason"));
			}
			// P110 crest replies carry the server id before the crest id (Classic 2.5 layout).
			// P110 manor list carries only the castle ids (Classic 2.5 layout), not the names.
			case ExSendManorList ignored ->
			{
				final java.util.List<org.l2jmobius.gameserver.model.siege.Castle> castles = new java.util.ArrayList<>(org.l2jmobius.gameserver.managers.CastleManager.getInstance().getCastles());
				castles.sort(java.util.Comparator.comparingInt(org.l2jmobius.gameserver.model.siege.Castle::getResidenceId));
				opcode(buffer, 0xFE22);
				buffer.writeInt(castles.size());
				for (org.l2jmobius.gameserver.model.siege.Castle castle : castles)
				{
					buffer.writeInt(castle.getResidenceId());
				}
			}
			case PledgeCrest crest -> crest(buffer, 0x6A, intValue(crest, "_crestId"), (byte[]) value(crest, "_data"));
			case AllyCrest crest -> crest(buffer, 0xAF, intValue(crest, "_crestId"), (byte[]) value(crest, "_data"));
			case ActionFailed ignored ->
			{
				buffer.writeByte(0x1F);
				buffer.writeInt(0); // The native core has one casting bar.
			}
			case DeleteObject deleted ->
			{
				buffer.writeByte(0x08);
				buffer.writeInt(deleted.getObjectId());
				buffer.writeByte(0);
			}
			case org.l2jmobius.gameserver.fermata.companion.wire.FlyToLocation fly -> fly.writeClassic(buffer);
			case ValidateLocation location ->
			{
				final Location loc = (Location) value(location, "_loc");
				final int objectId = intValue(location, "_objectId");
				final boolean self = (client != null) && (client.getPlayer() != null) && (client.getPlayer().getObjectId() == objectId);
				buffer.writeByte(0x79);
				buffer.writeInt(objectId);
				buffer.writeInt(loc.getX());
				buffer.writeInt(loc.getY());
				// +16 only corrects the recipient's own character; every other object's Z is written plain, as in its NpcInfo/CharInfo (Zaken writes plain Z), so a targeted NPC no longer jumps between two heights.
				buffer.writeInt(self ? loc.getZ() + 16 : loc.getZ());
				buffer.writeInt(loc.getHeading());
				buffer.writeByte(1);
			}
			case TeleportToLocation ignored -> withTrailingZero(packet, client, buffer, 0x22);
			case VehicleInfo ignored -> P110VehiclePackets.write(packet, client, buffer);
			case VehicleDeparture ignored -> P110VehiclePackets.write(packet, client, buffer);
			case VehicleStarted ignored -> P110VehiclePackets.write(packet, client, buffer);
			case GetOnVehicle ignored -> P110VehiclePackets.write(packet, client, buffer);
			case GetOffVehicle ignored -> P110VehiclePackets.write(packet, client, buffer);
			case MoveToLocationInVehicle ignored -> P110VehiclePackets.write(packet, client, buffer);
			case StopMoveInVehicle ignored -> P110VehiclePackets.write(packet, client, buffer);
			case ServerObjectInfo ignored -> P110VehiclePackets.write(packet, client, buffer);
			case SocialAction action ->
			{
				buffer.writeByte(0x27);
				buffer.writeInt(intValue(action, "_objectId"));
				final int id = intValue(action, "_actionId");
				buffer.writeInt(((id == SocialAction.LEVEL_UP) && !action.isEmote()) ? 2122 : id); // Shyness is emote 15 too: only the real level up becomes Classic's level up effect
				buffer.writeInt(0);
			}
			case NpcHtmlMessage ignored -> withTrailingZero(packet, client, buffer, 0x19);
			case SiegeInfo info -> P110CastlePackets.info(info, buffer);
			case SiegeAttackerList list -> P110CastlePackets.attackers(list, buffer);
			case SiegeDefenderList list -> P110CastlePackets.defenders(list, buffer);
			case ObservationEnter enter -> P110CastlePackets.observeEnter(enter, buffer);
			case ObservationExit exit -> P110CastlePackets.observeExit(exit, buffer);
			case JoinParty ignored -> withTrailingZero(packet, client, buffer, 0x3A);
			case MyTargetSelected ignored -> withLeadingInt(packet, client, buffer, 0xB9, 1);
			case MagicSkillLaunched ignored -> withLeadingInt(packet, client, buffer, 0x54, 0);
			case TutorialShowHtml ignored -> withLeadingInt(packet, client, buffer, 0xA6, 1);
			case TutorialShowQuestionMark mark ->
			{
				buffer.writeByte(0xA7);
				buffer.writeByte(0);
				buffer.writeInt(intValue(mark, "_markId"));
			}
			case StopRotation rotation ->
			{
				buffer.writeByte(0x61);
				buffer.writeInt(intValue(rotation, "_objectId"));
				buffer.writeInt(intValue(rotation, "_degree"));
				buffer.writeInt(intValue(rotation, "_speed"));
				buffer.writeInt(0);
			}
			case ExShowQuestMark mark ->
			{
				opcode(buffer, 0xFE21);
				buffer.writeInt(intValue(mark, "_questId"));
				buffer.writeInt(intValue(mark, "_questCondition"));
			}
			case StaticObjectInfo object ->
			{
				buffer.writeByte(0x9F);
				buffer.writeInt(intValue(object, "_staticObjectId"));
				buffer.writeInt(intValue(object, "_objectId"));
				buffer.writeInt(intValue(object, "_type"));
				buffer.writeInt(boolValue(object, "_isTargetable"));
				buffer.writeInt(intValue(object, "_meshIndex"));
				buffer.writeInt(boolValue(object, "_isClosed"));
				buffer.writeInt(boolValue(object, "_isEnemy"));
				buffer.writeInt(intValue(object, "_currentHp"));
				buffer.writeInt(intValue(object, "_maxHp"));
				buffer.writeInt(boolValue(object, "_showHp"));
				buffer.writeInt(intValue(object, "_damageGrade"));
			}
			case DoorInfo door ->
			{
				final ByteBuffer data = nativeData(door, client);
				buffer.writeByte(0x4C);
				buffer.writeInt(data.getInt());
				buffer.writeInt(data.getInt());
			}
			case DoorStatusUpdate door ->
			{
				final ByteBuffer data = nativeData(door, client);
				buffer.writeByte(0x4D);
				append(buffer, data, 5 * Integer.BYTES);
				final int maxHp = data.getInt();
				buffer.writeInt(data.getInt());
				buffer.writeInt(maxHp);
			}
			case SetupGauge ignored -> withLeadingInt(packet, client, buffer, 0x6B,
				client.getPlayer() != null ? client.getPlayer().getObjectId() : 0);
			case Attack attack -> attack(attack, buffer);
			case MagicSkillUse skill -> magicSkillUse(skill, buffer);
			case ExShowSeedInfo ignored -> P110ManorPackets.write(packet, client, buffer);
			case ExShowCropInfo ignored -> P110ManorPackets.write(packet, client, buffer);
			case ExShowManorDefaultInfo ignored -> P110ManorPackets.write(packet, client, buffer);
			case ExShowSeedSetting ignored -> P110ManorPackets.write(packet, client, buffer);
			case ExShowCropSetting ignored -> P110ManorPackets.write(packet, client, buffer);
			case ExShowSellCropList ignored -> P110ManorPackets.write(packet, client, buffer);
			case ExShowProcureCropDetail ignored -> P110ManorPackets.write(packet, client, buffer);
			case BuyListSeed ignored -> P110ManorPackets.write(packet, client, buffer);
			case SellListProcure ignored -> P110ManorPackets.write(packet, client, buffer);
			case CreatureSay say -> creatureSay(say, client, buffer);
			case NpcSay say -> npcSay(say, buffer);
			case SystemMessage message -> { if (!P110OlympiadPackets.systemMessage(message, client, buffer)) systemMessage(message, client, buffer); }
			case ConfirmDlg dialog -> P110DialogPackets.write(dialog, buffer);
			case Earthquake effect -> P110EffectPackets.write(effect, buffer);
			case SpecialCamera effect -> P110EffectPackets.write(effect, buffer);
			case ExUseSharedGroupItem effect -> P110EffectPackets.write(effect, buffer);
			case ExFishingStart effect -> P110EffectPackets.write(effect, buffer);
			case ExFishingEnd effect -> P110EffectPackets.write(effect, buffer);
			case ExShowScreenMessage message -> screenMessage(message, client, buffer);
			case ShortBuffStatusUpdate effect ->
			{
				buffer.writeByte(0xFA);
				buffer.writeInt(intValue(effect, "_skillId"));
				buffer.writeShort(P110EnchantedSkillPackets.level(intValue(effect, "_skillId"), intValue(effect, "_skillLevel")));
				buffer.writeShort(P110EnchantedSkillPackets.sub(intValue(effect, "_skillLevel")));
				buffer.writeInt(intValue(effect, "_duration"));
			}
			case MultiSellList list -> P110MultisellPackets.list(list, buffer);
			case ItemList list -> P110ItemPackets.list(list, buffer);
			case InventoryUpdate update -> P110ItemPackets.update(update, buffer);
			case SpawnItem spawn -> P110ItemPackets.ground(spawn, false, buffer);
			case DropItem drop -> P110ItemPackets.ground(drop, true, buffer);
			case BuyList list -> P110ItemPackets.buy(list, client, buffer);
			case SellList list -> P110ItemPackets.sell(list, client, buffer);
			case ExEnchantSkillList list -> P110SkillEnchantPackets.list(list, client, buffer);
			case ExEnchantSkillInfo info -> P110SkillEnchantPackets.info(info, client, buffer);
			case PrivateStoreManageListSell list -> P110ItemPackets.manageSell(list, buffer);
			case PrivateStoreManageListBuy list -> P110ItemPackets.manageBuy(list, buffer);
			case PrivateStoreListSell list -> P110ItemPackets.privateSell(list, buffer);
			case PrivateStoreListBuy list -> P110ItemPackets.privateBuy(list, buffer);
			case FakePlayerStoreListSell list -> P110ItemPackets.fakeSell(list, buffer);
			case FakePlayerStoreListBuy list -> P110ItemPackets.fakeBuy(list, buffer);
			default ->
			{
				return P110EnchantPackets.write(packet, client, buffer) || P110OlympiadPackets.write(packet, client, buffer) || P110GmPackets.write(packet, client, buffer) || P110HennaPackets.write(packet, client, buffer) || P110WarehousePackets.write(packet, client, buffer) || P110MapPackets.write(packet, client, buffer) || P110PartyPackets.write(packet, client, buffer) || P110RecipePackets.write(packet, client, buffer) || P110TradePackets.write(packet, client, buffer) || P110WorldPackets.write(packet, client, buffer) || copyVerified(packet, client, buffer);
			}
		}
		return true;
	}

	/** Layouts compared field by field against the donor. Native opcode bytes are always removed. */
	private static boolean copyVerified(ServerPacket packet, GameClient client, WritableBuffer buffer) throws Exception
	{
		final int opcode = switch (packet)
		{
			case L2FriendSay ignored -> 0x78; // D reserved, S receiver, S sender, S message.
			case NicknameChanged ignored -> 0xCC; // D object, S title.
			case ExRedSky ignored -> 0xFE42; // D duration.
			case LeaveWorld ignored -> 0x84; // Empty LOG_OUT_OK, closes the client cleanly.
			case PartyMemberPosition ignored -> 0xBA; // Count and object-ID/XYZ rows identical to donor.
			case ExOpenMPCC ignored -> 0xFE12; // Verified matching donor body.
			case ExCloseMPCC ignored -> 0xFE13; // Verified matching donor body.
			case ExMultiPartyCommandChannelInfo ignored -> 0xFE31; // Verified matching donor body.
			case ExMPCCShowPartyMemberInfo ignored -> 0xFE4C; // Verified matching donor body.
			case ExDuelAskStart ignored -> 0xFE4D; // Verified matching donor body.
			case ExDuelReady ignored -> 0xFE4E; // Verified matching donor body.
			case ExDuelStart ignored -> 0xFE4F; // Verified matching donor body.
			case ExDuelEnd ignored -> 0xFE50; // Verified matching donor body.
			case ExDuelUpdateUserInfo ignored -> 0xFE51; // Verified matching donor body.
			case PartyMatchDetail ignored -> 0x9D; // Verified matching donor body.
			case ExPartyRoomMember ignored -> 0xFE08; // Verified matching donor body.
			case ExClosePartyRoom ignored -> 0xFE09; // Verified matching donor body.
			case ExManagePartyRoomMember ignored -> 0xFE0A; // Verified matching donor body.
			case Ride ignored -> 0x8C; // Verified matching donor body.
			case ChairSit ignored -> 0xED; // Verified matching donor body.
			case CharCreateOk ignored -> 0x0F; // D success flag
			case CharCreateFail ignored -> 0x10; // D reason
			case CharDeleteSuccess ignored -> 0x1D; // empty
			case CharDeleteFail ignored -> 0x1E; // D reason
			case MoveToLocation ignored -> 0x2F; // D object, DDD destination, DDD origin
			case MoveToPawn ignored -> 0x72; // D object, D target, D offset, DDD origin, DDD destination
			case StopMove ignored -> 0x47; // D object, DDD location, D heading
			case ChangeMoveType ignored -> 0x28; // D object, D running, D reserved
			case ChangeWaitType ignored -> 0x29; // D object, D state, DDD location
			case AutoAttackStart ignored -> 0x25; // D target
			case AutoAttackStop ignored -> 0x26; // D target
			case MagicSkillCanceled ignored -> 0x49; // D object
			case TargetSelected ignored -> 0x23; // D object, D target, DDD location, D reserved
			case TargetUnselected ignored -> 0x24; // D object, DDD location, D reserved
			case Revive ignored -> 0x01; // D object
			case GetItem ignored -> 0x17; // D actor, D item, DDD location
			case AskJoinParty ignored -> 0x39; // S inviter, D distribution
			case PartySmallWindowDelete ignored -> 0x51; // D object, S name
			case PartySmallWindowDeleteAll ignored -> 0x50; // empty
			case PrivateStoreMsgSell ignored -> 0xA2; // D seller, S text
			case PrivateStoreMsgBuy ignored -> 0xBF; // D buyer, S text
			case RecipeShopMsg ignored -> 0xE1; // D crafter, S text
			case ServerClose ignored -> 0x20; // empty
			case StartRotation ignored -> 0x7A; // D object, D degree, D side, D speed.
			case RestartResponse ignored -> 0x71; // D result
			case PlaySound ignored -> 0x9E; // D, S filename, six D
			case TutorialEnableClientEvent ignored -> 0xA8; // D event
			case TutorialCloseHtml ignored -> 0xA9; // empty
			case ShowBoard ignored -> 0x7B; // Native visibility, navigation and content fields match P110.
			case ExShowQuestInfo ignored -> 0xFE20; // Empty donor body.
			case OnEventTrigger ignored -> 0xCF; // D emitter, B enabled; identical donor body.
			case ShowMiniMap ignored -> 0xA3; // D map ID, B Seven Signs period; identical donor body.
			case RadarControl ignored -> 0xF1; // D show, D type, DDD position; identical donor body.
			case ExRegenMax ignored -> 0xFE01; // D enabled, D duration, D interval, F amount; matches native.
			case ExSetCompassZoneCode ignored -> 0xFE33; // D zone flags
			default -> -1;
		};
		if (opcode < 0)
		{
			return false;
		}
		copy(packet, client, buffer, opcode);
		return true;
	}

	static void opcode(WritableBuffer buffer, int opcode)
	{
		if (opcode > 0xFF)
		{
			buffer.writeByte(0xFE);
			buffer.writeShort(opcode & 0xFF);
		}
		else
		{
			buffer.writeByte(opcode);
		}
	}

	static ByteBuffer nativeData(ServerPacket packet, GameClient client) throws Exception
	{
		final byte[] data = P110Support.legacyBody(packet, client);
		final ByteBuffer result = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
		result.position(Byte.toUnsignedInt(result.get()) == 0xFE ? 3 : 1);
		return result;
	}

	static void append(WritableBuffer destination, ByteBuffer data, int length)
	{
		final byte[] bytes = new byte[length];
		data.get(bytes);
		destination.writeBytes(bytes);
	}

	static void copy(ServerPacket packet, GameClient client, WritableBuffer buffer, int opcode) throws Exception
	{
		opcode(buffer, opcode);
		final ByteBuffer data = nativeData(packet, client);
		append(buffer, data, data.remaining());
	}

	private static void withLeadingInt(ServerPacket packet, GameClient client, WritableBuffer buffer, int opcode, int leading) throws Exception
	{
		opcode(buffer, opcode);
		buffer.writeInt(leading);
		final ByteBuffer data = nativeData(packet, client);
		append(buffer, data, data.remaining());
	}

	private static void withTrailingZero(ServerPacket packet, GameClient client, WritableBuffer buffer, int opcode) throws Exception
	{
		copy(packet, client, buffer, opcode);
		buffer.writeInt(0);
	}

	@SuppressWarnings("unchecked")
	private static void attack(Attack packet, WritableBuffer buffer) throws Exception
	{
		final List<Hit> hits = (List<Hit>) value(packet, "_hits");
		final Hit first = hits.getFirst();
		final int grade = intValue(packet, "_ssGrade");
		buffer.writeByte(0x33);
		buffer.writeInt(intValue(packet, "_attackerObjId"));
		buffer.writeInt(first.getTargetId());
		buffer.writeInt(0); // CT0 has no ruby/sapphire soulshot visual substitution.
		writeHit(first, grade, buffer);
		writeLocation((Location) value(packet, "_attackerLoc"), buffer);
		buffer.writeShort(hits.size() - 1);
		for (int index = 1; index < hits.size(); index++)
		{
			final Hit hit = hits.get(index);
			buffer.writeInt(hit.getTargetId());
			writeHit(hit, grade, buffer);
		}
		writeLocation((Location) value(packet, "_targetLoc"), buffer);
	}

	private static void writeHit(Hit hit, int grade, WritableBuffer buffer)
	{
		final int nativeFlags = hit.getFlags();
		final int flags = (nativeFlags & 0x80) != 0 ? 1 : ((nativeFlags & 0x40) >>> 5) | ((nativeFlags & 0x20) >>> 3) | ((nativeFlags & 0x10) >>> 1);
		buffer.writeInt(hit.getDamage());
		buffer.writeInt(flags);
		buffer.writeInt(grade);
	}

	private static void writeLocation(Location location, WritableBuffer buffer)
	{
		buffer.writeInt(location.getX());
		buffer.writeInt(location.getY());
		buffer.writeInt(location.getZ());
	}

	private static void magicSkillUse(MagicSkillUse packet, WritableBuffer buffer) throws Exception
	{
		final Creature caster = (Creature) value(packet, "_creature");
		final Creature target = (Creature) value(packet, "_target");
		buffer.writeByte(0x48);
		buffer.writeInt(0); // Default casting bar.
		buffer.writeInt(caster.getObjectId());
		buffer.writeInt(target.getObjectId());
		buffer.writeInt(intValue(packet, "_skillId"));
		buffer.writeInt(P110EnchantedSkillPackets.level(intValue(packet, "_skillId"), intValue(packet, "_skillLevel"))); // Classic has no sub level field here.
		buffer.writeInt(intValue(packet, "_hitTime"));
		buffer.writeInt(-1); // Classic sentinel: this cast does not share another skill's reuse.
		buffer.writeInt(intValue(packet, "_reuseDelay"));
		buffer.writeInt(caster.getX());
		buffer.writeInt(caster.getY());
		buffer.writeInt(caster.getZ());
		buffer.writeShort(0); // CT0 targets actors rather than ground locations.
		buffer.writeShort(0);
		buffer.writeInt(target.getX());
		buffer.writeInt(target.getY());
		buffer.writeInt(target.getZ());
		buffer.writeInt(0);
		buffer.writeInt(0);
	}

	private static int chatId(ChatType type)
	{
		return switch (type)
		{
			case NPC_GENERAL -> 22;
			case NPC_SHOUT -> 23;
			default -> type.getClientId();
		};
	}

	@SuppressWarnings("unchecked")
	private static void creatureSay(CreatureSay packet, GameClient client, WritableBuffer buffer) throws Exception
	{
		final Creature sender = (Creature) value(packet, "_sender");
		final ChatType type = (ChatType) value(packet, "_chatType");
		final String senderName = (String) value(packet, "_senderName");
		final String text = (String) value(packet, "_text");
		buffer.writeByte(0x4A);
		buffer.writeInt(sender == null ? 0 : sender.getObjectId());
		buffer.writeInt(chatId(type));
		if (senderName != null)
		{
			buffer.writeString(senderName);
		}
		else
		{
			buffer.writeInt(intValue(packet, "_charId"));
		}
		buffer.writeInt(text != null ? -1 : intValue(packet, "_messageId"));
		if (text != null)
		{
			buffer.writeString(text);
			if ((sender != null) && (sender.isPlayer() || sender.isFakePlayer()) && (type == ChatType.WHISPER))
			{
				final Player player = sender.asPlayer();
				final Player receiver = client.getPlayer();
				int mask = ((player != null) && player.isGM()) ? 0x10 : 0;
				if ((player != null) && (receiver != null))
				{
					mask |= receiver.getFriendList().contains(player.getObjectId()) ? 1 : 0;
					mask |= (receiver.getClanId() > 0) && (receiver.getClanId() == player.getClanId()) ? 2 : 0;
					mask |= (receiver.getAllyId() > 0) && (receiver.getAllyId() == player.getAllyId()) ? 8 : 0;
				}
				buffer.writeByte(mask);
				if ((mask & 0x10) == 0)
				{
					buffer.writeByte(sender.getLevel());
				}
			}
		}
		else
		{
			final List<String> parameters = (List<String>) value(packet, "_parameters");
			if (parameters != null)
			{
				parameters.forEach(buffer::writeString);
			}
		}
	}

	private static void npcSay(NpcSay packet, WritableBuffer buffer) throws Exception
	{
		buffer.writeByte(0x30);
		buffer.writeInt(intValue(packet, "_objectId"));
		buffer.writeInt(chatId((ChatType) value(packet, "_textType")));
		buffer.writeInt(intValue(packet, "_npcId"));
		buffer.writeInt(-1);
		buffer.writeString((String) value(packet, "_text"));
	}

	private static void systemMessage(SystemMessage packet, GameClient client, WritableBuffer buffer) throws Exception
	{
		final ByteBuffer data = nativeData(packet, client);
		buffer.writeByte(0x62);
		buffer.writeShort(data.getInt());
		final int count = data.getInt();
		buffer.writeByte(count);
		for (int index = 0; index < count; index++)
		{
			final int type = data.getInt();
			buffer.writeByte(type);
			switch (type)
			{
				case SystemMessage.TYPE_TEXT, SystemMessage.TYPE_PLAYER_NAME ->
				{
					char character;
					do
					{
						character = data.getChar();
						buffer.writeChar(character);
					}
					while (character != 0);
				}
				case SystemMessage.TYPE_ELEMENT_NAME -> buffer.writeByte(data.getInt());
				case SystemMessage.TYPE_CASTLE_NAME, SystemMessage.TYPE_INSTANCE_NAME, SystemMessage.TYPE_SYSTEM_STRING -> buffer.writeShort(data.getInt());
				case SystemMessage.TYPE_INT_NUMBER, SystemMessage.TYPE_NPC_NAME, SystemMessage.TYPE_ITEM_NAME, SystemMessage.TYPE_DOOR_NAME -> buffer.writeInt(data.getInt());
				case SystemMessage.TYPE_LONG_NUMBER -> buffer.writeLong(data.getLong());
				case SystemMessage.TYPE_SKILL_NAME ->
				{
					buffer.writeInt(data.getInt());
					buffer.writeShort(data.getInt());
					buffer.writeShort(0);
				}
				case SystemMessage.TYPE_ZONE_NAME -> append(buffer, data, 3 * Integer.BYTES);
				default -> throw new IllegalArgumentException("Unknown CT0 system message parameter " + type);
			}
		}
		if (data.hasRemaining())
		{
			throw new IllegalArgumentException("Unexpected CT0 system message data");
		}
	}

	@SuppressWarnings("unchecked")
	private static void screenMessage(ExShowScreenMessage packet, GameClient client, WritableBuffer buffer) throws Exception
	{
		final ByteBuffer data = nativeData(packet, client);
		buffer.writeByte(0xFE);
		buffer.writeShort(0x39);
		final int systemMessageId = data.getInt(data.position() + Integer.BYTES);
		append(buffer, data, 10 * Integer.BYTES);
		buffer.writeInt(-1);
		if (systemMessageId == -1)
		{
			// The native localized path has already written the NPC string sentinel.
			if ((data.remaining() >= Integer.BYTES) && (data.getInt(data.position()) == -1))
			{
				data.getInt();
			}
			final int start = data.position();
			while (data.getChar() != 0)
			{
				// Find the end of the native text, which may be repeated in the CT0 packet.
			}
			final int length = data.position() - start;
			data.position(start);
			append(buffer, data, length);
		}
		else
		{
			// The donor uses the NPC string sentinel to select the text branch, including for localized IDs.
			buffer.writeString((String) value(packet, "_text"));
		}
	}
}
