package org.l2jmobius.gameserver.fermata.companion;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.fermata.companion.CompanionLog;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.fermata.companion.CompanionStore.CompanionStoreException;
import org.l2jmobius.gameserver.fermata.companion.abilities.CompanionAbilityBook;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionApi;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionOp;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionReason;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionRequest;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionState;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionViews;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.data.holders.PetLevelData;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.data.xml.PetDataTable;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.model.actor.enums.creature.Race;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.managers.IdManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.GrandBoss;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.spawns.Spawn;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.stats.BaseStat;
import org.l2jmobius.gameserver.taskmanagers.GameTimeTaskManager;

/**
 * The companion core: the per-session roster cache, every roster transition, the {@link CompanionApi.Requests} implementation, the Tame Beast,
 * Beast Lore and Call Companion skills, the companion lifecycle callbacks, the Animal Tamer grant and Beast Herder treatment.
 * <p>
 * Performance: no world scans and no per-tick work. A roster is loaded once at world entry and dropped at logout (bounded by online players, three records each). The
 * database is written only on durable transitions (capture, release, departure, death, revival, rename, feed, treatment, the grant) and on the existing pet autosave.
 * The only timers are one-shot: a Wounded recovery per wounded companion of an online owner and a habitat grace while a water-bound companion's owner is out of water.
 * </p>
 */
public final class CompanionService implements CompanionApi.Requests
{
	private static final CompanionLog LOGGER = new CompanionLog(CompanionService.class.getName());

	/** {@code u16 family_id} for "no family" in Inspect. */
	public static final int NO_FAMILY = 0xFFFF;

	/** A pending Call older than its cast plus this slack is considered abandoned. */
	private static final long PENDING_CALL_SLACK_MS = 5000;

	/** Schedules one-shot work; tests run without the thread pool. */
	@FunctionalInterface
	interface Scheduler
	{
		Future<?> schedule(Runnable task, long delayMs);
	}

	/**
	 * What a capture commit needs, gathered from the world before the wild incarnation is removed.
	 * @param wildNpcId : The wild template id (the appearance).
	 * @param companionNpcId : The companion template id.
	 * @param familyId : The family id.
	 * @param name : The wild template name (the companion's starting name).
	 * @param level : The companion level (wild level capped at the owner's).
	 * @param traits : The capture conditions.
	 * @param maxHp : The template max HP at that level (0 when unknown).
	 * @param maxMp : The template max MP at that level (0 when unknown).
	 * @param maxMeal : The template food capacity at that level (0 when unknown).
	 */
	public record CaptureSpec(int wildNpcId, int companionNpcId, int familyId, String name, int level, CompanionRolls.TraitFacts traits, double maxHp, double maxMp, int maxMeal)
	{
	}

	/**
	 * @param reason : OK, or the refusal.
	 * @param record : The new companion when OK.
	 */
	public record CaptureResult(CompanionReason reason, CompanionRecord record)
	{
	}

	/**
	 * A live companion's persisted values at one moment.
	 */
	public record BeastSnapshot(int level, long exp, int sp, double curHp, double curMp, int fed, int maxHp, int maxMp, int maxMeal, Map<Integer, Long> cooldowns)
	{
	}

	private final CompanionStore _store;
	private final IntSupplier _ids;
	private final LongSupplier _clock;
	private final Supplier<RandomGenerator> _random;
	private final CompanionFamilies _families;
	private final CompanionRegions _regions;
	private final IntFunction<NpcTemplate> _templates;
	private final Scheduler _scheduler;

	private final Map<Integer, CompanionRoster> _rosters = new ConcurrentHashMap<>();
	
	/** The last time each online roster holder dealt or took damage (Mobius has no public last-combat time; its attack stance lasts 15 s). */
	private final Map<Integer, Long> _lastCombat = new ConcurrentHashMap<>();
	
	/** A targeted ability must aim at a creature within the client's view. */
	private static final int TARGET_KNOWN_RANGE = 6000;

	CompanionService(CompanionStore store, IntSupplier ids, LongSupplier clock, Supplier<RandomGenerator> random, CompanionFamilies families, CompanionRegions regions, IntFunction<NpcTemplate> templates, Scheduler scheduler)
	{
		_store = store;
		_ids = ids;
		_clock = clock;
		_random = random;
		_families = families;
		_regions = regions;
		_templates = templates;
		_scheduler = scheduler;
	}

	public static CompanionService getInstance()
	{
		return SingletonHolder.INSTANCE;
	}

	private static class SingletonHolder
	{
		protected static final CompanionService INSTANCE = new CompanionService(new JdbcCompanionStore(), () -> IdManager.getInstance().getNextId(), System::currentTimeMillis, ThreadLocalRandom::current, new CompanionFamilies(), new CompanionRegions(), CompanionService::companionTemplate, ThreadPool::schedule);
	}

	/**
	 * @return The pet data of a companion template at a level, or null.
	 */
	private static PetLevelData petData(NpcTemplate template, int level)
	{
		return (template == null) ? null : PetDataTable.getInstance().getPetLevelData(template.getId(), level);
	}
	
	private static NpcTemplate companionTemplate(int npcId)
	{
		final NpcTemplate template = NpcData.getInstance().getTemplate(npcId);
		return ((template != null) && (PetDataTable.getInstance().getPetData(npcId) != null)) ? template : null;
	}

	/**
	 * Load the family and region tables and check every tameable member's companion template. Called once at server start, after NPC data.
	 */
	public void start()
	{
		_families.load();
		_regions.load();
		CompanionPetData.load();

		int missing = 0;
		for (CompanionFamilies.Family family : _families.getFamilies())
		{
			for (CompanionFamilies.Member member : family.getMembers())
			{
				final NpcTemplate template = _templates.apply(member.companionNpcId());
				if (template == null || petData(template, 81) == null || petData(template, 1) == null)
				{
					missing++;
					LOGGER.warn("Companion template {} for wild {} is missing, not a CapturedBeast or lacks 81 levels of pet data.", member.companionNpcId(), member.wildNpcId());
				}
			}
		}
		if (missing > 0)
		{
			LOGGER.warn("{} companion templates are unusable; their beasts cannot be called.", missing);
		}
	}

	public CompanionFamilies families()
	{
		return _families;
	}

	public CompanionRegions regions()
	{
		return _regions;
	}

	/**
	 * @param charId : A character id.
	 * @return The session roster, or null when the character is offline or its roster failed to load.
	 */
	public CompanionRoster getRoster(int charId)
	{
		return _rosters.get(charId);
	}

	// --------------------------------------------------------------------------------------------
	// Session lifecycle
	// --------------------------------------------------------------------------------------------

	/**
	 * Read a character's roster from storage. Corrupt rows are logged and left untouched in storage but never loaded (fail closed); an elapsed Wounded rest is settled.
	 * @param charId : The character.
	 * @return The roster.
	 * @throws CompanionStoreException on a storage failure.
	 */
	CompanionRoster loadRoster(int charId) throws CompanionStoreException
	{
		final CompanionStore.Loaded loaded = _store.load(charId);
		final long seed = loaded.rows().stream().mapToLong(CompanionRecord.Row::revision).max().orElse(0) + 1;
		final CompanionRoster roster = new CompanionRoster(charId, loaded.granted(), loaded.lastCaptureAt(), seed);
		final long now = _clock.getAsLong();

		synchronized (roster)
		{
			for (CompanionRecord.Row row : loaded.rows())
			{
				final CompanionRecord record = CompanionRecord.fromRow(roster, row);
				final String corrupt = record.validate();
				if (corrupt != null || record.isReleased() || record.getCharId() != charId)
				{
					LOGGER.warn("Ignoring corrupt companion row {} of character {}: {}.", row.captureId(), charId, (corrupt != null) ? corrupt : "wrong owner or released");
					continue;
				}

				if (roster.get(record.getCaptureId()) != null || roster.records().stream().anyMatch(r -> r.slot == record.slot))
				{
					LOGGER.warn("Ignoring companion row {} of character {}: slot {} is taken.", row.captureId(), charId, row.slot());
					continue;
				}

				refreshMaxima(record);
				roster.put(record);
				settleRecovery(record, now);
			}
		}
		return roster;
	}

	/**
	 * World entry: load the roster, sync the tamer skills, push the roster. One indexed read per login.
	 * @param player : The entering player.
	 */
	public void onEnterWorld(Player player)
	{
		if (!FermataConfig.COMPANIONS_ENABLED)
		{
			syncTamerSkills(player);
			return;
		}

		final CompanionRoster roster;
		try
		{
			roster = loadRoster(player.getObjectId());
		}
		catch (CompanionStoreException e)
		{
			LOGGER.error("Couldn't load the companion roster of {}.", e, player.getName());
			return;
		}

		_rosters.put(player.getObjectId(), roster);
		syncTamerSkills(player);

		for (CompanionRecord record : roster.records())
		{
			scheduleRecovery(player.getObjectId(), record);
		}

		pushRoster(player);
	}

	/**
	 * Logout: drop the session roster (every companion is stored by then; the call cooldown resets with the session).
	 * @param player : The leaving player.
	 */
	public void onLogout(Player player)
	{
		_rosters.remove(player.getObjectId());
		_lastCombat.remove(player.getObjectId());
	}

	/**
	 * Teach or remove Tame Beast and Beast Lore to match the Animal Tamer flag. The skills are never stored per class: the flag in {@code companion_tamers} is the
	 * authority, so subclass changes and relogs re-sync from it.
	 * @param player : The player.
	 */
	public void syncTamerSkills(Player player)
	{
		final CompanionRoster roster = _rosters.get(player.getObjectId());
		final boolean granted = FermataConfig.COMPANIONS_ENABLED && roster != null && roster.isTamer();

		boolean changed = false;
		for (int skillId : CompanionSkills.TAMER_SKILLS)
		{
			final boolean known = player.getKnownSkill(skillId) != null;
			if (granted && !known)
			{
				final Skill skill = SkillData.getInstance().getSkill(skillId, 1);
				if (skill != null)
				{
					player.addSkill(skill, false);
					changed = true;
				}
			}
			else if (!granted && known)
			{
				player.removeSkill(player.getKnownSkill(skillId), false);
				changed = true;
			}
		}

		if (changed)
		{
			player.sendSkillList();
		}
	}

	// --------------------------------------------------------------------------------------------
	// Requests
	// --------------------------------------------------------------------------------------------

	@Override
	public void handle(Player player, CompanionRequest request)
	{
		if (player == null || request == null || request.op() == null)
		{
			return;
		}

		CompanionReason reason;
		try
		{
			if (!FermataConfig.COMPANIONS_ENABLED)
			{
				reason = CompanionReason.INTERNAL;
			}
			else
			{
				reason = switch (request.op())
				{
					case ROSTER -> handleRoster(player, request);
					case CALL -> handleCall(player, request);
					case DISMISS -> handleDismiss(player, request);
					case RELEASE -> handleRelease(player, request);
					case ABILITY -> handleAbility(player, request);
					case FEED -> handleFeed(player, request);
				};
			}
		}
		catch (RuntimeException e)
		{
			LOGGER.error("Companion request {} of {} failed.", e, request.op(), player.getName());
			reason = CompanionReason.INTERNAL;
		}

		// A null reason means the result follows later (an accepted Call answers when its cast ends).
		if (reason != null)
		{
			result(player, request.opId(), request.op(), reason, request.captureId());
		}
	}

	private CompanionRoster rosterOf(Player player)
	{
		return _rosters.get(player.getObjectId());
	}

	private CompanionReason handleRoster(Player player, CompanionRequest request)
	{
		final CompanionRoster roster = rosterOf(player);
		if (roster == null)
		{
			return CompanionReason.INTERNAL;
		}

		CompanionApi.output().roster(player, request.opId(), rosterView(roster, player));
		return CompanionReason.OK;
	}

	private CompanionReason handleCall(Player player, CompanionRequest request)
	{
		final CompanionRoster roster = rosterOf(player);
		if (roster == null)
		{
			return CompanionReason.INTERNAL;
		}

		final long now = _clock.getAsLong();
		expireAbandonedCall(player, roster, now);

		final CompanionReason reason = acceptCall(roster, request.opId(), request.captureId(), request.rosterRevision(), callFacts(player, roster, request.captureId(), request.rosterRevision(), now), now);
		if (reason != CompanionReason.OK)
		{
			return reason;
		}

		// The cast runs outside the roster monitor; its completion summons (completeCall) and answers this op.
		final Skill skill = SkillData.getInstance().getSkill(CompanionSkills.CALL_COMPANION, 1);
		if (skill != null)
		{
			player.setTarget(player);
			player.getAI().setIntention(Intention.CAST, skill, player);
		}

		if (skill == null || !player.isCastingNow() || player.getLastSkillCast() != skill)
		{
			takePendingCall(roster, request.opId());
			return (skill == null) ? CompanionReason.INTERNAL : CompanionReason.BUSY;
		}
		return null;
	}

	/**
	 * Gather the world facts of a Call.
	 */
	private CompanionRules.CallFacts callFacts(Player player, CompanionRoster roster, int captureId, long revision, long now)
	{
		final Long lastCombat = _lastCombat.get(player.getObjectId());
		final long msSinceCombat = (lastCombat == null) ? Long.MAX_VALUE : now - lastCombat;
		final boolean ownerBusy = player.isAlikeDead() || player.isCastingNow() || player.isAttackingNow() || !player.isOnline() || player.isTeleporting() || player.isSitting();

		synchronized (roster)
		{
			final CompanionRecord record = roster.get(captureId);
			final CompanionFamilies.Family family = (record == null) ? null : _families.getFamily(record.getFamilyId());
			return new CompanionRules.CallFacts(roster.tamer, roster.size() > 0, revision == roster.revision, record != null, (record == null) ? null : record.effectiveState(now), record != null && (record.active != null || record.summoning), player.isInOlympiadMode(), player.isMounted(), player.hasSummon(), ownerBusy, roster.callCooldownRemaining(now), msSinceCombat, family != null && family.isWaterBound(), player.isInsideZone(ZoneId.WATER));
		}
	}

	/**
	 * Validate a Call and, when allowed, register it as the roster's pending call.
	 * @param roster : The roster.
	 * @param opId : The request op id.
	 * @param captureId : The companion.
	 * @param revision : The roster revision the client echoed.
	 * @param facts : The world facts (their revision flag is recomputed under the monitor).
	 * @param now : Epoch ms.
	 * @return OK when the call is pending, otherwise the refusal.
	 */
	CompanionReason acceptCall(CompanionRoster roster, long opId, int captureId, long revision, CompanionRules.CallFacts facts, long now)
	{
		synchronized (roster)
		{
			final CompanionRecord record = roster.get(captureId);
			if (record != null)
			{
				settleRecovery(record, now);
			}

			final CompanionRules.CallFacts current = new CompanionRules.CallFacts(roster.tamer, roster.size() > 0, revision == roster.revision, record != null, (record == null) ? null : record.effectiveState(now), record != null && (record.active != null || record.summoning), facts.inOlympiad(), facts.mounted(), facts.hasSummon(), facts.ownerBusy() || roster.pendingCall != null, roster.callCooldownRemaining(now), facts.msSinceCombat(), facts.waterBound(), facts.inWater());
			final CompanionReason reason = CompanionRules.checkCall(current, FermataConfig.OUT_OF_COMBAT_SECONDS * 1000L);
			if (reason == CompanionReason.OK)
			{
				roster.pendingCall = new CompanionRoster.PendingCall(opId, captureId, now);
			}
			return reason;
		}
	}

	private static CompanionRoster.PendingCall takePendingCall(CompanionRoster roster, long opId)
	{
		synchronized (roster)
		{
			final CompanionRoster.PendingCall pending = roster.pendingCall;
			if (pending != null && (opId == 0 || pending.opId() == opId))
			{
				roster.pendingCall = null;
				return pending;
			}
			return null;
		}
	}

	private void expireAbandonedCall(Player player, CompanionRoster roster, long now)
	{
		final CompanionRoster.PendingCall pending;
		synchronized (roster)
		{
			pending = roster.pendingCall;
			if (pending == null || now - pending.acceptedAt() < FermataConfig.CALL_CAST_MS + PENDING_CALL_SLACK_MS)
			{
				return;
			}
			roster.pendingCall = null;
		}
		result(player, pending.opId(), CompanionOp.CALL, CompanionReason.INTERRUPTED, pending.captureId());
	}

	/**
	 * Call Companion finished: re-check everything (slot, mount, deletion, state, habitat), restore the companion from its record and summon it.
	 * @param player : The caster.
	 */
	void completeCall(Player player)
	{
		final CompanionRoster roster = rosterOf(player);
		if (roster == null)
		{
			return;
		}

		final CompanionRoster.PendingCall pending = takePendingCall(roster, 0);
		if (pending == null)
		{
			return;
		}

		final long now = _clock.getAsLong();
		final CompanionRecord record;
		final boolean waterBound;
		CompanionReason reason = CompanionReason.OK;
		synchronized (roster)
		{
			record = roster.get(pending.captureId());
			if (record != null)
			{
				settleRecovery(record, now);
			}

			final CompanionFamilies.Family family = (record == null) ? null : _families.getFamily(record.getFamilyId());
			waterBound = family != null && family.isWaterBound();

			if (!roster.tamer)
			{
				reason = CompanionReason.DORMANT;
			}
			else if (record == null)
			{
				reason = CompanionReason.NOT_FOUND;
			}
			else if (record.active != null || record.summoning || player.hasSummon() || World.getInstance().getPet(player.getObjectId()) != null)
			{
				reason = CompanionReason.HAS_SUMMON;
			}
			else if (player.isMounted())
			{
				reason = CompanionReason.MOUNTED;
			}
			else if (player.isInOlympiadMode())
			{
				reason = CompanionReason.OLYMPIAD;
			}
			else if (!player.isOnline() || player.isAlikeDead())
			{
				reason = CompanionReason.INTERRUPTED;
			}
			else if (record.effectiveState(now) == CompanionState.WOUNDED)
			{
				reason = CompanionReason.WOUNDED;
			}
			else if (record.effectiveState(now) == CompanionState.WITHDRAWN)
			{
				reason = CompanionReason.WITHDRAWN;
			}
			else if (record.effectiveState(now) != CompanionState.STORED)
			{
				reason = CompanionReason.NOT_STORED;
			}
			else if (waterBound && !player.isInsideZone(ZoneId.WATER))
			{
				reason = CompanionReason.HABITAT;
			}
			else
			{
				record.summoning = true;
			}
		}

		if (reason == CompanionReason.OK)
		{
			try
			{
				reason = summon(player, roster, record, waterBound, now);
			}
			catch (RuntimeException e)
			{
				LOGGER.error("Couldn't call companion {} of {}.", e, pending.captureId(), player.getName());
				abandonIncarnation(player, roster, record);
				reason = CompanionReason.INTERNAL;
			}
		}

		result(player, pending.opId(), CompanionOp.CALL, reason, pending.captureId());
		pushRoster(player);
		if (reason == CompanionReason.OK)
		{
			pushAbilities(player);
		}
	}

	/**
	 * Undo a call that failed after the companion was attached: detach it from the roster, the owner and the world registry, and discard it. The record stays
	 * Stored with its last saved values.
	 * @param player : The owner.
	 * @param roster : The owner's roster.
	 * @param record : The record being called.
	 */
	private void abandonIncarnation(Player player, CompanionRoster roster, CompanionRecord record)
	{
		final CapturedBeast beast;
		synchronized (roster)
		{
			record.summoning = false;
			beast = record.active;
			if (beast != null)
			{
				record.active = null;
				roster.bump();
			}
		}

		if (beast == null)
		{
			return;
		}

		try
		{
			if (player.getSummon() == beast)
			{
				player.setPet(null);
			}
			World.getInstance().removePet(player.getObjectId());
			if (beast.isSpawned())
			{
				beast.decayMe();
			}
			beast.getStatus().stopHpMpRegeneration();
			beast.getInventory().deleteMe();
		}
		catch (RuntimeException e)
		{
			LOGGER.error("Couldn't discard the failed companion incarnation {} of {}.", e, beast.getObjectId(), player.getName());
		}
	}

	private CompanionReason summon(Player player, CompanionRoster roster, CompanionRecord record, boolean waterBound, long now)
	{
		CapturedBeast beast = null;
		boolean attached = false;
		try
		{
			beast = CapturedBeast.restore(record, player, _templates.apply(record.getCompanionNpcId()), waterBound, now);
			if (beast == null)
			{
				return CompanionReason.INTERNAL;
			}

			// Honour the world registry: one pet per owner.
			if (World.getInstance().getPet(player.getObjectId()) != null)
			{
				return CompanionReason.HAS_SUMMON;
			}
			
			World.getInstance().addPet(player.getObjectId(), beast);

			player.setPet(beast);

			if (player.getSummon() != beast || !player.isOnline())
			{
				if (player.getSummon() == beast)
				{
					player.setPet(null);
				}
				World.getInstance().removePet(player.getObjectId());
				return CompanionReason.INTERRUPTED;
			}

			synchronized (roster)
			{
				record.active = beast;
				roster.bump();
			}
			attached = true;
		}
		finally
		{
			synchronized (roster)
			{
				record.summoning = false;
			}
			if (!attached && beast != null)
			{
				// A discarded incarnation hands any restored pet-inventory items back to the owner, as a failed stock pet restore does.
				beast.getStatus().stopHpMpRegeneration();
				beast.getInventory().deleteMe();
			}
		}

		beast.setRunning();
		beast.setTitle(player.getName());
		beast.startFeed();
		
		final double angle = Math.toRadians(player.getHeading() / 182.044444444);
		final Location wanted = new Location(player.getX() + (int) (40 * Math.cos(angle)), player.getY() + (int) (40 * Math.sin(angle)), player.getZ());
		final Location spawnLoc = GeoEngine.getInstance().getValidLocation(player, wanted);
		beast.spawnMe(spawnLoc.getX(), spawnLoc.getY(), spawnLoc.getZ());
		beast.setFollowStatus(true);

		// The abilities layer opens the family's passive hooks for it now (every departure tells it through CapturedBeast).
		CompanionAbilityBook.onCompanionSummoned(beast);
		return CompanionReason.OK;
	}

	private CompanionReason handleDismiss(Player player, CompanionRequest request)
	{
		if (!(player.getSummon() instanceof CapturedBeast beast) || beast.getCaptureId() != request.captureId())
		{
			return CompanionReason.NOT_FOUND;
		}

		// A corpse goes straight to Wounded.
		if (beast.isDead())
		{
			beast.deleteMe(player);
			return CompanionReason.OK;
		}

		if (beast.isAttackingNow() || beast.isInCombat())
		{
			return CompanionReason.IN_COMBAT;
		}

		beast.unSummon(player);
		return CompanionReason.OK;
	}

	private CompanionReason handleRelease(Player player, CompanionRequest request)
	{
		final CompanionRoster roster = rosterOf(player);
		if (roster == null)
		{
			return CompanionReason.INTERNAL;
		}

		final CompanionReason reason = release(roster, request.captureId(), request.rosterRevision(), request.confirmName());
		if (reason == CompanionReason.OK)
		{
			pushRoster(player);
		}
		return reason;
	}

	/**
	 * Release a stored companion for good: the row becomes a tombstone that keeps its capture id.
	 * @param roster : The roster.
	 * @param captureId : The companion.
	 * @param revision : The roster revision the client echoed.
	 * @param typedName : The exact name the player typed.
	 * @return OK, or the refusal.
	 */
	CompanionReason release(CompanionRoster roster, int captureId, long revision, String typedName)
	{
		final long now = _clock.getAsLong();
		synchronized (roster)
		{
			final CompanionRecord record = roster.get(captureId);
			if (record != null)
			{
				settleRecovery(record, now);
			}

			final CompanionReason reason = CompanionRules.checkRelease(record != null, revision == roster.revision, (record == null) ? null : record.effectiveState(now), record != null && (record.active != null || record.summoning || record.busy), (record == null) ? null : record.displayName(), typedName);
			if (reason != CompanionReason.OK)
			{
				return reason;
			}

			try
			{
				if (!_store.release(record.getCaptureId(), record.revision))
				{
					return CompanionReason.STALE_REVISION;
				}
			}
			catch (CompanionStoreException e)
			{
				LOGGER.error("Couldn't release companion {}.", e, record);
				return CompanionReason.INTERNAL;
			}

			record.state = CompanionState.RELEASED;
			record.revision++;
			roster.remove(record);
			roster.bump();
			return CompanionReason.OK;
		}
	}

	private CompanionReason handleAbility(Player player, CompanionRequest request)
	{
		final CompanionRoster roster = rosterOf(player);
		if (roster == null)
		{
			return CompanionReason.INTERNAL;
		}

		if (!roster.isTamer())
		{
			return roster.isDormant() ? CompanionReason.DORMANT : CompanionReason.NOT_TAMER;
		}

		if (!(player.getSummon() instanceof CapturedBeast beast))
		{
			return CompanionReason.NOT_FOUND;
		}

		if (beast.getObjectId() != request.petObjectId() || beast.getRecord().getRoster() != roster || beast.getRecord().active != beast)
		{
			return CompanionReason.STALE_INCARNATION;
		}

		if (beast.isDead())
		{
			return CompanionReason.WOUNDED;
		}

		final CompanionApi.AbilityBook book = CompanionApi.abilities();
		if (book == null)
		{
			return CompanionReason.INTERNAL;
		}

		boolean known = false;
		for (int skillId : book.activeSkills(beast.getFamilyId()))
		{
			known |= skillId == request.skillId();
		}
		if (!known)
		{
			return CompanionReason.NOT_FOUND;
		}

		WorldObject target = null;
		if (request.targetObjectId() == 0)
		{
			target = player.getTarget();
		}
		else
		{
			final WorldObject object = World.getInstance().findObject(request.targetObjectId());
			if (!(object instanceof Creature creature) || !creature.isSpawned() || !player.isInsideRadius3D(creature, TARGET_KNOWN_RANGE))
			{
				return CompanionReason.NO_TARGET;
			}
			target = object;
		}

		final CompanionReason reason = book.cast(player, beast, request.skillId(), target, request.ctrl(), request.shift());
		return (reason == null) ? CompanionReason.INTERNAL : reason;
	}

	private CompanionReason handleFeed(Player player, CompanionRequest request)
	{
		final CompanionRoster roster = rosterOf(player);
		if (roster == null)
		{
			return CompanionReason.INTERNAL;
		}

		final Item item = player.getInventory().getItemByObjectId(request.itemObjectId());
		final CompanionReason reason = beginFeed(roster, request.captureId(), (item == null) ? 0 : item.getId());
		if (reason != CompanionReason.OK)
		{
			return reason;
		}

		// Inventory work never runs under the roster monitor (it is a leaf lock).
		final boolean consumed = player.destroyItem(ItemProcessType.FEE, item, 1, null, true);
		final CompanionReason done = completeFeed(roster, request.captureId(), consumed);
		if (done == CompanionReason.OK)
		{
			pushRoster(player);
		}
		return done;
	}

	/**
	 * First half of Feed: a Withdrawn companion and one of its family's foods; marks the record busy.
	 * @param roster : The roster.
	 * @param captureId : The companion.
	 * @param itemId : The offered item's template id (0 when the item is missing).
	 * @return OK when the food may be consumed.
	 */
	CompanionReason beginFeed(CompanionRoster roster, int captureId, int itemId)
	{
		final long now = _clock.getAsLong();
		synchronized (roster)
		{
			final CompanionRecord record = roster.get(captureId);
			if (record == null)
			{
				return CompanionReason.NOT_FOUND;
			}

			if (record.active != null || record.summoning || record.busy || record.effectiveState(now) != CompanionState.WITHDRAWN)
			{
				return CompanionReason.TARGET_INVALID;
			}

			final CompanionFamilies.Family family = _families.getFamily(record.getFamilyId());
			final boolean food = (family != null) ? family.isFood(itemId) : (itemId == CompanionFamilies.DEFAULT_FOOD1 || itemId == CompanionFamilies.DEFAULT_FOOD2);
			if (!food)
			{
				return CompanionReason.TARGET_INVALID;
			}

			record.busy = true;
			return CompanionReason.OK;
		}
	}

	/**
	 * Second half of Feed: a consumed food returns the companion to Stored with a full food gauge.
	 * @param roster : The roster.
	 * @param captureId : The companion.
	 * @param consumed : The food item was consumed.
	 * @return OK, or the refusal.
	 */
	CompanionReason completeFeed(CompanionRoster roster, int captureId, boolean consumed)
	{
		synchronized (roster)
		{
			final CompanionRecord record = roster.get(captureId);
			if (record == null)
			{
				return CompanionReason.NOT_FOUND;
			}

			record.busy = false;
			if (!consumed)
			{
				return CompanionReason.TARGET_INVALID;
			}

			final int fed = record.fed;
			record.state = CompanionState.STORED;
			record.fed = (record.maxMeal > 0) ? record.maxMeal : Integer.MAX_VALUE / 2;
			if (!persist(record))
			{
				// The food is gone (logged); keep memory equal to storage.
				LOGGER.error("Companion {} ate but its Stored state could not be saved.", null, record);
				record.state = CompanionState.WITHDRAWN;
				record.fed = fed;
				return CompanionReason.INTERNAL;
			}
			roster.bump();
			return CompanionReason.OK;
		}
	}

	// --------------------------------------------------------------------------------------------
	// Capture
	// --------------------------------------------------------------------------------------------

	/**
	 * Gather Tame Beast's facts for one tamer and target.
	 * @param tamer : The tamer.
	 * @param target : The target.
	 * @param claimedByOther : Another tamer's live claim holds the target.
	 * @return The facts.
	 */
	CompanionRules.TameFacts tameFacts(Player tamer, Creature target, boolean claimedByOther)
	{
		final CompanionRoster roster = rosterOf(tamer);
		final long now = _clock.getAsLong();
		final boolean tamerFlag = roster != null && roster.isTamer();
		final boolean entries = roster != null && roster.size() > 0;

		if (!(target instanceof Monster monster))
		{
			return new CompanionRules.TameFacts(tamerFlag, entries, false, false, false, null, false, false, tamer.getLevel(), 0, roster == null || roster.isFull(), tamer.hasSummon(), 0, 100, false);
		}

		final Race race = monster.getTemplate().getRace();
		final Npc master = monster.getLeader();
		final boolean bossOrMinion = monster.isRaid() || (monster instanceof GrandBoss) || monster.isRaidMinion() || ((master != null) && (master.isRaid() || (master instanceof GrandBoss)));
		return new CompanionRules.TameFacts(tamerFlag, entries, true, !monster.isDead() && monster.isSpawned(), race == Race.ANIMAL || race == Race.BEAST, _families.getByWild(monster.getId()), bossOrMinion, isNaturalSpawn(monster), tamer.getLevel(), monster.getLevel(), roster == null || roster.isFull(), tamer.hasSummon(), (roster == null) ? 0 : roster.captureCooldownRemaining(now, FermataConfig.CAPTURE_COOLDOWN_SECONDS * 1000L), monster.getCurrentHp() * 100 / monster.getMaxHp(), claimedByOther);
	}

	/**
	 * @return True when that tamer is channelling Tame Beast at that monster now.
	 */
	private static boolean isChannelling(int tamerId, Monster monster)
	{
		final Player player = World.getInstance().getPlayer(tamerId);
		if ((player == null) || !player.isCastingNow() || (player.getTarget() != monster))
		{
			return false;
		}

		final Skill skill = player.getLastSkillCast();
		return (skill != null) && (skill.getId() == CompanionSkills.TAME_BEAST);
	}

	/**
	 * @param npc : A creature.
	 * @return True while a tamer's Tame Beast channel holds it. FERMATA-ADAPT: splitting and replenishing AI scripts should ask this; this pack's scripts live outside this tree.
	 */
	public static boolean isCaptureInProgress(Npc npc)
	{
		return npc instanceof Monster monster && TameClaims.isHeld(monster, System.currentTimeMillis(), CompanionService::isChannelling);
	}

	/**
	 * Cast-start checks of the core skills (called by {@code PlayerCast.canCast} after movement, before the cast).
	 * @param player : The caster.
	 * @param target : The target.
	 * @param skill : Tame Beast, Beast Lore or Call Companion.
	 * @return True when the cast may start.
	 */
	public boolean canCast(Player player, Creature target, Skill skill)
	{
		if (!FermataConfig.COMPANIONS_ENABLED)
		{
			return false;
		}

		switch (skill.getId())
		{
			case CompanionSkills.TAME_BEAST:
			{
				final CompanionReason reason = CompanionRules.checkTame(tameFacts(player, target, false), FermataConfig.TAME_WEAKEN_PERCENT, FermataConfig.TAME_LEVEL_GAP);
				if (reason != CompanionReason.OK)
				{
					player.sendMessage(describe(reason));
					return false;
				}

				// The first tamer to start the channel reserves the target until it ends.
				if (!TameClaims.tryClaim((Monster) target, player.getObjectId(), _clock.getAsLong(), CompanionService::isChannelling))
				{
					player.sendMessage(describe(CompanionReason.CLAIMED_BY_OTHER));
					return false;
				}
				return true;
			}
			case CompanionSkills.BEAST_LORE:
				if (!(target instanceof Npc))
				{
					player.sendMessage(describe(CompanionReason.TARGET_INVALID));
					return false;
				}
				return true;

			case CompanionSkills.CALL_COMPANION:
			{
				// Only a Call request starts this cast.
				final CompanionRoster roster = rosterOf(player);
				return roster != null && roster.getPendingCall() != null;
			}
			default:
				return true;
		}
	}

	/**
	 * A cast stopped before it finished (interruption, movement, disabling effect).
	 * @param player : The caster.
	 * @param skill : The skill that was being cast.
	 * @param target : Its target.
	 */
	public void onCastStopped(Player player, Skill skill, Creature target)
	{
		if (skill.getId() == CompanionSkills.TAME_BEAST)
		{
			if (target instanceof Monster monster)
			{
				TameClaims.release(monster, player.getObjectId());
			}
		}
		else if (skill.getId() == CompanionSkills.CALL_COMPANION)
		{
			final CompanionRoster roster = rosterOf(player);
			final CompanionRoster.PendingCall pending = (roster == null) ? null : takePendingCall(roster, 0);
			if (pending != null)
			{
				result(player, pending.opId(), CompanionOp.CALL, CompanionReason.INTERRUPTED, pending.captureId());
			}
		}
	}

	/**
	 * A core skill landed (skill handler).
	 * @param player : The caster.
	 * @param skill : The skill.
	 * @param targets : Its targets.
	 */
	public void onSkillLanded(Player player, Skill skill, List<WorldObject> targets)
	{
		final WorldObject target = ((targets == null) || targets.isEmpty()) ? null : targets.get(0);
		switch (skill.getId())
		{
			case CompanionSkills.TAME_BEAST -> completeTame(player, target);
			case CompanionSkills.BEAST_LORE -> inspect(player, target);
			case CompanionSkills.CALL_COMPANION -> completeCall(player);
			default ->
			{
			}
		}
	}

	/**
	 * Tame Beast finished: re-check everything, then commit the capture.
	 * @param tamer : The tamer.
	 * @param target : The target.
	 */
	void completeTame(Player tamer, WorldObject target)
	{
		if (!(target instanceof Monster monster))
		{
			tamer.sendMessage(describe(CompanionReason.TARGET_INVALID));
			return;
		}

		final int objectId = monster.getObjectId();
		final CompanionRoster roster = rosterOf(tamer);
		try
		{
			if (roster == null)
			{
				tamer.sendMessage(describe(CompanionReason.INTERNAL));
				return;
			}

			if (!TameClaims.holds(monster, tamer.getObjectId()))
			{
				tamer.sendMessage(describe(CompanionReason.CLAIMED_BY_OTHER));
				return;
			}

			final CompanionRules.TameFacts facts = tameFacts(tamer, monster, false);
			CompanionReason reason = CompanionRules.checkTame(facts, FermataConfig.TAME_WEAKEN_PERCENT, FermataConfig.TAME_LEVEL_GAP);
			if (reason != CompanionReason.OK)
			{
				tamer.sendMessage(describe(reason));
				return;
			}

			final CompanionFamilies.Member member = facts.member();
			final NpcTemplate template = _templates.apply(member.companionNpcId());
			final int level = CompanionRules.companionLevel(monster.getLevel(), tamer.getLevel());
			final PetLevelData data = (template == null) ? null : petData(template, level);
			if (data == null)
			{
				LOGGER.warn("Companion template {} for wild {} has no level {} data; capture refused.", member.companionNpcId(), member.wildNpcId(), level);
				tamer.sendMessage(describe(CompanionReason.INTERNAL));
				return;
			}

			// Capture context is read before the removal settles the pack.
			final CompanionRolls.TraitFacts traits = new CompanionRolls.TraitFacts(GameTimeTaskManager.getInstance().isNight(), isPackAlive(monster), tamer.getCurrentHp() / tamer.getMaxHp(), _regions.regionAt(tamer.getX(), tamer.getY()));
			final CaptureSpec spec = new CaptureSpec(monster.getId(), member.companionNpcId(), member.familyId(), monster.getTemplate().getName(), level, traits, baseMaxHp(template, data, member.familyId()), baseMaxMp(template, data), data.getPetMaxFeed());

			final CaptureResult result = commitCapture(roster, spec, () -> removeByCapture(monster, objectId));
			reason = result.reason();
			if (reason != CompanionReason.OK)
			{
				tamer.sendMessage(describe(reason));
				return;
			}

			scheduleRecovery(tamer.getObjectId(), result.record());
			tamer.sendMessage(result.record().displayName() + " has joined your companions.");
			pushRoster(tamer);
		}
		finally
		{
			TameClaims.release(monster, tamer.getObjectId());
		}
	}

	/**
	 * @param monster : The wild incarnation.
	 * @return True when its master, or one of its privates, is alive.
	 */
	static boolean isPackAlive(Monster monster)
	{
		final Npc master = monster.getLeader();
		if ((master != null) && (master != monster) && !master.isDead())
		{
			return true;
		}

		if (monster.hasMinions())
		{
			for (Npc minion : monster.getMinionList().getSpawnedMinions())
			{
				if ((minion != monster) && !minion.isDead())
				{
					return true;
				}
			}
		}

		return false;
	}

	/**
	 * The capture commit: reserve a slot, remove the wild incarnation (the contended step: a kill and a capture of one incarnation exclude each other), then persist the
	 * new companion. One capture at a time per roster; the slot reservation and the database's live-slot index both stop a fourth companion.
	 * @param roster : The tamer's roster.
	 * @param spec : The capture context.
	 * @param remover : Removes the wild incarnation ({@code Monster.removeByCapture}).
	 * @return The outcome.
	 */
	CaptureResult commitCapture(CompanionRoster roster, CaptureSpec spec, Supplier<CaptureOutcome> remover)
	{
		final long now = _clock.getAsLong();
		final int slot;
		synchronized (roster)
		{
			if (!roster.tamer)
			{
				return new CaptureResult(roster.size() > 0 ? CompanionReason.DORMANT : CompanionReason.NOT_TAMER, null);
			}
			if (roster.captureInFlight)
			{
				return new CaptureResult(CompanionReason.BUSY, null);
			}
			if (roster.captureCooldownRemaining(now, FermataConfig.CAPTURE_COOLDOWN_SECONDS * 1000L) > 0)
			{
				return new CaptureResult(CompanionReason.CAPTURE_COOLDOWN, null);
			}

			slot = roster.reserveSlot();
			if (slot == 0)
			{
				return new CaptureResult(CompanionReason.ROSTER_FULL, null);
			}

			roster.captureInFlight = true;
		}

		boolean committed = false;
		try
		{
			final CaptureOutcome outcome = remover.get();
			if (outcome != CaptureOutcome.CAPTURED)
			{
				return new CaptureResult((outcome == CaptureOutcome.STALE_INCARNATION) ? CompanionReason.STALE_INCARNATION : CompanionReason.TARGET_INVALID, null);
			}

			final CompanionRecord record = new CompanionRecord(roster, _ids.getAsInt(), roster.getCharId(), spec.wildNpcId(), spec.companionNpcId(), spec.familyId(), CompanionRolls.roll(_random.get(), FermataConfig.STAT_ROLL_PERCENT), CompanionRolls.traits(spec.traits()), CompanionRegions.isValidRegion(spec.traits().regionId()) ? spec.traits().regionId() : CompanionRegions.NONE, now, CompanionRecord.BALANCE_VERSION);
			record.slot = slot;
			record.state = CompanionState.STORED;
			record.name = truncateName(spec.name());
			record.level = spec.level();
			record.fed = Math.max(0, spec.maxMeal());
			record.maxHp = CompanionRolls.storedMaxHp(spec.maxHp(), record.getRolls(), record.getTraitMask());
			record.maxMp = (int) Math.max(0, spec.maxMp());
			record.maxMeal = spec.maxMeal();
			// A new companion is full: HP below 1 restores (and shows) as full; MP is clamped to the live maximum at restore.
			record.curHp = 0;
			record.curMp = Math.max(0, spec.maxMp());

			synchronized (roster)
			{
				try
				{
					if (!_store.insert(record.toRow(now)))
					{
						LOGGER.error("Companion slot {} of character {} is taken in storage; capture of {} dropped.", null, slot, roster.getCharId(), spec.wildNpcId());
						return new CaptureResult(CompanionReason.ROSTER_FULL, null);
					}
				}
				catch (CompanionStoreException e)
				{
					LOGGER.error("Couldn't store the capture of {} by character {}.", e, spec.wildNpcId(), roster.getCharId());
					return new CaptureResult(CompanionReason.INTERNAL, null);
				}

				record.revision = 1;
				roster.put(record);
				roster.lastCaptureAt = now;
				roster.bump();
				committed = true;
			}
			return new CaptureResult(CompanionReason.OK, record);
		}
		finally
		{
			synchronized (roster)
			{
				roster.captureInFlight = false;
				if (!committed)
				{
					roster.cancelReservation(slot);
				}
			}
		}
	}

	/**
	 * Called by the damage hook when a player's fight moves on: Call needs {@code OutOfCombatSeconds} without damage dealt or taken. A map read for players without a roster.
	 * @param player : A player that dealt or took damage.
	 */
	public void noteCombat(Player player)
	{
		if ((player != null) && _rosters.containsKey(player.getObjectId()))
		{
			_lastCombat.put(player.getObjectId(), _clock.getAsLong());
		}
	}
	
	/** What removing a wild incarnation for a capture came to. */
	public enum CaptureOutcome
	{
		/** The incarnation was removed by the capture; the caller owns the companion it becomes. */
		CAPTURED,
		/** It died (or decayed) first: the kill won, no companion. */
		DEAD,
		/** The object no longer is the incarnation the claim was for. */
		STALE_INCARNATION
	}
	
	/**
	 * Remove the wild incarnation without a death: no experience, drops or quest kill, and the spawn respawns it normally. Marking it dead under its monitor excludes a kill of
	 * the same incarnation ({@code Creature.doDie} refuses a dead creature). FERMATA-ADAPT: check {@code doDie} in this pack still guards on {@code isDead()}.
	 */
	static CaptureOutcome removeByCapture(Monster monster, int expectedObjectId)
	{
		if (monster.getObjectId() != expectedObjectId)
		{
			return CaptureOutcome.STALE_INCARNATION;
		}
		
		synchronized (monster)
		{
			if (monster.isDead() || !monster.isSpawned())
			{
				return CaptureOutcome.DEAD;
			}
			
			monster.setDead(true);
		}
		
		monster.clearAggroList();
		monster.overhitEnabled(false);
		monster.setSpoilerObjectId(0);
		monster.abortAttack();
		monster.abortCast();
		monster.stopAllEffects();
		monster.getAI().stopAITask();
		
		// Monster.deleteMe settles the pack and Npc.onDecay does the spawn bookkeeping and the respawn.
		monster.deleteMe();
		return CaptureOutcome.CAPTURED;
	}
	
	/**
	 * Whether an incarnation came from the world's spawn lists: a named or respawning spawn outside an instance, and the privates of a natural non-boss leader. FERMATA-ADAPT:
	 * Mobius records no maker AI, so farm makers are recognised by name only; extend {@link NaturalSpawnRules} with this pack's spawn names.
	 */
	static boolean isNaturalSpawn(Monster monster)
	{
		final Monster leader = monster.getLeader();
		if ((leader != null) && (leader != monster))
		{
			return !leader.isRaid() && !(leader instanceof GrandBoss) && isNaturalSpawn(leader);
		}
		
		final Spawn spawn = monster.getSpawn();
		if ((spawn == null) || !spawn.isRespawnEnabled() || (monster.getInstanceId() != 0))
		{
			return false;
		}
		
		final String name = spawn.getName();
		return (name == null) || name.isEmpty() || NaturalSpawnRules.isNaturalMaker(name, false);
	}
	
	private static String truncateName(String name)
	{
		if (name == null || name.isBlank())
		{
			return "Companion";
		}
		return (name.length() > 48) ? name.substring(0, 48) : name;
	}

	/**
	 * Beast Lore: family, level and eligibility (never stats).
	 * @param player : The inspector.
	 * @param target : The target.
	 */
	void inspect(Player player, WorldObject target)
	{
		final CompanionViews.Inspect view = inspectView(player, target);
		if (CompanionApi.output().supports(player))
		{
			CompanionApi.output().inspect(player, view);
		}
		else
		{
			player.sendMessage(describe(view.verdict()));
		}
	}

	CompanionViews.Inspect inspectView(Player player, WorldObject target)
	{
		if (!(target instanceof Npc npc))
		{
			return new CompanionViews.Inspect((target == null) ? 0 : target.getObjectId(), 0, NO_FAMILY, 0, CompanionReason.TARGET_INVALID, 0);
		}

		final CompanionFamilies.Member member = _families.getByWild(npc.getId());
		final boolean claimed = npc instanceof Monster monster && TameClaims.heldByOther(monster, player.getObjectId(), _clock.getAsLong(), CompanionService::isChannelling);
		final CompanionReason verdict = CompanionRules.checkTame(tameFacts(player, npc, claimed), FermataConfig.TAME_WEAKEN_PERCENT, FermataConfig.TAME_LEVEL_GAP);
		final int level = npc.getLevel();
		return new CompanionViews.Inspect(npc.getObjectId(), npc.getId(), (member == null) ? NO_FAMILY : member.familyId(), level, verdict, CompanionRules.minTamerLevel(level, FermataConfig.TAME_LEVEL_GAP));
	}

	// --------------------------------------------------------------------------------------------
	// Companion lifecycle (CapturedBeast callbacks)
	// --------------------------------------------------------------------------------------------

	/**
	 * {@code Pet.store()}: autosave or departure. Writes only while this incarnation owns its record; during a retirement it only snapshots (the departure writes once).
	 * @param beast : The companion.
	 */
	void onStore(CapturedBeast beast)
	{
		saveSnapshot(beast.getRecord(), beast, snapshot(beast), !beast.hasRequestedRetirement());
	}

	/**
	 * @param record : The record.
	 * @param incarnation : The incarnation asking (must be the record's active one).
	 * @param snapshot : Its values.
	 * @param write : Persist now (otherwise only update memory).
	 * @return True when the snapshot was accepted (and written, when asked).
	 */
	boolean saveSnapshot(CompanionRecord record, CapturedBeast incarnation, BeastSnapshot snapshot, boolean write)
	{
		final CompanionRoster roster = record.getRoster();
		synchronized (roster)
		{
			// A late save from a stale or released incarnation is dropped here; storage's revision guard is the second line.
			if (record.active != incarnation || record.isReleased())
			{
				return false;
			}

			apply(record, snapshot);
			return !write || persist(record);
		}
	}

	/**
	 * The companion detached from the world: settle its roster state once (Stored, Wounded or Withdrawn) and start the shared call cooldown.
	 * @param beast : The companion.
	 * @param departure : The state it leaves into.
	 */
	void onDetached(CapturedBeast beast, CompanionState departure)
	{
		final BeastSnapshot snapshot = snapshot(beast);
		final CompanionRecord record = beast.getRecord();
		if (!depart(record, beast, snapshot, departure))
		{
			return;
		}

		final Player owner = beast.getOwner();
		if (owner != null && rosterOf(owner) == record.getRoster())
		{
			scheduleRecovery(owner.getObjectId(), record);
			pushRoster(owner);
		}
	}

	/**
	 * @param record : The record.
	 * @param incarnation : The departing incarnation.
	 * @param snapshot : Its last values.
	 * @param departure : Stored, Wounded or Withdrawn.
	 * @return True when the departure was settled (false for a stale incarnation).
	 */
	boolean depart(CompanionRecord record, CapturedBeast incarnation, BeastSnapshot snapshot, CompanionState departure)
	{
		final CompanionRoster roster = record.getRoster();
		final long now = _clock.getAsLong();
		synchronized (roster)
		{
			if (record.active != incarnation || record.isReleased())
			{
				return false;
			}

			apply(record, snapshot);
			record.active = null;
			switch (departure)
			{
				case WOUNDED ->
				{
					record.state = CompanionState.WOUNDED;
					record.curHp = 0;
					if (record.woundedUntil <= now)
					{
						record.woundedUntil = now + FermataConfig.WOUNDED_REST_MINUTES * 60_000L;
					}
				}
				case WITHDRAWN ->
				{
					record.state = CompanionState.WITHDRAWN;
					record.fed = 0;
				}
				default ->
				{
					if (record.state != CompanionState.WOUNDED)
					{
						record.state = CompanionState.STORED;
					}
				}
			}
			persist(record);
			roster.startCallCooldown(now, FermataConfig.CALL_COOLDOWN_SECONDS * 1000L);
			roster.bump();
			return true;
		}
	}

	/**
	 * The companion died: it is Wounded from now on (the corpse stays until decay, a dismiss, or a revival).
	 * @param beast : The companion.
	 */
	void onCompanionDied(CapturedBeast beast)
	{
		final CompanionRecord record = beast.getRecord();
		final CompanionRoster roster = record.getRoster();
		final BeastSnapshot snapshot = snapshot(beast);
		final long now = _clock.getAsLong();
		synchronized (roster)
		{
			if (record.active != beast || record.isReleased())
			{
				return;
			}

			apply(record, snapshot);
			record.state = CompanionState.WOUNDED;
			record.curHp = 0;
			record.woundedUntil = now + FermataConfig.WOUNDED_REST_MINUTES * 60_000L;
			persist(record);
			roster.bump();
		}

		final Player owner = beast.getOwner();
		if (owner != null)
		{
			pushRoster(owner);
		}
	}

	/**
	 * The companion was resurrected before its corpse decayed: no longer Wounded.
	 * @param beast : The companion.
	 */
	void onCompanionRevived(CapturedBeast beast)
	{
		final CompanionRecord record = beast.getRecord();
		final CompanionRoster roster = record.getRoster();
		final BeastSnapshot snapshot = snapshot(beast);
		synchronized (roster)
		{
			if (record.active != beast || record.isReleased() || record.state != CompanionState.WOUNDED)
			{
				return;
			}

			apply(record, snapshot);
			record.state = CompanionState.STORED;
			record.woundedUntil = 0;
			persist(record);
			roster.bump();
		}

		final Player owner = beast.getOwner();
		if (owner != null)
		{
			pushRoster(owner);
		}
	}

	/**
	 * The ordinary pet rename named the companion: persist it to the roster.
	 * @param beast : The companion.
	 * @param name : The new name.
	 */
	void onRenamed(CapturedBeast beast, String name)
	{
		final CompanionRecord record = beast.getRecord();
		final CompanionRoster roster = record.getRoster();
		synchronized (roster)
		{
			if (record.active != beast || record.isReleased())
			{
				return;
			}

			record.name = truncateName(name);
			persist(record);
			roster.bump();
		}

		final Player owner = beast.getOwner();
		if (owner != null)
		{
			pushRoster(owner);
		}
	}

	private BeastSnapshot snapshot(CapturedBeast beast)
	{
		final long now = _clock.getAsLong();
		final CompanionFamilies.Family family = _families.getFamily(beast.getFamilyId());
		final int[] actives = (CompanionApi.abilities() != null) ? CompanionApi.abilities().activeSkills(beast.getFamilyId()) : (family != null) ? family.getActiveSkillIds() : new int[0];
		final PetLevelData data = beast.getPetLevelData();
		return new BeastSnapshot(beast.getLevel(), beast.getStat().getExp(), (int) Math.min(Integer.MAX_VALUE, beast.getStat().getSp()), beast.isDead() ? 0 : beast.getCurrentHp(), beast.getCurrentMp(), beast.getCurrentFed(), beast.getMaxHp(), beast.getMaxMp(), (data == null) ? 0 : data.getPetMaxFeed(), beast.cooldownDeadlines(actives, now));
	}

	private static void apply(CompanionRecord record, BeastSnapshot snapshot)
	{
		record.level = Math.clamp(snapshot.level(), 1, 81);
		record.exp = Math.max(0, snapshot.exp());
		record.sp = Math.max(0, snapshot.sp());
		record.curHp = Math.max(0, snapshot.curHp());
		record.curMp = Math.max(0, snapshot.curMp());
		record.fed = Math.max(0, snapshot.fed());
		record.maxHp = snapshot.maxHp();
		record.maxMp = snapshot.maxMp();
		record.maxMeal = snapshot.maxMeal();
		record.cooldowns.clear();
		record.cooldowns.putAll(snapshot.cooldowns());
	}

	/**
	 * Revision-guarded write of a record (caller holds the roster monitor).
	 * @param record : The record.
	 * @return True when written.
	 */
	private boolean persist(CompanionRecord record)
	{
		try
		{
			if (_store.update(record.toRow(_clock.getAsLong()), record.revision))
			{
				record.revision++;
				return true;
			}
			LOGGER.warn("Companion {} was not written: its stored revision moved or it was released.", record);
		}
		catch (CompanionStoreException e)
		{
			LOGGER.error("Couldn't store companion {}.", e, record);
		}
		return false;
	}

	/**
	 * Settle an elapsed Wounded rest: the companion is Stored with full health (caller holds the roster monitor).
	 * @param record : The record.
	 * @param now : Epoch ms.
	 */
	private void settleRecovery(CompanionRecord record, long now)
	{
		if (record.state != CompanionState.WOUNDED || record.active != null || record.woundedUntil > now)
		{
			return;
		}

		record.state = CompanionState.STORED;
		record.woundedUntil = 0;
		record.curHp = 0; // Full at the next restore.
		persist(record);
	}

	private void refreshMaxima(CompanionRecord record)
	{
		final NpcTemplate template = _templates.apply(record.getCompanionNpcId());
		final PetLevelData data = (template == null) ? null : petData(template, record.level);
		if (data == null)
		{
			return;
		}

		record.maxHp = CompanionRolls.storedMaxHp(baseMaxHp(template, data, record.getFamilyId()), record.getRolls(), record.getTraitMask());
		record.maxMp = (int) baseMaxMp(template, data);
		record.maxMeal = data.getPetMaxFeed();
	}

	/**
	 * The max HP base a live companion's {@code PetStatus.getMaxHp} multiplies: the pet data value with the template CON bonus ({@code FuncMaxHpMul}) and the
	 * family passive's unconditional factor. Rolls and Battle-scarred are applied by {@link CompanionRolls#storedMaxHp}; buffs are never part of a stored maximum.
	 * @param template : The companion template.
	 * @param data : Its pet data at the companion's level.
	 * @param familyId : The family id.
	 * @return The unrounded base.
	 */
	static double baseMaxHp(NpcTemplate template, PetLevelData data, int familyId)
	{
		return data.getPetMaxHP() * BaseStat.conBonus(template.getBaseCON()) * CompanionRolls.passiveMaxHp(familyId);
	}

	/**
	 * @param template : The companion template.
	 * @param data : Its pet data at the companion's level.
	 * @return The max MP a live companion has without buffs: the pet data value with the template MEN bonus ({@code FuncMaxMpMul}).
	 */
	static double baseMaxMp(NpcTemplate template, PetLevelData data)
	{
		return data.getPetMaxMP() * BaseStat.menBonus(template.getBaseMEN());
	}

	private void scheduleRecovery(int charId, CompanionRecord record)
	{
		final long delay;
		synchronized (record.getRoster())
		{
			if (record.state != CompanionState.WOUNDED || record.active != null || record.woundedUntil <= 0)
			{
				return;
			}
			delay = Math.max(0, record.woundedUntil - _clock.getAsLong()) + 50;
		}

		_scheduler.schedule(() ->
		{
			final CompanionRoster roster = _rosters.get(charId);
			if (roster != record.getRoster())
			{
				return;
			}

			synchronized (roster)
			{
				if (roster.get(record.getCaptureId()) != record)
				{
					return;
				}
				settleRecovery(record, _clock.getAsLong());
				roster.bump();
			}

			final Player player = World.getInstance().getPlayer(charId);
			if (player != null)
			{
				pushRoster(player);
			}
		}, delay);
	}

	// --------------------------------------------------------------------------------------------
	// Habitat (water-bound companions)
	// --------------------------------------------------------------------------------------------

	/**
	 * The player entered or left a water zone.
	 * @param player : The player.
	 */
	public void onWaterChanged(Player player)
	{
		if (!(player.getSummon() instanceof CapturedBeast beast) || !beast.isWaterBound())
		{
			return;
		}

		if (player.isInsideZone(ZoneId.WATER))
		{
			beast.cancelHabitatTask();
		}
		else if (!beast.hasHabitatTask())
		{
			beast.setHabitatTask(_scheduler.schedule(() -> habitatExpired(player, beast), FermataConfig.HABITAT_GRACE_SECONDS * 1000L));
		}
	}

	private static void habitatExpired(Player player, CapturedBeast beast)
	{
		beast.cancelHabitatTask();
		if (player.getSummon() != beast || player.isInsideZone(ZoneId.WATER) || beast.isDead())
		{
			return;
		}

		player.sendMessage(beast.getRecord().displayName() + " returns to the water.");
		beast.unSummon(player);
	}

	// --------------------------------------------------------------------------------------------
	// Animal Tamer grant
	// --------------------------------------------------------------------------------------------

	/**
	 * Grant or revoke Animal Tamer. Revoking keeps the roster but makes it dormant; an active companion is stored.
	 * @param charId : The character.
	 * @param online : The character's player when online, else null.
	 * @param granted : The flag.
	 * @return OK, or INTERNAL on a storage failure.
	 */
	public CompanionReason setTamer(int charId, Player online, boolean granted)
	{
		final CompanionReason reason = setTamerFlag(charId, granted);
		if (reason != CompanionReason.OK || online == null)
		{
			return reason;
		}

		syncTamerSkills(online);
		if (!granted && online.getSummon() instanceof CapturedBeast beast)
		{
			if (beast.isDead())
			{
				beast.deleteMe(online);
			}
			else
			{
				beast.unSummon(online);
			}
		}
		pushRoster(online);
		return CompanionReason.OK;
	}

	/**
	 * The world-free half of {@link #setTamer}: persist the flag and update a cached roster.
	 * @param charId : The character.
	 * @param granted : The flag.
	 * @return OK, or INTERNAL.
	 */
	CompanionReason setTamerFlag(int charId, boolean granted)
	{
		try
		{
			_store.setTamer(charId, granted);
		}
		catch (CompanionStoreException e)
		{
			LOGGER.error("Couldn't store the Animal Tamer flag of {}.", e, charId);
			return CompanionReason.INTERNAL;
		}

		final CompanionRoster roster = _rosters.get(charId);
		if (roster != null)
		{
			synchronized (roster)
			{
				roster.tamer = granted;
				if (!granted)
				{
					roster.pendingCall = null;
				}
				roster.bump();
			}
		}
		return CompanionReason.OK;
	}

	/**
	 * Install a roster as a session roster (world entry, and tests).
	 * @param roster : The roster.
	 */
	void install(CompanionRoster roster)
	{
		_rosters.put(roster.getCharId(), roster);
	}

	// --------------------------------------------------------------------------------------------
	// Beast Herder treatment
	// --------------------------------------------------------------------------------------------

	/**
	 * @param player : The owner.
	 * @return The wounded companions with their treatment price.
	 */
	List<long[]> woundedForTreatment(Player player)
	{
		final List<long[]> list = new ArrayList<>(3);
		final CompanionRoster roster = rosterOf(player);
		if (roster == null)
		{
			return list;
		}

		final long now = _clock.getAsLong();
		synchronized (roster)
		{
			for (CompanionRecord record : roster.records())
			{
				settleRecovery(record, now);
				if (record.active == null && record.state == CompanionState.WOUNDED)
					list.add(new long[]
					{
						record.getCaptureId(),
						treatmentPrice(record.level)
					});
			}
		}
		return list;
	}

	/**
	 * @param level : A companion level.
	 * @return The treatment price in adena.
	 */
	public static long treatmentPrice(int level)
	{
		return (long) FermataConfig.WOUNDED_TREAT_ADENA_PER_LEVEL * level;
	}

	/** The Beast Herder's answer to a treatment request (HTML only, never on the wire). */
	enum Treatment
	{
		/** Treated: Stored with full health. */
		OK,
		/** No such companion in the roster. */
		NOT_FOUND,
		/** The companion is not Wounded (out, being called, or already rested). */
		NOT_WOUNDED,
		/** Another roster change for it is in progress. */
		BUSY,
		/** The owner could not pay; the standard not-enough-adena message was already sent. */
		UNPAID,
		/** No roster loaded. */
		INTERNAL
	}

	/**
	 * Treat one Wounded companion for {@code WoundedTreatAdenaPerLevel} x level adena: it is Stored with full health at once.
	 * @param player : The owner (at the Beast Herder).
	 * @param captureId : The companion.
	 * @return OK, or why not.
	 */
	Treatment treat(Player player, int captureId)
	{
		final CompanionRoster roster = rosterOf(player);
		if (roster == null)
		{
			return Treatment.INTERNAL;
		}

		final long price;
		synchronized (roster)
		{
			final CompanionRecord record = roster.get(captureId);
			if (record == null)
			{
				return Treatment.NOT_FOUND;
			}
			settleRecovery(record, _clock.getAsLong());
			if (record.busy)
			{
				return Treatment.BUSY;
			}
			if (record.active != null || record.summoning || record.state != CompanionState.WOUNDED)
			{
				return Treatment.NOT_WOUNDED;
			}
			record.busy = true;
			price = treatmentPrice(record.level);
		}

		final boolean paid = (price <= 0) || player.reduceAdena(ItemProcessType.FEE, (int) Math.min(price, Integer.MAX_VALUE), null, true);
		synchronized (roster)
		{
			final CompanionRecord record = roster.get(captureId);
			if (record == null)
			{
				return Treatment.NOT_FOUND;
			}
			record.busy = false;
			if (!paid)
			{
				return Treatment.UNPAID;
			}

			record.state = CompanionState.STORED;
			record.woundedUntil = 0;
			record.curHp = 0; // Full at the next restore.
			if (!persist(record))
			{
				LOGGER.error("Companion {} was treated but its Stored state could not be saved.", null, record);
			}
			roster.bump();
		}
		pushRoster(player);
		return Treatment.OK;
	}

	// --------------------------------------------------------------------------------------------
	// Views and pushes
	// --------------------------------------------------------------------------------------------

	/**
	 * Push the roster (an unsolicited push has op id 0).
	 * @param player : The owner.
	 */
	public void pushRoster(Player player)
	{
		if (player == null || !CompanionApi.output().supports(player))
		{
			return;
		}

		final CompanionRoster roster = rosterOf(player);
		if (roster != null)
		{
			CompanionApi.output().roster(player, 0L, rosterView(roster, player));
		}
	}

	/**
	 * Push the active companion's abilities (after a Call, and whenever an ability's cooldown starts).
	 * @param player : The owner.
	 */
	public void pushAbilities(Player player)
	{
		if (player == null || !CompanionApi.output().supports(player) || !(player.getSummon() instanceof CapturedBeast beast))
		{
			return;
		}

		CompanionApi.output().abilities(player, abilitiesView(beast));
	}

	/**
	 * @param beast : The active companion.
	 * @return Its abilities: the family's actives (from the ability book when registered, else families.xml) and its passive. Every family skill has one
	 *         level; an active's MP is its band of the companion's maximum MP, paid in code ({@link CompanionAbilityBook#mpCost}), never the skill's
	 *         {@code mpConsume} (0 in 09300-09408.xml).
	 */
	public CompanionViews.Abilities abilitiesView(CapturedBeast beast)
	{
		final CompanionApi.AbilityBook book = CompanionApi.abilities();
		final CompanionFamilies.Family family = _families.getFamily(beast.getFamilyId());
		final int[] actives = (book != null) ? book.activeSkills(beast.getFamilyId()) : (family != null) ? family.getActiveSkillIds() : new int[0];
		final int passive = (book != null) ? book.passiveSkill(beast.getFamilyId()) : (family != null) ? family.getPassiveSkillId() : 0;

		final List<CompanionViews.Ability> list = new ArrayList<>(3);
		for (int skillId : actives)
		{
			if (list.size() >= 2)
			{
				break;
			}
			final int mpCost = Math.clamp(CompanionAbilityBook.mpCost(beast, skillId), 0, 0xFFFF);
			list.add(new CompanionViews.Ability(skillId, false, beast.getAbilityCooldownRemaining(skillId), mpCost));
		}
		if (passive > 0)
		{
			list.add(new CompanionViews.Ability(passive, true, 0, 0));
		}

		return new CompanionViews.Abilities(beast.getObjectId(), beast.getCaptureId(), list);
	}

	/**
	 * @param roster : A roster.
	 * @param owner : Its owner (for the live values of the active companion), or null.
	 * @return The roster view.
	 */
	public CompanionViews.Roster rosterView(CompanionRoster roster, Player owner)
	{
		final long now = _clock.getAsLong();
		synchronized (roster)
		{
			final boolean dormant = roster.isDormant();
			int activeCaptureId = 0;
			int activePetObjectId = 0;
			final List<CompanionViews.Entry> entries = new ArrayList<>(CompanionRoster.MAX_SLOTS);
			for (CompanionRecord record : roster.records())
			{
				final CapturedBeast beast = record.active;
				int curHp = (int) record.curHp;
				int curMp = (int) record.curMp;
				int maxHp = record.maxHp;
				int maxMp = record.maxMp;
				int level = record.level;
				int fed = record.fed;
				int maxMeal = record.maxMeal;
				if (beast != null)
				{
					activeCaptureId = record.getCaptureId();
					activePetObjectId = beast.getObjectId();
					curHp = (int) beast.getCurrentHp();
					curMp = (int) beast.getCurrentMp();
					maxHp = beast.getMaxHp();
					maxMp = beast.getMaxMp();
					level = beast.getLevel();
					fed = beast.getCurrentFed();
					maxMeal = (beast.getPetLevelData() == null) ? maxMeal : beast.getPetLevelData().getPetMaxFeed();
				}
				else
				{
					final CompanionState persisted = record.effectiveState(now);
					if ((persisted == CompanionState.STORED || persisted == CompanionState.WITHDRAWN) && curHp < 1)
						curHp = maxHp; // The full marker (new or recovered): full at the next call.
					// A stored value never shows above the maximum it will be restored against.
					curHp = Math.min(curHp, maxHp);
					curMp = Math.min(curMp, maxMp);
				}

				final int foodPercent = (maxMeal <= 0) ? 0 : Math.clamp((int) (fed * 100L / maxMeal), 0, 100);
				entries.add(new CompanionViews.Entry(record.getCaptureId(), record.slot, record.getWildNpcId(), record.getFamilyId(), level, record.viewState(now, dormant), curHp, maxHp, curMp, maxMp, record.getRolls(), record.getTraitMask(), record.getRegionId(), record.woundedRemaining(now), foodPercent, record.getCapturedAt() / 1000, record.displayName()));
			}
			return new CompanionViews.Roster(roster.revision, roster.tamer, dormant, roster.captureCooldownRemaining(now, FermataConfig.CAPTURE_COOLDOWN_SECONDS * 1000L), roster.callCooldownRemaining(now), activeCaptureId, activePetObjectId, entries);
		}
	}

	private static void result(Player player, long opId, CompanionOp op, CompanionReason reason, int captureId)
	{
		CompanionApi.output().result(player, new CompanionViews.Result(opId, op, reason, captureId));
	}

	/**
	 * @param reason : A refusal.
	 * @return A short player-facing explanation (system text for the skill casts, which have no request to answer).
	 */
	public static String describe(CompanionReason reason)
	{
		return switch (reason)
		{
			case OK -> "This beast can be tamed now.";
			case NOT_TAMER -> "Only an Animal Tamer can do that.";
			case DORMANT -> "Your companions are dormant while you are not an Animal Tamer.";
			case ROSTER_FULL -> "You already have three companions.";
			case CAPTURE_COOLDOWN -> "You must rest before taming another beast.";
			case LEVEL_GAP -> "This beast is too strong for you to tame.";
			case NOT_TAMEABLE -> "This creature cannot be tamed.";
			case NOT_NATURAL_SPAWN -> "Only beasts that roam the world freely can be tamed.";
			case BOSS_OR_MINION -> "Bosses and their followers cannot be tamed.";
			case TARGET_INVALID -> "That is not a valid target.";
			case NOT_WEAKENED -> "The beast is not weakened enough to be tamed.";
			case HAS_SUMMON -> "You already have a creature summoned.";
			case IN_COMBAT -> "You cannot do that during combat.";
			case OUT_OF_RANGE -> "The target is too far away.";
			case CALL_COOLDOWN -> "You cannot call another companion yet.";
			case WOUNDED -> "That companion is wounded.";
			case WITHDRAWN -> "That companion has withdrawn and must be fed first.";
			case HABITAT -> "That companion can only be called in the water.";
			case OLYMPIAD -> "Companions cannot be called in the Olympiad.";
			case STALE_REVISION, STALE_INCARNATION -> "Your companion list was out of date. Please try again.";
			case NAME_MISMATCH -> "The name does not match.";
			case BUSY -> "You are busy.";
			case NOT_FOUND -> "That companion was not found.";
			case NOT_STORED -> "Only a resting companion can do that.";
			case ABILITY_COOLDOWN -> "That ability is not ready yet.";
			case NOT_ENOUGH_MP -> "Your companion does not have enough MP.";
			case NO_TARGET -> "There is no target.";
			case CLAIMED_BY_OTHER -> "Someone else is taming that beast.";
			case INTERRUPTED -> "The action was interrupted.";
			case MOUNTED -> "You cannot do that while mounted.";
			case INTERNAL -> "Your companions are unavailable right now.";
		};
	}
}
