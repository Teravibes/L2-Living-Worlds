package org.l2jmobius.gameserver.fermata.companion;

import java.util.ArrayList;
import java.util.List;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionState;

/**
 * One character's companions for one session: at most three live records, the Animal Tamer flag, the roster revision the client echoes, the capture cooldown (persisted
 * through the latest capture time) and the session-only call cooldown and pending call.
 * <p>
 * The roster monitor guards every field here and in its records. It is a leaf lock: holders only touch these objects and the {@link CompanionStore}, never the world,
 * inventories or summons, so it can be taken from inside pet retirement (which holds inventory locks) without inverting a lock order.
 * </p>
 */
public final class CompanionRoster
{
	public static final int MAX_SLOTS = 3;

	/**
	 * A Call accepted and waiting for the Call Companion cast to finish.
	 * @param opId : The request op id (echoed in the final result).
	 * @param captureId : The companion being called.
	 * @param acceptedAt : Epoch ms.
	 */
	public record PendingCall(long opId, int captureId, long acceptedAt)
	{
	}

	private final int _charId;
	private final CompanionRecord[] _slots = new CompanionRecord[MAX_SLOTS + 1];
	private final boolean[] _reserved = new boolean[MAX_SLOTS + 1];

	boolean tamer;
	long revision;
	long lastCaptureAt;
	long callReadyAt;
	PendingCall pendingCall;
	/** A capture commit is removing a wild beast for this roster (one at a time). */
	boolean captureInFlight;

	/**
	 * @param charId : The character id.
	 * @param tamer : The Animal Tamer flag.
	 * @param lastCaptureAt : The latest capture time (epoch ms, 0 for none).
	 * @param revision : The starting roster revision.
	 */
	public CompanionRoster(int charId, boolean tamer, long lastCaptureAt, long revision)
	{
		_charId = charId;
		this.tamer = tamer;
		this.lastCaptureAt = lastCaptureAt;
		this.revision = Math.max(1, revision);
	}

	public int getCharId()
	{
		return _charId;
	}

	public synchronized boolean isTamer()
	{
		return tamer;
	}

	/**
	 * @return True while the tamer flag is off and the roster still holds companions: none can be called, nothing can be captured.
	 */
	public synchronized boolean isDormant()
	{
		return !tamer && size() > 0;
	}

	public synchronized long getRevision()
	{
		return revision;
	}

	/**
	 * Record a change the client must see.
	 * @return The new revision.
	 */
	synchronized long bump()
	{
		return ++revision;
	}

	/**
	 * @return The live records in slot order.
	 */
	public synchronized List<CompanionRecord> records()
	{
		final List<CompanionRecord> list = new ArrayList<>(MAX_SLOTS);
		for (int slot = 1; slot <= MAX_SLOTS; slot++)
			if (_slots[slot] != null)
			{
				list.add(_slots[slot]);
			}
		return list;
	}

	/**
	 * @return The number of live records (reservations excluded).
	 */
	public synchronized int size()
	{
		int count = 0;
		for (int slot = 1; slot <= MAX_SLOTS; slot++)
			if (_slots[slot] != null)
			{
				count++;
			}
		return count;
	}

	/**
	 * @param captureId : A capture id.
	 * @return The live record, or null.
	 */
	public synchronized CompanionRecord get(int captureId)
	{
		for (int slot = 1; slot <= MAX_SLOTS; slot++)
			if (_slots[slot] != null && _slots[slot].getCaptureId() == captureId)
			{
				return _slots[slot];
			}
		return null;
	}

	/**
	 * @return The record of the summoned companion, or null.
	 */
	public synchronized CompanionRecord active()
	{
		for (int slot = 1; slot <= MAX_SLOTS; slot++)
			if (_slots[slot] != null && _slots[slot].active != null)
			{
				return _slots[slot];
			}
		return null;
	}

	/**
	 * @return True when no slot is free or reservable.
	 */
	public synchronized boolean isFull()
	{
		for (int slot = 1; slot <= MAX_SLOTS; slot++)
			if (_slots[slot] == null && !_reserved[slot])
			{
				return false;
			}
		return true;
	}

	/**
	 * Reserve the lowest free slot for a capture in progress, so two concurrent completions can never both take the last one.
	 * @return The slot (1-3), or 0 when the roster is full.
	 */
	public synchronized int reserveSlot()
	{
		for (int slot = 1; slot <= MAX_SLOTS; slot++)
		{
			if (_slots[slot] == null && !_reserved[slot])
			{
				_reserved[slot] = true;
				return slot;
			}
		}
		return 0;
	}

	/**
	 * @param slot : A slot this roster reserved.
	 */
	public synchronized void cancelReservation(int slot)
	{
		if (slot >= 1 && slot <= MAX_SLOTS)
		{
			_reserved[slot] = false;
		}
	}

	/**
	 * Place a record into its reserved (or free) slot.
	 * @param record : The record; its slot must be free.
	 */
	synchronized void put(CompanionRecord record)
	{
		final int slot = record.slot;
		if (slot < 1 || slot > MAX_SLOTS || _slots[slot] != null)
		{
			throw new IllegalStateException("Companion slot " + slot + " is not free for " + record);
		}

		_reserved[slot] = false;
		_slots[slot] = record;
	}

	/**
	 * @param record : A live record to drop (released).
	 */
	synchronized void remove(CompanionRecord record)
	{
		for (int slot = 1; slot <= MAX_SLOTS; slot++)
			if (_slots[slot] == record)
			{
				_slots[slot] = null;
			}
	}

	/**
	 * @param now : Epoch ms.
	 * @param cooldownMs : The capture cooldown length.
	 * @return The remaining capture cooldown in ms.
	 */
	public synchronized long captureCooldownRemaining(long now, long cooldownMs)
	{
		return (lastCaptureAt <= 0) ? 0 : Math.max(0, lastCaptureAt + cooldownMs - now);
	}

	/**
	 * @param now : Epoch ms.
	 * @return The remaining shared call cooldown in ms (0 for the first Call of a session).
	 */
	public synchronized long callCooldownRemaining(long now)
	{
		return Math.max(0, callReadyAt - now);
	}

	/**
	 * Start the shared call cooldown: a companion left the field.
	 * @param now : Epoch ms.
	 * @param cooldownMs : The cooldown length.
	 */
	synchronized void startCallCooldown(long now, long cooldownMs)
	{
		callReadyAt = Math.max(callReadyAt, now + cooldownMs);
	}

	public synchronized PendingCall getPendingCall()
	{
		return pendingCall;
	}

	/**
	 * @param state : A state.
	 * @return The live records currently in that persisted state.
	 */
	public synchronized int count(CompanionState state)
	{
		int count = 0;
		for (int slot = 1; slot <= MAX_SLOTS; slot++)
			if (_slots[slot] != null && _slots[slot].state == state)
			{
				count++;
			}
		return count;
	}
}
