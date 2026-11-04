package org.l2jmobius.gameserver.fermata.targetframe;

import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Event-driven selected-target feed: no polling, world scan or background task. With the switch off every entry point returns on one static check, and a player without the capability keeps no feed.
 */
public final class TargetFrames
{
	private static final long INSPECT_INTERVAL_NANOS = 500_000_000L;
	
	private record Authority(Creature target, long selection)
	{
	}
	
	/**
	 * Per-player selection state, kept on {@link Player} for negotiated players only.
	 */
	public static final class Feed
	{
		private long _selection;
		private long _lastInspectNanos;
		private long _requestRevision;
		private volatile Authority _authority;
		private TargetFrameView _last;
	}
	
	private TargetFrames()
	{
	}
	
	public static boolean enabled(Player viewer)
	{
		if (!FermataConfig.ENABLE_TARGET_FRAME || (viewer == null))
		{
			return false;
		}
		
		final GameClient client = viewer.getClient();
		return (client != null) && (client.getConnectionState() == ConnectionState.IN_GAME) && client.hasFermataCapability(FermataProtocol.TARGET_FRAME);
	}
	
	/**
	 * Starts a new selection and sends its first snapshot. Called after {@code Player.setTarget} commits.
	 * @param viewer the targeting player
	 */
	public static void selected(Player viewer)
	{
		if (!FermataConfig.ENABLE_TARGET_FRAME)
		{
			return;
		}
		
		if (!enabled(viewer))
		{
			viewer.setFermataTargetFrameFeed(null);
			return;
		}
		
		Feed feed = viewer.getFermataTargetFrameFeed();
		if (feed == null)
		{
			feed = new Feed();
			viewer.setFermataTargetFrameFeed(feed);
		}
		
		final Authority authority;
		synchronized (feed)
		{
			feed._selection = Math.addExact(feed._selection, 1);
			feed._last = null;
			authority = new Authority(viewer.getTarget() instanceof Creature creature ? creature : null, feed._selection);
			feed._authority = authority;
		}
		
		publishTo(viewer, feed, authority, false);
	}
	
	private static boolean current(Player viewer, Creature target, long selection)
	{
		final Feed feed = viewer.getFermataTargetFrameFeed();
		if ((feed == null) || !enabled(viewer))
		{
			return false;
		}
		
		final Authority authority = feed._authority;
		return (authority != null) && (authority.target() == target) && (viewer.getTarget() == target) && (authority.selection() == selection);
	}
	
	/**
	 * A party, clan or flag change can move this player into another disclosure category, for those who target them and for their own target.
	 * @param player the changed player
	 */
	public static void relationshipChanged(Player player)
	{
		if (!FermataConfig.ENABLE_TARGET_FRAME)
		{
			return;
		}
		
		changed(player);
		final Feed feed = player.getFermataTargetFrameFeed();
		if (feed != null)
		{
			publishTo(player, feed, feed._authority, false);
		}
	}
	
	/**
	 * Follows a status broadcast of the target. An unchanged view is not resent.
	 * @param target the creature whose status changed
	 */
	public static void changed(Creature target)
	{
		if (!FermataConfig.ENABLE_TARGET_FRAME)
		{
			return;
		}
		
		// The status listener set excludes its owner.
		if (target.isPlayer())
		{
			publishIfSelected(target.asPlayer(), target);
		}
		
		for (Creature listener : target.getStatus().getStatusListener())
		{
			if ((listener != null) && listener.isPlayer())
			{
				publishIfSelected(listener.asPlayer(), target);
			}
		}
	}
	
	private static void publishIfSelected(Player viewer, Creature target)
	{
		final Feed feed = viewer.getFermataTargetFrameFeed();
		if (feed != null)
		{
			final Authority authority = feed._authority;
			if ((authority != null) && (authority.target() == target))
			{
				publishTo(viewer, feed, authority, false);
			}
		}
	}
	
	/**
	 * Party and duel feeds keep their own disclosure; this replaces the ordinary target HP only.
	 * @param viewer the status listener
	 * @param target the creature being read
	 * @return {@code true} if the policy view is this viewer's only source for the target
	 */
	public static boolean replacesTargetStatus(Creature viewer, Creature target)
	{
		return FermataConfig.ENABLE_TARGET_FRAME && (viewer != target) && viewer.isPlayer() && enabled(viewer.asPlayer());
	}
	
	/**
	 * Ordinary non-attacking follow of the current selection, which must be another living player.
	 * @param viewer the requesting player
	 * @param targetId the target object id
	 * @param selection the selection token
	 */
	public static void follow(Player viewer, int targetId, long selection)
	{
		if (!enabled(viewer) || viewer.isDead())
		{
			return;
		}
		
		final Feed feed = viewer.getFermataTargetFrameFeed();
		if (feed == null)
		{
			return;
		}
		
		final Authority authority = feed._authority;
		if ((authority != null) && (authority.target() != null) && authority.target().isPlayer() && (authority.target() != viewer) && !authority.target().isDead() && (authority.target().getObjectId() == targetId) && current(viewer, authority.target(), selection))
		{
			viewer.onActionRequest();
			viewer.getAI().setIntention(Intention.FOLLOW, authority.target());
		}
	}
	
	/**
	 * One read-only inspection per 500 ms for the current selection. It never clears spawn protection.
	 * @param viewer the requesting player
	 * @param targetId the target object id
	 * @param selection the selection token
	 */
	public static void inspect(Player viewer, int targetId, long selection)
	{
		if (!enabled(viewer))
		{
			return;
		}
		
		final Feed feed = viewer.getFermataTargetFrameFeed();
		if (feed == null)
		{
			return;
		}
		
		final Authority authority;
		synchronized (feed)
		{
			authority = feed._authority;
			if ((authority == null) || (authority.target() == null) || (authority.target().getObjectId() != targetId) || !current(viewer, authority.target(), selection))
			{
				return;
			}
			
			final long now = System.nanoTime();
			if ((feed._lastInspectNanos != 0) && ((now - feed._lastInspectNanos) < INSPECT_INTERVAL_NANOS))
			{
				return;
			}
			
			feed._lastInspectNanos = now;
		}
		
		publishTo(viewer, feed, authority, true);
	}
	
	private static void publishTo(Player viewer, Feed feed, Authority authority, boolean inspection)
	{
		if ((authority == null) || (authority.target() == null) || !current(viewer, authority.target(), authority.selection()))
		{
			return;
		}
		
		final long revision;
		synchronized (feed)
		{
			revision = ++feed._requestRevision;
		}
		
		// The monitor is not held while reading status, inventory or relationship state.
		final TargetFrameView view = capture(viewer, authority.target(), inspection);
		synchronized (feed)
		{
			if ((revision != feed._requestRevision) || (feed._authority != authority) || !current(viewer, authority.target(), authority.selection()))
			{
				return;
			}
			
			if (!inspection && view.equals(feed._last))
			{
				return;
			}
			
			feed._last = inspection ? null : view;
			viewer.sendPacket(new FermataTargetFrame(authority.target().getObjectId(), authority.selection(), view));
		}
	}
	
	private static TargetFrameView capture(Player viewer, Creature target, boolean inspection)
	{
		final TargetFramePolicy.Rule rule = TargetFramePolicy.forTarget(viewer, target);
		final boolean isPlayer = target.isPlayer();
		final TargetFrameView.Resource cp = isPlayer && (rule.cp() != TargetFramePolicy.HIDDEN) ? TargetFrameView.Resource.disclose(rule.cp(), target.getCurrentCp(), target.getMaxCp()) : TargetFrameView.HIDDEN_RESOURCE;
		final TargetFrameView.Resource hp = rule.hp() == TargetFramePolicy.HIDDEN ? TargetFrameView.HIDDEN_RESOURCE : TargetFrameView.Resource.disclose(rule.hp(), target.getCurrentHp(), target.getMaxHp());
		final TargetFrameView.Resource mp = rule.mp() == TargetFramePolicy.HIDDEN ? TargetFrameView.HIDDEN_RESOURCE : TargetFrameView.Resource.disclose(rule.mp(), target.getCurrentMp(), target.getMaxMp());
		
		// Inspect is only ever granted for player targets, whatever the configuration says.
		final boolean permitted = rule.inspect() && isPlayer;
		List<TargetFrameView.Equipment> equipment = List.of();
		if (inspection && permitted)
		{
			equipment = equipment(target.asPlayer());
		}
		
		final int level = rule.level() ? Math.clamp(target.getLevel(), 0, 65535) : 0;
		final int classId = rule.classId() && isPlayer ? target.asPlayer().getPlayerClass().getId() : TargetFrameView.HIDDEN_CLASS;
		final int inspectionState = inspection ? (permitted ? TargetFrameView.INSPECTION_PERMITTED : TargetFrameView.INSPECTION_REFUSED) : TargetFrameView.INSPECTION_NONE;
		return new TargetFrameView(permitted, target.isDead(), level, classId, cp, hp, mp, inspectionState, equipment);
	}
	
	private static List<TargetFrameView.Equipment> equipment(Player player)
	{
		final List<TargetFrameView.Equipment> items = new ArrayList<>(TargetFrameView.MAX_EQUIPMENT);
		final Inventory inventory = player.getInventory();
		for (int slot = 0; slot < Inventory.PAPERDOLL_TOTALSLOTS; slot++)
		{
			final Item item = inventory.getPaperdollItem(slot);
			if ((item != null) && (item.getId() > 0))
			{
				items.add(new TargetFrameView.Equipment(slot, item.getId(), Math.clamp(item.getEnchantLevel(), 0, 65535)));
			}
		}
		
		return items;
	}
}
