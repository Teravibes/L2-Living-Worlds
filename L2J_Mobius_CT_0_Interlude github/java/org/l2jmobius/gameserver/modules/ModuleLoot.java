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

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.Party;

/**
 * Which party members share the party's loot, for modules (for example a rule that keeps a hired helper out of the drops).
 * <p>
 * Covers the item picks of the Random and By turn loot modes, the spoil variants included, and the adena split. Every time the server looks for a
 * member to take an item, or to take a part of the adena, it asks each {@link LootShareRule} about that member. Any rule that says no keeps the member out;
 * otherwise a yes lets the member in; if no rule has an opinion the server's own decision stands.
 * <p>
 * Does not cover Finders Keepers (the finder keeps everything), solo pickup and autoloot, quest items handled elsewhere, or sending an item to a
 * different member.
 * <p>
 * A rule runs on the game thread for every drop and every member, so it must be quick.
 */
public class ModuleLoot
{
	private static final Logger LOGGER = Logger.getLogger(ModuleLoot.class.getName());

	private record Registration<T>(ModuleHandles owner, T listener)
	{
	}

	private static final List<Registration<LootShareRule>> RULES = new CopyOnWriteArrayList<>();

	/** Decides whether a party member may take a share of a drop. */
	public interface LootShareRule
	{
		/**
		 * @param member the party member
		 * @param party the party
		 * @param itemId the item being shared (57 for the adena split)
		 * @return {@code true} to let the member share, {@code false} to keep them out, {@code null} for no opinion
		 */
		Boolean mayShare(Player member, Party party, int itemId);
	}

	private final ModuleHandles _handles;

	ModuleLoot(ModuleHandles handles)
	{
		_handles = Objects.requireNonNull(handles);
	}

	/** Decides which party members share the party's loot. */
	public void onLootShare(LootShareRule rule)
	{
		RULES.add(new Registration<>(_handles, Objects.requireNonNull(rule)));
		_handles.record("loot share rule");
	}

	/** Called by the party when it looks for a member to take an item or a part of the adena. */
	public static boolean mayShare(Player member, Party party, int itemId, boolean fallback)
	{
		if (RULES.isEmpty())
		{
			return fallback;
		}
		final List<Boolean> answers = new ArrayList<>(RULES.size());
		for (Registration<LootShareRule> registration : RULES)
		{
			try
			{
				answers.add(registration.listener().mayShare(member, party, itemId));
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "Loot share rule from module '" + registration.owner().getModuleId() + "' failed.", e);
			}
		}
		return LootShareRules.decide(answers, fallback);
	}
}
