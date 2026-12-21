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
package org.l2jmobius.gameserver.data.xml;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import org.w3c.dom.Document;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import org.l2jmobius.commons.util.IXmlReader;
import org.l2jmobius.gameserver.model.actor.enums.creature.Race;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.modules.ModuleResourceRegistry;
import org.l2jmobius.gameserver.modules.ModuleResourceType;

/**
 * Defines the custom class slots (ids 197-255) that enabled modules supply through the {@code classes} resource type.<br>
 * A module class is a child of a stock class (or of a custom class defined earlier) and <i>mirrors</i> a stock class: categories, skill trainers, hennas, quest rewards and subclass rules of the mirror apply to it too.<br>
 * With no module data every slot stays undefined and the server behaves exactly as stock. Must load before {@code CategoryData}, {@code SkillLearnData}, {@code HennaData}, {@code ClassListData}, {@code SkillTreeData} and {@code PlayerTemplateData}.
 */
public class CustomClassData implements IXmlReader
{
	private static final Logger LOGGER = Logger.getLogger(CustomClassData.class.getName());
	
	private final Map<Integer, File> _sources = new LinkedHashMap<>(); // class id -> the file that defined it
	
	protected CustomClassData()
	{
		load();
	}
	
	@Override
	public void load()
	{
		PlayerClass.clearCustomClasses();
		_sources.clear();
		
		// Lowest-priority module first: a higher-priority module that defines the same slot replaces it.
		for (File file : ModuleResourceRegistry.getInstance().moduleFiles(ModuleResourceType.CLASSES, true))
		{
			if (isValidXmlFile(file))
			{
				parseFile(file);
			}
		}
		
		if (!_sources.isEmpty())
		{
			LOGGER.info(getClass().getSimpleName() + ": Loaded " + _sources.size() + " custom classes.");
		}
	}
	
	@Override
	public void parseDocument(Document document, File file)
	{
		for (Node n = document.getFirstChild(); n != null; n = n.getNextSibling())
		{
			if (!"list".equals(n.getNodeName()))
			{
				continue;
			}
			
			for (Node c = n.getFirstChild(); c != null; c = c.getNextSibling())
			{
				if (!"class".equals(c.getNodeName()))
				{
					continue;
				}
				
				final NamedNodeMap attrs = c.getAttributes();
				final Set<Integer> removed = new HashSet<>();
				for (Node r = c.getFirstChild(); r != null; r = r.getNextSibling())
				{
					if ("removedSkill".equals(r.getNodeName()))
					{
						removed.add(parseInteger(r.getAttributes(), "id"));
					}
				}
				
				define(file, parseInteger(attrs, "id", -1), parseString(attrs, "name", ""), parseString(attrs, "race", ""), parseString(attrs, "type", ""), parseInteger(attrs, "parent", -1), parseInteger(attrs, "mirror", -1), parseBoolean(attrs, "playerOnly", true), parseBoolean(attrs, "olympiad", false), parseBoolean(attrs, "neverSubclassed", false), removed);
			}
		}
	}
	
	/**
	 * Validates and defines one custom class; a failure logs one clear line and the class is skipped.
	 * @param file the file it comes from, for the log and the module clash rule
	 * @param id the slot, 197-255
	 * @param name the display name
	 * @param race a {@link Race} name (HUMAN, ELF, DARK_ELF, ORC or DWARF)
	 * @param type fighter, mage or summoner
	 * @param parentId the parent class: a stock class or a custom class defined earlier
	 * @param mirrorId the stock class it behaves like
	 * @param playerOnly {@code true} if bots never take it
	 * @param olympiad {@code true} if it takes part in the Olympiad as its own hero class
	 * @param neverSubclassed {@code true} if it is never offered as somebody else's subclass
	 * @param removedSkills skill ids it never keeps
	 * @return {@code true} if the class was defined
	 */
	public boolean define(File file, int id, String name, String race, String type, int parentId, int mirrorId, boolean playerOnly, boolean olympiad, boolean neverSubclassed, Set<Integer> removedSkills)
	{
		final String where = "Custom class " + id + " (" + name + ") in " + file + " skipped: ";
		if ((id < PlayerClass.FIRST_CUSTOM_ID) || (id > PlayerClass.LAST_CUSTOM_ID))
		{
			LOGGER.warning(where + "the id must be " + PlayerClass.FIRST_CUSTOM_ID + "-" + PlayerClass.LAST_CUSTOM_ID + ".");
			return false;
		}
		
		final PlayerClass slot = PlayerClass.forSaved(id);
		final Race classRace;
		switch (race)
		{
			case "HUMAN":
			case "ELF":
			case "DARK_ELF":
			case "ORC":
			case "DWARF":
			{
				classRace = Race.valueOf(race);
				break;
			}
			default:
			{
				LOGGER.warning(where + "race '" + race + "' is not HUMAN, ELF, DARK_ELF, ORC or DWARF.");
				return false;
			}
		}
		
		if (!"fighter".equals(type) && !"mage".equals(type) && !"summoner".equals(type))
		{
			LOGGER.warning(where + "type '" + type + "' is not fighter, mage or summoner.");
			return false;
		}
		
		final PlayerClass parent = PlayerClass.getPlayerClass(parentId); // null when it is not a stock class and not a custom class defined earlier
		if (parent == null)
		{
			LOGGER.warning(where + "the parent " + parentId + " is not a stock class or a custom class defined earlier.");
			return false;
		}
		
		if (parent.equalsOrChildOf(slot))
		{
			LOGGER.warning(where + "the parent " + parentId + " is the class itself or one of its children.");
			return false;
		}
		
		final PlayerClass mirror = PlayerClass.getPlayerClass(mirrorId);
		if ((mirror == null) || mirror.isCustomSlot())
		{
			LOGGER.warning(where + "the mirror " + mirrorId + " is not a stock class.");
			return false;
		}
		
		final File previous = _sources.get(id);
		if (ModuleResourceRegistry.getInstance().skipAgainstStock(LOGGER, "custom class " + id, previous, file))
		{
			return false;
		}
		
		if (slot.isDefined())
		{
			slot.undefine(); // a higher-priority module, or the later file of one module, replaces it
		}
		
		slot.define(new PlayerClass.Definition(name, classRace, !"fighter".equals(type), "summoner".equals(type), parent, mirror, playerOnly, olympiad, neverSubclassed, Set.copyOf(removedSkills)));
		_sources.put(id, file);
		return true;
	}
	
	/**
	 * @return the defined custom classes in id order
	 */
	public List<PlayerClass> getDefined()
	{
		final List<PlayerClass> list = new ArrayList<>();
		for (PlayerClass playerClass : PlayerClass.values())
		{
			if (playerClass.isCustomSlot() && playerClass.isDefined())
			{
				list.add(playerClass);
			}
		}
		
		return list;
	}
	
	/**
	 * Adds every defined custom class whose mirror is in the collection (category, trainer or henna class ids): the custom class follows its mirror.
	 * @param classIds class ids, changed in place
	 */
	public void addMirrored(Collection<Integer> classIds)
	{
		for (PlayerClass playerClass : getDefined())
		{
			if (classIds.contains(playerClass.getMirror().getId()) && !classIds.contains(playerClass.getId()))
			{
				classIds.add(playerClass.getId());
			}
		}
	}
	
	/**
	 * Same as {@link #addMirrored(Collection)} for a list of classes (skill trainers, henna wear classes).
	 * @param classes classes, changed in place
	 */
	public void addMirroredClasses(List<PlayerClass> classes)
	{
		for (PlayerClass playerClass : getDefined())
		{
			if (classes.contains(playerClass.getMirror()) && !classes.contains(playerClass))
			{
				classes.add(playerClass);
			}
		}
	}
	
	public static CustomClassData getInstance()
	{
		return SingletonHolder.INSTANCE;
	}
	
	private static class SingletonHolder
	{
		protected static final CustomClassData INSTANCE = new CustomClassData();
	}
}
