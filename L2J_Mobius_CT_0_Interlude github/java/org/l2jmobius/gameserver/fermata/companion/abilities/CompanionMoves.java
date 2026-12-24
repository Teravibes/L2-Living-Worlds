package org.l2jmobius.gameserver.fermata.companion.abilities;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.instance.Door;
import org.l2jmobius.gameserver.model.actor.instance.SiegeFlag;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.fermata.companion.wire.FlyToLocation;
import org.l2jmobius.gameserver.network.serverpackets.ValidateLocation;
import org.l2jmobius.gameserver.fermata.companion.hooks.MovementSafety;

/**
 * Every companion dash, bound, pull, push and dart. Destinations are planned with {@link MovementSafety} (the geodata path walked cell by cell,
 * the starting floor kept, no restricted-zone boundary crossed, the closest valid point when blocked); nothing is ever lifted, and a destination
 * stops short of a creature only by the mover's own arrival tolerance, never at another creature's collision cylinder (actors pass through each
 * other). The planning is pure and takes the safety service, so tests drive it with their own terrain.
 */
public final class CompanionMoves
{
	/** How long the client's flight plays before the server re-validates the position. */
	static final long ARRIVAL_MS = 300;

	private static volatile MovementSafety _safety;

	private CompanionMoves()
	{
	}

	/**
	 * @return The live movement safety (tests may swap it).
	 */
	static MovementSafety safety()
	{
		final MovementSafety safety = _safety;
		return (safety != null) ? safety : MovementSafety.world();
	}

	
	/**
	 * A rush toward a target that stops {@code arrival} short of it (the mover's own arrival tolerance).
	 * @param safety : The movement safety.
	 * @param from : Where the mover stands.
	 * @param target : Where the target stands.
	 * @param arrival : How short of the target the rush stops.
	 * @param maxDistance : The farthest the rush goes.
	 * @return The last safe point of the rush (the start when nothing is to be covered or the first step is refused).
	 */
	public static Location dash(MovementSafety safety, Location from, Location target, double arrival, double maxDistance)
	{
		final double dx = target.getX() - from.getX();
		final double dy = target.getY() - from.getY();
		final double distance = Math.hypot(dx, dy);
		if (distance <= arrival + 1)
		{
			return new Location(from.getX(), from.getY(), from.getZ());
		}

		final double travel = Math.min(distance - arrival, maxDistance);
		return safety.walk(from, (int) Math.round(from.getX() + dx / distance * travel), (int) Math.round(from.getY() + dy / distance * travel));
	}

	/**
	 * A bound back to the owner's side: the point {@code offset} from the owner toward where the mover stands.
	 * @param safety : The movement safety.
	 * @param from : Where the mover stands.
	 * @param owner : Where the owner stands.
	 * @param offset : How far beside the owner.
	 * @return The last safe point of the bound.
	 */
	public static Location besideOwner(MovementSafety safety, Location from, Location owner, double offset)
	{
		final double dx = from.getX() - owner.getX();
		final double dy = from.getY() - owner.getY();
		final double distance = Math.hypot(dx, dy);
		final double ux = (distance < 1) ? 1 : dx / distance;
		final double uy = (distance < 1) ? 0 : dy / distance;
		return safety.walk(from, (int) Math.round(owner.getX() + ux * offset), (int) Math.round(owner.getY() + uy * offset));
	}

	/**
	 * A pull along the ground toward the puller.
	 * @param safety : The movement safety.
	 * @param target : Where the pulled creature stands.
	 * @param puller : Where the puller stands.
	 * @param distance : How far to pull it.
	 * @return The last safe point of the pull.
	 */
	public static Location pull(MovementSafety safety, Location target, Location puller, double distance)
	{
		final double dx = puller.getX() - target.getX();
		final double dy = puller.getY() - target.getY();
		final double length = Math.hypot(dx, dy);
		if (length < 1 || distance <= 0)
		{
			return new Location(target.getX(), target.getY(), target.getZ());
		}

		final double travel = Math.min(distance, length);
		return safety.walk(target, (int) Math.round(target.getX() + dx / length * travel), (int) Math.round(target.getY() + dy / length * travel));
	}

	/**
	 * A push along the ground away from a source.
	 * @param safety : The movement safety.
	 * @param target : Where the pushed creature stands.
	 * @param source : Where the push comes from.
	 * @param distance : How far to push it.
	 * @return The last safe point of the push.
	 */
	public static Location push(MovementSafety safety, Location target, Location source, double distance)
	{
		final double dx = target.getX() - source.getX();
		final double dy = target.getY() - source.getY();
		final double length = Math.hypot(dx, dy);
		if (length < 1)
		{
			return safety.push(target, 1, 0, distance);
		}

		return safety.push(target, dx / length, dy / length, distance);
	}

	/**
	 * Slip Away: dart up to {@code max} in the first direction, starting away from the threat and turning 45 degrees each way, whose safe walk
	 * covers at least {@code min}.
	 * @param safety : The movement safety.
	 * @param from : Where the dart starts.
	 * @param awayX : The X of the direction away from the threat (any length; zero for none).
	 * @param awayY : The Y of that direction.
	 * @param min : The shortest dart that counts.
	 * @param max : The dart's length.
	 * @return The landing, or null when every direction is blocked.
	 */
	public static Location slip(MovementSafety safety, Location from, double awayX, double awayY, double min, double max)
	{
		final double base = (Math.hypot(awayX, awayY) < 1e-9) ? 0 : Math.atan2(awayY, awayX);
		final int[] turns = { 0, 1, -1, 2, -2, 3, -3, 4 };
		for (int turn : turns)
		{
			final double angle = base + Math.toRadians(45 * turn);
			final Location reached = safety.walk(from, (int) Math.round(from.getX() + Math.cos(angle) * max), (int) Math.round(from.getY() + Math.sin(angle) * max));
			if (distance(from, reached) >= min)
			{
				return reached;
			}
		}
		return null;
	}

	/**
	 * @param a : A point.
	 * @param b : Another point.
	 * @return Their distance on the ground plane.
	 */
	public static double distance(Location a, Location b)
	{
		return Math.hypot(a.getX() - b.getX(), a.getY() - b.getY());
	}

	/**
	 * @param creature : A creature.
	 * @return Its position as a new location.
	 */
	static Location position(Creature creature)
	{
		return new Location(creature.getX(), creature.getY(), creature.getZ());
	}

	/**
	 * @param creature : A creature a pull or push would move.
	 * @return True unless it is a raid creature, a door, a flag or a companion whose passive keeps it in place (Steady Hooves).
	 */
	static boolean isMovable(Creature creature)
	{
		return !(creature.isRaid() || creature.isRaidMinion()) && !(creature instanceof Door) && !(creature instanceof SiegeFlag) && !CompanionKit.is(creature, CompanionKit.BUFFALO);
	}

	/**
	 * Show a move on every client and commit it on the server: the flight plays from the old position, the server position is the destination
	 * at once, and the position is re-validated once the flight has played.
	 * @param creature : The moving creature.
	 * @param to : The destination (from {@link MovementSafety}).
	 * @param type : The flight ({@code CHARGE} for a rush, {@code THROW_HORIZONTAL} for a pull or push, {@code DUMMY} for a dart).
	 */
	static void move(Creature creature, Location to, FlyToLocation.FlyType type)
	{
		move(creature, to, new FlyToLocation(creature, to.getX(), to.getY(), to.getZ(), type), ARRIVAL_MS);
	}

	/** The same move with a flight the caller built (from the creature's position before this call) and its own arrival time. */
	public static void move(Creature creature, Location to, FlyToLocation flight, long arrivalMs)
	{
		if (to.getX() == creature.getX() && to.getY() == creature.getY())
		{
			return;
		}

		creature.stopMove(null);
		creature.broadcastPacket(flight);
		creature.setXYZ(to.getX(), to.getY(), to.getZ());
		creature.revalidateZone(true);
		ThreadPool.schedule(() ->
		{
			if (creature.isSpawned() && creature.getX() == to.getX() && creature.getY() == to.getY())
			{
				creature.broadcastPacket(new ValidateLocation(creature));
			}
		}, arrivalMs);
	}
}
