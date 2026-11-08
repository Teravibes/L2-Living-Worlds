package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.MapRegionData;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.managers.CastleManager;
import org.l2jmobius.gameserver.managers.CastleManorManager;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.siege.Castle;
import org.l2jmobius.gameserver.model.siege.manor.CropProcure;
import org.l2jmobius.gameserver.model.siege.manor.Seed;
import org.l2jmobius.gameserver.model.siege.manor.SeedProduction;

/**
 * The castle manor for the bots: reads and changes the real {@link CastleManorManager} (the seeds a Manor Manager sells and the crops he buys, with the
 * amounts and prices left) the way the client packets RequestBuySeed and RequestProcureCropList do, without the packets. A castle whose manor nobody has
 * set gets a steward's default stock (every seed it grows at its reference price, every crop bought at its reference price, in the first reward item),
 * refilled every few hours, so bots have a manor to trade with until bot clans that own castles set their own.
 * shortcut: the steward's prices are the reference ones and its stock the seed data's limits; upgrade by letting castle owners set the manor.
 * shortcut: the steward adds to the manager's own lists in place, so a client reading a list at that very moment could see it change.
 */
public final class LivingManor implements ColdLife.Manor
{
	private static final Logger LOGGER = Logger.getLogger(LivingManor.class.getName());
	/** The Strong Type skills of a monster (2x to 9x crops), by skill id. */
	private static final int STRONG_FIRST = 4303;
	private static final int STRONG_LAST = 4310;
	/** The reward item the steward pays crops in: the first of the seed's two. */
	private static final int STEWARD_REWARD = 1;

	private final Supplier<ZoneCatalog> _catalog;
	private final Map<String, List<ManorPlanner.Mob>> _mobs = new ConcurrentHashMap<>();
	private final Map<Integer, List<SeedProduction>> _stocked = new HashMap<>(); // the steward's lists, by castle: a castle whose list is another has been set by its owner
	private final boolean _steward;
	private final long _stewardMs;
	private long _stewardAt;

	/**
	 * @param catalog the zones and towns
	 * @param steward whether a castle nobody has set the manor of gets the steward's stock
	 * @param stewardHours hours between the steward's refills of what bots bought
	 */
	public LivingManor(Supplier<ZoneCatalog> catalog, boolean steward, int stewardHours)
	{
		_catalog = catalog;
		_steward = steward;
		_stewardMs = Math.max(1, stewardHours) * 3_600_000L;
	}

	/** @return whether the manor system runs and is not in its nightly maintenance */
	private static boolean open()
	{
		return GeneralConfig.ALLOW_MANOR && !CastleManorManager.getInstance().isUnderMaintenance();
	}

	/** Called from the simulation's tick: stocks and refills the steward's castles when due. */
	public synchronized void tick(long now)
	{
		if (!_steward || !GeneralConfig.ALLOW_MANOR || (now < (_stewardAt + _stewardMs)))
		{
			return;
		}
		_stewardAt = now;
		final CastleManorManager manor = CastleManorManager.getInstance();
		for (Castle castle : CastleManager.getInstance().getCastles())
		{
			final int id = castle.getResidenceId();
			try
			{
				final List<SeedProduction> production = manor.getSeedProduction(id, false);
				final List<CropProcure> procure = manor.getCropProcure(id, false);
				if ((production == null) || (procure == null))
				{
					continue;
				}
				if (_stocked.get(id) == production)
				{
					production.forEach(sp -> sp.setAmount(sp.getStartAmount())); // still the steward's: bots bought from it, so it is refilled
					procure.forEach(cp -> cp.setAmount(cp.getStartAmount()));
				}
				else if (production.isEmpty() && procure.isEmpty() && manor.getSeedProduction(id, true).isEmpty() && manor.getCropProcure(id, true).isEmpty())
				{
					for (Seed seed : manor.getSeedsForCastle(id))
					{
						production.add(new SeedProduction(seed.getSeedId(), seed.getSeedLimit(), seed.getSeedReferencePrice(), seed.getSeedLimit()));
						procure.add(new CropProcure(seed.getCropId(), seed.getCropLimit(), STEWARD_REWARD, seed.getCropLimit(), seed.getCropReferencePrice()));
					}
					_stocked.put(id, production);
					LOGGER.info("LivingPopulation: the manor of " + castle.getName() + " had no one to set it: the steward stocked it with " + production.size() + " seeds and " + procure.size() + " crops.");
				}
			}
			catch (UnsupportedOperationException e)
			{
				LOGGER.log(Level.FINE, "LivingPopulation: the manor lists of " + castle.getName() + " cannot be stocked: " + e.getMessage());
			}
		}
	}

	/** @return the crops multiplier of the monster's Strong Type skills, 4303 being 2x up to 4310 being 9x (Attackable.setSeeded); 1 without them */
	public static int strongOf(NpcTemplate template)
	{
		int strong = 1;
		for (int skill = STRONG_FIRST; skill <= STRONG_LAST; skill++)
		{
			if (template.getSkills().containsKey(skill))
			{
				strong *= (skill - STRONG_FIRST) + 2;
			}
		}
		return strong;
	}

	@Override
	public int castleOfZone(String zone)
	{
		final ZoneCatalog.Zone found = _catalog.get().zone(zone);
		if (found == null)
		{
			return 0;
		}
		final ZoneCatalog.Point at = found.center();
		return MapRegionData.getInstance().getAreaCastle(at.x(), at.y());
	}

	@Override
	public int castleOfTown(String town)
	{
		final ZoneCatalog.Town found = _catalog.get().town(town);
		return (found == null) ? 0 : MapRegionData.getInstance().getAreaCastle(found.arrival().x(), found.arrival().y());
	}

	@Override
	public String castleName(int castle)
	{
		final Castle found = CastleManager.getInstance().getCastleById(castle);
		return (found == null) ? ("castle " + castle) : found.getName();
	}

	@Override
	public List<ManorPlanner.Mob> mobs(String zone)
	{
		return _mobs.computeIfAbsent(zone, name ->
		{
			final List<ManorPlanner.Mob> out = new ArrayList<>();
			final ZoneCatalog.Zone found = _catalog.get().zone(name);
			for (ZoneCatalog.Monster monster : (found == null) ? List.<ZoneCatalog.Monster> of() : found.monsters())
			{
				final NpcTemplate template = NpcData.getInstance().getTemplate(monster.npcId());
				if (template == null)
				{
					continue;
				}
				out.add(new ManorPlanner.Mob(template.getLevel(), strongOf(template), monster.count(), template.canBeSown()));
			}
			return out;
		});
	}

	@Override
	public List<ManorPlanner.Seed> seeds(int castle)
	{
		final List<ManorPlanner.Seed> out = new ArrayList<>();
		if ((castle <= 0) || !open())
		{
			return out;
		}
		final CastleManorManager manor = CastleManorManager.getInstance();
		final List<Seed> grown = new ArrayList<>(manor.getSeedsForCastle(castle));
		grown.sort(Comparator.comparingInt(Seed::getSeedId));
		try
		{
			for (Seed seed : grown)
			{
				final SeedProduction sold = manor.getSeedProduct(castle, seed.getSeedId(), false);
				final boolean listed = (sold != null) && (sold.getPrice() > 0);
				out.add(new ManorPlanner.Seed(seed.getSeedId(), seed.getCropId(), seed.getLevel(), seed.isAlternative(), listed ? sold.getPrice() : seed.getSeedReferencePrice(), listed ? sold.getAmount() : 0L));
			}
		}
		catch (ConcurrentModificationException e)
		{
			// the steward is filling the list this very moment: the bot sees the rest at its next look
		}
		return out;
	}

	@Override
	public Map<Integer, ManorPlanner.Procure> procures(int castle)
	{
		final Map<Integer, ManorPlanner.Procure> out = new HashMap<>();
		if ((castle <= 0) || !open())
		{
			return out;
		}
		final CastleManorManager manor = CastleManorManager.getInstance();
		try
		{
			for (CropProcure crop : manor.getCropProcure(castle, false))
			{
				final Seed seed = manor.getSeedByCrop(crop.getId(), castle);
				final ItemTemplate reward = (seed == null) ? null : ItemData.getInstance().getTemplate(seed.getReward(crop.getReward()));
				if ((reward != null) && (reward.getReferencePrice() > 0))
				{
					out.put(crop.getId(), new ManorPlanner.Procure(crop.getId(), crop.getPrice(), crop.getAmount(), reward.getId(), reward.getReferencePrice(), reward.getReferencePrice() / 2L));
				}
			}
		}
		catch (ConcurrentModificationException e)
		{
			// as in seeds()
		}
		return out;
	}

	@Override
	public int rate()
	{
		return RatesConfig.RATE_DROP_MANOR;
	}

	@Override
	public long vendorPrice(int itemId)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return ((item == null) || !item.isSellable() || item.isQuestItem()) ? 0L : Math.max(0L, item.getReferencePrice() / 2L);
	}

	@Override
	public long harvesterPrice()
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(ManorPlanner.HARVESTER);
		return (item == null) ? 0L : item.getReferencePrice();
	}

	@Override
	public long buySeeds(int castle, int seedId, long count)
	{
		if (!open() || (count <= 0L))
		{
			return 0L;
		}
		final CastleManorManager manor = CastleManorManager.getInstance();
		final SeedProduction sold = manor.getSeedProduct(castle, seedId, false);
		if ((sold == null) || (sold.getPrice() <= 0))
		{
			return 0L;
		}
		for (int attempt = 0; attempt < 3; attempt++)
		{
			final int take = (int) Math.min(count, sold.getAmount());
			if (take <= 0)
			{
				return 0L;
			}
			if (sold.decreaseAmount(take)) // the same atomic take as RequestBuySeed: another buyer may have emptied it first
			{
				final Castle owner = CastleManager.getInstance().getCastleById(castle);
				if (owner != null)
				{
					owner.addToTreasuryNoTax((long) take * sold.getPrice()); // the castle's treasury is paid, as the server does (no one's, with no owner)
				}
				if (GeneralConfig.ALT_MANOR_SAVE_ALL_ACTIONS)
				{
					manor.updateCurrentProduction(castle, List.of(sold));
				}
				return take;
			}
		}
		return 0L;
	}

	@Override
	public long[] sellCrops(int castle, int cropId, long count)
	{
		final long[] none =
		{
			0L,
			0L,
			0L
		};
		if (!open() || (count <= 0L))
		{
			return none;
		}
		final CastleManorManager manor = CastleManorManager.getInstance();
		final CropProcure crop = manor.getCropProcure(castle, cropId, false);
		final Seed seed = (crop == null) ? null : manor.getSeedByCrop(cropId, castle);
		final ItemTemplate reward = (seed == null) ? null : ItemData.getInstance().getTemplate(seed.getReward(crop.getReward()));
		if ((reward == null) || (reward.getReferencePrice() <= 0) || (crop.getPrice() <= 0))
		{
			return none;
		}
		final int take = (int) Math.min(count, crop.getAmount());
		final long rewards = ((long) take * crop.getPrice()) / reward.getReferencePrice(); // whole items, as RequestProcureCropList pays
		if ((rewards < 1L) || !crop.decreaseAmount(take))
		{
			return none;
		}
		if (GeneralConfig.ALT_MANOR_SAVE_ALL_ACTIONS)
		{
			manor.updateCurrentProcure(castle, List.of(crop));
		}
		return new long[]
		{
			reward.getId(),
			rewards,
			take
		};
	}
}
