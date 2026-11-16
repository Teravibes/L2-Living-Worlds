package org.l2jmobius.gameserver.managers;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.l2jmobius.gameserver.model.actor.Player;

/** Isolated brain/public-budget boundary for the social fixture only; never starts HTTP work. */
public class FakePlayerChatManager
{
	private static final FakePlayerChatManager INSTANCE = new FakePlayerChatManager();
	public record LivingTalk(String memory, String opener, String fallback) { }
	public record PartyOffer(Consumer<Boolean> onYes, Runnable onNo) { }
	public static Consumer<String> pending;
	public static String memory;
	public static String whisper;
	public static int reserved, refunded, townFallbacks;
	public static boolean allowBudget = true, thin;
	public static boolean mayInvite = true, agreed = true;
	public static final List<String> offers = new ArrayList<>();
	public static FakePlayerChatManager getInstance() { return INSTANCE; }
	public static String nearestLocation(Player player) { return "in FixtureTown"; }
	public static String nearestLocation(int x, int y) { return "in FixtureTown"; }
	public static boolean reservePublicChat() { if (allowBudget) { reserved++; } return allowBudget; }
	public static boolean reserveSparePublicChat() { return reservePublicChat(); }
	public static long publicChatMinute() { return 123L; }
	public static void refundPublicChat(long minute) { if (minute == 123L) { refunded++; } }
	public static boolean lowContent(String text) { return thin; }
	public static long typingDelayMillis(String text) { return 0L; }
	public static void openLivingParty(String name) { offers.add(name); }
	public static void openLivingPartyFor(Player player, String name) { offers.add(name); }
	public static boolean mayInviteLivingBot(Player player) { return mayInvite; }
	public static boolean isLivingPartyAgreed(Player player, String name) { return agreed; }
	public void askLivingShout(String name, int level, String className, String race, String location, String activity, String speaker, String heard, boolean human, String context, Consumer<String> onLine) { pending = onLine; memory = context; }
	public void townFakesAnswerShout(String speaker, String heard) { townFallbacks++; }
	public void handleLivingWhisper(Player player, String name, int level, String className, String race, String location, String activity, String text) { whisper = name + ":" + text; }
	public void handleLivingWhisper(Player player, String name, int level, String className, String race, String location, String activity, String text, PartyOffer offer) { handleLivingWhisper(player, name, level, className, race, location, activity, text); }
}
