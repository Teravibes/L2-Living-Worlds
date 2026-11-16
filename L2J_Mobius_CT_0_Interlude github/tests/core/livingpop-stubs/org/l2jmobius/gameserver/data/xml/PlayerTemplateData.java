package org.l2jmobius.gameserver.data.xml;

import java.util.HashMap;
import java.util.Map;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;

public final class PlayerTemplateData
{
	private static final PlayerTemplateData INSTANCE = new PlayerTemplateData();
	public static final Map<Integer, PlayerTemplate> templates = new HashMap<>();
	public static PlayerTemplateData getInstance() { return INSTANCE; }
	public PlayerTemplate getTemplate(int id) { return templates.get(id); }
}
