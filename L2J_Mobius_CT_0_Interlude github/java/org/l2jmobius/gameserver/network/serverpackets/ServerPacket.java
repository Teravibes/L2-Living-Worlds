/*
 * Copyright (c) 2013 L2jMobius
 * 
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 * 
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 * 
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package org.l2jmobius.gameserver.network.serverpackets;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.commons.network.internal.InternalWritableBuffer;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.commons.network.WritablePacket;
import org.l2jmobius.commons.util.TraceUtil;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.PacketLogger;
import org.l2jmobius.gameserver.fermata.spectate.SpectateManager;

/**
 * @author Mobius
 */
public abstract class ServerPacket extends WritablePacket<GameClient>
{

	/** Fresh logical-packet serialization for verified adapters, without the broadcast wire cache. */
	public final void writeLegacyForAdapter(GameClient client, WritableBuffer buffer) throws Exception
	{
		writeImpl(client, buffer);
	}

	@Override
	protected boolean write(GameClient client, WritableBuffer buffer)
	{
		final GameClient c = client;
		if ((c == null) || c.isDetached() || (c.getConnectionState() == ConnectionState.DISCONNECTED))
		{
			return true; // Disconnected client.
		}
		
		try
		{
			writeImpl(c, buffer);
			return true;
		}
		catch (Exception e)
		{
			PacketLogger.warning("Error writing packet " + this + " to client (" + e.getMessage() + ") " + c + "]]");
			PacketLogger.warning(TraceUtil.getStackTrace(e));
		}
		
		return false;
	}
	
	public void runImpl(Player player)
	{
	}
	
	/**
	 * Fermata observation capture. Every packet for every client passes here once its bytes exist, including a broadcast served from its cache, and before the client encrypts them. Anyone who is not being watched pays one null check.
	 */
	@Override
	public InternalWritableBuffer writeData(GameClient client) throws Exception
	{
		if ((client != null) && (client.getProtocolProfile() == ProtocolProfile.CLASSIC_110))
			return org.l2jmobius.gameserver.network.protocol.classic110.P110PacketWriter.writeData(this, client);
		if ((this instanceof org.l2jmobius.gameserver.network.protocol.classic110.P110ServerPacket))
		{
			throw new IllegalArgumentException("Classic packet sent to Interlude");
		}
		final InternalWritableBuffer buffer = super.writeData(client);
		final Player player = client.getPlayer();
		if (player != null)
		{
			final SpectateManager.Feed feed = player.getFermataFeed();
			if (feed != null)
			{
				feed.capture(buffer);
			}
		}
		
		return buffer;
	}
	
	/**
	 * Serializes a fresh packet as the given recipient without queueing it, for an observation snapshot.
	 * @param recipient the client the bytes are written for
	 * @return the packet's bytes, starting at its opcode
	 */
	public final byte[] fermataSnapshot(GameClient recipient)
	{
		final InternalWritableBuffer buffer = InternalWritableBuffer.dynamicOf(recipient.getResourcePool(), getClass());
		try
		{
			buffer.position(0);
			writeImpl(recipient, buffer);
			buffer.mark();
			return copyBytes(buffer, 0, buffer.limit());
		}
		catch (RuntimeException e)
		{
			throw e;
		}
		catch (Exception e)
		{
			throw new IllegalStateException("Could not serialize " + this, e);
		}
		finally
		{
			buffer.releaseResources();
		}
	}
	
	/**
	 * Copies part of a written buffer. Only Fermata observation uses it, so the byte by byte copy costs nothing for other players.
	 * @param buffer the written buffer
	 * @param start the first index
	 * @param end the index after the last byte
	 * @return the bytes
	 */
	public static byte[] copyBytes(WritableBuffer buffer, int start, int end)
	{
		final byte[] bytes = new byte[Math.max(0, end - start)];
		for (int i = 0; i < bytes.length; i++)
		{
			bytes[i] = buffer.readByte(start + i);
		}
		
		return bytes;
	}
	
	protected abstract void writeImpl(GameClient client, WritableBuffer buffer) throws Exception;
}
