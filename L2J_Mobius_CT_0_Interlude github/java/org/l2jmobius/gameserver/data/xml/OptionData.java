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
import java.util.Collections;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import org.w3c.dom.Document;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import org.l2jmobius.commons.util.IXmlReader;
import org.l2jmobius.gameserver.model.options.OptionSkillHolder;
import org.l2jmobius.gameserver.model.options.OptionSkillType;
import org.l2jmobius.gameserver.model.options.Options;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.model.stats.functions.FuncTemplate;
import org.l2jmobius.gameserver.modules.ModuleResourceRegistry;
import org.l2jmobius.gameserver.modules.ModuleResourceType;

/**
 * Item Option data.
 * @author UnAfraid
 */
public class OptionData implements IXmlReader
{
	private static final Logger LOGGER = Logger.getLogger(OptionData.class.getName());
	
	private static Options[] _options;
	private static Map<Integer, Options> _optionMap = new ConcurrentHashMap<>();
	private final Map<Integer, File> _sources = new ConcurrentHashMap<>(); // option id -> its file, while loading
	
	protected OptionData()
	{
		load();
	}
	
	@Override
	public synchronized void load()
	{
		parseDatapackDirectory("data/stats/augmentation/options", false);
		
		// Options of enabled modules, after the stock files: a module option with a stock option's id is skipped: stock wins.
		for (File file : ModuleResourceRegistry.getInstance().moduleFiles(ModuleResourceType.OPTIONS, true))
		{
			if (isValidXmlFile(file))
			{
				parseFile(file);
			}
		}
		
		_options = new Options[Collections.max(_optionMap.keySet()) + 1];
		for (Entry<Integer, Options> option : _optionMap.entrySet())
		{
			_options[option.getKey()] = option.getValue();
		}
		
		LOGGER.info(getClass().getSimpleName() + ": Loaded " + _optionMap.size() + " options.");
		_optionMap.clear();
		_sources.clear();
	}
	
	@Override
	public void parseDocument(Document document, File file)
	{
		for (Node n = document.getFirstChild(); n != null; n = n.getNextSibling())
		{
			if ("list".equalsIgnoreCase(n.getNodeName()))
			{
				for (Node d = n.getFirstChild(); d != null; d = d.getNextSibling())
				{
					if ("option".equalsIgnoreCase(d.getNodeName()))
					{
						final int id = parseInteger(d.getAttributes(), "id");
						if (id <= 0)
						{
							LOGGER.warning(getClass().getSimpleName() + ": Option id " + id + " in " + file + " is not above 0, skipped.");
							continue;
						}
						
						final Options option = parseOption(this, d);
						
						if (!ModuleResourceRegistry.getInstance().skipAgainstStock(LOGGER, "option " + id, _sources.get(id), file))
						{
							_optionMap.put(id, option);
							_sources.put(id, file);
						}
					}
				}
			}
		}
	}
	
	/** Reads one {@code <option>} element. The rune abilities of {@link EnsoulData} use the same body, in their own id space. */
	static Options parseOption(IXmlReader reader, Node d)
	{
		final int id = reader.parseInteger(d.getAttributes(), "id");
		final Options option = new Options(id);
		for (Node cd = d.getFirstChild(); cd != null; cd = cd.getNextSibling())
		{
			switch (cd.getNodeName())
			{
				case "stats":
				{
					for (Node fd = cd.getFirstChild(); fd != null; fd = fd.getNextSibling())
					{
						switch (fd.getNodeName())
						{
							case "add":
							case "sub":
							case "mul":
							case "div":
							case "set":
							case "share":
							case "enchant":
							case "enchanthp":
							{
								parseFuncs(reader, fd.getAttributes(), fd.getNodeName(), option);
							}
						}
					}
					break;
				}
				case "active_skill":
				{
					final int skillId = reader.parseInteger(cd.getAttributes(), "id");
					final int skillLevel = reader.parseInteger(cd.getAttributes(), "level");
					final Skill skill = SkillData.getInstance().getSkill(skillId, skillLevel);
					if (skill != null)
					{
						option.setActiveSkill(skill);
					}
					else
					{
						LOGGER.info(OptionData.class.getSimpleName() + ": Could not find skill " + skillId + "(" + skillLevel + ") used by option " + id + ".");
					}
					break;
				}
				case "passive_skill":
				{
					final int skillId = reader.parseInteger(cd.getAttributes(), "id");
					final int skillLevel = reader.parseInteger(cd.getAttributes(), "level");
					final Skill skill = SkillData.getInstance().getSkill(skillId, skillLevel);
					if (skill != null)
					{
						option.setPassiveSkill(skill);
					}
					else
					{
						LOGGER.info(OptionData.class.getSimpleName() + ": Could not find skill " + skillId + "(" + skillLevel + ") used by option " + id + ".");
					}
					break;
				}
				case "attack_skill":
				{
					final int skillId = reader.parseInteger(cd.getAttributes(), "id");
					final int skillLevel = reader.parseInteger(cd.getAttributes(), "level");
					final Skill skill = SkillData.getInstance().getSkill(skillId, skillLevel);
					if (skill != null)
					{
						option.addActivationSkill(new OptionSkillHolder(skill, reader.parseDouble(cd.getAttributes(), "chance"), OptionSkillType.ATTACK));
					}
					else
					{
						LOGGER.info(OptionData.class.getSimpleName() + ": Could not find skill " + skillId + "(" + skillLevel + ") used by option " + id + ".");
					}
					break;
				}
				case "magic_skill":
				{
					final int skillId = reader.parseInteger(cd.getAttributes(), "id");
					final int skillLevel = reader.parseInteger(cd.getAttributes(), "level");
					final Skill skill = SkillData.getInstance().getSkill(skillId, skillLevel);
					if (skill != null)
					{
						option.addActivationSkill(new OptionSkillHolder(skill, reader.parseDouble(cd.getAttributes(), "chance"), OptionSkillType.MAGIC));
					}
					else
					{
						LOGGER.info(OptionData.class.getSimpleName() + ": Could not find skill " + skillId + "(" + skillLevel + ") used by option " + id + ".");
					}
					break;
				}
				case "critical_skill":
				{
					final int skillId = reader.parseInteger(cd.getAttributes(), "id");
					final int skillLevel = reader.parseInteger(cd.getAttributes(), "level");
					final Skill skill = SkillData.getInstance().getSkill(skillId, skillLevel);
					if (skill != null)
					{
						option.addActivationSkill(new OptionSkillHolder(skill, reader.parseDouble(cd.getAttributes(), "chance"), OptionSkillType.CRITICAL));
					}
					else
					{
						LOGGER.info(OptionData.class.getSimpleName() + ": Could not find skill " + skillId + "(" + skillLevel + ") used by option " + id + ".");
					}
					break;
				}
			}
		}
		
		return option;
	}
	
	private static void parseFuncs(IXmlReader reader, NamedNodeMap attrs, String functionName, Options op)
	{
		final Stat stat = Stat.valueOfXml(reader.parseString(attrs, "stat"));
		final double val = reader.parseDouble(attrs, "val");
		int order = -1;
		final Node orderNode = attrs.getNamedItem("order");
		if (orderNode != null)
		{
			order = Integer.parseInt(orderNode.getNodeValue());
		}
		
		op.addFunc(new FuncTemplate(null, null, functionName, order, stat, val));
	}
	
	public Options getOptions(int id)
	{
		if (_options.length > id)
		{
			return _options[id];
		}
		
		return null;
	}
	
	/**
	 * Gets the single instance of OptionsData.
	 * @return single instance of OptionsData
	 */
	public static OptionData getInstance()
	{
		return SingletonHolder.INSTANCE;
	}
	
	private static class SingletonHolder
	{
		protected static final OptionData INSTANCE = new OptionData();
	}
}
