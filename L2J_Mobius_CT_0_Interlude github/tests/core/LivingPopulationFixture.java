package org.l2jmobius.gameserver.livingpop;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.l2jmobius.gameserver.config.ServerConfig;

/** Test-only reflection into the same manager API and state on both revisions. */
final class LivingPopulationFixture
{
	static int checks;
	static void check(boolean value, String message)
	{
		checks++;
		if (!value) { throw new AssertionError(message); }
	}
	static Field field(Class<?> type, String name) throws Exception
	{
		while (type != null)
		{
			try { Field f = type.getDeclaredField(name); f.setAccessible(true); return f; }
			catch (NoSuchFieldException e) { type = type.getSuperclass(); }
		}
		throw new NoSuchFieldException(name);
	}
	static Object stateOwner(Object owner, String name) throws Exception
	{
		try { field(owner.getClass(), name); return owner; }
		catch (NoSuchFieldException absent)
		{
			// State ownership can move while the same characterization runs on the old facade.
			for (String member : List.of("_orders", "_testGear", "_social", "_playerParties", "_stateFiles", "_worldActivities", "_coldResolver", "_raidRuntime"))
			{
				try
				{
					Object component = field(owner.getClass(), member).get(owner);
					field(component.getClass(), name);
					return component;
				}
				catch (NoSuchFieldException next) { }
			}
			throw absent;
		}
	}
	static Object get(Object owner, String name) throws Exception { Object state = stateOwner(owner, name); return field(state.getClass(), name).get(state); }
	static void set(Object owner, String name, Object value) throws Exception { Object state = stateOwner(owner, name); field(state.getClass(), name).set(state, value); }
	static Object call(Object owner, String name) throws Exception
	{
		var method = LivingPopulationManager.class.getDeclaredMethod(name);
		method.setAccessible(true);
		try { return method.invoke(owner); }
		catch (InvocationTargetException e)
		{
			if (e.getCause() instanceof Exception failure) { throw failure; }
			throw e;
		}
	}
	static <T> T allocate(Class<T> type) throws Exception
	{
		Class<?> unsafe = Class.forName("sun.misc.Unsafe");
		Field f = unsafe.getDeclaredField("theUnsafe"); f.setAccessible(true);
		return type.cast(unsafe.getMethod("allocateInstance", Class.class).invoke(f.get(null), type));
	}
	static final class Manager extends LivingPopulationManager
	{
		Runnable atSync = () -> { };
		int syncs;
		@Override synchronized void syncShopkeepers() { syncs++; atSync.run(); }
	}
	static Manager manager(Path root) throws Exception
	{
		Files.createDirectories(root);
		ServerConfig.DATAPACK_ROOT = root.toFile();
		Manager manager = new Manager();
		var original = LivingPopulationConfig.defaults();
		var components = LivingPopulationConfig.class.getRecordComponents();
		Class<?>[] types = new Class<?>[components.length];
		Object[] values = new Object[components.length];
		for (int i = 0; i < components.length; i++)
		{
			types[i] = components[i].getType();
			values[i] = components[i].getAccessor().invoke(original);
			if (components[i].getName().equals("snapshotFile")) { values[i] = root.resolve("LivingPopulation.json").toString(); }
		}
		set(manager, "_config", LivingPopulationConfig.class.getDeclaredConstructor(types).newInstance(values));
		return manager;
	}
	@SuppressWarnings("unchecked")
	static List<ColdBot> bots(Manager manager) throws Exception { return (List<ColdBot>) get(manager, "_bots"); }
	static ColdBot bot(long id)
	{
		ColdBot bot = new ColdBot(); bot.setId(id); bot.setName("Fixture" + id);
		bot.setRace("Human"); bot.setClassId(0); bot.setLevel(20); bot.setAdena(1000);
		bot.setActivity(ColdLife.HUNTING); bot.setPhase("cold"); bot.setSkills("");
		return bot;
	}
	static void freezeTime(long now) throws Exception
	{
		field(LivingClock.class, "_speed").setInt(null, 2);
		field(LivingClock.class, "_sim").setLong(null, now);
	}
}
