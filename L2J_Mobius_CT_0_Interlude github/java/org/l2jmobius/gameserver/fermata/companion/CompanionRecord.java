package org.l2jmobius.gameserver.fermata.companion;

import java.util.Map;
import java.util.TreeMap;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionState;

/**
 * One roster row: a companion's bound identity (its capture id, never an item) and its persisted state. Identity fields are immutable; every mutable field is read and
 * written under its {@link CompanionRoster}'s monitor. {@link #revision} is the database row revision the next guarded write must match.
 */
public final class CompanionRecord
{
	/** Roll indexes, in wire order. */
	public static final int ROLL_HP = 0;
	public static final int ROLL_PATK = 1;
	public static final int ROLL_PDEF = 2;
	public static final int ROLL_MATK = 3;
	public static final int ROLL_MDEF = 4;
	public static final int ROLL_SPEED = 5;
	public static final int ROLLS = 6;

	/** Trait bits, in wire order. */
	public static final int TRAIT_NIGHT_BORN = 1;
	public static final int TRAIT_PACK_BORN = 1 << 1;
	public static final int TRAIT_BATTLE_SCARRED = 1 << 2;
	public static final int TRAIT_REGION_BORN = 1 << 3;

	/** Current balance version stamped on new captures. */
	public static final int BALANCE_VERSION = 1;

	/** At most this many persisted ability cooldowns (a family has two actives; slack for a rebalance). */
	private static final int MAX_COOLDOWNS = 8;

	private final CompanionRoster _roster;

	private final int _captureId;
	private final int _charId;
	private final int _wildNpcId;
	private final int _companionNpcId;
	private final int _familyId;
	private final byte[] _rolls;
	private final int _traitMask;
	private final int _regionId;
	private final long _capturedAt;
	private final int _balanceVersion;

	// Persisted, mutable under the roster monitor.
	int slot;
	CompanionState state;
	String name;
	int level;
	long exp;
	int sp;
	double curHp;
	double curMp;
	int fed;
	long woundedUntil;
	final Map<Integer, Long> cooldowns = new TreeMap<>();
	long revision;

	// Session only.
	CapturedBeast active;
	/** A Call is restoring and attaching this companion. */
	boolean summoning;
	/** A feed or treatment is consuming the owner's items for this companion. */
	boolean busy;
	/** Last known maximums for roster views of a stored companion (0 when unknown). */
	int maxHp;
	int maxMp;
	int maxMeal;

	CompanionRecord(CompanionRoster roster, int captureId, int charId, int wildNpcId, int companionNpcId, int familyId, byte[] rolls, int traitMask, int regionId, long capturedAt, int balanceVersion)
	{
		_roster = roster;
		_captureId = captureId;
		_charId = charId;
		_wildNpcId = wildNpcId;
		_companionNpcId = companionNpcId;
		_familyId = familyId;
		_rolls = (rolls == null) ? new byte[ROLLS] : rolls.clone();
		_traitMask = traitMask;
		_regionId = regionId;
		_capturedAt = capturedAt;
		_balanceVersion = balanceVersion;
	}

	/**
	 * @return The roster whose monitor guards this record.
	 */
	public CompanionRoster getRoster()
	{
		return _roster;
	}

	public int getCaptureId()
	{
		return _captureId;
	}

	public int getCharId()
	{
		return _charId;
	}

	public int getWildNpcId()
	{
		return _wildNpcId;
	}

	public int getCompanionNpcId()
	{
		return _companionNpcId;
	}

	public int getFamilyId()
	{
		return _familyId;
	}

	/**
	 * @return A copy of the six signed roll percentages (HP, P.Atk, P.Def, M.Atk, M.Def, speed).
	 */
	public byte[] getRolls()
	{
		return _rolls.clone();
	}

	/**
	 * @param index : A roll index.
	 * @return That roll, in percent.
	 */
	public int getRoll(int index)
	{
		return _rolls[index];
	}

	public int getTraitMask()
	{
		return _traitMask;
	}

	public boolean hasTrait(int trait)
	{
		return (_traitMask & trait) != 0;
	}

	public int getRegionId()
	{
		return _regionId;
	}

	public long getCapturedAt()
	{
		return _capturedAt;
	}

	public int getBalanceVersion()
	{
		return _balanceVersion;
	}

	// The accessors below read state guarded by the roster monitor; callers hold it or accept a racy read for display.

	public int getSlot()
	{
		return slot;
	}

	public CompanionState getState()
	{
		return state;
	}

	public String getName()
	{
		return name;
	}

	public int getLevel()
	{
		return level;
	}

	public long getExp()
	{
		return exp;
	}

	public int getSp()
	{
		return sp;
	}

	public double getCurHp()
	{
		return curHp;
	}

	public double getCurMp()
	{
		return curMp;
	}

	public int getFed()
	{
		return fed;
	}

	public long getWoundedUntil()
	{
		return woundedUntil;
	}

	public long getRevision()
	{
		return revision;
	}

	public CapturedBeast getActive()
	{
		return active;
	}

	public boolean isReleased()
	{
		return state == CompanionState.RELEASED;
	}

	/**
	 * @param skillId : An ability id.
	 * @return Its persisted cooldown deadline (epoch ms), or 0.
	 */
	public long getCooldownDeadline(int skillId)
	{
		return cooldowns.getOrDefault(skillId, 0L);
	}

	/**
	 * @return A copy of the persisted ability cooldown deadlines.
	 */
	public Map<Integer, Long> getCooldowns()
	{
		return new TreeMap<>(cooldowns);
	}

	/**
	 * The state a client sees: dormant while the tamer flag is off, active while summoned, stored once a Wounded rest elapsed.
	 * @param now : Epoch ms.
	 * @param dormant : True while the owner's Animal Tamer flag is off.
	 * @return The view state (never {@link CompanionState#RELEASED} for a live record).
	 */
	public CompanionState viewState(long now, boolean dormant)
	{
		if (dormant)
		{
			return CompanionState.DORMANT;
		}

		if (active != null)
		{
			return CompanionState.ACTIVE;
		}

		return effectiveState(now);
	}

	/**
	 * @param now : Epoch ms.
	 * @return The persisted state with an elapsed Wounded rest read as Stored.
	 */
	public CompanionState effectiveState(long now)
	{
		if (state == CompanionState.WOUNDED && woundedUntil > 0 && now >= woundedUntil)
		{
			return CompanionState.STORED;
		}

		return state;
	}

	/**
	 * @param now : Epoch ms.
	 * @return Remaining Wounded rest, 0 when not wounded.
	 */
	public long woundedRemaining(long now)
	{
		return (state == CompanionState.WOUNDED) ? Math.max(0, woundedUntil - now) : 0;
	}

	/**
	 * @return The display name: the custom name, else the wild template name stored at capture.
	 */
	public String displayName()
	{
		return name;
	}

	/**
	 * @return An identity or bound violation, or null when the record is sound. A corrupt record is never restored.
	 */
	public String validate()
	{
		if (_captureId <= 0 || _charId <= 0)
		{
			return "bad identity";
		}
		if (slot < 1 || slot > CompanionRoster.MAX_SLOTS)
		{
			return "bad slot " + slot;
		}
		if (state == null || state == CompanionState.ACTIVE || state == CompanionState.DORMANT)
		{
			return "bad persisted state " + state;
		}
		if (_wildNpcId <= 0 || _companionNpcId <= 0)
		{
			return "bad template";
		}
		if (_familyId < 0 || _familyId > 32)
		{
			return "bad family " + _familyId;
		}
		if (level < 1 || level > 81)
		{
			return "bad level " + level;
		}
		if (name == null || name.isEmpty() || name.length() > 48)
		{
			return "bad name";
		}
		if (exp < 0 || sp < 0 || fed < 0 || !(curHp >= 0) || !(curMp >= 0))
		{
			return "bad counters";
		}
		if (_rolls.length != ROLLS)
		{
			return "bad rolls";
		}
		for (byte roll : _rolls)
			if (roll < -100 || roll > 100)
			{
				return "bad roll " + roll;
			}
		if (_traitMask < 0 || _traitMask > 15)
		{
			return "bad traits " + _traitMask;
		}
		if (_regionId < 0 || _regionId > 255)
		{
			return "bad region " + _regionId;
		}
		if (_capturedAt <= 0)
		{
			return "bad capture time";
		}
		return null;
	}

	/**
	 * @param value : The persisted cooldown column.
	 * @param into : Receives skill id to deadline (epoch ms); malformed entries are skipped.
	 */
	public static void decodeCooldowns(String value, Map<Integer, Long> into)
	{
		if (value == null || value.isBlank())
		{
			return;
		}

		for (String entry : value.split(","))
		{
			final int colon = entry.indexOf(':');
			if (colon <= 0)
			{
				continue;
			}

			try
			{
				final int skillId = Integer.parseInt(entry.substring(0, colon).trim());
				final long deadline = Long.parseLong(entry.substring(colon + 1).trim());
				if (skillId > 0 && deadline > 0 && into.size() < MAX_COOLDOWNS)
				{
					into.put(skillId, deadline);
				}
			}
			catch (NumberFormatException e)
			{
				// Skip a malformed entry; cooldowns are not identity.
			}
		}
	}

	/**
	 * @param cooldowns : Skill id to deadline.
	 * @param now : Epoch ms; elapsed deadlines are dropped.
	 * @return The persisted cooldown column.
	 */
	public static String encodeCooldowns(Map<Integer, Long> cooldowns, long now)
	{
		final StringBuilder sb = new StringBuilder();
		for (Map.Entry<Integer, Long> entry : cooldowns.entrySet())
		{
			if (entry.getValue() <= now)
			{
				continue;
			}

			if (sb.length() > 0)
			{
				sb.append(',');
			}
			sb.append(entry.getKey()).append(':').append(entry.getValue());
		}
		return sb.toString();
	}

	/**
	 * An immutable copy of every persisted column, written by {@link CompanionStore}.
	 */
	public record Row(int captureId, int charId, int slot, int state, int wildNpcId, int companionNpcId, int familyId, String name, int level, long exp, int sp, double curHp, double curMp, int fed, byte[] rolls, int traitMask, int regionId, long capturedAt, long woundedUntil, String cooldowns, long revision, int balanceVersion)
	{
	}

	/**
	 * @param now : Epoch ms, to drop elapsed cooldowns.
	 * @return The row as it should be persisted now (state as persisted; an active companion persists as Stored).
	 */
	Row toRow(long now)
	{
		final CompanionState persisted = (state == CompanionState.ACTIVE || state == CompanionState.DORMANT) ? CompanionState.STORED : state;
		return new Row(_captureId, _charId, slot, persisted.id(), _wildNpcId, _companionNpcId, _familyId, name, level, exp, sp, Math.max(0, curHp), Math.max(0, curMp), Math.max(0, fed), _rolls.clone(), _traitMask, _regionId, _capturedAt, woundedUntil, encodeCooldowns(cooldowns, now), revision, _balanceVersion);
	}

	/**
	 * Rebuild a record from a persisted row.
	 * @param roster : The owning roster.
	 * @param row : The row.
	 * @return The record (validate it before use).
	 */
	static CompanionRecord fromRow(CompanionRoster roster, Row row)
	{
		final CompanionRecord record = new CompanionRecord(roster, row.captureId(), row.charId(), row.wildNpcId(), row.companionNpcId(), row.familyId(), row.rolls(), row.traitMask(), row.regionId(), row.capturedAt(), row.balanceVersion());
		record.slot = row.slot();
		record.state = CompanionState.fromId(row.state());
		record.name = row.name();
		record.level = row.level();
		record.exp = row.exp();
		record.sp = row.sp();
		record.curHp = row.curHp();
		record.curMp = row.curMp();
		record.fed = row.fed();
		record.woundedUntil = row.woundedUntil();
		decodeCooldowns(row.cooldowns(), record.cooldowns);
		record.revision = row.revision();
		return record;
	}

	@Override
	public String toString()
	{
		return "CompanionRecord[" + _captureId + " char=" + _charId + " slot=" + slot + " state=" + state + " rev=" + revision + "]";
	}
}
