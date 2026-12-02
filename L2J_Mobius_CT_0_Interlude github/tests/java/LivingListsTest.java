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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import org.l2jmobius.gameserver.livingpop.ColdSeedPlan;
import org.l2jmobius.gameserver.livingpop.LivingLists;

/**
 * The host's names and titles files: parsing (comments, blanks, repeats, long entries), the name shape check, new bots taking the
 * names file's free names before generated ones, and a list file written when missing and read again after an edit.
 */
public class LivingListsTest
{
	private static int checks;
	private static int failures;

	public static void main(String[] args) throws Exception
	{
		parse();
		shape();
		names();
		file();
		System.out.println("LivingListsTest: " + (checks - failures) + "/" + checks + " checks passed");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static void parse()
	{
		final List<String> read = LivingLists.parse("﻿# a comment\n\n  Halvard  \r\nhalvard\nAVeryLongNameIndeed\nMira\n   # indented comment\n", 16);
		eq(List.of("Halvard", "Mira"), read, "comments, blanks, a repeat in another case and a too long entry are skipped");
		eq(List.of("Iron Fist"), LivingLists.parse("Iron Fist\n", LivingLists.TITLE_MAX), "a title may have spaces");
		eq(List.of(), LivingLists.parse("", 16), "an empty file has no entries");
	}

	private static void shape()
	{
		truth(LivingLists.nameShape("Halvard"), "a plain name");
		truth(LivingLists.nameShape("Mira77"), "digits are fine");
		truth(!LivingLists.nameShape("Iron Fist"), "no spaces");
		truth(!LivingLists.nameShape("Bob_"), "no symbols");
		truth(!LivingLists.nameShape("ABCDEFGHIJKLMNOPQ"), "17 characters is too long");
		truth(!LivingLists.nameShape(""), "not empty");
	}

	private static void names()
	{
		final Random random = new Random(7);
		ColdSeedPlan.setUserNames(List.of());
		final String generated = ColdSeedPlan.botName(random, name -> false);
		truth((generated != null) && !generated.isEmpty(), "no list: a generated name");
		ColdSeedPlan.setUserNames(List.of("Halvard", "Mira", "Sateya", "aiTeras", "Human001"));
		final Set<String> taken = new HashSet<>();
		for (int i = 0; i < 2; i++)
		{
			final String name = ColdSeedPlan.botName(random, candidate -> taken.contains(candidate.toLowerCase()));
			truth(name.equals("Halvard") || name.equals("Mira"), "a free list name first (" + name + ")");
			truth(taken.add(name.toLowerCase()), "never one already taken (" + name + ")");
		}
		final String after = ColdSeedPlan.botName(random, candidate -> taken.contains(candidate.toLowerCase()));
		truth(!after.equals("Halvard") && !after.equals("Mira") && !after.equalsIgnoreCase("Sateya") && !after.equalsIgnoreCase("aiTeras") && !after.equals("Human001"), "list used up: a generated name, never a server bot's name or a placeholder (" + after + ")");
		final List<ColdSeedPlan.SeedSpec> plan = ColdSeedPlan.plan(2, null, new Random(3), candidate -> false);
		eq(Set.of("Halvard", "Mira"), Set.of(plan.get(0).name(), plan.get(1).name()), "the seed plan names new bots from the list, each name once");
		ColdSeedPlan.setUserNames(null);
	}

	private static void file() throws Exception
	{
		final Path dir = Files.createTempDirectory("livinglists");
		final Path path = dir.resolve("sub").resolve("titles.txt");
		final java.lang.reflect.Constructor<LivingLists> make = LivingLists.class.getDeclaredConstructor(String.class, String.class, int.class);
		make.setAccessible(true);
		final LivingLists list = make.newInstance(path.toString(), "# header\n", 16);
		eq(List.of(), list.entries(), "a missing file reads empty");
		truth(Files.exists(path), "and is written");
		eq("# header\n", Files.readString(path, StandardCharsets.UTF_8), "with its header only");
		Files.writeString(path, "# header\nIron Fist\nBlade\n", StandardCharsets.UTF_8);
		Files.setLastModifiedTime(path, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 5_000L));
		eq(List.of("Iron Fist", "Blade"), list.entries(), "an edit is read without a restart");
		Files.delete(path);
		Files.delete(path.getParent());
		Files.delete(dir);
	}

	private static void truth(boolean value, String what)
	{
		checks++;
		if (!value)
		{
			failures++;
			System.out.println("FAIL: " + what);
		}
	}

	private static void eq(Object expected, Object actual, String what)
	{
		checks++;
		if (!java.util.Objects.equals(expected, actual))
		{
			failures++;
			System.out.println("FAIL: " + what + " (expected " + expected + ", got " + actual + ")");
		}
	}
}
