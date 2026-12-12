import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.gameserver.livingpop.BuffTemplates;

/** The bot buff templates: rows by class and set, a class with no row, bad lines, and the Normal cap. */
public class BuffTemplatesTest
{
	private static int failures;

	private static void check(boolean ok, String what)
	{
		if (!ok)
		{
			failures++;
			System.out.println("FAIL: " + what);
		}
	}

	public static void main(String[] args)
	{
		final List<String> warnings = new ArrayList<>();
		final StringBuilder many = new StringBuilder();
		for (int i = 1; i <= 25; i++)
		{
			many.append((i > 1) ? "," : "").append(1000 + i).append(":1"); // 25 buffs
		}
		for (int i = 1; i <= 14; i++)
		{
			many.append(",").append(300 + i).append(":1"); // 14 songs (skill ids 301-314 are dances in this test)
		}
		final BuffTemplates templates = BuffTemplates.parse(List.of( //
			"# a comment", //
			"", //
			"4|Normal|1204:2, 1068:3", //
			"4|Extended|1204:2,1068:3,1040:3", //
			"7|Normal|1204:2,oops", // bad buff: the line is skipped
			"7|Huge|1204:2", // bad set
			"x|Normal|1204:2", // bad class
			"8|Normal|1204:0", // bad level
			"9|Normal|1204", // no level
			"4|Normal|1040:3", // class and set repeated: the first stays
			"10|Normal|" + many, //
			"10|Extended|" + many), id -> (id >= 301) && (id <= 314), 20, 12, warnings::add);

		final List<BuffTemplates.Buff> normal = templates.forClass(4, false);
		check((normal != null) && (normal.size() == 2) && (normal.get(0).skillId() == 1204) && (normal.get(0).level() == 2) && (normal.get(1).skillId() == 1068), "a Normal row reads in order, spaces allowed");
		check((templates.forClass(4, true) != null) && (templates.forClass(4, true).size() == 3), "the Extended row of the class is its own");
		check(templates.forClass(7, false) == null, "a bad buff skips the line: the class has no row (the kit)");
		check((templates.forClass(7, true) == null) && (templates.forClass(8, false) == null) && (templates.forClass(9, false) == null), "bad set, level and a missing level skip the line");
		check(templates.forClass(5, false) == null, "a class that is not in the file has no row");
		check(templates.forClass(4, false).size() == 2, "a repeated class and set keeps the first row");
		final List<BuffTemplates.Buff> cut = templates.forClass(10, false);
		check((cut != null) && (cut.size() == 32) && (cut.get(19).skillId() == 1020) && (cut.get(20).skillId() == 301) && (cut.get(31).skillId() == 312), "a Normal row is cut to 20 buffs and 12 songs, from its end");
		check(templates.forClass(10, true).size() == 39, "an Extended row is not cut");
		check(warnings.size() == 7, "one warning for each of 5 bad lines, the repeat and the cut (" + warnings.size() + ")");
		check(BuffTemplates.parse(List.of(), id -> false, 20, 12, warnings::add).forClass(0, false) == null, "an empty file has no rows");
		// A reload: good rows replace the old ones; a file with lines but no usable row keeps the last good rows; a file with only comments reads as none.
		final BuffTemplates edited = BuffTemplates.reload(templates, List.of("4|Normal|1204:2"), id -> false, 20, 12, warnings::add);
		check((edited != templates) && (edited.forClass(4, false).size() == 1) && (edited.forClass(10, false) == null), "a reload takes the new rows");
		check(BuffTemplates.reload(edited, List.of("garbage", "4|Normal|"), id -> false, 20, 12, warnings::add) == edited, "a broken file keeps the last good templates");
		check(BuffTemplates.reload(edited, List.of("# nothing left"), id -> false, 20, 12, warnings::add).size() == 0, "a comments-only file reads as no rows");
		check(BuffTemplates.reload(null, List.of("garbage"), id -> false, 20, 12, warnings::add).size() == 0, "with nothing before, a broken file is no rows");
		System.out.println("BuffTemplatesTest: " + (failures == 0 ? "ok" : failures + " failed"));
		if (failures > 0)
		{
			System.exit(1);
		}
	}
}
