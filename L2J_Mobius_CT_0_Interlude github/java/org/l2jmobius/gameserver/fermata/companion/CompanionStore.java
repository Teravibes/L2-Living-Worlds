package org.l2jmobius.gameserver.fermata.companion;

import java.util.List;

/**
 * Durable companion state ({@code sql/gameserver/V080__companion_roster.sql}). Every row write is revision guarded: {@link #update} and {@link #release} succeed only when
 * the stored revision equals the expected one and the row is not a released tombstone, and they bump the revision by one. A late save from a stale incarnation can
 * therefore never overwrite, or resurrect, a released companion. Implementations are thread safe; callers serialize per character through {@link CompanionRoster}.
 */
public interface CompanionStore
{
	/**
	 * A character's persisted companion state.
	 * @param granted : The Animal Tamer flag.
	 * @param rows : Every non-released row.
	 * @param lastCaptureAt : The latest capture time over every row, tombstones included (epoch ms, 0 for none): the capture cooldown survives release and relog.
	 */
	record Loaded(boolean granted, List<CompanionRecord.Row> rows, long lastCaptureAt)
	{
	}

	/**
	 * @param charId : A character id.
	 * @return Its persisted state (empty for a character that never tamed).
	 * @throws CompanionStoreException on a storage failure (the caller must fail closed).
	 */
	Loaded load(int charId) throws CompanionStoreException;

	/**
	 * Persist the Animal Tamer flag.
	 * @param charId : A character id.
	 * @param granted : The flag.
	 * @throws CompanionStoreException on a storage failure.
	 */
	void setTamer(int charId, boolean granted) throws CompanionStoreException;

	/**
	 * Insert a new companion at revision 1.
	 * @param row : The row (its revision is ignored and stored as 1).
	 * @return False when the character's live slot is already taken (nothing was written).
	 * @throws CompanionStoreException on a storage failure.
	 */
	boolean insert(CompanionRecord.Row row) throws CompanionStoreException;

	/**
	 * Write every mutable column of a live row.
	 * @param row : The row to write.
	 * @param expectedRevision : The revision the caller last read or wrote.
	 * @return True when written (the stored revision is now {@code expectedRevision + 1}); false for a stale revision, a released or a missing row.
	 * @throws CompanionStoreException on a storage failure.
	 */
	boolean update(CompanionRecord.Row row, long expectedRevision) throws CompanionStoreException;

	/**
	 * Turn a stored companion into a permanent tombstone (state 5). The row, and its capture id, are kept forever.
	 * @param captureId : The capture id.
	 * @param expectedRevision : The revision the caller last read or wrote.
	 * @return True when released; false for a stale revision or a row that is not stored.
	 * @throws CompanionStoreException on a storage failure.
	 */
	boolean release(int captureId, long expectedRevision) throws CompanionStoreException;

	/**
	 * A storage failure; companion operations refuse with {@code INTERNAL} rather than guess.
	 */
	final class CompanionStoreException extends Exception
	{
		private static final long serialVersionUID = 1L;

		public CompanionStoreException(String message, Throwable cause)
		{
			super(message, cause);
		}
	}
}
