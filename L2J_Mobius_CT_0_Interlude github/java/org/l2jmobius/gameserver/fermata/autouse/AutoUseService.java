package org.l2jmobius.gameserver.fermata.autouse;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.OlympiadConfig;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.type.ActionType;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.holders.SkillHolder;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.ExAutoSoulShot;
import org.l2jmobius.gameserver.network.serverpackets.ExUseSharedGroupItem;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;

/**
 * Eight server-owned consumable slots per character. One shared timer queues at most one pending task per character, and only for characters with an enabled
 * slot, an unpublished first state or a changed Energy Stone visibility. Unnegotiated clients are never registered.
 * <p>
 * This is deliberately a separate system from Mobius's {@code AutoUseSettingsHolder}, {@code AutoPotionsConfig} and {@code AutoPlayConfig}, and shares nothing
 * with them. Operators keep Mobius's auto potions off to avoid double use, see {@code config/Custom/Fermata.ini}.
 */
public final class AutoUseService
{
	private static final int MAX_ONLINE = 4096;
	private static final long TICK_MS = 500;
	private static final long FLUSH_MS = 1000;
	private static final long SECOND_NS = 1000000000L;
	private static final long SHOT_RETRY_NS = SECOND_NS;
	private static final int REQUESTS_PER_SECOND = 8;
	private static final int FIRST_SHOT_SLOT = AutoUseItems.SOULSHOT;
	private static final int LAST_SHOT_SLOT = AutoUseItems.BEAST_SPIRITSHOT;
	private static final int VISIBLE_ALL = 255;
	private static final int VISIBLE_BASE = 127;
	private static final int VISIBLE_ENERGY_STONE = 128;
	private static final int MAX_ENERGY_CHARGES = 2;

	private static final int SUSPEND_NONE = 0;
	private static final int SUSPEND_MATCH = 1;
	private static final int SUSPEND_INCAPACITATED = 2;
	private static final int SUSPEND_ECONOMY = 3;
	private static final int SUSPEND_OBSERVATION = 4;

	private static final Map<Integer, State> ONLINE = new ConcurrentHashMap<>();
	private static final AtomicBoolean STARTED = new AtomicBoolean();

	private AutoUseService()
	{
	}

	private static final class Row
	{
		int _item;
		int _threshold;
		int _interval = AutoUseWire.MIN_INTERVAL;
		int _minimum = AutoUseWire.MIN_INTERVAL;
		int _status = AutoUseWire.EMPTY;
		boolean _enabled;
		long _next;
	}

	private static final class State
	{
		final Player _player;
		final Row[] _rows = new Row[AutoUseWire.SLOTS];
		final AtomicBoolean _queued = new AtomicBoolean();
		volatile int _visible;
		volatile boolean _initialized;
		volatile boolean _active;
		volatile boolean _changingShots;
		int _revision = 1;
		int _suspended;
		long _budgetStart;
		int _requests;

		State(Player player)
		{
			_player = player;
			for (int i = 0; i < _rows.length; i++)
			{
				_rows[i] = new Row();
			}
		}
	}

	/** Starts the shared timer and the preference writer. */
	public static void start()
	{
		if (STARTED.compareAndSet(false, true))
		{
			ThreadPool.scheduleAtFixedRate(AutoUseService::schedule, TICK_MS, TICK_MS);
			ThreadPool.scheduleAtFixedRate(AutoUsePreferences::flush, FLUSH_MS, FLUSH_MS);
		}
	}

	/**
	 * Registers a character at world entry, only for a session that negotiated the capability.
	 * @param player the entering player
	 */
	public static void enter(Player player)
	{
		final GameClient client = player.getClient();
		if ((client == null) || !client.hasFermataCapability(FermataProtocol.AUTO_USE))
		{
			return;
		}

		final int id = player.getObjectId();
		final State existing = ONLINE.get(id);
		if ((existing != null) && (existing._player == player))
		{
			return;
		}

		synchronized (ONLINE)
		{
			final State registered = ONLINE.get(id);
			if ((registered != null) && (registered._player == player))
			{
				return;
			}

			if ((ONLINE.size() >= MAX_ONLINE) || !AutoUsePreferences.activate(player))
			{
				return;
			}

			final State state = new State(player);
			restore(state);

			// A relog inside one timer period finds the old actor still registered.
			ONLINE.put(id, state);
		}
	}

	/**
	 * Drops a character's state. The timer calls this for a character without a live session. Preferences stay in the outbox.
	 * @param player the leaving player
	 */
	public static void leave(Player player)
	{
		final State state = ONLINE.get(player.getObjectId());
		if ((state != null) && (state._player == player) && ONLINE.remove(player.getObjectId(), state))
		{
			AutoUsePreferences.release(player);
		}
	}

	/** The final bounded drain, after the thread pools stop and before the database closes. */
	public static void flushPreferences()
	{
		AutoUsePreferences.flushAll();
	}

	private static boolean authorized(State state)
	{
		final Player player = state._player;
		final GameClient client = player.getClient();
		return (client != null) && !client.isDetached() && (client.getConnectionState() == ConnectionState.IN_GAME) && player.isOnline() && (client.getPlayer() == player) && client.hasFermataCapability(FermataProtocol.AUTO_USE);
	}

	private static boolean current(State state)
	{
		return ONLINE.get(state._player.getObjectId()) == state;
	}

	private static void schedule()
	{
		for (State state : ONLINE.values())
		{
			final Player player = state._player;
			final GameClient client = player.getClient();
			if (!player.isOnline() || (client == null) || client.isDetached())
			{
				leave(player);
				continue;
			}

			if (authorized(state) && (!state._initialized || state._active || (state._visible != visibility(player))))
			{
				queue(state);
			}
		}
	}

	private static void queue(State state)
	{
		if (!state._queued.compareAndSet(false, true))
		{
			return;
		}

		ThreadPool.execute(() ->
		{
			try
			{
				synchronized (state)
				{
					if (authorized(state) && current(state))
					{
						tick(state);
					}
				}
			}
			finally
			{
				state._queued.set(false);
			}
		});
	}

	/**
	 * Operations Get, Configure, Toggle, Clear and Bind. A session that did not negotiate the capability gets no reply.
	 * @param client the sender
	 * @param request the decoded request
	 */
	static void request(GameClient client, AutoUseWire.Request request)
	{
		final Player player = client.getPlayer();
		if ((player == null) || !client.hasFermataCapability(FermataProtocol.AUTO_USE))
		{
			return;
		}

		enter(player);
		final State state = ONLINE.get(player.getObjectId());
		if ((state == null) || (state._player != player))
		{
			final State refused = new State(player);
			if (authorized(refused))
			{
				publish(refused, AutoUseWire.RESULT_CAPACITY, request.operation() == AutoUseWire.OP_GET ? AutoUseWire.RESULT_SLOT_NONE : request.slot());
			}
			return;
		}

		synchronized (state)
		{
			if (!authorized(state))
			{
				return;
			}

			final long now = System.nanoTime();
			if ((now - state._budgetStart) >= SECOND_NS)
			{
				state._budgetStart = now;
				state._requests = 0;
			}

			if (++state._requests > REQUESTS_PER_SECOND)
			{
				if (state._requests == (REQUESTS_PER_SECOND + 1))
				{
					publish(state, AutoUseWire.RESULT_RATE_LIMITED, request.slot());
				}
				return;
			}

			if (request.operation() == AutoUseWire.OP_GET)
			{
				tick(state);
				publish(state, AutoUseWire.RESULT_ACCEPTED, AutoUseWire.RESULT_SLOT_NONE);
				return;
			}

			edit(state, player, request);
		}
	}

	private static void edit(State state, Player player, AutoUseWire.Request request)
	{
		final int slot = request.slot();
		final Row row = state._rows[slot];
		int result = AutoUseWire.RESULT_ACCEPTED;
		if (request.operation() == AutoUseWire.OP_CLEAR)
		{
			stopShot(state, slot);
			state._rows[slot] = new Row();
		}
		else
		{
			final boolean carriesItem = (request.operation() == AutoUseWire.OP_CONFIGURE) || (request.operation() == AutoUseWire.OP_BIND);
			final int item = carriesItem ? request.item() : row._item;
			final boolean enabled = request.enabled();
			final int minimum = AutoUseItems.minimum(item);
			if ((item <= 0) || (AutoUseItems.category(item) != slot))
			{
				result = AutoUseWire.RESULT_WRONG_ITEM;
			}
			else if (minimum > AutoUseWire.MAX_INTERVAL)
			{
				result = AutoUseWire.RESULT_UNAVAILABLE;
			}
			else if (enabled && (slot == AutoUseItems.ENERGY_STONE) && !AutoUseItems.energyEligible(player))
			{
				result = AutoUseWire.RESULT_UNAVAILABLE;
			}
			else if ((request.operation() == AutoUseWire.OP_CONFIGURE) && (request.interval() < minimum))
			{
				result = AutoUseWire.RESULT_BELOW_MINIMUM;
			}
			else if ((enabled || (request.operation() == AutoUseWire.OP_BIND)) && (player.getInventory().getItemByItemId(item) == null))
			{
				result = AutoUseWire.RESULT_NOT_IN_INVENTORY;
			}
			else
			{
				if (row._item != item)
				{
					stopShot(state, slot);
				}

				row._item = item;
				row._minimum = minimum;
				if (request.operation() == AutoUseWire.OP_BIND)
				{
					row._threshold = slot == AutoUseItems.HP ? 70 : slot == AutoUseItems.MP ? 60 : slot == AutoUseItems.CP ? 90 : 0;
					row._interval = minimum;
				}
				else if (request.operation() == AutoUseWire.OP_CONFIGURE)
				{
					row._threshold = request.threshold();
					row._interval = request.interval();
				}
				else
				{
					row._interval = Math.max(row._interval, minimum);
				}

				row._enabled = enabled;
				row._next = 0;
				row._status = enabled ? AutoUseWire.ON : AutoUseWire.OFF;
				if ((slot >= FIRST_SHOT_SLOT) && (slot <= LAST_SHOT_SLOT))
				{
					if (enabled)
					{
						startShot(state, slot);
					}
					else
					{
						stopShot(state, slot);
					}

					// Native shot conditions, including summon and Olympiad restrictions, remain authoritative.
					if (enabled && !player.getAutoSoulShot().contains(item))
					{
						row._enabled = false;
						row._status = AutoUseWire.OFF;
						result = AutoUseWire.RESULT_UNAVAILABLE;
					}
				}
			}
		}

		if ((result == AutoUseWire.RESULT_ACCEPTED) || ((result == AutoUseWire.RESULT_UNAVAILABLE) && (state._rows[slot]._item != 0)))
		{
			save(state);
		}

		update(state);
		publish(state, result, slot);
	}

	private static int visibility(Player player)
	{
		return AutoUseItems.energyEligible(player) ? VISIBLE_ALL : VISIBLE_BASE;
	}

	private static int suspension(Player player)
	{
		if (player.inObserverMode() || (player.getFermataSpectate() != null))
		{
			return SUSPEND_OBSERVATION;
		}

		if (player.isInOlympiadMode() || player.isInDuel() || (player.isInsideZone(ZoneId.PVP) && !player.isInsideZone(ZoneId.SIEGE)))
		{
			return SUSPEND_MATCH;
		}

		if (player.isAlikeDead() || player.isStunned() || player.isSleeping() || player.isParalyzed() || player.isControlBlocked() || player.isAllSkillsDisabled())
		{
			return SUSPEND_INCAPACITATED;
		}

		if (player.isInStoreMode() || (player.getActiveRequester() != null) || (player.getActiveTradeList() != null))
		{
			return SUSPEND_ECONOMY;
		}

		return SUSPEND_NONE;
	}

	private static void tick(State state)
	{
		final Player player = state._player;
		boolean changed = !state._initialized;
		state._initialized = true;

		// A stored shot slot restarts only after world entry, through the original shot flow.
		if (changed)
		{
			for (int i = FIRST_SHOT_SLOT; i <= LAST_SHOT_SLOT; i++)
			{
				if (state._rows[i]._enabled)
				{
					startShot(state, i);
				}
			}
		}

		final long now = System.nanoTime();
		for (int i = 0; i < state._rows.length; i++)
		{
			final Row row = state._rows[i];
			if (!row._enabled || (row._item == 0))
			{
				continue;
			}

			if ((i >= FIRST_SHOT_SLOT) && (i <= LAST_SHOT_SLOT))
			{
				if (player.getInventory().getItemByItemId(row._item) == null)
				{
					exhaust(state, i);
					changed = true;
				}
				else if (!player.getAutoSoulShot().contains(row._item) && (now >= row._next) && canStartShot(player, i, row._item) && canRetryShot(player, i, row._item))
				{
					startShot(state, i);
					row._next = now + SHOT_RETRY_NS;
				}
				continue;
			}

			if ((suspension(player) != SUSPEND_NONE) || ((i == AutoUseItems.ENERGY_STONE) && !AutoUseItems.energyEligible(player)))
			{
				continue;
			}

			final Item item = player.getInventory().getItemByItemId(row._item);
			if ((item == null) || (item.getCount() <= 0))
			{
				exhaust(state, i);
				changed = true;
				continue;
			}

			if ((now < row._next) || !needs(player, i, row._threshold) || !ready(player, item))
			{
				continue;
			}

			final int before = item.getCount();
			useItem(player, item);
			if ((player.getInventory().getItemByItemId(row._item) != item) || (item.getCount() < before))
			{
				player.onActionRequest();
			}

			row._next = now + (row._interval * 1000000L);
			if (player.getInventory().getItemByItemId(row._item) == null)
			{
				exhaust(state, i);
				changed = true;
			}
		}

		changed |= update(state);
		if (changed)
		{
			publish(state, AutoUseWire.RESULT_ACCEPTED, AutoUseWire.RESULT_SLOT_NONE);
		}
	}

	static boolean below(double current, double maximum, int threshold)
	{
		return (maximum > 0) && ((current * 100) < (maximum * threshold));
	}

	private static boolean needs(Player player, int slot, int threshold)
	{
		switch (slot)
		{
			case AutoUseItems.HP:
			{
				return below(player.getCurrentHp(), player.getMaxHp(), threshold);
			}
			case AutoUseItems.MP:
			{
				return below(player.getCurrentMp(), player.getMaxMp(), threshold);
			}
			case AutoUseItems.CP:
			{
				return below(player.getCurrentCp(), player.getMaxCp(), threshold);
			}
			case AutoUseItems.ENERGY_STONE:
			{
				return player.getCharges() < MAX_ENERGY_CHARGES;
			}
			default:
			{
				return false;
			}
		}
	}

	/** The checks of {@code UseItem} that do not depend on the packet, silent because they run every tick. Also the item's and its skills' cooldowns. */
	private static boolean ready(Player player, Item item)
	{
		final ItemTemplate template = item.getTemplate();
		if (player.isInsideZone(ZoneId.JAIL) || (template.getType2() == ItemTemplate.TYPE2_QUEST) || player.isControlBlocked() || player.isFishing() || !player.getInventory().canManipulateWithItemId(item.getId()) || !template.checkCondition(player, player, false))
		{
			return false;
		}

		final int reuseDelay = item.getReuseDelay();
		if ((reuseDelay > 0) && ((player.getItemRemainingReuseTime(item.getObjectId()) > 0) || (player.getReuseDelayOnGroup(item.getSharedReuseGroup()) > 0)))
		{
			return false;
		}

		final SkillHolder[] skills = template.getSkills();
		if (skills == null)
		{
			return false;
		}

		for (SkillHolder holder : skills)
		{
			final Skill skill = holder.getSkill();
			if ((skill == null) || player.isSkillDisabled(skill) || !skill.checkCondition(player, player, false))
			{
				return false;
			}
		}
		return true;
	}

	/** The consumable branch of {@code UseItem.runImpl}, which is not callable without a packet. */
	private static void useItem(Player player, Item item)
	{
		final IItemHandler handler = ItemHandler.getInstance().getHandler(item.getEtcItem());
		if (handler == null)
		{
			return;
		}

		final int reuseDelay = item.getReuseDelay();
		final int sharedReuseGroup = item.getSharedReuseGroup();
		if (handler.onItemUse(player, item, false) && (reuseDelay > 0))
		{
			player.addTimeStampItem(item, reuseDelay);
			if (sharedReuseGroup > 0)
			{
				player.sendPacket(new ExUseSharedGroupItem(item.getId(), sharedReuseGroup, reuseDelay, reuseDelay));
			}
		}
	}

	private static boolean update(State state)
	{
		final Player player = state._player;
		final int visible = visibility(player);
		final int suspended = suspension(player);
		boolean changed = (state._visible != visible) || (state._suspended != suspended);
		state._visible = visible;
		state._suspended = suspended;
		boolean active = false;
		for (int i = 0; i < state._rows.length; i++)
		{
			final Row row = state._rows[i];
			final int status;
			if (row._item == 0)
			{
				status = AutoUseWire.EMPTY;
			}
			else if ((i == AutoUseItems.ENERGY_STONE) && ((visible & VISIBLE_ENERGY_STONE) == 0))
			{
				status = AutoUseWire.INELIGIBLE;
			}
			else if (!row._enabled)
			{
				status = row._status == AutoUseWire.EXHAUSTED ? row._status : AutoUseWire.OFF;
			}
			else if ((i >= FIRST_SHOT_SLOT) && (i <= LAST_SHOT_SLOT))
			{
				status = player.getAutoSoulShot().contains(row._item) ? AutoUseWire.ON : AutoUseWire.SUSPENDED;
			}
			else
			{
				status = suspended == SUSPEND_NONE ? AutoUseWire.ON : AutoUseWire.SUSPENDED;
			}

			changed |= row._status != status;
			row._status = status;
			active |= row._enabled;
		}

		state._active = active;
		return changed;
	}

	private static void exhaust(State state, int slot)
	{
		final Row row = state._rows[slot];
		row._enabled = false;
		row._status = AutoUseWire.EXHAUSTED;
		stopShot(state, slot);
		save(state);

		final ItemTemplate item = ItemData.getInstance().getTemplate(row._item);
		state._player.sendMessage("Auto use disabled: " + (item == null ? "item " + row._item : item.getName()) + " has run out.");
	}

	private static boolean canStartShot(Player player, int slot, int itemId)
	{
		if (player.isAlikeDead() || player.isInStoreMode() || (player.getActiveRequester() != null) || player.inObserverMode())
		{
			return false;
		}

		final Item stack = player.getInventory().getItemByItemId(itemId);
		if (stack == null)
		{
			return false;
		}

		if (player.isInOlympiadMode() && OlympiadConfig.OLYMPIAD_DISABLE_BLESSED_SPIRITSHOTS && (stack.getEtcItem().getDefaultAction() == ActionType.SPIRITSHOT) && stack.getEtcItem().isBlessed())
		{
			return false;
		}

		if (slot >= AutoUseItems.BEAST_SOULSHOT)
		{
			final Summon summon = player.getSummon();
			return (summon != null) && (stack.getCount() >= (slot == AutoUseItems.BEAST_SOULSHOT ? summon.getSoulShotsPerHit() : summon.getSpiritShotsPerHit()));
		}

		return true;
	}

	/** Retry only when one complete native weapon charge can succeed, so a retry never loops failure chat. */
	private static boolean canRetryShot(Player player, int slot, int itemId)
	{
		if (slot >= AutoUseItems.BEAST_SOULSHOT)
		{
			return true;
		}

		final Weapon weapon = player.getActiveWeaponItem();
		final Item stack = player.getInventory().getItemByItemId(itemId);
		if ((weapon == null) || (weapon == player.getFistsWeaponItem()) || (stack == null) || (stack.getTemplate().getCrystalType() != weapon.getCrystalTypePlus()))
		{
			return false;
		}

		final int count = slot == AutoUseItems.SOULSHOT ? weapon.getSoulShotCount() : weapon.getSpiritShotCount();
		return (count > 0) && (stack.getCount() >= count);
	}

	private static void startShot(State state, int slot)
	{
		final Row row = state._rows[slot];
		if (!canStartShot(state._player, slot, row._item))
		{
			return;
		}

		state._changingShots = true;
		try
		{
			enableShot(state._player, row._item);
		}
		finally
		{
			state._changingShots = false;
		}
	}

	private static void stopShot(State state, int slot)
	{
		if ((slot < FIRST_SHOT_SLOT) || (slot > LAST_SHOT_SLOT) || (state._rows[slot]._item == 0))
		{
			return;
		}

		state._changingShots = true;
		try
		{
			state._player.disableAutoShot(state._rows[slot]._item);
		}
		finally
		{
			state._changingShots = false;
		}
	}

	/**
	 * The switch-on branch of {@code RequestAutoSoulShot.runImpl}, so the native weapon grade, summon, blessed-shot and Olympiad rules stay authoritative. Like
	 * that packet, a soulshot of the wrong grade stays registered and starts charging when a matching weapon is equipped.
	 */
	private static void enableShot(Player player, int itemId)
	{
		if (player.isInStoreMode() || (player.getActiveRequester() != null) || player.isDead())
		{
			return;
		}

		final Item item = player.getInventory().getItemByItemId(itemId);
		if (item == null)
		{
			return;
		}

		if (player.isInOlympiadMode() && OlympiadConfig.OLYMPIAD_DISABLE_BLESSED_SPIRITSHOTS && (item.getEtcItem().getDefaultAction() == ActionType.SPIRITSHOT) && item.getEtcItem().isBlessed())
		{
			player.sendPacket(SystemMessageId.YOU_CANNOT_USE_THAT_ITEM_IN_A_GRAND_OLYMPIAD_GAMES_MATCH);
			return;
		}

		if (!player.getInventory().canManipulateWithItemId(item.getId()))
		{
			player.sendMessage("Cannot use this item.");
			return;
		}

		if ((itemId == 6645) || (itemId == 6646) || (itemId == 6647))
		{
			if (!player.hasSummon())
			{
				player.sendPacket(SystemMessageId.YOU_DO_NOT_HAVE_A_SERVITOR_OR_PET_AND_THEREFORE_CANNOT_USE_THE_AUTOMATIC_USE_FUNCTION);
				return;
			}

			final int needed = itemId == 6645 ? player.getSummon().getSoulShotsPerHit() : player.getSummon().getSpiritShotsPerHit();
			if (needed > item.getCount())
			{
				player.sendPacket(SystemMessageId.YOU_DON_T_HAVE_ENOUGH_SOULSHOTS_NEEDED_FOR_A_PET_SERVITOR);
				return;
			}

			player.addAutoSoulShot(itemId);
			player.sendPacket(new ExAutoSoulShot(itemId, 1));
			sendActivated(player, item);
			player.rechargeShots(true, true);
			player.getSummon().rechargeShots(true, true);
			return;
		}

		final Weapon weapon = player.getActiveWeaponItem();
		if ((weapon == null) || (weapon == player.getFistsWeaponItem()) || (item.getTemplate().getCrystalType() != weapon.getCrystalTypePlus()))
		{
			player.sendPacket(AutoUseItems.category(itemId) == AutoUseItems.SPIRITSHOT ? SystemMessageId.THE_SPIRITSHOT_DOES_NOT_MATCH_THE_WEAPON_S_GRADE : SystemMessageId.THE_SOULSHOT_YOU_ARE_ATTEMPTING_TO_USE_DOES_NOT_MATCH_THE_GRADE_OF_YOUR_EQUIPPED_WEAPON);
		}

		player.addAutoSoulShot(itemId);
		player.sendPacket(new ExAutoSoulShot(itemId, 1));
		sendActivated(player, item);
		player.rechargeShots(true, true);
	}

	private static void sendActivated(Player player, Item item)
	{
		final SystemMessage sm = new SystemMessage(SystemMessageId.THE_AUTOMATIC_USE_OF_S1_HAS_BEEN_ACTIVATED);
		sm.addItemName(item);
		player.sendPacket(sm);
	}

	/**
	 * Called for every {@code ExAutoSoulShot} a player receives, so shortcut toggles and the dock stay one state.
	 * @param player the receiving player, may be {@code null}
	 * @param itemId the shot
	 * @param type 1 on, 0 off
	 */
	public static void shotChanged(Player player, int itemId, int type)
	{
		if ((player == null) || ONLINE.isEmpty())
		{
			return;
		}

		final State state = ONLINE.get(player.getObjectId());
		if ((state == null) || (state._player != player) || state._changingShots)
		{
			return;
		}

		final int slot = AutoUseItems.category(itemId);
		if ((slot < FIRST_SHOT_SLOT) || (slot > LAST_SHOT_SLOT))
		{
			return;
		}

		// Never under a caller's locks: this can arrive from inside item use or a packet in flight.
		ThreadPool.execute(() ->
		{
			synchronized (state)
			{
				if (!current(state) || !authorized(state))
				{
					return;
				}

				final Row row = state._rows[slot];
				if ((type == 0) && (row._item != itemId))
				{
					return;
				}

				if ((type == 1) && (row._item != itemId))
				{
					stopShot(state, slot);
					row._item = itemId;
					row._threshold = 0;
					row._minimum = AutoUseWire.MIN_INTERVAL;
					row._interval = AutoUseWire.MIN_INTERVAL;
				}

				row._enabled = type == 1;
				row._status = type == 1 ? AutoUseWire.ON : player.getInventory().getItemByItemId(itemId) == null ? AutoUseWire.EXHAUSTED : AutoUseWire.OFF;
				save(state);
				update(state);
				publish(state, AutoUseWire.RESULT_ACCEPTED, AutoUseWire.RESULT_SLOT_NONE);
			}
		});
	}

	private static void save(State state)
	{
		AutoUsePreferences.save(state._player, Base64.getEncoder().encodeToString(snapshot(state, AutoUseWire.RESULT_ACCEPTED, AutoUseWire.RESULT_SLOT_NONE)), () -> current(state));
	}

	/** A stored value that fails validation is ignored. */
	private static void restore(State state)
	{
		final String value = AutoUsePreferences.restore(state._player);
		if ((value == null) || value.isEmpty())
		{
			return;
		}

		try
		{
			final byte[] bytes = Base64.getDecoder().decode(value);
			AutoUseWire.validateSnapshot(bytes);
			final ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
			b.position(8);
			for (int i = 0; i < state._rows.length; i++)
			{
				final Row row = state._rows[i];
				final int item = b.getInt();
				final int threshold = Byte.toUnsignedInt(b.get());
				final int enabled = Byte.toUnsignedInt(b.get());
				final int interval = b.getInt();
				b.getInt();
				b.get();
				if ((item == 0) || (AutoUseItems.category(item) != i))
				{
					continue;
				}

				final int minimum = AutoUseItems.minimum(item);
				if (minimum > AutoUseWire.MAX_INTERVAL)
				{
					continue;
				}

				row._item = item;
				row._threshold = threshold;
				row._enabled = enabled == 1;
				row._minimum = minimum;
				row._interval = Math.max(interval, minimum);
				row._status = row._enabled ? AutoUseWire.ON : AutoUseWire.OFF;
			}

			boolean active = false;
			for (Row row : state._rows)
			{
				active |= row._enabled;
			}
			state._active = active;
		}
		catch (IllegalArgumentException e)
		{
			// Fail closed on stale, corrupt or incompatible settings.
		}
	}

	private static byte[] snapshot(State state, int result, int slot)
	{
		final ByteBuffer b = ByteBuffer.allocate(AutoUseWire.SNAPSHOT_BYTES).order(ByteOrder.LITTLE_ENDIAN);
		b.putInt(state._revision);
		b.put((byte) visibility(state._player));
		b.put((byte) state._suspended);
		b.put((byte) result);
		b.put((byte) slot);
		for (Row row : state._rows)
		{
			b.putInt(row._item);
			b.put((byte) row._threshold);
			b.put((byte) (row._enabled ? 1 : 0));
			b.putInt(row._interval);
			b.putInt(row._minimum);
			b.put((byte) row._status);
		}
		return b.array();
	}

	private static void publish(State state, int result, int slot)
	{
		if (!authorized(state))
		{
			return;
		}

		state._revision++;
		if (state._revision == 0)
		{
			state._revision = 1;
		}

		state._player.sendPacket(new AutoUseSnapshot(snapshot(state, result, slot)));
	}
}
