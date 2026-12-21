package org.l2jmobius.gameserver.data.xml;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.model.teleporter.TeleportHolder;
import org.l2jmobius.gameserver.model.teleporter.TeleportLocation;
import org.l2jmobius.gameserver.modules.ModuleResourceRegistry;
import org.l2jmobius.gameserver.modules.ModuleResourceType;

/**
 * Module teleport lists of a loaded list's name add their places (module-places-merge). Run by tests/run_teleporter_places.sh from an empty
 * working folder: the loader reads the stock lists from ./data/teleporters.
 */
public class TeleporterModulePlacesTest
{
	private static int failures = 0;
	
	public static void main(String[] args) throws Exception
	{
		if (new File("data").exists())
		{
			throw new IllegalStateException("run from an empty working folder (tests/run_teleporter_places.sh)");
		}
		
		final Path work = new File(".").getCanonicalFile().toPath();
		final String xsd = new File(args.length > 0 ? args[0] : "dist/game/data/xsd/teleporterData.xsd").getCanonicalFile().toURI().toString();
		write(work.resolve("data/teleporters/stock.xml"), xsd, "NORMAL", place("A", 1), place("B", 2));
		write(work.resolve("data/teleporters/other/other.xml"), xsd, "OTHER", place("Z", 9));
		final Path low = work.resolve("modules/low/data/teleporters");
		final Path high = work.resolve("modules/high/data/teleporters");
		write(low.resolve("m.xml"), xsd, "NORMAL", place("B", 200), place("C", 3)); // B clashes with stock
		write(high.resolve("m.xml"), xsd, "NORMAL", place("A", 100), place("D", 4), place("C", 300)); // A clashes with stock, C with the lower module
		final ModuleResourceRegistry registry = ModuleResourceRegistry.getInstance();
		registry.register(ModuleResourceType.TELEPORTERS, high.toFile(), "High"); // discovery registers the highest priority first
		registry.register(ModuleResourceType.TELEPORTERS, low.toFile(), "Low");
		
		final List<String> warnings = new ArrayList<>();
		Logger.getLogger(TeleporterData.class.getName()).addHandler(new Handler()
		{
			@Override
			public void publish(LogRecord record)
			{
				if (record.getLevel().intValue() >= java.util.logging.Level.WARNING.intValue())
				{
					warnings.add(record.getMessage());
				}
			}
			
			@Override
			public void flush()
			{
			}
			
			@Override
			public void close()
			{
			}
		});
		
		check("capability constant", "module-places-merge".equals(TeleporterData.MODULE_PLACES_MERGE));
		final TeleporterData data = new TeleporterData();
		final String first = describe(data.getHolder(30006, "NORMAL"));
		check("stock places first, then each module's new places in priority order; stock coordinates kept: " + first, "A:1 B:2 C:3 D:4".equals(first));
		check("an unrelated stock list is unchanged: " + describe(data.getHolder(30006, "OTHER")), "Z:9".equals(describe(data.getHolder(30006, "OTHER"))));
		check("three clashes logged: " + warnings, warnings.size() == 3);
		check("warning names module, place, list and npc", warnings.stream().anyMatch(w -> w.contains("'Low'") && w.contains("place 'B'") && w.contains("'NORMAL'") && w.contains("npc 30006")));
		check("high module's clashes with stock and with the lower module are logged", warnings.stream().anyMatch(w -> w.contains("'High'") && w.contains("place 'A'")) && warnings.stream().anyMatch(w -> w.contains("'High'") && w.contains("place 'C'")));
		
		// A module list with a new list name is added as before.
		write(low.resolve("new.xml"), xsd, "NOBLES_TOKEN", place("H", 7));
		warnings.clear();
		data.load();
		check("reload gives the same result: " + describe(data.getHolder(30006, "NORMAL")), first.equals(describe(data.getHolder(30006, "NORMAL"))));
		check("reload logs the same warnings: " + warnings, warnings.size() == 3);
		check("a new list name is added: " + describe(data.getHolder(30006, "NOBLES_TOKEN")), "H:7".equals(describe(data.getHolder(30006, "NOBLES_TOKEN"))));
		check("location ids follow the merged order", data.getHolder(30006, "NORMAL").getLocation(3).getName().equals("D") && (data.getHolder(30006, "NORMAL").getLocation(3).getId() == 3));
		
		System.out.println(failures == 0 ? "TeleporterModulePlacesTest: all passed" : "TeleporterModulePlacesTest: " + failures + " FAILED");
		System.exit(failures == 0 ? 0 : 1);
	}
	
	private static String place(String name, int x)
	{
		return "<location name=\"" + name + "\" x=\"" + x + "\" y=\"0\" z=\"0\" />";
	}
	
	private static void write(Path file, String xsd, String type, String... places) throws Exception
	{
		Files.createDirectories(file.getParent());
		Files.writeString(file, "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<list xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:noNamespaceSchemaLocation=\"" + xsd + "\">\n<npc id=\"30006\"><teleport type=\"" + type + "\">" + String.join("", places) + "</teleport></npc>\n</list>\n");
	}
	
	private static String describe(TeleportHolder holder)
	{
		if (holder == null)
		{
			return "none";
		}
		final List<String> out = new ArrayList<>();
		for (TeleportLocation location : holder.getLocations())
		{
			out.add(location.getName() + ":" + location.getX());
		}
		return String.join(" ", out);
	}
	
	private static void check(String what, boolean ok)
	{
		if (!ok)
		{
			failures++;
		}
		System.out.println((ok ? "  ok   " : "  FAIL ") + what);
	}
}
