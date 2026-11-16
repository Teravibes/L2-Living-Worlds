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
 * shortcut: crops are sold only to the manor of the town the bot stands in (never to another castle's for a better price, so the 5% fee for that never arises).
 * shortcut: a zone's monster list is cached for the run, upgrade by clearing it when the catalog reloads.
 * shortcut: with AltManorSaveAllActions on, each sale writes the castle's current list to the database on the simulation thread; upgrade by batching per tick.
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
	private final java.util.Set<Integer> _stewarded = new java.util.HashSet<>(); // castles whose current lists the steward holds (it clears them if the castle gets an owner)
	private final boolean _steward;
	private final long _stewardMs;
	private long _stewardAt;
	private boolean _onSim; // whether the manor's periods run on the sim calendar (speed above 1)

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

	/**
	 * Above speed 1 the manor's periods (modifiable, approved, the nightly maintenance) run on the sim calendar: the stock manager's own schedule and config
	 * (CastleManorManager.setSimCalendar), its real timer held, each period change the stock routine at the stock time of day of the sim clock. Back at 1x the real
	 * schedule starts again. The switch is logged once each way.
	 * shortcut: periods that pass while the speed changes are not replayed (the mode is the start-up rule's at the new clock's time of day); upgrade by running the missed changes.
	 */
	private void calendar(long now)
	{
		if (!GeneralConfig.ALLOW_MANOR)
		{
			return;
		}
		final boolean fast = LivingClock.speed() > 1;
		final CastleManorManager manor = CastleManorManager.getInstance();
		if (fast != _onSim)
		{
			_onSim = fast;
			manor.setSimCalendar(fast, now);
			LOGGER.info(fast ? ("LivingPopulation: the manor periods run on the sim calendar at " + LivingClock.speed() + "x (the stock real schedule is held).") : "LivingPopulation: the manor periods are back on the real schedule.");
		}
		if (fast)
		{
			manor.simTick(now);
		}
	}

	/**
	 * Called from the simulation's tick: the steward serves only castles nobody owns (see {@link ManorPlanner#steward}). An ownerless castle's current
	 * lists are always the steward's, so a restart or a lost castle (lists cleared in place) is stocked again; when a castle gets an owner while it still
	 * holds the steward's lists they are cleared at once, before a rollover can credit them.
	 */
	public synchronized void tick(long now)
	{
		calendar(now);
		if (!_steward || !GeneralConfig.ALLOW_MANOR)
		{
			return;
		}
		final boolean due = now >= (_stewardAt + _stewardMs);
		final CastleManorManager manor = CastleManorManager.getInstance();
		boolean refilled = false;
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
				final boolean owned = castle.getOwner() != null;
				final boolean empty = production.isEmpty() && procure.isEmpty();
				if (!owned && !empty)
				{
					_stewarded.add(id);
				}
				switch (ManorPlanner.steward(owned, empty, due, _stewarded.contains(id)))
				{
					case STOCK:
					{
						for (Seed seed : manor.getSeedsForCastle(id))
						{
							production.add(new SeedProduction(seed.getSeedId(), seed.getSeedLimit(), seed.getSeedReferencePrice(), seed.getSeedLimit()));
							procure.add(new CropProcure(seed.getCropId(), seed.getCropLimit(), STEWARD_REWARD, seed.getCropLimit(), seed.getCropReferencePrice()));
						}
						_stewarded.add(id);
						refilled = true;
						LOGGER.info("LivingPopulation: " + castle.getName() + " has no owner to set its manor: the steward stocked it with " + production.size() + " seeds and " + procure.size() + " crops.");
						break;
					}
					case REFILL:
					{
						production.forEach(sp -> sp.setAmount(sp.getStartAmount()));
						procure.forEach(cp -> cp.setAmount(cp.getStartAmount()));
						refilled = true;
						break;
					}
					case CLEAR:
					{
						production.clear();
						procure.clear();
						_stewarded.remove(id);
						LOGGER.info("LivingPopulation: " + castle.getName() + " has an owner now: the steward took its stock away.");
						break;
					}
					default:
					{
						if (owned)
						{
							_stewarded.remove(id);
						}
						break;
					}
				}
			}
			catch (UnsupportedOperationException e)
			{
				LOGGER.log(Level.FINE, "LivingPopulation: the manor lists of " + castle.getName() + " cannot be changed: " + e.getMessage());
			}
		}
		if (refilled || due)
		{
			_stewardAt = now;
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
	public boolean isSeed(int itemId)
	{
		return GeneralConfig.ALLOW_MANOR && (CastleManorManager.getInstance().getSeed(itemId) != null);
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
		final SeedProduction sold;
		try
		{
			sold = manor.getSeedProduct(castle, seedId, false);
		}
		catch (ConcurrentModificationException e)
		{
			return 0L; // a player's packet or the steward is changing the list: it buys at its next visit
		}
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
		final CropProcure crop;
		try
		{
			crop = manor.getCropProcure(castle, cropId, false);
		}
		catch (ConcurrentModificationException e)
		{
			return none;
		}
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
