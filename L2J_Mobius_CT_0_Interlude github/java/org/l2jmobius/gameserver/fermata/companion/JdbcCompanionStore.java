package org.l2jmobius.gameserver.fermata.companion;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionState;

/**
 * MariaDB {@link CompanionStore} over {@code companion_tamers} and {@code companion_roster}. One statement per call; no transaction spans a game action.
 */
public final class JdbcCompanionStore implements CompanionStore
{
	private static final String COLUMNS = "capture_id, char_id, slot, state, wild_npc_id, companion_npc_id, family_id, name, level, exp, sp, cur_hp, cur_mp, fed, roll_hp, roll_patk, roll_pdef, roll_matk, roll_mdef, roll_speed, trait_mask, region_id, captured_at, wounded_until, cooldowns, revision, balance_version";
	
	/** One read for every character at world entry; the row read below only runs for characters that ever captured. */
	private static final String LOAD_SUMMARY = "SELECT COALESCE((SELECT granted FROM companion_tamers WHERE char_id = ?), 0), (SELECT COALESCE(MAX(captured_at), 0) FROM companion_roster WHERE char_id = ?)";
	private static final String LOAD_ROWS = "SELECT " + COLUMNS + " FROM companion_roster WHERE char_id = ? AND state <> " + CompanionState.RELEASED.id() + " ORDER BY slot, capture_id";
	private static final String SET_TAMER = "INSERT INTO companion_tamers (char_id, granted) VALUES (?, ?) ON DUPLICATE KEY UPDATE granted = VALUES(granted)";
	private static final String INSERT = "INSERT IGNORE INTO companion_roster (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?)";
	private static final String UPDATE = "UPDATE companion_roster SET slot = ?, state = ?, name = ?, level = ?, exp = ?, sp = ?, cur_hp = ?, cur_mp = ?, fed = ?, wounded_until = ?, cooldowns = ?, revision = revision + 1 WHERE capture_id = ? AND char_id = ? AND revision = ? AND state <> " + CompanionState.RELEASED.id();
	private static final String RELEASE = "UPDATE companion_roster SET state = " + CompanionState.RELEASED.id() + ", revision = revision + 1 WHERE capture_id = ? AND revision = ? AND state = " + CompanionState.STORED.id();
	
	@Override
	public Loaded load(int charId) throws CompanionStoreException
	{
		try (Connection con = DatabaseFactory.getConnection())
		{
			boolean granted = false;
			long lastCaptureAt = 0;
			try (PreparedStatement ps = con.prepareStatement(LOAD_SUMMARY))
			{
				ps.setInt(1, charId);
				ps.setInt(2, charId);
				try (ResultSet rs = ps.executeQuery())
				{
					if (rs.next())
					{
						granted = rs.getBoolean(1);
						lastCaptureAt = rs.getLong(2);
					}
				}
			}
			
			// A character that never captured has no row at all: one read per login for everyone else.
			final List<CompanionRecord.Row> rows = new ArrayList<>(3);
			if (lastCaptureAt > 0)
			{
				try (PreparedStatement ps = con.prepareStatement(LOAD_ROWS))
				{
					ps.setInt(1, charId);
					try (ResultSet rs = ps.executeQuery())
					{
						while (rs.next())
						{
							rows.add(readRow(rs));
						}
					}
				}
			}
			
			return new Loaded(granted, rows, lastCaptureAt);
		}
		catch (SQLException e)
		{
			throw new CompanionStoreException("load " + charId, e);
		}
	}
	
	private static CompanionRecord.Row readRow(ResultSet rs) throws SQLException
	{
		final byte[] rolls =
		{
			(byte) rs.getShort("roll_hp"),
			(byte) rs.getShort("roll_patk"),
			(byte) rs.getShort("roll_pdef"),
			(byte) rs.getShort("roll_matk"),
			(byte) rs.getShort("roll_mdef"),
			(byte) rs.getShort("roll_speed")
		};
		return new CompanionRecord.Row(rs.getInt("capture_id"), rs.getInt("char_id"), rs.getShort("slot"), rs.getShort("state"), rs.getInt("wild_npc_id"), rs.getInt("companion_npc_id"), rs.getShort("family_id"), rs.getString("name"), rs.getShort("level"), rs.getLong("exp"), rs.getInt("sp"), rs.getDouble("cur_hp"), rs.getDouble("cur_mp"), rs.getInt("fed"), rolls, rs.getShort("trait_mask"), rs.getShort("region_id"), rs.getLong("captured_at"), rs.getLong("wounded_until"), rs.getString("cooldowns"), rs.getLong("revision"), rs.getInt("balance_version"));
	}
	
	@Override
	public void setTamer(int charId, boolean granted) throws CompanionStoreException
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement(SET_TAMER))
		{
			ps.setInt(1, charId);
			ps.setBoolean(2, granted);
			ps.executeUpdate();
		}
		catch (SQLException e)
		{
			throw new CompanionStoreException("tamer " + charId, e);
		}
	}
	
	@Override
	public boolean insert(CompanionRecord.Row row) throws CompanionStoreException
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement(INSERT))
		{
			int i = 1;
			ps.setInt(i++, row.captureId());
			ps.setInt(i++, row.charId());
			ps.setShort(i++, (short) row.slot());
			ps.setShort(i++, (short) row.state());
			ps.setInt(i++, row.wildNpcId());
			ps.setInt(i++, row.companionNpcId());
			ps.setShort(i++, (short) row.familyId());
			ps.setString(i++, row.name());
			ps.setShort(i++, (short) row.level());
			ps.setLong(i++, row.exp());
			ps.setInt(i++, row.sp());
			ps.setDouble(i++, row.curHp());
			ps.setDouble(i++, row.curMp());
			ps.setInt(i++, row.fed());
			for (int r = 0; r < CompanionRecord.ROLLS; r++)
			{
				ps.setShort(i++, row.rolls()[r]);
			}
			
			ps.setShort(i++, (short) row.traitMask());
			ps.setShort(i++, (short) row.regionId());
			ps.setLong(i++, row.capturedAt());
			ps.setLong(i++, row.woundedUntil());
			ps.setString(i++, row.cooldowns());
			ps.setInt(i++, row.balanceVersion());
			return ps.executeUpdate() == 1;
		}
		catch (SQLException e)
		{
			throw new CompanionStoreException("insert " + row.captureId(), e);
		}
	}
	
	@Override
	public boolean update(CompanionRecord.Row row, long expectedRevision) throws CompanionStoreException
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement(UPDATE))
		{
			int i = 1;
			ps.setShort(i++, (short) row.slot());
			ps.setShort(i++, (short) row.state());
			ps.setString(i++, row.name());
			ps.setShort(i++, (short) row.level());
			ps.setLong(i++, row.exp());
			ps.setInt(i++, row.sp());
			ps.setDouble(i++, row.curHp());
			ps.setDouble(i++, row.curMp());
			ps.setInt(i++, row.fed());
			ps.setLong(i++, row.woundedUntil());
			ps.setString(i++, row.cooldowns());
			ps.setInt(i++, row.captureId());
			ps.setInt(i++, row.charId());
			ps.setLong(i++, expectedRevision);
			return ps.executeUpdate() == 1;
		}
		catch (SQLException e)
		{
			throw new CompanionStoreException("update " + row.captureId(), e);
		}
	}
	
	@Override
	public boolean release(int captureId, long expectedRevision) throws CompanionStoreException
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement(RELEASE))
		{
			ps.setInt(1, captureId);
			ps.setLong(2, expectedRevision);
			return ps.executeUpdate() == 1;
		}
		catch (SQLException e)
		{
			throw new CompanionStoreException("release " + captureId, e);
		}
	}
}
