package org.l2jmobius.gameserver.fermata.companion;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;

import org.l2jmobius.gameserver.data.xml.PetDataTable;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Pet;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.fermata.companion.abilities.CompanionAbilityBook;
import org.l2jmobius.gameserver.fermata.companion.abilities.CompanionKit;
import org.l2jmobius.gameserver.fermata.companion.abilities.CompanionTuning;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionState;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.stats.TraitType;
import org.l2jmobius.gameserver.taskmanagers.GameTimeTaskManager;

/**
 * A tamed companion in the world: a {@link Pet} whose identity is its roster record's capture id, never an item.
 * <ul>
 * <li>It is restored only from a sound roster record ({@link #restore}); a missing, released or corrupt record fails closed, never minting a fresh pet.</li>
 * <li>{@link #storeMe()} writes the roster through {@link CompanionService}, revision guarded and only while this incarnation still owns its record, so a late autosave can
 * never resurrect a released companion.</li>
 * <li>Death decay makes it Wounded and hunger makes it Withdrawn; neither ever destroys anything ({@link #destroyControlItem} only detaches from the world).</li>
 * <li>Rolled stats and capture traits are stat functions applied before HP and MP are restored; ability cooldown deadlines persist through swaps and relogs.</li>
 * <li>It is never mountable.</li>
 * </ul>
 */
public final class CapturedBeast extends Pet
{
	private static final CompanionLog LOGGER = new CompanionLog(CapturedBeast.class.getName());
	
	private final CompanionRecord _record;
	private final boolean _waterBound;
	
	/** Ability cooldown deadlines (epoch ms) by skill id, merged with the reuse table at every snapshot. */
	private final Map<Integer, Long> _abilityCooldowns = new ConcurrentHashMap<>();
	
	/** The roster state this incarnation leaves into; decided by the departure path (dismiss, death decay, hunger). */
	private volatile CompanionState _departure = CompanionState.STORED;
	/** True while {@link #restore} applies the record (setName then only sets the field). */
	private volatile boolean _restoring = true;
	/** A departure runs once. */
	private boolean _departed;
	
	private Future<?> _habitatTask;
	
	CapturedBeast(NpcTemplate template, Player owner, CompanionRecord record, boolean waterBound)
	{
		super(template, owner, record.getCaptureId(), (byte) record.getLevel());
		_record = record;
		_waterBound = waterBound;
	}
	
	/**
	 * Build a companion from its roster record. Fails closed: null for a missing, released or corrupt record, a record that is not stored, or a template without pet data for
	 * the record's level.
	 */
	static CapturedBeast restore(CompanionRecord record, Player owner, NpcTemplate template, boolean waterBound, long now)
	{
		if ((record == null) || (owner == null) || (template == null))
		{
			return null;
		}
		
		final String corrupt = record.validate();
		if ((corrupt != null) || (record.effectiveState(now) != CompanionState.STORED))
		{
			LOGGER.warn("Refusing to restore companion {}: {}.", record, (corrupt != null) ? corrupt : "not stored");
			return null;
		}
		
		if ((template.getId() != record.getCompanionNpcId()) || (PetDataTable.getInstance().getPetLevelData(template.getId(), record.getLevel()) == null))
		{
			LOGGER.warn("Refusing to restore companion {}: template {} is not a companion with level {} data.", record, template.getId(), record.getLevel());
			return null;
		}
		
		final CapturedBeast beast = new CapturedBeast(template, owner, record, waterBound);
		try
		{
			// Individuality first: max HP/MP already include the rolls when the stored values are applied.
			for (CompanionStatFunc func : CompanionRolls.funcs(record, record.getRolls(), record.getTraitMask(), record.getRegionId(), () -> GameTimeTaskManager.getInstance().isNight(), beast::isOwnerInParty))
			{
				beast.addStatFunc(func);
			}
			
			beast.learnPassive();
			beast.setName(isCustomName(record.getName(), template) ? record.getName() : null);
			beast.getStat().setLevel((byte) record.getLevel());
			beast.getStat().setExp(Math.max(record.getExp(), beast.getStat().getExpForLevel(record.getLevel())));
			beast.getStat().setSp(record.getSp());
			
			final double maxHp = beast.getMaxHp();
			final double maxMp = beast.getMaxMp();
			final double hp = (record.getCurHp() < 1) ? maxHp : Math.min(record.getCurHp(), maxHp);
			final double mp = Math.min(Math.max(0, record.getCurMp()), maxMp);
			beast.setCurrentHpMp(hp, mp);
			beast.setCurrentFed(record.getFed());
			
			for (Map.Entry<Integer, Long> cooldown : record.getCooldowns().entrySet())
			{
				if (cooldown.getValue() > now)
				{
					beast.restoreAbilityCooldown(cooldown.getKey(), cooldown.getValue());
				}
			}
		}
		catch (RuntimeException e)
		{
			LOGGER.error("Couldn't restore companion {}.", e, record);
			beast.getInventory().deleteMe();
			beast.stopHpMpRegeneration();
			return null;
		}
		
		beast._restoring = false;
		return beast;
	}
	
	/**
	 * Learn the family passive (its plain stat functions come from the skill row) and apply its trait resistances, which Mobius keeps on the stat object.
	 */
	private void learnPassive()
	{
		final int family = getFamilyId();
		if (!CompanionKit.isFamily(family))
		{
			return;
		}
		
		final int passiveId = CompanionKit.passive(family);
		final Skill passive = SkillData.getInstance().getSkill(passiveId, 1);
		if (passive != null)
		{
			addSkill(passive);
		}
		
		final org.l2jmobius.gameserver.model.StatSet tuning = CompanionTuning.of(passiveId);
		for (TraitType trait : TraitType.values())
		{
			// cmpTrait_<TRAIT> is the Mobius defence trait value: above 1 resists, below 1 weakens.
			final double value = tuning.getDouble("cmpTrait_" + trait.name(), 0);
			if (value > 0)
			{
				getStat().getDefenceTraits()[trait.ordinal()] *= (float) value;
				getStat().getDefenceTraitsCount()[trait.ordinal()]++;
			}
		}
	}
	
	/**
	 * @return True when the name is a player-chosen one (an unnamed companion stores its wild template name).
	 */
	static boolean isCustomName(String name, NpcTemplate template)
	{
		return (name != null) && !name.isEmpty() && !name.equals(template.getName());
	}
	
	public CompanionRecord getRecord()
	{
		return _record;
	}
	
	/**
	 * @return The roster capture id (the identity; also {@link #getControlObjectId()}).
	 */
	public int getCaptureId()
	{
		return _record.getCaptureId();
	}
	
	/**
	 * Asked per hit by the companion combat listeners: a field read.
	 * @return The family id (0-32), or -1 while the {@code Summon} constructor still builds this companion.
	 */
	public int getFamilyId()
	{
		final CompanionRecord record = _record;
		return (record == null) ? -1 : record.getFamilyId();
	}
	
	public boolean isWaterBound()
	{
		return _waterBound;
	}
	
	boolean isOwnerInParty()
	{
		final Player owner = getOwner();
		return (owner != null) && owner.isInParty();
	}
	
	@Override
	public boolean isMountable()
	{
		return false;
	}
	
	@Override
	public Item getControlItem()
	{
		// No item is ever the identity of a companion.
		return null;
	}
	
	@Override
	protected boolean usesControlItem()
	{
		return false;
	}
	
	@Override
	public void destroyControlItem(Player owner, boolean evolve)
	{
		// Never touches an inventory or the pets table: a "destroying" departure only detaches this incarnation from the world.
		if (World.getInstance().getPet(owner.getObjectId()) == this)
		{
			World.getInstance().removePet(owner.getObjectId());
		}
	}
	
	@Override
	public void storeMe()
	{
		CompanionService.getInstance().onStore(this);
	}
	
	@Override
	public void storeEffect(boolean storeEffects)
	{
		// Companion effects never persist (character_pet_skills_save is keyed by a control item).
	}
	
	@Override
	public void restoreEffects()
	{
	}
	
	@Override
	public void setName(String value)
	{
		super.setName(value);
		
		// The ordinary pet rename persists to the roster.
		if (!_restoring && (value != null))
		{
			CompanionService.getInstance().onRenamed(this, value);
		}
	}
	
	@Override
	public int getPhysicalAttackRange()
	{
		return CompanionAbilityBook.attackRange(this, super.getPhysicalAttackRange());
	}
	
	@Override
	public void deleteMe(Player owner)
	{
		// The forced departures: death decay (or a dismissed corpse) leaves Wounded, starvation leaves Withdrawn.
		if (isDead())
		{
			_departure = CompanionState.WOUNDED;
		}
		else if ((getPetLevelData() != null) && (getCurrentFed() < (0.10 * getPetLevelData().getPetMaxFeed())))
		{
			_departure = CompanionState.WITHDRAWN;
		}
		
		beforeDeparture();
		super.deleteMe(owner);
		afterDeparture();
	}
	
	@Override
	public synchronized void unSummon(Player owner)
	{
		// Mobius's feed task unsummons a starving pet here.
		if (!isDead() && (getCurrentFed() <= 0))
		{
			_departure = CompanionState.WITHDRAWN;
		}
		
		beforeDeparture();
		super.unSummon(owner);
		
		// A dead companion stays as a corpse until it decays or is dismissed (Summon.unSummon only acts on a living one).
		if (!isDead())
		{
			afterDeparture();
		}
	}
	
	/** Every departure (dismiss, death decay, hunger, logout, Olympiad, habitat, swap) enters here. */
	private void beforeDeparture()
	{
		cancelHabitatTask();
		CompanionAbilityBook.onCompanionRemoved(this);
	}
	
	private void afterDeparture()
	{
		synchronized (this)
		{
			if (_departed)
			{
				return;
			}
			
			_departed = true;
		}
		
		CompanionService.getInstance().onDetached(this, _departure);
	}
	
	/**
	 * @return True once a departure began: an autosave then only snapshots (the departure writes once).
	 */
	boolean hasRequestedRetirement()
	{
		return _departed;
	}
	
	@Override
	public boolean doDie(Creature killer)
	{
		if (!super.doDie(killer))
		{
			return false;
		}
		
		CompanionService.getInstance().onCompanionDied(this);
		return true;
	}
	
	@Override
	public void doRevive()
	{
		super.doRevive();
		CompanionService.getInstance().onCompanionRevived(this);
	}
	
	public CompanionState getDeparture()
	{
		return _departure;
	}
	
	/**
	 * Start an ability's cooldown so it persists through swaps, relogs and restarts (the abilities layer calls this when a cast starts a cooldown).
	 */
	public void startAbilityCooldown(int skillId, long durationMs)
	{
		if (durationMs > 0)
		{
			restoreAbilityCooldown(skillId, System.currentTimeMillis() + durationMs);
		}
	}
	
	void restoreAbilityCooldown(int skillId, long deadline)
	{
		_abilityCooldowns.merge(skillId, deadline, Math::max);
		
		// Every family ability has one level and casts at level 1: disable it, so the ordinary reuse check agrees.
		final Skill skill = SkillData.getInstance().getSkill(skillId, 1);
		if (skill != null)
		{
			disableSkill(skill, deadline - System.currentTimeMillis());
		}
	}
	
	public long getAbilityCooldownRemaining(int skillId)
	{
		return Math.max(0, _abilityCooldowns.getOrDefault(skillId, 0L) - System.currentTimeMillis());
	}
	
	/**
	 * @return The live ability cooldown deadlines still running.
	 */
	Map<Integer, Long> cooldownDeadlines(int[] skillIds, long now)
	{
		final Map<Integer, Long> deadlines = new TreeMap<>();
		for (int skillId : skillIds)
		{
			final long deadline = _abilityCooldowns.getOrDefault(skillId, 0L);
			if (deadline > now)
			{
				deadlines.put(skillId, deadline);
			}
		}
		
		return deadlines;
	}
	
	synchronized void setHabitatTask(Future<?> task)
	{
		if (_habitatTask != null)
		{
			_habitatTask.cancel(false);
		}
		
		_habitatTask = task;
	}
	
	synchronized void cancelHabitatTask()
	{
		if (_habitatTask != null)
		{
			_habitatTask.cancel(false);
			_habitatTask = null;
		}
	}
	
	synchronized boolean hasHabitatTask()
	{
		return _habitatTask != null;
	}
}
