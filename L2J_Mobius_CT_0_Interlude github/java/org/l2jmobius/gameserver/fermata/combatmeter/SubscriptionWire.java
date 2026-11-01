package org.l2jmobius.gameserver.fermata.combatmeter;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/** Bounded subscription bodies. Called by the admitted scope worker, never a gameplay hook.
 * Metadata is the immutable drained-prefix view, not a concurrent read of live world state.
 * The packet adapter must check authenticated character, capability and rate before admission.
 */
public final class SubscriptionWire
{
	public static final int MAX_SNAPSHOT_BYTES = 512 * 1024, CHUNK_BYTES = 16 * 1024;
	public static final int FRAGMENT_HEADER_BYTES = 26, SNAPSHOT_HEADER_BYTES = 59;
	
	public record Request(boolean subscribe, long nonce)
	{
	}
	
	private SubscriptionWire()
	{
	}
	
	public static Request request(byte[] bytes)
	{
		require(bytes.length == 10 && bytes[0] == 1 && (bytes[1] == 0 || bytes[1] == 1));
		final long nonce = ByteBuffer.wrap(bytes, 2, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
		require(nonce > 0);
		return new Request(bytes[1] == 0, nonce);
	}
	
	public static byte[] snapshot(byte[] server, byte[] incarnation, long anchor, long after, long time, int engagements, boolean continuing, long deadline, List<TelemetryBatch.Actor> actors, List<TelemetryBatch.Ability> abilities)
	{
		require(server.length == 16 && !Arrays.equals(server, new byte[16]));
		require(incarnation.length == 16 && !Arrays.equals(incarnation, new byte[16]));
		require(anchor >= 0 && anchor <= Long.MAX_VALUE - CaptureQueue.MAX_ELAPSED_MS);
		require(after >= 0 && after <= CaptureQueue.MAX_SEQUENCE && time >= 0 && time <= CaptureQueue.MAX_ELAPSED_MS && engagements >= 0 && engagements <= 65535);
		require((continuing && engagements == 0) == (deadline != 0) && (deadline == 0 || (deadline > time && deadline <= CaptureQueue.MAX_ELAPSED_MS)));
		require(actors.size() <= CombatScope.MAX_ACTORS && abilities.size() <= CombatScope.MAX_ABILITIES);
		final ByteBuffer out = ByteBuffer.allocate(MAX_SNAPSHOT_BYTES).order(ByteOrder.LITTLE_ENDIAN);
		out.put(server).put(incarnation).putLong(anchor).putInt((int) after).putInt((int) time).putShort((short) engagements).put((byte) (continuing ? 1 : 0)).putInt((int) deadline).putShort((short) actors.size()).putShort((short) abilities.size());
		final HashMap<Long, Integer> introduced = new HashMap<>();
		for (var actor : actors)
		{
			require(actor != null && !introduced.containsKey(actor.id()) && (actor.owner() == 0 || Integer.valueOf(0).equals(introduced.get(actor.owner()))));
			TelemetryBatch.actor(out, actor, actor.id());
			introduced.put(actor.id(), actor.role());
		}
		final HashSet<Integer> knownAbilities = new HashSet<>();
		for (var ability : abilities)
		{
			require(ability != null && knownAbilities.add(ability.id()));
			TelemetryBatch.ability(out, ability, ability.id());
		}
		return Arrays.copyOf(out.array(), out.position());
	}
	
	/** Emits only the next fragment; callers retain one shared payload, not one copy per peer. */
	public static byte[] fragment(long nonce, long epoch, byte[] snapshot, int offset)
	{
		require(nonce > 0 && epoch > 0 && snapshot.length >= SNAPSHOT_HEADER_BYTES && snapshot.length <= MAX_SNAPSHOT_BYTES && offset >= 0 && offset < snapshot.length && offset % CHUNK_BYTES == 0);
		final int length = Math.min(snapshot.length - offset, CHUNK_BYTES);
		return ByteBuffer.allocate(FRAGMENT_HEADER_BYTES + length).order(ByteOrder.LITTLE_ENDIAN).put((byte) 2).put((byte) 0).putLong(nonce).putLong(epoch).putInt(snapshot.length).putInt(offset).put(snapshot, offset, length).array();
	}
	
	public static byte[] telemetry(long nonce, long epoch, long[] records, int count, TelemetryBatch.Metadata metadata)
	{
		final byte[] batch = TelemetryBatch.encode(nonce, epoch, records, count, metadata);
		return ByteBuffer.allocate(batch.length + 2).put((byte) 1).put((byte) 1).put(batch).array();
	}
	
	/** Refusal: unsupported, ineligible, scope limit, rate limited, unavailable, invalid. */
	public static byte[] refused(long nonce, int reason)
	{
		require(nonce > 0 && reason >= 0 && reason <= 5);
		return ByteBuffer.allocate(11).order(ByteOrder.LITTLE_ENDIAN).put((byte) 1).put((byte) 2).putLong(nonce).put((byte) reason).array();
	}
	
	/** Out-of-band boundary seals the receiver's last accepted prefix, never a guessed tail.
	 * Reasons: membership boundary, missing prefix/slow recipient, invalid or unavailable feed. */
	public static byte[] stopped(long nonce, long epoch, int reason)
	{
		require(nonce > 0 && epoch > 0 && reason >= 0 && reason <= 2);
		return ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).put((byte) 1).put((byte) 3).putLong(nonce).putLong(epoch).put((byte) reason).array();
	}
	
	private static void require(boolean condition)
	{
		if (!condition)
		{
			throw new IllegalArgumentException("Invalid combat subscription body");
		}
	}
}
