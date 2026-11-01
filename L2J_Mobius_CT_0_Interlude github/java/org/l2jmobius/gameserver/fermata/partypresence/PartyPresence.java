package org.l2jmobius.gameserver.fermata.partypresence;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0048}: the frozen, bounded retained roster of the recipient's party. A queued snapshot that a newer one has replaced is written as a metadata-only header with no rows.
 */
public class PartyPresence extends FermataServerPacket
{
	public static final int OPCODE = 0x0048;
	public static final int MAX_BODY = 1024;
	public static final int HEADER = 26;
	
	private static final AtomicLong SERIAL = new AtomicLong();
	
	private final byte[] _body;
	private final AtomicBoolean _current;
	
	private PartyPresence(byte[] body, AtomicBoolean current)
	{
		super(OPCODE);
		_body = body;
		_current = current;
	}
	
	private static ByteBuffer header(Party party, int leader, int count)
	{
		return ByteBuffer.allocate(MAX_BODY).order(ByteOrder.LITTLE_ENDIAN).putLong(SERIAL.incrementAndGet()).putInt(party.getFermataId()).putLong(Math.max(1, party.rosterRevision())).putInt(leader).put((byte) party.getDistributionType().getId()).put((byte) count);
	}
	
	private static byte[] bytes(ByteBuffer buffer)
	{
		return Arrays.copyOf(buffer.array(), buffer.position());
	}
	
	private static boolean eligible(Player player)
	{
		final GameClient client = player.getClient();
		return (client != null) && !client.isDetached() && (client.getPlayer() == player) && client.hasFermataCapability(FermataProtocol.PARTY_PRESENCE);
	}
	
	/**
	 * Sends one frozen body to every connected member that negotiated the capability. Runs on every transition; a dormant party produces no output.
	 * @param party the party
	 */
	public static void publish(Party party)
	{
		boolean wanted = false;
		for (Player member : party.getMembers())
		{
			if (eligible(member))
			{
				wanted = true;
				break;
			}
		}
		
		if (!wanted)
		{
			// Older queued captures are still replaced, so a later snapshot stays the only current one.
			party.replacePresenceLease();
			return;
		}
		
		final List<PartyRoster.Member<Player>> members = party.rosterMembers();
		final ByteBuffer buffer = header(party, members.isEmpty() ? 0 : party.getLeaderObjectId(), members.size());
		for (PartyRoster.Member<Player> member : members)
		{
			final Player player = member.binding();
			final PartyRoster.Identity id = player == null ? member.identity() : PartyRetention.identity(player);
			final boolean online = member.connected() && Party.isConnected(player);
			final byte[] name = id.name().getBytes(StandardCharsets.UTF_8);
			if (name.length > 64)
			{
				throw new IllegalStateException("party name too long");
			}
			
			buffer.putInt(id.id()).putLong(member.generation()).put((byte) (online ? 1 : 0));
			buffer.putInt(id.classId()).putShort((short) id.level()).put((byte) id.race());
			if (online)
			{
				buffer.putInt((int) player.getCurrentHp()).putInt(player.getMaxHp()).putInt((int) player.getCurrentMp()).putInt(player.getMaxMp()).putInt((int) player.getCurrentCp()).putInt(player.getMaxCp());
			}
			else
			{
				for (int i = 0; i < 6; i++)
				{
					buffer.putInt(0);
				}
			}
			
			buffer.put((byte) name.length).put(name);
		}
		
		final PartyPresence packet = new PartyPresence(bytes(buffer), party.replacePresenceLease());
		for (Player member : party.getMembers())
		{
			if (eligible(member))
			{
				member.sendPacket(packet);
			}
		}
	}
	
	/**
	 * An explicit leave or kick sends the removed player an empty snapshot.
	 * @param player the removed player
	 * @param party the party they left
	 */
	public static void clear(Player player, Party party)
	{
		if (eligible(player))
		{
			player.sendPacket(new PartyPresence(bytes(header(party, 0, 0)), new AtomicBoolean(true)));
		}
	}
	
	/**
	 * Disband: every connected member gets the empty snapshot, and older queued captures stop being current.
	 * @param party the disbanding party
	 */
	public static void clearAll(Party party)
	{
		party.replacePresenceLease();
		for (Player member : party.getMembers())
		{
			clear(member, party);
		}
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		if (_current.get())
		{
			buffer.writeBytes(_body);
		}
		else
		{
			// Serial, party and revision survive; leader and count are zero.
			final byte[] clear = Arrays.copyOf(_body, HEADER);
			Arrays.fill(clear, 20, 24, (byte) 0);
			clear[25] = 0;
			buffer.writeBytes(clear);
		}
	}
}
