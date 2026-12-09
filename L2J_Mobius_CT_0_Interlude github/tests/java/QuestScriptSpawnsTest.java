import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.l2jmobius.gameserver.livingpop.ColdQuest;
import org.l2jmobius.gameserver.livingpop.QuestScriptSpawns;
import org.l2jmobius.gameserver.livingpop.QuestScriptSpawns.Way;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;

/** Which quest hunts a live bot spawns or is taken to (QuestScriptSpawns), what the shipped script table says, and when the script spawns again. */
public class QuestScriptSpawnsTest
{
	private static int _checks;
	private static int _failures;

	private static void check(String what, boolean ok)
	{
		_checks++;
		if (!ok)
		{
			_failures++;
			System.out.println("FAIL: " + what);
		}
	}

	public static void main(String[] args) throws Exception
	{
		final ColdQuest.Ground here = new ColdQuest.Ground('H', null, 0, Map.of(27119, 1));
		final ColdQuest.Ground fixed = new ColdQuest.Ground('P', new Point(80117, 120039, -2259), 0, Map.of(27080, 2));
		final ColdQuest.Ground real = new ColdQuest.Ground('T', new Point(117413, 128329, 0), 6091672, Map.of(27108, 1));
		check("a monster spawned at the player's feet is spawned", QuestScriptSpawns.wayOf(here, false, true) == Way.SPAWN);
		check("monsters with no spawn of their own are spawned at their point", QuestScriptSpawns.wayOf(fixed, true, true) == Way.SPAWN);
		check("real spawns on a zone's land are an ordinary hunt", QuestScriptSpawns.wayOf(real, false, true) == Way.ORDINARY);
		check("real spawns across the water are a teleport", QuestScriptSpawns.wayOf(real, false, false) == Way.TELEPORT);

		final QuestScriptSpawns.Table table = QuestScriptSpawns.load(Path.of("dist/game/modules/living-population/data/fight/quest_script_spawns.tsv"));
		check("Q212's Spirit of Sir Herod spawns where the player stands for two minutes", (table.of(212, 3).size() == 1) && table.of(212, 3).get(0).here() && (table.of(212, 3).get(0).despawnMs() == 120_000L));
		check("Q220's four Enku stand at four points", (table.of(220, 14).size() == 4) && table.of(220, 14).stream().noneMatch(QuestScriptSpawns.Spawn::here));
		check("a script that gives no delay gets the default", table.of(223, 7).get(0).despawnMs() == QuestScriptSpawns.DEFAULT_DESPAWN_MS);
		check("a hunt the table does not know has no spawns", table.of(999, 1).isEmpty());
		check("a spawn hunt is live only when the table knows its spawns", !QuestScriptSpawns.live(Way.SPAWN, List.of(), false) && QuestScriptSpawns.live(Way.SPAWN, table.of(212, 3), false));
		check("a teleport hunt is live with no table", QuestScriptSpawns.live(Way.TELEPORT, List.of(), false) && !QuestScriptSpawns.live(Way.ORDINARY, table.of(212, 3), false));
		check("a party member plays only spawns at its own feet", QuestScriptSpawns.live(Way.SPAWN, table.of(212, 3), true) && !QuestScriptSpawns.live(Way.SPAWN, table.of(220, 14), true) && !QuestScriptSpawns.live(Way.TELEPORT, List.of(), true));
		check("Q220 tasks 9 and 10 spawn both sons of Voltar together, Q223 rolls its second monster at 30%", (table.of(220, 9).size() == 2) && (table.of(220, 10).size() == 2) && (table.of(223, 7).size() == 2) && (table.of(223, 7).get(0).chance() == 100) && (table.of(223, 7).get(1).chance() == 30));
		check("the sagas, Q226, Q227 and Q229 are in the table", !table.of(70, 16).isEmpty() && (table.of(100, 31).stream().filter(sp -> !sp.helper()).count() == 1) && (table.of(226, 19).size() == 3) && !table.of(227, 17).isEmpty() && !table.of(229, 25).isEmpty() && table.of(73, 11).isEmpty());

		check("the first group spawns at once", QuestScriptSpawns.mayRespawn(true, 0, 1_000L, 0L));
		check("none while a spawned one stands", !QuestScriptSpawns.mayRespawn(true, 1, 1_000_000L, 0L));
		check("none once the step needs no more kills", !QuestScriptSpawns.mayRespawn(false, 0, 1_000_000L, 0L));
		check("not before the gap since the last group went", !QuestScriptSpawns.mayRespawn(true, 0, 10_000L + QuestScriptSpawns.RESPAWN_GAP_MS - 1, 10_000L) && QuestScriptSpawns.mayRespawn(true, 0, 10_000L + QuestScriptSpawns.RESPAWN_GAP_MS, 10_000L));

		check("the stall timer counts the time since the last look, at most two steps, nothing at the first look", (QuestScriptSpawns.lookSpan(0L, 50_000L, 5_000L) == 0L) && (QuestScriptSpawns.lookSpan(40_000L, 45_000L, 5_000L) == 5_000L) && (QuestScriptSpawns.lookSpan(10_000L, 500_000L, 5_000L) == 10_000L));
		check("a Saga's helper NPC and Q227's pilgrim are helpers beside the group, not monsters", table.of(70, 32).stream().filter(QuestScriptSpawns.Spawn::helper).count() == 1 && (table.of(70, 32).stream().filter(sp -> sp.helper()).findFirst().get().despawnMs() == 60_000L) && table.of(227, 7).stream().anyMatch(sp -> sp.helper() && (sp.npcId() == 30732)) && table.of(212, 3).stream().noneMatch(QuestScriptSpawns.Spawn::helper));

		System.out.println("QuestScriptSpawnsTest: " + (_checks - _failures) + "/" + _checks + " checks passed.");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
