import java.nio.file.Path;

import org.l2jmobius.gameserver.model.script.ScriptSource;

/** A quest made outside the stock script loader (a module's onEnable) has no current script: it must not throw. */
public class ScriptSourceTest
{
	private static int failures;
	
	private static void check(String name, boolean ok)
	{
		if (!ok)
		{
			failures++;
			System.out.println("FAIL " + name);
		}
	}
	
	public static void main(String[] args)
	{
		check("null loading script gives null", ScriptSource.of(null) == null);
		final Path p = Path.of("a/../b/Q.java").toAbsolutePath();
		check("stock path is normalised", ScriptSource.of(p).equals(Path.of(p.toUri())));
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("ScriptSourceTest OK");
	}
}
