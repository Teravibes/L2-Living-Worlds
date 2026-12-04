package org.l2jmobius.gameserver.network.protocol.classic110;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.item.holders.ItemInfo;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.*;

/** Classic P110 owner-side pet and servitor packets, and the pet requests that carry 64-bit counts. */
public final class P110PetPackets
{
	private static final int PET_USE_ITEM = 0x94;
	private static final int GIVE_ITEM_TO_PET = 0x95;
	private static final int GET_ITEM_FROM_PET = 0x2C;
	private static final int CHANGE_PET_NAME = 0x93;
	private static final int PET_GET_ITEM = 0x98;

	private P110PetPackets()
	{
	}

	@SuppressWarnings("unchecked")
	public static boolean write(ServerPacket packet, GameClient client, WritableBuffer b) throws Exception
	{
		switch (packet)
		{
			case PetInfo info -> info(info, b);
			case PetStatusUpdate update -> status(update, b);
			case PetStatusShow show ->
			{
				final int type = intValue(show, "_summonType");
				final Player owner = client.getPlayer();
				final Summon summon = owner == null ? null : owner.getSummon();
				b.writeByte(0xB1);
				b.writeInt(type);
				// The native packet carries only the type; the owner's single summon supplies the object id.
				b.writeInt(summon != null && summon.getSummonType() == type ? summon.getObjectId() : 0);
			}
			case PetItemList list ->
			{
				final List<Item> items = List.copyOf((Collection<Item>) value(list, "_items"));
				b.writeByte(0xB3);
				b.writeShort(items.size());
				for (Item item : items)
				{
					P110ItemPackets.writeItem(new ItemInfo(item), b);
				}
			}
			case PetInventoryUpdate update ->
			{
				final Map<Integer, ItemInfo> entries = update.getItemEntries();
				final List<ItemInfo> items;
				synchronized (entries)
				{
					items = new ArrayList<>(entries.values());
				}
				b.writeByte(0xB4);
				b.writeShort(items.size());
				for (ItemInfo item : items)
				{
					b.writeShort(item.getChange());
					P110ItemPackets.writeItem(item, b);
				}
			}
			case PetDelete delete ->
			{
				b.writeByte(0xB7);
				b.writeInt(intValue(delete, "_petType"));
				b.writeInt(intValue(delete, "_petObjId"));
			}
			case SetSummonRemainTime time ->
			{
				b.writeByte(0xD1);
				b.writeInt(intValue(time, "_maxTime"));
				b.writeInt(intValue(time, "_remainingTime"));
			}
			default ->
			{
				return false;
			}
		}
		return true;
	}

	private static void info(PetInfo p, WritableBuffer b) throws Exception
	{
		final Summon s = (Summon) value(p, "_summon");
		final long exp = s.getStat().getExp();
		int status = 0x02; // Chat is always possible.
		if (s.isRunning())
		{
			status |= 0x04;
		}
		if (s.isInCombat())
		{
			status |= 0x08;
		}
		if (s.isDead())
		{
			status |= 0x10;
		}
		if (s.isMountable())
		{
			status |= 0x20;
		}
		b.writeByte(0xB2);
		b.writeByte(s.getSummonType());
		b.writeInt(s.getObjectId());
		b.writeInt(s.getTemplate().getDisplayId() + 1000000);
		b.writeInt(intValue(p, "_x"));
		b.writeInt(intValue(p, "_y"));
		b.writeInt(intValue(p, "_z"));
		b.writeInt(intValue(p, "_heading"));
		b.writeInt(intValue(p, "_mAtkSpd"));
		b.writeInt(intValue(p, "_pAtkSpd"));
		b.writeShort(intValue(p, "_runSpd"));
		b.writeShort(intValue(p, "_walkSpd"));
		b.writeShort(intValue(p, "_swimRunSpd"));
		b.writeShort(intValue(p, "_swimWalkSpd"));
		b.writeShort(0); // Classic carries a second, unused fly speed pair before the real one.
		b.writeShort(0);
		b.writeShort(intValue(p, "_flyRunSpd"));
		b.writeShort(intValue(p, "_flyWalkSpd"));
		b.writeDouble(doubleValue(p, "_moveMultiplier"));
		b.writeDouble(s.getAttackSpeedMultiplier());
		b.writeDouble(s.getTemplate().getFCollisionRadius());
		b.writeDouble(s.getTemplate().getFCollisionHeight());
		b.writeInt(s.getWeapon());
		b.writeInt(s.getArmor());
		b.writeInt(0); // Left hand.
		b.writeByte(boolValue(p, "_isSummoned") ? 2 : intValue(p, "_value"));
		b.writeInt(-1); // Name NPC string id.
		b.writeString(s.isPet() ? s.getName() : s.getTemplate().isUsingServerSideName() ? s.getName() : "");
		b.writeInt(-1); // Title NPC string id.
		b.writeString(s.getTitle());
		b.writeByte(s.getPvpFlag());
		b.writeInt(-s.getKarma()); // Classic reputation is negative karma.
		b.writeInt(intValue(p, "_curFed"));
		b.writeInt(intValue(p, "_maxFed"));
		b.writeInt((int) s.getCurrentHp());
		b.writeInt(s.getMaxHp());
		b.writeInt((int) s.getCurrentMp());
		b.writeInt(s.getMaxMp());
		b.writeLong(s.getStat().getSp());
		b.writeByte(s.getLevel());
		b.writeLong(exp);
		b.writeLong(Math.min(s.getExpForThisLevel(), exp));
		b.writeLong(s.getExpForNextLevel());
		b.writeInt(s.isPet() ? s.getInventory().getTotalWeight() : 0);
		b.writeInt(s.getMaxLoad());
		b.writeInt((int) s.getPAtk(null));
		b.writeInt((int) s.getPDef(null));
		b.writeInt(s.getAccuracy());
		b.writeInt(s.getEvasionRate(null));
		b.writeInt(s.getCriticalHit(null, null));
		b.writeInt((int) s.getMAtk(null, null));
		b.writeInt((int) s.getMDef(null, null));
		// shortcut: Interlude has no magic accuracy/evasion or summon points; sent as 0, upgrade if the Classic summon window needs them.
		b.writeInt(0);
		b.writeInt(0);
		b.writeInt(s.getMCriticalHit(null, null));
		b.writeInt((int) s.getMoveSpeed());
		b.writeInt((int) s.getPAtkSpd());
		b.writeInt(s.getMAtkSpd());
		b.writeByte(0); // Ride status is carried by the 0x20 state bit.
		b.writeByte(s.getTeam().getId());
		b.writeByte(s.getSoulShotsPerHit());
		b.writeByte(s.getSpiritShotsPerHit());
		b.writeInt(0);
		b.writeInt(0); // Transformation id.
		b.writeByte(0); // Used summon points.
		b.writeByte(0); // Maximum summon points.
		final int[] effects = P110ActorPackets.effects(s, false);
		b.writeShort(effects.length);
		for (int effect : effects)
		{
			b.writeShort(effect);
		}
		b.writeByte(status);
	}

	private static void status(PetStatusUpdate p, WritableBuffer b) throws Exception
	{
		final Summon s = (Summon) value(p, "_summon");
		b.writeByte(0xB6);
		b.writeInt(s.getSummonType());
		b.writeInt(s.getObjectId());
		b.writeInt(s.getX());
		b.writeInt(s.getY());
		b.writeInt(s.getZ());
		b.writeString(s.getTitle());
		b.writeInt(intValue(p, "_curFed"));
		b.writeInt(intValue(p, "_maxFed"));
		b.writeInt((int) s.getCurrentHp());
		b.writeInt(s.getMaxHp());
		b.writeInt((int) s.getCurrentMp());
		b.writeInt(s.getMaxMp());
		b.writeInt(s.getLevel());
		b.writeLong(s.getStat().getExp());
		b.writeLong(s.getExpForThisLevel());
		b.writeLong(s.getExpForNextLevel());
		b.writeInt(1);
	}

	/** Classic widens pet counts to 64 bits and (use item) may append unused fields; native bodies are exact. */
	static byte[] normalize(int opcode, byte[] body)
	{
		final ByteBuffer in = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		switch (opcode)
		{
			case PET_USE_ITEM:
			{
				// shortcut: the donor server reads only the object id; the client may append a long and an int (donor TODO), dropped. Upgrade after a live Classic check.
				if (body.length != 4 && body.length != 16)
				{
					throw new IllegalArgumentException("Invalid pet use item");
				}
				return java.util.Arrays.copyOf(body, 4);
			}
			case PET_GET_ITEM:
			{
				if (body.length != 4)
				{
					throw new IllegalArgumentException("Invalid pet pickup");
				}
				return body;
			}
			case GIVE_ITEM_TO_PET:
			case GET_ITEM_FROM_PET:
			{
				final boolean get = opcode == GET_ITEM_FROM_PET;
				if (body.length != (get ? 16 : 12))
				{
					throw new IllegalArgumentException("Invalid pet transfer length");
				}
				final int objectId = in.getInt();
				final int amount = Math.toIntExact(in.getLong());
				if (objectId < 1 || amount < 1)
				{
					throw new IllegalArgumentException("Invalid pet transfer item/amount");
				}
				final ByteBuffer out = ByteBuffer.allocate(get ? 12 : 8).order(ByteOrder.LITTLE_ENDIAN).putInt(objectId).putInt(amount);
				if (get)
				{
					out.putInt(in.getInt());
				}
				return out.array();
			}
			case CHANGE_PET_NAME:
			{
				final ReadableBuffer input = ReadableBuffer.of(in);
				P110LobbyInput.readString(input);
				if (input.remaining() != 0)
				{
					throw new IllegalArgumentException("Unexpected pet name fields");
				}
				return body;
			}
			default:
				return body;
		}
	}
}
