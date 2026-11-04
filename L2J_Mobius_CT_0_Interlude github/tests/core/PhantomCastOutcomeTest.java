package org.l2jmobius.gameserver.managers;

/**
 * Auto Attack window regressions against the built game core: the cast-outcome watch and the window it opens.
 * Run with {@code tests/run_cast_outcome.py}.
 */
public class PhantomCastOutcomeTest
{
	private static int _passed;
	private static int _failed;

	private static void check(boolean ok, String name)
	{
		if (ok)
		{
			_passed++;
		}
		else
		{
			_failed++;
			System.out.println("FAIL " + name);
		}
	}

	public static void main(String[] args)
	{
		final int caster = 501;
		final int focus = 900;

		// Two window skills and an overlapping cast attempt: skill A (2.5 s window) launches while idle, then on the next
		// tick, still casting A, skill B (4 s window) is picked and the controller can only answer BUSY.
		final PhantomPlaystyleEngine.PlayState s = new PhantomPlaystyleEngine.PlayState();
		check(PhantomCastOutcome.expect(caster, false, 10, s, focus, 2500, 10000, 1000), "an idle cast arms its watch");
		check(!PhantomCastOutcome.expect(caster, true, 20, s, focus, 4000, 10000, 1250), "an attempt during a cast in flight does not replace its watch");
		PhantomCastOutcome.wentOff(caster, 10, 1800);
		check(PhantomPlaystyleEngine.offenseHeld(s, focus, 4000), "the first cast still opens its window when it goes off");
		check(!PhantomPlaystyleEngine.offenseHeld(s, focus, 4400), "the window is the first skill's 2.5 s, not the second's");

		// A launch that failed while idle removes only its own watch.
		final PhantomPlaystyleEngine.PlayState t = new PhantomPlaystyleEngine.PlayState();
		PhantomCastOutcome.expect(caster, false, 20, t, focus, 4000, 20000, 5000);
		PhantomCastOutcome.cancel(caster);
		PhantomCastOutcome.wentOff(caster, 20, 5500);
		check(!PhantomPlaystyleEngine.offenseHeld(t, focus, 6000), "a cancelled watch never opens a window");
		check(PhantomCastOutcome.armed() == 0, "no watch is left behind");

		// A late release (past the deadline) opens nothing, and a different skill going off does not use the watch.
		final PhantomPlaystyleEngine.PlayState u = new PhantomPlaystyleEngine.PlayState();
		PhantomCastOutcome.expect(caster, false, 30, u, focus, 3000, 7000, 6000);
		PhantomCastOutcome.wentOff(caster, 31, 6500);
		check(PhantomCastOutcome.armed() == 1, "another skill going off leaves the watch armed");
		PhantomCastOutcome.wentOff(caster, 30, 7100);
		check(!PhantomPlaystyleEngine.offenseHeld(u, focus, 7200), "a release after the deadline opens no window");

		// The window itself: held on its target, ended for good by a switch, and by time.
		final PhantomPlaystyleEngine.PlayState w = new PhantomPlaystyleEngine.PlayState();
		PhantomPlaystyleEngine.startAttackWindow(w, 100, 3000, 1000);
		check(PhantomPlaystyleEngine.offenseHeld(w, 100, 2000), "the window holds on its own target");
		check(!PhantomPlaystyleEngine.offenseHeld(w, 200, 2100), "a new target is not held");
		check(!PhantomPlaystyleEngine.offenseHeld(w, 100, 2200), "switching back does not revive the window");
		PhantomPlaystyleEngine.startAttackWindow(w, 100, 3000, 5000);
		check(!PhantomPlaystyleEngine.offenseHeld(w, 100, 8000), "the window ends on time");
		PhantomPlaystyleEngine.startAttackWindow(w, 100, 0, 9000);
		check(!PhantomPlaystyleEngine.offenseHeld(w, 100, 9100), "a zero window never holds");

		System.out.println("Cast outcome: " + _passed + "/" + (_passed + _failed) + " checks passed");
		if (_failed > 0)
		{
			System.exit(1);
		}
	}
}
