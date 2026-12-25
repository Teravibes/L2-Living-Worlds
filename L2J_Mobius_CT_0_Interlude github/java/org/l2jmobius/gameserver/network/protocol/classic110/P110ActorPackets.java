package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.managers.CursedWeaponsManager;
import org.l2jmobius.gameserver.model.skill.AbnormalVisualEffect;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerAppearance;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerHolder;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.*;

import static org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.*;

public final class P110ActorPackets
{
	private static final int[] EQUIPMENT_SLOTS = {
		Inventory.PAPERDOLL_UNDER, Inventory.PAPERDOLL_REAR, Inventory.PAPERDOLL_LEAR, Inventory.PAPERDOLL_NECK,
		Inventory.PAPERDOLL_RFINGER, Inventory.PAPERDOLL_LFINGER, Inventory.PAPERDOLL_HEAD, Inventory.PAPERDOLL_RHAND,
		Inventory.PAPERDOLL_LHAND, Inventory.PAPERDOLL_GLOVES, Inventory.PAPERDOLL_CHEST, Inventory.PAPERDOLL_LEGS,
		Inventory.PAPERDOLL_FEET, Inventory.PAPERDOLL_CLOAK, Inventory.PAPERDOLL_RHAND, Inventory.PAPERDOLL_HAIR,
		Inventory.PAPERDOLL_HAIR2, Inventory.PAPERDOLL_RBRACELET, Inventory.PAPERDOLL_LBRACELET,
		Inventory.PAPERDOLL_DECO1, Inventory.PAPERDOLL_DECO2, Inventory.PAPERDOLL_DECO3,
		Inventory.PAPERDOLL_DECO4, Inventory.PAPERDOLL_DECO5, Inventory.PAPERDOLL_DECO6, Inventory.PAPERDOLL_BELT,
		Inventory.PAPERDOLL_BROOCH, Inventory.PAPERDOLL_JEWEL1, Inventory.PAPERDOLL_JEWEL2, Inventory.PAPERDOLL_JEWEL3,
		Inventory.PAPERDOLL_JEWEL4, Inventory.PAPERDOLL_JEWEL5, Inventory.PAPERDOLL_JEWEL6
	};
	private static final int WIRE_SLOT_COUNT = 33;
	private static final int[] AUGMENT_SLOTS = { Inventory.PAPERDOLL_RHAND, Inventory.PAPERDOLL_LHAND, Inventory.PAPERDOLL_RHAND };
	private static final int[] PARTY_BITS = { 0x10, 8, 7, 6, 5, 4, 3, 2, 1 };

	private P110ActorPackets() {}

	public static boolean write(ServerPacket packet, GameClient client, WritableBuffer buffer) throws Exception
	{
		if (packet instanceof CharInfo || packet instanceof FakePlayerInfo)
		{
			writeCharacter(packet, buffer);
		}
		else if (packet instanceof UserInfo)
		{
			P110UserInfo.write(packet, (Player) value(packet, "_player"), buffer);
		}
		else if (packet instanceof AbstractNpcInfo npc)
		{
			P110NpcInfo.write(npc, client, buffer);
		}
		else if (packet instanceof StatusUpdate)
		{
			writeStatus(packet, client, buffer);
		}
		else if (packet instanceof RelationChanged)
		{
			final int id = intValue(packet, "_objectId");
			final int relation = intValue(packet, "_relation");
			final Player subject = World.getInstance().getPlayer(id);
			buffer.writeByte(0xCE);
			buffer.writeByte(2); // single relation
			buffer.writeInt(id);
			buffer.writeInt(relation(relation, subject, client.getPlayer()));
			buffer.writeByte(boolValue(packet, "_autoAttackable"));
			buffer.writeInt(-intValue(packet, "_karma"));
			buffer.writeByte(intValue(packet, "_pvpFlag"));
		}
		else
		{
			return false;
		}
		return true;
	}

	static int relation(int legacy, Player subject, Player recipient)
	{
		int result = legacy & 0x9E80; // clause shared by siege, clan leadership and mutual war
		if ((legacy & RelationChanged.RELATION_1SIDED_WAR) != 0)
		{
			result |= 0x4000;
		}
		if (subject != null && recipient != null)
		{
			final Clan clan = subject.getClan();
			if (clan != null)
			{
				result |= 0x40;
				if (clan == recipient.getClan())
				{
					result |= 0x100;
				}
				if (subject.getAllyId() != 0)
				{
					result |= 0x10000;
				}
			}
			final var party = subject.getParty();
			if (party != null && party == recipient.getParty())
			{
				result |= 0x20;
				final int index = party.getMembers().indexOf(subject);
				if (index >= 0 && index < PARTY_BITS.length)
				{
					result |= PARTY_BITS[index];
				}
			}
		}
		return result;
	}

	private static void writeStatus(ServerPacket packet, GameClient client, WritableBuffer buffer) throws Exception
	{
		final int id = intValue(packet, "_objectId");
		final Map<Integer, Integer> updates = new LinkedHashMap<>();
		for (Object field : (List<?>) value(packet, "_attributes"))
		{
			final int type = intValue(field, "id");
			if (type == 0x0D || type == StatusUpdate.MAX_LOAD)
			{
				continue; // Legacy SP(0x0D) and max load are not P110 status components.
			}
			final int amount = intValue(field, "value");
			updates.put(type, type == StatusUpdate.KARMA ? -amount : amount);
		}
		final WorldObject object = World.getInstance().findObject(id);
		final boolean visible = object != null && object.isPlayable() &&
			(updates.containsKey(StatusUpdate.CUR_HP) || updates.containsKey(StatusUpdate.CUR_MP) || updates.containsKey(StatusUpdate.CUR_CP));
		buffer.writeByte(0x18);
		buffer.writeInt(id);
		final var change = ((StatusUpdate) packet).getClassicChange();
		final boolean combatHp = change.sourceId() != 0 && updates.containsKey(StatusUpdate.CUR_HP);
		buffer.writeInt(combatHp ? change.sourceId() : 0);
		buffer.writeByte(combatHp ? change.type() : (visible ? 1 : 0));
		buffer.writeByte(updates.size());
		for (var entry : updates.entrySet())
		{
			buffer.writeByte(entry.getKey());
			buffer.writeInt(entry.getValue());
		}
	}

	private static void writeCharacter(ServerPacket packet, WritableBuffer b) throws Exception
	{
		final Player p = packet instanceof CharInfo ? (Player) value(packet, "_player") : null;
		final Npc npc = p == null ? (Npc) value(packet, "_npc") : null;
		final Creature actor = p != null ? p : npc;
		final FakePlayerHolder holder = npc != null ? (FakePlayerHolder) value(packet, "_fpcHolder") : null;
		final FakePlayerAppearance look = npc != null ? (FakePlayerAppearance) value(packet, "_look") : null;
		final boolean gmSeeInvisible = p != null && boolValue(packet, "_gmSeeInvis");
		final P110CharacterAppearance appearance = p != null ? P110CharacterAppearance.player(p, gmSeeInvisible)
			: look != null ? P110CharacterAppearance.generated(look) : P110CharacterAppearance.template(npc, holder);
		final Clan clan = p != null ? (p.isCursedWeaponEquipped() ? null : p.getClan()) : (Clan) value(packet, "_clan");

		b.writeByte(0x31);
		b.writeByte(0);
		b.writeInt(intValue(packet, "_x"));
		b.writeInt(intValue(packet, "_y"));
		b.writeInt(intValue(packet, "_z"));
		b.writeInt(p == null ? 0 : intValue(packet, "_vehicleId"));
		b.writeInt(intValue(packet, "_objId")); // also preserves native Decoy identity
		b.writeString(p != null ? p.getAppearance().getVisibleName() : npc.getName());
		appearance.writeModel(b);
		for (int slot : AUGMENT_SLOTS)
		{
			writeAugmentation(b, p != null ? p.getInventory().getPaperdollAugmentationId(slot) : 0);
		}
		b.writeByte(holder == null ? 0 : holder.getArmorEnchantLevel());
		for (int i = 0; i < 9; i++)
		{
			b.writeInt(0); // cosmetic overrides; native display IDs already include enabled transmogs
		}
		b.writeByte(p != null ? p.getPvpFlag() : npc.getScriptValue());
		b.writeInt(-actor.getKarma());
		b.writeInt(intValue(packet, "_mAtkSpd"));
		b.writeInt(intValue(packet, "_pAtkSpd"));
		writeSpeed(packet, b, true);
		b.writeDouble(doubleValue(packet, "_moveMultiplier"));
		b.writeDouble(p != null ? p.getAttackSpeedMultiplier() : doubleValue(packet, "_attackSpeedMultiplier"));
		b.writeDouble(p != null ? p.getCollisionRadius() : doubleValue(packet, "_collisionRadius"));
		b.writeDouble(p != null ? p.getCollisionHeight() : doubleValue(packet, "_collisionHeight"));
		b.writeInt(appearance.hair());
		b.writeInt(appearance.color());
		b.writeInt(appearance.face());
		b.writeString(appearance.title());
		b.writeInt(clan == null ? 0 : clan.getId());
		b.writeInt(clan == null ? 0 : clan.getCrestId());
		b.writeInt(clan == null ? 0 : clan.getAllyId());
		b.writeInt(clan == null ? 0 : clan.getAllyCrestId());
		b.writeByte(!appearance.sitting());
		b.writeByte(actor.isRunning() && (look == null || !appearance.sitting()));
		b.writeByte(actor.isInCombat());
		b.writeByte(actor.isAlikeDead() && (p == null || !p.isInOlympiadMode()));
		b.writeByte(actor.isInvisible());
		b.writeByte(p == null ? 0 : p.getClientMountType().ordinal());
		b.writeByte(appearance.store());
		final Integer[] cubics = p == null ? new Integer[0] : p.getCubics().keySet().toArray(Integer[]::new);
		b.writeShort(cubics.length);
		for (int cubic : cubics)
		{
			b.writeShort(cubic);
		}
		b.writeByte(p != null && p.isInPartyMatchRoom());
		b.writeByte(movement(actor));
		b.writeShort(p == null ? holder.getRecommends() : p.getRecomHave());
		b.writeInt(p != null && p.getMountNpcId() != 0 ? p.getMountNpcId() + 1000000 : 0);
		b.writeInt(appearance.activeClass());
		b.writeInt(0);
		b.writeByte(appearance.enchant());
		b.writeByte(actor.getTeam().getId());
		b.writeInt(clan == null ? 0 : clan.getCrestLargeId());
		b.writeByte(p == null ? holder.getNobleLevel() : p.isNoble() ? 1 : 0);
		b.writeByte(p == null ? holder.isHero() : hero(p));
		b.writeByte(p == null ? holder.isFishing() : p.isFishing());
		b.writeInt(p == null ? holder.getBaitLocationX() : p.getFishX());
		b.writeInt(p == null ? holder.getBaitLocationY() : p.getFishY());
		b.writeInt(p == null ? holder.getBaitLocationZ() : p.getFishZ());
		b.writeInt(appearance.nameColor());
		b.writeInt(intValue(packet, "_heading"));
		b.writeByte(p == null ? holder.getPledgeStatus() : p.getPledgeClass());
		b.writeShort(p == null ? 0 : p.getPledgeType());
		b.writeInt(appearance.titleColor());
		b.writeByte(p == null ? 0 : cursedLevel(p));
		b.writeInt(clan == null ? 0 : clan.getReputationScore());
		b.writeInt(p == null ? 0 : p.getRideTransformationId()); // transformation
		b.writeInt(p != null ? p.getAgathionId() : holder.getAgathionId());
		b.writeByte(0);
		b.writeInt(p == null ? 0 : (int) Math.round(p.getCurrentCp()));
		b.writeInt(actor.getMaxHp());
		b.writeInt((int) Math.round(actor.getCurrentHp()));
		b.writeInt(actor.getMaxMp());
		b.writeInt((int) Math.round(actor.getCurrentMp()));
		b.writeByte(0);
		writeEffects(b, effects(actor, gmSeeInvisible || actor.isInvisible()));
		b.writeByte(0);
		b.writeByte(true);
		b.writeByte(0);
	}

	static boolean hero(Player player)
	{
		return player.isHero() || (player.isGM() && GeneralConfig.GM_HERO_AURA);
	}

	static int cursedLevel(Player player)
	{
		return player.isCursedWeaponEquipped() ? CursedWeaponsManager.getInstance().getLevel(player.getCursedWeaponEquippedId()) : 0;
	}

	static int movement(Creature actor)
	{
		return actor.isInsideZone(ZoneId.WATER) ? 1 : actor.isFlying() ? 2 : 0;
	}

	static void writeSpeed(ServerPacket packet, WritableBuffer b, boolean repeatFly) throws Exception
	{
		b.writeShort(intValue(packet, "_runSpd"));
		b.writeShort(intValue(packet, "_walkSpd"));
		b.writeShort(intValue(packet, "_swimRunSpd"));
		b.writeShort(intValue(packet, "_swimWalkSpd"));
		final int flyRun = intValue(packet, "_flyRunSpd");
		final int flyWalk = intValue(packet, "_flyWalkSpd");
		b.writeShort(repeatFly ? flyRun : 0);
		b.writeShort(repeatFly ? flyWalk : 0);
		b.writeShort(flyRun);
		b.writeShort(flyWalk);
	}

	/** Classic client id of the lying-down look. */
	private static final int KNOCKDOWN_ID = 51;

	static int[] effects(Creature actor, boolean invisible)
	{
		int normal = actor.getAbnormalVisualEffects();
		final boolean knockedDown = actor.hasAbnormalVisualEffect(AbnormalVisualEffect.KNOCKDOWN);
		if (knockedDown && !actor.hasAbnormalVisualEffect(AbnormalVisualEffect.STUN))
		{
			normal &= ~AbnormalVisualEffect.STUN.getMask(); // only there for Interlude clients
		}
		int[] ids = abnormalIds(normal, actor.getAbnormalVisualEffectSpecial(), invisible);
		if (knockedDown)
		{
			ids = withExtra(ids, java.util.List.of(KNOCKDOWN_ID));
		}
		if (!(actor instanceof Player) || ((Player) actor).getVisualOverrides().getEffects().isEmpty())
		{
			return (actor instanceof Npc npc) && !npc.getVisualEffects().isEmpty() ? withExtra(ids, npc.getVisualEffects()) : ids; // unused override: same array as before
		}
		return withExtra(ids, ((Player) actor).getVisualOverrides().getEffects());
	}

	static int[] withExtra(int[] ids, java.util.Collection<Integer> extra)
	{
		final java.util.LinkedHashSet<Integer> all = new java.util.LinkedHashSet<>();
		for (int id : ids)
		{
			all.add(id);
		}
		all.addAll(extra);
		return all.stream().mapToInt(Integer::intValue).toArray();
	}

	static int[] abnormalIds(int normal, int special, boolean stealth)
	{
		// CT0 conventional bits 0..31 map to client IDs 1..32 except BLIND (unassigned 27).
		normal &= ~(1 << 26);
		if (stealth)
		{
			normal |= 1 << 20;
		}
		final int[] ids = new int[Integer.bitCount(normal) + Integer.bitCount(special)];
		int count = 0;
		for (int bit = 0; bit < 32; bit++)
		{
			if ((normal & (1 << bit)) != 0)
			{
				ids[count++] = bit + 1;
			}
		}
		for (int bit = 0; bit < 32; bit++)
		{
			if ((special & (1 << bit)) != 0 && (bit <= 6 || (bit >= 8 && bit <= 15) || bit == 19))
			{
				ids[count++] = bit + 33;
			}
		}
		return Arrays.copyOf(ids, count);
	}

	private static void writeEffects(WritableBuffer b, int[] effects)
	{
		b.writeInt(effects.length);
		for (int id : effects)
		{
			b.writeShort(id);
		}
	}

	static int equipmentSlot(int wireIndex)
	{
		return wireIndex >= 0 && wireIndex < EQUIPMENT_SLOTS.length ? EQUIPMENT_SLOTS[wireIndex] : -1;
	}

	private static void writeAugmentation(WritableBuffer b, int packed)
	{
		b.writeInt(packed & 0xffff);
		b.writeInt(packed >>> 16);
	}

	public static P110ServerPacket equipment(Player player)
	{
		return new P110ServerPacket()
		{
			@Override
			public void writeImpl(GameClient client, WritableBuffer b)
			{
				writeEquipment(player, b);
			}
		};
	}

	/** Same layout as the real equipment packet with every slot empty; sent before a redraw so the client rebuilds the model. */
	public static P110ServerPacket equipmentCleared(Player player)
	{
		return new P110ServerPacket()
		{
			@Override
			public void writeImpl(GameClient client, WritableBuffer b)
			{
				writeEquipment(player, b, true);
			}
		};
	}

	static void writeEquipment(Player player, WritableBuffer b)
	{
		writeEquipment(player, b, false);
	}

	private static void writeEquipment(Player player, WritableBuffer b, boolean cleared)
	{
		final Inventory inventory = player.getInventory();
		b.writeByte(0xFE);
		b.writeShort(0x156);
		b.writeInt(player.getObjectId());
		b.writeShort(WIRE_SLOT_COUNT);
		b.writeBytes((byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0x80);
		for (int index = 0; index < WIRE_SLOT_COUNT; index++)
		{
			final int nativeSlot = cleared ? -1 : equipmentSlot(index);
			b.writeShort(22);
			b.writeInt(nativeSlot < 0 ? 0 : inventory.getPaperdollObjectId(nativeSlot));
			b.writeInt(nativeSlot < 0 ? 0 : inventory.getPaperdollVisualId(nativeSlot));
			writeAugmentation(b, nativeSlot < 0 ? 0 : inventory.getPaperdollAugmentationId(nativeSlot));
			b.writeInt(0);
		}
	}

	public static P110ServerPacket abnormal(Player player)
	{
		return new P110ServerPacket()
		{
			@Override
			public void writeImpl(GameClient client, WritableBuffer b)
			{
				b.writeByte(0xFE);
				b.writeShort(0x158);
				b.writeInt(player.getObjectId());
				b.writeInt(player.getRideTransformationId());
				writeEffects(b, effects(player, player.isInvisible()));
			}
		};
	}

	/** Snapshot the separate self-cubic state, including an empty reset. */
	public static P110ServerPacket cubics(Player player)
	{
		final int objectId = player.getObjectId();
		final int[] ids = player.getCubics().keySet().stream().mapToInt(Integer::intValue).sorted().toArray();
		final int agathionId = player.getAgathionId();
		return new P110ServerPacket()
		{
			@Override public void writeImpl(GameClient client, WritableBuffer buffer)
			{
				buffer.writeByte(0xFE); buffer.writeShort(0x157);
				buffer.writeInt(objectId); buffer.writeShort(ids.length);
				for (int id : ids) buffer.writeShort(id);
				buffer.writeInt(agathionId);
			}
		};
	}
}
