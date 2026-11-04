package org.l2jmobius.gameserver.fermata.companion.abilities;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.model.actor.Attackable;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.fermata.companion.hooks.CompanionCastRules;

/**
 * Who a companion ability lands on. The XML {@code target} is the ordinary one the summon AI casts with ({@code ONE} for an enemy, {@code SELF} for
 * the companion and its areas, {@code OWNER_PET} for the owner); {@code cmpShape} says what the footprint really is, and this class resolves it
 * when the cast launches, so the launch packet, aggro, PvP flags and quest events all see exactly the creatures the ability affects.
 * <p>
 * Shapes: {@code one} (the selected enemy), {@code ally} (the selected ally when it is the companion, its owner or a member of the owner's
 * party, otherwise the owner), {@code self}, {@code owner}, {@code ownerAndSelf}, {@code allies} (the companion, its owner and the
 * owner's party within {@code cmpRadius}), {@code aura} (enemies within {@code cmpRadius} of the companion), {@code area} (the selected enemy and
 * enemies within {@code cmpRadius} of it), {@code cone} (the selected enemy and enemies in a {@code cmpConeDeg} arc of {@code cmpRadius} in front of
 * the companion, facing the selected enemy) and {@code line} (the selected enemy and enemies up to {@code cmpLineLength} behind it, within
 * {@code cmpLineWidth}). Areas hit at most {@code cmpMaxTargets} creatures (never more than five), the selected enemy first, then the closest.
 * {@code cmpMonstersOnly} keeps players out (taunts); {@code cmpFilter=attackingOwner} keeps only monsters fighting the owner or the party.
 */
public final class CompanionTargets
{
	/** The footprint of an ability. */
	public enum Shape
	{
		ONE,
		ALLY,
		SELF,
		OWNER,
		OWNER_AND_SELF,
		ALLIES,
		AURA,
		AREA,
		CONE,
		LINE;

		/**
		 * @param name : The XML value.
		 * @return The shape; {@code ONE} for an unknown value.
		 */
		public static Shape of(String name)
		{
			if (name == null)
			{
				return ONE;
			}

			return switch (name)
			{
				case "ally" -> ALLY;
				case "self" -> SELF;
				case "owner" -> OWNER;
				case "ownerAndSelf" -> OWNER_AND_SELF;
				case "allies" -> ALLIES;
				case "aura" -> AURA;
				case "area" -> AREA;
				case "cone" -> CONE;
				case "line" -> LINE;
				default -> ONE;
			};
		}

		/**
		 * @return True if the ability needs a selected enemy.
		 */
		public boolean needsEnemy()
		{
			return this == ONE || this == AREA || this == CONE || this == LINE;
		}

		/**
		 * @return True for a footprint around or beyond the selected enemy or the companion that may hold several enemies.
		 */
		public boolean isArea()
		{
			return this == AURA || this == AREA || this == CONE || this == LINE;
		}
	}

	private static final Creature[] NONE = new Creature[0];

	private CompanionTargets()
	{
	}

	/**
	 * @param t : An ability's numbers.
	 * @return Its shape.
	 */
	public static Shape shape(StatSet t)
	{
		return Shape.of(t.getString("cmpShape", "one"));
	}

	/**
	 * @param t : An ability's numbers.
	 * @return Its cap: {@code cmpMaxTargets}, never above five.
	 */
	public static int cap(StatSet t)
	{
		return Math.clamp(t.getInt("cmpMaxTargets", CompanionRules.AREA_CAP), 1, CompanionRules.AREA_CAP);
	}

	/**
	 * Resolve an ability's creatures when its cast launches.
	 * @param companion : The companion.
	 * @param main : The cast's target (an enemy, the owner or the companion).
	 * @param skill : The ability.
	 * @return The creatures, main target first.
	 */
	static Creature[] resolve(Summon companion, Creature main, Skill skill)
	{
		final StatSet t = CompanionTuning.of(skill.getId());
		final Player owner = companion.getOwner();
		final Shape shape = shape(t);
		switch (shape)
		{
			case SELF:
				return new Creature[]
				{
					companion
				};

			case OWNER:
				return (isPresent(owner)) ? new Creature[]
				{
					owner
				} : NONE;

			case OWNER_AND_SELF:
			{
				final double reach = t.getDouble("cmpRadius", 900);
				return (isPresent(owner) && companion.isInsideRadius3D(owner, (int) reach)) ? new Creature[]
				{
					owner,
					companion
				} : new Creature[]
				{
					companion
				};
			}

			case ALLIES:
				return allies(companion, owner, t.getDouble("cmpRadius", 400), cap(t)).toArray(NONE);

			case ALLY:
			{
				final Creature ally = isAlly(companion, main) ? main : owner;
				return isPresent(ally) ? new Creature[]
				{
					ally
				} : NONE;
			}

			default:
				break;
		}

		// Enemy footprints.
		final boolean mainValid = main != null && main != companion && main != owner && !main.isDead() && CompanionCastRules.isMainTargetEligible(companion, main);
		if (shape == Shape.ONE)
			return mainValid ? new Creature[]
			{
				main
			} : NONE;

		if (shape.needsEnemy() && !mainValid)
		{
			return NONE;
		}

		final double radius = t.getDouble("cmpRadius", 150);
		final boolean monstersOnly = t.getBoolean("cmpMonstersOnly", false);
		final boolean attackingOwner = "attackingOwner".equals(t.getString("cmpFilter", ""));
		final int cap = Math.min(cap(t), t.getInt("cmpMaxTargets", CompanionRules.AREA_CAP));

		final double cx = (shape == Shape.AREA) ? main.getX() : companion.getX();
		final double cy = (shape == Shape.AREA) ? main.getY() : companion.getY();
		final double extend = t.getDouble("cmpLineLength", 150);
		final int bound = (int) (Math.hypot(cx - companion.getX(), cy - companion.getY()) + radius + extend + 200);

		final Map<Integer, Creature> byId = new HashMap<>();
		final List<CompanionGeometry.Spot> spots = new ArrayList<>();
		if (mainValid)
		{
			byId.put(main.getObjectId(), main);
			spots.add(spot(main));
		}

		for (Creature creature : World.getInstance().getVisibleObjectsInRange(companion, Creature.class, bound))
		{
			if (creature == main || !isEnemy(companion, creature) || (monstersOnly && !(creature instanceof Attackable)))
			{
				continue;
			}

			if (attackingOwner && !isFightingOwner(creature, owner))
			{
				continue;
			}

			if (!GeoEngine.getInstance().canSeeTarget(companion, creature))
			{
				continue;
			}

			byId.put(creature.getObjectId(), creature);
			spots.add(spot(creature));
		}

		final Predicate<CompanionGeometry.Spot> inside = switch (shape)
		{
			case AURA -> spot -> CompanionGeometry.inCircle(companion.getX(), companion.getY(), radius, spot);
			case AREA -> spot -> CompanionGeometry.inCircle(main.getX(), main.getY(), radius, spot);
			case CONE ->
			{
				final double half = t.getDouble("cmpConeDeg", 120) / 2;
				final double dx = main.getX() - companion.getX();
				final double dy = main.getY() - companion.getY();
				yield spot -> spot.id() == main.getObjectId() || CompanionGeometry.inCone(companion.getX(), companion.getY(), dx, dy, radius, half, spot);
			}
			case LINE ->
			{
				final double width = t.getDouble("cmpLineWidth", 40);
				yield spot -> spot.id() == main.getObjectId() || CompanionGeometry.behindInLine(companion.getX(), companion.getY(), main.getX(), main.getY(), extend, width, spot);
			}
			default -> spot -> false;
		};

		final int mainId = mainValid ? main.getObjectId() : 0;
		final List<Integer> picked = CompanionGeometry.pick(spots, inside, cx, cy, mainId, cap);
		final Creature[] out = new Creature[picked.size()];
		for (int i = 0; i < out.length; i++)
		{
			out[i] = byId.get(picked.get(i));
		}

		return out;
	}

	/**
	 * Enemies around the companion now (a pulse of a lasting aura).
	 * @param companion : The companion.
	 * @param reach : The aura's radius.
	 * @param cap : The most enemies.
	 * @param monstersOnly : True to leave players out.
	 * @return The closest enemies in the aura, at most {@code cap}.
	 */
	static List<Creature> enemiesAround(Summon companion, double reach, int cap, boolean monstersOnly)
	{
		final Map<Integer, Creature> byId = new HashMap<>();
		final List<CompanionGeometry.Spot> spots = new ArrayList<>();
		for (Creature creature : World.getInstance().getVisibleObjectsInRange(companion, Creature.class, (int) reach + 200))
		{
			if (!isEnemy(companion, creature) || (monstersOnly && !(creature instanceof Attackable)) || !GeoEngine.getInstance().canSeeTarget(companion, creature))
			{
				continue;
			}

			byId.put(creature.getObjectId(), creature);
			spots.add(spot(creature));
		}

		final List<Creature> out = new ArrayList<>();
		for (int id : CompanionGeometry.pick(spots, spot -> CompanionGeometry.inCircle(companion.getX(), companion.getY(), reach, spot), companion.getX(), companion.getY(), 0, Math.min(cap, CompanionRules.AREA_CAP)))
		{
			out.add(byId.get(id));
		}

		return out;
	}

	/**
	 * @param companion : The companion.
	 * @param owner : Its owner.
	 * @param reach : How far allies count.
	 * @param cap : The most allies.
	 * @return The companion, its owner and the owner's party members within reach, closest first after the companion and owner.
	 */
	static List<Creature> allies(Summon companion, Player owner, double reach, int cap)
	{
		final List<Creature> out = new ArrayList<>();
		out.add(companion);
		if (isPresent(owner) && companion.isInsideRadius3D(owner, (int) reach))
		{
			out.add(owner);
		}

		final Party party = (owner == null) ? null : owner.getParty();
		if (party != null)
		{
			final List<Player> members = new ArrayList<>();
			for (Player member : party.getMembers())
			{
				if (member != owner && isPresent(member) && companion.isInsideRadius3D(member, (int) reach))
				{
					members.add(member);
				}
			}
			members.sort((a, b) -> Double.compare(companion.calculateDistance2D(a), companion.calculateDistance2D(b)));
			for (Player member : members)
			{
				if (out.size() >= cap)
				{
					break;
				}

				out.add(member);
			}
		}
		return out;
	}

	/**
	 * @param companion : The companion.
	 * @param creature : A creature near it.
	 * @return True if an area ability of the companion may strike it (the attackability every area skill uses, plus peace zones).
	 */
	static boolean isEnemy(Summon companion, Creature creature)
	{
		return CompanionCastRules.isFootprintEligible(companion, creature);
	}

	/**
	 * @param companion : The companion.
	 * @param creature : A creature, may be null.
	 * @return True for the companion, its owner or a member of the owner's party.
	 */
	static boolean isAlly(Summon companion, Creature creature)
	{
		if (creature == null)
		{
			return false;
		}

		if (creature == companion || creature == companion.getOwner())
		{
			return true;
		}

		final Player owner = companion.getOwner();
		final Party party = (owner == null) ? null : owner.getParty();
		return creature instanceof Player player && party != null && party.getMembers().contains(player);
	}

	/**
	 * @param creature : A creature.
	 * @param owner : The companion's owner.
	 * @return True if it is a monster whose target is the owner or a member of the owner's party.
	 */
	static boolean isFightingOwner(Creature creature, Player owner)
	{
		if (!(creature instanceof Attackable) || owner == null)
		{
			return false;
		}

		final Creature target = (creature.getTarget() instanceof Creature selected) ? selected : null;
		if (target == null)
		{
			return false;
		}

		final Player player = target.asPlayer();
		if (player == null)
		{
			return false;
		}

		if (player == owner)
		{
			return true;
		}

		final Party party = owner.getParty();
		return party != null && party.getMembers().contains(player);
	}

	static boolean isPresent(Creature creature)
	{
		return creature != null && creature.isSpawned() && !creature.isDead() && !creature.isTeleporting();
	}

	static CompanionGeometry.Spot spot(Creature creature)
	{
		return new CompanionGeometry.Spot(creature.getObjectId(), creature.getX(), creature.getY(), creature.getTemplate().getCollisionRadius());
	}
}
