package org.l2jmobius.gameserver.managers;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The "move" order: a party phantom, Living Population bot or support buddy standing in the leader's way steps off
 * the leader's walking line so the leader can get past. Pure rules (phrase matching and the side-step geometry),
 * without native actor dependencies, so they can be tested on their own.
 */
public final class PhantomMoveAside
{
	/** How far from the leader's walking line a member steps. */
	public static final int LATERAL = 150;
	/** How long the follow logic leaves a member at its side-step spot before it tracks the leader again. */
	public static final long HOLD_MS = 3000;
	/** Members farther than this from the leader are not in the way (travelling bots, a camp puller) and stay put. */
	public static final int RANGE = 600;

	private static final Pattern MOVE = Pattern.compile("\\bmove\\b");
	// "move out" breaks a camp and "move to <place>" is a travel order: both keep their own handlers.
	private static final Pattern OTHER_MOVE_ORDER = Pattern.compile("\\bmove\\s+(?:out|to)\\b");
	private static final Pattern NEGATED = Pattern.compile("\\b(?:don't|dont|do\\s+not|no|never|stop)\\s+(?:please\\s+)?mov(?:e|ing)\\b");
	private static final Pattern PHRASES = Pattern.compile("\\b(?:make\\s+way|step\\s+aside|step\\s+away|out\\s+of\\s+(?:the|my)\\s+way|let\\s+me\\s+(?:pass|through|by)|(?:you're|youre|you\\s+are|ur|u\\s+r)\\s+blocking|blocking\\s+(?:me|my\\s+way|the\\s+way))\\b");

	private PhantomMoveAside()
	{
	}

	/** {@code true} when the line asks the party to get out of the leader's way. */
	public static boolean isRequest(String message)
	{
		if (message == null)
		{
			return false;
		}
		final String text = message.toLowerCase(Locale.ROOT).replace('’', '\'');
		if (NEGATED.matcher(text).find() || OTHER_MOVE_ORDER.matcher(text).find())
		{
			return false;
		}
		return MOVE.matcher(text).find() || PHRASES.matcher(text).find();
	}

	/**
	 * Two side-step spots for a member at ({@code mx}, {@code my}) when the leader at ({@code px}, {@code py}) faces
	 * {@code heading} (the client heading, 0 to 65535). Each spot keeps the member's distance along the leader's line
	 * and puts it {@link #LATERAL} to one side of it. The first spot is on the side the member already leans to, so it
	 * takes the short way; the second is the other side, for when a wall blocks the first.
	 * @return {@code {{x1, y1}, {x2, y2}}}
	 */
	public static int[][] sideSpots(int px, int py, int heading, int mx, int my)
	{
		final double angle = (heading & 0xFFFF) * ((2 * Math.PI) / 65536);
		final double ax = Math.cos(angle);
		final double ay = Math.sin(angle);
		final double dx = mx - px;
		final double dy = my - py;
		// Distance along the leader's line, never behind the leader's own position.
		final double along = Math.max(0, (dx * ax) + (dy * ay));
		final double cross = (ax * dy) - (ay * dx); // > 0: the member is to the left of the line
		final int side = (cross >= 0) ? 1 : -1;
		final double lx = -ay; // unit vector to the left of the line
		final double ly = ax;
		final double bx = px + (ax * along);
		final double by = py + (ay * along);
		return new int[][]
		{
			{
				(int) Math.round(bx + (lx * side * LATERAL)),
				(int) Math.round(by + (ly * side * LATERAL))
			},
			{
				(int) Math.round(bx - (lx * side * LATERAL)),
				(int) Math.round(by - (ly * side * LATERAL))
			}
		};
	}
}
