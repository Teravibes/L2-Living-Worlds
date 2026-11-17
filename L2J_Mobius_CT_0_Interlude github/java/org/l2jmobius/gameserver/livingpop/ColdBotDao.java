/*
 * Copyright (c) 2013 L2jMobius
 *
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;

/**
 * Persistence for cold bots against the module-owned {@code living_population_bots} table.
 *
 * <p>The table is created by the module's own install script when the module is enabled and is never touched by stock
 * code, so the simulation's storage is fully separable from the server's. This is the only place the cold layer talks to
 * the database; it uses the shared connection pool and small, explicit statements.
 */
public class ColdBotDao
{
	private static final Logger LOGGER = Logger.getLogger(ColdBotDao.class.getName());

	/** A faster run (SimSpeed above 1) hands its marked rows to the flusher this often, in real milliseconds (a crash loses at most this much plus the write). */
	private static final long FLUSH_REAL_MS = 5000L;
	/** ... or when this much sim time has passed since the last flush, whichever comes first (10 sim minutes). */
	private static final long FLUSH_SIM_MS = 600_000L;
	/** After this many writes in a row fail the flush stops: the database is most likely down, and every further row would only wait for its connection. */
	private static final int FLUSH_MAX_FAILURES = 3;
	/** Bots whose row is older than their state: written by the next {@link #flush()} (SimSpeed above 1 only). */
	private final WriteBehind<ColdBot> _dirty = new WriteBehind<>();
	private final ReentrantLock _flushLock = new ReentrantLock(); // one flush at a time, forced or by the flusher
	private final Object _flusherLock = new Object(); // guards _flusher's start and end
	private volatile boolean _writeBehind; // set while the resolver runs; off at stop and shutdown, so a late update writes at once
	private volatile long _lastFlushAt; // real time
	private volatile long _lastFlushSim; // sim time
	private volatile boolean _flushQueued;
	private volatile ExecutorService _flusher; // the thread the periodic flush runs on, so the resolver tick never waits for the database

	private volatile TownStock _stock; // the town stock, whose trader listings a bot's sale changed are saved with its row; null when the stock is not saved

	private static final String TABLE = "living_population_bots";
	// The account PhantomManager creates Living Population characters on.
	static final String LIVINGPOP_ACCOUNT = "living_population";

	private static final String SELECT_ALL = "SELECT id,name,race,class_id,level,level_exp,sp,adena,region,x,y,z,activity,phase,created_at,updated_at,last_resolved_at,next_resolve_at,hot_lock,char_id,soulshots,potions,gear_tier,goal,reward_claimed,stats_json,zone,town,escapes,leg,loot,deaths,risk,quest,skills,gear,carried,warehouse,potion_kinds,arrows,party,quests,carried_state,relationships,hennas FROM " + TABLE;
	private static final String INSERT = "INSERT INTO " + TABLE + " (name,race,class_id,level,level_exp,sp,adena,region,x,y,z,activity,phase,created_at,updated_at,last_resolved_at,next_resolve_at,hot_lock,char_id,soulshots,potions,gear_tier,goal,reward_claimed,stats_json,zone,town,escapes,leg,loot,deaths,risk,quest,skills,gear,carried,warehouse,potion_kinds,arrows,party,quests,carried_state,relationships,hennas) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
	private static final String UPDATE = "UPDATE " + TABLE + " SET class_id=?,level=?,level_exp=?,sp=?,adena=?,region=?,x=?,y=?,z=?,activity=?,phase=?,updated_at=?,last_resolved_at=?,next_resolve_at=?,hot_lock=?,char_id=?,soulshots=?,potions=?,gear_tier=?,goal=?,reward_claimed=?,stats_json=?,zone=?,town=?,escapes=?,leg=?,loot=?,deaths=?,risk=?,quest=?,skills=?,gear=?,carried=?,warehouse=?,potion_kinds=?,arrows=?,party=?,quests=?,carried_state=?,relationships=?,hennas=? WHERE id=?";

	// Columns added after the table was first created, with their definitions. install.sql creates new tables with all of
	// them; CREATE TABLE IF NOT EXISTS never alters an existing table, so ensureColumns() adds any that are missing.
	private static final String[][] ADDED_COLUMNS =
	{
		{
			"char_id",
			"BIGINT NOT NULL DEFAULT 0"
		},
		{
			"soulshots",
			"BIGINT NOT NULL DEFAULT 0"
		},
		{
			"potions",
			"BIGINT NOT NULL DEFAULT 0"
		},
		{
			"gear_tier",
			"INT NOT NULL DEFAULT 0"
		},
		{
			"goal",
			"VARCHAR(16) NOT NULL DEFAULT 'hunting'"
		},
		{
			"reward_claimed",
			"TINYINT(1) NOT NULL DEFAULT 0"
		},
		{
			"stats_json",
			"TEXT DEFAULT NULL"
		},
		{
			"zone",
			"VARCHAR(64) DEFAULT NULL"
		},
		{
			"town",
			"VARCHAR(64) DEFAULT NULL"
		},
		{
			"escapes",
			"BIGINT NOT NULL DEFAULT 0"
		},
		{
			"leg",
			"VARCHAR(200) DEFAULT NULL"
		},
		{
			"loot",
			"BIGINT NOT NULL DEFAULT 0"
		},
		{
			"deaths",
			"INT NOT NULL DEFAULT 0"
		},
		{
			"risk",
			"VARCHAR(255) DEFAULT NULL"
		},
		{
			"quest",
			"VARCHAR(64) DEFAULT NULL"
		},
		{
			"skills",
			"TEXT DEFAULT NULL"
		},
		{
			"gear",
			"VARCHAR(255) DEFAULT NULL"
		},
		{
			"carried",
			"TEXT DEFAULT NULL"
		},
		{
			"warehouse",
			"TEXT DEFAULT NULL"
		},
		{
			"potion_kinds",
			"VARCHAR(64) DEFAULT NULL"
		},
		{
			"arrows",
			"VARCHAR(32) DEFAULT NULL"
		},
		{
			"party",
			"VARCHAR(64) DEFAULT NULL"
		},
		{
			"quests",
			"TEXT DEFAULT NULL"
		},
		{
			"carried_state",
			"VARCHAR(1024) DEFAULT NULL"
		},
		{
			"relationships",
			"MEDIUMTEXT DEFAULT NULL"
		},
		{
			"hennas",
			"VARCHAR(32) DEFAULT NULL"
		},
	};

	/**
	 * Adds any column a newer version of the module needs to a table created by an older one, so testers never run a
	 * manual migration. Safe to call on every start: it only adds what is missing and never drops or changes data.
	 */
	public void ensureColumns()
	{
		try (Connection con = DatabaseFactory.getConnection())
		{
			final Set<String> existing = new HashSet<>();
			try (PreparedStatement ps = con.prepareStatement("SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?"))
			{
				ps.setString(1, TABLE);
				try (ResultSet rs = ps.executeQuery())
				{
					while (rs.next())
					{
						existing.add(rs.getString(1).toLowerCase(Locale.ROOT));
					}
				}
			}
			if (existing.isEmpty())
			{
				return; // no table yet (install.sql creates it complete) or no permission to read the schema
			}
			for (String[] column : ADDED_COLUMNS)
			{
				if (!existing.contains(column[0]))
				{
					try (PreparedStatement ps = con.prepareStatement("ALTER TABLE " + TABLE + " ADD COLUMN " + column[0] + " " + column[1]))
					{
						ps.executeUpdate();
					}
					LOGGER.info("LivingPopulation: added column " + column[0] + " to " + TABLE + ".");
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not check or add table columns: " + e.getMessage(), e);
		}
	}

	/**
	 * Loads every cold bot row.
	 * @return the bots (an empty list when the table is empty), or null when the read fails (the failure is logged), so
	 *         a failed read is never mistaken for an empty population
	 */
	public List<ColdBot> loadAll()
	{
		flush(); // a read of the table sees every update made so far
		final List<ColdBot> bots = new ArrayList<>();
		// Use a PreparedStatement, not a plain Statement.executeQuery(String): the latter trips MySQL
		// Connector/J's "cannot issue statements that do not produce result sets" pre-check when the server
		// is MariaDB, even for a valid SELECT. The prepared path returns the result set correctly and is the
		// dominant read idiom in this codebase (as insert/update here already use).
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement(SELECT_ALL);
			ResultSet rs = ps.executeQuery())
		{
			while (rs.next())
			{
				final ColdBot bot = new ColdBot();
				bot.setId(rs.getLong("id"));
				bot.setName(rs.getString("name"));
				bot.setRace(rs.getString("race"));
				bot.setClassId(rs.getInt("class_id"));
				bot.setLevel(rs.getInt("level"));
				bot.setExpIntoLevel(rs.getLong("level_exp"));
				bot.setSp(rs.getLong("sp"));
				bot.setAdena(rs.getLong("adena"));
				bot.setRegion(rs.getString("region"));
				bot.setX(rs.getInt("x"));
				bot.setY(rs.getInt("y"));
				bot.setZ(rs.getInt("z"));
				bot.setActivity(rs.getString("activity"));
				bot.setPhase(rs.getString("phase"));
				bot.setCreatedAt(rs.getLong("created_at"));
				bot.setUpdatedAt(rs.getLong("updated_at"));
				bot.setLastResolvedAt(rs.getLong("last_resolved_at"));
				bot.setNextResolveAt(rs.getLong("next_resolve_at"));
				bot.setHotLock(rs.getBoolean("hot_lock"));
				bot.setCharId(rs.getLong("char_id"));
				bot.setSoulshots(rs.getLong("soulshots"));
				bot.decodePotions(rs.getString("potion_kinds"), rs.getLong("potions")); // per kind; an older row has only the count
				bot.setGearTier(rs.getInt("gear_tier"));
				bot.setGoal(rs.getString("goal"));
				bot.setRewardClaimed(rs.getBoolean("reward_claimed"));
				bot.setStatsJson(rs.getString("stats_json"));
				bot.setZone(rs.getString("zone"));
				bot.setTown(rs.getString("town"));
				bot.setEscapes(rs.getLong("escapes"));
				bot.setLeg(TravelLeg.decode(rs.getString("leg")));
				bot.setLoot(rs.getLong("loot"));
				bot.setDeaths(rs.getInt("deaths"));
				bot.setRisk(ColdRisk.State.decode(rs.getString("risk")));
				bot.setQuest(ClassPath.Quest.decode(rs.getString("quest")));
				bot.setSkills(rs.getString("skills"));
				bot.setGear(rs.getString("gear"));
				bot.setItems(BotItems.decode(rs.getString("carried"), rs.getString("warehouse")));
				bot.decodeArrows(rs.getString("arrows"));
				bot.decodeParty(rs.getString("party"));
				bot.setQuests(QuestBook.State.decode(rs.getString("quests"), null));
				bot.decodeCarriedState(rs.getString("carried_state"));
				bot.loadRelationships(rs.getString("relationships"));
				bot.setHennas(rs.getString("hennas"));
				bots.add(bot);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.SEVERE, "LivingPopulation: failed to load cold bots: " + e.getMessage(), e);
			return null;
		}
		return bots;
	}

	/**
	 * Inserts a new cold bot and assigns its generated id back onto the object.
	 * @param bot the bot to insert
	 * @return true on success
	 */
	public boolean insert(ColdBot bot)
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement(INSERT, Statement.RETURN_GENERATED_KEYS))
		{
			int i = 1;
			ps.setString(i++, bot.getName());
			ps.setString(i++, bot.getRace());
			ps.setInt(i++, bot.getClassId());
			ps.setInt(i++, bot.getLevel());
			ps.setLong(i++, bot.getExpIntoLevel());
			ps.setLong(i++, bot.getSp());
			ps.setLong(i++, bot.getAdena());
			ps.setString(i++, bot.getRegion());
			ps.setInt(i++, bot.getX());
			ps.setInt(i++, bot.getY());
			ps.setInt(i++, bot.getZ());
			ps.setString(i++, bot.getActivity());
			ps.setString(i++, bot.getPhase());
			ps.setLong(i++, bot.getCreatedAt());
			ps.setLong(i++, bot.getUpdatedAt());
			ps.setLong(i++, bot.getLastResolvedAt());
			ps.setLong(i++, bot.getNextResolveAt());
			ps.setBoolean(i++, bot.isHotLock());
			ps.setLong(i++, bot.getCharId());
			ps.setLong(i++, bot.getSoulshots());
			ps.setLong(i++, bot.getPotions());
			ps.setInt(i++, bot.getGearTier());
			ps.setString(i++, bot.getGoal() == null ? "hunting" : bot.getGoal());
			ps.setBoolean(i++, bot.isRewardClaimed());
			ps.setString(i++, bot.getStatsJson());
			ps.setString(i++, bot.getZone());
			ps.setString(i++, bot.getTown());
			ps.setLong(i++, bot.getEscapes());
			ps.setString(i++, (bot.getLeg() == null) ? null : bot.getLeg().encode());
			ps.setLong(i++, bot.getLoot());
			ps.setInt(i++, bot.getDeaths());
			ps.setString(i++, (bot.getRisk() == ColdRisk.State.EMPTY) ? null : bot.getRisk().encode());
			ps.setString(i++, (bot.getQuest() == null) ? null : bot.getQuest().encode());
			ps.setString(i++, bot.getSkills());
			ps.setString(i++, bot.getGear());
			final String[] items = bot.getItems().encode(); // bag and warehouse read together, with the adena above
			ps.setString(i++, items[0]);
			ps.setString(i++, items[1]);
			ps.setString(i++, bot.encodePotions());
			ps.setString(i++, bot.encodeArrows());
			ps.setString(i++, bot.encodeParty());
			ps.setString(i++, bot.getQuests().encode());
			ps.setString(i++, bot.encodeCarriedState());
			ps.setString(i++, bot.getRelationships().toJson());
			ps.setString(i++, bot.getHennas());
			ps.executeUpdate();
			try (ResultSet keys = ps.getGeneratedKeys())
			{
				if (keys.next())
				{
					bot.setId(keys.getLong(1));
				}
			}
			return true;
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: failed to insert cold bot '" + bot.getName() + "': " + e.getMessage(), e);
			return false;
		}
	}

	/**
	 * Deletes a bot's row for good.
	 * @param bot the bot
	 * @return true on success
	 */
	public boolean delete(ColdBot bot)
	{
		_dirty.unmark(bot); // no later flush writes a row of a bot that is gone
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("DELETE FROM " + TABLE + " WHERE id=?"))
		{
			ps.setLong(1, bot.getId());
			ps.executeUpdate();
			return true;
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not delete bot '" + bot.getName() + "': " + e.getMessage(), e);
			return false;
		}
	}

	/**
	 * @param charId a character id
	 * @return whether that character exists and belongs to the Living Population account (only those may be deleted
	 *         with their bot)
	 */
	public boolean isLivingCharacter(long charId)
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT account_name FROM characters WHERE charId=?"))
		{
			ps.setLong(1, charId);
			try (ResultSet rs = ps.executeQuery())
			{
				return rs.next() && LIVINGPOP_ACCOUNT.equals(rs.getString(1));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not look up character " + charId + ": " + e.getMessage(), e);
			return false;
		}
	}

	/**
	 * Gives a bot a new name: its character first (when it has one), then its row, so the two never disagree. The
	 * character must not be in the world. Only a character on the Living Population account is touched.
	 * @param bot the bot, still carrying its old name
	 * @param name the new name
	 * @return true when both were renamed
	 */
	public boolean rename(ColdBot bot, String name)
	{
		try (Connection con = DatabaseFactory.getConnection())
		{
			// One transaction: the character and the row get the new name together, or neither does.
			con.setAutoCommit(false);
			try
			{
				if (bot.getCharId() > 0)
				{
					try (PreparedStatement ps = con.prepareStatement("UPDATE characters SET char_name=? WHERE charId=? AND account_name=?"))
					{
						ps.setString(1, name);
						ps.setLong(2, bot.getCharId());
						ps.setString(3, LIVINGPOP_ACCOUNT);
						ps.executeUpdate();
					}
				}
				try (PreparedStatement ps = con.prepareStatement("UPDATE " + TABLE + " SET name=? WHERE id=?"))
				{
					ps.setString(1, name);
					ps.setLong(2, bot.getId());
					ps.executeUpdate();
				}
				con.commit();
				return true;
			}
			catch (Exception e)
			{
				con.rollback();
				throw e;
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not rename bot '" + bot.getName() + "' to '" + name + "': " + e.getMessage(), e);
			return false;
		}
	}

	/**
	 * @param stock the town stock whose trader listings are saved together with the row of the bot that sold to the trader,
	 *            or null while the stock is not saved
	 */
	public void setTownStock(TownStock stock)
	{
		_stock = stock;
	}

	/**
	 * Persists the mutable fields of a resolved bot. When it sold items to a town trader since its last save, the trader's
	 * listings for them are written in the same transaction: the items leave the bot and reach the stock together, or not
	 * at all.
	 * <p>Above speed 1 (a SimSpeed run, while the resolver runs) the row is only marked: {@link #flush()} writes the bot's
	 * state as it is by then, so a bot updated many times costs one write and an older state never lands over a newer one.
	 * A failed write stays marked and is tried again by the next flush. Callers that need the row on disk before they go
	 * on read the table through this class ({@link #loadAll()} flushes first) or call {@link #flush()}.
	 * @param bot the bot to update
	 * @return true on success (above speed 1: true once it is marked)
	 */
	public boolean update(ColdBot bot)
	{
		if (_writeBehind && (LivingClock.speed() > 1))
		{
			_dirty.mark(bot); // no flush from here: the caller may hold the bot's lock, and a flush takes other bots' locks
			return true;
		}
		_dirty.unmark(bot); // speed 1: this write is the newest state
		return writeRow(bot);
	}

	private boolean writeRow(ColdBot bot)
	{
		return writeRow(bot, null);
	}

	/**
	 * Writes one bot's row, read in one piece. The bot's lock comes first, then the stock's: the order a resolver holding the bot (resolveBot) and
	 * then touching the stock also takes them in. @param firstError when not null, a failure goes in [0] (the first one only) instead of the log
	 */
	private boolean writeRow(ColdBot bot, String[] firstError)
	{
		final TownStock stock = _stock;
		synchronized (bot)
		{
			synchronized ((stock == null) ? this : stock)
			{
				return updateLocked(bot, stock, firstError);
			}
		}
	}

	/**
	 * Writes every marked row now, on the calling thread, and returns when all that can be written are. Safe from any thread; waits for a flush
	 * already running. NEVER call it while holding a bot's lock: the flush needs each marked bot's lock, and the resolver holds one while it resolves
	 * that bot above speed 1. Call it before reading rows another way, on a speed change, at a snapshot and at stop. A database that is down is logged once.
	 */
	public void flush()
	{
		_flushLock.lock();
		try
		{
			_lastFlushAt = System.currentTimeMillis();
			_lastFlushSim = LivingClock.now();
			if (_dirty.isEmpty())
			{
				return;
			}
			final String[] first = new String[1];
			final int[] streak = new int[1];
			final int failed = _dirty.flush(bot ->
			{
				if (streak[0] >= FLUSH_MAX_FAILURES)
				{
					return false; // not tried: WriteBehind puts it back, so it stays marked
				}
				final boolean ok = writeRow(bot, first);
				streak[0] = ok ? 0 : (streak[0] + 1);
				return ok;
			});
			if (failed > 0)
			{
				LOGGER.warning("LivingPopulation: " + failed + " bot row(s) are not written yet and stay queued for the next flush" + ((streak[0] >= FLUSH_MAX_FAILURES) ? " (the database looks down: rows after the third failure were not tried)" : "") + ": " + first[0]);
			}
		}
		finally
		{
			_flushLock.unlock();
		}
	}

	/**
	 * The resolver's tick ended: hands the marked rows to the flusher thread when 5 real seconds or 10 sim minutes have passed since the last flush,
	 * whichever comes first. Returns at once; the resolver never waits for the database.
	 */
	public void tickEnded()
	{
		final ExecutorService flusher = _flusher;
		if ((flusher == null) || _flushQueued || _dirty.isEmpty())
		{
			return;
		}
		if (((System.currentTimeMillis() - _lastFlushAt) < FLUSH_REAL_MS) && ((LivingClock.now() - _lastFlushSim) < FLUSH_SIM_MS))
		{
			return;
		}
		_flushQueued = true;
		try
		{
			flusher.execute(() ->
			{
				try
				{
					flush();
				}
				catch (RuntimeException e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: the row flush failed: " + e.getMessage(), e);
				}
				finally
				{
					_flushQueued = false;
				}
			});
		}
		catch (RuntimeException e)
		{
			_flushQueued = false; // the flusher was shut down: the next forced flush writes them
		}
	}

	/** @return whether updates are being held back for a flush now (the resolver runs and the speed is above 1) */
	public boolean writesBehind()
	{
		return _writeBehind && (LivingClock.speed() > 1);
	}

	/** @param on whether updates above speed 1 are held until a flush; turned off, every update writes at once (and the flusher thread ends) */
	public void setWriteBehind(boolean on)
	{
		_writeBehind = on;
		synchronized (_flusherLock)
		{
			if (on && (_flusher == null))
			{
				_flusher = Executors.newSingleThreadExecutor(runnable ->
				{
					final Thread thread = new Thread(runnable, "LivingPopulation-RowFlusher");
					thread.setDaemon(true);
					return thread;
				});
			}
			else if (!on && (_flusher != null))
			{
				_flusher.shutdown();
				_flusher = null;
			}
		}
	}

	private boolean updateLocked(ColdBot bot, TownStock stock, String[] firstError)
	{
		final List<String> sold = (stock == null) ? List.of() : bot.takeSoldToTrader();
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement(UPDATE))
		{
			if (sold.isEmpty())
			{
				write(ps, bot);
				return true;
			}
			con.setAutoCommit(false);
			try
			{
				write(ps, bot);
				saveTrader(con, stock, bot.getId(), sold);
				con.commit();
				stock.commitSales(bot.getId());
			}
			catch (Exception e)
			{
				con.rollback();
				throw e;
			}
			finally
			{
				con.setAutoCommit(true);
			}
			return true;
		}
		catch (Exception e)
		{
			sold.forEach(entry -> bot.soldToTrader(entry.substring(entry.indexOf(':') + 1), Integer.parseInt(entry.substring(0, entry.indexOf(':'))))); // written with the next save
			if (firstError == null)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: failed to update cold bot id " + bot.getId() + ": " + e.getMessage(), e);
			}
			else if (firstError[0] == null)
			{
				firstError[0] = "bot id " + bot.getId() + ": " + e;
			}
			return false;
		}
	}

	/** Fills in and runs the row update. */
	private static void write(PreparedStatement ps, ColdBot bot) throws Exception
	{
		synchronized (bot) // a class switch (ColdBot.switchClass) swaps several fields at once: the row is read in one piece
		{
			int i = 1;
			ps.setInt(i++, bot.getClassId());
			ps.setInt(i++, bot.getLevel());
			ps.setLong(i++, bot.getExpIntoLevel());
			ps.setLong(i++, bot.getSp());
			ps.setLong(i++, bot.getAdena());
			ps.setString(i++, bot.getRegion());
			ps.setInt(i++, bot.getX());
			ps.setInt(i++, bot.getY());
			ps.setInt(i++, bot.getZ());
			ps.setString(i++, bot.getActivity());
			ps.setString(i++, bot.getPhase());
			ps.setLong(i++, bot.getUpdatedAt());
			ps.setLong(i++, bot.getLastResolvedAt());
			ps.setLong(i++, bot.getNextResolveAt());
			ps.setBoolean(i++, bot.isHotLock());
			ps.setLong(i++, bot.getCharId());
			ps.setLong(i++, bot.getSoulshots());
			ps.setLong(i++, bot.getPotions());
			ps.setInt(i++, bot.getGearTier());
			ps.setString(i++, bot.getGoal() == null ? "hunting" : bot.getGoal());
			ps.setBoolean(i++, bot.isRewardClaimed());
			ps.setString(i++, bot.getStatsJson());
			ps.setString(i++, bot.getZone());
			ps.setString(i++, bot.getTown());
			ps.setLong(i++, bot.getEscapes());
			ps.setString(i++, (bot.getLeg() == null) ? null : bot.getLeg().encode());
			ps.setLong(i++, bot.getLoot());
			ps.setInt(i++, bot.getDeaths());
			ps.setString(i++, (bot.getRisk() == ColdRisk.State.EMPTY) ? null : bot.getRisk().encode());
			ps.setString(i++, (bot.getQuest() == null) ? null : bot.getQuest().encode());
			ps.setString(i++, bot.getSkills());
			ps.setString(i++, bot.getGear());
			final String[] items = bot.getItems().encode(); // bag and warehouse read together, with the adena above
			ps.setString(i++, items[0]);
			ps.setString(i++, items[1]);
			ps.setString(i++, bot.encodePotions());
			ps.setString(i++, bot.encodeArrows());
			ps.setString(i++, bot.encodeParty());
			ps.setString(i++, bot.getQuests().encode());
			ps.setString(i++, bot.encodeCarriedState());
			ps.setString(i++, bot.getRelationships().toJson());
			ps.setString(i++, bot.getHennas());
			ps.setLong(i++, bot.getId());
		}
		ps.executeUpdate();
	}

	/** Writes the trader's listings a bot's sale changed, with their current counts, on the bot's own connection. */
	private static void saveTrader(Connection con, TownStock stock, long botId, List<String> sold) throws Exception
	{
		try (PreparedStatement replace = con.prepareStatement("REPLACE INTO living_town_listings (town,owner_id,item_id,quantity) VALUES (?,?,?,?)");
			PreparedStatement delete = con.prepareStatement("DELETE FROM living_town_listings WHERE town=? AND owner_id=? AND item_id=?"))
		{
			for (String entry : sold)
			{
				final int itemId = Integer.parseInt(entry.substring(0, entry.indexOf(':')));
				final String town = entry.substring(entry.indexOf(':') + 1);
				final long count = stock.count(town, TownStock.TRADER, itemId) + stock.pendingSale(botId, town, itemId);
				final PreparedStatement ps = (count > 0) ? replace : delete;
				ps.setString(1, town);
				ps.setLong(2, TownStock.TRADER);
				ps.setInt(3, itemId);
				if (count > 0)
				{
					ps.setLong(4, count);
				}
				ps.addBatch();
			}
			replace.executeBatch();
			delete.executeBatch();
		}
	}
}
