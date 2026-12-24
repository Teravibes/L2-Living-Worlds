/*
 * This file is part of the L2J Mobius project.
 * 
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.model.actor.appearance;

import org.l2jmobius.gameserver.model.StatSet;

/**
 * Hairstyles, hair colors and faces that only the Classic client has. Kept in character variables beside the original look, which Interlude clients keep seeing.
 */
public final class ClassicLook
{
	public static final String HAIR = "visualHairId";
	public static final String COLOR = "visualHairColorId";
	public static final String FACE = "visualFaceId";
	
	private ClassicLook()
	{
	}
	
	public static boolean isHair(int id)
	{
		return ((id >= 10001) && (id <= 10015) && (id != 10012)) || ((id >= 15001) && (id <= 15003));
	}
	
	public static boolean isColor(int hairId, int colorId)
	{
		final boolean tenColors = (hairId == 10003) || (hairId == 10004) || (hairId == 10011) || (hairId == 10013);
		return isHair(hairId) && (colorId >= 101) && (colorId <= (tenColors ? 110 : 101));
	}
	
	public static boolean isFace(int id)
	{
		return (id >= 20001) && (id <= 20006);
	}
	
	/** @return the hair id to send: the Classic one if the variables hold a valid one, else the original. {@code vars} may be null. */
	public static int hair(StatSet vars, int original)
	{
		final int hair = vars == null ? 0 : vars.getInt(HAIR, 0);
		return isHair(hair) ? hair : original;
	}
	
	/** A Classic hair always goes with one of its own colors (101, which every hair has, if none fits). */
	public static int color(StatSet vars, int original)
	{
		final int hair = hair(vars, 0);
		if (hair == 0)
		{
			return original;
		}
		
		final int color = vars.getInt(COLOR, 0);
		return isColor(hair, color) ? color : 101;
	}
	
	public static int face(StatSet vars, int original)
	{
		final int face = vars == null ? 0 : vars.getInt(FACE, 0);
		return isFace(face) ? face : original;
	}
}
