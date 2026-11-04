package org.l2jmobius.gameserver.fermata.combatmeter;

import java.util.List;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.skill.Skill;

/**
 * Immutable typed snapshots scoped to the ordinary chat router; user text cannot forge this context. A {@code CreatureSay} built on this thread for exactly the display text carries the line, and each recipient gets {@code 0xFD:0x0103} or readable text by its negotiated bit.
 */
public final class FightChat
{
	public static final char PLACEHOLDER = '￼';
	private static final ThreadLocal<FightChat> ACTIVE = new ThreadLocal<>();
	private static final String ITEM_UNAVAILABLE = " (Item Linking Unavailable)";
	private static final String SKILL_UNAVAILABLE = " (Skill Linking Unavailable)";
	private final String _template;
	private final String _display;
	private final String _legacy;
	private final List<Snapshot> _links;
	
	public FightChat(String template, List<Snapshot> links)
	{
		if (links.isEmpty() || (links.size() > 4))
		{
			throw new IllegalArgumentException("Invalid link count");
		}
		_template = template;
		_links = List.copyOf(links);
		final StringBuilder display = new StringBuilder();
		final StringBuilder legacy = new StringBuilder();
		int slot = 0;
		for (int index = 0; index < template.length(); index++)
		{
			final char next = template.charAt(index);
			if (next != PLACEHOLDER)
			{
				display.append(next);
				legacy.append(next);
				continue;
			}
			if (slot >= links.size())
			{
				throw new IllegalArgumentException("Extra slot");
			}
			final Snapshot link = links.get(slot++);
			display.append(link._name);
			legacy.append(link._name).append(link._fight != null ? "" : link._itemId == 0 ? SKILL_UNAVAILABLE : ITEM_UNAVAILABLE);
		}
		if (slot != links.size())
		{
			throw new IllegalArgumentException("Missing slot");
		}
		_display = display.toString();
		_legacy = legacy.toString();
	}
	
	public String getDisplayText()
	{
		return _display;
	}
	
	public String getLegacyDisplayText()
	{
		return _legacy;
	}
	
	public static Scope activate(FightChat message)
	{
		if ((message == null) || (ACTIVE.get() != null))
		{
			throw new IllegalStateException("Invalid chat scope");
		}
		ACTIVE.set(message);
		return new Scope(message);
	}
	
	/** @return the typed line this chat text belongs to, or {@code null} for every ordinary line */
	public static FightChat currentFor(String content)
	{
		final FightChat current = ACTIVE.get();
		return (current != null) && current._display.equals(content) ? current : null;
	}
	
	/** Writes the whole {@code 0xFD:0x0103} body in place of a {@code CreatureSay}. */
	public void write(WritableBuffer buffer, int objectId, int channel, String name)
	{
		buffer.writeByte(0xFD);
		buffer.writeShort(FightLink.OPCODE);
		buffer.writeByte(1);
		buffer.writeInt(objectId);
		buffer.writeInt(channel);
		buffer.writeString(name);
		buffer.writeString(_template);
		buffer.writeShort(_links.size());
		for (Snapshot link : _links)
		{
			link.write(buffer);
		}
	}
	
	public static final class Scope implements AutoCloseable
	{
		private final FightChat _message;
		
		private Scope(FightChat message)
		{
			_message = message;
		}
		
		@Override
		public void close()
		{
			if (ACTIVE.get() == _message)
			{
				ACTIVE.remove();
			}
		}
	}
	
	public static final class Snapshot
	{
		private final FightLink _fight;
		private final String _name;
		private final int _type1;
		private final int _itemId;
		private final int _count;
		private final int _type2;
		private final int _customType1;
		private final int _equipped;
		private final int _bodyPart;
		private final int _enchantLevel;
		private final int _customType2;
		private final int _augmentationId;
		private final int _manaLeft;
		private final int _skillId;
		private final int _skillLevel;
		
		private Snapshot(FightLink fight, String name, Item item, int skillId, int skillLevel)
		{
			_fight = fight;
			_name = name;
			_skillId = skillId;
			_skillLevel = skillLevel;
			_type1 = item == null ? 0 : item.getTemplate().getType1();
			_itemId = item == null ? 0 : item.getId();
			_count = item == null ? 0 : item.getCount();
			_type2 = item == null ? 0 : item.getTemplate().getType2();
			_customType1 = item == null ? 0 : item.getCustomType1();
			_equipped = (item != null) && item.isEquipped() ? 1 : 0;
			_bodyPart = item == null ? 0 : item.getTemplate().getBodyPart().getMask();
			_enchantLevel = item == null ? 0 : item.getEnchantLevel();
			_customType2 = item == null ? 0 : item.getCustomType2();
			_augmentationId = (item != null) && item.isAugmented() ? item.getAugmentation().getAugmentationId() : 0;
			_manaLeft = item == null ? 0 : item.getMana();
		}
		
		public static Snapshot fight(FightLink fight)
		{
			return new Snapshot(fight, fight.caption(), null, 0, 0);
		}
		
		public static Snapshot item(Item item)
		{
			return new Snapshot(null, item.getTemplate().getName(), item, 0, 0);
		}
		
		public static Snapshot skill(Skill skill)
		{
			final int level = skill.getLevel();
			final String suffix = level > 100 ? " +" + (((level - 101) % 40) + 1) : " Lv " + level;
			return new Snapshot(null, skill.getName() + suffix, null, skill.getId(), level);
		}
		
		private void write(WritableBuffer buffer)
		{
			if (_fight != null)
			{
				buffer.writeByte(2);
				buffer.writeBytes(_fight.server());
				buffer.writeBytes(_fight.handle());
				buffer.writeBytes(_fight.digest());
				buffer.writeLong(_fight.created());
				buffer.writeLong(_fight.expires());
				buffer.writeString(_fight.publisher());
				buffer.writeString(_fight.label());
			}
			else if (_itemId != 0)
			{
				buffer.writeByte(0);
				buffer.writeShort(_type1);
				buffer.writeInt(_itemId);
				buffer.writeInt(_count);
				buffer.writeShort(_type2);
				buffer.writeShort(_customType1);
				buffer.writeShort(_equipped);
				buffer.writeInt(_bodyPart);
				buffer.writeShort(_enchantLevel);
				buffer.writeShort(_customType2);
				buffer.writeInt(_augmentationId);
				buffer.writeInt(_manaLeft);
			}
			else
			{
				buffer.writeByte(1);
				buffer.writeInt(_skillId);
				buffer.writeInt(_skillLevel);
			}
		}
	}
}
