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

import java.io.File;
import java.nio.file.Files;
import java.util.List;

import org.l2jmobius.gameserver.modules.MapEdits;

/** The mapedits reader and its matching: fixed, zone and group-zone skips, own-module exemption, unmatched report, teleport patches, bad elements. Pure class, no server. */
public class MapEditsTest
{
	private static int failures;

	private static void check(String name, boolean ok)
	{
		if (!ok)
		{
			failures++;
			System.out.println("FAIL: " + name);
		}
	}

	private static File write(File dir, String name, String body) throws Exception
	{
		final File file = new File(dir, name);
		Files.writeString(file.toPath(), "<?xml version=\"1.0\"?>\n<mapEdits>\n" + body + "\n</mapEdits>\n");
		return file;
	}

	public static void main(String[] args) throws Exception
	{
		final File dir = Files.createTempDirectory("mapedits").toFile();
		final File packFile = write(dir, "a.xml",
			"<skipSpawn npc=\"20015\" x=\"10\" y=\"20\" z=\"30\"/>\n"
				+ "<skipSpawn npc=\"20016\" zone=\"z1\"/>\n"
				+ "<skipArea zone=\"a;b;c\"/>\n"
				+ "<skipSpawn npc=\"99\" x=\"1\" y=\"1\" z=\"1\"/>\n"
				+ "<teleport npc=\"30006\" list=\"Other\" x=\"1\" y=\"2\" z=\"3\" toX=\"4\" toY=\"5\" toZ=\"6\"/>\n"
				+ "<teleport npc=\"30006\" list=\"Other\" x=\"7\" y=\"8\" z=\"9\" delete=\"true\"/>\n"
				+ "<teleport npc=\"1\" list=\"Gone\" x=\"1\" y=\"1\" z=\"1\" delete=\"true\"/>");
		final File badFile = write(dir, "b.xml",
			"<bogus npc=\"1\"/>\n<skipSpawn npc=\"5\"/>\n<skipSpawn npc=\"x\" zone=\"q\"/>\n<teleport npc=\"7\" list=\"L\" x=\"1\" y=\"2\" z=\"3\"/>\n<skipArea zone=\"ok\"/>");

		final MapEdits edits = MapEdits.read(List.of(packFile, badFile), file -> "pack");
		check("not empty", !edits.isEmpty());
		check("no files is NONE and empty", MapEdits.read(List.of(), file -> null).isEmpty());

		// Bad elements: unknown element, missing x/y/z, bad number, teleport without destination: one warning each, the good entry still loads.
		check("four warnings", edits.warnings().size() == 4);
		check("warning names file and line", edits.warnings().get(0).startsWith("b.xml:3:") && edits.warnings().get(1).startsWith("b.xml:4:"));
		check("good entry after bad ones loads", edits.skipsSpawn(1, false, 1, 1, 1, "ok", null));

		// Fixed match: exact npc and coordinates, from a stock file.
		check("fixed match", edits.skipsSpawn(20015, true, 10, 20, 30, null, null));
		check("fixed: other z does not match", !edits.skipsSpawn(20015, true, 10, 20, 31, null, null));
		check("fixed: other npc does not match", !edits.skipsSpawn(20017, true, 10, 20, 30, null, null));
		check("fixed match applies to another module's file", edits.skipsSpawn(20015, true, 10, 20, 30, null, "other"));
		check("a line that matches twice is skipped twice", edits.skipsSpawn(20015, true, 10, 20, 30, null, null));

		// Zone match, npc plus zone.
		check("zone match", edits.skipsSpawn(20016, false, 0, 0, 0, "z1", null));
		check("zone match needs the npc", !edits.skipsSpawn(20018, false, 0, 0, 0, "z1", null));
		check("zone match needs the zone", !edits.skipsSpawn(20016, false, 0, 0, 0, "z2", null));

		// Area and group zones: the whole zones string.
		check("group zones match as a whole string", edits.skipsSpawn(555, false, 0, 0, 0, "a;b;c", null));
		check("a single member of a group string does not match", !edits.skipsSpawn(555, false, 0, 0, 0, "a", null));

		// A fixed line inside a zoned block survives zone and area skips; only the exact x, y, z entry hits it.
		check("fixed line in a zoned block survives skipArea and npc+zone skips", !edits.skipsSpawn(20016, true, 5, 5, 5, "z1", null) && !edits.skipsSpawn(555, true, 5, 5, 5, "a;b;c", null));
		check("the xyz skip still hits a fixed line in a zoned block", edits.skipsSpawn(20015, true, 10, 20, 30, "z1", null));

		// Own module exemption.
		check("a module's own line is never skipped", !edits.skipsSpawn(20015, true, 10, 20, 30, null, "pack"));
		check("own zone line is never skipped", !edits.skipsSpawn(555, false, 0, 0, 0, "a;b;c", "pack"));

		// Teleports: move, delete, no match.
		final MapEdits.TeleportPatch move = edits.teleportPatch(30006, "Other", 1, 2, 3);
		check("teleport move", (move != null) && !move.delete && (move.toX == 4) && (move.toY == 5) && (move.toZ == 6));
		final MapEdits.TeleportPatch delete = edits.teleportPatch(30006, "Other", 7, 8, 9);
		check("teleport delete", (delete != null) && delete.delete);
		check("teleport other list no match", edits.teleportPatch(30006, "Nope", 1, 2, 3) == null);

		// Unmatched report: skipSpawn npc 99 and the Gone teleport, one line each; matched ones are not reported.
		check("one unmatched spawn entry", edits.unmatched(true).size() == 1 && edits.unmatched(true).get(0).contains("npc=99"));
		check("one unmatched teleport entry", edits.unmatched(false).size() == 1 && edits.unmatched(false).get(0).contains("list=Gone"));

		// Counts per module.
		check("spawn summary counts lines and areas", edits.summaries(true).equals(List.of("Module 'pack' skipped 5 spawn lines, 2 areas")));
		check("teleport summary", edits.summaries(false).equals(List.of("Module 'pack' 2 teleports moved or deleted")));

		if (failures > 0)
		{
			System.out.println(failures + " MapEdits check(s) failed.");
			System.exit(1);
		}
		System.out.println("MapEditsTest OK");
	}
}
