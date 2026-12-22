/*
 * This file is part of the L2J Mobius project.
 * 
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.data.xml;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.logging.Logger;

import org.w3c.dom.Document;
import org.w3c.dom.NamedNodeMap;

import org.l2jmobius.commons.util.IXmlReader;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.enums.player.TeleportType;
import org.l2jmobius.gameserver.model.teleporter.TeleportHolder;
import org.l2jmobius.gameserver.modules.MapEdits;
import org.l2jmobius.gameserver.modules.ModuleResourceRegistry;
import org.l2jmobius.gameserver.modules.ModuleResourceType;

/**
 * @author UnAfraid
 */
public class TeleporterData implements IXmlReader
{
	private static final Logger LOGGER = Logger.getLogger(TeleporterData.class.getName());
	
	/** Tells tools (Content Forge looks for this text in the jar or source) that a module teleport list of a loaded list's name adds its places to it. */
	public static final String MODULE_PLACES_MERGE = "module-places-merge";
	
	private volatile Map<Integer, Map<String, TeleportHolder>> _teleporters = new ConcurrentHashMap<>();
	private Map<Integer, Map<String, TeleportHolder>> _loading; // what a load fills; swapped in whole at its end
	private final Map<String, File> _sources = new ConcurrentHashMap<>(); // "npcId:listName" -> the file it was loaded from
	
	protected TeleporterData()
	{
		load();
	}
	
	@Override
	public synchronized void load()
	{
		_loading = new ConcurrentHashMap<>();
		_sources.clear();
		parseDatapackDirectory("data/teleporters", true);
		
		// Teleport lists of enabled modules, after the stock ones, lowest priority first: a module list of the same npc and list
		// name as a loaded one adds its places to it (a place whose name the list already has is skipped and logged, the loaded one
		// wins); a new list name on a stock npc is added.
		for (File moduleRoot : ModuleResourceRegistry.getInstance().getRootsLowestPriorityFirst(ModuleResourceType.TELEPORTERS))
		{
			for (File file : ModuleResourceRegistry.sortedFiles(moduleRoot, true)) // one by one in name order: a duplicate inside a module resolves the same way every start
			{
				if (isValidXmlFile(file))
				{
					parseFile(file);
				}
			}
		}
		applyMapEdits();
		_teleporters = _loading;
		LOGGER.info(getClass().getSimpleName() + ": Loaded " + _teleporters.size() + " npc teleporters.");
	}
	
	/** The teleport entries of the enabled modules' mapedits files: move or delete a location of a loaded list. Nothing happens without such a file. */
	private void applyMapEdits()
	{
		final ModuleResourceRegistry registry = ModuleResourceRegistry.getInstance();
		final MapEdits edits = MapEdits.read(registry.moduleFiles(ModuleResourceType.MAPEDITS, true).stream().filter(f -> f.getName().toLowerCase().endsWith(".xml")).collect(Collectors.toList()), registry::ownerOf);
		if (edits.isEmpty())
		{
			return;
		}
		
		// A list shared through <npcs> is one holder under several npc ids: a patch names one npc, so it is applied once.
		for (Map.Entry<Integer, Map<String, TeleportHolder>> npc : _loading.entrySet())
		{
			for (Map.Entry<String, TeleportHolder> list : npc.getValue().entrySet())
			{
				list.getValue().rebuild(location ->
				{
					final MapEdits.TeleportPatch patch = edits.teleportPatch(npc.getKey(), list.getKey(), location.getX(), location.getY(), location.getZ());
					return patch == null ? null : (patch.delete ? new int[0] : new int[] {patch.toX, patch.toY, patch.toZ});
				});
			}
		}
		
		for (String line : edits.summaries(false))
		{
			LOGGER.info(getClass().getSimpleName() + ": " + line + ".");
		}
		
		for (String line : edits.unmatched(false))
		{
			LOGGER.warning(getClass().getSimpleName() + ": mapedits " + line + ".");
		}
	}
	
	@Override
	public void parseDocument(Document document, File file)
	{
		forEach(document, "list", list -> forEach(list, "npc", npc ->
		{
			final Map<String, TeleportHolder> teleList = new HashMap<>();
			final List<Integer> sharedWith = new ArrayList<>(); // <npcs> comes first in the xsd: registered once every list is read
			
			// Parse npc node child
			final int npcId = parseInteger(npc.getAttributes(), "id");
			forEach(npc, node ->
			{
				switch (node.getNodeName())
				{
					case "teleport":
					{
						final NamedNodeMap nodeAttrs = node.getAttributes();
						
						// Parse attributes
						final TeleportType type = parseEnum(nodeAttrs, TeleportType.class, "type");
						final String name = parseString(nodeAttrs, "name", type.name());
						
						// Parse locations
						final TeleportHolder holder = new TeleportHolder(name, type);
						forEach(node, "location", location -> holder.registerLocation(new StatSet(parseAttributes(location))));
						
						// Register holder
						if (teleList.putIfAbsent(name, holder) != null)
						{
							LOGGER.warning("Duplicate teleport list (" + name + ") has been found for NPC: " + npcId);
						}
						break;
					}
					case "npcs":
					{
						forEach(node, "npc", npcNode -> sharedWith.add(parseInteger(npcNode.getAttributes(), "id")));
						break;
					}
				}
			});
			registerTeleportList(npcId, teleList, file);
			for (int id : sharedWith)
			{
				registerTeleportList(id, teleList, file);
			}
		}));
	}
	
	/**
	 * Retrieves the total count of teleporters registered in the data.
	 * @return the number of teleporters available
	 */
	public int getTeleporterCount()
	{
		return _teleporters.size();
	}
	
	/**
	 * Registers teleport data for a specific NPC to the global teleporter list.
	 * <p>
	 * If a teleporter with the given {@code npcId} already exists, the new {@code teleList} data will be merged into the existing data.
	 * </p>
	 * @param npcId the template ID of the teleporter NPC
	 * @param teleList a map of teleport data associated with the NPC
	 * @param file the file the lists come from, for the merge log
	 */
	private void registerTeleportList(int npcId, Map<String, TeleportHolder> teleList, File file)
	{
		final String module = ModuleResourceRegistry.getInstance().ownerOf(file);
		final Map<String, TeleportHolder> kept = new HashMap<>();
		for (Map.Entry<String, TeleportHolder> entry : teleList.entrySet())
		{
			final String key = npcId + ":" + entry.getKey();
			final File previous = _sources.get(key);
			final TeleportHolder loaded = _loading.getOrDefault(npcId, Collections.emptyMap()).get(entry.getKey());
			if ((module != null) && (previous != null) && !previous.equals(file) && (loaded != null))
			{
				if (loaded.getType() != entry.getValue().getType())
				{
					// Lists of different types are never merged (FPC-808): the places would take the loaded list's type, which could drop a
					// Noblesse restriction or a fee, or add one. The list already loaded stays as it is.
					LOGGER.warning("Module '" + module + "' file " + file + " has teleport list '" + entry.getKey() + "' of npc " + npcId + " as type " + entry.getValue().getType() + ", but the list already loaded is type " + loaded.getType() + "; the module's list is skipped.");
					kept.put(entry.getKey(), loaded);
					continue;
				}
				// MODULE_PLACES_MERGE: the source stays the first file, so a second block in this file merges the same way.
				kept.put(entry.getKey(), loaded.mergedWith(entry.getValue(), place -> LOGGER.warning("Module '" + module + "' file " + file + " has place '" + place + "' in teleport list '" + entry.getKey() + "' of npc " + npcId + ", which the list already has; the place already in the list wins, the module's is skipped.")));
				continue;
			}
			_sources.put(key, file);
			kept.put(entry.getKey(), entry.getValue());
		}
		_loading.computeIfAbsent(npcId, k -> new ConcurrentHashMap<>()).putAll(kept);
	}
	
	/**
	 * Retrieves the teleport data associated with a specified NPC and list name.
	 * <p>
	 * This method searches for the teleport list by {@code npcId} and {@code listName}. If found, the corresponding {@link TeleportHolder} is returned; otherwise, {@code null} is returned.
	 * </p>
	 * @param npcId the template ID of the teleporter NPC
	 * @param listName the name of the teleport list
	 * @return the {@link TeleportHolder} for the specified NPC and list name, or {@code null} if not found
	 */
	public TeleportHolder getHolder(int npcId, String listName)
	{
		return _teleporters.getOrDefault(npcId, Collections.emptyMap()).get(listName);
	}
	
	public static TeleporterData getInstance()
	{
		return SingletonHolder.INSTANCE;
	}
	
	private static class SingletonHolder
	{
		protected static final TeleporterData INSTANCE = new TeleporterData();
	}
}
