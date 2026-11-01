package org.l2jmobius.gameserver.fermata.companion;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.l2jmobius.commons.util.IXmlReader;
import org.w3c.dom.Document;
import org.w3c.dom.NamedNodeMap;

/**
 * The 33 companion families and their members, from {@code data/fermata/companions/families.xml}. Read once at start; every lookup afterwards is a map read.
 */
public final class CompanionFamilies implements IXmlReader
{
	private static final org.l2jmobius.gameserver.fermata.companion.CompanionLog LOGGER = new org.l2jmobius.gameserver.fermata.companion.CompanionLog(CompanionFamilies.class.getName());
	
	public static final String DEFAULT_PATH = "./data/fermata/companions/families.xml";

	/** Family id of the shark, the only water-bound family. */
	public static final int SHARK_FAMILY = 25;

	/** Default foods (Golden Spice, Crystal Spice) when a family names none. */
	public static final int DEFAULT_FOOD1 = 6643;
	public static final int DEFAULT_FOOD2 = 6644;

	public enum Locomotion
	{
		GROUND,
		HOVER,
		SWIM
	}

	/**
	 * One family skill row.
	 * @param id : The skill id (9310 + 3f, 9311 + 3f, 9312 + 3f).
	 * @param passive : True for the passive.
	 * @param name : The display name.
	 * @param visual : The wild skill whose effect the client reuses (0 for passives).
	 */
	public record FamilySkill(int id, boolean passive, String name, int visual)
	{
	}

	/**
	 * One covered wild template.
	 * @param wildNpcId : The wild template id (also the appearance the client renders).
	 * @param companionNpcId : The {@code CapturedBeast} template 60000 + i.
	 * @param tameable : True for {@code status="tameable"}; profile-only members are never tameable.
	 * @param familyId : The family id.
	 */
	public record Member(int wildNpcId, int companionNpcId, boolean tameable, int familyId)
	{
	}

	/**
	 * One family.
	 */
	public static final class Family
	{
		private final int _id;
		private final String _name;
		private final String _race;
		private final String _role;
		private final Locomotion _locomotion;
		private final boolean _waterBound;
		private final int _food1;
		private final int _food2;
		private final List<FamilySkill> _skills = new ArrayList<>(3);
		private final List<Member> _members = new ArrayList<>();

		Family(int id, String name, String race, String role, Locomotion locomotion, boolean waterBound, int food1, int food2)
		{
			_id = id;
			_name = name;
			_race = race;
			_role = role;
			_locomotion = locomotion;
			_waterBound = waterBound;
			_food1 = food1;
			_food2 = food2;
		}

		public int getId()
		{
			return _id;
		}

		public String getName()
		{
			return _name;
		}

		public String getRace()
		{
			return _race;
		}

		public String getRole()
		{
			return _role;
		}

		public Locomotion getLocomotion()
		{
			return _locomotion;
		}

		/**
		 * @return True when the family only exists in water ({@code habitat="water"}: the shark).
		 */
		public boolean isWaterBound()
		{
			return _waterBound;
		}

		public int getFood1()
		{
			return _food1;
		}

		public int getFood2()
		{
			return _food2;
		}

		/**
		 * @param itemId : An item id.
		 * @return True when it is one of this family's foods.
		 */
		public boolean isFood(int itemId)
		{
			return itemId > 0 && (itemId == _food1 || itemId == _food2);
		}

		public List<FamilySkill> getSkills()
		{
			return Collections.unmodifiableList(_skills);
		}

		public List<Member> getMembers()
		{
			return Collections.unmodifiableList(_members);
		}

		/**
		 * @return The active skill ids, in file order.
		 */
		public int[] getActiveSkillIds()
		{
			return _skills.stream().filter(s -> !s.passive()).mapToInt(FamilySkill::id).toArray();
		}

		/**
		 * @return The passive skill id, or 0.
		 */
		public int getPassiveSkillId()
		{
			return _skills.stream().filter(FamilySkill::passive).mapToInt(FamilySkill::id).findFirst().orElse(0);
		}
	}

	private final Map<Integer, Family> _families = new HashMap<>();
	private final Map<Integer, Member> _byWild = new HashMap<>();
	private final Map<Integer, Member> _byCompanion = new HashMap<>();

	/**
	 * An empty table; call {@link #load()} or {@link #load(Path)}.
	 */
	public CompanionFamilies()
	{
	}

	@Override
	public void load()
	{
		load(new File(DEFAULT_PATH));
		LOGGER.info("Loaded {} companion families with {} members.", _families.size(), _byWild.size());
	}

	/**
	 * Replace the table with one file's content.
	 * @param path : A families.xml file.
	 */
	public void load(File path)
	{
		_families.clear();
		_byWild.clear();
		_byCompanion.clear();
		try
		{
			parseFile(path);
		}
		catch (RuntimeException e)
		{
			// A malformed file disables taming (nothing is tameable) instead of stopping the server.
			LOGGER.error("Couldn't load companion families from {}.", e, path);
			_families.clear();
			_byWild.clear();
			_byCompanion.clear();
		}
	}

	@Override
	public void parseDocument(Document doc, File path)
	{
		forEach(doc, "list", listNode -> forEach(listNode, "family", familyNode ->
		{
			final NamedNodeMap attrs = familyNode.getAttributes();
			final int id = parseInteger(attrs, "id");
			final String locomotion = parseString(attrs, "locomotion", "ground");
			final Family family = new Family(id, parseString(attrs, "name", "Family " + id), parseString(attrs, "race", ""), parseString(attrs, "role", ""), parseLocomotion(locomotion), "water".equalsIgnoreCase(parseString(attrs, "habitat", "any")), parseInteger(attrs, "food1", DEFAULT_FOOD1), parseInteger(attrs, "food2", DEFAULT_FOOD2));

			forEach(familyNode, "skill", skillNode ->
			{
				final NamedNodeMap skillAttrs = skillNode.getAttributes();
				family._skills.add(new FamilySkill(parseInteger(skillAttrs, "id"), "passive".equalsIgnoreCase(parseString(skillAttrs, "kind", "active")), parseString(skillAttrs, "name", ""), parseInteger(skillAttrs, "visual", 0)));
			});

			forEach(familyNode, "member", memberNode ->
			{
				final NamedNodeMap memberAttrs = memberNode.getAttributes();
				final Member member = new Member(parseInteger(memberAttrs, "wild"), parseInteger(memberAttrs, "companion"), "tameable".equalsIgnoreCase(parseString(memberAttrs, "status", "")), id);
				family._members.add(member);
				if (_byWild.putIfAbsent(member.wildNpcId(), member) != null)
				{
					LOGGER.warn("Companion families: wild template {} is listed twice.", member.wildNpcId());
				}
				_byCompanion.putIfAbsent(member.companionNpcId(), member);
			});

			if (_families.put(id, family) != null)
			{
				LOGGER.warn("Companion families: family {} is defined twice.", id);
			}
		}));
	}

	private static Locomotion parseLocomotion(String value)
	{
		try
		{
			return Locomotion.valueOf(value.toUpperCase(Locale.ROOT));
		}
		catch (IllegalArgumentException e)
		{
			return Locomotion.GROUND;
		}
	}

	/**
	 * @param familyId : A family id.
	 * @return The family, or null.
	 */
	public Family getFamily(int familyId)
	{
		return _families.get(familyId);
	}

	public Collection<Family> getFamilies()
	{
		return Collections.unmodifiableCollection(_families.values());
	}

	/**
	 * @param wildNpcId : A wild template id.
	 * @return Its member row (tameable or profile-only), or null when no family covers it.
	 */
	public Member getByWild(int wildNpcId)
	{
		return _byWild.get(wildNpcId);
	}

	/**
	 * @param companionNpcId : A companion template id (60000 + i).
	 * @return Its member row, or null.
	 */
	public Member getByCompanion(int companionNpcId)
	{
		return _byCompanion.get(companionNpcId);
	}

	public int size()
	{
		return _families.size();
	}

	public int memberCount()
	{
		return _byWild.size();
	}
}
