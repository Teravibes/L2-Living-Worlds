package org.l2jmobius.gameserver.model.script;

import java.nio.file.Path;

/**
 * Resolves the source file a {@link Quest} remembers for reload and error text.<br>
 * The stock loader sets a current script while it runs a script main; a module creates its quests in onEnable, where none is set.
 */
public final class ScriptSource
{
	private ScriptSource()
	{
	}
	
	/**
	 * @param loading the script the loader is executing now, or {@code null} outside the stock script loader
	 * @return the normalised path, or {@code null} for a quest that a module created (no file to reload)
	 */
	public static Path of(Path loading)
	{
		return loading == null ? null : Path.of(loading.toUri());
	}
}
