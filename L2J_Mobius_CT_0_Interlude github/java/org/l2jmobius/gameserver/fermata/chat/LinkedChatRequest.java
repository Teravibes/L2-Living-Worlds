package org.l2jmobius.gameserver.fermata.chat;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * The shared body of {@code FD:0002} and {@code FD:000A}. {@link #parse} refuses a malformed layout, which closes the connection. {@link #isValid} is the text rule: a well-formed line that breaks it is dropped silently.
 */
public final class LinkedChatRequest
{
	public static final int KIND_ITEM = 0;
	public static final int KIND_SKILL = 1;
	
	public static final int ITEM_MIN_PAYLOAD_LENGTH = 16;
	public static final int LINKED_MIN_PAYLOAD_LENGTH = 17;
	public static final int MAX_PAYLOAD_LENGTH = 512;
	
	private static final int MAX_TARGET_LENGTH = 32;
	/** Highest Interlude chat channel the original request accepts (CRITICAL_ANNOUNCE). */
	private static final int MAX_CHANNEL = 18;
	/** The whisper channel, ChatType.WHISPER. */
	private static final int WHISPER_CHANNEL = 2;
	
	private final int _channel;
	private final String _text;
	private final String _target;
	private final int[] _kinds;
	private final int[] _ids;
	
	private LinkedChatRequest(int channel, String text, String target, int[] kinds, int[] ids)
	{
		_channel = channel;
		_text = text;
		_target = target;
		_kinds = kinds;
		_ids = ids;
	}
	
	/**
	 * @param payload the bytes after the envelope
	 * @param typedLinks {@code true} for the {@code FD:000A} grammar {@code (C kind, D id)}, {@code false} for the {@code FD:0002} grammar {@code D id}
	 * @return the request, or {@code null} when the layout is malformed
	 */
	public static LinkedChatRequest parse(byte[] payload, boolean typedLinks)
	{
		final ByteBuffer data = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN);
		try
		{
			final int channel = data.getInt();
			final String text = readString(data);
			final String target = readString(data);
			if ((text == null) || (target == null))
			{
				return null;
			}
			
			final int count = Short.toUnsignedInt(data.getShort());
			if ((count < 1) || (count > LinkedChatLine.MAX_LINKS) || (data.remaining() != (count * (typedLinks ? 5 : 4))))
			{
				return null;
			}
			
			final int[] kinds = new int[count];
			final int[] ids = new int[count];
			for (int index = 0; index < count; index++)
			{
				if (typedLinks)
				{
					kinds[index] = Byte.toUnsignedInt(data.get());
					if (kinds[index] > KIND_SKILL)
					{
						return null;
					}
				}
				
				ids[index] = data.getInt();
				if (typedLinks && (ids[index] <= 0))
				{
					return null;
				}
			}
			
			return new LinkedChatRequest(channel, text, target, kinds, ids);
		}
		catch (BufferUnderflowException e)
		{
			return null;
		}
	}
	
	/**
	 * @param data the input
	 * @return the zero-terminated UTF-16 string, or {@code null} if it is unterminated or has an unpaired surrogate
	 */
	private static String readString(ByteBuffer data)
	{
		final StringBuilder result = new StringBuilder();
		while (data.remaining() >= Character.BYTES)
		{
			final char character = data.getChar();
			if (character == 0)
			{
				return result.toString();
			}
			
			if (Character.isHighSurrogate(character))
			{
				if (data.remaining() < Character.BYTES)
				{
					return null;
				}
				
				final char low = data.getChar();
				if (!Character.isLowSurrogate(low))
				{
					return null;
				}
				
				result.append(character).append(low);
			}
			else if (Character.isLowSurrogate(character))
			{
				return null;
			}
			else
			{
				result.append(character);
			}
		}
		
		return null;
	}
	
	/**
	 * @return {@code true} if the channel, Tell target, placeholder count and link identities are acceptable
	 */
	public boolean isValid()
	{
		if (_text.isEmpty() || (_text.length() > LinkedChatLine.MAX_TEXT_LENGTH) || (_channel < 0) || (_channel > MAX_CHANNEL))
		{
			return false;
		}
		
		if ((_target.length() > MAX_TARGET_LENGTH) || (_target.indexOf(LinkedChatLine.PLACEHOLDER) >= 0))
		{
			return false;
		}
		
		if ((_channel == WHISPER_CHANNEL) == _target.isEmpty())
		{
			return false;
		}
		
		int placeholders = 0;
		for (int index = 0; index < _text.length(); index++)
		{
			if (_text.charAt(index) == LinkedChatLine.PLACEHOLDER)
			{
				placeholders++;
			}
		}
		
		if (placeholders != _ids.length)
		{
			return false;
		}
		
		for (int index = 0; index < _ids.length; index++)
		{
			if (_ids[index] <= 0)
			{
				return false;
			}
			
			for (int other = 0; other < index; other++)
			{
				if ((_kinds[index] == _kinds[other]) && (_ids[index] == _ids[other]))
				{
					return false;
				}
			}
		}
		
		return true;
	}
	
	public int getChannel()
	{
		return _channel;
	}
	
	public String getText()
	{
		return _text;
	}
	
	public String getTarget()
	{
		return _target;
	}
	
	public int[] getKinds()
	{
		return _kinds;
	}
	
	public int[] getIds()
	{
		return _ids;
	}
}
