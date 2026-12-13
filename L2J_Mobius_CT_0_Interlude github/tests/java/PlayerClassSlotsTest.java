import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.config.custom.ClassBalanceConfig;
import org.l2jmobius.gameserver.model.actor.enums.creature.Race;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;

/** The 59 custom class slots of PlayerClass: stock classes unchanged, an undefined slot acts as a parentless Human fighter, a defined slot reads its definition, the class arrays reach id 255. */
public class PlayerClassSlotsTest
{
	private static int checks = 0;
	private static int failures = 0;
	
	private static void truth(boolean ok, String what)
	{
		checks++;
		if (!ok)
		{
			failures++;
		}
		System.out.println((ok ? "  ok   " : "  FAIL ") + what);
	}
	
	public static void main(String[] args) throws Exception
	{
		final PlayerClass[] all = PlayerClass.values();
		truth(all.length == 89 + 59, "89 stock classes (ids 0-57 and 88-118) plus 59 custom slots");
		truth((PlayerClass.FIRST_CUSTOM_ID == 197) && (PlayerClass.LAST_CUSTOM_ID == 255) && (all[89].getId() == 197) && (all[all.length - 1].getId() == 255), "the slots are ids 197-255, appended after MAESTRO");
		
		// Stock classes keep every value and behaviour: the level is the old depth, no mirror, never player-only. (Stock ids are not the ordinals: 88-118 follow ordinal 58-88.)
		boolean stockOk = true;
		for (int i = 0; i < 89; i++)
		{
			final PlayerClass pc = all[i];
			final int id = pc.getId();
			stockOk &= ((id == i) || (id == (i + 30))) && !pc.isCustomSlot() && pc.isDefined() && !pc.isPlayerOnly() && (pc.getMirror() == pc) && !pc.isOlympiadClass() && !pc.isNeverSubclassed() && pc.getRemovedSkills().isEmpty() && (PlayerClass.getPlayerClass(id) == pc) && (PlayerClass.forSaved(id) == pc);
			int depth = 0;
			for (PlayerClass p = pc.getParent(); p != null; p = p.getParent())
			{
				depth++;
			}
			stockOk &= (depth == pc.level());
			stockOk &= ((id < 88) == (pc.level() < 3)); // RequestExEnchantSkill: id < 88 became level() < 3
		}
		truth(stockOk, "every stock class: level is the parent depth, mirror itself, not player-only, no custom flags, id < 88 equals level < 3");
		truth(PlayerClass.GLADIATOR.getParent() == PlayerClass.WARRIOR && PlayerClass.WARRIOR.getNextClasses().contains(PlayerClass.GLADIATOR) && (PlayerClass.FIGHTER.getNextClasses().size() == 3) && PlayerClass.WARLOCK.isSummoner() && PlayerClass.WARLOCK.isMage() && PlayerClass.CLERIC.isOfType(org.l2jmobius.gameserver.model.actor.holders.player.ClassType.PRIEST) && PlayerClass.WIZARD.isOfType(org.l2jmobius.gameserver.model.actor.holders.player.ClassType.MYSTIC) && (PlayerClass.MAESTRO.getRace() == Race.DWARF) && (PlayerClass.getPlayerClass(119) == null), "stock hierarchy, types and races as before; id 119 is still no class");
		
		// An undefined slot.
		final PlayerClass slot = PlayerClass.forSaved(205);
		truth((slot != null) && slot.isCustomSlot() && !slot.isDefined() && (slot.getDefinition() == null), "slot 205 exists and is undefined");
		truth((PlayerClass.getPlayerClass(205) == null) && (PlayerClass.getPlayerClass(255) == null) && (PlayerClass.forSaved(256) == null) && (PlayerClass.forSaved(150) == null), "getPlayerClass is null for an undefined slot (as on main), forSaved still finds it, ids with no slot stay null");
		truth((slot.getParent() == null) && (slot.level() == 0) && (slot.getRootClass() == slot) && !slot.childOf(PlayerClass.FIGHTER) && (slot.getRace() == Race.HUMAN) && !slot.isMage() && !slot.isSummoner() && slot.isOfRace(Race.HUMAN), "an undefined slot is a parentless Human fighter");
		truth((slot.getMirror() == PlayerClass.FIGHTER) && slot.isPlayerOnly() && slot.getNextClasses().isEmpty() && slot.getRemovedSkills().isEmpty() && !slot.isOlympiadClass(), "an undefined slot mirrors Human Fighter, is player-only and has no children");
		truth(!PlayerClass.definedValues().contains(slot) && (PlayerClass.definedValues().size() == 89), "definedValues leaves undefined slots out");
		
		// Warning once per character.
		final Logger logger = Logger.getLogger(PlayerClass.class.getName());
		final List<String> logged = new ArrayList<>();
		final Handler capture = new Handler()
		{
			@Override
			public void publish(LogRecord record)
			{
				logged.add(record.getMessage());
			}
			
			@Override
			public void flush()
			{
			}
			
			@Override
			public void close()
			{
			}
		};
		logger.addHandler(capture);
		logger.setUseParentHandlers(false);
		PlayerClass.warnUndefined("Alice", 205, 205);
		truth((logged.size() == 1) && logged.get(0).contains("Alice") && logged.get(0).contains("205") && logged.get(0).contains("saved class is kept"), "one warning for a character whose active and base class are the same undefined slot");
		logged.clear();
		PlayerClass.warnUndefined("Bob", 4, 6);
		truth(logged.isEmpty(), "no warning for stock classes");
		PlayerClass.warnUndefined("Carl", 206, 205);
		truth((logged.size() == 1) && logged.get(0).contains("206") && logged.get(0).contains("205"), "still one warning when active and base are two undefined slots");
		
		// Defining.
		final PlayerClass.Definition def = new PlayerClass.Definition("Test Mage", Race.ELF, true, false, PlayerClass.WIZARD, PlayerClass.SORCERER, false, true, true, java.util.Set.of(7));
		slot.define(def);
		truth(slot.isDefined() && (PlayerClass.getPlayerClass(205) == slot) && (slot.getParent() == PlayerClass.WIZARD) && (slot.level() == 2) && (slot.getRootClass() == PlayerClass.MAGE) && slot.childOf(PlayerClass.MAGE) && PlayerClass.WIZARD.getNextClasses().contains(slot), "a defined slot reads its parent, level, root and joins the parent's next classes");
		truth(slot.isMage() && !slot.isSummoner() && (slot.getRace() == Race.ELF) && !slot.isPlayerOnly() && (slot.getMirror() == PlayerClass.SORCERER) && slot.isOlympiadClass() && slot.isNeverSubclassed() && slot.isRemovedSkill(7) && !slot.isRemovedSkill(8), "a defined slot reads race, type, flags, mirror and removed skills");
		truth(slot.isOfType(org.l2jmobius.gameserver.model.actor.holders.player.ClassType.MYSTIC) && !slot.isOfType(org.l2jmobius.gameserver.model.actor.holders.player.ClassType.PRIEST) && !slot.isOfType(org.l2jmobius.gameserver.model.actor.holders.player.ClassType.FIGTHER), "the priest test follows the mirror (a Sorcerer mirror is no priest)");
		boolean twice = false;
		try
		{
			slot.define(def);
		}
		catch (IllegalStateException e)
		{
			twice = true;
		}
		boolean stock = false;
		try
		{
			PlayerClass.WIZARD.define(def);
		}
		catch (IllegalStateException e)
		{
			stock = true;
		}
		truth(twice && stock, "a slot cannot be defined twice and a stock class cannot be defined");
		slot.undefine();
		truth(!slot.isDefined() && !PlayerClass.WIZARD.getNextClasses().contains(slot) && (slot.getParent() == null) && (PlayerClass.WIZARD.getNextClasses().size() == 3), "undefine returns the slot to a parentless Human fighter and leaves the parent's next classes as before");
		slot.define(def);
		PlayerClass.clearCustomClasses();
		truth(!slot.isDefined() && !PlayerClass.WIZARD.getNextClasses().contains(slot), "clearCustomClasses undefines every slot");
		
		// Class arrays reach every id up to 255.
		boolean arrays = (ClassBalanceConfig.CLASS_ID_COUNT == 256) && (ClassBalanceConfig.EXP_AMOUNT_MULTIPLIERS.length == 256) && (ClassBalanceConfig.PVP_BLOW_SKILL_DAMAGE_MULTIPLIERS.length == 256) && (ClassBalanceConfig.SKILL_REUSE_MULTIPLIERS.length == 256);
		truth(arrays, "the class balance arrays have 256 entries (id 255 is in range)");
		
		System.out.println();
		System.out.println(checks + " checks, " + failures + " failures");
		if (failures > 0)
		{
			System.exit(1);
		}
	}
}
