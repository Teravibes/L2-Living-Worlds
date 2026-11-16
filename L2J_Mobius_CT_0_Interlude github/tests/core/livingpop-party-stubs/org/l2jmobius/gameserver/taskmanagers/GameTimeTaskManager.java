package org.l2jmobius.gameserver.taskmanagers;

/** Actor request time is fixed without starting the native game clock thread. */
public class GameTimeTaskManager
{
	private static final GameTimeTaskManager INSTANCE = new GameTimeTaskManager();
	public static GameTimeTaskManager getInstance() { return INSTANCE; }
	public int getGameTicks() { return 100; }
}
