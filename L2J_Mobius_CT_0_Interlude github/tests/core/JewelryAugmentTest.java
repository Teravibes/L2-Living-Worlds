package org.l2jmobius.gameserver.model.options;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.List;

import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.xml.OptionData;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.item.Armor;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.skill.EffectScope;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.modules.ModuleResourceRegistry;
import org.l2jmobius.gameserver.modules.ModuleResourceType;
import org.l2jmobius.gameserver.network.clientpackets.AbstractRefinePacket;

/**
 * Jewelry augmenting: allowed and refused pairs, the roll check, options from a module folder, two jewels with the same option.<br>
 * Needs the core and its libs; run it in an EMPTY directory with the game datapack folder as its argument (it writes a small data/ tree there). No server, no database.
 */
public class JewelryAugmentTest
{
	private static final int JEWEL_STONE = 12754; // level 46
	private static final int JEWEL_STONE_76 = 12763;
	private static final int WEAPON_STONE = 8723; // level 46
	private static int _checks = 0;
	
	public static void main(String[] args) throws Exception
	{
		PlayerConfig.AUGMENTATION_BLACKLIST = new int[]
		{
			6656
		};
		options();
		ServerConfig.DATAPACK_ROOT = new File(args[0]); // building a Skill loads the stat bonus table
		pairs();
		stacking();
		System.out.println("JewelryAugmentTest: " + _checks + " checks passed.");
	}
	
	private static void check(String what, boolean ok)
	{
		if (!ok)
		{
			throw new AssertionError(what);
		}
		_checks++;
	}
	
	private static void write(String path, String options) throws Exception
	{
		final File file = new File(path);
		file.getParentFile().mkdirs();
		Files.writeString(file.toPath(), "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<list>" + options + "</list>");
	}
	
	private static String option(int id, int value)
	{
		return "<option id=\"" + id + "\"><stats><add stat=\"pAtk\" val=\"" + value + "\"/></stats></option>";
	}
	
	private static void options() throws Exception
	{
		check("run in an empty directory", !new File("data").exists());
		write("data/stats/augmentation/options/stock.xml", option(1, 1) + option(2, 2));
		write("module/options/jewels.xml", option(0, 9) + option(2, 9) + option(33300, 3) + option(33367, 4));
		ModuleResourceRegistry.getInstance().register(ModuleResourceType.OPTIONS, new File("module/options").getAbsoluteFile(), "test");
		check("resource type key", ModuleResourceType.fromKey("options") == ModuleResourceType.OPTIONS);
		final OptionData data = OptionData.getInstance();
		check("module options load", (data.getOptions(33300) != null) && (data.getOptions(33367) != null));
		check("stock wins", data.getOptions(2).getFuncTemplates().size() == 1);
		final Field value = data.getOptions(2).getFuncTemplates().get(0).getClass().getDeclaredField("_value");
		value.setAccessible(true);
		check("stock wins on the value", value.getDouble(data.getOptions(2).getFuncTemplates().get(0)) == 2);
		check("id 0 is not an option", data.getOptions(0) == null);
		check("past the highest id", data.getOptions(33368) == null);
		for (int id : new int[]
		{
			33300,
			33367
		})
		{
			final int packed = new Augmentation(id).getAugmentationId();
			check("first word " + id, ((packed & 0xFFFF) == id) && ((packed >>> 16) == 0) && ((packed >> 16) == 0));
		}
	}
	
	private static StatSet set(int id, String bodyPart, String grade)
	{
		final StatSet set = new StatSet();
		set.set("item_id", id);
		set.set("name", "item " + id);
		set.set("bodypart", bodyPart);
		set.set("crystal_type", grade);
		set.set("weapon_type", "SWORD");
		return set;
	}
	
	private static boolean fits(ItemTemplate item, int stone, int level)
	{
		return AbstractRefinePacket.stoneFits(item, stone, level);
	}
	
	private static void pairs()
	{
		final ItemTemplate ring = new Armor(set(889, "rfinger;lfinger", "C"));
		final ItemTemplate earring = new Armor(set(858, "rear;lear", "S"));
		final ItemTemplate necklace = new Armor(set(920, "neck", "A"));
		final ItemTemplate dRing = new Armor(set(890, "rfinger;lfinger", "D"));
		final ItemTemplate boss = new Armor(set(6656, "rear;lear", "S"));
		final ItemTemplate chest = new Armor(set(2381, "chest", "S"));
		final ItemTemplate sword = new Weapon(set(80, "rhand", "C"));
		
		// no hook: stock Interlude, no jewelry augmenting
		check("no hook, ring", !AbstractRefinePacket.augmentable(ring) && !fits(ring, WEAPON_STONE, 80) && !fits(ring, JEWEL_STONE, 80));
		check("no hook, sword", AbstractRefinePacket.augmentable(sword) && fits(sword, WEAPON_STONE, 46) && !fits(sword, JEWEL_STONE, 80));
		check("no hook, roll", AbstractRefinePacket.jewelOption(null, null, JEWEL_STONE) == 0);
		
		final int[] roll =
		{
			0
		};
		JewelryAugment.Hook.instance = new JewelryAugment()
		{
			@Override
			public int playerLevel(int itemId)
			{
				// names a weapon stone too: the core must still keep it off jewelry
				return (itemId == JEWEL_STONE) || (itemId == WEAPON_STONE) ? 46 : (itemId == JEWEL_STONE_76) ? 76 : 0;
			}
			
			@Override
			public int roll(Player player, Item jewel, int stoneItemId)
			{
				return roll[0];
			}
		};
		check("hook, C+ jewelry", AbstractRefinePacket.augmentable(ring) && AbstractRefinePacket.augmentable(earring) && AbstractRefinePacket.augmentable(necklace));
		check("hook, refused kinds", !AbstractRefinePacket.augmentable(dRing) && !AbstractRefinePacket.augmentable(boss) && !AbstractRefinePacket.augmentable(chest));
		check("jewelry stone on jewelry", fits(ring, JEWEL_STONE, 46) && fits(earring, JEWEL_STONE_76, 76));
		check("player level", !fits(ring, JEWEL_STONE, 45) && !fits(earring, JEWEL_STONE_76, 75));
		check("item grade", !fits(earring, JEWEL_STONE, 80) && !fits(necklace, JEWEL_STONE, 80) && fits(necklace, JEWEL_STONE_76, 80));
		check("weapon stone on jewelry", !fits(ring, WEAPON_STONE, 80));
		check("jewelry stone on a weapon", !fits(sword, JEWEL_STONE_76, 80) && fits(sword, WEAPON_STONE, 46));
		check("other item", !fits(ring, 57, 80));
		
		for (int refused : new int[]
		{
			0,
			-1,
			3,
			33368,
			0x10000 + 33300
		})
		{
			roll[0] = refused;
			check("roll refused " + refused, AbstractRefinePacket.jewelOption(null, null, JEWEL_STONE) == 0);
		}
		roll[0] = 33367;
		check("roll accepted", AbstractRefinePacket.jewelOption(null, null, JEWEL_STONE) == 33367);
		JewelryAugment.Hook.instance = null;
	}
	
	/** A resistance effect as the engine sees it: on and off, stacking. */
	private static class Resist extends AbstractEffect
	{
		int on = 0;
		
		Resist()
		{
			super(null, null, named(), new StatSet());
		}
		
		private static StatSet named()
		{
			final StatSet set = new StatSet();
			set.set("name", "Resist");
			return set;
		}
		
		@Override
		public void onStart(Creature effector, Creature effected, Skill skill)
		{
			on++;
		}
		
		@Override
		public void onExit(Creature effector, Creature effected, Skill skill)
		{
			on--;
		}
	}
	
	/** Stands in for the player: the skill list holds one copy per skill, stat changes go by owner as in Creature.removeStatsOwner. */
	private static class Recorded extends Options
	{
		static final java.util.List<Recorded> STATS = new java.util.ArrayList<>();
		static final java.util.Map<Integer, Recorded> SKILLS = new java.util.HashMap<>();
		
		Recorded(int id, Skill skill)
		{
			super(id);
			setPassiveSkill(skill);
		}
		
		@Override
		void apply(Player player, boolean copy)
		{
			STATS.add(this);
			if (!hasPassiveSkill())
			{
				return;
			}
			if (copy)
			{
				runPassiveEffects(null, true);
			}
			else
			{
				SKILLS.put(getPassiveSkill().getId(), this);
			}
		}
		
		@Override
		void remove(Player player, boolean copy)
		{
			STATS.removeIf(o -> o == this);
			if (!hasPassiveSkill())
			{
				return;
			}
			if (copy)
			{
				runPassiveEffects(null, false);
			}
			else
			{
				SKILLS.remove(getPassiveSkill().getId());
			}
		}
	}
	
	private static Skill passive(int id, int level, Resist effect)
	{
		final StatSet set = new StatSet();
		set.set("skill_id", id);
		set.set("level", level);
		set.set("operateType", "P");
		final Skill skill = new Skill(set);
		skill.addEffect(EffectScope.PASSIVE, effect);
		return skill;
	}
	
	/** The resistance the wearer has: one from the skill list, one per extra copy. */
	private static int resist(Resist... effects)
	{
		int units = Recorded.SKILLS.size();
		for (Resist effect : effects)
		{
			units += effect.on;
		}
		return units;
	}
	
	private static void stacking() throws Exception
	{
		final Resist weak = new Resist();
		final Resist strong = new Resist();
		final Field field = OptionData.class.getDeclaredField("_options");
		field.setAccessible(true);
		final Options[] options = (Options[]) field.get(null);
		options[33300] = new Recorded(33300, passive(90000, 1, weak));
		options[33367] = new Recorded(33367, passive(90000, 4, strong));
		options[1] = new Recorded(1, null); // a stat line: no skill
		
		// same option twice, different grades of one line, and a stat line: each pair, either one taken off first
		for (int[] pair : new int[][]
		{
			{ 33300, 33300 },
			{ 33300, 33367 },
			{ 33367, 33300 },
			{ 1, 1 }
		})
		{
			for (int first = 0; first < 2; first++)
			{
				final Augmentation.AugmentationStatBonus[] worn =
				{
					new Augmentation.AugmentationStatBonus(pair[0]),
					new Augmentation.AugmentationStatBonus(pair[1])
				};
				final String what = pair[0] + "+" + pair[1] + " off " + first;
				final int units = pair[0] == 1 ? 0 : 1;
				worn[0].applyBonus(null, List.of(worn[1]));
				worn[1].applyBonus(null, List.of(worn[0]));
				check("both count " + what, (Recorded.STATS.size() == 2) && (resist(weak, strong) == (2 * units)));
				worn[first].removeBonus(null, List.of(worn[1 - first]));
				check("one left " + what, (Recorded.STATS.size() == 1) && (Recorded.STATS.get(0).getId() == pair[1 - first]) && (resist(weak, strong) == units) && (weak.on == 0) && (strong.on == 0));
				check("the survivor's level " + what, (units == 0) || (Recorded.SKILLS.get(90000).getId() == pair[1 - first]));
				worn[1 - first].removeBonus(null, List.of(worn[first]));
				check("none left " + what, Recorded.STATS.isEmpty() && (resist(weak, strong) == 0));
			}
		}
	}
}
