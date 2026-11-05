package org.l2jmobius.gameserver.fermata.crafting;

import java.util.Collection;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.item.recipe.RecipeList;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x001D}: the asking character's learned recipes and craft skill levels.
 */
public class CraftingStatus extends FermataServerPacket
{
	/** A longer book is reported as unknown, never as a truncated list. */
	public static final int MAX_LEARNED = 1024;
	public static final int STATUS_KNOWN = 0;
	public static final int STATUS_UNAVAILABLE = 1;
	public static final int FLAG_DWARVEN_COMPLETE = 1;
	public static final int FLAG_COMMON_COMPLETE = 2;
	
	private static final int[] NONE = new int[0];
	
	private final int _request;
	private final int _status;
	private final int _revision;
	private final int _flags;
	private final int _dwarvenLevel;
	private final int _commonLevel;
	private final int[] _dwarven;
	private final int[] _common;
	
	private CraftingStatus(int request, int status, int revision, int flags, int dwarvenLevel, int commonLevel, int[] dwarven, int[] common)
	{
		super(0x001D);
		_request = request;
		_status = status;
		_revision = revision;
		_flags = flags;
		_dwarvenLevel = dwarvenLevel;
		_commonLevel = commonLevel;
		_dwarven = dwarven;
		_common = common;
	}
	
	public static CraftingStatus known(int request, int revision, int dwarvenLevel, int commonLevel, Collection<RecipeList> dwarven, Collection<RecipeList> common)
	{
		final int[] dwarvenIds = learned(dwarven);
		final int[] commonIds = learned(common);
		final int flags = (dwarvenIds == null ? 0 : FLAG_DWARVEN_COMPLETE) | (commonIds == null ? 0 : FLAG_COMMON_COMPLETE);
		return new CraftingStatus(request, STATUS_KNOWN, revision, flags, Math.clamp(dwarvenLevel, 0, 255), Math.clamp(commonLevel, 0, 255), dwarvenIds == null ? NONE : dwarvenIds, commonIds == null ? NONE : commonIds);
	}
	
	public static CraftingStatus unavailable(int request)
	{
		return new CraftingStatus(request, STATUS_UNAVAILABLE, 0, 0, 0, 0, NONE, NONE);
	}
	
	/** Each book is published ascending or not at all. */
	private static int[] learned(Collection<RecipeList> recipes)
	{
		final int[] sorted = recipes.stream().mapToInt(RecipeList::getId).filter(id -> id > 0).sorted().distinct().toArray();
		return sorted.length > MAX_LEARNED ? null : sorted;
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeShort(_request);
		buffer.writeByte(_status);
		buffer.writeInt(_revision);
		buffer.writeByte(_flags);
		buffer.writeByte(_dwarvenLevel);
		buffer.writeByte(_commonLevel);
		buffer.writeShort(_dwarven.length);
		buffer.writeShort(_common.length);
		for (int id : _dwarven)
		{
			buffer.writeInt(id);
		}
		
		for (int id : _common)
		{
			buffer.writeInt(id);
		}
	}
}
