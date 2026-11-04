package org.l2jmobius.gameserver.fermata.coordination;

import java.util.Arrays;

/**
 * Fixed-size ephemeral state of one scope. The scope monitor serializes every access.
 */
public final class CoordinationState
{
	public record Point(int x, int y, int z)
	{
	}
	
	private final int[] _targets = new int[16];
	private final Object[] _identities = new Object[16];
	private final Point[] _locations = new Point[8];
	private final long[] _locationRevisions = new long[8];
	private long _revision;
	private boolean _membersCanEdit;
	
	public boolean membersCanEdit()
	{
		return _membersCanEdit;
	}
	
	public boolean allowMembers(boolean allowed)
	{
		if (_membersCanEdit == allowed)
		{
			return false;
		}
		
		_membersCanEdit = allowed;
		_revision++;
		return true;
	}
	
	/**
	 * Takes over another state's markers, keeping the identities so a true despawn still clears them. The caller holds both scope monitors.
	 * @param source the state to copy from
	 */
	public void adoptMarkers(CoordinationState source)
	{
		System.arraycopy(source._targets, 0, _targets, 0, 16);
		System.arraycopy(source._identities, 0, _identities, 0, 16);
		System.arraycopy(source._locations, 0, _locations, 0, 8);
		_revision++;
		for (int i = 0; i < 8; i++)
		{
			_locationRevisions[i] = _locations[i] == null ? 0 : _revision;
		}
	}
	
	public long revision()
	{
		return _revision;
	}
	
	public void leadershipChanged()
	{
		_revision++;
	}
	
	public int[] targetIds()
	{
		return _targets.clone();
	}
	
	/**
	 * @param afterRevision locations placed at or before this revision are hidden
	 * @return the eight location slots as this recipient sees them
	 */
	public Point[] locations(long afterRevision)
	{
		final Point[] result = _locations.clone();
		for (int i = 0; i < 8; i++)
		{
			if (_locationRevisions[i] <= afterRevision)
			{
				result[i] = null;
			}
		}
		
		return result;
	}
	
	public boolean containsTarget(int id)
	{
		for (int target : _targets)
		{
			if (target == id)
			{
				return true;
			}
		}
		
		return false;
	}
	
	public boolean toggle(int mark, int id, Object identity)
	{
		if ((mark < 0) || (mark >= 16) || (id <= 0) || (identity == null))
		{
			throw new IllegalArgumentException("Invalid target mark");
		}
		
		if ((_targets[mark] == id) && (_identities[mark] == identity))
		{
			_targets[mark] = 0;
			_identities[mark] = null;
		}
		else
		{
			for (int i = 0; i < 16; i++)
			{
				if (_targets[i] == id)
				{
					_targets[i] = 0;
					_identities[i] = null;
				}
			}
			
			_targets[mark] = id;
			_identities[mark] = identity;
		}
		
		_revision++;
		return true;
	}
	
	public boolean despawn(int id, Object identity)
	{
		for (int i = 0; i < 16; i++)
		{
			if ((_targets[i] == id) && (_identities[i] == identity))
			{
				_targets[i] = 0;
				_identities[i] = null;
				_revision++;
				return true;
			}
		}
		
		return false;
	}
	
	public boolean place(int color, Point point)
	{
		if ((color < 0) || (color >= 8))
		{
			throw new IllegalArgumentException("Invalid location color");
		}
		
		if ((_locations[color] == null) && (point == null))
		{
			return false;
		}
		
		_locations[color] = point;
		_locationRevisions[color] = ++_revision;
		return true;
	}
	
	public boolean clearTargets()
	{
		boolean changed = false;
		for (int target : _targets)
		{
			changed |= target != 0;
		}
		
		if (changed)
		{
			Arrays.fill(_targets, 0);
			Arrays.fill(_identities, null);
			_revision++;
		}
		
		return changed;
	}
	
	public boolean clearLocations()
	{
		boolean changed = false;
		for (Point point : _locations)
		{
			changed |= point != null;
		}
		
		if (changed)
		{
			Arrays.fill(_locations, null);
			Arrays.fill(_locationRevisions, 0);
			_revision++;
		}
		
		return changed;
	}
	
	public boolean clearAll()
	{
		return clearTargets() | clearLocations();
	}
}
