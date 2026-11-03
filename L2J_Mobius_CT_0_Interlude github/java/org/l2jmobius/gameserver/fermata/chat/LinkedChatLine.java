package org.l2jmobius.gameserver.fermata.chat;

import java.util.List;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.item.holders.ItemInfo;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * One routed chat line with server-owned link snapshots. The line rides in a thread-local scope while the ordinary chat handler runs and is never represented in chat text, so a plain {@code Say2} cannot forge a link. {@code CreatureSay} attaches it only when its text equals the expanded line and picks exactly one
 * form per recipient: the rich packet of the line's family, or ordinary chat with the fallback text.
 */
public final class LinkedChatLine
{
	public static final char PLACEHOLDER = '￼';
	public static final int MAX_LINKS = 4;
	public static final int MAX_TEXT_LENGTH = 100;
	
	private static final String ITEM_FALLBACK_SUFFIX = " (Item Linking Unavailable)";
	private static final String SKILL_FALLBACK_SUFFIX = " (Skill Linking Unavailable)";
	private static final int ITEM_CHAT_OPCODE = 0x0003;
	private static final int LINKED_CHAT_OPCODE = 0x000E;
	private static final int ENCHANT_LEVEL_START = 100;
	private static final int ENCHANT_ROUTE_SIZE = 40;
	
	private static final ThreadLocal<LinkedChatLine> ACTIVE = new ThreadLocal<>();
	
	private final boolean _itemFamily;
	private final String _template;
	private final String _displayText;
	private final String _fallbackText;
	private final List<Link> _links;
	
	/**
	 * @param itemFamily {@code true} for a line from RequestItemLinkChat (bit 0), {@code false} for a line from RequestLinkedChat (bit 8)
	 * @param template the text with one placeholder per link
	 * @param links the snapshots in placeholder order
	 */
	public LinkedChatLine(boolean itemFamily, String template, List<Link> links)
	{
		if (links.isEmpty() || (links.size() > MAX_LINKS))
		{
			throw new IllegalArgumentException("A linked chat line needs between one and four links.");
		}
		
		_itemFamily = itemFamily;
		_template = template;
		_links = List.copyOf(links);
		
		final StringBuilder display = new StringBuilder(template.length() + (links.size() * 16));
		final StringBuilder fallback = new StringBuilder(template.length() + (links.size() * 48));
		int slot = 0;
		for (int index = 0; index < template.length(); index++)
		{
			final char character = template.charAt(index);
			if (character != PLACEHOLDER)
			{
				display.append(character);
				fallback.append(character);
				continue;
			}
			
			if (slot >= _links.size())
			{
				throw new IllegalArgumentException("The linked chat line has more slots than links.");
			}
			
			final Link link = _links.get(slot++);
			display.append(link._name);
			fallback.append(link._name).append(link._item != null ? ITEM_FALLBACK_SUFFIX : SKILL_FALLBACK_SUFFIX);
		}
		
		if (slot != _links.size())
		{
			throw new IllegalArgumentException("The linked chat line has fewer slots than links.");
		}
		
		_displayText = display.toString();
		_fallbackText = fallback.toString();
	}
	
	public static Scope activate(LinkedChatLine line)
	{
		if ((line == null) || (ACTIVE.get() != null))
		{
			throw new IllegalStateException("A linked chat scope is already active or missing.");
		}
		
		ACTIVE.set(line);
		return new Scope(line);
	}
	
	/**
	 * @param text the content of a chat packet being built on this thread
	 * @return the active line when the content is exactly its expanded text, otherwise {@code null}
	 */
	public static LinkedChatLine currentFor(String text)
	{
		final LinkedChatLine active = ACTIVE.get();
		return (active != null) && active._displayText.equals(text) ? active : null;
	}
	
	public String getDisplayText()
	{
		return _displayText;
	}
	
	public String getFallbackText()
	{
		return _fallbackText;
	}
	
	/**
	 * A recipient with only bit 0 gets a bit 8 line as plain text, even when it holds items only, and the other way around.
	 * @param client the recipient
	 * @return {@code true} if this recipient negotiated this line's family
	 */
	public boolean canSendTo(GameClient client)
	{
		return FermataProtocol.supports(client, _itemFamily ? FermataProtocol.LINKED_ITEM_CHAT : FermataProtocol.LINKED_CHAT);
	}
	
	public void write(WritableBuffer buffer, int speakerObjectId, int channel, String speakerName)
	{
		buffer.writeByte(FermataProtocol.ENVELOPE_OPCODE);
		buffer.writeShort(_itemFamily ? ITEM_CHAT_OPCODE : LINKED_CHAT_OPCODE);
		buffer.writeInt(speakerObjectId);
		buffer.writeInt(channel);
		buffer.writeString(speakerName);
		buffer.writeString(_template);
		buffer.writeShort(_links.size());
		for (Link link : _links)
		{
			if (link._item != null)
			{
				if (!_itemFamily)
				{
					buffer.writeByte(0);
				}
				
				writeItem(buffer, link._item);
			}
			else
			{
				buffer.writeByte(1);
				buffer.writeInt(link._skillId);
				buffer.writeInt(link._skillLevel);
			}
		}
	}
	
	/**
	 * The 32-byte {@code ItemList} shape without the private object id.
	 * @param buffer the output
	 * @param item the snapshot
	 */
	private static void writeItem(WritableBuffer buffer, ItemInfo item)
	{
		buffer.writeShort(item.getItem().getType1());
		buffer.writeInt(item.getItem().getDisplayId());
		buffer.writeInt(item.getCount());
		buffer.writeShort(item.getItem().getType2());
		buffer.writeShort(item.getCustomType1());
		buffer.writeShort(item.getEquipped());
		buffer.writeInt(item.getItem().getBodyPart().getMask());
		buffer.writeShort(item.getEnchant());
		buffer.writeShort(item.getCustomType2());
		buffer.writeInt(item.getAugmentationBonus());
		buffer.writeInt(item.getMana());
	}
	
	/**
	 * Removes only the context installed by this scope, including exceptional handler exits.
	 */
	public static final class Scope implements AutoCloseable
	{
		private final LinkedChatLine _line;
		
		private Scope(LinkedChatLine line)
		{
			_line = line;
		}
		
		@Override
		public void close()
		{
			if (ACTIVE.get() == _line)
			{
				ACTIVE.remove();
			}
		}
	}
	
	/**
	 * One snapshot, taken once at send time. Later upgrades do not change a sent line.
	 */
	public static final class Link
	{
		private final ItemInfo _item;
		private final int _skillId;
		private final int _skillLevel;
		private final String _name;
		
		private Link(ItemInfo item, int skillId, int skillLevel, String name)
		{
			_item = item;
			_skillId = skillId;
			_skillLevel = skillLevel;
			_name = name;
		}
		
		public static Link item(Item item)
		{
			return new Link(new ItemInfo(item), 0, 0, item.getTemplate().getName());
		}
		
		public static Link skill(Skill skill)
		{
			final int level = skill.getLevel();
			final String suffix = level > ENCHANT_LEVEL_START ? " +" + (((level - ENCHANT_LEVEL_START - 1) % ENCHANT_ROUTE_SIZE) + 1) : " Lv " + level;
			return new Link(null, skill.getId(), level, skill.getName() + suffix);
		}
	}
}
