package org.l2jmobius.gameserver.fermata.warehouse;

import java.io.ByteArrayOutputStream;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Canonical bodies of {@code FD:0016} (request) and {@code FD:001E} (reply). All integers are little endian and fixed width. Quantities stay 64 bit on the
 * wire; the Mobius side bounds them to {@code int} in {@link WarehouseVisitActions}.
 */
public final class WarehouseWire
{
	public static final int REPLY_OPCODE = 0x001E;

	public static final int MIN_REQUEST = 33;
	public static final int MAX_REQUEST = 16384;
	public static final int MAX_REPLY = 65520;
	public static final int MAX_ITEMS = 8192;
	public static final int PAGE_ITEMS = 128;
	public static final int MAX_TRANSFERS = 1024;

	public static final int INSPECT = 1;
	public static final int DEPOSIT = 2;
	public static final int WITHDRAW = 4;
	public static final int ORGANIZE = 8;
	public static final int HISTORY = 16;

	public static final int STACKABLE = 1;
	public static final int ELIGIBLE = 2;

	private static final int MAX_TABS = 20;
	private static final int MAX_HISTORY_ROWS = 50;

	private WarehouseWire()
	{
	}

	public interface Operation
	{
	}

	public record Refresh() implements Operation
	{
	}

	public record Close() implements Operation
	{
	}

	public record Create(String name) implements Operation
	{
	}

	public record Rename(int tab, String name) implements Operation
	{
	}

	public record Delete(int tab) implements Operation
	{
	}

	public record Reorder(List<Integer> tabs) implements Operation
	{
	}

	public record Assign(int object, int tab) implements Operation
	{
	}

	public record Deposit(long fee, List<Transfer> items) implements Operation
	{
	}

	public record Withdraw(List<Transfer> items) implements Operation
	{
	}

	/** Direction: 0 deposit, 1 withdrawal, 2 both. */
	public record History(long before, long fromMs, long untilMs, int direction, String player, String item) implements Operation
	{
	}

	public record Transfer(int object, long quantity)
	{
	}

	public record Request(long session, long request, long view, long revision, Operation operation)
	{
	}

	public record Tab(int id, String name)
	{
	}

	public record ItemRow(int object, int item, long quantity, int enchant, int type1, int type2, int custom1, int custom2, int bodyPart, int augmentation, int flags, int tab)
	{
	}

	public record Snapshot(long view, long revision, int kind, int owner, int keeper, int permissions, int capacity, int inventoryCapacity, long weight, long maxWeight, long adena, long fee, long quantityMax, int inventoryTotal, int storedTotal, List<Tab> tabs)
	{
	}

	public record HistoryRow(long id, int player, String playerName, int item, String itemName, long quantity, boolean withdrawal, long timestampMs)
	{
	}

	/** Ordinals are the wire values. */
	public enum Status
	{
		APPLIED,
		STALE,
		DENIED,
		INVALID,
		PENDING,
		FAILED,
		THROTTLED
	}

	public interface Body
	{
	}

	public record SnapshotPage(Snapshot metadata, int side, int offset, List<ItemRow> items) implements Body
	{
	}

	public record Result(Status status) implements Body
	{
	}

	public record Closed(Status status) implements Body
	{
	}

	public record HistoryPage(long nextBefore, boolean more, List<HistoryRow> rows) implements Body
	{
	}

	/**
	 * @param bytes the request body after the sub-opcode
	 * @return the decoded request
	 * @throws IllegalArgumentException on anything non-canonical, which is a protocol error
	 */
	public static Request request(byte[] bytes)
	{
		if (bytes.length > MAX_REQUEST)
		{
			throw invalid();
		}

		try
		{
			final ByteBuffer in = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
			final long session = number(in, false);
			final long request = number(in, false);
			final long view = number(in, true);
			final long revision = number(in, true);
			final int op = byteValue(in);
			if ((op >= 2) && (op <= 8) && ((view == 0) || (revision == 0)))
			{
				throw invalid();
			}

			final Operation operation = operation(in, op);
			if (in.hasRemaining())
			{
				throw invalid();
			}

			return new Request(session, request, view, revision, operation);
		}
		catch (BufferUnderflowException e)
		{
			throw invalid();
		}
	}

	private static Operation operation(ByteBuffer in, int op)
	{
		switch (op)
		{
			case 0:
			{
				return new Refresh();
			}
			case 1:
			{
				return new Close();
			}
			case 2:
			{
				return new Create(text(in, 32, false));
			}
			case 3:
			{
				final int tab = id(in);
				return new Rename(tab, text(in, 32, false));
			}
			case 4:
			{
				return new Delete(id(in));
			}
			case 5:
			{
				final int count = count(in, MAX_TABS, 4);
				final List<Integer> ids = new ArrayList<>(count);
				for (int i = 0; i < count; i++)
				{
					final int value = id(in);
					if (ids.contains(value))
					{
						throw invalid();
					}

					ids.add(value);
				}
				return new Reorder(List.copyOf(ids));
			}
			case 6:
			{
				final int object = id(in);
				final int tab = in.getInt();
				if (tab < 0)
				{
					throw invalid();
				}
				return new Assign(object, tab);
			}
			case 7:
			{
				final long fee = number(in, true);
				return new Deposit(fee, transfers(in));
			}
			case 8:
			{
				return new Withdraw(transfers(in));
			}
			case 9:
			{
				final long before = number(in, true);
				final long from = number(in, true);
				final long until = number(in, false);
				final int direction = byteValue(in);
				if ((from > until) || (direction > 2))
				{
					throw invalid();
				}

				final String player = text(in, 32, true);
				final String item = text(in, 128, true);
				return new History(before, from, until, direction, player, item);
			}
			default:
			{
				throw invalid();
			}
		}
	}

	private static List<Transfer> transfers(ByteBuffer in)
	{
		final int count = count(in, MAX_TRANSFERS, 12);
		if (count == 0)
		{
			throw invalid();
		}

		final List<Transfer> rows = new ArrayList<>(count);
		final Set<Integer> seen = new HashSet<>();
		for (int i = 0; i < count; i++)
		{
			final int object = id(in);
			if (!seen.add(object))
			{
				throw invalid();
			}

			rows.add(new Transfer(object, number(in, false)));
		}
		return List.copyOf(rows);
	}

	private static IllegalArgumentException invalid()
	{
		return new IllegalArgumentException("Malformed warehouse record");
	}

	private static int id(ByteBuffer in)
	{
		final int value = in.getInt();
		if (value <= 0)
		{
			throw invalid();
		}
		return value;
	}

	private static long number(ByteBuffer in, boolean zero)
	{
		final long value = in.getLong();
		if ((value < 0) || (!zero && (value == 0)))
		{
			throw invalid();
		}
		return value;
	}

	private static int word(ByteBuffer in)
	{
		return Short.toUnsignedInt(in.getShort());
	}

	private static int byteValue(ByteBuffer in)
	{
		return Byte.toUnsignedInt(in.get());
	}

	private static int count(ByteBuffer in, int maximum, int minimumBytes)
	{
		final int value = word(in);
		if ((value > maximum) || ((value * minimumBytes) > in.remaining()))
		{
			throw invalid();
		}
		return value;
	}

	private static String text(ByteBuffer in, int maximum, boolean empty)
	{
		final int length = word(in);
		if ((length > (maximum * 4)) || (length > in.remaining()))
		{
			throw invalid();
		}

		final ByteBuffer bytes = in.slice();
		bytes.limit(length);
		in.position(in.position() + length);

		final String value;
		try
		{
			value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(bytes).toString();
		}
		catch (CharacterCodingException e)
		{
			throw invalid();
		}

		if ((value.length() > maximum) || (!empty && (value.isEmpty() || !value.equals(value.strip()))))
		{
			throw invalid();
		}

		if (value.codePoints().anyMatch(c -> Character.isISOControl(c) || ((c >= 0x200b) && (c <= 0x200f)) || ((c >= 0x202a) && (c <= 0x202e)) || ((c >= 0x2060) && (c <= 0x206f)) || (c == 0xfeff)))
		{
			throw invalid();
		}

		return value;
	}

	/**
	 * @param session the visit token
	 * @param request the answered request, 0 for an unsolicited update
	 * @param body the reply body
	 * @return the encoded reply, without the {@code 0xFD} envelope
	 */
	public static byte[] encode(long session, long request, Body body)
	{
		final Writer out = new Writer();
		out.number(session);
		out.number(request);
		if (body instanceof SnapshotPage page)
		{
			out.byteValue(0);
			out.snapshot(page.metadata());
			out.byteValue(page.side());
			out.word(page.offset());
			out.count(page.items().size(), PAGE_ITEMS);
			for (ItemRow row : page.items())
			{
				out.integer(row.object());
				out.integer(row.item());
				out.number(row.quantity());
				out.word(row.enchant());
				out.word(row.type1());
				out.word(row.type2());
				out.word(row.custom1());
				out.word(row.custom2());
				out.integer(row.bodyPart());
				out.integer(row.augmentation());
				out.byteValue(row.flags());
				out.integer(row.tab());
			}
		}
		else if (body instanceof Result result)
		{
			out.byteValue(1);
			out.byteValue(result.status().ordinal());
		}
		else if (body instanceof Closed closed)
		{
			out.byteValue(3);
			out.byteValue(closed.status().ordinal());
		}
		else if (body instanceof HistoryPage page)
		{
			out.byteValue(2);
			out.number(page.nextBefore());
			out.byteValue(page.more() ? 1 : 0);
			out.count(page.rows().size(), MAX_HISTORY_ROWS);
			for (HistoryRow row : page.rows())
			{
				out.number(row.id());
				out.integer(row.player());
				out.text(row.playerName(), 32);
				out.integer(row.item());
				out.text(row.itemName(), 256);
				out.number(row.quantity());
				out.byteValue(row.withdrawal() ? 1 : 0);
				out.number(row.timestampMs());
			}
		}
		else
		{
			throw invalid();
		}

		final byte[] bytes = out._bytes.toByteArray();
		if (bytes.length > MAX_REPLY)
		{
			throw invalid();
		}
		return bytes;
	}

	private static final class Writer
	{
		final ByteArrayOutputStream _bytes = new ByteArrayOutputStream();

		void byteValue(int value)
		{
			_bytes.write(value);
		}

		void word(int value)
		{
			if ((value < 0) || (value > 65535))
			{
				throw invalid();
			}

			byteValue(value);
			byteValue(value >>> 8);
		}

		void integer(int value)
		{
			for (int i = 0; i < 4; i++)
			{
				byteValue(value >>> (i * 8));
			}
		}

		void number(long value)
		{
			for (int i = 0; i < 8; i++)
			{
				byteValue((int) (value >>> (i * 8)));
			}
		}

		void text(String value, int maximum)
		{
			if (value.length() > maximum)
			{
				throw invalid();
			}

			final byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
			word(encoded.length);
			_bytes.writeBytes(encoded);
		}

		void count(int size, int maximum)
		{
			if (size > maximum)
			{
				throw invalid();
			}

			word(size);
		}

		void snapshot(Snapshot metadata)
		{
			number(metadata.view());
			number(metadata.revision());
			byteValue(metadata.kind());
			integer(metadata.owner());
			integer(metadata.keeper());
			byteValue(metadata.permissions());
			integer(metadata.capacity());
			integer(metadata.inventoryCapacity());
			number(metadata.weight());
			number(metadata.maxWeight());
			number(metadata.adena());
			number(metadata.fee());
			number(metadata.quantityMax());
			word(metadata.inventoryTotal());
			word(metadata.storedTotal());
			count(metadata.tabs().size(), MAX_TABS);
			for (Tab tab : metadata.tabs())
			{
				integer(tab.id());
				text(tab.name(), 32);
			}
		}
	}
}
