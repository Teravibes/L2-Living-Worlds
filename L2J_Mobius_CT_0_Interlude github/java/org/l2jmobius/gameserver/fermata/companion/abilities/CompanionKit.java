package org.l2jmobius.gameserver.fermata.companion.abilities;

import java.util.List;
import java.util.function.ToIntFunction;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Summon;

/**
 * Identifiers of the 33 family kits: family {@code f} has the actives {@code 9310 + 3f} and
 * {@code 9311 + 3f} and the passive {@code 9312 + 3f}, in the order of the families in {@code families.xml}.
 * <p>
 * A companion's family comes from {@link CompanionHooks#familyOf}: the core's {@code CapturedBeast} record (an instanceof and a field read, so
 * combat listeners can ask it per hit). Every other creature has none.
 */
public final class CompanionKit
{
	public static final int FIRST_ID = 9310;
	public static final int FAMILY_COUNT = 33;
	public static final int LAST_ID = FIRST_ID + 3 * FAMILY_COUNT - 1;

	public static final int ANTELOPE = 0;
	public static final int BANDERSNATCH = 1;
	public static final int BEAR = 2;
	public static final int BOAR = 3;
	public static final int BUFFALO = 4;
	public static final int ELPY = 5;
	public static final int GRENDEL = 6;
	public static final int KELTIR = 7;
	public static final int KOOKABURRA = 8;
	public static final int TIGER = 9;
	public static final int WOLF = 10;
	public static final int BASILISK = 11;
	public static final int BAT = 12;
	public static final int CROCODILE = 13;
	public static final int CROKIAN = 14;
	public static final int GARGOYLE = 15;
	public static final int GORGON = 16;
	public static final int HARPY = 17;
	public static final int HEADBUTTER = 18;
	public static final int LIGHT_BRINGER = 19;
	public static final int PROWLER = 20;
	public static final int PTEROSAUR = 21;
	public static final int RAPTOR = 22;
	public static final int RUNNER = 23;
	public static final int SERPENT = 24;
	public static final int SHARK = 25;
	public static final int SWAMP_BLADE = 26;
	public static final int SWAMP_MYSTIC = 27;
	public static final int TOAD = 28;
	public static final int TROLL = 29;
	public static final int TYRANNOSAURUS = 30;
	public static final int TYRANT = 31;
	public static final int WILD_STRIDER = 32;

	/** The family names, in family order (the {@code ###} headings of the kits document). */
	public static final List<String> FAMILY_NAMES = List.of("Antelope", "Bandersnatches", "Bears", "Boars and hogs", "Buffalo", "Elpies", "Grendels", "Keltirs and foxes", "Kookaburras", "Tigers and pantheras", "Wolves and hounds", "Basilisks", "Bats", "Crocodiles", "Crokians", "Gargoyles", "Gorgons", "Harpies and griffon", "Headbutters", "Light Bringer", "Prowlers", "Pterosaur", "Raptors", "Runners", "Serpents", "Shark", "Swamp blades", "Swamp mystics", "Toads", "Trolls and formors", "Tyrannosaurus", "Tyrants and minotaur", "Wild striders");

	private static final ToIntFunction<Creature> SEAM = creature -> (creature instanceof Summon summon) ? CompanionHooks.familyOf(summon) : -1;

	private static volatile ToIntFunction<Creature> _resolver = SEAM;

	private CompanionKit()
	{
	}

	public static int first(int family)
	{
		return FIRST_ID + 3 * family;
	}

	public static int second(int family)
	{
		return FIRST_ID + 3 * family + 1;
	}

	public static int passive(int family)
	{
		return FIRST_ID + 3 * family + 2;
	}

	public static boolean isFamily(int family)
	{
		return family >= 0 && family < FAMILY_COUNT;
	}

	/**
	 * @param skillId : A skill id.
	 * @return True for one of the 99 family skills (9310-9408).
	 */
	public static boolean isAbility(int skillId)
	{
		return skillId >= FIRST_ID && skillId <= LAST_ID;
	}

	public static boolean isActive(int skillId)
	{
		return isAbility(skillId) && (skillId - FIRST_ID) % 3 != 2;
	}

	public static boolean isPassive(int skillId)
	{
		return isAbility(skillId) && (skillId - FIRST_ID) % 3 == 2;
	}

	/**
	 * @param skillId : A family skill id.
	 * @return Its family, or -1.
	 */
	public static int familyOfSkill(int skillId)
	{
		return isAbility(skillId) ? (skillId - FIRST_ID) / 3 : -1;
	}

	/**
	 * @param creature : Any creature.
	 * @return The family of a companion, or -1 for everything else.
	 */
	public static int familyOf(Creature creature)
	{
		return (creature == null) ? -1 : _resolver.applyAsInt(creature);
	}

	/**
	 * @param creature : Any creature.
	 * @param family : A family.
	 * @return True if the creature is a companion of that family.
	 */
	public static boolean is(Creature creature, int family)
	{
		return creature != null && familyOf(creature) == family;
	}

	/**
	 * Tests resolve families of bare bodies through this; production resolves companions through {@link CompanionHooks#familyOf}.
	 * @param resolver : The resolver, or null for the production lookup.
	 */
	static void setResolverForTests(ToIntFunction<Creature> resolver)
	{
		_resolver = (resolver == null) ? SEAM : resolver;
	}
}
