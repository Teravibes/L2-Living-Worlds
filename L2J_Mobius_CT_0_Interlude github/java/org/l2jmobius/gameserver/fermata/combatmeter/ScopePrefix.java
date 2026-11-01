package org.l2jmobius.gameserver.fermata.combatmeter;

import java.util.ArrayList;
import java.util.LinkedHashMap;

/** Worker-owned metadata/lifecycle prefix. It contains no combat amounts or personal totals.
 * Late observers see precisely this drained prefix, including the original closing deadline.
 */
final class ScopePrefix implements TelemetryBatch.Metadata
{
	private final LinkedHashMap<Long, TelemetryBatch.Actor> _actors = new LinkedHashMap<>();
	private final LinkedHashMap<Integer, TelemetryBatch.Ability> _abilities = new LinkedHashMap<>();
	private long _after, _time, _deadline;
	private int _engagements;
	private final boolean[] _engagedActors = new boolean[CombatScope.MAX_ACTORS + 1];
	private boolean _ongoing;
	private byte[] _cached;
	
	@Override
	public TelemetryBatch.Actor actor(long id)
	{
		return _actors.get(id);
	}
	
	@Override
	public TelemetryBatch.Ability ability(int id)
	{
		return _abilities.get(id);
	}
	
	long after()
	{
		return _after;
	}
	
	void accept(long[] rows, int count, TelemetryBatch.Metadata source)
	{
		for (int index = 0; index < count; index++)
		{
			final int offset = index * CaptureQueue.FIELDS;
			if (CaptureQueue.sequence(rows[offset]) != _after + 1)
			{
				throw new IllegalArgumentException("Noncontiguous combat prefix");
			}
			_after++;
			_time = CaptureQueue.timestamp(rows[offset]);
			if (_ongoing && _deadline != 0 && _time >= _deadline)
			{
				_ongoing = false;
				_deadline = 0;
			}
			final long kind = rows[offset + 1], a = rows[offset + 2];
			final int tag = (int) (kind & 255);
			switch (tag)
			{
				case 0 ->
				{
					if (_actors.size() == CombatScope.MAX_ACTORS || _actors.putIfAbsent(a, source.actor(a)) != null)
					{
						throw new IllegalArgumentException("Duplicate combat actor");
					}
				}
				case 1 ->
				{
					if (_abilities.size() == CombatScope.MAX_ABILITIES || _abilities.putIfAbsent((int) a, source.ability((int) a)) != null)
					{
						throw new IllegalArgumentException("Duplicate combat ability");
					}
				}
				case 2 -> hostile();
				case 3 ->
				{
					if (((kind >>> 8) & 255) == HealthCapture.DAMAGE)
					{
						hostile();
					}
				}
				case 5, 6 ->
				{
					final var actor = _actors.get(a);
					if (actor == null)
					{
						throw new IllegalArgumentException("Unknown combat lifecycle actor");
					}
					_actors.put(a, new TelemetryBatch.Actor(actor.id(), actor.objectId(), actor.lifetime(), actor.owner(), actor.role(), actor.classId(), tag == 5, actor.name()));
				}
				case 11 ->
				{
					if (a <= 0 || a > CombatScope.MAX_ACTORS || _actors.get(a) == null || _actors.get(a).role() != 2 || rows[offset + 3] < 0 || rows[offset + 3] > 1)
					{
						throw new IllegalArgumentException("Invalid NPC engagement edge");
					}
					boolean active = rows[offset + 3] == 1;
					int next = _engagements + (active == _engagedActors[(int) a] ? 0 : active ? 1 : -1);
					_engagedActors[(int) a] = active;
					if (_ongoing && next != _engagements)
					{
						_deadline = next == 0 ? _time + 5000 : 0;
					}
					_engagements = next;
					rows[offset + 1] = 7;
					rows[offset + 2] = next;
					rows[offset + 3] = 0;
				}
				case 7 ->
				{
					if (a < 0 || a > 65535)
					{
						throw new IllegalArgumentException("Invalid combat engagement count");
					}
					if (_ongoing && _engagements != a)
					{
						_deadline = a == 0 ? _time + 5000 : 0;
					}
					_engagements = (int) a;
				}
				default ->
				{
				}
			}
		}
		_cached = null;
	}
	
	private void hostile()
	{
		_ongoing = true;
		_deadline = _engagements == 0 ? _time + 5000 : 0;
	}
	
	byte[] snapshot(byte[] server, long anchor)
	{
		if (_cached == null)
		{
			_cached = SubscriptionWire.snapshot(server, CombatIdentity.incarnation(), anchor, _after, _time, _engagements, _ongoing, _deadline, new ArrayList<>(_actors.values()), new ArrayList<>(_abilities.values()));
		}
		return _cached;
	}
}
