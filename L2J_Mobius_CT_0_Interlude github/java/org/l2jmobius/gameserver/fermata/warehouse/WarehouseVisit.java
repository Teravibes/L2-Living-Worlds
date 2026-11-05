package org.l2jmobius.gameserver.fermata.warehouse;

import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.itemcontainer.ItemContainer;
import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * One keeper visit: a random session token bound to the connection, character, keeper and active warehouse. Nothing runs between visits, there is no contents
 * cache and there is no remote open request. A visit's work is serialized on its {@link State}, since Mobius has no per-session action queue.
 */
public final class WarehouseVisit
{
	private static final Logger LOGGER = Logger.getLogger(WarehouseVisit.class.getName());
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final Map<GameClient, State> VISITS = new ConcurrentHashMap<>();

	private static final long REFRESH_MS = 1000;
	private static final long REQUEST_INTERVAL_NS = 100000000L;

	private WarehouseVisit()
	{
	}

	static final class State
	{
		final GameClient _client;
		final int _player;
		final Npc _keeper;
		final ItemContainer _warehouse;
		final long _token;
		final Map<Long, Integer> _assignments = new HashMap<>();
		volatile ScheduledFuture<?> _timer;
		volatile boolean _closed;
		long _view = 1;
		long _lastRequest;
		long _lastRequestAt;
		long _lastHistoryAt;
		int _permissions;
		WarehouseWire.Request _lastOperation;
		WarehouseWire.Status _lastStatus;
		WarehouseOrganization.Snapshot _organization;
		WarehouseSnapshot _snapshot;

		State(GameClient client, Player player, Npc keeper, ItemContainer warehouse)
		{
			_client = client;
			_player = player.getObjectId();
			_keeper = keeper;
			_warehouse = warehouse;
			long token;
			do
			{
				token = RANDOM.nextLong() & Long.MAX_VALUE;
			}
			while (token == 0);
			_token = token;
		}

		void send(long request, WarehouseWire.Body body)
		{
			if (!_closed)
			{
				_client.sendPacket(new WarehouseBankReply(_token, request, body));
			}
		}

		void result(long request, WarehouseWire.Status status)
		{
			if (request == _lastRequest)
			{
				_lastStatus = status;
			}

			send(request, new WarehouseWire.Result(status));
		}
	}

	/**
	 * Called from {@code Warehouse.onBypassFeedback} once the keeper accepted the interaction. Replaces the retail list windows for a negotiated client.
	 * <p>
	 * FERMATA-ADAPT: the retail branches live in {@code dist/game/data/scripts/handlers/bypasshandlers/PrivateWarehouse.java} and {@code ClanWarehouse.java},
	 * outside this checkout. Check their command names against the list below, and that the keeper html reaches them as {@code npc_%objectId%_WithdrawP}.
	 * @param player the player
	 * @param keeper the keeper
	 * @param command the bypass command after the npc prefix
	 * @return {@code true} if the enhanced bank took over, {@code false} to run the retail handler
	 */
	public static boolean openFromBypass(Player player, Npc keeper, String command)
	{
		if (!FermataConfig.ENABLE_WAREHOUSE_ORGANIZATION || !FermataProtocol.supports(player, FermataProtocol.WAREHOUSE_ORGANIZATION))
		{
			return false;
		}

		final String lower = command.toLowerCase(Locale.ROOT);
		final ItemContainer warehouse;
		if (lower.startsWith("withdrawp") || lower.startsWith("withdrawsortedp") || lower.startsWith("depositp"))
		{
			warehouse = player.getWarehouse();
		}
		else if (lower.startsWith("withdrawc") || lower.startsWith("withdrawsortedc") || lower.startsWith("depositc"))
		{
			// The retail handler sends its own message to a clanless player or a level 0 clan.
			final Clan clan = player.getClan();
			if ((clan == null) || (clan.getLevel() == 0))
			{
				return false;
			}

			warehouse = clan.getWarehouse();
		}
		else
		{
			return false;
		}

		player.setLastFolkNPC(keeper);
		player.setActiveWarehouse(warehouse);
		return open(player, keeper, warehouse);
	}

	private static boolean open(Player player, Npc keeper, ItemContainer warehouse)
	{
		final GameClient client = player.getClient();
		if (client == null)
		{
			return false;
		}

		close(client, false, WarehouseWire.Status.DENIED);
		final State state = new State(client, player, keeper, warehouse);
		VISITS.put(client, state);
		synchronized (state)
		{
			if (!authorized(state))
			{
				close(client, true, WarehouseWire.Status.DENIED);
				return true;
			}

			refresh(state, 0, true);
			if (!state._closed)
			{
				state._timer = ThreadPool.scheduleAtFixedRate(() ->
				{
					if (!state._closed)
					{
						refresh(state, 0, false);
					}
				}, REFRESH_MS, REFRESH_MS);
			}
		}
		return true;
	}

	/** Changing the active warehouse ends the visit. Called from {@code Player.setActiveWarehouse}. */
	public static void activeWarehouseChanged(Player player)
	{
		if (VISITS.isEmpty())
		{
			return;
		}

		final GameClient client = player.getClient();
		if (client != null)
		{
			close(client, true, WarehouseWire.Status.DENIED);
		}
	}

	static boolean authorized(State state)
	{
		if (state._closed || (VISITS.get(state._client) != state))
		{
			return false;
		}

		final int permissions = WarehouseAccess.current(state._client, state._player, state._keeper, state._warehouse);
		if ((permissions == 0) || ((state._permissions & ~permissions) != 0))
		{
			close(state._client, true, WarehouseWire.Status.DENIED);
			return false;
		}

		state._permissions = permissions;
		return true;
	}

	static void close(GameClient client, boolean notify, WarehouseWire.Status reason)
	{
		final State state = VISITS.remove(client);
		if (state == null)
		{
			return;
		}

		synchronized (state)
		{
			if (notify && !state._closed)
			{
				state.send(0, new WarehouseWire.Closed(reason));
			}

			state._closed = true;
			if (state._timer != null)
			{
				state._timer.cancel(false);
			}

			state._snapshot = null;
			state._organization = null;
			state._assignments.clear();
			state._lastOperation = null;
		}
	}

	static void refresh(State state, long request, boolean force)
	{
		synchronized (state)
		{
			if (!authorized(state))
			{
				return;
			}

			try
			{
				WarehouseSnapshot next = WarehouseSnapshot.capture(state, state._permissions);
				if ((state._snapshot == null) || !next.equals(state._snapshot))
				{
					if (state._snapshot != null)
					{
						if (state._view == Long.MAX_VALUE)
						{
							close(state._client, true, WarehouseWire.Status.FAILED);
							return;
						}

						next = next.nextView(++state._view);
					}

					state._snapshot = next;
					forceSend(state, request);
				}
				else if (force)
				{
					forceSend(state, request);
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "Warehouse view failed.", e);
				close(state._client, true, WarehouseWire.Status.FAILED);
			}
		}
	}

	private static void forceSend(State state, long request)
	{
		if (authorized(state) && (state._snapshot != null))
		{
			state._snapshot.send(state, request);
		}
	}

	/**
	 * Request ids are monotonic per visit. Repeating the last request returns its earlier status and an older id is Stale; neither runs a second transfer. A
	 * mutation must quote the current view and revision. One request per 100 ms per visit.
	 * <p>
	 * Pending is never answered here. Item moves are synchronous
	 * and a failed organization commit answers Failed, followed by a fresh snapshot of what the database holds.
	 * @param client the sender
	 * @param request the decoded request
	 */
	static void request(GameClient client, WarehouseWire.Request request)
	{
		final State state = VISITS.get(client);
		if ((state == null) || (request.session() != state._token))
		{
			return;
		}

		synchronized (state)
		{
			if (!authorized(state))
			{
				return;
			}

			if (request.operation() instanceof WarehouseWire.Close)
			{
				close(client, true, WarehouseWire.Status.APPLIED);
				return;
			}

			if (request.request() <= state._lastRequest)
			{
				state.send(request.request(), new WarehouseWire.Result(request.equals(state._lastOperation) && (state._lastStatus != null) ? state._lastStatus : WarehouseWire.Status.STALE));
				return;
			}

			final long now = System.nanoTime();
			if ((state._lastRequestAt != 0) && ((now - state._lastRequestAt) < REQUEST_INTERVAL_NS))
			{
				state.send(request.request(), new WarehouseWire.Result(WarehouseWire.Status.THROTTLED));
				return;
			}

			state._lastRequestAt = now;
			state._lastRequest = request.request();
			state._lastOperation = request;
			state._lastStatus = null;
			if (request.operation() instanceof WarehouseWire.Refresh)
			{
				refresh(state, request.request(), true);
				return;
			}

			if (request.operation() instanceof WarehouseWire.History history)
			{
				WarehouseVisitActions.history(state, request, history, now);
				return;
			}

			try
			{
				final WarehouseSnapshot current = WarehouseSnapshot.capture(state, state._permissions);
				if ((state._snapshot == null) || !current.equals(state._snapshot) || (request.view() != state._view) || (request.revision() != current.metadata().revision()))
				{
					state.result(request.request(), WarehouseWire.Status.STALE);
					refresh(state, 0, true);
					return;
				}

				WarehouseVisitActions.mutate(state, request);
				refresh(state, 0, true);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "Warehouse request failed.", e);
				state.result(request.request(), WarehouseWire.Status.FAILED);
			}
		}
	}
}
