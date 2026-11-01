package org.l2jmobius.gameserver.fermata.partyloot;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/**
 * Canonical bounded body of RequestPartyLoot and PartyLootReply. Bodies start after the {@code 0xFD} envelope and sub-opcode.
 */
public final class LootWire
{
	public static final int REQUEST_OPCODE = 0x0017;
	public static final int REPLY_OPCODE = 0x001F;
	public static final int MAX_REQUEST = 63;
	public static final int MAX_BODY = 16384;
	
	public enum Status
	{
		CLOSED,
		DENIED,
		EXPIRED,
		RESNAPSHOT,
		UNAVAILABLE
	}
	
	public interface Operation
	{
	}
	
	public record Open() implements Operation
	{
	}
	
	public record Close() implements Operation
	{
	}
	
	public record Acknowledge(long sequence) implements Operation
	{
	}
	
	public record Details(Ledger.Key key, long through, long before) implements Operation
	{
	}
	
	public record Request(long token, long generation, Operation operation)
	{
	}
	
	private LootWire()
	{
	}
	
	private static long serial(ByteBuffer b, boolean zero)
	{
		final long value = b.getLong();
		if ((value < 0) || (!zero && (value == 0)))
		{
			throw new IllegalArgumentException("serial");
		}
		
		return value;
	}
	
	private static Ledger.Key readKey(ByteBuffer b)
	{
		final int recipient = b.getInt();
		final int item = b.getInt();
		final int enchant = Short.toUnsignedInt(b.getShort());
		return new Ledger.Key(recipient, new Ledger.Variant(item, enchant, b.getInt(), b.getInt(), b.getInt()));
	}
	
	/**
	 * @param bytes the request payload
	 * @return the validated request
	 * @throws IllegalArgumentException for any malformed request
	 */
	public static Request request(byte[] bytes)
	{
		if (bytes.length > MAX_REQUEST)
		{
			throw new IllegalArgumentException("request size");
		}
		
		try
		{
			final ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
			final long token = serial(b, false);
			final long generation = b.getLong();
			final Operation operation;
			switch (b.get())
			{
				case 0:
				{
					operation = new Open();
					break;
				}
				case 1:
				{
					operation = new Close();
					break;
				}
				case 2:
				{
					operation = new Acknowledge(serial(b, true));
					break;
				}
				case 3:
				{
					final Ledger.Key key = readKey(b);
					final long through = serial(b, true);
					final long before = serial(b, true);
					operation = new Details(key, through, before);
					break;
				}
				default:
				{
					throw new IllegalArgumentException("operation");
				}
			}
			
			final boolean open = operation instanceof Open;
			final boolean close = operation instanceof Close;
			if ((open && (generation != 0)) || (!open && !close && (generation == 0)) || b.hasRemaining() || ((operation instanceof Details) && (((Details) operation).before() > ((Details) operation).through())))
			{
				throw new IllegalArgumentException("request shape");
			}
			
			return new Request(token, generation, operation);
		}
		catch (BufferUnderflowException e)
		{
			throw new IllegalArgumentException("truncated request", e);
		}
	}
	
	private static ByteBuffer begin(long token, long generation, int kind)
	{
		if ((token <= 0) || ((kind != 3) && (generation == 0)))
		{
			throw new IllegalArgumentException("reply identity");
		}
		
		final ByteBuffer b = ByteBuffer.allocate(MAX_BODY).order(ByteOrder.LITTLE_ENDIAN);
		b.putLong(token).putLong(generation).put((byte) kind);
		return b;
	}
	
	private static byte[] finish(ByteBuffer b)
	{
		return Arrays.copyOf(b.array(), b.position());
	}
	
	private static void writeKey(ByteBuffer b, Ledger.Key key)
	{
		final Ledger.Variant variant = key.variant();
		b.putInt(key.recipient()).putInt(variant.item()).putShort((short) variant.enchant()).putInt(variant.augmentation()).putInt(variant.custom1()).putInt(variant.custom2());
	}
	
	private static void writeMember(ByteBuffer b, Ledger.Member member)
	{
		final byte[] name = member.name().getBytes(StandardCharsets.UTF_8);
		if (name.length > 128)
		{
			throw new IllegalArgumentException("name");
		}
		
		b.putInt(member.id()).put((byte) (member.present() ? 1 : 0)).putShort((short) name.length).put(name);
	}
	
	private static void writeTotal(ByteBuffer b, Ledger.Total total)
	{
		writeKey(b, total.key());
		b.putLong(total.amount()).putLong(total.receipts()).putLong(total.first()).putLong(total.last());
	}
	
	private static void writeReceipt(ByteBuffer b, Ledger.Receipt receipt)
	{
		b.putLong(receipt.sequence()).putLong(receipt.timeMillis());
		writeKey(b, receipt.key());
		b.putLong(receipt.amount()).putLong(receipt.total()).putLong(receipt.receipts()).put((byte) receipt.source().ordinal()).putInt(receipt.npcTemplate()).put((byte) receipt.destination().ordinal());
	}
	
	public static byte[] snapshot(long token, Ledger.Snapshot snapshot, int offset)
	{
		final int total = snapshot.members().size() + snapshot.totals().size();
		if ((offset < 0) || (offset > total))
		{
			throw new IllegalArgumentException("offset");
		}
		
		final int count = Math.min(Ledger.MAX_BATCH, total - offset);
		final ByteBuffer b = begin(token, snapshot.generation(), 0);
		b.putLong(snapshot.sequence()).putLong(snapshot.startedMillis()).putLong(snapshot.detailsAfter()).put((byte) snapshot.coverage().ordinal()).putShort((short) snapshot.members().size()).putShort((short) snapshot.totals().size()).putShort((short) offset).putShort((short) count);
		for (int i = offset; i < (offset + count); i++)
		{
			if (i < snapshot.members().size())
			{
				writeMember(b, snapshot.members().get(i));
			}
			else
			{
				writeTotal(b, snapshot.totals().get(i - snapshot.members().size()));
			}
		}
		
		return finish(b);
	}
	
	public static byte[] delta(long token, long generation, long detailsAfter, List<Ledger.Event> events)
	{
		if (events.isEmpty() || (events.size() > Ledger.MAX_BATCH))
		{
			throw new IllegalArgumentException("delta count");
		}
		
		final ByteBuffer b = begin(token, generation, 1);
		b.putLong(detailsAfter).putShort((short) events.size());
		for (Ledger.Event event : events)
		{
			if (event instanceof Ledger.Membership)
			{
				final Ledger.Membership membership = (Ledger.Membership) event;
				b.put((byte) 0).putLong(membership.sequence());
				writeMember(b, membership.member());
			}
			else if (event instanceof Ledger.Receipt)
			{
				b.put((byte) 1);
				writeReceipt(b, (Ledger.Receipt) event);
			}
			else
			{
				final Ledger.Stopped stopped = (Ledger.Stopped) event;
				b.put((byte) 2).putLong(stopped.sequence()).put((byte) stopped.reason().ordinal());
			}
		}
		
		return finish(b);
	}
	
	public static byte[] details(long token, long generation, Details request, long detailsAfter, List<Ledger.Receipt> rows)
	{
		if (rows.size() > Ledger.MAX_BATCH)
		{
			throw new IllegalArgumentException("details count");
		}
		
		final ByteBuffer b = begin(token, generation, 2);
		writeKey(b, request.key());
		b.putLong(request.through()).putLong(request.before()).putLong(detailsAfter).putShort((short) rows.size());
		for (Ledger.Receipt row : rows)
		{
			writeReceipt(b, row);
		}
		
		return finish(b);
	}
	
	public static byte[] end(long token, long generation, Status reason)
	{
		final ByteBuffer b = begin(token, generation, 3);
		b.put((byte) reason.ordinal());
		return finish(b);
	}
}
