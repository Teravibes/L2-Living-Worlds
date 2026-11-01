package org.l2jmobius.gameserver.fermata.combatmeter;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.fermata.chat.LinkedChatService;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Fermata {@code 0xFD:0x0103}: a chat line with 1-4 typed references, at least one of them a fight. Fight references carry only server UUID and opaque handle; the archive supplies every caption and provenance field.
 */
public class RequestFightChat extends ClientPacket
{
	private final int _length;
	private Request _request;
	
	record Reference(int kind, int id, byte[] server, byte[] handle)
	{
	}
	
	record Request(int channel, String text, String target, List<Reference> references)
	{
	}
	
	public RequestFightChat(int length)
	{
		_length = length;
	}
	
	@Override
	protected void readImpl()
	{
		if ((_length >= 14) && (_length <= 512))
		{
			_request = decode(ByteBuffer.wrap(readBytes(_length)).order(ByteOrder.LITTLE_ENDIAN));
		}
	}
	
	static Request decode(ByteBuffer data)
	{
		try
		{
			if (data.get() != 1)
			{
				return null;
			}
			final int channel = data.getInt();
			final String text = string(data, 100);
			final String target = string(data, 32);
			final int count = data.getShort() & 65535;
			if ((count < 1) || (count > 4))
			{
				return null;
			}
			final List<Reference> references = new ArrayList<>(count);
			boolean fight = false;
			for (int index = 0; index < count; index++)
			{
				final int kind = data.get() & 255;
				final Reference reference;
				if ((kind == 0) || (kind == 1))
				{
					final int id = data.getInt();
					if (id <= 0)
					{
						return null;
					}
					reference = new Reference(kind, id, null, null);
				}
				else if (kind == 2)
				{
					final byte[] server = new byte[16];
					final byte[] handle = new byte[16];
					data.get(server).get(handle);
					if (Arrays.equals(server, new byte[16]))
					{
						return null;
					}
					reference = new Reference(kind, 0, server, handle);
					fight = true;
				}
				else
				{
					return null;
				}
				for (Reference previous : references)
				{
					if ((previous.kind == reference.kind) && (previous.id == reference.id) && Arrays.equals(previous.server, reference.server) && Arrays.equals(previous.handle, reference.handle))
					{
						return null;
					}
				}
				references.add(reference);
			}
			if (!fight || data.hasRemaining() || !structurallyValid(text, channel, target, count))
			{
				return null;
			}
			return new Request(channel, text, target, List.copyOf(references));
		}
		catch (RuntimeException invalid)
		{
			return null;
		}
	}
	
	private static boolean structurallyValid(String text, int channel, String target, int count)
	{
		if (text.isEmpty() || (ChatType.findByClientId(channel) == null))
		{
			return false;
		}
		if (target.indexOf(FightChat.PLACEHOLDER) >= 0)
		{
			return false;
		}
		if ((channel == ChatType.WHISPER.getClientId()) ? target.isEmpty() : !target.isEmpty())
		{
			return false;
		}
		int placeholders = 0;
		for (int index = 0; index < text.length(); index++)
		{
			if (text.charAt(index) == FightChat.PLACEHOLDER)
			{
				placeholders++;
			}
		}
		return placeholders == count;
	}
	
	private static String string(ByteBuffer data, int maximum)
	{
		final StringBuilder value = new StringBuilder();
		while (true)
		{
			final char next = data.getChar();
			if (next == 0)
			{
				break;
			}
			if (value.length() == maximum)
			{
				throw new IllegalArgumentException();
			}
			value.append(next);
		}
		final String text = value.toString();
		for (int index = 0; index < text.length(); index++)
		{
			final char next = text.charAt(index);
			if (Character.isHighSurrogate(next))
			{
				if ((++index == text.length()) || !Character.isLowSurrogate(text.charAt(index)))
				{
					throw new IllegalArgumentException();
				}
			}
			else if (Character.isLowSurrogate(next))
			{
				throw new IllegalArgumentException();
			}
		}
		return text;
	}
	
	@Override
	protected void runImpl()
	{
		if (_request == null)
		{
			return;
		}
		final GameClient client = getClient();
		if ((client == null) || (client.getConnectionState() != ConnectionState.IN_GAME) || !client.hasFermataCapability(FermataProtocol.FIGHT_CHAT))
		{
			return;
		}
		final Player player = client.getPlayer();
		if ((player == null) || (player.getClient() != client))
		{
			return;
		}
		final List<FightChat.Snapshot> snapshots = resolveSnapshots(player, _request.references);
		if (snapshots == null)
		{
			return;
		}
		final FightChat linked = new FightChat(_request.text.replaceAll("\\\\n", ""), snapshots);
		if ((linked.getDisplayText().length() > 100) || (linked.getLegacyDisplayText().length() > 100))
		{
			return;
		}
		try (FightChat.Scope scope = FightChat.activate(linked))
		{
			LinkedChatService.route(player, linked.getDisplayText(), _request.channel, _request.target);
		}
	}
	
	/** Only the sender's inventory and learned skills resolve a link. A fight that does not resolve drops the message silently; resolution never reads the disk. */
	private static List<FightChat.Snapshot> resolveSnapshots(Player player, List<Reference> references)
	{
		final List<FightChat.Snapshot> snapshots = new ArrayList<>(Collections.nCopies(references.size(), null));
		final Set<Integer> items = new HashSet<>();
		for (int index = 0; index < references.size(); index++)
		{
			final Reference reference = references.get(index);
			switch (reference.kind)
			{
				case 2:
					{
						final FightLink fight = SharedReportService.resolve(reference.server, reference.handle);
						if (fight == null)
						{
							return null;
						}
						snapshots.set(index, FightChat.Snapshot.fight(fight));
						break;
					}
				case 0:
					{
						final Item item = player.getInventory().getItemByObjectId(reference.id);
						if ((item == null) || (item.getCount() <= 0) || !items.add(reference.id))
						{
							return null;
						}
						snapshots.set(index, FightChat.Snapshot.item(item));
						break;
					}
				default:
					{
						final Skill skill = player.getKnownSkill(reference.id);
						if ((skill == null) || (skill.getLevel() <= 0))
						{
							return null;
						}
						snapshots.set(index, FightChat.Snapshot.skill(skill));
						break;
					}
			}
		}
		return snapshots;
	}
}
