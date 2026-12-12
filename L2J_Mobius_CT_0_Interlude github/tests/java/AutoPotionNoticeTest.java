import org.l2jmobius.gameserver.taskmanagers.AutoPotionNotice;

public class AutoPotionNoticeTest
{
	private static void check(boolean condition, String message)
	{
		if (!condition)
		{
			throw new AssertionError(message);
		}
	}
	
	public static void main(String[] args)
	{
		final AutoPotionNotice notice = new AutoPotionNotice();
		final Object player = new Object();
		check(!notice.outOfPotions(player, true), "no message while potions remain");
		check(notice.outOfPotions(player, false), "message when the player runs out");
		check(!notice.outOfPotions(player, false), "no repeat while still out");
		check(!notice.outOfPotions(player, false), "no repeat on later ticks");
		check(!notice.outOfPotions(player, true), "no message when potions return");
		check(notice.outOfPotions(player, false), "message again after running out again");
		notice.clear(player);
		check(notice.outOfPotions(player, false), "state cleared on remove");
		System.out.println("AutoPotionNoticeTest OK");
	}
}
