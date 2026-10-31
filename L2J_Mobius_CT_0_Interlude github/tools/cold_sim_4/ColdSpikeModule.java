package modules.coldspike;

import java.lang.reflect.Constructor;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.data.xml.SkillTreeData;
import org.l2jmobius.gameserver.managers.IdManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.appearance.PlayerAppearance;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.type.CrystalType;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.modules.GameModule;
import org.l2jmobius.gameserver.modules.ModuleContext;

/**
 * Gate 0 spike A (throwaway): builds unspawned characters from a class, level and gear, reads their real stats, and
 * measures the cost and the side effects (object ids, database rows, world entries, tasks).
 */
public class ColdSpikeModule implements GameModule
{
	private static final Logger LOGGER = Logger.getLogger(ColdSpikeModule.class.getName());

	@Override
	public void onEnable(ModuleContext context)
	{
		if (!context.config().getBoolean("Enabled", false))
		{
			return;
		}
		ThreadPool.schedule(this::run, 20_000);
	}

	private void run()
	{
		try
		{
			final Constructor<Player> ctor = Player.class.getDeclaredConstructor(int.class, PlayerTemplate.class, String.class, PlayerAppearance.class);
			ctor.setAccessible(true);
			final int[][] cases =
			{
				{ 2, 40, 3 }, // Gladiator, 40, C gear
				{ 12, 52, 3 }, // Sorcerer, 52, C gear
				{ 9, 62, 4 }, // Hawkeye, 62, B gear
				{ 5, 30, 2 }, // Paladin, 30, D gear
			};
			final long dbBefore = count("SELECT COUNT(*) FROM items");
			final long charsBefore = count("SELECT COUNT(*) FROM characters");
			final int worldBefore = World.getInstance().getPlayers().size();
			for (int[] c : cases)
			{
				final Player p = build(ctor, c[0], c[1], c[2]);
				LOGGER.info(String.format("SPIKE A class %d lvl %d grade %d: HP %d MP %d PAtk %.0f MAtk %.0f PDef %.0f MDef %.0f PSpd %.0f MSpd %d Acc %d Eva %d Crit %d Run %.0f skills %d weapon %s", c[0], p.getLevel(), c[2], p.getMaxHp(), p.getMaxMp(), p.getPAtk(null), p.getMAtk(null, null), p.getPDef(null), p.getMDef(null, null), p.getPAtkSpd(), p.getMAtkSpd(), p.getAccuracy(), p.getEvasionRate(null), p.getCriticalHit(null, null), p.getRunSpeed(), p.getAllSkills().size(), (p.getActiveWeaponItem() == null) ? "none" : p.getActiveWeaponItem().getName()));
				dispose(p);
			}
			// Cost: build N characters, read stats, dispose.
			final int n = 500;
			final long t0 = System.nanoTime();
			double sink = 0;
			for (int i = 0; i < n; i++)
			{
				final int[] c = cases[i % cases.length];
				final Player p = build(ctor, c[0], c[1], c[2]);
				sink += p.getPAtk(null) + p.getPDef(null) + p.getMAtk(null, null) + p.getMaxHp();
				dispose(p);
			}
			final long t1 = System.nanoTime();
			// Cost of a stat re-read on a built character (no rebuild).
			final Player keep = build(ctor, 2, 40, 3);
			final long t2 = System.nanoTime();
			for (int i = 0; i < 10_000; i++)
			{
				sink += keep.getPAtk(null) + keep.getPDef(null) + keep.getMAtk(null, null) + keep.getMaxHp() + keep.getPAtkSpd() + keep.getAccuracy();
			}
			final long t3 = System.nanoTime();
			dispose(keep);
			LOGGER.info(String.format("SPIKE A cost: build+read+dispose %.3f ms each (%d); stat re-read %.2f us each; sink %.0f", (t1 - t0) / 1e6 / n, n, (t3 - t2) / 1e3 / 10_000, sink));
			LOGGER.info(String.format("SPIKE A side effects: item rows %d -> %d, character rows %d -> %d, world players %d -> %d", dbBefore, count("SELECT COUNT(*) FROM items"), charsBefore, count("SELECT COUNT(*) FROM characters"), worldBefore, World.getInstance().getPlayers().size()));
		}
		catch (Throwable e)
		{
			LOGGER.warning("SPIKE A failed: " + e);
			e.printStackTrace();
		}
		LOGGER.info("SPIKE A DONE");
		try
		{
			killBench();
		}
		catch (Throwable e)
		{
			LOGGER.warning("SPIKE K failed: " + e);
			e.printStackTrace();
		}
		LOGGER.info("SPIKE K DONE");
	}

	private static void killBench() throws Exception
	{
		final String xml = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("modules/living-population/data/zones.xml")));
		final java.util.regex.Matcher m = java.util.regex.Pattern.compile("<spot x=\"(-?\\d+)\" y=\"(-?\\d+)\" z=\"(-?\\d+)\"").matcher(xml);
		final List<int[]> spots = new ArrayList<>();
		while (m.find())
		{
			spots.add(new int[] { Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)) });
		}
		// The per-kill pick: the nearest free monster within 1,400 of the spot (dead, fighting or targeted ones skipped).
		final int picks = 50_000;
		int found = 0;
		long scanned = 0;
		final long t0 = System.nanoTime();
		for (int i = 0; i < picks; i++)
		{
			final int[] sp = spots.get(i % spots.size());
			final org.l2jmobius.gameserver.model.WorldRegion region = World.getInstance().getRegion(sp[0], sp[1], sp[2]);
			if (region == null)
			{
				continue;
			}
			org.l2jmobius.gameserver.model.actor.instance.Monster best = null;
			double bestD = 1400.0 * 1400.0;
			for (org.l2jmobius.gameserver.model.WorldRegion r : region.getSurroundingRegions())
			{
				for (org.l2jmobius.gameserver.model.WorldObject o : r.getVisibleObjects())
				{
					scanned++;
					if (!(o instanceof org.l2jmobius.gameserver.model.actor.instance.Monster))
					{
						continue;
					}
					final org.l2jmobius.gameserver.model.actor.instance.Monster mon = (org.l2jmobius.gameserver.model.actor.instance.Monster) o;
					if (mon.isDead() || mon.isInCombat() || (mon.getTarget() != null) || mon.isRaid())
					{
						continue;
					}
					final double dx = mon.getX() - sp[0];
					final double dy = mon.getY() - sp[1];
					final double d = (dx * dx) + (dy * dy);
					if ((d < bestD) && (Math.abs(mon.getZ() - sp[2]) < 800))
					{
						bestD = d;
						best = mon;
					}
				}
			}
			if (best != null)
			{
				found++;
			}
		}
		final long t1 = System.nanoTime();
		LOGGER.info(String.format("SPIKE K pick: %.2f us each over %d spots (%d picks, %d found, %.0f objects scanned per pick)", (t1 - t0) / 1e3 / picks, spots.size(), picks, found, (double) scanned / picks));
		// The kill itself: doDie on real monsters (the server's death path: rewards with no killer, decay, respawn scheduling).
		final List<org.l2jmobius.gameserver.model.actor.instance.Monster> victims = new ArrayList<>();
		for (int[] sp : spots)
		{
			final org.l2jmobius.gameserver.model.WorldRegion region = World.getInstance().getRegion(sp[0], sp[1], sp[2]);
			for (org.l2jmobius.gameserver.model.WorldObject o : region.getVisibleObjects())
			{
				if ((o instanceof org.l2jmobius.gameserver.model.actor.instance.Monster) && !((org.l2jmobius.gameserver.model.actor.instance.Monster) o).isDead() && !((org.l2jmobius.gameserver.model.actor.instance.Monster) o).isRaid() && (victims.size() < 400))
				{
					victims.add((org.l2jmobius.gameserver.model.actor.instance.Monster) o);
				}
			}
		}
		final long t2 = System.nanoTime();
		int died = 0;
		for (org.l2jmobius.gameserver.model.actor.instance.Monster v : victims)
		{
			if (!v.isDead())
			{
				v.reduceCurrentHp(v.getCurrentHp() + 1, null, null);
				if (v.isDead())
				{
					died++;
				}
			}
		}
		final long t3 = System.nanoTime();
		LOGGER.info(String.format("SPIKE K kill: %.3f ms each (%d of %d died)", (t3 - t2) / 1e6 / Math.max(1, died), died, victims.size()));
	}

	private static Player build(Constructor<Player> ctor, int classId, int level, int grade) throws Exception
	{
		final PlayerTemplate template = PlayerTemplateData.getInstance().getTemplate(classId);
		final Player p = ctor.newInstance(IdManager.getInstance().getNextId(), template, "coldspike", new PlayerAppearance((byte) 0, (byte) 0, (byte) 0, false));
		p.setBaseClass(PlayerClass.getPlayerClass(classId));
		p.getStat().setLevel((byte) level);
		for (Skill s : SkillTreeData.getInstance().getAllAvailableSkills(p, p.getPlayerClass(), false, true, false))
		{
			p.addSkill(s, false);
		}
		final boolean mage = p.getPlayerClass().isMage();
		final CrystalType want = CrystalType.values()[grade];
		final List<ItemTemplate> picks = new ArrayList<>();
		ItemTemplate weapon = null;
		for (ItemTemplate t : ItemData.getInstance().getAllItems())
		{
			if ((t instanceof Weapon) && (t.getCrystalType() == want) && (((Weapon) t).isMagicWeapon() == mage) && t.isTradeable() && ((weapon == null) || (t.getReferencePrice() > weapon.getReferencePrice())))
			{
				weapon = t;
			}
		}
		if (weapon != null)
		{
			picks.add(weapon);
		}
		for (ItemTemplate t : picks)
		{
			final Item item = new Item(IdManager.getInstance().getNextId(), t);
			p.getInventory().equipItem(item);
		}
		return p;
	}

	private static void dispose(Player p)
	{
		for (Item item : p.getInventory().getPaperdollItems())
		{
			IdManager.getInstance().releaseId(item.getObjectId());
		}
		p.stopVitalityTask();
		IdManager.getInstance().releaseId(p.getObjectId());
	}

	private static long count(String sql)
	{
		try (Connection con = DatabaseFactory.getConnection(); PreparedStatement ps = con.prepareStatement(sql); ResultSet rs = ps.executeQuery())
		{
			return rs.next() ? rs.getLong(1) : -1;
		}
		catch (Exception e)
		{
			return -2;
		}
	}
}
