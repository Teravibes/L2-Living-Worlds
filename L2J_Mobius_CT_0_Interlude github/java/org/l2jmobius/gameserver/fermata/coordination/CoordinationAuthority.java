package org.l2jmobius.gameserver.fermata.coordination;

import org.l2jmobius.gameserver.fermata.coordination.CoordinationState.Point;

/**
 * One atomic scope mutation. The service resolves world identities only after authority passes.
 */
public final class CoordinationAuthority
{
	public interface Resolver
	{
		/**
		 * @param objectId the requested object id
		 * @return the exact currently selected, visible, known world identity, or {@code null}
		 */
		Object target(int objectId);
		
		/**
		 * @param point the requested point
		 * @return the validated ground point, or {@code null}
		 */
		Point ground(Point point);
	}
	
	public record Change(int outcome, boolean changed, Object markedIdentity)
	{
	}
	
	private CoordinationAuthority()
	{
	}
	
	public static Change apply(CoordinationState state, CoordinationWire.Request request, long epoch, int leaderId, int editorId, boolean observer, Resolver resolver)
	{
		if (request.epoch() != epoch)
		{
			return new Change(CoordinationWire.STALE_SCOPE, false, null);
		}
		
		if ((editorId <= 0) || observer || ((leaderId != editorId) && ((request.operation() == 7) || !state.membersCanEdit())))
		{
			return new Change(CoordinationWire.NOT_LEADER, false, null);
		}
		
		switch (request.operation())
		{
			case 1:
			{
				final Object identity = resolver.target(request.targetId());
				if (identity == null)
				{
					return new Change(CoordinationWire.INVALID_TARGET, false, null);
				}
				
				return new Change(CoordinationWire.ACCEPTED, state.toggle(request.slot(), request.targetId(), identity), identity);
			}
			case 2:
			{
				final Point point = resolver.ground(request.point());
				if (point == null)
				{
					return new Change(CoordinationWire.INVALID_LOCATION, false, null);
				}
				
				return new Change(CoordinationWire.ACCEPTED, state.place(request.slot(), point), null);
			}
			case 3:
			{
				return new Change(CoordinationWire.ACCEPTED, state.place(request.slot(), null), null);
			}
			case 4:
			{
				return new Change(CoordinationWire.ACCEPTED, state.clearTargets(), null);
			}
			case 5:
			{
				return new Change(CoordinationWire.ACCEPTED, state.clearLocations(), null);
			}
			case 6:
			{
				return new Change(CoordinationWire.ACCEPTED, state.clearAll(), null);
			}
			case 7:
			{
				return new Change(CoordinationWire.ACCEPTED, state.allowMembers(request.slot() == 1), null);
			}
			default:
			{
				return new Change(CoordinationWire.INVALID_MARKER, false, null);
			}
		}
	}
}
