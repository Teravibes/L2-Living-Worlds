package org.l2jmobius.gameserver.fermata.companion;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import org.l2jmobius.gameserver.data.holders.PetData;
import org.l2jmobius.gameserver.data.holders.PetLevelData;
import org.l2jmobius.gameserver.data.xml.PetDataTable;
import org.l2jmobius.gameserver.model.StatSet;

/**
 * Loads the companions' pet data from {@code data/fermata/companions/petdata.xml}: the 279 templates share a few level curves (their family role), so the file holds each curve
 * once and registers it per template in {@link PetDataTable}. Called once at start, before any companion is called.
 */
final class CompanionPetData
{
	private static final CompanionLog LOGGER = new CompanionLog(CompanionPetData.class.getName());
	
	static final String FILE = "./data/fermata/companions/petdata.xml";
	
	private CompanionPetData()
	{
	}
	
	static void load()
	{
		int count = 0;
		try
		{
			final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			factory.setIgnoringComments(true);
			final Document doc = factory.newDocumentBuilder().parse(new File(FILE));
			
			final Map<String, Element> curves = new HashMap<>();
			final NodeList curveNodes = doc.getElementsByTagName("curve");
			for (int i = 0; i < curveNodes.getLength(); i++)
			{
				final Element curve = (Element) curveNodes.item(i);
				curves.put(curve.getAttribute("id"), curve);
			}
			
			final NodeList pets = doc.getElementsByTagName("pet");
			for (int i = 0; i < pets.getLength(); i++)
			{
				final Element pet = (Element) pets.item(i);
				final Element curve = curves.get(pet.getAttribute("curve"));
				if (curve == null)
				{
					LOGGER.warn("Companion pet {} names an unknown curve {}.", pet.getAttribute("id"), pet.getAttribute("curve"));
					continue;
				}
				
				PetDataTable.getInstance().addPetData(build(Integer.parseInt(pet.getAttribute("id")), curve));
				count++;
			}
		}
		catch (Exception e)
		{
			LOGGER.error("Couldn't load the companion pet data from {}.", e, FILE);
		}
		
		LOGGER.info("Loaded pet data of {} companion templates.", count);
	}
	
	private static PetData build(int npcId, Element curve)
	{
		final PetData data = new PetData(npcId, 0);
		for (String food : curve.getAttribute("food").split(";"))
		{
			data.addFood(Integer.parseInt(food));
		}
		
		data.setLoad(Integer.parseInt(curve.getAttribute("load")));
		data.setHungryLimit(Integer.parseInt(curve.getAttribute("hungry_limit")));
		data.setSyncLevel(false);
		for (Node n = curve.getFirstChild(); n != null; n = n.getNextSibling())
		{
			if (!"stat".equals(n.getNodeName()))
			{
				continue;
			}
			
			final StatSet set = new StatSet();
			final NamedNodeMap attrs = n.getAttributes();
			for (int a = 0; a < attrs.getLength(); a++)
			{
				if (!"level".equals(attrs.item(a).getNodeName()))
				{
					set.set(attrs.item(a).getNodeName(), attrs.item(a).getNodeValue());
				}
			}
			
			data.addNewStat(Integer.parseInt(attrs.getNamedItem("level").getNodeValue()), new PetLevelData(set));
		}
		
		return data;
	}
}
