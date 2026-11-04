package org.l2jmobius.gameserver.fermata.companion.abilities;

import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.fermata.companion.CompanionLog;

/**
 * The companion-only numbers of the family skills, read from the same file as the skills ({@code data/xml/skills/09300-09408.xml}): every
 * {@code <set name="cmp..." val="..."/>} of a skill. The skill table ignores these keys; the ability scripts read them here, so every number
 * that is not an ordinary skill field (MP percent, damage multiples, footprints, durations against players, thresholds) is tuned in the XML.
 */
public final class CompanionTuning
{
	private static final CompanionLog LOGGER = new CompanionLog(CompanionTuning.class.getName());

	/** The skill file, relative to the server's working directory (the skill table reads the same directory). */
	public static final String FILE = "data/stats/skills/09300-09408.xml";

	private static final StatSet EMPTY = new StatSet();

	private static volatile Map<Integer, StatSet> _sets;

	private CompanionTuning()
	{
	}

	/**
	 * @param skillId : A family skill id.
	 * @return Its companion numbers; an empty set (every getter returns its default) for an unknown id.
	 */
	public static StatSet of(int skillId)
	{
		Map<Integer, StatSet> sets = _sets;
		if (sets == null)
		{
			sets = load();
		}

		final StatSet set = sets.get(skillId);
		return (set == null) ? EMPTY : set;
	}

	/**
	 * @return All tuned skills by id (tests and the data check).
	 */
	public static Map<Integer, StatSet> all()
	{
		Map<Integer, StatSet> sets = _sets;
		if (sets == null)
		{
			sets = load();
		}

		return Collections.unmodifiableMap(sets);
	}

	/**
	 * Read (or re-read) the file.
	 * @return The numbers by skill id.
	 */
	public static synchronized Map<Integer, StatSet> load()
	{
		final Map<Integer, StatSet> sets = new HashMap<>();
		try
		{
			final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			factory.setIgnoringComments(true);
			final Document doc = factory.newDocumentBuilder().parse(new File(FILE));
			final NodeList skills = doc.getElementsByTagName("skill");
			for (int i = 0; i < skills.getLength(); i++)
			{
				final Element skill = (Element) skills.item(i);
				final int id = Integer.parseInt(skill.getAttribute("id"));
				final StatSet set = new StatSet();
				for (Node n = skill.getFirstChild(); n != null; n = n.getNextSibling())
				{
					if (n instanceof Element element && "set".equals(element.getTagName()) && element.getAttribute("name").startsWith("cmp"))
					{
						set.set(element.getAttribute("name"), element.getAttribute("val").trim());
					}
				}
				sets.put(id, set);
			}
		}
		catch (Exception e)
		{
			LOGGER.error("Couldn't load the companion ability numbers from {}.", e, FILE);
		}
		_sets = sets;
		return sets;
	}
}
