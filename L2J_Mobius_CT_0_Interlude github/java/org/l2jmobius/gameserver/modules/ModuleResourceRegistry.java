/*
 * Copyright (c) 2013 L2jMobius
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package org.l2jmobius.gameserver.modules;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The single place the stock data loaders look to find directories contributed by enabled modules. {@link ModuleManager}
 * fills it during discovery, before any data loader runs; a loader that has been taught about modules asks it for the
 * roots of the resource type it owns and scans them alongside the stock datapack folders.
 * <p>
 * The framework's core guarantee lives here too: with no module installed or enabled, the registry is empty, every
 * {@link #getRoots} returns an empty list, and a loader behaves exactly as stock.
 */
public class ModuleResourceRegistry
{
	private static final Logger LOGGER = Logger.getLogger(ModuleResourceRegistry.class.getName());

	private final Map<ModuleResourceType, List<File>> _roots = new EnumMap<>(ModuleResourceType.class);
	private final Map<Path, String> _owners = new HashMap<>(); // resource root -> the module name that contributed it

	protected ModuleResourceRegistry()
	{
	}

	/**
	 * Records one directory an enabled module contributes for a resource type. Called only from module discovery.
	 * @param type the resource type the directory holds
	 * @param directory the absolute directory to scan
	 * @param moduleName the module that contributes it, named in clash logs
	 */
	public synchronized void register(ModuleResourceType type, File directory, String moduleName)
	{
		_roots.computeIfAbsent(type, k -> new ArrayList<>()).add(directory);
		_owners.put(realPath(directory), moduleName);
	}

	/** The file's real path (symlinks and short names resolved) when it exists, else its normalized absolute path. */
	private static Path realPath(File file)
	{
		try
		{
			return file.toPath().toRealPath();
		}
		catch (IOException e)
		{
			return file.toPath().toAbsolutePath().normalize();
		}
	}

	/**
	 * @param file a data file a loader parsed
	 * @return the name of the enabled module whose resource root holds the file, or {@code null} for a stock file
	 */
	public synchronized String ownerOf(File file)
	{
		final Path path = realPath(file);
		for (Map.Entry<Path, String> owner : _owners.entrySet())
		{
			if (path.startsWith(owner.getKey()))
			{
				return owner.getValue();
			}
		}
		return null;
	}

	/**
	 * The clash rule of the loaders keyed by id (buylists, teleport lists, enchant scrolls), called before an entry is
	 * stored: an entry of a module never replaces a stock entry with the same key (stock wins, the module entry is
	 * skipped and the log names both files and the module). Between modules the loaders read
	 * {@link #getRootsLowestPriorityFirst}, so the higher-priority module replaces the lower one (logged), and a
	 * duplicate inside one module is won by the file read last (logged). Silent when the new entry is stock, so a
	 * server without modules logs exactly as before.
	 * @param logger the loader's logger
	 * @param what the entry, for example {@code "buylist 1"}
	 * @param previous the file the entry already stored came from, {@code null} if the key is new
	 * @param current the file whose entry is being stored
	 * @return {@code true} if the entry must be skipped (a module entry against a stock one)
	 */
	public boolean skipAgainstStock(Logger logger, String what, File previous, File current)
	{
		if (previous == null)
		{
			return false;
		}
		final String module = ownerOf(current);
		if (module == null)
		{
			return false;
		}
		final String previousModule = ownerOf(previous);
		if (previousModule == null)
		{
			logger.warning("Module '" + module + "' file " + current + " defines " + what + ", which stock file " + previous + " already has; stock wins, the module's entry is skipped.");
			return true;
		}
		if (module.equals(previousModule))
		{
			logger.warning("Module '" + module + "' defines " + what + " twice, in " + previous + " and " + current + "; the file read last (by name), " + current + ", is used.");
		}
		else
		{
			logger.warning("Module '" + module + "' file " + current + " replaces " + what + " from module '" + previousModule + "' file " + previous + "; the higher-priority module '" + module + "' wins.");
		}
		return false;
	}

	/**
	 * @param type a resource type
	 * @return the directories enabled modules contributed for that type, in registration order; never {@code null}
	 */
	public synchronized List<File> getRoots(ModuleResourceType type)
	{
		final List<File> roots = _roots.get(type);
		return (roots == null) ? Collections.emptyList() : new ArrayList<>(roots);
	}

	/**
	 * The roots for a loader keyed by id, where the entry parsed last wins: lowest priority first, so a higher-priority
	 * module replaces a lower one (discovery registers highest priority first, ties by lower id).
	 * @param type a resource type
	 * @return the roots in reverse registration order; never {@code null}
	 */
	public synchronized List<File> getRootsLowestPriorityFirst(ModuleResourceType type)
	{
		final List<File> roots = getRoots(type);
		Collections.reverse(roots);
		return roots;
	}

	/**
	 * Every file of the enabled modules for a loader keyed by id: lowest-priority module first, each root's files in name
	 * order, so the entry parsed last wins between modules and a duplicate inside a module resolves the same way every start.
	 * @param type a resource type
	 * @param recursive whether subfolders count
	 * @return the files; empty when no module contributes the type
	 */
	public List<File> moduleFiles(ModuleResourceType type, boolean recursive)
	{
		final List<File> files = new ArrayList<>();
		for (File root : getRootsLowestPriorityFirst(type))
		{
			files.addAll(sortedFiles(root, recursive));
		}
		return files;
	}

	/**
	 * The files under a module root sorted by path, for the loaders keyed by id: parsed one by one in this order, the
	 * winner of a duplicate id inside one module does not depend on loading threads.
	 * @param root a registered root
	 * @param recursive whether subfolders count
	 * @return the regular files, sorted; empty (with a warning) when the root cannot be read
	 */
	public static List<File> sortedFiles(File root, boolean recursive)
	{
		try (Stream<Path> walk = Files.walk(root.toPath(), recursive ? Integer.MAX_VALUE : 1, FileVisitOption.FOLLOW_LINKS))
		{
			return walk.filter(Files::isRegularFile).sorted().map(Path::toFile).collect(Collectors.toList());
		}
		catch (Exception e)
		{
			LOGGER.warning("Cannot read module resource folder " + root + ": " + e.getMessage());
			return Collections.emptyList();
		}
	}

	public static ModuleResourceRegistry getInstance()
	{
		return SingletonHolder.INSTANCE;
	}

	private static class SingletonHolder
	{
		protected static final ModuleResourceRegistry INSTANCE = new ModuleResourceRegistry();
	}
}
