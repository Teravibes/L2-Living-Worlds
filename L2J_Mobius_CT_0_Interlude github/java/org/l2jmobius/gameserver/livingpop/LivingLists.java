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
package org.l2jmobius.gameserver.livingpop;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;

/**
 * The host's own lists for living bots: names new bots take (names.txt) and titles the members of a level 3 or higher living clan
 * wear (titles.txt), in the Living Population module's config folder. One entry a line; blank lines and lines starting with # are
 * skipped, and a repeated entry counts once (any case).
 *
 * <p>The server writes each file with only its comment header when it is missing, and patches never ship them, so a host's lists
 * are never overwritten. A file is read again when it changes, so an edit takes effect without a restart. An empty list changes
 * nothing: names come from the syllable generator and bots wear no clan title, as before.
 */
public final class LivingLists
{
	private static final Logger LOGGER = Logger.getLogger(LivingLists.class.getName());

	/** The longest title the client shows above a character. */
	public static final int TITLE_MAX = 16;
	/** The longest character name the client takes. */
	public static final int NAME_MAX = 16;

	private static final String NAMES_HEADER = String.join("\n", //
		"# Living bot names: one name a line. New living bots take a free name from this list (picked at random) before any", //
		"# generated name; once every name here is used or taken, the server makes up names as usual.", //
		"#", //
		"# A name is skipped when it is longer than " + NAME_MAX + " characters, has a space or a symbol, breaks the character name rules", //
		"# in Server.ini (CnameTemplate, ForbiddenNames), or a character already has it.", //
		"# Bots already born keep their names: the list only names bots born from now on (after a population reset too).", //
		"# Changes are read while the server runs. Patches never overwrite this file.", //
		"", "");
	private static final String TITLES_HEADER = String.join("\n", //
		"# Living bot clan titles: one title a line. Every living bot in a living clan of level 3 or higher (the level a clan", //
		"# needs to give titles) wears a title from this list, picked at random. A bot that already has a title keeps it, and", //
		"# a bot that leaves its clan loses its title, as any clan member does.", //
		"#", //
		"# A title longer than " + TITLE_MAX + " characters is skipped. Leave the list empty and living bots wear no clan titles.", //
		"# Changes are read while the server runs. Patches never overwrite this file.", //
		"", "");

	private static final LivingLists NAMES = new LivingLists("modules/living-population/config/names.txt", NAMES_HEADER, NAME_MAX);
	private static final LivingLists TITLES = new LivingLists("modules/living-population/config/titles.txt", TITLES_HEADER, TITLE_MAX);

	private final Path _file;
	private final String _header;
	private final int _maxLength;
	private long _stamp = Long.MIN_VALUE;
	private List<String> _entries = List.of();

	/**
	 * @param file the file, relative to the server's working folder
	 * @param header the comment lines a new file is written with
	 * @param maxLength the longest entry kept
	 */
	LivingLists(String file, String header, int maxLength)
	{
		_file = Path.of(file);
		_header = header;
		_maxLength = maxLength;
	}

	/** @return the names file */
	public static LivingLists names()
	{
		return NAMES;
	}

	/** @return the titles file */
	public static LivingLists titles()
	{
		return TITLES;
	}

	/** @return the file this list is read from */
	public Path file()
	{
		return _file;
	}

	/**
	 * The entries, read again when the file changed since the last read. A missing file is written with its comment header; a file
	 * that cannot be read keeps the last entries read.
	 * @return the entries, in file order
	 */
	public synchronized List<String> entries()
	{
		try
		{
			if (!Files.exists(_file))
			{
				if (_file.getParent() != null)
				{
					Files.createDirectories(_file.getParent());
				}
				Files.writeString(_file, _header, StandardCharsets.UTF_8);
				LOGGER.info("LivingPopulation: wrote the empty list " + _file + " (fill it in to use your own entries).");
			}
			final long stamp = Files.getLastModifiedTime(_file).toMillis() ^ Files.size(_file);
			if (stamp != _stamp)
			{
				final List<String> before = _entries;
				_entries = parse(Files.readString(_file, StandardCharsets.UTF_8), _maxLength);
				if ((_stamp != Long.MIN_VALUE) || !_entries.isEmpty())
				{
					LOGGER.info("LivingPopulation: read " + _entries.size() + " entries from " + _file + ((_stamp == Long.MIN_VALUE) ? "." : " (was " + before.size() + ")."));
				}
				_stamp = stamp;
			}
		}
		catch (Exception e)
		{
			LOGGER.warning("LivingPopulation: could not read " + _file + ", keeping the last list read: " + e.getMessage());
		}
		return _entries;
	}

	/**
	 * @param text a list file's text
	 * @param maxLength the longest entry kept
	 * @return its entries, in order: trimmed, without blank and # lines, entries longer than maxLength or repeated (any case)
	 */
	public static List<String> parse(String text, int maxLength)
	{
		final List<String> entries = new ArrayList<>();
		final Set<String> seen = new HashSet<>();
		for (String line : text.split("\r?\n"))
		{
			final String entry = line.replace("﻿", "").trim();
			if (entry.isEmpty() || entry.startsWith("#") || (entry.length() > maxLength) || !seen.add(entry.toLowerCase(Locale.ROOT)))
			{
				continue;
			}
			entries.add(entry);
		}
		return entries;
	}

	/**
	 * @param name a name from the names file
	 * @return whether it can be a character name at all: letters and digits only (any alphabet), 1 to 16 long; the server's own
	 *         name rules (CnameTemplate, ForbiddenNames) are the caller's
	 */
	public static boolean nameShape(String name)
	{
		if ((name == null) || name.isEmpty() || (name.length() > NAME_MAX))
		{
			return false;
		}
		for (int i = 0; i < name.length(); i++)
		{
			if (!Character.isLetterOrDigit(name.charAt(i)))
			{
				return false;
			}
		}
		return true;
	}
}
