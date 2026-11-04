package org.l2jmobius.gameserver.fermata.atlas;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.fermata.atlas.FermataAtlasCatalog.EntryData;
import org.l2jmobius.gameserver.fermata.atlas.FermataAtlasCatalog.SpawnLocation;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0011}: one monster's static stats and spawn locations. It never carries whether a raid boss is alive.
 */
public class NpcAtlasEntry extends FermataServerPacket
{
	private final int _revision;
	private final int _npcId;
	private final EntryData _entry;
	
	public NpcAtlasEntry(int revision, int npcId, EntryData entry)
	{
		super(0x0011);
		_revision = revision;
		_npcId = npcId;
		_entry = entry;
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeInt(_revision);
		buffer.writeInt(_npcId);
		buffer.writeByte(_entry.level());
		buffer.writeByte(_entry.flags());
		buffer.writeInt(_entry.hp());
		buffer.writeInt(_entry.mp());
		buffer.writeInt(_entry.pAtk());
		buffer.writeInt(_entry.pDef());
		buffer.writeInt(_entry.mAtk());
		buffer.writeInt(_entry.mDef());
		buffer.writeInt(_entry.atkSpd());
		buffer.writeInt(_entry.exp());
		buffer.writeInt(_entry.sp());
		buffer.writeInt(_entry.aggroRange());
		buffer.writeInt(_entry.respawnSeconds());
		buffer.writeShort(_entry.locations().size());
		for (SpawnLocation location : _entry.locations())
		{
			buffer.writeInt(location.x());
			buffer.writeInt(location.y());
			buffer.writeInt(location.z());
			buffer.writeShort(location.spawnCount());
			buffer.writeShort(0);
		}
	}
}
