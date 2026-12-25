import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.managers.PhantomPartyCommandRules;
import org.l2jmobius.gameserver.managers.PhantomPartyCommandRules.Order;
import org.l2jmobius.gameserver.managers.PhantomPartyCommandRules.RescueHold;

public class PhantomPartyCommandRulesTest
{
	private static int checks;

	private static void check(boolean condition, String message)
	{
		checks++;
		if (!condition)
		{
			throw new AssertionError(message);
		}
	}

	public static void main(String[] args)
	{
		final Map<Order, List<String>> commands = Map.of(
			Order.TANK_ATTACK, List.of("tank attack", "tank pull", "tank go", "tank engage", "tank initiate", "tank in", "pull it", "pull the boss", "pull boss", "initiate"),
			Order.ALL_ATTACK, List.of("all attack", "everyone attack", "all in", "open fire", "engage all", "attack the raid", "everyone in", "burn it"),
			Order.ENGAGE, List.of("engage", "attack it", "attack this", "kill it"),
			Order.FREE_HUNT, List.of("attack freely", "free hunt", "go wild", "ffa", "hunt freely", "do your own", "attack anything"),
			Order.FOCUS_BOSS, List.of("focus boss", "focus the boss", "focus rb", "focus the rb", "focus raid", "boss only", "only the boss", "ignore adds", "ignore the minions", "all on the boss", "everyone on boss", "kill the boss first", "boss first"),
			Order.ASSIST, List.of("assist", "focus", "help me", "on my target", "kill my target", "attack my"));
		for (Map.Entry<Order, List<String>> group : commands.entrySet())
		{
			for (String command : group.getValue())
			{
				check(PhantomPartyCommandRules.classify(command) == group.getKey(), "positive alias remains available: " + command);
				for (String prefix : List.of("don't ", "dont ", "do not ", "no ", "not ", "never "))
				{
					final String negative = prefix + command;
					check(PhantomPartyCommandRules.classify(negative) == Order.STOP, "negative alias cannot authorize combat: " + negative);
					check(PhantomPartyCommandRules.classify(negative + " and follow me") == Order.STOP, "follow cannot preempt: " + negative);
				}
			}
		}
		for (String message : List.of("disengage", "disengage all", "disengage and follow me", "disengage then assist", "disengage and camp here",
			"don't kill it, go wild", "don't pull it, switch to polearm", "do not tank attack and regroup", "do not all attack; help me",
			"stop and follow me", "stop and attack freely", "don't attack and hold here", "DON'T KILL IT", "do  not  all  attack", "don\u2019t pull it"))
		{
			check(PhantomPartyCommandRules.classify(message) == Order.STOP, "negative combat instruction wins over other modes: " + message);
		}
		for (String command : List.of("hold fire", "hold dps", "wait for tank", "fall back", "stop dps", "back off", "hold fire and all attack"))
		{
			check(PhantomPartyCommandRules.classify(command) == Order.HOLD_FIRE, "rescue hold remains a distinct command: " + command);
		}
		for (String message : List.of("stop recharge", "stop charging", "stop the recharge", "stop mp", "stop pulling", "stop pull", "stop fetching", "stop the viper cubic",
			"follow me", "camp here", "my assistant is here", "engagement rewards", "no killers here", "please recharge me"))
		{
			check(PhantomPartyCommandRules.classify(message) == Order.NONE, "specialized commands and ordinary text do not become combat Stop: " + message);
		}

		for (String message : List.of("mage dance", "mage dances pls", "Mage Songs", "caster set", "songs for mages", "dances for the casters"))
		{
			check(PhantomPartyCommandRules.musicSet(message) == PhantomPartyCommandRules.MusicSet.MAGE, "mage music set: " + message);
		}
		for (String message : List.of("fighter dance", "fighter songs pls", "melee dances", "dd songs", "songs for fighters"))
		{
			check(PhantomPartyCommandRules.musicSet(message) == PhantomPartyCommandRules.MusicSet.FIGHTER, "fighter music set: " + message);
		}
		for (String message : List.of("normal dances", "auto songs", "usual songs pls"))
		{
			check(PhantomPartyCommandRules.musicSet(message) == PhantomPartyCommandRules.MusicSet.AUTO, "back to the usual music: " + message);
		}
		for (String message : List.of("dance", "songs pls", "dance of the warrior", "warrior dance", "the mage died", "dance of the mystic"))
		{
			check(PhantomPartyCommandRules.musicSet(message) == null, "not a music set request: " + message);
		}
		for (String message : List.of("no songs", "stop singing", "songs off", "don't sing", "stop the songs pls"))
		{
			final PhantomPartyCommandRules.MusicSwitch sw = PhantomPartyCommandRules.musicSwitch(message);
			check((sw != null) && !sw.on() && sw.songs() && !sw.dances(), "songs off: " + message);
			check(PhantomPartyCommandRules.classify(message) == Order.NONE, "switching songs off does not stop the fight: " + message);
		}
		for (String message : List.of("no dances", "stop dancing", "dances off"))
		{
			final PhantomPartyCommandRules.MusicSwitch sw = PhantomPartyCommandRules.musicSwitch(message);
			check((sw != null) && !sw.on() && !sw.songs() && sw.dances(), "dances off: " + message);
		}
		final PhantomPartyCommandRules.MusicSwitch musicOff = PhantomPartyCommandRules.musicSwitch("music off");
		check((musicOff != null) && !musicOff.on() && musicOff.songs() && musicOff.dances(), "music off switches both");
		for (String message : List.of("songs on", "songs back on", "resume dances", "music on", "start singing"))
		{
			final PhantomPartyCommandRules.MusicSwitch sw = PhantomPartyCommandRules.musicSwitch(message);
			check((sw != null) && sw.on(), "music back on: " + message);
		}
		for (String message : List.of("songs pls", "dance", "dance of fire pls", "mage dance", "using my skills", "stop", "hold fire"))
		{
			check(PhantomPartyCommandRules.musicSwitch(message) == null, "not a music switch: " + message);
		}
		for (String message : List.of("no sleep", "stop sleeping", "don't sleep the adds", "dont root", "cc off", "sleep off", "no crowd control"))
		{
			check(PhantomPartyCommandRules.sleepSwitch(message) == Boolean.FALSE, "sleep off: " + message);
			check(PhantomPartyCommandRules.classify(message) == Order.NONE, "switching sleep off does not stop the fight: " + message);
		}
		for (String message : List.of("sleep on", "roots back on", "resume cc", "start sleeping"))
		{
			check(PhantomPartyCommandRules.sleepSwitch(message) == Boolean.TRUE, "sleep back on: " + message);
		}
		for (String message : List.of("stop", "hold fire", "sit", "rest up", "attack", "no songs"))
		{
			check(PhantomPartyCommandRules.sleepSwitch(message) == null, "not a sleep switch: " + message);
		}
		check(PhantomPartyCommandRules.classify("stop") == Order.STOP, "a bare stop still stops the fight");
		check(PhantomPartyCommandRules.autoSingerSet(2, 0) == PhantomPartyCommandRules.MusicSet.MAGE, "all caster party gets mage songs");
		check(PhantomPartyCommandRules.autoSingerSet(0, 3) == PhantomPartyCommandRules.MusicSet.FIGHTER, "all fighter party gets fighter songs");
		check(PhantomPartyCommandRules.autoSingerSet(1, 2) == PhantomPartyCommandRules.MusicSet.AUTO, "mixed party gets the full list");

		final RescueHold hold = new RescueHold();
		final Set<Integer> fighting = new HashSet<>(Set.of(17));
		hold.block(List.of(17));
		check(hold.blocked(fighting::contains), "Hold Fire prevents rescue while the captured boss encounter is active");
		fighting.clear();
		check(!hold.blocked(fighting::contains), "a reset boss ends the block even when it remains selected");
		fighting.add(17);
		check(!hold.blocked(fighting::contains), "the same boss's later encounter does not inherit an expired hold");
		hold.block(List.of(17));
		fighting.clear();
		fighting.add(29);
		check(!hold.blocked(fighting::contains), "switching directly to another boss fight cannot retain the previous encounter's hold");
		hold.block(List.of(17));
		fighting.clear();
		check(!hold.blocked(fighting::contains), "a new idle boss target cannot keep an ended encounter blocked");
		hold.block(List.of(17, 18));
		fighting.add(18);
		check(hold.blocked(fighting::contains), "a captured live add keeps the held encounter active after the boss dies");
		fighting.clear();
		check(!hold.blocked(fighting::contains), "the hold ends after the captured boss and adds finish or disappear");
		hold.block(List.of(29));
		fighting.add(29);
		hold.clear();
		check(!hold.blocked(fighting::contains), "a positive attack order explicitly releases an active hold");
		hold.block(List.of());
		check(!hold.blocked(fighting::contains), "Hold Fire with no active encounter cannot block a later unrelated encounter");
		System.out.println("PhantomPartyCommandRulesTest: " + checks + " checks passed");
	}
}
