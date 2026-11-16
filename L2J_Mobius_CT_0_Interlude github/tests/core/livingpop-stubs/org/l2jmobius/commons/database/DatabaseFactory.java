package org.l2jmobius.commons.database;

import java.sql.Connection;
import java.util.function.Supplier;

/** Fail closed: native fixtures cannot accidentally connect to a player database. */
public final class DatabaseFactory
{
	public static Supplier<Connection> connection = () -> { throw new AssertionError("Unexpected database access"); };
	public static Connection getConnection() { return connection.get(); }
}
