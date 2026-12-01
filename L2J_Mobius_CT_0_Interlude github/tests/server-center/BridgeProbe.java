import java.nio.charset.StandardCharsets;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.ui.ServerCenterBridge;

/** Isolated bridge exercise. Run in a disposable build directory, never a live server folder. */
public class BridgeProbe
{
	public static void main(String[] args) throws Exception
	{
		if ((args.length > 0) && args[0].equals("early"))
		{
			ServerCenterBridge.prepare();
			System.err.println("Early startup failure");
			Logger.getLogger("probe").info("Config update: early info"); // Logged before log.cfg, must stay INFO.
			java.util.logging.LogManager.getLogManager().readConfiguration(new java.io.ByteArrayInputStream(".level=INFO\n".getBytes(StandardCharsets.UTF_8)));
		}
		ServerCenterBridge.start();
		ServerCenterBridge.start(); // Repeated attachment must not duplicate entries.
		ServerCenterBridge.ready(() -> new int[] { 3, 17 });
		Logger.getLogger("probe").log(Level.WARNING, "Restock: café 补给 🧙\nsecond line", new IllegalStateException("Test exception"));
		System.out.write("Split UTF-8: 补给".getBytes(StandardCharsets.UTF_8));
		System.out.println();
		System.err.println("stderr probe");
		if ((args.length > 0) && args[0].equals("rotate"))
		{
			final String payload = "x".repeat(8192);
			for (int i = 0; i < 1100; i++)
			{
				Logger.getLogger("probe").info(i + ": " + payload);
			}
		}
		Thread.sleep(2300);
	}
}
