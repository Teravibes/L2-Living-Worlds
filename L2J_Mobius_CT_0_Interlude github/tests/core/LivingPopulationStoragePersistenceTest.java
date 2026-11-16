package org.l2jmobius.gameserver.livingpop;

import static org.l2jmobius.gameserver.livingpop.LivingPopulationFixture.*;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.l2jmobius.commons.database.DatabaseFactory;

/** Actual Storage.toTrader -> ColdBotDao transaction, with JDBC commits isolated. */
public class LivingPopulationStoragePersistenceTest
{
	private static long savedStock, savedBalance;
	private static String failure;
	private static Connection connection()
	{
		long[] transaction = {savedStock, savedBalance};
		return (Connection) Proxy.newProxyInstance(LivingPopulationStoragePersistenceTest.class.getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, args) ->
		{
			switch (method.getName())
			{
				case "getAutoCommit": return true;
				case "prepareStatement": return statement((String) args[0], transaction);
				case "commit":
					if ("commit".equals(failure)) { throw new SQLException("injected commit failure"); }
					savedStock = transaction[0]; savedBalance = transaction[1]; return null;
				default: return method.getReturnType() == boolean.class ? false : null;
			}
		});
	}
	private static PreparedStatement statement(String sql, long[] transaction)
	{
		Map<Integer, Object> parameters = new HashMap<>();
		List<Map<Integer, Object>> batch = new ArrayList<>();
		return (PreparedStatement) Proxy.newProxyInstance(LivingPopulationStoragePersistenceTest.class.getClassLoader(), new Class<?>[] {PreparedStatement.class}, (proxy, method, args) ->
		{
			String name = method.getName();
			if (name.startsWith("set") && args != null && args.length >= 2) { parameters.put((Integer) args[0], args[1]); return null; }
			if (name.equals("executeUpdate"))
			{
				if ("row".equals(failure)) { throw new SQLException("injected row failure"); }
				transaction[1] = ((Number) parameters.get(5)).longValue(); return 1;
			}
			if (name.equals("addBatch")) { batch.add(new HashMap<>(parameters)); return null; }
			if (name.equals("executeBatch"))
			{
				if (sql.startsWith("REPLACE"))
				{
					if ("stock".equals(failure)) { throw new SQLException("injected stock failure"); }
					for (Map<Integer, Object> row : batch) { transaction[0] = ((Number) row.get(4)).longValue(); }
				}
				return new int[batch.size()];
			}
			return method.getReturnType() == boolean.class ? false : null;
		});
	}
	public static void main(String[] args) throws Exception
	{
		DatabaseFactory.connection = LivingPopulationStoragePersistenceTest::connection;
		for (String point : List.of("row", "stock", "commit"))
		{
			Manager manager = manager(Path.of(System.getProperty("lw.test.root")).resolve(point));
			TownStock stock = (TownStock) get(manager, "_townStock");
			stock.add("Test", TownStock.TRADER, 100, 7); stock.clean();
			ColdBot bot = bot(1); bot.setAdena(500);
			set(manager, "_stockSaving", true);
			((ColdLife.Storage) get(manager, "_storage")).toTrader(bot, "Test", 100, 10);
			check(stock.count("Test", 100) == 7, "storage stages rather than exposes unsaved sale");
			ColdBotDao dao = new ColdBotDao(); dao.setTownStock(stock);
			savedStock = 7; savedBalance = 0; failure = point;
			check(!dao.update(bot), "actual DAO reports injected " + point + " failure");
			new TownStockDao().save(stock);
			check(savedStock == 7 && savedBalance == 0 && stock.count("Test", 100) == 7, "rollback retains old committed world at " + point);
			failure = null; check(dao.update(bot), "retry succeeds");
			check(savedStock == 17 && savedBalance == 500 && stock.count("Test", 100) == 17, "retry publishes and commits both sides once");
			check(dao.update(bot), "later ordinary save succeeds");
			new TownStockDao().save(stock); check(savedStock == 17, "snapshot cannot duplicate committed sale");
			System.out.println("OBS:transaction:" + point + ":" + savedStock + ":" + savedBalance);
		}
		System.out.println("Storage persistence: " + checks + " checks passed");
	}
}
