package org.l2jmobius.gameserver.fermata.combatmeter;

/**
 * Measurement-v1 fixed-point conversion. The authority is the exact binary64 input, not a
 * displayed integer or independently rounded hit. These helpers never change gameplay HP.
 * Invalid input returns a sentinel outside the supported signed endpoint domain; callers must
 * close/mark numeric coverage instead of serializing it as an amount. No per-call allocation.
 */
public final class HealthUnits
{
	public static final long INVALID = Long.MIN_VALUE;
	public static final long PER_HP = 1L << 20;
	public static final double MAX_POINT_HP = 8589934591.0;
	
	private HealthUnits()
	{
	}
	
	/** Supports virtual negative unclamped endpoints as well as actual nonnegative health. */
	public static long point(double hp)
	{
		if (!Double.isFinite(hp) || Math.abs(hp) > MAX_POINT_HP)
		{
			return INVALID;
		}
		return Math.round(Math.scalb(hp, 20));
	}
	
	/** Actual health endpoints must be nonnegative. Negative zero is equivalent to zero HP. */
	public static long health(double hp)
	{
		return hp < 0 ? INVALID : point(hp);
	}
	
	/**
	 * Directional applied damage from committed endpoints. A reversed setter is an adjustment,
	 * not negative damage. Adjacent valid losses telescope because endpoints are quantized first.
	 */
	public static long loss(double before, double after)
	{
		final long first = health(before), last = health(after);
		return first == INVALID || last == INVALID || after > before ? INVALID : first - last;
	}
	
	/** Effective eligible gain from committed endpoints, with reversed writes rejected. */
	public static long gain(double before, double after)
	{
		return loss(after, before);
	}
	
	/** Normalized resolved request, retaining fractional endpoint rounding across overkill. */
	public static long damageRequest(double before, double resolved)
	{
		if (!Double.isFinite(resolved) || resolved < 0)
		{
			return INVALID;
		}
		final long first = health(before), virtual = point(before - resolved);
		return first == INVALID || virtual == INVALID ? INVALID : first - virtual;
	}
	
	/** Eligible additive healing attempt, including a full-overheal early return. */
	public static long healingRequest(double before, double attempted)
	{
		if (!Double.isFinite(attempted) || attempted < 0)
		{
			return INVALID;
		}
		final long first = health(before), virtual = point(before + attempted);
		return first == INVALID || virtual == INVALID ? INVALID : virtual - first;
	}
	
	/**
	 * Unapplied request units only when the caller has confirmed the relevant eligibility/clamp
	 * and exact expected pre-state. Caller distinguishes lethal overkill from prevented damage,
	 * and additive overheal from redistribution. A concurrent adjustment makes waste unavailable.
	 */
	public static long waste(long request, long applied, double expectedBefore, double committedBefore)
	{
		if (request < 0 || applied < 0 || request < applied || !Double.isFinite(expectedBefore) || expectedBefore < 0 || expectedBefore != committedBefore)
		{
			return INVALID;
		}
		return request - applied;
	}
}
