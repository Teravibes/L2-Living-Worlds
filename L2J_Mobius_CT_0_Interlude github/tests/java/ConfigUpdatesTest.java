import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

import org.l2jmobius.commons.util.ConfigUpdates;

/**
 * Installing the config files of a patch: backups, kept player settings, new settings, first install without a record
 * of the shipped file, unchanged re-shipped files and the area each server handles.
 */
public class ConfigUpdatesTest
{
	private static int checks;

	private static void check(boolean condition, String message)
	{
		checks++;
		if (!condition)
		{
			throw new AssertionError(message);
		}
	}

	private static void write(Path file, String text) throws IOException
	{
		Files.createDirectories(file.getParent());
		Files.write(file, text.getBytes(StandardCharsets.ISO_8859_1));
	}

	private static String read(Path file) throws IOException
	{
		return new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
	}

	private static Path fresh(String version) throws IOException
	{
		final Path root = Files.createTempDirectory("config-updates-test");
		write(root.resolve("launcher/version.txt"), version + "\r\n");
		return root;
	}

	private static void delete(Path root) throws IOException
	{
		try (Stream<Path> all = Files.walk(root))
		{
			for (Path path : all.sorted(Comparator.reverseOrder()).toList())
			{
				Files.delete(path);
			}
		}
	}

	public static void main(String[] args) throws IOException
	{
		mergeKeepsWhatThePlayerChanged();
		firstPatchWithoutRecordOnlyBacksUp();
		unchangedFileIsLeftAlone();
		newFileAndAreas();
		continuationLinesAndOddFiles();
		System.out.println("ConfigUpdatesTest: " + checks + " checks passed");
	}

	private static void mergeKeepsWhatThePlayerChanged() throws IOException
	{
		final Path root = fresh("v0.4.8");
		final String shipped = "# Rates\r\nRateXp = 1\r\nRateSp = 1\r\n# Drops\r\nRateDrop = 1\r\nOldKey = a\r\nOldKey2 = b\r\n";
		final String mine = "# Rates\r\nRateXp = 50\r\nRateSp = 1\r\n# Drops\r\nRateDrop=7\r\nOldKey = a\r\nOldKey2 = changed\r\nMyOwnKey = mine\r\n";
		final String next = "# Rates (new comment)\r\nRateXp = 2\r\nRateSp = 3\r\n# Drops\r\nRateDrop = 1\r\nNewKey = fresh\r\n";
		write(root.resolve("config-backup/shipped/game/config/Rates.ini"), shipped);
		write(root.resolve("game/config/Rates.ini"), mine);
		write(root.resolve("config-updates/game/config/Rates.ini"), next);

		final ConfigUpdates.Report report = ConfigUpdates.apply(root, "game");
		final String merged = read(root.resolve("game/config/Rates.ini"));
		check(merged.startsWith("# Rates (new comment)\r\n"), "the new file's comments arrive");
		check(merged.contains("RateXp = 50\r\n"), "a value the player changed is kept");
		check(merged.contains("RateSp = 3\r\n"), "a value the player never touched takes the new default");
		check(merged.contains("RateDrop=7\r\n") && !merged.contains("RateDrop = 1"), "the player's own line is kept as written");
		check(merged.contains("NewKey = fresh\r\n"), "a new setting is added");
		check(!merged.contains("OldKey"), "settings no longer shipped are dropped, changed or not");
		check(merged.contains("# Kept from your previous file") && merged.endsWith("MyOwnKey = mine\r\n"), "a setting the player added is kept at the end");
		check(read(root.resolve("config-backup/before-v0.4.8/game/config/Rates.ini")).equals(mine), "the player's old file is backed up with the same folders");
		check(read(root.resolve("config-backup/shipped/game/config/Rates.ini")).equals(next), "the record of the shipped file is the new one");
		check(!Files.exists(root.resolve("config-updates")), "the pending folder is emptied and removed");
		final String changes = read(root.resolve("config-backup/before-v0.4.8/CHANGES.txt"));
		check(changes.contains("RateXp = 50 (new default 2)") && changes.contains("OldKey2 (you had changed)") && changes.contains("MyOwnKey = mine"), "the report names every kept, removed and added setting");
		check(report.lines().get(0).startsWith("game/config/Rates.ini: updated, 2 of your settings kept"), "the log names the file and what was kept");

		// A second patch keeps the first backup and merges against the new record.
		write(root.resolve("config-updates/game/config/Rates.ini"), next.replace("RateSp = 3", "RateSp = 4"));
		ConfigUpdates.apply(root, "game");
		final String again = read(root.resolve("game/config/Rates.ini"));
		check(again.contains("RateXp = 50\r\n") && again.contains("RateSp = 4\r\n") && again.contains("MyOwnKey = mine"), "a later patch still keeps the player's settings");
		check(read(root.resolve("config-backup/before-v0.4.8/game/config/Rates.ini")).equals(mine), "an existing backup is never overwritten");
		delete(root);
	}

	private static void firstPatchWithoutRecordOnlyBacksUp() throws IOException
	{
		final Path root = fresh("v0.4.8");
		write(root.resolve("game/config/General.ini"), "A = mine\n");
		write(root.resolve("config-updates/game/config/General.ini"), "A = 1\nB = 2\n");
		final ConfigUpdates.Report report = ConfigUpdates.apply(root, "game");
		check(read(root.resolve("game/config/General.ini")).equals("A = 1\nB = 2\n"), "without a record the new file is installed");
		check(read(root.resolve("config-backup/before-v0.4.8/game/config/General.ini")).equals("A = mine\n"), "and the old one is backed up");
		check(Files.exists(root.resolve("config-backup/shipped/game/config/General.ini")), "the record exists for the next patch");
		check(report.lines().get(0).contains("could not be told apart"), "the log says why the settings were not carried over");
		delete(root);
	}

	private static void unchangedFileIsLeftAlone() throws IOException
	{
		final Path root = fresh("v0.4.8");
		write(root.resolve("config-backup/shipped/game/config/Feature.ini"), "X = 1\n");
		write(root.resolve("game/config/Feature.ini"), "X = 9\n");
		write(root.resolve("config-updates/game/config/Feature.ini"), "X = 1\n");
		ConfigUpdates.apply(root, "game");
		check(read(root.resolve("game/config/Feature.ini")).equals("X = 9\n"), "a re-shipped unchanged file leaves the player's file alone");
		check(!Files.exists(root.resolve("config-backup/before-v0.4.8/game/config/Feature.ini")), "nothing changed, so nothing is backed up");

		// The player's file already equals the new one: nothing to tell, only the record moves on.
		write(root.resolve("game/config/Same.ini"), "Y = 2\n");
		write(root.resolve("config-updates/game/config/Same.ini"), "Y = 2\n");
		final ConfigUpdates.Report report = ConfigUpdates.apply(root, "game");
		check(report.lines().isEmpty() && read(root.resolve("config-backup/shipped/game/config/Same.ini")).equals("Y = 2\n"), "an identical file is silent");
		delete(root);
	}

	private static void newFileAndAreas() throws IOException
	{
		final Path root = fresh("");
		write(root.resolve("config-updates/game/modules/living-population/config/module.ini"), "P = 1\n");
		write(root.resolve("config-updates/login/config/LoginServer.ini"), "L = 1\n");
		ConfigUpdates.apply(root, "game");
		check(read(root.resolve("game/modules/living-population/config/module.ini")).equals("P = 1\n"), "a file the player lacks is installed");
		check(Files.exists(root.resolve("config-updates/login/config/LoginServer.ini")) && !Files.exists(root.resolve("login/config/LoginServer.ini")), "the game server leaves the login server's files alone");
		ConfigUpdates.apply(root, "login");
		check(read(root.resolve("login/config/LoginServer.ini")).equals("L = 1\n") && !Files.exists(root.resolve("config-updates")), "the login server installs its own");

		// No version stamp: the backup folder is named after the time instead.
		write(root.resolve("game/config/T.ini"), "T = mine\n");
		write(root.resolve("config-updates/game/config/T.ini"), "T = 1\n");
		final ConfigUpdates.Report report = ConfigUpdates.apply(root, "game");
		check(report.backupFolder().getFileName().toString().matches("before-\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}"), "without a version the backup folder carries the time");
		check(ConfigUpdates.apply(root, "game").lines().isEmpty(), "nothing pending: nothing happens");
		delete(root);
	}

	private static void continuationLinesAndOddFiles() throws IOException
	{
		final Path root = fresh("v1");
		final String shipped = "List = 1,\\\n  2\nPlain : a\n";
		final String mine = "List = 1,\\\n  2,\\\n  3\nPlain : a\n";
		final String next = "List = 1,\\\n  2\nPlain : b\nUml = é\n";
		write(root.resolve("config-backup/shipped/game/config/C.ini"), shipped);
		write(root.resolve("game/config/C.ini"), mine);
		write(root.resolve("config-updates/game/config/C.ini"), next);
		ConfigUpdates.apply(root, "game");
		check(read(root.resolve("game/config/C.ini")).equals("List = 1,\\\n  2,\\\n  3\nPlain : b\nUml = é\n"), "a value over several lines is kept whole, ':' separators and other bytes survive");

		// Not an .ini: replaced after a backup.
		write(root.resolve("config-backup/shipped/game/config/a.xml"), "<a/>");
		write(root.resolve("game/config/a.xml"), "<a x='1'/>");
		write(root.resolve("config-updates/game/config/a.xml"), "<a y='2'/>");
		ConfigUpdates.apply(root, "game");
		check(read(root.resolve("game/config/a.xml")).equals("<a y='2'/>") && read(root.resolve("config-backup/before-v1/game/config/a.xml")).equals("<a x='1'/>"), "other files are replaced and backed up");
		delete(root);
	}
}
