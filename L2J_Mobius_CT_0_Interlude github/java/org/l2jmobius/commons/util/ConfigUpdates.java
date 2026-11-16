package org.l2jmobius.commons.util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * Installs the config files a patch brought without losing the player's own settings.
 * <p>
 * A patch does not put config files at their real paths: the launcher that applies it would overwrite the player's
 * edited copies. It puts them under {@code config-updates/} in the install folder, with the same folder structure
 * ({@code config-updates/game/config/Rates.ini}). At its next start each server installs the files of its own folder
 * ({@code game} or {@code login}) before it reads any config:
 * <ul>
 * <li>A file the player does not have is installed as it is.</li>
 * <li>Before a file of the player's is changed, it is copied to {@code config-backup/before-<version>/}, same structure.</li>
 * <li>An .ini file is merged: a setting the player changed from what we shipped keeps the player's value, every other
 * setting takes the new file's value, new settings are added and settings we removed are dropped. Settings the player
 * added that we never shipped are kept at the end of the file.</li>
 * <li>When the new file is the one we shipped before, the player's file is left exactly as it is.</li>
 * <li>Without a record of the file we shipped before, the player's changes cannot be told from old defaults, so the
 * new file is installed and the old one is only backed up.</li>
 * </ul>
 * The record is {@code config-backup/shipped/<path>}: a copy of each config file as we shipped it, written by the pack
 * builder and refreshed here after each install. What happened is written to {@code CHANGES.txt} in the backup folder
 * and to the log. A failure never stops the server: the file stays pending and is tried again at the next start.
 */
public final class ConfigUpdates
{
	private static final Logger LOGGER = Logger.getLogger(ConfigUpdates.class.getName());

	public static final String PENDING_FOLDER = "config-updates";
	public static final String BACKUP_FOLDER = "config-backup";
	public static final String SHIPPED_FOLDER = "shipped";
	public static final String REPORT_FILE = "CHANGES.txt";

	private ConfigUpdates()
	{
	}

	/**
	 * Installs the pending config files of the server that runs in this folder (its working folder, {@code game} or
	 * {@code login} of the install). Never throws.
	 * @param serverDir the server's working folder
	 */
	public static void applyForServerIn(Path serverDir)
	{
		try
		{
			final Path dir = serverDir.toAbsolutePath().normalize();
			final Path root = dir.getParent();
			if ((root == null) || (dir.getFileName() == null))
			{
				return;
			}
			final Report report = apply(root, dir.getFileName().toString());
			for (String line : report.lines)
			{
				LOGGER.info("Config update: " + line);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "Config update: could not install the config files of the patch, they stay in " + PENDING_FOLDER + " and are tried again at the next start.", e);
		}
	}

	/** What one run did, one line per file or setting, for the log. */
	public static final class Report
	{
		final List<String> lines = new ArrayList<>();
		Path backupFolder;

		public List<String> lines()
		{
			return lines;
		}

		public Path backupFolder()
		{
			return backupFolder;
		}
	}

	/**
	 * Installs every pending file under {@code root/config-updates/<area>/}.
	 * @param root the install folder (the one that holds game, login and launcher)
	 * @param area the server's folder name, game or login
	 * @return what was done
	 * @throws IOException when a file cannot be read or written; files done before it stay done
	 */
	public static Report apply(Path root, String area) throws IOException
	{
		final Report report = new Report();
		final Path pendingRoot = root.resolve(PENDING_FOLDER);
		final Path pendingArea = pendingRoot.resolve(area);
		if (!Files.isDirectory(pendingArea))
		{
			return report;
		}

		final List<Path> pending;
		try (Stream<Path> files = Files.walk(pendingArea))
		{
			pending = files.filter(Files::isRegularFile).sorted().toList();
		}

		final Path backupFolder = root.resolve(BACKUP_FOLDER).resolve("before-" + versionName(root));
		report.backupFolder = backupFolder;
		final StringBuilder changes = new StringBuilder();
		for (Path file : pending)
		{
			final Path relative = pendingRoot.relativize(file);
			final String text = installOne(root, relative, file, backupFolder);
			if (text != null)
			{
				changes.append(text);
				for (String line : text.split("\n"))
				{
					if (!line.isBlank() && !line.startsWith("    "))
					{
						report.lines.add(line.trim());
					}
				}
			}
		}
		if (changes.length() > 0)
		{
			Files.createDirectories(backupFolder);
			final Path reportFile = backupFolder.resolve(REPORT_FILE);
			final String header = Files.exists(reportFile) ? "" : "What the update did to your config files. Your old files are in this folder, with the same folders as the server.\r\n\r\n";
			Files.writeString(reportFile, header + changes.toString().replace("\n", "\r\n"), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			report.lines.add("details and your old files: " + root.relativize(backupFolder));
		}
		removeEmptyFolders(pendingArea);
		removeEmptyFolders(pendingRoot);
		return report;
	}

	/** @return the CHANGES.txt text for this file, or null when nothing worth telling happened */
	private static String installOne(Path root, Path relative, Path pendingFile, Path backupFolder) throws IOException
	{
		final String name = slashes(relative);
		final Path target = root.resolve(relative);
		final Path shipped = root.resolve(BACKUP_FOLDER).resolve(SHIPPED_FOLDER).resolve(relative);
		final byte[] next = Files.readAllBytes(pendingFile);
		String text = null;

		if (!Files.exists(target))
		{
			writeAtomically(target, next);
			text = name + ": new file installed\n";
		}
		else
		{
			final byte[] mine = Files.readAllBytes(target);
			if (!Arrays.equals(mine, next))
			{
				final byte[] before = Files.exists(shipped) ? Files.readAllBytes(shipped) : null;
				final byte[] result;
				if ((before != null) && Arrays.equals(before, next))
				{
					result = mine;
					text = name + ": the update did not change this file, yours is kept as it is\n";
				}
				else if ((before != null) && isIni(name))
				{
					final Merge merge = merge(mine, before, next);
					result = merge.result;
					text = name + ": updated, " + merge.kept.size() + " of your settings kept" + (merge.added.isEmpty() ? "" : ", " + merge.added.size() + " setting(s) you added kept at the end") + (merge.dropped.isEmpty() ? "" : ", " + merge.dropped.size() + " setting(s) no longer used removed") + "\n";
					for (String line : merge.kept)
					{
						text += "    kept " + line + "\n";
					}
					for (String line : merge.added)
					{
						text += "    kept at the end " + line + "\n";
					}
					for (String line : merge.dropped)
					{
						text += "    removed " + line + "\n";
					}
				}
				else
				{
					result = next;
					text = name + ": replaced with the new file, your old one is in the backup folder" + (isIni(name) ? " (there was no record of the file we shipped before, so your own settings could not be told apart; copy back the ones you want)" : "") + "\n";
				}
				if (!Arrays.equals(result, mine))
				{
					final Path backup = backupFolder.resolve(relative);
					if (!Files.exists(backup))
					{
						Files.createDirectories(backup.getParent());
						Files.copy(target, backup, StandardCopyOption.COPY_ATTRIBUTES);
					}
					writeAtomically(target, result);
				}
			}
		}
		writeAtomically(shipped, next);
		Files.delete(pendingFile);
		return text;
	}

	/** The result of a three way merge of one .ini file and what it did, for the report. */
	static final class Merge
	{
		byte[] result;
		final List<String> kept = new ArrayList<>();
		final List<String> added = new ArrayList<>();
		final List<String> dropped = new ArrayList<>();
	}

	/**
	 * Merges one .ini file. The new file's text is the base, so its comments, order and new settings arrive. A setting the
	 * player changed from what we shipped before keeps the player's line. Files are handled as ISO-8859-1 so every byte
	 * outside the changed lines comes through unchanged whatever the file's encoding.
	 * @param mine the player's file
	 * @param before the file as we shipped it before
	 * @param next the file as we ship it now
	 * @return the merged file and what was kept, added and dropped
	 */
	static Merge merge(byte[] mine, byte[] before, byte[] next)
	{
		final Merge merge = new Merge();
		final Parsed my = Parsed.of(mine);
		final Parsed old = Parsed.of(before);
		final Parsed fresh = Parsed.of(next);
		final String newline = fresh.newline();

		final StringBuilder out = new StringBuilder();
		int line = 0;
		for (Entry entry : fresh.entries)
		{
			while (line < entry.first)
			{
				out.append(fresh.lines.get(line++));
			}
			final Entry own = my.last.get(entry.key);
			final Entry shipped = old.last.get(entry.key);
			final boolean changedByPlayer = (own != null) && ((shipped == null) || !own.value.equals(shipped.value));
			if (changedByPlayer && !own.value.equals(entry.value))
			{
				out.append(my.text(own, newline));
				if (!merge.kept.contains(entry.key + " = " + own.value + " (new default " + entry.value + ")"))
				{
					merge.kept.add(entry.key + " = " + own.value + " (new default " + entry.value + ")");
				}
			}
			else
			{
				out.append(fresh.text(entry, newline));
			}
			line = entry.end;
		}
		while (line < fresh.lines.size())
		{
			out.append(fresh.lines.get(line++));
		}

		final StringBuilder tail = new StringBuilder();
		for (Entry own : my.last.values())
		{
			if (fresh.last.containsKey(own.key))
			{
				continue;
			}
			final Entry shipped = old.last.get(own.key);
			if (shipped == null)
			{
				tail.append(my.text(own, newline));
				merge.added.add(own.key + " = " + own.value);
			}
			else if (!own.value.equals(shipped.value))
			{
				merge.dropped.add(own.key + " (you had " + own.value + ")");
			}
		}
		if (tail.length() > 0)
		{
			if ((out.length() > 0) && (out.charAt(out.length() - 1) != '\n'))
			{
				out.append(newline);
			}
			out.append(newline).append("# Kept from your previous file: settings you added that the server does not ship.").append(newline).append(tail);
		}
		merge.result = out.toString().getBytes(StandardCharsets.ISO_8859_1);
		return merge;
	}

	/** One setting: its key, its value as the server reads it, and the lines it spans. */
	record Entry(String key, String value, int first, int end)
	{
	}

	/** A file split into lines (each with its line ending) and the settings in it, read the way java.util.Properties does. */
	record Parsed(List<String> lines, List<Entry> entries, Map<String, Entry> last)
	{
		static Parsed of(byte[] bytes)
		{
			final String text = new String(bytes, StandardCharsets.ISO_8859_1);
			final List<String> lines = new ArrayList<>();
			int start = 0;
			for (int i = 0; i < text.length(); i++)
			{
				final char c = text.charAt(i);
				if ((c == '\n') || ((c == '\r') && ((i + 1 >= text.length()) || (text.charAt(i + 1) != '\n'))))
				{
					lines.add(text.substring(start, i + 1));
					start = i + 1;
				}
			}
			if (start < text.length())
			{
				lines.add(text.substring(start));
			}

			final List<Entry> entries = new ArrayList<>();
			final Map<String, Entry> last = new LinkedHashMap<>();
			int i = 0;
			while (i < lines.size())
			{
				final String content = strip(lines.get(i)).stripLeading();
				if (content.isEmpty() || (content.charAt(0) == '#') || (content.charAt(0) == '!'))
				{
					i++;
					continue;
				}
				final int first = i;
				final StringBuilder logical = new StringBuilder();
				String part = content;
				while (true)
				{
					if (continues(part) && ((i + 1) < lines.size()))
					{
						logical.append(part, 0, part.length() - 1);
						part = strip(lines.get(++i)).stripLeading();
						continue;
					}
					logical.append(part);
					break;
				}
				i++;
				final String[] keyValue = split(logical.toString());
				final Entry entry = new Entry(keyValue[0], keyValue[1].strip(), first, i);
				entries.add(entry);
				last.remove(entry.key);
				last.put(entry.key, entry);
			}
			return new Parsed(lines, entries, last);
		}

		String newline()
		{
			for (String line : lines)
			{
				if (line.endsWith("\r\n"))
				{
					return "\r\n";
				}
				if (line.endsWith("\n"))
				{
					return "\n";
				}
			}
			return "\r\n";
		}

		/** The setting's own lines, ending with a line break. */
		String text(Entry entry, String newline)
		{
			final StringBuilder text = new StringBuilder();
			for (int i = entry.first; i < entry.end; i++)
			{
				text.append(lines.get(i));
			}
			if ((text.length() > 0) && (text.charAt(text.length() - 1) != '\n') && (text.charAt(text.length() - 1) != '\r'))
			{
				text.append(newline);
			}
			return text.toString();
		}

		private static String strip(String line)
		{
			int end = line.length();
			while ((end > 0) && ((line.charAt(end - 1) == '\n') || (line.charAt(end - 1) == '\r')))
			{
				end--;
			}
			return line.substring(0, end);
		}

		/** A line goes on when it ends with an odd number of backslashes. */
		private static boolean continues(String line)
		{
			int count = 0;
			for (int i = line.length() - 1; (i >= 0) && (line.charAt(i) == '\\'); i--)
			{
				count++;
			}
			return (count % 2) == 1;
		}

		/** The key ends at the first unescaped '=', ':' or white space; the value follows one separator. */
		private static String[] split(String logical)
		{
			int i = 0;
			final StringBuilder key = new StringBuilder();
			while (i < logical.length())
			{
				final char c = logical.charAt(i);
				if (c == '\\')
				{
					if ((i + 1) < logical.length())
					{
						key.append(logical.charAt(i + 1));
					}
					i += 2;
					continue;
				}
				if ((c == '=') || (c == ':') || (c == ' ') || (c == '\t') || (c == '\f'))
				{
					break;
				}
				key.append(c);
				i++;
			}
			while ((i < logical.length()) && ((logical.charAt(i) == ' ') || (logical.charAt(i) == '\t') || (logical.charAt(i) == '\f')))
			{
				i++;
			}
			if ((i < logical.length()) && ((logical.charAt(i) == '=') || (logical.charAt(i) == ':')))
			{
				i++;
			}
			return new String[]
			{
				key.toString(),
				logical.substring(Math.min(i, logical.length()))
			};
		}
	}

	private static boolean isIni(String name)
	{
		final String lower = name.toLowerCase();
		return lower.endsWith(".ini") || lower.endsWith(".properties");
	}

	private static String slashes(Path path)
	{
		return path.toString().replace('\\', '/');
	}

	/** The installed version from launcher/version.txt (the launcher stamps the new one when it applies a patch), or the time. */
	private static String versionName(Path root)
	{
		try
		{
			final Path version = root.resolve("launcher").resolve("version.txt");
			if (Files.isRegularFile(version))
			{
				final String tag = Files.readString(version, StandardCharsets.ISO_8859_1).strip().replaceAll("[^A-Za-z0-9._-]", "_");
				if (!tag.isEmpty())
				{
					return tag;
				}
			}
		}
		catch (IOException e)
		{
			// fall through to the time
		}
		return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm"));
	}

	private static void writeAtomically(Path target, byte[] bytes) throws IOException
	{
		Files.createDirectories(target.toAbsolutePath().getParent());
		final Path temp = target.resolveSibling(target.getFileName() + ".updating");
		Files.write(temp, bytes);
		try
		{
			Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		}
		catch (AtomicMoveNotSupportedException e)
		{
			Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	private static void removeEmptyFolders(Path folder) throws IOException
	{
		if (!Files.isDirectory(folder))
		{
			return;
		}
		final List<Path> folders;
		try (Stream<Path> all = Files.walk(folder))
		{
			folders = all.filter(Files::isDirectory).sorted(Comparator.reverseOrder()).toList();
		}
		for (Path dir : folders)
		{
			try (Stream<Path> inside = Files.list(dir))
			{
				if (inside.findAny().isEmpty())
				{
					Files.delete(dir);
				}
			}
		}
	}
}
