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
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.skill.Skill;

/**
 * Support skill choice for phantom healers and buffers (recruited party supports and support buddies). The server keeps
 * every decision about WHEN to heal, cleanse or buff, who needs it and how urgent it is. A module only says WHICH skill
 * to use, picked from the skills the server offers for that moment, and which buffs a supporter keeps up in what order.
 * <p>
 * Composition: first result. Choosers are asked in registration order (module priority order); the first one that
 * returns a skill from the offered list wins. A chooser that returns {@code null}, or a skill that was not offered,
 * has no say, so a module can change which heal is used but can never stop a healer from healing. Buff filters are
 * applied in registration order, each on the previous list, and may only drop or reorder buffs, never add one.
 * <p>
 * Support bands (FPC-642) let a module set, per supporter and per party member, when a heal or a Recharge starts and
 * when it stops: for example start healing a member at 60% HP and keep topping it up until 90%. The server still picks
 * the target over the whole party before every cast, still heals the most hurt member first and still picks the skill.
 * Inert while no module registers anything.
 */
public class ModuleSupport
{
	private static final Logger LOGGER = Logger.getLogger(ModuleSupport.class.getName());

	/** The support moments a module can choose the skill for. */
	public enum Category
	{
		/** A single-target HP heal: the server has picked a fast, strong or light heal for the target's gap. */
		HEAL,
		/** A party heal (the target is the supporter itself, the heal covers the party). */
		GROUP_HEAL,
		/** A debuff strip: every offered skill can remove a debuff the target carries. */
		CLEANSE
	}

	/** What a support band is for. */
	public enum BandKind
	{
		/** HP healing by a phantom healer or support buddy. */
		HEAL,
		/** Recharge (MP) by an Elder or Shillien Elder. */
		RECHARGE
	}

	/** Gives the heal and Recharge bands for supporters a module manages. */
	public interface SupportBands
	{
		/**
		 * @param supporter the phantom healer, Elder or support buddy
		 * @param target the party member it may heal or recharge
		 * @param kind HEAL or RECHARGE
		 * @param raid {@code true} while the party fights a raid boss, so a module can give a separate raid band
		 * @return the band to use, or {@code null} to leave this member to the server's own rules
		 */
		SupportBand band(Player supporter, Player target, BandKind kind, boolean raid);
	}

	/** Picks the support skill for one moment. */
	public interface SkillChooser
	{
		/**
		 * @param supporter the phantom healer or buffer
		 * @param target who the skill is for
		 * @param category what kind of moment it is
		 * @param chosen the skill the server would use
		 * @param options every skill the supporter could cast for this moment right now (castable, affordable, fitting), {@code chosen} included
		 * @return the skill to use, taken from {@code options}; {@code null} to leave it to the server
		 */
		Skill choose(Player supporter, Creature target, Category category, Skill chosen, List<Skill> options);
	}

	/** Shapes the buffs a supporter keeps up. */
	public interface BuffFilter
	{
		/**
		 * @param supporter the phantom healer or buffer
		 * @param buffs the buffs it would keep up, in the order it casts them
		 * @return the buffs to keep up, in order; only skills from {@code buffs} count, {@code null} keeps the list as it is
		 */
		List<Skill> filter(Player supporter, List<Skill> buffs);
	}

	private record ChooserRegistration(ModuleHandles owner, SkillChooser chooser) { }

	private record FilterRegistration(ModuleHandles owner, BuffFilter filter) { }

	private record BandsRegistration(ModuleHandles owner, SupportBands bands) { }

	private static final List<ChooserRegistration> CHOOSERS = new CopyOnWriteArrayList<>();
	private static final List<FilterRegistration> FILTERS = new CopyOnWriteArrayList<>();
	private static final List<BandsRegistration> BANDS = new CopyOnWriteArrayList<>();

	private final ModuleHandles _handles;

	ModuleSupport(ModuleHandles handles)
	{
		_handles = Objects.requireNonNull(handles);
	}

	/** Let this module pick which support skill phantom healers use (see {@link Category}). */
	public void addSkillChooser(SkillChooser chooser)
	{
		CHOOSERS.add(new ChooserRegistration(_handles, Objects.requireNonNull(chooser)));
		_handles.record("support skill chooser");
	}

	/** Let this module drop or reorder the buffs phantom supporters keep up. The list is read when a supporter is set up and when its skills change. */
	public void addBuffFilter(BuffFilter filter)
	{
		FILTERS.add(new FilterRegistration(_handles, Objects.requireNonNull(filter)));
		_handles.record("support buff filter");
	}

	/** Let this module set when phantom supporters heal and recharge each party member (see {@link SupportBand}). */
	public void addSupportBands(SupportBands bands)
	{
		BANDS.add(new BandsRegistration(_handles, Objects.requireNonNull(bands)));
		_handles.record("support bands");
	}

	/** @return {@code true} if any module registered support bands, so the core can skip asking otherwise */
	public static boolean bandsActive()
	{
		return !BANDS.isEmpty();
	}

	/**
	 * Core-only: the band a supporter uses for one member.
	 * @return the first module's answer, or {@code null} to use the server's own rules
	 */
	public static SupportBand band(Player supporter, Player target, BandKind kind, boolean raid)
	{
		if (BANDS.isEmpty() || (supporter == null) || (target == null))
		{
			return null;
		}
		for (BandsRegistration registration : BANDS)
		{
			try
			{
				final SupportBand answer = registration.bands().band(supporter, target, kind, raid);
				if (answer != null)
				{
					return answer;
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "Support bands from module '" + registration.owner().getModuleId() + "' failed.", e);
			}
		}
		return null;
	}

	/** @return {@code true} if any module registered a chooser, so the core can skip building the options otherwise */
	public static boolean active()
	{
		return !CHOOSERS.isEmpty();
	}

	/**
	 * Core-only: the skill a supporter uses for this moment.
	 * @return the first chooser's valid answer, else {@code chosen}
	 */
	public static Skill choose(Player supporter, Creature target, Category category, Skill chosen, List<Skill> options)
	{
		if ((chosen == null) || CHOOSERS.isEmpty() || (options == null) || options.isEmpty())
		{
			return chosen;
		}
		final List<Skill> offered = Collections.unmodifiableList(options);
		for (ChooserRegistration registration : CHOOSERS)
		{
			try
			{
				final Skill answer = registration.chooser().choose(supporter, target, category, chosen, offered);
				if ((answer != null) && options.contains(answer))
				{
					return answer;
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "Support skill chooser from module '" + registration.owner().getModuleId() + "' failed.", e);
			}
		}
		return chosen;
	}

	/**
	 * Core-only: the buffs a supporter keeps up, after every module filter.
	 * @return a list holding only skills from {@code buffs}
	 */
	public static List<Skill> buffs(Player supporter, List<Skill> buffs)
	{
		if (FILTERS.isEmpty())
		{
			return buffs;
		}
		List<Skill> current = buffs;
		for (FilterRegistration registration : FILTERS)
		{
			try
			{
				final List<Skill> answer = registration.filter().filter(supporter, Collections.unmodifiableList(new ArrayList<>(current)));
				if (answer != null)
				{
					final List<Skill> kept = new ArrayList<>();
					for (Skill skill : answer)
					{
						if ((skill != null) && current.contains(skill) && !kept.contains(skill))
						{
							kept.add(skill);
						}
					}
					current = kept;
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "Support buff filter from module '" + registration.owner().getModuleId() + "' failed.", e);
			}
		}
		return current;
	}
}
