package org.l2jmobius.gameserver.managers;
import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
/** Raid fixture only: native detached cleanup executes without loading a player database. */
public final class IdManager
{
	private static final IdManager INSTANCE=new IdManager();
	public static final List<Integer> released=Collections.synchronizedList(new ArrayList<>());
	private static final AtomicInteger NEXT=new AtomicInteger(100_000);
	public static IdManager getInstance() { return INSTANCE; }
	public int getNextId() { return NEXT.incrementAndGet(); }
	public void releaseId(int value) { released.add(value); }
}
