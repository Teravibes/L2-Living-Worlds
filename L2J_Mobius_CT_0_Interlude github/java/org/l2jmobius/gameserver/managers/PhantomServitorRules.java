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
package org.l2jmobius.gameserver.managers;

import java.util.Locale;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure rules for the summoner lineages (Warlock/Arcana Lord, Elemental Summoner/Elemental Master, Phantom
 * Summoner/Spectral Master): which servitor to call, what keeps it alive, and how a leader asks for Summon Friend.
 * No game classes, so it tests on its own.
 */
public final class PhantomServitorRules
{
	private static final Pattern REQUEST_TARGET = Pattern.compile("\\b(?:summon|port|tp)\\s+(\\w+)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern NEGATED_REQUEST = Pattern.compile("\\b(?:don't|dont|do\\s+not|never|stop|cancel|no)\\s+(?:(?:ever|even|please|again|trying\\s+to)\\s+)*(?:the\\s+)?(?:summon(?:ing)?|port(?:ing)?|tp)\\b", Pattern.CASE_INSENSITIVE);
	/**
	 * Servitor summon skills, strongest tier first, across the three lineages (a member knows only its own lineage's,
	 * so one list serves all). Corpse-based Necromancer summons are left out: they need a corpse target.
	 */
	public static final int[] SUMMON_SKILLS =
	{
		1406, 1407, 1408, // Feline King / Magnus the Unicorn / Spectral Lord (3rd class)
		1331, 1332, 1333, // Feline Queen / Unicorn Seraphim / Nightshade
		1276, 1277, 1278, // Kai the Cat / Merrow the Unicorn / Soulless
		1225, 1227, 1228, // Mew the Cat / Mirage the Unicorn / Silhouette
		1111, 1226, 1128 // Kat the Cat / Boxer the Unicorn / Shadow
	};

	public static final int SERVITOR_RECHARGE = 1126;
	public static final int SERVITOR_HEAL = 1127;
	public static final int SERVITOR_MAGIC_SHIELD = 1139;
	public static final int SERVITOR_PHYSICAL_SHIELD = 1140;
	public static final int SERVITOR_HASTE = 1141;
	public static final int SERVITOR_CURE = 1300;
	/** Cast on the servitor when it has none of these: lasting buffs that make it a sturdier fighter. */
	public static final int[] SERVITOR_BUFFS =
	{
		SERVITOR_PHYSICAL_SHIELD,
		SERVITOR_MAGIC_SHIELD,
		SERVITOR_HASTE
	};
	/** The single-target cubic summons a knight or summoner learns: Life, Vampiric, Storm, Phantom first (the hot core order), then Attractive, Viper, Binding, Aqua, Spark. */
	public static final int[] CUBIC_SUMMONS =
	{
		67, 22, 10, 33, 449, 278, 1279, 1280, 1281
	};
	/** The mass cubic summons (Warlock Storm, Elemental Summoner Aqua, Phantom Summoner Phantom): they give the same cubic to every party member in range, so they come after the single ones. */
	public static final int[] MASS_CUBIC_SUMMONS =
	{
		1328, 1329, 1330
	};
	/** The single cubic summon each mass summon gives the same cubic as (Storm 10, Aqua 1280, Phantom 33). */
	private static final java.util.Map<Integer, Integer> SINGLE_OF_MASS = java.util.Map.of(1328, 10, 1329, 1280, 1330, 33);
	/** The cubics a member keeps first (PhantomPartyManager.coreOrFirstCubic): the knight's core cubic (Life, Vampiric), else its level 40 one (Storm, Phantom). */
	public static final int CORE_CUBICS = 4;
	/** The crystal every cubic summon consumes (itemConsumeId): D grade. */
	public static final int CUBIC_CRYSTAL_ID = 1458;
	public static final int SUMMON_FRIEND = 1403;
	public static final int SUMMONING_CRYSTAL = 8615;
	/** Servitor summons consume crystals of the grade their level needs: D, C, B, A, S. */
	public static final int[] CRYSTAL_ITEMS =
	{
		1458,
		1459,
		1460,
		1461,
		1462
	};

	/** @return whether the item is a summoning crystal of {@link #CRYSTAL_ITEMS} */
	public static boolean isCrystal(int itemId)
	{
		for (int crystal : CRYSTAL_ITEMS)
		{
			if (crystal == itemId)
			{
				return true;
			}
		}
		return false;
	}

	public static final int HEAL_BELOW_PERCENT = 60;
	public static final int RECHARGE_BELOW_PERCENT = 35;
	/** A servitor skill is tried at most this often while fighting, so attacks are not buried under skills. */
	public static final long SERVITOR_SKILL_GAP_MS = 4000;

	private PhantomServitorRules()
	{
	}

	public static boolean isSummonSkill(int skillId)
	{
		for (int id : SUMMON_SKILLS)
		{
			if (id == skillId)
			{
				return true;
			}
		}
		return false;
	}

	/** @return the strongest summon skill {@code usable} accepts, or 0 when the member has none ready. */
	public static int pickSummon(IntPredicate usable)
	{
		for (int id : SUMMON_SKILLS)
		{
			if (usable.test(id))
			{
				return id;
			}
		}
		return 0;
	}

	/** @return the first of the core cubic summons {@code knows} accepts (Life, Vampiric, Storm, Phantom), or 0 for none */
	public static int coreCubic(IntPredicate knows)
	{
		for (int i = 0; i < CORE_CUBICS; i++)
		{
			if (knows.test(CUBIC_SUMMONS[i]))
			{
				return CUBIC_SUMMONS[i];
			}
		}
		return 0;
	}

	/**
	 * The cubics a living hunter keeps up, in {@link #CUBIC_SUMMONS} order, at most {@code limit} (its Cubic Mastery count, PhantomPartyManager.cubicLimit). A recruited
	 * member keeps its core cubic and whatever its leader asks for; a living one has no leader, so it keeps what it knows that its cold verdict did not drop.
	 * @param usable whether the hunter knows the summon and its verdict keeps it
	 * @param limit how many cubics it may have out at once
	 * @return the summon skills to keep up
	 */
	public static java.util.List<Integer> livingCubics(IntPredicate usable, int limit)
	{
		final java.util.List<Integer> wanted = new java.util.ArrayList<>();
		for (int id : CUBIC_SUMMONS)
		{
			if ((wanted.size() < limit) && usable.test(id))
			{
				wanted.add(id);
			}
		}
		for (int id : MASS_CUBIC_SUMMONS)
		{
			// the same cubic as its single summon is one cubic, not two
			if ((wanted.size() < limit) && usable.test(id) && !wanted.contains(SINGLE_OF_MASS.get(id)))
			{
				wanted.add(id);
			}
		}
		return wanted;
	}

	/** @return the single cubic summon that gives the same cubic as the mass summon {@code skillId}, or 0 when it is not a mass summon */
	public static int singleOfMass(int skillId)
	{
		return SINGLE_OF_MASS.getOrDefault(skillId, 0);
	}

	/** @return the mass summon whose single summon is {@code skillId}, or 0 when it has none */
	public static int massOfSingle(int skillId)
	{
		for (java.util.Map.Entry<Integer, Integer> entry : SINGLE_OF_MASS.entrySet())
		{
			if (entry.getValue() == skillId)
			{
				return entry.getKey();
			}
		}
		return 0;
	}

	/** @return whether {@code knows} accepts any cubic summon, single or mass */
	public static boolean knowsAnyCubic(IntPredicate knows)
	{
		return !livingCubics(knows, 1).isEmpty();
	}

	public static boolean servitorNeedsHeal(int hpPercent)
	{
		return hpPercent < HEAL_BELOW_PERCENT;
	}

	public static boolean servitorNeedsRecharge(int mpPercent)
	{
		return mpPercent < RECHARGE_BELOW_PERCENT;
	}

	/**
	 * Whether a leader's message asks a Summon Friend caster to bring someone over: "summon me", "summon us",
	 * "can you summon me pls", "summon <name>" (the name is for the caller to find). Cubic and servitor wording
	 * ("summon storm cubic", "summon your cat") is not one.
	 */
	public static boolean isSummonRequest(String text)
	{
		final String t = text.toLowerCase(Locale.ROOT);
		if (isSummonCancellation(text) || t.contains("cubic") || t.contains("servitor") || t.contains("summon your") || t.contains("resummon"))
		{
			return false;
		}
		return t.matches(".*\\b(summon|port|tp)\\s+(me|us|him|her|them|pls|plz|please)\\b.*") //
			|| t.matches(".*\\b(summon|port)\\s+\\w+\\s+(to you|over|here)\\b.*") //
			|| t.matches(".*\\bsummon\\s+friend\\b.*") //
			|| t.matches(".*\\bsummon\\s+\\w+\\s*$");
	}

	/** Negated orders cancel a queued player summon rather than creating one. */
	public static boolean isSummonCancellation(String text)
	{
		return NEGATED_REQUEST.matcher(text).find();
	}

	/** Explicit target token; caller-oriented requests resolve to "me". Never use substring player-name matching. */
	public static String summonTarget(String text)
	{
		final Matcher match = REQUEST_TARGET.matcher(text);
		if (!match.find())
		{
			return "";
		}
		final String target = match.group(1);
		return switch (target.toLowerCase(Locale.ROOT))
		{
			case "me", "us", "him", "her", "them", "pls", "plz", "please", "friend", "everyone" -> "me";
			default -> target;
		};
	}

	/** @return how many seconds remain of a reuse in milliseconds, rounded up (never negative). */
	public static int secondsLeft(long millis)
	{
		return (int) Math.max(0, (millis + 999) / 1000);
	}
}
