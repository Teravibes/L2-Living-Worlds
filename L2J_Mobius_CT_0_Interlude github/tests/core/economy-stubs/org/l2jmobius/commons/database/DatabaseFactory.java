package org.l2jmobius.commons.database;

import java.sql.Connection;
import java.util.function.Supplier;

/** JDBC boundary for the native economy failure-injection harness. */
public final class DatabaseFactory
{
	public static Supplier<Connection> connection;
	public static Connection getConnection() { return connection.get(); }
}
