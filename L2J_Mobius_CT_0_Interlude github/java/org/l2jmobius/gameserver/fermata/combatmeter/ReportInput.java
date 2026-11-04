package org.l2jmobius.gameserver.fermata.combatmeter;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Canonical upload cursor over the client's re-encoded {@code .fermata-fight.json} body. A small strict pull parser, so the pack needs no new library: at most 2 MiB, depth 12, 600,000 tokens, strings of 320 and names of 32 UTF-16 units, numbers of 10 characters. Fields are read in one fixed order, which
 * excludes duplicate keys. No JSON tree, polymorphic binding, URL, file path or class name is accepted.
 */
final class ReportInput implements AutoCloseable
{
	static final int MAX_BYTES = 2 * 1024 * 1024;
	static final BigInteger ZERO = BigInteger.ZERO;
	static final BigInteger MAX = BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE);
	
	enum JsonToken
	{
		START_OBJECT, END_OBJECT, START_ARRAY, END_ARRAY, PROPERTY_NAME, VALUE_STRING, VALUE_NUMBER_INT, VALUE_TRUE, VALUE_FALSE, VALUE_NULL
	}
	
	static final class Invalid extends IllegalArgumentException
	{
		private static final long serialVersionUID = 1L;
		
		Invalid()
		{
			super("Invalid combat report");
		}
	}
	
	/** Strict pull parser. Canonical input has no insignificant whitespace; the constructor of {@link ReportInput} has already refused any. */
	static final class Parser
	{
		private static final int MAX_DEPTH = 12;
		private static final int MAX_TOKENS = 600_000;
		private static final int MAX_STRING = 320;
		private static final int MAX_NAME = 32;
		private static final int MAX_NUMBER = 10;
		private final byte[] _bytes;
		private final boolean[] _objects = new boolean[MAX_DEPTH + 1];
		private int _depth;
		private int _position;
		private int _tokens;
		private JsonToken _current;
		private String _text;
		private String _name;
		private boolean _started;
		
		Parser(byte[] bytes)
		{
			_bytes = bytes;
		}
		
		JsonToken currentToken()
		{
			return _current;
		}
		
		String currentName()
		{
			return _name;
		}
		
		String getString()
		{
			return _text;
		}
		
		long getLongValue()
		{
			return Long.parseLong(_text);
		}
		
		JsonToken nextToken()
		{
			require(++_tokens <= MAX_TOKENS);
			if (_started && (_depth == 0))
			{
				require(_position == _bytes.length);
				_current = null;
				return null;
			}
			if (!_started)
			{
				_started = true;
				return value();
			}
			final boolean object = _objects[_depth];
			final byte next = peek();
			if (object)
			{
				if (_current == JsonToken.PROPERTY_NAME)
				{
					require(next == ':');
					_position++;
					return value();
				}
				if (_current == JsonToken.START_OBJECT)
				{
					return next == '}' ? close(JsonToken.END_OBJECT) : name();
				}
				if (next == '}')
				{
					return close(JsonToken.END_OBJECT);
				}
				require(next == ',');
				_position++;
				return name();
			}
			if (_current == JsonToken.START_ARRAY)
			{
				return next == ']' ? close(JsonToken.END_ARRAY) : value();
			}
			if (next == ']')
			{
				return close(JsonToken.END_ARRAY);
			}
			require(next == ',');
			_position++;
			return value();
		}
		
		private byte peek()
		{
			require(_position < _bytes.length);
			return _bytes[_position];
		}
		
		private JsonToken close(JsonToken token)
		{
			_position++;
			_depth--;
			_current = token;
			return token;
		}
		
		private JsonToken open(JsonToken token, boolean object)
		{
			require(_depth < MAX_DEPTH);
			_position++;
			_objects[++_depth] = object;
			_current = token;
			return token;
		}
		
		private JsonToken name()
		{
			require(peek() == '"');
			_name = string(MAX_NAME);
			_current = JsonToken.PROPERTY_NAME;
			return _current;
		}
		
		private JsonToken value()
		{
			final byte next = peek();
			switch (next)
			{
				case '{':
					{
						return open(JsonToken.START_OBJECT, true);
					}
				case '[':
					{
						return open(JsonToken.START_ARRAY, false);
					}
				case '"':
					{
						_text = string(MAX_STRING);
						_current = JsonToken.VALUE_STRING;
						return _current;
					}
				case 't':
					{
						return literal("true", JsonToken.VALUE_TRUE);
					}
				case 'f':
					{
						return literal("false", JsonToken.VALUE_FALSE);
					}
				case 'n':
					{
						return literal("null", JsonToken.VALUE_NULL);
					}
				default:
					{
						return number();
					}
			}
		}
		
		private JsonToken literal(String word, JsonToken token)
		{
			require((_position + word.length()) <= _bytes.length);
			for (int index = 0; index < word.length(); index++)
			{
				require(_bytes[_position + index] == word.charAt(index));
			}
			_position += word.length();
			_text = word;
			_current = token;
			return token;
		}
		
		private JsonToken number()
		{
			final int start = _position;
			if (peek() == '-')
			{
				_position++;
			}
			final int digits = _position;
			while ((_position < _bytes.length) && (_bytes[_position] >= '0') && (_bytes[_position] <= '9'))
			{
				_position++;
			}
			require((_position > digits) && ((_position - start) <= MAX_NUMBER));
			require((_bytes[digits] != '0') || ((_position - digits) == 1));
			_text = new String(_bytes, start, _position - start, StandardCharsets.US_ASCII);
			_current = JsonToken.VALUE_NUMBER_INT;
			return _current;
		}
		
		private String string(int maximum)
		{
			final int start =++_position;
			boolean escaped = false;
			while (true)
			{
				require(_position < _bytes.length);
				final byte value = _bytes[_position];
				if (value == '"')
				{
					break;
				}
				if (value == '\\')
				{
					escaped = true;
					_position++;
				}
				_position++;
			}
			String result = new String(_bytes, start, _position - start, StandardCharsets.UTF_8);
			if (escaped)
			{
				result = result.replace("\\\"", "\"").replace("\\\\", "\\");
			}
			_position++;
			require(result.length() <= maximum);
			return result;
		}
	}
	
	final Parser _parser;
	private final byte[] _bytes;
	
	ReportInput(byte[] bytes)
	{
		require((bytes.length > 0) && (bytes.length <= MAX_BYTES));
		_bytes = bytes;
		// Canonical UTF-8 JSON has no insignificant whitespace or alternate string escapes. All version-one strings forbid controls; serde emits only quote/backslash escapes.
		boolean quoted = false;
		for (int index = 0; index < bytes.length; index++)
		{
			final int value = bytes[index] & 255;
			if (value == '"')
			{
				quoted = !quoted;
			}
			else if (quoted && (value == '\\'))
			{
				require((++index < bytes.length) && ((bytes[index] == '"') || (bytes[index] == '\\')));
			}
			else
			{
				require(quoted ? value >= 32 : (value > 32) && (value < 128));
			}
		}
		require(!quoted);
		// Reject malformed UTF-8 first with a fixed small output buffer, so the hashed bytes and decoded display text cannot disagree.
		final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
		final ByteBuffer input = ByteBuffer.wrap(bytes);
		final CharBuffer output = CharBuffer.allocate(512);
		while (true)
		{
			final CoderResult result = decoder.decode(input, output, true);
			require(!result.isError());
			if (result.isUnderflow())
			{
				break;
			}
			output.clear();
		}
		_parser = new Parser(bytes);
	}
	
	static void require(boolean condition)
	{
		if (!condition)
		{
			throw new Invalid();
		}
	}
	
	void expect(JsonToken token)
	{
		require(_parser.nextToken() == token);
	}
	
	void field(String name)
	{
		expect(JsonToken.PROPERTY_NAME);
		require(name.equals(_parser.currentName()));
	}
	
	void object()
	{
		expect(JsonToken.START_OBJECT);
	}
	
	void end()
	{
		expect(JsonToken.END_OBJECT);
	}
	
	void array()
	{
		expect(JsonToken.START_ARRAY);
	}
	
	boolean item()
	{
		return _parser.nextToken() != JsonToken.END_ARRAY;
	}
	
	void current(JsonToken token)
	{
		require(_parser.currentToken() == token);
	}
	
	BigInteger decimal()
	{
		expect(JsonToken.VALUE_STRING);
		return decimalValue();
	}
	
	BigInteger decimal(String key)
	{
		field(key);
		return decimal();
	}
	
	BigInteger optional(String key)
	{
		field(key);
		if (_parser.nextToken() == JsonToken.VALUE_NULL)
		{
			return null;
		}
		current(JsonToken.VALUE_STRING);
		return decimalValue();
	}
	
	private BigInteger decimalValue()
	{
		final String value = _parser.getString();
		require((value.length() > 0) && (value.length() <= 20));
		require((value.length() == 1) || (value.charAt(0) != '0'));
		for (int index = 0; index < value.length(); index++)
		{
			require((value.charAt(index) >= '0') && (value.charAt(index) <= '9'));
		}
		final BigInteger result = new BigInteger(value);
		require(result.compareTo(MAX) <= 0);
		return result;
	}
	
	long integer(long max)
	{
		expect(JsonToken.VALUE_NUMBER_INT);
		return currentInteger(max);
	}
	
	long integer(String key, long max)
	{
		field(key);
		return integer(max);
	}
	
	private long currentInteger(long max)
	{
		require(_parser.getString().charAt(0) != '-');
		final long value = _parser.getLongValue();
		require((value >= 0) && (value <= max));
		return value;
	}
	
	void nullableInteger(String key, long max)
	{
		field(key);
		if (_parser.nextToken() != JsonToken.VALUE_NULL)
		{
			current(JsonToken.VALUE_NUMBER_INT);
			currentInteger(max);
		}
	}
	
	boolean bool(String key)
	{
		field(key);
		final JsonToken token = _parser.nextToken();
		require((token == JsonToken.VALUE_TRUE) || (token == JsonToken.VALUE_FALSE));
		return token == JsonToken.VALUE_TRUE;
	}
	
	String string()
	{
		expect(JsonToken.VALUE_STRING);
		return _parser.getString();
	}
	
	int choice(String key, String ... choices)
	{
		field(key);
		return choiceValue(string(), choices);
	}
	
	static int choiceValue(String value, String ... choices)
	{
		for (int index = 0; index < choices.length; index++)
		{
			if (choices[index].equals(value))
			{
				return index;
			}
		}
		throw new Invalid();
	}
	
	String name(String key)
	{
		field(key);
		final String name = string();
		require((name.codePointCount(0, name.length()) <= 80) && name.codePoints().anyMatch(c -> !Character.isWhitespace(c) && !Character.isSpaceChar(c)));
		for (int index = 0; index < name.length(); index++)
		{
			final char value = name.charAt(index);
			require(!Character.isISOControl(value));
			if (Character.isHighSurrogate(value))
			{
				require((++index < name.length()) && Character.isLowSurrogate(name.charAt(index)));
			}
			else
			{
				require(!Character.isLowSurrogate(value));
			}
		}
		return name;
	}
	
	byte[] bytes(String key, int size)
	{
		field(key);
		array();
		final byte[] value = new byte[size];
		for (int index = 0; index < size; index++)
		{
			value[index] = (byte) integer(255);
		}
		expect(JsonToken.END_ARRAY);
		return value;
	}
	
	/** Call after validating schema/digest/measurement keys. That canonical envelope prefix contains no objects or free text: its second opening brace is the measurement start. */
	int measurementStart()
	{
		for (int index = 1; index < _bytes.length; index++)
		{
			if (_bytes[index] == '{')
			{
				return index;
			}
		}
		throw new Invalid();
	}
	
	void eof()
	{
		require(_parser.nextToken() == null);
	}
	
	@Override
	public void close()
	{
	}
	
	static BigInteger add(BigInteger a, BigInteger b)
	{
		final BigInteger sum = a.add(b);
		require(sum.compareTo(MAX) <= 0);
		return sum;
	}
	
	static boolean positive(BigInteger value)
	{
		return value.signum() > 0;
	}
	
	static void lessEqual(BigInteger a, BigInteger b)
	{
		require(a.compareTo(b) <= 0);
	}
}
