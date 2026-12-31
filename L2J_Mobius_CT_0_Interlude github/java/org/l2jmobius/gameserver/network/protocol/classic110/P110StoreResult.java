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
package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * P110-INT-061: the Classic private store window stays open while the store is up and only updates the quantity left and
 * the revenue when the server reports each sale. Interlude has no such packet, so the window never moved. Layouts match
 * Mobius Classic 2.5 Zaken ExPrivateStoreBuyingResult (FE:1C5) and ExPrivateStoreSellingResult (FE:1C6): D item object id,
 * Q count, then the other side's name in a fixed 24 character field.
 */
public final class P110StoreResult
{
	static final int BUYING_RESULT = 0x1C5;
	static final int SELLING_RESULT = 0x1C6;
	static final int NAME_FIELD_LENGTH = 24;
	
	private P110StoreResult()
	{
	}
	
	/** Tells a Classic seller that a buyer took count of the item from its sell store. */
	public static void sold(Player owner, int objectId, long count, String buyer)
	{
		send(owner, SELLING_RESULT, objectId, count, buyer);
	}
	
	/** Tells a Classic buy store owner that a seller filled count of the line. */
	public static void bought(Player owner, int objectId, long count, String seller)
	{
		send(owner, BUYING_RESULT, objectId, count, seller);
	}
	
	private static void send(Player owner, int id, int objectId, long count, String name)
	{
		if ((owner == null) || (count < 1) || !owner.hasClassicClient())
		{
			return;
		}
		owner.sendPacket(packet(id, objectId, count, name));
	}
	
	static P110ServerPacket packet(int id, int objectId, long count, String name)
	{
		return new P110ServerPacket()
		{
			@Override
			public void writeImpl(GameClient client, WritableBuffer buffer)
			{
				buffer.writeByte(0xFE);
				buffer.writeShort(id);
				buffer.writeInt(objectId);
				buffer.writeLong(count);
				final String value = (name == null) ? "" : name;
				final int length = Math.min(value.length(), NAME_FIELD_LENGTH - 1);
				for (int i = 0; i < length; i++)
				{
					buffer.writeShort(value.charAt(i));
				}
				for (int i = length; i < NAME_FIELD_LENGTH; i++)
				{
					buffer.writeShort(0);
				}
			}
		};
	}
}
