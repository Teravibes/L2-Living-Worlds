/*
 * Copyright (c) 2013 L2jMobius
 *
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.data.xml.HennaData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.item.Henna;
import org.l2jmobius.gameserver.model.item.ItemTemplate;

/** The server's henna list (hennaList.xml) and dye prices as {@link BotHennas.Book}. */
public final class HennaBook implements BotHennas.Book
{
	public static final HennaBook INSTANCE = new HennaBook();
	/**
	 * Towns with a Symbol Maker: Gludin, Gludio, Dion, Giran, Heine, Hunters, Oren, Aden, Goddard, Rune and Schuttgart have one in the
	 * NPC data; the starting villages and Giran Harbor have none.
	 * shortcut: the names are listed here, not read from the spawn files; upgrade with a symbol maker point in the town data.
	 */
	private static final Set<String> SYMBOL_TOWNS = Set.of("Gludin Village", "Gludio", "Dion", "Giran", "Heine", "Hunters Village", "Oren", "Aden", "Goddard", "Rune", "Schuttgart");
	private final Map<Integer, BotHennas.Dye> _dyes = new ConcurrentHashMap<>();

	private HennaBook()
	{
	}

	@Override
	public List<BotHennas.Dye> allowed(int classId)
	{
		final PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
		final List<BotHennas.Dye> dyes = new ArrayList<>();
		if (playerClass != null)
		{
			for (Henna henna : HennaData.getInstance().getHennaList(playerClass))
			{
				dyes.add(dye(henna.getDyeId()));
			}
		}
		return dyes;
	}

	@Override
	public int tier(int classId)
	{
		final PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
		return (playerClass == null) ? 0 : playerClass.level();
	}

	@Override
	public boolean symbolMaker(String town)
	{
		return SYMBOL_TOWNS.contains(town);
	}

	@Override
	public int[] base(int classId)
	{
		final PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
		final PlayerTemplate template = (playerClass == null) ? null : PlayerTemplateData.getInstance().getTemplate(playerClass);
		// shortcut: a class with no template counts as base 40 in every stat, so no dye is refused for it; upgrade if such a class can ever be a bot.
		return (template == null) ? new int[]{40, 40, 40, 40, 40, 40} : new int[]{template.getBaseSTR(), template.getBaseCON(), template.getBaseDEX(), template.getBaseINT(), template.getBaseMEN(), template.getBaseWIT()};
	}

	@Override
	public BotHennas.Dye dye(int dyeId)
	{
		final BotHennas.Dye known = _dyes.get(dyeId);
		if (known != null)
		{
			return known;
		}
		final Henna henna = HennaData.getInstance().getHenna(dyeId);
		if (henna == null)
		{
			return null;
		}
		final ItemTemplate item = ItemData.getInstance().getTemplate(henna.getDyeItemId());
		final BotHennas.Dye dye = new BotHennas.Dye(henna.getDyeId(), henna.getDyeItemId(), new int[]
		{
			henna.getStatSTR(),
			henna.getStatCON(),
			henna.getStatDEX(),
			henna.getStatINT(),
			henna.getStatMEN(),
			henna.getStatWIT()
		}, henna.getWearCount(), henna.getWearFee(), (item == null) ? 0L : item.getReferencePrice(), henna.getCancelFee());
		_dyes.put(dyeId, dye);
		return dye;
	}
}
