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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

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
	 * The clash rule of the loaders keyed by id (buylists, teleport lists, enchant scrolls): module data loads after the
	 * stock data, so a module entry replaces a stock entry with the same key, and the log names both. Between modules the
	 * loaders read {@link #getRootsLowestPriorityFirst}, so the higher-priority module wins.
	 * Silent when the replacing file is stock, so a server without modules logs exactly as before.
	 * @param logger the loader's logger
	 * @param what the replaced entry, for example {@code "buylist 1"}
	 * @param previous the file the replaced entry came from
	 * @param current the file whose entry replaces it
	 */
	public void logOverride(Logger logger, String what, File previous, File current)
	{
		final String module = ownerOf(current);
		if (module == null)
		{
			return;
		}
		final String previousModule = ownerOf(previous);
		if (previousModule == null)
		{
			logger.warning("Module '" + module + "' file " + current + " replaces " + what + " from stock file " + previous + "; the module's entry is used.");
		}
		else
		{
			logger.warning("Module '" + module + "' file " + current + " replaces " + what + " from module '" + previousModule + "' file " + previous + "; the higher-priority module '" + module + "' wins.");
		}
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

	public static ModuleResourceRegistry getInstance()
	{
		return SingletonHolder.INSTANCE;
	}

	private static class SingletonHolder
	{
		protected static final ModuleResourceRegistry INSTANCE = new ModuleResourceRegistry();
	}
}
