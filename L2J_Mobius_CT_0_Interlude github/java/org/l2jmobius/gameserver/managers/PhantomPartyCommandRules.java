package org.l2jmobius.gameserver.managers;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Command precedence and encounter-scoped raid rescue holds, without native actor dependencies. */
public final class PhantomPartyCommandRules
{
	public enum Order
	{
		NONE, STOP, HOLD_FIRE, TANK_ATTACK, ALL_ATTACK, ENGAGE, FREE_HUNT, FOCUS_BOSS, ASSIST
	}

	private static final Map<Order, List<String>> ALIASES = Map.of(
		Order.TANK_ATTACK, List.of("tank attack", "tank pull", "tank go", "tank engage", "tank initiate", "tank in", "pull it", "pull the boss", "pull boss", "initiate"),
		Order.ALL_ATTACK, List.of("all attack", "everyone attack", "all in", "open fire", "engage all", "attack the raid", "everyone in", "burn it"),
		Order.ENGAGE, List.of("engage", "attack it", "attack this", "kill it"),
		Order.FREE_HUNT, List.of("attack freely", "free hunt", "go wild", "ffa", "hunt freely", "do your own", "attack anything"),
		// Checked before ASSIST, whose "focus" would take these lines otherwise (FPC-608).
		Order.FOCUS_BOSS, List.of("focus boss", "focus the boss", "focus rb", "focus the rb", "focus raid", "focus the raid", "boss only", "only the boss", "only boss", "ignore adds", "ignore the adds", "ignore minions", "ignore the minions", "all on boss", "all on the boss", "everyone on boss", "everyone on the boss", "kill the boss first", "boss first"),
		Order.ASSIST, List.of("assist", "focus", "help me", "on my target", "kill my target", "attack my"),
		Order.HOLD_FIRE, List.of("hold fire", "hold dps", "wait for tank", "fall back", "stop dps", "back off"));
	private static final Map<Order, Pattern> MATCHERS = ALIASES.entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> pattern(entry.getValue())));
	private static final Pattern NEGATED_ATTACK = negatedAttackPattern();
	private static final Pattern DISENGAGE = Pattern.compile("\\bdisengage\\b");
	private static final Pattern STOP = Pattern.compile("\\bstop\\b");
	private static final Pattern SPECIAL_STOP = pattern(List.of("stop recharge", "stop charging", "stop the recharge", "stop mp", "stop pull", "stop pulling", "stop fetching"));

	private PhantomPartyCommandRules()
	{
	}

	private static String alternatives(Collection<String> aliases)
	{
		return String.join("|", aliases.stream().map(alias -> Pattern.quote(alias).replace(" ", "\\E\\s+\\Q")).toList());
	}

	private static Pattern pattern(Collection<String> aliases)
	{
		return Pattern.compile("\\b(?:" + alternatives(aliases) + ")\\b");
	}

	private static Pattern negatedAttackPattern()
	{
		final List<String> attacks = new ArrayList<>(List.of("attack", "kill", "pull", "engage", "initiate", "hunt"));
		ALIASES.forEach((order, aliases) ->
		{
			if (order != Order.HOLD_FIRE)
			{
				attacks.addAll(aliases);
			}
		});
		return Pattern.compile("\\b(?:don't|dont|do\\s+not|not|no|never)\\s+(?:please\\s+)?(?:" + alternatives(attacks) + ")\\b");
	}

	/** Which songs and dances the party's singers and dancers run (FPC-609): picked by the party's makeup, or set by the leader. */
	public enum MusicSet
	{
		AUTO, MAGE, FIGHTER
	}

	private static final String MUSIC_WORDS = "(?:dances?|songs?|music|sets?)";
	private static final Pattern MUSIC_MAGE = Pattern.compile("\\b(?:mage|mages|caster|casters|nuker|nukers|magic)\\s+" + MUSIC_WORDS + "\\b|\\b" + MUSIC_WORDS + "\\s+for\\s+(?:the\\s+)?(?:mage|mages|casters?|nukers?)\\b");
	private static final Pattern MUSIC_FIGHTER = Pattern.compile("\\b(?:fighter|fighters|melee|physical|dd)\\s+" + MUSIC_WORDS + "\\b|\\b" + MUSIC_WORDS + "\\s+for\\s+(?:the\\s+)?(?:fighters?|melee|dds?)\\b");
	private static final Pattern MUSIC_AUTO = Pattern.compile("\\b(?:auto|normal|default|usual)\\s+" + MUSIC_WORDS + "\\b");

	/**
	 * @param message a party chat line or whisper
	 * @return the song and dance set the line asks for ("mage dance", "fighter songs", "songs for mages", "normal dances"),
	 *         or null when it asks for none
	 */
	public static MusicSet musicSet(String message)
	{
		final String text = message.toLowerCase(Locale.ROOT);
		if (MUSIC_MAGE.matcher(text).find())
		{
			return MusicSet.MAGE;
		}
		if (MUSIC_FIGHTER.matcher(text).find())
		{
			return MusicSet.FIGHTER;
		}
		if (MUSIC_AUTO.matcher(text).find())
		{
			return MusicSet.AUTO;
		}
		return null;
	}

	/**
	 * The singer's own set when the leader picked none (FPC-615): an all caster party gets the mage songs, an all fighter
	 * party the fighter songs, and a mixed party the full list ({@link MusicSet#AUTO}). Singers and dancers do not count.
	 */
	public static MusicSet autoSingerSet(int casters, int fighters)
	{
		if ((casters > 0) && (fighters == 0))
		{
			return MusicSet.MAGE;
		}
		if ((fighters > 0) && (casters == 0))
		{
			return MusicSet.FIGHTER;
		}
		return MusicSet.AUTO;
	}

	/** The leader's fight music switch (FPC-615): which kind it names and whether it turns it on or off. */
	public record MusicSwitch(boolean on, boolean songs, boolean dances)
	{
	}

	private static final String MUSIC_KIND = "(songs?|singing|sing|dances?|dancing|music)";
	private static final Pattern MUSIC_OFF = Pattern.compile("\\b(?:no|stop|stop\\s+the|without|don't|dont|do\\s+not)\\s+" + MUSIC_KIND + "\\b|\\b" + MUSIC_KIND + "\\s+off\\b");
	private static final Pattern MUSIC_ON = Pattern.compile("\\b" + MUSIC_KIND + "\\s+(?:back\\s+)?on\\b|\\b(?:resume|start)\\s+" + MUSIC_KIND + "\\b");

	/**
	 * @param message a party chat line or whisper
	 * @return the switch the line asks for ("no songs", "stop dancing", "music off", "songs on", "resume dances"), or
	 *         null when it asks for none
	 */
	public static MusicSwitch musicSwitch(String message)
	{
		final String text = message.toLowerCase(Locale.ROOT).replace('\u2019', '\'');
		Matcher m = MUSIC_OFF.matcher(text);
		boolean on = false;
		if (!m.find())
		{
			m = MUSIC_ON.matcher(text);
			if (!m.find())
			{
				return null;
			}
			on = true;
		}
		final String kind = (m.group(1) != null) ? m.group(1) : m.group(2);
		final boolean both = kind.equals("music");
		return new MusicSwitch(on, both || kind.startsWith("s"), both || kind.startsWith("d"));
	}

	private static final String CONTROL_KIND = "(sleeps?|sleeping|roots?|rooting|cc|crowd\\s+control)";
	private static final Pattern CONTROL_OFF = Pattern.compile("\\b(?:no|stop|stop\\s+the|without|don't|dont|do\\s+not)\\s+" + CONTROL_KIND + "\\b|\\b" + CONTROL_KIND + "\\s+off\\b");
	private static final Pattern CONTROL_ON = Pattern.compile("\\b" + CONTROL_KIND + "\\s+(?:back\\s+)?on\\b|\\b(?:resume|start)\\s+" + CONTROL_KIND + "\\b");

	/**
	 * The sleep and root switch (FPC-872): "no sleep", "stop rooting", "cc off" stop the party's casters from sleeping or
	 * rooting mobs on their own; "sleep on", "roots back on", "resume cc" let them again.
	 * @param message a party chat line or whisper
	 * @return {@code TRUE} to allow sleep and root again, {@code FALSE} to stop them, or null when the line asks for neither
	 */
	public static Boolean sleepSwitch(String message)
	{
		final String text = message.toLowerCase(Locale.ROOT).replace('\u2019', '\'');
		if (CONTROL_OFF.matcher(text).find())
		{
			return Boolean.FALSE;
		}
		if (CONTROL_ON.matcher(text).find())
		{
			return Boolean.TRUE;
		}
		return null;
	}

	/** A negative combat instruction wins even when the line also requests follow, assist or another mode. */
	public static Order classify(String message)
	{
		final String text = message.toLowerCase(Locale.ROOT).replace('\u2019', '\'');
		if (musicSwitch(text) != null)
		{
			return Order.NONE; // "stop singing" / "no dances" switch the music off, they do not stop the fight (FPC-615)
		}
		if (sleepSwitch(text) != null)
		{
			return Order.NONE; // "stop sleeping mobs" / "no roots" switch crowd control off, they do not stop the fight (FPC-872)
		}
		if (DISENGAGE.matcher(text).find() || NEGATED_ATTACK.matcher(text).find())
		{
			return Order.STOP;
		}
		if (MATCHERS.get(Order.HOLD_FIRE).matcher(text).find())
		{
			return Order.HOLD_FIRE;
		}
		// Keep recharge, cubic and camp-puller stop requests with their existing specialized handlers.
		if (STOP.matcher(text).find() && !SPECIAL_STOP.matcher(text).find() && !text.contains("cubic"))
		{
			return Order.STOP;
		}
		for (Order order : List.of(Order.TANK_ATTACK, Order.ALL_ATTACK, Order.ENGAGE, Order.FREE_HUNT, Order.FOCUS_BOSS, Order.ASSIST))
		{
			if (MATCHERS.get(order).matcher(text).find())
			{
				return order;
			}
		}
		return Order.NONE;
	}

	/** Hold Fire belongs to captured active encounters, never to whichever raid is currently selected. */
	public static final class RescueHold
	{
		private final Set<Integer> _encounters = new HashSet<>();

		public synchronized void block(Collection<Integer> encounterIds)
		{
			_encounters.clear();
			_encounters.addAll(encounterIds);
		}

		public synchronized boolean blocked(IntPredicate encounterActive)
		{
			_encounters.removeIf(id -> !encounterActive.test(id));
			return !_encounters.isEmpty();
		}

		public synchronized void clear()
		{
			_encounters.clear();
		}
	}
}
