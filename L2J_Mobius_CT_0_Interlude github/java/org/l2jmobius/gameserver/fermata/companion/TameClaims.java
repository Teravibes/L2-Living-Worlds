package org.l2jmobius.gameserver.fermata.companion;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.model.actor.instance.Monster;

/**
 * Tame Beast reservations. The first tamer to start the channel on a wild incarnation claims it until the channel ends; a second tamer is refused with
 * {@code CLAIMED_BY_OTHER}. A claim lives in this map by the monster's object id (Mobius has no spare field on {@link Monster}) and needs no timer: a claim whose tamer is
 * no longer channelling at the target is stale and may be taken over; a fresh claim is honoured for a short grace while its cast starts.
 */
public final class TameClaims
{
	/** A claim is honoured this long after it was taken even before the claimant's cast shows (cast start and claim are not atomic). */
	public static final long GRACE_MS = 1500;
	
	public record Claim(int tamerId, int objectId, long since)
	{
	}
	
	/**
	 * Whether a tamer is channelling Tame Beast at a monster now (the world answers it from the player's current cast).
	 */
	@FunctionalInterface
	public interface Channelling
	{
		boolean test(int tamerId, Monster monster);
	}
	
	private static final Map<Integer, Claim> CLAIMS = new ConcurrentHashMap<>();
	
	private TameClaims()
	{
	}
	
	/**
	 * @return True when this tamer now holds the claim (newly or already); false while another tamer's live claim holds it.
	 */
	public static boolean tryClaim(Monster monster, int tamerId, long now, Channelling channelling)
	{
		final Claim mine = new Claim(tamerId, monster.getObjectId(), now);
		final Claim result = CLAIMS.compute(monster.getObjectId(), (id, current) -> (current != null) && (current.tamerId() != tamerId) && isLive(current, monster, now, channelling) ? current : mine);
		return result == mine;
	}
	
	public static boolean holds(Monster monster, int tamerId)
	{
		final Claim claim = CLAIMS.get(monster.getObjectId());
		return (claim != null) && (claim.tamerId() == tamerId);
	}
	
	public static boolean heldByOther(Monster monster, int tamerId, long now, Channelling channelling)
	{
		final Claim claim = CLAIMS.get(monster.getObjectId());
		return (claim != null) && (claim.tamerId() != tamerId) && isLive(claim, monster, now, channelling);
	}
	
	public static boolean isHeld(Monster monster, long now, Channelling channelling)
	{
		final Claim claim = CLAIMS.get(monster.getObjectId());
		return (claim != null) && isLive(claim, monster, now, channelling);
	}
	
	/**
	 * Release a tamer's claim (channel finished, refused or interrupted).
	 */
	public static void release(Monster monster, int tamerId)
	{
		CLAIMS.computeIfPresent(monster.getObjectId(), (id, claim) -> claim.tamerId() == tamerId ? null : claim);
	}
	
	private static boolean isLive(Claim claim, Monster monster, long now, Channelling channelling)
	{
		return ((now - claim.since()) < GRACE_MS) || channelling.test(claim.tamerId(), monster);
	}
}
