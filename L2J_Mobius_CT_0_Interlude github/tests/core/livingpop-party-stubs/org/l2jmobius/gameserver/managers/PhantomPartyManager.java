package org.l2jmobius.gameserver.managers;

import java.util.function.BiPredicate;
import java.util.function.Consumer;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.actor.Player;

/** Controlled party service result and release callback; actual population orchestration stays native. */
public class PhantomPartyManager
{
	private static final PhantomPartyManager INSTANCE = new PhantomPartyManager();
	public static String refusal;
	public static boolean open = true, accept = true;
	public static int joins, alliedJoins, left, closed;
	public static Consumer<Location> release;
	public static final class AlliedGroup
	{
		public int number() { return 4; }
	}
	public static PhantomPartyManager getInstance() { return INSTANCE; }
	public String alliedRefusal(Player owner) { return refusal; }
	public AlliedGroup openAlliedGroup(Player owner, boolean living) { return open ? new AlliedGroup() : null; }
	public boolean alliedOpen(Player owner, AlliedGroup group) { return open; }
	public void closeAlliedIfEmpty(Player owner, AlliedGroup group) { closed++; }
	public void leaveLivingBotParty(Player member) { left++; }
	public boolean joinFromTownFake(Player owner, Player member, Consumer<Location> after, BiPredicate<Player, Player> travel) { joins++; release = after; if (!accept) { after.accept(null); } return accept; }
	public boolean joinAlliedLiving(Player owner, Player member, AlliedGroup group, Consumer<Location> after, BiPredicate<Player, Player> travel) { alliedJoins++; release = after; if (!accept) { after.accept(null); } return accept; }
}
