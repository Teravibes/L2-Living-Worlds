package org.l2jmobius.gameserver.fermata.targetframe;

import java.util.List;

import org.l2jmobius.commons.network.WritableBuffer;

/**
 * A frozen, recipient-filtered view. Hidden resources carry 0/0, ratio modes carry basis points and never raw totals.
 */
public record TargetFrameView(boolean inspect, boolean dead, int level, int classId, Resource cp, Resource hp, Resource mp, int inspection, List<Equipment> equipment)
{
	public static final int INSPECTION_NONE = 0;
	public static final int INSPECTION_PERMITTED = 1;
	public static final int INSPECTION_REFUSED = 2;
	public static final int HIDDEN_CLASS = 65535;
	public static final int MAX_EQUIPMENT = 17;
	
	private static final int RATIO_MAXIMUM = 10000;
	
	public static final Resource HIDDEN_RESOURCE = new Resource(TargetFramePolicy.HIDDEN, 0, 0);
	
	public record Resource(int format, int current, int maximum)
	{
		/**
		 * @param format the policy mode
		 * @param current the current amount
		 * @param maximum the maximum amount
		 * @return what this recipient may see
		 */
		public static Resource disclose(int format, double current, int maximum)
		{
			if ((format == TargetFramePolicy.HIDDEN) || (maximum <= 0))
			{
				return HIDDEN_RESOURCE;
			}
			
			final int bounded = (int) Math.max(0, Math.min(maximum, current));
			if (format <= TargetFramePolicy.PERCENT)
			{
				return new Resource(format, (int) Math.round(((double) bounded / maximum) * RATIO_MAXIMUM), RATIO_MAXIMUM);
			}
			
			return new Resource(format, bounded, maximum);
		}
		
		void write(WritableBuffer buffer)
		{
			buffer.writeByte(format);
			buffer.writeInt(current);
			buffer.writeInt(maximum);
		}
	}
	
	public record Equipment(int slot, int itemId, int enchant)
	{
	}
	
	/**
	 * Writes the canonical 35 to 154-byte view.
	 * @param buffer the outgoing packet
	 */
	public void write(WritableBuffer buffer)
	{
		buffer.writeByte((inspect ? 1 : 0) | (dead ? 2 : 0));
		buffer.writeShort(level);
		buffer.writeShort(classId);
		cp.write(buffer);
		hp.write(buffer);
		mp.write(buffer);
		buffer.writeByte(inspection);
		buffer.writeByte(equipment.size());
		buffer.writeByte(0);
		for (Equipment item : equipment)
		{
			buffer.writeByte(item.slot());
			buffer.writeInt(item.itemId());
			buffer.writeShort(item.enchant());
		}
	}
}
