/*
 * This file is part of the L2J Mobius project.
 * 
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.data.xml.EnsoulData;
import org.l2jmobius.gameserver.data.xml.EnsoulData.Ability;
import org.l2jmobius.gameserver.data.xml.EnsoulData.FeeType;
import org.l2jmobius.gameserver.data.xml.EnsoulData.Slots;
import org.l2jmobius.gameserver.data.xml.EnsoulData.Stone;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemLocation;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.skill.AbnormalType;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.serverpackets.InventoryUpdate;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2jmobius.gameserver.taskmanagers.AttackStanceTaskManager;

/**
 * The Classic rune windows (EnsoulWnd, EnsoulExtractWnd): D0:108 puts runes in a weapon, D0:128 takes one out;
 * FE:180/181 and FE:1B4/1B5 answer. A request is checked whole before anything is taken.
 */
public final class P110EnsoulPackets
{
	private static final int SHOW = 0x180;
	private static final int RESULT = 0x181;
	private static final int EXTRACTION_SHOW = 0x1B4;
	private static final int EXTRACTION_RESULT = 0x1B5;
	
	private P110EnsoulPackets()
	{
	}
	
	/** Opens the window that puts runes in. */
	public static void open(Player player)
	{
		show(player, SHOW);
	}
	
	/** Opens the window that takes runes out. */
	public static void openExtraction(Player player)
	{
		show(player, EXTRACTION_SHOW);
	}
	
	private static void show(Player player, int opcode)
	{
		final GameClient client = player.getClient();
		if (client == null)
		{
			return;
		}
		if (client.getProtocolProfile() != ProtocolProfile.CLASSIC_110)
		{
			player.sendMessage("Runes need the Classic client.");
			return;
		}
		player.sendPacket(new Show(opcode));
	}
	
	static ClientPacket request(int opcode)
	{
		return opcode == 0x108 ? new Insert() : new Extract();
	}
	
	/** One rune of a put-in request: slot type 1 normal or 2 special, position from 1. */
	private record Choice(int type, int position, int runeObjectId, int abilityId)
	{
	}
	
	/** A checked choice: the raw slot it fills and what it costs. */
	private record Step(Item rune, int slot, int abilityId, List<ItemHolder> fee)
	{
	}
	
	/** @return why the character cannot work on runes now as a system message id, or 0 */
	private static int refusal(Player player)
	{
		if (player.isInStoreMode())
		{
			return 4337;
		}
		if (player.getEffectList().getBuffInfoByAbnormalType(AbnormalType.FREEZING) != null)
		{
			return 4338;
		}
		if (player.isDead())
		{
			return 4339;
		}
		if (player.isProcessingTransaction() || player.isProcessingRequest() || (player.getActiveEnchantItemId() != Player.ID_NONE) || player.isEnchanting() || player.isInCrystallize())
		{
			return 4340;
		}
		if (player.isParalyzed())
		{
			return 4341;
		}
		if (player.isFishing())
		{
			return 4342;
		}
		if (player.isSitting())
		{
			return 4343;
		}
		if (AttackStanceTaskManager.getInstance().hasAttackStanceTask(player))
		{
			return 4344;
		}
		return 0;
	}
	
	/** @return the player's weapon with rune slots, in the bag or worn, or {@code null} */
	private static Item weapon(Player player, int objectId)
	{
		final Item item = player.getInventory().getItemByObjectId(objectId);
		if ((item == null) || (item.getOwnerId() != player.getObjectId()) || ((item.getItemLocation() != ItemLocation.INVENTORY) && (item.getItemLocation() != ItemLocation.PAPERDOLL)))
		{
			return null;
		}
		if (!item.isWeapon() || item.isCommonItem() || item.isShadowItem() || item.isHeroItem() || (EnsoulData.getInstance().getSlots(item.getId()) == null))
		{
			return null;
		}
		return item;
	}
	
	/** @return whether the bag holds every item in these amounts */
	private static boolean has(Player player, List<ItemHolder> items)
	{
		final Map<Integer, Long> totals = new HashMap<>();
		for (ItemHolder item : items)
		{
			totals.merge(item.getId(), (long) item.getCount(), Long::sum);
		}
		return totals.entrySet().stream().allMatch(total ->
		{
			final Item held = player.getInventory().getItemByItemId(total.getKey());
			return (held != null) && !held.isEquipped() && (held.getCount() >= total.getValue());
		});
	}
	
	/** Takes the rune (if any) and the whole fee, or nothing. */
	private static boolean pay(Player player, Item rune, List<ItemHolder> fee)
	{
		final int runeId = rune == null ? 0 : rune.getId();
		if ((rune != null) && !player.destroyItem(ItemProcessType.FEE, rune, 1, null, true))
		{
			return false;
		}
		
		for (int i = 0; i < fee.size(); i++)
		{
			if (!player.destroyItemByItemId(ItemProcessType.FEE, fee.get(i).getId(), fee.get(i).getCount(), null, true))
			{
				for (ItemHolder taken : fee.subList(0, i))
				{
					player.addItem(ItemProcessType.REFUND, taken.getId(), taken.getCount(), null, true);
				}
				if (rune != null)
				{
					player.addItem(ItemProcessType.REFUND, runeId, 1, null, true);
				}
				return false;
			}
		}
		return true;
	}
	
	/** Sends the changed weapon and the new stats. */
	private static void changed(Player player, Item weapon)
	{
		final InventoryUpdate update = new InventoryUpdate();
		update.addModifiedItem(weapon);
		player.sendInventoryUpdate(update);
		player.broadcastUserInfo();
	}
	
	/** D0:108 RequestItemEnsoul: d weapon, c count, then per rune c type, c position, d rune object id, d ability id. */
	private static final class Insert extends ClientPacket
	{
		private int _objectId;
		private final List<Choice> _choices = new ArrayList<>();
		
		@Override
		protected void readImpl()
		{
			_objectId = readInt();
			final int count = readByte();
			if ((count < 1) || (count > 3) || (remaining() != (count * 10)))
			{
				return;
			}
			for (int i = 0; i < count; i++)
			{
				_choices.add(new Choice(readByte(), readByte(), readInt(), readInt()));
			}
		}
		
		@Override
		protected void runImpl()
		{
			final Player player = getPlayer();
			if (player == null)
			{
				return;
			}
			
			synchronized (player) // Two quick requests must not pay once for two.
			{
				final int refusal = refusal(player);
				if (refusal != 0)
				{
					player.sendPacket(new SystemMessage(refusal));
					return;
				}
				
				final Item weapon = weapon(player, _objectId);
				if (weapon == null)
				{
					player.sendPacket(new SystemMessage(4349)); // The rune does not fit.
					return;
				}
				
				synchronized (weapon)
				{
					final List<Step> steps = check(player, weapon);
					if (steps == null)
					{
						player.sendPacket(new Result(RESULT, false, weapon));
						return;
					}
					
					weapon.removeRunes();
					boolean done = true;
					for (Step step : steps)
					{
						if (!pay(player, step.rune(), step.fee()))
						{
							done = false;
							break;
						}
						weapon.setRune(step.slot(), step.abilityId());
					}
					if (weapon.isEquipped())
					{
						weapon.applyRunes(player);
					}
					changed(player, weapon);
					player.sendPacket(new Result(RESULT, done, weapon));
				}
			}
		}
		
		/** @return what to do, or {@code null} after telling the player why nothing is done */
		private List<Step> check(Player player, Item weapon)
		{
			final EnsoulData data = EnsoulData.getInstance();
			final Slots slots = data.getSlots(weapon.getId());
			final List<Integer> shown = weapon.getRuneSlots(false);
			final int[] result = new int[3];
			for (int slot = 0; slot < result.length; slot++)
			{
				result[slot] = weapon.getRuneId(slot);
			}
			
			final List<Step> steps = new ArrayList<>();
			final Set<Integer> filled = new HashSet<>();
			final Map<Item, Integer> runes = new HashMap<>();
			final List<ItemHolder> total = new ArrayList<>();
			for (Choice choice : _choices.stream().sorted(Comparator.comparingInt(Choice::type).thenComparingInt(Choice::position)).toList())
			{
				final boolean special = choice.type() == 2;
				final Item rune = player.getInventory().getItemByObjectId(choice.runeObjectId());
				final Stone stone = (rune == null) || (rune.getOwnerId() != player.getObjectId()) || (rune.getItemLocation() != ItemLocation.INVENTORY) ? null : data.getStone(rune.getId());
				if ((stone == null) || (stone.slotType() != choice.type()) || !stone.abilities().contains(choice.abilityId()) || (data.getAbility(choice.abilityId()) == null) //
					|| (choice.position() < 1) || (choice.position() > (special ? slots.special() : slots.normal())))
				{
					return refuse(player, 4349);
				}
				
				// The client numbers the filled normal slots from 1; a position past them takes an empty one.
				int slot = special ? EnsoulData.SPECIAL_SLOT : -1;
				if (!special && (choice.position() <= shown.size()))
				{
					slot = shown.get(choice.position() - 1);
				}
				for (int free = 0; (slot < 0) && (free < slots.normal()); free++)
				{
					if (!shown.contains(free) && !filled.contains(free))
					{
						slot = free;
					}
				}
				if ((slot < 0) || !filled.add(slot))
				{
					return refuse(player, 4349);
				}
				result[slot] = choice.abilityId();
				
				final List<ItemHolder> fee;
				if (slots.free())
				{
					fee = List.of();
				}
				else
				{
					final boolean replace = special ? !weapon.getRuneSlots(true).isEmpty() : shown.contains(slot);
					fee = data.getFee(weapon.getTemplate().getCrystalType(), replace ? FeeType.REPLACE : FeeType.INSERT, special ? 3 : choice.position());
					if (fee.isEmpty())
					{
						return refuse(player, 4349);
					}
				}
				
				runes.merge(rune, 1, Integer::sum);
				total.addAll(fee);
				steps.add(new Step(rune, slot, choice.abilityId(), fee));
			}
			if (steps.isEmpty())
			{
				return refuse(player, 4349);
			}
			
			// The same ability twice, at any level, is refused (the client hides it).
			final List<Ability> worn = new ArrayList<>();
			for (int slot = 0; slot < result.length; slot++)
			{
				final Ability ability = data.getAbility(result[slot]);
				if ((ability != null) && ((slot == EnsoulData.SPECIAL_SLOT) ? slots.special() > 0 : slot < slots.normal()))
				{
					if (worn.stream().anyMatch(ability::clashes))
					{
						return refuse(player, 4349);
					}
					worn.add(ability);
				}
			}
			
			if (runes.entrySet().stream().anyMatch(rune -> rune.getKey().getCount() < rune.getValue()))
			{
				return refuse(player, 4349);
			}
			if (!has(player, total))
			{
				player.sendPacket(SystemMessageId.INCORRECT_ITEM_COUNT);
				return null;
			}
			return steps;
		}
		
		private static List<Step> refuse(Player player, int message)
		{
			player.sendPacket(new SystemMessage(message));
			return null;
		}
	}
	
	/** D0:128 RequestTryEnSoulExtraction: d weapon, c type, c position from 1. */
	private static final class Extract extends ClientPacket
	{
		private int _objectId;
		private int _type;
		private int _position;
		
		@Override
		protected void readImpl()
		{
			_objectId = readInt();
			_type = readByte();
			_position = readByte();
		}
		
		@Override
		protected void runImpl()
		{
			final Player player = getPlayer();
			if (player == null)
			{
				return;
			}
			
			synchronized (player)
			{
				final int refusal = refusal(player);
				final Item weapon = weapon(player, _objectId);
				if (refusal != 0)
				{
					player.sendPacket(new SystemMessage(refusal));
				}
				if ((refusal != 0) || (weapon == null))
				{
					player.sendPacket(new Result(EXTRACTION_RESULT, false, null));
					return;
				}
				
				synchronized (weapon)
				{
					player.sendPacket(new Result(EXTRACTION_RESULT, take(player, weapon), weapon));
				}
			}
		}
		
		private boolean take(Player player, Item weapon)
		{
			final EnsoulData data = EnsoulData.getInstance();
			if ((_type != 1) && (_type != 2))
			{
				return false;
			}
			final List<Integer> shown = weapon.getRuneSlots(_type == 2);
			if ((_position < 1) || (_position > shown.size()))
			{
				return false;
			}
			
			final int slot = shown.get(_position - 1);
			final int runeId = data.getStoneId(_type, weapon.getRuneId(slot));
			if (runeId == 0)
			{
				return false; // No rune holds this ability: it stays in the weapon.
			}
			
			final Slots slots = data.getSlots(weapon.getId());
			final List<ItemHolder> fee = slots.free() ? List.of() : data.getFee(weapon.getTemplate().getCrystalType(), FeeType.REMOVE, _type == 2 ? 3 : _position);
			if (!slots.free() && fee.isEmpty())
			{
				return false;
			}
			if (!has(player, fee))
			{
				player.sendPacket(SystemMessageId.INCORRECT_ITEM_COUNT);
				return false;
			}
			
			final ItemTemplate rune = ItemData.getInstance().getTemplate(runeId);
			if (!player.getInventory().validateCapacity(rune.isStackable() && (player.getInventory().getItemByItemId(runeId) != null) ? 0 : 1, rune.isQuestItem()))
			{
				player.sendPacket(SystemMessageId.YOUR_INVENTORY_IS_FULL);
				return false;
			}
			if (!player.getInventory().validateWeight(rune.getWeight()))
			{
				player.sendPacket(SystemMessageId.YOU_HAVE_EXCEEDED_THE_WEIGHT_LIMIT);
				return false;
			}
			
			if (!pay(player, null, fee))
			{
				return false;
			}
			weapon.removeRunes();
			weapon.setRune(slot, 0);
			if ((slot == 0) && (weapon.getRuneId(1) != 0)) // The second normal rune moves up, as on the Classic server.
			{
				weapon.setRune(0, weapon.getRuneId(1));
				weapon.setRune(1, 0);
			}
			if (weapon.isEquipped())
			{
				weapon.applyRunes(player);
			}
			player.addItem(ItemProcessType.REWARD, runeId, 1, null, true);
			changed(player, weapon);
			return true;
		}
	}
	
	/** FE:180 and FE:1B4: no fields. */
	private static final class Show extends P110ServerPacket
	{
		private final int _opcode;
		
		private Show(int opcode)
		{
			_opcode = opcode;
		}
		
		@Override
		public void writeImpl(GameClient client, WritableBuffer buffer)
		{
			buffer.writeByte(0xFE);
			buffer.writeShort(_opcode);
		}
	}
	
	/** FE:181 (c success, two counted id lists) and FE:1B5 (c success, the lists only on success). */
	private static final class Result extends P110ServerPacket
	{
		private final int _opcode;
		private final boolean _success;
		private final List<Integer> _runes;
		private final List<Integer> _specialRunes;
		
		private Result(int opcode, boolean success, Item weapon)
		{
			_opcode = opcode;
			_success = success;
			_runes = weapon == null ? List.of() : weapon.getRunes(false);
			_specialRunes = weapon == null ? List.of() : weapon.getRunes(true);
		}
		
		@Override
		public void writeImpl(GameClient client, WritableBuffer buffer)
		{
			buffer.writeByte(0xFE);
			buffer.writeShort(_opcode);
			buffer.writeByte(_success ? 1 : 0);
			if (_success || (_opcode == RESULT))
			{
				P110ItemPackets.writeRunes(buffer, _runes);
				P110ItemPackets.writeRunes(buffer, _specialRunes);
			}
		}
	}
}
